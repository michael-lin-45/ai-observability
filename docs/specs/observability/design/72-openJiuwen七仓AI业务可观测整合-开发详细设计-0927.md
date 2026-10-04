# openJiuwen 七仓 AI 业务可观测整合开发详细设计

| 项 | 值 |
|---|---|
| 版本 | v1.20（2026-10-03 上游七仓变更影响评审落文：§B1 判版双处与 BOM 远端 tip 要求、§D1 方案 B、§D4.1 studio-2.0 适用边界、§M OJD-52～55；权威见 `00` R-51～R-53 与 `71 v2.4` OJ-DD-16。v1.19 = L-8～10本期落地整改；现行 §N.5–N.10） |
| 历史版本说明 | v1.17（2026-09-30 三批：**§D4.1 轨 A 读法更正**（工作流不写 `trace_detail`，改读 `workflow_execution` 与 `workflow_execution_details`；`mode` 恒 0 ⇒ I-7 闸门对轨 A 全量拒收；会话键结构性缺失按 `WAITING_SOURCE`）与 **§D4.2 Studio 后端环境合同**（`SP-A` 前置键、`uv` 无锁文件、`INDEX_MANAGER_TYPE` 默认 `milvus` 陷阱、sqlite 无 `trace_summary` 迁移、登录限流 10 次/60s/IP），权威见 `00` R-42；本机 `preflight` 实测判 `BLOCKED`。v1.16 = §F4 与 §N.2.2/N.2.4/N.2.5 按 `00` R-41 **二分口径**订正空 `systemKey` 语义，并更正对 `55` 的章节指针（实为 §6/§8，非 §5.3）。v1.15 = 新增 §N B1 施工级详设、§L 完成口径基数订正 92→94、OJD-51） |
| 修订范围 | §N.5–N.10：迁移、回滚、完整查询链、L-1/3/6e与进度；L-8～10落实到文件、接口、状态流、施工任务与验收断言，不直接延期；不是开工或验收通过声明 |
| 日期 | 2026-10-03 |
| 方案修订时状态 | B1部分完成，P1安全/身份/迁移返工及共享UI待实施；完整94/135/SP8未签收。旧“本批仅文档”属历史执行状态 |
| 当前执行状态 | Task1–4历史证据及H2尾项已验，MySQL阻塞；前包反馈/Trace归属与899/816/平台19保留。本包N.13/OJD-62补原生注册隔离、源身份/日志、独立JDBC门，定向5/7/2绿；原始Swarm UI正常回合纵对账1/1 exit0，facts2/turn1、同trace树9/业务瀑布2/日志2。完整正文、模型语义与业务矩阵尚缺，不是Finance receipt/客户Collector。Studio backend-only预检阻塞；Task5/6完整矩阵与Task7–8/94/135/SP8未收口；现行进度以N.13及原生对账报告为准 |
| 历史状态快照 | **已获施工授权；Python Trace/Replay、Java develop Workflow Trace list/detail、Java Runtime `.16` 真实服务请求→Trace + SQLite outbox SessionEvent→Replay API/UI 均有本地证据；Runtime `.1.3` / Core `.16` 请求 HTTP 200，同 session Trace/Replay 各 1 条，Trace 4 spans、树/瀑布可见，outbox SENT。agent-solution AgentCore 扩展全量 367 tests（0 failure/error、5 skipped）与 package 通过；本地 backend 无排除全量 652/652、Vitest 672/672；单位换算/指标对账回归 31/31、时钟/拒收回归 16/16，前端 skew 定向 17/17。Handler 装饰只匹配精确默认类并保持同一 Agent，自定义子类不包裹。Runtime Run View 仍无 graph definition、WAITING_SOURCE 展示修复待确认；producer 尚未登记、user/system/intent 归属 unknown；Agent turn 不等于业务 receipt。日志筛选 H2 3/3 + 合成 `/logs` API/UI E2E 1/1；system-scope ACL、Finance Rail-SSE、Studio 生产 DB/query 接线及完整 94/T0 逐案验收仍未完成** |
| 上位设计 | `71-openJiuwen七仓AI业务可观测整合-总体设计-0927.md` |
| 共享契约 | `55`/`56`；本文不复制 T0 DDL/profile schema |
| 测试 | `openJiuwen七仓AI业务可观测整合-测试方案/测试用例-0927.md` |

> **当前状态覆盖上表历史快照**：B1 已完成复合身份主体投影、日志/Trace/Session 主查询的部分 scope 接线、HTTP 404、scope 管理、迁移探针及 receipt 字段守卫。2026-10-03 质量复核重跑后端无排除全量 **764 tests / 0 failure / 0 error / 0 skipped，149 suites**，前端 AuthShell/permissionModel **29/29（2 files）**；这些不是完整 OJ/T0 或原生 Jiuwen 前端验收。仍有启动播种扩授、辅助查询与洞察泄漏、Bridge 裸键写入、旧库迁移及合法撞号重启等 P1，见 §N.6；**G-QUERY/G-T0/B1 不签收**。正式基数 OJ **94**、T0 **135**、Studio 探针 **8** 独立；本次仅更新文档，未开展新一轮业务 HTTP/浏览器测试。

---

## A. 模块边界与依赖方向

```text
adapters/openjiuwen-*  ──> canonical contracts ──> existing ingest ports
       │                         │                         │
       ├─ Python extension       ├─ identity              ├─ OTLP parser
       ├─ Java bridge            ├─ semantic kind         ├─ SessionEvent ingest
       ├─ lifecycle source       ├─ reliable fact         ├─ topology store
       ├─ terminal outcome       ├─ external sink config  ├─ external exporters
       └─ Studio reader (P2)     └─ disposition           └─ existing query ports
```

依赖纪律：

1. adapter 可以依赖 canonical contract，canonical contract 不依赖具体 OpenJiuwen 包。
2. 前端不识别 `producer_flavor` 决定布局；后端返回归一模型与 capability status。
3. adapter 不直接写页面专用表；经现有 ingest/query port 落库。
4. `55/56` 的系统、profile、拒收、PII、容量、时钟合同为共享底座。

建议新增目录（施工期再创建）：

```text
adapters/
  observability-spi/             # 框架/业务无关合同
  openjiuwen-python/
  openjiuwen-java/
  lifecycle-source-openjiuwen/   # Rail 等 source adapter
  terminal-outcome-sse/          # SSE 等 outcome adapter
  outcome-profiles/              # finance/icbc 等领域判定；不反向依赖公共 SPI
observability/backend/.../openjiuwen/
  OpenJiuwenEnvelopeNormalizer
  OpenJiuwenSessionAliasResolver
  OpenJiuwenMetricDispositionRegistry
  LowCodeTraceIngestService        # Phase 2
```

---

## B. Compatibility BOM 与启动校验

### B1. BOM 模型

```yaml
compatibility:
  producer_flavor: oj-python-highcode
  service_language: python
  source_repo: jiuwenswarm
  source_ref: dev-stable
  source_commit: <full-sha>
  source_version: 0.2.x
  fetch_depth: 1
  source_schema_version: telemetry-v1
  mapping_profile: openjiuwen-python-v1
  required_capabilities: [traces, metrics, logs, reliable_session]
```

启动硬校验：

- `producer_flavor`、语言、schema version、profile 组合必须在 allowlist；
- profile 引用目录 ID 全部存在且状态允许摄入；
- 62 个 `openjiuwen.*` 键全部归档；6 个工具内容同义键整组覆盖；
- 21 个源 metric 全部在 disposition manifest 中且无重复 owner；
- 不支持的版本拒绝启动或进入 `QUARANTINED`，不得默用最近 profile。

**★1003 BOM 工具与判版补正（`00` R-52，OJD-54）**：

- 生成器 `scripts/observability/openjiuwen_compatibility_bom.py` 现只读 `rev-parse HEAD`、从不查远端 ⇒ 三个 Python 仓远端已漂到 09-30，它仍报旧 tip 且状态 `RECORDED`（结构性看不见漂移）。修复 = 每次运行补 `git ls-remote` 远端 tip 比对并输出 `DRIFTED` 标记；属我方工具、不动生产代码，随 B1 后续包实施。另须修正其把 `agent-core-java@dev-jiuwen` 报成 `0.1.17` 与交付基线 `.16/930` 的披露不一致。
- **SDK 判版双处规则**：`openjiuwen-agent-core@dev-stable` 存在双版本真相（`pyproject.toml` = 0.1.16，远端 tag = v0.1.19；浅克隆本地 tag 只见 v0.1.9）⇒ 四元组 `version` 字段必须同时记录两处并标注来源。
- **Java 升级硬约束**：`agent-runtime-java@2e8be0d5` pom 的 `0.1.16` 出现在 properties 与 dependencyManagement **字面量两处**，`-Dagent-core.version` 覆盖无效；升 `.17` 必须改 pom 两处并重跑双线对照（仍按 OJ-DD-14 另批）。
- 基线四元组刷新值见 `00` R-52④（core-java develop=`7d06e39a`、runtime-java develop=`c42eea2b`、core-python dev-stable=`8089b291d`、runtime=`bcc6b66`、swarm=`78e161752e`、solution main=`12735f553`/common=`68fcb1c31`、studio develop=`ba3826e` 零漂移）。

### B2. Profile 选择

| flavor | 选择条件 | profile |
|---|---|---|
| `oj-python-highcode` | Python + agent-core/jiuwenswarm schema | `openjiuwen-python-v1` |
| `oj-java-develop` | Java + tracerotel schema | `openjiuwen-java-v1` |
| `oj-java-finance` | finance lifecycle source + icbc terminal outcome envelope | `openjiuwen-finance-v1`；仅 source/outcome Profile，公共 SPI 不含应用类型 |
| `oj-studio-db` | Studio table schema fingerprint | `openjiuwen-studio-v1` |

现有 `openjiuwen-v1.yaml` 在迁移期可作为 Python alias，但最终须显式 flavor 化；禁止一个 profile 同时解析 Python repr 与 Java JSON 而不声明 value format。

---

## C. Canonical contracts

### C1. Envelope

```text
CanonicalObservationEnvelope
  systemKey, producer, producerFlavor, serviceLanguage
  sourceRepo, sourceSchema, sourceSchemaVersion
  traceId?, spanId?, parentSpanId?
  sessionId?, turnId?, graphRunId?
  observedAt, sourceEventAt?
  mappingProfile, samplingState, maskingPolicyVersion
  payloadType, payloadRef
```

不要求所有入口物理保存完整 envelope，但必须能从持久化字段或 provenance 重建上述关键维度。

### C2. 会话别名解析

优先级是“已注册 schema 的确定规则”，不是通用猜测：

| flavor | 接受的原始键 | canonical |
|---|---|---|
| Python | `openjiuwen.session.id`、已登记的 session attribute | `session_id` |
| Java develop | `session.id`（平台查询键；Java adapter 同时保留 `openjiuwen.session_id` 供旧消费者兼容） | `session_id` |
| Java HTTP 边界 | `conversation_id` | `session_id`，保留 `source_key=conversation_id` |
| Studio (`studio-trace-v1`) | `trace_summary.inputs` JSON 对象内文本字段 `conversation_id` | `session_id`，保留 `source_key=conversation_id`；缺失/非文本则不关联 |

冲突规则：同一 envelope 同时出现两个非空且值不同的会话键，进入拒收台账 `CONFLICTING_SESSION_ALIAS`，不得任选一个。

全局身份：`SessionIdentity(system_key, producer, session_id)`。`SessionMaterializer`、repository 查询和前端 deep link 均以此为边界；对旧 URL 只在唯一命中时兼容。

### C3. ReliableFact

```text
ReliableFact
  event_id              # 全局幂等
  fact_type              # SESSION/TURN/BUSINESS/AUDIT/EVALUATION/TRAJECTORY/CONTEXT
  system_key, producer, producer_flavor
  session_id?, turn_id?, trace_id?, graph_run_id?
  sequence?, epoch?
  occurred_at, recorded_at
  schema_version
  payload                # 入库前已掩码/加密，受类型 schema 校验
```

trajectory/context 事实必须保留 `event_id/sequence/epoch/recorded_at` 与 compaction 因果引用；乱序可重排展示，但原时间与顺序字段不改写。

JDBC ReliableFactPublisher 在调用时先用稳定幂等键持久化已治理 payload，再尝试投递；可重试失败留在 outbox，应用可选启用有界定时恢复。恢复调度仅在宿主显式注册真实 publisher/transport 时创建，按 batch-size 扫描 due 或过期 lease，关闭开关可停用；不在平台内置空 transport，也不把定时扫描等同于具体业务 producer 已接线。

### C4. Lifecycle 与 Terminal Outcome 合同

```text
LifecycleEvent
  event_id, operation_id, attempt_id
  event_type            # RUN/MODEL/TOOL/AGENT_HANDOFF/RETRY
  phase                 # STARTED/COMPLETED/FAILED/RECOVERED/EXHAUSTED
  trace_id?, span_id?, session_id?, turn_id?
  occurred_at, source_schema_version
  attributes            # 已按白名单与掩码策略治理

TerminalOutcome
  event_id, operation_id, attempt_id
  state                 # ACCEPTED/SUCCEEDED/FAILED/CANCELLED/TIMEOUT/UNKNOWN_TERMINAL
  terminal_source       # SSE/WEBSOCKET/MQ/RECEIPT/POLLING
  business_code?, error_class?, duration_ms?
  receipt_ref?, occurred_at, schema_version
```

接口职责：

- `LifecycleSourceAdapter`：把 Rail、callback、interceptor 等框架事件转为 `LifecycleEvent`，不得判断某个银行的最终业务成功。
- `TerminalOutcomeAdapter`：只解析传输载体并保留原始终态 provenance，不以 HTTP 200、流关闭或 UI 卡片状态推断成功。
- `OutcomeProfile`：按 `business_domain + source_schema_version` 把 terminal payload/receipt 解释为 canonical state；应用专用 DTO 只允许存在于此层。
- `ContextCarrierPort`：传播 `trace/session/turn/operation/attempt/event`；`ReliableFactPublisher` 负责幂等、对账和持久化。
- 公共 SPI 的编译依赖检查必须证明不存在 `finance`、`icbc_shanghai` 包；用第二组 callback+MQ/receipt fixture 验证无须修改公共合同。

---

## D. 四条 adapter 设计

### D1. OJ-PY

沿用 `51/52/59` 的免 fork 路线：

- `bank_obs` 扩展包由 `RailManager.import_extension` 装载；
- 官方 `TelemetryProviderExtension` 指向客户侧 Collector；
- `OTEL_ENABLED=true`、采样 1.0、三信号 endpoint 通过 G-OTEL-1；
- `OTEL_REDACT_PROMPTS/COMPLETIONS=false`，内容进入我方档④掩码；
- Session/业务终态进入 ReliableFact/SessionEvent，不从 trace 猜；
- trajectory/context 通过可靠事件 sink 输出，不塞入高基数 metric label。

**★1003 方案 A/B 二选一（`00` R-37，OJD-55；清单见 `71 §3.7`）**：一期默认仍走 **方案 A**（官方 provider → 客户 Collector `encoding: json` 出口 → 我方 `OtlpV1Receiver`，本节上文口径不变）；新增 **方案 B** = 上游 dev-stable 官方 OTLP/JSON 编码器 `openjiuwen/extensions/observability/otlp_codec.py`（`encode_span_to_otlp_json:53`、hex 改写 :18-40、`:83` 快照）直发我方 `/v1/traces`。方案 B 仅作**探针级选项**：编码器存在 ≠ 远程投递接线可用，端到端（认证、部分失败、重试、三信号一致性）未经证实前**不得切换默认**；启用须在 BOM 记录四元组与探针证据，测试侧子检查见测试用例 1003 附录（1003-PY-PLANB）。

### D2. OJ-JAVA

- `agent-core-java@develop` trace 经其 OTel 扩展输出；`agent-solution` 只负责装配。
- 装配时显式关闭源端不可逆 SHA-256/截断，PII 在我方统一策略处理；若客户要求源端脱敏，则 capability 声明 `content_replay=DEGRADED_SOURCE_REDACTION`。
- usage 多键双写先规范化再去重；去重键至少含 trace/span/metric semantic/period。
- Micrometer 运维指标进 `oj.runtime.*` 目录域，不与 AI token/agent 指标混算。
- Spring Boot 4/OTel BOM 与我方 Boot 3 后端解耦：只经 OTLP/HTTP 契约，不把对方依赖引入我方 backend pom。
- `OtelWorkflowHandler` 与 `OtelAgentHandler` 双写通用查询 alias `session.id`；保留 `openjiuwen.session_id` 作为兼容属性，但平台关联不得依赖该未进入 `openjiuwen-v1` governed inventory 的旧键。
- `agent-solution` 的 `OtelJiuwenCoreAgentHandler` 在 AgentCore `query` 与 `streamQuery` 终态处可选调用 `JavaSessionEventBridge`；`session_id` 来自请求的 `conversationId`，trace 只取当前有效 OTel `trace_id`，正文不从 request/response 复制。配置 `openjiuwen.service.otel.session-events.enabled=true` 后，SQLite WAL outbox 先持久化 `TURN_COMPLETED/TURN_FAILED`、`duration_ms`、稳定 `event_id`、`turn_id` 与 per-session sequence，再由独立 delivery worker POST 到配置的 SessionEvent ingest endpoint；同一 event ID 跨重试不变，退避有上限，只有 ACCEPTED/DUPLICATE 且 ACK event ID 匹配才标记 SENT，永久 4xx 进入 DEAD。能力默认关闭，缺 endpoint/token 时 fail startup；遥测失败不得中断 Agent query/stream。
- 该 producer 只表示 Agent turn 执行是否完成，不代表转账/交易成功；交易真值仍由业务侧 `TerminalOutcomeAdapter` 基于最终 receipt 给出。测试 producer 需登记到 `obs_system_producer` 才能获得 canonical system attribution；缺登记时平台必须保持 UNKNOWN，不得猜系统。

### D3. OJ-LIFE（公共能力；Python Rail + Java finance Rail 为首批 source）

- Python `agent-core@dev-stable` 的 `AgentRail` 11 个 async 钩子与 `harness/observability/rail.py` 是独立 LifecycleSource 候选；须验证安装扩展、上下文关联、异常/重试、关闭时无副作用。Rail 事件不能代替业务权威终态或交易 receipt，G-LIFE 同时保留 source 与 outcome 两门。

- `agent-core-java@finance` 不假设存在 tracerotel；其 `AgentRail` 仅实现 `LifecycleSourceAdapter`，把 10 个生命周期钩子转换为 canonical event/span/metric candidate。
- 北向 SSE 只实现 `TerminalOutcomeAdapter`；`success/error/execution_time` 与 receipt 由 `icbc_shanghai` Outcome Profile 解释后写 ReliableFact，并用 `event_id/operation_id/attempt_id/trace_id` 与 lifecycle 对账。
- 具体工具空壳不作为埋点 owner；公共 SPI 不引用 `finance` 或 `icbc_shanghai` DTO、Service、状态枚举和 endpoint 常量。
- `agent-runtime-java@icbc_shanghai` 的 headers/query/path/body 进入任何日志或属性前先治理；该要求属于通用 terminal adapter 安全合同，不是工行特例。
- 交易成功以最终业务 receipt/terminal result 为准；HTTP 200、SSE 关闭、表单提交或卡片出现均不是成功证据。
- 新增 WebSocket/MQ/轮询或其他框架 Rail 时，只增加 source/outcome adapter 与 Profile，不修改 `ReliableFact`、查询 API 或页面模型。

### D4. OJ-STUDIO（一期后端/API-only 轨 A 探针；Phase 2 生产接入）

**锁 1 已裁决为“丙”且按用户文字执行：仅启动原版 Studio 后端，不构建也不启动 Studio 前端，`vite dev` 同样不运行。锁 2 先走无 LLM key 的轨 A。**评估文档把“只起后端”和“用 `vite dev`”放在同一选项，后者实际会启动前端；现行口径以前者为准。轨 A 使用 `start→code/variable→condition→http→end` 的确定性工作流，只调用本地隔离的只读测试服务或无副作用 fixture，不发送真实交易。

一期探针按以下可复跑合同实施，成功与失败均留原始证据：

1. 在隔离 SQLite/Chroma 环境启动原版 Studio 后端，记录 commit、配置脱敏摘要、依赖安装/启动退出码、监听地址、进程资源；不执行任何前端构建/开发服务器命令。
2. 修正现有 JSON 草案：移除真实转账调用；如保留 `/api/bank/chat` 路径，必须有合法 `sessionId`、鉴权、SSE/响应解析且只发无副作用查询。优先指向本地确定性只读 fixture，校验正/负两条 condition 分支。
3. 通过正式认证流程取得测试身份，按 `POST /workflows/import` 的 multipart 文件与 `space_id` 合同导入；读取导入后的 workflow/version/节点 ID，重新核对 refs 与 edges。未经导入、校验和保存成功，不称“画布 Demo 可运行”。
4. 通过后端工作流执行 SSE API 发起两条确定性输入，记录 run/trace/session/branch 关联、完整或异常终态；断线/重试单独负测，不能以 HTTP 200 或 SSE 关闭代替业务成功。
5. 通过 evaluation API 建 task→run→result；核对 result 与执行记录及 `trace_summary/trace_detail` 的稳定关联。当前 routing validator 只验证 IF 节点存在，实走分支须从实际执行节点/边与 fixture 输出独立断言；若随机 trace ID 覆盖导致无法 join，记 FAIL/待整改。
6. 源库只读核查 `mode/status`、`business_id/business_version`、detail parent、正文截断标记与 PII；调试态 mode=0 不计生产指标。该探针不写我方生产平台、不签 OJ-STUDIO 六条或原生 Studio 前端 E2E。

一期若只证到后端 API/源表，应在报告中写 `BACKEND_PROBE_PASS`（仅探针状态），原生 Studio 画布点击、我方五页面及生产接入均仍为 `NOT_RUN/NOT_IMPLEMENTED`；以后宣称全量端到端完成，须另开真实前端门。

`LowCodeTraceIngestService`：

