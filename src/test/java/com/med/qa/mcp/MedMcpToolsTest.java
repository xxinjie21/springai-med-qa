package com.med.qa.mcp;

import com.med.qa.common.exception.BizException;
import com.med.qa.common.exception.ErrorCode;
import com.med.qa.common.result.PageResult;
import com.med.qa.controller.dto.SessionResponse;
import com.med.qa.controller.dto.TranscriptResponse;
import com.med.qa.domain.entity.ChatSessionDO;
import com.med.qa.domain.enums.SessionStatus;
import com.med.qa.rag.MedDocumentScope;
import com.med.qa.rag.MedRetrievalQuery;
import com.med.qa.rag.MedRetrievalService;
import com.med.qa.rag.MedSourceReference;
import com.med.qa.security.MedPrincipal;
import com.med.qa.security.MedRole;
import com.med.qa.security.MedSecurityContext;
import com.med.qa.security.RequestIdentityGuard;
import com.med.qa.service.MedChatSessionService;
import com.med.qa.service.MedTranscriptService;
import com.med.qa.service.SessionPageQuery;
import com.med.qa.service.SessionTranscript;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.document.Document;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link MedMcpTools} 的单元测试。
 *
 * <p>三个下游服务全部 mock：这里要验证的是工具层如何整理参数、如何把身份声明收敛成隔离范围、
 * 以及在什么情况下根本不触碰下游。真实的检索、会话与轨迹行为由各自服务的测试覆盖；
 * 不需要 Redis、MySQL、向量库或 MCP 传输。</p>
 */
@ExtendWith(MockitoExtension.class)
class MedMcpToolsTest {

    private static final String TENANT = "hosp-1";

    private static final String DEPT = "dept-cardio";

    private static final String PATIENT = "pat-77";

    @Mock
    private MedRetrievalService retrievalService;

    @Mock
    private MedChatSessionService sessionService;

    @Mock
    private MedTranscriptService transcriptService;

    private MedMcpTools tools;

    @AfterEach
    void clearPrincipal() {
        MedSecurityContext.clear();
    }

    private MedMcpTools newTools() {
        return new MedMcpTools(retrievalService, sessionService, transcriptService,
                new RequestIdentityGuard());
    }

    private static MedPrincipal staff() {
        return new MedPrincipal(TENANT, DEPT, MedRole.STAFF, null);
    }

    private static MedPrincipal patient(String patientId) {
        return new MedPrincipal(TENANT, DEPT, MedRole.PATIENT, patientId);
    }

    private static ChatSessionDO session() {
        ChatSessionDO session = new ChatSessionDO();
        session.setSessionId("sess-1");
        session.setTenantId(TENANT);
        session.setDeptId(DEPT);
        session.setPatientId(PATIENT);
        session.setTitle("复诊");
        session.setStatus(SessionStatus.ACTIVE);
        session.setCreatedAt(1000L);
        session.setUpdatedAt(2000L);
        return session;
    }

    private static SessionTranscript transcript() {
        return new SessionTranscript("sess-1", SessionStatus.ACTIVE,
                SessionTranscript.Source.HOT, "sha256:abc", List.of());
    }

    private MedRetrievalQuery captureRetrievalQuery() {
        ArgumentCaptor<MedRetrievalQuery> captor = ArgumentCaptor.forClass(MedRetrievalQuery.class);
        verify(retrievalService).search(captor.capture());
        return captor.getValue();
    }

    @Nested
    @DisplayName("构造")
    class Construction {

