# openJiuwen 七仓 AI 业务可观测整合测试用例

2026-10-15早期E2E-094执行快照（已由本文件末尾复验补记更新，非正式验收ID）：当时真实隔离浏览器未运行，selector合同2/2通过，Node全量70项68通过/2失败。该段保留历史状态，不再作为当前执行结论。

2026-10-15实现回归补充（非正式验收ID）：隔离启动器负样本输入须显式给出、只允许受限模型标识、未给值时保持原provider配置；断言helper输出准确Spring property，且非法shell元字符在启动前拒绝。日志负载用例要求异常正文不以原文或可逆编码落本地日志；Collector traces按现行规则值级脱敏并保留治理字段，logs必须删除`ai.io.prompt`与`ai.io.response`。这组回归用于修正实现/测试漂移，不单独签TC-REG-03或改变正式分母。

2026-10-15 REL-018实现执行补记（不增正式ID、不改判据）：fresh后端全量1265/1265通过；原生UI真实正向调用产生started raw事实。隔离H2近5分钟只见`__raw_llm_call_started` 37行/聚合值3/2个source series，无failed operand。浏览器因测试启动器未向Spring传入预期的无效模型覆盖，实际只取得3个成功模型span，故在provider ERROR span断言失败，未到达API/页面断言；不得将本次记PASS。之后需轮换本地provider key，使用明确的启动覆盖参数重新产生真实NotFound、failed raw事实、REL-018派生和页面证据。TC-REG-03仍NOT_RUN，正式164/41/24不变；不把Span结果替代metric_fact。

2026-10-15 E2E-094末次隔离浏览器复验（非正式验收ID）：使用真实候选traceId，经system-scoped API进入Trace详情；页面L0/L1/TransferGraph结构和无慢徽标断言1/1通过。全历史候选21、含L1 16、无≥2秒span 9；这些parent-chain字段只筛样本，不当业务边事实。分页helper4/4、完整Node回归72/72、exit 0。外层runner清理曾非零，已按PID/路径/启动UTC停止精确自有进程树并确认隔离端口释放；共享9090/8765未触碰。此补测不新增正式PASS，旧图全场景、TC-REG-03、正式164/41/24不变。

1015 REL-018增量（不增ID/不改判据）：用户选择维持raw-counter/metric_fact门槛并批准隐藏操作数接入；Span不得替代。`llm.call.started`/`llm.call.failed`只映射到既有内部ID，按授权system隔离，严格Counter形状/有限标签/temporality/重试幂等，且从公开catalog/API拒绝访问。必须用实际OTLP JSON→Parser→H2、原始点→REL-018 SQL/API/页面，以及“有Span但无raw事实不产生FRESH”测试验证；随后原手机UI正负provider、Collector及metric_fact逐项对账。详细当前设计为72 N.33.6、测试方案1015增量。此前1失败raw-counter断言与0.33333 Span派生仅是实现前基线，见72 N.33.3及专项报告；正式164/41/24、TC-REG-03判据不变。

1015 receipt增量（不增ID/不改判据）：BankingPort当前唯一实现是MockBankingService，流水号按本机时间生成，返回success=true但无银行提交/持久receipt；Agent完成事件不是金融终态。没有业务侧受信receipt输入时保持NOT_RUN/外部依赖，不以浏览器ACCEPTED、SSE完成或demo mock替代。

1014末次现行：T0 UI06按21-ID裁决完整通过，正式163/42/24，OJ仍68/11/15，T0为95/31/9；LOCAL46为33已签/13未签。真实factory/三范围配置/实际消费/恢复、独立中文断言/目视均核，只有171820最终证据有效；乱码假绿目录已标作废。REG03仍未全绿；下方32/162为前阶段。

1014 REG03执行注记（不增ID/不改判据）：18文件102范围实跑，末次诊断83通过/4失败/15跳过，不是原案全绿；正式162/43/24仍同。补测API的GET/HEAD/fetch/写方法异源拒发和同源跳转不跟随，手机埋点转副本保实际403/正文、未模拟业务API零外发，Node36/36。改前Trace 5秒失败保留为历史证据；后续正式owned副本浏览器9/9中首行3827ms、API 977ms、1次列表请求通过原门，当前254项输入SHA未变；OS冷磁盘仍另行未验。REL-018/RAG/Graph/receipt缺源分别补齐，不取消跳过或伪造金融成功。早轮手机代理遗漏及处置见统一报告REG-03节。

1015旧Spring原生二轮执行注记（不增ID/不改判据）：原手机UI真实业务E2E 2/2；同轮Trace含RAG retrieve/rerank及5节点/6边definition、3条显式图执行，RUN-006/RUN-007与`__RAG_HIT_RATE__`同窗raw SQL事实存在，QLT-011为真实SQL派生FRESH点。源Outbox SENT eventId与平台inbox PROCESSED/fact COMPLETED及Replay turn.traceId逐项匹配。默认fresh Maven全量仍2失败；Trace功能性5秒门已由同一254项前端输入SHA匹配的正式owned副本browser 9/9证据满足，OS冷磁盘仍OPEN。TC-REG-03保持NOT_RUN直至REL-018负样本、可信receipt、旧图场景与18文件102整批前置/全绿均完成。

1014 LOCAL46当前判定：32原案已按统一报告核签，正式162 PASS/43 NOT_RUN/24 BLOCKED，229分母不变，剩14本地/13依赖/22Studio后续/18外门。新增Java三种已声明会话键完整正反例及实际900px深链/筛选/关闭与ESC返回，旧underscore仍不作canonical；返回最终URL为sessionId完整三元组而非临时restoreSessionId。原Swarm真实提交→压缩→下一轮及当前Modal引用已复验，压缩阈值验后恢复。未签项具体缺口详jiuwen-local46-20261014；下方130/待验保阶段历史，不擅改19目录ID或UNKNOWN ACL。

1014本轮补签仅OJ-SEC-04：762件冻结输入SHA/字节守恒，111处逐项非秘密核查、59组精确次数豁免、两必需源模板追加扫描0命中；出版层日志模块定位误报另精确核查。不发布私有凭据/原库/含Bearer配置；不泛称历史全分支或生产安全。前31独立证据审核未见需撤签问题，补扫两件执行者已核、追加独立复核待。18旧spec已收集102测试但执行0，字典写用例须隔离副本，不在共享库重置。详统一报告安全冻结章节。

1014 LOCAL46-R5非新增ID检查：context引用的String、整数、小数和科学计数敏感值均在API/当前Modal受既有四类治理；0/7数值保类型，合法cv1引用不变，读请求前后持久事实摘要不变。保留每次有效RED和取消的旧全量，末次默认fresh及保库原生复验才作为最终证据；不增加OJ94/T0135分母。

1014 OJ-SESSION-05子检查（不新增编号）：原生SDK自动压缩，不手工trigger回调；当前实际路由Modal和兼容SessionReplay复用contextChain展示，显式版本/前驱/轮次原样，缺引用不猜，无事实不渲染空假链，长ID换行及React纯文本。cv1是实际模型请求内容指纹，不能称trajectory-v2原生window ID；跨进程无owner证明仍不续猜。原生2000-token最小压缩目标不放宽，测试提供足量正常历史。

1014同号补充判据：OJ-LIFE05测通用body显式字段映射及必要安全传播，所有运输秘密/未知嵌套字段零输出并落可靠outbox；OJ-JAVA06必须显式metrics缺源仍WAITING_SOURCE、非0；OJ-TOPO06/OJ-E2E05必须按服务端真实声明显示缺口与固定原因，不以名字分支或伪Studio profile通过；TC-UI01/02/03用同一公共来源区真实授权HTTP和SQL Top-N验证。配置未声明显示UNKNOWN/UNDECLARED，不假称具体缺源；已有事实不受声明隐藏。执行详细子检查见72末节LOCAL46；229原案总数不变，正式130/75/24不预签。

1013最新执行：按72 v1.33 H3/jiuwen-insight-implementation-20261013，03～05实装后满足本地平台原案、06仅补新路径证据；MAPE另获用户明确。工具实测130/75/24，OJ47/32/15、T083/43/9；下文未施工/NOT_RUN/旧统计均阶段历史。模型端口受控fixture与原Swarm回归分轨，WINDOW_CONTEXT不推因果；生产/真实依赖/冷端性能/最终整分支审核未因此签收。

1013同ID增量断言（不新增94号）：03核真实异步端口异常/超时/空值/严格JSON畸形及未知字段/伪造引用均保原规则；04捕获最终发送DTO排除tags/正文/Span/safe_projection，有限数值与受控ref、低样本/STALE/缺覆盖不发送，输出文字二次治理与hash审计无raw；05真实H2跨系统/跨producer/窗外/不支持类型/截断，稳定完整身份ref，不读CLOB，v2七Tab一致及当前组件可见非因果提示/安全下钻。部署后原生事实缺源明确，不用合成事实假称上游已产出。按insight-implementation-1013合批验收，未满足不签。

1013洞察合批末次：OJ-INSIGHT-06按原只读判据完成真实HTTP16次、21表0DML/非空当窗与全列摘要守恒、零行及回滚写两次正控制；fresh1201/213 XML与专项3/3均0F0E0skip、exit0，617输入同。只新增本案PASS至126/79/24；03～05仍NOT_RUN但更正为实际功能缺口，其他逐案SHA同。前端247SHA同复用960/build，没有生产改动/部署/重复原应用，不代模型/Agent/金融/Redis生产门。详jiuwen-insight-batch-20261013及10精选；下方125/80/24与06待验为历史阶段，不新增ID。

1013洞察合批子检查（不新增ID）：03/04缺实际LLM解释入口，05缺v2事实引用；保持NOT_RUN，按72 H3文件级设计补齐后再验。06真实HTTP登录有权主体，非空隔离H2上执行overview/七Tab/refresh和旧报告/根因/建议等；BEFORE语句级写监测须能检出零行UPDATE和实际改写正控制，查询期间受保护事实/配置零DML、全列摘要守恒。认证会话维护与安全审计允许但单列，显式人工audit不混进纯读调用。一次最终fresh完整回归，未改层SHA复用，测试-only不部署；不以本批合同代金融/Agent生产外门，125/80/24不预签。

AUTH-1013-01末次：四提交态探针两兼容案稳定RED，最小前置门后联合27/27、完整109文件960/build、受控browser2/2及真实原Swarm/四角色/页面矩阵6/6均exit0；247前端输入同、后端616同复用前包fresh1198，历史604/1405内容同。精选22加报告23件扫描0命中；详jiuwen-auth-entry-20261013，不新增正式ID或签收125/80/24。首浏览器夹具包络错误留原失败，末次不累计轮次；旧等待未唯一归因、MAPE01裁决及其他门另列。

AUTH-1013-01非新增正式ID的共用回归子检查：真实AuthRoot与直接AppLayout各测受控401和mustChange，初始化me未结算只见加载提示；结算后最终login/change-password出现且每个commit均无.ant-layout业务壳、无dashboard目标挂载。真实入口同时保持业务provider/API零探测原断言。已认证有权限仍见页面/导航，无权仍403；保留原短等待测试。四探针初轮18条16P/2F，两兼容案各记录两次业务壳；最小修复后定向/full/build及真实浏览器另记。125/80/24不预变、MAPE01不自动签收。

OJ-TRACE-05末轮收口：9007199254740993不得被舍入为成功JSON、原数字保在fallback文本；9007199254740991正控制保值。非Jiuwen标准JSON仍按旧规则角色展示，UNDECLARED提示来源格式未声明而非未解析。30条专用用例30/30；188条相关回归通过；前端109文件955/955/build、后端默认fresh1191/1191、平台合同4/4、原Swarm9/9、Java当前仓Demo UI7/7。正式仅签本ID，125/80/24；报告jiuwen-message-formats-20261013，精选证据manifest/15文件扫描0命中。原2F/28P RED及修前953留作历史；平台合成格式样例不代原生业务输出，不新增编号。

下方各包“待签/NOT_RUN”及当时总数均为独立包的阶段快照；OJ-TRACE-05现行签收以本条与验收账本为准。

OJ-TRACE-05同ID子检查（1013已签）：后端盖章profile/flavor/language齐全，Python list/dict/tuple repr及当前JSON、Java JSON独立字面期望；Java遇repr不能换parser，Python对象repr/调用表达式拒绝。canonical IO不覆盖、标准消息键优先，outputs只取消息；未声明/矛盾/畸形/重复及原型键、32K/24深度/4096节点边界显式降级。解码后手机/证件/卡/密钥再次遮蔽，不受Demo显示开关绕过；源attributes/SQL不变。真实RED→GREEN、完整回归/build、机器摄入SQL/API与Inspector格式/失败提示及当前原Swarm/Java业务回归均已取证；详报告及精选manifest，不新增94编号或用profile预检代签。

OJ-TOPO-04同ID子检查末次（1013）：两个GRAPH_RUN的展示连线INFERRED及实际虚线/提示；200回放采样无无证据data-edge高亮，同Run非空OBSERVED证明正控制与跨Run反例通过；SQL原父/属性守恒。有效组件4F/1P和浏览器2F→定向23→末次前端107文件919/build、冻结browser6、原Swarm9/Java7均exit0；615后端SHA同复用1188、244前端输入同、历史604/1405同。仅本ID新签至123/82/24，106未签=53本地+13依赖+22Studio后续+18外门，原92本地闭39；报告jiuwen-topology-inference-20261013及34件精选，不增94编号，其他判定SHA同。首full登录等待偶发失败保留；指标只重核原首完整5m，平台合成图不代原生定义，05/06及TRACE05仍另包。下方旧待验/122-83-24为阶段历史。

1013静态拓扑有限核签：OJ-TOPO-01/03同ID子检查均已完整取证，真实HTTP8/8、默认fresh全量1188/211 XML、部署画布4/4、原Swarm9/9与Java当前仓Demo UI7/7均exit0；精确旧v1、原span不回写、缺绑定/错身份或版本/hash/多run/撤权反例，及OBSERVED/UNKNOWN字段/提示/颜色/截图齐。报告jiuwen-static-topology-20261013、精选manifest33项加自身共34文件；604/1405历史四检查摘要同。正式122/83/24，剩107=54本地+13依赖+22Studio后续+18外门，原92本地闭38。其他人工判定SHA守恒，不加编号；以下“待验/120-85-24”保阶段历史，TRACE05及TOPO04/05/06仍独立未签，不拿合成图当上游原生图。

