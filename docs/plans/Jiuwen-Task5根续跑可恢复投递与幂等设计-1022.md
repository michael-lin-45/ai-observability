# Task5 根续跑可恢复投递与幂等设计（1022）

> 范围：`RemoteInvocationBatchCoordinator` 根续跑从「持久 claim + 进程内 continuation」升级为「持久 continuation 记录 + 租约/围栏 + 可恢复投递」。
> 不改 A2A 业务合同、不改原 TaskStore/SDK 语义、不新增第二 Session Outbox；正式 94/P161 分母不变。
> 关联：`79` §13.7/§13.9、总控 §11.13、看板 §九/§十。

## 1. 现状与缺口

- claim 已持久在父 shadow Task：`_core_resume_claim={batchId,token}`，`claimCoreResume` 以 TaskStore CAS 互斥，`complete/abort` 校验 owner，`complete` 以精确快照 `compareAndDelete` 防旧 owner 删除新 claim。
- continuation 仍是 `Consumer<ServeRequest>`：direct 路径在 `A2AEnabledServeOrchestrator` 内 `continueWith(resume)` 同步重入；hosted/A2A 路径交给 `A2ATaskContinuation.submit`，后者只有**进程内** `activeContinuations` 去重与 admission 重试。
- 崩溃窗口：claim 落盘后、`continueWith/submit` 前进程退出 → claim 永久占用；`A2ATaskContinuation` 的重试预算耗尽或进程重启后也无人接管。
- 仅靠「claim 超时清除后重跑」不安全：旧执行可能仍在运行或已完成，会重复 LLM/工具/记账。

## 2. 设计原则

1. **记录与 claim 同源**：continuation 记录写入父 shadow Task metadata，和 claim 一次 CAS 原子落盘；不建第二套 outbox。
2. **稳定身份**：`continuationId = parentTaskId + ":" + batchId`；同一 batch 的重复投递共享同一身份，不同 batch 不复用。
3. **租约 + 围栏**：每次投递获得 `(continuationId, attempt, ownerToken)`；所有 shadow 更新必须带 attempt/owner 条件，旧 owner 的迟到写被拒绝。
4. **执行侧再判**：投递前/执行前读父 Task 真实状态；`WORKING` 不自动重跑，`final` 只收尾，`INPUT_REQUIRED` 才允许重投。
5. **时间只信持久值**：`leaseUntil` 用持久 wall-clock epoch millis；`nanoTime` 仅进程内计时，不写 Task、不跨重启比较。
6. **默认关闭可选**：新恢复器由 `openjiuwen.a2a.resume-recovery.enabled` 控制；关闭时保持现行为（claim + 同步 continuation）。

## 3. 数据模型

父 shadow Task（id=`shadowTaskId(parentTaskId)`）metadata 新增：

```text
_core_resume_continuation = {
  continuationId: "<parentTaskId>:<batchId>",
  batchId: "<batchId>",
  state: "PENDING" | "IN_FLIGHT" | "COMPLETED" | "ABANDONED",
  attempt: <int, 从 1 开始>,
  owner: "<uuid>",
  leaseUntilEpochMs: <long>,
  updatedAtEpochMs: <long>,
  lastError: "<受控码，可空>"
}
```

- 请求快照不重复存：沿用 `REMOTE_BATCH.request`，恢复时由 `RemoteInvocationBatchMapper.continuationRequest(rawBatch, fallback)` 重建。
- 记录与 `_core_resume_claim` 必须同时存在；只有 claim 没有记录视为旧版本，按「不可恢复」处理并保持原行为（不自动清 claim）。
- claim 增加 `continuationId/attempt` 绑定；`ownsResumeClaim` 同时校验三者。

## 4. 状态机

