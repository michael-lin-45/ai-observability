# Jiuwen Java执行边界日志：真实出口与关联验证（1009）

## 结论

N.28执行边界日志与必要carrier/装饰兼容性返修已限定完成：文案补正后最新原入口6/6（run111652，1.3m）、零采样1/1（run111937，44.5s），两轮测试正常完成；源码、制品、Collector源/DB/API/UI/ACL及独立复审齐备。dev-jiuwen原地施工，保留其他作者dirty，不提交/推送。通用日志默认关闭，Demo显式开启；日志是有界可丢遥测，不代替SQLite Outbox可靠终态，不是全量Logback/stderr，不构成整案/生产准出。

最终截图补正已完成：原Demo文案写死“8090/固定余额模型”与验收启动配置不符，实际页面HTTP合同RED1F后只改提示段落，Demo14/14重包，再跑111652/111937。110155/110356及旧SHA保文案补正前成功历史，不当最新制品终检；最新证据另存final子目录，不覆盖旧61文件。

## 1. 修改范围与原因

| 仓/文件 | 修改原因及边界 |
|---|---|
| solution：otel/logs下Properties、Settings、Bridge、AutoConfiguration四类 | 独立opt-in日志SDK与有界batch出口；固定started/terminated正文，outcome结构化；不复制prompt/completion/异常/凭据；非法身份整项拒记而非变造另一身份 |
| solution：OtelJiuwenCoreAgentHandler及OTel/SessionEvent配置工厂、装饰器、AutoConfiguration.imports | 真实执行前捕获Span/session/task turn，异步终态使用同一材料；缺可信载体不读共享session槽或外来Scope。精确默认类才装饰；原构造注册器和null保留，已start/hosted者fail-fast |
| solution：HttpRequestSpanFilter | 真实Span记录为服务端request attribute，不接受客户端JSON/metadata/header造内部载体；旧trajectory rail并发仍独立开放 |
| solution：.gitignore | 原全局logs目录忽略会藏掉新源码；只豁免指定Java源目录，不豁免运行日志/秘密 |
| runtime：ServeRequest、MVC、A2A controller/context/adapter | 非JSON入出、非toString的transient opaque观察载体；server attribute→ServerCallContext.state→内部DTO守恒，不新增spec对OTel依赖 |
| runtime：JiuwenCoreAgentHandler | 原agent/middleware/external的只读hook及同步pristine检查；不以容器另一bean替换构造自有依赖，不重建已进入生命周期的对象偷Runner所有权 |
| runtime：Demo application-observability.yml、static/index.html与DemoBalancePageTest | 仅Demo显式开启logs；页说明不写死端口/模型，以实际启动配置为准；实际HTTP断言先红，手填/余额/跳转行为保留。缺图、未知用户、token缺源不补造 |
| platform仓：制品守卫/runner、独立logs Collector fixture及浏览器测试 | 四模块ABI/SHA预检，独立原始文件和平台出口；源/DB/API/UI/ACL实测；取消按turn与对应trace/outcome逐条比对；无平台生产代码或前端修改 |

actual baseline：runtime0.1.3、solution0.1.2、core0.1.16、A2A1.0.0.Final、effective OTel1.64.0；不升级共享SDK。配置与隐私合同见[专项实施方案](../../plans/jiuwen-resume-20261004/java-native-logs-next.md)及72 N.28/R-85。

## 2. RED与返修

