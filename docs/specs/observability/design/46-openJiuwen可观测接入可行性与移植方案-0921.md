# openJiuwen（JiuwenClaw）可观测接入可行性与移植方案

日期：2026-09-21  
状态：待评审（本文只出规划，未动任何生产代码）  
🔴 **事实层已作废（2026-09-21）**：本文绑定 `dev/enterprise_kub`。该分支非最新分支，`dev-stable` 上包名、目录结构、指标集、扩展点、观测后端均已变化（12 处事实变动）。**openJiuwen 主题的事实基线改由 `48-openJiuwen移植重估-dev-stable基线-0921.md` 承担**，本文保留作过程记录，勿据其行号与路径施工  
上游：`45-观测台跨行移植整合方案-v1-0921.md`（本文关闭其 §16 第 13 项与 V-4，并新增两个致命约束）  
勘察对象：`gitcode.com/openJiuwen/jiuwenswarm`，分支 `dev/enterprise_kub`，克隆于 2026-09-21 全量静态阅读  
**本地副本：`D:\GitHub\jiuwenswarm`**（完整单分支历史 1,141 commits，HEAD `ea98feca`，总 288M / `.git` 169M；Apache-2.0，含 `OPEN_SOURCE_SOFTWARE_NOTICE.md`）。本文全部行号引用均已在该副本逐条复核；后续会话与外部工具可直接从该路径取源。  
**修订状态：本文 §4 ⑧ TTFT、§5.1 F5 处置、§6.2 前提、§6.8 工作量基线已被 `47-运行栈迁移openJiuwen可行性与社区共建方案-0921.md` §8 修正**（新发现：`otel.events` 只写不读；他们存在 rail 与 provider 两个官方扩展点）。建议阅读顺序 46 → 47  
证据声明：本文所有对方侧结论均来自该分支源码实读，标注到文件:行；凡属推断处显式标"推断"

## 1. 结论先行

1. **可行，而且是四形态里单位投入产出比最高的一档。** openJiuwen 的运行时 JiuwenClaw **自带一套成熟的、OTel GenAI 语义原生的埋点层**（`jiuwenclaw/telemetry/`，26 文件 / 4,265 行，外加 4,719 行单测），并以标准 OTLP 推送 traces/metrics/logs 到 OTel Collector。它不是 AgentArts 那种"无开放出口"的形态。
2. **本文最重要的修正：我和 DeepSeek 的方案都默认"非 JVM ⇒ 必须在 Python 重写埋点层"**（DeepSeek 称其为"最大单项成本，不能靠复用省掉"；我据此把形态 B 估到 35-58 人日）。**对 openJiuwen 这个前提不成立**——它的埋点已由平台自带，我们要做的是**属性映射与策略配置，不是写埋点**。据此新增子形态 **B+（非 JVM + 平台自带 OTel 埋点）**，成本显著低于形态 B。
3. **核心指标是"命名级精确命中"**，实测三重吻合：JiuwenClaw 发出 `gen_ai.client.token.usage`，类型 **Counter**，并带标签 `gen_ai.token.type=input|output`（`telemetry/metrics.py:116`、`:340-342`）；而我们中台的 `resolveMetricId` 恰好按"同名 + 同标签"映射到 RUN-011/RUN-012（`OtlpParserService.java:859-862`），且我们目录对 RUN-011 的声明就是 `instrument: COUNTER`（`metric-catalog-v1.yaml:1207-1208`）。`gen_ai.client.operation.duration` 同样对得上（他们 HISTOGRAM `metrics.py:85-86` ↔ 我们 RUN-005 目录 owner 为 Histogram）。**这也顺带裁决了 `45` §0.2-C1 之争：对语义规范的遵守程度决定命中率，Dify 是混合键所以存疑，openJiuwen 是纯规范键所以命中。**
4. **但有三个必须先解决的阻断项，都属于"不报错但会出事"那一类**：① 他们的 prompt/completion 内容写在 **span events** 里，而我们的脱敏只作用于 **span attributes** ⇒ 明文内容可绕过脱敏直接入库；② 他们的 `OTEL_LOG_MESSAGES` **默认为 true**（默认就采集全量对话内容）；③ 聚合时间性冲突：他们 Counter 用 **CUMULATIVE**，我们应用侧刻意配 **delta** 并有注释说明原因。详见 §5。
5. **另一处治理约定冲突**：他们导出**裸** `jiuwenclaw.user.id` / `session.id` / `bot.id`，而我们契约里是 `user.id.token` / `session.id.token`（上报端 `RedactionService.stableToken()` 做伪名化）。直接接入会把裸标识符带进我们的库，破坏我们自己的治理约定 ⇒ Collector 侧必须补令牌化（§6.2）。
6. **他们有四类我们中台没有的能力**（会话卡死检测、队列深度/等待时长、cache/reasoning token 明细、**带规则热加载与 block 执行链的审计三检测器**）。移植不应只做"我们吸收他们"，反向吸收才是这套观测台真正的增益，见 §7。
7. 工作量：接入首个 JiuwenClaw 实例 **约 38-58 人日**达高保真；其中 **8-12 人日**即可拿到 Token / 模型耗时 / 调用链三类核心数据（因为映射表已存在）。

