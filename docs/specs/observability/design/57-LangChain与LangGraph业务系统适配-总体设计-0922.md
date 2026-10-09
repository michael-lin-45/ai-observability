# 57 · LangChain 与 LangGraph 业务系统适配 · 总体设计（二期）

**副题**：一个只有 traces 的框架，怎么喂满我方五大能力

| 项 | 值 |
|---|---|
| 文档类型 | 总体设计（`docs/specs/observability/design/`） |
| 版本 | v1.2 |
| 编制日期 | 2026-09-22（v1.2 修订 2026-10-03，社区文档/版本复核） |
| 期次 | **二期**（一期 = T0 + openJiuwen，见 `docs/plans/…-20260922.md` §3.2） |
| 前置 | `55`/`56`（T0：多系统并存、映射 profile、准入台账、档④ 脱敏、容量）**必须先交付**；否则本设计无处落地 |
| 上游 | `53 §6.2`（接入清单 L-1~L-10 与五项交付物）、`45`（跨形态契约）、`plan §1.3`（LangGraph 差异实测） |
| 配套 | `58`（详设）+ `docs/tests/observability/LangChain与LangGraph适配-测试方案/测试用例-0922.md`（**同批交付**，用例 ≥120 条） |
| 版本基线 | langgraph 1.2.9 / langgraph-checkpoint 4.2.0 / langsmith 0.9.8 与 0.13.0 / langchain-core 1.6.4（PyPI 官方 wheel 解包实测，`pip download` 可复现）。★2026-10-03 复核：上游最新为 langgraph 1.2.12 / langchain-core 1.6.5 / langsmith 0.14.4（0.14.x 自 09-21 起连续变更 OTel 导出，见 §10 LCD-9）；**本设计锁定基线不变**，升级走独立探针（§9 LC-Q5） |
| 状态 | 适配包与载体已有离线契约与本地 SDK 级局部施工；三通道、五页面和 140 条逐案验收未闭环。★2026-10-05：`§9` LC-Q1～Q5 **已裁决**（按主人授权自行判断并知会，见 `§9` 与 `docs/reviews/observability/LangChain与Dify设计评审与裁决-1005.md`）；**但 `G-L1` 双轨运行仍 `BLOCKED`**——实测 `adapters/langchain-py/.venv` 是空壳（无 `Lib/site-packages`），锁定 SDK 未装，报告里标未执行（2026-09-29 进度见 §10 LCD-8，实测缺陷见评审记录 P-6） |

> **施工前必读 `00` 与 `60`**。本文与 `60` §0 冲突时以 `60` 为准。`55` §1.1 的「不改内核」只禁止框架专有指标名写进 Java，不禁止改 kind 判定和 recording rule。

---

## 1. 决定性事实：LangChain 侧只给一条 trace