        @Test
        @DisplayName("任一依赖为 null 都是编程错误")
        void nullDependenciesAreRejected() {
            RequestIdentityGuard guard = new RequestIdentityGuard();

            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new MedMcpTools(null, sessionService, transcriptService, guard))
                    .withMessageContaining("retrievalService");
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new MedMcpTools(retrievalService, null, transcriptService, guard))
                    .withMessageContaining("sessionService");
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new MedMcpTools(retrievalService, sessionService, null, guard))
                    .withMessageContaining("transcriptService");
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new MedMcpTools(retrievalService, sessionService, transcriptService, null))
                    .withMessageContaining("identityGuard");
        }
    }

    @Nested
    @DisplayName("知识检索")
    class SearchKnowledge {

        @Test
        @DisplayName("没有认证身份时拒绝，且不触碰检索服务")
        void requiresPrincipal() {
            tools = newTools();

            assertThatExceptionOfType(BizException.class)
                    .isThrownBy(() -> tools.searchKnowledge("高血压用药", null, null, null, null))
                    .satisfies(ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
            verifyNoInteractions(retrievalService);
        }

        @Test
        @DisplayName("患者点名别的患者时拒绝，且不触碰检索服务")
        void patientCannotClaimAnotherPatient() {
            tools = newTools();
            MedSecurityContext.setPrincipal(patient(PATIENT));

            assertThatExceptionOfType(BizException.class)
                    .isThrownBy(() -> tools.searchKnowledge("高血压用药", "pat-other", null, null, null))
                    .satisfies(ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
            verifyNoInteractions(retrievalService);
        }

        @Test
        @DisplayName("患者缺省范围就是自己的患者 scope，并默认包含共享文档")
        void patientDefaultsToOwnScope() {
            tools = newTools();
            MedSecurityContext.setPrincipal(patient(PATIENT));
            when(retrievalService.search(any())).thenReturn(List.of(Document.builder()
                    .id("doc-1")
                    .text("降压药首选 ACEI")
                    .metadata(Map.of("title", "高血压指南", "source", "内科手册"))
                    .score(0.88d)
                    .build()));

            List<MedSourceReference> references = tools.searchKnowledge("高血压用药", null, null, null, null);

            MedRetrievalQuery query = captureRetrievalQuery();
            assertThat(query.getScope()).isEqualTo(MedDocumentScope.ofPatient(TENANT, DEPT, PATIENT));
            assertThat(query.isIncludeSharedDocuments()).isTrue();
            assertThat(query.getTopK()).isNull();
            assertThat(query.getSimilarityThreshold()).isNull();
            assertThat(references).hasSize(1);
            assertThat(references.get(0).id()).isEqualTo("doc-1");
            assertThat(references.get(0).title()).isEqualTo("高血压指南");
            assertThat(references.get(0).source()).isEqualTo("内科手册");
            assertThat(references.get(0).score()).isEqualTo(0.88d);
            assertThat(references.get(0).snippet()).isEqualTo("降压药首选 ACEI");
        }

        @Test
        @DisplayName("医生不点名患者时是科室范围")
        void staffWithoutPatientIsDepartmentWide() {
            tools = newTools();
            MedSecurityContext.setPrincipal(staff());
            when(retrievalService.search(any())).thenReturn(List.of());

            assertThat(tools.searchKnowledge("用药", null, null, null, null)).isEmpty();

            assertThat(captureRetrievalQuery().getScope())
                    .isEqualTo(MedDocumentScope.ofDepartment(TENANT, DEPT));
        }

        @Test
        @DisplayName("医生可以用 patientId 收窄到本科室患者")
        void staffCanNarrowToPatient() {
            tools = newTools();
            MedSecurityContext.setPrincipal(staff());
            when(retrievalService.search(any())).thenReturn(List.of());

            tools.searchKnowledge("用药", "pat-2", null, null, null);

            assertThat(captureRetrievalQuery().getScope())
                    .isEqualTo(MedDocumentScope.ofPatient(TENANT, DEPT, "pat-2"));
        }

        @Test
        @DisplayName("显式的 topK、阈值与共享开关原样进入检索查询")
        void explicitKnobsAreForwarded() {
            tools = newTools();
            MedSecurityContext.setPrincipal(staff());
            when(retrievalService.search(any())).thenReturn(List.of());

            tools.searchKnowledge("用药", "pat-2", 7, 0.42d, false);

            MedRetrievalQuery query = captureRetrievalQuery();
            assertThat(query.getTopK()).isEqualTo(7);
            assertThat(query.getSimilarityThreshold()).isEqualTo(0.42d);
            assertThat(query.isIncludeSharedDocuments()).isFalse();
        }

        @Test
        @DisplayName("显式 includeSharedDocuments=true 原样进入查询")
        void explicitSharedDocumentsTrueIsForwarded() {
            tools = newTools();
            MedSecurityContext.setPrincipal(staff());
            when(retrievalService.search(any())).thenReturn(List.of());

            tools.searchKnowledge("用药", null, null, null, Boolean.TRUE);

            assertThat(captureRetrievalQuery().isIncludeSharedDocuments()).isTrue();
        }

        @Test
        @DisplayName("隔离标签违反 scope 契约时映射成 BAD_REQUEST，且不触碰检索服务")
        void invalidScopeTagIsBadRequest() {
            tools = newTools();
            MedSecurityContext.setPrincipal(patient("pat,1"));

            assertThatExceptionOfType(BizException.class)
                    .isThrownBy(() -> tools.searchKnowledge("用药", null, null, null, null))
                    .satisfies(ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
            verifyNoInteractions(retrievalService);
        }

        @Test
        @DisplayName("空白查询与非法 topK 映射成 BAD_REQUEST，且不触碰检索服务")
        void invalidQueryIsBadRequest() {
            tools = newTools();
            MedSecurityContext.setPrincipal(staff());

            assertThatExceptionOfType(BizException.class)
                    .isThrownBy(() -> tools.searchKnowledge("   ", null, null, null, null))
                    .satisfies(ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
            assertThatExceptionOfType(BizException.class)
                    .isThrownBy(() -> tools.searchKnowledge("用药", null, 0, null, null))
                    .satisfies(ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
            verifyNoInteractions(retrievalService);
        }

        @Test
        @DisplayName("检索服务的业务错误原样上抛")
        void retrievalFailurePropagates() {
            tools = newTools();
            MedSecurityContext.setPrincipal(staff());
            when(retrievalService.search(any()))
                    .thenThrow(new BizException(ErrorCode.STORAGE_ERROR, "index down"));

            assertThatExceptionOfType(BizException.class)
                    .isThrownBy(() -> tools.searchKnowledge("用药", null, null, null, null))
                    .satisfies(ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.STORAGE_ERROR));
        }
    }

    @Nested
    @DisplayName("会话记录")
    class SessionRecord {

        @Test
        @DisplayName("没有认证身份时拒绝，且不触碰任何服务")
        void requiresPrincipal() {
            tools = newTools();

            assertThatExceptionOfType(BizException.class)
                    .isThrownBy(() -> tools.getSessionRecord("sess-1"))
                    .satisfies(ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
            verifyNoInteractions(sessionService, transcriptService);
        }

        @Test
        @DisplayName("用认证身份的租户/科室读取轨迹，摘要与来源原样返回")
        void readsWithinThePrincipalScope() {
            tools = newTools();
            MedSecurityContext.setPrincipal(staff());
            when(transcriptService.read(TENANT, DEPT, "sess-1")).thenReturn(transcript());

            TranscriptResponse record = tools.getSessionRecord("sess-1");

            verify(transcriptService).read(TENANT, DEPT, "sess-1");
            assertThat(record.sessionId()).isEqualTo("sess-1");
            assertThat(record.status()).isEqualTo(SessionStatus.ACTIVE);
            assertThat(record.source()).isEqualTo(SessionTranscript.Source.HOT);
            assertThat(record.checksum()).isEqualTo("sha256:abc");
            assertThat(record.messageCount()).isZero();
        }

        @Test
        @DisplayName("会话不可见时由轨迹服务抛出，原样上抛")
        void sessionRefusalPropagates() {
            tools = newTools();
            MedSecurityContext.setPrincipal(patient(PATIENT));
            when(transcriptService.read(TENANT, DEPT, "sess-x"))
                    .thenThrow(new BizException(ErrorCode.NOT_FOUND, "session sess-x does not exist"));

            assertThatExceptionOfType(BizException.class)
                    .isThrownBy(() -> tools.getSessionRecord("sess-x"))
                    .satisfies(ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        }
    }

    @Nested
    @DisplayName("患者会话列表")
    class ListPatientSessions {

        @Test
        @DisplayName("没有认证身份时拒绝，且不触碰会话服务")
        void requiresPrincipal() {
            tools = newTools();

            assertThatExceptionOfType(BizException.class)
                    .isThrownBy(() -> tools.listPatientSessions(null, null, null))
                    .satisfies(ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
            verifyNoInteractions(sessionService);
        }

        @Test
        @DisplayName("患者缺省只列自己的会话")
        void patientDefaultsToOwnSessions() {
            tools = newTools();
            MedSecurityContext.setPrincipal(patient(PATIENT));
            when(sessionService.pageSessions(any()))
                    .thenReturn(PageResult.of(1, 20, 0L, List.of()));

            tools.listPatientSessions(null, null, null);

            ArgumentCaptor<SessionPageQuery> captor = ArgumentCaptor.forClass(SessionPageQuery.class);
            verify(sessionService).pageSessions(captor.capture());
            assertThat(captor.getValue().tenantId()).isEqualTo(TENANT);
            assertThat(captor.getValue().deptId()).isEqualTo(DEPT);
            assertThat(captor.getValue().patientId()).isEqualTo(PATIENT);
        }

        @Test
        @DisplayName("医生点名患者时收窄，并把分页参数透传下去")
        void staffScopeFollowsTheClaim() {
            tools = newTools();
            MedSecurityContext.setPrincipal(staff());
            when(sessionService.pageSessions(any()))
                    .thenReturn(PageResult.of(2, 10, 1L, List.of(session())));

            PageResult<SessionResponse> page = tools.listPatientSessions("pat-2", 2, 10);

            ArgumentCaptor<SessionPageQuery> captor = ArgumentCaptor.forClass(SessionPageQuery.class);
            verify(sessionService).pageSessions(captor.capture());
            assertThat(captor.getValue().patientId()).isEqualTo("pat-2");
            assertThat(captor.getValue().page()).isEqualTo(2);
            assertThat(captor.getValue().size()).isEqualTo(10);
            assertThat(page.page()).isEqualTo(2);
            assertThat(page.total()).isEqualTo(1L);
            assertThat(page.records()).hasSize(1);
            assertThat(page.records().get(0).sessionId()).isEqualTo("sess-1");
        }

        @Test
        @DisplayName("非法页码映射成 BAD_REQUEST，且不触碰会话服务")
        void invalidPageIsBadRequest() {
            tools = newTools();
            MedSecurityContext.setPrincipal(staff());

            assertThatExceptionOfType(BizException.class)
                    .isThrownBy(() -> tools.listPatientSessions(null, 0, null))
                    .satisfies(ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
            verifyNoInteractions(sessionService);
        }
    }
}
