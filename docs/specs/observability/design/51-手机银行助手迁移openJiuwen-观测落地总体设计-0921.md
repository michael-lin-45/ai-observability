# 手机银行 AI 助手迁移 openJiuwen：可观测落地总体设计（spec）

日期：2026-09-21  
状态：待评审（本文只出设计，未动任何生产代码）  
配套：`52-手机银行助手迁移openJiuwen-观测落地开发详细设计-0921.md`、`docs/tests/observability/手机银行助手迁移openJiuwen-观测测试方案-0921.md` 与同目录测试用例  
上游事实基线：`49-openJiuwen移植方案整合版-v2-0921.md`（openJiuwen `dev-stable` @ `f38d72ba`）  
范围设定：**只做 Spring AI → openJiuwen 的技术栈替换，业务仍为手机银行 AI 助手**；信用卡积分域变更不在本文范围

## 1. 范围与边界

### 1.1 本文交付什么

观测能力对 openJiuwen 运行时的手机银行 AI 助手**完整可用**：五个核心功能（总览大屏与告警、指标全景、会话回放、链路追踪、日志查询）达到 `50` §3.7 折算表的"补齐后"水平。

### 1.2 明确不做（需在评审时确认）

| # | 不做 | 原因 |
|---|---|---|
| X1 | **业务 Agent 本体在 openJiuwen 上的重建**（L0/L1/L2 路由、9 个业务图、工具与技能） | 那是独立的业务工程项目，工作量远超观测迁移。本文的验证载体是**最小 PoC Agent**（见 §1.3），真实助手上线后按同一契约接入 |
| X2 | 信用卡积分域目录重建 | 主人本轮已明确搁置 |
| X3 | 我方中台的整体重写或替换为 Langfuse | 结论是接管出口，见 §3 |
| X4 | openJiuwen 上游仓（`agent-core` / `agent-runtime`）的改动 | 只用其公开扩展点；上游提案另议（`49` §7） |

### 1.3 验证载体：最小 PoC Agent

在 openJiuwen 上实现一个手机银行助手的最小可用版，用于全链路验证与后续回归基线：

- 至少 1 条**意图分类**路径（余额查询 / 账单查询 / 转人工三选一）
- 至少 2 个**工具调用**（其一含参数与返回值，用于验证内容脱敏）
- 至少 1 次**多轮挂起-恢复**（HITL 确认类），用于验证会话与 trace 不断链
- 至少 1 次**流式输出**，用于验证 TTFT
- 固定测试账号与可控敏感串（见测试方案的数据设计）

> PoC Agent 本身是测试资产，不进生产。它落在 `test/observability/poc-agent/`，与 `AGENTS.md` §2 的入库纪律一致。

### 1.4 概念澄清与代码归属（评审必答项）

**openJiuwen 不是可观测平台，它是 Agent 运行时 + 自带遥测的生产者。** 可观测平台始终是我方中台（`mobile-ai-bank-demo` 的 backend + frontend + collector）。因此：

- 若业务助手**继续跑在 Spring AI 上**，openJiuwen 在这条链路里没有任何角色，本迁移项目不成立——现有观测系统已经在工作。
- 本项目的成立前提是：**业务助手运行在 openJiuwen 上**，我方观测台去观测它。§1.2 X1 排除的只是"把 L0/L1/L2 路由与 9 个业务图重建到 openJiuwen"这部分业务工程，不是排除"业务跑在 openJiuwen 上"。

**代码归属（重要：主战场不在对方仓）**：

| 代码 | 所在仓 | 说明 |
|---|---|---|
| 观测台主体 ≈61,000 行（中台后端 31,729 + 前端 25,635 + collector/prometheus/目录工具） | **`mobile-ai-bank-demo`（我方，不动仓）** | 只做增量改动，见 `52` §B/§C |
| `bank_obs` 扩展包 ≈400-700 行 Python | **可在我方仓维护**（如 `test/observability/bank_obs/`），部署时拷入对方 workspace 的 `extensions/` | 对方 `RailManager.import_extension(folder_path)` 从**任意目录**导入 ⇒ **不必 fork、不必提交到 jiuwenswarm** |
| PoC Agent | 我方仓 `test/observability/poc-agent/`，以 pip 依赖方式引用 openJiuwen | 测试资产 |
| 需要去 `D:\GitHub\jiuwenswarm` 做的事 | — | 跑 PoC、读参考实现、（可选）向上游提 PR |

## 2. 目标架构

