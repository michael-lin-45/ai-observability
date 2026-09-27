# 59 · openJiuwen 适配增量 · 验证载体与低码跟踪

> **`62`~`66` 已退休（2026-09-27）**：本文引用的 openJiuwen 取证细节现统一见 `70-openJiuwen可观测取证总集-0927.md`；文内所有 `62 §x`~`66 §x` 引用按各退休占位文件的「正文落点」映射到 `70` 对应章节。概念口径以 `70` 为准，行号级证据出处读 git `7fe93c0`。

**定位**：一期（openJiuwen 优先）开工前的**增量确认件**。主体设计仍是 `51`（总体）+ `52`（详设），本文**不重做**，只做四件事：定载体、接 T0、给对账基准、登低码跟踪。

| 项 | 值 |
|---|---|
| 文档类型 | 总体设计（增量） |
| 版本 | v1.0 |
| 编制日期 | 2026-09-22 |
| 上游 | `51`/`52`（现行可施工设计）· `49`（openJiuwen 权威评估）· `50`（五功能效果折算）· `55`/`56`（T0）· `plan`（T5/T6/T7） |
| 被引用更正 | 本文 §4 会**修订 `52` 的两处**（§B1 落点、§B2 一刀切 return），已列入 `52` 的回写清单 |
| 基线 | `D:\GitHub\jiuwenswarm` @ dev-stable `f38d72ba`；`D:\GitHub\openjiuwen-agent-core` @ dev-stable `c7e844b` |
| 状态 | 待主人评审；未授权改生产代码、未授权改对方仓 |

> 本文所有对方侧结论均为本轮在本地克隆**实测**（`grep`/读源码），非引用 `49` 旧述。

---

## 1. 范围

| 做 | 不做 |
|---|---|
| 验证载体定案与启动/环境清单 | 重复 `51 §2-§7` 的架构与四类契约 |
| T0（P1/P2/P3/P5）完成后 openJiuwen 侧的**接法变化** | 重复 `52 §A/§C` 的扩展包与 collector 全文 |
| 双端对账基准（用对方自带 e2e 脚本的 21 指标清单） | 低码 SwarmFlow 的施工设计（T6 只登记） |
| 对 `52 §B1`/`§B2` 的两处修订 | 上游贡献 MR（`49` C1-C12）的施工授权 |
| 遥测默认值与丢数风险实测核对 | 形态 α（已由 `51 MIG-010` 摘除） |

---

## 2. 验证载体定案

### 2.1 结论：**直接用 dev-stable 本体，不建 `stable-obs` 分支、不自建业务 Agent**

| 实测项 | 值 | 证据 |
|---|---|---|
| 最短可跑路径 | `jiuwenswarm-init` → `jiuwenswarm chat "Hello, introduce yourself"` | `docs/en/Quickstart.md:45-48,98`；console scripts `pyproject.toml:135-147` |
| 进程形态 | `jiuwenswarm-start` 同时拉起 gateway 19001 + agentserver 18092 + web 5173，端口冲突自动上移并持久化 | `Quickstart.md:66-74` |
| 必填外部依赖 | `MODEL_NAME` / `MODEL_API_BASE` / `MODEL_API_KEY` / `MODEL_PROVIDER` 四项 | `Quickstart.md:263-266`、`.env.example:22,37,47,62` |
| DB | 默认 sqlite，无需外部实例 | 同上 |
| `jiuwenbox` | **排除出载体**：它是 Linux + bubblewrap 沙箱服务，非示例应用 | `jiuwenbox/README.md:3-6` 及 Requirements |
| `examples/` | 只有 3 个扩展点样例（自定义 tool / rail / 模型客户端），**须注入到已运行的 AgentServer**，不能独立当业务系统 | `examples/custom_extension_tool.py:1-8` |
| 双角色 | gateway 与 agentserver **都要采到**（缺一侧判环境不合格） | 沿 `49`/`51 §9` 结论，用例 OTLP-04 已在 `52` 配套用例中 |

**理由**：`51 §1.2 X1` 已把范围钉在"只迁观测、不含业务 Agent 重建"。上面这张表证明该范围**不需要任何对方代码改动即可满足** ⇒ `plan §0` 第 ④ 条"不建 `stable-obs`"成立。

### 2.2 遥测开关与默认值（本轮实测，含一处新风险排除）