1. 实际handler+内存SDK最初4例3F/0E；关闭出口原已通过，normal/failure/privacy无实际日志，后补最小实现。
2. HTTP/gRPC真实loopback出口、路径/headers/非法配置、网络拒绝与队列满不改业务结果。一次错误判据1F保留：SDK forceFlush在真实403时可能仍success，只证明队列处理，不能当远端ACK。
3. 独立P1：同session桥被B覆盖时A日志会挂到B trace，真实handler RED1F→server-only carrier。无carrier而只有共享桥保持无trace；callback外来Span不能影响捕获值。MVC/A2A反伪造和spec JSON排除进入全量。
4. 源timeUnixNano旧为0/只有observedTime，真实SDK RED1F→显式事件timestamp。新signal timeout用String在安全解析器里解析，避免Spring Duration转换异常回显输入；不泛称旧common Duration或整个应用诊断已脱敏。
5. 独立P1：logs-only丢构造自有registrar，真实Spring context RED1F→只读hook原引用保留，包括null。后续发现生命周期重置风险，真实start（隔离Runner）/真实hosted prepare两例2F→pristine检查显式拒绝；自定义子类不包裹。
6. spec及base adapters制品守卫各3个负/正例先见红，四模块陈旧/缺失不得启动；extension名称不得代base模块。第一次final预检未启动Java：实际spec与spec-ext共存被宽前缀误算2个，新增1F→数值版本前缀区分，保两依赖。守卫+runner身份最终16/16。
7. 首原入口run101222为5PASS/1FAIL，曾把“读器0、后续SQL2”误判为两出口时间差，此推断作废。retry1 run105302为4PASS/2FAIL：实际API4而SQL解析0，新增15s仍0；查实读器默认requireEventId=true丢掉无event_id日志。原SQL确有两行，日志专用解析1F→4/4，事实默认event_id守卫不变。有界等待仍保，不能降低字段一致、终态/Trace、时间断言。
8. retry2 run105835为5PASS/1FAIL：活动取消与源/SQL逐条已通过，日志测试误用指标meta包络；依既有LogQueryService明确改data.applied_systems，不改生产接口、不OR兜底。最终retry3 run110155六例通过，sample0 run110356一例通过；失败轮保tmp历史，不能悄悄改成PASS。

证据原件保在tmp/test/jiuwen-task6；编译/错误夹具失败不计功能RED。所称关闭均限定源码/行为，不证明崩溃送达或可靠日志留存。

## 3. 构建事实

| 模块 | tests / failures / errors / skipped | 实际通过 / XML | 结果 |
|---|---|---|---|
| runtime spec | 58 / 0 / 0 / 0 | 58 / 11 | reactor install exit0 |
| runtime app | 699 / 0 / 0 / 7 | 692 / 118 | reactor install exit0 |
| runtime base adapters | 197 / 0 / 0 / 11 | 186 / 30 | 最终install exit0 |
| solution extension | 519 / 0 / 0 / 5 | 514 / 79 | 最终install exit0；日志contract18、transport14全部实际通过 |
| Java Demo | 14 / 0 / 0 / 0 | 14 / 9 | forceCreation package exit0 |
| Python制品/进程守卫 | 16 / 0 / 0 / 0 | 16 / 不适用 | pytest exit0 |
| H2事实/日志读器 | 4 / 0 / 0 / 0 | 4 / 不适用 | node test exit0；日志无event_id可读，事实默认守卫不变 |

构建为无测试排除install/package，各套XML重算与退出码均已核。最终extension519覆盖先前515/511轮；app7为JDK17虚拟线程4/Redis3，base11为hosted Redis参数化6、Redis checkpointer3、Redis命令1、外部MCP1，extension5为Redis1/另起平台专项1/SkillHub3。跳过不算通过，不签整个runtime/core全部可选集成。新全量没有旧30秒fork退出强退告警；Windows跨盘Manifest dumpstream/既有warning仍可能存在，不称全部警告为零。

最新Demo SHA为fd12e5c441ef1efaf65804743b9b3f4d0e907bbcb6313ba409e42feb197b40bc。extension/app/spec/base adapters的target、本机安装与Demo nested字节SHA一致，两轮新provenance也相同；独立审核另用ZIP/hashlib核对，不只信被审守卫。[最新制品证据](evidence/jiuwen-java-native-logs-20261009/final/normal/artifact-provenance.json)与[精简测试清单](evidence/jiuwen-java-native-logs-20261009/README.md)不含原JUnit properties。旧7c7409429655505de7fea71f18d7ffddc4f2b7b1abdb44ac0f97b10ece0a2337仅为文案补正前历史。

