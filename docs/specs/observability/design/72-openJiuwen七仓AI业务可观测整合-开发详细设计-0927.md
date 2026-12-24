# openJiuwen 七仓 AI 业务可观测整合开发详细设计

1018 P-161补正及接口入口：79-P161合同/接口签名草案及专项方案/原26子用例；方向已确认，**现在不开工**。实际JiuwenCoreAgentExtHandler及hosted/动态目标同一接纳边界open一次；入口owner时叶子session-events关且不建Outbox；平台1.1拒收/隔离/等待不得新增UNKNOWN sessions，C17/18守卫开启同库重启。event_id精确64hex，现有exists即重复须改为规范化envelope相异409；显式WAITING_USER原因，SCT-02不代FE-06/SCT-08。取消根owner复用原1.0 SESSION_CANCELLED/原TYPE_CANCEL，不新增1.1取消。未来从干净已提交树、新独立m2及制品目录构建，原脏WIP和运行闭包不动。26专项全NOT_RUN，94仍73/3/17/1，SCT-04/05/06仍FAIL。

**1018末次现行（覆盖下方阶段快照）**：银行94=73 PASS/3 FAIL/17 NOT_RUN/1 SKIP，本批累计关闭11案；CAR-13最终最小环境档A原Java/原手机UI/平台11项对账通过，与真实qwen3.7-flash档B分别冻结，不互代模型效果。P-165/166尾注去重、fixture环境与失败回收三项局部意见已独立复核关闭；UI最终135/18文件、build2.21s，源561/82 XML及五跳过范围保持。39精选零命中。CAR-11完整升级、EVT-05、P-161及整包独立审核仍未完成；下方72/134/133及“末次A待验”等只对应此前节点，保库和79/80/229分账不变。详本批修复报告。

**1018末次现行**：银行94=72 PASS/3 FAIL/18 NOT_RUN/1 SKIP，本批新增10案。79 P-163保留sampled/random、清保留位：RED10例8F后GREEN10，最终clean package561/82 XML/0F0E5skip、实际退出0；closure-l2 ext371094B独立冻结。真实sample0三输入Trace0/Replay3/26632ms及页面、sample1原UI余额及平台11/11通过。原UI最终133/build，非吸收question说明保留、真实两候选原ID点选同sid COMPLETE；不代P-161多轮回放或CAR-11/EVT-05完整升级签收。EVT-13 owned6/6、52 WAITING和RUN-004正控制/恢复GET闭环。31精选零命中，局部复核不代整包；下方旧数字及待验阶段由本段覆盖，保库/分账/图事实边界不变。

1018银行续包当前：79 P-155至P-160和本批修复报告为本批落点。94=70 PASS/3 FAIL/20 NOT_RUN/1 SKIP，已补8案。旧query可信观察/身份双filter、结构化错误终态、runner绝对仓路径/委托映射/日志开关及出站采样位已修；完整源fresh559/82 XML/0F0E5skip、实际退出0。零采样三真实轮Trace0/Replay3/31763ms与页面31s/Token缺数通过。P-160追问源卡优先修复已4例及完整132/build，原生点击和平台对账未签前仍保留EVT-05。共用历史库不清，79/80/229不混签，真实图/取消/金融receipt仍须源事实。

**1018兼容线现行（报告§9、79 P-149至P-153）**：用户已选兼容提交优先；正式源整体换c2b801fac、130源/82版权/二次SHA与七仓守恒。源边界修复owned全新构建91/17 XML；原bank42/1F保留，测试判据补正后44/11 XML、11模块构建绿，原生黑盒profile仍未跑。新3旧+1指纹与成品守门、预检24/15及实际运行5门通过。原手机UI抓到结构化错误冒COMPLETE，17组先红后绿并真实错误腿通过；模型两路直连均403 insufficient_quota，成功业务未过，Replay completed与Trace ERROR反例仍需F源修。累计94=62 PASS/5 FAIL/26 NOT_RUN/1 SKIP，不是c2b62案全部复验；共享历史保留、只新增真实失败观测，229/80及独立审核不变。下方版本待定/6cdf现行/源边界未修均为较早节点。

1018银行专项施工收口：JSON/protobuf六别名共用NormalizedOtlpIngest/原DTO治理，官方native ACK/Status、none/gzip、wire与展开8MiB、2000整体边界、AsyncContext/ReadListener的8活动/8队列、idle默认9s先于容器10s/总30s；新SessionEvent投影写前治理不改历史/因果身份，结构值保留但不赋身份。默认fresh1333/235 XML、协议67/原生16，661输入未在构建开始后变更；平台995/build、FE-04原手机页及最终owned4/4/几何/停机SQL通过。79银行账61/5/27/1，19行新PASS；SEC-12姓名三通道仍NOT_RUN，5原FAIL未闭。共享旧进程未部署、Collector仍默认，229与80不增签，详79 P-130～P-143及1018报告§7。下方原生接收器待/最终fresh待等为较早施工快照。

1018共同摄入施工补注：79 P-133至P-137及银行测试方案§13为本轮落点。新增protobuf六别名与官方Export响应/Status，none/gzip，仍复用NormalizedOtlpIngest及原有身份、脱敏、指纹治理；旧“入口仅收JSON”为改造前历史，Collector JSON默认路径不移除。Future跨线程读取ServletInputStream被真实线程栈证伪，改AsyncContext/ReadListener（8活动/8排队、idle至多10s、总30s含排队、wire/expanded各8MiB、2000 span，async dispatch重新机器鉴权）。普通结构值与事件属性补齐不放宽身份/指标来源能力门；原标量序列化须逐字节兼容。新事件safe_projection写前治理不回写历史Fact、幂等号、因果引用与状态；不安全因果引用拒收而不换键。默认fresh与全部原生尚未完成，不借此关闭R19-OTLP全域缺口、94 PRO行、229或80原案。

1015可靠事件对账自动化与停机后复核：SQLite/H2身份合同RED后JS 4/4、Python 3/3通过；新增停机后runner及安全边界行为测试RED/GREEN 11/11，完整观测Node套件68/68。runner复读既有真实原手机UI样本：服务停机身份核验后，源Outbox、平台Inbox、Fact各1条，event/复合身份/Trace一致。H2 URL限制为AUTO_SERVER=TRUE、IFEXISTS=TRUE及可选MODE=MYSQL、DATABASE_TO_LOWER=TRUE；phase与输入/输出路径按真实路径约束owned tmp/test，拒绝H2 INIT等未允许选项。没有重跑业务UI或Provider；只闭合一条既有run的停机后对账子条件，完整TC-REG-03仍OPEN，正式164/41/24不变。详N.33.7。

1015 REL-018当前状态：用户已选择保留raw-counter/metric_fact原判据并批准隐藏内部操作数方案，不接受Span替代。后端实现已完成，默认fresh全量1265/1265通过；原生手机UI已产生真实raw started事实，但本轮未产生provider失败事实，REL-018 API/UI断言未到达。复核确认本次手工启动调用没有传可选`-ModelOverride`；本地启动参数合同8/8通过，但不代真实provider E2E。该负样本仍需在本地provider凭据轮换后重跑；TC-REG-03仍OPEN，正式164/41/24不变。详见N.33.6执行记录。

1015可信receipt代码审查：旧Spring默认BankingPort实现为MockBankingService，转账结果从本地随机流水号构造；SessionBridge只发布TURN_COMPLETED/TURN_FAILED，不持有银行结算真值。平台无法凭现有载体补造可信receipt，Finance交易真终态仍需真实业务服务/可信发布者。

1015 Trace首屏复核：正式owned副本browser9/9中性能案首行3827ms、列表API977ms、单请求、预算5000ms通过；当前254项前端输入SHA/字节数逐项一致，因此沿用证据、不重复跑。7089/7161ms保留为改前阶段失败，OS冷磁盘性能仍OPEN。

1015 AI洞察冷端诊断：owned平台副本三次新BrowserContext且洞察scanCount初始为0，96指标、七Tab功能E2E均通过；其中后两次重启JVM/Vite，首样本复用刚启动但已错误路由访问过的进程，不冒称三次都是应用冷启动。三样本首API中位数7930ms、首屏11907ms、七Tab 16452ms。缺获批时延阈值，不签洞察性能、物理冷盘或生产P95；正式164/41/24不变。临时`/obs`入口和Actuator探活错误均已在runner修正，产品代码未改；详N.34及测试报告`jiuwen-cold-insight-performance-20261015`。

1015旧图只读补测：owned副本上的7条真实历史Spring Trace已覆盖五种definition节点/边规模与COMPLETED/WAITING_USER两类结果；E2E-092/097通过。最近100条未命中只代表阶段窗口；全历史只读SQL确认21条L0祖先/TransferGraph候选，其中16条含L1、9条无≥2秒span。后续E2E-094在owned隔离副本用真实候选经system-scoped API进行Playwright页面断言1/1通过，完整Node套件72/72；外层runner清理曾非零并已手工核验回收自有进程树。无businessRuns边执行证据，不将定义边或Span顺序冒称已执行路径；旧图动态路径/全场景仍OPEN，正式164/41/24不变。详N.33.5末尾复验。

1014 UNKNOWN/Trace末次：独立管理员持久诊断、候选投影/限定索引选路/有界回填/READY前门、详情按需加载已实现；fresh1257/225 XML及662输入同、前端981/build/254当前SHA同、正式制品副本browser9/9，首行3827ms/API977ms。独立实现审核问题关闭；只TC-UI-02新签，实测164/41/24、LOCAL34/12、余65=12/13/22/18。报告jiuwen-unknown-trace-projection-20261014为证，下面本包“待验/163”均阶段历史；不代共享部署、OS冷端、REG03102全绿/真实业务及最终历史分支审核。

1014 TRACE-IDX选路实证补正（该阶段实测/判据，性能状态由10-15复核更新）：仅加candidate前置索引仍20153项扫描，优化器选旧索引；只读诊断限定新索引后103项、总数50不变。投影两分支显式USE INDEX限定新覆盖索引，schema、JPA建表与离线工具均交付该索引；必须先迁移再启用新查询，旧查询回滚保留。详unknown-trace-projection-1014。该阶段的真实大副本/5秒/fresh“待核”已由后续正式浏览器9/9及当前254项SHA一致证据覆盖；用户确认18:36～19:27休眠/暂停或卡顿，相关失败保留、该时长不签性能；OS冷盘仍不代表。

1014用户新裁决：UNKNOWN按独立管理员诊断区实施；Trace采用查询投影方案。详施工/测试合同[unknown-trace-projection-1014](../../../plans/jiuwen-resume-20261004/unknown-trace-projection-1014.md)。下文“UNKNOWN未裁决”及LOCAL46第3项将其混入业务授权来源区的旧描述作废：新入口只读持久UNKNOWN汇总及有界Top-N、权限OBS_ADMIN_DIAGNOSTICS、懒加载/撤权丢弃，不赋权、不含原文，不flush。Trace可空候选字段与索引仅加速、保现分类/NULL回退/ACL/计数排序，历史有界回填先副本验证。两项均施工中，正式163/42/24及REG03未签状态不变。

TRACE-ENTRY-1014补正：投影后真实首屏仍7089ms，API2789ms，但请求直到3895ms才发；网络证明TraceExplorerPage静态引入关闭的Drawer使三视图模块先加载。本轮最小补按需加载详情抽屉、仅实际打开时挂载Suspense；列表不依赖详情模块解析，不删三视图、不改API/深链/关闭返回/授权。先真实浏览器模块请求反例，再前端最小修复/全量/build/原性能三案，5秒判据不放宽，OS冷磁盘另验。

TRACE-IDX-1014：按需加载及审核返工后4浏览器/82定向通过，但原5秒案7161ms，列表已提前1762ms发而API5015ms。实际计划定位system前置+IN导致两分支各扫描全索引，追加candidate前置覆盖索引（原索引保留）；10k噪声夹具先20153扫描RED，修后实库计划/完整回归/原SLO待验。详情首次打开后保留挂载，局部错误边界保列表/Close/原会话三元组，原不可聚焦span改同样式原生button；完整前端112文件981/981已通过，修前980与中止full不代最新结果。

1014末次现行：UI06已签，正式163/42/24（OJ68/11/15、T095/31/9），LOCAL46为33已签/13未签，余66=13/13/22/18。真实factory配置在副本装载，21ID×全局/Python/Java配置/实际batch/DOM逐项通过，原配置恢复；最终171820为1/1、exit0，独立中文断言/UTF-8及目视正确。恢复库原自定义20-ID不覆盖共享；160158乱码假绿明确作废。657输入同、测试-only不重复构建/部署；REG03仍83/4/15诊断未签。下文32/14与162均为前阶段。

1014 TC-UI-06裁决已明确：用户要求按真实21个完整目录ID验收，旧19为历史文字错误。56 DD-13及T0方案/用例同步；只读专项逐ID核固定92afed9清单、当前Factory、全局/双系统配置及大屏实际消费，不混目录ID数与卡片数、不要求跨系统业务值相等。实跑前不预签；下文“19/21未定”仅裁决前历史。

1014 REG03执行补充：旧18文件102已实跑，末次两子批按文件/标题去重83通过/4失败/15跳过，仅诊断非一次全绿，正式162/43/24及14本地不变。旧“执行0”转开跑前历史。剩Trace首屏5秒门未达、REL-018/RAG真实源缺口、旧图场景前提及可信receipt；原判据不放宽，详统一报告REG-03节及精选统计。

问题处理REG-1014-ISO：API同源保护不足以隔离旧手机浏览器Vite代理，首完整轮可能追加共享合成公共事件，无清理/reset；新增范围未核定，不宣称整轮零写。测试工具所有HTTP方法及重定向失败关闭，两手机页把公共事件真实转发副本、保原状态正文、未模拟业务异源API拒发；不改console性能缓存模式。新反例先红后绿，Node36/36。后续旧Spring真实业务须独立专用客户端/显式目标及可信receipt，不能借控制台管理员请求发往业务进程。用户把UNKNOWN问题交另一AI不等于ACL裁决；该载体及共享启停本轮不接管。

1014 REG03测试夹具补正（不改产品判据）：旧18文件102测试含字典发布/恢复/reset，必须用离线副本和独立测试端口，不复用主人共享DB。旧anonymous/无CSRF HTTP不是当前认证后的可执行夹具；使用worker级已授权API给beforeAll/afterAll、内存cookie状态给每个浏览器context、逐次CSRF给同源console写请求，logout/dispose收尾，不落storageState或秘密原文。登录服从现有formLogin表单合同，不能用JSON请求401误判产品业务回归。全102完整结果才评REG03，首轮故障保留；旧手机银行原生业务仍独立，不以mock UI代REG01。

1014 LOCAL46统一验收增量：以jiuwen-local46-20261014报告/逐案精选及正式账本为准，本批32原案已核签，162 PASS/43 NOT_RUN/24 BLOCKED（OJ68/11/15、T094/32/9），余67=14本地/13依赖/22Studio后续/18外门。默认fresh1243/222 XML、0F0E0skip、07:56、exit0及657输入同；前端111文件976/build12.90s。保库新制品原Swarm6+五页七Tab1、Java原Demo7+五页1、原指标1、原生压缩1、窄屏1均通过，实际元数据读侧R5整改及限定独立复核关闭。压缩临时阈值已恢复，已验manual085751当时READY7/7，604/1405历史内容同。下段待验/130基线保留为阶段历史；未签14、禁外发/旧系统完整回归及最终整个历史分支审核不冒关闭。19/21真实基线与UNKNOWN诊断ACL仍等明确裁决。

1014运行态变更提示：本轮未启停共享栈，但manual-current已由另一操作变为manual-20261014-114520；只读status为READY且7/7存活，657后端输入SHA仍同。旧原生证据不自动签新栈；未核有效配置/新日志且未扩大卫生冻结范围，已询问启停归属，不接管进程。

1014本轮补签仅OJ-SEC-04：762件冻结输入SHA/字节守恒，111处逐项非秘密核查、59组精确次数豁免、两必需源模板追加扫描0命中；出版层日志模块定位误报另精确核查。不发布私有凭据/原库/含Bearer配置；不泛称历史全分支或生产安全。前31独立证据审核未见需撤签问题，补扫两件执行者已核、追加独立复核待。18旧spec已收集102测试但执行0，字典写用例须隔离副本，不在共享库重置。详统一报告安全冻结章节。

1014 LOCAL46-R5数值补正：合法机器元数据的整数、小数及科学计数表示均需经过同一展示治理。数值只在治理检查时转无指数、去尾零的十进制文本；命中敏感规则才返回掩码，否则保留原Number（例如epoch=0、版本=7），不改写存储事实。整数HTTP真实1F后修、浮点追加反例后修；编译中的旧全量已主动取消，不能作修后签收证据，待源稳定后统一默认fresh。

1014 LOCAL46-R5：独立复核确认上下文元数据也可能由合法机器事件携带非安全字符串，不能仅信任cv1生成器。先增加组件敏感元数据1F及真实HTTP读链反例；SessionService.contextChain仅对外读侧使用既有IngestMaskingPolicy四类规则，前端共用组件再用现有maskSensitiveText防御。版本、前驱、event/turn标识及字符串epoch只作受治理展示，不用于重建/查询身份；正常cv1/技术ID不变。保持源审计事实、主键、去重摘要及其写入合同，不批量重写历史；这不声称可靠事实库任意生产者原始摘要已全域完成PII治理。修后须默认fresh后端与前端最终回归、保库新制品/实际原生压缩复验，之前1242和975类结果只作修前基线。

1014 LOCAL46原生压缩补正：真实原UI三轮已经产生CONTEXT_COMMITTED→CONTEXT_COMPACTED→下一提交，源SQLite与平台API引用逐项一致，但当前路由SessionDetailModal不显示contextChain（旧SessionReplay显示不等于当前入口已接）。整改只提取共用SessionContextChain只读组件并接两个回放入口；normalizeSessionDetail原有spread已保全数组，不重复改它。按后端显式eventId/contextVersion/causedByEventId/turnId/epoch显示，不从相邻项推引用、无事实不造链、React纯文本及长引用换行。先组件2F/1P及真实原生页面RED，再相关定向、前端最终全量/build、实际压缩复跑；后端编译输入未变，复用本轮默认fresh1242。该项不等于已签OJ-SESSION-05，不改229分母或Java旧键R-28口径。

1013本包最新：H3/insight-implementation-1013与jiuwen-insight-implementation-20261013为准。MAPE明确后一PASS、洞察03～05实现后三PASS，06仅补回归；工具实测130/75/24（OJ47/32/15、T083/43/9），99未签=46本地+13依赖+22Studio后续+18外门。默认fresh1221/216 XML、最终前端109文件965/build、平台浏览器2/原Swarm6项均exit0；保库READY7/7与历史604/1405内容同。下方126/79/24及“无端口/无引用/待用户裁决”保修前历史，不再是当前现状。

1013洞察合批末次：以H3/insight-batch-1013及jiuwen-insight-batch-20261013报告为准。只新增签OJ-INSIGHT-06：16次真实洞察HTTP、21表语句级零DML/非空当窗正值/全列摘要守恒、零命中与回滚写正控制通过；一次默认fresh1201/213 XML、0F0E0skip、wrapper426903ms/exit0，617输入同。前端247输入同复用960/build；本批仅新增测试，不部署、不重复原应用。正式126/79/24，103未签=50本地+13依赖+22Studio后续+18外门，其他判定同。03/04缺LLM解释通道、05缺当前v2事实引用及页面接线，仍NOT_RUN；MAPE01未裁决。下方125/80/24是本批前基线，不覆盖本条。

AUTH-1013-01工程子包完成：N.32及jiuwen-auth-entry-20261013为准。两兼容提交态探针真实RED，前置既有RequireAuth后联合27/27、完整前端109文件960/960与build、受控真实浏览器2/2、原Swarm/真实四角色及页面矩阵6/6均exit0；247前端输入SHA同、616后端输入同复用前包fresh1198，不冒称本轮新跑。604/1405历史内容摘要守恒，22件精选及报告扫描0命中。仅局部闪现已修，旧偶发等待未唯一归因；正式125/80/24不新增签收，MAPE01仍待明确裁决。

TOPO-EXEC-03最新状态（2026-10-13）：N.31/OJD-63工程子包已收口。默认fresh后端1198/1198与212 XML、前端109文件956/956及build、共享隐私浏览器4/4、原Swarm相关回归9/9、Java当前仓Demo UI/整链相关回归7/7均通过。离线备份SHA核实，部署前后及测试后604旧会话/1405旧轮次内容摘要一致；manual-20261013-152801为READY7/7。ACCEPT-1013-01另修账本汇总漏检，14条守卫通过；只纠正OJ汇总，四账本逐案行SHA不变，正式仍125 PASS/80 NOT_RUN/24 BLOCKED，不新增ID。报告见 `docs/tests/observability/jiuwen-sensitive-identifiers-20261013.md`；隐私合成合同与原应用回归各有证据，不称原生上游敏感图路径已验证。

TRACE05最新状态（2026-10-13）：以F1、message-formats-1013及jiuwen-message-formats-20261013报告为准，已签OJ-TRACE-05；正式125 PASS/80 NOT_RUN/24 BLOCKED，104未签分为51本地+13依赖+22Studio二期+18外门。下方各包的统计与“待验”仅是各自当时快照，不能覆盖本条现行状态。

1013循环／分支包当时末次以F2/topology-executions-1013及jiuwen-observed-executions-20261013为准：该包只新增TOPO05，正式124 PASS/81 NOT_RUN/24 BLOCKED，105未签=52本地+13依赖+22Studio后续+18外门，原92本地闭40（均为TRACE05签收前快照）。默认fresh1191/212 XML、最终108文件925/build、平台browser7、原Swarm9/Java7均exit0，616/245输入收尾SHA同；保库manual042546 READY7/7、历史604/1405四摘要同，49件精选SHA/扫描0。Native-final2的401和两浏览器失败保留，串行final3绿不称历史唯一根因；TOPO-EXEC-03标识治理、AuthShell旧偶发、Studio06、洞察/依赖/性能/最终独立审核仍开放。下方123/82/24与05待验均阶段历史，不改完整性false或总次数口径。

1013推断边末次：F2/topology-inference-1013及jiuwen-topology-inference-20261013/34件精选为准。组件4F/1P及浏览器2F→GraphRunView最小修复→定向23、末次107文件919/build、冻结browser6、原Swarm9/Java7均exit0；244前端输入同、615后端输入同复用默认fresh1188，历史604/1405同、manual015126 READY7/7。仅TOPO04新签，正式123 PASS/82 NOT_RUN/24 BLOCKED（OJ41/38/15、T082/44/9），106未签=53本地+13依赖+22Studio后续+18外门，原92本地闭39，其他判定SHA同。首full918/919登录等待偶发超时保留、原样定向14及第二全量绿不宣称根因已修；指标只重核原首完整5m，不称新第二窗。下方122/83/24/待验保历史；05循环/并行、06Studio、TRACE05、洞察/真实依赖/性能/最终独立审核仍未签，MAPE01待裁决。

1013静态拓扑末次：F2、topology-binding-1013及jiuwen-static-topology-20261013/34件精选为准。精确静态绑定v1却null有效RED8例1F→最小只读投影→定向35/35→默认fresh1188/211 XML、0F0E0skip、485010ms、exit0，615输入SHA守恒。保库manual015126 READY7/7、604历史会话/1405轮四检查摘要同；实际浏览器4/4、原Swarm9/9、Java当前仓Demo UI7/7均exit0，完整5m原生指标760源点/58匹配/0失败，未映射族保留。仅新签OJ-TOPO-01/03，正式122 PASS/83 NOT_RUN/24 BLOCKED（OJ40/39/15、T082/44/9），107未签=54本地+13依赖+22Studio后续+18外门，原92本地闭38；其他人工判定SHA同。前端243输入同故复用前包914/build，非本轮重跑。下方120/85/24、施工待为历史，不代TRACE05、其他拓扑/洞察/依赖/性能/最终独立审核，MAPE01仍待裁决。

1013时钟末次：以72 F1、clock-mixed-1013及jiuwen-clock-mixed-20261013/精选manifest为准。CLOCK-1013-01两入口真实2F→定向9/9→默认fresh全量1180/210 XML、0F0E0skip、549.317秒、exit0，614输入SHA未变。非空999正常/1负值与独立oracle一致，合法0ms FRESH；原时间/父边不改。保库manual005657实际READY7/7、834MB离线备份核SHA、历史604会话/1405轮四检查内容摘要相同。末次合同3/3、角标31=SQL31的1/1、原Swarm四角色/可靠对账5/5+五页面七Tab1/1+原生5m指标1/1+部署指标2/2、Java当前仓Demo UI/HTTP/SSE/日志7/7均exit0；源窗973点/79匹配/0失败。前端未改，243输入SHA与前包914/build一致，明确复用而非本轮重跑。仅新签TC-SKEW-06/OJ-TRACE-04，正式120 PASS/85 NOT_RUN/24 BLOCKED（OJ38/41/15、T082/44/9），109未签=56本地+13依赖+22Studio后续+18外门，原92本地闭36。29件精选。首夹具/旧部署负值/部署路径脚本失败保留；旧负指标事实不追改。下方118/87/24及本包待验是历史，不代其他拓扑/历史坏值读防御/真实依赖/性能/外门或最终独立整包审核；MAPE01仍待裁决。

1013当前施工：F1/clock-mixed-1013针对TC-SKEW-06及OJ-TRACE-04，CLOCK-1013-01双入口真实负Timer污染2F已最小修复，默认fresh定向9/9、exit0，后端无排除full/输入冻结运行中。旧共享栈同缺陷SQL已复现，保库部署与最终原生/角标待；正式118 PASS/87 NOT_RUN/24 BLOCKED不预变。原时间/父边不改、合法0ms正控制通过，旧合同负事实不追改；本包不代历史坏值清洗、其他拓扑/性能/外门或最终独立审核。下方113/92/24为前包历史。

1012 日志整案末次：以72 F3增量、log-navigation-1012、jiuwen-log-navigation-20261012与精选manifest为准。LOG-1012-01/02/03已真实RED→GREEN：安全标量投影、同系统精确producer登记、未知码/无码/冲突分开，完整三元组导航；Trace来源URL在目标页核实际单系统，授权外来源前置拒绝避免首查覆盖提示，不改变R-41对象ACL。默认fresh后端1173/208 XML、0F0E0skip、09:15、exit0，612输入冻结未变；末次前端106文件908/908、743.40秒、build33.08秒均exit0，244输入冻结未变。Java演示UI正常7/7（含2合同夹具）与sample0真实404点击1/1；Swarm原UI四角色/可靠对账5/5、页面七洞察Tab1/1、六页撤权6/6，runner均exit0；功能不是性能/生产/客户门。保库离线备份与SHA核实，历史604会话/1405轮三次内容摘要相同。仅OJ-LOG-03/06新签：正式113 PASS/92 NOT_RUN/24 BLOCKED（OJ32/47/15、T081/45/9），116未签=63本地+13依赖+22Studio后续+18外门，原92本地闭29。24件精选文件扫描0秘密；根E2E脚本SHA为测试后捕获，不冒称整仓启动冻结。下方111/94/24、日志待及旧全量902/907为阶段历史；SKEW06非空基线、真实Redis、冷端性能、最终独立审核和MAPE01裁决等仍开放。

1012 双授权查询末次：以jiuwen-query-http-20261012、query-http-1012及精选manifest为准。真实机器摄入A/B/C→隔离H2→VIEWER仅A/B双授权，30次查询18个200/12个403；指标7/11、不泄漏C=999，全集/显式收窄、逐行system_key与旧systemKey同值、服务端applied_systems、伪造范围/越权/撤权后零授权/NO_DATA及SQL守恒全核。QUERY-1012-01真实5F→四处最小只读别名修复，默认fresh定向5/5，全量target095757为1170/208 XML、0F0E0skip、07:57、exit0；612输入启动前冻结且SHA不变，前端兼容3文件33/33。仅TC-QRY-01/08/09新签，正式111 PASS/94 NOT_RUN/24 BLOCKED（OJ30/49/15、T081/45/9），118未签=65本地+13依赖+22Studio后续+18外门，原92本地共闭27。下方108/97/24、查询待核及三个NOT_RUN为阶段历史；原夹具失败均保留。未部署共享栈或修改历史库，不代真实Redis、原生UI/三视图、性能或最终整包独立审核；MAPE01仍待明确口径，不静默改判。下一补剩余摄入并准备保库原生验收。

1012 查询问题QUERY-1012-01：真实HTTP第二轮五方法5F/0E，已排除首轮两个夹具错误（5m求值窗口与业务Trace名称），四类行均只带systemKey而缺原案system_key。根因在MetricPoint/TraceListVO/LogEntryVO序列化及SessionService列表map，不在SQL归属或ACL。按query-http-1012最小补同值只读snake别名，旧camel字段/分页/指标身份全保留，服务端scope与存储不动。修后默认fresh定向/全量、范围伪造/越权/零授/NO_DATA及SQL守恒待；QRY01/08/09仍NOT_RUN，正式108/97/24不预变。

1012 指纹/回滚末次：以jiuwen-fingerprint-rollback-20261012、fingerprint-rollback-1012及精选manifest为准。真实BusinessEventMetricProjector→SQL/H2，固定92afed9独立字面SHA，事件重放不增量、异ID保两事实、row42回退及无身份零写；system不进指纹。真实ingest双系统同SHA，56 §I只读检查1冲突/system_count2，据此拒绝回退全局唯一键，未执行DDL且无自动runner声明。定向4/4首绿，默认fresh target092449全量1165/207 XML、0F0E0skip、11:29、exit0，611输入SHA守恒（根catalog补录时与已复制classpath SHA相同，未伪称启动前全捕获）。仅TC-FP-04/05新签，正式108 PASS/97 NOT_RUN/24 BLOCKED（OJ30/49/15、T078/48/9），121未签=68本地+13依赖+22Studio后续+18外门；原92本地共闭24。下方106/99/24及FP待是阶段历史。MAPE01仍NOT_RUN待明确答复；无生产代码修改/共享部署/历史库操作，不代MySQL、原生UI、性能或最终整包独立审核。下一query-http-1012补双授权真实HTTP，不把systemKey近似当原案system_key签收。

本包问题处理及跟踪（MAPE-1012-01，2026-10-13已关闭）：用户接受96盘点、22原始实时项数值差异0、74不可比数值空白/逐项原因、显式ID设计变化单列。六精选SHA/CSV/当前测试夹具SHA与默认fresh1201中专项5/5只读重核后，仅TC-MAPE-01转PASS，正式127/78/24。见jiuwen-legacy-dualrun-20261012 §7；旧待答复均保历史。不新跑parser/部署、不补数或恢复旧TTFT覆盖；MAPE05早已PASS不重复计数。

1012 A3完整旧路径双跑末次：以jiuwen-legacy-dualrun-20261012、legacy-dualrun-1012及精选manifest为准。固定92afed9完整999行旧parser，当前目录/真实SQL/隔离H2独立双跑；96唯一ID逐项覆盖，22原始实时项18字段一致、数值差异0，22派生/35WAITING_EXTERNAL/17WAITING_SOURCE不填数。显式QLT-011冲突旧覆盖RUN-004、新显式优先并NAME_MISMATCH=1，双方实际SQL单列，不称全行为零差异。默认fresh target074048全量1161/206 XML、0F0E0skip、08:34、exit0，专项5/5、6.083s，611源树SHA守恒。MAPE05原已PASS只补证，MAPE01判据歧义MAPE-1012-01待用户明确答复，仍NOT_RUN；正式106/99/24、LOCAL70及229判定不变，下方full在跑/待新增MAPE05为阶段记录或纠正前表述。无生产修改/共享部署/历史库操作，不代原生UI、性能或最终独立整包审核。

1012 A3 profile文件生命周期末次收口：实际文件删除/修改→启动快照/同运行快照/新启动正控制→生产摄入及持久SQL，两方法首绿补完整验收，无生产修改。默认fresh target064844全量1156/1156、205 XML、0F0E0skip、6:53、exit0；专项2/2、XML2.613s，608输入树SHA守恒。仅TC-MAPE-08/TC-MAPV-07两原案新签，正式106 PASS/99 NOT_RUN/24 BLOCKED（OJ30/49/15、T076/50/9），123未签=70本地+13依赖+22Studio后续+18外门。原92本地共闭22；详jiuwen-profile-snapshot-20261012及精选manifest/full摘要。下方104/101/24、全量待及生命周期未签保阶段历史；未部署/动共享库，不代96旧新双跑、原生UI、性能或最终整包独立审核。下一legacy-dualrun-1012，固定完整历史源码，22实时候选/74不可比不造数。

1012 A3 profile文件生命周期补验收：按profile-snapshot-1012及jiuwen-profile-snapshot-20261012，以实际临时classpath文件删除/修改、同运行快照及新启动快照正控制、生产摄入和持久SQL取证。专项2/2首绿（首次夹具漏用户名2E单列），默认fresh全量进行中，正式104/101/24、72本地保持；不由containsReloadHook常量或新profile自证96双跑，不冒称共享栈/UI验收。

1012 A3映射首段已收口：**MAP-1012-01已修复并验证**，缺type token拒收归UNMAPPED而非NAME_MISMATCH，事实零行/台账/API/counter+1一致；唯一规范名fallback、别名冲突/显式ID/单位/instrument治理不变。默认fresh最新target20261012-061113全量 **1154/1154、204 XML、0F0E0skip、10:36、exit0**，607源码输入树守恒。真实HTTP九方法9/9（XML17.252s），25份逐请求SQL投影、九原件/精选SHA与full摘要见 [jiuwen-mapping-20261012](../../../tests/observability/jiuwen-mapping-20261012.md)。首轮真实误分类与两个夹具错误、后续覆盖补正均保留。

本批只签TC-MAPE-02/03/04/06/07、TC-MAPV-05/06、TC-KEY-08八原案，正式 **104 PASS/101 NOT_RUN/24 BLOCKED**（OJ30/49/15不变，T074/52/9），125未签=72本地+13依赖+22Studio生产后续+18外门，229不增。KEY08按真实span/log未知属性丢弃与UNCLASSIFIED_KEY计2核签，未知metric只是附加防护；TTFT四原名各混合大小写且规范TTFT原名独立HTTP，六组旧分支独立对历史6d5116a父提交，不借新profile算期望。

下方96/109/24、80本地、“修后/full/八案待”均历史阶段。未启停共享栈/接触恢复库/修改SDK，运行中旧制品不会自动获得本修复；原生业务/UI、Redis/Collector、96项真正旧新双跑、runtime profile文件快照、性能及最终独立整包审核仍待，不能由后端合同绿代签。下一按mapping-http-1012/local92-1012继续其余原案，不重做Task1–5。

1012 A3 指标映射补验收进行中（mapping-http-1012）：**MAP-1012-01** 已在真实 HTTP/SQL 复现。`gen_ai.client.token.usage` 缺 `gen_ai.token.type` 无 profile 身份，catalog 虽认识规范名但不能唯一解析 RUN-011/012；现行拒收被默认归为 NAME_MISMATCH，应按原 TC-MAPE-04 归为 UNMAPPED，并进入同一管理台账与治理 counter。最小修复限定 catalog 报“身份缺失或歧义”的拒收分类；规范名且身份唯一的目录 fallback 仍入库，显式错误 ID/规范名/单位/类型/别名冲突保持原拒收合同。不是为 token 猜 input/output，也不改 profile 或目录。首轮八例3F中两处为测试夹具把业务code0与HTTP200混淆，单列保留；修正测试后独立复现、修后fresh全量与逐案核签均待，正式96/109/24不预改。

测试补正：四种TTFT原名各带混合大小写、六组来源各单独发HTTP核固定ID/规范名/单位，token两方向及缺type须同时核SQL与台账/API；provider同值只保provider一值，冲突零事实且可见拒收；health/query两版本及无显式ID规则的唯一规范名真实回读。96项真正旧新双跑、runtime文件修改、profile移除、Redis/原页面/共享部署仍单独验收，不由本包替代。

1012 本地92包A1末次收口：GOV-1012-01已按真实HTTP9例4F修正中文紧邻密钥的Java边界；新增3边界防护，定向12/12后默认fresh `target-20261012-050659` 全量1145/1145、203 XML、0F0E0skip、7:37、exit0。仅OJ-SEC-05与TC-SEC-01/02/03/04/05/07、CODE07、ADM04、SYS10、SKEW07/08完整12原案新签，正式96 PASS/109 NOT_RUN/24 BLOCKED（OJ30/49/15，T066/60/9）。133未签=80本地+13依赖+22Studio生产后续+18外门；不增229号，不批签其余切片。证据/原失败及明确余案见 [治理报告](../../../tests/observability/jiuwen-governance-20261012.md)。下方同日84/121/24及修后待为阶段历史。

本包未启停/部署共享栈或重写历史内容，运行中制品不自动获得新修复；Redis recent-list替身不签OJ-LOG-04，Collector RE2/用户稳定哈希与events健康绑定/原生五页/冷性能/最终整包独立审核仍各有独立门。新三源SHA、9份精选摘要/完整tmp原件及全量XML摘要分列，避免复制含认证properties的XML。

1012 本地92包 A1 施工：以 [local92-1012](../../../plans/jiuwen-resume-20261004/local92-1012.md) 为执行件，原94/135编号和判据不变。新 `GovernanceHttpAcceptanceTest` 真实HTTP/独立H2/登录查询首轮9例4F，发现中文紧邻密钥时Java词边界漏掩码，Span普通属性、独立正文列及日志均受影响。**GOV-1012-01**：`IngestMaskingPolicy.SECRET` 改用显式ASCII标识符左边界，密钥体仍限原ASCII字符集；中文/标点紧邻必须掩码，普通标识符内部 `ask-...` 不截取误掩，大小写/连字符及重复幂等须回归。不将Java lookaround复制进RE2 Collector，不升级组件。新增边界反例、真实HTTP原样尾段/普通订单/时间戳/日志SQL及查询共同核验；原4F保留，修后默认fresh与逐案核签待，正式84/121/24不预改。

问题跟踪：A1只替换Redis recent-list依赖，因此OJ-LOG-04仍需实际Redis证据，不能用本包SQL/API代签；TC-SEC-09用户稳定哈希/下钻与TC-SEC-10运行期events掩码健康绑定另核，现有health文字提示不等于实际健康门。本包不清共享库、不签原生UI/客户Collector/最终独立审核。

1012 N.29 L4有限包收口：sql-request-reuse-1012及jiuwen-sql-request-reuse-20261012为准。同query同物理metric/授权IN范围/时间窗一次SQL，按系统拆回原状态合并；tags/bounds/buckets仅请求内惰性解析，不跨请求缓存。有效RED SQL3→1/JSON141→86、未知ID零SQL顺序另RED后修；默认fresh1131/201 XML、前端105文件898/build exit0。两次保库默认fresh，新制品Swarm兼容15/第二6、Java8+1+1通过，两个回归防护Minor已补并限定源码复核。QLT-011 RAW/canonical去重/累计基线/reset/混代/DELTA/RAG/STALE不变。正式84/121/24不变，不增229号或批签。

本包性能现行：首16791/22624/28736ms与部署checkpoint重叠，完整保留；第二冷端不并发摘要/编译/验收，9247/12523/15869ms、hot73/44、重建6287，8系统/96项/SQL缓存关/scan0→1。对旧16.038s七Tab改善不足，性能仍OPEN、不签物理冷盘/生产P95。当前manual103121 READY7/7、JVM33752加载target023125，五类SHA同首次新部署；历史604/1405摘要不变，48均contract、非contract0。原76账号仅四角色登录/更新时间变化，其余字段保；副本比对不打开正式备份。下方同日“Minor待/full或部署未验/16.038最新”保前包历史，最终冻结整包审核/生产容量/正式余案仍待。

1012 N.29/N.30.4本包收口：以jiuwen-identity-native-20261012及正式账本为准。默认fresh后端1123/1123，前端最新898/898与build exit0；manual070632保库READY7/7，原Swarm/角色/页面/完整5m指标/SQL/六页撤权末次15/15；Java正常8/8、持久终态ACK丢失崩溃前后各1/1；最新身份双入口/三信号与同一保留Trace3/3。仅新增OJ-IDENT-03/04，正式84 PASS/121 NOT_RUN/24 BLOCKED（OJ29/50/15、T055/71/9），145未签=92本地+13依赖+22Studio生产后续+18外门。下方82/123/24与尚未重部署/原生待签是阶段历史。

本轮新缺陷闭环：列表/详情共用有效耗时，原517ms及父边保留但CLOCK_SKEW不可升级为E2E；WaterfallView无可信尺度时不造数字轴/比例条/相对线，合法0不造1ms。真实组件RED3F、原保留Trace页面RED1F后161定向、898全量及同页3/3通过。R13观察器仅排除精确/traces/health纯可达性探针，其余业务撤权门不变，实际6/6。身份runner九环境变量成功/异常恢复真实2/2，最新独立pwsh原生3/3。限定独立复核原ENV项已闭，列表多策略配对与正值几何两个Minor回归增强待；不代全项目冻结审核。

保库现行：两次正式冷备SHA验证；末次历史604会话/1405轮次摘要守恒，48隔离均预期contract负例、非contract隔离0。新JVM/空浏览器/SQL缓存关/8授权系统/96目录首HTTP8228ms、DOM12495ms、七Tab16038ms，功能测量成功不等于性能达标，继续请求内授权批读/一次解码优化及生产包分轨。未签121及24门、最终独立整包审核仍待，不升级SDK/清库/资金交易。

1012 N.29展示补正施工：原保留取消Trace列表/详情/API/UI一致性及身份两案部署3/3、原Java8+崩溃前后1+1已通过。截图另抓瀑布axis把geometry fallback1画成0–1ms；依trace-unavailable-axis-1012先RED，缺可信有效E2E时不渲染数字轴/比例条/相对首响线，保结构/选择及原值Inspector，合法0不变1ms。正常正值瀑布不变，不改后端/原始span/父边/检测器。R13撤权首5/1为/traces/health纯可达性探针误分类，仅精确排除此路径；其余业务读取/403/404/清旧/显式重选门不变，需六页重跑。新冷端8228/12495/16038ms更慢、仍OPEN；正式82/123/24未预签，完整修后及整包审核待。

1011身份规范化包末次接续：N.30.4及jiuwen-identity-normalization-20261011为当前施工入口，定向39/39后默认fresh target-20261011-153648无排除full **1120/1120、200 XML、0F0E0skip、8:09、exit0**；原独立3Important/2Minor经真实RED及源码复核处理。OJ03/04原缺实现已补，原生兼容/完整核对未做仍NOT_RUN，正式82/123/24及229分母不变。18精选治理SQL/响应SHA守恒，不含原始危险输入/认证属性。未操作共享栈/历史库或升级SDK，不签整包独立准出。

1011治理counter末次现行：N.30.3/jiuwen-identity-counter-20261011及正式账本为准。注册缺失真实2F→定向10/10→默认fresh后端全量1091/1091、199 XML、0F0E0skip、exit0；受保护管理HTTP COUNT 0→0→1→1。仅TC-SYS-06完整新签，正式**82 PASS/123 NOT_RUN/24 BLOCKED**（OJ27/52/15、T055/71/9），147未签，123=94本地+13依赖+16后续。下方81为修前，旧缺证据82暂签仍作废，不混同这次实补后新签。IDENT03/04、原生应用整案、冷性能和最终独立审核继续开放；未启停/部署共享栈或改恢复历史库。

1011身份真实入口末次：以N.30及jiuwen-identity-ingest-20261011报告为准。默认fresh target-20261011-121205完整后端真实HTTP/H2 8/8、0F/0E/0skip、exit0，涉及10个原案；末次自审撤回SYS06仅台账代counter的暂签，实际新增9案，正式 **81 PASS/124 NOT_RUN/24 BLOCKED**（OJ27/52/15、T054/72/9）；124=95本地+13依赖/延期+16后续，24不变。此前82/123/24暂签及下方72/133/24均历史。新测试只替身Redis recent-list，不代原应用UI/Collector/生产外门或全量回归。IDENT03/04及SYS06 counter三项缺代码，N.30明确整改，不从BOM/canonical单键/台账测试签收。

1011 U1/U2/L1末次：报告jiuwen-upstream-l1-20261011及账本现行 **72 PASS/133 NOT_RUN/24 BLOCKED**（OJ26/53/15、T046/80/9）；只有QRY06经新默认target-20261011-084456真实HTTP3/3后新增。七仓fetch守恒、minimal隔离2/2、父子Demo修正3/3、工具19/19/四账本check；不升级SDK或启停/清共享库。未签矩阵中133=104本地+13依赖/延期+16Studio生产后续，24外门不变。原下方71/134/24属签前。原生五页整案/冷性能与最终独立审核仍待；Demo SDK code-context缺口只登记，临时IR兼容不签通用SDK修复。

1011 U1/U2/L1施工补充（不升级执行SDK/不改229分母）：七仓fetch只更新远端refs，当前checkout与dirty守恒，版本采用建议见jiuwen-upstream-demo-review-20261011。验收qualified扫描器只认表格首列定义，正文引用不得抢source_line/priority；逐案工具保完整条件并列执行入口/证据缺口/阶段，不判分。按既有R-41/I-14补正TC-QRY-06：登录有数据账号显式未知systemKey须真实403+原因且不回退全集，详情仍同形404。TC-SYS-11“全历史mbank”只适用于来源已证的原单系统迁移副本，当前混合恢复库必须保明确身份、无可靠归属则隔离/阻断，不按日期猜。同步00、T0方案/用例；订正不产生PASS。执行计划见upstream-demo-acceptance-1011。

1011 N.29下一包限定收口（覆盖以下本日中间状态）：默认fresh backend1079/1079、197 XML、0F/0E/0skip，frontend104文件892/892与build41.47s、Java当前原仓本地Demo5/5、完整T0末次11/11均exit0。仅TC-STO-03/04/06、TC-SKEW-04新增正式PASS，OJ26/53/15、T045/81/9，总71 PASS/134 NOT_RUN/24 BLOCKED（229不变）。详细证据与余案见jiuwen-nextpack-clock-storage-performance-20261011及同名evidence；不签全部Task/生产门或最终独立整包审核。

耗时增强现行：可信显式无父根或逐条完整业务窗包络才产生测量；全偏移详情两耗时null/UNAVAILABLE/CLOCK_SKEW，实际页头/瀑布不可用、原span -1000ms/父边/起止保留。合法零不改、技术子/孤儿不补缺根，节点DTO缺数兼容0另列后续。SKEW-04实际授权native范围SQL/API/卡片角标26一致，注入前后25→26，不把未测值假装0。

窗口增强现行：请求内有序索引读取预算2602436→5397，全部数值/来源基线/reset/混代/目录/授权/STALE合同保持；新JVM空浏览器SQL/96项冷端6659/10910/14728ms，相同8授权系统，首scan0→1，不用更快HTTP宣称七Tab已改善，性能OPEN。优化后17份线程样本仍见去重排序/JSON解码/实体加载/H2，后续请求内授权批读/一次解码与前端生产包拆测按nextpack计划，必须反例/默认full/无暂停冷端，不降低覆盖或身份隔离。

存储增强现行：独立真实HTTP/JPA/H2两档/双入口999正常+1失败及重放、完整错误/合法正文相等已签STO-03/04/06；false500不承诺999回滚，true200 parsed999/failed1/partialtrue，正常重放不重复。共享历史库未注故障，Collector整案STO-05仍待。首次指标8通过/1失败由用户确认主机暂停，补同窗831源点/63匹配/0失败加SQL/撤权9通过不代连续采集；T0首10/1的30305ms失败亦保留。只读单JVM/JDBC观察器4/4后全T0复测11/11，ADM-02查询完成17409ms，首发30秒门/生产PT30S不改，first_seen不倒签提交。本节旧包络0、STO-06仍仅切片及67/138/24均标为补测前历史。

1011 N.29窄复核补充：可信根必须显式无父（含全零父），不以技术孤儿作为ROOT_DURATION；业务包络每条候选必须双端存在、时间正序且无偏移。零/缺数/负数不得借技术子包络升级为根测量；旧超上限校正仍保留。五条反例先RED，修后默认全量/实际页面待；首full1072条1异步预热超时、前端892通过，不提前签全绿，详nextpack计划问题记录。

1011下一包（N.29施工补充，未签收）：依[nextpack计划](../../../plans/jiuwen-resume-20261004/nextpack-clock-storage-performance-1011.md)开发可空 E2E 总耗时及 SQL 请求内窗口索引，并补隔离存储失败矩阵。详情两别名在不可测量时 null，durationStatus=UNAVAILABLE，durationReason=CLOCK_SKEW 或 WAITING_SOURCE；合法零可用，几何零不等于测量零。SQL 保留全部窗口/来源基线/reset/混代/目录/授权/STALE规则，仅二分定位请求内有序样本，不新增跨请求缓存。原负样本不改，shared库不注故障，旧14.673s冷端与67/138/24保留，未跑不提前改签。

1011末次收口（N.29现行，以下同日阶段状态保历史）：默认backend1064/194 XML全量及新制品部署通过；manual084122含冷端的原Swarm/角色/页面/计时/完整指标/SQL/撤权17检查，native完整窗口1020源点/74匹配/0失败。Java run085340正常8/8、已持久化终态ACK丢失强终止前后各1/1；只签该恢复边界。图保库新进程无重发回读补节点/证据边断言最终1/1；五页面/七Tab及真实STALE末次2/2，负耗时SQL/API/UI整链原值一致。公共normalizeSpanNode提前钳零真实RED后修，最终前端104文件890/890、build35.30s、隔离Python160 PASS/36 SKIP（XML196）均exit0。正式仅六条STO-01/02/07、SKEW-02/03/05完整取证改签，OJ26/53/15、T041/85/9，总67 PASS/138 NOT_RUN/24 BLOCKED；STO-06合法/非法入口同合同仅切片，999/1降级未签。精选另存reviewed，报告jiuwen-native-cold-stale-20261011及T0专项为准。冷端最新7967/10200/14673ms保留，不外推P95/SLO；独立四Important真实RED/默认full/新部署闭环，但原独立快照不倒签为零问题，138案、生产数据库/24外门仍待。

展示合同落实：当前system/run绑定（显式run优先于内联spanRef）后，OBSERVED无调用span的节点显示“已观测执行”，不造时长、成功或可点击元数据；缺证据仍未知，只有绑定且明确完整清单才能判未执行。定义边必须当前运行OBSERVED且有非空evidenceIds才点亮，两端状态不推边，collected仍只原始父关系。API归一层保有限原duration，TVD rawDurationMs负责原值/墙钟/hover/事件终点，d仅用于非负几何；负值无法派生时间分解时明示不可用。原查询中后端与历史时间戳均未为页面修复而改写。

本批遗留细化：全偏移夹具的Trace头部E2E包络仍按服务端聚合口径为0，本批仅签原span/起止/偏移标记，不把包络0当原始样本；该包络的缺数/不可用语义列后续SKEW派生验收，与样本剔除/指标角标/混合批一起补测。STO-03/04/06失败降级须独立配置/故障域，不在共享历史库切开关或制造历史行故障；详细逐案剩余清单见总报告reviewed/acceptance-remaining.json，现行数量67/138/24。

1011新制品接续（N.29）：四项修复默认全新目录backend1064/1064、194 XML、0F/0E/0skip、exit0；真实HTTP同hash六并发/异内容revision/运行重放和并发增量/409回滚及超长定义页面1/1通过，测试把NodeState.state误写status的失败保留。保共享库重启manual084122后，先冷端1/1：首次overview响应头7967ms、首屏10200ms、七Tab14673ms；SQL/96项/同snapshot/scan0→1，热61/87ms、重建4988ms。不能用上一轮更快样本覆盖本轮，也不签生产SLO。原生5/5、页面1/1、计时1/1、完整指标1/1和SQL2/2已通过，六页撤权/图重启/Java整链及T0接续中。正式仍61/144/24，不从子检查推整案。容量与时钟补测方法见T0专项报告；TVD负duration数值疑似clamp为0待真实反例，不在活动矩阵中修改生产前端。

1011 独立审核施工补充（N.29续）：四个Important按independent-findings-remediation-1011处理。Session不同序号并发必须在任何事实/投影读取前取得数据库锁，使用固定槽、READ_COMMITTED，事实与投影同事务提交；新会话也受保护。Graph发布/运行按78追加施工；超长定义必须系统/图/hash严格回读。维护重建与摄入互斥；不以JVM锁或mock证明生产并发。真实H2反例、默认full及新部署未闭前不签整包通过。61/144/24保持，不重编号。

| 项 | 值 |
|---|---|
| 版本 | v1.33（2026-10-13：H3解释/事实引用实装与验收、MAPE明确收口、basename限定审核整改；保既有结论，不增正式ID） |
| 历史版本说明 | v1.17（2026-09-30 三批：**§D4.1 轨 A 读法更正**（工作流不写 `trace_detail`，改读 `workflow_execution` 与 `workflow_execution_details`；`mode` 恒 0 ⇒ I-7 闸门对轨 A 全量拒收；会话键结构性缺失按 `WAITING_SOURCE`）与 **§D4.2 Studio 后端环境合同**（`SP-A` 前置键、`uv` 无锁文件、`INDEX_MANAGER_TYPE` 默认 `milvus` 陷阱、sqlite 无 `trace_summary` 迁移、登录限流 10 次/60s/IP），权威见 `00` R-42；本机 `preflight` 实测判 `BLOCKED`。v1.16 = §F4 与 §N.2.2/N.2.4/N.2.5 按 `00` R-41 **二分口径**订正空 `systemKey` 语义，并更正对 `55` 的章节指针（实为 §6/§8，非 §5.3）。v1.15 = 新增 §N B1 施工级详设、§L 完成口径基数订正 92→94、OJD-51） |
| 修订范围 | §N.5–N.10与§N.15：迁移、回滚、完整查询链、L-1/3/6e与进度；L-8～10落实到文件、接口、状态流、施工任务与验收断言；§N.15记录Studio Track A实测和未闭合门，不代表整案验收通过 |
| 日期 | 2026-10-13 |
| 方案修订时状态 | B1部分完成，P1安全/身份/迁移返工及共享UI待实施；完整94/135/SP8未签收。旧“本批仅文档”属历史执行状态 |
| 当前执行状态 | 1012 L4头部及jiuwen-sql-request-reuse-20261012：默认fresh后端1131/201 XML、前端898/build；两次保库新制品、Swarm15/第二6、Java8+1+1 exit0，两个Minor防护已闭。身份与同一保留Trace3/3属于前包已签，正式OJ94 PASS29/NOT_RUN50/BLOCKED15、T0135 PASS55/NOT_RUN71/BLOCKED9，总84/121/24不变。本包首七Tab28.736s及无并行复测15.869s均保，性能仍OPEN；剩余逐案/生产容量/最终独立整包审核未闭。此前数字及“Minor未补/原生未跑”保历史，不代当前状态 |
| 历史状态快照 | **已获施工授权；Python Trace/Replay、Java develop Workflow Trace list/detail、Java Runtime `.16` 真实服务请求→Trace + SQLite outbox SessionEvent→Replay API/UI 均有本地证据；Runtime `.1.3` / Core `.16` 请求 HTTP 200，同 session Trace/Replay 各 1 条，Trace 4 spans、树/瀑布可见，outbox SENT。agent-solution AgentCore 扩展全量 367 tests（0 failure/error、5 skipped）与 package 通过；本地 backend 无排除全量 652/652、Vitest 672/672；单位换算/指标对账回归 31/31、时钟/拒收回归 16/16，前端 skew 定向 17/17。Handler 装饰只匹配精确默认类并保持同一 Agent，自定义子类不包裹。Runtime Run View 仍无 graph definition、WAITING_SOURCE 展示修复待确认；producer 尚未登记、user/system/intent 归属 unknown；Agent turn 不等于业务 receipt。日志筛选 H2 3/3 + 合成 `/logs` API/UI E2E 1/1；system-scope ACL、Finance Rail-SSE、Studio 生产 DB/query 接线及完整 94/T0 逐案验收仍未完成** |
| 上位设计 | `71-openJiuwen七仓AI业务可观测整合-总体设计-0927.md` |
| 共享契约 | `55`/`56`；本文不复制 T0 DDL/profile schema |
| 测试 | `openJiuwen七仓AI业务可观测整合-测试方案/测试用例-0927.md` |

> **当前状态覆盖上表历史快照**：B1 已完成复合身份主体投影、日志/Trace/Session 主查询的部分 scope 接线、HTTP 404、scope 管理、迁移探针及 receipt 字段守卫。2026-10-03 质量复核重跑后端无排除全量 **764 tests / 0 failure / 0 error / 0 skipped，149 suites**，前端 AuthShell/permissionModel **29/29（2 files）**；这些不是完整 OJ/T0 或原生 Jiuwen 前端验收。仍有启动播种扩授、辅助查询与洞察泄漏、Bridge 裸键写入、旧库迁移及合法撞号重启等 P1，见 §N.6；**G-QUERY/G-T0/B1 不签收**。正式基数 OJ **94**、T0 **135**、Studio 探针 **8** 独立；本次仅更新文档，未开展新一轮业务 HTTP/浏览器测试。

---

## A. 模块边界与依赖方向

```text
adapters/openjiuwen-*  ──> canonical contracts ──> existing ingest ports
       │                         │                         │
       ├─ Python extension       ├─ identity              ├─ OTLP parser
       ├─ Java bridge            ├─ semantic kind         ├─ SessionEvent ingest
       ├─ lifecycle source       ├─ reliable fact         ├─ topology store
       ├─ terminal outcome       ├─ external sink config  ├─ external exporters
       └─ Studio reader (P2)     └─ disposition           └─ existing query ports
```

依赖纪律：

1. adapter 可以依赖 canonical contract，canonical contract 不依赖具体 OpenJiuwen 包。
2. 前端不识别 `producer_flavor` 决定布局；后端返回归一模型与 capability status。
3. adapter 不直接写页面专用表；经现有 ingest/query port 落库。
4. `55/56` 的系统、profile、拒收、PII、容量、时钟合同为共享底座。

建议新增目录（施工期再创建）：

```text
adapters/
  observability-spi/             # 框架/业务无关合同
  openjiuwen-python/
  openjiuwen-java/
  lifecycle-source-openjiuwen/   # Rail 等 source adapter
  terminal-outcome-sse/          # SSE 等 outcome adapter
  outcome-profiles/              # finance/icbc 等领域判定；不反向依赖公共 SPI
observability/backend/.../openjiuwen/
  OpenJiuwenEnvelopeNormalizer
  OpenJiuwenSessionAliasResolver
  OpenJiuwenMetricDispositionRegistry
  LowCodeTraceIngestService        # Phase 2
```

---

## B. Compatibility BOM 与启动校验

### B1. BOM 模型

```yaml
compatibility:
  producer_flavor: oj-python-highcode
  service_language: python
  source_repo: jiuwenswarm
  source_ref: dev-stable
  source_commit: <full-sha>
  source_version: 0.2.x
  fetch_depth: 1
  source_schema_version: telemetry-v1
  mapping_profile: openjiuwen-python-v1
  required_capabilities: [traces, metrics, logs, reliable_session]
```

启动硬校验：

- `producer_flavor`、语言、schema version、profile 组合必须在 allowlist；
- profile 引用目录 ID 全部存在且状态允许摄入；
- 62 个 `openjiuwen.*` 键全部归档；6 个工具内容同义键整组覆盖；
- 21 个源 metric 全部在 disposition manifest 中且无重复 owner；
- 不支持的版本拒绝启动或进入 `QUARANTINED`，不得默用最近 profile。

**★1003 BOM 工具与判版补正（`00` R-52，OJD-54）**：

- 生成器 `scripts/observability/openjiuwen_compatibility_bom.py` 现只读 `rev-parse HEAD`、从不查远端 ⇒ 三个 Python 仓远端已漂到 09-30，它仍报旧 tip 且状态 `RECORDED`（结构性看不见漂移）。修复 = 每次运行补 `git ls-remote` 远端 tip 比对并输出 `DRIFTED` 标记；属我方工具、不动生产代码，随 B1 后续包实施。另须修正其把 `agent-core-java@dev-jiuwen` 报成 `0.1.17` 与交付基线 `.16/930` 的披露不一致。
- **SDK 判版双处规则**：`openjiuwen-agent-core@dev-stable` 存在双版本真相（`pyproject.toml` = 0.1.16，远端 tag = v0.1.19；浅克隆本地 tag 只见 v0.1.9）⇒ 四元组 `version` 字段必须同时记录两处并标注来源。
- **Java 升级硬约束**：`agent-runtime-java@2e8be0d5` pom 的 `0.1.16` 出现在 properties 与 dependencyManagement **字面量两处**，`-Dagent-core.version` 覆盖无效；升 `.17` 必须改 pom 两处并重跑双线对照（仍按 OJ-DD-14 另批）。
- 基线四元组刷新值见 `00` R-52④（core-java develop=`7d06e39a`、runtime-java develop=`c42eea2b`、core-python dev-stable=`8089b291d`、runtime=`bcc6b66`、swarm=`78e161752e`、solution main=`12735f553`/common=`68fcb1c31`、studio develop=`ba3826e` 零漂移）。

### B2. Profile 选择

| flavor | 选择条件 | profile |
|---|---|---|
| `oj-python-highcode` | Python + agent-core/jiuwenswarm schema | `openjiuwen-python-v1` |
| `oj-java-develop` | Java + tracerotel schema | `openjiuwen-java-v1` |
| `oj-java-finance` | finance lifecycle source + icbc terminal outcome envelope | `openjiuwen-finance-v1`；仅 source/outcome Profile，公共 SPI 不含应用类型 |
| `oj-studio-db` | Studio table schema fingerprint | `openjiuwen-studio-v1` |

现有 `openjiuwen-v1.yaml` 在迁移期可作为 Python alias，但最终须显式 flavor 化；禁止一个 profile 同时解析 Python repr 与 Java JSON 而不声明 value format。

---

## C. Canonical contracts

### C1. Envelope

```text
CanonicalObservationEnvelope
  systemKey, producer, producerFlavor, serviceLanguage
  sourceRepo, sourceSchema, sourceSchemaVersion
  traceId?, spanId?, parentSpanId?
  sessionId?, turnId?, graphRunId?
  observedAt, sourceEventAt?
  mappingProfile, samplingState, maskingPolicyVersion
  payloadType, payloadRef
```

不要求所有入口物理保存完整 envelope，但必须能从持久化字段或 provenance 重建上述关键维度。

### C2. 会话别名解析

优先级是“已注册 schema 的确定规则”，不是通用猜测：

| flavor | 接受的原始键 | canonical |
|---|---|---|
| Python | `openjiuwen.session.id`、已登记的 session attribute | `session_id` |
| Java develop | `session.id`（平台查询键；Java adapter 同时保留 `openjiuwen.session_id` 供旧消费者兼容） | `session_id` |
| Java HTTP 边界 | `conversation_id` | `session_id`，保留 `source_key=conversation_id` |
| Studio (`studio-trace-v1`) | `trace_summary.inputs` JSON 对象内文本字段 `conversation_id` | `session_id`，保留 `source_key=conversation_id`；缺失/非文本则不关联 |

冲突规则：同一 envelope 同时出现两个非空且值不同的会话键，进入拒收台账 `CONFLICTING_SESSION_ALIAS`，不得任选一个。

全局身份：`SessionIdentity(system_key, producer, session_id)`。`SessionMaterializer`、repository 查询和前端 deep link 均以此为边界；对旧 URL 只在唯一命中时兼容。

### C3. ReliableFact

```text
ReliableFact
  event_id              # 全局幂等
  fact_type              # SESSION/TURN/BUSINESS/AUDIT/EVALUATION/TRAJECTORY/CONTEXT
  system_key, producer, producer_flavor
  session_id?, turn_id?, trace_id?, graph_run_id?
  sequence?, epoch?
  occurred_at, recorded_at
  schema_version
  payload                # 入库前已掩码/加密，受类型 schema 校验
```

trajectory/context 事实必须保留 `event_id/sequence/epoch/recorded_at` 与 compaction 因果引用；乱序可重排展示，但原时间与顺序字段不改写。

1012 高码收口补充（不新增 OJ ID）：可靠事实事件类型增加 `CONTEXT_COMMITTED`、`CONTEXT_COMPACTED`、`TRAJECTORY_RECORDED`。投影只增加 `context_version`、`caused_by_event_id`、`epoch`。回放按事实顺序展示 commit、compaction 与下一轮引用，不把这些字段写入指标 label。`openjiuwen.trajectory.payload` 继续按既有丢弃键处理。遥测缺省关闭时，预检原因是 `OTEL_ENABLED` 未打开，不得写成平台无数据。

JDBC ReliableFactPublisher 在调用时先用稳定幂等键持久化已治理 payload，再尝试投递；可重试失败留在 outbox，应用可选启用有界定时恢复。恢复调度仅在宿主显式注册真实 publisher/transport 时创建，按 batch-size 扫描 due 或过期 lease，关闭开关可停用；不在平台内置空 transport，也不把定时扫描等同于具体业务 producer 已接线。

### C4. Lifecycle 与 Terminal Outcome 合同

```text
LifecycleEvent
  event_id, operation_id, attempt_id
  event_type            # RUN/MODEL/TOOL/AGENT_HANDOFF/RETRY
  phase                 # STARTED/COMPLETED/FAILED/RECOVERED/EXHAUSTED
  trace_id?, span_id?, session_id?, turn_id?
  occurred_at, source_schema_version
  attributes            # 已按白名单与掩码策略治理

TerminalOutcome
  event_id, operation_id, attempt_id
  state                 # ACCEPTED/SUCCEEDED/FAILED/CANCELLED/TIMEOUT/UNKNOWN_TERMINAL
  terminal_source       # SSE/WEBSOCKET/MQ/RECEIPT/POLLING
  business_code?, error_class?, duration_ms?
  receipt_ref?, occurred_at, schema_version
```

接口职责：

- `LifecycleSourceAdapter`：把 Rail、callback、interceptor 等框架事件转为 `LifecycleEvent`，不得判断某个银行的最终业务成功。
- `TerminalOutcomeAdapter`：只解析传输载体并保留原始终态 provenance，不以 HTTP 200、流关闭或 UI 卡片状态推断成功。
- `OutcomeProfile`：按 `business_domain + source_schema_version` 把 terminal payload/receipt 解释为 canonical state；应用专用 DTO 只允许存在于此层。
- `ContextCarrierPort`：传播 `trace/session/turn/operation/attempt/event`；`ReliableFactPublisher` 负责幂等、对账和持久化。
- 公共 SPI 的编译依赖检查必须证明不存在 `finance`、`icbc_shanghai` 包；用第二组 callback+MQ/receipt fixture 验证无须修改公共合同。

---

## D. 四条 adapter 设计

### D1. OJ-PY

沿用 `51/52/59` 的免 fork 路线：

- `bank_obs` 扩展包由 `RailManager.import_extension` 装载；
- 官方 `TelemetryProviderExtension` 指向客户侧 Collector；
- `OTEL_ENABLED=true`、采样 1.0、三信号 endpoint 通过 G-OTEL-1；
- `OTEL_REDACT_PROMPTS/COMPLETIONS=false`，内容进入我方档④掩码；
- Session/业务终态进入 ReliableFact/SessionEvent，不从 trace 猜；
- trajectory/context 通过可靠事件 sink 输出，不塞入高基数 metric label。

**★1003 方案 A/B 二选一（`00` R-37，OJD-55；清单见 `71 §3.7`）**：一期默认仍走 **方案 A**（官方 provider → 客户 Collector `encoding: json` 出口 → 我方 `OtlpV1Receiver`，本节上文口径不变）；新增 **方案 B** = 上游 dev-stable 官方 OTLP/JSON 编码器 `openjiuwen/extensions/observability/otlp_codec.py`（`encode_span_to_otlp_json:53`、hex 改写 :18-40、`:83` 快照）直发我方 `/v1/traces`。方案 B 仅作**探针级选项**：编码器存在 ≠ 远程投递接线可用，端到端（认证、部分失败、重试、三信号一致性）未经证实前**不得切换默认**；启用须在 BOM 记录四元组与探针证据，测试侧子检查见测试用例 1003 附录（1003-PY-PLANB）。

### D2. OJ-JAVA

- `agent-core-java@develop` trace 经其 OTel 扩展输出；`agent-solution` 只负责装配。
- 装配时显式关闭源端不可逆 SHA-256/截断，PII 在我方统一策略处理；若客户要求源端脱敏，则 capability 声明 `content_replay=DEGRADED_SOURCE_REDACTION`。
- usage 多键双写先规范化再去重；去重键至少含 trace/span/metric semantic/period。
- Micrometer 运维指标进 `oj.runtime.*` 目录域，不与 AI token/agent 指标混算。
- Spring Boot 4/OTel BOM 与我方 Boot 3 后端解耦：只经 OTLP/HTTP 契约，不把对方依赖引入我方 backend pom。
- `OtelWorkflowHandler` 与 `OtelAgentHandler` 双写通用查询 alias `session.id`；保留 `openjiuwen.session_id` 作为兼容属性，但平台关联不得依赖该未进入 `openjiuwen-v1` governed inventory 的旧键。
- `agent-solution` 的 `OtelJiuwenCoreAgentHandler` 在 AgentCore `query` 与 `streamQuery` 终态处可选调用 `JavaSessionEventBridge`；`session_id` 来自请求的 `conversationId`，trace 只取当前有效 OTel `trace_id`。2026-10-08 起终态 `safe_projection` 写入掩码后的 `input_summary` 与 `output_summary`，单项最长 512；`aborted` 与 `cancelled` 不作为回复。此前“正文不从 request/response 复制”只描述当时没有这两项的事件，现已作废。配置 `openjiuwen.service.otel.session-events.enabled=true` 后，SQLite WAL outbox 先持久化 `TURN_COMPLETED/TURN_FAILED`、`duration_ms`、问答摘要、稳定 `event_id`、`turn_id` 与 per-session sequence，再由独立 delivery worker POST 到配置的 SessionEvent ingest endpoint；同一 event ID 跨重试不变，退避有上限，只有 ACCEPTED/DUPLICATE 且 ACK event ID 匹配才标记 SENT，永久 4xx 进入 DEAD。能力默认关闭，缺 endpoint/token 时 fail startup；遥测失败不得中断 Agent query/stream。演示主配置同时打开 `openjiuwen.service.otel.enabled`，把 span 发到本机 Collector。
- 该 producer 只表示 Agent turn 执行是否完成，不代表转账/交易成功；交易真值仍由业务侧 `TerminalOutcomeAdapter` 基于最终 receipt 给出。测试 producer 需登记到 `obs_system_producer` 才能获得 canonical system attribution；缺登记时平台必须保持 UNKNOWN，不得猜系统。
- ★2026-10-08 演示进程：`agent-service-demo` 依赖 `agent-service-adapters-agentcore-ext@0.1.2`。主配置额外导入 `application-observability.yml`，打开 `session-events.enabled`。演示 Bean 仍声明精确类 `JiuwenCoreAgentHandler`，由既有装饰器换成 `OtelJiuwenCoreAgentHandler`；测试 classpath 不导入该文件，开关保持关闭。演示 producer 为 `java-jiuwen-e2e`，系统键 `java-jiuwen`。口令只来自环境变量 `OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN`，缺省时启动失败，不写进仓库。

### D3. OJ-LIFE（公共能力；Python Rail + Java finance Rail 为首批 source）

- Python `agent-core@dev-stable` 的 `AgentRail` 11 个 async 钩子与 `harness/observability/rail.py` 是独立 LifecycleSource 候选；须验证安装扩展、上下文关联、异常/重试、关闭时无副作用。Rail 事件不能代替业务权威终态或交易 receipt，G-LIFE 同时保留 source 与 outcome 两门。

- `agent-core-java@finance` 不假设存在 tracerotel；其 `AgentRail` 仅实现 `LifecycleSourceAdapter`，把 10 个生命周期钩子转换为 canonical event/span/metric candidate。
- 北向 SSE 只实现 `TerminalOutcomeAdapter`；`success/error/execution_time` 与 receipt 由 `icbc_shanghai` Outcome Profile 解释后写 ReliableFact，并用 `event_id/operation_id/attempt_id/trace_id` 与 lifecycle 对账。
- 具体工具空壳不作为埋点 owner；公共 SPI 不引用 `finance` 或 `icbc_shanghai` DTO、Service、状态枚举和 endpoint 常量。
- `agent-runtime-java@icbc_shanghai` 的 headers/query/path/body 进入任何日志或属性前先治理；该要求属于通用 terminal adapter 安全合同，不是工行特例。
- 交易成功以最终业务 receipt/terminal result 为准；HTTP 200、SSE 关闭、表单提交或卡片出现均不是成功证据。
- 新增 WebSocket/MQ/轮询或其他框架 Rail 时，只增加 source/outcome adapter 与 Profile，不修改 `ReliableFact`、查询 API 或页面模型。

### D4. OJ-STUDIO（一期后端/API-only 轨 A 探针；Phase 2 生产接入）

**锁 1 已裁决为“丙”且按用户文字执行：仅启动原版 Studio 后端，不构建也不启动 Studio 前端，`vite dev` 同样不运行。锁 2 先走无 LLM key 的轨 A。**评估文档把“只起后端”和“用 `vite dev`”放在同一选项，后者实际会启动前端；现行口径以前者为准。轨 A 使用 `start→code/variable→condition→http→end` 的确定性工作流，只调用本地隔离的只读测试服务或无副作用 fixture，不发送真实交易。

一期探针按以下可复跑合同实施，成功与失败均留原始证据：

1. 在隔离 SQLite/Chroma 环境启动原版 Studio 后端，记录 commit、配置脱敏摘要、依赖安装/启动退出码、监听地址、进程资源；不执行任何前端构建/开发服务器命令。
2. 修正现有 JSON 草案：移除真实转账调用；如保留 `/api/bank/chat` 路径，必须有合法 `sessionId`、鉴权、SSE/响应解析且只发无副作用查询。优先指向本地确定性只读 fixture，校验正/负两条 condition 分支。
3. 通过正式认证流程取得测试身份，按 `POST /workflows/import` 的 multipart 文件与 `space_id` 合同导入；读取导入后的 workflow/version/节点 ID，重新核对 refs 与 edges。未经导入、校验和保存成功，不称“画布 Demo 可运行”。
4. 通过后端工作流执行 SSE API 发起两条确定性输入，记录 run/trace/session/branch 关联、完整或异常终态；断线/重试单独负测，不能以 HTTP 200 或 SSE 关闭代替业务成功。
5. 通过 evaluation API 建 task→run→result；核对 result 与执行记录及 `trace_summary/trace_detail` 的稳定关联。当前 routing validator 只验证 IF 节点存在，实走分支须从实际执行节点/边与 fixture 输出独立断言；若随机 trace ID 覆盖导致无法 join，记 FAIL/待整改。
6. 源库只读核查 `mode/status`、`business_id/business_version`、detail parent、正文截断标记与 PII；调试态 mode=0 不计生产指标。该探针不写我方生产平台、不签 OJ-STUDIO 六条或原生 Studio 前端 E2E。

一期若只证到后端 API/源表，应在报告中写 `BACKEND_PROBE_PASS`（仅探针状态），原生 Studio 画布点击、我方五页面及生产接入均仍为 `NOT_RUN/NOT_IMPLEMENTED`；以后宣称全量端到端完成，须另开真实前端门。

`LowCodeTraceIngestService`：

1. 按 `(source_instance, trace_summary.id)` 游标读取，保留高水位与失败重试；
2. 读取 summary 后批取 detail，原子投影一个 trace；缺 detail 时进入 quarantine，不提交游标；
3. `mode==1` 才进入生产指标；0/2 的被挡数量可见；workflow 发布路径在当前 Studio 源码未见明确 `mode=1` 写入，不能用 Agent 的正例替代 workflow 生产验收；若确认缺失，优先在上游 Studio 执行语义处修正，reader 不推测/强改 mode；
4. `status=interrupted/start/running` 不进成功/失败分母与终态时长；
5. `input/output/attributes` 在转换器出口经过同一 `IngestMaskingPolicy`；
6. 微秒/毫秒按字段合同转换一次；负耗时按 I-8 记账不修数；
7. `component_type → semantic_span_kind`；source/loop 字段投影 `graph_topology`；
8. schema fingerprint 改变时停止本批读取并返回 `SOURCE_SCHEMA_DRIFT`；宿主调度/告警层必须将该状态升级为告警，禁止错位读取。
9. `JdbcStudioTraceSource` 是只读 source adapter：只查询配置 source instance 的两张表；schema fingerprint 覆盖数据库类型、表/列名/类型/长度，变化时 fail closed。该实现只在 H2 schema fixture 验证，未连接真实 Studio DB。
10. 会话只解析 `trace_summary.inputs.conversation_id`；上游无独立 `trace_summary.session_id` 列，不从 `trace_id`、`business_id` 或其他键猜测。（★0930 补：对**工作流轨 A** 这是结构性缺失而非偶发缺失，见下面 D4.1 第四条）

#### D4.1 轨 A 读法更正（★2026-09-30 盘上实测，权威见 `00` R-42）

四元组 `agent-studio @ develop @ ba3826e @ 浅克隆(grafted)`，以下每条都用 `grep`/`sed` 在盘上复核：

- **两条写入路径不是同一张表**：工作流执行**不写 `trace_detail`** —— `core/executor/workflow/workflow_runner.py:335` 的 `save_trace_detail` 处于注释状态，`:367`/`:374`/`:380` 与 `component/component_runner.py:188`/`:194` 给 `handle_stream_error` 传**空列表**；`save_trace_details` 的真实调用方只有 Agent 链路（`agent/agent_trace_utils.py:157`/`:244`）。工作流 span 落 **`workflow_execution` 与 `workflow_execution_details`**（`models/workflow_execution.py:14` 与 `:123`），分流点在 `core/executor/util/utils.py:500-516`（`save_execution_traces` 按 `WorkflowId` 与 `AgentId` 二选一）。
- ⇒ 上面第 9 条与本节步骤 5 的读表清单**按轨拆开**：结构树、瀑布、动态路径图对**工作流轨**取 `workflow_execution_details` 的 `invoke_id`、`parent_invoke_id`、`child_invokes_id`、`component_id`、`component_name`、`component_type`、`inputs`、`outputs`、`error`、`start_time`、`end_time`；**只有 Agent 轨**才取 `trace_detail`。"拓扑不必等 `workflow.updated` 快照"的结论**不变**（工作流轨 `source_ids` 实测零命中，父子边由 `child_invokes_id` 给）。
- **时间基准不同轨**：`workflow_execution.duration` 是毫秒（`:42`）、明细的 `start_time`/`end_time` 是 `DateTime`；`trace_detail` 才是微秒时间戳 ⇒ 转换器按轨别各换算一次，不得共用一条换算分支（负耗时仍按 I-8 记账不修数）。
- **工作流轨的 `mode` 恒 0 ⇒ 生产口径不可得**：`models/workflow_execution.py:35-36` 列默认 0，`core/executor/workflow/` 内无一处给该列赋值（该目录 `grep mode` 的 25 处命中全属 `response_mode`、`model*` 标识符与 `__pycache__`），summary 搬运处 `trace_summary_repository.py:868` 写 `mode=wf_exec.mode or 0`；`mode=1` 只存在于 Agent 链路默认值（`agent_trace_utils.py:76`、`trace_summary_repository.py:607`）；评测 run 复用同一 `WorkflowRunner`（`evaluation/evaluation_harness.py:406-452`）⇒ 评测样本同为 `mode=0`。**故 I-7 的 `mode==1` 闸门对轨 A 等于全量拒收**：探针即使全绿也只证到"通道可得"，不得写"生产可度量"，更不得拿 Agent 正例代签工作流。
- **轨 A 会话回放按 `WAITING_SOURCE` 呈现属预期**：`trace_summary.inputs` 由 `wf_exec.inputs` 原样搬来（`:871`），而 `conversation_id` 只是 `routers/execution.py:86` 的兄弟字段、`workflow_execution` 模型内实测 `grep conversation_id` **0 命中** ⇒ 按 I-4 与 R-27 保持无会话关联，**不得改用 `trace_id` 或 `business_id` 凑**。
- **★1003 适用边界（`00` R-42 补注，OJD-53）**：本节全部判据仅适用 **0.1.x 低码线（develop@ba3826e）**。上游另有 `studio-2.0-1030@c78f5e7b`：全仓 `ls-tree` 零 `trace_summary` 文件、目录重构、原生 OTel（`tracer_otel.py`）⇒ 若上游主线切 2.0，本节整条读表口径**作废重写**；2.0 只立项跟踪（BOM 增记状态行 + 上游主线切换/发版即触发重估），不立项施工，一期探针仍钉 develop@ba3826e。

#### D4.2 Studio 后端环境合同（`SP-A` 前置，缺任一项即 `BLOCKED`）

> **v1.18 解除条件补正**：无上游锁文件不等于永久不可启动。后续在隔离工作副本生成依赖锁/完整解析清单，记录上游 commit、清单 hash、`uv sync` 命令/退出码；不擅改上游工作树。有效启动配置可由进程环境或受控配置文件提供，**不得仅因无 `.env` 判阻断**；检查器须核验有效值、DB 可写绝对路径、端口和启动健康。缺复现证据/有效配置仍 BLOCKED。sqlite 无迁移文件不等于 `create_all` 后缺物理表；SP-G 按轨 profile 核对实际 DB 表集合，必需表缺失仍阻断，不提前豁免。下方 0930 preflight 是当时证据，未在本轮重跑。

执行载体：`test/observability/studio_backend_probe.py`（子命令 `preflight`、`plan`、`snapshot`、`probe`）与 `test/observability/studio_backend_probe_contract_test.py`；当次产物只落 `tmp/test/studio-probe/`（gitignore）。

- Python `>=3.11.4`（`backend/pyproject.toml:9`）；包管理 `uv`（`[tool.uv]`）。**仓内既无 `uv.lock` 也无 `requirements.txt`** ⇒ 依赖不可复现，必须把 `uv sync` 退出码与解析到的版本记进证据，否则 `SP-A` 判 `BLOCKED`。
- **CWD 必须是 `backend/`**：`core/config.py:104-107` 的 `env_file="../.env"` 按 CWD 相对解析，仓库根 `.env` 另由 `openjiuwen_studio/main.py:17-18` 显式 load。须预建 `logs/` 与 `logs/run/`（`conf/config.yaml:9,31-43`）。
- 启动必需键：`DB_TYPE=sqlite` 加 `SQLITE_DB_PATH`、`OPS_SQLITE_DB`、`AGENT_SQLITE_DB` 三元组；**`INDEX_MANAGER_TYPE` 必须显式设 `chroma`** —— 代码默认是 `milvus`（`memory_engine_start.py:44`）而 `.env.example:149` 写 `chroma`，且 `MemoryEngineManager.init()`（`main.py:156`）**无 try/except** ⇒ 不设该键即去找 Milvus 并起不来。Redis、MinIO、OBS、ES、Kafka、`plugin_server`、`sandbox_server`、LLM key 均**非启动必需**（懒加载或默认关）。
- 端口只走 `BACKEND_PORT`（默认 8000）与 `HOST`；**`main()` 不解析 argv**，Dockerfile CMD 里的 `--port 8000` 实际被忽略 ⇒ 探针命令序列里不得出现 `--port`。
- 方言仅 mysql、sqlite、none（`core/database.py:21-36`、`ops/config.py:81`），**无 PostgreSQL**。首启靠 `create_all` 建表；官方首启只要求 `alembic -n alembic_sqlite_agent stamp head` 与 `alembic -n alembic_sqlite_ops stamp head`，**不要求 `upgrade`**。**sqlite迁移文件里没有trace_summary**，但create_all可建物理表，SP-G按实际轨别/方言profile核查。旧“sqlite缺该表是预期、不得判漂移”作废；必需物理表缺失仍阻断，不以迁移源码缺表豁免。
- 认证：`POST /api/v1/auth/login`（OAuth2 表单，字段 `username`，`password` 可空），legacy 路径**不校验密码且用户不存在即自动注册并建 space**（`routers/auth.py:34-71`）；`space_id` 由 `GET /api/v1/spaces/` 取；鉴权**没有配置开关可绕**（目标路由一律写死 `Depends(get_current_user)`）；**登录限流 10 次/60s/IP**（`security_manager.py:13-14,126-141`）⇒ 反复重跑撞墙时按 `BLOCKED` 记录并给退避条件，不得改判 `FAIL`。
- 目标端点前缀一律 `/api/v1`（健康检查例外 `GET /api/health`）：导入 `POST /workflows/import`（multipart `file`、`space_id`、`validate_strict` 默认 false，`routers/workflows.py:607-613`；**必须回读响应里的新 `workflow_id`，不得沿用导出件旧 ID**）、执行 `POST /execution/workflow`（SSE，`ExecuteParas` 的 `space_id`、`id`、`version`、`conversation_id`、`inputs`）、评测 `POST /evaluation/create` → `/evaluation/task/add` → `POST /evaluation/run/start`（立即返回 run_id、后台执行）→ `GET /evaluation/run/{run_id}` 与 `GET /evaluation/results/{run_id}`、只读核查 `POST /execution/get_trace_summary_list` 等 6 个端点（`routers/execution.py:403-530`）。
- 凭据红线：探针 token 只经环境变量注入（`--token-env OBS_PROBE_TOKEN`），stdout 与落盘证据一律 `[REDACTED]`；目标地址白名单仅 localhost 且只读；每次执行必须把基址、端口、方法写进证据（`SP-C` 判据"未记基址即 `NOT_RUN`"）。

> **★0930 本机 `preflight` 实测结论：`BLOCKED`，未起后端。** Python 3.12.0 满足、`uv` 在位、上游四元组核对通过（`ba3826e`、shallow 与 grafted 均 true）；**卡在三件事**：仓内无锁文件（命中 0）、`.env` 不存在（`.env.example` 实测 92 个键名）、`INDEX_MANAGER_TYPE` 解析到代码默认 `milvus`。⇒ `SP-A` 判 `BACKEND_PROBE_BLOCKED`、`SP-B`~`SP-H` 全部 `NOT_RUN`，与 `验收账本-sp.md` 现状一致；解除条件就是上面 D4.2 的这三条。本机 Python 版本**不是**障碍，先前"可能要装 Python"的担心可以划掉。
11. `StudioProjectionStore` 的 `projectAndAdvance`/`skipAndAdvance` 是原子持久化端口；现已有 `JdbcStudioProjectionStore` 将 canonical projection、quarantine/disposition 和 source cursor 原子持久化，并以 H2 重启/幂等/冲突合同测试验证。生产启用仍需真实 Studio DB 连接与 schema profile 审批、reader 调度/漂移告警、平台查询/页面接线；该实现不写回 Studio 源库。
12. 当前 `readSummariesAfter(id>cursor)` 与 `start/running` 即推进游标的组合可能漏掉同一 summary 原行更新到 `finish/error`；先在真实 Studio DB 量测时序，再实现持久 pending/复访、终态重投影与版本化 hash，覆盖晚到 detail、重启、重复、超时告警，禁止把“插入即终态”的 H2 fixture 当作充分证据。
13. 当前 reader 摘要只取 id/trace/space/mode/status/duration/inputs，未取 `business_id/business_version`；投影也没有读取画布 DSL。二期须建立 `(source_instance,space_id,business_id,business_version)` 对应的不可变图快照，并将实际执行节点/边与该版本关联；未执行的边保留静态候选状态，不从 span 时间顺序推断。长外部 ID 无损映射、服务端 system ACL 与五页面共享查询是同批准出条件。
14. 评测结果的 trace ID 与源 trace ID 必须经原生运行验证可稳定关联；当前 harness 存在随机 `trace_id` 覆盖收集 trace ID 的代码路径，pattern validator 的 IF 存在性断言不能证明走了哪条分支。

> **★ 2026-09-29 补记：三条 Studio 实测陷阱（都会让已写用例白跑，必须进用例判据）**

**陷阱 ①（`mode` 只有 agent 路径可产 1）** —— `backend/openjiuwen_studio/models/workflow_execution.py:35` 实测为 `mode: Mapped[int] = mapped_column(Integer, default=0, nullable=False, comment='the execution mode: 0. debug run 1. release run 2. node debug')`，且**全仓 `git grep "mode=1\|mode = 1" HEAD -- "*.py"` 零命中** ⇒ 执行器**没有任何一处给 workflow 写 `mode=1`**，`create_trace_summary_from_workflow_execution` 直接抄 `wf_exec.mode or 0`。
⇒ 现行代码表明 workflow 当前很可能始终落 0，但“永远不会触发”超出静态取证。`TC-MODE` 用 Agent mode=1 仅验证过滤器正例；workflow 发布 mode=1 必须单独做真实原生运行测试，若仍为 0 则列上游缺陷，生产 workflow 指标保持 `NOT_IMPLEMENTED/WAITING_SOURCE`，不得借 Agent 样本签收。

**陷阱 ②（`trace_summary` 无 sqlite 迁移 ⇒ fingerprint 必须分方言）** —— 实测 `trace_summary` 仅在 `backend/upgrade/mysql/` 两份迁移中命中（`feat_v0_1_2_create_initial_database_schema`、`fix_extend_mysql_text_column_size_limit`），**sqlite 迁移零命中**；sqlite 环境靠 `main.py:114/151` 硬编码 `create_all` 建表。
⇒ **上第 8/9 条判据必须补**：`studio-trace-v1` 的 schema fingerprint **必须按数据库方言分基准**，否则 sqlite 环境会**误报 `SOURCE_SCHEMA_DRIFT`**；两方言的列类型也可能不同，fingerprint 需把方言作为 key 的一部分。

**陷阱 ③（执行是 SSE 且断开即 abort；单条 output 上限 10 MB 明文）** —— 实测 `backend/openjiuwen_studio/routers/execution.py:158 if await request.is_disconnected():`（客户端断开即 abort 执行）；`backend/openjiuwen_studio/core/executor/util/utils.py:11 MAX_OUTPUT_LENGTH = 10 * 1024 * 1024`，`core/scheduler/runner.py:98-99` 按该常量截断。
⇒ **路线 A reader / 掩码链路必须显式覆盖**：SSE 断连负例和大字段负例。源码限制是单条 output 文本长度并追加可见截断标记，不是“网关静默截整包”；须检测标记、记录 source truncation disposition，禁止把已截断正文说成完整回放，入平台前仍做 PII 掩码。

一期不启用此生产服务；Studio 后端轨 A 探针与原生 Studio 前端、我方 UI 准出分开计。UI 返回 `NOT_IMPLEMENTED/CHANNEL_NOT_BUILT`。Studio 无 OTel logs 返回 `WAITING_SOURCE/UPSTREAM_SIGNAL_ABSENT`。

---

## E. Metric disposition 与 recorder

### E1. Manifest schema

```yaml
source_instruments:
  gen_ai.skill.token.usage:
    disposition: CATALOG_EXTENSION_REQUIRED
    reason: token_counter_not_context_truncation_ratio
    owner: metric-governance
  gen_ai.skill.error.count:
    disposition: REJECTED_SEMANTIC_MISMATCH
    replacement_semantics: AGT-016{result=error}
  jiuwenclaw.request.duration:
    disposition: CATALOG_EXTENSION_REQUIRED
    source_unit: s
    target_unit: ms
    transform: multiply_1000_once
```

manifest 由工具生成，不手工声称“15 条已映射”。生成输入是 upstream spec + governed catalog；输出包含 hash，写入启动日志和测试证据。

### E2. 去重与 temporality

- 同逻辑 usage 多键出现时先按 alias group 合并；counter/gauge/histogram 不互换。
- cumulative/delta 显式声明；缺声明进入 `SOURCE_ONLY` 或拒收，不推测。
- source unit、target unit 与 transform 构成三元组，transform idempotency 必测。
- 目录扩项须经字典发布流程；未发布前保持 `WAITING_SOURCE`/`CATALOG_EXTENSION_REQUIRED`。

### E3. AI 洞察取数

AI 洞察只能通过 `MetricQueryPort` 和 read-only evidence snapshot 读指标；trajectory/context/audit 通过可靠事实只读端口。禁止直接查 adapter 私表，也禁止 legacy dual-write 只为点亮页面。

---

## F. Trace、拓扑与日志最小后端修正

### F1. 语义 kind

1013格式防护增量末轮：消息投影拒绝JS超安全整数，保原数字与VALUE_FORMAT_FALLBACK，不把舍入值标成功；既有非Jiuwen通用JSON角色展示保留，UNDECLARED只表示来源格式未声明，不能误称通用展示未解析。该30例曾以2F/28P有效RED；修后专用30/30、相关回归188/188、前端109文件955/955/build及实际原生末轮通过，详报告jiuwen-message-formats-20261013。身份投影仅用于格式路由，不赋予权限或构成来源真实性独立证明；SQL登记/机器授权与原生证据分轨仍必须核验。

1013 TRACE05消息格式补充（已签）：以message-formats-1013为有限实现合同。在现有TVD适配层只读解析后端已盖章openjiuwen-v1及flavor/language组合，Python兼容严格JSON与历史受限literal、Java仅JSON；最新本机Python handler已JSON，不能固定语言等于repr。canonical IO优先，消息键按标准input/output.messages再prompt/completion，Python outputs容器仅取消息。格式成功/未声明/错误降级显式，原attributes不改；禁eval/对象repr，32K字符/24深度/4096节点预算，拒绝重复与原型键，解码后再次摄入级PII遮蔽。超安全整数与UNDECLARED自审防护也已RED→GREEN；测试报告和精选证据见jiuwen-message-formats-20261013。仅签OJ-TRACE-05，正式125/80/24；Studio06缺可信查询载体另包，不能靠名称/假profile标CHANNEL_NOT_BUILT。

1013时钟混合批次：clock-mixed-1013承接I-8与TC-SKEW-06/OJ-TRACE-04。真实隔离HTTP999正常+1异常Span保原时间；独立OTLP时延指标999正常+1负值必须非空聚合与baseline一致。不得推造span指标或用NO_DATA签一致。若负时延污染，按原I-8先RED再最小摄入剔除/台账，合法零和允许负值的其他指标不受影响；默认fresh全量及保库复验前不签，正式118/87/24。

问题CLOCK-1013-01：red3b两入口真实2F/0E、exit1，RUN-005混合count1000、sum1197800、平均1197.8ms，正常baseline999/1198800/1200ms；负Timer污染独立metric_fact。按既有逐点拒绝路径，在目录确认TIMER后、持久化前拒绝负value或sum，reason CLOCK_SKEW_NEGATIVE_DURATION，同时加入rejected集合避免legacy副写；不改Span、ACL、非Timer、合法零或目录/单位。追加0ms有样本FRESH正控制；前两轮NO_DATA为3m范围配5m步长的夹具错误，不计产品RED。修后定向/full/保库部署待，未改正式判定。

CLOCK-1013-01末次限定关闭：详头部与jiuwen-clock-mixed-20261013，默认fresh1180/保库新栈/原Swarm及原指标300秒窗口/Java7/末次3合同+角标1完成后，只签SKEW06/TRACE04。上段“待/未改判”为过程历史。仍开放：旧负metric_fact查询读防御/清理（保库不追改）；SpanNodeVO历史缺数归零；其他拓扑/依赖/性能与最终独立审核。截图观察CLOCK-1013-02：总览单轮Token0而周期38534，需下一洞察包核分母/窗口及0可测性，仅观察待定、不能由总量推断结论，不新增229原案或静默填值。

1012三视图末次：详trace-views-1012及jiuwen-trace-views-20261012。未知kind在TVD结构树/Inspector使用“类型未识别”，内部other枚举与原始节点不变；无定义collected显式业务动态图WAITING_SOURCE，仅原父调用森林，无兄弟/首尾边或回放。真实定义图反控制通过。四真实缺陷RED→GREEN后默认fresh backend1177/209 XML、0F0E0skip及frontend106文件914/build均exit0，613/243输入冻结SHA未变；合同browser4、原Swarm/四角色5+页面七Tab1、Java当前仓Demo UI/HTTP/SSE/日志7均通过。离线备份核SHA，READY7/7，历史604会话/1405轮五次摘要守恒。只新签TRACE01/02/03/06与TOPO02：正式118/87/24（OJ37/42/15、T081/45/9），111未签=58本地+13依赖+22Studio后续+18外门；原92本地闭34。37件精选manifest，不代其他拓扑/时钟/缺数DTO/性能/外门/最终独立审核，MAPE01仍待。旧113/92/24、修前910及待验均历史。

在 `TraceQueryService` 前形成唯一的 `semantic_span_kind`：

| 来源键 | 示例 | 归一结果 |
|---|---|---|
| `gen_ai.span.type` | agent/llm/tool | `AGENT/LLM/TOOL` |
| `gen_ai.operation.name` | chat/invoke/execute_tool | 按注册规则归一 |
| `openjiuwen.workflow.*` | workflow/node | `WORKFLOW/NODE` |
| Studio `component_type` | agent/tool/loop | `AGENT/TOOL/LOOP` |

列表查询按归一 kind/显式 source contract，而不是仅匹配本地 operation name。结构树保存未知 kind；瀑布只过滤真正不适合的内部 span，并显示排除原因计数。

列表候选 SQL 与 `TraceQueryService.normalizeSpanKind` 必须同口径：候选 SQL 只作召回预筛，覆盖已治理的 `gen_ai.span.type`、`gen_ai.operation.name`、`gen_ai.tool.name`、`ai.span.kind` 等标准语义键；不得依赖旧 operation 前缀，也不得把 `openjiuwen.invoke_id` 等私有关联键单独当作业务 Trace 信号。缺少 HTTP/L0 根时，列表 E2E 时长优先使用通用 Trace 根，保持与 Trace 详情对同一根 span 的口径一致，再退化为业务 span 时间窗。

### F2. 拓扑合流

历史启动快照（“实施/复验未完”状态已作废，以N.31.4及最终报告为准）：1013 TOPO-EXEC-03 施工裁决：正案改安全 fail-closed 合同，不采用“只把正例换成非敏感ID”作为敏感 ID 兼容证明。静态拓扑/Graph Run/可靠事件的图、运行、节点、执行和前驱 ID 若会被现行治理规则改写，则拒绝事实持久化且不回显输入；OTLP 保留掩码值并记内部 SENSITIVE_ID_REDACTED 状态。Trace 查询不得以掩码显示值精确绑定，必须跳过相关图定义与业务Run，并返回 graphDefinitionUnavailableReason=SENSITIVE_ID_REDACTED；前端明确说明因安全脱敏不能关联图定义，只显示已采集调用。未被规则改写的 ID 保持原精确绑定。历史行不迁移不清理，读路径按原值/标记失败关闭。禁止关闭脱敏、回显敏感原值、宽松匹配或推断图。暂不引入 HMAC/密钥化 canonical ID；需支持敏感 ID 精确关联时另立密钥托管、轮换、跨入口统一和存量迁移设计。本包实施/复验未完，不称已关闭；原失败证据保留。

1013执行问题补记TOPO-EXEC-02：部署browser-green1七案6P/1F，次数/API身份已正确，但layoutDefinitionGraph跳过from=to的显式定义边，使有前驱证据的自环不可见。组件六例1F/5P再现，按既有保源边要求仅补节点左侧回边几何；不把重复次数自动转换为自环，无定义边或执行证明仍不能升级OBSERVED。前端需重跑全量/build及最终冻结浏览器/原应用，不复用修前924代签；后端未变，可按616输入SHA复用本包fresh1191。该问题未闭前05不签。

1013循环／并行接续（OJ-TOPO-05，施工中）：按topology-executions-1013补只读BusinessRunVO.executions，保executionId/nodeId/predecessorNodeId/stepIndex；旧nodes/edges不变，external executionListComplete仍false，不把已收到记录称完整执行列表。页面只按精确system/run与node统计不同executionId，明确“已观测执行×N”；仅采样调用的聚合标“已采集调用×N”，不混称总循环次数。相同index或时间重叠不推兄弟因果，仅明确predecessor可证边。调用循环组键增加父身份与首span身份，避免跨父/跨组同node合并。真实RED→定向→默认fresh全量→保库部署/浏览器及原应用另证之前，OJ-TOPO-05仍NOT_RUN、正式123/82/24不变；不由本包代签Studio或上游原生完整loop能力。

1013推断边接续设计（OJ-TOPO-04）：保R-86复合布局，但无执行证据的展示序连接标INFERRED、虚线和“推断、不计事实”提示。静态定义候选保UNKNOWN，原parent调用保持COLLECTED_PARENT，只有同system/run且明确execution evidenceIds的边可OBSERVED。渲染与回放共用身份/证据门，回放不从相邻节点/时间顺序推因果，不高亮推断或未知边。先真实组件/部署浏览器RED，再最小前端修复/全量/build/原应用另证；本包不改后端或SDK。TOPO05循环计数硬编码/完整循环次数与采样观测次数需另包，不由本包代签。施工及测试见topology-inference-1013，正式122/83/24不预改。

1013执行问题跟踪：有效组件red2为4F/1P、browser-red1两案2F后只改GraphRunView，定向23/23、最终七输入冻结browser-green2六案通过，200回放采样无无证据data-edge高亮；Swarm9/Java7 wrapper均exit0。615后端输入无变复用1188，604/1405历史同；指标仅本轮重核同栈首完整5m。首frontend full918P/1F、786161ms、244输入同，AuthShell兼容入口登录findByText超时，build未跑；原样定向14/14未复现，第二冻结全量待，不预签、不修改认证安全代码或放宽等待。若末次绿仍保留偶发风险，不宣称根因已修。源红、首full红及全部阶段日志保留；最终以本包报告末次为准。

1013本包最终覆盖上段“第二全量待”：同源码frontend-final2无排除107文件919/919、wrapper458295ms，build23353ms，均exit0、244输入SHA守恒；仅TOPO04核签至123/82/24。34件精选已逐项核SHA并扫描0命中，四账本check/20工具回归/7扫描器合同、表格真缺陷0及diff-check通过。AuthShell偶发风险仍OPEN，不以本包作者复核替代最终独立整分支审核；后端复用及原生/合成证据边界不变。后续05还需补执行身份/次数投影：当前GraphRunExecution保不同executionId但BusinessRunAssembler去重节点、NodeState只有nodeId/state且external complete=false，不能从采样调用猜完整循环次数。

1013精确静态绑定有限验收已完成（以下“施工前/待”保过程历史）：TraceQueryService复用同次scoped精确行，只在唯一Run/单系统、span身份及revision/canonical hash/定义身份匹配时补顶层graphDefinition，不回写span、不取latest；合法内联优先，多Run保R-86复合布局。真实HTTP8/8及部署浏览器4/4证明v1非v2、原SQL不变、六独立降级/拒绝与授权撤回404；a→b有exec-b/OBSERVED，b→c无证据/UNKNOWN，字段/提示/computed CSS和截图均核。全量/原生/保库证据与界限见本报告，仅TOPO01/03签收。问题TOPO-1013-01已关闭；TRACE05 value_formats为空、repr解析结果未投影仍需后包，不改变其NOT_RUN。

1013静态绑定接续（施工前合同）：以topology-binding-1013及既有OJ-TOPO-01/03为准。无span定义正文/ref时，复用graph_run_binding的system/graph/contentHash/revision精确命中补graphDefinition。必须单系统、唯一run、span graph.id/run.id与绑定一致、正文canonical SHA与revision及定义身份匹配；多run/无绑定/错版本/损坏不查latest、不任选图。已有合法内联快照兼容不变，businessRuns只用明确execution predecessor证据点亮OBSERVED，候选保UNKNOWN。真实HTTP/SQL RED→默认fresh全量→保库部署/平台画布+原Swarm/Java另证前不签；正式120/85/24保持。TRACE05实际value_formats为空且repr结果未投影，列后续实现核验，不以flavor兼容预检代签。

TOPO-1013-01有效RED：red4默认fresh8例1F/0E，单run精确绑定v1而库有v2、span无正文/ref时graphDefinition仍null。最小修复复用同次scoped row，只补顶层投影，不回填原span；定向/full/保库新制品待。前置fixture编译/登记必填时间及图摄入未配置scope的403均独立记录，不算此缺陷RED。图发布仍要求显式OBS_INGEST_SYSTEMS，空范围仍拒；本轮只配置native-jiuwen且补外系统403，不自动扩大全系统。多run按00 R-86保留复合布局，本包只验证不任选单张静态图，不冒签推断边/loop完整性。

1012实际浏览器发现TRACE-VIEW-03：受控部分导出缺父siblings在SQL2条、spanTree仅1条，旧“无根取首span”丢证据。按F1修为缺父/全零parent独立根，共享visited防重复并补孤立环分量；保原parentSpanId/时间，不建伪父、不连兄弟。四后端反例4F→定向29/29→末次默认fresh1177，保库新部署browser SQL2/tree2、PARTIAL缺父2，原生复验通过；不是随机采样可靠性证明。首full虽绿因源SHA变化被拒，另目录冻结重跑才准出。

1012截图发现TRACE-VIEW-04：调用森林临时span丢duration导致节点0ms而Inspector100ms。collected记录保原duration与几何分轨，缺值标“耗时未提供”，合法零仍0、负值原样显示，不改调用父边或以时长推路径；四类SVG反例3F/1P→五文件191/191→末次914/build通过，实际900宽画布100/99/98ms与Inspector同值，关闭此适配缺陷。先前910绿仅修前阶段，不覆盖旧报告；SpanNodeVO历史缺失duration归零仍另门，不虚称所有来源NULL合同已闭。

`GraphTopologyPort` 读取优先级：

1. 版本化静态图定义；
2. Studio `source_ids/component_*/loop_*` 的确定关系；
3. trace 实际节点/边；
4. 仅作 UI 虚线的推断关系。

合流键：`system_key + graph_definition_id + graph_version + graph_run_id`。Trace 详情查询须读取 `GraphTopologyStore`，不能只从 span 的 `graph.definition` 属性取图。

### F3. 日志查询

`LogQueryController → LogQueryService → LogRepository` 的查询对象必须携带 `systemKey/userId/sessionId/traceId/timeRange`。每个非空过滤条件必须进入 repository predicate；未知 `systemKey` 不回退全集。返回 `applied_filters` 供 E2E 断言，避免 UI 有控件但后端无过滤。

当前 LogEntry 的用户/会话身份保存在 `attributes` JSON 字符串中，查询合同必须在 repository 层按已登记 alias 构造数据库谓词：user aliases 为 `user.id/user_id/userId`，session aliases 为 `session.id/session_id/openjiuwen.session_id/sessionId/conversation_id`；同一维度内 OR，user 与 session 两维 AND。过滤值作为字面值处理（LIKE `%/_/!` 必须转义），并仅回显实际启用的规范化非空项。`LogEntryVO` 不增加原始 `attributes` 暴露。

**安全边界**：上述 `userId/sessionId` 是查询过滤，不是授权；最终 predicate 必须与服务端授权集合取交集。原“没有用户可见系统集合”为历史：现已有 `obs_user_system_scope` 与日志查询接线，OJ-LOG-01 有协议负例切片证据；全查询域和真实源业务链仍未闭环，状态以 §N.8 为准。

> **1012 F3增量（LOG-1012-01..03；完整施工/测试见log-navigation-1012）**：LogEntryVO兼容新增sessionId、producer、responseCode、responseCodeStatus，不暴露原attributes。session沿F3五别名读标量，多个非空别名冲突不任选；producer取显式producer/obs.producer，缺省才允许serviceName精确登记，登记归属必须与行systemKey一致，显式冲突/跨系统不回退。候选登记按页一次批读、不跨请求缓存。只有完整三元组提供Session按钮，路由保行身份而非当前选择；Trace链接附行systemKey并在目标页核实际systemKeys恰为来源单系统，错配/未知/多系统聚合不展示详情；授权外来源在首查前挡住，不能让列表清错误提示。普通Trace入口仍按R-41完整对象ACL，不把来源校验冒充服务端新收窄合同。
>
> response.code/response_code/responseCode仅做治理后原标量字符串投影，保非PII空格和内容；没有确定业务OutcomeProfile时包括0/200在内一律UNKNOWN，无码NOT_PROVIDED、别名冲突CONFLICT且原值不任选。坏JSON安全降级，查询不修改SQL事实、不从INFO/HTTP/流关闭推断业务成功。缺producer不猜会话、仍可看日志及合法Trace。三视图路径/结构规则不因日志跳转改变。对应OJ-LOG-03/06原ID，不增基数；Redis PII整案、生产/客户Collector及最终审核另验。

### F4. API 兼容

- 既有响应字段不删除；新增 `capabilityStatus/reasonCode/evidenceRef/producerFlavor` 为可选字段。
- 旧客户端未传 `systemKey` 时**按调用类型二分**（★2026-09-30 主人裁决，见 `00` R-41 与 `00 §3` I-14）：**列表/聚合类**（大屏、指标曲线、Trace 列表、会话列表、日志查询、告警列表）取**授权可见系统全集**，跨系统结果逐行带 `system_key`，响应新增 `applied_systems` 回显实际范围；**详情/深链类**（Trace 详情、会话详情与回放、对象级读取，URL 已带 `traceId`/`sessionId`/`logId`）**不存在"默认系统"**，按对象 ID 定位后做**对象级授权**，无权返回 **404 而非 403**（防枚举；审计仍记真实拒绝原因，I-10）。服务端**不得实现"默认系统"兜底**，前端的默认选中属会话偏好、必须总是显式传参。两类共用：`systemKey` 参数只能收窄、不得扩大授权集合。
  （★原表述"未传时按授权默认系统处理，不得返回所有系统"**作废**：方向对详情类成立，但对列表/聚合类是一刀切，会把大屏与多系统总览锁死在单系统；`55 §6` 已同批按二分改写。）
- deep link 带复合身份；旧 `sessionId` 唯一命中才 302 到新地址，多命中返回冲突选择而非任选。

### F5. 可选 Langfuse/Tempo Trace Sink

首期采用 Collector fan-out，不让本平台反向依赖第三方查询 API：

```text
masked canonical OTLP trace
  ├─ local-authority exporter          # 必选
  ├─ tempo exporter                    # 可选
  └─ langfuse OTLP/HTTP projection     # 可选
```

建议模块：

```text
ExternalTraceSinkRegistry   # type/endpoint/tenant/secretRef/enabled/profileVersion
TraceSinkProjection         # canonical OTLP → sink-specific attributes
ExportDeliveryLedger       # success/failure/backlog/drop/lastSuccess，禁止存 secret
TraceDeepLinkResolver       # trace/session → 外部只读 URL
TraceStoreQueryPort         # 仅为未来联邦查询预留，本期无实现要求
```

配置与行为约束：

- endpoint、Basic/API key、Tempo tenant header 只引用 Secret/KMS，不写入仓库、日志或证据文件。
- PII 掩码与系统授权在 fan-out 之前完成；每个 sink 可再缩小允许字段，但不能恢复已掩码内容。
- Tempo 使用 canonical OTLP/resource attributes；其 TraceQL、service graph、metrics-generator 不替代我方 trace 查询和 governed metrics。
- Langfuse 使用版本化 projection；本地 v3 部署只作取证。`session.id` 与当前 `langfuse.session.id` 等属性漂移必须以 sink profile + 兼容测试处理，不得在业务 adapter 硬编码。
- sink 各自拥有 bounded queue、retry/backoff、circuit breaker 与 drop/backlog 指标；本地 exporter 优先且独立，外部失败只返回 `EXTERNAL_SINK_DEGRADED`。
- UI 仅消费 `provider/status/lastSuccess/sampling/retention/deepLink`；不同 Provider 数量不得静默合并。联邦查询若立项，须实现 `TraceStoreQueryPort`、租户/RBAC、缓存、分页和 capability matrix 后再开放。

---

## G. 内容治理与配置单源

### G1. 规则源

定义单一 `masking-policy.yaml`（施工时具体路径由 `56` 合并决定），生成：

- Java `IngestMaskingPolicy` 测试夹具/规则数据；
- Collector `config.yaml`、`config-jiuwenclaw.yaml` 等 processors 片段；
- Studio 第二 ingest 通道的同源版本号；
- canary 期望结果。

生成器需区分 Java regex 与 RE2，不把 lookaround 写入 Collector。

### G2. 覆盖面

- 4 类 PII：手机号、身份证、银行卡、密钥；
- 6 个 tool 同义键；
- `openjiuwen.*` 62 键三档归类；
- runtime-java 的 headers/query/path/body 嵌套值；
- Studio input/output/attributes；
- logs message/attributes/Redis 摘要。

反向断言同等重要：普通业务正文、订单号、时间戳等不应被整段替换。

---

## H. AI 洞察详细合同

### H1. EvidenceSnapshot

```text
InsightEvidenceSnapshot
  snapshot_id, generated_at, applied_systems, scope_fingerprint
  scope_kind, authorization_version
  catalog_version, mapping_manifest_hash
  window, sample_count, sampling_state
  metric_evidence[]       # metric_id/value/status/source
  fact_evidence_refs[]    # trajectory/context/audit/business
  quality_flags[]         # clock skew/rejection/missing/low sample
```

**落点更正（v1.18）**：上述是证据合同示意，不是现有数据库表。`insight/InsightSnapshot.java` 是 Java record，`InsightSnapshotCache` 使用内存 ConcurrentHashMap 与 snapshotId 索引；本期不新建快照表。先将人类请求的 `SystemQueryScope` 贯穿 evidence/query/build/cache/tab/refresh，再为 record、缓存键及响应增加范围元数据。单系统证据带 `system_key`；授权范围汇总带 `applied_systems` 与明确 `scope_kind`，不得伪造一个 system。既有 audit 持久化单独核查并绑定服务端范围；具体接口/撤权行为见 §N.6。

### H2. 执行流

1. 规则读取 snapshot，输出结构化 finding；
2. policy gate 判断 evidence coverage、样本、时间窗、状态；
3. 仅合格 finding 的白名单字段进入 LLM；
4. LLM 输出严格 JSON：结论、证据引用、影响、建议动作、置信度；
5. 校验失败或 LLM 不可用，返回规则 finding；
6. 历史示意为`InsightAuditService`记录规则、证据、模型与输出hash；实际载体以H3裁决替代：该服务仍仅人工处置，模型另有结构化固定原因/输入输出model hash日志，不记录秘密原文、不伪造人工动作。生产持久模型审计另门。

OpenJiuwen `agent-runtime/evaluation` 只作为模式参考；实现仍复用本仓 `InsightEvidenceService`、`InsightSnapshotService`、`MetricQueryPort`，不引入第二个洞察引擎。

### H3. 1013洞察03～06合批施工与真实缺口

本包末次：已完成InsightExplanationPort/Service、InsightFactEvidenceRepository/Service及v2/前端归一化/Context/当前组件接线。规则confidence与结论保持权威，模型confidence仅在独立advisory补充内；默认没有provider不外发。生成器版本aiins-snapshot-2026-10-13.1，信封fact_evidence_refs/factEvidenceStatus与finding的稳定ref列表同源，关联恒WINDOW_CONTEXT。以下“当前无实现/未施工/NOT_RUN”均描述本包前基线，已由本段及最终报告替代。

实际RED为两缺合同、finding稳定ref和前端3缺口/关联各反例；最终定向55/55、前端4文件47/47。默认fresh target125954全量1221/216 XML，30次真实平台HTTP在21表监测下0DML/全列摘要同，两写正控制2；受控provider三个实际调用审计分别UNAVAILABLE/INVALID_JSON/VALIDATED，不是商业LLM网络。前端先964/build，独立review抓basename复制链接Minor，真实14例1F后复用currentBasename，最终109文件965/build且同reviewer复核关闭；只重验前端，后端626输入同。平台browser2/2、部署后原Swarm6项通过；Java本轮7/7在部署前执行，未冒称重部署后再次新跑，未变Java/摄入/Trace/日志实现按SHA复用。保库845266944字节源/副本SHA同、manual210955 READY7/7、历史604/1405同，11本批runtime class与测试class SHA同。仅03～05新签、06补证，目标外四账本行SHA同；当前130/75/24。来源/测试边界、完整复跑、21精选及运行入口见jiuwen-insight-implementation-20261013；最终整分支审核、真实依赖/冷端性能/客户生产门继续OPEN。

本轮03～05实施细化见insight-implementation-1013：元数据SQL不读CLOB、取51返50判截断、WINDOW_CONTEXT非因果；有界异步解释默认未配置、typed白名单/严格JSON/引用集合/二次脱敏，规则保权威。人工audit不写模型伪动作，另用结构化hash日志，生产持久审计另门。先RED，完整验收未出前03～05仍NOT_RUN；MAPE已裁决、正式127/78/24。下方126/79/24及无实现为本包启动基线，代码存在不代签。

H2是目标合同，不代表当前已实现。当前v2快照是规则引擎，未有LLM client/解释端口；03/04分别缺失败降级执行点与可捕获的实际白名单payload，不能以“未外发”签收。SessionFactEvent虽支持CONTEXT_COMMITTED、CONTEXT_COMPACTED、TRAJECTORY_RECORDED，InsightSnapshot当前未读这些事实、也没有fact_evidence_refs。DiagnosisUnified虽传rootCauseMap至SlowSessionTable，该组件不消费该prop；05不能接无人消费旧API后称页面完成。03～05仍NOT_RUN，非24外门的新成员。

文件级补齐设计与边界见insight-batch-1013：在现有规则finding之后增加默认关闭的InsightExplanationPort/Service，只有合格有限数字/枚举/窗口/受控引用进payload；严格JSON、伪造引用、超时/未配置/非法响应回退原规则，固定原因与hash，不执行建议。InsightFactEvidenceService/Repository按授权集合与同快照窗口取有界元数据，避开CLOB正文；stable ref以完整system/producer/event身份无歧义编码，接当前v2信封与InsightGovernedFindings。窗口上下文必须标明非因果证据。真实供应商/认证条件另列，不能用离线替身签生产LLM。

06本批补真实HTTP查询：overview、七Tab、refresh以及旧报告/根因/建议等只读端点，使用登录授权主体、隔离且非空H2。测试侧H2 BEFORE语句级触发器记录受保护事实/配置表的INSERT/UPDATE/DELETE，须覆盖零命中UPDATE正控制，避免只比较末态漏掉写后回滚/恢复。查询期间监测DML次数为0、相关数据全列摘要相同；另列允许的认证会话维护/安全审计，不把它们混作业务写。人工处置audit为独立显式POST，不由只读查询触发。无真实金融/Agent业务执行载体时只签当前平台只读实现，不签生产外门或模型通道。

验证去重现行规则：同域多个原案开发时各跑相关定向，代码稳定冻结后共用一次默认fresh全量与必要部署/E2E。前端或原应用实现未变按SHA复用既有完整证据，复用须明示而非冒称新跑；只加测试不重启共享栈。修改授权/摄入/可靠事实等边界时保留受影响安全正反例，最终输入变更须重跑受影响层。合批不能改变原案判据或把一个切片批量签为PASS。

1013本批实际结果：只新增InsightReadonlyHttpAcceptanceTest，既有616后端输入未变，新增后617输入冻结至收尾相同；focused2为3/3固定迭代目录，不用于签收。统一默认fresh target-20261013-091406完成1201/1201、213 XML、0F0E0skip、BUILD SUCCESS与wrapper426903ms/exit0；本类fresh3/3、XML3.780s。16次洞察HTTP全部200/code0，查询监测21表0DML、非空当窗RUN-011及全列摘要守恒；零命中/回滚写正控制检出2次。只签06当前平台只读合同，非生产金融/真实Agent/模型/Redis准出；未来接模型/工具后重跑本门。03～05仍NOT_RUN且原因据实更正，目标外四账本逐案SHA同。正式126/79/24，103未签=50本地+13依赖+22Studio后续+18外门；前端247SHA同复用109文件960/build，没有共享部署/历史写入/重复原生或Java/新指标窗。精选10件SHA相同，报告jiuwen-insight-batch-20261013；作者本包复核不代最终独立整分支审核。

---

## I. 施工任务与文件触点

| 任务 | 主要触点 | 产物 |
|---|---|---|
| I-0 BOM/manifest | 新增生成器与只读清单 | compatibility BOM、metric disposition |
| I-1 共享 T0 | `schema.sql`、semantic mapping、ingest/masking（以 `56` 为准） | 系统隔离与治理底座 |
| I-2 query correctness | `TraceQueryService`、`SessionMaterializer`/repositories、`LogQueryService`/repository、`GraphTopologyStore` | 五页面可正确复用 |
| I-3 OJ-PY | `adapters/openjiuwen-python`、SessionEvent/ReliableFact client | Python 高码全链 |
| I-4 OJ-JAVA | Java adapter/config/profile；`agent-solution` 的 opt-in SessionEvent bridge/outbox/HTTP transport | develop trace + safe Agent-turn terminal facts；精确 Runtime `.16` 服务级启动/业务 E2E 与生产 producer/system 注册待验证 |
| I-5A OJ-LIFE | `observability-spi`、lifecycle source、terminal outcome、Outcome Profile | 公共生命周期/终态能力；finance/icbc 为首批验证 |
| I-5B external trace sink（可选） | Collector exporters、sink registry/projection/ledger/deep-link | Tempo/Langfuse 镜像，不改变本地权威查询 |
| I-6 OJ-STUDIO | `JdbcStudioTraceSource` + `LowCodeTraceIngestService` + `JdbcStudioProjectionStore` | JDBC/persistent store 有 H2 合同切片；真实源 DB、按 Agent/Workflow 分轨 reader、pending 复访、查询/页面与生产启用未验收 |
| I-7 AI insight | 既有 insight services + evidence ports | OpenJiuwen 证据切片 |
| I-8 UI | 现有 pages/components 的状态与过滤最小补充 | 不改信息架构 |

前端重点触点：`DashboardPage.jsx`、`MetricsMonitorPage.jsx`、`SessionViewerPage.jsx`、`SessionReplay.jsx`、`TraceDetailDrawer.jsx`/`tvdModel.js`、`LogViewerPage.jsx`、`AIInsightsPage.jsx`。原则是消费归一合同，不解析 OpenJiuwen 原始键。

---

## J. 错误、状态与可观测性

| reason code | 含义 | 状态 |
|---|---|---|
| `UNSUPPORTED_SOURCE_VERSION` | BOM 不支持 | `QUARANTINED` |
| `CONFLICTING_SESSION_ALIAS` | 多会话键冲突 | `REJECTED` |
| `UNMAPPED_INSTRUMENT` | 无目录处置 | `WAITING_SOURCE`/台账 |
| `SEMANTIC_MISMATCH` | 类型/单位/语义错误 | `REJECTED` |
| `CHANNEL_NOT_BUILT` | 上游有能力但我方通道未建 | `NOT_IMPLEMENTED` |
| `UPSTREAM_SIGNAL_ABSENT` | 上游确无信号 | `WAITING_SOURCE` |
| `SOURCE_SCHEMA_DRIFT` | Studio/事件 schema 变化 | `QUARANTINED` |
| `CLOCK_SKEW_*` | 时间异常 | 原值保留、聚合剔除并可见 |
| `EXTERNAL_SINK_DEGRADED` | 第三方 sink 超时/熔断/积压 | 本地继续；外部 Provider 显示降级 |
| `EXTERNAL_SINK_SCHEMA_MISMATCH` | sink projection/version 不兼容 | 停该 sink、保留投递台账；不得回退猜字段 |

adapter 自身指标至少包含摄入/拒收/重试/游标延迟/manifest hash/schema drift，但不得占用 96 条业务目录 ID。

---

## K. 迁移、回滚与兼容

1. 先部署只读 BOM/manifest 校验，不改变数据流；
2. 影子接入，比较 upstream e2e 清单与我方入库/查询；
3. query correctness 修正以 feature flag 灰度；
4. 可靠事实双写仅限迁移窗口，对账后单写，禁止长期双真值；
5. adapter/profile 可独立回滚；表结构变化遵循 `56` 的前置检查；
6. external sink 先关闭再回滚 projection/config；关闭后 Collector 不再外发，本地权威摄入和已入库数据不受影响；
7. 回滚不删除已入库数据，能力状态转为 `DEGRADED` 并保留 evidence；**任何灰度开关都不能关闭授权或恢复裸 ID 查询**。B1 数据回滚约束以 §N.1.4 为准。

---

## L. RED → GREEN 验证顺序

1. 先写 BOM/profile/manifest 失败测试；
2. 再写系统与复合会话串数反例；
3. 再写 trace kind/list/topology 与日志过滤失败测试；
4. 每条 adapter 先用固定 fixture 验 canonical 输出；
5. 再跑后端集成、前端契约和真实浏览器 E2E；
5a. Java AgentCore 源端 SessionEvent 先验证本地持久/重启重试与匹配 ACK，再做隔离 HTTP ingest 和已登录 Replay 页面核验；不得把 `TURN_COMPLETED` 当银行交易成功；
6. 再跑公共 lifecycle/terminal 的第二实现 fixture，证明公共模块未绑定 finance/icbc；
7. 若启用 external sink，跑关闭、fan-out、脱敏、故障隔离、projection 漂移与深链测试；
8. 最后跑双系统并存、采样与故障恢复；
9. Studio 生产 OJ-STUDIO 用例二期执行，一期逐条标 `未执行/范围外`；**一期 SP-A..H 后端/API-only 轨 A 八点必须单独执行**，不得计入 OJ 通过数，也不启动 Studio 前端。

完成口径：专项 94 条/15 组用例（P0 64/P1 30，2026-09-29 起含 `OJ-JAVA-07` 并发父链与 `OJ-JAVA-08` I-13 装饰边界；旧口径 92 条/P0 62 为准出判据错误，已由 `00 §6` 记录订正）中当期纳入范围的 P0 全绿、共享 T0 P0 全绿、真实页面证据和对账产物齐全；Studio 一期 `SP-A..H` 八个后端探针按 `验收账本-sp.md` 单独留证，只产 `BACKEND_PROBE_*`，**不计入 94 条专项的通过数、也不得冲抵其 P0**；未选 external sink 时 OJ-SINK 逐条记 `未执行-可选能力未启用`，不得计通过。合成 OTLP/fixture E2E 只证明本地摄入与既有页面呈现，不替代 Jiuwen Python/Java 运行时、业务终态可靠事实、135 条共享 T0 或完整专项验收。命令无输出出不算通过，必须记录 exit code 与报告路径。

---

## M. 问题处理及跟踪记录

> **2026-10-08 Java 演示会话**：演示 HTTP 能返回成功，但进程声明的是未装饰的 `JiuwenCoreAgentHandler`，会话事件默认关闭，所以平台没有 Java 会话。处理是给演示主配置接上已有装饰器并打开会话事件，producer 登记为 `java-jiuwen-e2e`。能力库默认仍关闭；自定义 handler 子类仍不装饰。口令不入库。定向测试通过不等于 R03 整链签收。

> **2026-09-29 独立复核补记（覆盖下列历史行的绝对措辞）**：`OJD-27-R` 的 19/19 与 6/19 是指定 checkout + 本机 Maven artifact 的离线构建结果，足以决定当前交付锁定 `.16/930`，但不证明上游 `.17` CI 永久红；下一轮须清洁 reactor 与 artifact provenance 对齐后再决定迁移。`OJD-22` 的 15/15 是 H2 合同，不代表真实 Studio DB、终态更新、mode=1 workflow、画布 DSL→路径、共享查询/UI 或 ACL 已闭环。原“`.17` 上游自身红线”“Studio 只差接线”“网关静默截整包”均以 `71 v2.0→v2.1`（**现行 v2.2**）与本详设 D4 为准，不作为现行判据。

> 历史状态标记（v1.11）：OJD-24/OJD-30/OJD-39 中“Runtime `.16` 仅编译、未接通服务 Trace/Replay”的结论是该次快照的历史记录，现由 OJD-44 的同业务服务证据更新；OJD-41 的 `.15/.1.2` 候选依赖状态也已由 `.16/.1.3` 对齐验证更新。OJD-43 的 `withAddr` 阻塞描述为先前快照状态，当前工作树全量后端已 652/652 通过；保留这些历史记录以便追溯，不再作为当前判据。

| ID | 问题 | 处理 | 状态 |
|---|---|---|---|
| OJD-46 | 71 新稿把 OTLP HTTP exporter 当作可直发我方 JSON 三入口 | 以真实 content type/protocol 校验；当前 Python protobuf 经 Collector 转换，直连另立 receiver 方案；Java 按 exporter 逐一核 | 设计纠偏，运行态三信号待验证 |
| OJD-47 | Studio JSON 草案、评测 API、trace 端点被误当真实动态路径闭环；workflow mode=1 未见写入 | 一期后端/API-only 安全探针（原“原版 UI”措辞由 OJD-50 作废）；二期补版本化 DSL/实走关联、发布 mode、评测 trace ID、共享查询/UI/ACL；禁真实交易 | 源码复核完成，后端探针与原生前端 E2E 均未跑 |
| OJD-48 | Studio summary `id>cursor` 在 running 时推进，可漏原行终态；output 截断被误称网关静默截整包 | RED 复现同 row 更新/重启/晚到 detail，增加 pending 复访与可演进 hash；检测源侧可见截断标记并掩码 | 待施工与真实源时序验证 |
| OJD-49 | `.17/develop` 本机离线编译失败被扩展成“上游永久红”；`.17` 补丁与 `.16` 交付混淆 | 当前锁 `.16/930`；先核 `.17` artifact 来源/上游 CI，再排兼容迁移；`.16` alias 双写独立验证 | 本机双线探针已取证，迁移待排期 |
| OJD-50 | Studio 锁 1 “丙”原报告标题为后端-only，但做法误写 `vite dev`；71/72 与测试件还要求一期原版 UI，Q-40 状态未闭合 | 用户 2026-09-29 明确只起后端、不构建/启动前端；锁 2 用无 LLM 轨 A。D4 加认证导入、双分支执行、评测/trace 同 ID、负例与原始证据；一期仅后端探针，生产及原生前端另门 | 设计/用例同步，尚未运行探针 |
| OJD-1 | `56 §A2` 查询列写成不存在的 `obs_system.system_code` | 订正为 `obs_system.upstream_system_code` | 本批修文档 |
| OJD-2 | `56 §B7` 列 6 键却残留“5 路/含全部 5 路” | 全部按 6 路，测试一键一例 | 本批修文档 |
| OJD-3 | `56 §H` 表头与分隔行错位 | 调整 Markdown 表 | 本批修文档 |
| OJD-4 | `00` 标题写七条，实际 I-1~I-8 | 改为八条 | 本批修文档 |
| OJD-5 | 旧 openJiuwen 99 条用例只覆盖早期 Python 迁移 | 新 92 条/15 组七仓专项套件取代其现行验收地位；旧件留档 | 本批更新索引 |
| OJD-6 | 当前生产代码存在大量在途改动 | 本批仅改文档；施工时按独立任务与基线处理 | 挂账 |
| OJD-7 | 原 OJ-FIN 把公共能力写成 finance Rail + icbc SSE 专用组合 | 拆为 LifecycleSourceAdapter、TerminalOutcomeAdapter、OutcomeProfile；两应用降为首批 Profile | 2026-09-27 主人确认 |
| OJD-8 | 原方案只写 Langfuse/Tempo 不作真值，未定义并行接入 | 增可选 fan-out sink、版本化 projection、独立故障域、健康/深链；联邦查询另立专项 | 2026-09-27 主人确认 |
| OJD-9 | `BankObsContract` 的未知生命周期事件默认映射为 `TURN_COMPLETED`，可能伪造成功 | 未知/空事件改为显式 `ValueError`；Rail 边界仍隔离该异常；新增合同测试 | RED 1 failed；修复后 Python 4/4 通过 |
| OJD-10 | `70 §2.5 B2` 文案统计与 21 行表格矛盾，且 profile 的 R-15/R-16 状态已施工 | 订正取证初态为 9 映射/7 正确/2 错配/12 未映射；实施后 8 正确/0 错配/13 未映射；新增逐项 JSON disposition 与测试 | 后端对账 2/2 通过；目录待裁决项仍未伪装成可用 |
| OJD-11 | 公共 Lifecycle/Terminal 类型只停留在架构图，无法被第二种 source/profile 编译验证 | 新增 framework-neutral SPI、精确 domain/schema profile registry、第二组 callback+MQ/receipt fixture | 定向后端 5/5 通过；真实 finance/icbc adapters 与持久化 publisher 仍待施工 |
| OJD-12 | 首次 Maven 全量编译遇到 `SecuritySessionService` 把 `AuthUser` 传给 `CurrentUserPrincipal` 审计 API；测试空值调用另有重载歧义 | 调用处统一投影 principal，删除无生产调用且造成歧义的旧 overload，补 actor-id 审计断言 | 定向集成 1/1 通过；之后全量后端 574/574 通过 |
| OJD-13 | 既有 E2E 的指标聚合文案与侧栏 landmark 断言已落后于当前 UI | 按真实页面语义改为接受治理后的窗口聚合标签，并定位实际 `<aside>` landmark | Chromium 核心集成 34 条中通过 29、跳过 5、失败 0 |
| OJD-14 | 计划原 OJ-E2E 用例未覆盖“合成 OTLP→三种 Trace 视图”与“生命周期事件→会话回放”首批垂直切片 | 新增 OJ-E2E-07/08，保留不宣称真实 Jiuwen runtime 的边界；总量更新为 92/15（P0 62/P1 30） | 两条浏览器用例通过；报告见 `docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试报告-0927.md` |
| OJD-15 | 测试状态需区分本地自动化通过与上游运行时/样本门未完成 | 汇总 backend 579/579、frontend 663/663、safe Python 28/28、Chromium 29 pass/5 skip；root pytest 中断及 REL-001/018 `NO_DATA` 不计通过 | 首批切片报告已出；全计划仍进行中 |
| OJD-16 | `bank_obs` 仅在测试目录，不能构建 wheel；provider adapter 未实现 SDK 抽象 `initialize`，也未被 `ExtensionLoader` 注册 | 提升为 `adapters/openjiuwen-python` 安装包，提供 `extension.yaml` / `extension.py`，provider 委托标准 OTLP providers；启用时校验三信号/全采样/内容策略，并额外检查原始 `OTEL_SAMPLE_RATE`，防止上游把非法值静默回退为默认值；不修改 JiuwenSwarm 仓 | 本地 `uv` 28/28；JiuwenSwarm `.venv` 中 ExtensionLoader/provider 2/2、RailManager 文件合同 4/4、实际 `import_extension`+动态加载 1/1（临时目录）；真实业务流待接 |
| OJD-17 | DeepAgent 的 `AgentCallbackContext.session` 可为空，真实 `conversation_id` 位于 `ctx.inputs`；旧适配只读 session/top-level ID，导致事件落为 `unknown-session` | 按 SDK invoke 输入回退解析 `conversation_id`/`session_id`；保留非空 `Session.get_session_id()` 与 top-level `session_id` 优先级 | 回归测试 RED→GREEN；真实 DeepAgent 本地业务流已验证 session ID 贯穿 start/complete |
| OJD-18 | Jiuwen callback context 没有 top-level `turn_id`；旧 `begin_turn()` 仅返回 UUID，after hook 无法恢复，完成事件 turn ID 为空 | 将 turn ID 存入 invoke-local `ctx.extra["bank_obs.turn_id"]`；读取时优先用该键，保留 top-level 字段兼容回退；不使用跨请求全局/session map | 回归测试 RED→GREEN；真实 DeepAgent start/complete 同 turn/trace 测试 1/1；Python safe subset 32/32 |
| OJD-19 | Java develop 的 tracerotel span 用 `openjiuwen.session_id` 与 `gen_ai.usage.prompt_tokens/completion_tokens`；solution compatibility exporter 同时保留旧键并补 `gen_ai.usage.input_tokens/output_tokens`。本地查询先前仅读 `session.id` 与新 token 键，Java session join/旧 token span 丢失 | trace 查询层新增明确 Java/session alias 归一；多个会话键相同才投影 `session_id`，冲突标记 `obs.session_alias_conflict=true` 并不猜值；token 读取顺序为 `ai.token.*`→GenAI 新键→旧键，单 span 只取一个 alias，不累加；不从 trace/span 伪造 governed metric | RED→GREEN；后端 Trace 定向 25/25；solution OTel exporter/config/pipeline 定向 24/24；Java `gen_ai.client.token.usage` 一等 metric 未在 producer 源码中发现，仍按 `OJ-JAVA-06` 保持 `WAITING_SOURCE` |
| OJD-20 | agent-solution 默认 reactor compile 被既有 formatter validate 拦住，报 `IntentExecutionContext.java` 未格式化；不是本次 OTel 目标源码编译错误 | 不格式化或改动上游工作树；仅在编译/定向测试命令加 `-Dformatter.skip=true`，跳过该校验且不跳过编译或选定测试 | agent-core-java `core` compile 成功；agent-solution OTel adapter compile 成功；选定 OTel 测试 24/24；两上游仓保持干净 |
 | OJD-21 | `ReliableFactPublisher` 只有调用端口，没有 durable enqueue、重启后的 dispatch、永久拒绝终态或 payload/key 冲突语义 | 在平台侧增加框架/业务无关的 JDBC outbox publisher：先持久化稳定 key + 安全序列化 payload，再投递；retryable 按指数退避重试，永久拒绝落终态；同 key 不覆盖原 payload；不声称 exactly-once，接收方仍须幂等。payload encoder 由调用方提供且必须输出已治理内容；条件式恢复 scheduler 只在宿主注册真实 publisher/transport 时启用 | `JdbcReliableFactPublisherTest` 3/3 + H2 scheduler 首次可重试失败、后续投递成功测试通过；跨 publisher 实例恢复沿用原 key/payload。Finance Rail/SSE、真实业务 producer 与终态 receipt 尚未接线 |
 | OJD-22 | `agent-studio` 两张 trace 表含 mode/status/parent/微秒时间/正文，但没有 source-instance 游标或 schema fingerprint；当前无受控 Studio DB 连接 | 新增只读 `JdbcStudioTraceSource`、`LowCodeTraceIngestService` 和生产接口 `JdbcStudioProjectionStore`；会话 ID 仅取 `trace_summary.inputs.conversation_id`；mode、PII、summary/detail 缺项 quarantine/重试、游标、parent/loop、持久恢复与终态资格均覆盖 H2 fixture。未修改七仓前端，也未连接真实 Studio DB；生产启用仍需连接配置、schema profile 审批、reader 调度/漂移告警、平台查询/页面接线 | source/projector/store 定向 15/15 通过；Phase-2 本地合同切片完成，真实 Studio 接入未完成 |
| OJD-23 | 全套回归暴露 4 个非 OpenJiuwen 实现问题：并发合并测试固定 120ms 估算调度、trusted proxy fixture 缺 `*` 前缀、登录/改密测试旧标题、403 文案跨块 DOM 缺空格 | 并发用例等待 `mergedCount==7`；proxy 仅修正 fixture；登录/改密用例更新标题；403 页面仅加入可读空白，不改授权逻辑 | **历史记录**：当时 backend 627/627、Vitest 672/672、current JAR Chromium 3/3；上一份完整 backend 基线为 645/645（未跟踪 Auth 测试源出现前）；当前默认全源 compile blocker 与排除单源回归见 OJD-43/测试报告 v1.10；92/T0 个案战役未完成 |
| OJD-24 | `agent-runtime-java` reactor 声明依赖 `agent-core-java:0.1.16` / source branch `930`；当前七仓 checkout 的 core 在 `develop` / `0.1.17`，不能假设跨版本兼容 | 按 runtime POM 声明从远端临时 clone 精确 branch `930`（commit `308d7bbfc2b2f8365e4dd47d8694c8c34fb18c31`），只在 Maven 本地仓安装 `.16`；原始 Runtime checkout 不改，运行 `compile` 与 `test-compile` | 原 Runtime reactor 19/19 模块主代码与测试源码均 BUILD SUCCESS；Runtime 测试未运行，Java 业务 E2E 仍未完成；七仓 tracked worktree 未改 |
| OJD-25 | 需要证明真实 Jiuwen 业务事件到既有产品页，而不是只测合成 OTLP | 隔离启动当前 backend JAR；本地 Jiuwen `.venv` 执行真实 `create_deep_agent` + tool，SQLite outbox 发 lifecycle 事件，OTLP spans 同 trace/session/turn 入库；随后用 Chromium 打开 Trace 与 Replay | 当前 JAR r7 Python runtime→platform pytest 1/1、Chromium 3/3；同 session `jiuwen-runtime-3264781aa3cf419f9bdc2137be5f8121`、trace `e1c76112d7978976b9123e239d09fe2e`、5 spans、两个 lifecycle event，结果 `1250 units`；Trace/Replay 截图和 evidence JSON 已留存。不是银行交易，也未覆盖总览/指标/日志/洞察五页 |
| OJD-26 | 92 条专项与共享 T0 133 条不能由组件全量单测替代 | 报告逐组区分已执行切片、局部合同证据、未执行/阻塞；未执行项不计 PASS，不以全量 Maven/Vitest 代替 G-BOM/G-OTEL/G-LIFE/跨系统与生产环境验收 | 后端日志筛选 H2 定向 3/3 + 合成 API/UI E2E 1/1；最新其余回归 651/651，但临时排除新出现的未跟踪测试编译错误；frontend 672/672、Python safe subset 最新 50 passed/13 skipped、Python Chromium 3/3、Java develop Trace list/detail 与候选 SessionEvent Replay slice；新 92 条/15 组与 T0 133 条/16 组仍未逐案验收；见最新报告 v1.10 |
| OJD-27 | 用当前 `agent-core-java:0.1.17` 临时替换 Runtime 锁定的 `.16` 后能否编译未知 | 仅在临时归档副本做 `.17` compatibility probe，不改七仓；因 Checkpointer/MemoryProvider/ContextEngine/AgentSessionApi 等实际 API 不兼容而失败；回到 runtime 声明的 `930/.16` source build 才通过 | 证明版本坐标需严格对齐；`.17` probe 作为负向诊断，不计 baseline compile 失败或通过。**★ 2026-09-29 重测修正措辞**：经 `OJD-27-R` 逐项比对 `0.1.16/0.1.17` jar 类清单与 javap 签名，原文「Checkpointer/MemoryProvider/ContextEngine/AgentSessionApi」的破坏性描述不精确 —— `ContextEngine` 与 `CheckpointerConfig` 是**签名收紧**（类仍存在），`MemoryProvider` 在**两版中均不存在**，真正**整类删除**的是 `singleagent.legacy.BaseAgent`，真正 **class→interface** 的是 `AgentSessionApi`。方向结论不变，措辞以 `OJD-27-R` 为准 |
| **OJD-27-R** | 上游 `agent-runtime-java@origin/develop` 已把坐标自行升到 `0.1.4 / core 0.1.17 / branch develop`，该线是否可构建未知；且 OJD-27 的历史归档证据已从 `tmp/` 清理，不得依赖旧证据复述结论 | **双线对照实验**（两棵 `git worktree --detach`，均不改七仓，`mvn -o -DskipTests compile`）：A 组 `2e8be0d5`（`0.1.3/.16/930`）vs B 组 `5a938ce6`（`0.1.4/.17/develop`）。先排除离线假红（`Could not resolve` 等零命中，`~/.m2` 中 `0.1.17` jar 10.5MB 完整）；再做 jar 类清单 diff + `javap` 签名对照 | **A 组 ✅ BUILD SUCCESS 19/19 模块 0 error**（关键模块 `adapters-agentcore` SUCCESS 14.6s）；**B 组 ❌ BUILD FAILURE 6/19 模块 160 error 108 条带定位**（同模块 FAILURE，其后 13 模块 SKIPPED）。类清单：`.16` 2,539 类 → `.17` 4,428 类（**新增 2,506 / 删除 617**）⇒ 是大重构不是小版本递增。失败面：`DecoratingSandboxClient` 62 / `MemoryStoreMemoryProvider` 18 / `JiuwenCoreAgentHandler` 14 等 8 文件。**裁决：`OJ-DD-14/Q-42` 采方案丙 —— 钉 `0.1.3/.16/930` 为基线，不追上游 develop**（方案甲「升上游 `.1.4`」不可行，因上游该线自身就是红线）。报告 `docs/reviews/observability/Java可构建线收口-兼容探针重测报告-20260929.md` |
| OJD-28 | BOM 生成器已能采集七仓，但源树缺少两个 root 版本且五仓为 shallow | 生成并保留 JSON/Markdown 四元组与证据边界；不得用 git commit 或邻仓版本伪造未声明的 package version；由仓库维护者补版本声明/锁定清单并按需补取历史后再关闭门禁 | 生成器 5/5；manifest 为 `INCOMPLETE`，OJ-BOM-01 未通过，shallow 历史只记 `EVIDENCE_INSUFFICIENT` |
 | OJD-29 | JDBC outbox 有持久化与 `retryDue` API，但没有应用周期调用；进程重启后 PENDING/过期租约不会自行恢复 | 增加条件式恢复 scheduler：仅宿主注册 `JdbcReliableFactPublisher` 且未关闭配置时启用，有限 batch 扫描，publisher 继续负责租约/退避/幂等；缺 transport 不创建默认 bean | H2 集成用例验证 scheduler 首次失败、下个 due window 重试并成功；与 publisher 定向用例合计 4/4。它只证明平台宿主接线模式，不等同于 Finance source producer 已调用 `publish` |
 | OJD-30 | Java 源端 OTel exporter 使用 OTLP protobuf，而平台直连 `/v1/traces` 当前只消费 JSON；Runtime 锁定 core `.16` 与 develop `.17` 的 session API/属性存在兼容差异 | Java 侧经 OTLP Collector 转协议，不把 console/in-memory exporter 当 E2E；`.16`/branch `930` 作为 Runtime 编译基线，`.17` 只作不兼容负向探针；平台对已存在的 Java session aliases 归一，不伪造缺失 session | Runtime 19 模块 compile + test-compile 通过；本机 Collector 4318/8887 有监听，`.16` workflow harness 曾投递并由 Collector 接受/export 10 spans；未完成当前 JAR Trace/Replay 页面 E2E，且 `.16` 流程仍缺 session join。七仓前端未改 |
| OJD-31 | 当前 Windows E2E 组合运行时 Playwright 管理页 fixture 超时，测试 JVM 收紧过度后还遇到 native/Metaspace OOM；不能据此判成产品功能回归 | 固定执行顺序为 backend→Python 业务→Vite/Chromium；Playwright Node heap 设 256 MB，测试 JVM 用 `Xmx256m/MaxMetaspace256m/SerialGC`，只作用于当前 E2E 子进程；不改生产 JVM 配置，不终止其它进程 | r7 当前 JAR 端到端通过，Chromium 3/3；r4/r5/r6 的 OOM 分别由 Windows commit、Node 128 MB 和人为设置的 112 MB Metaspace 约束触发，归档为历史诊断，不再阻断当前 Trace/Replay UI 门 |
| OJD-32 | 需在同一当前 JAR 进程内把真实 Jiuwen runtime 证据继续送到 Chromium Trace/Replay 页面；早期组合受资源限制 | 将 OJ runtime test 的 BLAS 线程限制为 1；backend + H2 内存库先启动，执行真实 `create_deep_agent`/`get_balance` 与 SQLite outbox；成功后才启动 Vite/Chromium，且不改产品 JVM 配置 | r7 当前 JAR ingest/query 1/1 与 Playwright 3/3 全过；evidence `tmp/test/observability-openjiuwen-progress/jiuwen-runtime-platform-evidence-r7.json`，截图 `tmp/test/openjiuwen-e2e-current-jar-r7/`。r4-r6 失败日志保留在 `tmp/test`；当前 Trace/Replay 纵切片门已通过，92/T0 仍未逐案完成 |
| OJD-33 | Python wheel 构建合同测试在 Windows 用户临时目录安装隔离构建依赖时，UV trampoline PE 资源更新返回 Access denied | 为测试进程把 `TEMP/TMP` 指向仓库忽略的 `tmp/test`，保持原 `uv build` 与 wheel 内文件断言，不改包源文件或系统级权限 | 单测重跑 1/1、Python 安全集 50 passed/11 skipped；这是本机临时目录权限约束，执行命令与报告记录该环境变量 |
| OJD-34 | 前端报告引用的旧 Vitest 日志记录 668 tests 且 9 项失败，与工作计划 672/672 摘要不一致 | 在当前工作树重跑目标 AuthShell/RequireAuth 17/17，再执行完整 Vitest 并保存新日志；以 fresh log 为准，保留旧日志为历史证据而不覆盖 | 当前完整运行 exit 0，79 files / 672 tests passed；`tmp/test/openjiuwen-vitest-full-rerun.log`；工作计划/测试报告继续采用 672/672，旧 668/9 结果标为已被替代 |
| OJD-35 | Java `develop` tracerotel emits `openjiuwen.session_id`, but `openjiuwen-v1` governance drops that unclassified key before `TraceQueryService` can normalize it; a real Java workflow therefore has a valid span tree but is not discoverable by its source session | Add canonical `session.id` dual-write in `SemConv`/`OtelWorkflowHandler`/`OtelAgentHandler`, retain the legacy attribute for ecosystem compatibility, and assert both; do not change Studio/Java UI or broaden the governed inventory | Upstream `agent-core-java@develop` handler RED→GREEN and targeted tracerotel tests 62/62; real Workflow→isolated Collector→current JAR session query returned one trace, and browser Trace list/detail showed the 4-span workflow tree/tool waterfall. This used core 0.1.17 harness, not `agent-runtime-java` 0.1.16 E2E. No Jiuwen frontend files changed |
| OJD-36 | Java workflow spans persisted and details resolved by trace ID, but list enumeration used legacy operation-name predicates and an ungoverned private `openjiuwen.invoke_id` special case; standard GenAI business semantics were not consistently used for list candidacy | Make repository candidate queries cover the governed canonical semantic keys consumed by `normalizeSpanKind`; remove private invoke-ID-only membership; keep candidate filtering aligned with the semantic classifier | Repository/service RED→GREEN 10/10; fresh full backend 644/644 and package BUILD SUCCESS. Current-JAR Java session query returned 1 trace; browser list/detail both show 129ms and detail has 1 root + 3 children, with `component.tool` classified TOOL and visible in waterfall. The text-attribute `LIKE` candidate scan has not been load/performance benchmarked |
| OJD-37 | Real Java workflow contains no graph definition; Run View correctly avoids fabricating a dynamic path but currently renders only “无图定义” instead of the test's explicit `WAITING_SOURCE` state/reason | Platform-local bounded UI proposal: show `WAITING_SOURCE · 上游未提供图定义`, retain existing tree/waterfall, and never infer a path from span order. Proposed files: `observability/frontend/src/components/trace-detail/GraphExecutionView.jsx` and `TraceSemanticViews.test.jsx`; no OpenJiuwen frontend change | Current-JAR browser evidence: `evidence/openjiuwen-java-e2e-20260928/java-workflow-run-view-missing-graph.png`. User approval for this UI wording/change is pending. No product UI code changed |
| OJD-38 | On the real Java trace, list duration was 9 ms while Trace detail/waterfall E2E was 174 ms; list fell through to the only recognized tool span because there was no HTTP/L0 root | Preserve existing HTTP/L0 priority; when absent, use the earliest generic root span's positive duration before falling back to the business-span envelope; add a consumer-visible regression assertion | RED expected 120 ms root but got 80 ms tool span; targeted query tests 10/10; fresh full backend 644/644 and package BUILD SUCCESS. Current JAR API/browser list and detail both show 129ms; screenshot `evidence/openjiuwen-java-e2e-20260928/java-workflow-trace-waterfall.png` |
| OJD-39 | Java Workflow had governed `session.id` on spans, but same-session Replay query returned no conversation because the core Workflow harness emitted spans only, not lifecycle SessionEvents | Keep trace identity and durable conversation facts as separate inputs. Wire the Java business/runtime producer through the public Lifecycle/SessionEvent adapter and durable outbox; do not synthesize replay turns from sampled spans or weaken session filters | Current-JAR UI/API query for session `openjiuwen-java-e2e-260328e7-291b-40c1-b5f8-d5eace5e672d` returns one trace and zero replay sessions. Evidence `evidence/openjiuwen-java-e2e-20260928/java-workflow-session-replay-empty.png`; source-side/runtime lifecycle wiring remains open. No OpenJiuwen frontend change is indicated |
| OJD-40 | Playwright Java E2E 首次用临时 Vite 端口 8766 打开后，登录请求被后端拒绝为 `Invalid CORS request`；首次密码输入也与本隔离 H2 用户当前有效凭据不一致 | 不改产品 CORS/auth 配置；将临时代理改回项目标准开发源端口 8765，并使用已由成功 API 查询验证的隔离测试凭据重跑；对每次交互先复查快照和网络响应 | 当前结果 Trace list/detail 浏览器切片成功；临时 Vite 配置、backend、Collector、Playwright 均已清理。属测试 harness 源端/凭据配置误差，不是产品 CORS/auth 缺陷 |
| OJD-41 | `agent-solution` 的 Java `OtelJiuwenCoreAgentHandler` 原先没有 SessionEvent source hook；trace spans 可见但 Replay 无 lifecycle event。source event 同时不能携带原始 request/response，也不能把 Agent turn 成功冒充业务交易 receipt | 在 `agent-solution` AgentCore 扩展新增默认关闭的 query/stream terminal bridge、SQLite WAL outbox、稳定 event/turn ID、session sequence、bounded exponential retry、严格匹配 ingest ACK；只发送 status/duration/合法 trace ID 等安全摘要，异常被隔离在 telemetry 边界。公共 `TerminalOutcomeAdapter` 保持业务 receipt 真值 owner | Java 扩展 365 tests、0 failure/error、5 skipped；package BUILD SUCCESS；单独隔离平台 HTTP E2E 1/1，Replay 浏览器可见 COMPLETED/105ms/1 turn。仅候选 core 0.15/Runtime 0.1.2 依赖线，测试 producer 未登记显示 UNKNOWN；Runtime `.16` 服务级 E2E 与生产 producer 注册仍开放；无 Jiuwen 上游前端改动 |
| OJD-42 | `LogQueryService` 接受 `userId/sessionId` 但旧实现将 `attributes` 内存筛选留作占位 `return true`；只看 UI 参数或响应过滤器名称会误以为 repository 已过滤。另：现有功能权限没有用户—可见系统授权，不能靠客户端 `systemKey` 补成 ACL | 用真实 H2 repository 写 RED 用例，证明不同 user/session 及 `alice`/`malice` 子串反例只留下双条件精确匹配；再覆盖 `%/_/!` 字面值，并覆盖全部登记的 user/session alias 均为同维 OR、跨维 AND。GREEN 实现使用 `JpaSpecificationExecutor`，JSON 属性别名同维 OR、user/session 维度 AND、LIKE 字面量转义与规范化 `applied_filters`。不把原始 attributes 加入 VO。以合成 OTLP fixture 补 source→authenticated API→现有 `/logs` UI 的端到端传播验证；明确该查询过滤仍不是授权，system ACL 是独立服务端门，不因 user/session predicate 通过而放行 | H2 `LogQueryServiceFilterTest` 3/3；全部 3 个 user alias 与 5 个 session alias 的交叉/负例覆盖在 focused target `target-20260928-100914`。Fresh isolated JAR+Vite Chromium API/UI E2E 1/1（4 条入库、唯一交集返回、totalElements/totalPages/applied_filters 及无 attributes、3 个反例不可见），截图 `evidence/openjiuwen-log-query-e2e-20260928.png`。这是合成日志，不是同一真实 Jiuwen 业务 trace/replay；OJ-LOG-01 因服务端系统授权集合缺失继续开放。其余 backend 回归 651/651（单源排除，Surefire target `target-20260928-101148`）与默认 testCompile blocker 见 OJD-43。未改 Jiuwen 前端 |
| OJD-43 | 新增的未跟踪 `LoginAttemptBudgetIntegrationTest.java` 于上一轮 backend 645/645 之后出现，并在默认全源 test-compile 阶段使用当前 builder 不存在的 `withAddr(String)`，阻断当前默认全量命令；文件未跟踪，不能擅自覆盖 | 先核对 Spring Framework 当前 MockMvc API：builder 使用 `with(RequestPostProcessor)`，由 processor 修改 `MockHttpServletRequest`；未直接修改该文件。为诊断日志查询与其余现有套件，临时使用 Maven Compiler Plugin 的 `testExcludes` 配置排除这一文件；最新回归覆盖 651 tests 后已移除临时配置并验证 POM 无 diff；日志筛选修复后的 335 个生产源码已单独 package 成功（测试源码与测试跳过）。待文件 owner 决定是否修复夹具后，再跑无排除的全量 suite | **历史状态，已被 v1.11 当前工作树结果取代**：旧命令 `mvn -DforkCount=0 test` 曾在 testCompile 失败，错误为 `withAddr(String)`；当前文件无该调用，默认无排除 `mvn -f observability/backend/pom.xml test` 已 652/652 BUILD SUCCESS。旧的 651/651 单源排除回归只代表当时可编译测试集合；未跟踪 Auth fixture 保持原样，本轮未修改或纳入版本控制 |
| OJD-44 | Runtime concurrency demo 显式提供普通 `JiuwenCoreAgentHandler` bean，原有 `@ConditionalOnMissingBean(AgentHandler.class)` 适配无法包裹，因此 Runtime `.16` 真服务不能同时启用 Trace 与 SessionEvent；直接替换 handler 又会破坏业务对象或自定义子类 | Runtime `.1.3` 的 `JiuwenCoreAgentHandler.getAgent()` 改为 public read-only extension hook；agent-solution 新增 opt-in `BeanPostProcessor`，只装饰精确的 `JiuwenCoreAgentHandler.class`，把同一个 Agent 实例和可选 registrar/bridge 交给 `OtelJiuwenCoreAgentHandler`，自定义子类原样通过；新增测试断言对象 identity 保持、默认 handler 被装饰、自定义 subclass 不变 | Runtime `.16` 对应源码构建成功；agent-solution Java extension full/package 367 tests、0 failures/errors、5 skipped；真实 Concurrency Demo HTTP 200，trace `a2bb6dd315e389a38521b6626a9fa187` / session `obs-java16-run-20260928-d5` 查询到 1 trace、4 spans 和 1 replay session；outbox event SENT/attempt 1、safe projection 无 prompt/response 字段；Playwright 结构树/瀑布与 Replay 1 turn 通过。Run View 无 graph definition，producer 未登记、intent/system attribution unknown，非金融 receipt；无 Jiuwen 上游前端修改 |
| OJD-45 | `56 §B7 F-5` 与 T0 `KEY-09`/`V14`、专项 `OJ-METRIC-03` 曾要求把 `jiuwenclaw.request.duration` 的 1.2 s 映射入 RUN-005 并换算为 1200 ms；这与 `00 §2 R-10` 的目录语义禁配冲突，单位变换不能授予指标语义 | 单位转换仅在 source→catalog mapping 已获批准后执行。保留 RUN-005 的合法 `gen_ai.client.operation.duration` 1.2 s→1200 ms 测试；`jiuwenclaw.request.duration` disposition 为 `WAITING_CATALOG_ID`、指标 readiness/UI 为 `WAITING_SOURCE`、不产生 metric fact，不映射现存指标。同步修订 `56` F-5、共享 T0 测试方案/KEY-09/V14、专项 OJ-METRIC-03 与 `00` §§1/2/3/6；历史断言显式标为作废，不增删用例 ID | 实际代码/profile已有 `jiuwenclaw.request.duration` 未映射断言与 RUN-005 的秒转毫秒覆盖；后端 metric ingest/catalog/reconciliation/recording-rule 定向 31/31、governance/rejection/skew 定向 16/16、frontend full 672/672 及 skew 定向 17/17 通过。当前工作树仍须按修订判据逐 ID 签收 T0/专项；不改 OpenJiuwen 上游仓 |
| OJD-51 | B1（复合会话身份 + 系统级授权）在 71/72 里只有"要求"（`71 §9` L-2/L-5、`72 §C2/§F3/§F4`），**没有施工级落点**：无 DDL 变更、无存量处置、无调用点清单、无灰度回滚、无 ACL 存储设计；对撞代码实测确认两处均未实现（清单见新增 §N.0） | 本批新增 `72 §N` 把改造单元定到可施工粒度并登记前置门禁；§M 此前各轮"Java/Python 纵切片通过"的结论不因本条改写 | 本批只补文档；生产代码待主人单独授权 |
| **OJD-52** | 930 交付线的 `agent-core-java@0.1.16` `OtelRail` 以**实例字段** `private TraceAgentSpan rootSpan` 存根 span（`origin/930@308d7bbf` 实测，赋值/置 null 均在实例上）⇒ 同一 rail 实例并发请求互相覆盖根 span；此前仅靠"每请求新建 rail"隐性规避，未挂账 | 从隐性规避改**显式挂账**：`OJ-JAVA-07`（P0）守门——并发 ≥2 sibling 且禁止串行执行冒充通过；当前规避依赖 agent-solution 对默认 handler 的 per-request 装饰（`session.id` 双写来自 `conversationId`，与 R-28 一致）。升 `.17`（`develop@7d06e39a` 已改 `ctx.getExtra()`）可消除此缺陷，但仍按 OJ-DD-14/OJD-27-R 十处适配另批；`~/.m2` 的 `0.1.17` 构件已被我方 `f9fc2689` 构建覆盖，未来 `.17` 探针必须标注 artifact provenance | ★2026-10-03 裁决（`00` R-51，OJ-DD-16②）。上游 `runtime-java@develop@c42eea2b` 仍编不过（主代码 1 + 测试 9 处）⇒ 基线维持 `.16/930`；本条只挂账不改代码 |
| **OJD-53** | 上游 `agent-studio` 存在 `studio-2.0-1030@c78f5e7b` 线：零 `trace_summary` 文件、目录重构、原生 OTel（`tracer_otel.py`）⇒ R-42/§D4.1 全部读表判据只适用 0.1.x 低码线；上游主线若切 2.0，判据整条作废 | 只立项**跟踪**不立项施工：BOM 周期检查增记 studio-2.0 状态行；触发条件 = 上游主线切换 2.0 或 2.0 发版，触发即重估读表口径；一期探针仍钉 develop@ba3826e | ★2026-10-03 裁决（`00` R-42 补注，OJ-DD-16⑤）。测试侧 SP 探针子检查见测试用例 1003 附录（1003-SP-BASE） |
| **OJD-54** | 我方 BOM 生成器 `scripts/observability/openjiuwen_compatibility_bom.py` 只读 `rev-parse HEAD`、从不查远端 ⇒ 三个 Python 仓远端已漂到 09-30 仍报旧 tip 且状态 `RECORDED`（结构性看不见漂移）；另把 `agent-core-java@dev-jiuwen` 报成 `0.1.17` 与交付基线 `.16/930` 披露不一致 | **批准修复**（属我方工具，不动生产代码，随 B1 后续包实施）：每次运行补 `ls-remote` 远端 tip 比对并输出 `DRIFTED` 标记；SDK 判版双处规则（pyproject + tag 同时记录并标注来源，见 §B1）；披露不一致同批修正。测试侧 `OJ-BOM-01/05` 子检查见测试用例 1003 附录（1003-BOM-DRIFT） | ★2026-10-03 裁决（`00` R-52，OJ-DD-16④）。**★2026-10-03 实施验证**：已修（upstream ref 解析、`remote_tip`/`remote_status` 字段、Python `version_remote_tag` 双处判版、dev-jiuwen 披露 note、整体 `drift_status`）；运行输出实测：agent-core pyproject=0.1.16 + 远端 tag=v0.1.19、jiuwenswarm 0.2.3+v0.2.7、Java 三仓 DRIFTED（core-java 7d06e39a/runtime-java c42eea2b/solution 12735f553）、studio IN_SYNC；既有 `resolve_declared_version`/`history_relation_status` 断言全过、py_compile 通过、secret_scan 0 命中。产物 `tmp/test/observability-openjiuwen-progress/openjiuwen-compatibility-bom.{json,md}`（gitignore） |
| **OJD-55** | 上游有可白拿/可抄实现未登记：semconv 钉版（constants.ts）、会话↔日志 join 约定（`NO_SESSION_ID` 哨兵 + `openjiuwen.session.id` 主键）、OTLP/JSON 编码器、`agent-solution` 标识归一四件套（TraceIdentityFilter/TraceContextCarrier/SessionIdSpanProcessor/W3cTraceContextParser） | 三项白拿直接采信（BOM/文档引用改从上游钉版处取、哨兵语义不再自造、编码器立方案 B 见 §D1）；四件套列入可抄清单并排 **0.5 pd 专项对比**（G3 Java 窗口或 B1 收口后），产出差异清单再逐项决定采纳或登记不采纳理由，**未对比前不得照抄代码**；Python 三仓依赖预装清单按 compileall 实测备注（faiss、structlog×6、jwt） | ★2026-10-03 裁决（`00` R-53，OJ-DD-16⑤；清单见 `71 §3.7`） |
| **OJD-56** | B1 Task 2（R03/R11 洞察范围贯穿）施工中发现：**snapshotId 原实现不含范围段** ⇒ 两个不同授权范围（A=L0-DomainRouter / B=L1-Manager）在同一对齐窗口会生成**同一 snapshotId**，`bySnapshotId` 回读时 B 可命中 A 的快照（互相覆盖/越权回读），且撤权后旧 ID 与新 ID 相同无法失效隔离。另记录两条过程偏差：① 实现先于测试（偏离 RED→GREEN 纪律），以**行为级 RED** 补偿——修复回退后先取得 4 失败取证（`t2-red-run1.log`：differentAuthorizedScopes/buildingScopeBmustNotSteal/refreshingOneScope/anAuthorizationRevocation）再重新修复；② `InsightSnapshotCacheTest` 计划外适配（record 12 参→16 参补 4 个范围字段）；测试自伤 1 例（InsightAuditScopeTest 首版把混合行时间线误断言为空，拆为 2 用例修正） | 修复 = `InsightSnapshotService.snapshotId()` 追加 `scope.scopeSegment()`（fingerprint + "@" + authorizationVersion），ID 对前端不透明不受影响；缓存键同步为七段（`range\|from\|to\|catalogVersion\|sourceSha256\|ruleVersion\|scopeFingerprint\|authorizationVersion`）；报告缓存从单例 volatile Map 改为按 scopeSegment 键控的 `ConcurrentHashMap`（原实现是跨用户泄漏点） | ★2026-10-03 收口。定向 95/95、完整无排除回归 **824/824 BUILD SUCCESS**（基线 805→+19，`t2-full-regression.log`）；10 个生产文件变更 + 3 新测试类（ScopeIsolation 7 用例/AuditScope 9 用例/EngineScope 3 用例）+ 7 既有测试适配；收口报告 `docs/tests/observability/openJiuwen七仓AI业务可观测整合-第二包收口验证报告-1003.md`。遗留：`InsightSnapshotCache.PERMISSION_SCOPE_ALL` 常量已无生产消费方，留待 Task 5/6 清理 |
| **OJD-57** | B1 Task 3（R05/R08 会话读写 + L9 兼容入口 + L3 深链）施工记录。**行为级 RED 实证两缺陷**：① 同 event 并发投递抛 `DataIntegrityViolationException`（UK_SESSION_INBOX_PRODUCER_EVENT）表现为 500（B1-L9-03）；② 列表/详情按裸 sessionId 汇总 token/agents，跨系统/跨 producer 撞裸 id 串扰（B1-R05：A 的 10 与 B 的 999 并单行）。**GREEN 期自纠 2 处**：① AMBIGUOUS 409 封套——`ApiResponse.code` 为 int 而 §N.7.1 契约要求字符串 code `AMBIGUOUS_SESSION_ID`，首版误用 `new ApiResponse<>(409,...)` 得 `$.code=409`，裁决改通用 Map 封套 `{code,message,data}`（其余分支维持 ApiResponse）；② 并发测试夹具撞库——`NOT_SUPPORTED` 切片类内用例共享库状态不回滚，测试 2 复用测试 1 的 (producer,session,seq) 键致双 SEQUENCE_CONFLICT，改为用例间独立 session 键 | 实现：IngestService 改 `TransactionTemplate` + 事务外 `classifyIntegrityRace`（DUPLICATE/SEQUENCE_CONFLICT/重抛，不伪装成功）；`LegacySessionBridgeService` 前置校验链（400 身份材料/400 未登记/409 归属冲突/403 越权审计零写）；`SessionEventHttpResponses` 两入口共用 202/200/400/409/422 映射；SessionService 全读路径复合身份（token/agents/详情兜底/spans 汇总）+ `resolveSessionForRead` 三态 + `canonicalSessionUrl` 全量编码；删 `upsertSession` 第二投影与 `findSessionDetailForRead`（newest-wins 静默择中随之移除） | ★2026-10-03 收口。RED 24 红取证（`t3-red-run1.log`）；定向 69/69；完整无排除回归 **857/857 BUILD SUCCESS**（基线 824→+33，surefire `target-20261003-135318`，166 XML）；8 生产文件 + 5 新测试类 33 例 + 既有适配；收口报告 `docs/tests/observability/openJiuwen七仓AI业务可观测整合-第三包收口验证报告-1003.md`。遗留 4 项：大候选分页参数（天然有界，Task 5 按前端需求补）、@DataJpaTest 共享上下文跨类串扰（已规避待查根因）、producer=NULL 历史行（Task 4 迁移）、restoreSessionId SPA 消费（Task 5） |
| **OJD-58** | B1 Task 4（R06/R07/R09/R10 迁移·可靠重放·来源）施工记录。RED 行为级实证：probe 旧判据（索引名存在性）不校验复合唯一索引实际列集合；outbox INSERT 依赖 DB DEFAULT 而非调用方可信 systemKey（默认 Demo）；registrar 无 producer→system 登记（映射缺失即裸 id 无处归属）；ingest 原值/投影 trim 不一致（空白变体成新行）。**GREEN 期发现生产级隐患**：H2 2.3.232 的 DDL（含 `CREATE TABLE AS SELECT`）在事务连接上执行会隐式 COMMIT 当前事务——备份 DDL 走事务绑定连接会破坏 @DataJpaTest 回滚隔离（4 例连锁假红），生产中迁移在调用方事务内被调用时会悄悄提交调用方未提交数据。夹具自纠 2 处：① duplicatedCompositeIdentitiesStillFailFast 直接插重复三元组被 uk_sessions_identity 挡在夹具层，改 DROP INDEX 模拟半应用状态；② 摸底期自造 CONFLICTING_SOURCE_CONFIG 判据违背事实戳权威（§N.1.2 条 3），改写 rebuildFollowsTheFactStamp 正例；先 rebuild 后删壳致 removedLegacyShells=0，改先删壳计数再 rebuild | 实现：`SessionIdentityMigration` 完整状态机（session-identity-v1 与 scope 的 system-scope-v1 不同 key）——备份拆专用连接 DDL（建空表 WHERE 1=0）+ 空表时 DML INSERT SELECT 快照（保首照且不隐式提交）、冻结事实集+sourceConfigHash、unknown 壳按事实证据裁决（空→NO_RELIABLE_PROVENANCE 隔离/同 producer 多 system→AMBIGUOUS_IDENTITY 隔离/唯一归属→先删壳计数再按事实戳 rebuild）、隔离入 obs_migration_isolation（非空→FAILED 可重跑）、COMPLETED 短路幂等；Materializer.removeStaleUnknownShellIfAny（无自身 facts 的壳清、有 facts 的真 unknown 保留）；Probe 新判据 tripleDuplicates/unadjudicatedUnknownRows/uniqueIndexCoversIdentity（INDEX_COLUMNS 实际列集合）；Publisher SPI 携带可信 systemKey+INSERT 显式写列+validateSystemKey；Registrar 登记 mobile-ai-bank-agent→mbank-demo 缺则加/冲突拒绝/不猜 service.name；SessionIdentity.of+Ingest 入口 canonical trim 统一三表 | ★2026-10-03 收口。RED 37 run/10F/13E（`t4-red-run1.log`）；GREEN 4 轮迭代定位 DDL 隐式提交根因（单类/单方法隔离→surefire 顺序取证→H2DdlTxProbe 独立程序确证→专用连接修复）；定向 7 类 38/38（`t4-green-run4-targeted.log`）；完整无排除回归 **876/876 BUILD SUCCESS**（基线 857→+19：新增 2 类 +11、既有 5 类净增 +8，surefire `target-20261003-144834`，168 XML）；13 生产文件（3 新建）+2 新测试类+5 既有适配；收口报告 `docs/tests/observability/openJiuwen七仓AI业务可观测整合-第四包收口验证报告-1003.md`。遗留 4 项：多系统查询代码级硬门待裁决（当前仅 probe 启动阻断）、迁移/回滚运行方法与运维说明未产出（H2 与 MySQL 证据分开，MySQL 演练未做）、producer=NULL 字面行实体回填、迁移触发方式（CLI/端点）未接 |
| **OJD-59** | Task6 开工时没有可复跑的干净库入口：Vite 代理写死 9090，AUTH-E2E-003/004/010 串在一条 serial 里并用「管理组不存在」否定已授权的展示配置。旧库迁移演练仍属于 Task4 尾项，本包不另起一套以免和正在进行的补正抢同一库 | 权限脚本拆成独立用例并改固定菜单白名单；新增 e2e-system-scope 覆盖 L8/L9 与零授权壳。Vite 仅在设置 OBS_UI_PORT / OBS_API_PROXY_TARGET 时换端口，默认仍 8765/9090。运行脚本 scripts/observability/run-b1-task6.ps1 使用绝对路径空 H2。旧库恢复与 MySQL 仍标 NOT_RUN，不代签 | 2026-10-04 用例与脚本已落地，真实浏览器结果待凭据进程跑完后回填，未签收 |

## N. B1 施工级详设：复合会话身份与系统级授权（2026-09-30 补）

> OJD-60当前限定整改结果以N.12为准：本段与下一段“尚未越权复现/未签收”是发现时历史。精确开发设计及测试子检查见`docs/plans/jiuwen-resume-20261004/feedback-write-design.md`。控制台会话评价保原角色但按事务内当前授权与三元组写；不再修改业务endTime。回答级旧表只保既有Demo展示凭据兼容，拒非Demo/碰撞，不称作生产身份；失败/禁用/晚到响应已纳入HTTP/组件/实际浏览器验证。跨系统回答与外部生产门没有随之签收。

> 1004新增OJD-60（本期必须整改，不是延期豁免）：回放满意度另有兼容写路径，`SessionDetailModal`以裸sid缓存评价状态、请求不带完整身份、失败仍标已提交；`SessionViewerPage`传false且Modal未消费satisfactionDisabled。受保护的`POST /api/v1/ai/satisfaction`有OBS_SESSION_READ功能权限和CSRF，但Controller未做数据scope，Service仍findBySessionId。这是源码确认的未闭写边界，尚未做真实越权写复现，不能宣称已有合并写安全证据。移动端反馈独立兼容入口不得直接改成管理端登录；下一施工包先梳理两条入口与可信来源，保留既定角色、不新增推断归属，受保护控制台按完整身份＋当前授权解析，未知/他域同形404，歧义409且零写；public/mobile入口按可信演示身份或其既有验证材料受控绑定，不能信任payload自报systemKey扩权。前端状态改三元组key、真实成功才标已提交，禁用提示须实际生效。补授权内同sid/P/Q、仅他域唯一sid、无授权、撤权、失败提示和legacy Demo正例，HTTP/DB零变更取证后再签。方案权威与测试件同步00；正式94/135/SP8不增号。

> 触发原因：`71 §9` 的 L-2/L-5 与 `72 §C2/§F3/§F4` 只写了"要什么"，没写"怎么改"。本轮对撞代码实测确认**两处都未实现**，因此 `OJ-IDENT-01/02/05/06`、`OJ-LOG-01`、G-T0/G-QUERY 与 `71 §11` OJ-V2 现在都无法签收。本节把改造单元定到可施工粒度；**实施仍需主人单独授权（生产代码变更）**。

### N.0 实测缺口（判据出处，不接受凭记忆引用）

**会话侧**

- `schema.sql:134` 仍是 `CREATE UNIQUE INDEX IF NOT EXISTS idx_sessions_sid ON sessions(session_id)`；`schema.sql:781` 只 `ALTER TABLE` 加了 `system_key` 列，既没进唯一键也没删旧索引。
- `model/Session.java:16-19` 实体上的唯一索引同样只按 `sessionId`，且类里没有 `systemKey` 字段；`model/SessionTurn.java:35-86` 未映射 `system_key`。
- `session/SessionEventIngestService.java:127` 已经解析出 `systemKey`，却在 `:143` 调 `materializer.rebuild(request.sessionId())` 时把它丢掉 ⇒ 身份在投影边界消失。
- `session/SessionMaterializer.java:43,44,49,137`、`repository/SessionRepository.java:25,30` 与 `:35-114` 全部 `@Query`、`service/SessionService.java:93,146,179`、`controller/SessionController.java:40,61` 均无 system/producer 维度；`session/SessionFactEventRepository.java:15` 读的是 producer 无关的裸 `session_id`（而事实行本身是 producer 作用域，见 `schema.sql:369-370`）。
- 无任何"两系统同 session_id"的测试夹具；`session/SessionSchemaContractTest.java:22-77` 只断言 `tool_calls` 索引与建表。

**授权侧**

- `model/AuthUser.java:40-90` 只有功能权限与锁定字段；`security/PermissionCodes.java:17-40` 的 24 个码全是功能码；`SecurityBootstrapInitializer.builtInRoleDefinitions()` 是功能码的并集。`AuthRole.system_role`（`:49-50`）语义是"内置角色"，**不是**数据范围，属命名陷阱。
- `controller/LogQueryController.java:42-51` 连 `systemKey` 参数都没有；`service/LogQueryService.java:70-97` 谓词不含 `system_key` ⇒ 日志查询当前**无条件跨全部系统**。
- `controller/MetricsQueryController.java:180-185` 只校验"是否已登记系统"，不校验"该账号能否看"，且未传即跳过过滤 = 全系统（直接违反 R-41）；`controller/MetricRejectionController.java:39-41` 同样 null 走全系统且无方法级鉴权。
- `repository/SpanRepository.java` 的 18 个 `@Query` 中过滤 `system_key` 的为 **0** 个；`security/` 下测试对 `systemKey/system_key` **0 命中**（无一条跨系统隔离断言）。

### N.0-bis 施工授权后的实况复核（★2026-09-30，纠正本节与盘上不符的 9 处）

主人已授权施工。本节是 **0930 开工前历史缺口**，当时的 9 处更正保留；**1003 后续进度与裁决以 §N.5–N.9 为准**，不据此重复施工或签收。

1. **`session_turns.system_key` 已存在**：`schema.sql:782` 与 `:781` 同批 `ALTER TABLE ... ADD COLUMN IF NOT EXISTS system_key VARCHAR(64) NOT NULL DEFAULT 'mbank-demo'` ⇒ N.1.1 对 `system_key` 是**半完成态**，本轮真正缺的只有 `producer` 列与唯一键换血；实体侧 `model/SessionTurn.java:31-87` 仍未映射该列（`@DataJpaTest` 走 `ddl-auto=create-drop` 按实体建表、`application.yml:33-36 sql.init.mode=never` ⇒ **实体不补字段，测试侧连列都不存在**）。
2. **`session_turns` 还有一个本节未登记的唯一约束**：`model/SessionTurn.java:22-24` 的 `uk_turns_session_turn(session_id, turn_id)` 是**裸 sessionId 唯一键**，N.1.1 只给了索引形态、没给它的 DROP/重建 ⇒ 必须一并改为 `(system_key, producer, session_id, turn_id)`，否则跨系统同名 turn 仍被判重。
3. **`InsightController` 不存在**。实际入口为 `AIInsightsController`、`InsightsEngineController`、`InsightSnapshotController`。原“先补落库字段再谈过滤”**作废**：`InsightSnapshot` 是内存 record，不是表；先收口授权链，再补 record/cache/response 范围，审计存储另核。见 §H1、§N.6 B1-R03。
4. **404 需要动响应封装，且此前未登记为工作项**：`dto/ApiResponse.java:13,37` 的 `code` 只是响应体字段，除 `MetricsQueryController.java:81-82`（`ResponseEntity.status(GONE)`）外**所有查询控制器 HTTP 恒 200** ⇒ QRY-10 断言"HTTP 404 而非 403"必须先给详情类端点换成 `ResponseEntity` 状态映射。另 `TraceQueryService.java:259-261` 对未知 traceId **返回空 VO**（`TraceDetailVO(traceId, [], 0, "unknown")`）、`TraceQueryController.java:104-106` 把一切异常压成 500 ⇒ "无权/不存在/内部错误"三者今天不可区分，必须拆开（否则违反 I-10 的可归因）。
5. **审计 details 有白名单，越权原因会被静默丢弃**：`security/SecurityAuditService.java:42-45 DETAIL_KEYS` 的 13 个键**不含** `systemKey`/`deniedSystemKey`/`reason`，非白名单键走 `:147-151` "warn 后丢弃"；现写入点 `security/JsonAccessDeniedHandler.java:57-58` 的 details 恒为 `Map.of()` ⇒ N.2.3 的前置动作是**先扩 DETAIL_KEYS**，否则"被拒 systemKey 可归因"写进代码也不落库。
6. **N.1.2 的 fail-fast 目前无处安放**：建表由 `config/SchemaInitializer.java:31-48` 手工执行，`:50-57` 对异常 **catch 后只 warn（fail-open）**，`@SpringBootTest` 侧还叠加 `sql.init.mode=never` ⇒ 撞号或建索引失败在启动与测试里都不会变红。结论：**撞号探测不能挂在 SchemaInitializer 上**，改为独立的启动前置组件（缺前提即抛 `IllegalStateException` 阻断，不静默）并配条件装配测试。
7. **收敛面漏了一个仓储**：N.1.3 点名的 `SatisfactionService.java:327`、`TraceQueryService.java:390`、`InsightsEngineService.java:174` 三处调的其实是 `repository/SessionTurnRepository.findBySessionIdOrderByTurnNumberAsc`（该仓储 `:19,24,31,37,41` 全部按裸 `sessionId`，含 `@Modifying deleteBySessionId`）⇒ 与 N.0 第 2 条合并：**`SessionTurnRepository` 与 `SessionRepository` 同批改签名**。
8. **既有夹具会让"单系统默认授权集合"立刻变红**：`LogQueryServiceFilterTest.java:96` 与 `SpanRepositoryOpenJiuwenBusinessQueryTest.java:49` 写入的 `systemKey` 是 `openjiuwen`/`openjiuwen-java`，而存量数据的目录默认值是 `mbank-demo` ⇒ 一旦授权集合按账号生效且不含这些键，`LogQueryServiceFilterTest` 的 `:44,:71,:87` 三条计数断言全红。处理方案：**测试夹具显式声明其授权集合**（slice 测试注入 `SystemScopeService` 替身或补建 scope 行），不得为了让测试绿而放宽服务端默认拒绝。
9. **N.3 的"同批"其实是编译期强制顺序**：`SessionRepository` 的 6 个 `@Query` 是 JPQL 引用实体属性，而 `Session` 实体无 `systemKey` ⇒ **先实体 + DDL（N.1）后谓词交集（N.2）**，不是并列关系。实施顺序固定为：身份对象 → DDL 契约测试 → 投影边界传身份 → scope 解析服务 → 列表类交集与 `applied_systems` → 详情类对象级授权与 404 → 审计可归因 → 灰度开关。

### N.1 复合会话身份

**N.1.1 DDL（H2 与 MySQL 双方言，按本仓既有"ALTER + 幂等"风格，不引入 Flyway）**

```sql
-- 1) 补列（幂等）
ALTER TABLE sessions      ADD COLUMN IF NOT EXISTS producer VARCHAR(64);
ALTER TABLE session_turns ADD COLUMN IF NOT EXISTS producer VARCHAR(64);

-- 2) 先回填（见 N.1.2），再动唯一键

-- 3) 唯一键换血：旧索引必须先删，否则同 session_id 跨系统仍被判重
DROP INDEX IF EXISTS idx_sessions_sid;
CREATE UNIQUE INDEX IF NOT EXISTS uk_sessions_identity ON sessions(system_key, producer, session_id);
CREATE INDEX        IF NOT EXISTS idx_sessions_lookup  ON sessions(session_id);  -- 兼容旧查询热点，非唯一
```

同一身份形态适用于session_turns。上版“materializer仍裸删、outbox无system_key列”属0930前历史：当前materializer主路径已按身份重建，outbox列已加但 `JdbcReliableFactPublisher` INSERT仍省略，不能视为写入已闭合。详见N.6 R05/R09。唯一键口径与metric_fact已有的(system_key,fingerprint)一致，不另起第三套。

**N.1.2 存量处置与前置检查（fail-fast，不许边跑边猜）**

1. 影子备份 `sessions / session_turns / session_fact_events / reliable_fact_outbox` 的行数与 `MAX(id)`；
2. **原“裸 session_id 跨系统重复即阻断”为历史作废判据**。新合同允许跨系统同 ID、同系统不同 producer 同 ID；按完整三元组检查重复、空身份与未完成迁移。旧行 producer=`unknown` 必须与事实事件、outbox、可信来源配置核对，不能因默认值存在就认定迁移完成。
3. 迁移前冻结写入并备份；记录稳定事实事件集合、行数、可用的 MAX(id)、schema/索引、来源配置 hash。唯一归属可从可靠事件重建时，在事务中重建对应投影并处理其旧 unknown 行；多个合法 producer 各自重建，不能塌成一个。无可靠出处或歧义旧行进入隔离清单，先人工裁决，不自动指定 Demo。禁止无条件 UPDATE 全表 producer，也禁止把 quarantine 行当有效业务事实。
4. 新增一次性 `obs_migration_state`：`migration_key` 主键、`batch_id`、`cutoff_user_id`、`state`、`started_at`、`completed_at`、`evidence_ref`（受控相对路径），按 `PREPARED→RUNNING→COMPLETED` 留痕；失败记 `FAILED`。用户播种和身份迁移使用不同 migration_key；未完成只允许迁移/运维模式，不开放多系统查询。旧账号资格按首次冻结的 ID 清单/截止值确定，不能每次重启重新扫描当前零 scope 用户。
5. 完成检查验证复合唯一约束的**实际列集合**、事实/投影守恒、无未裁归属、重复执行无新增、追加事件不保留 unknown 旧投影；合法碰撞数据必须能重启。`MigrationIntegrityProbe` 独立于 fail-open SchemaInitializer，但不能再将合法裸 ID 重复报错。H2 实跑与 MySQL 方言/升级证据分别记账，不能互相代签。
6. 探测 SQL、备份/重建/隔离计数、迁移状态、重启与回滚演练写进证据目录，作为 OJ-IDENT 与 TC-STO/TC-SYS 前置；空库建表两遍不是旧库升级验收。

**N.1.3 代码单元（一个身份对象，禁止各处再拼字符串）**

- 新增 `SessionIdentity(system_key, producer, session_id)`；`SessionMaterializer.rebuild` 改收该对象；
- `SessionRepository` 每个查询补 `systemKey`（必要时 `producer`）参数并在 `@Query` 里落谓词；`SessionService.java:93,146,179`、`SatisfactionService.java:135,176,327`、`TraceQueryService.java:237,311,390`、`InsightsEngineService.java:174` 随签名收敛；
- `SessionEventIngestService.java:143` 把 `:127` 已解析的身份传下去；
- `SessionController.java:40,61` 增加 `systemKey`（可空，语义按 R-41）并在响应里回显复合身份；前端 deep link 带三元组；旧链接唯一命中才 302，多命中返回 409 候选（`OJ-IDENT-05/06`）。

**N.1.4 灰度与回滚（v1.18 覆盖历史双读条款）**：原“旧键兜底、旧索引保留 30 天、只回退读路径”作废。当前 `observability.session.composite-identity.enabled` 仅决定启动探针 WARN/抛错，**不是读写灰度开关**；整改后保持此键用于严格启动校验，交付多系统环境必须 true，false 只允许隔离诊断环境且不得签收。业务读写和授权不随该键放宽。

- 顺序：备份/冻结→迁移资格与归属裁决→重建/约束→独立探针→小流量真实 source→对账→扩流；人类读路径始终授权交集。旧链接只进入授权内唯一解析器，不直接裸读。
- 删的是裸 session 唯一约束；保留的是**非唯一 lookup 索引、影子备份及旧链接解析器**，不能同时声称保留裸唯一键并允许撞号。备份保留期限由运维审批，30 天仅为历史建议而非可无条件恢复的窗口。
- 故障优先停有问题的 adapter/写入、转只读或 `DEGRADED`，仍用复合身份查询；生产配置不得回滚为无授权读。一旦接收多个复合身份共用裸 ID 的数据，旧二进制/旧唯一约束不兼容，**禁止直接回滚**；仅可在隔离副本恢复备份并核对迁移后新增事件，或发布前向修复。每步记录操作者、开关、检查点和恢复条件，不删除权威历史。

**N.1.5 验收判据**：`OJ-IDENT-01`（两系统同 session 的会话/turn/回放零串扰，正例与反例都要留落库行号与 API 响应）、`OJ-IDENT-02/03/05/06`、`TC-SYS-02/03/04`、`TC-QRY` 会话侧、G-QUERY 硬门；逐 ID 写进 `验收账本-oj.md`。

### N.2 系统级授权（与功能权限是两维，缺一不可）

**N.2.1 存储与解析**：现已选 `obs_user_system_scope(user_id, system_key, granted_by, created_at)` 为唯一真值；原角色/用户“二选一”已完成选型，不新增 role scope。`SystemScopeService`：仅 SUPER_ADMIN 取登记目录全集，其余取授权行与目录交集（不是所有 ADMIN 都全给）；集合为空时列表/聚合真实 HTTP 403 + ACCESS_DENIED，详情仍同形 404。无授权、撤销、重启均不得自动扩授；一次性旧账号迁移见 N.1.2，不以哨兵行代替资格截止点。

**N.2.2 交集落点**：所有查询 predicate 必须与授权集合取交集，客户端只能收窄。列表/聚合显式越权真实 403，空参数为授权全集并回显 `applied_systems`；单系统行保留 `system_key`。详情/深链按**授权内复合身份**读取，无权/不存在同形 404，真实拒绝原因仅入审计。原“6 controller + 5 service + 4 repository”只是首批触点，不是完整闭环清单；`InsightController` 名称作废。辅助 IO/汇总、缓存、旧接口、洞察三个入口、时钟拒收、告警等完整调用链按 §N.6 逐项闭合，不能只改主 SELECT。跨系统聚合归属约束见 N.6 B1-R11。

**N.2.3 审计与角色**：越权尝试落 `ACCESS_DENIED`（actor + 被拒 systemKey + 服务端 request_id + 客户端身份），与 `41 §11`、`42 §10` 同构；AUDITOR 只读；权限码真值仍以 `PermissionCodes.java` 与 `41 §6.2` 为准（`00 §1`）。

**N.2.4 兼容性论证**：存量单系统 Demo 不受损——授权集合恰好只含 `mbank-demo`，列表类空值取该集合（即该系统）、详情类按对象自身 `system_key` 判定，逐条结果不变（`T0-2` 对账硬门）。这是 `00` R-41 二分口径在单系统下的等价形态，**既不靠"绕过授权返回库内所有系统"、也不靠服务端"默认系统"兜底**；`55 §6`（API 与前端影响）与 `55 §8`（兼容性与回滚）已按此改写并给两版旧措辞加失效标记。⚠️ 指针更正：`00` R-41 首版与本节原版把 `55` 的落点写成"§5.3 / §5"，实测 §5 是数据模型变更清单、§5.3 是 `upstream_system_code`，与空值语义无关（`55 §11` D-10 记录）。

**N.2.5 验收判据**：`OJ-LOG-01`（跨系统日志）、`OJ-SEC` 组跨五 API 越权负例、`OJ-IDENT-02`、`71 §11` OJ-V2/OJ-V8、G1/G2 门禁；`TC-SYS` 全组与 `TC-QRY`。★0930 补：二分新增的两条判据——**列表/聚合类跨系统结果必须逐行带 `system_key` 且响应回显 `applied_systems`**、**详情/深链类越权必须 404 而非 403 且审计记真实原因**——现有 T0/OJ 用例集里**没有对应 ID**，补用例会动 T0 的 133 基数 ⇒ **★0930 二批已闭合**：主人批准补用例，新增 T0 的 **QRY-09**（列表类 `applied_systems` 回显）与 **QRY-10**（详情类越权 404），T0 基数 133 → **135**（P0 82 → 84），`55 §11` D-10 与 `00 §6` 同步收口。

### N.3 顺序与门禁（防返工）

1. N.1 与 N.2 **必须同批**：predicate 交集与复合身份共用一次签名改造，拆开必然返工；
2. 二者未闭环前不得签收 `OJ-IDENT-01/02/05/06`、`OJ-LOG-01`、G-T0/G-QUERY，也不得声称"多系统并存已验收"；
3. 完成口径：逐 ID 在账本留"命令 + exit code + 报告或 target 路径 + DB/API 证据"；组件级全量绿灯（652/652、672/672 一类）**不得替代**逐案签收；
4. 本批只补文档，未改任何生产代码（**★失效：2026-09-30 主人已授权施工，生产代码改动见下面 §N.4**）；`Python L-c 会话别名`（`jiuwenclaw.session.id`、`gen_ai.conversation.id`）是否在 `openjiuwen-v1.yaml` 治理清单内，属 N.1 同批要一并核的输入（本轮实测：我方 profile 覆盖官方 semconv 62/62，但 L-c 的这两个键未登记）。

---

### N.4 历史施工进展与未完项（★2026-09-30 首批；当前进度以 N.8 为准）

**已完成**

- **复合身份写路径**：`SessionIdentity(system_key, producer, session_id)`（未登记 systemKey 落 `UNKNOWN`，不猜系统，I-1）；DDL 换成 `uk_sessions_identity` 与 `uk_turns_session_identity`、两表补 `producer`、`reliable_fact_outbox` 补 `system_key`，`schema.sql` 连跑两次的幂等由测试守住；`SessionMaterializer.rebuild` 改收身份对象，事实读取与轮次删除都按三元组作用域。测试：`SessionIdentityTest` 5/5、`SessionIdentitySchemaTest` 3/3、`SessionIdentityIsolationTest` 2/2（红的时候确实看到"两个 producer 塌成一行"）。
- **scope 真值与服务**：新表 `obs_user_system_scope(user_id, system_key)` + `ObsUserSystemScope` + `UserSystemScopeRepository` + `SystemScopeService.visibleSystemKeys(AuthUser 或 CurrentUserPrincipal)`，SUPER_ADMIN 取目录全集、其余取授权行∩目录、**无授权行=什么都不给**。测试 6/6。
- **日志查询接服务端 scope**：`LogQueryService.queryLogs(..., SystemQueryScope)` 落 `system_key IN (授权集合)` 谓词，空授权短路返回（不查库、不伪装），显式越权抛 `AccessDeniedException`，控制器把该异常原样抛出以保住 403 与审计；响应新增 `applied_systems`，`LogEntryVO` 新增 `systemKey`。测试 5/5，**并做变异验证**：把 scope 谓词摘掉后"显式 key 收窄"和"部分授权不得泄漏"两条确实转红（说明用例不是摆设）。

**未完项（门禁因此仍是开的，不得签收）**

1. Trace / 会话 / 指标 / 拒收 / 洞察 五条读路径未接 scope：`SpanRepository` 18 个 `@Query` 仍 0 过滤 `system_key`、`MetricsQueryController:180-186` 未传即全系统、`MetricRejectionController` 仍无方法级鉴权、洞察三个控制器与 `InsightSnapshot` 连 system 字段都没有。
2. **详情/深链的对象级授权与真实 HTTP 404 未做** ⇒ `TC-QRY-10` 与 `OJ-IDENT-05/06` 仍 `NOT_RUN`。前置是响应封装改造（`ApiResponse` 让 HTTP 恒 200），且 `TraceQueryService:259-261` 对未知 traceId 返回空 VO、无法与"无权"区分。
3. **审计可归因未做**：`SecurityAuditService.DETAIL_KEYS` 不含 `systemKey`/`reason`，越权原因会被白名单静默丢弃 ⇒ `OJ-LOG-01` 只有在 1/2/3 闭环并补鉴权 API 级用例后才能签收。
4. `SessionRepository` 的 6 个 `@Query` 仍按裸 `sessionId`（列表与统计读路径），`SessionController` 未加 `systemKey` 与复合身份回显 ⇒ 写路径已隔离、**读路径未隔离**。
5. §N.1.2 的撞号 fail-fast 探测组件未建；灰度开关 `observability.session.composite-identity.enabled` 未落 `application.yml`（现行为=直接按新身份写，回滚需按 N.1.4 走）。
6. **内置账号没有 scope 行**（★0930 已闭合，见下面 N.4-bis）：`SecurityBootstrapInitializer` 尚未为 OPERATOR/VIEWER/AUDITOR 播 `obs_user_system_scope` ⇒ 升级后除 SUPER_ADMIN 外**谁都查不到数据**。这是默认拒绝的预期后果，但上线前必须补迁移，否则等于自断可观测面。

**N.4-bis L-6 已闭合（★2026-09-30，同样先见红再转绿）**

新增 `security/SystemScopeBootstrap`（`ApplicationReadyEvent` 触发，`seedExistingAccounts()` 可单独调用）：

- **只给"升级前就存在"的启用账号播种**，每个已登记系统一行，`granted_by = bootstrap`；SUPER_ADMIN 跳过（走目录全集绕过）。
- 每个被播过的账号写一条 **`system_key = '*'` 哨兵行**表示"已经过播种"。哨兵不是登记系统，`SystemScopeService` 与目录取交集时天然把它滤掉 ⇒ 服务层规则"无授权行=什么都不给"**不必开口子**，也没有第二套真值。
- 因此**管理员刻意清空某账号的授权行后，重启不会被自动补回**（哨兵还在 ⇒ 视为"已策划过"）；要重新授权必须显式写行。
- **默认拒绝的代价要说清**：升级后**新建**的账号一律无任何行 ⇒ 什么都看不到，直到有人显式授权。这是 R-41/I-10 想要的方向，但界面上还没有授权入口 ⇒ 遗留 **L-6b**：`UserAdminService` 建号流程与观测台需要一个"授予可见系统"的写路径（含审计），否则新账号在 UI 上是"空的"，容易被误判成数据缺失。
- 另一个小口子 **L-6c**：`obs_user_system_scope` 未纳入 `SecurityBootstrapInitializer.SECURITY_TABLES` 的模式校验，若该表缺失，失败发生在 `ApplicationReadyEvent` 的原始 SQL 错误上，而不是既有的清晰校验消息。本批未改（改它要同步 `SecurityBootstrapInitializerTest` 与 `SecuritySchemaIntegrationTest` 的清单断言，属另一次签名收敛）。
- 测试：`SystemScopeBootstrapTest` 4 条（播种生效、可重复不重复插行、清空后不复活、哨兵不被当系统），先见红 4 条 `UnsupportedOperationException` 再转绿；夹具第一版把未持久化的 `AuthRole` 塞进多对多，触发 `TransientObjectException`，属测试侧错误已修。
- **L-6d（同日自查发现，尚未解决）**：播种的可读集合来自 `SystemScopeService` 与 `SystemDirectory` 的交集，而 `obs_system` **没有任何种子数据**（`grep -c "INSERT INTO obs_system" schema.sql` = 0，登记系统只能走管理端 API）。⇒ 在全新演示库里目录为空，播种给不出任何有效授权行，非管理员账号**仍然什么都看不到**，L-6 的"自断可观测"只算了一半闭合。修法二选一，需主人定：① 引导期把演示系统登记进 `obs_system`（与 §3 演示数据播种同处）；② 播种改为按"数据里真实出现过的 system_key"取集合并仍受目录约束。人工复核路径（报告 §5 第 2 步先手工登记两个系统）此刻仍是有效的临时口径。

**L-6d 已闭合（方案①，2026-09-30 主人指定）**：新增 `ingest/DemoSystemRegistrar`，在 `ApplicationReadyEvent` 且 **`@Order(100)` 早于 scope 播种**（播种方刻意为最低优先级）登记演示系统 `mbank-demo`（`display_name=手机银行演示系统`、`status=ACTIVE`、`mapping_profile=legacy-default-v1`、`resource_service_names=[]`、`deployment_environment=demo`）。三条边界：① **只在全新库登记**——`existsById` 命中即返回 0，运维改过名或换过 profile 一律不覆盖（有专门用例守住）；② `resource_service_names` 写空 JSON 数组而不是编造服务名，因为演示侧的服务名规则尚无权威出处，宁缺不造；③ **不登记 producer 映射**（`obs_system_producer`）——producer→system 的归属要按 §3 演示数据的真实 producer 语义定，留作 L-6e，避免我这边猜一个映射把 `SystemResolver` 的判定链写歪。

**副作用（必须让主人知道）**：目录一旦有 `mbank-demo`，`isKnownSystemKey` 由 false 转 true，`MetricsQueryController:180-186` 那条「已登记才 `withSystemKey`」的分支**从跳过过滤变成真的过滤**。这是方向正确的收紧，但它会让既有指标侧测试与演示查询暴露出来——因此本批改完后压的是**全量回归**而不是增量。

**遗留新增**：L-6e（演示 producer 的归属映射与播种后的授权口径，需在真实演示数据上确认）；以及"注册 + 播种"的**联合** `@SpringBootTest` 级断言仍缺（目前由两侧各自的测试组成传递性覆盖，注册测试证明目录非空、播种测试证明非空目录下授权可解析）。

## N.5 1003 遗留裁决（现行；保留历史但禁止照旧施工）

| 项 | 判断与本期方法 | 证据/完成条件 |
|---|---|---|
| L-3 | **409 并附授权内候选，不是 409 或候选二选一**；原 N.1.3 已定，不再标“待裁决”。旧 sessionId 唯一授权命中才兼容跳转，多命中不得择新 | N.7；OJ-IDENT-05/06；未实现，非已闭合 |
| L-8 | **明确缺能力**：平台前端无系统维度消费。复用原页面，增加共享范围、请求传递、行归属和身份深链；不另建 Jiuwen 专用页面 | N.7；五页面与洞察浏览器证据；不能只修后端 |
| L-9 余量 | **本期 P1 必修**：平台 `SessionService.upsertSession` 裸 id 写入，可能覆盖另一系统或多命中 500；读路径主 turn 修过不代表写路径完成 | N.6 R05；可信机器身份→复合 upsert；重复/并发/重启无串扰 |
| L-10 | 本期必做：先改已知错误组断言及viewer主体取证，再跑平台干净库菜单/路由/API；实缺陷按N.10.3同批修，不直接延期；不据adminPage快照认定VIEWER泄漏 | N.10.3与主计划0A C10；本轮仅明确施工，未跑浏览器 |
| L-6e | 不猜来源原则正确，已找到**真实源码来源** `mobile-ai-bank-agent`；不是要求用户提供所有信息，也不是已有实际投递证明 | 下文来源链；登记映射冲突拒绝、真实请求/outbox/ingest/查询对账后闭合 |
| L-1 洞察 | 补范围正确，但**“先改 InsightSnapshot 表”不适用**。先贯穿人类授权，再补内存 record/缓存/回读/审计范围 | H1、N.6 R03；不能靠新增一个 system 字段宣称安全 |

**L-6e 来源链（静态核实，不虚构运行证据）**：本仓 `src/main/java/com/mobileagent/app/controller/BankController.java` 的业务应答回调调用 `SessionBridge.reportSession`；`src/main/java/com/mobileagent/app/observability/SessionBridge.java` 调 `SessionEvent.create`；`src/main/java/com/mobileagent/app/observability/session/SessionEvent.java` 的 `DEFAULT_PRODUCER="mobile-ai-bank-agent"` 被 create 直接写入；`SessionOutboxConfiguration` 装配本地事务 publisher 与 HTTP dispatcher。故本 Demo 源端登记目标可定为 **mobile-ai-bank-agent → mbank-demo**。下一批只在缺映射时登记，同 producer 已属其他系统时启动拒绝并要求裁决，运维已有映射不静默覆盖。不得推导 service.name，也不得把协议夹具 producer、Java/Python/Studio producer 全映射 Demo。历史 unknown 投影只有其可靠事件/来源证据相符才回填；真实请求发出的 producer、稳定 event ID、SENT/ACK、平台事实和授权查询仍须留证。

## N.6 完整调用链与 B1-Ra/Rb 施工包

**统一模型**：人类入口从 CurrentUserPrincipal 解析 `SystemQueryScope`，请求参数只收窄；未传 scope 的业务读方法不保留“默认机器全集”兜底。后台任务单列 machine API/调用者与可信来源，不从网页入口调用 machine 全集。任何辅助查询/缓存使用同一 scope；会话相关缓存键、join、删除与重建传 `SessionIdentity`。使用结构化对象而非简单分隔符拼键。外层拒绝必须保留真实 HTTP 与审计，不能被通用 catch 改成 HTTP 200 错误体。

| 包/优先级 | 已核实触点与施工方法 | RED→GREEN 与准出 |
|---|---|---|
| B1-R01 / P1 / Ra | `SystemScopeBootstrap` 每次启动给零行用户播种；改 N.1.2 一次性资格清单与 migration state。`UserAdminService` 新账号显式无授权状态，撤销审计保留目标与结果 | 升级旧账户、新建账户后重启、清空 scope 后重启、新登记系统均验证；后三者不得自动扩权 |
| B1-R02 / P1 / Ra | `TraceQueryService` 列表用户补全、详情 user/turn/IO/token，`SessionRepository/SessionTurnRepository` 及缓存均带授权与复合身份。Trace 缺可信 producer 时标缺关联，不借最近同 sid 补全 | A/B 同 sid、同系统 P/Q 同 sid，user/正文/token 各不相同；列表与详情只能读所属值；删辅助谓词必须见红 |
| B1-R03 / P1 / Ra | `AIInsightsController`、`InsightsEngineController`、`InsightSnapshotController` → evidence/snapshot/query → cache/tab/audit。为 `build/buildFresh/tab` 等现有方法新增显式 scope 参数；record 增 H1 元数据；`cacheKey` 使用排序去重的授权集合指纹、授权版本、版本/时间窗。`find(snapshotId)` 改 scope-aware；refresh 只失效当前 scope，cache diagnostics 不泄漏他域 keys/计数 | 零 scope 403；A/B 同窗并发不共用跨域快照；猜他域 snapshotId 404；撤权后旧 ID/缓存不得继续访问；七 Tab 共用同授权快照。HTTP 不再调用 machineSystemKeys/PERMISSION_SCOPE_ALL |
| B1-R04 / P1 / Ra | `MetricsQueryService.queryLlmLifecycle`、`SpanRepository` fallback；`MetricsQueryController` history/trend；SQL/Prometheus/derived query 的每个分子分母与缓存键贯穿 scope。旧表缺可信归属则不启用人类跨系统 fallback，返回缺源/升级提示 | A 正常、B 失败构造 REL-018；A 不能因 fallback 得 B 比率；history/trend、缓存命中与撤权都验证；不是只看主 MetricQueryPort |
| B1-R05 / P1 / Rb | `SessionService` stats/token/agent/详情 enrich、bare cache 与 `upsertSession` 同批收口。现行选型N.10.2：旧POST保人类诊断权限/CSRF，source登记+当前授权校验后仅转可靠事件→materializer，不保留投影upsert。机器events独立token，生产凭据绑定另门。历史“所有写入口可信机器凭据”“可保留upsert”两种泛化措辞作废，以N.10.2为准 | A 的 token 数为10、B为999，A 只能10；同系统双 producer；只有他域行时不能被覆写；两行不报500；重试/并发不重复 turn。新旧 Bridge 不并行双写投影 |
| B1-R06/R07 / P1 / Rb | `schema.sql` unknown 旧投影、`SessionMaterializer` 追加重建、`MigrationIntegrityProbe`；按 N.1.2 迁移资格/来源、重建与运行期合法碰撞分开 | 真实旧库快照→升级→追加→二次升级→重启；unknown 与真实 P 不重复留存；合法碰撞能启动、歧义归属不得假绿 |
| B1-R08 / P1 / Rb | `SessionController`、`findSessionDetailForRead`、列表 VO 和链接；实现 N.7，不再忽略 ambiguous 或返回最新 | 授权内0/1/多命中、A可见/B不可见、多producer、旧链接刷新与选择后返回均核验 |
| B1-R09 / P2 / Rb | `JdbcReliableFactPublisher` INSERT 与 SPI 明确可信 `system_key`，outbox retry/replay 不重新按新配置猜归属；有列但省略 INSERT 仍是未完成 | 构造非 Demo事实，检查落库、失败重试、重启、回放身份一致；UNKNOWN 不默认 Demo |
| B1-R10 / P2 / Rb | `SessionIdentity` trim 与事实持久化原值不一致；统一 ingest 规范化后**同一 canonical identity**写事实、sequence、outbox、projection/cache | 首尾空格/空值/alias冲突/重复事件均测试；canonical 值变化造成历史撞号须隔离，禁止直接合并两条既有不同身份 |
| B1-R11 / P2 / Ra+Rc | 零 scope 合同；QLT-011、RecordingRuleDerivedQuery 的 sum/ratio/REL-001 保留每系统序列；显式范围聚合见下文；`AdminSystemScopeController` 审计增加受控 systemKey/动作/结果 | 空 scope 403与审计；范围内无数据200 NO_DATA；撤权即失效；比率按分子分母重算，不能平均比率/分位数 |
| B1-R12 / P2 / Rc | 平台共享前端/API消费、L-10 正确主体重测、账本证据修订 | N.7/N.8；非空差异夹具、列表与详情同身份，菜单/路由/API 三层证据 |

**调用链闭合台账不能止于上表**：下一批先枚举 `observability/frontend/src/api/client.js` 与页面/hooks 的每个真实请求，记录入口路径、功能权限、人类/机器类型、scope 解析、底层 SQL/PromQL、fallback、enrich、cache、响应及测试。已明确要核的入口：LogQuery、TraceQuery、Session（含统计）、MetricsQuery（含 history/trend）、MetricRejection、ClockSkewRejectionSummary；三个洞察入口；Satisfaction、TokenCost、AgentPerformance、ToolStats、ConversionFunnel、Alert 的列表/事件/统计，以及 InvocationRecord、BusinessEvent、PromptVersion 等对象查询。Health、纯目录/配置是否全局仅凭数据合同认定，不能用“管理接口”替代审查；机器 ingest 与人类 query 授权域保持分离。每项必须归入已 scoped、纯配置无业务数据、仅 machine 内部、已禁用旧兼容入口之一，否则 G-QUERY 未过。

**聚合语义**：先保留现有逐系统查询/序列，不能丢 system 标签。若现有页面必须展示授权集合总览，汇总响应必须明确 `scope_kind=AUTHORIZED_SET`、`applied_systems`、窗口/样本/计算口径，不能伪造 `system_key=ALL` 或混入未知系统。跨系统总量/比率须具备可合并证据；分位数无原始分布/可合并直方图就不可算。是否新增“按系统 + 汇总”双输出 API/视图为**待确认产品增强**，本版不要求重建页面或新指标 ID；不影响先修泄漏和逐系统归属。

**第一包施工补充判据（1003，落实I-1/I-4/I-10/I-14，不新增正式ID）**：Trace的报文producer与已登记资源来源相互冲突时，不得借任一来源的会话事实补user/turn/IO/token；可信来源一致后才按三元组补全。Satisfaction低分会话详情同样不得按裸sid取turn。Token/Agent/Tool等活跃功能保留可靠scoped数据，不以整页禁用代替正确查询；只有input证据时保留已知input，缺output/total/cost的字段明确不可用，不伪造0。Tool与Skill不混用目录ID，旧Alert/BusinessEvent若缺可靠系统归属则业务查询显式UNAVAILABLE，不把全局旧数据或0当作授权结果。治理目录为WAITING时不得因旧fact仍在而给出业务值；STALE/source_states须保留，适配window遵循目录。授予、撤销及受控失败的scope审计均须有可归因目标/动作/结果。上述实现与验证状态见N.8.1，不能代签后续洞察/UI/生产门。

同批补充：单边token趋势不能命名为总token；仅token证据不能推造调用数/耗时；Tool的UNSET outcome为未知而非成功；scope迁移已COMPLETED后先短路，不再读取账号清单。保持底层原有显式过滤参数，不因新增scope丢失业务筛选。这些均挂既有子检查，不新增ID。

**Alert混合实体不能当纯配置**：`AlertRule`的currentValue、lastEvaluatedAt、dataSourceStatus、breachStartedAt由求值器写入。规则list/get/create/update响应保留全局配置合同及现有权限，但用detached投影遮蔽无可信system归属的运行态，dataSourceStatus与受控reason明确UNAVAILABLE；不修改托管实体或数据库求值记录。四响应路径都须负例覆盖，不能只修规则列表。事件/统计仍按无可信归属的不可用合同；配置保留不代表业务求值可见。PromptVersion纯配置须以字段/服务依赖证据确认，不凭控制器名判断。

**Trace最小兼容修补**：本包加强回归时发现`extractLastAgentChain`在无HTTP单L0场景把同一L0先作为fallback root、再从tail重复追加。允许同文件只防重复添加已加入的同一root，不改变last-L0/父级选择策略，不重构树/Graph算法。保留无HTTP单L0与SERVER→L0两种原形态，继续校验自身IO/token与跨身份不借值；不能改夹具规避已证实的重复投影。最初“IO虚拟节点”解释作废，真实代码证据及修复验证见第一包报告。

**独立审核补正（T1-F1～F4，同ID子检查，不新增正式ID）**：物理SQL及目录WAITING结果必须对每个授权system建立状态条目，包括无points系统；Token/Agent保留既有按指标ID总状态，兼容新增`system_source_states`（指标ID→systemKey→状态），history/trend保留原data形状并在meta保同等逐系统状态，不能由A鲜值洗白B旧/缺数。Satisfaction日趋势使用有效评价样本分母，空日/全部未评价日比例null且附样本/状态。Trace仅在可信注册resource可建立来源且显式producer一致时借session/turn事实；缺失、未注册、冲突均不补关联，但仍保授权自身span IO/token。详情所有属性复用已经授权的spans快照，不在授权后按traceId另读全局spans。四项须分别实际SQL/原反例RED→GREEN；最终完整回归和scoped独立复核后关闭。

**同F1后处理守卫（Round2）**：主governed查询的百分比全非法、部分非法及空结果归一化不得在重建结果时清除source_states。授权system身份仍完整；按各系统实际有效点/最新非法点更新NO_DATA或STALE，不把非法数据继续标FRESH、不修改合法值/阈值或其他系统状态。真实SQL和主query/batch路径分别验证，不能只测私有helper；定向与最后无排除full/HTTP及限定复审后签收。SQL逐系统读成本随授权系统数量线性增长，单域仍一次；后续性能优化不得以丢状态或扩scope换取查询减少。

空结果归一化的兼容边界：已有完整source_states时，仅空FRESH系统改NO_DATA，原WAITING_*、STALE、NO_DATA保留，总状态按现有strongest规则；否则会把缺源待决错误降为正常无数据。无映射legacy结果维持原归一化合同，不能借此放宽人类scope。该小边界按I-4处理，定向断言分别核系统及总状态，不另建状态策略。

**洞察审计补充（已查实）**：真正的持久实体是 `model/InsightFindingAudit.java` 对应 `insight_finding_audit`，仓储有裸eventId/findingId及全局recent查询。本期在该**已有审计表**追加服务端计算的 `scope_kind`、`applied_systems_json`、`scope_fingerprint`、`authorization_version`；system单域可增加nullable system_key供检索，不能冒充集合身份。旧行范围缺失标UNKNOWN，不从客户端或当前全集回填；普通用户不公开旧unknown审计，管理员受控留档。

`InsightAuditService.record` 必须校验snapshot/finding/证据属于当前授权范围，持久元数据从可信证据产生；actor取已认证主体，不从body自授。timeline/recent及按eventId幂等回读均先做对象授权，猜他域eventId不能返回既有行；只有证据涉及的全部系统均在当前授权集合内才可返回集合审计。未来导出若存在同样scoped。后台全集扫描可用于明确受控后台用途，不把全集快照直接给人类取片。此处需要改的是审计表，不是新建Snapshot表。

## N.7 L-3/L-8/L-10 接口与共享前端施工合同

### N.7.1 旧链接与复合身份

- 保留现有详情路径 `/api/v1/sessions/{sessionId}`，新增可选 `systemKey`、`producer`；二者同时提供为精确三元组，均缺为旧兼容解析，只提供其一返回真实 400（不静默补 producer）。URL 全量编码，sessionId 不能靠字符串拼接混入参数。
- service 返回 FOUND、NOT_FOUND、AMBIGUOUS 三态及授权内 candidates，不用“detail存在”掩盖 ambiguous。精确身份读取先授权再 join，找不到/无权同形404；旧解析先按授权交集匹配：0条404、1条生成 canonical URL、多条**真实409**，受控 code=`AMBIGUOUS_SESSION_ID`，候选仅含授权内 `systemKey/producer/sessionId/displayName/canonicalUrl`，不泄漏他域名称、数量、正文或 user。大候选集合按授权内分页，不按更新时刻默认选中。
- 裸解析（详情缺三元组，以及 `resolve-link`）接受 `page` 与 `size`。`page` 默认 0；`size` 默认 20，超过 50 按 50。只查询授权系统内的行，再按 `systemKey`、`producer` 稳定排序后取该页。`totalElements` 只计授权内行；响应不带未授权行数，也不带内部截断上限。0 条仍 404，1 条仍按唯一命中返回且忽略越界页，2 条及以上仍 409。精确三元组不走这套分页。2026-10-03 收口报告“留到前端再补”作废，以本条为准（`00` R-63）。
- 新增显式HTTP兼容解析入口 `GET /api/v1/sessions/resolve-link?sessionId=...`，唯一授权命中返回302，Location为同源 `/obs/session?sessionId=...&systemKey=...&producer=...`；0/多命中仍404/409。SessionController的静态路由必须优先匹配，不能把resolve-link当sessionId。**原 JSON 详情 API 不302到HTML**，唯一兼容命中保留200并返回canonicalUrl，由SPA router replace。既有 `/obs/session?restoreSessionId=...` 也走同一授权解析，移除旧参数后保留三元组；多命中UI显示候选，只有选择后精确请求。保留obs basename、登录返回地址与刷新/后退，不接受客户端任意redirect URL。
- session列表及详情均回显 producer/system；Trace↔Replay↔Log 导航传递完整已知身份。Trace ID/graph ID 若来源允许碰撞，亦按源系统命名空间治理，不从 sid 或 span 顺序推断 producer/动态路径。

### N.7.2 L-8：平台共享范围，不另建页面

在既有 `observability/frontend/src/api/client.js`、security auth state 和现有 pages/components 增加共享 system scope 状态（当前账号的可读系统来自服务端），默认“授权全集”，选单系统时**所有受影响请求**显式传 systemKey；消费响应 `applied_systems` 验证实际范围。单系统目录/纯配置请求不强行塞参数。切换账号/授权/系统时清理旧页数据与缓存、取消/忽略过期请求，不能晚到旧响应覆盖新范围。

原总览、指标全景、会话列表/回放、Trace树/瀑布/路径图、日志、洞察继续复用；跨系统行显示归属，同系统多 producer 会话带 producer。列表详情以 N.7.1 深链打开，不能点A行却再发裸ID；当前选中项放前端偏好但永远不是服务端授权真值。空授权显示“尚未获系统授权”而非“无数据”，显式越权/撤权及时清空旧数据。用户-系统授权管理复用已有管理页与 OBS_ROLE_READ/WRITE，不为普通用户增加后台入口。

### N.7.3 L-10：先定性，测试脚本不得先当结论

下一批开启**我方平台前端**与绝对路径隔离空 H2 库，完成强制改密，独立 admin/viewer browser context；不调用 auth.setup 默认 adminPage 截图来证明 viewer。记录 viewerPage 的 `/auth/me`、角色/权限/系统集合、菜单逐项 DOM、截图和请求/响应；直接导航禁止路由并请求对应 API。复用 `routeManifest.jsx`、PermissionCodes 与 `SecurityBootstrapInitializer` 的角色定义校准预期，不以“整个管理组不存在”代替具体项断言。

若唯一子项是已授权只读展示配置，则组名是观感/信息架构议题；如产品仍要求 VIEWER 不进入配置页，应区分监控读取展示配置与管理配置页面权限，**不得为隐藏组名撤销渲染必需读权限**。若未授权用户管理/角色/系统设置项或其路由/API可达，才定为权限缺陷，分别修菜单、路由和后端。**“待实测”只描述现状，整改流程与各分支修法已在N.10.3确定，均本期实施，不直接延期**；未批准重定义角色。Studio 仍仅后端轨 A，不启动其前端。

## N.8 最新进度与证据边界（2026-10-03）

取证基线：平台 `dev-jiuwen@4ea1ec4` 加当前工作树；详见 `docs/reviews/observability/openJiuwen-B1进展与质量复核-20261003.md`。0930 B1 报告各轮事实保留，后续结论冲突时本节优先；不得把此处“设计已定”写成“代码已完成”。

| 面 | 当前已有证据 | 当前未完成/需撤回的推论 |
|---|---|---|
| 主投影、主列表、日志谓词、详情404 | B1逐轮代码/组件；此前HTTP认证11条与合成源协议22条切片 | 不等于原生Jiuwen应用业务E2E；辅助IO/token/cache、Bridge和全入口scope未闭合 |
| 回归 | 1003后端当前基线876/876（Task4收口，surefire `tmp/test/maven-targets/observability-backend/target-20261003-144834`，168 XML；此前 Task1 805/Task2 824/Task3 857 逐包递进）；前端AuthShell/permissionModel29/29 | 没有本轮HTTP/原生前端重跑；前端672历史全量不能算当前full run |
| 身份验收 | OJ-IDENT-01此前只测主体turn与两行并存；OJ-IDENT-05/06实现层判据已覆盖（Task3 resolve-link/409候选/三态解析，OJD-57） | R02/R05/R06发现反证，OJ-IDENT-01整体PASS须重开；OJ-IDENT-05/06账本仍BLOCKED（HTTP/浏览器层复验留Task6）、producer=NULL字面行实体回填仍缺（读路径orUnknown兜底） |
| 列表回显 | TC-QRY-09此前三列表切片 | 尚缺大屏/指标曲线/显式收窄等完整判据，不能整案PASS；QRY-10/OJ-LOG-01已测切片保留，不外推全部ACL |
| UI | AUTH-E2E-001/002历史通过；本轮29条组件绿 | L-8未消费系统维度；L-10主体/断言不可靠待重测；真实原应用验证待后续授权 |
| Studio | source/store有H2合同；0930preflight阻断 | 轨A八点未验、解除检查待修；Workflow/Agent不同reader、真实DB/UI与生产门未闭；无会话键仍WAITING_SOURCE |
| 原生业务与生产门 | Python/Java历史纵切片、Java `.16/930` 可构建基线 | Finance receipt、生产身份/ACL、客户Collector G-OTEL-1、完整94/135与生产Studio仍开放；Java无graph definition不猜路径 |

账本只撤回缺乏完整证据的签收，不删除历史成功子场景。OJ-IDENT-01 标 BLOCKED（已知R02/R05/R06）；TC-QRY-09 标 NOT_RUN（完整判据未跑）；05/06解除条件改为实现与复验，不再等待口径裁决。原OJ-LOG-01/QRY-10切片暂保留，补测如发现反例须重开。报告须写数据前提、commit/worktree、命令、exit code、绝对产物路径及复测时间，不能用自洽守卫绿灯代替业务通过。

### N.8.1 第一包接续收口（1003，已签收，仅Task1）

用户最新授权为“先收口第一包”，覆盖本文旧“本批仅文档/待开工”的执行状态，不改变架构/验收口径。只接续执行分包Task1；Task2–8不自动开启。本包承接Ra底座/Trace辅助/非洞察指标与查询，以及C8-1 me投影/batch后端合同；不改七仓或前端，不代表L-8共享UI、L-9写链、L-10浏览器完成。

历史：fc5869f完成61文件与789全绿，但独立审核发现四Important，不签收；Round1 fix144f2f2/798全绿，F2/F3/F4关闭而F1尾端后处理仍丢状态。Round2 fix7eeb703补percent/空结果守卫并经有效RED→GREEN。最后定向35/0/0/0，无排除full805/0/0/0、process exit0、158XML主代理独立累加；真实随机Tomcat/H2 HTTP三方法24/3/12响应，覆盖范围收窄真实A7而非B700、WAITING与非法percent逐系统状态、撤权403/审计及Trace同形404。最终限定复审Spec Compliance/Code Quality均Approved，四Important全部关闭，无新增重要回归，Task1已签收。三个代码提交均本地dev-jiuwen，未推送/合并。

逐项审核见 `docs/reviews/observability/openJiuwen-第一包独立审核-20261003.md`；命令、历史失败/夹具纠错、兼容边界、逐入口台账、精选HTTP证据及提交见 `docs/tests/observability/openJiuwen七仓AI业务可观测整合-第一包收口验证报告-1003.md`。789/798旧快照不代签最终代码，定向轮次不相加。正式OJ94/T0135/SP8不新增ID、不提升全案PASS；Task2洞察、Task3 Bridge/深链、Task4身份升级/恢复/来源、Task5–6共享UI与浏览器、Task7原生业务/Studio探针、Task8整案验收/最终审核均未启动本轮整改，公共写生产归属、Finance receipt、Studio生产DB/UI、客户Collector及TLS/proxy仍开放。

## N.9 排期、待讨论与实施授权边界

1. **B1-Ra 安全**：R01一次性播种→R02辅助Trace→R03洞察全链→R04 fallback/旧API→零scope/审计及真实调用台账；先RED，逐项定向再串行同模块无排除全量。
2. **B1-Rb 身份/迁移**：R05 Bridge/辅助统计→R06/R07旧库与合法撞号重启→R08 302/409候选→R09 outbox身份→R10 canonical写入；保留单Demo T0-2兼容对账，灰度/回滚演练按N.1.4。
3. **B1-Rc 平台UI**：L-10干净库先校准主体/断言，L-8共享范围与完整身份链接；复跑独立API负例、浏览器多账号五页面与洞察，不让serial第一红遮蔽其余安全证据。
4. **B2原排期**：开启原版业务前端做Python/Java真实来源→Collector→平台验证，再Finance Rail/SSE真实receipt、一期Studio后端轨A、生产Studio后续门；原版服务启动/准备/用例/证据必须形成可交付运行手册。当前不因文档更新自行启服务或改七仓代码。
5. 仍待共同讨论：是否增加跨系统总览双输出API/视图；若只读配置导致管理组存在，是否调整分组/页面权限；客户Collector及生产StudioDB/凭据/真实金融测试环境如何提供。这些不阻塞先修本地安全与身份缺陷，未裁前保持现有信息架构、角色权限和WAITING_*口径。

同步执行件：`docs/plans/openJiuwen七仓AI业务可观测整合实施计划-20260927.md` 新增B1返工段；专项测试方案/用例补同一组ID下的必测子场景，**不新增正式ID，不改变94/135/8基数**。本批是方案修订，后续实际代码、测试、E2E及最终审核/重构另等用户安排。

## N.10 L-8～10本期落地整改设计（v1.19；不是直接延期的遗留）

> 2026-10-04接续：Task2–4已有实现及模块回归报告，但Task4四项尾项未闭，Task5 A/B/C完成、D及生命周期/范围核验未闭；“Task5未开启”是历史状态。当前dev-jiuwen，禁止混入LangChain/Dify在途设计。最新接续前端全量exit1：763条已执行通过、returnTarget.test.js含JSX导致一套未加载，不签全量绿。

本节把N.5/N.7的原则收敛为确定施工单元。**三项均纳入本期B1准出**；“尚未实施”只描述代码现状，不代表排除范围。L-8/L-9已有确定方案；L-10已有必须修改的测试点和按证据触发的产品修法，不再停在“待定性”。只调整我方平台共享能力，当前无需修改Jiuwen七仓前端。

### N.10.1 L-8：授权范围→共享状态→API→原页面

**补齐两个已查实的接口缺口**：`dto/MetricBatchQueryRequest.java` 当前只有metricIds/from/to/step，`MetricsQueryController.queryBatch`固定调用authorizedSystems(null)，所以即使页面传systemKey也不能收窄；`frontend/src/api/client.js`成功拦截器只返回body.data，会丢掉批量指标的body.meta.applied_systems。必须同批修，不能仅加下拉框。

| 单元 | 精确文件（前缀分别backend/src/main/java/com/observability与frontend/src） | 合同与输出 |
|---|---|---|
| 当前账号范围投影 | `security/AuthController.java`、`security/dto/AuthUserResponse.java`、`security/SystemScopeService.java` | 在现有GET auth/me附加readableSystemKeys（排序去重，目录交集）、systemScopeRevision（授权key集合canonical JSON的SHA-256）。新增SystemScopeView record及snapshot(CurrentUserPrincipal)。不向普通用户暴露全目录、producer注册配置或凭据；不改角色权限码 |
| 共享状态与选择器 | 新增`context/SystemScopeContext.jsx`、`components/SystemScopeSelector.jsx`；改`main.jsx`、`components/AppLayout.jsx` | AuthProvider内、AuthRoot外挂SystemScopeProvider；顶栏时间选择器旁放系统范围。useSystemScope返回mode、selectedSystemKey、readableSystemKeys、generation、selectSystem、refreshScope。mode为loading/all/single/none/selection-required；默认all只代表授权全集，不是全库 |
| API与范围元数据 | `api/client.js`、`api/normalizers.js`及其测试 | 显式增加systemKey与signal参数，仅业务query包装函数使用；不全局给auth、配置、写入、machine API注入范围。includeMeta=true时保留{data,meta}，默认仍返回旧data以保组件兼容；新增normalizeScopeMeta从meta.applied_systems或列表data.applied_systems归一范围 |
| 批量指标收窄 | `dto/MetricBatchQueryRequest.java`、`controller/MetricsQueryController.java` | 新增optional systemKey，旧构造器/旧body兼容。authorizedSystems(request.systemKey,principal)，同时给每个MetricQuery落范围/显式withSystemKey；不只改回显。空参数=授权全集，越权真实403，零授权真实403+审计 |
| 五页面与洞察接线 | `pages/DashboardPage.jsx`、`pages/MetricsMonitorPage.jsx`、`pages/metric-monitor/useMetricMonitorData.js`、`pages/SessionViewerPage.jsx`、`pages/TraceExplorerPage.jsx`、`pages/LogViewerPage.jsx`、`pages/AIInsightsPage.jsx`；`hooks/useInsightCatalogRows.js`、`hooks/useInsightTabSlice.js` | 全部从同一context取范围，查询effect/缓存键包含generation与systemKey；大屏/监控批量调用includeMeta=true再消费data，不让meta被当metric ID。洞察依赖Ra范围安全收口；未接scope旧入口不得用全局结果补空 |
| 归属与导航 | `components/SessionTable.jsx`、`components/SessionDetailModal.jsx`、`components/SessionReplay.jsx`、Trace列表/详情现有组件、`api/normalizers.js`、`utils/nav.js` | 行保留systemKey、会话保留producer；单域可用系统标记，跨域列必须可辨。fetchSessionDetail接收{systemKey,producer,sessionId}，旧string参数仅旧链接解析；Trace/Replay/log互跳及restoreSessionId按N.7.1保全身份 |

**确定状态规则**：

1. 登录/me成功后从服务端范围初始化；没有新范围字段不能沿用旧账户范围，显示“系统范围尚未就绪”并停业务查询。readableSystemKeys为空进入none，显示“尚未获系统授权”，不发假全集请求、不把页面填0。
2. selectSystem仅接受ALL_AUTHORIZED或当前可见key，all请求省略systemKey，single显式传key。generation单调递增；切账户、范围revision变化、切系统、退出/401均使旧generation失效并清旧数据、选中行、详情弹窗、洞察snapshotId和相应缓存。
3. AppLayout的业务路由子树以userId与generation组合key重挂，保留壳层/当前URL/时间偏好，但旧页面数据不能先闪一下；新请求用AbortController并在提交state前再核generation，双保险挡晚到响应。全局alertCount也清零/重新scoped查询，不留前账户badge。
4. 授权撤销：窗口重新聚焦或业务403时调用refreshMe，拿新revision；选中系统不再可见进入selection-required，提示“系统授权已变化，请重新选择”，清旧数据且不自动扩大为全集。对象404继续按对象错误展示，不全局退出登录。正常无数据与无授权分开。
5. 对本次请求计算expected applied systems：all为该代me授权集合，single为[key]。响应范围不符则拒绝呈现、刷新一次me，仍不符显示受控“查询范围不一致”错误并留诊断request ID；不以客户端过滤冒充后端修复。列表/单域序列保system归属，集合汇总依N.6 scope_kind呈现，禁止冒充单域。

   1004实施补正：当前未建立统一服务端HTTP request_id回传，前端给受控错误增加clientQueryId并在提示中显示“客户端校验编号”，不伪造服务端request_id/traceId或声称已接入服务端关联审计。日志列表和Trace行/详情直接显示来源systemKey，缺失标“归属未提供”，不猜共享选择或默认Demo。
6. URL恢复必须校验完整三元组与可见系统；登录前只保留N.7.1允许的sessionId/systemKey/producer或旧restoreSessionId，不接受任意redirect。RequireAuth/AuthContext与permissionModel的安全返回路径要增加受控query白名单，不能继续只取pathname丢身份，也不能放开当前拒绝外部/编码跳转的安全规则。

**后端最小改动边界**：auth/me只加当前账号投影、批量指标补收窄参数、必要详情参数按N.7.1；其余后端scope泄漏由Ra/Rb原任务负责。不另建Jiuwen页面，不重做指标目录/存储，不改结构树/瀑布/路径图算法；缺graph definition仍WAITING_SOURCE。scope安全与复合深链、接口元数据先完成，后做页面接线；未完成接口前只允许组件fixture，不签UI集成。

### N.10.2 L-9：旧Bridge禁止裸写，复用可靠事件单一投影

**安全域澄清覆盖N.6 R05泛化措辞**：当前 `SessionController.POST /api/v1/sessions` 是 `OBS_ADMIN_DIAGNOSTICS` + 人类Session/CSRF诊断入口；机器真实采集是POST `/api/v1/sessions/events`，经IngestTokenFilter独立token。不能为了修Bridge把诊断端点放进machine/public白名单，或拿body中的systemKey当授权。

**确定选型**：保留旧POST路径作为受控兼容入口，**取消直接upsert投影的第二条写路径**；只把经过校验的canonical事件交给现有 `SessionEventIngestService.ingest`，唯一由SessionMaterializer按三元组写sessions/turns。当前本Demo `BankController→SessionBridge→SessionEvent.create→Outbox` 已走事件路线，无需重新改业务前端。

新增 `session/LegacySessionBridgeRequest.java`（record：String systemKey, SessionEventIngestRequest event）与 `session/LegacySessionBridgeService.java`。接口固定 `SessionEventIngestResult ingest(LegacySessionBridgeRequest request, CurrentUserPrincipal principal)`：

1. 保留人类功能权限/CSRF；先SystemResolver.resolveProducer(event.producer)得到已登记system，必须与request.systemKey相同并落在SystemScopeService当前授权集合。producer未登记或身份缺失400；归属冲突409；已登记但未授权403并审计，不能先写后查。
2. 请求event必须含schemaVersion、稳定eventId、eventType、occurredAt、producer、sessionId、sequence，turn级事件还要turnId；使用现有canonical snake_case字段与safeProjection白名单。旧flat map缺身份/幂等材料返回真实400、code=LEGACY_BRIDGE_IDENTITY_REQUIRED，指明迁移到events合同；不再默认mbank-demo/unknown、不从sid推user、不用当前轮数造eventId/sequence，不把unknown状态兜底为成功。
3. event只能走同一ingest事务/inbox去重/事实落库/复合materializer；不由兼容service直接save Session/Turn，不再手动turnCount加一、tokens累加或写全局Redis副指标。保留原eventId与producer供ACK核验；重复事件不增加turn/tokens，sequence冲突409。
4. 抽取 `session/SessionEventHttpResponses.java` 给两个Controller共用HTTP结果映射：ACCEPTED202、DUPLICATE200、INVALID400、SEQUENCE_CONFLICT409、UNSUPPORTED_SCHEMA422；未授权异常不被通用catch包装成HTTP200。并发同event的唯一冲突需在已回滚事务之外确认既有同事件，再回DUPLICATE，不能返回500或在失败事务内继续读写；不同event抢同sequence回409。
5. `SessionController`改typed body、传真实principal；删除或收为拒绝旧无身份调用的 `SessionService.upsertSession(Map)`，删除仅该路径使用的turn直写/累加辅助方法。搜索所有调用者逐个迁到typed adapter，不能保留绕过校验的包外入口。
6. 机器events路径继续独立token，不复用人类scope/浏览器cookie；source归属由登记解析，生产“凭据→允许producer”绑定仍按生产身份门执行，**单个共享ingest token不等于生产级producer归属认证**。此项边界不妨碍本期关掉旧诊断裸写。

**L-9关闭条件**：A/B及同系统P/Q同sid均正确；只有B行时A写入不覆写B；每turn都有同一完整身份；稳定event重复、失败重试、进程重启与并发均不重复计数/不500；直接旧flat POST失败且DB零变更；受限诊断账号不能借producer写他域；机器token不能调用诊断POST，人类Session不能替代machine token。旧Demo事件路线的channel/reroute/安全投影/回放保留，裸SQL方法移除后重新核所有enrich读路径。

### N.10.3 L-10：确定整改流程与每种结果的修法

**已经确定要改的点**：`test/observability/e2e-auth-rbac.spec.mjs` 的VIEWER“管理组整体不存在”断言与现有DISPLAY_CONFIG_READ冲突，必须改为具体菜单项白名单/禁用项负例；显式截viewerPage并attach它的me与请求证据，不能用默认adminPage自动快照。这两项不是等待外部环境决策。

| 检查结果 | 确定整改文件/方法 | 关闭判据 |
|---|---|---|
| VIEWER仅看到已授权展示配置子项 | 修`e2e-auth-rbac.spec.mjs`、`auth.setup.mjs`；保留现权限与分组，不撤销监控必需配置读权限。组标题是否改名仅可选观感增强，不算L-10未闭 | VIEWER可读展示配置API、没有写按钮/写请求；禁止项和直达路由/API全部拒绝，角色契约无回退 |
| me权限正确但菜单出现禁止项 | 修`components/Sidebar.jsx`与`security/permissionModel.js`的真实subject传递；先过滤manifest再分组，空组移除；生产无AuthProvider/权限字段缺失默认拒绝 | 无权限、部分权限、feature关闭、切账号后禁止项都不出现；不能只隐藏组而保留路由 |
| 菜单隐藏但直达页仍能进入 | 修`components/AppLayout.jsx`、`security/RequirePermission.jsx`、`security/routeManifest.jsx`；菜单与router共用同一权限谓词，异步me未就绪不渲染敏感页面 | 直接URL/刷新/返回均403页，无敏感请求发出；登录深链及obs basename仍可用 |
| 直接API仍能读/写越权 | 修对应controller方法权限及`security/SecurityConfig.java`矩阵/CSRF，不改machine/public路径；范围越权另落实SystemQueryScope与审计 | 真实HTTP403、拒绝审计、DB前后零变更；匿名401、合法管理员正常；不能仅靠前端按钮隐藏 |
| me给VIEWER错误的管理权限或旧主体残留 | 修`SecurityBootstrapInitializer`的定义漂移、`AuthController`投影或`AuthContext`状态切换；只恢复41/42已定权限，不借此次重定义角色 | 新库/已有库、退出重登/换账号、角色撤销后的me与UI/API一致；版本失效机制真实生效 |

**独立固定oracle**：VIEWER允许总览/指标/会话/Trace/日志，洞察还受feature flag；保留展示配置读取。VIEWER不应有告警规则、系统设置、指标字典管理、用户管理、角色管理、安全审计菜单或对应未授权路由/API；AUDITOR只读配置/审计按现种子权限，OPERATOR告警按其READ/WRITE。测试不能仅复用生产filter函数算期望，否则同源错误会共同变绿。

干净库采用绝对文件路径、独立backend/UI端口，凭据只经环境变量。分别创建零授权和单系统授权VIEWER；完成功能权限/菜单验证时不要把零system scope造成的403误当功能路由过滤成功。强制改密、auth/me主体、CSRF均先验证。现组合AUTH-E2E-003/004/010的菜单、路由/API、退出/旧Session分为独立测试块/证据，不让第一条菜单失败遮蔽其余检查；不新增正式ID。

**L-10关闭不是“判了观感就结束”**：须有正确viewer主体证据、当前角色契约单测、菜单/直达路由/读写API三层正反例及退出/旧会话回归。如果仅脚本错，修脚本并真实复跑即可关闭；如果有产品缺陷，按上表修后再跑，不延期等下一期。当前未运行这些浏览器步骤，因此不声称已经关闭。

### N.10.4 本期施工顺序与验收件

L-10先校准脚本/主体，能独立做安全负例；L-9落可靠事件兼容适配并验证；L-8先范围投影与批量收窄/元数据，后共享状态、原页面/导航、浏览器对账。Ra全调用链安全、Rb迁移/身份为联合上线前置，不因三个子包单测绿就单独发生产。任务清单和命令见主计划§0A，测试断言见专项用例附录L8～10落地验收；正式94/135/SP8不增号，旧成功切片保留。这批仍只输出设计，不启动生产施工。

### N.11 Task4尾项施工补正（2026-10-04，OJD-58承接）

1004补测裁决：显式迁移模式暂停DataCleanupService启动及定时保留期清理，避免先删旧数据后拍备份；日常模式保持原行为。旧身份枚举同时覆盖sessions与turns，孤立旧turn也须可靠重建或隔离。行为RED12例3F、0E见接续日志，不新增正式ID。

Task5导航补正：回放导航同时写受控URL，不依赖未挂载页面的瞬时事件；restoreSessionId携带已知完整身份时保全身份，半身份拒绝降级。成功后保留canonical URL供刷新/返回，关闭才清理。此前“消费后立即清理”是历史说明，以本段及N.10.1规则6为准。详情不得沿用列表数据掩盖404；关闭、换对象、卸载及代际变更取消请求并拒绝晚到提交，同路由新query重新消费身份。图表算法不改。

本节落实已有N.1.2/N.1.4，采用公共query gate加严格启动probe，不只启动阻断。SystemScopeService.requireReadableSystems在授权交集与显式收窄之后，实际集合大于1才检查session-identity-v1状态COMPLETED、隔离清单为空与实际完整性。失败抛AccessDeniedException，真实403及现有拒绝审计；灰度开关false不关查询门。Session/Metrics/rejection列表不得绕过公共入口。对象级详情保持404合同，不因授权全集含多系统就封掉已明确归属对象；机器摄入、auth/me、配置及迁移运维不经过该门。

迁移仅在停写维护窗口显式启动；新增opt-in启动参数observability.session.identity-migration.run-on-startup=true，先于严格probe。不新开管理HTTP写端点。新空库允许初始化空检查点，但有历史行不能自动迁移。第一次影子备份涵盖sessions/turns/facts/outbox；保存来源hash与稳定事实快照、备份完成标记，失败/二次不刷新首照，追加事实不改冻结证据。旧NULL/空白producer与unknown均作为未裁旧行，只按可靠事实重建；删除旧壳/turn谓词覆盖NULL，不借读兜底声称实体已回填。操作失败状态FAILED而非永久RUNNING。

probe索引检查改用JDBC元数据验证唯一性、实际列及表归属，检查sessions和turns完整身份、孤立旧turn与隔离清单；H2实跑不代签MySQL。MySQL没有可控环境时明确BLOCKED，并在运维手册列解除条件。回滚只允许停写后隔离副本恢复首照并核对新增事件；不降授权、不恢复裸唯一约束、不覆盖生产库。实现后必须新增行为反例RED→GREEN、后端全量与H2运行演练证据，Task4不因本段设计就签收。

1004历史取证（最新覆盖见N.12）：上述Task4四尾项代码/H2范围已补齐，定向25、物理旧schema升级/另一DB恢复1例纳入当时889/889、172 XML、exit0。Task5新行key按三元组，有效RED5条1F→5/5，当时前端96文件804/804、build46.30s exit0；真实平台浏览器第11轮15/15、exit0，包含实际回放dialog/归属、刷新及返回前进；runner安全前置4/4。历史OJD-58四尾项与OJD-59“旧库恢复NOT_RUN/真实浏览器待结果”仅指当时，不代表本轮H2及平台结果。完整矩阵、原生Task7和MySQL/生产门未签。历史方法和失败轮次见`docs/tests/observability/jiuwen-task4-tail-task5-validation-20261004.md`，不按重叠回归数签94/135/SP8。

## N.12 1004反馈写安全、非空三视图/日志与原生入口补测

本节覆盖N.11及OJD-60发现时“未行为复现/待补”状态；不删除历史、不新增94/135/SP8正式ID。完整开发/测试合同见`docs/plans/jiuwen-resume-20261004/feedback-write-design.md`，逐轮结果与方法见`docs/tests/observability/jiuwen-feedback-trace-native-validation-20261004.md`，00 R-55/R-56/I-14同步。

- OJD-60限定整改：控制台独立严格DTO，OBS_SESSION_READ与CSRF保留，事务内读取当前目录授权，三元组精确写；legacy裸sid只授权内唯一写，歧义409候选仅授权内，未知/他域同形404零写。反馈不修改业务endTime。public/mobile原DTO不接自报身份，只保可信Demo/既有answer_presented兼容；非Demo/撞sid/多个用户hash/无展示凭据拒绝，不降级写Session。
- UI评价三元组状态，真正disabled/缺身份禁用、真实HTTP成功才“已提交”、失败可重试、切换/关闭/卸载丢弃旧代响应。初始真实HTTP6例5F/0E及UI8F均先红，定向27/33绿、实际反馈浏览器绿。
- OJD-61新问题及修法：TraceDetailVO漏system归属，合法非空详情在前端被拒。增systemKeys（存储span实际集合）及唯一时systemKey，不依赖可信Session才给归属；多系统不假设首行系统，服务端仍全集合授权，UI逐项核当前可见范围。后端10例2F/0E及UI3例2F→定向16/14绿。
- 已登记A/B服务的synthetic-platform OTLP，真实入库/API/UI验证非空三层结构、瀑布3条、显式定义拓扑含未执行节点、无定义Agent明确提示不造图、日志精确筛选/近似ID排除/跨系统授权。最新平台19/19、后端899/899和173 XML、前端97文件816/816及build exit0；不是原生业务/Collector证据。
- 原生Swarm dev-stable@f38d72ba17：实际SDK从.venv site-packages加载0.1.16（旁边core checkout不自动生效）。原始前端tsc/Vite构建成功，真实Gateway/AgentServer连通，由原UI发无工具/无交易指令，本机确定性模型回复+实际chat.final验证2/2。未mock UI/WS/runtime，但未验证Rail/outbox→平台导出，不是finance/icbc_shanghai交易receipt。上游源码未改，未切分支/升级共享环境。
- Studio遵守backend-only轨A；本轮预检有依赖锁/运行配置/索引及DB前提未满足。生产DB/query接线、Java并发/缺图边界、客户Collector、真实业务身份、MySQL/TLS、整案矩阵与独立审核/重构仍OPEN；本轮结果不代签这些门。
- 反馈未声明并发撤权与提交的线性化保证；匿名Demo展示凭据不等于生产用户身份，回答级旧表未泛化多系统。新风险必须按上述报告跟踪，不隐藏在“安全已完成”总句中。

## N.13 1004原生可靠事件对账与全部遗留任务

> 1005接续：本节正常原UI1/1为1004版本证据，不代签9349d43后的Python在途改动。最新源合同与反例以N.14为准；R04已评估、R10按用户近期裁决延期，其余清单应按状态计数，不继续复述19项全部未做。

现行执行合同：`docs/plans/jiuwen-resume-20261004/native-reconciliation-design.md`；去重清单：`docs/reviews/observability/jiuwen-remaining-work-inventory-20261004.md`。优先补原始Swarm UI实际session→真实Rail→SQLite outbox→平台事实/投影→原Replay/Trace/log页面，不向摄入接口人工补事件。不改变D1默认Collector方案或一期Studio backend-only锁定；原生本机模型不签Finance receipt。

**OJD-62（本轮新反例）**：首轮真实UI完成后source没有该session事件，只有`__prewarm___session`两行。日志显示RailManager缓存于租户，新Agent绑定后被全局“已注册”集合抑制。按用户既有上游修改授权，改`jiuwenswarm/agents/harness/common/plugins/rail_manager.py`：注册状态按Agent实例弱引用保存，异步操作捕获原目标/集合，保同实例幂等、不清空其他Agent注册。新增上游`tests/unit_tests/agentserver/test_rail_manager_instance_registration.py`，预热后新实例与await中切换目标两行为反例先2F，再与租户隔离测试5/5。既有rail实例缓存合同未泛化改造，任意有状态rail并发隔离不可据此宣称。完整复跑尚以本轮报告为准，不能拿定向5条签原生对账完成。

完整判据：实际event ID集合相等；15字段与可信system戳相符（nullable如实空）；start/complete同turn，序列正确；代理仅在真实平台202后制造丢ACK，重试获duplicate200、source最终SENT，facts/turn/session不增；trace同ID、有效父子、树/瀑布非空，graph无定义不猜；日志按原session可查并在原页面可见。safe_projection为空只证明边界回放，不得称完整正文回放。测试模型/Collector均本机依赖，不签生产身份、银行receipt或客户G-OTEL-1。

对账外遗留按交付包计：**19必做（一期17，Studio生产与回答级跨系统两项后续）+3条件增强**；LangChain/LangGraph、Dify另2阶段。完整ID/落点/优先级/解除条件在清单正文，不把每条未签验收当作新缺陷。实测正式OJ94：PASS1/FAIL1/BLOCKED3/未填89；T0135：PASS1/NOT_RUN1/未填133；SP8未填8，合计235未签完整通过，不等于235缺陷。899/816/平台19及原生切片按R17逐判据映射，仍不整体签收。

**本轮复跑结果与补正（不整体签R00）**：源适配缺session曾造unknown-session，新增3例RED→4/4绿，改为缺/空身份在留序列/事件前拒绝；真实个人版audit为no-op，provider开启仍无业务日志。SessionSink在实际事件持久化后用官方logger发带真实span context的生命周期日志，仅身份/边界类型、不转发提示词或整个应用日志；日志失败不影响可靠事件，重试不重复日志。新增真实LoggerProvider/SQLite测试1F→7/7绿，测试含关闭/日志失败分支。native runner强校验JDBC确为本次独立库后才注册source，行为1F→2/2绿。无平台生产代码改动。

第5轮原UI真实纵切片`NATIVE-RECON-01` **1/1 exit0**，run=`20261004-234418-9e993e0d`：实际两事件15字段相符、同turn、start attempt2最终SENT、平台facts2/turn1、trace树9/业务瀑布2/OTHER7、无图定义、日志2（同trace，TURN_STARTED/COMPLETED）、真实API与原页面截图。**瀑布本来过滤HTTP/DB/OTHER，因此不能要求与原树等量**；此前等量断言是测试oracle错误，不以此改平台算法。仍有源root/model缺kind、safe_projection空、UI缺数显示0、失败/取消/重启/采样0等原生矩阵待补，R00保持部分闭环。客户Collector/Finance等外部门不变，正式94/135/SP8不升级整案PASS。方法/逐轮失败/精选证据见`docs/tests/observability/jiuwen-native-event-reconciliation-20261004.md`。

## N.14 1005原生源合同补正与异常治理（R00接续）

1005异常恢复包最终限定收口：原Swarm最终失败run20261005-182537-c62f642d、取消及新列表run20261005-181612-1e235887、零采样run20261005-180301-6742c246、未ACK真实重启run20261005-182032-70b100f4各1/1 exit0。非零采样source2=facts2、turn1、Trace7/业务瀑布4/同trace日志2；sample0整独立库spans0/日志0仍source2=facts2/model与TTFT缺数；重启旧PID10048退出、新PID28528、同body/producer/sequence重投duplicate200、session1/turn1、原span ID集保留。真实原UI/平台页面已取证，取消列表不再正常，未知不回退完成，无图保持无图。

最终无排除后端944/944、178 XML、前端99文件836/836及build，adapter34/34、Core模块73/73均exit0；Core全仓缺botocore/psycopg2/jiuwen_memory/elasticsearch四依赖仍未签。报告jiuwen-native-exception-20261005，59件精选证据与本地复跑手册已输出。E1–E5只按本文限定矩阵收口；下方“在跑/尚未执行”是历史过程，由本段替代。R00仍缺工具/多Agent/有状态Rail、其他载体与生产门、R11目录双跑/历史假零重建，R13的业务vs技术状态/缺Trace降级仍开放，R19独立审查未开展，不冒签正式94/135/SP8。

2026-10-07 失败回复：会话消息的回复格读 output_summary。外层结果恰好只有 error 键、且文本不是 aborted 或 cancelled 时，这段文本写入 output_summary，掩码和 512 字截断仍适用。取消状态词不写成回复。结果里已有 output 或 content 时继续用正文，不改用旁边的 error 字段。没有结果正文时，才用外层 exception 的文本，CancelledError 除外。2026-10-07 20:25 的 web_1a1164dd87b_60859180f8f6 已按旧投影入库，只有请求，不回写。

问题处理及跟踪：该轮 Swarm 历史里的助手消息是完整 [181001] model call failed 正文，平台 safe_projection 只有 input_summary。原因是投影只抄 content/output，丢掉了 error-only 文本。修正在 bank_obs 投影，不改 Swarm 页面协议。

1005 E4首跑真实进程停启及未ACK可靠对账已取证，但综合例FAIL：五个agent/model span已落库、gateway父span未落库，强制停树不保证内存批量遥测无损。限定E4补正为完成业务后、开始事件仍未ACK时，先按实际查询条件等待父链闭合、保存原span ID集，再停自有树并核重启后集合保留与原完整判据；不force flush、不改SQLite/事实/ACK期望。此项不签任意崩溃时点的遥测完整。失败与零采样回放可用，但Trace技术根200可能显示“已完成”而业务failed；不可把子重试错误泛化改根，R13须补业务终态提示/缺Trace与部分父链的显式降级验收。

**取消列表显示补正**：原UI取消run175233事件/详情链1/1 exit0，但截图SessionTable同sid仍“正常”。现有未知status回退completed的实现不符合业务终态。限定修cancelled为中性“已取消”、未知为“未知”，正常active/completed与error/slow保持原样；不扩大状态过滤范围。真实组件RED先验，再full frontend/build及原UI同sid列表/详情复验；旧cancel PASS不能代签新增判据。

**实际回调裁决（覆盖下文原UI路径推断，未签E3）**：诊断run=20261005-173802-4bb95ddf实际Core路径已为overlay3，但原业务AFTER_INVOKE.result只有error键、无result_type/exception，没有stream归一调用。Core run_one_round直接消费TaskLoopEventHandler.wait_completion，明确失败产error-only、on_abort产aborted。只在本地Rail新增该外层版本合同：恰一error键非空文本，aborted/cancelled取消，其余失败；typed answer或带业务error字段的正常结果不升级终态。新增真实handler→lifecycle→SQLite RED再原UI复验，不猜日志正文。此前controller stream补正仍用于另入口，但“本原UI必经该入口且result为空”推断作废。无排除后端full3已944/944 exit0（两fixture移至窗内、独立H2精度探针1/1，ACL及查询predicate未改），Core full收集缺四依赖仍未签全量。

**E4重启控制合同（未验收）**：native-exception-design。原UI完成后测试代理持续扣开始ACK但真实转发，源开始行未ACK、平台已有两事实；仅核runner自己创建的app PID/StartTime后停树，新PID复用原workspace/outbox，平台/Collector/前端保运行。请求文件不接受PID/命令，不改生产API/SQLite状态。核原body/ID/producer/sequence、真实duplicate及facts2/turn1/session1、原UI重连/Replay；客户编排恢复另门。第三次failure原UI仍FAIL，73条只证Core定向，先取实际回调上下文不猜修；Core全仓pytest收集缺四可选依赖，未签全量。

**第二轮更正优先（未验收）**：run2=20261005-154310-58ce9198仍FAIL。下段“Core保留error、仅改Rail”只对answer通道成立，作为task-loop整案结论作废；真实Swarm的controller_output/task_failed未被DeepAgent._result_from_stream_chunk归一，外层result为空。按native-exception-design增加Core明确任务失败归一为error及真实文本，同时本地Rail消费；原chunk原样yield、不改协议、不按可恢复tool_result或进度推终态。上游deep_agent.py/test_deep_agent.py先RED，模块回归及新wheel/overlay3隔离验收，旧overlay2/共享.venv/uv.lock保留。前一adapter27/27不代签原UI。

**异常实测新缺陷（待修/复验）**：failure run1=20261005-151929-c345af57，真实模型500而source TURN_COMPLETED。当前Core通过answer.payload.result_type=error保留到InvokeInputs.result，不是Core丢错误；仅我方Rail漏读结构化最终结果。取消优先，外层exception或最终Mapping result_type严格为error才失败；不按正文error关键词、内层模型异常猜失败。只改本地Rail、先SDK结果归一/lifecycle/SQLite反例，原UI复验；预热保持正常、用户提交前arm故障。E1定向33/33，full两轮943各1F（授权列表/身份列表为空不同类），待诊断，不签全量。详见native-exception-design，原UI异常/重启尚未签。

**异常恢复下一包（未验收）**：合同native-exception-design。同turn取消后更高sequence完成/失败/等待/开始不覆盖取消及业务正文/数值/关联，事实不删；无turn取消推进当时active轮水位/时间，completed/failed保原态。不同turn仍执行，非取消graph/turn冲突不泛化first wins。先真实H2 RED/最小实现，再原Swarm UI失败/停止、有效sample0、自有进程重启对账；低sequence迟到按原序，单测/开关不代签E2E。

**1005回放限定包最终状态（覆盖本节后续历史“待回归/待正常原UI/Trace token另修”）**：合同见replay-semantics-design，逐轮报告为`docs/tests/observability/jiuwen-replay-semantics-20261005.md`。后端无排除936/936、177 XML、前端98文件828/828及build均exit0；原始Swarm UI新版run2=`20261005-140144-9c2f86da`正常链1/1 exit0。2源事件=2事实、15字段及trusted system守恒、丢ACK去重、1 turn、Trace7/业务瀑布4/模型1/日志2；无图定义不猜路径。原API/Replay已验证缺token/轮次耗时/TTFT NULL及WAITING_SOURCE、实际model，不展示假零/伪规则模式；另13件精选证据已核。既有nullable/取消修正属于保留核验，不冒记本包RED成果。取消真实原UI/异常/重启/sample0、历史false0投影重建、R11按目录CSV和R19独立整包审查仍OPEN，不能由正常链或936例全量代签。

**问题处理与接续**：原UI任务6.03s、session事件区间991ms、Trace E2E6.82s来源/阶段不同，不强求相等。源码自查发现取消后更高sequence的TURN_COMPLETED仍可能覆盖终态，本包未复现该冲突；下一包先明确终态冲突合同并补实际反例，同时补原UI失败/取消/进程重启/sample0矩阵，不只补文档。源缺数/0与Trace token混合JSON已补正，但TTFT真实first-token来源、多模型回合呈现、Trace token分项nullable/边界数值及执行智能体Demo假定仍属后续R11/R13。旧false0投影须基于原始事实另做受控重建，读路径不偷偷改库。源包917与run6为历史有效证据，不覆盖新报告；R00外17待交付（15一期加2后续）、3条件项计数不变。

回放补量来源：列表/详情tokenSource采用TURN_PROJECTION（全部turn已知含0）、SESSION_PROJECTION（无turn的独立会话投影）、TRACE_TELEMETRY（仅mbank-demo旧span兼容）、WAITING_SOURCE（缺值）。名字只描述读来源，不证明历史投影具有可靠事实。遥测补量只取同system span，不因traceId跨系统碰撞合入他域999；10例补测4F先复现来源缺失与碰撞，后最小实现，待扩大回归。按上述合同补测，不扩大目录指标或生产准入。

回归问题跟踪：canonical NULL被legacy summary的0/0ms覆盖使footer假零，5例1F→4文件28/28，保summary-only旧载荷与metadata；最终前端98文件828/828、build21.35秒exit0。后端全量933例1F（其余0E/0跳过），真实token-cost默认时间窗两次now略超24小时；from缺失且to为历史也倒置。新增3例1E后按同一to倒推默认起点，显式区间、ACL及目录24小时门不变，原HTTP授权断言不改；最新全量与原UI以回放语义报告为准，不把首轮失败删去。

1005回放语义包现行补充：合同`docs/plans/jiuwen-resume-20261004/replay-semantics-design.md`。中断后的他作者nullable/取消改动保留，用户确认重叠施工停止；独立H2事实→投影→查询与Trace反例14例6F/0E、前端4例3F。缺数透传NULL、明确0保留、部分未知不求完整总量；只保mbank-demo legacy遥测补量兼容，不给Jiuwen可靠总量借采样span。聚合token用tokens，不把aggregate写成input且output=0，无拆分来源的旧input/output字段NULL。模型用实际response/request属性，Demo L0名称仅本域兼容；span起始差不再冒充TTFT。取消有turn_id关闭指定轮；无turn_id为会话级取消，只将此前active轮置cancelled，已完成/失败不改，不猜最近轮。完整原UI异常/取消/重启/sample0仍独立验收；旧false0投影需事实重建另门，不读时偷偷改库。下方历史轮次“未改/未验”以最新报告为准，不能代签整案。

现基线dev-jiuwen@9349d43；其他作者的在途代码保留，不回退、不切分支。源adapter新增query/result投影与异常钩子须按真实SDK合同核验，不能只用伪ctx单测签业务终态。

1. **外层终态**：模型异常可能重试恢复，`on_model_exception`只记诊断、不写TURN_FAILED。只有外层invoke最终失败才写TURN_FAILED；取消优先判定，事件SESSION_CANCELLED、status=CANCELLED，开始与终态同turn。已安装SDK的`AgentCallbackContext.lifecycle`仅catch Exception，取消为BaseException，因此要覆盖实际finally后置回调；不改共享site-packages。
2. **档④双路治理**：durable SessionEvent直接投递平台、不经过Collector。白名单所有字符串值在outbox持久化前掩码，复用既有Java/Collector四类规则（phone/national_id/bank_card/secret），先掩码再512截断，普通文字/邮箱/订单号按既有口径保留；显式safe_projection不能绕过。原始query/result可以映射，不能生成摘要、补猜token/耗时。
3. **恢复身份**：重投HTTP Idempotency-Key使用持久body.producer与event_id，不使用变更后的进程producer配置。系统归属仍由可信登记与机器认证判定；不是随意跨系统搬移待投队列。
4. **测试和准出**：先真实SDK lifecycle/CallbackManager及SQLite反例，再adapter全目录无排除回归；原始Swarm前端正常链对账新版正文。单测取消/重启不是原UI取消或进程重启E2E，后者及sample0、模型语义真实性仍须独立补证。00和专项测试方案/用例同期同步，不增94/135/SP8正式ID。

问题处理跟踪：四类缺陷反例与结果追加到`docs/tests/observability/jiuwen-native-source-contract-20261005.md`；原生链如失败必须记录真实断点，不签R00全部完成。N.13旧数字/缺口为历史证据，最新状态以本段报告为准。

1005回归追加：worker关库竞态确已复现（close后处理ACK访问关闭连接），必须停止新领取、保留在途ACK落库权并由worker finally关库；close最多等4秒，超时仅延后资源释放。该项先1F，修后adapter全目录21/21 exit0，四条上游弃用警告保留，不压制警告；原UI新版仍待对账结果，不签R00全部完成。

1005基线补正：真实Swarm已78e16175、core源码8089b291，但共享SDK虽称0.1.16、direct_url实际d4ae1819，启动缺TODO_GENERATION_TOKEN_SESSION_KEY。同版本产物也须以commit/hash判版。保留共享环境，构建当前core wheel，只在本仓tmp/test内独立overlay导入；native runner在source登记前校验隔离目录和0.1.16 metadata，prepare核已知API并写实际module provenance。该门1F→runner3/3；默认无overlay仍用安装SDK，不隐式升级。实际模型语义补全的latest-name路径未获完整原生证据，仍待核实，不冒签R00。

1005新版run2真实RED：源和平台turn已含实际输入/输出，但trace_id=NULL。当前Swarm调用core的open_agent_run_span，bank rail仍读旧Swarm registry。增加真实core registry双session并发回调反例1F，再按具体session用resolve_run_root_span绑定；迟到已解绑owner不借其他root。当前SDK无新API时才走旧registry兼容。当前core产物下adapter22/22 exit0。原UIrun3追加实际chat语义/model键→GEN_AI→瀑布的断言，不从名字推模型kind；结果未出前不签。运行产物provenance与回归数字须以本轮报告为准。

1005 run3 FAIL补正：trace守恒已过，实际模型span在查询API属性为空。独立H2 SELECT仅取属性长度及键位置，确认chat/model与otel.events都已落库。TraceQueryService.parseAttributes原按Map<String,String>读JSON，数组令其抛错并返回空Map；改为读Map<String,Object>，原字符串保留，非字符串值JSON文本化，NULL保留，继续原身份alias及治理，既有DTO不变。新增查询行为3F/0E→定向Trace/OTLP/Jiuwen96/96 exit0（含新4例、原跨框架kind14例）；不回退其他作者kind规则。原UIrun4待结果。

同批模型归属整改：Bank rail只补其知道的invoke边界，不在外层回调寻找latest llm.call、不拿进程MODEL_NAME写request.model。真实root带actual-request-model被不同process-default覆盖，反例1F；去掉猜测后adapter复跑。当前core已在模型请求回调写chat/model，旧SDK缺少真实语义时须保持缺失，不能以补值伪造已支持。R00仍待原UI异常/重启/sample0、后端缺数与取消turn状态等子矩阵。R00外清单现17待交付（15一期、2后续）加3条件项，R04已完成、R10延期；N.13旧19/22数字为历史登记数。

1005最终源回归追加：新API存在但core registry无当前owner时，仍允许旧host registry同session精确绑定；两边都缺失不借外国current span。该兼容行为1F→adapter24/24 exit0，模型覆盖反例也转绿。前段“只有缺新API才旧registry”仅为初版实现，已由此处替代。run4仅先收到两Gateway span便断言模型，是等待oracle不足；run5在45秒内轮询真实chat语义到达，不降低正文/模型/父子/瀑布/日志断言。Trace token breakdown独立字符串Map读取仍另列R11，不能以chat语义修复代签token完整性。

1005全量与交付追加：后端最新无排除全量917/917、0失败/错误/跳过、175 XML、BUILD SUCCESS、exit0；包括当前其他作者在途kind/分页测试，不将全部增量算本包。原生runner原被全仓ps1忽略规则排除，可复跑但不可提交；行为1F→.gitignore单文件例外→运行器4/4 exit0，其他临时脚本继续忽略。原UIrun5 1/1，初始快照5条但最终DB确有7条；run6按模型语义及父引用闭合再签最终Trace。本轮不代签长正文512截断以外payload/文件回放、Finance或生产外部门。

1005最终正常纵切片（覆盖上段待run6结果）：run6=`20261005-105417-a0e42158`，原始Swarm UI→真实Rail/SQLite→真实丢ACK代理/Collector→平台事实/API/Replay/Trace/日志，1/1、exit0。源2=事实2、15字段及trusted system守恒、turn1；实际chat语义与本夹具父链闭合后保存最终7 span/业务瀑布4/模型1/OTHER3/日志2。无graph definition不猜路径。源回归24/24、运行器4/4、后端917/917及175 XML均exit0；精选8 JSON和5原页面PNG，报告jiuwen-native-source-contract-20261005及evidence子目录。SDK为当前core隔离wheel，实际module/hash留证，共享.venv不改。

后续整改不因正常链通过而关闭：2026-10-05 已修 Session 缺 token/轮次耗时补 0，以及 SESSION_CANCELLED 不关闭同一轮；列表、详情和前端 normalizer 保持空值，定向测试已过，原 UI 取消链未再签。Trace token breakdown 混合 JSON 解析仍另列 R11。原UI失败/取消/真实进程重启/sample0及工具/多Agent/有状态Rail矩阵继续 OPEN。缺源不得展示测得 0 或推断规则模式，事件时间区间与 Trace E2E 窗口按各自定义，不强制相等。该夹具无外部 parent，闭链 oracle 不直接套生产分布式未知 parent。00/测试件及去重清单同步，不签 94/135/SP8 整案。

## N.15 Studio 一期后端轨 A 实测及接力（1005–1006，R-65）

施工合同见 `docs/plans/jiuwen-resume-20261004/studio-track-a-design.md`。保持用户 backend-only 锁与 SDK0.1.10；不动 Studio 前端、不升级 SDK、不用真实银行或 LLM。v2 Demo 保留历史，新增可复跑 v3 生成器/只读 fixture；第一切片 Start/IF/HTTP/End，不借此签 Code10。

**1005历史问题定位：**run9严格导入与双分支成功，但503摘要丢码；run10摘要已保203007和原因，配置1秒的超时未传SDK真实秒字段。上游本地三文件最小补丁：converter_native.py改写IF/HTTP typed-ref（保护常量JSON）；http_request_comp.py兼容固定SDK的文本解码、非成功HTTP走异常策略及超时秒/毫秒传播；workflow_execution_repository.py解析已有code/message、error_code/message与单数字键结构。源HEAD ba3826e与修改文件hash分别留证，不冒称clean HEAD。此前参考4/4、HTTP6/6、摘要4/4、通用探针8/8是定向结果；当时超时源码修复待原后端复验的状态，已由下方1006 run18补记替代。

问题处理及跟踪：SQLite实际必需表已建出，通用探针撤掉trace_summary方言豁免，并按有效进程配置定位库；无.env本身不是阻断。节点明细含start/finish多行、虚拟empty_node父和NULL child，后续reader仍须按版本合同核拓扑，不从顺序猜边。run18已验证一例evaluation结果与源workflow_execution唯一trace关联；SP-F完整通过仍依赖其余合同。断连/错误输出、资源峰值与全量schema指纹未收口。安装、pytest环境和评测之前未完成的状态均为1005历史快照，由本节1006依赖、测试与run18结果替代；生产身份/query/UI不属于Track A放行范围。用户手动安装接力见 `docs/tests/observability/Studio轨A-手动安装与接力-1005.md`。全部SP、R05/R06及生产准出仍OPEN。

1005安装反馈增量：普通终端coverage7.8.0同样被uv PE更新拒绝，具体OS策略未定因。另新venv用标准pip实装相同coverage并运行coverage.exe均exit0。安装器新增 `-Installer Pip`，独立studio-pip目录，uv仅frozen导出带哈希依赖（含dev、不装Studio项目），pip以require-hashes安装；保pyproject/lock SHA256及SDK0.1.10。两条实际PrepareOnly/非法参数行为测试2F→2/2；整套安装、pip check、SDK/pytest/coverage及原后端仍按手册完整判据分别核验，不用单包成功冒签。

1005首次完整pip预跑在下载阶段为人工接力主动停止（自有worker，exit-1），不是PE再次失败；缓存/日志保留，后续每次日志时间戳隔离。该历史状态由本节1006完整哈希安装与fresh检查替代，不再作为当前等待项。

### 2026-10-06 复验结果（覆盖本节1005所有“待安装/待pytest/待原后端复验”历史状态）

完整哈希锁依赖现已安装到独立环境 `tmp/test/studio-pip-20261005/backend/.venv`。fresh pip check 为 `No broken requirements found`；Python 3.12.13、openjiuwen 0.1.10、pytest 8.3.5、coverage 7.8.0 与 coverage.exe 均实测可用。用户无需再次安装。依赖READY只解除环境前置，不代表SP或生产接入通过；安装日志与复跑结果见 `docs/tests/observability/Studio轨A完整依赖与原生后端复验报告-1006.md`。

run18从固定上游 HEAD `ba3826e6ecc365275f390f07e21a91bc3844a39d` 归档后，显式叠加10个有SHA256的审核补丁；不是干净上游工作树。Studio原始后端实际启动于隔离SQLite/Chroma、loopback随机端口，frontend_started=false、llm_used=false，结束后owned_process_stopped=true。manifest记PARTIAL_PROBE_PASS和10条probe检查，覆盖认证/strict导入负例、实际review与balance分支以及503/timeout/坏URL失败路径；资源峰值、完整schema fingerprint、SSE断连/错误输出仍未齐。

SP-F新增实际评测回链证据：使用PatternType.ROUTING数值0；评测结果passed=1、total_results=1、success_rate=1.0、task_pass_rate=1.0、score=1.0。数据库结果trace_id等于实际源workflow_execution.trace_id，且唯一命中一条finish源执行。补丁保留TraceResponse转换后的component_type与trace_id，并让evaluation使用真实源trace_id；测试修订只校正既有converter测试夹具与稳定错误片段。

2026-10-06重新运行：本仓8个Studio适配测试31/31；上游PatternValidator 21/21；上游Native Converter 17/17；pip check与coverage启动器检查通过。两组上游pytest分别起进程运行；一次合并收集报openjiuwen.core解析错误，不记合并套件通过。受依赖缺少源码路径/DB_TYPE影响的直接pytest失败属于命令前置遗漏；设置隔离PYTHONPATH及SQLite/Chroma配置后本地测试通过。原始输出位于 `tmp/test/studio-pip-20261005/recheck-20261006/`。

**以上为1006历史快照，SP整组状态已被下方1007增量替代；生产限制不变。** 当时只关闭安装及局部探针，SP整组仍OPEN。工作流轨mode=0不计生产口径，会话键缺失仍按 `WAITING_SOURCE`，不得由trace_id推Session Replay。

### 2026-10-07 探针收口及独立复验（R-69/R-70）

run22/run23原始manifest均14项，SP账本8/8为BACKEND_PROBE_PASS；manifest仍用PARTIAL_PROBE_PASS，描述非生产范围，不是失败。独立run19=`tmp/test/studio-pip-20261005/run19-20261007`同样14项/exit0/owned_process_stopped=true。两轨SQLite指纹与run22/run23逐位相同：agent=`c925b50dd13a8d225b08320bf89cd9c4cad73fdfb4359032c3e3e26348342e23`，workflow=`d07c3998d7139e7815657d3dc919c83819496c2f5f9dc0ec7bc07e8cd7dc9f6c`。run19进程树RSS有效采样205次、0错误、peak363003904字节；run23有1次采样错误，不能把run22的“0错误”冒用于它。只记录本机资源，不外推容量SLA。

SSE执行中断连已真实发生、读到1344字节、无terminal，后端存活、重跑另落finish行，缺token/坏token各401且不落执行行；依据R-69只强制“不伪finish”，不钉死零行。源当前取消/断连不落审计行是上游缺口，补interrupted行另需产品裁决。不改上游权限或客户端连接行为。测量/读库测试3/3，读SQLite连接用closing真正关闭句柄；context manager只管事务，旧用法会留Windows文件占用。

SP8后端门已闭合；Studio生产DB、mode=1、可信身份/跨系统ACL、reader/query/UI接线仍OPEN。R05不再是安装/八探针待做，R06不能以本项代签。正式OJ94、T0135不由单测数量转换成PASS。详见复验报告及SP账本。

## N.17 四包接续与 Java 同会话关联补正（1008，R-73）

执行合同及测试子检查见 `docs/plans/jiuwen-resume-20261004/four-pack-acceptance-1008.md`，沿原ID，不增94/135/SP8。其他AI暂停后接管当前Java增量，当前构建不代签整链。

原Demo真实HTTP及SSE首跑均已ACK/SENT，但事件无trace_id，不能关联已有Trace。HTTP filter只将根Span置入精确conversation桥，不把它置入执行线程局部；装饰器原Span.current单读因此丢关联。整改：请求开始时捕获同conversation的HttpContextBridge精确根Span trace ID；启用桥但该conversation缺项时不借其他current Span，保持缺源。SSE保存捕获值到终态回调，桥退休或其他线程不能改变所属；禁最长前缀猜关联。未启桥的原直接调用兼容合法current上下文，不生成伪ID。事件生产body/投递幂等及正文边界不变，Java outbox当前仅终态/时长不宣称完整正文。

新增行为反例须覆盖HTTP/SSE精确桥、foreign current、桥缺项及SSE回调前桥退休；定向RED后修、全扩展回归及原Demo真实二路径/browser复验。无upstream graph definition仍明确无图，不按span顺序猜动态路径。测试设置真实平台端点时必须检查实际ACK/SENT，不得sleep后无断言通过。

R11独立Collector file支路在平台映射前捕获真实metrics，同批转平台；只对当前原UI产生样本核同窗count/sum/buckets，无样本/无目录项不造值。R13撤权/晚到/异常矩阵与完整逐案仍待本轮执行；生产外部门不因本地夹具通过而签收。

## N.16 手工入口安全与操作交付（1007，R-70）

### 1008 接续合同（R-72，覆盖本节旧“真栈受端口占用待验”状态）

手工 launcher 的地址声明、Vite `VITE_BASE` 与 React basename 必须一致为 `/obs/`。实际旧入口未设 VITE_BASE，原UI业务对账通过至Trace API后，`/obs/session`误回总览；现显式设`VITE_BASE=/obs/`，不能以页面HTTP200签收。停止/重启仍先核所有PID/path/startUtc，同一账号库保留，账号文件SHA不变；本轮全量身份核实旧栈停止、新栈READY7/7，四角色登录/退出和正常原Swarm回合5/5已复验。

### 1009 接续（端口与 UI base 归一；覆盖本节"一致为 `/obs/`"的取值）

本节"地址声明、`VITE_BASE`、basename 三者必须一致"的**形态不变**，但**取值按部署形态分**：本机是"独立端口"形态，三者归一到 **`/`**（依据 `observability/frontend/src/main.jsx` 自有口径："本地开发 / 独立端口 / 子域名根路径 ⇒ `BASE_URL='/'`"）；`/obs/` 只保留给**云端 nginx 路径前缀部署**（`vite build --base=/obs/` 注入），不经过本机 dev server。手工栈端口同时归一到观测平台**产品默认值 9090/9092/8765**（`observability/backend/src/main/resources/application.yml:65/134`），撤销此前 `19091` 与 `MANAGEMENT_SERVER_PORT=0` 两处人为覆盖 ⇒ 两栈由"端口隔离并存"改为"**同端口互斥**"，互斥保护落在 `Assert-PortFree` 的占用检查（不再走 `$protectedPorts` 的 throw）。栈启动已接入 76 的 `-IncrementalBuild`。

登录测试必须等真实POST成功、SPA离开登录态后再查me，不能因点击后“登录中”的401误判账号失效；不重置口令。真实登录凭据只在内存，禁止storageState、网络trace或凭据截图入证据。

R13分两层验收：会话/Trace/日志按精确systemKey、producer、session/trace ID对账；总览、指标、洞察按授权系统、目录ID、定义、单位、样本和同一窗口核对。聚合页未直接展示某sessionId，不能单独判为串域或同业务失败；聚合值不能要求等于一条Trace区间。七Tab须使用真实UI取得的同一snapshotId/window/appliedSystems；等待各页实际收窄查询后截图，不以路由/空壳可见签查询通过。缺源保持WAITING，不造零。

首轮矩阵点击被Ant Select标签覆盖，第二轮错误只查meta而忽略列表data.applied_systems，均属于测试oracle补正。再跑暴露漏斗Tab中心点击一次未激活，失败证据保留；使用可见左侧图标/文字位置复跑并做三次重复，不force-click、不触发JS业务函数。该限定矩阵不代签窄屏全部交互、撤权/晚到响应、业务失败与技术根200状态提示、部分父链/零采样降级或R11指标双跑。

最新源码21个instrument的名称/kind/unit可用`native_metric_inventory_test.py`复核，Maven disposition/reconciliation/key定向7/7；只证明源目录/映射治理，不证明原生运行值双跑。正式OJ94/T0135逐案签收需独立证据，不能按单测数量折算。执行结果和遗留见《Jiuwen新版入口与页面矩阵验证报告-1008》，下文1007阻断保留历史。

1008最终增量：原Swarm正常回合2源=2事实、Trace7/业务瀑布4/模型1/OTHER3/日志2；catalog等96/96实际DOM后，矩阵重复3/3，每轮12面、实际查询20/20/19、JS异常0。19入口/runner/测量/源目录回归含2 subtests；账本生成器汇总写死全未填缺陷2F→8/8，汇总由判定派生且SP不计生产PASS。正式只新增OJ-METRIC-01/02、OJ-E2E-08，OJ94 PASS5/历史BLOCKED3/未填86，T0135 PASS1/NOT_RUN1/未填133、SP8限定后端8/8；14/237对应限定通过，不是全案准出。首轮骨架/点击失败保留，完整窄屏/中心点击/撤权/异常降级和双跑仍待。40件首批精选证据扫描0命中，后续最终日志终检另记。

收尾运行观察：现存旧格式manual-current已可读取、身份核实7/7存活（manual-20261007-190212）；后端健康、观测/obs/及原Swarm页均HTTP200/exit0，服务保留。覆盖下文当时“无记录/归属待确认”的观察，但不代表本轮补丁后新启动/新停止或业务E2E已通过；完整入口验收仍待，详见1007报告。

合同及测试设计见 `docs/plans/jiuwen-resume-20261004/manual-stack-design.md`。保留 `restart-jiuwen-manual-stack.ps1` 已有固定本地观测库/四角色账号，新Swarm workspace；它不是自动化run-b1的新库/改密流程。首次口令仅留ignored `tmp/test/jiuwen-manual-durable/accounts.local.txt`，不可进入聊天/仓库，不是生产账号交付。

本批补status只读、Task6内隔离StatePath（仅status/stop，拒绝reparse point）、start不覆盖已有pointer、保护/重复/原生端口校验与占用检查前置。停止先核全量PID/path/startUtc、不符拒绝且保pointer，再逐项复核只停自有树。JSON日期字段按UTC round-trip归一，修复真正自有进程误拒停。启动phase=STARTING并逐进程写pointer，成功改READY；错误清理复用身份门。SDK覆盖层显式指定、本仓tmp/test/0.1.16 metadata受限，默认不升级共享环境。脚本增加精确git白名单，其运行账号/DB/日志仍ignored。

问题处理及跟踪：前版测试错套自动化环境凭据合同，且未对隔离StatePath是否受支持设门，红灯不作为“原实现无身份保护”结论；改后先安全拒执行旧入口再RED。实际matching-owned-process用例1F→日期归一→8个入口行为用例与3个测量、6个原runner回归共17/17、exit0；语法exit0。当前19091/18766存在其他服务，未盲停/删库、不再跑新真栈；完整启动、持续登录/原Swarm前端及停止端口释放为本入口后续运行验收，不以17条隔离测试代签。复跑与人工方法见四形态指南及1007安全报告。无提交推送。

## N.18 原始指标双跑的目录边界补正（1008，R-74）

真实Collector原始支路已捕获原Swarm指标，但请求计数在平台拒收账本为NAME_MISMATCH：profile只给ID而未改名，不能声称已摄入。按现有目录显式rename：request.count到ai.agent.http.request.count、skill.call.count及skill.error.count到ai.agent.skill.call.count、skill.duration到ai.agent.skill.duration。保instrument/名称/固定维度校验，只在合法已映射COUNTER且目录单位1时允许规范UCUM纯注释单位（如{request}、{call}）归一1；{request}不能变{token}，时长仍严格s/ms。

旧request.error.count→RUN-002{result:error}作废：当前RUN-002为TIMER/ms，不是错误计数。此来源保WAITING_CATALOG_ID，不扩充96项目录、不偷占其他ID。source inventory仍21：映射7、未映射14、profile分支检查8；运行是否实际有样本另判。token仅input/output对应RUN-011/012；cache_read/cache_creation/reasoning与目录固定标签不相容，先明确未映射，不以弱profile单测代签这些变体。

真实目录RED又确认AGT-016/017当前status=WAITING_SOURCE：三个skill来源只是profile候选，目录硬门仍拒实时摄入。7个候选中仅4个来源有实时目录落点；Skill需补开始去重/终态时延事件证据并走目录发布流程，不能在本包修改status来造AVAILABLE。disposition同步catalog_gate，双跑逐行写CATALOG_GATED而不是缺源/零值。

开发/测试详单见four-pack-acceptance-1008的R-74：先真实profile→目录边界RED，修后全量、原UI新样本、同源批次事实及API同窗count/sum/buckets/维度双跑。累计来源序列必须独立，若投影丢维度导致跨序列差分需单独修复，不改期望伪PASS。旧70 B2和本件8/13/9表述保历史，以N.18/00 R-74为准；缺目录及缺源不写测得0。

## N.19 累计来源序列隔离（1008，R-75）

原Swarm真实双跑证明不同原始channel序列投影为同model标签后，共用previous导致累计值反复累加：独立原值2，API为14。不是容差问题。保留目录固定维度，不将session/channel等高基数或敏感原标签暴露为查询维度。

落点：MetricObservation/MetricFact增加可空source_series_key（64位SHA256）。OTLP解析在profile改名/固定标签/目录裁剪之前，对资源属性、scope名称/版本、原始metric名称/单位、原始point属性的确定性排序JSON计算摘要；不含值、采样时间或累计epoch。指纹追加摘要保证两个原始序列同时间同值不误去重。SQL同一治理维度内按此私有键分别保baseline/previous和reset，再合并增量与桶，均值按总sum/count，不平均分位数。摘要不进入MetricPoint/API标签，不存原始敏感属性明文。

旧NULL键兼容原聚合，但不能恢复已丢原始维度，历史受碰撞窗口不得宣称精确双跑；不猜填、不删历史、不自动重放。新库DDL及H2幂等追加可空列，MySQL现场迁移仍另门，不能用H2代签。回滚代码保留该列；回滚会重新出现旧错误，只能暂停受影响累计指标摄入/精确结论，不宣称功能安全回滚。

升级切窗追加硬门：同一治理系列的同一计算窗口内同时出现旧NULL累计点和新key累计点，返回UNAVAILABLE、source=sql-source-series-cutover、空points，不能两代相加。等窗口全部进入新代后恢复，旧事实原样保留。withSystemKey/业务事件基础指纹仍不变，OTLP点因R-75加入真实来源摘要而有新指纹；旧T0 FP-03“所有OTLP升级指纹不变”在此适用边界作废，不靠指纹相同来掩盖误去重。

测试先RED：同治理标签不同原属性/资源/scope、同时间同值去重、重复累计输出、每序列独立窗口baseline/reset、直方图总量/桶/分位、原标签顺序无影响、不泄露高基数标签及旧NULL兼容。定向GREEN后全量，再新启动原应用采新指标独立支路对账，不用受污染旧窗口或改oracle期望签收。

## N.20 Trace技术状态与业务终态分轨（1008，R-76）

R13页面整改：HTTP根200/OTel OK只能证明技术状态，不能盖过可靠TURN_FAILED或SESSION_CANCELLED。新增businessStatus/businessStatusSource独立字段：仅可信system/producer/session且精确trace唯一turn的已存终态可供给；缺源/多turn歧义均UNKNOWN/WAITING_SOURCE，禁止借最近时间、裸sid、foreign producer或Span成功推断业务完成。旧技术statusCode保持原意。

结构完整性独立给telemetryCompleteness与missingParentCount：在已授权原span集合中，存在非空非零但未收集的parent为PARTIAL；无缺父也只NOT_PROVEN，不宣称采样完整。前端保树/瀑布/图；显式提示“部分链路：缺少父Span”，不补伪节点/边/图定义。有新businessStatus时显示业务失败/取消/完成/执行中/终态缺源，旁列技术状态；旧无新字段响应保持既有Graph WAITING_USER等显式outcome兼容。

先后端反例与组件RED，再修读投影/UI，不改原事实状态。实际原失败/取消/sample0及部分链路浏览器矩阵另取证；恢复成功的重试不能仅因子Span错误被判业务失败。

## N.21 Java摘要当前增量与复验（1008，R-77）

暂停前的Java摘要增量已经进入工作树及本机Maven仓，但没有进入16:05验证的Demo旧产物。旧“只写duration_ms、不含正文”用例与00现行摘要口径冲突，最新全扩展464例中2F，不能忽略。保留该增量：只输出input_summary/output_summary，四类PII在入SQLite前掩码，单项最多512字符；不是完整上下文、trajectory或银行receipt。更新旧断言为掩码后普通文本保留，并增加四类PII、边界截断、失败传播反例。SSE观测缓冲最多4096字符，保持可见文本delta原空白/顺序，不给每chunk插换行；所有原chunk照常转发给业务消费者，摘要缓冲满不能中断主链。4096是本地资源上限，不等于平台完整正文存储限制。

新摘要测试和真实原HTTP/SSE都必须检查源outbox、safe_projection、平台turn与Replay同文，不能仅检查contentAvailable布尔或打开对话框。先全扩展回归/install，再强制重打fatJar并核内嵌extension SHA；旧产物通过保历史但不代签最新源码。Java原日志若仍无源信号，应明确WAITING_SOURCE，不从session事实伪造普通日志；后续日志出口需源侧真实采集，Run View无上游定义继续无图。

## N.22 七仓组件级BOM补正（1008，R-78）

实际Runtime和Studio没有根版本，不能用子项目任意一个版本替代仓库版本，也不能因为根未声明就丢掉真实版本证据。只读BOM升级为schema 2：保留version=UNDECLARED，version_scope=components；manifest_status=RECORDED_COMPONENTS只表示规定的组件清单齐全，不表示根有统一版本、兼容已通过或远端同步。JSON及Markdown同时列组件相对路径、声明版本和源文件SHA256。

组件范围固定、可审：Runtime为foundation、service、management以及applications内的a2a_service、agent_runtime、runtime_capabilities、versatile_adapter、manager/identity_center、manager/manager_server九个pyproject；Studio为backend/pyproject.toml、frontend/package.json、plugin_server/pyproject.toml、sandbox_server/gateway/pyproject.toml、sandbox_server/sandbox/pyproject.toml五个。不递归抓examples或依赖模板，不运行项目代码，不构建/启动Studio前端。任一必需组件不存在、无版本或越出仓目录均不得RECORDED。未知仓仍缺根版本时保持INCOMPLETE，不用Git tag或commit冒充包版本。root版本正常仓保持原行为；Python根版本/远端tag双处披露不变。

remote状态独立：有DRIFTED则总体DRIFTED，无漂移但有REMOTE_UNAVAILABLE则总体REMOTE_UNAVAILABLE，只有七仓实际IN_SYNC才能称IN_SYNC。网络失败不能证明同步。测试先对真实临时组件文件和缺失/无版本/外逸反例RED，再工具全回归及七仓只读复跑；OJ-BOM-01须读齐组件证据才能签，兼容用例OJ-BOM-04/05/06仍独立，不由清单工具代签。

## N.23 页面几何与取证收敛（1008，R-80）

四包截图自审发现：1280px的缺父Trace同时显示业务缺源、技术状态和完整性时，旧nowrap顶栏会将身份文字挤入状态chip。修顶栏允许按完整控件换行、身份文字不挤压、状态chip不拆字；不删系统/业务/技术/完整性证据，不改变树/瀑布/动态图。现有PARTIAL子检查追加1280/900px真实几何断言：身份与状态/指标/操作组无矩形重叠且不越视口。先新断言RED再CSS修复，前端全回归/build及实际浏览器复验。

窄屏七Tab原操作与查询证据有效，但截图有lazy加载Spinner，不能签内容已收敛。测试需等当前pane可见且Spinner归零、内容非空，再关更多菜单截图；不改产品查询/加载逻辑来加速取证。保留原失败/中间截图。R13完整矩阵仍不由这两项代签；各最终报告列精确执行范围。

最终限定结果：scope-layout-retest-final-1008.log为24/24、3.7m；1280/900身份/状态组几何通过，窄屏消Spinner后1/1、16.4s。前端全量99文件843/843及build exit0。上一轮23/24的L8-03固定fixture已移出第一页，实际快照无越权；改为现有session.id查询定位后复验，不删历史、不改产品分页或身份要求。

问题处理及跟踪：R19-OTLP（P1）原始序列摘要仅覆盖当前DTO标量与scope名/version；array/kvlist/bytes AnyValue和scope attributes尚缺，须真实JSON→SQL反例后完整canonical或明确拒收，并安排版本切窗，不能外推通用OTLP通过。R03-A2A（P1）Java根测试保留S-21取消例禁用；当前A2aJsonRpcController无CancelTask路由，原取消整链未签。下一包按原端点→可靠取消事实→平台终态及迟到防覆盖补齐，不借普通HTTP/SSE、内部callback单测代签；Java真实日志/graph缺源独立保WAITING_SOURCE。两项由四包报告§5与去重清单跟踪，非外部环境阻断，也未进行独立整包复审。

上段为四包结束时历史快照：静默漏字段由N.24明确拒收守卫限定封住，取消路由缺失由N.25协议子包补齐；通用类型支持、可靠取消整链及日志仍待，不由两个小包推导整体关闭。

## N.24 原指标来源身份拒收守卫（R19-OTLP，1008，R-81）

本小包选择N.23允许的明确拒收路线，先阻断静默来源碰撞，不新增通用AnyValue摄入能力。DTO保留“不支持字段出现”的布尔证据，不存原值；资源/数据点中的arrayValue、kvlistValue、bytesValue或未来未知AnyValue字段，以及非空scope attributes、非零resource/scope droppedAttributesCount均拒绝该来源点。多scalar oneof、重复/无效属性key同样不能取最近值后散列。empty AnyValue、空字符串、0、false与无scope属性的既有标量输入仍保持来源v1合同。

统一在sum/gauge/histogram进入任何可靠或legacy写入之前校验；raw RAG histogram不能绕过。记UNSUPPORTED_SOURCE_IDENTITY拒收台账，不记录属性key/value或原始正文。同批合法点继续摄入，拒收点不得写metric_fact、metrics_agg或Redis。已有HTTP parsed表示遍历点数，不表示成功写入数；本包不扩展为标准OTLP partialSuccess接口，不由HTTP200代签合法摄入，查询拒收台账另核。真实JSON反例使用ObjectMapper→实际parser→H2/SQL与持久拒收行，不能只测DTO getter。

来源摘要算法/64位长度/指纹和schema均不变：通过守卫的标量仍用原v1，故无新算法切窗；旧NULL与key混窗拒绝合同继续。历史未支持输入可能已碰撞，不能由本修复倒推历史精确或自动回填；无原始来源证据的旧窗口仍不签。未来完整AnyValue/scope canonical摄入另做版本化摘要与累计切窗，不直接开启。本包关闭目标仅为静默漏字段风险，通用类型支持继续待办。

验证次序：资源/点各三复合类型、scope属性/丢失属性、重复key/非法oneof、合法标量反例→RED→守卫；同批有效点保留、raw RAG、legacy零写、v1键稳定及原7来源隔离回归；后端无排除全量；重建自有后端后原Swarm UI新回合及新原始支路双跑。测试方案/用例沿OJ-METRIC及TC-FP/KEY原ID追加，不增94/135正式基数。此段为开工合同，最终以专项日志/报告补记，不先签收。

1008最终限定执行补记（覆盖上一句开工未签状态）：真实JSON→SQL初始15例14F/0E，守卫后定向35/35；追加分支后守卫20/20，无排除后端982/982、184 XML、0skip及package成功。真实HTTP旧版本9输入误留4事实RED，重建后1/1仅留合法1事实值2、持久拒收8条，parsed=9仍为遍历数。新normal栈run214257，原Swarm及四角色5/5、五页七Tab1/1、新第一精确5m独立指标973源点/79匹配/0失败；13件精选证据与可复跑方法见[来源身份守卫报告](../../../tests/observability/jiuwen-source-identity-guard-20261008.md)。作者限定自审已做，独立整包review未做；只关闭R19静默漏字段子缺口，不签通用AnyValue/scope支持、标准partialSuccess、旧碰撞窗口、客户Collector或正式229案增加。N.23的两个P1为此守卫前快照，Java原CancelTask/日志仍待；不删除历史反例。

## N.25 R03-A2A 原协议取消入口接续（1008）

先执行既有N.23缺口的协议子包，施工合同见`docs/plans/jiuwen-resume-20261004/java-cancel-route-1008.md`。本机runtime dev-jiuwen@2e8be0d5/revision0.1.3，SDK1.0.0.Final实物签名为onCancelTask(CancelTaskParams, ServerCallContext)，不按检索返回的1.3文档升级或复用TaskIdParams。params.id非空字符串/metadata对象合法后，沿既有selectTarget与selectedHandler分发，保AuthorizedResource、host边界和SDK未知/不可取消错误，不额外取得执行配额。

本子包先真实controller JSON RED，修parser/controller后定向及无排除app全量。只签协议边界，不签原HTTP/SSE取消整链、可靠取消事实或迟到防覆盖。代码审阅发现下一层：SessionEventStreamObserver把onComplete无条件记success，outbox当前仅TURN_COMPLETED/FAILED布尔终态；可靠取消须另加明确状态，不能让取消后的完成回调补写成功。后续真端点→实际Task取消→同trace可靠源→平台→UI，并重打fatJar核app/extension来源；真实日志与无图仍另门。此为开工合同，不提前PASS、不增正式ID或放宽生产门。

边界补测：现有executor与stream registry按context/conversation取消；同host多task的目标隔离尚无原应用证据。下一子包加入同conversation旧task/新task及并发反例，TaskNotCancelable不得影响其他active执行；若handler串行门拒绝某组合，以真实证据明确适用范围，不凭推断删用例。取消协议子包不变成生产取消准出。

最终限定执行（覆盖本节开工未签状态）：controller/JSON 8F/0E→定向44/44；app最终682例0F/0E/7skip（675实际通过）、116 XML及package exit0。首次681例漏编新增host方法，不代签；强制重编的XML确含8个协议方法及真实HTTP跨host取消方法。制品3新反例RED→6/6，真实普通package触发STALE_APP，强制重打Demo后app及extension双散列一致。原Demo最新HTTP/SSE正常链和取消负例合计3/3，源/fact/turn各1、3span、Replay同文，日志0/图缺源仍不造。19件证据及复跑方法见[Java取消协议报告](../../../tests/observability/jiuwen-java-cancel-route-20261008.md)。JDK17虚拟线程4子例及未提供Redis3子例跳过不算通过；两轮Surefire退出30秒超时另待诊断。作者限定自审不代独立整包review，正式229案判定不变。

## N.26 Java可靠取消及Task隔离（1009，R-83）

按`docs/plans/jiuwen-resume-20261004/java-reliable-cancel-1009.md`先RED再最小补正：明确CANCELLED可靠终态、已有可信A2A taskId对应turn_id、task级flag/compare-remove不调用conversation级取消。保reset/shutdown广域取消语义。取消后late完成/错误不成功，SQLite重试body不变，原Demo实际Task→源→平台→UI分证据。无活动stream的query/退休Task先TaskNotCancelable，不能假称支持同步取消；后续须独立执行终止合同。interrupt不伪造graph事件，日志/JVM/生产门另验；此为施工合同，不提前改正式账本。

1009补正及限定结果（覆盖上段开工/下方历史未验状态）：取消投递成功才提交task本地flag/verdict；SDK emitter CAS早于enqueue，execution-side取消投递失败经专用异常、同task/context原授权queue的新emitter补偿FAILED，补偿再次失败显式传播，不能直写TaskStore或返回伪成功。Observer同步裁决、实际delegate取消优先，CANCEL转发失败不能冒充可靠取消。query只认实际QueryResponse顶层_cancel，不扫描默认raw正文；受支持hook正例与raw负例分开。MVC completion/WebFlux dispose不是取消，以原子ACTIVE/COMPLETED/FAILED/CANCELLED状态先终结再关闭；真实断连仍取消。

平台同turn或无新任务的SESSION_COMPLETED不覆盖cancelled，事实保留，新task真实完成仍可完成同session；不是全session first-wins。原Demo实测活动WORKING及模型started→CancelTask/GetTask/SSE CANCELED→释放依赖产生迟到回调→SQLite SENT→平台SESSION_CANCELLED/同task turn与Replay；同context下一task完成，旧task重复取消拒绝且零旁路，2源=2事实=2turn。原生验证为先后两个task，两个同时活动task隔离由真实线程/SDK单测证明，原生并行尚待。

JVM旧两轮dump根因落Tomcat通配地址关闭枚举网卡；仅测试资源server.address=127.0.0.1，不改生产绑定/优雅停机，不放宽Surefire超时或kill作成功。最终app696例、118 XML、7skip（689实际通过）；extension487例、77 XML、5skip（482实际通过），旧S-21恢复为真实HTTP/SSE执行并核活动、SDK终态、配额释放及新请求result。两模块无排除install均exit0，无退出超时warning；Demo14/14重包，实际app/extension内嵌双SHA及最终5例整链以[1009报告](../../../tests/observability/jiuwen-java-reliable-cancel-20261009.md)§5为终检权威。新normal栈原Swarm/四角色5/5、五页七Tab1/1；不重签未变前端全量历史基线。

问题处理与跟踪：独立整包及专项复审发现的取消竞态、typed query、平台覆盖、execution-side补偿已在限定源码/测试范围关闭；不是生产批准。Java真实logs查询仍0，下一包按[java-native-logs-next](../../../plans/jiuwen-resume-20261004/java-native-logs-next.md)先源端opt-in固定边界日志→实际Collector→平台/API/UI/ACL，不造正文或trace。无活动stream的外部取消、INPUT_REQUIRED等待、原生同时活动Task、callback前崩溃、持续基础设施失败、上游图定义与用户/token缺源保持开放。正式55 PASS/150 NOT_RUN/24 BLOCKED及SP8仅后端不变。

最终独立S-21判据补强：旧finally先release再quota0及reader.ready=false不能证明取消释放/EOF，属于测试漏判，不再代签。改为真实活动/permit=1、依赖闸门仍关闭时收到CANCELED且有界读到EOF、quota0/后续请求真实result，finally才release；读worker有界退出。定向1/1、最终无排除extension仍487/5skip，Demo/5例末次以1009报告§5为准。Windows跨盘classpath启动dumpstream仍有既有提示，与退出线程.dump/30秒强退不同，不为清警告盲改argLine。

### N.26.1 2026-10-15 原生可靠性E2E隔离入口核验

本次仅做运行入口与测试合同预检，没有启动Java业务进程、Collector或ACK代理。合并复跑Spring原生启动参数、停机复核及事件对账合同23/23通过；Java本地/模块合同预检此前记录123/123，但均不替代原生并行、非流式跨会话、持久终态ACK丢失后重启恢复的实际整链。

**环境事实**：`scripts/observability/verify-jiuwen-java-demo.ps1 -ReliableCrash`读取`tmp/test/jiuwen-task6/manual-current.json`，并使用共用观测库H2路径；可靠事件、Trace和Replay会写入该平台。当前9090/8765共享栈和手工业务/Collector端口均在监听，owned副本19490/19492/19465已停止。本次不改pointer、不重启或写共享库。测试日志为ignored `tmp/test/native-contract-regression-20261015.log`。

**施工边界**：下一次原生整链必须有独立owned H2、后端与Collector地址、专用测试端口和独立身份/producer准备；不得通过重写`manual-current.json`、复用共用H2或把OTLP指向现有Collector制造“隔离”。实施前先给出独立运行入口及清理身份合同，并以行为测试验证共享URL/端口拒绝、用户pointer/账号库不变、仅停止本轮自有进程。正式运行再合批验证原Java Demo页面、同会话双Task并发隔离、跨会话非流式请求及硬终止后的稳定事件重投/唯一平台事实和Replay。上述实现路径尚未开始，正式验收状态与TC-REG-03判据不变。

### N.26.2 2026-10-15 隔离原生可靠性整包与请求级Rail整改

N.26.1的“隔离入口尚未实现/未执行写入E2E”是早期状态，以本节为准。新`run-jiuwen-java-reliability-isolated.ps1`及Task6子runner已采用专属新H2、后端/UI、Collector、模型与ACK代理；不读取或改写manual-current。基础run `20261015-195815-c03280ae`原Demo UI/HTTP/SSE 3案和终态ACK丢失硬终止/重启2案通过。

**问题处理及跟踪记录 JAVA-RAIL-1015**：合批run `20261015-201908-3b1ada82`原UI/HTTP/SSE 3/3，活动取消与跨会话非流式通过，同会话并发Trace父链检查失败。模型计数2及两个working Task证明真实并发；SQLite两条SENT事件traceId不同，但两组chain/llm Span落在第二个HTTP Trace下。根因是默认handler仍通过conversation桥选Rail父Span，且SessionFilteredAgentRail只按sessionId匹配，不能区分共享Agent上同sid双请求。

整改遵循[请求级Rail施工及测试合同](../../../plans/jiuwen-resume-20261004/java-request-rail-isolation-1015.md)：从可信ServeRequest观察载体取得父Span；请求独立Session配置携带内部请求标识，Rail同时匹配会话与请求标识，不写共享业务state、不从客户端metadata取身份；旧Rail构造器保持兼容。先hook交叉命中/缺失标识/可信父Span反例，再扩展全量、Demo重新打包及四SHA守卫，最后整批8案复验并核自有进程清理。当前整改进行中，原失败不删；正式164/41/24及TC-REG-03不变。

第二轮`20261015-221656-d6e56eb7`进度：请求级修正定向23/23、扩展535项0F/0E/5skip，Demo重包及四SHA一致；原UI/HTTP/SSE 3/3、活动取消/跨会话非流式2/3。同sid案已不再串Trace，取消任务的GEN_AI却有缺失chain父引用；绑定close在业务取消返回时立即unregister，后台AFTER_INVOKE丢失。追加有界退休合同：仅新请求级Rail在活动invoke未结束时延后注销，所属回调完成即移除，foreign回调不释放；回调缺失时最多60秒daemon兜底移除，取消不等待、不补造Span。超时/晚回调只注销一次，取消定时任务从队列移除。修复进行中，原失败保留，整包和正式账本仍未签。

最终限定收口（2026-10-15，覆盖本节前述阶段“整改进行中/未签整包”）：请求级标识与取消退休修后定向25/25；扩展无排除537项0F/0E/5skip（本次执行80 XML，532实际通过），Demo强制重包及四SHA一致。最终独立Task6 run `20261015-223725-059d9694`原UI/HTTP/SSE3、活动取消/同sid双Task/跨sid非流式3、ACK丢失硬终止前后2，合计8/8且runner退出码0。停机后10源Outbox=SENT、10 Inbox=PROCESSED、10 Fact逐event/复合身份/turn/序号/Trace/终态匹配；8会话/10 Trace。并发日志源4=库4=API4逐字段一致。7自有身份结束、17输入SHA同，9090/8765原PID及manual-current SHA同。详[专项最终报告](../../../tests/observability/jiuwen-java-reliability-isolated-20261015.md)与精选manifest；原两个E2E失败run保留。

结论限定默认OtelJiuwenCoreAgentHandler；非默认JiuwenCoreAgentExtHandler.bindOtel仍经conversation桥选择父Span，其每Task独立Agent路径尚须精确请求父Span/取消收尾原生核验，列下一包，不外推本包结论。未发布graph.definition继续collected/WAITING_SOURCE；业务中途未落终态的崩溃恢复、遥测无损、真实银行receipt、完整TC-REG-03与最终独立整分支审核仍OPEN。OJ-JAVA-07补强证据但不改判定，正式164/41/24不变。默认60秒宽限后触发daemon兜底注销，不作为系统休眠期间的墙钟时延保证。

### N.26.3 非默认 hosted 入口续修（2026-10-15）

以[java-hosted-request-isolation-1015](../../../plans/jiuwen-resume-20261004/java-hosted-request-isolation-1015.md)为本包施工及测试合同。Ext handler的AgentManager可选，不能把所有入口视为per-Task独立Agent；即使独立Agent也不能用conversation桥决定精确父Span。改用可信请求观察载体和独立Session请求标识，保留实例本地egress/audit/carrier。hosted缺载体不借桥/ambient Span；非hosted旧/query无HTTP载体时保兼容独立root，不虚连HTTP。

问题处理 JAVA-HOSTED-1015：开工指纹核对17输入仅OtelRailBinding不同于上包最终清单，当前旧文件缺4参数重载导致默认handler编译失败，java-hosted-baseline-red-20261015.log已留存；先恢复上一包绑定兼容与有界退休，再新增hosted行为反例/全量/原生验证。原报告仍是当时制品事实，不能作为当前源码可编译证明。实际hosted示例无业务UI，原生HTTP/A2A与共同默认Demo UI分别验证，不互代。正式164/41/24不变。

2026-10-16限定收口覆盖前述待验快照：既有绑定25/25，新hosted实际7F→六类定向67/67；扩展无排除545项0F0E5skip、81当次XML；默认Demo/真实hosted示例重包和四依赖SHA守卫通过。首轮默认原UI/HTTP/SSE/并发/崩溃8/8；hosted HTTP/SSE通过，取消的源终态/Trace/Replay已对上，末尾turnId等同taskId的错误断言失败。Ext既有澄清多轮设计保独立turn，按显式请求Trace对账原Task/源turn后，hosted-only新owned库补跑2/2、exit0。不称同一次10/10；保留首失败，不改产品身份。两轮停机14源/Inbox/Fact与4源/Inbox/Fact逐项一致，首轮8记录身份及补跑4源身份结束、owned平台端口释放，shared PIDs/pointer同；补跑未提前捕获平台子PID，不冒称全部子身份已核。两轮产品源码/制品同，测试spec短暂扩案后撤回，不称全时段冻结。详[专项报告](../../../tests/observability/jiuwen-java-hosted-isolation-20261016.md)及精选。hosted同实例原生并发、DeepAgent派生/委托egress及旧/query并发未由此代签；完整REG03、可信receipt、客户门和最终独立整分支审核仍OPEN，正式164/41/24不变。

### N.26.4 hosted 同实例同会话原生并发补测（2026-10-16）

依据[专项计划](../../../plans/jiuwen-resume-20261004/java-hosted-same-instance-1016.md)，补足N.26.3两个跨Agent实例用例无法覆盖单个`agent-a`共享请求桥的问题。用同一真实hosted进程、同一Agent ID、同一conversationId并发执行一条HTTP非流式与一条SSE；两个loopback模型调用都进入受控等待、wire计数达到2后再放行。逐请求核真实HTTP根、chain、GEN_AI父链、源可靠终态、Session Replay以及停机后源Outbox/平台Inbox/Fact身份一致。无新正式用例ID，164/41/24与TC-REG-03状态不预改。未完成原生执行前该补测保持OPEN；不以跨实例或单元测试替代。

2026-10-16结果：run `20261016-004155-762afbbc`真实HostedOnly三项原生E2E 3/3、退出码0。新增同实例场景在同一agent-a、sid下并发HTTP/SSE，模型wire栅栏达到2后放行；两条Trace各有独立HTTP根、chain、GEN_AI和闭合父引用，平台Replay显示两轮。停机后6条源Outbox均SENT、6条Inbox均PROCESSED、6条Fact身份/状态逐项匹配，3会话/6 Trace；一条CANCELLED、五条COMPLETED。9090/8765共享PID与manual-current SHA前后相同，owned端口已释放。该补测限于普通ReAct hosted handler，不外推DeepAgent派生回调或远端委托egress；正式164/41/24、TC-REG-03不变。


### N.26.5 DeepAgent 派生 Session 与 hosted 远端委派请求隔离（2026-10-16）

依据[专项计划](../../../plans/jiuwen-resume-20261004/java-deepagent-egress-1016.md)及[测试方案与用例](../../../tests/observability/java-deepagent-egress-isolation-20261016.md)，修复 DeepAgent 派生 Session 的请求环境丢失，以及 hosted 同会话并发远端委派的父 Span 串线风险。`DeepAgentSession` 构造时从 Map 配置复制请求 env，并保留默认 env；`setEnvs` 防御性复制，派生 Session 不共享可变 Map。扩展侧 hosted Rail 只接受绑定的可信请求身份，回调 Session env 与身份不匹配或缺失时拒绝采集；请求上下文按 conversation 与 request identity 双键保存，装饰器只做精确查找，不回退 conversation/session/bridge 上下文。Hosted 路径不再新写会话级旧槽位；请求完成只移除自身项，在同会话 scoped sibling 排空后才清理历史会话槽。

内部 `openjiuwen.otel.request_id` 由服务端从当前可信 Trace 身份构造，客户端同名伪值覆盖或无可信载体时删除；该标记只在同进程 Runtime 到 adapter 边界传递，调用真实网络 delegate 前剥离，并列入可恢复远端任务快照的保留字段。A2A conversationId、run/task 语义不变；未知或缺失请求身份不借会话父 Span。`agent-core-java` 0.1.17 checkout 与 `agent-solution` 解析的 0.1.16 基线并非同一源码版本，本地 `.17` Core 修复不据此声称 `.16` 原生派生 Session 路径已被改动。

定向Core 1/1、扩展58/58、Runtime69/69通过。扩展模块完整回归551例、0失败/0错误/5跳过，BUILD SUCCESS，Maven退出码0（日志见 `tmp/test/agent-core-ext-full-20261016.log`）。Core目标报告时间窗01:17–01:26累计12913例、8 failure、1 error、140 skipped，含Windows路径根判定、Python/Bash parity与本地进程超时行为；全量运行被中断且未留最终Maven退出码，不签全量通过。真实hosted DeepAgent远端E2E未运行，正式164/41/24不变。

2026-10-16 Core回归安全诊断补记：fresh `mvn -o -pl core test`运行至 `TeamRailCompatibilityTest.teamAgentShouldExposeSessionAndEventListenerStateLikePython` 时出现ReAct/OpenAI调用路径与3次HTTP 502重试日志；endpoint是否为本地stub无法证实，因此停止本轮自有Maven/Surefire进程，不把包装器退出码当成Maven终态，也不重复运行相同全量命令。排除该模型调用类后的隔离目标组228项，8失败/0错误/4跳过，其中DeepAgentSession新测试通过；此前全量报告中的 `LogManagerTest` 错误在该组合未复现。Core全量仍OPEN；重跑前先使模型测试由确定性stub隔离，或配置明确受控loopback endpoint，再复核Windows路径、Python/Bash parity、timeout输出与no_proxy失败。该诊断不改变正式164/41/24或TC-REG-03。

Core默认fresh全量受控复测校正（2026-10-16）：以上安全诊断为中断轮历史快照，不能代表当前默认单测状态。`TeamRailCompatibilityTest.teamAgentShouldExposeSessionAndEventListenerStateLikePython`已注入固定内存ModelClient，原7项路径/Bash/no_proxy失败在受控测试进程环境下复测通过；`LogManagerTest`夹具显式登记`common`测试logger后，默认fresh `mvn -o -pl core test`完成12938例、0失败/0错误/140跳过、BUILD SUCCESS、exit0（默认排除system-test）。受控环境为`TEMP/TMP=D:\temp`、本机Git Bash加入PATH、设置NO_PROXY合同并清空代理变量；不表示C盘Git根语义已改变。此前失败记录保留。该结果关闭Core默认单测回归门，不代签DeepAgent hosted真实远端E2E、system-test、整分支独立审核或正式164/41/24账本，详[Core回归补记](../../../plans/jiuwen-resume-20261004/core-full-suite-safety-1016.md)。

#### N.26.5 问题处理及跟踪记录（2026-10-16 hosted loopback E2E）

本节“真实hosted DeepAgent远端E2E未运行”是受控测试建立前的阶段状态，保留为历史；当前验证状态由本补记覆盖。按专项测试方案在`agent-solution/common/example/agentcore-ext-deepagent-remote-a2a-demo/egress-e2e-test`新增测试专用模块，定向clean reactor命令如下：

```powershell
mvn -o -f common/example/agentcore-ext-deepagent-remote-a2a-demo/pom.xml -pl egress-e2e-test -am '-Dtest=DeepAgentRemoteEgressHttpE2eTest' '-Dsurefire.failIfNoSpecifiedTests=false' clean test
```

结果为1例、0失败、0错误、0跳过，BUILD SUCCESS，Maven退出码0。测试启动真实hosted Agent A/B Spring应用于loopback随机端口，Agent A通过记录型A2A HTTP代理调用真实Agent B；本地确定性OpenAI兼容端点以两条模型请求同时到达的栅栏证明并发。两条外层请求使用不同conversationId。测试断言两个模型wire调用重叠，两条请求都返回非空成功响应，A2A代理恰好捕获CASE_A/CASE_B各一条消息；每条下游实际收到的traceparent必须与对应外层traceparent有相同traceId、不同且非零spanId，contextId与case精确对应，远端正文没有内部`openjiuwen.otel.request_id`。

该证据仅证明不同sid上的真实hosted模型wire并发与A2A网络traceparent逐请求映射，不满足原DEE-09同sid判据。此前同sid E2E探测只有一个请求进入模型wire；Core `DeepAgent.startTaskLoopRuntime`使用`activeTaskLoopSessions.add(sessionId)`拒绝已活动session上的第二个task loop并抛`IllegalStateException`。现需用户裁决：同sid入口是否应先排队/串行，或Core是否需支持同sid并发task loop；裁决前不改变Core/A2A业务语义，也不把当前fail-fast改写为已实现排队。

本测试OTLP `/v1/traces`端点只返回空成功响应，不保存Span；未访问平台9090/8765、未触碰恢复H2，不包括平台Trace/Replay、失败/取消/超时清理。当前E2E classpath解析`agent-core-java:0.1.16`，本机Core checkout为0.1.17；强制用0.1.17替换时曾因`MemoryProvider`二进制形态与Runtime适配器不兼容出现`IncompatibleClassChangeError`。因此不同sid E2E结果不代表Core 0.1.17、Runtime、Ext最新源码组合已经对齐。需先版本对齐并复测；DEE-09整体维持BLOCKED，正式164/41/24、TC-REG-03和原判据不变。

## N.27 共享 raw RAG 归属与切窗补正（1009，R-84）

独立审核 P1 为既有 raw RAG 分支漏 systemKey/sourceSeriesKey，不是 N.24 新增回归。按[专项设计与用例](../../../plans/jiuwen-resume-20261004/raw-rag-identity-1009.md)先取得真实 parser→H2→QLT-011 RED：贯通原始点的解析系统与私有源 digest，collection 公开标签不扩大；QLT-011复用普通累计查询的 NULL/digest 同窗拒绝与后续窗口恢复，不猜修旧事实、不双计。完成定向及全量再记录限定关闭，正式150 NOT_RUN/24 BLOCKED与客户生产门不由此减少。

最终限定关闭：真实JSON解析/H2/SQL 5例5F→相关6套66/66，覆盖other-system不泄漏Demo、resource/scope/原属性4来源独立digest、重投与累计baseline/reset、NULL/digest同窗UNAVAILABLE/sql-source-series-cutover及切窗恢复、DELTA系统隔离。无排除backend999/999、186 XML、0skip、package exit0；982基线新增17中本包8/其他作者9，不能全部归本包。独立实际解析器验证other-system/digest64并复审SQL/测试，原P1在此范围关闭。私有digest不作为公开标签；原生RAG、历史污染取证/重建、复合AnyValue版本化canonical与客户Collector另门。N.19早期“系列隔离已补”不能外推所有raw分支或历史窗口，旧判据作废见00 R-84。

## N.28 Java执行边界日志（1009，R-85，合同及限定收口）

沿[java-native-logs-next](../../../plans/jiuwen-resume-20261004/java-native-logs-next.md)施工裁决与检查单。通用默认关闭、Demo显式开启，当前OTel BOM 1.64.0原依赖不升级；独立有界SDK日志provider，不全局替换/全量Logback抓取。精确默认handler才装饰，旧构造兼容，logs-only也可运行；固定开始/终态正文不包含prompt/completion/异常原文。调用前捕获真实精确请求Span/session/可信task turn，异步不查最近会话，不安全身份整项拒记并明确受限。signal配置优先、HTTP日志路径与trace路径分离、gRPC/HTTP真实传输验证；运行失败不改业务结果，非法配置启动失败且不回显凭据。

先功能RED→最小实现→实际HTTP/gRPC与隐私/取消/context隔离→模块全量/重包SHA→Demo/Collector/平台API及原日志页/Trace/Replay/ACL→独立复审。沿OJ-LOG/JAVA/E2E原ID追加子检查，不增94/135/SP8，不自动把JUnit绿或单个normal纵切片写成整案PASS。无图定义、unknown用户、token及生产留存/客户Collector门仍开放。当前执行中，尚无本包日志链路PASS。

独立审核问题处理：精确session槽仍可被同sid请求覆盖，所以N.26的精确session判据不能外推精确请求。按专项施工裁决补非JSON、非toString的内部ServeRequest观察载体，HTTP filter→服务端MVC/A2A state→DTO同一Span引用，handler不再查共享session桥；缺载体保缺源。旧rail共享槽与所有Span并发隔离仍独立开放，不借此签OJ-JAVA-07。先handler真实SDK反例，后carrier反伪造/JSON排除/同sid覆盖及真实取消日志按turn逐一对账。forceFlush仅队列处理不等于送达，Collector原始与平台DB两个出口非原子，DB有界等待后仍要求最终逐字段2=2。

独立审核兼容性返修：装饰保留原handler构造器自有middleware/external registrar及null，不以容器bean替换；runtime base提供只读hook，不反射修改生产对象。装饰只允许未start、未bound hosted的pristine默认handler；已进入生命周期者显式启动失败，避免重建丢状态或偷取Runner所有权，不能复制flag假装托管委托。需要支持已启动后装饰时另立生命周期委托合同。Demo守卫扩为extension/app/spec/base adapters四个内嵌SHA；依赖版本不升级。

验证判据返修：真实fatJar同时有spec和spec-ext，守卫只算base的数值版本entry，不能删依赖绕过检查。日志H2查询不含event_id，必须用专用非事实读器，事实默认守卫保持；首轮“读器0/后续SQL2等于投递延迟”定性作废，retry1查实默认event_id过滤导致恒0。Collector双出口非原子仍要求有界收敛，但不能用它解释本次读器缺陷。日志API范围字段沿既有data.applied_systems，不误套指标meta包络；未知结构不能OR兜底吞掉。原硬数量、turn/outcome/trace/落库时间与同页撤权断言不降低。

截图小问题：当前本地新增Java Demo页说明写死8090/固定余额模型，不能描述本轮19304/受控openai配置。仅改文案为当前地址/实际启动配置，不动余额业务/输入/跳转；实际HTTP页面断言先红，再Demo全量重包/四SHA/6例及sample0重新取证。旧110155/110356成功保留但不代新Demo终检，最终以专项报告末次补记为准。

1009最终限定收口（替代本节历史“当前执行中/尚无日志PASS/文案待重跑”）：spec58/0skip、app699/7skip、base197/11skip、extension519/5skip、Demo14/0skip，均无排除构建0F0E；实际通过及XML详见[最终验证报告](../../../tests/observability/jiuwen-java-native-logs-20261009.md)。制品/进程守卫16/16、事实与日志读器4/4；新Demo SHA fd12e5c441ef1efaf65804743b9b3f4d0e907bbcb6313ba409e42feb197b40bc，四模块target/安装/nested一致。文案补正后normal111652为6/6/1.3m、sample0 111937为1/1/44.5s。两轮实际源2=库2=API2、事件时间为正且源/API差0ms；同页授撤权403/0/2/撤权403并清旧正文。实际活动取消原始日志4=库4=API4，按两个task turn及可靠trace逐一核CANCELLED/COMPLETED。sample0真实无采样span/Trace404但可靠Replay仍有正文，不补造。

独立复审含真实编译carrier/registrar/time/lifecycle合同、ZIP重算SHA、XML及两轮对账；新证据另存final60件，旧60加README保历史。限定完成的是执行边界日志，不是全量Logback或可靠日志；旧rail原生并发、无活动stream外部取消/INPUT_REQUIRED、callback前崩溃、持续故障、直接日志→session导航、sample0 Trace404 UI点击、原生RAG/目录及150 NOT_RUN/24 BLOCKED仍开放。正式55 PASS不变，不以局部测试自动提升ID。平台无生产增量，本轮不引用前包backend999作新构建；后续平台正式验收须遵守默认时间戳目录。

交接恢复附加问题处理：原normal记录READY但进程0/7，相关端口无监听，既有脚本恢复manual-20261009-150731后READY7/7，四角色登录及原Swarm对账5/5。页面矩阵洞察处首跑FAIL，默认expect.poll 5s未收响应；独立真实页面计时确认同scope概览200、覆盖96、response14088ms、含页面落定15038ms，不是未发请求或改授权失败。补测只将该处改为点击前监听真实scoped response、使用本案其他API既有30s有界等待、要求status200/范围/快照及data-loading=0；七Tab逐页落定再截图，不sleep/吞异常或改生产SLO。首失败保历史，返修复跑前不签矩阵。该计时不证明性能达标，洞察冷请求性能仍待专包。另实测日志REL-001出现batch NullPointerException安全降级WARN，原因未定位，按R11/R12记录待复现/反例整改，不能用拉长等待宣称修复。

矩阵预算一致性追加：retry2完整脚本5/5+矩阵1/1后接受只测oracle增强（readiness/各Tab可见且data-snapshot-id同共享快照），单独重跑先在总览剩余默认5s poll失败。独立真实页面确认native批量200/范围仅native-jiuwen，一次计时3851ms；无证据断言API没发或权限故障。总览的已捕获scoped批量观察也按本案其他API30s功能等待预算，不凭一次时长签性能。保两处5s历史失败；最终版本冻结后重跑，不在运行中改源造成定位歧义。性能/NPE仍OPEN。

交接附测最终执行：真实原Swarm/四角色末次5/5（56.1s），冻结预算与DOM oracle后的matrix-final2-1009为1/1（25.3s）exit0。只签五页面系统范围/真实查询，以及洞察readiness/七Tab可见、加载落定、DOM同snapshot与API同范围/window，pageErrors为空；总览截图仍有加载中的卡片，不签总览全卡内容。诊断截图左侧内容被侧栏遮挡，根因未定，不用toBeVisible签几何/全可读。另7件精选交接证据不混Java日志121件；原失败/错挂点/前版成功皆保历史。验收当轮normal manual150731 READY7/7、Java自有端口均清理；当前状态以报告§7最新补记为准。功能子矩阵不签性能、REL-001根因、完整逐案或生产门。

收尾并发变更与暂停边界（1009历史，1010授权以N.29替代）：发现非本轮修改的两个启停脚本将隔离手工库改为共享observability/backend/data主库并追加补账号；同时本轮obs-backend/obs-ui退出，旧pointer READY但实际5/7。不覆盖对方修改、不重启、不迁移/合并账号或写主库，需用户确认并发施工/启停归属及共享库是否采纳。本轮证据仍属于旧隔离H2库，不代签共享库变更，脚本的旧复跑方法须先核版本/库合同；保留历史PASS不伪称当前入口可用。R13总览内容未落定/诊断遮挡、R11/R12 NPE与冷性能继续开放。

## N.30 身份入口逐案及规范化缺口（2026-10-11）

### N.30.1 本批实际完成

`IdentityIngestHttpAcceptanceTest`新增8场景，覆盖OJ-IDENT-02、TC-CODE-01/02/05/06、TC-SYS-02/03/04/05/06十原案。随机端口/token与独立H2；三信号Resource显式编号优先、未知编号不回退；LogRecord属性编号与位置字段；service回退；15字段snake_case会话首次/重复；未知producer和service台账分因。输入→真实HTTP ACK→SQL持久行/台账逐一保存，parsed计数不独立充当持久化证明。详情见本批报告/精选JSON，未新增正式ID或改变判据。

首次8E为新测试表名误写，非业务RED；修夹具后全新目录8/8。源码没有生产改动，不宣称本批重跑1079/892或原生应用页面；不将手动flush台账验证代自然30秒时限。十原案中SYS06缺原案counter证据，末次撤回暂签，只签九案，正式81/124/24；工具/分类不自动改判分。

### N.30.2 问题处理与下一包实施设计（alias/flavor尚未实现；counter后续按N.30.3闭环）

| 记录 | 已核代码现状 | 修法及边界 |
|---|---|---|
| IDENTITY-ALIAS-1011 / OJ-IDENT-03 | 设计中的EnvelopeNormalizer/SessionAliasResolver无生产落点；session DTO只有session_id，OTLP别名按普通属性保留，未见CONFLICTING_SESSION_ALIAS | 公共normalizer在投影/事实写入之前调用schema限定alias resolver；两个不同非空canonical候选拒收+台账，冲突项不进正常投影，正常sibling独立继续 |
| IDENTITY-FLAVOR-1011 / OJ-IDENT-04 | 生产代码未消费producer_flavor/service_language；BOM生成器和unsupported schema只存digest的session隔离不是本案完整实现 | 公共允许组合校验+受治理原始结构持久隔离；错误组合不得用最近profile或普通UNKNOWN悄悄准入，不把源码无消费者说成已完成 |
| IDENTITY-COUNTER-1011 / TC-SYS-06 | 修前仅有ledger.unmappedCount、无实际counter，曾撤回暂签；现按N.30.3实补后完整签收 | MetricRejectionLedger启动注册真实registry，仅UNMAPPED准入增量、flush不重计；真实HTTP正反控制及fresh全量通过。技术治理指标不伪装96业务目录项；不代表已部署共享旧进程 |

施工落点：在共享backend的`openjiuwen`边界新增C1所列normalizer、C2 alias resolver和兼容组合注册器；parser及source adapter调用同一合同，不为Python/Java各复制一套规则。`SystemResolver`仍只判系统归属，不承载语言猜测或应用类型if。先复用现有B2登记profile/明确legacy alias；缺登记的组合fail-closed，不新造不存在的profile以凑四组合。

处理规则：

1. alias仅接受C2和已登记schema的确定键；不得因键名相似猜thread/session。字符串规范化一次；空值不参与冲突、同值归一、非文本明确拒绝。冲突保source_key及值的受治理证据，正常项保canonical与provenance。缺flavor的旧入口仍标legacy未声明，不能自动冒认Java/Python；已携flavor/language时必须校验，不忽略错误组合。
2. 元数据是声明不是认证：system/producer归属继续用现有登记及机器权限，不信任payload自报systemKey或任意language。跨Resource/记录/adapter冲突也不得任选；准确allowlist必须由当前实际SDK/schema/profile构造，不能从七仓最新ref推断当前制品。
3. 持久隔离用独立`ObservationIdentityQuarantine`仓储/表，保来源、可信系统归属（无证据UNKNOWN）、schema/flavor/language、reason、受治理完整JSON或受控payloadRef、digest、receivedAt及幂等身份。不将未治理raw/秘密写应用日志或MetricRejectionLedger.detail；masking使用既有同源规则。当前SessionEventQuarantine仅digest，不能冒称保留完整证据。
4. 幂等优先真实source event ID及producer/system作用域；无稳定ID的遥测采用已定义来源identity+内容摘要，摘要不代业务事件ID。隔离写入失败必须真实失败/可重试，不能先ACK再丢；重复不制造多隔离行、跨系统同ID不合并。payload若超既有准入限额应明确拒绝或存完整受控ref，禁止截尾后称完整证据。保留期、查询授权和维护清理同既有治理策略接线，不新增无权公共读取端点。
5. session-event v1的15字段形状不因本批方便而悄悄加协议字段；源adapter先规范化再形成既有事件，服务端telemetry入口仍校验其所见provenance。若确需新物理envelope，必须显式版本化及兼容测试，不能靠忽略未知JSON字段达标。本批没有作出全协议升级决定。

测试方案/用例沿OJ-IDENT-03/04、OJ-BOM-04和既有SEC/SESSION原ID补子断言，不增94/135：先真实双alias/错误组合RED，再公共组件→HTTP/SQL完整原始受治理证据→幂等/隔离失败→跨系统ACL/PII→默认fresh回归→原Python/Java应用兼容。覆盖同值/空值/非文本/未知schema/合法组合/错误语言/正常sibling；必须零错误正常投影、原因可读，不能以test0或仅日志/digest签收。当前两案维持NOT_RUN，属于我方可独立开发而非新增外门。

### N.30.3 治理counter实际收口（2026-10-11）

设计/测试先行见identity-counter-1011计划。生产只改MetricRejectionLedger：启动注册obs.metric.unmapped.count，record中UNMAPPED为唯一owner；不计身份拒收/其他原因/flush/失败恢复，无不可信来源值和system标签，无新依赖/schema/业务目录/公开端点。当前JVM拒收尝试数重启重置，源重复投递属新尝试；持久台账和可靠业务事实另轨。

真实SimpleMeterRegistry装配两例有效RED2F/0E→默认新目录定向10/10→默认无排除全量target-20261011-123636 1091/1091、199 XML、0F0E0skip、07:45、exit0。SYS06独立随机运维端口及Basic认证，实际管理HTTP200、COUNT 0→0→1→1：合法ghost归UNKNOWN/身份台账1但counter不增，已登记service未知metric正控制增1且无多余metric_fact，两次flush不再增；持久失败重复flush单元反例亦通过。

仅SYS06完整新增，OJ27/52/15、T055/71/9，总82/123/24，229不变；123=94本地+13依赖+16后续，24=18真实外部+6Studio后续。旧81/124/24和因缺counter撤回的82暂签保历史，不倒签。与上包1079相比新增8个HTTP+2个counter，另2是HEAD已归档IO上限测试，不冒领。报告/8新精选JSON/summary和SHA见jiuwen-identity-counter-20261011。

这次未启停/部署共享9090/8765、不改恢复历史库/SDK，不签原生应用UI、Prometheus/客户Collector、冷性能或最终独立审核。IDENT03/04仍按N.30.2先RED补公共normalizer/alias与受治理raw持久隔离，不能因counter通过宣称全部身份规范化已完成。

### N.30.4 身份规范化包具体施工（2026-10-11，后端回归完成、原生整案未签）

最终后端签收：默认fresh target-20261011-153648全量1120/1120、200 XML、0F0E0skip、8:09、exit0，394主源/199测试源。前包1091→+29（新增组件19、HTTP8→18增加10），不新增94/135正式号。18精选reviewed真实HTTP/治理SQL逐份SHA一致，另summary不含系统属性。运行问题及原3Important/2Minor在本包范围按RED→GREEN/源码复核/fresh关闭，原审查不反改为零；原生Python/Java兼容、共享部署、完整逐案及最终冻结整包审核仍开放，82/123/24不变。下方所有full在跑均为签收前过程记录。

末次：审查总RED37例4F/0E（坏字段先过滤ACK200、nested attrs500、跨框架prefix误激活、summary parsed漂移）后，默认fresh target-20261011-153424 **39/39、0F0E0skip、1:52、exit0**。独立原3Important/2Minor保快照，第二只读快照确认源码和断言已处理、无新blocking，不代执行/全量/原生。默认full在跑，账本82/123/24不变。下方29/35等为先前过程，不作为末次数字。

补正实现合同：object根及已知DTO字段形状先预检，临时DTO丢弃而raw仍权威，预检通过后才隔离/规范化；畸形拒收项不先ACK或持久化。预检增加一次转换，不宣称吞吐改善。三声明元数据列只存确定枚举或UNSUPPORTED，原值只在受治理JSON。秘密键含点/下划线限定后缀的qualified header/API-key/client_secret，不能把plural token-count误认；DROP/UNCLASSIFIED照现profile脱值。未声明非Jiuwen不只因openjiuwen baggage激活。summary/exponentialHistogram隔离不增加原parsed，sum/gauge/histogram隔离遍历数另补，quarantined仍总数。合法canonical metric双入口重试fingerprint/行数守恒已测，旧事件15字段不改。

接续实测：HTTP fresh 12例4F/0E→12/12；组件fresh17例3F/0E，修复Java HTTP必须显式Java组合、沿真实profile对DROP/UNCLASSIFIED移除值、retention正值接隔离表后联合29/29。追加真实HTTP16例15通过/1F，证实DTO前置让非法类型从400回归成500；仅转换错误映射回400/INVALID_OTLP_PAYLOAD、不回传raw或改变隔离SQL失败的5xx。存储故障双入口真实500、恢复重投以及坏metric sibling单点完整元数据已通过；最终定向/全量仍待，不预签OJ03/04。

隔离治理补充：完整指受治理结构，显式秘密字段以及openjiuwen DROP/UNCLASSIFIED属性值分别用REDACTED_SECRET/REDACTED_POLICY替代，不以完整raw名义绕过现行profile。metric证据仅拒收时惰性构造本点及元数据，避免逐点复制所有siblings；正常无声明/无alias点JSON不变。Java HTTP不可只报source_schema便启用conversation_id，必须oj-java-develop/java；无声明legacy只适用OTLP。retention=0/维护模式保留，新旧两行证明正保留期只删到期隔离行，不加回sessions/turns清单。

按identity-normalization-1011计划执行N.30.2。两OTLP HTTP入口共用raw JsonNode规范化边界，先解析/隔离再转现DTO交parser；DTO之后已丢未知AnyValue，不能假称完整raw证据。内部直接typed parser不作为原始envelope安全边界，session-event v1十五字段不变。

实际仅有openjiuwen-v1，明确登记oj-python-highcode/python/otlp-json-v1及oj-java-develop/java/otlp-json-v1（另java-http-v1），均引用当前物理profile，不宣称repr/Java业务JSON互通。finance/studio缺profile不新造；未声明为LEGACY_UNDECLARED。确定alias集合只含已登记session.id/openjiuwen.session.id、java-http-v1的conversation_id；同值trim、空忽略、非文本拒收、冲突不任选，旧openjiuwen.session_id不作新关联。跨Resource/scope/item和同键重复都不得putAll覆盖。

独立observation_identity_quarantine保存可信登记system/producer、signal/schema/flavor/language/reason、来源身份与digest、完整受治理resource/scope/item JSON、received_at。原始未知字段/复杂AnyValue保结构；沿既有maskText掩码并移除password/authorization/cookie/API-key等明确秘密字段值，不存HTTP认证头、不截尾。按system+来源身份+raw内容digest幂等，跨域不合并；DB失败真实5xx不吞错ACK，同批正常项继续。无普通查询读取端点；retention.days=0保留、正值按received_at清理及维护模式暂停。

两个入口三信号/冲突正反例/声明错配/未知schema/非文本/同值空值/幂等/失败/保留期先RED后实现及默认fresh全量，之后原生Python/Java兼容另取实际证据。不改变metric parsed遍历语义，增加quarantined数量以区分实际隔离。当前82/123/24及229分母不变，未动共享栈库/SDK或提前签OJ-IDENT-03/04。

### N.29 统一平台与新抓页面缺陷接续（2026-10-10）

1012原生补正（承接N.30.4，不改CLOCK_SKEW策略）：Java实际同会话两任务取消场景，根517ms正数但带CLOCK_SKEW_OUT_OF_ORDER，子chain结束晚24ms；详情duration=null/UNAVAILABLE/CLOCK_SKEW正确按现规则降级，列表517ms误升为有效总耗时。只修查询投影：列表/详情共用显式无父根与既有完整业务窗的耗时解析，列表durationMs改可空Long并带durationStatus/durationReason；两列表入口仍经原scope/SQL分页，不扩授权或加载全集。原span的517ms/父边/起止完整保留，合法0不让业务子窗覆盖；页面不可用不得显示0/原值。Java验收oracle区分有效根和有偏移根，并用SQL/API/页面证据证明降级，不一律比较原始正数。先真实反例与单元RED，再默认fresh全量/原Java及Swarm复跑。正式统计保持82/123/24，原首7PASS/1FAIL不抹掉。生产取消异步尾部与真实时钟偏差无法仅由越界区分，这次不改检测器或猜时间。

1011 Java 实测发现 collected 画布仍有全局 START/END 及首尾虚构边，违反既有“不按 span 顺序猜执行路径”不变式。实际整链第二轮5PASS/2FAIL，新增组件反例先1FAIL；整改仅禁止 collected 模式的这三处桩/连线，保留真实 parentSpanId 边和有定义图的功能。第一次实现漏子画布局部状态导致4FAIL/15PASS，保留故障轮，修后组件19/19；前端全量及 Java 原应用仍待，不用模型/代理单测代替部署证据。崩溃试验只签已落盘终态的 ACK 丢失恢复，不签执行中任意崩溃或遥测无损。

1011当前逐案账本：TC-ADM-05..08已实际6/6、exit0后精选证据回写，仅四个NOT_RUN→PASS；OJ26/53/15、T035/91/9，正式61 PASS/144 NOT_RUN/24 BLOCKED。旧57/148/24和下方“待回写”仅阶段历史；完整Java并行/崩溃、时效全量/实际UI、冷端性能与最终独立审核仍另门。方法及故障轮见T0准入专项报告，不用单测代正式案。

1011时效一致性施工合同：执行本节既有STALE整改建议及39 §2.2，不新增判定策略。总览摘要只对有数且FRESH的表达式作当前阈值判定；STALE保历史数值/徽章但归STALE_REFERENCE_ONLY，UNAVAILABLE/NO_DATA/WAITING不因缓存数值可用而给当前OK/WARN/RISK。每个副指标单独评估表达式时效，不借主指标状态；复合表达式保最弱来源时效。混合来源仅说明可判定项数及其分区，未参与项保具体原因，不能泛称整个分区运行正常。测试先STALE超阈/未超阈、主副双向混合和缺源有限值8反例；再原真实平台页面与既有指标/洞察的排除语义对照。首行为RED为19例8F/11PASS，参数冲突未执行轮另存不算RED；未在此提前签全量/实际UI。正式ADM-05..08部署取证6/6通过待精选回写，Java并行/崩溃、完整冷端和最终独立审核仍开放。

1011收口现行（下方全部进行中/55-150-24为阶段历史）：预筛默认backend1049/1049、192 XML、0F/0E/0skip、exit0后，manual182352实际READY7/7。原Swarm对账及四角色5/5、五页全12卡/96指标/七洞察Tab与900/1280诊断几何1、快照计时1、完整原生5m双跑1（1038源点/83匹配/0失败、5model且batch与GET独立核）、部署SQL2、六页真实原生撤权6，总16浏览器检查exit0；Trace重选实测7.857秒，原30秒门不变。旧Spring AI兼容1/1不重演业务。1011直接API13.482秒/1637总数/10行，仅诊断不代功能验收。快照重建2.391～4.116秒、缓存35～52ms仍非完整冷端/生产SLO。精选证据sql-final-prefilter-182352、恢复报告最新节为准，不覆历史失败。

共享T0正式首小批ADM-02/03按原判据独立取齐后回写，当前OJ26 PASS/53 NOT_RUN/15 BLOCKED、T031/95/9，总57/148/24，94/135基数不变。ADM-02首复跑暴露固定28秒观察早截止，记录失败/只读flush时间后改“首投递起剩余30秒+成功总耗时不超过30秒”，不是延时放行；修后两轮2/2，SQL三行1/2/3与API/他域空、十批1000点单行1000均核。方法/用例/结果见jiuwen-t0-admission-20261010，入口test/observability/run-t0-admission.ps1已补Git精确白名单，真实打包反例1F→11/11。无生产逻辑修改。

新发现与遗留跟踪：总览STALE阈值预警和洞察历史参考仍需治理口径统一；完整冷端分层、Java真实并行/非流式/崩溃可靠性、148未签整案、24外部门、最终独立整包审核/必要重构仍OPEN。根环境uv run pytest test/observability以Python3.14收集162项/7错误，缺Studio/Core/psutil；改用既有Studio隔离解释器、冻结run18源码及新的测试库，整个test/observability重跑156 PASS/36 SKIP/0F/0E、192条、91 warnings、exit0、175.92秒，XML独立核同数。原命令失败保历史，SKIP仍不签通过；未安装/修改环境，不拿旧17例替代新回归。Finance receipt、客户Collector、第三方Sink和Studio生产DB/身份/query/UI仍各自外部门；无graph.definition不按span顺序猜动态业务路径。

TQ预筛最终源码结果：默认新目录target-20261010-101436无排除full1049/1049、192 XML、0F/0E/0skip、exit0、07:38，含5条真实SQL新用例及全部既有服务/范围/语义回归。1048与39定向保历史，不代本次部署。旧7/7按身份正常stop保全部数据，随后控制台库/账号目录标签补丁终于写入，原因未定、不改JDBC或凭据；默认完整入口及真实六页30秒/原生指标验证接续中。正式55/150/24不改，完整独立复核仍待。

TQ二次部署补正（先设计再测试）：默认full1048/1048、192 XML、0F/0E/0skip、exit0后，manual171056实际READY7/7，原生/角色5、页面1、计时1、完整5m原生指标955源点/70匹配/0失败及SQL部署2通过；六页撤权仍5PASS/Trace1FAIL，不能签TQ关闭。请求线程实际停在H2 RegexpFunction→Pattern.compile，每行重新编译大模式。TQ-4补真实SQL正则模式参数求值计数，真实JSON噪声应零次进入正则、语义候选继续命中；去掉快速分支应失败。最小实现为CASE：属性LIKE包含ai.这个所有既有精确候选共有的必要条件时才进入原匹配，否则false；NULL仍不命中。保TQ-1噪声至多一次属性读取及TQ-2/3/Unicode全部断言，候选行可多一次必要条件读取；不增加持久列/函数、缓存/截断/清库或放宽30秒。修后默认新目录full和实际原生/指标/六页撤权重新验，不用1048旧源码绿替代。

**用户恢复完成后的只读补正（1010）**：最新共享库429032 spans（408739去重trace_id）、738 sessions、1554 turns、35982 metric_fact。603 unknown会话及1405 unknown轮次均有唯一已登记可靠事实身份mbank-demo/mobile-ai-bank-agent，目标会话冲突0；75真正孤立轮次仅属一个缺失父会话。不再要求用户猜归属，但写入仍待确认；推荐保正文/时间/状态/主键的逐行身份补齐，缺失父会话单独从事实重建。旧COMPLETED短路和删unknown再回放路径不能直接用于恢复库；新增恢复批次/一致性备份/副本幂等、零写和正文守恒后才进入共享库。当前只读，不关闭probe或换库绕过。

1010接续裁决（覆盖上段“写入待确认”及下方历史暂停）：用户明确09-22以前是Spring AI历史，不重跑旧业务，不用旧样本代签Jiuwen/LangChain；仅做统一库兼容/不混域/内容守恒。已允许备份及必须字段修复，09-24以前无法证明或无关历史不强求，日期不作归属证据。实现可编程SessionProjectionRecovery，无HTTP/自动启动；preview实际事实/登记/投影摘要，apply核摘要与独立batch，零/多/未登记/冲突整批零写，父行单独重建不改现有轮次。旧迁移及原始事实/Trace/ACL不改；RCP-01～12子判据展开为18条H2测试，正式编号不增加。定向39/39后默认新目录全量1037/1037、190 XML、0skip、exit0、06:25；共享库执行仍等一致性备份与副本，当前测试不代表共享库已修复。明细见《恢复历史库最小兼容修复-20261010》。

1010复审/启动补充判据（先反例后实现）：已填system与已填producer都须分别与唯一可靠候选一致；只有NULL/空白/unknown producer可补，不能因system缺失而改写明确producer。会话与轮次均覆盖反例，任一冲突使整批零写、同producer缺system可补。该边界不涉及本批603/1405的unknown producer行。真实新制品线程栈确认SchemaInitializer无条件ALTER spans.attributes TEXT正在重建大表/索引；继续核完整schema后发现末段又ALTER回CLOB，造成每次启动两次转换。原恢复副本spans已为CLOB，logs为10亿长度VARCHAR。补正为新库spans直接CLOB、logs直接TEXT，已有spans仅非LOB字符串转换一次CLOB（保留当前大字段流式合同）；logs仅窄字符串扩容TEXT，已够宽VARCHAR/CLOB保留。原CLOB绝不降TEXT，二次零ALTER。旧窄库仍迁移，不删除历史、不改readiness判据。真实H2覆盖已满足目标类型零ALTER/原文不变、窄列一次扩容/长正文、宽VARCHAR spans一次CLOB/二次零ALTER。启动未实际READY前不签新原应用或指标。

1010维护实绩及新增启动门：共享库已在独立备份/副本通过后修复，603会话/1405轮次仅身份字段、缺父新增1，原投影其他列/主键守恒；49非投影表内容摘要相同，严格probe通过、旧checkpoint不变/独立batch幂等。独立只读739 sessions/1554 turns/429032 spans/1997事实/35982 metric_fact、unknown/孤儿0。复审producer缺轴P2已按反例修、原始备份涉及0行；首入口manual150722因重复DDL未在480秒内ready而FAIL并安全停止，不签业务。实际RED24例5F→定向29/29（恢复21、schema4及生命周期/种子），最终默认全量target-20261010-072519为1044/1044、191 XML、0F/0E/0skip、exit0、07:02，最初1037保历史。迁移API仍显式维护、无HTTP/自动触发，外部备份manifest不由audit假造。回退先停写/保存增量，正式55/150/24不动，详专项报告。

1010 readiness媒体类型补正：修后manual153401的schema15:36:07完成，实际readiness HTTP200/UP；启停脚本仍超时，因为PowerShell把application/vnd.spring-boot.actuator.v3+json的Content作为Byte[]，旧管道未正确解析。该次整栈FAIL保留并安全停自身，端点UP不冒签7/7。HTTP fixture增vendor UP/503/200非UP/非法JSON，8例1F先红，再仅对Byte[]显式UTF-8解码，8/8、exit0。保持字符串响应兼容、200且UP、URL/进程/480秒门禁；不延时或改为端口检查。新默认完整启动后再签原生对账/指标/页面，当前仍待。

1010指标部署实测补正：manual154359已READY7/7、四角色/原Swarm5/5、全卡/两宽诊断/七Tab1/1、计时1/1，旧历史授权列表/详情1/1。指标首轮三失败中两个是测试用了不允许的1m，另读取全部历史native指标超过16MiB；修测试为既定5m（零增量在早先增量离开5m后判，时间全在过去）及精确源窗口全量读取、无LIMIT/不清库。重跑又揭真实启停配置差异：七进程手工栈未起Prometheus，却继承默认prometheus查询，空SQL回退最终返回UNAVAILABLE。按标准sql profile显式OBS_METRIC_QUERY_SOURCE=sql、OBS_PROMETHEUS_ENABLED=false，不改全局生产默认/prom profile，运行状态与验收另核SQL实际source。原生独立对账应在同栈合成摄入前执行，并用原生实际model维度窄化查询，避免别的合法producer测试系列进入原生差分；保完整源点/样本/桶/单位/系统断言，不能以忽略额外系列冒签。失败轮保留，撤权因顺序门尚未运行；正式55/150/24不变。

1010指标验收门补强：限定复审发现只保batch JSON/数值只验GET会让坏batch漏过，已要求batch所有原生model系列与GET分别经过同一独立oracle；原生model/provider/type完整、评估时刻恰一条、count/sum/value及系统/私有维度均不得缺。只允许batch保留额外合法synthetic model，不能借窄化漏掉原生系列。raw→fact公有维度从独立合同核，不拿DB错标签当oracle；12条反例/正例覆盖错batch/缺模型/维度/数值/累计epoch/真实0与null。采集首完整5m须实际观测后续export跨to后冻结再查，不能用未来to代已采满窗口；采集480秒预算不放宽页面/HTTP门。新SQL全量整合结果另记。

1010共享大库Trace整改设计（先测试，未签修复）：manual155819默认新全量READY7/7，原生/角色5/5、页面1/1、计时1/1、native完整5m指标1/1、SQL部署2/2、旧历史兼容1/1；撤权5/6通过，仅Trace手动重选mbank-demo恢复查询30秒无响应。直接API90秒诊断也超时，真实JVM栈为findBusinessTracePageSince→CompareLike→ValueClob.getString，非前端未发请求或拒读失败。最小查询补正拟把共享语义属性多LIKE合并为一次REGEXP_LIKE；保持既有LIKE大小写/下划线单字符/换行兼容，operation条件、system谓词、完整COUNT、排序/分页及全历史EPOCH不改，不增列/回填/删Trace。TQ-1实际SQL经计数view核每候选属性至多一次读取；TQ-2已支持语义/噪声/NULL/大小写/工具/换行独立期望；TQ-3同trace多span去重与授权总数、MIN排序、offset分页及from边界。先真实H2 RED，再实现/既有仓储与服务回归/默认新目录全量，默认入口重建并复验六页撤权（30秒不变）与原生指标/页面。诊断90秒只为定位，不能签验收。指标oracle另补早期多余维度反例后13/13，最终native重新1/1通过；正式55/150/24仍未提升。

TQ施工增量（覆盖上段view及一般单字符说法）：view物化导致首3/3不抓旧开销，不算有效RED；改真实SQL每个attributes引用包装测试alias，3例1F/0E（3噪声99次），单次匹配后连旧仓储/列表/范围/语义38/38。初审另查H2 LIKE下划线按UTF16单元、regex dot按codepoint，内嵌emoji扩大分类；4例1F后限定内嵌单元范围、工具末尾非空仍允emoji，定向39/39、0skip/exit0。默认full补实际旧LIKE特征断言；全量和新部署正在执行，不拿补丁前1044或初审代签。串行诊断85.773秒返回1637/10仍超30秒。指标最终955源点/70匹配/0失败，13 oracle同时验batch/GET；runtime2及HTTP/交付10通过，精选SQL阶段证据另存sql-before-trace-fix-155819，不覆旧轮。49表守恒只指维护TX，不宣称其后正常运行无写入。

两套启动脚本已有他作者retention=0保护，本轮保留；另外cleanup-noise-traces独立脚本默认删除80%旧规则噪声，未被两入口调用、本轮未执行，默认预览/显式确认及跨框架语义改造另需确认。readiness helper被全仓PS1忽略的交付缺口经实际Git反例1F后精确白名单修复；新增内存H2保留/维护/正值反向对照4例，连迁移probe定向12/12，HTTP/status各4/4，默认新目录全量1019/1019、189 XML、0F/0E/0skip、BUILD SUCCESS、exit0、07:37。当前SchemaInitializer为最高优先级ApplicationRunner，旧失败制品ApplicationReadyEvent路径仅作历史。Studio冻结run18独立环境五文件17/17；Swarm整目录首轮5收集错误不算通过，分区余下132PASS/36SKIP/1FAIL（另26 subtests通过），唯一打包失败为uv构建依赖安装时Windows PE拒绝更新，未到产物断言，环境阻断不改判通过。测试不接共享库，正式55/150/24不变。详情、用例和剩余执行门见`docs/tests/observability/恢复库影响核验与保留期安全回归-20261010.md`与恢复身份计划；下方时间点结果均保历史，不代本次共享库签收。

用户明确采用统一9090/9092/8765、共享观测账号库并授权继续；00 R-87～R-89、76 §11.6覆盖N.28末段暂停状态。本机UI根路径，不混历史/obs地址，旧隔离栈PASS不代签共享主库。

限定合同：REL-001复现根因并补稀疏/零/无源/系统隔离反例；总览等本页全卡落定，不借前页batch签内容；诊断1280/900真浏览器正文不被菜单遮挡、长snapshotId不撑宽；洞察冷/热计时，保持96项及同范围/窗口/快照，30秒功能预算不是性能SLO。小问题依既有授权修复，不夹带新子系统/外部部署。

计划及测试子检查分别见unified-platform-remediation-1010.md、jiuwen-unified-platform-remediation-20261010.md。后端默认新时间戳目录全量、前端全量/build、原Swarm源→事实→API→UI。正式94/135/SP8不增号；150 NOT_RUN/24 BLOCKED仅逐ID完整判据另签。初始恢复状态为历史，执行结果以本节后续记录及1010报告为准。

加载依赖补正合同：同主体、revision、授权集合的me刷新不改变查询generation，也不改变expectedSystems、isCurrent、refreshScope的引用，避免无效取消/重发拖延卡片落定；真实撤权仍须同步写snapshotRef，使旧查询在React重渲染前失效。refreshScope用最新auth/user引用，不缓存旧授权；禁止为加速移除范围校验。先补重复me引用反例和撤权反例再改共享hook/provider。截图需等待本页卡片与侧栏布局收敛，1280/900同时核实际DOM几何和禁动画截图；不能凭长截图裁剪就改生产CSS。

1010限定结果：统一manual-20261010-010021新默认全量栈实际7/7，共享库迁移COMPLETED。四角色原密码登录/原Swarm真实事件对账最终5/5；source2=fact2、lost ACK重试幂等、7span/4瀑布/3未知、logs2、无graph.definition按R-86呈现已采集调用而不推业务路径。旧oracle把非admin空授权视失败已纠正，不给原用户补权。加载依赖实际RED2F/25PASS→41/41，前端100文件852/852与build exit0；五页面/七Tab末次1/1全卡加载结束，诊断1280/900正文几何无重叠及禁动画截图可读。原生参考六页专用VIEWER授撤6/6，显式集合403、精确session404、旧洞察拒读、必须手动改选且响应回显新范围；不签生产身份。

性能限定：页面概览5710ms、DOM6659ms；独立3次快照失效重建4286/2824/1787ms（含CSRF、未控制指标缓存），6次缓存概览39～47ms，每重建scanCount加1、缓存不重扫，96覆盖不减。不证明生产P95、数据库/JVM冷启动或1009的14秒根因已消除，冷端分层优化仍开放。

REL-001根因已取证为SqlMetricQueryAdapter.RollingAggregate.freeze嵌套三元表达式将null拆箱；第一长生命周期累计样本无baseline使空桶走此分支。真实H2反例2E均在同调用链，最小改两分支均Double保空桶NO_DATA，不改累计值/峰值规则。修后定向GREEN首轮被另一会话新增IngestSystemGuard与principal签名不一致挡在compile，不能记PASS；用户明确由对方修好，保留其改动，不介入图/安全代码。当前运行backend仍修复前类，待冻结后重新默认目录定向/全量、重建统一栈再做真实API回归。不存在“前端通过因此NPE修复已上线”的结论。

正式验收只读核账：OJ26 PASS/53 NOT_RUN/15 BLOCKED、T029 PASS/97 NOT_RUN/9 BLOCKED，合55/150/24；逐案原判据/源行/历史证据/解除条件导出acceptance-remaining-1010.json，不改变判定。剩余内部门按共享T0身份/映射/存储/安全→OJ协议/生命周期/日志/Trace→图定义独立包顺序，外部门为Finance3、客户Collector10、三方sink5、Studio生产6。独立本补丁review另记；最终整包/全部逐案未签。

末次冻结整合run014201权威补记：5/5+矩阵1/1+快照诊断1/1+撤权6/6，exit0；实际12卡非空/徽章数匹配，全卡落定/两宽几何/旧数与旧快照清除、负例期间停查均已验。概览3600ms/DOM4355ms、重建3896/2527/1805、热读37～77ms；不删前轮样本。限定独立审核完成，完整源判据导出3/3，报告§5与15件精选证据为准。后端新SQL验证门、冷端归因及正式全案仍待。截图另发现总览STALE阈值摘要“预警”与洞察时效“仅历史参考”标签差异，列治理呈现核查而非加载已修；后续先对齐现行治理规则，再反例补正，不改原值或阈值、不以当前加载PASS冲抵。

1010编译修复后接续：用户通知上游图摄入编译已修，实编385主源/186测试源通过。SQL定向首轮30例1F/0E为并发测试线程已提交事实与新稀疏反例身份碰撞；隔离反例系统后默认新目录30/30，实际NPE两新反例通过，无排除full/新部署仍另门。新增部署测试判据见1010报告§6：首累计无baseline不得造值，下一累计130减100只得30；1.2s只转1200ms一次，未映射/运维sibling不写AI fact，并核他系统空结果。合成输入与真实原指标独立双跑分开。运行栈旧pointer READY实6/7，待full绿后自有脚本重启；前端首full856PASS/1FAIL，单跑14/14不代全绿。

STALE差异核查结论：39-AI洞察详设§2.2及InsightRule既有规则明确STALE不参与当前健康/异常，`diagnosisInsight.pushScanItem`仅排WAITING/无值，对STALE仍算阈值，且`okHeadline`按全部扫描分区泛称正常。整改建议沿既有时效规则：历史项保数值/徽章但退出当前阈值行，单列历史参考原因；混合新鲜/历史时只对新鲜可判集合给结论，不得宣称整个分区正常。尚未生产修改；需STALE超阈/STALE正常/混合FRESH反例及真实页面复核，不能按加载PASS销项。

1010接续二批（覆盖上段进行中状态，不删历史）：backend首full1010例1009通过/1失败、0E/0skip；HTTP首次AgentPerformance业务code500并非越权token归零。三视图默认from/to分别取now可使24h偶超目录上限，补5窗口用例先3E后最小改为to一次确定/from回退24h；历史to同适用、显式超窗不截短，定向/full待。前端完整复跑100文件861/861，限制并行2workers未过滤用例；首轮856/857与单跑14保留。部署仍待。

限定审核补正合同：真实机器摄入不用Playwright含header调用日志，安全传输抛固定无cause错误；假token不可达/403/200三检查3/3。拒收以摄入前后计数增加并保存快照，不以历史同名行签收；ledger按system/name/reason聚合，不能证明model独占归属。新增实际0增量FRESH反例，保无baseline的NO_DATA。status只有READY且7/7记录身份全部存活才成功，VerifyMetrics同时要求本次CaptureMetrics；本地口令说明文件只读取末行令牌，不输出。旧6/7栈负例已正确阻断；默认全量绿后重建部署，不共用固定增量目录签收。

二批最新阶段：默认全量target-20261009-192826实编385主源/187测试源，后端1015/1015、188 XML、0F/0E/0skip、exit0、07:19；窗口/SQL/HTTP定向38/38。前端完整861/861及build成功；实际只读门禁4/4（临时子进程身份fixture，不是服务健康证明）。开始默认重建自有统一栈，部署整合验收仍待；上述历史“full待”失效，以本段为准。正式55/150/24未变，STALE摘要与冷端分层归因及完整独立整包审核仍开放。

**N29-BLOCK-RECOVERY-1010（最新部署结果，覆盖上段待测状态）**：新manual033719共享库在端口监听之后才完成SchemaInitializer，SYS DDL锁令本轮源事件首次两次500；随后202/丢ACK503/200但严格对账FAIL，不过滤异常取成功子序列。四角色登录4/4，原生UI实际NATIVE_UI_OK（已截图复核），后续指标/SQL部署反例/页面/撤权未执行。03:43:50最终probe发现603未裁决会话、1405未裁决/孤立轮次并退出；凌晨恢复投影不满足复合身份，旧COMPLETED被追加历史绕过，不能证明当前迁移合法。代理另有非本轮事件409，来源与原因未定，恢复库收口后按event_id分组核查，不混入本轮ACK成功。

小补正：启用Actuator probes，`wait-jiuwen-backend-ready.ps1`只接受本机readiness HTTP200/body UP和backend未退出，代替curl仅判连接成功；HTTP503/404假UP/200非UP/200UP先RED4F，修后连实际身份fixture8/8（17.08s）。这不是真实Spring成功启动证据。应用剩余6进程已按记录身份停止，库/历史/outbox/失败捕获全部保留，无删行/猜归属/关闭门禁/换库。恢复身份裁决与追加迁移/隔离计划见`docs/plans/jiuwen-resume-20261004/recovery-identity-gate-1010.md`，待主人确认；目录结构兼容不代业务身份。正式账本保55/150/24，不签新共享库整包。

## N.31 1013 TOPO-EXEC-03 敏感标识降级合同（OJD-63）

施工状态：代码、自动化、保库部署、共享隐私浏览器及原Swarm/Java常规回归已完成；不新增正式ID、不改变OJ-TOPO-05既有PASS范围。敏感ID无法精确关联是本合同明确降级；原生上游敏感图定义、客户/生产门与最终独立整分支审核不由本包签收。

### N.31.1 统一判定

复用 IngestMaskingPolicy 的现行 pattern 与替换语义，提供单一只读判定“此标识经过现行治理是否会变化”。判定只作用于语义身份字段，不把普通描述/显示名一概当 ID。另将现行掩码输出形态（手机号、证件、卡号、固定 secret 替换词）视为身份歧义：旧记录若已只存掩码值，无法再区分其来源，禁止与字面相同的安全图 ID 精确关联。当前身份字段至少覆盖 graph id、graph run id、graph node id、definition 的 graphId/nodes[].id/edges[].from/to，以及 Graph Run executionId/nodeId/predecessorNodeId；SessionEvent graphRunId/resumeOfGraphRunId/graphId 同样覆盖。

静态拓扑 API、Graph Run API 与 SessionEvent 可靠事实若任一身份字段会被现行治理改写或属于上述掩码输出形态，则拒绝写入，返回固定错误码 `GRAPH_IDENTIFIER_SENSITIVE` 且不得在日志/响应中附带原始值；普通安全 ID 的行为和现有系统范围门保持不变。OTLP span 持续采集，敏感身份值依旧只存掩码值，同时写入固定平台 marker SENSITIVE_ID_REDACTED；不得保留第二份明文身份。

### N.31.2 查询及展示

TraceQueryService 在读取历史 span 时同时识别 marker、尚未掩码的旧值和形似既有掩码输出的身份值；识别敏感身份后，不调用静态 topology/run 精确关联，不从敏感旧 SessionFactEvent 选择 run，不投影可能含敏感标识的 GraphDefinition/BusinessRun。设置固定原因码 graphDefinitionUnavailableReason=SENSITIVE_ID_REDACTED。Span attributes、GraphRun、BusinessRun、graphDefinition 走 API 时不得因旧行而回显敏感标识。

GraphRunView 在 collected fallback 下将原因码映射为通用安全中文说明“图标识已按隐私规则脱敏，无法精确关联定义；当前仅展示已采集调用”；仍保留原始 parentSpanId 森林，不造业务边、不展示掩码碰撞图。不存在 marker/敏感旧值时，沿用原 WAITING_SOURCE 文案。

### N.31.3 验收约束

测试不新增 OJ 正式 ID；沿 OJ-TOPO-05 现有子合同增加敏感图/运行/节点/执行身份的零写、掩码零回显、精确绑定禁止、历史原值/掩码形态歧义和安全普通 ID 正控制。检查原始敏感字面值不进入新事实表、响应体和 UI 文本；不回滚或删除既有历史数据。正式 94/135 分母、既有 PASS/NOT_RUN/BLOCKED 不变。本包不能证明敏感 ID 可精确关联；若需该能力，另立密钥生命周期和迁移设计。

### N.31.4 2026-10-13实施与验证记录

实现落点为 `GraphIdentitySafety` 与三类可靠事实入口、OTLP span属性构建、TraceQuery DTO投影和 GraphRunView 文案。写入口拒绝会被掩码规则改写及现行掩码输出形态，固定返回 `GRAPH_IDENTIFIER_SENSITIVE`；OTLP仅持久化掩码值与平台marker；读路径同时拦marker、旧明文形态和旧掩码形态，禁止精确绑定并提供 `SENSITIVE_ID_REDACTED`。额外核验大于8192字符的敏感 `graph.definition`：隔离HTTP入库后，掩码引用不含原值，未新增 `graph_topology` 行。

本包最终结果：首轮四类定向34/34（含当时11条HTTP用例），追加超长定义后HTTP类12/12，两轮不累计；前端组件7/7、全量109文件956/956及build通过；后端默认fresh1198/1198、212 XML、0失败/错误/跳过、exit0。保库新栈隐私浏览器4/4，原Swarm的四角色/正常可靠事件对账/页面与指标相关回归9/9，Java当前仓Demo UI/HTTP/SSE/日志及相关合同7/7（含两合成日志合同），均exit0。843原生源点、71项匹配、0失败来自本次新栈完整300秒窗口。备份847802368字节SHA相等，604/1405历史内容四次摘要相等；来源/测试输入冻结866件收尾一致。正式判定未新增，账本汇总修正以N.31.5为准，最终独立整分支审核另门。

### N.31.5 ACCEPT-1013-01汇总漏检与复跑入口

收尾发现OJ-TRACE-05明细已PASS，汇总却仍为OJ42 PASS/37 NOT_RUN；旧 `acceptance_ledger --check` 只查ID与BLOCKED字段，不能证明汇总自洽。新增正常未填、陈旧组、陈旧合计及Studio探针词表的只读校验反例，RED三失败后14/14通过；现有账本修前会明确拒绝两个陈旧汇总，修后四账本校验通过。只将OJ汇总修为43 PASS/36 NOT_RUN，四账本逐案行SHA完全相同，不重新签任何案。

复跑入口为 `scripts/observability/verify-jiuwen-graph-privacy.ps1`：核已有手工栈进程身份，从同一密码库只在子进程环境加载凭据，产物限定全新tmp/test目录，既不启停栈也不重置账号。入口实际再次4/4通过；与前一轮四案不累计为八个用例。原生上游敏感ID图定义不是本次合成隐私合同的证据范围。

## N.32 AUTH-1013-01 共用认证壳的提交态防护

历史两轮完整Vitest中，直接挂载AppLayout的401案在默认短等待内停于匿名空业务壳；真实浏览器入口为AuthRoot，不能把该失败等同生产匿名可进入业务页面。当前原样14/14、与AuthContext打乱顺序联合23/23通过，未复现旧超时。

新增受控me promise、async act与React Profiler观察每个已提交DOM，真实AuthRoot/直接AppLayout各覆盖401和强制改密。18条中16通过、两兼容案稳定失败：匿名与强制改密各提交两次业务Layout。原最终页面断言未检查中间提交，故不足以证明“无壳闪现”。根因是AppLayout的RequireAuth只包Content内路由，未包Sidebar/Topbar/Layout；此为已证实局部合同缺口，不声称它是历史等待超时的唯一原因。

修法限定为AppLayout的公共login/change-password分支不变，业务Layout整体再纳现有RequireAuth；内层路由权限门保留，真实入口AuthRoot/provider隔离继续作为权威。不得延长findBy等待、删除原断言、自动重试或放宽后端权限。受控延迟me期间只允许初始化提示，401/强制改密结算全过程不得提交业务壳或目标页；authenticated有权限时应正常挂业务壳，无权限仍403。共享浏览器验证走真实AuthRoot，并验证原生Swarm入口登录和后台数据可访问；不拿组件探针代真实业务。

测试方案/用例按共用认证回归子检查记录，不新增OJ94/T0135编号。正式125 PASS/80 NOT_RUN/24 BLOCKED暂不变；MAPE01的96覆盖与可比数值边界仍待明确答复。作者本包复核不替代最终独立整分支审核。

2026-10-13本包末次：两轮RED均18条16P/2F；最小前置门后shuffle联合27/27，完整109文件960/960、wrapper548594ms与build32316ms均exit0、247输入SHA同。受控浏览器末轮2/2、wrapper12379ms，原Swarm/四角色/五页七洞察Tab共6/6、wrapper111160ms均exit0；后端616输入同复用前包默认fresh1198/212 XML，未新跑。历史前后604会话/1405轮内容与前包同，未启停或清库；22精选加报告23文件秘密扫描0命中。新夹具首轮漏ApiResponse.code导致must-change误走403，修正夹具后通过，不算产品RED；路径/类名核查工具错误另记。正式四账本逐案SHA同，125/80/24不变。MAPE证据重核6件SHA、96唯一项、22可比差异0及74非可比空值原因齐，旧parser类在前包fresh XML为5/5；未获口径答复，保NOT_RUN。旧等待超时未唯一归因、洞察/真实依赖/性能/最终独立整分支审核等另门仍开放。
# 1013 LOCAL46统一收口实施记录（进行中，不增加PASS）

源掩码补正：bank_obs Python SECRET与Java已定ASCII左边界对齐；中文紧邻sk-/ak-密钥真实RED后修，不再依赖Unicode词边界。运输headers/query/path不进入safe_projection白名单；普通正文保留。Context框架/SQLite15切片通过，不代原应用/真实压缩整案；BOM守卫补证不声称修前RED。

### LOCAL46 1014：公共来源状态与通用终态治理补充（施工中）

独立审核LOCAL46-R1～R4已登记 `docs/reviews/observability/LOCAL46统一收口独立审核-20261014.md`。R1实际RED后7绿；R2/R3/R4反例与整改进行中。上下文前驱口径补正：同producer/session不足以证明同owner，按实际agent实例+SID隔离并原子读前驱/落盘/更新；无可信持久owner ID不得跨进程从全session outbox续猜（旧“跨轮直接按sid取上一事实”对这点作废）。只影响引用安全，不撤销已持久源事件或终态。显式拒绝/退休模型绑定不能借ambient SID兜底。混合查询逐系统保状态，强故障不能盖住另一缺源，也不能被缺源降级成较弱状态。

原生修后Swarm6/6加五页面/七Tab1/1，Java原Demo7/7；后端fresh1232是隔离查询历史元数据读侧掩码之前的全量，最新定向15通过，收尾需新fresh。不预签46。

1. 来源能力采用服务端启动配置 `observability.source-capabilities` 的有界JSON：systemKey→feature→{status,reason}；feature固定metrics、logs、sessions、traces、topology、insights，状态仅AVAILABLE、WAITING_SOURCE、NOT_IMPLEMENTED。reason固定SOURCE_DECLARED、UPSTREAM_SIGNAL_ABSENT、CHANNEL_NOT_BUILT、QUERY_NOT_CONNECTED、DEFINITION_NOT_PUBLISHED。未声明为UNKNOWN/UNDECLARED，不能从system名猜Studio、从运维量猜AI有源，也不能把AVAILABLE当有事实。错误字段/重复键/未知状态/超限使配置启动失败。
2. 只读 `GET /api/v1/source-capabilities` 经已登录且任一业务读权限、SystemScopeService授权交集；只返回实际可见系统与固定枚举，不含凭据/profile正文，参数不得赋权。指标空结果在单系统显式metrics缺源声明时返回对应WAITING_SOURCE/NOT_IMPLEMENTED，已有非空事实不遮蔽；无声明维持现有NO_DATA，不能伪造来源诊断。多系统缺源状态分别保留，正值不能被空源覆写。
3. 共用业务壳加可折叠“来源与能力状态”：按当前授权范围/代际读取，不逐框架分叉页面。显式缺能力列原状态及原因；管理员同区读取既有metric-rejections，展示UNKNOWN和UNMAPPED Top-N的名称/计数（权限低者不发管理查询）。切系统/撤权丢弃旧响应，失败显示不可用而非空表健康。Studio尚未接查询的功能用QUERY_NOT_CONNECTED/NOT_IMPLEMENTED，未建通道用CHANNEL_NOT_BUILT；不伪造Studio遥测profile。
4. 通用终态适配器按显式body字段映射，只接受有界标量，不保headers/query/path/未知body。Authorization/cookie/token/secret/password等字段禁止出现在白名单，四类PII在适配输出前掩码；operation/attempt采用严格安全技术ID，异常仅固定码。仅合法W3C traceparent可作为传播参考（非成功证据）；未知/HTTP200/普通完成仍由既有OutcomeProfile判UNKNOWN，不绑定银行字段或代Finance真实receipt。
5. 沿用OJ-LIFE05、OJ-JAVA06、OJ-TOPO06、OJ-E2E05、TC-UI01/02/03，先真实RED，再API/组件/部署浏览器；这些不是仅文档缺口。STO08仍需实际1000span同进程开关掩码交替及完整样本，不允许生产关闭治理。上下文已提交事件不代真实压缩整案；三视图坚持graph.definition/显式执行证据，不猜动态图。

1013用户裁决BOM-04：本期按Python/Java两真实组合通过、Finance/Studio未建通道明确拒绝启动并给原因验收；原“四组合全可启动”保历史，不代表本期交付。生产守卫接受可选显式四项 `observability.openjiuwen.source.flavor/language/schema/profile`；完全不声明维持多源平台模式，部分声明/错配启动失败，已声明未建通道CHANNEL_NOT_BUILT，不用legacy profile回落掩盖。四通道全通后续真实验收仍开放。

Context施工定义补充：显式BANK_OBS_CAPTURE_CONTEXT开启，真实Framework LLM_INPUT及完成态CONTEXT_COMPRESSION_STATE→源outbox；只按明确SID/唯一同SID owner路由，多owner失败关闭。context_version=cv1请求messages内容指纹（无原文），不是上游window_id；caused_by_event_id是同owner适配器已观察事件链，不升级为原生轨迹v2因果。压缩来源operation_id只作受治理payload_ref，未完成不发压缩事件；trace缺失仍可靠交付。真实引擎压缩/原应用验收未闭前PY06/SESSION05仍NOT_RUN。

SESSION-06补正：精确机器POST `/api/v1/sessions/events/batch`，原始数组最多100项且1MB；逐项严格反序列化/独立事务并返回207逐项状态，不以同批坏Instant拒绝所有健康项。反序列化失败仅受限安全身份、摘要及MALFORMED_PAYLOAD隔离，不保存/回显正文或异常message。未知producer保持UNKNOWN；重试不增隔离与事实。新增只读admin隔离列表，权限OBS_ADMIN_DIAGNOSTICS、服务端授权系统过滤、100上限，只回摘要元数据；现有单项入口/授权/幂等不变。设计和测试见local46-1013，整案尚待。

用户要求46本地连续合批，施工/验证编排见local46-1013；不逐小包全量/部署/审核。正式130/75/24与LOCAL46保启动值。SEC-09真实HTTP发现user.id手机号被普通正文掩码，破坏唯一下钻；按56既有stableToken合同补入口user.id/user_id/userId稳定SHA-256前16字节token与显式user.id.token查询别名，32hex已有token保值。仅新摄入，不重写历史，不引入密钥化canonical图身份或更改TOPO-EXEC-03裁决；SHA伪名化不是匿名化。真实Redis、21指标清单、毫秒单位/拒收与运维隔离同一HTTP套件联验。最终fresh/原生/性能/整包审核待；首次夹具窗口/清单变量错误与产品身份RED分列。

## N.33 旧Spring原生会话鉴权与RAG指标对账（2026-10-15，施工中）

执行合同见[legacy-native-regression-1014](../../../plans/jiuwen-resume-20261004/legacy-native-regression-1014.md)。当前正式基线仍164 PASS / 41 NOT_RUN / 24 BLOCKED，LOCAL46为34已签/12未签。本轮原手机UI业务切片已本地E2E 2/2通过，但尚无可新增的正式PASS：TC-REG-03必须等完整原案条件满足后再判。

真实原手机UI已返回HTTP 200和业务完成态；平台Trace中出现同一轮的`RAG:retrieve`与`RAG:rerank`。同轮SessionEvent源端首次投递实际返回401，`HttpSessionEventTransport`按既有规则将4xx记为永久失败并落DEAD。平台`/api/v1/sessions/events`要求机器Bearer；根业务outbox当前未发送该凭据。这是根载体传输配置缺口，不修改平台鉴权。已发生的DEAD行和eventId保留；修复后用新的原生会话验证，不手工重置或改写旧行。

最小修复范围为`SessionOutboxConfiguration`与`HttpSessionEventTransport`：从宿主环境变量`OBS_INGEST_TOKEN`注入机器凭据，配置的HTTP传输添加`Authorization: Bearer`；原三参数构造器及空凭据无头行为兼容，平台仍按401永久拒收；请求禁用自动重定向，避免凭据随跳转发送。不得记录或回显凭据，浏览器控制台身份不得复用于机器摄入。端到端入口只在运行子进程环境内传递凭据。

首轮真实HTTP应用上下文和原生端到端都证实header缺失、平台返回401。实现将凭据固定接入宿主环境变量`OBS_INGEST_TOKEN`后，定向运输/bean测试4/4通过：真实配置bean带Bearer、重定向响应保持302且目标未收到Authorization；既有三参数传输兼容。测试使用固定迭代目录，不作正式fresh证据；新制品原手机UI的SENT→平台Replay验收仍待执行。空凭据不发header并由平台按401拒绝，旧DEAD行保留。

首轮RAG阶段快照（已由N.33.2复验替代）：HTTP 200且Trace含真实retrieve/rerank；RUN-006响应未持久保存、断言未满足。二轮已在断言前保存受限字段API响应并有界轮询，核对服务端`metric_fact`/查询与目录维度，未seed或改阈值。REL-018正负源样本仍未验证，等待真实模型成功/故障来源；controller强制异常不签收。

Root Spring载体已有`GraphDefinitionRegistry`并导出`graph.definition`。旧图场景仍需按实际definition与显式执行事实复测；不把Java Run View缺definition的限制套到Spring，也不从Span时间顺序造图边。旧测试mock的`ACCEPTED`不是可信交易receipt；当前Demo `MockBankingService`与SessionBridge都不提供真实结算receipt，本包不绕过受保护写入口、不以Agent turn伪装金融终态。若原案必须真实receipt，记录成待业务侧提供可信发布通道后再验。

旧18文件/102用例的末次83通过、4失败、15跳过仍是诊断，不是完整验收。只有原生RAG指标/图事实、可靠Replay与可信终态前置均有证据后，才集中跑一次完整102并按原判据决定TC-REG-03；任何未闭能力继续NOT_RUN，不改变229分母。

### N.33.1 独立审查补正与同轮证据绑定（2026-10-15）

只读独立审查未发现Critical；阻断签收的Important为启动/停止默认phase不一致、机器token被Collector和Vite无差别继承、artifact缺新鲜性与SHA provenance、Trace/metric断言可被历史事实误满足、Replay未核Outbox SENT及事件身份。已分别收紧：停止器phase默认与启动器同为`auth-rag-1015`；启动器要求`target-YYYYMMDD-HHmmss`默认输出、必填构建开始时刻且制品修改时间不得早于它，`state.json`记录制品路径/SHA-256/字节数/时间；`OBS_E2E_INGEST_TOKEN`只在Collector启动时注入，`OBS_INGEST_TOKEN`只在根Spring启动时注入，启动前清除继承值，Vite配置对任一变量存在即拒绝加载。credential仅进子进程环境，不进入进程参数/日志/manifest。

原生E2E现要求 Trace 列表与详情的`systemKey + sessionId`精确匹配本次原UI返回值，并核同一详情含真实RAG spans、持久`graph.definition`节点/边及同一graphRunId下显式GRAPH_NODE执行事实；不按时间补路径。指标查询范围从本轮开始时间起，保存API状态/meta/sourceUpdatedAt/points/tags，只接受`sourceUpdatedAt`晚于本轮请求、SQL-backed且有非零样本的RUN-006/RUN-007/QLT-011，`applied_systems`必须含本次system。Replay须返回相同session/system/producer，turn.traceId必须等于该Trace；停根服务后以只读H2 SQL将源`session_outbox` SENT eventId集合与平台`session_event_inbox`/`session_fact_events`同身份事实逐项对账，并从平台`metric_fact`按本轮`observed_at`核RAG原始/目录事实。API同窗点不得替代数据库对账。

历史构建快照（由N.33.2更新）：`spring-native-evidence.test.mjs` RED 2/4后GREEN 4/4；Vite凭据拒绝加载2/2；机器认证定向6/6。初次Maven调用被PowerShell stderr处理打断，后续默认fresh完整package实测374测试、2失败、0错误、0跳过；失败仍是未改源文件的Collector配置测试期望与当前pipeline不一致，以及`ChatService`日志出口治理。新安全runner已用该时间戳制品完成独立原生E2E；`-DskipTests package`制品只供该E2E，不能称完整Maven绿或正式发布制品。

### N.33.2 原生Spring二轮业务与可靠事件闭环（2026-10-15）

**运行边界与构建**：只使用隔离平台副本`19490/19492/19465`与本轮原生业务`18880/18882/18883`；共享栈未启停，根业务/Collector/原手机UI端口均环回。启动期只读复制`skills/wealth`并核逐文件SHA；模型参数不通过浏览器route伪造。默认fresh完整Maven目录`target-20261014-170840`共79份XML、374测试、2失败、0错误、0跳过；失败为`ObservabilityConfigurationTest.collectorDemoConfigurationUsesTheSafeAuthoritativePipeline`与`TelemetrySourceLeakGuardTest.productionSourcesDoNotUseKnownRawTelemetrySinks`。随后独立fresh `-DskipTests package`目录`target-20261014-171258`构建成功，仅作为隔离E2E制品，禁止作为全量测试/正式发布绿证据。

**根因与最小运行配置**：第一轮RAG batch是HTTP 200但落到`UNKNOWN`，原因是Javaagent Trace资源名与Spring Micrometer的`service.name`不是同一配置源：应用默认为`mobile-ai-demo`，登记producer映射只含`mobile-ai-bank-agent`。本轮只在测试启动参数加`--spring.application.name=mobile-ai-bank-agent`，不改平台身份映射或普通查询ACL；启动日志确认新Spring进程名及注册服务名一致。隔离Vite代理已精确放行本轮UI来源，预检HTTP 200；浏览器业务事件请求8次、202为8次、失败0次。

**真实原生证据**：原手机UI截图经目视确认页面完整，真实产品解读POST HTTP 200/SSE完成，Playwright无route mock，E2E 2/2通过（首测9.065秒，Replay 0.090秒，总11.6秒）。Trace与本轮`systemKey=mbank-demo/sessionId`精确一致，含`RAG:retrieve`及`RAG:rerank`；持久graph definition含5节点/6边，同一run有3条显式GRAPH_NODE执行事实。会话event身份、metric响应、页面证据保存在忽略目录`tmp/test/jiuwen-next13-20261014/spring-native-auth-rag-1015-service-name/`。

**可靠事件逐项对账**：源SQLite `session_outbox`本轮event为`SENT`、attempt 0。停根服务后只读H2核对源eventId在`session_event_inbox`唯一命中`PROCESSED`，在`session_fact_events`唯一命中`COMPLETED`；两平台事实均与源producer/session/sequence/system完全相同，事实turn.traceId等于同一Trace，Replay API HTTP 200且system/producer/session/turn trace全匹配。前一新会话与本轮两event也均完成相同身份链，不改写首轮401/DEAD历史记录。

**指标双跑与边界**：本轮metric batch HTTP 200，`applied_systems`包含`mbank-demo`，RUN-006/RUN-007/QLT-011皆FRESH且各有1个非零样本点，sourceUpdatedAt为本轮之后。H2同窗直接查询到RUN-006/RUN-007各1行`source=otlp/agg_window=raw`；`__RAG_HIT_RATE__`原始信号另1行；QLT-011按现有`RagHitRateProjection`从该原始信号SQL派生，API标记`sql-rag-derived`，不是要求另存QLT-011原始行。未seed、未写数据库、未改度量门槛。二轮根Spring、Collector、原手机UI已按PID/可执行路径/UTC启动时间校验后停止；隔离平台副本与其历史数据保留。

**未签收项（N.33.2当时快照）**：该切片不提供真实模型失败样本；此项状态由N.33.3补充为“成功/失败provider span已取证，raw counter治理映射与metric_fact未闭环”，REL-018仍OPEN。可信服务端资金receipt发布者仍未发现，MockBankingService/SessionBridge/浏览器ACCEPTED继续不作收据；TC-REG-03原18文件/102须前置全部达标且单次整批全绿，当前正式164/41/24不变。旧图兼容全场景、可信receipt、整案102、OS冷盘性能以及全分支独立审核继续单列。平台Trace功能性首屏5秒已有当前源码匹配的9/9浏览器证据，不在本次原生Spring包中重复。

### N.33.3 REL-018真实 provider 正负样本与治理计数器缺口（2026-10-15）

本补记记录本包实施前的真实证据及缺口，不修改REL-018原始source signal、raw metric ingestion、metric_fact/API/UI判据，不新增目录指标ID。该段“Span替代仍待裁决”是本包开始前的历史状态，用户随后明确选择继续raw-counter/metric_fact门槛，详N.33.6；在实现与真实原UI复验完成前不改变正式判定。

- **成功对照**：使用原手机UI和真实provider链路，同一已登记system/producer取得3个模型调用span，状态均为UNSET；浏览器没有route mock或controller异常注入。
- **失败样本**：仅把wealth-interpret本次调用的model标识覆写为不存在的哨兵值，endpoint、credential、代码路径保持不变。原UI请求HTTP 200并以SSE完成返回；对应模型span为ERROR，error.type为NotFound。不声称已测得provider HTTP状态码。
- **REL-018 API与页面**：服务端返回FRESH，来源标识为sql-derived:__raw_llm_call_failed,__raw_llm_call_started，最近5分钟点为0.333333、样本数3；授权scope为mbank-demo。原页面选择同一system后24小时加权值11.11%，与页面自身batch响应加权值一致。5分钟33.33%和24小时11.11%分属不同窗口。
- **来源解释**：RecordingRuleDerivedQuery.queryLlmLifecycle的SQL fallback从system-scoped LLM spans计算started/failed operands；内部source key不表示已持久化原始counter事实。GET /api/v1/ai/debug/metric-names显示legacyDualWrite=false、无LLM raw names，E2E最后在“raw started counter必须可治理查询”断言失败。先前rejection evidence将llm.call.started/failed列为UNMAPPED；当前包未从原始counter直接核到可签收的metric_fact。
- **Collector边界**：本phase末次只读scrape的累计accepted points=8799、sent points=8799、refused points=0；为Collector进程累计值，不是单次provider请求delta，也不证明下游catalog mapping或metric_fact入库。
- **执行结果与保全**：rel018-finalcheck2-1015单用例实际1失败，失败点只有raw-counter mapping断言；provider span、SQL派生API、授权系统、页面值对账均已在此之前通过。目视截图、API请求JSON、Trace span摘录及原始Playwright日志保存在tmp/test/jiuwen-next13-20261014/spring-native-rel018-invalid4-1015/。根Spring、Collector、原手机UI使用phase PID/路径/启动时间校验后安全停止，SQLite/H2/日志和失败证据保留；owned观测副本未停，共享9090/8765未触碰。

**当时继续判据（裁决前历史）**：原始metric门槛要求有治理映射、系统归属、映射版本、受限标签和H2 metric_fact证据；Span-derived替代需用户明确批准。现行选项及实施合同以N.33.6为准：用户选择保留原始门槛，批准隐藏操作数接入；不切换Span权威。

### N.33.4 可信金融 receipt 发布源代码审查（2026-10-15，只读）

本包只确认原有能力边界，不改业务行为、ACL或事实模型，也不新增PASS。源码定位：

- BankingPort目前直接返回MockBankingService.TransferResult；接口注释明确Demo数据来自MockBankingService，当前默认实现是无条件注册的@Service。
- MockBankingService.executeTransfer仅用本机毫秒时间取模生成TXN流水号，并直接返回success=true和展示文案；未调用银行服务、未检查真实提交结果、未持久化结算回执。该对象不具备trusted receipt语义。
- WealthPurchaseGraphConfig.purchaseReceipt从graph state读取orderStatus、orderId等字段并拼接用户展示文本；这是Agent展示结果，不能独立证明交易已提交或结算。
- BankController在SSE结束时调用SessionBridge报告会话；SessionBridge只按turn status发布TURN_COMPLETED或TURN_FAILED及安全会话投影。SessionEventType不含FINANCIAL_RECEIPT/TRANSFER_SETTLED事件；SessionEvent记录也没有专用receipt身份字段。HTTP 200、SSE完成和Agent turn均与金融真值分离。

**判定与后续输入**：当前旧Spring载体不提供可信资金终态发布源，故真实receipt验证不能由观测平台或本地demo补造，保留NOT_RUN/外部依赖。若业务侧后续提供真实银行/交易服务，应由该服务返回不可伪造的receipt/operation身份、终态、发生时间及原生trace/session关联；适配器只投影最小安全字段并通过可靠publisher幂等持久化。账户、卡号、余额详情及原始对话不得进入遥测receipt。没有真实服务与成功/拒绝/超时/重试样本前，不重跑或签TC-REG-03。

### N.33.5 历史Spring图定义与旧图UI场景补测（2026-10-15，部分通过；早期E2E-094 NOT_RUN快照已由末次复验更新）

本补记只记录owned副本的只读历史查询与浏览器验证，不写共享库、不新建业务事实、不新增正式PASS。Spring根载体确有`GraphDefinitionRegistry`，因此本结果验证的是Spring原生图定义路径，不套用Java Run View无上游graph definition的限制。

- **历史样本矩阵**：在`systemKey=mbank-demo`读取7条已持久化Trace，覆盖definition规模`1/2`、`5/6`、`6/7`、`8/9`、`11/12`，结果含4条`COMPLETED`及3条`WAITING_USER`。七个Trace均打开旧hash深链并加载真实图定义节点；代表页面截图目视通过。该矩阵是诊断性只读浏览器矩阵，不等同正式逐案签收。
- **执行边证据**：七条样本均无`businessRuns`边执行证据。definition描述可能的图拓扑，不能单独证明本次运行经过该边；因此本轮不标记任何业务边为`OBSERVED`，不以span时间/并列顺序连边。缺少显式边事实时保留未知/未观测语义。
- **正式E2E**：针对现有用例，`E2E-092`与`E2E-097`在隔离owned副本、system-scoped查询下通过（2/2）。旧阶段`E2E-094`只查最近100条并SKIP；该结论仅表示窗口未命中。owned H2全历史只读SQL找到21条有L0祖先/TransferGraph的trace，16条同时有L1，其中9条不存在≥2秒span。现有用例已改为按全部授权分页查找，并将L1和无慢span加入筛选条件，使查询前提与后续DOM断言一致。由于本次只有共享9090/8765监听，E2E安全fixture要求isolated端口，本轮未运行真实浏览器；E2E-094仍NOT_RUN，不能把候选查询或SKIP当PASS。
- **回归状态补记**：分页helper合同测试2/2通过。默认并行Node观测全量70项中68通过、2项`ledger_visibility_probe`在5秒可见性期限断言失败；该文件单独复跑4/4通过。并行JVM启动负载是可能原因但尚未证实，完整Node套件保持FAIL，不将其写成通过。该测试差异不改变候选集/页面结论，E2E-094仍NOT_RUN。
- **证据与边界**：只读矩阵摘要位于ignored `tmp/test/jiuwen-next13-20261014/legacy-graph-native-matrix-1015r4/summary.json`，历史目标浏览器产物位于同级及`browser-old-graph-targeted-1015`、`browser-old-graph-100-check-1015`目录。新分页行为合同测试位于`test/observability/trace-page-search.test.mjs`。改动仅在测试选择器，不改业务/平台生产代码、身份、ACL或原用例展示断言。

结论（末次复验前快照已更新）：静态图定义能在旧真实Trace中呈现；全历史候选中已有一条真实L0/L1/TransferGraph parent-chain经system-scoped API和E2E-094页面断言，等缩进与无慢徽标检查1/1通过，故旧Trace扁平结构展示有真实页面样本。仍无显式businessRuns边事实，不能声称运行时业务边或动态路径已验收；也不把单样本页面通过外推为旧图全部状态兼容。完整TC-REG-03仍需REL-018原始metric门、可信receipt前置、其余有效旧图场景及原18文件/102整批满足后再按原门槛执行；正式账本保持164 PASS / 41 NOT_RUN / 24 BLOCKED。

**末次隔离浏览器复验（2026-10-15，更新本节较早的NOT_RUN快照）**：全历史候选SQL仍只用于从owned H2副本挑选样本，候选以精确`traceId`通过system-scoped列表/详情API进入真实页面；不绕过授权API。`trace-page-search.test.mjs`现为4/4通过，包含精确traceId只请求一页及大历史禁止逐条无界详情扫描。Playwright实际页面断言1/1通过：Trace详情显示L0/L1/TransferGraph结构，且无慢徽标；保留页面既有断言。测试针对21条全历史候选中的一个真实trace，不读取或写入共享业务库。

运行边界：测试服务使用新建owned H2副本`tmp/test/e2e-094-isolated-20261015-r1/db/`与隔离loopback端口；源acceptance副本未被服务打开，共享9090/8765未停止或改动。Playwright报告为1 passed；外层PowerShell runner的Vite根进程清理匹配未命中，故runner整体曾返回非零。随后以PID、可执行路径、启动UTC识别唯一自有进程树并停止，确认隔离端口释放；修正后的匹配逻辑通过AST及正则标记检查。故页面断言可记本次通过，runner清理合同不记通过。

分页helper专项4/4；最新完整`node --test --test-concurrency=2 test/observability/*.test.mjs`为72/72、exit 0（153.55秒）。这只关闭该次选择器与浏览器断言回归，不新增正式验收PASS。没有`businessRuns`边事实，definition及parentSpanId均不证明运行时边；动态路径、keep-open全场景、可信receipt、REL-018真实raw failed operand、原18文件/102整批及最终独立整包审核仍OPEN，正式164/41/24及TC-REG-03不变。

### N.33.6 REL-018隐藏原始操作数接入（2026-10-15，实现已完成，原生负样本待补）

**用户裁决与目标**：沿用REL-018原始source signal和raw metric ingestion/metric_fact/API/UI判据；不以Span重建操作数。对`llm.call.started`和`llm.call.failed`建立仅供REL-018内部派生使用的隐藏操作数，不新增公开目录ID，不提供面向普通查询/API的raw指标入口。完成目标是：真实OTLP单调Counter Sum进入按system隔离的私有`metric_fact`，`REL-018`从持久raw事实派生；无raw事实必须为NO_DATA/WAITING，不得回退Span。

**实现合同**：

1. 在`legacy-default-v1`语义映射配置中对两个精确来源名映射到既有内部键`__raw_llm_call_started`、`__raw_llm_call_failed`；profile `semantic_mapping_version`同步升级。`SemanticMappingRepository`只允许这两个保留的内部映射键，未知公开目录ID仍启动失败。该profile版本写入私有事实的`source` provenance（`otlp-map-<version>`）；不增数据库列，也不把版本/来源标签塞入公开维度。
2. 只接受OTLP `Sum` + `COUNTER` + monotonic=true + DELTA/CUMULATIVE temporality + 无单位或单位`1` + 有限非负值。`model`必需且有长度/字符预算；失败counter还需`error_type`；只投影`model`与`error_type`，其余属性不得落入metric_fact tags。Histogram/Gauge、非单调、负值/NaN、缺model/缺failed error_type拒收，不写事实。
3. 私有facts保留systemKey、sourceSeriesKey、窗口、temporality、profile版本provenance和幂等指纹；同一payload重试不增加行。多个source series各自累计基线，按授权system和时间窗读取；不同system先独立派生，不跨system合并分子分母。
4. SQL内部查询只为REL-018 evaluator读取两种保留metric ID；公开catalog/list/metrics query仍由BackendMetricCatalog拒绝该ID。现有Span查询不再为REL-018 raw operand提供回退值；raw缺失返回NO_DATA而不是span-derived FRESH/STALE。
5. 不新增正式用例ID或削减原案。定向测试需覆盖： profile mapping/version、真实OTLP JSON→H2事实、重试幂等、Delta/Cumulative基线与reset、system隔离、model/error_type过滤及额外PII标签丢弃、非法counter拒收、隐藏ID不进入公开catalog、REL-018只读raw facts且无raw时不调用Span替代。最终仍需原手机UI真实provider成功+NotFound、Collector导出、H2行、API及页面同scope对账；这套本地RED/GREEN不单独签TC-REG-03。

**边界/回滚**：不改金融receipt、不写MetricFact手工fixture、不改REL-018公式、目录数、ACL或共享服务。关闭对应OTLP profile规则/回退本包代码后，计量面恢复原行为；新增私有历史facts可保留但不再被公开目录读取。验证使用owned副本和新制品，不清理历史事实。实现/定向门通过前仍保持正式164/41/24与REG03 OPEN。

**实现与验证状态（2026-10-15）**：已完成精确profile映射、私有ID识别、Sum monotonic Counter校验、system/sourceSeries/profile provenance、有限标签投影、幂等与DELTA/CUMULATIVE处理、SQL内部投影及Span回退移除。RED后定向批次36/36、raw事实专项6/6；默认fresh后端全量为227份Surefire XML、1265测试、0失败/错误/跳过，BUILD SUCCESS。前端H2读取器4/4且原生E2E脚本语法检查通过。私有事实经API目录仍不可见的合同以定向测试为准。

**原生UI重测结果与问题处理**：隔离副本后端使用上述fresh构建目录，历史H2文件保留、`OBS_RETENTION_DAYS=0`、`sharedDatabaseTouched=false`；原手机Web UI、Spring业务服务及Collector均真实启动并通过就绪探针。一次原生请求出现3个真实成功模型span；只读H2 SQL在该请求前2分钟起算的窗口看到`__raw_llm_call_started` 37行、聚合值3、2个source series，profile source为`otlp-map-2026-10-15.1`，无`__raw_llm_call_failed`行，精选输出为`tmp/test/jiuwen-next13-20261014/spring-native-rel018-native-20261015b/raw-counter-fact-summary-r1.txt`。浏览器用例因此在“provider ERROR span”断言失败，未执行后续REL-018 API与页面断言；Playwright JSON为1 unexpected、0 expected。复核确认该次`start-spring-native.ps1`调用没有传可选`-ModelOverride`，所以业务服务沿用正常模型配置；这是负样本启动参数缺失，不能判产品映射失败，也不能把该用例记通过。测试运行器另将`NO_COLOR`/`FORCE_COLOR`提示作为PowerShell native-command error输出，需在下次运行器中消除该环境噪声。

**安全与剩余门**：配置检索命令曾意外将本机provider密钥打印到工具输出；未在文档或报告复述，已告知用户按已暴露处理并轮换。该原生phase的Spring、Collector、手机UI进程已按PID、可执行路径、启动UTC验证后停止，隔离H2和失败证据保留。密钥更新后才能重新发provider请求；重跑须显式把测试用无效model覆盖传给Spring进程，再逐项核实真实NotFound span、raw failed fact、REL-018 raw派生API及页面同scope展示。此前技术合同不变，未提供安全凭据前不再发送外部模型请求；不修改TC-REG-03或正式164/41/24。

**负样本启动参数复核（2026-10-15）**：`node --test test/observability/spring-native-launcher.test.mjs` 8/8通过，确认可选`-ModelOverride`只经白名单生成`--models.wealth-interpret.model=...`并加入Spring启动参数；不传时保持正常配置，含shell元字符拒绝。该测试只证明本地参数合同，未启动业务服务、未访问Provider；上次失败phase仍不补记。用户完成本地Provider凭据轮换并确认后，下一次原生执行需显式传`-ModelOverride codex-rel018-nonexistent-model`，再验证真实NotFound span/raw failed fact/API/UI。

### N.33.7 可靠事件 Outbox→Inbox/Fact 自动对账探针及停机后复核（2026-10-15，单run子条件复核通过、完整原案未签）

本补充只增强已有原生Spring并行E2E的验证自动化，不改变业务写路径、事件模型、ACL或正式用例判据，也不新增正式ID。

- `test/observability/fixtures/spring_native_reconciliation.py` 仅接受位于本仓`tmp/test/`下的SQLite文件，使用只读连接和参数化过滤；SQL只选择`event_id`、`producer`、`session_id`、`sequence_no`、`event_type`、`status`，不读取或导出`payload_json`。平台侧由测试通过H2 Shell执行限定system/producer/session的SELECT，只取Inbox与Fact所需身份/状态/trace字段；H2文件与源SQLite路径都必须位于owned `tmp/test/`，不允许回落共享库。
- `e2e-spring-native-coexistence.spec.mjs` 在Replay已返回同一session/trace后核对单个真实`TURN_COMPLETED`：源Outbox为`SENT`，Inbox为`PROCESSED`，Fact为`COMPLETED`；三个eventId、producer、session、sequence一致，平台systemKey及Fact traceId也与本轮一致。输入限定为数据库投影字段，精选JSON不含payload。
- `e2e-spring-native-coexistence.spec.mjs` 在Replay已返回同一session/trace后核对单个真实`TURN_COMPLETED`：源Outbox为`SENT`，Inbox为`PROCESSED`，Fact为`COMPLETED`；三个eventId、producer、session、sequence一致，平台systemKey及Fact traceId也与本轮一致。输入限定为数据库投影字段，精选JSON不含payload。
- 新增`test/observability/fixtures/spring-native-poststop-reconciliation.mjs`：要求已有run状态记录停机时间和经身份校验的停机标记，summary时间晚于停机；再按PID、可执行路径及start UTC复核原进程不在运行，才允许查询源SQLite和平台H2。源SQLite仍由只读、参数化reader读取；H2只允许既有owned file-backed库，URL选项白名单为必需的`AUTO_SERVER=TRUE`、`IFEXISTS=TRUE`及可选`MODE=MYSQL`、`DATABASE_TO_LOWER=TRUE`，拒绝`INIT`和其他非白名单选项。phase、状态、summary、SQLite、H2数据库文件和结果输出均解析规范真实路径并限制在本仓owned `tmp/test/`，阻断目录junction及数据库/证据文件symlink逃逸。平台只对固定表/列执行system、producer、session限定的SELECT。输出只包含身份、状态与event ID SHA-256，不含payload。
- 对既有真实UI run `spring-native-auth-rag-1015-service-name`做停机后复读：state记录停机时间为`2026-10-14T17:49:18.9210827Z`，三项原进程当前均未运行；停机后source summary及本次复核结果晚于停机。SQLite Outbox 1行SENT，Inbox 1行PROCESSED，Fact 1行COMPLETED，system/producer/session/sequence/eventId哈希及Trace均匹配。该真实run本身来自先前原手机UI成功E2E；本次只读复核未重新运行业务UI或Provider，只闭合这一个样本的“停根后取证”子条件。
- **H2限制及处理**：H2 `AUTO_SERVER=TRUE`与`ACCESS_MODE_DATA=r`组合不受支持；不为强行文件级只读而改变连接模式。本工具使用既有owned副本AUTO_SERVER连接、要求精确`IFEXISTS=TRUE`防止建库，且SQL路径只执行固定身份范围SELECT；准确表述为SQL只读查询，不声称H2连接级只读。
- RED/GREEN：原JS身份合同4/4，Python SQLite reader 3/3；停机门、H2连接选项和真实路径边界行为用例先红后绿11/11。反例覆盖INIT连接脚本、phase junction、H2数据库文件symlink、状态文件symlink、结果文件symlink；实现期间修正Windows file URL路径解析，并用CIM身份探针处理不存在PID。相关E2E脚本语法检查通过。设置本机H2 JAR及投影构建目录后，完整`node --test test/observability/*.test.mjs`为68/68、exit 0（82.45秒）。既有真实run重新复核仍为停机后source SENT、Inbox PROCESSED、Fact COMPLETED各1条，身份及Trace一致。H2官方功能说明列明`INIT=RUNSCRIPT`会在连接时执行脚本；本工具因此拒绝白名单外URL设置，不以固定SELECT命令抵消连接副作用风险。
- 运行失败及边界保留：早期在线E2E身份合同仍只是在线诊断；另一次尝试给AUTO_SERVER增加文件级只读标记被H2拒绝，没有执行任何DML。Python观测全目录曾因本机缺`psutil`、`openjiuwen`及`openjiuwen_studio`而收集失败，未安装依赖；本包没有重跑全Python目录。
- 本轮未重跑原生手机UI/Provider，也未发送模型请求或重启业务服务。一次run的停机后事件证据不覆盖REL-018负样本、可信receipt、旧图全场景、原18文件/102整批或独立整包审核；不新增正式PASS，TC-REG-03仍OPEN，正式164/41/24不变。

## N.34 平台 AI 洞察冷端诊断性能（2026-10-15，功能通过、性能未签）

本节记录对既有 R12-COLD 页面/快照用例的隔离诊断补测，不新增正式用例ID、不改正式账本，不改变 AI 洞察规则/目录/缓存合同，也不提出新的性能阈值。

- **隔离与样本定义**：使用owned平台副本`19490/19492/19465`和隔离H2 `tmp/test/jiuwen-next13-20261014/acceptance-copy/data/observability`；状态记为`sharedDatabaseTouched=false`。三个样本均使用全新Playwright BrowserContext，且首个洞察请求前`scanCount=0`；后两个样本各自重启副本JVM与Vite。首个成功样本复用了刚启动、但已跑过一次错误路由到Dashboard的进程，该失败路由没有触发洞察扫描，故首样本只标为洞察扫描缓存冷，不冒称应用冷启动。H2历史数据保留，SQL查询、Metric Redis cache关闭。首个overview后scanCount为1，7 Tab共用同一snapshot；用例末尾显式快照refresh后为2。所有样本都不证明物理磁盘冷或生产P95。
- **运行器根因**：失败E2E把入口固定为`/obs/insight`，但该owned copy运行Vite开发服务，`vite.config.js`的base为`/`，`main.jsx`据`BASE_URL`使用根basename；因此命中SPA通配路由并回到Dashboard。页面截图显示洞察菜单已授权；把临时runner改为根URL、移除`OBS_E2E_BASE_PATH=/obs`后原E2E通过，未改产品代码。重复采样runner另误将应用端口`19490`当Actuator端口，401导致等待；已停止该循环，按精确进程身份确认退出并将探活改为`19492`后重跑。
- **三次结果**：`cold-nextpack-1015c-root-base`为API/首屏/七Tab/refresh `7224/9326/13048/4346 ms`；`repeat-1`为`8057/11907/16452/4546 ms`；`repeat-2`为`7930/12137/16766/4386 ms`。三次均96项coverage、7 Tab、同一snapshot，功能E2E 3/3通过。热overview两次为`72/54`、`102/56`、`60/59 ms`。指标状态仍按原逻辑包含`WAITING_*`、`NO_DATA`、`STALE`，coverage计数不冒充数据可用率。
- **判定**：首洞察API范围`7224–8057 ms`、首屏`9326–12137 ms`、七Tab`13048–16766 ms`，当前没有批准的洞察性能门槛。样本尚未做SQL/JVM分段profiling，不能归因给单条查询；物理冷盘/P95不在本次控制范围。故只签“诊断性功能E2E 3/3”，性能和OS冷端保持OPEN，正式`164 PASS / 41 NOT_RUN / 24 BLOCKED`及TC-REG-03状态不变。
- **证据**：精选摘要与文件SHA在`docs/tests/observability/jiuwen-cold-insight-performance-20261015.md`；详细`cold-insight.json`及Playwright JSON留在ignored `tmp/test/jiuwen-next13-20261014/acceptance-copy/browser-cold-nextpack-1015c-*`。最终自有副本按PID、可执行文件、启动时间验证后停止，隔离H2保留；共享9090/8765未启停。

### 信用卡权益接入补充

2026-12-24 本地信用卡权益联调沿用 REL-018 模型错误率定义。legacy-default-v1 与 openjiuwen-v1 按精确名称接收 llm.call.started、llm.call.failed，内部操作数先于通用属性匹配，仍验证单调计数、单位和有界维度。单次调用仅在实际发起时计一次开始，异常或空回答计一次失败。以 Prometheus 规则或持久化操作数计算，不按 Span 回填历史数据，不新增可公开查询的内部 ID。

Agent 性能明细按可归属的模型 Span 和 ERROR 状态聚合。显式 invoke_agent 调度先于 L0/L1/L2 旧命名规则判定。Trace 列表调用数与详情的 GEN_AI 语义一致。信用卡合成模式的图节点在分支条件通过后计时，仅保留受限的用户消息及回答预览，禁止导出模型凭据、系统提示和推理原文。日志按系统、会话生产者、会话、Trace、Span 关联。本地三个 JVM 与唯一会话生产者的映射限于独立演示 Collector。

[本地复核记录](../../../tests/observability/credit-card-a-1224/增强复核.md) 只覆盖合成查询，不改变其他载体或正式签收状态。
