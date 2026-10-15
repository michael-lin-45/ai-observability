# 阶段① 实跑记录（1015）

配套：详设 `docs/specs/observability/design/79-Jiuwen高码银行业务验收载体-开发详细设计-1014.md`（§13 台账 P-24..P-55）、
测试方案与用例 `…-测试方案-1014.md` / `…-测试用例-1014.md`、手工验证手册 `Jiuwen高码载体手工E2E验证手册-1015.md`。
复跑工具：`test/observability/jiuwen_java_carrier_matrix_scenarios.py`（本记录第 2/4/5/9 行由它产出）、
`test/observability/jiuwen_java_carrier_reconciliation.py`（平台侧四判据）。

**结论先说：阶段① 没有闭环。** 第三版（10-16）复测后的分布：
**2 行可签**（第 9 行并发父链独立 —— 它原来夹着的"日志"一腿按主人要求拆成 SCT-15，状态 `NOT_RUN`；
第 10 行跨系统同名 session_id —— 10-16 补齐 Trace 腿后整行签，见 §3.2，对照半边是灌入的探针数据）、
**5 行判 FAIL**（第 4、5、6 行 —— 都踩在用例自己写的反向断言上；第 4 行 10-16 按授权落了第一刀，真机仍 FAIL，根因改判到内核，见 §3.1；第 11、12 行是 10-16 新跑的，各撞上一条载体级缺陷，见 §3.3）、
**4 行有真机证据但被具体缺陷挡住**（第 1、2、3、8 行）、
**1 行实测前提缺失**（第 13 行：本载体 0 条 span 带图运行身份，对照 `mbank-demo` 4238 / `native-jiuwen` 117 ⇒ GRF 组在载体侧无法开工，见 §3.5 与 79 §13-P-70）、
**1 行本轮没跑**（第 14 行，要改 `mobile-ai-bank-ui`，本批不动那个仓；第 7 行是 `SKIP`）。
**轮次身份已在入口这一侧改对并被单测证明**（79 §13-P-56：该类 13/13、整模块 532 跑 0 失败、m2 制品 364333 字节 / 21:06），但真机数字没变 —— 吃掉轮次的是叶子侧仍按 `runtime.parentTaskId` 记的那条身份，改它要动并行会话未提交的文件，本轮按"只动这一处、别覆盖对方在制品"的要求没有动。

挡签的新缺陷四条：**P-51 轮次去重去了真轮、P-52 turn 指向哪条 trace 不确定、
P-53 下游宕机被吞成一句道歉文本、P-54 取消/拒办被渲染成 completed**；
另记 **P-55**：本载体不产 OTLP 日志，凡判据含"日志按 session.id 命中"的行都缺这一半证据（已拆成 SCT-15）。
10-16 又记三条：**P-63** = P-53 的第一刀（轨内写 span 状态）已落地且单测绿、制品确认进了进程，但真机仍看不到 ——
根因是内核 `ObservabilityRail` 独占工具 span 且无条件置 OK，**这一腿不在载体侧一行代码里能补**，三条路待批复；
**P-64** = 两处开工前置（ext 依赖版本要跟 classpath 已解析的一致；故障注入必须"叶子先起→入口注册→再停叶子"）；
**P-65** = 第 10 行 Trace 腿的补法与边界（对照半边是按已登记 producer 灌入的探针数据，只证归属隔离）。

## 1. 环境（跑这些行用的同一套）

| 件 | 端口 / 身份 | 备注 |
|---|---|---|
| `intent-bank-router`（入口） | 18200 | 第一版用 364409 字节 / 16:15 那枚（含会话级去重）；第二版用 **364333 字节 / 21:06**（入口轮次身份改成按请求盖） |
| `balance-agent` | 18201 | 第 4 行故障注入时被我停过又起回（`-RerankerPort 18097` 避免撞已占用的 18099） |
| `transfer-agent` | 18202 | |
| mock reranker | 18099 / 18097 | **跑的是 `git show HEAD:` 取出的快照 blob**，不是工作区那份被并行会话改过的 |
| 事件契约网关 | 18300 / 18301 / 18302 | 分别指余额、转账、入口 |
| 业务前端 | 5173 / 5174 / 5175 | 三个 vite 实例，各指一个网关 |
| 共用观测栈 | 9090 / 8765 / 19318 | 全程未清库、未重启 |

## 2. 逐行实跑

