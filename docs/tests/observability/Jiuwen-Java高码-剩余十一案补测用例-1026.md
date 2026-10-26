# Jiuwen Java高码剩余十一案补测用例（1026）

> 1027现行入口：正式94已为84/3/6/1，原16闭7余9。后续按《Jiuwen-Java高码-剩余九案-分包实施计划-1027》及79剩余九案详设、65项N9测试执行；本文82/4/7/1与剩11段落为历史，已证据不重做。

**现行接续：以本件§13及《七轮取消出口与恢复复审》为准；Ext失败传播原生正证据保留，取消先核真实wire输出，禁止无证A2A入口初始化/重冻结。**

**十二轮复审新增R26-T01..12见§9。旧取消“未伪造”不是整腿PASS，旧无presentation样本不是capture-on plain-body负控，正式94状态未改。**

本表是正式94行的补测清单，不新增正式分母。现行状态82 PASS/4 FAIL/7 NOT_RUN/1 SKIP。入口为1026接力计划，原判据以00和1014正式用例现行补正为准。子项绿色不能自动签整行。

## 1. 通用准备与证据

从已提交树及私有仓冻结当前角色制品，记录manifest/实际进程/源SHA。只使用已核的自有历史H2副本、真实本轮Outbox及自有Redis；保共享库和原账号/授权。模型按已批准清单预检，同一对照不混模型，额度失败保留。每个原生输入记录sid/turnId/eventId/traceId/producer/系统及采样率，不从客户端metadata取可信身份。

原生案必须打开原手机UI；服务端HTTP可作负控但不能替代UI腿。每案保存输入、期望、实际、SQL/API/DOM/Span/日志和退出码；成功/失败都保留。文件库重开/进程重启必须是真停启，不能只同Context读回。Vite本地路由不带生产/obs前缀，使用服务器canonicalUrl时按部署mount处理。

## 2. M1业务失败与基础纵链

| 子项 | 正式映射 | 准备及操作 | 必须断言 | 当前证据/待做 |
|---|---|---|---|---|
| BR-01 | SCT-03 | 新六包、原UI真实余额 | 原始COMPLETED、TOOL_STATUS、DEMO与余额同显；唯一根Outbox SENT，Inbox/Fact/API/Replay同操作及attempt，无账号receipt | 旧包原生成功已到API/Replay；新A1包及SQL逐行对账待补 |
| BR-02 | SCT-04、EVT-06 | 先登记并发现真实余额叶子，再停进程；原UI查询 | ERROR/outcome=error/真实REMOTE_UNAVAILABLE；Task/根TURN_FAILED、REMOTE_ERROR_CODE；无COMPLETE、无假零/成功回执、叶子零执行 | 旧包失败已复现；200fd14定向修好，原生复跑未做 |
| BR-03 | SCT-04、EVT-06 | 同BR02，query与stream两公开腿 | 原码不被友好话术改写，原根回执一次；HTTP/Task仲裁和可靠状态一致 | 当前HTTP夹具只有query停机；必须补stream再执行 |
| BR-04 | SCT-04 | 同一operation先失败再真实重试成功；另一个operation失败 | 同操作最高attempt可恢复，另一成功不掩失败；迟到/重复不增attempt和事实 | 保留现有组件负控，补对应原生数据对账 |
| BR-05 | 安全/兼容影响面 | 坏MAC、缺扩展、未知字段/超限、同ID异内容 | 受控WAITING_SOURCE或隔离；不从话术推码；409不改原Fact；UNKNOWN零新增 | 原组件基础保留，生产配置影响面复测 |
| BR-06 | SCT-04 | required/optional工具与未知工具负控 | optional失败不杀根；a2a_delegate只认REMOTE_ERROR_CODE，TOOL_CODE假冒不采；无本地成功binding/receipt | 200fd14 policy用例通过，生产原生待验 |
| BR-07 | 可靠性影响面 | ACK丢失/重投、冻结后崩溃、结算后删shadow前崩溃 | 同冻结envelope/eventId/sequence，appendOnce；不得重跑已执行工具或多次结算 | 复用T12测试，不另造Outbox；按新影响面有界补跑 |
| BR-08 | 装配准入 | 开关关闭/开启、两实例、弱/缺key、Primary冲突、非法sender布尔 | 关闭旧行为；开启必须原生产组件签名；歧义/非法配置启动失败，无密钥泄漏 | Runtime61定向及844 fresh已过；实际六包装配部分已真跑 |

