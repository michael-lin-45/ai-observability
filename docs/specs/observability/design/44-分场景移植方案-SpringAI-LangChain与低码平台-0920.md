# 观测台分场景移植方案：Spring AI 同源、LangChain 系与低码 Dify / AgentArts

日期：初稿 2026-09-20；第 2 版 2026-09-21（新增 LangChain 系，判定框架由单轴改为双轴，两处判断修正见 §12 PORT-018/019）  
状态：**已被 `45-观测台跨行移植整合方案-v1-0921.md` 取代**，保留作过程记录。其双轴判定框架、LangChain4j 线与既有跨框架资产（本文 §4 的 E-1~E-8）均已被 45 吸收；其对低码"天生缺失意图类指标"的结论在 45 §8.3 就 LangChain 场景作了修正  
适用范围：目标银行 Agent 系统的移植形态判定与分场景方案——Spring AI / Spring AI Alibaba 高码、LangChain4j 与 LangChain / LangGraph Python、Dify / 华为 AgentArts / openJiuwen 低码工作流  
上游文档：`43-观测台跨行移植总体方案-0920.md`（中台侧通用要求见其 §5-§12）  
关联设计：`01-开发架构与模块边界.md`、`02-接口与事件契约.md`、`05-指标目录与采集契约.md`、`06-Prometheus热层与MetricFact查询契约.md`

## 1. 结论先行

1. **移植方案的划分依据不是"高码 / 低码"，而是两条轴**：目标进程归谁控制、目标运行时是不是 JVM。第 2 版据此修正，LangChain 正好落在这个修正暴露出来的第三个象限上。
2. **LangChain 是三类外部框架中与本系统语义距离最近的**，近到可以少做一层翻译。取证结果：本仓的 span 类型枚举注释里**写明了对齐 OpenInference 与 OTel GenAI 语义约定**（`TraceQueryService.java:2035-2037`），标准 `span.kind` 属性已有别名通路（`:1235`），`gen_ai.*` 指标名到目录 ID 的映射表已存在（`OtlpParserService.java:838-863`），且 LangChain4j 实际发出的正是该表已识别的 `gen_ai.client.token.usage` + `gen_ai.token.type`（`BackendMetricCatalog.java:39-43` 还做了 provider/model 标签归一）。
3. **但"最近"不等于"零成本"**，四个硬缺口仍在：prompt/completion 内容会被 Collector 按 `gen_ai.*` 语义键剥离（`config-demo.yaml:21-30`）导致链路详情 IO 面板为空；TTFT 本仓读的是自研键 `llm.first_token_time`，标准语义无对应；会话/轮次/业务事件/用户反馈任何框架都不会替你产生；LangChain4j 自带 `gen_ai.client.*` 与本仓目录对同一指标形成**双 owner**——这正是本仓 0914 治理过的"同名不同型挤掉直方图"事故的重演条件（`ObservabilityMetrics.java:252-258`、`:587-591`）。
4. **归位建议**：LangChain4j 并入方案一（高码 JVM 线），成本低于 Spring AI 场景，因为它有原生 listener SPI，不需要装饰器；LangChain / LangGraph Python 单列方案二（进程自有 + 语言异构），其 Java 埋点不可复用但可注入自己的 SDK，保真度显著高于低码线；Dify / AgentArts 仍为方案三。
5. 三案共用中台、指标目录、查询端口、安全分级、RBAC、部署物；差异只在"数据如何进入"与"该数据有多可信"两件事上，可信度沿用本仓现成字段（`data_source` / `native_support` / `MetricDataStatus`），不新造概念。

## 2. 判定框架：两条轴

```text
                      ┌────────────────────────┬────────────────────────┐
                      │  JVM 运行时             │  非 JVM 运行时          │
  ┌───────────────────┼────────────────────────┼────────────────────────┐
  │ 进程归你（可注入   │ 方案一                  │ 方案二                  │
  │ SDK、可改依赖）    │ Spring AI / Alibaba     │ LangChain / LangGraph   │
  │                   │ LangChain4j ★           │ Python、openJiuwen(若开源可注入) │
  ├───────────────────┼────────────────────────┼────────────────────────┤
  │ 进程归平台        │ （少见）                 │ 方案三                  │
  │（托管/不可改）      │                        │ Dify、AgentArts        │
  └───────────────────┴────────────────────────┴────────────────────────┘

横轴决定：本仓 7,963 行 Java 埋点能否复用、进程内脱敏能否执行
纵轴决定：能拿到什么数据、是否需要平台适配器、能否自建会话 Outbox
```

三案的结构性差异：

| | 方案一（JVM + 自有进程） | 方案二（非 JVM + 自有进程） | 方案三（平台托管） |
|---|---|---|---|
| 交付物 | Starter（Java） | Python 埋点包 + Collector 翻译 | Platform Adapter + 网关黑盒 |
| 数据可得性 | 由你决定，最全 | 由你决定，但需自己埋 | 由平台决定，方差大 |
| 埋点代码复用 | 高（同一 JVM 生态） | 仅复用契约与中台，代码不复用 | 仅复用契约与中台 |
| 脱敏执行点 | 进程内 + Collector | 进程内（Python 侧另写）+ Collector | 仅 Collector 单点 |
| 能力上限 | 无 | 无，但要自己写 | **平台封顶** |

