# openJiuwen 移植方案整合版 v2（48 ⊕ DeepSeek dev-stable 重评估）

日期：2026-09-21  
状态：待评审（本文只出规划，未动任何生产代码）  
基线：openJiuwen `dev-stable` @ `f38d72ba`（本地 `D:\GitHub\jiuwenswarm`）；我方 `D:\GitHub\mobile-ai-bank-demo`  
整合对象：`48-openJiuwen移植重估-dev-stable基线-0921.md`（我方）⊕ `docs/specs/可观测系统迁移openJiuwen-dev-stable重评估-20260921.md`（DeepSeek V4 FLASH）  
施工版下游：手机银行助手场景的可执行设计与测试已出 —— `51-手机银行助手迁移openJiuwen-观测落地总体设计-0921.md`（spec）、`52-...开发详细设计-0921.md`（代码级）、`docs/tests/observability/手机银行助手迁移openJiuwen-观测测试方案/测试用例-0921.md`；其中本文 §5.1 的"进程内脱敏 processor"方案与 R18 时间性工作量已被 `52` §0/§B4 更正下调  
后续：业务域变更为信用卡积分后，统计与工作量以 `50-信用卡积分域与openJiuwen双变更-统计可复用与工作量-0921.md` 为准（本文技术栈结论继续有效）  
取代：本文与 `45` 共同构成现行权威（`45`=跨形态通用中台要求，`49`=openJiuwen 场景）；`46`/`47`/`48` 降为过程记录

## 0. 审查结论

