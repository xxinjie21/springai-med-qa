package com.med.qa.integration;

/**
 * Container image coordinates used by the Testcontainers integration suite.
 *
 * <p>These strings appear in two places that cannot see each other: the integration tests that start
 * the containers, and the CI workflow that pre-pulls them into a cached {@code docker save} archive.
 * Keeping them here gives the workflow guard test ({@code com.med.qa.ci.CiIntegrationStageConfigTest})
 * a single value to compare against, so a version bump that only lands in one of the two places fails
 * the build instead of quietly warming the cache with the wrong image.</p>
 */
public final class MedIntegrationImages {

    /** MySQL image the storage / migration integration tests boot. */
    public static final String MYSQL = "mysql:8.0.36";

    /** 普通 Redis 镜像：集成测试里承载 Redisson 锁与消息缓存。 */
    public static final String REDIS = "redis:7-alpine";

    /** pgvector 镜像：RAG 集成测试在真实 PostgreSQL + pgvector 上跑检索链路。 */
    public static final String PGVECTOR = "pgvector/pgvector:pg16";

    private MedIntegrationImages() {
    }
}
