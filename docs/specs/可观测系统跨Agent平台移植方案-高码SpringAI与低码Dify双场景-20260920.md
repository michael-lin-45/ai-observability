# 可观测系统跨 Agent 平台移植方案
## ——高码（Spring AI / Spring AI Alibaba）与低码（Dify）双场景

> 生成时间：2026-09-20 | 依据：全仓静态扫描实测 + Dify 官方文档/源码结构查证
> 关联文档：
> - `docs/reviews/可观测系统代码盘点与跨系统移植评估-20260920.md`（代码体量基线）
> - **`docs/specs/可观测系统LangChain适配度分析与方案C-20260920.md`（第三场景：LangChain / LangGraph）**
>
> ⚠️ **本文覆盖两个场景（高码 Spring AI / 低码 Dify）。第三场景 LangChain/LangGraph 见上述独立文档**，其能力上限约 85–90%，形态为「高码模式的 Python 版」。三场景并列后，本文 §6/§7/§9/§10 有若干回填项，见该文档 §6。

---

## 0. 三个问题的直接回答

| 问题 | 回答 |
|---|---|
| **当前系统对 Dify 之类低码工作流适配吗？** | **不适配。** 准确说是「收得进来，但收进来是哑数据」。OTLP 这一层能通，但后端依赖的 4 个业务属性（`agent.layer`/`intent`/`agent.name`/`graph.node.id`）+ 指标归属键（`ai.metric.id`）Dify 一个都不写 ⇒ **Trace 列表的业务列全显示"未识别"、96 条指标全空、会话/业务事件/满意度/洞察四页全空**。更危险的是：**脱敏那层会失效**。 |
| **两种情况移植方案一样吗？** | **不一样，而且差异是结构性的。** 高码是「往目标系统里装 SDK」，低码是「在目标系统外面架适配网关」。前者能达到完全功能对等，后者有明确的能力天花板。 |
| **要两套方案吗？** | **要。** 见 §4（高码 SDK 方案）与 §5（低码适配网关方案），两者只有「采集/存储层」复用，接入层几乎不共享代码。 |

---

## 1. 先明确「要接什么」——当前系统的接入契约

移植的本质是让新系统满足这份契约。契约有三入口、四类必需属性。

### 1.1 三个数据入口

| # | 入口 | 端点 | 协议性质 | 承载能力 |
|---|---|---|---|---|
| ① | **OTLP 上报** | `POST /v1/{traces,metrics,logs}`（collector 4317/4318 → 后端 9090） | **标准协议** | Trace 树 / 日志 / 指标点 |
| ② | **会话事件** | `POST /api/v1/sessions/…`（`SessionEventIngestController`） | 🔴 **自研协议** | 会话回放、多轮挂起可视化、轮次终态 |
| ③ | **业务事件** | `POST /api/v1/business-events`（`BusinessEventController`） | 🔴 **自研协议** | 转化漏斗、UV/激活、前端体验指标 |

### 1.2 后端强依赖的属性契约（这就是「插座」）

实测 `TraceQueryService` / `OtlpParserService` 的属性消费清单：

| 属性 | 用途 | 缺失后果 | 硬/软 |
|---|---|---|---|
| `ai.metric.id` | **指标归属**（`resolveMetricId()` 第一优先级） | 指标不落 `metric_fact` 的 `metric_id` ⇒ 该指标永久 NO_DATA | 🔴 硬 |
| `agent.layer` | L0/L1/L2 三级分层（回退到 operationName 前缀） | Agent 链路图无法分层 | 🔴 硬 |
| `intent` | 业务语义列 + 归一为领域标识（前端 Badge 取值） | Trace 列表 intent 列显示「未识别」 | 🔴 硬 |
| `agent.name` | Agent 链路显示名 | 链路显示为裸 span 名 | 🟠 软 |
| `graph.node.id` / `graph.id` | 工作流节点拓扑还原 | 节点级视图降级为纯 span 树 | 🟠 软 |
| `model.name` / `ai.token.input` / `ai.token.output` | Token 成本归因 | Token 成本页空 | 🟠 软 |
| `rag.*` | RAG 命中/召回观测 | RAG 面板空 | 🟡 软 |

**`resolveMetricId()` 实测回退链**（`OtlpParserService:838-863`）：

```
1) attributes["ai.metric.id"]                     ← 只有本项目埋点会写
2) 硬编码旧名映射：
     llm.operation.duration            → RUN-005
     llm.token.input / .output         → RUN-011 / RUN-012
     gen_ai.client.operation.duration  → RUN-005
     gen_ai.client.operation.time_to_first_chunk → RUN-004
     gen_ai.client.token.usage + gen_ai.token.type=input|output → RUN-011/012
3) 都不命中 → null（指标不归属任何目录 ID）
```

