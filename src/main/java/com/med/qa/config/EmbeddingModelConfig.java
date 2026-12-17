package com.med.qa.config;

import com.med.qa.rag.MedEmbeddingProperties;
import com.openai.client.OpenAIClient;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.BatchingStrategy;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.TokenCountBatchingStrategy;
import org.springframework.ai.model.openai.autoconfigure.OpenAiAutoConfigurationUtil;
import org.springframework.ai.model.openai.autoconfigure.OpenAiAutoConfigurationUtil.ResolvedConnectionProperties;
import org.springframework.ai.model.openai.autoconfigure.OpenAiCommonProperties;
import org.springframework.ai.model.openai.autoconfigure.OpenAiEmbeddingProperties;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.ai.openai.http.okhttp.OpenAiHttpClientBuilderCustomizer;
import org.springframework.ai.openai.setup.OpenAiSetup;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 装配 RAG 层使用的 OpenAI 兼容 {@link EmbeddingModel}（病历与查询文本 → 向量）。
 *
 * <h2>全部来自官方组件与官方配置</h2>
 * <ul>
 *   <li>模型用 Spring AI 的 {@link OpenAiEmbeddingModel}：本类不写 HTTP 报文、分词或向量运算；</li>
 *   <li>HTTP 客户端用官方 {@link OpenAIClient}，由 Spring AI 的 {@link OpenAiSetup} 依据
 *       {@code spring.ai.openai.*} 装配（{@link OpenAiCommonProperties} /
 *       {@link OpenAiEmbeddingProperties}，embedding 级配置优先于连接级，与上游约定一致）；</li>
 *   <li>超时、代理来自同一份解析后的配置（{@code spring.ai.openai.timeout} 等）；</li>
 *   <li>批量请求用 Spring AI 的 {@link TokenCountBatchingStrategy}，参数由
 *       {@link MedEmbeddingProperties} 调整。</li>
 * </ul>
 *
 * <p>端点只是 base URL，所以医院常见的「内网 OpenAI 兼容网关」是纯配置切换。</p>
 *
 * <h2>为什么关掉模型自动配置</h2>
 * <p>{@code OpenAiEmbeddingAutoConfiguration} 会急切构建模型，没有 API key 时直接抛错，
 * 导致整个上下文（以及离线测试）无法启动。{@code application.yml} 用官方的
 * {@code spring.ai.model.*: none} 关掉自动配置，下面的 bean 声明为 {@link Lazy}：
 * 缺 key 时只在第一次真正做 embedding 调用时报精确的 {@link IllegalStateException}，
 * 而不是启动即崩。</p>
 */
@Configuration
@EnableConfigurationProperties({
        OpenAiCommonProperties.class,
        OpenAiEmbeddingProperties.class,
        MedEmbeddingProperties.class
})
public class EmbeddingModelConfig {

    /** embedding 使用的 OpenAI 兼容 HTTP 客户端 bean 名 */
    public static final String EMBEDDING_API = "medEmbeddingApi";

    /** 向量库消费的 embedding 模型 bean 名 */
    public static final String EMBEDDING_MODEL = "medEmbeddingModel";

    /** 按 token 计数的分批策略 bean 名 */
    public static final String BATCHING_STRATEGY = "medEmbeddingBatchingStrategy";

    /**
     * {@code spring.ai.openai.embedding.metadata-mode} 未配置时的安全默认值。
     *
     * <p>固定用 {@link MetadataMode#NONE}：{@code OpenAiEmbeddingModel.embed(Document)}
     * 会按该模式格式化文档，{@code DefaultContentFormatter} 对 {@code EMBED} 的语义是
     * 「除 excludedEmbedMetadataKeys 外的全部元数据」。若沿用 {@code EMBED}，
     * {@code tenant_id} / {@code dept_id} / {@code patient_id} 这些隔离标签会被拼进
     * 参与相似度计算的文本、并写进向量，既污染相似度又泄露隔离信息。
     * 因此部署时清空或漏配该属性必须落到安全值，不能继承框架默认。
     * {@code EmbeddingMetadataContractTest} 把生效值钉在这个常量上。</p>
     */
    public static final MetadataMode SAFE_METADATA_MODE = MetadataMode.NONE;