1013同ID子检查（不新增94编号）：OJ-TOPO-01发布static_api v1与后续v2，run绑定v1，span仅graph.id/run.id；API/画布必须v1且SQL无伪造definition。无绑定、图ID冲突、版本/hash损坏及多run不任选，授权外Trace与不存在同形404。OJ-TOPO-03在同图a→b/b→c候选中仅提交a和b的明确前驱证据，a→b OBSERVED有evidenceIds/可见证据提示和独立颜色，b→c UNKNOWN无证据、未知节点不谎报未执行；不能由时间推实走。真实浏览器/默认全量/原应用回归前不签。TRACE05 flavor预检不是repr/JavaJSON解析证据，仍NOT_RUN。

1013时钟末次：以72 F1、clock-mixed-1013及jiuwen-clock-mixed-20261013/精选manifest为准。CLOCK-1013-01两入口真实2F→定向9/9→默认fresh全量1180/210 XML、0F0E0skip、549.317秒、exit0，614输入SHA未变。非空999正常/1负值与独立oracle一致，合法0ms FRESH；原时间/父边不改。保库manual005657实际READY7/7、834MB离线备份核SHA、历史604会话/1405轮四检查内容摘要相同。末次合同3/3、角标31=SQL31的1/1、原Swarm四角色/可靠对账5/5+五页面七Tab1/1+原生5m指标1/1+部署指标2/2、Java当前仓Demo UI/HTTP/SSE/日志7/7均exit0；源窗973点/79匹配/0失败。前端未改，243输入SHA与前包914/build一致，明确复用而非本轮重跑。仅新签TC-SKEW-06/OJ-TRACE-04，正式120 PASS/85 NOT_RUN/24 BLOCKED（OJ38/41/15、T082/44/9），109未签=56本地+13依赖+22Studio后续+18外门，原92本地闭36。29件精选。首夹具/旧部署负值/部署路径脚本失败保留；旧负指标事实不追改。下方118/87/24及本包待验是历史，不代其他拓扑/历史坏值读防御/真实依赖/性能/外门或最终独立整包审核；MAPE01仍待裁决。

1013 OJ-TRACE-04补验收：按clock-mixed-1013分别投负时延和子越父区间，SQL前后逐字段原时间一致，详情/列表E2E均不可用且CLOCK_SKEW原因一致，Inspector保-1000ms/1.50s，collected保原父边并缺图定义WAITING_SOURCE；真实台账/卡片角标单独核。与TC-SKEW-06共用非空999/1时延聚合证据，Span/指标独立不推造。当前未改判，不以截图或旧切片代整案。

1012 日志整案末次：以72 F3增量、log-navigation-1012、jiuwen-log-navigation-20261012与精选manifest为准。LOG-1012-01/02/03已真实RED→GREEN：安全标量投影、同系统精确producer登记、未知码/无码/冲突分开，完整三元组导航；Trace来源URL在目标页核实际单系统，授权外来源前置拒绝避免首查覆盖提示，不改变R-41对象ACL。默认fresh后端1173/208 XML、0F0E0skip、09:15、exit0，612输入冻结未变；末次前端106文件908/908、743.40秒、build33.08秒均exit0，244输入冻结未变。Java演示UI正常7/7（含2合同夹具）与sample0真实404点击1/1；Swarm原UI四角色/可靠对账5/5、页面七洞察Tab1/1、六页撤权6/6，runner均exit0；功能不是性能/生产/客户门。保库离线备份与SHA核实，历史604会话/1405轮三次内容摘要相同。仅OJ-LOG-03/06新签：正式113 PASS/92 NOT_RUN/24 BLOCKED（OJ32/47/15、T081/45/9），116未签=63本地+13依赖+22Studio后续+18外门，原92本地闭29。24件精选文件扫描0秘密；根E2E脚本SHA为测试后捕获，不冒称整仓启动冻结。下方111/94/24、日志待及旧全量902/907为阶段历史；SKEW06非空基线、真实Redis、冷端性能、最终独立审核和MAPE01裁决等仍开放。

1012 双授权查询末次：以jiuwen-query-http-20261012、query-http-1012及精选manifest为准。真实机器摄入A/B/C→隔离H2→VIEWER仅A/B双授权，30次查询18个200/12个403；指标7/11、不泄漏C=999，全集/显式收窄、逐行system_key与旧systemKey同值、服务端applied_systems、伪造范围/越权/撤权后零授权/NO_DATA及SQL守恒全核。QUERY-1012-01真实5F→四处最小只读别名修复，默认fresh定向5/5，全量target095757为1170/208 XML、0F0E0skip、07:57、exit0；612输入启动前冻结且SHA不变，前端兼容3文件33/33。仅TC-QRY-01/08/09新签，正式111 PASS/94 NOT_RUN/24 BLOCKED（OJ30/49/15、T081/45/9），118未签=65本地+13依赖+22Studio后续+18外门，原92本地共闭27。下方108/97/24、查询待核及三个NOT_RUN为阶段历史；原夹具失败均保留。未部署共享栈或修改历史库，不代真实Redis、原生UI/三视图、性能或最终整包独立审核；MAPE01仍待明确口径，不静默改判。下一补剩余摄入并准备保库原生验收。

1012 查询问题QUERY-1012-01：真实HTTP第二轮五方法5F/0E，已排除首轮两个夹具错误（5m求值窗口与业务Trace名称），四类行均只带systemKey而缺原案system_key。根因在MetricPoint/TraceListVO/LogEntryVO序列化及SessionService列表map，不在SQL归属或ACL。按query-http-1012最小补同值只读snake别名，旧camel字段/分页/指标身份全保留，服务端scope与存储不动。修后默认fresh定向/全量、范围伪造/越权/零授/NO_DATA及SQL守恒待；QRY01/08/09仍NOT_RUN，正式108/97/24不预变。

1012 指纹/回滚末次：以jiuwen-fingerprint-rollback-20261012、fingerprint-rollback-1012及精选manifest为准。真实BusinessEventMetricProjector→SQL/H2，固定92afed9独立字面SHA，事件重放不增量、异ID保两事实、row42回退及无身份零写；system不进指纹。真实ingest双系统同SHA，56 §I只读检查1冲突/system_count2，据此拒绝回退全局唯一键，未执行DDL且无自动runner声明。定向4/4首绿，默认fresh target092449全量1165/207 XML、0F0E0skip、11:29、exit0，611输入SHA守恒（根catalog补录时与已复制classpath SHA相同，未伪称启动前全捕获）。仅TC-FP-04/05新签，正式108 PASS/97 NOT_RUN/24 BLOCKED（OJ30/49/15、T078/48/9），121未签=68本地+13依赖+22Studio后续+18外门；原92本地共闭24。下方106/99/24及FP待是阶段历史。MAPE01仍NOT_RUN待明确答复；无生产代码修改/共享部署/历史库操作，不代MySQL、原生UI、性能或最终整包独立审核。下一query-http-1012补双授权真实HTTP，不把systemKey近似当原案system_key签收。

1012 A3完整旧路径双跑末次：以jiuwen-legacy-dualrun-20261012、legacy-dualrun-1012及精选manifest为准。固定92afed9完整999行旧parser，当前目录/真实SQL/隔离H2独立双跑；96唯一ID逐项覆盖，22原始实时项18字段一致、数值差异0，22派生/35WAITING_EXTERNAL/17WAITING_SOURCE不填数。显式QLT-011冲突旧覆盖RUN-004、新显式优先并NAME_MISMATCH=1，双方实际SQL单列，不称全行为零差异。默认fresh target074048全量1161/206 XML、0F0E0skip、08:34、exit0，专项5/5、6.083s，611源树SHA守恒。MAPE05原已PASS只补证，MAPE01判据歧义MAPE-1012-01待用户明确答复，仍NOT_RUN；正式106/99/24、LOCAL70及229判定不变，下方full在跑/待新增MAPE05为阶段记录或纠正前表述。无生产修改/共享部署/历史库操作，不代原生UI、性能或最终独立整包审核。

1012 A3 profile文件生命周期末次收口：实际文件删除/修改→启动快照/同运行快照/新启动正控制→生产摄入及持久SQL，两方法首绿补完整验收，无生产修改。默认fresh target064844全量1156/1156、205 XML、0F0E0skip、6:53、exit0；专项2/2、XML2.613s，608输入树SHA守恒。仅TC-MAPE-08/TC-MAPV-07两原案新签，正式106 PASS/99 NOT_RUN/24 BLOCKED（OJ30/49/15、T076/50/9），123未签=70本地+13依赖+22Studio后续+18外门。原92本地共闭22；详jiuwen-profile-snapshot-20261012及精选manifest/full摘要。下方104/101/24、全量待及生命周期未签保阶段历史；未部署/动共享库，不代96旧新双跑、原生UI、性能或最终整包独立审核。下一legacy-dualrun-1012，固定完整历史源码，22实时候选/74不可比不造数。

1012 A3 profile文件生命周期补验收：按profile-snapshot-1012及jiuwen-profile-snapshot-20261012，以实际临时classpath文件删除/修改、同运行快照及新启动快照正控制、生产摄入和持久SQL取证。专项2/2首绿（首次夹具漏用户名2E单列），默认fresh全量进行中，正式104/101/24、72本地保持；不由containsReloadHook常量或新profile自证96双跑，不冒称共享栈/UI验收。

1012共享A3末次：OJ本套30/49/15未变，共享T0八原案完整核签后合104/101/24、72本地。最新默认fresh1154/204 XML、0F0E0skip、10:36、exit0；九HTTP方法及25逐请求SQL投影/版本/未知属性治理证据见jiuwen-mapping-20261012。没有新增94编号，也没有由T0映射或全量数量自动提升OJ-METRIC、原生E2E、Studio生产或外部门；旧96统计保历史。

1012 A1末次：OJ-SEC-05按真实HTTP/SQL/查询普通正文合同完整通过，连11个T0原案共12新签；定向12/12后默认fresh1145/203 XML、0F0E0skip、exit0。正式96/109/24，OJ30/49/15，剩80本地；原94编号不增。OJ-LOG-04真实Redis仍未签、未更新共享运行栈；详jiuwen-governance-20261012，下面“核签待”为过程历史。

1012 OJ-SEC-05补验：A1真实HTTP/H2/登录查询保普通正文、姓名/地址/email、19位订单及13位毫秒原样；同批治理夹具中文紧邻密钥首次泄漏，按72 GOV-1012-01修复并补边界防护。OJ-LOG-04仍必须另有真实Redis摘要，不能由本包替身代签；本注不增94编号，修后核签待。

1012既有编号子断言末次：请求内SQL与JSON预算真实RED→默认fresh1131/201 XML、前端898/build→保库两新制品/Swarm15及第二6/Java8+1+1均已执行；多策略手算配对与父子30%/20%防护补齐，两个Minor闭。冷端首16791/22624/28736及无重叠9247/12523/15869ms不代性能达标；正式84/121/24不改签、不增94/135号。详jiuwen-sql-request-reuse-20261012；下方Minor仍待/旧冷端最新是历史阶段。

1012原生性能/指标合同子断言：SQL请求内一次授权批读/解码预算真实DB/JSON先RED，数值/状态与原合同保持；冷端须新应用零scan、空浏览器、SQL无热缓存、96目录/相同授权系统并列HTTP/DOM/七Tab全部样本。夹具预算不代原生/生产性能，当前84/121/24不改签。Trace多策略配对与瀑布父子30%/20%覆盖见1012复用报告，不新增编号。

1012同ID判定补记：仅OJ-IDENT-03/04已按双入口三信号受治理持久隔离、合法正控制/重投守恒及原Swarm/Java无误拒完整新签；总84/121/24（OJ29/50/15、T055/71/9），不增94/135。最新原Swarm15/15、Java8+1+1、身份/同Trace3/3；保留所有首轮失败，详jiuwen-identity-native-20261012。不可用轴禁假1ms及撤权精确health观察器属于既有子断言，不批量提升其他原案。冷性能/最终整包审核及两个防护Minor仍待；下方未签身份为历史。

1012同ID子判据补充（OJ-JAVA并行/取消及TC-SKEW-05，不增94/135）：原HTTP根带CLOCK_SKEW且无可信完整业务窗时，列表/详情duration=null、UNAVAILABLE/CLOCK_SKEW，原span正值及原父边/起止保留；合法0根优先，不借技术子补缺根；已标记不可用即使兼容payload仍带正值，列表也显示不可用。实际并行取消按根证据分支，而非一律强比原值；完整两入口与页面另验。OJ-IDENT-03/04新增部署三信号/双路重投/受治理raw及合法正控制脚本，metrics只查公共tags/来源摘要守恒，不要求私有session落tag。

1011身份同ID末次结果：定向39后默认fresh全量1120/200 XML、0F0E0skip、exit0，HTTP18包含畸形类型十请求全400零写、坏字段拒收项两请求400零隔离、真实隔离库500/500恢复200一条、canonical metric双入口同fingerprint一事实及summary parsed0。组件19/原counter2同步通过；原独立发现保历史、原生兼容未跑，OJ03/04不预签、总82/123/24。plural token-count专门SQL负控制未单列，当前仅匹配逻辑源码复核及正常token metric回归，不冒称专门用例已跑；其他子断言以报告为准。

1011身份同ID末次补断言：形状错误根null/数组/标量、nested attributes及冲突alias加坏timeUnixNano均双入口400、隔离/正常表零写；三个声明元数据列未知值UNSUPPORTED而非只截长；qualified authorization/API-key/client_secret不留值、plural token-count不误判；注册LangChain带矛盾openjiuwen baggage无声明仍原JSON不变。合法canonical metric两入口重复SQL仅一个同fingerprint；summary隔离总数1但原parsed0。审查总RED37例4F→定向39/39，原3Important/2Minor保记录，full/原生未验不签OJ03/04、当前82/123/24、原94/135不增。

1011身份包同ID子判据（当前进行中，正式82/123/24）：OJ-IDENT-03覆盖同值trim/空忽略/非文本/重复同键/跨resource-scope-item冲突，坏项零正常事实、合法sibling保留及重投幂等。OJ-IDENT-04覆盖Java/Python明确组合、Java HTTP不可只报schema、未知schema/组合拒收；完整结构保未知AnyValue但沿现profile掩码/秘密移除/DROP及UNCLASSIFIED值移除。真实双入口三信号、隔离存储故障500后恢复重投、非法类型400、新旧行保留期0/正值/维护、schema重放必须核SQL；非Jiuwen及无声明metric原属性不变。HTTP4F→12/12、组件3F修后联合29/29；追加非法类型500的RED已修，最终fresh/原生兼容待，原94/135不增号，不用组件代原生或文档代PASS。

