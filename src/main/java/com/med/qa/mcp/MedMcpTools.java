package com.med.qa.mcp;

import com.med.qa.common.exception.BizException;
import com.med.qa.common.exception.ErrorCode;
import com.med.qa.common.result.PageResult;
import com.med.qa.controller.dto.SessionResponse;
import com.med.qa.controller.dto.TranscriptResponse;
import com.med.qa.domain.entity.ChatSessionDO;
import com.med.qa.rag.MedDocumentScope;
import com.med.qa.rag.MedRetrievalQuery;
import com.med.qa.rag.MedRetrievalService;
import com.med.qa.rag.MedSourceReference;
import com.med.qa.security.MedCallerScope;
import com.med.qa.security.MedPrincipal;
import com.med.qa.security.MedSecurityContext;
import com.med.qa.security.RequestIdentityGuard;
import com.med.qa.service.MedChatSessionService;
import com.med.qa.service.MedTranscriptService;
import com.med.qa.service.SessionPageQuery;
import com.med.qa.service.SessionTranscript;
import org.springframework.ai.document.Document;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 以 MCP 工具形式对外暴露本服务的两类能力：医疗知识检索与患者会诊记录查询。
 *
 * <h2>身份与隔离</h2>
 * <p>工具参数里没有租户和科室——和 REST 接口一样，身份只来自
 * {@link com.med.qa.security.ApiKeyAuthFilter} 解析出的 {@link MedPrincipal}（HTTP 传输）。
 * 调用者最多只能用一个 {@code patientId} 把范围收窄，收窄声明由 {@link RequestIdentityGuard}
 * 与认证身份核对：患者只能指向自己，医生只能在自己的科室里点名患者。没有认证身份的调用
 * （例如未绑定主体的 stdio 会话）一律拒绝，绝不退化成“匿名但可以查询”。</p>
 *
 * <h2>为什么不自己实现检索或查询</h2>
 * <p>每个方法只做参数整理，然后转交给已有服务：知识检索走
 * {@link MedRetrievalService}（标签过滤、Top-K 护栏、越权结果 fail closed 都在那里），
 * 会话与轨迹读取走 {@link MedChatSessionService} / {@link MedTranscriptService}
 * （租户/科室匹配、患者归属、冷热副本选择都在那里）。MCP 只是另一个入口，不是另一套规则。</p>
 *
 * <h2>错误语义</h2>
 * <p>业务失败抛 {@link BizException}，由 MCP 框架转成 {@code isError=true} 的工具结果；
 * 参数本身不合法（空白查询、越界的 Top-K 等）统一映射为 {@link ErrorCode#BAD_REQUEST}，
 * 不让调用方从异常类型去猜。</p>
 */
@Service
public class MedMcpTools {

    private final MedRetrievalService retrievalService;

    private final MedChatSessionService sessionService;

    private final MedTranscriptService transcriptService;

    private final RequestIdentityGuard identityGuard;

    /**
     * 创建工具集合。
     *
     * @param retrievalService 标签隔离的知识检索服务，不能为 {@code null}
     * @param sessionService   会诊会话生命周期服务，不能为 {@code null}
     * @param transcriptService 会话轨迹读取服务，不能为 {@code null}
     * @param identityGuard    把调用者声明与认证身份对齐的守卫，不能为 {@code null}
     * @throws IllegalArgumentException 任一参数为 {@code null}
     */
    public MedMcpTools(MedRetrievalService retrievalService,
                       MedChatSessionService sessionService,
                       MedTranscriptService transcriptService,
                       RequestIdentityGuard identityGuard) {
        if (retrievalService == null) {
            throw new IllegalArgumentException("retrievalService must not be null");
        }
        if (sessionService == null) {
            throw new IllegalArgumentException("sessionService must not be null");
        }
        if (transcriptService == null) {
            throw new IllegalArgumentException("transcriptService must not be null");
        }
        if (identityGuard == null) {
            throw new IllegalArgumentException("identityGuard must not be null");
        }
        this.retrievalService = retrievalService;
        this.sessionService = sessionService;
        this.transcriptService = transcriptService;
        this.identityGuard = identityGuard;
    }

    /**
     * 在调用者有权访问的医疗知识库里做一次语义检索。
     *
     * <p>查询文本原样交给检索服务，既不解析也不记录；命中的文档被压缩成
     * {@link MedSourceReference}（文档标识、标题、来源、相似度、片段），足够让调用方引用出处，
     * 又不会把整篇临床材料重复外泄。</p>
     *
     * @param query                  临床问题或检索关键词，不能为空白
     * @param patientId              可选的患者收窄声明，必须与认证身份一致
     * @param topK                   可选返回条数，受 {@code med.rag.retrieval.max-top-k} 约束
     * @param similarityThreshold    可选相似度下限，取值 {@code [0, 1]}
     * @param includeSharedDocuments 是否包含科室共享文档，缺省为 {@code true}
     * @return 命中文档的来源引用，按检索顺序去重，永远不为 {@code null}
     * @throws BizException {@link ErrorCode#FORBIDDEN} 调用者未认证或声明越权，
     *                      {@link ErrorCode#BAD_REQUEST} 参数不合法，
     *                      以及检索服务抛出的存储/模型错误
     */
    @McpTool(name = "med_search_knowledge",
            description = "在调用者有权访问的医疗知识库中做语义检索，返回命中片段的文档标识、标题、"
                    + "来源与相似度。租户/科室范围由认证身份决定；patientId 只能把范围收窄到"
                    + "调用者有权访问的患者。")
    public List<MedSourceReference> searchKnowledge(
            @McpToolParam(description = "临床问题或检索关键词", required = true) String query,
            @McpToolParam(description = "可选患者 id：医生可点名本科室患者，患者只能是自己",
                    required = false) String patientId,
            @McpToolParam(description = "返回文档数，缺省用服务端配置", required = false) Integer topK,
            @McpToolParam(description = "相似度下限，取值 [0,1]，缺省用服务端配置",
                    required = false) Double similarityThreshold,
            @McpToolParam(description = "是否包含科室共享文档，缺省 true",
                    required = false) Boolean includeSharedDocuments) {
        MedCallerScope scope = identityGuard.resolve(requirePrincipal(), null, null, patientId);
        MedRetrievalQuery.Builder builder = MedRetrievalQuery
                .builder(query, toDocumentScope(scope))
                .includeSharedDocuments(includeSharedDocuments == null || includeSharedDocuments);
        if (topK != null) {
            builder.topK(topK);
        }
        if (similarityThreshold != null) {
            builder.similarityThreshold(similarityThreshold);
        }
        MedRetrievalQuery retrieval;
        try {
            retrieval = builder.build();
        } catch (IllegalArgumentException ex) {
            throw new BizException(ErrorCode.BAD_REQUEST, ex.getMessage(), ex);
        }
        List<Document> documents = retrievalService.search(retrieval);
        return MedSourceReference.from(documents);
    }

    /**
     * 按会话 id 读取一份患者会诊记录。
     *
     * <p>完全委托给 {@link MedTranscriptService#read}：它先经 {@link MedChatSessionService#getSession}
     * 解析会话（租户/科室不匹配按不存在上报，患者越权由
     * {@link com.med.qa.security.PatientAccessGuard} 拒绝），再选择热表或已认证冷副本。
     * 这里不新增任何“按 id 直读”的无守卫原语，也不重复读一次会话。</p>
     *
     * @param sessionId 会诊会话 id，不能为空白
     * @return 完整轨迹、读取来源与规范摘要，永远不为 {@code null}
     * @throws BizException {@link ErrorCode#FORBIDDEN} 调用者未认证或越权，
     *                      {@link ErrorCode#NOT_FOUND} 会话不在调用者科室，
     *                      {@link ErrorCode#STORAGE_ERROR} 读取失败或两份副本都无法认证
     */
    @McpTool(name = "med_get_session_record",
            description = "按会话 id 读取一份患者会诊记录：完整消息轨迹、读取来源（热表/冷副本）"
                    + "与规范摘要。租户/科室来自认证身份，患者只能读自己的会话。")
    public TranscriptResponse getSessionRecord(
            @McpToolParam(description = "会诊会话 id", required = true) String sessionId) {
        MedPrincipal principal = requirePrincipal();
        SessionTranscript transcript = transcriptService.read(
                principal.getTenantId(), principal.getDeptId(), sessionId);
        return TranscriptResponse.from(transcript);
    }

    /**
     * 按患者 id 分页列出会诊会话。
     *
     * <p>患者只能列自己的会话；医生可以列本科室任意患者，缺省 {@code patientId} 时列出整个科室。
     * 分页参数沿用 {@link SessionPageQuery} 与 {@link MedChatSessionService#resolvePageSize} 的护栏。</p>
     *
     * @param patientId 患者 id，缺省表示认证身份的默认范围
     * @param page      从 1 开始的页码，缺省 1
     * @param size      每页条数，缺省用服务端配置
     * @return 会话分页结果，永远不为 {@code null}
     * @throws BizException {@link ErrorCode#FORBIDDEN} 调用者未认证或声明越权，
     *                      {@link ErrorCode#BAD_REQUEST} 分页参数不合法，
     *                      {@link ErrorCode#STORAGE_ERROR} 查询失败
     */
    @McpTool(name = "med_list_patient_sessions",
            description = "按患者 id 分页列出会诊会话。患者只能列自己；医生可列本科室任意患者，"
                    + "patientId 缺省时列出整个科室。")
    public PageResult<SessionResponse> listPatientSessions(
            @McpToolParam(description = "患者 id；患者缺省为自己，医生缺省表示整个科室",
                    required = false) String patientId,
            @McpToolParam(description = "页码，从 1 开始，缺省 1", required = false) Integer page,
            @McpToolParam(description = "每页条数，缺省用服务端配置", required = false) Integer size) {
        MedPrincipal principal = requirePrincipal();
        MedCallerScope scope = identityGuard.resolve(principal, null, null, patientId);
        SessionPageQuery query;
        try {
            SessionPageQuery.Builder builder = SessionPageQuery
                    .builder(principal.getTenantId(), principal.getDeptId())
                    .patientId(scope.patientId());
            if (page != null) {
                builder.page(page);
            }
            if (size != null) {
                builder.size(size);
            }
            query = builder.build();
        } catch (IllegalArgumentException ex) {
            throw new BizException(ErrorCode.BAD_REQUEST, ex.getMessage(), ex);
        }
        PageResult<ChatSessionDO> result = sessionService.pageSessions(query);
        List<SessionResponse> records = result.records().stream()
                .map(SessionResponse::from)
                .toList();
        return PageResult.of(result.page(), result.size(), result.total(), records);
    }

    /**
     * 取当前调用者，没有就拒绝。
     *
     * <p>MCP 工具和 REST 接口共用同一套身份模型：身份只来自传输层认证，从不来自工具参数。
     * stdio 传输不经过 HTTP 过滤器，因此默认没有主体，工具会 fail closed 而不是匿名放行。</p>
     *
     * @return 已认证的调用者，永远不为 {@code null}
     * @throws BizException {@link ErrorCode#FORBIDDEN} 当前线程没有认证主体
     */
    private static MedPrincipal requirePrincipal() {
        MedPrincipal principal = MedSecurityContext.getCurrent();
        if (principal == null) {
            throw new BizException(ErrorCode.FORBIDDEN,
                    "MCP tools require an authenticated caller; use the HTTP transport with an API key");
        }
        return principal;
    }

    /**
     * 把调用者范围翻译成向量库的隔离标签。
     *
     * @param scope 已与认证身份对齐的调用者范围，不能为 {@code null}
     * @return 对应的文档隔离 scope，永远不为 {@code null}
     * @throws BizException {@link ErrorCode#BAD_REQUEST} 标签违反 scope 契约
     */
    private static MedDocumentScope toDocumentScope(MedCallerScope scope) {
        try {
            if (scope.patientId() != null) {
                return MedDocumentScope.ofPatient(scope.tenantId(), scope.deptId(), scope.patientId());
            }
            return MedDocumentScope.ofDepartment(scope.tenantId(), scope.deptId());
        } catch (IllegalArgumentException ex) {
            throw new BizException(ErrorCode.BAD_REQUEST, ex.getMessage(), ex);
        }
    }
}
