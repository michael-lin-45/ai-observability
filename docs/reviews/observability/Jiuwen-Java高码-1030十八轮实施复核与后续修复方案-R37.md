# Jiuwen Java高码：1030十八轮实施复核与后续修复方案（R37）

日期：2026-10-30，Asia/Singapore。范围：用户本次提供的十八轮记录，对照W b08726f、Runtime 909e3620、Solution 9da0cbf5b及固定候选r36-money-candidate-1030。三源审核开始均clean，Core ac367478只读。本轮只审核、运行离线反例、修订文档与账本；不改生产代码、不安装、不启停、不投递、不消费pending、不修改原数据库或记忆。

## 1. 结论与正式口径

有实质进展：新观察器确实进入新候选；原pending已由原UI取消，另一个真实pending经重启确认成功；失败Tool Span/业务码有同候选证据；14条历史DEAD终于有明确来源。保留这些证据，不重做已证事实。

但“D2全部收官”“MF映射收官”“M02全矩阵闭合”“EVT10正式PASS”“A02/A03前置全解”均超出实际覆盖。尤其EVT10仍存在可复现的oracle假绿，撤回4be6325的转签，恢复NOT_RUN。正式逐行复算应为 **94 = 85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP**：FAIL SCT05/06；NOT_RUN EVT10/12、SCT03/14、FE11、CAR11；SKIP SCT07。SCT04仅保留既有R32正式PASS，当前候选的部分影响证据另列。

R37覆盖79§11.28.3至§11.29.12中与本件冲突的“收官/唯一阻塞/无遗留”表述；旧文不删，作为历史。R35原十八门要求不降格，不以当前oracle新增的较弱定义覆盖它。

## 2. 十八轮逐轮判定

| 轮 | 可保留的成果 | 纠偏与后续状态 |
|---|---|---|
| 1 RB与BODY选型 | 新→旧→新、角色实际退出及pending守恒记录；组合根装饰选型合理 | 回退依赖临时切共享源码及私仓JAR，是受控一次演练，不是脱离开发树的可复跑回退；需隔离配方。BODY接入未证明全身份与缺源判定 |
| 2 BODY目标测试 | 真AbilityManager、原工具、原rail的可达性与skip路径证据有效 | 并非真实Spring组合根、受信capture/资金policy整链；父ctx注入skip不可达是合理夹具修正。不得把自写观察Map测试算生产防御分支覆盖 |
| 3 目标测试归档 | 目标2例与环境失败分账、保留失败件正确 | 4个既有失败不能写全模块PASS；最终fresh绿可单独作为新候选证据，不覆盖旧失败 |
| 4 生产观察接线 | 只改我方层、真实原函数委托、记录不作准入方向正确 | 只有finally中的一行BODY；无真实ENTER/RETURN区分，无leafTask/system/agent字段；日志缺失不能判body0。缺源与异常路径需补 |
| 5 fresh与过渡 | 新候选/角色锁/失败另名/冷复制与原pending守恒可保留 | state改写只是已登记过渡，不能自动证明完整迁移安全或回退；下一次需完整目录清单、旧新schema配置与候选关系核验 |
| 6 CF/RS | 原pending取消、另pending确认及五字段恢复有真实证据 | 原取消pre/post的freshLogBytes=0只证没新增日志，不能独立证body0；确认行证原函数执行过一次观察，不证明所有异常/崩溃均可观测。确认恢复腿不能代取消恢复腿 |
| 7 SP | 停叶失败真实码、单ERROR、精确Tool ERROR与成功对照有效 | 只有所跑流式腿；query、descriptor、同案Trace/Replay仍需分列。根延续丢失保持OPEN，不能因发现它便把SP整体CLOSED |
| 8 JR/MF | 叶Task删除失败链、专用整Redis丢失双JVM拒绝有效 | 整Redis夹具Core另存SQLite，不等于原生Redis统一承载Core/Task/资金许可全丢。11例恢复套件不覆盖所有资金门；强制in_memory不等于资金存储不可达 |
| 9 RESP | 新sid两turn最终DOM对齐、慢响应确实复现 | 没有同请求分层发送时间线，不能排除SSE缓冲/转发；思考内文不能作结果传递权威证据；模型根因仍待证，保OPEN |
| 10 M02 | SSE受控暴露面负控有价值，透传helper存在 | helper只拷贝字段，不校验类型；未接query/stream完整断言，运行态门仍OPEN。测试文件中途unittest.main导致直接执行漏新增用例 |
| 11 E01–04 | 非空/时间错误等基础单测有效 | 未覆盖真实执行身份、分页完整性、串行重复及双采集owner；不能四门全闭 |
| 12 C01 | 两旧读见空的算法示意可保留 | LegacyStore和CasStore均为测试自写；没有生产coordinator/store，50次竞态不是生产修复GREEN，C01重开 |
| 13 C02 | 真Redis Lua创建、list/CAS/delete、SAVE后恢复有局部证据 | 两store共用一个JedisPooled，同payload，不能证双独立客户端及胜者身份；只断TTL大于0，恢复索引/完整内容未全断言。C02 PARTIAL |
| 14 C03 | mock eval/索引异常与wrapper转发、进程内回退有价值 | 旧二进制实现新增抽象方法兼容未测；mock故障不证明真实Lua提交后ACK丢失；保留索引先写窗口，C03 PARTIAL |
| 15 E05 | 五组可信trace关联的真实平台行可保留 | 用parent作执行identity、service作instrumenter owner，且按观察结果定计数，弱化原门；额外串行span可能被放行 |
| 16 EVT10转签 | 管道累计计数相等可作辅助运行证据 | collector→平台累计116相等不证SDK→collector无丢失、不证各轮身份/内容、不证adapter新增0；转签撤回 |
| 17 A01 | 14条UNSUPPORTED_SCHEMA冻结及原两500另挂正确 | 缺原库一致性备份/库摘要与原两500定位闭环；A01清单子门完成，工单不整体CLOSED |
| 18 A02/A03设计 | 副本库、原worker、精确ACK、原件不动方向正确 | NULL更新违反NOT NULL；按eventId预检摘要不等于事务内CAS；列名同不证worker兼容；并发下不得要求HTTP恰一投。施工前返工 |