本包无平台生产代码变更，未重跑平台backend全量；文中引用backend999属于前包历史，不冒充本轮默认时间戳构建。上列外部Java仓install/package未用固定输出目录覆盖。后续如改平台生产代码，正式签收必须按AGENTS §5不带observability.build.dir重跑默认新目录，迭代缓存结果不得代签。

## 4. 真实链路与独立审核

最新normal run111652六例包括真实A2A活跃取消、取消负例、日志纵切片、当前仓Java Demo UI、原HTTP和SSE。normal日志源2=SQL2=API2，固定started/terminated，逐条service/系统、session/turn、trace/span及源timeUnixNano对应API落库时间（两条差0ms）；可靠event1且turn/trace同值。不复制输入/输出；日志页可见2条，实际点击进入同Trace，canonical Replay显示真实NATIVE_UI_OK。原HTTP/SSE仍核三span父链、结构树/瀑布及无图定义降级；不从span顺序造图。

取消原生回合：真实WORKING且模型已开始→CancelTask→SDK canceled→SQLite SENT/SESSION_CANCELLED→平台cancelled turn。下一task同session真实完成，旧task再取消被拒绝且新task保持WORKING；源可靠event2=事实2，两turn各对应started+唯一terminated，原始日志4=SQL4=API4，逐turn trace匹配自己的可靠事件，outcome依次CANCELLED/COMPLETED。仍是先后两任务，不是原生同时活动两个task。

最新sample0 run111937为1/1/44.5s：原Demo UI真实请求→日志源2=SQL2=API2及可靠event1，日志flags unsampled、真实上下文ID存在，但Trace API404，Replay仍有真实正文；不造span。两条源/API时间差0ms。同样完整执行ACL和原日志页，未对sample0 Trace404专门点击UI关联跳转，不外推该界面矩阵已签。

两轮ACL均：仅native授权VIEWER显式java日志403、授权合集查询过滤0；改授Java后API2/原页2；同一活跃浏览器撤销Java、focus刷新后两条旧正文清除，API403、pageErrors=[]。不能只关闭浏览器再冒充同页撤权。

作者实际查看原日志页、撤权零scope页、日志跳Trace、Demo源页及sample0 Replay截图，身份/数量/缺数状态符合上述边界。最新60件另存final，旧60件保历史，合README实测121文件，见[精选证据说明](evidence/jiuwen-java-native-logs-20261009/README.md)；不提升登录state/口令/token或未过滤原始dump。

独立审查已重算XML/制品并独立执行编译carrier/registrar/time/lifecycle与纯解析合同，重算两轮对账及取消turn分组；又核final55件browser/provenance与原件逐字节一致、5件精简测试清单逐方法等于XML，缺失/差异均0。无本包未关闭P0/P1/P2。结论Ready-to-merge=Yes仅N.28及必要返修，不批准整案/生产，见[独立审核](../../reviews/observability/jiuwen-java-native-logs-review-20261009.md)。runner自有19304/19312/19321/19323正常清理；中断后收尾发现原normal状态文件READY但alive0/7、端口均无监听，不能把旧READY当当前在运行，按既有脚本恢复后的结果在§7单列。

## 5. 正式验收与遗留

正式账本仍OJ94=26 PASS/53 NOT_RUN/15 BLOCKED、T0135=29 PASS/97 NOT_RUN/9 BLOCKED，即55 PASS/150 NOT_RUN/24 BLOCKED；SP8仅后端探针。局部日志成功不自动改OJ-LOG-03（尚缺日志页直接跳session完整判据）、OJ-E2E-02或其他整案。历史JAVA07的930 rail进程内单测PASS不等于当前runtime原生两任务并行全链准出，本包不重签。

后续仍需原生同时活动任务/旧trajectory rail精确归属，非活动stream外部取消/INPUT_REQUIRED可靠等待、callback前崩溃及持续故障；原生RAG/历史污染及版本化canonical，完整目录双跑/页面业务形态/性能与逐ID验收。Finance receipt3、客户Collector10、可选外部Sink5、Studio生产6合计24外部阻断；生产ACL/TLS/可信用户及全交付审核/受保护重构另门。完整ID见[现行剩余清单](evidence/jiuwen-fourpack-20261008/formal-remaining-cases.json)。

