# openJiuwen 七仓 AI 业务可观测整合测试方案

2026-10-15早期E2E-094状态快照（已由本文件末尾复验补记更新，非正式验收ID）：当时owned H2全历史候选已找到、分页helper合同2/2通过，但真实隔离浏览器尚未运行；当时Node全量70项68通过/2失败。该段只记录当时状态，不再作为当前执行结论。

2026-10-15本地补测（非正式验收ID）：修复REL-018失败样本启动遗漏的准备工作，隔离启动器只在显式提供时覆盖`models.wealth-interpret.model`，对空值/非法字符/正确属性分别验证；本次未启动provider流程。根工程Collector合同与日志脱敏回归定向9/9、默认fresh全量374/374通过；观测Node测试在显式提供本机H2 JAR和投影构建目录后63/63通过。REL-018真实失败样本、TC-REG-03和正式账本保持未签，不能以本地启动器测试代替真实provider证据。

2026-10-15停机后事件复核（非正式验收ID）：新增复跑工具校验既有真实UI run的PID/path/start身份停机证据，然后分别只读投影源SQLite与owned H2的Inbox/Fact。停机后source SENT、Inbox PROCESSED、Fact COMPLETED各1条，复合身份、eventId及Trace一致。该结果只闭合该session的停机后对账子条件，不代表重跑UI/Provider，不替代REL-018、可信receipt、旧图全场景或原18文件/102整批，TC-REG-03及正式164/41/24不变。

2026-10-15 E2E-094末次隔离浏览器复验（非正式验收ID）：从owned H2副本只读SQL选真实历史候选，随后用精确traceId经system-scoped列表/详情API打开页面；Playwright结构/无慢徽标断言1/1通过，候选全集21条、含L1为16条、无≥2秒span为9条的历史统计不变。helper行为4/4，完整Node观测套件72/72、exit 0（并行度2，153.55秒）。外层PowerShell runner因Vite根进程清理匹配错误曾非零退出；后续按PID/路径/启动UTC停止精确自有树，隔离端口释放，共享9090/8765未触碰。页面断言本身通过，runner清理合同不签通过；没有businessRuns边事实，不标动态路径；不新增正式PASS，旧图全场景、TC-REG-03与164/41/24不变。

2026-10-15停机后复核安全加固（非正式验收ID）：runner URL选项限制为AUTO_SERVER=TRUE、IFEXISTS=TRUE及可选MODE=MYSQL、DATABASE_TO_LOWER=TRUE；拒绝H2 INIT/未知连接选项，phase/状态/summary/SQLite/H2数据库文件/结果输出均需规范真实路径位于owned tmp/test。5项新增反例先RED后GREEN，runner行为11/11，完整Node观测套件68/68、exit 0。只加固本地测试工具，不改变TC-REG-03判据，164/41/24不变。

2026-10-15 REL-018实现执行补记：后端实现已完成，默认fresh全量227份Surefire XML、1265测试全部通过；原手机UI真实正向调用已把`llm.call.started`写入隔离H2，近5分钟为37行、聚合值3、2个source series。当前原生E2E未通过：用例期望的provider NotFound模型名没有由启动器传入，实际得到3个成功模型span，因此failed事实和后续REL-018 API/UI断言均未执行。启动参数修正与provider凭据轮换后重跑；正式TC-REG-03仍NOT_RUN，164/41/24不变。一次配置检索曾意外输出本地provider key，已告知用户按已暴露处理；测试进程已停止，不再使用该凭据发请求。

1015 REL-018增量（不改原案判据）：用户明确保留raw-counter/metric_fact门槛并批准隐藏内部操作数方案，不接受Span替代。需验证legacy-default-v1精确映射及版本、OTLP monotonic Counter Sum→system-scoped私有metric_fact、标签/PII投影、幂等、DELTA/CUMULATIVE/reset、授权隔离；REL-018只读raw事实，缺事实不得Span回退。隐藏ID不得出现在公开catalog/API，未知公开来源仍拒收。原UI真实provider正负链→Collector→持久事实→API/UI复验仍是最终原案门，当前TC-REG-03仍NOT_RUN、正式164/41/24不变。

## 1015 REL-018隐藏操作数实现与验证合同（不新增正式ID）

本节只细化既有REL-018，不改变源信号和验收门槛：`llm.call.started` / `llm.call.failed`以monotonic OTLP Counter Sum接入，内部落既有`__raw_llm_call_started` / `__raw_llm_call_failed`键；`legacy-default-v1`映射版本受控，事实按system/sourceSeries/temporality去重和聚合。只保存有限的model与failed error_type标签，其他attribute不写tags；model/error_type有长度字符预算。非单调、错误instrument、单位不符、负值/非有限值、缺必需标签都必须零写并记录拒收。不同system先独立query/derive，绝不先混合分子分母。

定向测试：OTLP原始JSON经实际Parser写H2，读取metric_fact检查systemKey、内部metric_id、profile provenance、sourceSeriesKey、时间窗、instrument/temporality及投影标签；相同报文重放行数不变；对Cumulative逐点/reset与Delta分别核值；多system同metric不同事实证明单系统只读；Span存在但无raw facts时REL-018不得返回Span-derived值；私有键catalog/list/API不可见、公共未知源仍UNMAPPED。随后用原手机UI真实provider成功和可归因NotFound失败重跑采集到页面对账。单测/HTTP夹具不签原生用例或TC-REG-03。

1015可信receipt源审计：源码核验BankingPort默认接MockBankingService，TransferResult由演示流水号和success=true直接构造；Agent SessionEvent仅有turn终态。现无真实交易服务/可信publisher，receipt验收需业务侧提供受信成功、拒绝及超时/重试事实；平台和演示UI不得制造交易成功。

1014末次现行：UI06按21-ID裁决，真实factory副本装载/三范围逐IDAPI-batch-DOM及恢复通过，最终171820 1/1、exit0、独立中文断言与目视正确。新增该T0案至163/42/24，LOCAL33已签/13未签；旧32/162为前阶段。20-ID自定义前提失败、乱码假绿作废均保留，见统一报告UI06节。REG03不签，产品源未改不重复全量/部署。

1014 REG03实跑：原18文件102已执行，两末子批去重诊断83通过/4失败/15跳过，仍NOT_RUN；旧“执行0”转历史。用例范围/5秒门槛/金融终态写安全不变。下一同域合批补真实旧Spring的REL-018/RAG/Graph/可信receipt，再全102一次签收，不以模拟UI代业务。必须同时隔离API上下文和手机浏览器Vite埋点代理；首完整轮代理遗漏可能追加共享合成事件，改后真实转发副本保403，安全先RED后Node全36/36。详统一报告REG-03节，657后端输入同故不重建。

1015旧Spring接续：新制品隔离E2E 2/2通过，真实原手机UI业务→RAG/Graph→fresh指标→源Outbox SENT→平台inbox/fact event与Replay全部对账；RUN-006/RUN-007持久原始事实及QLT-011派生raw信号均核实。默认fresh完整Maven package为374测试2失败，skipTests制品只用于本地E2E。Trace功能性首屏5秒已有正式owned副本9/9证据（首行3827ms、API 977ms、1次列表请求，当前254项前端输入SHA未变）；OS冷磁盘仍独立OPEN。REL-018真实provider失败样本、可信receipt、旧图全场景及原18-spec/102仍OPEN，83/4/15诊断不签收；正式164/41/24不变。

1014 LOCAL46统一核签：32原案完整证据已核，正式162/43/24，余14本地及13依赖/22Studio后续/18外门。末次fresh1243/222 XML、前端976/build、原Swarm6+页面1、Java7+页面1、原指标1、真实压缩1和窄屏最终1，详jiuwen-local46-20261014及47精选manifest。压缩临时配置恢复；9:11～9:43用户确认暂停段时长不签性能。暂停后的trace-only重核6个公共合同通过，中间导航误用旧入口/临时restore键/按钮角色已按实际UI和规范URL修测试，不改产品。19/21与UNKNOWN口径未定，不默改判据；下文待验/130统计转阶段历史。

1014本轮补签仅OJ-SEC-04：762件冻结输入SHA/字节守恒，111处逐项非秘密核查、59组精确次数豁免、两必需源模板追加扫描0命中；出版层日志模块定位误报另精确核查。不发布私有凭据/原库/含Bearer配置；不泛称历史全分支或生产安全。前31独立证据审核未见需撤签问题，补扫两件执行者已核、追加独立复核待。18旧spec已收集102测试但执行0，字典写用例须隔离副本，不在共享库重置。详统一报告安全冻结章节。

1014 LOCAL46-R5修后验证以本条覆盖下段“后端不重跑”：新增真实机器HTTP→隔离SQL→授权contextChain读侧反例，敏感String/整数/浮点/科学计数均受治理，普通0/7保持数值类型，持久事实原值守恒；前端四检查与全量111文件976/build已完成，后端源稳定后一次默认fresh全量，再保库部署及原生压缩复验。取消的中间全量不得签收。

1014 LOCAL46压缩补测：OJ-SESSION-05保持原ID/完整判据。原UI三轮正常历史输入达到原生2000-token最小目标，实际引擎完成压缩→源SQLite→平台API逐项核eventId/contextVersion/causedByEventId，当前路由Modal必须同样显示；旧SessionReplay独绿不代签。新增组件事实链、无事实不造链、无引用不推断与纯文本安全三检查；对应真实浏览器首轮无压缩（输入不足）及第二轮当前Modal漏展示失败分别留档。只修前端共用只读展示，后端1242 fresh结果不重跑。

1014 LOCAL46增补（原号、不预签）：按72末节先RED→公共source-capabilities配置/授权HTTP/指标空源→共用来源状态组件→部署浏览器。覆盖显式metrics缺源/运维-only、未声明UNKNOWN不猜、正值事实不被声明遮蔽、多系统及撤权旧响应、Studio各缺能力固定原因；管理Top-N名称/计数与SQL同、低权限零请求。通用terminal adapter覆盖headers/query/path/body秘密与正常传播ID、拒绝凭据白名单/嵌套和超限、receipt未知不借HTTP成功、真实可靠publisher落库无原文。旧单次NO_DATA/空列表或单元绿不代原案通过。原Swarm6+页面1、Java7当前已实际通过，仍缺真实context压缩整案、性能与最终审核等。

1013最新：按72 v1.33 H3/jiuwen-insight-implementation-20261013，03～05功能及整案已闭、06补新路径证据；MAPE用户明确另闭。工具实测130/75/24，OJ47/32/15、T083/43/9，99未签分46本地/13依赖/22Studio后续/18外门。fresh1221/216 XML、最终前端965/build、平台2/原Swarm6及保库604/1405同；仅前端basename审核整改重验，未重复同SHA后端。受控provider/平台事实不代商业模型/原生全context/生产或最终整分支审核。下文待施工状态均保历史。

1013洞察03～05施工合同：依据72 H3/insight-implementation-1013。先定向RED验证当前v2缺解释状态/事实信封，再测实际端口捕获typed payload、严格JSON/额外字段/伪造引用/超时回退/二次脱敏；低样本/STALE/不完整覆盖零调用。真实隔离H2元数据SQL按授权/窗口/类型/50上限取证，CLOB秘密不进入响应；完整身份稳定引用和窗口非因果提示。前端归一化/Context/现有组件须实际消费、canonical导航按服务端身份，不以死路径字段签05。最后一次fresh后端及前端完整/build，必要一次保库部署/受影响UI，03～05未完成原条件前保NOT_RUN。MAPE明确后当前总计127/78/24，不用本包代码或替身冒称生产模型/客户门。

