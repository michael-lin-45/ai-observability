# 58 · LangChain 与 LangGraph 业务系统适配 · 开发详细设计（二期）

> **WP-10.2 入口更新**　原适配器目录单独承担商城全部检查的描述已失效。按[测试入口](../../../../scripts/split/README.md)分别运行 P-langchain、A-langchain 和 joint.py --mall。业务图的真实 Runnable、推荐、Send 和恢复转入 demo/credit-mall-langchain/tests/test_graph.py，适配器保留真实 SDK 回调计时。禁用业务链和实际图路由发布由联合入口验证。 原案编号和实链路判据不变。

**配套**：设计 `57`（总体）· 计划 `docs/plans/…-20260922.md` T1-T4 · 前置 `55`/`56`（T0）

> ★**2026-09-29 前向注**：本批（`71 v2.2` / `72 v1.14`）为 **Studio 一期后端轨 A 探针**裁决，**不触及本文任一接口/落点/阈值**。仅一处需知：涉及「上游观测应用与我方关系」的表述，**唯一口径见 `71 §3.6`**（有限交集 + 数据源/治理面/查询合同不同），**不得单独引用『数据面不重叠』或『数据面零交集』**。
>
> ★**2026-10-03 前向注（v1.2）**：社区文档/版本复核结论见 `57 v1.2`（LCD-9～11）。对本文的影响仅三处：① §A0 版本锁维持 1.2.9/0.13.0/1.6.4 不变，0.14.x 升级走独立探针（`57 §9 LC-Q5`）；② §B `alias_groups` 的新旧键双写是**长期机制**（semconv `gen_ai.*` 全 Development、独立仓演进，`57 §8 LC10`）；③ `RUN-004` TTFT 维持 `NOT_IMPLEMENTED`（semconv 虽已定义 `gen_ai.client.operation.time_to_first_chunk`，但锁定版 langsmith 未导出）。**不触及本文任一接口/落点/阈值**。

| 项 | 值 |
|---|---|
| 文档类型 | 开发详细设计（代码级） |
| 版本 | v1.2 / 2026-09-22（v1.2 修订 2026-10-03，社区文档/版本复核） |
| 施工位置 | 新目录 `adapters/langchain-py/`、`demo/credit-mall-langchain/` + `observability/otel-collector/` + 前端 `tvdModel.js` / `InspectorPanel.jsx` / `SessionViewerPage.jsx` + `TraceQueryService.normalizeSpanKind` + `recording-rules.yml` |
| 不动 | `src/main/java/com/mobileagent/**` 手机银行业务侧不动。平台侧只改 §D 列出的共享判定，不新增框架专有指标名常量 |
| 证据口径 | LangChain 系结论出自官方文档 + PyPI wheel 解包（langgraph 1.2.9 / langsmith 0.9.8、0.13.0 / langchain-core 1.6.4），**行号为 wheel 内路径**，施工首日以锁定的 `requirements.lock` 复核 |
| 状态 | 适配包与 `demo/credit-mall-langchain` 已落地离线契约，2026-09-29 加锁定 SDK 的载体级局部运行；尚无 Collector/平台/页面 E2E。★2026-10-05：LC-Q1～Q5 **已裁决**（见 `57 §9` 与 `docs/reviews/observability/LangChain与Dify设计评审与裁决-1005.md`）；`§D-0` 跨框架 kind 联合判定已落地并过 14/14 单测，`§B` 幽灵 ID `RUN-013` 已加更正注。⚠️ 实测 `adapters/langchain-py/.venv` 空壳 ⇒ 双轨运行标 `BLOCKED`（评审记录 P-6） |

> 施工前读 `00` 与 `60`。口径冲突以 `60` §0 为准，其次 `55`/`56`/`57`。

---

## A. `adapters/langchain-py/`（我方交付的 Python 包）

### A0 包结构与版本锁

```
adapters/langchain-py/
├── pyproject.toml              # 包名 bank-langchain-obs，版本 0.1.0
├── requirements.lock             # ★ 锁 langchain-core / langsmith / langgraph 三版本号（57 §1 换代风险）
├── bank_obs_lc/
│   ├── config.py                 # 环境变量集中读取，禁止依赖 SDK 默认值
│   ├── metrics.py                # BankCallbackHandler 的 instrument 定义与 recorder
│   ├── callbacks.py              # BankCallbackHandler(BaseCallbackHandler)
│   ├── session_sink.py           # 15 字段事件 + 有界队列 + 重试 + DEAD（复用 52 §A2 形态）
│   ├── hitl.py                   # (thread_id, checkpoint_ns, task_id) 关联器
│   ├── topology.py               # get_graph(xray=True).to_json() → GraphTopologyPort
│   ├── node_map.py               # langgraph_* 5 键解析（含 python_repr）与层级判定
│   └── business_events.py        # 积分商城域事件字典（走 53 P4 配置化）
└── tests/                        # 单元 + 离线双轨（见测试方案 L1）
```