| 当前 | 事件 | 条件 | 下一状态 | 副作用 |
|---|---|---|---|---|
| 无 | 批次 READY_TO_RESUME | shadow 无 claim/记录 | PENDING | claim+记录一次 CAS 落盘 |
| PENDING | 本进程投递 | CAS attempt=1 owner=self | IN_FLIGHT | leaseUntil=now+TTL，提交 continuation |
| IN_FLIGHT | 执行完成 | 父 Task final/已续跑 | COMPLETED | 释放 claim，结算时删 shadow |
| IN_FLIGHT | 恢复器发现租约过期 | 父 Task INPUT_REQUIRED 且无活跃执行 | IN_FLIGHT(attempt+1, owner=new) | 围栏 takeover 后重投 |
| IN_FLIGHT | 恢复器发现父 Task WORKING | 租约过期 | IN_FLIGHT（不重投） | 记录 `WORKING_HELD`，等下一轮 |
| IN_FLIGHT | 恢复器发现父 Task final | — | COMPLETED | 只收尾，不执行 |
| PENDING/IN_FLIGHT | 超过 maxAttempts 或 WORKING 超时 | — | ABANDONED | **保留 claim**，只暴露受控错误；仅显式 abort/人工裁决可释放，禁止自动复活重跑 |
| 任意 | 显式 abort（owner） | token 匹配 | 记录删除 | 释放 claim，允许重试 |

- `COMPLETED/ABANDONED` 的记录保留到 shadow 删除；已完成批次重投只读记录并 no-op。
- ABANDONED **不释放 claim**、不允许后台自动复活；只有显式 abort（owner 校验）或人工裁决才释放 claim，避免把未知执行当成可重跑。

## 5. 正常路径

1. `streamBatchResolution/queryBatchResolution` 判定 READY_TO_RESUME。
2. `claimCoreResume` 改为 `beginCoreResume`：一次 CAS 写 `_core_resume_claim{continuationId,attempt,token}` + `_core_resume_continuation{state=PENDING,...}`。
3. 投递前 `markInFlight`：CAS PENDING→IN_FLIGHT（attempt=1, owner, leaseUntil）。
4. direct 路径 `continueWith(resume)`；hosted 路径 `A2ATaskContinuation.submit(resume)`。二者都在 request metadata 带 `continuationId/attempt/token`（server-only，出站前剥离）。
5. 根 Task 完成/结果应用后：`markCompleted` CAS IN_FLIGHT→COMPLETED，然后 `releaseCoreResumeClaim`；结算路径删除 shadow（已有 `compareAndDelete`）。
6. 任一步 CAS 失败：本次投递放弃，不执行；由恢复器按记录状态重试。

## 6. 恢复路径

触发：
- 启动后一次 sweep；
- 周期 sweep（默认 30s，可配）；
- 客户端再次 resume 命中已有 claim 时立即尝试一次。

扫描：
- 使用 `TaskStore.list` 按页读取，过滤 metadata 含 `_core_resume_continuation` 且 state∈{PENDING,IN_FLIGHT,ABANDONED?}；单轮上限（默认 100 条/页、最多 4 页），只处理本 agent 前缀 `shadowTaskId`。
- 无 `list` 能力/异常的存储：记录告警并退回「重试触发恢复」，不阻塞业务。

单条处理（必须 CAS）：
1. 读 shadow + 父 Task。
2. 父 Task final → `markCompleted`（若仍 IN_FLIGHT），释放 claim，尝试 `compareAndDelete` shadow。
3. 父 Task WORKING 且 `leaseUntil > now` → 跳过。
4. 父 Task WORKING 且租约过期 → **不重投**；attempt++ 只续租/记录 `WORKING_HELD`，超过 `maxWorkHoldMs`（默认 5min）→ ABANDONED + 受控告警（保留 claim，不猜执行结果）。
5. 父 Task INPUT_REQUIRED 且租约过期 → CAS attempt+1/owner=new → 重投同一 `continuationId`。
6. 记录缺失但 claim 存在 → 不自动清理；告警 `ORPHAN_CLAIM`（旧版本/人工处理）。

## 7. 崩溃窗口矩阵

| 窗口 | 持久状态 | 恢复动作 | 是否重跑根执行 |
|---|---|---|---|
| claim 前 | 无 claim/记录 | 下次请求重新 claim | 否（尚未开始） |
| claim 后、投递前 | PENDING | sweep 重投 | 是，仅一次（attempt 围栏） |
| 执行中 | IN_FLIGHT + Task WORKING | 租约过期只续租，Task final 后收尾 | **否**（禁止自动重跑） |
| 执行完成、标记前 | IN_FLIGHT + Task final | markCompleted + 删除 shadow | 否 |
| 完成并删除后重投 | shadow 不存在 | no-op | 否 |
| 重复投递（同 attempt） | IN_FLIGHT | CAS 失败，拒绝 | 否 |
| 陈旧 owner 迟到写 | attempt 已增 | CAS 失败 | 否 |