1013洞察合批末次：仅OJ-INSIGHT-06新签，fresh1201/213 XML、0F0E0skip、wrapper426903ms/exit0，本专项3/3。16次真实HTTP、21表零DML及零行/回滚两写正控制、实际当窗正值/全列摘要守恒；617源输入同、前端247同复用960/build，本批无生产改动/部署或重复原应用。03～05确实缺功能仍NOT_RUN，原因已更正；正式126/79/24，103未签=50本地+13依赖+22Studio后续+18外门。报告jiuwen-insight-batch-20261013与10件精选为准，目标外逐案SHA同；下方125/80/24及06待验保阶段历史。

1013洞察03～06同域合批：按72 H3/insight-batch-1013执行。03/04需实际LLM解释端口/白名单及降级，05需当前v2事实引用，当前是功能缺口不可由规则/mock或无人消费旧API代签。06以真实登录HTTP、非空隔离H2、BEFORE语句级DML监测及零行UPDATE正控制取证；overview/七Tab/refresh和旧只读端点期间受保护表零写、全列摘要守恒，认证/安全审计单列。迭代相关定向，最终一次默认fresh全量；未改前端SHA复用960/build，测试-only不重启或重复原应用。125/80/24保持直到原案独立核签。

AUTH-1013-01末次：提交态两兼容案RED→最小前置门→shuffle联合27/27、无排除109文件960/960与build、受控browser2/2及原Swarm/四角色/页面矩阵6/6均exit0；247前端输入同、616后端同复用前包fresh1198。历史604/1405前后内容SHA同，精选22加报告23件扫描0命中；四账本逐案行同，不增签125/80/24。详jiuwen-auth-entry-20261013。下条流程为施工合同，旧“待”保阶段快照；历史等待未唯一归因、MAPE01仍待明确裁决。

AUTH-1013-01共用认证回归增量：按72 N.32，以受控me promise/async act和Profiler核每次commit，真实AuthRoot与直接兼容AppLayout各跑401/强制改密；除最终页外核零业务壳提交，原authenticated/403/深链/feature合同保留。两兼容探针有效RED后，最小门范围修复→定向→无排除完整Vitest/build→串行真实登录/原Swarm前端检查；不延长短等待、不自动重试、不新增正式ID。历史超时未唯一归因、MAPE01未裁决与正式125/80/24均保留。

1013 TRACE05末轮已签：追加超安全整数必须原文降级、最大安全整数正控制；非Jiuwen标准JSON保旧角色解析、UNDECLARED不得误报未解析。30条专用用例、188条相关回归、前端109文件955/955与build、默认fresh后端1191/1191及212 XML通过；平台合同4/4、原Swarm9/9、Java当前仓Demo UI7/7。详报告jiuwen-message-formats-20261013与精选证据manifest；历史格式夹具不冒称当前原生输出，Studio06通道缺口另包。

以下其他包条目中的“待签/NOT_RUN”与较早验收总数是该包签收时点快照；若与本条冲突，以本条和正式验收账本当前判定为准。

1013 TRACE05有限包末轮：按72 F1/message-formats-1013完成buildTvdTrace RED→GREEN、实际摄入SQL/API/平台页和串行Swarm/Java回归。Python历史literal与当前JSON、Java JSON互不误用；canonical优先、对象不改、未声明/冲突/畸形/表达式/预算/危险键/转义PII均有反例；Inspector显示成功格式或失败降级。结果只签OJ-TRACE-05，正式更新为125 PASS/80 NOT_RUN/24 BLOCKED，不增94编号。平台合同夹具不冒称原生输出。Studio06可信载体与未建通道另包，不启动其原前端。

1013 TOPO05末次以jiuwen-observed-executions-20261013及49件精选为准：默认fresh1191/212 XML、最终108文件925/build、平台browser7、原Swarm9/Java7均exit0，616/245输入SHA同；显式自环RED修复、执行身份/重复上报/同前驱分支/跨域分组/已观测次数各核。只签TOPO05至124/81/24，不称真实循环总数。Native-final2的指标401与browser两轮失败保留，不改安全策略；最后串行绿，不用旧缺响应体的失败断言唯一根因。敏感形状ID治理、旧AuthShell偶发及其他门仍OPEN，下方123/82/24是签前历史。共享admin的原生/Java/图浏览器套件须串行运行。

1013 TOPO-EXEC-02追加同ID回归：显式node→自身定义边加同Run前驱证明，组件/部署画布必须保可见回边；仅重复节点记录不能凭空造自环。浏览器首次6P/1F保失败，修后重新跑冻结前端全量/build及原应用最终轮，不借修前924代签。

1013 OJ-TOPO-05子检查按72 F2及topology-executions-1013：先真实assembler/JSON与组件RED，验证逐条执行身份、去重、明确前驱分支、跨system/run/父组负例；再完整默认fresh后端、前端全量/build及保库真实HTTP/SQL/画布、原应用另证。executionListComplete=false时只验已观测次数，不签真实总循环次数；不改94/135分母，当前123/82/24不预变。

1013推断边末次：72 F2/topology-inference-1013及jiuwen-topology-inference-20261013/34件精选为准。组件4F/1P和浏览器2F后最小单文件修复，定向23、末次前端107文件919/build、冻结浏览器6、原Swarm9/Java7均exit0；244前端输入同、615后端输入同复用1188，历史604/1405同。INFERRED虚线/提示、200采样无无证据runedge、同Run正控制/跨Run反例与SQL守恒齐，仅TOPO04新签，正式123/82/24（OJ41/38/15、T082/44/9），106未签=53本地+13依赖+22Studio后续+18外门，原92本地闭39，非目标判定SHA同。首full918/919的AuthShell偶发等待超时保留、原样14及第二全量绿不冒称已修根因；指标重核原首完整5m而非新第二窗。05/06、TRACE05及后续门独立；下方122/83/24与待验保历史，不新增编号。

1013静态拓扑末次：以72 F2/topology-binding-1013及jiuwen-static-topology-20261013/34件精选为准。有效RED8例1F→定向35/35→默认fresh1188/211 XML、0F0E0skip、485010ms、exit0，615输入SHA同；保库manual015126 READY7/7、历史604/1405四检查内容摘要同。部署浏览器4、原Swarm9、Java当前仓Demo UI7均exit0，完整300秒原生指标760源点/58匹配/0失败，未映射族保留。仅新签OJ-TOPO-01/03，正式122 PASS/83 NOT_RUN/24 BLOCKED（OJ40/39/15、T082/44/9），107未签=54本地+13依赖+22Studio后续+18外门；原92本地闭38，非目标判定SHA同。前端243输入同复用前包914/build。下方“待/120-85-24”保历史；TRACE05、其他拓扑/洞察/依赖/性能/最终独立审核未签，MAPE01待裁决。

1013静态拓扑测试增量：按72 F2/topology-binding-1013执行OJ-TOPO-01/03。真实机器发布两版本静态图→精确Run绑定v1→无graph.definition/ref的OTLP→隔离SQL/登录查询→部署实际画布；独立反例核无绑定、错graph/revision/hash、多run、跨域404和原SQL不变。候选UNKNOWN与有execution证据的OBSERVED字段/颜色/提示分别核。原Swarm及Java原Demo整链另验；默认fresh后端全量、输入冻结/保库摘要及精选卫生齐后才签，不代TOPO04/05/06或TRACE05。

1013 TOPO-EXEC-03敏感身份降级子检查（沿OJ-TOPO-05，不新增正式ID）：先以统一mask detector验证 graph/run/node/execution/predecessor 及 SessionEvent graphRun/resume/graph 三入口拒绝，固定码 `GRAPH_IDENTIFIER_SENSITIVE`、零写且不回显；再验证普通安全ID正控制。OTLP隔离HTTP保持采集，SQL只存掩码+内部标记；登录Trace查询不得绑定字面等于掩码值的旧拓扑，原始旧敏感值与已掩码旧形态都必须读侧失败关闭；响应 reason `SENSITIVE_ID_REDACTED`，UI显示安全降级说明。此子检查含单测与隔离H2，不代共享平台浏览器和原应用验收；以72 N.31/OJD-63为准。

1013时钟末次：以72 F1、clock-mixed-1013及jiuwen-clock-mixed-20261013/精选manifest为准。CLOCK-1013-01两入口真实2F→定向9/9→默认fresh全量1180/210 XML、0F0E0skip、549.317秒、exit0，614输入SHA未变。非空999正常/1负值与独立oracle一致，合法0ms FRESH；原时间/父边不改。保库manual005657实际READY7/7、834MB离线备份核SHA、历史604会话/1405轮四检查内容摘要相同。末次合同3/3、角标31=SQL31的1/1、原Swarm四角色/可靠对账5/5+五页面七Tab1/1+原生5m指标1/1+部署指标2/2、Java当前仓Demo UI/HTTP/SSE/日志7/7均exit0；源窗973点/79匹配/0失败。前端未改，243输入SHA与前包914/build一致，明确复用而非本轮重跑。仅新签TC-SKEW-06/OJ-TRACE-04，正式120 PASS/85 NOT_RUN/24 BLOCKED（OJ38/41/15、T082/44/9），109未签=56本地+13依赖+22Studio后续+18外门，原92本地闭36。29件精选。首夹具/旧部署负值/部署路径脚本失败保留；旧负指标事实不追改。下方118/87/24及本包待验是历史，不代其他拓扑/历史坏值读防御/真实依赖/性能/外门或最终独立整包审核；MAPE01仍待裁决。

1013时钟包按clock-mixed-1013/72 F1：隔离真实HTTP双入口999/1 Span保原值，独立时延指标999正常/1负值与非空baseline比较；实际UI核负数/越父/徽章，默认fresh全量和保库部署前不签TRACE04。原SKEW06同判据，不增基数。

1012三视图末次：按trace-views-1012及jiuwen-trace-views-20261012完成四缺陷有效RED→GREEN、backend默认fresh1177/209 XML、前端106文件914/build、实际合同4/4、原Swarm/四角色5/5+页面七洞察Tab1/1、Java当前仓Demo UI/HTTP/SSE/日志7/7（含2合同），均exit0。保库新栈READY7/7、604旧会话/1405旧轮五次摘要相同。仅TRACE01/02/03/06、TOPO02新签，正式118/87/24；其他拓扑/时钟、性能/客户Collector/最终独立审核不代签。37件精选证据，不用平台工具span冒称原生工具业务；受控部分导出不是随机采样可靠性证明，DTO缺失时长合同另门。

1012 日志整案末次：以72 F3增量、log-navigation-1012、jiuwen-log-navigation-20261012与精选manifest为准。LOG-1012-01/02/03已真实RED→GREEN：安全标量投影、同系统精确producer登记、未知码/无码/冲突分开，完整三元组导航；Trace来源URL在目标页核实际单系统，授权外来源前置拒绝避免首查覆盖提示，不改变R-41对象ACL。默认fresh后端1173/208 XML、0F0E0skip、09:15、exit0，612输入冻结未变；末次前端106文件908/908、743.40秒、build33.08秒均exit0，244输入冻结未变。Java演示UI正常7/7（含2合同夹具）与sample0真实404点击1/1；Swarm原UI四角色/可靠对账5/5、页面七洞察Tab1/1、六页撤权6/6，runner均exit0；功能不是性能/生产/客户门。保库离线备份与SHA核实，历史604会话/1405轮三次内容摘要相同。仅OJ-LOG-03/06新签：正式113 PASS/92 NOT_RUN/24 BLOCKED（OJ32/47/15、T081/45/9），116未签=63本地+13依赖+22Studio后续+18外门，原92本地闭29。24件精选文件扫描0秘密；根E2E脚本SHA为测试后捕获，不冒称整仓启动冻结。下方111/94/24、日志待及旧全量902/907为阶段历史；SKEW06非空基线、真实Redis、冷端性能、最终独立审核和MAPE01裁决等仍开放。