| 行 | 场景 | 实跑会话 | 实测到什么 | 判定与依据 |
|---|---|---|---|---|
| 1 | 单轮查询（smoke） | `mx1015a-turncount`、新制品复跑 `mx1015i-turncount`（`turnCount=1`、恰一条 COMPLETE、9 条 span OK） | THINK×21 → CHUNK×6 → COMPLETE，5.43s，正文 12,800.50 元（CNY）；一次输入 ⇒ **恰一条终态**、平台 `turnCount=1`；1 个 `chain.IntentBankRouter` 根下有 `tool.a2a_delegate` + `llm.qwen3.8-27b` | **不签整行**：SCT-01 的 ② 要"日志按 `session.id` 命中"，本载体不产日志（P-55）。smoke 性质本就"不作为验收标准" |
| 2 | 多轮澄清 | `mx1015d-clarify`（旧制品）→ **`mx1015j-clarify`**（入口身份改成按请求盖之后复跑） | 三轮输入：`我要转账` ⇒ INTERRUPTED「请提供收款人姓名和转账金额（金额需大于零）。」；`给张三转100元` ⇒ INTERRUPTED「请确认是否向张三转账100元。」；`确认` ⇒ COMPLETE 带回执。每轮恰一条终结态 ✓、同会话 ✓ | **不签**：换新制品仍是 2 行、`sequence` 仍缺 2；两行里带 `turn_` 前缀的是入口身份、裸 uuid 那条是**叶子按 `parentTaskId` 记的** ⇒ 入口这侧已改对、合并来自叶子侧（P-51 真机未解）。判据 ①"不少于 3 轮"在会话事实层面仍不成立 |
| 3 | 工具调用成功（入口委托叶子） | `bank-20261015-133756`、`mx1015a-turncount` | 同一会话 3 条 trace，业务 span 同时含 `chain.IntentBankRouter` / `tool.a2a_delegate` / `chain.BalanceAgent` / `tool.query_balance`，逐行 systemKey 正确 | **不签**：这轮 turn 的 `traceId` 只指到入口那条 trace（`chain.IntentBankRouter` + `tool.a2a_delegate` + `llm`），**叶子那条 trace 没有任何 turn 引用** ⇒ 回放看不到委托内部（P-52）。另：判据 ①"结果回写业务码"未满足（无业务码可回写） |
| 4 | 工具调用失败 | `mx1015f-toolfailure`（**运行期停掉 18201**，再从入口打「查我的余额」） | 网关事件 THINK×18 → CHUNK → **COMPLETE**，正文「当前服务暂时不可用，请稍后重试。」；平台侧该轮 span **全部 status=OK**（含 `tool.a2a_delegate`），会话 `status=completed`、`turnCount=1` | **FAIL**：SCT-04 三条期望（TOOL 子 span 为错误 / 失败原因在详情与日志可见 / 回放终态为 ERROR）全部不满足。委托异常被 A2A 客户端吞成一句文本，遥测里没有任何失败信号（P-53） |
| 5 | 拒办 / 风控中断 | `mx1015e-refuse`；新制品复跑 `mx1015k-refuse` —— 两轮 `outcome` 仍是 completed ⇒ FAIL 维持 | `给张三转100元` ⇒ THINK×23 → INTERRUPTED；回「取消」⇒ CHUNK×4 + COMPLETE「转账已取消，未执行任何操作。」；平台两轮 `outcome` 都是 **completed** | **FAIL**：踩中 SCT-05 反向断言"不得把拒办渲染成 completed"；且载体根本不产业务拒办码（`businessResultCode` 无从填），与 P-42"载体不做越界拒办"同源（P-54） |
| 6 | HITL 人工确认 | `mx1015e-refuse`（确认腿：`raw-hitl-probe-1`） | 中断 → **字面**「确认」→ 执行，回执含转账单号 TR-DEMO-0001；中断 → 「取消」→ 一句"已取消"文本 + COMPLETE | **FAIL**：SCT-06 ②"回放区分已确认与已取消、取消不得记完成"与 ③"取消不得升级成 completed"都被取消腿踩中（P-54 同一处）。确认腿本身证据是齐的 |
| 7 | RAG 检索 | — | 未跑（需 core `retrieval` 能力，载体没有） | **SKIP** 维持 |
| 8 | 流式 + THINK | `mx1015a-turncount`、`ui-cards-1` | THINK 全部由 `llm_reasoning.payload.content` 驱动、与 CHUNK 分段不混排；无 THINK 信号的轮次一条都不发（合同测试第 4/15 组）；首块 1.2s 级、终答 5.4s 都有实测来源 | **部分**：① 满足；②"回放区分思考流与正文"未证（会话事实里没有思考流的落点）；③ 未被违反。**不签**（属阶段② 事件层，判据还缺回放那一腿） |
| 9 | 并发多会话 | `mx1015h-c01..c20`（26.7s）与新制品复跑 `mx1015m-c01..c20`（**60 轮 / 23.3s**） | 60/60 都是 COMPLETE，0 异常 0 空终结态；平台 20/20 会话都有 trace，**每会话恰好 3 行**；**跨会话共用同一 traceId 的条数 = 0**，串链样本空 | **可签（日志腿已拆出）**：60/60 COMPLETE、每会话恰 3 行 trace、**跨会话共用同一 traceId 条数 = 0** ⇒ SCT-09 转 PASS。**限定**：只说明本样本未踩中 OJD-52，交付线那个实例字段存 root span 的缺陷仍在上游在档；日志腿拆成 SCT-15（`NOT_RUN`）—— 近 24h 平台日志 34 行全部来自 `native-jiuwen`，本载体 producer 0 行（缺在载体侧，不是平台读不到） |
| 10 | 跨系统同名 session_id | `bank-20261015-133756`（会话腿）→ **`row10-20261016-a`**（补齐 Trace 腿，见 §3.2） | 会话列表同时两行、按复合身份区分：`mbank-demo`/`mobile-ai-bank-agent` `turnCount=1`，`mobile-bank-jiuwen-java`/`…-e2e` `turnCount=2`，轮次没跨系统相加；精确三元组详情各 200；**裸 sessionId 详情 409 `AMBIGUOUS_SESSION_ID`**（候选两条），不是 500 也不是并成一行。10-16 补：同一裸 id 的 trace 列表 4 行（载体真跑 3 + 对照灌入 1）、逐行 systemKey、traceId 不相交、turn 不跨系统指 trace | **PASS**（10-16，判据①②③满足；判据②的"日志"一腿已拆到 SCT-15 单独挂 `NOT_RUN`，不由本行抵掉）。对照半边是按已登记 producer 灌入的**探针数据**、不是 `mbank-demo` 业务真跑，本行只证归属隔离。对照系统按详设 §10 原文是 `mbank-demo`，用例旧文写 `java-jiuwen` 已改回；`java-jiuwen` 只在 `mbank-demo` 投不进时当替身（本轮投得进，未用替身） |
| 11 | 采样=0 | `row11-20261016-sampling`（采样 0）与对照 `row11b-20261016-sampling`（采样 1） | 入口侧确实归零（对照轮入口有 4 条 trace，span 数 3/2/9/2），**叶子侧仍 3 条 trace × 5 span**（`chain.BalanceAgent` / `http.request` / `llm.qwen3.8-27b` / `tool.query_balance`，OK 12 + UNSET 3）；会话 `turnCount=3`、每轮恰一条终态、`totalDurationMs=24020` 是真值、`tokenSource=WAITING_SOURCE`、假 0 字段清单为空 | **FAIL**：判据①"无 span 入库"不成立 —— `openjiuwen.service.otel.sample-rate` 不是载体进程里的唯一采样器（79 §13-P-66；命令行核实入口与叶子都拿到了 0）。反向那半（不得渲染成 0 会话/0 延迟）**未被违反**，但前置"Trace 侧为空"在整载体上造不出来 ⇒ EVT-14 只能记"无法评估"，不算验过 |
| 12 | 崩溃重启续投 | `row12-20261016-a`：入口带死端点 `-BackendPort 18999` + 固定 `-OutboxDir` 打 2 轮 ⇒ `Stop-Process` 模拟崩溃 ⇒ 用**同一份库** + 真端口 9090 起回 | 崩溃前 outbox 4 行 `PENDING`（`attempt` 6-7、`last_error=INVALID_INGEST_ACK`）；重启后 4 行全部离开 PENDING、`attempt` 涨到 9，**2 条 SENT、2 条 `DEAD`（`HTTP_409`）**；`seq 连续无洞`、`event_id 无重复`、平台没有重复轮 | **FAIL**：续投机制本身成立（换进程用同一份库确实接着投），但"seq 守恒、事实不丢"不成立 —— 入口的 seq 1/2 与**叶子**写同一个 (producer, session_id) 的唯一键相撞，重试到上限被判 DEAD 永久丢弃（79 §13-P-67）。同一晚对照轮里叶子侧 seq 1/2/3 也全 DEAD ⇒ **正常轮次也在丢终态事件**，不只是崩溃场景。三条出路（每服务一个 producer / 入口单点记终态 / 平台改幂等合并键）待批复 |
| 13 | 多意图编排 + 图定义 | 只读 SQL + 8 条 trace 详情复核（`evt11-20261016` 那批） | 本载体**没有任何 span 带图运行身份**：按系统数 `graph.run.id` —— `mbank-demo` 4238、`native-jiuwen` 117、`scope-a`/`scope-b` 各 10，`mobile-bank-jiuwen-java` **0**；抽样的 8 条本载体 trace 里 `graphDefinition` 为空、`graphId`/`graphRunId`/`nodeId` 全 null | **前提缺失，不能签**（79 §13-P-70）：不是"还没跑"，也不是平台没说明原因 —— 无图运行身份时平台按代码就是不设 `graphDefinitionUnavailableReason`（`TraceQueryService:742` 直接 return）。缺口在载体侧（上游入口是 DeepAgent/意图路由，本来不导出图定义）。GRF-01/03/05/10 因此无法开工；只剩 GRF-02 的反向那半可证，且它要浏览器截图 |
| 14 | 业务漏斗埋点 | — | 未跑（要改 `mobile-ai-bank-ui`，本批按主人要求不动那个仓） | **未跑** |