## 6. 准备与复跑

本机环境无需重装。PowerShell7执行，账号/token只由脚本读ignored本地文件，勿拷贝到聊天/报告。normal栈须READY，跑验收时勿同时启停19304/19312/19321/19323；端口占用会拒绝，不杀未知进程。

源码变化先spec/app reactor、base、extension install，后Demo强制重包。示例使用现有mvn/java，不改变系统安全策略：

```powershell
cd D:\GitHub\agent-runtime-java
mvn -pl service/agent-service-app -am install
mvn -f service/agent-service-adapters/agent-service-adapters-agentcore/pom.xml install
cd D:\GitHub\agent-solution
mvn -f common/agent-runtime-ext-java/agent-service-adapters/agent-service-adapters-agentcore-ext/pom.xml install
cd D:\GitHub\agent-runtime-java
mvn -f service/agent-service-demo/pom.xml -Dmaven.jar.forceCreation=true package
cd D:\GitHub\mobile-ai-bank-demo
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1 -ActiveCancellation -CaptureLogs
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1 -CaptureLogs -SampleZero
```

正常轮自动实际打开当前仓本地新增Java Demo页发送请求；HTTP/SSE和A2A活跃取消调用原Runtime，并打开原平台Trace/Replay/日志页。模型为可控本机夹具，不是银行交易。sample0只跑日志矩阵：源/DB/API各2、可靠event1，真实unsampled traceId有值但span缺源返回404，不造Trace。runner结束按PID/startUtc/exe只清自己启动的Java/模型/独立Collector；正常18766/18767/19091栈保留，19304随后不可访问是预期。需要持久手工入口另按[四形态手册](openJiuwen四种形态手工验收-1006.md)操作。

## 7. 最终卫生与交接状态

归档实测121文件（旧61不覆盖、final60另存）。表格列数audit退出0/真缺陷0；acceptance_ledger --check退出0，OJ94/T0135/SP8及LC140基数自洽，不等于逐案通过。精选证据及报告/复审件通用secret_scan检查123文件、0发现；另用本机实际口令及当前ingest token匹配109个文本文件、0命中，只输出文件名和数量不输出秘密。平台/runtime/solution三仓git diff --check均退出0，CRLF提示不伪作缺陷。最新截图已实际检查Demo提示、日志2条、撤权清空、sample0 Replay的未知用户/token缺源，不以截图替代API/SQL对账。

恢复交接栈仅属运行准备，不是新完整回归。中断后发现旧manual-20261009-021116记录进程均不存活，既有相关端口无监听；没有杀其他应用或重置账号。既有restart normal已恢复manual-20261009-150731 READY7/7，平台18766/obs/、原Swarm18767、后端19091；启动记录见tmp/test/jiuwen-task6/java-logs-handoff-restart-final-1009.log。当前分支dev-jiuwen、HEAD6c41b2ca9d0a8130652a7d06fcfcc29fc929b112（此前其他作者归档提交），本轮不提交/推送或切分支。

恢复后既有verify-jiuwen-manual-stack normal首轮四角色/原Swarm真实对账5/5（1.1m），随后页面矩阵FAIL：洞察overview默认5s未收response。独立真实浏览器诊断返回200，appliedSystems仅native-jiuwen、coverage96、response14088ms、页面含落定15038ms，原件为tmp/test/jiuwen-task6/handoff-insight-probe-1009.log，精选[first-overview-timing](evidence/jiuwen-handoff-restored-20261009/first-overview-timing.json)；首FAIL与截图保browser-20261009-151157，不抹成PASS。开发前合同同步00/72/测试件，测试改为点击前真实scoped overview响应30s有界等待且必须200、readiness与七Tab实际data-loading=0再截图；不改平台生产、不sleep、不放宽身份/快照/窗口或性能SLO。修后完整脚本再跑，四角色/原Swarm5/5（47.3s）；最终结果如下。

