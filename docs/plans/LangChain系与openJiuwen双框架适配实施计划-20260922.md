# LangChain 系与 openJiuwen 双框架适配实施计划

**副题**：共同依赖先行 · 载体取舍 · 任务分解与门禁 · 测试完备性硬要求

| 项 | 值 |
|---|---|
| 文档类型 | 实施计划 / 任务分解（`docs/plans/`） |
| 版本 | v1.2 |
| 编制日期 | 2026-09-22（v1.2 修订 2026-09-27） |
| 状态 | **设计已齐；T0/openJiuwen 已有局部实现，二期 LangChain 载体/适配包已有离线契约与锁定 SDK 的局部运行，完整施工和验收未完成**。可行性以 `60` 为准（v1.3 已按**路线 A** 重算低码）；本计划管顺序、门禁和 §12 的任务切片。★v1.2 变更：**§2.2 A-3 / §3 T6 的"是否进一期"由主人 0927 裁决 = 排后（不进一期，二期跟踪）** ⇒ 一期总量扣 **6-9 pd**（138-178 ⇒ **132-169**），二期加 6-9 pd（53-77 ⇒ **59-86**），总计 191-255 不变。低码判定正文见 `60 §2` 低码列与 `60 §10.4` |

> 本文件管施工顺序，不含实现。`55`–`60` 与三套测试件**已经写完**。编码代理开工前读 `00` 和 `60` §0。效果数字与 `60` 冲突时以 `60` 为准。给代理的任务切片在 §12，一次只发一块。

---

## 0. 对主人计划安排的评审结论

| 主人的安排 | 判定 | 依据与调整 |
|---|---|---|
| ①"LangChain 和 openJiuwen 等外部框架**共同依赖的功能点优先完成**，Dify 等作遗留跟踪" | ✅ **采纳，且比预想更硬** | 共同依赖里 **P2 多系统并存**不是"优先"而是**阻断**：`schema.sql` 32 张表 **0 处**租户列，`otel-collector/config-demo.yaml:64-68` 对 `deployment.environment.name` 用 `action: upsert` 强写 `demo`。两套被观测系统并行接入 = 直接互相覆盖、串数。⇒ 列为 T0，不完成不开任何适配任务 |
| ②"做 LangChain 适配：找现成系统 or 自写简易系统 or 直接写信用卡积分商城" | ✅ **采纳为"自写"，且改用 LangGraph 写** | 见 §1.1。外部现成系统三不可控（版本漂移 / 无业务事件 / 不能注入脱敏 canary）；纯 LangChain 拿不到节点级视图。**载体 = 自写的 LangGraph 版信用卡积分商城 Agent + 一个纯 LangChain 最小对照** |
| ③"根据 LangChain 的官方文档、接口描述，完成五大能力适配（AI 洞察后置）" | ⚠️ **范围要加一条硬事实** | LangChain/LangSmith **只产 traces，不产 metrics / logs**。⇒ "指标全景""日志检索"两项**没有数据源**，必须我方自建采集通道（T1），否则这两页全空。这不是适配细节，是决定工作量的结构性缺口 |
| ④"最后做 openJiuwen 适配：基于 stable 建 stable-obs 分支改码，能力好就推回他们 GitCode" | 🔶 **改路线：不建 stable-obs** | `49`/`51` 已核到对方有 `RailManager.import_extension(folder_path)`（可从任意目录装载）+ 官方 `TelemetryProviderExtension` ⇒ **免 fork 即可接入**，改对方代码不是必要手段。建分支只保留两个正当用途：**低码工作流补埋点**（若纳入范围）与**上游贡献**（`49` 的 C1-C12，需合规签核）。另外 stable **自带 e2e 遥测对账脚本**，验证条件比预想好（§1.2） |
| ⑤"openJiuwen 也有低码工作流能力，OTel 支持是否不同、要不要不同适配" | 🔶 **问题问对了：确实不同。但本行结论已作废，以 §3 的 T6 新定性为准** | 实测：openJiuwen 的"低码"是**代码式 SwarmFlow**（无拖拽画布），且**节点/阶段级遥测完全缺失**——`callbacks.py:389-430` 的 13 个回调只覆盖 `LLMCallEvents`/`ToolCallEvents`/`AgentEvents`，`metrics.py:37-77` 的 21 条指标**无任何 workflow 维度**，`workflow_state.py:41-79` 的 `run_id`/`phase`/`node_type` **从未进入遥测**。⇒ 低码要观测就得给上游补埋点，属范围扩张。建议**本期不做，列跟踪项 T6**。<br>🚫 **失效标记（2026-09-27）**：本行的载体判断**作废**——低码的真载体是 `agent-studio`（有拖拽画布），它**零 OTel 但节点级 span 完整**，走自己的 `trace_summary`/`trace_detail` 两张表 ⇒ **接它是 DB 转换器、不是"给上游补埋点"，也不必等 `workflow.updated` 快照**（`00` R-13；取证正文 `70 §4`）。"SwarmFlow 无节点级遥测"这句**仅适用于 jiuwenswarm 内部编排**。T6 已按此重新定性（§3 / §10 A3 / §11 PL-10），**★0927 第二批裁决已闭合："是否进一期" = 不进 ⇒ 路线 A 排二期跟踪（§2.2 A-3 / §3 T6 / §3.2 / §10 A3）** |
| ⑥"测试一定要完备，不能偷懒" | ✅ **落成 §6 的硬要求（Q1-Q8 + ★0927 追加 Q9）+ 用例规模下限** | 明确"不许砍用例换进度"，并把"缺数不得显示为 0"写进准出判据；★Q9 把"第二条不经 OTLP 的 ingest 通道必须单独展开 SEC 组"提成硬要求 |

**顺带修正**：`53 §6.1/§6.2` 原写"LangChain 框架自带 OTel GenAI 语义约定 span""采样默认丢数需改 1.0"——两条都不成立，已按源码实测改写（见 `53 §11 T-12`）。`51 §10` 的形态 α（LangChain 挂 openJiuwen 下）工作量低估且机制误判，已记 `51 §11 MIG-010` 并从本期关键路径摘除。

---

## 1. 载体与路线决定

### 1.1 LangChain 侧载体：自写 LangGraph 版积分商城 Agent

| 方案 | 找现成开源系统 | **自写（选定）** |
|---|---|---|
| 工作量 | 3-5 pd 选型改造，但**不达标概率高** | **6-10 pd** |
| 属性可控 | ❌ 取决于对方代码 | ✅ 属性/事件/维度自己埋，映射表可精准验证 |
| 业务事件 | ❌ 没有我们的事件字典，`WAITING_EXTERNAL` 一片 | ✅ 兑换/积分增减等直接产事件，能验 P4 |
| 脱敏 canary 注入 | ❌ 插不进去 | ✅ 在 prompt/工具返回里定点塞卡号、身份证，直接验 T0 的 P5 |
| 版本漂移 | ❌ 依赖外部仓迭代 | ✅ 锁 `requirements.txt`，进 CI |
| 测试夹具复用 | ❌ 一次性 | ✅ 同一份代码既做适配验证又做回归夹具，可长期复跑 |
| 拓扑覆盖 | ❌ 大多纯链式 | ✅ 可用 LangGraph 一次覆盖四种路径形态（§1.3） |

**决定**：新建 `demo/credit-mall-langchain/`（LangGraph 主版）+ `demo/credit-mall-langchain/variants/plain_chain/`（纯 LangChain 对照版）。**双模运行**：
- `FAKE_LLM=1` → 用 LangChain 官方 fake（确定性、可离线、CI 必跑）；
- `FAKE_LLM=0` → 真模型（验 token 用量、时延分布、并发丢样）。
> ⚠️ 已登记风险 PL-1：**fake LLM 可能不产 `usage_metadata`** ⇒ 真模型轨是必须项不是可选项。

### 1.2 openJiuwen 侧载体：直接用 dev-stable，不建分支

| 实测事实 | 对计划的意义 |
|---|---|
| `pyproject.toml:135-147` 有 8 个 console scripts；最短路径 `jiuwenswarm-init` → `jiuwenswarm chat "..."`（`docs/en/Quickstart.md:45-48,98`） | 载体可跑，**不必自建业务 Agent**（与 `51 §1.2 X1` 的"只迁观测"范围一致） |
| 必填 `MODEL_NAME/API_BASE/API_KEY/MODEL_PROVIDER` 四项；DB 默认 sqlite 无需外部实例；gateway 进程必需 | 环境清单可直接写进测试方案 §2；`jiuwenbox` 是 Linux+bubblewrap 沙箱服务，**排除**出载体 |
| **遥测默认关闭**（`telemetry/config.py:15` `enabled=False`，exporter 默认 `none`） | 所有用例的前置都含"显式开 `OTEL_ENABLED=true` + `OTEL_TRACES_EXPORTER=otlp`"；漏设会得到"无数据"而非报错 |
| **对方仓自带** `scripts/e2e_telemetry_trace.py`（驱动 Gateway WS、封 OTLP JSON 证据、**硬编码 21 个期望指标**与禁用 span 名单）、`tests/system_tests/verify_telemetry_e2e.py`、`deploy/observability/docker-compose.yml`（Collector→Langfuse） | 🎁 **现成的双端对账基准**：把 Langfuse 出口换成我方 collector，用同一份"期望 21 指标"清单做数值对账，我方对账脚本不必从零设计（T4 省 3-5 pd） |