## 3. M2确认、取消、拒办及恢复

| 子项 | 正式映射 | 操作 | 必须断言 | 当前缺口 |
|---|---|---|---|---|
| CF-01 | SCT-06 | 原UI转账触发真实确认，再点确认/输入确认 | INTERRUPTED→新外部turn→恢复；同operationId，真实工具只执行一次，DEMO回执 | 新闭包原生未验 |
| CF-02 | SCT-05取消子项、SCT-06 | 独立会话触发确认后精确取消 | status=CANCELLED结构量、CONFIRMATION_STATUS、无资金执行；根可COMPLETED但Replay清楚标业务取消 | 不发运行时TYPE_CANCEL/SESSION_CANCELLED代业务取消 |
| CF-03 | SCT-06 | 确认等待跨输入、缺起点/时钟倒退/重启 | 实测等待非假0；无可用起点诚实缺源；CONFIRMED元信息随真实结果保留 | 不只测非空快照传输 |
| CF-04 | SCT-06及恢复影响面 | 等待后真实Redis/应用重启，受信factory恢复，再确认或取消 | 原turn冻结/Task/capture/confirmation完整，Agent恰执行一次；旧owner拒绝，新owner不串用户 | 默认fresh的条件skip不能代该门 |
| CF-05 | SCT-05 | 使用真实风控/拒办结构码；同时跑部分成功部分失败 | 不以D6取消替拒办；独立业务拒办码与分类指标真实可追溯 | 当前缺可信源，保持条件门；SCT05整行不可先签 |

## 4. M3指标与Span owner

| 子项 | 正式映射 | 操作 | 必须断言 | 缺数规则 |
|---|---|---|---|---|
| ME-01 | SCT-03 | 比选已有工具计数/耗时目录及映射 | ID/单位/owner/源/查询消费者一一可核，不造新ID/公式；模型与工具分开 | 缺源不填0，不用Span条数代Meter |
| ME-02 | EVT-10 | 原生五轮，投前基线、逐轮后窗口及原始OTLP oracle | 适配层新增同边界Span为0，LLM/Tool由唯一原生owner；精确trace/父链/次数 | 只依平台UI总数不足以证明单owner |
| ME-03 | EVT-12 | 真实模型产生gen_ai数据，Meter与原路径双跑 | 同逻辑调用唯一入库、计数/耗时/分位窗口对账；直方图与桶语义一致 | 不混缓存、累计值和单轮增量 |
| ME-04 | SCT-03 | 原余额及一次工具失败、重试、并行样本 | 工具调用数和耗时与实际执行相符，列表/详情/指标页一致；真实0是0 | TTFT来源缺失不按总耗时或起点下界升级AVAILABLE |
| ME-05 | 三案兼容 | 零采样、关新投影、不同系统/producer同sid | 可靠事件不依赖采样；查询/指标/日志不串域；非登记资源可诊断不可冒业务 | 原有权限与旧1.0受理不收紧 |

## 5. M4真实THINK与安全Replay

| 子项 | 正式映射 | 操作 | 必须断言 |
|---|---|---|---|
| TH-01 | SCT-08 | 新生产配置打开安全presentation；真实原UI多步流式 | 独立THINK与正文真实时序、首可见与总耗时分离；不是把正文/todo猜成THINK |
| TH-02 | SCT-08 | 同轮Outbox/Fact/API/Replay | 思考阶段和正文可区分，安全摘要/标志即可，不持久化完整内部推理或秘密；TTFT可得或准确缺源 |
| TH-03 | SCT-08/EVT07影响面 | 配置关态、有正文无推理钩子 | THINK=0、无伪造思考组件；默认关闭不影响旧业务 |
| TH-04 | SCT-08 | 缺TTFT属性、坏值、越界/时钟倒退、真实有效值 | 不用总耗时/起点下界冒TTFT，fieldEvidence与真实来源一致 |

## 6. M5可信交互漏斗与8080双栈