## 8. 幂等判据

- `continuationId` 稳定：同一 parentTaskId+batchId 永远同值；重启/多实例一致。
- 根执行幂等：
  - A2A 路径：`A2ATaskContinuation.continueTask` 先 `awaitInputRequired`；Task 非 INPUT_REQUIRED（WORKING/final）直接 no-op，天然挡住重复投递。
  - direct 路径：执行前在 orchestrator 校验 shadow 记录的 attempt/owner 与请求 metadata 一致；不一致直接返回 `CORE_RESUME_FENCED`，不进入 agent。
- 记账幂等：`markCompleted` 成功后才允许 `appendOnce/freeze` 的完成标记；重复投递不得重复写事实（由现有 `applyOutcome` 幂等门 + 记录状态共同保证）。
- 时间：等待耗时用已持久 `confirmation_wait_ms`，不以 nanoTime 跨进程补算。

## 9. 配置与观测

| 配置 | 默认 | 说明 |
|---|---|---|
| `openjiuwen.a2a.resume-recovery.enabled` | `false` | 总开关；关闭保持旧行为 |
| `...sweep-interval-ms` | `30000` | 周期扫描 |
| `...lease-ttl-ms` | `60000` | 投递租约 |
| `...max-attempts` | `5` | PENDING/INPUT_REQUIRED 重投上限 |
| `...max-work-hold-ms` | `300000` | WORKING 持有时长上限，超限 ABANDONED |

日志/指标只记 `continuationId/batchId/state/attempt`，不打印请求内容、密钥或业务对象。

## 10. 非目标与限制

- 不实现「僵尸 WORKING 自动重跑」；无法证明旧执行已停止时不重跑。
- 不改变 claim 的互斥语义；恢复器只是 claim 的合法接管者。
- 不做跨进程时钟校准；租约只用于去重窗口，不作为业务时间证据。
- 不新增第二套 Session Outbox / 第二事实写入器。

## 11. 故障用例（RED 顺序）

| ID | 场景 | 预期 |
|---|---|---|
| T5-R1 | claim 前进程退出，客户端重试 | 只 claim 一次，只执行一次 |
| T5-R2 | claim+记录 PENDING 后进程退出，同 TaskStore 新协调器 sweep | 重投一次，根执行一次，记录 COMPLETED，shadow 删除 |
| T5-R3 | IN_FLIGHT + Task WORKING，租约过期 | 不重投；Task final 后只收尾 |
| T5-R4 | 执行完成、未 markCompleted，进程退出 | sweep 见 Task final → COMPLETED，不重跑 |
| T5-R5 | 两个恢复器同时处理同一条 | 仅一个 CAS 成功，另一个 fenced，执行一次 |
| T5-R6 | 同 attempt 重复投递 | 第二次 CAS 失败，不进入 agent |
| T5-R7 | 陈旧 owner 迟到 complete/abort | CAS 失败，不删新 claim |
| T5-R8 | 仅清 claim 超时重跑（负控） | 无记录路径不得重跑；必须走恢复记录 |
| T5-R9 | 记录缺失但 claim 存在 | 告警 ORPHAN_CLAIM，不自动清 claim/不重跑 |
| T5-R10 | 完成后重投/已删 shadow | no-op，不重复记账 |
| T5-R11 | 租约时间倒退/缺失 | 视为过期但只允许一次 fencing takeover；不重复 attempt |
| T5-R12 | 恢复器存储 list 不可用 | 不阻塞客户端重试路径；告警一次 |

## 12. 实施顺序

1. 记录 codec + shadow CAS（不改执行路径）→ R1/R9 结构 RED。
2. `beginCoreResume/markInFlight/markCompleted` 接入 direct + hosted。
3. 恢复器（sweep + 重试触发）→ R2–R7。
4. 负控 R8/R10–R12 + 真实 Redis 重启。
5. 更新 79 §13.7、00 索引、看板；fresh 全量后再谈整门。

## 13. 实施记录（2026-10-23，增量 1/2）

已完成并提交 runtime `50954ec5`：