## 3. 可定位的问题与修复设计

### R37-01（P1）：EVT10仍假绿，转签无效

落点：`test/observability/jiuwen_evt10_span_oracle.py:73-94`，R35§2要求同execution/attempt的源身份、采集owner与平台逐条对账。当前span_id唯一只排除同ID重复，新的重复span通常会有新ID；service_name只标产出服务，不能区分tracerotel和adapter。phase未声明的行被忽略；expected_owner旧参数被静默忽略；串行同identity被允许。单测重复向量因先触发phase数量错误而绿，不证明重复检测执行。

离线复核：现11单测exit0；四个完整反例均被接受：同执行串行重复且预期数随观察数调整、未声明额外phase、旧expected_owner被忽略、同服务第二instrumenter新ID。epoch_ns输入1700000000000000001被转成1700000000000000000，float路径也不满足精确解析。精选结果见本件evidence。

修法：schema严格校验与未知参数拒绝；所有行必须归入预先冻结的执行清单；执行身份含原调用/attempt/阶段，不取parent替代；服务身份与instrumentation scope/owner分别建模；源导出逐条span集合与平台集合对账，分离产生、接收、过滤、重试、持久化。epoch_ns走整数，ISO保规定精度与时区，NaN/Infinity/bool/缺值受控失败。不据观察行反生成预期。合法多服务和多阶段单独正例。

collector累计相等可保留为辅助证据，不能签“无多发”：一次丢失加一次额外发送也可能总数相等；receiver可能对同ID去重。五轮原始rows不删，但补证必须同候选、冻结输入/预期、完整分页、源与平台逐身份，而非再找总数巧合。

### R37-02（P1）：body缺记录被误读为零，生产防御边界未闭

落点：`NativeBodyObservation.java:83-129`；`ObservedConfirmationRail.java:189-209`；CompositionTest:55-120、175-220。

观察点确在原BankTools内部，这一事实保留。但记录只在finally调用，一行event=BODY没有返回成功/抛错区分，进程硬崩可完全没有该行；logger关闭/失败同样无行。原生取消post的freshLogBytes=0不能区分没执行与观察源缺失。AtomicLong是实例生命周期累计，不是按原身份持久计数；缺leafTask/system/agent字段。现目标测试无受信capture，operation/attempt断为UNKNOWN，不能验证全绑定；体外拒绝测试测的是自写Map，不是生产类。健康appender仍开着的throwing-appender用例不等于完全丢源负控。

修法：先定义只读观察健康与计数读回合同（candidate/JAR/PID/实例/原绑定），ENTRY与RETURN_OK/THREW区分；同实例连续前后快照及健康状态才可推body0，记录失效、进程更换或崩溃缺口记UNKNOWN。严禁用观察记录决定准入/HOLD/重放；不能为“计数完整”阻塞业务。异常清理须覆盖after链前序rail异常、force-finish、重试和嵌套；ThreadLocal进入/使用/清理都校验原绑定，不靠下一CONFIRMED覆盖证明清理。StackWalker及记录失败的防御路径不得因二次warn失败改变原结果。生产工具固定为transfer并明确DEMO范围。

