# 62 · openJiuwen 两仓可观测能力清单 与 双方能力最大化结合方案

| 项 | 值 |
|---|---|
| 编制日期 | 2026-09-23 |
| 触发 | 主人两问：① jiuwenswarm 与 agent-core **各自**对 AI 可观测支持了哪些能力；② openJiuwen 能力与我方现行可观测系统的差异，两者如何结合实现能力最大化 |
| 基线锚点 | `D:\GitHub\jiuwenswarm` @ `dev-stable` / `f38d72ba`（3,861 tracked）；`D:\GitHub\openjiuwen-agent-core` @ `dev-stable` / `c7e844b5fa44221b89c8c34249207abbcb9c2ba8`（2026-09-21 16:59，5,137 tracked） |
| 方法 | 逐文件读实现（非文档），属性键/指标名/回调全部由源码常量导出后核对；**只读，未改任何生产代码** |
| 与既有文档关系 | **不推翻 `49`/`51`/`52`/`59`/`60`**。本文是新增的「能力底账 + 结合方案」，并按 `00` 维护规则**修正 3 处 + 新报 2 处**（见 §1.3、§3.5） |
| 编号依据 | `00 §5` 编号规则；`62` 为下一个可用号 |
| 冲突优先级 | 与 `60` 冲突以 `60` 为准；与本表 §3.5 冲突以本表为准（本表有源码证据） |

---

## §0 证据边界（先说清楚什么没证到）

| 边界 | 说明 | 影响 |
|---|---|---|
| **B-1** | `jiuwenswarm` 的审计内核不在本地：`audit.py` 显示「字段语义映射、session 注册表、OTLP emit 全部在 foundation 审计 SDK」（`audit.py:5-7`，`from openjiuwen_runtime.foundation import audit`）。该仓属 **L-b `openJiuwen/agent-runtime`**，**未在本次两仓范围内** | UA/EVT 的**字段字典**、`log_audit` 落库形态、OTLP 映射规则 **未证**（列入 §5 Q1）。已证的是「接线方式 + 调用参数 + 挂点表」 |
| **B-2** | 企业版发行物与开源 `dev-stable` 的差异：`audit_claw_log` / `install_audit_middleware` 均被 `is_enterprise()` 门控（`audit.py:47,125,176`）⇒ **开源版审计 = no-op** | §4.2 P6 的审计对账仅在**企业版**成立；开源版需我方自建（与 `49 §0.1 K2` 一致） |
| **B-3** | 指标口径来源：`jiuwenswarm/telemetry/metrics.py` 注释自述为 "Enterprise-compatible metric catalog" | 即该 21 条是**企业版对齐口径**，非通用开源承诺 |
| **B-4** | 未跑运行时：全部结论为**静态源码证据**，未做进程内实测 | 涉及「运行期是否真发」的项（如 `enabled` 门控后是否真导出）标为**待实测**，进 §5 Q2 |

---

## §1 结论速览

### 1.1 三层分工（一句话版）

> **agent-core 是「span 生产者」，jiuwenswarm 是「信号补齐者 + 治理接线者」，foundation（未取证）是「审计内核」。**
> 换框架时真正变的只有 L-a；L-c 这层等价物可以由**我方自己的适配包**替代。

| 层 | 仓 | 包名 | 可观测职责 | 信号 | 代码规模 |
|---|---|---|---|---|---|
| **L-a** | `openjiuwen/agent-core` | `openjiuwen` | **span 创建/命名/属性/轨迹事件/脱敏/导出/provider 生命周期** | **仅 traces** | **11,396 行 / 32 文件** |
| **L-b** | `openjiuwen/agent-runtime` | `openjiuwen-runtime-foundation` | **审计 SDK 内核**（UA/EVT 字段映射、session 注册表、OTLP emit） | 审计流（形态未证） | **未取证** |
| **L-c** | `openjiuwen/jiuwenswarm` | `jiuwenswarm` | **metrics + logs 信号、21 条指标目录、会话遥测、富化、审计接线、扩展点** | **traces+metrics+logs** | 7,673 行 / 27 文件（`telemetry/` + `extensions/sdk/`） |

**关键判断**：主人的上一版认知「openJiuwen 三信号齐」**需要收紧为「两层合起来才齐」**。单看 L-a 是 traits-only；单看 L-c 只能给已有 span 加属性、发指标，**不能自己造 span**（span 全在 L-a 造）。这一点直接决定 §4 的结合方案必须**双层一起接**。

### 1.2 能力域 × 双侧支持度总表

| # | 能力域 | agent-core | jiuwenswarm | 说明 |
|---|---|---|---|---|
| 1 | LLM 调用 span | ✅ 强 | ➖ 只加属性 | `llm.call`(CLIENT) + `llm.reasoning` |
| 2 | 工具调用 span | ✅ 强 | ➖ 只加属性 | `tool.{name}`(INTERNAL)，两处一致命名 |
| 3 | Agent 生命周期 span | ✅ 强（harness rail 拥有） | ➖ | `agent.{mode}.{sid}` / `.invoke` / `.task_iteration.N` / `.react_iteration.N` |
| 4 | 团队协作 span | ✅ 强 | ➖ | `task.{id}` 族 + `agentteam.*` 约 20 键 |
| 5 | 轨迹事件（v2） | ✅ **独有** | ❌ | 事件即短命 span + `add_event` 双通道；`schema_version=2` |
| 6 | 上下文窗口/压缩追踪 | ✅ **独有** | ❌ | `context.window.commit`、`compaction.completed`、四态 |
| 7 | 会话与 root 注册 | ✅ 强 | ✅ 会话遥测 | L-a：`_root_registry[sid]→Span`；L-c：活跃/stuck 巡检 |
| 8 | 跨度活性/收敛 | ✅ 强 | ✅ 注册表 | `ActiveSpanTracker` / `SpanRegistryProcessor`(max+ttl) |
| 9 | **metrics 信号** | ❌ **零** | ✅ **21 条** | L-a `grep get_meter\|create_counter\|MeterProvider` = **0 命中** |
| 10 | **logs 信号** | ❌ **零** | ✅ 三 provider 之一 | L-a `grep LoggerProvider\|OTLPLogExporter` = **0 命中** |
| 11 | 上报端脱敏 | ✅ `redaction.py` | ➖ 复用 | **hash 非抹除**（见 §1.3） |
| 12 | 后端投影 | ✅ `backend_projection.py` | ➖ | span 级 exporter 包装，Langfuse 专用 |
| 13 | 导出器 | ✅ otlp_grpc/http/console/file | ✅ otlp×3 + none | L-a 有**本地文件导出 + 7 天保留** |
| 14 | provider 生命周期 | ✅ `demand.py` 引用计数 | ✅ `ProviderBundle(owns_*)` | **两套机制，见 §2.3 冲突 C-4** |
| 15 | 审计（UA/EVT） | ❌ | ✅ 接线（内核在 L-b） | 6 个 SUBMDL、HTTP 中间件、路由三元组 |
| 16 | 内容富化 | ✅ 结构化消息 | ✅ **四件套** | tokens/skills/messages/callbacks |
| 17 | 第三方桥接 | ✅ Codex bridge + OTel receiver | ➖ | 可接收外部 OTLP trace（gzip 解压解析） |
| 18 | 扩展点 | ✅ 回调/processor/exporter 注入 | ✅ `TelemetryProviderExtension` | **结合方案的主挂点** |
| 19 | 低码工作流节点级遥测 | ❌ | ❌ | 与 `00 §4` 一致，仍是空白 |

### 1.3 对上一版（`49`）的三处更正 + 本次新报两处

| # | `49` 原文 | 源码实证 | 方向 |
|---|---|---|---|
| **E-1** | `LANGFUSE_SESSION_ID = "langfuse.session.id"`（依据 `tests/conftest.py` 测试桩） | **`semconv.py:238`** 真值 = **`"session.id"`**，且注释明写 `"session.id" (NOT "langfuse.session.id")` | 利好：H2「身份键前缀致零命中」**进一步消解** |
| **E-2** | 打开 `redact_prompts/completions` 后内容变成 `[REDACTED]`（全丢） | **`redaction.py:20-31`**：实为 **`sha256:<hex[:16]>`**，同输入同 hash ⇒ **可关联、不可逆**；且**未开时仍有 `truncate`**（默认 40960 字符，`file:...<truncated N chars>` 后缀） | 利好：H1 解法 A 评价上调。但**仍不建议开**（见 §4.2 P1 理由） |
| **E-3** | 「openJiuwen 无上报端脱敏等价物」 | L-a **存在** `redaction.py`(60 行) 与 `backend_projection.py`(244 行，`BackendProjectingSpanExporter`) | 利好：多一个可选脱敏落点 |
| **E-4（新）** | — | **工具内容键双命名**：L-a 写 `gen_ai.tool.input` / `gen_ai.tool.output` / `gen_ai.tool.call.arguments` / `gen_ai.tool.call.result`；L-c 写 `gen_ai.tool.arguments` / `gen_ai.tool.result`。**我方 collector 只盖了 `gen_ai.tool.result` 一个** | ⚠️ **P0 脱敏漏项**，见 §3.3 |
| **E-5（新）** | — | `semconv.py` 暴露 **`openjiuwen.*` 约 60 键**，含 **成本**（`…usage.input_cost/output_cost/total_cost`）、**TPOT**（`…response.tpot_ms`）、**logprobs**、**token ids**、**流式增量**（`openjiuwen.stream.tool_call.arguments_delta`）、**轨迹 payload**（`openjiuwen.trajectory.payload` 整段 JSON） | ⚠️ 上轮**完全未知**的一整族；其中 4 类含用户原文，见 §3.3 |

---

## §2 第 1 问：两仓各自支持了哪些能力

### 2.1 agent-core（L-a）——「span 生产者」十三项

#### A1 · span 生成面：3 + 1 类，命名可机器分层

| span 名 | kind | 谁造 | 证据 |
|---|---|---|---|
| `llm.call` | **CLIENT** | `callback_handler._open_llm_span` | `callback_handler.py:941-945` |
| `llm.reasoning` | INTERNAL（默认） | `callback_handler._finalize_llm_span_output` | `callback_handler.py:1243-1247` |
| `tool.{tool_name}` | **INTERNAL** | `callback_handler.on_tool_call_started` **与** `harness/rail.py` 两处**同名同 kind** | `callback_handler.py:737-741`；`rail.py:869-874` |
| 轨迹事件（名字 = 事件类型） | INTERNAL | `trajectory_events.emit_native_trajectory_event` | `trajectory_events.py:78` |
| `agent.{mode}.{session_id}` | — | `build_run_span_name` | `run_span.py:41-68` |
| `agent.{agent_name}.invoke` | INTERNAL | harness rail | `rail.py:656-660` |
| `agent.{agent_name}.task_iteration.{N}` | INTERNAL | harness rail | `rail.py:479-483` |
| `agent.{agent_name}.react_iteration.{N}` | INTERNAL | harness rail | `rail.py:781-785` |
| `task.{task_id}` / `.created` / `.{status}` | — | teams monitor_handler | `monitor_handler.py:393,433,481,517,599` |
| `context.window.commit` | INTERNAL | trajectory_events | `trajectory_events.py:212` |