## 2. 勘察事实

### 2.1 仓库画像

| 项 | 值 |
|---|---|
| 项目 | JiuwenClaw（openJiuwen 生态；README 定位"随叫随到的智能管家"），Apache-2.0，Python 3.11/3.12/3.13，华为云 MaaS 生态、对接小艺开放平台、支持自托管 |
| 全仓规模 | 842 个 `.py` / 254,941 行 |
| **埋点层** | `jiuwenclaw/telemetry/` — 26 py / **4,265 行**（真正的可观测实现） |
| 埋点单测 | `tests/unit_tests/telemetry/` — **4,719 行**，含 `test_semantic_attributes.py` |
| 观测 Web 后端 | `observability/src/jiuwenclaw_observability/` — 4 py / **623 行**（FastAPI，薄：静态托管 + 三条反向代理 + 审计规则 CRUD） |
| 观测 Web 前端 | `observability/web/src` — 19 tsx/ts / **2,867 行**（React + Vite + Tailwind + i18n en/zh 双语） |
| 设计文档 | `observability/docs/observability_design.md` — **532 行** + 9 张截图 |
| 依赖 | `opentelemetry-api/sdk`、`exporter-otlp-proto-grpc` **和** `-http`（`pyproject.toml:38-41`）⇒ gRPC 与 HTTP 双协议可推 |

> **架构判读**：他们的可观测**实现重心在埋点层，控制台是薄壳**（623 + 2,867 行，主要靠反向代理 Prometheus/Tempo/Loki 的原生查询语言）。我们的中台恰相反（埋点 7,963 行 + 控制台后端 31,729 行 + 前端 25,635 行，深度查询/目录治理/告警/洞察/RBAC 全自研）。**这正是移植的互补价值所在**，也是 §7 的根据。

### 2.2 他们的技术栈拓扑

```
JiuwenClaw AgentServer
  ├─ TelemetryRail（DeepAgentRail 钩子，priority=10，无 monkey-patch）
  ├─ AuditRail（priority=20，三类 detector + 规则热加载）
  └─ metrics.py（20 个 instrument）
          │ 全部 OTLP
          ▼
   OTel Collector ──► Prometheus（metrics）
                   ├► Tempo（traces）
                   └► Loki（logs / 审计）
   + audit_rules DB（SQLite/MySQL/PG）── rule_loader 以 MAX(updated_at) 轮询热重载
```

与我们 Collector 的对接面天然存在：**他们的目标端点默认 `http://localhost:4317`**，与我们 Collector 的 gRPC receiver 端口一致（`config.yaml:7-10` 监听 4317/4318）。

### 2.3 配置开关（`telemetry/config.py`，环境变量优先于 config.yaml）

| 变量 | 默认 | 移植用法 |
|---|---|---|
| `OTEL_ENABLED` | **false** | 打开即接入总开关 |
| `OTEL_EXPORTER_TYPE` | none | 置 `otlp` |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | `http://localhost:4317` | 指我方 Collector |
| `OTEL_EXPORTER_OTLP_PROTOCOL` | grpc | grpc/http 皆可 |
| `OTEL_{TRACES,METRICS,LOGS}_EXPORTER/_ENDPOINT/_PROTOCOL/_HEADERS` | 继承公共值 | **三信号可分别路由与带鉴权头**（可注入我们的 ingest token） |
| `OTEL_LOG_MESSAGES` | **true** | 🔴 建议置 false（§5.2） |
| `OTEL_SERVICE_NAME` | `jiuwenclaw` | 多系统隔离键（对接 `45` §6） |
| `OTEL_CLAW_ID` | — | 实例维度 |
| `OTEL_SESSION_STUCK_THRESHOLD_MS` / `_CHECK_INTERVAL_S` | 300000 / 30 | 会话卡死检测 |

### 2.4 他们的信号清单（实测）