| 子项 | 正式映射 | 操作 | 必须断言 |
|---|---|---|---|
| UI-01 | SCT-14 | 真实业务生成卡片、gateway透传签名binding、原UI点击 | 实际卡/操作/服务端归属可追溯；完整点击事实按授权落库 |
| UI-02 | SCT-14 | 匿名旧埋点、伪造system_key、坏binding/过期/重投 | 旧入口202仅诊断，业务/funnel零新增；伪造不能造UNKNOWN；重投不重复计 |
| UI-03 | SCT-14 | 产卡→点击→办理→成功及缺一步两类流程 | 漏斗数与会话/业务事实差分一致；缺步显示缺源不显示0转化；撤权后不可见 |
| UI-04 | FE-11 | 原8080栈与Jiuwen栈同源固定账户/产品/风险数据 | API与真实DOM逐字段一致；差异逐项解释或整改，不能因差分脚本返回差异而签通过 |
| UI-05 | FE-11/SCT14 | 空数据、系统切换、撤权、两个system同sid | 不借其他系统补数据，卡片及请求可取消/无旧结果残留；无泄漏 |

## 7. M6升级与M7终局

| 子项 | 正式映射 | 操作 | 必须断言 |
|---|---|---|---|
| UP-01 | CAR-11 | 审过的完整兼容上游提交，扫描后整目录替换 | upstream无就地改/抽文件，无密钥/内网数据；保留源锁及前快照 |
| UP-02 | CAR-11 | 重跑阶段①和实际业务/链路 | adapter不逐文件手合，链路与行为差异逐条记录；当前消费补丁不混Workflow原Core |
| UP-03 | CAR-11 | 还原原目录/manifest/启动参数再回跑 | 数据保留，旧路径可恢复；不把历史包误标为新包 |
| FIN-01 | F | 最后源码变更后必要full fresh、真实外部门 | 实际退出、新XML、失败和skip完整；需Redis的恢复案启门真跑；无重复无理由大回归 |
| FIN-02 | F | 主机无休眠/暂停的冷端与首屏窗口 | 记录主机状态/缓存/样本/预算，污染样本不签性能；不改TTL或预取掩盖 |
| FIN-03 | F | 从最终提交做独立整包审核 | 源/制品/运行进程一致，审生产接线和安全；所有P0/P1修复有失败先证及回归 |
| FIN-04 | F | 按交付手册从停态启服务/登录/验收/回退 | 新人可复跑；明确端点、私有凭据来源、保库、哪些可验/仍条件门；逐案账本复算94 |

## 8. 交接时已执行与未执行

正式五图已签，不重复列入待办。BR08组件已证；BR01旧包原生成功子链已证，尚不关闭SCT03。BR02旧包原生FAIL；BR03的query HTTP及BR06定向在200fd14已7/7，stream与新包原生未跑。其他表项继承旧基础但本轮不增签。具体日志和服务停态见1026实跑报告。


## 9. 十二轮复审专项补测（不新增94分母）

