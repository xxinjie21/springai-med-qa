package com.med.qa.rag;

import org.springframework.lang.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The measured outcome of one {@link MedRetrievalBaselineCase} against what a retrieval actually
 * returned.
 *
 * <h2>What is measured</h2>
 * <p>只使用返回文档的标识符。不检查分数、距离或文本，因为检索排序由官方 {@code PgVectorStore}
 * 产生，不是本项目重新推导的东西。结果从有序标识符列表计算四个运维可行动的数值：</p>
 * <ul>
 *   <li>{@link #recall()} — fraction of the expected documents that came back;</li>
 *   <li>{@link #firstHitRank()} — 1-based rank of the first expected document, {@code 0} when none
 *       came back;</li>
 *   <li>{@link #reciprocalRank()} — {@code 1 / firstHitRank}, the per-case term of a mean reciprocal
 *       rank;</li>
 *   <li>{@link #ndcgAtK(int)} — rank-sensitive gain, the number a reranker or hybrid-retrieval
 *       change must move to be called an improvement;</li>
 *   <li>{@link #forbiddenHitDocumentIds()} — documents that must never have been returned.</li>
 * </ul>
 *
 * <h2>Why a forbidden hit is not just a recall miss</h2>
 * <p>Returning too little and returning something out of scope are different failures with different
 * severities. The first degrades an answer; the second is a data-isolation breach, which is why it is
 * reported separately and can never be compensated by a good recall.</p>
 *
 * <h2>A negative case and recall</h2>
 * <p>When the case expects nothing, recall is defined as {@code 1.0}: there is nothing to find, so
 * the only thing that can go wrong is a forbidden document coming back. {@link #hasExpectations()}
 * lets an aggregate leave such a case out of its mean reciprocal rank instead of counting a
 * meaningless zero.</p>
 *
 * <p>Instances are immutable and safe to share.</p>
 */
public record MedRetrievalBaselineCaseResult(
        String caseName,
        List<String> retrievedDocumentIds,
        List<String> hitDocumentIds,
        List<String> missingDocumentIds,
        List<String> forbiddenHitDocumentIds,
        @Nullable String topDocumentId,
        int firstHitRank,
        double recall,
        double reciprocalRank,
        boolean passed,
        List<String> failureReasons) {

    /**
     * Normalises a case result.
     *
     * @throws IllegalArgumentException if the case name is blank or a list argument is {@code null}
     */
    public MedRetrievalBaselineCaseResult {
        if (caseName == null || caseName.isBlank()) {
            throw new IllegalArgumentException("case name must not be blank");
        }
        retrievedDocumentIds = copy(retrievedDocumentIds, "retrievedDocumentIds");
        hitDocumentIds = copy(hitDocumentIds, "hitDocumentIds");
        missingDocumentIds = copy(missingDocumentIds, "missingDocumentIds");
        forbiddenHitDocumentIds = copy(forbiddenHitDocumentIds, "forbiddenHitDocumentIds");
        failureReasons = copy(failureReasons, "failureReasons");
    }

    /**
     * Compares a case with the documents a retrieval returned.
     *
     * <p>The order of {@code retrievedDocumentIds} is the order the vector store ranked them in and is
     * significant: it is what makes {@link #firstHitRank()} and {@link #topDocumentId()} meaningful.</p>
     *
     * @param baselineCase          the case to check, must not be {@code null}
     * @param retrievedDocumentIds  identifiers returned by the retrieval, best first; may be
     *                              {@code null}, which is treated as "nothing came back"
     * @return the measured outcome, never {@code null}
     * @throws IllegalArgumentException if {@code baselineCase} is {@code null} or the identifier list
     *                                  holds a {@code null} or blank entry
     */
    public static MedRetrievalBaselineCaseResult of(MedRetrievalBaselineCase baselineCase,
                                                    @Nullable List<String> retrievedDocumentIds) {
        if (baselineCase == null) {
            throw new IllegalArgumentException("baselineCase must not be null");
        }
        List<String> retrieved = new ArrayList<>();
        if (retrievedDocumentIds != null) {
            for (String identifier : retrievedDocumentIds) {
                if (identifier == null || identifier.isBlank()) {
                    throw new IllegalArgumentException("retrieval returned a blank document identifier "
                            + "for baseline case '" + baselineCase.name() + '\'');
                }
                retrieved.add(identifier);
            }
        }

        Set<String> expected = new LinkedHashSet<>(baselineCase.expectedDocumentIds());
        Set<String> forbidden = new LinkedHashSet<>(baselineCase.forbiddenDocumentIds());
        Set<String> hits = new LinkedHashSet<>();
        Set<String> forbiddenHits = new LinkedHashSet<>();
        int firstHitRank = 0;
        for (int index = 0; index < retrieved.size(); index++) {
            String identifier = retrieved.get(index);
            if (expected.contains(identifier)) {
                hits.add(identifier);
                if (firstHitRank == 0) {
                    firstHitRank = index + 1;
                }
            }
            if (forbidden.contains(identifier)) {
                forbiddenHits.add(identifier);
            }
        }
        List<String> missing = baselineCase.expectedDocumentIds().stream()
                .filter(identifier -> !hits.contains(identifier))
                .toList();

        double recall = expected.isEmpty() ? 1.0d : (double) hits.size() / expected.size();
        double reciprocalRank = firstHitRank == 0 ? 0.0d : 1.0d / firstHitRank;
        String topDocumentId = retrieved.isEmpty() ? null : retrieved.get(0);

        List<String> reasons = new ArrayList<>(3);
        if (recall < baselineCase.minRecall()) {
            reasons.add("recall " + recall + " is below the required " + baselineCase.minRecall()
                    + "; missing " + missing);
        }
        if (!forbiddenHits.isEmpty()) {
            reasons.add("out-of-scope documents were returned: " + forbiddenHits);
        }
        if (baselineCase.expectedTopDocumentId() != null
                && !baselineCase.expectedTopDocumentId().equals(topDocumentId)) {
            reasons.add("the best-ranked document is '" + topDocumentId + "' but '"
                    + baselineCase.expectedTopDocumentId() + "' was expected");
        }

        return new MedRetrievalBaselineCaseResult(baselineCase.name(), retrieved, List.copyOf(hits),
                missing, List.copyOf(forbiddenHits), topDocumentId, firstHitRank, recall,
                reciprocalRank, reasons.isEmpty(), List.copyOf(reasons));
    }

    /**
     * Tells whether the case required anything to be returned.
     *
     * <p>Reconstructed from the result alone: the expected set is exactly the hits plus the misses.</p>
     *
     * @return {@code true} when at least one document was expected
     */
    public boolean hasExpectations() {
        return !hitDocumentIds.isEmpty() || !missingDocumentIds.isEmpty();
    }

    /**
     * Returns the number of documents that were expected.
     *
     * @return the size of the expected set, {@code 0} for a negative case
     */
    public int expectedCount() {
        return hitDocumentIds.size() + missingDocumentIds.size();
    }

    /**
     * Returns the citation hit rate of the returned ranking: the share of returned Top-K documents
     * that were actually expected.
     *
     * <p>这是 {@link #recall()} 的精度对偶。召回回答「期望的文档是否都回来了」，引用命中率回答
     * 「回来的文档是否都是期望的」。一次检索即使召回满分，只要夹带大量无关文档，引用命中率就会下降
     * ——而这些无关文档正是最终会被塞进大模型提示词的噪声，所以两个指标必须分开看。</p>
     *
     * <p>分母是实际返回的列表长度；空返回定义为 {@code 0.0}。重复返回同一文档时，分子分母都按出现
     * 次数计（该文档确实被返回了两次）。负样本没有期望文档，聚合时应通过
     * {@link #hasExpectations()} 将其排除。</p>
     *
     * @return the share of returned documents that are expected, within {@code [0, 1]}
     */
    public double citationHitRate() {
        if (retrievedDocumentIds.isEmpty()) {
            return 0.0d;
        }
        Set<String> expected = new LinkedHashSet<>(hitDocumentIds);
        expected.addAll(missingDocumentIds);
        long relevant = retrievedDocumentIds.stream().filter(expected::contains).count();
        return (double) relevant / retrievedDocumentIds.size();
    }

    /**
     * Tells whether a negative case was correctly answered with an empty retrieval.
     *
     * <p>负样本只断言「什么都不该回来」，所以只要返回了任何文档，就是一次拒答失败——即使返回的
     * 文档不在禁止列表里。这一点与 {@link #passed()} 不同：负样本返回一条无关文档仍然算通过
     * （没有命中禁止项），但它并没有正确拒答。有期望文档的用例永远不算拒答。</p>
     *
     * @return {@code true} only for a negative case whose retrieval returned nothing
     */
    public boolean refused() {
        return !hasExpectations() && retrievedDocumentIds.isEmpty();
    }

    /**
     * Computes the normalised discounted cumulative gain at {@code k} of the returned ranking.
     *
     * <p>NDCG is the metric that separates "the expected document came back" from "it came back
     * near the top". Recall cannot tell a reranker that moved the right document from rank 8 to
     * rank 1 apart from one that did nothing, so a retrieval change is only provably an
     * improvement when this number rises. Relevance is binary: an expected document is relevant,
     * everything else is not, and a duplicated identifier earns its gain at most once.</p>
     *
     * <p>A negative case has nothing to find and scores {@code 1.0}, consistent with
     * {@link #recall()}; aggregates should leave it out via {@link #hasExpectations()}.</p>
     *
     * @param k rank cut-off, must be positive
     * @return the NDCG at {@code k}, within {@code [0, 1]}
     * @throws IllegalArgumentException if {@code k} is not positive
     */
    public double ndcgAtK(int k) {
        if (k < 1) {
            throw new IllegalArgumentException("k must be positive but is " + k);
        }
        Set<String> expected = new LinkedHashSet<>(hitDocumentIds);
        expected.addAll(missingDocumentIds);

        double idealDcg = 0.0d;
        for (int rank = 1; rank <= Math.min(k, expected.size()); rank++) {
            idealDcg += discount(rank);
        }
        if (idealDcg == 0.0d) {
            return 1.0d;
        }

        double dcg = 0.0d;
        Set<String> alreadyCounted = new LinkedHashSet<>();
        int limit = Math.min(k, retrievedDocumentIds.size());
        for (int index = 0; index < limit; index++) {
            String identifier = retrievedDocumentIds.get(index);
            if (expected.contains(identifier) && alreadyCounted.add(identifier)) {
                dcg += discount(index + 1);
            }
        }
        return Math.min(1.0d, dcg / idealDcg);
    }

    /**
     * Returns the rank discount {@code 1 / log2(rank + 1)}.
     *
     * @param rank one-based rank, always positive
     * @return the discount applied to that rank
     */
    private static double discount(int rank) {
        return 1.0d / (Math.log(rank + 1) / Math.log(2));
    }

    /**
     * Renders the outcome without any document text.
     *
     * @return a description carrying identifiers and metrics only, never {@code null}
     */
    @Override
    public String toString() {
        return "MedRetrievalBaselineCaseResult{case='" + caseName + '\''
                + ", retrieved=" + retrievedDocumentIds.size()
                + ", hits=" + hitDocumentIds.size()
                + ", missing=" + missingDocumentIds
                + ", forbiddenHits=" + forbiddenHitDocumentIds
                + ", top='" + topDocumentId + '\''
                + ", firstHitRank=" + firstHitRank
                + ", recall=" + recall
                + ", reciprocalRank=" + reciprocalRank
                + ", passed=" + passed
                + ", reasons=" + failureReasons + '}';
    }

    /**
     * Copies a list of strings, rejecting {@code null} entries.
     *
     * @param values values to copy, must not be {@code null}
     * @param field  field name used in error messages
     * @return a fresh immutable list, never {@code null}
     * @throws IllegalArgumentException if the list is {@code null} or holds a {@code null} entry
     */
    private static List<String> copy(List<String> values, String field) {
        if (values == null) {
            throw new IllegalArgumentException(field + " must not be null");
        }
        for (String value : values) {
            if (value == null) {
                throw new IllegalArgumentException(field + " must not contain null entries");
            }
        }
        return List.copyOf(values);
    }
}
