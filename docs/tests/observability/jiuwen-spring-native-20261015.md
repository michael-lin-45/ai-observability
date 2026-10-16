# 旧 Spring 原生业务链路复验（2026-10-15）

## 1015可靠事件自动对账及停机后复核（本地子条件通过，完整原案仍待）

在既有原生并行E2E中增加只读Outbox→Inbox/Fact对账：SQLite reader仅投影eventId、producer、session、sequence、event type和status，不读取payload_json；H2只执行按system/producer/session限定的SELECT。比较源SENT、Inbox PROCESSED、Fact COMPLETED，核eventId集合、复合身份、序号、system和Trace一致。源SQLite及H2必须位于owned `tmp/test/`。

新合同先RED后GREEN：JS 4/4，Python reader 3/3；相关Spring evidence测试合并定向8/8，启动器独立8/8，E2E脚本语法检查通过。测试暴露并修正了Windows下SQLite连接句柄未关闭导致临时库无法清理的问题。完整Node观测测试曾以47通过/3失败结束：两项缺显式H2/构建目录输入，一项启动参数用例在并行负载下超时、单独重跑8/8；Python全目录收集因本机缺`psutil`、`openjiuwen`、`openjiuwen_studio`而7项错误，本包reader定向测试仍3/3。未安装依赖、未修改这些既存失败项。

本轮没有重启手机UI/业务服务，也未发送Provider请求。在线E2E中的自动探针仍只作在线一致性诊断；另新增的停机后runner对既有真实原手机UI run复核了停机身份和源/平台事件。该次既有run的root Spring、Collector、mobile均由PID、路径、启动时间核验停止；`state.json`停机时间为`2026-10-14T17:49:18.9210827Z`，runner重读时三项原进程身份均不存在。停机后SQLite Outbox 1条`SENT`、平台Inbox 1条`PROCESSED`、Fact 1条`COMPLETED`，event ID哈希、system/producer/session/sequence和Fact Trace一致。结果写入ignored `tmp/test/jiuwen-next13-20261014/spring-native-auth-rag-1015-service-name/poststop-readonly-reconciliation.json`。这闭合一个已发生真实UI run的“停根服务后取证”子条件，但不是本轮新业务E2E，也未满足完整TC-REG-03；不新增正式PASS，164/41/24与TC-REG-03 OPEN保持不变。

H2 `AUTO_SERVER=TRUE`不支持与`ACCESS_MODE_DATA=r`同时使用。本次保持existing owned副本AUTO_SERVER连接，要求精确`IFEXISTS=TRUE`并只运行固定表/列、按身份限定的SELECT；因此报告为SQL只读查询，不宣称H2连接级只读。实现中一次文件级只读连接尝试被H2拒绝，未执行任何DML。

新增runner `test/observability/fixtures/spring-native-poststop-reconciliation.mjs`及11个行为测试；完整Node观测套件在显式设置本机H2 JAR和投影构建目录后68/68、exit 0（82.45秒）。它复核既有样本，不会自动停止进程；只有发现持久停机时间、身份校验停机标记、晚于停机的summary且原PID/path/start身份均不存在，才开始查询。另拒绝H2 INIT及其他非白名单URL选项，并对phase、状态、summary、SQLite、H2数据库文件及结果输出做规范真实路径校验，避免junction/symlink越出owned `tmp/test/`。原Python全目录此前因缺`psutil`、`openjiuwen`、`openjiuwen_studio`的收集失败仍未重跑，也未安装依赖。