**为何重要**：`agent.*` / `tool.*` / `llm.*` 前缀是稳定的层次信号。对照 `00 §2 R-11` —— **我方瀑布图当前丢 kind=`OTHER`、只认 `tool.name`**，而 L-a 给的是 **`gen_ai.tool.name` + kind=INTERNAL**。这说明 R-11 的修法在 openJiuwen 场景下**同样必须做**，否则工具 span 进不了瀑布。

#### A2 · 回调面：**18 个**（比 jiuwenswarm 多 5 个）

`runtime.py` 的 `_callback_pairs()` 注册 LLM 10 / Tool 3 / Agent 4 / **Context 1**。
jjiuwenswarm 侧对应 13 个。**多出来的关键三个**：
- `on_llm_input`（`callback_handler.py:466`）—— 我方关心的**完整入参**在这里才齐
- `on_llm_stream_completed`（`:614`）—— 流式收尾边界，**TTFT/TPOT 的锚点**
- `on_context_compression_state`（`context_compression_handler.py:59`）—— **压缩生命周期**，jiuwenswarm 侧无

> 这条直接推翻「L-c 是 L-a 超集」的直觉：**上下文压缩遥测只有 L-a 有。**

#### A3 · 语义属性面：5 大命名空间

| 命名空间 | 键数（约） | 代表 | 备注 |
|---|---|---|---|
| `gen_ai.*` | 40+ | `gen_ai.input.messages` / `gen_ai.usage.*` | 与 OTel GenAI 语义约定基本对齐 |
| **`openjiuwen.*`** | **60+** | `…usage.input_cost` / `…response.tpot_ms` / `…response.logprobs` / `…stream.tool_call.arguments_delta` | **上轮未知**；含成本与性能深指标 |
| `agentteam.*` | 20+ | `agentteam.task.status` / `member.restart_reason` / `plan.approved` | 团队协作专有 |
| `deepagent.*` | 3 | `deepagent.task.iteration` / `loop_event` / `agent.name` | |
| `langfuse.*` | 3 | `langfuse.observation.{input,output,type}` | 仅 Langfuse 投影用；**`session.id` 例外（无前缀）** |

#### A4 · 轨迹事件面（v2）——**L-a 最独特的资产**

两条通道并行（`trajectory_events.py`）：
- `emit_native_trajectory_event()` → **独立短命 span**，`name = event_kind`
- `record_native_trajectory_log_event()` → **`add_event`** 挂到当前 span

事件自带 **单调序号 + 纪元**：`OJ_TRAJECTORY_SUBJECT_SEQUENCE` + `OJ_TRAJECTORY_SEQUENCE_EPOCH` + `OJ_TRAJECTORY_EVENT_ID`(uuid4) + `OJ_TRAJECTORY_RECORDED_AT_UNIX_NANO` ⇒ **不可变、可去重、可排序**。

**⚠️ schema 双轨**：`callback_handler` 写 `OJ_TRACE_SCHEMA_VERSION="1"`，而 `trajectory_events` 写 `"2"`（`trajectory_events.py:81,91`）。我方解析器**必须容忍两个版本并存**。

#### A5 · 上下文窗口与压缩面 —— 我方当前完全缺的能力

| 能力 | 实现 | 语义 |
|---|---|---|
| 窗口提交 | `emit_context_window_commit` → `context.window.commit` | payload 含 `window_id` / `base_window_id` / `delta` / `complete` / **`messages` 全量** |
| 过渡类型 | `transition_kind` = `epoch_baseline` \| `compaction` | 区分「运行纪元起点」与「压缩导致」 |
| 压缩四态 | `completed` / `noop` / `skipped` / `failed` | 仅 `completed` 发事件（`context_compression_handler.py:66`） |
| 因果关系 | `caused_by_operation_id` / `input_window_id` / `output_window_id` | 压缩前后窗口可串链 |
| 物理请求留存 | `_model_requests_by_operation[op_id] → [{request_id, inference_id}]` | 一次压缩对应哪些真实 LLM 调用 |

**对账价值**：这正好补 `00 §2 R-15/RUN-016` 的 `missing_contract`「缺少上下文截断判定事件和推理轮次分母」——**分母与事件都在这里**。

#### A6 · 会话与 root 注册面

- `_root_registry: dict[session_id, Span]`（`span_context.py:481`，带 `RLock`）
- `set_root_span(span, session_id=...)` / `get_root_span(session_id=...)` / `clear_root_span(...)`
- **惰性失效**：`get_root_span` 只返回 `is_recording()` 的 root，非 recording 自动 `pop`（`:706-721`）
- `set_ambient_root_span` / `get_bound_root_span` —— 宿主 provider 场景的兜底
- `next_trajectory_subject_position(session_id, subject_id)` —— **按会话+主体**发号
- `queue/consume_context_window_compaction` —— 压缩因果队列

#### A7 · 跨度活性与收敛面

| 机制 | 位置 | 作用 |
|---|---|---|
| `ActiveSpanTracker(SpanProcessor)` | `span_context.py:79` | on_start/on_end 登记活体 span |
| `register_llm_span(call_id, span)` | `:145` | LLM span 按 call_id 索引（供流式收尾匹配） |
| `close_llm_spans_by_parent(parent_span_id)` | `:166` | **父 span 结束时强制收敛悬挂 LLM span** |
| `flush_spans_for_trace(trace_id)` | `:308` | 按 trace 收敛 |
| `mark_span_forced_close(span, reason)` | `:61` | 标记强制关闭原因 |
| `WRITE_ON_ENDED_SPAN` 防御 | `callback_handler.py:779-785` | 已结束 span 拒写并告警 |
| `_drain_or_clear_stale(agent_name, root)` | `rail.py:1004` | 清陈旧 agent span |
| `SafeSpanProcessor` | `runtime.py` | 包装任意 processor，**异常不外泄** |

#### A8 · 脱敏与截断面（`redaction.py`，60 行全文读）

```python
def redact_prompt(value, config) -> str:
    if config.redact_prompts:  return _hash(text)          # sha256:<hex[:16]>
    return truncate(text, config.attribute_value_max_length)  # 默认 40960

truncate(): value[:max] + f"...<truncated {len-max} chars>"
```

**三个要点**：
1. 默认**不脱敏**（`redact_prompts=False`）⇒ **PII 责任 100% 在我方侧**；
2. 打开后是 **hash**，可关联不可逆（比 `[REDACTED]` 强，但仍不可读 ⇒ 违反 `00 R-1 档④`「正文保留原文」）；
3. **截断不是脱敏**：`truncate` 只截尾，**手机号若在前 40960 字符内会原样保留**。

#### A9 · 投影与导出面

| 组件 | 证据 | 能力 |
|---|---|---|
| `BackendProjectingSpanExporter` | `backend_projection.py:44-70` | **span 级 exporter 包装**；仅 backend=`langfuse` 时投影；**失败降级为原始 span**（不丢数据） |
| 关键注释 | `backend_projection.py` 文件头 | 「SpanProcessor **不能**做这个：`on_end` 拿到的 `ReadableSpan.attributes` 是**只读属性**」⇒ **脱敏只能做在 exporter 层或 collect 层** |
| `TraceFileExporter` | `file_exporter.py:52-120` | 本地 JSONL 落盘 + **`retention_days` 清理** |
| `otlp_codec` | `otlp_codec.py:42-59` | **录制中** span 也能编码成 OTLP JSON；`_fix_hex_ids` 修 base64→hex |
| `build_span_exporter` | `runtime.py` | console / file / otlp_grpc / otlp_http 四选一 + Basic auth |

#### A10 · provider 装配与生命周期

- `ObservabilityRuntime.initialize(config, *, span_exporter_override, tracer_provider_override, owns_provider, additional_span_processors)`
- `TracerProvider(resource=…, sampler=ParentBased(TraceIdRatioBased(sample_rate)), span_limits=SpanLimits(max_attributes=…))`
- **`ExternalProviderSpanTracker`**：`_INSTRUMENTATION_SCOPE_PREFIXES = ("openjiuwen.extensions.observability", "openjiuwen.agent_teams.observability")` ⇒ **宿主拥有 provider 时只追踪 AgentCore 自己的 span**（不污染宿主）
- `demand.py`：**进程级引用计数**，`_RUNTIMES = {"agent","team"}`，`acquire/release_observability_demand`，**最后一方释放才关 provider**
- 两个进程级 processor 单例：`get_span_record_processor()` / `get_trajectory_span_processor()`

#### A11 · 团队协作面（`agent_teams/observability/`）

`__init__.py` 明确：**两条 rail 必须成对挂载**——`AgentObservabilityRail`（harness，team-agnostic）提供 agent span，`TeamObservabilityRail` 叠 `agentteam.*` 身份；`maybe_observability_rails()` 返回一对，「只挂一条 = 有 trace 没 agent span，或有 agent span 没团队身份」。

`monitor_handler.py` 覆盖：team created/cleaned/completed、task open/close/status、**on-the-fly task**、**plan approval**、member event、message event、generic event。

#### A12 · 第三方桥接面

- **`CodexSpanBridge`**（1,357 行）：把 Codex CLI 的 rollout 记录 + SDK 工具事件**投影成 openJiuwen span**；`native_traceparent()` 返回 **W3C parent carrier**（跨进程上下文传播）
- **`CodexOtelTraceReceiver`**（`codex/otel_receiver.py:113`）：**能接收外部 OTLP trace**（gzip 限流解压 + protobuf/JSON 解析 + `_is_logical_model_span` 判定）
- `rollout_trace.py`（285 行）：稳定 ID 的 rollout 交付通道

#### A13 · 明确**不具备**的（零命中实证）

| 缺失 | 探针 | 结果 |
|---|---|---|
| **metrics 信号** | `grep -rn "get_meter\|create_counter\|create_histogram\|MeterProvider\|OTLPMetricExporter\|PeriodicExportingMetricReader"` 全仓 | **0 命中** |
| **logs 信号** | `grep -rn "LoggerProvider\|OTLPLogExporter\|BatchLogRecordProcessor\|get_logger_provider"` 全仓 | **0 命中** |

> **这是本次最重要的单点结论**：L-a 是 **traces-only**。主人的「我方是消费侧」定位在 openJiuwen 上**完全成立**，且比我方现有 Spring AI 场景更彻底——Spring AI 至少经 Micrometer 有指标，openJiuwen 高码侧则**只有 span**。

### 2.2 jiuwenswarm（L-c）——「补齐 + 接线」七项

#### B1 · 三信号 provider 装配

`ProviderBundle(owns_tracer, owns_meter, owns_logger)`（`provider.py:46`）+ `coerce_provider_bundle()`（含 **Resource 冲突检测**，`:102-123`）。
`build_default_providers()` 在未启用时返回 **`owns_* = False` 的空 bundle** ⇒ **宿主已有 provider 时不自建**。
三信号各有独立的 exporter/endpoint/protocol/headers 环境变量（`config.py:205-256`），并自动拼 `/v1/{signal}`（`_signal_http_endpoint`，`provider.py:337`）。

#### B2 · 21 条 METRIC_SPECS（全表，`metrics.py:37-77`）