## 3. 平台遥测出口取证

证据等级：【官方】一手配置项或产品文档；【代码】本仓实测；【二手】新闻线索；【未取到】必须现场核实。

| 平台 / 框架 | 出口机制 | 格式 | 可得内容 | 证据 |
|---|---|---|---|---|
| Spring AI / Alibaba Graph | Micrometer + OTel API、`ChatModel` 装饰、`GraphLifecycleListener` | OTLP/HTTP JSON 经 Collector | prompt/completion（受治理）、token、TTFT、节点 span、路由决策、会话 | 【代码】`43` §2.3 |
| **LangChain4j** | **原生 listener SPI**：`ChatModelListener`、`ModerationModelListener`、`EmbeddingModelListener`、`EmbeddingStoreListener`、`ContentRetrieverListener`、`AiServiceStartedListener`/`RequestIssuedListener`/`ResponseReceivedListener`/`ErrorListener`/`CompletedListener`、`ToolExecutedEventListener`/`ToolCompensatedEventListener`、`Input/OutputGuardrailExecutedListener`、`AiServiceListenerRegistrar`；制品 `langchain4j-micrometer-metrics`、`langchain4j-observation`，社区 starter `com.dineshkumarkummara.otel:langchain4j-otel` | Micrometer / OTLP | 已发 `gen_ai.client.token.usage`（输入/输出直方）、`gen_ai.request.model`、`gen_ai_client_operation_duration_seconds`；请求载荷、回复、工具执行、时延、错误；官方列 Arize Phoenix / Arize AX / otel-genai-bridges | 【官方】 |
| **LangChain / LangGraph（Python）** | `openinference-instrumentation-langchain` 自动埋点，README 称"fully OpenTelemetry compatible"，示例直接用 `OTLPSpanExporter` | 标准 OTLP | 链式/图执行的 span 树；具体属性键 README 未列举 | 【官方】OpenInference README；键名待核 |
| OTel GenAI 语义约定（公共参照） | — | — | `gen_ai.request.model`、`gen_ai.usage.input_tokens`、`gen_ai.usage.output_tokens`、`gen_ai.input.messages`、`gen_ai.output.messages`、`gen_ai.system_instructions`、`gen_ai.response.finish_reasons` | 【官方】 |
| Dify | 原生 OTel：`ENABLE_OTEL=false`、`OTLP_TRACE_ENDPOINT`、`OTLP_METRIC_ENDPOINT`、`OTLP_BASE_ENDPOINT`（默认 `http://localhost:4318`）、`OTLP_API_KEY`、`OTEL_EXPORTER_OTLP_PROTOCOL`、`OTEL_EXPORTER_TYPE=otlp`、**`OTEL_SAMPLING_RATE=0.1`（默认）**、批量与超时参数 | 标准 OTLP | 应用 trace、LLM span、工作流节点、token 与模型指标 | 【官方】`langgenius/dify` `api/.env.example` |
| 华为 AgentArts | 提交版本时勾选 `日志记录`/`调用链`/`指标`，平台自动推 **LTS / AOM / APM**，控制台"观测与优化"查看 | **无 OTLP 出口**，文档未给开放协议或拉取 API | `Tokens消耗`、`模型调用次数`、`模型调用平均耗时`；`调用链分析`（路由 + 耗时）、`会话分析`、详情日志 | 【官方】 |
| openJiuwen（开源九问） | 未取到 | 未取到 | 未取到 | 【二手】仅发布会新闻；因开源，最可能按方案二处理 |

## 4. 本系统已有的跨框架兼容资产（第 2 版新增取证）

这一节决定方案二的成本下限，也是第 1 版判断不完整之处。

