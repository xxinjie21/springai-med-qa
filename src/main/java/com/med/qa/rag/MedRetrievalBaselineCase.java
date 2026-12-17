package com.med.qa.rag;

import org.springframework.lang.Nullable;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * One entry of the retrieval-quality regression baseline: a fixed question, the scope it is asked
 * in, and what a correct retrieval must return.
 *
 * <h2>What this is, and what it is not</h2>
 * <p>一条基线用例是<strong>数据</strong>，不是算法。它不携带期望分数、不携带排序公式，
 * 也没有超出「这些标识符必须按这个重要性顺序回来、那些绝不能回来」的相关性概念。排序本身仍由
 * 官方 {@code PgVectorStore} 在 PostgreSQL 内产生；用例只陈述一次正确检索必须达到的结果。</p>
 *
 * <h2>Why a fixed golden set exists</h2>
 * <p>The D36 tag-escaping defect and the D37/D38 index failures shared one property: the service
 * stayed healthy and simply returned <em>less</em>. Nothing in the offline suite noticed, because
 * every one of those tests asserted on a single component with a hand-picked fixture. A golden set
 * is the cheapest thing that turns "retrieval quality" into an assertion that can regress in CI:
 * the corpus and the questions are frozen, so any change to the index topology, the filter
 * expressions or the ingestion metadata that makes retrieval worse fails the build.</p>
 *
 * <h2>The three assertions a case can make</h2>
 * <ul>
 *   <li><b>Recall</b> — {@link #expectedDocumentIds()} is the set that must come back;
 *       {@link #minRecall()} is the fraction of it that has to be present.</li>
 *   <li><b>Ranking</b> — {@link #expectedTopDocumentId()} pins the best-ranked document, because a
 *       baseline that only checks presence would accept a retrieval that returns the right documents
 *       in a useless order.</li>
 *   <li><b>Isolation</b> — {@link #forbiddenDocumentIds()} are documents a correct scope must never
 *       surface. This is the assertion that catches the whole D36 family of defects, where the
 *       filter is accepted but does not do what it says.</li>
 * </ul>
 *
 * <h2>A negative case is legal and useful</h2>
 * <p>When {@link #expectedDocumentIds()} is empty the case asserts absence only: nothing may be
 * returned for that scope. Such a case has to declare {@code minRecall == 0} and at least one
 * forbidden identifier — otherwise it would assert nothing at all and pass no matter what the
 * retrieval does.</p>
 *
 * <h2>The question text is never rendered</h2>
 * <p>{@link #toString()} reports the length of {@link #query()}, not the text, mirroring
 * {@link MedRetrievalQuery}. A baseline can be pointed at real consultation questions, and a
 * question is patient data the moment it is written down; the case name is what identifies a case
 * in a report.</p>
 *
 * <h2>Provenance is part of the case</h2>
 * <p>{@link #source()} 记录用例的出处：它由哪篇文档的标题、小节、关键词或同义改写而来，或者是哪一类
 * 手写用例。它只描述标注是怎么构造的，不参与检索，也永远不携带患者信息；为 {@code null} 表示用例由
 * 代码直接构造（测试夹具），而不是从标注文件读入。有了它，扩容后的黄金集才能在评审时回答
 * 「这条用例凭什么存在」。</p>
 *
 * <p>Instances are immutable and safe to share.</p>
 */
public record MedRetrievalBaselineCase(
        String name,
        MedDocumentScope scope,
        String query,
        int topK,
        boolean includeSharedDocuments,
        List<String> expectedDocumentIds,
        @Nullable String expectedTopDocumentId,
        List<String> forbiddenDocumentIds,
        double minRecall,
        @Nullable String source) {

    /**
     * Creates a case without provenance.
     *
     * <p>保留给程序化构造的用例（测试夹具、一次性校验脚本）。从标注文件读入的用例总是带着
     * {@code source}，它说明这条用例是从语料的哪个片段、按哪种改写方式构造出来的。</p>
     *
     * @param name                   case name, must not be blank
     * @param scope                  isolation scope, must not be {@code null}
     * @param query                  question text, must not be blank
     * @param topK                   requested Top-K, must be positive
     * @param includeSharedDocuments whether department-wide documents take part
     * @param expectedDocumentIds    documents that must come back
     * @param expectedTopDocumentId  best-ranked document, or {@code null} when unpinned
     * @param forbiddenDocumentIds   documents that must never come back
     * @param minRecall              fraction of the expected set that must come back
     */
    public MedRetrievalBaselineCase(String name, MedDocumentScope scope, String query, int topK,
                                    boolean includeSharedDocuments, List<String> expectedDocumentIds,
                                    @Nullable String expectedTopDocumentId,
                                    List<String> forbiddenDocumentIds, double minRecall) {
        this(name, scope, query, topK, includeSharedDocuments, expectedDocumentIds,
                expectedTopDocumentId, forbiddenDocumentIds, minRecall, null);
    }

    /**
     * Validates and normalises a baseline case.
     *
     * @throws IllegalArgumentException if a name or the query is blank, the scope is {@code null},
     *                                  {@code topK} is not positive, a document identifier is blank
     *                                  or repeated, an identifier is both expected and forbidden, the
     *                                  expected top document is not part of the expected set, the
     *                                  recall requirement is outside {@code (0, 1]} for a case that
     *                                  expects something, or a case that expects nothing does not
     *                                  declare {@code minRecall == 0} together with at least one
     *                                  forbidden identifier, or {@code source} is present but blank
     */
    public MedRetrievalBaselineCase {
        if (!StringUtils.hasText(name)) {
            throw new IllegalArgumentException("baseline case name must not be blank");
        }
        if (scope == null) {
            throw new IllegalArgumentException("baseline case scope must not be null");
        }
        if (!StringUtils.hasText(query)) {
            throw new IllegalArgumentException("baseline case query must not be blank");
        }
        if (topK < 1) {
            throw new IllegalArgumentException("baseline case topK must be positive but is " + topK);
        }
        if (!scope.isPatientScoped() && !includeSharedDocuments) {
            throw new IllegalArgumentException(
                    "a department-wide baseline case cannot exclude shared documents; it would match "
                            + "nothing");
        }
        expectedDocumentIds = copyIdentifiers(expectedDocumentIds, "expectedDocumentIds");
        forbiddenDocumentIds = copyIdentifiers(forbiddenDocumentIds, "forbiddenDocumentIds");
        Set<String> expected = new LinkedHashSet<>(expectedDocumentIds);
        for (String forbidden : forbiddenDocumentIds) {
            if (expected.contains(forbidden)) {
                throw new IllegalArgumentException("document '" + forbidden
                        + "' is both expected and forbidden in baseline case '" + name + '\'');
            }
        }
        if (expectedTopDocumentId != null) {
            if (!StringUtils.hasText(expectedTopDocumentId)) {
                throw new IllegalArgumentException(
                        "expectedTopDocumentId must be null or non-blank in baseline case '" + name + '\'');
            }
            if (!expected.contains(expectedTopDocumentId)) {
                throw new IllegalArgumentException("expectedTopDocumentId '" + expectedTopDocumentId
                        + "' is not part of expectedDocumentIds in baseline case '" + name + '\'');
            }
        }
        if (Double.isNaN(minRecall) || minRecall < 0.0d || minRecall > 1.0d) {
            throw new IllegalArgumentException(
                    "minRecall must be within [0, 1] but is " + minRecall);
        }
        if (expected.isEmpty()) {
            if (minRecall != 0.0d) {
                throw new IllegalArgumentException("baseline case '" + name
                        + "' expects no document, so minRecall must be 0.0 but is " + minRecall);
            }
            if (forbiddenDocumentIds.isEmpty()) {
                throw new IllegalArgumentException("baseline case '" + name
                        + "' expects nothing and forbids nothing, so it would assert nothing");
            }
        } else if (minRecall == 0.0d) {
            throw new IllegalArgumentException("baseline case '" + name
                    + "' expects " + expected.size() + " document(s), so minRecall must be above 0.0");
        }
        if (source != null && !StringUtils.hasText(source)) {
            throw new IllegalArgumentException("baseline case '" + name
                    + "' declares a blank source; omit it or name where the case came from");
        }
    }

    /**
     * Returns the number of documents this case requires.
     *
     * @return the size of {@link #expectedDocumentIds()}, {@code 0} for a negative case
     */
    public int expectedCount() {
        return expectedDocumentIds.size();
    }

    /**
     * Tells whether the case asserts that something is returned.
     *
     * @return {@code false} for a negative case, which asserts absence only
     */
    public boolean hasExpectations() {
        return !expectedDocumentIds.isEmpty();
    }

    /**
     * Turns the case into the retrieval it describes.
     *
     * <p>The mapping is direct and total: the question is passed verbatim (never analysed), the
     * scope becomes the isolation tags, and the Top-K guard rail of
     * {@link MedRetrievalService} still applies on top of {@link #topK()}.</p>
     *
     * @return the query to hand to {@link MedRetrievalService}, never {@code null}
     */
    public MedRetrievalQuery toRetrievalQuery() {
        return MedRetrievalQuery.builder(query, scope)
                .topK(topK)
                .includeSharedDocuments(includeSharedDocuments)
                .build();
    }

    /**
     * Renders the case without its question text.
     *
     * @return a privacy-safe description, never {@code null}
     */
    @Override
    public String toString() {
        return "MedRetrievalBaselineCase{name='" + name + '\''
                + ", scope=" + scope
                + ", queryLength=" + query.length()
                + ", topK=" + topK
                + ", includeSharedDocuments=" + includeSharedDocuments
                + ", expected=" + expectedDocumentIds.size()
                + ", expectedTop='" + expectedTopDocumentId + '\''
                + ", forbidden=" + forbiddenDocumentIds.size()
                + ", minRecall=" + minRecall + ", source='" + source + "'}";
    }

    /**
     * Copies and validates a list of document identifiers.
     *
     * @param identifiers identifiers to copy, must not be {@code null}
     * @param field       field name used in error messages
     * @return a fresh immutable list holding the identifiers in their original order
     * @throws IllegalArgumentException if the list is {@code null}, holds a blank or repeated entry
     */
    private static List<String> copyIdentifiers(List<String> identifiers, String field) {
        if (identifiers == null) {
            throw new IllegalArgumentException(field + " must not be null");
        }
        List<String> copy = new ArrayList<>(identifiers.size());
        Set<String> seen = new LinkedHashSet<>();
        for (String identifier : identifiers) {
            if (!StringUtils.hasText(identifier)) {
                throw new IllegalArgumentException(field + " must not contain blank identifiers");
            }
            if (!seen.add(identifier)) {
                throw new IllegalArgumentException(field + " contains duplicate identifier: " + identifier);
            }
            copy.add(identifier);
        }
        return List.copyOf(copy);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof MedRetrievalBaselineCase that)) {
            return false;
        }
        return topK == that.topK
                && includeSharedDocuments == that.includeSharedDocuments
                && Double.compare(minRecall, that.minRecall) == 0
                && name.equals(that.name)
                && scope.equals(that.scope)
                && query.equals(that.query)
                && expectedDocumentIds.equals(that.expectedDocumentIds)
                && Objects.equals(expectedTopDocumentId, that.expectedTopDocumentId)
                && forbiddenDocumentIds.equals(that.forbiddenDocumentIds)
                && Objects.equals(source, that.source);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, scope, query, topK, includeSharedDocuments, expectedDocumentIds,
                expectedTopDocumentId, forbiddenDocumentIds, minRecall, source);
    }
}