**Span**：`jiuwenclaw.agent.invoke`（根）→ `gen_ai.chat`（LLM）→ `gen_ai.tool.execute:{tool_name}`；嵌套由 `jiuwenclaw.agent.parent` 与 `jiuwenclaw.iteration` 表达。

**Span 属性**（`attributes.py` 文件头自述"OTel GenAI Semantic Convention constants (**D286**)"，并给出上游 spec 链接）：`gen_ai.system`、`gen_ai.request.model`、`gen_ai.response.model`、`gen_ai.operation.name`、`gen_ai.response.finish_reasons`、`gen_ai.request.temperature`/`top_p`、`gen_ai.request.streaming`、`gen_ai.span.type`、`gen_ai.agent.name`、`gen_ai.conversation.id`、`gen_ai.usage.{input,output,total}_tokens`、`gen_ai.usage.cache_read.input_tokens`、`gen_ai.usage.cache_creation.input_tokens`、`gen_ai.usage.reasoning.output_tokens`、`gen_ai.usage.estimated`、`gen_ai.tool.name`、`gen_ai.tool.call.id`，自有键 `jiuwenclaw.{session,channel,request,user,group,bot,agent,claw}.*`、`jiuwenclaw.session.state(.reason)`、`jiuwenclaw.canceled`、`error.type`。

**Span 事件**（内容载体，`instrumentors/telemetry_rail.py`）：`gen_ai.first_token`(:490)、`gen_ai.system.message`(:772)、`gen_ai.user.message`(:774)、`gen_ai.assistant.message`(:776)、`gen_ai.tool.message`(:779)、`tool.arguments`(:655，截断 4096)、`tool.result`(:704)、`gen_ai.tools.available`(:830)、`gen_ai.decision.tool_call`(:875)、`gen_ai.decision.answer`(:884)。

**20 个 metric instrument**：`gen_ai.client.operation.{duration HISTOGRAM, count, token.usage COUNTER}`、`gen_ai.tool.{duration HISTOGRAM, call.count, error.count}`、`jiuwenclaw.request.{duration HISTOGRAM, count, error.count}`、`jiuwenclaw.agent.duration`、`jiuwenclaw.session.{active gauge, created.count, state.count, stuck.count, stuck_age_ms HISTOGRAM}`、`jiuwenclaw.queue.{depth gauge, enqueued, dequeued, wait_duration HISTOGRAM}`、`jiuwenclaw.message.processed`。

## 3. 契约命中度（逐项，分四类）

### 3.1 零改造命中（我们代码里已经有通路）

| 他们的 | 我们的通路 | 证据 |
|---|---|---|
| `gen_ai.client.token.usage` + `gen_ai.token.type` | `resolveMetricId` → RUN-011/RUN-012；目录声明同为 COUNTER | `metrics.py:116,340-342` ↔ `OtlpParserService.java:859-862`、`catalog:1207-1208` |
| `gen_ai.client.operation.duration` | → RUN-005（同为 Histogram） | `metrics.py:85-86` ↔ `OtlpParserService.java:852-853` |
| `gen_ai.request.model` / `gen_ai.response.model` | span 自动判为 GEN_AI；标签归一为 `model` | `attributes.py` ↔ `TraceQueryService.java:2061-2065`、`BackendMetricCatalog.java:39-43` |
| `error.type` | 名称与我们上报端白名单里的 `error.type` 完全一致 | `attributes.py` ↔ `redaction-policy-v1.yaml` |
| OTLP over 4317 | 我们 Collector 已监听 4317/4318 | `config.yaml:5-10` ↔ `config.py:22` |

### 3.2 改名/加别名即命中（Collector `transform` 一次配置）

| 他们的 | 目标契约 | 说明 |
|---|---|---|
| `gen_ai.span.type` | `ai.span.kind` | 我们已有 `span.kind`→`ai.span.kind` 别名（`TraceQueryService.java:1235`），加一条同型别名即可；类型值 `agent` 需映射到我们的枚举 |
| `gen_ai.system` | `provider` | 我们别名表已含 `gen_ai.system`→`provider`（`BackendMetricCatalog.java:41`），但上报端白名单只放行 `gen_ai.provider.name`——若把白名单下沉 Collector 需补 `gen_ai.system` |
| `gen_ai.agent.name` | `agent.name` | 直接 rename |
| `gen_ai.usage.input_tokens`/`output_tokens`（span 上） | `ai.token.input`/`ai.token.output` | rename；两者语义等价 |
| `gen_ai.conversation.id`、`jiuwenclaw.session.id` | `session.id.token` | rename **且须令牌化**（§5.4） |
| `jiuwenclaw.user.id`/`group.id`/`bot.id` | `user.id.token` | 同上 |
| `jiuwenclaw.channel.id` | `channel` 维度 | 我们目录已有 `channel` 允许标签 |
| `gen_ai.response.finish_reasons` | 拒答/兜底判定输入 | 我们拒答族指标可用其做终态归因（新能力，见 §7） |