| 配置 | 环境变量 | 默认 | 判读 |
|---|---|---|---|
| 总开关 | `OTEL_ENABLED` | **`False`** | 必须显式开；漏开得到"无数据"而非报错（所有用例前置项） |
| 出口类型 | `OTEL_EXPORTER_TYPE` | **`"none"`** | 单旋钮控三信号，须显式设 `otlp` |
| 分信号出口 | `OTEL_TRACES_EXPORTER` / `OTEL_METRICS_EXPORTER` / `OTEL_LOGS_EXPORTER` | 随 `OTEL_EXPORTER_TYPE` | 允许只开部分信号做分级验证 |
| 端点/协议 | `OTEL_EXPORTER_OTLP_ENDPOINT`（默认 `http://localhost:4317`）、`..._PROTOCOL`（默认 `grpc`）、三信号各自 endpoint/headers 可分开 | gRPC | ✅ 与我方 Collector 4317 gRPC 直配 |
| 服务名 | `OTEL_SERVICE_NAME` | **`"jiuwenclaw"`** | ⚠️ **`obs_system.resource_service_names` 必须登记该值**，否则全落 `UNKNOWN`（`56 §A2`） |
| **采样率** | `OTEL_SAMPLE_RATE` | **`1.0`**（并被 `max(0.0,min(1.0,x))` 夹住） | ✅ **排除风险**：openJiuwen **没有** Dify 那种 0.1 默认丢数陷阱（`config.py:33,261,300`）。`53 §6.1` 对 Dify 的警告不适用于此 |
| 内容 | `OTEL_LOG_MESSAGES`（默认 `True`=正文照采）、`OTEL_REDACT_PROMPTS`/`OTEL_REDACT_COMPLETIONS`（默认 `False`） | 见左 | ⚠️ 与 LangChain 同型问题：**默认全采**，须显式决策 |
| 容量 | `OTEL_MAX_ATTRIBUTES`（128）、`OTEL_ATTRIBUTE_VALUE_MAX_LENGTH`（**10240**） | 见左 | 超我方旧列宽 4096 ⇒ 由 T0-5 `56 §E1` 拆列解决 |
| 会话巡检 | `OTEL_SESSION_STUCK_CHECK_INTERVAL_S`（30） | — | stuck 指标口径来源（`49`） |

> 复核 `52 §A4:216` 后更正：`OTEL_ENABLED` / `OTEL_EXPORTER_TYPE` / `OTEL_EXPORTER_OTLP_ENDPOINT` / `OTEL_LOG_MESSAGES` / `OTEL_REDACT_*` **原表已有**，真正缺的是 **`OTEL_SERVICE_NAME`**（涉 `obs_system` 注册）与 **`OTEL_SAMPLE_RATE`**（要求显式写 1.0）**两项** ⇒ 已回写进 `52 §A4`（见 `52 §F` 回写记录 W-3）。本文初稿写"补三项"含混，特此更正。

---

## 3. T0 完成后，openJiuwen 侧接法怎么变

| 面 | `52` 原定做法 | T0 之后的做法 | 影响 |
|---|---|---|---|
| 身份 | 扩展包 provider 注入 `service.name` + `deployment.environment.name` | 不变，但**必须先在 `obs_system` 注册**（含默认名 `jiuwenclaw`）并配 `obs_system_producer` | 新增一步"注册"，未注册=全量 `UNKNOWN`（可测，用例 SYS-06 型） |
| 映射 | `52 §B1`：在 `OtlpParserService` 加 **Java 常量表** `JIUWEN_METRIC_ID_BY_NAME`（12 条） | ❗改为 `semantic-mapping/openjiuwen-v1.yaml` profile；**Java 常量表不再新增** | 见 §4.1（对 `52` 的修订） |
| 准入 | `52 §B2`：`if (metricId == null) return;` 一刀切 | ❗改为 T0-3 台账方案：记 `UNMAPPED` + **保留目录名解析兜底** | 见 §4.2（会误杀受管名，必须改） |
| 脱敏 | `52 §0`：对方原生开关 + Collector `replace_pattern` | 再加一层 T0-4 **L-c 入库前值级掩码**；B-1 绑定规则约束 events 是否入库 | 纵深防御，绕过 Collector 直连也合规 |
| 容量 | `52 §B3`：`attributes` 扩 CLOB + events 分列 | 拆列已由 T0-5 统一做；**events 分列本期仍关闭**（B-1） | 减重：`52 §B3` 的迁移脚本并入 `56 §I` |
| 租户查询 | 无 | 所有查询带 `systemKey`（可空=全集）；Redis key 与 recording-rules 均已按系统隔离 | 大屏/指标全景在双系统并存下不串数（`55 V1`） |

