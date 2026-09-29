# openJiuwen 与 LangChain 可观测开发/验证差距审核（2026-09-29）

> **同日第二轮独立复核及用户追认**：初版“Studio 全排二期”调整为“一期仅后端/API-only、无 LLM 轨 A 安全探针，二期生产接入”；用户明确不构建/启动 Studio 前端，`vite dev` 也不运行。P0 身份、ACL、receipt、可变行、Collector 等缺口继续有效。七仓已 fetch 不等于工作树已升级；下表严格区分远端能力、源码存在、真实运行与平台闭环。

| 仓/线 | 与初版/新文档的差异 | 本轮裁决 |
|---|---|---|
| Python `agent-core` | `AgentRail` 11 钩子与官方观测 Rail；`WorkflowSpec` 有 `edges/stream_edges` | 采纳为公共生命周期 source 与图定义候选，但 Rail 不代替交易 receipt；OTLP HTTP 发 protobuf，当前 JSON receiver 不可直连 |
| `agent-runtime` | Loki `AuditLogTab` | 与我方日志查询有有限功能交集，跨系统指标/Trace/Replay/ACL 数据面不同；“完全不重叠”过度 |
| `jiuwenswarm` | 远端 `dev-stable@13178e69` 新增默认关闭的 SQLite trajectory store，工作树 `f38d72ba17` 没有 | 两态记录；不同于 `dev/enterprise_kub` 旧代外送链，不把远端代码当已运行 |
| Java `agent-core-java` | `BaseWorkflow` drawable 有图/边 API；我方 session alias 补丁在 `.17` 工作树 | Java 框架并非无图，Runtime `.16` demo 只是没发布图；`.17` 补丁不能算 `.16` 已实现 |
| Java `agent-runtime-java` | `.16/930` 本机离线 compile 19/19；`.17/develop` 配本机 artifact 在 adapter 模块失败 | 当前交付锁 `.16/930`；不能由本机日志推断上游 CI 永久红，`.17` 迁移先核 artifact provenance |
| Java `agent-solution` | opt-in handler/outbox 局部可用，无金融 receipt | 维持初版 P0 Finance 终态与生产身份缺口，依赖 Runtime `.16` |
| `agent-studio` | 画布/导入/执行/评测/源表存在；草案缺 `/api/bank/chat` 必需 `sessionId`，导入要认证 multipart+`space_id`；IF 校验不是实走分支 oracle；workflow 未见 mode=1 写入 | 用户已确认一期仅原版后端认证 API→安全 fixture→源表/评测同 ID，无前端；二期补可变行、图版本、mode、PII/ACL、共享查询/UI。H2 15/15 不等于闭环 |

**已判断**：Collector 协议转换是当前 Python exporter 接我方 JSON 入口的必要环节；Studio 生产能力不能因源码/API 存在而签收；Java 当前锁 `.16/930`；Rail 源与业务终态分门；Studio `id>cursor` 可能漏同 row 终态，须 RED 复现。**已裁决**：Studio 一期后端-only 轨 A 探针，不做原生前端或生产接入签收。**仍待外部提供/决定**：Finance 非生产 receipt 服务与字段/账号；Studio 只读生产同构 DB、workflow 发布 mode 与写入时序；客户 EE ConfigMap/现场权限；`.17` 上游构建 artifact/CI 基线与迁移期次；LangChain LC-Q1～Q4。缺前提时标 BLOCKED/WAITING，不记 PASS。本轮未启动七仓原版前端或重跑 92/133。

> 性质：只读审查与整改建议，不是验收报告或新设计裁决。现行口径仍以 `design/00` → `71/72`（openJiuwen）、`55/56`（共享 T0）、`57/58`（LangChain）、`60`（效果）为准。审查基线为主仓 `dev-jiuwen@e99fbe3` 加本地未提交改动；七仓可能是浅克隆，分支结论只对本地所列 ref 有效。本轮**没有**重跑构建、测试或 E2E；下述“已通过”只指 2026-09-28 已存测试报告的历史切片。

## 1. 审核结论

