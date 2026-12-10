package com.med.qa.rag;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * 连接提供器的懒加载与生命周期约定。
 *
 * <p>不依赖 PostgreSQL：Hikari 设了 {@code initializationFailTimeout=-1}，
 * 建池不等于连库，所以这里只验证「懒、单例、可关闭」。</p>
 */
class MedPgVectorJdbcTest {

    @Test
    @DisplayName("未使用时关闭是空操作")
    void closeIsNoOpBeforeUse() {
        MedPgVectorJdbc jdbc = new MedPgVectorJdbc(new MedPgVectorProperties());

        assertDoesNotThrow(jdbc::close);
    }

    @Test
    @DisplayName("JdbcTemplate 懒加载且只建一次：两次调用返回同一实例")
    void jdbcTemplateIsLazySingleton() {
        MedPgVectorJdbc jdbc = new MedPgVectorJdbc(new MedPgVectorProperties());
        try {
            JdbcTemplate first = jdbc.jdbcTemplate();
            assertThat(first.getDataSource()).isInstanceOf(HikariDataSource.class);
            assertThat(jdbc.jdbcTemplate()).isSameAs(first);
        } finally {
            jdbc.close();
        }
    }

    @Test
    @DisplayName("边界：null 配置被拒绝")
    void nullPropertiesAreRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> new MedPgVectorJdbc(null));
    }
}