| 事实 | 后果 |
|---|---|
| OTel 能力全在 `langsmith[otel]`（`langchain-core` 源码 **0** 处 opentelemetry 引用） | 不是"LangChain 支持 OTel"，是"LangSmith SDK 支持 OTel"；版本换代风险按 SDK 锁 |
| **只导出 traces，不产 OTLP metrics，也不产 logs** | 我方「指标全景」「日志检索」两页**没有数据源** ⇒ 必须自建两条通道（§3 交付物 2 与 4） |
| token 用量是 **span attribute**（`gen_ai.usage.input_tokens`/`output_tokens`/`total_tokens`，明细 `gen_ai.usage.input_token_details` 为字符串） | Collector `spanmetricsconnector` 只能派生调用数/时延/错误率，**派生不出 token 与成本** ⇒ spanmetrics 不能当主方案 |
| **TTFT 不可得**：`new_token` 事件被 exporter 主动过滤 | 我方 `RUN-004` 在本来源必须标 `NOT_IMPLEMENTED`，**不得显示 0 或用总耗时冒充**（`AGENTS.md` §3 / I-4） |
| 正文**默认全采**（`LANGSMITH_HIDE_INPUTS/OUTPUTS/METADATA` 默认 false） | 与档④ 兼容（正文本就保留），但 PII 值级掩码必须在 L-c 生效 |
| 采样 `LANGSMITH_TRACING_SAMPLING_RATE` 不设即 100%，ParentBased(ALWAYS_ON) | **无 Dify 式丢数陷阱**；真正丢数点是 `BatchSpanProcessor` 队列溢出 ⇒ 对账必须含"溢出计数"这一项 |
| `langsmith.trace.session_id` 是 **LangSmith project**（`RunTree.session_id` 别名 `project_id`） | ⚠️ **绝不能当业务会话键用**；业务会话走 `config.metadata` → `langsmith.metadata.session_id` |
| `gen_ai.system` 官方已 Deprecated（继任 `gen_ai.provider.name`），而 LangSmith 仍写旧键 | 我方 `BackendMetricCatalog:39-43` 已双写别名 ⇒ 不改内核即可，但要加用例锁住 |
| ★10-03 新增：**semconv `gen_ai.*` 全部仍处 Development 且已迁独立仓**（`semantic-conventions-genai`，2026-06-16 起）；近五个 minor 三个含破坏性改名；`gen_ai.operation.name` 枚举从 9 扩到 18（新增 `fetch_response`、`plan`、`memory` 家族）；新约定拟移除 `gen_ai.usage.total_tokens`（LangSmith 仍写旧键） | 键名漂移是常态：profile 的 `alias_groups` 双写别名是**长期必要机制而非过渡措施**；三包每次升级须同步重跑 MAP 组回归（风险 LC10） |
| ★10-03 新增：**langsmith 0.14.x（09-21 起）连续变更 OTel 导出**：`gen_ai.prompt`/`gen_ai.completion` 改为 JSON 字符串、`tool_call_id`/`tool_definitions` 修复、OTLP endpoint 解析修复；0.14.4 为当前最新（2026-10-02） | 锁定 0.13.0 期间不受影响；**升到 0.14.x 前必须重跑 G-L2 对账**（prompt/completion JSON 化恰与 `58 §D-1` 的 JSON 解析要求同向，但须实测确认键形态） |
| ★10-03 新增：**semconv 已定义 TTFT 指标** `gen_ai.client.operation.time_to_first_chunk` / `gen_ai.server.time_to_first_token`（仍 Development，无主流 SDK 产出） | `RUN-004` 本来源维持 `NOT_IMPLEMENTED` 不变；该命名登记为未来 span 侧自算 TTFT 时的**标准命名候选**，不作承诺（LCD-11） |
| LangSmith 侧 `LANGSMITH_OTEL_ENABLED`/`OTEL_ONLY` 已转 legacy，新键 `LANGSMITH_TRACING_MODE=langsmith\|otel\|hybrid` | 部署清单只用新键；锁三个包版本；升级前跑回归。★10-03 复核：SDK 实际解析顺序为 `tracing_mode` 参数 > 弃用的 `otel_enabled` 参数 > `LANGSMITH_TRACING_MODE` 环境变量 > legacy `OTEL_ENABLED`；官方 trace-with-opentelemetry 文档页仍以旧键为主，**文档滞后于代码**，以 wheel 实测为准 |

**LangGraph 的增与限**（同一 exporter，不另起管线）：

| | 说明 |
|---|---|
| 增 | 5 个节点元数据键进 `langsmith.metadata.*`：`langgraph_step`、`langgraph_node`、`langgraph_triggers`、`langgraph_path`、`langgraph_checkpoint_ns`（构造点 `langgraph/pregel/_algo.py:655-659,848-852,1007-1011,1156-1160`；导出 `_otel_exporter.py:605-612`）。★10-03 复核：真实流式输出中 5 键均可见（含 `checkpoint_ns` 竖线分层与 `triggers` 的 `branch:to:<目标>` 形态），与本文 §1 判定一致 |
| 增 | HITL 恢复跨 run 的稳定 join key：`(thread_id, checkpoint_ns, task_id)`（`_internal/_config.py:450-459` 的 `_PROPAGATE_TO_METADATA`；`task_id` 由 checkpoint+ns+step+name+triggers 做确定性 xxhash，`_algo.py:616-620`） |
| 增 | 子图层级第二份权威编码：`checkpoint_ns` 以 `\|` 分层（`_constants.py:87`，`NS_END=":"`）⇒ **比 span parent 可靠**（exporter 父子靠进程内注册表且有 stale 回收，`_otel_exporter.py:369-380,477-518`） |
| 限 | **动态边不可全还原**：`Send`/`Command`（PUSH）路径内嵌生产者路径可还原真实边；普通边与条件边（PULL）只有 `(PULL, node_name)`，`langgraph_triggers` 只有 `branch:to:<目标>` ⇒ 无源节点 |
| 限 | 静态拓扑不在 trace 里，须取 `Pregel.get_graph(xray=True).to_json()`（`main.py:845`；`Graph.to_json` 的 `Edge.conditional`，`langchain_core/runnables/graph.py:266,288`）或 Server `GET /assistants/{id}/graph` |
| 限 | 条件边未写 `path_map`/返回类型标注时，官方明示可视化**过近似**（`add_conditional_edges` 文档）⇒ Demo 编码规范强制 |
| 限 | `dotted_order` 不出站 ⇒ 同超步并发先后不可判定 ⇒ UI 不得画成串行 |
| 附加 | LangGraph Server 自带**另一套基础设施指标**（`langgraph_api/metrics_otlp.py`，`SERVICE_NAME=lsd_langgraph_api`，前缀 `lg_api_`；`GET /metrics` Prometheus 文本）⇒ 可接但**单列命名空间，禁与业务指标混算**（`plan §11 PL-6`）。★10-03 复核（LCD-10）：Agent Server 指标栈已于 2026-06-30 迁移至 OTel Prometheus client——`lg_api_http_requests_latency_seconds` 改名 `lg_api_http_requests_latency` 且**单位秒→毫秒**、pool 计数器加 `_total` 后缀、`lg_api_pending_runs_wait_time_*` 改为 run queue 直方图、可选专用 OTLP Prometheus 端口 9464（`LSD_PROM_METRICS_ENABLED`）、内部指标需 `EXPOSE_INTERNAL_METRICS_PROMETHEUS=true` ⇒ 若 LC-Q4 未来批复接入，**必须按 2026-06-30 之后的新命名与毫秒单位接**，抓取规则单独写 |
| 增（★10-03） | `add_node(trace_policy=...)`（langgraph 1.2.11，2026-08-11）可按节点控制追踪行为：高流量节点降采样降成本的可选项。**不影响本设计基线**（锁 1.2.9 无此参数），升级探针时顺带验证 |

