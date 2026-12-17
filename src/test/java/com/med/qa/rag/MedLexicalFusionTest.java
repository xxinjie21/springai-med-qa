package com.med.qa.rag;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * {@link MedLexicalFusion} 的单元测试。
 *
 * <p>钉住四件事：关键词通道能把字面命中的文档提到前面、空结果或通道故障时保持稠密原序、
 * 两路重复的文档只出现一次、关闭时完全无行为。</p>
 */
class MedLexicalFusionTest {

    private static final MedRetrievalQuery QUERY =
            MedRetrievalQuery.of("高血压", MedDocumentScope.ofPatient("hosp1", "cardio", "p9001"));

    private static MedHybridProperties enabled() {
        MedHybridProperties properties = new MedHybridProperties();
        properties.setEnabled(true);
        return properties;
    }

    private static Document doc(String id, String text) {
        return Document.builder().id(id).text(text).build();
    }

    private static MedKeywordSearch channel(List<Document> results) {
        return (query, topK) -> results;
    }

    @Test
    @DisplayName("关键词通道命中后：两路都靠前的文档排第一")
    void keywordChannelPromotesMatch() {
        MedLexicalFusion fusion = new MedLexicalFusion(enabled(), channel(List.of(doc("d1", "高血压患者"))));

        List<Document> fused = fusion.fuse(QUERY,
                List.of(doc("d2", "糖尿病患者"), doc("d1", "高血压患者")), 2);

        assertThat(fused).extracting(Document::getId).containsExactly("d1", "d2");
    }

    @Test
    @DisplayName("关键词通道为空：保持稠密检索原序")
    void emptyKeywordResultKeepsDenseOrder() {
        MedLexicalFusion fusion = new MedLexicalFusion(enabled(), channel(List.of()));

        List<Document> fused = fusion.fuse(QUERY,
                List.of(doc("d2", "糖尿病患者"), doc("d1", "高血压患者")), 2);

        assertThat(fused).extracting(Document::getId).containsExactly("d2", "d1");
    }

    @Test
    @DisplayName("关键词通道抛异常：退回稠密结果，不让检索失败")
    void failingKeywordChannelFallsBack() {
        MedKeywordSearch failing = (query, topK) -> {
            throw new IllegalStateException("postgres is down");
        };
        MedLexicalFusion fusion = new MedLexicalFusion(enabled(), failing);

        List<Document> fused = fusion.fuse(QUERY,
                List.of(doc("d2", "糖尿病患者"), doc("d1", "高血压患者")), 2);

        assertThat(fused).extracting(Document::getId).containsExactly("d2", "d1");
    }

    @Test
    @DisplayName("关键词通道返回 null：按空结果处理")
    void nullKeywordResultKeepsDenseOrder() {
        MedLexicalFusion fusion = new MedLexicalFusion(enabled(), channel(null));

        List<Document> fused = fusion.fuse(QUERY, List.of(doc("d2", "糖尿病"), doc("d1", "高血压")), 2);

        assertThat(fused).extracting(Document::getId).containsExactly("d2", "d1");
    }

    @Test
    @DisplayName("同一文档在两路都出现时只保留一次")
    void duplicateAcrossChannelsIsDeduplicated() {
        MedLexicalFusion fusion = new MedLexicalFusion(enabled(),
                channel(List.of(doc("d1", "高血压"), doc("d3", "高血压随访"))));

        List<Document> fused = fusion.fuse(QUERY, List.of(doc("d1", "高血压")), 5);

        assertThat(fused).extracting(Document::getId).containsExactly("d1", "d3");
    }

    @Test
    @DisplayName("融合之后再按 topK 截断")
    void truncatesToTopK() {
        MedLexicalFusion fusion = new MedLexicalFusion(enabled(),
                channel(List.of(doc("b", "高血压"), doc("a", "无关"))));

        List<Document> fused = fusion.fuse(QUERY, List.of(doc("c", "无关")), 1);

        assertThat(fused).hasSize(1);
        assertThat(fused.get(0).getId()).isEqualTo("b");
    }

    @Test
    @DisplayName("关闭时原样返回，且完全不调用关键词通道")
    void disabledReturnsInputUnchanged() {
        AtomicInteger calls = new AtomicInteger();
        MedKeywordSearch counting = (query, topK) -> {
            calls.incrementAndGet();
            return List.of(doc("d1", "高血压"));
        };
        MedHybridProperties disabled = new MedHybridProperties();
        disabled.setEnabled(false);
        MedLexicalFusion fusion = new MedLexicalFusion(disabled, counting);
        List<Document> dense = List.of(doc("d2", "糖尿病患者"), doc("d1", "高血压患者"));

        List<Document> fused = fusion.fuse(QUERY, dense, 2);

        assertThat(fused).containsExactlyElementsOf(dense);
        assertThat(calls).hasValue(0);
    }

    @Test
    @DisplayName("关键词通道收到的是同一个 query 与解析后的 topK")
    void keywordChannelReceivesTheQueryAndTopK() {
        AtomicReference<MedRetrievalQuery> seenQuery = new AtomicReference<>();
        AtomicInteger seenTopK = new AtomicInteger();
        MedKeywordSearch capturing = (query, topK) -> {
            seenQuery.set(query);
            seenTopK.set(topK);
            return List.of(doc("d1", "高血压"));
        };
        MedLexicalFusion fusion = new MedLexicalFusion(enabled(), capturing);

        fusion.fuse(QUERY, List.of(doc("d2", "糖尿病")), 7);

        assertThat(seenQuery).hasValue(QUERY);
        assertThat(seenTopK).hasValue(7);
    }

    @Test
    @DisplayName("边界：null 参数、null 文档、非法 topK 一律拒绝")
    void invalidArgumentsAreRefused() {
        MedLexicalFusion fusion = new MedLexicalFusion(enabled(), channel(List.of()));

        assertThatIllegalArgumentException()
                .isThrownBy(() -> fusion.fuse(null, List.of(doc("a", "x")), 1))
                .withMessageContaining("query");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> fusion.fuse(QUERY, null, 1))
                .withMessageContaining("denseCandidates");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> fusion.fuse(QUERY, new ArrayList<>(Arrays.asList(doc("a", "x"), null)), 1))
                .withMessageContaining("document");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> fusion.fuse(QUERY, List.of(doc("a", "x")), 0))
                .withMessageContaining("topK");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MedLexicalFusion(null))
                .withMessageContaining("properties");
    }
}
