package com.med.qa.rag;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.within;

/**
 * {@link ReciprocalRankFusion} 的单元测试。
 *
 * <p>RRF 是混合检索的融合层：向量召回和关键词召回各给一个有序列表，融合后决定最终顺序。
 * 这里钉住的是「顺序」和「边界」：单个列表不能被打乱、两处都靠前的必须排第一、
 * 同一个列表里的重复 id 不能重复加分、平局必须有确定性的次序。</p>
 */
class ReciprocalRankFusionTest {

    @Test
    @DisplayName("单个列表保持原顺序")
    void singleRankingKeepsItsOrder() {
        assertThat(ReciprocalRankFusion.fuse(List.of(List.of("a", "b", "c"))))
                .containsExactly("a", "b", "c");
    }

    @Test
    @DisplayName("两个列表融合：两处都排第一的排最前")
    void twoRankingsAreFused() {
        List<String> fused = ReciprocalRankFusion.fuse(List.of(
                List.of("a", "b"),
                List.of("a", "c")));

        assertThat(fused).containsExactly("a", "b", "c");
    }

    @Test
    @DisplayName("平局先比最好名次，再按 id 升序，结果确定")
    void tieIsBrokenByBestRankThenId() {
        assertThat(ReciprocalRankFusion.fuse(List.of(
                List.of("b", "a"),
                List.of("a", "b"))))
                .containsExactly("a", "b");
    }

    @Test
    @DisplayName("同一个列表里的重复 id 只算一次，名次取第一次出现")
    void duplicateWithinOneListCountsOnce() {
        ReciprocalRankFusion.FusedRank fused = ReciprocalRankFusion
                .fuseWithScores(List.of(List.of("a", "a", "b")), 60)
                .get(0);

        assertThat(fused.id()).isEqualTo("a");
        assertThat(fused.ranks()).containsExactly(1);
        assertThat(fused.score()).isCloseTo(1.0d / 61.0d, within(1e-12));
    }

    @Test
    @DisplayName("融合结果带每个列表里的名次，没出现的位置记 0")
    void fusedRankCarriesPerListRanks() {
        List<ReciprocalRankFusion.FusedRank> fused = ReciprocalRankFusion.fuseWithScores(
                List.of(List.of("a", "b"), List.of("b")), 60);

        assertThat(fused).extracting(ReciprocalRankFusion.FusedRank::id)
                .containsExactly("b", "a");
        assertThat(fused.get(0).ranks()).containsExactly(2, 1);
        assertThat(fused.get(0).score())
                .isCloseTo(1.0d / 62.0d + 1.0d / 61.0d, within(1e-12));
        assertThat(fused.get(1).ranks()).containsExactly(1, 0);
    }

    @Test
    @DisplayName("空输入返回空列表，不抛异常")
    void emptyInputsYieldEmptyList() {
        assertThat(ReciprocalRankFusion.fuse(List.of())).isEmpty();
        assertThat(ReciprocalRankFusion.fuse(List.of(List.of(), List.of()))).isEmpty();
    }

    @Test
    @DisplayName("默认 k 为 60")
    void defaultKUsesSixty() {
        List<List<String>> rankings = List.of(List.of("a", "b"), List.of("b"));

        assertThat(ReciprocalRankFusion.fuse(rankings))
                .containsExactlyElementsOf(ReciprocalRankFusion.fuse(rankings, 60));
    }

    @Test
    @DisplayName("边界：空列表、空 id、非法 k 一律拒绝")
    void invalidArgumentsAreRefused() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> ReciprocalRankFusion.fuse(null))
                .withMessageContaining("rankings");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> ReciprocalRankFusion.fuse(Arrays.asList(List.of("a"), null)))
                .withMessageContaining("ranking");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> ReciprocalRankFusion.fuse(List.of(List.of("a", " "))))
                .withMessageContaining("blank");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> ReciprocalRankFusion.fuse(List.of(List.of("a")), 0))
                .withMessageContaining("k");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> ReciprocalRankFusion.fuse(List.of(List.of("a")), -1))
                .withMessageContaining("k");
    }
}