1011 E2E-D2反例补全：孤儿CLIENT100ms→不可用；合法0根加100ms技术子→仍0；缺数根加100ms技术子→E2E null且原实体不造值；两个各缺一端L1→不可拼包络。边界：较早孤儿加全零父真根→选真根；epoch0完整零业务窗→AVAILABLE/0。STO-P1双入口正文排除timestamp/path后逐字段相等，失败/重放/非法JSON/空批均覆盖；不代Collector重试签收。

1011增强施工用例见nextpack计划的E2E-D1/D2、SQL-P1/P2、PERF-P1、STO-P1：全偏移/缺源JSON与页头缺数、合法零/可信根/逐条完整业务包络、24h窗口读取预算与真实DB合同、保库新JVM完整冷端、隔离999/1及双入口。增补ADM02单JVM只读SQL观察器四反例：已提交精确计数/错计数不满足/首次发送过期不通过/拒绝注入，仍30秒不触发管理flush。默认fresh与原平台T0末次11/11后仅四原案STO03/04/06和SKEW04新增，现71/134/24，不新增94/135 ID；首暂停及30305ms失败保留，性能/连续采集/独立整包审核未签，下方执行前67/138/24为历史。

剩余SKEW同ID补充：全偏移Trace页头包络0不等于原负样本，需另核仅被剔除样本时的不可用语义、指标角标/样本剔除/混合批，当前尚未代签。STO03/04/06仍需独立配置/故障域的999/1失败降级正反例；不得切共享库全局配置或破坏历史，合法/非法JSON同合同切片不提升STO06。当前正式67/138/24，完整逐案导出与原判据在总报告reviewed证据。

1011同ID补判据已实跑：业务节点必须按当前system/run绑定（显式run优先于spanRef），无span OBSERVED显示执行证据但不造时长/成功/点击元数据；前驱业务边只有该run的OBSERVED+非空evidenceIds才点亮，空证据/他域/他run/仅两端执行均未知，未绑定complete不可借。负耗时覆盖公共API归一→TVD→Inspector/hover/墙钟/事件终点，原值负1000ms且不可造0自身时延；几何独立非负。新增归一链先2F，末次104文件890/890及build、真实图1/1、五页/STALE2/2、T0整文件10/10均exit0。完整原案六ID改签后67/138/24，STO06仍未签降级全案；不增94/135/SP8编号、不由子检查提升其他案。最新backend1064/194 XML、新后端原生17/Java8+1+1/隔离Python160与36skip边界见总报告。

1011数据库同ID补充：两个不同序号必须均ACK且全部facts/turns存在；新会话同样守恒。并发同hash发布均HTTP200且只一created，其余原revision；不同内容revision不同。run首次/原样重放/省略旧行增量/并发追加不丢旧行且原PK不变，前驱冲突409零改。超8192定义引用按当次system/graph/hash读正文，四负例缺system、缺graph、外域body、损坏hash必须不解析，不使用全局hash兜底；新进程再读原trace和页面仍有定义/未知节点，无完整清单不标未执行。停止写入的恢复仍精确内容守恒并回滚意外改写。新增专项子检查不增94/135正式ID。

1011同ID子判据（不增94/135/SP8正式ID）：Java真实两Task必须release前同时working、wire模型请求2，不用串行冒充；另补同时非流式跨session，各trace原始父边闭合、HTTP根/详情/列表E2E同值，输入/终态fact不串。强终止仅自有进程，先真实终态SQLite落盘且平台202/source503，保同文件重启后event_id/sequence/payload SHA不变、重复ACK最终200、source SENT、事实和回放恰1，任意执行中崩溃另门。collected画布无全局START/END或回放，边逐条来自parentSpanId；有定义图保原功能。STALE有值仍仅历史参考，主副独立时效/混合分区不可泛称全健康；真实mbank/native两scope须至少一有值STALE，不许空跑。完整应用冷端先API登录不打开Dashboard、cache扫描0、第一洞察96项/全集/24h且无redis-cache、7Tab同snapshot落定，记录首HTTP/DOM/资源/热读/重建，手工指标cache禁用及OS页缓存未控须明确。正式61/144/24不因以上子检查自动变更。

1009交接子判据末次限定通过：原Swarm/四角色5/5（56.1s）、matrix-final2-1009为1/1（25.3s）exit0，readiness与各Tab可见、data-loading=0、DOM snapshotId及API范围/window同值。依报告§7和另7件交接证据，不由本子矩阵提升正式ID，性能/REL-001异常仍未签。

R13总览scoped batch观察采用本案30s有界功能等待（不sleep），最后仍要求真实UI查询200/授权范围同值；readiness及七Tab均可见且DOM data-snapshot-id等于共享snapshotId。前版5s首FAIL/不实诊断挂点失败均保留，最终新增oracle必须重跑后才可签，不由等待预算放大性能准出。

1009交接矩阵同ID补测：点击洞察前建立systemKey=native-jiuwen的真实overview监听（30s有界，沿本案其他API预算），响应必须200/96项且scope匹配；共享快照与七Tab各自data-loading归0才截图，同snapshot/window仍严格一致，不让标题/Tab选中或API200冒充内容落定。5s首FAIL保历史，计时14088ms仅证明迟到实际200，不是性能PASS或REL-001 NPE修复。

1009最新N.28子检查已限定完成，以[最终日志报告](jiuwen-java-native-logs-20261009.md)及72 v1.29/R-85为准：默认关、固定正文/拒记不安全身份、真实传输、可信内部carrier、保构造registrar/null及pristine生命周期、四模块缺/旧制品拒绝、spec-ext共存、无event_id日志读器与事实原守卫、既有data.applied_systems均补反例。页面文案真实HTTP RED1F→Demo14重包；新入口111652六例/sample0 111937一例均通过，两轮源/库/API各2、源时间正且差0ms、同页撤权清旧；取消两turn各2且CANCELLED/COMPLETED对应原可靠trace。下方“执行中/待复验”保历史。OJ-LOG-03直接日志→session导航、sample0 Trace404 UI点击及原生同时活动Task仍未签；不增正式ID或由这些子检查扣150 NOT_RUN/24 BLOCKED。

N.28独立返修补测：同sid桥A被B覆盖/退休不改变A的可信载体；没有载体而只有共享桥则无trace。服务端MVC/A2A引用守恒，客户端JSON/metadata不能指定载体且JSON输出/toString不暴露。取消源/fact/log各按turn和对应trace、CANCELLED/COMPLETED逐一核，不只总数。Collector/DB双出口最终有界收敛后逐字段对账、源event time必须为正且API落库时间同毫秒；flush不当ACK。原registrar引用与null不替换；真实start/hosted prepare后装饰启动拒绝，不偷Runner所有权。四模块SHA缺失/旧版本均拒绝，extension不能冒充base。撤权后同一页面清旧日志若未实测保持未验。

1009 Java日志包子断言（72 N.28/R-85，执行中）：默认关闭无provider/出口；开启实际query/SSE均开始+唯一终态，raw取消字样不转CANCELLED；失败/取消不泄漏异常/PII。精确Span捕获、同session不同task及异步外来Span不串；无精确Span保缺源。真实HTTP/gRPC路径/headers/flush关闭、错误端点/网络故障不改业务，非法配置无凭据回显。Demo→Collector→平台logs的session/turn/trace/resource一致，日志页及关联导航/非授权过滤分验证；不以构造日志或合成平台摄入代签。

1009限定执行更新（优先于下方历史未验状态）：以72 v1.28 N.26/N.27、00 R-83/R-84及[可靠取消报告](jiuwen-java-reliable-cancel-20261009.md)为准。实际活动取消→SQLite SENT→平台SESSION_CANCELLED/可信task turn、迟到保护及同session先后两个task隔离已验；原Demo5例最终制品轮次只取报告§5。app696/7skip、extension487/5skip（恢复S-21）、backend999/0skip、Demo14/0skip，无排除全量exit0；跳过不计通过。原Swarm/四角色5/5与五页七Tab1/1为新backend限定复验。独立整包/专项审查返修已覆盖取消与raw RAG已验缺陷，未签生产。正式55 PASS/150 NOT_RUN/24 BLOCKED及SP8后端不改。

本批新增同ID子检查：运输正常/失败dispose不得取消，真实subscriber撤销必须取消；取消入队失败不得先提交flag，execution-side同授权queue补偿FAILED，补偿再失败显式传播；实际typed QueryResponse顶层_cancel与raw正文负例；恢复S-21须先活动，再核SDK CANCELED/配额释放/新请求result。raw RAG真实JSON/H2检查other-system、4源digest独立、重投/baseline/reset、NULL/keyed累计同窗拒算/切窗恢复及DELTA隔离（5 RED→66定向）。这些不是Java日志、原生并行或通用canonical/历史重建验收；后续按java-native-logs-next先源日志实际出口再Collector/查询/UI/ACL，不注入fixture伪整链。

1009沿OJ-JAVA/OJ-SESSION/OJ-E2E原ID加子判据（72 N.26，不增ID）：实际delegate取消或结构化cancel后正常onComplete必须SESSION_CANCELLED/CANCELLED；可信runtime.parentTaskId对应turn_id，取消task-a后同session task-b为独立TURN_COMPLETED；取消RETRYABLE→关闭重开SQLite→duplicate ACK必须body/event/turn不变；同context两活动task取消A仅Aflag且A清理不得删除B；晚到正文、error、complete均不得改CANCELED；无活动stream拒绝TaskNotCancelable且零conversation级取消。独立审核同turn SESSION_COMPLETED不能改取消事实；合法raw RAG跨系统/source反例另专项，不代签原生整链或生产外部门。

R03-A2A/N.25沿OJ-JAVA/OJ-E2E原ID：CancelTask合法task返回原request id及取消Task，metadata保留；未知task=-32001、不可取消=-32002，无成功result；缺/空/非字符串id或metadata数组=-32602且零执行；显式host无resolver404不得默认执行。先RED→定向/app全量；可靠源仍须SESSION_CANCELLED且后续onComplete不变成功，真实端点/事实/UI另验，不提前改账本。

N.25最终同ID子检查：8F→44/44，app最终682例0F0E/7skip（675实际通过）/116 XML，含8协议及1真实跨host方法；首次681漏编不代签。制品6/6、原Demo3/3：正常HTTP/SSE各1源=1fact/turn及同trace/同文Replay，未知task=-32001、缺id=-32602且无result。见[Java协议报告](jiuwen-java-cancel-route-20261008.md)。仍须活跃任务真实取消、同conversation不同task隔离、可靠取消重试/迟到保护和日志，不能由此次负例减正式174未签案。

1008最新同ID子检查已按72 v1.26 N.24/R-81执行：JSON反例15例14F→守卫20/20、后端982/982；真实HTTP9遍历仅1事实及8持久拒收1/1；新原Swarm/四角色5/5、五页七Tab1/1、独立指标973源点/79匹配/0失败。证据及方法见[专项报告](jiuwen-source-identity-guard-20261008.md)。只关闭静默漏字段，不签完整复合类型或历史精确性；下方两个P1为守卫前快照，Java原取消/日志及独立整包审核仍待。正式229案判定不变。

R-81沿OJ-METRIC/TC-FP/KEY原ID：资源/点的arrayValue、kvlistValue、bytesValue（含空值）、未来未知AnyValue字段分别核metric_fact=0及UNSUPPORTED_SOURCE_IDENTITY台账；scope attributes含标量也先拒收，空attributes仍可用；丢失属性非零、重复key、多scalar不静默取值。一个坏点+一个合法点只留合法事实，legacy/Redis不能补坏点；raw RAG坏身份也0事实。字符串空值、int0、boolfalse和empty AnyValue合法；现存标量v1 key按固定输入字面SHA核稳定。实际原UI新回合/同窗原始指标另验，先不改账本整案判定。

1008最终同ID补检查：Java摘要在源/fact/turn/Replay同文且掩码有界；OJ-JAVA-08双开关×默认/子类8组合与同Agent identity；OJ-BOM-01固定组件版本/SHA且不猜根版本；PARTIAL详情1280/900无身份/状态组重叠；七Tab当前pane消Spinner且非空。逐案以四包报告/账本为准，55 PASS不代表229案完成；复合AnyValue/scope attributes、Java真实取消S-21及生产门仍待，不新增正式ID。

1008 R-76沿OJ-TRACE/SEC/E2E原ID：failed、cancelled、completed、active四状态与技术OK独立；foreign producer、不匹配trace、两匹配turn不能借终态；parent不在授权原span集合时PARTIAL/missingParentCount=1，无缺父NOT_PROVEN。页面保三视图并显示业务/技术分轨及缺父提示，不造图/节点；实际原生失败/取消/sample0另签。

1008 R-75沿OJ-METRIC/V14/KEY原ID追加：不同channel同治理标签同时间同值保存两点，重投只一份；3次累计输出两源合计7而非倍增；各自baseline/reset合计20；资源与scope不同不误去重；双直方图count2/sum450ms/mean225ms/合并桶p50=100ms、p95=460ms；属性调序仍幂等，API标签不含channel/session/source_series_key；可空列重复升级保旧NULL。完整原UI新采样独立支路/fact/API同窗对账另判，不以组件绿签双跑。

1008原ID子检查补正（72 N.17/N.18）：Java精确conversation桥/foreign current/桥缺项/SSE退休后ID保留、实际HTTP与SSE outbox SENT→fact→turn→Trace/UI，打包内extension等于本次构建hash。OJ-METRIC及KEY/V14补真实profile→目录名称/instrument/unit/fixed-tags断言：请求/skill canonical改名，合法COUNTER注释单位→目录1，非法单位及token类型拒绝，error.count不写时长RUN-002。原源21项逐条处置，7/14/8为映射合同而非运行PASS；真实raw支路同窗数值、样本、sum/buckets及API累计系列独立验收。逐案账本不按JUnit数量自动PASS，生产门/无样本保缺口。

1005本包原ID子检查已执行：失败/取消列表/采样0/限定未ACK真实停启各1/1 exit0，字段/身份/body/事实去重、回放终态与缺数按报告逐项取证；59件证据。下方未验口径保历史，以报告jiuwen-native-exception-20261005为准。只签本子矩阵，不改变94/135/SP8基数或将全量单测折算成正式全案PASS。