## 3. 本记录挡下来的五个新缺陷

| 编号 | 一句话 | 证据 |
|---|---|---|
| **P-51** | 轮次去重把**真轮次**也去了：第 2 行三轮只落两行，缺的正是 `sequence=2` 那次真中断。去重键用的是上游 pending task 身份，而澄清续接几轮共用同一个 task。**入口侧已改对（先红 2 条 → 13/13，模块 532 全绿），真机数字未变**，合并来自叶子侧仍用 `parentTaskId` 的身份 | `tmp/debug/mx-clarify2.json`、`read13.txt`、`ext-install-1015.log`、`mx-clarify3.json` |
| **P-52** | turn 的 `traceId` 指向哪条 trace 取决于"哪个服务先记了终态"：入口轮指入口 trace，委托轮反而指到 `chain.TransferAgent`；余额委托那轮回放看不到叶子内部 | `tmp/debug/read11.txt`（同一记录里两种指向） |
| **P-53** | 下游运行期宕机被吞成一句道歉文本：`tool.a2a_delegate` 仍 OK、会话仍 completed、网关仍 COMPLETE | `tmp/debug/mx-toolfailure.json`、`tmp/debug/read7.txt`（span 状态逐条 OK） |
| **P-54** | 用户"取消"被渲染成 `completed`，且载体没有业务拒办码可填；越界请求同样被模型答应下来（P-42 同源） | `tmp/debug/mx-refuse2.json`、`tmp/debug/read11.txt` |
| **P-55** | 本载体不产 OTLP 日志 ⇒ 凡判据含"日志按 `session.id` 命中/隔离"的行（SCT-01 ②、SCT-04 ②、SCT-09 ②、SCT-10 ②）都天生缺一条腿 | `/api/v1/logs?sessionKeyword=mx1015h-c01` 实测 0 行 |

P-53 与 P-54 是同一类问题的两面：**失败与非完成态必须落成信号，不能只落成文字**。
补法只有两条正路：要么在适配层把委托异常与取消语义落到 span 状态 / 终态字段（有真来源），
要么把这两行判据改成"能证的部分"并明示缺 code —— **不许**从展示文案反推状态，那是本仓反复禁的。

## 3.1 10-16 复跑第 4 行（主人授权的 P-53 第一刀落地后）

改了两处、都确认进了正在跑的进程：① `IntentRoutingRail.afterToolCall` 在 `requestForceFinish` **之前**用结构化
`ok=false` + `code` 写 span（`setStatus(ERROR, code)` + 属性 `openjiuwen.delegate.result_code`，不读文案），
模块加 `opentelemetry-api`；② runner 的顶替清单从 3 件加到 4 件，日志确认
`agent-core-ext-intent-suite 132994->133853B`，炸开副本里的 class 反查得到新方法名与属性名。
单测先红（`expected: ERROR but was: UNSET`）后绿（模块 **87 跑 / 0 失败 / 0 错误**）。