安全加固证据：新行为反例先RED后GREEN 5/5，其中H2 `INIT=RUNSCRIPT`会在连接时执行脚本，依据[H2官方数据库功能说明](https://www.h2database.com/html/features.html)拒绝此类未允许URL设置。该规则属于本地诊断工具边界，不改变H2连接级只读限制；实际H2仍通过owned AUTO_SERVER连接执行固定身份SELECT。真实停机后复核重复运行成功，source SENT、Inbox PROCESSED、Fact COMPLETED各1条且身份/Trace一致。没有重跑原手机UI或Provider，不新增正式PASS，TC-REG-03仍OPEN，正式164/41/24不变。

## 1015 后续本地包：负样本启动准备与根工程回归

为避免再次把“测试期望的模型名”误当成已传入服务的运行配置，增加可复用 PowerShell helper：未指定时不覆盖本地provider配置；显式值仅接受受限模型标识字符，并作为Spring property注入；空值与非法参数各有行为测试。8项启动器测试通过，helper与当次隔离启动器PowerShell语法解析通过。此包没有启动Spring/Collector、没有发送provider请求，因此不产生REL-018 failed事实，也不解除凭据轮换门。

根工程之前记录的两个失败已复现并收口：Collector配置测试改为验证当前`transform/content_mask`和值级trace脱敏合同，并要求日志通道删除`ai.io.prompt`/`ai.io.response`；ChatService不再将可逆Base64异常正文写入日志，仅记录异常类型。先前失败分别命中旧配置名/旧字段假设与异常正文日志。迭代目录定向回归9/9，随后默认fresh根工程全量374测试、0失败、0错误、0跳过，BUILD SUCCESS，Maven exit 0；全量日志为`tmp/test/root-full-1015-next-package.log`。

观测侧Node测试首跑因未提供既有H2 JAR与Trace投影构建目录，在两个测试模块装载前失败；用本机已存在依赖/构建产物显式设置这两个输入后，完整`test/observability/*.test.mjs`为53/53、exit 0（94.34秒）。正式164 PASS / 41 NOT_RUN / 24 BLOCKED及TC-REG-03判定不变。真实REL-018 provider负样本仍需用户轮换已暴露的本地凭据后再跑。

## 最新补记：REL-018隐藏raw operand实现与原生重测

后端实现已落地：`legacy-default-v1`精确映射到私有ID，OTLP monotonic Counter Sum进入system-scoped `metric_fact`，仅保留bounded tags和profile provenance，重试幂等；REL-018读取raw事实且不再Span回退。定向批次36/36、raw专项6/6，默认fresh后端全量227份Surefire XML、1265测试、0失败/错误/跳过，BUILD SUCCESS；H2读取器4/4。正式ID数、REL-018公式、TC-REG-03判据均未改。

隔离owned副本本轮使用fresh后端class目录和H2历史副本，`OBS_RETENTION_DAYS=0`且未触共享库。原手机UI、Spring业务服务及Collector真实启动，原生页面请求产生3个成功模型span；只读SQL在近5分钟窗口读到`__raw_llm_call_started`共37行、聚合值3、2个source series，source为`otlp-map-2026-10-15.1`。该窗口没有`__raw_llm_call_failed`。Playwright JSON显示1项unexpected；用例在“真实provider ERROR span”断言失败，因此后续REL-018查询API和页面断言未执行。定位为启动器未把用例期望的不存在model覆盖传给Spring服务，实际运行仍走正常模型配置。这是负样本未被触发，不等价于raw失败映射已通过，也不说明产品有failed原始点。

首次执行的runner另将`NO_COLOR`被`FORCE_COLOR`覆盖的提示当作PowerShell native-command error；虽然Playwright JSON完整，但调用脚本退出码为1，下一轮应清理该色彩变量告警以免混淆测试状态。配置检索过程曾意外把本机provider key打印到工具输出，已通知用户按已暴露处理并轮换；没有在此报告复述。当前phase的Spring/Collector/手机UI经PID、可执行路径和启动UTC校验后停止，H2历史与失败证据保留；凭据更新前不再发送provider请求。

**本次证据**：`tmp/test/rel018-backend-full-final-1015.log`、`tmp/test/maven-targets/observability-backend/target-20261014-202952/surefire-reports/`、`tmp/test/jiuwen-next13-20261014/spring-native-rel018-native-20261015b/browser-rel018-native-e2e-r1.json`、同目录`failure-spans-r1.json`、`success-control-r1.json`、`raw-counter-fact-summary-r1.txt`及`state-stopped-after-credential-alert.json`。原生根Spring构建`target-20261014-204447`使用`-DskipTests package`且BUILD SUCCESS，只作本地E2E运行制品，不是根项目完整测试签收。负样本、raw failed事实、派生API及页面仍未验证，TC-REG-03保持NOT_RUN；正式台账164 PASS / 41 NOT_RUN / 24 BLOCKED不变。

## 结论

> 本节和其后的初始报告段落记录首次原生链路复验时的状态；REL-018代码实现后的最新状态以本报告最前面的“最新补记”及72 N.33.6执行记录为准。

真实原手机UI的产品解读在隔离栈完成。浏览器E2E为2/2：真实业务请求、RAG/Graph、指标事实与Replay均与本轮新session绑定；源SQLite Outbox到平台H2 inbox/fact event按eventId和复合身份逐项一致。页面截图已目视确认。后续REL-018真实provider成功/NotFound负样本及Span派生API/页面已有证据，但raw `llm.call.*` counters尚未进入治理metric_fact。用户已选择保留raw门槛并批准隐藏内部操作数实施，Span替代不采用；该实现与原UI复验尚未完成。

本段是REL-018实现前及E2E-094末次页面复验前的阶段结论，保留作历史记录；后续结果以本报告“最新补记：REL-018隐藏raw operand实现与原生重测”和“E2E-094末次隔离页面复验”为准。原句中的“成功/失败provider样本已实测”只指span层，不代表raw failed事实；原句中的“E2E-094仍NOT_RUN”已被后续1/1页面断言通过更新。可信服务端交易receipt、旧图动态路径/全场景及18文件/102整批仍未完成，正式验收保持164 PASS / 41 NOT_RUN / 24 BLOCKED。

## 构建门

默认fresh Maven `package`目录`tmp/test/maven-targets/root/target-20261014-170840`生成79份Surefire XML：374测试、2失败、0错误、0跳过，exit 1。失败项为`ObservabilityConfigurationTest.collectorDemoConfigurationUsesTheSafeAuthoritativePipeline`和`TelemetrySourceLeakGuardTest.productionSourcesDoNotUseKnownRawTelemetrySinks`；因此没有完整测试绿证据。

随后默认新时间戳目录`target-20261014-171258`的`-DskipTests package`成功，仅供隔离原生E2E使用，不作为全量测试或发布制品。制品路径、SHA-256、大小与构建开始UTC记录在phase `state.json`。

## 实际链路

- 原手机UI `POST /api/bank/chat` HTTP 200，SSE达到完成态；Playwright未拦截或mock业务请求。首案9.065秒，总浏览器套件11.6秒。
- 本轮Trace精确匹配system/session，包含真实`RAG:retrieve`、`RAG:rerank`；graph definition为5节点/6边，并有同一GraphRun的3条显式GRAPH_NODE执行事实。
- 指标batch HTTP 200，`applied_systems`含`mbank-demo`；RUN-006、RUN-007、QLT-011均FRESH并各有非零样本。H2同窗核到RUN-006/RUN-007各1条OTLP raw事实，以及原始`__RAG_HIT_RATE__`信号1条；QLT-011由该原始信号按既有SQL投影派生，不应要求存在同名原始metric_fact。
- Source `session_outbox`本轮event为SENT、attempt 0；平台`session_event_inbox`唯一行是PROCESSED，`session_fact_events`唯一行是COMPLETED。eventId、system、producer、session、sequence相同，fact traceId及Replay turn traceId均等于同轮Trace；Replay HTTP 200。
- 原生手机页面截图为完整业务会话布局；本轮测试启动器只把Spring `application.name`设置为已登记的`mobile-ai-bank-agent`，不修改平台身份映射或ACL。

## 可信金融 receipt 来源审计（只读，未签收）

- BankingPort声明返回MockBankingService.TransferResult；Demo默认服务MockBankingService由本机毫秒值生成TXN演示流水号并直接返回success=true，未请求真实银行，也没有结算存储。
- WealthPurchaseGraphConfig的purchaseReceipt只读取graph state中的状态/订单字段并组装SSE展示文案。其方法名为receipt不构成权威交易证明。
- BankController在SSE结束后调用SessionBridge；SessionBridge按Agent turn status发布TURN_COMPLETED/TURN_FAILED及安全摘要。SessionEventType没有金融交易终态类型，SessionEvent没有专用receipt identity字段。
- 因此可信receipt来源不在观测平台，也不在旧Spring Demo现有默认服务。继续验收需要业务侧提供真实交易服务与受信receipt publisher，至少能对齐operation/receipt身份、最终状态、发生时间、trace/session，并安全幂等进入可靠事件；账户/卡号、余额细节或原始对话不得进入遥测。当前不改业务逻辑、不签receipt或TC-REG-03。

## 隔离与保全

业务端口18880/18882/18883仅环回，遥测及会话事件写到owned平台副本19490/19492/19465。此轮没有启停共享栈、没有清库/reset、没有修改历史事件。根Spring、Collector与原手机UI在结束后经PID、可执行路径及UTC启动时间验证并安全停止；隔离H2副本和运行证据保留。

首轮401/DEAD失败行不改写。第一轮及本轮两个新session均实现源Outbox SENT到平台event身份对账；ignored证据目录保留浏览器JSON、源Outbox SQLite、平台H2以及启动/停止状态。

## 下一步未闭环项

1. REL-018：隐藏raw operand实现已完成，fresh后端1265/1265通过；原生正向调用已对账started事实。下一步是凭据轮换后用真实无效model覆盖复测provider NotFound、failed raw事实、REL-018 API及页面。本轮启动器没传model override，故失败span与其余断言均未执行；不得沿用本条原先“仍缺映射”的旧阶段描述，也不得以controller强制异常或手写metric代替真实provider失败。
2. 金融receipt：当前Demo MockBankingService、SessionBridge及浏览器`ACCEPTED`均不是可信资金终态；需要业务后端受信发布者或明确标记为外门。
3. Trace功能性首屏5秒门已由正式owned副本browser 9/9证据满足：首行3827ms、列表API 977ms、单次列表请求；当前254项前端输入SHA逐项一致，复用该证据而不重复跑。OS冷磁盘性能仍是独立未验门。旧图补测见下节：092/097及094真实页面断言均通过；094只证明该历史候选的L0/L1/TransferGraph扁平展示与无慢徽标，不能证明businessRuns边执行或动态路径，旧图全状态兼容仍OPEN；原18文件102整批继续按原判据执行。
4. 修复/复核两条Maven测试失败后，再做一次默认fresh全量与最终独立审核；不把本次`-DskipTests`制品当release。

## REL-018 真实 provider 复验（先前运行阶段的部分通过；不代表本轮raw门）

> 以下记录的是隐藏raw operand实现前的一轮真实provider取证，跨度来源和Span派生API仅作历史上下文；raw `metric_fact`的最新状态见本报告最前面的补记。

- 成功对照来自原手机UI真实provider调用：同一已登记system/producer下3个模型调用span均为`UNSET`，无controller异常注入。
- 负样本将 `wealth-interpret` 单模型标识覆盖为故意不存在的哨兵值，endpoint和credential保持不变；原手机UI请求仍为HTTP 200/SSE，但该模型span为`ERROR`、`error.type=NotFound`，与请求时间和本轮session精确关联。未推断或记录provider HTTP状态码。
- API返回REL-018 `FRESH`，source为`sql-derived:__raw_llm_call_failed,__raw_llm_call_started`。最近5分钟点为1/3，样本数3；页面选择`mbank-demo`后24小时加权值11.11%，由页面自身同scope batch响应计算并与卡片一致。最近5分钟33.33%与24小时加权11.11%使用不同窗口，不构成显示偏差。
- 该`sql-derived`名称不是raw-counter事实证明。代码路径`RecordingRuleDerivedQuery`的SQL fallback读取授权范围内LLM spans并重建started/failed operands；调试metric names响应为`legacyDualWrite=false`且无LLM raw names。当前Collector累计accepted/sent均为8799、refused为0，但采集成功不等于平台已把这些counter治理映射并持久化为metric_fact。
- 最终浏览器结果`rel018-finalcheck2-1015`为1项失败；Trace/provider、API freshness、system scope及页面数值断言均通过，唯一失败在raw started counter必须出现在治理查询路径的断言。原始失败日志、Trace摘要、API JSON和截图均保存在ignored phase目录，不清理、不改写。临时Spring/Collector/原手机UI已按phase PID、可执行路径、启动时间验证并停止；owned观测副本保留。

## 可复核产物

所有运行期产物保存在：`tmp/test/jiuwen-next13-20261014/spring-native-auth-rag-1015-service-name/`。主要文件为`browser-auth-rag-1015-service-name.json`、两案的`native-source.json`/`native-metrics.json`/`native-rag.json`/`native-replay.json`、`original-mobile-rag.png`、根Spring/Collector日志和`state.json`。凭据未写入报告、命令参数、截图或manifest。

## 历史Spring图定义与旧图UI场景（部分通过，正式门未签）

- 在owned副本只读读取7条真实`mbank-demo`历史Trace，覆盖definition规模1/2、5/6、6/7、8/9、11/12及COMPLETED/WAITING_USER两种终态；页面展示图定义节点，代表截图已目视。矩阵原始摘要保存在ignored `tmp/test/jiuwen-next13-20261014/legacy-graph-native-matrix-1015r4/summary.json`。
- 七条样本均无`businessRuns`边执行证据，因此仅验证了真实静态定义的加载/呈现；没有任何业务边可据此标为OBSERVED，也没有从span顺序补画动态路径。
- 自动化`E2E-092`、`E2E-097`隔离副本定向复跑为2/2通过。`E2E-094`最近100条未命中只描述阶段窗口；全历史owned H2 SELECT发现21条L0祖先/TransferGraph候选，16条含L1、9条无≥2秒span。选择器现在遍历授权系统所有分页，并筛选L0/L1/Graph和无慢徽标前提。该条记录描述浏览器启动前阶段，后续真实隔离页面断言1/1通过，详本报告末尾复验；候选SQL不单独算页面PASS，且不凭父子Span推业务路径。
- 因此旧图兼容全场景仍未签，完整TC-REG-03不变。证据目录：`tmp/test/jiuwen-next13-20261014/browser-old-graph-targeted-1015/`与`browser-old-graph-100-check-1015/`。

## E2E-094全历史分页选择器回归补记

- 只读历史查询的候选数为21条L0祖先/TransferGraph、16条含L1、9条无≥2秒span；选择器改为遍历API声明的全部授权分页，保留systemKey并按L0/L1/Graph及无慢徽标前提筛选。
- `trace-page-search.test.mjs`合同2/2通过。完整Node观测套件实际运行70项，68通过、2失败；失败是`ledger_visibility_probe`的5秒期限断言。该文件隔离复跑4/4通过，说明失败对并行JVM负载敏感但尚未证明根因，完整套件仍记FAIL。
- 当时只检测到共享9090/8765监听，因此该阶段未启动隔离浏览器且未动共享服务；此为历史快照，E2E-094末次状态见下节。正式164 PASS / 41 NOT_RUN / 24 BLOCKED不变。

## E2E-094末次隔离页面复验（2026-10-15）

- 上节是末次复验前的状态快照，`E2E-094仍NOT_RUN`已被本节结果取代。owned H2只读候选筛选发现21条L0祖先/TransferGraph parent-chain候选，16条含L1、9条无≥2秒span；SQL不作为页面证据或运行时边事实。
- 使用其中一个真实候选精确traceId，通过带systemKey的Trace列表/详情API进入真实隔离页面；Playwright断言1/1通过，确认L0/L1/TransferGraph结构可见且无慢徽标。helper行为测试4/4通过。
- 完整Node观测套件以并行度2运行，72/72通过、exit 0、153.55秒。此前并行执行的2个5秒ledger可见性失败没有复现；本次成功不证明此前失败的根因，只记录当前完整套件结果。
- 外层PowerShell runner曾因Vite根进程匹配清理错误返回非零，Playwright本身报告1 passed。随后按PID、可执行路径、启动UTC校验并停止精确自有进程树；隔离端口已释放。共享9090/8765服务及历史库未触碰。
- 页面断言通过不等于runner lifecycle清理合同通过；不据此新增正式PASS。没有`businessRuns`边执行事实，不推动态路径；keep-open旧图全场景、TC-REG-03、REL-018 raw failed事实、可信receipt、原18文件/102整批、OS冷端及最终独立审核仍OPEN，正式164/41/24不变。

## 2026-10-15 合同回归复核补记

合并复跑 `spring-native-launcher.test.mjs`、`spring-native-poststop-reconciliation.test.mjs`、`spring-native-reconciliation.test.mjs`，共23/23通过，日志位于ignored `tmp/test/native-contract-regression-20261015.log`。该批只验证启动参数白名单、停机身份门与Outbox/Inbox/Fact身份对账合同；未启动业务服务、未访问Provider或共享平台，不替代REL-018真实负样本、Java原生可靠性E2E或TC-REG-03。