### 1.3 ★ LangGraph vs LangChain 的适配差异（回答主人第 1 问）

**结论：trace 通路完全共用（同一 exporter），差异集中在"节点语义"和"拓扑来源"两件事上。"LangGraph 支持动态路径图、LangChain 不支持"这句话——一半对，一半错。**

| 维度 | 纯 LangChain | LangGraph | 适配影响 |
|---|---|---|---|
| OTel 插桩机制 | `langsmith[otel]` 的 exporter | **同一个**（`langgraph 1.2.9` 全包 **0 处** `opentelemetry`；节点 run 经 LangChain callback 产生，`langgraph/pregel/_algo.py:712,899,1066,1207`；导出挂同一个 `LangSmithClient`，`langsmith/client.py:1220,2533`） | ✅ **不需要第二套采集管线**；`53 §6.2` 的 L-1~L-10 一次覆盖两者 |
| 信号种类 | traces only | traces only | ❗指标与日志仍要我方自建（与纯 LangChain 同） |
| 节点级语义 | ❌ 无 step/node 概念，只有 run 树嵌套 | ✅ 五个键进 metadata：`langgraph_step`/`langgraph_node`/`langgraph_triggers`/`langgraph_path`/`langgraph_checkpoint_ns`（构造点 `_algo.py:655-659,848-852,1007-1011,1156-1160`），导出为 `langsmith.metadata.langgraph_*`（`_otel_exporter.py:605-612`） | 映射表**新增 5 个键**即得"节点级视图"（我方 L1 层的落点） |
| **动态路径：走了哪些节点** | ❌ | ✅ `langgraph_step` + `langgraph_node` ⇒ "第 N 步执行了哪个节点" | 可还原节点序列 |
| **动态路径：走了哪条边** | ❌ | 🔶 **不对称**：`Send`/`Command` 的 PUSH 任务路径内嵌生产者路径（`_loop.py:559`、`_algo.py:846,1005`）⇒ 真实动态边可还原；但**普通边与条件边（PULL）路径只有 `(PULL, node_name)`，不含源节点**，`langgraph_triggers` 只有 `branch:to:<目标>`（`langgraph/graph/state.py:97` `_CHANNEL_BRANCH_TO`）⇒ **推不出"从哪个节点来"** | ❗**这一半是假的：光靠 trace 还原不出完整动态路径图** |
| 静态拓扑（候选边全集） | ❌ 无图概念 | ✅ 一等 API：`Pregel.get_graph(config, xray=True).to_json()`（`main.py:845`；`Graph.to_json` 的 `Edge.conditional` 标条件边，`langchain_core/runnables/graph.py:266,288`）；Server 部署走 `GET /assistants/{id}/graph` 与 `/subgraphs/{ns}` | 🔴 **必须新增一类拓扑来源**：拓扑骨架（静态 API）⊕ 实测节点序列（trace）拼合，缺一不可 |
| 拓扑精度 | — | ⚠️ 官方明示：条件边若不写 `path_map`/返回类型标注，可视化会**过近似**为"可到任意节点"（`add_conditional_edges` 文档） | Demo 编码规范强制写 `path_map`；否则路径图验收不通过 |
| HITL 中断/恢复 | — | 恢复是**新根 run ⇒ 新 trace_id**（`run_trees.py:369-373`）；跨 run 稳定 join key = `(thread_id, checkpoint_ns, task_id)`（`_config.py:450-459` 的 `_PROPAGATE_TO_METADATA`；`task_id` 由 checkpoint+ns+step+name+triggers 确定性 xxhash，`_algo.py:616-620`） | ✅ 正面对齐我方 `SessionEvent` 的 `graph_run_id` + `resume_of_graph_run_id`（`51 §4.3` 15 字段契约）——**用 join key 串，而不是指望 trace 连续** |
| 子图嵌套 | — | span parent 可用但**依赖进程内注册表且有 stale 回收**（`_otel_exporter.py:369-380,477-518`）；更稳的层级是 `checkpoint_ns` 的 `\|` 分层（`_constants.py:87`） | 层级判定优先信 `checkpoint_ns`，span parent 只作辅证 |
| 同超步并发先后 | — | `dotted_order` 存在但 **OTel 出站不导出**（exporter 内 0 命中） | ⚠️ 并发节点先后不可判定 → UI 不得画成有向串行（否则是造假） |
| 额外信号 | — | **LangGraph Server 自带独立指标**：`langgraph_api/metrics_otlp.py`（`SERVICE_NAME=lsd_langgraph_api`、前缀 `lg_api_`）+ `GET /metrics`（Prometheus 文本）；含 `run_success_counter`/`run_execution_latency`/`num_pending_runs`/worker 池等 | 属**基础设施类指标、无 token 无节点语义** → 可接进我方 collector（prometheus receiver 或 OTLP），但不得与业务指标混算 |

**一句话答主人**：LangGraph 相对 LangChain **不需要新采集管线、只需要"映射表 +5 个键 + 新增一个拓扑来源 API"**；它的动态路径能力是"**能还原走过哪些节点、还原不出条件边从哪来**"，所以我们的三级路径图必须"静态图骨架 ⊕ trace 实测节点"两路合流。纯 LangChain 则连节点级都拿不到，L1 视图只能标 `NOT_IMPLEMENTED`。

**计划后果**：载体选 LangGraph 写（一次覆盖 顺序 / 条件分支 / Send 扇出 / interrupt HITL / 子图 五种路径形态），纯 LangChain 只留最小对照版。

---

## 2. T0：共同依赖功能点（不完成不开任何适配）

| # | 增强（沿用 `53` 编号） | 为什么是两框架的共同前置 | pd |
|---|---|---|---|
| **P2** | 多系统并存：关键表加 `system_key`、collector `environment` 的 `upsert`→`insert`、前端系统切换与权限隔离 | LangChain Demo 与 openJiuwen 同时接入我方一个平台；不做则数据互覆 | 12-18 |
| **P3** | 指标准入断言：`metric_id NOT NULL` + 未映射计数 `obs.metric.unmapped.count`（`OtlpParserService:715` 现状允许静默入库） | 两框架都会产我方目录里没有的指标名；不做则"有数没治理" | 4-6 |
| **P1** | 语义映射配置化：`semantic-mapping/<platform>.yaml`，按 `service.name` 选表（现状硬编码在 `resolveMetricId:838-892` + `STANDARD_TAG_ALIASES:39-43`） | 两张映射表（langchain / openjiuwen）+ 未来 Dify，机制必须共用 | 8-12 |
| **P5** | 脱敏到值级 + **事件级** + 入库前（现状：键名 allow-list；`span.getEvents()` 经 `:503` 折叠进 `spans.attributes` 后无脱敏也无读者） | LangChain **默认全采正文**（`LANGSMITH_HIDE_INPUTS/OUTPUTS` 默认 false）；openJiuwen 内容双写逃逸。两框架同时把 P5 顶成硬门 | 10-14 |

**T0 合计（基础四项 P1/P2/P3/P5）34-50 pd；★0926 追加五项后 = 47-67 pd（见 §2.2）。★0927 分期：追加项 A-3（低码路线 A，6-9 pd）经主人裁决排二期 ⇒ 一期只做到 **41-58 pd**，T0 全口径 47-67 pd 不变（移出去的位置见 §3.2）。** 依赖关系：P2/P3/P5 可并行；P1 是 P3 的落点（映射表外置后才谈得上"未映射计数"归位）。

### 2.1 顺序改为 openJiuwen 优先后的两条防护（本期必做，成本 +0）

一期由 openJiuwen 打头 ⇒ 抽象只会被一个框架验证。为免二期返工，T0 交付时同时满足：

| # | 防护 | 具体要求 | 验收 |
|---|---|---|---|
| **P1-a** | **映射表 schema 防绑定** | 表结构不得只为 openJiuwen 形状设计，必须预留两类 LangChain 已知怪癖：① **来源命名空间**——支持"多对一别名 + 前缀剥离"（`langsmith.metadata.*` / `gen_ai.*` 都要能归一到同一逻辑键）；② **值格式声明**——映射项要能标注"该属性的值是 JSON / Python repr / 标量"，因为 `langgraph_triggers`、`langgraph_path` 出站是 `"('__pregel_pull__','node_a')"` 这种 **Python repr 字符串，`json.loads` 会直接失败** | 用 `semantic-mapping/langchain.yaml` 的**草稿**（不实现采集）过一遍 schema 校验：能表达上述两项即通过 |
| **P12** | **拓扑/快照合流（本期只出接口与表结构）** | 定义"外部图定义 / 运行时快照 → 我方三级路径图骨架"的统一入口与表结构。两个未来消费方：**LangGraph** `Pregel.get_graph(xray=True).to_json()`（或 Server `GET /assistants/{id}/graph`）；**openJiuwen 低码** ~~的 `command.workflows` / `workflow.updated` 快照（T6）~~ ★0927 改口径：低码的拓扑来源改为**路线 A 读 `trace_detail` 的 `source_ids` + `component_*` + `loop_node_id`**（`00` R-13 / `60 §10.4` ③），"对方补 `workflow.updated` 快照"**降级为可选增强、不再是前置**。本期**不实现任一采集**，只落接口 | 接口评审通过；`51 §4` 的 `graph_run_id`/`resume_of_graph_run_id` 与之不冲突 |
| **P13** | **非原生指标来源的补齐通道（本期只出接口）** | 定义"我方在采集侧产 OTLP metrics"的规范（instrument 命名、temporality、身份标签、与 `metric-catalog` 对齐方式），供 LangChain recorder（T1）、Dify/AgentArts 拉取适配器复用。本期不实现 | openJiuwen 的 21 条 `METRIC_SPECS` 映射先按此规范登记（它在 P3 就要用），即天然验证 |

