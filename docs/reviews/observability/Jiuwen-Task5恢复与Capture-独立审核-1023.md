# Jiuwen Task5 恢复与 Capture 独立审核（1023）

## 1. 审核结论与范围

已核实四棵消费检出：Core `ac3674781503`、Runtime `25201d4737e8`、solution `0361dd3fb76c`、platform `101084832b6c`。源目录均在 `D:/GitHub/closures/bank-result-consumer-1019/`；审核前后不修改其生产代码、测试代码或制品，不安装依赖、不启动原生业务或调用模型。

父 shadow 保存 continuation 并和 claim 一次 CAS、WORKING 不盲目重跑、ABANDONED 保留现场、profile 由部署工厂注入、nanoTime 不跨重启等方向合理。已实现的记录、SPI 和组件可继续使用。

但当前 **①根续跑和②capture只有部分组件通过，尚未形成组件闭环**。独立探针复现恢复公开入口进不了 Agent、旧 owner 改写新 owner 终态、恢复跨 agent/缺父 Task 仍投递、capture 跨边界丢失、server-only 快照进入 toString 五类问题。应先合批整改本报告 P1，再推进真实存储重启、Agent resume 与最终可靠事件。正式94保持77 PASS、3 FAIL、13 NOT_RUN、1 SKIP。

本报告提供审核建议及补测要求；不改变79既有业务合同，不以本报告签收任何正式用例。

## 2. 已复现的 P1

### RV-F01：恢复记录投递成功不等于根 Agent 实际续跑

- 代码：Runtime `RemoteInvocationBatchCoordinator.java:1096`、`A2AEnabledServeOrchestrator.java:542` / `:567`。
- 恢复器先把记录改为 IN_FLIGHT，回调请求携带 continuation 身份；随后原公开入口仍执行 `claimCoreResume`，已有 claim 导致失败。
- 探针使用生产恢复器和原公开 `orchestrator.query`，普通查询正控 `NORMAL_PUBLIC_QUERY_COUNT=1`；恢复请求为 `REMOTE_BATCH_CORE_RESUME_IN_FLIGHT: batch`，`RECOVERED_AGENT_QUERY_COUNT=0`。原新增测试使用 `delivered::add` 只证明 Consumer 收到请求。
- 修正：初投和恢复投递共用实际执行准入。恢复请求先核对原父 Task、batch、完整 continuation 身份及服务端来源，合法恢复不再申请第二份 claim。不得仅因客户端 metadata 中存在 continuation 字段就绕过准入。普通和 hosted 的 continuation 接收者均须实际装配，不能以空 Consumer 充交付。
- 设计补正：租约的 CAS 只约束记录写入；读取父 Task 的 INPUT_REQUIRED 或检查 metadata 不能单独证明执行幂等。须证明“旧 owner 通过校验后暂停、新 owner 接管、旧 owner 再运行”的情况下，原执行准入能阻止重复进入 Agent。无法证明时保持执行状态未知，不自动重跑。

### RV-F02：completeResume 在核验 owner 之前把别人的记录改成 COMPLETED

- 代码：Runtime `RemoteInvocationBatchCoordinator.java:725`。
- 生产方法先将当前 IN_FLIGHT 记录 CAS 为 COMPLETED，后面才核验 request 的 batch/token。新增的 `completeContinuation` 检查与实际生产 `completeResume` 不是同一路径。
- 探针：记录属于 new owner/attempt2，调用 old owner 的 complete 后，`STALE_COMPLETE_NEW_OWNER_STATE=COMPLETED`。虽未立即删除 claim，后续 sweep 会把该 COMPLETED shadow 删除。
- 修正：任何状态修改前统一验证父任务、batch、continuationId、attempt、owner、允许的当前状态；更新和删除均对精确快照 CAS。complete、abort、恢复收尾须同一规则。
- 验收：陈旧 complete/abort 均不能改新记录的状态、claim、投影或索引；其后 sweep 也不能删除仍在执行的新 owner。
- 收尾设计还需补正：新设计§8把markCompleted放在freeze/appendOnce完成之前，而恢复器对COMPLETED只删除shadow。若直接按此顺序接入可靠结算，根执行完成到事实持久提交之间的崩溃会失去重试依据。应区分“执行完成”和“可靠结算已持久”两个阶段，保留未提交结算的可恢复待办，或证明原outbox的appendOnce已持久后才清理；重复收尾复用同一受信事实身份，不产生第二笔终态。

### RV-F03：恢复扫描不受当前 agent 限定，缺父 Task 仍会投递

- 代码：Runtime `RemoteInvocationBatchCoordinator.java:1034` / `:1062`；`isBatchShadow` 只判断状态和 metadata，不校验当前 agent 的 shadow 标识。
- 探针：my-agent 对 `shadow:other-agent:parent` 恢复返回 true、投递1次；父 Task 不存在时同样返回 true、投递1次。
- 修正：扫描与单条恢复都验证本实例的精确 shadow key、agent、context 与父 Task/batch 对应关系。只有已证实可恢复的原父任务才允许执行；缺失/未知状态保留诊断，不按 INPUT_REQUIRED 推定。终态收尾也须先通过相同归属检查。
- continuationId 不应通过最后一个冒号反推父 ID；复用已验证的原字段，并明确复合身份编码。

### RV-F04：capture 在原恢复链的两个边界丢失，失败恢复还可能新建空 capture

- 代码：Runtime `A2AEnabledServeOrchestrator.java:608`、`RemoteInvocationBatchMapper.java:217`、`JiuwenCoreAgentHandler.java:686`。
- `buildBatchResumeRequest` 新建请求时未转交活跃 capture 或待恢复 snapshot。
- mapper 从 Task 恢复时只设置 snapshot 槽；再次写 shadow 时仅读取活跃 capture，尚未经过 handler 工厂恢复的 snapshot 因而被丢弃。
- 探针：`CAPTURE_BEFORE_RESAVE=true AFTER_RESAVE=false`，`CAPTURE_AFTER_RESUME_BUILDER=false`。
- handler 的 factory.restore 返回 null 后仍会继续 factory.create，导致已有恢复数据被新空对象替代；restore 抛错也缺少与原Task执行结果隔离的处理。当前“默认不支持不伪造半恢复”的接口说明没有贯穿调用方。
- 修正：每个派发/复制/回调/保存/恢复入口保留同一受信 capture 或分离快照；有活跃对象时取合法快照，只有待恢复快照时不得静默丢弃。无恢复输入的新请求才创建；恢复不支持或非法时使用既定缺源/隔离机制，不清空原历史、不凭观测错误改根终态。

### RV-F05：新增 server-only snapshot 槽会进入日志字符串

- 代码：Runtime spec `ServeRequest.java:60`。
- 新字段仅有 transient，getter 的 JsonIgnore 不会排除 Lombok toString。
- 探针：`CAPTURE_IN_TOSTRING=true`，其中测试 canary 只存在于 snapshot。
- 修正：按相邻 server-only 槽补日志排除和明确的身份比较策略；补 JSON读写、metadata伪造、toString 和诊断日志负控。现有spec4条不能代替新增槽的实际检查。

## 3. 需要补全的 P2

### RV-F06：快照恢复合同与测试覆盖仍不完整

