# Jiuwen Java高码：R33十轮实施复核与R34补门

日期：2026-10-28，Asia/Singapore。审核范围为用户列出的第一至第十轮；第十一轮仍进行，不据此签收。W审查基线99b9a38，Runtime13369085、Solution4188af648，Core ac367478。本次只读源码、提交、现有XML、SQLite/H2及已存在的Tool oracle，不改生产、不启停进程、不修改主仓他方WIP。

## 1. 结论与实数

**有实质进展，但仍有关键验收被测试替身或后置写入围栏代偿，不能接受“SCT-06所有门已闭”的结论。SCT-04的R32 PASS保留，新候选仅有部分影响回归通过。**

本轮实际解析正式94原行：85 PASS、2 FAIL、6 NOT_RUN、1 SKIP；SCT-06仍FAIL，SCT-04为PASS。dd2bd9f没有修改正式用例原行，只更新00、79、测试方案和计划；“86已正式复算”不符合源码实况。原16仍闭8余8；未闭为SCT-05/06、EVT-10/12、SCT-03/14、FE-11、CAR-11，SCT-07 SKIP另列，F未签。

当前A1 target XML实数144总数、0F/0E、4skip（含Redis三个用例），实际执行140；其中跨JVM进程8条、Decision13条、Meter Agent3条通过。它是既有目录的读取结果，不是本轮执行，也不证明新候选clean/fresh或单独Redis三条的运行结果。报告“144/144全绿”需改为准确总数、skip及对应独立日志。

## 2. 各轮审核矩阵

| 轮 | 有效进展 | 未闭或处理不当 | 当前判定 |
|---|---|---|---|
| 1 C包 | 真实DeepAgent与reader的样本、目录提案、发现并发写者后停止 | 去重测试只取findFirst，未合计全部scope；AGT-018/019已占用，不能作为新ID提批；SCT06已闭是过期断言 | I层部分有效，目录提案返工 |
| 2 取消出口 | 识别旧线、还原重复修补，以8f66819归一wire，补e673bf4f词汇正反例 | 引用旧82账本与旧SCT04待办不可覆盖R32；API/Outbox有效但不自动代表原Replay组件 | 保留取消wire成果，不回退已签SCT04 |
| 3 围栏 | 133修了旧rawBatch混新锚点及字段消失放行 | 同代次只比batchId和inputBoundary三身份，没比claim/owner/context/status；W06允许两次远端调用；W05用sleep和耗时代替中断位验证 | 修复部分有效，P1未完整关闭 |
| 4 构建 | 补目标测试、构建新六包 | 删掉W07并称被W01覆盖；修改上游属性与根应用给getter解编译，违79§11.3；默认true与原默认false不等价 | 需撤回门关闭推断，接线需回到已审方案 |
| 5 W08 | 四个现库Tool oracle本轮只读重跑全PASS，停叶Tool确为ERROR | 普通失败腿未跑；前三组Outbox仍DEAD、Fact无该会话；API200不能替代原Trace/Replay UI；新候选未证明完整端到端影响回归 | Tool腿有效，整链部分 |
| 6 CF02/07/08 | 真JVM halt注入与计数、恢复样本；发现提交后确认可重进body | CF07只读旧pending而不扫描/推进lease；CF08在src/test装饰器新增marker幂等，未修实际工具；CF02预置起点不是原轨受控clock链 | 不得将测试绿记成生产修复 |
| 7 CF05/06 | 真实Redis重启、真实工厂restore、未决快照 | 新增只有确认；caller仍mock，直接recordConfirmation，没有真实确认轨/body/Core checkpoint，且catch Throwable容许超时 | 工厂恢复子证据，不是完整协同腿 |
| 8 原生持久化 | 根/叶持久化重启、同sid、Outbox结构化确认/取消SENT均有真实增量 | 猜IDS/环境名、宽匹配误杀网关、重生成签名密钥；原Replay仅API200；取消与fallback事件归属未对齐 | 原生恢复部分有效，资源/验收流程需改 |
| 9 重签 | 补Redis RDB停启及计数存活 | 所有任务完成后60键恢复+健康查询不是待确认时停应用与Redis再恢复；正式原行未改且其他门未齐 | 不接受SCT06整案PASS |
| 10 应答定性 | 已确认CHUNK/COMPLETE存在，可撤回“SSE完全未转发”假设 | 一次API新会话成功不能关闭原UI错误；实际取消在seq2，fallback在seq3，先查重复输入/turn绑定，不能直接归“模型波动非缺陷” | 撤回错误SSE归因，保留原因待核 |

## 3. 必须先处理的P1与关键缺口

