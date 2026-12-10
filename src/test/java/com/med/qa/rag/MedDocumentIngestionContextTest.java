package com.med.qa.rag;

import com.med.qa.config.VectorStoreConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 文档入库接线的上下文级守护测试。
 *
 * <p>服务本身是急切实例，好让 RAG 管理端点能注入它；但它写入的向量存储在第一次使用时才连
 * PostgreSQL 并建表。这些测试钉住「接好服务不会把向量存储拖进启动路径」，这正是整套测试在没有
 * 中间件时仍可运行的原因。</p>
 *
 * <p>这里刻意关掉告警链：它会让共享上下文少做与本次断言无关的调度工作。</p>
 */
@SpringBootTest
@TestPropertySource(properties = {"spring.flyway.enabled=false", "med.alert.enabled=false"})
class MedDocumentIngestionContextTest {

    @Autowired
    private ConfigurableApplicationContext context;

    @Autowired
    private MedDocumentService documentService;

    @Test
    @DisplayName("入库服务已装配到应用上下文")
    void serviceIsWired() {
        assertThat(documentService).isNotNull();
        assertThat(context.getBeanNamesForType(MedDocumentService.class)).hasSize(1);
    }

    @Test
    @DisplayName("接好服务不会实例化向量存储")
    void vectorStoreStaysUninstantiated() {
        assertThat(context.getBeanFactory().containsSingleton(VectorStoreConfig.VECTOR_STORE)).isFalse();
    }

    @Test
    @DisplayName("文档可以在离线状态下组装，不需要 embedding 或 PostgreSQL")
    void documentsAreAssembledOffline() {
        var document = documentService.toDocument(MedDocumentRequest.of("triage protocol",
                MedDocumentScope.ofDepartment("hosp-1", "cardiology")));

        assertThat(document.getText()).isEqualTo("triage protocol");
        assertThat(document.getMetadata())
                .containsEntry(MedDocumentScope.METADATA_TENANT_ID, "hosp-1")
                .containsEntry(MedDocumentScope.METADATA_DEPT_ID, "cardiology")
                .containsEntry(MedDocumentScope.METADATA_PATIENT_ID, MedDocumentScope.SHARED_PATIENT_TAG);
        assertThat(context.getBeanFactory().containsSingleton(VectorStoreConfig.VECTOR_STORE)).isFalse();
    }

    @Test
    @DisplayName("入库护栏与 pgvector 拓扑都已从 application.yml 绑定")
    void ingestionAndVectorPropertiesAreBound() {
        MedDocumentIngestionProperties properties = context.getBean(MedDocumentIngestionProperties.class);

        assertThat(properties.getBatchSize()).isEqualTo(25);
        assertThat(properties.getMaxContentLength()).isEqualTo(20_000);
        assertThat(properties.getMaxDocumentsPerRequest()).isEqualTo(500);

        MedPgVectorProperties pgVector = context.getBean(MedPgVectorProperties.class);
        assertThat(pgVector.getTableName()).isEqualTo("med_document_vector");
        assertThat(pgVector.getSchemaName()).isEqualTo("public");
        assertThat(pgVector.getDimension()).isEqualTo(1536);
    }
}
