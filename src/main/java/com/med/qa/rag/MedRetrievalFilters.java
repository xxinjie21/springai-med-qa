package com.med.qa.rag;

import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder.Op;
import org.springframework.lang.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 限定医疗 RAG 检索范围的元数据过滤表达式工厂。
 *
 * <h2>它是什么</h2>
 * <p>对 Spring AI 官方 {@link FilterExpressionBuilder} 的一层薄声明式组装。它自己不持有任何匹配逻辑：
 * 这里产出的表达式交给 {@code VectorStore}，由官方组件翻译成作用于 metadata 列的 JSONPath 谓词，
 * 并在 PostgreSQL 内求值。这个类里没有后置过滤循环、没有打分、没有文本分析——检索只按入库时声明的
 * 元数据收窄。</p>
 *
 * <h2>隔离规则</h2>
 * <p>每个表达式都是三个标签谓词的合取：</p>
 * <pre>{@code tenant_id == <tenant> AND dept_id == <dept> AND <patient predicate>}</pre>
 * <p>真正让检索安全的是患者谓词：</p>
 * <ul>
 *   <li><b>患者级查询、包含共享文档</b>（问诊默认）——
 *       {@code patient_id IN [<patient>, __shared__]}：患者自己的病历加科室指南。</li>
 *   <li><b>患者级查询、排除共享文档</b> —— {@code patient_id == <patient>}：
 *       只想要患者本人记录时使用，例如总结一份病历。</li>
 *   <li><b>科室级查询</b> —— {@code patient_id == __shared__}：只要指南。它刻意
 *       <em>不</em> 扩大到科室的每个患者；手里没有患者时绝不能返回别人的出院小结。</li>
 * </ul>
 *
 * <h2>为什么值原样传入</h2>
 * <p>pgvector 的过滤转换器把每个值写成 JSONPath 字符串字面量
 * （{@code $.tenant_id == "hosp-1"}），由 PostgreSQL 对 metadata JSON 列求值。与它取代的
 * RediSearch 查询语法不同，连字符和点号在这里没有特殊含义，因此不做反斜杠转义：转义只会让比较值
 * 与存储的标识符不一致，静默丢文档。JSONPath 本身无法表示的值在创建 {@link MedDocumentScope}
 * 时就已被拒绝，所以能到达这个类的 scope 一定可以表达。</p>
 *
 * <p>本类是无状态工具类，不能被实例化。</p>
 */
public final class MedRetrievalFilters {

    private MedRetrievalFilters() {
        throw new AssertionError("MedRetrievalFilters is a utility class");
    }

    /**
     * 构建 scope 的隔离过滤条件，包含科室级共享文档。
     *
     * @param scope 调用方有权访问的 tenant / department / patient 标签，不能为 {@code null}
     * @return 挂到 {@code SearchRequest} 上的过滤表达式，永不 {@code null}
     * @throws IllegalArgumentException {@code scope} 为 {@code null}
     */
    public static Filter.Expression scope(MedDocumentScope scope) {
        return scope(scope, true);
    }

    /**
     * 构建 scope 的隔离过滤条件。
     *
     * <p>值就是存储进 metadata JSON 的标识符本身。</p>
     *
     * @param scope                  调用方有权访问的 tenant / department / patient 标签，
     *                               不能为 {@code null}
     * @param includeSharedDocuments 是否让标记为
     *                               {@value MedDocumentScope#SHARED_PATIENT_TAG} 的科室级文档参与检索
     * @return 挂到 {@code SearchRequest} 上的过滤表达式，永不 {@code null}
     * @throws IllegalArgumentException {@code scope} 为 {@code null}，或科室级 scope 排除共享文档
     *                                  ——那种组合什么都选不到，是调用方错误而不是空结果
     */
    public static Filter.Expression scope(MedDocumentScope scope, boolean includeSharedDocuments) {
        List<Object> patientTags = patientTags(scope, includeSharedDocuments);
        FilterExpressionBuilder builder = new FilterExpressionBuilder();
        Op tenant = builder.eq(MedDocumentScope.METADATA_TENANT_ID, scope.getTenantId());
        Op dept = builder.eq(MedDocumentScope.METADATA_DEPT_ID, scope.getDeptId());
        Op patient = patientTags.size() == 1
                ? builder.eq(MedDocumentScope.METADATA_PATIENT_ID, patientTags.get(0))
                : builder.in(MedDocumentScope.METADATA_PATIENT_ID, patientTags);
        return builder.and(builder.and(tenant, dept), patient).build();
    }

