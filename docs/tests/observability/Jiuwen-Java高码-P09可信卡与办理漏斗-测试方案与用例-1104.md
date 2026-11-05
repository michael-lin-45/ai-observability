# Jiuwen-Java高码 P09 可信卡与办理漏斗 测试方案与用例（1104）

设计口径：`docs/plans/Jiuwen-Java高码-外包70-P09业务结果关联差分-1104.md` §设计增补 A1–A7。测试方案与用例先于代码定稿，编号 `P09-A01`–`P09-A13` 固定不复用；证据门编号 `P09-E01`–`P09-E05`。

## 1. 范围与层级

- 覆盖：bank 登记 → 平台绑定入口 → 投影/连接（`TrustedOperationReading`）→ 漏斗查询（`BusinessEventFunnelQuery`）→ gateway 透传 → 页面 DOM 展示与点击。
- 不覆盖：Core、`demo/mobile-bank-jiuwen-java/upstream/`、主线 claim/BODY/资金/SDK 恢复/唯一 Root 结算。触及这些即停止，只提交契约与负控需求。
- 分层汇报：源码 / 组件 / 制品 / 实际运行态 / 原生 / 正式案分开；组件绿、HTTP 200、DOM 出现、端口 OPEN 均不得顶替上一层。
- 证据落点：当次输出 `tmp/test/jiuwen-task6/<runId>/`（create-only，已存在即拒绝）；报告引用的精选原件入库 `docs/tests/observability/evidence/<runId>/`。

## 2. 测试环境与前置

1. 制品必须来自本轮 release 冻结：`tmp/test/releases/<releaseId>/` 真实复制（非链接），manifest 含外层与关键内嵌依赖 SHA256，另存证据目录；从冻结目录启动，进程命令行与 PID+birth 绑定。
2. 数据目录独立可写（如 `tmp/test/<runId>/db`），不写冻结目录、不写默认 M2、不写主线私仓、不写共享 `node_modules`。
3. 平台侧 ACK 只认真实入库后的库行原件；`PENDING`、`INVALID_INGEST_ACK` 不算接纳。
4. 负控用例先跑红（证明能判红），再跑生产路径转绿；不得用夹具自行 HOLD、mock 业务决定或伪造幂等回执。

## 3. 用例（P09-A）

