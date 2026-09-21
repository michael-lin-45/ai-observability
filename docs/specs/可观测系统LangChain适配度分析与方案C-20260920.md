# LangChain / LangGraph 系统可观测适配度分析

> 生成时间：2026-09-20 | 依据：全仓静态扫描实测（当前系统契约）+ LangChain/LangGraph 官方文档与生态插桩查证
> 关联：`docs/specs/可观测系统跨Agent平台移植方案-高码SpringAI与低码Dify双场景-20260920.md`（本文是其第三个场景的补充）
> 版本前提：分析基于 **LangChain 1.0 / LangGraph 1.0** 语义（`opentelemetry-instrumentation-langchain >= 0.33`）

---

## 0. 结论

**适配度：介于高码与低码之间，且明显偏向高码一侧——是三场景里「接得最省力」的一个。**

| 维度 | 判定 |
|---|---|
| 采集层（Collector） | ✅ **适配且更好** —— LangChain 原生 emit 标准 `gen_ai.*`，属性比 Dify 规范；但现有 `transform/redact` 仍会剥离内容键，需专用 pipeline |
| 存储层 | ✅ 适配（全量属性入库） |
| Trace 查询 / 展示 | 🟡 **需补属性映射，但补得动** —— 缺 `intent` / `agent.layer`，然而 LangChain 是代码框架，**可以在代码里补埋**（Dify 补不了） |
| 指标（96 条） | 🟡 **双保险** —— 既可 collector 注入，也可在自定义 callback 里**直接写 `ai.metric.id`**（无损，这是 Dify 做不到的） |
| 会话回放 | 🟡 **数据源最好** —— LangGraph 的 **checkpointer** 天然按节点持久化全量状态且可 replay，比 Dify 的 API 拉取强一个量级 |
| 业务事件 / 漏斗 | 🟡 需自己埋（代码可控，可做） |
| 满意度 | 🟡 需自己埋（无内置反馈 API，但可加） |
| AI 洞察 | 🟡 取决于指标覆盖度，可达 **85–90%** |
| 安全脱敏 | ⚠️ **缺（同 Dify）** + 🔴 **额外一条合规红线**（内容捕获开关，见 §5） |

**一句话**：LangChain 场景的形态是「**高码模式的 Python 版**」——**能改代码**（像 Spring AI），但**埋点 SDK 要从 Java 重写成 Python**（约 60 文件 / 7,963 行等价的 Python 实现）。它不是「架适配网关」（Dify），也不是「直接复用 SDK」（Spring AI Java）。

**能力上限约 85–90%**——唯一真正拿不到的是**前端体验类指标**（首屏时延、卡片渲染失败率），那取决于前端是否也在我们影响范围内。

---

## 1. LangChain / LangGraph 的可观测出口盘点

LangChain 生态的可观测出口**比 Dify 丰富得多**，而且有**多条 OTLP 路径**可选：

| 路径 | 包 / 组件 | 说明 |
|---|---|---|
| **官方 OTel 插桩** | `opentelemetry-instrumentation-langchain`（>=0.33） | OTel contrib 官方维护，emit `gen_ai.*` 属性 |
| **LangGraph 原生 tracer** | `langchain.callbacks.tracers.opentelemetry.OpenTelemetryCallbackHandler` | LangGraph v0.2+ 内置 |
| **OpenInference（Arize）** | `openinference-instrumentation-langchain`（Py） / `@arizeai/openinference-instrumentation-langchain`（JS） | 生态最成熟，支持 LangChain.js |
| **Microsoft 方案** | `AzureAIOpenTelemetryTracer`（`langchain-azure-ai`） | 以 callback 形式附着，用 active TracerProvider |
| **零代码自动插桩** | `opentelemetry-instrument python app.py` | 不改一行代码即可出 span |
| **自定义 callback** | `BaseCallbackHandler` | 🔑 **本场景最关键的一条**：可拦截 run 生命周期，写我们自己的属性 |

