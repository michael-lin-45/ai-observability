# Jiuwen Java高码：新增三批专项审核与修复计划（R35）

日期：2026-10-28，Asia/Singapore。用户要求：新增三批全部审核后，先把意见、问题、修复方案和用例落盘，再据此实施；不得与正在进行的R34修复混项。本件只审三批，不给旧十轮重新计测试数，不改94分母。

## 1. 三批结论与边界

| 批次 | 有效证据 | 尚不接受的结论 | 状态 |
|---|---|---|---|
| 新增第一批 EVT10/12 | 五次真实调用、平台44条Span记录；发现meter部署链缺失 | 时序oracle全部起点为0，唯一owner未直证，不能签EVT10；缺实现是待开发，不是必须等待用户的外部门 | EVT10/12保持原NOT_RUN，源码/装配缺口待修 |
| 新增第二批 手工指导/矩阵 | 把启停/核对步骤整理成文档有价值 | 部分Span绿写成正式PASS、总数与原行不符；G-M01候选编号已占，不能请求直接批准；SCT06重签问题沿R34 | 手册须按本件及R34更正后再作为接手入口 |
| 新增第三批 CAS-new/历史事件 | R57eccdcb首次创建CAS方向正确，共享fake单胜；部分事件真实HTTP接受/重复 | 尚无真实Redis同门回归；14条DEAD不等于原两500，6+1也不覆盖14；手工POST不等于Outbox ACK闭环 | 两工单不能整体CLOSED，分子门补证 |

当前W正式94原行仍85 PASS、2 FAIL、6 NOT_RUN、1 SKIP，R34审核结论不变。SCT04原R32签收保留；EVT10不能以“span侧PASS”直接算正式案。若EVT10真从NOT_RUN转PASS，总数也应变化，不能继续沿用同一6 NOT_RUN叙述。SCT14是可信卡片漏斗，不是THINK；THINK归已签SCT08。FE11/CAR11/F各保队列。

R34工作状态另记：R基线57eccdcb保留；R34-A02七种变更RED已修为完整receipt-only比较，A01双调用期望从2改1后RED→派发前CAS GREEN，目标76/76。Runtime app clean全量883总数、0失败、0错误、4跳过（879实际执行），exit0；这不代替R34尚未完成的目标门与独立复核；R34与本件R35的生产改动、测试及提交分别归档。

## 2. R35-E：EVT10 oracle实际失效，需先修oracle再签

审查实际临时脚本`evt10_five_rounds.py`及`evt10-five-rounds.json`：五轮4/12/4/12/12共44条Span，**44条 `_start` 全为0**。脚本把SQL start_time转int失败后直接置0，再用两个起点均非0才判重叠，所以这五轮的重叠检查从未生效。

此外：LLM同名组全部跳过，SERVER只检查出现过的服务，dispatch/delegate只校验不大于1，空traces没有失败条件；以平台id窗口抓trace而不是本次请求的可信trace身份；没有SDK/adapter两路导出和生产owner证据。因此“同名同父无重叠”即使修好时间，也只能是结构条件，不能推出adapter新增0或唯一原生owner。合法route/summarise两个串行阶段应由明确阶段/调用身份或源基线区分，不能把所有串行重复都放过。

### 修复方案（尚未改生产）

1. 将可复跑oracle移到`test/observability/`，正式入口不再依赖D盘临时Query类与固定睡10秒。声明SQL时间类型/单位，保留原始timestamp，精确转换一次；非法、缺失、0起点不能静默通过。
2. 由每次真实入口的trace及调用身份锁定本轮，必要时跟踪root/leaf跨trace关系，不用全库id增量冒充唯一归属。输出非空、数量预期、完整读取且无截断。
3. 将“结构检查”“source owner对账”“adapter新增0”分开判定。源端与平台同时取同一execution/attempt基线和导出；可追溯的测试采集标记仅在夹具/部署证据中使用，不从Span名称猜owner。
4. 先负控：刻意插入串行重复、重叠重复、第二owner、缺dispatch/leaf、空trace及时间坏值。明确允许的原生阶段仍应通过。修oracle不等于修改产品Span语义。
5. 五轮同一固定候选重跑并冻结各轮预期/实际、SDK导出、平台Span、重复注册负控；完整证据才签EVT10，不借SCT03/EVT12局部绿代签。

### 用例及关闭条件