1005 E4同ID子检查：原任务已完成、开始事件未ACK、实际Trace父链闭合快照→真实旧自有进程退出/新PID→同workspace SQLite重投，event body/producer/sequence不变、duplicate200、facts2/session1/turn1、原span ID集合保留、原UI重新连接可读。等待遥测期间ACK不释放，不能用对象重建/已SENT重启代签；任意突停遥测无损不在此签收范围，R13另验。

1005取消列表子判据：SessionTable真实cancelled行标“已取消”不标“正常”；未知、NULL、新不识别状态标“未知”不标完成；completed/active/error/slow既有状态保留。原UI停止同sid的list/detail一致，新增组件绿不代签浏览器。

1005原ID子检查新增实际长驻round路径：TaskLoopEventHandler真实handle_task_failed的error-only结果→TURN_FAILED；on_abort的aborted→SESSION_CANCELLED，两者exception空、同turn/sequence1与2且SQLite确有两事实。带result_type=answer或output业务error字段、空字符串/NULL/数值error不能冒充终态。原UI以真实chat.error或停止intent核验；禁止用stream另通道单测代签。正式ID不增、不整案签收。

> 1004最新覆盖：后端899/899、173 XML，前端97文件816/816及build exit0；平台19/19现已含反馈写及非空三视图/日志；原生Swarm真实前端/服务+本机模型2/2，不含真实银行receipt或原生平台导出。正式94/135/SP8不增号、不整案签；详见72 N.12及`jiuwen-feedback-trace-native-validation-20261004.md`。804/15是历史轮次。

> 1004 OJD-60/61已执行同ID子检查：按`docs/plans/jiuwen-resume-20261004/feedback-write-design.md`。他域唯一sid/未知404、歧义409、无scope/撤权DB零写、endTime不变，UI缓存三元组/失败/禁用/晚到，Demo兼容与跨域/碰撞/多hash拒绝均先红后绿。新增真实Trace详情系统集合断言、三层结构/3时间条/显式定义含未执行节点、Agent无定义提示与日志精确筛选/跨系统排除。原生回合要求实际编辑器发chat.send、助手文本和带session的chat.final，不要求空final必须带正文，不以此签银行终态或平台导出。完整用例矩阵仍开放。

> 1004同ID追加oracle：范围错误有非空且独立的clientQueryId，提示明确“客户端校验编号”，不得伪造server request_id；合并日志逐行显真实systemKey，缺字段提示“归属未提供”。真实SPA菜单切页保留选择；focus刷新撤权后停止旧范围，整页重载默认全集不作为前一判据。构造缺system_key/producer且裸session唯一的物理旧schema，真实应用维护启动保2020旧数据/按非Demo可靠事实归属，首照保存，重跑0重建；离线快照只恢复到不同DB，不降级源DB。此H2夹具不代签客户旧库或MySQL。新增用例已独立通过，整案/浏览器仍待验证。

> 1004 OJ-IDENT/TC-STO及B1-L8追加子检查（不增正式ID）：旧producer为NULL/空白时，可靠重建后sessions/turns旧壳为0；二次及追加后报告仍保第一次fact集合/hash/空备份；故障不留RUNNING。实际可读集合A+B在未完成/隔离非空/错误唯一键下403，即使启动probe灰度false；显式A仍按ACL可读，越权B仍403，对象无权仍404，me与机器入口不受该门。严格启动+显式迁移参数在H2旧库实跑，并在隔离副本恢复后核对新增事实；无MySQL证据标BLOCKED。Task5旧JSX测试必须实际加载，撤权后旧数据/modal不留，范围不符不呈现，晚到响应不覆写新代际。

| 项 | 值 |
|---|---|
| 版本 | v1.29（2026-10-13，72 v1.33 H3洞察03～05实装验收、basename整改与MAPE明确；不增正式ID） |
| 历史版本说明 | v1.14（2026-09-30 按 `00` **R-42** 返工第十一节 `SP-D`、`SP-E`、`SP-F`、`SP-G` 判据：低码**工作流轨**数据源由 `trace_detail` 改指 `workflow_execution` 加 `workflow_execution_details`、轨 A `mode` 恒 0（I-7 全量拒收）与会话键缺失（会话回放 `WAITING_SOURCE`）写入判据、sqlite schema fingerprint 表集合按轨别分别采集；**未增删用例 ID、未改任何 ID 编号**，`SP-*` 仍是检查点、不计入专项基数，基数实测仍 **94 条 / 15 组**） |
| 日期 | 2026-10-13 |
| 状态 | N.25协议/app制品及原Demo3/3限定通过，可靠取消/Task粒度/日志与退出超时仍待；N.24拒收和原生指标保持，通用类型/独立审核不关。OJ94/T0135共55 PASS、150 NOT_RUN、24 BLOCKED，SP8仅8 BACKEND_PROBE_PASS；生产门仍OPEN，不改变正式ID基数。 |
| 历史状态快照 | **Python current-JAR Trace/Replay 纵切片通过；Java develop current-JAR Trace list/detail API/browser slice 通过；Java Runtime `.16` concurrency demo 同业务 HTTP→Trace + SQLite SessionEvent outbox→Replay API/UI 纵切片通过（HTTP 200、4 spans、outbox SENT）；Java 扩展 367 tests/5 skipped + package BUILD SUCCESS；backend 无排除全量 652/652；OJ-LOG-02 repository 合同 3/3 与合成 OTLP→认证查询 API→现有 `/logs` UI E2E 1/1 通过。producer system attribution/intent unknown、Run View 无 graph definition、Agent turn 不是金融 receipt；94 条专项与共享 T0 仍未逐案验收** |
| 规模 | **94 条 / 15 组；P0 64 / P1 30**（2026-09-29 新增 `OJ-JAVA-07/08`；旧值 92 条 / P0 62 为 0928 基线，历史记录不改） |

> 一 ID 一行，无折叠编号。Studio 组属于二期；一期报告逐条标 `未执行-二期范围`，不得计通过。

## 一、证据与兼容 BOM（OJ-BOM）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-BOM-01 | 对七仓运行 BOM 生成器 | 每仓均有repo/ref/full commit/fetch depth；根版本或72 N.22固定组件版本与源SHA齐全，缺项失败；无根版本仍明确UNDECLARED，不猜统一版本 | P0 |
| OJ-BOM-02 | 在 shallow 仓执行历史关系核验 | 不以空 `merge-base` 声称无共同祖先；输出 `EVIDENCE_INSUFFICIENT` | P0 |
| OJ-BOM-03 | 输入未知 source schema version | adapter 拒绝或 quarantine，禁止默用最近 profile | P0 |
| OJ-BOM-04 | 校验 flavor/language/schema/profile 组合（1013用户裁决） | 本期Python/Java两种真实组合通过；错配启动失败；Finance/Studio未建通道明确拒绝启动并列原因；四组合全部通道可用另留后续，不冒称本期实现 | P0 |
| OJ-BOM-05 | 上游 commit 改变但 schema hash 不变 | 兼容检查通过并记录新四元组，不伪造“完全未变” | P1 |
| OJ-BOM-06 | Studio 表结构新增/改型 | schema fingerprint 变化可见，二期 reader 自动停采并告警 | P1 |

## 二、身份与隔离（OJ-IDENT）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-IDENT-01 | 两系统发送相同 session_id | 会话、turn、回放按 `(system_key,producer,session_id)` 隔离 | P0 |
| OJ-IDENT-02 | 未登记 system_code 同时匹配旧 service.name | 落 `UNKNOWN` + 台账；禁止回退旧系统 | P0 |
| OJ-IDENT-03 | 同时给两个非空且冲突的会话 alias | 拒收 `CONFLICTING_SESSION_ALIAS`，不任选 | P0 |
| OJ-IDENT-04 | producer flavor 与语言不匹配 | 进入 quarantine，原始证据保留 | P0 |
| OJ-IDENT-05 | 旧 sessionId deep link在授权集合唯一命中 | 旧HTTP深链302到同源含三元组新链接；原JSON API为200加canonicalUrl，由SPA replace；无授权/不存在同形404，保留obs basename | P1 |
| OJ-IDENT-06 | 旧 sessionId在授权集合多命中（跨系统或同系统不同producer） | **真实409并附授权内候选**；不静默择新、不暴露他域信息；选择后精确三元组读取，部分身份参数400 | P1 |

1011施工子断言（72 N.30，不增ID）：IDENT03覆盖同schema双非空不同alias的真实拒收/CONFLICTING_SESSION_ALIAS/零正常投影，以及同值、空值、非文本、正常sibling；IDENT04覆盖合法/错配/缺声明legacy/未知schema、受治理完整原始结构或受控ref、重复幂等、隔离写失败不假ACK、跨系统ACL/PII。当前两项无完整执行，仍NOT_RUN；BOM/单键session canonical/digest-only隔离不代本判据。IDENT02本次三信号真实HTTP/SQL已签，详jiuwen-identity-ingest-20261011。

## 三、指标治理（OJ-METRIC）

1008补可复跑源目录判据：`native_metric_inventory_test.py`直接解析当前Swarm checkout的METRIC_SPECS，名称/kind/unit逐项等于21行disposition、两边均唯一；Maven OpenJiuwenMetricDispositionTest与ReconciliationTest再核profile落点及禁配。只签OJ-METRIC-01/02，不用此代签运行值双跑、单位实装、namespace混批或目录发布门。

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-METRIC-01 | 对 21 个 instrument 生成 disposition | 21/21 唯一归类，无遗漏、无重复 owner | P0 |
| OJ-METRIC-02 | 检查 skill token/error 旧映射 | token 不进 RUN-015；error count 不进 AGT-018 | P0 |
| OJ-METRIC-03 | `gen_ai.client.operation.duration`→RUN-005 与未映射 `jiuwenclaw.request.duration` 均给 1.2 s | RUN-005 为 1200ms 且只转换一次；Jiuwenclaw disposition 为 `WAITING_CATALOG_ID`、指标 readiness/UI 为 `WAITING_SOURCE` 且不写 metric fact；旧“Jiuwenclaw→1200ms”断言已由 `00` R-10 作废 | P0 |
| OJ-METRIC-04 | Java usage 双键写同一逻辑量 | authoritative recorder 去重，聚合不翻倍 | P0 |
| OJ-METRIC-05 | profile 引用未发布目录 ID | 启动失败并列出 ID，不生成 0 卡 | P1 |
| OJ-METRIC-06 | Micrometer 运维指标与 AI 指标同批发送 | 分命名空间/目录，业务卡不混入运维量 | P1 |

## 四、链路与瀑布（OJ-TRACE）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-TRACE-01 | 发送 agent/llm/tool/team spans | trace 列表可检索，结构树全部保留；存在框架业务根 span 时列表/详情 E2E duration 口径一致 | P0 |
| OJ-TRACE-02 | 工具 span 仅含 gen_ai.tool.name | semantic kind=TOOL，进入瀑布 | P0 |
| OJ-TRACE-03 | 未知 kind span | 结构树显示“类型未识别”，不被静默删除 | P0 |
| OJ-TRACE-04 | 负耗时与子越父区间 | 原时间不改；台账/角标可见；异常样本不进时延聚合 | P0 |
| OJ-TRACE-05 | Python repr 与 Java JSON 属性各一条 | 按 flavor 正确解析，互不误用 parser | P1 |
| OJ-TRACE-06 | trace 采样后只剩部分 siblings | UI 标采样/不完整，不推断缺失步骤为成功 | P1 |

> 1012末次上述TRACE-01/02/03/06及下方TOPO-02同ID子检查已齐：四种来源全保、列表/详情100ms同值、工具唯一语义键、未知中文徽章、缺父siblings不完整、无定义WAITING_SOURCE且仅原父边/无START/END/回放；定义图反控制通过。四真实缺陷RED→GREEN，backend1177/frontend914/build、合同4、原Swarm5+页面1、Java7均通过；保库历史五次摘要同。只签五原案，详jiuwen-trace-views-20261012与37件精选manifest，正式118/87/24；不扩94编号、不签其他拓扑/时钟。平台合同与原生证据分列，受控部分导出不冒称随机采样可靠性。

## 五、拓扑与动态路径（OJ-TOPO）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-TOPO-01 | graph_topology 已存静态图，span 无 graph.definition | Trace 详情仍能读取并显示图 | P0 |
| OJ-TOPO-02 | 只有 agent 步骤序列、无图定义 | 显示 `WAITING_SOURCE`，禁止步骤链冒充动态图 | P0 |
| OJ-TOPO-03 | 静态图与本次实际节点合流 | 候选边与实走边视觉/字段可区分 | P0 |
| OJ-TOPO-04 | 推断边存在 | 仅以虚线/推断标识，不计事实路径 | P0 |
| OJ-TOPO-05 | loop/并行节点与敏感身份降级 | 不强画串行先后；loop 次数与 node identity 保留；1013子判据：逐条已观测executionId/nodeId/前驱/index可核；重投不增、同前驱两分支不造兄弟边；次数标已观测或已采集，不充完整总次数；同node跨system/run/父分组不借证据，显式定义自环保回边、不从重复数造边。TOPO-EXEC-03自动化子检查已覆盖敏感/歧义ID拒写、OTLP掩码marker、历史读侧失败关闭及超长定义不落拓扑表；定向与默认fresh回归通过。共享隐私浏览器4/4、原Swarm相关9/9与Java相关7/7通过；合成隐私合同不冒称原生敏感图，不新增正式ID、不扩大既有OJ-TOPO-05原签收范围。方法topology-executions-1013及topology-sensitive-identifiers-1013，证据见jiuwen-sensitive-identifiers-20261013报告。 | P1 |
| OJ-TOPO-06 | 一期访问 Studio 动态路径 | 返回 `NOT_IMPLEMENTED/CHANNEL_NOT_BUILT`，非空图/非 0 | P1 |

## 六、会话与可靠事实（OJ-SESSION）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-SESSION-01 | trace sampling=0 但发送完整 SessionEvent | 会话列表/回放完整，证明不依赖 trace | P0 |
| OJ-SESSION-02 | 同 event_id 重放 3 次 | Inbox/物化幂等，只出现一次事实 | P0 |
| OJ-SESSION-03 | 业务失败后 sibling retry 成功、root 成功 | 标记恢复成功，不误判终态超时 | P0 |
| OJ-SESSION-04 | trajectory sequence/epoch 乱序到达 | 展示按序，原 recorded_at/sequence 不改写 | P0 |
| OJ-SESSION-05 | context commit→compaction→next turn | 回放可追溯因果引用与实际上下文版本 | P1 |
| OJ-SESSION-06 | 坏 payload 与正常事件同批 | 坏项隔离，正常项继续，quarantine 可查 | P1 |

