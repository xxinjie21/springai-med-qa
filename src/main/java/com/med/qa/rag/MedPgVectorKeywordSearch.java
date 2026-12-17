package com.med.qa.rag;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 基于 pgvector 文档表的简易关键词召回通道。
 *
 * <h2>为什么查这张表</h2>
 * <p>医疗文档只存在于 pgvector 的向量表里（{@code id / content / metadata / embedding}），
 * MySQL 只存会话与消息。关键词通道因此直接对该表的 {@code content} 与 {@code metadata} 做
 * SQL 过滤，再用 Java 打分；它不额外维护一份关键词索引，也不会与向量通道看到不同的语料。</p>
 *
 * <h2>隔离谓词与向量通道一致</h2>
 * <p>SQL 的 {@code WHERE} 就是 {@link MedRetrievalFilters} 表达的三元组：
 * {@code metadata->>'tenant_id' = ? AND metadata->>'dept_id' = ? AND metadata->>'patient_id' IN (...)}。
 * 读出来的行还会再过一遍 {@link MedRetrievalFilters#matches} 与
 * {@link MedMetadataFilter}（调用方附加的状态/类型过滤），越权行直接丢弃而不是参与排序。</p>
 *
 * <h2>打分与已知局限</h2>
 * <p>这不是真正的 BM25：没有倒排索引、没有 IDF、没有词频饱和，只按「问题词集合被文档覆盖的比例」
 * 计分（{@link MedQueryTokenizer} 负责中文二元组与拉丁词切分）。SQL 只按隔离谓词过滤，
 * 为防全表扫描最多读取 {@value #MAX_SCAN_ROWS} 行，超出部分不参与打分。对当前语料规模足够，
 * 语料变大后应换成带中文分词的全文索引或专用检索库；接口 {@link MedKeywordSearch} 不变，
 * 只替换本实现。</p>
 */
@Component
public class MedPgVectorKeywordSearch implements MedKeywordSearch {

    /** 单次关键词召回最多读取的行数，防止无界扫描。 */
    static final int MAX_SCAN_ROWS = 1000;

    private static final Logger log = LoggerFactory.getLogger(MedPgVectorKeywordSearch.class);

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final MedPgVectorJdbc pgVectorJdbc;

    private final MedPgVectorProperties properties;

    /**
     * 创建关键词通道。
     *
     * @param pgVectorJdbc pgvector 的懒连接提供器，必须非 {@code null}
     * @param properties   向量表配置（schema 与表名），必须非 {@code null}
     * @throws IllegalArgumentException 任一参数为 {@code null}
     */
    public MedPgVectorKeywordSearch(MedPgVectorJdbc pgVectorJdbc, MedPgVectorProperties properties) {
        if (pgVectorJdbc == null) {
            throw new IllegalArgumentException("pgVectorJdbc must not be null");
        }
        if (properties == null) {
            throw new IllegalArgumentException("properties must not be null");
        }
        this.pgVectorJdbc = pgVectorJdbc;
        this.properties = properties;
    }

    /**
     * 在隔离 scope 内按词法命中召回文档。
     *
     * @param query 检索条件，必须非 {@code null}
     * @param topK  最多返回多少条，必须为正
     * @return 按覆盖比例降序、同分按文档 id 升序排列的文档，永不 {@code null}
     * @throws IllegalArgumentException {@code query} 为 {@code null} 或 {@code topK} 非正
     */
    @Override
    public List<Document> search(MedRetrievalQuery query, int topK) {
        if (query == null) {
            throw new IllegalArgumentException("query must not be null");
        }
        if (topK < 1) {
            throw new IllegalArgumentException("topK must be positive but is " + topK);
        }
        Set<String> queryTokens = MedQueryTokenizer.tokenize(query.getText());
        if (queryTokens.isEmpty()) {
            return List.of();
        }

        List<Object> arguments = new ArrayList<>();
        String sql = buildSql(query, arguments);
        List<Document> candidates = pgVectorJdbc.jdbcTemplate()
                .query(sql, (resultSet, rowNumber) -> toDocument(resultSet), arguments.toArray());
        return rank(query, queryTokens, candidates, topK);
    }

    /**
     * 拼出带隔离谓词的查询。tenant / dept / patient 的值全部走 JDBC 占位符；
     * 只有经过白名单校验的 schema 与表名来自配置。
     */
    private String buildSql(MedRetrievalQuery query, List<Object> arguments) {
        arguments.add(query.getScope().getTenantId());
        arguments.add(query.getScope().getDeptId());
        StringBuilder sql = new StringBuilder("SELECT id, content, metadata FROM ")
                .append(properties.getSchemaName()).append('.').append(properties.getTableName())
                .append(" WHERE metadata->>'").append(MedDocumentScope.METADATA_TENANT_ID).append("' = ?")
                .append(" AND metadata->>'").append(MedDocumentScope.METADATA_DEPT_ID).append("' = ?")
                .append(" AND metadata->>'").append(MedDocumentScope.METADATA_PATIENT_ID).append("' IN (");
        List<Object> patientTags =
                MedRetrievalFilters.patientTags(query.getScope(), query.isIncludeSharedDocuments());
        for (int index = 0; index < patientTags.size(); index++) {
            if (index > 0) {
                sql.append(", ");
            }
            sql.append('?');
            arguments.add(patientTags.get(index));
        }
        return sql.append(") LIMIT ").append(MAX_SCAN_ROWS).toString();
    }

    /** 把一行映射成文档；元数据 JSON 损坏时抛异常而不是静默丢掉隔离标签。 */
    private Document toDocument(ResultSet resultSet) throws SQLException {
        String id = resultSet.getString("id");
        String content = resultSet.getString("content");
        Map<String, Object> metadata = readMetadata(resultSet.getString("metadata"));
        if (id == null || id.isBlank()) {
            log.warn("keyword channel skipped a vector row without an id");
            return null;
        }
        return Document.builder()
                .id(id)
                .text(content == null ? "" : content)
                .metadata(metadata)
                .build();
    }

    private Map<String, Object> readMetadata(String metadataJson) {
        if (metadataJson == null || metadataJson.isBlank()) {
            return Map.of();
        }
        try {
            return OBJECT_MAPPER.readValue(metadataJson,
                    new TypeReference<LinkedHashMap<String, Object>>() {
                    });
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("vector table holds malformed metadata JSON", ex);
        }
    }

    /**
     * 过滤、打分、排序并截断。
     *
     * <p>覆盖比例 = 命中的问题词数 / 问题词总数。零命中的文档不返回：它们只会用任意顺序
     * 污染融合结果。</p>
     */
    private List<Document> rank(MedRetrievalQuery query, Set<String> queryTokens,
                                List<Document> candidates, int topK) {
        List<ScoredDocument> scored = new ArrayList<>();
        for (Document document : candidates) {
            if (document == null) {
                continue;
            }
            if (!MedRetrievalFilters.matches(document.getMetadata(), query.getScope(),
                    query.isIncludeSharedDocuments())) {
                log.warn("keyword channel dropped document '{}' outside scope {}",
                        document.getId(), query.getScope());
                continue;
            }
            if (!MedMetadataFilter.matches(document.getMetadata(), query.getAdditionalFilter())) {
                continue;
            }
            Set<String> documentTokens = MedQueryTokenizer.tokenize(document.getText());
            int matched = 0;
            for (String token : queryTokens) {
                if (documentTokens.contains(token)) {
                    matched++;
                }
            }
            if (matched > 0) {
                scored.add(new ScoredDocument(document, (double) matched / queryTokens.size()));
            }
        }
        return scored.stream()
                .sorted(Comparator.comparingDouble(ScoredDocument::score).reversed()
                        .thenComparing(entry -> entry.document().getId()))
                .limit(topK)
                .map(ScoredDocument::document)
                .toList();
    }

    /** 一条带词法得分的候选。 */
    private record ScoredDocument(Document document, double score) {
    }
}
