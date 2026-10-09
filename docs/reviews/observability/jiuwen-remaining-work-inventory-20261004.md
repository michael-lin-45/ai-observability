# Jiuwen 剩余任务去重清单（2026-10-04）

1009收尾最新：五页系统范围/真实查询与洞察readiness七Tab加载落定/同快照限定通过（最终matrix25.3s），不签总览全卡内容或几何。独立截图发现总览仍有“加载中”卡片、诊断左侧被侧栏遮挡，根因未定，纳R13真实全页/布局补测，不用toBeVisible代全可读。另他方修改标准/手工脚本共用主库并补账号，非本轮已验隔离库；本轮obs-backend/obs-ui退出，旧READY实际5/7。暂停进一步启停/DB操作，待用户确认施工归属与库合同，保他方修改/原证据。不能按历史READY或旧隔离库PASS宣称当前入口/共享库已验。

1009交接附测新增待增强：原Swarm对账/四角色5/5，但洞察概览实测响应14088ms，初始页面矩阵5s等待FAIL；按既有API30s有界响应与内容落定补测试合同，不签冷洞察性能。运行日志REL-001多次batch NullPointerException WARN并安全降级，尚未定位，纳R11/R12真实源/查询反例包，未签缺陷关闭；不能拿等待补正掩盖该异常。

**1009最新N.28/R-85限定增量：** Java执行边界真实日志完成，不再是0。文案补正后入口111652六例、sample0 111937一例，源/SQL/API各2、时间0ms、同页撤权清旧；取消按两个task turn日志各2和可靠trace/outcome对账。模块全量、四SHA、独立复审与运行方法见[日志报告](../../tests/observability/jiuwen-java-native-logs-20261009.md)。下方“Java日志待做/0”均为历史，但R03并未整体关闭：原生两个同时活动Task/旧rail精确Trace隔离、无活动stream外部取消/INPUT_REQUIRED、callback前崩溃/持续故障仍待。日志仅有界遥测，不签全量Logback/可靠日志；OJ-LOG-03尚缺日志页直接跳session，sample0 Trace404 UI点击未单独验。

**下一包顺序与依赖：** 优先R12/R17按现行逐ID清单补已有环境可执行判据（含日志直接会话导航），不以JUnit数或这次6+1子检查自动改整案PASS；同时梳理原生并行/等待/崩溃合同，再按风险施工。R11原生RAG、剩余目录双跑/历史污染及版本化canonical按独立包。账本仍55 PASS/150 NOT_RUN/24 BLOCKED，24按Finance3/客户Collector10/外部Sink5/Studio生产6，无环境不解除；通用可信用户/生产ACL/TLS、整交付独立审核/受保护重构/精确提交另门。历史17待交付为登记包数，不由日志一个切片直接减1。

**1009现行限定结果（优先于下方所有历史OPEN）：** R03补真实活动Task取消→SQLite可靠SESSION_CANCELLED→平台终态/Replay，同session先后两Task隔离、迟到保护及运输normal dispose不取消；execution-side入队失败补偿FAILED/持续失败显式传播。app696含7skip、extension487含5skip（恢复并补强S-21）、Demo14，均无排除构建exit0；最终双SHA原Demo5/5 run024532。JVM退出由测试loopback补正，全量正常退出；原生两个同时活动Task只在真实线程单测验，原应用并行尚待。独立整包/专项审查已做并关闭限定取消发现及raw RAG归属P1：5 RED→66定向/backend999全量。不是整包Ready；R03真实日志仍0，按java-native-logs-next继续，原生RAG/历史污染/版本化canonical另门。报告见[1009验证](../../tests/observability/jiuwen-java-reliable-cancel-20261009.md)、[独立审核](jiuwen-independent-whole-review-20261009.md)。

**逐案与剩余计数：** OJ94=26 PASS/53 NOT_RUN/15 BLOCKED，T0135=29 PASS/97 NOT_RUN/9 BLOCKED，合计150待执行+24阻断=174未签，SP8仍8 BACKEND_PROBE_PASS。不能按新增单测或子包成功扣正式条数；下方17待交付是历史交付登记而非17未修代码问题。待实施优先Java真实日志→原生并行/剩余异常可靠性→R12/R17逐案缺项，R11原生RAG/剩余目录及R14原Demo回归按各自定义取证。24阻断按逐ID实测是Finance receipt3、客户Collector10、可选Tempo/Langfuse5、Studio生产接入6，具备环境再解除；通用生产ACL/TLS/用户归属另门，不能额外计入24。R19本轮独立审查发现已返修，但全交付审查/受保护重构/精确提交仍开放，不把本轮限定复审当整体准出。最终制品5/5为run024532/50.1s、S-21未release前真EOF/quota0判据已补强，旧023251仅前判据成功轮。