**配置项（全部显式设值，`config.py` 缺值即启动告警，不静默）**

| 变量 | 默认 | 说明 |
|---|---|---|
| `BANK_LC_ENABLED` | `true` | 关时回调与 sink 全 no-op，业务不受影响（对齐 `52` 的扩展缺失不影响对方原则） |
| `LANGSMITH_TRACING` / `LANGSMITH_TRACING_MODE` | `true` / **`otel`** | ⚠️ 用**新键**；`LANGSMITH_OTEL_ENABLED`/`OTEL_ONLY` 已 legacy，禁止出现在部署清单 |
| `LANGSMITH_PROJECT` | 必填 | 决定 `langsmith.trace.session_id`（=project）——**只作项目名，绝不当业务会话**（LC3 风险） |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | `http://<collector>:4318` | langsmith 依赖 `exporter-otlp-proto-http`，走 HTTP；metrics/logs 各自 endpoint 可分设 |
| `OTEL_SERVICE_NAME` | `credit-mall-lc-agent` | ★ 必须与 `obs_system.resource_service_names` 注册值一致，否则全落 `UNKNOWN`（I-1） |
| `OTEL_RESOURCE_ATTRIBUTES` | `deployment.environment.name=credit-mall,app.id=credit-mall` | 与一期同款 Resource 约定 |
| `LANGSMITH_TRACING_SAMPLING_RATE` | 不设=100% | 部署清单显式写 `1.0` |
| `BANK_LC_SPAN_QUEUE_SIZE` | `8192` | `BatchSpanProcessor.max_queue_size`；默认 2048 在压测下会溢出丢样（LC6） |
| `LANGSMITH_HIDE_INPUTS` / `_OUTPUTS` / `_METADATA` | **`false`** | 档④：正文保留；PII 由 Collector 与中台 L-c 掩码（`55 §4.4`） |
| `BANK_LC_INGEST_URL` / `BANK_LC_INGEST_TOKEN` | 必填 | 会话与业务事件入口；token 缺失即失败关闭并告警（不静默） |
| `BANK_LC_TOPOLOGY_MODE` | `auto` | `auto`\|`static_api`\|`server_api`（Server 部署走 `GET /assistants/{id}/graph`） |

### A1 指标 recorder（交付物 #2，**最关键**：LangChain 不产 metrics）

**实现**：`BankCallbackHandler(BaseCallbackHandler)` 挂 6 个钩子，OTel `MeterProvider` + `PeriodicExportingMetricReader`（interval 15s）导出 OTLP metrics；**temporality 固定 CUMULATIVE**（我方 `applyCounterDelta:324-350` 已能按 series 归一，避免与一期 openJiuwen 口径分叉）。

| instrument（canonical_name） | 类型 | 我方指标 ID | 打点钩子 | 标签（必须在目录 `allowed_tags` 内） |
|---|---|---|---|---|
| `gen_ai.client.operation.count` | COUNTER | **`ai.agent.model.call.count`（一期新建，二期复用）** | `on_llm_end` / `on_llm_error` | provider, model, error.type |
| `gen_ai.client.operation.duration` | HISTOGRAM(**秒**) | `RUN-005` | `on_chat_model_start`→`on_llm_end` 计时 | provider, model |
| `gen_ai.client.token.usage` | COUNTER(tok) | `RUN-011`/`RUN-012`（按 `gen_ai.token.type`） | `on_llm_end.response.llm_output.usage_metadata` | gen_ai.token.type, model |
| `gen_ai.tool.call.count` / `duration` / `error.count` | COUNTER/HISTOGRAM | `AGT-021`/`AGT-020`/`AGT-022` | `on_tool_start`/`on_tool_end`/`on_tool_error` | gen_ai.tool.name, error.type |
| `credit.mall.<event>.count` 等业务计数 | COUNTER | 由目录 `BUS-*` 项映射 | `business_events.py` | intent, business.result.code |

**四条实现纪律**