- 当前2条测试主要证明已完成条目在内存里往返；没有真实确认中断后写Task、重建进程、下一输入恢复的链路。
- registry没有持久化未结束确认的可信起点或confirmation引用。剔除nanoTime是正确的，但不能因此认为跨进程等待时间已经可恢复；应按79合同保存受信时刻和关系，缺失/倒退保持不可得。
- `BankBusinessResultCapture.restore`未拒绝顶层额外字段；registry的重复toolCallId/执行key直接覆盖，claimed/frozen类型错误可能被静默忽略。confirmationWaitMs经int解析会把合法long范围缩窄。需加schema版本、严格白名单/类型/数量/容量/重复及跨集合一致性检查，并核对恢复的工具/profile关系。
- 快照中的profile对象不可信；部署注入的profile也应有受控版本/绑定兼容判断，避免升级后直接把旧条目套进新语义。缺少字段或不兼容时按原缺源/隔离合同处理。

### RV-F07：恢复器配置、生命周期与故障清单尚未全部落地

- `A2AEnabledServeOrchestrator.java:157`只读Java system property；query/stream入口才惰性启动，首次扫描还延迟30s。设计写的应用配置、启动扫描及客户端重试触发恢复未全部形成真实装配证据。
- 租约和WORKING时限为代码常量，max-attempts未执行。扫描每轮重新从第一页开始，永久保留记录占满前若干页时需验证后续任务不会饥饿。list不可用的客户端恢复路径也需实测。
- T5-R11的“时间倒退视为过期”不能直接当安全takeover：wall-clock异常不能证明旧执行结束。应明确保守行为、合法时间边界，并以旧owner暂停/接管竞争用例证明执行侧围栏。
- 新改动后没有Runtime app完整fresh全量证据；此前full7的778项属于前序实现，不能签当前25201d47。日志中的88、114有覆盖重叠，不能相加作为独立用例总数。

## 4. 后续合批施工与补测

先在同一工作包修RV-F01～F05；把本次诊断探针提升成正式行为回归，再处理快照严格合同和实例配置。设计中“读到INPUT_REQUIRED即可幂等”的结论先补正，记录准入与实际根执行准入分开证明。保留已正确的签名及源Task持久通道，不重做地基。

补测沿原T5-R1～R12和消费测试件追加子检查，不增加正式94分母：

| 工作子检查 | 必须观察的结果 |
|---|---|
| RV-T01 恢复公开query/stream | 真正进入Agent各一次，原operation/attempt与完整continuation身份正确；Consumer计数不代执行计数 |
| RV-T02 hosted恢复整链 | 原A2ATaskContinuation、Executor、orchestrator、handler、TaskStore贯通；正常、失败和准入重试分别断言 |
| RV-T03 围栏竞争 | barrier让旧owner过门后暂停，再接管与释放；旧执行不得再进入Agent，旧complete/abort/sweep不改新owner |
| RV-T04 归属与状态 | 同TaskStore多agent、context错位、父Task缺失/未知、陈旧batch全无执行/无他方删除；本agent正控保留 |
| RV-T05 Capture跨边界 | 当前请求到resume builder、callback恢复再写shadow均不丢；内存对象和分离快照两种形态同测 |
| RV-T06 原确认跨输入 | 原确认rail真实中断、持久化、重启、下一输入执行/取消；operation/attempt/决定/等待来源对账 |
| RV-T07 恢复失败 | factory不支持、返回null、坏快照和不兼容profile不新建空历史、不把观测失败变成根失败 |
| RV-T08 server-only边界 | JSON/metadata不可构造受信状态，toString和诊断输出不含canary，源快照修改不影响已冻结数据 |
| RV-T09 codec边界 | 未知字段、重复登记/执行key、错误枚举/版本、负数/超长long等待、容量及跨集合关系全部有负控 |
| RV-T10 真实装配 | 普通/hosted实例配置、启动恢复、关态、关闭线程、list不可用重试、分页公平性、上限和时钟异常 |
| RV-T11 真实Redis重启 | 原Task/shadow/capture落盘后销毁原实例、重启Redis并重建恢复器；经真正执行入口只执行一次；终态后重投不再执行 |
| RV-T12 根最终结算 | 精确结果应用Tool Span、唯一owner freeze/appendOnce；逐一注入根执行完成、事实持久提交、COMPLETED标记及shadow删除之间的故障；ACK丢失/重启/重复回调不丢失不重记，hosted OTel-off和UNKNOWN零新增 |

前两包建议顺序：①上述确定性整改与完整Runtime/A1/spec/相关S2回归；②真实Redis+原根Agent恢复+最终可靠事件整链。源Task5完整后再按receiver-first推进Task6/7、API/Replay与原生UI。待确认的真实拒办/分类来源、其他D3～D5仍按原总控独立列账。

## 5. 本次证据与边界

- 探针：`tmp/test/jiuwen-task5-review-1023/ReviewProbe.java`，可复跑入口`run-probe.ps1`；原始输出`review-probe.log`。它读取现有测试XML的classpath，在tmp独立编译执行，未修改四棵源码或调用模型。exit0表示诊断程序执行成功，输出明确显示上述异常，不是正式验收PASS。
- 原日志核对：`evidence/t5-final-clean-test.log`为88 tests/0F0E，`a1-full-t5.log`为72/0F0E，`t5-capture-batch-test.log`为114/0F0E，均有BUILD SUCCESS。其原覆盖保留，不扩大为恢复闭环。
- 真实Redis重启投递、Task捕获状态重启回读、原Agent恢复Span和可靠freeze/appendOnce仍OPEN；本次还发现上述内存公开入口缺陷，不能只把余项归入下一层③。
- 本次仅新增审核记录和tmp探针；未替AI-3实施修复，也未提交或安装任何制品。

## 6. RV修补提交复审（2026-10-23，Runtime 96f2689d）

### 6.1 认可的范围

已核Runtime `ca157d20`至`96f2689d`、platform `e6462a7`。原探针在新制品classpath上重跑，另存`tmp/test/jiuwen-task5-review-1023/review-probe-after-rv.log`，未覆盖首轮证据：

- 陈旧complete不再改变新owner状态：`STALE_COMPLETE_NEW_OWNER_STATE=IN_FLIGHT`。
- 其他agent和缺父Task恢复均返回false，投递0次。
- 恢复后重存shadow、构造resume请求均保留capture快照。
- 新槽canary不再进入toString。
- restore返回null/抛错时不新建空capture的源码分支已改正。

因此RV-F02～F05所列的这些具体缺陷可认可修复；执行侧竞争和可靠结算的独立OPEN范围仍保留。`runtime-fresh-full-rv2.log`确有794 tests、0F/0E、4 skipped及BUILD SUCCESS。原已通过范围不撤销。

### 6.2 RV-F01仍OPEN：新用例绕开了实际恢复路径

独立探针的普通query正控仍为1次，真实`recoverResumeContinuation`生成请求后再进入原公开query：

```text
NORMAL_PUBLIC_QUERY_COUNT=1
RECOVERED_PUBLIC_QUERY=REMOTE_BATCH_CORE_RESUME_IN_FLIGHT: batch
RECOVERED_AGENT_QUERY_COUNT=0
```