平台已有可复用的 OTLP 摄入、指标目录治理、Trace 结构树/瀑布/路径视图、会话事件与回放、日志查询和洞察指标取证；Python 与 Java 各有真实运行时到当前平台的窄链路证据。但“代码存在/组件回归绿”与“业务系统五页面同一笔业务贯通、系统隔离、生产可接”仍有明显距离。专项用例按 ID 行实测 **92 条/15 组**；共享 T0 按含加粗 ID 的行实测 **133 条/16 组**；LangChain **140 条/14 组**。三套均没有逐案执行记录与签收，不应报总体通过。

截至本次审查，可作为既有证据的仅是报告中的 backend 652/652、frontend 672/672、Python/Java 局部运行时与合成日志 UI 纵切片；它们发生在这批未提交 Finance、Studio、LangChain 代码之前，不能证明当前工作树全绿。新代码须先独立审查、跑 RED→GREEN，再纳入正式验收。

| 目标面 | 已证实的局部能力 | 未闭环或证据不足 |
|---|---|---|
| Python/Java Trace | 当前平台可查真实 Python 及 Java 运行时 Trace；Java 4-span 树/瀑布曾在浏览器可见 | 同业务五页面串联、全部 kind/异常时钟/采样不完整、生产 system attribution 未验 |
| 会话回放 | Java `.16` 同一请求的 SQLite outbox SENT、Replay 1 turn；Python 有局部浏览器切片 | 会话复合身份未落到物化/查询，完整内容、sampling=0、乱序/冲突/重启现场未逐案验 |
| 动态路径 | 合成图可显示已走/未走节点；Java 无图时未伪造路径 | Java 上游无 graph definition；当前只显示“无图定义”，OJ-TOPO-02 要求的显式 `WAITING_SOURCE` 尚未过 |
| 指标/大屏 | 21 个 OpenJiuwen instrument 有 disposition，错误映射已撤销；合法秒→毫秒样本有回归 | 目录空项仍须 `WAITING_SOURCE`；同笔真实运行的指标对账、96 指标旧路径双跑 CSV、页面证据未齐 |
| 日志 | user/session repository predicate 与合成 OTLP→认证 API→`/logs` 页面局部通过 | 缺服务端系统可见集/ACL、真实 Jiuwen 同 trace/session 关联、全路径 PII 注入 |
| AI 洞察 | 现有 governed metric evidence/rule 基础可复用 | OpenJiuwen trajectory/context fact ref、只读取证/零业务写、LLM 白名单与同业务页面往返未验 |
| Finance 业务终态 | 公共 Lifecycle/Outcome SPI、持久 publisher/retry 已有；本轮新增严格 receipt Profile（未重新跑测） | `finance/icbc_shanghai` 尚无可信交易 receipt source；HTTP/SSE `success` 不能证明成功 |
| Studio | H2 source/projector/store 合同；本轮新增 opt-in reader/health（未重新跑测） | 生产 DB、可变行终态复访、宽 ID 映射、共享查询/UI、真实原生前端均未接通 |
| LangChain 二期 | 离线契约与本地 SDK 图运行局部修复已留工作树 | Collector→平台→五页面、真实/假模型双轨、140 条逐案和 LC-Q1～Q4 裁决均未完成 |
| 部署/可选 Sink | 本地 `otelcol-contrib.exe` 与 G-OTEL 配置 preflight 脚本可用 | 客户 EE ConfigMap/三信号有效端点/端到端探针未验；Tempo/Langfuse fan-out 未启用、OJ-SINK 六条未执行 |

## 2. 必须整改的问题（按风险）

### P0-1：跨系统会话身份与对象级授权未闭环

设计 `72 §C2` 和 OJ-IDENT-01 要求 `(system_key, producer, session_id)` 隔离。实际 `schema.sql` 虽给 `sessions/session_turns/session_fact_events` 加 `system_key`，`Session` 仍以 `session_id` 唯一，`idx_sessions_sid` 仍是唯一索引；`SessionEventIngestService` 调用 `materializer.rebuild(sessionId)`，后者按裸 ID 读 facts/Session；`SessionService` 列表、详情、turn、桥接 upsert 也按裸 ID。两个系统复用会话号时可能合并或覆盖，甚至向无权用户泄露。必须先用两系统同名 ID 的 H2 失败用例复现，再设计兼容迁移、复合键和旧深链冲突处理；不可只在前端加筛选。