1. 按 `(source_instance, trace_summary.id)` 游标读取，保留高水位与失败重试；
2. 读取 summary 后批取 detail，原子投影一个 trace；缺 detail 时进入 quarantine，不提交游标；
3. `mode==1` 才进入生产指标；0/2 的被挡数量可见；workflow 发布路径在当前 Studio 源码未见明确 `mode=1` 写入，不能用 Agent 的正例替代 workflow 生产验收；若确认缺失，优先在上游 Studio 执行语义处修正，reader 不推测/强改 mode；
4. `status=interrupted/start/running` 不进成功/失败分母与终态时长；
5. `input/output/attributes` 在转换器出口经过同一 `IngestMaskingPolicy`；
6. 微秒/毫秒按字段合同转换一次；负耗时按 I-8 记账不修数；
7. `component_type → semantic_span_kind`；source/loop 字段投影 `graph_topology`；
8. schema fingerprint 改变时停止本批读取并返回 `SOURCE_SCHEMA_DRIFT`；宿主调度/告警层必须将该状态升级为告警，禁止错位读取。
9. `JdbcStudioTraceSource` 是只读 source adapter：只查询配置 source instance 的两张表；schema fingerprint 覆盖数据库类型、表/列名/类型/长度，变化时 fail closed。该实现只在 H2 schema fixture 验证，未连接真实 Studio DB。
10. 会话只解析 `trace_summary.inputs.conversation_id`；上游无独立 `trace_summary.session_id` 列，不从 `trace_id`、`business_id` 或其他键猜测。（★0930 补：对**工作流轨 A** 这是结构性缺失而非偶发缺失，见下面 D4.1 第四条）

#### D4.1 轨 A 读法更正（★2026-09-30 盘上实测，权威见 `00` R-42）

四元组 `agent-studio @ develop @ ba3826e @ 浅克隆(grafted)`，以下每条都用 `grep`/`sed` 在盘上复核：

- **两条写入路径不是同一张表**：工作流执行**不写 `trace_detail`** —— `core/executor/workflow/workflow_runner.py:335` 的 `save_trace_detail` 处于注释状态，`:367`/`:374`/`:380` 与 `component/component_runner.py:188`/`:194` 给 `handle_stream_error` 传**空列表**；`save_trace_details` 的真实调用方只有 Agent 链路（`agent/agent_trace_utils.py:157`/`:244`）。工作流 span 落 **`workflow_execution` 与 `workflow_execution_details`**（`models/workflow_execution.py:14` 与 `:123`），分流点在 `core/executor/util/utils.py:500-516`（`save_execution_traces` 按 `WorkflowId` 与 `AgentId` 二选一）。
- ⇒ 上面第 9 条与本节步骤 5 的读表清单**按轨拆开**：结构树、瀑布、动态路径图对**工作流轨**取 `workflow_execution_details` 的 `invoke_id`、`parent_invoke_id`、`child_invokes_id`、`component_id`、`component_name`、`component_type`、`inputs`、`outputs`、`error`、`start_time`、`end_time`；**只有 Agent 轨**才取 `trace_detail`。"拓扑不必等 `workflow.updated` 快照"的结论**不变**（工作流轨 `source_ids` 实测零命中，父子边由 `child_invokes_id` 给）。
- **时间基准不同轨**：`workflow_execution.duration` 是毫秒（`:42`）、明细的 `start_time`/`end_time` 是 `DateTime`；`trace_detail` 才是微秒时间戳 ⇒ 转换器按轨别各换算一次，不得共用一条换算分支（负耗时仍按 I-8 记账不修数）。
- **工作流轨的 `mode` 恒 0 ⇒ 生产口径不可得**：`models/workflow_execution.py:35-36` 列默认 0，`core/executor/workflow/` 内无一处给该列赋值（该目录 `grep mode` 的 25 处命中全属 `response_mode`、`model*` 标识符与 `__pycache__`），summary 搬运处 `trace_summary_repository.py:868` 写 `mode=wf_exec.mode or 0`；`mode=1` 只存在于 Agent 链路默认值（`agent_trace_utils.py:76`、`trace_summary_repository.py:607`）；评测 run 复用同一 `WorkflowRunner`（`evaluation/evaluation_harness.py:406-452`）⇒ 评测样本同为 `mode=0`。**故 I-7 的 `mode==1` 闸门对轨 A 等于全量拒收**：探针即使全绿也只证到"通道可得"，不得写"生产可度量"，更不得拿 Agent 正例代签工作流。
- **轨 A 会话回放按 `WAITING_SOURCE` 呈现属预期**：`trace_summary.inputs` 由 `wf_exec.inputs` 原样搬来（`:871`），而 `conversation_id` 只是 `routers/execution.py:86` 的兄弟字段、`workflow_execution` 模型内实测 `grep conversation_id` **0 命中** ⇒ 按 I-4 与 R-27 保持无会话关联，**不得改用 `trace_id` 或 `business_id` 凑**。
- **★1003 适用边界（`00` R-42 补注，OJD-53）**：本节全部判据仅适用 **0.1.x 低码线（develop@ba3826e）**。上游另有 `studio-2.0-1030@c78f5e7b`：全仓 `ls-tree` 零 `trace_summary` 文件、目录重构、原生 OTel（`tracer_otel.py`）⇒ 若上游主线切 2.0，本节整条读表口径**作废重写**；2.0 只立项跟踪（BOM 增记状态行 + 上游主线切换/发版即触发重估），不立项施工，一期探针仍钉 develop@ba3826e。

#### D4.2 Studio 后端环境合同（`SP-A` 前置，缺任一项即 `BLOCKED`）

> **v1.18 解除条件补正**：无上游锁文件不等于永久不可启动。后续在隔离工作副本生成依赖锁/完整解析清单，记录上游 commit、清单 hash、`uv sync` 命令/退出码；不擅改上游工作树。有效启动配置可由进程环境或受控配置文件提供，**不得仅因无 `.env` 判阻断**；检查器须核验有效值、DB 可写绝对路径、端口和启动健康。缺复现证据/有效配置仍 BLOCKED。sqlite 无迁移文件不等于 `create_all` 后缺物理表；SP-G 按轨 profile 核对实际 DB 表集合，必需表缺失仍阻断，不提前豁免。下方 0930 preflight 是当时证据，未在本轮重跑。

执行载体：`test/observability/studio_backend_probe.py`（子命令 `preflight`、`plan`、`snapshot`、`probe`）与 `test/observability/studio_backend_probe_contract_test.py`；当次产物只落 `tmp/test/studio-probe/`（gitignore）。

- Python `>=3.11.4`（`backend/pyproject.toml:9`）；包管理 `uv`（`[tool.uv]`）。**仓内既无 `uv.lock` 也无 `requirements.txt`** ⇒ 依赖不可复现，必须把 `uv sync` 退出码与解析到的版本记进证据，否则 `SP-A` 判 `BLOCKED`。
- **CWD 必须是 `backend/`**：`core/config.py:104-107` 的 `env_file="../.env"` 按 CWD 相对解析，仓库根 `.env` 另由 `openjiuwen_studio/main.py:17-18` 显式 load。须预建 `logs/` 与 `logs/run/`（`conf/config.yaml:9,31-43`）。
- 启动必需键：`DB_TYPE=sqlite` 加 `SQLITE_DB_PATH`、`OPS_SQLITE_DB`、`AGENT_SQLITE_DB` 三元组；**`INDEX_MANAGER_TYPE` 必须显式设 `chroma`** —— 代码默认是 `milvus`（`memory_engine_start.py:44`）而 `.env.example:149` 写 `chroma`，且 `MemoryEngineManager.init()`（`main.py:156`）**无 try/except** ⇒ 不设该键即去找 Milvus 并起不来。Redis、MinIO、OBS、ES、Kafka、`plugin_server`、`sandbox_server`、LLM key 均**非启动必需**（懒加载或默认关）。
- 端口只走 `BACKEND_PORT`（默认 8000）与 `HOST`；**`main()` 不解析 argv**，Dockerfile CMD 里的 `--port 8000` 实际被忽略 ⇒ 探针命令序列里不得出现 `--port`。
- 方言仅 mysql、sqlite、none（`core/database.py:21-36`、`ops/config.py:81`），**无 PostgreSQL**。首启靠 `create_all` 建表；官方首启只要求 `alembic -n alembic_sqlite_agent stamp head` 与 `alembic -n alembic_sqlite_ops stamp head`，**不要求 `upgrade`**。**sqlite迁移文件里没有trace_summary**，但create_all可建物理表，SP-G按实际轨别/方言profile核查。旧“sqlite缺该表是预期、不得判漂移”作废；必需物理表缺失仍阻断，不以迁移源码缺表豁免。
- 认证：`POST /api/v1/auth/login`（OAuth2 表单，字段 `username`，`password` 可空），legacy 路径**不校验密码且用户不存在即自动注册并建 space**（`routers/auth.py:34-71`）；`space_id` 由 `GET /api/v1/spaces/` 取；鉴权**没有配置开关可绕**（目标路由一律写死 `Depends(get_current_user)`）；**登录限流 10 次/60s/IP**（`security_manager.py:13-14,126-141`）⇒ 反复重跑撞墙时按 `BLOCKED` 记录并给退避条件，不得改判 `FAIL`。
- 目标端点前缀一律 `/api/v1`（健康检查例外 `GET /api/health`）：导入 `POST /workflows/import`（multipart `file`、`space_id`、`validate_strict` 默认 false，`routers/workflows.py:607-613`；**必须回读响应里的新 `workflow_id`，不得沿用导出件旧 ID**）、执行 `POST /execution/workflow`（SSE，`ExecuteParas` 的 `space_id`、`id`、`version`、`conversation_id`、`inputs`）、评测 `POST /evaluation/create` → `/evaluation/task/add` → `POST /evaluation/run/start`（立即返回 run_id、后台执行）→ `GET /evaluation/run/{run_id}` 与 `GET /evaluation/results/{run_id}`、只读核查 `POST /execution/get_trace_summary_list` 等 6 个端点（`routers/execution.py:403-530`）。
- 凭据红线：探针 token 只经环境变量注入（`--token-env OBS_PROBE_TOKEN`），stdout 与落盘证据一律 `[REDACTED]`；目标地址白名单仅 localhost 且只读；每次执行必须把基址、端口、方法写进证据（`SP-C` 判据"未记基址即 `NOT_RUN`"）。

> **★0930 本机 `preflight` 实测结论：`BLOCKED`，未起后端。** Python 3.12.0 满足、`uv` 在位、上游四元组核对通过（`ba3826e`、shallow 与 grafted 均 true）；**卡在三件事**：仓内无锁文件（命中 0）、`.env` 不存在（`.env.example` 实测 92 个键名）、`INDEX_MANAGER_TYPE` 解析到代码默认 `milvus`。⇒ `SP-A` 判 `BACKEND_PROBE_BLOCKED`、`SP-B`~`SP-H` 全部 `NOT_RUN`，与 `验收账本-sp.md` 现状一致；解除条件就是上面 D4.2 的这三条。本机 Python 版本**不是**障碍，先前"可能要装 Python"的担心可以划掉。
11. `StudioProjectionStore` 的 `projectAndAdvance`/`skipAndAdvance` 是原子持久化端口；现已有 `JdbcStudioProjectionStore` 将 canonical projection、quarantine/disposition 和 source cursor 原子持久化，并以 H2 重启/幂等/冲突合同测试验证。生产启用仍需真实 Studio DB 连接与 schema profile 审批、reader 调度/漂移告警、平台查询/页面接线；该实现不写回 Studio 源库。
12. 当前 `readSummariesAfter(id>cursor)` 与 `start/running` 即推进游标的组合可能漏掉同一 summary 原行更新到 `finish/error`；先在真实 Studio DB 量测时序，再实现持久 pending/复访、终态重投影与版本化 hash，覆盖晚到 detail、重启、重复、超时告警，禁止把“插入即终态”的 H2 fixture 当作充分证据。
13. 当前 reader 摘要只取 id/trace/space/mode/status/duration/inputs，未取 `business_id/business_version`；投影也没有读取画布 DSL。二期须建立 `(source_instance,space_id,business_id,business_version)` 对应的不可变图快照，并将实际执行节点/边与该版本关联；未执行的边保留静态候选状态，不从 span 时间顺序推断。长外部 ID 无损映射、服务端 system ACL 与五页面共享查询是同批准出条件。
14. 评测结果的 trace ID 与源 trace ID 必须经原生运行验证可稳定关联；当前 harness 存在随机 `trace_id` 覆盖收集 trace ID 的代码路径，pattern validator 的 IF 存在性断言不能证明走了哪条分支。

> **★ 2026-09-29 补记：三条 Studio 实测陷阱（都会让已写用例白跑，必须进用例判据）**

**陷阱 ①（`mode` 只有 agent 路径可产 1）** —— `backend/openjiuwen_studio/models/workflow_execution.py:35` 实测为 `mode: Mapped[int] = mapped_column(Integer, default=0, nullable=False, comment='the execution mode: 0. debug run 1. release run 2. node debug')`，且**全仓 `git grep "mode=1\|mode = 1" HEAD -- "*.py"` 零命中** ⇒ 执行器**没有任何一处给 workflow 写 `mode=1`**，`create_trace_summary_from_workflow_execution` 直接抄 `wf_exec.mode or 0`。
⇒ 现行代码表明 workflow 当前很可能始终落 0，但“永远不会触发”超出静态取证。`TC-MODE` 用 Agent mode=1 仅验证过滤器正例；workflow 发布 mode=1 必须单独做真实原生运行测试，若仍为 0 则列上游缺陷，生产 workflow 指标保持 `NOT_IMPLEMENTED/WAITING_SOURCE`，不得借 Agent 样本签收。

**陷阱 ②（`trace_summary` 无 sqlite 迁移 ⇒ fingerprint 必须分方言）** —— 实测 `trace_summary` 仅在 `backend/upgrade/mysql/` 两份迁移中命中（`feat_v0_1_2_create_initial_database_schema`、`fix_extend_mysql_text_column_size_limit`），**sqlite 迁移零命中**；sqlite 环境靠 `main.py:114/151` 硬编码 `create_all` 建表。
⇒ **上第 8/9 条判据必须补**：`studio-trace-v1` 的 schema fingerprint **必须按数据库方言分基准**，否则 sqlite 环境会**误报 `SOURCE_SCHEMA_DRIFT`**；两方言的列类型也可能不同，fingerprint 需把方言作为 key 的一部分。

**陷阱 ③（执行是 SSE 且断开即 abort；单条 output 上限 10 MB 明文）** —— 实测 `backend/openjiuwen_studio/routers/execution.py:158 if await request.is_disconnected():`（客户端断开即 abort 执行）；`backend/openjiuwen_studio/core/executor/util/utils.py:11 MAX_OUTPUT_LENGTH = 10 * 1024 * 1024`，`core/scheduler/runner.py:98-99` 按该常量截断。
⇒ **路线 A reader / 掩码链路必须显式覆盖**：SSE 断连负例和大字段负例。源码限制是单条 output 文本长度并追加可见截断标记，不是“网关静默截整包”；须检测标记、记录 source truncation disposition，禁止把已截断正文说成完整回放，入平台前仍做 PII 掩码。

一期不启用此生产服务；Studio 后端轨 A 探针与原生 Studio 前端、我方 UI 准出分开计。UI 返回 `NOT_IMPLEMENTED/CHANNEL_NOT_BUILT`。Studio 无 OTel logs 返回 `WAITING_SOURCE/UPSTREAM_SIGNAL_ABSENT`。

---

## E. Metric disposition 与 recorder

### E1. Manifest schema

```yaml
source_instruments:
  gen_ai.skill.token.usage:
    disposition: CATALOG_EXTENSION_REQUIRED
    reason: token_counter_not_context_truncation_ratio
    owner: metric-governance
  gen_ai.skill.error.count:
    disposition: REJECTED_SEMANTIC_MISMATCH
    replacement_semantics: AGT-016{result=error}
  jiuwenclaw.request.duration:
    disposition: CATALOG_EXTENSION_REQUIRED
    source_unit: s
    target_unit: ms
    transform: multiply_1000_once
```

manifest 由工具生成，不手工声称“15 条已映射”。生成输入是 upstream spec + governed catalog；输出包含 hash，写入启动日志和测试证据。

### E2. 去重与 temporality

- 同逻辑 usage 多键出现时先按 alias group 合并；counter/gauge/histogram 不互换。
- cumulative/delta 显式声明；缺声明进入 `SOURCE_ONLY` 或拒收，不推测。
- source unit、target unit 与 transform 构成三元组，transform idempotency 必测。
- 目录扩项须经字典发布流程；未发布前保持 `WAITING_SOURCE`/`CATALOG_EXTENSION_REQUIRED`。

### E3. AI 洞察取数

AI 洞察只能通过 `MetricQueryPort` 和 read-only evidence snapshot 读指标；trajectory/context/audit 通过可靠事实只读端口。禁止直接查 adapter 私表，也禁止 legacy dual-write 只为点亮页面。

---

## F. Trace、拓扑与日志最小后端修正

### F1. 语义 kind

在 `TraceQueryService` 前形成唯一的 `semantic_span_kind`：

| 来源键 | 示例 | 归一结果 |
|---|---|---|
| `gen_ai.span.type` | agent/llm/tool | `AGENT/LLM/TOOL` |
| `gen_ai.operation.name` | chat/invoke/execute_tool | 按注册规则归一 |
| `openjiuwen.workflow.*` | workflow/node | `WORKFLOW/NODE` |
| Studio `component_type` | agent/tool/loop | `AGENT/TOOL/LOOP` |

列表查询按归一 kind/显式 source contract，而不是仅匹配本地 operation name。结构树保存未知 kind；瀑布只过滤真正不适合的内部 span，并显示排除原因计数。

列表候选 SQL 与 `TraceQueryService.normalizeSpanKind` 必须同口径：候选 SQL 只作召回预筛，覆盖已治理的 `gen_ai.span.type`、`gen_ai.operation.name`、`gen_ai.tool.name`、`ai.span.kind` 等标准语义键；不得依赖旧 operation 前缀，也不得把 `openjiuwen.invoke_id` 等私有关联键单独当作业务 Trace 信号。缺少 HTTP/L0 根时，列表 E2E 时长优先使用通用 Trace 根，保持与 Trace 详情对同一根 span 的口径一致，再退化为业务 span 时间窗。

### F2. 拓扑合流

`GraphTopologyPort` 读取优先级：

1. 版本化静态图定义；
2. Studio `source_ids/component_*/loop_*` 的确定关系；
3. trace 实际节点/边；
4. 仅作 UI 虚线的推断关系。

合流键：`system_key + graph_definition_id + graph_version + graph_run_id`。Trace 详情查询须读取 `GraphTopologyStore`，不能只从 span 的 `graph.definition` 属性取图。

### F3. 日志查询

`LogQueryController → LogQueryService → LogRepository` 的查询对象必须携带 `systemKey/userId/sessionId/traceId/timeRange`。每个非空过滤条件必须进入 repository predicate；未知 `systemKey` 不回退全集。返回 `applied_filters` 供 E2E 断言，避免 UI 有控件但后端无过滤。

当前 LogEntry 的用户/会话身份保存在 `attributes` JSON 字符串中，查询合同必须在 repository 层按已登记 alias 构造数据库谓词：user aliases 为 `user.id/user_id/userId`，session aliases 为 `session.id/session_id/openjiuwen.session_id/sessionId/conversation_id`；同一维度内 OR，user 与 session 两维 AND。过滤值作为字面值处理（LIKE `%/_/!` 必须转义），并仅回显实际启用的规范化非空项。`LogEntryVO` 不增加原始 `attributes` 暴露。

**安全边界**：上述 `userId/sessionId` 是查询过滤，不是授权；最终 predicate 必须与服务端授权集合取交集。原“没有用户可见系统集合”为历史：现已有 `obs_user_system_scope` 与日志查询接线，OJ-LOG-01 有协议负例切片证据；全查询域和真实源业务链仍未闭环，状态以 §N.8 为准。

### F4. API 兼容

- 既有响应字段不删除；新增 `capabilityStatus/reasonCode/evidenceRef/producerFlavor` 为可选字段。
- 旧客户端未传 `systemKey` 时**按调用类型二分**（★2026-09-30 主人裁决，见 `00` R-41 与 `00 §3` I-14）：**列表/聚合类**（大屏、指标曲线、Trace 列表、会话列表、日志查询、告警列表）取**授权可见系统全集**，跨系统结果逐行带 `system_key`，响应新增 `applied_systems` 回显实际范围；**详情/深链类**（Trace 详情、会话详情与回放、对象级读取，URL 已带 `traceId`/`sessionId`/`logId`）**不存在"默认系统"**，按对象 ID 定位后做**对象级授权**，无权返回 **404 而非 403**（防枚举；审计仍记真实拒绝原因，I-10）。服务端**不得实现"默认系统"兜底**，前端的默认选中属会话偏好、必须总是显式传参。两类共用：`systemKey` 参数只能收窄、不得扩大授权集合。
  （★原表述"未传时按授权默认系统处理，不得返回所有系统"**作废**：方向对详情类成立，但对列表/聚合类是一刀切，会把大屏与多系统总览锁死在单系统；`55 §6` 已同批按二分改写。）
- deep link 带复合身份；旧 `sessionId` 唯一命中才 302 到新地址，多命中返回冲突选择而非任选。

### F5. 可选 Langfuse/Tempo Trace Sink

首期采用 Collector fan-out，不让本平台反向依赖第三方查询 API：

```text
masked canonical OTLP trace
  ├─ local-authority exporter          # 必选
  ├─ tempo exporter                    # 可选
  └─ langfuse OTLP/HTTP projection     # 可选
```

建议模块：

```text
ExternalTraceSinkRegistry   # type/endpoint/tenant/secretRef/enabled/profileVersion
TraceSinkProjection         # canonical OTLP → sink-specific attributes
ExportDeliveryLedger       # success/failure/backlog/drop/lastSuccess，禁止存 secret
TraceDeepLinkResolver       # trace/session → 外部只读 URL
TraceStoreQueryPort         # 仅为未来联邦查询预留，本期无实现要求
```

配置与行为约束：

- endpoint、Basic/API key、Tempo tenant header 只引用 Secret/KMS，不写入仓库、日志或证据文件。
- PII 掩码与系统授权在 fan-out 之前完成；每个 sink 可再缩小允许字段，但不能恢复已掩码内容。
- Tempo 使用 canonical OTLP/resource attributes；其 TraceQL、service graph、metrics-generator 不替代我方 trace 查询和 governed metrics。
- Langfuse 使用版本化 projection；本地 v3 部署只作取证。`session.id` 与当前 `langfuse.session.id` 等属性漂移必须以 sink profile + 兼容测试处理，不得在业务 adapter 硬编码。
- sink 各自拥有 bounded queue、retry/backoff、circuit breaker 与 drop/backlog 指标；本地 exporter 优先且独立，外部失败只返回 `EXTERNAL_SINK_DEGRADED`。
- UI 仅消费 `provider/status/lastSuccess/sampling/retention/deepLink`；不同 Provider 数量不得静默合并。联邦查询若立项，须实现 `TraceStoreQueryPort`、租户/RBAC、缓存、分页和 capability matrix 后再开放。