    /**
     * 返回 scope 允许匹配的患者标签。
     *
     * <p>值按存入索引的原样返回。它们既是 {@link #scope(MedDocumentScope, boolean)} 的输入，
     * 也是 {@link #matches(Map, MedDocumentScope, boolean)} 与文档元数据比较的对象。</p>
     *
     * @param scope                  调用方 scope，不能为 {@code null}
     * @param includeSharedDocuments 科室级文档是否参与检索
     * @return {@value MedDocumentScope#METADATA_PATIENT_ID} 的允许值，顺序稳定，永不为空
     * @throws IllegalArgumentException {@code scope} 为 {@code null}，或科室级 scope 排除共享文档
     */
    public static List<Object> patientTags(MedDocumentScope scope, boolean includeSharedDocuments) {
        if (scope == null) {
            throw new IllegalArgumentException("scope must not be null");
        }
        List<Object> tags = new ArrayList<>(2);
        if (scope.isPatientScoped()) {
            tags.add(scope.getPatientId());
            if (includeSharedDocuments) {
                tags.add(MedDocumentScope.SHARED_PATIENT_TAG);
            }
        } else {
            if (!includeSharedDocuments) {
                throw new IllegalArgumentException(
                        "a department-wide scope retrieves only documents tagged "
                                + MedDocumentScope.SHARED_PATIENT_TAG
                                + "; excluding them would match nothing");
            }
            tags.add(MedDocumentScope.SHARED_PATIENT_TAG);
        }
        return tags;
    }

    /**
     * 把隔离过滤条件与可选的调用方过滤条件合取。
     *
     * <p>隔离条件永远是左操作数，且不可能被丢掉：调用方可以进一步收窄检索（按文档类型、修订日期……），
     * 但不能越过自己有权访问的标签去扩大范围。</p>
     *
     * @param isolation 由 {@link #scope(MedDocumentScope, boolean)} 产生的隔离条件，不能为 {@code null}
     * @param extra     额外的调用方条件，可以为 {@code null}
     * @return {@code extra} 为 {@code null} 时返回 {@code isolation}，否则返回两者的合取；
     *         永不 {@code null}
     * @throws IllegalArgumentException {@code isolation} 为 {@code null}
     */
    public static Filter.Expression and(Filter.Expression isolation, @Nullable Filter.Expression extra) {
        if (isolation == null) {
            throw new IllegalArgumentException("isolation filter must not be null");
        }
        if (extra == null) {
            return isolation;
        }
        FilterExpressionBuilder builder = new FilterExpressionBuilder();
        return builder.and(new Op(isolation), new Op(extra)).build();
    }

    /**
     * 校验检索到的文档确实带着发起查询的 scope 标签。
     *
     * <p>纵深防御。我们相信向量存储会应用过滤条件，但错误的表定义、别的写入方写下的无标签文档、
     * 迁移到一半的存储，都会表现为跨科室泄漏而不是报错。这个谓词让调用方能够 fail closed。</p>
     *
     * @param metadata               检索到的文档元数据，可以为 {@code null}
     * @param scope                  发起检索的 scope，不能为 {@code null}
     * @param includeSharedDocuments 科室级文档是否参与了检索
     * @return 三个标签都存在且被 scope 允许时返回 {@code true}
     * @throws IllegalArgumentException {@code scope} 为 {@code null}，或科室级 scope 排除共享文档
     */
    public static boolean matches(@Nullable Map<String, Object> metadata,
                                  MedDocumentScope scope,
                                  boolean includeSharedDocuments) {
        List<Object> patientTags = patientTags(scope, includeSharedDocuments);
        if (metadata == null) {
            return false;
        }
        return scope.getTenantId().equals(metadata.get(MedDocumentScope.METADATA_TENANT_ID))
                && scope.getDeptId().equals(metadata.get(MedDocumentScope.METADATA_DEPT_ID))
                && patientTags.contains(metadata.get(MedDocumentScope.METADATA_PATIENT_ID));
    }
}