`AuthUser/AuthRole` 当前只表达功能权限；`LogQueryController/Service` 的 user/session 条件是检索过滤，不是服务端可见系统授权。需要同一授权决策覆盖大屏/指标、Trace、会话、日志、洞察及深链对象读取，未授权 `systemKey` 拒绝而不是回退全集。OJ-LOG-01、OJ-SEC-03、TC-QRY/TC-UI 不可签收。

另有需裁决的文档冲突：`55 §5.3` 规定空 `systemKey` = 用户可见系统全集；`72 §F4` 规定旧客户端空值 = 授权默认系统。建议按 API 类型明确列表/聚合与详情/旧深链语义，并在实施批次同步 `00 §§1/2/3/6`、55/72、用例；在裁决前不能对空值行为施工或签收。

### P0-2：Finance 真实交易终态缺“真值源”且上游存在假成功风险

`agent-runtime-java@origin/icbc_shanghai` 原生前端 `a2a_service/.../static/index.html` 确实存在，可作为后续原生 UI 入口。但同分支 `Transfer.transfer()` 返回空 Map 占位；`FundPlanningSupport.normalizeTransferResult` 在缺 `transferStatus` 时默认 `success`；`NorthboundSseService` 对非 error 事件也给 `success=true`，并产生 `conversation_end`。因此当前仓无法从“工具调用/HTTP 200/流结束/Agent 回答”确认交易结算。主仓新增 `ExplicitReceiptOutcomeProfile` 只认可显式状态与非空 receipt ref，方向正确，但没有上游真实 receipt、operation/attempt/event 关联与 outbox 投递，OJ-LIFE-02/03、OJ-E2E-03 仍不通过。应由业务源头提供非生产安全交易服务和权威终态事件；公共 adapter 继续框架无关，本地平台只映射、可靠投递、幂等和展示，不伪造回执。

该 Finance 分支应用配置中还存在字面 API 凭据（审查仅确认存在，未输出值）。在任何启动/共享配置/截图前，需上游 owner 撤销轮换、改为 Secret 注入并扫描历史与日志；不得用该配置调用真实金融或第三方服务。OJ-SEC-04 挂起。

### P0-3：Studio reader 会漏掉可变 source 行终态

`JdbcStudioTraceSource.readSummariesAfter` 只查 `id > cursor`；`LowCodeTraceIngestService` 在 `status=start/running` 且 detail 已存在时也 `projectAndAdvance`；`JdbcStudioProjectionStore` 对已投影同 row ID 的内容 hash 变化会拒绝，且当前 reader 没有复访已推进 row ID 的路径。若同一 `trace_summary` 后续更新为 `finish/error`，成功/失败/终态时长可能永久丢失。这是从代码可推导的**待复现风险**，不能以 H2 “插入时即终态”测试排除。后续应确认上游真实写入时序；若可变，增加持久 pending/复访队列与终态重投影语义，同时让审计 hash/版本可演进，覆盖重启、重复、终态变更、TTL 告警。

Studio 新 `StudioReaderConfiguration/Coordinator` 当前为默认关闭、只读源、schema fingerprint 和 health 的未提交增量；其测试不能替代生产 DB 账号/表 schema/真实 `mode=1` 检查。投影目前只存 `studio_trace_projection.projection_json`，没有进入共享 spans、会话、指标查询和五页面；原生 Studio UI 未验。上游 trace/span ID 可能长于平台 `spans` 64 字符列，需批准无损外部 ID 映射或迁移，禁止截断。Studio 是二期；一期保持 `NOT_IMPLEMENTED`，但“完整 92/133”验收不能把二期条目算通过。

### P0-4：原生 UI、客户 Collector 和逐案证据尚不足

原生 `jiuwenswarm@dev-stable` Vite + 后端曾成功启动、浏览器看到了配置/历史会话；使用原页面发送无害“1+1”时出现 `Evolution rail config mismatch ... signal_trigger: False != True`，未获得业务响应到平台的完整链路。此为当次环境/配置下的真实阻塞，尚未定位根因，不能据此归咎平台或算 E2E 通过。Finance `/gh` 与 Studio 原生前端尚未按本轮要求跑通。重测要用隔离工作区、明确前端/后端/Collector 版本与端口，保留 request、receipt/event、平台 API、浏览器截图同一 correlation ID。