---

## G. 内容治理与配置单源

### G1. 规则源

定义单一 `masking-policy.yaml`（施工时具体路径由 `56` 合并决定），生成：

- Java `IngestMaskingPolicy` 测试夹具/规则数据；
- Collector `config.yaml`、`config-jiuwenclaw.yaml` 等 processors 片段；
- Studio 第二 ingest 通道的同源版本号；
- canary 期望结果。

生成器需区分 Java regex 与 RE2，不把 lookaround 写入 Collector。

### G2. 覆盖面

- 4 类 PII：手机号、身份证、银行卡、密钥；
- 6 个 tool 同义键；
- `openjiuwen.*` 62 键三档归类；
- runtime-java 的 headers/query/path/body 嵌套值；
- Studio input/output/attributes；
- logs message/attributes/Redis 摘要。

反向断言同等重要：普通业务正文、订单号、时间戳等不应被整段替换。

---

## H. AI 洞察详细合同

### H1. EvidenceSnapshot

```text
InsightEvidenceSnapshot
  snapshot_id, generated_at, applied_systems, scope_fingerprint
  scope_kind, authorization_version
  catalog_version, mapping_manifest_hash
  window, sample_count, sampling_state
  metric_evidence[]       # metric_id/value/status/source
  fact_evidence_refs[]    # trajectory/context/audit/business
  quality_flags[]         # clock skew/rejection/missing/low sample
```

**落点更正（v1.18）**：上述是证据合同示意，不是现有数据库表。`insight/InsightSnapshot.java` 是 Java record，`InsightSnapshotCache` 使用内存 ConcurrentHashMap 与 snapshotId 索引；本期不新建快照表。先将人类请求的 `SystemQueryScope` 贯穿 evidence/query/build/cache/tab/refresh，再为 record、缓存键及响应增加范围元数据。单系统证据带 `system_key`；授权范围汇总带 `applied_systems` 与明确 `scope_kind`，不得伪造一个 system。既有 audit 持久化单独核查并绑定服务端范围；具体接口/撤权行为见 §N.6。

### H2. 执行流

1. 规则读取 snapshot，输出结构化 finding；
2. policy gate 判断 evidence coverage、样本、时间窗、状态；
3. 仅合格 finding 的白名单字段进入 LLM；
4. LLM 输出严格 JSON：结论、证据引用、影响、建议动作、置信度；
5. 校验失败或 LLM 不可用，返回规则 finding；
6. `InsightAuditService` 记录规则、证据、模型与输出 hash，不记录秘密原文。

OpenJiuwen `agent-runtime/evaluation` 只作为模式参考；实现仍复用本仓 `InsightEvidenceService`、`InsightSnapshotService`、`MetricQueryPort`，不引入第二个洞察引擎。

---

## I. 施工任务与文件触点

| 任务 | 主要触点 | 产物 |
|---|---|---|
| I-0 BOM/manifest | 新增生成器与只读清单 | compatibility BOM、metric disposition |
| I-1 共享 T0 | `schema.sql`、semantic mapping、ingest/masking（以 `56` 为准） | 系统隔离与治理底座 |
| I-2 query correctness | `TraceQueryService`、`SessionMaterializer`/repositories、`LogQueryService`/repository、`GraphTopologyStore` | 五页面可正确复用 |
| I-3 OJ-PY | `adapters/openjiuwen-python`、SessionEvent/ReliableFact client | Python 高码全链 |
| I-4 OJ-JAVA | Java adapter/config/profile；`agent-solution` 的 opt-in SessionEvent bridge/outbox/HTTP transport | develop trace + safe Agent-turn terminal facts；精确 Runtime `.16` 服务级启动/业务 E2E 与生产 producer/system 注册待验证 |
| I-5A OJ-LIFE | `observability-spi`、lifecycle source、terminal outcome、Outcome Profile | 公共生命周期/终态能力；finance/icbc 为首批验证 |
| I-5B external trace sink（可选） | Collector exporters、sink registry/projection/ledger/deep-link | Tempo/Langfuse 镜像，不改变本地权威查询 |
| I-6 OJ-STUDIO | `JdbcStudioTraceSource` + `LowCodeTraceIngestService` + `JdbcStudioProjectionStore` | JDBC/persistent store 有 H2 合同切片；真实源 DB、按 Agent/Workflow 分轨 reader、pending 复访、查询/页面与生产启用未验收 |
| I-7 AI insight | 既有 insight services + evidence ports | OpenJiuwen 证据切片 |
| I-8 UI | 现有 pages/components 的状态与过滤最小补充 | 不改信息架构 |

前端重点触点：`DashboardPage.jsx`、`MetricsMonitorPage.jsx`、`SessionViewerPage.jsx`、`SessionReplay.jsx`、`TraceDetailDrawer.jsx`/`tvdModel.js`、`LogViewerPage.jsx`、`AIInsightsPage.jsx`。原则是消费归一合同，不解析 OpenJiuwen 原始键。

---

## J. 错误、状态与可观测性

| reason code | 含义 | 状态 |
|---|---|---|
| `UNSUPPORTED_SOURCE_VERSION` | BOM 不支持 | `QUARANTINED` |
| `CONFLICTING_SESSION_ALIAS` | 多会话键冲突 | `REJECTED` |
| `UNMAPPED_INSTRUMENT` | 无目录处置 | `WAITING_SOURCE`/台账 |
| `SEMANTIC_MISMATCH` | 类型/单位/语义错误 | `REJECTED` |
| `CHANNEL_NOT_BUILT` | 上游有能力但我方通道未建 | `NOT_IMPLEMENTED` |
| `UPSTREAM_SIGNAL_ABSENT` | 上游确无信号 | `WAITING_SOURCE` |
| `SOURCE_SCHEMA_DRIFT` | Studio/事件 schema 变化 | `QUARANTINED` |
| `CLOCK_SKEW_*` | 时间异常 | 原值保留、聚合剔除并可见 |
| `EXTERNAL_SINK_DEGRADED` | 第三方 sink 超时/熔断/积压 | 本地继续；外部 Provider 显示降级 |
| `EXTERNAL_SINK_SCHEMA_MISMATCH` | sink projection/version 不兼容 | 停该 sink、保留投递台账；不得回退猜字段 |

adapter 自身指标至少包含摄入/拒收/重试/游标延迟/manifest hash/schema drift，但不得占用 96 条业务目录 ID。

---

## K. 迁移、回滚与兼容

1. 先部署只读 BOM/manifest 校验，不改变数据流；
2. 影子接入，比较 upstream e2e 清单与我方入库/查询；
3. query correctness 修正以 feature flag 灰度；
4. 可靠事实双写仅限迁移窗口，对账后单写，禁止长期双真值；
5. adapter/profile 可独立回滚；表结构变化遵循 `56` 的前置检查；
6. external sink 先关闭再回滚 projection/config；关闭后 Collector 不再外发，本地权威摄入和已入库数据不受影响；
7. 回滚不删除已入库数据，能力状态转为 `DEGRADED` 并保留 evidence；**任何灰度开关都不能关闭授权或恢复裸 ID 查询**。B1 数据回滚约束以 §N.1.4 为准。

---

## L. RED → GREEN 验证顺序

1. 先写 BOM/profile/manifest 失败测试；
2. 再写系统与复合会话串数反例；
3. 再写 trace kind/list/topology 与日志过滤失败测试；
4. 每条 adapter 先用固定 fixture 验 canonical 输出；
5. 再跑后端集成、前端契约和真实浏览器 E2E；
5a. Java AgentCore 源端 SessionEvent 先验证本地持久/重启重试与匹配 ACK，再做隔离 HTTP ingest 和已登录 Replay 页面核验；不得把 `TURN_COMPLETED` 当银行交易成功；
6. 再跑公共 lifecycle/terminal 的第二实现 fixture，证明公共模块未绑定 finance/icbc；
7. 若启用 external sink，跑关闭、fan-out、脱敏、故障隔离、projection 漂移与深链测试；
8. 最后跑双系统并存、采样与故障恢复；
9. Studio 生产 OJ-STUDIO 用例二期执行，一期逐条标 `未执行/范围外`；**一期 SP-A..H 后端/API-only 轨 A 八点必须单独执行**，不得计入 OJ 通过数，也不启动 Studio 前端。

完成口径：专项 94 条/15 组用例（P0 64/P1 30，2026-09-29 起含 `OJ-JAVA-07` 并发父链与 `OJ-JAVA-08` I-13 装饰边界；旧口径 92 条/P0 62 为准出判据错误，已由 `00 §6` 记录订正）中当期纳入范围的 P0 全绿、共享 T0 P0 全绿、真实页面证据和对账产物齐全；Studio 一期 `SP-A..H` 八个后端探针按 `验收账本-sp.md` 单独留证，只产 `BACKEND_PROBE_*`，**不计入 94 条专项的通过数、也不得冲抵其 P0**；未选 external sink 时 OJ-SINK 逐条记 `未执行-可选能力未启用`，不得计通过。合成 OTLP/fixture E2E 只证明本地摄入与既有页面呈现，不替代 Jiuwen Python/Java 运行时、业务终态可靠事实、135 条共享 T0 或完整专项验收。命令无输出出不算通过，必须记录 exit code 与报告路径。

---

## M. 问题处理及跟踪记录

> **2026-09-29 独立复核补记（覆盖下列历史行的绝对措辞）**：`OJD-27-R` 的 19/19 与 6/19 是指定 checkout + 本机 Maven artifact 的离线构建结果，足以决定当前交付锁定 `.16/930`，但不证明上游 `.17` CI 永久红；下一轮须清洁 reactor 与 artifact provenance 对齐后再决定迁移。`OJD-22` 的 15/15 是 H2 合同，不代表真实 Studio DB、终态更新、mode=1 workflow、画布 DSL→路径、共享查询/UI 或 ACL 已闭环。原“`.17` 上游自身红线”“Studio 只差接线”“网关静默截整包”均以 `71 v2.0→v2.1`（**现行 v2.2**）与本详设 D4 为准，不作为现行判据。

> 历史状态标记（v1.11）：OJD-24/OJD-30/OJD-39 中“Runtime `.16` 仅编译、未接通服务 Trace/Replay”的结论是该次快照的历史记录，现由 OJD-44 的同业务服务证据更新；OJD-41 的 `.15/.1.2` 候选依赖状态也已由 `.16/.1.3` 对齐验证更新。OJD-43 的 `withAddr` 阻塞描述为先前快照状态，当前工作树全量后端已 652/652 通过；保留这些历史记录以便追溯，不再作为当前判据。

| ID | 问题 | 处理 | 状态 |
|---|---|---|---|
| OJD-46 | 71 新稿把 OTLP HTTP exporter 当作可直发我方 JSON 三入口 | 以真实 content type/protocol 校验；当前 Python protobuf 经 Collector 转换，直连另立 receiver 方案；Java 按 exporter 逐一核 | 设计纠偏，运行态三信号待验证 |
| OJD-47 | Studio JSON 草案、评测 API、trace 端点被误当真实动态路径闭环；workflow mode=1 未见写入 | 一期后端/API-only 安全探针（原“原版 UI”措辞由 OJD-50 作废）；二期补版本化 DSL/实走关联、发布 mode、评测 trace ID、共享查询/UI/ACL；禁真实交易 | 源码复核完成，后端探针与原生前端 E2E 均未跑 |
| OJD-48 | Studio summary `id>cursor` 在 running 时推进，可漏原行终态；output 截断被误称网关静默截整包 | RED 复现同 row 更新/重启/晚到 detail，增加 pending 复访与可演进 hash；检测源侧可见截断标记并掩码 | 待施工与真实源时序验证 |
| OJD-49 | `.17/develop` 本机离线编译失败被扩展成“上游永久红”；`.17` 补丁与 `.16` 交付混淆 | 当前锁 `.16/930`；先核 `.17` artifact 来源/上游 CI，再排兼容迁移；`.16` alias 双写独立验证 | 本机双线探针已取证，迁移待排期 |
| OJD-50 | Studio 锁 1 “丙”原报告标题为后端-only，但做法误写 `vite dev`；71/72 与测试件还要求一期原版 UI，Q-40 状态未闭合 | 用户 2026-09-29 明确只起后端、不构建/启动前端；锁 2 用无 LLM 轨 A。D4 加认证导入、双分支执行、评测/trace 同 ID、负例与原始证据；一期仅后端探针，生产及原生前端另门 | 设计/用例同步，尚未运行探针 |
| OJD-1 | `56 §A2` 查询列写成不存在的 `obs_system.system_code` | 订正为 `obs_system.upstream_system_code` | 本批修文档 |
| OJD-2 | `56 §B7` 列 6 键却残留“5 路/含全部 5 路” | 全部按 6 路，测试一键一例 | 本批修文档 |
| OJD-3 | `56 §H` 表头与分隔行错位 | 调整 Markdown 表 | 本批修文档 |
| OJD-4 | `00` 标题写七条，实际 I-1~I-8 | 改为八条 | 本批修文档 |
| OJD-5 | 旧 openJiuwen 99 条用例只覆盖早期 Python 迁移 | 新 92 条/15 组七仓专项套件取代其现行验收地位；旧件留档 | 本批更新索引 |
| OJD-6 | 当前生产代码存在大量在途改动 | 本批仅改文档；施工时按独立任务与基线处理 | 挂账 |
| OJD-7 | 原 OJ-FIN 把公共能力写成 finance Rail + icbc SSE 专用组合 | 拆为 LifecycleSourceAdapter、TerminalOutcomeAdapter、OutcomeProfile；两应用降为首批 Profile | 2026-09-27 主人确认 |
| OJD-8 | 原方案只写 Langfuse/Tempo 不作真值，未定义并行接入 | 增可选 fan-out sink、版本化 projection、独立故障域、健康/深链；联邦查询另立专项 | 2026-09-27 主人确认 |
| OJD-9 | `BankObsContract` 的未知生命周期事件默认映射为 `TURN_COMPLETED`，可能伪造成功 | 未知/空事件改为显式 `ValueError`；Rail 边界仍隔离该异常；新增合同测试 | RED 1 failed；修复后 Python 4/4 通过 |
| OJD-10 | `70 §2.5 B2` 文案统计与 21 行表格矛盾，且 profile 的 R-15/R-16 状态已施工 | 订正取证初态为 9 映射/7 正确/2 错配/12 未映射；实施后 8 正确/0 错配/13 未映射；新增逐项 JSON disposition 与测试 | 后端对账 2/2 通过；目录待裁决项仍未伪装成可用 |
| OJD-11 | 公共 Lifecycle/Terminal 类型只停留在架构图，无法被第二种 source/profile 编译验证 | 新增 framework-neutral SPI、精确 domain/schema profile registry、第二组 callback+MQ/receipt fixture | 定向后端 5/5 通过；真实 finance/icbc adapters 与持久化 publisher 仍待施工 |
| OJD-12 | 首次 Maven 全量编译遇到 `SecuritySessionService` 把 `AuthUser` 传给 `CurrentUserPrincipal` 审计 API；测试空值调用另有重载歧义 | 调用处统一投影 principal，删除无生产调用且造成歧义的旧 overload，补 actor-id 审计断言 | 定向集成 1/1 通过；之后全量后端 574/574 通过 |
| OJD-13 | 既有 E2E 的指标聚合文案与侧栏 landmark 断言已落后于当前 UI | 按真实页面语义改为接受治理后的窗口聚合标签，并定位实际 `<aside>` landmark | Chromium 核心集成 34 条中通过 29、跳过 5、失败 0 |
| OJD-14 | 计划原 OJ-E2E 用例未覆盖“合成 OTLP→三种 Trace 视图”与“生命周期事件→会话回放”首批垂直切片 | 新增 OJ-E2E-07/08，保留不宣称真实 Jiuwen runtime 的边界；总量更新为 92/15（P0 62/P1 30） | 两条浏览器用例通过；报告见 `docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试报告-0927.md` |
| OJD-15 | 测试状态需区分本地自动化通过与上游运行时/样本门未完成 | 汇总 backend 579/579、frontend 663/663、safe Python 28/28、Chromium 29 pass/5 skip；root pytest 中断及 REL-001/018 `NO_DATA` 不计通过 | 首批切片报告已出；全计划仍进行中 |
| OJD-16 | `bank_obs` 仅在测试目录，不能构建 wheel；provider adapter 未实现 SDK 抽象 `initialize`，也未被 `ExtensionLoader` 注册 | 提升为 `adapters/openjiuwen-python` 安装包，提供 `extension.yaml` / `extension.py`，provider 委托标准 OTLP providers；启用时校验三信号/全采样/内容策略，并额外检查原始 `OTEL_SAMPLE_RATE`，防止上游把非法值静默回退为默认值；不修改 JiuwenSwarm 仓 | 本地 `uv` 28/28；JiuwenSwarm `.venv` 中 ExtensionLoader/provider 2/2、RailManager 文件合同 4/4、实际 `import_extension`+动态加载 1/1（临时目录）；真实业务流待接 |
| OJD-17 | DeepAgent 的 `AgentCallbackContext.session` 可为空，真实 `conversation_id` 位于 `ctx.inputs`；旧适配只读 session/top-level ID，导致事件落为 `unknown-session` | 按 SDK invoke 输入回退解析 `conversation_id`/`session_id`；保留非空 `Session.get_session_id()` 与 top-level `session_id` 优先级 | 回归测试 RED→GREEN；真实 DeepAgent 本地业务流已验证 session ID 贯穿 start/complete |
| OJD-18 | Jiuwen callback context 没有 top-level `turn_id`；旧 `begin_turn()` 仅返回 UUID，after hook 无法恢复，完成事件 turn ID 为空 | 将 turn ID 存入 invoke-local `ctx.extra["bank_obs.turn_id"]`；读取时优先用该键，保留 top-level 字段兼容回退；不使用跨请求全局/session map | 回归测试 RED→GREEN；真实 DeepAgent start/complete 同 turn/trace 测试 1/1；Python safe subset 32/32 |
| OJD-19 | Java develop 的 tracerotel span 用 `openjiuwen.session_id` 与 `gen_ai.usage.prompt_tokens/completion_tokens`；solution compatibility exporter 同时保留旧键并补 `gen_ai.usage.input_tokens/output_tokens`。本地查询先前仅读 `session.id` 与新 token 键，Java session join/旧 token span 丢失 | trace 查询层新增明确 Java/session alias 归一；多个会话键相同才投影 `session_id`，冲突标记 `obs.session_alias_conflict=true` 并不猜值；token 读取顺序为 `ai.token.*`→GenAI 新键→旧键，单 span 只取一个 alias，不累加；不从 trace/span 伪造 governed metric | RED→GREEN；后端 Trace 定向 25/25；solution OTel exporter/config/pipeline 定向 24/24；Java `gen_ai.client.token.usage` 一等 metric 未在 producer 源码中发现，仍按 `OJ-JAVA-06` 保持 `WAITING_SOURCE` |
| OJD-20 | agent-solution 默认 reactor compile 被既有 formatter validate 拦住，报 `IntentExecutionContext.java` 未格式化；不是本次 OTel 目标源码编译错误 | 不格式化或改动上游工作树；仅在编译/定向测试命令加 `-Dformatter.skip=true`，跳过该校验且不跳过编译或选定测试 | agent-core-java `core` compile 成功；agent-solution OTel adapter compile 成功；选定 OTel 测试 24/24；两上游仓保持干净 |
 | OJD-21 | `ReliableFactPublisher` 只有调用端口，没有 durable enqueue、重启后的 dispatch、永久拒绝终态或 payload/key 冲突语义 | 在平台侧增加框架/业务无关的 JDBC outbox publisher：先持久化稳定 key + 安全序列化 payload，再投递；retryable 按指数退避重试，永久拒绝落终态；同 key 不覆盖原 payload；不声称 exactly-once，接收方仍须幂等。payload encoder 由调用方提供且必须输出已治理内容；条件式恢复 scheduler 只在宿主注册真实 publisher/transport 时启用 | `JdbcReliableFactPublisherTest` 3/3 + H2 scheduler 首次可重试失败、后续投递成功测试通过；跨 publisher 实例恢复沿用原 key/payload。Finance Rail/SSE、真实业务 producer 与终态 receipt 尚未接线 |
 | OJD-22 | `agent-studio` 两张 trace 表含 mode/status/parent/微秒时间/正文，但没有 source-instance 游标或 schema fingerprint；当前无受控 Studio DB 连接 | 新增只读 `JdbcStudioTraceSource`、`LowCodeTraceIngestService` 和生产接口 `JdbcStudioProjectionStore`；会话 ID 仅取 `trace_summary.inputs.conversation_id`；mode、PII、summary/detail 缺项 quarantine/重试、游标、parent/loop、持久恢复与终态资格均覆盖 H2 fixture。未修改七仓前端，也未连接真实 Studio DB；生产启用仍需连接配置、schema profile 审批、reader 调度/漂移告警、平台查询/页面接线 | source/projector/store 定向 15/15 通过；Phase-2 本地合同切片完成，真实 Studio 接入未完成 |