1. **单一记录方**（LC7）：数值真值只由 recorder 产，span 属性仅用于**交叉核验**；CI 断言"一次 LLM 调用 → `operation.count` 增量恰为 1"。
2. **usage 可能缺失**：`usage_metadata` 为 `None` 时**不打 0 值点**，改为记 `metric_observation_skipped(reason=usage_missing)`；否则 fake 轨会造出"token=0"的真值（PL-1 + I-4）。
3. **成本自算**：价表在 `business_events.py` 内以配置文件加载（不依赖 LangSmith SaaS dashboard）；无价表模型 → 成本指标 `WAITING_EXTERNAL`。
4. **标签基数闸门**：`model`/`tool.name` 之外禁止放开箱可枚举维度（`MAX_TAG_VALUE_LENGTH=128`、`MAX_QUERY_TAGS=8`，`BackendMetricCatalog:32-33`）；违规标签在 recorder 侧丢弃并告警。
5. **单位**：直方图按秒导出。我方 RUN-004 的 Prometheus 规则按毫秒。入库或 recording rule 必须显式换算，并在响应里带单位。禁止靠数值「看起来像毫秒」碰巧对齐（`60` §0 N4）。禁止把错误计数写成 REL-005，禁止把时长写成 REL-001。

### A2 会话事件生产者（#4，复用 `51 §4.3` 的 15 字段契约）

```python
def emit_turn_started(run_ctx):  ...   # snake_case 15 字段，与 SessionEventIngestRequest 一致
def emit_turn_completed(...):    ...
```

| 字段 | LangGraph 取值 |
|---|---|
| `session_id` | `config["metadata"]["session_id"]`（★ **不是** `langsmith.trace.session_id`，LC3）；缺失时**拒发并记告警/台账**，不生成公共 `UNKNOWN` 会话 |
| `turn_id` / `sequence` | 每次 `invoke/astream` 一个 turn；同 session 内单调递增 |
| `trace_id` | 当前 OTel traceId（一次 run 一个，HITL 恢复会是新值） |
| `graph_run_id` | 根 run_id |
| `resume_of_graph_run_id` | 由 `hitl.py` 反查（见 A3）；非恢复则 `null` |
| `graph_id` | `Pregel.get_name()` 或 Server 的 `assistant_id` |
| `payload_ref` / `safe_projection` | 正文走 payload 存储 + 摘要投影，**身份用稳定哈希**（对齐 `ID-02/03`） |

失败语义与一期同款：有界队列 + 指数退避重试 + 毒消息进 `DEAD` 不重投 + 不阻塞业务（`52 §A2` 纪律）。

### A3 HITL 关联器（把"恢复后的新 trace"接回"被中断那次"）

```python
JOIN_KEY = ("thread_id", "checkpoint_ns", "task_id")   # 均来自 langsmith.metadata.*
# _PROPAGATE_TO_METADATA 使三者成为 span attribute（_internal/_config.py:450-459）
# task_id 由 (checkpoint_id, checkpoint_ns, step, node_name, PULL, triggers) 确定性 xxhash（_algo.py:616-620）
```

流程：`interrupt()` 触发时把 `(thread_id, checkpoint_ns, graph_run_id)` 写本地映射表（sqlite，与 sink 同库）；`Command(resume=...)` 的新 run 起来时按 `thread_id` 查回**上一个** `graph_run_id` 填入 `resume_of_graph_run_id`。⚠️ 已知：**恢复后重跑同一节点得到同一 `task_id`** ⇒ 去重键必须是 `(graph_run_id, task_id)` 而非 `task_id`，否则会把恢复轮次误判为重复事件。

### A4 拓扑采集器（#5，P12 的首个真实消费方）

```python
def report_topology(app, system_key, graph_id, conditional_routes):
    # TopologyReporter 内部调用 app.get_graph(xray=True).to_json()。
    # 锁定版实测 JSON 仅留 conditional=true，不带源 path_map；发布清单必须另传。
    # 逐条条件边核对 target，缺失/过期 ⇒ 抛错（LC9）；同载荷跳过 upsert。
    return TopologyReporter(topology_port).report_app(
        app, system_key, graph_id, conditional_routes=conditional_routes
    )
```

- **revision 单调**：同一 `graph_id` 每次发布 `revision+1`，读侧取最大；
- **Server 模式**：`BANK_LC_TOPOLOGY_MODE=server_api` 时改 `GET /assistants/{assistant_id}/graph`（子图 `/subgraphs/{namespace}`）；
- **合流算法**（前端/服务侧）：路径 = 拓扑骨架 ∩ 实测节点序列，边分类三类 —— `declared+traversed`（实线）、`declared+untraversed`（淡灰候选）、`traversed 但无源节点`（**虚线+"来源未采集"标记**，对应 PULL 边不可判定）；
- 同超步并发：`dotted_order` 不出站 ⇒ 同 `langgraph_step` 的多节点**必须并列呈现**，禁止按开始时间排成串行（I-4）。

