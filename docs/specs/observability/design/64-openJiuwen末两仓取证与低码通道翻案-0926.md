# 64 · openJiuwen 末两仓取证（`agent-runtime-java` / `agent-studio`）与低码通道翻案

| 项 | 值 |
|---|---|
| 编制日期 | 2026-09-26 |
| 定位 | `62`（Python 三仓）与 `63`（Java 两仓）的**收尾件**：补 `63 §1.1` 唯一未取的 **L-e `agent-runtime-java`**，并兑现 `62 §P1` 那句「要看低码侧可观测，只能看此仓」——`agent-studio` 首次实测 |
| 上游 | `62`（能力清单与结合方案）· `63`（Java 侧可用性与可集成性）· `00`（口径索引）· `59 §6`（低码跟踪，本文推翻其载体判断）· `60`（四功能可行性，本文改其低码行前提） |
| 证据边界 | 只读源码取证，未跑通任何一仓。分支/HEAD 逐仓标注；结论按**常量名与函数名**定位，不按行号（上游会漂移） |
| 本轮实测的仓 | `D:\GitHub\agent-runtime-java`（`develop`/`41e8543b`，2026-09-23，499 个 `.java`，其中测试 215 ⇒ 主源 **284**）· `D:\GitHub\agent-studio`（`develop`/`ba3826e`，**2026-07-31**，比其余各仓旧约两月，见 §5.3 警告） |

---

## 1. 结论速览

| # | 结论 | 一句话证据 |
|---|---|---|
| **★1** | **低码不是"无节点级遥测"，而是"节点级遥测不走 OTel"**。`agent-studio` 有完整的 span 树并**落自己的库**（`trace_detail` 含 `parent_span_id` / `input` / `output` / 微秒时间戳 / token / 毫秒时长），通道是**数据库表**而非 OTLP | `agent-studio/backend/openjiuwen_studio/models/trace_detail.py:10-54`、`models/trace_summary.py:17-42` |
| **★2** | 由此产生**我方掩码管不到的第二条正文通道**：正文（`input`/`output`）明文入库 + 只做长度截断，不经过我方 OTLP 入口 ⇒ 档④的 `IngestMaskingPolicy` 对它无效，接它就要**在转换器里另做一遍 PII 掩码** | `core/executor/util/utils.py:115-116`（`input=_truncate_data(agentspan.inputs)`） |
| **★3** | `agent-runtime-java`（L-e）**一行业务遥测都不产**：全仓主源 **零** `io.opentelemetry` import、`pom.xml` 与全部 yaml **零** micrometer/actuator/prometheus ⇒ 63 猜它是"运行时入口层"是对的，但它**不是遥测生产者，是遥测的把关口** | 实测 `grep -rl 'io\.opentelemetry' service/`（排除 test）= 空 |
| **★4** | L-e 有两个**必须登记的集成约束**：① A2A 头传播 provider **每 JVM 只允许一个，注册即覆盖**；② 入站把 **headers/query/path/body 全量**收进"telemetry/audit metadata" | `A2APropagationHeaderRegistry.java:26`（"registering again overwrites the previous"）、`QueryIngressSupport.java:92` |
| **★5** | `agent-runtime/evaluation`（1,416 行）是**容量与配置评估，不是回答质量评估**——但它"确定性规则先出 findings → LLM 只做汇总叙述 → 失败降级纯规则报告"的分层，是我方 **AI 洞察**可直接照抄的范式（`62`/`63` 全仓零命中 AI 洞察，故此为唯一出处） | `evaluation/{collector,evaluator,rules,llm}.py` 首行自述 |

**六仓终局分层**（把 `63 §1.1` 的"第五仓未下载"补齐）：

| 层 | 仓 | 可观测角色 | 产信号 |
|---|---|---|---|
| L-a | `agent-core` | span 生产者 | **仅 traces（OTLP）** |
| L-a′ | `agent-core` 的 `core/session/tracer` | **第二套原生 span 模型**（非 OTel，JSON/会话存储） | 低码侧真正的 span 源 ⇒ 见 §3.2 |
| L-b | `agent-runtime`（Python） | 审计内核 + EE 部署栈 + 运行时诊断 | OTel LogRecord（审计）+ Redis 计数（评估） |
| L-c | `jiuwenswarm` | 产品层富化 | metrics（21 条）+ logs |
| L-d | `agent-core-java` | Java 执行内核 + 全套 OTel | traces（含 `openjiuwen.workflow.*` 节点级） |
| **L-e** | **`agent-runtime-java`** | **HTTP/A2A 接入 + 会话编排 + 出站装饰**，**不产遥测** | 无（只决定 traceparent 带不带、正文进不进 metadata） |
| L-f | `agent-solution` | 行业无关装配层（总线/网关/注册中心/中间件） | Micrometer 运维面 + 轨迹审计（Redis） |
| **L-g（新）** | **`agent-studio`** | **零码/低码可视化平台** | **OTel：零**；DB 表：完整 span |

---

## 2. L-e `agent-runtime-java` 取证

### 2.1 它不产遥测，但为遥测锁版本