| # | 已存在的资产 | 位置 | 对外部框架的意义 |
|---|---|---|---|
| E-1 | span 类型枚举注释明写"对齐业界（OpenInference/OpenTelemetry GenAI 语义约定）：LLM↔GEN_AI、CHAIN/AGENT↔AGENT、RETRIEVER↔RAG、TOOL/MCP" | `TraceQueryService.java:2035-2037` | 类型体系本就按外部约定设计，不是本仓私有发明 |
| E-2 | 标准 `span.kind` → `ai.span.kind` 别名拷贝 | `TraceQueryService.java:1235` | OpenInference 类数据源的类型可直接落位 |
| E-3 | 只要 span 带 `gen_ai.request.model` / `gen_ai.response.model` 即判为 `GEN_AI` | `TraceQueryService.java:2061-2065` | 外部 LLM span **无需改造即被识别** |
| E-4 | OTLP 边界的指标名 → 目录 ID 映射表，含 `gen_ai.client.operation.duration`→RUN-005、`gen_ai.client.operation.time_to_first_chunk`→RUN-004、`gen_ai.client.token.usage`+`gen_ai.token.type`→RUN-011/012；`isFirstTokenLatency` 还做 `first_token`/`ttft`/`time_to_first_chunk` 模糊匹配 | `OtlpParserService.java:838-892` | **标准 GenAI 指标进门即归入受治理目录**；LangChain4j 的 token 直方图命中现成规则 |
| E-5 | `normalizeLegacyMetricName` 注释明示"兼容别名只留在 OTLP 边界，业务侧必须发受治理规范名" | `OtlpParserService.java:866-878` | OTLP 边界被显式定义为语义归一化点——外部框架是该设计预期内的一等公民 |
| E-6 | 标签归一表 `gen_ai.provider.name`/`gen_ai.system`→`provider`，`gen_ai.request.model`/`gen_ai.response.model`→`model` | `BackendMetricCatalog.java:39-43` | 模型/供应商维度自动对齐 |
| E-7 | 显式声明出口：指标侧 `ai.metric.id` 属性优先于名推断（`OtlpParserService.java:839`，产生端 `MicrometerMetricRecorder.java:194`）；span 侧 `ai.span.kind` 优先于前缀推导 | 同左 | **任何语言只要能在 attribute 上写这两个键，就绕开全部命名猜测**——跨框架集成的最短路径 |
| E-8 | Collector 脱敏列表已含当前 semconv 内容键 `gen_ai.input.messages`/`gen_ai.output.messages`/`gen_ai.system_instructions`/`gen_ai.prompt`/`gen_ai.completion`；`DataClassificationPolicy.java:62-67` 把 `gen_ai.usage.*`、`gen_ai.request.model` 等列为可保留 | `config-demo.yaml:21-27` | 对外部框架的敏感内容已有识别能力；分级判断也已按 semconv 建过 |

### 4.1 仍然存在的缺口

| # | 缺口 | 后果 | 处理归属 |
|---|---|---|---|
| G-1 | 链路详情读的是 `ai.io.prompt`/`ai.io.response`/`graph.node.input`/`graph.node.output`（`TraceQueryService.java:1119-1121`），而外部框架发的是 `gen_ai.*` 内容键，且被 E-8 剥离 | 外部框架的 trace 能看结构、看不到内容 | Collector 里**先映射后剥离**的顺序改造，或按目标行合规决议保持剥离（`43` §11.2 同一议题） |
| G-2 | TTFT 取自 span 属性 `llm.first_token_time`（`TraceQueryService.java:350`、`:785`、`:845`），GenAI semconv 无对应标准键 | 外部框架首字延迟缺失 | 在 `resolveMetricId` 的 metric 侧已容错，但 span 属性侧需新增映射或要求目标侧写 `ai.*` 键 |
| G-3 | 图定义视图依赖 `graph.definition`/`graph.run.id`/`graph.node.id`/`graph.outcome`（`TraceQueryService.java:480-483`、`:573-574`、`:1123-1128`），由 `GraphDefinitionRegistry` 注册 | LangGraph/OpenInference 数据进不了"图运行视图"，只能落到普通 waterfall | 方案二需补一份 graph 定义导出，或接受视图降级 |
| G-4 | 会话/轮次、业务事件、用户反馈 | 与框架无关，任何框架都不产出 | 三案都要自建：JVM 用现成 Outbox，Python 需等价实现，方案三靠回拉或网关 |
| G-5 | Micrometer 命名约定会把 `gen_ai.client.operation.duration` 渲染为 `gen_ai_client_operation_duration_seconds`（LangChain4j 官方文档即此名） | `resolveMetricId` 只匹配点号名 → 该指标不入库 | E-7 的 `ai.metric.id` 显式声明，或在映射表加下划线+单位后缀别名 |
| G-6 | 双 owner 冲突：本仓目录（RUN-005）以 Histogram + catalog 桶拥有 `gen_ai.client.operation.duration`，而外部框架的自动埋点也会发同名 instrument | 本仓已发生过的真实故障：同名不同型时 prometheus exporter **只保留先到的 SUMMARY 并丢弃 HISTOGRAM**，直方图桶全丢（`ObservabilityMetrics.java:252-258`） | 见 §6.3 |

## 5. 方案一：高码 JVM 同源（Spring AI / Alibaba / LangChain4j）

### 5.1 交付形态

抽出独立制品 **`agent-observability-spring-boot-starter`**，目标应用加依赖 + 配置。落实 `43` §3.2"装饰与监听优先于散点埋点"。

### 5.2 复用与重建

