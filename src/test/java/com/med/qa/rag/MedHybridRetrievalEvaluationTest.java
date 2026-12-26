package com.med.qa.rag;

import com.med.qa.integration.DeterministicEmbeddingModel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 混合检索在冻结黄金集上的前后对比。
 *
 * <h2>为什么要做离线的对比</h2>
 * <p>权威评估是 {@code MedRetrievalBaselineIntegrationTest}：真实 PostgreSQL + pgvector、
 * 真实向量表与过滤器。它需要 Docker，单元测试环境里起不了容器。本套测试用一个确定性的替身
 * 复现同一套输入（同一份 {@code rag/retrieval-baseline.json}、同一份冻结语料、同一个
 * {@link DeterministicEmbeddingModel}），并走<em>真实</em>的
 * {@link MedRetrievalService} → {@link MedLexicalFusion} → {@link MedDocumentRankFusion} 链路，
 * 分别计算纯向量基线与「向量 + 关键词 + RRF」的 recall@k / NDCG@k / MRR，
 * 证明开启混合检索不会让基线变差。它不替代集成测试，只让回归在离线构建里也能被看见。</p>
 *
 * <h2>替身替换了什么</h2>
 * <ul>
 *   <li>向量存储：{@link DenseCorpusVectorStore}，用确定性 embedding 算余弦相似度，
 *       并用生产代码 {@link MedMetadataFilter} 对 {@code SearchRequest} 的过滤表达式求值
 *       ——隔离谓词因此是真的被执行，而不是被忽略；</li>
 *   <li>关键词通道：与生产实现相同的隔离谓词、附加过滤和词集合覆盖比例。</li>
 * </ul>
 */
class MedHybridRetrievalEvaluationTest {

    private static final String BASELINE_RESOURCE = "rag/retrieval-baseline.json";

    private static final int DIMENSIONS = 256;

    private static final int NDCG_K = 10;

    /**
     * 一条冻结语料。
     *
     * @param id    文档标识
     * @param scope 隔离标签
     * @param text  文档原文
     */
    private record CorpusDocument(String id, MedDocumentScope scope, String text) {
    }

    @Test
    @DisplayName("开启混合检索后 recall@k / NDCG@k / MRR 都不低于纯向量基线")
    void hybridDoesNotRegressTheGoldenSet() throws IOException {
        MedRetrievalBaseline baseline = loadBaseline();
        Reports reports = evaluate(corpus(), baseline);

        System.out.printf("[retrieval-eval] cases=%d dense: recall=%.4f ndcg@%d=%.4f mrr=%.4f "
                        + "citation=%.4f refusal=%.4f%n", baseline.caseCount(), reports.denseRecall(),
                NDCG_K, reports.denseNdcg(), reports.denseMrr(), reports.denseCitation(),
                reports.denseRefusal());
        System.out.printf("[retrieval-eval] cases=%d hybrid: recall=%.4f ndcg@%d=%.4f mrr=%.4f "
                        + "citation=%.4f refusal=%.4f%n", baseline.caseCount(), reports.hybridRecall(),
                NDCG_K, reports.hybridNdcg(), reports.hybridMrr(), reports.hybridCitation(),
                reports.hybridRefusal());

        assertThat(reports.hybridRecall()).isGreaterThanOrEqualTo(reports.denseRecall());
        assertThat(reports.hybridNdcg()).isGreaterThanOrEqualTo(reports.denseNdcg());
        assertThat(reports.hybridMrr()).isGreaterThanOrEqualTo(reports.denseMrr());
        assertThat(reports.hybrid().passed()).isEqualTo(reports.dense().passed());
    }

    @Test
    @DisplayName("语料带干扰文档时，混合检索把 NDCG@10 抬到纯向量之上")
    void hybridImprovesNdcgWhenTheDenseRankingHasNoise() throws IOException {
        MedRetrievalBaseline baseline = loadBaseline();
        List<CorpusDocument> corpus = new ArrayList<>(corpus());
        corpus.addAll(distractors());

        Reports reports = evaluate(corpus, baseline);

        System.out.printf("[retrieval-eval+noise] dense: recall=%.4f ndcg@%d=%.4f mrr=%.4f%n",
                reports.denseRecall(), NDCG_K, reports.denseNdcg(), reports.denseMrr());
        System.out.printf("[retrieval-eval+noise] hybrid: recall=%.4f ndcg@%d=%.4f mrr=%.4f%n",
                reports.hybridRecall(), NDCG_K, reports.hybridNdcg(), reports.hybridMrr());

        assertThat(reports.hybridNdcg()).isGreaterThan(reports.denseNdcg());
        assertThat(reports.hybridRecall()).isGreaterThanOrEqualTo(reports.denseRecall());
    }

    private static MedRetrievalBaseline loadBaseline() throws IOException {
        return new MedRetrievalBaselineLoader().load(new ClassPathResource(BASELINE_RESOURCE));
    }