- `pom.xml:65-67` 把 `opentelemetry.version` 钉在 **1.64.0**，注释原话是：core 声明 1.64.0，而 **Spring Boot 4.0.7 的 BOM 管理的是 1.55.0，会把 core 传递进来的 OTel 压降**。`:205-206` 导 `opentelemetry-bom`。
- 主源里 **零** `io.opentelemetry` import ⇒ 这不是"它用了 OTel"，而是"它替下游把版本保住了"。
- **对我方的直接含义**：① 我们后端是 Boot **3.5.5**，若 T0 之后真引入 OTel/gRPC 依赖，会撞上同一类 BOM 压降问题，`56` 的依赖清单要先验证版本仲裁；② 对方 Java 栈已经到 **Boot 4.0.x**，我方在 3.5.x ⇒ 任何"直接引对方 jar"的路线都要先解决 Boot 大版本差（本期不建议引 jar，见 `63 §3`）。

### 2.2 入站面：会话键与正文收集

| 事实 | 出处 |
|---|---|
| 会话标识叫 **`conversation_id`**（HTTP/A2A 入站与失败回执都用它） | `QueryIngressSupport.java:35,52,159-167` |
| 缺省会话兜底 `"default_session"` | `JiuwenCoreAgentHandler.java:90` |
| 入站"为 telemetry/audit 构造请求元数据"，收集面是 **headers + query + path + body** | `QueryIngressSupport.java:92` |
| 会话释放语义按 conversation 维度：`clearSession(conversationId)` → `clearContextBySession` | `JiuwenCoreAgentHandler.java:295-301` |
| 流式出口消费内核的 `TraceSchema`（即 §3.2 那套原生 span，不是 OTel） | `JiuwenCoreAgentHandler.java:18,325-353` |

⇒ **会话键命名冲突从三套变四套**：`63 §1.4 F-4` 列了 `openjiuwen.session.id` / `openjiuwen.session_id` / `session.id`，本轮新增第 4 个 **`conversation_id`（裸名，且在 HTTP 边界而非 span 属性）**。我方 profile 的键归一表必须四条全收，且第 4 条来自请求侧不是 span 侧 ⇒ 归一时点要在 ingest 入口，不能只在属性映射里。
⇒ **正文逃逸清单要加一条**：入站 metadata（含 body）是"未进 OTel 属性命名空间"的正文，`62 §3.3` 的 P0 清单按属性名 grep 抓不到它。

### 2.3 跨 Agent 传播：唯一 provider 是硬约束

`A2APropagationHeaderRegistry` 提供 `registerProvider(...)`，注释明确：**每 JVM 只有一个 provider 生效，重复注册直接覆盖**；`provide(request)` 在无 provider 时返回空 map；文档举例的动态头就是 W3C `traceparent` / `tracestate`（`:13-44,69-88,139`）。

⇒ 若我方（或对方另一组件、或某个中间件包）也注册 provider，会**静默丢掉 traceparent**，表现为跨 Agent 链路断链而不报错。这与 `63 §3.2` 记的 `OtelSdkFactory` 无 `@ConditionalOnMissingBean` 是同一类"静默二选一"陷阱，**集成规范里要写成一条断言**：一个 JVM 内 traceparent provider 归属唯一、启动期打印实际生效者。

### 2.4 出站面：装饰器 + 默认开的外部调用审计

- `DecoratingRemoteClient` / `DecoratingMcpClient`：把**超时、重试、熔断、审计**统一套在远端 Agent 与 MCP 调用外（`DecoratingRemoteClient.java:19,39,42`、`DecoratingMcpClient.java:20`）。
- `ExternalAuditPolicy`：`DEFAULT_AUDIT_ENABLED = true`，**默认就记外部调用审计**（`ExternalAuditPolicy.java:12-31`）。
- 中间件全配置化：`@ConfigurationProperties(prefix = "openjiuwen.service.middleware")`，含 checkpointer（默认 `in_memory` + `redis_ref` + `ttl_seconds`）、sessionStore / objectStorage / vectorStore（占位 `type="none"`）、memory、**多命名 Redis 端点**（standalone/nodes 集群、database、timeout、`encryptedPassword`）（`MiddlewareProperties.java:25-37,92-96,129,142-154`）。

⇒ 这块是**我方 `54` 信创中间件路线的现成参照**（凭证加密字段的处理方式、多端点 Redis 抽象），也是"出站 MCP/子 Agent 调用要不要进我方链路"的现成挂点。注意 `63` 已核 `agent-solution` 有 JDBC outbox/inbox + RocketMQ 的事件总线，L-e 这里没有 MQ，只有 Redis/装饰器。

### 2.5 可用性三档（对齐 `63 §1.2` 的口径）

| 能力 | 档 | 理由 |
|---|---|---|
| 作为"Java 侧唯一运行时入口"的定位确认 | **A 直接采信** | README 逐字：本仓承载 Agent Server（`service/*`），Runtime Manager 规划于本仓，平台 A2A 网关未定 |
| `A2APropagationHeaderRegistry` 传播点 | **A 直接复用（思想）** | 标准 W3C，我方无需自定义头 |
| `ExternalCallExecutor` 超时/重试/熔断 + 审计 | **A 直接复用（思想）** | 与我方 `54 §8` 的生产化条目同构 |
| 中间件配置面（多 Redis + 加密口令） | **B 需改造** | 键名与配置源与我方 `application.yml` 不同构 |
| 自身产 traces/metrics/logs | **C 不存在** | 实测零依赖零 import ⇒ **不要把它当遥测源** |
| `/chat`、Session CRUD 等 App 控制面 | **C 不在本仓** | README 明示不在 Server 范围 |

---

## 3. ★ L-g `agent-studio`：低码侧翻案