**1008 Java协议子包（最新）：** R03-A2A的CancelTask路由已补，8F→44/44；app最终682例0F0E/7skip（675实际通过）/116 XML，真实跨host方法确有执行。制品6/6，原Demo正常HTTP/SSE与取消负例合计3/3；普通package装旧app已被守卫抓住并强制重打。后续优先活跃Task精确取消、SESSION_CANCELLED/迟到onComplete防覆盖/可靠重试，再Java真实日志；observer/outbox二态、同conversation多task及Surefire退出超时保持OPEN。作者限定复核不是独立审核，正式仍55 PASS/150 NOT_RUN/24 BLOCKED；下文“无取消路由/原CancelTask待补”作历史，不能据此签完整R03。见[Java协议报告](../../tests/observability/jiuwen-java-cancel-route-20261008.md)。

**1008来源身份守卫接续（当前）：** R19静默忽略复合AnyValue/scope属性已按72 N.24/R-81明确拒收路线限定封住，JSON/HTTP先红后绿，最新后端982/982；重启后的原Swarm/四角色5/5、五页七Tab1/1、独立指标973源点/79匹配/0失败。不是通用复合类型支持，历史碰撞窗口/版本化canonical仍待；独立整包审查仍未做。下段R19静默忽略、962及两个P1是守卫前快照。正式仍55 PASS/150 NOT_RUN/24 BLOCKED，剩174案；优先Java原CancelTask与日志出口，不按新增20单测减正式案。见[专项报告](../../tests/observability/jiuwen-source-identity-guard-20261008.md)。

**1008四包最终限定结果覆盖下方早期统计：** R03原Java正常HTTP/SSE2/2、最新摘要/Trace/SHA已证，但原取消S-21、真实日志、完整正文/上游图不关；R11精确5m独立双跑1/1，4来源实际/3Skill目录门/14未映射，其他目录来源与CSV不关；R13五页七Tab/六页撤权/缺父/窄屏与原失败取消sample0限定矩阵已通过，完整更多业务形态/性能不关。R15组件BOM10/10、七仓声明/SHA齐全且DRIFTED独立；兼容新schema停止门仍待。R17正式OJ26PASS/15BLOCKED/53NOT_RUN，T029PASS/9BLOCKED/97NOT_RUN，SP8后端8，无空；229正式案剩174=150待完成+24外门，不是174缺陷。R19作者自审新增P1：复合AnyValue/scope属性尚被DTO忽略，须反例/完整canonical或明确拒收和版本切窗；独立整包review未做。正常手工栈留运行。下方17待交付等为既有包登记，不能按上述子结果自动减数；见[四包报告](../../tests/observability/jiuwen-fourpack-acceptance-20261008.md)与逐IDJSON。

**1008现行增量：**R05仍仅SP8后端8/8。R18手工正常入口补真实身份核实停启/同库四角色登录及原Swarm对账5/5；R13补五页面七Tab实际查询/真实快照和catalog96/96最终3/3，完整撤权/异常/窄屏不关。R11只补21项源目录与治理，双跑仍待。19回归、7治理与账本汇总2F→8/8通过。正式OJ94 PASS5/历史BLOCKED3/未填86、T0135 PASS1/NOT_RUN1/未填133、SP8限定后端8，总237/14对应限定通过/223未签，不是223缺陷。Java其他作者增量保留、归属待核。详见1008报告；下方1007及更早数字保历史，不按本子包减少整体待交付包为完成。

依据：00现行索引、72 D1～D4/N.5～N.12、已授权Task1～8执行分包及1004反馈/原生报告。这里数的是**可交付工作包**，不是缺陷数、测试条数或文件数；“待验”不等于“尚未实现”。新结果追加，不删除历史反例。

1005夜独立对账：目录 96 条导出为 NOT_RUN，三条历史耗时与旧投影 0 只记为不可比。T0 135 条里除已填的 TC-QRY-09/10 外，没有用例 ID 级执行证据，判定列未批量改写。同一笔 web_1a109ff07bf 只有回放、运行视图、瀑布、日志截图，总览、指标和洞察七 Tab 未签。930 core 的 team 监控 23 与采样 0 的 span 不记录已通过，仍非 Java HTTP 打进平台。报告 `docs/tests/observability/R11至R17独立对账-1005.md`。工作包不因这份映射关闭。

