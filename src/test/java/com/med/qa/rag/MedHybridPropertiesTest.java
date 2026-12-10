package com.med.qa.rag;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * {@link MedHybridProperties} 的边界测试。
 *
 * <p>默认必须关闭：没配置时行为要与纯向量检索一致；k 的上下界必须在启动期就报错。</p>
 */
class MedHybridPropertiesTest {

    @Test
    @DisplayName("默认为关闭，k=60")
    void defaults() {
        MedHybridProperties properties = new MedHybridProperties();

        assertThat(properties.isEnabled()).isFalse();
        assertThat(properties.getK()).isEqualTo(60);
        assertThat(properties.toString()).contains("enabled=false").contains("k=60");
    }

    @Test
    @DisplayName("k 的边界：[1, 1000] 内合法，越界报错")
    void kIsValidated() {
        MedHybridProperties properties = new MedHybridProperties();

        properties.setK(1);
        assertThat(properties.getK()).isEqualTo(1);
        properties.setK(1000);
        assertThat(properties.getK()).isEqualTo(1000);

        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties.setK(0))
                .withMessageContaining("k must be between");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties.setK(1001))
                .withMessageContaining("k must be between");
    }
}