| # | 指标名 | kind | unit | 我方映射（现行 profile） |
|---|---|---|---|---|
| 1 | `jiuwenclaw.request.duration` | histogram | s | ❌ 未映射（注释明确） |
| 2 | `jiuwenclaw.request.count` | counter | {request} | ✅ `REL-016` |
| 3 | `jiuwenclaw.request.error.count` | counter | {request} | ✅ 改写 `RUN-002{result=error}` |
| 4 | `jiuwenclaw.agent.duration` | histogram | s | ❌ 未映射 |
| 5 | `gen_ai.client.operation.duration` | histogram | s | ✅ `RUN-005` |
| 6 | `gen_ai.client.operation.count` | counter | {call} | ❌ 未映射 |
| 7 | `gen_ai.client.token.usage` | counter | {token} | ✅ `RUN-011`/`RUN-012`（按 `gen_ai.token.type`） |
| 8 | `gen_ai.tool.duration` | histogram | s | ❌ 未映射 |
| 9 | `gen_ai.tool.call.count` | counter | {call} | ❌ 未映射 |
| 10 | `gen_ai.tool.error.count` | counter | {call} | ❌ 未映射 |
| 11 | `jiuwenclaw.session.active` | **observable_gauge** | {session} | ❌ 未映射 |
| 12 | `jiuwenclaw.session.created.count` | counter | {session} | ❌ 未映射 |
| 13 | `jiuwenclaw.session.state` | counter | {transition} | ❌ 未映射 |
| 14 | **`jiuwenclaw.session.stuck`** | counter | {occurrence} | ❌ 未映射 |
| 15 | **`jiuwenclaw.session.stuck_age_ms`** | histogram | ms | ❌ 未映射 |
| 16 | `gen_ai.skill.call.count` | counter | {call} | ✅ `AGT-016` |
| 17 | `gen_ai.skill.duration` | histogram | s | ✅ `AGT-017` |
| 18 | `gen_ai.skill.error.count` | counter | {call} | ⚠️ 现行写 `AGT-018`，**方向错**（见 §3.5 F-2） |
| 19 | `gen_ai.tool.token.usage` | counter | {token} | ❌ 未映射 |
| 20 | `gen_ai.skill.token.usage` | counter | {token} | ⚠️ 现行写 `RUN-015`，**语义错**（见 §3.5 F-1） |
| 21 | `gen_ai.client.token.first_token_duration` | histogram | s | ✅ `RUN-004`（substring 命中） |

**命中统计**：**10 / 21 = 47.6%**（不是上一版记的 4 条）。其中 **2 条映射有语义问题**、**11 条未映射**。

#### B3 · 会话遥测与 stuck 巡检（`session.py`）

- `SessionTelemetry.session_created / task_started / task_finished / task_cancelled / active_count`
- **`check_stuck_sessions(now)`**：`stuck_threshold_ms` 默认 **300,000ms（5 分钟）**、`stuck_check_interval_s` 默认 **30s**
- `run_stuck_checker(stop_event)` —— 后台巡检循环
- 产出 `jiuwenclaw.session.stuck_age_ms` + `jiuwenclaw.session.stuck`；`InFlightSession.stuck_reported` **去重**
- `_emit_state(session_id, state, reason)` → `JIUWENCLAW_SESSION_STATE` + `.reason`（**状态 + 原因双字段**）
- 环境变量：`OTEL_SESSION_STUCK_THRESHOLD_MS` / `OTEL_SESSION_STUCK_CHECK_INTERVAL_S`

#### B4 · 内容富化四件套（`enrichment/`）

| 模块 | 行数 | 能力 |
|---|---|---|
| `callbacks.py` | 2,072 | `abort_current_llm_span(error)`；`EnrichmentStateRegistry`（max+ttl）；`MetricCallStateRegistry.start/finish(kind, identity)` |
| `messages.py` | 312 | 有界 JSON 序列化（`_bounded_json`）；`serialize_input_messages` / `serialize_output_message` / `serialize_tool_definitions`；**`classify_decision(result) → (decision_type, tool_names)`** |
| `tokens.py` | 376 | **`count_context_tokens(messages, tools) → ContextTokenBreakdown`**（按 message / tool_definitions / skill **分项**）；`extract_usage(result) → UsageBreakdown`；**`_tool_definition_tokens(..., priming=)` 区分首轮** |
| `skills.py` | 183 | `extract_skill(tool_name, inputs, result) → SkillObservation` |

#### B5 · 审计接线（UA/EVT）

| 项 | 值 |
|---|---|
| 内核位置 | `openjiuwen_runtime.foundation.audit`（**L-b，未取证**） |
| 二分类 | **UA**（成功正常）/ **EVT**（失败/违规/异常/告警），`event_type = "UA" if success else "EVT"` |
| 6 个 SUBMDL | `gateway` / `agent` / `api_client` / `file` / `alert` / `sandbox` |
| 字段 | `SUBMDL` / `PROC` / `RESULT` / `MSG` / `UID` / `RSPCD`（成功 `0000`）/ `session_id` / `request_id` / `user_id` / `bot_id` / `group_id` / `caller` / `extra` |
| 路由三元组 | `bind_audit_routing` → `(group_id, bot_id, user_id)`，`lookup_routing(session_id)` 回查 |
| HTTP 中间件 | `install_audit_middleware`：5 个 include 前缀；4 个 exclude（health / connection-status / **cron 轮询** / **projects 批量拉取**）；`proc_map` 3 条；`default_proc=http_request`；`error_proc=web_http_internal_error` |
| 跨组件 | 传 `DSTIP` 时自动补 `SRCIP`（`enrich_extra_with_hop_ips`） |
| 门控 | **`is_enterprise()`** ⇒ 开源版 **no-op**；异常只 warning，**永不影响业务** |
| 设计要点 | 用 `log_audit` 而非 `log_event`，**显式传 `caller`** 以覆盖 SDK 栈回溯（否则 caller 恒为 `audit.audit_claw_log`） |

#### B6 · 扩展点（**结合方案的主挂点**）

```python
class TelemetryProviderExtension(BaseExtension):
    @abstractmethod
    def build_providers(self, cfg: TelemetryConfig) -> ProviderBundle | None:
        """Return custom providers, or None to request the defaults."""
```
- `BaseExtension` 生命周期：`initialize(ExtensionConfig)` / `shutdown()`
- 清单文件 `extension.yaml`（`MANIFEST_FILENAME`）
- **`build_providers` 返回自定义 provider 即可整体替换默认 provider** ⇒ 我方可在此注入 `SpanProcessor`（脱敏）+ 自定义 exporter + metric reader，**且不 fork 上游**。
- 与 `49 §0.2 K7` 的 `RailManager.import_extension(folder_path)` **同族**：一个是**信号层**扩展点（本文），一个是 **agent 行为层**扩展点（K7）。

#### B7 · 配置与环境变量面（`OTEL_*`）

| 变量 | 默认 | 备注 |
|---|---|---|
| `OTEL_ENABLED` | **`false`** | 遥测**默认全关**（与 `00 §4` 一致） |
| `OTEL_EXPORTER_TYPE` | `none` | |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | `http://localhost:4317` | |
| `OTEL_EXPORTER_OTLP_PROTOCOL` | `grpc` | |
| `OTEL_{TRACES,METRICS,LOGS}_EXPORTER/ENDPOINT/PROTOCOL/HEADERS` | 继承通用值 | **三信号可分设** |
| `OTEL_SAMPLE_RATE` | **1.0** | 无 Dify 式丢数 |
| `OTEL_MAX_ATTRIBUTES` | **128** | ⚠️ 与 L-a 的 `200` **冲突** |
| `OTEL_ATTRIBUTE_VALUE_MAX_LENGTH` | **10240** | ⚠️ 与 L-a 的 `40960` **冲突** |
| `OTEL_REDACT_PROMPTS` / `OTEL_REDACT_COMPLETIONS` | `false` | 开 ⇒ hash |
| `OTEL_LOG_MESSAGES` | `true` | |
| `OTEL_SERVICE_NAME` | `jiuwenclaw` | L-a 默认 `openjiuwen-agent-teams` |
| `OTEL_CLAW_ID` | 空 | |
| `OTEL_SESSION_STUCK_THRESHOLD_MS` / `_CHECK_INTERVAL_S` | `300000` / `30` | |

### 2.3 两仓能力重叠与冲突（**接之前必须消解**）

| # | 项 | L-a | L-c | 冲突性质 | 处置建议 |
|---|---|---|---|---|---|
| C-1 | `attribute_value_max_length` | **40960** | **10240** | 同一个键、不同默认 ⇒ 谁生效取决于谁建 provider | **统一按 L-c（10240）或显式设**，并在文档登记；否则同一字段长度行为随部署漂移 |
| C-2 | `max_attributes` | **200** | **128**（`OTEL_MAX_ATTRIBUTES`） | 同上 | 同上；注意 L-a 是 **FIFO 淘汰**且已有 `_stamp_llm_semantic_identity` 在淘汰后**重打关键属性** |
| C-3 | `enabled` 默认 | **`True`**（`config.py`） | **`false`**（`OTEL_ENABLED`） | 两边默认相反 | 显式设 `OTEL_ENABLED=true` 才可信；不要依赖默认 |
| C-4 | provider 生命周期 | `demand.py` **引用计数**（agent/team 两 runtime） | `ProviderBundle.owns_*` **所有权标记** | **两套并存的协调机制** | 若走 `TelemetryProviderExtension`，须同时满足 `owns_*` 语义与 demand 计数，否则可能出现「一方 shutdown 后另一方仍在发」 |
| C-5 | `service_name` 默认 | `openjiuwen-agent-teams` | `jiuwenclaw` | 资源属性不一致 | 显式设；我方按 `system_key` 治理，不用默认值 |
| C-6 | `schema_version` | callback 写 `"1"`，trajectory 写 `"2"` | — | 单仓内双轨 | 解析器双版本容忍（见 §4.2 P4） |
| C-7 | 工具内容键命名 | `gen_ai.tool.input` / `.output` / `.call.arguments` / `.call.result` | `gen_ai.tool.arguments` / `.result` | **两套命名** | 见 §3.3 P0 漏项 |

### 2.4 本仓证据缺口（未证清单 → 进 §5）

| # | 缺口 | 原因 |
|---|---|---|
| G-1 | UA/EVT 字段字典、`log_audit` 落库形态、OTLP 映射 | L-b `foundation` 不在本地（B-1） |
| G-2 | 21 条指标在**运行期是否真发** | 未跑运行时（B-4） |
| G-3 | `jiuwenclaw.session.state` 的 `transition` 取值域 | `_emit_state` 调用点未穷举 |
| G-4 | 低码 SwarmFlow 是否有节点级遥测 | 与 `00 §4` 一致，两仓均未见 |
| G-5 | 企业版发行物与 `dev-stable` 的差集 | 无发行物 |

---

## §3 第 2 问上半：openJiuwen 与我方现行系统的差异

### 3.1 定位差异（先厘清，否则后面全错）

| | openJiuwen 两仓 | 我方平台 |
|---|---|---|
| **角色** | **数据生产方**（造 span / 发指标 / 打审计） | **数据消费方 + 治理方 + 呈现方** |
| **入口** | 无 | `POST /v1/{traces,metrics,logs}` |
| **依赖** | 需自己装 OTel SDK | **后端 pom 零 OTel/Micrometer/gRPC 依赖**，只吃 OTLP 报文（`00 §4`） |
| **真值** | 无（span 即真值） | `metric_fact` + 96 条目录 + `MetricQueryPort` 唯一查询口 |
| **合规** | 默认**不脱敏**、不删键（`redact_*=false`） | 档④ PII 值级脱敏 + `IngestMaskingPolicy` 双层 |