### R37-03（P1）：MF覆盖映射错层

BankConfirmationRecoveryProcess使用Runtime续接许可（BankContinuationRecoveryDriver），不是原生资金BankMoneyExecutionStore。其crashAfterBody在原函数首次取参后halt；crashAfterCommit在原函数返回后halt，不能改名为“消费资金许可后、进入body前”的窗。确认完成后无重执行也不等于同原Task的CONSUMED拒绝；forcedInMemory是部署负控，不是资金Redis在prepare/consume期间不可达。已有PGB-CRASH资金门证据保留，不能拿另一机制11例替代候选原生准出。

修法：门表每行注明具体生产类、原Task/operation、故障位与真实进程退出。对本候选补资金store不可达、提交后ACK丢失、同绑定双owner一胜、CONSUMED跨重启不重授，以及消费后body前/原body返回后ACK前两窗。沿既有测试故障注入点扩展，不新造test HOLD或marker幂等。缺原生层证据就保持PARTIAL；无外部提交查询时UNCERTAIN，不自动重跑。

### R37-04（P1）：RESP归因证据不足

`d2-resp/resp-alignment.json`自述serverSettlement=05:41:04，UI稍后仍零answer、最终158.3s完成。没有同请求provider最终body、Core收到/发出、根HTTP、网关入/出、浏览器收帧/DOM时间线，不能仅凭最终送达排除SSE缓冲，也不能仅凭长THINK认定provider随机退化。新sid两turn对齐PASS保留；历史原turn问题不由它代签。

修法：确定性桩固定工具结果与answer发送时间（仅受控摘要/计数/时间，不保存推理原文），同request/turn/trace贯穿各边界；制造长THINK后短answer、后端已结算延迟COMPLETE、网关缓冲、客户端慢读/断连四个分离向量。真实模型仅作补充观测，不先改prompt/超时遮盖。

### R37-05（P2）：M02只加fixture/helper，未加运行断言

`jiuwen_money_http.py:55-69`不检查字段类型；新增测试甚至保留numericCode字符串。driver的verdict仍只检查failure_code。`jiuwen_money_http_test.py:113`已有unittest.main，新类定义在它之后，再有第二main；直接运行实测12例，discover实测13例，均exit0，新增类在直接运行时漏跑。

修法：统一一个末尾入口；helper提取与assert_descriptor分离，按生产真实contract逐层核schemaVersion/code/numericCode可选性/retryable，bool不能冒int；query和stream真实端点都调用完整断言，成功/关闭态和错误型负控；SSE保持既有允许面，不顺手公开descriptor。临时延缓Task清理仅可测试观察时点，不能改生产生命周期以凑取证。

### R37-06（P1）：R35-C的生产准出尚不完整

`RootSettlementFirstCreateBarrierTest:35-99`完全自写LegacyStore/CasStore，无生产调用；生产compareAndSetNew删掉也不影响此测试。保留为算法演示，不能算coordinator回归。C02两store都使用同一jedis池（79-81、90-91），两个竞争值相同；TTL只断大于0，重启只验task部分字段，未验证恢复后的context过滤及索引TTL。清理忽略waitFor返回，启动仅PING未核Redis PID。C03旧实现二进制兼容没有被wrapper当前源码测试覆盖。

修法：在生产persistShadow首次GET和创建原语的边界置可控屏障；原生coordinator两旧读见同空基线，RED应对照旧路径且尊重其锁，不能删除锁制造假RED；GREEN须一成功一FENCED且败者不借身份。Redis两独立连接池、不同batch payload，核winner原文、TTL上限和双键差、CAS/删除及重启完整索引；按真实Popen/PID回收。旧字节码实现加载新接口独立测试；必要时新增能力子接口或受控不支持，不用非原子default save掩盖。Lua/索引异常分执行前、执行后ACK丢失，失败窗口据实记录。C04统一新候选再验，不能因“只改测试”省略。

### R37-07（P1）：A02/A03设计必须返工后实施

真实SessionEventOutbox DDL（252-256行）：next_attempt_at与lease_until均NOT NULL。79§11.29.12的NULL更新在本轮用原库DDL复制到纯内存DB实测抛IntegrityError；原库只读未动。“10列相同”不证明NOT NULL/索引/unique/user_version/worker/ACK语义一致，且fat JAR不天然有`--db` worker入口。