```
┌─ openJiuwen AgentServer（Python，业务 Agent）──────────────────────┐
│  agent-core 创建 span / LLM / tool span                            │
│  telemetry/enrichment 写 gen_ai.* 属性与 21 个指标                  │
│  ★ 我方扩展包 bank_obs（经 RailManager 导入，免 fork）               │
│     ├─ BankGovernedRail(DeepAgentRail)  priority: int = 30          │
│     │    写 ai.metric.id / agent.layer / turn.id / ai.intent        │
│     │    推 SessionEvent（snake_case → /api/v1/sessions/events）     │
│     ├─ RedactingSpanProcessor  上报前处理 attributes + events        │
│     └─ BankTelemetryProviderExtension  经 register_telemetry_provider│
│  resource: service.name / app.id / deployment.environment.name       │
└───────────────┬─────────────────────────────────────────────────────┘
                │ OTLP gRPC/HTTP（三信号）
                ▼
   OTel Collector（我方，新增 config-jiuwenclaw.yaml 专用管道）
     · 补齐脱敏键（tool.arguments/result/definitions、context.*）
     · 身份键令牌化（哈希而非删除，保留下钻能力）
     · 撤 deployment.environment.name=demo 的 upsert，改按来源透传
                │ otlp_http/json（encoding: json）
                ▼
   观测中台 :9090（Java，保留）
     · resolveMetricId 扩充映射 + 准入断言
     · spans/logs/metric_fact/sessions 落库
     · MetricQueryPort → Prometheus 热层 / SQL 真值
                │
                ▼
   观测前端（保留）：大屏 / 指标全景 / 会话回放 / 链路详情 / 日志

  并存参考：openJiuwen 自带 Langfuse 3 栈（demo 期用于双向对账，正式期可停用）
```

## 3. 方案选型

| 方案 | 说明 | 判定 |
|---|---|---|
| S1 沿用 openJiuwen 本地栈 | 数据落 Langfuse（PG+CH+Redis+MinIO），我方 96 目录与 `metric_fact` 无处落 | ❌ 仅 demo |
| **S2 接管 collector 出口（选定）** | 改 exporter 指我方 `POST /v1/{traces,metrics,logs}`，配置级改动 | ✅ 正式方案 |
| S3 fork openJiuwen 改埋点 | 每次上游升级要 rebase | ❌ 不必要：有两个官方扩展点 |

**选定组合**：S2 出口接管 + **官方 provider 扩展**（`register_telemetry_provider`）承载上报前脱敏 + **RailManager 外部 rail 扩展**承载治理属性与会话推送。全程**不改对方源码、不 fork**。

## 4. 契约总览

### 4.1 属性契约（rail 写入，我方后端消费）

| 属性 | 写入点 | 我方消费处 |
|---|---|---|
| `ai.metric.id` | rail 的 after_model_call / after_tool_call / after_invoke | `OtlpParserService.resolveMetricId()` 第一优先级 |
| `ai.span.kind` | rail（仅 GRAPH_RUN/GRAPH_NODE 语义；**不得覆盖对方 span type**） | `normalizeSpanKind()` 显式声明优先 |
| `agent.layer` | rail 按 span 层级推导（入口=L0 / LLM=L1 / 工具=L2） | 前端分层视图 |
| `ai.intent` | rail 从意图分类节点或工具名派生 | Trace 列表业务列、领域归一 |
| `turn.id` | rail 每轮生成并写入 span 与 SessionEvent | 会话回放轮次关联 |
| `ai.io.prompt` / `ai.io.response` | 由 processor 按内容策略改写写入（可选） | Trace 详情内容页 |
| `user.id.token` / `session.id.token` | processor 令牌化 | 会话与用户维度（保留下钻） |

### 4.2 指标映射（21 条 → 我方目录）

> **2026-09-22：下表里 `request.error.count`→REL-005、`request.duration`→REL-001、`agent.duration`→RUN-002/003 三行作废。** 现行裁决在 `60` §0 N2/N8。其余「开箱命中」行仍可作候选，但大屏是否变亮还取决于 Prometheus 规则和单位，不只看映射表。