> ⚠️ 注意第 2 步末条：它要求 `gen_ai.token.type` 属性。而新版 Dify 写的是 `gen_ai.usage.input_tokens` / `gen_ai.usage.output_tokens`（OTel GenAI 新语义约定），**属性名对不上**，所以连这条兼容回退也命中不了。

### 1.3 当前系统隐含的「业务假设」（移植时必须替换）

| 假设 | 位置 |
|---|---|
| 有「意图路由」概念，且能产出稳定的 `intent` 枚举 | 埋点侧 + 后端归一逻辑 + 前端 Badge |
| 编排是**图结构**（Graph），有 node/edge | `GraphTraceLifecycleListener`（绑 Spring AI Alibaba `GraphLifecycleListener`） |
| 有「会话」概念且会话事件由 Agent 侧主动推送 | 自研 `SessionEvent` Outbox 协议 |
| 业务事件名固定为 14 个 `mbank_*` | `BusinessEventController` 常量 |
| 有 RAG 检索环节 | `rag.*` 属性 + `RagHitRateProjection` |

---

## 2. 问题一：Dify 适配性评估

### 2.1 Dify 有什么（出站能力盘点）

| 能力 | 状态 | 说明 |
|---|---|---|
| **OTLP 导出** | ✅ **有** | `ENABLE_OTEL=true` + `OTLP_BASE_ENDPOINT` + `OTEL_EXPORTER_OTLP_PROTOCOL=http/protobuf`，支持 `OTEL_EXPORTER_OTLP_HEADERS`、采样率、批量参数。**可以直接打到我们的 collector** |
| **span 语义** | ⚠️ **混合** | 新版 `ObservabilityLayer`（`api/core/app/workflow/layers/observability.py`）已用 **OTel GenAI 语义约定**：`gen_ai.request.model` / `gen_ai.provider.name` / `gen_ai.usage.*` / `gen_ai.completion` / `gen_ai.tool.name` / `retrieval.query` / `retrieval.document`；同时写自有键 `node.id` / `node.type` / `node.execution_id`。**span 名 = 节点 title（用户自定义，不稳定）** |
| **HTTP Request 节点** | ✅ **有** | 出站动作节点，低码可配 ⇒ 可 POST 到我们的 `BusinessEventController` |
| **查询 API（拉取式）** | ✅ **有** | `GET /v1/conversations`、`GET /v1/messages`、`GET /v1/workflows/run/{id}`、`GET /v1/workflows/logs`（**run 级汇总，非节点级**）、`GET /v1/conversations/{id}/variables` |
| **用户反馈 API** | ✅ **有** | `GET/POST /v1/messages/{message_id}/feedbacks`（like/dislike + comment） |
| **Webhook 触发** | ⚠️ **方向相反** | Dify 的 Webhook **是入站**（接收外部事件触发工作流），**没有**通用「运行结束出站回调」 |
| **平台专有 tracing 适配层** | ⚠️ **存在但不可复用** | `ops_trace_manager.py` 内置 Langfuse / LangSmith / Opik / Weave / Arize / Phoenix / 阿里云 ARMS / 腾讯 APM / MLflow 等 **平台专有 API**，非 OTLP。要接我们得写一个新的 provider，且改 Dify 源码（运维不可接受） |
| **数据库直读** | ✅ 可行 | PostgreSQL：`workflow_runs` / `workflow_node_executions`（含节点级 input/output/process_data/tokens/耗时）/ `conversations` / `messages` / `message_feedbacks` |

> ⚠️ **版本差异必须先确认**：Dify 有两代 tracing 实现——旧版 Ops Trace（平台专有 API）与新版 OTel + `ObservabilityLayer`（`gen_ai.*` 语义）。两者 span 属性差别很大，方案落地前**必须先在目标环境确认 Dify 版本**并把一次真实 OTel 导出抓下来看。

### 2.2 逐层适配判定

