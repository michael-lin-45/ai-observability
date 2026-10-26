# Jiuwen Java高码剩余十一案补测用例（1026）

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