| 会话 | 注入顺序 | 结果 | 判定 |
|---|---|---|---|
| `mx-1016tf-toolfailure` | **错**：先停叶子再起入口 | 3 条 span、全 OK、`span_status_mix=OK:3`、2.12s 应答「未匹配到可执行的银行业务或本地能力，请补充说明。」，trace 里**没有** `tool.a2a_delegate` | **本轮不作数**：委托这一步就没发生，测不到 P-53（P-64）。入口意图目录只剩 4 个候选（余额 card 没登记），reranker 全给 0.01 |
| `mx-1016tf2-toolfailure` | **对**：叶子先起 → 入口起来注册 card → 运行期停叶子 → 再打 | 应答「当前服务暂时不可用，请稍后重试。」4.59s；2 条 trace / 8 条 span、`span_status_mix=OK:8`；`tool.a2a_delegate` 属性里有完整结构化失败 `{"ok":false,"code":"REMOTE_UNAVAILABLE","message":"ConnectException","remoteAgentId":"balance-agent"}`；trace 级 `businessStatus=UNKNOWN / businessStatusSource=WAITING_SOURCE`；会话 `status=completed` | **仍 FAIL**：我写的那个属性**一条 span 上都没有**、状态全 OK。根因不在我方 rail —— 内核 `agent-core-java 0.1.16` 的 `ObservabilityRail`（`javap` 反查）把工具 span 放在 `OtelSpanContext` 的 ThreadLocal 里、**从不在 rail 回调期间 `makeCurrent()`**（`beforeToolCall` 只有 `startSpan` + `pushToolSpan`），并在 `afterToolCall` 把它 pop 出来**无条件 `setStatus(OK)` + `end()`**，`afterInvoke` 在无 Java 异常时同样无条件 OK ⇒ 对等 rail 先跑被覆盖、后跑那个 span 已 end。详见 79 §13-P-63 |

一句话结论：**信号在属性里已经齐了（`ok=false` + 真 code），缺的"span 状态"这一腿不在我方一行代码里能补上**。
判据不放宽、SCT-04 继续 FAIL；三条路（授权改对方的 rail 绑定 / 平台按结构化字段派生 / 认下上游内核缺陷拆判据）待主人定。

## 3.2 10-16 补第 10 行的 Trace 腿（SCT-10 整行签掉）

会话 `row10-20261016-a`。工具：新增 `test/observability/jiuwen_java_row10_cross_system_probe.py`（可重跑，
`--skip-ingest --skip-carrier-turn` 只读回）。

| 半边 | 怎么来的 | 实测 |
|---|---|---|
| 载体 `mobile-bank-jiuwen-java` | **真跑**：过入口网关 18302 打「查我的余额」 | 27.85s、COMPLETE；3 条 trace，其中一条含 `chain.BalanceAgent` + `sub_agent.dispatch`（委托确实发生）；会话 `turnCount=1` |
| 对照 `mbank-demo` | 按主人 10-15 的口径**不拉起 8080**，用登记表里的 producer `mobile-ai-bank-agent` 灌：`POST /v1/traces` 一条最小 OTLP/JSON（200、parsed=1）+ 一条 `TURN_COMPLETED`（202 ACCEPTED） | 1 条 trace（根名 `L0-DomainRouter`，实测在业务名单里，否则列表按噪声过滤会空转）；会话 `turnCount=1` |

读回七项全过：同一裸 sessionId 的 trace 列表 **4 行**（3 + 1）、逐行带 systemKey、0 行 `UNKNOWN`；
两系统 traceId 集合**不相交**；两系统各一条会话行、`turnCount` 1 与 1（**不相加**）；
每系统详情里 turn 的 traceId 只指向本系统的 trace；裸 id 详情 **409 `AMBIGUOUS_SESSION_ID`**、候选两条（不是 500、没并成一行）。

如实写清边界：**对照那半边是探针数据，不是 `mbank-demo` 的业务真跑** —— 本行证的只有"同名 sessionId 在两个
已登记系统之间不折叠、归属不互相污染"，不证那个系统的业务链路。日志一腿已拆到 SCT-15（`NOT_RUN`），
不得拿这两腿抵掉。登记形状实测：`obs_system.resource_service_names` 里 `mbank-demo` 含
`mobile-ai-bank-agent` 与 `mobile-bank-demo`，`obs_system_producer` 把 `mobile-ai-bank-agent` 登到 `mbank-demo`。

顺带记一个**读数工具的坑**（不是平台缺陷）：`R.unwrap` 遇到带 `data` 的信封会直接返回 `data`，
而 409 的 `code` 在**顶层**（`data` 是候选列表）⇒ 用 `unwrap(...).get('code')` 读会得空串，
把"确实是 409"误判成不符。新脚本按顶层读，第一条跑出来就是这个错，改了才对上。

## 3.3 10-16 跑第 11、12 行：撞出三条载体级缺陷

两行原来都记"本轮没跑"。跑完各判 **FAIL**，而且不是判据写宽窄的问题，是载体确有缺口（详设 79 §13-P-66 / P-67 / P-68）：