**一句话结论**：接 LangChain 系不是"映射表活"，而是**三条通道 + 一类拓扑来源**的补齐；LangGraph 让路径图从"不可得"变成"可得但要两路合流"。

---

## 2. 目标架构（二期形态）

```
credit-mall LangGraph Agent (adapters/langchain-py + demo/credit-mall-langchain)
  ├─ langsmith[otel]  ── OTLP/traces ──┐
  ├─ 我方 BankCallbackHandler ─ OTLP/metrics ─┤→ 我方 Collector (4317/4318)
  ├─ 我方 SessionSink ── HTTP /api/v1/sessions/events → 中台（事务 Inbox/Outbox 侧）
  ├─ 我方 TopologyReporter ─ get_graph().to_json() → GraphTopologyPort → graph_topology
  └─ 应用日志 ─ OTLP/logs（或降级为 exception event 派生并标 WAITING_SOURCE）
                              ↓
              profile: langchain-v1（来源命名空间剥离 + python_repr 值格式）
                              ↓
   中台：system_key=credit-mall-lc │ 准入台账 │ 档④ PII 值级掩码 │ 双真值存储
```

与一期**共用**的东西（这就是 T0 先做的回报）：注册表、profile 机制、台账、掩码层、拆列与失败降级、`AGT-016~022`/`RUN-013/015` 等待登记目录项、`ai.agent.model.call.count` 新指标（一期为 openJiuwen 的 `operation.count` 建，二期 LangChain 直接复用同一 ID）。

---

## 3. 交付物（5 项采集侧 + 3 处共享判定）

采集侧 5 项不往 Java 里加框架名常量。下面三处是共享判定，**必须改**，否则 recorder 有数、页面仍空（`60` §0 N4/N5/N6）：

- `TraceQueryService.normalizeSpanKind`：认 `gen_ai.span.type` / `gen_ai.operation.name` / `gen_ai.tool.name`
- `recording-rules.yml` 与 `RecordingRuleDerivedQuery`：外来直方图要绑上目录 ID，秒要换成毫秒
- `tvdModel.js`：`gen_ai.input.messages` 的 JSON，以及 `gen_ai.usage.*` token 键

| # | 交付物 | 位置 | 依赖 |
|---|---|---|---|
| 1 | `semantic-mapping/langchain-v1.yaml`：`langsmith.*` 命名空间剥离 + `gen_ai.*` 旧命名别名 + `python_repr` 值格式声明 | `observability/backend/.../semantic-mapping/` | T0-2 |
| 2 | **`BankCallbackHandler`（指标 recorder）**：`on_chat_model_start/on_llm_end/on_tool_start/on_tool_end/on_llm_error/on_tool_error` → OTLP metrics（CUMULATIVE 优先，标签对齐目录 `allowed_tags`/`fixed_tags`） | `adapters/langchain-py/` | T0-3 |
| 3 | Collector pipeline 片段：来源识别（`service.name=credit-mall-lc-agent`）+ 健康噪声过滤 + PII 值级掩码 + 出口指向 9090 | `observability/otel-collector/` | T0-4 |
| 4 | **Session 事件生产者**（snake_case 15 字段，含 `graph_run_id` / `resume_of_graph_run_id`）+ **HITL 关联器**（用 `(thread_id, checkpoint_ns, task_id)` 把恢复后的新 trace 接回被中断那次） | `adapters/langchain-py/` | T0-1 |
| 5 | **拓扑采集器**：`get_graph(xray=True).to_json()` → `GraphTopologyPort.upsert()`（Server 模式改 `GET /assistants/{id}/graph`）；前端路径图改为"拓扑骨架 ⊕ 实测节点序列"两路合流 | `adapters/langchain-py/` + 前端 `components/trace-detail/` | T0-5 的 `graph_topology` 接口 |