| 子项 | 针对问题 | 输入/步骤 | 可验证断言 |
|---|---|---|---|
| R26-T01 | gateway字段合同 | 正常结构化error含真实REMOTE_UNAVAILABLE | 恰一ERROR、无COMPLETE；业务码同源，outcomeReason在批准枚举；UI类型与运行消费相符 |
| R26-T02 | 畸形来源 | failure为字符串/数组、code为对象/null/超限、error任意文本 | 安全ERROR退化，不抛异常、不透raw detail/任意原因码、不伪造业务成功 |
| R26-T03 | 确认续接真实路径 | 两外部输入进入原pending确认，再从实际Runtime dispatch产生ConnectException；query与stream两腿 | 先RED证明失败丢失边界；修后根Task/Outbox/Fact/API/UI FAILED同码，可信操作齐，不仅Span ERROR |
| R26-T04 | 来源负控 | 普通工具Map/metadata伪造ok=false和REMOTE前缀、坏MAC、签名缺失 | 不升级为Runtime可信REMOTE_ERROR_CODE；保已有缺源/隔离语义，UNKNOWN零新增 |
| R26-T05 | capture/context传递 | 实际父请求→batch→resume→原handler→根冻结，含optional/重复/迟到 | 同受信对象/正确原轮，不用leaf业务operation替根dispatch；已冻结内容不被后到结果改写 |
| R26-T06 | 原确认取消 | 原NEGATIVE及真实RejectResult、原待确认上下文；另跑已完成后要求取消 | 前者操作CANCELLED/CONFIRMATION_STATUS且零资金工具执行；后者不造取消；不改词表/运行时取消率 |
| R26-T07 | 确认等待 | 同进程真实等待、跨输入恢复、缺起点、时钟倒退、跨进程 | 可得时真实确认耗时；其他准确缺源，null不是已测通过；不保存跨进程nanoTime或拿总耗时代替 |
| R26-T08 | 真实活动恢复 | 分别在dispatch前、已开始、已执行未ACK、已结算未删shadow停进程后恢复 | 执行次数与原Task/turn/冻结内容可证；EXECUTING/ABANDONED不自动重跑；不以新sid成功或演示单号唯一性代证 |
| R26-T09 | M4源负控 | capture开启但只发真实plain-body；关态另跑；旧turn冻结后故意晚到THINK且新turn活动 | plain-body/关态不造THINK；旧冻结不变，新轮不被污染；使用公开handler/真实观察器，勿只手工塞presentation |
| R26-T10 | M4时序与安全 | 复用原生正样本并读Outbox/Fact/API/Replay；无有效模型TTFT | 固定摘要不含原始推理，THINK/BODY单调offset来源可追；正文首字与TTFT不同源不互抄 |
| R26-T11 | EVT10 oracle | 严格解析参数、五有效sid及无效--out、源span导出与平台入库 | 无效参数必须拒绝/显式排除；逐span owner/父链/传播一致；traceCount不是spanCount，不据恒2签owner |
| R26-T12 | 冻结与准出 | 角色源锁独立，六包、A1、Runtime、ext、gateway/launcher及实际后台 | 当前源提交齐，内外SHA/实际进程一致；target改写/旧harness代源锁/缺退出码均不准签 |

本次纯函数只读探针已实际复现R26-T02异常与T01枚举不匹配，不是生产修复。R26-T03需真实确认续接框架通路，旧无确认HTTP夹具不代替。R26-T08新sid重启仅算启动正控。M4已有原生正样本保留，剩余负控可用确定性源/公开链路，不必再消耗多轮真模或等M2全部完成。


## 10. 十三轮接续复审测试补正（细化R26，不新增94分母）

| 编号 | 层级/目标 | 操作与预期 |
|---|---|---|
| R27-T01 | 夹具阶段校验 | 首次INPUT_REQUIRED断shadow=WAITING_INPUT；此时claimCoreResume应拒绝。后续走外部确认恢复，不以改shadow/删guard准入。工具名/profile一致 |
| R27-T02 | orchestrator query | 两次公开query，第一次中断，第二次确认触发同成员第二次真实Caller调用ConnectException；断调用次数2及身份、FAILED/category/受信Context，不手工预造结果 |
| R27-T03 | orchestrator stream | 同T02走streamQuery，保持原观察器生命周期；首次INTERRUPTED，失败轮仅一个error终态，无完成 |
| R27-T04 | 真实Handler整链 | 用真实ExtHandler/原IntentRoutingRail/SDK+模型桩重放T02/03；断失败在根冻结前进入受信Context，单根结算；mock Handler绿不代该项 |
| R27-T05 | HTTP与原生故障腿 | 叶子INPUT_REQUIRED→原pending确认投递时确定性断传输；最终新冻结原手机UI ERROR/真实码、无COMPLETE，Outbox/Fact/API逐身份对账 |
| R27-T06 | 安全与回归 | 无capture/关profile/optional required差异、假Map/缺扩展/坏MAC、重复与迟到；不扩大验真权限、不重复操作，不改变旧合同 |
| R27-T07 | reset独立必要性 | 断restore新batch.isResolved=false且completion未完成；若主张同对象重注册，先复现真实调用及旧callback隔离。无证则不把reset列已修，单提交撤除 |
| R27-T08 | catch独立必要性 | 可控store在结算/持久点失败，逐步比原/改后可信投影、shadow、单Outbox，保T12；没有必需场景则单独撤去防御补丁 |
| R27-T09 | 原确认取消 | 原pending经公开输入精确取消，原rail REJECTED，零资金执行，真实业务CANCELLED/CONFIRMATION_STATUS；完成后取消不产新取消，不冒风险拒办 |
| R27-T10 | 等待与恢复 | 确认等待有起点才计、跨进程不比nanoTime；缺起点保持缺源。执行前/执行中/已执行未ACK故障分别取计数与Task/轮身份；不重放不明副作用 |
| R27-T11 | 双turn真实观察链 | A冻结/B活动，保留A observer注入迟到THINK/BODY；A规范JSON/Outbox逐字不变，B无A事件；B真THINK正常。不能只断segment个数 |
| R27-T12 | plain-body与安全 | capture-on经公开handler只body，无THINK；关态不造presentation。合并已存真实正样本与Replay正/缺源负控，reasoning原文零落盘，不互抄TTFT |
| R27-T13 | gateway/UI闭合 | REMOTE_PROTOCOL_ERROR、原工具真实失败码、无合法code、畸形、多终态；受控原因、安全文案，wire省略或nullable与UI类型一致；真实UI源码提交可追溯 |
| R27-T14 | 完整发布准出 | 失败先证且所有目标修复GREEN后，实际exit+新XML+相关fresh、完整角色源锁及新目录制品、实际进程一致；不能从端口OPEN或干净树预签 |