## 七、日志与审计（OJ-LOG）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-LOG-01 | 日志查询（属**列表/聚合类**，空值语义按 `00` R-41/I-14） | 传 `systemKey` 时只返回该系统；不传时返回**授权集合内的全部系统**且逐行带 `system_key`；显式传越权或未知 key 一律拒绝，**客户端参数不得越过服务端授权集合** | P0 |
| OJ-LOG-02 | 对 `attributes` 中已登记 user/session aliases 做精确双条件筛选；用同值子串近似项与 `%/_/!` 字面值做反例 | repository 以数据库谓词执行（user/session 维度 AND、别名 OR、转义 LIKE 通配符），分页总数与结果一致，`applied_filters` 回显规范化非空过滤；VO 不暴露原始 attributes | P0 |
| OJ-LOG-03 | 审计日志携带 trace/session | 可从日志跳转正确 trace/session 且不跨系统 | P0 |
| OJ-LOG-04 | 日志 message/attributes 含四类 PII | 入库、查询、Redis 摘要无明文 | P0 |
| OJ-LOG-05 | Studio 日志页 | 显示 `WAITING_SOURCE/UPSTREAM_SIGNAL_ABSENT` | P1 |
| OJ-LOG-06 | 未知 response code | 原值保留并标 unknown，不猜成功/失败 | P1 |

## 八、Python 高码路线（OJ-PY）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-PY-01 | OTEL_ENABLED 缺省关闭运行探针 | 预检阻断并指出开关，不误报平台无数据 | P0 |
| OJ-PY-02 | 客户 Collector 仅 logs pipeline | G-OTEL-1 失败并列 traces/metrics 缺口 | P0 |
| OJ-PY-03 | 通过 import_extension 装 bank_obs | 不 fork jiuwenswarm，extension 装载与版本可审计 | P0 |
| OJ-PY-04 | 一次 agent→tool→llm→terminal 业务流 | trace/session/metric/log/fact 可按 ID 关联 | P0 |
| OJ-PY-05 | 对方 21 指标 e2e 清单对账 | 每条对应 disposition 与入库/拒收证据 | P1 |
| OJ-PY-06 | trajectory/context 事件启用 | 进入可靠事实，不进入高基数 metric label | P1 |

## 九、Java develop 路线（OJ-JAVA）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-JAVA-01 | tracerotel + solution 装配启动 | trace 可达我方，Boot/OTel 版本写入证据 | P0 |
| OJ-JAVA-02 | prompt/completion 含 PII | 未被源端不可逆 hash 妨碍回放；我方档④正确掩码 | P0 |
| OJ-JAVA-03 | 三套会话键 fixture | 均归一到 canonical；冲突按 IDENT-03 拒收 | P0 |
| OJ-JAVA-04 | 工作流/agent/team spans | semantic kind、父子树、瀑布均正确 | P0 |
| OJ-JAVA-05 | Java 与 Python 等价 fixture | canonical query 关键字段等价，provenance 有差异 | P1 |
| OJ-JAVA-06 | 只开启 Micrometer 运维指标 | AI 指标保持 WAITING_SOURCE，不以运维量点亮 | P1 |
| OJ-JAVA-07 | 同一 handler/rail 实例并发 ≥2 个 sibling 请求（不得为规避而串行执行） | 各 trace 的 root span 父子链互不交叉；列表 E2E 耗时不被兄弟请求污染；若启用上游 agent-core-java@0.1.16 的 OtelRail 单例（OtelRail.java:65 以实例字段存 root span），须显式标记该已知并发缺陷并给出规避配置，禁止用串行执行冒充通过 | P0 |
| OJ-JAVA-08 | 遥测/SessionEvent 开关关闭与开启 × 默认 handler 与自定义子类 | 开关关闭时不装饰；开启时仅装饰精确默认类 JiuwenCoreAgentHandler，经只读 getAgent() 取回同一 Agent 实例（对象 identity 断言）；自定义 handler 子类原样通过、不被包裹；对应 00 §3 I-13 | P0 |

## 十、公共生命周期与终态路线（OJ-LIFE）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-LIFE-01 | 扫描公共 SPI 的编译依赖与包引用 | `LifecycleSourceAdapter/TerminalOutcomeAdapter/OutcomeProfile` 零 finance/icbc DTO、Service、状态枚举和 endpoint 依赖 | P0 |
| OJ-LIFE-02 | finance AgentRail 完整生命周期 | 通过 source adapter 产 canonical start/completed/failed/retry 事件，成对且可关联，不假称 finance 原生 OTel | P0 |
| OJ-LIFE-03 | icbc SSE terminal 与 receipt 成功 | outcome adapter + Profile 产可靠业务终态；HTTP 200/流关闭不直接判成功，最终成功只计一次 | P0 |
| OJ-LIFE-04 | 加载 callback + MQ/receipt 第二组 fixture | 不改公共合同、查询 API 和页面模型即可接入；operation/attempt/event 幂等关联成立 | P0 |
| OJ-LIFE-05 | headers/query/path/body 含秘密 | 通用 terminal adapter 治理后无明文，必要传播字段仍可用 | P1 |
| OJ-LIFE-06 | 先失败重试后成功且存在空壳工具函数 | 失败 attempt 可见、最终会话成功；工具空壳不重复计数，指标分子分母正确 | P1 |

## 十一、Studio 路线 A（一期后端探针；OJ-STUDIO 六条仍属二期生产）

> 2026-09-29 用户裁决：一期锁 1 选后端-only（不构建/启动 Studio 前端，含 `vite dev`），锁 2 选无 LLM 轨 A。下表八个 `SP-*` 是**前置探针检查点，不计入 OJ 94 条正式专项 ID**，只能产生 `BACKEND_PROBE_PASS/FAIL/BLOCKED`；即使全过，也不得签“Studio 原生前端 E2E”或二期 `OJ-STUDIO-01..06`。每项留后端版本、命令/退出码、脱敏请求响应、源 DB 只读查询/日志与相关 ID；不在证据中存密钥/PII 明文。
>
> **★0930（`00` R-42）分轨读法**：低码有**两条写入路径**——**工作流轨**的节点级证据在 `workflow_execution` 加 `workflow_execution_details`（`core/executor/workflow/workflow_runner.py:335` 的 `save_trace_detail(...)` 是注释状态，异常路径 `:367`、`:374`、`:380` 与 `core/executor/component/component_runner.py:188`、`:194` 给 `handle_stream_error(..., [], ...)` 传空列表 ⇒ 工作流执行**一行 `trace_detail` 都不写**），**Agent 轨**才在 `trace_summary` 加 `trace_detail`（写入方 `core/executor/agent/agent_trace_utils.py:157`、`:244`）。本节凡未标轨别而写"查 `trace_detail`"之处（含 `SP-C` 的"失败在 `trace_detail` 与后端日志可辨"）一律按此分轨读：工作流轨的失败证据取 `workflow_execution.status`、`error_code`、`fail_reason` 与 `workflow_execution_details.error`。轨 A 工作流样本 `mode` 恒 0（I-7 全量拒收）、会话回放为 `WAITING_SOURCE`；`BACKEND_PROBE_PASS` 不得写成"生产可度量"，也**不得因 `trace_detail` 查不到工作流节点就判"上游没有节点级 span"**——那是我方读错表，不是上游缺事实（可得性判定不撤）。

| 检查点（非 OJ 用例 ID） | 后端轨 A 输入/步骤 | 必须断言与证据 |
|---|---|---|
| SP-A | 隔离 SQLite/Chroma 启动原版 Studio 后端；检查进程与端口 | 健康与版本明确；无 Studio 前端/`vite dev`/build 进程；记录资源峰值和失败日志 |
| SP-B | 用测试身份认证，经 multipart 文件 + `space_id` 导入修正后的无 LLM DSL（合同实测在 `workflows.py:607`：`file`/`space_id`/`validate_strict`，默认 false）；另试三种负例：未认证、缺 `space_id`、畸形 DSL 配 `validate_strict=true` | 正例返回 workflow/version，新 node ID 与 edges/refs 一致（导入会重生成节点 ID，故必须按导入响应回读，不得沿用导出件里的旧 ID）；三个负例各自被拒且错误可辨；严格校验不得静默放行畸形 DSL；JSON 结构自检不能代替导入成功 |
| SP-C | 轨 A 工作流的 `http` 节点只允许指向探针自建的**本地只读 fixture 服务**（回显固定 JSON，白名单 localhost 端口）。★2026-09-30 实测更正：`/api/bank/chat` **不是 agent-studio 的端点**（`agent-studio@ba3826e` 全仓 grep 零命中，Studio 侧只有 `/api/v1/*`），故探针不得假设它存在；若确需业务对话端点，须先在本行写清归属（我方观测平台 API 或本地 fixture），并把基址、端口与方法记入 `验收账本-sp.md` | 目标地址白名单仅 localhost 且只读；无真实转账或客户副作用、无密钥明文；错误 URL、超时、非 2xx 三类失败各自在 `trace_detail` 与 Studio 后端日志可辨；不得因 HTTP 200 推断交易成功或 receipt；未记基址即判 `NOT_RUN` |
| SP-D | 后端执行条件为真的输入 | **★0930（`00` R-42）按轨取表**：fixture 收到一次合法只读请求；**工作流轨**查 `workflow_execution` 的 `status`、`duration`、`outputs`，节点与边查 `workflow_execution_details` 的 `parent_invoke_id`、`child_invokes_id`、`component_id`、`component_name`、`component_type`，**不查 `trace_detail`**（`core/executor/workflow/workflow_runner.py:335` 的 `save_trace_detail(...)` 是注释状态，`:367`、`:374`、`:380` 与 `core/executor/component/component_runner.py:188`、`:194` 给 `handle_stream_error(..., [], ...)` 传空列表，工作流执行不落 `trace_detail` 一行）；**Agent 轨**才查 `trace_detail` 的 `span_id` / `parent_span_id` 链。原句「执行 trace/detail 含对应实际节点/边与终态」作为**工作流轨**判据（★0930 作废/以 `00` R-42 为准）。记录 run/trace 关联；**会话关联只有 Agent 轨可记**，工作流轨一律记 `WAITING_SOURCE`（`workflow_execution` 无 `conversation_id` 列、`trace_summary.inputs` 系 `wf_exec.inputs` 原样搬运，禁止改用 `trace_id` 或 `business_id` 猜，I-4、R-27） |
| SP-E | 后端执行条件为假的输入 | 不触发真分支 HTTP；实际节点/边与 SP-D 区分，不能用“IF 节点存在”或 span 时间排序冒充实走路径。**★0930（`00` R-42）**：区分依据按轨取——**工作流轨**用 `workflow_execution_details.child_invokes_id` 的实走子边（配 `parent_invoke_id`、`component_type`、`loop_node_id`、`loop_index`），**Agent 轨**才用 `trace_detail.parent_span_id` 链；两轨都不得用节点存在性或时间排序冒充实走路径 |
| SP-F | 建 evaluation task、启动 run、读取 result 并与SP-D/SP-E源trace对账 | 必须用PatternType.ROUTING数值0；result指标passed/total_results、success_rate及task_pass_rate均按输入样本预期通过，结果须持久化；结果trace_id必须唯一命中同workflow_id、workflow_version的源workflow_execution.trace_id，否则FAIL。pattern validator路由存在、HTTP200或run完成均不可代签。**★0930（00 R-42）**：源侧键取workflow_execution的workflow_id、workflow_version、trace_id，并经workflow_execution_details.workflow_execution_id关联明细，不是trace_detail；评测run复用同一WorkflowRunner，因此mode同为0，join成功仍不得当作可进生产口径的证据 |
| SP-G | 只读查 `trace_summary/trace_detail` 的 mode/status、parent、正文截断标记/PII；**★并记录 sqlite 方言下 `studio-trace-v1` 的 schema fingerprint 基准**。**★0930（`00` R-42）按轨分表**：上句的 `trace_summary`、`trace_detail` 只代表 **Agent 轨**，作为**工作流轨**载体判据时**作废**（★0930 作废/以 `00` R-42 为准）；**工作流轨**只读查 `workflow_execution` 的 mode、status、duration、inputs、outputs、error_code、fail_reason，与 `workflow_execution_details` 的 `parent_invoke_id`、`child_invokes_id`、`component_id`、`component_type`、inputs、outputs、error（正文截断标记与 PII 在这两处取）；**Agent 轨**才查 `trace_summary` / `trace_detail`；**★fingerprint 的表集合按轨别分别采集** | 两次运行各有可追溯记录；mode=0 不进入生产指标；源侧截断显式记录，证据不泄露 PII；**★fingerprint 必须按数据库方言分基准（`trace_summary` 仅存在于 `backend/upgrade/mysql/` 两份迁移，sqlite 零命中、靠 `main.py:114/151` 硬编码 `create_all` 建表）⇒ 须确认 sqlite 环境【不因方言而误报 `SOURCE_SCHEMA_DRIFT`】；fingerprint 须把方言纳入 key，两方言列类型不同时不得判同一基准**。**★0930（`00` R-42）补充**：工作流轨 `mode` 恒 0 属**结构性事实**而非偶发（`models/workflow_execution.py:35-36` 列默认 0、`core/executor/workflow/` 内无一处给执行模式赋值、`core/manager/repositories/trace_summary_repository.py:868` 搬运时写 `mode=wf_exec.mode or 0`）⇒ 本格不得把「看到 mode=0」当偶发，也不得拿 Agent 正例代签工作流；工作流轨无 `conversation_id` 列（`trace_summary.inputs` 系 `wf_exec.inputs` 原样搬运，`:871`）⇒ 会话键缺失是**预期结果**，标 `WAITING_SOURCE`、禁止改用 `trace_id` 或 `business_id` 猜（I-4、R-27）；工作流轨正文进 `workflow_execution_details.inputs`、`outputs` 两个 JSON 列（`:145-146`），`workflow_execution_repository.py` 内 `truncat` 实测零命中 ⇒ 源侧截断标记一律记「未截断」，出口二次掩码仍须单独测；**fingerprint 表集合按轨别分别采集**：工作流轨 = `workflow_execution` 加 `workflow_execution_details`（sqlite 迁移 `feat_v0_1_2_init_sqlite_agent_f458c7fb17a5.py` 的 `:732`、`:782` 已建表），Agent 轨 = `trace_summary` 加 `trace_detail`（`trace_summary` 在 sqlite 迁移集内零命中、只能实测采集；`trace_detail` 在同文件 `:432`），两轨共用一条 fingerprint key 判 FAIL （闭 `72 §D4` 陷阱②） |
| SP-H | SSE 客户端断连、错误鉴权/错误节点输出各一次 | 真实终态/失败原因可辨，重复请求不伪造成功或交易 receipt；失败保留可复测日志与相关 ID |