| OJD-23 | 全套回归暴露 4 个非 OpenJiuwen 实现问题：并发合并测试固定 120ms 估算调度、trusted proxy fixture 缺 `*` 前缀、登录/改密测试旧标题、403 文案跨块 DOM 缺空格 | 并发用例等待 `mergedCount==7`；proxy 仅修正 fixture；登录/改密用例更新标题；403 页面仅加入可读空白，不改授权逻辑 | **历史记录**：当时 backend 627/627、Vitest 672/672、current JAR Chromium 3/3；上一份完整 backend 基线为 645/645（未跟踪 Auth 测试源出现前）；当前默认全源 compile blocker 与排除单源回归见 OJD-43/测试报告 v1.10；92/T0 个案战役未完成 |
| OJD-24 | `agent-runtime-java` reactor 声明依赖 `agent-core-java:0.1.16` / source branch `930`；当前七仓 checkout 的 core 在 `develop` / `0.1.17`，不能假设跨版本兼容 | 按 runtime POM 声明从远端临时 clone 精确 branch `930`（commit `308d7bbfc2b2f8365e4dd47d8694c8c34fb18c31`），只在 Maven 本地仓安装 `.16`；原始 Runtime checkout 不改，运行 `compile` 与 `test-compile` | 原 Runtime reactor 19/19 模块主代码与测试源码均 BUILD SUCCESS；Runtime 测试未运行，Java 业务 E2E 仍未完成；七仓 tracked worktree 未改 |
| OJD-25 | 需要证明真实 Jiuwen 业务事件到既有产品页，而不是只测合成 OTLP | 隔离启动当前 backend JAR；本地 Jiuwen `.venv` 执行真实 `create_deep_agent` + tool，SQLite outbox 发 lifecycle 事件，OTLP spans 同 trace/session/turn 入库；随后用 Chromium 打开 Trace 与 Replay | 当前 JAR r7 Python runtime→platform pytest 1/1、Chromium 3/3；同 session `jiuwen-runtime-3264781aa3cf419f9bdc2137be5f8121`、trace `e1c76112d7978976b9123e239d09fe2e`、5 spans、两个 lifecycle event，结果 `1250 units`；Trace/Replay 截图和 evidence JSON 已留存。不是银行交易，也未覆盖总览/指标/日志/洞察五页 |
| OJD-26 | 92 条专项与共享 T0 133 条不能由组件全量单测替代 | 报告逐组区分已执行切片、局部合同证据、未执行/阻塞；未执行项不计 PASS，不以全量 Maven/Vitest 代替 G-BOM/G-OTEL/G-LIFE/跨系统与生产环境验收 | 后端日志筛选 H2 定向 3/3 + 合成 API/UI E2E 1/1；最新其余回归 651/651，但临时排除新出现的未跟踪测试编译错误；frontend 672/672、Python safe subset 最新 50 passed/13 skipped、Python Chromium 3/3、Java develop Trace list/detail 与候选 SessionEvent Replay slice；新 92 条/15 组与 T0 133 条/16 组仍未逐案验收；见最新报告 v1.10 |
| OJD-27 | 用当前 `agent-core-java:0.1.17` 临时替换 Runtime 锁定的 `.16` 后能否编译未知 | 仅在临时归档副本做 `.17` compatibility probe，不改七仓；因 Checkpointer/MemoryProvider/ContextEngine/AgentSessionApi 等实际 API 不兼容而失败；回到 runtime 声明的 `930/.16` source build 才通过 | 证明版本坐标需严格对齐；`.17` probe 作为负向诊断，不计 baseline compile 失败或通过。**★ 2026-09-29 重测修正措辞**：经 `OJD-27-R` 逐项比对 `0.1.16/0.1.17` jar 类清单与 javap 签名，原文「Checkpointer/MemoryProvider/ContextEngine/AgentSessionApi」的破坏性描述不精确 —— `ContextEngine` 与 `CheckpointerConfig` 是**签名收紧**（类仍存在），`MemoryProvider` 在**两版中均不存在**，真正**整类删除**的是 `singleagent.legacy.BaseAgent`，真正 **class→interface** 的是 `AgentSessionApi`。方向结论不变，措辞以 `OJD-27-R` 为准 |
| **OJD-27-R** | 上游 `agent-runtime-java@origin/develop` 已把坐标自行升到 `0.1.4 / core 0.1.17 / branch develop`，该线是否可构建未知；且 OJD-27 的历史归档证据已从 `tmp/` 清理，不得依赖旧证据复述结论 | **双线对照实验**（两棵 `git worktree --detach`，均不改七仓，`mvn -o -DskipTests compile`）：A 组 `2e8be0d5`（`0.1.3/.16/930`）vs B 组 `5a938ce6`（`0.1.4/.17/develop`）。先排除离线假红（`Could not resolve` 等零命中，`~/.m2` 中 `0.1.17` jar 10.5MB 完整）；再做 jar 类清单 diff + `javap` 签名对照 | **A 组 ✅ BUILD SUCCESS 19/19 模块 0 error**（关键模块 `adapters-agentcore` SUCCESS 14.6s）；**B 组 ❌ BUILD FAILURE 6/19 模块 160 error 108 条带定位**（同模块 FAILURE，其后 13 模块 SKIPPED）。类清单：`.16` 2,539 类 → `.17` 4,428 类（**新增 2,506 / 删除 617**）⇒ 是大重构不是小版本递增。失败面：`DecoratingSandboxClient` 62 / `MemoryStoreMemoryProvider` 18 / `JiuwenCoreAgentHandler` 14 等 8 文件。**裁决：`OJ-DD-14/Q-42` 采方案丙 —— 钉 `0.1.3/.16/930` 为基线，不追上游 develop**（方案甲「升上游 `.1.4`」不可行，因上游该线自身就是红线）。报告 `docs/reviews/observability/Java可构建线收口-兼容探针重测报告-20260929.md` |
| OJD-28 | BOM 生成器已能采集七仓，但源树缺少两个 root 版本且五仓为 shallow | 生成并保留 JSON/Markdown 四元组与证据边界；不得用 git commit 或邻仓版本伪造未声明的 package version；由仓库维护者补版本声明/锁定清单并按需补取历史后再关闭门禁 | 生成器 5/5；manifest 为 `INCOMPLETE`，OJ-BOM-01 未通过，shallow 历史只记 `EVIDENCE_INSUFFICIENT` |
 | OJD-29 | JDBC outbox 有持久化与 `retryDue` API，但没有应用周期调用；进程重启后 PENDING/过期租约不会自行恢复 | 增加条件式恢复 scheduler：仅宿主注册 `JdbcReliableFactPublisher` 且未关闭配置时启用，有限 batch 扫描，publisher 继续负责租约/退避/幂等；缺 transport 不创建默认 bean | H2 集成用例验证 scheduler 首次失败、下个 due window 重试并成功；与 publisher 定向用例合计 4/4。它只证明平台宿主接线模式，不等同于 Finance source producer 已调用 `publish` |
 | OJD-30 | Java 源端 OTel exporter 使用 OTLP protobuf，而平台直连 `/v1/traces` 当前只消费 JSON；Runtime 锁定 core `.16` 与 develop `.17` 的 session API/属性存在兼容差异 | Java 侧经 OTLP Collector 转协议，不把 console/in-memory exporter 当 E2E；`.16`/branch `930` 作为 Runtime 编译基线，`.17` 只作不兼容负向探针；平台对已存在的 Java session aliases 归一，不伪造缺失 session | Runtime 19 模块 compile + test-compile 通过；本机 Collector 4318/8887 有监听，`.16` workflow harness 曾投递并由 Collector 接受/export 10 spans；未完成当前 JAR Trace/Replay 页面 E2E，且 `.16` 流程仍缺 session join。七仓前端未改 |
| OJD-31 | 当前 Windows E2E 组合运行时 Playwright 管理页 fixture 超时，测试 JVM 收紧过度后还遇到 native/Metaspace OOM；不能据此判成产品功能回归 | 固定执行顺序为 backend→Python 业务→Vite/Chromium；Playwright Node heap 设 256 MB，测试 JVM 用 `Xmx256m/MaxMetaspace256m/SerialGC`，只作用于当前 E2E 子进程；不改生产 JVM 配置，不终止其它进程 | r7 当前 JAR 端到端通过，Chromium 3/3；r4/r5/r6 的 OOM 分别由 Windows commit、Node 128 MB 和人为设置的 112 MB Metaspace 约束触发，归档为历史诊断，不再阻断当前 Trace/Replay UI 门 |
| OJD-32 | 需在同一当前 JAR 进程内把真实 Jiuwen runtime 证据继续送到 Chromium Trace/Replay 页面；早期组合受资源限制 | 将 OJ runtime test 的 BLAS 线程限制为 1；backend + H2 内存库先启动，执行真实 `create_deep_agent`/`get_balance` 与 SQLite outbox；成功后才启动 Vite/Chromium，且不改产品 JVM 配置 | r7 当前 JAR ingest/query 1/1 与 Playwright 3/3 全过；evidence `tmp/test/observability-openjiuwen-progress/jiuwen-runtime-platform-evidence-r7.json`，截图 `tmp/test/openjiuwen-e2e-current-jar-r7/`。r4-r6 失败日志保留在 `tmp/test`；当前 Trace/Replay 纵切片门已通过，92/T0 仍未逐案完成 |
| OJD-33 | Python wheel 构建合同测试在 Windows 用户临时目录安装隔离构建依赖时，UV trampoline PE 资源更新返回 Access denied | 为测试进程把 `TEMP/TMP` 指向仓库忽略的 `tmp/test`，保持原 `uv build` 与 wheel 内文件断言，不改包源文件或系统级权限 | 单测重跑 1/1、Python 安全集 50 passed/11 skipped；这是本机临时目录权限约束，执行命令与报告记录该环境变量 |
| OJD-34 | 前端报告引用的旧 Vitest 日志记录 668 tests 且 9 项失败，与工作计划 672/672 摘要不一致 | 在当前工作树重跑目标 AuthShell/RequireAuth 17/17，再执行完整 Vitest 并保存新日志；以 fresh log 为准，保留旧日志为历史证据而不覆盖 | 当前完整运行 exit 0，79 files / 672 tests passed；`tmp/test/openjiuwen-vitest-full-rerun.log`；工作计划/测试报告继续采用 672/672，旧 668/9 结果标为已被替代 |
| OJD-35 | Java `develop` tracerotel emits `openjiuwen.session_id`, but `openjiuwen-v1` governance drops that unclassified key before `TraceQueryService` can normalize it; a real Java workflow therefore has a valid span tree but is not discoverable by its source session | Add canonical `session.id` dual-write in `SemConv`/`OtelWorkflowHandler`/`OtelAgentHandler`, retain the legacy attribute for ecosystem compatibility, and assert both; do not change Studio/Java UI or broaden the governed inventory | Upstream `agent-core-java@develop` handler RED→GREEN and targeted tracerotel tests 62/62; real Workflow→isolated Collector→current JAR session query returned one trace, and browser Trace list/detail showed the 4-span workflow tree/tool waterfall. This used core 0.1.17 harness, not `agent-runtime-java` 0.1.16 E2E. No Jiuwen frontend files changed |
| OJD-36 | Java workflow spans persisted and details resolved by trace ID, but list enumeration used legacy operation-name predicates and an ungoverned private `openjiuwen.invoke_id` special case; standard GenAI business semantics were not consistently used for list candidacy | Make repository candidate queries cover the governed canonical semantic keys consumed by `normalizeSpanKind`; remove private invoke-ID-only membership; keep candidate filtering aligned with the semantic classifier | Repository/service RED→GREEN 10/10; fresh full backend 644/644 and package BUILD SUCCESS. Current-JAR Java session query returned 1 trace; browser list/detail both show 129ms and detail has 1 root + 3 children, with `component.tool` classified TOOL and visible in waterfall. The text-attribute `LIKE` candidate scan has not been load/performance benchmarked |
| OJD-37 | Real Java workflow contains no graph definition; Run View correctly avoids fabricating a dynamic path but currently renders only “无图定义” instead of the test's explicit `WAITING_SOURCE` state/reason | Platform-local bounded UI proposal: show `WAITING_SOURCE · 上游未提供图定义`, retain existing tree/waterfall, and never infer a path from span order. Proposed files: `observability/frontend/src/components/trace-detail/GraphExecutionView.jsx` and `TraceSemanticViews.test.jsx`; no OpenJiuwen frontend change | Current-JAR browser evidence: `evidence/openjiuwen-java-e2e-20260928/java-workflow-run-view-missing-graph.png`. User approval for this UI wording/change is pending. No product UI code changed |
| OJD-38 | On the real Java trace, list duration was 9 ms while Trace detail/waterfall E2E was 174 ms; list fell through to the only recognized tool span because there was no HTTP/L0 root | Preserve existing HTTP/L0 priority; when absent, use the earliest generic root span's positive duration before falling back to the business-span envelope; add a consumer-visible regression assertion | RED expected 120 ms root but got 80 ms tool span; targeted query tests 10/10; fresh full backend 644/644 and package BUILD SUCCESS. Current JAR API/browser list and detail both show 129ms; screenshot `evidence/openjiuwen-java-e2e-20260928/java-workflow-trace-waterfall.png` |
| OJD-39 | Java Workflow had governed `session.id` on spans, but same-session Replay query returned no conversation because the core Workflow harness emitted spans only, not lifecycle SessionEvents | Keep trace identity and durable conversation facts as separate inputs. Wire the Java business/runtime producer through the public Lifecycle/SessionEvent adapter and durable outbox; do not synthesize replay turns from sampled spans or weaken session filters | Current-JAR UI/API query for session `openjiuwen-java-e2e-260328e7-291b-40c1-b5f8-d5eace5e672d` returns one trace and zero replay sessions. Evidence `evidence/openjiuwen-java-e2e-20260928/java-workflow-session-replay-empty.png`; source-side/runtime lifecycle wiring remains open. No OpenJiuwen frontend change is indicated |
| OJD-40 | Playwright Java E2E 首次用临时 Vite 端口 8766 打开后，登录请求被后端拒绝为 `Invalid CORS request`；首次密码输入也与本隔离 H2 用户当前有效凭据不一致 | 不改产品 CORS/auth 配置；将临时代理改回项目标准开发源端口 8765，并使用已由成功 API 查询验证的隔离测试凭据重跑；对每次交互先复查快照和网络响应 | 当前结果 Trace list/detail 浏览器切片成功；临时 Vite 配置、backend、Collector、Playwright 均已清理。属测试 harness 源端/凭据配置误差，不是产品 CORS/auth 缺陷 |
| OJD-41 | `agent-solution` 的 Java `OtelJiuwenCoreAgentHandler` 原先没有 SessionEvent source hook；trace spans 可见但 Replay 无 lifecycle event。source event 同时不能携带原始 request/response，也不能把 Agent turn 成功冒充业务交易 receipt | 在 `agent-solution` AgentCore 扩展新增默认关闭的 query/stream terminal bridge、SQLite WAL outbox、稳定 event/turn ID、session sequence、bounded exponential retry、严格匹配 ingest ACK；只发送 status/duration/合法 trace ID 等安全摘要，异常被隔离在 telemetry 边界。公共 `TerminalOutcomeAdapter` 保持业务 receipt 真值 owner | Java 扩展 365 tests、0 failure/error、5 skipped；package BUILD SUCCESS；单独隔离平台 HTTP E2E 1/1，Replay 浏览器可见 COMPLETED/105ms/1 turn。仅候选 core 0.15/Runtime 0.1.2 依赖线，测试 producer 未登记显示 UNKNOWN；Runtime `.16` 服务级 E2E 与生产 producer 注册仍开放；无 Jiuwen 上游前端改动 |
| OJD-42 | `LogQueryService` 接受 `userId/sessionId` 但旧实现将 `attributes` 内存筛选留作占位 `return true`；只看 UI 参数或响应过滤器名称会误以为 repository 已过滤。另：现有功能权限没有用户—可见系统授权，不能靠客户端 `systemKey` 补成 ACL | 用真实 H2 repository 写 RED 用例，证明不同 user/session 及 `alice`/`malice` 子串反例只留下双条件精确匹配；再覆盖 `%/_/!` 字面值，并覆盖全部登记的 user/session alias 均为同维 OR、跨维 AND。GREEN 实现使用 `JpaSpecificationExecutor`，JSON 属性别名同维 OR、user/session 维度 AND、LIKE 字面量转义与规范化 `applied_filters`。不把原始 attributes 加入 VO。以合成 OTLP fixture 补 source→authenticated API→现有 `/logs` UI 的端到端传播验证；明确该查询过滤仍不是授权，system ACL 是独立服务端门，不因 user/session predicate 通过而放行 | H2 `LogQueryServiceFilterTest` 3/3；全部 3 个 user alias 与 5 个 session alias 的交叉/负例覆盖在 focused target `target-20260928-100914`。Fresh isolated JAR+Vite Chromium API/UI E2E 1/1（4 条入库、唯一交集返回、totalElements/totalPages/applied_filters 及无 attributes、3 个反例不可见），截图 `evidence/openjiuwen-log-query-e2e-20260928.png`。这是合成日志，不是同一真实 Jiuwen 业务 trace/replay；OJ-LOG-01 因服务端系统授权集合缺失继续开放。其余 backend 回归 651/651（单源排除，Surefire target `target-20260928-101148`）与默认 testCompile blocker 见 OJD-43。未改 Jiuwen 前端 |
| OJD-43 | 新增的未跟踪 `LoginAttemptBudgetIntegrationTest.java` 于上一轮 backend 645/645 之后出现，并在默认全源 test-compile 阶段使用当前 builder 不存在的 `withAddr(String)`，阻断当前默认全量命令；文件未跟踪，不能擅自覆盖 | 先核对 Spring Framework 当前 MockMvc API：builder 使用 `with(RequestPostProcessor)`，由 processor 修改 `MockHttpServletRequest`；未直接修改该文件。为诊断日志查询与其余现有套件，临时使用 Maven Compiler Plugin 的 `testExcludes` 配置排除这一文件；最新回归覆盖 651 tests 后已移除临时配置并验证 POM 无 diff；日志筛选修复后的 335 个生产源码已单独 package 成功（测试源码与测试跳过）。待文件 owner 决定是否修复夹具后，再跑无排除的全量 suite | **历史状态，已被 v1.11 当前工作树结果取代**：旧命令 `mvn -DforkCount=0 test` 曾在 testCompile 失败，错误为 `withAddr(String)`；当前文件无该调用，默认无排除 `mvn -f observability/backend/pom.xml test` 已 652/652 BUILD SUCCESS。旧的 651/651 单源排除回归只代表当时可编译测试集合；未跟踪 Auth fixture 保持原样，本轮未修改或纳入版本控制 |
| OJD-44 | Runtime concurrency demo 显式提供普通 `JiuwenCoreAgentHandler` bean，原有 `@ConditionalOnMissingBean(AgentHandler.class)` 适配无法包裹，因此 Runtime `.16` 真服务不能同时启用 Trace 与 SessionEvent；直接替换 handler 又会破坏业务对象或自定义子类 | Runtime `.1.3` 的 `JiuwenCoreAgentHandler.getAgent()` 改为 public read-only extension hook；agent-solution 新增 opt-in `BeanPostProcessor`，只装饰精确的 `JiuwenCoreAgentHandler.class`，把同一个 Agent 实例和可选 registrar/bridge 交给 `OtelJiuwenCoreAgentHandler`，自定义子类原样通过；新增测试断言对象 identity 保持、默认 handler 被装饰、自定义 subclass 不变 | Runtime `.16` 对应源码构建成功；agent-solution Java extension full/package 367 tests、0 failures/errors、5 skipped；真实 Concurrency Demo HTTP 200，trace `a2bb6dd315e389a38521b6626a9fa187` / session `obs-java16-run-20260928-d5` 查询到 1 trace、4 spans 和 1 replay session；outbox event SENT/attempt 1、safe projection 无 prompt/response 字段；Playwright 结构树/瀑布与 Replay 1 turn 通过。Run View 无 graph definition，producer 未登记、intent/system attribution unknown，非金融 receipt；无 Jiuwen 上游前端修改 |
| OJD-45 | `56 §B7 F-5` 与 T0 `KEY-09`/`V14`、专项 `OJ-METRIC-03` 曾要求把 `jiuwenclaw.request.duration` 的 1.2 s 映射入 RUN-005 并换算为 1200 ms；这与 `00 §2 R-10` 的目录语义禁配冲突，单位变换不能授予指标语义 | 单位转换仅在 source→catalog mapping 已获批准后执行。保留 RUN-005 的合法 `gen_ai.client.operation.duration` 1.2 s→1200 ms 测试；`jiuwenclaw.request.duration` disposition 为 `WAITING_CATALOG_ID`、指标 readiness/UI 为 `WAITING_SOURCE`、不产生 metric fact，不映射现存指标。同步修订 `56` F-5、共享 T0 测试方案/KEY-09/V14、专项 OJ-METRIC-03 与 `00` §§1/2/3/6；历史断言显式标为作废，不增删用例 ID | 实际代码/profile已有 `jiuwenclaw.request.duration` 未映射断言与 RUN-005 的秒转毫秒覆盖；后端 metric ingest/catalog/reconciliation/recording-rule 定向 31/31、governance/rejection/skew 定向 16/16、frontend full 672/672 及 skew 定向 17/17 通过。当前工作树仍须按修订判据逐 ID 签收 T0/专项；不改 OpenJiuwen 上游仓 |
| OJD-51 | B1（复合会话身份 + 系统级授权）在 71/72 里只有"要求"（`71 §9` L-2/L-5、`72 §C2/§F3/§F4`），**没有施工级落点**：无 DDL 变更、无存量处置、无调用点清单、无灰度回滚、无 ACL 存储设计；对撞代码实测确认两处均未实现（清单见新增 §N.0） | 本批新增 `72 §N` 把改造单元定到可施工粒度并登记前置门禁；§M 此前各轮"Java/Python 纵切片通过"的结论不因本条改写 | 本批只补文档；生产代码待主人单独授权 |
| **OJD-52** | 930 交付线的 `agent-core-java@0.1.16` `OtelRail` 以**实例字段** `private TraceAgentSpan rootSpan` 存根 span（`origin/930@308d7bbf` 实测，赋值/置 null 均在实例上）⇒ 同一 rail 实例并发请求互相覆盖根 span；此前仅靠"每请求新建 rail"隐性规避，未挂账 | 从隐性规避改**显式挂账**：`OJ-JAVA-07`（P0）守门——并发 ≥2 sibling 且禁止串行执行冒充通过；当前规避依赖 agent-solution 对默认 handler 的 per-request 装饰（`session.id` 双写来自 `conversationId`，与 R-28 一致）。升 `.17`（`develop@7d06e39a` 已改 `ctx.getExtra()`）可消除此缺陷，但仍按 OJ-DD-14/OJD-27-R 十处适配另批；`~/.m2` 的 `0.1.17` 构件已被我方 `f9fc2689` 构建覆盖，未来 `.17` 探针必须标注 artifact provenance | ★2026-10-03 裁决（`00` R-51，OJ-DD-16②）。上游 `runtime-java@develop@c42eea2b` 仍编不过（主代码 1 + 测试 9 处）⇒ 基线维持 `.16/930`；本条只挂账不改代码 |
| **OJD-53** | 上游 `agent-studio` 存在 `studio-2.0-1030@c78f5e7b` 线：零 `trace_summary` 文件、目录重构、原生 OTel（`tracer_otel.py`）⇒ R-42/§D4.1 全部读表判据只适用 0.1.x 低码线；上游主线若切 2.0，判据整条作废 | 只立项**跟踪**不立项施工：BOM 周期检查增记 studio-2.0 状态行；触发条件 = 上游主线切换 2.0 或 2.0 发版，触发即重估读表口径；一期探针仍钉 develop@ba3826e | ★2026-10-03 裁决（`00` R-42 补注，OJ-DD-16⑤）。测试侧 SP 探针子检查见测试用例 1003 附录（1003-SP-BASE） |
| **OJD-54** | 我方 BOM 生成器 `scripts/observability/openjiuwen_compatibility_bom.py` 只读 `rev-parse HEAD`、从不查远端 ⇒ 三个 Python 仓远端已漂到 09-30 仍报旧 tip 且状态 `RECORDED`（结构性看不见漂移）；另把 `agent-core-java@dev-jiuwen` 报成 `0.1.17` 与交付基线 `.16/930` 披露不一致 | **批准修复**（属我方工具，不动生产代码，随 B1 后续包实施）：每次运行补 `ls-remote` 远端 tip 比对并输出 `DRIFTED` 标记；SDK 判版双处规则（pyproject + tag 同时记录并标注来源，见 §B1）；披露不一致同批修正。测试侧 `OJ-BOM-01/05` 子检查见测试用例 1003 附录（1003-BOM-DRIFT） | ★2026-10-03 裁决（`00` R-52，OJ-DD-16④）。**★2026-10-03 实施验证**：已修（upstream ref 解析、`remote_tip`/`remote_status` 字段、Python `version_remote_tag` 双处判版、dev-jiuwen 披露 note、整体 `drift_status`）；运行输出实测：agent-core pyproject=0.1.16 + 远端 tag=v0.1.19、jiuwenswarm 0.2.3+v0.2.7、Java 三仓 DRIFTED（core-java 7d06e39a/runtime-java c42eea2b/solution 12735f553）、studio IN_SYNC；既有 `resolve_declared_version`/`history_relation_status` 断言全过、py_compile 通过、secret_scan 0 命中。产物 `tmp/test/observability-openjiuwen-progress/openjiuwen-compatibility-bom.{json,md}`（gitignore） |
| **OJD-55** | 上游有可白拿/可抄实现未登记：semconv 钉版（constants.ts）、会话↔日志 join 约定（`NO_SESSION_ID` 哨兵 + `openjiuwen.session.id` 主键）、OTLP/JSON 编码器、`agent-solution` 标识归一四件套（TraceIdentityFilter/TraceContextCarrier/SessionIdSpanProcessor/W3cTraceContextParser） | 三项白拿直接采信（BOM/文档引用改从上游钉版处取、哨兵语义不再自造、编码器立方案 B 见 §D1）；四件套列入可抄清单并排 **0.5 pd 专项对比**（G3 Java 窗口或 B1 收口后），产出差异清单再逐项决定采纳或登记不采纳理由，**未对比前不得照抄代码**；Python 三仓依赖预装清单按 compileall 实测备注（faiss、structlog×6、jwt） | ★2026-10-03 裁决（`00` R-53，OJ-DD-16⑤；清单见 `71 §3.7`） |
| **OJD-56** | B1 Task 2（R03/R11 洞察范围贯穿）施工中发现：**snapshotId 原实现不含范围段** ⇒ 两个不同授权范围（A=L0-DomainRouter / B=L1-Manager）在同一对齐窗口会生成**同一 snapshotId**，`bySnapshotId` 回读时 B 可命中 A 的快照（互相覆盖/越权回读），且撤权后旧 ID 与新 ID 相同无法失效隔离。另记录两条过程偏差：① 实现先于测试（偏离 RED→GREEN 纪律），以**行为级 RED** 补偿——修复回退后先取得 4 失败取证（`t2-red-run1.log`：differentAuthorizedScopes/buildingScopeBmustNotSteal/refreshingOneScope/anAuthorizationRevocation）再重新修复；② `InsightSnapshotCacheTest` 计划外适配（record 12 参→16 参补 4 个范围字段）；测试自伤 1 例（InsightAuditScopeTest 首版把混合行时间线误断言为空，拆为 2 用例修正） | 修复 = `InsightSnapshotService.snapshotId()` 追加 `scope.scopeSegment()`（fingerprint + "@" + authorizationVersion），ID 对前端不透明不受影响；缓存键同步为七段（`range\|from\|to\|catalogVersion\|sourceSha256\|ruleVersion\|scopeFingerprint\|authorizationVersion`）；报告缓存从单例 volatile Map 改为按 scopeSegment 键控的 `ConcurrentHashMap`（原实现是跨用户泄漏点） | ★2026-10-03 收口。定向 95/95、完整无排除回归 **824/824 BUILD SUCCESS**（基线 805→+19，`t2-full-regression.log`）；10 个生产文件变更 + 3 新测试类（ScopeIsolation 7 用例/AuditScope 9 用例/EngineScope 3 用例）+ 7 既有测试适配；收口报告 `docs/tests/observability/openJiuwen七仓AI业务可观测整合-第二包收口验证报告-1003.md`。遗留：`InsightSnapshotCache.PERMISSION_SCOPE_ALL` 常量已无生产消费方，留待 Task 5/6 清理 |
| **OJD-57** | B1 Task 3（R05/R08 会话读写 + L9 兼容入口 + L3 深链）施工记录。**行为级 RED 实证两缺陷**：① 同 event 并发投递抛 `DataIntegrityViolationException`（UK_SESSION_INBOX_PRODUCER_EVENT）表现为 500（B1-L9-03）；② 列表/详情按裸 sessionId 汇总 token/agents，跨系统/跨 producer 撞裸 id 串扰（B1-R05：A 的 10 与 B 的 999 并单行）。**GREEN 期自纠 2 处**：① AMBIGUOUS 409 封套——`ApiResponse.code` 为 int 而 §N.7.1 契约要求字符串 code `AMBIGUOUS_SESSION_ID`，首版误用 `new ApiResponse<>(409,...)` 得 `$.code=409`，裁决改通用 Map 封套 `{code,message,data}`（其余分支维持 ApiResponse）；② 并发测试夹具撞库——`NOT_SUPPORTED` 切片类内用例共享库状态不回滚，测试 2 复用测试 1 的 (producer,session,seq) 键致双 SEQUENCE_CONFLICT，改为用例间独立 session 键 | 实现：IngestService 改 `TransactionTemplate` + 事务外 `classifyIntegrityRace`（DUPLICATE/SEQUENCE_CONFLICT/重抛，不伪装成功）；`LegacySessionBridgeService` 前置校验链（400 身份材料/400 未登记/409 归属冲突/403 越权审计零写）；`SessionEventHttpResponses` 两入口共用 202/200/400/409/422 映射；SessionService 全读路径复合身份（token/agents/详情兜底/spans 汇总）+ `resolveSessionForRead` 三态 + `canonicalSessionUrl` 全量编码；删 `upsertSession` 第二投影与 `findSessionDetailForRead`（newest-wins 静默择中随之移除） | ★2026-10-03 收口。RED 24 红取证（`t3-red-run1.log`）；定向 69/69；完整无排除回归 **857/857 BUILD SUCCESS**（基线 824→+33，surefire `target-20261003-135318`，166 XML）；8 生产文件 + 5 新测试类 33 例 + 既有适配；收口报告 `docs/tests/observability/openJiuwen七仓AI业务可观测整合-第三包收口验证报告-1003.md`。遗留 4 项：大候选分页参数（天然有界，Task 5 按前端需求补）、@DataJpaTest 共享上下文跨类串扰（已规避待查根因）、producer=NULL 历史行（Task 4 迁移）、restoreSessionId SPA 消费（Task 5） |
| **OJD-58** | B1 Task 4（R06/R07/R09/R10 迁移·可靠重放·来源）施工记录。RED 行为级实证：probe 旧判据（索引名存在性）不校验复合唯一索引实际列集合；outbox INSERT 依赖 DB DEFAULT 而非调用方可信 systemKey（默认 Demo）；registrar 无 producer→system 登记（映射缺失即裸 id 无处归属）；ingest 原值/投影 trim 不一致（空白变体成新行）。**GREEN 期发现生产级隐患**：H2 2.3.232 的 DDL（含 `CREATE TABLE AS SELECT`）在事务连接上执行会隐式 COMMIT 当前事务——备份 DDL 走事务绑定连接会破坏 @DataJpaTest 回滚隔离（4 例连锁假红），生产中迁移在调用方事务内被调用时会悄悄提交调用方未提交数据。夹具自纠 2 处：① duplicatedCompositeIdentitiesStillFailFast 直接插重复三元组被 uk_sessions_identity 挡在夹具层，改 DROP INDEX 模拟半应用状态；② 摸底期自造 CONFLICTING_SOURCE_CONFIG 判据违背事实戳权威（§N.1.2 条 3），改写 rebuildFollowsTheFactStamp 正例；先 rebuild 后删壳致 removedLegacyShells=0，改先删壳计数再 rebuild | 实现：`SessionIdentityMigration` 完整状态机（session-identity-v1 与 scope 的 system-scope-v1 不同 key）——备份拆专用连接 DDL（建空表 WHERE 1=0）+ 空表时 DML INSERT SELECT 快照（保首照且不隐式提交）、冻结事实集+sourceConfigHash、unknown 壳按事实证据裁决（空→NO_RELIABLE_PROVENANCE 隔离/同 producer 多 system→AMBIGUOUS_IDENTITY 隔离/唯一归属→先删壳计数再按事实戳 rebuild）、隔离入 obs_migration_isolation（非空→FAILED 可重跑）、COMPLETED 短路幂等；Materializer.removeStaleUnknownShellIfAny（无自身 facts 的壳清、有 facts 的真 unknown 保留）；Probe 新判据 tripleDuplicates/unadjudicatedUnknownRows/uniqueIndexCoversIdentity（INDEX_COLUMNS 实际列集合）；Publisher SPI 携带可信 systemKey+INSERT 显式写列+validateSystemKey；Registrar 登记 mobile-ai-bank-agent→mbank-demo 缺则加/冲突拒绝/不猜 service.name；SessionIdentity.of+Ingest 入口 canonical trim 统一三表 | ★2026-10-03 收口。RED 37 run/10F/13E（`t4-red-run1.log`）；GREEN 4 轮迭代定位 DDL 隐式提交根因（单类/单方法隔离→surefire 顺序取证→H2DdlTxProbe 独立程序确证→专用连接修复）；定向 7 类 38/38（`t4-green-run4-targeted.log`）；完整无排除回归 **876/876 BUILD SUCCESS**（基线 857→+19：新增 2 类 +11、既有 5 类净增 +8，surefire `target-20261003-144834`，168 XML）；13 生产文件（3 新建）+2 新测试类+5 既有适配；收口报告 `docs/tests/observability/openJiuwen七仓AI业务可观测整合-第四包收口验证报告-1003.md`。遗留 4 项：多系统查询代码级硬门待裁决（当前仅 probe 启动阻断）、迁移/回滚运行方法与运维说明未产出（H2 与 MySQL 证据分开，MySQL 演练未做）、producer=NULL 字面行实体回填、迁移触发方式（CLI/端点）未接 |
| **OJD-59** | Task6 开工时没有可复跑的干净库入口：Vite 代理写死 9090，AUTH-E2E-003/004/010 串在一条 serial 里并用「管理组不存在」否定已授权的展示配置。旧库迁移演练仍属于 Task4 尾项，本包不另起一套以免和正在进行的补正抢同一库 | 权限脚本拆成独立用例并改固定菜单白名单；新增 e2e-system-scope 覆盖 L8/L9 与零授权壳。Vite 仅在设置 OBS_UI_PORT / OBS_API_PROXY_TARGET 时换端口，默认仍 8765/9090。运行脚本 scripts/observability/run-b1-task6.ps1 使用绝对路径空 H2。旧库恢复与 MySQL 仍标 NOT_RUN，不代签 | 2026-10-04 用例与脚本已落地，真实浏览器结果待凭据进程跑完后回填，未签收 |