| 编号 | 一句话 | 实测锚点 |
|---|---|---|
| **P-66** | `openjiuwen.service.otel.sample-rate` 只管得住入口那条链路。同一轮里入口与叶子的命令行**都是 0**：入口 0 条 trace（对照轮采样 1 时有 4 条，span 3/2/9/2），叶子照常 3 条 trace × 5 span ⇒ 采样置 0 造不出"Trace 侧为空"，SCT-11 判据①不成立、EVT-14 无法评估。ext 侧的接线是好的（`OtelTrajectoryProperties` 的 `openjiuwen.service.otel` + `Double sampleRate` → `OtelAutoConfiguration:81` → `OtelSdkFactory:77` 建 `parentBased(traceIdRatioBased(rate))`），没定死的是内核另建那个 provider 的开关名 —— 要定它得动并行会话那三个文件或在叶子上做一次性实验，按 P-60 停手条件不做 | `tmp/test/jiuwen-matrix/1016-sampling.json`、`1016-sampling-rate1.json` |
| **P-67** | 三个服务共用一个 producer，而 `sequence_no` 是**每进程每会话本地计数**（`SessionEventOutbox` 的 `session_event_sequence` 表 + `UNIQUE(session_id, sequence_no)`），平台唯一键是 (producer, session_id, sequence_no) ⇒ 入口与叶子在同一批序号上必然相撞，后到的判 `HTTP_409`、退避重试到上限转 `DEAD`，**终态事件永久丢**。崩溃续投那轮 4 行里 2 行 DEAD；对照轮里叶子侧 3 行全 DEAD —— 正常轮次也在丢，只是会话行按 turn 身份归并看不出缺行 | `tmp/test/jiuwen-matrix/1016-sct12-phase1.json`、`1016-sct12-phase2.json`、outbox `tmp/test/jiuwen-outbox-sct12/intent-bank-router.db` |
| **P-68** | 入口**每个用户输入落 2 条 `TURN_COMPLETED`**（同 `turn_id`、两条不同 `trace_id`）：采样那轮 3 个输入 → 平台 6 条事实。轮次没虚高，但事件层翻倍 ⇒ "终态事件数 = 用户输入数"这类统计会变假数（与 `EVT-11` 直接冲突），也正是 P-52"turn 指向哪条 trace 不确定"的来源。机制核到调用点：`JiuwenCoreAgentExtHandler.recordTerminal` 会 consult `claimTerminal`，装饰器 `OtelJiuwenCoreAgentHandler.recordTerminal` 全文件 0 处 ⇒ 同侧能挡、跨侧挡不住。落点在对方未提交的装饰器，本轮不动只记录 | 平台 `session_fact_events`（只读 SQL，按 `session_id` 收窄）|

**没被违反的部分也写清楚**（免得下一轮误以为 I-4 踩了）：采样 0 那轮会话仍 `turnCount=3`、每轮恰一条终态、
`totalDurationMs=24020` 是真值、`tokenSource=WAITING_SOURCE`（缺数就是缺数）、假 0 字段清单为空。

配套工具与参数（默认值都不改既有行为）：runner 加 `-SampleRate`、`-OutboxDir`；矩阵脚本加 `sampling` 场景
（`--turns` 控制输入次数，并把延迟类字段的"假 0"列出来）；新增
`test/observability/jiuwen_java_carrier_outbox_resume.py`（只读 outbox 的 SQLite 库，与平台会话事实对账）。

## 3.4 10-16 打满 EVT-11（P0）：轮数对得上、事件行数翻倍

矩阵第 11、12 行跑完之后，顺手把一直空着的 **P0 事件层对账 EVT-11** 也打满了 30 轮（会话 `evt11-20261016`），
结论是 **FAIL**，而且失败点很干净：

| 通道 | 实测数字 | 该是多少 |
|---|---|---|
| 网关侧终结事件 | 30 条，每轮恰一条 | 30 |
| 平台会话回放 | `turnCount=30`、`turns` 行数 30、outcome 全 completed | 30 |
| 会话事实行数（只读 SQL，按复合身份） | **60 行 / 30 个不同 `turn_id`** | 30 |
| span 通道 | 63 条 trace、`chain` 根 span 60 条、`cascade.turn_index` 不同取值 **0** | 轮数应能由 span 侧独立算出 |

读法：**轮次这一侧没虚高**（按 turn 身份归并是对的，入口身份那一改在 30 轮规模下也稳），
错的是**事件层每输入落 2 条事实**（79 §13-P-68）⇒ 判据"回放轮数 = 会话事实行数"直接不成立。
顺带钉住一条新缺陷：**`cascade.turn_index` 根本没到平台**（同批 span 的 `session.id`、`obs.identity.session_sources` 都在），
所以"由 span 派生的轮数"这一路目前无源可算 —— 工具把两个数都输出，前者为 0 按缺陷记，
**不拿 chain 根条数冒充它**（79 §13-P-69）。

配套工具入库：`test/observability/jiuwen_java_carrier_evt11_turn_reconciliation.py`
（三通道对账；`--skip-turns` 只重读；事实行数走 `org.h2.tools.Shell` 只读 SQL，平台没有事件级读路径）。
证据 `tmp/test/jiuwen-matrix/1016-evt11.json`。

## 3.5 10-16 复核第 13 行：是前提缺失，不是"还没跑"

只读 SQL 按系统数带 `graph.run.id` 的 span：

| 系统 | 带图运行身份的 span 数 |
|---|---|
| `mbank-demo` | 4238 |
| `native-jiuwen` | 117 |
| `scope-a` / `scope-b` | 各 10 |
| **`mobile-bank-jiuwen-java`（本载体）** | **0** |

抽 8 条本载体 trace 的详情复核一致：`graphDefinition` 为空、每条 span 的 `graphId`/`graphRunId`/`nodeId` 全 null。
两点要说清（免得下一轮误记成缺陷）：

* 平台在这种链路上**不设** `graphDefinitionUnavailableReason` 是代码路径决定的
  （`TraceQueryService:742`：拿不到 binding/execution 仓库或系统键时直接 return）⇒ "reason 为 null"**不是缺陷**，
  别写成"平台没说明原因"。
* 缺口在载体侧：上游 bank demo 的入口是 DeepAgent/意图路由链路，本来就不导出图定义。
  所以 GRF-01/03/05/10 在本载体上**无法开工**（判据要真定义、要不少于 2 个顶层 GRAPH_RUN）；
  唯一还能证的是 **GRF-02 的反向那半**（无定义时不得由 span 瀑布顺序反推业务路径、不得画回退链）—— 10-16 已用 Playwright 做完，见 §3.6。