| 处置 | 内容 |
|---|---|
| 直接搬 | `MetricsRegistry`、`metrics/` 包、`session/` Outbox（967 行）、`security/` + `payload/`（620 行）、`AgentSpanContext`/`AgentSpanScope`/`SpanNaming`、`OtelContextConfig`（**必须搬**，见 `43` §8.3） |
| 搬但参数化 | `ObservabilityProperties`（去 `mobile-ai-bank`/`bank-ai-agent`/`workbuddy` 字面量）、`DataClassificationPolicy` 策略外置、`agent.layer` 取值改配置 |
| 按目标接口适配 | LLM 埋点：Spring AI 走 `ObsChatModel` 装饰器（近乎原样）；**LangChain4j 走 `ChatModelListener` + `AiService*Listener`，不需要装饰器，比 Spring AI 更省**；`rag/` 视目标有无 RAG（LangChain4j 另有 `ContentRetrieverListener`/`EmbeddingStoreListener` 可挂） |
| 保留模式、替换实现 | `GraphTraceLifecycleListener`（487）按目标编排框架生命周期改写，保持"一处挂载覆盖全部图" |
| 不搬 | `HandoffKeyword`、`BankController` 24 处散点、`RagSampleCorpus`、`InvocationRecordService`（D-1 全 seed）、`skill_stats` 死代码（D-2） |

### 5.3 目标侧接入面

1. 入口 filter/interceptor：traceId、会话身份、端到端首字耗时（区分流式）。
2. 模型：Spring AI 自动装饰 `ChatModel` bean / LangChain4j 注册 `ChatModelListener`——均为一次装配。
3. 编排：图配置基类挂一次生命周期监听（等价 `AbstractGraphConfig.java:762`）。
4. 工具：`ToolExecutedEventListener`（LangChain4j）或 `McpToolCallback` 包装。
5. **统一显式声明**：所有 catalog 指标一律带 `ai.metric.id`，所有需要精确归类的 span 带 `ai.span.kind`（E-7）。这一条把 G-5 与命名猜测类问题一次性消掉。
6. 会话：关键节点调 `SessionEventPublisher`（接口 5 行）。

目标应用新增代码预期 **200-800 行**，全为装配与调用点。

### 5.4 工作量

| 阶段 | 内容 | 人日 |
|---|---|---|
| H1 Starter 化 | 抽模块、解 `observability/backend/pom.xml:83,88-93` 跨树依赖、`OtelContextConfig` 等价、`ai.metric.id`/`ai.span.kind` 显式声明纳入 recorder | 8-12 |
| H2 框架适配 | Spring AI 装饰器 6-10；LangChain4j listener 适配 4-7（有现成 SPI，无需包装模型） | 4-10（按目标框架择一或都做） |
| H3 目录对齐 | `43` §7 七步；指标常量由目录生成 | 并入 `43` P2 |
| H4 中台适配 | `43` P4-P8 | 同 `43` |
| **合计** | | **约 95-165 人日**（两框架都做时取上限） |

同银行第二个及以后的高码 JVM Agent：**2-4 人日**。

### 5.5 验收增项

1. 目标业务代码零指标 ID 字面量、零散点 `record*`（CI 静态检查）。
2. 同名 instrument 单一 owner（见 §6.3 的 owner 检查），启动与运行期无 "existing: SUMMARY, dropped: HISTOGRAM" 类告警。
3. `ai.metric.id` 覆盖率：所有受治理目录指标均带显式声明，`resolveMetricId` 的名推断分支仅作为兼容兜底。

## 6. 方案二：LangChain / LangGraph（Python，进程自有）

### 6.1 定位

与方案三的本质区别：**你能改这个进程**。因此能力上限不在平台，而在你的投入——可以 pip 装自动埋点、可以补自研 span、可以写 Python 版会话 Outbox、可以在应用内脱敏。代价是本仓 7,963 行 Java 埋点**一行不复用**，只复用契约与中台。

### 6.2 组成

1. **自动埋点**：`openinference-instrumentation-langchain` + 标准 OTLP exporter 指向 Collector 4317/4318。产出 LangChain/LangGraph 的调用树与 LLM span。
2. **属性翻译（Collector `transform`）**：把 OpenInference 键映射到本仓契约——`span.kind` 走 E-2 现成别名；LLM 类型经 E-3 自动判为 `GEN_AI`；token/模型维度经 E-6 归一；`gen_ai.client.token.usage` 经 E-4 直接落 RUN-011/012。**需要新写的只有三处**：内容键（G-1）、TTFT（G-2）、图定义导出（G-3）。
3. **显式声明优先**：给自研业务 span 与 catalog 指标直接写 `ai.span.kind` / `ai.metric.id`（E-7），不依赖名推断。这是跨语言集成的推荐主路，名映射只兜底。
4. **会话与反馈**：Python 侧实现与本仓 Outbox 等价的"本地事务表 + 派发器 + 可换传输"，直接复用 `43` §6.1 里的表结构与 ingest 契约（`session_sequence`/`session_outbox`），仅换语言实现；或退化为中台侧按 message/thread ID 回拉。
5. **脱敏**：应用内做第一道（需另写 Python 策略实现，与 `DataClassificationPolicy` 同一份策略文件），Collector 做第二道。**两侧共用一份策略定义**是本方案要新增的小机制，否则两侧规则会漂移。

### 6.3 双 owner 冲突（三案共用的硬约束）

本仓为此付过学费，必须作为移植期检查项而非事后排障：

