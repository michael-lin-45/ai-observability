# 65 · openJiuwen 工行/金融定制分支与可施工埋点落点取证

| 项 | 值 |
|---|---|
| 文档编号 | `65`（承接 `62`/`63`/`64`，见 `00` §5 编号规则） |
| 编制日期 | 2026-09-26 |
| 触发 | 主人第 18 问：「`agent-runtime-java` 也一起下载了分析下？避免有重要信息遗漏了」 |
| 取证范围 | ① `agent-runtime-java` 全仓（第五仓，L-e）② 其 **`icbc_shanghai` 工行上海定制分支** ③ `agent-core-java` 的 **`finance` 金融分支** ④ 两仓「敏感信息移除」系列分支（共 5 条） |
| 与 `64` 的关系 | **两份文档并行产出、主题互补**：`64` 解决「L-e 的**基础定位**」与「L-g `agent-studio` **低码通道翻案**」；本文解决「L-e 的**分支级定制**（工行/金融）」+「**可施工埋点落点**（Rail / 北向 SSE）」+「**配置卫生与凭据治理**」。**同一条事实若两边都写，L-e"不产遥测"以 `64 §2` 为准，本文只补其工程约束（§2.3 P-1~P-3）** |
| 与 `63` 的关系 | `63` 是「Java 侧两仓（`agent-core-java` + `agent-solution`）」。凡与 `63` 冲突，**本文 §5 的 `finance` 分支事实优先于 `63 §2.1`** |
| 版本基线 | `agent-runtime-java@develop/41e8543b`（2026-09-23）、`agent-runtime-java@icbc_shanghai/4261937d`（2026-05-22）、`agent-core-java@finance/664cd327`（2026-06-27） |
| 一句话结论 | **L-e 本身不产遥测（真命中 0）；但它的工行定制分支是一份可直接对标的"银行手机银行 Agent Java 实现"，其 `AgentRail` 提供 10 个官方埋点钩子、其北向 SSE 已天然携带 `success`/`error`/`execution_time`——这两条才是接我方平台最省力的落点；同时该分支存在明文凭据与内网 IP 入库的 P0 配置卫生问题** |

---

## 0. 证据边界

### 0.1 本文的定位

`62` 覆盖 Python 侧三仓（L-a/L-b/L-c），`63` 覆盖 Java 侧两仓（L-d/L-f），`64` 收口 L-e 的基础定位与 L-g 低码通道。**本文是分支维度的补充**，首次触及此前完全空白的**业务定制分支**。

**为什么分支级定制必须单独取证**：`63`/`64` 只看了各仓的 `develop`/`main`。本轮发现 openJiuwen 组织内存在两条**业务定制线**：

- `agent-runtime-java@icbc_shanghai`（**工行上海**，2026-05-22）——含完整手机银行 Agent Java 实现；
- `agent-core-java@finance`（**金融**，2026-06-27）——被上条以 git submodule + `branch = finance` 锁定。

这两条线与主人「**实现银行前端业务的 AI 可观测**」的目标直接同构，`63`/`64` 的仓库级结论**不覆盖**它们。

> **并行产出说明**：`64` 与本文在同一时段由两条工作线独立产出，`64` 先落地（12:46）并已占用编号。本文顺延为 `65`。**两份文档无内容依赖，可独立阅读**；建议读者按「`64` → 本文 §4/§6」的顺序使用：先用 `64` 建立 L-e/L-g 的整体认知，再用本文拿到**工行版的具体可施工落点**。

### 0.2 本轮取证明细

| # | 取证对象 | 手段 | 结果 |
|---|---|---|---|
| B-7 | `agent-runtime-java` 仓库全景 | `git for-each-ref`（14 条远端分支）+ `ls-tree -r`（677 文件） | ✅ 完成 |
| B-8 | L-e 是否产遥测 | `git grep` 19 个关键字 × Java 源码（499 个 `.java`） | ✅ **真命中 0**（详见 §2.2） |
| B-9 | 敏感信息系列分支 | 5 条分支与 `main` 的 `diff --stat` / `--name-only` / 逐级递进 diff | ✅ 完成（详见 §3） |
| B-10 | `icbc_shanghai` 工行定制版 | `git worktree add` 检出 + 68 个 `.java` 全清单 + 关键实现全文读取 | ✅ 完成（详见 §4） |
| B-11 | `agent-core-java@finance` | `git fetch origin finance:refs/remotes/origin/finance` + 文件级差集 | ✅ 完成（详见 §5） |
| B-12 | 子模块锁定点 | `git ls-tree HEAD vendor/`（在 icbc worktree 内） | ✅ `aa630253`（详见 §4.1） |

**取证脚本**（可复跑，本仓）：`tmp/debug/inv_arj.py`、`tmp/debug/inv_core_finance.py`、`tmp/debug/inv_extra.py`；输出 `*.out` 同目录。

> **⚠️ 脚本陷阱（已踩，记入教训）**：三个脚本各自把「默认 `cwd`」指向不同仓库，而部分小节未显式传 `cwd` ⇒ 段落跑到了**错误的仓**上。本轮 `inv_arj.py` 的 §I/§J 与 `inv_extra.py` 的 §I 因此产出**假结论**（"`origin/finance` 不存在"），已用显式 `cwd` 重跑修正。**判据：凡断言"某 ref 不存在/某文件不存在"，必须先回读该命令的 `cwd` 指向。** 这条已回写进 skill。

### 0.3 与既有文档的边界

- **不复述** `62`/`63` 已确认的六仓分层、属性键清单、映射错配。
- 本文新报编号**接 `63` 的 E-6 继续**（E-7 起），新发现的契约/逃逸类问题接 **C-9 继续**（C-10 起），事实修正类接 **F-8 继续**（F-9 起）。

---

## 1. 结论速览

### 1.1 六仓分层（`63 §1.1` 的修订版）

| 层 | 仓 | 语言 | 基线 | 规模 | **是否产遥测** |
|---|---|---|---|---|---|
| L-a | `agent-core` | Python | `dev-stable`/`c7e844b5` | 11,396 行 / 32 文件 | **仅 traces** |
| L-b | `agent-runtime` | Python | `develop`/`c115498` | `foundation/` 含 `audit/`+`audit_v2/` | 审计走 **OTel LogRecord** |
| L-c | `jiuwenswarm` | Python | `dev-stable`/`f38d72ba` | `telemetry/` 7,673 行 | metrics(21 条)+logs |
| L-d | `agent-core-java` | Java | `develop`/`2347d38` | 可观测 10,645 行 | **仅 traces**（`extensions/tracerotel`） |
| **L-e** | **`agent-runtime-java`** | **Java** | **`develop`/`41e8543b`** | **`service/` 592 文件 / 79,398 行** | **❌ 全仓 OTel 真命中 0** |
| L-f | `agent-solution` | Java+Python | `main`/`940ed7f` | 可观测治理 ≈42,000 行 | 中间件层**仅 traces** |

**新增两条定制线**（本轮首次发现，`63` 未覆盖）：

| 定制线 | 仓/分支 | SHA | 日期 | 内容 |
|---|---|---|---|---|
| 工行上海 | `agent-runtime-java@icbc_shanghai` | `4261937d` | 2026-05-22 | **68 个 Java 文件的手机银行 Agent（EDPAgent）运行包** |
| 金融 | `agent-core-java@finance` | `664cd327` | 2026-06-27 | 金融定制内核（被上条以 submodule 锁定，但锁定点是更早的 `aa630253`） |

### 1.2 L-e 的边界（一句话）

> **`agent-runtime-java` = 北向入口（HTTP/A2A）+ 会话编排（`ServeOrchestrator`→`AgentHandler`→Agent-Core Runner）+ 安全加固（TLS/鉴权/出站凭据）。它不采集、不生产、不导出任何遥测。**

官方自陈与代码证据**互相印证**：`documents/zh/2.开发指南/逻辑架构.md:127` 的外部服务表中 **`Observability / OTEL` 状态 = `⏳`（规划中）**；代码侧 `\botel\b` 词边界真命中 **0**。

### 1.3 八条新报（接 `63` 编号）