> 二期正式用例执行注（不新增/删减 OJ ID）：`OJ-STUDIO-01` 的 Agent mode=1 只验证过滤器，不能替代 workflow 发布 mode=1；`-03/-05/-06` 增查同一 row 的 `running→finish/error` 更新与重启复访；`-04` 须核 `(space_id,business_id,business_version)` 静态 DSL 与实际节点/边，禁止从 span 顺序猜；`-02` 包含源侧截断标记与二次 PII 掩码。二期仍须生产同构源 DB→共享查询/API/UI/ACL 证据。

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-STUDIO-01 | mode=0/2 与 mode=1 混合 | 仅 mode=1 入生产；被挡条数可见 | P0 |
| OJ-STUDIO-02 | input/output/attributes 含四类 PII | 第二 ingest 出口独立掩码，无明文 | P0 |
| OJ-STUDIO-03 | summary 成功、detail 暂缺 | 不提交游标；quarantine/重试后原子投影 | P0 |
| OJ-STUDIO-04 | source/component/loop 字段 | 正确投影结构树与 topology，loop 不串行造假 | P0 |
| OJ-STUDIO-05 | status=interrupted/start/running | 不进成功/失败与终态时长，状态单独可见 | P1 |
| OJ-STUDIO-06 | reader 重启与重复窗口 | 游标幂等，无重复 span/metric/fact | P1 |

## 十二、安全与内容治理（OJ-SEC）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-SEC-01 | 4 类 PII × 6 工具同义键 | 24 组注入全掩码，缺一即失败 | P0 |
| OJ-SEC-02 | 62 个 openjiuwen 键归档校验 | 每键唯一落掩码/丢弃/保留；未归档启动失败 | P0 |
| OJ-SEC-03 | 无权用户跨 systemKey 查询五类 API | 全部拒绝；UI 隐藏与后端授权一致 | P0 |
| OJ-SEC-04 | 扫描配置/日志/证据产物 | 无真实 key/凭据/内网地址明文 | P0 |
| OJ-SEC-05 | 普通正文、订单号、时间戳 | 原文保留，未过度脱敏 | P1 |
| OJ-SEC-06 | Java regex 规则生成 Collector 配置 | RE2 不含 lookaround，validate 成功且 canary 一致 | P1 |

## 十三、AI 洞察（OJ-INSIGHT）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-INSIGHT-01 | 指标 WAITING_SOURCE/样本不足 | 不生成业务结论，显示 evidence gap | P0 |
| OJ-INSIGHT-02 | 合格 snapshot 运行规则 | finding 含 metric ID/窗口/样本/来源/规则版本 | P0 |
| OJ-INSIGHT-03 | LLM 不可用/JSON 非法 | 降级规则结果，主链成功且记录原因 | P0 |
| OJ-INSIGHT-04 | 注入秘密到原始证据 | LLM payload 白名单中无秘密/原文 PII | P0 |
| OJ-INSIGHT-05 | trajectory/context 证据关联 | 结论引用稳定 fact ref，不复制大段原文 | P1 |
| OJ-INSIGHT-06 | 洞察请求执行期间监测写操作 | 对业务配置/交易/Agent 0 次写入 | P1 |

## 十四、端到端与回归（OJ-E2E）

1008沿用OJ-E2E-01/06/08及B1-L8子检查、不加ID：手工入口真实/obs三元组深链、四角色持久账号重启后登录/登出；原Swarm正常回合必须源2=facts2、丢ACK真实重试去重、正文/实际model/缺数正确，Replay实际dialog可见。五页面要等真实查询及实际内容，不以加载骨架/路由可见通过；指标页须实际96/96取数完成。七Tab真实UI快照的snapshotId/window/appliedSystems一致；聚合页按同系统/窗口/目录来源，不要求每页有sid。保留Tab点击失败，最终采用可见左侧位置连续3轮复验；不签窄屏全交互、撤权竞态、异常状态/部分Trace降级或目录双跑。逐ID签收以报告和账本为准。

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-E2E-01 | Python 高码完成一条业务流 | 五页面可从 session→trace→log→metric 往返关联 | P0 |
| OJ-E2E-02 | Java develop 完成等价业务流 | 同上，页面无需 Java 专用分支 | P0 |
| OJ-E2E-03 | finance 转账/交易完成 | 以 terminal receipt/SSE 为成功，观测证据一致 | P0 |
| OJ-E2E-04 | 同时运行旧手机银行与 OpenJiuwen | 旧大屏/回放/链路/日志无退化且零串数 | P0 |
| OJ-E2E-05 | 访问一期 Studio 能力 | 全部按合同显示 NOT_IMPLEMENTED/WAITING_SOURCE，原因准确 | P1 |
| OJ-E2E-06 | 浏览器窄屏/深链/返回路径 | 无横向溢出，筛选与返回来源保持，URL 含 system 身份 | P1 |
| OJ-E2E-07 | 合成 OpenJiuwen OTLP trace 写入本地摄入端并打开已有链路视图 | trace API 可查且语义 kind 正确；结构树/瀑布/动态路径图展示同一批 span，路径图区分已执行与未执行节点 | P0 |
| OJ-E2E-08 | 发布 lifecycle 事件并进入会话列表与回放 | 事件被接受、按复合身份查询到目标 session，回放对话框可打开；不得以 HTTP 200 推断业务成功 | P0 |

## 十五、可选第三方 Trace Sink（OJ-SINK）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-SINK-01 | external sink 全部 disabled，运行完整 trace | 零外部网络调用；本地 trace/metric/log/fact 与五页面均正常 | P0 |
| OJ-SINK-02 | 开启 local + Tempo + Langfuse fan-out，发送同一 trace | 本地只入一次；两个 sink 收到同 trace identity；ReliableFact 默认未外发 | P0 |
| OJ-SINK-03 | Tempo/Langfuse 超时、5xx、队列满与熔断 | 本地摄入/查询成功；单 sink 标 `EXTERNAL_SINK_DEGRADED`，ledger 可查 retry/backlog/drop/lastSuccess | P0 |
| OJ-SINK-04 | prompt/tool/log 属性注入四类 PII 与假 secret | fan-out 前已掩码；配置、日志、ledger、证据均无凭据明文，只保留 Secret 引用 | P0 |
| OJ-SINK-05 | 用 Langfuse v3 fixture 与当前 OTLP 属性 Profile 分别验证 session/input/output/tags | 按 profile/version 正确投影；`session.id`/`langfuse.session.id` 不互猜，未知版本停单 sink 并记 `EXTERNAL_SINK_SCHEMA_MISMATCH` | P1 |
| OJ-SINK-06 | 查看 Trace 详情 Provider 状态与外部深链 | 显示来源、最后成功、采样/保留提示；深链定位同一 trace/session，不静默合并不同 Provider 数量 | P1 |

---

## B1必测子场景附录（1003，Task1后端子场景已跑，整案未补齐；不新增正式ID）

以下检查点绑定已有OJ/T0验收项；检查点不能单独计为正式用例通过数，同ID任何必要断言未闭不得整体签收。N.5的L-8/9/10分别跟踪，不互相合并。本表是下一批可实施要求，不是执行结果。

| 检查点 | 对应既有验收域 | 步骤与预期 |
|---|---|---|
| B1-R01 | OJ-SEC、TC-SEC/TC-SYS | 冻结旧账号资格后迁移；创建零授权VIEWER→重启→仍零；撤销最后scope→重启→不补权；新登记系统不自动授旧账号；旧账户合规播种一次且迁移状态可查 |
| B1-R02 | OJ-IDENT-01、OJ-TRACE/OJ-SESSION、TC-QRY | A/B同sid及同系统P/Q，user/输入/输出/trace/token各不同；查Trace列表、详情与enrich，字段全部只来自完整授权身份；不得取最近行补全。producer报文与已登记资源来源冲突时不得借会话事实；Satisfaction低分详情亦按三元组取turn |
| B1-R03 | OJ-INSIGHT、OJ-SEC、TC-QRY | A/B同时间窗并发overview与七Tab→范围隔离且各自同snapshot；猜他域snapshotId404；refresh不清他域缓存；零scope403；撤权后旧快照不可读；cache诊断/audit timeline/recent不能泄他域 |
| B1-R03审计 | OJ-INSIGHT、OJ-SEC | insight_finding_audit范围来自服务端、actor取认证主体；伪造snapshot/finding、猜他域幂等eventId不返回他域既有行；撤权后集合审计不可见，旧unknown行不默认公开 |
| B1-R04 | OJ-METRIC、TC-QRY/TC-REG | A正常/B失败，触发REL-018 span fallback；只授A仍只取A分子/分母。history/trend与legacy入口、缓存命中均核对scope；旧表缺归属不能变全局成功值。目录WAITING不因旧fact给值，STALE/source_states保留；Token仅input证据时known input保留而output/total/cost不可用；Tool不混映射Skill，活跃可靠查询不整页撤掉 |
| B1-R05 | OJ-IDENT-01、OJ-SESSION、TC-SYS/TC-QRY | A token10/B999→A只10；agents/stats/详情缓存只归本身份；机器Bridge在仅他域已有行、双producer、重复/并发写场景不覆写他域、不500、不重复轮次；body伪造身份拒收 |
| B1-R06 | OJ-IDENT-01/02、TC-STO/TC-SYS | 真实旧库含unknown投影与可靠事实→备份→归属裁决→重建；追加新事件/二次升级后unknown不与P双留；歧义旧数据隔离并阻断，不无条件填Demo；行数/事实/投影守恒 |
| B1-R07 | OJ-IDENT-01、TC-STO/TC-SYS | 跨系统同sid、同系统双producer数据在严格探针下可启动；缺复合约束/未完成迁移/重复三元组启动失败；H2实跑与MySQL升级/方言证据分开；多身份后不恢复裸唯一键或旧二进制 |
| B1-R08 | OJ-IDENT-05/06、TC-QRY-10/TC-UI | 授权内0/1/多行与授权外同名行；302、JSON200canonicalUrl、409授权候选、404和审计符合N.7.1；候选分页无他域总数，page默认0、size默认20且上限50，序为systemKey后producer；恶意Location/URL编码无开放重定向；选择/刷新/后退身份不变 |
| B1-R09 | OJ-SESSION、OJ-LIFE、TC-STO/TC-SYS | 非Demo ReliableFact落outbox→故障重试→重启→重放：system/producer/稳定eventId不变化，不借默认列改归属；映射配置变化亦不能改历史身份 |
| B1-R10 | OJ-IDENT-03、OJ-SESSION、TC-SYS | 首尾空格、空值、冲突alias、同事件重试；事实/sequence/projection/cache使用同canonical身份；历史规范化碰撞进入隔离不直接合并 |
| B1-R11 | OJ-SEC/OJ-METRIC、TC-QRY-09/10 | 无授权列表403+审计；授权内无数据200 NO_DATA；scope授撤及受控失败审计含目标/动作/结果；逐系统QLT/derived保留归属；已有集合汇总带applied_systems/计算口径，不平均比率/分位数。旧Alert/BusinessEvent无可靠归属时显式UNAVAILABLE，不返回全局旧数据或假零 |
| B1-R12a / L-8 | OJ-E2E、TC-QRY-09/TC-UI | 原五页面及洞察消费共享系统范围、逐行归属与producer链接；全集与显式收窄、切账号/系统/撤权、缓存/晚到响应、深链刷新/返回全部留真实平台浏览器证据，三视图保留 |
| B1-R12b / L-10 | OJ-SEC、共享AUTH-E2E-003/004/010 | 绝对路径干净库，独立viewerPage完成改密；记录其me/菜单/截图及请求，直接访问禁止路由/API；按真实权限逐项断言。仅已授权配置子项保留组名属观感，未授权项可达才权限缺陷 |
| 来源闭环 / L-6e | OJ-IDENT-02、OJ-SESSION、TC-REG | 本Demo真实请求→SessionEvent producer=mobile-ai-bank-agent→outbox/ACK→平台fact→mbank-demo授权查询；已属他系统映射拒覆盖；静态常量不足以回填旧unknown |

Studio SP-A解除前置需隔离依赖锁/解析清单、有效配置及启动/DB证据，不仅检查.env文件存在；SP-G核对按轨真实物理表。SP-A..H仍独立8点且本轮未跑，轨A mode0/缺会话键不进生产，原生Studio前端仍未获本期启动授权。

## 统计与准出

| 组 | 条数 | P0 | P1 |
|---|---:|---:|---:|
| OJ-BOM | 6 | 4 | 2 |
| OJ-IDENT | 6 | 4 | 2 |
| OJ-METRIC | 6 | 4 | 2 |
| OJ-TRACE | 6 | 4 | 2 |
| OJ-TOPO | 6 | 4 | 2 |
| OJ-SESSION | 6 | 4 | 2 |
| OJ-LOG | 6 | 4 | 2 |
| OJ-PY | 6 | 4 | 2 |
| OJ-JAVA | 8 | 6 | 2 |
| OJ-LIFE | 6 | 4 | 2 |
| OJ-STUDIO | 6 | 4 | 2 |
| OJ-SEC | 6 | 4 | 2 |
| OJ-INSIGHT | 6 | 4 | 2 |
| OJ-E2E | 8 | 6 | 2 |
| OJ-SINK | 6 | 4 | 2 |
| **合计** | **94** | **64** | **30** |

一期核心准出：除 OJ-STUDIO 6 条按二期范围明确未执行、未选择 W5B 时 OJ-SINK 6 条按可选能力明确未执行外，其余当期 P0 全绿；共享 T0 当期 P0 全绿；G-BOM/G-T0/G-QUERY/G-PY/G-JAVA/G-LIFE/G-UI 通过。声明支持 external sink 时，OJ-SINK 全部纳入且 G-SINK 通过；二期追加要求 OJ-STUDIO 全绿并重跑 OJ-TOPO/OJ-SEC/OJ-E2E 受影响项。

## 附录：L8～10落地验收子检查（本期必做；Task1后端已跑，UI等未执行）

固定夹具：系统A/B，producer P/Q均可归A、R归B，同sid/turn但A tokens=10、B=999，输入/用户/trace亦不同；目录未登记U；VIEWER零/单A/双授三账号与ADMIN，强制改密完成。任何逐行断言须先确认至少一条命中；测试凭据不入库。下表绑定既有组/ID，不新增正式ID、不独立计PASS。