- 事实：`ObservabilityMetrics.java:252-258` 记载——遗留声明以 `publishPercentiles` 产出 **SUMMARY**，受治理目录（RUN-005）以 **Histogram + catalog 桶**注册同名 `gen_ai.client.operation.duration`，两者同名不同型，**prometheusexporter 只保留先到的 SUMMARY 并丢弃 HISTOGRAM**，日志 `failed to convert metric … existing: SUMMARY, dropped: HISTOGRAM`，直方图桶全部丢失；处置是移除遗留声明，让目录成为唯一 owner（`:587-591`）。
- 移植含义：LangChain4j / LangChain 的自动埋点自带 `gen_ai.client.*`，与本仓 Starter 或目录 owner 的同名 instrument 会在**同一个 MeterRegistry / Collector** 里相遇。因此规则定为：
  1. 每个 `gen_ai.*` 指标在目标部署里**只有一个 owner**，且 owner 由指标目录指定，不由谁先注册决定；
  2. 若目标框架自动埋点已能提供，Starter 就**不注册**同名 instrument（对齐本仓 0914 的处置方向）；
  3. 启动期与运行期把 "existing / dropped" 类转换告警纳入部署自检，不允许静默。

### 6.4 工作量

| 阶段 | 内容 | 人日 |
|---|---|---|
| LC1 通道打通 | 自动埋点接线 Collector、采样与导出参数核对、`span.kind`/`gen_ai.*` 命中验证 | 5-8 |
| LC2 翻译补齐 | G-1 内容键、G-2 TTFT、G-5 命名别名的映射与测试；E-7 显式声明约定成文 | 8-14 |
| LC3 会话与反馈 | Python 版 Outbox（复用表结构与 ingest 契约）+ 业务事件上报 | 10-16 |
| LC4 图运行视图 | G-3 图定义导出，或书面接受视图降级 | 6-10（可裁剪） |
| LC5 脱敏双侧同源 | 策略文件共享 + Python 侧实现 + Collector 二次把关 | 6-10 |
| **合计** | 不含中台（走 `43` P4-P8 共用） | **约 35-58 人日** |

同银行第二个 Python Agent：约 **3-6 人日**（复用埋点包，只登记目录子集与映射差异）。

### 6.5 保真度预期

方案二可做到与方案一同级（token、耗时、错误、节点链、会话、反馈齐全），唯一系统性差距是**图运行视图**依赖目标框架是否暴露图定义（G-3），以及 TTFT 需目标侧配合写属性（G-2）。这两项若拿不到，按 `WAITING_SOURCE` 登记，不得用近似值冒充。

## 7. 方案三：低码 Dify / AgentArts / openJiuwen（进程归平台）

### 7.1 核心新增抽象：Platform Adapter

职责固定四件事：**接**（OTLP 直入 / API 回拉 / 厂商观测服务桥接）、**译**（平台私有字段与层级翻译成中台契约）、**补**（银行侧网关黑盒埋点，我方唯一完全可控的数据源）、**标**（来源与保真度）。落位在 Collector `transform` + 一个独立薄 ingest 服务，**不改中台核心**。

注意与方案二的分工差异：方案二的翻译补的是"标准语义 → 本仓语义"的少量键（G-1/G-2/G-5），且可自建会话；方案三的翻译要面对平台自定义语义，且平台不给的那部分无法靠投入换回。

### 7.2 Dify 子方案

1. `ENABLE_OTEL=true`，`OTLP_TRACE_ENDPOINT`/`OTLP_BASE_ENDPOINT` 指向 Collector 4318（或 4317）；凭据走 `OTLP_API_KEY`，由 Collector receiver 校验。
2. **`OTEL_SAMPLING_RATE` 默认 0.1 必须调到 1.0**（或按目标行诊断需求明确取值）。默认值会让链路与按 span 派生的指标静默缺九成，是最难自察觉的坑。
3. 批量参数（`OTEL_BATCH_EXPORT_SCHEDULE_DELAY=5000`、`OTEL_MAX_QUEUE_SIZE=2048`、`OTEL_MAX_EXPORT_BATCH_SIZE=512`）按实时性要求调整。
4. **平台数据只能进 Collector，禁止直连 9090**：`OtlpV1Receiver` 三端点全部 `consumes = APPLICATION_JSON_VALUE`，`OtlpParserService` 手工解析 JSON，而平台默认 protobuf 导出，直连即 415。Collector 的 `otlp_http/json_backend` 配 `encoding: json` 完成转换——此链路为本方案成立前提（并说明 D-4 手搓解析已成隐性地基，将来替换为官方 proto 时仍须保留 Collector 在中途）。
5. 会话与反馈经 Dify 的 workflow-run / message / annotation API 回拉，写入 `sessions`/`session_turns`/`answer_feedback`，幂等沿用 `MetricIngestPort`（"按 fingerprint 幂等"）契约；回拉是轮询，延迟计入 `WAITING_EVALUATION`。
6. 判定：可达成链路 + 模型指标 + 会话 + 反馈四件齐；依赖前端埋点的部分需 Dify 侧或银行网关配合，属可派生非不可得。

