package com.med.qa.ci;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code docker-compose.yml} 定义的本地 / 单机部署栈的守护测试。
 *
 * <p>Redis 现在只承担会话缓存与 Redisson 锁/限流，但仍沿用 Redis Stack 镜像以与集成测试一致；
 * pgvector 承担 RAG 向量表。D28 增加了 MySQL 与应用服务，因此本类同时断言数据库有健康检查、
 * 由初始化脚本建库建账号，并且应用只在依赖健康后才启动。</p>
 */
class DockerComposeConfigTest {

    private static Map<String, Object> compose;

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void loadCompose() throws IOException {
        try (InputStream in = Files.newInputStream(composePath())) {
            compose = (Map<String, Object>) new Yaml().load(in);
        }
    }

    private static Path composePath() {
        // Maven surefire runs with working directory = project basedir.
        return Path.of(System.getProperty("user.dir"), "docker-compose.yml");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> services() {
        return (Map<String, Object>) compose.get("services");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> service(String name) {
        return (Map<String, Object>) services().get(name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> healthcheckOf(String name) {
        return (Map<String, Object>) service(name).get("healthcheck");
    }

    @Test
    @DisplayName("the compose file exists at the project root and parses as YAML")
    void composeFileParses() {
        assertThat(Files.exists(composePath())).isTrue();
        assertThat(compose).isNotNull().containsKey("services");
    }

    @Test
    @DisplayName("the full stack declares redis-stack, pgvector, mysql and app services")
    void allStackServicesDeclared() {
        assertThat(services()).containsKeys("redis-stack", "pgvector", "mysql", "app");
    }

    // ---- Redis Stack (introduced in D13, now cache / lock only) -------------------------

    @Test
    @DisplayName("a redis-stack service is declared with the image the integration tests use")
    void redisStackServiceUsesStackImage() {
        Map<String, Object> service = service("redis-stack");

        assertThat(service).as("services.redis-stack must be declared").isNotNull();
        assertThat((String) service.get("image"))
                .as("the cache node must match MedIntegrationImages.REDIS_STACK")
                .startsWith("redis/redis-stack:");
    }

    @Test
    @DisplayName("the redis port is published so the app and Redisson share one node")
    @SuppressWarnings("unchecked")
    void redisPortIsPublished() {
        List<String> ports = (List<String>) service("redis-stack").get("ports");

        assertThat(ports).isNotEmpty();
        assertThat(ports).anyMatch(mapping -> mapping.endsWith(":6379"));
    }

    @Test
    @DisplayName("a health check is declared so dependent services can wait for readiness")
    @SuppressWarnings("unchecked")
    void redisHealthCheckIsDeclared() {
        Map<String, Object> healthcheck = healthcheckOf("redis-stack");

        assertThat(healthcheck).isNotNull();
        assertThat((List<String>) healthcheck.get("test")).contains("redis-cli");
        assertThat(healthcheck).containsKeys("interval", "retries");
    }

    @Test
    @DisplayName("data is kept in a named volume so the cache survives a container restart")
    @SuppressWarnings("unchecked")
    void redisDataVolumeIsDeclared() {
        List<String> volumes = (List<String>) service("redis-stack").get("volumes");
        Map<String, Object> declared = (Map<String, Object>) compose.get("volumes");

        assertThat(volumes).anyMatch(mapping -> mapping.endsWith(":/data"));
        assertThat(declared).containsKey("redis-stack-data");
    }

    // ---- pgvector (the RAG vector store) ------------------------------------------------

    @Test
    @DisplayName("pgvector uses a PostgreSQL image with the extension preinstalled")
    void pgVectorUsesTheVectorImage() {
        assertThat((String) service("pgvector").get("image"))
                .startsWith("pgvector/pgvector:pg");
    }

    @Test
    @DisplayName("pgvector publishes 5433 and persists data in a named volume")
    @SuppressWarnings("unchecked")
    void pgVectorPortAndVolume() {
        List<String> ports = (List<String>) service("pgvector").get("ports");
        assertThat(ports).anyMatch(mapping -> mapping.endsWith(":5432"));

        List<String> volumes = (List<String>) service("pgvector").get("volumes");
        assertThat(volumes).anyMatch(mapping -> mapping.endsWith(":/var/lib/postgresql/data"));
        assertThat((Map<String, Object>) compose.get("volumes")).containsKey("pgvector-data");
    }

    @Test
    @DisplayName("pgvector provisions the default database and account and is health-checked")
    @SuppressWarnings("unchecked")
    void pgVectorEnvironmentAndHealthCheck() {
        Map<String, Object> env = (Map<String, Object>) service("pgvector").get("environment");
        assertThat(env.get("POSTGRES_DB")).isEqualTo("med_vector");
        assertThat(env.get("POSTGRES_USER")).isEqualTo("med");
        assertThat(env.get("POSTGRES_PASSWORD")).isEqualTo("med");

        Map<String, Object> healthcheck = healthcheckOf("pgvector");
        assertThat(healthcheck).isNotNull();
        List<String> test = (List<String>) healthcheck.get("test");
        assertThat(test).anyMatch(token -> token.toString().contains("pg_isready"));
    }

    // ---- MySQL (introduced in D28) -----------------------------------------------------

    @Test
    @DisplayName("mysql uses a MySQL 8 image and pins a stable GA tag")
    void mysqlUsesMysql8Image() {
        assertThat((String) service("mysql").get("image"))
                .startsWith("mysql:8.0");
    }

    @Test
    @DisplayName("mysql exposes 3306 and persists data in a named volume")
    @SuppressWarnings("unchecked")
    void mysqlPortAndVolume() {
        List<String> ports = (List<String>) service("mysql").get("ports");
        assertThat(ports).anyMatch(mapping -> mapping.endsWith(":3306"));

        List<String> volumes = (List<String>) service("mysql").get("volumes");
        assertThat(volumes).anyMatch(mapping -> mapping.endsWith(":/var/lib/mysql"));
        assertThat((Map<String, Object>) compose.get("volumes")).containsKey("mysql-data");
    }

    @Test
    @DisplayName("mysql is health-checked via mysqladmin ping before dependents start")
    @SuppressWarnings("unchecked")
    void mysqlHealthCheckUsesMysqladmin() {
        Map<String, Object> healthcheck = healthcheckOf("mysql");
        assertThat(healthcheck).isNotNull();

        List<String> test = (List<String>) healthcheck.get("test");
        // CMD-SHELL form: ["CMD-SHELL", "mysqladmin ping ... --silent"]
        assertThat(test).anyMatch(token -> token.toString().contains("mysqladmin"));
        assertThat(test).anyMatch(token -> token.toString().contains("ping"));
        assertThat(healthcheck).containsKeys("interval", "timeout", "retries", "start_period");
    }

    @Test
    @DisplayName("the init script is mounted into the MySQL entrypoint init directory")
    @SuppressWarnings("unchecked")
    void mysqlInitScriptMounted() {
        List<String> volumes = (List<String>) service("mysql").get("volumes");
        assertThat(volumes).anyMatch(v -> v.contains("/docker-entrypoint-initdb.d"));
        assertThat(volumes).anyMatch(v -> v.contains("docker/mysql/init"));
    }

    // ---- Application (introduced in D28) ------------------------------------------------

    @Test
    @DisplayName("app is built from the Dockerfile at the repository root")
    @SuppressWarnings("unchecked")
    void appBuildsFromDockerfile() {
        Map<String, Object> app = service("app");
        Map<String, Object> build = (Map<String, Object>) app.get("build");

        assertThat(build).isNotNull();
        assertThat((String) build.get("context")).isEqualTo(".");
        assertThat((String) build.get("dockerfile")).isEqualTo("Dockerfile");
    }

    @Test
    @DisplayName("app waits for mysql, redis-stack and pgvector to be healthy before starting")
    @SuppressWarnings("unchecked")
    void appWaitsForHealthyDependencies() {
        Map<String, Object> dependsOn = (Map<String, Object>) service("app").get("depends_on");

        assertThat(dependsOn).containsKeys("mysql", "redis-stack", "pgvector");

        Map<String, Object> mysqlDep = (Map<String, Object>) dependsOn.get("mysql");
        Map<String, Object> redisDep = (Map<String, Object>) dependsOn.get("redis-stack");
        Map<String, Object> pgVectorDep = (Map<String, Object>) dependsOn.get("pgvector");

        assertThat((String) mysqlDep.get("condition")).isEqualTo("service_healthy");
        assertThat((String) redisDep.get("condition")).isEqualTo("service_healthy");
        assertThat((String) pgVectorDep.get("condition")).isEqualTo("service_healthy");
    }

    @Test
    @DisplayName("app injects redis, mysql and pgvector connection env matching the configuration")
    @SuppressWarnings("unchecked")
    void appConnectionEnvMatchesShardingConfig() {
        Map<String, Object> env = (Map<String, Object>) service("app").get("environment");

        assertThat(env.get("MED_MYSQL_HOST")).isEqualTo("mysql");
        assertThat(env.get("MED_MYSQL_DATABASE")).isEqualTo("med_qa");
        assertThat(env.get("MED_MYSQL_USERNAME")).isEqualTo("med_qa");
        assertThat(env.get("MED_MYSQL_PASSWORD")).isEqualTo("med_qa");
        assertThat(env.get("REDIS_HOST")).isEqualTo("redis-stack");
        assertThat(env.get("REDIS_PORT")).isEqualTo("6379");
        assertThat((String) env.get("MED_PGVECTOR_URL")).startsWith("jdbc:postgresql://pgvector:");
        assertThat(env.get("MED_PGVECTOR_USERNAME")).isEqualTo("med");
        assertThat(env.get("MED_PGVECTOR_PASSWORD")).isEqualTo("med");
        assertThat(env.get("SPRING_PROFILES_ACTIVE")).isEqualTo("prod");
    }

    @Test
    @DisplayName("app publishes 8080 and is health-checked through the actuator endpoint")
    @SuppressWarnings("unchecked")
    void appPortAndHealthCheck() {
        List<String> ports = (List<String>) service("app").get("ports");
        assertThat(ports).anyMatch(mapping -> mapping.endsWith(":8080"));

        Map<String, Object> healthcheck = healthcheckOf("app");
        assertThat(healthcheck).isNotNull();
        List<String> test = (List<String>) healthcheck.get("test");
        assertThat(test).anyMatch(token -> token.toString().contains("/actuator/health"));
        assertThat(healthcheck).containsKeys("interval", "timeout", "retries", "start_period");
    }

    @Test
    @DisplayName("an unknown service is absent, guarding against accidental stack edits")
    void unknownServiceIsAbsent() {
        assertThat(services()).doesNotContainKey("redis");
        assertThatThrownBy(() -> {
            Object missing = services().get("does-not-exist");
            missing.toString();
        }).isInstanceOf(NullPointerException.class);
    }
}