---

## 4. 对 `52` 的两处修订（必须回写）

### 4.1 §B1 落点从"Java 常量"改到"profile YAML"

`52 §B1:230` 原文主张"**用常量表而非散 if，便于随对方版本维护**"——在 T0 之前是对的；T0-2 落地后，正确形态是 profile 文件。

> **2026-09-22 三行映射已按 `60` §0 N2/N8 从 YAML 中删除**（不再"保留作对照"——留着的目的是让人看见，但 YAML 是可复制的施工物，留下就会被照抄）：
> ① `jiuwenclaw.request.error.count` ~~→ REL-005~~ ⇒ 改为**写入 `RUN-002` 带 `result=error` 的序列**，报错率由既有比率规则（`RUN-002{result=error} / REL-016`）算出；
> ② `jiuwenclaw.request.duration` ~~→ REL-001~~ ⇒ REL-001 是 REL-016 的峰值 TPS，**另登记时长直方图 ID**（未登记前该指标 `WAITING_SOURCE`，不映不丢）；
> ③ `jiuwenclaw.agent.duration` ~~→ RUN-002~~ ⇒ 同上，**另登记时长直方图 ID**，不占用带 `result` 标签的比率分子。

```yaml
profile: openjiuwen-v1
match_rules:
  - {source_name: jiuwenclaw.request.count,   metric_id: REL-016}
  - {source_name: jiuwenclaw.request.error.count, write_as: {metric_id: RUN-002, tags: {result: error}},
     note: "不占 REL-005；比率由现有规则计算（60 §0 N2）"}
  - {source_name: jiuwenclaw.request.duration, metric_id: TBD__request_duration_hist,
     note: "目录登记前不映射，指标显示 WAITING_SOURCE（60 §0 N8）"}
  - {source_name: jiuwenclaw.agent.duration,   metric_id: TBD__agent_duration_hist,
     note: "同上；不得占用 RUN-002"}
  - {source_name: gen_ai.tool.duration,           metric_id: AGT-020}
  - {source_name: gen_ai.tool.call.count,         metric_id: AGT-021}
  - {source_name: gen_ai.tool.error.count,        metric_id: AGT-022}
  - {source_name: gen_ai.skill.call.count,        metric_id: AGT-016}
  - {source_name: gen_ai.skill.duration,          metric_id: AGT-017}
  - {source_name: gen_ai.skill.error.count,       metric_id: AGT-018}
  - {source_name: gen_ai.tool.token.usage,        metric_id: RUN-013}
  - {source_name: gen_ai.skill.token.usage,       metric_id: RUN-015}
  - source_name: gen_ai.client.token.usage
    on_attr: {gen_ai.token.type: {cache_read: RUN-011, cache_creation: RUN-011, reasoning: RUN-012}}
    note: "保留 gen_ai.token.type 标签为子维度，不合并丢弃（52 §6.3 裁决原样生效）"
```

> `TBD__*` 是**显式占位**，profile 加载校验（`56 §B4`）会因"引用不存在的 metric_id"直接启动失败 ⇒ 不存在"悄悄按旧映马上线"的路径；目录登记后替换为真实 ID 再发布。


`52 §B1:250` 关于"新增 ID（AGT-016~022、RUN-013/015）必须先经 xlsx → `MetricCatalogGenerator` → 发布闸门，`MetricCompatibilityGuard` 会拦未登记 ID"的约束**继续有效**，与落点无关。

### 4.2 §B2 的一刀切 return 会误杀，必须改

`52 §B2:257-264` 提议 `if (metricId == null) { …; return; }`（一律不落 `metric_fact`）。但现状 `resolveMetricId` 返回 null 并不等于不可治理——`OtlpParserService:715` 之后 `BackendMetricCatalog.resolveForIngest` 仍能**按目录规范名解析出 ID**（`:99-102`）。一刀切会把"目录里已有规范名但 profile 未列"的点也杀掉。

修订为（与 `56 §C3` 同源）：