    /**
     * 创建 embedding 模型使用的 OpenAI 兼容 HTTP 客户端。
     *
     * @param connectionProperties        连接级 {@code spring.ai.openai.*} 配置，非空
     * @param embeddingProperties         embedding 级 {@code spring.ai.openai.embedding.*} 配置，非空
     * @param observationRegistryProvider 客户端观测用的 Micrometer 注册表提供者
     * @param meterRegistryProvider       连接池指标用的注册表提供者（仅配置开启时使用）
     * @param httpClientCustomizers       Spring AI 发布的 OkHttp 定制器
     * @return 配置好的客户端，非空
     * @throws IllegalStateException 没有配置 base URL 或 API key
     */
    @Bean(name = EMBEDDING_API)
    @Lazy
    public OpenAIClient medEmbeddingApi(OpenAiCommonProperties connectionProperties,
                                        OpenAiEmbeddingProperties embeddingProperties,
                                        ObjectProvider<ObservationRegistry> observationRegistryProvider,
                                        ObjectProvider<MeterRegistry> meterRegistryProvider,
                                        ObjectProvider<OpenAiHttpClientBuilderCustomizer> httpClientCustomizers) {
        return buildOpenAiClient(connectionProperties, embeddingProperties,
                observationRegistryProvider.getIfUnique(() -> ObservationRegistry.NOOP),
                meterRegistryProvider.getIfAvailable(),
                httpClientCustomizers.orderedStream().toList());
    }

    /**
     * 创建向量库使用的 embedding 模型。
     *
     * <p>声明为 {@link Lazy}：真正用到 RAG 之前不需要任何凭据。</p>
     *
     * @param openAiClient                API 客户端，非空
     * @param embeddingProperties         embedding 选项（model、dimensions 等），非空
     * @param medProperties               项目侧的 embedding 调优配置，非空
     * @param observationRegistryProvider 模型指标用的 Micrometer 注册表提供者
     * @return 配置好的 embedding 模型，非空
     * @throws IllegalStateException 端点、凭据、模型名或向量维度与已建索引不一致
     */
    @Bean(name = EMBEDDING_MODEL)
    @Lazy
    public EmbeddingModel medEmbeddingModel(OpenAIClient openAiClient,
                                            OpenAiEmbeddingProperties embeddingProperties,
                                            MedEmbeddingProperties medProperties,
                                            ObjectProvider<ObservationRegistry> observationRegistryProvider) {
        return buildEmbeddingModel(openAiClient, embeddingProperties, medProperties,
                observationRegistryProvider.getIfUnique(() -> ObservationRegistry.NOOP));
    }

    /**
     * 创建分批策略：大批量入库时按 token 上限切成多次 embedding 请求。
     *
     * @param properties 分批参数，非空
     * @return 官方的按 token 计数策略，非空
     * @throws IllegalArgumentException 参数为空
     */
    @Bean(name = BATCHING_STRATEGY)
    @Lazy
    public BatchingStrategy medEmbeddingBatchingStrategy(MedEmbeddingProperties properties) {
        return buildBatchingStrategy(properties);
    }

