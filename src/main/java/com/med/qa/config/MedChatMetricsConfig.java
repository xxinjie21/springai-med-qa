package com.med.qa.config;

import com.med.qa.metrics.MedChatModelMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 装配 LLM 调用的延迟与 token 指标。
 *
 * <p>没有开关：指标是问诊链路的可观测面，能关掉它等于让一次变慢或变贵的调用不可见。计量本身
 * 没有副作用，也不会在装配阶段注册任何序列，只有真实调用发生时才产生标签组合。</p>
 */
@Configuration
public class MedChatMetricsConfig {

    /** 指标组件的 Bean 名。 */
    public static final String METRICS = "medChatModelMetrics";

    /**
     * 提供问诊服务记录指标用的组件。
     *
     * @param meterRegistry 应用的 Micrometer 注册表
     * @return 指标组件
     */
    @Bean(METRICS)
    public MedChatModelMetrics medChatModelMetrics(MeterRegistry meterRegistry) {
        return new MedChatModelMetrics(meterRegistry);
    }
}