**明确不做**（二期范围外）：LangGraph Server 指标接入、成本核算替代 LangSmith dashboard、openJiuwen α 拓扑（`51 §11 MIG-010` 已摘除）、AI 洞察（后置，等 ①②⑤ 齐）。

---

## 4. 契约（引用既有，不新造）

| 契约 | 来源 | LangChain 侧填法 |
|---|---|---|
| 属性契约（硬/软清单） | `45 §3` | 硬键改由 `langsmith.metadata.*` 与 `gen_ai.*` 双供；`agent.layer` 由 callback 打（LangGraph 用 `langgraph_step`+`langgraph_node` 推层级） |
| 指标契约 | `metric-catalog-v1.yaml` + `52 §B1` 新增族 | 见 §5 映射表；**新增 1 条** `ai.agent.model.call.count`（一期已为 openJiuwen 建，二期复用） |
| 会话事件契约 | `51 §4.3`（snake_case 15 字段） | 原样；`trace_id`=OTel traceId（一次 run），`graph_run_id`=根 run_id，`resume_of_graph_run_id`=由 join key 反查上一次。缺业务 `metadata.session_id` 时拒发并告警，不以 LangSmith project 或公共 `UNKNOWN` 会话代替 |
| 日志契约 | `45 §3` / `04` | 无原生 OTLP logs ⇒ 显式声明来源为"派生"或 `WAITING_SOURCE` |
| 内容策略 | **档④**（`55 §4.4`） | 正文保留；PII 值级掩码在 L-c + Collector，规则同源 |
| 准入 | `55 §4.3` | 未映射名一律进 `obs_metric_rejection`，LangChain 侧不得出现"看起来有数但没目录身份" |

---

## 5. 五能力 × 可得性（本设计的核心承诺，验收按此判）

✅ 现成 / 🔶 需交付物补齐 / ⛔ 不可得（必须显示 `NOT_IMPLEMENTED` 或 `WAITING_*`，禁止 0）

| 能力 | 纯 LangChain | LangGraph | 依据 |
|---|---|---|---|
| ①总览大屏 | 🔶 recorder **再加** recording rule 与单位换算后，确定可亮 REL-016；REL-005/RUN-024 有条件；RUN-004 不承诺 | 🔶 同左 | 只写入 `metric_fact` 不够。默认查询走 Prometheus 的 `workbuddy_*` 规则（`60` §0 N4） |
| ②指标全景 | 🔶 recorder + `langchain-v1` 映射 | 🔶 同左 + 节点级维度 | ⛔ `RUN-004` TTFT（`new_token` 被过滤）；⛔ `AGT-016~018`（无 skill 概念） |
| ③会话回放 | 🔶 #4 生产者 | ✅+🔶 同左，HITL 用 join key 串 | ⚠️ 误用 `langsmith.trace.session_id` 会把所有会话并成一个 |
| ④链路追踪 | 🔶 trace 结构在，但**瀑布图默认看不到工具/Agent span**（`60` §0 N5） | 🔶 同左 + L1 节点视图需 5 键映射 + #5 拓扑合流 | 原因：`WATERFALL_SPAN_KINDS` 丢弃 kind=`OTHER`；`normalizeSpanKind` 不读 `gen_ai.span.type`；工具键找 `tool.name` 而非 `gen_ai.tool.name` ⇒ 必须改 kind/键判定（`58 §D-0`）；⛔ 同超步并发先后不可判定；PULL 条件边无源节点 |
| ⑤日志检索 | ⛔→🔶 需应用侧 OTLP logs；否则由 `exception` event 派生并标 `WAITING_SOURCE` | 🔶 Server 模式可另接 `lg_api_*`（基础设施类，单列） | LangChain 无 OTLP logs |
| ⑥AI 洞察 | 后置 | 后置 | 依赖 ①②⑤ 稳定后 |

**目录侧承诺**（不编 ID，逐条给处置）：

