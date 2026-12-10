package com.med.qa.rag;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 混合检索（稠密召回 + 词法重排）的开关与参数。
 *
 * <p>绑定 {@code med.rag.hybrid.*}。默认关闭：打开前系统行为与纯向量检索完全一致，
 * 便于用评估集证明收益后再上线。</p>
 */
@Component
@ConfigurationProperties(prefix = MedHybridProperties.PREFIX)
public class MedHybridProperties {

    /** 配置前缀。 */
    public static final String PREFIX = "med.rag.hybrid";

    /** RRF 平滑常数上限，防止误配置成天文数字。 */
    public static final int K_LIMIT = 1000;

    private boolean enabled = false;

    private int k = 60;

    /**
     * 是否启用词法重排融合。
     *
     * @return {@code true} 表示启用
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * 设置是否启用。
     *
     * @param enabled 开关
     */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * RRF 平滑常数。
     *
     * @return 常数，始终在 {@code [1, K_LIMIT]}
     */
    public int getK() {
        return k;
    }

    /**
     * 设置 RRF 平滑常数。
     *
     * @param k 常数，必须在 {@code [1, K_LIMIT]}
     * @throws IllegalArgumentException 超出范围
     */
    public void setK(int k) {
        if (k < 1 || k > K_LIMIT) {
            throw new IllegalArgumentException(
                    PREFIX + ".k must be between 1 and " + K_LIMIT + " but is " + k);
        }
        this.k = k;
    }

    @Override
    public String toString() {
        return "MedHybridProperties{enabled=" + enabled + ", k=" + k + '}';
    }
}