| 层 | 判定 | 实测依据 |
|---|---|---|
| **采集**（OTel Collector） | 🟡 **半适配，且有主动破坏** | 协议层能通；但 `observability/otel-collector/config-demo.yaml` 的 `transform/redact` 明确 `delete_key(span.attributes, "gen_ai.completion")`、`gen_ai.output.messages`、`gen_ai.input.messages`、`gen_ai.system_instructions`、`rag.query`（注释写明「gen_ai.* 框架语义键仍全量剥离」）。**新版 Dify 的 LLM 解析器正是写这些键 ⇒ 输入输出内容会被主动删掉** |
| **存储**（H2 `spans` 表） | ✅ **适配** | `OtlpParserService` 用 `buildAttributesJson(span.getAttributes(), span.getEvents())` 全量属性入库 ⇒ Dify 的 `node.id`/`node.type` 会原样存下来。**数据在，是上层不认识** |
| **Trace 查询/展示** | ❌ **不适配** | `TraceQueryService` 硬依赖 `intent` / `agent.layer` / `agent.name` / `graph.node.id`（§1.2）。Dify 一个都不写 ⇒ 列表 intent 列「未识别」、Agent 链路图空、诊断驾驶舱降级到兜底分支 |
| **指标** | ❌ **不适配** | `resolveMetricId()` 三级回退全不命中（§1.2）⇒ `metric_fact` 无 `metric_id` ⇒ **96 条指标全部 NO_DATA** |
| **会话回放** | ❌ **不适配** | 依赖自研 `SessionEvent` 协议（入口②），Dify 不发 |
| **业务事件 / 漏斗** | ❌ **不适配** | 依赖入口③ + 14 个 `mbank_*` 事件名，Dify 不发 |
| **满意度** | ❌ **不适配** | 依赖自研 `AnswerFeedback` 事实。Dify 有等价能力（`/messages/{id}/feedbacks`）但**协议不同**、且需拉取 |
| **AI 洞察** | ❌ **不适配** | 依赖指标，指标全空 ⇒ 洞察引擎无输入 |
| **安全脱敏** | ⚠️ **反向风险（最危险）** | `redaction-policy-v1.yaml`（`default_attribute_action: DROP` + 白名单）**只在被测 App 侧生效**（`RedactingObservationHandler`，后端 grep 无任何引用）。Dify 直报 OTLP 时**没有这层保护**，collector 的 transform 只删指定键 ⇒ **明文敏感信息可能直接入库** |

### 2.3 三个致命点（必须先解决，否则接了也白接）

| # | 致命点 | 为什么致命 |
|---|---|---|
| **F1** | **`ai.metric.id` 无人写** | 这是指标系统的唯一主键。Dify 不写、collector 不注入 ⇒ 96 条指标全空，AI 洞察、告警、健康度全部失效。**这是 Dify 场景的第一优先级工程项** |
| **F2** | **collector 主动剥离 `gen_ai.*` 内容键** | 现有配置是为 Spring AI 定的治理策略，对 Dify 是**破坏性**的：Dify 的 LLM 输入输出正走这些键。必须为 Dify 单独开一条 pipeline，否则「能看到有节点执行，但看不到它干了什么」 |
| **F3** | **脱敏保护缺失** | 当前脱敏在**上报端**做，Dify 上报端我们控制不了 ⇒ 合规风险（银行场景不可接受）。脱敏必须**下沉到 collector**，用 `transform` 反转为「白名单放行」模式 |

### 2.4 结论

**不适配，但可适配。** Dify 场景能拿到的能力上限与高码场景**不一样**：

- **Trace 链路**：可做到基本对等（父子关系是 OTel 标准的，只要补属性映射）
- **指标**：部分对等（约 60–70%）。**天生拿不到**的：意图类（Dify 无原生意图路由概念）、转人工类（无原生概念）、前端体验类（Dify 前端不在我们控制内）
- **会话回放 / 业务事件**：需靠拉取式适配器补采，实时性弱于高码场景

---

## 3. 问题二、三：两套方案不一样在哪

一句话区分：

| | 高码（Spring AI） | 低码（Dify） |
|---|---|---|
| **形态** | 往目标系统**里装 SDK** | 在目标系统**外面架适配网关** |
| **谁掌握埋点** | 我们（改代码） | 我们控制不了 Dify 内部，只能「翻译它吐出来的东西」+「拉取它存下来的东西」 |
| **能否写 `ai.metric.id`** | ✅ 埋点里直接写（无损） | 🟡 只能在 collector 按规则注入（**有损、需维护映射表**） |
| **能否改数据模型** | ✅ 可以让目标系统适配我们 | ❌ 只能我们适配 Dify |
| **达到能力上限** | **完全对等** | Trace 对等；指标 60–70%；会话/业务事件需补采 |

---

## 4. 方案 A：Spring AI / Spring AI Alibaba 高码系统

### 4.1 目标形态：抽成独立 starter