| # | 类别 | 结论 | 影响 |
|---|---|---|---|
| **E-7** | ★★★ 能力 | **`agent-runtime-java` 不产任何遥测**；唯一 OTel 触点是 `A2APropagationHeaderRegistry`（**出站传播头 SPI**，非 span 生产） | 我方若指望"接上 L-e 就有数据"⇒ **全空**。L-e 只能作为**入口审计/会话关联**数据源 |
| **E-8** | ★★★ 落点 | **`AgentRail` 是官方一等埋点扩展点**（`agent-core-java` 的 `core/singleagent/rail/AgentRail.java`），暴露 **10 个生命周期钩子** | **无需改 openJiuwen 任何代码**即可获得 Java 侧完整埋点面（详见 §6.2） |
| **E-9** | ★★★ 落点 | 工行版的**北向 SSE 已天然携带 `success`/`error`/`execution_time` 与 `custom_rsp_data`**（`NorthboundSseMapper.buildNorthboundSseLine`） | **不侵入内核即可派生指标**（成功率/时延/错误分类）⇒ 最省力的"侧车"接法 |
| **E-10** | ★★ 架构 | 工行版**工具函数是空占位符**（`QueryBalance`/`Transfer` 均 `return new HashMap<>()`），注释逐字写明「**外部接口调用和返回值判断已在 Rail 中处理**」 | **只在 Tool 层埋点会漏掉真实交易**；交易审计必须落在 **Rail** |
| **E-11** | ★★ 治理 | openJiuwen 自身**反复 5 次**清理 `application-jiuwen.yml` 的**硬编码 IP + api key**（2026-08-12 五条分支）；工行版 `deploy.properties.example` **同病**：`LLM_API_BASE=http://113.xxx.xxx.xxx:8080/v1` | ⇒ 我方 **G-SEC/G-SCAN 门**须新增"示例配置硬编码凭据/内网 IP"扫描项（详见 §3.5） |
| **F-9** | ★ 事实修正 | **`agent-core-java@finance` 完全没有 OTel 接入层**：无 `extensions/tracerotel`（11 个主文件）、无 `agentteams/observability`（9 个主文件）、无 `TracerHandlerRegistry`/`TraceExtAgentHandler`/`TraceExtWorkflowHandler` | `63 §2.1` 对 `agent-core-java` 可观测能力的描述**只在 `develop` 成立**；**工行交付基线拿不到**（详见 §5） |
| **F-10** | ★ 事实修正 | `finance` 的 `Tracer.init()` **硬编码**注册 2 个 handler（`TracerHandlerName` 枚举仅 `TRACE_AGENT`/`TRACER_WORKFLOW` 两个值、**无注册表**）；`SpanManager` 是**纯内存收集器、无 exporter** | 在 `finance` 上接导出层**必须动内核**；`develop` 才把"硬编码"改为"注册表"（`TracerHandlerRegistry` + `TraceExt*`） |
| **F-11** | ★ 事实修正 | `agent-runtime-java` 中 `otel` 的 6 处 grep 命中**全部是误匹配**：`remoteLabel`（4 处，`DecoratingRemoteClient`）+ `hotel`（差旅报销示例 4 处）；词边界 `\botel\b` = **0** | **判"某框架有没有 OTel"必须做词边界复核**，`-F otel` 会假阳性 |

### 1.4 对「银行前端业务 AI 可观测」的直接结论

主人的目标从"评估迁移可行性"升级为"**落地银行前端业务的 AI 可观测**"。本轮证据给出的答案是**乐观的**，但**路径与 `63` 设想的不同**：

| 设想路径 | 本轮判定 | 原因 |
|---|---|---|
| 接 L-e 的 OTLP 出口 | ❌ **不存在** | L-e 零遥测（E-7） |
| 接 L-d 的 `extensions/tracerotel` | ⚠️ **只对 `develop` 成立** | 工行交付基线是 `finance`，**缺这一层**（F-9） |
| 自建 `ObservabilityRail` 注册进内核 | ✅ **最优，且零侵入** | `AgentRail` 是官方扩展点（E-8）；官方自己就这么做（`develop` 的 `OtelRail.java` 463 行 / `ObservabilityRail.java` 1262 行**都是 Rail**） |
| 旁路监听北向 SSE | ✅ **最省力，可先落地** | 北向已带 `success`/`error`/`execution_time`（E-9） |

**推荐施工序**（详见 §6.1）：**先侧车（E-9）拿即时可见度 → 再 Rail（E-8）补齐工具/模型/迭代粒度 → 最后才谈 `finance` 内核升级**。

---

## 2. `agent-runtime-java`（L-e）取证

### 2.1 仓库全景

- **14 条远端分支**，本轮全量克隆后可查（见 §2.6）。
- **顶层只有两个目录**：`documents/`（77 文件 / 5,578 行，**75 篇中文 MD**）与 `service/`（**592 文件 / 79,398 行**，其中 Java 499）。
- `service/` 为 Maven 多模块：`agent-service-app` / `agent-service-spec` / `agent-service-adapters/*` / `agent-service-demo/*`。

### 2.2 ★★★ OTel 零命中的代码级证明

**这是本轮最硬的一条证据**。在 `origin/develop` 的全部 **499 个 `.java`** 上逐关键字取证：

| 关键字 | 命中文件数 | 说明 |
|---|---|---|
| `opentelemetry` | **1** | 仅 `A2APropagationHeaderRegistry.java`（§2.3） |
| `OpenTelemetry` | **1** | 同上 |
| `SpanExporter` | **0** | — |
| `TracerProvider` | **0** | — |
| `SdkTracerProvider` | **0** | — |
| `MeterProvider` | **0** | — |
| `getMeter` | **0** | — |
| `OtelSpan` | **0** | — |
| `MeterRegistry` | **0** | — |
| `micrometer` | **0** | — |
| `gen_ai` / `gen-ai` | **0** | 无 GenAI 语义约定 |
| `spanId` / `span_id` | **0** | — |
| `trace_id` | **0** | — |
| `traceparent` | **3** | 1 主（`A2APropagationHeaderRegistry`）+ 2 测试 |
| `traceId` | **3** | **全部在测试**（`A2ARemoteAgentClientMetadataTest` 等） |
| `otel`（`-F` 子串） | 6 | **⚠️ 全为误匹配**：`remoteLabel`（4）+ `hotel`（4，去重后 6 文件） |
| `otel`（**词边界 `\botel\b`**） | **0** | **真命中为 0** |

⇒ **结论（F-11）**：`agent-runtime-java` 在 Java 源码层面**不存在任何 OTel SDK 使用**。它与 OTel 的唯一关系是**"在出站 A2A 请求上挂传播头"**。

**方法论价值**：`-F otel` 在英文代码库里**必然假阳性**（`hotel`/`remoteLabel`/`total`… 不含，但 `hotel` 必含）。判"某框架有没有 OTel"必须做词边界复核 —— 已回写 skill「铁律」。

### 2.3 唯一 OTel 触点：`A2APropagationHeaderRegistry`

路径：`service/agent-service-app/src/main/java/com/openjiuwen/service/app/controller/a2a/client/A2APropagationHeaderRegistry.java`（`@since 0.1.2`）。

**它的 javadoc 是本轮信息密度最高的一段原文**（逐字摘录要点）：

> `Consumers (for example an observability feature) register a provider that computes propagation headers per request`
> `The registry is deliberately provider-shaped rather than a static key/value table: values such as W3C traceparent are dynamic per request`
> `When no provider is registered ... no header is injected, so behavior is identical to the plain client (opt-in only)`
> `Only one provider is active per JVM; registering again overwrites the previous one`
> `Header computation must be thread-safe; uncaptured caller-thread state such as MDC, OpenTelemetry context or Spring request context is unavailable on the I/O worker`
> `Exceptions propagate (fail-closed): a RuntimeException from the provider fails the request before any HTTP I/O. Pure-observability providers should handle their own errors and return an empty map instead of throwing`
> `Providers should restrict themselves to propagation-style headers (for example traceparent, tracestate, baggage, tenant-id, request-id) and must not override protocol or credential headers such as Content-Type, A2A-Version, Host, Content-Length, Cookie or Authorization`

**由此得出三条工程约束（可直接写进我方施工单）**：

| # | 约束 | 后果 |
|---|---|---|
| P-1 | **必须实现 `capture()`** | 否则在 I/O worker 线程上**拿不到 `OpenTelemetry` 上下文/MDC**（javadoc 明说不可用）⇒ span 断链 |
| P-2 | **provider 必须自己吞异常、返回空 map** | 它是 **fail-closed**：抛 `RuntimeException` 会**在 HTTP I/O 之前直接让请求失败** ⇒ 纯观测代码能把业务打挂 |
| P-3 | **只允许挂传播类头** | `Content-Type`/`Host`/`Cookie`/`Authorization` 等**禁止覆写**；同名头行为由底层 HTTP 客户端决定（JDK client = 后写覆盖） |

**并且**：`registerProvider` 是 JVM 级单例（`AtomicReference` + `ThreadLocal` 捕获），**同一 JVM 只有一个 provider**。⇒ 我方若与 `agent-solution` 的中间件**同进程**，会产生**provider 覆盖竞争**。

### 2.4 安全与鉴权面（L-e 的真正强项）

L-e 在 `documents/zh/2.开发指南/开发与扩展/安全加固.md` 中给出 **L0/L1 双层**设计，且**全部默认关闭**：

| 层 | 机制 | 关键点 |
|---|---|---|
| L0 传输 | TLS/mTLS（`openjiuwen.service.security.tls.*`） | `client-auth: none\|want\|need` |
| L1 鉴权 | `FineGrainedAuthorizer` SPI + `@AuthorizedResource` 注解 + `ResourceAuthorizationAspect` 切面 | 拒绝返 **403**；`FineGrainedAuthorizerBootstrapValidator` 启动期校验 |
| 出站 | `ExternalAuthenticator` SPI + `TlsMaterial` + `SslContextFactory` | 出站 TLS/鉴权可独立配置 |
| 租户 | **Header `X-User-ID` / `X-Space-ID` / `X-Tenant-ID`**；**Header 非空时覆盖 body** | ★ 会话隔离的权威来源 |
| 凭据 | `CredentialSceneType` 场景常量 **0~14**（`CredentialDecryptor`） | 凭据不出现在明文配置 |

**对我方的直接价值**：L-e 的 **Header 三键（`X-User-ID`/`X-Space-ID`/`X-Tenant-ID`）是"第四套会话/租户命名"**，且**优先级规则明确（Header 覆盖 body）**。这直接补进我方 §6.3 的键归一表。

### 2.5 中间件与外部服务面

`MiddlewareProperties`（369 行，`@ConfigurationProperties(prefix = "openjiuwen.service.middleware")`）暴露的配置面：

| 子配置 | 关键字段 | 可观测含义 |
|---|---|---|
| `checkpointer` | `type`（默认 `in_memory`）、`redisRef`、`ttlSeconds` | 断点续跑状态 |
| `sessionStore` / `objectStorage` / `vectorStore` | `type`（默认 `none`） | **能力占位符（CapabilityPlaceholder）** |
| `redis.*` | `type`（`standalone`）、`host`/`port`/`nodes`/`database`/`timeoutMs`/`encryptedPassword` | 存储拓扑 |
| `memory` | `provider=mem0`、`endpoint`、`encryptedApiKey`、`scopeOrg`/`scopeUser`、`retry`、`circuitBreaker`、**`audit`** | 外部记忆服务 |