**1120 当前工程接入补记。** Java 高码当前以 1119 来源锁、私有制品和实际进程装载作验收身份。v0.1.17 发行结论与银行补丁候选分列。现有平台沿来源适配、标准 OTLP 摄入、冷读、授权 API 和页面投影交付。Agent Insight 的分批与迟到处理用于补足缺失的接收用例。正式指标沿受治理的独立源、事实与查询端口，业务终态沿实际执行来源。先复用已验证的同候选原件，下一笔最小余额批次及依赖顺序见[现行执行方案](../../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#java-02)。四条产品线顺序及验收入口由现行方案和包级用例管理。

### 0.1 采信 DeepSeek 的六处（我已独立验证为真，且我方 48 未识别）

| # | 其论点 | 我的验证 | 冲击 |
|---|---|---|---|
| **K1** | **三层仓库架构**：`pyproject.toml:21,23,24` 依赖 `agent-core@dev-stable`、`agent-runtime@develop`、`deepsearch@dev-stable`；**span 创建者与审计 SDK 在上游仓，本仓只有 enrichment 接线层** | ✅ 逐条核实，且**分支不同步**（core 用 dev-stable，runtime 用 develop）；`version=0.2.3` 亦确认 | 🔴 **最高**。改变"改埋点语义"的责任边界与构建可复现性 |
| **K2** | **企业版 collector 是 logs-only**，只有 `logs → otlphttp/loki` 管线，**无 traces/metrics 出口**；前台是闭源镜像 `<<OBSERVABILITY_IMAGE>>`（5274）且其引用的 `docker/observability.nginx.conf.template` 在本仓不存在 | ✅ 管线实读只有 `logs`；`docker/` 目录实测**只有 `web.nginx.conf.template`**，无 observability 版 | 🔴 **最高**。把我方角色从"替换其控制台"改写为"**补齐其缺失的那一层**" |
| **K3** | **未映射指标会以 `metricId=null` 静默入库**：准入判据是 `metricId == null && !governsCanonicalName(name)` 才丢，故 `gen_ai.client.token.usage` 的 `cache_read/cache_creation/reasoning` 子类**不被丢弃但无目录身份** | ✅ `OtlpParserService.java:709-716` + `BackendMetricCatalog.java:134-142` 逐行核实 | 🔴 高。直接推翻我方 48"skill/cache/reasoning token 是净增益"的天真判断——**它们会半治理入库** |
| **K4** | **内容属性侧也有逃逸**：我方 `transform/redact` 的 `trace_statements` **未列** `gen_ai.tool.arguments`/`result`/`definitions`/`gen_ai.context.*` | ✅ `config-demo.yaml:20-33` 实读确认 | 🔴 高。**这比"events 逃逸"更直接**：工具入参出参在属性侧就裸奔 |
| **K5** | **身份键只在 metrics 管线删，traces/logs 管线完全不删**；且 openJiuwen 双写 `user.id` + `jiuwenclaw.user.id` | ✅ `config-demo.yaml:50-56`：六条 `delete_key` 全在 `metric_statements` 下，`trace_statements` 无任何身份键语句 | 高。span 上身份键全量保留 |
| **K6** | `debug` exporter 常开、Langfuse 默认明文密钥（`pk-lf-jiuwen`/`mysecret`）、collector 版本 0.154 与我方 0.156 不一致、`ProcessRole=gateway\|agentserver` 双角色 | ✅ 均在其模板/README 中可读 | 中-高（生产化与安全基线） |

### 0.2 我方 48 独有、DeepSeek 未识别的一处（保留并强化）

**K7 · RailManager 免 fork 注入通路。** 其 §5.4（H4"由谁注入 `ai.metric.id`"）只列了三条路：上游 `agent-core` / 本仓 enrichment / 我方 collector，并建议"派生子类或配置扩展"仍需改本仓。实测还有**第四条、也是最优的一条**：

- `jiuwenswarm/agents/harness/common/plugins/rail_manager.py`：`import_extension(folder_path)` 导入任意外部目录 → `_validate_rail_file` 校验须含 `class XxxRail(DeepAgentRail|AgentRail)` → `_extract_class_name`/`_extract_priority` 反射装配 → **`hot_reload_rail()` 运行期 `await agent.register_rail(...)` / `unregister_rail(...)` 真挂载**（`:393-418`，前置 `set_agent_instance()`）。
- `extensions_dir` **按租户 workspace 解析**（企业版 `get_multi_tenant_user_workspace_dir(...) / agent/jiuwenclaw_workspace/extensions`），消费者是 `server/runtime/tenant_agent_pool.py` ⇒ **可按租户装配不同 rail**。
- 另有官方 `TelemetryProviderExtension`（`extensions/sdk/telemetry_provider.py`，其文已识别）与 `SpanRegistryProcessor`。

意义：**免改上游、免 fork 本仓、免发版即可注入治理属性与 processor，且天然支持多租户差异**。这把 H4 从"待裁决的阻塞项"降级为"部署形态选择"。

### 0.3 对 DeepSeek 的两处反驳

| # | 其论点 | 反驳 |
|---|---|---|
| **W1** | §6.4 量化表把"我方当前指标覆盖"写作 **96/96** | **不成立且违反我们自己的原则**。目录里 `status` 含 `AVAILABLE/ACTIVE/WAITING_SOURCE/WAITING_EXTERNAL/WAITING_EVALUATION/NOT_IMPLEMENTED/UNAVAILABLE`，`BackendMetricCatalog.NON_REALTIME_STATUSES` 明确把三态列为"非实时"；`InvocationRecordService` 更是全量 seed（D-1）。**基线不能写 96/96**，否则迁移后"掉到 30/96"是个假跌幅 |
| **W2** | §5.1 解法 B 的"待验证前提"仅表述为"events 语句是否支持" | 优先级排错了。实测 K4/K5 表明**属性侧缺口比事件侧更大且零技术风险**（补 `delete_key` 语句即可）。真正需要先裁决的是"**哪些键要删、哪些要哈希保留关联**"（身份键不能一删了之，否则会话回放与按用户下钻同时失效），而不是 collector 语法能否用 |

## 1. 整合后结论先行

1. **可行，可行性判为"高"，但阻塞项全部集中在合规与治理，不在采集。** openJiuwen 已是标准 OTLP 三信号生产者，核心指标命名级命中我方映射表，且有 provider 扩展点 + RailManager 两条免 fork 注入通路。
2. **我方产品定位由"替换"改为"补齐"**：企业版**根本没有 traces/metrics 后端与开源前台**（K2），我们不是来抢一个现成控制台的位置，而是来补它缺的那一层。这同时化解了 `48` N5"避免做更差的 Langfuse"的尴尬立论。
3. **开箱命中率 4/21 ≈ 19%**（我方目录分母口径为 4/96 ≈ 4.2%；**对外汇报必须声明分母**）。适配后可到 ~14/21 ≈ 67%，前提是 §4.4 的 null-ID 污染先裁决，否则"命中率"会被虚高的半入库数据掩盖。
4. **四个 P0 阻塞**：H1 内容脱敏（属性侧 K4 + 事件侧双通道）、H2 身份键策略（K5，需"删/哈希"分治）、H3 存储出口（K2，实为补齐）、H4′ `metricId=null` 准入语义（K3）。
5. **工作量基线采纳其方向化拆分并修正**：**方向 A ≈ 79-85 pd**（在其 85 上因 K7 免 fork 注入通路扣 4-6 pd），**方向 B ≈ 66 pd**，A+B ≈ **100-105 pd**。我方 `48` 的 29-48 pd **只覆盖"打通 + 映射"，未含合规收口、跨仓边界与审计语义对齐，不可作为对银行的承诺值**——这是本轮对我自己最重要的修正。
6. 值得我方吸收的设计从 `48` 的 4 项扩到 **8 项**（新增：UA/EVT 电信级审计语义、纯 ASGI 审计中间件、context token 六段分解、`validate_core_ordering` 契约断言）。

## 2. 结构性事实：三层仓库（新增，最高优先）

```
L-a 框架 SDK   openJiuwen/agent-core          @dev-stable  ← span 创建者、observability 语义
L-b 运行时底座  openJiuwen/agent-runtime      @develop     ← 审计 SDK（log_audit/bind_routing/lookup_routing）
L-c 产品应用    openJiuwen/jiuwenswarm        @dev-stable  ← 本仓：埋点富化 + 接线（telemetry/、harness/）
```

对工程的四条硬约束：

1. 任何"改 span 名/属性/kind"的诉求 → 须评估 `agent-core`，不是本仓能独立决定的。
2. 任何"改审计字段/挂点"的诉求 → 须评估 `agent-runtime`（且它跑在 `develop`，与 `dev-stable` **不同步**）。
3. **构建可复现性**：三个依赖都锁分支不锁 tag/commit ⇒ 同一份本仓代码在不同时间构建出的语义可能不同。列为我方风险 R21，并要求上游给兼容矩阵或锁 commit（其 J10，采纳）。
4. 我方 `48` 关于"他们的埋点成熟度"的评价须降级为**本仓侧成熟**；上游细节按 C 级（未验证）对待。

## 3. 五层链路可行性（采纳其 L1-L5 切分，优于一版四段）

| 层 | 可行性 | 依据 | 阻塞 |
|---|---|---|---|
| L1 埋点/采集 | **高** | 13 回调（LLM6/Tool3/Agent4）+ `INPUT_PRIORITY=-100/OUTPUT=+100` 与 core 有序共存 + `validate_core_ordering()` 自校验；40+ `gen_ai.*` 键；三信号齐；3 个有界 TTL 注册表（2048/900s）；异常全 `_best_effort` 不上抛；单 Agent 亦有根 span（`open_agent_run_span`） | `enabled` 默认 False，须显式开 |
| L2 传输 | **高** | `TelemetryProviderExtension` 官方扩展点；endpoint/protocol/headers 可配；**额外支持 `file` exporter + 离线回放脚本**（228 行两阶段）；`_install_global_provider` 处理 ProxyTracerProvider 抢注（与我方"后装 OTel"同构） | 双角色需分别配 |
| L3 存储 | **中 → 需裁决** | 本地栈=Langfuse v3（PG+CH+Redis+MinIO）；企业版=**logs-only → Loki**，traces/metrics **无出口** | **H3**：走 S2（改 collector 出口指我方 `POST /v1/{traces,metrics,logs}`） |
| L4 服务/查询 | **高** | 其侧无查询服务（`observability/src/` 已删，企业版仅 Loki 代理）；查询完全由我方 `MetricQueryPort` + `metric_fact` 提供 | **H4′** null-ID 准入语义 |
| L5 前台 UI | **高（我方上位）** | 开源侧无自研前台；企业版前台为闭源镜像且模板文件缺失 ⇒ 生态位空 | 集成方式（门户/内嵌）待定 |

我方 Collector 接管点复用 `48` 的硬约束：**外部数据只连 Collector 4317/4318，不得直连 9090**（后端只收 JSON，平台默认 protobuf ⇒ 415）。

## 4. 契约命中与合规实测（合并两边）

### 4.1 九/十一判据探针结论（采纳其探针口径，补我方两条）

`ai.metric.id`、`agent.layer`、`metric_catalog`、`metric_fact`、`tail_sampling`、`filter/drop`、`gen_ai.system_instructions`、`deployment.environment.name` = **全部 MISS 0**；`add_event`=1 文件/6 次；`CUMULATIVE`=命中；`intent` 命中 103 文件但全是自然语言语义词，**无 L0/L1/L2 分层**。

⇒ 范式差异说清楚了：**openJiuwen 是 semconv 名驱动（名字即身份），我方是目录/ID 驱动（ID 恒定、名可变）**。迁移唯一硬成本就是这条映射层，而我方 `resolveMetricId()` 本就是它。

### 4.2 指标 21 → 4

命中：`gen_ai.client.operation.duration`→RUN-005；`gen_ai.client.token.usage`+`gen_ai.token.type=input\|output`→RUN-011/012；`gen_ai.client.token.first_token_duration`→（子串 `first_token`）RUN-004。  
未命中 17 条分流：**A 直映射 4**（tool 三件套、agent duration）、**B 需新增目录 ~6**（skill 三件套、tool/skill token、token 子类）、**C 需口径裁决 5**（session 五件套）、**D 建议丢弃 2**（`jiuwenclaw.request.*` 与 RUN-002/003 重叠）。

> 修正我方 `48` 的两处：指标数 **21 不是 22**；TTFT 命中是**子串匹配**所致（我原写"名称含 first_token 会被接住"，其机制一致，但应明确它是兜底匹配而非显式登记，属脆命中）。

### 4.3 内容键三通道逃逸矩阵（合并 K4/K5 后比任一方原版都完整）

| 数据 | attribute | span event | 我方 trace 管线是否删 | 处置 |
|---|---|---|---|---|
| LLM 输入 | `gen_ai.input.messages` | `gen_ai.{role}.message` | ✅ 删属性 / ❌ 不删事件 | 补事件语句 |
| LLM 输出 | `gen_ai.output.messages` | `gen_ai.assistant.message` | ✅ / ❌ | 补事件语句 |
| **工具入参** | `gen_ai.tool.arguments` | `tool.arguments` | ❌ / ❌ | **两侧都裸** |
| **工具出参** | `gen_ai.tool.result` | `tool.result` | ❌ / ❌ | **两侧都裸** |
| **工具定义** | `gen_ai.tool.definitions` | — | ❌ | 补属性 |
| **context 六段** | `gen_ai.context.{system_prompt,user_messages,assistant_messages,tool_results,skill,tool_definitions}` | — | ❌ | 补属性 |
| 身份/租户 | `user.id`+`jiuwenclaw.user.id`、`domain.id`、`app.id`、`langfuse.session.id`、`jiuwenclaw.session.id` | — | ❌ traces 不删（仅 metrics 管线删） | **删与哈希分治**（下条） |

补充一层我方判断：现有 `delete_matching_keys(span.attributes, "(?i).*(password|secret|api[_-]?key|authorization).*")` **只匹配键名**，不扫 value ⇒ `tool.result` 里的卡号/身份证明文不受任何影响。**K4 的实际严重度高于其原文表述。**

### 4.4 身份键：不能一删了之（合并 W2）

我方 trace 详情与会话回放依赖 `session.id`/`user.id` 做关联，而开放银行场景又要求 PII 不落明文。正确解法是**分通道分策略**，而非统一删除：

- **metrics datapoint**：维持现状（删身份键，控基数）。
- **traces/logs**：把 `user.id`/`domain.id`/`app.id`/`session.id` **哈希或令牌化**（对齐我方既有 `.token` 约定与 `RedactionService.stableToken()` 同族算法），保留可关联性但不可逆；`jiuwenclaw.*` 别名三键因 `_sync_primary_alias` 是双写，**可直接删一份**。
- 会话键三并存（`langfuse.session.id`/`gen_ai.conversation.id`/`jiuwenclaw.session.id`）须定**权威键优先级**，否则后端聚合靠猜（其 J9，采纳）。

### 4.5 `metricId=null` 准入语义（H4′，采纳其 Q4 三选项并给建议）

`resolveMetricId` 返回 null 但 `governsCanonicalName()` 为真 ⇒ **不丢弃、无目录约束地落库**，与 RUN-011/012 混在同一 canonical name 下，绕开 allowed_tags、桶与 SLO 校验。  
建议采 **(a) 扩展 `resolveMetricId` 显式映射 token 子类**（为 cache_read/cache_creation/reasoning 各登记目录条目），而非 collector 归并或丢弃——理由：这三类恰是**成本归属**的关键信息，丢弃等于放弃 K 类增益；归并则把子类错误并进 input/output。同时加**准入断言**：任何入库事实必须 `metric_id IS NOT NULL`，否则 CI 红。

## 5. 落地效果差异

### 5.1 双向能力对照（合并版）

| 维度 | 我方 | openJiuwen dev-stable | 判定 |
|---|---|---|---|
| 指标身份/目录/真值治理 | 96 目录 + `ai.metric.id` + `metric_fact` + `MetricQueryPort` | 21 个名字，无 ID/目录/真值 | **我方独有**（也是 C2 贡献基础） |
| 分层建模 | `agent.layer`（本就该配置化） | 只有 `gen_ai.span.type` | 我方强，且可由我方推导补齐 |
| LLM/token/TTFT | RUN-004/005/011/012 | 同名 semconv + **token 5 类细分** | 对等偏其更细 |
| 成本归因粒度 | 模型/token | **tool 级 + skill 级 token**、context 六段 | **其更细**（A4 吸收） |
| Skill 观测 | 无（`skill_stats` 死代码 D-2） | `gen_ai.skill.*` + loaded/released 事件 | **其独有**；正好了结我方 D-2/AGT-016~019 |
| 会话等待态 | `WAITING_*`，原则"不算不造假" | **真实 in-flight task + 5min 阈值 + 30s 巡检** | **其更实**：不造假的方式是量真实状态，不是不报（A5 吸收，直击我方口径） |
| 审计 | 自研规则引擎 + 治理策略沉淀 | **UA/EVT + SUBMDL/PROC/RSPCD** 电信级字段 + 纯 ASGI 中间件 | **互补**：其字段规范成熟、我方规则引擎强；对齐后可大幅降低行业解释成本（A2/A3 吸收） |
| 脱敏 | collector 选择性删除 + 上报端 handler（但覆盖面有 K4/K5 缺口） | 应用侧全有全无开关，默认关；collector 零脱敏 | 我方更细，**但两侧都有洞** |
| 采样/降噪 | 无尾采样；有 `filter/drop_noise` | 无尾采样；**`debug` exporter 常开** | 我方强一档 |
| 前台 UI | Trace 详情 v2.0 + 落地规格 + 可运行 DEMO | 开源侧无；企业版闭源镜像且模板缺失 | **我方独有**（生态位补位，非替换） |
| 内存治理 | — | 3 个有界 TTL 注册表 + SpanRegistry | 其成熟 |
| 部署复杂度 | 单进程 | `gateway`/`agentserver` 双角色 | 其复杂一档，我方需分别配 |

### 5.2 量化预期（修正 W1 后的口径）

| 口径 | 基线（Spring AI，我方） | 迁移后 方向 A | 迁移后 方向 B |
|---|---|---|---|
| 我方目录已实现项 | **`96/96` 不成立**；须以目录 `status` 实测（含 `WAITING_*`/`NOT_IMPLEMENTED` 多态与 D-1 假数据）为准，施工前先出一份**基线真值表** | 目标：不掉出基线 | + skill/tool-token/context 六段 ≈ 净增 ~10 条 |
| 其 21 指标命中 | n/a | ~14/21 ≈ 67% | ~18/21 ≈ 86% |
| Trace 属性丰富度 | 中 | **高**（40+ `gen_ai.*`） | 高 |
| 合规 | 中高（有洞） | **低→中**（H1/H2 未收口前**不可交付**） | 高 |
| 前台 | 完整 | 完整（我方上位） | 完整 |

> 基线行必须先用一次目录盘点补齐真实数字再对外引用；在此之前任何"覆盖率升降百分比"都不构成承诺（B 级推断）。

## 6. 工作量与任务规划（整合基线）

### 6.1 与我方 `48` 的差额说明

`48` 的 29-48 pd **只覆盖"打通 + 属性映射 + 存储适配"**。缺失且必需的：跨仓边界评估、事件与属性双侧脱敏收口、身份键策略、null-ID 准入裁决、审计语义对齐、双角色与生产化。**故以方向化拆分为准，`48` 数字作废为局部子集。**

### 6.2 方向 A · 链路跑通 + 合规达标（**≈ 79-85 pd**）

| 阶段 | 内容 | pd | 出口门 |
|---|---|---|---|
| A0 | 前置验证三件：① collector 对 span **events 内部属性**的语句支持实测；② `TelemetryProviderExtension` 注入自定义 provider 实测；③ collector 0.154↔0.156 语法核对。**新增第④件**：`RailManager.import_extension` + `agent.register_rail` 在目标版本可挂载并热重载实测（K7 的唯一未验证环节） | 6-8 | ①②③④通过才继续 |
| A1 | 环境与三信号链路（起栈 → 改 collector 出口 → 我方 `POST /v1/*` 落库） | 8 | 三信号端到端 |
| A2 | 契约属性注入：**静态**（`agent.layer`/`deployment.environment.name`/`service.version`）走 collector `resource` upsert；**动态**（`ai.metric.id`/派生 intent）走**外部 rail（K7，免 fork）** | 5-7（其 10，因 K7 扣减） | span 侧 `ai.metric.id` 覆盖 ≥95% |
| A3 | 指标映射扩充 + **§4.5 准入裁决落地** + 入库断言 | 12 | 不再产生 null-ID 记录 |
| A4 | **合规收口 H1**：属性侧补 4 组键（tool.arguments/result/definitions/context.*）、事件侧补语句、旁路验证（故意注入敏感串，断言三通道均无泄漏） | 16 | **零泄漏全绿，否则禁止交付** |
| A5 | **合规收口 H2**：traces/logs 身份键**哈希而非删除**、别名三键去一、会话权威键优先级 | 8 | 租户隔离 + 下钻能力均通过 |
| A6 | 会话五件套口径与 `WAITING_*` 融合裁决 + 实现 | 10 | 与"不造假"一致 |
| A7 | 审计语义对齐（UA/EVT↔我方审计事件映射；`http_audit` 中间件复用评估） | 8 | 其事件可被我方规则引擎消费 |
| A8 | 生产化：移除 `debug` exporter、默认密钥替换、双角色配置、`enabled` 显式、collector 版本统一 | 7 | 配置审查通过 |
| | **合计** | **79-85** | |

### 6.3 方向 B · 业务可观测对等（≈ 66 pd）

B1 目录扩充（skill/tool-token/context 六段/agent duration，含 7 族归属、allowed_tags、桶、SLO）18；B2 `metric_fact` 落库扩展与 `MetricQueryPort` 适配 14；B3 Trace 详情映射（skill 时间线、context 分解可视化）12；B4 会话/业务事件模型对齐 10；B5 用 `session.stuck` 等补 SLO/告警 6；B6 回归与文档回填 6。

### 6.4 关键路径与并行

- **硬关键路径 = 合规链**：`A0 → A1 → A4 → A5`。H1/H2 不收口，**不可交付**（优先级高于任何指标覆盖提升）。
- A3（映射）与 A4（脱敏）无依赖，可分两人并行；**B1 不依赖 A0 结论，可与 A3/A6 并行**。
- 建议节奏：A0-A1-A4-A5 先行（合规达标）→ 并行推 B1-B3。

## 7. 双向清单（合并去重）

### 7.1 建议 openJiuwen 补齐（P0 六 / P1 四 / P2 二，采纳其分级）

**P0**：J1 企业版补 traces/metrics 出口模板（最刚性）；J2 指标身份与目录治理（`ai.metric.id` 等价约定）；J3 collector 脱敏示例 + 文档明确"events 也是内容通道"；J4 脱敏从全有全无改分级/可注入 redactor；J5 尾部采样模板；J6 `debug` exporter 默认关。  
**P1**：J7 `agent.layer` 分层语义（其只有 `gen_ai.span.type`）；J8 身份键双写的单键开关与意图说明；J9 会话权威键；J10 **三上游仓锁 tag/commit 或给兼容矩阵**。  
**P2**：J11 闭源前台至少给**稳定查询 API 契约**；J12 发布审计挂点表（SUBMDL×PROC×触发条件）。

**我方追加三条**（其未提，来自我方既有资产）：J13 **OTLP 出站持久化队列/失败重放**（其 `telemetry/` 内 `outbox|retry|disk queue` 零命中，仍是 fire-and-forget Batch，与我方会话 Outbox 可靠性不对等）；J14 内容统一走 attributes 或 events **单路径**（§4.3 双写是逃逸根因）；J15 `attribute_value_max_length=10240` 与下游存储列宽的关系写进文档（我方 `spans.attributes VARCHAR(4096)` 实测会溢出）。

### 7.2 我方可提交/合入（先文档后代码，从缺口最硬处切入）

**P0**：C1 collector 脱敏与降噪套件（含事件侧扩展后的版本）——直击 J3，其两份模板零脱敏，阻力最小；C2 指标目录与真值治理**规范**（附"semconv 名 ↔ 目录 ID"映射样例，用其 21 条做样例，**不直接灌 96 条**）；C3 审计规则引擎以 **consumer 形态**对接其 UA/EVT；C4 尾部采样模板。  
**P1**：C5 Trace 详情 UI 规格以设计规范形态（补 J11）；**C6 事务 Outbox 可靠投递**（补 J13，我方 967 行已验证资产，仍是最高单项价值）；C7 结构化脱敏参考实现（补 J4，我方 `RedactionService` 的掩码 + DROP 默认白名单）；C8 `validate_core_ordering` 式契约断言回归套件。  
**P2**：C9 联合定义 Agent 可观测语义扩展（`ai.metric.id`/`agent.layer`/审计挂点，**提案 + 最小实现起步**）；C10 企业级 traces/metrics 后端参考实现（需评估商业边界）；C11 会话状态口径白皮书；C12 安全指标审核方法论。

**纪律**：① 先文档后代码，避免"一方标准灌给社区"观感；② **C9 涉及 `agent-core`/`agent-runtime`，须先与上游维护者对齐，不可只提给 `jiuwenswarm`**（三层架构的直接推论）；③ 提交前"去业务化"裁剪——剥离银行业务口径、`mbank_*`、中文产品命名、demo seed、`InvocationRecordService`（D-1 全假）、`skill_stats` 死代码；④ **许可证与外发合规须签字**（其 Apache-2.0 in，我方治理资产外发非工程决定）；⑤ 呈现层整体不提（他们有 Langfuse 生态位，且我方前端与其技术选型不对齐）。

## 8. 风险登记（合并去重，新增五条）

| # | 风险 | 等级 | 缓解 |
|---|---|---|---|
| R21 | **三上游仓锁分支不锁 commit，构建不可复现**（core@dev-stable / runtime@develop 不同步） | 高 | 我方侧锁 commit + 适配层隔离；提 J10 |
| R22 | **`tool.result` 内容级裸奔**：现有 `delete_matching_keys` 只匹配键名，不扫 value | 高 | A4 加 value 级扫描/旁路用例 |
| R23 | null-ID 静默入库污染 canonical name 与 SLO | 高 | §4.5 裁决 + 入库断言 |
| R24 | 身份键一删了之 → 会话回放与按用户/租户下钻同时失效 | 中 | §4.4 哈希分治 |
| R25 | RailManager 挂载能力在目标版本不可用（A0-④ 未过） | 中 | 退回 provider 扩展注入 processor（其解法 C），H4′ 仍可解，仅代价升高 |
| R1-R12 | 其登记册 R1-R12 全量采纳（collector events 语句不支持、上游返工、合规漏项、扩展点误用、双角色漏配、debug 泄漏、默认密钥、版本差异、多 provider 冲突、目录裁剪） | — | 见其 §11，已并入 |

## 9. 待确认（合并去重，Q 系列为拍板项）

| # | 问题 | 建议 |
|---|---|---|
| Q1 | **存储/出口形态**：正式走 S2（我方接管 collector 出口）？demo 期是否允许 Langfuse 并存？是否长期双后端？ | 正式 S2；demo 允许 Langfuse 自验；不长期双后端 |
| Q2 | `ai.metric.id`/`intent` 注入责任方（四选一：上游 core / 本仓 enrichment / 我方 collector / **外部 rail（K7）**） | **静态走 collector，动态走外部 rail**，长期推 J2 |
| Q3 | 会话五件套采纳口径 | 全采纳（其 A5 与我方"不造假"原则相容） |
| Q4 | token 子类 null-ID 处置 | 扩 `resolveMetricId` 显式映射 + 入库断言 |
| Q5 | 多系统隔离键：`service.name` / `app.id` / 独立实例 | `app.id`+`domain.id` 为主键，`service.name` 为辅（呼应 `45` §6） |
| Q6 | H1 解法 | **B（collector 双侧补齐）为主，C（provider 扩展）用于"内容不得离开进程"的场景，A 仅作过渡** |
| Q7 | 是否启动社区贡献，从哪项起步 | 从 **C1** 单点起步 |
| Q8 | 上游版本策略 | 要求锁 commit/tag 或建兼容矩阵 |
| Q9 | A/B 是否并行 | A 合规链先行，B1-B3 并行 |
| **Q10（新）** | **`agent.layer` 与"图运行视图"是否降级接受**（其无图拓扑，仅 `gen_ai.span.type`=agent/model/tool） | 按层推导（`span.type`→layer），图视图 `NOT_IMPLEMENTED`，不硬造拓扑 |
| **Q11（新）** | **基线真值表**：对外引用覆盖率前，是否先做一次我方目录 `status` 实盘以替掉"96/96" | 必须先做（W1） |
| **Q12（新）** | 目标行实际用的是**开源 jiuwenswarm 还是企业版发行**（企业版前台是闭源镜像，能力边界不同） | 施工前现场确认，影响 L3/L5 判断 |

## 10. 问题处理及跟踪记录

| 编号 | 问题 | 处理 |
|---|---|---|
| INT-001 | 同主题在 4 小时内出现两份 dev-stable 评估（我方 48、DeepSeek 1202 行），继续并行必然口径打架 | 合并为本文；`46/47/48` 标注为过程记录 |
| INT-002 | 我方 `48` 把 openJiuwen 当单仓分析，未读 `pyproject.toml` 的依赖声明 | **重大漏项认领**：三层仓库架构（K1）与其影响（跨仓改动、构建不可复现 R21）采纳，并把"上游细节"证据等级降为 C |
| INT-003 | 我方 `48` 只看了 `deploy/observability/`（本地 Langfuse 栈），未看 `deploy/enterprise/` | **重大漏项认领**：企业版 logs-only（K2）采纳，并据此把产品定位从"替换控制台"改为"补齐 traces/metrics 后端" |
| INT-004 | 我方 `48` 称 skill/cache/reasoning token 为"净增益" | **修正**：在 §4.5 准入未裁决前，它们会以 null-ID 半治理入库（K3）。增益成立但须先收准入 |
| INT-005 | 我方 `48` 的 29-48 pd | **作废为承诺值**，降级为"打通+映射"子集；采用方向 A 79-85 / B 66 / A+B 100-105 |
| INT-006 | 我方 `48` 写"22 个 MetricSpec" | 更正为 **21**（脚本化计数） |
| INT-007 | DeepSeek 未识别 RailManager，其 H4 只给三条注入路 | 保留我方 K7 为第四路并**建议为主路**；A2 由 10 pd 降至 5-7 pd；A0 增第④项验证 |
| INT-008 | DeepSeek §6.4 以"我方 96/96"为基线 | 反驳（W1）：目录含多态状态与 D-1 假数据，基线须先实盘，否则"掉到 30"是假跌幅 |
| INT-009 | DeepSeek §5.1 把"collector 能否处理 events"列为第一技术门 | 反驳（W2）：属性侧 K4/K5 缺口更大且零技术风险；第一门应是"删 vs 哈希"的策略裁决（§4.4） |
| INT-010 | 双方都未把"OTLP 出站无持久化队列"列为对方缺口（我方此前只在自己文档里提） | 合并为 J13，并保留为 C6 最高价值贡献 |
| INT-011 | 本地副本分支已从 `dev/enterprise_kub` 切至 `dev-stable`，旧快照需回溯 | `git checkout dev/enterprise_kub` 可回；两份文档均已标 HEAD 绑定；施工期一切映射以 `attributes.py`/`METRIC_SPECS` **常量名**为准，不以行号为准（`48` N6 纪律延续） |

## 11. 审批点

1. 认可本文取代 `48` 成为 openJiuwen 场景现行结论，并认可 §0.1 六处采信、§0.2 一处保留、§0.3 两处反驳。
2. 认可**工作量基线改为方向 A 79-85 pd / B 66 pd**（我方 `48` 的 29-48 作废为子集）——这是本轮对我自己最重要的修正。
3. 认可 **A 的硬关键路径是合规链 A0→A1→A4→A5**，H1/H2 未收口不得进入交付，指标覆盖让位于此。
4. 认可 §7 双向清单作为一份**成对提案**推进（不单向索取/单向贡献），且 C9 类须先对齐 `agent-core`/`agent-runtime`。
5. 回答 Q1-Q12，其中**Q1（存储出口）、Q6（H1 解法）、Q12（目标行是开源还是企业版发行）** 三项直接阻塞 A0 范围。

确认后我把 A0-A8 / B1-B6 展开为 `docs/plans/` 实施计划与 `docs/tests/` 方案（含 §4.3 三通道敏感串旁路矩阵、§4.5 null-ID 准入断言、A0 四项验证），并回填 `45` 的阶段表——不动生产代码。
