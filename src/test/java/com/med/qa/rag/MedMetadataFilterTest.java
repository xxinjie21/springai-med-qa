package com.med.qa.rag;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * {@link MedMetadataFilter} 的单元测试。
 *
 * <p>关键词通道没有官方过滤转换器，只能自己在内存里求值表达式树。这里逐个钉住支持的运算符，
 * 以及「无法比较的值一律不算命中」这条安全规则。</p>
 */
class MedMetadataFilterTest {

    private static final FilterExpressionBuilder BUILDER = new FilterExpressionBuilder();

    private static Map<String, Object> metadata() {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("status", "active");
        metadata.put("age", 30);
        metadata.put("tag", "cardio");
        metadata.put("missing", null);
        return metadata;
    }

    @Test
    @DisplayName("没有表达式：恒通过，包括 null 元数据")
    void nullExpressionMatchesEverything() {
        assertThat(MedMetadataFilter.matches(metadata(), null)).isTrue();
        assertThat(MedMetadataFilter.matches(null, null)).isTrue();
    }

    @Test
    @DisplayName("有表达式但没有元数据：不命中")
    void nullMetadataMatchesNothing() {
        assertThat(MedMetadataFilter.matches(null,
                BUILDER.eq("status", "active").build())).isFalse();
    }

    @Test
    @DisplayName("EQ / NE：数字跨类型按数值比较")
    void equalityComparesNumbersByValue() {
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.eq("status", "active").build())).isTrue();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.eq("status", "archived").build())).isFalse();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.ne("status", "archived").build())).isTrue();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.eq("age", 30L).build())).isTrue();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.eq("age", 31).build())).isFalse();
    }

    @Test
    @DisplayName("IN / NIN：列表与数组都支持")
    void inAndNinSupportListsAndArrays() {
        assertThat(MedMetadataFilter.matches(metadata(),
                BUILDER.in("tag", List.of("neuro", "cardio")).build())).isTrue();
        assertThat(MedMetadataFilter.matches(metadata(),
                BUILDER.in("tag", List.of("neuro", "oncology")).build())).isFalse();
        assertThat(MedMetadataFilter.matches(metadata(),
                BUILDER.nin("tag", List.of("neuro", "oncology")).build())).isTrue();

        Filter.Expression arrayIn = new Filter.Expression(Filter.ExpressionType.IN,
                new Filter.Key("tag"), new Filter.Value(new Object[]{"cardio", "neuro"}));
        assertThat(MedMetadataFilter.matches(metadata(), arrayIn)).isTrue();

        Filter.Expression notAContainer = new Filter.Expression(Filter.ExpressionType.IN,
                new Filter.Key("tag"), new Filter.Value("cardio"));
        assertThat(MedMetadataFilter.matches(metadata(), notAContainer)).isFalse();
    }

    @Test
    @DisplayName("GT / GTE / LT / LTE：数字按数值、字符串按字典序")
    void orderingComparisons() {
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.gt("age", 29).build())).isTrue();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.gt("age", 30).build())).isFalse();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.gte("age", 30).build())).isTrue();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.lt("age", 31).build())).isTrue();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.lte("age", 30).build())).isTrue();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.gt("status", "aaa").build())).isTrue();
    }

    @Test
    @DisplayName("无法比较的值（缺失、null、类型不同）不会因为大小断言而命中")
    void incomparableValuesNeverMatch() {
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.gt("absent", 1).build())).isFalse();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.lt("absent", 1).build())).isFalse();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.gt("status", 1).build())).isFalse();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.lt("status", 1).build())).isFalse();

        // 同类型但不是 Comparable：既不能判相等也不能排大小。
        Map<String, Object> withList = Map.of("values", List.of("a"));
        assertThat(MedMetadataFilter.matches(withList,
                BUILDER.gt("values", List.of("b")).build())).isFalse();
    }

    @Test
    @DisplayName("AND / OR / NOT 组合")
    void booleanCombinators() {
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER
                .and(BUILDER.eq("status", "active"), BUILDER.eq("tag", "cardio")).build())).isTrue();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER
                .and(BUILDER.eq("status", "active"), BUILDER.eq("tag", "neuro")).build())).isFalse();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER
                .or(BUILDER.eq("status", "archived"), BUILDER.eq("tag", "cardio")).build())).isTrue();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER
                .not(BUILDER.eq("status", "archived")).build())).isTrue();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER
                .not(BUILDER.eq("status", "active")).build())).isFalse();
    }

    @Test
    @DisplayName("ISNULL / ISNOTNULL")
    void nullChecks() {
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.isNull("missing").build())).isTrue();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.isNull("status").build())).isFalse();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.isNotNull("status").build())).isTrue();
        assertThat(MedMetadataFilter.matches(metadata(), BUILDER.isNotNull("absent").build())).isFalse();
    }

    @Test
    @DisplayName("非法表达式结构显式报错，而不是静默放行")
    void malformedExpressionIsRejected() {
        Filter.Expression keyAsBooleanOperand = new Filter.Expression(
                Filter.ExpressionType.AND, new Filter.Key("a"), new Filter.Key("b"));

        assertThatIllegalArgumentException()
                .isThrownBy(() -> MedMetadataFilter.matches(metadata(), keyAsBooleanOperand))
                .withMessageContaining("expected a filter expression");
    }
}
