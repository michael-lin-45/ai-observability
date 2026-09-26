# LangChain 系与 openJiuwen 双框架适配实施计划

**副题**：共同依赖先行 · 载体取舍 · 任务分解与门禁 · 测试完备性硬要求

| 项 | 值 |
|---|---|
| 文档类型 | 实施计划 / 任务分解（`docs/plans/`） |
| 版本 | v1.1 |
| 编制日期 | 2026-09-22 |
| 状态 | **设计已齐，代码未开工**。可行性以 `60` 为准；本计划管顺序、门禁和 §12 的任务切片 |

> 本文件管施工顺序，不含实现。`55`–`60` 与三套测试件**已经写完**。编码代理开工前读 `00` 和 `60` §0。效果数字与 `60` 冲突时以 `60` 为准。给代理的任务切片在 §12，一次只发一块。

---

## 0. 对主人计划安排的评审结论

| 主人的安排 | 判定 | 依据与调整 |
|---|---|---|
| ①"LangChain 和 openJiuwen 等外部框架**共同依赖的功能点优先完成**，Dify 等作遗留跟踪" | ✅ **采纳，且比预想更硬** | 共同依赖里 **P2 多系统并存**不是"优先"而是**阻断**：`schema.sql` 32 张表 **0 处**租户列，`otel-collector/config-demo.yaml:64-68` 对 `deployment.environment.name` 用 `action: upsert` 强写 `demo`。两套被观测系统并行接入 = 直接互相覆盖、串数。⇒ 列为 T0，不完成不开任何适配任务 |
| ②"做 LangChain 适配：找现成系统 or 自写简易系统 or 直接写信用卡积分商城" | ✅ **采纳为"自写"，且改用 LangGraph 写** | 见 §1.1。外部现成系统三不可控（版本漂移 / 无业务事件 / 不能注入脱敏 canary）；纯 LangChain 拿不到节点级视图。**载体 = 自写的 LangGraph 版信用卡积分商城 Agent + 一个纯 LangChain 最小对照** |
| ③"根据 LangChain 的官方文档、接口描述，完成五大能力适配（AI 洞察后置）" | ⚠️ **范围要加一条硬事实** | LangChain/LangSmith **只产 traces，不产 metrics / logs**。⇒ "指标全景""日志检索"两项**没有数据源**，必须我方自建采集通道（T1），否则这两页全空。这不是适配细节，是决定工作量的结构性缺口 |
| ④"最后做 openJiuwen 适配：基于 stable 建 stable-obs 分支改码，能力好就推回他们 GitCode" | 🔶 **改路线：不建 stable-obs** | `49`/`51` 已核到对方有 `RailManager.import_extension(folder_path)`（可从任意目录装载）+ 官方 `TelemetryProviderExtension` ⇒ **免 fork 即可接入**，改对方代码不是必要手段。建分支只保留两个正当用途：**低码工作流补埋点**（若纳入范围）与**上游贡献**（`49` 的 C1-C12，需合规签核）。另外 stable **自带 e2e 遥测对账脚本**，验证条件比预想好（§1.2） |
| ⑤"openJiuwen 也有低码工作流能力，OTel 支持是否不同、要不要不同适配" | ✅ **问题问对了：确实不同，但方向相反** | 实测：openJiuwen 的"低码"是**代码式 SwarmFlow**（无拖拽画布），且**节点/阶段级遥测完全缺失**——`callbacks.py:389-430` 的 13 个回调只覆盖 `LLMCallEvents`/`ToolCallEvents`/`AgentEvents`，`metrics.py:37-77` 的 21 条指标**无任何 workflow 维度**，`workflow_state.py:41-79` 的 `run_id`/`phase`/`node_type` **从未进入遥测**。⇒ 低码要观测就得给上游补埋点，属范围扩张。建议**本期不做，列跟踪项 T6** |
| ⑥"测试一定要完备，不能偷懒" | ✅ **落成 §6 的八项硬要求 + 用例规模下限** | 明确"不许砍用例换进度"，并把"缺数不得显示为 0"写进准出判据 |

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

