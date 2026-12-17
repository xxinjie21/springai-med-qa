package com.med.qa.mcp;

import com.med.qa.rag.MedRetrievalService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * MCP HTTP 传输的最小协议往返测试。
 *
 * <p>只在这个测试里打开 MCP server，并选用无状态的 streamable HTTP 协议：每个 POST 都是一次
 * 完整的 JSON-RPC 请求，不需要先 initialize 再带 session id。MockMvc 直接驱动真实的
 * {@code ApiKeyAuthFilter → MCP 路由 → @McpTool 回调 → MedMcpTools → 下游服务} 链路，
 * 不监听端口、不启动容器。下游只 mock 检索服务（它才会连向量库），身份、守卫和 MCP 层都是真的。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.flyway.enabled=false",
        "med.rate-limit.enabled=false",
        "med.audit.enabled=false",
        "med.alert.enabled=false",
        "med.security.enabled=true",
        "med.security.require-auth=true",
        "med.security.keys.staffkey.tenant-id=hosp-1",
        "med.security.keys.staffkey.dept-id=dept-cardio",
        "med.security.keys.staffkey.role=STAFF",
        "spring.ai.mcp.server.enabled=true",
        "spring.ai.mcp.server.protocol=STATELESS"
})
class MedMcpHttpContractTest {

    private static final String TOOLS_CALL = "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\","
            + "\"params\":{\"name\":\"med_search_knowledge\",\"arguments\":{\"query\":\"高血压用药\"}}}";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MedRetrievalService retrievalService;

    @Test
    @DisplayName("携带 API Key 的 tools/call 走完 MCP 传输并返回工具结果")
    void toolCallTravelsThroughTheMcpTransport() throws Exception {
        when(retrievalService.search(any())).thenReturn(List.of(Document.builder()
                .id("doc-1")
                .text("降压药首选 ACEI")
                .build()));

        String body = mockMvc.perform(post("/mcp")
                        .header("X-API-Key", "staffkey")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                        .content(TOOLS_CALL))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).contains("\"id\":7", "doc-1");
    }

    @Test
    @DisplayName("没有 API Key 时请求在 MCP 层之前就被认证过滤器拒绝")
    void missingApiKeyIsRejectedBeforeTheToolRuns() throws Exception {
        int status = mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                        .content(TOOLS_CALL))
                .andReturn().getResponse().getStatus();

        assertThat(status).isEqualTo(401);
        verifyNoInteractions(retrievalService);
    }
}