**推荐做法**：把当前 `src/main/java/com/mobileagent/app/observability/`（60 文件 / 7,963 行）抽成一个**独立可复用 starter jar**（如 `agent-observability-spring-boot-starter`），目标系统通过依赖引入 + 少量钩子实现完成接入。

理由：当前埋点代码与业务代码的耦合面**只有 12 个文件 / 29 处调用**（实测），且这 29 处集中在 4 个语义位置，天然适合收敛成接口。

### 4.2 需要目标系统实现的 4 个钩子（接入面）

| 钩子 | 时机 | 目标系统需提供 | 对应现实现 |
|---|---|---|---|
| H1 **请求入口** | 收到用户消息 | sessionId、userId、原始输入 | `BankController`（7 处调用） |
| H2 **路由决策点** | 意图/领域判定完成 | intent、domain、routing 决策 | `DomainRouter` / `ContextRouter` / `SubGraphRouter` |
| H3 **LLM 调用包装** | 每次模型调用 | 包装 ChatModel，取 usage/TTFT | `ObsChatModel` + `ModelConfig` |
| H4 **图节点回调** | 每个节点执行前后 | 节点 id/type/输入输出 | `GraphTraceLifecycleListener` |

### 4.3 分两种情况（决定工作量）

| 子情况 | 复用度 | 需重写 |
|---|---|---|
| **A1. 目标也是 Spring AI Alibaba Graph** | 🟢 **最高** | `GraphTraceLifecycleListener` **可直接复用**（同接口）。只需换 `routing.intents` / `orchestration.agents` 配置与常量 |
| **A2. 目标用 Spring AI（原生）或自研编排** | 🟠 中 | 必须重写 `GraphTraceLifecycleListener`（A2 无 `GraphLifecycleListener` 接口）+ 可能重写 `ObsChatModel` 的模型包装方式 |

### 4.4 可直接复用的资产（按耦合度排序）

| 资产 | 文件数 | 复用判定 |
|---|---|---|
| `AgentSpanContext` / `AgentSpanScope` / `SpanNaming` | 3 | ✅ 直接复用（`AgentSpanScope` 需换流式 chunk 类型） |
| `security/`（脱敏 handler / 数据分级 / 日志过滤） | 4 | ✅ 直接复用 |
| `metrics/`（Micrometer 记录器 + 目录加载） | 6 | ✅ 直接复用 |
| `payload/`（加密存储） | 5 | ✅ 直接复用 |
| `session/`（会话事件 Outbox → HTTP） | 16 | ✅ 直接复用（换目标 URL/鉴权） |
| `config/` | 2 | ✅ 直接复用（改配置项） |
| `trace/GraphNodeIoProjection` | 1 | ✅ 直接复用 |
| `trace/GraphTraceLifecycleListener` | 1 | 🟡 A1 复用 / A2 重写 |
| `ObsChatModel` | 1 | 🟡 A1 复用 / A2 重写 |
| `rag/`（11 文件） | 11 | 🟠 按目标系统有无 RAG 决定 |

### 4.5 必须重建的部分

1. **指标体系真值**：`metric-catalog-v1.yaml` 是从 Excel 工作簿程序化生成的（`source_sha256` 锁定），96 条指标的 `definition`/`numerator`/`denominator` 全是手机银行口径 ⇒ **按新业务重做指标体系 + 重跑 `MetricCatalogGenerator`**
2. **指标查询实现**：`producer_ref` 指向的 15 个后端实现类，按新系统数据模型重写
3. **业务事件埋点**：14 个 `mbank_*` → 新系统前端事件名
4. **意图注册表**：`routing.intents` YAML（这个已经是配置驱动，改配置即可）
5. **前端图表默认标签**：`HeatmapChart.DEFAULT_LABELS` / `ScatterChart` 颜色映射

### 4.6 实施路线

```
Step 1  抽取 starter（不改目标系统）        → 产出 agent-observability-spring-boot-starter
Step 2  契约显式化（见 §6）                  → OpenAPI / JSON Schema
Step 3  目标系统接入 4 个钩子                → 验证 Trace 树 + 日志 + 基础指标
Step 4  重做指标体系（Excel 工作簿）          → 重跑生成器，产出新 metric-catalog
Step 5  重写指标查询实现（15 个实现类）        → 逐条对齐
Step 6  前端业务事件埋点 + 洞察规则重配
Step 7  E2E 验收
```

---

## 5. 方案 B：Dify 低码工作流

### 5.1 设计原则：不碰 Dify 源码

在银行环境改 Dify 源码（加一个 `ops_trace_manager` provider）不可运维、升级即失效。所以全部适配放在**我们这一侧**，用三个位置：

