# Jiuwen Java：PG-D1收官、完整遗留与AGENT移交

2026-10-30，Asia/Singapore。用户要求：最近独立完整条目收官后停止，移交下一AGENT；不继续开新实施包。

## 1 现行状态与本次停点

权威顺序：00索引 → 79剩余九案详设最新补节 → 本文与配套测试 → 历史记录。早期“86/1/6/1”“SCT06已重签”“R35挂账清零”“EVT10 span侧PASS”不能作为当前起点。

**正式94：85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP。**两个FAIL为SCT05/SCT06；六个NOT_RUN为EVT10/EVT12/SCT03/SCT14/FE11/CAR11；SKIP为SCT07。8个未关闭正式案，另1个保留SKIP；R35十八门及F不增加94分母。

最近独立条目 **D1-ACT已完成：transfer-only受信启用＋真实原pending生成生产PREPARED**。D1整体PARTIAL（完整回退演练未跑；1030接力已完成该演练，D1转CLOSED，见79§11.28.1），D2及SCT06未签。新窗口保持运行，用户额度停工不是技术BLOCKED。

### 已交付，接手不要重做

| 条目 | 已证范围/出处 |
|---|---|
| R34/R36 Runtime准入与capture恢复修复 | 已有目标及相关fresh；保留现行实现，不恢复旧补丁猜因 |
| T09同pending HTTP/身份 | 原轨确认/取消、跨JVM/Redis及operation守恒；JR04原root Task丢失HTTP负控已补 |
| T11呈现层、M01、M02 | 旧固定候选有原生语义/Tool/Replay材料；实际退出回执和MVC单终态修复已收，不能代新候选资金门 |
| PG-A/PG-B | 生产无TTL永久资金准入、真实Redis/并发/ACK歧义与原轨接线；不是全局外部exactly-once |
| PGB-HTTP | 两产品缺陷已修：损坏恢复假完成、stream丢码；完整9场景同源通过 |
| PGB-CRASH | transfer服务入口两实际halt窗跨JVM/Redis AOF恢复，body累计0/1不增；不代原生整窗 |
| PG-C | 固定新六包、五阶段fresh/342XML、角色源锁、独立复核0C/0I/0M；相关skip分列 |
| D1-ACT | 新13角色、只有transfer启用、Redis AOF always、原Task/operation/许可/两WAITING事实交叉核对 |

本批controller代码 `a48506ae185e3c0e182629b77b54e75328c5fde3`。profile9、原控制32、原生判定器3均exit0；真实激活驱动exit0。独立代码复核原评0C/0I/2M，作者按严格启用门升2 Important后一次RED→GREEN返工；未证明开关绕过，无延期Minor，未请求第二次复核。后补原生判定器是作者自测及真实运行证据，不冒称已独立二审。

## 2 源、制品与运行身份

| 角色 | 当前定位 |
|---|---|
| W工作树 | `C:/Users/Administrator/.codex/worktrees/jiuwen-integrated-1025/mobile-ai-bank-demo`，branch codex/jiuwen-integrated-1025 |
| Closure | `D:/GitHub/closures/bank-result-consumer-1019` |
| Runtime | closure/runtime，`be6f5188f7100cfd5c57da77b84d0e121a52daf4` |
| Solution | closure/solution，`604557807f5829b6809e9a87e0520af732a9749f` |
| Core | closure/core，`ac36747815034ea49af25e66f4887544a9be3696`；上游只读 |
| Java候选 | closure/releases/r36-money-candidate-1029，基准W fd0ddd7，六包不可覆盖 |
| 新部署overlay | closure/releases/r36-money-deploy-1029，readonly controller/profile，SHA关联基准manifest/role-lock |
| 当前运行/证据 | closure/evidence/r36-money-deploy-1029；运行子目录native |
| 当前supervisor | 交接时PID40436；必须再核native/supervisor-state.json和创建时间，不能凭此PID直接kill |
| 旧运行 | closure/evidence/r36-sse-1029/native；原13角色已实际退出，各exit1 |
| 旧回退controller | 交接时PID17904，空闲存活、无服务角色；保留原持有命令/env的回退通道 |

当前端口：六银行18200..18205、gateway18310、手机18478、观测台8765、backend9090、collector4317/4318、reranker18099、**新Redis16382**。旧16381数据目录保留，不要拿16380/16381当本轮Redis。