1012 双授权查询末次：以jiuwen-query-http-20261012、query-http-1012及精选manifest为准。真实机器摄入A/B/C→隔离H2→VIEWER仅A/B双授权，30次查询18个200/12个403；指标7/11、不泄漏C=999，全集/显式收窄、逐行system_key与旧systemKey同值、服务端applied_systems、伪造范围/越权/撤权后零授权/NO_DATA及SQL守恒全核。QUERY-1012-01真实5F→四处最小只读别名修复，默认fresh定向5/5，全量target095757为1170/208 XML、0F0E0skip、07:57、exit0；612输入启动前冻结且SHA不变，前端兼容3文件33/33。仅TC-QRY-01/08/09新签，正式111 PASS/94 NOT_RUN/24 BLOCKED（OJ30/49/15、T081/45/9），118未签=65本地+13依赖+22Studio后续+18外门，原92本地共闭27。下方108/97/24、查询待核及三个NOT_RUN为阶段历史；原夹具失败均保留。未部署共享栈或修改历史库，不代真实Redis、原生UI/三视图、性能或最终整包独立审核；MAPE01仍待明确口径，不静默改判。下一补剩余摄入并准备保库原生验收。

1012 查询问题QUERY-1012-01：真实HTTP第二轮五方法5F/0E，已排除首轮两个夹具错误（5m求值窗口与业务Trace名称），四类行均只带systemKey而缺原案system_key。根因在MetricPoint/TraceListVO/LogEntryVO序列化及SessionService列表map，不在SQL归属或ACL。按query-http-1012最小补同值只读snake别名，旧camel字段/分页/指标身份全保留，服务端scope与存储不动。修后默认fresh定向/全量、范围伪造/越权/零授/NO_DATA及SQL守恒待；QRY01/08/09仍NOT_RUN，正式108/97/24不预变。

1012 指纹/回滚末次：以jiuwen-fingerprint-rollback-20261012、fingerprint-rollback-1012及精选manifest为准。真实BusinessEventMetricProjector→SQL/H2，固定92afed9独立字面SHA，事件重放不增量、异ID保两事实、row42回退及无身份零写；system不进指纹。真实ingest双系统同SHA，56 §I只读检查1冲突/system_count2，据此拒绝回退全局唯一键，未执行DDL且无自动runner声明。定向4/4首绿，默认fresh target092449全量1165/207 XML、0F0E0skip、11:29、exit0，611输入SHA守恒（根catalog补录时与已复制classpath SHA相同，未伪称启动前全捕获）。仅TC-FP-04/05新签，正式108 PASS/97 NOT_RUN/24 BLOCKED（OJ30/49/15、T078/48/9），121未签=68本地+13依赖+22Studio后续+18外门；原92本地共闭24。下方106/99/24及FP待是阶段历史。MAPE01仍NOT_RUN待明确答复；无生产代码修改/共享部署/历史库操作，不代MySQL、原生UI、性能或最终整包独立审核。下一query-http-1012补双授权真实HTTP，不把systemKey近似当原案system_key签收。

1012 A3完整旧路径双跑末次：以jiuwen-legacy-dualrun-20261012、legacy-dualrun-1012及精选manifest为准。固定92afed9完整999行旧parser，当前目录/真实SQL/隔离H2独立双跑；96唯一ID逐项覆盖，22原始实时项18字段一致、数值差异0，22派生/35WAITING_EXTERNAL/17WAITING_SOURCE不填数。显式QLT-011冲突旧覆盖RUN-004、新显式优先并NAME_MISMATCH=1，双方实际SQL单列，不称全行为零差异。默认fresh target074048全量1161/206 XML、0F0E0skip、08:34、exit0，专项5/5、6.083s，611源树SHA守恒。MAPE05原已PASS只补证，MAPE01判据歧义MAPE-1012-01待用户明确答复，仍NOT_RUN；正式106/99/24、LOCAL70及229判定不变，下方full在跑/待新增MAPE05为阶段记录或纠正前表述。无生产修改/共享部署/历史库操作，不代原生UI、性能或最终独立整包审核。

1012 A3 profile文件生命周期末次收口：实际文件删除/修改→启动快照/同运行快照/新启动正控制→生产摄入及持久SQL，两方法首绿补完整验收，无生产修改。默认fresh target064844全量1156/1156、205 XML、0F0E0skip、6:53、exit0；专项2/2、XML2.613s，608输入树SHA守恒。仅TC-MAPE-08/TC-MAPV-07两原案新签，正式106 PASS/99 NOT_RUN/24 BLOCKED（OJ30/49/15、T076/50/9），123未签=70本地+13依赖+22Studio后续+18外门。原92本地共闭22；详jiuwen-profile-snapshot-20261012及精选manifest/full摘要。下方104/101/24、全量待及生命周期未签保阶段历史；未部署/动共享库，不代96旧新双跑、原生UI、性能或最终整包独立审核。下一legacy-dualrun-1012，固定完整历史源码，22实时候选/74不可比不造数。

1012 A3 profile文件生命周期补验收：按profile-snapshot-1012及jiuwen-profile-snapshot-20261012，以实际临时classpath文件删除/修改、同运行快照及新启动快照正控制、生产摄入和持久SQL取证。专项2/2首绿（首次夹具漏用户名2E单列），默认fresh全量进行中，正式104/101/24、72本地保持；不由containsReloadHook常量或新profile自证96双跑，不冒称共享栈/UI验收。

1012共享A3映射补验收：OJ本套仍30 PASS/49 NOT_RUN/15 BLOCKED，不新增OJ签收；共享T0八案新签后合计104/101/24，125未签=72本地+13依赖+22Studio后续+18外门。最新默认freshbackend1154/204 XML、0F0E0skip、10:36、exit0，九HTTP方法与25逐请求SQL投影见jiuwen-mapping-20261012。缺type token UNMAPPED及counter已补实证，不由共享映射合同签原生高码/UI、96双跑、性能或外门。以下96/109/24为前包历史，94编号不变。

1012 A1末次：jiuwen-governance-20261012已收口中文密钥漏扫（真实4F→定向12/12→默认fresh1145/203 XML、0F0E0skip、7:37、exit0）。逐项完整新签OJ-SEC-05及11个T0原案，正式96/109/24（OJ30/49/15、T066/60/9），剩80本地；下方84/121/24和修后待是阶段历史。9摘要/原件SHA/全量摘要分轨，不签Redis/Collector/原生UI/共享部署/性能或最终整包审核，不增94/135号。

1012 本地92 A1：`GovernanceHttpAcceptanceTest` 真实机器HTTP→独立H2→登录查询，12候选原案/9方法；原始期望逐字断言四类掩码、>4096/>32768正文尾段、普通19位订单/13位时间戳不变、系统碰撞、2049未知指标及默认偏斜告警。首轮9例4F已复现GOV-1012-01中文密钥边界泄漏，新增 `IngestMaskingBoundaryTest` 中文/标点/英文标识符内部/幂等防护；修后fresh全量和逐案判定待。不以Redis recent-list替身签OJ-LOG-04，不外推Collector/原应用页面。正式84/121/24暂不变，详local92-1012/72头部。

1012 L4末次：jiuwen-sql-request-reuse-20261012有限包已完成，默认fresh1131/201 XML、前端898/build，第一原Swarm兼容15/15、Java8+1+1，第二原生/四角色/页面6/6 exit0。SQL3→1/JSON141→86与未知ID零SQL均真实RED后修；两Minor防护已补。两轮冷端16791/22624/28736及无并发检查9247/12523/15869ms均留证，性能仍OPEN。正式84/121/24不变，下方“Minor待/冷测未跑/旧16.038最新”为前包历史，不代此末次；最终整包审核/生产容量另门。

1012 L4性能接续：sql-request-reuse-1012及jiuwen-sql-request-reuse-20261012另记预算RED/默认full/新制品/原生/冷端。请求内同物理metric授权范围一次读、每事实三JSON各至多一次，保canonical/来源基线/RAG/STALE；不跨请求缓存。两Minor防护补真实配对及正值相对几何，不增94/135号、不从切片批签；正式84/121/24保持，冷端16.038s尚未改善。

1012末次收口：OJ-IDENT-03/04完整双入口/三信号部署负例、正控制/重试与原Swarm/Java兼容分轨已验，仅两案新签至总84/121/24（OJ29/50/15、T055/71/9）。默认fresh后端1123、前端最新898/build、原Swarm末次15、Java8+1+1、身份与保留同Trace3均exit0。TC-SKEW-05同ID新增轴子断言：不可用总尺度不造1ms刻度/比例条/相对线，保结构和原值；真实RED→161定向/898全量/原页通过，不增编号。health仅精确非业务探针排除，实际六页撤权6/6，其他门不变。冷端七Tab16.038s、两防护Minor/剩余逐案/最终整包独立审核仍OPEN。详jiuwen-identity-native-20261012，下面未部署/未签及82/123/24保历史。

1012补测：原Swarm/Java实际入口兼容另于部署负例取证，身份两案负例2/2不代原生；指标私有session/provenance不得落公共tags，正控制核真实model/metric/value和重试fingerprint。Java同会话并行取消根517ms但父子越界导致CLOCK_SKEW，详情null/列表517ms为新缺陷；先列表/详情同一耗时规则RED（偏移、合法零、缺源、完整业务窗），前端不可用显示反例，再默认fresh全量/新制品/原页面复验。首7PASS/1FAIL及两个测试oracle配置失败保留，不据局部绿改82/123/24。

1011身份包最终后端方法/结果：默认fresh153648无排除1120/1120、200 XML、0F0E0skip、8:09、exit0；定向39及原独立3Important/2Minor真实RED→源码复核/全量闭环，详jiuwen-identity-normalization-20261011。18精选治理SQL/响应SHA一致，原输入fixture不发布；原生Python/Java/部署及整案未跑，OJ03/04仍NOT_RUN、总82/123/24不变。下方full在跑保过程，不代末次。

1011身份包末次定向39/39（组件19/HTTP18/counter2）及独立第二源码复核处理五原发现，以jiuwen-identity-normalization-20261011/72 N.30.4为准；full在跑、正式82/123/24不变。追加形状预检必须先于隔离且保raw、标量元数据三列枚举治理、qualified secret、跨框架baggage不激活、summary parsed原边界及合法canonical metric双入口fingerprint守恒；先RED再修，原生兼容另门，下方旧数字保过程。

1011身份规范化接续：按72 N.30.4及identity-normalization-1011，HTTP4个有效RED修后12/12，组件17个3F修后联合29/29；追加HTTP16例仅非法类型400回归失败，已修、最终回归待。真实隔离表不可用需500/零正常投影且恢复可重投，DROP/UNCLASSIFIED/秘密值不能保；新旧行验证retention永久/维护保留和正值只删旧，Java HTTP明确组合。最终无排除fresh全量与原生兼容分轨；未完成仍82/123/24，下面旧阶段数字不代现行。

1011规范化施工测试以72 N.30.4/identity-normalization-1011为准：先真实HTTP双alias/正常sibling/语言错配/metric零正常写RED，再公共确定schema规则、原始完整受治理隔离SQL、重试/跨系统/持久失败/保留期及默认fresh全量；原Python/Java兼容另门。82/123/24不提前变更，不增94/135；不拿丢字段DTO或digest-only替完整隔离。

