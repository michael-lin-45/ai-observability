# Jiuwen 两形态可观测差距与落地方案（Python 高码 / Studio 低码）

日期：2026-10-20　口径依据：`71 总体设计`（G0–G6 门）、`jiuwen-acceptance-workplan-20261011`（验收案状态）、本仓实码与 disposition manifest。

## 0. 结论先行

| 形态 | 一句话距离 | 剩余工作量（我方） | 卡点性质 |
|---|---|---|---|
| **Python 高码（jiuwenswarm）** | **接入代码约完成一半，验收为零** | 做到"五页面能关联"≈3–5 pd；做到可签（G-PY）≈17–25 pd | 一半在我方（指标对账、验收），一半在上游（默认遥测关闭、键分叉） |
| **Studio 低码（agent-studio）** | **摄入代码约完成六成，闸门卡在上游** | 5–7 pd（含验收），前提是上游能产 `mode=1` 与会话键 | **硬依赖上游**：workflow 轨恒 `mode=0`、无会话键，生产口径无法签 |

一句话：**Python 是"接得上、还没验"；Studio 是"验得了、接不进去"。**

---

## 1. 现状证据（都在本仓可查）

### 1.1 Python 高码

| 层 | 已有 | 位置 |
|---|---|---|
| 上游 trace | Python `agent-core` 提供 OTel trace（agent/llm/tool/team 语义、轨迹 v2），**不产 metrics** | 上游仓 |
| 上游 metrics/logs | `jiuwenswarm/telemetry/`：21 条 metrics、logs、provider/rail 扩展；**默认遥测关闭** | `D:/GitHub/jiuwenswarm/jiuwenswarm/telemetry/` |
| 我方接入包 | `bank_obs` 扩展：`provider_ext` / `rail` / `session_sink`(23KB) / `context_bridge`(10KB) / `masking` / `preflight` | `adapters/openjiuwen-python/bank_obs/` |
| 指标对账 | manifest：`source_metric_rows=21, mapped=7, unmapped=14, cases=8` | `observability/backend/src/main/resources/semantic-mapping/openjiuwen-disposition-v1.json` |
| 验收状态 | `OJ-PY-01/03/04/05/06 = NOT_RUN/LOCAL`，`OJ-PY-02 = BLOCKED/EXTERNAL`（客户 Collector） | `docs/reviews/observability/jiuwen-acceptance-workplan-20261011.md` |

### 1.2 Studio 低码

| 层 | 已有 | 位置 |
|---|---|---|
| 上游数据 | **零 OTel**；执行事实在 Studio 自己的 DB（`trace_summary` / `trace_detail` 两表，含节点 span、父子、source/loop、token、session） | `agent-studio/backend/openjiuwen_studio/{models,schemas}/trace_*.py` |
| 轨 A 探针 | 已完成：`PARTIAL_PROBE_PASS`，SP-A–H 已签；SQLite + Chroma、前端未启动、`llm_used=false` | `docs/tests/observability/Studio轨A完整依赖与原生后端复验报告-1006.md`、`evidence/jiuwen-manual-safety-20261007/studio-measurement-summary.json` |
| 我方摄入 | `LowCodeTraceIngestService` + `JdbcStudioTraceSource` + `StudioReaderCoordinator`，含 3 个测试 | `observability/backend/src/main/java/com/observability/studio/` |
| 验收状态 | `OJ-STUDIO-01..06 = BLOCKED / PHASE2` | 同上 workplan |

---

## 2. Python 高码：差什么

| # | 缺口 | 影响 | 归属 |
|---|---|---|---|
| PY-1 | 指标 14/21 未映射（3 等目录 ID、7 需目录裁决、1 等 gauge 契约、2 等事实契约、1 等 token 归属） | 指标页只能亮 7 条，OJ-PY-05 无法签 | 我方（需目录裁决） |
| PY-2 | 6 个验收案全未跑 | 无端到端证据，五页面关联未证 | 我方 |
| PY-3 | 业务终态 Profile 无 Python 实现（首批只有 Java `finance` Rail 与 icbc SSE/receipt） | 交易成功/失败、终态回放缺 Python 侧真值 | 我方 |
| PY-4 | **工具业务结果（Java 刚做的 `ToolResultEvidence` 八字段）Python 无对应** | 五案消费在 Python 侧是空白：拿不到 `ok=false + code`、`CANCELLED` | 我方 + 上游 Rail 钩子 |
| PY-5 | 默认遥测关闭 | 不显式开 `OTEL_ENABLED` 就零数据，易被误判"平台没数据" | 上游（我方用预检阻断兜底） |
| PY-6 | 会话键 / token 键与 Java 分叉 | 同会话跨语言串数或对不上 | 上游渐进双写 + 我方兼容 |
| PY-7 | 上游 `dev-stable` 存在 force-push | 证据易失效，必须锁 commit | 流程 |

