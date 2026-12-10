package com.med.qa.rag;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 词法融合接入真实检索链路的测试。
 *
 * <p>向量库是 mock：这里只验证「融合层确实作用在 MedRetrievalService 的返回结果上」，
 * 以及关闭时行为与纯向量检索一致。相似度计算本身属于 Spring AI，不在本项目测试。</p>
 */
@ExtendWith(MockitoExtension.class)
class MedRetrievalServiceHybridTest {

    private static final MedDocumentScope PATIENT_SCOPE =
            MedDocumentScope.ofPatient("hosp1", "cardio", "p9001");

    @Mock
    private VectorStore vectorStore;

    private static Document document(String id, String text) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put(MedDocumentScope.METADATA_TENANT_ID, "hosp1");
        metadata.put(MedDocumentScope.METADATA_DEPT_ID, "cardio");
        metadata.put(MedDocumentScope.METADATA_PATIENT_ID, "p9001");
        return Document.builder().id(id).text(text).metadata(metadata).build();
    }

    @Test
    @DisplayName("开启词法融合后，字面命中更高的文档排到前面")
    void lexicalFusionPromotesMatch() {
        MedHybridProperties hybrid = new MedHybridProperties();
        hybrid.setEnabled(true);
        MedRetrievalService service = new MedRetrievalService(
                vectorStore, new MedRetrievalProperties(), new MedLexicalFusion(hybrid));
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(
                document("d2", "糖尿病患者"), document("d1", "高血压患者")));

        List<Document> result = service.search("高血压", PATIENT_SCOPE);

        assertThat(result).extracting(Document::getId).containsExactly("d1", "d2");
    }

    @Test
    @DisplayName("关闭时保持向量库原序，行为与纯向量检索一致")
    void disabledKeepsDenseOrder() {
        MedRetrievalService service = new MedRetrievalService(
                vectorStore, new MedRetrievalProperties(),
                new MedLexicalFusion(new MedHybridProperties()));
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(
                document("d2", "糖尿病患者"), document("d1", "高血压患者")));

        List<Document> result = service.search("高血压", PATIENT_SCOPE);

        assertThat(result).extracting(Document::getId).containsExactly("d2", "d1");
    }

    @Test
    @DisplayName("词法融合把 NDCG@10 从稠密基线往上抬（同一 golden set 前后对比）")
    void lexicalFusionImprovesNdcg() {
        MedRetrievalBaseline baseline = new MedRetrievalBaseline("hybrid-proof", "1", List.of(
                new MedRetrievalBaselineCase("c1", PATIENT_SCOPE, "高血压", 10, true,
                        List.of("d1"), null, List.of(), 0.5d),
                new MedRetrievalBaselineCase("c2", PATIENT_SCOPE, "糖尿病", 10, true,
                        List.of("d4"), null, List.of(), 0.5d)));
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(
                document("d2", "糖尿病患者"), document("d1", "高血压患者"),
                document("d3", "无关文本"), document("d4", "糖尿病随访")));

        MedHybridProperties off = new MedHybridProperties();
        MedHybridProperties on = new MedHybridProperties();
        on.setEnabled(true);
        MedRetrievalService dense = new MedRetrievalService(
                vectorStore, new MedRetrievalProperties(), new MedLexicalFusion(off));
        MedRetrievalService fused = new MedRetrievalService(
                vectorStore, new MedRetrievalProperties(), new MedLexicalFusion(on));

        double denseNdcg = new MedRetrievalBaselineEvaluator(dense)
                .evaluate(baseline).meanNdcgAtK(10);
        double fusedNdcg = new MedRetrievalBaselineEvaluator(fused)
                .evaluate(baseline).meanNdcgAtK(10);

        assertThat(fusedNdcg).isGreaterThan(denseNdcg);
    }
}
