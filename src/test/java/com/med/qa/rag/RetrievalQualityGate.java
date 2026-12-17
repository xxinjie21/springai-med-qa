package com.med.qa.rag;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 检索质量的聚合回归门禁：单条用例各自有 {@code minRecall}，这里卡的是整份报告的平均值。
 *
 * <h2>为什么在单条断言之外还需要聚合阈值</h2>
 * <p>用例级的判定是「召回 ≥ minRecall、无越权命中、可选的首位文档正确」，它对一条用例是全有或全无，
 * 对成片的小幅退化却不敏感：一条 {@code minRecall = 0.5} 的边界用例从召回 1.0 滑到 0.5 仍然通过，
 * 而 NDCG 这种排序敏感指标根本不参与用例判定。聚合阈值把「整体质量」变成一个 CI 数字，
 * 排序退化（例如重排器、混合检索权重被改动）即使没有掉出任何文档也会让它变红。</p>
 *
 * <h2>阈值怎么来的</h2>
 * <p>扩容后的黄金集在冻结语料上测得 mean recall、MRR、mean NDCG@10 全部为 {@code 1.0}。阈值取
 * {@code 0.99}，即向下留 1% 余量：</p>
 * <ul>
 *   <li>252 条用例下，1% 约等于允许两条用例整体失效（{@code 2/252 ≈ 0.008}），或 NDCG 上约六条
 *       用例掉出首位（单条掉到 {@code 0.63} 只损失 {@code 0.0015}）。单条异常不会让构建变红。</li>
 *   <li>任何系统性退化都会越过它：一个过滤器开始吃掉某篇文档会同时拉低多条用例的召回，
 *       一次重排退化会成片压低 NDCG。</li>
 *   <li>不取更低的余量是因为基线本身是满值：{@code 0.95} 会宽到放过二十条用例的整体失效，
 *       那已经不是「余量」而是形同虚设。</li>
 * </ul>
 *
 * <p>本类只做判定，不运行检索：报告由 {@link MedRetrievalBaselineEvaluator} 产生。</p>
 */
public final class RetrievalQualityGate {

    /** NDCG 的排名截断。 */
    public static final int NDCG_K = 10;

    /** 平均召回率下限。 */
    public static final double MIN_MEAN_RECALL = 0.99d;

    /** 平均倒数排名下限。 */
    public static final double MIN_MEAN_RECIPROCAL_RANK = 0.99d;

    /** 平均 NDCG@{@value #NDCG_K} 下限。 */
    public static final double MIN_MEAN_NDCG_AT_10 = 0.99d;

    private RetrievalQualityGate() {
        throw new AssertionError("RetrievalQualityGate is a utility class");
    }

    /**
     * 列出报告里所有低于阈值的指标。
     *
     * @param report 要判定的报告，不能为 {@code null}
     * @return 每个不达标指标一条说明，按声明顺序；全部达标时为空列表，永不 {@code null}
     * @throws IllegalArgumentException {@code report} 为 {@code null}
     */
    public static List<String> violations(MedRetrievalBaselineReport report) {
        if (report == null) {
            throw new IllegalArgumentException("report must not be null");
        }
        List<String> violations = new ArrayList<>(3);
        if (report.meanRecall() < MIN_MEAN_RECALL) {
            violations.add("mean recall " + report.meanRecall() + " is below " + MIN_MEAN_RECALL);
        }
        if (report.meanReciprocalRank() < MIN_MEAN_RECIPROCAL_RANK) {
            violations.add("mean reciprocal rank " + report.meanReciprocalRank()
                    + " is below " + MIN_MEAN_RECIPROCAL_RANK);
        }
        double ndcg = report.meanNdcgAtK(NDCG_K);
        if (ndcg < MIN_MEAN_NDCG_AT_10) {
            violations.add("mean NDCG@" + NDCG_K + ' ' + ndcg + " is below " + MIN_MEAN_NDCG_AT_10);
        }
        return List.copyOf(violations);
    }

    /**
     * 断言报告整体达到聚合阈值。
     *
     * @param report 要判定的报告，不能为 {@code null}
     * @throws AssertionError 任一指标低于阈值，消息里带全部不达标指标
     * @throws IllegalArgumentException {@code report} 为 {@code null}
     */
    public static void assertPasses(MedRetrievalBaselineReport report) {
        assertThat(violations(report))
                .as("retrieval quality gate for baseline '%s' v%s", report.baselineName(),
                        report.baselineVersion())
                .isEmpty();
    }
}
