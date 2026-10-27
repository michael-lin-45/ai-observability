# Jiuwen Java高码：Task-3 首批——真实 Core checkpoint 跨 JVM 恢复（SCT-06 P 层）

日期：2026-10-27，Asia/Singapore。实施依据：R32收官交接、00索引、79详设§4、测试方案§3（N9-CF01~CF10）、分包计划Task-3。SCT-04已签不重做；账本接续为94=85/2/6/1。

## 1. 判定（本批不签 SCT-06）

**SCT-06 维持未签。** 本批完成 P 层核心四门（N9-CF01、CF02、CF05、CF06 的主判定），全部真实跨 JVM 证据；CF03 后半、CF04、CF07、CF08、CF09、CF10 未跑，账本不变。P1 不计入94。

| 用例 | 结果 | 证据 |
|---|---|---|
| N9-CF01 负控（强制 in_memory） | PASS：进程退出码 3，`gate=CHECKPOINTER_FALLBACK`，impl=InMemoryCheckpointer | `evidence/fallback-gate.json` |
| N9-CF01 正向（两个独立 JVM 打开同一专有 SQLite） | PASS：JVM-1 真实确认中断落盘（`sessionDurable=true`、`pendingOnFreshReader=true`）；JVM-2 `sessionExistsOnEntry=true` 读到同一等待任务并完成续接 | `evidence/confirm-interrupt.json`、`confirm-resume.json` |
| N9-CF05 跨 JVM 恢复后确认 | PASS：`bodyEnters=1`、`sideEffectCommits=1`（真实 body 一次、DEMO 副作用一次）；`interruptionStillPending=false`；身份守恒（`toolCallId=call-confirm-1` 与中断轮一致）；出箱两行：第 1 行 `TURN_WAITING_USER`（原等待事实保留）、第 2 行 `TURN_COMPLETED` | `evidence/confirm-resume.json` + outbox 行 |
| N9-CF06 跨 JVM 恢复后取消 | PASS：`bodyEnters=0`、`sideEffectCommits=0`；`REJECTED` 观察（该决策仅来自精确 `status=CANCELLED` 结构化 map，观察非空即结构化取消命中）；中断清除；出箱 `TURN_WAITING_USER` + `TURN_COMPLETED`（业务取消不改运行终态，与 N9-CF10 口径一致） | `evidence/cancel-resume.json` |
| N9-CF02 同进程确认等待契约 | PASS（部分）：`both` 相位一轮内确认，body 一次；等待值契约=绝不伪造 0（跨轮 waitStart 不持久 ⇒ waitMs 为缺源 null，被断言显式接受；`waitMs==0` 视为失败）。**受控时钟注入的真实等待值未做** | surefire 第 4 用例 |

JUnit 正式运行：`Tests run: 4, Failures: 0, Errors: 0, Skipped: 0`（`BankConfirmationRecoveryProcessTest`，43.5s，`evidence/surefire-report.txt`）。

## 2. 实现与机制（全部真实组件，无模型桩外的替身）

- 实现：W 树 A1 新增 `BankConfirmationRecoveryProcess`（测试进程 main，`--phase interrupt|resume|both --decision confirm|cancel --db …`）与 `BankConfirmationRecoveryProcessTest`（两 JVM 编排 + 负控），提交 `9e8e530`。
- Core checkpoint：`CheckpointerConfig("persistence", {db_type:sqlite, db_path})` → `PersistenceCheckpointerProvider` → `KVStoreFactory(sqlite)`。门禁断言实际实例为 `PersistenceCheckpointer`，文件存在且非空；fallback 一律退出码 3。
- 中断与续接：原 `BankInterruptRails.ConfirmationRail`（AFFIRMATIVE/NEGATIVE/再询问三分支原词表）外包 `ObservedConfirmationRail`（受信 capture 登记 operation/attempt/等待）；资金工具为 `BankTools.transfer()` 原实现外包计数装饰器（计数点=真实 body 进入 + DEMO 副作用提交；账本只有 marker+序号，不含收款人/金额）。
- 入口：真实 `JiuwenCoreAgentExtHandler`（显式 `ObservationProfile(true)` + `BankBusinessResultCaptureFactory("DEMO")`）+ `A2AEnabledServeOrchestrator` + `InputTurnBoundaryFactory(true,true)` + 真实 `SessionEventOutbox`（SQLite 根出箱）。纯文本"确认/取消"由 Core `normalizeResumePayload` 归一为 InteractiveInput 续接（生产路径，无特判）。
- 纪律：进程**绝不调用 `release(sid)`**（release 会删除持久状态）；等待落盘用"独立 reader 读持久库"判定，不用 sleep。

