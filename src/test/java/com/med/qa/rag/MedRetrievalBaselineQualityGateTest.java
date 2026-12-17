package com.med.qa.rag;

import com.med.qa.integration.DeterministicEmbeddingModel;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * 离线运行整份黄金集并执行聚合门禁，不需要 Docker。
 *
 * <h2>与集成评测的关系</h2>
 * <p>{@code MedRetrievalBaselineIntegrationTest} 在真实 PostgreSQL + pgvector 上跑同一份黄金集，
 * 是端到端证明；本测试用同一份冻结语料（{@link RetrievalBaselineCorpus}）与同一个确定性
 * embedding 替身（{@link DeterministicEmbeddingModel}），在内存里复现同样的余弦排序、
 * 作用域过滤与 Top-K 截断。两者不是重复：集成评测需要 Docker，在没有它的构建里会被跳过；
 * 本测试每次构建都运行，因此黄金集本身和 {@link RetrievalQualityGate} 的阈值不可能悄悄失效。</p>
 *
 * <h2>它断言什么</h2>
 * <ul>
 *   <li>整份黄金集在冻结语料上全部通过（单条用例的召回、越权红线、可选首位文档）；</li>
 *   <li>聚合指标达到门禁阈值；</li>
 *   <li>门禁真的能拦住退化：把返回顺序倒过来，NDCG 与 MRR 必须跌破阈值；</li>
 *   <li>标注完整：用例名唯一、引用的文档都在语料里、期望文档可达、禁止文档确实在作用域外，
 *       且每条用例都记录了来源。</li>
 * </ul>
 */
class MedRetrievalBaselineQualityGateTest {

    private static final String RESOURCE = "rag/retrieval-baseline.json";

    private static MedRetrievalBaseline baseline;
    private static Map<String, RetrievalBaselineCorpus.CorpusDocument> corpus;
    private static Map<String, float[]> documentVectors;
    private static DeterministicEmbeddingModel embeddingModel;
    private static MedRetrievalBaselineEvaluator evaluator;

    @BeforeAll
    static void loadFixture() throws IOException {
        baseline = new MedRetrievalBaselineLoader().load(new ClassPathResource(RESOURCE));
        corpus = RetrievalBaselineCorpus.documents();
        embeddingModel = new DeterministicEmbeddingModel(RetrievalBaselineCorpus.EMBEDDING_DIMENSIONS);
        documentVectors = corpus.values().stream().collect(Collectors.toUnmodifiableMap(
                RetrievalBaselineCorpus.CorpusDocument::id,
                document -> embeddingModel.embedText(document.text())));
        // 检索由本类的内存索引完成，生产服务只作为评估器的必需协作者存在。
        evaluator = new MedRetrievalBaselineEvaluator(mock(MedRetrievalService.class));
    }

    @Test
    @DisplayName("the shipped golden set passes on the frozen corpus and clears the aggregate gate")
    void theShippedGoldenSetPassesOnTheFrozenCorpus() {
        MedRetrievalBaselineReport report = evaluator.evaluate(baseline,
                MedRetrievalBaselineQualityGateTest::retrieve);

        assertThat(report.passed()).as(report.failureSummary()).isTrue();
        assertThat(report.caseCount()).isEqualTo(baseline.caseCount());
        assertThat(report.meanRecall()).isEqualTo(1.0d);
        assertThat(report.meanReciprocalRank()).isEqualTo(1.0d);
        assertThat(report.meanNdcgAtK(RetrievalQualityGate.NDCG_K)).isEqualTo(1.0d);
        RetrievalQualityGate.assertPasses(report);
    }

    @Test
    @DisplayName("the gate rejects a reversed ranking, so NDCG and MRR are really guarded")
    void theGateRejectsAReversedRanking() {
        MedRetrievalBaselineReport report = evaluator.evaluate(baseline,
                baselineCase -> reversed(retrieve(baselineCase)));

        List<String> violations = RetrievalQualityGate.violations(report);
        assertThat(violations).anyMatch(violation -> violation.contains("NDCG@10"));
        assertThat(violations).anyMatch(violation -> violation.contains("reciprocal rank"));
        assertThatThrownBy(() -> RetrievalQualityGate.assertPasses(report))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("NDCG@10");
    }

