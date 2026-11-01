# R34接续三轮实施审核与补门（R36）

日期：2026-10-28。审核对象仅为新增三轮：A04撤回、CF08测试改造、CF07测试改造；与R35原三批专项分账。本次核源码、提交、已有XML及依赖字节，不改生产、不构建安装、不操作服务或业务库。原报告的测试结果是被审证据，不是本审核重新跑出的fresh结果。

## 1. 逐轮裁决

| 轮次 | 可以保留的进展 | 不接受的扩大结论 | 当前判定 |
|---|---|---|---|
| A04：c7d6c16b2、fa884eec7、514c89d | 撤回4188对应用/properties的显式默认true，方向符合79§11.3；已有Ext同实例配置测试10、profile测试6及新测试3均有零失败XML | 反射调用Bean方法不等于真实Spring组合根；profile非null不证明intent_match注册；“直接入口需要另建变体才可启用”不符合现有BPP分支 | 撤回源码有效，真实组合根验收PARTIAL，A04补门OPEN |
| CF08：68310fc、5f46138 | 移除测试里按marker伪造成功回执/BODY_REPLAY，纠正了错误成功语义 | 在test main调用query之前读文件并退出，不能证明生产保有执行claim或拒绝恢复 | 测试预检有效，CF08生产门OPEN |
| CF07：f1f3446、6d09aa5 | 增加崩溃后普通resume的风险探针；统一测试预检，不再在test伪造成功重放 | 仍未驱动真实持久执行许可、过lease与恢复扫描；旧recover标签路径仍在；包装器BODY_ENTER不等于资金body已进入，更不是双花实证 | 风险诊断有用，CF07生产门OPEN |

**正式94逐行复算：85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP**。两FAIL仍是SCT05、SCT06；SCT04保留原R32 PASS，新Runtime候选影响回归未被本批补齐。新增子门不增加分母。

## 2. 发现及定位

### R36-01（P1）：HOLD仍是测试主程序的旁路

`BankConfirmationRecoveryProcess.java:273-280`位于`src/test`：只要counter已有BODY_ENTER便手写bodyEnters=0、sideEffectCommits=0、bodyReplays=0，写JSON后return 5。真实`query(runtime, options, answer)`在285行，根本未调用。这证明测试预检阻止了测试自身继续，不能证明生产恢复会拦截。同一生产路径没有接入这段保护，换普通调用者就绕过；不能将其描述成“CF07/08修复完成”。

修法：测试代码仅提供故障注入、计数、独立oracle；恢复决策必须由真实生产组件给出。先用原轨联合夹具驱动当前Runtime已有的`beginExecution`、continuation和恢复扫描；定位其是否覆盖实际工具body。只有证实生产缺口后，才按79§11.8独立设计生产执行保护；不再把判断复制到测试main。对无提交查询能力的歧义状态保claim待裁决，不伪造完成/成功/取消。

### R36-02（P1）：checkpoint pending被误称执行claim，旧recover分支未退役

`interruptionPending`在492-500行只读Core的`__react_agent_interruption__`，不读取执行owner、executionId、lease、continuation状态。244-258行的recover分支仍只是读pending和counter输出`CLAIM_HELD_PENDING_VERDICT`；`crashAfterBodyKeepsTheClaimPendingAndNeverReruns`仍在240行调用它。因此“旧旁路退役”“真实恢复扫描已补齐”与源码不符。

现有Runtime提供真正入口：`RemoteInvocationBatchCoordinator.beginExecution:1495-1518`持久状态CAS及一次性executionId，`recoverResumeContinuations:1591`扫描，`recoverResumeContinuation:1665-1669`处理EXECUTING过保留窗并保ABANDONED。它们不是本测试实际证明过的资金许可，不能由checkpoint pending代替。下一门必须将真实执行与该许可的归属关系量清；不先假定Core缺少所有许可，也不先假定Runtime已有许可即可覆盖叶端资金工具。

### R36-03（P1）：A04组合根测试范围不足，新增解释反而偏离原设计

`IntentAgentCompositionRootProfileTest.java:36-47`反射new应用并调用Bean方法，没有启动自动配置；56-66行仅断profile非null，既未启动Handler，也未断言工具注册/调用。可作构造前默认值钉，不能证明真实部署保持LEGACY或intent初始化不变。

真实BPP在`OtelAgentHandlerDecorationAutoConfiguration.java:81-85`对原Ext实例执行`applyDefaultObservationProfile(observationProfile())`并返回同一bean；73-76行读取部署开关，默认false。已有10例装配测试证明受信开关可给未显式配置的Ext补true，不重包、不需新增adapter变体。构造前LEGACY与Spring后处理后的有效策略是两个时点；显式false/LEGACY/null仍优先。A04撤回保留，补真实银行Bean经过该后处理器的开/关对照与实际intent_match执行；不恢复4188或535。

### R36-04（P1）：崩溃点和计数不能支持“真实资金重入/双花已修”

`BankConfirmationRecoveryProcess.java:370-377`先在计数包装器写BODY_ENTER并halt，**真正的BankTools.transfer().invoke在381行**。因此crash-after-body实际为“包装器已进入、原工具调用前”，不是原资金body已执行。385行SIDE_EFFECT_COMMIT也只是工具返回后的测试标记，本身不是银行交易提交查询。无原始第一笔已提交副作用证据，不得称“双花实锤”。原探针最多证明可再次进入包装器/重放工具调用的风险。

