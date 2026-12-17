/**
 * 应用自身的业务与模型调用指标。
 *
 * <p>这里的计量全部通过 Micrometer 的 {@code MeterRegistry} 发布，最终由
 * {@code /actuator/prometheus} 暴露。标签只使用有限的枚举值（调用形态、结局、token 类型），
 * 问题文本、会话、租户、患者等无界维度一律不进入标签，避免序列基数失控。</p>
 */
package com.med.qa.metrics;