1. profile 未命中 → 交目录按名解析；解析成功照旧入库。
2. 仍失败 → `ledger.record(..., UNMAPPED)` 后 `return`（不落库、但**留痕可查**）。
3. 判据从"`metric_id IS NULL` 入库数 = 0"升级为 `55 V4` 的两条：入库侧 0 条 + **`UNMAPPED` 名单与设计映射清单一一对应**。

---

## 5. ★双端对账基准（本轮实测算出，T5 验收的主证据）

对方仓自带 `scripts/e2e_telemetry_trace.py`（34,549 字节），其期望清单去重后恰好覆盖 **21 条 `METRIC_SPECS`**。本轮把它与"我方现状 + `52 §B1` 映射 + 我方目录 `metric-catalog-v1.yaml`"三方对齐，算术如下：

| 覆盖来源 | 条数 | 明细 |
|---|---:|---|
| 内核现有归一能力 | **3** | `gen_ai.client.operation.duration`→RUN-005（`:852`）；`gen_ai.client.token.usage`→RUN-011/012（`:859-862`）；`gen_ai.client.token.first_token_duration`→RUN-004（子串 `first_token`，`:882-891`） |
| `52 §B1` / `openjiuwen-v1` profile | **12**（可亮 **10** + 待登记 **2**） | 可亮：`REL-016`、`request.error.count`(写 `RUN-002{result=error}` 序列)、`AGT-016~022`、`RUN-013/015`、`tool` 族；**待登记 2**：`request.duration`、`agent.duration`（按 N8 用各自时长 ID，未登记前 `WAITING_SOURCE`） |
| **无任何映射（缺口）** | **6** | `gen_ai.client.operation.count` + **会话 5 条**：`jiuwenclaw.session.active` / `.created.count` / `.state` / `.stuck` / `.stuck_age_ms` |
| 合计 | **21** | ✅ 与 `49` 的"21 条 `METRIC_SPECS`"完全对平 |

缺口已经本轮 `grep` 核实：`gen_ai.client.operation.count`、`session.*` 在我方目录中出现次数均为 **0**（对照 `gen_ai.client.operation.duration`=1、`gen_ai.client.token.usage`=2）。

**这意味着**：T0-3 台账一上线，这 6 条会立刻以 `UNMAPPED` 现形（正是 `55 V4` 想要的效果）。T5 开工前的处置（**已拍板**，见 §9 Q2）：

| 决策 | 结论与理由 |
|---|---|
| `operation.count`（LLM 调用次数） | ❌ 原拟"并入既有项"**经目录实测不成立**：`AGT-001` 是 `ai.agent.run.count`「Agent 执行次数」，与 LLM 调用次数口径不同（一次执行含多次调用），合并即污染真值。⇒ **新增 `ai.agent.model.call.count`**（≈0.5 pd，兼作 RUN-005 分母；`57`/`58` 的 LangChain 侧复用同一 ID） |
| 会话 5 条 | 只接 `session.stuck` + `stuck_age_ms`（新增 ID；对方按真实 in-flight task 判定，正对我方「不造假等待态」痛点）；`active`/`created.count`/`state` 标 `WAITING_SOURCE`，**UI 不得显示 0** |

> 会话类指标的取舍与 `AGENTS.md` §3「WAITING_* 不算、不造假」直接相关，属方向性裁决；2026-09-22 主人批复"按建议执行"。

---

## 6. T6 低码 SwarmFlow 跟踪项（本期不施工）

> **⚠️ 本节载体判断已于 2026-09-26 作废，以 `64 §3` 为准（`00 §2` R-13）。**
> 本节实测对象是 **`jiuwenswarm` 内部的代码式 SwarmFlow**，当时未下载 openJiuwen 的低码产品仓 **`agent-studio`**。现已实测（`develop`/`ba3826e`）：
> ① openJiuwen 的"零码/低码"是 `agent-studio`，**有拖拽画布**；② 它**零 OTel**，但**节点级 span 完整**（内核 `core/session/tracer/span.py` 的 `TraceAgentSpan`/`TraceWorkflowSpan`：`parent_invoke_id`/`child_invokes_id`/`component_type`/`source_ids`/`loop_node_id`），落自己的 `trace_detail`/`trace_summary` 两张表；
> ⇒ 因此"低码无节点级遥测"只对 SwarmFlow 成立；**低码侧的适配是 DB 转换器（`64 §3.5` 路线 A），不是"必须等对方补快照"**。下表与 §6.2 的改造清单原文保留作历史，勿据此施工。