| 编号 | 场景 | 步骤要点 | 期望（判绿条件） | 反例（判红条件） |
| --- | --- | --- | --- | --- |
| P09-A01 | 真实转账确认到成功 | 真实工具登记 → 页面发起 → 用户确认 → 工具体真实执行 | 投影 `outcome=COMPLETED`、`result_code=COMPLETED`、`code_source=TOOL_STATUS`、`receipt_kind=DEMO_SIMULATION_RESULT`，回执含金额/币种/transferId；卡片 `operation_id` 与之 `LINKED` | 任一字段缺失、回执为 `DEMO_QUERY_RESULT`、或只有确认无执行 |
| P09-A02 | 同 operation 三键一致 | 取卡片 payload、投影行、业务事件 | `session`、`operation_id`、`attempt` 三处完全一致 | 卡片缺 id（UNLINKED）、两边不等（REJECTED）、靠工具名与时间就近匹配 |
| P09-A03 | 真实取消 | 确认等待中用户取消 | `outcome=CANCELLED`、`result_code=CANCELLED`、`code_source=CONFIRMATION_STATUS`、`confirmation_decision=CANCELLED` 且 `confirmation_wait_ms` 有值；该 operation 无资金移动记录 | 用 EOF/断连/根运行取消冒充；取消后仍有资金行 |
| P09-A04 | 负控：缺点击 | 只展示不点击 | BUS-009、BUS-018、BUS-012 全为 0 | 任一非 0，或出现“用确认/展示补点击” |
| P09-A05 | 负控：确认但非成功 | 确认后投影 outcome 非带模拟回执的 COMPLETED | success 计数 0，漏斗停在 confirm | success 非 0，或把确认当成功 |
| P09-A06 | 负控：重放/异内容 | 同 ID 同内容重放；同 ID 改字段 | 同内容回放不新增行；异内容 409 | 重复计数、并发暴露唯一约束错误、异内容被接受 |
| P09-A07 | 负控：篡改/未知 key/撤权/过期 | 分别构造四类 token | 篡改与未知 key → 401；撤权与跨系统 producer → 403；过期 → 过期语义 | 任一被接受；拒收后 business/inbox/漏斗/UNKNOWN 新增行 |
| P09-A08 | 负控：EOF 不等于取消 | 客户端中途 EOF、HTTP 断连、会话中断 | cancel 计数 0，operation 保持未决 | cancel 非 0 或出现 CANCELLED 投影 |
| P09-A09 | 负控：旧页面缺 token | 用不含 `interaction` 的旧页面渲染卡片并点击 | `shown`=0、`clicked`=0，无绑定事件 | 任一非 0，或服务端回填/补签 |
| P09-A10 | 负控：桩注入 interaction | 不开真实流，直接桩注入 interaction 渲染 | 判红：不得出现任何绑定卡片事件，DOM 卡不得标为真实 | 桩卡被计为 shown/clicked 或写成真实路径证据 |
| P09-A11 | 真实流卡片到页面 | 真实 `tool_output` 经 `BankBoundCardBoundary` 贴卡 | DOM 中卡片的 `card_id`/`flow_id`/`operation_id` 可核，来源可追到该 turn 的 tool_output | 卡片由桩或前端硬编码生成；工作流模块绕过 Factory |
| P09-A12 | 长流首展落在签发窗口之外 | 签发后暂停超过 300 秒（另容 30 秒偏移）再让卡片首展 | `shown`=0、`clicked`=0，诊断码为 `BOUND_INTERACTION_EXPIRED`（HTTP 403 / 40301，不含 token 内容） | 静默重签、延长 TTL、回填时间戳换取非零计数 |
| P09-A13 | BUS-017 排除口径 | 造账户卡与交易结果卡曝光/点击，另造缺 `exposure_id` 的搜索结果卡 | 账户卡与交易结果卡入库但不进 BUS-017 分子分母；缺 `exposure_id` 不回退 `turn_id`/裸 `card_id` | 余额卡或交易卡进入点击率；用回退键凑分母；50% 可见比例由 clicked 反推 |

## 4. 证据门（P09-E，报告级不可选）

| 编号 | 要求 | 通过原件 |
| --- | --- | --- |
| P09-E01 | 平台真实接纳 | ACK 后平台库行（业务事件表与 inbox 对应行），连接 `operation_id`；不得再写“有 1 行”。**边界收紧（1105）**：该原件只证明**余额查询结果接纳子链**，不得据此表述为办理四步通过或整包冻结通过 |
| P09-E02 | 堆内可见类落盘 | `jcmd GC.class_histogram` 输出文件进 `docs/tests/observability/evidence/<releaseId>/`，不接受仅 stdout |
| P09-E03 | 制品冻结 | `tmp/test/releases/<releaseId>/` 真实副本 + manifest（外层与内嵌 `business-result` SHA256）+ 证据目录副本；余额 leaf、转账、理财三份 jar 均覆盖 |
| P09-E04 | 工作流模块 fresh | 模块级 fresh 构建日志与真实 exit 码；不得以“被 `BankJointRecoveryProcess` 挡住”跳过（该类已不存在） |
| P09-E05 | 报告边界 | 两份 1103 P09 报告标题/范围标注各自 run 与覆盖边界；保留原 NOT_RUN 与 FAIL 原文 |

## 5. 执行顺序与准出

`设计（已完成本批）→ 用例（本文件）→ 实现 → 负控先红 → 直接回归 → 最终同源 fresh → 规定 native → 报告`。

- 负控组（A04–A10）必须先在未修状态跑红，保留失败日志；随后同一判据转绿。
- 直接回归：`TrustedOperationReadingTest`、绑定入口相关测试、`BusinessEventFunnelQuery` 相关测试、gateway 卡片去重相关测试；按改动影响只验必要模块（AGENTS §5.1/§6.2）。
- 最终同源 fresh：默认构建目录（不带 `-Dobservability.build.dir`），记录真实 exit 码；固定目录产物不得作签收证据。
- 报告三栏：生产问题修复 / 测试与证据补强 / 正式案净变化；FAIL、BLOCKED、NOT_RUN、SKIP 原样保留，撤回的签收要扣回。