### A5 节点映射与 python_repr 解析（#1 的运行时消费方）

```python
KEYS = ["langgraph_step","langgraph_node","langgraph_triggers","langgraph_path","langgraph_checkpoint_ns"]
```

| 键 | 值形态 | 解析 |
|---|---|---|
| `langgraph_step` / `node` | int / str | 直取；`node` 可重名 ⇒ 节点身份用 `(step, node, checkpoint_ns)` |
| `langgraph_triggers` / `path` | **Python repr 元组字符串**，如 `"('__pregel_pull__', 'node_a')"` | 受限解析器（`56 §B3`）；**禁止 `json.loads`、禁止 eval**；失败回落原串 + 记 `VALUE_FORMAT_FALLBACK` |
| `langgraph_checkpoint_ns` | 形如"父图&#124;子图:task_id"（层级分隔符为竖线 `NS_SEP`，段尾为冒号 `NS_END`） | 层级判定**首选**此键按竖线切分（`NS_SEP`），span parent 仅辅证（LC5） |

### A6 业务事件与日志通道（#4/#7）

- 业务事件：积分兑换等事件名走配置字典，**不得**映射到 `BUS-012` / `USG-001` / `QLT-*`。目录未登记前进 `UNMAPPED` 台账，大屏对应卡保持缺失（`60` §0 N1、`57` §5）；
- 日志：应用侧 `opentelemetry-sdk` log provider → OTLP/logs → 我方 Collector（**档④ 下仍要过 PII 值级掩码**）；禁装 SDK 的信创环境降级为"`exception` event 派生 + 目录标 `WAITING_SOURCE`"（`57 §9 LC-Q3`）。

---

## B. `semantic-mapping/langchain-v1.yaml`（#1 全文）

```yaml
schema_version: "1.0"
profile: langchain-v1
requires_versions: {langgraph: ">=1.2,<2", langsmith: ">=0.9", langchain_core: ">=1.6,<2"}
source_namespace:
  strip_prefixes: ["langsmith.metadata.", "langsmith.span.", "langsmith.trace."]
  alias_groups:
    provider: [gen_ai.provider.name, gen_ai.system]          # LangSmith 仍写 deprecated 旧键；双写是长期机制（57 §8 LC10：semconv gen_ai.* 全 Development 且迁独立仓 semantic-conventions-genai，operation.name 枚举 9→18、total_tokens 拟移除——新键落地时此处同步加新键，旧键不得删）
    model:    [gen_ai.request.model, gen_ai.response.model]  # 同上：response.model 为旧键，双写保留
    session:  {from: langsmith.metadata.session_id, reject: [langsmith.trace.session_id]}   # LC3 硬拒
    user:     [langsmith.metadata.user_id]
    turn:     [langsmith.metadata.turn_id]
node_semantics:                                              # LangGraph 才有；纯 chain 缺失时 L1 标 NOT_IMPLEMENTED
  step:  langgraph_step
  node:  langgraph_node
  triggers: {key: langgraph_triggers, format: python_repr}
  path:     {key: langgraph_path,     format: python_repr}
  hierarchy: {key: langgraph_checkpoint_ns, separator: "|", ends_with: task_id}
match_rules:
  - {source_name: gen_ai.client.operation.duration, metric_id: RUN-005}
  - {source_name: gen_ai.client.operation.count,    metric_id: OBS__NEW_MODEL_CALL_COUNT}   # 一期新建，写实际 ID
  - source_name: gen_ai.client.token.usage
    on_attr: {gen_ai.token.type: {input: RUN-011, output: RUN-012}}
  - {source_name: gen_ai.tool.duration,     metric_id: AGT-020}
  - {source_name: gen_ai.tool.call.count,   metric_id: AGT-021}
  - {source_name: gen_ai.tool.error.count,  metric_id: AGT-022}
  # 积分域事件用新目录项。禁止写成 BUS-012 / USG-001 / QLT-*（那些是手机银行漏斗口径，60 §0 N1）
forbidden_metrics: [RUN-004, AGT-016, AGT-017, AGT-018, RUN-015]   # 本来源不可得 ⇒ 目录显示 NOT_IMPLEMENTED / WAITING_*
# ★2026-10-05 更正：原列表含 RUN-013，但 96 条目录中不存在该 ID（实测 grep -c → 0）⇒ 已移除；
#   写幽灵 ID 不会让启动失败（forbidden 校验只查 match_rules 侧），属静默错误。
#   AGT-020/021/022 同样不在目录 ⇒ 不得写入本 profile 的 match_rules。
span_kind: {span_kind_source: langsmith.span.kind, operation_source: gen_ai.operation.name,
            map: {chat: model, execute_tool: tool, agent: agent}}
content:                                                     # 档④
  keep_raw: [gen_ai.prompt, gen_ai.completion, gen_ai.input.messages, gen_ai.output.messages, gen_ai.tool.call.arguments]
  pii_value_mask: [phone, id_card, bank_card, api_key]
```

