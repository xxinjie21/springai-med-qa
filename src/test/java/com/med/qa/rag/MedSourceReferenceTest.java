package com.med.qa.rag;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link MedSourceReference} 的单元测试：文档到来源引用的映射、去重顺序与 JSON 形状。
 *
 * <p>不接触任何中间件，{@link Document} 直接构造。</p>
 */
@DisplayName("MedSourceReference")
class MedSourceReferenceTest {

    private static Document document(String id, String text, Map<String, Object> metadata) {
        return Document.builder().id(id).text(text).metadata(metadata).score(0.75d).build();
    }

    @Nested
    @DisplayName("单篇映射")
    class SingleDocument {

        @Test
        @DisplayName("携带 id、标题、来源、分数与截断片段")
        void mapsEveryField() {
            Document document = document("doc-1", "  高血压患者应限制钠盐摄入。  ",
                    Map.of("title", "高血压诊疗指南", "source", "内科手册"));

            MedSourceReference reference = MedSourceReference.from(document);

            assertThat(reference.id()).isEqualTo("doc-1");
            assertThat(reference.title()).isEqualTo("高血压诊疗指南");
            assertThat(reference.source()).isEqualTo("内科手册");
            assertThat(reference.score()).isEqualTo(0.75d);
            assertThat(reference.snippet()).isEqualTo("高血压患者应限制钠盐摄入。");
        }

        @Test
        @DisplayName("缺少标题/来源元数据时对应字段为 null")
        void missingMetadataStaysNull() {
            MedSourceReference reference = MedSourceReference.from(document("doc-2", "正文", Map.of()));

            assertThat(reference.title()).isNull();
            assertThat(reference.source()).isNull();
        }

        @Test
        @DisplayName("空白元数据与空白正文不产生空字符串字段")
        void blankValuesStayNull() {
            MedSourceReference reference = MedSourceReference.from(
                    document("doc-3", "   ", Map.of("title", "  ", "source", "")));

            assertThat(reference.title()).isNull();
            assertThat(reference.source()).isNull();
            assertThat(reference.snippet()).isNull();
        }

        @Test
        @DisplayName("超过 160 个码点的正文截断并加省略号，且不切开代理对")
        void truncatesLongTextAtCodePointBoundary() {
            String longText = "😀".repeat(200);

            MedSourceReference reference = MedSourceReference.from(document("doc-4", longText, Map.of()));

            assertThat(reference.snippet()).endsWith("…");
            assertThat(reference.snippet().codePointCount(0, reference.snippet().length())).isEqualTo(161);
        }

        @Test
        @DisplayName("id 为空白的文档被拒绝")
        void rejectsBlankId() {
            assertThatThrownBy(() -> new MedSourceReference(" ", null, null, null, null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> MedSourceReference.from((Document) null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    @DisplayName("列表映射")
    class DocumentList {

        @Test
        @DisplayName("按 id 去重并保留第一次出现的顺序")
        void deduplicatesAndPreservesOrder() {
            Document first = document("doc-a", "甲", Map.of());
            Document second = document("doc-b", "乙", Map.of());

            List<MedSourceReference> references =
                    MedSourceReference.from(List.of(second, first, second));

            assertThat(references).extracting(MedSourceReference::id).containsExactly("doc-b", "doc-a");
        }

        @Test
        @DisplayName("跳过 null 文档与空白 id，其余一篇不少")
        void skipsUnusableEntries() {
            Document good = document("doc-a", "甲", Map.of());
            Document blankId = org.mockito.Mockito.mock(Document.class);
            org.mockito.Mockito.when(blankId.getId()).thenReturn(" ");

            List<MedSourceReference> references =
                    MedSourceReference.from(Arrays.asList(good, null, blankId));

            assertThat(references).extracting(MedSourceReference::id).containsExactly("doc-a");
        }

        @Test
        @DisplayName("null 与空列表映射为空列表")
        void emptyInputYieldsEmptyList() {
            assertThat(MedSourceReference.from((List<Document>) null)).isEmpty();
            assertThat(MedSourceReference.from(List.of())).isEmpty();
        }
    }

    @Nested
    @DisplayName("JSON 形状")
    class Json {

        @Test
        @DisplayName("为 null 的字段不写入 JSON")
        void omitsNullFields() throws Exception {
            MedSourceReference reference = new MedSourceReference("doc-1", "标题", null, null, "片段");

            String json = new ObjectMapper().writeValueAsString(reference);

            assertThat(json).contains("\"id\":\"doc-1\"").contains("\"title\":\"标题\"")
                    .contains("\"snippet\":\"片段\"")
                    .doesNotContain("source").doesNotContain("score");
        }
    }
}