```
                    ┌──────────────────────────────────────────┐
   Dify (低码)      │  【位置 1】collector 适配 pipeline        │
   ────────────     │   属性归一化 + ai.metric.id 规则注入       │
   OTLP 4318 ──────▶│   Dify 版脱敏（白名单放行）                │
                    └──────────────┬───────────────────────────┘
                                   ▼
    HTTP Request 节点 ──────────▶ 【位置 2】后端新增适配器       ──▶ 观测后端
    （低码可配，推业务事件）          · DifyConversationAdapter           (H2/Prom)
    API 拉取 ────────────────────▶ · DifyFeedbackAdapter
    （定时补采）                     · DifyWorkflowLogAdapter
                                   · DifyDslTopologyLoader
                    ┌──────────────────────────────────────────┐
   Dify PostgreSQL ─│  【位置 3】可选：只读 JDBC 直连            │
   （只读，可选）    │   拿到最全的节点级执行详情                  │
                    └──────────────────────────────────────────┘
```

### 5.2 位置 1：collector 新增 Dify 专用 pipeline

**新增 `observability/otel-collector/config-dify.yaml`**（与现有 Spring AI 配置并存，按 `service.name` 或独立端口路由）。

关键改造三件事：

#### (a) 属性归一化 `transform/dify_map`

把 Dify 的 `gen_ai.*` / `node.*` 映射成后端认识的名字：

| Dify 写的 | 归一化为 | 用途 |
|---|---|---|
| `node.id` / `node.execution_id` | `graph.node.id` | 节点拓扑还原 |
| `node.type` | `ai.agent.node.type` | 节点类型识别 |
| span name（节点 title） | 补 `graph.id` = workflow id | 工作流标识 |
| `gen_ai.request.model` | `model.name` | 模型归因 |
| `gen_ai.usage.input_tokens` | `ai.token.input` | Token 成本 |
| `gen_ai.usage.output_tokens` | `ai.token.output` | Token 成本 |
| `gen_ai.completion` / `gen_ai.output.messages` | **`ai.io.response`** | 内容治理通道（见 (b)） |
| `gen_ai.input.messages` | **`ai.io.prompt`** | 内容治理通道 |
| `retrieval.query` / `retrieval.document` | `rag.query` / `rag.doc.count` | RAG 面板 |

> 🔑 **关键技巧**：现有 collector 的 `transform/redact` 明确**放行** `ai.io.prompt` / `ai.io.response`（这是本项目的治理通道键），同时**删除** `gen_ai.completion` 等框架键。所以 Dify 场景只要把内容**改写到治理通道键**，就能绕过剥离逻辑、被后端正常消费。这是「不改后端、不加字段」的最小改动路径。

#### (b) 脱敏反转为白名单放行

现状：脱敏在**上报端**（Dify 侧我们控制不了）。解决：在 collector 里用 `transform` 实现**白名单放行**：

```yaml
transform/dify_redact:
  trace_statements:
    # 先全量剥离敏感模式（与现有配置一致的兜底）
    - delete_matching_keys(span.attributes, "(?i).*(password|secret|api[_-]?key|authorization|id_card|bank_card|phone).*")
    # 内容键保留但做长度截断（后端有投影上限，超限会 400 永久失败）
    - truncate_all(span.attributes, 32000)
```

> ⚠️ 必须保留脱敏，**这是银行场景的硬合规项**，不能因为「Dify 侧没有 handler」就放行明文。

#### (c) `ai.metric.id` 规则注入（**F1 的解法，最关键**）

Dify 不写 `ai.metric.id`，只能在 collector 里**按 span/metric 特征规则化注入**：

| 触发条件 | 注入 `ai.metric.id` | 对应指标 |
|---|---|---|
| span 为 LLM 节点 + 有 usage | `RUN-011` / `RUN-012`（按 input/output） | Token 消耗 |
| span 为 LLM 节点 + 有 duration | `RUN-005` | 模型调用耗时 |
| span 为 workflow root + 有 duration | `RUN-002` / `RUN-003` | 端到端耗时 |
| span 为 retrieval 节点 | `RAG-*` | RAG 命中率 |
| span 为 tool 节点 | `TOOL-*` | 工具调用成功率 |

> 📌 这是**有损方案**：依赖 Dify 的属性名稳定 + 需要维护映射表 + Dify 升级可能失效。**这是 Dify 场景与高码场景最本质的差距**（高码在埋点里无损写 ID）。
> 📌 建议同时把映射表做成**配置化管理**（YAML 放 collector 外挂，便于运维调整），不要硬编码在 collector 配置里。