后端仍是R32锁定artifact（SHA前缀0dc90c0629b3be41），source tree有单独记录；不是legacy closure/platform007541ce，也不要重建主仓旧后端替换，否则曾出现UNSUPPORTED_SCHEMA。手机工作输入75项/11个既有dirty，观测台265项/clean；不清理他方UI改动，不称新UI bundle。

原DB在旧backend退出后冷复制到新独占目录，原pair-key仅字节复制、哈希校验，不输出值、不重生成。新Redis为空命名空间起步；**旧pending未迁移**。旧DB/pair-key交接只读哈希仍相同；不要把“本次未操作”外推为复核已审密钥/库内容。

证据入口：

- `.../evidence/r36-money-deploy-1029/handoff-runtime-safe.json`：当前13角色、PID/创建时间、实际artifact SHA、安全money参数、parked旧controller、原pending与reader输入哈希。
- `.../native/supervisor-state.json`：此后动态状态，以实时重核为准。
- `.../old-stop-actual.json`：旧13个Popen真实exit，不是裸DONE。
- `.../data-seed-safe.json`：冷复制与pair-key安全哈希，不含值。
- `.../activation-first/summary.json`：真实两输入与许可/Task/Core/Outbox原始证据。
- `.../overlay-lock.json`、readonly `money-profile.json`：部署变体绑定；允许替换的是controller，六JAR及基准支持副本未改。
- 最终W提交在同目录 `handoff-commit.json` 与git log核对；本文无法自引用自身提交号。

### 留存的原pending：未发第三输入

```text
sid          pgd1030prepare1
leafTask     1a80d106-c9b9-47fe-81da-d21f4d2cbb37
toolCallId   call_124c53413fd3483283f529e6
operationId  op-20czpoolxo-1
attempt      1
permit       PREPARED，TTL=-1
事实         两条TURN_WAITING_USER，均SENT
```

交接只读TTL快照：叶Task/Core blob均603410秒（2026-10-30 00:40:46 +08:00），资金许可无TTL；以后以实时读回为准，不为维持样例而刷新TTL或补写key。

接手先只读验证其仍存在；不要为了探活先发确认/取消、调用consume、换sid或清Redis。`bodyCount=NOT_PROVEN`，本轮没有把轨日志/固定DEMO回执当独立body计数。

## 3 完整遗留总表

| 队列/案 | 状态 | 未关闭内容及权威 |
|---|---|---|
| D1-RB | 已完成（1030接力，见《HO1030-RB受控回退演练报告-1030》与79§11.28.1） | 原文"NOT_RUN/旧controller已保留"为历史：现场26进程已被宿主回收，回退通道按git a48506a^源重建并完整演练（新→旧→新、守恒、守卫、负控全过）；D1整体转CLOSED |
| SCT06 / D2 | FAIL / OPEN | 新候选跨叶query/stream、原UI确认/取消/持久重启、实际body与故障许可、精确Tool/Trace/Replay；79§11.28/测试§38 |
| JR04 leaf/全Redis丢失 | NOT_RUN | 原root Task删除HTTP已证；leaf/整库丢失不可被它代签，不能自动重建许可或新造成功 |
| 回复/模型波动旧问题 | OPEN | 原seq2取消与seq3 fallback不同turn；须同request/turn/trace/DOM对齐，单次新sid好转不关闭原缺口 |
| M02-R1 | OPEN，测试增强 | typed descriptor numericCode/isRetryable等全字段矩阵；现有code已测不等于完整descriptor已测 |
| EVT10 / R35-E01..05 | NOT_RUN | 时间坏值/空集/分页/串行及重叠重复/第二owner负控，再五原生轮源到平台对账；旧44条起点0不签 |
| EVT12 / R35-M01..05 | NOT_RUN，待实现 | 生产MeterProvider/reader/exporter及诚实exporting、唯一rail、单位/桶、flush/失败/Fact/Query/UI；不是必须等目录才可开发 |
| SCT03 / G-M01 | NOT_RUN，局部门 | 工具目录提案编号AGT018/019已占、设计80重号先返工；无冲突提案形成后再求批准；目录前准确缺源 |
| R35-C01..04 | OPEN | 保留CAS-new实现；强制双空读、真实Redis双客户端/TTL/索引/故障、旧实现兼容、目标候选影响；已有通用候选锁不等于四门完成 |
| R35-A01..04 | OPEN | 旧14条schema DEAD与原两500/INVALID_ACK分账；受控requeue由原worker精确ACK，禁止改SENT或拿手工POST代客户端闭环 |
| SCT05 / G-R01 | FAIL，局部来源门 | 真实业务拒办/分类来源提案及裁决；不是指标编号批准，不自造风险规则/码或用传输失败冒充 |
| SCT14 | NOT_RUN | 可信卡片server产卡/binding/opaque透传/action接收/原UI点击漏斗；不是THINK，SCT08不重开 |
| FE11 | NOT_RUN | 同数据双栈真实API/DOM及差分负控；不以静态页/只有8080监听代签 |
| CAR11 | NOT_RUN | 私有stage、完整候选目录扫描/差分、事务切换/失败保原、实际回退复跑；禁止就地改upstream |
| SCT07 | SKIP | 维持原条件，不转PASS |
| F终局 | NOT_RUN，94外 | 固定候选/角色及数据源、适用外部门、最终独立审核、按手册启停/回退、正式94逐案复算 |