### 3.3 需要我们新增推导（他们不提供）

| 缺口 | 现状 | 做法 |
|---|---|---|
| `intent`（🔴 硬） | ReAct 架构无意图路由层 | 用 `gen_ai.decision.tool_call` / `gen_ai.decision.answer` 事件 + `jiuwenclaw.agent.parent` 推导"决策类型"作为 intent 等价物；或按 bot/agent 名建 intent 映射表。**这是他们侧最接近 LangChain `Command(goto=)` 的那条好牌，但弱一些（决策是工具vs回答二元，不是多路枚举）** |
| `agent.layer`（🔴 硬） | 只有 agent > llm/tool 两级 + `iteration` 嵌套 | 按 span 类型推导层：`agent.invoke`→L0、`gen_ai.chat`→L1、`gen_ai.tool.execute`→L2；层级取值本就该配置化（`45` §8.1 / `43` §8.1） |
| `graph.id`/`graph.node.id`（🟠 软） | **无图拓扑**，是 ReAct 循环 | 接受降级：图运行视图不可用，用 waterfall + iteration 序列表达；不硬造拓扑 |
| `ai.io.prompt`/`ai.io.response`（🟠 软，合规支配） | 内容在 **span events** 而非 attributes | 见 §5.1 与 §6.2：要么显式决议开启"事件→治理通道"，要么关掉内容采集 |
| `ai.metric.id` | 不写 | 核心 4 个指标靠 3.1 的名称映射即可；**其余 16 个 instrument 需要在目录登记后由 Collector 注入 `ai.metric.id`**（有损路径，需覆盖率监控） |
| SessionEvent / BusinessEvent 协议 | 完全没有 | 形态 C 式适配器：从他们的 OTLP span/session.state 事件推导会话与轮次事实；业务事件只能靠渠道侧或网关（§6.5） |

### 3.4 我们有、他们没有（移植后不会丢，因为他们在我们库里）

指标目录与发布闸门、告警、AI 洞察、满意度与回答呈现、业务事件漏斗、指标字典治理、RBAC、多源保真度标注、会话回放深度。

## 4. 预计效果评估

| 层 | 预估 | 依据 |
|---|---|---|
| ① 采集 | ✅ 直连，零代码 | §3.1 |
| ② 存储 | ✅ | 全量属性入库（`OtlpParserService.java:503`） |
| ③ Trace 结构 | ✅ **对等** | 标准 OTel 父子 + `context.attach/detach`，且他们已专门处理 HITL resume 的 trace 衔接（`_last_agent_span` 回退），不会 trace 裂变 |
| ④ Trace 视图 | 🟡 **需 3-4 条别名** | `gen_ai.span.type`→`ai.span.kind`、agent name、layer 推导；补完后类型徽标与分层可用 |
| ⑤ 口径视图 | 🟡 图运行视图不可用 | 无图拓扑，ReAct 循环，降级为 waterfall + iteration |
| ⑥ 指标（核心 4）| ✅ **精确命中** | §3.1，名称 + 类型 + 标签三重吻合 |
| ⑥ 指标（其余 16）| 🟡 需 `ai.metric.id` 注入 + 目录登记 | 有损，需监控 |
| ⑦ Token 成本 | ✅ **优于我们现有能力** | 他们额外给 cache_read / cache_creation / reasoning / estimated 四类明细 |
| ⑧ TTFT | ✅ **可得** | `gen_ai.first_token` span 事件时间戳 ⇒ 解决 `44`/`45` 的 G-2 缺口（对 openJiuwen 不成立） |
| ⑨ 会话/轮次 | 🟡 需推导 | 无 SessionEvent；但 `jiuwenclaw.session.state(.reason)`、`session.stuck`、`conversation.id` 足以重建会话与终态，**质量优于 Dify 的分钟级 API 拉取** |
| ⑩ 业务事件/漏斗 | 🔴 **天生缺失** | 无对应协议与前端埋点通道，只能靠渠道/网关补 |
| ⑪ 满意度 | 🔴 缺失（他们只有"用户表达不满触发演进"的业务机制，不是可观测反馈事实） | 需自建反馈入口 |
| ⑫ 审计/安全观测 | ✅ **他们强于我们** | §7.1，移植后应保留其能力而非并入我们的 redaction |
| ⑬ 脱敏 | 🔴 **必须重建在 Collector** | §5.1/5.2/5.4 三项都在这里 |

