package com.med.qa.config;

import com.med.qa.rag.MedPgVectorProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 向量存储接线的上下文级守护测试。
 *
 * <p>引入 pgvector starter 会带来一个自动配置：它会在 ShardingSphere 的 MySQL JdbcTemplate 上急着
 * 建向量表。这些测试钉住让整套测试在没有中间件时仍可运行的不变量：向量存储 Bean 保持懒加载、
 * starter 的自动配置被排除，同时 Redis 缓存继续使用 Lettuce。</p>
 *
 * <p>这里刻意关掉告警链，与其他离线上下文守护测试保持一致，从而共享同一个缓存上下文。</p>
 */
@SpringBootTest
@TestPropertySource(properties = {"spring.flyway.enabled=false", "med.alert.enabled=false"})
class VectorStoreContextTest {

    @Autowired
    private ConfigurableApplicationContext context;

    @Test
    @DisplayName("the vector store bean is declared but not instantiated during context refresh")
    void vectorStoreBeanIsLazy() {
        assertThat(context.getBeanFactory().getBeanDefinition(VectorStoreConfig.VECTOR_STORE).isLazyInit())
                .isTrue();
        assertThat(context.getBeanFactory().containsSingleton(VectorStoreConfig.VECTOR_STORE)).isFalse();
    }

    @Test
    @DisplayName("the starter's auto-configuration is excluded, so no eager table creation happens")
    void pgVectorStoreAutoConfigurationExcluded() {
        List<String> excluded = Binder.get(context.getEnvironment())
                .bind("spring.autoconfigure.exclude", Bindable.listOf(String.class))
                .orElseGet(List::of);

        assertThat(excluded)
                .as("application.yml must exclude the eager pgvector auto-configuration")
                .contains("org.springframework.ai.vectorstore.pgvector.autoconfigure.PgVectorStoreAutoConfiguration");
        assertThat(context.containsBean("vectorStore"))
                .as("the auto-configured 'vectorStore' bean must not be present")
                .isFalse();
    }

    @Test
    @DisplayName("the message cache keeps its Lettuce connection factory")
    void redisConnectionFactoryStaysLettuce() {
        assertThat(context.getBean(RedisConnectionFactory.class)).isInstanceOf(LettuceConnectionFactory.class);
    }

    @Test
    @DisplayName("the pgvector topology is bound from application.yml")
    void pgVectorTopologyIsBound() {
        MedPgVectorProperties properties = context.getBean(MedPgVectorProperties.class);

        assertThat(properties.getTableName()).isEqualTo("med_document_vector");
        assertThat(properties.getSchemaName()).isEqualTo("public");
        assertThat(properties.getDimension()).isEqualTo(1536);
        assertThat(properties.getTopK()).isEqualTo(4);
        assertThat(properties.isInitializeSchema()).isTrue();
    }
}