## 3. 无 RED 的原因（诚实记录）

本批按"先 RED 后最小修复"执行，但真实跨 JVM 路径**一次通过**：现有 Core 的中断持久化（`postAgentExecute` 落 SQLite）+ 续接恢复（`preAgentExecute` recover + `loadInterruptionState`）对跨 JVM 本来就是通的，未发现需要生产代码修复的缺陷。负控（强制 in_memory → 退出 3）证明该门具备失败能力，不是恒真断言。

调试期曾出现两个**夹具装配错误**（非产品缺陷，均已修正并有日志）：
1. 出箱 `IllegalArgumentException: Outbox producer mismatch`——boundary 与 outbox 用了不同 producer 字符串，平台防串写校验正确拒绝；统一后闭环。
2. JUnit 拉起子 JVM 两连败：surefire `java.class.path` 形态（booter jar）与 **argfile 反斜杠转义**（Java 启动器把 `\` 当转义符）——改为 manifest 兼容解析 + 正斜杠后通过。此前每轮"确认腿/取消腿"手工验证与 JUnit 正式运行相互印证。

## 4. 剩余子门（SCT-06 签收前必须补齐）

| 子门 | 内容 | 备注 |
|---|---|---|
| N9-CF03 后半 | 完成后再次取消：不新造取消、不写成功回执 | 需在同一场景追加第三轮 |
| N9-CF04 | 起点缺失、时钟倒退、重复确认/恢复 | 缺源语义已验（waitMs），时钟倒退未做 |
| N9-CF05/06 补强 | Task/批次/快照经自有 Redis 持久恢复（当前场景无 A2A 委派，shadow 层未启用） | 设计 §4.1 的 RedisTaskStore 恢复腿 |
| N9-CF07/08/09 | 执行许可/已提交未ACK/根append未删shadow 故障矩阵 + 双 owner | 依赖 R 层恢复夹具扩展 |
| N9-CF10 | 原 UI 真实确认/取消/等待/恢复 + Replay 回读 | 需完整原生窗口（可自行启停） |

## 5. 现场与制品

- 证据目录：`tmp/test/jiuwen-task3-1027/`（evidence/ 七件 + confirm/、cancel/ 场景原始文件；ignored，跨机需另行转移）。
- 源码：W `9e8e530`（新增两文件）；Runtime/Core/Solution 未动（本批零生产代码变更）。
- 本批未启动六角色窗口（P 层测试自足）；18200 等端口保持 CLOSED，后续 N 层/UI 验收再按 R32 起法恢复。


## 6. 第二轮增量（同批，提交 `10aeab8`）

新增 `--post-turn` 第三输入与两用例，正式运行 **6/0/0/0**（39.5s）：

| 子门 | 结果 |
|---|---|
| N9-CF03 后半（完成后再次取消） | PASS：零执行、零新取消观察、第三输入独立结算（出箱 3 行，均 TURN_WAITING_USER/TURN_COMPLETED） |
| N9-CF04 重复确认子门 | PASS：完成后再次"确认"零执行、零副作用提交 |

剩余未跑：CF04 的起点缺失/时钟倒退、CF05/06 的 RedisTaskStore shadow 恢复腿、CF07/08/09 故障矩阵、CF10 原 UI。SCT-06 仍未签；账本 94=85/2/6/1 不变。单列项（历史 ACK/500 同 ID 复投、首次 shadow 创建原子性）不在本批范围，沿 R32 收官 §4 继续挂账。

## 7. 第二批增量（同日，提交 `695c34c`）：Redis shadow 恢复腿 + 既有证据矩阵映射

### 7.1 新增：`BankConfirmationShadowRestartTest`（W A1，P 层，真实 redis-server 2/0/0/0，8.8s）

根 shadow 携带已结算确认事实的 capture 快照，经 **真实 Redis 重启**（save→shutdown→重启→恢复）后由真实协调器 `recoverResumeContinuation` 恢复：

| 腿 | 断言（全过） |
|---|---|
| N9-CF05 CONFIRMED | operationId/toolCallId/attempt=1/waitMs=1200/decision=CONFIRMED/OUTCOME=COMPLETED/TOOL_STATUS/DEMO 回执全部守恒；恰好 1 次 resume 派发；frozen 行不重写 |
| N9-CF06 CANCELLED | 同上，OUTCOME=CANCELLED/CONFIRMATION_STATUS/**空回执**（取消无成功回执的合同形状）；恰好 1 次派发 |

### 7.2 既有证据矩阵映射（不重做，按 R32 纪律引用既有夹具）

| 子门 | 既有证据 | 状态 |
|---|---|---|
| N9-CF04 起点缺失/时钟倒退 | `BusinessOperationRegistryTest.missingOrBackwardsStartYieldsNull`（缺起点→null、倒退→null 不造 0）+ `waitStartIsNotOverwritten`（首次写入不被覆盖、真实值 1500ms>0）+ `unregisteredCallHasNoWaitStart` | 已覆盖（I 层） |
| N9-CF07 claim 不被接管 | `BusinessResultTaskRecoveryTest.coreResumeClaimSurvivesRedisRestartAndBlocksAnotherCoordinator` + `firstRecoveredCallbackDoesNotResumeWhileAnotherPersistedMemberIsInFlight` | 已覆盖（R 层） |
| N9-CF08 已提交未 ACK | `BusinessResultTaskRecoveryTest.pendingBindingAndAcceptedEnvelopeSurviveRestartWithoutRedispatch` + `earlyVerifiedCallbackIsDurableAndNotOverwrittenByLateInitialPendingOutcome` + R32 receipt CAS 逐故障位参数化（S `8866746a1`） | 已覆盖（R 层） |
| N9-CF09 双 owner/CAS | `RedisTaskStoreCasTest`（stale CAS 丢失、CAS 仅胜一次、变更后拒绝删除）+ `concurrentConflictingCallbacksCannotOverwriteTheFirstDurableEnvelope` + `independentCoordinatorsCannotOverwriteConflictingDurableEnvelope` + `conditionalTaskDeleteCannotRemoveAReplacementAfterRedisCas` | 已覆盖（R 层） |
| N9-CF10 原 UI | **未跑**——需完整原生窗口（六角色+网关+后端+采集器+双 UI），起法沿 R32 收官 §3（supervisor/launcher/owned-processes 均在）；UI 确认腿的失败面已有 R32 原生验收先例（s15d73cf354b0 停叶），SCT-06 新增的恢复后确认/取消 UI 腿待做 | NOT_RUN |

R32 全量 clean（Runtime 866/0F/0E、Solution Ext 676/0F/0E、Redis/SQLite 持久恢复定向 25/0/0/0）继续作为上述 R 层用例的有效性背书。

### 7.3 SCT-06 签收判定更新

P 层六门 + Redis 腿 + 既有 R 层故障矩阵已齐；**唯一缺口 = N9-CF10 原 UI 腿**。SCT-06 仍未签；账本 94=85/2/6/1 不变。