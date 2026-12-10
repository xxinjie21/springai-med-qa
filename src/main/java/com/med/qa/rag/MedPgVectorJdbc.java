package com.med.qa.rag;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * pgvector 的 JDBC 连接提供器：懒建 Hikari 连接池，绝不注册 DataSource bean。
 *
 * <h2>为什么不注册 DataSource</h2>
 * <p>本应用的唯一 DataSource 是 MySQL（ShardingSphere）。一旦把 PostgreSQL 的连接池
 * 注册成 DataSource bean，Spring Boot 的数据源自动配置会整体退让，MySQL 链路随之失效。
 * 所以这里自己持有连接池，只对外提供 {@link JdbcTemplate}。</p>
 *
 * <h2>懒连接</h2>
 * <p>第一次调用 {@link #jdbcTemplate()} 才建池；{@code initializationFailTimeout=-1}
 * 让建池不等于连库，PostgreSQL 没启动也不影响应用启动。</p>
 */
@Component
public class MedPgVectorJdbc {

    private final MedPgVectorProperties properties;

    private final Object lock = new Object();

    private volatile JdbcTemplate jdbcTemplate;

    private volatile HikariDataSource dataSource;

    /**
     * 创建提供器。
     *
     * @param properties 配置，必须非 {@code null}
     * @throws IllegalArgumentException 参数为 {@code null}
     */
    public MedPgVectorJdbc(MedPgVectorProperties properties) {
        if (properties == null) {
            throw new IllegalArgumentException("properties must not be null");
        }
        this.properties = properties;
    }

    /**
     * 取 JdbcTemplate；第一次调用才建连接池。
     *
     * @return JdbcTemplate，永不 {@code null}
     */
    public JdbcTemplate jdbcTemplate() {
        JdbcTemplate current = jdbcTemplate;
        if (current == null) {
            synchronized (lock) {
                current = jdbcTemplate;
                if (current == null) {
                    HikariDataSource pool = createDataSource();
                    dataSource = pool;
                    current = new JdbcTemplate(pool);
                    jdbcTemplate = current;
                }
            }
        }
        return current;
    }

    /** 关闭连接池；可重复调用。 */
    public void close() {
        HikariDataSource pool = dataSource;
        jdbcTemplate = null;
        dataSource = null;
        if (pool != null) {
            pool.close();
        }
    }

    /** 建池：不连库、不探测，失败留到第一次取连接时。 */
    private HikariDataSource createDataSource() {
        HikariConfig config = new HikariConfig();
        config.setPoolName("med-pgvector-pool");
        config.setJdbcUrl(properties.getUrl());
        config.setUsername(properties.getUsername());
        config.setPassword(properties.getPassword());
        config.setMaximumPoolSize(properties.getPoolSize());
        config.setConnectionTimeout(properties.getConnectionTimeoutMs());
        config.setInitializationFailTimeout(-1);
        return new HikariDataSource(config);
    }
}