**T0 合计 34-50 pd。** 依赖关系：P2/P3/P5 可并行；P1 是 P3 的落点（映射表外置后才谈得上"未映射计数"归位）。

### 2.1 顺序改为 openJiuwen 优先后的两条防护（本期必做，成本 +0）

一期由 openJiuwen 打头 ⇒ 抽象只会被一个框架验证。为免二期返工，T0 交付时同时满足：

| # | 防护 | 具体要求 | 验收 |
|---|---|---|---|
| **P1-a** | **映射表 schema 防绑定** | 表结构不得只为 openJiuwen 形状设计，必须预留两类 LangChain 已知怪癖：① **来源命名空间**——支持"多对一别名 + 前缀剥离"（`langsmith.metadata.*` / `gen_ai.*` 都要能归一到同一逻辑键）；② **值格式声明**——映射项要能标注"该属性的值是 JSON / Python repr / 标量"，因为 `langgraph_triggers`、`langgraph_path` 出站是 `"('__pregel_pull__','node_a')"` 这种 **Python repr 字符串，`json.loads` 会直接失败** | 用 `semantic-mapping/langchain.yaml` 的**草稿**（不实现采集）过一遍 schema 校验：能表达上述两项即通过 |
| **P12** | **拓扑/快照合流（本期只出接口与表结构）** | 定义"外部图定义 / 运行时快照 → 我方三级路径图骨架"的统一入口与表结构。两个未来消费方：**LangGraph** `Pregel.get_graph(xray=True).to_json()`（或 Server `GET /assistants/{id}/graph`）；**openJiuwen 低码** 的 `command.workflows` / `workflow.updated` 快照（T6）。本期**不实现任一采集**，只落接口 | 接口评审通过；`51 §4` 的 `graph_run_id`/`resume_of_graph_run_id` 与之不冲突 |
| **P13** | **非原生指标来源的补齐通道（本期只出接口）** | 定义"我方在采集侧产 OTLP metrics"的规范（instrument 命名、temporality、身份标签、与 `metric-catalog` 对齐方式），供 LangChain recorder（T1）、Dify/AgentArts 拉取适配器复用。本期不实现 | openJiuwen 的 21 条 `METRIC_SPECS` 映射先按此规范登记（它在 P3 就要用），即天然验证 |

⚠️ 排期约束：P2 含"前端系统切换器 + 权限隔离"，会碰到主人**在飞的 RBAC 文件**（`frontend/src/security/*`、`routeManifest.jsx`、`permissionModel.js`）⇒ **T0 拆两段**：T0-a 后端（schema/查询/collector，无冲突）先做；T0-b 前端切换器与权限等 RBAC 闭环后再做（`54 §4.0` G-SEC）。

---

## 3. 工作分解（WBS）