## N. B1 施工级详设：复合会话身份与系统级授权（2026-09-30 补）

> OJD-60当前限定整改结果以N.12为准：本段与下一段“尚未越权复现/未签收”是发现时历史。精确开发设计及测试子检查见`docs/plans/jiuwen-resume-20261004/feedback-write-design.md`。控制台会话评价保原角色但按事务内当前授权与三元组写；不再修改业务endTime。回答级旧表只保既有Demo展示凭据兼容，拒非Demo/碰撞，不称作生产身份；失败/禁用/晚到响应已纳入HTTP/组件/实际浏览器验证。跨系统回答与外部生产门没有随之签收。

> 1004新增OJD-60（本期必须整改，不是延期豁免）：回放满意度另有兼容写路径，`SessionDetailModal`以裸sid缓存评价状态、请求不带完整身份、失败仍标已提交；`SessionViewerPage`传false且Modal未消费satisfactionDisabled。受保护的`POST /api/v1/ai/satisfaction`有OBS_SESSION_READ功能权限和CSRF，但Controller未做数据scope，Service仍findBySessionId。这是源码确认的未闭写边界，尚未做真实越权写复现，不能宣称已有合并写安全证据。移动端反馈独立兼容入口不得直接改成管理端登录；下一施工包先梳理两条入口与可信来源，保留既定角色、不新增推断归属，受保护控制台按完整身份＋当前授权解析，未知/他域同形404，歧义409且零写；public/mobile入口按可信演示身份或其既有验证材料受控绑定，不能信任payload自报systemKey扩权。前端状态改三元组key、真实成功才标已提交，禁用提示须实际生效。补授权内同sid/P/Q、仅他域唯一sid、无授权、撤权、失败提示和legacy Demo正例，HTTP/DB零变更取证后再签。方案权威与测试件同步00；正式94/135/SP8不增号。

> 触发原因：`71 §9` 的 L-2/L-5 与 `72 §C2/§F3/§F4` 只写了"要什么"，没写"怎么改"。本轮对撞代码实测确认**两处都未实现**，因此 `OJ-IDENT-01/02/05/06`、`OJ-LOG-01`、G-T0/G-QUERY 与 `71 §11` OJ-V2 现在都无法签收。本节把改造单元定到可施工粒度；**实施仍需主人单独授权（生产代码变更）**。

### N.0 实测缺口（判据出处，不接受凭记忆引用）

**会话侧**

- `schema.sql:134` 仍是 `CREATE UNIQUE INDEX IF NOT EXISTS idx_sessions_sid ON sessions(session_id)`；`schema.sql:781` 只 `ALTER TABLE` 加了 `system_key` 列，既没进唯一键也没删旧索引。
- `model/Session.java:16-19` 实体上的唯一索引同样只按 `sessionId`，且类里没有 `systemKey` 字段；`model/SessionTurn.java:35-86` 未映射 `system_key`。
- `session/SessionEventIngestService.java:127` 已经解析出 `systemKey`，却在 `:143` 调 `materializer.rebuild(request.sessionId())` 时把它丢掉 ⇒ 身份在投影边界消失。
- `session/SessionMaterializer.java:43,44,49,137`、`repository/SessionRepository.java:25,30` 与 `:35-114` 全部 `@Query`、`service/SessionService.java:93,146,179`、`controller/SessionController.java:40,61` 均无 system/producer 维度；`session/SessionFactEventRepository.java:15` 读的是 producer 无关的裸 `session_id`（而事实行本身是 producer 作用域，见 `schema.sql:369-370`）。
- 无任何"两系统同 session_id"的测试夹具；`session/SessionSchemaContractTest.java:22-77` 只断言 `tool_calls` 索引与建表。

**授权侧**

- `model/AuthUser.java:40-90` 只有功能权限与锁定字段；`security/PermissionCodes.java:17-40` 的 24 个码全是功能码；`SecurityBootstrapInitializer.builtInRoleDefinitions()` 是功能码的并集。`AuthRole.system_role`（`:49-50`）语义是"内置角色"，**不是**数据范围，属命名陷阱。
- `controller/LogQueryController.java:42-51` 连 `systemKey` 参数都没有；`service/LogQueryService.java:70-97` 谓词不含 `system_key` ⇒ 日志查询当前**无条件跨全部系统**。
- `controller/MetricsQueryController.java:180-185` 只校验"是否已登记系统"，不校验"该账号能否看"，且未传即跳过过滤 = 全系统（直接违反 R-41）；`controller/MetricRejectionController.java:39-41` 同样 null 走全系统且无方法级鉴权。
- `repository/SpanRepository.java` 的 18 个 `@Query` 中过滤 `system_key` 的为 **0** 个；`security/` 下测试对 `systemKey/system_key` **0 命中**（无一条跨系统隔离断言）。

### N.0-bis 施工授权后的实况复核（★2026-09-30，纠正本节与盘上不符的 9 处）

主人已授权施工。本节是 **0930 开工前历史缺口**，当时的 9 处更正保留；**1003 后续进度与裁决以 §N.5–N.9 为准**，不据此重复施工或签收。

1. **`session_turns.system_key` 已存在**：`schema.sql:782` 与 `:781` 同批 `ALTER TABLE ... ADD COLUMN IF NOT EXISTS system_key VARCHAR(64) NOT NULL DEFAULT 'mbank-demo'` ⇒ N.1.1 对 `system_key` 是**半完成态**，本轮真正缺的只有 `producer` 列与唯一键换血；实体侧 `model/SessionTurn.java:31-87` 仍未映射该列（`@DataJpaTest` 走 `ddl-auto=create-drop` 按实体建表、`application.yml:33-36 sql.init.mode=never` ⇒ **实体不补字段，测试侧连列都不存在**）。
2. **`session_turns` 还有一个本节未登记的唯一约束**：`model/SessionTurn.java:22-24` 的 `uk_turns_session_turn(session_id, turn_id)` 是**裸 sessionId 唯一键**，N.1.1 只给了索引形态、没给它的 DROP/重建 ⇒ 必须一并改为 `(system_key, producer, session_id, turn_id)`，否则跨系统同名 turn 仍被判重。
3. **`InsightController` 不存在**。实际入口为 `AIInsightsController`、`InsightsEngineController`、`InsightSnapshotController`。原“先补落库字段再谈过滤”**作废**：`InsightSnapshot` 是内存 record，不是表；先收口授权链，再补 record/cache/response 范围，审计存储另核。见 §H1、§N.6 B1-R03。
4. **404 需要动响应封装，且此前未登记为工作项**：`dto/ApiResponse.java:13,37` 的 `code` 只是响应体字段，除 `MetricsQueryController.java:81-82`（`ResponseEntity.status(GONE)`）外**所有查询控制器 HTTP 恒 200** ⇒ QRY-10 断言"HTTP 404 而非 403"必须先给详情类端点换成 `ResponseEntity` 状态映射。另 `TraceQueryService.java:259-261` 对未知 traceId **返回空 VO**（`TraceDetailVO(traceId, [], 0, "unknown")`）、`TraceQueryController.java:104-106` 把一切异常压成 500 ⇒ "无权/不存在/内部错误"三者今天不可区分，必须拆开（否则违反 I-10 的可归因）。
5. **审计 details 有白名单，越权原因会被静默丢弃**：`security/SecurityAuditService.java:42-45 DETAIL_KEYS` 的 13 个键**不含** `systemKey`/`deniedSystemKey`/`reason`，非白名单键走 `:147-151` "warn 后丢弃"；现写入点 `security/JsonAccessDeniedHandler.java:57-58` 的 details 恒为 `Map.of()` ⇒ N.2.3 的前置动作是**先扩 DETAIL_KEYS**，否则"被拒 systemKey 可归因"写进代码也不落库。
6. **N.1.2 的 fail-fast 目前无处安放**：建表由 `config/SchemaInitializer.java:31-48` 手工执行，`:50-57` 对异常 **catch 后只 warn（fail-open）**，`@SpringBootTest` 侧还叠加 `sql.init.mode=never` ⇒ 撞号或建索引失败在启动与测试里都不会变红。结论：**撞号探测不能挂在 SchemaInitializer 上**，改为独立的启动前置组件（缺前提即抛 `IllegalStateException` 阻断，不静默）并配条件装配测试。
7. **收敛面漏了一个仓储**：N.1.3 点名的 `SatisfactionService.java:327`、`TraceQueryService.java:390`、`InsightsEngineService.java:174` 三处调的其实是 `repository/SessionTurnRepository.findBySessionIdOrderByTurnNumberAsc`（该仓储 `:19,24,31,37,41` 全部按裸 `sessionId`，含 `@Modifying deleteBySessionId`）⇒ 与 N.0 第 2 条合并：**`SessionTurnRepository` 与 `SessionRepository` 同批改签名**。
8. **既有夹具会让"单系统默认授权集合"立刻变红**：`LogQueryServiceFilterTest.java:96` 与 `SpanRepositoryOpenJiuwenBusinessQueryTest.java:49` 写入的 `systemKey` 是 `openjiuwen`/`openjiuwen-java`，而存量数据的目录默认值是 `mbank-demo` ⇒ 一旦授权集合按账号生效且不含这些键，`LogQueryServiceFilterTest` 的 `:44,:71,:87` 三条计数断言全红。处理方案：**测试夹具显式声明其授权集合**（slice 测试注入 `SystemScopeService` 替身或补建 scope 行），不得为了让测试绿而放宽服务端默认拒绝。
9. **N.3 的"同批"其实是编译期强制顺序**：`SessionRepository` 的 6 个 `@Query` 是 JPQL 引用实体属性，而 `Session` 实体无 `systemKey` ⇒ **先实体 + DDL（N.1）后谓词交集（N.2）**，不是并列关系。实施顺序固定为：身份对象 → DDL 契约测试 → 投影边界传身份 → scope 解析服务 → 列表类交集与 `applied_systems` → 详情类对象级授权与 404 → 审计可归因 → 灰度开关。

### N.1 复合会话身份

**N.1.1 DDL（H2 与 MySQL 双方言，按本仓既有"ALTER + 幂等"风格，不引入 Flyway）**

```sql
-- 1) 补列（幂等）
ALTER TABLE sessions      ADD COLUMN IF NOT EXISTS producer VARCHAR(64);
ALTER TABLE session_turns ADD COLUMN IF NOT EXISTS producer VARCHAR(64);

-- 2) 先回填（见 N.1.2），再动唯一键

-- 3) 唯一键换血：旧索引必须先删，否则同 session_id 跨系统仍被判重
DROP INDEX IF EXISTS idx_sessions_sid;
CREATE UNIQUE INDEX IF NOT EXISTS uk_sessions_identity ON sessions(system_key, producer, session_id);
CREATE INDEX        IF NOT EXISTS idx_sessions_lookup  ON sessions(session_id);  -- 兼容旧查询热点，非唯一
```