### 3.1 先立住"零 OTel"

对 `*.py|*.ts|*.tsx|*.yaml|*.toml` 全仓 grep `opentelemetry|otel|prometheus_client|/metrics|traceparent`，命中 **3 条且全部无关**（`/models/:id/metrics/` 是模型管理接口、`Evaluation/MetricsPanel.tsx` 是评测面板组件）。⇒ 62 §P1 说"要看低码侧可观测只能看此仓"是对的，但**看不到的是 OTel，看得到的是它自己的 span 落库**。

### 3.2 节点级 span 来自内核的**第二套**模型（不是 OTel）

`core/executor/agent/agent_trace_utils.py:24-25` 直接 `from openjiuwen.core.session.tracer.span import TraceWorkflowSpan, TraceAgentSpan`。该模型在 L-a `agent-core` 的 `openjiuwen/core/session/tracer/span.py`（同目录还有 `tracer.py` / `workflow_tracer.py` / `handler.py` / `decorator.py` / `data.py`）：

| 类 | 字段（别名 camelCase） |
|---|---|
| `Span`（`:10-26`） | `trace_id` · **`session_id`** · `start_time` · `end_time` · `inputs` · `outputs` · `error` · `invoke_id` · **`parent_invoke_id`** · **`child_invokes_id[]`** · `status` · `on_invoke_data` |
| `TraceAgentSpan`（`:41-45`） | `invoke_type` · `name` · `elapsed_time` · `meta_data`（自述"include llm function tools and token infos"） |
| `TraceWorkflowSpan`（`:48-61`） | `execution_id` · **`source_ids`** · `workflow_id` / `workflow_version` / `workflow_name` · **`component_id` / `component_name` / `component_type`** · **`loop_node_id` / `loop_index`** · `llm_invoke_data` |

⇒ 这一套的**表达力超过我方现在从 OTel 侧能拿到的低码信息**：父子链（`invoke_id` 三方闭合）、节点类型（`component_type`）、循环展开（`loop_node_id`/`loop_index`）、真实走过的边（`source_ids`）、含 token 的 `meta_data`。`63 §1.4 E-6` 说"节点级遥测只有 Java 工作流有"——**不成立，Python 低码也有，只是不在 OTel 通道上**。
⇒ 附带纠正 `60` 的一个前提：低码侧"拓扑要等对方补 `workflow.updated` 快照"（`59 §6.1` 与我方 P12 的对接设想）**不再必要**，`source_ids` + `component_*` 已经在 span 里。

### 3.3 落库形态（这是接入面的真值）

`trace_summary`（`models/trace_summary.py:17-42`）：`space_id` · `business_id`（workflow_id/agent_id）· `business_type`∈{WORKFLOW,AGENT} · `business_version` · `trace_id` · **`mode`∈{0 调试运行,1 发布运行,2 节点调试}** · `call_type` · `duration`(ms) · **`status`∈{finish,start,error,running,interrupted,unknown}** · `input_tokens` · `output_tokens`

`trace_detail`（`models/trace_detail.py:10-54`）：`space_id` · `business_id` · `business_type` · `trace_id` · `span_id` · **`parent_span_id`** · `span_type` · `span_name` · `method` · `psm`(服务实例/IP) · `logid` · `platform_type` · `start_time_micros` · `end_time_micros` · `status_code` · **`input`** · **`output`**（MySQL 下 LONGTEXT）· `attributes`(JSON)

转换与落库：`utils.py:91-117` `_agentspan_2_tracedetail`（`span_type=invoke_type`；`status_code = "error" if error else ("finish" if end_time else "start")`；`input/output = _truncate_data(...)`）；`utils.py:476-496` `save_trace_details` 回填 `space_id` 与按 `business_type` 分流的 `business_id`。

### 3.4 由此得到的四条施工级推论

| # | 推论 | 影响 |
|---|---|---|
| I-64-1 | **`space_id` 是现成的多租户/多系统维度候选**，且与审计侧 `system_code`、我方 `system_key` 是三个不同层次的东西（空间 ≠ 系统 ≠ 租户）。我方 32 表零租户列的历史问题，第一次拿到上游已有的分区键 | `55 §4.1` 的 `system_key` 判定链要新增"低码侧走 `space_id`+`business_id`"分支 |
| I-64-2 | **`mode` 必须进闸门**：0=调试、2=节点调试，与 1=发布运行混在一起会把开发点击算成生产指标（撞不变式 I-4"缺数不伪装"的反面：**有数也不许混**） | 转换器强制 `mode==1`，其余落 `WAITING_*` 或单独视图 |
| I-64-3 | **`status` 有 `interrupted`/`running`** ⇒ 低码侧 HITL 与**在途态**是真实可得的（比 LangGraph 需外部拼接更好），会话回放可直接受益 | `60` 会话回放低码行上修 |
| I-64-4 | **正文明文在对方库里**，且只有长度截断没有 PII 规则 ⇒ 我方档④的两个方向（既不泄漏也不过度脱敏）在这条通道上要**重新实现一遍**，不能声称"复用了 `IngestMaskingPolicy`" | `56 §D0.1` L-c 插入点清单要加"低码转换器"一条 |

### 3.5 接入路线三选一（待拍板，本文不代决）