**`ExternalAuditPolicy`（唯一审计文件，45 行）**：字段 `shouldAuditExternalCalls`，**默认 `true`**（`DEFAULT_AUDIT_ENABLED = true`）。即：**外部服务调用的审计开关默认打开，但 L-e 只提供布尔开关，不提供审计记录的落点与结构**。

⇒ **与我方 GOV 族的关系**：L-e 的"审计"= **一个布尔开关**；`L-b` 的"审计"= **完整字段字典 + RSPCD 码表 + OTel LogRecord 链路**。**同名不同物**（呼应 skill 铁律第 7 条「双方都说治理/审计时先问管的是谁」）。

### 2.6 分支全景（14 条）

| 分支 | SHA | 日期 | 说明 |
|---|---|---|---|
| `develop`（HEAD） | `41e8543b` | 2026-09-23 | 主线 |
| `0.1.0` / `0.1.1` / `0.1.2` | `3670a444` / `1b6970bb` / `d722b6e4` | 07-10 / 08-04 / 09-23 | 发版线 |
| `main` | `1d95269e` | 2026-09-01 | — |
| **`icbc_shanghai`** | **`4261937d`** | **2026-05-22** | ★ 工行上海定制（§4） |
| `fix/core-0.1.16-release-await-20260920` | `03468b5b` | 2026-09-20 | 核心版本等待 |
| `for-core-dev` | `544b1275` | 2026-09-21 | — |
| `fix/remove-sensitive-info` | `247bd442` | 2026-08-12 | ★ 敏感信息（§3） |
| `fix/remove-sensitive-info-v2` | `30b9494a` | 2026-08-12 | ★ 合并了 `develop`（pr-152） |
| `fix/remove-sensitive-info-v3` | `d80fa481` | 2026-08-12 | ★ 与 v2 **无差异** |
| `fix/remove-jiuwen-sensitive-info` | `58a4e26d` | 2026-08-12 | ★ jiuwen 侧 |
| `fix/remove-jiuwen-sensitive-info-v2` | `863c8d53` | 2026-08-12 | ★ 与 v1 差 **1 行删除** |

> **观察**：**5 条分支、同一句话的提交信息、同一天（2026-08-12）、迭代到 v3** —— 这不是"一次顺手清理"，而是**被门禁/评审反复打回**。详见 §3.3。

---

## 3. 「敏感信息移除」系列分支取证（★ 反面教材 → 我方门禁输入）

### 3.1 五条分支的收敛状态

`fix/remove-sensitive-info` 系列与 `fix/remove-jiuwen-sensitive-info` 系列是**两条并行的整改尝试**（同日、同标题），最终**只有 `jiuwen` 那条与 `main` 收敛**：

| 目标文件 | `origin/main` | `fix/remove-sensitive-info-v3` | `fix/remove-jiuwen-sensitive-info-v2` |
|---|---|---|---|
| `service/agent-service-demo/example/memory/application-jiuwen.yml` | ✅ 已干净 | ❌ **仍含** `user-id: ${JIUWEN_USER_ID:demo-user}` | ✅ 已干净 |

三者在该文件上的**共同内容**（说明 `endpoint`/`api-key` 已提前 env 化）：

```yaml
openjiuwen:
  service:
    middleware:
      memory:
        provider: jiuwen
        endpoint: ${JIUWEN_ENDPOINT:http://localhost:8516}
        encrypted-api-key: ${JIUWEN_API_KEY:}          # ← 已 env 化，无默认值
        rerank: false
```

**实际差异（逐字）**：`fix/remove-jiuwen-sensitive-info → v2` 的 diff = **仅 1 行删除**：

```diff
-        user-id: ${JIUWEN_USER_ID:demo-user}
```

### 3.2 三条可核实的结论

| # | 结论 | 证据 |
|---|---|---|
| 1 | 被清理的对象是**"默认用户标识 + 硬编码 IP + api key"**三类 | 提交信息自陈 `remove hardcoded IP and api key` + 实际 diff 的 `user-id` 默认值 |
| 2 | 整改**经历过至少 3 轮**（v1→v2→v3），且出现**两条并行分支反复**（`remove-sensitive-info` vs `remove-jiuwen-sensitive-info`） | 5 条分支同一提交标题、同一天 |
| 3 | `fix/remove-sensitive-info-v2 → v3` **无差异**、`fix/remove-sensitive-info-v2` 是 `Merge ... into pr-152` | **v3 是一次"为了推 PR 而重建"的空分支** ⇒ 典型的"门禁反复拒绝后重推"痕迹 |

### 3.3 ★★ 但真正的严重问题不在这个仓 —— 在工行定制分支

本轮同时扫描了三仓的**配置类文件**（`.yml/.yaml/.properties/.json/.xml/.example/.conf/.env`）与**凭据形默认值**。结果：

#### （a）真实凭据已入库（**P0**）

`icbc_shanghai` 分支的**运行时配置**（非 `.example`）：`a2a_service/src/main/resources/application.properties`

```properties
dpa.llm-provider=OpenAI
dpa.llm-api-base=https://api.deepseek.com
dpa.llm-api-key=sk-6e17……e567          # ← 明文真实 API Key（本文已按 I-5 掩码）
dpa.llm-model-name=deepseek-chat
dpa.llm-verify-ssl=false               # ← 关闭证书校验
dpa.dpa-max-iterations=10
logging.level.com.openjiuwen=DEBUG     # ← 生产级调试日志
```

> **⚠️ 处置建议（须由主人决策，非本文可代劳）**：该 Key 已存在于 openJiuwen 公开仓库的 `icbc_shanghai` 分支上，**应视为已泄漏** ⇒ 需走**凭据轮换 + 上报**流程。本文只做掩码记录，**不复制明文**。

#### （b）真实内网 IP + 内部资源标识（**P1**）

`versatile_adapter/src/main/resources/application.properties`

```properties
versatile-adapter.versatile-url-template=http://100.100.xxx.xxx:31113/v1/mock_project_id/agents/fb723468-c8ca-424b-a95f-a3e74b37e090/conversations/{conversation_id}
```

⇒ **真实内网地址 `100.100.xxx.xxx:31113` + 真实内部 agent UUID**（`fb723468-…-e090`）。这正是 `63` **C-9**（`openjiuwen.subagent.sub_agent_url` 内网拓扑逃逸）在同一组织内的**第二个实例**——且这次是在**配置**里，不是遥测属性里。

#### （c）部署模板同样是硬编码（**P1**）

`config/deploy.properties.example:42`

```properties
LLM_API_BASE=http://113.xxx.xxx.xxx:8080/v1     # ← 未 env 化的真实 IP
LLM_MODEL_NAME=Qwen3.6-Plus
REDIS_HOST=REDIS_HOST_OR_IP                     # ← 这一个做对了（占位符）
```

⇒ **同一文件里既有正确做法（`REDIS_HOST_OR_IP` 占位）也有错误做法（`LLM_API_BASE` 直填 IP）** ⇒ 说明**不是"没规范"，而是"无强制门禁"**。

### 3.4 三仓横向对比

| 仓 | 配置类文件数 | 非回环 IPv4 | 硬编码凭据默认值 |
|---|---|---|---|
| `agent-runtime-java` | 55 | `10.10.x.x/12`（**在注释里**，`application-a2a-redis.example.yml:32-33`） | `your-api-key`/`placeholder`（**假值**，合规） |
| `agent-core-java` | 27 | **0** | **0** |
| `icbc_shanghai`（工行） | 6 | **`113.xxx.xxx.xxx` + `100.100.xxx.xxx`**（真实） | **真实 `sk-` Key**（P0） |

**规律**：**越靠近"业务交付"的分支，配置卫生越差**。`agent-core-java` 干净是其作为"内核库"的属性；一旦进到"交付运行包"，`localhost`→真实 IP、`${ENV:}`→明文 Key 的退化就发生了。

### 3.5 ★ 对我方门禁的直接输入（可施工）

建议向 **G-SEC / G-SCAN** 门新增 **4 条扫描项**（样本全部来自本轮真实发现，非假想）：

| # | 扫描项 | 判定 | 真实样本 |
|---|---|---|---|
| S-1 | **非 `.example` 的运行时配置文件里出现明文凭据** | 硬失败 | `a2a_service/src/main/resources/application.properties` 的 `dpa.llm-api-key=sk-…` |
| S-2 | **配置/模板中出现非回环 IPv4** | 硬失败（白名单注释除外） | `LLM_API_BASE=http://113.xxx.xxx.xxx:8080/v1`；`versatile-url-template=http://100.100.xxx.xxx:31113/…` |
| S-3 | **配置中出现内部资源 UUID / project_id / agent_id 的真实值** | 硬失败 | `agents/fb723468-…-e090`；`mock_project_id` |
| S-4 | **占位符宽严不一致**：同一文件内既有 `${ENV:}` 又有裸值 | 警告 + 人工复核 | `deploy.properties.example` 同时含 `REDIS_HOST_OR_IP` 与 `113.xxx.xxx.xxx` |

> **S-4 的价值**：它捕捉的**不是"有没有规范"，而是"规范被执行得是否一致"**。本轮 `deploy.properties.example` 就是最典型的"半合规"样本——**只看单行会全部通过，看整文件才能发现**。
>
> **方法论沉淀（已回写 skill）**：**判"对方有没有配置卫生"不能抽单行看，必须做"同文件内合规/违规并存"检测**；这比"有没有违规"信噪比更高。

