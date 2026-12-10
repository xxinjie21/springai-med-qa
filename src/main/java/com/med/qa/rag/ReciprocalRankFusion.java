package com.med.qa.rag;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reciprocal Rank Fusion（RRF）：把多个召回通道的有序结果合成一个顺序。
 *
 * <h2>为什么不用分数相加</h2>
 * <p>向量召回的余弦分和关键词召回的 BM25 分量纲不同，直接加权相加需要调参且不可比。
 * RRF 只用「名次」：{@code score(d) = Σ 1 / (k + rank_i(d))}，对每路召回都公平，
 * 也是 2026 年混合检索的默认融合做法（k=60 为常用值）。</p>
 *
 * <h2>确定性</h2>
 * <p>平局按「最好名次」再按 id 升序，保证同样的输入永远得到同样的输出，便于测试与复现。</p>
 *
 * <h2>边界</h2>
 * <ul>
 *   <li>同一列表里的重复 id 只按第一次出现计分，避免重复出现被当作「更相关」；</li>
 *   <li>未出现的列表名次记为 {@code 0}；</li>
 *   <li>空输入返回空列表，不返回 {@code null}。</li>
 * </ul>
 *
 * <p>无状态，线程安全。</p>
 */
public final class ReciprocalRankFusion {

    /** 文献与工业实践常用的默认平滑常数。 */
    public static final int DEFAULT_K = 60;

    private ReciprocalRankFusion() {
    }

    /**
     * 用默认 {@code k} 融合多个有序列表。
     *
     * @param rankings 各召回通道给出的有序 id 列表，必须非 {@code null}
     * @return 融合后的 id 列表，按融合分降序，永不 {@code null}
     * @throws IllegalArgumentException 入参非法，见 {@link #fuse(List, int)}
     */
    public static List<String> fuse(List<List<String>> rankings) {
        return fuse(rankings, DEFAULT_K);
    }

    /**
     * 融合多个有序列表。
     *
     * @param rankings 各召回通道给出的有序 id 列表，必须非 {@code null}
     * @param k        平滑常数，必须为正
     * @return 融合后的 id 列表，按融合分降序，永不 {@code null}
     * @throws IllegalArgumentException {@code rankings} 为 {@code null}、含 {@code null} 列表、
     *                                  id 为空、或 {@code k} 非正
     */
    public static List<String> fuse(List<List<String>> rankings, int k) {
        return fuseWithScores(rankings, k).stream().map(FusedRank::id).toList();
    }

    /**
     * 融合并保留每条结果的分数与各列表名次。
     *
     * @param rankings 各召回通道给出的有序 id 列表，必须非 {@code null}
     * @param k        平滑常数，必须为正
     * @return 融合结果，按融合分降序，永不 {@code null}
     * @throws IllegalArgumentException {@code rankings} 为 {@code null}、含 {@code null} 列表、
     *                                  id 为空、或 {@code k} 非正
     */
    public static List<FusedRank> fuseWithScores(List<List<String>> rankings, int k) {
        if (rankings == null) {
            throw new IllegalArgumentException("rankings must not be null");
        }
        if (k < 1) {
            throw new IllegalArgumentException("k must be positive but is " + k);
        }

        // 1. 逐个列表累加：同一列表内重复 id 只按第一次出现计分
        Map<String, Accumulator> merged = new LinkedHashMap<>();
        for (int listIndex = 0; listIndex < rankings.size(); listIndex++) {
            List<String> ranking = rankings.get(listIndex);
            if (ranking == null) {
                throw new IllegalArgumentException(
                        "ranking at index " + listIndex + " must not be null");
            }
            Set<String> seen = new HashSet<>();
            for (int rank = 1; rank <= ranking.size(); rank++) {
                String id = ranking.get(rank - 1);
                if (id == null || id.isBlank()) {
                    throw new IllegalArgumentException("ranking at index " + listIndex
                            + " holds a blank document id at rank " + rank);
                }
                if (!seen.add(id)) {
                    continue;
                }
                merged.computeIfAbsent(id, key -> new Accumulator(key, rankings.size()))
                        .add(listIndex, rank, 1.0d / (k + rank));
            }
        }

        // 2. 排序：分数降序 → 最好名次升序 → id 升序（确定性）
        List<FusedRank> fused = new ArrayList<>(merged.size());
        for (Accumulator accumulator : merged.values()) {
            fused.add(accumulator.toFusedRank());
        }
        fused.sort(Comparator.comparingDouble(FusedRank::score).reversed()
                .thenComparingInt(result -> bestRank(result.ranks()))
                .thenComparing(FusedRank::id));
        return List.copyOf(fused);
    }

    /** 最小的正名次；没有出现过的列表记 0，参与比较时视为无穷大。 */
    private static int bestRank(List<Integer> ranks) {
        int best = Integer.MAX_VALUE;
        for (int rank : ranks) {
            if (rank > 0 && rank < best) {
                best = rank;
            }
        }
        return best;
    }

    /** 单条 id 的累加器：分数 + 每个列表里的名次。 */
    private static final class Accumulator {

        private final String id;
        private final int[] ranks;
        private double score;

        private Accumulator(String id, int listCount) {
            this.id = id;
            this.ranks = new int[listCount];
        }

        private void add(int listIndex, int rank, double contribution) {
            this.ranks[listIndex] = rank;
            this.score += contribution;
        }

        private FusedRank toFusedRank() {
            List<Integer> rankList = new ArrayList<>(ranks.length);
            for (int rank : ranks) {
                rankList.add(rank);
            }
            return new FusedRank(id, score, List.copyOf(rankList));
        }
    }

    /**
     * 一条融合结果。
     *
     * @param id    文档 id
     * @param score 融合分
     * @param ranks 在各输入列表中的名次（1 起），未出现为 0
     */
    public record FusedRank(String id, double score, List<Integer> ranks) {
    }
}
