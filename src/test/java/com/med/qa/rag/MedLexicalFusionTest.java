package com.med.qa.rag;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * {@link MedLexicalFusion} 的单元测试。
 *
 * <p>钉住三件事：中文用字符二元组匹配、没有命中时不得改变原序、关闭时完全无行为。</p>
 */
class MedLexicalFusionTest {

    private static MedHybridProperties enabled() {
        MedHybridProperties properties = new MedHybridProperties();
        properties.setEnabled(true);
        return properties;
    }

    private static Document doc(String id, String text) {
        return Document.builder().id(id).text(text).build();
    }

    @Test
    @DisplayName("中文按字符二元组匹配：高血压文档排到糖尿病之前")
    void cjkBigramMatchPromotesRelevantDocument() {
        MedLexicalFusion fusion = new MedLexicalFusion(enabled());

        List<Document> fused = fusion.fuse("高血压",
                List.of(doc("d2", "糖尿病患者"), doc("d1", "高血压患者")), 2);

        assertThat(fused).extracting(Document::getId).containsExactly("d1", "d2");
    }

    @Test
    @DisplayName("英文按词匹配且大小写不敏感")
    void latinWordsAreCaseInsensitive() {
        MedLexicalFusion fusion = new MedLexicalFusion(enabled());

        List<Document> fused = fusion.fuse("chest pain",
                List.of(doc("a", "headache"), doc("b", "CHEST PAIN")), 2);

        assertThat(fused).extracting(Document::getId).containsExactly("b", "a");
    }

    @Test
    @DisplayName("没有词法命中时保持稠密检索原序")
    void noLexicalMatchKeepsDenseOrder() {
        MedLexicalFusion fusion = new MedLexicalFusion(enabled());

        List<Document> fused = fusion.fuse("完全无关的问题",
                List.of(doc("a", "abc"), doc("b", "def")), 2);

        assertThat(fused).extracting(Document::getId).containsExactly("a", "b");
    }

    @Test
    @DisplayName("关闭时原样返回，不做任何重排")
    void disabledReturnsInputUnchanged() {
        MedLexicalFusion fusion = new MedLexicalFusion(new MedHybridProperties());
        List<Document> dense = List.of(doc("d2", "糖尿病患者"), doc("d1", "高血压患者"));

        assertThat(fusion.fuse("高血压", dense, 2))
                .extracting(Document::getId).containsExactly("d2", "d1");
    }

    @Test
    @DisplayName("少于两条候选时没有可比较的排序")
    void singleCandidateUnchanged() {
        MedLexicalFusion fusion = new MedLexicalFusion(enabled());

        assertThat(fusion.fuse("高血压", List.of(doc("d1", "高血压")), 5))
                .extracting(Document::getId).containsExactly("d1");
    }

    @Test
    @DisplayName("融合之后再按 topK 截断")
    void truncatesToTopK() {
        MedLexicalFusion fusion = new MedLexicalFusion(enabled());

        List<Document> fused = fusion.fuse("高血压",
                List.of(doc("a", "无关"), doc("b", "高血压"), doc("c", "高血压病史")), 1);

        assertThat(fused).hasSize(1);
        assertThat(fused.get(0).getId()).isEqualTo("b");
    }

    @Test
    @DisplayName("边界：null 参数、null 文档、非法 topK 一律拒绝")
    void invalidArgumentsAreRefused() {
        MedLexicalFusion fusion = new MedLexicalFusion(enabled());

        assertThatIllegalArgumentException()
                .isThrownBy(() -> fusion.fuse(null, List.of(doc("a", "x")), 1))
                .withMessageContaining("query");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> fusion.fuse("q", null, 1))
                .withMessageContaining("denseCandidates");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> fusion.fuse("q", Arrays.asList(doc("a", "x"), null), 1))
                .withMessageContaining("document");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> fusion.fuse("q", List.of(doc("a", "x")), 0))
                .withMessageContaining("topK");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MedLexicalFusion(null))
                .withMessageContaining("properties");
    }
}