⚠️ 排期约束：P2 含"前端系统切换器 + 权限隔离"，会碰到主人**在飞的 RBAC 文件**（`frontend/src/security/*`、`routeManifest.jsx`、`permissionModel.js`）⇒ **T0 拆两段**：T0-a 后端（schema/查询/collector，无冲突）先做；T0-b 前端切换器与权限等 RBAC 闭环后再做（`54 §4.0` G-SEC）。

### 2.2 ★T0 追加交付项（2026-09-26 主人批复；工作量取 `56 §H` 的"追加 0926-1~5"实测值）

| # | 追加项 | 为什么进 T0（不做会怎样） | 详设落点 | pd |
|---|---|---|---|---|
| **A-1** | **G-OTEL-1 部署闸门**：客户侧（openJiuwen 企业版）Collector 只配 `logs` 管道 ⇒ traces/metrics **静默消失**（不报错、不重试、不告警） | 现场必然被误判成"我方平台没有链路/没有指标"。闸门三条判据：**管道存在性**（`otelcol-contrib validate` + ConfigMap grep 双查）、**三信号 effective endpoint 必须同一处**（防只配 `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT` 的端点分叉）、**端到端探针才算过**（只看配置文件不算）；不接管时相关能力标 `NOT_IMPLEMENTED` 不得空值（I-4）。附一份可替换完整 YAML | `56 §F1` / DD-21 | **1.5** |
| **A-2** | **时钟自检**：负耗时 / 子 span 越出父区间的入库检测 | openJiuwen 七仓**没有任何一方负责 NTP**（审计 SDK 明写"不消费"）。不检测 ⇒ 时延聚合被负数污染且无人能解释；就地修正（取绝对值 / clamp 0）⇒ 用假时间掩盖假数据。**只记台账 `CLOCK_SKEW_NEGATIVE_DURATION` / `CLOCK_SKEW_OUT_OF_ORDER`（复用 `obs_metric_rejection`），原始时间戳不改写**（**I-8**）；负耗时不进时延聚合分子，但"被剔除条数"必须可见 | `56 §E4` / DD-22 / `00` I-8 | **2-3** |
| **A-3** | **低码通道路线 A（表读取器）**：`LowCodeTraceIngestService` 按游标读 `agent-studio` 的 `trace_summary`/`trace_detail` 转 span + 指标投影 —— **★0927 裁决：排后，不进一期，二期跟踪** | 低码**零 OTel** 但节点级 span 完整，走它自己的 DB ⇒ 接它是 **DB 转换器，不是 OTel 映射**，不必等对方补 `workflow.updated` 快照（`00` R-13 已作废旧判断，见 `70 §4`；可行性判定已回填 `60 §2` 低码列与 `60 §10.4`）。出口**强制复用同一个 `IngestMaskingPolicy`**（该通道不经 L-c 的 ①②③ 任何一处，直接接就是明文入库）；`trace_summary.mode` ∈ {0 调试运行, 1 发布运行, 2 节点调试} ⇒ **只放 `mode==1` 进生产口径**（**I-7**）；`space_id`→`system_code` 映射 | `56 §D2` 插入点④ / DD-23 | **6-9**（**从一期量里移出、计入二期**；`56 §H` 追加 0926-3 实测值，不含用例展开） |
| **A-4** | **`upstream_system_code` 列 + 判定链第 2 步** | 显式 `system_code` 排在 `service.name` **之前**；**带了不认识的编号 ⇒ 落 `UNKNOWN` + 台账 `UNREGISTERED_SYSTEM`，禁止回退猜**（I-1 的反例）。含种子改显式列清单 | `56 §A1`/`§A2` / DD-20（含在 T0-1） | **+0.5** |
| **A-5** | **`56 §B7`：同义键展开与单位判定**（`62` 自报的我方缺陷 F-3/F-4/F-5，此前无文档接单） | 工具内容同义键必须按"键 × 规则"笛卡尔积展开、**整组覆盖否则启动失败**（只盖一条 = 其余原样入库）；`openjiuwen.*` 62 键三档归类（掩码 / **丢弃** / 保留，`subagent.sub_agent_url` 走丢弃非掩码）；`jiuwenclaw.*` 纳入 ×1000 秒→毫秒判定，**漏则该族时延静默虚高 1000 倍** | `56 §B7` / DD-25 | **+3** |

**追加合计 +13~17 pd** ⇒ **T0 = 47-67 pd**（基础 34-50 + 追加 13~17；`56 §H` 逐条实测：1.5 + 2-3 + 6-9 + 0.5 + 3）。依赖关系：A-1/A-4 不依赖 profile 改造，可与 T0-1 并行；A-2 与 T0-4 的 `§D2` 插入点① 同一批遍历，不额外扫一遍；A-3 依赖 A-4（`space_id` 派生值进判定链第 2 步）与 T0-4（`IngestMaskingPolicy`）；A-5 属 T0-2 的 profile 结构扩展。**★A-3 分期已裁决（0927 主人「低码路线 A 优先级可以排后」）：不进一期，与 T1-T4 一起排在二期**（见 §10 A3 已闭合）。⇒ 一期 T0 只做 A-1/A-2/A-4/A-5 = **+7~8 pd**（1.5 + 2-3 + 0.5 + 3）⇒ **一期 T0 41-58 pd**；T0 全口径仍 47-67 pd（= 一期 41-58 + A-3 的 6-9）。**同一份 6-9 pd 就是原 T6 的工作量，不得在 T0 与 T6、一期与二期两处各算一遍**（跨期只做"搬家"，不做"加倍"）。

---

## 3. 工作分解（WBS）

| 阶段 | 任务卡 | 产出 | 依赖 | pd |
|---|---|---|---|---|
| **T0** | 共同增强（§2 + §2.2）：T0-a 后端 + **T0-c 共享呈现** + **★0926 追加 5 项（A-1~A-5）** | `55`/`56` 落地。T0-c：`normalizeSpanKind`、`gen_ai.usage.*`、输入 JSON、时长秒→毫秒与 recording rule 绑定。追加项：G-OTEL-1 闸门 / 时钟自检 / ~~低码路线 A~~（★0927 移到 T6 二期）/ `upstream_system_code` / `§B7` 同义键与单位判定 | 无（起点） | **47-67 全口径**（基础 34-50 + 追加 13-17；T0-c 含在基础量级内，不另加一截人天）。**★0927 分期：一期 = 41-58**（A-3 的 6-9 pd 移出 ⇒ 见 T6 与 §3.2） |
| **T5** | openJiuwen 高码适配（承接 `51`/`52`/`59`） | 扩展包 `bank_obs` + collector + `openjiuwen-v1.yaml`（禁止 `60` §0 N2/N8 的三行旧映射） | **T0-a 与 T0-c** | **62-70** |
| **T1** | LangChain 系采集适配器包 `adapters/langchain-py/` | ①**指标 recorder**（`BaseCallbackHandler`：`on_chat_model_start`/`on_llm_end`/`on_tool_start` → OTLP metrics，命名对齐 `metric-catalog`）；②**Session 事件生产者**（snake_case 15 字段 + 落盘重试 + DEAD，照 `52 §A2`）；③**拓扑采集器**（`get_graph(xray=True).to_json()` → 我方图定义；Server 模式改 `GET /assistants/{id}/graph`）；④日志通道（OTel log provider 或从 `exception` event 派生并标 `WAITING_SOURCE`） | T0（P1/P3） | **12-18** |
| **T2** | 验证载体 Demo | `demo/credit-mall-langchain/`（LangGraph：条件边 + Send 扇出 + interrupt HITL + 子图，强制写 `path_map`）+ `variants/plain_chain/` 对照 + fake/真模型双模 + 注入用脱敏 canary | 可与 T1 并行 | **6-10** |
| **T3** | 中台侧 LangChain 适配 | `semantic-mapping/langchain-v1.yaml`；拓扑两路合流；TTFT 显示不可得。kind / token / JSON / 单位换算**已经在 T0-c 做完，这里只加 LangGraph 五键，不重做** | T0/T1/T2 | **10-14** |
| **T4** | LangChain 系测试 | 测试方案与 **140** 条用例已在 `docs/tests/observability/LangChain与LangGraph适配-*`。本阶段是执行与返工，不是再写一套用例 | T3 | **25-35** |
| **T6** | openJiuwen 低码（`agent-studio`）接入 —— **★2026-09-27 重新定性：从"纯跟踪项"改为可排期项；同日第二批裁决：排二期，不进一期** | ~~原稿："低码 = 代码式 SwarmFlow，要观测必须订阅 `command.workflows`/`workflow.updated` 快照补 span + 补 workflow 级指标 ⇒ 要改上游采集，本期不施工"~~ **该判断已作废**（`00` R-13，取证正文见 `70 §4`）：低码真载体是 `agent-studio`，**零 OTel 但节点级 span 完整**，落在它自己的 `trace_summary`/`trace_detail` 两张表里 ⇒ **我方走路线 A 表读取器即可，不改对方一行代码**。现定义 = `LowCodeTraceIngestService` 按 `trace_summary.id` 游标增量读 `trace_detail` → 我方 span + 指标投影；出口强制复用同一个 `IngestMaskingPolicy`（I-5）、`mode==1` 闸门（I-7）、`space_id`→`system_code`（判定链第 2 步）。**可行性判定已回填 `60` v1.3**：低码的瀑布 / 结构树 / 会话回放 / 动态路径图 / workflow 维指标 = **可得（经路线 A）**，一期呈现一律 **`NOT_IMPLEMENTED`**（技术上可得、通道未建，禁 0 与空值 I-4，`60 §10.4`） | 依赖 T0-4（掩码实现）+ §2.2 A-4（判定链）；**★0927 已裁决：不进一期、二期跟踪 ⇒ §10 A3 闭合**（`60 §14` C4 同步回填） | **6-9**（**= §2.2 的 A-3。★0927：已从一期 T0 的 +13~17 中移出、在二期入账，全期仍只算一次；扣减见 §3.2**） |
| **T7** | openJiuwen 测试 | 已有 **99** 条用例 + 双系统回归 + 对方 21 指标对账。**不依赖 T4** | T0 + T5 | **29-41** |
| **T8** | 遗留跟踪（Dify / AgentArts / LangChain4j） | 只登记不施工：按 `53 §6.4/§6.5` 清单，每平台一条 PoC 七判据待办 | — | 0（跟踪） |

