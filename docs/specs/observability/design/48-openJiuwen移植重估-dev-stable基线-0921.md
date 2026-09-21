# openJiuwen 移植重估：以 dev-stable 分支为基线（作废并替代 46/47 的事实层）

日期：2026-09-21  
状态：待评审（本文只出规划，未动任何生产代码）  
🔴 **已被 `49-openJiuwen移植方案整合版-v2-0921.md` 取代**（与 DeepSeek dev-stable 重评估整合）：本文有四处需修正——未识别**三层仓库架构**（span 创建者与审计 SDK 在上游 `agent-core`/`agent-runtime`）、未识别**企业版 collector 是 logs-only**（traces/metrics 无出口）、MetricSpec 应为 **21 非 22**、**29-48 人日不可作为承诺值**（未含合规收口与跨仓边界）。保留作过程记录  
基线分支：**`dev-stable`**，HEAD `f38d72ba`（!6750 merge kv_cache_0815），本地 `D:\GitHub\jiuwenswarm`  
取代关系：**`46`/`47` 的全部事实绑定 `dev/enterprise_kub`（HEAD `ea98feca`），分支间改动较大，其事实层自本文起作废**；`46`/`47` 保留作过程记录与分析框架来源，`45`（通用中台要求）不受影响  
方法：换分支后逐条重验 `46`/`47` 引用的每一个事实，不做"换个分支名沿用旧结论"的处理

## 1. 结论先行

1. **dev-stable 对移植是重大利好，方案从"有条件成立"变为"直接成立"。** `47` §1 认定的"唯一卡点——rail 装配点硬编码，需要一个小上游 PR"已经不存在：他们有完整的 **RailManager 插件机制**（导入外部 rail 目录、启停、热重载、配置持久化）。**T1 任务整体取消，fork 兜底路径（方案二′）也不再需要。**
2. **内容采集从"只在 span events"变为"attributes + events 双路径"，并新增 `OTEL_REDACT_PROMPTS` / `OTEL_REDACT_COMPLETIONS` 开关。** 这同时改变两个致命约束的性质：走 attributes 的内容会**被我们既有 Collector 规则剥离**（F2 方向，看不到内容），走 events 的内容仍**绕过脱敏**（F5 方向，明文入库）⇒ **两条路径要分别处置，不能再用一条规则概括**。
3. **但默认值对我们更危险**：`log_messages=True`、`redact_prompts=False`、`redact_completions=False` —— **开箱即明文采集且不脱敏**。F6 不仅成立，还要加重：他们有开关，但开关默认是关的。
4. **`attribute_value_max_length` 默认 10240**，而我们 `spans.attributes` 列是 `VARCHAR(4096)` 且要塞 attributes + events ⇒ `47` S1 从"边界情况会溢出"升级为"**只要开内容采集就几乎必然溢出**"。这是本次重估里最硬的新增风险。
5. **他们的观测后端换成了 Langfuse 3 全家桶**（web/worker/PostgreSQL/ClickHouse/Redis/MinIO），collector 出口指向 `http://langfuse-web:3000/api/public/otel`，原 `enterprise_kub` 上那个 623 行自研 FastAPI 控制台**不在本分支**；Tempo/Loki 也从 compose 中消失。⇒ `46` §2.1"他们控制台是薄壳、我们呈现层是互补价值"的论证**需要重写**：我们呈现层的对手从"一个反向代理壳"变成"成熟开源 LLM 观测平台"。
6. **可靠性短板未变**：`telemetry/` 内 grep `outbox|retry|persistent exporter|disk queue|sqlite` **零命中**，`turn_id` 也不存在。⇒ `45` §7 反向吸收清单第 1 项（Outbox 持久投递）与 §6 第 5 项（轮次标识）**仍然有效且未被动过**。
7. **指标面显著扩张且对我们更友好**：22 个 `MetricSpec` 声明式登记，新增 **`gen_ai.skill.*`（调用数/耗时/错误）与 `gen_ai.tool.token.usage` / `gen_ai.skill.token.usage`、`gen_ai.client.token.first_token_duration`**。其中 skill 一族正是我们目录 AGT-016~019 长期 `WAITING_SOURCE`、`skill_stats` 表被注释成死代码（D-2）所缺的数据源；TTFT 指标名含 `first_token`，会被我们 `isFirstTokenLatency()` 模糊匹配接住 → **RUN-004 命中，且这次是指标层命中，不再依赖 events 读取**。
8. 他们自己的成熟度在涨：telemetry 19 文件 / 7,008 行（旧 26/4,265，重构为 `enrichment/` 2,971 行 + 扁平模块），**telemetry 单测从 4,719 行涨到 10,399 行**。