根因仍明确：`recoveryRequest`设置server-only admission；`resume`读取shadow并得到resolution后，`buildBatchResumeRequest`未转交`continuationAdmission`，`admitContinuation`于是走新请求claim分支，遇已有claim失败。capture槽已复制正确，但admission槽漏接。

新`recoveredContinuationReachesTheRealAgentEntry`用例手工加入`runtime.remoteToolResults`，触发coordinator.resume的前置直接返回，绕过了新builder和admit逻辑；`verify(handler, atLeastOnce()).query(any())`也不能证明只执行一次。因此它仅证明带结果请求能调用handler，不能关闭原RV-F01或完整RV-T01。

修正要求：用生产恢复器实际生成的请求，贯穿普通/hosted公开query及stream；保护server-only admission并由共同执行准入核验。不能用手工塞结果字段、跳过admit的方式代替恢复实现。原判据须为确切一次执行、正确结果与完整身份；重复/伪造/陈旧请求有独立负控。

### 6.3 RV-T11仅源Task子项通过

`rv-t11-redis5.log`确为`BusinessResultDurableTransportTest`真实Redis3/3，但覆盖的是源Task四承载和冻结扩展重启回读。原RV-T11要求根shadow/capture持久后重建恢复器，经真正根执行入口续跑一次，并核对最终记录；此范围尚未验证。应登记为“源Task子项通过，根续跑及capture恢复OPEN”，不要把重命名后的子项当整行关闭。

### 6.4 下一包顺序

1. 先补RV-F01真实流/非流路径RED并修复，将RV-T03执行侧竞争同时做实：完整admission成功只表明过了检查，不自动阻止同一许可重入、旧执行暂停后的继续执行或跨实例重复执行。
2. 同包落地RV-T12两阶段：执行完成、可靠事实持久提交、COMPLETED与shadow清理各故障位分别注入；未持久结算时保留重试依据。原Agent结果应用Span及唯一freeze/appendOnce仍在本门。
3. 在同一真实Redis重启夹具中补根续跑、Task capture与原确认跨输入恢复，继续hosted OTel-off组合；这些通过后再receiver-first/Task6/7。
4. 更新00首部与现行表、总控、设计及看板：00首部仍为此前778且“没有lease”的历史文本，不能仅末尾追加新进展。794回归记录为当前模块基线，原94仍77/3/13/1。

本复审没有修改四棵生产源码、测试源码或制品；只复跑tmp独立探针并追加本报告。

## 7. Runtime 34531ffc 复审：前进有效，但新增CAS缺陷，T12不能归为等待Core

### 7.1 本轮认可的证据边界

- 已核`1da0d2fb`将`continuationAdmission`转交到resume builder，且恢复器从已验证batch的完成成员构造`runtime.remoteToolResults`；补正了§6.2指出的实际漏接。生产恢复器生成请求再走query/stream的用例是正确方向，不再用测试手塞结果绕开builder。
- `runtime-fresh-full-rv4.log`确有797 tests、0 failure/error、4 skipped、BUILD SUCCESS；保留该模块回归结果，不将其当作分布式安全或正式94签收。
- `ResumeContinuationRedisRestartTest`确实停/启真实Redis并重建store和恢复器，且经公开orchestrator执行一次；这比只验源Task四承载有实质进展。
- 该重启用例的AgentHandler是mock，capture的registry/claimed/frozen/accumulator均为空，只断言snapshot Map原样到达handler。它尚不能证明受信工厂恢复非空历史、原确认跨输入、真实Agent执行及Tool Span。准确登记为“根shadow及空capture传输子项通过”，其余子项保持OPEN。

### 7.2 RV-F08（P1）：短锁替换原子CAS会覆盖并发写入

位置：消费Runtime `RedisTaskStore.compareAndSet/compareAndDelete`。`34531ffc`将原Redis原子脚本替换为SETNX短锁、Java语义比较、SETEX/DEL。普通`save/delete`不取该锁，因此读与写之间仍允许其他正常写入；条件写/删会作用于已经改变的Task。另有SETNX与EXPIRE分离导致死锁窗口、固定owner及无条件DEL误删接管锁、租约到期旧持有者仍能写的窗口。锁键与Task共前缀也应纳入扫描负控。

本次tmp诊断使用两个**真实RedisTaskStore实例**及可控Redis client替身，只安排命令交错，不改源码。在A读取旧Task后、A返回GET前让B正常save COMPLETED，结果如下：

```text
CONCURRENT_SAVE_STATE=TASK_STATE_COMPLETED
CAS_RETURNED=true
FINAL_STATE=TASK_STATE_WORKING
CONCURRENT_COMPLETION_PRESERVED=false
DEFECT_REPRODUCED=true
```

探针：`tmp/test/jiuwen-task5-review-1023/RedisCasReviewProbe.java`、`run-cas-probe.ps1`，日志`redis-cas-review.log`。exit0仅表示成功复现缺陷，不是产品通过；本次不启真实Redis、不动共享库。

修法建议：语义比较可以保留在客户端，但最终写/删必须由Redis原子地比较**刚读取的原始字节**并更新/删除，或使用等效版本/事务机制。不得把expected重序列化的字节当作已读取的原文；不得只加长锁、重试或进程内synchronized。索引、TTL和删除目标的一致性同时验证。补真实Redis双store的CAS对save/delete、CAS对CAS、条件删除对更新，以及JSON round-trip等价正控；原重启与源四承载一并回归。

### 7.3 RV-T03仍只是重查窗口，不等于执行侧原子围栏

`revalidateContinuation`最终仍只是`TaskStore.get`后的身份比较；其返回与`agentHandler.query/streamQuery`之间存在可暂停窗口。旧owner通过最后检查后暂停，新owner租约接管，然后旧owner继续，不能由“再查一次”排除。已有旧owner在重查前失效的负控有效，但不能泛化为执行至多一次。

下一步必须在**最后一次检查之后、真正执行之前**用barrier插入暂停，并测跨实例和stream。执行准入需有持久、原子的执行认领/围栏策略；对已经开始或无法证明未开始的执行，保持原保守合同：不因租约到期自动重跑，ABANDONED保留claim，待明确裁决。若引入新的自动重执行语义或承诺外部工具exactly-once，属于合同扩展，先审，不以循环检查代替设计。

### 7.4 RV-T12归属补正：现有可靠结算在solution/P161，不是Core缺API外部门

已提交树实际具备：

- Runtime中立`ServeInputBoundary.finish(ServeRootResult)`；`RootInputInvocation`及`DeferredSettlement`负责唯一根仲裁。
- solution的`InputTurnBoundaryFactory.Boundary.finish`冻结`FrozenInputSettlement`，再调用既有`SessionEventOutbox.appendOnce(frozen)`。

缺口是**Runtime能恢复地观察持久结算确认**，不是Core需要新增freeze/appendOnce。当前RootInputInvocation在调用finish前置finished，捕获持久化异常后只记诊断；coordinator的completeResume及终态parent清理路径也未以可靠提交确认作前提。不能把根返回或parent终态等同于事实持久化。