| 来源指标 | 我方 ID | 方式 |
|---|---|---|
| `gen_ai.client.operation.duration` | RUN-005 | **开箱命中** |
| `gen_ai.client.token.usage` + `gen_ai.token.type=input/output` | RUN-011/012 | **开箱命中** |
| `gen_ai.client.token.first_token_duration` | RUN-004 | **开箱命中**（子串匹配，需在目录登记为显式别名以免脆命中） |
| `jiuwenclaw.request.count` | REL-016 | 新增映射 |
| `jiuwenclaw.request.error.count` | REL-005 | 新增映射 |
| `jiuwenclaw.request.duration` | REL-001 峰值/分位 | 新增映射 |
| `jiuwenclaw.agent.duration` | RUN-002/003 族 | 新增映射（按层） |
| `gen_ai.tool.duration` / `.call.count` / `.error.count` | 工具族 | 新增映射 |
| `gen_ai.skill.*`、`gen_ai.tool.token.usage`、`gen_ai.skill.token.usage` | **AGT-016~019 等新增条目** | 需目录评审（了结长期 WAITING_SOURCE 与 `skill_stats` 死代码） |
| token `cache_read`/`cache_creation`/`reasoning` 子类 | RUN-011/012 的子维度 | **必须先定准入语义**（见 §6.3） |
| `jiuwenclaw.session.*` 五件套、`jiuwenclaw.queue.*` | **新增告警项**（会话卡死、队列深度） | 我方原无此能力，属净增 |

### 4.3 会话事件契约（实测我方 DTO，snake_case）

`POST /api/v1/sessions/events`，body 为**单事件**（非数组），字段：
`schema_version`（"1.0"）、`event_id`、`event_type`、`occurred_at`（ISO-8601）、`producer`、`session_id`、`turn_id`、`sequence`（int）、`trace_id`、`graph_run_id`、`resume_of_graph_run_id`、`graph_id`、`status`、`payload_ref`、`safe_projection`（map）。
幂等键 = `event_id`；`sequence` 单调；缺字段与超限按我方既有 quarantine 机制处理。

### 4.4 日志

我方 `logs` 表为通用 OTLP 形态（`trace_id`/`span_id`/`level`/`service_name`/`message`/`timestamp`/`attributes`），对方原生输出 OTLP logs ⇒ **不改结构**。需处理：企业版默认只把 logs 送 Loki（改一个 exporter 或加一个出口）；审计语义（UA/EVT/SUBMDL/PROC/RSPCD）本期按普通结构化属性展示，**结构化审计列列为可选增强 P2**。

## 5. 交付物与分仓职责

| 仓 | 交付物 | 形态 |
|---|---|---|
| **仓 A** openJiuwen（开发主战场） | `bank_obs` 扩展包：`rail.py`（BankGovernedRail）、`processor.py`（RedactingSpanProcessor）、`provider.py`（BankTelemetryProviderExtension）、`session_sink.py`（会话事件落盘与推送）、`config.py`；pytest 单测 | **RailManager 扩展目录**（`rail.py` 必需、文件夹名 ASCII 标识符、类名须为 `XxxRail(DeepAgentRail)`、`priority: int = 30` 须带类型注解）+ provider 扩展注册 |
| **仓 B** mobile-ai-bank-demo | `resolveMetricId` 映射扩充、准入断言、`spans.attributes` 扩容、时间性与新鲜度核验、目录新增条目、前端属性页展示分支、大屏卡片重排 | Java 中台与前端增量改动 |
| **仓 C** 部署配置 | `observability/otel-collector/config-jiuwenclaw.yaml`、环境变量与启动清单、鉴权 token、灰度与对账脚本 | 配置与脚本 |
| 测试资产 | PoC Agent、敏感串矩阵、三通道泄漏回归、双台对账脚本 | `test/observability/` 与 `tmp/test/` |

## 6. 安全与合规设计

### 6.1 内容策略：**已定档④，本节只作引用，不再自定规则**

> **权威口径 = `55 §4.4`（分层职责与已接受风险）+ `56 §D0/§D0.1`（PII 规则表、实现落点、要撤销的旧配置）。本节若与那两节冲突，一律以那两节为准。**

**主人 2026-09-22 批复**：**档④ = 仅对敏感个人信息做值级脱敏**——身份证号 / 手机号 / 银行卡号 / API 密钥按行业常规规则掩码（保留前后若干位、中间 `*`）；**会话正文、工具入参出参、系统指令等其余内容一律保留原文、不做脱敏**；姓名、地址等其他类型待银行客户提出需求再扩。

对本文其余部分与 `52` 的直接影响（**施工前必读**）：