### R34-01：W06证明的是两个派发，不是一次执行

`RootSettlementReceiptWaitTest.twoCoordinatorsWaitingOnOneReceiptEachResumeTheirOwnGenerationOnce`第246行明确断言dispatches为2，注释也说两个waiter各派发一次、后续shadow CAS让一个结算成功。后置持久化CAS不能撤销已经发生的远端副作用。

该测试目前只有caller计数，没有真实叶body计数，不能将其宣传为“资金执行一次”。本轮没有实测生产重复扣款。应以同一逻辑输入/远端Task/operation、两个独立coordinator和真实叶端执行许可做barrier：确认只执行一次，失败者在body之前拒绝，或由已验证的业务幂等同键返回原结果。若实际允许两次网络调用但接收端幂等，必须直接验证接收端body/提交一次，不能只看一个shadow写胜出。

### R34-02：133的代次验证仍不完整

`sameGeneration`仅比较batchId与inputBoundary的producer/session_id/turn_id。等待后没有重验Task.contextId/status、claim/owner/continuation，之前的preparedCaptureFingerprint/parent检查也未重做。不能声称换owner必SUPERSEDED；现W03只换输入，未覆盖同输入换owner。

补同batch/同turn换claim、owner、continuation、Task.contextId/status和成员变化；每项验证Caller/Agent/body零进入、最新Task不被覆盖。只允许原准入代次的receipt-only推进，batch与锚点同源读取。这是静态可构造缺口，不写成已发生资金重复。

### R34-03：CF07的CLAIM_HELD是夹具自写标签

`BankConfirmationRecoveryProcess`第244–258行在recover分支只检查checkpoint仍pending及bodyTotal不大于1，然后自行输出CLAIM_HELD_PENDING_VERDICT。该进程用InMemoryTaskStore，明确无delegation；没有检查ResumeContinuation.EXECUTING/ABANDONED/claim，也没驱动恢复扫描、lease过期或同输入重试。

因此该测试证明“未重新调用query时旧中断还在”，不证明生产恢复器不会重跑。应在真实持久Task/continuation链执行body后halt，重启并推进租约，实际触发scanner、重复callback及显式确认；检查EXECUTING不被takeover、ABANDONED保claim、计数一次。

### R34-04：CF08修在src/test，而且重放结果是新造的

86553d5全部修改均在src/test。装饰器按整份counter文件的总行数判断commit后返回新Map（transferId为replay加序号），没有原operation/attempt幂等键、原结果持久化或生产路径装配。第一次RED可以作为“Core原中断重放不保证业务副作用幂等”的发现，第二次GREEN只能证明这个测试工具新增了自定义幂等能力。

不能据此关闭原实际工具的重入风险。先明确合同：业务系统已有幂等执行/查询提交结果，则adapter复用；没有则保claim待裁决，禁止自动重试。不要让Core承诺任意外部副作用exactly-once。若批准部署adapter提供DEMO幂等包装，须进实际运行路径，按稳定operation/attempt键原子保存原结果；同键并发、不同operation、提交前/后/未ACK、结果查询失败及真实进程崩溃均测，禁止拼新成功回执充原证据。

### R34-05：CF05/06协同测试仍把决策写进mock

a824新增测试的RemoteAgentCaller是mock，回调直接factory.restore和registry.recordConfirmation；leafCalls计的是mock调用，不是原BankTools body。没有原确认轨、无Core checkpoint，且只实现CONFIRMED，没有新增真实CANCELLED恢复腿。原两个已决快照用例仍只是传输子证据。二次resume的catch Throwable把超时、断言错误等也视为合法拒绝。

需从原轨产生pending→持久→停应用与Redis→重启真实工厂/Agent→确认或取消，独立计数真实body/副作用；同operation、attempt、远端Task与会话守恒。拒绝需精确受控码，超时或任意Throwable不能算幂等。

### R34-06：4188重新走回已否决的上游接线

4188修改Solution上游示例BankDemoRuntimeProperties与IntentAgentApplication，新增bank.demo.business-terminal-enabled默认true并显式setObservationProfile。79§11.3已明确不改这两个点，R32已通过adapter原实例默认策略修复并保全他方WIP。

原BPP读取bank.business-terminal.enabled默认false；新增默认true并标记为显式设置会压过adapter默认，不能说二者等价。不得以“四树clean”替代设计符合性。先独立对照撤回本提交，沿干净S886构建；若确有部署变体需要，另列受信adapter组合根设计、声明与原开关的优先级，并测试普通/Ext/hosted、全部关闭、显式false/LEGACY/null及实例相反配置。没有证据前不向上游补getter凑编译。

