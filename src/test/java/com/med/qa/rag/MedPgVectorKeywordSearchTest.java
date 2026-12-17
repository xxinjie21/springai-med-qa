package com.med.qa.rag;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link MedPgVectorKeywordSearch} 的单元测试。
 *
 * <p>JDBC 是 mock：这里验证的是隔离谓词是否进入 SQL 参数、读出的行是否再过一遍同一套过滤、
 * 打分与排序是否确定、以及各种边界（空词、零命中、坏元数据、无 id 行）。真正的 SQL 执行
 * 属于 PostgreSQL，由集成测试覆盖。</p>
 */
class MedPgVectorKeywordSearchTest {

    private static final String TENANT = "hosp1";
    private static final String DEPT = "cardio";
    private static final String PATIENT = "p9001";

    private MedPgVectorJdbc pgVectorJdbc;

    private JdbcTemplate jdbcTemplate;

    private MedPgVectorKeywordSearch keywordSearch;

    @BeforeEach
    void setUp() {
        pgVectorJdbc = mock(MedPgVectorJdbc.class);
        jdbcTemplate = mock(JdbcTemplate.class);
        MedPgVectorProperties properties = new MedPgVectorProperties();
        properties.setSchemaName("public");
        properties.setTableName("med_document_vector");
        keywordSearch = new MedPgVectorKeywordSearch(pgVectorJdbc, properties);
    }

    /** 一行向量表数据。 */
    private record Row(String id, String content, String metadata) {
    }

    private static String metadata(String tenant, String dept, String patient) {
        return "{\"tenant_id\":\"" + tenant + "\",\"dept_id\":\"" + dept
                + "\",\"patient_id\":\"" + patient + "\"}";
    }

    @SuppressWarnings("unchecked")
    private void stubRows(Row... rows) {
        when(pgVectorJdbc.jdbcTemplate()).thenReturn(jdbcTemplate);
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(invocation -> {
                    RowMapper<Document> mapper = invocation.getArgument(1);
                    List<Document> documents = new ArrayList<>();
                    for (Row row : rows) {
                        ResultSet resultSet = mock(ResultSet.class);
                        when(resultSet.getString("id")).thenReturn(row.id());
                        when(resultSet.getString("content")).thenReturn(row.content());
                        when(resultSet.getString("metadata")).thenReturn(row.metadata());
                        documents.add(mapper.mapRow(resultSet, documents.size()));
                    }
                    return documents;
                });
    }

    private static MedRetrievalQuery patientQuery(String text) {
        return MedRetrievalQuery.of(text, MedDocumentScope.ofPatient(TENANT, DEPT, PATIENT));
    }