| # | 影响 | 落点 |
|---|---|---|
| 1 | §4/§6.2 与 `52 §0` 里按"档① 内容不出进程 / 档② 掩码后保留"设计的分支**全部作废**；`OTEL_REDACT_PROMPTS/COMPLETIONS` 必须保持 **`False`**（对方 redact 是"全有或全无"，开了等于回到档①）、`OTEL_LOG_MESSAGES` 保持 `True` | `56 §D0` 直接后果③ |
| 2 | 我方 Collector 现有的**正文类 `delete_key` 必须撤销**（`config-demo.yaml:21-33` 九条 + `:36-39` 四条），否则"该保留的正文被删掉" | `56 §D0` 直接后果① 与 `56 §F` |
| 3 | 采集侧策略文件需**放行正文键**：`redaction-policy-v1.yaml` 的 `allowed_span_attributes` 补 `ai.io.prompt`/`ai.io.response`/`graph.node.input`/`graph.node.output`，并把 `.*prompt.*`/`.*completion.*`/`.*response.*content.*` 三条 deny 收窄（`:43` 是白名单优先，不放行则正文根本采不进来） | `56 §D0` 直接后果② |
| 4 | 新增**入库前（L-c）值级 PII 掩码**一层；显示期掩码（L-d）与之同规则，且不得被当成合规手段 | `55 §4.4` |
| 5 | §6.2 "必须补的脱敏缺口"里，凡以"删除正文"为目标的项目**降为不做**；仍要做的是**值级扫描**（工具返回自由文本里的卡号等）与 Redis 摘要通道 | `56 §D2` |
| 6 | 明文正文长期留存 H2 属**已接受风险**；将来客户要求数据清除时只能靠 `56 §E1` 独立列 + 定向删除脚本，显示期掩码无法补救 | `55 §4.4` 末段 |

⚠️ 历史备注：本节原为"三档待拍板（默认按档②设计）"，该推荐已被上述批复取代，变更记录见本文 §11 **MIG-013**。

### 6.2 必须补的脱敏缺口（实测我方现配置）

- 属性侧缺 4 组键：`gen_ai.tool.arguments`、`gen_ai.tool.result`、`gen_ai.tool.definitions`、`gen_ai.context.*`（6 键）
- 事件侧完全无语句：`gen_ai.{system,user,assistant,tool}.message`、`tool.arguments`、`tool.result`
- 现有 `delete_matching_keys` **只匹配键名不扫值** ⇒ 需新增**值级扫描**（卡号/身份证/手机号正则）覆盖 `tool.result` 等自由文本
- 身份键只在 metrics 管线删；traces/logs 管线不删 ⇒ 改为**哈希令牌化**（保留关联），`jiuwenclaw.*` 别名键删一份

### 6.3 指标准入（先裁决再施工）

现状：`resolveMetricId` 返回 null 但 `governsCanonicalName()` 为真时**不丢弃、以 null ID 入库**，绕开 allowed_tags/桶/SLO 校验 ⇒ token 三个子类会"有名无身份"污染同名统计。  
裁决：**扩 `resolveMetricId` 显式映射子类**（不丢弃、不归并），并加**入库断言**：`metric_id` 为空即拒收并计数告警。

## 7. 五功能落地结论（承接 `50` §3）

> **效果百分比和「8/19 卡」作废。** 验收看 `60` §2–§3：13 张主卡里确定可亮 REL-016；路径图没有条件边拓扑。本节表只保留当时的动作清单，数字不要引用。

| 功能 | 首版 | 补齐后 | 关键动作 |
|---|---|---|---|
| 链路追踪 | 树/瀑布/属性页可用；路径图不可用 | ≈85-90% | 类型别名、layer 推导、内容页按 §6.1、图视图降级提示 |
| 会话回放 | 不可用 | ≈90-95% | rail 推 SessionEvent + turn.id |
| 日志查询 | 基本可用 | ≈100% | 改出口方向；审计语义结构化列可选 |
| 大屏与告警 | 8/19 卡 | ≈70-80% | 换卡（配置）+ 新增派生 + 阈值重设；`session.stuck`/`queue.depth` 为新告警项 |
| 指标全景 | 10-11 条 | 目录重排后 34 条领域中立全覆盖 | 映射扩充 + 目录新增条目 + 发布闸门 |

## 8. 阶段划分与出口门