### 3.6 与 `63` C-8/C-9 的关系

| 既有编号 | 内容 | 本轮补充 |
|---|---|---|
| `63` C-8 | 正文逃逸键扩 10 项 | — |
| `63` C-9 | `openjiuwen.subagent.sub_agent_url` 内网拓扑丢给遥测 | **本轮发现同组织内第二实例：内网拓扑在"配置"里逃逸更早、更普遍** ⇒ C-9 应从"遥测属性问题"上修为"**组织级配置卫生问题**" |

---

## 4. `icbc_shanghai` 工行定制分支取证（★ 与"银行前端业务"最直接相关）

### 4.1 分支定位与工程结构

| 项 | 值 |
|---|---|
| 仓/分支 | `agent-runtime-java@icbc_shanghai` |
| SHA / 日期 | `4261937d` / **2026-05-22**（提交标题：`!17 merge icbc_shanghai into icbc_shanghai`） |
| README 自陈 | 「**Java 版 EDPAgent 运行包，包含两个进程：`a2a_service`（北向 A2A / SSE 入口，负责会话编排）、`versatile_adapter`（代理真实 Versatile 工作流服务）**」 |
| 顶层 | `.gitignore`/`.gitmodules`/`LICENSE`/`README.md`/`a2a_service`/`config`/`docs`/`pom.xml`/`scripts`/`vendor`/`versatile_adapter` |
| Maven 模块 | `vendor/agent-core-java`（**submodule**） + `a2a_service` + `versatile_adapter` |
| **gitlink** | `vendor/agent-core-java` → **`aa630253`**（`add exception error msg`，2026-05-21） |
| `.gitmodules` | `url = https://gitcode.com/openJiuwen/agent-core-java.git`、**`branch = finance`** |
| Java 文件 | **68 个**（`a2a_service` 60 + `versatile_adapter` 8） |
| 部署资产 | `config/deploy.properties.example`、`docs/deployment.md`（130 行）、`scripts/{deploy.sh,invoke.sh}` |
| OTel | **零命中**（见 §4.7） |

**★ 关键结构事实**：`a2a_service` 把 `agent-core-java` **作为 Maven 模块直接构建**（而不是当外部 jar 依赖）。⇒ 我方若要在此基线上补埋点，**改动会落在源码级**，而不是"加一个 starter 依赖"。

**★ 锁定点 vs 分支 tip 的差异（易踩）**：`.gitmodules` 写的是 `branch = finance`（tips = `664cd327`），但**实际锁定的是 `aa630253`** —— 即 `finance` 的**倒数第二个提交**。⇒ **只看 `.gitmodules` 会得出错误的基线**，必须 `git ls-tree HEAD vendor/` 读 gitlink。**（已回写 skill）**

### 4.2 与我方 `mobile-ai-bank-demo` 的业务同构性

工行版 `EDPAgent` 与主人正在做的手机银行 Agent 是**同一业务域**，且**工具命名与本仓 demo 的能力集高度重合**：

| 我方 demo 能力（`/api/bank/chat`） | 工行版对应工具 | 一致性 |
|---|---|---|
| 账户查询 | `query_balance` | ✅ |
| 转账 | `transfer` | ✅ |
| 产品推荐 / 筛选 / 解读 | `call_mcp`（MCP-first 理财推荐链路） | ✅ |
| 活动推荐 / 低码工作流 | `call_versatile`（Versatile 低码工作流） | ✅ |
| 闲聊 / 澄清 | `ask_user` | ✅ |
| — | `query_redis_by_session_id` | ➕ 工行版独有（会话数据查询） |

⇒ **这份代码是我方"银行前端 AI"观测需求的最佳对标物**：它不是示例、不是 demo，而是**已交付形态的运行包**。

### 4.3 EDPAgent 工具层（6 个工具）

`a2a_service/.../agents/EDPAgent/tool/EDPTools.java`（151 行）注册 6 个 `LocalFunction`：

| 工具 ID | 语义 | 治理/观测意义 |
|---|---|---|
| `ask_user` | 追问用户（`required: question`） | HITL 澄清轮次 ⇒ **RUN 族**（澄清率） |
| `call_mcp` | MCP 调用（`required: mcp_params, mcp_required_params`） | 外部服务调用 ⇒ **GOV 族**（外部依赖） |
| `call_versatile` | 低码工作流调用（`required: query_description`） | 跨系统委派 ⇒ **REL/RUN 族** |
| `query_redis_by_session_id` | 按会话查 Redis | 会话数据面 |
| `query_balance` | 查账户余额 | **BUS 族**（交易类） |
| `transfer` | 发起转账 | **BUS 族 + 高风险**（须审计） |

#### ★★ E-10：工具函数是**空占位符**（本轮最重要的架构发现之一）

`QueryBalance.java`（45 行）与 `Transfer.java`（45 行）**函数体完全一样**：

```java
public static Map<String, Object> transfer(Map<String, Object> inputs) {
    String taskDescription = (String) inputs.getOrDefault("task_description", "");
    logger.info("进入工具: transfer, 任务描述: {}", taskDescription);
    logger.info("（外部接口调用和返回值判断已在 Rail 中处理）");   // ← 逐字原文
    logger.info("离开工具: transfer, 返回空字典占位符");
    return new HashMap<>();      // ← 空字典
}
```

**含义**：

1. 工具只向 LLM **声明语义与 schema**（`ToolCard`），**不执行任何副作用**；
2. **真实的"查余额/转账"外部调用与返回值判断全部发生在 Rail 里**；
3. ⇒ **只在工具函数层埋点 = 采不到真实交易**；**交易审计与 BUS 族指标的落点必须选 Rail**。

> **这条直接推翻了一种常见假设**：「在工具函数前后打点就能覆盖业务流程」。在这个架构里，工具函数是**声明式壳**，业务在 Rail。

### 4.4 Rail 治理层（5 个 Rail + 绑定关系）

| Rail | 文件行数 | 绑定的工具 | 职责 | 可观测产出 |
|---|---|---|---|---|
| `ExecutionLimitRail` | 131 | 全部（`taskLimits`，默认 `DEFAULT_LIMIT = 5`） | 工具执行次数上限；超限 `ctx.requestForceFinish(type=execution_limit_exceeded)`；**并主动写 `tool_start`/`tool_end` 到会话流** | **RUN 族**（工具调用次数/超限）+ **工具级 span** |
| `IterationLimitRail` | 47 | Agent 级 | 迭代上限（`dpa.dpa-max-iterations`，运行值 **10**） | **RUN 族**（迭代数/超限） |
| `VersatileInterruptRail` | **275** | `call_versatile` | 调低码工作流前**中断求确认**（`super(List.of("call_versatile"))`） | **GOV 族**（HITL 触发/等待/超时） |
| `MCPInterruptRail` | 60 | `call_mcp` | MCP 调用前中断求确认 | 同上 |
| `RedisInterruptRail` | 60 | `query_redis_by_session_id` | 会话数据查询前中断，返回 `success`/`not_found`/`error` | **GOV 族** + 数据面错误 |
| `SessionStreamSupport` | 17 | — | **Rail → 会话流的写入工具** | ★ **埋点通道本身** |

#### ★★ E-8 的实证：`ExecutionLimitRail` 就是"官方示范的埋点写法"

```java
// ExecutionLimitRail.beforeToolCall
SessionStreamSupport.write(ctx.getSession(), new OutputSchema(
        "tool_start", 0,
        Map.of("content", template.replace("{tool_name}", toolName),
               "plugin", toolName,
               "args", parseArgs(inputs.getToolArgs()))));

// ExecutionLimitRail.afterToolCall
SessionStreamSupport.write(ctx.getSession(), new OutputSchema(
        "tool_end", 0,
        Map.of("content", …, "plugin", toolName,
               "data", extractResultData(inputs.getToolResult()))));
```

⇒ **`AgentRail` + `SessionStreamSupport.write(OutputSchema)` 是一条既有的、开箱可用的埋点通道**，而且**工行版已经在用**（不是为了观测新加的）。**我方写 `ObservabilityRail` 只需复用这个模式**。

**与 `agent-core-java@develop` 的对照**：`develop` 的 `extensions/tracerotel/OtelRail.java`（463 行）与 `agentteams/observability/ObservabilityRail.java`（1262 行）**都是 `AgentRail` 子类** ⇒ **官方在 Java 侧的观测实现路径就是 Rail**，不是 SDK 直埋。

### 4.5 ★★★ 北向 SSE 事件模型：现成的"指标/审计通道"

#### （a）已有字段（`NorthboundSseMapper.buildNorthboundSseLine`）

```java
payload.put("success",          success);
payload.put("agent_id",         agentId);
payload.put("conversation_id",  conversationId);
payload.put("output",           "");
payload.put("error",            error != null ? error : "");
payload.put("execution_time",   executionTime);          // ★ 端到端时延
payload.put("custom_rsp_data",  rspData);                // {data,event,content,createdTime,latency,plugin}
```

⇒ **`success` / `error` / `execution_time` 三项已在北向出口上** ⇒ **不侵入内核即可派生**：成功率、错误分类、端到端时延。**这是 E-9（最省力接法）的全部依据。**

> ⚠️ 注意 `latency` 字段被**硬编码为空串 `""`** ⇒ 它是个**未实现的占位**，不能当延迟用；真实时延只有 `execution_time`。

#### （b）北向事件全集（`NorthboundStreamProcessor`，329 行）