| 我方指标 | LangChain 来源 | 处置 |
|---|---|---|
| `RUN-005` 大模型调用平均耗时 | recorder `gen_ai.client.operation.duration` histogram（callback 计时） | 亮 |
| `ai.agent.model.call.count`（新） | recorder `gen_ai.client.operation.count` | 亮；**一期为 openJiuwen 建，二期复用** |
| `RUN-011` / `RUN-012` 输入/输出 token | recorder 读 `on_llm_end` 的 `usage_metadata` | 亮（真模型轨）；⚠️ fake LLM 可能不产 usage → `plan §11 PL-1`，CI 必须双轨 |
| `RUN-004` TTFT | — | **`NOT_IMPLEMENTED`** |
| `AGT-020/021/022` 工具耗时/次数/错误 | recorder（`on_tool_start/end/error`）+ span 属性交叉核验 | 亮 |
| `AGT-016~018` Skill 族 | 无对应概念 | **`NOT_IMPLEMENTED`**，不得用工具指标顶替 |
| `RUN-013/015` 工具/技能 token 归因 | LangChain 无 skill；工具级 token 多数模型不返回 | `WAITING_SOURCE`（除非模型 usage 带 per-tool 明细） |
| `RUN-002` 的 error 序列 | recorder（错误时打带 `result=error` 的序列） | ⚠️ 错误计数**不得**映到 `REL-005`（那是比率，由 `RUN-002{result=error} / REL-016` 算出）；时长**不得**占用 `REL-001`（峰值 TPS）——`60` §0 N2/N8 |
| `REL-016` 接口总请求量 | recorder + `metadata` 维度 | 亮（唯一确定可亮项，`60` §0） |
| QLT/BUS/USG 族 | Demo 可以发自己的业务事件来验通道 | **禁止**映射到手机银行的 `BUS-012`、`USG-001`、`QLT-*`。那些 ID 的口径是页面浏览和办理漏斗。积分事件用新目录项，或先进 `UNMAPPED` 台账。未建目录前大屏这些卡保持缺失 |
| RAG 族 | 取决于 Demo 是否接检索 | **目标形态**需有检索节点，才能验 RAG 族；LC-Q2 已裁决「必须」（2026-10-05），但按「分两步走」当前载体先不接，对应验收标未执行，不能把本行目标当成已批准施工 |

> **★2026-10-05 更正（幽灵 ID）**：上表与 `58 §B` 曾引用 `RUN-013`，但 **96 条目录中不存在该 ID**（实测 `grep -c "RUN-013" src/main/resources/observability/metric-catalog-v1.yaml` → `0`）。行内文字保留作历史，**判断以「RUN-013 不存在」为准**：不得写入任何 profile 的 `match_rules` 或 `forbidden_metrics`。同批实测：`AGT-020/021/022`、`ai.agent.model.call.count` **同样不存在**（`LC-Q1` 已裁决不新增）。

---

## 6. 阶段与出口门（二期）

| 阶段 | 内容 | 出口门 |
|---|---|---|
| L0 前置 | 一期 G1/G2 已过；`langchain-v1` **草稿** profile 已过 schema 校验（`55 V9`） | G-L0 |
| L1 载体 | `demo/credit-mall-langchain`（LangGraph：条件边 + `Send` 扇出 + interrupt HITL + 子图，条件边强制 `path_map`）+ 纯 chain 对照版；fake/真模双轨 | **G-L1**：双轨各跑通一条完整业务链路，canary 可注入 |
| L2 通道 | #2 recorder + #4 Session 生产者 + #3 Collector 片段 | **G-L2**：recorder 指标与 span 属性**互相对账一致**（同源不同路，数值必须相等） |
| L3 拓扑 | #5 拓扑采集器 + 前端两路合流 | **G-L3**：五种路径形态逐条对上；并发不可判处显示"并行/未知" |
| L4 合规 | 档④ PII 掩码双路一致性（Collector 与 L-c 同 canary） | **G-L4 = G2**：敏感串 0 残留 **且** 过度脱敏 0 命中 |
| L5 全量 | 双系统并存回归（LangChain 与 openJiuwen 同库不串）+ 存量 96 条目录无损 + 性能 | **G-L5 = G5** |

---

## 7. 工作量

| 项 | pd |
|---|---|
| #1 profile + 别名与 repr 解析验证 | 3-4 |
| #2 recorder（指标 + 目录对齐 + 双轨） | 5-7 |
| #3 Collector 片段与同源规则 | 1-2 |
| #4 Session 生产者 + HITL join key 关联器 | 4-6 |
| #5 拓扑采集器 + 前端两路合流改造 | 5-8 |
| Demo 载体（LangGraph 主版 + chain 对照 + 双模 + canary） | 6-10 |
| 测试（≥120 条 + 双端对账 + CI 双轨） | 25-35 |
| **合计** | **49-72**（与 `plan §3` T1-T4 的 53-77 同量级，差异来自 recorder 与拓扑部分被一期共用摊薄） |