**距离判定**：W3 原估 18–26 pd，接入包与可靠事件骨架已落地（约 40–50%）。剩余 ≈ 10–15 pd 开发 + 3–5 pd 验收。G-PY 硬门未过。

---

## 3. Studio 低码：差什么

| # | 缺口 | 影响 | 归属 |
|---|---|---|---|
| ST-1 | workflow 轨 **`mode` 恒为 0** | 不能纳入生产发布口径，G-STUDIO 的 mode 闸门无法满足 | **上游** |
| ST-2 | workflow 轨**没有会话键** | Session Replay 只能 `WAITING_SOURCE`，不得拿 `trace_id` 冒充 sessionId | **上游** |
| ST-3 | 第二通道 PII 未验（DB 正文仅截断未脱敏） | 低码摄入可能把明文带进平台 | 我方 |
| ST-4 | 可变行终态复访 / 游标语义未验 | 终态可能读不到或被改写 | 我方 |
| ST-5 | 静态 DSL 版本与实走 span 关联未验 | 拓扑图可能是"猜的"，不满足 OJ-V5 | 我方 |
| ST-6 | 生产源 DB、身份归属、ACL、查询 API、控制台 UI 未接 | 只能探针，不能产品化 | 我方 + 上游导出 API |
| ST-7 | run18 源码 = 上游 HEAD + 10 个未提交补丁 | 不能宣称干净上游 | 流程 |

**距离判定**：W7 原估 6–9 pd，摄入三件套与测试已在（约 60%）。剩余 4–6 pd 我方工作，**外加不可控的上游 `mode=1`/会话键改造**。没有 ST-1/ST-2，OJ-STUDIO-01..06 永远签不了。

---

## 4. 落地方案 A：Python 高码（4 步，17–25 pd）

### P0 证据冻结（1 pd）
- 锁 `jiuwenswarm` 与 Python `agent-core` 的 commit（四元组），生成 Compatibility BOM。
- **复算 21 条 disposition**：现行 manifest 是 `7 mapped / 14 unmapped / 8 cases`，而 `71 §2.3` 写的是 `8/13/9`——两者差 1 条（`MAPPED_BY_TOKEN_TYPE` 计法不同）。**先统一口径再谈进度**，否则所有指标数字都不可信。
- 产出：`python-obs-bom.json` + `disposition-复算.json`。

### P1 装配点亮（3–5 pd）
- 把 `bank_obs` 装进目标 workspace（`RailManager.import_extension`，不 fork 上游）。
- 打开 `OTEL_ENABLED`；用 `preflight` 在开关关闭时**明确阻断并指出开关**（对应 OJ-PY-01，禁止误报"平台无数据"）。
- 跑一次真实/确定性 `agent→tool→llm→terminal` 流，验证 session/trace/log/metric/fact 可按 ID 关联（OJ-PY-03、OJ-PY-04）。
- 出口门：**一条业务流在五页面可往返**。

### P2 指标与可靠事实（5–8 pd）
- 14 条未映射逐条给 disposition：`MAPPED` / `QUARANTINED`（拒收并留台账）/ `UNSUPPORTED`（写原因）；禁止"先亮后补"。
- `session_sink` 落可靠事实（会话、轮次、业务结果、审计），trajectory/context 走事实出口，**不进高基数 metric label**。
- 出口门：OJ-PY-05 双端对账（21 条逐条有去向）、OJ-PY-06。

