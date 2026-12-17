package com.med.qa.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link MedChatModelMetrics} 的行为测试。
 *
 * <p>用 {@link SimpleMeterRegistry} 而不是 mock：这里要断言的正是注册表里真实出现的指标名、标签与
 * 计数，mock 只能证明「调用了某方法」，证明不了导出的序列长什么样。覆盖三条终止路径
 * （完成 / 出错 / 取消）、usage 的完整 / 部分 / 缺失三种形态，以及同一流多次订阅的独立性。</p>
 */
class MedChatModelMetricsTest {

    private SimpleMeterRegistry registry;

    private MedChatModelMetrics metrics;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        metrics = new MedChatModelMetrics(registry);
    }

    private static ChatResponse chunk(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    private static ChatResponse chunkWithUsage(String text, Integer prompt, Integer completion) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))),
                ChatResponseMetadata.builder()
                        .usage(new DefaultUsage(prompt, completion))
                        .build());
    }

    /** 只带 usage、没有生成结果的尾块，流式响应里常见。 */
    private static ChatResponse usageOnly(Usage usage) {
        return new ChatResponse(List.of(),
                ChatResponseMetadata.builder().usage(usage).build());
    }

    /** 一份任一项可以为 null 的 usage，模拟模型端只报告了部分数值。 */
    private static Usage usage(Integer prompt, Integer completion) {
        return new Usage() {
            @Override
            public Integer getPromptTokens() {
                return prompt;
            }

            @Override
            public Integer getCompletionTokens() {
                return completion;
            }

            @Override
            public Object getNativeUsage() {
                return Map.of();
            }
        };
    }

    private Timer timer(String outcome) {
        Timer timer = registry.find(MedChatModelMetrics.LATENCY_TIMER)
                .tag(MedChatModelMetrics.MODE_TAG, MedChatModelMetrics.MODE_STREAM)
                .tag(MedChatModelMetrics.OUTCOME_TAG, outcome)
                .timer();
        assertThat(timer).as("timer outcome=%s 必须已注册", outcome).isNotNull();
        return timer;
    }

    private double tokens(String type) {
        Counter counter = registry.find(MedChatModelMetrics.TOKENS_COUNTER)
                .tag(MedChatModelMetrics.MODE_TAG, MedChatModelMetrics.MODE_STREAM)
                .tag(MedChatModelMetrics.TOKEN_TYPE_TAG, type)
                .counter();
        return counter == null ? 0d : counter.count();
    }

    private double missingUsage() {
        Counter counter = registry.find(MedChatModelMetrics.USAGE_MISSING_COUNTER)
                .tag(MedChatModelMetrics.MODE_TAG, MedChatModelMetrics.MODE_STREAM)
                .counter();
        return counter == null ? 0d : counter.count();
    }

    // ------------------------------------------------------------------ 构造与入参

    @Test
    @DisplayName("构造时拒绝空的 MeterRegistry")
    void constructorRejectsNullRegistry() {
        assertThatThrownBy(() -> new MedChatModelMetrics(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("meterRegistry");
    }

    @Test
    @DisplayName("包装时拒绝空的响应流")
    void recordStreamRejectsNullFlux() {
        assertThatThrownBy(() -> metrics.recordStream(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("responses");
    }

    // ------------------------------------------------------------------ 正常完成

    @Test
    @DisplayName("正常完成：原样转发每个块，延迟记 success，token 按 prompt/completion/total 累加")
    void successfulStreamRecordsLatencyAndTokens() {
        List<ChatResponse> received = metrics.recordStream(
                        Flux.just(chunk("你"), chunkWithUsage("好", 12, 4)))
                .collectList().block();

        assertThat(received).hasSize(2);
        assertThat(timer(MedChatModelMetrics.OUTCOME_SUCCESS).count()).isEqualTo(1);
        assertThat(tokens(MedChatModelMetrics.TOKEN_PROMPT)).isEqualTo(12d);
        assertThat(tokens(MedChatModelMetrics.TOKEN_COMPLETION)).isEqualTo(4d);
        assertThat(tokens(MedChatModelMetrics.TOKEN_TOTAL)).isEqualTo(16d);
        assertThat(missingUsage()).isZero();
    }

    @Test
    @DisplayName("标签只有有限的枚举维度，不含问题文本或会话标识")
    void tagsStayBounded() {
        metrics.recordStream(Flux.just(chunkWithUsage("秘密的问题", 1, 2))).blockLast();

        assertThat(timer(MedChatModelMetrics.OUTCOME_SUCCESS).getId().getTags())
                .extracting(Tag::getKey)
                .containsExactlyInAnyOrder(MedChatModelMetrics.MODE_TAG,
                        MedChatModelMetrics.OUTCOME_TAG);
        assertThat(registry.find(MedChatModelMetrics.TOKENS_COUNTER).counter()
                .getId().getTags())
                .extracting(Tag::getKey)
                .containsExactlyInAnyOrder(MedChatModelMetrics.MODE_TAG,
                        MedChatModelMetrics.TOKEN_TYPE_TAG);
        assertThat(registry.getMeters())
                .allSatisfy(meter -> assertThat(meter.getId().getTags().toString())
                        .doesNotContain("秘密的问题"));
    }

    @Test
    @DisplayName("多个块都带 usage 时以最后一个为准，只记一次")
    void lastUsageWins() {
        metrics.recordStream(Flux.just(
                chunkWithUsage("a", 10, 5),
                chunkWithUsage("b", 3, 2))).blockLast();

        assertThat(tokens(MedChatModelMetrics.TOKEN_PROMPT)).isEqualTo(3d);
        assertThat(tokens(MedChatModelMetrics.TOKEN_COMPLETION)).isEqualTo(2d);
        assertThat(tokens(MedChatModelMetrics.TOKEN_TOTAL)).isEqualTo(5d);
    }

    @Test
    @DisplayName("usage 只在尾块给出时照样记录")
    void usageOnlyTrailingChunkIsRecorded() {
        metrics.recordStream(Flux.just(chunk("a"), usageOnly(new DefaultUsage(8, 6)))).blockLast();

        assertThat(tokens(MedChatModelMetrics.TOKEN_PROMPT)).isEqualTo(8d);
        assertThat(tokens(MedChatModelMetrics.TOKEN_COMPLETION)).isEqualTo(6d);
        assertThat(tokens(MedChatModelMetrics.TOKEN_TOTAL)).isEqualTo(14d);
        assertThat(missingUsage()).isZero();
    }

    @Test
    @DisplayName("真实 usage 之后的空 usage 不会把它冲掉")
    void emptyUsageAfterRealUsageDoesNotOverwrite() {
        metrics.recordStream(Flux.just(
                chunkWithUsage("a", 10, 5),
                usageOnly(new DefaultUsage(0, 0)))).blockLast();

        assertThat(tokens(MedChatModelMetrics.TOKEN_PROMPT)).isEqualTo(10d);
        assertThat(tokens(MedChatModelMetrics.TOKEN_COMPLETION)).isEqualTo(5d);
        assertThat(missingUsage()).isZero();
    }

    @Test
    @DisplayName("只报告了 prompt 时只记 prompt 与 total，不凭空造一个 completion")
    void partialUsageRecordsOnlyWhatWasReported() {
        metrics.recordStream(Flux.just(usageOnly(usage(7, null)))).blockLast();

        assertThat(tokens(MedChatModelMetrics.TOKEN_PROMPT)).isEqualTo(7d);
        assertThat(tokens(MedChatModelMetrics.TOKEN_COMPLETION)).isZero();
        assertThat(tokens(MedChatModelMetrics.TOKEN_TOTAL)).isEqualTo(7d);
        assertThat(missingUsage()).isZero();
    }

    @Test
    @DisplayName("只报告了 completion 时同样只记已知的那一项")
    void completionOnlyUsageIsRecorded() {
        metrics.recordStream(Flux.just(usageOnly(usage(null, 5)))).blockLast();

        assertThat(tokens(MedChatModelMetrics.TOKEN_PROMPT)).isZero();
        assertThat(tokens(MedChatModelMetrics.TOKEN_COMPLETION)).isEqualTo(5d);
        assertThat(tokens(MedChatModelMetrics.TOKEN_TOTAL)).isEqualTo(5d);
        assertThat(missingUsage()).isZero();
    }

    @Test
    @DisplayName("usage 全为 0（Spring AI 的 EmptyUsage）算缺失，不算零用量")
    void zeroUsageCountsAsMissing() {
        metrics.recordStream(Flux.just(usageOnly(new DefaultUsage(0, 0)))).blockLast();

        assertThat(missingUsage()).isEqualTo(1d);
        assertThat(registry.find(MedChatModelMetrics.TOKENS_COUNTER).counter()).isNull();
    }

    @Test
    @DisplayName("元数据里 usage 为 null 时同样按缺失处理")
    void nullUsageCountsAsMissing() {
        ChatResponse response = mock(ChatResponse.class);
        ChatResponseMetadata metadata = mock(ChatResponseMetadata.class);
        when(response.getMetadata()).thenReturn(metadata);
        when(metadata.getUsage()).thenReturn(null);

        metrics.recordStream(Flux.just(response)).blockLast();

        assertThat(missingUsage()).isEqualTo(1d);
    }

    // ------------------------------------------------------------------ 出错与取消

    @Test
    @DisplayName("出错：延迟记 error，没有 usage 时增加缺失计数")
    void errorStreamRecordsErrorOutcomeAndMissingUsage() {
        assertThatThrownBy(() -> metrics.recordStream(
                        Flux.error(new IllegalStateException("模型不可用")))
                .blockLast())
                .hasMessageContaining("模型不可用");

        assertThat(timer(MedChatModelMetrics.OUTCOME_ERROR).count()).isEqualTo(1);
        assertThat(missingUsage()).isEqualTo(1d);
    }

    @Test
    @DisplayName("取消：延迟记 cancelled，与成功和失败区分开")
    void cancelledStreamRecordsCancelledOutcome() {
        Disposable subscription = metrics.recordStream(
                        Flux.concat(Flux.just(chunk("a")), Flux.never()))
                .subscribe();

        subscription.dispose();

        assertThat(timer(MedChatModelMetrics.OUTCOME_CANCELLED).count()).isEqualTo(1);
        assertThat(missingUsage()).isEqualTo(1d);
    }

    @Test
    @DisplayName("同一条流订阅两次是两次独立调用，计时与 usage 不串扰")
    void eachSubscriptionIsRecordedIndependently() {
        Flux<ChatResponse> stream = metrics.recordStream(
                Flux.just(chunkWithUsage("a", 10, 5)));

        stream.blockLast();
        stream.blockLast();

        assertThat(timer(MedChatModelMetrics.OUTCOME_SUCCESS).count()).isEqualTo(2);
        assertThat(tokens(MedChatModelMetrics.TOKEN_PROMPT)).isEqualTo(20d);
        assertThat(tokens(MedChatModelMetrics.TOKEN_COMPLETION)).isEqualTo(10d);
        assertThat(tokens(MedChatModelMetrics.TOKEN_TOTAL)).isEqualTo(30d);
    }
}