| 路线 | 做法 | 成本 | 风险 |
|---|---|---|---|
| **A 表读取器（推荐先做）** | 我方新增一条 ingest 通道：按 `trace_summary.id` 游标增量读 `trace_detail`，转成我方 span + 一条 `metric_fact` 投影 | 低（字段映射表 + 一个调度） | 依赖对方库结构稳定；`attributes` 里可能有第二层语义 |
| B 请对方在 studio 侧装 OTel exporter | 上游贡献（`49` C 系列）：把 `TraceAgentSpan` 直转 OTLP | 中（要改别人架构） | 排期不可控；本期不成立 |
| C 只做指标不做链路 | 只消费 `trace_summary`（duration/token/status） | 最低 | 放弃瀑布与会话回放，低码价值折半 |

---

## 4. `agent-runtime/evaluation`：`62`/`63` 都漏了的那一块

`applications/agent_runtime/src/agent_runtime/evaluation/` 共 **1,416 行**（`collector` 253 + `evaluator` 255 + `llm` 319 + `rules` 422 + `state` 162 + `__init__` 5）。

**它评的是容量与配置，不是回答质量**（`collector.py:1-16`：热路径内存缓冲 → 每副本 5s 批量 `HINCRBY` 到 `{agent_runtime:eval}:ct:scope:{sid}` → 选主单副本 30s 采样）。计数键含 `route_err_scope_full`、`acq_need_acquire/reuse/deployed/max_reached/error`、`ev_autoscale_deployed` 等。

对我方**唯一可直接照抄**的是它的分层纪律（`evaluator.py:1-9`、`rules.py:1-12`、`llm.py:1-12`）：

1. **确定性规则先出结构化 findings**（静态规则查配置自相矛盾，如 `min_idle_pods > max_pods`；动态规则从运行行为反推，如"并发长期顶格 → `scope_concurrency` 偏小"）；
2. **LLM 不做原始数据分析**，只吃"规则产物 + 趋势聚合 + 配置快照"的**白名单 JSON**，做汇总叙述与置信度标注；
3. 输出严格 JSON、防御式解析、**失败降级为纯规则报告**；
4. **prompt payload 白名单**，明列绝不含 `agent_env` / `kubeconfig` / `pod_spec` / `api_key` / `base_url`；
5. **红线：报告只读产出，不动写通道**，建议只落 B 类策略字段，A 类（会触发 Pod 重建）在 caveat 里明示不建议。

⇒ 这五条正好是我方"AI 洞察"最容易被评审质疑的地方（会不会瞎猜、会不会把建议变操作、会不会把密钥塞进 prompt）。**建议 `53` 的 AI 洞察增强点直接引用它作为同域先例**，`62`/`63` 零命中 ⇒ 本文是唯一出处。

---

## 5. 下载收口：还要不要再下仓

### 5.1 24 仓逐个裁决（组织页 + `/api/v5/orgs/openJiuwen/repos` 实测）

| 裁决 | 仓 | 理由 |
|---|---|---|
| **已下并取证的 7 个** | `agent-core` `agent-runtime` `jiuwenswarm` `agent-core-java` `agent-runtime-java` `agent-solution` `agent-studio` | 六仓分层 + L-g 低码，**openJiuwen 侧与可观测相关的仓已全部到手** |
| **不下** | `agentos` | 只有 bash + git submodule 指针，clone 拿不到实现 |
| **不下** | `agent-protocol`（C++ MCP/A2A SDK）、`agent-memory`、`agent-dx`、`agent-infer`（vLLM）、`skillhub`、`agent-store`、`agent-plugin`、`relay`、`sciencediscovery`、`jiuwensymbiosis` | 与 OTLP 采集/语义/治理无交集；`agent-infer` 仅在自建推理时才需要，属另一议题 |
| **不下** | `deepsearch` | 独立上层应用（研究框架），不是新采集面；若要对照"别人怎么消费我们的数据"再看 |
| **可看不下** | `docs`（各 SIG 手册）、`community`（章程/CLA）、`.gitcode`（模板） | 网页可查；CLA 在真要向上游贡献时再处理 |
| **勘误（0926 同日）** | `agent-core-java@finance` · `agent-runtime-java@icbc_shanghai` | ★**本文初稿的裁决只在"仓"这一层成立**：仓层面确实无新增下载需求，但**银行相关内容藏在分支维度**——`agent-core-java` 有 `finance` 分支、`agent-runtime-java` 有工行版 `icbc_shanghai` 分支（本轮实测 `git ls-remote --heads` 确认）。本文各仓只取了默认分支（`develop`/`main`），**这是本人的取证盲区，由并行产出的 `65` 补齐**（含 `finance` 无 `tracerotel`、工行版 68 Java 全盘清、以及三仓凭据/IP 扫描出的 P0 真实明文 API Key + P1 内网 IP）。引用"某仓没有金融件"时必须同时说明查的是哪个分支 |
| 结论 | — | **仓层面：无新增下载需求；分支层面：`finance` 与 `icbc_shanghai` 必须一并取证（见 `65`）**。能力缺口已经不是"缺代码"，而是"低码第二条通道要不要接"（§3.5 三选一，本批已批复走 A） |

### 5.2 一条纪律性提醒

`62` 的 star 数与"最新提交 1d"这类页面元信息会随时间失真，本轮实测到的 `agent-studio/develop` HEAD 是 **2026-07-31**（`ba3826e`），比 `agent-runtime`(09-24)/`agent-runtime-java`(09-23) 旧约两月 ⇒ **低码侧结论的时效性弱于其余仓**，施工前须重新 `git pull` 并对 §3.3 两张表做结构 diff。

