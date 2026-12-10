package com.med.qa.rag;

import com.med.qa.config.VectorStoreConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * RAG advisor 工厂接线的上下文级守护测试。
 *
 * <p>工厂是急切实例，通过 {@link org.springframework.context.annotation.Lazy} 注入向量存储，
 * 因此必须能在离线状态下组装 advisor，不需要连接 PostgreSQL。这些测试钉住「接好工厂不会把向量
 * 存储拖进启动路径」，并验证真实 Spring 上下文能构建带作用域的 advisor（隔离过滤表达式与检索
 * 服务使用的是同一份）。</p>
 */
@SpringBootTest
@TestPropertySource(properties = {"spring.flyway.enabled=false", "med.alert.enabled=false"})
class MedRagAdvisorContextTest {

    @Autowired
    private ConfigurableApplicationContext context;

    @Autowired
    private MedRagAdvisorFactory advisorFactory;

    @Test
    @DisplayName("the advisor factory is available to the application")
    void factoryIsWired() {
        assertThat(advisorFactory).isNotNull();
        assertThat(context.getBeanNamesForType(MedRagAdvisorFactory.class)).hasSize(1);
    }

    @Test
    @DisplayName("a scoped QuestionAnswerAdvisor can be built offline")
    void advisorBuildsOffline() {
        MedDocumentScope scope = MedDocumentScope.ofPatient("tenant-1", "dept-cardio", "patient-9");

        Advisor advisor = advisorFactory.createAdvisor(scope);

        assertThat(advisor).isInstanceOf(QuestionAnswerAdvisor.class);
        assertThat(advisor.getOrder()).isEqualTo(1);
    }

    @Test
    @DisplayName("wiring the factory does not instantiate the vector store")
    void vectorStoreStaysUninstantiated() {
        assertThat(context.getBeanFactory().containsSingleton(VectorStoreConfig.VECTOR_STORE)).isFalse();
    }

    @Test
    @DisplayName("the assembled search request carries the same isolation filter as the retrieval service")
    void searchRequestCarriesScope() {
        MedDocumentScope scope = MedDocumentScope.ofPatient("tenant-1", "dept-cardio", "patient-9");

        SearchRequest request = advisorFactory.toSearchRequest(scope, true);

        assertThat(request.getFilterExpression()).isEqualTo(MedRetrievalFilters.scope(scope, true));
        assertThat(request.getTopK()).isEqualTo(4);
    }
}