## 4. 指标提案与测试需返工

### R34-07：G-M01候选ID已占用

本轮核对实际`src/main/resources/observability/metric-catalog-v1.yaml`：AGT-018是Skill执行成功率（RATIO），AGT-019是Skill加载/解析失败率（RATIO）；00 R-16已写明AGT-018不可当错误计数。现80提案把它们当新工具计数/时长ID，违反同一真值。

当前提案不能直接批准。保持“工具与Skill分层、不挪RUN-005”的方向，先列完整已占编号和catalog hash，以待分配ID描述，取得正式编号分配后再审批；不得本批擅自挑一个新数字。源单位、outcome维度、聚合口径、A1/原生两源owner排除、端到端消费者和回退均补齐。该80文件也与已存在Hosted Egress方案80重号，按00编号规则改登记，不覆盖旧80。

### R34-08：Meter去重断言可能漏掉第二scope

NativeExecutionMeterAgentTest的双rail用例循环first/second，却每次都collect后findFirst同名metric，未使用循环变量，未合计不同instrumentation scope。若两个scope各计1，取第一个仍会通过；当前关闭用例传null supplier，没有把exporting=false的meter实际接入rail。

补真正双scope全量求和，所有同名counter点的值总和必须1，并断另一scope没有重复；移除去重作为负控应变2而失败。逐Agent实例隔离、真实供应商关闭/全局SDK关闭、并发/retry及缺身份保持局部门。静态key存在不自动证明所有采集路共享同一上下文或生产只注册一次。

CF02新增测试可证明给定起点的算法读数，但用FixedRail.APPROVE和预置nanoTime减500ms，不是原确认轨自然首次中断起点加受控clock推进的全过程；进程测试还允许null。保留算法子证据，补原轨首次写起点、重复等待不覆盖及固定时钟推进的目标用例，跨进程缺源继续合法null。

## 5. 本轮直接核实的原生事实

只读复用NativeToolSpanOracle连接现有H2，四条均exit0：

| case | trace | Tool | 总Span |
|---|---|---|---|
| r33tool-ok1 | 40c0de525c3d77b902b60b9c10f38837 | OK | 12 |
| r33tool-ok2 | 87f37e3bcc8d3766082695b5ec6b943e | OK | 9 |
| r33tool-err2 | 4d06df0caf10ac277a6c38ddb761c868 | ERROR | 8 |
| r33tool-ok3 | de138ab198e35d98f34530262dea59ef | OK | 12 |

这支持Tool数量、状态及父链，不等于会话事实和原Replay都正常。本轮SQLite与H2只读对照：前三case共7条Outbox为DEAD/attempt1，H2无对应Fact；ok3一条SENT且有Fact。确认失败ERROR Tool可以直接从trace核实，但不能冒称该失败会话的Fact/Replay已经绿。普通停叶失败腿仍未见本批证据；API200也不代原Trace/Replay浏览器。

持久化原生两sid的实际Outbox均SENT，确认腿sf53bbaf702f4有两WAITING及一CONFIRMED成功；取消腿s98289fe1039f的seq2有CANCELLED/CONFIRMATION_STATUS。它们是真进展，不再宣称“仅话术取消”。但H2显示同一取消会话seq3是另一turn，含fallback话术且无业务对象；不能直接将seq2取消工具的结果归到seq3回复上，先对齐每个原始请求、turn、trace、工具结果、冻结及DOM。后续API新sid成功只能证明一个新正控，不能关闭原UI事件的原因。

Redis停启在当前任务已完成后验证60键存活/健康，是存储存活子门；不能代替在同一个pending阶段同时停应用与Redis、恢复原Task后确认/取消的业务门。生产风险不能由“模型偶发/非确定性”自动排除；先区分重复输入、路由上下文、客户端断连、模型摘要和展示组件。

## 6. 运维、制品与证据纪律

- R33六包当前可写；清单锁C/R/S，实际A1/backend/UI等来源需分别锁，不能以legacy platform007541c代运行backend/A1。末次hash及启动前后一致性尚须按新部署复核，不把可写属性本身说成已发生覆盖。
- 继续使用已有生成式冻结脚本，拒旧目录与陈旧内嵌依赖。停止先手写manifest、校验报错后改schema或反复打六包的模式；先固定小范围目标测试及依赖，再一次clean/fresh和release。
- 根据端口字符串宽匹配进程已误杀gateway；改为本release记录的PID、命令、jar/outdir和父子树逐项核对，退出后探活。所有重复启动/重启脚本应从单一启动配方导入参数，避免手工复刻IDS、token、密钥逻辑。
- “六角色一起重启所以可删secrets重生成”不是通用安全依据。已有持久Task/签名envelope恢复时必须保留验证所需keyId/旧key与服务对映射；只有确认全新独立fixture且无待恢复对象才可重新生成。禁止输出秘密或直接清Redis/Outbox解决验证失败。
- backend按实际artifact/source/hash与库身份取，不按最新target目录猜版本；UNSUPPORTED_SCHEMA当前事件同ID修复与历史两500/INVALID_ACK是不同工单。DEAD事件不靠换sid跳过。
- 当前报告未附新Runtime相关clean全量及skip完整源锁；旧R32 clean只证旧基线。零日志、少量成功、网络OPEN和git clean均不等同产物与业务准出。