## 6. 停止点

出现下列任一即停手并提交最小契约与负控需求，不跨树改、不降判据：

1. 需改 Core 或 `demo/mobile-bank-jiuwen-java/upstream/`；
2. 需改主线执行侧接口或唯一 Root 结算；
3. 需在 `mobile-ai-bank-demo-integration-1101` 落任何文件；
4. 需写默认 M2/主线私仓/共享 `node_modules`，或需覆盖他人制品与运行数据。

## 7. 执行状态（1104 实施后，2026-11-04）

release `jiuwen-p09a-1104-20261104-192808`；平台 ACK run `p09-ack-1104-20261104-195828`。报告见 `docs/tests/observability/Jiuwen-Java高码-P09可信卡与办理漏斗-实施与证据报告-1104.md`。

| 编号 | 状态 | 说明 |
| --- | --- | --- |
| P09-E01 | PASS | 新 run outbox `SENT` attempt=1；平台 inbox `PROCESSED`、fact `TURN_COMPLETED/COMPLETED/1.1`；`business_result.operation_id=op-qizai45mc-1` |
| P09-E02 | PASS | `jcmd GC.class_histogram` 523,604 字节落证据目录，含 `RegisteredOperationStamp` 等 |
| P09-E03 | PASS（部分 release） | 四份 jar 真实复制 + manifest（外层与内嵌 business-result SHA256）；后端与 UI 未纳入 |
| P09-E04 | PASS（1104 二次） | 首跑 exit=1（60 tests / 2 errors）；定位为 `workflow-bank` 钉 `agent-core-java 0.1.16`，而 `agentcore-ext 0.1.2` 按 `0.1.17-obs-bank-consumer-1` 编译（`OtelRail(boolean)`）。改本树适配层版本后 `clean test` exit=0，60 tests / 0 failures / 0 errors |
| P09-E05 | PASS | 两份 1103 报告已标 run 与覆盖边界，原文保留 |
| P09-A01–A03 | BLOCKED | 叶子 runtime 与 gateway 均无确认/取消入口（全树 `Mapping` 匹配 `*confirm` 或 `*cancel` 为 0 命中）；缺入口时不造夹具冒充，维持 BLOCKED |
| P09-A04–A10 | BLOCKED | 缺确认/取消入口期间一律 BLOCKED（见 `docs/plans/Jiuwen-Java高码-P09确认与取消入口最小契约-1104.md`）；不得以 E01 余额查询绿替代。A07 的 401/403/过期组件断言已在 A12 负控中执行，但缺运行态入口，仍不算该用例通过 |
| P09-A11 | NOT_RUN | 需 gateway+UI，本轮未碰 UI 根 |
| P09-A12 | 组件 PASS / 运行态 FAIL-OPEN | 负控 4 条（篡改 401、过期 403、非法形状 400、跨系统/撤权 401 或 403 且零落行）、正控 3 条（合法入、重放不新增行、生产证书入）各 exit 0；未做浏览器侧「首展晚于 `issuedAt`+300 秒」复现，不写「已修」；原件 `evidence/jiuwen-p09a-1104-20261104-192808/a12-a13-1104/` |
| P09-A13 | 组件 PASS / 运行态 FAIL-OPEN | 负控 2 条（绑定卡无 search/exposure → `NO_DATA`；仅 turn → `NO_DATA`）、正控 3 条（同 turn 两曝光独立、点击率 0.5、500/75 → 0.15）各 exit 0；「50% 可见比例」仅夹具造数，**缺真实来源，照实标缺** |
| release 有效性 | workflow 失效 | `jiuwen-p09a-1104-20261104-192808` 因 `workflow-bank/pom.xml` 的 `agent-core-java` 版本变更而**对 workflow 模块失效**，原 manifest 未改写；workflow 侧签收需新 release ID |