## 2. 分支差异：哪些旧结论要作废

| # | `enterprise_kub`（46/47 的结论） | `dev-stable` 实测 | 影响 |
|---|---|---|---|
| D1 | 包名 `jiuwenclaw/`，顶层有独立 `observability/` 控制台（FastAPI 623 行 + React 2,867 行 + 设计文档 532 行） | 包改名为 **`jiuwenswarm/`**（1,299 py / 450,354 行）；顶层 `observability/` **不存在**；改为 `deploy/observability/` 的 **Langfuse 3 compose 栈** | 46/47 全部路径引用失效；呈现层互补性论证需重写 |
| D2 | `jiuwenclaw/telemetry/instrumentors/telemetry_rail.py` 承载埋点；`_build_telemetry_rail()` 硬编码装配 ⇒ **需上游 PR** | `instrumentors/` 目录取消 → `telemetry/enrichment/{callbacks,messages,skills,tokens}.py` + `telemetry/runtime.py`；**新增 `agents/harness/common/plugins/rail_manager.py`：`import_extension` / `toggle_extension` / `hot_reload_rail` / `list_extensions` / `_extract_priority`** | 🔴 **`47` §1 的核心卡点消失，T1 取消，方案二′ 删除** |
| D3 | 内容只写 `span.add_event`（`gen_ai.user.message` 等），⇒ F5：绕过我们 attributes 级脱敏 | **双路径**：attributes `gen_ai.input.messages` / `gen_ai.output.messages`（`callbacks.py:1221,1443,710`）+ 仍有 6 处 `add_event`；新增 metadata 键 `gen_ai.input.messages.count` / `.total_length` | F2 与 F5 **同时存在但作用在不同路径**，需分路处置（§3.3） |
| D4 | `log_messages=True` 无配套脱敏开关 | 新增 `OTEL_REDACT_PROMPTS` / `OTEL_REDACT_COMPLETIONS`，默认 **False**；实现是 `"[REDACTED]" if redact else str(query)` 整体替换 | F6 加重（默认不脱敏）；但**他们已有开关 ⇒ `47` §6 建议 2 部分已被实现**，我们该提的是"掩码质量"而非"有无开关"（§5） |
| D5 | 20 个 `create_*` 直写 instrument | **22 个 `MetricSpec` 声明式注册表**（含 type/unit/description），新增 skill 与 per-tool/per-skill token、`gen_ai.client.token.first_token_duration`(histogram,"s") | 指标命中面扩大；**TTFT 改为指标层命中**（`isFirstTokenLatency` 匹配 `first_token`）→ 47 §8 的"TTFT 取不出"更正被本分支部分推翻 |
| D6 | `provider.py` 里 `service.version` 硬编 `"0.1.5"`（R-OJW-2） | 改为 `_package_version()`（`provider.py:178`） | **R-OJW-2 关闭** |
| D7 | 时间性 CUMULATIVE 硬编（Counter/UpDownCounter） | 仍是硬编 `_CUMULATIVE_TEMPORALITY`，且**新增 Histogram 也 CUMULATIVE**（`provider.py:36-42`） | R18 仍在且扩大（delta↔cumulative 双边差异更多） |
| D8 | 无属性长度约束 ⇒ R19（4096 列溢出）为边界风险 | `attribute_value_max_length=10240`、`max_attributes=128` | 🔴 R19 升级为**必然**：单属性可达 10 KiB > 我们整列 4096 |
| D9 | HITL 用 `_last_agent_span` 回退防 trace 裂变 | 新增专门的 **`AgentTraceBindingRail(DeepAgentRail)`（626 行）**，"Restore the request span context inside the long-lived agent supervisor task" + `trace_bindings.resolve_session` | 上下文传播这一故障类他们已系统性处理；**`47` §1 证据更强**，接入时我们不该重复造，只需验 |
| D10 | 裸 `jiuwenclaw.user.id`（R20） | 仍裸，且新增标准键 **`user.id` / `domain.id` / `app.id`**（`attributes.py:48-50`）+ `jiuwenclaw.domain.id`/`app.id` | R20 仍在；但 `app.id`/`domain.id` 是**天然的租户键**，`45` §6 多系统隔离可直接用，不必只靠 `service.name` |
| D11 | 无 outbox / 无 turn id | grep `outbox\|retry\|persistent exporter\|disk queue\|sqlite` 零命中；`turn_id` 无 | §5 反向吸收第 1 项与 §4 建议 5 **保持有效** |
| D12 | rail 子类 7 个 | rail 生态显著扩大：`AgentTraceBindingRail`、`PlanApprovalRail`、`CodingArtifactPostProcessRail`、`A2AOutboundToolkitRail`、`ContextOverflowRecoveryRail`、`DeepResearchExecutionRail`、`AvatarPromptRail`… 且 `rail_manager` 会校验并热加载外部文件 | 我们提交 rail 形态的治理组件**有现成承载机制**（§5） |