| 阶段 | 内容 | 出口门 |
|---|---|---|
| **P0 前置验证** | 五项实测：① **档④ 三处旧配置已撤净**（Collector 正文 `delete_key` 撤销、策略文件白名单放行 `ai.io.*`/`graph.node.*`、`OTEL_REDACT_*` 保持 `False`）——原"collector 对 span events 语句可用性 / 0.154↔0.156 语法差异"两项随档④作废（本期不收事件属性，见 `56 §D4`）；② provider 扩展注入生效（`OTEL_SERVICE_NAME` 须与 `obs_system` 注册值一致）；③ RailManager 装载与热重载（含 `priority: int =` 注解坑）；④ collector 版本 `validate` 通过；⑤ **核对 rail 钩子全集与 ctx 契约**（回调框架本身已核实存在，见 MIG-009；此项对齐 `52` DD-010） | **G0：全过，否则不得进入 T5 联调**（回退项不再包含"内容策略改档①"——档④ 已定，见 `55 §4.4`） |
| **P1 链路打通** | PoC Agent + collector 出口接管 + 三信号入库 | G1：一条真实请求可看到 trace/metric/log 三处 |
| **P2 合规收口** | §6.2 全量补齐 + §6.3 准入断言 + 值级扫描 | **G2：三通道敏感串旁路用例全绿，否则不得继续** |
| **P3 语义补齐** | rail 写治理属性 + 会话推送 + 指标映射扩充 | G3：`ai.metric.id` 覆盖 ≥95%，会话回放可见真实轮次 |
| **P4 呈现适配** | 前端属性页分支、大屏换卡、图视图降级、告警新项 | G4：五功能逐项验收（见测试方案） |
| **P5 对账与生产化** | 与 Langfuse 双向对账、去 debug exporter、换默认密钥、双角色配置、时间性核验 | G5：对账差异在容差内且生产配置审查通过 |

P0/P2 是硬门；P3 与 P4 可部分并行。

## 9. 风险与回滚

| 风险 | 缓解 / 回滚 |
|---|---|
| 对方开发态分支演进导致属性名或钩子签名变化 | 锁 commit `f38d72ba` 起建；映射以 `attributes.py`/`METRIC_SPECS` 常量名为准，不以行号为准；回归用例纳入 CI |
| RailManager 装载失败或 priority 未被识别（默认 50） | P0 验证；rail 加载失败时**应用照常启动但显式上报"治理未启用"**，不静默 |
| 单 Agent 模式下上游 team_span 为 None（对方代码注释明示 `ObservabilityRail` 会 early return） | rail 内用 `trace_bindings.resolve_session()` + `get_root_span()` 双路取根 span，取不到则跳过并计数，不抛异常 |
| 内容策略未定就开工 | **已解除**：§6.1 定档④（仅 PII 值级脱敏），权威口径在 `55 §4.4` / `56 §D0`；P0 前置项改为"确认三处旧配置已撤销/放行"（§6.1 影响表 1-3） |
| spans 属性列溢出（对方单属性上限 10240，我方列 4096） | P2 一并扩容；扩容前**先关闭内容采集**再联调，避免入库失败被误判为链路问题 |
| 双 collector / 双后端重复上报 | 部署清单明确"我方 collector 为唯一入口"；demo 期 Langfuse 仅用于对账 |
| 回滚 | 三处均为配置或独立扩展包：撤 exporter 目标、停用扩展（`toggle_extension`）、还原 collector 配置 ⇒ **可分钟级回滚，不影响对方业务进程** |

## 10. 场景变体：业务基于 LangChain 开发，观测走 openJiuwen

### 10.1 可行性判定：**可行**，且对方已内置同类机制

实测 `agent-core`（`dev-stable` @ `c7e844b`，本地 `D:\GitHub\openjiuwen-agent-core`）：

- **openJiuwen 不是 LangChain 的封装**：`pyproject.toml` 依赖清单无 `langchain`/`langgraph`（全仓仅 2 个 example 文件提及）。两者是并列框架。
- **但它有一套成熟的"外部 Agent 接入框架"**：`openjiuwen/agent_teams/external/` 下 `CliRuntimeBase`(ABC) / `ExternalCliRuntime` / `CliAgentAdapter` / `backends.py` / `spawn.py` / `transport/`，已实现 **claude** 与 **codex** 两个 flavour。机制三件套：
  1. spawn 子进程时注入 **`TRACEPARENT`** 环境变量（`external/cli_agent/codex/runtime.py:919-923`，注释原文"Codex reads TRACEPARENT when its App Server subprocess starts"）
  2. **`inject_mcp: bool = True`** 向外部 agent 注入 MCP 工具
  3. **loopback OTLP receiver**（`agent_teams/observability/codex/otel_receiver.py`：接收外部 agent 原生 trace 流，只保留有意义的 span，如 Codex 的 `run_sampling_request`）+ **bridge**（`codex/bridge.py`：把外部记录投影成 Jiuwen span）

⇒ "用 openJiuwen 观测一个异构框架的 agent"这件事，对方已经对 Codex/Claude 做过一遍，**LangChain 只是再加一个 flavour**。