沿既有owner和可靠事件通道细化中立durable-ack/receipt及待结算恢复合同：执行结果/稳定结算身份先可恢复冻结，持久appendOnce成功才允许结算已提交及清shadow；ACK丢失按同一冻结身份重试提交，不重跑银行工具。具体DTO和故障位写回原消费合同/测试件后实施。不能让Runtime依赖具体Outbox实现、再建第二个Outbox、用Span成功代持久确认，或扩大原Core结果保留包。新增合同选择仍按原设计审批规则处理。

至少覆盖：执行完成但冻结未持久、冻结后append前、append成功但ACK丢失、确认后COMPLETED前、COMPLETED后删除前、旧owner迟到；恢复后原owner唯一、事件同ID同内容幂等/异内容冲突、未登记新能力UNKNOWN零新增。TaskStore与可靠Outbox跨存储，不宣称不存在的跨库原子事务。

### 7.5 离正式16案的距离与执行口径

本次用`jiuwen_bank_case_ledger_count.py --expect-total 94`复算：77 PASS、3 FAIL、13 NOT_RUN、1 SKIP。近期修复没有关闭这16行，但签名/源Task持久化、实际恢复请求、根shadow重启子项等前置成果保留，不从头重做。

| 正式范围 | 数量 | 当前剩余主链 |
|---|---:|---|
| SCT-03/04/05/06、EVT-06 | 5 | 本节可靠性整改、受信业务投影→原根唯一结算→receiver/事实/API/Replay→原生成功/失败/确认取消；SCT-03还需指标子门，SCT-05真实拒办和分类源不能由取消代签 |
| GRF-01/05/07/10、SCT-13 | 5 | 独立Workflow真实业务模式、原生图导出/执行/归档回读；大定义执行边界样本仅签GRF-07，不代其他四案 |
| CAR-11、EVT-10/12、SCT-08/14、FE-11 | 6 | 原载体升级、Span/Meter双跑、思考回放、可信卡片漏斗、8080双栈同数据UI差分；均需实际实现与原生证据 |

16是用例行数，不是16个等量代码缺陷；当前仍不是“仅再跑一轮”阶段。SCT-05整行至少有明确业务来源条件；其余15行有既定本地实施路径，但不保证无条件通过，模型额度、原生服务/数据及完整判据必须满足。

后续按[1023分批下发指令](../../plans/Jiuwen-Java高码16案-审核后分批下发指令-1023.md)接续：可靠地基→业务纵向链→共用能力→独立Workflow→合并原生窗口→最终回归/审核。前两包先不反复打六SUT，不重跑33个模型案；源码稳定后统一clean冻结并实核运行制品。00首部仍有778和“没有lease”的旧文本，实施方须同步现行表及作废标记，不能只在末尾追加。

本批仅审核、tmp诊断和计划；未修改四棵生产源码、未构建安装或提交制品、未启停共享服务或数据库。

## 8. 包A三轮交付复审（Runtime 9caa0052，solution ea3518a56）

### 8.1 认可的增量与状态修正

已核报告涉及的Runtime `355937fe/464f5d09/5628bb90/69710560`及审核时额外已有的`9caa0052`，solution `ea3518a56`。没有回退或覆盖其提交。

- 原短锁已移除，缓存已读Task原文后交Lua比较，修复了**同store已观测快照**的旧CAS问题；该部分进展保留。但下述跨store兜底仍不安全，RV-F08只能记PARTIAL，不可整项关闭。
- 新增EXECUTING并禁止租约takeover是正确方向；但是同owner重复执行许可仍被放行，RV-T03只能记PARTIAL，不可由“不能takeover”推导“只能执行一次”。
- T11新增非空operation/attempt/confirmation/frozen/accumulator，经真实Redis重启抵达mock handler的证据有效。仍不是受信capture factory真实restore、原确认轨恢复执行或精确Tool Span的证明。这些单列NOT_RUN的做法保留。
- `runtime-fresh-full-rv7.log`实有801 tests、0F/0E、4 skipped及BUILD SUCCESS；该证据对应所记轮次，不自动覆盖后续`9caa0052`。新增生产提交之后需补受影响验证，最终冻结才做相关fresh总回归。
- T12“中立回执由既有appendOnce成功后生成”的方向正确，PARTIAL如实；无回执不声称持久，观测持久化失败不改成银行业务失败，也均符合原边界。

### 8.2 RV-F08仍OPEN（P1）：跨store兜底的两次GET使语义检查与Lua原文脱离

`RedisTaskStore.compareAndSet/compareAndDelete`在`observedRaw`没有expected时：第一次`readTask`读取并校验旧Task；之后第二次`readRaw`重新GET，再将第二份字节交给Lua。若普通save位于这两次读取之间，语义验证的是旧值，Lua比较的却是新值，因而仍能覆盖或删除更新。

本轮新增tmp探针`RvLatestReviewProbe.java`及`run-latest-probe.ps1`，使用两个真实RedisTaskStore及命令级可控client替身，精确模拟Lua当前原文比较。A从未读取expected，B在第一次读取之后save COMPLETED，A的第二次读取取到新字节：

```text
FOREIGN_CAS_ACCEPTED=true
FOREIGN_CAS_FINAL=TASK_STATE_WORKING
FOREIGN_DELETE_ACCEPTED=true
FOREIGN_DELETE_FINAL=ABSENT
```

日志在`tmp/test/jiuwen-task5-review-1023/rv-latest-review.log`。探针不启动Redis；它提供确定性交错证据，不代正式真实Redis回归。原测试覆盖的是已有cached snapshot后再save，未覆盖新加的跨store兜底两GET交错。

修正方法明确：兜底**只取一次raw**，从同一份raw解析Task并作语义校验，再把这份raw交Lua。若并发写发生，Lua必须拒绝旧raw。对CAS和delete同时修，并补跨store等价正控、两GET窗口对应的save交错负控、list派生快照/已读缓存路径、TTL/索引等原回归。不要再次引入短锁或把第二次新原文当作expected。

### 8.3 RV-F09（P1，属T03/T5-R6）：已有EXECUTING被当成第二次执行许可

`beginExecution`存在`current.state() == EXECUTING`直接返回true；`validateAdmission`也接受EXECUTING。两个协调器持有同一owner/attempt/admission时，只有第一个经过IN_FLIGHT→EXECUTING的CAS，第二个却沿直接true分支获得相同执行许可。

同一tmp探针对两个共享TaskStore的真实coordinator取得：

```text
EXECUTION_ADMISSION_FIRST=true
EXECUTION_ADMISSION_SECOND_COORDINATOR=true
```

这直接证明执行准入重复；不是宣称已运行两次真实银行工具。必须补公开query/stream真实Agent的barrier测试，第一执行暂停时重投同admission，断言Agent进入次数仍1；旧owner接管竞争与EXECUTING超时不重投也保留。状态查询可幂等返回“已执行中”，**执行许可不可因此重复发放**。

修法要区分持久记录状态、当前执行者的一次性许可和合法内部resume分段；不能无脑把所有EXECUTING改false后破坏正常内部链，也不能凭相同owner放行第二个请求。首次CAS胜者独占本次执行，重复投递只读状态/拒绝，不再进入Agent。该修正仍在既有至多一次准入合同内，不增加自动重执行语义。

### 8.4 T12不能只移completeResume：还缺的必需接线