1011治理counter后续现行：jiuwen-identity-counter-20261011/72 N.30.3的真实管理HTTP/SQL与默认fresh全量1091/199 XML通过，仅共享SYS06新增，正式82/123/24；OJ仍27/52/15、94不变。旧81/counter缺失保修前阶段，IDENT03/04仍按N.30.2真实RED→公共规范化/受治理raw隔离→fresh→原生Python/Java兼容，不能用counter通过推断它们完成。未部署共享栈/改历史库，不代最终独立审核。

1011身份批现行：72 N.30/jiuwen-identity-ingest-20261011定义真实HTTP→隔离H2的8场景涉及10原案，默认fresh8/8，末次自审SYS06无counter注册只台账切片而撤回暂签，完整新增九案，正式81/124/24；82/123/24暂签及旧72/133/24作历史。本包无原应用UI/Collector/共享库或全量重跑。先补SYS06治理counter真实注册/输出/正控制，再IDENT03/04公共normalizer、alias冲突和flavor/language逐条持久隔离，真实RED→受治理原始JSON/ref及幂等/ACL/PII→fresh→原Python/Java兼容。不以BOM/digest/台账代签，保持94/135/SP8分母。

1011窄复核追加：技术孤儿不能当根、合法零/缺数不能借技术子包络造值、残缺业务窗不交叉拼接，先5反例RED后定向43/43；增加全零父及epoch零边界。首默认full1072条1异步预热超时保留，修后默认full/部署另跑；节点DTO缺数兼容0不属于本包nullable E2E已完成范围。

1011下一包末次策略与结果：按72头部和nextpack计划先RED再默认fresh1079/197 XML、前端892/build及保库部署。实际Java原仓本地Demo5/5、T0末次11/11、同窗指标/SQL/撤权恢复9通过；首指标主机暂停失败和T0 30305ms失败保留，细粒度单JVM只读探针4/4后17409ms，首次发送30秒/生产PT30S不改。仅STO03/04/06和SKEW04完整原案新增至71/134/24，LC/SP独立；真实HTTP两档双入口不代Collector重试。SQL预算5397不代冷端6659/10910/14728性能收口，无暂停稳定性/最终独立审核另门。报告jiuwen-nextpack-clock-storage-performance-20261011为准，下方67/138/24等均为此前阶段历史。

末次截图补测边界：原负span/起止正确不签全偏移Trace头部包络的缺数语义（当前服务端包络0）；与剩余SKEW样本剔除/指标角标/混合批继续分案验证。STO03/04/06的999/1失败降级用独立配置及故障域，不在共享历史库切全局开关或损坏历史行；未补齐全判据仍NOT_RUN。完整剩余原判据与阻断/解除条件见总报告reviewed/acceptance-remaining.json，当前67/138/24。

1011末次现行（下方同日待状态保历史）：默认backend1064/194 XML、新后端原Swarm含冷端17及Java8+1+1、图新进程无重发带OBSERVED节点/证据边1/1、末次五页七Tab/STALE2/2均通过。公共归一层负耗时另抓真实RED并补完整normalizeTraceDetail→Inspector反例，最终全前端104文件890/890、build35.30s；隔离Python160/36skip、XML196、exit0，skip不算通过。T0整文件10/10后仅STO01/02/07、SKEW02/03/05六原ID改签，正式67/138/24（OJ26/53/15、T041/85/9），STO06仅入口切片未签。四Important真实DB/默认full/部署整改闭环，原独立快照不倒签；报告及reviewed精选为准，生产DB/任意执行中崩溃/冷性能分布/24外门另验。

1011独立审查补测：真实H2不同序号、首次会话、同hash/不同hash并发、run重放/省略旧行/并发增量、超长持久化详情与缺身份/他系统/损坏负例，先RED再修。正常入口256槽数据库锁与READ_COMMITTED，维护恢复独立SERIALIZABLE守恒。51定向为迭代证据，新增负例后默认full及HTTP并发/重启/页面仍待；新脚本verify-jiuwen-graph-contract仅合成平台契约，不当原生应用或Dify真库证明。正式61/144/24不动，整包不可合并。

1011现行增量（下方1009状态均历史）：正式61 PASS/144 NOT_RUN/24 BLOCKED，仅TC-ADM-05..08由新6/6证据追加。STALE、Java并行/非流式/强终止恢复及完整应用冷端合同见72 N.29和`docs/plans/jiuwen-resume-20261004/`的java-native-reliability-1011、cold-and-stale-verification-1011；24门解除步骤见jiuwen-external-gates-readiness-20261011。前端最新无排除102文件873/873exit0、构建31.95s；实际STALE双scope1/1；Javarun020432正常7/7、崩溃前后各1/1仅签已持久化终态，不外推执行中任意崩溃或外部门。后续追加并行非流式/跨session及列表E2E核对尚待；性能采用全新栈/空浏览器第一业务请求，不拿快照refresh当完整冷端。最终独立整包审核仍开放。

1009交接附测限定结果：末次原Swarm/四角色5/5（56.1s），冻结预算与可见/DOM同快照oracle的matrix-final2-1009为1/1（25.3s）exit0，只签五页系统范围/真实查询、洞察readiness与七Tab落定/同snapshot/window；总览全卡加载与诊断遮挡保持R13待验。旧失败保留；报告§7及另7件交接证据为准。不是性能、REL-001 NPE根因或完整逐案通过，55/150/24不动。收尾他方切共享库/停平台进程，当前实际5/7，不使用新脚本写主库或把历史PASS签共享库；待用户确认启停归属/库合同。

R13同案预算统一：总览已捕获的native scoped batch观察也限定30s，真实诊断一次200/3851ms、范围正确；不能以default5s未收包直接说后端没有请求。readiness及七Tab必须可见，DOM data-snapshot-id同共享快照，不由API成功代可见内容；冻结末次源码复跑，功能通过不签性能/NPE。

1009交接附测合同：原Swarm/四角色5/5后五页七Tab矩阵首FAIL，洞察默认5s未收响应；真实页面计时概览200/14088ms、96项且随后落定。按72 N.28补测，监听scoped真实响应30s有界等待并强制页面data-loading=0，七Tab落定/同快照/范围/窗口再截图，不放宽语义、状态或性能SLO。首失败保留、修后完整矩阵复跑前不签；REL-001 NPE WARN与冷快照性能按R11/R12另追。

1009最新N.28限定收口：按72 v1.29/R-85完成行为RED、真实传输/隐私/carrier/装饰兼容性返修及模块无排除构建。spec58、app699、base197、extension519、Demo14均0F0E，skip分别0/7/11/5/0；四模块SHA/守卫16及读器4通过。文案补正后的真实入口111652六例、sample0 111937一例通过，源/SQL/API各2、时间0ms、同页撤权清旧；活动取消按两turn原始日志各2核trace/outcome。最终报告及方法见[Java日志报告](jiuwen-java-native-logs-20261009.md)。下方“执行中/日志另验”是历史状态；范围仍非全量日志、原生并行、崩溃可靠送达、客户/生产或整案。正式94/135/SP8基数和55/150/24判定不动，平台无生产增量不冒领旧backend999为本轮默认新目录验收。

1009 Java日志包子检查（72 N.28/R-85，执行中）：真实默认handler内存SDK RED覆盖开关、normal/failure/cancel、custom及捕获上下文；HTTP/gRPC真实loopback验证signal/common优先级、端点/headers、失败与有界退出；隐私正文固定/不安全身份拒记。保原构造registrar及null、拒绝already-started/hosted默认handler；runtime载体反伪造/JSON排除。完整模块回归/四模块重包SHA后，Demo真实入口→Collector→持久logs→认证API/日志页/Trace/Replay/ACL，缺Trace不补造。沿原OJ-LOG/JAVA/E2E ID，不增号、不由局部通过改变150 NOT_RUN/24 BLOCKED。

1009限定执行更新（优先于下方历史未验状态）：以72 v1.28 N.26/N.27、00 R-83/R-84及[可靠取消报告](jiuwen-java-reliable-cancel-20261009.md)为准。实际活动取消→SQLite SENT→平台SESSION_CANCELLED/可信task turn、迟到保护及同session先后两个task隔离已验；原Demo5例最终制品轮次只取报告§5。app696/7skip、extension487/5skip（恢复S-21）、backend999/0skip、Demo14/0skip，无排除全量exit0；跳过不计通过。原Swarm/四角色5/5与五页七Tab1/1为新backend限定复验。独立整包/专项审查返修已覆盖取消与raw RAG已验缺陷，未签生产。正式55 PASS/150 NOT_RUN/24 BLOCKED及SP8后端不改。

本批新增同ID子检查：运输正常/失败dispose不得取消，真实subscriber撤销必须取消；取消入队失败不得先提交flag，execution-side同授权queue补偿FAILED，补偿再失败显式传播；实际typed QueryResponse顶层_cancel与raw正文负例；恢复S-21须先活动，再核SDK CANCELED/配额释放/新请求result。raw RAG真实JSON/H2检查other-system、4源digest独立、重投/baseline/reset、NULL/keyed累计同窗拒算/切窗恢复及DELTA隔离（5 RED→66定向）。这些不是Java日志、原生并行或通用canonical/历史重建验收；后续按java-native-logs-next先源日志实际出口再Collector/查询/UI/ACL，不注入fixture伪整链。

1009施工按72 N.26及`docs/plans/jiuwen-resume-20261004/java-reliable-cancel-1009.md`：真实活动stream取消必须可靠SESSION_CANCELLED、可信task作为turn_id、SQLite恢复原body、同context两task取消和清理互不影响；迟到chunk/error/complete不能改终态。无活动stream不能伪取消，同步query不在本子包可取消范围。先行为RED，再定向/全量/原Demo与平台浏览器；正式150 NOT_RUN/24 BLOCKED仍按逐案证据，不由新增单测减少。独立审核发现取消投影覆盖及合法raw RAG系统归属缺口，分别补反例和专项处置，未经证据不签关闭。

R03-A2A接续按72 N.25先验取消协议边界：合法ID/metadata及request id、CANCELED结果、SDK未知/不可取消错误、缺/空/数值id/非对象metadata拒绝、显式host无resolver不回落；定向GREEN后app无排除全量。原HTTP/SSE→实际取消→可靠事件→平台/迟到保护及日志另验，不借本子包单测代签OJ-JAVA/OJ-E2E整案。

N.25最终协议限定结果：8F→44/44，app重编后682例0F0E/7skip（675实际通过）/116 XML/package exit0，含新8方法及真实跨host方法；首次681漏编该方法保历史。制品守卫6/6，原Demo HTTP/SSE与取消负例3/3，19件精选证据见[Java协议报告](jiuwen-java-cancel-route-20261008.md)。可靠取消、Task粒度、日志及退出超时仍待，正式55 PASS/150 NOT_RUN/24 BLOCKED不减。

1008最新限定结果以72 v1.26 N.24/00 R-81及[来源身份守卫报告](jiuwen-source-identity-guard-20261008.md)为准：拒收子检查20/20、无排除后端982/982、真实HTTP1/1、新原UI/四角色5/5、五页七Tab1/1与新原始指标973源点/79匹配/0失败。不签通用复合类型、标准partialSuccess或历史窗口；下方v1.25/两个P1为守卫前四包快照。正式OJ94/T0135的55 PASS/150 NOT_RUN/24 BLOCKED与SP8后端判定不变。