本轮实跑：T01现有用例错误地期望claim=true，实际拒绝，故仅证明夹具前置错误；不计T02/T04通过。M4仅单capture 7/7，不计T11/T12公开链已闭。运行证据见十三轮接续复审及精选audit.json。


## 11. 两阶段GREEN后的精确补测（不增94分母）

| 子项 | 操作 | 断言 |
|---|---|---|
| C28-T01 | 核当前root装配及关/开态 | 实际开关、A1依赖/imports、factory Bean及真实Handler绑定可追；true参数不代factory非空 |
| C28-T02 | 两外部输入真实Handler query | 同一pending远端续接transport失败；capture/scope/required/context/failureCandidate在冻结前可证，根FAILED同码单Outbox |
| C28-T03 | 同T02走stream | 唯一error终态，无COMPLETE；精确Tool Span ERROR，原始Map不升受信来源 |
| C28-T04 | 同sid A冻/B活动未冻时A迟到 | A canonical/Outbox不变、B只含自己9次、turnId/seq不同；再验公开Handler路由，不以两turn都冻后注入代证 |
| C28-T05 | 原pending确认/取消/等待恢复 | 真CANCELLED/CONFIRMATION_STATUS、零资金执行、等待准确缺源或真值；完成后取消不伪造，无盲重放副作用 |
| C28-T06 | 最终角色与逐案签收 | 845/641含skip分列；必要fresh有新class/exit/XML；A1/ext/runtime/UI/gateway/backend分别锁，不以legacy源替代；EVT06/SCT04失败传播不代SCT05拒办/SCT06整案 |


## 12. Ext prepare覆盖遗漏补测（不增正式94）

| 子项 | 执行 | 必须断言 |
|---|---|---|
| C29-T01 | 真实Ext单例prepare，仅部署factory、无预置capture | Agent调用前同一受信capture已到请求；当前独立探针base真/ext假，修前RED |
| C29-T02 | managed/hosted prepare与同sid竞争 | 正常prepare有capture且token正确；忙请求不得替换或释放原owner；complete原token恰好释放 |
| C29-T03 | acquire后capture创建抛错/无factory/恢复失败 | 本次获资源必须回收；不误释放别人；无factory/坏恢复不造假或空历史capture |
| C29-T04 | 既有capture及有效快照恢复 | 不覆盖正确实例、不重复建；覆盖prepare先执行、batchMapper.restore后回灌快照的真实顺序，提前新capture不得遮住应恢复的confirmation/operation/frozen状态；实际归属由恢复合同核验 |
| C29-T05 | 生产query/stream两输入+真实Ext/工厂/原rail | 不预set capture，原pending投叶、真实transport失败进Context/candidate；生产边界根FAILED同码，当前turn单Outbox且前WAITING_USER保留 |
| C29-T06 | 新包原UI与完整关联 | 同turn/parent/batch/dispatch逐层证，错误Tool Span/Trace/Replay齐；18210及共享叶停启有源锁/时段，不以日志计数代整链 |


