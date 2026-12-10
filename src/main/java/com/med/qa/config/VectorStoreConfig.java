package com.med.qa.config;

import com.med.qa.rag.MedDocumentIngestionProperties;
import com.med.qa.rag.MedPgVectorJdbc;
import com.med.qa.rag.MedPgVectorProperties;
import com.med.qa.rag.MedRagAdvisorProperties;
import com.med.qa.rag.MedRetrievalProperties;
import org.springframework.ai.embedding.BatchingStrategy;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.lang.Nullable;

/**
 * 医疗 RAG 层使用的 Spring AI {@code PgVectorStore}（PostgreSQL + pgvector）接线。
 *
 * <h2>这个类做什么、不做什么</h2>
 * <p>它只负责实例化官方组件：schema、表名、向量维度、距离度量、索引类型与建表开关都来自
 * {@code med.rag.pgvector.*}。相似度计算、Top-K 选择、过滤条件翻译与索引维护全部由
 * {@code PgVectorStore} 负责；本项目不实现任何向量数学。</p>
 *
 * <h2>为什么不注册 DataSource Bean</h2>
 * <p>应用唯一的 {@code DataSource} 是 ShardingSphere 背后的 MySQL。把 PostgreSQL 连接池注册成
 * 第二个 {@code DataSource} Bean 会让 Spring Boot 的数据源自动配置整体退让，MySQL 链路随之失效。
 * 因此 {@link MedPgVectorJdbc} 自己持有 Hikari 连接池，只对外提供 {@link JdbcTemplate}，
 * 向量存储正是用它构建的。</p>
 *
 * <h2>为什么排除 starter 的自动配置</h2>
 * <p>{@code PgVectorStoreAutoConfiguration} 以 {@code JdbcTemplate} 为条件，而这里唯一的
 * {@code JdbcTemplate} 是 ShardingSphere 的 MySQL 实现，并且它把向量存储声明成急切实例。
 * 放任它生效，上下文刷新期间就会在 MySQL 里建 pgvector 表。因此该自动配置在
 * {@code application.yml} 中被排除，向量存储改为这里的 {@link Lazy} Bean，
 * 只在第一次检索时触碰 PostgreSQL。</p>
 */
@Configuration
@EnableConfigurationProperties({
        MedPgVectorProperties.class,
        MedDocumentIngestionProperties.class,
        MedRetrievalProperties.class,
        MedRagAdvisorProperties.class
})
public class VectorStoreConfig {

    /** 医疗文档向量存储的 Bean 名。 */
    public static final String VECTOR_STORE = "medVectorStore";

    /** 医疗向量表的距离度量：余弦相似度。 */
    public static final PgVectorStore.PgDistanceType DISTANCE_TYPE =
            PgVectorStore.PgDistanceType.COSINE_DISTANCE;

    /** 医疗向量表的索引类型：HNSW 图索引。 */
    public static final PgVectorStore.PgIndexType INDEX_TYPE = PgVectorStore.PgIndexType.HNSW;

    /**
     * 向量表的主键类型。
     *
     * <p>用 {@code TEXT} 而不是上游默认的 {@code UUID}：医疗文档标识是调用方给的字符串
     * （{@code guideline-2024}、某条出院小结的 id），按 UUID 解析会让每次写入都失败。</p>
     */
    public static final PgVectorStore.PgIdType ID_TYPE = PgVectorStore.PgIdType.TEXT;

    /**
     * 创建医疗文档向量存储。
     *
     * <p>声明为 {@link Lazy} 有两个原因：{@code PgVectorStore#afterPropertiesSet()} 会连 PostgreSQL，
     * 而它依赖的 {@link EmbeddingModel} 由后续迭代提供。在此之前这个 Bean 根本不会被实例化，
     * 上下文因此仍可启动。</p>
     *
     * @param pgVectorJdbc           懒连接的 PostgreSQL JDBC 提供器，不能为 {@code null}
     * @param embeddingModelProvider embedding 模型提供器；延迟解析，使缺失模型在第一次检索时
     *                               给出清晰报错，而不是在启动期拖垮上下文
     * @param properties             {@code med.rag.pgvector.*} 配置，不能为 {@code null}
     * @param batchingStrategyProvider 可选的 embedding 批处理策略；缺省时向量存储用自己的默认值
     * @return 配置好的向量存储，永不 {@code null}
     * @throws IllegalStateException 上下文中没有可用的 {@link EmbeddingModel} Bean
     */
    @Bean(name = VECTOR_STORE)
    @Lazy
    public PgVectorStore medVectorStore(MedPgVectorJdbc pgVectorJdbc,
                                        ObjectProvider<EmbeddingModel> embeddingModelProvider,
                                        MedPgVectorProperties properties,
                                        ObjectProvider<BatchingStrategy> batchingStrategyProvider) {
        EmbeddingModel embeddingModel = embeddingModelProvider.getIfAvailable();
        if (embeddingModel == null) {
            throw new IllegalStateException(
                    "No EmbeddingModel bean is available; the medical vector store cannot embed "
                            + "documents. Configure an embedding model before using RAG retrieval.");
        }
        return buildVectorStore(pgVectorJdbc.jdbcTemplate(), embeddingModel, properties,
                batchingStrategyProvider.getIfAvailable());
    }

    /**
     * 按外部化配置构建官方 {@code PgVectorStore}。
     *
     * <p>暴露成静态方法，单元测试不需要 PostgreSQL 实例就能断言接线：向量存储只在
     * {@code afterPropertiesSet()} 运行时才连库。</p>
     *
     * @param jdbcTemplate     指向专用 pgvector 连接池的 JDBC 模板，不能为 {@code null}
     * @param embeddingModel   用于文档向量化的 embedding 模型，不能为 {@code null}
     * @param properties       向量存储配置，不能为 {@code null}
     * @param batchingStrategy 可选的 embedding 批处理策略，可以为 {@code null}
     * @return 配置好的向量存储，永不 {@code null}
     * @throws IllegalArgumentException 任一必需参数为 {@code null}
     */
    public static PgVectorStore buildVectorStore(JdbcTemplate jdbcTemplate,
                                                 EmbeddingModel embeddingModel,
                                                 MedPgVectorProperties properties,
                                                 @Nullable BatchingStrategy batchingStrategy) {
        if (jdbcTemplate == null) {
            throw new IllegalArgumentException("jdbcTemplate must not be null");
        }
        if (embeddingModel == null) {
            throw new IllegalArgumentException("embeddingModel must not be null");
        }
        if (properties == null) {
            throw new IllegalArgumentException("properties must not be null");
        }
        PgVectorStore.PgVectorStoreBuilder builder = PgVectorStore.builder(jdbcTemplate, embeddingModel)
                .idType(ID_TYPE)
                .schemaName(properties.getSchemaName())
                .vectorTableName(properties.getTableName())
                .dimensions(properties.getDimension())
                .distanceType(DISTANCE_TYPE)
                .indexType(INDEX_TYPE)
                .initializeSchema(properties.isInitializeSchema());
        if (batchingStrategy != null) {
            builder.batchingStrategy(batchingStrategy);
        }
        return builder.build();
    }
}