**总判定**：结构层与口径层可达形态 A 的 **85-95%**；漏斗/满意度依赖是否有前端或网关配合，缺失即按 `WAITING_SOURCE` 登记。能力上限明显高于 Dify（60-70%），接近但略低于 LangChain 纯代码自建（85-90%）——**低的那部分是因为我们不能改他们的埋点去写 `intent`/`ai.metric.id`，高的那部分是因为他们已把埋点做对了**。

> 上述百分比为静态推断，须在 PoC（`45` §12 的 P1/P2 判据）用真实导出数据校准后作为承诺值。

## 5. 三个阻断项 + 一个治理冲突（必须先解决）

### 5.1 🔴 F5：span **events** 绕过我们全部脱敏（本文新发现，两方原文均未提及）

- 中台把 attributes 与 events 一起入库：`OtlpParserService.java:503` `buildAttributesJson(span.getAttributes(), span.getEvents())`，`:623-637` 将事件序列化为 `otel.events` 写入 `spans.attributes` 列。
- 而我们 Collector 的全部脱敏规则都是 `delete_key(span.attributes, …)` 形态——**对 `config.yaml` 与 `config-demo.yaml` 检索 `event` 关键字命中 0 条**。
- JiuwenClaw 的对话内容恰恰**全在事件里**：`gen_ai.user.message`/`gen_ai.assistant.message`/`gen_ai.system.message`/`gen_ai.tool.message`/`tool.arguments`/`tool.result`。
- **结果**：接入后 prompt、completion、工具入参与返回值会**未经任何脱敏**落入我们的观测库。这不是"内容看不到"（那是 Dify 的 F2 问题），是反方向的**明文入库合规事故**。
- 处置（§6.2）：Collector 侧新增**针对 span events 的脱敏/删除语句**；或按行决议改为"事件→受治理内容通道"的显式改写（`45` §11.2 同一决策点）。

### 5.2 🔴 F6：内容采集默认开启

`config.py:40,242`：`log_messages: bool = True`，注释即"record full message content in span events"；`llm.py:44`、`telemetry_rail.py:79` 亦默认 True。与上游 GenAI 语义"内容属性默认不应采集"的取向相反。⇒ **接入必须显式 `OTEL_LOG_MESSAGES=false`，除非已完成 F5 的 Collector 事件脱敏**。银行场景不得依赖对方默认值。

### 5.3 🟠 聚合时间性冲突（CUMULATIVE vs delta）

- 他们：`provider.py:31-33` `_CUMULATIVE_TEMPORALITY = {Counter: CUMULATIVE, UpDownCounter: CUMULATIVE, …}`。
- 我们：`src/main/resources/application.yml:31-36` `management.otlp.metrics.export.aggregation-temporality: delta`，注释写明理由——"Step histograms contain only samples observed in the current interval. This prevents unchanged cumulative Timer snapshots from refreshing data freshness."
- **后果**：我们刻意选 delta 就是为了避免"未变化的累积值刷新数据新鲜度"。接入他们的 CUMULATIVE 流会**直接把这个已知问题重新引进**：`MetricDataStatus.FRESH/STALE` 判定失真（计数器不动也上报 → 看起来数据新鲜），且所有 rate 语义要改成 `increase()/rate()`。
- 处置：按来源分 tempo 处理，或在 Collector 侧对 JiuwenClaw 流做 cumulative→delta 归一；并把新鲜度判定改为"值变化 + 时间戳"双条件。**这是必须在设计期决定、不能靠运行期观察的问题**，因为它的症状是"看板一直健康"。

### 5.4 🟠 存储容量与裸标识符

- `schema.sql:67-81`：`spans.attributes VARCHAR(4096)`，而该列现在要装 attributes + `otel.events`。他们单独把 `tool.arguments` 就截到 4096（`telemetry_rail.py:655`），加上多条 message 事件 ⇒ **单 span 的序列化结果必然溢出**。后果不是截断就是插入失败，需要实测确认是哪种（H2 MySQL 模式下通常报错）。
- 他们是多租户维度齐全的系统（`claw_id`/`bot_id`/`group_id`/`user_id`/`channel_id`），但导出的是**裸值**；我们的契约是 `.token` 伪名化（`RedactionService.stableToken()`，SHA-256 截断）。⇒ Collector 侧需按同一算法族做令牌化，否则破坏我们自己的治理约定并使跨系统关联失效。