1. **原轮身份和冻结内容必须可恢复。** 当前recoveryRequest仍设INTERNAL_CALLBACK，未持久化/恢复原boundary；solution Boundary新建时随机turn，frozen仅为实例字段。仅保存server-only receipt不跨进程，ACK丢失后若新建boundary会变eventId/时间/耗时。应持久恢复原producer/session/turn及治理后的冻结envelope或受控引用，profile/工厂从部署绑定，禁止从普通metadata恢复信任。原已结算WAITING输入不可被下一输入覆盖；等待下一输入仍是新turn。
2. **同步A2A DeferredSettlement包装器必须传递持久确认。** `RootInputInvocation.DeferredSettlement.wrap`只覆写void finish，继承的finishDurably只捕获pending并返回null；`accept`仍调delegate.finish且吞持久化异常。新回执会在这条原同步路径断开。必须在根仲裁接受之后，沿同一冻结结果回传真实durable receipt；不得在仲裁前把候选结果提前落可靠终态。
3. **所有清理/异常路径统一受结算门控制。** 不只normal completeResume，还包括stream finally的abort/release、异常、父Task final时的恢复清理、completeContinuation及重复/陈旧回调；不能其中一条仍绕过ACK删shadow。冻结未持久/append失败/ACK丢失时保存恢复依据，只补结算，不重跑已执行工具。
4. **回执归属与旧路径兼容。** eventId/sequence必须和当前可信冻结结果、原turn及continuation绑定，不能“任意非空回执就删shadow”；可以在受保护持久状态建立关联，不强制扩展已审两字段DTO。旧boundary默认返回null要保持旧路径兼容；只有显式启用新durable合同的路径受新门控制。不将旧请求全部卡住，也不靠伪造回执放行。
5. **失败状态与重试收敛。** 新增`inputSettlementFailed`是有用诊断，但不能代替待提交状态；当前finish提前置finished，失败后同对象不会再试。重启需同一冻结身份续投；成功后失败标记应不再掩盖有效回执。Append成功只说明本地可靠Outbox已提交，不意味着平台已接收，平台收件/事实对账仍属后续receiver门。

在上述连接设计落入原§16/消费合同及对应用例后，再按已授权审批边界连续实现。五故障位至少细分出“执行后尚未持久冻结”与“冻结后未append”，增加Deferred同步、stream、hosted OTel-off、旧默认null、错turn回执、迟到owner负控。中立SPI和既有可靠Outbox复用方向不变，不需要改Core结果保留包。

### 8.5 下一批短指令

按§8修正RV-F08两次GET及RV-F09重复执行许可，先RED→GREEN并补真实Redis/公开query与stream并发回归。保留已修cached原文、禁止EXECUTING接管及非空传输证据，不从头重做。随后按§8.4一次补齐T12原轮/冻结持久恢复、Deferred仲裁后回执、全部清理门及故障注入；原确认重启、真实恢复Tool Span、hosted OTel-off同包验证。无新合同选型不逐方法停问；源码稳定后再统一fresh/冻结，不预签94。正式账本仍按计数器实测，不把A包子测试算进16案关闭数。

本轮未改四棵生产源码、未安装/构建制品、未调用模型、未启停共享服务；只新增tmp诊断和审核记录。

## 9. efc1bd8e及包B基线复审：认可修补，区分旧接收基线与新投影能力

### 9.1 包A本轮修补

审核时Runtime HEAD为`efc1bd8e`，工作树干净；solution仍为`ea3518a56`。本节以源码、提交diff和当次日志为依据，未重新执行801项或原生业务。

- **F08具体缺陷修正成立。** CAS及条件delete的跨store兜底均先一次`readRaw`，从同一份原文解析并比较expected，再将该原文交Lua；§8两GET窗口已经移除。缓存已读原文路径保留，不再要求重写CAS。当前提交未新增该两GET交错的正式回归，应将§8探针的负控提升为正式测试，避免日后退回旧写法；已有缓存快照/真实Redis证据仍保留。
- **F09具体修法成立。** IN_FLIGHT→EXECUTING同次CAS写executionId，只有胜者请求持有server-only token；独立duplicate请求仅复制metadata而无token时不能进入。保留同一胜者的合法分段重入，不把重查/内部resume与新的执行投递混淆。
- **验证边界仍需明确。** 新增断言是在同一个coordinator上对另一个ServeRequest调用beginExecution，虽说明“第二协调器”，并未真建第二个coordinator，也没有公开query/stream中barrier证明Agent实际进入次数。已有token修法不推倒重做；在包A最终回归中补真实两coordinator、相反完成顺序、同admission公开入口重叠，精确Agent计数及token JSON/metadata/toString负控。相同对象合法重入不等于任意重投都可执行。
- `runtime-fresh-full-rv9.log`确有801 tests、0F/0E、4 skipped、BUILD SUCCESS；原完整模块回归成果认可，不以本节静态检查冒充重新跑过全量。

### 9.2 包B只能记“旧P161兼容基线绿”，不能写“新接收能力已就绪”

`b-receiver-baseline-online.log`确有三个测试类合计59 tests、0F/0E、0 skipped及BUILD SUCCESS，29个输入轮合同测试有效，但覆盖原P161的1.0/1.1、等待/结束与旧safeProjection，不覆盖本次消费合同的完整业务对象。

源码中`SessionEventIngestService.SAFE_PROJECTION_FIELDS`仍仅有旧`business_result_code`等标量，未找到新`business_result`接收和`BusinessResultProjectionValidator`，相应`SessionBusinessResultContractTest/QueryTest`也未形成。原实施计划Task6明确要求嵌套投影递归校验/治理/规范化，Task7要求受权API及原Replay消费。这两项不能由59条旧测试代签。

应准确登记：旧接收基线PASS，新业务投影receiver/API/UI **NOT_IMPLEMENTED或待施工**，整链NOT_RUN。这里的施工状态不增加正式94分母，也不是对页面缺数统一套用NOT_IMPLEMENTED；正式字段availability仍沿原分层。

### 9.3 T12依赖是整链准出门，不是所有B工作在技术上都不能做

T12未闭环时不签唯一根持久结算或整案PASS是正确的；但“若继续B只能绕确认或另建Outbox”是错误的二选一。现有源签名/Task接口可以测真实HTTP，receiver可用显式合同测试输入验证，查询/UI可基于已接收的受控事实测，均不需要另造结算。此类证据仅签模块能力，不能充当原生业务事实。

施工仍遵守用户已审顺序：先把源Task5/T12收口，再实施Task6/7生产。若另行批准提前并行Task6/7，可先关态开发并验证，不开放source新投影，最终部署仍receiver-first。本次审核不默许改变施工授权顺序；不因技术可解耦而擅自抢开后置生产任务。T12施工期间可完善Task6/7测试设计、RED及对账脚本，少跑重复旧基线，降低接链返工。

### 9.4 下一包整交付要求

不要再将包A写成“剩余回执接口”，也不要将包B写成“平台能力已齐只等源端”。下一包沿§8.4连续完成T12五项：原轮/冻结内容持久恢复、Deferred仲裁后回执、全部清理门、回执绑定/旧路径兼容、各故障位；同时补实际capture恢复/原确认/精确Tool Span/hosted OTel-off及上述两coordinator执行负控。原结算/Outbox owner及运行时取消合同不变。