| 子检查 | 绑定验收 | 操作与可执行断言 | 证据/层 |
|---|---|---|---|
| B1-L8-01 当前范围 | OJ-SEC、TC-QRY-09 | 单授A me仅返回A；未登记授权不返回U；零授为空；SUPER_ADMIN为目录全集。排序稳定、集合变更revision变化；me不泄漏全目录配置 | me HTTP、scope/目录DB、投影单测 |
| B1-L8-02 批量收窄与meta | OJ-METRIC、TC-QRY-09/10 | 单授A省略systemKey仍仅A；双授选A仅A，不见B的999值；显式B越权真实403，零授403+审计。旧body可用；includeMeta=true保留applied_systems，默认旧data不破 | 批量request/response、MetricQuery谓词与DB、client单测 |
| B1-L8-03 共享五页/洞察 | OJ-E2E、OJ-INSIGHT、TC-UI/TC-QRY-09 | 总览、指标、会话、Trace、日志、洞察均先查授权全集再选A。每个请求收窄、响应范围正确；会话/Trace/log行归属可辨，集合指标不冒充单域，WAITING不填0 | 独立viewerPage网络记录与各页DOM/截图；Ra洞察链先闭 |
| B1-L8-04 状态切换及竞态 | OJ-SEC/OJ-E2E、TC-QRY-10/TC-UI | 控制A请求晚到，切B/换账号/退出后不得显示A；授权撤A后清选中行/modal/snapshot/cache/badge，显示selection-required，不自动扩大全集；零授不发业务查询且提示授权缺失 | Context取消与generation单测、浏览器延迟响应及撤权操作 |
| B1-L8-05 范围一致性 | OJ-SEC、TC-QRY-09/10 | single A收到applied B或all收到超授权集合：拒渲染、刷新me一次，仍冲突受控报错；未知范围字段停查不复用旧账号；正常空结果与无授权不同 | client/Context负例及UI证据、request ID |
| B1-L8-06 深链及三视图 | OJ-IDENT-05/06、OJ-TRACE/OJ-TOPO、TC-UI | 同sid的A/P、A/Q、B/R点击及互跳都保三元组；刷新/后退/登录返回不丢query与obs basename；旧唯一命中canonical，授权多行409候选，无权404。树/瀑布保留；有图定义才验动态路径，无定义仍WAITING_SOURCE | 原平台浏览器URL/API/截图；恶意redirect安全单测 |
| B1-L9-01 受控兼容写 | OJ-IDENT-01/02、OJ-SESSION、TC-SEC | 单授诊断账号合法canonical请求202；旧flat缺材料400且sessions/turn/fact/inbox零变更；未登记400、归属不符409、他域403并审计。body改system不能自授 | LegacyBridge服务与真实HTTP、DB前后计数/内容 |
| B1-L9-02 复合身份与守恒 | OJ-IDENT-01/02、OJ-SESSION | A/P与A/Q与B/R同sid/turn分别写，A写不覆B；查各投影/turn身份与10/999值。重投同event200 DUPLICATE，无新增turn/tokens；故障后重试、重启再投同样守恒 | 事实/inbox/投影行对账、ACK及故障/重启日志 |
| B1-L9-03 并发冲突 | OJ-SESSION/OJ-IDENT、TC-REG | 两请求同producer/event并发仅一份事实，另回200重复，不500；不同event抢同sequence一个成功一个409；失败事务回滚外确认，投影无半写 | 并发集成测试、事务/DB、HTTP结果 |
| B1-L9-04 安全域与唯一写链 | OJ-SEC/OJ-SESSION、TC-SEC/TC-REG | machine token不能调用人类POST；人类cookie无ingest token不能调用events；合法人类诊断仍需CSRF。搜索无裸upsert调用；Demo Outbox事件channel/reroute/safeProjection和回放不退化 | Security HTTP、调用清点、Demo事件回归；共享token不代签生产producer认证 |
| B1-L10-01 修脚本/主体 | OJ-SEC、共享AUTH-E2E-003/004/010 | 绝对干净库，单授VIEWER独立context完成改密；附自己me与截图，确认真实user/role。已授权展示配置可见，不要求整个管理组不存在；每个检查独立报告 | viewerPage附件、角色契约测试、组断言修订diff |
| B1-L10-02 菜单和路由 | OJ-SEC/OJ-E2E、共享AUTH-E2E-003/004 | 固定白名单允许业务页与展示配置；告警规则、设置、指标字典管理、用户/角色、安全审计禁止。逐项检查菜单；直接URL/刷新/返回均拒绝且不发敏感请求；换管理员→viewer无旧项 | 真实DOM、route HTTP/UI、请求记录；不以产品filter生成期望 |
| B1-L10-03 API与零写 | OJ-SEC、共享AUTH-E2E-004 | 单授VIEWER直调未授权读/写API真实403，拒绝审计可归因、DB前后不变；允许展示配置读正常而写禁止；匿名401、管理员正例正常，CSRF仍有效 | HTTP/CSRF/审计/DB证据；零scope403不替代功能权限 |
| B1-L10-04 主体失效回归 | OJ-SEC、共享AUTH-E2E-010 | 新库/已有库角色定义一致；退出/换账号/角色撤销后旧会话与旧响应不可继续展示或写入。若实缺陷按72 N.10.3修相应层，同批复跑；仅脚本错也须真实重跑 | AUTH回归、AuthContext组件、viewerPage请求/截图 |

关闭规则：L8的01～06、L9的01～04、L10的01～04全闭且联合Ra/Rb门通过才允许相应整案签收；三者均不是直接延期项。浏览器与真实HTTP未执行时记NOT_RUN/BLOCKED及具体原因，不写PASS。正式ID94、共享T0135、SP8仍独立，以上子检查数量不加进正式统计。

第一包同ID补充断言：R01已COMPLETED后不再读账号表；R02补自身span token与缺producer时不借同sid大值；R04单边token趋势不冒充total、仅token证据不造调用/耗时、Tool UNSET不算成功、原业务过滤与新增scope共同落实。补充结果统一见第一包收口报告，不把多轮重叠定向次数相加或提升整案PASS。

R11/入口台账补充：AlertRule不是全纯配置；给四个运行态字段差异值，规则list/get/create/update响应均保留配置而不泄currentValue/lastEvaluatedAt/breachStartedAt，dataSourceStatus及reason显式不可用。调用后原实体/DB四字段不变，不能靠清数据库止泄漏；PromptVersion只含配置无业务统计的分类要给证据。

R02/Trace兼容补充：分别用无HTTP单L0、SERVER→L0夹具，非Graph结构投影不重复同一root；自身user/IO/input4/output3和列表总7仍正确，A/Q或B/P同sid的99不能借用。保留原父级/last-L0及三视图，不用换成HTTP夹具掩盖无HTTP真实缺陷。本包是最小重复追加修复，非树/图重构，不新增ID。

## 第一包独立审核补充子检查（同ID，不计新正式用例）

| 绑定整改/验收 | 必须复现的输入 | 断言与证据 |
|---|---|---|
| B1-R04/R11、OJ-METRIC | 实际SQL同窗A鲜/B旧、B无points、目录WAITING且有旧fact | 每个授权system状态完整，A不能洗白B；MetricQueryResult、Token/Agent及history/trend元数据均保状态；WAITING不消费事实。不能只测mock/helper |
| B1-R04/R11、OJ-METRIC | 空日、只有未评价session日及一个已评价日 | 满意度trend按有效评价分母；前两者rate=null且样本/状态可辨，真实评价正例不退化 |
| B1-R02、OJ-TRACE/OJ-IDENT | producer已登记但resource缺失、未登记或冲突；可信同源正例 | 不借session/turn；保自身span IO/token与原树；无HTTP单L0及SERVER→L0均4+3=7，不借同sid99 |
| B1-R02、OJ-SEC/OJ-TRACE | 首次返回授权A span，拟第二次返回新增B同traceId span | 详情复用授权快照，不第二次global SELECT，不泄B user/IO；用真实服务路径守卫，勿只mock输出 |

以上对应独立审核发现T1-F1～F4；执行状态由第一包报告与独立审核复核给出，未执行时不能按旧789回归签收。

同F1 Round2子检查：governed percent全非法→各系统NO_DATA而无假FRESH；部分非法→保其他系统状态、含有效旧点且最新非法的系统STALE；空结果归一化→授权系统映射完整且按真实状态更新。核主query/batch及真实SQL，不仅私有helper；不增正式ID，不以Round1的798全绿替代复验。

归一化另核完整map中的空FRESH→NO_DATA而原WAITING_*、STALE、NO_DATA保留，总状态采用已有strongest；无map旧合同不变。防止只保keys却把等待来源洗成NO_DATA。

Task1后端签收结果：本附录四项及F1尾端守卫均经有效RED→GREEN，最后35定向/805无排除full/真实HTTP和两轮限定复审Approved。L8-01 me后端、L8-02 batch后端及R01/R02/R04/R11相应子检查已完成，客户端includeMeta、共享Context/页面、Bridge/身份迁移/洞察及L10三层浏览器仍由后续包补测。完整正式ID不因这些子检查升级PASS，命令及证据见第一包收口报告。

## 附录：上游变更子检查（1003；不新增正式 ID）

承接《jiuwen七仓变更影响分析 1003.md》评审裁决（`00` R-51～R-53、`71 v2.4 §13` 第16号决策、`72 v1.20` OJD-52～55；测试方案 §12）。以下子检查附在既有用例证据包里，**不新增/不改 94/135/SP8 正式 ID 与基数**；任何子检查未通过不得整案 PASS。

| 子检查 | 绑定正式 ID | 操作与断言 | 证据/层 |
|---|---|---|---|
| 1003-JAVA-07a | OJ-JAVA-07 | 判据引用钉 `origin/930@308d7bbf` 实测（`OtelRail.java` 实例字段 `private TraceAgentSpan rootSpan`；OJD-52 显式挂账）。并发 ≥2 sibling、各 trace root 父子链互不交叉；禁止串行执行冒充；启用该单例须标记已知缺陷并给规避配置 | 并发集成 + 真实 HTTP；引用 `git show origin/930` 证据 |
| 1003-PY-PLANB | OJ-PY-01、OJ-PY-04 | 方案 B 探针：上游 dev-stable 官方 `openjiuwen/extensions/observability/otlp_codec.py`（`encode_span_to_otlp_json:53`）JSON 直发我方 `/v1/traces`，ingest/查询可读到即记探针证据；认证、部分失败、重试、三信号一致性未端到端证实前**不得切换默认**（方案 A 仍为默认） | 合成 fixture + L2/L3；探针结论不代签 OJ-PY 整案 |
| 1003-BOM-DRIFT | OJ-BOM-01、OJ-BOM-05 | BOM 生成器修复后：每次运行含 `ls-remote` 远端 tip，漂移输出 `DRIFTED`；SDK 判版双处（`pyproject.toml`=0.1.16 + 远端 tag=v0.1.19 同时记录并标注来源）；`agent-core-java@dev-jiuwen` 报出版本与交付基线 `.16/930` 披露一致 | L0；工具修复属 OJD-54，随 B1 后续包实施，修复前记 `BLOCKED_TOOL` |
| 1003-SP-BASE | SP-A～SP-H（检查点） | 一期探针基线仍钉 `agent-studio@develop@ba3826e`；BOM 增记 `studio-2.0-1030@c78f5e7b` 状态行（零 `trace_summary`、目录重构、原生 OTel；只跟踪不施工，触发重估条件见 OJD-53）；`00` R-42 分轨读法判据仅适用 0.1.x 低码线 | L7；探针独立记录，不代签 OJ-STUDIO |

基线注：Java 交付基线维持 `.1.3/.16/930`（`71 §13` 第14号决策不动）；四元组刷新值见 `00` R-52④。本附录与 B1 附录同样遵循"先建失败测试再修复"与证据分级，不得以文档登记代替执行。此处用章节与决策序号引用，避免账本工具把设计决策误识别为新增正式用例。

## 1004原生对账子检查（不增正式ID）

1005异常子用例：同turn取消后完成/失败/等待/开始保持cancelled，冲突输出/tokens/duration不投影，原事实全保留；无turn取消推进active水位/时间但不改completed sibling；低sequence迟到按原序，重建稳定；不同turn新轮正常完成。原UI失败/停止/sample0/自有进程重启逐项核source集合、15字段/system、ACK去重、DB/API/原Replay终态和缺数，不由原正常1/1代签。对应native-exception-design E1–E5，未执行场景仍NOT_RUN。

E4子检查：原UI实际两事实、开始未ACK；旧PID/StartTime核对、实际退出、新PID同workspace重启、原source body/ID/producer/sequence不变、SENT和平台duplicate200、facts2/turn1/session1；原UI重连/Replay原内容。代理扣/释ACK先反例；第三次失败仍假完成须先回调诊断，不以73定向签原UI。

终态新增子检查：SDK answer结构化error且exception为空写FAILED，正常answer含error文字仍COMPLETED，模型失败重试后answer仍COMPLETED，取消加结构化error仍CANCELLED；真实结果归一/lifecycle和SQLite两事实同turn序列1/2。原UI500初轮假完成证据保留、最小本地Rail整改后另独立库复验，不计新增正式ID。

第二通道补测：typed及dict controller_output/task_failed归一error/实际文本；真实DeepAgent.stream外层AFTER_INVOKE须获取该结果，原chunk保持；普通tool_result错误或controller进度不归一失败，之后真实answer仍完成。原UI第二次假完成证据保留，不以第一通道27/27代签。

1005回放语义子用例（沿用OJ-SESSION/OJ-TRACE/OJ-E2E）：缺tokens/duration_ms从事实、投影到DTO/normalizer保持NULL；明确0在header/AI回复仍可见；缺任何turn的tokens时总量NULL；aggregate不当input/output拆分；指定turn取消只关其轮，session级取消关闭此前active轮但保completed/failed。真实模型response优先request、事件数组不丢字段；foreign L0不当model/TTFT、模型起始差不当first-token；原生缺可靠总量不从span999填补。Trace数组携带7输入/3输出保留且旧新alias不双算，全0与全无不同。原UI同回合新增缺数/模型显示断言，完整94/135/SP8不增号。