R19-OTLP接续按72 N.24/00 R-81：实际JSON复合AnyValue/非空scope属性/非零丢失计数/重复key/多scalar oneof必须拒收且台账有安全理由，事实及legacy零写；同批标量保留，raw RAG不能绕过，合法v1散列不变。先RED再守卫/全量及原UI新回合双跑；不是通用复杂类型支持、标准OTLP partialSuccess或历史窗口精确签收，不增正式ID。

1008最终四包范围以72 v1.25 N.17–N.23、00 R-73–R-78、R-80及jiuwen-fourpack-acceptance-20261008报告为准。Java同文短摘要/8开关组合、独立来源累计与切窗、Trace业务技术分轨、1280/900真几何、七Tab消Spinner及组件BOM为同ID子检查；正式OJ94/T0135无空行，但55 PASS与150 NOT_RUN/24 BLOCKED分账，SP8仅后端。原序列复合AnyValue/scope attributes与Java原取消S-21列P1后续，不能签通用OTLP/Java全业务完成。

1008 R-76（72 N.20）同ID反例：HTTP OK+可靠failed/cancelled显示业务失败/取消且技术码不变；缺可信producer、trace未精确匹配、两turn歧义为业务缺源；缺父PARTIAL保原span，无缺父NOT_PROVEN不声称采样完整。组件/后端RED→GREEN后原生异常与页面另验。

1008 R-75新增同ID子检查（72 N.19）：真实解析到SQL必须覆盖裁剪后同标签的两原始序列、同时间同值不可误去重、重复累计输出不倍增、各自baseline/reset、原资源/scope区分、属性顺序幂等、直方图先合并桶再求分位、API不泄露原高基数属性。H2可空列幂等及旧NULL兼容单列；MySQL不代签。独立原值2/API14保失败证据，修后用新原UI样本/新窗口复跑，不篡改历史。

1008四包子检查以72 N.17/N.18、four-pack-acceptance-1008为准：Java真实HTTP/SSE都必须SENT并同sid/trace，启用桥无精确项不能借foreign current；验证实际打包extension hash，不只Maven成功。指标先profile→真实目录校验，request.error.count不得写RUN-002，7映射/14未映射/8分支不等于运行值通过；已映射计数canonical/UCUM注释单位、token固定类型与非法单位反例后，再原UI→独立原始JSON→fact→同窗query双跑。撤权/异常矩阵及94/135/SP8逐案沿原ID，未执行/外部阻断必须显式记录。

1005最终执行结果：原Swarm失败、取消含列表、采样0、限定未ACK真实进程恢复四轮各1/1 exit0；后端944/178 XML、前端836/build、adapter34/Core模块73通过。报告jiuwen-native-exception-20261005与59件精选证据为本包权威；下方“取消列表/采样0/重启待验”保历史。任意突停遥测无损、错误正文完整、Core全仓和整案94/135/SP8均未签。

1005 E4首跑后补正：实际遥测父链闭合前即强制停树会丢未导出父span，不能由可靠恢复外推遥测无损。已完成业务的恢复子例先保持开始ACK扣住、等实际Trace闭合并保存ID集合，然后核源仍PENDING/IN_FLIGHT再真正停启；后核body/ID/事实/投影唯一和原span集合完整保留。突停任意时点部分Trace/零采样缺Trace以及业务失败与技术根200的页面提示列R13，首跑FAIL留证，不改签。

1005取消截图质检增量：实际SessionTable组件补取消/未知及旧四状态回归，前端全目录/build；原UI取消链关详情后核同sid列表已取消，未知不回退正常。此前原UI取消1/1仅保事件/详情证据，不签本新增列表判据。

1005异常包最新补判据：实际原生回调error-only来自Core run_one_round/TaskLoopEventHandler，不只覆盖DeepAgent.stream。真实失败handler与on_abort→wait_completion→SDK lifecycle→durable SQLite检查失败/取消；普通answer/business error字段、空/NULL/数值error反例不得误判。随后原UIfailure/cancel逐层对账；单测绿不提升整案94/135/SP8。后端无排除full3已944/944 exit0，最初两full各1F保留历史。

> 1004最新覆盖：后端899/899、173 XML，前端97文件816/816及build exit0；平台19/19含反馈安全与非空三视图/日志；原生Swarm原始前端构建/真实Gateway/AgentServer/本机模型回合2/2。完整矩阵、原生业务导出及生产门仍开放，94/135/SP8不增号、不整案签收。详见72 N.12及`jiuwen-feedback-trace-native-validation-20261004.md`。889/804/15及下方803等保留为历史轮次。

> 1004 OJD-60/61同ID子检查：方法见`docs/plans/jiuwen-resume-20261004/feedback-write-design.md`。真实HTTP/DB验证反馈写范围、endTime不变及兼容回答表拒绝跨域；UI三元组/失败/禁用/晚到，非空Trace归属与三视图/无定义、精确日志均已执行。原生本机模型回合不代签receipt/Outbox/Collector；生产回答身份与跨系统回答表另验。

> 1004本轮最新：组件全量803/803及build通过，后端889/889、172 XML；重建旧物理schema＋真实应用启动＋二次幂等＋隔离恢复用例1/1已纳入（非客户旧库/非MySQL）。浏览器第9轮14通过1失败，撤权时序第10轮复跑中；运行脚本安全前置4/4。浏览器按逐轮独立库/端口/管理端口跑，SPA选择保留与整页重载默认策略分开，撤销选择用focus对账；幂等fixture允许duplicate ACK。scope拒呈现附客户端校验编号，不冒充服务端request_id；日志未知归属不猜。正式94/135/SP8不新增ID，不以组件通过代签E2E。

> 1004接续补测（72 N.11/R-54，不增正式ID）：Task4补NULL/空白旧行、首照/hash持久化、FAILED重入、跨系统query gate（未完成/灰度false/约束坏/隔离非空均403），单系统及对象详情/机器入口不误伤；H2旧库迁移与隔离恢复实跑，MySQL另门。Task5测试加载、focus/403撤权、范围元数据与晚到响应作为原附录子检查，模块全量和浏览器分证据，不以已执行763条代签未加载套件。

| 项 | 值 |
|---|---|
| 版本 | v1.29（2026-10-13，72 v1.33 H3洞察03～05实装验收、basename整改与MAPE明确；不增正式ID） |
| 历史版本说明 | v1.14（2026-09-30 按 `00` **R-42** 返工 Studio 一期后端轨 A 探针口径：源表按轨别分列（工作流轨读 `workflow_execution` 加 `workflow_execution_details`，**不读 `trace_detail`**）、轨 A `mode` 恒 0 被 I-7 全量拒收、工作流轨会话回放为 `WAITING_SOURCE`、sqlite schema fingerprint 表集合按轨别采集；**未增删用例 ID 与检查点**，专项基数仍 94 条、探针仍 8 个检查点） |
| 日期 | 2026-10-13 |
| 状态 | N.25 Java协议/app制品及原Demo3/3限定通过，可靠取消/Task精确边界/日志及退出超时仍OPEN；N.24拒收子包及原生指标保持，R19通用类型与独立审核不关。OJ94/T0135共55 PASS、150 NOT_RUN、24 BLOCKED；SP8仅8 BACKEND_PROBE_PASS，生产DB/身份ACL/query/UI不签，旧状态保历史。 |
| 历史状态快照 | **Python 当前 JAR Trace/Replay 纵切片通过；Java develop Workflow Trace list/detail 浏览器切片通过；Java Runtime `.16` concurrency demo 业务请求→Trace + SessionEvent outbox→Replay API/UI 同 session 纵切片通过（HTTP 200、4 spans、outbox SENT）；Java 扩展 367 tests/5 skipped + package BUILD SUCCESS；本地 backend 无排除全量 652/652；指标单位/映射定向 31/31、skew/governance/rejection 定向 16/16；frontend full 672/672、skew UI 定向 17/17；日志 user/session H2 精确过滤合同 3/3 + 合成 OTLP→authenticated query API→现有 `/logs` UI E2E 1/1。producer system attribution/intent unknown、无 graph definition、不代表金融 receipt；system-scope ACL、五页面与 94/133 逐案验收尚未结束；逐案状态以同目录测试报告为准** |
| 被测设计 | `71`总体v2.4 + `72`详设v1.27；B1 N.5–N.10、入口N.16、四包N.17–N.23/00 R-73–R-78、R-80、拒收N.24/R-81、Java取消协议N.25；Studio N.15及SP账本，生产门不变 |
| 共享前置 | T0 测试方案/用例 **135** 条、16 组（P0 84/P1 50/P2 1）；133/P0 82为新增QRY-09/10前历史值 |
| 专项用例 | 同目录 `openJiuwen七仓AI业务可观测整合-测试用例-0927.md`，**94 条/15 组（P0 64/P1 30）** |

---

### 1013 TOPO-EXEC-03 敏感标识子检查（沿用 OJ-TOPO-05，不新增正式 ID）

保库部署后的浏览器入口为 `test/observability/e2e-jiuwen-sensitive-identifiers.spec.mjs`：四案分别检查敏感/歧义拓扑与运行身份固定拒收且SQL零增、敏感节点导致精确图关联失败关闭但原父调用保留、超长敏感内联定义不新增拓扑行且页面明确解释、普通安全ID仍显示精确图与已观测边。只保存掩码/固定码证据，原始敏感测试值不写产物。先离线备份共享库并核SHA、记录历史内容摘要，再启默认fresh制品；浏览器、原Swarm与Java验收串行，结束重核历史摘要。合成隐私合同与原应用回归分别标注，不能将前者称作原生上游敏感图运行。

按72 N.31裁决，先取得敏感 graphId、graphRunId、nodeId、executionId、predecessorNodeId 的拒写/不绑定 RED，并用安全ID正控制；再核 OTLP 属性仍只含掩码值及固定 marker、历史旧值读取失败关闭、旧拓扑和可靠事件不能误命中掩码碰撞ID。实际隔离H2检查事实表无原始敏感标识，Trace API/GraphRun/graphDefinition 不泄漏，graphDefinitionUnavailableReason 稳定且错误不回显入参；原应用安全ID图路径保持通过。平台浏览器确认“已脱敏、无法精确关联，只显示已采集调用”，没有伪造图边。运行默认fresh后端全量和前端全量/build；用户共享栈只在确认本次实例和测试范围后做最小HTTP/UI验证，不改旧库/旧事实，不新增账本ID。

2026-10-13执行结果：首轮四类定向34/34、追加后HTTP验收类12/12（不累计）；默认fresh后端1198/1198与212 XML、前端109/956及build通过。保库新栈隐私浏览器4/4、原Swarm相关9/9、Java当前仓Demo及相关7/7通过；合成隐私合同和原应用证据各自标明。604/1405历史摘要四次相同。账本守卫新增汇总反例RED3→14/14，仅纠正陈旧汇总，逐案行SHA守恒，94/135/8分母及125/80/24正式判定不变。

## 1. 测试目标

1008执行法：`verify-jiuwen-manual-stack.ps1`核READY/进程身份后运行四角色登录与原Swarm对账，再以该真实回合的reconciliation-summary为页面矩阵引用。首包5例和矩阵1例均需exit0；矩阵另repeat-each=3。总览/指标/洞察按范围/窗口/来源，对象页按三元组；七Tab用真实UI快照而非独立猜快照。各页面等实际查询，指标全景等96/96 DOM，禁把骨架截图当展示成功。失败轮次保留；最新结果见1008报告。正式94/135未全签，组件/运行次数不当正式用例数。

验证七仓四种接入路线在不重建观测台的前提下：

