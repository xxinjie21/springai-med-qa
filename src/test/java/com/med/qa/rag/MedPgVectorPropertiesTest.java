package com.med.qa.rag;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * pgvector 配置的边界：默认值、维度上限、标识符安全。
 *
 * <p>表名和 schema 会拼进 SQL，必须按标识符白名单校验，不能接受任意字符串。</p>
 */
class MedPgVectorPropertiesTest {

    @Test
    @DisplayName("默认值：维度 1536、Top-K 4、表名 med_document_vector")
    void defaults() {
        MedPgVectorProperties properties = new MedPgVectorProperties();

        assertThat(properties.getDimension()).isEqualTo(1536);
        assertThat(properties.getTopK()).isEqualTo(4);
        assertThat(properties.getTableName()).isEqualTo("med_document_vector");
        assertThat(properties.getSchemaName()).isEqualTo("public");
        assertThat(properties.getPoolSize()).isEqualTo(4);
        assertThat(properties.isInitializeSchema()).isTrue();
    }

    @Test
    @DisplayName("维度边界：[1, 2000] 合法（HNSW 索引上限），越界报错")
    void dimensionIsValidated() {
        MedPgVectorProperties properties = new MedPgVectorProperties();

        properties.setDimension(1);
        properties.setDimension(2000);
        assertThat(properties.getDimension()).isEqualTo(2000);

        assertThatIllegalArgumentException().isThrownBy(() -> properties.setDimension(0));
        assertThatIllegalArgumentException().isThrownBy(() -> properties.setDimension(2001));
    }

    @Test
    @DisplayName("Top-K 边界：[1, 100] 合法")
    void topKIsValidated() {
        MedPgVectorProperties properties = new MedPgVectorProperties();

        properties.setTopK(1);
        properties.setTopK(100);
        assertThatIllegalArgumentException().isThrownBy(() -> properties.setTopK(0));
        assertThatIllegalArgumentException().isThrownBy(() -> properties.setTopK(101));
    }

    @Test
    @DisplayName("表名/schema 只接受 SQL 标识符，注入串被拒绝")
    void identifiersAreValidated() {
        MedPgVectorProperties properties = new MedPgVectorProperties();

        properties.setTableName("med_doc_2");
        properties.setSchemaName("rag");
        assertThat(properties.getTableName()).isEqualTo("med_doc_2");
        assertThat(properties.getSchemaName()).isEqualTo("rag");

        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties.setTableName("x; DROP TABLE users"));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties.setTableName("1abc"));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties.setSchemaName(" "));
    }

    @Test
    @DisplayName("连接串、连接池、超时都必须有效")
    void connectionSettingsAreValidated() {
        MedPgVectorProperties properties = new MedPgVectorProperties();

        assertThatIllegalArgumentException().isThrownBy(() -> properties.setUrl(" "));
        assertThatIllegalArgumentException().isThrownBy(() -> properties.setPoolSize(0));
        assertThatIllegalArgumentException().isThrownBy(() -> properties.setConnectionTimeoutMs(0));

        properties.setUrl("jdbc:postgresql://localhost:5433/med_vector");
        properties.setPoolSize(2);
        properties.setConnectionTimeoutMs(3000);
        assertThat(properties.getUrl()).startsWith("jdbc:postgresql:");
    }
}