| 阶段 | 任务卡 | 产出 | 依赖 | pd |
|---|---|---|---|---|
| **T0** | 共同增强（§2）：T0-a 后端 + **T0-c 共享呈现** | `55`/`56` 落地。T0-c：`normalizeSpanKind`、`gen_ai.usage.*`、输入 JSON、时长秒→毫秒与 recording rule 绑定 | 无（起点） | **34-50**，T0-c 含在此量级内，不另加一截人天 |
| **T5** | openJiuwen 高码适配（承接 `51`/`52`/`59`） | 扩展包 `bank_obs` + collector + `openjiuwen-v1.yaml`（禁止 `60` §0 N2/N8 的三行旧映射） | **T0-a 与 T0-c** | **62-70** |
| **T1** | LangChain 系采集适配器包 `adapters/langchain-py/` | ①**指标 recorder**（`BaseCallbackHandler`：`on_chat_model_start`/`on_llm_end`/`on_tool_start` → OTLP metrics，命名对齐 `metric-catalog`）；②**Session 事件生产者**（snake_case 15 字段 + 落盘重试 + DEAD，照 `52 §A2`）；③**拓扑采集器**（`get_graph(xray=True).to_json()` → 我方图定义；Server 模式改 `GET /assistants/{id}/graph`）；④日志通道（OTel log provider 或从 `exception` event 派生并标 `WAITING_SOURCE`） | T0（P1/P3） | **12-18** |
| **T2** | 验证载体 Demo | `demo/credit-mall-langchain/`（LangGraph：条件边 + Send 扇出 + interrupt HITL + 子图，强制写 `path_map`）+ `variants/plain_chain/` 对照 + fake/真模型双模 + 注入用脱敏 canary | 可与 T1 并行 | **6-10** |
| **T3** | 中台侧 LangChain 适配 | `semantic-mapping/langchain-v1.yaml`；拓扑两路合流；TTFT 显示不可得。kind / token / JSON / 单位换算**已经在 T0-c 做完，这里只加 LangGraph 五键，不重做** | T0/T1/T2 | **10-14** |
| **T4** | LangChain 系测试 | 测试方案与 **140** 条用例已在 `docs/tests/observability/LangChain与LangGraph适配-*`。本阶段是执行与返工，不是再写一套用例 | T3 | **25-35** |
| **T6** | openJiuwen 低码 SwarmFlow（**本期不做，跟踪**） | 若要观测：订阅 `command.workflows`/`workflow.updated` 快照补 run/node span + 补 workflow 级指标 + `run_id↔session_id` 关联 ⇒ **要改上游采集** | T5 之后，需 §10 A3 拍板 | **8-14**（暂不计入） |
| **T7** | openJiuwen 测试 | 已有 **99** 条用例 + 双系统回归 + 对方 21 指标对账。**不依赖 T4** | T0 + T5 | **29-41** |
| **T8** | 遗留跟踪（Dify / AgentArts / LangChain4j） | 只登记不施工：按 `53 §6.4/§6.5` 清单，每平台一条 PoC 七判据待办 | — | 0（跟踪） |

### 3.1 工作量去重（重要）

`52 §E` 原估 70-78 pd，其中 **`52 §B2`（准入断言 = P3）与 `52 §B3`（attributes 扩容 + events 分列 = P9 + P5 的一部分）已被 T0 吸收** ⇒ T5 增量取 **62-70 pd**，避免两框架各算一遍。

### 3.2 合计与分期

| 口径 | pd | 人月 |
|---|---|---|
| T0（共同增强 P1/P2/P3/P5） | 34-50 | 1.7-2.4 |
| T1-T4（LangChain / LangGraph 全链，含 ≥120 条用例） | 53-77 | 2.6-3.8 |
| T5+T7（openJiuwen 全链，去重后，含 99 条用例 + 增量） | 91-111 | 4.5-5.5 |
| **一期 = T0 + openJiuwen**（2026-09-22 按主人决定改为 openJiuwen 优先） | **125-161** | 5.0-6.4 |
| **二期 = T1-T4**（LangChain / LangGraph） | **53-77** | 2.6-3.8 |
| **总计（不含 T6，与分期顺序无关）** | **178-238** | **≈9-12** |
| 加 T6 低码（暂不计入，需 A3 拍板） | 186-252 | ≈9.3-12.6 |

> **顺序变更的影响评估（2026-09-22）**：DEMO 节奏改为 openJiuwen 优先。核对结论是**总量不变、一期变重 38 pd**，且 T0 四项内容不因顺序改变；启动成本反而更低（`51`/`52`+97 用例已可施工，对方自带 21 指标 e2e 清单可直接当 P3 的标准答案）。**唯一实质损失**是 P13"指标补齐通道"与 P12"拓扑/快照合流"两项通用能力从一期推到二期 ⇒ Dify / AgentArts / LangChain 的接入成本要到二期才下降。为把这项损失归零，一期追加两条防护：
> ① **P1 映射表 schema 防绑定**——不得只为 openJiuwen 形状设计，必须预留 LangChain 的两个已知怪癖：*来源命名空间*（`langsmith.metadata.*` 需"多对一别名 + 前缀剥离"）与*非 JSON 序列化值*（`langgraph_triggers` 落成 Python repr `"('__pregel_pull__','node_a')"`，不可 `json.loads`）；
> ② **P12/P13 在本期只出接口与表结构、不实现**，登记为平台通用增强，避免二期补加时二次改内核。
>
> 注：本文原表述"反向排序会让通用能力被单一框架绑住"含混，准确说法是"**只被一个框架验证过的抽象，会不自觉地写成那个框架的形状**"——解法是上面两条防护，不是排序本身。