- 能正确进入总览、指标、回放、链路三视图、日志和洞察证据面；
- 跨系统、跨语言、跨版本不串数、不重计、不猜语义；
- 缺能力时给出准确状态与原因；
- 回放、业务、审计与洞察证据不依赖采样 trace；
- PII、权限、版本漂移和部分失败可控。
- Lifecycle/Terminal 公共模块不绑定 finance/icbc，第二套 source/outcome 实现无需修改 canonical contract；
- 可选 Langfuse/Tempo sink 关闭时零外发、故障时不影响本地权威链、外发前完成脱敏且来源差异可见。

旧 `手机银行助手迁移openJiuwen-观测测试用例-0921.md` 的 99 条仍是历史 Python 迁移资产；本套件成为七仓整合的现行专项验收入口。可复用脚本应迁入新分组，**统计时不得把旧 99 条与新 94 条重复相加**。

---

## 2. 测试层次

| 层 | 范围 | 证据 |
|---|---|---|
| L0 静态 | BOM、schema、profile、manifest、规则单源 | hash、校验日志 |
| L1 单元 | alias/kind/unit/disposition/masking | 测试报告 |
| L2 adapter contract | 四路线原始 fixture → canonical contract | golden files |
| L3 backend integration | ingest → store → query | DB/API 响应 |
| L4 frontend contract | 页面状态、筛选、三视图 | Vitest/组件截图 |
| L5 E2E | Python/Java/Finance/旧系统 | 浏览器、trace/session/receipt |
| L6 故障 | 采样、乱序、队列、schema drift、部分失败 | 台账/告警/恢复证据 |
| L7 Studio 一期后端轨 A 探针 / 二期生产 | 一期仅原版 Studio 后端认证 API→安全只读 fixture→源 DB/评测同 ID，不启动 Studio 前端；二期 DB reader、workflow mode、可变行、PII、DSL→实走路径、查询/UI/ACL。**★0930（`00` R-42）**：「源 DB」要按轨写明——一期轨 A 跑的是 workflow，源表是 `workflow_execution` 加 `workflow_execution_details`，**不是 `trace_detail`**（`workflow_runner.py:335` 的 `save_trace_detail(...)` 是注释状态、异常路径 `:367`、`:374`、`:380` 与 `component_runner.py:188`、`:194` 传空列表 ⇒ 工作流执行不写 `trace_detail`）；「workflow mode」当前恒 0，二期要出生产口径须先有上游 `mode=1` 写入或改判据 | 探针证据独立于 OJ-STUDIO 生产逐案记录，不把 API 成功算原生前端 E2E；工作流轨会话回放为 `WAITING_SOURCE` 属**预期结果**，不判探针失败 |

---

## 3. 环境矩阵

| 环境 | 用途 | 必要条件 |
|---|---|---|
| E0 离线 fixture | CI 主轨 | 不依赖模型、确定性 |
| E1 Python high-code | OJ-PY | 遥测显式开启、采样 1.0、G-OTEL-1 通过 |
| E2 Java develop | OJ-JAVA | OTel extension 与 Boot/OTel 版本记录 |
| E3 lifecycle/terminal | OJ-LIFE | finance Rail + icbc SSE/receipt 为首批；另备 callback + MQ/receipt fixture |
| E4a Studio 本地后端探针 | 一期 G-STUDIO-PROBE | 原版后端 + SQLite/Chroma、本地只读 fixture、认证测试账号；无 Studio 前端进程、无 LLM key、无真实交易。**★0930（`00` R-42）**：轨 A 的源 DB 侧证据按 `workflow_execution`（`status`、`mode`、`duration`、`inputs`、`outputs`）加 `workflow_execution_details`（`parent_invoke_id`、`child_invokes_id`、`component_id`、`component_type`、`inputs`、`outputs`、`error`）取；`trace_detail` 对工作流轨零命中**不构成「上游没有节点级 span」的证据**（是我方读错表，不是缺事实） |
| E4b Studio 生产同构 DB | OJ-STUDIO 二期 | 只读账号、schema fingerprint、脱敏测试库、workflow 发布 mode 与可变行时序证据。**★0930（`00` R-42）**：fingerprint 的表集合**按轨别分别采集**——工作流轨 = `workflow_execution` 加 `workflow_execution_details`（sqlite 迁移集内已建），Agent 轨 = `trace_summary` 加 `trace_detail`（`trace_summary` 在 sqlite 迁移集内零命中、只能实测采集），不得拿 mysql 基准套 sqlite；「workflow 发布 mode」当前**无写入方**（列默认 0、执行目录内无赋值、summary 搬运处写 `mode=wf_exec.mode or 0`），上游补齐 `mode=1` 写入或改判据之前，该组不得签收工作流的生产口径正例，也不得用 Agent 正例代签 |
| E5 旧手机银行 | 回归 | 与改造前同一基线数据 |
| E6 external sink | OJ-SINK 条件执行 | Collector fan-out fixture；真实 Langfuse/Tempo 环境只作补充证据，Secret 不落盘 |

每份报告写明 repo/ref/commit/version/fetch depth、profile hash、catalog version、masking policy version。

---

## 4. 数据设计

### 4.1 关联数据

- 两个系统使用相同 `session_id`、相同业务用户别名和可控 trace 前缀，验证复合隔离；
- Python/Java 使用等价 agent/llm/tool/team fixture；
- 一次成功、一次失败后重试成功、一次中断、一次超时；
- 图包含顺序、分支、并行、loop；没有图定义的对照组。

### 4.2 治理数据

- 21 个上游 metric 全量清单；
- 2 条已知错误映射、11 条未映射、单位秒/毫秒、usage 双写；
- 4 类 PII × 全入口/6 同义键；
- 普通正文、订单号、时间戳反向样本；
- 未知版本、未知 system code、冲突会话 alias、schema drift。

### 4.3 可靠事实数据

- Session/Turn/Business terminal/Audit/Evaluation；
- trajectory v2 的 sequence/epoch/event_id；
- context commit/compaction 因果链；
- trace sampling=0 的对照，证明回放与业务终态仍完整。

---

## 5. 通过与阻塞规则

- P0 失败：阶段不通过，不得以降级解释放行。
- P1 失败：须有 owner、期限、风险接受；涉及串数/PII/权限时自动升 P0。
- 一期主计划 W0a（补测整改计划别名 W4a）的 **Studio 后端/API-only 无 LLM 轨 A 探针**独立记录认证导入、双分支执行、评测/源表稳定关联及失败证据；不构建或启动 Studio 前端（`vite dev` 也不运行）。这不改变 OJ-STUDIO 六条的二期生产范围；未施工的六条统一记 `未执行-二期范围`，不算通过、不进通过率分母。Studio 草案 JSON 须改用安全只读 fixture（若调 `/api/bank/chat` 则补 `sessionId`/鉴权/SSE 合同），不允许真实转账；mode=0 的 workflow 不计生产指标。**★0930（`00` R-42）**：轨 A 工作流样本 `mode` 恒 0 是**结构性事实**（`workflow_execution.mode` 列默认 0、`core/executor/workflow/` 内无一处给执行模式赋值、summary 搬运处 `trace_summary_repository.py:868` 写 `mode=wf_exec.mode or 0`），I-7 的 `mode==1` 闸门对该轨等于**全量拒收** ⇒ 探针全绿只代表「通道可得」、不代表「生产可度量」；工作流轨亦无会话键（`workflow_execution` 无 `conversation_id` 列、`trace_summary.inputs` 系 `wf_exec.inputs` 原样搬运，`:871`），**会话回放为 `WAITING_SOURCE` 属预期结果**，禁止改用 `trace_id` 或 `business_id` 猜（I-4、R-27）。探针只可标 `BACKEND_PROBE_PASS/FAIL/BLOCKED`，不得标“原生画布 UI E2E PASS”，也不得标成「生产可度量」或「会话回放已打通」；**不得因 `trace_detail` 查不到工作流节点就改判「结构树/瀑布/动态路径图技术上不可得」**——工作流轨载体是 `workflow_execution` 加 `workflow_execution_details`（见 §2 的 L7 行与测试用例第十一节的分轨读法）。
- 未选择 external sink 增强时，OJ-SINK 6 条统一记 `未执行-可选能力未启用`，不算通过、不进一期核心通过率分母；一旦声明支持则全部纳入准出。
- 外部环境不可用记 `BLOCKED_ENV`，保留失败证据，不可改成通过。
- `WAITING_SOURCE` 与 `NOT_IMPLEMENTED` 必须按原因断言，不能互换。
- 测试必须记录 exit code、总数、失败数、报告与原始产物路径。

---

## 6. 覆盖矩阵

| 用例组 | 条数 | 主要覆盖 | 门 |
|---|---:|---|---|
| OJ-BOM | 6 | 四元组、版本、schema | G-BOM |
| OJ-IDENT | 6 | 系统/flavor/会话复合身份 | G-T0/G-QUERY |
| OJ-METRIC | 6 | 21 disposition、单位、去重 | G-PY/G-JAVA |
| OJ-TRACE | 6 | 列表、结构树、瀑布、时钟 | G-QUERY |
| OJ-TOPO | 6 | 图定义、实走路径、降级 | G-QUERY/G-STUDIO |
| OJ-SESSION | 6 | 可靠回放、轨迹、上下文 | G-PY |
| OJ-LOG | 6 | 审计日志、过滤、缺失状态 | G-QUERY |
| OJ-PY | 6 | Python 高码全链 | G-PY |
| OJ-JAVA | 8 | Java develop（含 07 并发父链、08 I-13 装饰边界） | G-JAVA |
| OJ-LIFE | 6 | 公共 lifecycle source / terminal outcome / Profile | G-LIFE |
| Studio 一期前置探针 | 8 个检查点，独立于 OJ 94 条 | 原版后端/API-only/无 LLM 轨 A | G-STUDIO-PROBE；仅探针，不替代 G-STUDIO 或原生前端门。**★0930（`00` R-42）**：`SP-D`~`SP-G` 判据按轨取表——工作流轨看 `workflow_execution` 加 `workflow_execution_details` 的 `parent_invoke_id`、`child_invokes_id`、`component_type`（Agent 轨才看 `trace_detail`），轨 A 样本 `mode` 恒 0 不进生产口径、会话回放 `WAITING_SOURCE`，sqlite 的 schema fingerprint 表集合按轨别分别采集 |
| OJ-STUDIO | 6 | DB route A | G-STUDIO（二期） |
| OJ-SEC | 6 | PII/RBAC/秘密/反向 | G-SEC |
| OJ-INSIGHT | 6 | 证据门、fallback、只读 | G-INSIGHT |
| OJ-E2E | 8 | 五页面与旧系统回归；合成 OTLP 三视图与生命周期会话回放 | G-UI |
| OJ-SINK | 6 | Langfuse/Tempo fan-out、脱敏、故障隔离、深链 | G-SINK（条件） |
| **合计** | **94** | P0/P1 以用例清单实测为准（本轮实测 P0 64 / P1 30） | — |

---

## 7. 执行顺序

1. OJ-BOM → OJ-IDENT → OJ-SEC；
2. OJ-METRIC/TRACE/TOPO/SESSION/LOG；
3. OJ-PY → OJ-JAVA → OJ-LIFE；
4. 选择 external sink 时执行 OJ-SINK；
5. OJ-INSIGHT → OJ-E2E；
6. 一期执行 G-STUDIO-PROBE 八个检查点（测试用例第十一节），即使全部通过也不签 OJ-STUDIO/原生前端（**★0930 `00` R-42**：判据按轨取表——工作流轨看 `workflow_execution` 加 `workflow_execution_details`、不看 `trace_detail`；全绿亦不等于「生产可度量」，轨 A `mode` 恒 0 被 I-7 拒收、会话回放为 `WAITING_SOURCE`）；二期单独执行 OJ-STUDIO，并重跑 TOPO/SEC/E2E 相关项。最终若宣称“所有 Jiuwen 原生前端 E2E 完成”，必须另补 Studio 前端真实操作，不能用本次后端选择豁免该结论门。