修订合同：SQLite backup API作一致性副本，源库及WAL保留；核完整schema、producer/event schema、实际worker与HttpSessionEventTransport artifact/class SHA、inputTurnMode、receiver及目标DB身份/登记/ACK合同。写独立最小JVM harness调用生产Outbox构造器与worker，不启动资金服务，不手工POST替代worker。默认用独占同版本receiver/DB副本，避免污染现窗事实。

requeue在BEGIN IMMEDIATE内重新读取eventId、producer、session、sequence、原event_json摘要、DEAD状态；白名单之外拒绝。due设受控now_ms、lease设0，attempt及原错误保存到create-only操作清单；是否重置attempt必须显式约定，不能丢历史。精确条件更新且行数=1，任何不符整批回滚。不改event_json/sequence/created_at，不手改SENT；副本中其它PENDING/过期IN_FLIGHT也会被原worker扫描，必须显式隔离与核对，不能误投未选行。

传输保证按at-least-once设计：崩溃/ACK丢失时允许同ID重发，要求receiver单Fact/Inbox及客户端合法SENT，不承诺HTTP恰一请求。claimNext未检查条件UPDATE行数，finishAttempt仅按event_id更新：并发/过lease时有晚回执覆盖风险，先确定性测试再认定是否需修，不能预宣并发安全。错ACK是响应200但event_id/status/code错，不等于普通后端拒收；异内容409必须在专用隔离副本造负控，不篡改A01原事件。

14行逐条投后摘要/状态/ACK/Fact/Inbox与重启读回才关A04，代表子集只能关子门。原两500/INVALID_ACK始终单挂OPEN，不可由这14行替代。

### R37-08（P2）：回退和文档/脚本可复跑性

RB驱动在tmp/test下且checkout共享Runtime、覆盖共享私仓app JAR。单写者、有finally、SHA还原的一次演练不被抹去，但后续任务并行/宿主强杀不能依赖finally恢复。改为隔离旧源快照与隔离私仓或显式冻结artifact验真配方；异常退出能外部检测并恢复，不变更旧release。原驱动/SQL采集器/五轮runner应移入test或scripts，日志仍留tmp/evidence。

当前00页首仍写D1-RB阶段、计划和总表仍旧停工快照，后追加二十多个“同批索引”不能替代唯一当前入口。本轮新增置顶R37与逐门表；旧段标历史。所有新测试、生产变更、runtime HEAD和固定运行候选必须分别钉，冷重启源钉不满足时先恢复隔离配方，禁止再临时改共享HEAD凑校验。

## 4. 待决策点：建议回复

**SP建议选择B的受限方案，禁止失败后无条件重派发。** 对确认尚未消费的原资金许可、完整原Task/operation/call/attempt、权威状态可核的可恢复失败，保留根侧恢复锚点，上一输入仍独立FAILED，用户显式再次确认才在同绑定继续；不自动执行。CONSUMED、提交状态未知、存储不可达、身份/快照不符一律UNCERTAIN待裁决，不因REMOTE_UNAVAILABLE或retryable=true便重授。连接异常本身不能证明远端未执行。

失败时强制同步失效叶pending（A）在叶不可达时不可承诺原子完成。若需放弃，另做持久失效意图/取消确认协议；未得到权威ACK前不能在根宣称已取消、不能删钱许可。到期也不自动新造operation解除旧CONSUMED。该协议先详细状态表/RED，再进入生产改动。

建议主人可直接回复：

> 按受限B设计：仅在同一原绑定且权威许可仍PREPARED、状态完整可核时保留续接；恢复后由用户显式确认，不自动重派资金执行。已CONSUMED或结果未知保持UNCERTAIN待裁决，不重授、不补成功；取消必须收到受信结果才记取消。先冻结状态机、故障测试与原UI口径，再施工。G-M01先返工无冲突编号提案；SCT05单独提真实拒办来源，不新增假风控。EVT12已有批准口径的管道开发可先做，不全局等待。

此为建议文本，本轮不把它当已获用户裁决。

## 5. 后续实施顺序与完整剩余队列

