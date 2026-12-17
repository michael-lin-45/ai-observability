为了不靠猜测、一次性把方向定准，我结合了**本仓库现行源码与设计基线**（指标目录 `2026-12-12.1`、多系统语义映射配置、现有 4 套框架适配器）以及**各外部平台官方公开文档与 GitHub 开源实现**进行了交叉核实。

下面逐一回答你的 4 个问题，并在最后列出需要我们下一轮拍板的 **4 个关键架构决策点**。

---

### 问题 1：只有采集（埋点）需要外部应用适配，平台收到数据后（预处理、入库、UI 呈现）全是我们自己的事，理解对吗？

**结论：大方向对 80%，但有 3 个关键架构边界必须补齐，否则对接外部平台时会踩坑。**

#### 1. 先区分“终端 UI 前端”与“被观测的 AI 应用系统”
你列举的 Spring AI、LangChain、Dify、百度 AppBuilder、字节 HiAgent、OpenCode、Codex、WorkBuddy，在架构上属于**“上游 AI 应用运行时 / Agent 后端 / CLI”**，而不只是手机银行那种浏览器/App 界面。
根据本仓架构基线 [83-系统技术架构与子功能数据流说明-1031.md](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/docs/specs/observability/design/83-系统技术架构与子功能数据流说明-1031.md#L80-L111)，平台共有 **4 条独立的数据摄取通道**，职责分工完全不同：

| 摄取通道 | 平台入口 | 谁负责采集上报 | 支撑的平台 UI 页面 |
| :--- | :--- | :--- | :--- |
| **① OTLP 遥测通道**（Traces / Metrics / Logs） | OTel Collector (`4317`/`4318`) → 平台 `/v1/*` (`9090`) | **Agent 服务端 / 框架 / CLI**（如 Spring AI、LangChain、Dify、Codex） | 链路追踪、指标监控（运行/性能/可靠性）、日志检索、AI 洞察 |
| **② 会话回放通道**（刻意绕过 Collector 防采样丢对话） | 事务 Outbox → HTTP 批量投递 `session_fact_events` | **Agent 服务端或网关适配器**（如 `adapters/langchain-py`） | 会话回放页 |
| **③ 业务与前端交互事件通道** | `/api/v1/business-events`（机机）与 `/api/v1/public/business-events`（前端+BFF验签）、赞踩接口 | **终端 Web/App 前端 UI + 业务 BFF**（如手机银行 H5） | 指标大屏中的 UV/PV、卡片转化漏斗、客户端耗时、赞踩满意度 |
| **④ 图拓扑定义通道**（可选） | `GraphTopologyPort` / `graph.definition` | **编排框架或 DSL 拉取器**（不接则自动降级为“已采集调用森林”） | Trace 详情中的“运行视图 · 定义拓扑” |

#### 2. 为什么说“收到数据后全是平台自己的事”成立 80%，另外 20% 在哪？
* **已实现平台自治的 80%**：本平台约 6.27 万行核心前后端代码已与具体框架解耦（见 [53-观测台技术画像与分平台接入清单-0921.md](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/docs/specs/observability/design/53-观测台技术画像与分平台接入清单-0921.md#L58-L75) 与 [55-观测台多系统并存与语义映射配置化-总体设计-0922.md](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/docs/specs/observability/design/55-观测台多系统并存与语义映射配置化-总体设计-0922.md#L66-L89)）。数据只要通过准入落入 H2 `metric_fact` / `spans` / `sessions`，后续的 **PII 脱敏、Prometheus 热层计算、H2 权威存储、AI 洞察规则评估、5 大 UI 页面展示** 确实完全是平台自己的事，一行代码不用改。
* **新系统接入时，平台侧仍需配合的 20%**：
  1. **系统身份注册与语义映射配置（不改 Java，但要配平台表/YAML）**：平台有严格的不变式 **“I-1 不猜系统、I-2 不静默丢弃”**。新应用发数据前，平台必须在 `obs_system` 登记它的 `system_key` 与 `service.name`，并绑定一份语义映射文件（如 [semantic-mapping/langchain-v1.yaml](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/observability/backend/src/main/resources/semantic-mapping/langchain-v1.yaml)）；否则数据会被隔离到 `UNKNOWN` 系统，未识别指标会进 `obs_metric_rejection` 拒收台账，UI 上不会出数。
  2. **业务事件入口目前残留“手机银行硬编码”（平台需做一次通用化改造）**：实测后端代码 [BusinessEventController.java](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/observability/backend/src/main/java/com/observability/controller/BusinessEventController.java#L36-L81) 与 [PublicBusinessEventValidator.java](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/observability/backend/src/main/java/com/observability/ingest/PublicBusinessEventValidator.java#L11-L21) 目前仍写死了 17 个 `mbank_*` 事件名（如 `mbank_page_view`）和 `home/account/wealth/transfer/chat` 5 个银行路由。外部非银行前端如果要报自定义业务事件或不同页面路由，平台侧需先把事件字典改为配置化（即 [53 §3 P4](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/docs/specs/observability/design/53-观测台技术画像与分平台接入清单-0921.md#L185)）。

---

### 问题 2：不同平台或框架都支持 OpenTelemetry，发送的 OTel 参数是一样的吗？

**结论：完全不一样！“都支持 OpenTelemetry”只代表底层传输协议（OTLP HTTP/gRPC）和外层信封结构（Trace/Span）一致；但里面发的“信号种类、属性键名、值格式、默认采样率、隐私开关”差异极大。**

根本原因在于：AI 可观测行业目前处于**两大标准流派并存 + 各厂商私有扩展**的阶段：
1. **CNCF 官方 `OpenTelemetry GenAI Semantic Conventions`（`gen_ai.*`）**：仍在快速演进（例如早期 `gen_ai.system` 已废弃并改为 `gen_ai.provider.name`），Spring AI、OpenLLMetry 主走此流派。
2. **Arize 主导的 `OpenInference` 规范**：对 RAG（`RETRIEVER`、`RERANKER`）和 Agent 节点定义更早成熟，属性用 `openinference.span.kind`、`input.value`、`output.value`、`llm.token_count.prompt` 等，Dify、百度 AppBuilder、Arize Phoenix 主走此流派。
3. **各框架/CLI 私有扩展**：`langsmith.*`、`dify.*`、`openjiuwen.*`、WorkBuddy 的 `user_prompt` / `tool_input` 等。

对你点名的 **8 个应用平台/工具** 的公开源码与文档实测核对如下：

| 平台 / 工具 | OTel 导出方式 | 发送哪些信号（致命差异！） | 属性命名与格式特征 | 对接必踩的坑（实测） |
| :--- | :--- | :--- | :--- | :--- |
| **Spring AI** | Micrometer → OTLP（或本仓 `ObsChatModel`） | **Traces + Metrics**（日志另配） | 较标准的 `gen_ai.client.operation.duration`、`gen_ai.client.token.usage` | 默认常为 `delta` 时间性；Reactor 响应式链路漏配 `AutomaticContextPropagation` 会串 `traceId` |
| **LangChain / LangGraph** | `langchain-core` 无 OTel，靠 `langsmith[otel]` 导出 | **只有 Traces！不发 OTLP Metrics 和 Logs** | 旧版 `gen_ai.*` + `langsmith.metadata.*` 混用；部分字段是 **Python `repr()` 字符串而非 JSON** | ① 无 Metrics 导致指标大屏为空（本仓为此写了 [adapters/langchain-py](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/adapters/langchain-py) 和 [PythonReprParser.java](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/observability/backend/src/main/java/com/observability/ingest/PythonReprParser.java)）；② `langsmith.trace.session_id` 是项目名而非会话 ID；③ `new_token` 被过滤，拿不到 TTFT |
| **Dify** | 环境变量 `ENABLE_OTEL=true` | **只有 Traces！不发 OTLP Metrics** | 对齐 OpenInference / Phoenix（正文在 `input.value`/`output.value`，会话在 `dify.conversation.id`） | **`OTEL_SAMPLING_RATE` 默认是 `0.1`（直接丢 90% 数据！）**，绝不能直接用它的 Span 计数当总请求量（本仓 [adapters/dify-db-exporter](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/adapters/dify-db-exporter) 因此改从 PG 业务库投影指标） |
| **百度 AppBuilder（千帆）** | Python SDK 内置 Trace（对接 Arize Phoenix） | **主要是 Traces** | OpenInference 风格 Span（含 Agent 规划、RAG 匹配分、ERNIE Token） | SDK 高码开发可改 OTLP Endpoint 指向我方 Collector；但千帆云端 SaaS 低码工作流若不开放自定义 OTLP 出口，只能走网关侧或 API 拉取 |
| **字节 HiAgent（火山引擎）** | `hiagent_observe` Python SDK（基于标准 OTel SDK） | **主要是 Traces** | 仅支持 `http/protobuf`（不支持 gRPC），带火山 AK/SK Header，示例属性如 `ai.model.name`、`ai.token.prompt` | `hiagent_observe` 定位是**把数据发给 HiAgent 平台看**；若是把 HiAgent 内建的智能体数据导**出**给我们，需确认其私有化版本是否开放 OTLP Egress 或审计日志流 |
| **OpenAI Codex** (`codex-rs`/CLI) | `~/.codex/config.toml` 原生 `[otel]` 配置块 | **Traces + Logs + Metrics 三路独立配置** | Metrics 采用 `delta` 时间性；Endpoint **不自动拼路径**，必须写全 `/v1/traces` | **隐私默认隔离**：Trace Span 里**完全不含用户 Prompt 和模型回复正文**！正文只在 OTLP Logs 信号中，且必须显式开 `log_user_prompt = true` |
| **腾讯 WorkBuddy / CodeBuddy** | 原生环境变量 `CODEBUDDY_CODE_ENABLE_TELEMETRY=1` | **Traces**（标准 OTLP HTTP/gRPC） | 默认 Span 只记 `user_prompt_length`；开启隐私开关后写 `user_prompt`、`tool_input` | 工具输出全文（`OTEL_LOG_TOOL_CONTENT=1`）和原始报文是写在 **Span Events** 里的；而本平台当前 `OtlpParserService` **默认丢弃 Span Events 的 attributes**（[55 §2 F16](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/docs/specs/observability/design/55-观测台多系统并存与语义映射配置化-总体设计-0922.md#L58)），需平台侧放开才能读到 |
| **OpenCode** | 社区插件为主（如 `@devtheops/opencode-plugin-otel`、`NeverMore93/opencode-otel`） | **Traces + Logs + Metrics**（视插件而定） | 映射会话、步骤、工具调用与 stderr 日志 | 核心仓原生 OTel（Issue #12142 / `experimental.openTelemetry`）仍在迭代中，不同插件的属性键名不完全统一 |

> **小结**：OTel 参数**绝对不一样**，所以我们不能指望“一个解析逻辑吃天下”，而必须把**“多方言兼容与信号补齐”**做在平台摄取侧，不能推给接入方去改代码。

---

### 问题 3：怎么设计才能让前端/外部应用对接投入更快、工作量更小？业界有什么好实践？

调研 **Langfuse (v3 OTel-native)、Arize Phoenix、Datadog LLM Observability、OpenLLMetry** 的成功经验，它们之所以能让开发者“5 分钟接完就跑起来”，核心秘诀只有一句话：**“把方言翻译和指标派生的脏活累活全留在可观测平台服务端，给接入方提供‘渐进式三级阶梯’。”**

如果一上来就拿手机银行 Demo 的标准（同时接 OTLP + Outbox 会话库表 + BFF 验签 + 17 个前端埋点）去要求外部团队，别人一定不愿意用。建议按以下 **5 个业界最佳实践** 设计我们的对外接入体系：

#### 1. 设计“三级渐进式接入阶梯”（让别人 10 分钟就能先用起来）
* **Tier 1 · 零代码直连档（10 分钟接入，适合 CLI 工具 / Dify / 已有 OTel 的应用）**
  * **接入方动作**：0 代码，只配 3 个环境变量（`OTEL_EXPORTER_OTLP_ENDPOINT`、Bearer Token、`OTEL_SERVICE_NAME`）。
  * **立即可得能力**：链路追踪（瀑布图 + 调用森林）、基础运行指标（调用量、模型耗时、输入/输出/总 Token、异常率）。
* **Tier 2 · 薄插件/单行 SDK 档（0.5~1 天接入，适合 LangChain / Spring AI / Python 自研 Agent）**
  * **接入方动作**：`pip install` 或 Maven 引入我方轻量 Adapter（如本仓已有的 [adapters/langchain-py](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/adapters/langchain-py)），在初始化处挂一行 Callback / Starter，透传 `session_id` 和 `user_id`。
  * **新增点亮能力**：完整的**会话回放**、100% 不受采样影响的精准指标、RAG/Skill/Tool 细分指标、LangGraph/工作流定义拓扑图。
* **Tier 3 · 业务增长与评测深接档（3~5 天接入，仅面向手机银行等重度 C 端产品）**
  * **接入方动作**：前端页面引入轻量 Web 埋点 SDK + BFF 透传用户身份，或对接外部离线评测集。
  * **新增点亮能力**：UV/PV/留存、推荐卡曝光点击率、24h 业务办理转化率、赞踩满意度、RAG 召回准确率与安全围栏指标。

#### 2. 平台侧补齐“Span 自动派生基础指标 + 会话”（解决 80% 框架不发 OTLP Metrics 的痛点）
* **业界做法（Langfuse / Datadog）**：Langfuse 根本不强求应用端发 OTLP Metrics 或建 Outbox 表——当它收到一条 OTLP Trace Span 时，服务端自动识别其中的模型名、耗时、`input_tokens`/`output_tokens`、Prompt/Completion 正文、`session.id`，**在服务端一次性拆解出 Trace + Token/耗时聚合指标 + Session 会话回放视图**！
* **我方落地建议**：保留现有高可靠系统（如手机银行）的“原生 Metrics + Outbox 会话”双权威通道不变；同时在平台摄取侧为**轻量接入系统**增加一个可配置开关 `derive_metrics_and_sessions_from_spans: true`（要求采样率=1.0）。只要开这个开关，LangChain、AppBuilder、WorkBuddy、Dify 只发一条 OTLP Trace 过来，我们的**大屏核心指标和会话回放页就能立刻全亮**，接入工作量直降 70%！

#### 3. 服务端“多方言自动嗅探（Polyglot Fallback Chain）”+ 预置映射模板
* 借鉴 Langfuse 的属性优先级回退链，在我们的 `semantic-mapping` 体系中预置开箱即用的标准 Profile（`otel-genai-v1`、`openinference-v1`、`cli-agent-v1`）：
  * **正文自动提取链**：依次嗅探 `ai.io.prompt` → `gen_ai.input.messages` → `gen_ai.prompt` → `input.value` (OpenInference/Dify) → `user_prompt` (WorkBuddy) → 关联的 OTLP Logs (Codex)。
  * **Span Events 解封**：升级 `OtlpParserService` 支持入库前脱敏并保留 Span Events 属性，直接兼容 WorkBuddy 工具输出和新版 OTel GenAI 事件规范。

#### 4. 黑盒/多应用兜底方案：“AI Gateway（大模型网关）集中采集”
* 对于根本改不了代码的外部低码平台（如第三方 SaaS 智能体）或公司内几十个散装研发 CLI（Codex / OpenCode / WorkBuddy），业界通行做法（LiteLLM / Higress AI 网关）是在**企业统一大模型网关**上开启 OTel 埋点。所有走网关调大模型的请求，业务侧 **0 改造**，平台直接拿到全公司按应用/Key 维度的调用量、TTFT、总耗时、Token 消耗与模型报错率。

#### 5. 提供“自助接入向导 UI + 实时报文体检台”
* 在观测台管理页提供：**新建系统 → 选框架图标 → 自动生成带 Token 的环境变量/代码片段 → 实时监听首条报文**。利用平台已有的 [MetricRejectionController.java](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/observability/backend/src/main/java/com/observability/controller/MetricRejectionController.java) 拒收台账，直接在页面上告诉接入方“已收到 12 条 Span，其中缺 `session.id` 属性导致会话回放未开启”，省去双方拉群查日志的沟通成本。

---

### 问题 4：现有 99 个指标，哪些一接上天然支持？哪些要额外配置和开发？需要提供什么 SDK 文档或集成手册？

我直接对本仓唯一真值 [metric-catalog-v1.yaml](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/src/main/resources/observability/metric-catalog-v1.yaml)（版本 `2026-12-12.1`，共 **99 个指标**：`USG` 13、`RUN` 18、`AGT` 8、`REL` 10、`QLT` 21、`BUS` 13、`GOV` 16）做了逐条统计，按**外部应用对接难度**精确划分为 **4 档（16 + 22 + 26 + 35 = 99 个，不重不漏）**：

#### 一、99 个指标的四档对接全景表

| 对接档位 | 数量 | 指标清单（精确到目录 ID） | 前端/应用侧需要做什么 |
| :--- | :---: | :--- | :--- |
| **第 1 档：天然支持 / 映射即亮**<br>（标准 OTel 模型与请求边界 + 平台自动派生） | **16 个** | • **模型与 Token (7)**：`RUN-005`(LLM耗时)、`RUN-011`(输入Token)、`RUN-012`(输出Token)、`RUN-014`(总Token，派生)、`RUN-024`(单轮均Token，派生)、`RUN-004`(TTFT*)、`REL-018`(模型错误率)<br>• **请求与可靠性 (5)**：`REL-016`(总请求量)、`REL-001`(峰值TPS，派生)、`REL-005`(异常报错率)、`REL-015`(外部依赖/工具耗时)、`RUN-006`(向量检索耗时*)<br>• **Agent 与工具基础 (4)**：`RUN-002`(单轮服务端耗时)、`AGT-001`(Agent执行数)、`AGT-002`(Agent成功率)、`AGT-020`(工具终态执行数*) | **工作量极小**：<br>1. 若框架发 OTLP Metrics（如 Spring AI）：配好 Endpoint + 平台选对应 `semantic-mapping` 即可。<br>2. 若框架只发 OTLP Trace（如 LangChain/Dify）：挂我方现成轻量 Adapter（或平台补齐上述“Span 自动派生指标”能力）即可。<br>*注：`RUN-004`(TTFT) 在 LangChain/Dify 原生缺失；`AGT-020`/`AGT-002` 在本平台严苛口径下有可信终态校验门。* |
| **第 2 档：需 Agent 服务端/插件扩展埋点**<br>（框架内部生命周期、RAG 细分、交互终态分类） | **22 个** | • **RAG 与流式细分 (5)**：`RUN-003`(首可见内容耗时)、`RUN-007`(Rerank耗时)、`RUN-008`(知识库总耗时)、`QLT-011`(RAG无结果占比)、`BUS-019`(业务无有效检索占比)<br>• **Skill 生命周期 (4)**：`AGT-016`(Skill次数)、`AGT-017`(Skill耗时)、`AGT-018`(Skill成功率)、`AGT-019`(Skill加载失败率)<br>• **路由与轮次终态分类 (9)**：`RUN-017`(运行并发数)、`RUN-016`(上下文超限失败率)、`REL-003`(接口业务成功率)、`REL-006`(请求服务可用率)、`QLT-024`(低置信度意图占比)、`QLT-027`(兜底拒答触发率)、`BUS-001`(主动转人工数)、`BUS-002`/`BUS-003`(转兜底/闲聊数与率)<br>• **目录待补源 `WAITING_SOURCE` (4)**：`RUN-015`(上下文截断率)、`RUN-021`(多模态均Token)、`RUN-026`(多模态耗时)、`GOV-006`(脱敏成功率) | **需在 Agent 后端代码或框架拦截器中埋点**（终端 UI 不用改）：<br>• 没有 Skill 概念的平台（如 Dify / 普通 RAG）天然不适用 `AGT-016~019`，平台会按配置标为 `WAITING_SOURCE` / `NOT_IMPLEMENTED`，**绝不报错或误显为 0**。<br>• 其余指标需在 Agent 路由层上报业务结果枚举（如 `completed` / `fallback` / `chitchat`、意图置信度、检索命中条数）。 |
| **第 3 档：需终端前端 UI + 业务 BFF 埋点**<br>（C 端用户活跃、客户端体验、赞踩、卡片转化漏斗） | **26 个** | • **用户访问与活跃 (12)**：`USG-001`(UV)、`USG-002`(PV)、`USG-003`(提问数)、`USG-006`(访问→提问激活率)、`USG-008`(首访新客)、`USG-011`(渠道UV)、`USG-014`(会话完成率)、`USG-015`(会话中断率)、`USG-016`(人均访问)、`USG-017`(人均提问)；以及待补源的 `USG-009`(7日留存)、`USG-010`(30日留存)<br>• **客户端真实耗时 (2)**：`RUN-001`(客户端端到端耗时)、`RUN-025`(文本交互耗时)<br>• **用户赞踩与会话评分 (6)**：`QLT-021`(点赞数)、`QLT-022`(点踩数)、`QLT-023`(评价覆盖率)、`QLT-031`(点赞占比)、`BUS-015`(服务满意度CSAT)、`BUS-021`(终态会话评分覆盖率)<br>• **提示问、结果卡片与办理漏斗 (6)**：`BUS-007`/`BUS-008`(提示问点击数/率)、`BUS-017`(结果卡点击率)、`BUS-009`(办理启动用户数)、`BUS-018`(引导办理次数)、`BUS-012`(24h跳转转化率) | **必须有终端 Web/App 前端及业务 BFF 配合开发**（纯后端 API 或 Codex/WorkBuddy 等 CLI 工具无此类 UI 漏斗，直接裁剪掉即可）：<br>• 前端需要在页面加载、点击提示问、卡片曝光/点击、点停止、点👍/👎、发起业务办理时调用业务事件 API（详见 [85-双栈可信事件与办理漏斗事实方案-1130.md](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/docs/specs/observability/design/85-双栈可信事件与办理漏斗事实方案-1130.md)）。 |
| **第 4 档：需外部周边系统接入**<br>（目录现态全部为 `WAITING_EXTERNAL`，连手机银行 Demo 也未接入） | **35 个** | • **外部评测集 / LLM-as-a-Judge (14)**：`QLT-003/004/007/008/010/013/014/016/018/019/020/025/026/028`（意图准确率、Recall@K、nDCG@K、忠实度、幻觉率、过度拒答率等）<br>• **AI 安全围栏与红蓝评估标注 (15)**：`GOV-001~005`、`GOV-007~016`（越狱拦截率、PII 泄漏率、围栏延迟、误拦/漏放率等）<br>• **ITSM 故障 / 核心交易办结 / 母场景大盘 (6)**：`REL-007`(时间可用率)、`REL-010/011`(故障次数与恢复时长)、`BUS-020`(下游核心真实办结率)、`USG-007`(母App大盘渗透率)、`AGT-004`(任务完成率) | **不归前端应用管**！<br>这 35 项依赖企业级评测平台、AI 安全网关（Guardrails）、运维故障工单系统和母 App 数仓。未对接这些外部系统时，平台统一展示为“等待外部数据源（`WAITING_EXTERNAL`）”。 |

#### 二、我们需要提供 SDK 文档或集成手册吗？怎么提供最好？
**非常需要！但千万不要直接丢给业务方一份“99 个指标逐个怎么开发”的厚字典（对方看到 99 个指标会直接放弃）。**

结合本仓现有的单一真值架构，建议提供 **“1 套轻量 SDK + 3 份分层文档”**：
1. **《10 分钟快速接入指南（按平台分册）》**（最重要，获客入口）：
   * 拆成 *Spring AI 篇*、*LangChain/LangGraph 篇*、*Dify 篇*、*研发 CLI（WorkBuddy/Codex/OpenCode）篇*、*通用 OTLP 篇*。
   * 每篇只放 **1 段环境变量/配置 + 1 个验证命令**，明确告诉对方：“做完这一步，你就能获得 Trace 追踪 + 第 1 档核心指标（无需关心其余 80 多个业务/评测指标，未接指标平台会自动优雅置灰为 `WAITING_*`）”。
2. **《Web/App 前端交互与转化漏斗 SDK 集成手册》**（面向有 UI 界面的业务团队，解决第 3 档 26 个指标）：
   * 强烈建议我们封装一个极简的 **`@obs/browser-sdk`（JS/TS SDK）** + **通用 BFF 转发规范**（同时把后端的 `mbank_*` 事件名升级为通用别名，如 `agent_page_view`、`agent_answer_feedback`、`agent_card_click`）。
   * 前端开发者**不需要懂 26 个指标怎么算**，手册里只需要教他调 **6~8 个动作函数**（如 `trackPageView`、`trackQuestionSubmit`、`trackAnswerFeedback`、`trackSuggestion`、`trackCard`、`trackBusinessFlow`），至于这 8 个事件怎么算成 26 个指标，全由我们平台后端自己完成！
3. **《99 项指标数据契约与信号字典（自动生成参考手册）》**（面向架构师与深度定制团队，解决第 2 档和自定义上报）：
   * 直接从本仓 [metric-catalog-v1.yaml](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/src/main/resources/observability/metric-catalog-v1.yaml) 自动导出：列出每个指标 ID 对应的 OTLP 标准指标名（或显式属性 `ai.metric.id: "AGT-016"`）、Instrument 类型（Counter/Histogram）、单位（毫秒 vs 秒）、必填标签 `allowed_tags`（参考本仓 [61-外部指标补齐通道规范-0922.md](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/docs/specs/observability/design/61-外部指标补齐通道规范-0922.md)）。

---

### 下一步讨论建议：目前需要你拍板 / 明确优先级的 4 个问题

为了把最终对接方案一次性定准，我们可以围绕下面 4 个具体决策点继续深入讨论：

1. **首批要对接的目标外部平台优先级是什么？**
   * 你提到的名单里包含了两类完全不同的形态：**① 业务智能体开发框架/低码平台**（Spring AI、LangChain、Dify、百度 AppBuilder、字节 HiAgent）和 **② 研发编码 Agent CLI**（Codex、OpenCode、WorkBuddy）。
   * 研发 CLI（第 ② 类）几乎没有 C 端转化漏斗（`BUS-*`/`USG-*`），但非常看重 **工具调用细节、文件读写审计、Token 成本和开发会话回放**；确认首批主攻哪几个，决定了我们先写哪几个预置映射模板。
2. **是否同意在平台侧增加“轻量模式：从 OTLP Trace Span 自动派生基础指标与会话回放”？**
   * 这是决定外部应用能否“只配一个 OTLP 地址、零代码改动能点亮大屏 + 会话回放”的分水岭（与手机银行现有的高可靠 Outbox 严格模式按 `system_key` 隔离并存，互不影响）。
3. **非银行场景的业务事件通用化（去 `mbank_*` 硬编码）是否纳入近期计划？**
   * 如果外部应用也有自己的前端界面（比如客服助手、知识库问答 Web 端）想看 PV/UV 和赞踩，我们需要把 `BusinessEventController` 里的 `mbank_*` 和 5 个固定页面路由解耦成通用事件契约。
4. **对于百度 AppBuilder 和字节 HiAgent，你们实际面对的是“本地 Python SDK 高码开发模式”，还是“云端/私有化低码画布模式”？**
   * 这两种模式的对接方案截然不同（前者直接换 OTLP Exporter 即可；后者若平台不开放 OTLP Egress，需要确认对方版本是否有后台数据库只读权限或 API 拉取接口，类似我们接 Dify 的方式）。

你想先从哪一点展开细聊，或者希望我先针对某几个具体平台出详细的对接架构图与清单？