### 10.2 两种形态

| | 形态 α（推荐） | 形态 β |
|---|---|---|
| 拓扑 | LangChain 应用作为 openJiuwen 的外部 agent / 子进程 | LangChain 应用独立部署 |
| 链路拼接 | 对方注入 `TRACEPARENT` + loopback receiver + bridge ⇒ **一条链路** | 两侧各自 OTLP 到我方 collector，靠 traceparent header 拼 |
| openJiuwen 的角色 | 宿主 + 观测汇聚点 | **不参与**（"基于 openJiuwen 做可观测"名不副实） |
| 我方 `bank_obs` 扩展 | 需要 | 不需要 |
| 等价于 | 本文方案 + 一个 adapter | `45` 的方案二（LangChain Python 形态） |

### 10.3 相对本文方案的六处变化

| # | 变化 | 影响 |
|---|---|---|
| 1 | **多一层 bridge 投影**：外部 span 被重塑为 Jiuwen span，原始属性是否保留取决于 bridge 实现 | 我方 collector 映射表可能要同时覆盖两套命名；**P0 需实测 bridge 输出的属性集** |
| 2 | **双记录风险**：LangChain 侧 OTel 与 openJiuwen 侧遥测可能对同一次 LLM 调用各记一次 | 必须先定"谁是记录方"，否则 token 与调用数翻倍（`49` §10.2 双 owner 规则的实例） |
| 3 | **成本归因走 LangChain 侧**：openJiuwen 视其为黑盒工具时只有工具耗时、没有 token | token/成本类指标的来源要改判 |
| 4 | 新增一个 `CliAgentAdapter` 的 LangChain flavour | 新工作量 |
| 5 | 两处采样与批处理配置需协同 | 否则重复或丢样 |
| 6 | 若走形态 β，本文 §A（rail/扩展包）整段不需要，但 §B/§C（中台与 collector）全部照用 | 范围缩小 |

**工作量增量**：形态 α 约 **+12-20 pd**（adapter 6-10、bridge 属性保真验证与映射 4-6、双记录去重 2-4）；形态 β 约 **+8-14 pd**（LangChain 侧埋点包，但我方映射与准入已在该项目建好，故低于 `45` 原估）。

### 10.4 顺带发现的两个净增能力（来自 agent-core 实测）

1. **在途 span 快照**：`SpanRecordProcessor.publish_snapshot(span, "started")`、`OtlpSpanSnapshotRecord`、`consume_snapshot()`（"Optional live-snapshot capability"）、`encode_recording_span_snapshot_to_otlp_json`、`_next_revision()`。⇒ 可支持**"进行中的调用链实时可见"**，而我方当前只在 span 结束后入库。若要做，我方后端需支持按 `span_id + revision` 幂等更新（**新增需求，不在本文范围，建议单列**）。
2. **旁路 consumer 注册**：`SpanRecordProcessor.add_consumer(OtlpSpanRecordConsumer)` 可拿到 OTLP JSON 记录。⚠️ 它是**旁路消费，不改导出内容** ⇒ 脱敏仍应走"对方原生开关 + 我方 collector"（`52` §0 的更正继续成立），不要用 consumer 做脱敏。

## 11. 遗留问题与跟踪记录

