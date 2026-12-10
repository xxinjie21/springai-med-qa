package com.med.qa.rag;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link MedDocumentRankFusion} 的单元测试。
 *
 * <p>钉住融合层的三件事：同一个文档在两路召回里只出现一次、顺序由 RRF 决定、
 * 截断发生在融合之后而不是各列表先截断。</p>
 */
class MedDocumentRankFusionTest {

    private static Document doc(String id) {
        return Document.builder().id(id).text("text-" + id).build();
    }

    @Test
    @DisplayName("两路召回融合后去重，顺序按 RRF")
    void twoRankingsAreFusedAndDeduplicated() {
        List<Document> fused = MedDocumentRankFusion.fuse(
                List.of(List.of(doc("a"), doc("b")), List.of(doc("b"), doc("c"))), 60, 10);

        assertThat(fused).extracting(Document::getId).containsExactly("b", "a", "c");
    }

    @Test
    @DisplayName("重复文档保留第一次出现的实例（元数据不丢）")
    void keepsFirstDocumentInstance() {
        Document first = doc("a");
        Document second = doc("a");

        List<Document> fused = MedDocumentRankFusion.fuse(
                List.of(List.of(first), List.of(second)), 60, 10);

        assertThat(fused).hasSize(1);
        assertThat(fused.get(0)).isSameAs(first);
    }

    @Test
    @DisplayName("先融合再截断：topN 取的是全局最优")
    void truncatesAfterFusion() {
        List<Document> fused = MedDocumentRankFusion.fuse(
                List.of(List.of(doc("a"), doc("b")), List.of(doc("b"), doc("c"))), 60, 2);

        assertThat(fused).extracting(Document::getId).containsExactly("b", "a");
    }

    @Test
    @DisplayName("平局按 id 升序，结果确定")
    void tiesAreDeterministic() {
        List<Document> fused = MedDocumentRankFusion.fuse(
                List.of(List.of(doc("b"), doc("a")), List.of(doc("a"), doc("b"))), 60, 10);

        assertThat(fused).extracting(Document::getId).containsExactly("a", "b");
    }

    @Test
    @DisplayName("空输入返回空列表")
    void emptyYieldsEmpty() {
        assertThat(MedDocumentRankFusion.fuse(List.of(), 60, 10)).isEmpty();
        assertThat(MedDocumentRankFusion.fuse(List.of(List.of(), List.of()), 60, 10)).isEmpty();
    }

    @Test
    @DisplayName("边界：null 列表、null 文档、空 id、非法 k/topN 一律拒绝")
    void invalidArgumentsAreRefused() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> MedDocumentRankFusion.fuse(null, 60, 10))
                .withMessageContaining("rankings");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> MedDocumentRankFusion.fuse(Arrays.asList(List.of(doc("a")), null), 60, 10))
                .withMessageContaining("ranking");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> MedDocumentRankFusion.fuse(List.of(Arrays.asList(doc("a"), null)), 60, 10))
                .withMessageContaining("document");
        Document blankId = mock(Document.class);
        when(blankId.getId()).thenReturn(" ");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> MedDocumentRankFusion.fuse(List.of(List.of(blankId)), 60, 10))
                .withMessageContaining("blank");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> MedDocumentRankFusion.fuse(List.of(List.of(doc("a"))), 0, 10))
                .withMessageContaining("k");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> MedDocumentRankFusion.fuse(List.of(List.of(doc("a"))), 60, 0))
                .withMessageContaining("topN");
    }
}