## 1. 数量与边界

1005 Studio增量：R05已从仅预检推进到原始后端新SQLite启动/认证/严格导入与实际双分支；发现并本地补引用、HTTP失败/解码/超时、摘要三文件问题，定向测试不代签SP。fresh安装仍受Windows PE资源写入拒绝，用户拟手动接力；见72 N.15及Studio轨A-手动安装与接力-1005。超时/Evaluation/SSE/schema资源全矩阵待复验，R05不关闭，数量不因局部结果递减。

1005异常恢复包最终：四场景原UIfailure182537/cancel181612/sample0180301/restart182032各1/1 exit0，后端944、前端836/build、adapter34/Core模块73，59件精选证据及复跑手册。限定E1–E5收口但R00不关闭：工具/多Agent/有状态Rail矩阵、其他载体、目录双跑/历史false0仍欠；错误正文完整合同、R13技术vs业务状态与缺Trace降级待补。Core全仓四可选依赖阻断，R19独立整包审查未完成。前段“真实重启复验中”等保留作历史，总包数量不据局部PASS递减；R02等他作者成果另按完整判据核。

1005最新原UI取消复验run=20261005-181612-1e235887已1/1 exit0，列表“已取消”与回放一致；前端99文件836/836与build通过。零采样run=20261005-180301-6742c246 1/1 exit0，整独立库span0/日志0而source2=facts2。重启首跑durable/body/事实去重和回放已过，但停树丢未导出gateway父span，综合FAIL；限定E4先实际遥测闭合后再停仍未ACK的进程，复验中。R13新增业务终态与技术Trace根200分开提示、突停部分父链与采样0缺Trace降级；不将子重试失败泛化改根、不保证内存遥测无损。旧“前端/取消/sample0待复验”保留为历史，由本增量替代，工作包总数不变。

1005异常包当前增量：取消冲突H2反例及最终后端944/944、178 XML、adapter34/34、Core限定73/73已绿；原Swarm failure/cancel各1/1 exit0，source2=facts2、真实Trace7/瀑布4/日志2。取消截图又抓到list将cancelled/unknown当正常，已RED4F→组件13/13，full frontend与新原UI判据待复验。sample0首轮因测试读器聚合过滤失败、二轮在跑，真实重启未签。报告jiuwen-native-exception-20261005；R00不关闭。下列17包为既有交付登记口径，R02等他作者最新证据需按R17逐案完整判据核，不自动按单测绿减项。

1005回放包最新：限定语义包已收尾，后端936/936、177 XML、前端98文件828/828/build及新版原Swarm UI正常链1/1均exit0；另13件证据完整。原Replay缺token/轮次耗时/TTFT按NULL/WAITING_SOURCE、真实model、Trace数字/数组和明确0、同system遥测与来源标记已验，下文仍写“待正常原UI/Trace token解析”为历史状态。取消真实原UI、失败/重启/sample0、终态冲突、历史false0重建仍未完成。报告`docs/tests/observability/jiuwen-replay-semantics-20261005.md`；R00整体、R11目录CSV等交付包不因局部完成减项，17待交付和3条件项不变。

- R00：原生应用事件到平台完整对账，本轮最高优先级，单列不计入“其余”。当前范围是Swarm原UI、真实Rail/outbox、真实平台及本机Collector，确定性模型只替代外部模型依赖。真实Finance/其他载体分别见R01/R03。
  - 1004正常回合纵切片曾PASS：真实原UI两事件与平台15字段相符、丢ACK重试去重、1 turn/同trace、Replay/业务瀑布/无图/两条日志实际可查。只是旧版本正常链，不代签1005在途代码或全业务矩阵。
  - 1005最终源合同：外层终态、源掩码、持久producer重投、worker关库ACK、双registry精确owner以及模型不补猜已修，adapter24/24、runner4/4。平台结构化otel.events导致整包属性丢失已修，定向96/96、后端无排除917/917（175 XML）。新版原UIrun6加强真实模型语义及父链闭合后1/1、exit0：2源事件=2事实、15字段/system相符、1 turn、丢ACK去重、7 span/业务瀑布4/模型1/OTHER3/日志2，正文可回放、无图不猜。正常纵切片收口，R00整体仍OPEN；前五轮失败/中间态保留。报告：`docs/tests/observability/jiuwen-native-source-contract-20261005.md`，精选证据13件。
  - 作废“root/model靠latest-name补值即已证明”和“缺token已经显示缺数”的旧断言。模型须以真实请求边界属性取证；原UI失败/取消/采样0/进程重启、通用有状态Rail隔离仍待验。2026-10-05 后端投影与列表/详情已不再把缺 token、缺轮次耗时写成 0，SESSION_CANCELLED 关闭同一轮；定向会话测试与 normalizer 已过。原页面尚未用取消链再签。Trace token 混合 JSON 仍属 R11。Finance另计。
  - 2026-10-08 手工栈采样 0：会话 web_1a11a2cf4cb_3d1ea346f4e6 页面出现 NATIVE_UI_OK，事实为 TURN_STARTED 与 TURN_COMPLETED，trace 553a35db942f47432e48576a60a9ae8e 的 span 与日志都是 0。采样率来自重启参数，模型仍按正常回答。固定库里更早场景的 span 还在，不能把整库计数当成 0。进程重启未在这轮复验。R00 不因此关闭。