## 6. 移植具体操作

> 顺序即施工顺序；每步都给"完成判据"。标注 `[改配置]` 的不需要写代码，`[中台]` 的落在我方中台，`[Collector]` 的落在采集层，`[对方]` 的需要在 JiuwenClaw 侧设置环境变量。

### 6.1 步骤 1 — 启用与接线 `[对方]`，1-2 人日

```
OTEL_ENABLED=true
OTEL_EXPORTER_TYPE=otlp
OTEL_EXPORTER_OTLP_PROTOCOL=grpc
OTEL_EXPORTER_OTLP_ENDPOINT=http://<our-collector>:4317
OTEL_SERVICE_NAME=<行内分配的系统名>      # 不要用默认 jiuwenclaw，供 §45 §6 多系统隔离
OTEL_LOG_MESSAGES=false                   # 除非 6.3 的事件脱敏已就绪（F5/F6）
```

判据：我们 Collector 收到三路 OTLP；`jiuwenclaw.agent.invoke` 根 span 在链路查询里可见；`OTEL_{TRACES,METRICS,LOGS}_HEADERS` 若用于带我方 `OBS_INGEST_TOKEN`，缺失即失败关闭（不静默收单）。

### 6.2 步骤 2 — 专用 pipeline `[Collector]`，6-9 人日

新增 `observability/otel-collector/config-jiuwenclaw.yaml`（与现有 Spring AI 管道并存，按 `service.name` 分流），做五件事：

1. **属性别名**（§3.2）：`gen_ai.span.type`→`ai.span.kind`（值 `agent`→我们的枚举）、`gen_ai.agent.name`→`agent.name`、`gen_ai.usage.*_tokens`→`ai.token.*`、`gen_ai.conversation.id`→`session.id.token`。
2. **层级与 intent 推导**（§3.3）：按 span 名前缀写 `agent.layer`；intent 由 `gen_ai.decision.*` 事件与 agent 名映射表得出。**映射表外置为配置**，不写死在 collector 内（沿用 `45` §9.2 的"配置化"纪律）。
3. **span events 脱敏（F5）**：对 `gen_ai.*.message`、`tool.arguments`、`tool.result` 做删除或改写；若行决议要保留内容，则改写进受治理内容通道键并按 `45` §11.2 解决白名单与 deny 正则的冲突。
4. **标识符令牌化（§5.4）**：`jiuwenclaw.{user,group,bot}.id` → `.token`，与我们 `stableToken()` 同族算法，保证跨系统可关联。
5. **白名单扩展**：补 `gen_ai.system`、`gen_ai.span.type`、`gen_ai.conversation.id`、`gen_ai.tool.name`/`call.id`、`gen_ai.request.streaming`、`gen_ai.response.finish_reasons`、`gen_ai.usage.{total,cache_read.*,cache_creation.*,reasoning.*,estimated}`。

判据：PoC 判据 P1/P2 实测通过；`ai.metric.id` 注入命中率有监控（"有 span 无指标"能告警）。

### 6.3 步骤 3 — 时间性与新鲜度 `[中台]`，5-8 人日

按 §5.3：来源分流或 Collector 归一 + `MetricDataStatus` 新鲜度判定改双条件。判据：造一个"计数器持续上报但值不变"的用例，我们的状态必须显示 `STALE` 而非 `FRESH`。

### 6.4 步骤 4 — 存储容量 `[中台]`，4-6 人日

`spans.attributes` 扩列或把 events 拆独立列/表；明确超长内容策略（截断 vs 拒收 vs 外置 PayloadStore）。判据：用带完整多轮 message 事件的真实 span 做插入回归，不得出现静默丢数据。

### 6.5 步骤 5 — 会话与轮次重建 `[中台适配器]`，8-14 人日

从 `jiuwenclaw.agent.invoke` + `session.state(.reason)` + `session.stuck*` + `conversation.id` + `iteration` 推导会话与轮次事实，写入我们 `sessions`/`session_turns`，走现有 `SessionEventIngestService` 通道以复用其幂等与 quarantine 机制（`45` §9.2 纪律）。`WAITING_*` 挂起态与他们的 `session.state` / stuck 语义做对照映射——**这块我们的多轮挂起模型比他们细，但他们的 stuck 检测比我们强，应双向对齐**。
业务事件与满意度：无对应源，登记 `WAITING_SOURCE`，或走渠道/网关补采，**不造假**。

### 6.6 步骤 6 — 目录登记与查询面 `[中台]`，5-8 人日