| 编号 | 场景 | 必须验证 |
|---|---|---|
| R35-E01 | ISO/SQL timestamp、epoch及明确单位 | 转换精确；非法/缺失/0失败，不填0逃检查 |
| R35-E02 | 空trace、少Span、分页截断、别的会话混入 | 受控失败，不能空集合PASS |
| R35-E03 | 原生route与summarise串行两阶段 | 在固定身份/源基线下合法，不以名称或时间猜阶段 |
| R35-E04 | 重叠重复、串行重复、LLM重复、第二owner | 对同一执行/attempt额外产出均失败；关adapter/单owner为对照 |
| R35-E05 | 五原生有效轮 | 每轮可信关联、源/平台差分、adapter新增0、owner唯一，保存原始来源和oracle退出码 |

E01..05初始NOT_RUN。本次只核原始文件，不给原oracle补写PASS。

## 3. R35-M：EVT12真实缺口与目录边界

在审查的C/R/S生产Java源码中未发现SdkMeterProvider/PeriodicMetricReader/OTLP Metrics exporter生产装配；A1有Meter接口和rail，测试有SdkMeterProvider，不能写“整个闭包连类都不存在”。Bean存在、rail实际注册、SDK记录、reader/exporter发送、collector接收、Fact、Query和页面是独立边界。

还有缺源判据漏洞：`BusinessResultAutoConfiguration.nativeExecutionMeter`按`OpenTelemetry` Bean非null直接令exporting=true。tracer-only SDK或noop OpenTelemetry Bean也可能非null，不能由此断“exporting如实关闭”。当前“metric表空”也可能经过多层丢弃，须各层证据定位。

### 修复方案（本件先设计，后续独立实施）

复用部署已有受信OTel组合根，提供默认关闭、实例隔离、可关闭/flush的MeterProvider/reader/exporter；不要重复注册全局SDK或只为过测试新建与生产无关的reader。meter rail在所需Agent中唯一注册，关闭态零新增且准确缺源。exporting反映实际受信部署的启用和导出装配能力，不能等价Bean非空；传输失败与无来源状态分别记录。

先冻结实际SDK版本、Exporter接口和配置范围再改代码；OTLP endpoint/token沿现有生命周期注入，不输出秘密。先只对已批准RUN005等口径作单位/桶及owner对账；工具计数目录G-M01继续局部等待，不能因为管道开发就挪用ID。G-M01的AGT018/019已占用，按R34退回重提；SCT05是业务拒办来源，不是指标编号批准。

| 编号 | 场景 | 必须验证 |
|---|---|---|
| R35-M01 | 默认关、显式关、tracer-only/noop Bean、无reader | 不谎称exporting；无实际样本保持缺源 |
| R35-M02 | 自有collector/receiver及唯一真实Agent rail | 样本经SDK→reader→OTLP→receiver可核，关态零增量 |
| R35-M03 | 同一次LLM调用两路duration，成功/失败/重试 | 秒毫秒只转换一次，固定桶正确，owner唯一，观察路有明确排除，不相加 |
| R35-M04 | 重复注册、多实例相反开关、flush/关闭与接收失败 | 不双计、不串实例、不阻业务、可复跑释放资源 |
| R35-M05 | 真实模型窗口/累计/Fact/MetricQueryPort/UI | 同一窗口同真值、缺数非0；目录未批部分准确挂账 |

M01..05初始NOT_RUN。缺生产装配是可开发的OPEN项，不以“上下文不足/需新窗口”代技术阻塞理由；按顺序另开独立资源批即可。

## 4. R35-C：首次创建CAS方向保留，真实存储准出未齐

R57eccdcb增加compareAndSetNew、Redis单Lua EXISTS/SETEX及TTL、WriteThrottling委托与coordinator败者FENCED，修点正确，不重复实现或回退。现RootSettlementFirstCreateTest为共享内存conditional fake；两个线程只在进入persist前放同一起跑门，未保证旧实现的两次GET均见空，不能称该用例已给出稳定的原缺陷RED。真实Redis、索引/TTL、写失败和新接口兼容尚待明确测试。

### 修复/补证方案

1. 增强边界屏障，确实令两旧读见同一不存在基线，验证失败实现可双胜、现实现只一胜。测试计数与真实结果一致，不把编译错或独立store夹具错算RED。
2. 自有随机端口Redis，两个独立store/客户端并发创建同key，验证唯一完整Task、TTL、context索引过滤、随后精确CAS与删除、重启可读；不用共享16380，不清生产键。
3. 检查compareAndSetNew新增抽象方法对既有ConditionalTaskStore实现/包装的兼容；不允许旧实现悄悄退回跨进程非原子save或抛未说明的AbstractMethodError。必要时明确新能力/版本或受控不支持合同，先测试后改。
4. fallback同步仅保证同delegate同进程；不能对任意自定义持久store声称跨实例原子。create与索引失败窗口须按实际实现声明，不将部分成功静默当空。