### 1.1 LangChain 1.0 原生 emit 的 `gen_ai.*` 属性（实测清单）

| 属性 | 示例 |
|---|---|
| `gen_ai.system` | `anthropic` |
| `gen_ai.request.model` | `claude-sonnet-4-6` |
| `gen_ai.request.temperature` | `0.0` |
| `gen_ai.usage.input_tokens` | `1234` |
| `gen_ai.usage.output_tokens` | `567` |
| `gen_ai.response.finish_reasons` | `["stop"]` |

> 📌 **与 Dify 的关键差异**：LangChain 是**纯 `gen_ai.*` 标准语义**；Dify 是「`gen_ai.*` + 自有键（`node.id`/`node.type`）**混合**」。这意味着**属性归一化的工作量 LangChain 更小**。

### 1.2 LangGraph 的 span 层级

```
LangGraph.invoke                      ← 根 span（一次图执行）
  └─ LangGraph.node.<node_name>       ← 节点 span
       └─ LangGraph.subgraph.<name>   ← 子图 span（嵌套）
            └─ (内层 node / LLM / tool span)
```

嵌套层级可用 `subgraphs: true` 参数获取，namespace 元组表示图嵌套路径（如 `["outer","inner"]`）。

---

## 2. 逐层适配判定（对照当前系统九层）

| # | 层 | 判定 | 依据与差距 |
|---|---|---|---|
| 1 | 采集层 Collector | 🟡 **半适配** | 协议通、`gen_ai.*` 规范；但现有 `transform/redact` 明确 `delete_key(span.attributes, "gen_ai.completion")` / `gen_ai.output.messages` / `gen_ai.input.messages`，会**主动剥离内容**。需 Dify 同款「专用 pipeline」 |
| 2 | 存储层 spans 表 | ✅ **适配** | `buildAttributesJson()` 全量属性入库 |
| 3 | Trace 查询 / 展示 | 🟡 **可补齐** | `TraceQueryService` 依赖 `agent.layer` / `intent` / `agent.name` / `graph.node.id`。LangChain 不写这 4 个，但**代码可控 ⇒ 可在自定义 callback / 节点包装器里补写**。映射建议见 §4.3 |
| 4 | 指标（96 条） | 🟡 **可补齐（双保险）** | `resolveMetricId()` 回退链：`ai.metric.id` → 硬编码旧名 → `null`。LangChain 写的是 `gen_ai.usage.input_tokens`，**不是** `gen_ai.token.type` ⇒ 现有兼容回退命中不了。但**两条路都能走**：① collector 规则注入 ② **代码里直接写 `ai.metric.id`（无损，推荐）** |
| 5 | 会话回放 | 🟡 **数据源最优** | 无 `SessionEvent` 协议，需自研 Python 生产者；但 **LangGraph checkpointer 按节点持久化全量状态且可 replay**（`getStateHistory(config, {subgraphs:true})`）⇒ 会话/挂起/恢复的数据源质量远超 Dify 的 API 拉取 |
| 6 | 业务事件 / 漏斗 | 🟡 需自己埋 | LangChain 无内置业务事件概念，但代码可控 |
| 7 | 满意度 | 🟡 需自己埋 | 无内置反馈 API（Dify 有 `/messages/{id}/feedbacks`），需自建 |
| 8 | AI 洞察 | 🟡 取决于指标覆盖 | 指标补齐后可达 85–90% |
| 9 | 安全脱敏 | ⚠️ **缺 + 红线** | `redaction-policy-v1.yaml` 只在上报端（Java）生效，Python 侧无此层 ⇒ 需在 Python 埋点层实现**等效脱敏**；另有内容捕获开关的合规红线（§5） |

---

## 3. 三场景横向对比