    @Test
    @DisplayName("SQL 套用隔离谓词，结果按问题词覆盖率排序并截断")
    void searchAppliesIsolationAndRanksByCoverage() throws Exception {
        stubRows(
                new Row("d1", "高血压 用药 记录", metadata(TENANT, DEPT, PATIENT)),
                new Row("d2", "高血压 随访", metadata(TENANT, DEPT, PATIENT)),
                new Row("leak", "高血压 用药", metadata(TENANT, DEPT, "p9002")));

        List<Document> result = keywordSearch.search(patientQuery("高血压 用药"), 10);

        assertThat(result).extracting(Document::getId).containsExactly("d1", "d2");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> arguments = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).query(sql.capture(), any(RowMapper.class), arguments.capture());
        assertThat(sql.getValue())
                .contains("FROM public.med_document_vector")
                .contains("metadata->>'tenant_id' = ?")
                .contains("metadata->>'dept_id' = ?")
                .contains("metadata->>'patient_id' IN (?, ?)")
                .contains("LIMIT " + MedPgVectorKeywordSearch.MAX_SCAN_ROWS);
        assertThat(arguments.getValue()).containsExactly(TENANT, DEPT, PATIENT,
                MedDocumentScope.SHARED_PATIENT_TAG);
    }

    @Test
    @DisplayName("科室级查询只取共享标签")
    void departmentScopeQueriesTheSharedTagOnly() {
        stubRows(new Row("g1", "高血压 指南", metadata(TENANT, DEPT, MedDocumentScope.SHARED_PATIENT_TAG)));
        MedRetrievalQuery query = MedRetrievalQuery.of("高血压",
                MedDocumentScope.ofDepartment(TENANT, DEPT));

        List<Document> result = keywordSearch.search(query, 5);

        assertThat(result).extracting(Document::getId).containsExactly("g1");
        ArgumentCaptor<Object[]> arguments = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).query(anyString(), any(RowMapper.class), arguments.capture());
        assertThat(arguments.getValue()).containsExactly(TENANT, DEPT,
                MedDocumentScope.SHARED_PATIENT_TAG);
    }

    @Test
    @DisplayName("调用方的附加过滤条件同样作用于关键词通道")
    void additionalFilterIsApplied() {
        stubRows(
                new Row("active", "高血压 随访",
                        "{\"tenant_id\":\"hosp1\",\"dept_id\":\"cardio\",\"patient_id\":\"p9001\","
                                + "\"status\":\"active\"}"),
                new Row("archived", "高血压 随访",
                        "{\"tenant_id\":\"hosp1\",\"dept_id\":\"cardio\",\"patient_id\":\"p9001\","
                                + "\"status\":\"archived\"}"));
        MedRetrievalQuery query = MedRetrievalQuery.builder("高血压", MedDocumentScope.ofPatient(
                        TENANT, DEPT, PATIENT))
                .additionalFilter(new FilterExpressionBuilder().eq("status", "active").build())
                .build();

        List<Document> result = keywordSearch.search(query, 5);

        assertThat(result).extracting(Document::getId).containsExactly("active");
    }

    @Test
    @DisplayName("没有任何词法命中时返回空列表")
    void noTokenMatchReturnsEmpty() {
        stubRows(new Row("d1", "完全无关的文本", metadata(TENANT, DEPT, PATIENT)));

        assertThat(keywordSearch.search(patientQuery("高血压"), 5)).isEmpty();
    }

    @Test
    @DisplayName("问题切不出词时直接返回空，不查数据库")
    void emptyQueryTokensSkipTheDatabase() {
        assertThat(keywordSearch.search(patientQuery("!!!"), 5)).isEmpty();

        verifyNoInteractions(pgVectorJdbc);
    }

    @Test
    @DisplayName("同分按文档 id 升序，先排序再截断")
    void tiesAreBrokenByIdAndTruncated() {
        stubRows(
                new Row("b", "高血压", metadata(TENANT, DEPT, PATIENT)),
                new Row("a", "高血压", metadata(TENANT, DEPT, PATIENT)));

        List<Document> result = keywordSearch.search(patientQuery("高血压"), 1);

        assertThat(result).extracting(Document::getId).containsExactly("a");
    }

    @Test
    @DisplayName("没有 id 的行被跳过")
    void rowWithoutIdIsSkipped() {
        stubRows(new Row(null, "高血压", metadata(TENANT, DEPT, PATIENT)));

        assertThat(keywordSearch.search(patientQuery("高血压"), 5)).isEmpty();
    }

    @Test
    @DisplayName("元数据 JSON 损坏时显式失败，而不是丢掉隔离标签")
    void malformedMetadataFailsLoudly() {
        stubRows(new Row("d1", "高血压", "{not-json"));

        assertThatIllegalStateException()
                .isThrownBy(() -> keywordSearch.search(patientQuery("高血压"), 5))
                .withMessageContaining("malformed metadata");
    }

    @Test
    @DisplayName("边界：null query、非法 topK 一律拒绝")
    void invalidArgumentsAreRefused() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> keywordSearch.search(null, 5))
                .withMessageContaining("query");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> keywordSearch.search(patientQuery("高血压"), 0))
                .withMessageContaining("topK");
    }

    @Test
    @DisplayName("构造器拒绝 null 依赖")
    void constructorRejectsNulls() {
        MedPgVectorProperties properties = new MedPgVectorProperties();

        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MedPgVectorKeywordSearch(null, properties))
                .withMessageContaining("pgVectorJdbc");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MedPgVectorKeywordSearch(pgVectorJdbc, null))
                .withMessageContaining("properties");
    }
}