- `ResumeContinuation`：稳定 id、严格字段/状态/attempt 校验、PENDING→IN_FLIGHT 租约、takeover 仅租约过期、COMPLETED/ABANDONED、owner/attempt 围栏；记录不存请求体/密钥。
- `claimCoreResume`：claim + PENDING 记录同一次 Task CAS 写入；claim 内绑定 `continuationId/attempt`；已存在 claim 但无记录时只告警 `ORPHAN_CLAIM`，不清理、不重跑。
- `beginContinuationDelivery`：PENDING→IN_FLIGHT；stream/non-stream 两个公开入口都在执行前调用，同一投递不能进两次；请求带 server-only `continuationId/attempt`，出站前剥离。
- 显式 abort 删除记录并释放 claim；正常完成保留 COMPLETED 记录到 shadow 删除。
- 测试：`ResumeContinuationTest` 4/4，协调器 45/45（含 claim+record 原子、fencing、orphan 负控），orchestrator 恢复链 35/35。

### 增量 2/3：恢复器与捕获快照（2026-10-23）

- runtime `db86b490`：`recoverResumeContinuations`（有界分页扫描）+ `recoverResumeContinuation` 单条恢复；PENDING 首次投递沿用原 claim token，过期 IN_FLIGHT 以 attempt+1/新 owner 接管；终态父 Task 只收尾（COMPLETED+精确删除），WORKING 不重投、超 5min 转 ABANDONED 且保留 claim；COMPLETED 记录只删 shadow；完成前先冻结 COMPLETED 再删除；可选 30s 扫描由 `openjiuwen.a2a.resume-recovery.enabled` 开启。
- runtime `25201d47` + platform `1010848`：capture 快照/恢复接通——ServeRequest 增加 server-only 快照槽（transient/JsonIgnore），SPI 增加默认 `snapshot()/restore()`（不支持即返回 null），handler 在新建前先经受信工厂恢复；batch snapshot 携带 capture map，恢复请求重建 registry/attempt/confirmation/frozen/投影；registry 快照不写 nanoTime，profile 只从部署工厂注入。
- 证据：恢复链 88/88（`t5-final-clean-test.log`）；capture 快照 2/2（`a1-snapshot-test5.log`）；A1 72/72（`a1-full-t5.log`）；batch/mapper/resume 114/114（`t5-capture-batch-test.log`）。

**仍未闭合**：真实 Redis 进程重启后的恢复投递、Task 侧 capture 快照的真实重启回读、Agent resume 的 Tool Span、freeze/appendOnce 唯一 owner。T5-R2–R5 的组件级 RED/GREEN 已完成，但不据此签 crash-safe 整门。

## 14. 独立审核 P1 整改（2026-10-23，RV-F01～F05）

- **RV-F01**：新增 server-only `continuationAdmission`（transient/JsonIgnore/toString 排除）；`admitContinuation` 对恢复请求核验 shadow/父 Task/context/batch/continuationId/attempt/owner 后**直接准入**，不再二次 claim；普通请求仍 `claim+begin`。plain query 的默认 continuation 改为真实 `query(request)`，不再是空 Consumer。补 orchestrator 真实入口测试（AgentHandler 被调用且无 CORE_RESUME_IN_FLIGHT）。
- **RV-F02**：`completeResume` 先校验完整身份与 IN_FLIGHT 再任何写入；abort 走同一身份校验，PENDING 可释放、IN_FLIGHT 必须 owner 匹配。陈旧 owner 不再能把新记录改成 COMPLETED。**结算顺序仍按两阶段待办**：当前只标“执行完成”，`freeze/appendOnce` 持久提交前不得删除可恢复依据（RV-T12 待实现）。
- **RV-F03**：恢复扫描只处理 `shadow:<本agent>:` 前缀；单条恢复校验 shadow key=shadowTaskId(parent)、父 Task 存在且 context 一致、batch/parent 对应；父 ID 取自验证过的 batch，不再按冒号反推。
- **RV-F04**：resume builder 复制活跃 capture/快照；batch snapshot 在无活跃 capture 时保留快照槽；handler 在 restore 返回 null/抛错时**不新建空 capture**，交缺源隔离。
- **RV-F05**：快照与 admission 槽同时排除 JSON/toString/equals，并补 canary 负控。
- **F06 部分**：capture 快照增加 version + 顶层白名单；registry 拒绝重复 toolCallId/执行 key、未知结果字段，等待值按 long 解析。原确认跨输入恢复仍未闭环。
- **F07 部分**：恢复开关支持系统属性与 `OPENJIUWEN_A2A_RESUME_RECOVERY_ENABLED`，首轮扫描立即执行，自动重试上限 5 次（RETRY_LIMIT）。应用配置绑定、list 不可用实测与分页公平性仍待。