1. R37文档纠偏/复算（本轮）；保旧证据，撤EVT10签，MF/BODY/M02/C门改PARTIAL。
2. 独立可做：R37-01 oracle RED与源/平台身份采集设计；R37-06生产路径C测试及兼容；R37-05完整descriptor；R37-07 A设计与副本dry-run。可分模块推进，但共享源码/私仓/服务只一写者。
3. SP受限B状态机待裁决；同时补BODY健康与异常身份、RESP确定性时间线、MF真实资金门。不得因SP等待而全局停工。
4. 汇总稳定生产变更，一次相关fresh、新候选、角色源锁、部署过渡/隔离回退；不覆旧候选。按新候选分别完成query/stream、原UI确认/取消及双方持久恢复、资金故障/精确Tool/Trace/Replay，SCT06才可重审。
5. R35-A02/A03/A04原worker/ACK/逐条重启读回；原两500另OPEN。R35-M01..05完成真实MeterProvider/reader/exporter/rail/OTLP/Fact/MetricQueryPort/UI；C04随候选补。
6. EVT10源身份与五轮全齐再转签；SCT03/G-M01先返工编号及目录提案，SCT05真实拒办源另门；SCT14可信卡片、FE11同数据双栈、CAR11整目录升级/失败回退均未开；F最后独立整包审核。SCT08 THINK不能代SCT14卡片，F不计入94。

不能从本件推导“仅剩SP一个决策即可全关”。每个门必须有独立真实exit、输入/源/产物/进程/数据身份与反例；文档收官与产品准出分开。

## 6. 可施工测试清单

| 门 | 驱动与故障 | 必须断言 |
|---|---|---|
| R37-T01 oracle | 同execution新ID串行/重叠/LLM/第二scope重复；合法route/summarise；未声明行/缺分页/外trace | 错向量均失败，合法阶段只按冻结源身份放行；源与平台逐集合差分，不以总数代替 |
| R37-T02 时间 | 大整数ns、ISO小数及时区、NaN/inf/bool/零/缺值 | 精确一次转换；非法受控失败，不截断、不float损失 |
| R37-T03 BODY | 原函数正常/抛错、logger全关/全坏、锚定失败、后rail异常/重试/嵌套、跨sid复用线程 | 原业务结果/异常不变；身份完整或UNKNOWN；健康前后计数才可断0；无源不等0；无stale relay |
| R37-T04 MF | prepare/consume断连、提交后丢ACK、两独立owner同绑定、CONSUMED跨重启、两真实崩溃窗 | 真资金store与原body联合；最多一获准；UNCERTAIN不重入/不重授、不自造成功；许可不TTL回收 |
| R37-T05 SP | 停叶失败→叶恢复→同原pending显式再确认；超时已执行未知；不同绑定/取消竞争/重复确认 | 上轮FAILED不改；可核PREPARED才续原Task；CONSUMED/未知拒绝；单输入单结算，旧WAITING不吞 |
| R37-T06 RESP | 同turn受控长THINK、早answer晚COMPLETE、网关缓冲、浏览器慢读/断连 | provider/Core/根/网关/浏览器/DOM时间线同源；不存推理全文；定位第一延迟边界后再修 |
| R37-T07 M02 | query/stream真实失败、成功/关态、字段类型坏值、SSE | 完整descriptor逐层同码/类型/可选性；仅允许字段到UI；直接与discover测试数一致 |
| R37-T08 C | 真实coordinator读屏障、独立Redis池不同payload、Lua前后故障、旧class二进制 | 一胜一FENCED且winner身份；双键TTL/索引恢复；受控能力不支持；实际进程退出及新候选影响 |
| R37-T09 A dry-run | 原库backup副本、摘要错/状态变/producer错/非白名单/NULL旧SQL | 零原库改动；旧SQL负控失败；新事务行数精确、不符全回滚；未选行不投 |
| R37-T10 A worker | 真Outbox/HTTP接受、重复、200错ACK、409、ACK丢失、lease超时双worker/崩溃重开 | 正确ACK才SENT；允许同ID重发但单Fact/Inbox；晚回执不覆盖新状态；14行逐条重启回读，原500另挂 |
| R37-T11 回退 | 新→隔离旧→新，冷启动源漂移/私仓漂移/宿主强杀负控 | 不切共享HEAD/仓JAR；失败可外部恢复；资金输入0、数据/keys/pending守恒与真实exit |

## 7. 本轮实际验证及限制

只运行离线检查：oracle原11例exit0；四反例被错误接受；ns精度反例成立；原DDL纯内存副本复现NULL约束错误；money HTTP测试直接执行12/discover13均exit0。未重跑Java全量、未作真实receiver重投或原生资金/回退测试，不能把源码审查写成这些门PASS。精选结果提升到`docs/tests/observability/evidence/jiuwen-r37-review-1030/`，过程输出在`tmp/test/jiuwen-review-18rounds-1030/`。