    /** 一次评估的四个聚合值。 */
    private record Reports(MedRetrievalBaselineReport dense, MedRetrievalBaselineReport hybrid) {

        double denseRecall() {
            return dense.meanRecall();
        }

        double hybridRecall() {
            return hybrid.meanRecall();
        }

        double denseNdcg() {
            return dense.meanNdcgAtK(NDCG_K);
        }

        double hybridNdcg() {
            return hybrid.meanNdcgAtK(NDCG_K);
        }

        double denseMrr() {
            return dense.meanReciprocalRank();
        }

        double hybridMrr() {
            return hybrid.meanReciprocalRank();
        }

        double denseCitation() {
            return dense.meanCitationHitRate();
        }

        double hybridCitation() {
            return hybrid.meanCitationHitRate();
        }

        double denseRefusal() {
            return dense.refusalRate();
        }

        double hybridRefusal() {
            return hybrid.refusalRate();
        }
    }

    private static Reports evaluate(List<CorpusDocument> corpus, MedRetrievalBaseline baseline) {
        VectorStore vectorStore = new DenseCorpusVectorStore(corpus,
                new DeterministicEmbeddingModel(DIMENSIONS));
        MedKeywordSearch keywordChannel = keywordChannel(corpus);
        MedRetrievalProperties retrievalProperties = new MedRetrievalProperties();

        MedHybridProperties off = new MedHybridProperties();
        off.setEnabled(false);
        MedRetrievalService denseService = new MedRetrievalService(vectorStore, retrievalProperties,
                new MedLexicalFusion(off, keywordChannel));
        MedRetrievalService hybridService = new MedRetrievalService(vectorStore, retrievalProperties,
                new MedLexicalFusion(new MedHybridProperties(), keywordChannel));

        return new Reports(
                new MedRetrievalBaselineEvaluator(denseService).evaluate(baseline),
                new MedRetrievalBaselineEvaluator(hybridService).evaluate(baseline));
    }

    /**
     * 在冻结语料上按确定性 embedding 的余弦相似度排序的向量存储。
     *
     * <p>过滤表达式由生产代码 {@link MedMetadataFilter} 求值，因此隔离不是靠「语料里没有越权文档」
     * 碰巧成立，而是真的被搜索请求里的谓词筛过。</p>
     */
    private static final class DenseCorpusVectorStore implements VectorStore {

        private final List<CorpusDocument> corpus;
        private final DeterministicEmbeddingModel embeddingModel;

        private DenseCorpusVectorStore(List<CorpusDocument> corpus,
                                       DeterministicEmbeddingModel embeddingModel) {
            this.corpus = corpus;
            this.embeddingModel = embeddingModel;
        }

        @Override
        public List<Document> similaritySearch(SearchRequest request) {
            float[] queryVector = embeddingModel.embedText(request.getQuery());
            return corpus.stream()
                    .filter(document -> MedMetadataFilter.matches(document.scope().toMetadata(),
                            request.getFilterExpression()))
                    .map(document -> Map.entry(document,
                            cosine(queryVector, embeddingModel.embedText(document.text()))))
                    // 官方 PgVectorStore 用 embedding <=> ? < 1 - threshold，等于 0 的相似度会被排除，
                    // 内存评估必须采用同一严格比较，否则离线全绿而真实索引漏召回。
                    .filter(entry -> entry.getValue() > request.getSimilarityThreshold())
                    .sorted(Map.Entry.<CorpusDocument, Double>comparingByValue(Comparator.reverseOrder())
                            .thenComparing(entry -> entry.getKey().id()))
                    .limit(request.getTopK())
                    .map(entry -> toDocument(entry.getKey()))
                    .toList();
        }

        @Override
        public void add(List<Document> documents) {
            throw new UnsupportedOperationException("read-only evaluation store");
        }

        @Override
        public void delete(List<String> idList) {
            throw new UnsupportedOperationException("read-only evaluation store");
        }

        @Override
        public void delete(Filter.Expression filterExpression) {
            throw new UnsupportedOperationException("read-only evaluation store");
        }
    }

    /**
     * 内存版关键词通道：与生产实现相同的隔离、附加过滤与覆盖比例打分。
     *
     * @param corpus 冻结语料
     * @return 关键词通道，永不 {@code null}
     */
    private static MedKeywordSearch keywordChannel(List<CorpusDocument> corpus) {
        return (query, topK) -> {
            Set<String> queryTokens = MedQueryTokenizer.tokenize(query.getText());
            if (queryTokens.isEmpty()) {
                return List.of();
            }
            return corpus.stream()
                    .filter(document -> MedRetrievalFilters.matches(document.scope().toMetadata(),
                            query.getScope(), query.isIncludeSharedDocuments()))
                    .filter(document -> MedMetadataFilter.matches(document.scope().toMetadata(),
                            query.getAdditionalFilter()))
                    .map(document -> Map.entry(document, coverage(queryTokens, document.text())))
                    .filter(entry -> entry.getValue() > 0)
                    .sorted(Map.Entry.<CorpusDocument, Integer>comparingByValue(Comparator.reverseOrder())
                            .thenComparing(entry -> entry.getKey().id()))
                    .limit(topK)
                    .map(entry -> toDocument(entry.getKey()))
                    .toList();
        };
    }