- 除R00外：原清单写19项必做。2026-10-05主人明确MySQL非必须、暂不验证，故**R10退出本期必做**，仍留在表内标延期，不删设计里的分证据要求。
- R04四件套对比已于2026-10-04完成，结论是不抄进观测平台，见`docs/reviews/observability/solution四件套对比-20261004.md`。不再当作未做的选型。
- R06、R09在原计划里就是后续生产阶段，不是一期准出门槛。一期仍要做的是R01环境阻塞项、R02、R03、R05、R07、R08、R11～R19，其中R01/R07/R08缺环境就BLOCKED，不造通过。
- 除R00外，19项历史登记减去已完成R04和延期R10，**尚待交付17包，其中一期15包、后续生产2包（R06/R09）**。不能把17项全部写成本期必做；一期15包中的R01/R07/R08有外部环境门，不造通过。
- **3项待选/待裁决增强（E01～E03）**不偷偷加到一期准出。Jiuwen主线除R00外：17包待交付加3条件项，共20项；原“22项”含已完成R04和延期R10，仅保历史登记数，不再当当前遗留数。
- LangChain/LangGraph二期、Dify阶段另列F01/F02，属于已保留跨框架路线，不属于上述Jiuwen20项。含这两个阶段则共22项；旧24项数字同样是历史登记数，不代表本期全部待做，不据此自动开工。
- 已完成的本地Task4尾项、Task5共享范围/身份接线、反馈限定安全整改和平台synthetic非空三视图/日志不重列为开发欠项；其全矩阵/生产证据仍由下列包补齐。

## 2. 必做交付（19项）