本机 `otelcol-contrib.exe` 存在，历史报告“PATH 中没有工具”不能再当作本地配置检查阻塞；本轮此前的 preflight 定向 10/10 仅证明配置负例和 CLI validate，并不证明客户 EE ConfigMap、实际三信号端点和探针链。G-OTEL-1/GATE-01..09 仍是现场门，不能用本地脚本成功替代。

### P1-5：二期 LangChain 局部改动的治理与验证边界

工作树新增 `adapters/langchain-py`、`demo/credit-mall-langchain`，并修改 57/58/计划/测试件。SDK 级修复涉及并发 graph reducer、checkpointer、`to_json()` 丢失条件 `path_map` 后改显式路由清单，以及缺 `metadata.session_id` 拒发。旧 SES-02 文本“落 UNKNOWN 会话”已改为拒发，较安全；但这属于验收语义变化，必须在批准施工批次同步 `00` 作废/不变式/变更记录并核对 `57/58`，不能让当前未提交文档单独成为权威。LC-Q1～Q4 仍未批准；RAG、工具目录 ID 等不可擅自补齐或冒称测试通过。140 条仅有本地合同切片，没有 Collector/平台/原生 demo 五页面证据。

### P1-6：路径/洞察与可选 Sink 状态需“显式缺失”

Java Runtime `.16` 没有上游 graph definition；不应从 span 顺序猜路径。先把当前“无图定义”升级为机器可判的 `WAITING_SOURCE`（OJ-TOPO-02），后续若业务侧提供版本化 graph definition 再接静态图/实走边合流。AI 洞察仅对有治理目录 ID、足够样本、窗口和稳定 fact ref 的证据给结论，缺口显示 evidence gap，不复制原文 PII。Tempo/Langfuse 是可选镜像 Sink：未启用时六条 OJ-SINK 标 `未执行-可选关闭`，不是 PASS；要宣称并行支持时需单独启用并跑失败隔离、出域掩码、深链和数量不合并测试。

## 3. 测试/报告口径问题

1. 2026-09-28 报告的 652/652、672/672 与多个定向数字是**旧工作树快照**；本次新增/修改源码与测试后没有当前全量回归、没有新报告。尤其 Finance Profile/Studio Reader/LangChain 代码未纳入那次全量结果。
2. 92/133/140 均按用例文件 ID 行重新计数；“一 ID 一证据”台账目前不存在。已覆盖的单测可作为证据附件，但不能替代每条预期、原始输入、实际输出、环境、责任人和结论。
3. 92 条含 Studio 二期与可选 Sink；133 条含 Studio mode/LCSEC 与客户 Collector 部署门。必须在报告中同时给“当期范围内签收率”和“全量通过数”，不能用范围外、BLOCKED_ENV、SKIP 冲抵 PASS。
4. 原生前端 UI 故障、受控生产/客户环境不可用、真实 Finance receipt 缺失应逐项标 BLOCKED_ENV/WAITING_SOURCE，并给复测入口；无外部依赖的 TC-KEY、TC-CODE、TC-SKEW 等不得顺延。

## 4. 需要外部确认/提供的前提

- 授权语义：空 `systemKey` 在列表/聚合/详情/旧深链各按何种规则处理，以及可见系统集合由哪个身份系统维护。
- Finance：允许的非生产交易/回执服务、权威终态字段与 receipt 样例、失败/撤销/重试样例；上游先处理配置凭据。
- Studio：只读生产同构 DB、脱敏 schema/样例、`trace_summary` 状态是否原行更新、更新时序、ID 长度与字符集、原生 UI 测试账号；没有这些不能批准 reader 启用。
- 客户 Collector：实际 EE 渲染后的 ConfigMap、端点/网络/临时探针权限；没有这些不能签 G-OTEL-1。
- Java graph definition：若无上游版本化定义，则确认保持 `WAITING_SOURCE`；不以 span 顺序兜底。

后续实施顺序、逐案补测矩阵、准出与回滚见 `docs/plans/openJiuwen与LangChain可观测补测整改计划-20260929.md`。