### 5.3 位置 2：观测后端新增 Dify 适配器

| 适配器 | 数据来源 | 转换目标 | 复活的能力 |
|---|---|---|---|
| `DifyConversationAdapter` | `GET /v1/conversations` + `GET /v1/messages` | 转 `SessionEvent` 投 `SessionEventIngestController` | 会话回放、轮次列表 |
| `DifyFeedbackAdapter` | `GET /v1/messages/{id}/feedbacks` | 转 `AnswerFeedback` 事实 | **满意度指标**（这是最容易拿回的一批） |
| `DifyWorkflowLogAdapter` | `GET /v1/workflows/logs` | 转 run 级汇总 | run 级状态/耗时/token（**注意：不是节点级**） |
| `DifyDslTopologyLoader` | 导入 Dify 工作流 DSL（YAML） | 构建工作流拓扑（节点 id/title/类型/连线） | **工作流节点视图**——因为 Dify 的 span 名 = 用户自定义节点 title，**不稳定**，必须靠 DSL 拿稳定拓扑 |
| `DifyEndUserMapper` | `user` 字段（Dify 的终端用户隔离键） | 映射到 `user.id.token` | 用户维度分析 |

实现方式：定时拉取（如 1–5 分钟）+ 增量游标，走现有的 `SessionEventIngestService` 摄入通道（**复用已有的幂等/隔离/quarantine 机制**，不要另起一套写库路径）。

### 5.4 位置 2'：低码侧挂 HTTP Request 节点（客户可自助）

这是**唯一不需要我们开发、客户在 Dify 画布上就能做**的业务事件方案：

| 位置 | 节点配置 | 事件 |
|---|---|---|
| 开始节点后 | HTTP Request → `POST /api/v1/business-events` | `dify_flow_started` |
| 结束节点前 | HTTP Request → 同上 | `dify_flow_completed` |
| 结果卡片/推荐节点后 | HTTP Request → 同上 | `dify_result_impression` / `dify_result_click` |
| 转人工分支 | HTTP Request → 同上 | `dify_handoff` |

配套：后端 `BusinessEventController` 的 14 个 `mbank_*` 常量要扩成**可配置事件字典**（不能硬编码），否则每接一个业务都要改代码。

> ⚠️ 限制：HTTP Request 节点是**同步调用**，会占用工作流执行时间。建议设超时 500ms + 失败不阻断（Dify 侧配置重试/忽略）。

### 5.5 位置 3：可选——只读直连 Dify PostgreSQL

| 项 | 说明 |
|---|---|
| 目标表 | `workflow_runs`、`workflow_node_executions`（**含节点级 input/output/process_data/tokens/耗时**）、`conversations`、`messages`、`message_feedbacks` |
| 优点 | 数据最全——Dify 内部**没有导出到 OTel 的字段**这里都有（如 process_data 里的中间结果、节点级 token 明细） |
| 缺点 | 🔴 耦合 Dify 表结构（版本升级可能变）；需跨库网络策略；银行 DBA 审批 |
| 建议 | **作为 Phase 2 备选**，先做位置 1+2；只有在「OTel 拿到的数据确实不够用」时才启用 |

### 5.6 Dify 场景的能力天花板（必须提前说清）

| 能力 | 能否达到 | 说明 |
|---|---|---|
| Trace 树 + 节点耗时 | ✅ 可对等 | OTLP 标准父子关系 |
| 日志 | ✅ 可对等 | OTLP logs |
| Token 成本 | ✅ 可对等 | `gen_ai.usage.*` → 归一化 |
| 模型时延 / TTFT | 🟡 部分 | Dify 的时延语义与「首 token」不完全等价，需按实际抓包校准 |
| **意图类指标** | ❌ **天生缺失** | Dify 无原生「意图路由」概念。除非客户在 DSL 里用**分类器节点**规范出意图变量——这需要客户配合改工作流 |
| **转人工率** | ❌ 天生缺失 | 无原生概念，需靠节点命名约定 + 客户配合 |
| 会话回放 | 🟡 拉取式 | 实时性弱于高码（分钟级延迟） |
| 业务事件 / 漏斗 | 🟡 需客户配合 | 靠 HTTP Request 节点，需客户改画布 |
| 满意度 | ✅ 可对等 | `/messages/{id}/feedbacks` 有等价数据 |
| **前端体验类指标** | ❌ 天生缺失 | Dify 前端不在我们控制内（首屏时延、卡片渲染失败率等拿不到） |
| AI 洞察 | 🟡 部分 | 有多少指标就有多少洞察 |