### 5.3 分支基线（下次回溯用）

`agent-runtime-java` = `develop`/`41e8543b`；`agent-studio` = `develop`/`ba3826e`；其余见 `62 §附录`、`63 §0`。**本文所有 Java/L-e 结论仅对默认分支成立**，`finance` 与 `icbc_shanghai` 分支的基线与差异见 `65 §0`。

---

## 6. 对既有文档的回写（本文出稿同时执行）

| 目标 | 动作 | 状态 |
|---|---|---|
| `00 §1` | 登记 `64`；`63` 行的"第五仓未下载"表述失效指向本文 §2 | 本批执行 |
| `00 §2` | 新增 **R-13**：作废"低码侧无节点级遥测 / 低码拓扑只能等对方补快照" | 本批执行 |
| `00 §3` | 新增 **I-7**：低码调试态（`mode≠1`）不得计入生产指标 | 本批执行 |
| `00 §4` | openJiuwen 行补：L-e 不产遥测 / L-g 低码 span 走 DB / 会话键四套 / evaluation 范式 | 本批执行 |
| `00 §5 §6` | 编号登记与变更记录 | 本批执行 |
| `59 §6.1` | "低码=代码式 SwarmFlow 无画布"加**失效标记**并指向本文（不删原文） | 本批执行 |
| `63 §1.1 §1.4` | 加指针：L-e 已核（`64 §2`）、E-6 的"只有 Java 有节点级遥测"被 `64 §3` 上修 | 本批执行（仅加指针，不改其正文结论） |
| `55 §4.1`、`56 §D0.1` | `space_id` 分支、低码转换器掩码插入点、会话键第四条归一时点 | **✅ 0926 批复后本批已改**：`56 §A1` 加 `upstream_system_code` 列（种子改显式列清单）、`§A2` 判定链插第 2 步（带未知编号不得回退猜）、`§D2` 增插入点④（低码转换器出口复用同一 `IngestMaskingPolicy`）、`§H` 增 4 条追加交付项、`§J` 增 **DD-20~DD-24** |
| `60` 低码可行性行 | 前提变更：低码瀑布/会话回放**可行**，但依赖第二条 ingest 通道 | **⏳ 仍待改**：批复已定走路线 A，但 `60` 是冲突裁决最高优先级文档，其低码行需连同 §12 验收词与用例数一起重算，**建议与 `65` 的工行版结论并批一次改完**（避免同一段落改两遍）。已记 ST-9 |
| **★新增：`56 §E4`（时钟自检）与 `§F1`（EE Collector 闸门 G-OTEL-1 + 可替换 YAML）** | 主人批复：①+② 一起做（闸门 + 交付 YAML）；时钟 ①运维挂账 + ②入库自检，真做 NTP 挂账 | **✅ 本批已写进 `56`**，并落 `00 §3` **I-8** |

---

## 7. 问题处理及跟踪记录