R35共18子门：E5、M5、C4、A4，原专项尚未逐门签。封存时14条DEAD为UNSUPPORTED_SCHEMA；当前状态须再按原ID/源库逐条核，不把快照当实时状态。原始两500定位不到就OPEN，不拿r33tool事件代替。

既有Runtime/API源修复、PG-A存储、PG-B接线、HTTP及组件两崩溃窗、PG-C锁和D1-ACT不重复列成待重修。正式SCT04 R32 PASS不撤；但新候选影响回归仍单做。PGC剩15个skip按模块分列（2/5/4/4），适用性在F明确，不写成已运行。

## 4 剩余详设与实施顺序

### 4.1 先D1-RB：操作回退，不发资金消息

1. 快照当前新/旧controller身份、13角色、冻结制品、原pending/Core/SDK Task/许可及两WAITING行；核新controller/profiles SHA。
2. 经**新native/control**受控stop新13，保存每个previous真实exit；不kill未知端口所有者。
3. 经**旧native/control**start旧13，核旧artifact、Agent card、根新进程的transfer发现、UI/backend/collector就绪；不重建、不覆盖旧数据、不让新pending在旧Redis上冒充恢复。
4. 再stop旧13、start新13；新controller持有的参数应仍是transfer-only，Redis仍16382/AOF always。返回新窗后原pending/原许可/两WAITING事实应守恒，不发第三输入。
5. 两边cache/control ID都create-only新ID；start/restart的RUNNING_AT_CHECK不算应用就绪。失败保留局部退出/新owner及清理记录，禁止重复执行同ID动作。

这验证回退可运行，不等于CAR升级回退或F整包完成。开始前须完善该演练的独立驱动和失败负控；现有`switch.py`是一次性已执行切换脚本，**不得盲重跑**。原native_recovery_restart只作参考：先审其全库snapshot假设，资金门应核本sid必要键，不靠全库空/零数据判定。

### 4.2 D2：先补原生body观察设计，再实跑业务验收

原生独立body观察是尚未冻结到具体公共接入API的设计点，不能假称所有方案已经冻结。边界合同已冻结：DEMO/transfer-only、原BankTools函数内部进入与真实返回、关联原Task/op/call/attempt、单独原子计数；只观察，不决定准入、不重放Map，不得因记录I/O失败改变资金逻辑，缺计数源必须UNKNOWN而非0。

接手先检查真实BankFactory/工具注册公共扩展点，用真实组合根目标测试证明观察点已进入原函数；可参照现测试Map取参＋StackWalker，但**不能直接把src/test策略搬成生产HOLD或把caller前计数当body**。若须JVM instrumentation或新增部署形态，应先在79补选型/源锁/失败行为，再实施，不能悄悄把运行时变体当原候选。只读upstream/Core保持；新增Java依赖/行为后必须新fresh和新release，不能补丁塞入已冻结包。

观察点确认后：