### 7.3 AgentArts 子方案

已取证：无 OTLP 出口，数据只推 LTS / AOM / APM。三条路组合：

1. **入口黑盒埋点（必做）**：银行侧调用智能体的网关/渠道前置埋点，取请求量、端到端耗时、成功失败、会话与脱敏用户标识。不依赖平台配合。
2. **厂商观测服务桥接（待核实）**：LTS 转储/消费通道、AOM/APM 查询 API，由适配器定期拉取翻译成中台 `spans`/`logs`/`metric_fact`。⚠️ 可行性取决于目标行所用形态（公有云/专属/信创版）与其权限边界，**属现场核实假设，不得先写进工作量**。
3. **双台并存（兜底）**：节点级与应用内部细节留在 AgentArts 控制台，中台只做统一入口、跨智能体汇总与经营口径，并书面写入交付边界。

保真度声明：`Tokens消耗`/`模型调用次数`/`模型调用平均耗时`/`调用链分析`/`会话分析` 为已确认可得；**prompt/completion 内容、TTFT、路由决策原因、自定义 SLO 阈值**公开文档未见，默认按 `WAITING_EXTERNAL` 登记，不作承诺。

### 7.4 openJiuwen

先源码勘察再归线：可注入 SDK → 转方案二并按其工作量计；不可 → 按 §7.1 适配器模式另立。勘察 2-3 人日，不预估后续。

### 7.5 保真度标注（防"低码看板冒充高码"）

沿用本仓现成字段，不新造：目录 `data_source`（24 种既有取值，新增"Dify 平台遥测"/"AgentArts 平台遥测"/"银行网关黑盒埋点"三类来源）、`native_support`（平台直取记"可派生（依赖通用 OTel）"，网关推断记"非原生/自定义"）、`status` + 中台 `MetricDataStatus`（`FRESH`/`NO_DATA`/`STALE`/`WAITING_SOURCE`/`WAITING_EVALUATION`/`WAITING_EXTERNAL`/`NOT_IMPLEMENTED`/`UNAVAILABLE`）。

硬约束：

1. 精确值与派生近似值**不得共享一条 recording rule**；口径不同就分成两个指标或加来源标签。
2. 每个面板必须显示来源与保真度（复用 `DataSourceStatusBadge` 与 `provenance` 机制），**禁止把 `WAITING_*` 渲染成 0**。
3. 混合接入时所有指标带 `agent.platform` 维度，总览可下钻，不得把不同保真度数据加权成单一总数。

### 7.6 低码安全前置

1. 平台是否允许行内/合规区自托管（Dify 可；AgentArts 看形态）。公有云托管下客户数据出域属重大合规议题，不在工程方案内解决。
2. 是否允许平台侧完整输入输出经 Collector 汇入中台（`43` §11.2 同一决议，低码影响面更大）。
3. Collector `transform/redact` 是方案三**唯一**脱敏执行点，覆盖面按目标行分级规范重审，不得沿用本仓 71 行策略文件（本仓 trace 管道刻意放行 `ai.io.prompt`/`ai.io.response`，见 `config.yaml:27-32`）。

### 7.7 工作量

| 阶段 | 内容 | 人日 |
|---|---|---|
| L1 Adapter 骨架 | 薄 ingest 服务 + Collector 映射机制 + 属性契约版本化 + 来源/保真度字段贯通（目录→入库→查询→前端徽标） | 10-15 |
| L2 Dify | OTel 开关与采样率核对、接线、属性翻译、回拉幂等 | 8-12 |
| L3 AgentArts | 网关黑盒 6-10；LTS/AOM 桥接 8-15（**占位，待 V-3 核实**）；边界书面化 | 14-25（含一项不确定） |
| L4 openJiuwen | 源码勘察 | 2-3，之后另计 |
| L5 口径与看板 | 目录按来源分族、recording rules 区分精确/派生、`agent.platform` 下钻 | 12-18 |
| L6 安全与验收 | Collector 单点脱敏重审、`WAITING_*` 不渲染为 0 的负向测试、徽标全覆盖 | 8-14 |
| **合计** | 不含 L3 桥接不确定项与 L4 | **约 52-84 人日** |

同一个低码平台的第二个应用：**1-3 人日**；接入一个**新的**低码平台：仍需 **8-15 人日**，属结构性成本，无法靠工程化消除。

## 8. 三案共用部分

以下执行一次、三案共享，全部按 `43` 对应章节：观测中台与前端主体、指标目录治理链（xlsx→YAML 生成、发布闸门、`MetricCompatibilityGuard`）、`MetricQueryPort` 查询边界、数据层与信创方言（`03`）、RBAC/4A 替换（`41`/`42`）、容器化部署物（`43` §12.1，并解决 D-5）、Redis 热层降级契约（`07`）、`agent.layer` 取值配置化（`43` §8.1）。

