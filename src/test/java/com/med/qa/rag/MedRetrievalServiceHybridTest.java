package com.med.qa.rag;

import com.med.qa.common.exception.BizException;
import com.med.qa.common.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 混合检索接入真实检索链路的测试。
 *
 * <p>向量库是 mock：这里只验证「融合层确实作用在 MedRetrievalService 的返回结果上」、
 * 「关闭时行为与纯向量检索一致」以及「融合层不改变隔离校验」。相似度计算本身属于 Spring AI，
 * 不在本项目测试。</p>
 */
@ExtendWith(MockitoExtension.class)
class MedRetrievalServiceHybridTest {

    private static final MedDocumentScope PATIENT_SCOPE =
            MedDocumentScope.ofPatient("hosp1", "cardio", "p9001");

    @Mock
    private VectorStore vectorStore;

    private static Document document(String id, String text) {
        return document(id, text, "p9001");
    }

    private static Document document(String id, String text, String patientTag) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put(MedDocumentScope.METADATA_TENANT_ID, "hosp1");
        metadata.put(MedDocumentScope.METADATA_DEPT_ID, "cardio");
        metadata.put(MedDocumentScope.METADATA_PATIENT_ID, patientTag);
        return Document.builder().id(id).text(text).metadata(metadata).build();
    }

    /** 一个按问题词覆盖率排序的关键词通道替身，模拟真实通道的排序职责。 */
    private static MedKeywordSearch overlapChannel(List<Document> corpus) {
        return (query, topK) -> {
            Set<String> queryTokens = MedQueryTokenizer.tokenize(query.getText());
            return corpus.stream()
                    .map(candidate -> Map.entry(candidate, matchedTokens(queryTokens, candidate)))
                    .filter(entry -> entry.getValue() > 0)
                    .sorted(Map.Entry.<Document, Integer>comparingByValue(
                            Comparator.reverseOrder()).thenComparing(entry -> entry.getKey().getId()))
                    .limit(topK)
                    .map(Map.Entry::getKey)
                    .toList();
        };
    }

    private static int matchedTokens(Set<String> queryTokens, Document candidate) {
        Set<String> candidateTokens = MedQueryTokenizer.tokenize(candidate.getText());
        return (int) queryTokens.stream().filter(candidateTokens::contains).count();
    }

    @Test
    @DisplayName("开启混合检索后，字面命中更高的文档排到前面")
    void keywordChannelPromotesMatch() {
        MedHybridProperties hybrid = new MedHybridProperties();
        List<Document> corpus = List.of(document("d1", "高血压患者"), document("d2", "糖尿病患者"));
        MedRetrievalService service = new MedRetrievalService(vectorStore,
                new MedRetrievalProperties(), new MedLexicalFusion(hybrid, overlapChannel(corpus)));
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(
                List.of(document("d2", "糖尿病患者"), document("d1", "高血压患者")));

        List<Document> result = service.search("高血压", PATIENT_SCOPE);

        assertThat(result).extracting(Document::getId).containsExactly("d1", "d2");
    }

    @Test
    @DisplayName("关闭时保持向量库原序，行为与纯向量检索一致")
    void disabledKeepsDenseOrder() {
        MedHybridProperties hybrid = new MedHybridProperties();
        hybrid.setEnabled(false);
        List<Document> corpus = List.of(document("d1", "高血压患者"), document("d2", "糖尿病患者"));
        MedRetrievalService service = new MedRetrievalService(vectorStore,
                new MedRetrievalProperties(), new MedLexicalFusion(hybrid, overlapChannel(corpus)));
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(
                List.of(document("d2", "糖尿病患者"), document("d1", "高血压患者")));

        List<Document> result = service.search("高血压", PATIENT_SCOPE);

        assertThat(result).extracting(Document::getId).containsExactly("d2", "d1");
    }

    @Test
    @DisplayName("关键词通道不可用时退回纯向量结果，检索不报错")
    void unavailableKeywordChannelFallsBackToDense() {
        MedKeywordSearch failing = (query, topK) -> {
            throw new IllegalStateException("postgres is down");
        };
        MedRetrievalService service = new MedRetrievalService(vectorStore,
                new MedRetrievalProperties(), new MedLexicalFusion(new MedHybridProperties(), failing));
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(
                List.of(document("d2", "糖尿病患者"), document("d1", "高血压患者")));

        List<Document> result = service.search("高血压", PATIENT_SCOPE);

        assertThat(result).extracting(Document::getId).containsExactly("d2", "d1");
    }

    @Test
    @DisplayName("融合层把 NDCG@10 从稠密基线往上抬（同一 golden set 前后对比）")
    void hybridImprovesNdcg() {        MedRetrievalBaseline baseline = new MedRetrievalBaseline("hybrid-proof", "1", List.of(
                new MedRetrievalBaselineCase("c1", PATIENT_SCOPE, "高血压", 10, true,
                        List.of("d1"), null, List.of(), 0.5d),
                new MedRetrievalBaselineCase("c2", PATIENT_SCOPE, "糖尿病", 10, true,
                        List.of("d4"), null, List.of(), 0.5d)));
        List<Document> corpus = List.of(
                document("d2", "糖尿病患者"), document("d1", "高血压患者"),
                document("d3", "无关文本"), document("d4", "糖尿病随访"));
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(
                List.of(document("d2", "糖尿病患者"), document("d1", "高血压患者"),
                        document("d3", "无关文本"), document("d4", "糖尿病随访")));

        MedHybridProperties off = new MedHybridProperties();
        off.setEnabled(false);
        MedRetrievalService dense = new MedRetrievalService(vectorStore,
                new MedRetrievalProperties(), new MedLexicalFusion(off, overlapChannel(corpus)));
        MedRetrievalService fused = new MedRetrievalService(vectorStore,
                new MedRetrievalProperties(),
                new MedLexicalFusion(new MedHybridProperties(), overlapChannel(corpus)));

        double denseNdcg = new MedRetrievalBaselineEvaluator(dense)
                .evaluate(baseline).meanNdcgAtK(10);
        double fusedNdcg = new MedRetrievalBaselineEvaluator(fused)
                .evaluate(baseline).meanNdcgAtK(10);

        assertThat(fusedNdcg).isGreaterThan(denseNdcg);
    }

    @Test
    @DisplayName("两个通道收到同一套隔离条件：向量过滤表达式与关键词 query 一致")
    void bothChannelsShareTheIsolationFilter() {
        AtomicReference<MedRetrievalQuery> keywordQuery = new AtomicReference<>();
        MedKeywordSearch capturing = (query, topK) -> {
            keywordQuery.set(query);
            return List.of();
        };
        MedRetrievalService service = new MedRetrievalService(vectorStore, new MedRetrievalProperties(),
                new MedLexicalFusion(new MedHybridProperties(), capturing));
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(
                List.of(document("d1", "高血压")));
        Filter.Expression extra = new FilterExpressionBuilder().eq("status", "active").build();
        MedRetrievalQuery query = MedRetrievalQuery.builder("高血压", PATIENT_SCOPE)
                .additionalFilter(extra)
                .build();

        service.search(query);

        ArgumentCaptor<SearchRequest> request = ArgumentCaptor.forClass(SearchRequest.class);
        verify(vectorStore).similaritySearch(request.capture());
        assertThat(request.getValue().getFilterExpression()).isEqualTo(
                MedRetrievalFilters.and(MedRetrievalFilters.scope(PATIENT_SCOPE, true), extra));
        assertThat(keywordQuery.get()).isSameAs(query);
        assertThat(keywordQuery.get().getScope()).isEqualTo(PATIENT_SCOPE);
        assertThat(keywordQuery.get().getAdditionalFilter()).isEqualTo(extra);
    }

    @Test
    @DisplayName("关键词通道返回越权文档时，检索仍然 fail closed")
    void outOfScopeKeywordDocumentAbortsRetrieval() {
        MedKeywordSearch leaking = (query, topK) -> List.of(document("leak", "高血压", "p9002"));
        MedRetrievalService service = new MedRetrievalService(vectorStore, new MedRetrievalProperties(),
                new MedLexicalFusion(new MedHybridProperties(), leaking));
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(
                List.of(document("d1", "高血压")));

        assertThatExceptionOfType(BizException.class)
                .isThrownBy(() -> service.search("高血压", PATIENT_SCOPE))
                .satisfies(ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR))
                .withMessageContaining("outside the requested scope");
    }
}