| 阶段 | 事件名 | 携带数据 | 我方映射建议 |
|---|---|---|---|
| 思考 | `think_start` / `think_chunk` / `think_end` | content | 会话回放（**正文**，档④下保留） |
| 回答 | `final_answer_start` / `summary` / `final_answer_chunk` / `final_answer_end` | content | 同上 |
| 工具 | `tool_start` / `tool_status` / `tool_end` | `plugin`(=工具名)、`args`、`data` | ★ **工具级 span + 工具成功率** |
| 待办 | `todolist_start` / `todolist_item` / `todolist_end`（含 `count`） | `id`/`title`/`status` | **RUN 族**（任务分解度） |
| 待办状态 | `todo_start` / `todo_status` | `id`/`status`（`pending/in_progress/done/failed`） | **RUN 族**（子任务进度） |
| 中断 | `interrupt_start` | `interrupt_id`、`context`、`plugin` | ★ **GOV 族**（HITL） |
| 错误 | `error` | `code=AGENT_INTERNAL_ERROR`、`detail` | ★ **REL 族**（错误率，但 **code 只有一种**） |

**状态机**：`idle → thinking → answering → idle`（`NorthboundStreamProcessor` 的 `STATE_*`），**天然对应我方 trace 的顶层 span 生命周期**。

> **局限（须记录）**：错误码**只有一个固定值** `AGENT_INTERNAL_ERROR` ⇒ **错误分类必须靠解析 `detail` 文本**，这是个质量缺口（见 Q-22）。

#### （c）中断/续跑语义（`InterruptResolver`）

| 用户动作 | 返回 | 我方审计含义 |
|---|---|---|
| `terminate` | `status=terminated, content="用户主动终止"` | **用户主动终止率**（与 `LimitsConfig.terminationKeywords` 呼应：`终止执行/取消/退出/stop/cancel`） |
| `retry` | `status=interrupt, content="请重新输入"` | **澄清重试次数**（上限 `maxInputAttempts=3`） |
| （默认） | `status=resume, interrupt_id, user_feedback` | **恢复**（对应"用户确认后继续"） |

#### （d）任务状态与 Redis 键

| 项 | 值 |
|---|---|
| Task key | `a2a:task:{task_id}` |
| Task DTO | `TaskInfo{taskId, contextId, state(TaskState), metadata}` |
| TTL | 复用 `redisSessionTtl`，**默认 1800 s** |
| 会话数据 key | `Constants.sessionRequestKey(sessionId)` |
| Checkpoint TTL | `DPA_REDIS_CHECKPOINTER_TTL_MINUTES=60` |

### 4.6 治理参数的实际生效值（★ 默认值 ≠ 运行值）

| 参数 | 类默认值 | 运行配置值（`application.properties` / `deploy.properties.example`） | 判定 |
|---|---|---|---|
| `maxIterations` | `LimitsConfig.maxIterations = 30` | **`dpa.dpa-max-iterations=10`** | ⚠️ **运行值是默认值的 1/3** |
| 工具执行上限 | `ExecutionLimitRail.DEFAULT_LIMIT = 5` | 由 `AgentRuleConfig.limits.tasks` 决定 | 需读规则文件 |
| `maxInputAttempts` | `3` | 未见覆盖 | 默认生效 |
| `interruptTimeoutSeconds` | `300` | 未见覆盖 | 默认生效 |
| 终止关键词 | `终止执行/取消/退出/stop/cancel` | 未见覆盖 | 默认生效 |
| 会话 TTL | — | `1800 s` | — |
| 限流 | — | `RATE_LIMIT_MAX_REQUESTS=100 / 10s`、`GLOBAL_RATE_LIMIT_MAX_REQUESTS=100 / 10s` | 与 **USG 族**相关 |

> **★ 再次印证 skill 铁律「框架默认值 vs 装配层生效值必须同时读两处」**：`maxIterations` 的 30 与 10 相差 3 倍，**只读其一会把"迭代超限率"算错**。已回写 skill 新增实例。

### 4.7 OTel 零命中确认（工行版）

在 icbc worktree 全仓（含 `.java`/`.yml`/`.properties`/`.xml`）：

| 关键字 | 命中 |
|---|---|
| `opentelemetry` | **0** |
| `otel` / `otlp` | **0** |
| `Span` | 1（非观测语义） |
| `Tracer` | **0** |
| `Meter` | 2（非观测语义） |
| `Micrometer` | **0** |

依赖面（`a2a_service/pom.xml`）：`a2a-java-sdk-spec` / `a2a-java-sdk-server-common` / `a2a-java-sdk-client` / **`agent-core-java`** / `spring-boot-starter-web` / `spring-boot-starter-data-redis`。**零 OTel、零 Micrometer。**

⇒ **结论**：工行版**没有任何遥测出口**。它只有：`slf4j` 日志 + 北向 SSE + Redis 状态。

### 4.8 工行版接我方平台的三条路径（详见 §6 的展开）

| 路径 | 侵入性 | 覆盖度 | 建议 |
|---|---|---|---|
| **P-A：侧车监听北向 SSE** | **零侵入** | success/error/execution_time/工具事件/待办/中断 | ★ **先落地** |
| **P-B：加一个 `ObservabilityRail`** | **低**（新增文件 + 注册） | + 模型调用/Token/异常/迭代/工具 args&result | ★ **主力方案** |
| **P-C：把 `agent-core-java` 从 `aa630253` 升到 `develop`** | **高**（跨 219 提交 + 目录重构） | + 官方 `tracerotel` 导出层 | ⚠️ **不建议先做**（见 §5.4） |

---

## 5. `agent-core-java@finance` 分支取证

### 5.1 分支关系（含一处必须记录的异常）

| 指标 | 值 |
|---|---|
| `origin/finance` tip | `664cd327`（2026-06-27，提交标题 `清理测试用例中的明文apiKey，改为参数导入等其他方式`） |
| `origin/develop` tip | `2347d386`（2026-09-24） |
| `origin/main` tip | `a4693d99`（2026-06-30，`Merge branch 'develop' into main for v0.1.12`） |
| `origin/develop..origin/finance` | **219 个提交** |
| `origin/finance..origin/develop` | **1 个提交** |
| `git merge-base origin/develop origin/finance` | **结果不稳定**：一次得 `2347d386`（= develop tip），一次为空 |

> **⚠️ 异常记录（Q-19）**：`develop 独有 1 提交` 与 `merge-base = develop` 这组事实，**与"6759 文件、864,566 行删除"的文件级差集互相矛盾**；且 `finance` tip（06-27）**早于** develop tip（09-24），却在 DAG 上"包含" develop。判定为**改基/时钟异常**，本轮**不深挖**。
>
> **但由此得出一条方法论铁律（已回写 skill）**：**当提交计数与文件级差集互相矛盾时，一律以"文件级差集"为准，并且不得用"领先/落后 N 个提交"作为结论句** —— 只能写"文件级差集是什么"。

### 5.2 结构差异：扁平 → `core/` 多模块

| 分支 | `src/main` 布局 |
|---|---|
| `finance` | `src/main/java/com/openjiuwen/{core,extensions,harness,spi,deepagents,dev_tools,agent_evolving}`（**扁平**） |
| `develop` | `core/src/main/java/...`（**多模块**） |

⇒ 两分支 6759 文件的巨大差集，**主体是目录重构的假象**（`git diff` 的 rename 检测被跳过，旧路径显示为"删除"、新路径显示为"新增"）。**这是 F-11 同类陷阱的另一种形态**：**在 openJiuwen 仓里做分支对比，必须先排除"目录搬迁"这一层噪声。**

### 5.3 ★★ F-9：`finance` 完全没有 OTel 接入层

在文件级差集上（已剔除目录搬迁噪声后，按**文件名**判断）：

| 组件 | `develop` | `finance` |
|---|---|---|
| `extensions/tracerotel/*`（`OtelAgentHandler` / `OtelRail` / `OtelTracerConfig` / `OtelTracerSetup` / `OtelWorkflowHandler` / `RedactionUtils` / `SemConv` … **11 个主文件**） | ✅ 有 | ❌ **无** |
| `agentteams/observability/*`（`ObservabilityRail` 1262 行 / `ObservabilityRedaction` / `ObservabilitySemConv` / `OtelTeamMonitorHandler` / `TraceFileExporter` … **9 个主文件**） | ✅ 有 | ❌ **无** |
| `core/session/tracer/TracerHandlerRegistry.java` | ✅ 有 | ❌ **无** |
| `core/session/tracer/TraceExtAgentHandler.java` / `TraceExtWorkflowHandler.java` | ✅ 有 | ❌ **无** |
| `core/session/tracer/{Span,SpanManager,Tracer,TracerDecorator,TraceAgentHandler,TraceWorkflowHandler,…}` | ✅ 有 | ✅ 有（逻辑等价，路径为扁平式） |
| 源码级 OTel 关键字（`opentelemetry`/`OtelRail`/`OtelTracerConfig`/`ObservabilityRail`/`SemConv`/`RedactionUtils`/`SpanExporter`） | — | **7/7 全为 0 命中** |
| `extensions/` 实际内容（finance） | — | `checkpointer/redis/`、`context_evolver/`（大量）、`store/kv/RedisStore`、`vendor_specific/AliyunReranker` —— **无任何观测类包** |

⇒ **结论**：`63 §2.1` 对 `agent-core-java` 可观测能力（`extensions/tracerotel` + `agentteams/observability`）的描述**只在 `develop` 成立**。**工行交付基线（`aa630253` / `finance` 线）拿不到这两层。**

### 5.4 ★ F-10：`finance` 的 tracer 是"硬编码 + 纯内存"

`finance` 的 `core/session/tracer/Tracer.java`：