| 编号 | 日期 | 问题 / 新发现 | 处置 | 状态 |
|---|---|---|---|---|
| ST-1 | 2026-09-26 | `62 §P1` 与 `63 §1.1` 均把低码侧可观测留为空白，`59 §6.1` 更把 openJiuwen 的"低码"等同于代码式 SwarmFlow | 下 `agent-studio` 实测，得到 §3 全案 | 已记录，`59 §6.1` 本批加失效标记 |
| ST-2 | 2026-09-26 | 会话键命名：`63 F-4` 记三套 | 本轮发现第 4 套 `conversation_id`（HTTP 边界，非 span 属性）⇒ 归一时点必须在 ingest 入口 | 已登记 §2.2，profile 键归一表待补 |
| ST-3 | 2026-09-26 | `A2APropagationHeaderRegistry` 单 provider 覆盖 | 写为集成断言（启动期打印生效者），并并入 `63 §3.2` 的"静默二选一"同类项 | 已记录 |
| ST-4 | 2026-09-26 | 低码正文明文入 `trace_detail.input/output`，不过我方 OTLP 入口 | 档④掩码须在转换器内另做一遍；不得声称复用 `IngestMaskingPolicy` | 待 `56 §D0.1` 补插入点 |
| ST-5 | 2026-09-26 | `agent-studio/develop` HEAD 比其他仓旧两月，可能与页面"最近更新"不一致 | 施工前重新拉取并对两张表做结构 diff | 挂账 |
| ST-6 | 2026-09-26 | Boot 版本差：对方 Java 栈 Boot 4.0.x（BOM 压降 OTel 1.55），我方 3.5.5 | 本期不引对方 jar；我方若引入 OTel，先做版本仲裁验证 | 挂账（`56` 依赖清单） |
| ST-7 | 2026-09-26 | 我方自己此前一轮（本会话）曾断言"企业观测前端闭源" | `62 §C-2` 已勘误为开源；本文不重复，仅指向 | 已闭合 |
| **ST-8** | 2026-09-26 | **编号撞车**：`62` 文末建议 `00` 新增 **R-13/R-14/R-15**，而本轮 `00 §2` 已把 **R-13 用给低码翻案** | 主人批复批准并**顺延为 R-14/R-15/R-16**，已同批写入 `00 §2`（含"只盖一条键=其余原样入库"、F-1 须等目录新落点、F-2 可立即落 `AGT-016` 三条现行做法） | **✅ 已闭合** |
| **ST-9** | 2026-09-26 | 低码第二条 ingest 通道（§3.5 A/B/C）未定；`60` 低码行前提已变 | 主人批复走 **路线 A** ⇒ `56 §D2` 插入点④ + `§H` 追加 6-9 pd 已落地；**`60` 低码行与 `plan §3` T6 仍待改**，建议与 `65` 的工行版结论并批一次改完（同段不改两遍） | 🟡 部分闭合 |
| **ST-10** | 2026-09-26 | ★**本人取证盲区**：本文初稿据"分支实测无 finance"判定 `agent-solution` 不必下，并把结论写成"仓层面无需新增下载"——但银行件在**别的仓的分支**上：`agent-core-java@finance`（`664cd327`，2026-06-27）与 `agent-runtime-java@icbc_shanghai`（`4261937d`，2026-05-22，含完整手机银行 Agent Java 实现）。我三个 Java 仓都只看默认分支 | 已在 §5.1 加**勘误行**并改结论为"仓层面无需求 / 分支层面必须并取"；分支基线指向 `65 §0`；纪律补一条：**裁决"某仓没有 X"必须同时说明查了哪些分支**（`git ls-remote --heads` 一条命令即可，成本极低） | ✅ 已勘误（由并行 `65` 补全） |
| **ST-11** | 2026-09-26 | ★**分支盲区二次踩坑（比 ST-10 更严重）**：另一 AI 提出"`jiuwenswarm` 的审计/脱敏/可观测栈只在 `dev/enterprise_kub`，dev-stable 内容更少"。逐命令复核见 `00` R-17/R-18：**该仓有两条无共同祖先的代码线**（`jiuwenswarm` 开源线 vs `jiuwenclaw` 企业线，远端 108 分支，`git merge-base` 为空），我们全部取证只用了 `dev-stable` | ① 企业线 `observability/`（后端 618 行 / 前端 5 Tab / **Tempo 转发**）与 `telemetry/audit/detectors/*` 实测入账；② **反证**"dev-stable 埋点更少"不成立（19 文件 7,008 行 vs 26 文件 4,265 行，两边同为 21 条 `METRIC_SPECS`）；③ 本地 dev-stable 落后远端（`f38d72ba1`→`c5f803122`，audit.py 217→240） | 🟡 **事实已闭合；方向待拍板**（见 §8） |
| **ST-12** | 2026-09-26 | `65` 把工行分支配置里的**真实 IP** 抄进设计文档（3 个地址共 10 处：公网段、`100.100.x` 服务地址、内网段）。本仓将来要 push 到 GitCode/GitHub ⇒ 属外泄面 | 已就地掩码（保留端口与分析文字，只遮地址本体）；并复扫 `sk-` 形态 Key 在 docs 内为 **0 处明文**（该文件作者已处理） | ✅ 已处置（另见 §9 M-12） |
| **ST-13** | 2026-09-26 | `62 §3.5` 自报的**我方自身**缺陷 F-3（工具内容 5 路双写）/ F-4（`openjiuwen.*` 60+ 键整体未治理）/ F-5（须把 `jiuwenclaw.*` 纳入"秒"判定）至今无文档接单，`63`/`65` 亦明确"不复述 62 的属性键清单" | 登记并指向 §9 M-10；主人已批复并入 ⇒ 落 `56 §B7` + `§H` 追加 0926-5（+3 pd）+ `§J` **DD-25**；`00 §3` **I-5** 补"同义键全覆盖"。**遗留：T0 用例净增 ≥8 条（80→≥88）测试件待同批更新** | ✅ 已闭合（用例待补） |



---

## 8. ★补记：`jiuwenswarm` 是**两条代码线**（另一 AI 说法复核，0926）

### 8.1 一图看清

| 维度 | 开源线（我们的取证基线） | 企业线（本轮新查） |
|---|---|---|
| 代表分支 | `dev-stable`（远端 `c5f803122`，2026-09-24）/ 我们本地 `f38d72ba1` | `main`（`ce25a7b61`）· `enterprise-0.1.0.beta06_v2`（`668d6f169`）· **`dev/enterprise_kub`（`ea98feca2`，2026-08-28）** |
| 顶层包名 | `jiuwenswarm/` | **`jiuwenclaw/`** |
| 与对方的共同祖先 | — | `git merge-base dev/enterprise_kub <dev-stable HEAD>` **为空 ⇒ 不同源，不是"新旧差"** |
| `telemetry/` 规模 | 19 个 `.py` / **7,008 行**（远端 7,045） | 26 个 `.py` / **4,265 行** |
| `METRIC_SPECS` | **21 条**（逐条数，与 `49`/`59`/`00` 一致） | 21 条（同名族） |
| 审计 | `telemetry/audit.py` 217 行（远端 240）+ `http_audit.py` 160 + `gateway/config/audit/` | 同族 + **`telemetry/audit/detectors/{pii_scanner 66, safety_filter 73, tool_risk 85, base 45}` + `rule_loader 125` + `logger 132`** |
| 独立观测应用 | **无** | **仅 `dev/enterprise_kub` 有**：`observability/` 47 文件 = 后端 `db.py` 103 + `schema.py` 265 + `server.py` 250（**618 行**）+ 前端 5 Tab |
| 前端 Tab | （`agent-runtime@develop` 侧）1 个 `AuditLogTab` | **`Trace` / `TokenUsage` / `AuditLog` / `AuditRules` / `Placeholder`** |
| 链路后端 | Loki（只 logs） | **`server.py` 有 `relay_tempo` ⇒ Tempo 存 trace**，Loki 仍只接 logs。**但注意：该"后端"不自存遥测**——自存表只有 **`audit_rules` 一张**（`schema.py:1-13` 自述 "Single source of truth for the audit_rules table schema + default rules"，经 `openjiuwen_runtime.foundation.db.table_def` 建，MySQL/PostgreSQL 双引擎），trace/token/审计日志全是 `httpx` **反代 Tempo/Loki**（`relay_loki`/`relay_tempo`/`relay_observability`）⇒ 见 `00` **R-17b**：重叠面在前端，不在数据面 |
| 遥测侧脱敏关键词 | 3 个文件命中（`config.py` / `enrichment/callbacks.py` / `runtime.py`） | telemetry 内 **0 命中**（PII 走 detector 路径） |