**RV-T11 源 Task 真实重启**：`BusinessResultDurableTransportTest` 使用本机 Redis 可执行文件，3/3 通过，覆盖真实 HTTP/SSE/query/push、Redis 进程重启后回读同一冻结扩展且不重跑工具。测试夹具修正了宿主 `SERVER__PORT` 环境覆盖导致的端口冲突（改用非临时端口 + 命令行最高优先级）。
**执行幂等边界**：租约只约束记录写入；真正防重复执行依赖公开入口的 admission + 原 Task 状态门。旧 owner 过门后暂停/新 owner 接管的竞争与“执行完成→结算持久→删 shadow”两阶段故障注入仍 OPEN，不得以本轮组件测试签 crash-safe。

## 15. 复审二轮整改（2026-10-23，Runtime 34531ffc）

- **RV-F01 真修**：`recoveryRequest` 从已验证 batch 的 COMPLETED 成员生成 `runtime.remoteToolResults`；`buildBatchResumeRequest` 转交 server-only `continuationAdmission`。新测试不再手工塞结果/admission，而是调用生产 `recoverResumeContinuation` 生成请求，依次贯穿公开 `query` 与 `streamQuery`，断言 Agent **恰好一次**。
- **RV-T03 执行侧围栏**：公开入口在每次进入 Agent 前重校验 admission；接管发生后旧请求抛 `REMOTE_BATCH_CORE_RESUME_STALE`，测试断言 Agent 0 次进入。该围栏覆盖“旧 owner 过门后暂停、新 owner 接管”的可见窗口；更长的执行中暂停仍以原 Task 状态与结算阶段兜底。
- **RV-T11 根子项**：新增 `ResumeContinuationRedisRestartTest`：真实 Redis 落盘 parent/shadow/record/capture → 停 Redis → 重启 → 重建 store/coordinator → 生产恢复器 → 公开入口执行一次，断言 capture 快照原样回读。`RedisTaskStore` 原 CAS 按原始 JSON 比较，重启后反序列化再序列化可能不等；已改为短锁 + 解析后 Task 语义比较 + 锁内写入/删除。源 Task 四承载 3/3 与根重启 1/1 均通过。
- **RV-T12 仍 OPEN（合同缺口）**：Runtime 检出内没有 `freeze/appendOnce` 或等效“结算已持久”API；当前 `completeResume` 在 Agent 返回后直接标 COMPLETED 并删 shadow，无法区分“执行完成”和“事实持久提交”。在 Core 提供结算确认前，不伪造两阶段，不宣称不丢失。原 Agent 精确 Tool Span 同属 Core/Agent 侧，仍 OPEN。

## 16. T12 中立 durable-ack 设计（BLOCKED：待合同审批，非 Core 缺口）

> 2026-10-23 接管施工：本节的“待审批”为历史节点。用户已明确授权本会话接手 T12 与真实 HTTP/文件 H2 重开。下列 §17 是原合同的实现细化，不代表 T12 已通过。

现状：solution `InputTurnBoundaryFactory.Boundary.finish` 已冻结 `FrozenInputSettlement` 并调用
`SessionEventOutbox.appendOnce`；该方法在事务提交后返回 sequence，失败抛异常。Runtime
`ServeInputBoundary.finish` 为 void，`RootInputInvocation` 捕获异常后只记日志，coordinator 看不到
“结算已持久”，因此不能把根返回当事实提交。

拟沿既有 owner 增加**中立回执**（不新建 Outbox）：

1. `ServeInputBoundary.finishDurably(ServeRootResult)` 返回 `ServeInputSettlementReceipt(eventId, sequence)`；
   默认实现调用 `finish` 并返回 `null`（未支持）。