1. 先把当前pending快照作为确认或取消其中一腿；另一腿从新sid真实生成等待再沿该sid恢复。哪一腿先执行要在case定义中写明，不能发错第三输入后换sid掩盖。
2. 确认body1/取消body0；原operation/call/attempt守恒、真实CANCELLED码源、不造成功receipt；业务取消与运行取消率分离，每个**被受理**输入结算一次，原WAITING字节不变。终态Task被SDK拒绝的重复消息不强造新业务事件。
3. 根/叶停后，再同目录Redis持久重启，原Core pending/Task/capture/许可联合恢复；同sid原UI继续。错误绑定、缺capture、存储不可达、CONSUMED、叶Task/整库丢失都必须拒绝重授；真实故障位只能由独立operator配置/夹具注入，不从用户文本触发。
4. 两实际崩溃窗现有HTTP证据保留，不扩签原生：若补原生窗口，应在生产consume之后/body之前及原body返回未ACK精确注故障、真实硬退出并恢复。永久CONSUMED代表可能已执行，不靠lease接管；Core typed pending清除的已证行为不改称“持续HOLD”。
5. 新候选query/stream确认后停叶：根FAILED、REMOTE_UNAVAILABLE、ERROR无COMPLETE、原WAITING不吞；守卫UNCERTAIN须叶及根typed/code关联，不从文案提码。若跨叶丢码，在第一边界RED后修Runtime/adapter，再新候选，禁平台/UI反写。
6. 以本次输入可信trace核恰一结果应用tool.a2a_delegate ERROR、dispatch ERROR、正确父链/执行身份；成功反向OK且其它Span无污染。复用`test/observability/fixtures/jiuwen_n9_review/NativeToolSpanOracle.java`，再原Trace/Replay/API/浏览器同turn核对，不用H2有行替代原UI。

### 4.3 R35与其它独立包

严格按[新增三批专项](../reviews/observability/Jiuwen-Java高码-新增三批专项审核与修复计划-R35-1028.md)逐门，详设79§11.10、测试§18保持；这是独立队列，编号不可与R34/R36-A重用。

- **E**：先把严格时间/完整性/owner oracle固化test，再负控和五真实轮；“结构”“源owner”“adapter新增0”三个不同结论分别给证据。
- **C**：先强制双空读RED，再两个独立Redis客户端/重启/TTL/索引/兼容；保既有CAS-new，不重复实现。
- **A**：先只读清单/一致性备份、receiver owner/ACK dry-run；最小本地条件requeue须原DEAD+原ID+payload SHA匹配，由原worker投递，真实正确ACK才SENT。每条源/receiver分别判定。
- **M**：先锁实际SDK版本/接口、默认关闭/实例隔离/lifecycle/真实exporting定义，再生产provider/reader/exporter/rail。SDK→OTLP→collector→Fact→MetricQueryPort→UI各有证据。只对已批准RUN005单位/桶/唯一owner先做对账，工具目录局部未决不拖全局。
- **SCT03**：先查现catalog并形成无冲突ID/owner提案，再请主人裁决；旧AGT018/019及重号设计80提案不能直接提交批准。不用findFirst掩盖双scope冲突。
- **SCT05**：先真实拒办来源/规则与码提案。外部无源如实FAIL/局部待裁决，不新增玩具风控引擎偷改范围。
- **SCT14/FE11**：沿79§6/§7原65用例。唯一server factory、trusted turn/独立issuer、opaque原样透传，MAC/ACL/过期/重投/跨系统负控和receiver-first；原UI真实click漏斗，随后同数据两栈API/DOM差分。仅声明本UI patch及完整实际输入，不代整棵dirty树。
- **CAR11**：沿79§8，先复核baseline/candidate完整源锁与私有stage，扫描后再事务化切换；失败保原、实际回退后复跑。不能先删旧目录、制造差分或改只读快照。
- **F**：各正式案按原门签完，逐项确定skip/外部门适用性；核源/二进制/PID/DB/UI/网关/launcher关联、独立整包审核、按手册启/验/回退，再机械展开逐案复算94。只签实证，缺源保留状态。

### 4.4 小项与旧回复问题

M02-R1只补numericCode/isRetryable及descriptor其它受控字段在query/stream的完整断言，保关态/成功反向；若无生产缺陷不改生产。旧回复问题先对齐原request/turn/trace/DOM：seq2取消与seq3 fallback分账；一次不同sid模型好转不能关原问题。必要时用确定模型桩重建同输入上下文对照，区分工具结果传递、模型总结、SSE转发、UI渲染，不泛归“模型波动”。

## 5 可对照执行的测试矩阵

本节新增接力编号，仅组织遗留，不扩94。每个编号均要求目标/负控、真实exit、源码/制品/输入身份和报告；完整断言补在配套测试§38。

