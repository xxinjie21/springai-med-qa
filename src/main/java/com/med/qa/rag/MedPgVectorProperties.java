package com.med.qa.rag;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.regex.Pattern;

/**
 * PostgreSQL + pgvector 向量存储的配置（前缀 {@code med.rag.pgvector}）。
 *
 * <p>它取代 RediSearch 索引配置：表名、维度、距离度量都由这里决定。</p>
 *
 * <h2>为什么标识符要白名单</h2>
 * <p>表名与 schema 会拼进 SQL（pgvector 的表名无法用 JDBC 占位符），
 * 因此只接受 {@code [A-Za-z_][A-Za-z0-9_]*}，任何注入串在启动期就被拒绝。</p>
 *
 * <h2>为什么维度上限是 2000</h2>
 * <p>pgvector 的 {@code vector} 类型可存更多维，但 HNSW 索引支持到 2000 维；
 * 超过就只能全表扫描，等于没有索引，所以在配置层拦住。</p>
 */
@ConfigurationProperties(prefix = MedPgVectorProperties.PREFIX)
public class MedPgVectorProperties {

    /** 配置前缀。 */
    public static final String PREFIX = "med.rag.pgvector";

    /** HNSW 索引支持的维度上限。 */
    public static final int MAX_DIMENSION = 2000;

    /** Top-K 上限。 */
    public static final int MAX_TOP_K = 100;

    /** SQL 标识符白名单。 */
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private String url = "jdbc:postgresql://localhost:5433/med_vector";

    private String username = "med";

    private String password = "med";

    private String tableName = "med_document_vector";

    private String schemaName = "public";

    private int dimension = 1536;

    private int topK = 4;

    private int poolSize = 4;

    private int connectionTimeoutMs = 3000;

    private boolean initializeSchema = true;

    public String getUrl() {
        return url;
    }

    /**
     * 设置 JDBC 连接串。
     *
     * @param url 非空
     * @throws IllegalArgumentException 为空
     */
    public void setUrl(String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException(PREFIX + ".url must not be blank");
        }
        this.url = url.trim();
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username == null ? "" : username.trim();
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password == null ? "" : password;
    }

    public String getTableName() {
        return tableName;
    }

    /**
     * 设置向量表名。
     *
     * @param tableName SQL 标识符
     * @throws IllegalArgumentException 不是合法标识符
     */
    public void setTableName(String tableName) {
        this.tableName = requireIdentifier(tableName, "table-name");
    }

    public String getSchemaName() {
        return schemaName;
    }

    /**
     * 设置 schema 名。
     *
     * @param schemaName SQL 标识符
     * @throws IllegalArgumentException 不是合法标识符
     */
    public void setSchemaName(String schemaName) {
        this.schemaName = requireIdentifier(schemaName, "schema-name");
    }

    public int getDimension() {
        return dimension;
    }

    /**
     * 设置向量维度。
     *
     * @param dimension 必须在 {@code [1, MAX_DIMENSION]}
     * @throws IllegalArgumentException 越界
     */
    public void setDimension(int dimension) {
        if (dimension < 1 || dimension > MAX_DIMENSION) {
            throw new IllegalArgumentException(PREFIX + ".dimension must be between 1 and "
                    + MAX_DIMENSION + " but is " + dimension);
        }
        this.dimension = dimension;
    }

    public int getTopK() {
        return topK;
    }

    /**
     * 设置检索条数。
     *
     * @param topK 必须在 {@code [1, MAX_TOP_K]}
     * @throws IllegalArgumentException 越界
     */
    public void setTopK(int topK) {
        if (topK < 1 || topK > MAX_TOP_K) {
            throw new IllegalArgumentException(PREFIX + ".top-k must be between 1 and "
                    + MAX_TOP_K + " but is " + topK);
        }
        this.topK = topK;
    }

    public int getPoolSize() {
        return poolSize;
    }

    /**
     * 设置连接池大小。
     *
     * @param poolSize 必须为正
     * @throws IllegalArgumentException 非正
     */
    public void setPoolSize(int poolSize) {
        if (poolSize < 1) {
            throw new IllegalArgumentException(PREFIX + ".pool-size must be positive but is " + poolSize);
        }
        this.poolSize = poolSize;
    }

    public int getConnectionTimeoutMs() {
        return connectionTimeoutMs;
    }

    /**
     * 设置连接超时。
     *
     * @param connectionTimeoutMs 毫秒，必须为正
     * @throws IllegalArgumentException 非正
     */
    public void setConnectionTimeoutMs(int connectionTimeoutMs) {
        if (connectionTimeoutMs < 1) {
            throw new IllegalArgumentException(PREFIX
                    + ".connection-timeout-ms must be positive but is " + connectionTimeoutMs);
        }
        this.connectionTimeoutMs = connectionTimeoutMs;
    }

    public boolean isInitializeSchema() {
        return initializeSchema;
    }

    public void setInitializeSchema(boolean initializeSchema) {
        this.initializeSchema = initializeSchema;
    }

    /** 标识符白名单校验。 */
    private static String requireIdentifier(String value, String field) {
        if (value == null || !IDENTIFIER.matcher(value).matches()) {
            throw new IllegalArgumentException(PREFIX + "." + field
                    + " must match [A-Za-z_][A-Za-z0-9_]* but is '" + value + "'");
        }
        return value;
    }

    @Override
    public String toString() {
        return "MedPgVectorProperties{url='" + url + '\''
                + ", table='" + schemaName + '.' + tableName + '\''
                + ", dimension=" + dimension
                + ", topK=" + topK
                + ", poolSize=" + poolSize + '}';
    }
}