    @Test
    @DisplayName("the gate rejects an empty retrieval on all three metrics")
    void theGateRejectsAnEmptyRetrieval() {
        MedRetrievalBaselineReport report = evaluator.evaluate(baseline, baselineCase -> List.of());

        assertThat(RetrievalQualityGate.violations(report)).hasSize(3);
        assertThatThrownBy(() -> RetrievalQualityGate.assertPasses(report))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("mean recall");
    }

    @Test
    @DisplayName("every case is complete: unique name, a source, and annotations that exist in the corpus")
    void everyCaseIsCompleteAndAnnotatesExistingDocuments() {
        List<String> names = baseline.caseNames();
        assertThat(Set.copyOf(names)).hasSize(names.size());

        for (MedRetrievalBaselineCase baselineCase : baseline.cases()) {
            assertThat(baselineCase.source())
                    .as("case '%s' does not record where it came from", baselineCase.name())
                    .isNotBlank();
            for (String expected : baselineCase.expectedDocumentIds()) {
                assertThat(corpus).as("case '%s' expects an unknown document", baselineCase.name())
                        .containsKey(expected);
                assertThat(inScope(baselineCase, expected))
                        .as("case '%s' expects '%s', which its own scope cannot reach",
                                baselineCase.name(), expected)
                        .isTrue();
            }
            for (String forbidden : baselineCase.forbiddenDocumentIds()) {
                assertThat(corpus).as("case '%s' forbids an unknown document", baselineCase.name())
                        .containsKey(forbidden);
                assertThat(inScope(baselineCase, forbidden))
                        .as("case '%s' forbids '%s', which its own scope would return",
                                baselineCase.name(), forbidden)
                        .isFalse();
            }
        }
    }

    /**
     * 在内存索引上执行一条用例：按作用域过滤、按余弦相似度降序、截断到 Top-K。
     *
     * @param baselineCase 用例，不能为 {@code null}
     * @return 按相关性排序的文档 id，永不 {@code null}
     */
    private static List<String> retrieve(MedRetrievalBaselineCase baselineCase) {
        float[] queryVector = embeddingModel.embedText(baselineCase.query());
        return corpus.values().stream()
                .filter(document -> inScope(baselineCase, document.id()))
                .map(document -> Map.entry(document.id(),
                        cosine(queryVector, documentVectors.get(document.id()))))
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(baselineCase.topK())
                .map(Map.Entry::getKey)
                .toList();
    }

    /**
     * 用生产谓词判断用例作用域能否到达某篇语料文档。
     *
     * @param baselineCase 用例
     * @param documentId   语料文档 id
     * @return 文档在用例作用域内时为 {@code true}
     */
    private static boolean inScope(MedRetrievalBaselineCase baselineCase, String documentId) {
        return MedRetrievalFilters.matches(corpus.get(documentId).scope().toMetadata(),
                baselineCase.scope(), baselineCase.includeSharedDocuments());
    }

    /**
     * 计算两个已归一化向量的余弦相似度。
     *
     * @param left  向量，不能为 {@code null}
     * @param right 同宽向量，不能为 {@code null}
     * @return 点积即余弦相似度
     */
    private static double cosine(float[] left, float[] right) {
        double dot = 0.0d;
        for (int index = 0; index < left.length; index++) {
            dot += (double) left[index] * right[index];
        }
        return dot;
    }

    /**
     * 反转一个排序，用于证明门禁能发现排序退化。
     *
     * @param identifiers 原始排序，不能为 {@code null}
     * @return 反转后的新列表，永不 {@code null}
     */
    private static List<String> reversed(List<String> identifiers) {
        List<String> copy = new ArrayList<>(identifiers);
        Collections.reverse(copy);
        return List.copyOf(copy);
    }
}