顺带把 P-69 钉牢：`cascade.turn_index` 在**整个库里 0 命中**（所有系统都没有）⇒
"由 span 派生的轮数"这一路当前在平台上根本没有数据源，不是本载体特例。要么补数据源，要么改判据换源并明示，两条都不由本层自定。

## 3.6 10-16 用真实浏览器把 GRF-02 那半条钉住（结果：页面没问题，用例前置有问题）

工具 `test/observability/grf02_no_definition_probe.mjs`（Playwright + 本机 chromium；口令只在进程里，
不进命令行、不进产物）。它打开深链后**必须点 `tvd-tabgraph`** 才渲染运行视图 —— 踩到两个自己的坑：
SPA 挂在根路径（`/obs/...` 会自己跳成 `/dashboard`）、列表页有轮询所以 `networkidle` 永不满足；
另外登录卡片是异步渲染的，用"拍一次 isVisible 快照"会当成已登录跳过填表（第一次就是这么 401 的）。

| 探的 trace | 系统 | 运行视图渲染成 | 观测回放按钮 | 虚线推断提示 |
|---|---|---|---|---|
| `d68f61c0…` | 本载体 | 已采集调用 + 明标"业务动态图 WAITING_SOURCE：未提供图定义"，只连原始父子边 | 0 | 0 |
| `827cbba1…` | 本载体 | 同上 | 0 | 0 |
| `ffd57cc5…` | `mbank-demo`（正对照） | 真业务图：GRAPH_RUN 1 + GRAPH_NODE 3、START/END、层路由与图节点 | 1 | 0 |

**结论分两层**：页面行为对 —— 无定义时确实走"已采集调用"降级，没有由瀑布顺序编业务路径、没画回退链；
但 **GRF-02 仍 NOT_RUN**，因为它自己的前置要"跨两系统各不少于 3 个 GRAPH_NODE 且 0 份定义"，
而实测本载体 spanKind 只有 `OTHER`/`TOOL`/`GEN_AI`（GRAPH_NODE 0），`mbank-demo` 有 GRAPH_NODE 却带着定义
⇒ "有节点又零定义"这个组合现网凑不出来，缺的是一份夹具（或改前置），两条都要主人定（79 §13-P-71）。
截图与 JSON 在 `docs/tests/observability/evidence/jiuwen-grf02-20261016/`。

### 3.7 10-16 把阶段③ 的“先写等价测试”做到能测的地方（未动平台一行代码）

主人定的顺序是“阶段③ 开工先写『同一 payload 双投递、落库等价』的测试，再动解码”。真开工前先撞到两件事，都如实记下：

1. **落点被占**：本树 `OtlpV1Receiver.java` 已被并行会话未提交改动改成吃 `JsonNode` 并汇入未跟踪的新类 `NormalizedOtlpIngest`，`OtlpParserService.java` 另有 120 行未提交治理改动 ⇒ 现在在这里加 `application/x-protobuf` 就属于“和对方改动缠在同一个拆不开的块里”，按主人先前那条规矩**先不动**（79 §13-P-76，Q8 待批）。另一条会话还在**它自己的检出**里提交了“摄入层收口为单一入口与强类型解码”（`299dccb`，实测不在本树：`git cat-file -t 299dccb` 报 Not a valid object）。
2. **等价测试需要两份真实序列化，而载体此刻发不出 protobuf**：模型额度账号级耗尽（79 §13-P-72），且 m2 里那枚 ext 制品是对方 00:09 的未提交构建（367447B，我方闭包那枚是 364333B —— 79 §13-P-73）。所以我按“编解码来自不同实现”这条纪律换了一条**能实测**的路：用 otelcol-contrib 0.156 当 protobuf 编码器，本地原始 tap 收未经翻译的字节，`test/observability/otlp_proto_schema.py` 从 m2 里 `opentelemetry-proto-1.5.0-alpha.jar` **自带的官方 `.proto`** 取字段号，三方比对。

实测结果（退出码 0；两次独立跑的 protobuf 字节 sha256 逐字节相同）：

| 信号 | protobuf 字节 | A 我写的 json vs B Collector 出的 json | A vs C（protobuf 解码） | 归一材料 |
|---|---|---|---|---|
| traces | 852B `531daa5d…` | 0 项差异 | 0 项差异 | 字段名归一 36 格 |
| logs | 239B `826e91ac…` | 0 项差异 | 0 项差异 | 字段名归一 14 格，含 `severity_number` 名↔号 |
| metrics | 449B `e3a8d5e5…` | 0 项差异 | 0 项差异 | 字段名归一 22 格，含 packed 的 `bucket_counts` |

四类必须显式做的归一（实测计数）：枚举名↔编号 14、64 位整数字符串↔数字 23、proto3 默认值一侧省略 31、bytes 的 hex 与 base64 两套写法并存（链路 id 用 hex，`AnyValue.bytes_value` 用 base64）。

三条硬结论直接改写判据材料：

* **“直接套 `JsonFormat`”当场证伪**：`test/observability/JsonFormatBytesProbe.java` 对真夹具跑出 `traceId` 等于 `1o9hwKGyw9Tl9gcYKTpLXA==`（base64），而规范与我方入站校验要 32 位小写 hex ⇒ 照抄就是“能解析、归属全错、表面绿灯”（79 §13-P-39 的坑一由此从推断变实测）。
* **`Status` 的字段号是 `message=2`、`code=3`**，不是凭印象的 `1/2` ⇒ 字段号必须取 `.proto`，否则“两边错得一样”也会被算成等价（方案 §5 差分断言要防的就是这个）。
* **反控制咬住过一次假绿**：我第一版解码器用切片读长度前缀，511B 的截断样本**不抛错**、被静默解成一段可解析的前缀；**更正一句我写歪的话**：先前记的"与原文完全相等"是没做比较就写下的，真实算过的事实只有"不抛错"这一条；做变异检查（把边界检查摘掉再跑一次）时才第一次真比较，结果是**前缀与原文不等价**——危险点在于接收端**不会拒绝它**（79 §13-P-83）。加边界检查后抛 `报文截断：声明长度 849，剩余只有 508 字节`。三份坏报文夹具（`bad-truncated.bin`、`bad-corrupted.bin`、`bad-unknown-field.bin`）连同这条一起入库，PRO-06、PRO-07 从此有可直接投递的输入。