## 7. R34下一步计划与可验证用例

现有架构仍可复用，无需重造Outbox/Core；需要纠正验收和生产边界。依次做下列三包，C/M5/CAR无依赖项可另工作区准备，但共享方案仅一个写者。

### A：执行/围栏与配置（先于重签）

1. R34-A01：同代次两coordinator同时续接，同一远端Task与operation，接真实叶执行许可和持久body计数；网络调用可以按明确合同幂等，实际body/副作用只能一次，失败者不能先执行后被写围栏挡下。
2. R34-A02：等待期间仅换claim/owner/continuation、context/status、成员或capture指纹，分别验证受控拒绝、零执行、最新Task不改；同代次receipt-only为成功对照。
3. R34-A03：中断位在工作线程返回前采样，executor可靠关闭；存储异常/延迟/超时精确断言。禁止sleep300ms和粗耗时冒称中断状态已证。
4. R34-A04：撤回4188作独立对照或经批准另立adapter变体；全关/显式关闭/hosted隔离/AND门与原意图工具注册齐备，再定生产配置。

### B：实际副作用与统一恢复

1. R34-B01：原轨生成待确认，真实Core checkpoint、Redis Task、capture工厂、原身份；在同pending窗口停应用与Redis，重启后确认和取消各一次，检查同Task/operation/attempt及冻结。
2. R34-B02：body进入未提交后halt，触发实际恢复扫描及过期租约，断真实EXECUTING/ABANDONED和保claim，不自动重做；不能仅不发送query。
3. R34-B03：实际生产工具副作用已提交未ACK，依现有业务幂等/提交查询恢复原结果；没有此能力则受控待裁决。测试装饰器只注入故障与计数，不提供被测系统没有的执行策略。
4. R34-B04：两个operation同文件/存储、同键并发、重复确认/取消、marker存在但结果缺失/损坏，防全局计数误判与新造回执；确认与取消都必须走原轨，不能在mock里recordConfirmation。

### C：固定候选一次集成准出

1. R34-C01：新候选原UI query/stream连发及同sid重启后的确认/取消，精确业务对象和DOM均校验，按终态/完成信号等待，不用固定25秒或90秒稳定窗；原失败输入不删。
2. R34-C02：原Trace/Replay实际打开失败与取消回执；补普通停叶，旧DEAD原eventId按相同内容重投，记录完整ACK与Fact计数、Outbox状态；不将手工202等同客户端出箱已SENT。
3. R34-C03：先相关目标测试，再正式clean/fresh、skip分母和分角色源锁；一次冻结候选，readonly及前后hash检查；不重复全链构建替代诊断。
4. R34-C04：全部原门齐备后同批改正式SCT06原行、00、79、测试和计划，逐行复算94；否则维持85。SCT05真实来源、G-M01目录仍局部等批准；SCT14是可信卡片漏斗，THINK属于已签SCT08，FE11和CAR11不得从队列消失。

当前G-M01先返工编号与测试，不向用户请求批准已占用ID。EVT10/12五轮owner增量、可信卡片/双栈和CAR私有stage可以继续，不能用SCT05来源未批全局停工，也不能写“W08是唯一剩余大项”。

## 8. 证据与本轮边界

本轮新增审核证据位于`tmp/test/jiuwen-r34-review-1028/`：现库四Tool oracle与受控Fact读回；源码提交、行号及XML从实际文件读取。仅提升少量脱敏证据入库，不存密钥、管理员口令、推理原文或业务收款信息。本次没有执行原8条/Redis3条/144全套，没有重启服务，也没有复现真实资金重复，以上层级不混写。

精选证据：[审核摘要与只读复核](../../tests/observability/evidence/jiuwen-r34-review-1028/)。第十一轮9bebb51在审核期间提交，仅保其记录，不改变本报告前十轮结论；不将“无时间重叠”自动作为单owner证明，该项后续另审。本轮生成摘要脚本首次括号语法错误后修正，未当作产品RED或测试失败。