共享 T0 P0 未全绿时，只允许跑 fixture 级 RED，不得给专项集成结论。

---

## 8. 报告模板要求

- 基线与四元组；
- 计划/实际执行条数，按 P0/P1 和组统计；
- 未执行/阻塞逐 ID；
- G-BOM/G-T0/G-QUERY/G-PY/G-JAVA/G-LIFE/G-UI/G-STUDIO/G-INSIGHT/G-SINK 判定；
- 关键证据：manifest、API、DB 对账、浏览器截图、receipt、采样对照；
- 缺陷与返工记录；
- DEMO/生产边界；
- 结论不得把未执行项写成通过。

## 9. B1返工补测战役（2026-10-03；尚未执行）

实施排序遵循72 N.9与主计划0：Ra安全→Rb身份/旧库→Rc平台UI→B2原生业务。本节不是新增套件，附录检查点必须附在原OJ/T0用例的证据包里；正式94/135/SP8基数不变。任何必要子场景未通过不得整案PASS；历史正例保留且标适用范围。

环境至少含：绝对路径隔离新库、真实旧schema/unknown投影升级副本、A/B两系统与同系统P/Q双producer、同名sid/turn但差异user/IO/trace/token、单授/双授/零授账号。使用token数为10和999等差异夹具，不用相同值掩盖串扰；所有列表必须非空后才能做逐行归属断言。记录来源配置hash、目录、授权集合、DB事实/投影行号，凭据脱敏。

Ra：播种截止、新账号/撤权重启、Trace辅助IO、洞察overview/tab/refresh/cache/audit、REL-018fallback及history/trend、零scope403与拒绝审计。Rb：辅助stats/cache/Bridge写、可信来源冲突拒收、迁移unknown重建/追加/幂等/合法撞号重启、outbox重试身份、入站canonical一致、旧深链302与JSON兼容200、授权候选409和同形404。每项先建立失败测试，再修复与定向回归；同模块Maven不得并发争用同一build目录。

Rc：**我方平台前端**启动，viewerPage独立context显式截图/DOM/me/API证据，校准逐项菜单权限，不先断言管理组消失。共享scope覆盖总览/指标/会话/Trace三视图/日志/洞察；系统/账号切换、授权撤销、旧响应晚到、导航刷新与后退都验证。不启动Studio前端；其一期仅SP后端轨A。组件测试29条绿不能代替此浏览器战役。

证据分级：组件/仓储→真实HTTP+合成源报文→原版应用真实运行时→原生业务receipt/生产环境。`b1_multi_tenant_verification.py`属于第二级，不能写“原始Jiuwen应用E2E已通过”。客户Collector三信号、Finance真实交易receipt、生产StudioDB/query/UI和生产身份归属仍是独立门禁。最终运行手册须给原版服务启动、环境准备、用户步骤、用例ID、成功/失败oracle与证据位置。

本批回收OJ-IDENT-01整案PASS为BLOCKED、TC-QRY-09为NOT_RUN；05/06设计已定，仍待实现/复验。OJ-LOG-01/QRY-10已有协议切片暂保留，不能推出完整G-QUERY；任何反例应重开。账本汇总必须从明细重算，不留全空骨架统计。源码修改后的最终审核/重构另按用户安排实施。

## 10. L-8～10本期落地验证门（72 N.10；待执行）

不是再登记三项遗留：按主计划§0A任务实现并跑以下门。用例附录的B1-L8/L9/L10只是已有正式ID的子检查，不增基数；组件/HTTP/浏览器证据分别记录，不相互代签。

| 门 | 测试层与重点 | 关闭所需证据 |
|---|---|---|
| G-L8 系统范围消费 | me投影与批量指标scope后端合同；API includeMeta/normalizer单测；Context代际/取消/撤权单测；各页非空真实浏览器 | 授权全集、选单域、零授三态；全部业务请求正确收窄，meta未丢；大屏/指标/会话/Trace三视图/日志/洞察均可辨归属。账号/系统切换、撤权、旧请求晚到、登录后深链均不闪旧数据、不跨域；范围不一致拒呈现 |
| G-L9 Bridge单一投影 | 旧POST诊断权限/CSRF真实HTTP、来源绑定服务测试、可靠ingest并发与重启、事实/投影DB对账 | 旧flat map拒绝且零写；canonical兼容请求与machine events共用事实/投影，无裸upsert；A/B/P/Q同id不串，重试/重复不增turn/token，序列冲突409。人类和机器入口权限不可互换，拒绝审计可归因 |
| G-L10 菜单/路由/API | 干净库固定角色oracle、独立viewerPage主体、明确逐项菜单断言、直达URL/刷新、API读写/CSRF/审计与账号切换 | 已授权展示配置保留，不要求组整体消失；所有禁止项不可见/不可达，禁止API真实403且DB零变更。仅脚本错误则修脚本并复跑；产品缺陷必须同批修复后复跑，不能只判“观感”就关闭 |

证据矩阵：每个浏览器scenario绑定actor、me权限与system集合、fixture身份、选中范围、实际URL、请求参数、applied_systems、DB前后值、DOM/截图；截图必须取该actor的page。负例至少包括零授权、部分授权、越权参数、未知对象与他域对象同形404、重复事件、同序列不同事件、受限诊断写、机器token访问人类POST、撤权与退出后的晚到响应。洞察scoped接口/缓存由Ra先收口，否则L8洞察集成不通过。

L10以“功能权限”和“数据scope”两组独立负例验证：单授VIEWER仍应拒管理API，零scope的查询拒绝不能证明角色路由正确；禁止项oracle固定列举，不调用产品filter函数计算期望。AUTH-E2E-003/004/010各检查独立留证，避免serial首红让其他负例未执行。新库、已有库角色定义一致且不重定义角色。

执行命令、文件与依赖见主计划§0A；运行时UI凭据、machine token仅环境变量，日志脱敏。本批不创建生产实现或执行这些业务用例，G-L8/9/10均**未关闭**；正式账本不因方案完善变PASS。完整验收还受Ra/Rb/G-QUERY/G-T0及真实上游业务门约束。

## 11. 第一包接续执行记录（1003；覆盖旧“仅方案未开工”的执行状态）

仅Task1：B1-R01/R02/R04/R11及B1-L8-01/02的后端子场景，不包含L8客户端/Context/UI，亦不代签整案。补充断言为producer与登记资源冲突不借会话事实、Satisfaction复合turn读取、保留可靠辅助指标、部分token缺证据不填0、目录WAITING旧fact短路与STALE/source_states保留、scope受控失败审计。真实HTTP用随机端口Tomcat及隔离H2，最终无排除full及独立审核后才签本包。

fc5869f无排除789全绿后独立审核发现四Important，当前返修中。补真实SQL A鲜/B旧及B无points/全集WAITING的逐系统状态、Satisfaction空日/未评价日null、Trace缺注册resource不借事实与授权快照后新增B不泄露的RED。末轮命令/退出码/XML/HTTP及scoped复核统一见 `docs/tests/observability/openJiuwen七仓AI业务可观测整合-第一包收口验证报告-1003.md`。正式94/135/SP8基数不变，完整G-L8/G-L9/G-L10与原生业务生产门仍开放。

Round1定向34、full798/0/0/0、157XML、真实HTTP24/3/9均已核；限定复审F2/F3/F4已修，F1仍有governed percent全非法/部分非法和空结果归一化丢状态。Round2同ID补三个主查询/真实SQL守卫，系统身份完整且非法数据不标FRESH；不得以798代签修正后代码，最后full/HTTP及限定复审后才关闭本包。

空结果归一化另测已有map中FRESH→NO_DATA、其他WAITING_*与STALE/NO_DATA保留及现有strongest总状态，无map旧合同不变。有效RED7/7失败零错误，后续必须分别取得GREEN/full/真实HTTP及复审，不能以测试设置错误作RED。

以上返修阶段文字保留历史，当前Task1已签收：最后7eeb703，定向35、full805/0/0/0、exit0，158XML，真实HTTP24/3/12；四Important全部独立ADDRESSED，Spec Compliance/Code Quality Approved，无新增重要回归。其他Task与G-L8/G-L9/G-L10完整UI/生产验收仍未跑；仅B1-R01/R02/R04/R11及L8-01/02后端子场景收口，不增加正式ID或改变整案账本。

同批入口清点发现Alert配置响应混合求值运行态，增加四路径detached投影及原实体/DB不变断言。修补前full安全取消，保留TERMINATED证据，不把wrapper退出0或部分XML当完整通过；修正后才跑最终无排除full。纯配置、业务数据及混合响应分别分类，不能仅凭名称判断。

## 12. 上游变更子检查（1003 影响评审承接；不新增正式 ID）

评审《jiuwen七仓变更影响分析 1003.md》的四条口径变动已全部采信并同批落文（`00` R-37/R-42 补注 + R-51～R-53、`71 v2.4` OJ-DD-16、`72 v1.20` OJD-52～55）。本节子检查**附在原 OJ/SP 用例证据包里**，不新增 94/135/SP8 正式 ID、不独立计 PASS；正式用例的既有判据不因本节改写。可执行断言明细见测试用例《附录：上游变更子检查（1003）》。

| 子检查 | 绑定 | 断言 | 层 |
|---|---|---|---|
| OJ-JAVA-07 上游引用刷新 | OJ-JAVA-07 | 判据引用钉 930@308d7bbf 实测（`OtelRail.java` 实例字段 rootSpan，OJD-52 显式挂账）；并发 ≥2 sibling、root 父子链互不交叉，禁止串行冒充 | L5 |
| OJ-PY 方案 B 直发探针 | OJ-PY-01、OJ-PY-04 | 上游官方 `otlp_codec.py` JSON 直发 `/v1/traces` 可达即记探针证据；认证/部分失败/重试/三信号一致性未端到端证实前不切默认（方案 A 仍为默认） | L2/L3 |
| OJ-BOM DRIFTED | OJ-BOM-01、OJ-BOM-05 | BOM 生成器修复后输出远端 tip 与 `DRIFTED` 标记；SDK 判版双处（pyproject=0.1.16 + 远端 tag=v0.1.19）；Java 版本披露与 `.16/930` 基线一致 | L0 |
| SP 探针基线 | SP-A～SP-H | 一期探针仍钉 `agent-studio@develop@ba3826e`；BOM 增记 `studio-2.0-1030@c78f5e7b` 状态行（零 `trace_summary`、原生 OTel；只跟踪不施工，触发重估条件见 OJD-53）；R-42 分轨读法判据仅适用 0.1.x 低码线 | L7 |

以上为1003历史待执行状态；BOM工具已具备远端tip/DRIFTED，七仓再取证未签；其余判定不因工具实现升级PASS。Java交付基线不变（OJ-DD-14）。

## 1004原生对账补测（OJ-PY/OJ-LIFE/OJ-E2E子证据，不增正式ID）

1005异常恢复包：按native-exception-design先真实H2取消→完成/失败/等待/开始反例，核状态/正文/数值/关联不覆盖、事实保留、水位/时间和新turn独立、sequence排序及二次重建；后原UI最终失败/实际停止/sample0与自有进程重启分开对账。模型仅依赖fixture，不mock原UI/WS/runtime，不手补事实，不拿配置或对象重建单测签E2E。E1–E5进行状态见新报告，正式94/135/SP8不增号。

