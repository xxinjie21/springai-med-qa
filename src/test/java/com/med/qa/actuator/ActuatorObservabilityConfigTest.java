package com.med.qa.actuator;

import com.med.qa.config.ActuatorObservabilityConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisConnectionFactory;

import javax.sql.DataSource;
import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * {@link ActuatorObservabilityConfig} 的单元测试。
 *
 * <p>这些 Bean 只是简单的工厂，但承载了一个重要决定：只有两个存储都真正配置好时才贡献存储探针，
 * 否则离线测试切片会刷新失败。测试同时钉住条件和成为 health 组件键的 Bean 名。</p>
 */
class ActuatorObservabilityConfigTest {

    private final ActuatorObservabilityConfig config = new ActuatorObservabilityConfig();

    /** Context slice over the configuration under test. */
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ActuatorObservabilityConfig.class);

    @Test
    @DisplayName("the storage probe is a health indicator bean with a stable bean name")
    void contributesStorageHealthIndicator() {
        HealthIndicator indicator = config.medStorageHealthIndicator(
                mock(RedisConnectionFactory.class), mock(DataSource.class));

        assertThat(indicator).isInstanceOf(MedStorageHealthIndicator.class);
        assertThat(ActuatorObservabilityConfig.STORAGE_HEALTH_INDICATOR).isEqualTo("medStorageHealthIndicator");
    }

    @Test
    @DisplayName("the version matrix is contributed as an info contributor")
    void contributesComponentInfoContributor() {
        InfoContributor contributor = config.medComponentInfoContributor();

        assertThat(contributor).isInstanceOf(MedComponentInfoContributor.class);
        assertThat(ActuatorObservabilityConfig.COMPONENT_INFO_CONTRIBUTOR)
                .isEqualTo("medComponentInfoContributor");
    }

    @Test
    @DisplayName("the storage probe requires both stores to be configured")
    void storageProbeIsConditionalOnBothStores() throws NoSuchMethodException {
        Method factory = ActuatorObservabilityConfig.class.getMethod(
                "medStorageHealthIndicator", RedisConnectionFactory.class, DataSource.class);

        ConditionalOnBean condition = factory.getAnnotation(ConditionalOnBean.class);

        assertThat(condition).isNotNull();
        assertThat(condition.value())
                .contains(RedisConnectionFactory.class, DataSource.class);
    }

    @Test
    @DisplayName("boundary: the storage probe stays absent in a slice without a Redis factory or a DataSource")
    void storageProbeStaysAbsentWithoutTheStores() {
        // The runner supplies neither, which is exactly the offline-slice situation. The context must
        // still refresh and keep the middleware-free contributions.
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(MedStorageHealthIndicator.class);
            assertThat(context).hasSingleBean(MedComponentInfoContributor.class);
        });
    }
}