> 加载即校验（`56 §B4`）：`metric_id` 不存在 → 启动失败；`forbidden_metrics` 与 `match_rules` 冲突 → 启动失败；`reject` 键出现在 `alias_groups` 任一映射里 → 启动失败。

---

## C. Collector 片段（#3）

```yaml
processors:
  memory_limiter: {check_interval: 2s, limit_mib: 1024, spike_limit_mib: 256}
  filter/drop_noise:                       # 复用既有（config-demo.yaml:58-63）
    error_mode: ignore
    traces: {span: ['IsMatch(name, ".*[Hh]ealth.*")']}
  transform/pii_lc:                        # 与中台 L-c 同规则（同源常量）
    error_mode: ignore
    trace_statements:
      - context: span
        statements:
          - replace_pattern(attributes["gen_ai.completion"], "(1[3-9]\\d)\\d{4}(\\d{4})", "$$1****$$2")
          - replace_pattern(attributes["gen_ai.tool.call.result"], "(?i)\\b(?:sk|ak)-[A-Za-z0-9_-]{8,}\\b", "[REDACTED_KEY]")
          # 不写任何 delete_key：档④ 保留正文（56 §F）
  batch: {timeout: 5s, send_batch_size: 1024, send_batch_max_size: 2048}
service:
  pipelines:
    traces:  {processors: [memory_limiter, filter/drop_noise, transform/pii_lc, batch]}
    metrics: {processors: [memory_limiter, batch]}          # recorder 产物
    logs:    {processors: [memory_limiter, batch]}          # A6 日志通道
```

---

## D. 前端与中台（5 处，复用一期接口不新建）

| # | 位置 | 改动 |
|---|---|---|
| **D-0** | `TraceQueryService.normalizeSpanKind` | 认 `gen_ai.span.type` 与 `gen_ai.operation.name`（`chat`→GEN_AI，`execute_tool`→TOOL，`agent`→AGENT），工具名补 `gen_ai.tool.name`。已识别的工具/Agent 进入瀑布。**认不出的 kind 仍不进瀑布**（避免健康检查刷屏），结构树上标「类型未识别」，不得从树上消失。**✅2026-10-05 已落地**（`LCD-13`）：同一函数增加 `gen_ai.span.kind` 探测（Dify 值域 `LLM/RETRIEVER/TOOL/TASK`），与 LangSmith 键按键存在性 + 值域联合判定，两键同在以 Dify 键优先告警；LangChain 侧判定回归无损（4 条新用例含跨框架不误伤） |
| D-1 | `components/trace-detail/tvdModel.js` | 层级优先 `checkpoint_ns`；同 step 并列；PULL 边虚线。另：`parsePromptMessages` 能读 GenAI JSON；`tokenPair` 能读 `gen_ai.usage.input_tokens` / `output_tokens` |
| D-2 | `components/trace-detail/InspectorPanel.jsx` | LangGraph 五键分组；`python_repr` 以列表展示。属性页已有 `gen_ai.*` 分组，不另做一页 |
| D-3 | `pages/SessionViewerPage.jsx` | 没有 `SessionReplayPage.jsx`。HITL 用 `resume_of_graph_run_id` 做跨 trace 跳转 |
| D-4 | `recording-rules.yml`、`RecordingRuleDerivedQuery`、指标全景 / 大屏 | 外来序列绑到目录 ID；秒→毫秒。`forbidden_metrics` 显示原因，不得为 0。REL-016 有数才算大屏确定可亮 |

---

## E. Demo 载体（`demo/credit-mall-langchain/`）