> **一句话**：**两者不是竞争关系，是「生产者 / 治理者」关系**。所以「差异」这个词要拆成两类——对方**有而我方无**的（生产侧能力，要接）、我方**有而对方无**的（治理侧能力，不能丢）。真正需要担心的只有**第三类**：**双方都有、口径不一致**的（§3.5）。

### 3.2 十八维差异矩阵

| # | 维度 | openJiuwen（两仓合计） | 我方现行 | 差异方向 | 影响 |
|---|---|---|---|---|---|
| 1 | 信号覆盖 | **traces（L-a）+ metrics/logs（L-c）** | 三信号**全消费** | 对方需要人工拼齐；我方是统一入口 | 中：接 L-a 必须同时接 L-c，否则只有 trace |
| 2 | span 生成 | **L-a 独占**，10 类命名可分层 | 不自造 span | 对方强 | — |
| 3 | 指标数量 | **21 条**（11 条我方未映射） | **96 条目录** | 我方多、对方少但**都是运行时真值** | **高**：11 条可补我方 `WAITING_SOURCE` |
| 4 | 指标类型 | counter / histogram / **observable_gauge** | COUNTER / TIMER / GAUGE / DERIVED | 对方有 **异步 gauge**（我方 RUN-017 是同步 GAUGE） | 中：`session.active` 需走异步口 |
| 5 | 单位 | **秒（`s`）** | **毫秒（`ms`）**（RUN-005 unit=ms） | ⚠️ **1000× 差** | **高**：与 `00 §6` T0-c 已登记的「外来 GenAI 秒直方图 ×1000」同源，openJiuwen 也命中 |
| 6 | `gen_ai.token.type` | `input/output/cache_read/cache_creation/reasoning` | profile 已映射 5 值到 RUN-011/012 | **已对齐** | — |
| 7 | 采样 | `OTEL_SAMPLE_RATE` 默认 **1.0** | 24h 周期 + 静态记录 | **无丢数风险** | 利好 |
| 8 | 内容富化 | **L-c 四件套**（token 分项、skill 识别、决策分类） | 无（直接收正文） | 对方强 | 中：可省我方侧统计 |
| 9 | 上下文/压缩遥测 | **L-a 独有**（窗口提交 + 四态 + 因果） | **无** | 对方强 | **高**：补 RUN-015/016 `missing_contract` |
| 10 | 会话卡死检测 | **L-c `session.stuck` + `stuck_age_ms`**（5min/30s 巡检） | 无对应目录项 | 对方强 | **高**：可新登记并直接可用 |
| 11 | 会话状态机 | `jiuwenclaw.session.state` + `.reason`（{transition} 标签） | `USG-014 完成率` / `USG-015 中断率`（分子缺源） | **互补** | **高**：对方的 counter 正好是我方的分子来源 |
| 12 | 审计 | UA/EVT 二分类 + 6 SUBMDL + HTTP 中间件（**企业版**） | `GOV-001~016` 16 条治理指标 + 入参出参脱敏 | **互补**：对方给**事件流水**，我方给**指标体系** | **高**：见 §4.2 P6 |
| 13 | 脱敏 | 默认不脱敏；开则 hash（不可读） | 档④ PII 值级保留正文 | **必须我方兜底** | **高**：见 §3.3 |
| 14 | 属性键命名 | 5 命名空间，含 **60+ `openjiuwen.*`** | 我方删除清单只覆盖 6 个键名 | ⚠️ **覆盖不足** | **P0**：见 §3.3 |
| 15 | 时间语义 | span 自带 ns 级时间戳 + 单调序号 + **纪元** | trace 静态记录 + 24h 窗口 | 对方有时间序保证 | 中：可支持严格重放 |
| 16 | 轨迹重放 | **事件即 span** + `delta` + `base_window_id` | session replay（按会话） | 对方可**精确重建**上下文演进 | 中 |
| 17 | 配置方式 | 环境变量 + `config.yaml`（env 优先） | profile YAML + 运行时开关 | 相似 | 低 |
| 18 | 扩展点 | `TelemetryProviderExtension` / RailManager / 回调 | profile + collector 语句 | **对方进程内可注入，我方只能报文侧改** | **高**：见 §4.2 P1 |

### 3.3 ⚠️ P0：属性逃逸核对表（我方脱敏清单 vs 对方产出键）

**核对方法**：从 `semconv.py` + `attributes.py` 导出全部属性常量（293 行证据见 `tmp/debug/attrkeys.txt`），过滤出**可承载用户原文**的键，逐键比对我方 `observability/otel-collector/config-demo.yaml` 的 `trace_statements`。

**我方现有覆盖（6 个键）**：
`gen_ai.input.messages` / `gen_ai.output.messages` / `gen_ai.tool.result` / `gen_ai.system_instructions` / `ai.io.prompt` / `ai.io.response`

**逃逸键（对方会写、我方未盖）**：

| 风险 | 键 | 写出方 | 内容性质 | 后果 |
|---|---|---|---|---|
| **P0-1** | `gen_ai.tool.input` | L-a `callback_handler.py:751` | **工具入参原文** | 手机号/账号原样入库 |
| **P0-2** | `gen_ai.tool.output` | L-a `:789` | **工具返回原文** | 余额/卡号原样入库 |
| **P0-3** | `gen_ai.tool.call.arguments` | L-a `:752` | 工具入参（同 P0-1，**双写**） | 同 P0-1 |
| **P0-4** | `gen_ai.tool.call.result` | L-a `:790` | 工具返回（同 P0-2，**双写**） | 同 P0-2 |
| **P0-5** | `gen_ai.tool.arguments` | L-c `attributes.py:25` | 工具入参（**第三份**） | 同 P0-1 |
| **P0-6** | `langfuse.observation.input` / `.output` | L-a `:753,791` + `:729,772` | 入参/出参（**第四份**） | 同 P0-1/2 |
| **P0-7** | `gen_ai.context.user_messages` | L-c `attributes.py:43` | **用户消息原文** | 对话明文入库 |
| **P0-8** | `gen_ai.context.assistant_messages` / `.tool_results` / `.system_prompt` | L-c `:41,44,45` | **助手消息 / 工具结果 / 系统提示词** | 明文入库 |
| **P0-9** | `openjiuwen.gen_ai.input_messages.ordered` | L-a `semconv.py:115` | **有序输入消息** | 明文入库 |
| **P0-10** | `openjiuwen.trajectory.payload` | L-a `trajectory_events.py:89` | **整段 JSON payload**，`context.window.commit` 的 payload 明确含 `"messages": messages` | **整段对话明文入库** |
| **P0-11** | `openjiuwen.stream.text` | L-a `semconv.py` | **流式文本增量** | 明文入库（且**碎片化**，正则易漏） |
| **P0-12** | `openjiuwen.stream.tool_call.arguments_delta` | L-a `semconv.py:159` | **流式工具参数增量** | 明文入库，**碎片化最严重** |
| **P0-13** | `openjiuwen.gen_ai.response.provider_content` / `.parser_result` / `.provider_metadata` | L-a | 供应商原始响应 | 明文入库 |
| **P0-14** | `openjiuwen.gen_ai.input.message_provenance` | L-a | 消息来源 | 可能含片段 |
| **P1-1** | `gen_ai.prompt` / `gen_ai.completion` | OTel 旧命名 | 提示词/补全 | 明文入库 |
| **P1-2** | `langfuse.gen_ai.prompt` / `.completion` | L-a | 同上 | 明文入库 |
| **P1-3** | `gen_ai.tool.definitions` / `gen_ai.context.tool_definitions` | L-a + L-c | 工具 JSON Schema | 可能含示例数据 |
| **P1-4** | `agentteam.agent.input` / `.output` | L-a teams | 团队 agent 输入输出 | 明文入库 |
| **P1-5** | `gen_ai.skill.description` / `gen_ai.context.skill` | L-c | Skill 描述 | 一般无 PII，需抽检 |

**结论（必须回写 `56 §D0` 与 collector）**：

1. **同一份用户数据被双写到最多 5 个键**（`gen_ai.tool.input` / `.call.arguments` / `gen_ai.tool.arguments` / `langfuse.observation.input` / `gen_ai.context.*`）⇒ **只加一条 `replace_pattern` 会漏掉其余四条**。我方现存的「9+4 条」改法（`00 R-3`）在 openJiuwen 场景下**必须按「键 × 规则」笛卡尔积展开**。
2. **`openjiuwen.*` 家族整体未纳入治理**：60+ 键里至少 8 个含原文。其中 `openjiuwen.trajectory.payload` 是**单一属性装整段 JSON**，是本项目**最大的单点逃逸面**。
3. **P0-12 流式增量是正则脱敏的天然盲区**：`"\u624b"` 「138」被拆成 `["138","0013","8000"]` 三段后，任何 `\b(1[3-9]\d)\d{4}(\d{4})\b` 都匹配不到。**结论：流式类键的正确处置是「整键不采集」而不是「值级脱敏」** —— 这与 `R-3`「正文类删键一律不加」**不冲突**，因为 `R-3` 针对的是**正文类**（要保留以支撑诊断），而流式增量**不是正文，是正文的分片副本**，保留它零收益、高泄漏。
4. **token ids 不可逆脱敏**：`openjiuwen.gen_ai.response.prompt_token_ids` / `.completion_token_ids` 是整数数组，若泄露 tokenizer 即可还原原文。**必须整键丢弃**。

> **建议的处置分档**（供确认，见 §5 Q3）：
> - **档 A（值级脱敏，保留原文）**：`gen_ai.input/output.messages`、`gen_ai.tool.*`（input/output/arguments/result 全族）、`langfuse.observation.*`、`gen_ai.context.*`、`gen_ai.prompt/completion`、`agentteam.agent.*` —— 与 `R-1` 档④一致
> - **档 B（整键丢弃）**：`openjiuwen.stream.*`、`openjiuwen.trajectory.payload`、`openjiuwen.gen_ai.response.*_token_ids`、`*.logprobs` —— 「分片副本 / 可逆编码 / 无诊断价值」
> - **档 C（抽检）**：`*.definitions`、`gen_ai.skill.description`

### 3.4 信号覆盖差异（为何不能只接 L-a）

| 场景 | 只接 L-a | 只接 L-c | 两仓一起接 |
|---|---|---|---|
| trace 瀑布 | ✅ 有（10 类 span） | ❌ **无 span**（L-c 不造 span） | ✅ |
| 指标 | ❌ **零** | ✅ 21 条 | ✅ 21 条 |
| 日志 | ❌ 零 | ✅ | ✅ |
| 上下文/压缩诊断 | ✅ 有 | ❌ 无 | ✅ |
| 审计 | ❌ | ✅（企业版） | ✅ |
| 富化 | ✅ 结构化消息 | ✅ token/skill 分项 | ✅ |

**⇒ 结论：必须两仓一起接，缺一条就缺一整类信号。** 这是本次对 `49`/`51`「载体」章节的**净增量结论**。

### 3.5 我方现行映射/脱敏清单的 5 处问题（本次新报）