## 3. 四段链路可行性（dev-stable 重判）

### 3.1 埋点/采集 —— ✅ 比对旧分支更强，且我们几乎不需补

22 指标 + 64 属性常量 + 6 处 events，覆盖 agent/LLM/tool/skill/session/queue 六类。`gen_ai.client.token.usage`（counter）+ `gen_ai.token.type`（`enrichment/callbacks.py:853-866`）**依旧存在 ⇒ `46` §3.1 的三重精确命中结论在本分支继续成立**。TTFT 另有指标与 `gen_ai.streaming.first_token` 属性双入口。skill 一族可直接点亮我们 AGT-016~019。

### 3.2 传输 —— ✅ 同旧结论，但对手变了

OTLP gRPC/HTTP 双 exporter、per-signal endpoint 与 headers 齐备（可带我方 `OBS_INGEST_TOKEN`），`OTEL_SAMPLE_RATE` 默认 **1.0**（比 Dify 的 0.1 友好，无需纠正）。约束不变：**只连 Collector 4317/4318，不得直连 9090**。
新增事实：他们自带 collector 0.154.0 与 Langfuse 出口 ⇒ 目标环境**可能已经有一套 collector 和一个 Langfuse**。接入前必须问清"我们的 Collector 接在谁的后面"，否则会出现双 collector 重复采样或出口抢占（新风险 N4）。

### 3.3 存储 —— 🔴 由"三项必改"变为"三项必改且 S1 升级为阻断"

| # | 问题 | 新证据 | 等级变化 |
|---|---|---|---|
| **S1** | `spans.attributes VARCHAR(4096)` 装 attributes+events；现在单个属性值上限就是 **10,240** | `config.py:34-35` ↔ `schema.sql:79` | 🟠→🔴 **开内容采集即近乎必然溢出**，须先于接入完成 |
| **S2** | 时间性 CUMULATIVE vs 我们刻意 delta | `provider.py:36-42`（含 Histogram） | 范围扩大，处置不变（按来源分流 + 新鲜度双条件） |
| **S3** | 裸 ID vs 我们 `.token` 约定 | `attributes.py:48-58` 新增 `user.id`/`domain.id`/`app.id` 仍裸 | 不变，但租户维度可直接复用 |
| **S4（新）** | 内容双路径：attributes 被我们剥离、events 绕过剥离 | `callbacks.py:710/1221/1443` vs `callbacks.py:716/1009/1091/1532/1756/1763` | 新增：**F2 与 F5 必须分路处置** |