未关闭新增跟踪：洞察14s冷概览性能尚未签；恢复日志多次REL-001 batch NullPointerException WARN并安全降级，原因未定位，纳R11/R12源/查询反例与性能包，不把等待补正当异常已修。限定Java日志源码Ready仍只签N.28，交接矩阵与生产/全案不是该结论的外推。

交接retry1（browser-20261009-151912）仍FAIL：scoped真实overview与readiness已通过，但本次新增诊断区挂点误写diagnosis-tab（不存在），执行加载旧版本后虽然源已改为真实governed-findings仍照旧版本失败。此为作者测试定位错误/运行中改测试的证据歧义，不是生产DOM缺陷；保完整失败日志，不计功能RED。核实际七页挂点后冻结测试再完整复跑，同时逐Tab要求data-snapshot-id等于共享快照，不能“loading=0但错误页”冒充成功。

交接最终限定复验：retry2/browser-20261009-152216四角色/真实原Swarm5/5（56.1s）及前版矩阵1/1（34.6s）通过；随后独立测试审查建议readiness及Tab可见/DOM同快照，核已有挂点后增加该oracle，单独首跑又在总览剩余default5s poll失败。实际native batch诊断200/3851ms且范围仅native-jiuwen，统一该观察到本案其他API30s功能预算并先更新合同；最终冻结源码matrix-final2-1009为1/1（25.3s）、runner exit0。仅覆盖五页面范围/真实scoped查询200、96目录覆盖，以及洞察readiness/七Tab可见、加载落定/DOM同snapshot与API同window，pageErrors为空；不是五页面所有内容均落定。验收当时READY7/7、自有Java验收端口无监听，当前状态以下段为准。

该交接成功只签限定功能，不是性能或NPE修复，也不改55/150/24。精选另外7文件独立归档[交接恢复证据](evidence/jiuwen-handoff-restored-20261009/README.md)，不混入Java日志原121文件，不覆盖任何失败原件。源码/设计/测试件均已同步；新页面测试逻辑独立审查已核，最终结果取本节而非旧成功轮。

独立证据复核补正：实测12 surfaces、19个scoped UI观测均200/native，七Tab同snapshot/window/96覆盖/pageErrors0；末次源码SHA3c5e8e8ddb0f5706e4660786346a1fbfd351a7d3228770c00ecf7a349a86ac8e、mtime早于matrix，未用前版成功签新增断言。7件精选与原件一致（首次计时JSON语义一致）。总览dashboard截图仍有加载中的卡片，不能签全卡内容；诊断截图左侧被侧栏遮挡，纳R13几何/全内容补测，未定性CSS或自动滚动根因。七Tab可见性不代表所有文字可读。

**最新交接阻断（优先于本节历史READY）：** 收尾发现他方修改observability/scripts/start-observability-stack.ps1与scripts/observability/restart-jiuwen-manual-stack.ps1，改为共用observability/backend/data主库并追加补账号，非本轮施工/验证；同时本轮obs-backend/obs-ui退出，pointer仍READY但实际5/7，18766连接拒绝，几何只读probe因此未取得DOM数据。保对方修改，不再重启/写库/迁移账号，待用户确认启停归属与共享库是否采纳；不把旧隔离库PASS代签共享库。用户当前不能按历史READY直接访问平台，旧复跑命令须先核脚本及库合同。所有已完成Java/原Swarm/限定矩阵证据保留，余项/生产不签。

最后卫生复核：新增交接7件通用扫描0发现，实际本机秘密匹配113文本0命中，表格/ledger/JS语法/三仓diff检查退出0（换行提示保留）。共享库脚本修改不是本轮成果，未纳本轮通过范围；没有提交/推送或覆盖他方工作。

末次检查已扩为日志121文件、交接7及报告/审核共130文件，通用秘密扫描0发现。随后verify-jiuwen-java-demo.ps1和verify-jiuwen-manual-stack.ps1也出现他方修改，和两启停脚本一样保留、未代签；后续必须一起核新库/账号/运行合同。当前dev-jiuwen/HEAD6c41b2c未变，status再次实测5/7，不能交付为正在运行。