---

## 8. 风险（增量，不重复一期 R 系列）

| # | 风险 | 缓解 |
|---|---|---|
| LC1 | fake LLM 不产 `usage_metadata` ⇒ "token 恒为 0"假通过 | 真模轨为必须项；CI 断言 fake 轨**不得**产出 token 类断言（`plan §11 PL-1`） |
| LC2 | LangSmith OTel 参数换代（`otel_enabled` 下个 minor 删除）；0.13→0.14.x 起连续变更 OTel 导出（prompt/completion 改 JSON 字符串、tool_call_id 修复，见 LCD-9/LCD-10） | 锁三包版本（1.2.9/0.13.0/1.6.4）；升级一律走独立探针（LC-Q5），探针必跑 §6 G-L2 对账 + MAP 组回归；profile 带 `requires_versions` 元信息 |
| LC3 | 误用 `langsmith.trace.session_id` 当业务会话 ⇒ 全量会话并成一个 | profile 显式**拒绝**该键做会话键（映射到 `project` 类属性）；用例 SES-LC-02 专测 |
| LC4 | `langgraph_triggers`/`path` 是 Python repr，`json.loads` 抛错 → 整条 L1 视图失效 | `ValueFormat.PYTHON_REPR` 受限解析 + 解析失败回落原值并记 `VALUE_FORMAT_FALLBACK` |
| LC5 | exporter 父子依赖进程内注册表且 stale 回收 ⇒ 长异步 run 掉链、孤儿 span | 层级以 `checkpoint_ns` 的 `\|` 分层为准；台账加"孤儿 span 计数"；对账含"span 数 vs 期望数" |
| LC6 | BatchSpanProcessor 队列溢出静默丢样 | 显式调 `max_queue_size`/`max_export_batch_size`；G-L2 对账含丢弃计数断言 |
| LC7 | 双记录：recorder 与 LangSmith span 各计一次同名指标 | 单一记录方原则：**数值真值来自 recorder，span 只做交叉核验**；用例 MET-LC-07 断言不翻倍 |
| LC8 | LangGraph Server `lg_api_*` 与业务指标混算 | 独立命名空间 + 目录项标注 `source=infra`，大屏与告警默认不取 |
| LC9 | 条件边未写 `path_map` 导致拓扑过近似 | Demo 编码规范强制；G-L3 断言"候选边数 == path_map 声明数" |
| LC10 | semconv 键名持续漂移（`gen_ai.*` 全 Development、迁独立仓 `semantic-conventions-genai`；`operation.name` 枚举 9→18、`total_tokens` 拟移除），新版本键变更会击穿现有 profile | profile `alias_groups` 对新旧键**双写**长期化（如 `gen_ai.request.model` / `gen_ai.system` 旧键保留）；三包任一升级时同步重跑 MAP 组全量回归；年度复核 semconv 仓 changelog |

---

## 9. 待主人裁决

> **★2026-10-05 已裁决**（按主人授权自行判断并知会）。依据四条判据：①不造假；②不双计；③不击穿既有治理；④能立刻验证的先做。评审全文见 `docs/reviews/observability/LangChain与Dify设计评审与裁决-1005.md`。