| ID | 工作包 | 当前缺口与范围 | 完成判据/依赖 |
|---|---|---|---|
| R01 | Finance真实业务receipt/SSE及第二Lifecycle source | 公共Rail/SSE合同已有，不等于finance/icbc_shanghai真实交易完成；含成功、失败、取消/超时的权威终态 | 可控金融测试环境与授权；原UI操作后receipt、SSE、可靠事实、平台业务结果逐项守恒；禁止以模型文本/表单提交判转账成功 |
| R02 | Java .16/930并发sibling隔离 | 2026-10-05 已在 origin/930 工作树 otelrail-root-per-context 去掉实例字段，root 改存请求上下文，并 install 覆盖 0.1.16 jar。共享 rail 的重叠调用父链分开，RealRailParentRace exit 0。账本 OJ-JAVA-07 改为 PASS | 至少两个重叠会话，子span各归正确root，无互串；先反例再最小修复，不升级.17红线 |
| R03 | Java原应用全业务链验证 | 2026-10-05 夜：930 core 上 team 监控测试 23 通过，采样率 0 时 span 不记录。仍是进程内 SDK，不是 Demo HTTP 打进平台的可靠回放、trace-parent 和日志 | 锁定实际安装/构建产物，从原载体触发；实际事件/采样0可靠Replay、trace-parent和日志对账；缺graph definition继续无图，不猜拓扑 |
| R04 | agent-solution四件套专项评估 | 2026-10-04已对比`dev-jiuwen@95a290504`。四类都在业务入口，观测平台只消费`session.id`和trace id | 结论：不采纳进平台，不照抄。无需再开选型 |
| R05 | Studio一期backend-only轨A八探针 | **1007已闭合：SP8账本8/8 BACKEND_PROBE_PASS**；run22/run23及独立run19均14项、两轨SQLite指纹一致，含资源/SSE。旧“待安装/八探针未签”作废 | 仅签SDK0.1.10/固定HEAD加10审核补丁/SQLite/backend-only；mode=0、无会话键及生产限制不变。R06另门，见72 N.15/R-70 |
| R06 | Studio生产DB/reader/query及平台UI | 2026-10-05 分析：生产库、权限和稳定会话键都不在本机。一期 workflow 执行表探针不能代签 mode=1 或 Agent trace reader。缺会话键必须保持 WAITING_SOURCE，不能用 traceId 猜。本项不能在没有生产库时关账 | 真实生产DB与权限、reader分轨、稳定关联、生产准入、平台页面可查；缺会话键WAITING_SOURCE，禁止拿traceId猜session |
| R07 | 客户Collector G-OTEL-1 | 本机Collector不能签客户部署、ConfigMap或脱敏门 | 实际客户配置/版本/hash、三信号、sample=1、PII处理、认证、部分失败及重试证据；需客户可控环境 |
| R08 | 生产身份与跨系统ACL/TLS | 本地A/B授权通过不等于真实用户归属、客户部署完成 | 可信producer注册与用户来源、真实账号授撤/零scope/跨系统404零写、代理basename/HTTPS/TLS/CSRF验收；需要生产等价环境 |
| R09 | 跨系统回答级身份与展示凭据升级 | 2026-10-05 分析：outbox 已把可信 system_key 写入并在重启重试后保持，见 JdbcReliableFactPublisherTest.nonDemoSystemKeyIsPersistedExplicitlyAndSurvivesRestartAndRetry。回答表 answer_presented 仍是 Demo 旧凭据兼容，非 Demo 拒绝。复合身份迁移要等真实用户归属，不能在这张旧表上直接改成多系统 | 回答表复合身份迁移、真实用户归属、展示凭据唯一性及scope写入；保护当前Demo兼容且非Demo不降级会话评价 |
| R10 | MySQL真实旧库升级与回滚 | 2026-10-05主人明确非必须、暂不考虑。H2演练不改写成MySQL通过 | 延期。以后有可控旧库副本再验，不覆盖生产库 |
| R11 | 原生指标单位/定义/双跑对账 | 1008只补最新21项源名称/kind/unit唯一库存及治理7/7，OJ-METRIC-01/02签收；双跑仍NOT_RUN。历史6.03s、991ms、6.82s按不同定义不可强比，TTFT源、多模型分项与历史false0重建仍待 | 按目录ID逐指标CSV、窗口/样本/单位/维度/缺数态；独立原生源值对平台事实/查询，不同平台API双查不能当源对账；不平均分位数、不以WAITING补0 |
| R12 | T0摄入/治理/可靠性完整边界 | 2026-10-05 夜：135 个现行 ID 已映射。除账本已填的 TC-QRY-09/10 外，没有用例 ID 级执行证据。TC-SYS-01 只出现在账本生成器。判定列未改 | 以T0现行ID逐案执行和证据映射，覆盖header/query/path/body及真实拒收/脱敏/重试；不以全量单测数换算 |
| R13 | 五页面+洞察七Tab原生同业务矩阵 | 1008正常引用限定矩阵最终3/3、真实查询/范围/七Tab快照和96/96 catalog已验，见1008报告。之前失败会话web_1a1168022fa_05c9a8d81202的错误正文/日志有效，技术Trace标题完成与业务failed待修；聚合页不含该sid本身不是失败判据，旧CSV观察保留。整项不关 | 聚合按系统/目录/窗口/来源，对象按精确身份；补业务vs技术终态、缺Trace/部分父链降级；切范围/撤权/晚到/窄屏及Tab中心/更多菜单稳定性另验；缺源保持WAITING |
| R14 | 原mobile Demo来源守恒回归 | 已明确producer并登记，仍需原业务运行可靠投递对账；与R00的Swarm不同source | 原Demo业务触发→持久outbox→事实与查询、重复/重启、既有功能不退化；真实提交终态而非卡片表象 |
| R15 | 七仓BOM/产物基线再取证 | 2026-10-05 再跑结果是清单 INCOMPLETE、漂移 DRIFTED。Python 三仓和 studio 的 HEAD 已与跟踪远端 IN_SYNC；agent-runtime 与 studio 根版本 UNDECLARED，浅克隆历史 EVIDENCE_INSUFFICIENT。三条 Java dev-jiuwen 相对 origin/develop 为 DRIFTED，因为交付线停在 .16/930。证据 `tmp/test/observability-openjiuwen-progress/openjiuwen-compatibility-bom-20261005-rerun.md` | 七仓checkout/ref/dirty、远端tip、实际SDK/构建产物四元组及hash再跑；不自动fetch/升级共享环境 |
| R16 | 候选分页与跨测试上下文稳定性 | 2026-10-05 两个原先会共用配置的测试类已拆开，并在同一次 Maven 里一起跑过：SessionEventIngestServiceTest 8 通过，SessionIdentityIsolationTest 2 通过，合计 10，BUILD SUCCESS。授权内分页此前已测过 | 大候选返回稳定、授权内分页、总数/上限不泄漏；跨类运行复现后修夹具而非排除测试，原0/1/多语义不变 |
| R17 | 正式94/135/SP8逐案验收账本 | 2026-10-05 夜：没有新增正式 PASS。T0 映射和目录双跑 CSV 只记录已有证据与未跑，判定列保持原样 | 将每个ID全部判据映射证据，缺项补测；PASS/FAIL/BLOCKED/NOT_RUN分别记录且有解除条件，保历史成功子场景 |
| R18 | 可复跑启动/运维/验证交付手册 | 1008手工正常限定包已补真实身份核实停止/启动、同库四角色与原Swarm5/5、最终一键exit0；/obs深链修复、账号SHA保持。19回归、语法及原页矩阵通过；Java配置/依赖出现其他作者增量，保留待交付核验 | 本机正常入口可按四形态指南1.2A复跑；不代签所有Java/Studio/Finance形态运维和生产门。只停身份核实自有树，凭据本地ignored/内存；其他形态仍随各包补完整启停/验证 |
| R19 | 整包代码审查、受保护重构及交付 | 2026-10-05 复核了 930 OtelRail 补丁：AgentCallbackContext.extra 默认是空 Map，按请求读写 root 不会碰到空引用。共享 rail 重叠父链已分开。整包 diff 的安全、缓存和独立评审还没做，也还没提交 | 整体diff安全/身份/缓存/可靠性复核，独立评审安排明确；重要问题RED→GREEN、最小重构和模块/浏览器回归；精确提交dev-jiuwen，不混在途他框架文档 |