---

## 4. 五大能力 × 三形态适配矩阵

✅=现成可用 🔶=需我方补通道 ⛔=本期不可得（必须标 `NOT_IMPLEMENTED`/`WAITING_*`，**禁止显示 0**）

| 能力 | LangChain（纯链） | LangGraph | openJiuwen 高码 | openJiuwen 低码（T6） |
|---|---|---|---|---|
| ①总览大屏 | 🔶 recorder **加** recording rule 与秒→毫秒后，确定可亮 REL-016 | 🔶 同左 | 🔶 确定可亮 **1/13（REL-016）**；REL-005 / RUN-024 / RUN-004 有条件。`50` 的 8/19 **作废**（`60` §3） | 🔶 同高码，无工作流维 |
| ②指标全景 | 🔶 recorder + 目录子集；TTFT 不承诺 | 🔶 同左 | 🔶 21 条按 `59` §4.1 现行 YAML，不是 `51` §4.2 旧表 | ⛔ 无 workflow 级指标 |
| ③会话回放 | 🔶 Session 生产者。禁止用 `langsmith.trace.session_id` 当业务会话 | 🔶 同左，HITL 用 `(thread_id, checkpoint_ns, task_id)` | 🔶 `bank_obs` 会话 sink，15 字段见 `51` §4.3 | 🔶 看不到工作流节点阶段 |
| ④链路追踪 | 🔶 trace 在，瀑布要等 T0-c 的 kind 判定；**无路径图** | 🔶 同左 + 5 键 + 拓扑两路合流 | 🔶 父子树可以；工具/Agent 要等 kind 判定；**无条件边路径图** | 🔶 无节点 span |
| ⑤日志检索 | ⛔→🔶 无 OTLP logs，需 T1 ④ 或从 exception event 派生 | ⛔→🔶 同左；Server 模式可接 `lg_api_*`（基础设施类，单列不计业务指标） | ✅ 三信号含 logs | ✅ 同左 |
| ⑥AI 洞察（后置） | 依赖 ①②⑤，最后做 | 同左 | `51` 未纳入本期 | — |
| 首 token 时延 | ⛔ 不承诺（`new_token` 过滤沿用计划书，未在 `60` 重读 exporter） | ⛔ 同左 | 🔶 直方图单位是**秒**，规则按毫秒；span 上的首 token 标记是布尔。规则和单位改完才亮，不得写成已经可亮 | ✅ 不单独承诺 |
| 并发节点先后 | ⛔ `dotted_order` 不出站 | ⛔ 同左 | ✅ span 树 | — |

---

## 5. 文档交付清单与顺序

| 序 | 文档 | 路径 | 覆盖任务 |
|---|---|---|---|
| 1 | `55-观测台多系统并存与语义映射配置化-总体设计-0922.md` | `docs/specs/observability/design/` | T0（P1/P2/P3/P5） |
| 2 | `56-…-开发详细设计-0922.md` | 同上 | T0 代码级 |
| 3 | `57-LangChain与LangGraph业务系统适配-总体设计-0922.md` | 同上 | T1/T2/T3 |
| 4 | `58-LangChain与LangGraph业务系统适配-开发详细设计-0922.md` | 同上 | T1/T2/T3 代码级（含 callback recorder、拓扑采集器、映射表键清单） |
| 5 | `59-openJiuwen适配增量-验证载体与低码跟踪-总体设计-0922.md` | 同上 | T5 前置事实 + T6 跟踪（主体仍引 `51`/`52`，不重做） |
| 6 | `多系统并存与映射配置化-测试方案 / 测试用例-0922.md` | `docs/tests/observability/` | T0，用例下限 ≥60 |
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

**规模下限**：T0 ≥**80** 条（现存，见 `多系统并存与语义映射配置化-测试用例-0922.md`），LangChain 系 ≥120 条（openJiuwen 已有 **99** 条 + 增量）。**进度与用例数冲突时砍进度不砍用例**；确需裁剪必须写进设计文档的跟踪记录并由主人签认。