2. solution `Boundary` 覆盖：冻结后 `appendOnce` 成功返回 sequence 的回执；同一 frozen 重试返回同一回执，
   内容冲突按 `INPUT_SETTLEMENT_CONFLICT` 拒绝。
3. Runtime 把回执放在 server-only 请求槽；resume 请求必须携带**原轮 boundary 身份**，否则恢复轮无法结算。
4. coordinator 终态：执行完成只标 `EXECUTED_SETTLEMENT_PENDING`；收到持久回执才标 COMPLETED 并删 shadow。
   无回执/异常时保留 shadow 与 settlement token；恢复只重试 appendOnce（同一 eventId），不重跑 Agent。
5. 故障位：执行完成未冻结、冻结未 append、append 成功 ACK 丢失、回执后 COMPLETED 前、COMPLETED 后删前、
   旧 owner 迟到；跨 TaskStore/Outbox 两库不做原子事务声明。

**实施进度（2026-10-23）**：已提交 runtime `69710560`（`ServeInputSettlementReceipt`、`finishDurably` 默认方法、请求 server-only 回执槽、`RootInputInvocation` 写入回执；单测 1/1）与 solution `ea3518a56`（Boundary 返回 `appendOnce` 的 eventId/sequence，重试同回执；13/13）。**仍未接线**：coordinator 尚未以回执为 COMPLETED/删 shadow 的前提，orchestrator 也尚未把 `completeResume` 移到 `input.finish` 之后，故障位与 ACK 丢失未测。T12 记为 PARTIAL，不签 PASS。

## 17. 接管实施细化与验证门（2026-10-23）

1. 沿原 SPI 增加 `freeze(result)`、`snapshot()`、`retrySettlement()` 与部署工厂 `restore(request,snapshot)` 默认可选能力。默认不支持不伪称持久；旧边界仍走原行为。快照包含版本、部署 producer、session、原 turn、已治理输入摘要，以及冻结后的完整受控 envelope；不包含原回答、异常对象、密钥、Core 证据或跨进程 nanoTime。
2. `DeferredSettlement` 只能在原 Task 仲裁接受后冻结并提交；必须调用原边界 `finishDurably` 并回传原请求，不把非空回执或重复 accept 当成允许重新执行。
3. 新持久链顺序是：Agent 返回 → 冻结受控 envelope → 原 shadow CAS 保存 `EXECUTED_SETTLEMENT_PENDING` 与原轮快照 → 既有 appendOnce → 验证回执绑定 → COMPLETED CAS → 精确删除。恢复 pending 只调用受信部署工厂恢复并重试同一 envelope，不进入 Agent。未冻结崩溃继续保留不确定执行依据，不承诺零丢失或自动重跑。
4. 请求侧快照只能走 server-only 槽；恢复必须核对部署 producer、会话和 continuation 绑定。关闭或旧边界不新增拒收规则，但不得通过新 T12 门。normal、stream、异常、父 Task final 与同步 A2A DeferredSettlement 共用收尾规则。
5. 独立验证门 H2-HTTP：真实监听器、真实鉴权/Controller/service/JPA 写入本轮独有文件 H2；关闭上下文和连接池，再开第二上下文，验证 canonical Fact、同 ID 等价幂等、异内容 409、坏 token/未登记 owner 不增 UNKNOWN。不是 mock service，也不是同一内存上下文。
6. 开发并行性：H2-HTTP 与 T12 可独立推进；source 新投影的发布仍等待 T12、receiver 与消费端整链验收。正式 94 不因本节模块用例改变。

测试顺序：先 H2-HTTP 完整重开测试；T12 先写 Deferred 回执/快照重建/ACK 丢失 RED，再实现；随后补协调器无回执不删、错误回执拒绝、陈旧 owner、各清理路径及真实 Redis 故障位。证据统一记 `tmp/test/jiuwen-t12-h2-20261023/`，不重跑模型填充测试数。

### 17.1 整包独立审核补正（同批修复，不放宽原合同）

