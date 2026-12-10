package com.med.qa.config;

import com.med.qa.actuator.MedComponentInfoContributor;
import com.med.qa.actuator.MedStorageHealthIndicator;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;

import javax.sql.DataSource;

/**
 * 注册应用的 Actuator 贡献项。
 *
 * <p>存储探针由 {@code @ConditionalOnBean} 守护：部分离线测试切片没有 Redis 连接工厂或 JDBC 数据源，
 * 这里若是硬依赖，那些根本不关心健康报告的上下文会启动失败。生产环境两个存储始终存在，
 * 探针正常贡献。</p>
 */
@Configuration
public class ActuatorObservabilityConfig {

    /** 存储探针的 Bean 名；它同时成为 health 组件键。 */
    public static final String STORAGE_HEALTH_INDICATOR = "medStorageHealthIndicator";

    /** 版本矩阵贡献器的 Bean 名。 */
    public static final String COMPONENT_INFO_CONTRIBUTOR = "medComponentInfoContributor";

    /**
     * 贡献 {@code /actuator/health} 背后的 MySQL + Redis 探针。
     *
     * @param redisConnectionFactory Boot 管理的 Redis 连接工厂
     * @param dataSource ShardingSphere 管理的 MySQL 数据源
     * @return 存储健康探针
     */
    @Bean(STORAGE_HEALTH_INDICATOR)
    @ConditionalOnBean({RedisConnectionFactory.class, DataSource.class})
    public MedStorageHealthIndicator medStorageHealthIndicator(RedisConnectionFactory redisConnectionFactory,
                                                              DataSource dataSource) {
        return new MedStorageHealthIndicator(redisConnectionFactory, dataSource);
    }

    /**
     * 贡献 {@code /actuator/info} 背后的运行时版本矩阵。
     *
     * @return 组件信息贡献器
     */
    @Bean(COMPONENT_INFO_CONTRIBUTOR)
    public InfoContributor medComponentInfoContributor() {
        return new MedComponentInfoContributor();
    }
}
