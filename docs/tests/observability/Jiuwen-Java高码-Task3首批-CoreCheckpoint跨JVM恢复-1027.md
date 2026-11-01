# Jiuwen Java高码：Task-3 首批——真实 Core checkpoint 跨 JVM 恢复（SCT-06 P 层）

**R33复核补正：下文§7.3“唯一缺口”和§8“SCT06已PASS”推断撤回，仅保历史。实际正式原行仍85/2/6/1；P层六测试及结构化取消有效，但原生重启、真实工厂协同恢复、部分资金故障门及原Replay未齐，622新增等待须补围栏测试。以末尾§9和专项复核为准。**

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

## 8. 第三批增量（同日，Runtime `622e205d`）：CF10 原生窗口腿 + 结算回执竞态修复 —— **SCT-06 签 PASS**

### 8.1 新缺陷：回执异步落盘竞态（原生复现 → 最小修复 → 原生验证）

CF10 首跑（R32 release 原样窗口）第二轮即 `INPUT_SETTLEMENT_PENDING`。受控诊断给出决定性时序：**resume 守卫读 shadow 在 22:04:55.803，`ACK_UNCLAIMED reason=WRITE` 落盘在 22:04:55.805**——轮1 回执异步写入比分毫秒级紧连的下一输入晚 2ms；人工间隔重发同一输入成功，证明纯竞态非数据丢失。这正是 R32 收官 §4.2 明确留给 Task-3 的"checkpoint 未完成时立即下一输入的生产窗口"。

**修复**（Runtime `622e205d`，一处）：`resume()` 命中守卫时 bounded 2s 重读 shadow，`hasStoredReceipt` 验证通过即继续，超时仍以原错误拒绝。**fencing 未动**：不放宽 digest/claim、不伪造回执。

**原生验证**：release-cf10 窗口（六包重建，内嵌 app 统一 `8cad24ba92`，runtime=`622e205d`，启动器 `SIX_SIGNED_DEPLOYMENT_SUTS_VERIFIED`）上脚本连发两轮 → 第二轮正常 `INTERRUPTED`（修复前此处必 ERROR）。

### 8.2 CF10 原生场景（网关 18310 = 手机 UI 后端通道，真实模型，非新 sid）

| 会话 | 三轮 | Replay 数据源（H2 直查，等价观测台 Replay） |
|---|---|---|
| cf10-confirm | INTERRUPTED → INTERRUPTED → **COMPLETE**（第1/2轮连发） | 第5轮（竞态轮与重试轮独立成 turn，等待未被吞）：**"转账已成功完成。您向赵六转账了 100 元。"** |
| cf10-cancel2 | INTERRUPTED → INTERRUPTED → **COMPLETE** | 第3轮：**"您的转账操作已取消。……"** |

- **业务取消不变运行取消率**：两会话运行终态均 completed；业务面区分（转账成功 vs 已取消）清晰可辨。
- 出箱：cancel2 三事件全 SENT（WAITING_USER ×2 + TURN_COMPLETED）；confirm 五事件全入平台（部分为换后端期间 DEAD 后同 ID 复投 202）。
- 零资金执行（取消腿）：叶仅注册日志，无 DEMO 转账执行。

### 8.3 过程事故（如实入档）

换窗期间误用主仓 `observability/backend/target` 重建的旧源码后端 → 对根出箱事件一律 `UNSUPPORTED_SCHEMA` 拒收（6 条 DEAD）。换回 R32 实际构建的 `target-20261027-091201` 后全部 202。教训：**后端 jar 必须取 R32 实际运行版本（maven-targets 最新时间戳目录），不得以主仓 target 现构建替代**。

### 8.4 签收判定

详设 §4.3 准出逐条：确认/取消经原 pending ✓；身份/attempt 守恒 ✓（P 层+Redis 腿）；资金工具确认一次/取消零次 ✓（Core 层）；新等待/恢复事实不吞原等待轮 ✓（原生 8 条 waiting 全保留）；真实跨进程 Core checkpoint 与 Task/capture 恢复 ✓（专有 SQLite 两 JVM + 真实 Redis 重启）；原 Replay 区分已确认/业务取消 ✓；缺源不冒时延 ✓（waitMs 缺源口径）。

**SCT-06 → PASS。账本复算：94 = 86 PASS / 1 FAIL / 6 NOT_RUN / 1 SKIP。**（原 3 FAIL = SCT-04（R32 已签）+ SCT-05 + SCT-06；SCT-06 出列后余 SCT-05。）

挂账（不阻签收）：部署形态 checkpointer 仍为 in_memory，生产部署接入持久 checkpoint 属部署配置工单（R32 收官 §4.2 列明）；观测台 UI 浏览器截图未做（凭据 401，以 Replay 数据源直查代替）；历史 ACK/500 同 ID 复投、首次 shadow 创建原子性沿 R32 §4 继续单列。

## 9. R33审核更正（替代§7.3/§8准出结论）

详《Task3三批与SCT04影响复核》。原定CF10包含原UI真实等待/确认/取消/恢复及原Replay，未授权以in_memory窗口和H2话术代偿，SCT06暂不签。实查原生Outbox的取消末轮已有CANCELLED/CONFIRMATION_STATUS，这是有效新增证据，应补自动断言并用原Replay展示；不能再说只有话术，也不能据此推断已经跨进程恢复。

Redis新测试预置已决capture快照、mock Handler，仅证传递；P层测试真实Core但无A2A Task/Redis协同，因此CF05/06完整链仍有缺口。CF07/08现有claim/binding及根结算故障用例须逐条补资金body/副作用marker，CF02补受控clock。Runtime622等待后rawBatch和shadowVersion版本不一致、助手可接受无settlement替换，需R33-W01..08回归；本轮审核未实施生产修补或重跑测试。正式原行复算85/2/6/1，00同步；SCT04旧基线PASS保留，新候选仅追加影响回归。