T12通过后，按原Task6→7**真实实现**业务投影接收校验、事实/API、原Replay，不只再跑旧59条；最后一次成功纵切片，再补失败/确认取消/等待/恢复。源码稳定再冻结六包与原生窗口，不能把801/59当正式五案通过。正式94本轮仍未因模块修补改变。

本节仅审核与接续建议，未修改任何生产源码或共享运行环境。

## 10. 新receiver e2b7500复审：方案可施工，实现偏离已审wire合同

### 10.1 总体判断

已核消费platform `e2b7500`（工作树干净）、新validator及4个单测、SessionEventIngestService改动、现有SafeProjectionMasking/SessionEnvelopeCanonicalizer，以及已审79消费合同§7与Task6/7计划。原总体方案与后续实施路径可落地，**本轮新增receiver不能签“模块能力PASS”**：正确wire被拒、错误对象被放行，属于实现与测试偏离现有合同，不需要另改总体架构或放宽合同。

认可的进展：已有真正生产改动，已限制外层1.1、未知顶层字段及部分结构超限，旧分支回归保留；未开启source及未签整案的边界正确。validator 4/4及旧P161 59/59并不证明新增合同完整通过。本次只在tmp编译原validator源码并调用，未改任何生产源码、未安装制品、未调用模型或启停共享服务。

### 10.2 BR-R01（P1）：把内部DTO当成可靠事件wire合同

79§7.1/§7.2明确规定：

- `safe_projection.business_result`内部包含`schema_version="1"`、scope、受控summary及operations。
- 操作字段使用operation_id、tool_call_id、tool_name、result_code、code_source、receipt_kind等snake_case。
- 可得性用**并列标量**`business_result_state/business_result_reason`，不在business_result里重复放state/reason；旧1.1无新能力对象仍保持原规则。

实现TOP却不允许schema_version，要求对象内state，用camelCase操作字段；接收白名单也没有加入合同要求的两个并列标量。不是“名称差一点”，而是合法源wire与receiver无法互通。Java内部DTO/API可使用camelCase，但源冻结序列化到可靠事件时须有明确、测试过的wire映射；不能为兼容这份错误实现悄悄同时接受两套别名。

### 10.3 BR-R02（P1）：错误的完整性/部分结果语义

- AVAILABLE只检查scope非null及某条codeSource非null，未强制operation_id、tool_call_id、tool_name、正整数attempt、outcome、result_code等完整性，未校验summary/outcome/code_source/receipt_kind枚举及组合，甚至可用只含虚构codeSource的操作。
- attempt/confirmationWaitMs只要求Number，未阻断负数、小数、溢出和非有限值；operation与attempt组合也未去重/冲突校验。必须保留合法0余额与合法long等待范围，不能一刀切拒绝0或缩为int。
- WAITING_SOURCE强制operations为空，反而拒绝合同允许的**已验证部分结果**；多操作部分缺源不等于已验证成功/失败条目都要丢。无任何可信条目时省略business_result对象，用外层state/reason说明缺源，不构造空数组成功。
- 不要求平台从数组尾部重算最终业务结论。最终操作/summary由原source可信恢复关系冻结，receiver验证其合同一致性；原根状态也不由平台按summary推导。

### 10.4 BR-R03（P1）：嵌套receipt开启后未落实写前治理

receipt目前允许任意键及嵌套结构，账户/收款人等合同禁止字段能过validator；Number分支直接接受NaN/Infinity。合同只批准余额balance/currency，以及演示资金工具amount/currency与transferId/purchaseId；失败/取消不得附交易成功回执。只限制深度/节点数不能代替字段白名单和有限数校验。

现有SafeProjectionMasking只处理safe_projection第一层字符串/数值，对nested Map原样保留。因此新business_result一旦通过validator，嵌套敏感字符串/键没有得到递归治理。当前校验入口还丢弃validator返回的canonical copy，实际存储依然来自原request；“返回canonical Map”并不意味着写入的是受治理快照。

现有SessionEnvelopeCanonicalizer也只归一第一层Number，未实现新对象的递归十进制规范化。对象键顺序的Map比较可能已自然等价，不能因此假定嵌套1与1.0、负零等都同一规范形态；须以完整嵌套规范化/事实幂等测试作证。合法字符串原值中需要遮罩的内容与禁止字段分别按原治理规则处理，不扩大成任意nested JSON。

### 10.5 BR-R04（P2）：容量合同被替换成另一组常量

合同最多16条操作尝试、业务对象UTF-8最多24KiB、新能力单事件64KiB及原批次100条/1MiB；operation/toolCall标识最多128、code/tool_name最多64。实现改成20条、通用字符串512，没有对象/事件字节数门。depth4、receipt nodes256等可作为解析防御补充，但不能替代已审批的精确上限，也不能默默收紧旧无投影事件分支。

补16/17条、24KiB/64KiB边界及多字节中文、批量中一条超大、各字段长度和数量/容量拒收UNKNOWN零增负控；不以“超过21才拒绝”的现有测试定义新合同。

### 10.6 定向复现证据与测试缺口

tmp诊断`BusinessResultReceiverReviewProbe.java`调用**未修改的生产validator**，由`run-business-result-probe.ps1`编译进tmp独立目录，无Maven/install/服务依赖。原始输出保存在`tmp/test/jiuwen-task5-review-1023/business-result-receiver-review.log`：

```text
APPROVED_WIRE_ACCEPTED=false
INCOMPLETE_WITH_INVENTED_SOURCE_ACCEPTED=true
SEVENTEEN_OPERATIONS_ACCEPTED=true
NEGATIVE_FRACTIONAL_ATTEMPT_ACCEPTED=true
UNAPPROVED_RECEIPT_FIELDS_ACCEPTED=true
NONFINITE_RECEIPT_NUMBER_ACCEPTED=true
RECEIVER_CONTRACT_DEFECTS_REPRODUCED=true
```

最后的true/退出0表示**成功复现缺陷**，不是产品PASS；本次尚未执行HTTP/真实数据库摄入，不把validator接受NaN等同于HTTP JSON解析器也接受NaN。字段白名单、有限数和脱敏风险有源码及类级证据，仍需正式入口用例验证在物化前被阻断。

现有4条测试以错误内部对象为正控、以21条为超限，因此GREEN不足为receiver合同签收。应从79已审wire例子建立共用金样本，source serializer/receiver/Fact重读/API按同一个样本对账；不是让用例照抄当前实现。新增实际SessionBusinessResultContractTest覆盖状态/部分结果、递归治理、数值/容量、重复/冲突、重启、登记及ACL，旧59条另作兼容回归。

### 10.7 后续方案可执行顺序（无需重做总体设计）

