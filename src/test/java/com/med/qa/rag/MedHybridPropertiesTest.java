package com.med.qa.rag;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * {@link MedHybridProperties} 的边界测试。
 *
 * <p>默认必须开启且 rrf-k=60：开启是产品默认，关键词通道不可用时检索会自动回退；
 * rrf-k 的上下界必须在启动期就报错。</p>
 */
class MedHybridPropertiesTest {

    @Test
    @DisplayName("默认开启，rrf-k=60")
    void defaults() {
        MedHybridProperties properties = new MedHybridProperties();

        assertThat(properties.isEnabled()).isTrue();
        assertThat(properties.getRrfK()).isEqualTo(60);
        assertThat(properties.toString()).contains("enabled=true").contains("rrfK=60");
    }

    @Test
    @DisplayName("配置前缀是 med.retrieval.hybrid")
    void prefixIsStable() {
        assertThat(MedHybridProperties.PREFIX).isEqualTo("med.retrieval.hybrid");
    }

    @Test
    @DisplayName("rrf-k 的边界：[1, 1000] 内合法，越界报错")
    void rrfKIsValidated() {
        MedHybridProperties properties = new MedHybridProperties();

        properties.setRrfK(1);
        assertThat(properties.getRrfK()).isEqualTo(1);
        properties.setRrfK(1000);
        assertThat(properties.getRrfK()).isEqualTo(1000);

        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties.setRrfK(0))
                .withMessageContaining("rrf-k must be between");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties.setRrfK(1001))
                .withMessageContaining("rrf-k must be between");
    }

    @Test
    @DisplayName("开关可以关闭")
    void enabledCanBeTurnedOff() {
        MedHybridProperties properties = new MedHybridProperties();

        properties.setEnabled(false);

        assertThat(properties.isEnabled()).isFalse();
    }
}
