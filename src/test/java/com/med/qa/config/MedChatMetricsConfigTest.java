package com.med.qa.config;

import com.med.qa.metrics.MedChatModelMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link MedChatMetricsConfig} 的装配测试。
 *
 * <p>两条边界：指标组件没有开关，任何配置下都必须在场；没有注册表时上下文必须启动失败，
 * 而不是悄悄少掉指标。装配阶段不得注册任何序列，指标只在真实调用后出现。</p>
 */
class MedChatMetricsConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(MedChatMetricsConfig.class, RegistryOnly.class);

    @Test
    @DisplayName("有注册表时提供唯一的指标组件")
    void contributesTheMetricsComponent() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(MedChatModelMetrics.class);
            assertThat(context).hasBean(MedChatMetricsConfig.METRICS);
        });
    }

    @Test
    @DisplayName("装配阶段不注册任何序列")
    void registersNothingBeforeAnyCall() {
        runner.run(context -> assertThat(context.getBean(MeterRegistry.class).getMeters()).isEmpty());
    }

    @Test
    @DisplayName("没有注册表时上下文失败，而不是静默丢掉指标")
    void failsWithoutARegistry() {
        new ApplicationContextRunner()
                .withUserConfiguration(MedChatMetricsConfig.class)
                .run(context -> assertThat(context).hasFailed());
    }

    /** 生产环境的注册表由 Actuator 提供，这里用内存实现替代。 */
    @Configuration(proxyBeanMethods = false)
    static class RegistryOnly {

        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }
}