### 6.1 实测缺口（为何"低码要单独适配"）

| 事实 | 证据 |
|---|---|
| openJiuwen 的"低码"是**代码式 SwarmFlow**，无拖拽画布 | 前端 `package.json` 无 react-flow/xyflow；执行引擎在外部依赖 `openjiuwen`（`pyproject.toml:21`），本仓仅桥接 |
| 工作流身份字段 `run_id` / `phase` / `label` / `node_type` / `agent_id` **从不进遥测**，只做 checkpoint 快照 | `agents/harness/team/handlers/workflow_state.py:41-79`、`team_helpers.py:488-518` |
| 13 个回调只覆盖 LLM / Tool / Agent 三类事件；`gen_ai.span.type` 仅 `tool`/`agent`/`model` | `telemetry/enrichment/callbacks.py:389-430`、`:966,1065,1158,1689` |
| 21 条指标**无任何 workflow/node 维度**；`attributes.py:48-64` 亦无 workflow 属性 | `telemetry/metrics.py:37-77` |
| `gateway.py:331` 的 `GEN_AI_SPAN_TYPE="workflow"` 是**入站请求标签**，与 SwarmFlow 无关，勿误判 | `gateway.py:199,331` |
| 另一套编排 `symphony/orchestration/execution_graph.py`（3,465 行）内 `grep span\|opentelemetry\|telemetry` **零命中** | 本轮实测 |

⇒ 工作流内部的 LLM/工具调用因**复用同一回调框架**而被间接采到，但"哪个节点、第几阶段、整条流程耗时"三类信息缺失。

### 6.2 若要做，三条改造（全在对方侧，属范围扩张）

1. 订阅 `command.workflows` / `workflow.updated` 快照，产 run/node 级 span；
2. 补 workflow 级指标与 `jiuwenclaw.workflow.*` 属性；
3. 把 `run_id ↔ session_id` 关联注入遥测上下文。

**与我方 P12 的关系**：改造 ① 的输出正是 `56 §P12` 预留的 `graph_topology`（`topology_source=workflow_snapshot`）的消费方 ⇒ **我方接口已就位，瓶颈只在对方侧**。这也让 T6 具备"作为上游贡献候选（`49` C 系列）"的正当理由。
> **🔻 上句"瓶颈只在对方侧"已失效（2026-09-26，`00 §2` R-13）**：低码侧 `agent-studio` 已经把节点级 span 与其拓扑线索（`source_ids`/`component_*`/`loop_node_id`）落在自己的库里，**我方可以先做转换器**（`64 §3.5` 路线 A），不必等对方补 `workflow.updated` 快照。三条改造仅对 jiuwenswarm 的 SwarmFlow 仍成立。

**当前结论**：列跟踪，工作量 8-14 pd（`plan §3` T6，暂不计入承诺）。
> **🔻 本结论待重估**：低码价值因 `64 §3` 上修（瀑布/会话回放在低码侧由"不可得"变"可得但需第二条 ingest 通道"），T6 是否仍在本期范围、以及路线 A/B/C 的取舍，**待主人拍板后改写 `60` 低码行与 `plan §3`**。

---

## 7. 环境与前置清单（供 T7 测试方案直接引用）

| 项 | 要求 |
|---|---|
| 代码基线 | `jiuwenswarm` `f38d72ba`、`agent-core` `c7e844b`，**写死进测试环境指纹** |
| 模型 | 四项 `MODEL_*` 必填；建议配一个可重复的小模型做剧本，另留真模跑时延分布 |
| 遥测 | `OTEL_ENABLED=true`、`OTEL_EXPORTER_TYPE=otlp`、`OTEL_SERVICE_NAME=<已注册名>`、`OTEL_SAMPLE_RATE=1.0`（显式写，不依赖默认）、`OTEL_LOG_MESSAGES` 与 `OTEL_REDACT_*` 按 §9 Q1 结论显式设 |
| Collector | 我方 collector 为**唯一业务遥测入口**；对方 `deploy/observability/docker-compose.yml` 的 Langfuse 栈仅在需要第三方交叉验证时并挂，且必须换掉默认密钥 `pk-lf-jiuwen`/`sk-lf-jiuwen`、移除 `debug` exporter（`49` 既有结论） |
| 平台注册 | `obs_system` 一行 + `obs_system_producer` 一行 + `semantic-mapping/openjiuwen-v1.yaml` |
| 扩展包 | `52 §A` 的 `bank_obs`（RailManager 四约束、`priority: int =` 注解陷阱、双路取根 span、`session_sink` outbox） |