新增 `agent.platform=jiuwenclaw` 维度；16 个未映射 instrument 在目录登记（含来源与保真度标注，`45` §7.5 三件套）；recording rules 区分"精确命中族"与"注入族"；Top-N 与多维筛选复用他们已有的 user/bot/group/channel 维度。

### 6.7 步骤 7 — 验证 `[全部]`，6-10 人日

`45` §12 的 P1/P2/P4/P5/P6 判据 + 三项专项：事件脱敏生效取证、temporality 反例、attributes 溢出回归。建议同时跑**双台并存**校验：他们的观测 Web（Tempo/Loki/Prometheus）与我们中台，对同一批请求的 Token 总量与 trace 数一致。

### 6.8 工作量汇总

| 阶段 | 人日 |
|---|---|
| 1 启用接线 | 1-2 |
| 2 Collector pipeline | 6-9 |
| 3 时间性 | 5-8 |
| 4 存储容量 | 4-6 |
| 5 会话重建 | 8-14 |
| 6 目录与查询 | 5-8 |
| 7 验证 | 6-10 |
| **首个实例合计** | **约 35-57** |
| 同型第二个 JiuwenClaw 实例 | **3-6**（复用 pipeline，只调 service.name 与 intent 映射） |

对照 `45` §13 的形态 B 基线（Python 包骨架 8-12 + 映射 8-14 + 会话与脱敏重建 12-18 = 28-44）：**省下"写 Python 埋点层"整块，但多出 F5/F6/§5.3/§5.4 四个治理与容量项**。净结论：**成本相近略低，风险显著更低**（不需要从零建埋点，正确性由对方 4,719 行单测背书）。

## 7. 反向吸收：他们比我们强的四处（建议并入我们中台）

1. **审计三检测器 + 规则热加载 + block 执行链**（`telemetry/audit/`）：`tool_risk`（SQL 危险词/Shell 危险命令/敏感路径/API Key 入参）、`pii_scanner`（身份证/手机/邮箱/API Key/银行卡，输入输出双向）、`safety_filter`（注入/越狱/暴力/违法/自残）；15 条默认规则存 `audit_rules` 表，`rule_loader` 以 `MAX(updated_at)` 热重载，`action` 三档 `log/warn/block`，block 经 `ctx.request_force_finish()` 真实拦截模型与工具调用；并且有清晰的**披露分层**——用户只见统一文案，`rule_name`/`matched_fragment` 只进本地 WARNING 与 Loki。
   **我们目前只有 redaction（`DataClassificationPolicy`/`RedactionService`），没有检测、没有拦截、没有规则热加载管理台。** 这是银行最关心的一块，值得作为我们中台的下一个模块。
2. **会话卡死检测**：`session.stuck` + `session.stuck_age_ms` 直方图 + `session.state(.reason)`。我们的 `WAITING_*` 有状态但没有"卡了多久"的量化。
3. **队列观测**：`queue.depth` / `enqueued` / `dequeued` / `wait_duration`。我们完全没有队列维度。
4. **Token 明细**：`cache_read` / `cache_creation` / `reasoning` / `gen_ai.usage.estimated`。其中 **`estimated` 尤其值得吸收**——它天然就是"这条 Token 数是估算的还是真值"的保真度标记，正好喂给 `45` §7.5 的三件套，不必另造字段。
   另注：他们多模态工具（视觉/音频/视频问答）不走主 LLM 路径，故有 `record_multimodal_token_usage()` 显式补记（`observability_design.md` §2.1.2）——**这个"旁路调用必须单独补记"的坑对我们接任何非 ReAct 主路径的框架都适用**，值得写进我们的接入检查单。

## 8. 对 `45` 主方案的修订

| 位置 | 修订 |
|---|---|
| §16 第 13 项 / V-4 | **关闭**：openJiuwen 语言（Python）、可注入性、遥测能力均已实证 |
| §2 双轴矩阵 | 新增子形态 **B+（非 JVM + 平台自带 OTel 埋点）**：判定要点是"平台自己是否已按 OTel GenAI 语义埋点"，它决定我们是写埋点还是写映射 |
| §9.4 | 由"先源码勘察（2-3 人日）再归线，不预估"改为"已勘察完成，归 B+，工作量见本文 §6.8" |
| §5 致命约束 | 新增 **F5（span events 绕过属性级脱敏）** 与 **F6（内容采集默认开启）**；F5 是三形态通用的盲点，Dify/LangChain 侧同样要按事件路径复查一遍 |
| §15 风险 | 新增 **R18 聚合时间性不一致**（delta vs cumulative，症状是"看板一直健康"）、**R19 attributes 列溢出**、**R20 裸标识符违反 `.token` 治理约定** |
| §14 检查单 | 增两条：目标平台内容是否写在 **span events**（而非 attributes）；目标 Counter/Histogram 的**聚合时间性与 instrument 类型**是否与我们的目录声明一致 |
| §12 PoC | 判据 P1/P2 对 openJiuwen 已由源码给出预期答案，PoC 转为**确认**而非**探索**，可提前到实施步骤 1 |

