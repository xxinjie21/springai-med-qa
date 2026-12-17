package com.med.qa.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.lang.Nullable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.SignalType;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 记录流式 LLM 调用的耗时与 token 用量。
 *
 * <h2>发布什么</h2>
 * <ul>
 *   <li>{@value #LATENCY_TIMER} —— 一次流式调用从订阅到终止信号（完成 / 出错 / 取消）的耗时。
 *       标签 {@code mode} 区分调用形态（当前只有 {@value #MODE_STREAM}），{@code outcome} 取
 *       {@value #OUTCOME_SUCCESS} / {@value #OUTCOME_ERROR} / {@value #OUTCOME_CANCELLED}。
 *       取消单独成一类，是因为客户端断开既不是模型失败也不是成功，混进 error 会让错误率虚高。</li>
 *   <li>{@value #TOKENS_COUNTER} —— 从响应 usage 累计的 token 数，标签 {@code type} 取
 *       {@value #TOKEN_PROMPT} / {@value #TOKEN_COMPLETION} / {@value #TOKEN_TOTAL}。</li>
 *   <li>{@value #USAGE_MISSING_COUNTER} —— 整个流没有任何可用 usage 的次数。模型端不回传
 *       usage 时 token 指标只会静默偏低，这个计数器让「偏低」本身可见。</li>
 * </ul>
 *
 * <h2>为什么计的是整轮耗时</h2>
 * <p>RAG 检索与记忆读取都发生在同一个 {@code ChatClient} 订阅里，早于第一个回答块。从订阅开始
 * 计时得到的是调用方真正等待的整轮延迟；只从第一个块开始计则会漏掉首字延迟，而那正是流式问诊
 * 最关键的等待时间。
 *
 * <h2>基数与语义边界</h2>
 * <p>标签值全部来自本类的常量，不含问题文本、会话 ID、患者或租户，序列数固定。token 只取
 * {@link Usage} 报告的数值：{@code null} 与非正数都视为「没有报告」——Spring AI 的空 usage 用 0
 * 表示缺失，把 0 当成真实用量会让缺失分支永远不触发。
 */
public class MedChatModelMetrics {

    /** 流式调用耗时的 Timer 名；Prometheus 中带 {@code _seconds} 后缀。 */
    public static final String LATENCY_TIMER = "med_qa_llm_request_duration";

    /** token 用量的 Counter 名。 */
    public static final String TOKENS_COUNTER = "med_qa_llm_tokens_total";

    /** usage 缺失次数的 Counter 名。 */
    public static final String USAGE_MISSING_COUNTER = "med_qa_llm_usage_missing_total";

    /** 调用形态标签键。 */
    public static final String MODE_TAG = "mode";

    /** 调用结局标签键。 */
    public static final String OUTCOME_TAG = "outcome";

    /** token 类型标签键。 */
    public static final String TOKEN_TYPE_TAG = "type";

    /** 流式调用的 {@code mode} 标签值。 */
    public static final String MODE_STREAM = "stream";

    /** 正常结束的 {@code outcome} 标签值。 */
    public static final String OUTCOME_SUCCESS = "success";

    /** 出错结束的 {@code outcome} 标签值。 */
    public static final String OUTCOME_ERROR = "error";

    /** 被订阅方取消的 {@code outcome} 标签值。 */
    public static final String OUTCOME_CANCELLED = "cancelled";

    /** 输入 token 的 {@code type} 标签值。 */
    public static final String TOKEN_PROMPT = "prompt";

    /** 输出 token 的 {@code type} 标签值。 */
    public static final String TOKEN_COMPLETION = "completion";

    /** 合计 token 的 {@code type} 标签值。 */
    public static final String TOKEN_TOTAL = "total";

    private final MeterRegistry meterRegistry;

    /**
     * 在给定注册表上发布指标。
     *
     * @param meterRegistry 应用的 Micrometer 注册表，不能为 {@code null}
     * @throws IllegalArgumentException 当 {@code meterRegistry} 为 {@code null}
     */
    public MedChatModelMetrics(MeterRegistry meterRegistry) {
        if (meterRegistry == null) {
            throw new IllegalArgumentException("meterRegistry must not be null");
        }
        this.meterRegistry = meterRegistry;
    }

    /**
     * 包装一条 {@link ChatResponse} 流：原样转发每个块，并在终止时记录耗时与 usage。
     *
     * <p>用 {@link Flux#defer} 把计时样本和 usage 持有者放进每一次订阅，同一个流被订阅两次就是两次
     * 独立调用，互不串扰。最后一个真正报告了数值的 usage 生效，因为流式响应的 usage 通常只出现在
     * 末尾块，而中间的块带的是空 usage。</p>
     *
     * @param responses 模型返回的响应流，不能为 {@code null}
     * @return 原样转发响应、附带指标副作用的流
     * @throws NullPointerException 当 {@code responses} 为 {@code null}
     */
    public Flux<ChatResponse> recordStream(Flux<ChatResponse> responses) {
        Objects.requireNonNull(responses, "responses must not be null");
        return Flux.defer(() -> {
            Timer.Sample sample = Timer.start(meterRegistry);
            AtomicReference<Usage> usage = new AtomicReference<>();
            return responses
                    .doOnNext(response -> rememberUsage(response, usage))
                    .doFinally(signal -> {
                        recordLatency(sample, outcomeOf(signal));
                        recordUsage(usage.get());
                    });
        });
    }

    /**
     * 记住响应里最后一个真正报告了数值的 usage。
     *
     * <p>中间的块通常带的是空 usage（0/0），若按「非空」覆盖，它会把更早的真实用量冲掉；只有至少
     * 一个 token 数为正时才保存。</p>
     *
     * @param response 单个响应块，不能为 {@code null}
     * @param holder   本次订阅的 usage 持有者，不能为 {@code null}
     */
    private static void rememberUsage(ChatResponse response, AtomicReference<Usage> holder) {
        Usage usage = response.getMetadata().getUsage();
        if (usage != null && hasReportedTokens(usage)) {
            holder.set(usage);
        }
    }

    /**
     * 判断一份 usage 是否至少报告了一个可用数值。
     *
     * @param usage 响应里的 usage，不能为 {@code null}
     * @return {@code true} 当 prompt 或 completion 至少一个为正
     */
    private static boolean hasReportedTokens(Usage usage) {
        return reported(usage.getPromptTokens()) || reported(usage.getCompletionTokens());
    }

    /**
     * 把终止信号映射成 {@code outcome} 标签值。
     *
     * <p>{@code doFinally} 只会收到完成、出错与取消三种信号；其余取值不可能出现，按失败处理是
     * 唯一不把未知状态算成成功的做法。</p>
     *
     * @param signal Reactor 的终止信号
     * @return 对应的结局标签值
     */
    private static String outcomeOf(SignalType signal) {
        if (signal == SignalType.ON_COMPLETE) {
            return OUTCOME_SUCCESS;
        }
        if (signal == SignalType.CANCEL) {
            return OUTCOME_CANCELLED;
        }
        return OUTCOME_ERROR;
    }

    /**
     * 记录一次调用的耗时。
     *
     * @param sample 订阅时启动的计时样本
     * @param outcome 结局标签值
     */
    private void recordLatency(Timer.Sample sample, String outcome) {
        sample.stop(Timer.builder(LATENCY_TIMER)
                .description("LLM 流式调用从订阅到终止信号的耗时（含检索与生成）")
                .tag(MODE_TAG, MODE_STREAM)
                .tag(OUTCOME_TAG, outcome)
                .register(meterRegistry));
    }

    /**
     * 记录一次调用的 token 用量；没有可用数值时只增加缺失计数。
     *
     * @param usage 响应报告的 usage，或 {@code null}
     */
    private void recordUsage(@Nullable Usage usage) {
        Integer prompt = usage == null ? null : usage.getPromptTokens();
        Integer completion = usage == null ? null : usage.getCompletionTokens();
        boolean hasPrompt = reported(prompt);
        boolean hasCompletion = reported(completion);
        if (!hasPrompt && !hasCompletion) {
            Counter.builder(USAGE_MISSING_COUNTER)
                    .description("LLM 响应没有给出可用 usage 的次数")
                    .tag(MODE_TAG, MODE_STREAM)
                    .register(meterRegistry)
                    .increment();
            return;
        }
        if (hasPrompt) {
            incrementTokens(TOKEN_PROMPT, prompt);
        }
        if (hasCompletion) {
            incrementTokens(TOKEN_COMPLETION, completion);
        }
        incrementTokens(TOKEN_TOTAL, (hasPrompt ? prompt : 0) + (hasCompletion ? completion : 0));
    }

    /**
     * 判断一个 token 数是否是模型端真实报告的。
     *
     * @param tokens usage 里的数值
     * @return {@code true} 当数值存在且为正
     */
    private static boolean reported(@Nullable Integer tokens) {
        return tokens != null && tokens > 0;
    }

    /**
     * 累加一种 token 类型。
     *
     * @param type   {@code type} 标签值
     * @param tokens 本次增量，必须为正
     */
    private void incrementTokens(String type, int tokens) {
        Counter.builder(TOKENS_COUNTER)
                .description("LLM 调用的 token 用量")
                .tag(MODE_TAG, MODE_STREAM)
                .tag(TOKEN_TYPE_TAG, type)
                .register(meterRegistry)
                .increment(tokens);
    }
}
