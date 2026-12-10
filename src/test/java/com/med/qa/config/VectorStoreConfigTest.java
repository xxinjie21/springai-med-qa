package com.med.qa.config;

import com.med.qa.rag.MedPgVectorJdbc;
import com.med.qa.rag.MedPgVectorProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.embedding.BatchingStrategy;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link VectorStoreConfig} 的单元测试。
 *
 * <p>用 mock 的 {@link JdbcTemplate} 与 embedding 模型构建向量存储：官方 {@code PgVectorStore}
 * 只在 {@code afterPropertiesSet()} 里才连 PostgreSQL，所以整套接线不需要数据库就能断言。</p>
 */
class VectorStoreConfigTest {

    private static MedPgVectorProperties defaultProperties() {
        return new MedPgVectorProperties();
    }

    private static JdbcTemplate jdbcTemplate() {
        return Mockito.mock(JdbcTemplate.class);
    }

    // ---------------------------------------------------------------- buildVectorStore

    @Test
    @DisplayName("the store is built from the externalized pgvector topology")
    void buildVectorStoreAppliesProperties() {
        MedPgVectorProperties properties = defaultProperties();
        properties.setTableName("cardiology_vectors");
        properties.setSchemaName("rag");
        properties.setDimension(768);
        properties.setInitializeSchema(false);

        PgVectorStore store = VectorStoreConfig.buildVectorStore(
                jdbcTemplate(), Mockito.mock(EmbeddingModel.class), properties, null);

        assertThat(ReflectionTestUtils.getField(store, "vectorTableName")).isEqualTo("cardiology_vectors");
        assertThat(ReflectionTestUtils.getField(store, "schemaName")).isEqualTo("rag");
        assertThat(ReflectionTestUtils.getField(store, "dimensions")).isEqualTo(768);
        assertThat(ReflectionTestUtils.getField(store, "initializeSchema")).isEqualTo(false);
    }

    @Test
    @DisplayName("defaults produce the medical document table with cosine HNSW and text ids")
    void buildVectorStoreUsesTheMedicalDefaults() {
        PgVectorStore store = VectorStoreConfig.buildVectorStore(
                jdbcTemplate(), Mockito.mock(EmbeddingModel.class), defaultProperties(), null);

        assertThat(ReflectionTestUtils.getField(store, "vectorTableName")).isEqualTo("med_document_vector");
        assertThat(ReflectionTestUtils.getField(store, "schemaName")).isEqualTo("public");
        assertThat(ReflectionTestUtils.getField(store, "dimensions")).isEqualTo(1536);
        assertThat(store.getDistanceType()).isEqualTo(PgVectorStore.PgDistanceType.COSINE_DISTANCE);
        assertThat(ReflectionTestUtils.getField(store, "createIndexMethod"))
                .isEqualTo(PgVectorStore.PgIndexType.HNSW);
        assertThat(ReflectionTestUtils.getField(store, "idType"))
                .as("document identifiers are caller-supplied strings, not UUIDs")
                .isEqualTo(PgVectorStore.PgIdType.TEXT);
    }

    @Test
    @DisplayName("an explicit batching strategy is handed to the store")
    void buildVectorStoreAcceptsBatchingStrategy() {
        BatchingStrategy batchingStrategy = Mockito.mock(BatchingStrategy.class);

        PgVectorStore store = VectorStoreConfig.buildVectorStore(
                jdbcTemplate(), Mockito.mock(EmbeddingModel.class), defaultProperties(), batchingStrategy);

        assertThat(ReflectionTestUtils.getField(store, "batchingStrategy")).isSameAs(batchingStrategy);
    }

    @Test
    @DisplayName("null arguments are rejected before any store is created")
    void buildVectorStoreRejectsNullArguments() {
        JdbcTemplate jdbc = jdbcTemplate();
        EmbeddingModel model = Mockito.mock(EmbeddingModel.class);
        MedPgVectorProperties properties = defaultProperties();

        assertThatThrownBy(() -> VectorStoreConfig.buildVectorStore(null, model, properties, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("jdbcTemplate");
        assertThatThrownBy(() -> VectorStoreConfig.buildVectorStore(jdbc, null, properties, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("embeddingModel");
        assertThatThrownBy(() -> VectorStoreConfig.buildVectorStore(jdbc, model, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("properties");
    }

    // ---------------------------------------------------------------- bean method

    @Test
    @DisplayName("the bean method builds the store from the available embedding model")
    void beanMethodBuildsStore() {
        VectorStoreConfig config = new VectorStoreConfig();
        MedPgVectorJdbc pgVectorJdbc = Mockito.mock(MedPgVectorJdbc.class);
        Mockito.when(pgVectorJdbc.jdbcTemplate()).thenReturn(jdbcTemplate());

        PgVectorStore store = config.medVectorStore(pgVectorJdbc,
                provider(Mockito.mock(EmbeddingModel.class)), defaultProperties(), provider(null));

        assertThat(ReflectionTestUtils.getField(store, "vectorTableName")).isEqualTo("med_document_vector");
    }

    @Test
    @DisplayName("a missing embedding model fails with an actionable message, not a NPE")
    void beanMethodRequiresEmbeddingModel() {
        VectorStoreConfig config = new VectorStoreConfig();
        MedPgVectorJdbc pgVectorJdbc = Mockito.mock(MedPgVectorJdbc.class);

        assertThatThrownBy(() -> config.medVectorStore(pgVectorJdbc,
                provider(null), defaultProperties(), provider(null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("EmbeddingModel");
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = Mockito.mock(ObjectProvider.class);
        Mockito.when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }
}