## 9. 问题处理及跟踪记录

| 编号 | 问题/冲突 | 处理 |
|---|---|---|
| OJW-001 | `45`/`44` 与 DeepSeek 均假设"非 JVM ⇒ 必须用 Python 重写埋点层"，并把它列为最大成本项 | **对 openJiuwen 不成立**。其 `jiuwenclaw/telemetry/` 已有 4,265 行 OTel GenAI 原生埋点。新增子形态 B+，本场景改为"写映射与策略"而非"写埋点" |
| OJW-002 | 我在 `45` §0.2-C1 里把"指标命中率"判为 PoC 待测项，未对任何平台给结论 | 本例可提前判定：openJiuwen 名称 + 类型 + 标签三重吻合，**命中**。同时反证 C1 的判断方式正确——命中率取决于平台对 semconv 的遵守程度，不能一刀切说"全空"（Dify 混合键）或"必命中" |
| OJW-003 | 两方文档的脱敏分析都只看 **attributes** | **双方共同盲点**：内容可以走 span events，而我们中台会把 events 一并入库（`OtlpParserService.java:503`），Collector 无任何事件级规则。列为 F5，并要求对 Dify/LangChain 复查 |
| OJW-004 | 我的 `44` §8.4 与 `45` §11.2 把"框架内容采集开关默认关"当作上游共识 | **对 openJiuwen 不成立**：`OTEL_LOG_MESSAGES` 默认 **true**。列为 F6，接入须显式关闭 |
| OJW-005 | `43`/`44`/`45` 都未讨论聚合时间性 | 实测发现 delta（我方刻意）vs CUMULATIVE（他们）冲突，且我方注释显示已知其危害。列为 R18，须在 5-8 人日内处理，不可留到运行期观察 |
| OJW-006 | `45` §14 检查单只查"投影字段截断"（会话侧 512） | 遗漏 span 侧：`spans.attributes VARCHAR(4096)` 要装 attributes+events。列为 R19 |
| OJW-007 | `45` §11 假定标识符治理已就位 | 他们导出裸 user/group/bot id，我们契约是 `.token`。列为 R20，需在 Collector 令牌化 |
| OJW-008 | 移植叙事默认"单向吸收"（他们接进我们） | §7 记四处反向吸收，其中审计检测器 + 规则热加载 + block 是银行最看重而我们缺失的能力 |
| OJW-009 | 上述效果百分比均为静态源码推断 | 明确标注须在 PoC 用真实导出数据校准后才作为承诺值；不把源码阅读当运行证据 |
| OJW-010 | 我克隆到临时目录做勘察，`rm -rf` 两次因 `Device or resource busy` 失败 | 勘察用只读副本，位于系统临时目录，不影响仓库；已记录路径待自动回收，未污染工作区 |

## 10. 审批点

需要确认：

1. 认可新增子形态 **B+**，并认可"移植 openJiuwen = 写映射与策略，不写埋点"这一定性修正。
2. **F5/F6 的决议**：JiuwenClaw 的 prompt/completion 与工具入参出参，是（a）显式关闭采集、（b）在 Collector 做事件级脱敏后保留、还是（c）改写进受治理内容通道。这决定 §6.2 第 3 项的做法与是否要新增事件级脱敏能力。
3. 认可 §5.3 时间性问题为设计期决策项（而非实施中观察），并选择分流或归一方案。
4. 认可 §7 反向吸收的优先级——尤其"审计检测器 + 规则热加载 + block 执行链"是否纳入我们中台的下一个模块。
5. 目标行是否已实际部署 JiuwenClaw（本文基于 `dev/enterprise_kub` 分支；该分支名含 enterprise_kub，若行内为其他分支或发行版，需重新比对 §2.3/§2.4 清单）。

确认后我把 §6 的七步展开成 `docs/plans/` 实施计划与 `docs/tests/` 接入验证方案（含 F5/F6/R18/R19 的负向用例），并把 §8 的修订回写进 `45`——不动生产代码。