## 13. 取消出口/实际恢复专项（不增加94）

| 子项 | 执行 | 必须断言 |
|---|---|---|
| C30-T01 | 真实ObservedConfirmationRail精确拒绝post-state→真实codec | 修前REJECTED字段被拒RED；内部REJECTED映射业务CANCELLED后encode/decode一致，不扩白名单；空成功回执合法 |
| C30-T02 | 真实TaskTransport bind、受信请求、取消条目、四承载 | 叶正确签名→存储/query/SSE/push保留→根验签CANCELLED/CONFIRMATION_STATUS；坏binding/编码拒绝按原合同扣留，不改根授权 |
| C30-T03 | 两输入绑定/同Execution重放/异终态 | INPUT_REQUIRED与下次取消各独立Execution；同次重复返回同MAC/内容，异终态冲突拒绝，不允许重冻 |
| C30-T04 | 原pending取消完整handler链与新sid原UI | 原确认轨post-state可证、零资金执行有计数、真实wire/Task/根Context/Outbox/Fact/API/Replay同身份；root可COMPLETED、业务CANCELLED，不改运行取消率 |
| C30-T05 | 当前A2AExecutor→orchestrator→prepare→runnerSession→rail | 实际handler/capture/scope/操作及发布快照可追，不以日志缺失推null，不新增无证入口初始化 |
| C30-T06 | 真实非空BankBusinessResultCapture.snapshot，prepare先于batch恢复 | factory.restore与registry operation/attempt/confirmation/claimed/frozen/accumulator全部守恒；本地预set CANCELLED不代该门 |
| C30-T07 | factory.create异常、坏restore、重复prepare、同sid busy | 准入行为与原合同一致、无误释放/重复capture或静默伪造，错误类型如实；3个happy-path不代异常回归 |
| C30-T08 | M4公开Handler同sid双turn活动交错 | 边界18项保留；真实Handler将A/B绑定各自observer/capture，A迟到不进B，单事件不含推理原文 |
| C30-T09 | SCT04原生错误与最终角色源锁 | 精确Tool Span ERROR/父链/次数、Trace详情与Replay失败；当前源/内嵌SHA/实际进程一致，正式行逐判 |

### 13.1 施工补充用例与证据层级（1027）

- C30-T06a：真实Ext、部署Bank工厂、两次公开query和stream输入，首次真实capture快照进shadow；第二次操作身份、下一attempt、confirmation/等待、claimed/frozen及accumulator全保留。原红在operationId实际null，修后两腿均绿。
- C30-T06b：prepare后另一协调器更新或删除shadow，query/stream共四组合；必须抛BUSINESS_RESULT_CAPTURE_STALE，Agent只保留首次进入、Caller不续投。四组合先红后绿。
- C30-T06c：父Task缺失/WORKING/终态、跨context/agent、错误parent/state、缺batchId/快照均不能预取；既有capture或快照不覆盖，不恢复原输入boundary。11个Runtime守卫检查通过。
- C30-T07补：重复prepare只创建一次；restore不支持或抛错不得create空替代；create抛错按现行合同缺源降级，managed token仍仅owner可释放，busy/空/旧token不误释放。创建实际在acquire之前，不伪称acquire后创建失败场景。
- C30-T08补：公开orchestrator/真实Ext真实流块归一化、真实boundary/Outbox，同sid A冻/B流式barrier未冻，旧observer迟到delta/body不改A、B保持自己的9次，序列/turn分别唯一；plain-body仅BODY、关态无presentation。3项通过，tap是观察边界故障注入，不是远端真实ReAct异步源。
- C30-T04原生cx1026cancel1：三次真实模型输入，新叶包签名结果经原编排链到根Outbox三条全SENT；第三条AVAILABLE/CANCELLED/CONFIRMATION_STATUS，平台公开API HTTP200重读同操作。此项不代资金副作用计数、活动Task重启或Replay DOM的剩余判据。

正式94暂维持82/4/7/1；本批不以101条A1、Runtime857或Solution648计数预签任何案。详细运行、skip和冻结以本批实施报告为准。