- 冷恢复同步 A2A 先 defer 后绑定部署工厂，因此 Deferred 必须允许延后绑定，任何恢复分支均不能绕过原 Task 仲裁。
- 同输入多批委派不得提前删旧 shadow；使用持有本次 executionId 的原请求 CAS 交接成下一批 shadow，保留同一原轮身份与 capture，再派发下一批。
- 首次远程等待尚无 root continuation 时，也必须在原 shadow 内先保存 WAITING 的冻结 envelope，再 appendOnce，并把其回执写回。内部 callback 继续沿用已结算输入，不重新冻结成 COMPLETED、不伪造新 turn；后续真实外部输入则由部署工厂创建新 turn。旧 WAITING 尚未持久确认时不得在新 claim 中覆盖唯一冻结依据。
- 这不是新 Outbox：unclaimed WAITING 和 EXECUTED_SETTLEMENT_PENDING 共用同一个原 shadow 的冻结槽及既有 SessionEventOutbox。恢复器只补写同一冻结事件；confirmed WAITING 的 shadow 留给远程任务后续恢复，不因回执到达提前删除业务待办。

## 18. 最终施工与验证记录（2026-10-23）

本包在隔离闭包 `closures/bank-result-consumer-1019` 完成。Runtime 最终提交为 `ef1b3565`，Solution 测试与边界恢复提交为 `c1559c5c3`，Platform HTTP/文件库测试提交为 `ec41034`；Core 未改。源端仍以生产唯一仲裁者、部署提供的边界工厂和既有 `SessionEventOutbox.appendOnce` 工作。

### 18.1 T12 结果

- 根请求先经原仲裁冻结受治理 envelope；TaskStore 原 shadow 写入 `EXECUTED_SETTLEMENT_PENDING`、原 turn、冻结摘要、continuation owner 与 executionId；只有 appendOnce 回执绑定正确后才允许转 COMPLETED 与精确删除。
- Deferred 同步 A2A 延迟绑定受信工厂，保留外层仲裁已接受的结果。一次输入的多个 A2A batch 通过 CAS 交接同一根身份，不能先删前一批 shadow。
- 首个 WAITING 即使没有 continuation，也先把冻结 WAITING envelope 留在原 shadow；append ACK 丢失时只重放同一个 eventId/envelope。内部 callback继续使用原 WAITING turn；真实新输入才分配新 turn。
- 未冻结前崩溃不承诺零丢失，不自动重跑不确定的 Agent。两个存储不宣称原子事务；TaskStore 回执门与 Outbox appendOnce 分阶段恢复。

### 18.2 可复核验证

| 验证门 | 实际结果 | 证据 |
|---|---|---|
| Runtime app clean full reactor | 811 tests，0 failure，0 error，4 skipped，131 新 XML，Maven exit 0 | `tmp/test/jiuwen-t12-h2-20261023/runtime-final-serial-fresh.log` |
| Runtime spec / common | spec 80/0/0/0；common 84/0/0/2，fresh XML 分别 14/14 | 同上及时间戳 Surefire XML |
| Solution AgentCore extension clean full | 621 tests，0 failure，0 error，4 skipped，89 新 XML，Maven exit 0 | `tmp/test/jiuwen-t12-h2-20261023/solution-final-serial-fresh.log` |
| T12 Redis + Outbox integration | 2 integration tests；五个 crash window、WAITING ACK loss/callback/new input；含真实自有 Redis 与关闭重开 SQLite Outbox | `RootSettlementOutboxRestartTest`，fresh Solution run |
| HTTP + file H2 | 85 tests，0 failure/error/skip；真实 HTTP、第二 Spring 上下文重开同一独立文件、canonical Fact、重复 200、异内容 409、坏 token 401、未登记 owner 拒绝、UNKNOWN 0 | `tmp/test/jiuwen-t12-h2-20261023/h2-http-final-fresh.log`，7 XML |
| 正式银行账本 | 94 = 77 PASS / 3 FAIL / 13 NOT_RUN / 1 SKIP，复算 exit 0 | `jiuwen_bank_case_ledger_count.py --expect-total 94` |

测试覆盖的是本机受控进程退出、Redis 停启和 SQLite/H2 文件重开，不代表突然断电、磁盘控制器缓存或跨库原子提交；也不是原手机业务 UI、全源端五态或正式 94 的整案签收。T12 源端可靠根结算包可进入后续真实纵切片，接收器查询/API/Replay、Span、hosted OTel-off、跨输入确认及六 SUT 重建仍按各自门验收。