### 3.1 工作量去重（重要）

`52 §E` 原估 70-78 pd，其中 **`52 §B2`（准入断言 = P3）与 `52 §B3`（attributes 扩容 + events 分列 = P9 + P5 的一部分）已被 T0 吸收** ⇒ T5 增量取 **62-70 pd**，避免两框架各算一遍。

**★2026-09-27 追加一条同类去重（同日第二批裁决改的是它落在哪一期）**：**T6（低码路线 A）的 6-9 pd 与 §2.2 的 A-3 是同一份工作**，全期只计一次 ⇒ 0927 裁决排后 = **从一期 T0 的追加量搬到二期 T6**，不是加一份也不是删一份（`56 §H` 的 T0 全口径 47-67 仍含它，§3.2 的分期行按"一期不含 A-3"扣减）。原稿 T6 写"8-14（暂不计入）"正是因为它是范围外跟踪项，改定性后必须以"同一份、只搬期次"方式入账。

### 3.2 合计与分期

| 口径 | pd | 人月 |
|---|---|---|
| T0（共同增强 P1/P2/P3/P5 **+ ★0926 追加 A-1~A-5**） | **47-67**（基础 34-50 + 追加 13-17）**全口径**；★0927 一期口径 **41-58**（A-3 低码路线 A 的 6-9 移到二期） | 2.4-3.4 |
| T1-T4（LangChain / LangGraph 全链，含 ≥120 条用例） | 53-77 | 2.6-3.8 |
| T5+T7（openJiuwen 全链，去重后，含 99 条用例 + 增量） | 91-111 | 4.5-5.5 |
| **一期 = T0 + openJiuwen − 路线 A**（2026-09-22 主人定 openJiuwen 优先；★2026-09-27 主人再定 **低码路线 A 排后**） | **132-169**（= 41-58 + 91-111；**从含 A-3 的 138-178 扣掉 6-9 pd，扣的就是 §2.2 A-3 / T6 那一份**） | 5.3-6.8 |
| **二期 = T1-T4 + T6（★0927 路线 A 排入二期）** | **59-86**（= LangChain/LangGraph 53-77 **+ 低码路线 A 6-9**） | 3.0-4.3 |
| **总计（★0927 措辞二次修正：T6 = A-3 已从一期移到二期 ⇒ 本行仍含低码路线 A，只是账记在二期）** | **191-255**（= 一期 132-169 + 二期 59-86，与排后前完全相同 ⇒ 排后只改期次分布，不改总量） | **≈9.6-12.8** |
| ~~加 T6 低码（暂不计入，需 A3 拍板）186-252~~ | **作废**：T6 已改定性为我方路线 A，且 ★0927 已裁决 **排二期** ⇒ 它的 6-9 pd **只在"二期"这一行出现一次**，一期与总计都不另加 ⇒ 总计仍 191-255 | — |

> **数字口径**：基础 34-50 与追加 13~17 都取自 `56 §H`（追加项逐行实测 1.5 / 2-3 / 6-9 / +0.5 / +3）；**★0927 起：一期 = （T0 − A-3）+ T5 + T7 = 41-58 + 91-111 = 132-169**；二期 = T1-T4 + T6 = 53-77 + 6-9 = **59-86**；总计 = 一期 + 二期 = 191-255（排后前后同一算法，未另起口径）。原"一期 125-161 / 总计 178-238"是**追加前的基数**，已上修，只留作历史。**人月列沿用原表各行自身的换算**（T0 与总计按 20 pd/月、一期行按 25 pd/月 ⇒ 三行不能互相相加，属历史遗留不一致，本轮不重算换算基准，只保证 pd 列可核；★0927 一期/二期两行的人月按同一 25 pd/月折算，与上一轮 138-178 → 5.5-7.1 的系数一致）。

> **顺序变更的影响评估（2026-09-22）**：DEMO 节奏改为 openJiuwen 优先。核对结论是**总量不变、一期变重 38 pd**，且 T0 四项内容不因顺序改变；启动成本反而更低（`51`/`52`+97 用例已可施工，对方自带 21 指标 e2e 清单可直接当 P3 的标准答案）。**唯一实质损失**是 P13"指标补齐通道"与 P12"拓扑/快照合流"两项通用能力从一期推到二期 ⇒ Dify / AgentArts / LangChain 的接入成本要到二期才下降。为把这项损失归零，一期追加两条防护：
> ① **P1 映射表 schema 防绑定**——不得只为 openJiuwen 形状设计，必须预留 LangChain 的两个已知怪癖：*来源命名空间*（`langsmith.metadata.*` 需"多对一别名 + 前缀剥离"）与*非 JSON 序列化值*（`langgraph_triggers` 落成 Python repr `"('__pregel_pull__','node_a')"`，不可 `json.loads`）；
> ② **P12/P13 在本期只出接口与表结构、不实现**，登记为平台通用增强，避免二期补加时二次改内核。
>
> 注：本文原表述"反向排序会让通用能力被单一框架绑住"含混，准确说法是"**只被一个框架验证过的抽象，会不自觉地写成那个框架的形状**"——解法是上面两条防护，不是排序本身。

---

## 4. 五大能力 × 三形态适配矩阵

✅=现成可用 🔶=需我方补通道 ⛔=本期不可得（必须标 `NOT_IMPLEMENTED`/`WAITING_*`，**禁止显示 0**）

| 能力 | LangChain（纯链） | LangGraph | openJiuwen 高码 | openJiuwen 低码（T6 · ★v1.2 按 `60` v1.3 路线 A 重算） |
|---|---|---|---|---|
| ①总览大屏 | 🔶 recorder **加** recording rule 与秒→毫秒后，确定可亮 REL-016 | 🔶 同左 | 🔶 确定可亮 **1/13（REL-016）**；REL-005 / RUN-024 / RUN-004 有条件。`50` 的 8/19 **作废**（`60` §3） | 🔶 技术上可得（经路线 A 投影），**一期通道未建 ⇒ 呈现 `NOT_IMPLEMENTED`**；左列 REL-016 那条不外推到零 OTel 的低码 |
| ②指标全景 | 🔶 recorder + 目录子集；TTFT 不承诺 | 🔶 同左 | 🔶 21 条按 `59` §4.1 现行 YAML，不是 `51` §4.2 旧表 | 🔶 **原 ⛔"无 workflow 级指标"作废**：workflow/node 维目录项经路线 A 投影**可得**（`trace_summary` 的 duration/status/token + `trace_detail` 节点态）；一期 `NOT_IMPLEMENTED`、不计支持数，且须过 I-7 `mode==1` 闸门 |
| ③会话回放 | 🔶 Session 生产者。禁止用 `langsmith.trace.session_id` 当业务会话 | 🔶 同左，HITL 用 `(thread_id, checkpoint_ns, task_id)` | 🔶 `bank_obs` 会话 sink，15 字段见 `51` §4.3 | 🔶 **原 🔶"看不到工作流节点阶段"作废**：节点轮次 + `input`/`output` 正文 + `status=interrupted`/`running` 都在它自己库里 ⇒ 经路线 A **可得**；一期 `NOT_IMPLEMENTED`。⚠️ 正文走第二条通道，掩码在转换器出口重做（`60 §10.4` ②） |
| ④链路追踪 | 🔶 trace 在，瀑布要等 T0-c 的 kind 判定；**无路径图** | 🔶 同左 + 5 键 + 拓扑两路合流 | 🔶 父子树可以；工具/Agent 要等 kind 判定；**无条件边路径图** | 🔶 **原 🔶"无节点 span"作废**：`trace_detail` 的 `span_id`/`parent_span_id`/`span_type` + 微秒时间戳 ⇒ 结构树与瀑布节点条**可得**；拓扑用 `source_ids` + `component_*` + `loop_node_id`，**不必等 `workflow.updated` 快照**；一期 `NOT_IMPLEMENTED`，二期落地时转换器必须写我方可认的 kind |
| ⑤日志检索 | ⛔→🔶 无 OTLP logs，需 T1 ④ 或从 exception event 派生 | ⛔→🔶 同左；Server 模式可接 `lg_api_*`（基础设施类，单列不计业务指标） | ✅ 三信号含 logs | ⛔ **`agent-studio` 实测零 OTel ⇒ 无原生 OTLP logs**，`60` v1.2 的"同左（可落地）"作废；路线 A 只投影 span 与指标，不产日志 ⇒ 该格是**低码在通道建成之后仍缺**的一项，标 `WAITING_SOURCE`（与"通道未建 = `NOT_IMPLEMENTED`"区分） |
| ⑥AI 洞察（后置） | 依赖 ①②⑤，最后做 | 同左 | `51` 未纳入本期 | — |
| 首 token 时延 | ⛔ 不承诺（`new_token` 过滤沿用计划书，未在 `60` 重读 exporter） | ⛔ 同左 | 🔶 直方图单位是**秒**，规则按毫秒；span 上的首 token 标记是布尔。规则和单位改完才亮，不得写成已经可亮 | ✅ 不单独承诺 |
| 并发节点先后 | ⛔ `dotted_order` 不出站 | ⛔ 同左 | ✅ span 树 | — |