E4代理扣住重复开始ACK与释放协议先红；原UI完成源开始行仍未ACK，runner核自有PID/StartTime后实际退出、新PID原workspace重启；source原body/15字段/producer/sequence与facts2/turn1/session1守恒、最终SENT/真实duplicate。原UI重连/Replay可查，不把协议单测的受控backend签为真实平台，禁止手改队列/盲杀。

异常终态补测：真实SDK将answer.payload.result_type=error归一到InvokeInputs.result，lifecycle exception为空仍须TURN_FAILED；普通answer含error字样不得误判、内层重试恢复仍完成、结构化error与取消共存取消优先。真实SQLite同turn/sequence/唯一终态，并无排除adapter目录回归；原UI实际500需独立复验。Core未丢结果，不改上游协议。

上述“Core未丢结果”仅answer通道成立；原UIrun2暴露controller_output/task_failed漏最终结果。追加Core typed及dict两形归一、真实stream外层AFTER_INVOKE获取error与原chunk保留、tool_result错误恢复answer不误判。先上游RED、模块回归与新wheel，再独立原UI复验；不改变原UI协议。

1005回放子检查补齐：列表/详情tokenSource的四种来源分别核验；Demo遥测同traceId跨系统碰撞不得合入他域，存量无turn的0不变。前端canonical NULL优先于旧summary的0与0ms，同时保留仅summary的旧载荷和附加metadata。来源、碰撞10例4F/0E→扩大42/42 exit0；summary反例5例1F→4文件28/28。最终后端936/936（177 XML）、前端98文件828/828/build、新版原Swarm UI正常链1/1均exit0，13件证据完整，见jiuwen-replay-semantics-20261005报告。原UI缺数/真实模型与原15字段/ACK/Trace/日志守恒同时验收；异常/取消/重启/sample0、历史假零重建、目录双跑仍NOT_RUN，不以正常链代签，不把全量数换算94/135/SP8 PASS。

同ID回归补测：真实授权HTTP token-cost无参数查询曾500，默认范围只从同一to倒推24小时，不能两次now超目录上限；仅传历史to三种视图应能查、显式超过24小时仍拒绝。真实目录3例1E→结合原HTTP/源查询16/16 exit0，不改原授权断言、不放宽目录门。完整全量另轮签证。

1005回放语义追加：按replay-semantics-design和72 N.14，真实H2事实→materializer→scoped列表/详情检查NULL/0/部分token、指定turn取消与session级取消不改完成轮；实际模型JSON含数组、foreign L0不猜model/TTFT、采样token不补可靠总量。Trace已有token数组解析与全0/无token差异单验。实际SessionDetailModal及normalizers检查NULL优先于旧alias、0仍显示、缺耗时提示；最后原始Swarm前端同回合API/页面缺数与模型、原有15字段/重试/链路/日志守恒。不得用合成摄入或单测取消代签原UI取消。

1005追加按72 N.14：真实已安装SDK外层lifecycle与CallbackManager验证模型失败恢复/最终失败/取消，只一条最终事实且同turn；显式取消异常优先于失败，status=CANCELLED。显式projection及query/result入outbox前四类PII掩码，边界密钥先掩码再512截断，普通文本/缺token保留。重启换producer配置后重投identity仍来自持久body。先RED再实现，adapter全目录回归；原UI新版正常链须再跑正文，异常/进程重启E2E未执行不代签。

新版SDK子检查：同版本不同commit须核实际导入module及产物hash。overlay只允许本仓tmp/test内产物，登记前拒绝外部目录；当前core真实按session registry双owner跨任务绑定，解绑owner不借foreign root。原UI以模型边界实际chat/model属性核GEN_AI及瀑布，不用latest-name伪span单测代签。有效root RED与新版全目录22/22见1005源合同报告，异常原UI矩阵仍单列。

后续补正：新API有但无owner时仍查旧host同session精确登记，两个都无不借外国span；外层不以MODEL_NAME覆盖实际模型，当前adapter24/24。混合JSON含otel.events数组不丢标量/模型/身份，合法结构值转JSON文本保DTO；坏JSON不可用、事件本身不猜kind，Trace/OTLP/Jiuwen96/96。原生Gateway/AgentServer独立批次，45秒限时等实际模型语义而非任意span到达，失败原始轮次保留；最新原UI结果以1005报告为准。

1005最终局部结果：原UIrun6加强真实chat语义及夹具全部父引用闭合后1/1 exit0，2源事件=2事实、turn1、Trace7/业务瀑布4/模型1/日志2及真实正文/重投守恒；adapter24/24、runner4/4、后端无排除917/917、175 XML。13件精选证据见1005源合同报告，不改94/135/SP8整案判定。下一包专验缺数不补0、模式来源、取消turn闭合及Trace token混合JSON，再补原UI异常/重启/sample0矩阵，不以源单测替代。

按72 N.13与执行合同从原UI真实发送无工具/无交易请求；机器凭据只环境，独立H2/Swarm工作区。真实Rail注册、source SQLite读取、平台事实表15字段、trusted system、session/turn、同trace/API、原Replay/树瀑布/无图/日志页面逐层核对。丢ACK代理必须先真实向平台交付再回503，重试同event获得duplicate且不双投影；不得fake成功ACK。首轮预热注册遗漏新Agent记OJD-62，先上游行为RED再修复复跑；不关预热规避反例。现有局部899/816/19不是本批新全量结果。完整账本仍94/135/SP8，逐案补映射。
# 1005 Studio接续执行补注

以72 N.15/R-65及studio-track-a-design为准；原后端backend-only、SDK0.1.10，新库/固定只读fixture。strict导入必须核重写后的IF/HTTP typed-ref和常量保真；503/timeout/坏URL须同时核SSE、workflow摘要错误码/原因与details。uv人工安装见Studio轨A-手动安装与接力-1005，安装成功只解除前置；source HEAD/补丁hash/依赖锁/有效配置分证据。SP-A–H八ID不变，现有定向切片不签整案。

# 2026-10-06 Studio Track A 与 SP-F 补注

**历史说明：本节的“最新run18/完整SP未齐”已被下方1007补注替代，生产限制不变。**

依赖环境已由完整哈希锁安装并通过pip check与版本核验。以run18报告为最新实测：固定SDK0.1.10，固定上游HEAD加10个逐项审核的工作树补丁；仅原始后端，无前端、无LLM、无真实银行操作。SP-F必须同时核合法PatternType.ROUTING数值0、评测指标通过、结果已持久化，以及结果trace_id唯一命中同workflow版本的源workflow_execution.trace_id。Trace转换保留component_type和trace_id；结果与源执行采用同一trace_id。当前run18为PARTIAL_PROBE_PASS，不豁免SP-A–H剩余资源、完整schema、SSE断连/错误输出检查，不改变94条OJ、135条共享T0、8个SP检查点基数。证据见Studio轨A完整依赖与原生后端复验报告-1006。

# 2026-10-07 Studio/手工入口同步（72 N.15–N.16、R-69/R-70）

SP8账本现为8/8 BACKEND_PROBE_PASS；run22/run23及本轮独立run19均14项、manifest PARTIAL_PROBE_PASS。两轨/方言指纹采实际PRAGMA；进程树RSS采样不作生产容量SLA。断连必须发生在fixture已收请求且客户端已有SSE字节时，检查无terminal、不伪finish、后端存活、重跑独立trace/行、缺/坏token401且零写。不强制零审计行；补interrupted行属上游产品裁决。Studio生产DB/身份ACL/reader/query/UI仍OPEN。

手工入口补测保留固定账号库，不套自动化新库/改密合同。隔离StatePath确认受支持后才执行，防旧入口忽略参数而操作真实pointer。无状态status、保护端口、越界/alternate-start、冲突PID保留pointer/不部分停、真自有PID可停、已退出PID安全退休共8条行为；测量3条及原runner6条共17/17。首次启动/账号持久登录/原UI交互/正常停止端口释放仍须独立真栈；当前端口已有服务且归属待确认，不盲停，不签该项。证据见1007安全报告，不扩94/135/SP8编号。
# 1012补测补充（原案不增号）

按72 N.29及trace-unavailable-axis-1012：实际偏移Trace无可信E2E时数字轴/比例条/相对首响线不可出现；结构/原值/Inspector仍可用。合法0轴仍0，正常正值瀑布不变。真实六页撤权只豁免纯UP探针/traces/health，不豁免任何列表/对象/聚合业务读取。先组件及原保留Trace RED，再最小修复/全量/build/原页复验；新冷端实测不是SLO通过。
# 1013 LOCAL46合批执行补充

BOM-04按1013用户裁决：本期两真实组合通过、错配及Finance/Studio未建通道拒绝启动，明确CHANNEL_NOT_BUILT原因；原四全通仅后续。测试实际Spring初始化失败/成功，不只调用字符串判断；无声明保平台多源模式，部分声明失败，绝不自动回退legacy。

按local46-1013固定46原案及完整条件统一迭代/末次回归。不新增ID、不改变判据，正式130/75/24待逐案证据。真实Redis与HTTP/隔离SQL联验；SEC-09补两同用户/一不同用户、原身份零泄漏、既有token不二次哈希、实际按token筛选。上游清单以当次EXPECTED_METRICS实际文件为准，21项逐名存储/拒收，查询窗口包含实际求值点。原生context不能以sink枚举或手工事件代签。

# 1015 Java请求级Rail隔离与原生可靠性合批

按72 N.26.2及`java-request-rail-isolation-1015`施工/测试合同执行，沿用原Java/日志/可靠性用例，不增正式ID。先同sid交叉hook与可信请求Session反例，再模块全量/制品守卫；最后在独立Task6 H2/平台/Collector中一次运行原UI、HTTP/SSE、活动取消、同sid双Task、跨sid非流式与ACK丢失崩溃前后共8案。逐task核可靠源、事实、Trace父链和日志；阶段失败即阻断后续崩溃操作。真实银行receipt、其他旧Rail/hosted路径、原18文件102案及最终独立审核另按原判据。报告见`jiuwen-java-reliability-isolated-20261015.md`。
# 1015 hosted Java 续修补测

1016结果以jiuwen-java-hosted-isolation-20261016为准：定向67、全量545含5skip、默认8/8和hosted补跑2/2分轮；两轮停机14/4事件对账一致。Ext turn不等同Task，按显式请求Trace关联；不修改澄清多轮产品合同。正式用例分母与判定不变，同实例原生及DeepAgent委托另验。

依据72 N.26.3及java-hosted-request-isolation-1015。先复核源码漂移后共同绑定25项，再以真实Core callback和OTel exporter反例验证非默认handler的query/stream可信父Span、缺载体、独立Session及取消晚回调；扩展无排除全量和重新打包后，原默认Demo UI回归与真实hosted示例HTTP/A2A整链分别记录。示例没有UI，不能把默认UI代签hosted页面。共享9090/8765和历史库不作为写入测试目标，正式164/41/24不预变。

2026-10-16补测结果依据72 N.26.4及`jiuwen-java-hosted-same-instance-20261016`：HostedOnly fresh run实际执行本spec三项hosted原生E2E 3/3；同一hosted进程内agent-a与sid以模型wire栅栏证明HTTP/SSE双请求真实重叠。每Trace核HTTP/chain/GEN_AI及父引用；停机后6条源事件、Inbox与Fact逐字段相同，Replay两轮各指向本Trace。共享服务未改，正式164/41/24不变；默认原Demo UI和崩溃案在HostedOnly中明确为NOT_RUN。