| # | 事项 | 原建议 | **裁决** | 理由与落地 |
|---|---|---|---|---|
| LC-Q1 | `ai.agent.model.call.count` 等新增目录项是否一期就随 openJiuwen 一起建（二期复用） | 是 | **驳回「新增」，改为不新增** | 实测 96 条目录中**无** `ai.agent.model.call.count`，且 `AGT-020/021/022` 也不存在。目录是工作簿生成的单一真值（`36`），新增须改工作簿并走发布闸门，而**当前发布闸门本身被堵**（`instrumentDescription` 96/96 缺 ⇒ `publish` 必抛）⇒ 新增不可执行。`gen_ai.client.operation.count` 因此**不映射**，走 `UNMAPPED` 台账；`REL-018`（模型调用错误率）在本来源标 `WAITING_SOURCE`。`DD-L1` 由「挂账（依赖一期）」改为「已裁决：不新增」 |
| LC-Q2 | Demo 是否必须包含 RAG 节点与业务事件（决定 QLT/BUS 族是否可验） | 必须 | **接受「必须」，分两步走** | 目标形态必须含检索节点，否则 RAG 族永远不可验；但**先交不含 RAG 的可跑载体**（离线契约 + 锁定 SDK 后补检索节点），RAG 相关用例在检索节点接入前标「未执行」，不预设通过 |
| LC-Q3 | 日志通道选「应用侧 OTLP logs」还是「exception event 派生」 | 前者 | **接受前者，本期只承诺「进程内记录 + 通道化接口」** | 信创环境可能禁装 SDK ⇒ 「派生 + `WAITING_SOURCE`」必须保留为降级预案且要**真写出来**，不能只写在文档里。不把该选型写成「已定」，因部署环境未确认 |
| LC-Q4 | LangGraph Server 指标是否本期接 | 不接 | **同意不接** | `lg_api_*` 属基础设施类，2026-06-30 已迁 OTel Prometheus client（秒→毫秒、`_total` 后缀、9464 端口）⇒ 三期若接须按新命名重写采集口径。登记为可选增强 |
| LC-Q5 | 三包是否升级到上游最新（langgraph 1.2.12 / langchain-core 1.6.5 / langsmith 0.14.4） | 不升 | **同意不升，且升级探针加一条验收物** | 锁 1.2.9/0.13.0/1.6.4 完成二期。0.14.x 连续变更 OTel 导出 ⇒ 探针除 `G-L2` 对账 + MAP 回归外，**必须新增「0.14 序列化兼容」用例**（掩码正则对 JSON 字符串仍命中、瀑布属性解析不破）。`DD-L12` 裁决为「确认执行」 |

## 10. 问题处理及跟踪记录