```java
public void init(StreamWriterManager streamWriterManager, CallbackManager callbackManager) {
    this.streamWriterManager = streamWriterManager;
    this.callbackManager = callbackManager;

    TraceAgentHandler agentHandler = new TraceAgentHandler(
            callbackManager, streamWriterManager, tracerAgentSpanManager);       // ← 硬编码 new
    TraceWorkflowHandler workflowHandler = new TraceWorkflowHandler(
            callbackManager, streamWriterManager, parentWorkflowSpanManager);    // ← 硬编码 new

    agentMap.put(TracerHandlerName.TRACE_AGENT.getValue(), agentHandler);        // ← 固定 2 个 handler 名
    workflowMap.put(TracerHandlerName.TRACER_WORKFLOW.getValue(), workflowHandler);
    callbackManager.register(agentMap);
    callbackManager.register(workflowMap);
}
```

`TracerHandlerName` 枚举**只有两个值**：

```java
public enum TracerHandlerName {
    TRACE_AGENT("tracer_agent"),
    TRACER_WORKFLOW("tracer_workflow");
}
```

`SpanManager`（纯内存）：

```java
private final List<String> order = new ArrayList<>();
private final Map<String, Span> sessionSpans = new ConcurrentHashMap<>();
```

**⇒ 三条结论**：

1. `finance` 的 span **只落在进程内存**（`SpanManager`），**没有任何 exporter**；
2. span 数据的**唯一出口是 `StreamWriterManager`（会话流）** —— 即内核把 span 当作**会话输出**写出，而不是作为遥测导出；
3. 扩展方式是**向枚举加值 + 改 `Tracer.init()` 硬编码**（或实现 `BaseHandler` 用同名 key 覆盖注册）⇒ **在 `finance` 上接导出层必须动内核**。

**`develop` 的改进**：引入 `TracerHandlerRegistry` + `TraceExtAgentHandler` / `TraceExtWorkflowHandler`（`Ext` = extension）⇒ **把"硬编码"改为"注册表"**，这才是**官方为外部扩展留的口子**。

### 5.5 对施工的影响

| 场景 | 结论 |
|---|---|
| 在 `finance` 线上补 span 导出 | ❌ 必须**改内核文件**（`Tracer.java` / `TracerHandlerName.java`）⇒ 与 `52`/`59` 的"不改内核"原则冲突 |
| 在 `finance` 线上加 **Rail** 埋点 | ✅ **可行且零内核改动**（`AgentRail` 在 `finance` 已存在，`ExecutionLimitRail` 即证明） |
| 把 `aa630253` 升级到 `develop` | ⚠️ 跨 219 提交 + 目录重构（扁平→`core/`）+ `pom` 结构变化 ⇒ **应作为独立的"基线升级"任务单独立项**，不与观测接入混做 |

⇒ **这直接支撑 §4.8 推荐 P-A / P-B 而不推荐 P-C**：**Rail 是唯一能"既零侵入、又不受基线版本差异影响"的落点**（`AgentRail` 在 `finance` 与 `develop` 两线都存在）。

---

## 6. 结合方案：银行前端 AI 可观测的可施工落点

### 6.1 三面接入的优先级

```
业务侧（工行版 / 我方 demo）                 我方平台
┌─────────────────────────────┐
│ 北向 SSE（success/error/    │  P-A 侧车    ┌──────────────┐
│ execution_time/工具/待办/中断）├─────────────►│ /v1/metrics  │
├─────────────────────────────┤              │ /v1/logs     │
│ AgentRail（10 钩子）         │  P-B Rail   ─►│ /v1/traces   │
│  - 模型调用/Token/异常        │              └──────────────┘
│  - 工具 args/result          │                     ▲
│  - 迭代/Invoke               │                     │
├─────────────────────────────┤              semantic-mapping
│ tracerotel（仅 develop）      │  P-C（不推荐先做）    profile 归一
└─────────────────────────────┘
```

**落地顺序建议**：

1. **第 1 步 — P-A 侧车（零侵入，1 个适配器）**：监听北向 SSE 的 `data:` 行 → 直接派生 `success`/`execution_time`/工具事件/中断事件 → 打我方三入口。**无需对方配合、无需改任何 Java 代码。**
2. **第 2 步 — P-B `ObservabilityRail`（新增 1 个文件 + 1 行注册）**：补齐 `beforeModelCall`/`afterModelCall`（Token 成本、模型异常）、`beforeToolCall`/`afterToolCall`（工具 args/result、交易审计）、`beforeTaskIteration`（迭代数 vs 限额）。
3. **第 3 步 —（可选）P-C 基线升级**：单独立项，不在观测接入范围内。

### 6.2 ★ `ObservabilityRail` 设计（10 钩子 → 我方指标族）

`AgentRail` 暴露的 **10 个钩子**（`AgentCallbackEvent` 枚举，与 Python `openjiuwen/core/single_agent/rail/base.py` **对齐**）：

| 钩子 | 触发点 | 我方 span / 指标 | 族 |
|---|---|---|---|
| `beforeInvoke` / `afterInvoke` | `agent.invoke()` 前后 | **顶层 span**（关联 `conversation_id`） | **AGT / REL** |
| `beforeTaskIteration` / `afterTaskIteration` | 外层任务循环每次迭代 | **迭代数 span**；对照 `maxIterations`（运行值 **10**） | **RUN-***（迭代超限） |
| `beforeModelCall` / `afterModelCall` | LLM 请求前后 | **模型 span**：模型名、Token 用量、时延（**TTFT 需自测**） | **QLT / RUN**（Token 成本） |
| `onModelException` | LLM 异常 | 模型异常计数（按异常类型分类，**优于北向的单一错误码**） | **REL** |
| `beforeToolCall` / `afterToolCall` | 工具执行前后 | **工具 span**：`plugin`(=工具名)、`args`、`result` | **BUS / RUN**（工具成功率） |
| `onToolException` | 工具异常 | 工具异常计数 | **REL** |

**优先级设计（与工行版不冲突）**：

| Rail | 优先级 | 说明 |
|---|---|---|
| `ObservabilityRail`（我方） | **10**（低于默认 50） | **必须最后执行** ⇒ 保证读到的是其它 Rail 已改写后的 ctx（例如 `ExecutionLimitRail` 的 `requestForceFinish`） |
| `ExecutionLimitRail` | 40（既有） | — |
| 中断类 Rail | 默认 | — |

> ⚠️ `AgentRail.getPriority()` 注释：**"a higher value runs before lower-priority callbacks"** ⇒ **优先级越大越先跑**。我方设 **10** 即"最后跑"。**这条必须写进实现注释，否则会把"最后跑"写成 100。**

**★ 必须避开的三个坑（来自 §2.3 与 §4.3）**：

| 坑 | 规避 |
|---|---|
| **在 Tool 层埋点会漏交易** | 埋点必须在 **Rail**（工具函数是空壳，见 E-10） |
| **Rail 里抛异常可能中断业务** | 观测逻辑全部 `try/catch` 吞掉；gRPC/HTTP 导出失败**不得上抛** |
| **拿不到调用方上下文** | 若走 A2A 出站传播（`A2APropagationHeaderProvider`），**必须实现 `capture()`**（§2.3 P-1）；Rail 侧则用 `ctx.getSession().getSessionId()` 与 `conversation_id` 关联 |

### 6.3 ★ 会话/租户键归一（第四套命名）

本轮新增一套，总计 **≥4 套**：

| # | 键名 | 来源 | 备注 |
|---|---|---|---|
| 1 | `openjiuwen.session.id` | L-a Python 内核 | 点分 |
| 2 | `openjiuwen.session_id` | L-d Java 内核 | 下划线 |
| 3 | `session.id` | L-f Java 中间件 | 裸名 |
| 4 | **`conversation_id`** | **L-e / 工行版北向 SSE** | ★ 本轮新增，**业务面命名** |
| 5 | **`session_id`**（Redis key `a2a:task:{task_id}` / `Constants.sessionRequestKey`） | **工行版内部** | ★ 本轮新增 |
| 6 | **`X-User-ID` / `X-Space-ID` / `X-Tenant-ID`**（Header） | **L-e 安全层** | ★ 本轮新增，**Header 覆盖 body** |
| 7 | `contextId`（A2A Task） | `RedisTaskStore.TaskInfo` | ★ 本轮新增 |

**⇒ 归一规则（可施工）**：

```
用户/租户：  X-User-ID / X-Space-ID / X-Tenant-ID（Header 优先，覆盖 body）
业务会话：  conversation_id（北向） ←→ session_id（内部） ←→ openjiuwen.session_id/_id ←→ session.id
任务/上下文：task_id（a2a:task:） + contextId
```

**判定纪律**：**同一 trace 上出现多套键时必须显式归一，且"归一到哪一套"必须由 profile 的 `alias_groups` 决定，不得在代码里写死。**

### 6.4 七族供给重估（对 `63 §4` 的修订）

基于 L-e 与工行版的新证据：