counter只含类型、时间、序号；273行按全文件任意BODY_ENTER拦所有resume，未绑定operation/attempt/session，也先于decision分流。零执行字段直接写常数；已有HOLD用例没有独立核崩前/后总计数与原claim字节。`Files.writeString(APPEND)`未提供跨进程CAS/事务或显式force证据，不能作为生产持久执行许可。补测须覆盖跨operation不误拦、重复/取消输入不清歧义claim、存储失败时不执行、同op双owner仅一许可。测进程硬崩与测断电持久性也应分清。

### R36-05（P2）：报告数字与实际执行层级不符，且Runtime依赖仍旧

当前business-result的21份XML合计**145总数、0失败、0错误、4跳过，141实际执行**。进程类9例全部执行且零失败，这一点接受；不能写成145全部通过。三例`BankConfirmationShadowRestartTest`均因缺`feat037.redis.executable`跳过，一例HTTP纵切片因缺`bank.business-result.vertical.enabled`跳过；没有本轮真实Redis/HTTP复证。144的历史轮不从现存145报告反推。

该报告记录的classpath指向私仓app jar，当前摘要`9e49e263…`；Coordinator字节摘要`157081d2…`，含旧`sameGeneration`，不含9c14的`sameBatchInputIdentity`。Runtime target对应class是`a1b988f3…`且方法相反。这直接证明当前依赖与已测试源码不一致，符合前次“9c14未install”的交接边界；不是本审核认定所有字节差异都属行为缺陷。现有报告只能作为其自身旧依赖下的测试证据，不能给新Runtime联合恢复背书。

本审核仅读取现存XML，未声称重跑或验证其实际Maven退出码；selected summary保存报告SHA和跳过原因。

### R36-06（P2）：三轮记录未同步现行总表/索引，测试章节重号

新测试章节17/18/19与原R34补门、R35计划、R34 Runtime执行补记冲突，导致“测试§18/§19”可指向不同证据；79§11.12又把直接入口LEGACY解释成部署结论，00和首节遗留表仍停A04未执行。上下文交接会再次读错。本审核统一：保留原§17/18/19；三轮历史记录改为§20/21/22；本次补门为§23，设计权威为79§11.13。本次同时同步00§1/2/3/6及计划、总表，不删除旧记录。

## 3. 接续方案与补测（先记录后实施）

顺序调整：**A04真实组合根补证 → 无测试HOLD旁路的生产许可/实际body目标RED → 如有缺口先设计生产保护 → 同pending联合恢复 → 一次fresh和固定候选原生验收**。不要直接进入大型原生窗口，以组件拼绿再次重签SCT06；不要每加一条日志就重打六包。

| 门 | 测试与判据 | 初始状态 |
|---|---|---|
| R36-T01 | 真实银行Bean经现有Spring BPP：部署开/关分别生效、原实例与agent/capture协作者不变 | NOT_RUN |
| R36-T02 | 原意图初始化生命周期+模型桩触发intent_match；显式关闭、hosted独立策略及AND门回归 | NOT_RUN |
| R36-T03 | 原轨真实普通resume不读取test counter作业务判断；当前实现是否重复进入实际BankTools body，以目标断言记录RED或真实GREEN | NOT_RUN |
| R36-T04 | 真实许可落盘后、实际body执行期间崩溃；新JVM驱动恢复扫描并越lease，执行0次、claim转/保持合法待裁决状态 | NOT_RUN |
| R36-T05 | 副作用返回后但ACK前崩溃；原op/attempt无业务查询时不重入、不伪造回执，不删歧义claim | NOT_RUN |
| R36-T06 | 持久原记录与执行计数独立读取；崩前后累计值、owner/executionId/attempt、两次扫描和普通重试一致 | NOT_RUN |
| R36-T07 | 同op双owner竞争只有一许可；换operation/attempt/会话不得被旧marker误拦或借旧owner执行 | NOT_RUN |
| R36-T08 | 许可持久化失败、响应丢失、存储不可用；不能执行或把未知结果报告成功 | NOT_RUN |
| R36-T09 | 无旁路情况下真实Core checkpoint+Redis Task+capture原轨同pending恢复，停应用和Redis，确认/取消各自完整链 | NOT_RUN |
| R36-T10 | 测试依赖与当前源码字节锁定，相关clean新输出，列实际执行/失败/跳过和真实exit；Redis及纵切片门必须显式执行 | NOT_RUN |
| R36-T11 | 固定候选query/stream连发、原手机UI同sid恢复、原Trace/Replay与精确Tool失败/成功对照 | NOT_RUN |

T03若只复现工具重调用而没有第二笔业务副作用，报告必须用“重入风险”；T04/05必须从生产调用出口获得受控结果，不把进程exit5本身当生产合同。若既有Runtime许可不覆盖该工具，生产保护的owner、持久键、状态机、崩溃窗口和裁决入口需先出可审设计；这一步不能用测试预检取代，也不承诺任意外部交易exactly-once。不新增银行拒办码或篡改业务取消率。

## 4. 总体状态与效率纠偏

A04撤回有效、测试伪成功重放已移除，都是实质进展；CF07/08生产恢复未关闭，同pending联合腿仍待做，正式账本不变。R35的E5/M5/C4/A4共18门原队列继续，不被本次重编号覆盖。SCT05来源、SCT03目录为局部门；其余可信卡片、双栈、升级、F终局不由本轮代签。

反复的主要原因是把“测试程序选择不调用生产”误认成“生产拒绝执行”，加上构造前/后装配混淆、缺真实许可身份和依赖版本漂移。下一施工单元应在小范围闭合T01/02或T03..08之一，再构建候选；禁止仅以新标签、9个进程绿或一个新sid成功宣告整门关闭。本次审核已经把问题、修法和11个子门先落盘，未顺手实施。