| 项 | 要求 |
|---|---|
| 主版（LangGraph） | 必含 5 种形态：顺序（查余额）、**条件边**（积分是否够 → 兑换/推荐）、**`Send` 扇出**（多商品并行比价）、**`interrupt` HITL**（兑换二次确认）、**子图**（权益子流程） |
| 对照版（纯 LangChain chain） | 一条最小链，用于验证"L1 节点视图缺失时的降级显示" |
| 编码规范 | 所有 `add_conditional_edges` **必须**传 `path_map`（LC9）；所有节点带 `metadata={"session_id","user_id","turn_id"}` |
| 双模 | `FAKE_LLM=1` 用官方 fake（确定性、离线、CI）；`FAKE_LLM=0` 真模（token/时延/并发）。fake 轨**跳过** token 断言（PL-1） |
| canary | 每个形态至少注入 1 条含手机号/卡号的正文，用于 SEC 组；订单号类 19 位数字用于"不误掩"反向断言 |
| RAG 与业务事件 | 目标形态需 1 条检索节点 + 8 个 `credit_*` 事件；**LC-Q2 未批复**，当前不接 RAG，相关用例标未执行。8 个事件只作未映射字典，不能算业务通道已验 |
| 依赖 | `requirements.lock` 与 profile 的 `requires_versions` 一致；CI 校验二者不匹配即失败 |

---

## F. 文件清单 ↔ 工作量（`57 §7` 展开）

| 交付 | 文件 | pd |
|---|---|---|
| #1 profile | `semantic-mapping/langchain-v1.yaml`、profile 校验用例、`node_map.py` repr 解析 | 3-4 |
| #2 recorder | `bank_obs_lc/{metrics,callbacks}.py` + 价表配置 + 基数闸门 | 5-7 |
| #3 collector | `otel-collector/config-langchain.yaml`（三份配置同步 + `validate`） | 1-2 |
| #4 session + HITL | `bank_obs_lc/{session_sink,hitl}.py` + 本地映射表 | 4-6 |
| #5 拓扑 + 合流 | `bank_obs_lc/topology.py`、`tvdModel.js`、`InspectorPanel.jsx`、`SessionViewerPage.jsx`、`recording-rules.yml` | 5-8 |
| 载体 | Demo 双版 + 双模 + canary + RAG + 事件 | 6-10 |
| 测试 | ≥120 条 + 双端对账 + CI 双轨 | 25-35 |
| **合计** | | **49-72** |

---

## G. 完成判据（逐条对应 `57 §5/§6`）

1. **同源互证**：recorder 指标值与 span 属性聚合值**逐指标相等**（同一批请求，容差 0）；`operation.count` 增量恰等于 LLM span 数（LC7 不翻倍）。
2. **三通道齐**：traces / metrics（recorder）/ logs（应用侧）三处同一 `traceId` 可互跳。
3. **会话不并成一个**：两个业务用户各 3 轮 ⇒ 2 个 session、6 个 turn；若全部并成一个，即 LC3 复发。
4. **HITL 跨 trace 串联**：中断-恢复后回放页可从恢复轮跳回被中断轮；`(thread_id, checkpoint_ns, task_id)` 去重不误判（A3 警告）。
5. **拓扑合流**：5 种形态逐条对上；PULL 边显示"来源未采集"；同 step 并发并列。
6. **档④ 双向**：PII 4 类无残留 **且** 正文、姓名、19 位订单号不被误处理。
7. **不可得诚实**：`RUN-004`、`AGT-016~018`、（无明细时）`RUN-013/015` 显示 `NOT_IMPLEMENTED`/`WAITING_SOURCE`，UI 无 0 值卡片。
8. **不串系统**：与一期 openJiuwen 同库并存，两系统查询互不含对方数据；`lg_api_*` 若接入，不与业务指标同名族。
9. **性能**：500 span + 2000 指标点/请求，recorder 导出队列无丢弃；`max_queue_size` 打满时**必须**产出丢弃计数而非静默（LC6）。
10. **版本锁**：`requirements.lock` 与 profile `requires_versions` 一致；CI 断言不一致即失败（LC2）。

---

## H. 遗留问题与跟踪记录

