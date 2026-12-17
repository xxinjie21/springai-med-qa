package com.med.qa.rag;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 混合检索（稠密向量召回 + 关键词召回，RRF 融合）的开关与参数。
 *
 * <p>绑定 {@code med.retrieval.hybrid.*}。默认开启：关键词通道不可用（数据库连不上、
 * 语料没有词法命中）时检索会自动退回纯向量结果，因此开启不会让一次问诊失败；
 * {@code enabled=false} 则完全不走关键词通道，用于评估基线。</p>
 */
@Component
@ConfigurationProperties(prefix = MedHybridProperties.PREFIX)
public class MedHybridProperties {

    /** 配置前缀。 */
    public static final String PREFIX = "med.retrieval.hybrid";

    /** RRF 平滑常数上限，防止误配置成天文数字。 */
    public static final int K_LIMIT = 1000;

    private boolean enabled = true;

    private int rrfK = 60;

    /**
     * 是否启用混合检索。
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
    public int getRrfK() {
        return rrfK;
    }

    /**
     * 设置 RRF 平滑常数。
     *
     * @param rrfK 常数，必须在 {@code [1, K_LIMIT]}
     * @throws IllegalArgumentException 超出范围
     */
    public void setRrfK(int rrfK) {
        if (rrfK < 1 || rrfK > K_LIMIT) {
            throw new IllegalArgumentException(
                    PREFIX + ".rrf-k must be between 1 and " + K_LIMIT + " but is " + rrfK);
        }
        this.rrfK = rrfK;
    }

    @Override
    public String toString() {
        return "MedHybridProperties{enabled=" + enabled + ", rrfK=" + rrfK + '}';
    }
}