## 9. 三案差异对照表

| 维度 | 方案一 JVM 高码 | 方案二 LangChain Python | 方案三 Dify | 方案三 AgentArts |
|---|---|---|---|---|
| 与现状距离 | 最近 | 中近 | 中 | 最远 |
| 交付物 | Starter | Python 埋点包 + 少量 Collector 翻译 | Adapter | Adapter + 网关黑盒 |
| 代码侵入 | 200-800 行装配 | 装包 + 少量自研 span | 无（改配置） | 无（网关侧有） |
| 本仓埋点代码复用 | 大部分 | 契约复用、代码不复用 | 否 | 否 |
| E-4/E-6 semconv 映射命中 | 部分（本仓自带名） | **高**（LangChain4j 已发 `gen_ai.client.token.usage`） | 中（看平台属性约定） | 不适用 |
| prompt/completion | 可控可脱敏 | 可控，但被 E-8 剥离，需 G-1 决策 | 平台已留存，需合规决议 | 未见可得 |
| token / 调用次数 | 精确 | 精确（框架自带） | 可得 | 可得（平台指标） |
| TTFT | 精确 | 需 G-2 补映射 | 需从 span 结构派生，精度受限 | 仅"平均耗时" |
| 节点/图视图 | 完整 | 图视图受 G-3，waterfall 不受限 | 平台已吐需翻译 | 平台有、出口受限 |
| 会话/轮次 | 现成 Outbox | Python 等价实现（复用表与契约） | API 回拉 | 平台"会话分析"，出口受限 |
| 脱敏执行点 | 进程内 + Collector | 进程内(Python 新写) + Collector | 仅 Collector | 仅 Collector |
| 双 owner 风险 | 有（Starter 与框架自动埋点） | **最高**（框架自动埋点即 `gen_ai.*`） | 低 | 无 |
| 工作量（首个） | 95-165 | 35-58（另加共用中台） | 52-84（三案合计口径） | 同左，含不确定项 |
| 边际成本 | 同类 2-4 | 同类 3-6 | 同平台 1-3；新平台 8-15 | 同左 |
| 最大风险 | 版本不兼容（V-1） | 图定义与 TTFT 拿不到 | **默认 10% 采样**静默失真 | 无开放出口，上限由厂商定 |

## 10. 推荐组合与实施顺序

1. **先做 `43` P0 解耦**（两处跨树依赖、目录制品化）——三案共用前提，不可跳过。
2. **同批把 E-7 显式声明（`ai.metric.id` / `ai.span.kind`）升为跨框架集成主路并写进契约文档**，这是三案共用的最大杠杆：它把"命名猜测"从集成路径中拿掉，G-5 与大部分外部框架归一问题都退化为一次属性写入。
3. **高码 JVM 线（方案一）先做**：匹配目标行"大多是 Spring AI / Alibaba"的现状，且产出可复用 Starter；LangChain4j 因有 listener SPI，成本比 Spring AI 更低，同线并交。
4. **方案二（LangChain Python）第二**：它与方案一共用中台与目录，主要新增是 Python 埋点包与 G-1/G-2 映射，投入产出比高于方案三。
5. **方案三以 Dify 为突破口**（唯一有标准 OTLP 出口者），在此过程把 Adapter 抽象与保真度标注机制打磨成型。
6. **AgentArts 最后**，V-3 核实前不承诺范围；对外明确"入口统一 + 平台深看"分工。
7. openJiuwen 不排期，先勘察再归线。

## 11. 待现场核实清单

| 编号 | 待核实 | 影响 |
|---|---|---|
| V-1 | 目标高码应用的 Spring AI / Alibaba Graph / LangChain4j 具体版本（本仓 OTel 1.49.0、Spring Boot 3.5.5，版本差致 API 不兼容） | §5 |
| V-2 | 目标行 Dify 自托管还是第三方托管；版本是否已含 `ENABLE_OTEL` 系列 | §7.2 |
| V-3 | AgentArts 形态（公有云/专属/信创版）及 LTS / AOM / APM 是否具备行内可调用的拉取或转储接口与权限 | §7.3 |
| V-4 | openJiuwen 语言/运行时、能否注入 SDK、是否内置 OTel | §7.4 |
| V-5 | 各平台 prompt/completion 的平台侧留存策略与行内合规结论 | §7.6、G-1、`43` §11.2 |
| V-6 | 平台是否具备"应用/工作流 → 业务域 → 指标"映射登记 | §7.5 |
| V-7 | 银行侧是否已有统一 AI 网关可作黑盒埋点落点 | §7.3 |
| **V-8** | **LangChain4j 侧实际到达的指标名形态**：OTLP 点号名（`gen_ai.client.operation.duration`，E-4 命中）还是 Micrometer/Prometheus 渲染名（`gen_ai_client_operation_duration_seconds`，G-5 不命中）；以及是否携带 `gen_ai.token.type` 标签 | §4.1、§6.3 |
| **V-9** | **`openinference-instrumentation-langchain` 的具体 span 属性键**（README 未列举）：内容键、token 键、`span.kind` 取值集合 | §6.2、G-1/G-2 |
| **V-10** | 目标行是否已使用外部 APM/观测平台（若已用，需先定 owner 与去重边界，否则 §6.3 双 owner 冲突以另一形态重现） | §6.3 |