| 编号 | 问题 | 处理 |
|---|---|---|
| MIG-001 | "迁移到 openJiuwen"存在两种理解：只迁观测 / 连业务 Agent 一起迁 | 本文按**只迁观测**定义范围（§1.2 X1），验证载体为 PoC Agent；**需主人确认**，若含业务重建则工作量与排期另立文档 |
| MIG-002 | 此前把"时间性 CUMULATIVE vs delta"判为必改项（`49` R18 / `48` S2） | **本轮实测更正**：`OtlpParserService.applyCounterDelta()`（`:324-350`）已按 `counterSeriesKey` 隔离序列并做增量换算，且"temporality 缺失时按 CUMULATIVE 处理：宁可少计也不虚涨"⇒ **计数器路径已覆盖**。剩余待验仅两处：histogram 路径与"新鲜度"判定是否受累积值影响。工作量由 5-8 pd 降为 **1-2 pd 验证 + 局部补** |
| MIG-003 | `49` 未给会话事件的确切报文格式 | 本轮实测 `SessionEventIngestRequest` 为 `@JsonNaming(SnakeCase)` 单事件 record，15 字段，已在 §4.3 固化 |
| MIG-004 | rail 扩展的装载约束此前只有"存在机制"的结论 | 本轮实测硬约束四条（文件夹 ASCII 标识符名、必须 `rail.py`、类名正则 `\w+Rail\((DeepAgentRail\|AgentRail)\)`、**`priority: int = N` 必须带类型注解否则静默取 50**），已写入 `52` 与测试用例 |
| MIG-005 | 我方脱敏 `delete_matching_keys` 只匹配键名不扫值 | 本轮实测确认，列为 §6.2 必补项与 G2 硬门 |
| MIG-006 | 内容策略三档未定 | **已被 MIG-013 取代**：定档④（仅 PII 值级脱敏，正文保留）。原"设计按档②、实现留开关"作废，勿按此实现 |
| MIG-007 | 主人对"基于 openJiuwen 做可观测"的理解可能是"openJiuwen 是可观测平台" | §1.4 澄清：openJiuwen 是**被观测的运行时**，观测平台是我方中台；并给出代码归属表（主体 ≈61,000 行留我方仓，对方侧只有 400-700 行扩展包且**不必 fork**） |
| MIG-008 | 出现第三种场景（业务基于 LangChain） | 实测 agent-core 后确认可行并给出两形态与六处变化（§10）；关键证据是对方已有 `CliAgentAdapter` + `TRACEPARENT` 注入 + loopback OTLP receiver + bridge 的外部 agent 接入框架（已用于 claude/codex） |
| MIG-009 | `52` DD-002 曾把回调注册 API 标为"上游不可见、待验证" | **已关闭**：`agent-core` 克隆后实测到 `openjiuwen.core.runner.callback` 的 `AsyncCallbackFramework`（含 `HookType`、`EventFilter`/`RateLimitFilter`/`CircuitBreakerFilter`、带回滚的 `CallbackChain`）与 `DeepAgentRail.get_callbacks()` 桥接，且**官方 API 文档已生成**（`docs/en/2.Development Guide/API Docs/openjiuwen.core/runner/callback/`）⇒ 退化方案不再需要 |
| MIG-010 | **§10 形态 α 的机制判断偏乐观、工作量低估**（2026-09-22 复核 agent-core 外部接入面） | 实测四点：① `bridge.py:928-957` **非透传**——外部 span 被重命名为 `llm.call`、re-parent 到 `turn_span`、**原始 attributes 基本丢弃**（只留 `model`/`turn_id`），原生 id 降级为 `codex.native.*` 属性；② **claude flavour 未找到 `TRACEPARENT` 注入**（只有 codex `runtime.py:919-923`），说明该机制并非通用能力而是逐 flavour 实现；③ loopback receiver **只保留 `run_sampling_request` 单个 span 名**（`otel_receiver.py:28,70-94`），其余全丢，且每成员各起一个 receiver；④ `CliRuntimeBase` 硬绑 `ProcessLike/ProcessTransport`（`external/runtime.py:48,516-517`，subprocess 语义），**常驻 Python 进程要走 `ExternalTeamClient`（`external/client.py:72`，`TEAM_JOIN_ENV`）这条 L0 通道，而它没有 TRACEPARENT 注入、没有 OTLP 回灌 ⇒ 拿得到"成员对称"拿不到链路串联**。⇒ "LangChain 只是再加一个 flavour" 不成立，α 实际要在对方侧仿写三处（env 注入 + receiver + bridge），且 bridge 属性保真需改造上游。**因此 §10.3 的 +12-20 pd 视为下限，且本项已从本期关键路径摘除**（新计划改为 LangChain 与 openJiuwen **各自独立接入我方平台**，不做复合拓扑；见 `docs/plans/LangChain与openJiuwen双框架适配实施计划-20260922.md`） |
| MIG-011 | **openJiuwen 的"低码工作流"是代码式 SwarmFlow，且节点级遥测缺失**（`51`/`52` 未覆盖） | 实测：无拖拽画布（前端 `package.json` 无 react-flow/xyflow），编排在 `swarmflow` 外部依赖 + 本仓桥接层（`agents/harness/team/handlers/workflow_state.py:41-79` 的 `run_id`/`phase`/`label`/`node_type`/`agent_id`）；**这些字段从未进入遥测**，只作 checkpoint 快照（`team_helpers.py:488-518`）；`callbacks.py:389-430` 的 13 个回调只覆盖 `LLMCallEvents`/`ToolCallEvents`/`AgentEvents`，`gen_ai.span.type` 仅 `tool`/`agent`/`model`；`metrics.py:37-77` 的 21 条指标**无任何 workflow/node 维度**；`gateway.py:331` 的 `GEN_AI_SPAN_TYPE="workflow"` 是入站请求标签、与 SwarmFlow 无关。⇒ 工作流内部 LLM/工具调用因复用同一回调框架而被**间接**覆盖，但"哪个节点、第几阶段、整条流程耗时"三类信息缺失。**若要把低码工作流纳入观测，需新增一条适配（订阅 `command.workflows` / `workflow.updated` 快照补 run/node span + 补 workflow 级指标），属本文范围外，另立工作项** |
| MIG-012 | 验证载体与对账基准：不需要自建，**对方仓自带** | 实测 `scripts/e2e_telemetry_trace.py`（驱动 Gateway WS、封 OTLP JSON 证据、**硬编码 21 个期望指标**与禁用 span 名单）、`tests/system_tests/verify_telemetry_e2e.py:12-16`、`deploy/observability/docker-compose.yml`（Collector→Langfuse）⇒ 可直接用我方 collector 替换其出口做**双端对账**。启动最短路径 `jiuwenswarm-init` → `jiuwenswarm chat "..."`（`docs/en/Quickstart.md:45-48,98`），必填 `MODEL_NAME/API_BASE/API_KEY/MODEL_PROVIDER` 四项，DB 默认 sqlite，`jiuwenbox` 为 Linux+bubblewrap 沙箱服务不可当载体。⚠️ **遥测默认关闭**（`telemetry/config.py:15` `enabled=False`、exporter 默认 `none`），必须显式 `OTEL_ENABLED=true` + `OTEL_TRACES_EXPORTER=otlp` |
| MIG-013 | **【2026-09-22 主人批复】§6.1 内容策略三档建议作废**，改选**档④ = 仅敏感个人信息值级脱敏**（身份证 / 手机号 / 银行卡 / 密钥按行业常规"前 N 后 M + `*`"），**会话正文、工具入参出参、系统指令等保留原文不脱敏**，姓名地址等待银行客户提需再扩 | 权威口径改到 `55 §4.4`（分层与已接受残余风险）与 `56 §D0/§D0.1`（规则表与实现落点），本文 §6.1 不再作为依据。**触发三处必要改动**：① 撤销 `otel-collector/config-demo.yaml:21-33`（9 条）与 `:36-39`（4 条）正文类 `delete_key`——否则正文该留却被删；② `src/main/resources/observability/redaction-policy-v1.yaml` 的 `allowed_span_attributes` 放行 `ai.io.prompt`/`ai.io.response`/`graph.node.input`/`graph.node.output`，并把 `:53-55` 的 `.*prompt.*`/`.*completion.*`/`.*response.*content.*` 三条 deny 收窄；③ 对方 `OTEL_REDACT_PROMPTS/COMPLETIONS` **保持 `False`**、`OTEL_LOG_MESSAGES` 保持 `True`（对方 redact 是"全有或全无"，与档④不兼容，开了就等于回到档①）。另：B-1 绑定规则的合规阻塞解除但本期仍不收 events 属性；明文正文长期留存记为**已接受风险**，将来客户要求数据清除时只能靠 `56 §E1` 独立列 + 定向删除脚本补救 |

