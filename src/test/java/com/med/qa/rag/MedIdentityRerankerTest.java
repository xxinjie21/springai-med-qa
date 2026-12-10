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
 * {@link MedIdentityReranker} 的单元测试。
 *
 * <p>默认重排器必须是「零行为」：顺序不变、只去重、只截断、边界明确。</p>
 */
class MedIdentityRerankerTest {

    private final MedIdentityReranker reranker = new MedIdentityReranker();

    private static Document doc(String id) {
        return Document.builder().id(id).text("text-" + id).build();
    }

    @Test
    @DisplayName("不改变已有的相关性顺序")
    void keepsOrder() {
        List<Document> reranked = reranker.rerank("q",
                List.of(doc("a"), doc("b"), doc("c")), 10);

        assertThat(reranked).extracting(Document::getId).containsExactly("a", "b", "c");
    }

    @Test
    @DisplayName("重复 id 只保留第一次出现")
    void deduplicatesKeepingFirst() {
        Document first = doc("a");
        List<Document> reranked = reranker.rerank("q",
                List.of(first, doc("a"), doc("b")), 10);

        assertThat(reranked).hasSize(2);
        assertThat(reranked.get(0)).isSameAs(first);
    }

    @Test
    @DisplayName("按 topN 截断")
    void truncates() {
        assertThat(reranker.rerank("q", List.of(doc("a"), doc("b"), doc("c")), 2))
                .extracting(Document::getId).containsExactly("a", "b");
    }

    @Test
    @DisplayName("空输入返回空列表")
    void emptyYieldsEmpty() {
        assertThat(reranker.rerank(null, List.of(), 10)).isEmpty();
    }

    @Test
    @DisplayName("边界：null 候选、null 文档、空 id、非法 topN 一律拒绝")
    void invalidArgumentsAreRefused() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> reranker.rerank("q", null, 10))
                .withMessageContaining("candidates");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> reranker.rerank("q", Arrays.asList(doc("a"), null), 10))
                .withMessageContaining("document");
        Document blankId = mock(Document.class);
        when(blankId.getId()).thenReturn(" ");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> reranker.rerank("q", List.of(blankId), 10))
                .withMessageContaining("blank");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> reranker.rerank("q", List.of(doc("a")), 0))
                .withMessageContaining("topN");
    }
}