| # | 问题 | 证据 | 严重度 | 建议 |
|---|---|---|---|---|
| **F-1** | **`gen_ai.skill.token.usage` → `RUN-015` 语义+类型双错** | `RUN-015` 定义：`display_name=上下文截断率`、`semantic_type=RATIO`、`instrument=DERIVED`、`unit=1`、**`status=WAITING_SOURCE`**、`missing_contract=缺少上下文截断判定事件和推理轮次分母`（`metric-catalog-v1.yaml`）。而 `gen_ai.skill.token.usage` 是 **counter / {token}** | **高** | 取消该行。`gen_ai.skill.token.usage` 与 `gen_ai.tool.token.usage` 一起**登记新目录项**（属「上下文构成成本」族）；在登记前按 `59 §10 JW-10` 的做法 **profile 不引用**，避免启动失败。**理由**：把 counter 塞进 `WAITING_SOURCE` 的 RATIO，会让 RUN-015 **假装有数** → 直撞不变式 **I-4「缺数不伪装」** |
| **F-2** | **`gen_ai.skill.error.count` → `AGT-018` 方向错** | `AGT-018` 定义：`Skill 执行成功率`，`RATIO/DERIVED`，分子=「成功 Skill 执行数」，分母=「已开始 Skill 执行数」（同上）。对方给的是**错误计数**（counter） | **中** | 按 **R-10 的同一逻辑**（错误计数改写为带 `result` 标签的序列）改为 **`AGT-016{result=error}`**。理由：`AGT-016.allowed_tags` **含 `result`**，且 `AGT-016.status=WAITING_SOURCE` 正等这个事件源 |
| **F-3** | **工具内容键 5 路逃逸** | §3.3 P0-1~P0-6 | **P0** | 按「键 × 规则」展开 collector 语句 |
| **F-4** | **`openjiuwen.*` 家族未治理** | §3.3 P0-9~P0-14 | **P0** | 整族纳入 profile 的 `source_namespace` 声明 + collector 分档处置 |
| **F-5** | **秒→毫秒 1000× 未对 openJiuwen 显式声明** | `jiuwenclaw.request.duration` / `.agent.duration` / `gen_ai.*.duration` 单位全为 **`s`**；我方 `RUN-005.unit=ms` | **中** | 沿用 `00 §6` T0-c 的处置（外来 GenAI 秒直方图 ×1000），但**需把 `jiuwenclaw.*` 前缀也纳入「秒」判定**，不能只认 `gen_ai.*` |

**映射命中率修正**：
- 有映射 **10 / 21 = 47.6%**（上一版记 4 条，偏保守）
- 其中**语义正确 8 条**、**语义有误 2 条（F-1/F-2）**
- **未映射 11 条**，其中 **6 条建议新登记**（`session.stuck` / `session.stuck_age_ms` / `session.state` / `session.created.count` / `session.active` / `tool.*` 三件套 / `client.operation.count`），**2 条受 R-10 禁止旧映射约束**（`request.duration` / `agent.duration`，须先登记 ID）

---

## §4 第 2 问下半：两者怎么结合实现能力最大化

### 4.1 结合总原则：**三层分工，各自不越界**

```
┌───────────────────────────────────────────────────────────────────┐
│ 第 1 层 · 造数（openJiuwen 的活，我方不碰）                        │
│   L-a：span / 轨迹事件 / provider 生命周期                         │
│   L-c：metrics(21) / logs / 会话遥测 / 富化 / 审计                 │
└───────────────────────────────┬───────────────────────────────────┘
                                │ OTLP（/v1/traces|metrics|logs）
┌───────────────────────────────▼───────────────────────────────────┐
│ 第 2 层 · 治理（我方的活，必须落在【报文进入前 + 进入后】两处）    │
│   入口前：TelemetryProviderExtension 注入（进程内，能触达 events） │
│   入口后：otel-collector 语句（跨系统统一）+ 后端 IngestMaskingPolicy│
│   台账：semantic-mapping profile + UNMAPPED 台账                    │
└───────────────────────────────┬───────────────────────────────────┘
                                │
┌───────────────────────────────▼───────────────────────────────────┐
│ 第 3 层 · 真值与呈现（我方独有，对方无等价物）                     │
│   metric_fact + 96 条目录 + MetricQueryPort + 大屏/瀑布/Replay     │
└───────────────────────────────────────────────────────────────────┘
```

**判据（一句话记住）**：
> **凡是「每个系统都一样」的治理 → 放 collector（统一）；凡是「openJiuwen 特有键家族」的治理 → 放 extension（进程内）；凡是要「进指标目录 / 进对账」的 → 必须以我方 ID 为准。**

### 4.2 六个结合点（P1 ~ P6）

#### P1 · 【最高价值】用 `TelemetryProviderExtension` 做进程内治理前置

| 项 | 内容 |
|---|---|
| **落点** | `jiuwenswarm` 扩展包（`49 §0.2 K7` 的 `bank_obs` 扩展包同一载体）实现 `TelemetryProviderExtension.build_providers()` |
| **做什么** | 在返回的 `ProviderBundle` 中注入自定义 `SpanProcessor`：① 丢弃档 B 整键（`openjiuwen.stream.*` / `trajectory.payload` / `*_token_ids` / `logprobs`）② 对档 A 键做 PII 值级替换（复用 `IngestMaskingPolicy` 的**同一份规则**，避免两套正则漂移）③ 可选：把 exporter 直指我方 collector |
| **为何必须在这层** | `backend_projection.py` 文件头已给出**权威理由**：「SpanProcessor 不能做这个：`on_end` 收到的 `ReadableSpan.attributes` 是**只读属性**」⇒ **要改属性只能在 exporter 层（或在 `on_end` 之前的活体 span 上）**。而我方 collector 的 `transform` 语句**只作用于 `span.attributes` / `log.attributes` / datapoint attributes，对 `span.events` 无语句**（`config-demo.yaml:21-49` 实测）⇒ **事件通道的治理只能靠 extension 或后端** |
| **收益** | ① 补上 `span.events` 治理空白；② 一处生效（不用对我方 collector 维护 5 份同义键的规则）；③ 对「流式碎片」用**整键丢弃**（正则做不到，见 §3.3 结论 3） |
| **代价** | 须与两套生命周期协调（§2.3 **C-4**）：`ProviderBundle.owns_*` 与 `demand.py` 引用计数必须一致，否则出现「一方 shutdown 后另一方仍在发」 |
| **红线** | **不改上游代码**（`51`/`52`「不改内核」+ `00 R-4`「内核不得出现框架专有常量」）；本扩展包**独立仓/独立目录**，配置走我方 profile |
| **对齐** | `R-2`（`OTEL_REDACT_*` 保持 `False`）**不变**——我方自己做值级脱敏，不借对方的全有或全无开关 |

#### P2 · 属性面分治：静态走 collector，动态走 rail

| 类别 | 例子 | 落点 | 理由 |
|---|---|---|---|
| **静态标识** | `deployment.environment.name`、`system_key` | **collector `insert`** | 已定案（`R-7`）：只补不覆，认不出落 `UNKNOWN` |
| **身份键（跨信号）** | `session.id` / `session_id` / `user.id` / `user_id` / `trace.id` / `trace_id` | **仅 metrics 管线删**（现状 6 条） | 与 `K5` 一致；注意 **E-1 更正**：真值是 **`session.id`（无前缀）**，我方清单已含该键 ✅ |
| **`openjiuwen.*` 身份键** | `openjiuwen.session.id` / `.request.id` / `.run.id` / `.turn.id` / `.step.id` | **按同一策略覆盖**（metrics 删，traces 留） | **新增**：我方现清单未含这 5 个键 |
| **`jiuwenclaw.*` 身份键** | `jiuwenclaw.session.id` / `.user.id` / `.request.id` / `.claw.id` / `.channel.id` | 同上 | **新增**：我方现清单未含 |
| **PII 值级** | 手机号 / 身份证 / 银行卡 / 密钥 | **collector `replace_pattern`（按键 × 规则展开）** | `R-3` 定案 |
| **档 B 整键** | 见 §3.3 | **extension 进程内丢弃（首选）**+ collector `delete_key`（兜底） | 见 P1 |

> **注意**：`delete_key` 加在 **metrics** 管线的做法**不要**照搬到 traces —— 我方瀑布图与 session replay 依赖 `session.id` 做关联，删了会打散会话。这正是 `K5`「删与哈希分治」的适用范围，别扩大。

#### P3 · 吸收 `openjiuwen.*` 高价值键 → 新指标来源

| 键 | 内容 | 我方现状 | 建议 |
|---|---|---|---|
| `openjiuwen.gen_ai.usage.input_cost` / `.output_cost` / `.total_cost` | **成本（货币）** | **目录无成本维度** | **新登记**（建议族 `CST-`），这是 openJiuwen **独有的直接可用真值**，我方 Spring AI 侧拿不到 |
| `openjiuwen.gen_ai.response.tpot_ms` | **每输出 token 耗时** | 无（只有 TTFT `RUN-004`） | 新登记；与 RUN-004/RUN-005 构成「首 token / 每 token / 总时长」三级 |
| `openjiuwen.gen_ai.response.total_latency_ms` | 模型总延迟 | `RUN-005` 已有 | **不要新建**，与 RUN-005 对账后择一 |
| `openjiuwen.gen_ai.response.prompt_token_ids` / `.completion_token_ids` / `.logprobs` | token 序列 / 概率 | 无 | **档 B 丢弃**（可逆编码，泄漏风险 > 诊断价值） |
| `openjiuwen.trajectory.*`（20+ 键） | 轨迹身份与顺序 | 无 | **选择性吸收**：`event_kind` / `sequence` / `epoch` 进我方 trace 详情作为**排序键**（解决「同毫秒事件顺序不确定」）；`payload` 档 B 丢弃 |
| `gen_ai.context.*` 六段 + L-c `count_context_tokens` | 上下文构成分项（message / tool_definitions / skill） | 无 | **新登记**：上下文成本构成类指标；同时**补 `RUN-015` 的分母**（见 §4.2 P5） |

#### P4 · 轨迹 v2 事件通道接入（含容量风险）

| 项 | 内容 |
|---|---|
| **接什么** | `emit_native_trajectory_event`（事件即 span）+ `record_native_trajectory_log_event`（`add_event`）**双通道** |
| **必须容忍** | **`schema_version` 双轨**（`"1"` 来自 `callback_handler`，`"2"` 来自 `trajectory_events`）—— 解析器不得硬编码单值 |
| **⚠️ 容量风险（新）** | 事件做成 **独立 span** ⇒ span 数量**显著上升**（每次压缩、每个窗口提交、每个 skill 事件都是一个 span）。撞我方两个已知约束：① `metric_fact` 列名/长度（`00 §4` 的 **4096 列整包共用**矛盾，T0-5 未解）；② `openjiuwen.trajectory.payload` 是**单一属性装整段 JSON**，若入库会直接触发投影字段截断（记忆铁律：越限 = **400 永久失败进 DEAD**） |
| **处置建议** | ① 事件类 span **不整段入 `metric_fact`**，走 trace 详情的轻量序列（只存 `event_kind` / `sequence` / `epoch` / 时间）；② `payload` **在入口前丢弃**（P1 档 B）；③ 上线前用 `scripts/seed-agent-traffic.py` 之类灌量**压测 span 峰值** |
| **收益** | 可获得**精确的上下文演进重放**（`base_window_id` / `delta` / `transition_kind`），这是 session replay 的质变 |

#### P5 · 会话 stuck + 状态机 → 直接补我方两个「等源」指标