## 12. 问题处理及跟踪记录

| 编号 | 问题/冲突 | 处理 |
|---|---|---|
| PORT-010 | `43` §16-Q1 曾把问题设为"是否同用 Spring AI"，实际目标形态多样 | 本文拆为分场景方案；`43` §4、§16 已同步更新 |
| PORT-011 | 中台后端只收 JSON，外部平台默认 protobuf 导出 | 定为架构约束："外部数据只连 Collector，禁止直连 9090"；同时说明这使 D-4 的手搓解析成为隐性地基 |
| PORT-012 | Dify `OTEL_SAMPLING_RATE` 默认 0.1 致静默失真 | 列为接入必检项与验收项，不留给运维经验 |
| PORT-013 | AgentArts 无 OTLP 出口 | 不假设有开放接口；给黑盒/桥接/双台三路，桥接标注待核实（V-3）不预写工作量 |
| PORT-014 | openJiuwen 公开资料不足 | 证据降级【二手】，只登记勘察（V-4），拒绝据此估工作量 |
| PORT-015 | 混合接入出现"不同保真度数字并列比较" | §7.5 用现有三件套 + `agent.platform` 维度约束，禁止共享 recording rule、禁止 `WAITING_*` 渲染为 0 |
| PORT-016 | 低码场景本仓进程内脱敏无法执行 | §7.6 脱敏责任后移 Collector 单点，覆盖面重审前置到开工前 |
| PORT-017 | 低码易被误估为"不改代码所以省事" | §9 工作量对照显示其不低于高码，且每个新平台仍 8-15 人日 |
| **PORT-018** | **第 1 版判定框架有缺陷**：只用"进程归谁"单轴，导致把 LangChain 错归低码一类（它不改代码吗？不是；它跑不了 Java 埋点吗？是的）。两件事被混在一根轴上 | 改为双轴矩阵（§2），LangChain Python 独立成方案二；此修正要求后续新增框架一律按双轴定位，不得凭"高码/低码"直觉归类 |
| **PORT-019** | 第 1 版称"缺一个平台适配器层"，暗示外部数据与中台契约之间零基础 | 实测证伪：E-1~E-8 表明本仓**已按 OpenInference / OTel GenAI 建了 semconv 归一层**（映射表、标签归一、`span.kind` 别名、显式声明出口）。缺口收敛为 G-1/G-2/G-3/G-5 四处定点改造，不是从零建层。方案二成本据此显著低于方案三 |
| **PORT-020** | 双 owner 冲突：外部框架自动埋点与本仓目录同名 `gen_ai.*` instrument | 本仓 0914 已发生并记载（SUMMARY 挤掉 HISTOGRAM、桶全丢）。§6.3 定为三案共用的 owner 单一制与启动自检项，而非排障经验 |
| **PORT-021** | LangChain4j 官方文档出现 `gen_ai_client_operation_duration_seconds`（下划线 + 单位后缀），`resolveMetricId` 只识别点号名 | 登记 V-8 现场核实；短期解法为强制 `ai.metric.id` 显式声明（E-7），长期解法为映射表加别名并纳入 `MetricCompatibilityGuard` |

## 13. 审批点

需要确认：

1. 认可 §2 双轴判定框架，并据此把 LangChain4j 归入方案一、LangChain/LangGraph Python 独立为方案二。
2. 认可 §10 第 2 条：把"显式声明 `ai.metric.id` / `ai.span.kind`"升为跨框架集成主路（会反向影响本仓 Starter 的实现约束，属对 `43` 的一处增补）。
3. 认可 §6.3 双 owner 单一制为三案共同约束。
4. 认可三案工作量区间（§5.4 / §6.4 / §7.7），并接受"每接一个新平台仍需 8-15 人日"这一结构性成本。
5. 提供或指定去取 §11 的 V-1 ~ V-10。

确认后我把三案合并回 `43` 的阶段与工作量为终版，并出 `docs/plans/` 实施计划与 `docs/tests/` 分场景测试方案，不动生产代码。

## 14. 参考资料

- LangChain4j 官方 Observability 文档（listener SPI、`langchain4j-micrometer-metrics`、`langchain4j-observation`、Arize 集成）
- OpenInference LangChain 自动埋点：`arize-phoenix`/`openinference` 仓库 README
- OpenTelemetry GenAI 语义约定属性名：opentelemetry.io GenAI observability 博客
- Dify 官方仓库环境配置：`langgenius/dify` `api/.env.example`
- 华为云《上报 AgentArts 中的智能体数据》：`support.huaweicloud.com/ops-agentarts/agentarts_14_0005.html`
- openJiuwen 公开报道（仅线索级）：华为全联接大会 2026 相关报道、百度百科词条
