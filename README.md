# springai-med-qa

<div align="center">

[![CI](https://github.com/xxinjie21/springai-med-qa/actions/workflows/ci.yml/badge.svg)](https://github.com/xxinjie21/springai-med-qa/actions/workflows/ci.yml)
[![Docker Publish](https://github.com/xxinjie21/springai-med-qa/actions/workflows/docker-publish.yml/badge.svg)](https://github.com/xxinjie21/springai-med-qa/actions/workflows/docker-publish.yml)
[![GHCR](https://img.shields.io/badge/ghcr.io-springai--med--qa-blue?logo=docker)](https://github.com/xxinjie21/springai-med-qa/pkgs/container/springai-med-qa)
[![Java](https://img.shields.io/badge/Java-21-orange?logo=openjdk)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.4.5-brightgreen?logo=springboot)](https://spring.io/projects/spring-boot)
[![Spring AI](https://img.shields.io/badge/Spring%20AI-1.0.0-6bd33a?logo=spring)](https://spring.io/projects/spring-ai)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](./LICENSE)

基于 **Spring Boot 3 + Spring AI** 的医院生产级 AI 问诊后端服务�?

[English](./README.en.md) �? **�?体中�?**

</div>

> 医疗 AI 知识问答 + 分布式会话记忆存储的「前端业务系统�?��?�会话存储规范�?�字段定义�?�序列化协议�?
> [`med-langchain-memory`](https://github.com/xxinjie21/med-langchain-memory)（Python 底层中间件）严格对齐�?
> 两仓库数据可互读互迁，但代码完全独立、零依赖�?

---

## 目录

- [核心定位](#核心定位)
- [架构图](#架构�?)
- [�?术栈与组件�?�型](#�?术栈与组件�?�型)
- [模块结构](#模块结构)
- [统一存储对接规范](#统一存储对接规范)
- [API �?览](#api-�?�?)
- [错误码](#错误�?)
- [环境变量](#环境变量)
- [快�?�开始](#快�?�开�?)
- [测试与覆盖率](#测试与覆盖率)
- [CI/CD](#cicd)
- [部署](#部署)
- [迭代进度](#迭代进度)
- [License](#license)

---

## 核心定位

| 维度 | 说明 |
|---|---|
| 角色 | AI 问诊问答后端（面向患�? / 医生的工作系统） |
| 存储底座 | 复用同一套医疗会话存储规范（Redis 键�?�MySQL 16 分表、Protobuf�? |
| 能力 | SSE 流式问诊、RAG 医疗知识�?索�?�患者归属与科室权限、操作审计�?�隐私脱敏�?�限�? |
| �?术路�? | **全面使用成熟商业�? / 主流�?源组�?**，不重复造底层轮�? |

---

## 架构�?

```mermaid
flowchart TB
    subgraph Client["调用�?"]
        WEB["患�?? / 医生工作�?<br/>Swagger UI"]
    end

    subgraph App["springai-med-qa (Spring Boot 3.4.5 / Java 17)"]
        FILTER["ApiKeyAuthFilter<br/>X-API-Key 认证"]
        INTERCEPTOR["DeptScopeInterceptor<br/>@RequireDept 科室权限"]
        RATELIMIT["RateLimitAspect<br/>Redisson RRateLimiter"]
        AUDIT["AuditAspect<br/>@MedAudit 审计"]
        CTRL["Controller �?<br/>Chat / Session / RagAdmin"]
        SVC["Service �?<br/>ChatStreamService / MedChatSessionService"]
        MEM["Memory �?<br/>MedChatMemoryRepository (双层读写)"]
        RAG["RAG �?<br/>MedDocumentService / MedRetrievalService<br/>MedRagAdvisorFactory"]
    end

    subgraph AI["Spring AI 1.0.0"]
        CC["ChatClient + QuestionAnswerAdvisor"]
        EM["EmbeddingModel<br/>OpenAI 兼容"]
        VS["PgVectorStore<br/>pgvector HNSW / COSINE"]
        CM["MessageWindowChatMemory"]
    end

    subgraph Store["存储"]
        REDIS[("Redis<br/>med:chat:{tenant}:{dept}:{session}<br/>缓存 / �? / 限流")]
        PG[("PostgreSQL + pgvector<br/>med_document_vector")]
        MYSQL[("MySQL 8<br/>ShardingSphere-JDBC<br/>med_message_{0..15}<br/>med_session / med_audit_log")]
    end

    LLM["外部 LLM / Embedding 网关<br/>OpenAI 兼容 API"]

    WEB --> FILTER --> INTERCEPTOR --> RATELIMIT --> AUDIT --> CTRL
    CTRL --> SVC
    SVC --> CC
    SVC --> MEM
    CC --> CM --> MEM
    CC --> RAG
    RAG --> VS
    RAG --> EM --> LLM
    CC -.流式 SSE.-> LLM
    MEM --> REDIS
    MEM --> MYSQL
    VS --> PG
```

**请求链路要点**

1. 认证（`ApiKeyAuthFilter`）→ 科室权限（`@RequireDept`）→ 限流（`@RateLimit`）→ 审计（`@MedAudit`），四道横切关注点全部由框架机制（Filter / HandlerInterceptor / AOP）承载；
2. 问诊�? `ChatClient` + `QuestionAnswerAdvisor`，上下文�? `MessageWindowChatMemory` 提供，短期记忆经自定�? `ChatMemoryRepository` 落到双层存储�?
3. RAG 只做向量相似度检�? + `tenant_id / dept_id / patient_id` 三个 TAG 过滤�?**不解析文本�?�不抽取实体**�?
4. MySQL 是真相源，Redis 是缓存窗口；缓存读失败降级为 miss（回�? MySQL），缓存�?/删失败必须上抛�??

---

## �?术栈与组件�?�型

| 能力 | 组件 | 说明 |
|---|---|---|
| 基础框架 | Spring Boot 3.4.5 | Web / IOC / AOP / 优雅停机 |
| AI 调用与流�? | Spring AI 1.0.0 | `ChatClient`、SSE 流式、`EmbeddingModel` |
| 向量存储�? RAG | Spring AI `PgVectorStore` + `QuestionAnswerAdvisor` | PostgreSQL + pgvector，HNSW + COSINE 相似度检索，元数�? JSONPath 过滤 |
| MySQL 分表 | ShardingSphere-JDBC 5.5.2 | 仅自�? `crc32(session_id) % 16` 分片算法插件，路由交给框�? |
| 分布式锁 / 限流 | Redisson 3.45.1（`RLock` / `RRateLimiter`�? | 会话并发锁（看门狗续期）、注解式限流 |
| ORM / 迁移 | MyBatis 3.0.4 + Flyway | 数据访问与版本化建表（V1–V3�? |
| 序列�? | Protobuf 4.29.3 | 跨语�?统一会话协议，二进制落库 |
| 脱敏 | Hutool `DesensitizedUtil` 5.8.37 | 身份�? / 手机�? / 病历号字段掩码（Jackson 注解触发�? |
| 接口文档 | SpringDoc OpenAPI 2.8.5 | Swagger UI，chat / session / rag 三组分组 |
| 健康�?�? | Spring Boot Actuator | `/actuator/health`（含 MySQL/Redis 分组件探针）+ `/actuator/info` 版本矩阵，K8s liveness/readiness 探针�? |
| 指标与告�? | Micrometer + Prometheus + Alertmanager | `/actuator/prometheus` 抓取端点；`com.med.qa.alert` 推�?�告警（日志 + `med_qa_alert_total`），规则与路由见 `deploy/` |
| 测试 | JUnit 5 + Mockito + H2 + Testcontainers | 单测离线全绿；集成测试在�? Docker 时自动跳�? |
| 覆盖�? | JaCoCo 0.8.13 | 绑定 `verify` 阶段，报告上传为 CI 产物；`check` 门禁低于阈�?�即构建失败 |

---

## 模块结构

```
src/main/java/com/med/qa/
├─�? common/            # 统一响应 ApiResult/PageResult、ErrorCode/BizException、全�?异常处理
�?   └─�? ratelimit/     # @RateLimit 注解 + Redisson RRateLimiter 切面
├─�? config/            # Redis/Redisson/VectorStore/Embedding/ChatMemory/Security/OpenAPI 等装�?
├─�? domain/            # 实体 ChatMessageDO/ChatSessionDO/AuditLogDO + RoleType/SessionStatus/AuditOutcome
├─�? memory/            # 官方 ChatMemory 仓储桥接 + 双层读写 + 缓存 + �? + 分片算法 + Protobuf 编解�?
├─�? rag/               # 文档入库、标签过滤检索�?�QuestionAnswerAdvisor 工厂
├─�? mapper/            # MyBatis Mapper（走 ShardingSphere 数据源）+ TypeHandler
├─�? service/           # 业务编排：ChatStreamService / MedChatSessionService / AuditService
├─�? security/          # ApiKeyAuthFilter、PatientAccessGuard、@RequireDept 科室注解权限
├─�? audit/             # @MedAudit 注解 + AOP 切面 + 审计落库
├─�? privacy/           # @Desensitize 注解 + Jackson 序列化器 + MaskType
├─�? actuator/          # MedStorageHealthIndicator（MySQL/Redis 探针�?+ MedComponentInfoContributor（版本矩阵）
├─�? alert/             # 告警链路：存储监�? �? 策略/去重 �? 日志 + Micrometer �? sink
├─�? controller/        # REST / SSE 接口�? + DTO
└─�? MedQaApplication.java

src/main/resources/
├─�? application.yml             # 公共配置（含全部环境变量占位符）
├─�? application-dev.yml / -prod.yml
├─�? sharding/med-sharding.yaml  # ShardingSphere 分片规则（SHARDING + SINGLE�?
├─�? mapper/*.xml                # MyBatis SQL
├─�? db/migration/               # Flyway V1–V3 建表脚本
└─�? META-INF/services/...       # 分片算法 SPI 注册

docs/                            # 部署手册等运维文�?
docker/mysql/init/               # Compose MySQL 初始化脚本（建库 + �?小权限账号）
deploy/prometheus/               # Prometheus 抓取配置 + 告警规则
deploy/alertmanager/             # Alertmanager 路由与抑制规�?
scripts/verify-docker-build.sh   # 真实镜像构建验证
```

---

## 统一存储对接规范（与 med-langchain-memory 互�?�）

| �? | 规则 |
|---|---|
| Redis �? | `med:chat:{tenant}:{dept}:{session}` |
| MySQL 分表 | `med_message_{crc32(session_id) % 16}`（共 16 张表�? |
| 消息字段 | `message_id(UUIDv7)` / `session_id` / `tenant_id` / `dept_id` / `patient_id` / `role` / `content` / `token_count` / `masked` / `created_at(epoch millis)` / `metadata` |
| 角色枚举 | `PATIENT=0` / `DOCTOR=1` / `ASSISTANT=2` / `SYSTEM=3` |
| 序列�? | Protobuf（`med_session.proto`，跨语言统一协议）落库；API �? DTO �? JSON |

由此保证：两套系统写入的会话数据可互读互迁，字段、键、分表路由�?�编码完全一致�??

---

## API �?�?

�?有接口均�?请求�? `X-API-Key`（默认，可由 `MED_SECURITY_HEADER` 覆盖）�??
Swagger UI：`http://localhost:8080/swagger-ui.html` �? OpenAPI 文档：`/v3/api-docs`�?

| 方法 | 路径 | 说明 | 备注 |
|---|---|---|---|
| `POST` | `/api/chat/stream` | SSE 流式问诊（`text/event-stream`�? | `@RateLimit` + 身份取自 API Key（D41�? |
| `POST` | `/api/sessions` | 创建问诊会话 | `@RateLimit` |
| `GET` | `/api/sessions/{sessionId}` | 查询单个会话 | 患�?�仅可查本人 |
| `POST` | `/api/sessions/{sessionId}/close` | 关闭会话（幂等） | |
| `POST` | `/api/sessions/{sessionId}/archive` | 归档会话（幂等） | 归档后不可再关闭 |
| `POST` | `/api/sessions/{sessionId}/restore` | 搬回误归档的会话 | �?要活副本仍在（热行未被回收），会撤销导出认证（D51�? |
| `GET` | `/api/sessions/{sessionId}/transcript` | 读取会话轨迹（热�? / 冷副本） | 响应给出 `source`（`HOT` / `COLD`）与规范摘要（D49�? |
| `GET` | `/api/sessions` | 会话分页列表 | `tenantId` / `deptId` / `patientId` / `page` / `size` |
| `POST` | `/api/rag/documents/ingest` | 医疗文档批量入库 | `@RateLimit`，仅 STAFF；身份取�? API Key（D42�? |
| `POST` | `/api/rag/documents/delete` | 按隔�? scope 删除 | �? STAFF；部门级删除�? `confirmDepartmentWide=true`（D42�? |
| `POST` | `/api/rag/documents/search` | 标签隔离�?索预�? | �? STAFF；�?�传 `topK` / `threshold` / `includeShared`（D42�? |
| `GET` | `/api/audit/logs` | 审计轨迹查阅（分页） | �? STAFF；可�? `operatorId` / `action` / `outcome` 与半�?时间�? `[createdFrom, createdTo)`；查阅本身留痕（D56�? |
| `GET` | `/actuator/health` | 健康�?�? | 容器 / 编排探针 |
| `GET` | `/actuator/prometheus` | Prometheus 指标 | 监控栈抓取端�? |

统一响应体：

```json
{ "code": 0, "message": "success", "data": { } }
```

科室级文档的 `patient_id` 使用保留�? `__shared__`；患者检索时过滤表达式为
`patient_id IN [patient, __shared__]`，租户与科室为等�? AND 条件�?

#### 标签值与 JSONPath 过滤（D36�?

pgvector 的元数据过滤由官�? `PgVectorFilterExpressionConverter` 生成 JSONPath 谓词
（`$.tenant_id == "..."`），再由 `PgVectorStore` 拼进
`metadata::jsonb @@ '...'::jsonpath` �? SQL。连字符、点号在 JSONPath 字符串里没有特殊含义�?
因此 `MedRetrievalFilters` **原样**传�?�，不做反斜杠转义：转义只会让比较�?�与索引里的原始标识�?
不一致，静默丢文档�??

| 场景 | 处理 |
|---|---|
| 等�?�过�? `tenant_id == tenant-rag-a` | 原样写入谓词，PostgreSQL �? JSON 字符串等值比�? |
| `IN` 过滤 `patient_id IN [patient-rag-1, __shared__]` | 展开成等值析取，两个值都保留 |

`'`、`"`、`\` 是这条管道的边界：官�? store 把谓词直接拼�? SQL 字符串字面量，单引号会截�? SQL�?
双引号会截断 JSONPath 字面量�?�`MedDocumentScope.requireTag` 因此�? scope 创建时拒绝它们，
而不是让查询静默匹配不到（或执行另一�? SQL）�??

#### 流式问诊的身份来源（D41�?

`POST /api/chat/stream` �? tenant / dept / patient **取自认证身份，不取自请求�?**。API Key �?
`ApiKeyAuthFilter` 解析�? `MedPrincipal`，`ChatStreamService` 用它构�?�会话坐�?
（`med:chat:{tenant}:{dept}:{session}`）与 RAG 隔离 scope，请求体里的 `tenant` / `dept` / `patientId`
降级�?**�?致�?�声�?**，由 `RequestIdentityGuard` 校验�?

| 请求体声�? | 结果 |
|---|---|
| 缺省或空�? | 合法。身份完全来�? principal，客户端不必重复自己是谁 |
| �? principal �?致（允许首尾空白�? | 合法，按 principal 的身份执�? |
| �? principal 不一�? | **403**（`tenant mismatch` / `department mismatch` / `patient mismatch`�? |

规则细节：STAFF 是科室级的，可以点名本科室的任意患�?�（医生打开患�?�问诊就是这条）；PATIENT
只能指向自己，且**没有 patientId �? patient principal 直接 403**，不会被放宽成科室级 scope�?
解析结果收敛成一个�?�对�? `MedCallerScope`（tenant/dept/patient 三元组），会话坐标与 RAG 隔离 scope
都从它构造，因此不可能出现�?�坐标用�?个来源�?�过滤用另一个来源�?�的错配�?

在触达模型之前，这个端点还会依次执行 `PatientAccessGuard.assertScope`（作用域级授权）�?
`MedChatSessionService.requireWritableSession`（会话存在�?�属于调用�?��?�且仍可写入—�?�已关闭/已归档的
会话绝不增长）�??**授权先于能力**，任何一步失败都不会产生 LLM 调用�?

同步失败�?律在 SSE 打开之前以对应状态码 + 单个 `error` 事件返回，不落到全局异常处理器：
`403`（身�?/归属越权）�?�`404`（会话不存在）�?�`400`（`session`/`message` 缺失、scope 组合非法）�??
`503`（模型未配置）�?�原因很实际—�?�`text/event-stream` 的响应协商渲染不了全�?处理器的 JSON 信封�?
放过去只会变成一个语义不明的协商错误。跨组件契约�? `StreamingIdentityContractTest` 守住�?
它让真实�? API Key �? principal �? 控制�? �? 服务 �? 守卫整条链跑起来，断�?请求体声明的他人身份会被拒绝�?
且身份缺省时到达会话层的�? **principal 的坐�?**。审查报告里�?1389 个测试全是单组件测试、抓不到
『守卫没被调用�?��?�正是这类缺陷的成因�?

**这个契约测试当场查出了一个缺�?**（D41）：`ChatStreamService` 的注释承诺�?�没�? `ChatClient.Builder`
时抛 `LLM_SERVICE_ERROR`」，�? Spring AI �? builder bean 带一�?**必需**�? `ChatModel` 参数，�??
`ObjectProvider.getIfAvailable()` **不会吞掉实例化失�?**—�?�于是�?�模型未配置」的部署拿到的是
bean 创建�? + `500`，�?�不是文档承诺的 503。修法是�? `BeansException` 与�?�返�? null」折叠成同一�?
业务错误（`resolveChatClientBuilder`）�?�这正是审查归纳的�?�注释承诺与代码实际行为相反」那�?类缺陷，
而它只有在测试真的驱�?**真实** `ObjectProvider`（�?�不�? mock）时才暴露�?��?�mock 永远返回 null�?
�?�? 1389 个测试都没看到它�?

#### RAG 管理端的授权来源（D42�?

`/api/rag/**` 三个端点（ingest / delete / search）的 tenant / dept / patient **同样取自 API Key**�?
请求体里的身份字段只是一致�?�声明，由同�?�? `RequestIdentityGuard` 校验：缺省即�? principal 取�?�，
�? principal 不一致即拒绝。改动前这三个端点把 body 里的 scope 当作权威，于是任�? STAFF Key 只要�?
JSON 里写上别人的 `deptId`，就�?**跨科室读、写、甚至物理删�?**别人的向量（2026-09-25 审查 P0-3）�??

| 变更 | 原因 |
|---|---|
| 请求体的 tenant/dept/patient 由�?�权威�?�降级为「声明�?? | 让请求体决定「谁能看到什么�?�是 P0-3 的成因；现在 scope 只能来自认证身份 |
| 删除不再支持 `ids` | 过滤语言只作用于 metadata JSON，id 是独立列，因此�?�这�? id **�?** 属于我的 scope」无法表达成�?个过滤表达式；�?�无 scope 谓词�? `VectorStore#delete(List)` 永远做不�? scope 安全�?**删掉这个原语，�?�不是给它加守卫** |
| 部门级删除必�? `confirmDepartmentWide=true` | 部门�? scope 会连该科室的共享指南�?起删掉，之后该科室的每次问诊都在缺少诊疗规范的语料上作答。破坏�?�动作要显式确认 |
| 控制器自己再判一�? STAFF | `MED_SECURITY_DEPT_SCOPE_ENABLED=false` 会让 `@RequireDept` 拦截器整体跳过，而认证过滤器仍在工作；补�?次角色判断让这个面自�? fail closed |

拒绝的线上表现有两种，都是既有约定：**拦截�?**写出的拒绝是真实 HTTP `403`�?**处理器内�?**抛出�?
`BizException`（身份声明不�?致�?�未确认的部门级删除）按项目统一约定返回 HTTP `200` + `ApiResult`
信封里的业务�? `40300` / `40000`—�??**判定以业务码为准，不要只看状态行**�?

跨组件契约由 `RagAdminAuthorizationContractTest` 守住：真�? API Key �? 拦截�? �? 控制�? �? 守卫 �? 服务
整条链跑起来，断�?「声明他人身份被拒且服务零交互�?�与「声明缺省时到达服务的是 principal 的坐标�?��??
按项目惯例这条守�?**先被亲眼看过它变�?**：把 scope 改回「body 优先」后，两个测试类�? 12 个用例失败�??

#### 告警投�?�顺序（D43�?

`MedAlertNotifier` 曾经�? `putIfAbsent` 的返回�?�同时回答�?�之前投过吗」与「现在就占位」�??
�?�? sink 同时失败时（日志卷满、指标采集器不可达），指纹已经写�? `med:alert:dedupe`�?
该告警在**整个冷却窗口内被静默丢弃**—�?�正是告警最该出现的场景�?

现在判定�?**只读**的（`RMapCache#containsKey`，Redisson �? Lua 里一并判断条�? TTL），
指纹只在 `dispatch` 返回「至少一�? sink 接受�?**之后**才写；投递失败则�?么都不留�?
下一次轮询会重新告警。先记录后投递会把�?�可能失败的投�?��?�标成已送达�?
这条顺序�? `MedAlertNotifierTest` 守住�?

#### 会话轨迹的持久化契约（D44�?

`MessageWindowChatMemory` 决定**模型能看到多少条消息**（`MED_CHAT_MAX_MESSAGES`，默�? 20），它不�?
病历的记录�?�但 D1–D43 的写路径是�?�先 `deleteSession` �? `appendAll`」�?��?��?? Spring AI �? `saveAll`
交进来的正是**裁剪后的窗口**，于是每写一轮，落在窗口外的历史消息就被物理删除�?次：�?场问了几十轮
的会诊，库里永远只剩�?�? 20 条，而仓储自己的 javadoc 却称 MySQL �? "authoritative copy"。两个实�?
同时处理同一会话时更糟�?��?�两轮互相把对方的消息删掉�??

D44 把�?�窗口是视图、轨迹是记录」写成代码事实：

| �? | 保存�?�? | 边界 |
|---|---|---|
| MySQL `med_message_{crc32(session_id)%16}` | **完整轨迹**，每轮只增不�? | 无上�? |
| Redis `med:chat:{tenant}:{dept}:{session}` | �?�? `MED_CACHE_MAX_MESSAGES`（默�? 200）条 | 有界缓存，未命中回源 MySQL |
| `MessageWindowChatMemory` | �?�? `MED_CHAT_MAX_MESSAGES`（默�? 20）条 | 只影响�?�进模型的消�? |

换句话说：调�? `MED_CHAT_MAX_MESSAGES` 只让模型少看几轮上下文，**不影响落库轨�?**；调�?
`MED_CACHE_MAX_MESSAGES` 只让缓存窗口变窄，读未命中时回源 MySQL�?

- `ChatMessageMapper.insertIfAbsent`（`INSERT �? ON DUPLICATE KEY UPDATE message_id = message_id`）按主键
  去重：`1` = 新插入�?�`0` = 已存在�?�用它�?�不�? `INSERT IGNORE`，因为后者会把截断等错误�?并吞掉�??
- `MedChatMemoryRepository.saveWindow` 只做幂等追加�?**任何路径都不再删�?**；写完后把该窗口发布�?
  Redis 缓存，缓存因此与模型窗口�?致�?�冷缓存回源时按 `MED_CACHE_MAX_MESSAGES` 截断—�?�D44 之后 MySQL
  存的是完整轨迹，不截断就会把整段历史灌进模型 prompt�?
- 写路径由 `SessionLockService` �? `RLock`（`med:lock:chat:…`）串行化：同�?会话的并发轮次以
  `SESSION_LOCKED` 快�?�失败，而不是交叉写入�??
- **刻意不加 `@Transactional`**：写入幂等�?�且 Spring AI 每轮都会重发整个窗口，部分失败会被下�?轮自愈；
  而在事务内刷�? Redis 会在回滚后留下�?�缓存里有�?�库里没有�?�的脏窗口�?��?�这是本层唯�?拒绝制�?�的不一致�??
  该取舍写�? `saveWindow` �? javadoc 里�??

跨组件契约由 `ChatMemoryWindowIntegrationTest`（离线：窗口 2 �? vs 轨迹 5 条）�?
`MedStorageAndLockIntegrationTest#memoryWindowTrimsButTranscriptKeepsEveryTurn`（真�? MySQL + Redis
Stack：窗�? 4 �? vs 分表 10 行）守住。单组件测试看不见这个差别�?��?�桥接层测试只观察交给仓储的消息�?
仓储测试从不运行窗口�?

**这条契约测试当场查出了第二个缺陷**（D44）：`med_message.patient_id` 在统�?存储规范里是 `NOT NULL`�?
�? Spring AI 交进来的消息**不携带任何项目身�?**—�?�患�? id 不在会话 id（`tenant:dept:session`）里�?
助手消息更是完全由框架构造�?�于是生产环境里每一轮问诊的写入都会�?
`Column 'patient_id' cannot be null` 失败：此前所有单测都 mock �? mapper、所有集成测试都�?
`sampleMessage` 显式带了 patientId，没有一个测试走到�?�框架消息落库�?�这�?步�?�修法：桥接层在写窗口前�?
`ChatSessionMapper.selectById` 解析会话�?属患者（会话是�?�这条消息属于谁」的唯一权威），消息自带�?
`med.patientId` 优先；会话不存在或没有患者则拒绝写入（`STORAGE_ERROR`，绝不落�?条无法归属的病历）�??

#### �?索元数据不进入向量文本（D45�?

`spring.ai.openai.embedding.metadata-mode` 曾经�? `EMBED`，�?�它上方那行注释写着「metadata tags stay
out of the vector」�?��?�注释与代码正好相反，又是阶�? 8/9 反复出现的那�?类偏差，只不过这次偏差落�?
**数据**上�??

字节码级核实 Spring AI 1.0.0：`OpenAiEmbeddingModel.embed(Document)` 先把文档交给
`document.getFormattedContent(metadataMode)`，�?? `DefaultContentFormatter` �? `EMBED` 解释�?
�?**全部元数据键** 减去 `excludedEmbedMetadataKeys`」�?�于�? `tenant_id` / `dept_id` / `patient_id`
三个隔离标签被一并拼进�?�进 embedding 接口的文本：相似度被标签污染，隔离标签本身也被写进了向量�?
更麻烦的�? `EMBED` 同时�? Spring AI `OpenAiEmbeddingProperties.metadataMode` 字段�?**默认�?**，所�?
「这个键没配」并不等于安全�??

D45 把这条规则改成代码事实：

- `metadata-mode: NONE`：只嵌入文档正文，标签留在文档元数据里�?�pgvector �? JSONPath 谓词过滤这些
  标签，所�?**按科�?/患�?�过滤的能力�?点没�?**—�?�变的只是�?�进向量的是哪段文本」�??
- **刻意不做成环境变�?**：部署方不应该有能力把隔离标签重新塞回向量里�?
- `EmbeddingModelConfig.SAFE_METADATA_MODE = NONE`：属性缺失（被清空�?�被误删）时回落�? `NONE`，�?�不�?
  继承 Spring AI �? `EMBED` 默认值�?��?��?�没配�?�必�? fail-safe，不�? fail-open�?

跨组件契约由 `EmbeddingMetadataContractTest` 守住：它�? Spring Boot 自己�? `YamlPropertySourceLoader`
+ `Binder` 绑定**实际生效�?**（�?�个 profile 叠加，因此任�? profile 都无法把 `EMBED` 重新引回来），并断言

1. 生效值是 `NONE`，且等于代码里的回落常量�?
2. 三个隔离标签仍全部出现在过滤谓词中（`$.tenant_id` / `$.dept_id` / `$.patient_id`），
   �?以关�? `EMBED` 不会悄悄放宽�?索范围；
3. **用真实的 Spring AI formatter 演示差别**：同�?�? `Document` �? `NONE` 下的嵌入文本不含任何标签�?
   �? `EMBED` 下三个标签全在�?��?��?�为�?么这个配置�?�重要�?�不再依赖注释；
4. 守卫本身会拒�? `EMBED`、也会拒绝�?�属性缺失�?�，即它不可能空转�??

按项目惯例，这条守卫**先被亲眼看过它变�?**：把 `application.yml` 改回 `EMBED` �? 3 个用例失�?
（`effectiveMetadataModeEmbedsTextOnly` / `noProfileReintroducesEmbeddedMetadata` /
`configuredModeMatchesTheCodeFallback`），还原后重跑全绿�??

#### 窗口语义与部署前置条件校正（D46�?

D46 不新增行为，只把�?后三处�?�注释承�? �? 代码事实」对齐，并各配一条守护测试：

- **窗口语义（P2 残留�?**：`MedChatMemoryRepository#findAll` �? javadoc 仍写�?读路径会「把整段轨迹�?
  MySQL 重放」，与紧随其后那段�?�答案受 `med.cache.max-messages` 约束」自相矛盾�?�现在写清：
  `findAll` 返回的是**有界窗口**（缓存命中即缓存窗口；未命中则回�? MySQL 后截断到窗口），
  `reload` 才是全仓�?**唯一**返回完整轨迹的读（供核查/修复，且它回填的缓存仍被原生 `LTRIM` 裁到窗口内）�?
  `RedisMessageCache` / `MedCacheProperties` / `MedChatMemoryProperties` 同步写明�?
  `med.cache.max-messages` 只约束缓存与冷缓存回源，`med.chat.max-messages` 只约�? prompt�?
  **两�?�都不约束落库轨�?**；并点名 `MED_CACHE_MAX_MESSAGES=0` 会同时解除这两种截断（运维风险）�?
- **部署前置条件（P2-3 / P2-4�?**：`docs/DEPLOYMENT.md` �? 1 节把「MySQL 库默认字符集必须 `utf8mb4`�?
  从顺带说明升级为**显式前置条件**—�?�V1 �? DDL 为兼�? H2 刻意�? pin `DEFAULT CHARSET`，Compose �?
  `--character-set-server=utf8mb4` 兜底，自�? MySQL 不保证就�?**静默乱码**；连接串�?�?
  `characterEncoding` 必须�? Java 字符集名 `UTF-8`。同时说�? H2 留在生产 classpath �? `runtime` scope
  的权衡（收窄�? `test` 会让 ShardingSphere 启动失败），�? **H2 Console 在任何配置中都未�?启�?�也不允�?
  �?�?**�?
- **脱敏层自我否定（P2-1�?**：`MaskType` / `privacy/package-info` / `@Desensitize` 三处「本项目零手�?
  掩码」与 `MaskType.maskKeepEdges` 直接冲突，改为�?�手机号 / 身份证委�? Hutool，病历号�? Hutool 没有
  对应策略而使用保留首尾掩码�?��?��?�即只承认这�?处例外，不再绝对化�??

守护测试：`MemoryWindowSemanticsTest`（窗口口�? + **已废弃措辞不得回�?**）�??
`PrivacyMaskingDocumentationTest`（三处不得再出现绝对化措辞）、`DeploymentPrerequisiteTest`
（前置条件已写入手册 + 扫描 Spring 配置文件（`application*`）证明没有开�? H2 Console + `pom.xml` �? H2
仍是 `runtime` + compose 确实 pin �? `utf8mb4`）�??

#### 陈旧会话自动归档（D47�?

`MedChatSessionService#archiveSession` 的注释从 D20 起就写着会诊有两种结束方式�?��?�显式关闭，�?
**保留策略作业扫描陈旧会话**—�?�但**这个作业从来不存�?**。于�? `ARCHIVED` 只能由一次显�? API 调用
到达：患者开了会话问�?句就再也不回来，那一行永远停�? `ACTIVE`，它�? Redis 窗口�? TTL 到期后每次读
都会�? MySQL 重新灌满，`med_session` 只增不减。这又是阶段 8/9 那一类偏差�?��??**注释承诺了代码没有的
行为**—�?�只是这次承诺的是一个后台能力，而且它的缺失不会让任何测试变红�??

D47 把它变成真的，并回答随之而来的两个问题：

- **凭什么不会误伤正在进行的会诊**—�?�不靠�?�作业跑得够快�?�，靠两条彼此独立的机制�?
  �? 陈旧判据与状态迁�?**在同�?�? SQL �?**（`ChatSessionMapper#updateStatusIfStale`�?
  `UPDATE �? SET status=ARCHIVED WHERE session_id=? AND status=ACTIVE AND updated_at <= :idleBefore`），
  作业先查候�?��?�再逐个归档，中间患者回来问下一句时数据库直接拒绝这行，而不是先读再写；
  �? 归档�?**与消息写入路径同�?把会话锁**内执行，锁被占用�? `skipped` 计数而不是失败�?��?�忙�?的会�?
  就是活着的会话�??
- **凭什么不能直接复�? `archiveSession`**—�?�请求�?�的 `PatientAccessGuard` �?**无主�?**调用 fail-closed
  （D21 的设计），后台作业恰恰没有主体，复用会让每个候�?�都�? `FORBIDDEN` 被拒；反向的捷径（在
  `MedChatSessionService` 上加�?个跳过守卫的方法）同样危险，那等于给�?有请求�?�路径发�?把无守卫�?
  归档原语。所�? `MedSessionRetentionService` 自带�?条系统�?�归档路径，只复用真正承载不变量的协作�??
  （mapper �? compare-and-set、会话锁、缓存驱逐），并把理由写在类注释里�??

其余工程取舍：集群内互斥�? Redisson `RLock`（键 `med:lock:session:retention`，抢不到即报
`skipped-lock-held` 而不�? MySQL）；`med.session.retention.enabled` 默认 `false`（可选能力必须有�?关）
**�?** `dry-run` 默认 `true`（开启能力后仍然只报告不动作，与 D38 的两道开关同源）；`batch-size ×
max-batches` 给单次运行封顶，`remaining` 报告积压量；**不删任何消息**，误归档可以改回来�?�新�? V4 迁移
�? `idx_med_session_retention (status, updated_at)`—�?�这是全仓库唯一不带租户维度的查询，没有这个索引
每次运行都是全表扫描。告警码 `session-retention-completed`（INFO，只在真的归档了东西时发）与
`session-retention-failed`（WARNING，不 page 但绝不静默：**「作业停了�?�和「医院没有废弃会话�?�看起来
完全�?�?**）�??

守护测试：`MedSessionRetentionServiceTest`（锁被占时不�? MySQL、dry-run 零写入�?�CAS 返回 0 �?
`skipped`、单个�?��?�失败不中断整轮）�?�`ChatSessionMapperRetentionShardingTest`（真�? DDL 下三条语句的
谓词与状态码映射）�?�`MedSessionRetentionConfigTest`（开关真的增�? Bean，且 `@Scheduled` 的占位符键在
`application.yml` 里真实存在�?��?�否则作业会静默�?回注解里的字面默认�?�，运维改了配置不生效）�?
按项目惯例，`updateStatusIfStale` 的陈旧谓�?**先被亲眼看过它变�?**：从 SQL 里删�?
`AND updated_at <= :idleBefore` �? `updateStatusIfStaleRefusesARefreshedSession` 立刻失败
（`expected: <0> but was: <1>`），还原后重跑全绿�??

#### 已归档会话的冷归档导出（D48�?

D47 把状态翻�? `ARCHIVED` 并丢�? Redis 窗口，但**轨迹�?行没�?**：它仍躺�? 16 �? `med_message_*` 热分表里�?
也就是说「这个会话已归档」在存储�?**没有任何可验证的凭据**—�?�既没有冷副本，也没有一份能证明冷副本完�?
的摘要�?�D48 补上这一半：把已归档会话的完整轨迹按统一存储规范（Protobuf 二进制）复制�?**非分�?**冷表
`med_message_archive`，并�? `med_session_archive` 写一行导出清单（`message_count` + `payload_checksum`）�??
存的是冻结的 Protobuf 字节，异�? Python 中间件用自己�? `med_session.proto` 就能解�?��?�这是路线图第四�?
「两套系统可互读互迁」承诺的第一个可执行落点�?

工程取舍�?

- **冷表刻意不分�?**：一次会话的轨迹是一条连续范围读（`(session_id, message_id)` 主键 +
  `idx_med_message_archive_session`），而不是散�? 16 张分表里的散射查询�?�分片规则的意义是让在线问诊�?
  **写入路径**便宜，冷数据没有写入路径�?
- **认证�?要证据，而不是�?�INSERT 返回 1�?**：① 轨迹先读�?遍用于建副本，写完冷表后**再读�?�?**，两�?
  摘要必须�?致；�? 冷表读回来按同一规范**重算摘要**，必须等于源摘要。两条都过才写清单�?�第�?条支撑于
  「`ARCHIVED` 是终态且写入路径只接�? `ACTIVE`（`requireWritableSession`）�?��?��?�但这条不变量属于另�?�?
  组件，所以导出不靠�?�相信它」：将来若有人让归档会话重新可写，这里会�? `mismatched` 报警�?
- **摘要口径只有�?�?**（`SessionArchiveChecksum`）：逐条 `message_id \t created_at \t sha256hex(payload)`
  组成规范行，再整�? SHA-256；空轨迹�? `sha256("")`，与「从未导出�?�区分得�?。零自研哈希，Python 侧按同一
  规范就能复算�?
- **拒绝认证不是死路**：先拷贝、后认证，拷贝幂等（主键 + `ON DUPLICATE KEY UPDATE`），被拒的会话没�?
  清单因�??**下一轮仍是�?��??**，只补缺的消息再重新认证—�?�重试收敛�??
- **候�?�查询用 `NOT EXISTS`**：若改成「按 `updated_at` 翻一页再逐行问有没有清单」，�?旧的那批恰好就是
  已导出的那批，作业会永远原地打转�?
- **两把钥匙**：`med.session.archive.enabled` 默认 `false`、`dry-run` 默认 `true`（与 D38/D47 同源），
  集群互斥 `med:lock:session:archive:export`（抢不到�? `skipped-lock-held` 而不碰数据库），
  `batch-size × max-batches` 封顶单次运行。V5 迁移建两张冷表并写进 `!SINGLE` 规则�?
- **不做删除**：导出只增不删，热分表一行不动，冷表也没有删除路径�?�D47 承诺过�?�误归档可以改回来�?�，
  删热行会让这句话失效；冷热分层的「清」需要自己的守卫与自己的迭代�?

告警�? `session-archive-completed`（INFO）�?�`session-archive-mismatch`（WARNING，有副本被拒绝认证）�?
`session-archive-failed`（WARNING）�?�三者都�? page（导出只增不删，临床数据完好），但也都不静默—�??
**「作业停了�?�和「医院没有可归档的会话�?�外观完全一�?**。运维可点名复核单个会话�?
`MedSessionArchiveExportService#verify` 返回 `VERIFIED` / `MANIFEST_MISSING` / `TRANSCRIPT_CHANGED` /
`COLD_COPY_DIFFERS`，其�?**只有第四个指向冷表本�?**；它刻意不挂控制器（�? sessionId 读轨迹�?�不带租�?
维度，不能交给请求�?�调用�?�）�?

守护测试：`MedSessionArchiveExportServiceTest`（锁被占时不�? MySQL、dry-run 零写入�?�源在拷贝中途变化或
冷副本摘要不符时**拒绝写清�?**、单会话失败不中断整轮）、`SessionArchiveMapperShardingTest`（真�? DDL �?
V5 建表、`NOT EXISTS` 候�?�查询排除已导出会话、`insertIfAbsent` 幂等、BLOB 逐字节往返�?�清�? CAS）�??
`MedSessionArchiveConfigTest`（开关真的增�? Bean，且 `@Scheduled` 的占位符键在 `application.yml` 里真�?
存在）�??

#### 归档会话轨迹的读取（D49�?

D47 �? `ARCHIVED` 第一次能�?**作业**到达，D48 让它在存储层第一次有�?**可验证的凭据**—�?�但两轮下来�?
**轨迹本身从应用侧读不到了**：归档会 evict Redis 窗口，�?�服务里没有任何代码路径能把�?个会话的消息读回来�??
`ChatController` 只负责追加新的一轮，`SessionController` 只有 create / get / close / archive / list�?
`MedSessionArchiveExportService#verify` 读冷表只是为了算摘要、且它刻意不对请求�?�开放�?�于是�?�归档�?�在应用
语义上等于�?�消失�?�：医生看得�? `med_session` 那一行（`status=ARCHIVED`），却看不到这次会诊说过�?么�?��??
冷副本是唯一能证明�?�归档了�?么�?�的东西，�?�本服务自己解不了它。D49 补的正是这条**�?**路径，并且先补读�?
再谈清：**没有读路径就绝不能删热行**（D50 因此站在�?条已被证明可用的读路径之上）�?

`MedTranscriptService#read(tenantId, deptId, sessionId)` 返回 `SessionTranscript`（`sessionId` /
`status` / `source` / `checksum` / `messages`）�??**读哪�?份靠摘要判定，不靠时�?**�?

- `status != ARCHIVED`，或该会�?**没有**导出清单 �? 热分表就是唯�?副本，直接返回（`source=HOT`）�??
  「归档了但从未导出�?�是没开 `med.session.archive.enabled` 的部署的常�?�，拒读它等于把可�?�的后台作业
  变成读病历的前置条件�?
- 有清单时，按 `TranscriptDigests` 重算热轨迹摘要：等于清单里的 `payload_checksum` �? 热行仍是那份被认�?
  的轨迹，返回 `HOT`�?
- 否则读冷副本并按同一规范重算：等于清单摘�? �? 返回 `COLD`（`ProtoMessageCodec#decodeMessage` 逐条解回
  统一存储实体）�?�这同时覆盖�? D50 之后「热行已删�?�与「删到一半�?�热行残缺�?�两种形态，D50 不需要再加分支�??
- **两份都对不上 �? �? `STORAGE_ERROR` 拒绝返回**：返回热行等于交付档案说「不是这份�?�的字节，返回空轨迹
  等于把数据丢失报成�?�这次会诊是空的」�?�拒绝是唯一诚实的答案，而且很响�?

工程取舍�?

- **授权完全复用生命周期服务**：`read` 先经 `MedChatSessionService#getSession`—�?�租�?/科室不匹配按
  `NOT_FOUND` 上报、患者越权由 `PatientAccessGuard` 拒绝（`FORBIDDEN`）�?�读路径不自�? scope 判断，也**�?
  新增任何「按 sessionId 直读」的无守卫原�?**（D41/D42 收敛掉的那类缺口）�??
- **摘要口径只有�?�?**：新�? `TranscriptDigests` 收拢「热轨迹 �? 规范摘要」与「冷副本 �? 规范摘要」两�?
  构�?�，`MedSessionArchiveExportService` 的两处私有实现改为委托它，使「导出认证的摘要」�?�复核重算的摘要�?
  「读取校验的摘要」在代码上不可能是三套口径�??
- **不加锁�?�不加开�?**：写入路径每轮重发整窗且逐条幂等（D44），读到的永远是完整行；冷副本是冻结快照�?
  读是常驻能力—�?�能被开关关掉的读路径等于给运维发一把�?�静�? 404」的钥匙�?
- **响应暴露 `source` �? `checksum`**：运维要拿它�? `med_session_archive.payload_checksum` 比对�?
  客户端要能察觉两次读之间轨迹变了。消�? DTO **不做文本脱敏**：脱敏层针对手机�?/身份�?/病历号，而临�?
  正文本身就是这条记录的内容，调用方已�? `PatientAccessGuard` 限定为本�?/本科室�??

守护测试：`MedTranscriptServiceTest`（热读不碰归档表、归档但未导出仍读热表�?�热行残缺时回落冷副本�??
两份都对不上�?**拒绝**、坏 Protobuf 载荷拒绝而非跳过、存储故障映射为 `STORAGE_ERROR`、越权由生命周期
服务抛出）�?�`SessionTranscriptTest`、`TranscriptDigestsTest`、`TranscriptResponseTest` /
`MessageResponseTest`、`SessionControllerTest`，以�? `MedStorageAndLockIntegrationTest` 在真�? MySQL �?
验证「把热行删干�?后仍能按 `med_session.proto` 读回同一段轨迹�?��??

#### 已认证冷副本的热分表清理（D50�?

D47 归档、D48 认证冷副本�?�D49 把冷副本读回来�?��?�但三轮下来�?16 �? `med_message_*` 热分表里的行**�?行都没少**�?
「已归档」从来没有让热层变小，冷热分层只做了�?半�?�D50 补上另一半，它是**全项目唯�?会删除临床数�?**的代�?
路径，因此守卫也�?多�??

**凭什么可以删**：只有存在第二份、且被认证过的副本时，删除才是可交代的�?�所以一个�?��?�要通过**两重独立
证明**，顺序不是实现细节：

- **先验冷副�?**。清单（`med_session_archive.payload_checksum`）认证了�?份摘要，冷副本按同一规范
  （`TranscriptDigests.ofArchived`）重算必须复现它�?**在它成立之前，热行是这段轨迹的唯�?副本**，删掉就�?
  数据丢失—�?�所以冷副本不成立时连热分表都不读�??
- **再验热分�?**。热轨迹�? `TranscriptDigests.ofTranscript` 重算也必须复现同�?摘要。热行若已漂移，说明
  分表里躺�?**没人认证过的消息**，删掉就毁了它们的唯�?记录—�?�因此漂移同�?**拒绝**，认证副本安然留在冷表�??

�?个�?��?�只有三种归宿：**认证通过且热行仍�?** �? 删热�? + 打�??役标记；**认证通过但热行已�?** �? 没得删，但仍�?
打标记（否则�?旧的那批已清理会话会在每轮被反复取出，作业永远够不到后面的）�?**对不上账** �? 拒绝，既不删�?
不标记，计入 `refused` 并带原因上报�?

工程取舍�?

- **�?役标记放�? `med_session.purged_at`，不放在冷表**（V6 迁移加列，可空）。冷行是「归档了�?么�?�的**证据**�?
  清单�?**认证**，本项目在导出之后再没有写过这两张表，D50 也不破例—�?�删除只针对 `med_message`。�?��?�查�?
  `purged_at IS NULL` 因此必须留在 SQL 里：若改成�?�读�?遍热分表看还有没有行」，�?旧的那批已清理会话恰好就�?
  上一轮清掉的那批，作业会永远原地打转（与 D48 �? `NOT EXISTS` 同源）�??
- **先删后标�?**，不合并成一条语句（它们分属分片表与会话登记表两个域，且顺序有意义）：中断只会留下�?�行没了�?
  还是候�?��?�的会话，下�?轮发现无行可删�?�打上标记即收敛；反过来则可能留�?**再也没人看的�?**�?
- **冷静�? `min-archived-age` 默认 7d**：D47 承诺过�?�误归档可以改回来�?�，而改回来�?要轨迹还在�?�这个窗口就�?
  让那句承诺不落空的机制，而不是靠「作业跑得慢」�?��??**�? D51 起这句话不再只是�?句承�?**：这个窗口恰好就�?
  `MedSessionRestoreService` 能搬回一个会话的区间（见下一节）�?
- **三道保守�?�?**：`enabled=false`、`dry-run=true`，再加冷静期。dry-run **仍然跑完整验�?**（读清单、两份副�?
  与摘要），所以报告不只是「有多少候�?��?�，而是「有多少会被清理、有多少会被拒绝」�?��?�这才是�?份能用来决定要不�?
  真正启用的报告�??
- 集群互斥 `med:lock:session:purge`（抢不到�? `skipped-lock-held` 而不碰数据库）；`batch-size × max-batches`
  给单次运行封顶，`remaining` 报告积压量�??
- **D51 起每个�?��?�还要拿会话锁，并在锁内重读状�??**。原实现刻意不拿锁，理由写得很清楚：候�?�都�? `ARCHIVED`�?
  `SessionStatus#isWritable()` 把它们排除在写入路径之外，�?�真正能发现「读到一半�?�的是摘要比对（锁只能预防，
  校验能发现）�?**D51 加了第一个能离开 `ARCHIVED` 的写者（搬回），而这个前提当场失�?**—�?��?�且摘要比对
  **看不�?**它：搬回不改轨迹的任何一个字节，只改状�?�与认证。于是�?��?�在选取时是 `ARCHIVED`、在删除时可能已经是
  `ACTIVE`，删掉的就是医生刚搬回来的会话的热行，读路径会把它报成�?�这段会诊是空的」�?�现在每个�?��?�都�?
  `SessionLockService` 的会话锁内处理�?�并在锁�? `selectById` 重新确认状�?�；�? `ARCHIVED` �? `skipped` 零改动，
  锁忙也记 `skipped` 而不是失败（�? D47 同源）�?�摘要校验一条不减�??
- 告警�? `session-purge-completed`（INFO，只在真的删了东西且�? dry-run 时发）�?�`session-purge-refused`
  （WARNING�?**�?份没�?**，但它是唯一能说「这份会诊的两份副本对不上�?�的信号，且不会自愈）�??
  `session-purge-failed`（WARNING）�??**「作业停了�?�和「医院没有可清理的会话�?�外观完全一样�??**

守护测试：`MedSessionPurgeServiceTest`（锁被占时不�? MySQL、dry-run 零写入却跑完整验证�??**冷副本不成立�?
连热分表都不�?**、热行漂移时拒绝而非删除、热行已空时打标记�?�删除失败不留标记�?�单个�?��?�失败不中断整轮）�??
`SessionPurgeMapperShardingTest`（真�? DDL �? V6 加列、�?��?�查询四条谓词缺�?不可、`markPurged` �? CAS�?
`deleteBySessionId` 只删�?个会话的�?个分片且不碰冷表）�?�`MedSessionPurgeConfigTest`（开关真的增�? Bean，且
`@Scheduled` 的占位符键在 `application.yml` 里真实存在）、`MedSessionPurgeSchedulerTest`（完�?/拒绝/失败三种
告警�? dry-run 静默），以及 `MedStorageAndLockIntegrationTest` 在真�? MySQL + Redis 上跑完整条链路：**�?
`MedSessionPurgeService` 真删热行，再�? D49 的读路径读回冷副�?**�?
按项目惯例，两条关键守卫**先被亲眼看过它变�?**：把「冷副本对不上就拒绝」改成�?�照删�?�，只有
`MedSessionPurgeServiceTest$Refusals.refusesWhenTheColdCopyDiffers` 变红；把候�?�查询里�?
`purged_at IS NULL` 去掉，只�? `purgedSessionsLeaveTheCandidateSet` 变红；还原后重跑全绿�?

#### 误归档会话的搬回（D51�?

**补上的是那句被引用了六次、却从来没有代码兑现的话�?** `MedSessionRetentionService` 的类注释、`MedSessionArchiveProperties`�?
`MedSessionPurgeProperties#minArchivedAge`、`application.yml` 与两�? README 都在说�?�误归档的会话可以搬回来」，D50 甚至
为它付出�? 7 天冷静期—�?��?�在这之前，服务�?**没有任何代码能把�?个会话搬回来**：`MedChatSessionService` 只有
create / get / close / archive / list，`closeSession` �? javadoc 还把 `ARCHIVED` 写成「终态�?��?�这是阶�? 8�?11 那类偏差
�?**注释承诺了代码没有的行为**）的�? 6 次出现，而且这次承诺的代价已经被真实支付�?

`MedSessionRestoreService`（常�? `@Service`�?**没有�?�?**—�?�它�? `archiveSession` 的�?�操作，能关掉它等于让误归档不可挽回�?
暴露 `ChatSessionDO restore(tenantId, deptId, sessionId)`，端点是 `POST /api/sessions/{sessionId}/restore`。授权完全复�?
`MedChatSessionService#getSession`（越�? `FORBIDDEN`、跨租户/科室按不存在上报 `NOT_FOUND`），**不新增任何无守卫�?
「直接改状�?��?�原�?**（D41/D42 的教训），状态迁移在会话锁内完成�?

**搬回的前提是活副本仍然是那份被认证的轨迹**，三道检查按序：

1. 状�?�必须是 `ARCHIVED`—�?�只有归档会话需要搬回；
2. `med_session.purged_at` 必须�? `NULL`—�?�热行已�? D50 回收的会话，其活副本**不再存在**�?
3. 若存在导出清单，热轨迹的摘要必须复现清单�? `payload_checksum`（复�? `TranscriptDigests`，与导出 / 复核 / 读取 / 清理
   同一口径）�??

②③ **不是冗余**：③ 抓�?�漂移�?�，�? 抓�?�已被回收但轨迹恰好为空」这�? �? 看不见的形�?�（空轨迹的摘要�? `sha256("")`�?
�?份被回收的空轨迹仍能复现它自己的认证）�??

**搬回刻意不重建热行�??** `med_message_archive` �? `med_message` 的回灌会让�?�归档�?�变成可逆的物理操作，�?? D50 的冷静期正是�?
「回�?**之前**可以搬回」�?�设。回收之后会诊记录并没有丢�?��?�D49 的读路径仍然从认证冷副本把它读回来�?��?�只是活副本不再可重建�??
这条界线就是「为�?么是 7 天�?�的答案�?**冷静期不是延迟，它是搬回窗口**�?

**撤销认证的时机与顺序不可交换�?** �? `SessionArchiveMapper#deleteManifest`，再
`ChatSessionMapper#updateStatus(sessionId, ACTIVE, ARCHIVED, now)`�?

- 清单�?**状�?�行**（D48 的导出�?��?�谓词与 D50 的清理�?��?�谓词都读它），冷行才是**证据**，所以搬回时离开的是清单�?
  不是冷行�?
- 中断在两步之间留下�?�`ARCHIVED` 且无清单」，下一次导出会把同�?份轨迹重新认证�?�自然收敛；反过来（先翻状�?�）会留�?
  「`ACTIVE` 却带�?�?份描述旧轨迹的清单�?�，而导出的候�?�谓词是 `NOT EXISTS (manifest)`—�?�它**永远不会再被认证**，冷副本
  会一直声称自己是�?段已经不存在的轨迹，清理作业则每轮都拒绝它；
- 撤销认证不删任何字节：删除前已经证明热行复现了它认证的内容，重新认证只需�?次导出�??

**同时给两个冷热作业补上会话锁�?** D48 �? D50 都论证过「�?��?�是 `ARCHIVED`，写入路径拒绝写归档会话，所以不�?要抢会话锁，
摘要比较才是发现撕裂读的手段」�?��?�搬回让这个前提失效，�?�摘要比较看不见它�?�`MedSessionPurgeService` �?
`MedSessionArchiveExportService` 的每个�?��?�现在都在会话锁内处理，并在锁内重读会话状�?�；�? `ARCHIVED` �? `skipped` 零改动�??
导出的那条尤其危险：给一个刚被搬回的会话写清单，会让�?**永远无法再被认证**�?

守护测试：`MedSessionRestoreServiceTest`（搬回�?�非归档拒绝、`purged_at` 非空拒绝、热行漂移拒绝�?�无清单时直接搬回�??
**清单先删后翻�? `InOrder` 顺序断言**）�?�`SessionControllerTest`、`MedSessionPurgeServiceTest` /
`MedSessionArchiveExportServiceTest`�?**锁被�? �? `skipped` 且一�? mapper 都没�?**、�?��?�已被搬�? �? `skipped` 零删除�??
**状�?�重读发生在会话锁内**），以及 `MedStorageAndLockIntegrationTest` 在真�? MySQL + Redis 上的完整闭环�?
**归档 �? 导出 �? 搬回（热行�?�字节未变�?�状�? `ACTIVE`、清单已撤销）→ 追加新的�?�? �? 再归�? �? 重新导出（冷副本长到 4 条）
�? 可清�?**，外加�?�热行被回收后搬回被拒，但记录仍可从冷副本读出�?�与「会话锁被别的线程持有时清理跳过它�?�一行不删�?��??

#### 孤儿冷副本的回收（D52�?

**补上的是 D51 自己制�?�出来的那个尾巴�?** D51 搬回�?个会话时会撤�?它的导出清单，但 `med_message_archive` 里的字节�?行不�?
—�?�于是冷表里留下了一�?**没有清单的孤儿快�?**。它既不是证据也不是状�?�：读路径不会读它（`MedTranscriptService` 靠复现清�?
摘要决定谁作答，而没有清单），D50 也不会碰它（清理只删 `med_message`）�?�它只是占着空间的一份重复副本�??

`MedSessionReclaimService`（由 `med.session.reclaim.enabled` 门控，与 D47/D48/D50 同源）把这份副本�?役掉，并且是本项�?
**第二个会删除临床数据的作�?**。三道判定按序，缺一不可�?

1. **会话必须已经不是冷的**。�?��?�查询只�? `status < ARCHIVED` 的会话（见下），并在会话锁内重读状�?��?��?�`ARCHIVED` 会话
   的未认证冷副本是**导出作业正在进行的工�?**，不是孤儿：导出马上要认证的就是这些行，回收它们只是让两个作业互相拆台；
2. **必须没有活清�?**。清单让冷副本变成证据，而证据谁都不能删。这�?条在**锁内**复查而不是信候�?�查询，因为候�?�查询在锁外
   跑过：中间被重新归档并导出的会话，否则会丢掉那份刚刚被认证的行�?��?�正�? D48 存在的意义所在（�? D50 的锁内状态重读同形）�?
3. **活轨迹必须包含冷副本的每�?条消�?**。这�?条替代了清理作业用的摘要比对：摘要比对是「关于某份被认证轨迹」的主张，�?�孤�?
   **没有认证可比**。能�?查的�?**包含关系**—�?�冷副本是活轨迹的子集，�?以删掉它不会删掉任何「别处没有�?�的东西�?

�? 3 条是让这个作�?**不必借用别的组件的不变量**也能安全的原因�?��?�冷副本总是冗余的，因为唯一会毁掉热行的路径（清理）�?
没有清单时拒绝执行�?�这句话今天成立，但它是�?个关�? D50 的论证；D48/D49/D50 学到的同�?课是—�??**属于别的组件的不变量，要�?
在本地重新建立，要么被下�?个迭代打�?**。所以作业真的去读一遍活轨迹，冷副本里有任何�?条它没有的消息就拒绝。健康部署里这个
分支不可达，而这正是它的价�?�：代价是一次读，换来的是�?�释放了�?份冗余副本�?�与「删掉了某段会诊的唯�?记录」之间的区别�?

其余工程取舍�?

- **不需要�??役标记，也没有冷静期**，这两条都与 D50 相反且都是刻意的。标记不�?要，因为**候�?�谓词本身就能观察到删除**（冷行没�?
  就不再是候�?�），中断后下一轮自然收敛；冷静期不�?要，因为删除它删掉的东西**不摧毁任何能�?**—�?�字节还在活轨迹里�?�会话也已经
  可写—�?�所以窗口只会推迟空间的释放，同时假装在保护�?么（D50 的窗口存在是因为它让「搬回�?�变得不可能）�??
- **包含关系按消�? ID 比，不按字节�?**。冷行的载荷就是从同�?条消息编码来的，而本项目没有任何路径会改写已落库的消�?
  （追加是 `insertIfAbsent`，`med_message` 唯一�? UPDATE �? `masked` 标志—�?�D44 的契约）。把活行重新编码去比字节，只会引�?
  第二套更弱的相等口径（map 顺序的差别就能拒掉一份健康副本），回答的却是同一个问题�?�摘要机制同样刻意不复用：它�?要一个可比的
  认证，�?�这个作业的前提恰恰是�?�没有�?��??
- 集群互斥 `med:lock:session:reclaim`（抢不到�? `skipped-lock-held` 而不碰数据库），每个候�?�在 `SessionLockService` 的会话锁�?
  处理，`batch-size × max-batches` 给单次运行封顶�??
- 告警�? `session-reclaim-completed`（INFO，只在真的删了东西且�? dry-run 时发）�?�`session-reclaim-refused`（WARNING�?**�?份没�?**�?
  但它是唯�?能说「有�?份会诊副本应用侧对不上账」的信号）�?�`session-reclaim-failed`（WARNING）�??

守护测试：`MedSessionReclaimServiceTest`�?**活轨迹少�?条消息就拒绝、活轨迹为空也拒�?**、清单在锁内出现 �? `skipped` 且连冷副�?
都不读�?��?��?�又变冷 �? `skipped` 零归档读取�?�dry-run 零写入却跑完整验证�?�锁被占时不�? MySQL、单个�?��?�失败不中断整轮）�??
`SessionReclaimMapperShardingTest`（真�? DDL 下�?��?�查询三条谓词缺�?不可�?**`ARCHIVED` 必须保持�?高状态码**（`< ARCHIVED`
等价于�?�非归档」是索引区间推理的前提）�?**删除冷行本身就是完成信号**、`deleteColdCopy` 只删�?个会话的冷行且不碰清单表�? 16 �?
热分表）、`MedSessionReclaimConfigTest`（开关真的增�? Bean、`@Scheduled` 占位符键真实存在�?**刻意没有冷静期键**）�??
`MedSessionReclaimPropertiesTest`、`SessionReclaimReportTest`、`MedSessionReclaimSchedulerTest`（完�?/拒绝/失败三种告警�?
dry-run 静默），以及 `MedStorageAndLockIntegrationTest` 在真�? MySQL + Redis 上跑完整条链路：**用真实导�? + 搬回制�?�孤�? �?
回收�? �? 活轨迹一行不少�?�读路径仍从热分表作�?**，外加�?�有清单的冷副本�?行不动�?�与「活行被抹掉后回收被拒�?��??
按项目惯例，关键守卫**先被亲眼看过它变�?**：把包含关系�?查短路成「照删不误�?�，变红的正好是拒绝类用例�?��??
`MedSessionReclaimServiceTest$Refusals` 的三条（少一条消息�?�活轨迹为空、被拒的副本留在候�?�集里）�?
`dryRunReportsRefusals`（dry-run 也必须报告拒绝），其�? 26 条全绿；把�?��?�查询里�?
`NOT EXISTS (med_session_archive)` 去掉，变红的正好�? `SessionReclaimMapperShardingTest` 的两条�?��?�用�?
（`candidateQueryRequiresEveryPredicate`、`countMatchesTheSelection`），其余 5 条全绿；两处还原后重跑全绿�??
新增的四个文�?/告警守卫同样被看过变红：删掉三份文档里的小节标题、把配置前缀与告警名改名，四个套件各红一条�??

#### 后台作业的运行账本与停摆�?测（D53�?

**补上的是�?条结构�?�缺口，而不是一个功能�??** D47 / D48 / D50 / D52 的四份文档都写着同一句话—�?��?�作业停了与医院没有
可清理的会话外观完全�?样�?��?��?�但四个作业**没有任何东西能回答�?�它上一次运行是�?么时候�??**：告警只�?**失败**时发
（`-failed`），或在**真的做了�?**时发（`-completed` INFO，安静的�?夜什么都不发）�?�于是�?�作业健康且无事可做」与
「作业在三个月前就死了�?�的可观测面完全相同：零告警、零指标、零日志�?

更根本的�?条：**依赖作业运行才能产生的告警，永远无法发现作业没有运行**。各作业�? `-failed` 规则全部由作业自己发出，
�?以它们对「作业整个停了�?�这�?类故障结构�?�失明�??

唯一沾边的既有信号是 `med_qa_alert_last_epoch_seconds`，�?�它�? javadoc、`docs/DEPLOYMENT.md` §7.4 与英�? README
都写�?它�?�可用于 dead-man's-switch 规则」�?��??**但这条规则从来不存在**，�?�且这个 gauge 的语义也做不到：它度量的�?
「上�?**告警**是什么时候�?�，而死信开关要回答的是「上�?**评估**是什么时候�?��?�一个运行正常的医院**不产生告�?**，基�?
它的�?关会为一次正确的部署永久误报。这是阶�? 8�?12 那类偏差的第 7 次出现（**注释承诺了代码没有的行为**），也是�?
项目第一次出现�??**承诺的守卫在文件里连�?行都没有**」的形�?��?��?�前六次至少有一个写好了但没被调用的组件。三处错误承�?
�? D53 �?并修正�??

`MedJobRunLedger`（新�? `com.med.qa.job`）是各后台作业共用的�?份运行账本（D55 起共五个）：每个作业�?**装配�?**注册�?次（幂等），
此后每次运行—�??**无论跑完、被互斥挡下还是抛异�?**—�?�都记一条�?�它发布四个 Micrometer 计量�?

| 指标 | 类型 | 含义 |
|---|---|---|
| `med_qa_job_last_run_epoch_seconds{component}` | gauge | �?近一�?**尝试**的墙钟秒�?**每种结局都刷�?**，包括抢不到锁�?�让位的那些 |
| `med_qa_job_last_success_epoch_seconds{component}` | gauge | �?近一�?**真正跑完 passes** 的墙钟秒；只�? `COMPLETED` 刷新 |
| `med_qa_job_expected_interval_seconds{component}` | gauge | 该作业被装配时的 `check-interval`（秒）�?��??**规则拿它当阈�?**，所以改配置不需要改规则 |
| `med_qa_job_runs_total{component,outcome}` | counter | 按结�?计数的运行次数，`outcome` �? `COMPLETED` / `SKIPPED_LOCK_HELD` / `FAILED` |

**两条规则问的是两个不同的问题**：`MedQaBackgroundJobStalled`（warning�?**按实�?**，`time() - last_run > 2.5 ×
interval + 300`，`for: 15m`）回答�??**这个 Pod 的调度线程是不是停了**」；`MedQaBackgroundJobNotCompleting`
�?**critical**�?**按集�?** `max by (component)`，同�?阈�?�）回答�?**有没有任何副本真的在干活**」�??**为什么必须分�?**�?
`last_run` �? `SKIPPED_LOCK_HELD` 时也会刷新（抢不到锁是互斥在工作，不是实例停摆），所以一�?**被泄漏的
`med:lock:session:*` �?**会让某个副本永久占着互斥，其余副本每轮都�? `SKIPPED_LOCK_HELD`—�?�`last_run` 看起来完�?
新鲜、四个作业却全部变成空转。只�? `last_success` �?**集群�?大�??**能发现它。`MedQaBackgroundJobNotCompleting` 因此
page：它是唯�?�?�?**由数据的缺席产生**的信号，作业自己发出的任何告警都覆盖不了「作业什么都没发出�?�这种情况�??

其余工程取舍�?

- **标签�? `component` 而不�? `job`**。Prometheus �? `job` / `instance` 保留给抓取目标，默认 `honor_labels: false`
  下被采集指标里的同名标签会被改名�? `exported_job`，于�? `job=~"session-.*"` 的规则会**解析成功、采集成功�?�永�?
  不匹配任何数�?**—�?�正�? D53 要消灭的那类静默失效。复�? `component` 还让选择器与 `med_qa_alert_total` 用同�?�?
  子系统命名，�?块面板同时覆盖两者�??
- **两个时间戳从注册那一刻起�?**（不�? 0）：刚启动的实例还没跑过任何�?次，�? 0 起算会让每条比较 `time()` 的规则在
  每次重启后的整个 `initial-delay` 里误报�?�代价是「一直没跑完」要�? 2.5 个间隔才被报出来，与「调度器整个停了�?
  同一个阈值�??
- **注册的幂等是契约而不是优�?**：第二次注册不得重置时间戳，否则「重新注册一次�?�就成了让停摆作业看起来活着的开关�??
- **作业被关掉时不发布任何序�?**，规则落空�?�不告警�?**「故意关闭�?�是运维决策，不该被 page**�?
- **账本自身没有任何�?�?**：它是�?�作业没跑�?�的唯一证据来源，能关掉它等于一次�?�关掉所有作业的可观测�?��??
- **告警监控器（`MedStorageAlertMonitor`）不在范围内**：它的存活是个先有鸡还是
  先有蛋的问题—�?�告警链无法报告自己的生产�?�已死�?��?�只能由 `MedQaTargetDown` 在进程层面覆盖�?�这�?**刻意的范围边�?**�?
  写进文档而不是留给读者猜�?
- **看不见重启频率高于阈值的 Pod**：进程内心跳的固有边界，�? `up` 抖动�? `MedQaTargetDown` 覆盖。要�?条抗崩溃循环�?
  死信�?关，只能把心跳落到进程之外�??

守护测试：`MedJobRunLedgerTest`（注册幂等且**不重�?**时间戳�?�两个时间戳在注册时都等于当前时刻�?��?��?�重启后不误报�?�的
可执行版本�?�`SKIPPED_LOCK_HELD` 只刷�? `last_run`、`FAILED` 只刷�? `last_run`、三种结�?各自计数、未注册的作业记�?
直接拒绝、两个作业的标签互不串扰）�?�`MedJobRunTest`、`MedJobObservabilityConfigTest`�?**�?有作业全关时账本仍在**）�??
各作业的 `*SchedulerTest`（三种结�?分别记进账本，且抛异常时账本**先于**告警—�?�用 `InOrder` 断言，因为告警链自己挂掉时不�?
再把「作业跑过�?�这条唯�?证据�?起丢掉）、各作业�? `*ConfigTest`�?**账本发布�? `expected-interval` �? `@Scheduled` 占位�?
读到的是同一�? `check-interval`**，占位符的字面回�?�?旦生效就会在这里变红）�?�`AlertingStackConfigTest`（规则里出现�?
每个 `med_qa_job_*` 名字都必须属�? `MedJobRunLedger` 的常量�?�三�? gauge 必须都被引用、�?�择器必须匹配各作业�?
component �?**不匹�?**告警监控器的、抓取配置不得打�? `honor_labels`）�?�按项目惯例，新守卫**先被亲眼看过它变�?**�?
把账本改成只�? `COMPLETED` 时刷�? `last_run`、把注册改成每次都重置时间戳、把英文 README 的小节标题删掉，三处各让
对应用例变红，还原后重跑全绿�?

#### 冷库规模与年龄上报（D54�?

**D53 回答「作业还活着吗�?�，D54 回答「作业还跟得上吗」�??** D47/D48/D50/D52 造出的冷热链路自此完整�?��??
归档、导出�?�清理�?�回收各有守卫�?��?�但**没有任何指标�? `med_message_archive` 现在有多大�?�最老的数据有多�?**�?
「回收在正常工作」与「回收追不上产生速度」的外观完全�?样，安静�?夜�?�零告警、零指标。D54 发布三个 gauge�?

| 指标 | 类型 | 含义 |
|---|---|---|
| `med_qa_cold_store_rows` | gauge | 冷表当前行数（`COUNT(*)`�? |
| `med_qa_cold_store_oldest_row_age_seconds` | gauge | 冷表�?老一行的年龄（秒，由 `MIN(created_at)` 推出；空表为 `0`�? |
| `med_qa_cold_store_reclaim_backlog` | gauge | 上一�?**被允许删�?**的回收运行留下的孤儿积压 |

并配�?条规�? `MedQaColdStoreBacklogGrowing`（warning，`min_over_time(med_qa_cold_store_reclaim_backlog[24h]) > 0`�?
`for: 6h`）：积压�?**�?整天从没降到�? 0**。表达式刻意不用 `deriv()`—�?�健康的排空每个采样点都�? `0`，对阶梯�?
gauge 求导只添故障模式，不添问题；`min_over_time` 在采样稀疏时�?化成「没有数据�?��?�不是错误结论�??

关键取舍�?

- **行数与年龄是数据的事实，不是动作的事�?**：导出与回收在每�?�?**持有集群互斥�?**的运行之后都刷新它们�?
  dry-run 也包括�?��?�只做测量的部署同样报告冷库有多大；让位的运行什么都不发，握�?锁的那个副本在测�?
- **积压量只由被允许删除的运行发�?**（复用回收报告自己的 `remaining`，不新写扫描）：dry-run 的积压不可能
  下降，把它发出去会让规则永久误报那些**只测�?**的部署�?�dry-run 回到 `true` �? gauge 会保留上�?次删除运�?
  的数值，这是写明的取舍�??
- **懒注册，没有�?�?**：三�? gauge �?**第一次测量时**才注册，作业全关的部�?**�?条序列都不发�?**—�?�预先导�?
  �? `0` 会被读成「冷库是空的」，而这是一个没人验证过的断�?。能关掉它们的开关等于关掉冷库唯�?的规模信号�??
- **只读元数�?**：`COUNT(*)` �? `MIN(created_at)`，不解码任何 Protobuf 正文，也不新增任何删除能力�??
- **冷表�?老一行不等于�?老的孤儿**：表里也有清单认证的证据行，`MIN(created_at)` 覆盖整张表�?��?�它回答「冷库里
  �?老的数据有多旧�?�，在孤儿占多数的表上就是�?�最老的孤儿待了多久」的元数据答案�??

守护测试：`MedColdStoreMetricsTest`、`MedColdStoreMetricsConfigTest`、两�? `*SchedulerTest`（dry-run 只刷�?
规模不发布积压�?��?�这条边界防的正是�?�只测量的部署被永久 page」）、`SessionReclaimMapperShardingTest`（两个聚�?
在真�? H2 + ShardingSphere 上跑通）、`AlertingStackConfigTest`（规则里的每�? `med_qa_cold_store_*` 名字�?
必须属于 `MedColdStoreMetrics` 的常量）。按项目惯例，新守卫**先被亲眼看过它变�?**�?

#### 审计日志的保留裁剪（D55�?

**D53/D54 之后，最后一张只增不减的表是审计轨迹�?** `AuditLogMapper` �? javadoc �? D23 起就写着这条轨迹只增不减�?
并说明�?�保留裁剪属于一个有自己的授权�?�与产生它的请求路径无关的数据库级作业�?��?��??**但这个作业从来不存在**。于�?
`med_audit_log` 每一被审计一次医疗操作就追加�?行，从来没有任何代码删过�?行：�?个每天几千次问诊的医院，审计�?
只增不减，既没有保留策略，也没有任何指标说它现在有多大�?�这是阶�? 8�?13 那类偏差�?**注释承诺了代码没有的行为**�?
的第 8 次出现，形�?�与 D53 相邻—�?�被承诺的后台能力连�?行代码都没有�?

`MedAuditLogRetentionService` 把这个作业补上，与四个会话作业同形：

| 维度 | 决策 |
|---|---|
| 谁能�? | **只有定时�?**。没有任�? HTTP 端点能触发裁剪�?��?�那正是 Mapper javadoc 排除的�?�请求路径删除�?? |
| 删什�? | `created_at` 早于 `now - retention-days` 的行，跨全部租户；`DELETE �? WHERE created_at < ? LIMIT ?`，单轮最�? `max-batches` 条这样的语句 |
| 凭什么删 | **保留窗口本身就是守卫**。审计行没有任何第二份副本，D50/D52 那套「删前证明别处还有�?�在这里不存在也不可能存在；�?�? `retention-days` �?**下限 90 �?**，配低了�?**上下文启动失�?**而不是静默裁�? |
| 为什么不搬冷�? | V3 的注释论证过审计表刻意不含临床载荷�?��?��?�把受保护信息复制进第二个有自己保留规则的存储是负�?��?��?�给审计行建冷库正是它反对的那件�? |
| 互斥 | Redisson `RLock`，键 `med:lock:audit-log:retention`（不可配置）；抢不到锁记 `skipped-lock-held`，一�? MySQL 都不碰；Redis 不可达向上抛 |
| 默认 | `enabled=false` **�?** `dry-run=true`；dry-run �?行不删，但报告的 `deleted` �?**精确的模拟�??**（按 `min(剩余过期�?, batch-size)` 逐批推算），运维拿它就能算出打开�?关后要跑几轮 |
| 失败语义 | **批失败即整轮失败**（与四个会话作业「单候�?�失败不中断」刻意不同）：一批删不动通常意味�? MySQL 不舒服，部分报告只会少报损失 |
| V7 迁移 | `idx_med_audit_log_retention (created_at)`—�?�保留扫描是仓库里第二条没有租户维度的查询，三条既有复合索引全部�? `tenant_id` 打头，服务不�? `created_at < ?` |

告警与可观测：`audit-log-retention-completed`（INFO，只删了东西且非 dry-run 才发�?/
`audit-log-retention-failed`（warning，规�? `MedQaAuditLogRetentionFailed`）；作业注册为账本的**第五个作�?**
（`component="audit-log-retention"`），因此 §7.14 两条停摆规则的�?�择器从 `session-.*` 扩成
`session-.*|audit-log-retention`—�?�不扩的后果正是 D53 要消灭的那类静默失效：规则解析成功�?�采集成功�?�永不匹�?
新作业�??**刻意没有发布审计表规�? gauge**：审计表按设计就该增长，「是否跟得上」由每轮报告�? `remaining` 与账�?
回答，一个没有规则消费的 gauge 是未验证的面�?

守护测试：`MedAuditLogRetentionServiceTest`（锁被占不碰 MySQL、dry-run 零删除且模拟值精确�?�保留期下限被拒�?
批失败整轮失败�?�只删早于截止线的行）�?�`AuditLogRetentionMapperShardingTest`（H2 + Flyway + ShardingSphere
真跑两条新语句）、`MedAuditLogRetentionPropertiesTest`、`MedAuditLogRetentionConfigTest`�?
`MedAuditLogRetentionSchedulerTest`（三种结�?记账本�?�抛异常时账本先于告警�?�dry-run 不发 completed）�??
`AuditLogRetentionReportTest`，以及文档三件套�? `MedProductionStartupIntegrationTest` �? V7 断言。按项目惯例�?
新守�?**先被亲眼看过它变�?**�?

#### 审计查阅端点（D56�?

**D55 之后，审计轨迹�?�能写�?�能删�?�不能读」�??** `AuditLogMapper#selectPage` / `#countByCondition` 连同完整
XML �? D23 起就写在仓库里，mapper �? javadoc �? V3 迁移的注释都用同�?句话描述它们的用途�?��?��?�audit
reviews filter by tenant/department/operator/action **over a time window**」，V3 的三条复合索�?
（`(tenant_id, dept_id, created_at)` 及其 operator/action 变体）也正是为这种时间窗范围扫描而建�?
**但这两个读方法至今没有任何生产调用方**：医院拿不到「上周谁动过这个会话」的答案，只能派人连�?
`SELECT`。这是阶�? 8�?14 那类偏差�?**注释承诺了代码没有的行为**）的�? 9 次出现，形�?�与 D53 相邻—�??
被承诺的读能力连�?个调用点都没有�??

D56 把这两个方法接进调用链，且只补读、不新增任何写�?�删或度量面�?

| 维度 | 决策 |
|---|---|
| 端点 | `GET /api/audit/logs`，`@RequireDept(source = QUERY, roles = STAFF)`—�?�查阅操作轨迹是 staff 专属能力，患者不得读取；科室边界�? D22 拦截器保证，调用方只能看本科�? |
| scope | `tenantId` / `deptId` **必填**，由查询对象 `AuditLogPageQuery` 强制带进每条语句�? WHERE�?**不新增任何按 auditId 直读的原�?**（D41/D42 的教训） |
| 过滤�? | `operatorId` / `action` / `outcome` 可�?�，外加 mapper �? V3 索引承诺的那半个过滤器�?��??**时间�? `createdFrom`（含�?/ `createdTo`（不含）**，与 D55 保留裁剪的截止线同一套半�?口径 |
| 分页 | 默认页大�? 20、上�? 100（`med.audit.default-page-size` / `med.audit.max-page-size`，与 `MedSessionProperties` 同形同默认�?�）；越页返�?**空页带真实�?�数**而不是错�? |
| 留痕 | `@MedAudit(action = "AUDIT_LOG_LIST")`：一个不能被审计的审计查阅接口不是证�? |
| 响应 | `AuditLogResponse` 逐字段镜像存储实体，**不做文本脱敏**—�?�轨迹里只有标识符与结局，没有临床正�? |
| 刻意不做 | 不加 Swagger 分组（端点由默认文档服务）�?�不建冷库或导出（V3 的论证正好反对它）�?�不发布审计表规�? gauge（D55 的同款取舍） |

守护测试：`AuditLogServiceTest`（过滤器透传、时间窗、越页空页�?�超�? `BAD_REQUEST`、MySQL 故障
`STORAGE_ERROR`）�?�`AuditLogControllerTest`（空 scope 拒绝、过滤器组装、DTO 映射、staff-only �?
`@MedAudit` 装配断言）�?�`AuditLogPageQueryTest`（scope 必填、半�?窗口、越界窗口与负边界拒绝）�?
`AuditLogMapperShardingTest` 扩展时间窗用例（H2 + ShardingSphere 真跑两条语句，钉�? `>=` / `<` 的半�?
语义）�?�`MedAuditPropertiesTest` 扩展分页边界，以及文档三件套与三个文档守卫的 D56 断言。按项目惯例�?
新守�?**先被亲眼看过它变�?**�?

---

## 错误�?

| Code | 含义 | 典型场景 |
|---|---|---|
| `0` | 成功 | |
| `40000` | 参数校验失败 | `session` / `message` 缺失、topK 越界（身份字段是可�?�的�?致�?�声明，�? D41）；未确认的部门�? RAG 删除（见 D42�? |
| `40100` | 未认�? | 缺少或无效的 `X-API-Key` |
| `40300` | 无权�? | 患�?�跨会话访问、跨科室访问、请求体声明的身份与 API Key 不一致（D41 / D42）�?�非 STAFF 调用 `/api/rag/**` |
| `40400` | 资源不存�? | 会话不存�? |
| `40500` | 方法不允�? | |
| `40900` | 会话锁占�? | 并发写入同一会话，稍后重�? |
| `42900` | 触发限流 | Redisson `RRateLimiter` 令牌耗尽 |
| `50000` | 内部错误 | |
| `50201` | LLM / Embedding 服务不可�? | 模型网关超时或返回错�? |
| `50301` | 存储不可�? | MySQL / Redis 故障 |

> 失败语义分层：`IllegalArgumentException` = 调用方编程错误；`BizException`（带 ErrorCode�?= 业务错误�?
> 缓存读降级为 miss（MySQL 是真相源）；锁与限流绝不静默降级�?

---

## 环境变量

| 变量 | 默认�? | 说明 |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `dev` | 生效 profile（`dev` / `prod`�? |
| `SERVER_PORT` | `8080` | 服务端口 |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_DATABASE` | `localhost` / `6379` / `0` | 缓存、锁、限流共�? |
| `MED_MYSQL_HOST` / `MED_MYSQL_PORT` / `MED_MYSQL_DATABASE` | `127.0.0.1` / `3306` / `med_qa` | ShardingSphere 数据�? + Flyway 迁移目标（同�?套坐标） |
| `MED_MYSQL_USERNAME` / `MED_MYSQL_PASSWORD` | `med_qa` / `med_qa` | 应用账号 + 迁移账号 |
| `MED_MIGRATION_URL` | �? | 可�?�，整串 JDBC URL 覆盖（留空则用上面的坐标拼装�? |
| `MED_MIGRATION_LOCATIONS` | `classpath:db/migration` | Flyway 迁移脚本位置 |
| `OPENAI_BASE_URL` / `OPENAI_API_KEY` | `https://api.openai.com` / �? | 兼容任意 OpenAI 协议网关 |
| `MED_EMBEDDING_MODEL` / `MED_EMBEDDING_DIMENSIONS` | `text-embedding-3-small` / `1536` | �?�? pgvector 向量列宽度一�? |
| `MED_SECURITY_ENABLED` / `MED_SECURITY_REQUIRE_AUTH` | `true` / `true` | API Key 认证�?�? |
| `MED_SECURITY_DEPT_SCOPE_ENABLED` | `true` | 科室注解权限�?�? |
| `MED_SECURITY_HEADER` | `X-API-Key` | 认证�? |
| `MED_RATE_LIMIT_ENABLED` | `true` | 限流�?关（离线测试�? `false`�? |
| `MED_AUDIT_ENABLED` | `true` | 审计落库�?�? |
| `MED_CACHE_TTL` / `MED_CACHE_MAX_MESSAGES` | `30m` / `200` | 会话缓存窗口 |
| `MED_CHAT_MAX_MESSAGES` | `20` | 短期记忆窗口 |
| `MED_CHAT_STREAM_HEARTBEAT` / `MED_CHAT_STREAM_TIMEOUT` | `15` / `120` | SSE 心跳与超时（秒） |
| `MED_LOCK_WAIT_TIME` / `MED_LOCK_LEASE_TIME` / `MED_LOCK_WATCHDOG_TIMEOUT` | `3s` / `0s` / `30s` | 会话锁（lease 0 = 看门狗续期） |
| `MED_SESSION_RETENTION_ENABLED` / `MED_SESSION_RETENTION_DRY_RUN` | `false` / `true` | 陈旧会话自动归档（默认关闭且只报告，�? D47�? |
| `MED_SESSION_ARCHIVE_ENABLED` / `MED_SESSION_ARCHIVE_DRY_RUN` | `false` / `true` | 已归档会话轨迹冷归档导出（默认关闭且只报告，�? D48�? |
| `MED_SESSION_PURGE_ENABLED` / `MED_SESSION_PURGE_DRY_RUN` | `false` / `true` | 已认证冷副本的热分表清理（默认关闭�?�只报告、且�? 7 天冷静期，见 D50�? |
| `MED_SESSION_RECLAIM_ENABLED` / `MED_SESSION_RECLAIM_DRY_RUN` | `false` / `true` | 孤儿冷副本回收（默认关闭且只报告�?**刻意没有冷静�?**：它不摧毁任何能力，�? D52�? |
| `MED_SESSION_RETENTION_IDLE_THRESHOLD` / `MED_SESSION_RETENTION_BATCH_SIZE` / `MED_SESSION_RETENTION_MAX_BATCHES` | `24h` / `100` / `10` | 陈旧阈�?�与单次运行的批量上�? |
| `MED_SESSION_RETENTION_CHECK_INTERVAL` / `MED_SESSION_RETENTION_INITIAL_DELAY` | `1h` / `5m` | 保留策略轮询间隔与启动宽限期 |
| `MED_AUDIT_LOG_RETENTION_ENABLED` / `MED_AUDIT_LOG_RETENTION_DRY_RUN` | `false` / `true` | 审计日志保留裁剪（默认关闭且只报告，�? D55�? |
| `MED_AUDIT_LOG_RETENTION_DAYS` | `365` | 保留窗口（天），**下限 90 �?**，低于下限上下文启动失败 |
| `MED_AUDIT_LOG_RETENTION_BATCH_SIZE` / `MED_AUDIT_LOG_RETENTION_MAX_BATCHES` | `500` / `5` | 单条删除语句的行数上限与单次运行的语句数上限 |
| `MED_AUDIT_LOG_RETENTION_CHECK_INTERVAL` / `MED_AUDIT_LOG_RETENTION_INITIAL_DELAY` | `24h` / `15m` | 裁剪轮询间隔与启动宽限期 |
| `MED_AUDIT_DEFAULT_PAGE_SIZE` / `MED_AUDIT_MAX_PAGE_SIZE` | `20` / `100` | 审计查阅端点分页口径：缺�? `size` 时的页大小与请求上限，超限是 400 而不是无界扫描（�? D56�? |
| `MED_PGVECTOR_URL` / `MED_PGVECTOR_USERNAME` / `MED_PGVECTOR_PASSWORD` | `jdbc:postgresql://localhost:5433/med_vector` / `med` / `med` | RAG 向量库连接（连接池由 `MedPgVectorJdbc` 自持�?**不是** DataSource Bean�? |
| `MED_PGVECTOR_TABLE` / `MED_PGVECTOR_SCHEMA` | `med_document_vector` / `public` | 向量表与 schema（必须是合法 SQL 标识符） |
| `MED_PGVECTOR_POOL_SIZE` / `MED_PGVECTOR_CONNECTION_TIMEOUT_MS` / `MED_PGVECTOR_INITIALIZE_SCHEMA` | `4` / `3000` / `true` | 连接池大小�?�连接超时与建表�?�? |
| `MED_RAG_TOP_K` / `MED_RAG_MAX_TOP_K` / `MED_RAG_SIMILARITY_THRESHOLD` | `4` / `50` / `0.0` | �?索参�? |
| `MED_RAG_INGEST_BATCH_SIZE` / `MED_RAG_INGEST_MAX_DOCUMENTS` | `25` / `500` | 入库上限 |
| `MED_ALERT_ENABLED` | `true` | 告警链路总开关（`false` 时不注册任何告警 Bean�? |
| `MED_ALERT_CHECK_INTERVAL` / `MED_ALERT_INITIAL_DELAY` | `60s` / `30s` | 存储探针轮询间隔与启动宽限期 |
| `MED_ALERT_COOLDOWN` | `10m` | 同一 `code:component` 指纹的抑制窗口（`0` 关闭去重�? |
| `MED_ALERT_MINIMUM_SEVERITY` | `INFO` | 告警级别下限（提�? `WARNING` 可静默恢复�?�知�? |
| `MED_ALERT_KEY_PREFIX` | `med:alert:` | 去重 Map �? Redis 命名空间 |

完整运维说明�? [部署手册](./docs/DEPLOYMENT.md)�?

---

## 快�?�开�?

### 方式�?：Docker Compose 全栈（推荐）

```bash
# �?条命令拉�? mysql + redis + pgvector + app（应用依赖各存储健康�?查�?�过后才启动�?
docker compose up -d

# 观察启动日志
docker compose logs -f app

# 验证
curl http://localhost:8080/actuator/health
open http://localhost:8080/swagger-ui.html
```

> Compose 默认关闭认证 / 限流（`MED_SECURITY_ENABLED=false` 等），开箱即跑；生产部署请见部署手册�?

### 方式二：本地 Maven �?�?

```bash
# 使用内置 Maven Wrapper，无�?预装 Maven；JDK 21+
./mvnw clean verify          # 编译 + 全量单测 + JaCoCo 覆盖�?

# 只起 Redis（缓�?/锁）�? pgvector（向量库），MySQL 用本地实�?
docker compose up -d redis pgvector

# 启动应用
./mvnw spring-boot:run
```

> 单测使用 H2 内存库与 Mockito 替身，无�?任何中间件即可全绿；
> Testcontainers 集成测试在无 Docker 守护时自动跳过�??

### 首次体验（可选）

```bash
# 1) 建会�?
curl -X POST http://localhost:8080/api/sessions \
  -H 'Content-Type: application/json' \
  -d '{"tenantId":"t-1001","deptId":"dept-cardio","patientId":"pat-7731","title":"高血压复�?"}'

# 2) 流式问诊（SSE�?
curl -N -X POST http://localhost:8080/api/chat/stream \
  -H 'Content-Type: application/json' \
  -d '{"tenant":"t-1001","dept":"dept-cardio","session":"sess-9f2c1a","patientId":"pat-7731","message":"服用 ACE 抑制剂期间能吃布洛芬吗？"}'
```

---

## 测试与覆盖率

| �? | 说明 |
|---|---|
| 单测 | JUnit 5 + Mockito，外部依赖全�? mock �? H2 替身，`mvn test` 离线全绿 |
| 构建类守护测�? | 解析 `pom.xml` / `Dockerfile` / `docker-compose.yml` / `.github/workflows/*.yml` 断言关键契约 |
| 跨组件契约测�? | 断言**组件之间**真的接上了，而不是只测单个组件：`ApplicationProfileContractTest`（按 profile 优先级绑定实际生效的配置值，D40）�?�`StreamingIdentityContractTest`（真�? API Key �? principal �? 控制�? �? 服务 �? 守卫整条链，D41）�?�`RagAdminAuthorizationContractTest`（同�?套链路在 `/api/rag/**` 上重跑一遍，D42）�?�`EmbeddingMetadataContractTest`（绑定生效的 `metadata-mode` 并用真实 Spring AI formatter 演示标签是否进向量，D45）�?�`ChatSessionMapperRetentionShardingTest`（真�? DDL 下验证归档语句自身携带陈旧谓词，D47）�?�`SessionArchiveMapperShardingTest`（真�? DDL 下验证冷归档的�?��?�查询�?�幂等拷贝与 BLOB 逐字节往返，D48）�?�`SessionPurgeMapperShardingTest`（真�? DDL 下验证�?��?�查询四条谓词缺�?不可、`markPurged` �? CAS 语义与�?�只删一个会话的�?个分片�?�不碰冷表�?�，D50）�??2026-09-25 的审查发现�??1389 个全绿测试漏�? 3 �? P0」的根因就是缺这�?�? |
| 集成测试 | `src/test/java/com/med/qa/integration`：Testcontainers 拉起真实 MySQL + Redis Stack 跑�?�存�?/锁链路（D30），拉起 PostgreSQL + pgvector 跑�?? RAG 标签�?索链路（D36）与�?索质量基线（D39�? |
| 集成测试跳过�?�? | �? Docker 时默认整类禁用（本地便利）；�?旦声�? Docker 必需则改�?**硬失�?**，见下表 |
| 覆盖�? | JaCoCo 绑定 `verify`，报告位�? `target/site/jacoco/index.html` |
| 覆盖率门�? | `jacoco-coverage-gate` 执行（`verify` 阶段，`haltOnFailure`）：指令 �? 90%、分�? �? 80%、行 �? 90%，阈值以 `jacoco.min.*` 属�?�声明；不达标直�? BUILD FAILURE，CI 无法合入 |

```bash
./mvnw clean verify          # 全量单测 + 覆盖率报�? + 门禁校验
./mvnw clean test            # 仅跑单测（不触发门禁�?
./mvnw test -Dtest='com.med.qa.integration.*IntegrationTest' -DfailIfNoTests=true   # 仅跑集成测试
```

### 集成测试「不许静默跳过�?�开关（D35�?

集成套件曾经可以**悄悄把自己跳�?**：Docker 探测返回 false �? `DockerAvailableCondition` 直接把整个测试类标为 skipped，构建依然全绿，真实中间件断�?�?次都没跑。D34 查出的两个�?�服务在任何环境都起不来」的缺陷正是这样躲过了每�?次构建�??

因此跳过行为被显式化：只�?**没人声明 Docker 必需**时才允许跳过�?

| �?�? | 形式 | 默认 | 说明 |
|---|---|---|---|
| `med.test.integration.required` | JVM 系统属�?�（优先级高�? | 未设�? | `-Dmed.test.integration.required=true` 声明 Docker 必需 |
| `MED_TEST_INTEGRATION_REQUIRED` | 环境变量 | 未设�? | CI 集成阶段用它置位 |

取�?? `true` / `1` / `yes` / `on`（大小写不敏感）为真。系统属性一旦出现就覆盖环境变量，所以本机可以用 `-Dmed.test.integration.required=false` 强制�?回�?�可跳过」�?�声明必�?�? Docker 不可用时，集成测试在 `@BeforeAll` 抛出 `IllegalStateException` 并直接点名这个开关，而不是报�? skipped�?

被门禁守护的构建契约同样有单测覆盖：`com.med.qa.ci.CoverageGateConfigTest` �? DOM 解析 `pom.xml`，断�?门禁执行存在、绑�? `verify`、三个计数器阈�?�均来自属�?�且落在 `[0,1]` 区间；`com.med.qa.ci.CiIntegrationStageConfigTest` 解析 `.github/workflows/ci.yml`，断�?集成阶段存在、导出必�?�?关�?�限�? `-Dtest` 选择集合并开�? `failIfNoSpecifiedTests` / `failIfNoTests`、镜像层缓存键随镜像坐标变化、且全程没有 `continue-on-error` 逃生口�??

### RAG �?索的真实中间件验证（D36�?

`MedRagRetrievalIntegrationTest` �? Testcontainers 起一个真�? PostgreSQL + pgvector，把 RAG 链路整条接上去：`VectorStoreConfig.buildVectorStore` 造出的官�? `PgVectorStore`、它建出来的向量表与 HNSW 索引、写�? PostgreSQL 的文档行、由官方 store 翻译�? JSONPath 过滤，以�? `MedDocumentService` / `MedRetrievalService` / `MedRagAdvisorFactory` 装配的官�? `QuestionAnswerAdvisor`。断�?覆盖：科�?/患�?�元数据过滤、租户隔离�?�跨科室隔离、科室级�?索只返回指南不返回病历�?�`QuestionAnswerAdvisor` 只把范围内的证据拼进提示词�?�以�? `deleteByScope` 的删除边界�??

唯一被替身顶掉的�? Embedding 网关（`DeterministicEmbeddingModel`）：真实 `EmbeddingModel` 是打外部模型 API �? HTTP 客户端，测试里既拿不到凭据也无法保证可复现�?�替身只做�?�文�? �? 向量」这�?件事，相似度计算、Top-K、排序与过滤求�?�全部仍然发生在 PostgreSQL 里�?��?�所以检索行为本身依然是被真实验证的�?

标识符带连字符（`dept-cardio`、`patient-rag-1`）是刻意的：它们曾经�? RediSearch �? TAG 语法里触发过静默丢文档的缺陷，现在用来证�? JSONPath 路径原样比较、不�?要转义�??

### �?索质量回归基线（D39�?

D37 让坏索引**可见**、D38 让它**可修**，但两�?�回答的都是「索引这�?层是否正常�?��?�真正交付给医生的是**�?索质�?**：同�?个问题，昨天能召回的病历今天还在不在、排序有没有变差、范围内该返回的是不是还在�?�这三件事出问题时，不会有任何探针变红�?��?�服务健康�?�接�? 200、索引存在且 TAG Schema �?致，只是召回的证据少了或排序塌了�?

D39 把这件事变成 CI 里会失败的断�?：一�?**冻结的金标问题集**（`src/test/resources/rag/retrieval-baseline.json`）配�?�?**冻结的语�?**（`MedRetrievalBaselineIntegrationTest` 内的 corpus），在真�? PostgreSQL + pgvector 上把整个集合跑一遍，任何�?条不达预期就让构建失败�??

每个用例可以断言三件事，分别对应�?类不会报错的回归�?

| 断言 | 字段 | 防的是哪�?类回�? |
|---|---|---|
| 召回 | `expectedDocumentIds` + `minRecall` | 过滤条件吃掉本该返回的文档（D36 �? `IN` 静默丢弃病历就是这一类） |
| 排序 | `expectedTopDocumentId` | 文档都在，但�?相关的那条不在第�?位�?��?�只看�?�有没有」的基线抓不�? |
| 隔离 | `forbiddenDocumentIds` | 不该出现的文档出现了（跨患�?? / 跨科�? / 跨租户泄漏） |

`expectedDocumentIds` 为空是合法的，那�?**反向用例**：只断言「什么都别返回�?��?�它必须同时声明 `minRecall: 0.0` 与非空的 `forbiddenDocumentIds`，否则它�?么也没断�?。这类用例专门抓「标签过滤失效�?��?��?�一旦过滤条件不再生效，该作用域会突然返回别的租户或科室的文档�??

组件分工（沿用�?�不自研底层组件」，全部只做测量）：

| �? | 职责 |
|---|---|
| `MedRetrievalBaselineCase` / `MedRetrievalBaseline` | 金标用例与集合；不可变�?�对象，构�?�即校验 |
| `MedRetrievalBaselineLoader` | �? JSON�?**拒绝未知字段**（Jackson 默认是忽略，那会让写错的键名静默�?化成「没有断�?」），错误信息带 JSON 路径�? `$.cases[3].minRecall` |
| `MedRetrievalBaselineEvaluator` | 把每个用例交给生产的 `MedRetrievalService` 执行，再把结果交给结果对象比对；不做任何相似度计�? |
| `MedRetrievalBaselineCaseResult` / `MedRetrievalBaselineReport` | 召回率�?�首个命中排名�?�MRR、泄漏列表与失败摘要 |

> 相似度�?�Top-K、排序与过滤求�?�仍然全部由官方 `PgVectorStore` �? PostgreSQL 内完成；评测器只比较**文档 ID**，不读文档内容�?�不看分数�?�不重排。检索本身出错（Embedding 不可用�?�数据库报错、返回越权文档）会直接向上抛，�?�不是记成�?�召回率 0」�?��?�故障与质量回归必须区分�?�?

用例里的问题文本**不会**出现在日志�?�报告或 `toString()` 里（�? `MedRetrievalQuery` 同一条规则）：金标集可能被指向真实问诊问题，而问题文本一旦落盘就是患者数据，报告只用用例名定位�??

三条防�?�基线�??化�?�的自检�? `MedRetrievalBaselineResourceTest` 里离线运行：�? 集合结构合法（有名字、有版本、用例名唯一、至�? 5 条）；② **每条用例都能失败**（期望或禁止非空，且每条至少禁止�?份文档）；③ **集合不是空转�?**—�?�用「什么都不返回�?�与「返回全部�?�两个替身各跑一遍，必须失败�?

`MedRetrievalBaselineIntegrationTest` 另外守住「金标集与语料不漂移」：用生产的 `MedRetrievalFilters.matches` 逐条校验期望文档确实落在该用例的作用域内、禁止文档确实落在作用域外�?�ID 写错或作用域写反会在这里直接失败，�?�不是伪装成�?次�?�检索质量暴跌�?��??

跑法：`.\mvnw.cmd "-Dtest=MedRetrievalBaselineIntegrationTest" test`（需�? Docker；CI �? `integration` job 已经会跑到它）�??

---

## CI/CD

| Workflow | 触发 | 动作 |
|---|---|---|
| `ci.yml` / `verify` job | push / PR �? `main` | Temurin JDK 21 + Maven 缓存 �? `./mvnw verify` �? 上传 JaCoCo �? Surefire 报告 |
| `ci.yml` / `integration` job | push / PR �? `main` | Temurin JDK 21 + 中间件镜像层缓存 �? `MED_TEST_INTEGRATION_REQUIRED=true` 下只�? `com.med.qa.integration.*IntegrationTest`（真�? MySQL 8.0 + Redis Stack + pgvector），失败即阻�? |
| `docker-publish.yml` | push tag `v*` / 手动 `workflow_dispatch` | 容器内多阶段构建 �? 登录 GHCR �? 推�?�镜�? `ghcr.io/xxinjie21/springai-med-qa` |

集成阶段有三道互相独立的锁，专门堵住「静默跳过�?�：�? 环境变量把�?�没�? Docker」变成硬失败；② `-Dtest` 限定 + `failIfNoSpecifiedTests` / `failIfNoTests`，测试类被改名或删掉时直接失败；�? runner �? `ubuntu-latest`，自�? Docker 守护进程。中间件镜像�? `docker save` / `docker load` 归档并走 `actions/cache` 复用镜像层，缓存键里写死�? `mysql-8.0.36` �? `redis-7-alpine`—�?�镜�? tag 变了而缓存键没变，守护测试会失败�?

---

## 部署

完整部署手册（镜像获取�?�环境变量全表�?�健康检查与告警、日志排障�?�备份回滚�?�安全加固）�?
**[`docs/DEPLOYMENT.md`](./docs/DEPLOYMENT.md)**�?

**告警**：`/actuator/prometheus` 为抓取端点，规则与路由在 [`deploy/`](./deploy) 下；
`docker compose --profile observability up -d` 可拉�? Prometheus + Alertmanager 观测栈（默认不启动）�?

> **profile 里的暴露列表是�?�覆盖�?��?�非「合并�?�（D40�?**：Spring Boot �? list 属�?�不做合并，�?
> `Dockerfile` �? `docker-compose.yml` 都激�? `prod`，所以生产环境的暴露列表实际�?
> `application-prod.yml` 决定。它�?旦漏�? `prometheus`，Prometheus 就抓不到 `med_qa_alert_total`�?
> `deploy/prometheus/` 下全部告警规则永不触发�?��?�服务照常返�? 200，故障完全静默�??
> 该契约由 `ApplicationProfileContractTest` 守住（按 profile 优先级合并配置后绑定实际生效值）�?

**向量�?**：RAG 使用 PostgreSQL + pgvector（`med.rag.pgvector.*`）�?�连接池�? `MedPgVectorJdbc`
自持�?**不是 DataSource Bean**，MySQL / ShardingSphere 链路不受影响；向量表�? HNSW 索引在第�?�?
�?索时由官�? `PgVectorStore` 懒建，缺�? PostgreSQL 不会拖垮上下文启动�??

**构建验证**：`scripts/verify-docker-build.sh` 执行�?次真�? `docker build` 并断�? OCI 标签、非 root 用户�?
分层布局与入口类，无 Docker 守护时自动跳过�??

---

## 迭代进度

�? [`ROADMAP.md`](./ROADMAP.md) 分阶段推进，每日�?个迭代�?�编�? �? 单测 �? commit �? 推�?��?�闭环：

| 阶段 | 迭代 | 状�?? |
|---|---|---|
| 阶段 0 工程基建 | D1–D5 | 已完�? |
| 阶段 1 会话记忆�? | D6–D12 | 已完�? |
| 阶段 2 RAG �?索层 | D13–D18 | 已完�? |
| 阶段 3 业务能力 | D19–D26 | 已完�? |
| 阶段 4 部署与收�? | D27–D31 | 已完�? |
| 阶段 5 运维加固 | D32–D33 | 已完�? |
| 阶段 6 生产启动与真实中间件验证 | D34–D36 | 已完成（D34 迁移链路、D35 CI 集成阶段、D36 RAG �?索验证） |
| 阶段 7 RAG 索引运维与检索可观测 | D37–D39 | 已完成（D37 索引健康与漂移检测�?�D38 受控索引重建、D39 �?索质量回归基线） |
| 阶段 8 安全边界与生产配置契�? | D40–D43 | 已完成（D40：prod profile 暴露契约 + `ApplicationProfileContractTest` 跨文件契约测试；D41：流式问诊身份取�? principal + `RequestIdentityGuard` + `StreamingIdentityContractTest`；D42：RAG 管理�? scope 取自 principal、删除只保留 scope 模式 + `RagAdminAuthorizationContractTest`；D43：告警投递成功后才写冷却指纹、探测失败成为显�? `CRITICAL` 信号 + `AlertDeliveryContractTest`�? |
| 阶段 9 会话轨迹持久化与�?索元数据隔离 | D44–D46 | 已完成（D44：MySQL 保存完整轨迹、窗口写路径改为幂等追加 + `RLock` 串行�? + `ChatMemoryWindowIntegrationTest` / `MedStorageAndLockIntegrationTest` 契约测试；D45：`metadata-mode` �? `EMBED` 改为 `NONE`、代码回落�?�同步收敛为 `NONE` + `EmbeddingMetadataContractTest` 用真�? formatter 演示隔离标签是否进向量；D46：窗口语义注释对�? + 部署前置条件（utf8mb4 / H2 Console�?+ 脱敏层注释校正，�? `MemoryWindowSemanticsTest` / `DeploymentPrerequisiteTest` / `PrivacyMaskingDocumentationTest`�? |
| 阶段 10 会话生命周期治理与保留策�? | D47–D48 | 已完成（D47：把 `archiveSession` 注释里承诺了 27 天的「保留策略作业�?�做成真的�?��?�陈�? `ACTIVE` 会话自动�? `ARCHIVED`，陈旧判据写在归档语句自�? `WHERE` 里�?�归档在会话锁内执行、集群互斥用 `RLock`、默认关闭且默认 dry-run；D48：给「归档�?�补上可验证的凭据�?��?�已归档会话的完整轨迹按 Protobuf 规范复制到非分片冷表 `med_message_archive`，并�? `med_session_archive` 写清单（条数 + SHA-256 摘要），清单只在源轨迹稳定且冷副本能复现摘要之后才写�?**只增不删**。配 `MedSessionRetentionServiceTest` / `ChatSessionMapperRetentionShardingTest` / `MedSessionRetentionConfigTest` / `MedSessionArchiveExportServiceTest` / `SessionArchiveMapperShardingTest` / `MedSessionArchiveConfigTest`�? |
| 阶段 11 归档轨迹的可读�?�与热数据收�? | D49–D50 | 已完成（D49：把「归�? = 消失」补回一�?**唯一**的读路径—�?�`MedTranscriptService` 先经生命周期服务完成 scope 与归属校验，再按 `TranscriptDigests` 重算摘要决定「热分表还是冷副本�?�作答，两份都对不上则拒绝返回；`SessionController` 新增 `GET /api/sessions/{sessionId}/transcript`，响应给�? `source` 与规范摘要�?�D50：补上冷热分层的另一半�?��?�`MedSessionPurgeService` �?**冷副本与热分表都复现清单摘要**之后才删除热行（冷副本先验，因为在那之前热行是唯�?副本），�?役标记写�? `med_session.purged_at`（V6），**只删 `med_message`、冷表一行不�?**，默认关�? + 只报�? + 7 天冷静期，集群互�? `med:lock:session:purge`。配 `MedSessionPurgeServiceTest` / `SessionPurgeMapperShardingTest` / `MedSessionPurgeConfigTest` / `MedSessionPurgePropertiesTest` / `SessionPurgeReportTest` / `MedSessionPurgeSchedulerTest`，并在真�? MySQL + Redis 上验证�?�真删热行后 D49 读路径读回冷副本」） |
| 阶段 12 误归档的搬回与冷热链路的�?致�?? | D51–D52 | 已完成（D51：把「误归档的会话可以搬回来」从六处注释变成代码—�?�`MedSessionRestoreService` 在会话锁内�?�经生命周期服务完成授权后搬回一�? `ARCHIVED` 会话，前提是 `purged_at IS NULL` 且热轨迹复现导出清单的摘要，**先撤�?认证再翻状�??**（顺序不可交换，反序会让该会话永远无法再被认证）；搬�?**刻意不重建热�?**，所�? D50 的冷静期第一次有了确切含义�?��?�它就是搬回窗口。同时给 `MedSessionPurgeService` �? `MedSessionArchiveExportService` 补上会话锁与锁内状�?�重读，因为搬回是第�?个能离开 `ARCHIVED` 的写者�?��?�摘要比较看不见它�?�配 `MedSessionRestoreServiceTest` / `SessionControllerTest` / 两个作业的新用例，并在真�? MySQL + Redis 上跑通�?�归�? �? 导出 �? 搬回 �? 再归�? �? 重新导出 �? 可清理�?�的收敛闭环。D52：把 D51 自己制�?�出来的尾巴收掉—�?�搬回撤�?了导出清单，却把 `med_message_archive` 里的字节留在原地，于是冷表里多出�?�?**没有清单的孤儿快�?**（读路径不读它�?�清理不碰它，既不是证据也不是状态）。`MedSessionReclaimService` 三道判定按序：会话必须已不冷（`ARCHIVED` 的未认证冷副本是导出的在制品）�?�必须没有活清单（锁内复查，否则会删掉刚被认证的行）�?**活轨迹必须包含冷副本的每�?条消�?**（替代摘要比对，因为孤儿没有认证可比；也是�?�不借用 D50 的不变量」的那条守卫）�??**刻意没有�?役标�?**（�?��?�谓词本身就能观察到删除�?**也没有冷静期**（不摧毁任何能力，窗口只会推迟空间释放）。配 `MedSessionReclaimServiceTest` / `SessionReclaimMapperShardingTest` / `MedSessionReclaimConfigTest` / `MedSessionReclaimPropertiesTest` / `SessionReclaimReportTest` / `MedSessionReclaimSchedulerTest`，并在真�? MySQL + Redis 上验证�?�导�? + 搬回制�?�孤�? �? 回收�? �? 活轨迹一行不少�?�） |

---

## License

[MIT](./LICENSE)