同一身份形态适用于session_turns。上版“materializer仍裸删、outbox无system_key列”属0930前历史：当前materializer主路径已按身份重建，outbox列已加但 `JdbcReliableFactPublisher` INSERT仍省略，不能视为写入已闭合。详见N.6 R05/R09。唯一键口径与metric_fact已有的(system_key,fingerprint)一致，不另起第三套。

**N.1.2 存量处置与前置检查（fail-fast，不许边跑边猜）**

1. 影子备份 `sessions / session_turns / session_fact_events / reliable_fact_outbox` 的行数与 `MAX(id)`；
2. **原“裸 session_id 跨系统重复即阻断”为历史作废判据**。新合同允许跨系统同 ID、同系统不同 producer 同 ID；按完整三元组检查重复、空身份与未完成迁移。旧行 producer=`unknown` 必须与事实事件、outbox、可信来源配置核对，不能因默认值存在就认定迁移完成。
3. 迁移前冻结写入并备份；记录稳定事实事件集合、行数、可用的 MAX(id)、schema/索引、来源配置 hash。唯一归属可从可靠事件重建时，在事务中重建对应投影并处理其旧 unknown 行；多个合法 producer 各自重建，不能塌成一个。无可靠出处或歧义旧行进入隔离清单，先人工裁决，不自动指定 Demo。禁止无条件 UPDATE 全表 producer，也禁止把 quarantine 行当有效业务事实。
4. 新增一次性 `obs_migration_state`：`migration_key` 主键、`batch_id`、`cutoff_user_id`、`state`、`started_at`、`completed_at`、`evidence_ref`（受控相对路径），按 `PREPARED→RUNNING→COMPLETED` 留痕；失败记 `FAILED`。用户播种和身份迁移使用不同 migration_key；未完成只允许迁移/运维模式，不开放多系统查询。旧账号资格按首次冻结的 ID 清单/截止值确定，不能每次重启重新扫描当前零 scope 用户。
5. 完成检查验证复合唯一约束的**实际列集合**、事实/投影守恒、无未裁归属、重复执行无新增、追加事件不保留 unknown 旧投影；合法碰撞数据必须能重启。`MigrationIntegrityProbe` 独立于 fail-open SchemaInitializer，但不能再将合法裸 ID 重复报错。H2 实跑与 MySQL 方言/升级证据分别记账，不能互相代签。
6. 探测 SQL、备份/重建/隔离计数、迁移状态、重启与回滚演练写进证据目录，作为 OJ-IDENT 与 TC-STO/TC-SYS 前置；空库建表两遍不是旧库升级验收。

**N.1.3 代码单元（一个身份对象，禁止各处再拼字符串）**

- 新增 `SessionIdentity(system_key, producer, session_id)`；`SessionMaterializer.rebuild` 改收该对象；
- `SessionRepository` 每个查询补 `systemKey`（必要时 `producer`）参数并在 `@Query` 里落谓词；`SessionService.java:93,146,179`、`SatisfactionService.java:135,176,327`、`TraceQueryService.java:237,311,390`、`InsightsEngineService.java:174` 随签名收敛；
- `SessionEventIngestService.java:143` 把 `:127` 已解析的身份传下去；
- `SessionController.java:40,61` 增加 `systemKey`（可空，语义按 R-41）并在响应里回显复合身份；前端 deep link 带三元组；旧链接唯一命中才 302，多命中返回 409 候选（`OJ-IDENT-05/06`）。

**N.1.4 灰度与回滚（v1.18 覆盖历史双读条款）**：原“旧键兜底、旧索引保留 30 天、只回退读路径”作废。当前 `observability.session.composite-identity.enabled` 仅决定启动探针 WARN/抛错，**不是读写灰度开关**；整改后保持此键用于严格启动校验，交付多系统环境必须 true，false 只允许隔离诊断环境且不得签收。业务读写和授权不随该键放宽。

- 顺序：备份/冻结→迁移资格与归属裁决→重建/约束→独立探针→小流量真实 source→对账→扩流；人类读路径始终授权交集。旧链接只进入授权内唯一解析器，不直接裸读。
- 删的是裸 session 唯一约束；保留的是**非唯一 lookup 索引、影子备份及旧链接解析器**，不能同时声称保留裸唯一键并允许撞号。备份保留期限由运维审批，30 天仅为历史建议而非可无条件恢复的窗口。
- 故障优先停有问题的 adapter/写入、转只读或 `DEGRADED`，仍用复合身份查询；生产配置不得回滚为无授权读。一旦接收多个复合身份共用裸 ID 的数据，旧二进制/旧唯一约束不兼容，**禁止直接回滚**；仅可在隔离副本恢复备份并核对迁移后新增事件，或发布前向修复。每步记录操作者、开关、检查点和恢复条件，不删除权威历史。

**N.1.5 验收判据**：`OJ-IDENT-01`（两系统同 session 的会话/turn/回放零串扰，正例与反例都要留落库行号与 API 响应）、`OJ-IDENT-02/03/05/06`、`TC-SYS-02/03/04`、`TC-QRY` 会话侧、G-QUERY 硬门；逐 ID 写进 `验收账本-oj.md`。

### N.2 系统级授权（与功能权限是两维，缺一不可）

**N.2.1 存储与解析**：现已选 `obs_user_system_scope(user_id, system_key, granted_by, created_at)` 为唯一真值；原角色/用户“二选一”已完成选型，不新增 role scope。`SystemScopeService`：仅 SUPER_ADMIN 取登记目录全集，其余取授权行与目录交集（不是所有 ADMIN 都全给）；集合为空时列表/聚合真实 HTTP 403 + ACCESS_DENIED，详情仍同形 404。无授权、撤销、重启均不得自动扩授；一次性旧账号迁移见 N.1.2，不以哨兵行代替资格截止点。

**N.2.2 交集落点**：所有查询 predicate 必须与授权集合取交集，客户端只能收窄。列表/聚合显式越权真实 403，空参数为授权全集并回显 `applied_systems`；单系统行保留 `system_key`。详情/深链按**授权内复合身份**读取，无权/不存在同形 404，真实拒绝原因仅入审计。原“6 controller + 5 service + 4 repository”只是首批触点，不是完整闭环清单；`InsightController` 名称作废。辅助 IO/汇总、缓存、旧接口、洞察三个入口、时钟拒收、告警等完整调用链按 §N.6 逐项闭合，不能只改主 SELECT。跨系统聚合归属约束见 N.6 B1-R11。

**N.2.3 审计与角色**：越权尝试落 `ACCESS_DENIED`（actor + 被拒 systemKey + 服务端 request_id + 客户端身份），与 `41 §11`、`42 §10` 同构；AUDITOR 只读；权限码真值仍以 `PermissionCodes.java` 与 `41 §6.2` 为准（`00 §1`）。

**N.2.4 兼容性论证**：存量单系统 Demo 不受损——授权集合恰好只含 `mbank-demo`，列表类空值取该集合（即该系统）、详情类按对象自身 `system_key` 判定，逐条结果不变（`T0-2` 对账硬门）。这是 `00` R-41 二分口径在单系统下的等价形态，**既不靠"绕过授权返回库内所有系统"、也不靠服务端"默认系统"兜底**；`55 §6`（API 与前端影响）与 `55 §8`（兼容性与回滚）已按此改写并给两版旧措辞加失效标记。⚠️ 指针更正：`00` R-41 首版与本节原版把 `55` 的落点写成"§5.3 / §5"，实测 §5 是数据模型变更清单、§5.3 是 `upstream_system_code`，与空值语义无关（`55 §11` D-10 记录）。

**N.2.5 验收判据**：`OJ-LOG-01`（跨系统日志）、`OJ-SEC` 组跨五 API 越权负例、`OJ-IDENT-02`、`71 §11` OJ-V2/OJ-V8、G1/G2 门禁；`TC-SYS` 全组与 `TC-QRY`。★0930 补：二分新增的两条判据——**列表/聚合类跨系统结果必须逐行带 `system_key` 且响应回显 `applied_systems`**、**详情/深链类越权必须 404 而非 403 且审计记真实原因**——现有 T0/OJ 用例集里**没有对应 ID**，补用例会动 T0 的 133 基数 ⇒ **★0930 二批已闭合**：主人批准补用例，新增 T0 的 **QRY-09**（列表类 `applied_systems` 回显）与 **QRY-10**（详情类越权 404），T0 基数 133 → **135**（P0 82 → 84），`55 §11` D-10 与 `00 §6` 同步收口。

### N.3 顺序与门禁（防返工）

1. N.1 与 N.2 **必须同批**：predicate 交集与复合身份共用一次签名改造，拆开必然返工；
2. 二者未闭环前不得签收 `OJ-IDENT-01/02/05/06`、`OJ-LOG-01`、G-T0/G-QUERY，也不得声称"多系统并存已验收"；
3. 完成口径：逐 ID 在账本留"命令 + exit code + 报告或 target 路径 + DB/API 证据"；组件级全量绿灯（652/652、672/672 一类）**不得替代**逐案签收；
4. 本批只补文档，未改任何生产代码（**★失效：2026-09-30 主人已授权施工，生产代码改动见下面 §N.4**）；`Python L-c 会话别名`（`jiuwenclaw.session.id`、`gen_ai.conversation.id`）是否在 `openjiuwen-v1.yaml` 治理清单内，属 N.1 同批要一并核的输入（本轮实测：我方 profile 覆盖官方 semconv 62/62，但 L-c 的这两个键未登记）。

---

### N.4 历史施工进展与未完项（★2026-09-30 首批；当前进度以 N.8 为准）

**已完成**

- **复合身份写路径**：`SessionIdentity(system_key, producer, session_id)`（未登记 systemKey 落 `UNKNOWN`，不猜系统，I-1）；DDL 换成 `uk_sessions_identity` 与 `uk_turns_session_identity`、两表补 `producer`、`reliable_fact_outbox` 补 `system_key`，`schema.sql` 连跑两次的幂等由测试守住；`SessionMaterializer.rebuild` 改收身份对象，事实读取与轮次删除都按三元组作用域。测试：`SessionIdentityTest` 5/5、`SessionIdentitySchemaTest` 3/3、`SessionIdentityIsolationTest` 2/2（红的时候确实看到"两个 producer 塌成一行"）。
- **scope 真值与服务**：新表 `obs_user_system_scope(user_id, system_key)` + `ObsUserSystemScope` + `UserSystemScopeRepository` + `SystemScopeService.visibleSystemKeys(AuthUser 或 CurrentUserPrincipal)`，SUPER_ADMIN 取目录全集、其余取授权行∩目录、**无授权行=什么都不给**。测试 6/6。
- **日志查询接服务端 scope**：`LogQueryService.queryLogs(..., SystemQueryScope)` 落 `system_key IN (授权集合)` 谓词，空授权短路返回（不查库、不伪装），显式越权抛 `AccessDeniedException`，控制器把该异常原样抛出以保住 403 与审计；响应新增 `applied_systems`，`LogEntryVO` 新增 `systemKey`。测试 5/5，**并做变异验证**：把 scope 谓词摘掉后"显式 key 收窄"和"部分授权不得泄漏"两条确实转红（说明用例不是摆设）。

**未完项（门禁因此仍是开的，不得签收）**

1. Trace / 会话 / 指标 / 拒收 / 洞察 五条读路径未接 scope：`SpanRepository` 18 个 `@Query` 仍 0 过滤 `system_key`、`MetricsQueryController:180-186` 未传即全系统、`MetricRejectionController` 仍无方法级鉴权、洞察三个控制器与 `InsightSnapshot` 连 system 字段都没有。
2. **详情/深链的对象级授权与真实 HTTP 404 未做** ⇒ `TC-QRY-10` 与 `OJ-IDENT-05/06` 仍 `NOT_RUN`。前置是响应封装改造（`ApiResponse` 让 HTTP 恒 200），且 `TraceQueryService:259-261` 对未知 traceId 返回空 VO、无法与"无权"区分。
3. **审计可归因未做**：`SecurityAuditService.DETAIL_KEYS` 不含 `systemKey`/`reason`，越权原因会被白名单静默丢弃 ⇒ `OJ-LOG-01` 只有在 1/2/3 闭环并补鉴权 API 级用例后才能签收。
4. `SessionRepository` 的 6 个 `@Query` 仍按裸 `sessionId`（列表与统计读路径），`SessionController` 未加 `systemKey` 与复合身份回显 ⇒ 写路径已隔离、**读路径未隔离**。
5. §N.1.2 的撞号 fail-fast 探测组件未建；灰度开关 `observability.session.composite-identity.enabled` 未落 `application.yml`（现行为=直接按新身份写，回滚需按 N.1.4 走）。
6. **内置账号没有 scope 行**（★0930 已闭合，见下面 N.4-bis）：`SecurityBootstrapInitializer` 尚未为 OPERATOR/VIEWER/AUDITOR 播 `obs_user_system_scope` ⇒ 升级后除 SUPER_ADMIN 外**谁都查不到数据**。这是默认拒绝的预期后果，但上线前必须补迁移，否则等于自断可观测面。

**N.4-bis L-6 已闭合（★2026-09-30，同样先见红再转绿）**

新增 `security/SystemScopeBootstrap`（`ApplicationReadyEvent` 触发，`seedExistingAccounts()` 可单独调用）：

- **只给"升级前就存在"的启用账号播种**，每个已登记系统一行，`granted_by = bootstrap`；SUPER_ADMIN 跳过（走目录全集绕过）。
- 每个被播过的账号写一条 **`system_key = '*'` 哨兵行**表示"已经过播种"。哨兵不是登记系统，`SystemScopeService` 与目录取交集时天然把它滤掉 ⇒ 服务层规则"无授权行=什么都不给"**不必开口子**，也没有第二套真值。
- 因此**管理员刻意清空某账号的授权行后，重启不会被自动补回**（哨兵还在 ⇒ 视为"已策划过"）；要重新授权必须显式写行。
- **默认拒绝的代价要说清**：升级后**新建**的账号一律无任何行 ⇒ 什么都看不到，直到有人显式授权。这是 R-41/I-10 想要的方向，但界面上还没有授权入口 ⇒ 遗留 **L-6b**：`UserAdminService` 建号流程与观测台需要一个"授予可见系统"的写路径（含审计），否则新账号在 UI 上是"空的"，容易被误判成数据缺失。
- 另一个小口子 **L-6c**：`obs_user_system_scope` 未纳入 `SecurityBootstrapInitializer.SECURITY_TABLES` 的模式校验，若该表缺失，失败发生在 `ApplicationReadyEvent` 的原始 SQL 错误上，而不是既有的清晰校验消息。本批未改（改它要同步 `SecurityBootstrapInitializerTest` 与 `SecuritySchemaIntegrationTest` 的清单断言，属另一次签名收敛）。
- 测试：`SystemScopeBootstrapTest` 4 条（播种生效、可重复不重复插行、清空后不复活、哨兵不被当系统），先见红 4 条 `UnsupportedOperationException` 再转绿；夹具第一版把未持久化的 `AuthRole` 塞进多对多，触发 `TransientObjectException`，属测试侧错误已修。
- **L-6d（同日自查发现，尚未解决）**：播种的可读集合来自 `SystemScopeService` 与 `SystemDirectory` 的交集，而 `obs_system` **没有任何种子数据**（`grep -c "INSERT INTO obs_system" schema.sql` = 0，登记系统只能走管理端 API）。⇒ 在全新演示库里目录为空，播种给不出任何有效授权行，非管理员账号**仍然什么都看不到**，L-6 的"自断可观测"只算了一半闭合。修法二选一，需主人定：① 引导期把演示系统登记进 `obs_system`（与 §3 演示数据播种同处）；② 播种改为按"数据里真实出现过的 system_key"取集合并仍受目录约束。人工复核路径（报告 §5 第 2 步先手工登记两个系统）此刻仍是有效的临时口径。

**L-6d 已闭合（方案①，2026-09-30 主人指定）**：新增 `ingest/DemoSystemRegistrar`，在 `ApplicationReadyEvent` 且 **`@Order(100)` 早于 scope 播种**（播种方刻意为最低优先级）登记演示系统 `mbank-demo`（`display_name=手机银行演示系统`、`status=ACTIVE`、`mapping_profile=legacy-default-v1`、`resource_service_names=[]`、`deployment_environment=demo`）。三条边界：① **只在全新库登记**——`existsById` 命中即返回 0，运维改过名或换过 profile 一律不覆盖（有专门用例守住）；② `resource_service_names` 写空 JSON 数组而不是编造服务名，因为演示侧的服务名规则尚无权威出处，宁缺不造；③ **不登记 producer 映射**（`obs_system_producer`）——producer→system 的归属要按 §3 演示数据的真实 producer 语义定，留作 L-6e，避免我这边猜一个映射把 `SystemResolver` 的判定链写歪。

**副作用（必须让主人知道）**：目录一旦有 `mbank-demo`，`isKnownSystemKey` 由 false 转 true，`MetricsQueryController:180-186` 那条「已登记才 `withSystemKey`」的分支**从跳过过滤变成真的过滤**。这是方向正确的收紧，但它会让既有指标侧测试与演示查询暴露出来——因此本批改完后压的是**全量回归**而不是增量。

**遗留新增**：L-6e（演示 producer 的归属映射与播种后的授权口径，需在真实演示数据上确认）；以及"注册 + 播种"的**联合** `@SpringBootTest` 级断言仍缺（目前由两侧各自的测试组成传递性覆盖，注册测试证明目录非空、播种测试证明非空目录下授权可解析）。

## N.5 1003 遗留裁决（现行；保留历史但禁止照旧施工）

| 项 | 判断与本期方法 | 证据/完成条件 |
|---|---|---|
| L-3 | **409 并附授权内候选，不是 409 或候选二选一**；原 N.1.3 已定，不再标“待裁决”。旧 sessionId 唯一授权命中才兼容跳转，多命中不得择新 | N.7；OJ-IDENT-05/06；未实现，非已闭合 |
| L-8 | **明确缺能力**：平台前端无系统维度消费。复用原页面，增加共享范围、请求传递、行归属和身份深链；不另建 Jiuwen 专用页面 | N.7；五页面与洞察浏览器证据；不能只修后端 |
| L-9 余量 | **本期 P1 必修**：平台 `SessionService.upsertSession` 裸 id 写入，可能覆盖另一系统或多命中 500；读路径主 turn 修过不代表写路径完成 | N.6 R05；可信机器身份→复合 upsert；重复/并发/重启无串扰 |
| L-10 | 本期必做：先改已知错误组断言及viewer主体取证，再跑平台干净库菜单/路由/API；实缺陷按N.10.3同批修，不直接延期；不据adminPage快照认定VIEWER泄漏 | N.10.3与主计划0A C10；本轮仅明确施工，未跑浏览器 |
| L-6e | 不猜来源原则正确，已找到**真实源码来源** `mobile-ai-bank-agent`；不是要求用户提供所有信息，也不是已有实际投递证明 | 下文来源链；登记映射冲突拒绝、真实请求/outbox/ingest/查询对账后闭合 |
| L-1 洞察 | 补范围正确，但**“先改 InsightSnapshot 表”不适用**。先贯穿人类授权，再补内存 record/缓存/回读/审计范围 | H1、N.6 R03；不能靠新增一个 system 字段宣称安全 |

**L-6e 来源链（静态核实，不虚构运行证据）**：本仓 `src/main/java/com/mobileagent/app/controller/BankController.java` 的业务应答回调调用 `SessionBridge.reportSession`；`src/main/java/com/mobileagent/app/observability/SessionBridge.java` 调 `SessionEvent.create`；`src/main/java/com/mobileagent/app/observability/session/SessionEvent.java` 的 `DEFAULT_PRODUCER="mobile-ai-bank-agent"` 被 create 直接写入；`SessionOutboxConfiguration` 装配本地事务 publisher 与 HTTP dispatcher。故本 Demo 源端登记目标可定为 **mobile-ai-bank-agent → mbank-demo**。下一批只在缺映射时登记，同 producer 已属其他系统时启动拒绝并要求裁决，运维已有映射不静默覆盖。不得推导 service.name，也不得把协议夹具 producer、Java/Python/Studio producer 全映射 Demo。历史 unknown 投影只有其可靠事件/来源证据相符才回填；真实请求发出的 producer、稳定 event ID、SENT/ACK、平台事实和授权查询仍须留证。

## N.6 完整调用链与 B1-Ra/Rb 施工包

**统一模型**：人类入口从 CurrentUserPrincipal 解析 `SystemQueryScope`，请求参数只收窄；未传 scope 的业务读方法不保留“默认机器全集”兜底。后台任务单列 machine API/调用者与可信来源，不从网页入口调用 machine 全集。任何辅助查询/缓存使用同一 scope；会话相关缓存键、join、删除与重建传 `SessionIdentity`。使用结构化对象而非简单分隔符拼键。外层拒绝必须保留真实 HTTP 与审计，不能被通用 catch 改成 HTTP 200 错误体。