### 3.4 呈现 —— 🟡 比旧分支乐观，但对手变强

- 会话/轮次：`AgentTraceBindingRail` + `trace_bindings.resolve_session` + `session.state(.reason)`/`stuck`/`stuck_age_ms`，会话侧重建条件比旧分支好；**仍无 turn id** ⇒ 轮次仍需我们侧推导或走我们自己的 rail。
- Skill 视图：我们 `skill_stats` 死代码（D-2）第一次有了真实数据源，可顺手了结。
- 图拓扑：仍是 ReAct/supervisor 模型，**无图定义导出** ⇒ 图运行视图照旧降级为 waterfall + `jiuwenclaw.iteration`。
- **新变量**：他们自带 Langfuse 3（trace/session/score/成本，且社区成熟）。我们的呈现层差异化必须重新定位到 **Langfuse 不做的部分**：指标目录治理与发布闸门、SLO/告警、业务漏斗与满意度事实、AI 洞察、多系统租户与保真度标注、RBAC。这条要在 `45` §6 里明确，否则会出现"我们做一个更差的 Langfuse"的质疑。

## 4. 落地效果差异（更新后的方案表）

| | 方案一 纯旁路 | **方案二 带扩展（推荐）** | ~~方案二′ fork~~ |
|---|---|---|---|
| 前置上游 PR | 不需要 | **不再需要（RailManager 已具备）** | 作废 |
| `ai.metric.id` | 无，靠名称映射 + 注入 | **rail 无损写** | — |
| TTFT | ✅ 指标层命中（D5）；属性/事件路径需映射 | ✅ rail 落 `llm.first_token_time` | — |
| 内容 | attributes 被剥、events 绕过（两半都错） | processor/attributes 掩码后写；events 丢或改写 | — |
| 会话 | 拉取/推导（无 turn id） | **rail 直推 SessionEvent + 自造 turn id** | — |
| 保真度 | 88-96%（较旧分支上调，因 TTFT/指标命中改善） | **96-100%** | — |
| 人日 | 33-54 | **29-48** | — |

不可恢复项仍为三条：**意图质量族**（有 `gen_ai.decision.type` / `.tool_names` / `.tool_count` 可作弱代理，比旧分支改善，但仍非枚举 intent）、**图拓扑视图**、**满意度/业务漏斗**（无原生事实）。

## 5. 任务规划更新

| # | 任务 | 变化 | 人日 |
|---|---|---|---|
| ~~T1~~ | ~~上游 PR：rail 注册口~~ | **删除**（D2） | -2~-4 |
| T0 | PoC 校准（判据不变，另加 N4：现场是否已有 collector/Langfuse 及其拓扑） | 扩一项 | 2-3 |
| T2 | 治理 rail（经 `RailManager.import_extension` 交付，含 `ai.metric.id`/`layer`/turn id/SessionEvent） | 交付方式改变，**无需上游接受任何东西** | 8-12 |
| T3 | provider 扩展 processor：内容分级处置（attributes 掩码保留 / events 丢弃或改写）、`.token` 令牌化 | F5/F6 双路径处置范围扩大 | 6-9 |
| T4 | Collector `config-jiuwenclaw.yaml`：别名 + `service.name`/`app.id` 真值 + 白名单补 `gen_ai.*` 非内容键 + **撤 upsert demo** | 同旧 | 3-5 |
| **T5** | 存储：**S1 升为接入前置**（events 拆列/扩列 + PayloadStore 化）、S2 时间性、S4 双路径 | 由"不阻塞开工"改为"**阻塞**" | 7-11 |
| T6 | 视图：layer 配置化、图视图降级标注、**Langfuse 并存的职责划分** | 加一项职责边界结论 | 4-6 |
| T7 | 目录登记：新增 skill/tool-token/TTFT 指标族入库，了结 D-2 `skill_stats` 死代码 | 范围扩大 | 6-9 |
| T8 | 验收对账：对手从 Tempo/Loki 改为 **Langfuse**（trace 数、Token 总量、耗时分布三方对齐） | 对账对象改变 | 4-6 |
| | **合计** | | **约 29-48 人日** |