| # | 日期 | 发现 / 冲突 | 处置 | 状态 |
|---|---|---|---|---|
| LCD-1 | 2026-09-22 | `53 §6.1/§6.2` 早期版本把 LangChain 判为"自带 OTel GenAI 语义约定 span、采样默认丢数需改 1.0" | 按官方文档 + wheel 源码复核后重写（`53 §11 T-12`）；本文 §1 为其展开 |
| LCD-2 | 2026-09-22 | 我一度提出"用 spanmetrics 从 span 派生指标即可" | 否掉：token/成本是 attribute 不是 metric，spanmetrics 派生不出；主方案改为 recorder，spanmetrics 仅补时延类 |
| LCD-3 | 2026-09-22 | `plan §5` 预留 `57`/`58` 编号，但一期先做 openJiuwen | 本文仍按预留编号出稿（设计先行、施工在后），并已在 `00 §5` 登记 |
| LCD-4 | 2026-09-22 | 核查手段限制：LangChain 系证据取自 PyPI wheel 解包与官方文档，未从 git 源码核 | 结论按 §版本基线成立；`requires_versions` 元信息入 profile 以便日后复核 |
| LCD-5 | 2026-09-22 | 二期与一期共用目录项与 `graph_topology` 接口，存在"一期把接口写成只服务 openJiuwen"的风险 | 由 `55 §2.1` 的 P1-a/P12/P13 防绑定项兜底；本文 §3 的 #5 是 P12 的**首个真实消费方**，即验证即约束 |
| LCD-6 | 2026-09-22 | 审核：§3 原写「不改内核」，与 `60` 的 kind/规则/JSON 三处必改冲突；积分事件示例占用 `BUS-012` | 改为「不新增框架名常量，三处共享判定必改」；业务事件不得占用手机银行漏斗 ID |
| LCD-7 | 2026-09-22 | 施工时 `§9` LC-Q1～Q4 仍无批复。`AGT-020/021/022` 不在 96 条目录里 | 不新增目录项，不接 RAG，不接 LangGraph Server。日志通道只交付进程内记录，不把 LC-Q3 的选型写成已定。工具指标保持未映射。`RUN-004` 与 `AGT-016～018` 走 `NOT_IMPLEMENTED` | 未批复（**已被 LCD-12 覆盖：2026-10-05 LC-Q1～Q5 全部裁决**） |
| LCD-8 | 2026-09-29 | 旧载体离线 AST 契约通过，但锁定版 SDK 上 `StateGraph(dict)` 的并发根状态使 `get_graph(xray=True)` 报 `InvalidUpdateError`；无 checkpointer 时 `Command(resume=...)` 报错；真实 `to_json()` 丢 `path_map`。原 sink 在业务 session 缺失时还会发 `UNKNOWN`，有串会话风险 | 先以现有 TOP/HIT/SES 用例补本地真实 SDK 测试，再修为字段级状态/reducer + checkpointer + 子图输出 schema；拓扑发布要附显式条件路由清单并逐边核验；会话键缺失拒发告警。仅本地 SDK/port 合同，未证明 OTLP→平台→UI | 局部闭合，整体验收开放 |
| LCD-9 | 2026-10-03 | 社区文档/版本复核（用户要求）：§1 既有 13 条结论中 11 条获官方文档/发行注记证实；`task_id` 用 xxhash、`get_graph` 结构属源码级结论无法在线复核，保留原 wheel 实测依据（LCD-4 同理）。新发现：① langsmith 0.14.x 自 09-21 起连续 minor 变更 OTel 导出（prompt/completion 改 JSON 字符串序列化、tool_call_id 修复、新增 `trace_policy` 配置）；② semconv `gen_ai.*` 全部 Development 且已迁独立仓 `semantic-conventions-genai`，`operation.name` 枚举 9→18、`total_tokens` 拟移除；③ `LANGSMITH_TRACING_MODE` 优先级为 tracing_mode > otel_enabled > env > legacy `OTEL_ENABLED`，官方文档滞后于代码；④ semconv 已定义 TTFT 指标 `gen_ai.client.operation.time_to_first_chunk`；⑤ LangSmith 官方另有 thread 级 API / Trajectories 等会话级产品动作（走 LangSmith API，非 OTel，与本文通道无冲突）| §1 事实表更新（1 行修订 + 3 行新增）；LC2/LC10 风险与 LC-Q5 裁决项新增；RUN-004 维持 `NOT_IMPLEMENTED`（semconv 有 TTFT 标准命名但 LangSmith 0.13 未导出，TTFT 仍不可得）；我方走 OTel 不直连 LangSmith API，SmithDB SDK 迁移不影响本设计 | 已处置 |
| LCD-10 | 2026-10-03 | LangGraph Agent Server（原 Platform）2026-06-30 起将指标栈从自研 `/metrics` 迁到 OTel Prometheus client：`lg_api_http_requests_latency_seconds` 改名并秒→毫秒、`_total` 后缀、默认 9464 端口、由 `EXPOSE_INTERNAL_METRICS_PROMETHEUS` 开关 | 维持 LC-Q4 不接；若三期接，按新命名重写采集口径（见 §1 表 lg_api_* 行），不得沿用旧秒口径 | 已登记 |
| LCD-11 | 2026-10-03 | 新机会登记（均为可选增强，不进二期范围）：① `trace_policy`（langgraph 1.2.11+）可统一采样策略；② semconv TTFT 标准命名 `gen_ai.client.operation.time_to_first_chunk` 为 RUN-004 未来点亮路径；③ traceloop/OpenLIT/OpenInference 生态同为 span-derived metrics 路线，反证 recorder 自采架构选择正确，可作对照信源 | 三项均登记不实施；RUN-004 待 langsmith 上游导出 TTFT 后由升级探针（LC-Q5）顺带验证 | 已登记 |
| LCD-12 | 2026-10-05 | **评审 + 裁决**：`§9` LC-Q1～Q5 全部裁决（见 §9）；发现 **幽灵 ID `RUN-013`**（本文件 §5 与 `58 §B` 引用，但 96 条目录中不存在）与 **profile `redaction:` 块无后端消费者**（掩码执行点在 Collector/前端，改 YAML 不等于改行为）。另实测 **`adapters/langchain-py/.venv` 是空壳**（无 `Lib/site-packages`）⇒ 锁定 SDK 的本地运行当前不可复现 | §5 加失效标记；`58` 同批更正；`LC-Q1` 裁决为**不新增目录项**（发布闸门被堵）。`G-L1` 双轨运行标 `BLOCKED`（需先按 `requirements.lock` 装包）。评审全文见 `docs/reviews/observability/LangChain与Dify设计评审与裁决-1005.md` | 已处置 |
| LCD-13 | 2026-10-05 | **跨框架共享判定已落地**（与 Dify 三期共用）：`TraceQueryService.genAiSemanticKind` 增加 `gen_ai.span.kind` 探测（Dify 值域 `LLM/RETRIEVER/TOOL/TASK` → `GEN_AI/RAG/TOOL/GRAPH_NODE`），与 `gen_ai.span.type`（LangSmith 值域）**按键存在性 + 值域联合判定**；两键同在以 Dify 键优先并告警。Dify 键值域刻意窄化，跨框架写入不误伤 | `TraceWaterfallSemanticTest` +4 用例（含 Dify 三值域进瀑布、OTHER=0），**14/14 PASS**；告警路径实测触发。`58 §D-0` 为同一函数，Dify 增量叠加其上（`DFY-Q6` 裁决：该判据串行） | 已落地 |