| 包/优先级 | 已核实触点与施工方法 | RED→GREEN 与准出 |
|---|---|---|
| B1-R01 / P1 / Ra | `SystemScopeBootstrap` 每次启动给零行用户播种；改 N.1.2 一次性资格清单与 migration state。`UserAdminService` 新账号显式无授权状态，撤销审计保留目标与结果 | 升级旧账户、新建账户后重启、清空 scope 后重启、新登记系统均验证；后三者不得自动扩权 |
| B1-R02 / P1 / Ra | `TraceQueryService` 列表用户补全、详情 user/turn/IO/token，`SessionRepository/SessionTurnRepository` 及缓存均带授权与复合身份。Trace 缺可信 producer 时标缺关联，不借最近同 sid 补全 | A/B 同 sid、同系统 P/Q 同 sid，user/正文/token 各不相同；列表与详情只能读所属值；删辅助谓词必须见红 |
| B1-R03 / P1 / Ra | `AIInsightsController`、`InsightsEngineController`、`InsightSnapshotController` → evidence/snapshot/query → cache/tab/audit。为 `build/buildFresh/tab` 等现有方法新增显式 scope 参数；record 增 H1 元数据；`cacheKey` 使用排序去重的授权集合指纹、授权版本、版本/时间窗。`find(snapshotId)` 改 scope-aware；refresh 只失效当前 scope，cache diagnostics 不泄漏他域 keys/计数 | 零 scope 403；A/B 同窗并发不共用跨域快照；猜他域 snapshotId 404；撤权后旧 ID/缓存不得继续访问；七 Tab 共用同授权快照。HTTP 不再调用 machineSystemKeys/PERMISSION_SCOPE_ALL |
| B1-R04 / P1 / Ra | `MetricsQueryService.queryLlmLifecycle`、`SpanRepository` fallback；`MetricsQueryController` history/trend；SQL/Prometheus/derived query 的每个分子分母与缓存键贯穿 scope。旧表缺可信归属则不启用人类跨系统 fallback，返回缺源/升级提示 | A 正常、B 失败构造 REL-018；A 不能因 fallback 得 B 比率；history/trend、缓存命中与撤权都验证；不是只看主 MetricQueryPort |
| B1-R05 / P1 / Rb | `SessionService` stats/token/agent/详情 enrich、bare cache 与 `upsertSession` 同批收口。现行选型N.10.2：旧POST保人类诊断权限/CSRF，source登记+当前授权校验后仅转可靠事件→materializer，不保留投影upsert。机器events独立token，生产凭据绑定另门。历史“所有写入口可信机器凭据”“可保留upsert”两种泛化措辞作废，以N.10.2为准 | A 的 token 数为10、B为999，A 只能10；同系统双 producer；只有他域行时不能被覆写；两行不报500；重试/并发不重复 turn。新旧 Bridge 不并行双写投影 |
| B1-R06/R07 / P1 / Rb | `schema.sql` unknown 旧投影、`SessionMaterializer` 追加重建、`MigrationIntegrityProbe`；按 N.1.2 迁移资格/来源、重建与运行期合法碰撞分开 | 真实旧库快照→升级→追加→二次升级→重启；unknown 与真实 P 不重复留存；合法碰撞能启动、歧义归属不得假绿 |
| B1-R08 / P1 / Rb | `SessionController`、`findSessionDetailForRead`、列表 VO 和链接；实现 N.7，不再忽略 ambiguous 或返回最新 | 授权内0/1/多命中、A可见/B不可见、多producer、旧链接刷新与选择后返回均核验 |
| B1-R09 / P2 / Rb | `JdbcReliableFactPublisher` INSERT 与 SPI 明确可信 `system_key`，outbox retry/replay 不重新按新配置猜归属；有列但省略 INSERT 仍是未完成 | 构造非 Demo事实，检查落库、失败重试、重启、回放身份一致；UNKNOWN 不默认 Demo |
| B1-R10 / P2 / Rb | `SessionIdentity` trim 与事实持久化原值不一致；统一 ingest 规范化后**同一 canonical identity**写事实、sequence、outbox、projection/cache | 首尾空格/空值/alias冲突/重复事件均测试；canonical 值变化造成历史撞号须隔离，禁止直接合并两条既有不同身份 |
| B1-R11 / P2 / Ra+Rc | 零 scope 合同；QLT-011、RecordingRuleDerivedQuery 的 sum/ratio/REL-001 保留每系统序列；显式范围聚合见下文；`AdminSystemScopeController` 审计增加受控 systemKey/动作/结果 | 空 scope 403与审计；范围内无数据200 NO_DATA；撤权即失效；比率按分子分母重算，不能平均比率/分位数 |
| B1-R12 / P2 / Rc | 平台共享前端/API消费、L-10 正确主体重测、账本证据修订 | N.7/N.8；非空差异夹具、列表与详情同身份，菜单/路由/API 三层证据 |

**调用链闭合台账不能止于上表**：下一批先枚举 `observability/frontend/src/api/client.js` 与页面/hooks 的每个真实请求，记录入口路径、功能权限、人类/机器类型、scope 解析、底层 SQL/PromQL、fallback、enrich、cache、响应及测试。已明确要核的入口：LogQuery、TraceQuery、Session（含统计）、MetricsQuery（含 history/trend）、MetricRejection、ClockSkewRejectionSummary；三个洞察入口；Satisfaction、TokenCost、AgentPerformance、ToolStats、ConversionFunnel、Alert 的列表/事件/统计，以及 InvocationRecord、BusinessEvent、PromptVersion 等对象查询。Health、纯目录/配置是否全局仅凭数据合同认定，不能用“管理接口”替代审查；机器 ingest 与人类 query 授权域保持分离。每项必须归入已 scoped、纯配置无业务数据、仅 machine 内部、已禁用旧兼容入口之一，否则 G-QUERY 未过。

**聚合语义**：先保留现有逐系统查询/序列，不能丢 system 标签。若现有页面必须展示授权集合总览，汇总响应必须明确 `scope_kind=AUTHORIZED_SET`、`applied_systems`、窗口/样本/计算口径，不能伪造 `system_key=ALL` 或混入未知系统。跨系统总量/比率须具备可合并证据；分位数无原始分布/可合并直方图就不可算。是否新增“按系统 + 汇总”双输出 API/视图为**待确认产品增强**，本版不要求重建页面或新指标 ID；不影响先修泄漏和逐系统归属。

**第一包施工补充判据（1003，落实I-1/I-4/I-10/I-14，不新增正式ID）**：Trace的报文producer与已登记资源来源相互冲突时，不得借任一来源的会话事实补user/turn/IO/token；可信来源一致后才按三元组补全。Satisfaction低分会话详情同样不得按裸sid取turn。Token/Agent/Tool等活跃功能保留可靠scoped数据，不以整页禁用代替正确查询；只有input证据时保留已知input，缺output/total/cost的字段明确不可用，不伪造0。Tool与Skill不混用目录ID，旧Alert/BusinessEvent若缺可靠系统归属则业务查询显式UNAVAILABLE，不把全局旧数据或0当作授权结果。治理目录为WAITING时不得因旧fact仍在而给出业务值；STALE/source_states须保留，适配window遵循目录。授予、撤销及受控失败的scope审计均须有可归因目标/动作/结果。上述实现与验证状态见N.8.1，不能代签后续洞察/UI/生产门。

同批补充：单边token趋势不能命名为总token；仅token证据不能推造调用数/耗时；Tool的UNSET outcome为未知而非成功；scope迁移已COMPLETED后先短路，不再读取账号清单。保持底层原有显式过滤参数，不因新增scope丢失业务筛选。这些均挂既有子检查，不新增ID。

**Alert混合实体不能当纯配置**：`AlertRule`的currentValue、lastEvaluatedAt、dataSourceStatus、breachStartedAt由求值器写入。规则list/get/create/update响应保留全局配置合同及现有权限，但用detached投影遮蔽无可信system归属的运行态，dataSourceStatus与受控reason明确UNAVAILABLE；不修改托管实体或数据库求值记录。四响应路径都须负例覆盖，不能只修规则列表。事件/统计仍按无可信归属的不可用合同；配置保留不代表业务求值可见。PromptVersion纯配置须以字段/服务依赖证据确认，不凭控制器名判断。

**Trace最小兼容修补**：本包加强回归时发现`extractLastAgentChain`在无HTTP单L0场景把同一L0先作为fallback root、再从tail重复追加。允许同文件只防重复添加已加入的同一root，不改变last-L0/父级选择策略，不重构树/Graph算法。保留无HTTP单L0与SERVER→L0两种原形态，继续校验自身IO/token与跨身份不借值；不能改夹具规避已证实的重复投影。最初“IO虚拟节点”解释作废，真实代码证据及修复验证见第一包报告。

**独立审核补正（T1-F1～F4，同ID子检查，不新增正式ID）**：物理SQL及目录WAITING结果必须对每个授权system建立状态条目，包括无points系统；Token/Agent保留既有按指标ID总状态，兼容新增`system_source_states`（指标ID→systemKey→状态），history/trend保留原data形状并在meta保同等逐系统状态，不能由A鲜值洗白B旧/缺数。Satisfaction日趋势使用有效评价样本分母，空日/全部未评价日比例null且附样本/状态。Trace仅在可信注册resource可建立来源且显式producer一致时借session/turn事实；缺失、未注册、冲突均不补关联，但仍保授权自身span IO/token。详情所有属性复用已经授权的spans快照，不在授权后按traceId另读全局spans。四项须分别实际SQL/原反例RED→GREEN；最终完整回归和scoped独立复核后关闭。

**同F1后处理守卫（Round2）**：主governed查询的百分比全非法、部分非法及空结果归一化不得在重建结果时清除source_states。授权system身份仍完整；按各系统实际有效点/最新非法点更新NO_DATA或STALE，不把非法数据继续标FRESH、不修改合法值/阈值或其他系统状态。真实SQL和主query/batch路径分别验证，不能只测私有helper；定向与最后无排除full/HTTP及限定复审后签收。SQL逐系统读成本随授权系统数量线性增长，单域仍一次；后续性能优化不得以丢状态或扩scope换取查询减少。

空结果归一化的兼容边界：已有完整source_states时，仅空FRESH系统改NO_DATA，原WAITING_*、STALE、NO_DATA保留，总状态按现有strongest规则；否则会把缺源待决错误降为正常无数据。无映射legacy结果维持原归一化合同，不能借此放宽人类scope。该小边界按I-4处理，定向断言分别核系统及总状态，不另建状态策略。

**洞察审计补充（已查实）**：真正的持久实体是 `model/InsightFindingAudit.java` 对应 `insight_finding_audit`，仓储有裸eventId/findingId及全局recent查询。本期在该**已有审计表**追加服务端计算的 `scope_kind`、`applied_systems_json`、`scope_fingerprint`、`authorization_version`；system单域可增加nullable system_key供检索，不能冒充集合身份。旧行范围缺失标UNKNOWN，不从客户端或当前全集回填；普通用户不公开旧unknown审计，管理员受控留档。

`InsightAuditService.record` 必须校验snapshot/finding/证据属于当前授权范围，持久元数据从可信证据产生；actor取已认证主体，不从body自授。timeline/recent及按eventId幂等回读均先做对象授权，猜他域eventId不能返回既有行；只有证据涉及的全部系统均在当前授权集合内才可返回集合审计。未来导出若存在同样scoped。后台全集扫描可用于明确受控后台用途，不把全集快照直接给人类取片。此处需要改的是审计表，不是新建Snapshot表。

## N.7 L-3/L-8/L-10 接口与共享前端施工合同

### N.7.1 旧链接与复合身份

- 保留现有详情路径 `/api/v1/sessions/{sessionId}`，新增可选 `systemKey`、`producer`；二者同时提供为精确三元组，均缺为旧兼容解析，只提供其一返回真实 400（不静默补 producer）。URL 全量编码，sessionId 不能靠字符串拼接混入参数。
- service 返回 FOUND、NOT_FOUND、AMBIGUOUS 三态及授权内 candidates，不用“detail存在”掩盖 ambiguous。精确身份读取先授权再 join，找不到/无权同形404；旧解析先按授权交集匹配：0条404、1条生成 canonical URL、多条**真实409**，受控 code=`AMBIGUOUS_SESSION_ID`，候选仅含授权内 `systemKey/producer/sessionId/displayName/canonicalUrl`，不泄漏他域名称、数量、正文或 user。大候选集合按授权内分页，不按更新时刻默认选中。
- 新增显式HTTP兼容解析入口 `GET /api/v1/sessions/resolve-link?sessionId=...`，唯一授权命中返回302，Location为同源 `/obs/session?sessionId=...&systemKey=...&producer=...`；0/多命中仍404/409。SessionController的静态路由必须优先匹配，不能把resolve-link当sessionId。**原 JSON 详情 API 不302到HTML**，唯一兼容命中保留200并返回canonicalUrl，由SPA router replace。既有 `/obs/session?restoreSessionId=...` 也走同一授权解析，移除旧参数后保留三元组；多命中UI显示候选，只有选择后精确请求。保留obs basename、登录返回地址与刷新/后退，不接受客户端任意redirect URL。
- session列表及详情均回显 producer/system；Trace↔Replay↔Log 导航传递完整已知身份。Trace ID/graph ID 若来源允许碰撞，亦按源系统命名空间治理，不从 sid 或 span 顺序推断 producer/动态路径。

### N.7.2 L-8：平台共享范围，不另建页面

在既有 `observability/frontend/src/api/client.js`、security auth state 和现有 pages/components 增加共享 system scope 状态（当前账号的可读系统来自服务端），默认“授权全集”，选单系统时**所有受影响请求**显式传 systemKey；消费响应 `applied_systems` 验证实际范围。单系统目录/纯配置请求不强行塞参数。切换账号/授权/系统时清理旧页数据与缓存、取消/忽略过期请求，不能晚到旧响应覆盖新范围。

原总览、指标全景、会话列表/回放、Trace树/瀑布/路径图、日志、洞察继续复用；跨系统行显示归属，同系统多 producer 会话带 producer。列表详情以 N.7.1 深链打开，不能点A行却再发裸ID；当前选中项放前端偏好但永远不是服务端授权真值。空授权显示“尚未获系统授权”而非“无数据”，显式越权/撤权及时清空旧数据。用户-系统授权管理复用已有管理页与 OBS_ROLE_READ/WRITE，不为普通用户增加后台入口。

### N.7.3 L-10：先定性，测试脚本不得先当结论

下一批开启**我方平台前端**与绝对路径隔离空 H2 库，完成强制改密，独立 admin/viewer browser context；不调用 auth.setup 默认 adminPage 截图来证明 viewer。记录 viewerPage 的 `/auth/me`、角色/权限/系统集合、菜单逐项 DOM、截图和请求/响应；直接导航禁止路由并请求对应 API。复用 `routeManifest.jsx`、PermissionCodes 与 `SecurityBootstrapInitializer` 的角色定义校准预期，不以“整个管理组不存在”代替具体项断言。

若唯一子项是已授权只读展示配置，则组名是观感/信息架构议题；如产品仍要求 VIEWER 不进入配置页，应区分监控读取展示配置与管理配置页面权限，**不得为隐藏组名撤销渲染必需读权限**。若未授权用户管理/角色/系统设置项或其路由/API可达，才定为权限缺陷，分别修菜单、路由和后端。**“待实测”只描述现状，整改流程与各分支修法已在N.10.3确定，均本期实施，不直接延期**；未批准重定义角色。Studio 仍仅后端轨 A，不启动其前端。

## N.8 最新进度与证据边界（2026-10-03）

取证基线：平台 `dev-jiuwen@4ea1ec4` 加当前工作树；详见 `docs/reviews/observability/openJiuwen-B1进展与质量复核-20261003.md`。0930 B1 报告各轮事实保留，后续结论冲突时本节优先；不得把此处“设计已定”写成“代码已完成”。

| 面 | 当前已有证据 | 当前未完成/需撤回的推论 |
|---|---|---|
| 主投影、主列表、日志谓词、详情404 | B1逐轮代码/组件；此前HTTP认证11条与合成源协议22条切片 | 不等于原生Jiuwen应用业务E2E；辅助IO/token/cache、Bridge和全入口scope未闭合 |
| 回归 | 1003后端当前基线876/876（Task4收口，surefire `tmp/test/maven-targets/observability-backend/target-20261003-144834`，168 XML；此前 Task1 805/Task2 824/Task3 857 逐包递进）；前端AuthShell/permissionModel29/29 | 没有本轮HTTP/原生前端重跑；前端672历史全量不能算当前full run |
| 身份验收 | OJ-IDENT-01此前只测主体turn与两行并存；OJ-IDENT-05/06实现层判据已覆盖（Task3 resolve-link/409候选/三态解析，OJD-57） | R02/R05/R06发现反证，OJ-IDENT-01整体PASS须重开；OJ-IDENT-05/06账本仍BLOCKED（HTTP/浏览器层复验留Task6）、producer=NULL字面行实体回填仍缺（读路径orUnknown兜底） |
| 列表回显 | TC-QRY-09此前三列表切片 | 尚缺大屏/指标曲线/显式收窄等完整判据，不能整案PASS；QRY-10/OJ-LOG-01已测切片保留，不外推全部ACL |
| UI | AUTH-E2E-001/002历史通过；本轮29条组件绿 | L-8未消费系统维度；L-10主体/断言不可靠待重测；真实原应用验证待后续授权 |
| Studio | source/store有H2合同；0930preflight阻断 | 轨A八点未验、解除检查待修；Workflow/Agent不同reader、真实DB/UI与生产门未闭；无会话键仍WAITING_SOURCE |
| 原生业务与生产门 | Python/Java历史纵切片、Java `.16/930` 可构建基线 | Finance receipt、生产身份/ACL、客户Collector G-OTEL-1、完整94/135与生产Studio仍开放；Java无graph definition不猜路径 |

账本只撤回缺乏完整证据的签收，不删除历史成功子场景。OJ-IDENT-01 标 BLOCKED（已知R02/R05/R06）；TC-QRY-09 标 NOT_RUN（完整判据未跑）；05/06解除条件改为实现与复验，不再等待口径裁决。原OJ-LOG-01/QRY-10切片暂保留，补测如发现反例须重开。报告须写数据前提、commit/worktree、命令、exit code、绝对产物路径及复测时间，不能用自洽守卫绿灯代替业务通过。

### N.8.1 第一包接续收口（1003，已签收，仅Task1）

用户最新授权为“先收口第一包”，覆盖本文旧“本批仅文档/待开工”的执行状态，不改变架构/验收口径。只接续执行分包Task1；Task2–8不自动开启。本包承接Ra底座/Trace辅助/非洞察指标与查询，以及C8-1 me投影/batch后端合同；不改七仓或前端，不代表L-8共享UI、L-9写链、L-10浏览器完成。

历史：fc5869f完成61文件与789全绿，但独立审核发现四Important，不签收；Round1 fix144f2f2/798全绿，F2/F3/F4关闭而F1尾端后处理仍丢状态。Round2 fix7eeb703补percent/空结果守卫并经有效RED→GREEN。最后定向35/0/0/0，无排除full805/0/0/0、process exit0、158XML主代理独立累加；真实随机Tomcat/H2 HTTP三方法24/3/12响应，覆盖范围收窄真实A7而非B700、WAITING与非法percent逐系统状态、撤权403/审计及Trace同形404。最终限定复审Spec Compliance/Code Quality均Approved，四Important全部关闭，无新增重要回归，Task1已签收。三个代码提交均本地dev-jiuwen，未推送/合并。

逐项审核见 `docs/reviews/observability/openJiuwen-第一包独立审核-20261003.md`；命令、历史失败/夹具纠错、兼容边界、逐入口台账、精选HTTP证据及提交见 `docs/tests/observability/openJiuwen七仓AI业务可观测整合-第一包收口验证报告-1003.md`。789/798旧快照不代签最终代码，定向轮次不相加。正式OJ94/T0135/SP8不新增ID、不提升全案PASS；Task2洞察、Task3 Bridge/深链、Task4身份升级/恢复/来源、Task5–6共享UI与浏览器、Task7原生业务/Studio探针、Task8整案验收/最终审核均未启动本轮整改，公共写生产归属、Finance receipt、Studio生产DB/UI、客户Collector及TLS/proxy仍开放。

## N.9 排期、待讨论与实施授权边界

1. **B1-Ra 安全**：R01一次性播种→R02辅助Trace→R03洞察全链→R04 fallback/旧API→零scope/审计及真实调用台账；先RED，逐项定向再串行同模块无排除全量。
2. **B1-Rb 身份/迁移**：R05 Bridge/辅助统计→R06/R07旧库与合法撞号重启→R08 302/409候选→R09 outbox身份→R10 canonical写入；保留单Demo T0-2兼容对账，灰度/回滚演练按N.1.4。
3. **B1-Rc 平台UI**：L-10干净库先校准主体/断言，L-8共享范围与完整身份链接；复跑独立API负例、浏览器多账号五页面与洞察，不让serial第一红遮蔽其余安全证据。
4. **B2原排期**：开启原版业务前端做Python/Java真实来源→Collector→平台验证，再Finance Rail/SSE真实receipt、一期Studio后端轨A、生产Studio后续门；原版服务启动/准备/用例/证据必须形成可交付运行手册。当前不因文档更新自行启服务或改七仓代码。
5. 仍待共同讨论：是否增加跨系统总览双输出API/视图；若只读配置导致管理组存在，是否调整分组/页面权限；客户Collector及生产StudioDB/凭据/真实金融测试环境如何提供。这些不阻塞先修本地安全与身份缺陷，未裁前保持现有信息架构、角色权限和WAITING_*口径。

同步执行件：`docs/plans/openJiuwen七仓AI业务可观测整合实施计划-20260927.md` 新增B1返工段；专项测试方案/用例补同一组ID下的必测子场景，**不新增正式ID，不改变94/135/8基数**。本批是方案修订，后续实际代码、测试、E2E及最终审核/重构另等用户安排。

## N.10 L-8～10本期落地整改设计（v1.19；不是直接延期的遗留）

> 2026-10-04接续：Task2–4已有实现及模块回归报告，但Task4四项尾项未闭，Task5 A/B/C完成、D及生命周期/范围核验未闭；“Task5未开启”是历史状态。当前dev-jiuwen，禁止混入LangChain/Dify在途设计。最新接续前端全量exit1：763条已执行通过、returnTarget.test.js含JSX导致一套未加载，不签全量绿。

本节把N.5/N.7的原则收敛为确定施工单元。**三项均纳入本期B1准出**；“尚未实施”只描述代码现状，不代表排除范围。L-8/L-9已有确定方案；L-10已有必须修改的测试点和按证据触发的产品修法，不再停在“待定性”。只调整我方平台共享能力，当前无需修改Jiuwen七仓前端。

### N.10.1 L-8：授权范围→共享状态→API→原页面

**补齐两个已查实的接口缺口**：`dto/MetricBatchQueryRequest.java` 当前只有metricIds/from/to/step，`MetricsQueryController.queryBatch`固定调用authorizedSystems(null)，所以即使页面传systemKey也不能收窄；`frontend/src/api/client.js`成功拦截器只返回body.data，会丢掉批量指标的body.meta.applied_systems。必须同批修，不能仅加下拉框。