---

## 7. 门禁

| 门 | 出口判据 |
|---|---|
| G0 设计评审 | 设计与测试件已齐。**不要求 RBAC 闭环才许开工**：T0-a 与 T0-c 可以做。T0-b 系统切换器仍等 G-SEC |
| G1 T0-a 后端 | 双系统并存互不覆盖；未映射进台账且不入库；**新增框架不得在 Java 里加指标名常量**。kind 判定、单位换算、输入 JSON 放在 T0-c，不算违反本条 |
| G2 脱敏硬门 | Q2 矩阵全绿；LangChain 正文默认值显式设定并被 collector 覆盖 |
| G3 采集可信 | Q4 双端对账数值一致（LangChain recorder / openJiuwen 21 指标清单） |
| G4 前端 | Q7 拓扑正确；`NOT_IMPLEMENTED`/`WAITING_*` 显示口径通过 |
| G5 交付 | Q1-Q8 全项 + 测试报告落 `docs/tests/observability/`（状态**不得预填"通过"**） |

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
| R9 | 一期承诺 87-127 pd 若被压成一个季度 | 明确降级序：先 T0（不可降）→ T1/T3（通道与映射）→ T2 Demo 形态数（可先做 3 种不做 5 种）→ T4 用例规模**不可降** |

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
| **A2** | 承诺口径与顺序 | ✅ **已拍板（2026-09-22）：DEMO 节奏改为 openJiuwen 优先** ⇒ 一期 = T0 + openJiuwen 全链（125-161 pd），二期 = LangChain / LangGraph（53-77 pd）。配套接受 §2.1 两条防护（P1-a / P12 / P13 接口前置），把顺序变更的唯一实质损失（补齐类通用能力延后）压到零返工 |
| **A3** | openJiuwen 低码 SwarmFlow 是否本期做 | **不做**，列 T6 跟踪。做它 = 给上游补埋点，范围从"只迁观测"扩到"改对方采集" |
| **A4** | 是否还建 `stable-obs` 分支 | **不建**。免 fork 路线成立；分支只作为 A3 或上游贡献的载体 |
| **A5** | 形态 α（LangChain 挂 openJiuwen 下） | **本期摘除**（MIG-010），LangChain 独立接入 |
| **A6** | T0-b（前端系统切换器 + 权限）开工时点 | 等 RBAC 测试报告落地后开 |

---

## 11. 问题处理及跟踪记录