    /**
     * 用官方配置构建 OpenAI 兼容客户端。
     *
     * <p>做成静态方法便于不起服务就断言配置映射：发请求之前客户端不做任何 I/O。</p>
     *
     * @param connectionProperties 连接级配置，非空
     * @param embeddingProperties  embedding 级配置，非空
     * @param observationRegistry  观测注册表，非空
     * @param meterRegistry        连接池指标注册表，可为 null
     * @param httpClientCustomizers OkHttp 定制器，可为 null（按空处理）
     * @return 配置好的客户端，非空
     * @throws IllegalArgumentException 必填参数为空
     * @throws IllegalStateException    没有配置 base URL 或 API key
     */
    public static OpenAIClient buildOpenAiClient(OpenAiCommonProperties connectionProperties,
                                                 OpenAiEmbeddingProperties embeddingProperties,
                                                 ObservationRegistry observationRegistry,
                                                 MeterRegistry meterRegistry,
                                                 List<OpenAiHttpClientBuilderCustomizer> httpClientCustomizers) {
        requireNonNull(connectionProperties, "connectionProperties");
        requireNonNull(embeddingProperties, "embeddingProperties");
        requireNonNull(observationRegistry, "observationRegistry");

        // 1. 与自动配置同一条解析：模型级配置优先于连接级
        ResolvedConnectionProperties resolved =
                OpenAiAutoConfigurationUtil.resolveCommonProperties(connectionProperties, embeddingProperties);
        // 2. 先做精确的缺项检查，再交给官方装配（否则错误信息来自 SDK 内部，难以定位）
        resolved.setBaseUrl(resolveBaseUrl(connectionProperties, embeddingProperties));
        resolved.setApiKey(resolveApiKey(connectionProperties, embeddingProperties));
        // 3. 官方 setup 统一处理端点、凭据、超时、代理、自定义头与观测
        return OpenAiSetup.setupSyncClient(
                resolved.getBaseUrl(), resolved.getApiKey(), resolved.getCredential(),
                resolved.getMicrosoftDeploymentName(), resolved.getMicrosoftFoundryServiceVersion(),
                resolved.getOrganizationId(), resolved.isMicrosoftFoundry(), resolved.isGitHubModels(),
                resolved.getModel(), resolved.getTimeout(), resolved.getMaxRetries(), resolved.getProxy(),
                resolved.getCustomHeaders(), observationRegistry, meterRegistry,
                httpClientCustomizers == null ? List.of() : httpClientCustomizers);
    }

    /**
     * 构建 embedding 模型并按向量索引的维度拓扑做校验。
     *
     * <p>metadata 模式取官方配置值，缺省落到 {@link #SAFE_METADATA_MODE}，
     * 保证不会悄悄继承 {@code EMBED} 而把隔离标签写进向量。</p>
     *
     * @param openAiClient        API 客户端，非空
     * @param embeddingProperties embedding 选项，非空
     * @param medProperties       项目侧调优配置，非空
     * @param observationRegistry 观测注册表，非空
     * @return 配置好的模型，非空
     * @throws IllegalArgumentException 参数为空
     * @throws IllegalStateException    模型名为空，或请求维度与已建索引宽度不一致
     */
    public static OpenAiEmbeddingModel buildEmbeddingModel(OpenAIClient openAiClient,
                                                           OpenAiEmbeddingProperties embeddingProperties,
                                                           MedEmbeddingProperties medProperties,
                                                           ObservationRegistry observationRegistry) {
        requireNonNull(openAiClient, "openAiClient");
        requireNonNull(embeddingProperties, "embeddingProperties");
        requireNonNull(medProperties, "medProperties");
        requireNonNull(observationRegistry, "observationRegistry");

        OpenAiEmbeddingOptions options = embeddingProperties.toOptions();
        if (options == null) {
            throw new IllegalStateException(
                    OpenAiEmbeddingProperties.CONFIG_PREFIX + ".options must be configured");
        }
        if (!StringUtils.hasText(options.getModel())) {
            throw new IllegalStateException(
                    OpenAiEmbeddingProperties.CONFIG_PREFIX + ".options.model must not be blank");
        }
        verifyDimensions(medProperties, options);

        MetadataMode metadataMode = embeddingProperties.getMetadataMode() != null
                ? embeddingProperties.getMetadataMode()
                : SAFE_METADATA_MODE;
        return OpenAiEmbeddingModel.builder()
                .openAiClient(openAiClient)
                .metadataMode(metadataMode)
                .options(options)
                .observationRegistry(observationRegistry)
                .build();
    }