> ★v1.2（2026-09-27）：**本表低码列已按 `60` v1.3 的路线 A 重算并与之并批改完**（`70 §8.2` `BK-03` 由此闭合）——该列的 🔶/⛔ 从"技术上不可得"改为"**技术上可得、一期通道未建**"，一期呈现一律 `NOT_IMPLEMENTED`（唯 ⑤日志检索是上游确无此信号 = `WAITING_SOURCE`）。词汇分工见 `60 §2` 图例。**效果判断仍以 `60` 为准，本表只作索引**。

---

## 5. 文档交付清单与顺序

| 序 | 文档 | 路径 | 覆盖任务 |
|---|---|---|---|
| 1 | `55-观测台多系统并存与语义映射配置化-总体设计-0922.md` | `docs/specs/observability/design/` | T0（P1/P2/P3/P5） |
| 2 | `56-…-开发详细设计-0922.md` | 同上 | T0 代码级 |
| 3 | `57-LangChain与LangGraph业务系统适配-总体设计-0922.md` | 同上 | T1/T2/T3 |
| 4 | `58-LangChain与LangGraph业务系统适配-开发详细设计-0922.md` | 同上 | T1/T2/T3 代码级（含 callback recorder、拓扑采集器、映射表键清单） |
| 5 | `59-openJiuwen适配增量-验证载体与低码跟踪-总体设计-0922.md` | 同上 | T5 前置事实 + T6 跟踪（主体仍引 `51`/`52`，不重做）。★0927：T6 已重定性为**路线 A**，可行性判定正文在 `60 §2` 低码列与 `60 §10.4`，`59 §6` 的三条上游改造不再成立 |
| 6 | `多系统并存与映射配置化-测试方案 / 测试用例-0922.md` | `docs/tests/observability/` | T0，用例下限 ≥60；**现 133 条 / 16 组**（2026-09-26 随 `56 §B7` 增 TC-KEY 10 条；2026-09-27 随 §2.2 追加项与 I-7/I-8 增 TC-CODE 9 · TC-MODE 8 · TC-SKEW 8 · TC-LCSEC 8 · TC-GATE 9 · KEY-11 1） |
| 7 | `LangChain与LangGraph适配-测试方案 / 测试用例-0922.md` | 同上 | T4，用例下限 **≥120** |
| 8 | openJiuwen 测试件**增量补丁**（P2 双系统并存回归 + e2e 对账复用） | 追加到既有两份 | T7 |

`55`–`60` 与 T0、openJiuwen、LangChain 三套测试件**已交付**。上表是索引，不是「还没写、等拍板再写」。编码从 T0-a 开始，不要再生成平行设计。

LangChain 测试用例现为 **140** 条（原稿 137，审核补 MET-15、TRC-13、TRC-14）。

---

## 6. 测试完备性硬要求（回应"不能偷懒"）

| # | 硬要求 | 判据 |
|---|---|---|
| Q1 | **三信号 × 五能力覆盖矩阵** | 每个来源（LangChain / LangGraph / openJiuwen）× 每个信号 × 每个能力都要有用例或显式"不可得"结论；空格 = 设计缺陷不是测试缺陷 |
| Q2 | **档④ 双向** | 身份证、手机号、银行卡、密钥必须掩码。会话正文保留。**姓名、地址不掩**（客户未提需）。只测「没漏明文」会把正文删光，判失败 |
| Q3 | **指标准入零容忍** | `metric_id IS NULL` 入库数 = 0；未映射计数与预期清单逐条对上 |
| Q4 | **双端数值对账** | 我方 `metric_fact` 与来源侧（LangChain recorder / openJiuwen 自带 21 指标 e2e 清单）**逐指标数值比对，容差 0**；时延类允许分位算法差异但须给出偏差上界 |
| Q5 | **幂等 / 乱序 / 毒消息** | 同 `event_id` 重发不重算；序号乱序可重放；非法结构进 quarantine 且不阻塞主流程 |
| Q6 | **HITL 与 resume 串联** | 中断-恢复必须能用 `(thread_id, checkpoint_ns, task_id)` 回到同一次业务会话（LangGraph）；openJiuwen 侧对应 `51` 的 `graph_run_id` 双路取根 span |
| Q7 | **拓扑正确性** | 静态骨架 ⊕ 实测节点拼合后的路径图，与 Demo 内建的四/五种路径形态**逐条对照**（条件分支真实走向、Send 扇出、子图层级按 `checkpoint_ns` 判）；并发先后不可判定处**必须显示为并行/未知，不得画成串行** |
| Q8 | **存量回归与不可得标注** | 我方 96 条目录在双系统并存下不受损；`NOT_IMPLEMENTED`/`WAITING_*` 不得渲染为 0 或空值伪装；前端构建与既有 E2E 全绿 |
| **Q9** | ★2026-09-27 新增：**第二条 ingest 通道不得免测** | 任何**不经 OTLP 的第二条 ingest 通道**（当前唯一实例 = 低码 `agent-studio` 表读取器 `LowCodeTraceIngestService`，`56 §D2` 插入点④）**必须单独展开一整组 SEC 用例**：4 类 PII × 该通道全部文本落点（`trace_detail.input` / `.output` / `.attributes`）**正向断言掩码形态 + 反向断言普通业务正文原样保留**，并断言出口复用**同一个** `IngestMaskingPolicy`（同一 canary 两侧结果一致，不得复制规则表）。**禁止以"OTLP 侧已过"作为免测理由** —— 该通道今天绕开 L-c 的 ①②③ 三处插入点，直接接就是明文入库（`70 §7.3` D-30 / I-64-4）。落点：T0 测试件 **TC-LCSEC** 组 + 同一批必须覆盖 **I-7 `mode` 闸门**（TC-MODE）与 **I-8 时钟**（TC-SKEW）。★0927 补：**A-3 已裁决排二期 ⇒ TC-MODE / TC-LCSEC 两组随块 5 顺延执行**（TC-SKEW 不依赖 A-3，一期照跑）；测试用例文件本体不改，其内部"依赖 §10 A3 是否进一期 ⇒ 未决"的表述以本文 §10 A3 **已裁决**为准 |

**规模下限**：T0 ≥**80** 条（基础要求不变；**现存 133 条 / 16 组**，2026-09-26 随 `56 §B7` 增 TC-KEY 10 条、2026-09-27 随 `56 §A1/§A2/§D2④/§E4/§F1` 与 I-7/I-8 增 TC-CODE 9 · TC-MODE 8 · TC-SKEW 8 · TC-LCSEC 8 · TC-GATE 9 · KEY-11 1 条），LangChain 系 ≥120 条（现有 **140**；openJiuwen 已有 **99** 条 + 增量）。**进度与用例数冲突时砍进度不砍用例**；确需裁剪必须写进设计文档的跟踪记录并由主人签认。

---

## 7. 门禁