### P3 业务终态与工具结果（5–8 pd）
- Python 侧 `TerminalOutcomeAdapter` Profile：Rail `after_invoke` + SSE 终态，产出业务 receipt 语义（成功/失败/取消/超时），与 Java 侧同构。
- **把 `ToolResultEvidence` 扩到 Python**：字段对齐 `invocationId/agentId/toolCallId/toolName/ordinal/ok/code/status`；采集点 = Rail `after_tool_call` 的 tool result Map，口径与 Java 一致（只认精确 `Boolean.FALSE`+非空 code，或精确 `status=CANCELLED`），不读 metadata/模型 JSON。
- 出口门：一条"工具失败 + 业务取消"的流在 Python 侧能给出与 Java 同形的证据。

### P4 验收（3 pd）
- OJ-PY-01..06（OJ-PY-02 客户 Collector 记 `BLOCKED/EXTERNAL`，不算失败也不算通过）。
- OJ-E2E-01/04/05；Python/Java 同语义 fixture 对账。
- 出口门：G-PY。

**风险**：上游 force-push（锁 commit）；客户 Collector 不受控（单列外部阻断）；Python 与 Java 键口径分叉（先双写、后收敛）。

---

## 5. 落地方案 B：Studio 低码（3 步，5–7 pd + 上游依赖）

### S0 探针复用（0.5 pd）
- 直接复用 run18/19 的 `manifest.json`、schema fingerprint、SP-A–H 结论，不重跑安装。
- 产出：`studio-baseline.json`（source head `ba3826e6`、dialect `sqlite`、两份 fingerprint）。

### S1 生产摄入（3–4 pd）
- `LowCodeTraceIngestService` 接**生产源**（MySQL 方言），按游标读 `trace_summary`/`trace_detail`；处理可变行终态复访。
- **mode 闸门**：只接 `mode==1` 的 workflow；`mode==0` 明确拒收并计原因（这条决定 OJ-STUDIO 能否签）。
- 第二通道独立 PII 测试（DB 正文当前只截断未脱敏）。
- 出口门：TC-MODE、TC-LCSEC。

### S2 语义与拓扑（2–3 pd）
- 静态 DSL 版本 ↔ 实走 span 关联（只认真拓扑，不从时间顺序猜）。
- `component_type` / `source` / `loop` 投影；长 ID、canonical 查询。

### S3 验收（2–3 pd）
- OJ-STUDIO-01..06 + 拓扑投影 + UI 缺失态（capability status/reason）。
- 出口门：G-STUDIO。

**硬前提（必须先跟上游谈）**：
1. workflow 轨能产 `mode=1`；
2. workflow 轨写会话键（否则 Replay 永远 `WAITING_SOURCE`）。
这两条不解决，S1 的闸门只能一直拒收，方案只能停在"探针级"，**不能对外称低码可观测已支持**。

---

## 6. 共用底座与排序建议

两套形态共用同一套平台能力，**先做共享项收益最大**：

| 共享项 | 为什么先做 | 依赖 |
|---|---|---|
| 指标 disposition 口径与拒收台账 | Python 14 条、Studio 全量都要走同一套 | 目录 ID 裁决 |
| 掩码单源生成（Collector 多文件） | 低码第二通道、Python 出口都要用 | L-6 |
| 会话复合身份（systemKey+sessionId） | 两形态都会撞"同 session 串数" | L-2 |
| 五页面 capability status/reason | 两形态都要显示"为什么没数据" | W6 |

**建议顺序**：P0 → S0（都快）→ P1（Python 点亮，最快见效）→ S1（Studio 摄入，卡上游就停）→ P2/P3 → S2/S3 → P4。

---

## 7. 口径纠偏（必须记录）

- `71 §2.3` 写 `profile_mapped_rows=8 / unmapped=13 / cases=9`；
- 现行 manifest 实为 `7 / 14 / 8`（`MAPPED 6 + MAPPED_BY_TOKEN_TYPE 1 = 7`）。
- 差异原因：`MAPPED_BY_TOKEN_TYPE` 是否计入"已映射"。**开工前必须用 `jq .mapping_summary` 复算并固定**，否则进度会虚高 1 条、缺口低报 1 条。

## 8. 未确认项

- Studio 生产源是 MySQL 还是继续 SQLite（决定 S1 方言与游标实现）。
- Python 侧 `TerminalOutcome` 的首批 outcome 选哪条真实链路（决定 P3 的 fixture）。
- 客户 Collector 的交付窗口（OJ-PY-02 唯一外部阻断）。