关键路径变为 **T0 → T5(S1) → T2/T3 → T8**；T1 出关键路径。方案二的可复制性不再依赖上游意愿，这是本轮最实质的改变。

## 6. 建议他们补齐（相对 `47` §6 的增删）

已实现、从清单移除：**rail 注册/热加载**（D2）、**内容采集开关**（D4，但默认值需改）、**动态 service.version**（D6）、**TTFT 指标**（D5）、**skill 指标**（D11 附带）。

仍建议，且新增三条：

1. `log_messages` / `redact_prompts` / `redact_completions` 的**默认值改为采集即脱敏**（金融场景应 fail-safe）。
2. **redaction 从整体替换升级为结构化掩码**（保留末四位/前三分等可核对信息）——正是我们 `RedactionService` 的成熟做法，见 §7。
3. 内容**统一走 attributes、废弃 events 内容路径**（或反之），一条路径我们才能对齐一处脱敏（S4）。
4. `attribute_value_max_length` 与下游存储列宽的关系**写进文档**（否则接入方按 4096 建表就会踩坑）。
5. 图/子 agent 拓扑导出（`jiuwenclaw.agent.parent` 已有父子，缺定义）。
6. 轮次显式 `turn.id`。
7. 时间性可配（D7）。
8. OTLP 持久化出站队列（D11，最高价值）。
9. `intent`/路由枚举一等公民。
10. **新增**：`deploy/observability` 与外部既有 collector/Langfuse 并存时的**去重与抢占规则**（谁 export、导几份），否则双栈环境重复上报。
11. **新增**：租户键收敛——`user.id`/`domain.id`/`app.id` 与 `jiuwenclaw.user.id`/`domain.id`/`app.id` **现在两套并存**，建议定一套。

## 7. 我们适合提交社区的清单（更新）

优先级不变的四项在 dev-stable 上**都有了承载机制**（`RailManager` + `TelemetryProviderExtension` + `extensions/sdk/BaseExtension`，`registry.py:76,131`）：

1. **事务 Outbox 持久投递**（D11 确认仍缺，最高价值）——以 provider 扩展形态提交。
2. **结构化脱敏**（`RedactionService` 的 PHONE/LONG_IDENTIFIER/SECRET 掩码 + DROP 默认白名单 + `.*prompt.*` deny 族）——直接补 D4 的"整体替换"短板，是最容易被接受的一个 PR。
3. **指标目录治理链**（Validator/ReleaseGate/Diff/`MetricCompatibilityGuard`）——他们已有 `MetricSpec` 声明表，**是往"目录化"再走一步的天然接口**：加 `catalog_id`、SLO、维度白名单、实现状态字段即可。这条在 dev-stable 上比旧分支更容易落地。
4. **`MetricDataStatus` 与"缺数不得显示为 0"** 的保真度语义。
5. `ai.metric.id`/`ai.span.kind` 显式归属约定。
6. 时间性与重启纪律的运维知识。
7. 租户/多目录模型（可借 D10 的双套键收敛一并提）。
8. 传输感知的首次可见耗时口径。

**新增一条判断**：呈现层不要提——他们有 Langfuse，我们提 React 控制台既不对齐也无胜算；**该提的是语义与治理，不是 UI**。

## 8. 风险登记增补

