/**
 * 后台维护作业的运行时账本。
 *
 * <p>这个包存在的原因是一个结构性盲点，而不是缺了某个功能。四个维护作业
 * （{@code MedSessionRetentionScheduler}、{@code MedSessionArchiveExportScheduler}、
 * {@code MedSessionPurgeScheduler}、{@code MedSessionReclaimScheduler}）各自都写着同一句话
 * ——「停摆的作业和一家无事可清的医院看起来一模一样」——而它们各自给出的答案都是<em>只在作业运行时</em>
 * 才触发的告警。从不运行的作业什么都不会发，所以这句话对每一个作业都成立。</p>
 *
 * <p>{@link com.med.qa.job.MedJobRunLedger} 用「发布数据缺失」而不是「发布事件」来补上这个洞：
 * 每个作业一个单调刷新的「最后一次尝试」时间戳、一个「最后一次完成」时间戳、部署为作业配置的间隔，
 * 以及按结局拆分的运行计数。{@code deploy/prometheus/med-qa-alerts.yml} 里的规则随后对这些时间戳的
 * <em>陈旧程度</em> 告警——这是作业本身消失后仍然存在的唯一一类信号。</p>
 *
 * <p>{@link com.med.qa.job.MedColdStoreMetrics}（D54）回答账本回答不了的问题：不是「作业还活着吗」，
 * 而是「作业跟得上吗」。账本和每个作业专属告警都只描述单次运行，所以一个越来越落后的回收作业与一个
 * 正常回收孤儿副本的作业看起来完全相同。冷库行数、最旧行的年龄、以及上一次允许删除的运行留下的孤儿
 * 积压，被发布为 {@code med_qa_cold_store_*} gauge，{@code MedQaColdStoreBacklogGrowing} 则拿积压
 * 与自身比较。两个组件都只读元数据——冷表的聚合，绝不读载荷。</p>
 *
 * <p>两条边界是刻意写下而不是偶然形成的：</p>
 *
 * <ul>
 *   <li>告警监控器（{@code MedStorageAlertMonitor}）<em>没有</em> 注册。它的存活是个先有鸡还是先有蛋
 *       的问题——告警链无法报告自己的生产者已死——由进程级的 {@code MedQaTargetDown} 规则覆盖；</li>
 *   <li>两个组件都没有开关。账本是「作业没跑」的唯一证据，而冷库 gauge 在第一次测量时懒注册，
 *       所以作业全关的部署什么都不发布，而不是发布一个零——「故意关闭」是运维决策，不该告警。</li>
 * </ul>
 *
 * <p>一切都建立在维护良好的组件上：指标用 Micrometer，时间用 {@code java.time}。
 * 不手写任何指标注册表、直方图或计时器。</p>
 */
package com.med.qa.job;