| 编号 | 场景 | 必须验证 |
|---|---|---|
| R35-C01 | 两个读均见空的确定性交错 | 一胜一FENCED，败者不覆盖，不收编胜者身份 |
| R35-C02 | 真实Redis两个独立客户端 | 唯一值、TTL、context过滤、同快照CAS/删、重启存活 |
| R35-C03 | Wrapper/旧实现、Lua故障、索引故障 | 受控失败、无silent save；不把同进程lock说成分布式原子 |
| R35-C04 | 候选内嵌/恢复影响回归 | 新commit纳入候选后再验，旧冻结不代新提交 |

C01..04初始NOT_RUN；原fake单胜保留为已有子证据。首次创建工单状态为“实现已入库、真实存储准出待证”，不再写整个挂账清零。

## 5. R35-A：14条DEAD与原两500/INVALID_ACK必须分账

本次只读核现出箱：14条DEAD，**14条last_error均为UNSUPPORTED_SCHEMA**，不是据此可识别的原两条HTTP500/INVALID_INGEST_ACK。报告6条DUPLICATE加1条ACCEPTED只列7条，不能推“逐条14闭环”；r33tool-ok1是后来的R33 schema拒收案例，也不能改名为R32原HTTP500。

手工HTTP ACCEPTED/DUPLICATE证明receiver对某eventId接受/幂等，不证明客户端Outbox已确认。实际SessionEventOutbox.retryPending只查PENDING，即便force=true也不查DEAD，没有所谓现成“DEAD自动重投API”。不能把仍14条DEAD降格为无剩余的运维小事，更不能用存在性查询替代同内容、单Fact/Inbox、序号和客户端ACK断言。

### 修复/核对方案（尚未POST或改库）

1. 冻结清单：14个eventId、producer、session/sequence、原payload摘要、错误码和来源库；原始两500与INVALID_ACK逐一另定位，找不到明确OPEN，不拿新事件代。
2. 先dry-run匹配receiver版本/owner登记/ACK合同和目标库；复用真实SessionEventTransport精确验证ack eventId，接受或重复才成功，异内容冲突保持409。
3. 对已修部署下的选定DEAD，如无现成受控入口，先设计最小本地requeue能力：按eventId及预期payload摘要、原DEAD状态精确条件更新，不改event_json/sequence/结果，不公开未授权HTTP管理接口。由原Outbox worker发送并处理ACK，不能手工改SENT。失败/并发/中断保持可重试或原拒绝证据。
4. 操作前做一致性备份并验证行摘要，原库/WAL和唯一证据保留。每条记录投前/投后状态、原始受控HTTP回执、Inbox/Fact计数与摘要、重启重读；不输出token或正文。

| 编号 | 场景 | 必须验证 |
|---|---|---|
| R35-A01 | 14清单与原两500/INVALID_ACK来源定位 | 一条不漏、错误类分开、原ID/摘要不被新sid替代 |
| R35-A02 | 真实客户端接受/重复/错ack/异内容 | 同ID同内容单Fact/Inbox，错ID不SENT，409不覆盖原事实 |
| R35-A03 | 选定DEAD受控requeue、并发worker、崩溃重开 | 不篡改payload/sequence；有效ACK才SENT；不得直接SQL假签 |
| R35-A04 | 逐条投后重启读回 | 清单各条可核，未找到/未重投者保持OPEN；receiver与source分别给判定 |

A01..04初始NOT_RUN。现14条摘要已经只读封存；本轮未重POST或更改状态，避免与已在运行的worker混写。

## 6. 执行顺序、依赖和防混项

本件三批审核至此完成，先提交文档和精选摘要。之后可优先做R35-E oracle本身与C的自有Redis测试（均不动原生服务），再A事件清单/客户端恢复，再M生产指标管道；原R34执行许可/资金副作用是独立主线，不能用本件局部绿重签SCT06。需要重建候选时合并稳定源码后一次冻结，启停只按已核PID和配方。

每个R35编号分别维护状态、测试退出码/报告、源码及制品身份、遗留；不把R34-A01与本件R35-A01写成同一任务。第11轮以后新代码若出现，按具体提交另登记，不能把待开发MeterProvider算成已存在事实。

精选证据见[evidence](../../tests/observability/evidence/jiuwen-r35-review-1028/)。仅收录五轮计数/起点错误统计、14个测试事件的ID与payload摘要；不提升原始业务正文、密钥和账号。本轮文档核对不等于各目标用例已运行。