| # | 风险 | 说明 | 处置 |
|---|---|---|---|
| **N4** | 目标环境已有 collector + Langfuse | 双 collector 重复采样、双出口抢占、口径不一致 | T0 现场勘察；我们的治理只加一级 pipeline，不改他们的采集链路 |
| **N5** | 与 Langfuse 的定位重叠 | 被质疑"重复建设" | §3.4 职责划分 + 目录治理/告警/漏斗/RBAC 为差异化立论 |
| **N6** | 分支仍在快速演进（两分支包名与目录结构整体不同） | 46/47 这种"按分支写死行号"的文档半衰期极短 | 本文与 `46` 均在头部标注 HEAD 绑定；接入侧一切映射以 **`MetricSpec`/`attributes.py` 常量名**为准，不以行号为准 |
| R18 | 时间性（扩大：Histogram 也 CUMULATIVE） | 同旧 | T5 |
| R19 | 🔴 升级为必然 | 10240 vs 4096 | T5 前置 |
| R20 | 裸 ID + 双套键 | `user.id` 与 `jiuwenclaw.user.id` 并存 | T3/T4 |

## 9. 问题处理及跟踪记录

| 编号 | 问题 | 处理 |
|---|---|---|
| OJW3-001 | 我按 `dev/enterprise_kub` 出的结论被当作通用结论使用 | 用户指出最新分支为 `dev-stable`；逐条重验后确认 **12 处事实变动（D1-D12）**，`46`/`47` 事实层作废，本文成为 openJiuwen 主题的事实基线 |
| OJW3-002 | `47` §1 把"rail 装配硬编码、需上游 PR"当作方案二的唯一卡点并据此设了决策门 G1 | **已被 dev-stable 推翻**：RailManager 提供导入/启停/热加载。G1 决策门取消，T1 删除，方案二′ 作废 |
| OJW3-003 | `47` §8 我刚更正过"TTFT 取不出（events 只写不读）" | 本分支**部分反转**：TTFT 已有指标 `gen_ai.client.token.first_token_duration` 且名含 `first_token` → 指标层命中。教训：这条结论同样是分支局部的 |
| OJW3-004 | `46` §2.1 以"他们控制台只有 623 行薄壳"论证我们呈现层的互补价值 | dev-stable 该控制台已不存在，取而代之是 **Langfuse 3 全栈** ⇒ 论证作废，改为"与 Langfuse 差异化分工"（N5） |
| OJW3-005 | `47` §6 建议他们"把内容采集做分级开关" | 他们**已经做了**（`OTEL_REDACT_*`），只是默认 False 且掩码粗糙 ⇒ 建议项从"有没有"降级为"默认值与质量"，避免提一个上游已在做的需求 |
| OJW3-006 | 全仓 py 计数被 `.doc_project_maintainer/` 下的目录型同名条目污染（`cat` 报 "Is a directory"，一度得出 2,107 文件 / 738,285 行） | 改用 `-type f` 并以主包为口径：`jiuwenswarm/` 1,299 文件 / 450,354 行；报告只用主包口径 |
| OJW3-007 | `service.version` 硬编曾是风险 R-OJW-2 | dev-stable 已改 `_package_version()`，**关闭**该风险 |

## 10. 审批点

需要你确认：

1. **以本文为 openJiuwen 主题的事实基线**，`46`/`47` 降为 `enterprise_kub` 快照留档（我会在两份头部加指针）。
2. 方案二（29-48 人日）取代 `47` §5 成为推荐路线，且**不再有决策门 G1**——因为不再需要上游接受任何东西。
3. **T5-S1（存储列宽/事件拆分）列为接入前置**，不再与其他存储项同批：10,240 vs 4,096 是硬冲突。
4. **与 Langfuse 的分工边界**：是否接受"我们只做目录治理/告警/漏斗/满意度/RBAC/多系统，trace 深看可留 Langfuse"这一收敛，或坚持全量替代（影响 T6 与 N5）。
5. 目标行现场是否**已有 collector 与 Langfuse**（N4）——这决定我们是新增一级 pipeline 还是替换出口。

确认后我把 §5 的 T0-T8 展开为 `docs/plans/` 实施计划与 `docs/tests/` 三方对账（我们中台 / 他们 Langfuse / 直连数据）验证方案，并把 §9 的失效结论回写成 `46`/`47` 的头部指针——不动生产代码。