| 接力号 | 输入/故障 | 通过标准 | 未通过处理 |
|---|---|---|---|
| HO1030-RB | 新→旧→新，资金输入0 | 实际exit/新owner、旧新各就绪、guard参数/AOF及原pending守恒 | 停止继续业务，保部分回执，不杀未知者 |
| HO1030-BODY | 原函数内观察/记录源故障/仅caller计数负控 | 真进入/返回关联同原身份，缺源UNKNOWN、不得影响业务 | 接入点未证则设计OPEN，不写0 |
| HO1030-CF | 原UI确认/取消、重复输入 | body1/0、原操作、取消四元组、单输入结算及WAITING保留 | 源头RED，不拼两sid冒充恢复 |
| HO1030-RS | 原pending停根/叶/Redis再恢复 | 同sid/Task/Core/capture/许可真实读回，字段不重造 | 错绑定/缺源受控拒绝，不能重授 |
| HO1030-MF | 不可达/已CONSUMED/两崩溃窗/双owner | body不重入、永久许可不改、真实退出/受控码 | 无业务幂等查询则待裁决，不造成功 |
| HO1030-JR | 删leaf Task/整Redis丢失 | 真实HTTP受控拒绝，无新执行/假事实；原root门不代签 | 来源未知保OPEN |
| HO1030-SP | query/stream失败及成功反向 | 同码、单终态、精确Tool/dispatch/父链/Trace/Replay | 首丢边界修，新Java则新候选 |
| HO1030-RESP | 原取消和fallback两turn | request/turn/trace/DOM逐项同源；结论与实际层一致 | 不以新sid单次好转关原问题 |
| HO1030-M02 | typed失败/关态/成功query/stream | descriptor全受控字段完整、不泄原文 | 仅测试缺口不顺手改生产 |
| R35-E01..05 | 时间/空集/截断/多owner/五轮 | 原专项逐行准出 | 结构绿不能代owner绿 |
| R35-C01..04 | 双空读/真实Redis/故障/兼容/候选 | 原专项逐行准出 | fake单胜不代分布式 |
| R35-A01..04 | 原清单/ACK/DEAD条件重排/重启 | 原专项逐行准出 | 不手改SENT/不新事件代旧 |
| R35-M01..05 | noop/关闭/唯一rail/OTLP/双路 | 原专项逐行准出 | 缺源不填0/不双计 |
| N9-RF01..04 | 真实拒办来源/假码负控 | approved原源原码，Runtime/业务终态分清 | 无源SCT05保持FAIL |
| N9-UI01..10、N9-FE01..06 | binding/跨域/重投/点击/双栈 | 原79及测试原案 | 只组件绿不签原生 |
| N9-UP01..07 | 私有stage/扫描/切换/回退 | 原79及测试原案 | 失败必须保原目录 |
| N9-FG01..06 | 适用门/独审/启停/94复算 | 最终逐案证据齐备 | 总体未关闭 |

## 6 安全接手与复跑入口

先读、再实测git/PID/创建时间/制品SHA；文档PID仅交接快照。不要清理活库/WAL、原AOF、pair keys或唯一失败证据，不重跑一次性switch.py。新旧controller控制目录不同，动作必须新alnum ID、原子publish、精确读回并验证实际退出；`DONE`不等于应用就绪。

只读/隔离自测命令：

```powershell
C:/Python312/python.exe -m unittest discover -s test/observability -p jiuwen_money_profile_test.py -v
C:/Python312/python.exe -m unittest discover -s test/observability -p jiuwen_native_*test.py -v
C:/Python312/python.exe -m unittest discover -s test/observability -p jiuwen_money_native_activation_test.py -v
```

`jiuwen_money_native_activation.py`会发送两次业务输入，**不要用现sid盲重跑**；当前交接身份用只读reader/许可/Outbox核对即可。完整历史HTTP/CRASH脚本自己建专有JVM/Redis，相关类路径依赖必须在构建后固定，禁止并行install替换JAR。

如果宿主已回收新进程：先核prior supervisor和所有prior child的PID/创建时间均已退出，不能一边旧owner活着一边resume。保持原新data/profile/Redis端点，使用只读overlay控制器的`--resume-data`恢复；不得重跑switch或重复制活库。例（只有归属前置条件成立后执行）：

