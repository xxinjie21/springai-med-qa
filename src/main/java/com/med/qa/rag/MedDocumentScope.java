package com.med.qa.rag;

import org.springframework.lang.Nullable;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Isolation scope attached to every medical document indexed into the RAG vector store.
 *
 * <p>一个 scope 就是统一存储规范的 {@code tenant_id / dept_id / patient_id} 三元组。它以文档元数据的
 * 形式挂在 {@code Document} 上，因此检索可以用官方 {@code FilterExpressionBuilder} 收窄，
 * 而 <em>完全不用解析文档文本</em>：不做实体抽取、不分词、不检查内容——只用调用方在入库时声明的标签。</p>
 *
 * <h2>Department-wide versus patient-specific documents</h2>
 * <p>Clinical guidelines, drug leaflets and departmental protocols belong to a department but to no
 * particular patient, while a discharge summary belongs to exactly one patient. Both must be
 * retrievable in the same query, and a filter expression cannot test for an <em>absent</em> tag.
 * A department-wide document is therefore tagged with the sentinel {@value #SHARED_PATIENT_TAG}, so
 * a patient-scoped retrieval reduces to {@code patient_id IN [<patient>, __shared__]}.</p>
 *
 * <p>Instances are immutable and safe to share.</p>
 */
public final class MedDocumentScope {

    /** Metadata key holding the tenant tag, aligned with the unified storage specification. */
    public static final String METADATA_TENANT_ID = "tenant_id";

    /** Metadata key holding the department tag. */
    public static final String METADATA_DEPT_ID = "dept_id";

    /** Metadata key holding the patient tag. */
    public static final String METADATA_PATIENT_ID = "patient_id";

    /**
     * Metadata keys owned by the isolation scope. Caller-supplied metadata may never contain them:
     * letting a caller set its own {@code dept_id} would allow a document to be indexed into a
     * department it does not belong to, which is a data-isolation breach rather than a typo.
     */
    public static final Set<String> RESERVED_METADATA_KEYS =
            Set.of(METADATA_TENANT_ID, METADATA_DEPT_ID, METADATA_PATIENT_ID);

    /**
     * Patient tag of a document that is shared by a whole department. Reserved: it can never be a
     * real patient identifier.
     */
    public static final String SHARED_PATIENT_TAG = "__shared__";

    private final String tenantId;

    private final String deptId;

    private final String patientId;

    private MedDocumentScope(String tenantId, String deptId, @Nullable String patientId) {
        this.tenantId = requireTag(tenantId, METADATA_TENANT_ID);
        this.deptId = requireTag(deptId, METADATA_DEPT_ID);
        if (patientId == null) {
            this.patientId = null;
        } else {
            String tag = requireTag(patientId, METADATA_PATIENT_ID);
            if (SHARED_PATIENT_TAG.equals(tag)) {
                throw new IllegalArgumentException(
                        METADATA_PATIENT_ID + " must not be the reserved shared tag " + SHARED_PATIENT_TAG);
            }
            this.patientId = tag;
        }
    }

    /**
     * Creates the scope of a document shared by an entire department (guideline, protocol, leaflet).
     *
     * @param tenantId hospital / tenant identifier, must not be blank
     * @param deptId   department identifier, must not be blank
     * @return an immutable department-wide scope, never {@code null}
     * @throws IllegalArgumentException if a tag is blank or contains a comma or whitespace
     */
    public static MedDocumentScope ofDepartment(String tenantId, String deptId) {
        return new MedDocumentScope(tenantId, deptId, null);
    }

    /**
     * Creates the scope of a document belonging to one patient of one department.
     *
     * @param tenantId  hospital / tenant identifier, must not be blank
     * @param deptId    department identifier, must not be blank
     * @param patientId patient identifier, must not be blank and must not be
     *                  {@value #SHARED_PATIENT_TAG}
     * @return an immutable patient-scoped scope, never {@code null}
     * @throws IllegalArgumentException if a tag is blank, contains a comma or whitespace, or the
     *                                  patient identifier is the reserved shared tag
     */
    public static MedDocumentScope ofPatient(String tenantId, String deptId, String patientId) {
        if (patientId == null) {
            throw new IllegalArgumentException(METADATA_PATIENT_ID + " must not be null");
        }
        return new MedDocumentScope(tenantId, deptId, patientId);
    }

    /**
     * Returns the tenant tag.
     *
     * @return tenant identifier, never blank
     */
    public String getTenantId() {
        return tenantId;
    }

    /**
     * Returns the department tag.
     *
     * @return department identifier, never blank
     */
    public String getDeptId() {
        return deptId;
    }

    /**
     * Returns the patient tag of a patient-scoped document.
     *
     * @return patient identifier, or {@code null} for a department-wide document
     */
    @Nullable
    public String getPatientId() {
        return patientId;
    }

    /**
     * Returns the value actually written to the {@value #METADATA_PATIENT_ID} tag.
     *
     * @return the patient identifier, or {@value #SHARED_PATIENT_TAG} for a department-wide
     *         document; never {@code null}
     */
    public String getPatientTag() {
        return patientId != null ? patientId : SHARED_PATIENT_TAG;
    }

    /**
     * Tells whether the document belongs to a single patient.
     *
     * @return {@code true} when a patient identifier was supplied
     */
    public boolean isPatientScoped() {
        return patientId != null;
    }

    /**
     * 把 scope 渲染成向量存储保存的元数据标签。
     *
     * @return a fresh mutable map holding {@value #METADATA_TENANT_ID},
     *         {@value #METADATA_DEPT_ID} and {@value #METADATA_PATIENT_ID}, never {@code null}
     */
    public Map<String, Object> toMetadata() {
        Map<String, Object> metadata = new LinkedHashMap<>(4);
        metadata.put(METADATA_TENANT_ID, tenantId);
        metadata.put(METADATA_DEPT_ID, deptId);
        metadata.put(METADATA_PATIENT_ID, getPatientTag());
        return metadata;
    }

    /**
     * 校验单个标签值。
     *
     * <p>标签值是标识符，因此空值、逗号和空白都被拒绝：逗号会让 {@code IN [a, b]} 记法产生歧义，
     * 而空白从来不属于本项目的标识符。</p>
     *
     * <p>引号与反斜杠同样被拒绝。pgvector 的过滤转换器把每个值渲染成 JSONPath 字符串字面量，
     * 官方向量存储再把它拼进 SQL 字符串：{@code '} 会提前结束 SQL 字面量，{@code "} 会提前结束
     * JSONPath 字面量，{@code \} 会开启转义序列。三者在这条管道里都无法安全表示，所以 scope 在创建时
     * 就拒绝它们，而不是让查询静默匹配不到（甚至执行另一条 SQL）。</p>
     *
     * @param value 候选标签值
     * @param field 元数据键，用于错误信息
     * @return 通过校验的原值，永不 {@code null}
     * @throws IllegalArgumentException 值空白、含逗号、空白、引号或反斜杠
     */
    public static String requireTag(@Nullable String value, String field) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        if (value.indexOf(',') >= 0) {
            throw new IllegalArgumentException(field + " must not contain a comma");
        }
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (Character.isWhitespace(character)) {
                throw new IllegalArgumentException(field + " must not contain whitespace");
            }
            if (character == '\'' || character == '"' || character == '\\') {
                throw new IllegalArgumentException(field
                        + " must not contain quotes or backslashes, which the vector store's "
                        + "filter expression cannot represent safely");
            }
        }
        return value;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof MedDocumentScope that)) {
            return false;
        }
        return tenantId.equals(that.tenantId)
                && deptId.equals(that.deptId)
                && Objects.equals(patientId, that.patientId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(tenantId, deptId, patientId);
    }

    @Override
    public String toString() {
        return "MedDocumentScope{tenantId='" + tenantId + "', deptId='" + deptId
                + "', patientId='" + getPatientTag() + "'}";
    }
}
