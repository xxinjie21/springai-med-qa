package com.med.qa.rag;

import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.lang.Nullable;

import java.util.Map;
import java.util.Objects;

/**
 * 在内存里求值 Spring AI 的 {@link Filter.Expression}。
 *
 * <h2>为什么需要它</h2>
 * <p>向量通道把过滤表达式交给 {@code PgVectorStore} 翻译成 SQL；关键词通道走自己的 JDBC 查询，
 * 没有官方转换器可用。为了让两个通道接受<em>同一套</em>过滤条件（隔离标签加上调用方的
 * 状态/类型收窄），这里对表达式树做一次只读求值：支持 {@code AND / OR / NOT / EQ / NE /
 * GT / GTE / LT / LTE / IN / NIN / ISNULL / ISNOTNULL}，语义与向量存储对元数据的比较一致。</p>
 *
 * <h2>比较规则</h2>
 * <ul>
 *   <li>两个数字按数值比较，与它们在 JSON 里被解析成 {@code Integer} 还是 {@code Long} 无关；</li>
 *   <li>其余值按 {@link Object#equals(Object)} 判等；</li>
 *   <li>大小比较只对数字、同类型的 {@link Comparable} 或字符串有意义，其余一律为 {@code false}，
 *       宁可少返回也不能把无法比较的值当成命中。</li>
 * </ul>
 *
 * <p>无状态工具类，线程安全。</p>
 */
final class MedMetadataFilter {

    private MedMetadataFilter() {
        throw new AssertionError("MedMetadataFilter is a utility class");
    }

    /**
     * 判断一份元数据是否满足过滤表达式。
     *
     * @param metadata   文档元数据，可以为 {@code null}
     * @param expression 过滤表达式，为 {@code null} 表示不过滤
     * @return 表达式为空时恒为 {@code true}；否则元数据非空且满足表达式时为 {@code true}
     */
    static boolean matches(@Nullable Map<String, Object> metadata, @Nullable Filter.Expression expression) {
        if (expression == null) {
            return true;
        }
        return metadata != null && evaluate(metadata, expression);
    }

    private static boolean evaluate(Map<String, Object> metadata, Filter.Expression expression) {
        Filter.ExpressionType type = expression.type();
        return switch (type) {
            case AND -> evaluate(metadata, asExpression(expression.left()))
                    && evaluate(metadata, asExpression(expression.right()));
            case OR -> evaluate(metadata, asExpression(expression.left()))
                    || evaluate(metadata, asExpression(expression.right()));
            case NOT -> !evaluate(metadata, asExpression(singleOperand(expression)));
            case ISNULL -> resolve(metadata, singleOperand(expression)) == null;
            case ISNOTNULL -> resolve(metadata, singleOperand(expression)) != null;
            default -> compare(type,
                    resolve(metadata, expression.left()), resolve(metadata, expression.right()));
        };
    }

    private static boolean compare(Filter.ExpressionType type, Object left, Object right) {
        return switch (type) {
            case EQ -> valuesEqual(left, right);
            case NE -> !valuesEqual(left, right);
            case IN -> contains(right, left);
            case NIN -> !contains(right, left);
            case GT, GTE, LT, LTE -> compareWith(type, left, right);
            default -> false;
        };
    }

    private static boolean compareWith(Filter.ExpressionType type, Object left, Object right) {
        Integer order = compareOrdered(left, right);
        if (order == null) {
            return false;
        }
        return switch (type) {
            case GT -> order > 0;
            case GTE -> order >= 0;
            case LT -> order < 0;
            case LTE -> order <= 0;
            default -> false;
        };
    }

    private static boolean valuesEqual(Object left, Object right) {
        if (left instanceof Number leftNumber && right instanceof Number rightNumber) {
            return Double.compare(leftNumber.doubleValue(), rightNumber.doubleValue()) == 0;
        }
        return Objects.equals(left, right);
    }

    private static boolean contains(Object container, Object value) {
        if (container instanceof Iterable<?> iterable) {
            for (Object candidate : iterable) {
                if (valuesEqual(candidate, value)) {
                    return true;
                }
            }
            return false;
        }
        if (container instanceof Object[] array) {
            for (Object candidate : array) {
                if (valuesEqual(candidate, value)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 比较两个值的大小。
     *
     * @return 负数、零或正数；无法比较时返回 {@code null}，使所有大小断言都不成立
     */
    @Nullable
    private static Integer compareOrdered(Object left, Object right) {
        if (left instanceof Number leftNumber && right instanceof Number rightNumber) {
            return Double.compare(leftNumber.doubleValue(), rightNumber.doubleValue());
        }
        if (left instanceof CharSequence && right instanceof CharSequence) {
            return left.toString().compareTo(right.toString());
        }
        if (left != null && right != null && left.getClass() == right.getClass()
                && left instanceof Comparable<?>) {
            @SuppressWarnings("unchecked")
            Comparable<Object> comparable = (Comparable<Object>) left;
            return comparable.compareTo(right);
        }
        return null;
    }

    private static Filter.Operand singleOperand(Filter.Expression expression) {
        return expression.left() != null ? expression.left() : expression.right();
    }

    private static Object resolve(Map<String, Object> metadata, Filter.Operand operand) {
        if (operand instanceof Filter.Key key) {
            return metadata.get(key.key());
        }
        if (operand instanceof Filter.Value value) {
            return value.value();
        }
        throw new IllegalArgumentException("unsupported filter operand: " + operand);
    }

    private static Filter.Expression asExpression(Filter.Operand operand) {
        if (operand instanceof Filter.Expression expression) {
            return expression;
        }
        throw new IllegalArgumentException("expected a filter expression but got: " + operand);
    }
}