```powershell
C:/Python312/python.exe D:/GitHub/closures/bank-result-consumer-1019/releases/r36-money-deploy-1029/run-jiuwen-native-window.py --release D:/GitHub/closures/bank-result-consumer-1019/releases/r36-money-candidate-1029 --money-profile D:/GitHub/closures/bank-result-consumer-1019/releases/r36-money-deploy-1029/money-profile.json --data D:/GitHub/closures/bank-result-consumer-1019/evidence/r36-money-deploy-1029/native --workspace C:/Users/Administrator/.codex/worktrees/jiuwen-integrated-1025/mobile-ai-bank-demo --closure D:/GitHub/closures/bank-result-consumer-1019 --vault D:/GitHub/mobile-ai-bank-demo --database D:/GitHub/closures/bank-result-consumer-1019/evidence/r36-money-deploy-1029/native/db/observability --redis-port 16382 --resume-data
```

source/profile/UI SHA或manifest不符要停在受控错误，不能删检查凑恢复；恢复后再次核实际Redis CONFIG、原pending、许可及两WAITING，不能只见端口就继续资金输入。

构建工具：Python `C:/Python312/python.exe`，JDK `C:/Program Files/Java/jdk-17`，Maven `D:/Program Files/apache-maven-3.9.16/bin/mvn.cmd`，私仓closure/repository。PowerShell含复杂引号/JSON/变量采用单引号here-string管道；dotted `-D`参数整体引用或Python subprocess参数数组。不用Test-NetConnection，不按模糊cmdline跨域批杀。

## 7 直接给下一AGENT的提示词

```text
接续Jiuwen Java收口。先读00索引、79最新§11.27/11.28、测试§37/38及《Jiuwen-Java高码-PGD1收官与完整任务移交-1030.md》，再核实际状态；不要从早期86或“已重签”起步。正式94=85/2/6/1，SCT06/SCT05仍FAIL，SCT04仅R32原签保留。

W=C:/Users/Administrator/.codex/worktrees/jiuwen-integrated-1025/mobile-ai-bank-demo；closure=D:/GitHub/closures/bank-result-consumer-1019。Rbe6f5188/S604557807/Coreac367478，PG-C六包r36-money-candidate-1029；生产controller源a48506a，SHA绑定部署overlay r36-money-deploy-1029，只有transfer启用。最终W文档/测试提交查git log及evidence/r36-money-deploy-1029/handoff-commit.json。

D1-ACT已证真实PREPARED；当前新13角色在evidence/r36-money-deploy-1029/native，Redis16382/AOF always。旧r36-sse/native的13角色已exit，旧controller空闲保留回退。先核PID+创建时间/制品SHA，不能凭旧PID或端口直接杀。不要重跑一次性switch.py，不动密钥、旧DB/AOF、旧release。用户已授权必要服务控制和普通修补，无需逐步重复问。

留存sid pgd1030prepare1，leafTask 1a80d106-c9b9-47fe-81da-d21f4d2cbb37，toolCall call_124c53413fd3483283f529e6，operation op-20czpoolxo-1，attempt1，PREPARED无TTL，两WAITING均SENT；交接未发第三输入。先只读快照，勿自动确认/取消/换sid。

先完成HO1030-RB受控回退旧窗再返回新窗，保存真实exit/就绪并保原pending。随后冻结原生body观察公共接入点（目前具体API尚需验证，caller计数不算body），再D2同候选原UI确认/取消/持久恢复、query/stream跨叶同码、原生故障资金门、精确Tool/Trace/Replay。测试日志不能作准入/HOLD；CONSUMED无业务查询时待裁决，Core pending清除不可改称保留。新增Java后重fresh/新候选，不覆旧包。

R35的E5/M5/C4/A4共18门独立未签；M02-R1、旧回复跨turn问题、JR04叶/整库丢失另挂。正式未闭8案为SCT05/06、EVT10/12、SCT03/14、FE11、CAR11；SCT07保SKIP，F在94之外。AGT018/019已占，先返工无冲突目录提案；真实拒办源另提案，不新造规则/码。独立队列可推进，不全局等批准。

按设计→测试目标RED→最小修→相关fresh→同源原生→报告逐门完成，更新00/79/测试/计划/遗留总表。保失败原件，skip分列，层级不拼绿。交接报告明确回退演练和D2未跑，不从D1或组件两崩溃窗签SCT06。完成真实独立条目后再如实汇报。
```