| 单元 | 精确文件（前缀分别backend/src/main/java/com/observability与frontend/src） | 合同与输出 |
|---|---|---|
| 当前账号范围投影 | `security/AuthController.java`、`security/dto/AuthUserResponse.java`、`security/SystemScopeService.java` | 在现有GET auth/me附加readableSystemKeys（排序去重，目录交集）、systemScopeRevision（授权key集合canonical JSON的SHA-256）。新增SystemScopeView record及snapshot(CurrentUserPrincipal)。不向普通用户暴露全目录、producer注册配置或凭据；不改角色权限码 |
| 共享状态与选择器 | 新增`context/SystemScopeContext.jsx`、`components/SystemScopeSelector.jsx`；改`main.jsx`、`components/AppLayout.jsx` | AuthProvider内、AuthRoot外挂SystemScopeProvider；顶栏时间选择器旁放系统范围。useSystemScope返回mode、selectedSystemKey、readableSystemKeys、generation、selectSystem、refreshScope。mode为loading/all/single/none/selection-required；默认all只代表授权全集，不是全库 |
| API与范围元数据 | `api/client.js`、`api/normalizers.js`及其测试 | 显式增加systemKey与signal参数，仅业务query包装函数使用；不全局给auth、配置、写入、machine API注入范围。includeMeta=true时保留{data,meta}，默认仍返回旧data以保组件兼容；新增normalizeScopeMeta从meta.applied_systems或列表data.applied_systems归一范围 |
| 批量指标收窄 | `dto/MetricBatchQueryRequest.java`、`controller/MetricsQueryController.java` | 新增optional systemKey，旧构造器/旧body兼容。authorizedSystems(request.systemKey,principal)，同时给每个MetricQuery落范围/显式withSystemKey；不只改回显。空参数=授权全集，越权真实403，零授权真实403+审计 |
| 五页面与洞察接线 | `pages/DashboardPage.jsx`、`pages/MetricsMonitorPage.jsx`、`pages/metric-monitor/useMetricMonitorData.js`、`pages/SessionViewerPage.jsx`、`pages/TraceExplorerPage.jsx`、`pages/LogViewerPage.jsx`、`pages/AIInsightsPage.jsx`；`hooks/useInsightCatalogRows.js`、`hooks/useInsightTabSlice.js` | 全部从同一context取范围，查询effect/缓存键包含generation与systemKey；大屏/监控批量调用includeMeta=true再消费data，不让meta被当metric ID。洞察依赖Ra范围安全收口；未接scope旧入口不得用全局结果补空 |
| 归属与导航 | `components/SessionTable.jsx`、`components/SessionDetailModal.jsx`、`components/SessionReplay.jsx`、Trace列表/详情现有组件、`api/normalizers.js`、`utils/nav.js` | 行保留systemKey、会话保留producer；单域可用系统标记，跨域列必须可辨。fetchSessionDetail接收{systemKey,producer,sessionId}，旧string参数仅旧链接解析；Trace/Replay/log互跳及restoreSessionId按N.7.1保全身份 |

**确定状态规则**：

1. 登录/me成功后从服务端范围初始化；没有新范围字段不能沿用旧账户范围，显示“系统范围尚未就绪”并停业务查询。readableSystemKeys为空进入none，显示“尚未获系统授权”，不发假全集请求、不把页面填0。
2. selectSystem仅接受ALL_AUTHORIZED或当前可见key，all请求省略systemKey，single显式传key。generation单调递增；切账户、范围revision变化、切系统、退出/401均使旧generation失效并清旧数据、选中行、详情弹窗、洞察snapshotId和相应缓存。
3. AppLayout的业务路由子树以userId与generation组合key重挂，保留壳层/当前URL/时间偏好，但旧页面数据不能先闪一下；新请求用AbortController并在提交state前再核generation，双保险挡晚到响应。全局alertCount也清零/重新scoped查询，不留前账户badge。
4. 授权撤销：窗口重新聚焦或业务403时调用refreshMe，拿新revision；选中系统不再可见进入selection-required，提示“系统授权已变化，请重新选择”，清旧数据且不自动扩大为全集。对象404继续按对象错误展示，不全局退出登录。正常无数据与无授权分开。
5. 对本次请求计算expected applied systems：all为该代me授权集合，single为[key]。响应范围不符则拒绝呈现、刷新一次me，仍不符显示受控“查询范围不一致”错误并留诊断request ID；不以客户端过滤冒充后端修复。列表/单域序列保system归属，集合汇总依N.6 scope_kind呈现，禁止冒充单域。

   1004实施补正：当前未建立统一服务端HTTP request_id回传，前端给受控错误增加clientQueryId并在提示中显示“客户端校验编号”，不伪造服务端request_id/traceId或声称已接入服务端关联审计。日志列表和Trace行/详情直接显示来源systemKey，缺失标“归属未提供”，不猜共享选择或默认Demo。
6. URL恢复必须校验完整三元组与可见系统；登录前只保留N.7.1允许的sessionId/systemKey/producer或旧restoreSessionId，不接受任意redirect。RequireAuth/AuthContext与permissionModel的安全返回路径要增加受控query白名单，不能继续只取pathname丢身份，也不能放开当前拒绝外部/编码跳转的安全规则。

**后端最小改动边界**：auth/me只加当前账号投影、批量指标补收窄参数、必要详情参数按N.7.1；其余后端scope泄漏由Ra/Rb原任务负责。不另建Jiuwen页面，不重做指标目录/存储，不改结构树/瀑布/路径图算法；缺graph definition仍WAITING_SOURCE。scope安全与复合深链、接口元数据先完成，后做页面接线；未完成接口前只允许组件fixture，不签UI集成。

### N.10.2 L-9：旧Bridge禁止裸写，复用可靠事件单一投影

**安全域澄清覆盖N.6 R05泛化措辞**：当前 `SessionController.POST /api/v1/sessions` 是 `OBS_ADMIN_DIAGNOSTICS` + 人类Session/CSRF诊断入口；机器真实采集是POST `/api/v1/sessions/events`，经IngestTokenFilter独立token。不能为了修Bridge把诊断端点放进machine/public白名单，或拿body中的systemKey当授权。

**确定选型**：保留旧POST路径作为受控兼容入口，**取消直接upsert投影的第二条写路径**；只把经过校验的canonical事件交给现有 `SessionEventIngestService.ingest`，唯一由SessionMaterializer按三元组写sessions/turns。当前本Demo `BankController→SessionBridge→SessionEvent.create→Outbox` 已走事件路线，无需重新改业务前端。

新增 `session/LegacySessionBridgeRequest.java`（record：String systemKey, SessionEventIngestRequest event）与 `session/LegacySessionBridgeService.java`。接口固定 `SessionEventIngestResult ingest(LegacySessionBridgeRequest request, CurrentUserPrincipal principal)`：

1. 保留人类功能权限/CSRF；先SystemResolver.resolveProducer(event.producer)得到已登记system，必须与request.systemKey相同并落在SystemScopeService当前授权集合。producer未登记或身份缺失400；归属冲突409；已登记但未授权403并审计，不能先写后查。
2. 请求event必须含schemaVersion、稳定eventId、eventType、occurredAt、producer、sessionId、sequence，turn级事件还要turnId；使用现有canonical snake_case字段与safeProjection白名单。旧flat map缺身份/幂等材料返回真实400、code=LEGACY_BRIDGE_IDENTITY_REQUIRED，指明迁移到events合同；不再默认mbank-demo/unknown、不从sid推user、不用当前轮数造eventId/sequence，不把unknown状态兜底为成功。
3. event只能走同一ingest事务/inbox去重/事实落库/复合materializer；不由兼容service直接save Session/Turn，不再手动turnCount加一、tokens累加或写全局Redis副指标。保留原eventId与producer供ACK核验；重复事件不增加turn/tokens，sequence冲突409。
4. 抽取 `session/SessionEventHttpResponses.java` 给两个Controller共用HTTP结果映射：ACCEPTED202、DUPLICATE200、INVALID400、SEQUENCE_CONFLICT409、UNSUPPORTED_SCHEMA422；未授权异常不被通用catch包装成HTTP200。并发同event的唯一冲突需在已回滚事务之外确认既有同事件，再回DUPLICATE，不能返回500或在失败事务内继续读写；不同event抢同sequence回409。
5. `SessionController`改typed body、传真实principal；删除或收为拒绝旧无身份调用的 `SessionService.upsertSession(Map)`，删除仅该路径使用的turn直写/累加辅助方法。搜索所有调用者逐个迁到typed adapter，不能保留绕过校验的包外入口。
6. 机器events路径继续独立token，不复用人类scope/浏览器cookie；source归属由登记解析，生产“凭据→允许producer”绑定仍按生产身份门执行，**单个共享ingest token不等于生产级producer归属认证**。此项边界不妨碍本期关掉旧诊断裸写。

**L-9关闭条件**：A/B及同系统P/Q同sid均正确；只有B行时A写入不覆写B；每turn都有同一完整身份；稳定event重复、失败重试、进程重启与并发均不重复计数/不500；直接旧flat POST失败且DB零变更；受限诊断账号不能借producer写他域；机器token不能调用诊断POST，人类Session不能替代machine token。旧Demo事件路线的channel/reroute/安全投影/回放保留，裸SQL方法移除后重新核所有enrich读路径。

### N.10.3 L-10：确定整改流程与每种结果的修法

**已经确定要改的点**：`test/observability/e2e-auth-rbac.spec.mjs` 的VIEWER“管理组整体不存在”断言与现有DISPLAY_CONFIG_READ冲突，必须改为具体菜单项白名单/禁用项负例；显式截viewerPage并attach它的me与请求证据，不能用默认adminPage自动快照。这两项不是等待外部环境决策。

| 检查结果 | 确定整改文件/方法 | 关闭判据 |
|---|---|---|
| VIEWER仅看到已授权展示配置子项 | 修`e2e-auth-rbac.spec.mjs`、`auth.setup.mjs`；保留现权限与分组，不撤销监控必需配置读权限。组标题是否改名仅可选观感增强，不算L-10未闭 | VIEWER可读展示配置API、没有写按钮/写请求；禁止项和直达路由/API全部拒绝，角色契约无回退 |
| me权限正确但菜单出现禁止项 | 修`components/Sidebar.jsx`与`security/permissionModel.js`的真实subject传递；先过滤manifest再分组，空组移除；生产无AuthProvider/权限字段缺失默认拒绝 | 无权限、部分权限、feature关闭、切账号后禁止项都不出现；不能只隐藏组而保留路由 |
| 菜单隐藏但直达页仍能进入 | 修`components/AppLayout.jsx`、`security/RequirePermission.jsx`、`security/routeManifest.jsx`；菜单与router共用同一权限谓词，异步me未就绪不渲染敏感页面 | 直接URL/刷新/返回均403页，无敏感请求发出；登录深链及obs basename仍可用 |
| 直接API仍能读/写越权 | 修对应controller方法权限及`security/SecurityConfig.java`矩阵/CSRF，不改machine/public路径；范围越权另落实SystemQueryScope与审计 | 真实HTTP403、拒绝审计、DB前后零变更；匿名401、合法管理员正常；不能仅靠前端按钮隐藏 |
| me给VIEWER错误的管理权限或旧主体残留 | 修`SecurityBootstrapInitializer`的定义漂移、`AuthController`投影或`AuthContext`状态切换；只恢复41/42已定权限，不借此次重定义角色 | 新库/已有库、退出重登/换账号、角色撤销后的me与UI/API一致；版本失效机制真实生效 |

**独立固定oracle**：VIEWER允许总览/指标/会话/Trace/日志，洞察还受feature flag；保留展示配置读取。VIEWER不应有告警规则、系统设置、指标字典管理、用户管理、角色管理、安全审计菜单或对应未授权路由/API；AUDITOR只读配置/审计按现种子权限，OPERATOR告警按其READ/WRITE。测试不能仅复用生产filter函数算期望，否则同源错误会共同变绿。

干净库采用绝对文件路径、独立backend/UI端口，凭据只经环境变量。分别创建零授权和单系统授权VIEWER；完成功能权限/菜单验证时不要把零system scope造成的403误当功能路由过滤成功。强制改密、auth/me主体、CSRF均先验证。现组合AUTH-E2E-003/004/010的菜单、路由/API、退出/旧Session分为独立测试块/证据，不让第一条菜单失败遮蔽其余检查；不新增正式ID。

**L-10关闭不是“判了观感就结束”**：须有正确viewer主体证据、当前角色契约单测、菜单/直达路由/读写API三层正反例及退出/旧会话回归。如果仅脚本错，修脚本并真实复跑即可关闭；如果有产品缺陷，按上表修后再跑，不延期等下一期。当前未运行这些浏览器步骤，因此不声称已经关闭。

### N.10.4 本期施工顺序与验收件

L-10先校准脚本/主体，能独立做安全负例；L-9落可靠事件兼容适配并验证；L-8先范围投影与批量收窄/元数据，后共享状态、原页面/导航、浏览器对账。Ra全调用链安全、Rb迁移/身份为联合上线前置，不因三个子包单测绿就单独发生产。任务清单和命令见主计划§0A，测试断言见专项用例附录L8～10落地验收；正式94/135/SP8不增号，旧成功切片保留。这批仍只输出设计，不启动生产施工。

### N.11 Task4尾项施工补正（2026-10-04，OJD-58承接）

1004补测裁决：显式迁移模式暂停DataCleanupService启动及定时保留期清理，避免先删旧数据后拍备份；日常模式保持原行为。旧身份枚举同时覆盖sessions与turns，孤立旧turn也须可靠重建或隔离。行为RED12例3F、0E见接续日志，不新增正式ID。

Task5导航补正：回放导航同时写受控URL，不依赖未挂载页面的瞬时事件；restoreSessionId携带已知完整身份时保全身份，半身份拒绝降级。成功后保留canonical URL供刷新/返回，关闭才清理。此前“消费后立即清理”是历史说明，以本段及N.10.1规则6为准。详情不得沿用列表数据掩盖404；关闭、换对象、卸载及代际变更取消请求并拒绝晚到提交，同路由新query重新消费身份。图表算法不改。

本节落实已有N.1.2/N.1.4，采用公共query gate加严格启动probe，不只启动阻断。SystemScopeService.requireReadableSystems在授权交集与显式收窄之后，实际集合大于1才检查session-identity-v1状态COMPLETED、隔离清单为空与实际完整性。失败抛AccessDeniedException，真实403及现有拒绝审计；灰度开关false不关查询门。Session/Metrics/rejection列表不得绕过公共入口。对象级详情保持404合同，不因授权全集含多系统就封掉已明确归属对象；机器摄入、auth/me、配置及迁移运维不经过该门。

迁移仅在停写维护窗口显式启动；新增opt-in启动参数observability.session.identity-migration.run-on-startup=true，先于严格probe。不新开管理HTTP写端点。新空库允许初始化空检查点，但有历史行不能自动迁移。第一次影子备份涵盖sessions/turns/facts/outbox；保存来源hash与稳定事实快照、备份完成标记，失败/二次不刷新首照，追加事实不改冻结证据。旧NULL/空白producer与unknown均作为未裁旧行，只按可靠事实重建；删除旧壳/turn谓词覆盖NULL，不借读兜底声称实体已回填。操作失败状态FAILED而非永久RUNNING。

probe索引检查改用JDBC元数据验证唯一性、实际列及表归属，检查sessions和turns完整身份、孤立旧turn与隔离清单；H2实跑不代签MySQL。MySQL没有可控环境时明确BLOCKED，并在运维手册列解除条件。回滚只允许停写后隔离副本恢复首照并核对新增事件；不降授权、不恢复裸唯一约束、不覆盖生产库。实现后必须新增行为反例RED→GREEN、后端全量与H2运行演练证据，Task4不因本段设计就签收。

1004历史取证（最新覆盖见N.12）：上述Task4四尾项代码/H2范围已补齐，定向25、物理旧schema升级/另一DB恢复1例纳入当时889/889、172 XML、exit0。Task5新行key按三元组，有效RED5条1F→5/5，当时前端96文件804/804、build46.30s exit0；真实平台浏览器第11轮15/15、exit0，包含实际回放dialog/归属、刷新及返回前进；runner安全前置4/4。历史OJD-58四尾项与OJD-59“旧库恢复NOT_RUN/真实浏览器待结果”仅指当时，不代表本轮H2及平台结果。完整矩阵、原生Task7和MySQL/生产门未签。历史方法和失败轮次见`docs/tests/observability/jiuwen-task4-tail-task5-validation-20261004.md`，不按重叠回归数签94/135/SP8。

## N.12 1004反馈写安全、非空三视图/日志与原生入口补测

本节覆盖N.11及OJD-60发现时“未行为复现/待补”状态；不删除历史、不新增94/135/SP8正式ID。完整开发/测试合同见`docs/plans/jiuwen-resume-20261004/feedback-write-design.md`，逐轮结果与方法见`docs/tests/observability/jiuwen-feedback-trace-native-validation-20261004.md`，00 R-55/R-56/I-14同步。

- OJD-60限定整改：控制台独立严格DTO，OBS_SESSION_READ与CSRF保留，事务内读取当前目录授权，三元组精确写；legacy裸sid只授权内唯一写，歧义409候选仅授权内，未知/他域同形404零写。反馈不修改业务endTime。public/mobile原DTO不接自报身份，只保可信Demo/既有answer_presented兼容；非Demo/撞sid/多个用户hash/无展示凭据拒绝，不降级写Session。
- UI评价三元组状态，真正disabled/缺身份禁用、真实HTTP成功才“已提交”、失败可重试、切换/关闭/卸载丢弃旧代响应。初始真实HTTP6例5F/0E及UI8F均先红，定向27/33绿、实际反馈浏览器绿。
- OJD-61新问题及修法：TraceDetailVO漏system归属，合法非空详情在前端被拒。增systemKeys（存储span实际集合）及唯一时systemKey，不依赖可信Session才给归属；多系统不假设首行系统，服务端仍全集合授权，UI逐项核当前可见范围。后端10例2F/0E及UI3例2F→定向16/14绿。
- 已登记A/B服务的synthetic-platform OTLP，真实入库/API/UI验证非空三层结构、瀑布3条、显式定义拓扑含未执行节点、无定义Agent明确提示不造图、日志精确筛选/近似ID排除/跨系统授权。最新平台19/19、后端899/899和173 XML、前端97文件816/816及build exit0；不是原生业务/Collector证据。
- 原生Swarm dev-stable@f38d72ba17：实际SDK从.venv site-packages加载0.1.16（旁边core checkout不自动生效）。原始前端tsc/Vite构建成功，真实Gateway/AgentServer连通，由原UI发无工具/无交易指令，本机确定性模型回复+实际chat.final验证2/2。未mock UI/WS/runtime，但未验证Rail/outbox→平台导出，不是finance/icbc_shanghai交易receipt。上游源码未改，未切分支/升级共享环境。
- Studio遵守backend-only轨A；本轮预检有依赖锁/运行配置/索引及DB前提未满足。生产DB/query接线、Java并发/缺图边界、客户Collector、真实业务身份、MySQL/TLS、整案矩阵与独立审核/重构仍OPEN；本轮结果不代签这些门。
- 反馈未声明并发撤权与提交的线性化保证；匿名Demo展示凭据不等于生产用户身份，回答级旧表未泛化多系统。新风险必须按上述报告跟踪，不隐藏在“安全已完成”总句中。

## N.13 1004原生可靠事件对账与全部遗留任务

现行执行合同：`docs/plans/jiuwen-resume-20261004/native-reconciliation-design.md`；去重清单：`docs/reviews/observability/jiuwen-remaining-work-inventory-20261004.md`。优先补原始Swarm UI实际session→真实Rail→SQLite outbox→平台事实/投影→原Replay/Trace/log页面，不向摄入接口人工补事件。不改变D1默认Collector方案或一期Studio backend-only锁定；原生本机模型不签Finance receipt。

**OJD-62（本轮新反例）**：首轮真实UI完成后source没有该session事件，只有`__prewarm___session`两行。日志显示RailManager缓存于租户，新Agent绑定后被全局“已注册”集合抑制。按用户既有上游修改授权，改`jiuwenswarm/agents/harness/common/plugins/rail_manager.py`：注册状态按Agent实例弱引用保存，异步操作捕获原目标/集合，保同实例幂等、不清空其他Agent注册。新增上游`tests/unit_tests/agentserver/test_rail_manager_instance_registration.py`，预热后新实例与await中切换目标两行为反例先2F，再与租户隔离测试5/5。既有rail实例缓存合同未泛化改造，任意有状态rail并发隔离不可据此宣称。完整复跑尚以本轮报告为准，不能拿定向5条签原生对账完成。

完整判据：实际event ID集合相等；15字段与可信system戳相符（nullable如实空）；start/complete同turn，序列正确；代理仅在真实平台202后制造丢ACK，重试获duplicate200、source最终SENT，facts/turn/session不增；trace同ID、有效父子、树/瀑布非空，graph无定义不猜；日志按原session可查并在原页面可见。safe_projection为空只证明边界回放，不得称完整正文回放。测试模型/Collector均本机依赖，不签生产身份、银行receipt或客户G-OTEL-1。

对账外遗留按交付包计：**19必做（一期17，Studio生产与回答级跨系统两项后续）+3条件增强**；LangChain/LangGraph、Dify另2阶段。完整ID/落点/优先级/解除条件在清单正文，不把每条未签验收当作新缺陷。实测正式OJ94：PASS1/FAIL1/BLOCKED3/未填89；T0135：PASS1/NOT_RUN1/未填133；SP8未填8，合计235未签完整通过，不等于235缺陷。899/816/平台19及原生切片按R17逐判据映射，仍不整体签收。

**本轮复跑结果与补正（不整体签R00）**：源适配缺session曾造unknown-session，新增3例RED→4/4绿，改为缺/空身份在留序列/事件前拒绝；真实个人版audit为no-op，provider开启仍无业务日志。SessionSink在实际事件持久化后用官方logger发带真实span context的生命周期日志，仅身份/边界类型、不转发提示词或整个应用日志；日志失败不影响可靠事件，重试不重复日志。新增真实LoggerProvider/SQLite测试1F→7/7绿，测试含关闭/日志失败分支。native runner强校验JDBC确为本次独立库后才注册source，行为1F→2/2绿。无平台生产代码改动。

第5轮原UI真实纵切片`NATIVE-RECON-01` **1/1 exit0**，run=`20261004-234418-9e993e0d`：实际两事件15字段相符、同turn、start attempt2最终SENT、平台facts2/turn1、trace树9/业务瀑布2/OTHER7、无图定义、日志2（同trace，TURN_STARTED/COMPLETED）、真实API与原页面截图。**瀑布本来过滤HTTP/DB/OTHER，因此不能要求与原树等量**；此前等量断言是测试oracle错误，不以此改平台算法。仍有源root/model缺kind、safe_projection空、UI缺数显示0、失败/取消/重启/采样0等原生矩阵待补，R00保持部分闭环。客户Collector/Finance等外部门不变，正式94/135/SP8不升级整案PASS。方法/逐轮失败/精选证据见`docs/tests/observability/jiuwen-native-event-reconciliation-20261004.md`。