---

## 8. 阶段与出口门（在 `51 §8` 之上加两道 T0 依赖）

| 门 | 内容 | 判据 |
|---|---|---|
| **G-T0a**（新） | T0-1/T0-2/T0-3 已交付且 `55 V1-V4` 通过 | openJiuwen 数据能带 `system_key` 入库、映射走 profile、台账可查 |
| **G-T0b**（新） | T0-4/T0-5 已交付且 `55 V5-V6` 通过 | 值级掩码与容量拆列到位，10240 长值不再炸批 |
| P0-P5 | 沿用 `51 §8` 六道门 | 不变 |
| G-对账（新） | §5 的 21 条清单三方对齐 | **命中 15 条**（3 内核 + 12 profile）入库数值与对方 e2e 断言一致；**6 条缺口按 §9 Q2 选定处置**，且台账名单与之一一对应、多一条即缺陷 |

---

## 9. 待主人裁决

| # | 事项 | 建议 |
|---|---|---|
| **Q1** | 内容策略（`51 §6.1` 三档）最终选档 —— 本轮补充事实：对方**默认全采正文**（`OTEL_LOG_MESSAGES=True`、两个 redact 默认 `False`），与 LangChain 同型 | ✅ **已批复（2026-09-22）：档④ = 仅敏感个人信息值级脱敏**（身份证/手机号/银行卡/密钥按行业常规"前 N 后 M + `*`"），**其他内容保留原文不脱敏**，待客户提需再扩。落点 `55 §4.4`、`56 §D0/§D0.1`。<br>⚠️ 本批复**推翻** `51 §6.1` 的档②建议，触发三处必要改动：① 撤销 Collector 9 条正文 `delete_key`；② `redaction-policy-v1.yaml` 白名单放行正文键、deny 三条收窄；③ 对方 `OTEL_REDACT_*` 保持 `False`（"全有或全无"与档④不兼容）。`51 §6.1` 待回写 |
| **Q2** | §5 的 **6 条缺口**处置：`operation.count` 并入方式 + 会话 5 条接哪几条 | ✅ **已批复按建议执行，但建议本身因实测而修正**：① 原拟"`operation.count` 别名并入既有项"**不成立** —— 目录内 `AGT-001` 是 `ai.agent.run.count`「Agent 执行次数」，与 LLM 调用次数**口径不同**（一次执行含多次调用），合并会污染真值 ⇒ 改为**新增目录项** `ai.agent.model.call.count`（同时给 RUN-005「大模型调用平均耗时」补分母），成本 ≈0.5 pd；② 会话 5 条只接 `session.stuck` + `stuck_age_ms`（新增 ID，对方按真实 in-flight task 判定），`active`/`created.count`/`state` 标 `WAITING_SOURCE` 不得显示 0 |
| Q3 | `obs_system` 里 openJiuwen 的 `system_key` 命名与 `service.name` 最终值（沿用默认 `jiuwenclaw` 还是扩展包改写） | 建议扩展包改写为可读名（如 `mbank-jiuwen-agent`），`jiuwenclaw` 同时登记为别名，防漏 |
| Q4 | 是否授权回写 `52`（§B1 改 profile、§B2 改一刀切、§A4 补三项环境变量） | ✅ **已授权并已回写**（`52 §F` W-1~W-6，见本文 §10 JW-8）；其中 §A4 实为补 **两** 项 |
| Q5 | T6 低码是否随一期一起做上游改造 | 建议不（`plan §0` 第 ⑤ 条），列跟踪 |

---

## 10. 问题处理及跟踪记录