| 维度 | Spring AI（Java 高码） | **LangChain / LangGraph（Python 高码）** | Dify（低码） |
|---|---|---|---|
| **接入形态** | 装 SDK（复用现成 Java 埋点层） | **装 SDK（需 Python 重写）** | 架适配网关（不碰源码） |
| 能否改代码 | ✅ | ✅ | ❌ |
| 埋点层复用 | ✅ 60 文件直接复用 | ❌ **需 Python 重写（最大成本项）** | ❌ 不适用 |
| OTel 插桩生态 | 🟡 自研埋点为主 | ✅ **最成熟**（官方 + OpenInference + 原生 tracer + 零代码） | 🟡 原生但属性键杂 |
| 属性语义 | 自定义为主 | ✅ **纯 `gen_ai.*`** | 🟡 `gen_ai.*` + 自有键混合 |
| 能否写 `ai.metric.id` | ✅ 无损直写 | ✅ **无损直写** | ❌ 只能 collector 注入（有损） |
| **`intent` 可否补齐** | ✅ 有路由层，直接埋 | 🟡 **可自己埋**（supervisor 路由决策天然就是 intent） | ❌ **天生缺失** |
| 工作流拓扑 | ✅ 代码里有 Graph 定义 | ✅ **StateGraph 定义可程序化导出** | 🟡 需导入 DSL |
| 会话语义数据源 | 🟡 自研 outbox | ✅ **checkpointer（可 replay）** | 🟡 API 拉取（分钟级延迟） |
| 前端体验指标 | 🟡 可埋（控制前端） | ❌ 拿不到（除非前端也埋） | ❌ 拿不到 |
| **能力上限** | **完全对等** | **85–90%** | **60–70%** |
| 主要成本 | 抽 starter + 指标重做 | **Python 埋点层重写** + 指标重做 | collector pipeline + 4 适配器 + 契约 |

---

## 4. 方案 C：LangChain / LangGraph 的 Python 埋点层

### 4.1 目标形态

写一个 Python 包（如 `agent-observability`），对应 Java 版 `agent-observability-spring-boot-starter` 的角色，提供以下组件：

| 组件 | 对应 Java 版 | 职责 |
|---|---|---|
| `ObservabilityCallbackHandler(BaseCallbackHandler)` | `AgentSpanContext` + `TurnLifecycleMetrics` | 拦截 run 生命周期，管理 span 上下文栈 |
| `traced_node()` 节点包装器 | `GraphTraceLifecycleListener` | 为 LangGraph 节点建 span（**绕开 callback 继承问题**，见 §5.1） |
| `MetricIdResolver` | `MicrometerMetricRecorder` | 写 `ai.metric.id` / `ai.metric.kind` |
| `SessionEventProducer` | `SessionBridge` + `SessionOutboxDispatcher` | 会话事件 HTTP 推送到 `SessionEventIngestController` |
| `BusinessEventClient` | 前端埋点 | 业务事件 POST 到 `BusinessEventController` |
| `RedactionFilter` | `RedactingObservationHandler` + `redaction-policy-v1.yaml` | **上报端脱敏（Python 侧必须重建）** |
| `TopologyExporter` | `GraphDefinitionRegistry` | 从 `StateGraph` 导出节点/边拓扑 |
| `TTFTRecorder` | `ObsChatModel` 的 TTFT 采集 | 从流式回调采首 token 时延 |

> 实现建议：**不要重新发明 span 管理**。底层直接挂 OTel Python SDK（`TracerProvider` + `BatchSpanProcessor` + `OTLPSpanExporter`），我们的包只负责「建 span + 写属性 + 脱敏 + 推事件」这四件事。

### 4.2 接入方式