### 8.2 三条判断

1. **说法中有一半成立**：可配置审计规则 + PII/安全/工具风险检测器 + 独立观测台，确实**只在 `dev/enterprise_kub`**（`main` 和 `beta06_v2` 都没有）。
2. **"dev-stable 内容更少"方向反了**：埋点层 dev-stable 明显更多（7,008 vs 4,265 行）；企业线多的是**上层查询台与规则引擎**，不是插桩。两边指标同为 21 条。
3. **`62 §C-2` / `00 §1` 的"对方前台只查 Loki、无后端、无瀑布"必须降级为限定命题**（已登 **R-17**，并精确化为 **R-17b**）：它只对 `agent-runtime@develop` 那份前端成立。**但"定位被推翻"也不成立**——企业线那个后端**只自存 `audit_rules` 一张表**，trace/token/日志全靠反代 Tempo/Loki，**它没有我方这一层的存储、准入、指纹幂等与拒收台账**。⇒ 正确的对外口径是：**重叠在前端展示面（Trace 列表/详情、Token 用量、审计规则页），差异化在数据与治理面**（`metric_fact` 权威库 + profile 映射 + 台账 + 档④掩码 + system_key 多系统）。这既不过度声称"我们独有能力"，也不被对方一句"我们自己也有 Trace 页"顶回来。

### 8.3 待拍板（方向性，未动任何施工件）

| # | 问题 | 选项 | 影响 |
|---|---|---|---|
| **Q-25** | ~~银行客户实际会拿到哪条线？~~ → **本轮自行复核后大幅收窄**：`jiuwenclaw` 是**旧一代**（0.1.x），`jiuwenswarm@dev-stable` 是**新一代**（0.2.3），且那个观测台**从未合入企业主干**（`enterprise_dev` obs=0）⇒ 现有"载体 = dev-stable 本体"（`59 §2`）**判断成立，不必重做** | 只剩一个确认动作：向客户/对方确认交付物是 **0.2.x 主干**还是 **`dev/enterprise_kub` 那条长寿交付线**（后者会带 0.1.x 埋点 + 自建观测台） | 若答"enterprise_kub"：`00 R-13`（低码翻案）、`64 §8` 与 `59 §2` 载体需按 0.1.x 重核，粗估 +6~10 pd；答"0.2.x"则零额外 |
| **Q-26** | ~~企业线有 Tempo + Trace/Token 页，我方口径怎么定？~~ → **重叠面不成立**（对方主干无 trace 存储、无指标全景、无会话回放；那个台只在一条分支上） | 对外口径按 `00` **R-20** 措辞执行："差异化在存储/准入/治理/台账，展示面亦无重叠（对方主干无自建观测台）" | 只需在 `53` 对外段落加一句限定，无施工项 |
| **Q-27** | 是否把 `dev/enterprise_kub`（0.1.x 交付线）纳入常读取证仓？ | ① 纳入并补一节 0.1.x 埋点差异 ② 不纳入，仅留本文 §8 + `66` 的结论 | 选 ①：+2~3 pd；建议**先不纳入**，等 Q-25 的客户答复 |

---

## 9. ★交叉核对与合并（子代理精读 `62`/`63`/`65`/`66` 后的取舍，0926）

> 方法：三份长文档各派一个只读子代理精读，我只做冲突裁决与实测复验；下表"裁决"只有三种：**采信并落地 / 采信但只留指针（不搬，防重复口径）/ 不采信**。

