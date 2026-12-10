package com.med.qa.rag;

import com.med.qa.config.VectorStoreConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.TestPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 带标签过滤的检索接线的上下文级守护测试。
 *
 * <p>检索服务是急切实例，方便下一轮的 RAG advisor 直接注入；但它查询的向量存储在第一次使用时
 * 才连 PostgreSQL 并建表。这些测试钉住「接好服务不会把向量存储拖进启动路径」，这正是整套测试在
 * 没有中间件时仍可运行的原因。它们同时断言检索护栏从 {@code application.yml} 绑定，并且
 * {@link SearchRequest} 能在离线状态下组装完成——请求组装路径从不触碰向量存储。</p>
 */
@SpringBootTest
@TestPropertySource(properties = {"spring.flyway.enabled=false", "med.alert.enabled=false"})
class MedRetrievalContextTest {

    @Autowired
    private ConfigurableApplicationContext context;

    @Autowired
    private MedRetrievalService retrievalService;

    @Test
    @DisplayName("the retrieval service is available to the application")
    void serviceIsWired() {
        assertThat(retrievalService).isNotNull();
        assertThat(context.getBeanNamesForType(MedRetrievalService.class)).hasSize(1);
    }

    @Test
    @DisplayName("wiring the service does not instantiate the vector store")
    void vectorStoreStaysUninstantiated() {
        assertThat(context.getBeanFactory().containsSingleton(VectorStoreConfig.VECTOR_STORE)).isFalse();
    }

    @Test
    @DisplayName("the retrieval guard rails are bound from application.yml")
    void retrievalPropertiesAreBound() {
        MedRetrievalProperties properties = context.getBean(MedRetrievalProperties.class);

        assertThat(properties.getTopK()).isEqualTo(4);
        assertThat(properties.getMaxTopK()).isEqualTo(50);
        assertThat(properties.getSimilarityThreshold()).isZero();
        assertThat(properties.getMaxQueryLength()).isEqualTo(1_000);
    }

    @Test
    @DisplayName("a search request is assembled offline without instantiating the store")
    void searchRequestAssembledOffline() {
        SearchRequest request = retrievalService.toSearchRequest(
                MedRetrievalQuery.of("chest pain management",
                        MedDocumentScope.ofPatient("hosp-1", "cardiology", "patient-9")));

        assertThat(request.getQuery()).isEqualTo("chest pain management");
        assertThat(request.getTopK()).isEqualTo(4);
        assertThat(request.getSimilarityThreshold()).isZero();
        assertThat(request.getFilterExpression()).isNotNull();
        assertThat(context.getBeanFactory().containsSingleton(VectorStoreConfig.VECTOR_STORE)).isFalse();
    }

    @Test
    @DisplayName("the assembled filter enforces the isolation scope of the query")
    void assembledFilterEnforcesScope() {
        MedDocumentScope scope = MedDocumentScope.ofDepartment("hosp-7", "oncology");
        SearchRequest request = retrievalService.toSearchRequest(MedRetrievalQuery.of("dosing schedule", scope));

        assertThat(MedRetrievalFilters.matches(
                Map.of(
                        MedDocumentScope.METADATA_TENANT_ID, "hosp-7",
                        MedDocumentScope.METADATA_DEPT_ID, "oncology",
                        MedDocumentScope.METADATA_PATIENT_ID, MedDocumentScope.SHARED_PATIENT_TAG),
                scope, true)).isTrue();
        assertThat(request.getFilterExpression()).isNotNull();
        assertThat(context.getBeanFactory().containsSingleton(VectorStoreConfig.VECTOR_STORE)).isFalse();
    }
}
