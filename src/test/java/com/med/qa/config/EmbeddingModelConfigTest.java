package com.med.qa.config;

import com.med.qa.rag.MedEmbeddingProperties;
import com.openai.client.OpenAIClient;
import com.openai.core.ClientOptions;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link EmbeddingModelConfig}.
 *
 * <p>No embedding endpoint is contacted: {@code OpenAIClient} and {@code OpenAiEmbeddingModel} only
 * perform I/O when a request is issued, so the wiring can be asserted offline. What is verified is
 * that the official {@code spring.ai.openai.*} properties end up in the right places, that the
 * embedding-scoped overrides beat the connection-wide ones, and that every misconfiguration that
 * would corrupt the RAG index or leak an unusable model fails fast with a message naming the
 * offending property.</p>
 */
class EmbeddingModelConfigTest {

    private static final String BASE_URL = "https://med-gateway.internal";

    private static final String API_KEY = "sk-test-key";

    private EmbeddingModelConfig config;

    private OpenAiCommonProperties connection;

    private OpenAiEmbeddingProperties embedding;

    private MedEmbeddingProperties medProperties;

    /**
     * Emulates a bean provider that resolves to {@code value}, or falls back to the caller supplied
     * default when {@code value} is {@code null} (the "no such bean" case).
     */
    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfUnique(any(Supplier.class))).thenAnswer(invocation -> {
            Supplier<T> fallback = invocation.getArgument(0);
            return value != null ? value : fallback.get();
        });
        return provider;
    }

    /** Emulates the ordered stream Spring AI uses to collect the OkHttp customizers. */
    @SuppressWarnings("unchecked")
    private static ObjectProvider<OpenAiHttpClientBuilderCustomizer> customizerProvider(
            OpenAiHttpClientBuilderCustomizer... customizers) {
        ObjectProvider<OpenAiHttpClientBuilderCustomizer> provider = mock(ObjectProvider.class);
        when(provider.orderedStream()).thenReturn(Stream.of(customizers));
        return provider;
    }

    /** 官方 SDK 把端点、凭据与租户信息都收在 {@code ClientOptions} 里。 */
    private static ClientOptions clientOptions(OpenAIClient client) {
        return (ClientOptions) ReflectionTestUtils.getField(client, "clientOptions");
    }

    @BeforeEach
    void setUp() {
        config = new EmbeddingModelConfig();
        connection = new OpenAiCommonProperties();
        connection.setBaseUrl(BASE_URL);
        connection.setApiKey(API_KEY);
        embedding = new OpenAiEmbeddingProperties();
        medProperties = new MedEmbeddingProperties();
    }

    @Nested
    @DisplayName("base url resolution")
    class BaseUrlResolution {

        @Test
        @DisplayName("falls back to the connection-wide endpoint")
        void fallsBackToConnectionEndpoint() {
            assertThat(EmbeddingModelConfig.resolveBaseUrl(connection, embedding)).isEqualTo(BASE_URL);
        }

        @Test
        @DisplayName("the embedding-scoped endpoint wins")
        void embeddingScopedEndpointWins() {
            embedding.setBaseUrl("https://embeddings.internal");

            assertThat(EmbeddingModelConfig.resolveBaseUrl(connection, embedding))
                    .isEqualTo("https://embeddings.internal");
        }

        @Test
        @DisplayName("a missing endpoint fails naming the property")
        void missingEndpointFails() {
            connection.setBaseUrl("  ");

            assertThatIllegalStateException()
                    .isThrownBy(() -> EmbeddingModelConfig.resolveBaseUrl(connection, embedding))
                    .withMessageContaining("spring.ai.openai.base-url");
        }

        @Test
        @DisplayName("null arguments are rejected as programming errors")
        void nullArgumentsRejected() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> EmbeddingModelConfig.resolveBaseUrl(null, embedding));
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> EmbeddingModelConfig.resolveBaseUrl(connection, null));
        }
    }

    @Nested
    @DisplayName("api key resolution")
    class ApiKeyResolution {

        @Test
        @DisplayName("falls back to the connection-wide credential")
        void fallsBackToConnectionCredential() {
            assertThat(EmbeddingModelConfig.resolveApiKey(connection, embedding)).isEqualTo(API_KEY);
        }

        @Test
        @DisplayName("the embedding-scoped credential wins")
        void embeddingScopedCredentialWins() {
            embedding.setApiKey("sk-embedding-key");

            assertThat(EmbeddingModelConfig.resolveApiKey(connection, embedding)).isEqualTo("sk-embedding-key");
        }

        @Test
        @DisplayName("a missing credential fails naming the property, never a value")
        void missingCredentialFails() {
            connection.setApiKey("");

            assertThatIllegalStateException()
                    .isThrownBy(() -> EmbeddingModelConfig.resolveApiKey(connection, embedding))
                    .withMessageContaining("spring.ai.openai.api-key")
                    .withMessageContaining("OPENAI_API_KEY");
        }

        @Test
        @DisplayName("null arguments are rejected as programming errors")
        void nullArgumentsRejected() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> EmbeddingModelConfig.resolveApiKey(null, embedding));
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> EmbeddingModelConfig.resolveApiKey(connection, null));
        }
    }

    @Nested
    @DisplayName("common property resolution")
    class CommonPropertyResolution {

        @Test
        @DisplayName("no tenancy header is sent when none is configured")
        void noHeadersWhenUnconfigured() {
            assertThat(OpenAiAutoConfigurationUtil.resolveCommonProperties(connection, embedding)
                    .getCustomHeaders()).isEmpty();
        }

        @Test
        @DisplayName("organization and custom headers are taken from the most specific level")
        void headersUseMostSpecificLevel() {
            connection.setOrganizationId("org-connection");
            connection.setCustomHeaders(Map.of("X-Gateway", "connection"));
            embedding.setOrganizationId("org-embedding");
            embedding.setCustomHeaders(Map.of("X-Gateway", "embedding"));

            ResolvedConnectionProperties resolved =
                    OpenAiAutoConfigurationUtil.resolveCommonProperties(connection, embedding);

            assertThat(resolved.getOrganizationId()).isEqualTo("org-embedding");
            assertThat(resolved.getCustomHeaders()).containsEntry("X-Gateway", "embedding");

            // 只在连接级配置时回落到连接级。
            embedding.setOrganizationId(null);
            embedding.setCustomHeaders(Map.of());
            ResolvedConnectionProperties fallback =
                    OpenAiAutoConfigurationUtil.resolveCommonProperties(connection, embedding);

            assertThat(fallback.getOrganizationId()).isEqualTo("org-connection");
            assertThat(fallback.getCustomHeaders()).containsEntry("X-Gateway", "connection");
        }
    }

    @Nested
    @DisplayName("api client assembly")
    class ApiClientAssembly {

        @Test
        @DisplayName("carries endpoint, credential and tenancy onto the official client")
        void carriesSettingsOntoClient() {
            connection.setOrganizationId("org-hospital");
            connection.setCustomHeaders(Map.of("X-Gateway", "edge"));

            OpenAIClient client = EmbeddingModelConfig.buildOpenAiClient(connection, embedding,
                    ObservationRegistry.NOOP, null, List.of());

            ClientOptions options = clientOptions(client);
            assertThat(options.baseUrl()).isEqualTo(BASE_URL);
            assertThat(options.apiKey()).contains(API_KEY);
            assertThat(options.organization()).contains("org-hospital");
            assertThat(options.headers().values("X-Gateway")).contains("edge");
        }

        @Test
        @DisplayName("a missing credential aborts the assembly")
        void missingCredentialAbortsAssembly() {
            connection.setApiKey(null);

            assertThatIllegalStateException()
                    .isThrownBy(() -> EmbeddingModelConfig.buildOpenAiClient(connection, embedding,
                            ObservationRegistry.NOOP, null, List.of()))
                    .withMessageContaining("api-key");
        }

        @Test
        @DisplayName("null required collaborators are rejected, an absent customizer list is tolerated")
        void nullCollaboratorsRejected() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> EmbeddingModelConfig.buildOpenAiClient(connection, embedding,
                            null, null, List.of()));
            assertThat(EmbeddingModelConfig.buildOpenAiClient(connection, embedding,
                    ObservationRegistry.NOOP, null, null)).isNotNull();
        }
    }

    @Nested
    @DisplayName("embedding model assembly")
    class EmbeddingModelAssembly {

        private OpenAIClient client;

        @BeforeEach
        void createClient() {
            client = EmbeddingModelConfig.buildOpenAiClient(connection, embedding,
                    ObservationRegistry.NOOP, null, List.of());
            embedding.getOptions().setModel("text-embedding-3-small");
            embedding.getOptions().setDimensions(1536);
        }

        @Test
        @DisplayName("hands the official options, metadata mode and observation registry to the model")
        void handsOfficialSettingsToModel() {
            embedding.setMetadataMode(MetadataMode.NONE);

            OpenAiEmbeddingModel model = EmbeddingModelConfig.buildEmbeddingModel(client, embedding,
                    medProperties, ObservationRegistry.NOOP);

            assertThat(ReflectionTestUtils.getField(model, "openAiClient")).isSameAs(client);
            assertThat(ReflectionTestUtils.getField(model, "observationRegistry"))
                    .isSameAs(ObservationRegistry.NOOP);
            assertThat(ReflectionTestUtils.getField(model, "metadataMode")).isEqualTo(MetadataMode.NONE);
            OpenAiEmbeddingOptions options =
                    (OpenAiEmbeddingOptions) ReflectionTestUtils.getField(model, "options");
            assertThat(options.getModel()).isEqualTo("text-embedding-3-small");
            assertThat(options.getDimensions()).isEqualTo(1536);
        }

        @Test
        @DisplayName("a missing metadata mode falls back to embedding the document text alone (D45)")
        void defaultsToMetadataFreeMode() {
            // Spring AI's own default for this property is EMBED, which DefaultContentFormatter reads
            // as "every metadata key minus the excluded ones" - for this project that means the
            // tenant_id / dept_id / patient_id isolation tags are spliced into the embedded text.
            // A cleared or absent property must therefore fall back to NONE, not inherit it (D45).
            embedding.setMetadataMode(null);

            OpenAiEmbeddingModel model = EmbeddingModelConfig.buildEmbeddingModel(client, embedding,
                    medProperties, ObservationRegistry.NOOP);

            assertThat(ReflectionTestUtils.getField(model, "metadataMode"))
                    .isEqualTo(MetadataMode.NONE)
                    .isEqualTo(EmbeddingModelConfig.SAFE_METADATA_MODE);
        }

        @Test
        @DisplayName("a blank model name aborts the assembly")
        void blankModelNameAborts() {
            embedding.getOptions().setModel(" ");

            assertThatIllegalStateException()
                    .isThrownBy(() -> EmbeddingModelConfig.buildEmbeddingModel(client, embedding,
                            medProperties, ObservationRegistry.NOOP))
                    .withMessageContaining("options.model");
        }

        @Test
        @DisplayName("top-level fields still build the options when the nested options object is absent")
        void topLevelFieldsBuildOptionsWithoutNestedOptions() {
            // 2.0 起 options 不再是唯一来源：嵌套对象为空时，顶层 model / dimensions 直接构成选项。
            embedding.setOptions(null);
            embedding.setModel("text-embedding-3-large");
            embedding.setDimensions(3072);

            assertThatIllegalStateException()
                    .isThrownBy(() -> EmbeddingModelConfig.buildEmbeddingModel(client, embedding,
                            medProperties, ObservationRegistry.NOOP))
                    .withMessageContaining("expected-dimensions");
        }

        @Test
        @DisplayName("null collaborators are rejected as programming errors")
        void nullCollaboratorsRejected() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> EmbeddingModelConfig.buildEmbeddingModel(null, embedding,
                            medProperties, ObservationRegistry.NOOP));
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> EmbeddingModelConfig.buildEmbeddingModel(client, embedding,
                            medProperties, null));
        }
    }

    @Nested
    @DisplayName("index width agreement")
    class IndexWidthAgreement {

        @Test
        @DisplayName("agreeing widths pass")
        void agreeingWidthsPass() {
            OpenAiEmbeddingOptions options = OpenAiEmbeddingOptions.builder().dimensions(1536).build();

            EmbeddingModelConfig.verifyDimensions(medProperties, options);
        }

        @Test
        @DisplayName("an unset width leaves the model in charge")
        void unsetWidthIsAccepted() {
            OpenAiEmbeddingOptions options = OpenAiEmbeddingOptions.builder().build();

            EmbeddingModelConfig.verifyDimensions(medProperties, options);
        }

        @Test
        @DisplayName("a model producing vectors the index cannot store is refused")
        void conflictingWidthIsRefused() {
            OpenAiEmbeddingOptions options = OpenAiEmbeddingOptions.builder().dimensions(3072).build();

            assertThatIllegalStateException()
                    .isThrownBy(() -> EmbeddingModelConfig.verifyDimensions(medProperties, options))
                    .withMessageContaining(MedEmbeddingProperties.OPENAI_DIMENSIONS_PROPERTY)
                    .withMessageContaining("1536");
        }

        @Test
        @DisplayName("null arguments are rejected as programming errors")
        void nullArgumentsRejected() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> EmbeddingModelConfig.verifyDimensions(
                            null, OpenAiEmbeddingOptions.builder().build()));
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> EmbeddingModelConfig.verifyDimensions(medProperties, null));
        }
    }

    @Nested
    @DisplayName("batching strategy")
    class Batching {

        @Test
        @DisplayName("groups short documents into a single embedding request")
        void groupsShortDocuments() {
            TokenCountBatchingStrategy strategy = EmbeddingModelConfig.buildBatchingStrategy(medProperties);

            List<List<Document>> batches = strategy.batch(List.of(
                    new Document("patient reports intermittent chest pain"),
                    new Document("no known drug allergies")));

            assertThat(batches).hasSize(1);
            assertThat(batches.get(0)).hasSize(2);
        }

        @Test
        @DisplayName("a document larger than the whole budget is refused instead of truncated")
        void oversizedDocumentIsRefused() {
            medProperties.setMaxInputTokenCount(1);
            TokenCountBatchingStrategy strategy = EmbeddingModelConfig.buildBatchingStrategy(medProperties);
            List<Document> documents = List.of(new Document("a long medical discharge summary"));

            assertThatIllegalArgumentException().isThrownBy(() -> strategy.batch(documents));
        }

        @Test
        @DisplayName("null properties are rejected as programming errors")
        void nullPropertiesRejected() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> EmbeddingModelConfig.buildBatchingStrategy(null));
        }
    }

    @Nested
    @DisplayName("bean methods")
    class BeanMethods {

        @Test
        @DisplayName("the api bean reuses the official collaborators and applies every customizer")
        void apiBeanReusesOfficialCollaborators() {
            AtomicBoolean customized = new AtomicBoolean();

            OpenAIClient client = config.medEmbeddingApi(connection, embedding,
                    provider(ObservationRegistry.NOOP), provider(null),
                    customizerProvider(builder -> customized.set(true)));

            assertThat(clientOptions(client).baseUrl()).isEqualTo(BASE_URL);
            assertThat(customized).isTrue();
        }

        @Test
        @DisplayName("the api bean falls back to the official defaults when no bean is published")
        void apiBeanFallsBackToDefaults() {
            OpenAIClient client = config.medEmbeddingApi(connection, embedding,
                    provider(null), provider(null), customizerProvider());

            assertThat(clientOptions(client).baseUrl()).isEqualTo(BASE_URL);
            assertThat(clientOptions(client).apiKey()).contains(API_KEY);
        }

        @Test
        @DisplayName("the model bean is an OpenAI embedding model wired with the observation registry")
        void modelBeanIsWired() {
            OpenAIClient client = EmbeddingModelConfig.buildOpenAiClient(connection, embedding,
                    ObservationRegistry.NOOP, null, List.of());

            EmbeddingModel model = config.medEmbeddingModel(client, embedding, medProperties,
                    provider(ObservationRegistry.NOOP));

            assertThat(model).isInstanceOf(OpenAiEmbeddingModel.class);
            assertThat(ReflectionTestUtils.getField(model, "observationRegistry"))
                    .isSameAs(ObservationRegistry.NOOP);
        }

        @Test
        @DisplayName("the model bean refuses a width the index cannot store")
        void modelBeanRefusesWidthMismatch() {
            OpenAIClient client = EmbeddingModelConfig.buildOpenAiClient(connection, embedding,
                    ObservationRegistry.NOOP, null, List.of());
            embedding.getOptions().setDimensions(768);

            assertThatIllegalStateException()
                    .isThrownBy(() -> config.medEmbeddingModel(client, embedding, medProperties,
                            provider(null)))
                    .withMessageContaining("expected-dimensions");
        }

        @Test
        @DisplayName("the batching strategy bean is the official token count strategy")
        void batchingStrategyBeanIsOfficial() {
            BatchingStrategy strategy = config.medEmbeddingBatchingStrategy(medProperties);

            assertThat(strategy).isInstanceOf(TokenCountBatchingStrategy.class);
        }

        @Test
        @DisplayName("bean names are stable so other configurations can reference them")
        void beanNamesAreStable() {
            assertThat(EmbeddingModelConfig.EMBEDDING_API).isEqualTo("medEmbeddingApi");
            assertThat(EmbeddingModelConfig.EMBEDDING_MODEL).isEqualTo("medEmbeddingModel");
            assertThat(EmbeddingModelConfig.BATCHING_STRATEGY).isEqualTo("medEmbeddingBatchingStrategy");
        }
    }
}
