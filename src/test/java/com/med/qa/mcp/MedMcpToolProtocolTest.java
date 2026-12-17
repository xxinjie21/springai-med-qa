package com.med.qa.mcp;

import com.med.qa.rag.MedRetrievalService;
import com.med.qa.security.MedPrincipal;
import com.med.qa.security.MedRole;
import com.med.qa.security.MedSecurityContext;
import com.med.qa.security.RequestIdentityGuard;
import com.med.qa.service.MedChatSessionService;
import com.med.qa.service.MedTranscriptService;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.document.Document;
import org.springframework.ai.mcp.annotation.provider.tool.SyncMcpToolProvider;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * MCP 工具协议层的最小往返测试。
 *
 * <p>不启动传输，也不占端口：用 Spring AI 官方的 {@link SyncMcpToolProvider} 把
 * {@link MedMcpTools} 的注解方法编译成真正的 MCP {@code Tool} 规范，然后像 MCP 服务器那样用
 * {@code CallToolRequest} 调用它的 call handler，断言 JSON schema、正常结果与错误结果。
 * 这样验证的是「注解 → MCP 工具规范 → 参数绑定 → 方法调用 → CallToolResult」这条协议链，
 * 而不是工具方法本身（那由 {@link MedMcpToolsTest} 覆盖）。</p>
 */
@ExtendWith(MockitoExtension.class)
class MedMcpToolProtocolTest {

    private static final String TENANT = "hosp-1";

    private static final String DEPT = "dept-cardio";

    @Mock
    private MedRetrievalService retrievalService;

    @Mock
    private MedChatSessionService sessionService;

    @Mock
    private MedTranscriptService transcriptService;

    @AfterEach
    void clearPrincipal() {
        MedSecurityContext.clear();
    }

    private List<McpServerFeatures.SyncToolSpecification> specifications() {
        MedMcpTools tools = new MedMcpTools(retrievalService, sessionService, transcriptService,
                new RequestIdentityGuard());
        return new SyncMcpToolProvider(List.of(tools)).getToolSpecifications();
    }

    private static McpServerFeatures.SyncToolSpecification specification(
            List<McpServerFeatures.SyncToolSpecification> specifications, String name) {
        return specifications.stream()
                .filter(specification -> name.equals(specification.tool().name()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("tool " + name + " was not registered"));
    }

    private static String textOf(McpSchema.CallToolResult result) {
        return result.content().stream()
                .filter(McpSchema.TextContent.class::isInstance)
                .map(content -> ((McpSchema.TextContent) content).text())
                .findFirst()
                .orElse("");
    }

    @Test
    @DisplayName("三个工具都带名字、说明与入参 schema 注册到 MCP")
    void toolsAreRegisteredWithSchema() {
        List<McpServerFeatures.SyncToolSpecification> specifications = specifications();

        assertThat(specifications).extracting(specification -> specification.tool().name())
                .containsExactlyInAnyOrder("med_search_knowledge", "med_get_session_record",
                        "med_list_patient_sessions");
        McpSchema.Tool search = specification(specifications, "med_search_knowledge").tool();
        assertThat(search.description()).isNotBlank();
        assertThat(search.inputSchema()).containsKey("properties");
        assertThat(search.inputSchema().toString()).contains("query", "patientId", "topK");
    }

    @Test
    @DisplayName("一次 tools/call 往返：参数绑定 → 工具方法 → JSON 文本结果")
    void toolCallRoundTrip() {
        MedSecurityContext.setPrincipal(new MedPrincipal(TENANT, DEPT, MedRole.STAFF, null));
        when(retrievalService.search(any())).thenReturn(List.of(Document.builder()
                .id("doc-1")
                .text("降压药首选 ACEI")
                .metadata(Map.of("title", "高血压指南", "source", "内科手册"))
                .score(0.9d)
                .build()));
        McpServerFeatures.SyncToolSpecification specification =
                specification(specifications(), "med_search_knowledge");

        McpSchema.CallToolResult result = specification.callHandler().apply(
                mock(McpSyncServerExchange.class),
                new McpSchema.CallToolRequest("med_search_knowledge",
                        Map.of("query", "高血压用药", "topK", 3), null));

        assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
        assertThat(textOf(result)).contains("doc-1", "高血压指南", "内科手册");
    }

    @Test
    @DisplayName("缺少必填入参时协议层返回 isError，而不是调用工具方法")
    void missingRequiredArgumentIsAnErrorResult() {
        MedSecurityContext.setPrincipal(new MedPrincipal(TENANT, DEPT, MedRole.STAFF, null));
        McpServerFeatures.SyncToolSpecification specification =
                specification(specifications(), "med_search_knowledge");

        McpSchema.CallToolResult result = specification.callHandler().apply(
                mock(McpSyncServerExchange.class),
                new McpSchema.CallToolRequest("med_search_knowledge", Map.of(), null));

        assertThat(result.isError()).isEqualTo(Boolean.TRUE);
        assertThat(textOf(result)).contains("query");
    }

    @Test
    @DisplayName("没有认证身份时工具返回 isError，且带业务拒绝信息")
    void unauthenticatedCallIsAnErrorResult() {
        McpServerFeatures.SyncToolSpecification specification =
                specification(specifications(), "med_get_session_record");

        McpSchema.CallToolResult result = specification.callHandler().apply(
                mock(McpSyncServerExchange.class),
                new McpSchema.CallToolRequest("med_get_session_record",
                        Map.of("sessionId", "sess-1"), null));

        assertThat(result.isError()).isEqualTo(Boolean.TRUE);
        assertThat(textOf(result)).contains("authenticated caller");
    }
}