建议顺序：R00 → R02并发风险 → R05一期Studio → R03/R11/R13/R14原生矩阵；R15基线贯穿取证；R12/R16/R17/R18/R19收口。R01/R07/R08/R10提前索取环境，在条件缺失时BLOCKED_ENV；R06/R09留后续生产阶段。不能以等待外部环境为由不做本地可实施项。

## 3. 条件项与后续框架

| ID | 范围 | 决策与落地条件 |
|---|---|---|
| E01 | 撤权与反馈提交强并发线性化 | 当前已有事务内当前授权检查，但不宣称提交与撤权之间锁级保证。是否要求立即线性化需明确产品安全SLA，再设计授权行锁/版本闸门及并发验收；不是把已通过的普通撤权改称失败 |
| E02 | 可选Langfuse/Tempo并行 | 保持本地平台权威，不要求选择三方或重建页面；如选则补off/on/故障降级、provider状态和深链。未选不抵扣必需验收 |
| E03 | 跨系统双输出产品增强 | 是否增加按系统+汇总双输出API/视图尚未裁决；语义可合并才汇总，分位数缺分布保持不可算，不借产品增强拖延原页面安全接线 |
| F01 | LangChain/LangGraph二期 | 57/58合同及LQ遗留另一期施工；共享scope/复合身份/原页面继续复用 |
| F02 | Dify适配阶段 | 73/74合同与DFY遗留另一期；不因文档已在工作区就当完成或自动纳入Jiuwen代码提交 |

## 4. 账本实测快照（非测试通过报告）

**以下为1004/1005历史快照，1007最新以本文件头部增量和实际账本为准，不删旧取证。**

本轮按逐案明细表数字行实测，非摘要/折叠区间估算：OJ94 = PASS1、FAIL1、BLOCKED3、未填89；T0135 = PASS1、NOT_RUN1、未填133；SP8 = 未填8。总计237个正式条目，仅2个签完整PASS，**235个未签完整通过**。该数字包含阻断、未填和未执行，**不是235个代码问题，也不是235条全部从没测试**；899/816/19/原生烟测证据须按R17逐判据映射后才能改正式判定。原92/133是历史基数，以94/135/SP8为准，不新增正式ID。

实测命令依据：读取三份`docs/tests/observability/验收账本-*.md`，仅计第1列为数字的明细行，按第5列判定分组。stdout使用ASCII转义避免Windows GBK把未填符号误报成计数失败。
