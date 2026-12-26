# springai-med-qa

<div align="center">

[![CI](https://github.com/xxinjie21/springai-med-qa/actions/workflows/ci.yml/badge.svg)](https://github.com/xxinjie21/springai-med-qa/actions/workflows/ci.yml)
[![Docker Publish](https://github.com/xxinjie21/springai-med-qa/actions/workflows/docker-publish.yml/badge.svg)](https://github.com/xxinjie21/springai-med-qa/actions/workflows/docker-publish.yml)
[![GHCR](https://img.shields.io/badge/ghcr.io-springai--med--qa-blue?logo=docker)](https://github.com/xxinjie21/springai-med-qa/pkgs/container/springai-med-qa)
[![Java](https://img.shields.io/badge/Java-21-orange?logo=openjdk)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.1-brightgreen?logo=springboot)](https://spring.io/projects/spring-boot)
[![Spring AI](https://img.shields.io/badge/Spring%20AI-2.0.1-6bd33a?logo=spring)](https://spring.io/projects/spring-ai)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1?logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![pgvector](https://img.shields.io/badge/pgvector-HNSW%20%2F%20COSINE-336791)](https://github.com/pgvector/pgvector)
[![Python](https://img.shields.io/badge/Python-medmemory%20companion-3776AB?logo=python&logoColor=white)](https://github.com/xxinjie21/medmemory)
[![Vue](https://img.shields.io/badge/Vue-3-4FC08D?logo=vuedotjs&logoColor=white)](https://vuejs.org/)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](./LICENSE)

基于 **Spring Boot 4.1.1 + Spring AI 2.0.1 + Java 21** 的医院级 AI 问诊后端：SSE 流式问答、带租户/科室/患者隔离的混合 RAG 检索、分布式会话记忆、MCP 工具与完整的运维观测。

[English](./README.en.md) ｜ **简体中文**

</div>

> 医疗 AI 知识问答 + 分布式会话记忆存储的「前端业务系统」。会话存储规范、字段定义、序列化协议与
> [`medmemory`](https://github.com/xxinjie21/medmemory)（Python 底层中间件）严格对齐，
> 两仓库数据可互读互迁，但代码完全独立、零依赖。

---

## 亮点

- **2,096 个测试全绿**：当前 `./mvnw verify` 实测 `Tests run: 2096, Failures: 0, Errors: 0, Skipped: 35`（35 个为需要 Docker 的 Testcontainers 集成用例）；JaCoCo 门禁要求指令 ≥ 90%、分支 ≥ 80%、行 ≥ 90%（实测 95.12% / 86.41% / 95.72%）。
- **检索质量可量化、会失败**：252 例冻结 golden set（`version` 3）+ 聚合门禁 `mean recall / MRR / mean NDCG@10 ≥ 0.99`，离线与真实 PostgreSQL + pgvector 集成评测跑同一份集合；当前离线结果三项均为 1.0。
- **混合检索（稠密向量 + 关键词通道 + RRF）**：默认开启，RRF `k=60`，关键词通道失败或无命中时自动退回纯向量；在带干扰文档的离线评估中，252 例的 NDCG@10 从 0.9714 提升到 0.9941（MRR 0.9680 → 0.9949）。
- **引用接地**：SSE 在首个 `message` 之前发送一次 `sources` 事件，内容就是被 `QuestionAnswerAdvisor` 拼进提示词的那批文档（`id` / `title` / `source` / `score` / `snippet`），不重复检索、不与实际证据不一致。
- **MCP Server 3 个工具**：`med_search_knowledge`、`med_get_session_record`、`med_list_patient_sessions`；默认关闭，HTTP 传输复用 API Key 认证，stdio 无认证主体时 fail closed。
- **可观测**：LLM 指标 `med_qa_llm_request_duration_seconds` / `med_qa_llm_tokens_total` / `med_qa_llm_usage_missing_total`；后台作业运行账本与停摆告警；冷库规模指标；Prometheus 规则与 Alertmanager 路由见 [`deploy/`](./deploy)。
- **会话生命周期治理**：陈旧会话自动归档、冷归档导出与校验和认证、热分表清理、误归档搬回、孤儿冷副本回收、审计日志保留裁剪；五个后台作业默认全部关闭且 `dry-run=true`。

---

## 目录

- [亮点](#亮点)
- [核心定位](#核心定位)
- [架构图](#架构图)
- [技术栈与组件选型](#技术栈与组件选型)
- [模块结构](#模块结构)
- [统一存储对接规范](#统一存储对接规范)
- [API 一览](#api-一览)
- [RAG 管线](#rag-管线)
- [MCP 工具](#mcp-工具)
- [会话生命周期与后台作业](#会话生命周期与后台作业)
- [错误码](#错误码)
- [环境变量](#环境变量)
- [快速开始](#快速开始)
- [测试与覆盖率](#测试与覆盖率)
- [指标与告警](#指标与告警)
- [CI/CD](#cicd)
- [部署](#部署)
- [设计取舍与已知限制](#设计取舍与已知限制)
- [迭代进度](#迭代进度)
- [License](#license)

---

## 核心定位

| 维度 | 说明 |
|---|---|
| 角色 | AI 问诊问答后端（面向患者 / 医生的工作系统），附带 `web/` 聊天端与 MCP Server |
| 存储底座 | 统一医疗会话存储规范（Redis 键、MySQL 16 分表、Protobuf），与 [`medmemory`](https://github.com/xxinjie21/medmemory) 互通 |
| 能力 | SSE 流式问诊与引用来源、混合 RAG 检索、患者归属与科室权限、操作审计、隐私脱敏、限流 |
| 运维能力 | Actuator 健康探针、Prometheus 指标、告警推送、后台作业运行账本、冷热分层治理 |
| 技术路线 | **全面使用成熟商业 / 主流开源组件**，不重复造底层轮子；只写业务集成与必要守卫 |

---

## 架构图

```mermaid
flowchart TB
    subgraph Callers["调用方"]
        WEBUI["Vue 3 聊天端<br/>web/"]
        API["患者 / 医生工作台<br/>Swagger UI"]
        MCPC["MCP 客户端 / Agent"]
    end

    subgraph App["springai-med-qa（Spring Boot 4.1.1 / Java 21）"]
        FILTER["ApiKeyAuthFilter<br/>X-API-Key 认证"]
        INTERCEPTOR["DeptScopeInterceptor<br/>@RequireDept 科室权限"]
        RATELIMIT["RateLimitAspect<br/>Redisson RRateLimiter"]
        AUDIT["AuditAspect<br/>@MedAudit 审计"]
        CTRL["Controller 层<br/>Chat / Session / RagAdmin / AuditLog"]
        MCP["MCP 层<br/>MedMcpTools（默认关闭）"]
        SVC["Service 层<br/>ChatStreamService / MedChatSessionService<br/>MedTranscriptService / 后台作业"]
        MEM["Memory 层<br/>MedChatMemoryRepository（双层读写）"]
        RAG["RAG 层<br/>MedRetrievalService / MedLexicalFusion(RRF)<br/>MedRagAdvisorFactory"]
        METRICS["指标与告警<br/>MedChatModelMetrics / MedJobRunLedger<br/>MedColdStoreMetrics / alert"]
    end

    subgraph AI["Spring AI 2.0.1"]
        CC["ChatClient + QuestionAnswerAdvisor<br/>+ MedSourceCapturingAdvisor"]
        EM["EmbeddingModel<br/>OpenAI 兼容"]
        VS["PgVectorStore<br/>HNSW / COSINE"]
        CM["MessageWindowChatMemory"]
    end

    subgraph Store["存储"]
        REDIS[("Redis 7<br/>med:chat:{tenant}:{dept}:{session}<br/>缓存 / 锁 / 限流 / 告警去重")]
        PG[("PostgreSQL 16 + pgvector<br/>med_document_vector")]
        MYSQL[("MySQL 8<br/>ShardingSphere-JDBC<br/>med_message_{0..15}<br/>med_session / med_audit_log / 冷表")]
    end

    LLM["外部 LLM / Embedding 网关<br/>OpenAI 兼容 API"]
    PROM["Prometheus / Alertmanager"]

    WEBUI --> FILTER
    API --> FILTER
    MCPC --> FILTER
    FILTER --> INTERCEPTOR --> RATELIMIT --> AUDIT --> CTRL
    FILTER --> MCP
    MCP --> SVC
    CTRL --> SVC
    SVC --> CC
    SVC --> MEM
    CC --> CM --> MEM
    CC --> RAG
    RAG --> VS
    RAG --> EM --> LLM
    RAG -->|"关键词通道：SQL + 词覆盖打分"| PG
    CC -. 流式 SSE .-> LLM
    MEM --> REDIS
    MEM --> MYSQL
    VS --> PG
    METRICS -. /actuator/prometheus .-> PROM
```

**请求链路要点**

1. 认证（`ApiKeyAuthFilter`）→ 科室权限（`@RequireDept`）→ 限流（`@RateLimit`）→ 审计（`@MedAudit`），四道横切关注点全部由框架机制（Filter / HandlerInterceptor / AOP）承载；
2. 问诊走 `ChatClient` + `QuestionAnswerAdvisor`，上下文由 `MessageWindowChatMemory` 提供，短期记忆经 `MedChatMemoryRepository` 落到「Redis 窗口 + MySQL 分表」双层存储；
3. RAG 先由官方 `PgVectorStore` 做带 `tenant_id / dept_id / patient_id` 过滤的向量检索，再可选地融合关键词通道（RRF）；不会通过解析问题或文档正文来决定可见范围；
4. MySQL 是真相源，Redis 是有界缓存窗口；缓存读失败降级为 miss（回源 MySQL），缓存写 / 删失败上抛；
5. 流式问诊的 tenant / dept / patient 只取自认证身份（`MedPrincipal`），请求体里的同名字段只是可选的一致性声明。

---

## 技术栈与组件选型

| 能力 | 组件 | 说明 |
|---|---|---|
| 基础框架 | Spring Boot 4.1.1 | Web / IoC / AOP / 优雅停机 |
| AI 调用与流式 | Spring AI 2.0.1 | `ChatClient`、SSE 流式、`EmbeddingModel`、`QuestionAnswerAdvisor` |
| 向量存储与 RAG | Spring AI `PgVectorStore` + 自建关键词通道 + RRF | PostgreSQL 16 + pgvector，HNSW + COSINE；元数据 JSONPath 过滤 |
| MySQL 分表 | ShardingSphere-JDBC 5.5.2 | 仅自写 `crc32(session_id) % 16` 分片算法插件，路由交给框架 |
| 分布式锁 / 限流 | Redisson 3.45.1（`RLock` / `RRateLimiter`） | 会话并发锁（看门狗续期）、注解式限流、告警去重 |
| ORM / 迁移 | MyBatis Spring Boot Starter 4.0.0 + Flyway | 数据访问与版本化建表（V1–V7） |
| 序列化 | Protobuf 4.29.3 | 跨语言统一会话协议，二进制落库 |
| 脱敏 | Hutool `DesensitizedUtil` 5.8.37 | 身份证 / 手机号 / 病历号字段掩码（Jackson 注解触发） |
| 接口文档 | SpringDoc OpenAPI 2.8.5 | Swagger UI，chat / session / rag 三组分组 |
| MCP Server | Spring AI MCP server webmvc starter 2.0.1 | `@McpTool` 注解声明，复用现有端口 |
| 健康检查 | Spring Boot Actuator | `/actuator/health`（含 MySQL/Redis 分组件探针）+ `/actuator/info` 版本矩阵，K8s liveness/readiness 探针组 |
| 指标与告警 | Micrometer + Prometheus + Alertmanager | `/actuator/prometheus` 抓取端点；`com.med.qa.alert` 推送告警（日志 + `med_qa_alert_total`），规则与路由见 `deploy/` |
| 聊天前端 | Vue 3 + Vite | `web/` 最小聊天界面，对接 SSE 与 `sources` 事件 |
| 测试 | JUnit 5 + Mockito + H2 + Testcontainers 1.21.4 | 单测离线全绿；集成测试在无 Docker 时自动跳过 |
| 覆盖率 | JaCoCo 0.8.13 | 绑定 `verify` 阶段，报告上传为 CI 产物；`check` 门禁低于阈值即构建失败 |

---

## 模块结构

```
src/main/java/com/med/qa/
├── common/            # 统一响应 ApiResult/PageResult、ErrorCode/BizException、全局异常处理
│   └── ratelimit/     # @RateLimit 注解 + Redisson RRateLimiter 切面
├── config/            # Redis/Redisson/VectorStore/Embedding/ChatMemory/Security/OpenAPI 等装配
├── domain/            # 实体 ChatMessageDO/ChatSessionDO/AuditLogDO + RoleType/SessionStatus/AuditOutcome
├── job/               # 后台作业运行账本 MedJobRunLedger + 冷库规模指标 MedColdStoreMetrics
├── memory/            # 官方 ChatMemory 仓储桥接 + 双层读写 + 缓存 + 锁 + 分片算法 + Protobuf 编解码
├── metrics/           # MedChatModelMetrics：LLM 耗时与 token 指标
├── rag/               # 文档入库、标签过滤检索、关键词通道、RRF 融合、引用捕获、金标评测
├── mapper/            # MyBatis Mapper（走 ShardingSphere 数据源）+ TypeHandler
├── service/           # 问诊流、会话生命周期、冷归档/清理/搬回/回收、轨迹读取、审计
├── security/          # ApiKeyAuthFilter、PatientAccessGuard、RequestIdentityGuard、@RequireDept
├── audit/             # @MedAudit 注解 + AOP 切面 + 审计落库
├── privacy/           # @Desensitize 注解 + Jackson 序列化器 + MaskType
├── actuator/          # MedStorageHealthIndicator（MySQL/Redis 探针）+ MedComponentInfoContributor（版本矩阵）
├── alert/             # 告警链路：存储监控 → 策略/去重 → 日志 + Micrometer 双 sink
├── mcp/               # MedMcpTools：知识检索与会诊记录查询共 3 个 MCP 工具
├── controller/        # REST / SSE 接口层 + DTO
└── MedQaApplication.java

src/main/resources/
├── application.yml             # 公共配置（含全部环境变量占位符）
├── application-dev.yml / -prod.yml
├── sharding/med-sharding.yaml  # ShardingSphere 分片规则（SHARDING + SINGLE）
├── mapper/*.xml                # MyBatis SQL
├── db/migration/               # Flyway V1–V7 建表与索引脚本
└── META-INF/services/...       # 分片算法 SPI 注册

web/                            # Vue 3 + Vite 聊天端（npm run dev / build），说明见 web/README.md
docs/                           # 部署手册（DEPLOYMENT.md）、RAG 检索评估说明（评测.md）
docker/mysql/init/              # Compose MySQL 初始化脚本（建库 + 最小权限账号）
deploy/prometheus/              # Prometheus 抓取配置 + 告警规则
deploy/alertmanager/            # Alertmanager 路由与抑制规则
scripts/verify-docker-build.sh  # 真实镜像构建验证
```

---

## 统一存储对接规范

| 项 | 规则 |
|---|---|
| Redis 键 | `med:chat:{tenant}:{dept}:{session}` |
| MySQL 分表 | `med_message_{crc32(session_id) % 16}`（共 16 张表） |
| 消息字段 | `message_id(UUIDv7)` / `session_id` / `tenant_id` / `dept_id` / `patient_id` / `role` / `content` / `token_count` / `masked` / `created_at(epoch millis)` / `metadata` |
| 角色枚举 | `PATIENT=0` / `DOCTOR=1` / `ASSISTANT=2` / `SYSTEM=3` |
| 序列化 | Protobuf（`med_session.proto`，跨语言统一协议）落库；API 层 DTO 用 JSON |

由此保证：本服务与 [`medmemory`](https://github.com/xxinjie21/medmemory) 写入的会话数据可互读互迁，字段、键、分表路由、编码完全一致。

---

## API 一览

除 `/actuator/**`（健康检查与指标）外，其余业务接口均需请求头 `X-API-Key`（默认，可由 `MED_SECURITY_HEADER` 覆盖）。
Swagger UI：`http://localhost:8080/swagger-ui.html` ｜ OpenAPI 文档：`/v3/api-docs`。

| 方法 | 路径 | 说明 | 备注 |
|---|---|---|---|
| `POST` | `/api/chat/stream` | SSE 流式问诊（`text/event-stream`） | `@RateLimit` + 身份取自 API Key（D41） |
| `POST` | `/api/sessions` | 创建问诊会话 | `@RateLimit` |
| `GET` | `/api/sessions/{sessionId}` | 查询单个会话 | 患者仅可查本人 |
| `POST` | `/api/sessions/{sessionId}/close` | 关闭会话（幂等） | |
| `POST` | `/api/sessions/{sessionId}/archive` | 归档会话（幂等） | 归档后不可再关闭 |
| `POST` | `/api/sessions/{sessionId}/restore` | 搬回误归档的会话 | 需要活副本仍在（热行未被回收），会撤销导出认证（D51） |
| `GET` | `/api/sessions/{sessionId}/transcript` | 读取会话轨迹（热表 / 冷副本） | 响应给出 `source`（`HOT` / `COLD`）与规范摘要（D49） |
| `GET` | `/api/sessions` | 会话分页列表 | `tenantId` / `deptId` / `patientId` / `page` / `size` |
| `POST` | `/api/rag/documents/ingest` | 医疗文档批量入库 | `@RateLimit`，仅 STAFF；身份取自 API Key（D42） |
| `POST` | `/api/rag/documents/delete` | 按隔离 scope 删除 | 仅 STAFF；部门级删除需 `confirmDepartmentWide=true`（D42） |
| `POST` | `/api/rag/documents/search` | 标签隔离检索预览 | 仅 STAFF；透传 `topK` / `threshold` / `includeShared`（D42） |
| `GET` | `/api/audit/logs` | 审计轨迹查阅（分页） | 仅 STAFF；可选 `operatorId` / `action` / `outcome` 与半开时间窗 `[createdFrom, createdTo)`；查阅本身留痕（D56） |
| `GET` | `/actuator/health` | 健康检查 | 容器 / 编排探针 |
| `GET` | `/actuator/prometheus` | Prometheus 指标 | 监控栈抓取端点 |

统一响应体：

```json
{ "code": 0, "message": "success", "data": { } }
```

科室级文档的 `patient_id` 使用保留值 `__shared__`；患者检索时过滤表达式为
`patient_id IN [patient, __shared__]`，租户与科室为等值 AND 条件。

#### 标签值与 JSONPath 过滤（D36）

pgvector 的元数据过滤由官方 `PgVectorFilterExpressionConverter` 生成 JSONPath 谓词
（`$.tenant_id == "..."`），再由 `PgVectorStore` 拼进
`metadata::jsonb @@ '...'::jsonpath` 的 SQL。连字符、点号在 JSONPath 字符串里没有特殊含义，
因此 `MedRetrievalFilters` **原样**传值，不做反斜杠转义：转义只会让比较值与索引里的原始标识符
不一致，静默丢文档。

| 场景 | 处理 |
|---|---|
| 等值过滤 `tenant_id == tenant-rag-a` | 原样写入谓词，PostgreSQL 按 JSON 字符串等值比较 |
| `IN` 过滤 `patient_id IN [patient-rag-1, __shared__]` | 展开成等值析取，两个值都保留 |

`'`、`"`、`\` 是这条管道的边界：官方 store 把谓词直接拼进 SQL 字符串字面量，单引号会截断 SQL，
双引号会截断 JSONPath 字面量。`MedDocumentScope.requireTag` 因此在 scope 创建时拒绝它们，
而不是让查询静默匹配不到（或执行另一条 SQL）。

#### 流式事件格式

`POST /api/chat/stream` 的响应是 `text/event-stream`，每个事件由 `event:` 行给出事件名、`data:` 行
给出载荷：

| 事件 | 载荷 | 何时发送 |
|---|---|---|
| `message` | 一段增量回答文本 | 模型每产出一块 |
| `sources` | 引用来源的 JSON 数组 | RAG 检索命中至少一篇文档时，在第一个 `message` 之前发送一次；没有命中则不发送 |
| `done` | 完整回答文本 | 流正常结束 |
| `error` | 业务码 + 短消息 | 流内失败，或同步拒绝（此时同时给出 HTTP 状态码） |

`sources` 数组的每一项只带可追溯所需的最小信息，为空字段不写入 JSON：

```json
[
  { "id": "doc-123", "title": "高血压诊疗指南", "source": "内科手册", "score": 0.87, "snippet": "……" }
]
```

| 字段 | 含义 |
|---|---|
| `id` | 向量库中的文档标识，可与入库时的 `MedDocumentRequest#getId` 对应 |
| `title` / `source` | 入库时的同名元数据；缺失时不出现 |
| `score` | 向量检索给出的相似度；混合 / 关键词通道可能没有分数 |
| `snippet` | 命中正文的前 160 个码点，用来一眼认出是哪段材料 |

来源列表就是被 `QuestionAnswerAdvisor` 拼进提示词的那批文档：`MedSourceCapturingAdvisor`
在官方 advisor 完成检索后读取它写入请求上下文的 `qa_retrieved_documents`，因此不重复检索、
也不会与实际证据不一致；列表按检索顺序返回并按文档 id 去重。事件类型由
`ChatStreamEvent` 建模，控制器用穷尽 switch 映射成上面的 SSE 事件名。

#### 流式问诊的身份来源（D41）

`POST /api/chat/stream` 的 tenant / dept / patient **取自认证身份，不取自请求体**。API Key 由
`ApiKeyAuthFilter` 解析成 `MedPrincipal`，`ChatStreamService` 用它构造会话坐标
（`med:chat:{tenant}:{dept}:{session}`）与 RAG 隔离 scope，请求体里的 `tenant` / `dept` / `patientId`
降级为**一致性声明**，由 `RequestIdentityGuard` 校验：

| 请求体声明 | 结果 |
|---|---|
| 缺省或空白 | 合法。身份完全来自 principal，客户端不必重复自己是谁 |
| 与 principal 一致（允许首尾空白） | 合法，按 principal 的身份执行 |
| 与 principal 不一致 | **403**（`tenant mismatch` / `department mismatch` / `patient mismatch`） |

规则细节：STAFF 是科室级的，可以点名本科室的任意患者（医生打开患者问诊就是这条）；PATIENT
只能指向自己，且**没有 patientId 的 patient principal 直接 403**，不会被放宽成科室级 scope。
解析结果收敛成一个值对象 `MedCallerScope`（tenant/dept/patient 三元组），会话坐标与 RAG 隔离 scope
都从它构造，因此不可能出现「坐标用一个来源、过滤用另一个来源」的错配。

在触达模型之前，这个端点还会依次执行 `PatientAccessGuard.assertScope`（作用域级授权）与
`MedChatSessionService.requireWritableSession`（会话存在、属于调用者、且仍可写入——已关闭/已归档的
会话绝不增长）。**授权先于能力**，任何一步失败都不会产生 LLM 调用。

同步失败一律在 SSE 打开之前以对应状态码 + 单个 `error` 事件返回，不落到全局异常处理器：
`403`（身份/归属越权）、`404`（会话不存在）、`400`（`session`/`message` 缺失、scope 组合非法）、
`503`（模型未配置）。原因很实际——`text/event-stream` 的响应协商渲染不了全局处理器的 JSON 信封，
放过去只会变成一个语义不明的协商错误。跨组件契约由 `StreamingIdentityContractTest` 守住：
它让真实的 API Key → principal → 控制器 → 服务 → 守卫整条链跑起来，断言请求体声明的他人身份会被拒绝、
且身份缺省时到达会话层的是 **principal 的坐标**。单组件测试察觉不到「守卫没被调用」，跨组件链测试可以。

**这个契约测试当场查出了一个缺陷**（D41）：`ChatStreamService` 的注释承诺「没有 `ChatClient.Builder`
时抛 `LLM_SERVICE_ERROR`」，但 Spring AI 的 builder bean 带一个**必需**的 `ChatModel` 参数，而
`ObjectProvider.getIfAvailable()` **不会吞掉实例化失败**——于是「模型未配置」的部署拿到的是
bean 创建栈 + `500`，而不是文档承诺的 503。修法是把 `BeansException` 与「返回 null」折叠成同一个
业务错误（`resolveChatClientBuilder`）。该缺陷只有在测试真的驱动**真实** `ObjectProvider`（而不是 mock）时才暴露——mock 永远返回 null，mock 链察觉不到它。

#### RAG 管理端的授权来源（D42）

`/api/rag/**` 三个端点（ingest / delete / search）的 tenant / dept / patient **同样取自 API Key**，
请求体里的身份字段只是一致性声明，由同一个 `RequestIdentityGuard` 校验：缺省即按 principal 取值，
与 principal 不一致即拒绝。这三个端点从不把 body 里的 scope 当作权威，STAFF Key 无法靠在 JSON 里填写别科室的 `deptId` 跨科室读、写或物理删除别人的向量。

| 变更 | 原因 |
|---|---|
| 请求体的 tenant/dept/patient 由「权威」降级为「声明」 | 不能让请求体决定「谁能看到什么」；现在 scope 只能来自认证身份 |
| 删除不再支持 `ids` | 过滤语言只作用于 metadata JSON，id 是独立列，因此「这批 id **且** 属于我的 scope」无法表达成一个过滤表达式；而无 scope 谓词的 `VectorStore#delete(List)` 永远做不成 scope 安全。**删掉这个原语，而不是给它加守卫** |
| 部门级删除必须 `confirmDepartmentWide=true` | 部门级 scope 会连该科室的共享指南一起删掉，之后该科室的每次问诊都在缺少诊疗规范的语料上作答。破坏性动作要显式确认 |
| 控制器自己再判一次 STAFF | `MED_SECURITY_DEPT_SCOPE_ENABLED=false` 会让 `@RequireDept` 拦截器整体跳过，而认证过滤器仍在工作；补一次角色判断让这个面自己 fail closed |

拒绝的线上表现有两种，都是既有约定：**拦截器**写出的拒绝是真实 HTTP `403`；**处理器内部**抛出的
`BizException`（身份声明不一致、未确认的部门级删除）按项目统一约定返回 HTTP `200` + `ApiResult`
信封里的业务码 `40300` / `40000`——**判定以业务码为准，不要只看状态行**。

跨组件契约由 `RagAdminAuthorizationContractTest` 守住：真实 API Key → 拦截器 → 控制器 → 守卫 → 服务
整条链跑起来，断言「声明他人身份被拒且服务零交互」与「声明缺省时到达服务的是 principal 的坐标」。
按项目惯例这条守卫**先被亲眼看过它变红**：把 scope 改回「body 优先」后，两个测试类共 12 个用例失败。

#### 告警投递顺序（D43）

`MedAlertNotifier` 曾经用 `putIfAbsent` 的返回值同时回答「之前投过吗」与「现在就占位」。
所有 sink 同时失败时（日志卷满、指标采集器不可达），指纹已经写进 `med:alert:dedupe`，
该告警在**整个冷却窗口内被静默丢弃**——正是告警最该出现的场景。

现在判定是**只读**的（`RMapCache#containsKey`，Redisson 在 Lua 里一并判断条目 TTL），
指纹只在 `dispatch` 返回「至少一个 sink 接受」**之后**才写；投递失败则什么都不留，
下一次轮询会重新告警。先记录后投递会把「可能失败的投递」标成已送达，
这条顺序由 `MedAlertNotifierTest` 守住。

#### 会话轨迹的持久化契约（D44）

`MessageWindowChatMemory` 决定**模型能看到多少条消息**（`MED_CHAT_MAX_MESSAGES`，默认 20），它不是
病历的记录。但 D1–D43 的写路径是「先 `deleteSession` 再 `appendAll`」——而 Spring AI 的 `saveAll`
交进来的正是**裁剪后的窗口**，于是每写一轮，落在窗口外的历史消息就被物理删除一次：一场问了几十轮
的会诊，库里永远只剩最后 20 条，而仓储自己的 javadoc 却称 MySQL 是 "authoritative copy"。两个实例
同时处理同一会话时更糟——两轮互相把对方的消息删掉。

D44 把「窗口是视图、轨迹是记录」写成代码事实：

| 层 | 保存什么 | 边界 |
|---|---|---|
| MySQL `med_message_{crc32(session_id)%16}` | **完整轨迹**，每轮只增不删 | 无上限 |
| Redis `med:chat:{tenant}:{dept}:{session}` | 最近 `MED_CACHE_MAX_MESSAGES`（默认 200）条 | 有界缓存，未命中回源 MySQL |
| `MessageWindowChatMemory` | 最近 `MED_CHAT_MAX_MESSAGES`（默认 20）条 | 只影响送进模型的消息 |

换句话说：调小 `MED_CHAT_MAX_MESSAGES` 只让模型少看几轮上下文，**不影响落库轨迹**；调小
`MED_CACHE_MAX_MESSAGES` 只让缓存窗口变窄，读未命中时回源 MySQL。

- `ChatMessageMapper.insertIfAbsent`（`INSERT … ON DUPLICATE KEY UPDATE message_id = message_id`）按主键
  去重：`1` = 新插入、`0` = 已存在。用它而不是 `INSERT IGNORE`，因为后者会把截断等错误一并吞掉。
- `MedChatMemoryRepository.saveWindow` 只做幂等追加，**任何路径都不再删除**；写完后把该窗口发布到
  Redis 缓存，缓存因此与模型窗口一致。冷缓存回源时按 `MED_CACHE_MAX_MESSAGES` 截断——D44 之后 MySQL
  存的是完整轨迹，不截断就会把整段历史灌进模型 prompt。
- 写路径由 `SessionLockService` 的 `RLock`（`med:lock:chat:…`）串行化：同一会话的并发轮次以
  `SESSION_LOCKED` 快速失败，而不是交叉写入。
- **刻意不加 `@Transactional`**：写入幂等、且 Spring AI 每轮都会重发整个窗口，部分失败会被下一轮自愈；
  而在事务内刷新 Redis 会在回滚后留下「缓存里有、库里没有」的脏窗口——这是本层唯一拒绝制造的不一致。
  该取舍写在 `saveWindow` 的 javadoc 里。

跨组件契约由 `ChatMemoryWindowIntegrationTest`（离线：窗口 2 条 vs 轨迹 5 条）与
`MedStorageAndLockIntegrationTest#memoryWindowTrimsButTranscriptKeepsEveryTurn`（真实 MySQL + Redis
Stack：窗口 4 条 vs 分表 10 行）守住。单组件测试看不见这个差别——桥接层测试只观察交给仓储的消息，
仓储测试从不运行窗口。

**这条契约测试当场查出了第二个缺陷**（D44）：`med_message.patient_id` 在统一存储规范里是 `NOT NULL`，
但 Spring AI 交进来的消息**不携带任何项目身份**——患者 id 不在会话 id（`tenant:dept:session`）里，
助手消息更是完全由框架构造。于是生产环境里每一轮问诊的写入都会以
`Column 'patient_id' cannot be null` 失败：此前所有单测都 mock 掉 mapper、所有集成测试都用
`sampleMessage` 显式带了 patientId，没有一个测试走到「框架消息落库」这一步。修法：桥接层在写窗口前用
`ChatSessionMapper.selectById` 解析会话所属患者（会话是「这条消息属于谁」的唯一权威），消息自带的
`med.patientId` 优先；会话不存在或没有患者则拒绝写入（`STORAGE_ERROR`，绝不落一条无法归属的病历）。

#### 检索元数据不进入向量文本（D45）

`spring.ai.openai.embedding.metadata-mode` 曾经是 `EMBED`，而它上方那行注释写着「metadata tags stay
out of the vector」——注释与代码正好相反，又是阶段 8/9 反复出现的那一类偏差，只不过这次偏差落在
**数据**上。

字节码级核实：`OpenAiEmbeddingModel.embed(Document)` 先把文档交给
`document.getFormattedContent(metadataMode)`，而 `DefaultContentFormatter` 把 `EMBED` 解释为
「**全部元数据键** 减去 `excludedEmbedMetadataKeys`」。于是 `tenant_id` / `dept_id` / `patient_id`
三个隔离标签被一并拼进送进 embedding 接口的文本：相似度被标签污染，隔离标签本身也被写进了向量。
更麻烦的是 `EMBED` 同时是 Spring AI `OpenAiEmbeddingProperties.metadataMode` 字段的**默认值**，所以
「这个键没配」并不等于安全。

D45 把这条规则改成代码事实：

- `metadata-mode: NONE`：只嵌入文档正文，标签留在文档元数据里。pgvector 用 JSONPath 谓词过滤这些
  标签，所以**按科室/患者过滤的能力一点没少**——变的只是「进向量的是哪段文本」。
- **刻意不做成环境变量**：部署方不应该有能力把隔离标签重新塞回向量里。
- `EmbeddingModelConfig.SAFE_METADATA_MODE = NONE`：属性缺失（被清空、被误删）时回落到 `NONE`，而不是
  继承 Spring AI 的 `EMBED` 默认值——「没配」必须 fail-safe，不能 fail-open。

跨组件契约由 `EmbeddingMetadataContractTest` 守住：它用 Spring Boot 自己的 `YamlPropertySourceLoader`
+ `Binder` 绑定**实际生效值**（逐个 profile 叠加，因此任何 profile 都无法把 `EMBED` 重新引回来），并断言

1. 生效值是 `NONE`，且等于代码里的回落常量；
2. 三个隔离标签仍全部出现在过滤谓词中（`$.tenant_id` / `$.dept_id` / `$.patient_id`），
   所以关掉 `EMBED` 不会悄悄放宽检索范围；
3. **用真实的 Spring AI formatter 演示差别**：同一个 `Document` 在 `NONE` 下的嵌入文本不含任何标签，
   在 `EMBED` 下三个标签全在——「为什么这个配置值重要」不再依赖注释；
4. 守卫本身会拒绝 `EMBED`、也会拒绝「属性缺失」，即它不可能空转。

按项目惯例，这条守卫**先被亲眼看过它变红**：把 `application.yml` 改回 `EMBED` 后 3 个用例失败
（`effectiveMetadataModeEmbedsTextOnly` / `noProfileReintroducesEmbeddedMetadata` /
`configuredModeMatchesTheCodeFallback`），还原后重跑全绿。

#### 窗口语义与部署前置条件校正（D46）

D46 不新增行为，只把最后三处「注释承诺 ≠ 代码事实」对齐，并各配一条守护测试：

- **窗口语义（P2 残留）**：`MedChatMemoryRepository#findAll` 的 javadoc 仍写着读路径会「把整段轨迹从
  MySQL 重放」，与紧随其后那段「答案受 `med.cache.max-messages` 约束」自相矛盾。现在写清：
  `findAll` 返回的是**有界窗口**（缓存命中即缓存窗口；未命中则回源 MySQL 后截断到窗口），
  `reload` 才是全仓库**唯一**返回完整轨迹的读（供核查/修复，且它回填的缓存仍被原生 `LTRIM` 裁到窗口内）。
  `RedisMessageCache` / `MedCacheProperties` / `MedChatMemoryProperties` 同步写明：
  `med.cache.max-messages` 只约束缓存与冷缓存回源，`med.chat.max-messages` 只约束 prompt，
  **两者都不约束落库轨迹**；并点名 `MED_CACHE_MAX_MESSAGES=0` 会同时解除这两种截断（运维风险）。
- **部署前置条件（P2-3 / P2-4）**：`docs/DEPLOYMENT.md` 第 1 节把「MySQL 库默认字符集必须 `utf8mb4`」
  从顺带说明升级为**显式前置条件**——V1 的 DDL 为兼容 H2 刻意不 pin `DEFAULT CHARSET`，Compose 靠
  `--character-set-server=utf8mb4` 兜底，自建 MySQL 不保证就会**静默乱码**；连接串一侧
  `characterEncoding` 必须写 Java 字符集名 `UTF-8`。同时说明 H2 留在生产 classpath 是 `runtime` scope
  的权衡（收窄为 `test` 会让 ShardingSphere 启动失败），而 **H2 Console 在任何配置中都未开启、也不允许
  开启**。
- **脱敏层自我否定（P2-1）**：`MaskType` / `privacy/package-info` / `@Desensitize` 三处「本项目零手写
  掩码」与 `MaskType.maskKeepEdges` 直接冲突，改为「手机号 / 身份证委托 Hutool，病历号因 Hutool 没有
  对应策略而使用保留首尾掩码」——即只承认这一处例外，不再绝对化。

守护测试：`MemoryWindowSemanticsTest`（窗口口径 + **已废弃措辞不得回归**）、
`PrivacyMaskingDocumentationTest`（三处不得再出现绝对化措辞）、`DeploymentPrerequisiteTest`
（前置条件已写入手册 + 扫描 Spring 配置文件（`application*`）证明没有开启 H2 Console + `pom.xml` 的 H2
仍是 `runtime` + compose 确实 pin 了 `utf8mb4`）。

#### 陈旧会话自动归档（D47）

`MedChatSessionService#archiveSession` 的注释从 D20 起就写着会诊有两种结束方式——显式关闭，或
**保留策略作业扫描陈旧会话**——但**这个作业从来不存在**。于是 `ARCHIVED` 只能由一次显式 API 调用
到达：患者开了会话问一句就再也不回来，那一行永远停在 `ACTIVE`，它的 Redis 窗口在 TTL 到期后每次读
都会从 MySQL 重新灌满，`med_session` 只增不减。这又是阶段 8/9 那一类偏差——**注释承诺了代码没有的
行为**——只是这次承诺的是一个后台能力，而且它的缺失不会让任何测试变红。

D47 把它变成真的，并回答随之而来的两个问题：

- **凭什么不会误伤正在进行的会诊**——不靠「作业跑得够快」，靠两条彼此独立的机制：
  ① 陈旧判据与状态迁移**在同一条 SQL 里**（`ChatSessionMapper#updateStatusIfStale`：
  `UPDATE … SET status=ARCHIVED WHERE session_id=? AND status=ACTIVE AND updated_at <= :idleBefore`），
  作业先查候选、再逐个归档，中间患者回来问下一句时数据库直接拒绝这行，而不是先读再写；
  ② 归档在**与消息写入路径同一把会话锁**内执行，锁被占用按 `skipped` 计数而不是失败——忙着的会话
  就是活着的会话。
- **凭什么不能直接复用 `archiveSession`**——请求态的 `PatientAccessGuard` 对**无主体**调用 fail-closed
  （D21 的设计），后台作业恰恰没有主体，复用会让每个候选都以 `FORBIDDEN` 被拒；反向的捷径（在
  `MedChatSessionService` 上加一个跳过守卫的方法）同样危险，那等于给所有请求态路径发一把无守卫的
  归档原语。所以 `MedSessionRetentionService` 自带一条系统态归档路径，只复用真正承载不变量的协作者
  （mapper 的 compare-and-set、会话锁、缓存驱逐），并把理由写在类注释里。

其余工程取舍：集群内互斥用 Redisson `RLock`（键 `med:lock:session:retention`，抢不到即报
`skipped-lock-held` 而不碰 MySQL）；`med.session.retention.enabled` 默认 `false`（可选能力必须有开关）
**且** `dry-run` 默认 `true`（开启能力后仍然只报告不动作，与 D38 的两道开关同源）；`batch-size ×
max-batches` 给单次运行封顶，`remaining` 报告积压量；**不删任何消息**，误归档可以改回来。新增 V4 迁移
补 `idx_med_session_retention (status, updated_at)`——这是全仓库唯一不带租户维度的查询，没有这个索引
每次运行都是全表扫描。告警码 `session-retention-completed`（INFO，只在真的归档了东西时发）与
`session-retention-failed`（WARNING，不 page 但绝不静默：**「作业停了」和「医院没有废弃会话」看起来
完全一样**）。

守护测试：`MedSessionRetentionServiceTest`（锁被占时不碰 MySQL、dry-run 零写入、CAS 返回 0 记
`skipped`、单个候选失败不中断整轮）、`ChatSessionMapperRetentionShardingTest`（真实 DDL 下三条语句的
谓词与状态码映射）、`MedSessionRetentionConfigTest`（开关真的增删 Bean，且 `@Scheduled` 的占位符键在
`application.yml` 里真实存在——否则作业会静默退回注解里的字面默认值，运维改了配置不生效）。
按项目惯例，`updateStatusIfStale` 的陈旧谓词**先被亲眼看过它变红**：从 SQL 里删掉
`AND updated_at <= :idleBefore` 后 `updateStatusIfStaleRefusesARefreshedSession` 立刻失败
（`expected: <0> but was: <1>`），还原后重跑全绿。

#### 已归档会话的冷归档导出（D48）

D47 把状态翻成 `ARCHIVED` 并丢掉 Redis 窗口，但**轨迹一行没动**：它仍躺在 16 张 `med_message_*` 热分表里。
也就是说「这个会话已归档」在存储层**没有任何可验证的凭据**——既没有冷副本，也没有一份能证明冷副本完整
的摘要。D48 补上这一半：把已归档会话的完整轨迹按统一存储规范（Protobuf 二进制）复制到**非分片**冷表
`med_message_archive`，并在 `med_session_archive` 写一行导出清单（`message_count` + `payload_checksum`）。
存的是冻结的 Protobuf 字节，异构 Python 中间件用自己的 `med_session.proto` 就能解——这是路线图第四节
「两套系统可互读互迁」承诺的第一个可执行落点。

工程取舍：

- **冷表刻意不分片**：一次会话的轨迹是一条连续范围读（`(session_id, message_id)` 主键 +
  `idx_med_message_archive_session`），而不是散在 16 张分表里的散射查询。分片规则的意义是让在线问诊的
  **写入路径**便宜，冷数据没有写入路径。
- **认证需要证据，而不是「INSERT 返回 1」**：① 轨迹先读一遍用于建副本，写完冷表后**再读一遍**，两次
  摘要必须一致；② 冷表读回来按同一规范**重算摘要**，必须等于源摘要。两条都过才写清单。第一条支撑于
  「`ARCHIVED` 是终态且写入路径只接受 `ACTIVE`（`requireWritableSession`）」——但这条不变量属于另一个
  组件，所以导出不靠「相信它」：将来若有人让归档会话重新可写，这里会以 `mismatched` 报警。
- **摘要口径只有一处**（`SessionArchiveChecksum`）：逐条 `message_id \t created_at \t sha256hex(payload)`
  组成规范行，再整体 SHA-256；空轨迹是 `sha256("")`，与「从未导出」区分得开。零自研哈希，Python 侧按同一
  规范就能复算。
- **拒绝认证不是死路**：先拷贝、后认证，拷贝幂等（主键 + `ON DUPLICATE KEY UPDATE`），被拒的会话没有
  清单因而**下一轮仍是候选**，只补缺的消息再重新认证——重试收敛。
- **候选查询用 `NOT EXISTS`**：若改成「按 `updated_at` 翻一页再逐行问有没有清单」，最旧的那批恰好就是
  已导出的那批，作业会永远原地打转。
- **两把钥匙**：`med.session.archive.enabled` 默认 `false`、`dry-run` 默认 `true`（与 D38/D47 同源），
  集群互斥 `med:lock:session:archive:export`（抢不到报 `skipped-lock-held` 而不碰数据库），
  `batch-size × max-batches` 封顶单次运行。V5 迁移建两张冷表并写进 `!SINGLE` 规则。
- **不做删除**：导出只增不删，热分表一行不动，冷表也没有删除路径。D47 承诺过「误归档可以改回来」，
  删热行会让这句话失效；冷热分层的「清」需要自己的守卫与自己的迭代。

告警码 `session-archive-completed`（INFO）、`session-archive-mismatch`（WARNING，有副本被拒绝认证）、
`session-archive-failed`（WARNING）。三者都不 page（导出只增不删，临床数据完好），但也都不静默——
**「作业停了」和「医院没有可归档的会话」外观完全一样**。运维可点名复核单个会话：
`MedSessionArchiveExportService#verify` 返回 `VERIFIED` / `MANIFEST_MISSING` / `TRANSCRIPT_CHANGED` /
`COLD_COPY_DIFFERS`，其中**只有第四个指向冷表本身**；它刻意不挂控制器（按 sessionId 读轨迹、不带租户
维度，不能交给请求态调用者）。

守护测试：`MedSessionArchiveExportServiceTest`（锁被占时不碰 MySQL、dry-run 零写入、源在拷贝中途变化或
冷副本摘要不符时**拒绝写清单**、单会话失败不中断整轮）、`SessionArchiveMapperShardingTest`（真实 DDL 下
V5 建表、`NOT EXISTS` 候选查询排除已导出会话、`insertIfAbsent` 幂等、BLOB 逐字节往返、清单 CAS）、
`MedSessionArchiveConfigTest`（开关真的增删 Bean，且 `@Scheduled` 的占位符键在 `application.yml` 里真实
存在）。

#### 归档会话轨迹的读取（D49）

D47 让 `ARCHIVED` 第一次能被**作业**到达，D48 让它在存储层第一次有了**可验证的凭据**——但两轮下来，
**轨迹本身从应用侧读不到了**：归档会 evict Redis 窗口，而服务里没有任何代码路径能把一个会话的消息读回来。
`ChatController` 只负责追加新的一轮，`SessionController` 只有 create / get / close / archive / list，
`MedSessionArchiveExportService#verify` 读冷表只是为了算摘要、且它刻意不对请求态开放。于是「归档」在应用
语义上等于「消失」：医生看得到 `med_session` 那一行（`status=ARCHIVED`），却看不到这次会诊说过什么——
冷副本是唯一能证明「归档了什么」的东西，而本服务自己解不了它。D49 补的正是这条**读**路径，并且先补读、
再谈清：**没有读路径就绝不能删热行**（D50 因此站在一条已被证明可用的读路径之上）。

`MedTranscriptService#read(tenantId, deptId, sessionId)` 返回 `SessionTranscript`（`sessionId` /
`status` / `source` / `checksum` / `messages`）。**读哪一份靠摘要判定，不靠时序**：

- `status != ARCHIVED`，或该会话**没有**导出清单 → 热分表就是唯一副本，直接返回（`source=HOT`）。
  「归档了但从未导出」是没开 `med.session.archive.enabled` 的部署的常态，拒读它等于把可选的后台作业
  变成读病历的前置条件。
- 有清单时，按 `TranscriptDigests` 重算热轨迹摘要：等于清单里的 `payload_checksum` → 热行仍是那份被认证
  的轨迹，返回 `HOT`。
- 否则读冷副本并按同一规范重算：等于清单摘要 → 返回 `COLD`（`ProtoMessageCodec#decodeMessage` 逐条解回
  统一存储实体）。这同时覆盖了 D50 之后「热行已删」与「删到一半、热行残缺」两种形态，D50 不需要再加分支。
- **两份都对不上 → 抛 `STORAGE_ERROR` 拒绝返回**：返回热行等于交付档案说「不是这份」的字节，返回空轨迹
  等于把数据丢失报成「这次会诊是空的」。拒绝是唯一诚实的答案，而且很响。

工程取舍：

- **授权完全复用生命周期服务**：`read` 先经 `MedChatSessionService#getSession`——租户/科室不匹配按
  `NOT_FOUND` 上报、患者越权由 `PatientAccessGuard` 拒绝（`FORBIDDEN`）。读路径不自建 scope 判断，也**不
  新增任何「按 sessionId 直读」的无守卫原语**（D41/D42 收敛掉的那类缺口）。
- **摘要口径只有一处**：新增 `TranscriptDigests` 收拢「热轨迹 → 规范摘要」与「冷副本 → 规范摘要」两个
  构造，`MedSessionArchiveExportService` 的两处私有实现改为委托它，使「导出认证的摘要」「复核重算的摘要」
  「读取校验的摘要」在代码上不可能是三套口径。
- **不加锁、不加开关**：写入路径每轮重发整窗且逐条幂等（D44），读到的永远是完整行；冷副本是冻结快照。
  读是常驻能力——能被开关关掉的读路径等于给运维发一把「静默 404」的钥匙。
- **响应暴露 `source` 与 `checksum`**：运维要拿它和 `med_session_archive.payload_checksum` 比对，
  客户端要能察觉两次读之间轨迹变了。消息 DTO **不做文本脱敏**：脱敏层针对手机号/身份证/病历号，而临床
  正文本身就是这条记录的内容，调用方已被 `PatientAccessGuard` 限定为本人/本科室。

守护测试：`MedTranscriptServiceTest`（热读不碰归档表、归档但未导出仍读热表、热行残缺时回落冷副本、
两份都对不上时**拒绝**、坏 Protobuf 载荷拒绝而非跳过、存储故障映射为 `STORAGE_ERROR`、越权由生命周期
服务抛出）、`SessionTranscriptTest`、`TranscriptDigestsTest`、`TranscriptResponseTest` /
`MessageResponseTest`、`SessionControllerTest`，以及 `MedStorageAndLockIntegrationTest` 在真实 MySQL 上
验证「把热行删干净后仍能按 `med_session.proto` 读回同一段轨迹」。

#### 已认证冷副本的热分表清理（D50）

D47 归档、D48 认证冷副本、D49 把冷副本读回来——但三轮下来，16 张 `med_message_*` 热分表里的行**一行都没少**：
「已归档」从来没有让热层变小，冷热分层只做了一半。D50 补上另一半，它是**全项目唯一会删除临床数据**的代码
路径，因此守卫也最多。

**凭什么可以删**：只有存在第二份、且被认证过的副本时，删除才是可交代的。所以一个候选要通过**两重独立
证明**，顺序不是实现细节：

- **先验冷副本**。清单（`med_session_archive.payload_checksum`）认证了一份摘要，冷副本按同一规范
  （`TranscriptDigests.ofArchived`）重算必须复现它。**在它成立之前，热行是这段轨迹的唯一副本**，删掉就是
  数据丢失——所以冷副本不成立时连热分表都不读。
- **再验热分表**。热轨迹按 `TranscriptDigests.ofTranscript` 重算也必须复现同一摘要。热行若已漂移，说明
  分表里躺着**没人认证过的消息**，删掉就毁了它们的唯一记录——因此漂移同样**拒绝**，认证副本安然留在冷表。

一个候选只有三种归宿：**认证通过且热行仍在** → 删热行 + 打退役标记；**认证通过但热行已空** → 没得删，但仍要
打标记（否则最旧的那批已清理会话会在每轮被反复取出，作业永远够不到后面的）；**对不上账** → 拒绝，既不删也
不标记，计入 `refused` 并带原因上报。

工程取舍：

- **退役标记放在 `med_session.purged_at`，不放在冷表**（V6 迁移加列，可空）。冷行是「归档了什么」的**证据**、
  清单是**认证**，本项目在导出之后再没有写过这两张表，D50 也不破例——删除只针对 `med_message`。候选查询
  `purged_at IS NULL` 因此必须留在 SQL 里：若改成「读一遍热分表看还有没有行」，最旧的那批已清理会话恰好就是
  上一轮清掉的那批，作业会永远原地打转（与 D48 的 `NOT EXISTS` 同源）。
- **先删后标记**，不合并成一条语句（它们分属分片表与会话登记表两个域，且顺序有意义）：中断只会留下「行没了但
  还是候选」的会话，下一轮发现无行可删、打上标记即收敛；反过来则可能留下**再也没人看的行**。
- **冷静期 `min-archived-age` 默认 7d**：D47 承诺过「误归档可以改回来」，而改回来需要轨迹还在。这个窗口就是
  让那句承诺不落空的机制，而不是靠「作业跑得慢」——**自 D51 起这句话不再只是一句承诺**：这个窗口恰好就是
  `MedSessionRestoreService` 能搬回一个会话的区间（见下一节）。
- **三道保守开关**：`enabled=false`、`dry-run=true`，再加冷静期。dry-run **仍然跑完整验证**（读清单、两份副本
  与摘要），所以报告不只是「有多少候选」，而是「有多少会被清理、有多少会被拒绝」——这才是一份能用来决定要不要
  真正启用的报告。
- 集群互斥 `med:lock:session:purge`（抢不到报 `skipped-lock-held` 而不碰数据库）；`batch-size × max-batches`
  给单次运行封顶，`remaining` 报告积压量。
- **D51 起每个候选还要拿会话锁，并在锁内重读状态**。原实现刻意不拿锁，理由写得很清楚：候选都是 `ARCHIVED`，
  `SessionStatus#isWritable()` 把它们排除在写入路径之外，而真正能发现「读到一半」的是摘要比对（锁只能预防，
  校验能发现）。**D51 加了第一个能离开 `ARCHIVED` 的写者（搬回），而这个前提当场失效**——而且摘要比对
  **看不见**它：搬回不改轨迹的任何一个字节，只改状态与认证。于是候选在选取时是 `ARCHIVED`、在删除时可能已经是
  `ACTIVE`，删掉的就是医生刚搬回来的会话的热行，读路径会把它报成「这段会诊是空的」。现在每个候选都在
  `SessionLockService` 的会话锁内处理、并在锁内 `selectById` 重新确认状态；非 `ARCHIVED` 记 `skipped` 零改动，
  锁忙也记 `skipped` 而不是失败（与 D47 同源）。摘要校验一条不减。
- 告警码 `session-purge-completed`（INFO，只在真的删了东西且非 dry-run 时发）、`session-purge-refused`
  （WARNING，**一份没删**，但它是唯一能说「这份会诊的两份副本对不上」的信号，且不会自愈）、
  `session-purge-failed`（WARNING）。**「作业停了」和「医院没有可清理的会话」外观完全一样。**

守护测试：`MedSessionPurgeServiceTest`（锁被占时不碰 MySQL、dry-run 零写入却跑完整验证、**冷副本不成立时
连热分表都不读**、热行漂移时拒绝而非删除、热行已空时打标记、删除失败不留标记、单个候选失败不中断整轮）、
`SessionPurgeMapperShardingTest`（真实 DDL 下 V6 加列、候选查询四条谓词缺一不可、`markPurged` 是 CAS、
`deleteBySessionId` 只删一个会话的一个分片且不碰冷表）、`MedSessionPurgeConfigTest`（开关真的增删 Bean，且
`@Scheduled` 的占位符键在 `application.yml` 里真实存在）、`MedSessionPurgeSchedulerTest`（完成/拒绝/失败三种
告警与 dry-run 静默），以及 `MedStorageAndLockIntegrationTest` 在真实 MySQL + Redis 上跑完整条链路：**用
`MedSessionPurgeService` 真删热行，再用 D49 的读路径读回冷副本**。
按项目惯例，两条关键守卫**先被亲眼看过它变红**：把「冷副本对不上就拒绝」改成「照删」，只有
`MedSessionPurgeServiceTest$Refusals.refusesWhenTheColdCopyDiffers` 变红；把候选查询里的
`purged_at IS NULL` 去掉，只有 `purgedSessionsLeaveTheCandidateSet` 变红；还原后重跑全绿。

#### 误归档会话的搬回（D51）

**补上的是那句被引用了六次、却从来没有代码兑现的话。** `MedSessionRetentionService` 的类注释、`MedSessionArchiveProperties`、
`MedSessionPurgeProperties#minArchivedAge`、`application.yml` 与两份 README 都在说「误归档的会话可以搬回来」，D50 甚至
为它付出了 7 天冷静期——而在这之前，服务里**没有任何代码能把一个会话搬回来**：`MedChatSessionService` 只有
create / get / close / archive / list，`closeSession` 的 javadoc 还把 `ARCHIVED` 写成「终态」。这是阶段 8–11 那类偏差
（**注释承诺了代码没有的行为**）的第 6 次出现，而且这次承诺的代价已经被真实支付。

`MedSessionRestoreService`（常驻 `@Service`，**没有开关**——它是 `archiveSession` 的逆操作，能关掉它等于让误归档不可挽回）
暴露 `ChatSessionDO restore(tenantId, deptId, sessionId)`，端点是 `POST /api/sessions/{sessionId}/restore`。授权完全复用
`MedChatSessionService#getSession`（越权 `FORBIDDEN`、跨租户/科室按不存在上报 `NOT_FOUND`），**不新增任何无守卫的
「直接改状态」原语**（D41/D42 的教训），状态迁移在会话锁内完成。

**搬回的前提是活副本仍然是那份被认证的轨迹**，三道检查按序：

1. 状态必须是 `ARCHIVED`——只有归档会话需要搬回；
2. `med_session.purged_at` 必须为 `NULL`——热行已被 D50 回收的会话，其活副本**不再存在**；
3. 若存在导出清单，热轨迹的摘要必须复现清单的 `payload_checksum`（复用 `TranscriptDigests`，与导出 / 复核 / 读取 / 清理
   同一口径）。

②③ **不是冗余**：③ 抓「漂移」，② 抓「已被回收但轨迹恰好为空」这种 ③ 看不见的形态（空轨迹的摘要是 `sha256("")`，
一份被回收的空轨迹仍能复现它自己的认证）。

**搬回刻意不重建热行。** `med_message_archive` → `med_message` 的回灌会让「归档」变成可逆的物理操作，而 D50 的冷静期正是为
「回收**之前**可以搬回」而设。回收之后会诊记录并没有丢——D49 的读路径仍然从认证冷副本把它读回来——只是活副本不再可重建。
这条界线就是「为什么是 7 天」的答案：**冷静期不是延迟，它是搬回窗口**。

**撤销认证的时机与顺序不可交换。** 先 `SessionArchiveMapper#deleteManifest`，再
`ChatSessionMapper#updateStatus(sessionId, ACTIVE, ARCHIVED, now)`：

- 清单是**状态行**（D48 的导出候选谓词与 D50 的清理候选谓词都读它），冷行才是**证据**，所以搬回时离开的是清单，
  不是冷行；
- 中断在两步之间留下「`ARCHIVED` 且无清单」，下一次导出会把同一份轨迹重新认证、自然收敛；反过来（先翻状态）会留下
  「`ACTIVE` 却带着一份描述旧轨迹的清单」，而导出的候选谓词是 `NOT EXISTS (manifest)`——它**永远不会再被认证**，冷副本
  会一直声称自己是一段已经不存在的轨迹，清理作业则每轮都拒绝它；
- 撤销认证不删任何字节：删除前已经证明热行复现了它认证的内容，重新认证只需一次导出。

**同时给两个冷热作业补上会话锁。** D48 与 D50 都论证过「候选是 `ARCHIVED`，写入路径拒绝写归档会话，所以不需要抢会话锁，
摘要比较才是发现撕裂读的手段」——搬回让这个前提失效，而摘要比较看不见它。`MedSessionPurgeService` 与
`MedSessionArchiveExportService` 的每个候选现在都在会话锁内处理，并在锁内重读会话状态；非 `ARCHIVED` 记 `skipped` 零改动。
导出的那条尤其危险：给一个刚被搬回的会话写清单，会让它**永远无法再被认证**。

守护测试：`MedSessionRestoreServiceTest`（搬回、非归档拒绝、`purged_at` 非空拒绝、热行漂移拒绝、无清单时直接搬回、
**清单先删后翻的 `InOrder` 顺序断言**）、`SessionControllerTest`、`MedSessionPurgeServiceTest` /
`MedSessionArchiveExportServiceTest`（**锁被占 → `skipped` 且一个 mapper 都没碰**、候选已被搬回 → `skipped` 零删除、
**状态重读发生在会话锁内**），以及 `MedStorageAndLockIntegrationTest` 在真实 MySQL + Redis 上的完整闭环：
**归档 → 导出 → 搬回（热行逐字节未变、状态 `ACTIVE`、清单已撤销）→ 追加新的一轮 → 再归档 → 重新导出（冷副本长到 4 条）
→ 可清理**，外加「热行被回收后搬回被拒，但记录仍可从冷副本读出」与「会话锁被别的线程持有时清理跳过它、一行不删」。

#### 孤儿冷副本的回收（D52）

**补上的是 D51 自己制造出来的那个尾巴。** D51 搬回一个会话时会撤销它的导出清单，但 `med_message_archive` 里的字节一行不动
——于是冷表里留下了一份**没有清单的孤儿快照**。它既不是证据也不是状态：读路径不会读它（`MedTranscriptService` 靠复现清单
摘要决定谁作答，而没有清单），D50 也不会碰它（清理只删 `med_message`）。它只是占着空间的一份重复副本。

`MedSessionReclaimService`（由 `med.session.reclaim.enabled` 门控，与 D47/D48/D50 同源）把这份副本退役掉，并且是本项目
**第二个会删除临床数据的作业**。三道判定按序，缺一不可：

1. **会话必须已经不是冷的**。候选查询只取 `status < ARCHIVED` 的会话（见下），并在会话锁内重读状态——`ARCHIVED` 会话
   的未认证冷副本是**导出作业正在进行的工作**，不是孤儿：导出马上要认证的就是这些行，回收它们只是让两个作业互相拆台；
2. **必须没有活清单**。清单让冷副本变成证据，而证据谁都不能删。这一条在**锁内**复查而不是信候选查询，因为候选查询在锁外
   跑过：中间被重新归档并导出的会话，否则会丢掉那份刚刚被认证的行——正是 D48 存在的意义所在（与 D50 的锁内状态重读同形）；
3. **活轨迹必须包含冷副本的每一条消息**。这一条替代了清理作业用的摘要比对：摘要比对是「关于某份被认证轨迹」的主张，而孤儿
   **没有认证可比**。能检查的是**包含关系**——冷副本是活轨迹的子集，所以删掉它不会删掉任何「别处没有」的东西。

第 3 条是让这个作业**不必借用别的组件的不变量**也能安全的原因。「冷副本总是冗余的，因为唯一会毁掉热行的路径（清理）在
没有清单时拒绝执行」这句话今天成立，但它是一个关于 D50 的论证；D48/D49/D50 学到的同一课是——**属于别的组件的不变量，要么
在本地重新建立，要么被下一个迭代打破**。所以作业真的去读一遍活轨迹，冷副本里有任何一条它没有的消息就拒绝。健康部署里这个
分支不可达，而这正是它的价值：代价是一次读，换来的是「释放了一份冗余副本」与「删掉了某段会诊的唯一记录」之间的区别。

其余工程取舍：

- **不需要退役标记，也没有冷静期**，这两条都与 D50 相反且都是刻意的。标记不需要，因为**候选谓词本身就能观察到删除**（冷行没了
  就不再是候选），中断后下一轮自然收敛；冷静期不需要，因为删除它删掉的东西**不摧毁任何能力**——字节还在活轨迹里、会话也已经
  可写——所以窗口只会推迟空间的释放，同时假装在保护什么（D50 的窗口存在是因为它让「搬回」变得不可能）。
- **包含关系按消息 ID 比，不按字节比**。冷行的载荷就是从同一条消息编码来的，而本项目没有任何路径会改写已落库的消息
  （追加是 `insertIfAbsent`，`med_message` 唯一的 UPDATE 是 `masked` 标志——D44 的契约）。把活行重新编码去比字节，只会引入
  第二套更弱的相等口径（map 顺序的差别就能拒掉一份健康副本），回答的却是同一个问题。摘要机制同样刻意不复用：它需要一个可比的
  认证，而这个作业的前提恰恰是「没有」。
- 集群互斥 `med:lock:session:reclaim`（抢不到报 `skipped-lock-held` 而不碰数据库），每个候选在 `SessionLockService` 的会话锁内
  处理，`batch-size × max-batches` 给单次运行封顶。
- 告警码 `session-reclaim-completed`（INFO，只在真的删了东西且非 dry-run 时发）、`session-reclaim-refused`（WARNING，**一份没删**，
  但它是唯一能说「有一份会诊副本应用侧对不上账」的信号）、`session-reclaim-failed`（WARNING）。

守护测试：`MedSessionReclaimServiceTest`（**活轨迹少一条消息就拒绝、活轨迹为空也拒绝**、清单在锁内出现 → `skipped` 且连冷副本
都不读、候选又变冷 → `skipped` 零归档读取、dry-run 零写入却跑完整验证、锁被占时不碰 MySQL、单个候选失败不中断整轮）、
`SessionReclaimMapperShardingTest`（真实 DDL 下候选查询三条谓词缺一不可、**`ARCHIVED` 必须保持最高状态码**（`< ARCHIVED`
等价于「非归档」是索引区间推理的前提）、**删除冷行本身就是完成信号**、`deleteColdCopy` 只删一个会话的冷行且不碰清单表与 16 张
热分表）、`MedSessionReclaimConfigTest`（开关真的增删 Bean、`@Scheduled` 占位符键真实存在、**刻意没有冷静期键**）、
`MedSessionReclaimPropertiesTest`、`SessionReclaimReportTest`、`MedSessionReclaimSchedulerTest`（完成/拒绝/失败三种告警与
dry-run 静默），以及 `MedStorageAndLockIntegrationTest` 在真实 MySQL + Redis 上跑完整条链路：**用真实导出 + 搬回制造孤儿 →
回收它 → 活轨迹一行不少、读路径仍从热分表作答**，外加「有清单的冷副本一行不动」与「活行被抹掉后回收被拒」。
按项目惯例，关键守卫**先被亲眼看过它变红**：把包含关系检查短路成「照删不误」，变红的正好是拒绝类用例——
`MedSessionReclaimServiceTest$Refusals` 的三条（少一条消息、活轨迹为空、被拒的副本留在候选集里）加
`dryRunReportsRefusals`（dry-run 也必须报告拒绝），其余 26 条全绿；把候选查询里的
`NOT EXISTS (med_session_archive)` 去掉，变红的正好是 `SessionReclaimMapperShardingTest` 的两条候选用例
（`candidateQueryRequiresEveryPredicate`、`countMatchesTheSelection`），其余 5 条全绿；两处还原后重跑全绿。
新增的四个文档/告警守卫同样被看过变红：删掉三份文档里的小节标题、把配置前缀与告警名改名，四个套件各红一条。

#### 后台作业的运行账本与停摆检测（D53）

**补上的是一条结构性缺口，而不是一个功能。** D47 / D48 / D50 / D52 的四份文档都写着同一句话——「作业停了与医院没有
可清理的会话外观完全一样」——但四个作业**没有任何东西能回答「它上一次运行是什么时候」**：告警只在**失败**时发
（`-failed`），或在**真的做了事**时发（`-completed` INFO，安静的一夜什么都不发）。于是「作业健康且无事可做」与
「作业在三个月前就死了」的可观测面完全相同：零告警、零指标、零日志。

更根本的一条：**依赖作业运行才能产生的告警，永远无法发现作业没有运行**。各作业的 `-failed` 规则全部由作业自己发出，
所以它们对「作业整个停了」这一类故障结构性失明。

唯一沾边的既有信号是 `med_qa_alert_last_epoch_seconds`，而它的 javadoc、`docs/DEPLOYMENT.md` §7.4 与英文 README
都写着它「可用于 dead-man's-switch 规则」——**但这条规则从来不存在**，而且这个 gauge 的语义也做不到：它度量的是
「上次**告警**是什么时候」，而死信开关要回答的是「上次**评估**是什么时候」。一个运行正常的医院**不产生告警**，基于
它的开关会为一次正确的部署永久误报。这是阶段 8–12 那类偏差的第 7 次出现（**注释承诺了代码没有的行为**），也是本
项目第一次出现「**承诺的守卫在文件里连一行都没有**」的形态——前六次至少有一个写好了但没被调用的组件。三处错误承诺
在 D53 一并修正。

`MedJobRunLedger`（新包 `com.med.qa.job`）是各后台作业共用的一份运行账本（D55 起共五个）：每个作业在**装配时**注册一次（幂等），
此后每次运行——**无论跑完、被互斥挡下还是抛异常**——都记一条。它发布四个 Micrometer 计量：

| 指标 | 类型 | 含义 |
|---|---|---|
| `med_qa_job_last_run_epoch_seconds{component}` | gauge | 最近一次**尝试**的墙钟秒；**每种结局都刷新**，包括抢不到锁而让位的那些 |
| `med_qa_job_last_success_epoch_seconds{component}` | gauge | 最近一次**真正跑完 passes** 的墙钟秒；只有 `COMPLETED` 刷新 |
| `med_qa_job_expected_interval_seconds{component}` | gauge | 该作业被装配时的 `check-interval`（秒）——**规则拿它当阈值**，所以改配置不需要改规则 |
| `med_qa_job_runs_total{component,outcome}` | counter | 按结局计数的运行次数，`outcome` ∈ `COMPLETED` / `SKIPPED_LOCK_HELD` / `FAILED` |

**两条规则问的是两个不同的问题**：`MedQaBackgroundJobStalled`（warning，**按实例**，`time() - last_run > 2.5 ×
interval + 300`，`for: 15m`）回答「**这个 Pod 的调度线程是不是停了**」；`MedQaBackgroundJobNotCompleting`
（**critical**，**按集群** `max by (component)`，同一阈值）回答「**有没有任何副本真的在干活**」。**为什么必须分开**：
`last_run` 在 `SKIPPED_LOCK_HELD` 时也会刷新（抢不到锁是互斥在工作，不是实例停摆），所以一个**被泄漏的
`med:lock:session:*` 键**会让某个副本永久占着互斥，其余副本每轮都记 `SKIPPED_LOCK_HELD`——`last_run` 看起来完全
新鲜、四个作业却全部变成空转。只有 `last_success` 的**集群最大值**能发现它。`MedQaBackgroundJobNotCompleting` 因此
page：它是唯一一条**由数据的缺席产生**的信号，作业自己发出的任何告警都覆盖不了「作业什么都没发出」这种情况。

其余工程取舍：

- **标签叫 `component` 而不是 `job`**。Prometheus 把 `job` / `instance` 保留给抓取目标，默认 `honor_labels: false`
  下被采集指标里的同名标签会被改名成 `exported_job`，于是 `job=~"session-.*"` 的规则会**解析成功、采集成功、永远
  不匹配任何数据**——正是 D53 要消灭的那类静默失效。复用 `component` 还让选择器与 `med_qa_alert_total` 用同一套
  子系统命名，一块面板同时覆盖两者。
- **两个时间戳从注册那一刻起算**（不是 0）：刚启动的实例还没跑过任何一次，从 0 起算会让每条比较 `time()` 的规则在
  每次重启后的整个 `initial-delay` 里误报。代价是「一直没跑完」要等 2.5 个间隔才被报出来，与「调度器整个停了」
  同一个阈值。
- **注册的幂等是契约而不是优化**：第二次注册不得重置时间戳，否则「重新注册一次」就成了让停摆作业看起来活着的开关。
- **作业被关掉时不发布任何序列**，规则落空、不告警：**「故意关闭」是运维决策，不该被 page**。
- **账本自身没有任何开关**：它是「作业没跑」的唯一证据来源，能关掉它等于一次性关掉所有作业的可观测性。
- **告警监控器（`MedStorageAlertMonitor`）不在范围内**：它的存活是个先有鸡还是
  先有蛋的问题——告警链无法报告自己的生产者已死——只能由 `MedQaTargetDown` 在进程层面覆盖。这是**刻意的范围边界**，
  写进文档而不是留给读者猜。
- **看不见重启频率高于阈值的 Pod**：进程内心跳的固有边界，由 `up` 抖动加 `MedQaTargetDown` 覆盖。要一条抗崩溃循环的
  死信开关，只能把心跳落到进程之外。

守护测试：`MedJobRunLedgerTest`（注册幂等且**不重置**时间戳、两个时间戳在注册时都等于当前时刻——「重启后不误报」的
可执行版本、`SKIPPED_LOCK_HELD` 只刷新 `last_run`、`FAILED` 只刷新 `last_run`、三种结局各自计数、未注册的作业记录
直接拒绝、两个作业的标签互不串扰）、`MedJobRunTest`、`MedJobObservabilityConfigTest`（**所有作业全关时账本仍在**）、
各作业的 `*SchedulerTest`（三种结局分别记进账本，且抛异常时账本**先于**告警——用 `InOrder` 断言，因为告警链自己挂掉时不能
再把「作业跑过」这条唯一证据一起丢掉）、各作业的 `*ConfigTest`（**账本发布的 `expected-interval` 与 `@Scheduled` 占位符
读到的是同一个 `check-interval`**，占位符的字面回退一旦生效就会在这里变红）、`AlertingStackConfigTest`（规则里出现的
每个 `med_qa_job_*` 名字都必须属于 `MedJobRunLedger` 的常量、三个 gauge 必须都被引用、选择器必须匹配各作业的
component 且**不匹配**告警监控器的、抓取配置不得打开 `honor_labels`）。按项目惯例，新守卫**先被亲眼看过它变红**：
把账本改成只在 `COMPLETED` 时刷新 `last_run`、把注册改成每次都重置时间戳、把英文 README 的小节标题删掉，三处各让
对应用例变红，还原后重跑全绿。

#### 冷库规模与年龄上报（D54）

**D53 回答「作业还活着吗」，D54 回答「作业还跟得上吗」。** D47/D48/D50/D52 造出的冷热链路自此完整——
归档、导出、清理、回收各有守卫——但**没有任何指标说 `med_message_archive` 现在有多大、最老的数据有多旧**：
「回收在正常工作」与「回收追不上产生速度」的外观完全一样，安静一夜、零告警、零指标。D54 发布三个 gauge：

| 指标 | 类型 | 含义 |
|---|---|---|
| `med_qa_cold_store_rows` | gauge | 冷表当前行数（`COUNT(*)`） |
| `med_qa_cold_store_oldest_row_age_seconds` | gauge | 冷表最老一行的年龄（秒，由 `MIN(created_at)` 推出；空表为 `0`） |
| `med_qa_cold_store_reclaim_backlog` | gauge | 上一次**被允许删除**的回收运行留下的孤儿积压 |

并配一条规则 `MedQaColdStoreBacklogGrowing`（warning，`min_over_time(med_qa_cold_store_reclaim_backlog[24h]) > 0`，
`for: 6h`）：积压量**一整天从没降到过 0**。表达式刻意不用 `deriv()`——健康的排空每个采样点都读 `0`，对阶梯状
gauge 求导只添故障模式，不添问题；`min_over_time` 在采样稀疏时退化成「没有数据」而不是错误结论。

关键取舍：

- **行数与年龄是数据的事实，不是动作的事实**：导出与回收在每一轮**持有集群互斥锁**的运行之后都刷新它们，
  dry-run 也包括——只做测量的部署同样报告冷库有多大；让位的运行什么都不发，握着锁的那个副本在测。
- **积压量只由被允许删除的运行发布**（复用回收报告自己的 `remaining`，不新写扫描）：dry-run 的积压不可能
  下降，把它发出去会让规则永久误报那些**只测量**的部署。dry-run 回到 `true` 后 gauge 会保留上一次删除运行
  的数值，这是写明的取舍。
- **懒注册，没有开关**：三个 gauge 在**第一次测量时**才注册，作业全关的部署**一条序列都不发布**——预先导出
  的 `0` 会被读成「冷库是空的」，而这是一个没人验证过的断言。能关掉它们的开关等于关掉冷库唯一的规模信号。
- **只读元数据**：`COUNT(*)` 与 `MIN(created_at)`，不解码任何 Protobuf 正文，也不新增任何删除能力。
- **冷表最老一行不等于最老的孤儿**：表里也有清单认证的证据行，`MIN(created_at)` 覆盖整张表——它回答「冷库里
  最老的数据有多旧」，在孤儿占多数的表上就是「最老的孤儿待了多久」的元数据答案。

守护测试：`MedColdStoreMetricsTest`、`MedColdStoreMetricsConfigTest`、两个 `*SchedulerTest`（dry-run 只刷新
规模不发布积压——这条边界防的正是「只测量的部署被永久 page」）、`SessionReclaimMapperShardingTest`（两个聚合
在真实 H2 + ShardingSphere 上跑通）、`AlertingStackConfigTest`（规则里的每个 `med_qa_cold_store_*` 名字都
必须属于 `MedColdStoreMetrics` 的常量）。按项目惯例，新守卫**先被亲眼看过它变红**。

#### 审计日志的保留裁剪（D55）

**D53/D54 之后，最后一张只增不减的表是审计轨迹。** `AuditLogMapper` 的 javadoc 从 D23 起就写着这条轨迹只增不减，
并说明「保留裁剪属于一个有自己的授权、与产生它的请求路径无关的数据库级作业」——**但这个作业从来不存在**。于是
`med_audit_log` 每一被审计一次医疗操作就追加一行，从来没有任何代码删过一行：一个每天几千次问诊的医院，审计表
只增不减，既没有保留策略，也没有任何指标说它现在有多大。这是阶段 8–13 那类偏差（**注释承诺了代码没有的行为**）
的第 8 次出现，形态与 D53 相邻——被承诺的后台能力连一行代码都没有。

`MedAuditLogRetentionService` 把这个作业补上，与四个会话作业同形：

| 维度 | 决策 |
|---|---|
| 谁能删 | **只有定时器**。没有任何 HTTP 端点能触发裁剪——那正是 Mapper javadoc 排除的「请求路径删除」 |
| 删什么 | `created_at` 早于 `now - retention-days` 的行，跨全部租户；`DELETE … WHERE created_at < ? LIMIT ?`，单轮最多 `max-batches` 条这样的语句 |
| 凭什么删 | **保留窗口本身就是守卫**。审计行没有任何第二份副本，D50/D52 那套「删前证明别处还有」在这里不存在也不可能存在；所以 `retention-days` 有**下限 90 天**，配低了是**上下文启动失败**而不是静默裁剪 |
| 为什么不搬冷库 | V3 的注释论证过审计表刻意不含临床载荷——「把受保护信息复制进第二个有自己保留规则的存储是负债」。给审计行建冷库正是它反对的那件事 |
| 互斥 | Redisson `RLock`，键 `med:lock:audit-log:retention`（不可配置）；抢不到锁记 `skipped-lock-held`，一碰 MySQL 都不碰；Redis 不可达向上抛 |
| 默认 | `enabled=false` **且** `dry-run=true`；dry-run 一行不删，但报告的 `deleted` 是**精确的模拟值**（按 `min(剩余过期行, batch-size)` 逐批推算），运维拿它就能算出打开开关后要跑几轮 |
| 失败语义 | **批失败即整轮失败**（与四个会话作业「单候选失败不中断」刻意不同）：一批删不动通常意味着 MySQL 不舒服，部分报告只会少报损失 |
| V7 迁移 | `idx_med_audit_log_retention (created_at)`——保留扫描是仓库里第二条没有租户维度的查询，三条既有复合索引全部以 `tenant_id` 打头，服务不了 `created_at < ?` |

告警与可观测：`audit-log-retention-completed`（INFO，只删了东西且非 dry-run 才发）/
`audit-log-retention-failed`（warning，规则 `MedQaAuditLogRetentionFailed`）；作业注册为账本的**第五个作业**
（`component="audit-log-retention"`），因此 §7.14 两条停摆规则的选择器从 `session-.*` 扩成
`session-.*|audit-log-retention`——不扩的后果正是 D53 要消灭的那类静默失效：规则解析成功、采集成功、永不匹配
新作业。**刻意没有发布审计表规模 gauge**：审计表按设计就该增长，「是否跟得上」由每轮报告的 `remaining` 与账本
回答，一个没有规则消费的 gauge 是未验证的面。

守护测试：`MedAuditLogRetentionServiceTest`（锁被占不碰 MySQL、dry-run 零删除且模拟值精确、保留期下限被拒、
批失败整轮失败、只删早于截止线的行）、`AuditLogRetentionMapperShardingTest`（H2 + Flyway + ShardingSphere
真跑两条新语句）、`MedAuditLogRetentionPropertiesTest`、`MedAuditLogRetentionConfigTest`、
`MedAuditLogRetentionSchedulerTest`（三种结局记账本、抛异常时账本先于告警、dry-run 不发 completed）、
`AuditLogRetentionReportTest`，以及文档三件套与 `MedProductionStartupIntegrationTest` 的 V7 断言。按项目惯例，
新守卫**先被亲眼看过它变红**。

#### 审计查阅端点（D56）

**D55 之后，审计轨迹「能写、能删、不能读」。** `AuditLogMapper#selectPage` / `#countByCondition` 连同完整
XML 从 D23 起就写在仓库里，mapper 的 javadoc 与 V3 迁移的注释都用同一句话描述它们的用途——「audit
reviews filter by tenant/department/operator/action **over a time window**」，V3 的三条复合索引
（`(tenant_id, dept_id, created_at)` 及其 operator/action 变体）也正是为这种时间窗范围扫描而建。
**但这两个读方法至今没有任何生产调用方**：医院拿不到「上周谁动过这个会话」的答案，只能派人连库
`SELECT`。这是阶段 8–14 那类偏差（**注释承诺了代码没有的行为**）的第 9 次出现，形态与 D53 相邻——
被承诺的读能力连一个调用点都没有。

D56 把这两个方法接进调用链，且只补读、不新增任何写、删或度量面：

| 维度 | 决策 |
|---|---|
| 端点 | `GET /api/audit/logs`，`@RequireDept(source = QUERY, roles = STAFF)`——查阅操作轨迹是 staff 专属能力，患者不得读取；科室边界由 D22 拦截器保证，调用方只能看本科室 |
| scope | `tenantId` / `deptId` **必填**，由查询对象 `AuditLogPageQuery` 强制带进每条语句的 WHERE；**不新增任何按 auditId 直读的原语**（D41/D42 的教训） |
| 过滤器 | `operatorId` / `action` / `outcome` 可选，外加 mapper 与 V3 索引承诺的那半个过滤器——**时间窗 `createdFrom`（含）/ `createdTo`（不含）**，与 D55 保留裁剪的截止线同一套半开口径 |
| 分页 | 默认页大小 20、上限 100（`med.audit.default-page-size` / `med.audit.max-page-size`，与 `MedSessionProperties` 同形同默认值）；越页返回**空页带真实总数**而不是错误 |
| 留痕 | `@MedAudit(action = "AUDIT_LOG_LIST")`：一个不能被审计的审计查阅接口不是证据 |
| 响应 | `AuditLogResponse` 逐字段镜像存储实体，**不做文本脱敏**——轨迹里只有标识符与结局，没有临床正文 |
| 刻意不做 | 不加 Swagger 分组（端点由默认文档服务）、不建冷库或导出（V3 的论证正好反对它）、不发布审计表规模 gauge（D55 的同款取舍） |

守护测试：`AuditLogServiceTest`（过滤器透传、时间窗、越页空页、超限 `BAD_REQUEST`、MySQL 故障
`STORAGE_ERROR`）、`AuditLogControllerTest`（空 scope 拒绝、过滤器组装、DTO 映射、staff-only 与
`@MedAudit` 装配断言）、`AuditLogPageQueryTest`（scope 必填、半开窗口、越界窗口与负边界拒绝）、
`AuditLogMapperShardingTest` 扩展时间窗用例（H2 + ShardingSphere 真跑两条语句，钉住 `>=` / `<` 的半开
语义）、`MedAuditPropertiesTest` 扩展分页边界，以及文档三件套与三个文档守卫的 D56 断言。按项目惯例，
新守卫**先被亲眼看过它变红**。

---

## RAG 管线

```
入库：文档原文 + tenant_id / dept_id / patient_id 标签
        │  metadata-mode=NONE：只嵌入正文，标签不进向量
        ▼
检索：PgVectorStore 稠密召回 ─┐
      关键词通道（同表 SQL）  ─┴─► RRF 融合（k=60）─► 作用域复核（fail closed）
        │
        ▼
生成：QuestionAnswerAdvisor 把命中证据拼进提示词
        │  MedSourceCapturingAdvisor 读回同一批文档 → SSE sources
        ▼
评估：252 例 golden set + 聚合质量门禁
```

### 1. 入库与隔离

- `POST /api/rag/documents/ingest` 仅 STAFF 可调。文档按原文入库，不切分、不做文本归一化、不抽取实体；可见范围只由入库时写入的 `tenant_id / dept_id / patient_id` 元数据标签决定。
- `spring.ai.openai.embedding.metadata-mode` 固定为 `NONE`：只把正文送进 embedding，隔离标签留在元数据里供 JSONPath 谓词过滤。该值刻意不做成环境变量，且 `EmbeddingModelConfig` 在属性缺失时回落到 `NONE`，而不是 Spring AI 的默认值 `EMBED`（详见「检索元数据不进入向量文本（D45）」）。
- 过滤谓词由 `MedRetrievalFilters` 从 `MedDocumentScope` 生成；检索结果返回后，`MedRetrievalService#enforceScope` 会逐条复核标签，发现任何越权文档即以 `INTERNAL_ERROR` 中止检索，而不是静默丢弃。
- 向量表与 HNSW / COSINE 索引由官方 `PgVectorStore` 懒建；连接池由 `MedPgVectorJdbc` 自持且**不是** DataSource Bean。向量列宽度由 `MED_EMBEDDING_DIMENSIONS`（默认 1536）决定，必须与 embedding 模型一致。
- 安全护栏：`topK` 默认 4、上限 50；`similarityThreshold` 默认 0.0（接受全部）；查询文本长度上限 1000；入库单批 25 篇、单次最多 500 篇、单篇正文上限 20000 字符。

### 2. 混合检索与 RRF

| 通道 | 实现 | 说明 |
|---|---|---|
| 稠密向量 | 官方 `PgVectorStore` + 配置的 `EmbeddingModel` | 余弦相似度、Top-K、JSONPath 过滤由官方 store 在 PostgreSQL 内完成 |
| 关键词 | `MedPgVectorKeywordSearch` | 直接查同一张向量表的 `id / content / metadata`；SQL 只带隔离谓词并 `LIMIT 1000` 防全表扫描；读出行再过一遍 `MedRetrievalFilters` 与 `MedMetadataFilter` |
| 融合 | `MedLexicalFusion` → `MedDocumentRankFusion` / `ReciprocalRankFusion` | `score(d) = Σ 1 / (k + rankᵢ(d))`，`k` 来自 `med.retrieval.hybrid.rrf-k`（默认 60）；按文档 id 去重后排序并截断到 `topK` |

- 关键词通道的切词由 `MedQueryTokenizer` 完成：中文按字符二元组（单字成组时取单字），拉丁文与数字连续串转小写，标点与空白作分隔符；打分是「命中的问题词数 / 问题词总数」的覆盖比例，零命中不返回，同分按文档 id 升序。
- **关键词通道不是 BM25**：没有倒排索引、没有 IDF、没有词频饱和，也不维护第二份关键词索引。它只是当前语料规模下的词法召回增益，详见[设计取舍与已知限制](#设计取舍与已知限制)。
- **回退语义**：`MED_RETRIEVAL_HYBRID_ENABLED=false`、没有关键词通道、关键词通道抛异常（如数据库不可用）、稠密结果为空、或关键词无命中时，都原样返回稠密结果；关键词通道是增益而不是依赖，不会让一次问诊失败。
- **失败语义**：Embedding 失败映射为 `LLM_SERVICE_ERROR`，索引查询失败映射为 `STORAGE_ERROR`；检索不会在失败时降级为空列表（「没有证据」与「语料里确实没有」必须可区分）。

### 3. 引用接地

- `MedRagAdvisorFactory` 按问诊 scope 构造官方 `QuestionAnswerAdvisor`，复用生产的 `MedRetrievalService`（混合检索、Top-K、阈值与隔离都只有一套实现），再用 `MedSourceCapturingAdvisor` 装饰。
- 官方 advisor 在 `before` 阶段完成检索并把证据写入 `ChatClientRequest` 上下文后，装饰器读取同一批 `Document` 并压缩为 `MedSourceReference`（`id` / `title` / `source` / `score` / `snippet`），不读库、不重排。
- `ChatStreamService` 把引用列表作为 `ChatStreamEvent.SOURCES` 发出，控制器在首个 `message` 之前映射成 SSE `sources` 事件；没有命中时不发送该事件。

### 4. 检索质量评估

评估使用一份**冻结的 golden set**（`src/test/resources/rag/retrieval-baseline.json`，当前 **252 例，`version` 为 3**）和一份**冻结语料**（`RetrievalBaselineCorpus`，6 篇文档）。每条用例带 `source` 记录出处，可被追问「凭什么存在」。组件全部只做测量：

| 用例断言 | 字段 | 防的回归 |
|---|---|---|
| 召回 | `expectedDocumentIds` + `minRecall` | 过滤条件吃掉本该返回的文档 |
| 排序 | `expectedTopDocumentId` | 文档都在，但最相关的那条不在第一位 |
| 隔离 | `forbiddenDocumentIds` | 不该出现的文档出现（跨患者 / 科室 / 租户泄漏） |

`expectedDocumentIds` 为空是合法的**反向用例**：必须同时声明 `minRecall: 0.0` 与非空的 `forbiddenDocumentIds`，用于抓「标签过滤失效」。`MedRetrievalBaselineLoader` 拒绝未知字段并给出 JSON 路径；`MedRetrievalBaselineEvaluator` 把用例交给生产的 `MedRetrievalService` 执行，只比较文档 ID；用例问题文本不进入日志、报告或 `toString()`。

**聚合门禁** `RetrievalQualityGate` 在离线门禁与真实 PostgreSQL + pgvector 集成评测中同时执行：

| 指标 | 阈值 |
|---|---|
| mean recall | ≥ 0.99 |
| MRR | ≥ 0.99 |
| mean NDCG@10 | ≥ 0.99 |

当前实测（无 Docker，`./mvnw verify` 中由 `MedRetrievalBaselineQualityGateTest` 与 `MedHybridRetrievalEvaluationTest` 输出）：

| 场景 | 用例数 | mean Recall | MRR | mean NDCG@10 | 说明 |
|---|---|---|---|---|---|
| 离线门禁（冻结语料 + 确定性 embedding，纯向量 / 混合） | 252 | 1.0000 | 1.0000 | 1.0000 | 门禁阈值 0.99；引用命中率 0.9933，拒答率 0.8704 |
| 带干扰文档：纯向量 → 混合 RRF | 252 | 1.0000 → 1.0000 | 0.9680 → 0.9949 | 0.9714 → 0.9941 | 关键词通道把无关干扰文档挡在排序之外 |
| 真实 PostgreSQL + pgvector 集成评测 | 252 | 需 Docker | 需 Docker | 需 Docker | `MedRetrievalBaselineIntegrationTest`，由 CI `integration` job 执行 |

```powershell
# 离线检索测试（含 252 例门禁与混合检索对比；无需 Docker）
.\mvnw.cmd "-Dtest=MedRetrievalBaseline*Test" test
.\mvnw.cmd "-Dtest=MedHybridRetrievalEvaluationTest" test
```

> 评测使用确定性的 `DeterministicEmbeddingModel` 替身：相似度、Top-K、排序与过滤求值发生在真实 `PgVectorStore` / PostgreSQL（集成测试）或等价的余弦替身（离线测试）里，验证的是「检索、过滤、融合与排序链路」；它不代表真实 embedding 模型在真实语料上的语义质量，更换模型或语料后应重新评估。更完整说明见 [`docs/评测.md`](./docs/评测.md)。

---

## MCP 工具

除了 REST 接口，本服务还能作为 **MCP Server**（Model Context Protocol）把能力暴露给外部 AI 客户端 /
Agent。实现来自 Spring AI 2.0.1 官方 MCP starter，工具用 `@McpTool` / `@McpToolParam` 注解声明，
见 `com.med.qa.mcp.MedMcpTools`。

### 默认关闭

`spring.ai.mcp.server.enabled` 默认是 `false`（`MED_MCP_ENABLED`）：不注册 MCP server，也不在现有端口上
多出任何路由。打开后 MCP 端点挂在**现有的 `server.port`** 上，不会另起端口：

```bash
# STREAMABLE（默认）/ STATELESS / SSE 由 MED_MCP_PROTOCOL 选择
MED_MCP_ENABLED=true MED_MCP_PROTOCOL=STREAMABLE MED_MCP_ENDPOINT=/mcp java -jar springai-med-qa.jar
```

| 传输 | 配置 | 说明 |
|---|---|---|
| streamable HTTP | `MED_MCP_PROTOCOL=STREAMABLE`（默认），端点 `MED_MCP_ENDPOINT`（默认 `/mcp`） | 推荐；一次 POST 完成 JSON-RPC 交互 |
| stateless HTTP | `MED_MCP_PROTOCOL=STATELESS` | 无 session 状态，适合无状态网关 |
| SSE（旧） | `MED_MCP_PROTOCOL=SSE`，`MED_MCP_SSE_ENDPOINT` / `MED_MCP_SSE_MESSAGE_ENDPOINT` | Spring AI 2.0 已把 SSE 属性标记为 deprecated，仅兼容旧客户端 |
| stdio | `MED_MCP_STDIO=true` | 不占端口；不经过 HTTP 过滤器，**没有认证主体**，工具会 fail closed（见下） |

### 客户端连接

HTTP 传输与 REST 接口共用同一套认证：请求头带有效的 API Key（默认 `X-API-Key`），否则在 MCP 层之前
就被 `ApiKeyAuthFilter` 拒绝（401）。一个通用的 MCP 客户端配置形如：

```json
{
  "mcpServers": {
    "med-qa": {
      "url": "http://localhost:8080/mcp",
      "headers": { "X-API-Key": "<your-key>" }
    }
  }
}
```

stdio 传输没有 HTTP 请求，也就没有 API Key 可解析；工具在找不到认证主体时一律拒绝，
不会退化成匿名查询。

### 工具一览

| 工具 | 作用 | 入参 | 隔离 |
|---|---|---|---|
| `med_search_knowledge` | 在医疗知识库做语义检索，返回命中片段的文档标识、标题、来源、相似度 | `query`（必填）、`patientId`、`topK`、`similarityThreshold`、`includeSharedDocuments` | 租户/科室来自认证身份；`patientId` 只能收窄到调用者有权访问的患者 |
| `med_get_session_record` | 按会话 id 读取患者会诊记录（完整轨迹 + 读取来源 + 规范摘要） | `sessionId`（必填） | 跨租户/科室按不存在上报；患者只能读自己的会话 |
| `med_list_patient_sessions` | 按患者 id 分页列出会诊会话 | `patientId`、`page`、`size` | 患者只能列自己；医生限本科室 |

工具参数里**没有 tenantId / deptId**：范围和 REST 接口一样只来自认证身份（D41/D42 的模型），
客户端无法通过改参数扩大可见范围。返回内容沿用 REST 的视图对象（`MedSourceReference`、
`SessionResponse`、`TranscriptResponse`），不额外复制临床正文。

### 验证

- `MedMcpToolsTest`：入参校验、身份收窄、无主体拒绝、下游零交互。
- `MedMcpToolProtocolTest`：用官方 `SyncMcpToolProvider` 走一遍「注解 → MCP Tool 规范 → 参数绑定 →
  CallToolResult」的最小往返（含缺参错误）。
- `MedMcpHttpContractTest`：在无状态 HTTP 传输上用 MockMvc 真实走
  `ApiKeyAuthFilter → /mcp → @McpTool → 下游服务`，并验证没有 API Key 时在 MCP 层之前就被拒绝。

---

## 会话生命周期与后台作业

会话从问诊到冷热分层，由五个后台作业 + 审计日志保留裁剪串起来。**默认全部关闭、`dry-run=true`**：启用能力仍只出报告，不会在未读报告前改动或删除任何临床数据；每个作业单独 `enabled` / `dry-run` 双开关，独立定时与 Redisson 锁。各作业的守卫、计数与守护测试细节见 API 一览下的 D47–D56 小节。

| 作业 | 配置前缀 | 做什么 | 关键守卫 |
|---|---|---|---|
| 陈旧会话归档（D47） | `MED_SESSION_RETENTION_*` | 把超过空闲阈值无人触碰的 `ACTIVE` 会话置为 `ARCHIVED`，并驱逐其 Redis 窗口 | 归档条件写进同一条 UPDATE；会话锁叠加；不删任何消息 |
| 冷归档导出与校验（D48） | `MED_SESSION_ARCHIVE_*` | 把已归档会话轨迹按 Protobuf 编码复制到非分片 `med_message_archive`，读回比对后再写 manifest（消息数 + SHA-256） | 冷副本必须先复现摘要；热轨迹只读；不删热行 |
| 热分表清理（D50） | `MED_SESSION_PURGE_*` | 删除已认证冷副本对应的 16 分表热行（项目内唯一删临床数据的作业） | 冷副本先校验、热行再校验；`min-archived-age=7d` 冷静期；只删 `med_message` |
| 误归档搬回（D51） | `POST /api/sessions/{id}/restore` | 把误归档会话搬回热层并退役其导出认证；7 天冷静期内可回退 | 冷副本必须可回退；搬回后清理归档关联 |
| 孤儿冷副本回收（D52） | `MED_SESSION_RECLAIM_*` | 删除搬回后遗留、再无引用的冷副本 | 包含性校验：热轨迹必须包含冷副本全部消息；只删冷副本，不碰 manifest |
| 审计日志保留裁剪（D55） | `MED_AUDIT_LOG_RETENTION_*` | 按保留期裁剪 `med_audit_log`，是审计表唯一的删除路径 | 保留期下限 90 天；无请求路径调用方；同样双开关 |

- **运行账本（D53）**：每次运行记录「装配上下文 / 开始时间 / 结束时间 / 结果 / 跳过与拒绝计数 / 失败原因」；作业停摆（到点未跑）由 `MedJobRunLedger` 上报并触发告警。
- **冷库规模（D54）**：`MedColdStoreMetrics` 上报冷库行数、字节与最老记录年龄，供容量趋势与回填进度判断；不发布审计表规模 gauge。

---

## 错误码

| Code | 含义 | 典型场景 |
|---|---|---|
| `0` | 成功 | |
| `40000` | 参数校验失败 | `session` / `message` 缺失、topK 越界（身份字段是可选的一致性声明，见 D41）；未确认的部门级 RAG 删除（见 D42） |
| `40100` | 未认证 | 缺少或无效的 `X-API-Key` |
| `40300` | 无权限 | 患者跨会话访问、跨科室访问、请求体声明的身份与 API Key 不一致（D41 / D42）、非 STAFF 调用 `/api/rag/**` |
| `40400` | 资源不存在 | 会话不存在 |
| `40500` | 方法不允许 | |
| `40900` | 会话锁占用 | 并发写入同一会话，稍后重试 |
| `42900` | 触发限流 | Redisson `RRateLimiter` 令牌耗尽 |
| `50000` | 内部错误 | |
| `50201` | LLM / Embedding 服务不可用 | 模型网关超时或返回错误 |
| `50301` | 存储不可用 | MySQL / Redis 故障 |

> 失败语义分层：`IllegalArgumentException` = 调用方编程错误；`BizException`（带 ErrorCode）= 业务错误。
> 缓存读降级为 miss（MySQL 是真相源）；锁与限流绝不静默降级。

---

## 环境变量

| 变量 | 默认值 | 说明 |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `dev` | 生效 profile（`dev` / `prod`） |
| `SERVER_PORT` | `8080` | 服务端口 |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_DATABASE` | `localhost` / `6379` / `0` | 缓存、锁、限流共用 |
| `MED_MYSQL_HOST` / `MED_MYSQL_PORT` / `MED_MYSQL_DATABASE` | `127.0.0.1` / `3306` / `med_qa` | ShardingSphere 数据源 + Flyway 迁移目标（同一套坐标） |
| `MED_MYSQL_USERNAME` / `MED_MYSQL_PASSWORD` | `med_qa` / `med_qa` | 应用账号 + 迁移账号 |
| `MED_MIGRATION_URL` | 空 | 可选，整串 JDBC URL 覆盖（留空则用上面的坐标拼装） |
| `MED_MIGRATION_LOCATIONS` | `classpath:db/migration` | Flyway 迁移脚本位置 |
| `OPENAI_BASE_URL` / `OPENAI_API_KEY` | `https://api.openai.com` / 空 | 兼容任意 OpenAI 协议网关 |
| `MED_EMBEDDING_MODEL` / `MED_EMBEDDING_DIMENSIONS` | `text-embedding-3-small` / `1536` | 需与 pgvector 向量列宽度一致 |
| `MED_SECURITY_ENABLED` / `MED_SECURITY_REQUIRE_AUTH` | `true` / `true` | API Key 认证开关 |
| `MED_SECURITY_DEPT_SCOPE_ENABLED` | `true` | 科室注解权限开关 |
| `MED_SECURITY_HEADER` | `X-API-Key` | 认证头 |
| `MED_RATE_LIMIT_ENABLED` | `true` | 限流开关（离线测试置 `false`） |
| `MED_AUDIT_ENABLED` | `true` | 审计落库开关 |
| `MED_CACHE_TTL` / `MED_CACHE_MAX_MESSAGES` | `30m` / `200` | 会话缓存窗口 |
| `MED_CHAT_MAX_MESSAGES` | `20` | 短期记忆窗口 |
| `MED_CHAT_STREAM_HEARTBEAT` / `MED_CHAT_STREAM_TIMEOUT` | `15` / `120` | SSE 心跳与超时（秒） |
| `MED_LOCK_WAIT_TIME` / `MED_LOCK_LEASE_TIME` / `MED_LOCK_WATCHDOG_TIMEOUT` | `3s` / `0s` / `30s` | 会话锁（lease 0 = 看门狗续期） |
| `MED_SESSION_DEFAULT_PAGE_SIZE` / `MED_SESSION_MAX_PAGE_SIZE` | `20` / `100` | 会话列表缺省页大小与请求上限 |
| `MED_SESSION_MAX_TITLE_LENGTH` | `200` | 会话标题长度上限（保护 `med_session` 的 `VARCHAR(255)` 列） |
| `MED_SESSION_PURGE_MIN_ARCHIVED_AGE` | `7d` | 热分表清理的最小归档年龄：该窗口内 `restore` 仍可搬回，过期后只能经冷副本读取 |
| `MED_SESSION_RETENTION_ENABLED` / `MED_SESSION_RETENTION_DRY_RUN` | `false` / `true` | 陈旧会话自动归档（默认关闭且只报告，见 D47） |
| `MED_SESSION_ARCHIVE_ENABLED` / `MED_SESSION_ARCHIVE_DRY_RUN` | `false` / `true` | 已归档会话轨迹冷归档导出（默认关闭且只报告，见 D48） |
| `MED_SESSION_PURGE_ENABLED` / `MED_SESSION_PURGE_DRY_RUN` | `false` / `true` | 已认证冷副本的热分表清理（默认关闭、只报告、且有 7 天冷静期，见 D50） |
| `MED_SESSION_RECLAIM_ENABLED` / `MED_SESSION_RECLAIM_DRY_RUN` | `false` / `true` | 孤儿冷副本回收（默认关闭且只报告，**刻意没有冷静期**：它不摧毁任何能力，见 D52） |
| `MED_SESSION_RETENTION_IDLE_THRESHOLD` / `MED_SESSION_RETENTION_BATCH_SIZE` / `MED_SESSION_RETENTION_MAX_BATCHES` | `24h` / `100` / `10` | 陈旧阈值与单次运行的批量上限 |
| `MED_SESSION_RETENTION_CHECK_INTERVAL` / `MED_SESSION_RETENTION_INITIAL_DELAY` | `1h` / `5m` | 保留策略轮询间隔与启动宽限期 |
| `MED_AUDIT_LOG_RETENTION_ENABLED` / `MED_AUDIT_LOG_RETENTION_DRY_RUN` | `false` / `true` | 审计日志保留裁剪（默认关闭且只报告，见 D55） |
| `MED_AUDIT_LOG_RETENTION_DAYS` | `365` | 保留窗口（天），**下限 90 天**，低于下限上下文启动失败 |
| `MED_AUDIT_LOG_RETENTION_BATCH_SIZE` / `MED_AUDIT_LOG_RETENTION_MAX_BATCHES` | `500` / `5` | 单条删除语句的行数上限与单次运行的语句数上限 |
| `MED_AUDIT_LOG_RETENTION_CHECK_INTERVAL` / `MED_AUDIT_LOG_RETENTION_INITIAL_DELAY` | `24h` / `15m` | 裁剪轮询间隔与启动宽限期 |
| `MED_AUDIT_DEFAULT_PAGE_SIZE` / `MED_AUDIT_MAX_PAGE_SIZE` | `20` / `100` | 审计查阅端点分页口径：缺省 `size` 时的页大小与请求上限，超限是 400 而不是无界扫描（见 D56） |
| `MED_PGVECTOR_URL` / `MED_PGVECTOR_USERNAME` / `MED_PGVECTOR_PASSWORD` | `jdbc:postgresql://localhost:5433/med_vector` / `med` / `med` | RAG 向量库连接（连接池由 `MedPgVectorJdbc` 自持，**不是** DataSource Bean） |
| `MED_PGVECTOR_TABLE` / `MED_PGVECTOR_SCHEMA` | `med_document_vector` / `public` | 向量表与 schema（必须是合法 SQL 标识符） |
| `MED_PGVECTOR_POOL_SIZE` / `MED_PGVECTOR_CONNECTION_TIMEOUT_MS` / `MED_PGVECTOR_INITIALIZE_SCHEMA` | `4` / `3000` / `true` | 连接池大小、连接超时与建表开关 |
| `MED_RAG_TOP_K` / `MED_RAG_MAX_TOP_K` / `MED_RAG_SIMILARITY_THRESHOLD` | `4` / `50` / `0.0` | 检索参数 |
| `MED_RAG_INGEST_BATCH_SIZE` / `MED_RAG_INGEST_MAX_DOCUMENTS` | `25` / `500` | 入库上限 |
| `MED_RAG_INGEST_MAX_CONTENT_LENGTH` | `20000` | 单篇正文字符上限 |
| `MED_RAG_MAX_QUERY_LENGTH` | `1000` | 检索问题文本字符上限 |
| `MED_RAG_ADVISOR_ORDER` | `1` | RAG 顾问在顾问链中的顺序 |
| `MED_RETRIEVAL_HYBRID_ENABLED` / `MED_RETRIEVAL_HYBRID_RRF_K` | `true` / `60` | 混合检索开关与 RRF 平滑常数；关键词通道无命中或异常时退回纯向量 |
| `MED_MCP_ENABLED` | `false` | MCP Server 总开关；默认关闭，打开后复用现有端口（见「MCP 工具」） |
| `MED_MCP_PROTOCOL` / `MED_MCP_ENDPOINT` | `STREAMABLE` / `/mcp` | MCP 传输协议与 HTTP 端点 |
| `MED_MCP_SSE_ENDPOINT` / `MED_MCP_SSE_MESSAGE_ENDPOINT` | `/sse` / `/mcp/message` | SSE 传输的两个端点（旧传输，2.0 已标记 deprecated） |
| `MED_MCP_STDIO` | `false` | stdio 传输；无 HTTP 认证主体，工具会 fail closed |
| `MED_MCP_NAME` / `MED_MCP_VERSION` | `springai-med-qa` / `1.0.0` | MCP server 自报的名字与版本 |
| `MED_MCP_INSTRUCTIONS` | 内置说明 | MCP server 向客户端描述自身能力的指令文本 |
| `MED_ALERT_ENABLED` | `true` | 告警链路总开关（`false` 时不注册任何告警 Bean） |
| `MED_ALERT_CHECK_INTERVAL` / `MED_ALERT_INITIAL_DELAY` | `60s` / `30s` | 存储探针轮询间隔与启动宽限期 |
| `MED_ALERT_COOLDOWN` | `10m` | 同一 `code:component` 指纹的抑制窗口（`0` 关闭去重） |
| `MED_ALERT_MINIMUM_SEVERITY` | `INFO` | 告警级别下限（提到 `WARNING` 可静默恢复通知） |
| `MED_ALERT_KEY_PREFIX` | `med:alert:` | 去重 Map 的 Redis 命名空间 |

完整运维说明见 [部署手册](./docs/DEPLOYMENT.md)。

---

## 快速开始

### 方式一：Docker Compose 全栈（推荐）

```bash
# 一条命令拉起 mysql + redis + pgvector + app（应用依赖各存储健康检查通过后才启动）
docker compose up -d

# 观察启动日志
docker compose logs -f app

# 验证
curl http://localhost:8080/actuator/health
open http://localhost:8080/swagger-ui.html
```

> Compose 默认关闭认证 / 限流（`MED_SECURITY_ENABLED=false` 等），开箱即跑；生产部署请见部署手册。

### 方式二：本地 Maven 开发

```bash
# 使用内置 Maven Wrapper，无需预装 Maven；JDK 21+
./mvnw clean verify          # 编译 + 全量单测 + JaCoCo 覆盖率

# 只起 Redis（缓存/锁）与 pgvector（向量库），MySQL 用本地实例
docker compose up -d redis pgvector

# 启动应用
./mvnw spring-boot:run
```

> 单测使用 H2 内存库与 Mockito 替身，无需任何中间件即可全绿；
> Testcontainers 集成测试在无 Docker 守护时自动跳过。

### 方式三：Vue 聊天端（可选）

后端在 8080，前端在 `web/`（Vue 3 + Vite，开发服务器默认 5173，`/api` 代理到 8080）：

```bash
cd web
npm install
npm run dev
```

界面填写 API Key、租户、科室、患者后即可新建会话、流式问诊并查看引用来源；构建产物在 `web/dist/`。说明见 [`web/README.md`](./web/README.md)。

### 首次体验（可选）

```bash
# 1) 建会话
curl -X POST http://localhost:8080/api/sessions \
  -H 'Content-Type: application/json' \
  -d '{"tenantId":"t-1001","deptId":"dept-cardio","patientId":"pat-7731","title":"高血压复诊"}'

# 2) 流式问诊（SSE）
curl -N -X POST http://localhost:8080/api/chat/stream \
  -H 'Content-Type: application/json' \
  -d '{"tenant":"t-1001","dept":"dept-cardio","session":"sess-9f2c1a","patientId":"pat-7731","message":"服用 ACE 抑制剂期间能吃布洛芬吗？"}'
```

---

## 测试与覆盖率

| 项 | 说明 |
|---|---|
| 单测 | JUnit 5 + Mockito，外部依赖全部 mock 或 H2 替身，`mvn test` 离线全绿 |
| 构建类守护测试 | 解析 `pom.xml` / `Dockerfile` / `docker-compose.yml` / `.github/workflows/*.yml` 断言关键契约 |
| 跨组件契约测试 | 断言**组件之间**真的接上了，而不是只测单个组件：`ApplicationProfileContractTest`（按 profile 优先级绑定实际生效的配置值，D40）、`StreamingIdentityContractTest`（真实 API Key → principal → 控制器 → 服务 → 守卫整条链，D41）、`RagAdminAuthorizationContractTest`（同一套链路在 `/api/rag/**` 上重跑一遍，D42）、`EmbeddingMetadataContractTest`（绑定生效的 `metadata-mode` 并用真实 Spring AI formatter 演示标签是否进向量，D45）、`ChatSessionMapperRetentionShardingTest`（真实 DDL 下验证归档语句自身携带陈旧谓词，D47）、`SessionArchiveMapperShardingTest`（真实 DDL 下验证冷归档的候选查询、幂等拷贝与 BLOB 逐字节往返，D48）、`SessionPurgeMapperShardingTest`（真实 DDL 下验证候选查询四条谓词缺一不可、`markPurged` 的 CAS 语义与「只删一个会话的一个分片、不碰冷表」，D50）。 |
| 集成测试 | `src/test/java/com/med/qa/integration`：Testcontainers 拉起真实 MySQL 8.0.36 + Redis 7-alpine 跑通存储/锁链路（D30），拉起 PostgreSQL 16 + pgvector 跑通 RAG 标签检索链路（D36）与检索质量基线（D39） |
| 集成测试跳过开关 | 无 Docker 时默认整类禁用（本地便利）；一旦声明 Docker 必需则改为**硬失败**，见下表 |
| 覆盖率 | JaCoCo 绑定 `verify`，报告位于 `target/site/jacoco/index.html` |
| 覆盖率门禁 | `jacoco-coverage-gate` 执行（`verify` 阶段，`haltOnFailure`）：指令 ≥ 90%、分支 ≥ 80%、行 ≥ 90%，阈值以 `jacoco.min.*` 属性声明；不达标直接 BUILD FAILURE，CI 无法合入 |
| 本次实测 | `./mvnw verify` 实测 `Tests run: 2096, Failures: 0, Errors: 0, Skipped: 35`（35 个为需要 Docker 的 Testcontainers 集成用例）；JaCoCo 指令 95.12%、分支 86.41%、行 95.72% |

```bash
./mvnw clean verify          # 全量单测 + 覆盖率报告 + 门禁校验
./mvnw clean test            # 仅跑单测（不触发门禁）
./mvnw test -Dtest='com.med.qa.integration.*IntegrationTest' -DfailIfNoTests=true   # 仅跑集成测试
```

### 集成测试「不许静默跳过」开关（D35）

集成套件曾经可以**悄悄把自己跳过**：Docker 探测返回 false 时 `DockerAvailableCondition` 直接把整个测试类标为 skipped，构建依然全绿，真实中间件断言一次都没跑。D34 查出的两个「服务在任何环境都起不来」的缺陷正是这样躲过了每一次构建。

因此跳过行为被显式化：只有**没人声明 Docker 必需**时才允许跳过。

| 开关 | 形式 | 默认 | 说明 |
|---|---|---|---|
| `med.test.integration.required` | JVM 系统属性（优先级高） | 未设置 | `-Dmed.test.integration.required=true` 声明 Docker 必需 |
| `MED_TEST_INTEGRATION_REQUIRED` | 环境变量 | 未设置 | CI 集成阶段用它置位 |

取值 `true` / `1` / `yes` / `on`（大小写不敏感）为真。系统属性一旦出现就覆盖环境变量，所以本机可以用 `-Dmed.test.integration.required=false` 强制退回「可跳过」。声明必需而 Docker 不可用时，集成测试在 `@BeforeAll` 抛出 `IllegalStateException` 并直接点名这个开关，而不是报告 skipped。

被门禁守护的构建契约同样有单测覆盖：`com.med.qa.ci.CoverageGateConfigTest` 用 DOM 解析 `pom.xml`，断言门禁执行存在、绑定 `verify`、三个计数器阈值均来自属性且落在 `[0,1]` 区间；`com.med.qa.ci.CiIntegrationStageConfigTest` 解析 `.github/workflows/ci.yml`，断言集成阶段存在、导出必需开关、限定 `-Dtest` 选择集合并开启 `failIfNoSpecifiedTests` / `failIfNoTests`、镜像层缓存键随镜像坐标变化、且全程没有 `continue-on-error` 逃生口。

### RAG 检索的真实中间件验证（D36）

`MedRagRetrievalIntegrationTest` 用 Testcontainers 起一个真实 PostgreSQL + pgvector，把 RAG 链路整条接上去：`VectorStoreConfig.buildVectorStore` 造出的官方 `PgVectorStore`、它建出来的向量表与 HNSW 索引、写进 PostgreSQL 的文档行、由官方 store 翻译的 JSONPath 过滤，以及 `MedDocumentService` / `MedRetrievalService` / `MedRagAdvisorFactory` 装配的官方 `QuestionAnswerAdvisor`。断言覆盖：科室/患者元数据过滤、租户隔离、跨科室隔离、科室级检索只返回指南不返回病历、`QuestionAnswerAdvisor` 只把范围内的证据拼进提示词、以及 `deleteByScope` 的删除边界。

唯一被替身顶掉的是 Embedding 网关（`DeterministicEmbeddingModel`）：真实 `EmbeddingModel` 是打外部模型 API 的 HTTP 客户端，测试里既拿不到凭据也无法保证可复现。替身只做「文本 → 向量」这一件事，相似度计算、Top-K、排序与过滤求值全部仍然发生在 PostgreSQL 里——所以检索行为本身依然是被真实验证的。

标识符带连字符（`dept-cardio`、`patient-rag-1`）是刻意的：它们曾经在 RediSearch 的 TAG 语法里触发过静默丢文档的缺陷，现在用来证明 JSONPath 路径原样比较、不需要转义。

### 检索质量回归基线（D39）

D37 让坏索引**可见**、D38 让它**可修**，但两者回答的都是「索引这一层是否正常」。真正交付给医生的是**检索质量**：同一个问题，昨天能召回的病历今天还在不在、排序有没有变差、范围内该返回的是不是还在。这三件事出问题时，不会有任何探针变红——服务健康、接口 200、索引存在且 TAG Schema 一致，只是召回的证据少了或排序塌了。

D39 把这件事变成 CI 里会失败的断言：一份**冻结的金标问题集**（`src/test/resources/rag/retrieval-baseline.json`）配一份**冻结的语料**（`RetrievalBaselineCorpus`），在真实 PostgreSQL + pgvector 上把整个集合跑一遍，任何一条不达预期就让构建失败。金标集当前是 **252 条**（`version` 为 `3`），每条用例都带 `source` 记录它的出处（某篇文档的标题 / 小节 / 关键词 / 同义改写，或手写用例的类别），因此扩容后的每一条都能被评审追问「凭什么存在」。

每个用例可以断言三件事，分别对应一类不会报错的回归：

| 断言 | 字段 | 防的是哪一类回归 |
|---|---|---|
| 召回 | `expectedDocumentIds` + `minRecall` | 过滤条件吃掉本该返回的文档（D36 的 `IN` 静默丢弃病历就是这一类） |
| 排序 | `expectedTopDocumentId` | 文档都在，但最相关的那条不在第一位——只看「有没有」的基线抓不到 |
| 隔离 | `forbiddenDocumentIds` | 不该出现的文档出现了（跨患者 / 跨科室 / 跨租户泄漏） |

`expectedDocumentIds` 为空是合法的，那是**反向用例**：只断言「什么都别返回」。它必须同时声明 `minRecall: 0.0` 与非空的 `forbiddenDocumentIds`，否则它什么也没断言。这类用例专门抓「标签过滤失效」——一旦过滤条件不再生效，该作用域会突然返回别的租户或科室的文档。

组件分工（沿用「不自研底层组件」，全部只做测量）：

| 类 | 职责 |
|---|---|
| `MedRetrievalBaselineCase` / `MedRetrievalBaseline` | 金标用例与集合；不可变值对象，构造即校验 |
| `MedRetrievalBaselineLoader` | 读 JSON；**拒绝未知字段**（Jackson 默认是忽略，那会让写错的键名静默退化成「没有断言」），错误信息带 JSON 路径如 `$.cases[3].minRecall` |
| `MedRetrievalBaselineEvaluator` | 把每个用例交给生产的 `MedRetrievalService` 执行，再把结果交给结果对象比对；不做任何相似度计算 |
| `MedRetrievalBaselineCaseResult` / `MedRetrievalBaselineReport` | 召回率、首个命中排名、MRR、泄漏列表与失败摘要 |

> 相似度、Top-K、排序与过滤求值仍然全部由官方 `PgVectorStore` 在 PostgreSQL 内完成；评测器只比较**文档 ID**，不读文档内容、不看分数、不重排。检索本身出错（Embedding 不可用、数据库报错、返回越权文档）会直接向上抛，而不是记成「召回率 0」——故障与质量回归必须区分开。

用例里的问题文本**不会**出现在日志、报告或 `toString()` 里（与 `MedRetrievalQuery` 同一条规则）：金标集可能被指向真实问诊问题，而问题文本一旦落盘就是患者数据，报告只用用例名定位。

三条防「基线退化」的自检在 `MedRetrievalBaselineResourceTest` 里离线运行：① 集合结构合法（有名字、有版本、用例名唯一、至少 200 条、每条都有来源）；② **每条用例都能失败**（期望或禁止非空，且每条至少禁止一份文档）；③ **集合不是空转的**——用「什么都不返回」与「返回全部」两个替身各跑一遍，必须失败。

`MedRetrievalBaselineQualityGateTest` 把整份集合放在冻结语料与确定性 embedding 上离线跑一遍（与集成评测同一套语料、同样的余弦排序、同样的作用域过滤，只是不需要 Docker），并执行**聚合门禁** `RetrievalQualityGate`：mean recall、MRR、mean NDCG@10 低于阈值即失败。阈值取扩容后基线值（三项均为 `1.0`）向下 1% 即 `0.99`：252 条用例下它允许约两条用例整体退化，不会因单条异常变红；而过滤器成片吃文档或重排退化会同时拉低多项指标，必然越过它。同一门禁也在集成评测里执行，`RetrievalQualityGate` 的类注释记录了完整的取值依据。门禁本身有反证测试：把返回顺序倒过来，NDCG@10 与 MRR 必须跌破阈值。

`MedRetrievalBaselineIntegrationTest` 另外守住「金标集与语料不漂移」：用生产的 `MedRetrievalFilters.matches` 逐条校验期望文档确实落在该用例的作用域内、禁止文档确实落在作用域外。ID 写错或作用域写反会在这里直接失败，而不是伪装成一次「检索质量暴跌」。

跑法：`.\mvnw.cmd "-Dtest=MedRetrievalBaseline*Test" test`（离线门禁总会运行；集成评测需要 Docker，CI 的 `integration` job 已经会跑到它）。

---

## 指标与告警

`/actuator/prometheus` 暴露 Micrometer 计量，公共标签 `application` 由 `application.yml` 统一附加。除 Boot 自带的 HTTP / JVM / 连接池指标外，LLM 调用由 `MedChatModelMetrics` 记录：

| 指标（Prometheus 名） | 类型 | 标签 | 含义 |
|---|---|---|---|
| `med_qa_llm_request_duration_seconds` | timer（直方图） | `mode=stream`、`outcome=success\|error\|cancelled` | 一次流式调用从订阅到终止信号的耗时，含 RAG 检索与生成 |
| `med_qa_llm_tokens_total` | counter | `mode`、`type=prompt\|completion\|total` | 从响应 usage 累计的 token 数 |
| `med_qa_llm_usage_missing_total` | counter | `mode` | 整个流没有给出可用 usage 的次数 |

标签只有调用形态、结局和 token 类型三个枚举维度，问题文本、会话 ID、患者或租户都不会进入标签。取消（客户端断开）单独记为 `outcome=cancelled`，不混进错误率。

P95 / P99 由直方图计算（`management.metrics.distribution.percentiles-histogram` 已为这个 timer 打开）：

```promql
# P95
histogram_quantile(0.95, sum by (le) (rate(med_qa_llm_request_duration_seconds_bucket[5m])))
# P99
histogram_quantile(0.99, sum by (le) (rate(med_qa_llm_request_duration_seconds_bucket[5m])))
# 按结局拆分
histogram_quantile(0.95, sum by (le, outcome) (rate(med_qa_llm_request_duration_seconds_bucket[5m])))
```

`med_qa_llm_usage_missing_total` 持续增长说明模型端没有回传 usage（例如 OpenAI 兼容接口未开启流式 usage），此时 token 指标只会偏低而不是报错，需要检查 provider 的流式选项。

### 告警链路与作业账本

除 Boot 自带指标外，还有三组自建计量：

| 指标（Prometheus 名） | 类型 | 标签 | 含义 |
|---|---|---|---|
| `med_qa_alert_total` | counter | `code`、`severity` | 存储/连接层告警事件，供 Prometheus 规则做「事件」告警 |
| `med_qa_alert_last_epoch_seconds` | gauge | `code` | 该告警最近一次触发时间，供规则判断是否已恢复 |
| `med_qa_job_last_run_epoch_seconds` / `med_qa_job_last_success_epoch_seconds` | gauge | `component` | 后台作业最近一次运行 / 成功时间，配合 `med_qa_job_expected_interval_seconds` 判断作业是否停摆 |
| `med_qa_job_runs_total` | counter | `component`、`outcome` | 按 `COMPLETED` / `SKIPPED_LOCK_HELD` / `FAILED` 计数的运行次数 |
| `med_qa_cold_store_rows` / `med_qa_cold_store_oldest_row_age_seconds` / `med_qa_cold_store_reclaim_backlog` | gauge | `component` | 冷库规模、最老记录年龄与待回收孤儿副本积压，供容量趋势判断 |

- **告警链路**：`MedAlertEventPublisher`（`@Scheduled` 轮询存储探针）→ `MedAlertEvaluator`（`MedAlertPolicy` / `AlertCode` / `AlertSeverity` 判定与去重）→ `MedAlertSink` 双投递（日志 + Micrometer `med_qa_alert_total`），`MedAlertNotifier` 做投递顺序与上下文整理；告警去重按（code, component）指纹用 Redisson TTL map 抑制。规则与路由在 [`deploy/prometheus`](./deploy/prometheus/med-qa-alerts.yml) 与 [`deploy/alertmanager`](./deploy/alertmanager/alertmanager.yml)。
- **作业账本**：`MedJobRunLedger` 用「发布数据缺失」而不是「发布事件」发现停摆：作业到点未跑，时间戳 gauge 不再刷新，规则据此告警；它不替代作业自身的失败告警。
- **冷库指标**：`MedColdStoreMetrics` 只在对应作业被启用时装配，刻意不发布审计表规模 gauge。

---

## CI/CD

| Workflow | 触发 | 动作 |
|---|---|---|
| `ci.yml` / `verify` job | push / PR 到 `main` | Temurin JDK 21 + Maven 缓存 → `./mvnw verify` → 上传 JaCoCo 与 Surefire 报告 |
| `ci.yml` / `integration` job | push / PR 到 `main` | Temurin JDK 21 + 中间件镜像层缓存 → `MED_TEST_INTEGRATION_REQUIRED=true` 下只跑 `com.med.qa.integration.*IntegrationTest`（真实 MySQL 8.0.36 + Redis 7-alpine + pgvector pg16），失败即阻断 |
| `docker-publish.yml` | push tag `v*` / 手动 `workflow_dispatch` | 容器内多阶段构建 → 登录 GHCR → 推送镜像 `ghcr.io/xxinjie21/springai-med-qa` |

集成阶段有三道互相独立的锁，专门堵住「静默跳过」：① 环境变量把「没有 Docker」变成硬失败；② `-Dtest` 限定 + `failIfNoSpecifiedTests` / `failIfNoTests`，测试类被改名或删掉时直接失败；③ runner 用 `ubuntu-latest`，自带 Docker 守护进程。中间件镜像用 `docker save` / `docker load` 归档并走 `actions/cache` 复用镜像层，缓存键里写死了 `mysql-8.0.36` 与 `redis-7-alpine`——镜像 tag 变了而缓存键没变，守护测试会失败。

---

## 部署

完整部署手册（镜像获取、环境变量全表、健康检查与告警、日志排障、备份回滚、安全加固）见
**[`docs/DEPLOYMENT.md`](./docs/DEPLOYMENT.md)**。

**告警**：`/actuator/prometheus` 为抓取端点，规则与路由在 [`deploy/`](./deploy) 下；
`docker compose --profile observability up -d` 可拉起 Prometheus + Alertmanager 观测栈（默认不启动）。

> **profile 里的暴露列表是「覆盖」而非「合并」（D40）**：Spring Boot 对 list 属性不做合并，而
> `Dockerfile` 与 `docker-compose.yml` 都激活 `prod`，所以生产环境的暴露列表实际由
> `application-prod.yml` 决定。它一旦漏掉 `prometheus`，Prometheus 就抓不到 `med_qa_alert_total`，
> `deploy/prometheus/` 下全部告警规则永不触发——服务照常返回 200，故障完全静默。
> 该契约由 `ApplicationProfileContractTest` 守住（按 profile 优先级合并配置后绑定实际生效值）。

**向量库**：RAG 使用 PostgreSQL + pgvector（`med.rag.pgvector.*`）。连接池由 `MedPgVectorJdbc`
自持且**不是 DataSource Bean**，MySQL / ShardingSphere 链路不受影响；向量表与 HNSW 索引在第一次
检索时由官方 `PgVectorStore` 懒建，缺少 PostgreSQL 不会拖垮上下文启动。

**构建验证**：`scripts/verify-docker-build.sh` 执行一次真实 `docker build` 并断言 OCI 标签、非 root 用户、
分层布局与入口类，无 Docker 守护时自动跳过。

---

## 设计取舍与已知限制

### 设计取舍

- **不自研底层组件**：向量库、缓存、分表、锁、限流、协议序列化、API 文档、MCP 协议全部复用成熟商业 / 主流开源组件，本仓库只写业务集成与必要守卫（Filter / 拦截器 / AOP / 切面 / 工厂）。
- **失败不静默降级**：缓存读失败降级为 miss（MySQL 是真相源），但锁、限流、检索、写路径失败必须上抛；「没有证据」与「系统故障」必须可区分。
- **隔离只在标签层**：可见范围由 `tenant_id / dept_id / patient_id` 元数据标签 + JSONPath 谓词决定，不解析问题或文档正文来判断归属。

### 已知限制

- **关键词通道不是 BM25**：当前词法通道是同表 SQL 词覆盖打分 + RRF 融合，没有倒排索引、IDF 与词频饱和，也不维护第二份关键词索引；在更大语料或强词法召回场景下，其召回上限需要重新评估。
- **集成测试需要 Docker**：35 个 Testcontainers / 真实中间件用例在无 Docker 的环境跳过；离线套件与金标门禁每次构建都跑，但真实 MySQL / Redis / PostgreSQL + pgvector 上的行为由 CI `integration` job 与本机有 Docker 时的 `verify` 覆盖。
- **未做 cross-encoder 重排**：检索排序目前只依赖 embedding 向量相似度 + RRF，没有独立的二次相关性打分模型；Top-K 内的排序质量受所选 embedding 模型限制。
- **离线评测不代表真实语义质量**：离线门禁使用确定性 embedding 替身，验证的是检索、过滤、融合与排序链路；更换 embedding 模型、替换或扩充语料后，应重新跑金标集与集成评测。
- **文档不切分、不做实体抽取**：文档按原文整体入库，长文档的召回粒度受文档长度影响；暂不做文本级 ACL 或实体级权限。
- **会话记忆是有界窗口**：Redis 缓存窗口只缓存最近尾部消息，真相源是 MySQL 分表；短期记忆窗口只截断提示词，不会删除已持久化的历史轨迹。
- **MCP 默认关闭**：`MED_MCP_ENABLED=false` 时不注册任何 MCP 路由；stdio 传输没有认证主体，工具 fail closed，只能由能绑定主体的本机客户端嵌入使用。
- **后台作业默认不启用**：五个生命周期作业与审计日志保留裁剪均默认 `enabled=false`、`dry-run=true`；上线前需先读 dry-run 报告，再按阈值启用。

---

## 迭代进度

按 [`ROADMAP.md`](./ROADMAP.md) 分阶段推进，每日一个迭代「编码 → 单测 → commit → 推送」闭环：

| 阶段 | 迭代 | 状态 |
|---|---|---|
| 阶段 0 工程基建 | D1–D5 | 已完成 |
| 阶段 1 会话记忆层 | D6–D12 | 已完成 |
| 阶段 2 RAG 检索层 | D13–D18 | 已完成 |
| 阶段 3 业务能力 | D19–D26 | 已完成 |
| 阶段 4 部署与收尾 | D27–D31 | 已完成 |
| 阶段 5 运维加固 | D32–D33 | 已完成 |
| 阶段 6 生产启动与真实中间件验证 | D34–D36 | 已完成（D34 迁移链路、D35 CI 集成阶段、D36 RAG 检索验证） |
| 阶段 7 RAG 索引运维与检索可观测 | D37–D39 | 已完成（D37 索引健康与漂移检测、D38 受控索引重建、D39 检索质量回归基线） |
| 阶段 8 安全边界与生产配置契约 | D40–D43 | 已完成（D40：prod profile 暴露契约 + `ApplicationProfileContractTest` 跨文件契约测试；D41：流式问诊身份取自 principal + `RequestIdentityGuard` + `StreamingIdentityContractTest`；D42：RAG 管理端 scope 取自 principal、删除只保留 scope 模式 + `RagAdminAuthorizationContractTest`；D43：告警投递成功后才写冷却指纹、探测失败成为显式 `CRITICAL` 信号 + `AlertDeliveryContractTest`） |
| 阶段 9 会话轨迹持久化与检索元数据隔离 | D44–D46 | 已完成（D44：MySQL 保存完整轨迹、窗口写路径改为幂等追加 + `RLock` 串行化 + `ChatMemoryWindowIntegrationTest` / `MedStorageAndLockIntegrationTest` 契约测试；D45：`metadata-mode` 由 `EMBED` 改为 `NONE`、代码回落值同步收敛为 `NONE` + `EmbeddingMetadataContractTest` 用真实 formatter 演示隔离标签是否进向量；D46：窗口语义注释对齐 + 部署前置条件（utf8mb4 / H2 Console）+ 脱敏层注释校正，配 `MemoryWindowSemanticsTest` / `DeploymentPrerequisiteTest` / `PrivacyMaskingDocumentationTest`） |
| 阶段 10 会话生命周期治理与保留策略 | D47–D48 | 已完成（D47：把 `archiveSession` 注释里承诺了 27 天的「保留策略作业」做成真的——陈旧 `ACTIVE` 会话自动转 `ARCHIVED`，陈旧判据写在归档语句自身 `WHERE` 里、归档在会话锁内执行、集群互斥用 `RLock`、默认关闭且默认 dry-run；D48：给「归档」补上可验证的凭据——已归档会话的完整轨迹按 Protobuf 规范复制到非分片冷表 `med_message_archive`，并在 `med_session_archive` 写清单（条数 + SHA-256 摘要），清单只在源轨迹稳定且冷副本能复现摘要之后才写，**只增不删**。配 `MedSessionRetentionServiceTest` / `ChatSessionMapperRetentionShardingTest` / `MedSessionRetentionConfigTest` / `MedSessionArchiveExportServiceTest` / `SessionArchiveMapperShardingTest` / `MedSessionArchiveConfigTest`） |
| 阶段 11 归档轨迹的可读性与热数据收口 | D49–D50 | 已完成（D49：把「归档 = 消失」补回一条**唯一**的读路径——`MedTranscriptService` 先经生命周期服务完成 scope 与归属校验，再按 `TranscriptDigests` 重算摘要决定「热分表还是冷副本」作答，两份都对不上则拒绝返回；`SessionController` 新增 `GET /api/sessions/{sessionId}/transcript`，响应给出 `source` 与规范摘要。D50：补上冷热分层的另一半——`MedSessionPurgeService` 在**冷副本与热分表都复现清单摘要**之后才删除热行（冷副本先验，因为在那之前热行是唯一副本），退役标记写在 `med_session.purged_at`（V6），**只删 `med_message`、冷表一行不动**，默认关闭 + 只报告 + 7 天冷静期，集群互斥 `med:lock:session:purge`。配 `MedSessionPurgeServiceTest` / `SessionPurgeMapperShardingTest` / `MedSessionPurgeConfigTest` / `MedSessionPurgePropertiesTest` / `SessionPurgeReportTest` / `MedSessionPurgeSchedulerTest`，并在真实 MySQL + Redis 上验证「真删热行后 D49 读路径读回冷副本」） |
| 阶段 12 误归档的搬回与冷热链路的一致性 | D51–D52 | 已完成（D51：把「误归档的会话可以搬回来」从六处注释变成代码——`MedSessionRestoreService` 在会话锁内、经生命周期服务完成授权后搬回一个 `ARCHIVED` 会话，前提是 `purged_at IS NULL` 且热轨迹复现导出清单的摘要，**先撤销认证再翻状态**（顺序不可交换，反序会让该会话永远无法再被认证）；搬回**刻意不重建热行**，所以 D50 的冷静期第一次有了确切含义——它就是搬回窗口。同时给 `MedSessionPurgeService` 与 `MedSessionArchiveExportService` 补上会话锁与锁内状态重读，因为搬回是第一个能离开 `ARCHIVED` 的写者、而摘要比较看不见它。配 `MedSessionRestoreServiceTest` / `SessionControllerTest` / 两个作业的新用例，并在真实 MySQL + Redis 上跑通「归档 → 导出 → 搬回 → 再归档 → 重新导出 → 可清理」的收敛闭环。D52：把 D51 自己制造出来的尾巴收掉——搬回撤销了导出清单，却把 `med_message_archive` 里的字节留在原地，于是冷表里多出一份**没有清单的孤儿快照**（读路径不读它、清理不碰它，既不是证据也不是状态）。`MedSessionReclaimService` 三道判定按序：会话必须已不冷（`ARCHIVED` 的未认证冷副本是导出的在制品）、必须没有活清单（锁内复查，否则会删掉刚被认证的行）、**活轨迹必须包含冷副本的每一条消息**（替代摘要比对，因为孤儿没有认证可比；也是「不借用 D50 的不变量」的那条守卫）。**刻意没有退役标记**（候选谓词本身就能观察到删除）**也没有冷静期**（不摧毁任何能力，窗口只会推迟空间释放）。配 `MedSessionReclaimServiceTest` / `SessionReclaimMapperShardingTest` / `MedSessionReclaimConfigTest` / `MedSessionReclaimPropertiesTest` / `SessionReclaimReportTest` / `MedSessionReclaimSchedulerTest`，并在真实 MySQL + Redis 上验证「导出 + 搬回制造孤儿 → 回收它 → 活轨迹一行不少」） |

---

## License

[MIT](./LICENSE)