1. **先补正已引入的receiver并关住新source。** 按BR-R01～04修wire、完整性和治理/容量，保留旧1.0、旧1.1、Header取消行为。将本探针提升为正式RED，修正后跑validator+真实摄入/重读/幂等/UNKNOWN零新增及旧59条，达到“receiver真实可接收批准样本”。不新增第二条事实链，不要求平台重做源A2A验签。
2. **T12仍是唯一根结算准出门，按§8.4一次落地。** 原turn及治理后的冻结envelope或受控引用可持久恢复；Deferred同步路径在原仲裁接受后回传durable receipt；normal/stream abort/parent-final等全部清理门一致；回执与冻结结果、原turn/continuation绑定，ACK丢失按同eventId/内容重试appendOnce；旧默认null路径兼容。执行完成但结果尚未首次持久冻结时无法凭空重建：不能承诺首次durable前零丢失，无法证明未执行就保留claim/受控不确定状态，不能自动重跑银行工具。
3. **沿原Task7接API/UI，再开启最终纵切片。** 在receiver和T12门通过后，原SessionService/normalizer/Replay消费Fact中的businessResult及可得性，显示DEMO、码来源、分操作与确认/等待，重启/重建可复现，复合身份/ACL不变。受控模块输入只签模块覆盖；最终用原Jiuwen UI+原服务验证余额成功、真实失败、确认取消、等待与恢复，Outbox/Fact/API/DOM同身份对账。

当前工作是“有完整方案但实施未按合同做齐”，不应再归为“还需要另一份总体方案”或“等外部Core提供能力”。每包连续实现/定向验证/本地提交，稳定后一次相关fresh与制品冻结；不逐方法停问、反复跑33模型案或只重复旧59条。重大合同/安全语义选择才停审，不能靠改79来追认这份validator。

### 10.8 给AI-3的接续短指令

先读本审核§10，撤“嵌套business_result模块PASS”，保留实现但按已审79§7修正：wire的schema_version/snake_case、外层state/reason、16条与字节容量、完整操作及部分可信结果、receipt白名单/有限数、递归写前治理与规范化。先用合同金样本和本次复现补正式RED，再做真实摄入/Fact重读/幂等409/UNKNOWN零新增及旧兼容回归；source保持关闭。随后按§8.4连续完成T12全恢复/Deferred回执/清理门/故障位，再接Task7 API与原Replay及原生五态纵切片。沿原owner/私有仓，不重造Outbox、不改94判据、不把错误实现反写成新合同。

本审核及诊断没有修改四棵生产树；后续实现及最终PASS仍由届时实际证据决定。

## 11. receiver 6320db0/4942eb8复审：保留修正，失败/取消与数值幂等仍未过合同

### 11.1 已核实的进展与证据边界

审核时消费platform HEAD为`4942eb8`，工作树干净。本次核对`6320db0`生产改动和`4942eb8`的5条service/JPA测试；`br10-full3.log`确有66 tests、0F/0E、BUILD SUCCESS，`br10-ingest2.log`确有5 tests、0F/0E、BUILD SUCCESS。本次没有重跑这些批次。

- schema_version精确1、snake_case操作、外层state/reason，及完整身份/attempt正整数/组合去重已修；前序camelCase和负小数等已定位缺陷不从头再做。
- 16条上限、ID/code/tool_name长度门、receipt禁止额外字段/NaN/Infinity、递归字符串值遮罩均有实际代码；认可这些修补范围。
- 5条新用例确实调用真实SessionEventIngestService并使用JPA仓库，不是只有validator；余额与部分投影落Fact、异值EVENT_CONFLICT、不合法对象不建Inbox/Fact/Session，均是有效子证据。
- “EVENT_CONFLICT服务结果”不等于“HTTP409已实测”；测试为DataJpaTest，在同一上下文/事务里读回，未覆盖重启或HTTP摄入鉴权/ACL。实施报告明确保留这些NOT_RUN应继续保持。
- 66包含旧59和新validator7，5条service另批；不要再次累计7+66为73个不同测试，也不合入正式94。

### 11.2 BR-R02仍PARTIAL（P1）：关键code_source白名单与既有合同相反

新validator只允许`TOOL_STATUS`和`DEMO`。79消费合同§3的真实工具失败、真实远端失败、确认取消分别要求`TOOL_CODE`、`REMOTE_ERROR_CODE`、`CONFIRMATION_STATUS`，这三类合法对象全部被拒；`DEMO`是本期scope/演示标记，不是获批code_source，却被允许。只用余额成功作正控导致7+5绿，不能据此签完整性/部分结果整门PASS。

应复用已审来源枚举并验证outcome/code/source/receipt组合，给真实工具失败、远端失败、业务取消和已验证部分结果建立同级金样本。不能为了让新test绿把真实失败改成TOOL_STATUS，不能把确认取消改运行时SESSION_CANCELLED，也不能改合同批准DEMO为来源。原有已登记owner/摄入鉴权不变，接收端不另从回答正文推断。

### 11.3 BR-R03仍PARTIAL（P1）：business_result恰好绕过新增递归数值规范化

`SessionEnvelopeCanonicalizer.projection`对一般字段调用normalize，但business_result分支只调用validator.validate后直接返回；validator的receipt.finite又原样返回Number。因此业务对象里的Integer100与Double100.0仍不相等，BigDecimal100与100.0也未规范化。普通顶层数值的旧幂等用例不覆盖这个分支，可能把同eventId同义数值重投误判异内容。

修正应统一经过有限数/精度边界验证后的递归十进制规范化，并在实际持久化及incoming/stored envelope两边使用一致规则。对象键排序、数组保序、数字语义同值与真实内容变化必须分开测；不允许通过把全部业务值转成字符串或忽略整个对象解决冲突。

同时，`finite`用不含指数的字符串正则校验Number.toString，合法有限十进制科学计数法（例如Java double的1e-7）会被拒；这是数值表示问题，不是NaN。按合同保留精度及合法数值范围，必要的scale/precision/容量限制须受控，不能无限展开指数，也不能将科学计数法一概当非十进制。

### 11.4 BR-R04只能记已实现部分门（P2）：检查的不是完整事件字节数

SessionEventIngestService用`writeValueAsBytes(request.safeProjection())`与MAX_EVENT_BYTES比较；合同64KiB限制的是**完整新能力事件**，含schema/eventId/producer/session/turn及其余envelope，不是单独safe_projection。即使当前字段上限组合使部分阈值难以抵达，也不能把投影大小当事件大小签门。

24KiB对象门已有实现，16/17条也已有断言；精确24KiB/64KiB边界尚未测，应继续OPEN，不能因常量存在就写通过。选用合法字段、多字节UTF-8及真实完整序列化输入；若更早的合法字段限制使某个接受边界不可达，记录该可达性证明，并验证外层事件超限被正确拒绝，不通过添加非法receipt键来“测试字节门”。旧无新投影分支不追溯收紧，原批次1MiB门同时保留。

### 11.5 本次定向复现

新增tmp `BusinessResultReceiverSecondReviewProbe.java`及`run-business-result-second-probe.ps1`，直接编译未修改的当前validator，只使用已有私有仓Jackson依赖；未执行Maven/install、未启服务/数据库/模型。输出位于`tmp/test/jiuwen-task5-review-1023/business-result-second-review.log`：

```text
APPROVED_TOOL_CODE_ACCEPTED=false
APPROVED_REMOTE_ERROR_CODE_ACCEPTED=false
APPROVED_CONFIRMATION_STATUS_ACCEPTED=false
UNAPPROVED_DEMO_CODE_SOURCE_ACCEPTED=true
CANONICAL_NUMERIC_EQUIVALENCE=false
FINITE_DECIMAL_EXPONENT_ACCEPTED=false
SECOND_REVIEW_GAPS_REPRODUCED=true
```