| 对方产出 | 我方目录 | 现状 | 结合动作 |
|---|---|---|---|
| `jiuwenclaw.session.state{transition}` | **`USG-014` 会话完成率** / **`USG-015` 会话中断率** | 两者 `source_signal = mbank_session_complete / mbank_session_start`，**分子缺源** | **用对方 counter 当分子**：`transition=completed`→USG-014 分子；`transition=aborted`→USG-015 分子 |
| `jiuwenclaw.session.stuck` / `.stuck_age_ms` | **无** | — | **新登记**（建议族 `REL-` 或 `AGT-`）：卡死会话数 + 卡死时长分布；阈值 `OTEL_SESSION_STUCK_THRESHOLD_MS` 默认 5min 可配 |
| `jiuwenclaw.session.active` | `RUN-017` Agent 运行并发数 | **语义不同**（session vs agent run concurrency） | **待裁决（见 §5 Q4）**：① 复用 RUN-017 加 `kind=session` 标签；② 新登记。**注意**：对方是 **observable_gauge（异步）**，我方 RUN-017 是同步 GAUGE，采集路径不同 |
| `jiuwenclaw.session.created.count` | 无 | — | 新登记（或用 USG-003 提问次数近似，**不建议**，语义不同） |
| `USG-003` 的「会话」口径 | — | — | `00 §4` 已有 24h 周期只对指标有效的约束，**会话类指标须显式 `from`/`to`**（记忆铁律 5） |

**额外收益**：`_emit_state(state, reason)` 的 **`.reason` 字段**可支撑「会话异常归因」，这是我方 session replay 现在缺的。

#### P6 · 审计 UA/EVT 对账（**企业版专属，需先解 B-1/B-2**）

| 项 | 内容 |
|---|---|
| **互补关系** | 对方给的是**事件流水**（「谁在什么时候做了什么、成功还是失败」）；我方 `GOV-001~016` 给的是**指标体系**（触发数/拦截率/漏放率/SLA 达标率）。**二者不是重复** |
| **映射建议** | ① `SUBMDL=gateway` 的 `PROC=chat_send` UA → `REL-016` 的**事件源**；② `EVT` → `REL-010 周期故障次数` / `GOV-001 安全策略触发次数` 的事件源；③ `RSPCD != 0000` → 我方错误码维度；④ `PROC=file_upload/download` → `GOV-005/006`（PII 泄漏/脱敏成功率）的**事件级证据** |
| **挂点用法** | `install_audit_middleware` 的 `proc_map` / `exclude_prefixes` 模式**可直接借鉴到我方**：高频轮询（`/api/v1/cron/jobs`）与页面批量拉取（`/api/v1/projects`）**必须排除**，否则审计流会被噪音淹没（我方大屏同样有轮询） |
| **阻塞** | ① **B-1**：字段字典与落库形态在 L-b，未取证；② **B-2**：`is_enterprise()` 门控 ⇒ 开源版 no-op。**⇒ P6 只能在拿到企业版发行物或 L-b 源码后开工** |
| **红线** | 不得把 UA/EVT 直接当指标塞进 96 条目录 —— 事件流水与指标目录是**两种粒度**，混装会破坏 `metric_fact` 的指纹幂等（不变式 **I-6**） |

### 4.3 我方独有、对方无等价物（**保持不动，这正是不迁的理由**）

| # | 能力 | 对方 | 保持理由 |
|---|---|---|---|
| 1 | **96 条目录 + `metric_fact` 真值 + `MetricQueryPort` 唯一查询口** | 无（21 条硬编码在 `metrics.py`） | 跨框架统一口径的唯一载体 |
| 2 | **语义映射配置化 profile**（`openjiuwen-v1.yaml`） | 无（指标名硬编码在代码） | `R-4` 定案；也是「跨行复制」的资产 |
| 3 | **准入台账 `UNMAPPED`** | 无（未映射就静默/丢弃） | 不变式 **I-2** |
| 4 | **档④ PII 值级脱敏（保留正文）** | 默认不脱敏；开则 hash（不可读） | `R-1`；诊断能力 |
| 5 | **24h 周期窗口 + 静态记录二分** | 只有「事件时刻」 | 大屏/报表口径 |
| 6 | **大屏 / 瀑布 / Session Replay 三层 UI** | 仅 Langfuse 投影（且需外挂 Langfuse） | 我方核心资产（`60` v1.2） |
| 7 | **`system_key` 多系统并存** | 无（单系统假设） | `55`/`56` T0 |
| 8 | **派生指标链**（Prometheus recording rule，如 `RUN-014`） | 无 | 指标治理 |
| 9 | **RBAC + 跨行移植**（`41`/`42`/`43`-`45`） | 无 | 商业化 |

### 4.4 对方独有、我方应吸收（按优先级）

| 优先级 | 能力 | 吸收方式 | 工作量量级 |
|---|---|---|---|
| **P0** | 上下文窗口/压缩遥测（`context.window.commit` / `compaction.completed` / 四态 / 因果链） | 新登记指标 + trace 详情新面板 | 中 |
| **P0** | 会话 stuck 检测（counter + histogram + 巡检） | 新登记 2 条 | 小 |
| **P0** | 工具维度三件套（`tool.duration` / `call.count` / `error.count`） | 新登记 3 条（补我方工具视角空白） | 小 |
| **P1** | 上下文构成分项（`count_context_tokens` 六段） | 新登记「上下文构成」族 | 中 |
| **P1** | 成本族（`input_cost`/`output_cost`/`total_cost`） | 新登记 `CST-` 族；建议新增「成本」维度 | 中 |
| **P1** | TPOT（`tpot_ms`） | 新登记；与 TTFT 组三级 | 小 |
| **P1** | 决策分类（`classify_decision → decision_type/tool_names`） | 补我方「意图/决策」维度证据 | 小 |
| **P2** | 轨迹事件 `sequence` + `epoch` 作排序键 | trace 详情排序键 | 小 |
| **P2** | `observable_gauge` 异步采集路径 | 后端指标接入扩展 | 中 |
| **P2** | 团队协作 span + `agentteam.*` | 若我方迁移的是团队形态智能体则必需 | 中 |
| **P3** | 第三方桥接（Codex bridge / OTel receiver） | 我方已有 `/v1/traces` 入口，**兼容即可** | 小 |

### 4.5 建议向 openJiuwen 社区提的能力补齐（修订版 12 项）

| # | 建议 | 理由 | 我方收益 |
|---|---|---|---|
| 1 | **L-a 补 metrics/logs，或明确文档声明「L-a 仅 traces」** | 当前必须两仓一起接才能齐三信号；跨仓依赖对使用者是隐形成本 | 接入说明可简化 |
| 2 | **统一两仓缺省值**（`attribute_value_max_length` 40960 vs 10240；`max_attributes` 200 vs 128；`enabled` true vs false） | 同一字段行为随部署漂移（§2.3 C-1/C-2/C-3） | 消除线上不确定行为 |
| 3 | **统一工具内容键命名**（`gen_ai.tool.input` vs `gen_ai.tool.arguments` 等 5 套） | 治理方必须维护笛卡尔积（§3.3） | 脱敏清单可从 5 份降到 1 份 |
| 4 | **提供「可关闭流式内容键」的开关** | `openjiuwen.stream.*` 是正文分片副本，治理方无法用正则覆盖 | 直接消掉 P0-12 类泄漏 |
| 5 | **`span.events` 内容属性提供统一出口** | 事件属性当前无任何治理落点（我方 collector 无语句） | 事件通道可被治理 |
| 6 | **`redaction.py` 增加「掩码保留可读」模式** | 现只有「原文」与「sha256 不可读」两档，中间档缺失 | 可用对方的脱敏替代自建 |
| 7 | **为轨迹事件提供「不落 payload」选项** | `trajectory.payload` 单属性装整段 JSON，治理方无法安全入库 | 避免 P0-10 |
| 8 | **补低码 SwarmFlow 节点级遥测** | `00 §4` 已记录为空白 | 低码场景可用（与 Dify 同级） |
| 9 | **`session.state` 的 `transition` 取值域文档化** | 我方案例需穷举标签值（G-3） | 用例可写死断言 |
| 10 | **两套 provider 生命周期机制合并或给出协作规范** | `demand.py` 计数 vs `ProviderBundle.owns_*` 并存（C-4） | 接入方不会踩「双 shutdown」 |
| 11 | **指标单位统一到 ms 或提供单位声明** | 单位 `s` vs 我方 `ms`，1000× 差需逐条处理（F-5） | 消除换算错误 |
| 12 | **审计 SDK（L-b）开源或提供字段字典** | 当前审计只剩接线可见（B-1） | P6 可开工 |

### 4.6 我方适合提交社区的特性（**结论不变，补充证据**）

`49 §9` 的 12 项清单**仍然成立**。本次新增 3 条候选：

| # | 新增候选 | 为何对方需要 |
|---|---|---|
| 13 | **语义映射配置化（profile YAML + 版本号）** | 对方指标名硬编码在 `metrics.py`，跨版本改名即破坏消费方；`semantic_mapping_version` 机制可直接借鉴 |
| 14 | **未映射台账（`UNMAPPED` + 治理计数不占目录行数）** | 对方 `metricId==null` 的处置语义不明（`R-5` 相关），台账模式可作参考实现 |
| 15 | **档④ PII 值级脱敏规则集（手机号/身份证/银行卡/密钥，含 RE2 `\b` 版与 Java lookaround 版）** | 对方 `redaction.py` 只有 hash/truncate 两档；**RE2 与 Java 的正则差异**（`R-12`）是可复用的踩坑经验 |

### 4.7 阶梯实施（在 `49 §7` 基础上增量）

| 阶段 | 内容 | 依赖 | 门 |
|---|---|---|---|
| **S0 · 前置取证**（0.5~1 周） | ① 取得 L-b 审计内核或企业版发行物（解 B-1/B-2）② 实测 21 条指标是否真发（解 B-4）③ 压测轨迹事件 span 峰值（解 P4 容量） | 主人提供发行物/环境 | **S0 未过不进入 S1**（避免按未证假设施工） |
| **S1 · 治理前置 + 映射修正**（2~3 周） | ① 落 `TelemetryProviderExtension` 扩展包（P1）② 修正 F-1/F-2 两处映射 ③ collector 按「键 × 规则」展开（F-3/F-4）④ 双 `schema_version` 容忍 | S0-① | 脱敏抽检 0 泄漏 + 映射单测绿 |
| **S2 · 指标与信号接入**（3~4 周） | ① 新登记目录项（stuck ×2 / tool ×3 / 上下文构成 / 成本 / TPOT）② `session.state` 补 USG-014/015 分子 ③ `observable_gauge` 异步采集 ④ 上下文压缩面板 | S1 | 不变式 I-2/I-4 用例绿 |
| **S3 · 深度能力**（4~6 周） | ① 轨迹 v2 完整重放 ② 审计 UA/EVT 对账（P6）③ 团队协作形态（若需要） | S0-①（P6） | 端到端 + 压测 |

**工作量估算（增量，待复核）**：在 `49 §7` 的 A 85 / B 66 / A+B ~105 pd 基础上，本次新增项合计 **约 +20 ~ +30 pd**（F-3/F-4 键展开 ~3、P1 扩展包 ~5、P4 轨迹 v2 ~8、P5 会话与目录新登记 ~6、P3 成本/TPOT ~4、P6 审计对账 ~5，其中部分与上轮 A/B 重叠已扣除）。**注意**：本次未重算 A/B 基线，**仅给增量**；若 S0 取证发现 L-b 审计可用，P6 可省 ~3 pd。

### 4.8 风险与红线（务必遵守）