| 门 | 出口判据 |
|---|---|
| G0 设计评审 | 设计与测试件已齐。**不要求 RBAC 闭环才许开工**：T0-a 与 T0-c 可以做。T0-b 系统切换器仍等 G-SEC |
| **G-OTEL-1（★2026-09-26 DD-21 新增，客户侧部署前置门）** | 任何环境把 `OTEL_ENABLED=true` 之前必须先过本门。四条判据缺一不可：① 目标 Collector 的 `service.pipelines` **同时含 `traces` 与 `metrics`**（`otelcol-contrib validate` + 对 ConfigMap grep 双查）；② 两条管道的 exporter endpoint **指向我方出口**（经我方 Collector 转发，或直连 `/v1/{traces,metrics}` 且 `encoding: json`，Java 侧不得直连）；③ **三信号 effective endpoint 必须同一处**（或显式写全 `OTEL_EXPORTER_OTLP_{TRACES,METRICS,LOGS}_ENDPOINT` 三条且都指我方链路）——**只配 traces 端点即判不通过**；④ **端到端探针**：我方链路页看到该 trace、指标全景看到该点才算过，**只看配置文件不算**。判据不满足 ⇒ 闸门必须**判不通过**（不得静默通过）；客户坚持只用对方内置栈时，本项目五能力的"链路/指标全景"标 **`NOT_IMPLEMENTED`**，**不得以 0 或空值出现在大屏**（I-4）。落 `56 §F1` + 可替换完整 YAML；用例见 T0 测试件 **TC-GATE** 组 |
| G1 T0-a 后端 | 双系统并存互不覆盖；未映射进台账且不入库；**新增框架不得在 Java 里加指标名常量**。kind 判定、单位换算、输入 JSON 放在 T0-c，不算违反本条。★0927 追加三条同门判据：① 报文带**已登记** `system_code` ⇒ 优先于 `service.name` 命中；带**未登记**的 `system_code` ⇒ 落 `UNKNOWN` + 台账，**不得回退 `service.name`**（I-1 反例）；② 时钟自检落台账 `CLOCK_SKEW_*`，**原始时间戳不得被就地修正**（I-8）；③ profile 的"键 × 规则"同义键组**整组覆盖，缺一个即启动失败**（`56 §B7` F-3） |
| G2 脱敏硬门 | Q2 矩阵全绿；LangChain 正文默认值显式设定并被 collector 覆盖。★0927 补：**G2 的作用域是"全部 ingest 通道"而非"OTLP 通道"** ⇒ 低码表读取器（`56 §D2` 插入点④）等任何不经 OTLP 的第二条通道必须单独展开 SEC 组（见 Q9），"OTLP 侧已过"不构成免测理由 |
| G3 采集可信 | Q4 双端对账数值一致（LangChain recorder / openJiuwen 21 指标清单） |
| G4 前端 | Q7 拓扑正确；`NOT_IMPLEMENTED`/`WAITING_*` 显示口径通过 |
| G5 交付 | Q1-Q9 全项（含 G-OTEL-1 的端到端探针记录）+ 测试报告落 `docs/tests/observability/`（状态**不得预填"通过"**） |

---

## 8. 风险

| # | 风险 | 缓解 |
|---|---|---|
| R1 | **PL-1：fake LLM 可能不产 `usage_metadata`**，纯离线测试会得到"token 恒为 0"的假通过 | 真模型轨为必须项；CI 断言 fake 轨不得产出 token 断言用例（防假绿） |
| R2 | LangSmith OTel 参数换代（`LANGSMITH_OTEL_ENABLED`/`OTEL_ONLY` → `LANGSMITH_TRACING_MODE`，`otel_enabled` 下个 minor 删除） | 锁 `langchain-core`/`langsmith`/`langgraph` 三版本号进部署清单与测试环境；映射表按版本分档 |
| R3 | `gen_ai.system` 官方已 Deprecated（继任 `gen_ai.provider.name`）而 LangSmith 仍在写 | 我方 `STANDARD_TAG_ALIASES`（`BackendMetricCatalog:39-43`）**已双写**，无需改；新增用例覆盖两键同时存在时不冲突 |
| R4 | OTel 父子关系依赖 exporter 进程内注册表且有 stale 回收（`_otel_exporter.py:369-380,477-518`）⇒ 长异步 run 掉链 | 层级判定改用 `langgraph_checkpoint_ns` 的 `\|` 分层为主；span parent 为辅；对账含"孤儿 span 计数" |
| R5 | 条件边未写 `path_map` ⇒ 拓扑过近似（官方明示） | Demo 编码规范强制；验收用例检查"候选边数 == path_map 声明数" |
| R6 | openJiuwen dev-stable 演进（属性名/钩子签名漂移） | 锁 `f38d72ba` + `agent-core c7e844b`；映射以常量名为准不以任何行号为准（`51 §9` 既有纪律） |
| R7 | 与在飞 RBAC 改动撞车 | T0 拆 a/b 两段（§2）；前端任务等 G-SEC |
| R8 | 双 collector / 双后端重复上报（openJiuwen 侧 Langfuse 栈、LangGraph Server 的 `lg_api_*`） | 部署清单明确"我方 collector 为唯一业务遥测入口"；Server 指标单列命名空间，不与业务指标混算 |
| R9 | 一期承诺 **132-169 pd**（★0927 两次上/下修：先随 §2.2 五条追加项从 125-161 上修到 138-178，再因**路线 A 裁决排后**扣掉 A-3 的 6-9 pd ⇒ **132-169**；旧值 87-127 是 A2 改序前口径）若被压成一个季度 | 明确降级序：先 T0（不可降，含 §2.2 的 A-1/A-4/A-5）→ T1/T3（通道与映射）→ T2 Demo 形态数（可先做 3 种不做 5 种）→ T4 用例规模**不可降**。★0927 更新：**A-3（低码路线 A，6-9 pd）已经按裁决让出去了**（移出 ⇒ 一期 132-169），它不再是"还可让步"的筹码；一期剩下可让步的只有 A-2 的告警角标部分。**注意让步的连带项**：路线 A 一期不做 ⇒ TC-MODE / TC-LCSEC 两组在一期属"因未施工顺延"，报告必须逐条列名（不得按"未覆盖即通过"），且低码相关呈现必须保持 `NOT_IMPLEMENTED` 而不是被压成 0 |

---

## 9. 与既有文档关系

- `53` 提供 P 系列增强点与分平台清单（本计划 T0/T3 的编号来源）；§6.2 LangChain 清单已于 2026-09-22 按源码实测重写（`53 §11 T-12`）。
- `51`/`52` 仍是 openJiuwen 高码适配的**现行可施工设计**，本计划只做两处更正（MIG-010 形态 α 摘除、MIG-011 低码遥测缺失）与一处吸收（§3.1 去重）。
- `54` 的 G-SEC / G-SCAN / G-LICENSE 三门槛继续有效：**本计划在旧仓施工即可，仓库迁出不阻塞本计划**（迁出等 RBAC 闭环）。
- `45`（跨形态契约、PoC 七判据）与 `49`（openJiuwen 命中矩阵、双向清单）不变。

---

## 10. 待主人拍板

| # | 事项 | 我的建议 |
|---|---|---|
| **A1** | 载体取舍：自写 LangGraph 版积分商城 + 纯 LangChain 对照 | **采纳**（§1.1） |
| **A2** | 承诺口径与顺序 | ✅ **已拍板（2026-09-22）：DEMO 节奏改为 openJiuwen 优先** ⇒ 一期 = T0 + openJiuwen 全链，二期 = LangChain / LangGraph。★0927 两次改数：① 随 §2.2 五条追加项，**一期 125-161 ⇒ 138-178**；② 随"低码路线 A 排后"裁决，**一期 138-178 ⇒ 132-169（扣掉 A-3/T6 的 6-9 pd）**、**二期 53-77 ⇒ 59-86（加同一份 6-9）**、总计 191-255 不变 ⇒ 现口径以 §3.2 为准。配套接受 §2.1 两条防护（P1-a / P12 / P13 接口前置），把顺序变更的唯一实质损失（补齐类通用能力延后）压到零返工 |
| **A3** | openJiuwen 低码是否本期做 | ✅ **已裁决（两步走完，本项不再有待定）**：**定性** = 2026-09-26/27 依 `00` R-13 重算 ⇒ 原"做它 = 给上游补埋点，范围从'只迁观测'扩到'改对方采集'"**不再成立**，低码真载体 `agent-studio` 的节点级 span 已躺在它自己的 `trace_summary`/`trace_detail` 里（`70 §4`），**我方走路线 A 表读取器即可，不改对方一行代码**，主人并已批该路线（`56 §D2` 插入点④ / DD-23）。**期次** = ★2026-09-27 主人「低码路线 A 优先级可以排后」⇒ **路线 A 不进一期，列二期跟踪**（`60` 的可行性判定同步改为"技术上可得、通道未建"，见 `60 §2` 低码列 / `§10.4`）。⇒ 工作量 6-9 pd **从 §2.2 的一期 T0 +13~17 里移出、在二期 T6 入账**（一期 132-169 / 二期 59-86 / 总计 191-255，见 §3.2）。**遗留的硬约束不因排后而消失**：① 一期低码相关呈现一律 `NOT_IMPLEMENTED`，禁 0 与空值（I-4）；② **注意与 Q9 的联动**——通道将来一开工，SEC 组必须单独展开（TC-LCSEC 8 条已写就，禁以"OTLP 侧已过"免测），I-7 `mode==1` 闸门同批（TC-MODE 8 条） |
| **A4** | 是否还建 `stable-obs` 分支 | **不建**。免 fork 路线成立；分支只作为 A3 或上游贡献的载体 |
| **A5** | 形态 α（LangChain 挂 openJiuwen 下） | **本期摘除**（MIG-010），LangChain 独立接入 |
| **A6** | T0-b（前端系统切换器 + 权限）开工时点 | 等 RBAC 测试报告落地后开 |

---

## 11. 问题处理及跟踪记录