| # | 日期 | 发现 / 冲突 | 处置 | 状态 |
|---|---|---|---|---|
| JW-1 | 2026-09-22 | `52 §B1` 主张"Java 常量表"，与 T0-2"内核零框架常量"（`56 B5`）冲突 | §4.1 改为 `openjiuwen-v1.yaml` profile；12 条映射内容原样迁移，目录登记与 `MetricCompatibilityGuard` 约束不变 | 待回写 52（Q4） |
| JW-2 | 2026-09-22 | `52 §B2` 的 `if (metricId==null) return;` 会**误杀**目录可按名解析的受管点（`resolveForIngest:99-102` 在 `:715` 之后仍可救回） | §4.2 改为"profile 未命中→目录按名解析→仍失败记 `UNMAPPED` 后丢弃"；判据升级为"入库 0 条 + 台账名单逐条对上" | 待回写 52（Q4） |
| JW-3 | 2026-09-22 | 新发现：openJiuwen 有 `OTEL_SAMPLE_RATE`，但与 Dify 不同，**默认 1.0 且有 0..1 夹取**（`config.py:33,261,300`）⇒ 不存在 Dify 式 90% 静默丢数 | 记为已排除风险；部署清单仍要求**显式写 1.0**（不依赖默认值，防对方版本变更） | 已闭环 |
| JW-4 | 2026-09-22 | 新发现：`OTEL_SERVICE_NAME` 默认 `jiuwenclaw`、`OTEL_EXPORTER_TYPE` 默认 `"none"`、`OTEL_ENABLED` 默认 `False` | `obs_system` 注册必须含该 service.name，否则全量 `UNKNOWN`；三项并入 §7 前置清单 | 已纳入 |
| JW-5 | 2026-09-22 | 对方自带 `scripts/e2e_telemetry_trace.py` 的期望清单与 `METRIC_SPECS` 对平后算出 **6 条无映射缺口**（`operation.count` + 5 条 `session.*`），我方目录 `grep` 命中数为 0 佐证 | 列为 §9 Q2 待裁决 + G-对账硬门判据；不擅自新增目录项 | 待拍板 |
| JW-6 | 2026-09-22 | 低码缺口与 `56 P12` 接口对得上：对方补 `workflow.updated` 快照即可直接喂我方 `graph_topology` | 登记为 T6 + 上游贡献候选，避免二期重新设计 | 已记录 |
| JW-7 | 2026-09-22 | `jiuwenbox` 曾被误认为"示例集" | 实测是 Linux+bubblewrap 沙箱服务，**排除**出载体候选 | 已更正 |
| JW-8 | 2026-09-22 | 主人授权回写 `52`（§9 Q4） | **已回写 `52 §F` 六条**：W-1（§B1→profile）、W-2（§B2 会误杀→按名解析兜底+台账）、W-3（§A4 补 `OTEL_SERVICE_NAME`/`OTEL_SAMPLE_RATE`）、W-4（§B3 溢出归因更正 + 归属 T0-5 + events 受 B-1 约束）、W-5（§E 与 T0 去重，T5=62-70 pd）、W-6（DD-009 形态 α 作废指向 `51 MIG-010`）。本文 §2.2 原称"需补三项环境变量"亦已更正为两项 | 已闭环 |
| JW-9 | 2026-09-22 | 主人批复 §9 Q1（内容策略）与 Q2（6 条缺口） | **Q1 定档④：仅 PII 值级脱敏，正文保留** ⇒ 已回写 `51 §11 MIG-013`（§6.1 三档建议作废）、`55 §4.4`（四层职责与已接受风险）、`56 §D0/§D0.1`（PII 规则表 + 撤销删键 + 策略文件放行）与 `56 §F`（Collector YAML 改为只掩码不删键）；测试件同步收敛为 **4 类 PII × 6 通道 + 2 条反向断言**，规模 78 → **80 条**。<br>**Q2 的"并入既有项"建议经目录实测不成立**（`AGT-001`=`ai.agent.run.count`「Agent 执行次数」与 LLM 调用次数口径不同）⇒ 改新增 `ai.agent.model.call.count`（≈0.5 pd，兼作 RUN-005 分母）；会话 5 条只接 `stuck`+`stuck_age_ms`，其余标 `WAITING_SOURCE` | 已闭环 |
| JW-10 | 2026-09-22 | T5 施工：`AGT-020/021/022` 与 `RUN-013` 不在现行 96 条目录里，写进 profile 会让启动校验失败 | 这四条与两个时长、`operation.count`、会话 5 条一起保持未映射，进 `UNMAPPED` 台账。不写 `TBD__*` 占位。目录登记前大屏不把它们显示成 0 | 已记录 |