1005追加子判据（沿用OJ-PY/OJ-LIFE/OJ-E2E）：SDK真实外层lifecycle中内层模型失败后恢复不写FAILED，最终传播失败恰好一次FAILED，取消优先且CANCELLED，同开始turn与sequence；显式projection/真实query-result的四类PII在源SQLite不见明文、正常业务文句仍在、截断边界密钥不露前缀；重启改配置不改变已持久body及Idempotency-Key。正常原UI要实际看到投影正文，未实跑原UI取消/采样0/进程重启继续NOT_RUN，不能把以上单测算作整案PASS。

关库竞态追加：真实worker进入阻塞传输后close有界返回；释放传输后ACK仍落SENT且无后台异常，随后连接释放。普通文句、邮箱、13位毫秒时间与19位订单号保留，防止掩码过度删除正文。上述反例与回归记录在1005源合同报告，不新增正式ID。

新版root追加：真实core registry分别注册两个session，跨任务调用真实Rail和SQLite，两个源事件对各自root trace守恒；解绑owner后迟到回调不得借仅剩外国root。原UI检查实际model span的chat/model属性经摄入成为GEN_AI并进入瀑布，而非靠span名称推断。SDK产物须留实际导入路径及commit/hash，同版本也核兼容API；失败原始轮次不得覆盖。

run3反例追加：OTLP存储JSON同时有字符串模型语义、数值、布尔、NULL、对象/otel.events数组，查询必须保留各键、身份trim与数组JSON文本，模型仍GEN_AI进入瀑布；只有事件不能猜模型，坏JSON保持不可用。Rail不得以进程默认MODEL_NAME覆盖已有实际request.model，不查latest-name。仍附原OJ/Trace子证据，不新增正式ID。

异步收敛判据：本原UI夹具没有外部未观测parent，45秒内须同时达到实际chat语义存在、树中全部非空parent ID可在同trace span集合找到，再保存最终Trace并验证业务瀑布。Gateway/AgentServer独立批次，中间5条/最终7条各留事实，不拿中间快照计最终数量；有外部parent的一般生产Trace另判，不套用本夹具闭链条件。

1005执行子证据：run6 1/1 exit0，最终7 span/业务瀑布4/模型1/日志2，源事实2/turn1守恒，精选13件及五张原页面已核。源adapter24/24、runner4/4、后端917/917及175 XML；正式ID与整案判定不变。追加待测子判据：缺token/耗时必须nullable而非0，有值0仍保留；无来源模式不得显示确定性规则；SESSION_CANCELLED关闭对应turn但不误关其他turn；含otel.events数组时已有token解析不丢。以上先反例后修，原UI异常/重启/sample0独立验收。

1005子判据补正：有turn_id的取消只关指定轮；无turn_id的session取消关闭此前active轮且保留完成/失败，不把原“其他轮不关”机械用于会话级取消。tokenSource分别验TURN_PROJECTION/SESSION_PROJECTION/TRACE_TELEMETRY/WAITING_SOURCE；Demo同traceId的foreign system span不得进入本行遥测补量。canonical tokens/totalDurationMs为NULL但legacy summary为0/0ms时，header/footer均应缺数；仅summary有已知值的旧载荷保持兼容，metadata不丢。真实原UI正常链追加tokenSource=WAITING_SOURCE、模型native-local-model及不展示伪规则模式。最终回放专项后端936/936、前端828/828/build、原Swarm UI run2=20261005-140144-9c2f86da正常链1/1均exit0；13件证据见jiuwen-replay-semantics-20261005。这些是原正式ID的部分子判据证据，完整94/135/SP8状态不自动PASS；原UI失败/取消/进程重启/sample0与终态冲突矩阵尚未执行。UI任务/事件区间/Trace E2E分定义，不要求数值相等。

同ID时间窗子判据：无from/to的token-cost trend、breakdown、detail均使用恰好24小时区间；只传历史to时from恰为to减86400秒，input/output共用同一窗口；显式86401秒仍由真实目录拒绝且不查询facts。无scope仍拒绝、授权数据10不混他域900，沿用真实HTTP原断言，不把时间修正当权限放宽。

1. 预热Agent先启用Rail，原UI新会话完成回合后必须存在其source事件，不得以预热事件代签；另一Agent绑定时仍注册一次，回绑旧Agent不重复，await中切换目标不误记状态。
2. 原UI实际chat.final session对应outbox两事件，event_id集合与平台facts相同，全部15字段与可信system戳相符；start/complete同turn、sequence递增，事实2、session1、turn1，nullable字段不猜。
3. 真实consumer202后代理丢ACK回503；源端同event重试获duplicate200，attempt增加且SENT，事实/投影不增。不得用mock成功consumer或人工向ingest补写替代。
4. 同trace真实存在非空且父子有效，API归属及原Replay三元组、树/瀑布可见；无graph definition仍“无图定义”；原session日志API/UI可查，不注入合成日志补洞。
5. safe_projection为空明确缺正文；本机确定性模型、本机Collector、无交易请求不签业务receipt、生产身份或客户G-OTEL-1。缺项记录真实FAIL/BLOCKED，不削弱断言。

1004实跑补充：sink缺session/空白身份在事件和序列落库前拒绝；新增真实生命周期日志必须来自该持久事件、带真实span context，telemetry关闭不发、日志失败不阻断事实、重试不重复日志。native runner在任意source登记前核JDBC严格属于当次独立库。对应局部7/2及原生正常纵切片1/1结果见本轮对账报告；原树9/业务瀑布2不构成数量缺陷（HTTP/OTHER按现行合同过滤），root/model缺kind、projection空与缺数UI仍OPEN，不提升正式整案PASS。
# 1005 SP同ID补检查（不增正式用例基数）

- SP-A：手动环境按固定lock检查SDK0.1.10、pytest/真实import路径；旧env复用与fresh sync exit分记。
- SP-B：IF条件两侧及HTTP URL typed-ref随ID重写，常量JSON里的ref形态不改，严格导入后读实际canvas/边。
- SP-C：timeout=1s须实际传播到SDK秒字段，慢响应2s触发错误；503不能包装成功；summary保真实错误码和原因。
- SP-D/E：真实双分支请求分别review/balance；details start/finish不是两个调用；虚拟父和NULL child不得靠时间顺序猜图。
- SP-F/G/H原判据不豁免；evaluation真实DB关联、物理四表、资源/断连/错误输出未执行不签。

2026-10-06 SP-F实测补充（历史，完整SP状态被1007补注替代）：run18使用合法PatternType.ROUTING=0，评测结果passed=1/1、success_rate=1.0、task_pass_rate=1.0、score=1.0；数据库结果trace_id唯一命中一条status=finish的源workflow_execution。局部回归为本仓31/31、PatternValidator21/21、Native Converter17/17，见Studio轨A完整依赖与原生后端复验报告-1006及其tmp/test日志。当时完整SP仍OPEN，不把此旧补注当当前结论。

# 2026-10-07 同ID子检查与实际状态

- SP-A：实采自有进程树RSS；run19为205次/0错误/363003904字节，run22为271次/0错误/371785728字节，run23有1次错误分别记录；最终owned_process_stopped=true。SQLite读库连接必须关闭，不能仅结束事务。
- SP-G：agent/workflow分别取实际四表column metadata，包含方言/列名/类型/nullable/default/主键顺序；run19/run22/run23两轨hash逐位相同，变更一个轨表只改变该轨hash。
- SP-H：执行中断连前确认fixture收到请求、客户端读得字节>0；无terminal、不伪finish、后端存活。重跑独立trace/源行，缺token和坏token401且源行数不增；不写死必须零审计行。当前8/8 BACKEND_PROBE_PASS只签后端轨A，不签生产门。
- 手工交付附属子检查：status无状态不启动，保护端口拒启，越界StatePath拒绝，隔离pointer禁止启动第二栈；冲突PID不杀且保记录，多PID先全量核验不部分停；真自有进程可停，已退出PID安全退休不删日志。测试不借用真实manual-current，不新增正式ID。本轮17/17不代替新真栈/原UI/持久登录验收，见72 N.16和1007报告。
# 1012子断言补充（不增94/135）

AXIS-1/2：有效E2E不可用时不把几何fallback显示为1ms轴或比例条/相对首响线，保原span/结构/选择及Inspector。AXIS-3：合法零轴全0，不变1ms；AXIS-4：可信正值刻度/条保持。TC-SKEW-05原保留Trace真实页复验。R13撤权观察器精确排除纯UP的/traces/health，列表/对象/聚合仍全部计入禁止读取，并完整六页重跑。
# 1013 LOCAL46执行注记

原ID/判据不变；按local46-1013逐案矩阵合批。新增Local46HttpAcceptanceTest为真实Redis/HTTP/SQL切片，首轮身份掩码为有效RED；清单变量及求值窗口为夹具修正。切片首绿不代表原生五页、上下文生命周期、生产Studio、外部依赖或整46签收。

# 1015旧Spring原生接续（沿用TC-REG-03/OJ-E2E，不增正式编号）

1. 使用隔离副本及原手机UI，真实模型请求产生新session/turn；请求不经Playwright route伪造，列表Trace及详情必须以本轮sessionId+system精确绑定，核HTTP/SSE业务完成、`RAG:retrieve`/`RAG:rerank`以及真实graph.definition节点/边和同一graphRunId的显式GRAPH_NODE执行事实。禁止从Span时间顺序补业务边。
2. 源outbox必须记录该新eventId为SENT；停根服务后只读对账源`session_outbox`与平台`session_event_inbox`/`session_fact_events`的eventId集合和同system/producer/session/turn身份，Replay turn.traceId须等于本轮Trace。未设置`OBS_INGEST_TOKEN`、错误Bearer返回401并继续判永久失败；真实HTTP重定向不向目标转发Authorization。保留已存在的401/DEAD记录，不手工重投或修改。`e2e-spring-native-coexistence.spec.mjs`的在线探针仅作诊断；新增`spring-native-poststop-reconciliation.mjs`可在原生UI run结束并经PID/path/start确认停机后重新读取owned SQLite与H2，对该样本真实执行停根后SELECT对账。当前既有run一条source SENT、Inbox PROCESSED、Fact COMPLETED且身份/Trace匹配，仅闭合该session子条件；不代表本轮重跑UI或Provider，也不单独签TC-REG-03。H2 AUTO_SERVER不支持ACCESS_MODE_DATA=r，复核仅使用固定表列、限定身份的SELECT及IFEXISTS，不声称连接级只读。工具URL选项须符合白名单：AUTO_SERVER=TRUE、IFEXISTS=TRUE为必需，MODE=MYSQL与DATABASE_TO_LOWER=TRUE可选；INIT及其他连接选项拒绝。phase、状态、summary、SQLite、H2数据库文件及结果输出的规范真实路径必须留在owned tmp/test，覆盖junction与symlink逃逸。
3. 同一业务session后，保存真实RUN-006、RUN-007、QLT-011 batch response的HTTP状态/meta/sourceUpdatedAt/点数/非敏感tags/时间和值；`applied_systems`必须含本轮system、事实更新时间不早于本轮业务请求。按本轮observed_at从平台持久`metric_fact`并结合Collector成功导出证据核对目录ID、system、来源维度和样本。允许有界轮询；无真实点必须失败/WAITING，不造metric_fact、不把value或count强转成成功。
4. REL-018需同一真实provider链路一条成功与一条可归因模型失败，并分别从源信号、原始指标摄入、metric_fact/API/UI对账；`llm.call.*`仅以隐藏内部ID持久化并按system独立query，不能出现在公开目录/API。确认OTLP Sum monotonic Counter形状、profile mapping version provenance、model/error_type标签投影、重试幂等及Delta/Cumulative(reset)值；额外PII属性不得进入tags。若只有Span没有raw counter事实，REL-018必须NO_DATA/WAITING，不得Span回退。controller强制错误或手写metric只作为独立合同探针，不能签原生REL-018。
5. 原图判据读取该轮真正发布的graph.definition与显式执行事实，分别检查实际节点/边及未执行节点；若未发布定义，诚实标无定义。金融receipt仅由可信服务端交易结果生成；MockBankingService、Agent terminal和浏览器ACCEPTED皆非receipt，受保护写入口继续拒绝伪造事件。
6. 以上前置完成后集中执行原18文件/102用例，保留每条失败和skip。只在原案所有断言全绿后更新TC-REG-03，不能凭局部浏览器、单测或83/4/15子批诊断签收。

# 1015 Java原案请求级Rail与可靠性子检查（不新增正式ID）

同sid双任务需在模型依赖放行前同时working且wire计数2；取消A时B保持working，终态分别CANCELLED/COMPLETED。可靠event、turn与distinct trace逐一对应，各Trace只有所属HTTP父链和GEN_AI；两任务日志按turn各2条，与源、持久库、API一致。Rail回调须拒绝同sid不同请求标识及缺失标识，派生session也必须带同一请求标识；来源只能是可信ServeRequest Span，客户端metadata不得覆盖。无载体保缺源。跨sid非流式、原Demo UI/HTTP/SSE及终态已落盘ACK丢失的真实硬终止/同SQLite重启同时合批验证，具体步骤及结果见`jiuwen-java-reliability-isolated-20261015.md`。
# 1015 hosted Java 增量反例（不新增正式ID）

1016补测结果见jiuwen-java-hosted-isolation-20261016；默认八案8/8与hosted两案补跑2/2不混称同次全绿。hosted原Task与独立turn按该请求已知Trace逐条关联，不能断言turnId等于taskId；未执行的同实例原生/DeepAgent委托仍另门。正式164/41/24不变。

OJ-JAVA-07补强：桥被同sid请求覆盖及ambient foreign Span时，query/stream导出chain仍属于可信请求；hosted缺失/invalid载体不借桥；非hosted无HTTP载体保持独立root；request-context快照开关关闭仍需独立Session请求标识，客户端metadata不能覆盖；取消返回后的所属AFTER_INVOKE关闭chain且仅注销一次。原生示例按实例选路核真实HTTP/SSE、源Outbox/平台Fact/Trace/Replay与清理，默认原Demo UI另记，不互代。正式判定及总数不预改。

2026-10-16 OJ-JAVA-07补测结果：同一hosted实例、同一Agent ID、同一sid并发HTTP非流式和SSE，模型wire重叠门通过；两个可信Trace各自拥有HTTP根、chain与GEN_AI，span ID和父链不交叉。源Outbox、Inbox、Fact共6条逐字段一致，覆盖同实例两条完成事件以及另外两场景中的跨实例完成/取消；平台Replay逐Trace对应。不把跨Agent实例样本替代同实例样本、不新增正式ID，也不把turn_id等同A2A taskId。三项hosted原生E2E 3/3；正式164/41/24不变。