---

## 6. 两方案共用：契约显式化（前置必做）

**全仓无任何 OpenAPI / swagger / .proto / .idl 文件**，观测后端 **80 个 REST 端点**只有三种「事实」：Java DTO、`frontend/src/api/client.js`、E2E 断言。

无论走哪个方案，移植前都必须完成这一步——否则接入方只能读 Java 源码反推报文。

| 优先级 | 契约 | 产物 |
|---|---|---|
| 🔴 P0 | 会话事件 `SessionEventIngestController` | JSON Schema / OpenAPI |
| 🔴 P0 | 业务事件 `BusinessEventController`（含事件名列表 + 必填字段 + 校验规则） | 同上 |
| 🟠 P1 | 查询面（`MetricsQueryController` / `TraceQueryController` / `SessionController`） | OpenAPI（前端已消费，补文档即可） |
| 🟡 P2 | OTLP 入口 | 已是标准，只需写明**必需属性清单**（§1.2） |

### 6.1 建议新增：接入方「合规声明」文档

给每个接入的 Agent 系统一份**接入检查单**：

- [ ] 三个入口是否都打通？
- [ ] `ai.metric.id` 由谁写？（埋点直写 / collector 注入）
- [ ] 脱敏在哪一层生效？（必须有）
- [ ] 投影字段是否做了截断保护？（**超限 = 400 永久失败进 DEAD 不重试**）
- [ ] 分页参数是否注意 0 基？（`/api/v1/sessions` 的 `page` 是 0 基）
- [ ] 时间窗参数是否用 ISO-8601？
- [ ] `metadata` 改动后是否同步重启 otelcol？（`prometheusexporter` 在进程内存按名缓存定义）

---

## 7. 多系统并存问题（主人说的是「其它 AI 智能体系统」，复数）

当前观测后端是**单实例 + 单 H2 + 无租户概念**。多个 Agent 系统接入会立刻撞上：

| 问题 | 现状 | 需要的改造 |
|---|---|---|
| **服务标识** | collector 的 `resource/environment` **硬编码** `deployment.environment.name=demo` / `service.version=1.0.0` | 改为按来源透传真值，否则多系统数据串味 |
| **数据隔离** | 所有 trace/span/metric 混在一张表，无 tenant 维度 | 按 `service.name` / 租户加维度 + 前端加筛选器 |
| **指标目录冲突** | 一份 `metric-catalog-v1.yaml`（96 条手机银行口径） | 需支持**多份目录**（按系统/租户），或建立「公共指标 + 专用指标」两级模型 |
| **容量** | H2 单文件 + 保留策略按单系统测算 | 需容量重测（文档 `observability/docs/retention-capacity-template.md` 可复用） |
| **告警** | `scheduler-enabled` 设计上只允许单副本 | 多系统时需按来源分组评级与路由 |
| **前端视图** | 16 个页面无系统切换 | 加「应用/系统」切换器，或按系统拆视图 |

**建议**：如果目标确实是多个系统，先做一次**多租户改造**（按 `service.name` 打标 + 前端筛选 + 多目录支持），否则会出现「A 系统的指标口径套在 B 系统上」的静默错误。

---

## 8. 实施路线建议（两场景合并排期）

| 阶段 | 内容 | 适用场景 |
|---|---|---|
| **Phase 0** | 契约显式化（§6）+ 多租户设计确认（§7） | 两者共用 |
| **Phase 1-A** | 抽取 `agent-observability-spring-boot-starter` + 目标系统接 4 钩子 | 高码 |
| **Phase 1-B** | `config-dify.yaml`（属性归一化 + 脱敏 + `ai.metric.id` 注入）+ 抓一次真实 Dify OTel 数据校准映射表 | 低码 |
| **Phase 2** | 指标体系重建（Excel 工作簿 → 生成器）+ 指标查询实现重写 | 两者共用（口径不同） |
| **Phase 2-B** | Dify 四个适配器（Conversation / Feedback / WorkflowLog / DSL 拓扑） | 低码 |
| **Phase 2-A** | 前端业务事件埋点（14 事件名 → 新事件字典） | 高码 |
| **Phase 3** | 洞察规则重配 + 告警规则重建 + E2E 验收 | 两者共用 |
| **Phase 4**（可选） | Dify PostgreSQL 只读直连（位置 3） | 低码，按需 |