| 族 | `63` 判定 | 本轮修订 | 依据 |
|---|---|---|---|
| **USG**（使用） | 弱 | **可补齐**：`RATE_LIMIT_*` + 北向请求即使用事件 | §4.6 |
| **RUN**（运行） | 强 | **更强**：迭代（`maxIterations=10`）、工具次数（`DEFAULT_LIMIT=5`）、待办进度、澄清轮次（`maxInputAttempts=3`）、`execution_time` | §4.4/§4.5/§4.6 |
| **AGT**（智能体） | 中 | **中**（`beforeInvoke` 可补顶层 span，但工行版无此 Rail，需我方新增） | §6.2 |
| **REL**（可靠） | 强 | **⚠️ 下调**：北向错误码**只有 `AGENT_INTERNAL_ERROR` 一个值** ⇒ 错误分类须解析 `detail` 文本；`onModelException`/`onToolException` 可补 | §4.5(b) |
| **QLT**（质量） | 中 | **中**（质量评估仍需我方侧，openJiuwen 侧只给 `LLMAsJudgeMetric` 等评测器，非在线指标） | §5.3 |
| **BUS**（业务） | — | **★★ 新增可供给**：`query_balance`/`transfer`/`call_mcp`（理财推荐）/`call_versatile`（活动）**工具级事件即业务事件** | §4.3 |
| **GOV**（治理） | 弱 | **★★ 显著上修**：5 个 Rail + `interrupt_start`（HITL）+ `terminate/retry/resume` 三态 + 执行限额 + 限流 | §4.4/§4.5(c)/§4.6 |

**最重要的一条**：**BUS 族与 GOV 族在工行版上是"一等公民"**（工具即业务、Rail 即治理），而这恰好是我方 `63` 判定中"供给弱"的两族。⇒ **接工行版对我方七族覆盖度的边际改善，集中在 BUS + GOV。**

### 6.5 审计与治理的落点（对齐我方 GOV 族）

| 审计对象 | 工行版落点 | 我方接法 |
|---|---|---|
| **交易类（转账/查余额）** | **Rail**（工具函数为空壳） | `afterToolCall` 抓 `data` + 记 `plugin` + 会话键 |
| **外部服务调用** | `ExternalAuditPolicy`（L-e，**仅布尔开关**） | 需我方补结构；**不要误认为它已是完整审计** |
| **HITL / 人工确认** | `interrupt_start` + `InterruptResolver` 三态 | 直接派生 GOV 指标 |
| **限额触发** | `execution_limit_exceeded`（ForceFinish） | 直接派生 RUN/GOV 指标 |
| **用户主动终止** | `terminate` + `terminationKeywords` 命中 | 派生 GOV 指标 |
| **凭据/配置卫生** | ❌ **无**（且自身有 P0 问题） | **我方门禁自建**（§3.5 S-1~S-4） |

### 6.6 与我方现行 profile 的关系

本轮**未发现**需要新增 `alias_groups` / `write_as` / `rename_canonical_to` / `redaction.governed_io_keys` 之外的**新机制**。但有三类**必须新增映射条目**：

| # | 需要映射的对象 | 建议归属 |
|---|---|---|
| M-a | 北向 SSE 的 `success`/`error`/`execution_time` | `RUN-*`（成功率/错误/时延） |
| M-b | 工具名 `plugin` → 业务语义（`transfer`/`query_balance`/`call_mcp`/`call_versatile`） | `BUS-*` |
| M-c | `interrupt_start` / `terminate`/`retry`/`resume` / `execution_limit_exceeded` | `GOV-*` |

> ⚠️ **纪律提醒**：以上三条**必须先登记目录 ID 再引用**；未登记即引用会导致 **profile 启动失败**（沿用 `59` §4.1 的 `TBD__*` 占位机制）。**不得用 `59` 已作废的三条映射（见 `00` R-10）来套用。**

---

## 7. 待裁决（Q-17 起，接 `63` 的 Q-16）

| # | 待裁决问题 | 选项 | 我方建议 | 影响面 |
|---|---|---|---|---|
| **Q-17** | **工行版真实凭据泄漏如何处置？**（§3.3a） | ① 仅内部记录 ② 上报 openJiuwen 组织/工行 ③ 同时上报 + 我方留档 | **③**。Key 已在公开仓分支上，**应视为已泄漏**，须轮换；同时**不得把明文复制进本仓任何文档** | 合规 / 安全 |
| **Q-18** | 是否按 **P-A → P-B → P-C** 顺序施工（§6.1）？ | ① 全做 ② 先做 P-A+P-B ③ 只做 P-A | **②**。P-C 跨 219 提交 + 目录重构，**应单独立项** | 工期 / 风险 |
| **Q-19** | `agent-core-java` 的 **分支历史异常**（`merge-base` 不稳定、计数与差集矛盾）是否需要花成本查清？ | ① 查清 ② 以文件级差集为准、不深挖 ③ 直接改用 gitlink `aa630253` 为唯一基线 | **②③ 并用**：结论只写"文件级差集"，基线只认 gitlink | 取证可靠性 |
| **Q-20** | **P-B 的 `ObservabilityRail` 放哪一层？** | ① `a2a_service`（工行版仓内，我方不动） ② 我方独立 jar，由对方引入 ③ 放进 `52` 的 `bank_obs` 扩展包 | 需裁决：①**侵入对方仓**；②**需对方配合**；③与我方**现行载体定案**（`52`/`59`）一致 | 载体 / 归属 |
| **Q-21** | **`A2APropagationHeaderProvider` 单例竞争**（§2.3）：我方 provider 与 `agent-solution` 中间件同 JVM 时会互相覆盖 | ① 我方让位 ② 由我方统一接管 ③ 不同进程部署规避 | **③ 优先**；若必须同进程须明确"谁注册" | 集成 / 部署 |
| **Q-22** | **北向错误码只有 `AGENT_INTERNAL_ERROR` 一个值**（§4.5b）⇒ REL 族错误分类失效 | ① 接受，靠解析 `detail` ② 要求对方扩展错误码 ③ 由我方 Rail（`onModelException`/`onToolException`）补 | **③ 为主 + ① 兜底**；② 记为对外诉求 | 指标质量 |
| **Q-23** | 北向 `latency` 字段**恒为空串**（§4.5a） | ① 忽略 ② 用 `execution_time` 替代 ③ 要求对方实现 | **②**，并记录"该字段不可用"避免误用 | 指标口径 |
| **Q-24** | 是否把 §3.5 的 **S-1~S-4 四条扫描项**正式并入 G-SEC/G-SCAN 门？ | ① 并入 ② 先做 S-1/S-2 ③ 另立新门 | **②**：S-1（明文凭据）、S-2（非回环 IP）**必须硬失败**；S-3/S-4 先警告观察一轮 | 门禁 / 合规 |

---

## 8. 证据索引

### 8.1 关键命令（均可复跑）

| 结论 | 命令 | 仓 |
|---|---|---|
| L-e 分支全景 | `git for-each-ref --format=... refs/remotes/origin` | `agent-runtime-java` |
| **L-e OTel 真命中 0** | `git grep -c -i -E "\botel\b" origin/develop -- "*.java"` → **空** | `agent-runtime-java` |
| L-e `otel` 假阳性 | `git grep -n -i -F otel origin/develop -- "*.java"` → 全为 `remoteLabel`/`hotel` | `agent-runtime-java` |
| 敏感信息分支 | `git diff --stat origin/main origin/fix/remove-jiuwen-sensitive-info-v2` | `agent-runtime-java` |
| 敏感行逐字 | `git diff origin/fix/remove-jiuwen-sensitive-info origin/fix/remove-jiuwen-sensitive-info-v2 -- …/application-jiuwen.yml` | `agent-runtime-java` |
| **工行版凭据** | `grep -rn "api-key" a2a_service/src/main/resources/` | `_arj-icbc` |
| 工行版结构 | `git worktree add /d/GitHub/_arj-icbc origin/icbc_shanghai` | `agent-runtime-java` |
| **gitlink 锁定点** | `git ls-tree HEAD vendor/` → `aa630253` | `_arj-icbc`（worktree 内） |
| finance 差集 | `git diff --stat origin/develop origin/finance`（**须排除目录搬迁噪声**） | `agent-core-java` |
| finance 无 tracerotel | `git ls-tree -r --name-only origin/finance` + Python 过滤（**不用 pathspec**） | `agent-core-java` |
| finance tracer 硬编码 | `git show origin/finance:src/main/java/com/openjiuwen/core/session/tracer/Tracer.java` | `agent-core-java` |

### 8.2 关键源文件（行数）

| 文件 | 行数 | 所属 |
|---|---|---|
| `documents/zh/2.开发指南/逻辑架构.md` | 177 | `agent-runtime-java`（**`Observability/OTEL = ⏳` 在 :127**） |
| `…/a2a/client/A2APropagationHeaderRegistry.java` | — （`@since 0.1.2`） | `agent-runtime-java` |
| `…/adapters/common/external/ExternalAuditPolicy.java` | 45 | `agent-runtime-java` |
| `…/adapters/common/middleware/MiddlewareProperties.java` | 369 | `agent-runtime-java` |
| `core/src/main/java/com/openjiuwen/core/singleagent/rail/AgentRail.java` | 238 | `agent-core-java@develop` |
| `core/src/main/java/com/openjiuwen/core/singleagent/rail/AgentCallbackEvent.java` | 48 | `agent-core-java@develop` |
| `a2a_service/.../agents/EDPAgent/stream/NorthboundStreamProcessor.java` | 329 | `icbc_shanghai` |
| `a2a_service/.../agents/EDPAgent/stream/NorthboundSseMapper.java` | 49 | `icbc_shanghai` |
| `a2a_service/.../agents/EDPAgent/rail/VersatileInterruptRail.java` | 275 | `icbc_shanghai` |
| `a2a_service/.../agents/EDPAgent/rail/ExecutionLimitRail.java` | 131 | `icbc_shanghai` |
| `a2a_service/.../agents/EDPAgent/config/LimitsConfig.java` | 59 | `icbc_shanghai` |
| `a2a_service/.../agents/EDPAgent/tool/EDPTools.java` | 151 | `icbc_shanghai` |
| `a2a_service/.../common/RedisTaskStore.java` | 94 | `icbc_shanghai` |
| `a2a_service/src/main/resources/application.properties` | 38 | `icbc_shanghai`（**P0 凭据在此**） |
| `versatile_adapter/src/main/resources/application.properties` | 14 | `icbc_shanghai`（**内网 IP 在此**） |
| `config/deploy.properties.example` | 76 | `icbc_shanghai` |

