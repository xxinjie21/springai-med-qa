package com.med.qa.config;

import com.med.qa.alert.LoggingMedAlertSink;
import com.med.qa.alert.MedAlertNotifier;
import com.med.qa.alert.MedAlertProperties;
import com.med.qa.alert.MedAlertSink;
import com.med.qa.alert.MedStorageAlertMonitor;
import com.med.qa.alert.MetricsMedAlertSink;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import com.med.qa.alert.MedAlert;
import com.med.qa.alert.MedAlertSeverity;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link MedAlertConfig} 的接线测试。
 *
 * <p>告警链是服务里最不能把应用一起拖垮的部分，所以有意思的断言都是反向的：总开关关闭时整条链消失、
 * 没有 Redis 连接也能启动（Redisson 依赖是懒加载的）、探针缺席时监控器退化为空操作。</p>
 */
class MedAlertConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(MedAlertConfig.class, MeterRegistryTestConfiguration.class);

    @Test
    @DisplayName("the default policy wires both sinks, the notifier and the monitor")
    void wiresTheWholeChain() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(MedAlertProperties.class);
            assertThat(context).hasSingleBean(MedAlertNotifier.class);
            assertThat(context).hasSingleBean(MedStorageAlertMonitor.class);
            assertThat(context.getBeanNamesForType(MedAlertSink.class)).hasSize(2);
            assertThat(context.getBean(MedAlertConfig.LOGGING_SINK)).isInstanceOf(LoggingMedAlertSink.class);
            assertThat(context.getBean(MedAlertConfig.METRICS_SINK)).isInstanceOf(MetricsMedAlertSink.class);
        });
    }

    @Test
    @DisplayName("the notifier receives every sink bean on the context")
    void notifierReceivesEverySink() {
        runner.run(context -> assertThat(context.getBean(MedAlertNotifier.class).sinkCount()).isEqualTo(2));
    }

    @Test
    @DisplayName("the metrics sink publishes on the application registry")
    void metricsSinkUsesTheApplicationRegistry() {
        runner.run(context -> {
            MeterRegistry registry = context.getBean(MeterRegistry.class);
            MedAlertSink metricsSink = (MedAlertSink) context.getBean(MedAlertConfig.METRICS_SINK);

            metricsSink.publish(MedAlert.of(
                    MedAlertSeverity.CRITICAL, "storage-down", "mysql", "down"));

            assertThat(registry.get(MetricsMedAlertSink.ALERT_COUNTER).counter().count()).isEqualTo(1.0d);
        });
    }

    @Test
    @DisplayName("bound properties drive the policy the notifier applies")
    void propertiesAreBound() {
        runner.withPropertyValues(
                        "med.alert.check-interval=15s",
                        "med.alert.cooldown=0s",
                        "med.alert.minimum-severity=WARNING",
                        "med.alert.key-prefix=med:alert:test:")
                .run(context -> {
                    MedAlertProperties properties = context.getBean(MedAlertProperties.class);
                    assertThat(properties.getCheckInterval()).isEqualTo(Duration.ofSeconds(15));
                    assertThat(properties.isDeduplicationEnabled()).isFalse();
                    assertThat(properties.getMinimumSeverity())
                            .isEqualTo(MedAlertSeverity.WARNING);
                    assertThat(properties.getKeyPrefix()).isEqualTo("med:alert:test:");
                });
    }

    @Test
    @DisplayName("the chain starts without any Redis or MySQL bean, because the client is lazy")
    void startsWithoutMiddleware() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.containsBean("redissonClient")).isFalse();
            // The monitor must degrade to a no-op rather than fail the refresh.
            assertThat(context.getBean(MedStorageAlertMonitor.class).checkNow()).isEmpty();
        });
    }

    @Test
    @DisplayName("boundary: med.alert.enabled=false removes the whole chain")
    void disabledChainContributesNothing() {
        runner.withPropertyValues("med.alert.enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(MedAlertNotifier.class);
            assertThat(context).doesNotHaveBean(MedStorageAlertMonitor.class);
            assertThat(context).doesNotHaveBean(MedAlertProperties.class);
            assertThat(context.getBeanNamesForType(MedAlertSink.class)).isEmpty();
        });
    }

    /**
     * Supplies the meter registry that {@code spring-boot-starter-actuator} would provide in a real
     * application context; {@link ApplicationContextRunner} does not run auto-configuration.
     */
    @Configuration(proxyBeanMethods = false)
    static class MeterRegistryTestConfiguration {

        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }
}