| # | 日期 | 发现 / 冲突 | 处置 | 状态 |
|---|---|---|---|---|
| PL-1 | 2026-09-22 | 主人"低码是否不同适配"之问，实测答案是"不同但反向"：openJiuwen 低码不是缺 OTel，而是**节点级遥测根本没埋**（`callbacks.py:389-430` 三类事件、`metrics.py:37-77` 21 条无 workflow 维度、`workflow_state.py:41-79` 的 run_id/phase 从不进遥测） | 列为 T6 跟踪项 + A3 待拍板；已回写 `51 §11 MIG-011` | 🚫 **已被 PL-10 取代（载体判断作废，见 `00` R-13）** |
| PL-2 | 2026-09-22 | 原 `51 §10` 判定"LangChain 挂 openJiuwen = 再加一个 flavour，+12-20 pd"**不成立**：bridge 非透传丢原始属性（`bridge.py:928-957`）、claude flavour 无 TRACEPARENT、常驻 Python 进程走的 `ExternalTeamClient` 通道**无 trace 关联**、`CliRuntimeBase` 硬绑 subprocess | α 从关键路径摘除；已回写 `51 §11 MIG-010` + `53 §6.2` 末段 | 已更正 |
| PL-3 | 2026-09-22 | "LangGraph 支持动态路径图"经源码核查为**半真**：PUSH（Send/Command）路径内嵌生产者路径可还原真实边；但 PULL（普通边 + 条件边）只有 `(PULL, node_name)`，`langgraph_triggers` 仅 `branch:to:<目标>`，**无源节点** | 计划改为"**拓扑骨架（`get_graph().to_json()`）⊕ trace 实测节点**"两路合流；§1.3 + §4 + Q7 用例据此定 | 已定案 |
| PL-4 | 2026-09-22 | 主人设想的 `langgraph_graph` 键与 `get_json_schema()` 拓扑 API 均不存在（`langgraph_graph` 全 wheel 0 命中；拓扑方法为 `Pregel.get_graph`，schema 类方法是 `get_input/output/config_jsonschema`） | 按实测键名清单写设计；已在 §1.3 标注 | 已更正 |
| PL-5 | 2026-09-22 | `52 §E` 的 70-78 pd 与 T0 存在**重复计数**（`52 §B2` ≈ P3、`§B3` ≈ P9+P5 局部） | T5 取 62-70 pd；§3.1 说明 | 已闭环 |
| PL-6 | 2026-09-22 | LangGraph Server 自带 `lg_api_*` OTLP 指标与 `GET /metrics`，属基础设施类、无 token 无节点语义 | 允许接入但单列命名空间，禁与业务指标混算（R8） | 已记录 |
| PL-7 | 2026-09-22 | 本次核查方式受限：沙箱无法访问 github/raw，LangGraph/LangSmith 源码证据取自 **PyPI 官方 wheel 解包**（`pip download` 可复现），版本 langgraph 1.2.9 / langsmith / langchain-core 1.6.4 | 结论按该版本基线成立；设计文档中的版本锁须与此一致（R2）；Studio 遥测**未确认**，不作为任何能力前提 | 已标注 |
| PL-8 | 2026-09-22 | **A2 顺序变更**：主人定 DEMO 节奏改为 openJiuwen 优先。本文原推荐"先 LangChain"的理由表述含混（"通用能力会被单一框架绑住"） | 逐维度复核后**接受改序**：T0 四项内容不变、总量不变（178-238 pd）、一期变重 38 pd 但启动成本更低（`51`/`52`+97 用例已可施工，对方 21 指标 e2e 清单可直接当 P3 标准答案）。**唯一实质损失**是 P12/P13 类"补齐/合流"通用能力推到二期 ⇒ 解法不是排序而是 §2.1 两条防护（映射表 schema 预留 LangChain 怪癖 + 两能力本期只出接口）。准确表述改为"只被一个框架验证过的抽象，会不自觉地写成那个框架的形状" | 已定案 |
| PL-9 | 2026-09-22 | 对照 `60` 审核本计划：§4 仍写 8/19 与「链路现成可用」；Q2 把姓名地址算必须脱敏；G1 写成「不改 Java」；T7 依赖尚未做的 T4；文档状态仍写未编写 | v1.1：效果改引 `60`；Q2 改档④双向；G1 允许 T0-c 改共享判定；T7 只依赖 T0+T5；增加 §12 任务切片 | 已改 |
| **PL-10** | 2026-09-27 | **计划与 0926 批复后的 `55`/`56` 脱节**（主人令"补齐：plan、开发详细设计、测试方案和测试用例"时发现四处）：① §2 的 T0 仍是 34-50 pd 四项，**没有 `56 §H` 已列的五条追加交付项**（G-OTEL-1 / 时钟自检 / 低码路线 A / `upstream_system_code` / `§B7` 同义键）⇒ 一期与总量偏低 13~17 pd；② **T6 定性错误**——仍写"等对方补 `workflow.updated` 快照、8-14 pd、本期不施工"，而 `00` R-13 已作废该判断、主人已批路线 A（`56 §D2` ④ / DD-23）；③ 门禁清单**缺 G-OTEL-1**（DD-21），G1/G2 也未带上 `system_code` 反例、时钟自检与"第二条通道"口径；④ §6 硬要求未禁止"以 OTLP 侧已过免测低码通道"，规模下限仍写 80 条 | 本文同批改：新增 §2.2（A-1~A-5，+13~17 pd ⇒ **T0 = 47-67**）、§3 T6 重新定性（**6-9 pd = A-3，不重复计入**）+ §3.1 去重条款 + §3.2 上修（**一期 138-178 / 总计 191-255**）、§7 加 **G-OTEL-1** 门并补 G1/G2 判据、§6 加 **Q9** 并更新规模下限（**133 条 / 16 组**）、§8 R9 数字与 §10 A3 重新定性、§0 行 ⑤ 与 §11 PL-1 加**失效标记**（原文不删）、§4 低码列加"待与 `60` 并批重算"注、§12 开工句与块 1/3 同步 | 已改（★0927 第二批裁决把最后那个未决也关了："是否进一期" = **排后** ⇒ §10 A3 已闭合，见 PL-12） |
| PL-11 | 2026-09-27 | **一处外部遗留债（本轮不吞）**：`70 §8.2` `BK-03` 要求"`60` 的低码可行性行 + 本计划 T6 **并批一次改完**（含 `60 §12` 验收词与用例数重算）"。本轮按主人指示只动 plan/设计/测试件 ⇒ **T6 已改，`60` 未改** | §4 已加失效注并标明"效果判断以 `60` 为准"；`60` 的低码行（`70 §7.1` D-45 已证其前提作废）**留下一批与 `60` 的其它修订并批**，避免同段改两遍 | ✅ **已闭合（★0927 第三批）**：`60` v1.3 已按路线 A 重算低码全部行（§2 低码列 / §4.3 / §5 / §6.1 / §6.2 / §10.1 / 新增 §10.4）+ 回填 §12 验收词（新增 V-低码呈现 / V-低码通道）+ 用例数按实测引用（TC-MODE 8 / TC-LCSEC 8，**只引用不修改**）；本计划 §4 低码列同批改完 ⇒ **`70 §8.2` `BK-03` 闭合** |
| **PL-12** | 2026-09-27 | 主人第三批裁决两条（原话「1 commit；2 60 低码按路线A重算；3 低码路线A优先级可以排后」）：`60` 的低码判定要重算，且路线 A 要排后。核对发现本计划**把 A-3/T6 的 6-9 pd 记在了一期 T0 的追加量里**（§2 / §2.2 / §3 / §3.2 / §8 R9 / §10 A3 六处），与"排后"不一致；且 §2.1 P12 行仍把低码拓扑来源写成"对方 `workflow.updated` 快照"、§4 低码列仍是 `60` v1.2 的保守判定 | 本文同批改：§3.2 **一期 138-178 ⇒ 132-169（扣 6-9 pd）**、**二期 53-77 ⇒ 59-86（加同一份 6-9，不重复计）**、总计 191-255 不变；§2 T0 合计与 §2.2 追加段加"一期口径 41-58"分期注；§2.1 P12 低码来源改为路线 A 投影、快照降级为可选增强；§3 T0/T6 行与 §3.1 去重条款改为"搬家不是加倍"；§4 低码列按 `60` v1.3 重算；§8 R9 让筹码更新；§10 A3 从"未决"改"已裁决"；§0 行 ⑤、§5 表第 5 行、§11 PL-10/PL-11 状态同步；§12 块 1 的 A-3 改为"一期不做"、新增块 5。**未改任何代码/配置/测试脚本，未 `git add/commit/push`，未新建编号文档（下一可用号仍 `71`）** | 已改（`60` v1.3 同批） |
| **PL-13** | 2026-09-29 | 二期未跟踪适配包及载体已存在，但本文文头仍写“代码未开工”；原离线测试只看 AST，锁定版真实图执行暴露 `StateGraph(dict)` 并发更新、缺 checkpointer、JSON 丢 `path_map` 三个问题 | 块 4 先补锁定 SDK 运行门并修本地载体/拓扑发布合同；本地 Python 26/26 仅证明载体与离线契约，不证明三通道、平台五页面或 140 条准出。LC-Q1～Q4 未批复继续挂账；低码块 5 与本次局部 LangChain 修复不混同 | 本地局部完成，块 4 出口门未过 |

---

## 12. 给编码代理的任务切片

一次只发下面一块。下一块等上一块的出口门过了再发。不要把本计划全文塞进同一次任务。