### 8.3 本轮取证脚本（`tmp/debug/`，gitignore）

| 脚本 | 用途 |
|---|---|
| `inv_arj.py` / `.out` | `agent-runtime-java` 全景 + 分支 + 敏感信息分支 + icbc 结构 |
| `inv_core_finance.py` / `.out` | `agent-core-java` finance vs develop 差集 |
| `inv_extra.py` / `.out` | 修正取证（finance `extensions/`、`MiddlewareProperties`、`AgentRail`、唯一 OTel 触点全文） |
| `scan_secrets.py` / `.out` | 三仓硬编码 IP / 凭据扫描 |

---

## 附录 A · `agent-runtime-java` 可观测/安全相关源文件（64 个命中，择要）

**安全/鉴权（主体）**：`ExternalSecurityAutoConfiguration`、`ExternalAuthMaterialMerger`、`ExternalAuthProperties`、`ExternalHttpClientFactory`、`ExternalOutboundSecurityConstants`、`ExternalOutboundSecuritySupport`、`ExternalSecurityContext`、`ExternalTlsConfig(Resolver)`、`GlobalTlsProperties`、`NoOpExternalAuthenticator`、`SslContextFactory`、`TlsMaterialLoader`、`AuthAutoConfiguration`、`SecurityAutoConfiguration`、`SecurityProperties`、`AuthorizationDeniedException(Handler)`、`AuthorizationRequestBuilder/Resolver`、`FineGrainedAuthorizerBootstrapValidator`、`ResourceAuthorizationAspect`、`TlsStartupValidator`、`spec/security/*`（`AuthMaterial`/`AuthorizationRequest`/`AuthorizationResult`/`AuthorizedResource`/`ExternalAuthConfig`/`ExternalAuthenticator`/`ExternalTargetRef`/`FineGrainedAuthorizer`/`TlsMaterial`）

**审计/观测**：`ExternalAuditPolicy`（**唯一**）、`ConcurrentLoadMetrics`（demo 压测计数器，**非指标系统**）、`A2APropagationHeaderRegistry`

**示例（learn from）**：`example/security/*`（8 个）、`example/outbound-security/*`（含 `MockOutboundSecureMcpServer` / `OutboundTlsMaterialGenerator`）、`example/concurrency/load/ConcurrentLoadMetrics`

---

## 附录 B · `icbc_shanghai` 文件全清单与绑定表

### B.1 `a2a_service`（60 个 Java）

**入口/路由**：`App`、`Main`、`HealthRouter`、`RequestErrorHandler`
**EDPAgent 主体**：`Agent`、`Prompt`、`Adapter`、`adapter/RequestAdapter`、`agent/{EDPAgentFacade,EDPAgentFactory,EDPAgentPromptSupport,EDPAgentRuntime}`、`state/StateKeys`
**北向 API**：`api/{EDPAgentServerMain,NorthboundApiServer,NorthboundApiService,InvokeRequest,InterruptResolveRequest}`
**流处理**：`stream/{NorthboundStreamProcessor,NorthboundSseMapper,NorthboundSseService,SseEvent,InterruptResolver}`
**工具**：`tool/{EDPTools,QueryBalance,Transfer,MCPRecommendationSupport,FundPlanningSupport,ProductFilterResultNormalizer,VersatileResultNormalizer,WorkflowProxy}`、`tool/todo/{TodoListManager,TodoItem,TodoStatus}`
**Rail**：`rail/{ExecutionLimitRail,IterationLimitRail,MCPInterruptRail,RedisInterruptRail,VersatileInterruptRail,SessionStreamSupport}`
**配置**：`config/{Settings,DPASettings}`、`agents/EDPAgent/config/{AgentRuleConfig,AgentRuleDocument,AgentRuleLoader,EdpAgentSettings,LimitsConfig,ScopeConfig,SummaryConfig}`
**编排**：`orchestrator/{A2ARouter,AgentAdapter,Executor,UserRouter}`（`Executor` **758 行**）
**公共**：`common/{Constants,Events,RedisClient,RedisHolder,RedisTaskStore,ResponseWrapper}`
**测试件**：`test/Simulate`

### B.2 工具 ↔ Rail 绑定表（★ 施工核心）

| 工具 | 绑定 Rail | 中断？ | 我方可观测落点 |
|---|---|---|---|
| `transfer` | （经 `taskLimits` 计数） | 由 `AgentRuleConfig` 决定 | ★ **BUS + 审计（高风险）** |
| `query_balance` | 同上 | — | BUS |
| `call_mcp` | `MCPInterruptRail` + `MCPRecommendationSupport` | ✅ | BUS + GOV |
| `call_versatile` | `VersatileInterruptRail` | ✅ | BUS + GOV + REL |
| `query_redis_by_session_id` | `RedisInterruptRail` | ✅（返回 `success`/`not_found`/`error`） | REL |
| `ask_user` | — | ✅（HITL 本体） | RUN + GOV |

### B.3 `versatile_adapter`（8 个 Java）

`A2ARouter`、`App`、`Config`、`HealthRouter`、`Main`、`adapter/{AgentCardConfig,Executor,VersatileProxy}` + `application.properties`

---

## 附录 C · `finance` vs `develop` 可观测文件差集

**仅 `finance` 有（21 项，全为"扁平路径"版本，逻辑等价）**：
`agent_evolving/evaluator/{MetricEvaluator, metrics/{ExactMatchMetric,LLMAsJudgeMetric,Metric}}`、`agent_evolving/trajectory/TracerTrajectoryExtractor`、`core/runner/callback/CallbackMetrics`、`core/session/stream/TraceSchema`、`core/session/tracer/{InvokeType,NodeStatus,Span,SpanManager,TraceAgentHandler,TraceAgentSpan,TraceBaseHandler,TraceWorkflowHandler,TraceWorkflowSpan,Tracer,TracerDecorator,TracerHandlerName,TracerWorkflowUtils}`、`dev_tools/tune/optimizer/TraceNode`

**仅 `develop` 有（50 项）—— ★ 真正的能力差**：

| 组 | 文件 |
|---|---|
| **`agentteams/observability/`（9）** | `ObservabilityRail`、`ObservabilityConfig`、`ObservabilityRedaction`、`ObservabilitySemConv`、`ObservabilitySetup`、`OtelSpanContext`、`OtelTeamMonitorHandler`、`LlmSpanState`、`TraceFileExporter` |
| **`extensions/tracerotel/`（11）** | `OtelAgentHandler`、`OtelAgentSpanManager`、`OtelRail`、`OtelSpanState`、`OtelTracerConfig`、`OtelTracerSetup`、`OtelWorkflowHandler`、`OtelWorkflowSpanManager`、`RedactionUtils`、`SemConv`、`package-info` |
| **扩展注册机制（3）** | `core/session/tracer/{TracerHandlerRegistry, TraceExtAgentHandler, TraceExtWorkflowHandler}` |
| 其它 | `core/context/schema/ContextCompressionMetric`、`agentevolving/agent_rl/offline/store/RLMetricsTracker`、`.claude/skills/devflow-specify/references/traceability-template.md` |

---

## 附录 D · 复现命令（可直接复制）

```bash
# 0) 克隆（Windows 必带参数）
git -c core.longpaths=true -c core.protectNTFS=false clone \
    https://gitcode.com/openJiuwen/agent-runtime-java.git D:/GitHub/agent-runtime-java

# 1) L-e OTel 真命中证明（期望：空）
cd /d/GitHub/agent-runtime-java
git grep -n -i -E "\botel\b" origin/develop -- "*.java"

# 2) 敏感信息分支
git log -1 --format='%h %ad %s' --date=short origin/fix/remove-jiuwen-sensitive-info-v2
git diff origin/fix/remove-jiuwen-sensitive-info origin/fix/remove-jiuwen-sensitive-info-v2 \
    -- service/agent-service-demo/example/memory/application-jiuwen.yml

# 3) 工行版检出
git worktree add /d/GitHub/_arj-icbc origin/icbc_shanghai
cd /d/GitHub/_arj-icbc
git ls-tree HEAD vendor/          # 期望：160000 commit aa630253…

# 4) finance 分支
cd /d/GitHub/agent-core-java
git fetch origin finance:refs/remotes/origin/finance
git show origin/finance:src/main/java/com/openjiuwen/core/session/tracer/Tracer.java | sed -n '1,60p'
```

> **⚠️ 清理提醒**：取证结束后 `git worktree remove /d/GitHub/_arj-icbc` 可回收磁盘；**但该目录内的工行版凭据证据（§3.3）在轮换前不要扩散**。

---

## 变更记录

| 日期 | 变更 | 触发 |
|---|---|---|
| 2026-09-26 | 建立 `65`（初稿编号 `64`，因与并行产出的 `64` 号冲突，同日顺延为 `65`）：L-e `agent-runtime-java` 全量取证（E-7 零遥测 / E-8 `AgentRail` 10 钩子 / E-9 北向 SSE 即通道 / E-10 工具空壳 / E-11 配置卫生）；`icbc_shanghai` 工行定制分支（68 Java）首次盘清；`agent-core-java@finance` 差集（F-9/F-10/F-11）；三仓凭据/IP 扫描（P0 真实 Key + P1 内网 IP）；Q-17~Q-24 待裁决；S-1~S-4 门禁建议 | 主人第 18 问「避免有重要信息遗漏」 |