还有一条实测对设计有直接影响：把 8.7 MiB 的合法 OTLP/JSON 投给现链路那台 Collector，它的入口**照收并回 200** —— 体积守卫这件事前面没人做，8 MiB 那道闸必须由我方接收端自己加（79 §7 第 3 条已补）。两份超限夹具因此就位：只破 2000 span 条数的 `over-span-limit.otlp.pb`（2100 span、170,161B）入库，只破体积的 8.733 MiB 样本用 `--size-fixtures` 复现（9 MB 二进制不进仓库，sha 与字节数记在 `MANIFEST.json`）。

顺带把 PRO-01 的“改造前基线”也实测了：HEAD 的六个入口 `consumes` 全是 json、源码里 `x-protobuf` 零命中，真 protobuf 夹具投在跑的平台得 **415**（同一份字节换 json 头得 400）。**PRO 组一条都不签**：接收器还没实现，全部保持 `NOT_RUN`，只是前置与判据材料从此有了出处（79 §13-P-74、P-75）。

### 3.8 10-16 顺手量出一件比预想更硬的事：平台 json 入口**不认 OTLP 规范的 snake_case 写法**

`test/observability/otlp_json_naming_probe.py` 把同一份逻辑 payload 按三种写法各投一次（行数用 H2 只读 SQL 核）：

| 写法 | HTTP | 响应 | 入库行数 |
|---|---|---|---|
| snake_case + 枚举名（规范里的 proto 原名） | **200** | `parsed:0 / failed:0 / quarantined:0` | **0** |
| camelCase + 枚举名（只换键名） | **400** | Bad Request | 0 |
| camelCase + 枚举编号（Collector 出口与上游编码器的实际方言） | 200 | `parsed:2` | **2** |

第一行才是重点：**规范允许的写法在这里不是"报错"，是"成功但全空"** —— I-4 最坏的那种。
根因读码即得（HEAD 的 `OtlpTracePayload` 全是 `@JsonProperty("resourceSpans")` 这类 camel 名、
`@JsonIgnoreProperties(ignoreUnknown=true)`、也没有全局命名策略），实测只是把推论钉成数字。

两条直接影响：① 阶段③ 的"共用同一份归一模型"要以**这套方言**为目标结构，不能按规范字面；
② 上游 `otlp_codec.py` 恰好发这套方言（`use_integers_for_enums=True` + 手工把 base64 id 改成 hex），
这等于第二个独立实现印证了我今天量到的两个坑（枚举要编号、bytes 的 base64↔hex）。

归属限定同 P-73：在跑的 9090 响应里有 `quarantined` 这一格，而 HEAD 的接收器只回 `parsed/failed/partial`
⇒ 那个实例是并行会话的构建，**表里的数字描述的是它**；但另一半结论来自 `git show HEAD` 的 DTO，两边同向。

另外两件事也在这一步处理掉了：探针落库的 2 行合成数据登记在案（`service_name=probe-unregistered-json-naming`、
span 名前缀 `probe.naming.`、`system_key=UNKNOWN`，业务读路径看不见、按 trace_id 查会多出它）；
夹具原本借用载体真跑 trace id 作合成值这件事也换掉了（`5eed0000…`），因为同名 id 混进库里会让"按 trace_id 读数"分不清真假。

### 3.9 10-16 把"额度耗尽"这个死锁撬开了一半，同时纠正了我自己的一个归因

只读探测（不花钱、没碰控制台）：该端点列到 176 个模型名，其中 `qwen3.7-flash`、`qwen3.8-flash`、`qwen3.8-max`
**有额度且支持 tool-call**；`qwen3.8-27b` 等一批仍 403 ⇒ P-72 的"换名无效"收窄成"常见那批无效"。

载体端到端验到第 3 行的形状（候选模型，**非签收证据**）：

| 步骤 | 结果 |
|---|---|
| 只起叶子绕开路由 | 200 / 70,579B / 正文「您的当前账户余额为 12800.5 CNY。」 |
| 入口 + 叶子，第一次试 | 200 / 27,676B，但正文「未匹配到…」；`catalogVersion=1 candidates=3`、`matched=false` |
| 加"等目录出现过一次替换"的闸门 | **仍是 3 候选** ⇒ 我先前"叶子先起就行"的归因被自己的实测否证 |
| 闸门改成等 `matchableIntents` 达门槛 4 | 200 / **295,135B**、真余额、`catalogSeen=catalogVersion=2 candidates=4` |
| 平台侧对账这一轮 | **4/4 PASS**（trace 3 行、session 1 行、systemKey 正确、业务 span 含 `chain.IntentBankRouter`/`chain.BalanceAgent`/`llm.qwen3.7-flash`） |

真正的机制与修法写进详设（P-64 的 10-16 更正 + P-85）：入口意图目录是异步收敛的，
`version=1 matchableIntents=3` 先出现、带 a2a 的 `version=2 matchableIntents=4` 晚 16 秒才补上，
所以**每一轮的第一次请求**都可能打在缺候选的目录上；runner 已加 `-WaitCatalogSec` / `-ExpectMatchable`，
并把 `catalogSeen` 与 `modelName` 写进运行摘要，让证据自标状态与模型。

**我没有换基线**：换名会连带改 token 口径（候选这档 `usage` 无 `reasoning_tokens`）、
写死 `llm.qwen3.8-27b` 的判据、以及既有全部真机证据的模型标签 ⇒ 归主人定（§14-Q9 收窄成"换不换基线"）。
另记一条习惯教训：**写完回别默认它落盘了** —— 这次回写脚本我写完没跑，靠 `grep -c P-85` 得 0 才发现。

