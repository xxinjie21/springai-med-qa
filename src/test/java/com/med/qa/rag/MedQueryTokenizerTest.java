package com.med.qa.rag;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * {@link MedQueryTokenizer} 的单元测试。
 *
 * <p>分词是关键词通道的唯一文本处理：中文二元组、拉丁词小写、标点分隔、去重保序。</p>
 */
class MedQueryTokenizerTest {

    @Test
    @DisplayName("中文切字符二元组，单字保留单字")
    void cjkBigrams() {
        assertThat(MedQueryTokenizer.tokenize("高血压")).containsExactly("高血", "血压");
        assertThat(MedQueryTokenizer.tokenize("血")).containsExactly("血");
    }

    @Test
    @DisplayName("拉丁词转小写，字母数字连成一个词")
    void latinWordsAreLowercased() {
        assertThat(MedQueryTokenizer.tokenize("Chest PAIN 2")).containsExactly("chest", "pain", "2");
    }

    @Test
    @DisplayName("标点与空白只是分隔符，重复词只保留一次")
    void punctuationSeparatesAndDuplicatesCollapse() {
        assertThat(MedQueryTokenizer.tokenize("高血压，高血压；chest-pain"))
                .containsExactly("高血", "血压", "chest", "pain");
    }

    @Test
    @DisplayName("空文本切成空集合")
    void blankTextYieldsNothing() {
        assertThat(MedQueryTokenizer.tokenize("")).isEmpty();
        assertThat(MedQueryTokenizer.tokenize("  ，。 ")).isEmpty();
    }

    @Test
    @DisplayName("null 文本是编程错误")
    void nullTextIsRejected() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> MedQueryTokenizer.tokenize(null))
                .withMessageContaining("text");
    }
}