开工句，每块都带上：

> 先读 `docs/specs/observability/design/00-现行口径与作废条款索引-0922.md`。与 `60` 冲突时以 `60` 为准。不要改 `jiuwenswarm` 的 `dev-stable`，不要新建 `stable-obs`。不要做 Dify、AI 洞察、前端系统切换器。低码侧**不要给上游补埋点、不要等 `workflow.updated` 快照**（那条判断已被 `00` R-13 作废，判定正文见 `60 §10.4`），要做的话只做 `56 §D2` 插入点④ 的路线 A 表读取器——**★0927 裁决：路线 A 排二期 ⇒ 块 1~4 都不做它，只有块 5 做**；一期里低码相关的卡与子视图一律渲染 `NOT_IMPLEMENTED`，**不得因为"没做"就画 0 或空值**。缺数显示 `WAITING_*` 或 `NOT_IMPLEMENTED`，禁止显示 0。带不认识的 `system_code` 就落 `UNKNOWN`，禁止回退 `service.name` 猜（I-1）。负耗时只记台账不就地修正（I-8）。调试态（低码 `mode≠1`）不得进生产指标（I-7）。

### 块 1 · T0-a 后端（先做）

```
按 55 和 56 实现 T0-a，只做后端和 Collector。
范围：obs_system / system_key、semantic-mapping profile、未映射台账、档④值级脱敏、属性容量拆列、environment 从 upsert 改为 insert。
★0926 批复追加五项同批做（56 §H 的 追加 0926-1~5）：
  A-4：obs_system 加 upstream_system_code 列（唯一索引）+ 判定链第 2 步。system_code 排在 service.name 之前；带了未登记的编号一律落 UNKNOWN + 台账 UNREGISTERED_SYSTEM，禁止回退猜；种子改显式列清单；data_center/node 不进本语义。
  A-5：56 §B7。同义键按"键 × 规则"整组展开，缺一个即启动失败；openjiuwen.* 62 键三档归类（掩码/丢弃/保留，subagent.sub_agent_url 走丢弃不是掩码）；jiuwenclaw.* 纳入 ×1000 秒→毫秒判定。
  A-2：56 §E4 时钟自检。负耗时与子 span 越出父区间记台账 CLOCK_SKEW_NEGATIVE_DURATION / CLOCK_SKEW_OUT_OF_ORDER（复用 obs_metric_rejection），原始时间戳不得改写、不取绝对值、不 clamp 0；负耗时不进时延聚合分子，但被剔除条数要在卡片角标可见。
  A-1：56 §F1 的 G-OTEL-1 部署闸门与可替换 YAML（管道存在性 + 三信号 effective endpoint 同一处 + 端到端探针才算过）。
  A-3：★0927 已裁决 = **不进一期**（§10 A3 闭合）⇒ **本块不做**，改由块 5（二期）承担。一期里凡是低码位置一律渲染 `NOT_IMPLEMENTED`，不得留 0 或空值（I-4）。
映射 schema 必须能表达前缀剥离和 Python repr（P1-a）。P12 只建 graph_topology 表和接口，不采集。P13 只写指标补齐规范，不写 LangChain callback。
不要改 frontend/src/security、routeManifest、permissionModel。
不要把 jiuwenclaw.request.error.count 映射成 REL-005，不要把时长映射成 REL-001。
做完跑 docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md 里你改动所覆盖的用例（本轮新增 TC-CODE / TC-SKEW / TC-GATE 三组；**TC-MODE / TC-LCSEC 两组挂在 A-3/路线 A 上，一期不施工 ⇒ 顺延到块 5，报告必须逐条列名并写阻塞归属，不得按"未覆盖即通过"处理**）。失败就改代码，不要改用例来放行。
```

### 块 2 · T0-c 共享呈现（T0-a 通过后）

```
按 60 §0 N4、N5、N6 和 §8.2 做共享呈现，openJiuwen 和 LangChain 都要用，不要写成某一个框架的 if。
1. TraceQueryService.normalizeSpanKind 认 gen_ai.span.type、gen_ai.operation.name、gen_ai.tool.name。工具和 Agent 进入瀑布。认不出的 kind 留在结构树并标「类型未识别」，不进瀑布。
2. tvdModel.js：gen_ai.input.messages 的 JSON 能在输入页显示；gen_ai.usage.input_tokens / output_tokens 能在用量页显示。
3. recording-rules 与 RecordingRuleDerivedQuery：外来直方图绑到目录 ID，秒换成毫秒。REL-005 仍是 RUN-002{result=error} / REL-016，不要改成错误计数。
做完用一条带 gen_ai 属性的夹具证明：工具 span 出现在瀑布上，输入页不是空白，1.2 秒不会变成 1.2 或 1200000。
```

### 块 3 · openJiuwen（块 1 和块 2 通过后）

```
按 51、52、59 做 openJiuwen 高码适配。载体用 D:\GitHub\jiuwenswarm 的 dev-stable 自带 Web，只跑不改。
扩展包放本仓，用 RailManager.import_extension 装载。会话事件按 51 §4.3 的 15 个字段推到 POST /api/v1/sessions/events。
指标映射以 59 §4.1 现行 YAML 为准。禁止恢复 request.error.count→REL-005、request.duration→REL-001、agent.duration→RUN-002。
OTEL_ENABLED 默认是关的，用例里要显式打开，采样保持 1.0，OTEL_REDACT_* 保持 false。
不要做 SwarmFlow 节点埋点（该判断仅适用于 jiuwenswarm 内部编排；低码 `agent-studio` 的节点级 span 另有去处 = **二期块 5 的路线 A 表读取器**，★0927 裁决排后，本块与本块之前都不做）。路径图没有 graph.definition 时显示无图定义，不要用 Agent 步骤冒充动态路径图。低码那一侧的节点级瀑布 / 回放 / 路径图本期一律标 `NOT_IMPLEMENTED`（技术上可得、通道未建），**不要写成"对方没有这项事实"，也不得画 0**。
大屏验收：REL-016 可亮；其余主卡缺数不显示 0。
对照 docs/tests/observability 里手机银行助手迁移 openJiuwen 的用例，加上对方 scripts/e2e_telemetry_trace.py 的 21 条指标对账。
```

### 块 4 · LangChain / LangGraph（块 1、块 2 通过后；双系统用例等块 3 再跑）

```
按 57 和 58 做 LangChain / LangGraph。kind、token、JSON、单位换算已在 T0-c，不要重做。
在本仓新建 demo/credit-mall-langchain（LangGraph：条件边必须写 path_map、Send、interrupt、子图）和纯链对照。不要改 jiuwenswarm，不要从外部仓库拷业务系统。
交付 adapters/langchain-py：指标 recorder、会话生产者、拓扑采集、日志通道。业务会话用 metadata.session_id，禁止用 langsmith.trace.session_id。
积分事件禁止映射到 BUS-012、USG-001、QLT-*。RUN-004 与 AGT-016～018 标不可得，不显示 0。
fake 轨不产 token 数值断言。真模型轨才能断言 token。
按 docs/tests/observability/LangChain与LangGraph适配-测试用例-0922.md 执行。57 §9 的 LC-Q1～Q4 未批复项标未执行，不要擅自当成已批。
```

### 块 5 · 低码路线 A（★0927 裁决排后 = **二期**，不进一期；启动前须主人再点头）

```
按 56 §D2 插入点④ 做 LowCodeTraceIngestService：按 trace_summary.id 游标增量读 agent-studio 的 trace_summary / trace_detail，转成我方 span + 指标投影。不改对方一行代码，不走 OTLP 入口（这是第二条 ingest 通道）。
三条硬前提，少一条都不许把低码的卡点亮（60 §10.4）：
  1. I-7 闸门：只放 mode==1（发布运行）进生产口径；mode=0 调试运行 / mode=2 节点调试一律挡掉，且被挡条数要可见（I-2 不静默丢）。status=interrupted / start / running 不得混进成功或失败两侧。
  2. 出口必须过同一个 IngestMaskingPolicy（与 OTLP 的 ①②③ 同一份常量，不许复制第二份规则表）。trace_detail.input / output 是正文明文、对方侧只有长度截断 ⇒ 档④掩码在这条通道出口重做一遍；反向也要测：普通业务正文不得被过度脱敏。
  3. 拓扑不要再等 workflow.updated 快照：source_ids + component_id/name/type + loop_node_id/loop_index 已在 span 里，直接投影喂 graph_topology（P12 接口，本期只出接口与表的约束不变）。
另外：转换出的 span 要写我方认得的 kind（component_type → ai.span.kind），否则照样被 WATERFALL_SPAN_KINDS 滤掉；trace_detail 是微秒、trace_summary.duration 是毫秒，单位换算错一处就是静默虚高/虚低；负耗时与父子越界按 I-8 只记台账不就地修正；space_id→system_code 走 56 §A2 判定链第 2 步，映射不到落 UNKNOWN，禁止回退 service.name 猜（I-1）。
工作量 6-9 pd（56 §H 追加 0926-3，不含用例展开）。做完必须跑 docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md 的 TC-MODE（8 条）与 TC-LCSEC（8 条）两组——这两组自 0927 起就在等着本块，**不得以"OTLP 侧 SEC 已过"免测**（计划 §6 Q9）。失败就改代码，不要改用例来放行。
```