| # | 来源与观点 | 裁决 | 依据 | 落点 |
|---|---|---|---|---|
| M-1 | `66`：6/7 上游克隆是**浅克隆**（`rev-list --count HEAD`=1）⇒ 浅克隆下 `git merge-base` **必空** | ✅ **采信，并判我自己前一轮的证据无效** | 本轮实测：`jiuwenswarm/.git/shallow` 存在、HEAD 可达 **1** 个提交 ⇒ 我上一轮"`merge-base` 为空 ⇒ 两条无共同祖先的线"是**误证** | `00` **R-18 改写**（判据换成版本号硬证据）+ 新增 **R-19**（副本状态与判据） |
| M-2 | `66`：`jiuwenclaw` → `jiuwenswarm` 是**产品改名/换代**，不是"企业线更新" | ✅ 采信（方向与我上一轮相反） | 逐 ref 实测 `pyproject.toml`：`main` 0.1.5、`beta06_v2` **0.1.10**、`enterprise_dev` **0.1.10** vs `dev-stable` **0.2.3** | `00` R-18 + **R-20** |
| M-3 | `66`：观测前端是 **4 个实页 + 未挂载的 PlaceholderTab**（我写"5 Tab"） | ✅ 采信 | 我数进了 `PlaceholderTab.tsx`；`66` 给出行数（TraceTab 893 / TokenUsage 570 / AuditRules 299） | `00` R-20 ③ |
| M-4 | `66`：`observability/` 与 audit detectors **未合入企业主干** | ✅ 采信 ⇒ **我方定位不改** | 本轮 `git fetch origin enterprise_dev` 后实测 `obs=0 det=0`；`main`/`beta06_v2` 同样为 0 | `00` R-20；`64 §8.3` Q-25~Q-27 全部收窄（载体不重做） |
| M-5 | `65` E-7：L-e 零遥测用"19 关键字 × 全量 `.java` + 词边界"证明，比我 64 §2.1 的广度强 | ✅ 采信为**同向互补** | 判语一致；`65` 未覆盖 `pom.xml:65-67/205-206` 的"有版本声明但零使用"这一维（该维由 64/`66 §2.3` 提供）；`65` 的命中数把 215 个测试文件计入、64 排除，**两者口径不同但结论同为"不产遥测"** | 不重复写；`64 §2.1` 保留，交叉引用 `65 §2.2` |
| M-6 | `65`：`A2APropagationHeaderRegistry` 的三条（唯一 provider / fail-closed / `capture()`）有 javadoc 逐字 | ✅ 采信，`65` 更细 | — | 结论指向 `65 §2`，64 §2.3 不重写 |
| M-7 | `63 §3.1`：Java 侧允许 per-signal 端点覆盖（`OTEL_EXPORTER_OTLP_TRACES_*` 在 WARN 名单）⇒ 三信号须同端点 | ✅ 采信并**落地** | 与本轮新增的 G-OTEL-1 闸门直接互补：原闸门只查"管道存在"，漏了"端点分叉" | **已写进 `56 §F1` 新判据行** |
| M-8 | `63`：Java 侧扩展点 **X-1~X-7** 与改造方案 **M-1/M-2/M-3**（`OtelSdkFactory` final+硬编码两个 SpanProcessor、无 `@ConditionalOnMissingBean`；`LoggingAuditSink` 无覆盖保护；`HttpRequestSpanFilter` 的 `/a2a`、`/v1/*` order=0） | ✅ 采信，但**只留指针不搬** | 属 Java 业务系统接入面，与 T0（`55`/`56`）不同层；搬过来会造出第二份真值 | 施工时读 `63 §3.2`；`56` 不复制 |
| M-9 | `62` 缺陷复核：`62 §1.2/§2.4` 判"低码节点级遥测=空白"失实，因 `agent-core/core/session/tracer/span.py` 就有 `TraceAgentSpan`/`TraceWorkflowSpan` | ✅ **支持我 R-13/`64 §3`** | 子代理独立命中同一文件同一批字段（`source_ids:50`/`component_type:56`/`loop_node_id:58`）⇒ 与我 64 §3.2 逐条一致 | `62` 侧待加限定（属并行文档，本轮不改，仅登记） |
| M-10 | `62`：我方自身缺陷 **F-3（工具内容 5 路双写）/ F-4（`openjiuwen.*` 60+ 键未治理）/ F-5（须把 `jiuwenclaw.*` 纳入"秒"判定）** 至今无人接单 | ✅ 采信，登记挂账 | F-5 与 `60` N4（秒→毫秒一次绑 RUN-004/005）同源，施工时极易漏 | `64 §7` ST-13；是否并入 T0-2 待拍板 |
| M-11 | `62` 的若干数字：C.2 "audit 1,500 + audit_v2 643 = 2,592"；§1.1 "L-c 7,673 行/27 文件"；附录 A "63+ 属性键"；§4.7 "+20~30 pd" | ❌ **不采信其数字** | ①1,500+643=2,143 与 2,592 三数不能同时成立；②实测 `telemetry/` = **19 个 `.py` / 7,008 行**（远端 7,045），7,673 未标基线口径；③实测 `openjiuwen.*` semconv 常量 **62** 条；④分项相加=31 超出自述上界 | 一律以本轮实测值为准；`62` 侧修正属并行文档，待其作者或下次并批 |
| M-12 | `65`：把 `agent-runtime-java@icbc_shanghai` 配置里的**真实 IP 抄进了我们的设计文档**（3 个地址、10 处） | ✅ 属实，**本轮已处置** | `grep -oE '([0-9]{1,3}\.){3}[0-9]{1,3}'` 复扫确认：公网段 1 个、`100.100.x` 服务地址 1 个、内网段 1 个 | 已就地掩码为 `113.xxx.xxx.xxx` / `100.100.xxx.xxx` / `10.10.x.x`（保留端口与分析文字）；`sk-` 形态 Key 复核为 **0 处明文**（`65` 作者已掩码） |

### 9.1 一条纪律（本轮两次踩同一坑后固化）

同一份"对方能力"结论，**仓、分支、版本、克隆深度**四个维度任一没锁，就可能反了方向：本轮 M-1~M-4 连起来是——我先前把**旧一代的长寿交付分支**当成"企业新线"，又用**浅克隆导致的 `merge-base` 空值**当证据。已写入 `00` R-19/R-20；今后引用上游能力一律按「**某仓 @ 某分支 @ 某版本 @ 是否 fetch 过**」四元组落笔。