```python
# tracing.py —— 必须在业务代码之前 import
from opentelemetry import trace
from opentelemetry.sdk.trace import TracerProvider
from opentelemetry.sdk.trace.export import BatchSpanProcessor
from opentelemetry.sdk.resources import Resource
from opentelemetry.exporter.otlp.proto.http.trace_exporter import OTLPSpanExporter

resource = Resource.create({
    "service.name": "xx-agent-system",     # ← 多系统隔离键（见总方案 §7）
    "service.version": "1.0.0",
    "deployment.environment": "prod",
})
provider = TracerProvider(resource=resource)
provider.add_span_processor(BatchSpanProcessor(
    OTLPSpanExporter(endpoint="http://<collector>:4318/v1/traces"),
))
trace.set_tracer_provider(provider)

# 我们的埋点层
from agent_observability import ObservabilityCallbackHandler, traced_node
```

### 4.3 属性映射表（LangChain → 当前系统契约）

| LangChain / LangGraph 写的 | 需映射为 | 方式 |
|---|---|---|
| `gen_ai.request.model` | `model.name` | collector transform 或 callback 直写 |
| `gen_ai.usage.input_tokens` | `ai.token.input` + `ai.metric.id=RUN-011` | callback 直写（推荐） |
| `gen_ai.usage.output_tokens` | `ai.token.output` + `ai.metric.id=RUN-012` | 同上 |
| LLM span duration | `ai.metric.id=RUN-005` | 同上 |
| `LangGraph.node.<name>` | `graph.node.id` + `agent.name` | 节点包装器补写 |
| **supervisor / router 的 `Command(goto=...)` 决策** | **`intent`** | 🔑 **这是 LangChain 场景的独有优势**：路由决策值天然就是 intent，直接埋 |
| LangGraph 层级（node / subgraph） | `agent.layer` = L0/L1/L2 | 按嵌套深度映射（subgraph 深度 → 层级） |
| thread_id | `session.id.token` | 补写 |
| graph 定义（节点/边） | `graph.id` + 拓扑注册 | `TopologyExporter` |
| 流式首 token 时刻 | `ai.metric.id=RUN-004` + `gen_ai.client.operation.time_to_first_chunk` | `TTFTRecorder` |

> 🔑 **LangChain 场景最有价值的一条**：LangGraph 的 **supervisor / 路由节点决策**（`Command(goto=...)` 或 conditional edge 的返回值）**天然就是我们的 `intent`**，而且比 Spring AI 场景的意图路由更结构化（图路由是枚举，不是自由文本）。**这条让 LangChain 场景的意图类指标不但能补，而且质量可能更高。**

---

## 5. 三个必须预先解决的技术难点

### 5.1 ⚠️ 难点一：LangGraph subgraph 的 callback 不继承（会静默丢 span）

**问题**（业内标记为 P28）：挂在父 runnable 上的 `BaseCallbackHandler`，**不会**在内层 agent tool 调用上触发——LangGraph 为每个 subgraph 创建**子 runtime，callback 不继承**。后果：

- subgraph 内的 span 变成 **orphan**（挂在错误的父节点下）
- 或者**根本不出现**
- ⇒ SLO 仪表盘会**低估最关键的那部分时延**（嵌套 agent 循环）

这是**静默故障**：不报错、不告警，只是数据少了。

**三种解法（推荐组合使用）**：

| 解法 | 做法 | 评价 |
|---|---|---|
| **① 节点包装器（推荐主路）** | 不用 callback 挂载，改用 `traced_node(fn, name)` 显式包装每个节点函数，在节点内部建 span | ✅ 最可靠，不受继承机制影响；需在每个节点定义处包一层 |
| **② 显式向下传递 callbacks** | 每次 invoke subgraph 时显式传 `config={"callbacks": [...]}` | 🟡 有效但易漏，且依赖 LangGraph 内部实现 |
| **③ `subgraphs: true` 补采** | 用 `app.stream(input, {subgraphs: true})` 拿到嵌套 namespace，事后补齐父子关系 | 🟡 适合补偿校验，不适合主路 |

> 📌 **落地要求**：必须在 PoC 阶段**专门验证嵌套 subgraph 的 span 是否完整**（建议用 recursion/嵌套层数 ≥ 2 的 supervisor 图做验证），否则会得到一个「看起来正常但少数据」的观测系统。