## 4. 复跑

```powershell
# 1) 三服务 + 快照 mock（runner 自己取 git blob，不用工作区那份被改过的）
pwsh -NoProfile -File scripts/observability/run-jiuwen-java-carrier-bank.ps1 -Scenario transfer -UserText '查我的余额' -Keep -FlushWaitSec 5
# 2) 三个网关：18300→18201、18301→18202、18302→18200
python demo/mobile-bank-jiuwen-java/adapter/chat-gateway/gateway.py --upstream http://127.0.0.1:18201/query --port 18300
# 3) 场景（第 4 行要先停 18201；并发单独跑）
python test/observability/jiuwen_java_carrier_matrix_scenarios.py --scenario clarify --prefix mx-<日期> --json-out tmp/debug/mx-clarify.json
python test/observability/jiuwen_java_carrier_matrix_scenarios.py --scenario concurrency --sessions 20 --turns 3 --prefix mx-<日期>
# 4) 平台侧四判据
python test/observability/jiuwen_java_carrier_reconciliation.py --base http://127.0.0.1:9090 --session <sessionId> --expect-system mobile-bank-jiuwen-java
# 3b) 第 11 行采样=0：入口与叶子都要带 -SampleRate 0（跑完改回默认 1，否则浏览器那侧看不到 span）
python -X utf8 test/observability/jiuwen_java_carrier_matrix_scenarios.py --scenario sampling --prefix row11-<日期> --turns 3 --settle-sec 40
# 3c) 第 12 行崩溃重启续投：死端口 + 固定库打一轮 → Stop-Process → 同一份库 + 真端口起回 → 对账
pwsh -NoProfile -File scripts/observability/run-jiuwen-java-carrier-bank.ps1 -Only intent-bank-router -Keep -BackendPort 18999 -OutboxDir <固定目录>
python -X utf8 test/observability/jiuwen_java_carrier_outbox_resume.py --session <sid> --expect-turns 2 --db <固定目录>/intent-bank-router.db
# 5) 第 10 行跨系统同名会话（载体半边真跑一轮，对照半边按已登记 producer 灌探针；token 只从 gitignore 文件读）
python -X utf8 test/observability/jiuwen_java_row10_cross_system_probe.py --session row10-<日期> --json-out tmp/test/jiuwen-matrix/row10.json
python -X utf8 test/observability/jiuwen_java_row10_cross_system_probe.py --session row10-<日期> --skip-ingest --skip-carrier-turn   # 只读回
```

三条读数规矩（都踩过）：查 trace 必须同时带 `sessionId` 与 `from`；应答后等 ≥35s 再收尾（批导出窗口）；
**第 4 行的停叶子顺序是判据前置** —— 叶子先起、入口起来注册到 card、再运行期停叶子，
且该轮 trace 里必须出现 `tool.a2a_delegate`，否则那轮根本没委托、不作数（79 §13-P-64）。
场景脚本已把 `--settle-sec`（默认 12s）接进平台侧查询 —— 太早查会得到"trace 0 行"的假空，那是自伤不是缺数。

## 5. 下一步（顺序照主人定的来）

1. P-51 / P-52：轮次身份要按**用户输入**算（不能按上游 pending task），并固定"哪条 trace 代表这一轮"的规则。
2. P-53 / P-54：把委托异常与取消/拒办落成 span 状态与非 completed 终态；业务拒办码要么有真来源，要么改判据并明示缺 code。
3. P-55：补载体的日志腿，或把"日志"那一腿从这四行的判据里拆成明示的独立行。
4. 第 4 行还欠 harness 的另一条形态（认证失败不回退匿名，`Feat043OutboundAuthAcceptanceTest:108`）。
5. 阶段③ 的等价性契约测试（同一 payload 双投递落库等价）在本记录之后再开，先写测试再动解码。

### 5.1 10-16 把这条队列重排了一遍（新增两条硬阻塞）

* **阻塞 A（钱）**：模型额度**账号级**耗尽，`qwen3.8-27b`、`qwen3.6-27b`、`qwen-plus` 全 403、`qwen3-14b` 404 ⇒ 上面第 1、2、4 条凡是要真模应答的，现在复跑不了（79 §13-P-72）。要主人充值或关掉控制台的 "use free tier only"，我不代做。
* **阻塞 B（制品归属）**：m2 里 `agent-service-adapters-agentcore-ext-0.1.2.jar` 现为 367447 字节 @ 10-16 00:09（对方未提交构建），我方提交闭包那枚是 364333 字节 @ 10-15 21:06 ⇒ 今天 02:0x/02:1x/02:2x 三轮载体真机的**载体侧数字**在四元组复核前不作我方制品证据（79 §13-P-73、Q10）。
* **第 5 条已做到能做的部分**：等价测试需要"同一逻辑 payload 的两份真实序列化"，接收器落点又被并行会话占着 ⇒ 我改用 otelcol-contrib 当 protobuf 编码器 + 本地原始 tap + 官方 `.proto` 取字段号，把 A≡B≡C 与四类必须归一实测出来并入库（本记录 §3.7、79 §7 第 6 至 9 条）。`PRO-02/03/04/06/07/11` 的前置与判据材料从此有出处，**接收器仍未实现，PRO 组一条都不签**。
* 第 3 条（P-55 日志腿）已按主人认可拆成独立行 SCT-15，仍 `NOT_RUN`，等对方那套 logs 子系统提交。
* 环境实况（别让下一个人找半天）：共用观测栈 8765 与 9090、Collector 19318 都在跑且未被动过；三枚网关 18300/18301/18302 在跑；载体入口 18200 与转账叶子 18202 仍在跑（10-16 02:03 那批），**余额叶子 18201 我为 protobuf 采集停掉了、没重启**——重启它只能得到 403 的失败轮次，等额度恢复后按手册 §2 用 runner 重新起即可。