> **强烈建议的第一步**：在 Phase 0/1 之间插一个 **1 周技术验证（PoC）**——用一台测试 Dify（确认版本！）打开 `ENABLE_OTEL`，把 OTLP 打到我们的 collector，**抓一次真实导出的 span 属性全文**。这一步的价值：
> - 校准 `gen_ai.*` 的真实属性名（文档与实际版本常有差异）
> - 验证 `ai.metric.id` 注入规则是否可行
> - 用实测数据把本文档里「推算的工作量」变成「确证的工作量」
> 不做这一步就直接排期，是拿文档当事实。

---

## 9. 风险清单（补充场景专属项）

| # | 风险 | 场景 | 表现 | 规避 |
|---|---|---|---|---|
| 1 | **Dify 版本差异** | 低码 | 新旧两代 tracing 实现（平台专有 API vs OTel+GenAI 语义），span 属性不同 | PoC 先确认版本 + 抓真实数据 |
| 2 | **`ai.metric.id` 注入有损** | 低码 | Dify 升级改名 → 指标静默全空（不报错） | 映射表配置化 + 加**指标覆盖率监控**（检测「有 span 无指标」） |
| 3 | **内容键被剥离** | 低码 | `gen_ai.completion` 被 collector 删除 ⇒ 只能看到节点执行、看不到内容 | 用 Dify 专用 pipeline，走 `ai.io.prompt/response` 通道 |
| 4 | **脱敏缺失** | 低码 | 明文敏感信息入库（**合规事故**） | collector 层白名单放行 + 与安全部门确认方案 |
| 5 | **span 名不稳定** | 低码 | Dify span 名 = 用户自定义节点 title，改名即断 | 用 DSL 拿稳定拓扑，不要按 span 名硬编码 |
| 6 | **HTTP Request 节点阻塞** | 低码 | 同步调用占用工作流执行时间 | 超时 500ms + 失败不阻断 |
| 7 | **意图指标不可得** | 低码 | 客户期望的意图准确率拿不到 | **提前说清天花板**，需要客户在 DSL 用分类器节点配合 |
| 8 | **多系统数据串味** | 两者 | `resource/environment` 硬编码导致所有系统都被标成 demo | Phase 0 就改，不要等 |
| 9 | **投影字段截断** | 两者 | 超限 → **400 永久失败进 DEAD 不重试**、会话整体消失 | 保留 `substring(0, MAX - ELLIPSIS.length())` 语义 |
| 10 | **metadata 缓存** | 两者 | 改上报端定义后只重启 Agent → 看起来完全无效 | 必须**同时重启 otelcol** |

---

## 10. 待确认问题（需主人/客户拍板）

1. **目标 Dify 的版本号**？决定了 span 属性形态与适配路径（**最高优先级**）。
2. **主机房内 Dify 是否允许打开 `ENABLE_OTEL`**？需要配置 Dify 的 docker-compose（`x-shared-api-worker-env`）并放行到我们 collector 的网络策略。
3. **Dify 工作流的节点命名是否有规范**？如果有约定（如「LLM-意图识别」前缀），能大幅提升属性归一化准确率。
4. **是否接受「拉取式」会话数据**（分钟级延迟）？还是必须实时？
5. **多系统是共用一个观测后端还是各一套**？决定是否要做多租户改造（§7）。
6. **低码场景的合规口径**：Dify 侧无法做上报端脱敏，是否接受在 collector 层做白名单放行式脱敏？需安全部门确认。
7. **Dify 的天生能力缺口是否可接受**（意图类/转人工类/前端体验类指标拿不到）？如果不可接受，低码场景需要额外方案（如客户在 DSL 里补分类器节点）。
8. 是否需要**同时支持多个 Dify 工作流应用**（多 App）？影响 `graph.id` 与租户维度的设计。

---

## 11. 一句话总结

- **高码场景**：把埋点层抽成 starter 装进去，能达到**完全功能对等**；主要成本在「指标体系重做 + 15 个指标实现重写」。
- **低码场景**：**不能改 Dify 源码**，只能在 collector 做属性归一化与 `ai.metric.id` 注入、在后端做拉取式适配器；Trace 能对等，指标约 **60–70%**，且**意图类/转人工类/前端体验类指标天生拿不到**。
- **两者最大的差距**：高码能在埋点里**无损写** `ai.metric.id`；低码只能在 collector **规则注入**（有损、需维护映射表）。
- **两者共同的必做前置**：契约显式化（现在 80 个端点全是隐式契约）+ 多租户改造（如果系统是复数）。
- **下一步**：先做 1 周 PoC（抓一次真实 Dify OTLP 数据），再排期。