| # | 风险 | 红线 |
|---|---|---|
| 1 | **改上游** | **禁止改 openJiuwen 两仓代码**。所有治理走我方扩展包 + collector + 后端（`51`/`52`「不改内核」） |
| 2 | **PII 泄漏** | `OTEL_REDACT_*` 保持 `False`（`R-2`）；**档 A 键必须逐一展开**，不得只改一条就宣布完成 |
| 3 | **整键丢弃误伤诊断** | 档 B 只针对「分片副本 / 可逆编码 / 无诊断价值」三类；**正文类绝不整键丢**（`R-3` + 不变式 I-5 双向测） |
| 4 | **超长属性毁整批** | `openjiuwen.trajectory.payload` 等长字段**入口前丢弃**；后端保 `I-3`（单点失败不毁整批，带开关） |
| 5 | **静默丢弃** | 任何未映射/被拒点必须留查（**I-2**） |
| 6 | **缺数伪装** | `WAITING_*` 不得渲染为 0（**I-4**）—— F-1 就属此类 |
| 7 | **指纹变更** | 新登记目录项**不得改动既有指纹算法**（**I-6**） |
| 8 | **并发写者** | 本仓当前有并发施工（`git status` 大量未提交改动，最近提交 `0922-v0.1`）⇒ **本方案落地前先确认无并发写者**（主人口径：同一工作区单一写者） |
| 9 | **验收期冻结** | 跑 E2E/截图验收期间**不改 `src/`、不改 spec**（历史踩坑） |

---

## §5 待确认（Q1 ~ Q8）

| # | 问题 | 备选 | 我的建议 |
|---|---|---|---|
| **Q1** | 能否取得 **L-b `agent-runtime`（foundation 审计 SDK）** 源码或企业版发行物？ | ① 提供 ② 不提供，P6 搁置 | ① —— 否则 P6 与审计字段字典永远停在「未见」 |
| **Q2** | 21 条指标是否已在目标环境**实际发出**（`OTEL_ENABLED=true` 后）？ | ① 我方实测 ② 对方提供样例 OTLP | ①：搭建后跑 `OTEL_ENABLED=true` + 流量，抓 OTLP 报文落 `docs/tests/.../evidence/` |
| **Q3** | §3.3 的 **档 A / 档 B / 档 C 分档**是否采纳？（尤其「流式键整键丢弃」） | ① 全采纳 ② 只做档 A ③ 待与安全部门确认 | ①，并把分档表回写 `56 §D0`。**这是唯一能根治碎片化泄漏的办法** |
| **Q4** | `jiuwenclaw.session.active` 复用 `RUN-017` 还是新登记？ | ① 复用 + 加标签 ② 新登记 | ②（语义不同且采集路径不同：异步 gauge vs 同步 gauge） |
| **Q5** | 新登记指标（stuck / tool ×3 / 上下文构成 / 成本 / TPOT）是否**扩 96 条目录**？ | ① 扩目录（96→N） ② 走 `61` P13 外部指标通道 | ①（它们是**真源指标**，非外部补齐）；但会破「96 行」契约测试 ⇒ **须同批改测试**（`00 §6` T0-a 记录） |
| **Q6** | 成本族是否需要新增「成本」**维度**（现 7 族 RUN/REL/QLT/BUS/USG/AGT/GOV）？ | ① 新增 `CST-` 族 ② 挂 `RUN-` 下 | ①（成本是经营口径，混进运行性能会污染 `sub_dimension`） |
| **Q7** | 轨迹 v2 事件是否**全量接入**（含 span 数增长的容量代价）？ | ① 全量 ② 只接压缩/窗口提交两类 ③ 先压测再定 | ③：先按 §4.2 P4 压测，再决定 |
| **Q8** | 本次 §3.5 的 F-1/F-2 是否**立即施工修正**？ | ① 立即 ② 与目录扩项同批 | ②：F-1 需先有新落点，否则删了映射还是没地方放；**F-2 可立即**（落点 `AGT-016` 已存在） |

---

## §6 证据索引

| 主题 | 文件 | 关键行 |
|---|---|---|
| L-a 配置缺省 | `agent-core/…/extensions/observability/config.py` | 全文 69 行（`max_attributes=200`、`attribute_value_max_length=40960`、`redact_*=False`） |
| L-a 属性权威表 | `…/extensions/observability/semconv.py` | 247 行；`session.id` @**:238**；`gen_ai.tool.call.*` @**:89-90**；`openjiuwen.*` @**115,159,~60 键** |
| L-a 脱敏 | `…/extensions/observability/redaction.py` | 全文 60 行（`sha256:` + `truncate`） |
| L-a 后端投影 | `…/extensions/observability/backend_projection.py` | **文件头注释**（SpanProcessor 不能改只读属性）+ `:44-70` |
| L-a span 创建 | `…/extensions/observability/callback_handler.py` | `:737`(tool) `:941`(llm) `:1243`(reasoning) `:751-753,789-791`(内容键) |
| L-a 轨迹事件 | `…/extensions/observability/trajectory_events.py` | 全文 223 行（`schema_version=2`、`context.window.commit`） |
| L-a 压缩桥 | `…/extensions/observability/context_compression_handler.py` | 全文（四态、`compaction.completed`） |
| L-a 跨度与会话 | `…/extensions/observability/span_context.py` | `:79`(ActiveSpanTracker) `:166`(收敛) `:481`(`_root_registry`) |
| L-a 装配与需求 | `…/extensions/observability/runtime.py`、`demand.py` | `:941` 区、`demand.py` 全文 |
| L-a span 命名 | `…/harness/observability/run_span.py` | `:41-68`(`agent.{mode}.{sid}`) |
| L-a harness rail | `…/harness/observability/rail.py` | `:479` `:656` `:781` `:869` `:1004` |
| L-a 团队 | `…/agent_teams/observability/__init__.py`、`monitor_handler.py`、`rail.py` | `__init__` 成对挂载说明；`:393,433,481,517,599` |
| L-a 第三方桥 | `…/agent_teams/observability/codex/bridge.py`、`otel_receiver.py` | `bridge.py:355`(traceparent)；`otel_receiver.py:113` |
| **L-a 无 metrics/logs** | 全仓 grep | `get_meter\|create_counter\|MeterProvider\|OTLPMetricExporter` = **0**；`LoggerProvider\|OTLPLogExporter` = **0** |
| L-c 指标目录 | `jiuwenswarm/jiuwenswarm/telemetry/metrics.py` | **`:37-77`**（21 条全表） |
| L-c 属性表 | `jiuwenswarm/…/telemetry/attributes.py` | 全文 66 行（`gen_ai.tool.arguments` @:25、`gen_ai.context.*` @:41-46） |
| L-c 审计接线 | `jiuwenswarm/…/telemetry/audit.py` | 全文 218 行（UA/EVT、6 SUBMDL、中间件、`is_enterprise()` @:47,125,176） |
| L-c 会话与 stuck | `jiuwenswarm/…/telemetry/session.py` | `:62-63`(300000/30) `:232`(check) `:268,276`(指标) `:301`(state+reason) |
| L-c provider | `jiuwenswarm/…/telemetry/provider.py` | `:46`(ProviderBundle) `:102-123`(Resource 冲突) `:337`(`/v1/{signal}`) |
| L-c 扩展点 | `jiuwenswarm/extensions/sdk/telemetry_provider.py`、`base.py` | `telemetry_provider.py` 全文 25 行 |
| L-c 配置 | `jiuwenswarm/…/telemetry/config.py` | `:194-322`（全部 `OTEL_*`） |
| L-c 富化 | `jiuwenswarm/…/telemetry/enrichment/{callbacks,messages,skills,tokens}.py` | `tokens.py:246` `messages.py:290` `skills.py:146` |
| L-c 跨度注册 | `jiuwenswarm/…/telemetry/span_registry.py` | `:61` `:76` `:123` |
| 我方目录 | `src/main/resources/observability/metric-catalog-v1.yaml` | 96 条；`RUN-015`/`AGT-016`/`AGT-018`/`RUN-017`/`REL-016` 全文已核 |
| 我方映射 | `observability/backend/src/main/resources/semantic-mapping/openjiuwen-v1.yaml` | 全文 57 行（10 条映射） |
| 我方 collector | `observability/otel-collector/config-demo.yaml` | `:21-33`(trace) `:35-38`(log) `:41-49`(metric 6 删除) `:63-66`(insert) |
| 现行口径 | `docs/specs/observability/design/00-现行口径与作废条款索引-0922.md` | `R-1`~`R-12`、`I-1`~`I-6`、§4 跨框架速查 |
| 本轮导出物 | `tmp/debug/attrkeys.txt`（293 行，全部属性常量）、`tmp/debug/catalog_dump.txt`（96 条） | 可复跑：`scripts` 见 `tmp/debug/*.py` |

**复跑方式**（两步，避免命令行转义问题）：
```
python tmp/debug/dump_attrkeys.py > tmp/debug/attrkeys.txt 2>&1
python tmp/debug/dump_catalog.py  > tmp/debug/catalog_dump.txt 2>&1
```

---

## 附录 A · 本次对 `00` 索引的建议补充（待批准后同批改）

| 位置 | 建议新增 |
|---|---|
| `00 §4` 速查表 openJiuwen 行 | 把「三信号齐」改为「**两层合起来才齐**；L-a 仅 traces」；补「63+ 属性键未纳入我方治理」 |
| `00 §2` 新增 **R-13** | 「工具内容键只有 `gen_ai.tool.result` 一条」作为**作废表述**（P0-5 类漏项） |
| `00 §2` 新增 **R-14** | 「`gen_ai.skill.token.usage`→`RUN-015`」作废（F-1） |
| `00 §2` 新增 **R-15** | 「`gen_ai.skill.error.count`→`AGT-018`」作废（F-2） |
| `00 §3` 不变式 **I-5** 补充 | 「PII 脱敏范围含**同一数据的全部同义键**，须按键 × 规则展开」（§3.3 结论 1） |

## 附录 B · 一句话交付摘要

> **L-a 是 span 生产者（traces-only，11,396 行），L-c 是信号与治理接线者（21 条指标 + 三信号 provider，7,673 行），审计内核在未取证的 L-b。**
> **双方正确定位是「生产者 / 治理者」，不是替换关系。**
> **结合的六条主路径是**：① 进程内 provider 注入做治理前置（唯一能覆盖 `span.events`）② 属性面静态/动态分治 ③ 吸收成本/TPOT/上下文构成等 10 项独有指标 ④ 轨迹 v2 双版本接入（须先压测）⑤ 会话 stuck 与状态机直接补 `USG-014/015` 分子 ⑥ 审计 UA/EVT 对账（受 L-b 与 `is_enterprise()` 阻塞）。
> **必须先处理的三件事**：修 F-1/F-2 两处映射错配、把工具与 `openjiuwen.*` 内容键纳入脱敏（P0 级）、消除两仓缺省值冲突。

---

## 附录 C · 0926 第三仓取证：`foundation` 定位与 4 个缺口闭合

> 触发：主人反馈「没找到 foundation 在哪」，并要求核 `https://gitcode.com/openJiuwen` 全组织 + 判断还需下载哪些仓。
> 结论：**foundation 不是独立仓，是 `agent-runtime` 仓的子目录**。已克隆并完成取证，**一次闭合 4 个原「未证」项**。

### C.1 `foundation` 的精确位置（唯一真值出处）