这是receiver类级合同缺口的确定性证据；数值false显示当前返回对象不具备同义规范形态，HTTP409误判及重启表现仍须真实入口证明，不把探针当成已经跑过HTTP/原生整案。

### 11.6 下一包可执行交付（不要再只补一轮余额样本）

1. 先在同一包补BR-R02来源/组合与BR-R03数值规范化、BR-R04完整事件容量；旧wire/字段/16条/字符串遮罩修补保留。合同金样本一次包括余额成功、工具失败、远端失败、确认取消和部分缺源，不只正向余额；逐项断言来源、DEMO、尝试/恢复与回执。
2. 合批跑真实HTTP摄入：合法对象→Inbox/Fact；数值/嵌套键重排同ID幂等、真实业务值改变HTTP409；文件H2关闭重开后同义重投/事实守恒；新对象登记/身份/ACL、拒收/隔离UNKNOWN零增、旧1.0/旧1.1及Header取消兼容。分清机器摄入认证与用户查询ACL，不能用注册producer测试代查询权限。新source继续关闭。
3. receiver门形成完整证据后按原T12队列实现原turn/冻结内容恢复、Deferred回执、全部清理门和故障注入，而不是继续把T12只列NOT_RUN。随后Task7 API/Replay及原生五态对账不变。已有5条service结果可复用，不再为每个修补重复801或旧59；相关层定向结束后统一fresh/制品冻结。

以上仍是既有合同的补错和原准出门，不新增大功能选型、不改94分母。当前BR-R01修正认可；BR-R02/03/04应保留未满足子门，receiver整体不签PASS。正式原案状态以实际计数器和原生证据为准。

本次只新增审核/提示词及tmp诊断，不修改任何生产源码或共享运行环境。

## 12. 推进缓慢复核：T12关键路径被持续后排，H2无已证实外部阻塞

### 12.1 实际证据

本轮针对用户指定的T12/H2停滞审核，未做全会话工具故障调查，也未取得AI-3完整执行轨迹，不能量化全部耗时或断言模型内部原因。

- platform最近提交`b751624`、`26b4d1b`、`750c8eb`分别是receiver补正及其容量/Controller/登记测试；Runtime仍是`efc1bd8e`、solution仍是`ea3518a56`。因此不是“T12实现反复失败”，而是尚未出现T12主体新的生产增量。
- Runtime `RootInputInvocation.java:50–72`的DeferredSettlement仍只有void接纳，`accept`调delegate.finish；orchestrator的completeResume仍早于input.finish；coordinator恢复仍INTERNAL_CALLBACK。已审清单中的原轮/冻结恢复、durable确认后的统一清理门确未接线。
- 原receiver三个已定位缺陷已在`b751624`修正：来源白名单包含TOOL_CODE等，业务对象进入normalize，64KiB检查完整request。`br11-tests.log`18/18及`br11-http-acl.log`15/15均有BUILD SUCCESS，保留修补，不在本轮另起receiver查缺循环。
- 文件H2已有复用入口：platform测试`SchemaSeedPreservationTest.java:78`、`Local46MigrationAcceptanceTest.java:29`有owned文件库，`SessionLegacySchemaRecoveryTest.java:51`、`SecurityBootstrapInitializerTest.java:392`有程序化应用上下文启动。不能说无需集成工作，但没有证据需要真实模型、六SUT、原生UI或外部DB才可做H2重开验证。

### 12.2 原因判断（区分难度与未排上施工）

1. **T12有真实的中高实现难度。** 它涉及原turn/受治理冻结内容恢复、仲裁后唯一持久确认、TaskStore与既有Outbox跨存储顺序，以及崩溃时不重跑银行工具；不能用移动一次方法调用代替。它不依赖Core新增引擎或模型额度，也不能无限作为外部门。
2. **H2重开主要是集成夹具工作，不是同等难度的架构项。** 需真正HTTP、owned文件库、关闭连接池/上下文后重开，并保留事实/幂等断言；不是单测改注解即完成，但现有代码足以复用，当前没有具体技术失败证据。
3. **任务一直按容易形成GREEN的小子项拆交付。** 余额validator→service→mock Controller几轮均有效，却每轮只完成下一小段，最终纵向门没有共同的可执行准出测试，T12始终挂在“下一步”。这属于由提交/报告可观察的执行切分问题，不据此猜测实施者心理或模型能力。
4. **审核调度也应纠偏。** 本报告§10.7和§11.6及此前下发词多次写“receiver门全通过后再T12”，把原本可独立开发的T12串行挂在接收侧最后一项补测后。这种排序对已发现安全缺陷的修补有合理性，但不应扩大成“任何receiver验收未全完都不能开发T12”。本审核建议撤销这种开发等待，不放松最终发布/签收门。
5. **T12设计仍需一次性补到接口级。** 现§16有回执签名及原则，但原boundary snapshot/restore的中立SPI、受保护持久形状、恢复责任及逐路径状态表还未具体落定。这是已审范围内应优先细化并随实现验证的施工细节，不需要再出一套总体方案；若触及新自动重执行/安全选型，集中一次提问。

### 12.3 建议调度（待用户下发后实施，不由本审核自动开工）

- **开发解耦，发布门不变。** 新source继续关闭；receiver真实HTTP/H2与T12实现不互作开发前置。两条工作线可由同一执行者交替推进，Maven仍串行，不要求再加AI或对同仓并行构建。
- **H2最小整案：** owned文件库与实际HTTP启动→接收批准样本→完整关闭应用/连接池→同一文件新上下文启动→Fact原文/身份/条数守恒→同义重投幂等与异值HTTP409。不得mock service、换成另一份内存库或仅重建EntityManager冒充重启；原有安全夹具复用。
- **T12第一个可验增量必须是真正持久纵切：** 固定原turn身份→治理后的冻结结果写持久恢复依据→同eventId由既有Outbox appendOnce取得回执→匹配后标完成/清shadow。至少先实证append成功ACK丢失后重建恢复器，仅补提交/收尾、工具调用次数不增加。只改接口或返回receipt不算本交付。
- **随后同包扩面：** Deferred同步仲裁、stream、hosted OTel-off、parent-final/abort各路径、原确认及精确Tool Span、其余故障位，按既有合同补齐；完成后接API/Replay，不把最小纵切冒作整门。
- **提交与验证粒度：** 子步骤可小提交，但给用户的交付按上述可运行纵切片；先定向RED/GREEN，源码稳定后相关fresh一次，不每个getter重复801/旧59或全模型33例。没有纵切片或明确失败证据时，不再只报告“本轮N条绿、T12下一轮”。

### 12.4 短指令

停止把receiver剩余补测作为T12开发前置，保留已修来源/数值/容量和source关闭门。按本审核§12交付两个真实纵切：owned文件H2的HTTP写入—关闭—重开—幂等/409；以及T12原turn/冻结持久恢复—原Outbox回执—确认后清理，实证ACK丢失重启不重跑工具。T12缺的snapshot/restore签名与状态表先在原设计一次细化并连续实现，重大语义选择集中问一次。随后同包扩到Deferred/stream/hosted和其余故障位，不再仅交零散绿测或重列下一步；最终旧兼容、UNKNOWN/ACL及正式94判据不变。

本节是审核与调度建议，不新增生产实现、不更改原协议/业务判据，也未启停服务或运行额外回归。