## 12. 审批点

1. **范围确认（MIG-001）**：本项目是否只做观测迁移，业务 Agent 重建另立项？
2. **内容策略选档**（§6.1）：✅ 已批复 **档④（仅敏感个人信息值级脱敏，其余内容保留原文）**，细则以 `55 §4.4` / `56 §D0`、`56 §D0.1` 为准。
3. **准入裁决**（§6.3）：token 三子类采用"显式映射 + 入库断言"。
4. **阶段与硬门**（§8）：认可 P0/P2 为不可跳过的门。
5. 认可后进入 `52` 开发详细设计与测试方案/用例执行；开发在 openJiuwen 库进行，我方中台改动在 `mobile-ai-bank-demo` 库进行。
6. **【2026-09-22 新增】形态 α（LangChain 挂 openJiuwen 下）是否本期放弃**：因 MIG-010 的机制复核结论，建议**本期摘除**，LangChain 与 openJiuwen 各自独立接入我方平台；α 保留为"未来复合拓扑"候选，需重估工作量后才启动。
7. **【2026-09-22 新增】低码 SwarmFlow 是否纳入本期观测范围**：因 MIG-011，节点/阶段级遥测在对方侧缺失，纳入即等于给上游补埋点（可作贡献候选 C 系列），但会把本文范围从"只迁观测"扩到"改对方采集"。建议**本期只做高码 Agent 路径**，低码列为跟踪项。
