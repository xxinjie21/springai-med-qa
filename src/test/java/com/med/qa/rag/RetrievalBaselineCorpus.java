package com.med.qa.rag;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 检索质量黄金集所对照的冻结语料：六篇文档，覆盖两个租户、两个科室、两个患者。
 *
 * <h2>为什么语料是一份共享夹具</h2>
 * <p>黄金集里的每个文档标识符都必须指向真实存在的文档，否则一次过期的标注会表现为灾难性的检索
 * 退化，而不是一个坏夹具。语料最初只存在于集成测试内部，于是「标注文档存在」只能在需要 Docker 的
 * 评测里检查；把它抽到这里之后，离线门禁与集成评测读同一份定义，标注的完整性在普通单测里就能校验。</p>
 *
 * <h2>内容约定</h2>
 * <p>每篇文档只带少量独特的临床词元，使确定性 embedding 下的排序可以复现：同一段文本永远得到同一个
 * 向量，共享词元越多的文档余弦相似度越高。语料是纯构造的合成文本，不含任何真实患者数据。</p>
 *
 * <p>本类是无状态工具类，不能被实例化。</p>
 */
public final class RetrievalBaselineCorpus {

    /** 第一个租户。 */
    public static final String TENANT_A = "tenant-a";

    /** 第二个租户，用于验证跨租户隔离。 */
    public static final String TENANT_B = "tenant-b";

    /** 心血管内科。 */
    public static final String DEPT_CARDIO = "dept-cardio";

    /** 神经内科。 */
    public static final String DEPT_NEURO = "dept-neuro";

    /** 第一位患者。 */
    public static final String PATIENT_ONE = "patient-1";

    /** 第二位患者。 */
    public static final String PATIENT_TWO = "patient-2";

    /** 租户 A 心血管内科的高血压指南。 */
    public static final String DOC_GUIDE_HYPERTENSION = "doc-baseline-guide-hypertension";

    /** 租户 A 心血管内科患者一的用药记录。 */
    public static final String DOC_RECORD_PATIENT_ONE = "doc-baseline-record-patient-1";

    /** 租户 A 心血管内科患者二的用药记录。 */
    public static final String DOC_RECORD_PATIENT_TWO = "doc-baseline-record-patient-2";

    /** 租户 A 心血管内科的糖尿病指南。 */
    public static final String DOC_GUIDE_DIABETES = "doc-baseline-guide-diabetes";

    /** 租户 A 神经内科的脑卒中指南。 */
    public static final String DOC_GUIDE_STROKE = "doc-baseline-guide-stroke";

    /** 租户 B 心血管内科的高血压指南，标题与租户 A 的同名指南相同。 */
    public static final String DOC_GUIDE_HYPERTENSION_B = "doc-baseline-guide-hypertension-b";

    /**
     * 评测使用的确定性 embedding 宽度。
     *
     * <p>集成评测与离线门禁必须用同一个值：宽度不同，哈希落点就不同，两边的排序便不再可比较。
     * 取值 256 而不是替身的默认 32，是为了让无关临床词之间的哈希碰撞更难打乱黄金集钉住的顺序。</p>
     */
    public static final int EMBEDDING_DIMENSIONS = 256;

    private RetrievalBaselineCorpus() {
        throw new AssertionError("RetrievalBaselineCorpus is a utility class");
    }

    /**
     * 语料中的一篇文档。
     *
     * @param id     写入向量索引的标识符，非空
     * @param scope  隔离标签，非 {@code null}
     * @param text   被原样索引的文档正文，非空
     * @param source 调用方元数据属性，用于证明非保留元数据在入库后仍然存在
     */
    public record CorpusDocument(String id, MedDocumentScope scope, String text, String source) {
    }

    /**
     * 返回冻结语料，按标识符索引且保持声明顺序。
     *
     * @return 每次调用都新建、可安全修改的映射，永不 {@code null}
     */
    public static Map<String, CorpusDocument> documents() {
        Map<String, CorpusDocument> documents = new LinkedHashMap<>();
        put(documents, DOC_GUIDE_HYPERTENSION, departmentScope(TENANT_A, DEPT_CARDIO),
                "高血压 诊疗 指南 首选 药物 钙通道阻滞剂 随访 复诊", "department-guideline");
        put(documents, DOC_RECORD_PATIENT_ONE, patientScope(TENANT_A, DEPT_CARDIO, PATIENT_ONE),
                "患者 高血压 用药 记录 钙通道阻滞剂 依从性", "discharge-summary");
        put(documents, DOC_RECORD_PATIENT_TWO, patientScope(TENANT_A, DEPT_CARDIO, PATIENT_TWO),
                "患者 糖尿病 用药 记录 二甲双胍 血糖", "discharge-summary");
        put(documents, DOC_GUIDE_DIABETES, departmentScope(TENANT_A, DEPT_CARDIO),
                "糖尿病 诊疗 指南 首选 药物 二甲双胍 随访 复诊", "department-guideline");
        put(documents, DOC_GUIDE_STROKE, departmentScope(TENANT_A, DEPT_NEURO),
                "脑卒中 诊疗 指南 首选 药物 阿司匹林 随访", "department-guideline");
        put(documents, DOC_GUIDE_HYPERTENSION_B, departmentScope(TENANT_B, DEPT_CARDIO),
                "高血压 诊疗 指南 首选 药物 血管紧张素 随访 复诊", "department-guideline");
        return documents;
    }

    /**
     * 返回冻结语料的文档列表，保持声明顺序。
     *
     * @return 不可变列表，永不 {@code null}
     */
    public static List<CorpusDocument> orderedDocuments() {
        return List.copyOf(documents().values());
    }

    /**
     * 构造患者级作用域。
     *
     * @param tenantId  租户标识符
     * @param deptId    科室标识符
     * @param patientId 患者标识符
     * @return 患者级作用域，永不 {@code null}
     */
    public static MedDocumentScope patientScope(String tenantId, String deptId, String patientId) {
        return MedDocumentScope.ofPatient(tenantId, deptId, patientId);
    }

    /**
     * 构造科室级作用域。
     *
     * @param tenantId 租户标识符
     * @param deptId   科室标识符
     * @return 科室级作用域，永不 {@code null}
     */
    public static MedDocumentScope departmentScope(String tenantId, String deptId) {
        return MedDocumentScope.ofDepartment(tenantId, deptId);
    }

    private static void put(Map<String, CorpusDocument> documents, String id, MedDocumentScope scope,
                            String text, String source) {
        documents.put(id, new CorpusDocument(id, scope, text, source));
    }
}