| # | 日期 | 发现 / 冲突 | 处置 | 状态 |
|---|---|---|---|---|
| PL-1 | 2026-09-22 | 主人"低码是否不同适配"之问，实测答案是"不同但反向"：openJiuwen 低码不是缺 OTel，而是**节点级遥测根本没埋**（`callbacks.py:389-430` 三类事件、`metrics.py:37-77` 21 条无 workflow 维度、`workflow_state.py:41-79` 的 run_id/phase 从不进遥测） | 列为 T6 跟踪项 + A3 待拍板；已回写 `51 §11 MIG-011` | 待拍板 |
| PL-2 | 2026-09-22 | 原 `51 §10` 判定"LangChain 挂 openJiuwen = 再加一个 flavour，+12-20 pd"**不成立**：bridge 非透传丢原始属性（`bridge.py:928-957`）、claude flavour 无 TRACEPARENT、常驻 Python 进程走的 `ExternalTeamClient` 通道**无 trace 关联**、`CliRuntimeBase` 硬绑 subprocess | α 从关键路径摘除；已回写 `51 §11 MIG-010` + `53 §6.2` 末段 | 已更正 |
| PL-3 | 2026-09-22 | "LangGraph 支持动态路径图"经源码核查为**半真**：PUSH（Send/Command）路径内嵌生产者路径可还原真实边；但 PULL（普通边 + 条件边）只有 `(PULL, node_name)`，`langgraph_triggers` 仅 `branch:to:<目标>`，**无源节点** | 计划改为"**拓扑骨架（`get_graph().to_json()`）⊕ trace 实测节点**"两路合流；§1.3 + §4 + Q7 用例据此定 | 已定案 |
| PL-4 | 2026-09-22 | 主人设想的 `langgraph_graph` 键与 `get_json_schema()` 拓扑 API 均不存在（`langgraph_graph` 全 wheel 0 命中；拓扑方法为 `Pregel.get_graph`，schema 类方法是 `get_input/output/config_jsonschema`） | 按实测键名清单写设计；已在 §1.3 标注 | 已更正 |
| PL-5 | 2026-09-22 | `52 §E` 的 70-78 pd 与 T0 存在**重复计数**（`52 §B2` ≈ P3、`§B3` ≈ P9+P5 局部） | T5 取 62-70 pd；§3.1 说明 | 已闭环 |
| PL-6 | 2026-09-22 | LangGraph Server 自带 `lg_api_*` OTLP 指标与 `GET /metrics`，属基础设施类、无 token 无节点语义 | 允许接入但单列命名空间，禁与业务指标混算（R8） | 已记录 |
| PL-7 | 2026-09-22 | 本次核查方式受限：沙箱无法访问 github/raw，LangGraph/LangSmith 源码证据取自 **PyPI 官方 wheel 解包**（`pip download` 可复现），版本 langgraph 1.2.9 / langsmith / langchain-core 1.6.4 | 结论按该版本基线成立；设计文档中的版本锁须与此一致（R2）；Studio 遥测**未确认**，不作为任何能力前提 | 已标注 |
| PL-8 | 2026-09-22 | **A2 顺序变更**：主人定 DEMO 节奏改为 openJiuwen 优先。本文原推荐"先 LangChain"的理由表述含混（"通用能力会被单一框架绑住"） | 逐维度复核后**接受改序**：T0 四项内容不变、总量不变（178-238 pd）、一期变重 38 pd 但启动成本更低（`51`/`52`+97 用例已可施工，对方 21 指标 e2e 清单可直接当 P3 标准答案）。**唯一实质损失**是 P12/P13 类"补齐/合流"通用能力推到二期 ⇒ 解法不是排序而是 §2.1 两条防护（映射表 schema 预留 LangChain 怪癖 + 两能力本期只出接口）。准确表述改为"只被一个框架验证过的抽象，会不自觉地写成那个框架的形状" | 已定案 |
| PL-9 | 2026-09-22 | 对照 `60` 审核本计划：§4 仍写 8/19 与「链路现成可用」；Q2 把姓名地址算必须脱敏；G1 写成「不改 Java」；T7 依赖尚未做的 T4；文档状态仍写未编写 | v1.1：效果改引 `60`；Q2 改档④双向；G1 允许 T0-c 改共享判定；T7 只依赖 T0+T5；增加 §12 任务切片 | 已改 |

---

## 12. 给编码代理的任务切片

一次只发下面一块。下一块等上一块的出口门过了再发。不要把本计划全文塞进同一次任务。

开工句，每块都带上：

> 先读 `docs/specs/observability/design/00-现行口径与作废条款索引-0922.md`。与 `60` 冲突时以 `60` 为准。不要改 `jiuwenswarm` 的 `dev-stable`，不要新建 `stable-obs`。不要做 Dify、低码 SwarmFlow、AI 洞察、前端系统切换器。缺数显示 `WAITING_*` 或 `NOT_IMPLEMENTED`，禁止显示 0。

### 块 1 · T0-a 后端（先做）

```
按 55 和 56 实现 T0-a，只做后端和 Collector。
范围：obs_system / system_key、semantic-mapping profile、未映射台账、档④值级脱敏、属性容量拆列、environment 从 upsert 改为 insert。
映射 schema 必须能表达前缀剥离和 Python repr（P1-a）。P12 只建 graph_topology 表和接口，不采集。P13 只写指标补齐规范，不写 LangChain callback。
不要改 frontend/src/security、routeManifest、permissionModel。
不要把 jiuwenclaw.request.error.count 映射成 REL-005，不要把时长映射成 REL-001。
做完跑 docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md 里你改动所覆盖的用例。失败就改代码，不要改用例来放行。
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
不要做 SwarmFlow 节点埋点。路径图没有 graph.definition 时显示无图定义，不要用 Agent 步骤冒充动态路径图。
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