来源不是"文档说"，而是 **`jiuwenswarm/pyproject.toml:23` 的依赖声明**：

```
"openjiuwen-runtime-foundation[link-mtls] @ git+https://gitcode.com/openJiuwen/agent-runtime.git@develop#subdirectory=foundation"
```

拆解：**仓 = `agent-runtime`** ｜ **分支 = `develop`**（注意不是 `dev-stable`）｜ **子目录 = `foundation/`** ｜ **Python 包名 = `openjiuwen_runtime.foundation`**

```bash
# 复现命令（已执行，HEAD = c115498）
git clone --single-branch --branch develop --depth 1 \
  https://gitcode.com/openJiuwen/agent-runtime.git D:/GitHub/agent-runtime
```

`agent-runtime` 实际结构（README 自述）：
```
agent-runtime/
├── applications/      # Agent 应用与运行支持
├── cli/  docker/  docs/  scripts/
├── foundation/        # ← 基础库：DB、端口、部署工具、审计 SDK
├── management/        # 部署管理核心与部署器
├── server/            # FastAPI 管理服务
└── service/           # 应用抽象与服务层
```

**`foundation/` 内部**（`foundation/openjiuwen_runtime/foundation/`）：
`audit/` · **`audit_v2/`** · `config/` · `db/` · `log/` · `messaging/` · `security/`

> ⚠️ 注意 README 对 foundation 的描述只提「SQLite/MySQL、端口、虚拟环境、Docker 工具、日志」，**没提审计** —— 但 `jiuwenswarm/telemetry/audit.py:5-7` 明确 `from openjiuwen_runtime.foundation import audit`。**README 与代码不一致，以代码为准**（本仓既有铁律）。

### C.2 一次闭合的 4 个缺口

| # | 原状态（本文 §0 / §4.2） | 0926 实证 | 影响 |
|---|---|---|---|
| **C-1** | **B-1**：审计内核不可见 ⇒ P6 无法开工 | ✅ **审计字段字典全文到手**：`audit/` **1,500 行** + `audit_v2/` **643 行**（合计 **2,592 行**，含 `facade.py` 291 / `attributes.py` 278 / `emitter.py` 222 / `context.py` 210 / `schema.py` / `validator.py`） | **P6 从「阻塞」转为「可开工」**（仍需企业版发行物确认线上形态，见 C-4） |
| **C-2** | **B-2**：前台 UI 疑为闭源镜像 | ✅ **前台是开源的**：`applications/observability/web/`（React+Vite+Tailwind+i18n 中英双语，Apache-2.0），且 `docker/observability.nginx.conf.template`、`Dockerfile.observability` **都在本仓** | 原「前台闭源 ⇒ 我方生态位机会」的**论据要换**：不是「闭源」，而是「**开源但能力极窄**」（见 C-3） |
| **C-3** | 未知 | ✅ **对方前台 = 一个只查 Loki 的审计日志台**：`services/api.ts` 仅封装 `LokiApi.queryRange` → `/loki/api/v1/query_range`；页面只有 `AuditLogTab.tsx` + **`PlaceholderTab.tsx`**；**无后端服务**（`applications/observability/` 下只有 `web/`） | **与我方零重叠**：无指标大屏、无 trace 瀑布、无 session replay。**我方生态位更明确了** |
| **C-4** | 企业版栈不可见 | ✅ **`deploy/jiuwenswarm-ee/` 完整可见**：**28 个 handler** + **24 个模板**，含 `otel.template.yaml` / `loki.template.yaml` / **`observability.template.yaml`**（端口 **5274**，env `OBSERVABILITY_LOKI_URL`）/ `link-mtls.template.yaml` / `rabbitmq` / `minio` / `nfs-sc` | **对方企业版可观测链路确认为**：**OTel Collector → Loki → 观测台前端（直连 Loki）**，**只有 logs 一种信号进前台** |

### C.3 审计字段字典（解 B-1 的核心证据，`audit/constants.py` 全文）

| 组 | 内容 |
|---|---|
| **HEADER（11）** | `schema_version` · `timestamp` · `level` · `data_center` · `system_code` · `node` · `trace_id` · `txn_seq` · `pid` · `tid` · `caller` |
| **CONTENT（15）** | `UID` · `CUSTID` · `SRCIP` · `DSTIP` · `COST` · `UA` · `EVT` · `MSG` · `RSPCD` · `SUBMDL` · `PROC` · `SVRNAM` · `ACTION` · `SANDBOXID` · `RESULT` |
| **REQUIRED（9）** | `timestamp` · `level` · `UID` · `CUSTID` · `SRCIP` · `DSTIP` · `RSPCD` · `SUBMDL` · `PROC`（`UA`\|`EVT` 随 `event_type` 二选一） |
| **`RSPCD` 码表（7）** | `0000` 操作成功 ｜ `E001` 认证失败 ｜ `E002` 越权访问 ｜ `E003` 会话过期 ｜ `E004` 参数错误 ｜ `E005` 系统异常 ｜ `E999` 未知错误 |
| **`LEVELS`** | DEBUG / INFO / WARN / ERROR / FATAL |
| **时间纪律** | `TIMESTAMP_FORMAT_DEFAULT = "yyyyMMdd-HH:mm:ss.SSS"`；**`NTP_SYNC_INTERVAL_DEFAULT="300s"`、`NTP_MAX_OFFSET_MS_DEFAULT=500`、`NTP_FAILOVER_DEFAULT=True`** ⇒ 审计对时钟准确性有硬要求 |
| **传输形态** | `OTEL_LOGGER_NAME = "openjiuwen.audit"`；`ATTRIBUTE_VALUE_MAX_LENGTH_DEFAULT = 10240`；`PLACEHOLDER_DEFAULT = "-"`；`SERVICE_NAME_PREFIX = "jiuwenswarm-"` |

**关键推论**：审计走 **OTel LogRecord attributes**（`audit/attributes.py` 首行自述「按 format 字段清单组装 OTEL LogRecord attributes」）—— 这**解释了 `49 §0.1 K2` 的「企业版 logs-only」**：审计流即 logs 流。

**对 P6（§4.2）的净影响**：
- 原阻塞「字段字典不可见」**已解**；`SUBMDL` 6 值、`PROC` 挂点表、`RSPCD` 码表全部可对齐。
- **剩余阻塞**：`is_enterprise()` 门控仍在（开源版 `audit_claw_log` = no-op）⇒ 需企业版发行物确认**落库形态**（Loki 之外是否另有库）。
- **新增强 → 我方价值论据**：对方自己的 `2026-08-production-observability.md` 承认「**日志不足以定位问题**」——3MB／23 分钟真实样本中 **0 条业务日志、0 条 WARNING/ERROR**，约 13,000 条为框架周期任务刷屏；且 `AGENT_RUNTIME_LOG_LEVEL` 曾是**死配置**。**这是我方观测台存在价值的最强外部证据（对方自述）**。

### C.4 对本文正文的修正（同批生效）

| 位置 | 原表述 | 修正为 |
|---|---|---|
| §0 **B-1** | 「审计内核未证」 | **已证**（见 C.3）；剩余未证的是「企业版线上落库形态」 |
| §0 **B-2** | 「企业版发行物差异未证」 | 企业版**部署模板**已证（C-2/C-4）；**发行物 jar/镜像**仍未证 |
| §2.2 **B5** | 「内核在 L-b（未取证）」 | **已取证**：`agent-runtime/foundation/openjiuwen_runtime/foundation/audit{, _v2}/` |
| §4.2 **P6** | 「只能拿到企业版发行物或 L-b 源码后开工」 | **字段层已可开工**；建议与 `RSPCD` 码表、6 个 `SUBMDL`、15 个 CONTENT 字段**逐一对齐我方 `GOV-001~016`** |
| §3.2 第 12 行 | 「审计：对方给事件流水，我方给指标体系」 | **不变**，且现在有字段级证据支撑 |

### C.5 组织全清单（24 仓）与下载建议

**已完成**：`agent-core`（L-a）· `jiuwenswarm`（L-c）· **`agent-runtime`（L-b，本次新增）**

| 优先级 | 仓 | 语言 | 为什么值得下（对**银行 AI 可观测**场景） |
|---|---|---|---|
| **P0 ✅已下** | `agent-runtime` | Python | foundation 审计内核 + 企业版 24 模板 + 开源观测台前端 + 运行时 `/visualization` 诊断 |
| **P0 建议** | **`agent-solution`** | **Java** | 自述「面向**金融**、制造、电力、交通、油气矿山、公共事业等行业的解决方案与通用能力组件扩展仓库」——**银行场景的直接参照物，且是 Java**（1,906 提交） |
| **P0 建议** | **`agent-core-java`** | **Java** | Core 的 Java 版（5.41K star）。**主人信创域是 Java/Spring AI** ⇒ 若要评估「Java 侧对标或复用」，这是唯一入口 |
| **P1** | **`agent-studio`** | TSX | 零码/低码**可视化开发与工作流编排**（7.22K star）。`00 §4` 记录「低码 SwarmFlow 无节点级遥测」为空白 —— **要看低码侧可观测，只能看此仓**（主人历史场景含 DIFY 低码） |
| **P1** | `community` | Markdown | 社区章程 / 规范 / **CLA 签署** —— 主人关心的「我方代码贡献社区」的流程入口 |
| **P1** | `docs` | Markdown | 文档中心（各 SIG 组技术文档与手册），可能有 observability 设计文档 |
| **P2** | `agent-runtime-java` | Java | Java 版 Agent Server / Runtime Manager（29 star，较新） |
| **P2** | `skillhub` | Python | Skill 托管分发，**ClawHub 兼容**（主人用过 clawhub） |
| **P2** | `agent-memory` | Python | 长期记忆模块（主人曾评估 agent-memory skill） |
| **P2** | `agent-protocol` | C++ | MCP / A2A 协议 SDK（若涉及协议对接） |
| **P3 可不下** | `deepsearch` · `sciencediscovery` · `jiuwensymbiosis`（具身）· `agent-os` · `agent-infer` · `model-router` · `agent-store` · `agent-tools` · `agent-dx` | — | 与「银行可观测治理」无直接关系 |

**投入产出结论**：`agent-runtime` 这一步是**本轮最高性价比动作**（一次闭合 4 个缺口）。若只再下 2 个，选 **`agent-solution` + `agent-core-java`**（都是 Java，直接服务主人信创域的对标与复制诉求）。

### C.6 复现命令

```bash
# P0（已执行）—— foundation 审计内核 + 企业版模板 + 观测台前端
git clone --single-branch --branch develop --depth 1 \
  https://gitcode.com/openJiuwen/agent-runtime.git D:/GitHub/agent-runtime

# P1 —— 行业解决方案（Java，含金融）
git clone --single-branch --branch main --depth 1 \
  https://gitcode.com/openJiuwen/agent-solution.git D:/GitHub/agent-solution

# P1 —— Java 版 Core SDK
git clone --single-branch --branch develop --depth 1 \
  https://gitcode.com/openJiuwen/agent-core-java.git D:/GitHub/agent-core-java

# P1 —— 低码/零码工作流编排（可观测空白区）
git clone --single-branch --branch develop --depth 1 \
  https://gitcode.com/openJiuwen/agent-studio.git D:/GitHub/agent-studio
```
> 分支可能变更，克隆前可用 `git ls-remote --heads <url>` 对账（本仓既有纪律）。