    private static int coverage(Set<String> queryTokens, String text) {
        Set<String> documentTokens = MedQueryTokenizer.tokenize(text);
        return (int) queryTokens.stream().filter(documentTokens::contains).count();
    }

    private static double cosine(float[] left, float[] right) {
        double dot = 0.0d;
        for (int index = 0; index < left.length; index++) {
            dot += (double) left[index] * right[index];
        }
        return dot;
    }

    private static Document toDocument(CorpusDocument document) {
        return Document.builder()
                .id(document.id())
                .text(document.text())
                .metadata(document.scope().toMetadata())
                .build();
    }

    /**
     * 与 {@code MedRetrievalBaselineIntegrationTest} 相同的冻结语料。
     *
     * @return 语料，永不 {@code null}
     */
    private static List<CorpusDocument> corpus() {
        List<CorpusDocument> documents = new ArrayList<>();
        documents.add(new CorpusDocument("doc-baseline-guide-hypertension",
                MedDocumentScope.ofDepartment("tenant-a", "dept-cardio"),
                "高血压 诊疗 指南 首选 药物 钙通道阻滞剂 随访 复诊"));
        documents.add(new CorpusDocument("doc-baseline-record-patient-1",
                MedDocumentScope.ofPatient("tenant-a", "dept-cardio", "patient-1"),
                "患者 高血压 用药 记录 钙通道阻滞剂 依从性"));
        documents.add(new CorpusDocument("doc-baseline-record-patient-2",
                MedDocumentScope.ofPatient("tenant-a", "dept-cardio", "patient-2"),
                "患者 糖尿病 用药 记录 二甲双胍 血糖"));
        documents.add(new CorpusDocument("doc-baseline-guide-diabetes",
                MedDocumentScope.ofDepartment("tenant-a", "dept-cardio"),
                "糖尿病 诊疗 指南 首选 药物 二甲双胍 随访 复诊"));
        documents.add(new CorpusDocument("doc-baseline-guide-stroke",
                MedDocumentScope.ofDepartment("tenant-a", "dept-neuro"),
                "脑卒中 诊疗 指南 首选 药物 阿司匹林 随访"));
        documents.add(new CorpusDocument("doc-baseline-guide-hypertension-b",
                MedDocumentScope.ofDepartment("tenant-b", "dept-cardio"),
                "高血压 诊疗 指南 首选 药物 血管紧张素 随访 复诊"));
        return List.copyOf(documents);
    }

    /**
     * 与任何基线问题都无词法交集的干扰文档，用来让稠密通道的排序不再满分。
     *
     * <p>它们全都在某个用例的 scope 之内（不会被判成越权），只是与问题无关；
     * 关键词通道对它们的命中为零，因此不返回它们。</p>
     *
     * @return 干扰文档，永不 {@code null}
     */
    private static List<CorpusDocument> distractors() {
        List<CorpusDocument> documents = new ArrayList<>();
        MedDocumentScope cardioShared = MedDocumentScope.ofDepartment("tenant-a", "dept-cardio");
        MedDocumentScope cardioPatientOne =
                MedDocumentScope.ofPatient("tenant-a", "dept-cardio", "patient-1");
        MedDocumentScope neuroShared = MedDocumentScope.ofDepartment("tenant-a", "dept-neuro");
        MedDocumentScope tenantBShared = MedDocumentScope.ofDepartment("tenant-b", "dept-cardio");
        String[] texts = {
                "骨科 术后 康复 训练 计划",
                "眼科 视力 检查 报告",
                "皮肤科 皮疹 护理 建议",
                "儿科 疫苗 接种 安排",
                "口腔科 牙周 治疗 方案",
                "康复科 步态 训练 记录",
        };
        for (int index = 0; index < texts.length; index++) {
            documents.add(new CorpusDocument("doc-noise-cardio-shared-" + index, cardioShared, texts[index]));
            documents.add(new CorpusDocument("doc-noise-cardio-patient-" + index,
                    cardioPatientOne, texts[texts.length - 1 - index]));
            documents.add(new CorpusDocument("doc-noise-neuro-shared-" + index, neuroShared, texts[index]));
            documents.add(new CorpusDocument("doc-noise-tenant-b-shared-" + index,
                    tenantBShared, texts[texts.length - 1 - index]));
        }
        return List.copyOf(documents);
    }
}