| 编号 | 问题 | 处理 | 状态 |
|---|---|---|---|
| DD-L1 | `57 §5` 的 `OBS__NEW_MODEL_CALL_COUNT` 是占位，真实 ID 一期登记后才有 | 一期 `ai.agent.model.call.count` 落库后回填本文件与 profile；**不得**在 ID 未定时开工 | 挂账（依赖一期） |
| DD-L2 | wheel 行号可能与 git 主干有偏差（本次未从 git 核，`57 §10 LCD-4`） | 施工首日以锁定的 `requirements.lock` 版本重跑 `grep` 核对；**按常量名定位不按行号** | 已定纪律 |
| DD-L3 | LangGraph Server 模式（`lg_api_*` + `/assistants/{id}/graph`）是否需要 | 依赖 `57 §9 LC-Q4`；未拍板前 `BANK_LC_TOPOLOGY_MODE=static_api` 为默认，Server 分支只留接口 | 挂账 |
| DD-L4 | `usage_metadata` 在 fake LLM 下是否缺失（PL-1 具体化） | L1 建 Demo 首日实测确认，把结论写入测试方案 §4；若确实缺失，token 用例只跑真模轨并在报告标"离线未覆盖" | 挂账 |
| DD-L5 | LangChain 无 skill 概念，`AGT-016~018` 是否改由"工具"顶替 | **不顶替**（口径污染）；保持 `NOT_IMPLEMENTED` | 已定案 |
| DD-L6 | recorder 与 LangSmith 内部指标是否重复上报 | LangSmith **不产 OTLP metrics**（`57 §1` 已核）⇒ 无重复；升级前复验该结论 | 已定案（带复验） |
| DD-L7 | 审核：内核「零改动」、`SessionReplayPage`、积分事件占用 `BUS-012`、未识别 span 全部进瀑布 | 已按 `60` 改：共享判定必改；页面是 `SessionViewerPage`；业务事件不占用手机银行漏斗 ID；未识别 kind 留在树上、不进瀑布 | 已改（v1.1） |
| DD-L8 | `GraphTopologyStore.upsert` 每次调用 `revision+1`。TOP-07 要求图未变时不产生新行 | 幂等做在 `TopologyReporter`：载荷相同则不再调用 port。store 本身仍递增 | 已记录 |
| DD-L9 | `AGT-020/021/022` 不在 96 条目录，写入 profile 会导致启动失败 | `langchain-v1` 不引用这三项。MET-08 标阻塞，不用别的 ID 顶替 | 未批复目录前保持 |
| DD-L10 | 锁定 `langgraph==1.2.9` 的真实图 JSON 只有 `conditional=true`，不保留原 `path_map`；原 `StateGraph(dict)` 在 `Send` 并发与拓扑展开时报 `INVALID_CONCURRENT_GRAPH_UPDATE`，无 checkpointer 无法恢复 HITL | `graph_app.py` 改为字段级 `TypedDict` + `Annotated` reducer，子图仅输出权益字段并启用 `InMemorySaver`；`TopologyReporter.report_app` 接显式发布路由清单并逐边核对。`test_live_langgraph.py` 在锁定依赖下验证，结果只属于本地 SDK/port 层，不代表 graph_topology DB/UI 通过 | 本地修复已验；平台 E2E 待验 |
| DD-L11 | 原 SessionSink 缺业务 `metadata.session_id` 时发字面 `UNKNOWN`，不同无身份会话可能被误合并 | 拒发并记告警；继续拒绝 `langsmith.trace.session_id`（project），不推断替代键。现有 SES-02 离线契约更新，平台拒收/台账与查询仍待真实链路验证 | 本地修复已验；平台 E2E 待验 |
| DD-L12 | 2026-10-03 复核：langsmith 0.14.x 起 prompt/completion 序列化改为 JSON 字符串、修复 tool_call_id，锁定版 0.13.0 的正则掩码与 `value_formats` 在 0.14 下行为未验 | 版本锁不变；升级探针（LC-Q5）须新增"0.14 序列化兼容"专项用例（掩码正则对 JSON 字符串仍命中、瀑布属性解析不破）后再批 | 挂账（探针时验） |
| DD-L13 | 2026-10-03 复核：semconv `gen_ai.operation.name` 枚举从 9 扩到 18、`gen_ai.usage.total_tokens` 拟移除，未来 profile 双写范围需同步扩 | 按 LC10 纪律：只加不改删；每次三包升级同步重跑 MAP 组全量回归（测试方案 MAP-LC-*），新枚举值只登记不映射（未入目录前走 UNMAPPED 台账） | 挂账（随升级） |
| DD-L14 | 2026-10-03 复核：LangGraph 1.2.11+ 新增 `trace_policy` 统一采样配置，与本文 `sampling_rate`（环境变量自设）存在职责重叠 | 二期不接（锁定 1.2.9 无此配置）；若升级后接，须保证 `trace_policy` 与 `LANGSMITH_TRACING_SAMPLING_RATE` 单一来源，禁止双处设值漂移 | 已登记 |
| DD-L15（2026-10-05） | **幽灵 ID `RUN-013`**：本文 §B 的 `forbidden_metrics` 曾包含 `RUN-013`，但该 ID **不在 96 条目录**（实测 `grep -c` → 0）。因 forbidden 校验只查 `match_rules` 侧，写幽灵 ID **不会**导致启动失败 ⇒ 属静默错误，此前未被任何测试拦住 | 已从 §B 移除并加注；`57 §5` 同批加失效标记。新增的 `DifySemanticMappingProfileTest` 用「目录中不存在的 ID 不得被引用」的断言形式锁住同类问题（Dify 侧适用；LangChain profile 若需同等保护，可在其 profile 测试中复用该断言） | 已处置 |
| DD-L16（2026-10-05） | **`adapters/langchain-py/.venv` 是空壳**（只有 `Scripts/`，无 `Lib/site-packages`）⇒ 锁定三包（1.2.9/0.13.0/1.6.4）的本地运行不可复现，`G-L1`「双轨各跑通一条完整业务链路」当前不可执行。`57 §状态` 称「已有本地 SDK 级局部施工」与现状不符 | 按 `requirements.lock` 装包前，`G-L1` 与任何真实 SDK 运行标 `BLOCKED`；离线契约测试（22 条）不受影响。历史结论（`LCD-8`）可否沿用需先核实当时用的是哪个解释器（评审记录 Q-4） | ★1011 **已解除**：`.venv` 重建 + 按 `requirements.lock` 装齐（venv 共 43 包），`adapters/langchain-py/tests/` **37 passed**；Q-4 的**历史成因**仍未核实（现状已不阻塞本轮任何判据） |
| DD-L17（2026-10-05） | **`§B` 的 `redaction:` 块无后端消费者**：全仓 Java 主源码 `grep redaction` 零命中，`SemanticMappingProfile` record 亦无对应字段 ⇒ 该块是**声明而非执行点**；同 `span_kind:` 块亦然 | 保留为声明（供导出器/前端读取），但不得据它断言「掩码/kind 判定已配置生效」。真正落点：掩码在 Collector transform + 前端 `maskSensitiveText`（+ Dify 的 DB 路导出器）；kind 判定在 `TraceQueryService`。已在 `57 LCD-12` 与 `73 DFYD-6` 同步 | 已处置 |
| DD-L18（2026-10-11） | **耗时通道（核查报告 §5-C）长期无真实产出点**：`record_duration_seconds` 的唯一调用点是 `on_llm_error` 里的 `kwargs.get("duration_seconds")`，而上游 `langchain-core` 从不传该关键字 ⇒ `RUN-005` / `AGT-020` 在真机上永远没有产出点（**潜伏缺陷**，`G-L1` 解封即引爆）。同族缺陷也在工具族：`on_tool_end` 的 `duration_seconds` 形参同样无人传 | **按本文 §A1 第 65 行已指定的通道施工**（`on_chat_model_start` → `on_llm_end` 计时；工具走 `on_tool_start` → `on_tool_end`）：`BankCallbackHandler` 用**单调时钟自算**并按 `run_id` 配对；显式 `duration_seconds=` 关键字**优先**（保持既有调用方兼容）；取不到配对的 start 时**不产点**（不编造、不用 0 顶替）。**真机证据**：真回调链实测 `on_chat_model_start` 与 `on_llm_end` 携带**同一 `run_id`**；`langchain_core 1.6.4` 全包 `duration_seconds` **0 命中**（已固化为前提守卫用例，上游一旦开始传该用例会红） | ★1011 **已落地并真机验证**：`callbacks.py` + 契约 6 条 + 实机 4 条，`tests/` 37 passed |

> ⚠️ **同批发现（未处置，待裁）**：本文 §A1 第 67 行与 `73` 第 130 行引用的工具族 ID **`AGT-020`/`AGT-021`/`AGT-022` 不在 96 条目录**（`src/main/resources/observability/metric-catalog-v1.yaml` 实测三个 ID **各 0 命中**；现存的是 `AGT-001/002/004/016/017/018/019`）⇒ 与 `DD-L15` 的 `RUN-013` 是同类的**幽灵 ID**。`langchain-v1.yaml` 与 `dify-v1.yaml` 已按 `DD-L9`/LC-Q1 判"工具族保持 unmapped"，故这两处正文的 ID 只能作**意图**读，**不得据此新建目录项**。Dify 侧 `workflow_node_executions`（`node_type=tool`）的工具族投影因此**仍不实装**。