    /**
     * 维度对不上就尽早失败：RediSearch 索引宽度建库时固定，换模型后才发现只会变成入库被拒。
     *
     * @param medProperties 持有索引宽度的项目侧配置，非空
     * @param options       官方 embedding 选项，非空
     * @throws IllegalArgumentException 参数为空
     * @throws IllegalStateException    两边都配了宽度且不一致
     */
    public static void verifyDimensions(MedEmbeddingProperties medProperties, OpenAiEmbeddingOptions options) {
        requireNonNull(medProperties, "medProperties");
        requireNonNull(options, "options");

        Integer requested = options.getDimensions();
        if (requested != null && requested != medProperties.getExpectedDimensions()) {
            throw new IllegalStateException(
                    MedEmbeddingProperties.OPENAI_DIMENSIONS_PROPERTY + " is " + requested
                            + " but the vector index is built for "
                            + medProperties.getExpectedDimensions() + " dimensions ("
                            + MedEmbeddingProperties.PREFIX + ".expected-dimensions); "
                            + "align both values or rebuild the index");
        }
    }

    /**
     * 构建按 token 计数的分批策略。
     *
     * @param properties 分批参数，非空
     * @return 官方策略，非空
     * @throws IllegalArgumentException 参数为空
     */
    public static TokenCountBatchingStrategy buildBatchingStrategy(MedEmbeddingProperties properties) {
        requireNonNull(properties, "properties");
        return new TokenCountBatchingStrategy(properties.getEncodingType(),
                properties.getMaxInputTokenCount(), properties.getReservePercentage());
    }

    /**
     * 解析端点：embedding 级配置优先于连接级。
     *
     * @param connectionProperties 连接级配置，非空
     * @param embeddingProperties  embedding 级配置，非空
     * @return 实际调用的 base URL，非空
     * @throws IllegalArgumentException 参数为空
     * @throws IllegalStateException    两级都没配 base URL
     */
    public static String resolveBaseUrl(OpenAiCommonProperties connectionProperties,
                                        OpenAiEmbeddingProperties embeddingProperties) {
        requireNonNull(connectionProperties, "connectionProperties");
        requireNonNull(embeddingProperties, "embeddingProperties");

        String baseUrl = StringUtils.hasText(embeddingProperties.getBaseUrl())
                ? embeddingProperties.getBaseUrl()
                : connectionProperties.getBaseUrl();
        if (!StringUtils.hasText(baseUrl)) {
            throw new IllegalStateException(
                    "No embedding endpoint configured: set " + OpenAiCommonProperties.CONFIG_PREFIX
                            + ".base-url (or " + OpenAiEmbeddingProperties.CONFIG_PREFIX + ".base-url)");
        }
        return baseUrl;
    }

    /**
     * 解析凭据：embedding 级配置优先于连接级。
     *
     * @param connectionProperties 连接级配置，非空
     * @param embeddingProperties  embedding 级配置，非空
     * @return 实际发送的 API key，非空
     * @throws IllegalArgumentException 参数为空
     * @throws IllegalStateException    两级都没配 key；提示里只说该配哪个属性，不回显值
     */
    public static String resolveApiKey(OpenAiCommonProperties connectionProperties,
                                       OpenAiEmbeddingProperties embeddingProperties) {
        requireNonNull(connectionProperties, "connectionProperties");
        requireNonNull(embeddingProperties, "embeddingProperties");

        String apiKey = StringUtils.hasText(embeddingProperties.getApiKey())
                ? embeddingProperties.getApiKey()
                : connectionProperties.getApiKey();
        if (!StringUtils.hasText(apiKey)) {
            throw new IllegalStateException(
                    "No embedding API key configured: set " + OpenAiCommonProperties.CONFIG_PREFIX
                            + ".api-key (or " + OpenAiEmbeddingProperties.CONFIG_PREFIX + ".api-key), "
                            + "typically through the OPENAI_API_KEY environment variable");
        }
        return apiKey;
    }

    private static void requireNonNull(Object value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
    }
}