### 5.2 🔴 难点二：内容捕获的合规红线（银行场景一票否决）

LangChain 生态采集 prompt/completion 内容的标准开关是：

```bash
export OTEL_INSTRUMENTATION_GENAI_CAPTURE_MESSAGE_CONTENT=true
export TRACELOOP_TRACE_CONTENT=true   # OpenLLMetry 别名
```

**行业共识（含官方文档与实施指南）明确划的红线**：

| 场景 | 允许 |
|---|---|
| 开发/测试（合成输入） | ✅ true |
| 单租户内部工具（后端 RBAC 严格） | ✅ true |
| 多租户 SaaS，**无上游脱敏** | ❌ **Hard no** |
| **金融 / 医疗 / 法律，无法务签字** | ❌ **Hard no** |
| 多租户 SaaS，有上游脱敏 | ✅ true（span 看到的是已脱敏文本） |

**银行场景 ⇒ 必须走第 5 行**：`CAPTURE_MESSAGE_CONTENT` **保持 false**，内容治理只走我们自己的通道——在 Python 埋点层里**先脱敏、再写入** `ai.io.prompt` / `ai.io.response`（这两个键在现有 collector 配置里是**明确放行**的治理通道）。

> ⚠️ 这与总方案里 Dify 场景的三个致命点之一**同源**：脱敏必须在**上报端**完成，而 Python/Dify 侧都没有现成的 Java 脱敏 handler。**这是三场景共同的必做项。**

### 5.3 难点三：异步与流式的 TTFT 采集

LangChain 的流式走 `astream_events`（v2），首 token 时延需要从事件流里采，而不是从最终 span duration 反推。

- 用 `astream_events` 捕获第一个 `on_chat_model_stream` 事件时刻
- 写入 `ai.metric.id=RUN-004`（对应 `RUN-004` 首 token 时延）
- ⚠️ 注意 Python 异步上下文与 OTel context propagation 的配合（`contextvars` 在 `asyncio` 下的 span 归属）

---

## 6. 与总方案的衔接（需回填项）

本文是总方案的**第三场景补充**。三场景并列后，总方案中以下内容需要修订：

| 总方案位置 | 需回填内容 |
|---|---|
| §0 结论表 | 增加 LangChain 一行（能力上限 85–90%） |
| §2 Dify 适配性评估 | 标题改为「低码 Dify 适配性评估」，避免被误读为覆盖全部 |
| §3 两方案不一样在哪 | 改为**三方案对比**（本文 §3 可直接引用） |
| §4 / §5 | 保留；**新增方案 C**（本文 §4） |
| §6 契约显式化 | **优先级提升**：新增 Python 接入方（按 Java DTO 反推报文格式的成本更高）→ 建议 `SessionEvent` / `BusinessEvent` 契约从 P0 提前到「Phase 0 第一个交付物」 |
| §7 多系统并存 | 三场景并存 ⇒ 多租户改造从「建议」升级为「**前置必做**」 |
| §9 风险清单 | 新增：LangGraph subgraph callback 不继承（静默丢 span）、内容捕获开关合规红线 |
| §10 待确认问题 | 新增：目标 LangChain 版本（1.0？）、是否已有 LangSmith（需评估其外网属性）、前端是否在可控范围 |

---

## 7. 一句话总结

**LangChain/LangGraph 是三场景里最好接的一个**：能改代码（不像 Dify 受制于人）、OTel 生态最成熟（原生 `gen_ai.*`）、还能把 supervisor 的路由决策**无损地**变成 `intent`、把 checkpointer 变成会话回放的数据源。

**代价是**：Java 那 60 文件 / 7,963 行的埋点层要在 Python 里重写一遍——这是本场景**最大的单项成本**，而且**不能靠「复用」省掉**（语言不通）。

**两个必须先解决的坑**：① LangGraph subgraph 的 callback 不继承（静默丢 span，不报错）；② 内容捕获开关在金融场景是硬红线。