## 8. 合同 v3.1（O1 + 1105 复核修正）对 A 用例的断言增补（2026-11-05，状态一律不变）

合同落点：`docs/plans/Jiuwen-Java高码-P09确认与取消入口最小契约-1104.md`（v3.1）；差分落点 `docs/plans/Jiuwen-Java高码-外包70-P09业务结果关联差分-1104.md` §A8；执行侧工单 `docs/plans/Jiuwen-Java高码-P09执行侧工单-C11C12C13-1105.md`。**本节只增补判据，不改编号、不改 §7 的 BLOCKED/NOT_RUN。**

| 编号 | v3.1 增补判据 | 状态 |
| --- | --- | --- |
| P09-A01 | 必须先经调用者鉴权 + 会话归属校验；`operation_id`/`attempt` 取自 leaf **待确认操作视图**，不得等终态结算行或服务端重算 | BLOCKED |
| P09-A02 | 一致项扩为**五项**：`session`、`leaf_task_id`、`operation_id`、`attempt`、`projection_version`；任一缺失/过期/不一致即判红 | BLOCKED |
| P09-A03 | 取消仍须由原确认轨产生；无调用者凭据或归属不符时取消请求被拒；资金零移动不等于会话收口 | BLOCKED |
| P09-A04–A05 | 判据不变；A05 的「成功」仍须 `DEMO_SIMULATION_RESULT`，不得以投影 `state` 或 pending 文案充当 | BLOCKED |
| P09-A06 | 幂等域 `(session, operation, attempt)`：同决定重放返原结果；结算行数按首次决定计（`CONFIRM` 胜出 **1 条** / `CANCEL` 胜出 **0 条**）；**即使 `projection_version` 随后变化，同决定重放仍须 `200` + `replayed=true`，不得改判 `409`**；**无凭据/归属不符但命中幂等 → 必须 `401`/`403`，返回 `200` 原结果即判红**（鉴权先于幂等）；`CONFIRM`/`CANCEL` 竞争仅一胜，后到 409 且不得二次进工具体 | BLOCKED |
| P09-A07 | 改**两腿**：token 篡改/过期 → 观测事件被拒；**同一合法业务确认/取消仍成功**。不得再用「缺 token 即拒业务」判绿 | BLOCKED |
| P09-A08 | EOF ≠ 取消：断连后不得落 `CANCELLED`，不得因无 token 提前收口；**已取得有效确认/已受理的操作断连后允许正常完成**（`CONFIRM` 1 条 / `CANCEL` 0 条）；**仅尚无有效确认**者断连后不得落成功结算。把「断连即禁止成功」套到已受理操作判红 | BLOCKED |
| P09-A09 | 旧页面缺 `interaction` → `shown`/`clicked` 均为 0；但带合法调用者凭据的业务确认仍可成功（观测缺源不等于业务拒绝） | BLOCKED |
| P09-A10 | 判据不变；桩注入不得被计为真实绑定事件 | BLOCKED |
| P09-A11 | 不变（需 gateway + UI 进运行集合） | NOT_RUN |
| P09-A12 | 过期只约束观测事件；组件 PASS 的 4 负 3 正判据不变，运行态仍记 FAIL-OPEN | 组件 PASS / 运行态 FAIL-OPEN |
| P09-A13 | 判据不变；不得用 BUS-017 口径为投影字段授执行权 | 组件 PASS / 运行态 FAIL-OPEN |

**顺序前置**：三条并列之外，校验顺序固定为**调用者鉴权 + 会话归属 → 幂等重放判定 → 未命中才校验投影版本**；顺序颠倒（先幂等后鉴权）即使三条都实现也判红（C-13′/C-14′）。

**可解除 BLOCKED 的前置（三条并列，缺一不可验收）**：C-11 调用者鉴权 + 会话归属；C-12 待确认身份投影稳定接口 + 版本；C-13 单决定竞争、合法重放顺序与不二次进工具体。三条同级，不得只满足其中两条。仅凭本文档修订**不能**解除任何 A 项。

