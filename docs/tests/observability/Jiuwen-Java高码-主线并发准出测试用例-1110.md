# Jiuwen Java 高码主线并发准出测试用例（1110）

## 1127 全业务源默认采集

| 用例 | 预期 |
| --- | --- |
| 默认启动 Spring、Jiuwen 与第三系统 | 采集范围为全部来源，三类 Trace、日志、指标按实际 system 与 producer 入库、可按管理员账号独立查询 |
| 新系统首次接入及新 producer | 有效身份自动沿已有目录登记，重投和并发不重复建项；原映射冲突明确返回原因 |
| 跨系统混批 | 各条保留本源归属，普通遥测可接收，缺失业务语义字段的指标保留真实状态 |
| 会话与图入口 | 已注册第三来源按同一默认采集范围接入，正常会话、图定义与图运行可读回 |
| 显式受限配置 | 配置中列出的系统可接入，配置外系统按受限模式拒绝；切回默认模式后可接入 |
| 现役与标准启动一致 | 当前部署和重启脚本均使用全部来源默认值；已有 Spring/Jiuwen 原件仍能读回 |

## 1124 业务和可观测分阶段 E2E

| 阶段一实际手机用例 | Spring AI 对照与 Jiuwen 业务验收 |
| --- | --- |
| 余额查询 | 通过原推荐入口和需要的账户选择。核同一客户/账户、币种、可用余额、可见卡片和完整回复。 |
| 转账（MOCK） | 按 Spring AI 现有 Demo，选择收款人、填金额、一次确认，核真实执行的模拟 tool／skill／接口返回、金额币种和演示回执。账务入库、资金扣款、清算和账后对账在本用例范围外。页面操作用于触发同轮可观测链路。 |
| 理财推荐 | 使用同一目录和风险/偏好输入，核推荐入口、追问/选择、关键卡片字段和返回产品的有效性。 |
| 理财解读 | 选同一产品，核产品匹配、收益/风险等关键字段、实际使用的知识和引用，以及无匹配时的业务反馈。 |

两栈均从手机页面用真实模型配置执行，按用例记录实际 provider 调用和业务工具结果。实际确定性分支单列，缺真实模型证据的案例要报告并复验可触发该模型的业务入口。用隔离合成业务数据和本机 Demo 流水。每案留系统、候选、输入、实际结果、截图与模型证据，逐项标 PASS/FAIL/BLOCKED/NOT_RUN，比较业务体验和事实，允许模型文案自然变化。

**1126 标准入口。** 正常用例进入现有手机首页，点选下列预置项和页面接续控件。Spring AI 与 Jiuwen 使用相同入口、同一业务数据及输入。每案记录页面入口、实际选项和最终确认等必要动作，并保留截图。账户查询由 A2、模拟转账和理财推荐由 A3、产品解读由 A4 各自完成对应 E2E 和平台同轮回读，A1 汇总验收。

**浏览器运行方式。** 默认在独立后台浏览器会话操作手机 UI 与观测平台，截图直接由该会话保存。登录使用该会话的表单，避开用户的浏览器标签和系统剪贴板。确需控制桌面窗口时，先告知用户本次操作及影响。

**分层联验。** 公共 L0/L1 主路径已在 candidate2 的真实解读中接入。A2、A3 立即用同一现役候选、独立后台浏览器和新 Session，分别实跑账户查询、转账和产品筛选，按 L0、L1、L2 与同轮 Trace 记录实际路径。公共路由 FOLLOW、CANCEL、SWITCH 尚待全部实测，由各案实际命中时核验，发现差额交 A4 修复并继续不受影响路径。产品解读卡片差额及任务2采集缺口不阻塞其他场景首跑，缺少 capture 依赖的候选仅按实际业务和可证信号记录，不签完整采集验收。共享服务切换由 A1 协调。

| 场景 | 从手机 UI 发起 |
| --- | --- |
| 账户查询 | 点「查一下我的账户余额」，按页面提示选账户。 |
| 模拟转账 | 点「我想转账」，按 Spring AI 同一顺序选预置收款人，再用金额卡确认一次。Jiuwen 卡片须显示已选收款人、金额与币种，真实模型须理解当前轮输入，执行参数须与提交及当前会话一致。确认前零次工具调用，明确确认后一次 Mock 调用，并显示实际演示回执。另做定向回归覆盖普通文本只补金额、取消、错收款人或币种、模型提取不一致、重复确认及无待确认操作。逐轮绑定真实 UI、Session 与 Trace。 |
| 理财推荐 | 点「看看有什么理财产品」。首轮逐一核对两栈的真实路由、参数理解与等待补充，记录所走的边和实际模型调用。再点出现的「理财」等选项，核同轮主图、目录子图和实际串行边。分别留首轮与续轮的 UI、Session、Trace 和截图。 |
| 理财解读 | 点「基金519066怎么样？」，核两栈指向同一运行中的 RAG 和活动索引，记录实际 HIT、来源引用和同轮结果。核产品解读节点确实把本轮检索证据交给真实模型生成解读，Trace 可定位这一次调用，保留 UI 截图。 |

异常用例可从手机页面手工输入，例如「基金0000A怎么样？」、「天气怎么样？」和「转人工」。按原用例预期核分类、空结果、非银行业务或转人工等行为。历史验证如仅记录手工输入或末轮回放，按已有证据登记，补验时才签对应预置入口。

动态图核验沿用上述四案同一 Trace。理财推荐的商品目录是推荐主图中的子图。图定义验证节点与业务连线，执行证据验证本轮实际节点和边。若只回读到 Span 父子关系，页面应标为已采集调用，不能由父边或时间排序推断串行、并行和实际业务边。

双栈实际运行前后核同源：记录运行中的数据库解析路径与物理文件身份、选中的客户与产品代码，并对账实际工具结果；记录共享 RAG 服务实例、活动索引/知识版本、同一产品的检索状态及主引用。Spring 直接调用与 Jiuwen 回环调用必须指向该同一检索服务。连接失败或降级分别标记，不能凭相同内容、相同版本号或页面看起来一致来签共用。

阶段一通过后按同一组实际业务用例再跑阶段二。用四行场景与四列信号记录 Trace、Session、日志、指标的实发/接收/查询和页面可见情况，标明适用性、同请求关联、缺失的第一环和截图。现有原始采集件可直接用于定位差额。代码审查与整改后的复验继续使用同一用例集。P05 是专门的模型到浏览器逐层时序，保留原专项判据并暂缓，阶段一无需开启它。

1118 转账返回成功计数（沿 JAVA-06/JAVA-07、人工 H02 原案，定向验证 NOT_RUN）。用实际返回合同覆盖显式成功计 1、HTTP 200 且业务返回失败计 0、受理/待确认/取消/超时/缺返回均不计、同一操作重试或重投仅计 1 和跨周汇总。只有目标接口合同明确以 HTTP 状态表达执行成功时才据此计入；原始计数缺源显示未知，不能补零。观察点为 tool/Skill/接口返回及平台同操作结果、查询和页面可见值，无银行结算回执要求；其余资金写入和原生准出判据沿原案。

1118 14:03组件执行交接：13:55首结果未交；A3 latest turn已idle且final仅身份问答，两个组件输出根仍不存在，不能记组件已运行。原A3组件票de5d90未用撤回，原14:10包点释放；改由已登记A4唯一写私有测试/增量输出，A3仅在具体RED后负责生产接线修复，A2完整包后一次peer。新票f2f5ada允许同一零外部调用组件范围，14:20首实测/14:35最小包或具体失败；exporter的唯一未建A3前缀子根临时归A4，其他A3域不动，不改生产路径策略。真实运行票/CUA状态不变，formalDelta0。

1118 13:41 A3独立组件施工已安排：复用WorkflowAgentHost真实注册工具、ToolLedger、NativeEvidenceExporter及实际Jiuwen rail身份，仅补THROW/retry pair/model error/Agent cancel的必要定向用例，发现真实实现遗漏才修最小接线。注入Model只作确定性组件驱动，标TEST_ONLY，不冒真实provider或银行原生。私有固定E增量目录，不改e1a冻结候选，0网络/监听/DB/Redis/模型供应商/GUI/Root/整栈；本地编译与无Web组件JVM可连续推进。13:45入口/范围、13:55首用例、14:10最小包或具体失败缺件；A2收完整包后仅一次新接缝peer，未执行仍NOT_RUN。

判红：实际body执行未记/重复记、错invocation/ordinal/retryIndex归属、执行前取消冒body、终态未到却记成功，均按原合同失败；不能手工填rail身份把负控做绿。组件不建立新准入标签、不提升global AVAILABLE，不代真实异常源→OTLP/ACK→Fact/Query或LLM浏览器门。

1118 02:50实际CIM类型控制：已发现旧11夹具/源码检查未覆盖真实Win32_Process.CreationDate类型，不能据此签actualcapture兼容。新增差额仅对本人自有pwsh读取实际CIM typed DateTime/DateTimeOffset，调用原转换函数并与Get-Process StartTime的Unixms精确比对，保subsecond，错birth拒绝；显式DMTF字符串另保兼容，不将locale字符串当DMTF。launcher所有路径直接取当前spec原值，capture execparent含同helper/MF/spec真实原串；不为这一控制起银行/监听/模型/浏览器业务，不重旧11/63矩阵。源freeze变更后只核新helper/spec真实消费，后继原生捕获与业务E2E仍另签。 [真实CIM类型阻断原件](E:/CodexScratch/1101/agent1/java-resume-1115-025110/management-1118-0250/receipt.json) 03:05 r3实际自身PID7308的原函数检查exit0已交：CIM/GetProcess同1794942317668ms，类型/DateTimeOffset/DMTF及错birth/PID拒绝分项保留；仅该窄控通过，不代实际Filewait进程capture或业务E2E。 [r3实际进程窄控与新排期](E:/CodexScratch/1101/agent1/java-resume-1115-025110/management-1118-0304/receipt.json) 03:15实际launcher已证明该CIM组件控制漏掉JSON wire边界：ConvertFrom-Json自动日期物化后再string会丢UTC/小数。必要新增控制须从真实RootWait原JSON读入实际消费函数，再对同真实PID的CIM/Get-Process精准Unixms；覆盖Z/明确offset/小数与错误身份，不只合成native对象。缺件修前不得再排Root，旧组件绿不改写。 [真实JSON时间边界失败原件](E:/CodexScratch/1101/agent1/java-resume-1115-025110/management-1118-0315/receipt.json) 03:28:53 r4原函数窄控exit0已交：三入口DateKind String及InvariantCulture保持历史真实raw-JSON时间，同历史CIM/GetProcess毫秒一致；被核PID已取消，不能称当前live/完整capture。新真实Filewait/capture只在attempt4另验，组件、历史原件与实际运行分别记。 [r4窄控接收及attempt4排期](E:/CodexScratch/1101/agent1/java-resume-1115-025110/management-1118-0330/receipt.json)
1117 D89预载发布受影响子门（不新增正式分母）：原子替换静态0不代本机Windows并发。实际source05 helper+真实读文件正控须在短锁释放后有界成功、selected bytes/ref/hash一致；持续锁超界须明确失败、旧current字节保留，不刷新旧时间、不伪造新快照。A2 ready不可变记录验证默认不写、显式一次原子发布、重复拒绝/原字节守恒、错MF/Root/缺AX拒绝；8253六fixture只证此组件。A1旧并发FAIL原件保留，6个非并发边界0不得拼全PASS；source04/eaea静态Prepare仍保原候选。 [并发失败与释放原件](E:/CodexScratch/1101/agent1/java-resume-1115-025110/management-1117-0635/receipt.json)

1117 06:18补件实查（实际06:19）：source04 2e88/组件41c6及params04 513d已到，A1仅核4变动内容，不重12同digest迁址成员或旧矩阵；A3 Prepare与唯一A2最终peer须核新路径真实字节。旧MF32943/sourcecdab不能签04。A2需本线真实操作源：新Root明确预载授权后，同turn Chrome实际首页/推荐DOM→一次create-only PRELOAD_READY_NON_AUTHORITY_V1含原Root/prefix完整refs，再等新input/原A2票/A4 arm/ready后一次推荐点击。当前静态源码补件不生成ready/票，不启动浏览器/SUT。下一06:28补件检查，真实整案NOT_RUN。 [06:18实际检查](E:/CodexScratch/1101/agent1/java-resume-1115-025110/management-1117-0611/receipt.json)

1117 06:08：source03及params03撤出最终队列，A3 source04须在原reader边界核root/input自身run/MF/scope/固定R2限额及原状态/时窗，不能只核ref字节；按受影响正负控后再冻最终包。A1新publisher文件组合6项实际退出0：使用真实原件hash/guard/runtime/quota/proxy/admission及原controls，只有OS inspector被fixture替代；无实际Root、DOM、CIM银行身份或ticket发布，不转签真实整案。旧组件结果分账保留，不重旧全矩阵。下一06:18补件核，无新运行窗。 [06:08补件检查](E:/CodexScratch/1101/agent1/java-resume-1115-025110/management-1117-0601/receipt.json)

1117 05:58实际补件检查：A3 reader/归因源修改中，新entry/Prepare仍未交；A1 guard04五项受影响fixture实际退出0（不等实际DOM），新publisher compile0及独占文件发布/非final拒绝两项组件0（actual_proposal未跑），受控original根列表后续一行差额仅compile0。原02/03矩阵不转签当前整案。当前无新窗口/票；下一06:08核交件，不恢复旧05:45预留。

1117 05:48受影响准出差额：proxy-only闭合不能给SDK/Host/model门赋true；A1 guard须接受bankChat=true且其他三项NOT_CAPTURED，并拒绝虚假三门闭合、业务attempt/未知route非零、过期或失活owner。A3 reader新增同manifest及真实arm/input/browser path/SHA/bytes绑定正控，错MF、缺/错arm、旧run、未arm不得OPEN；默认关闭与到期关闭保留。只跑受影响组件；源码/组件通过不代真实运行。05:45旧预留释放，05:58检查无启动授权。 [05:48裁决](E:/CodexScratch/1101/agent1/java-resume-1115-025110/management-1117-0548/receipt.json)

1117 03:43现状：Run05 Root ac7fc8fd已一次消费；真实prefix/arm/phase2-ready到达，但03:18:24输入到期仍无actionStart/点击，bankPOST=0，model/SDK/Host为NOT_CAPTURED。handoff FAIL_CLEANUP，worker退出2，四角色OWNED_JOB_TIMEOUT 191，句柄关闭不代自然退出或ACK；D89 PARTIAL、REASON-02 NOT_RUN、formalDelta=0。两路径metadata客户端/测试已create-only接入主线未提交，默认关闭，实际主线布局15个内存fetch测试退出0；真实HTTP/creator/Upload/模型/页面截图仍NOT_RUN。 [Run05实际原件](E:/CodexScratch/1101/agent1/java-resume-1115-025110/phase2-run05-no-click-actual-intake/receipt.json)；[metadata两路径源码接收](E:/CodexScratch/1101/agent1/java-resume-1115-025110/metadata-client04-shared-reception/receipt.json)。
验收安排：不重跑旧UI矩阵；本次15仅核新增共享路径/import与原组件断言。Run05失败不与历史绿拼整案；后续实际点击须先修浏览器准备顺序/收尾并用新票，原90秒和调用预算不变。


现行执行层：6080固定组9项无服务定向及静态Prepare/唯一peer已通过；只证明阶段2票据顺序与生命周期静态能力。真实模型、可见推荐click、源/接收ACK及正式案分别以同轮原件验收；缺源保持NOT_CAPTURED/WAITING_SOURCE。当前窗口、票据与责任以主方案近期队列为准，不把普通巡检ACK重复写入用例结果。

<a id="zeroquota-admission-1116"></a>
### 1116 零输入启动身份与观察预算

1116零输入启动子门：在既有ready/mode/system/execution/fingerprint/root/version/agent与类型门之外，cohort.owner、epoch必须分别等于当次manifest sourceTuple.sourceOwner、epoch；sender.accepting为bool true，activeCalls/refusedAfterClose为整数0。复用03实际body正例，错owner/epoch/accepting/计数负例按受影响差额验证；不加业务输入或重旧矩阵。helper的12秒为第一阶段观察，bank bounded finish后同一原helper可再观察至多5秒，两阶段受剩余共享30秒close等待预算约束，单次wait≤5秒；任一强停/非0仍FAIL_CLEANUP，不宣称独立30秒全墙钟watchdog。源码/Prepare/实际/Root与正式分签；零输入503/NOT_PROVEN按既有parent n==0合同，不证明正向Root关闭/EOF。

本批仅为D89现有启动子门差额，不增加正式分母；原冻结05只接收原源码/离线范围，新完整启动票须新门齐备。

运行器当前进展：23:00阶段1代码已交e9e/8ecca（磁盘完整SHA与manifest吻合），Prepare0；真实zeroquota仍NOT_RUN，阶段2未实现。新增服务生命周期须同一A2核，不只改哈希：当前合作式whole检查/串行close12+25+20可能越硬界，A3复用原Job外层硬限及共享绝对close截止补差额。23:20交最小zeroquota-only可启动包或缺件，ready采证后0输入立即关闭，不等阶段2、不启gateway/UI/browser/model；无新运行票。[阶段1收件](E:/CodexScratch/1101/agent1/java-resume-1115-025110/combined-stage1-code-intake2300/receipt.json)。22:35整段未实现为历史；目前阶段1代码已交、启动安全差额待核，阶段2仍NOT_IMPLEMENTED。

现行组件结果：21:07按bf865唯一actual peer限定接收Gate03：5场景最终SDK/typedSource持久态对应，6body5Task0transport；5SQLite/6业务行及AOF189命令27Task独立冷核一致。中间故障瞬间无独立冷快照，仅fixture断言；SDK本地ACK不代平台ACK，投递仍PENDING。真实银行/平台cohort ACK/coverage/EOF/CANCEL及正式净变化仍0；资源已释放。[限定接收](E:/CodexScratch/1101/agent1/java-resume-1115-025110/root-component-gate03-scoped-accepted.json)。下面日期段为历史执行记录；银行enabled真实门和直接相关回归各按原门保留NOT_RUN。

1115 19:34 最小Root Runtime作者包已到，20:00首编译点提前满足：95e2c766/9867实际19:30:02交10源manifest84edcc1d；compile01=1仅strictTask访问/boundInput缺件，补两个必要包内成员后compile02 2fa794bf=0/46class；保持公共SPI和既有SDK Task序列化/裁定合同，私有Root/coverage/parent:*持久结构新增按原范围列差额。独立GAV RuntimeJar f5095600/1080495真实增量组装，49变=46class+3metadata、391entry字节复用，未重baselineMaven、未出新银行fatJar。JUnit6编译/运行0、14/14（旧receipt8+scope/defaultoff/afterdurable观察6），10Runtime类实际从f509加载且ownedFactory仍4f591；这些仅纯unit/fixturewriter，不代真实Redis Root持久或银行/ACK。A2按最新turn+新95e前置仅一次唤醒，20:05唯一源码/制品/组件peer；不加第三审、不重旧矩阵。A3同包下一20:00准备f509真实Redis Root持久/缺源/矛盾定向组件票候选，不等银行桥全部完成；20:15桥/最后派送观测的编译或缺件点，当前无新服务/模型票。unit01实际cwd误继承共享worktree，库有3相对日志appender，run.log确有本单测19:27:46的3匹配行；interface/performance观测为旧mtime空文件，不据此称全新写入。未采前快照不归因完整delta，原日志保留不回滚；未来入口私有cwd+console76b9已准备，旧argv/14绿不重跑洗掉，不写全私有/环境0写。Root事实/银行同输入/ACK-close/coverage/正式仍NOT_RUN或WAITING_SOURCE，221ID/正式净0。 [作者包接收](E:/CodexScratch/1101/agent1/java-resume-1115-025110/root-runtime-progress01-intake/receipt.json)。

1115 19:14 Root最小兼容设计及用例已同批对齐，批准私有施工：A3 168b66ca/3439与兼容表8f145e49/7346实际19:08提前交，当前6232、D89 Runtime721ca/396源423class、cohort6ba4/3源6类及8指定SPI9331分别绑定；来源齐不等运行兼容。00/原79详细设计/JAVA05方案与原用例增量已登记，A3仅固定E私有树最小Root段及默认off的真实SDK入口，同请求原boundary→唯一ROOT Task/generation→同Host一次，保4f591owned APIs/Query/P05/账户CNY/native；不换旧c666、不移45全差异或无关恢复/档案功能。Root事实写失败保既有业务容错且不补birth；成功SSE依同输入真实SDK durable receipt，平台cohort ACK失败保导出pending不改SDK裁定。20:00首个最小Runtime编译/实际成员/组件或缺件点；必要受影响单测/无监听装载连续推进，测试服务和真实银行模型窗仍须新票，当前无启动授权。A2唯一peer待具体包，不重复原矩阵。新3–6毛小时仅工程估计（port1–2/组件装载1–2/银行接线1–2），不含peer/排队/窗口/实跑，不作交期；原Root实际源/ACK/coverage/CANCEL/Prom/正式母案仍WAITING_SOURCE/NOT_RUN，221ID/正式净0。 [原79设计](D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101/docs/specs/observability/design/79-Jiuwen剩余九案收口-开发详细设计-1027.md#java-root-compat-1115)；[施工回执](E:/CodexScratch/1101/agent1/java-resume-1115-025110/root-compat14-design-and-private-implementation-approval/receipt.json)。

1115 19:04 当前Runtime精确源码前置已闭，Root兼容差额仍待交：A3 6232d2db/328226实际19:01:26提前命中fdc301源码D:/GitHub/closures/jm1-query-sdk-1107-b/runtime，基点dec0ddc+source-lock-final登记5个app overlay（含TaskStore d4823），不是未知dirty，也不写clean upstream。387个app Java/resources/POM为基点+已登记overlay、无未登记源；397个target class与Jar逐字节对应，target=私仓=当前8dd内嵌fdc301；原clean install命令/exit0/sourcebeforeafter及log保留，仅用于出处绑定，不冒本轮fresh或Root验收。A1另核12直接原件/5补丁SHA；无新build/service/model或closure原目录写。此前“当前Runtime源码尚未绑定”仅历史状态；当前缺口收敛为D89真实Root源码/制品差额、保当前4f591 owned APIs的兼容层，以及同一次当前银行请求→唯一SDKROOT/Task/generation→同Host一次→durable birth/end/同eventACK末派送。A3下一19:35交最小文件/API/测试差分与估计，A2待具体包作唯一peer；新路由/共享POM及Root运行仍未授权，最小设计和用例按既有00/D89合同同批登记后施工，不重旧全矩阵。08普通两卡限定闭环保，P07两ID正常私有链已收，广义source/异常取消重试/global准入和D73-P01/D89/D97母案仍保门，221ID/正式净0。 [当前Runtime出处限定接收](E:/CodexScratch/1101/agent1/java-resume-1115-025110/runtime-fdc301-source-bound/receipt.json)。

1115 18:59 08普通两卡限定闭环已接收：作者45ddc8bf/11099、唯一A3 actualpeer8a54be81/27565 reader0核67引用/53原件，A1也独立看原图。私有global configv2hidden52下，从普通/catalog一次搜索显示AGT020=1 {call}、AGT021=5603.4 ms及陈旧提示；raw返回与derived相同，configreq17/batchreq21对象与发送/接收时间、实际24h窗和原图一致。6API/22总/1document/search1/1图，0独立GET/深链/详情/配置写/登录/Bank/模型/Collector/ingest；实际62503 SpringApplication返回后ACTIVE5/.2/e2ff/b2bf/manual0，ownedhandle/readyPID匹配，未捕的独立JVMWin32 argv/birth/exe与browserOS身份仍NOT_CAPTURED、helperCodeSource未单emit，不重跑补证。UIexact forced-1、backend/Redis自然0、controller/wrappers/namedclose0分记；18:52:13四口/7knownPID离场，A1 18:54:41 fresh四口free并释放19:15余预留。新运行closed只核14metric_fact全列守恒，不扩写53表运行守恒；离线config保存53表守恒经cff852另门复用。firstactualreader1误把APIcatalog查询当深链，仅修复复核器后0，原1保留无SUT重试。此门只补常规卡可见性，复用07详情/4GET及06控件；私有正常源链限定成立，不签globalAVAILABLE、错误取消重试、可靠Root/coverage/旧Full或正式母案。A2本模块完成封存，无新开发批次；A3继续19:25精确fdc301源码绑定和兼容差额，D73-P01/D89/D97当前Root真实源仍WAITING_SOURCE，既有2–4毛小时前置未齐。221ID/正式净0保。 [08限定接收](E:/CodexScratch/1101/agent1/java-resume-1115-025110/visibility08-scoped-accepted/receipt.json)。

1115 18:50 08配置限定接收并签唯一实际票：唯一A3最终cff852da/23770 reader0核51引用，私有global config1→2仅移020/021、独立53表仅display_config变，其余52表/14facts/.2历史逐字段守恒，candidateb47不变；metadata4→0及cascade c84ad/208847/9d838通过，6执行源码未变，旧两reader1属预算差额/复核器裸runID替换问题，非SUTFAIL、未重save/DB。peer实际文件18:49:06、A2实际接收18:49:42，18:51自报文字不作时刻，18:43/48miss及两旧预留释放保。A1 fresh4口exclusivefree/3rootabsent/21当前引用精确、真实pwsh五时间Z→Utc/ui模板字典一致后18:50:27签7f34abd8/7885票：即刻≤start<19:05:27/expiry19:10:27/clear19:15:27。A2仅controller08单次连续启动/真实ready后普通/catalog1doc/search1/2card1图，API40total96/UI180min125capture90marker135；0独立GET/深链详情/configPUT/login/Bank/模型/Collector/ingest。票覆盖模板未消费的旧07scope文字，不扩预算；逐ID真实API/默认24h/单位/STALE与原图分别核，当前实际NOT_RUN直至原件，不以票签功能。A3唯一actualpeer/Root19:05连接点独立。原07详情/域负控及06窗口复用，旧Full/globalAVAILABLE/正式净0不变。 [08签票](E:/CodexScratch/1101/agent1/java-resume-1115-025110/visibility08-ticket-issued/receipt.json)。

1115 18:38 08候选收件与可靠Root载体裁决：A2在18:40点前已交5d498326/7724，私有闭库configuration版本1→2、hidden54→52仅移020/021，作者核53表仅display_config变；请求直接引用精确核对，唯一A3 peer待收，普通卡实际NOT_RUN。18:43冻结peer；仅预留18:45≤start<19:00/expiry19:05/clear19:10，未签票不得启动，未齐释放并记新点；只1/catalog+search1+两卡1图，0深链/详情/独立GET/configPUT/Bank/LLM。可靠Root精确缺口f87435e9：8dd全main及167内嵌未含3个Root导出类，实际fdc301 Runtime缺4个cohort接口，DirectCore invoke无同候选SDK ROOT Task/generation绑定，非仅开配置；普通outbox能力不外推Root。A1裁复用既有D89 ROOT/typedSource/Task+generation及匹配Runtime做私有映射/必要增量装配，不发明伪Root、不重写outbox；历史d91/7c6/edb只候选实现，不能转签当前8dd，独立SDK载体通过不能代当前Core/手机银行路径。A3 19:05交现役连接点/完整兼容闭包/保留8dd功能与最小差额，A2唯一peer；条件2–4毛工时排除peer/窗口，非交期承诺，无新Root服务票。D73-P01/D89/D97来源仍WAITING_SOURCE，coverage/CANCEL/Prom30m各保门，正式净0。 [08收件](E:/CodexScratch/1101/agent1/java-resume-1115-025110/management-1838-root-config08/config08-intake.json)；[Root载体裁决](E:/CodexScratch/1101/agent1/java-resume-1115-025110/management-1838-root-config08/root-carrier-decision.json)。

1115 18:33 私有两指标消费已限定闭环，转入两个独立模块：06真实62503 SpringApplication启动后ACTIVE5/.2/e2ff/b2bf与runtime一致、manualReadyCalls0；真实6h控件和batch两ID值已核，但隐藏配置使卡片定位超时，06保PARTIAL。07在唯一8ec353票内18:12–18:13一次执行，先固定4GET：Tool1/STALE、Agent5603.367901/count1/sum/STALE，以及跨system403/403001、非只读域401/401001；两个官方catalog深链各真实document重载，默认24h分别覆盖原15:30事实，独立POST24/47、batch9/15和原图对应1 {call}/5603.4 ms/STALE。16API含4GET、48总请求、2document/2图、0新Bank/模型/ingest，唯一A3 e6bb934d/43046核77引用及55封存原件通过；只读冷核原14条metric_fact逐字段守恒，不外推53表或全库相同。实际UI/backend/Redis/controller收尾分别记，18:13:57清场/A1 fresh4口free，旧18:35预留释放。私有正常单源→.2准入→Fact/Query→真实startup/HTTP域权限→官方详情已收；常规卡片仍hidden，不以深链代签；两新document不是6h，600ms不是连续500ms，browserOSbirth/helperCodeSource未捕仍保。A2唯一负责18:40 P07-UI私有闭库配置候选，只从54个hidden移除AGT020/021，其他52/dashboard排序/catalog历史/14facts守恒；实际display_config.id1为环境全局，system_key不参与服务过滤，明确私有环境级隔离。冻结62503 save无CAS而当前dirty源码含安全加固，裁决按冻结实际service私有串行version1→2，不混装、不回退、不签CAS；普通卡入口另新票。A3唯一负责18:45 JAVA01为JAVA05补源：复用SessionEvent/ReliableFact/outbox/claim/lease/ACK，先列真实Root birth/normalEND/EOF既有接缝与最小缺码，缺定义交A1裁决，普通AFTER/202不得代终态。A2/A3互为唯一peer；无新服务/模型票，不重已成模块。原guard共享接收未commit、Logs/Trace/普通Session各自闭环、原FAIL/NOT_RUN/旧Full、221ID和正式净0保留。 [07限定实际接收](E:/CodexScratch/1101/agent1/java-resume-1115-025110/private-two-id-consume07-scoped-accepted.json)。

1115 17:32 本轮限定闭环已完成：①AGT021 raw/canonical/最终ID来源与形态guard修订c87、62503完整增量Jar及必要ContextRunner组件经47d3唯一peer收，17:09:18仅Parser共享源已接收/未commit；私有.2目录ACTIVE5/DRAFT6和原3点FactQuery/精确重收又经d214唯一接缝peer收，三独立closedcopy只读SQL前后hash守恒，原11事实逐字段相同，只有预期新增3Fact/两个目录表变，其他96/历史entry保留、旧version3/4按事务归档。Tool累计1/1查询1，Agentcount1/sum/mean5603.367901/14桶13界，STALE及桶分位7500/9750/9950保真；这仍是离线私有消费门，非完整startup/HTTP/UI/globalAVAILABLE/异常源或正式PASS。②Logs当前行/Log→Trace12详情已0b6d按03实际收，最后Log→Session由05实际和fa577唯一actualpeer收：17:22:25–47一次controller，真实当前Log行稳定654ms→唯一Session按钮→对应API/当前turn/trace及85300.50余额详情稳定656ms；8API/21总/1document1SPA2图、0阻拦/失败请求/pageerror/mock，无新Bank/模型/Collector/独立Query。仅UI硬租150→180与controller同步，其余125准入/90capture和请求预算不变，实际余166.590501；后端/Redis自然0、UIexact-1、wrappers/controller/namedclose0分别保留，作者4口7knownPID离场且A1 fresh4口free，余17:45预留释放。SessionToken NOT_RECEIVED、BusinessResult SAMPLE_NOT_RECEIVED、Session顶层traceId WAITING_SOURCE及outerargv/browserOSbirth未捕边界保，不用轮次trace覆盖。旧04剩124.965/ready=null browser0失败、03返回导航FAIL/history未捕和旧1525 PARTIAL均不改，三目标分别有补验证据，不拼旧Full。下一A2 17:35只准备新62503+.2真实SpringApplication ACTIVE5/HTTP域权限+原时间控件指标页面最小窗，一名A3差额/实际peer，齐再新票，当前无新runtime授权；API值按原精度、DOM按现formatter，不重已成Logs/Trace/Session/银行模型。221原ID/正式净0和12小时Excel节奏保持。 [离线准入接缝收件](E:/CodexScratch/1101/agent1/java-resume-1115-025110/private-two-id-file-replay-accepted.json)；[Log三目标限定收件](E:/CodexScratch/1101/agent1/java-resume-1115-025110/log-session05-scoped-targets-accepted.json)。

1115 16:18 当前Logs补门未进入浏览器：04fec旧票因A1 +00:00时间经pwsh变Local在服务前拒绝，替代e17a/7464已先实核四控制字段Z→Utc、时间有序，明确新16:10–15启动窗/16:20expiry/16:25clear；源/预算/406b peer不变。v2实际UI16:12:28 PID12180、backend16:12:38起；首preflight余129.702秒时backend未ready，后余69.277秒不足125，browser0，按FAIL_OPERATION_STARTUP_RESERVE保原件，不归因Logs产品失败。UIexact退出-1、backend/Redis自然0，A1 fresh4口free，余16:25预留释放。下一A2仅把当前操作串成一个有界本地controller（UIidentity→立即backend→就地actualready/预算→原operator），避免模型/工具往返吃租期，不机械重同票/压guard。新run/root输出另冻，旧失败保护；16:30源/必要小验证/最小申请，A3一次差额peer16:35可提前，齐再A1新窗；预算若启动前缀固有不适配须提最小生命周期修正，不盲重启。控制器冻结待peer期间可按private-two-id-contract02推进现facade/mapper的两个ID私有组件，不开服务/模型、不热动现库，guard不拒错源先记缺口不激活。两项与已收e792正向source/Model/Session/Trace分门，旧1525窗PARTIAL、正式净0不变。 [实际预算失败及清场](E:/CodexScratch/1101/agent1/java-resume-1115-025110/log-drill-v2-actual-reserve-failure-intake.json)。

1115 16:06 Logs-only最小新票已16:05:41签04fec7/6966，16:05≤UI/backend/browser实际start<16:10、expires16:15/clear16:20；原16:00–05预留明确无Run释放，A1 ref字典路径斜杠误判的原reader1保留/改SHA-size核（非源或peer漂移）。2bbf/1560/af66/92d56a5/cfa闭库副本/唯一406b源码peer全部复用，28引用、4口exclusive与两新根不存在实核。A2 sole平台owner按UI先于backend（复用UIowner核4口free）→实际ready→一次browser，legacybase b5b/readMode和新source字段齐，ui完整原模板；UI150实际剩≥125秒才准browser，否则缺预算FAIL清场不重试。仅Logs顶页1/3SPA/3图/API40总96/guard90，0Bank/Collector/LLM/synthetic/独立Query，不重已成3页；16:08 actualready或精准失败、16:20前结果清场，A3一次actual原件peer，marker/CLI0不签PASS，旧1525原窗PARTIAL保留。 [Logs-only票据](E:/CodexScratch/1101/agent1/java-resume-1115-025110/log-drill-only-ticket-issued-1605.json)。

1115 15:50 本轮source最终唯一peer e792/7774已核收；A1按R2_NATIVE_SOURCE_QUALIFICATION_ADMISSION_01接受固定8dd/Java producer/read-only正常retry0一次执行的正向来源：Tool1真实body组/counter1两累计快照不加成2，Agent1组边界5603.367901ms与native wire一致。仅准A2依现catalog facade/mapper/MetricQueryPort准备AGT-020/021两个ID私有版本化准入和必要定向组件，先给具体status/eligibility范围、单位/累计/原guard，不改当前DB/Factory、不自行全局AVAILABLE。逐callUsage/streamingTTFT/可靠Root/失败取消重试广义来源与原母案保缺门。Model8raw8cold5Query5DOM/普通Session余额详情/Trace12ID树按e792及A3平台唯一peer94a1限定收，cold标准parent/duration本次原reader未独立采，不能挪用旧native06原件。Logs实际过滤API/按钮route成立但图loading/目的壳/2abort保FAIL_OPERATION_CAPTURE；A2只修精确目标响应与可见稳定等待，复用本轮closedDB作Logs1顶页+3SPA/3图UI-only补门，0新Bank/Collector/LLM，先一次A3差额peer和新票，旧窗保PARTIAL不拼Full。A3 c274完整包/206原件及94a1已提前完，本批不重做；A2下一15:55交UI-only最小件或精准缺件，两个ID准入为原模块后续依赖，不用二者互绑等待全PASS。P07三原行/D03/JAVA07正文已同步，221ID/原状态/优先级/owner与正式净0保持，Excel仍按12小时。全部实际SUT15:35:15已清场，A1 fresh12口free/6原OS身份gone，余预留释放；常态15分钟已回读，暂无任何新runtime票。 [限定来源裁决](E:/CodexScratch/1101/agent1/java-resume-1115-025110/binding10-scoped-source-admission-decision.json)。

1115 15:39 新1525窗实际已15:35:15提前统一收尾，余15:50预留释放：唯一POST15:30:36/200/COMPLETE+[DONE]、实际余额卡85300.50；新8dd原snapshot1a4b10/2435首次持久导出Tool ENTER/RETURN同一body1组、Agent1组边界，作者source-proof e7a8按原源计算5603.367901ms与native wire count1/sum相等，待唯一A2资格独核，不自动目录AVAILABLE。actual闭桶15:35起preview，A2单次watch→operator15:35:01/4doc/4图/3SPA/API28总83、blocked0/pageerror0/mock0、2ERR_ABORTED保留，namedclose15:35:06。页面本轮Model5值2614.5/2614.6/1594/140/1734、Session当前余额详情、Trace12树已采到；但Logs图/DOM仍加载中、两联动目标DOM仅壳，虽按钮当前记录/URL正确，不能签详情呈现PASS，responseIdentityHit旧全局响应误命中风险由A2独核。新增R2_NATIVE_UI_CAPTURE_SETTLE_01沿JAVA07，A2只修操作件等待/可见判据并提复用本轮closedDB/92d/56a5的UI-only补门（0新银行/Collector/LLM），一次A3差额peer；不归因生产bug、不重跑已成Model/Session/Trace、旧窗保PARTIAL，不拼成旧Full通过。A3平台原件唯一peer/封源冷库查询包、A2源资格peer分别15:45前交或精准缺件。主parent/Bank/平台子/后端/Redis/cold自然0；mobileUI/preview191、Collector1依实分列，marker仅cleanup。A1已重核12口exclusive可用、6原OS身份均消失，无unknownkill。 [实际采集范围及清场审计](E:/CodexScratch/1101/agent1/java-resume-1115-025110/binding10-ui-partial-and-clear-audit.json)。

1115 15:30 新窗实际15:25:14零输入启动，prefix3de850已提前交；A1实核parent27dd、actualchild bbd725/5656、producer/runtimeagent/trace和6原OS精确birth+exe、银行POST0与恰2行0/0quota。先签browser b992b0/3881（expires15:43/lateststart15:41:10），A2 actual文件watch15:28:05 PID28324/实际命令绑定同票/receipt WATCHING_FILES_ONLY/operator0；A1再核上述六身份与零quota后另签唯一input3beccd/7840。仅A3 exact arm/实际初始推荐点击一次，POST1/logical4/physical4/retry0/fundsRAW0；input硬截止15:35，已受理stream可原窗收尾，stop15:39/childprefix15:43/childexp15:44/rootexp15:45/15:50清场不延。15:32核实际click/终态或精确失败，缺源仅挡对应门，raw/Query/UI/marker分列。此时只证前缀与独立票先后签发，不宣称新native或4页实际通过。 [输入票签发](E:/CodexScratch/1101/agent1/java-resume-1115-025110/binding10-input-ticket-issued.json)。

1115 15:24 启动票v2更正优先：A1原child.ui误加3键被A3在Run前发现、零服务，原root c1e132/child73e32作为未用被替代原件保留。A1实际15:22:48签唯一有效root-v2 a84dbbb/5968、child-v2 3868db/6746，新child.ui完整等666f模板，角色与SPA预算留顶层，代码/窗口不改；A3 2c73接收已实读。仍仅15:25≤actualstart<15:30零输入启动一次，15:28 ready可提前；input/browser未签。A2文件watch10021ff5只在新browser票后启动，无SUT；为覆盖parent既定最晚captureUntil15:42:45，browser实际票将明确expires15:43/latestStart≤15:41:10，替代未签15:42草稿，120秒/请求/图/SPA/SUT与模型预算不增。先收watch实际进程回执再另签input，input硬截止15:35，15:50统一清场不延。此为管理票据错误纠正，不归因生产/SDK，不重跑已证模块。 [替代票回执](E:/CodexScratch/1101/agent1/java-resume-1115-025110/binding10-ticket-schema-correction-v2.json)。

1115 15:22 最终metadata10已提前15:19交，27dd5fab/16271及Prepare527893实际0/requesteb7eb已核，源码09 d5d016及生产8dd/307c/e60d不变，仅run/state/历史alias与时间身份归一；A1核50精确引用、12口exclusive可用和两新根不存在，A3 readiness76eec作为非预占快照。A1实际15:21:23签新root c1e132/5707与child73e32b/6574，仅A3在15:25≤actualstart<15:30通过94b5 wrapper零输入启动一次。input/browser均未签，禁止arm/click；15:28 actualready/actual子MF/原owner birth+exe/producer及恰2行零quota，齐则提前交，A1先签A2浏览器票+有界watch、再另签A3唯一输入。input截止15:35、stop15:39、childprefix15:43/childexp15:44/rootexp15:45、15:50清场不滑期。原15:20预留已释放，新启动票只覆盖具名源和时间；A3 sole整栈/preview、A2 browser-only，4doc+3SPA/4图/API80/总180/120秒、实际Model点闭桶<300秒与收尾reserve保持。当前只签启动前缀，不冒新native已执行或正式通过。 [新票回执](E:/CodexScratch/1101/agent1/java-resume-1115-025110/binding10-root-child-issued-1522.json)。

1115 15:17 父09静态候选58ac/43引用/Prepare9d8c实际0提前已收；唯一A2接口差额peer7e6ac/4872与reader0/71引用原件已核，执行代码无新增修点。16纯缝组件只记作者reported0、独立exit原件未见，不冒整个Run。15:15最终运行manifest/四票申请截至15:16:46尚未收到，具体迟因待A3报告；缺件责任A3，A3实际15:17:44接续后报最终metadata/state/run与四票申请尚在归一、源码09不变；原15:20预留已明确释放，新条件预留15:25≤start<15:30（不是启动票），15:21交最终SHA/Prepare原件/四票字段。复用唯一peer7e6ac，只核元数据差额，不重复源码/组件矩阵。当前58ac仍PREPARED不能Run，最终须显式归一state/runID/MFsha，旧候选与新票不混绑。A1已临时工具调5分钟覆盖接收/ready近点，当前无新服务/模型票。 [静态接收与唯一peer](E:/CodexScratch/1101/agent1/java-resume-1115-025110/parent09-static-intake.json)。

1115 15:00 准备裁决（非启动票）：A2四页最终manifest05 30914f/5177、operator04 9c8bed已交A3整合parent08；批准4次document加载另记3次SPA日志联动（当前Trace→返回Logs→当前Session），4图/API80/总180/采集120秒上限不增。A2原14:50点实际14:50:57封，晚57秒已记并释放旧预留。现56a5指标查询to按5分钟向下取整，父08仅依本run真实Model点推算闭桶时刻、有界等待<300秒后起preview/ready；缺真实点保缺源，不改时钟/查询参数，browser启动需≥95秒余量并留10秒close。新root/child票须覆盖等待、采集和65/45秒收尾reserve；旧票/模型额度不续，本裁决不准开服或输入。下一15:10 A3交最终父清单/Prepare及一名A2差额peer或精准缺件，齐则提前接收排窗，不等待无关DIAG/RAW/Usage门。A3唯一12口整栈和preview owner，A2只当前数据浏览器，沿两文件握手，无第三复核。1101已实际工具恢复15分钟，近启动短点再按需加密。回收0/实际释放0，D4.04GiB，新大输出继续E。 [准备裁决](E:/CodexScratch/1101/agent1/java-resume-1115-025110/fourpage-preparation-budget-decision-1456.json)。

1115 14:48 两旧实际窗均已清场、余预留释放：CORS作者d9b64/封43原件801d+唯一A3 actualpeer1f675已核收，R2_LOCAL_READ_BATCH_CORS_01仅本地单Catalog真实传输/可见读取窄门闭合，不扩大到native本轮平台4页；旧seed44NO_DATA/54WAITING、Host未捕保留。native最终peer82d9限定收，后续cold标准列e903实际只读Java0/ce57前后SHA同，12当前Span父节点/时长逐wire吻合、1root父树闭合；2行差1ms属原ns分别取整到ms合同，专属DIAG10键/37次未启仍NOT_RUN，不当生产bug。producer导出e709已于14:30:51交（三源231064/22机制组件910c/源码peer407af/新Bank8dd/7实际类SpringNONE装载ad60/制品peer37a154），均非新native资格。A1源接收已实际完成：Host/Metrics/新Exporter三源及Bank POM项目版，精确等原base后写入、139个其它在途文件SHA守恒、HEAD cbdcbc6e/index不变；主线fresh构建和commit均未执行，原7179/307c/e60d保护。下一A3私有parent08绑定8dd、开启真实原件导出和有界UI握手；唯一整栈owner A3，A2只当前身份平台浏览器和一次原件peer，BANK_SETTLED/OBSERVATION_FINISHED两文件握手、失败/无人/expiry也统一清场，marker非PASS。A2 14:45件按实际分为cold已成/4页操作合同末项对齐，14:50交冻结或精准缺件；无新服务/模型窗口，旧票不续，余调用不转。两AGT资格/逐callUsage/streamingTTFT/可靠Root等各保原缺门；仍整体PARTIAL、正式母项净0。常态巡检恢复15分钟，就绪新窗口另按实际近点临时加密，收件不等节拍。

1115 14:18 Catalog单页实际已完成：新票27dd实际14:13:27签（原14:12准入点A1核新操作/资源晚87秒，未倒填，14:15–20启动窗未滑）；UI22924 14:15:03、backend30740/Redis18208 14:15:23、namedEdge8588 14:15:51起，14:15:59结束。实际RETURN API6/总22/nav1/图1、blocked0/pageerror0/failed0/mock0；两batch均HTTP200/code0，Origin及ACAO精确24739，Host API字段null保未捕，DOM已查询98/98/错误alerts0且A1实际图可见，无403。只证明精确私有CORS配置和页面读取；旧seed44NO_DATA/54WAITING、新鲜0不冒本次native数据关联或全部指标PASS，等待A3一次actual原件peer。UIexact强停-1/backendRedis自然0/namedclose0，root当前4口exclusive已核，剩14:30预留按实际清场包收齐释放。另Trace37属性差额纠正：10键按72为专属DIAG保护字段，本native未启专属source/credential，shared token不得mint，属预期保守行为；撤回先前平台分类bug/需shared映射retain归因，SDK typed专属管线启用NOT_RUN，12普通Span ID/父树分层收，不变OTel traceId去强等SDK trace.id。A3 7b22已实核7179内24class与原资格组件同字节：当前AgentCard Tool/Agent确已接线，仅原Ledger2048事件/Agent Observation在RAM未持久导出；准复用原快照做默认off/内容无载荷/CREATE_NEW三文件最小导出、缺失/截断/错owner/写失败UNKNOWN不改业务/重试，14:35源/必要组件/一A2peer或精准缺件，Core307c/GenAIe60d/Meter/Ledger不重造。Tool/Agent资格仍WAITING_SOURCE，模型逐callUsage/streamingTTFT等原缺门保留；正式母项净0。

1115 14:05 native06已实际收尾并交最终分门包553f/原件封件deaa/SDK源833c/Model守恒b1ad（作者actualreader0，唯一A2最终peer进行中）：实际一次可见推荐click05:50:07、POST200/COMPLETE/[DONE]、余额卡片CNY85300.50，普通单event原202及冷行一致；SDK两LLM finish/一plugin finish只按原层，未捕独立provider回执，不以quota2/2预约冒远端成功。8原Model点→8冷行逐点守恒是两累计快照×4序列，不是8call；Query耗时count2和Token1581/133/1714按已收末快照，逐callUsage oracle未证，RUN004 streaming=false非wire TTFT。AGT020/021真实Tool1两快照/Agent count1 sum4508.2259已到raw接收，但活动目录WAITING_SOURCE被正确NON_REALTIME_STATUS阻写3点，非SDK未发/Collector失败/先判映射bug。新R2_NATIVE_SOURCE_QUALIFICATION_ADMISSION_01沿JAVA03/07/原两ID：A1不准仅counter/SDKcallback升AVAILABLE或放宽Factory；原P07真实body/执行身份与Agent独立before-after仍缺，A3唯一供源14:15核复用ToolBodyExecutionIdentity/WorkflowToolBodyLedger/现Agent hook，到底只缺导出还是当前AgentCard路径未接线，交现原件或最小差额，后续必要增量组件/一名A2peer，无新LLM/serve/旧run回补；A2只据具名资格后版本化准入，其他Model/Session/Log/Trace适用门独立收。父wrapper/Bank/child/backend/Redis/admin/cold自然0，Collector1/mobileUI191实际强收分列；namedbrowser31544 close12命令0/13:53十原PID全不在、11口空，A1 13:55复核11口free/6原ownerGone，剩余14:10预留释放，input已用且13:55过期。Catalog CORS仍FAIL，14:12准入/14:15后继单页仅预留；整体PARTIAL，正式母项净0。

1115 13:49 本次native零输入前缀已按实际13:45:13.237启动；13:46:19 actualready6efd/不可变quota02dc已提前交。A1核9原件/parent14b5与实际child6fd8的481e清单语义、Java agent ready/d9e指纹/producer/endpoints、6个实际OS原PID精确birth+exe、mutablequota仍恰WINDOW_OPEN+CLIENT_POLICY_READY两行0/0后，实际13:48:26另签唯一input票f7dbdc/5189B。A3唯一执行actual初始推荐click（不键入替代/二选/重试/refresh），POST1/logical4/physical4/资金RAW0，input expires13:55硬拒新POST，原root13:59/child14:04/root14:05/14:10清场不延长。13:52报实际click/终态或进行中/失败；A2仅actual原件一次独核。此时只证明前缀/零quota准入与签发，不宣称已实际model/Tool/完整会话/四信号PASS；期望2模型+1Tool只观察不强造，错误或分支选择停不补POST。

1115 13:34 13:35准入已提前满足：A1实际13:32签native06零输入root ff84f232/3910B、child99f7724a/5041B，绑定d9e379/918a/操作6daf/固定CLI1eec解析LOCALAPPDATA Chrome b24f/即时UTC wrapper e72b，45候选+16操作精确引用及11口exclusive/两新根不存在已核。仅13:45≤root+child start<13:50，A3唯一执行平台子入口/银行/实际推荐浏览器/采集收尾，A2一次actual独核；本票model/business0，input未签不能arm/click，13:48交actualready/producer/fingerprint/owner与零quota两行或失败，可提前就绪交。按request02 7c17，另发input后其expires13:55让Gateway硬拒届时新POST，已入流可在root13:59停输入前结算；child14:04/root14:05到期/14:10清场。收据容器native-launch06父目录待A3预建，仅受控容器，三最终run根由各入口create-only不得先建。原13:35预留转具体票，不自动批准真实模型输入/观测UI。CORS最小修复组件1afc实际5项0+唯一A3增量peer7ed0已收：只私有参数精确允许当前24739、不改global/关闭保护/剥Origin，不构建；source5c1e/templateab7a/requestc7e5已冻，live仍NOT_RUN。仅预留银行已清场后的单Catalog14:15≤start<14:20–14:30，A1 14:12签或释放，A2 owner/A3一次actualpeer；不热改本nativechild，不重四页/26数值/8合成，正式净0。

1115 13:30 最终actual作者496b231e/封件99b427与A3一次原件独核02a652已限定接收：本run 4只读壳非白、RETURN真计数、AGT021注册查询code0/WAITING_SOURCE三个窄子缺口R2_LOCAL_READ_BROWSER_BLANK_01、R2_BROWSER_REPORT_NOT_CAPTURED_01、R2_AGT021_QUERY_ENVELOPE_01按该范围闭合；历史FAIL不删，Catalog批量CORS403仍FAIL、新native来源/页面当前输入关联仍NOT_RUN，正式母项净0。新R2_LOCAL_READ_BATCH_CORS_01 ownerA2，13:40交精确local配置/代理最小修复和必要组件或缺件，真实Catalog复验待银行清场；不借5个403推测ACL/SDK，actual Origin头未捕获保留。

1115 13:23 四页复验02实际已结束（UI13:20:11、backend owner13:20:31，13:21:18收尾）：4个正向只读壳及四不同截图已有实际内容，白屏窄缺口已见修复，原最终包/独核待齐；reported guard实际26API/4导航/4图、blocked0/pageerror0/mock0，真实return捕获已取。独立context非human固定Java/code0，AGT021 HTTP200/code0/WAITING_SOURCE及98目录2026-11-15.1已证，只是注册查询接收，不是native指标值。仍PARTIAL：5次metrics/query/batch真实403、原文Invalid CORS request，Catalog页面Failed load data，指标UI数据门FAIL；Session/Logs为历史seed列表、Trace空，不冒新输入关联。新增R2_LOCAL_READ_BATCH_CORS_01沿JAVA-03/04/07，owner A2核实际Origin/代理Host/local配置做精确最小修复，保生产默认/禁用不当全局通配或关闭保护；13:40交必要组件/候选及仅Catalog复验请求或精准缺件。backend26148/Redis26592自然0，UI27612 exact强停-1、named close命令0；A1四口exclusive已复核，剩余旧预留释放，原票消费不重启。A3仅最终actual一次原件peer；父06最小申请918a已到待接收，不因Catalog单门全阻Model/Tool/Agent。正式母项净0。

1115 13:18 父05准备阶段新增精确缺口R2_NATIVE_SINGLE_INPUT_OBSERVER_CONTRACT_01，沿JAVA-05/07登记：旧ordinarySessionWait硬要求posts2/ready2，新真实模型案仅一次POST，若复用将EXACT_TWO_INPUTS_REQUIRED；未开服发现，Prepare0/旧R1双输入2/2不覆盖此合同。owner A3只补严格单输入observer或已有参数合同，保current event/run/原202/sequence/attempt及不重放、不补写，必要正负控和A2一次新增差额peer；Bank/父主体不重建。readers仅unused环境兼容字段，不冒人工账号授权。下一13:35最小申请列实际缺件/结果；Model/Tool/Agent源门与Session/页面/Usage冷oracle分列，不借缺门拖无关就绪项。正式净0。

1115 13:17 新四页功能复验票R2-LOCAL-READ-UI-1115-02已签（实际13:16:44.589550）：票07befaad/7649B，绑定6eb/2aa/1994、backend92d/front56a5/seed9be及新UTC外层fa161/b6b4；A3 seedpeer ee477/9013B实际文件at13:15:24.110已按范围收，输入work跑前b724仅作者快照、helper无输入字节hash门、Store以外逐类CodeSource未单捕等边界保留。27本次引用核符/4口exclusive可用/两新根不存在。仅替代新窗13:20≤UI/backend/browser start<13:25，13:30停输入/13:35expiry、drain≤13:38/13:40清场，A2执行采集收尾/A3只核actual；13:23启动ready或失败关。一次backend/Redis/UI/Edge、4导航4图/80API含刷新/page120s/UIowner150s、独立context+AGT021两GET，Collector/合成/银行/model0；旧26数值/8合成不重跑，原13:15预留已释放。每页真实正向壳/页面内容/网络body/console/pageerror/return计数单列，marker/CLI0不代PASS，AGT021目录接收不代native来源值；actual UI与HTTP仍NOT_RUN，正式净0。

1115 13:15 原13:15–13:35四页功能复验预留明确释放：13:14最终点A3新seed窄peer尚未封回，只有作者/口头结果，不足以签发；无票、无新服务，不记产品FAIL。下一最小预留13:20≤UI/backend/browser start<13:25，13:30停输入/13:35expiry、drain≤13:38/13:40清场，13:18由A1签或释放；缺件owner A3封peer、A1接收。候选6eb/2aa/1994、backend92/front56a5/seed9be、预算和两个新根不变，仅换时段，不重建或重跑旧矩阵。

1115 13:13 新四页复验操作02已冻结：source6eb89/request2aa681/template199440（实际13:07:07），13:05首PARTIAL晚8.143秒保留；A1核25精确静态引用全符、四口exclusive可用/两个新根不存在。新seed9be526/e38458实际13:02:25已完成离线部署组件98项/旧97历史与其它表守恒、三拒绝，不签实际API。13:10准入点未完成，原因A3私有seed窄peer未到且A1尚在核操作，明确最终13:14签或释放，13:15≤start<13:20窗口不自动滑期；当前仅DRAFT无票不启动。真实前端56a5/29b4及诊断peer按已证范围复用，四功能页/AGT021 HTTP仍NOT_RUN。父05最小准备e3b5/Prepare0/5差额与A2窄peer8ccac已收，只是Query8/来源分门/handoff准备，最终兼容child/root/input票未齐；A3下一13:35给最小申请或精准缺件，不重建Bank/旧矩阵，不以平台页面子门阻Model/Tool/Agent源门。C18.61GB/D4.34GB/E236.76GB可用，新大输出继续E；回收0/实际释放0，失败原件和库保护。正式母项净变化0。

1115 13:03 诊断及新增壳peer 287c/d2fd已核身份收件（实际13:00:23），只覆盖新增return真实取证与单行真实壳RED/GREEN/48新dist，不回填旧四白页。新seed部署接缝作者已报实际0、98/唯一021及三拒绝/其它表守恒、来源actor诚实，最终封件待交，尚不签API。仅预留R2-LOCAL-READ-UI-1115-02 13:15–13:35：13:05请求冻结、13:10准入或释放、13:15≤start<13:20、13:25停输入/13:30expiry、180s drain≤13:33/13:35清场。新组合92d80+front29b4/56a5，只复验四失败页真实挂载/匿名context/API/return报告；合成/银行/provider/model0，旧26数值/8输入不重跑；新98 seed若未齐则97/AGT021保原独立FAIL不阻页面。A2执行收尾/A3增量与原件独核，新票未签，不启动。

1115 12:57 12:55关已按实际12:54:59.264收到29b4前端修复候选：真实AppLayout只认authenticated而未接localReadOnly，空RequireAuth返回undefined，已用真实壳组件RED1空body→GREEN19/0锁定并作单行修复，新build02/155源48输出实际0、binding56a5，backend92d80不变；A3仅核新增差额，实际新功能UI仍NOT_RUN。诊断97f59/实际RETURN6fd22已采1导航/8请求/1API、资源7个200/无pageerror，缺后台context500时可见“本地只读未就绪”，只证明资产/错误分支和报告取证，不单独倒推原窗同因。旧四白图FAIL/旧计数NOT_CAPTURED保护；本次privateUI21884强停-1/named9028关闭与两口原件待最终收。A2下一13:05交base b5+front29b4/56a5新组合的最小四页功能复验请求（不重跑旧8合成/26数值），若新seed未齐则AGT021独立保FAIL，不阻页面；seed部署接缝13:10、A3native父就绪13:10另列，新功能票未签。

1115 12:53 私有目录接收精确门已裁：实际Gate/DictionaryService对新增AGT021正确返回REQUIRES_DEPLOYMENT，publishDraft固定requireReady、initializeIfEmpty遇历史即返回，无保历史部署接收入口；不把正确拒绝当bug。A1准A2仅新E私有seed做最小离线deployment admission接缝，复用validator/技术差额/mapper/Store-repository事务及snapshot，不改在线Gate/生产API/原库。必须先证92d80内嵌831cf69=已批准98项/2026-11-15.1/df3a语义源且仅新增AGT021 WAITING_SOURCE，再诚实记录新ACTIVE/DRAFT的实际版本/source/contentSHA/来源actor；不把MANUAL/admin/旧sourceSHA冒新部署，不伪造publishDraft通过。保旧版本97项历史与其它表原样，错误制品/差额/原路径拒绝；owner A2下一13:10交私有接缝/新seed必要组件或精准缺件/新点。此项不阻fb0068单页诊断，未签生产或native准出。

1115 12:49 单页最小诊断票已签发派A2：R2-LOCAL-READ-DIAG-1115-01票fb00682b/4008B（实际12:48:47），绑定request f053、return报告器组件b9b1、新capture9c324/ownui03ba6fb，11新静态引用与同48dist SHA核符，24735/24739exclusive空探测和两个新根不存在。仅12:50≤UI与一次Edge start<12:55，13:00expiry/13:02清场；一UI24739/具名Edge/a2-local-read-diag-1115-01，一/catalog导航/一图/API8仅context/总请求64/page60s/UI90s，goto前真实监听并等root/error或15s，必须返回对象/实际文件取证。后台24735空且不开backend/DB/Redis/Collector/合成/model，502属已声明环境差异；只采资源/JS异常，不直接签原窗同因或功能PASS。A3只读原件，不额外复测。本诊断不等新seed目录对齐，原e786已证协议/数值和四UI FAIL保留；actual启动仍待原件，正式净0。

1115 12:46 本窗最终独核e7861492已收：A3实际只读0，151原件核符；actual26数值/6null资格与真实0、匿名Query已证范围收，四页白屏FAIL/计数NOT_CAPTURED/AGT021400并列保留。原R2_PLATFORM_METRIC_RELAY_ACCEPTED_ACK_01仅协议窄缺口据actual首3/1/q0→reject2保合法duration、末26/26→{}及A3独核限定闭合，不关闭JAVA02/03母项。12:45根因关已有AGT021活动目录97错配和CLI不采console.log的实际原因/无网络handler3检查0；白屏仍缺真实pageerror，保持未定位。A2新私有目录副本与报告器最小修复/单页diagnostic请求独立推进，不互等，下一12:55交实际补件或具体缺件/新点；暂无新serve/browser/银行模型票，原失败/源/库保护，正式净0。

1115 12:41 AGT021查询400根因已提前明确（作者冷读javac/run0、库SHA5c724不变）：当前Jar YAML831cf69有98项含AGT021，但私有H2 ACTIVE2026-10-31.1/source dd67fd仅97项缺该ID，运行字典快照被ACTIVE替换，requireDefinition未知ID，不是from=to/5m/单位。A1准A2仅新E私有seed副本经现有版本化目录服务对齐已批准定义/状态，真实记旧新version/sourceSHA/97→98及其它数据守恒；原seed/本run库/旧ACTIVE历史及现役库不改，不删必测ID或放宽validator。若服务合同不支持则报具体差额，不拼库求绿。实际26数值/6资格Fact与partialACK parsed3/accepted1/rejected2、末26/26/0已作者按旧oracle核，A3最终独核待交；它们不代UI PASS。白屏真实pageerror仍缺，报告持久化窄修优先；12:55交新seed/必要组件和最小单页诊断请求或精准缺件/新点，未签新serve/browser票。

1115 12:35 实际匿名模块结束但页面失败：原票aa4685仅一次UI12:31:01/前缀12:31:19起，12:32:35结束；首12:30 wrapper时间重解析拒绝/进程0与之后typed-UTC操作修正分记，实际先后不倒填。匿名context固定Java域及实际8Query已采，RUN005受控100ms、缺数NO_DATA可分门核；AGT021实际body code400 Invalid governed metric query，不能冒WAITING_SOURCE或7项全绿。四页空snapshot/四图同SHA387857且作者与A1视觉见白，UI FAIL；98-report仅回显代码，guard计数/console/response NOT_CAPTURED，16 CLI exit0/ui-finished均不代页面/预算通过。原件/唯一失败现场保护，本票已用不重启，剩余预留释放；backend/Redis/冷读/prefix自然0、Collector强停1与UI强停-1分列，冷H2前后SHA5c724同。原JAVA03/04/07子缺口R2_LOCAL_READ_BROWSER_BLANK_01、R2_BROWSER_REPORT_NOT_CAPTURED_01、R2_AGT021_QUERY_ENVELOPE_01由A2负责，12:45只读根因/最小差额或缺件，12:55可冻修复/必要组件及后继请求或真实新点；A3只核actual原件，不复查已证源码。银行/provider/model0，正式净0，不宣布免登录页面可用。

1115 12:24 匿名平台实际模块启动票已签发派A2：R2-LOCAL-READ-UI-1115-01票aa4685dd/4994B（实际12:23:59），候选b5b7/92d80、drivera103/templatec635、peer d34a及browser ops0ccc均绑定；A1核88候选引用、12 ops工具引用与9口exclusive探测/两个新根不存在。仅12:30≤UI与prefix start<12:35，12:45停输入/12:50expiry、180s drain≤12:53/12:55清场。A2独占实际UI/浏览器/平台/采集收尾；A3只读原件不另HTTP/活库。预算8synthetic/relay32/ready12/匿名context+7Query共8HTTP/UI80API（含刷新）/4导航4图/页面120s；UIowner150s另计剩余余量，exact原身份强停/实际exit保留，具名Edge不close-all，ui-finished仅身份收尾信号不当页面PASS。两个create-only根为agent2/r2-1115/live/r2-local-read-ui-1115-01及同级-01-ui，不能先创建模块根；owner外层须重核9口与启动即时UTC，actual UI/浏览器/Query仍待原件，12:33实际ready/失败、12:55清场关。银行/provider/model/资金/RAW0，不签native/登录/全母项。

1115 12:19 12:20候选关提前满足源码/制品/peer子门：A2 b5b7/c6ca实际12:15:12冻结，A3 d34a5ede实际12:17:33增量独核0；29源/后端92d80真实10类装载/SQL100ms与域拒绝、前端58/build与事后155源48输出绑定仅按已证范围收。A1核88精确静态引用0差异，真实免登录页面/Query/live partialACK仍NOT_RUN；UI浏览器80API预算尚非driver硬计数，owner需实际计数/120s超时与精确PID收尾原件。仅预留R2-LOCAL-READ-UI-1115-01 12:30–12:55：12:25签或释放，12:30≤start<12:35，12:45停输入/12:50expiry、180s drain≤12:53/12:55清场；A2独占平台执行/UI浏览器/采集收尾，A3只核原件；原8口+UI24739、本轮8synthetic/relay32/ready12/匿名context+7Query共8HTTP/UI80API/4导航4图/hold120s，银行/provider/model0。尚待操作入口补件和签前当前资源核，无启动票，不借组件签最终免登录已生效。

1115 12:10 收到免登录首PARTIAL回执4391e2c，实际capturedAt12:08:17.836，较12:05晚197.836秒，不倒填；18冻结源SHA/size已核，当前工作源差异0。作者backend8/frontend58/前端build0，新Jar92d80及snapshot08实际SQL100ms/Java trace200/外域缺失404子门尚待最终回执与新Jar无overlay装配核，不签运行。A3已在新turn独核新增匿名边界/守卫/采样，不重复派发或复查旧三修复。owner A2下一12:20交最小候选/实际制品与有限平台浏览器/Query模块请求或具体缺件/新点；新服务/浏览器/模型未启动。

1115 12:05 12:05免登录首检查点：A2仍active，已报告真实安全链8项及前端58项/测试构建进展，私有E源码/失败序列保留；截至本次检查尚未收到不可变源清单与完整命令/exit组件回执，不能写本模块已验。A1已一次要求封当时稳定源/已有组件或PARTIAL，缺固定域/快照/产物按实际标明，不重复跑补历史；owner A2，下一12:20交候选/产物/一次新增差额peer范围或具体缺件/新点。A3依赖未到继续等待，不新增开发；新窗口/银行/模型未启动，正式净0。

1115 11:27 免登录实施顺序已落实：A2实查无现成适用开关，复用现精确路由/权限码/Scope及平台React守卫，做local显式default-off、loopback固定Java域的匿名只读context；不建账号、不冒/auth/me身份，平台页面与API同步接入，银行UI不改。12:05首源/必要组件或缺件，12:20最小候选/受影响平台前后端产物/一次A3新增差额peer范围或实际新估时；原11:35–11:55认证预留已因用户变更取消释放，无票/无新服务，不记产品FAIL。真实页面/Query验收待新候选就绪再签，登录正式用例NOT_RUN并后置，不用匿名模式代签登录。原三修复和父04复用，查询短窗采样补件与匿名模式同批窄核，不重做已证矩阵。

1115 11:24 用户明确将平台登录验证后置：本地测试先免人工登录读取页面及日志/指标/Trace/会话；A2唯一实施平台后端读取上下文/前端守卫/本地配置，优先查现成开关，生产默认、机器ingest令牌、非只读/管理/RAW保护保留。登录原用例保持NOT_RUN（用户明确后置），不签PASS；不伪造登录或管理员身份。当前设计已裁、实现待交，新免登录本地入口必须实测页面与API一致。另修复验收脚本短窗仅在prefixStart取样的问题：先核Controller允许的参数，末端快照与完整区间/5分钟覆盖分记，生产查询算法不改。原11:35–11:55认证模块预留因用户变更暂停，未签票；三修复/source937c、peer034f与父binding04仅按已证范围复用，匿名读/快照新增差额一次有界peer后再排最小新窗，模型/银行仍0。

1115 11:18 candidate02三修复限定peer已提前收到：A3 034f1519于11:17:09列94引用/27只读门、actual0，源码/作者组件范围通过；A1核peer身份及本次候选/template/driver/bootstrap/输入等5静态绑定。seed/relay/exemplar仅源码组件可接收，新Auth/Query/实际partial ACK/native仍NOT_RUN。request03/afbd只纠正旧owner负控为协议部分拒绝且保duration sibling，源937c/driverba928/input2d8c/预算不变；逐ID Query语义补充待11:25同批冻，签前再核当前8口/create-only根。11:30准入或释放、11:35–11:55预留不变，尚未发启动票。

1115 11:15 首修复关提前到件（源11:12:53.191；检查点包装11:15:21.976晚21.976秒，二者分记）：candidate02 MF937c276b/6488，A1核19精确引用均匹配；seed f574c667/relay f42e1c66各15作者组件0、exemplar2030f846实际0.156无监听file组件保原4点及4敏感canary数值守恒、仅去身份/自由属性，新整配置validate0。旧fixture/validate/比较器失败和Collector自有强停1分别保留；当前只收作者原件，A3唯一差额peer待11:25，不闭实际Query/native门。候选新bootstrap f287d3及driver ba928、template b7fce已封，输入2d8c沿原件。A3从已确认idle按新依赖去重一次派发。仅预留R2-PLATFORM-SYNTH-PREFIX-1115-02 11:35–11:55：11:25冻结/peer、11:30 A1准入或释放、11:35≤start<11:40、11:45停输入/11:50票expiry、180s drain≤11:53/11:55清场；0银行/provider/model，预算上限沿8synthetic/relay32/health12/全Query HTTP10、重试重定向0，实际请求待交且未签票。复验仅这次auth/partial ACK与受影响路径，不重做未变矩阵。

1115 11:02 exemplar路线澄清：不要求删整个集合；允许新候选仅清exemplar filtered_attributes及trace/span身份，保其数值/时间及完整合法numeric点/桶/单位/scope/attrs/资格。必须实际0.156 validate与原sampled SDK等价输入无监听file组件证首持久隐私/数值守恒，再一次A3差额peer；实现/native仍NOT_RUN，不热改d251。seed15项及relay14项仅作者组件已报，首fixture失败保留，11:15/11:25关不变。

1115 10:54 本次平台受控模块已实际结束并分门接收：R2-PLATFORM-SYNTH-PREFIX-1115-01于10:45:16启动、10:46:08结束，A3 actual02/a3021aa4独核后，A1核46精确文件SHA/size一致。26个本窗投影数值点逐条匹配冷metric_fact，7资格记录形成6条去重null/NO_DATA事实、两方向真实0保留；这些仅是明确synthetic传输/落库证据，不签原生银行或认证Query。CSRF200后login500，auth/me及七项Query均NOT_RUN；原backend stdout:48为私有seed密码缺encoding prefix，登记作者原ID R2_PLATFORM_PRIVATE_SEED_ENCODER_01（关联JAVA-04/07，A2负责；原主线临时ID仅alias），先修私有装配不放宽生产安全默认。001 ACK实际quarantined0/parsed6/accepted4，只证owner拒绝，不签quarantine-positive。同原件登记R2_PLATFORM_METRIC_RELAY_ACCEPTED_ACK_01（JAVA-02/03，A2）：relay漏消费accepted并回OTLP {}，须按实际协议计数域返回部分拒绝，不从Fact插入数推断、不与quarantine重计；保持FAIL_ACTUAL_PARTIAL_ACK_MAPPING至新原件。backend/Redis/prefix自然0；Collector自有强停1单列，冷读SHA前后相同；A1核8口无listener，原PID离场，24256已被10:52:24新生conhost复用且未操作。旧票一次已消费，余预留释放，不补登录/重启。A2连续推进seed编码及独立exemplar保numeric点窄差额，11:15首源/必要组件或具体缺件、11:25候选/一次A3差额peer范围或实际新估时；A3银行父source03 Prepare0/18受控门仅DEPENDENCY_HOLD，待兼容prefix。新bank/model窗未签，完整Java包/原母项正式净变化0。 [本次限定接收](E:/CodexScratch/1101/agent1/java-resume-1115-025110/platform-synthetic-prefix-actual-scoped-intake-1055.json)。

10:43实际签模型0平台模块票adccab，仅d251/566ec/2d8c/d74c/c93fa；10:45≤start<10:50（owner wrapper实际UTC核）、10:55停输入/11:00expiry/11:05清场。支持子集与受控投影分层；native exemplar丢点91ee为已证独立WAITING_SOURCE，后继须真实sampledSDK PB/同点数值与桶守恒/optional元数据首持久前隐私处理及一次peer，不借无exemplar synthetic绿签native。

平台synthetic-prefix模块R2-PLATFORM-SYNTH-PREFIX-1115-01仅验证真实Collector→relay→8a110→同窗Query/cold的协议路径。8个遥测输入包括2原件负控+6显式resource/marker/time投影正控；源值/桶/单位/scope/资格状态守恒，不冒原生供源。票前无启动；10:35 freeze+唯一peer/10:40准入/10:45–11:05条件预留；业务/model0。Query HTTP200不独自证明事实/缺值/窗口正确，exemplar/metadata闭式拒绝仅按支持子集记，不代真实生产者兼容验收。

R2-READONLY-MODEL-1115-01冻结HOLD，旧08:20–08:45已释放/未发票/未启动；正向模型案例NOT_RUN，不能把metadata-HOLD/no-network检查记模型验收FAIL或PASS。A3配额最小组件核重试/redirect/第5次拒绝/并发/默认兼容，回环fixture不mock业务；A2 metrics+资格logs策略/relay/coldquery必须按真实改过路径验证，不用直送MockMvc替Collector路径。08:35检查源码/必要组件进展，再依实际就绪另排新窗。

R2-READONLY-MODEL-1115-01仅条件预留08:20–08:45，08:12冻结/08:15普通peer/08:17签票或释放；当前不开服/不调用模型。1真实原推荐POST/0业务重试，logical模型≤4与provider物理attempt≤4均须硬界实证，恰2+真实balance Tool body为用例观察条件，不靠mock/强造。额外轮/错Tool/预算拒绝/缺原件按适用案失败，不重试。同步模型结果不代stream TTFT，Token percall冷oracle缺则子门NOT_RUN，AGT021源资格独立。新父/child/库/口/实际allowlist/采集和收尾身份必须核齐。

1115平台资格六源35fe已共享接收，旧676a/972 PARTIAL及各红例不翻签；新包8a110构建0，真正新Jar无overlay MockWeb装配原件944825已限定核收（10项0及明确拒绝原因另4项0，非NONE/fullSpring），不由旧overlay35/28组件移签。银行535f/平台8a110进入下一候选身份组合时须核实际配置/原件/预算再排窗。

1115资格04四Java与两POM已共享接收但默认未启用；27cc四装配腿必须分为2成功context与2预期拒绝。代码/GAV/装配证据不关闭平台旧gap恢复/实际provider/PB整链/UI门；源码新基线01893/e60d/535f，不再用稳定03前像。

旧gap门必须区分直写H2红/同源真实SDK原PB红及对应独立绿；同ACL/metric/current numeric source取必要前驱，不能遗忘旧gap。另保真实新generation start在gap后且本窗内的合法reset正控，禁止让旧代gap永久阻新代；红06不移签PB08，部分检查不拼整轮。

资格恢复补门：同source已知gap早于数值2W预取、窗口仅有两个正常累计点且缺窗左界前postgap基线，必须保拒算；有同源合法基线才恢复，别owner/代际不可借用。先由当前候选窄腿证实，不将peer疑点预写正式FAIL；固定预取不能遗忘已知资格。

1115历史PB资格fixture：原数据年龄导致的FRESH/STALE按生产原样记录，历史usable值/NO_DATA资格/同源baseline恢复门可用STALE值核算；不改时钟或生产阈值，不代实时新鲜供源门。删除基线须精确原source/epoch，另owner基线不可串用；每次完整fixture独立exit，旧部分绿与失败不拼签。

1115稳定03共享基线已接10Java+2版本POM，资格04未纳入。原私有增量制品及两腿非Web装配证明保其范围；主树clean Maven/默认仓解析、新业务/PB/provider/UI不得借共享接收转PASS。后续资格验证绑定新source/GAV及真实类身份。

资格字段补门：真实官方PB携eventName正控；缺/错eventName资格拒绝，普通日志无eventName仍兼容；禁止由body补造eventName。仅DTO最小保真，不扩正式用例分母。

1115 07:19必要DTO类型门：资格时间须在原typed输入保真，JSON小数/指数/非规范十进制字符串/null/越界及可注入资格位均不得变合法epoch；官方PB Decoder规范十进制int64字符串与原JSON integralNumber均为正控；非canonical字符串或stringValue冒intValue负控，legacy非资格兼容分别核。

1115 07:18资格路线冻结：v2 3bbf/wire1cfa；官方LogRecord/PB→授权normalizer/Parser→现H2资格fact→Query分别记。核真实provider arm/terminal epoch、精确Meter Resource/scope/pointattrs、独立资格开关/Provider缺件拒装配、no-dispatch不发及重复终态一次；跨query.to区间同ACL读、晚到/重放、错系统/producer/owner/类型拒绝、方向与owner隔离、历史保持、无postgap基线拒算/有基线恢复、RUN014同因NO_DATA。源/传输未证仍NOT_RUN，丢资格事件不能靠本桥证明全局完整。07:45组件/缺件，08:00唯一peer/制品进展；不新增正式分母，不签provider/native/UI。后端248364a装配七项只为mockWebContext/Redis mock范围；银行NONE DI01实际FAIL保留，新9bd5两腿0已由A1按bf65/3c53原件及嵌套依赖限定核符（24/9项），不移签业务/PB/provider。

> **1115用户已授权恢复**：按[当前R1模块票](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#resume-execution-1115)先做私有模块/必要组件/实包接缝；原暂停文字为当时事实，新验收仍逐案NOT_RUN直至有实际原件。初始模块票不启动业务；后续R1另票已执行下述两只读确定性输入，模型预算仍为0。


<a id="r1-session-drain-1115"></a>
## 1115 R1实际结果与最小修复验收

R2已知缺失序列门沿原“缺Usage不补0”合同：同source先合法累计/flush，再明确缺方向或整调用Usage/flush，核当前调用/受影响窗口不能由旧累计零增量变FRESH0或冒完整总量；原始数据/诊断已观测小计可留，资格必须显式，合法历史及之后完整窗口的基线恢复分别核。JSON投影只证明该受控消费，不冒SDK PB/真实provider。此门不新增目录/任务/正式用例分母，也不是全局30m覆盖或可靠执行ledger前置。

1115 AGT-021目录源7件已按最终df3a/831c限定接收，原2合同类13个direct@Test方法0及独立11缓存复核有效；仍WAITING_SOURCE，不是Agent真实Meter/Fact/Query资格。原b327/作者失败/缓存9和98的反例保留，当前0和26不倒签旧候选。目录97→98不改变本文件原94/OBS-MIG用例分母。

R2必要消费门补充（不增原94/OBS-MIG分母）：SDK raw有效long与Double Fact安全整数消费域分开，选中RUN011/012/014拒负值/小数/不安全点及越界和、foreign owner、非单调和非法时间，核合法sibling仍入事实；明确0与缺数分别核，ACK/Fact而非HTTP状态单独判。目录接收须新ID/单位/type/tags/WAITING及原97项保留、受影响2合同测试，工作簿实际原公式与缓存独立复核；文件导出完成、错误扫描0或原生成器0不能替代缓存正确，也不能把作者native失败写0。

1115新run02/8bea已按A2独核fa420限定通过普通Session2/2、Log2/Trace16/实际gRPC ACK及原按钮路径，R1-SESSION-DRAIN-01窄问题闭合；下述run01为保留的原失败，仍PARTIAL1/2。可靠Session关闭NOT_PROVEN，平台UI/指标/真LLM/母案未签，原94/OBS-MIG分母不变。后续R2先验真实Usage presence/provenance（缺字段getter0不合格，明确供应商0可合法），MODEL有效输出与用户可见首字分开；Agent duration须原治理目录真实新ID，不借RUN001/002，真实一Agent两LLM一Tool正控按源/原预算另票。

原失败run `r1-bank-web-1115-01` / MF `c32` 两次真实浏览器原入口均有完整COMPLETE，但普通Session仅首轮完整ACK及冷库事实，第二轮在退出后仍PENDING/attempt0；该腿为PARTIAL，不能凭两轮业务完成或QUIESCED回执写通过。日志/Trace子门已由A2按当前原件限定独核通过（62776e），只签本run逐输入范围；平台UI、模型指标和正式母案保持各自未验状态。

`R1-SESSION-DRAIN-01` 修复owner为A3，A2只独核差额，A1安排/接收。先在私有新源复用现成dispatcher与drain能力，补受影响时序的必要定向测试，不重跑未变的装载/过滤全套，不补投原失败库。新源冻结且必要自测/一名peer通过后，再按新票做同候选两轮余额定向窗；旧票不得消费。

该Session子门通过必须逐轮关联同一run/session与各自turn/request/trace/input_execution/event_id：真实发送及完整HTTP/ACK体互证，原outbox派送结果与关闭后平台冷库当前事件一一对应，剥离seed旧事实；两轮均不得残留当前待投事件。银行停发/在途完成、Session派送、Collector输出、各进程实际退出及清场分别核，不以sleep到时、SENT单字段或数量相等替代身份与ACK核验。任一当前事件仍PENDING/缺完整ACK/缺冷库事实即该腿未过；超预算/超时停止新输入并保留现场，不自动重试。

此修复验收只覆盖普通会话事件交付，不证明可靠会话终态、恢复、真LLM、指标母项、平台UI或4SIG整体通过；原94案/OBS-MIG编号及总数不变。根因、检查点与裁决见[当前主方案](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#resume-execution-1115)。

<a id="package-tests-1115"></a>
## 1115 包级测试、必要交互与验收收口（定义更新，本轮不执行）

以[主方案唯一包合同](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#java-package-contracts-1115)为组织入口。以下是原94案、25个OBS-MIG及原专项用例的执行映射，包号不是新增用例；本次运行统一NOT_RUN，原已证结果按原候选保留，不转签。每包作者自测后只有一个普通独核角色，原正式/安全/资金门不降低；A1核最终原件不运行各线E2E。

| 层次 | 触发条件 | 执行与复用 | 最小原件/通过条件 | 何时停止 |
| ---|---|---|---|---|
| 单元/组件 | 局部身份/时序/计量/幂等/空值逻辑改变 | 调用真实生产方法，必要受控输入与反例；先复用未变且适用组件 | 具体类/输入/断言/真实exit，缺反例才补用例；mock只证明该控制范围 | 单元绿不证明装配、业务来源或全链 |
| 模块/协议集成 | Provider/字段/编码/Reader/Fact/查询接线改变 | 真实OTLP/HTTP/序列化/数据库与受控Provider，标明是否LLM0 | 源字段→接收→持久/Query一致，单位/owner/重传及错域负控 | 配置/fixture存在不等业务进程实发；无源不造正控 |
| 实包/启动前缀 | 依赖、打包、资源、DI、CWD、启动段或认证ready改变 | 只核受影响实际包、内嵌依赖、必要服务前缀，业务输入前先验证 | 实际加载、就绪/失败诊断和运行句柄/清场，必要缺件负控 | 前缀未过不开昂贵整栈；无关文档HEAD变化不重建 |
| 定向真实E2E | 用户链路/跨服务风险或原签收合同需要，前置已齐 | 固定同候选，只选兼容就绪场景；真实LLM、实际推荐项/选项点选 | 原请求/终态/来源到平台/API/页面/冷读，预算与资源回收；逐案结果 | 失败先归产品/工具/证据/环境，修复只复验受影响门 |
| 最终准出 | 当前候选稳定且原前置满足 | JAVA-07四场景/人工七问、HOLD-06正式94与升级各按原合同 | 未变适用原件可复用；原必需门齐才转签，完整未过不拼PASS | 不每次小改全94/全四场景；旧FAIL/NOT_RUN保留 |

<a id="test-java-01"></a>
### JAVA-01 原用例执行包

唯一交付负责人：Agent-3；一般独核：Agent-2。代码供给与必要交互沿[本包合同](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#java-01)；不按同一输入为源、消费者、复核者各开一套母案。

原用例映射：OBS-MIG-01/03/06/19/23；WorkflowGenAiFactoryTest、WorkflowTurnLogSessionSourceTest及既有源装载原件。

必须满足：源码/类/内嵌JAR/实际启动路径与同一候选一致；当前所需真实输入身份不伪造，取消/异步清理不串轮，坏配置或旧依赖明确失败。装载成功不代替真实业务验收。

必须能判失败/未齐：ABI、实际类身份、Provider owner或字段资格不符即停对应层；不用旧73/12测试签新包，不从零重写已收SDK。

<a id="test-java-02"></a>
### JAVA-02 原用例执行包

唯一交付负责人：Agent-2；一般独核：Agent-3。代码供给与必要交互沿[本包合同](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#java-02)；不按同一输入为源、消费者、复核者各开一套母案。

原用例映射：OBS-MIG-14/19/22/23，触发RAG时沿原H29；OtlpLogIngestTest、OtlpProtobufReceiverTest、NormalizedOtlpIngestBoundaryTest。

必须满足：同会话两轮各自真实Trace/Span/turn可追溯；raw source8与真实canonical9分层核；错误/部分身份和敏感载荷在首持久前拒绝、合法sibling保留；错域/撤权拒绝、冷读逐键一致。

必须能判失败/未齐：某信号无源就保其WAITING_SOURCE/NO_DATA；不删字段伪legacy、不由session猜Trace、不以200/库存相等签内容正确。

#### 1120 1119 首轮余额与缺口触发验证

复用 OBS-MIG-14／19／22／23 的原 ID 和收件办法。先核实际候选闭包和同轮已有原件。一笔只读余额是原案内最小取证批次。验收清单记录银行入口及进程身份、可信 producer/resource、OTLP 原始批次和接收回执、冷读持久事实、授权 API 及同会话页面的关联键。错域拒绝沿原用例。某一信号缺源记该腿的状态和下一来源负责人，其余具备条件的腿可继续。第二轮、其他场景及母项按原合同。

下面用例只在同候选缺等价原件、已知行为发生变化或确有差额时补定向组件测试。已证同源接收与映射组件直接复用。当前未执行此新增核对批次。

| 风险点 | 原用例内可失败判据 |
| --- | --- |
| 父 Span 迟到、批次乱序 | 用相同的可信 trace/span 父键收敛原链。父未到时保留缺失原因。更新后按原 ID 冷读及页面逐一比对。 |
| 固定 session 多轮、同名工具并行或重试 | 以 turn、trace、span、实际 execution／attempt 区分。时间接近和同名不足以确认归属。 |
| 批次重传、重复证据 | 原始投递次数单列。持久事实、投影和正式计量数量按可靠事件或指标身份守恒。 |
| Usage 缺失、源端无终态 | 诊断页保未知。缺采样、缺 Usage、未结清分别记录。正式分母、时窗或终态条件未齐时沿原 WAITING_SOURCE／NO_DATA。 |

<a id="test-java-03"></a>
### JAVA-03 原用例执行包

唯一交付负责人：Agent-2；一般独核：Agent-3。代码供给与必要交互沿[本包合同](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#java-03)；不按同一输入为源、消费者、复核者各开一套母案。

原用例映射：OBS-MIG-02/03/05/06/07/08/09/21及原P07；GenAiModelMeterTest、GenAiModelAssemblyTest、OtlpMetricIngestTest、OtlpSourceSeriesIsolationTest。

必须满足：原Usage/实际MetricData或PB、Fact和Query按同输入与窗口一致；一次Agent两次LLM一工具三个分母分别核，失败/取消/重试及双源重投不多算。Tool提议不是body，采样Span不是可靠计量分母。

必须能判失败/未齐：GenAiModelMeter当前只有duration，未证Token不写齐备；无Usage不补0，不估算冒真实值；余额SSOT路径不强造query_balance工具Span，B7-37正控须真实触达工具。

1115 原P07 native准入定向回归（沿JAVA-03，不新增母案）：复用真实1a4b原生正向源及既有Parser/Factory/Catalog/MetricQueryPort，在私有临时目录/内存H2核AGT020累计1/1查询1及精确重收；AGT021须在通用单位换算前拒绝错scope、原生unit、producer、agent、scopeVersion、额外身份tag、缺agent（不能由fixedtag默认补真）、未获资格error result、非CUMULATIVE、零start、非TIMER，非法点零Fact。有效Agent count1/sum5603.367901及14桶13界精确、查询均值及重收守恒；Model合法秒换算不变为必需正控。候选overlay组件、完整fatJar装载、私有版本文件部署、server/API/UI及正式门分别报，不用组件代部署；原历史时间STALE不造FRESH，P50/95/99只签桶估计。原15/新5接缝/62503完整Jar ContextRunner3组件已47d3限定收，私有.2文件目录/3点FactQuery重收已d214限定收，实际HTTP/UI另窗，广义失败取消重试实际来源仍未签。 独立复核补门：不能只按原始指标名调用native guard；原名、canonical名及目录回退所有解析到该Java native AGT021的路径均须相同校验，canonical合法正控和错scope+s/错producer等负控须覆盖。首7974候选在这两个新增实证负控失败，15项绿不代表guard闭合。 修订c87及离线消费的限定接收不擦首7974/baa288 FAIL，不代正式状态。

<a id="test-java-04"></a>
### JAVA-04 原用例执行包

唯一交付负责人：Agent-2；一般独核：Agent-3。代码供给与必要交互沿[本包合同](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#java-04)；不按同一输入为源、消费者、复核者各开一套母案。

原用例映射：OBS-MIG-15/21/22及原P07-UI/D64；沿现有scalar与查询/授权用例。

必须满足：同ID/单位/窗口/系统的源事实、API和页面一致；空白/布尔/数组不冒0，合法0可见，陈旧/缺数显式，错域及撤权拒绝。

必须能判失败/未齐：聚合有数不外推逐问；没有原计量资格不因页面可读转PASS。

<a id="test-java-05"></a>
### JAVA-05 原用例执行包

唯一交付负责人：Agent-2；一般独核：Agent-3。代码供给与必要交互沿[本包合同](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#java-05)；不按同一输入为源、消费者、复核者各开一套母案。

原用例映射：OBS-MIG-12/18/22及D73/D89/D97原案；SessionEventIngestServiceTest、SessionEventIngestConcurrencyTest、SessionEventIngestCanonicalIdentityTest。

必须满足：同会话多轮关联各自Trace；重传/乱序/跨attempt/跨system不重复事实或结算；零采样仍有可靠事件。成功率须可信出生/终态和完整覆盖，缺分子/覆盖保持NO_DATA。

必须能判失败/未齐：不把Span end、HTTP200、模型话术或停机期限推成业务成功/取消；超时/未知保原claim与原状态。

<a id="java05-root-compat-tests-1115"></a>
#### 1115 当前银行 Root 兼容的受影响验证

1116并行职责补记：阶段2独立输入授权/浏览器协调/结果采集模块由Agent-4实现，私有目录E:/CodexScratch/1101/agent4/phase2-single-input-1116/；Agent-3保整栈controller/原Job/收尾及一次接入，Agent-2保真实推荐click/唯一peer。只复用本节原断言，不增加正式分母，不重跑未变27/14/Root5/DDL。阶段2单元只验证模块机制，真实输入/SDK/ACK按准确新manifest和活prefix另验，当前NOT_RUN。

组合现行证据：A2 b58a/69e仅接收e1a1源码/制品及16安装拒绝门；真实同实例正向epoch/银行/HTTP ACK/EOF仍NOT_RUN。下一精确receiver8a110只验HMAC cohort接收，不代62503或local-read页面证据。[接收端裁决及排期](E:/CodexScratch/1101/agent1/java-resume-1115-025110/combined-source-accepted-receiver-selection/receipt.json)。

组合装配新增门：同实例facts→admission→executor、重复/迟到配置在body前拒绝、defaultoff及Spring导入唯一性；不复跑未变SDK/旧27/14。一次真实输入才核epoch余量/TTL、同Task/event/digest的真实末batch ACK、pending空/inflight0及关闭无新send。当前均NOT_RUN，不由两个旧组件peer拼签。[装配裁决](E:/CodexScratch/1101/agent1/java-resume-1115-025110/bank-cohort-assembly-decision01/receipt.json)。

持久结构范围补正：私有Root facts、coverage及parent:*键/字段是本次已批准的新增差额。保持的是公共SPI、既有SDK Task JSON/序列化与pending裁定合同，不是完全没有持久结构变化。Rootsource默认off不表示callback谱系实现没有变化、全Redis写零或普通Query/P05兼容已被14纯unit证明；这些行为按受影响Journal/Query/P05及真实Redis门核验。私有字段/键、开启条件和新namespace须随组件候选列清，不迁写旧epoch/队列。

本段沿原D73/D89/D97及OBS-MIG-12/18/22，不增加正式分母。A3交源/组件/制品/银行接缝，A2同包唯一peer及原平台消费；历史执行不能代新候选。门状态按本页现行结果分别记录：Gate03只接收受控SDK/Redis最终持久态，真实银行、相关回归及平台派送/ACK等未覆盖门仍NOT_RUN。

| 层/触发 | 复用或补充的必要断言 | 可失败判据与下一层 |
|---|---|---|
| Runtime差额单元 | 复用TerminalDeliveryPipelineTest的waiting/resume一birth一terminal、缺源重查不重执行、contradictory Source不成功、failure匹配typedSource、事实存储失败不阻业务且不补birth；Journal原lastExternalInput续链 | 缺可信出生/终态、冲突覆盖或重复执行即失败；只证明组件，不签currentbank |
| 直接相关回归 | 新候选执行当前QueryMvcControllerTest、LegacySdkQueryStreamTest及P05RootDeliveryTest实际受影响方法，保Query与ordinary持久/SSE行为 | 私有模块定向回归，无关历史全矩阵不重跑；发现实际影响才扩大 |
| 银行默认关闭 | 原DirectCore路径/Host一次/owned输入一次；无Root组件时沿现役行为，不新增Root/模型调用 | 默认行为变化、二次openOwned或二次Host失败 |
| 启用装配负控 | 缺ROOT owner/typedSource/版本/scope在Host前拒绝，无fallback；双owner或迟到重绑拒绝 | body/模型调用必须0；合法生产fail-closed不是fixture提前HOLD造绿 |
| 真实生产调用接缝 | SDK RequestHandler→真实A2AAgentExecutor/ROOT TaskStore→同Host一次，原boundary/typed decision/task/generation/inputId与银行inputExecution一致 | 用真实生产SDK链和独立计数；不得mock业务决定/伪造ACK或settlement receipt |
| 最终owned输入转换 | 银行专有ProtocolAdapter先super转换，真实fresh/contextnull req上openOwned恰一次并attach；SDK defer受控wrapper保持原ownerToken/同req，Host原requireExecutionOf通过；当前owned通用open仍拒绝 | 非空context/foreign owner/替身req或metadata身份/恢复callback在Host前拒绝；不清context、不再openOwned；实际Spring唯一装配及一次Host必须证明 |
| 持久/SSE与导出 | 无同输入durable receipt不发成功SSE；Root观测写失败保业务容错/缺数；导出冻结同bytes、匹配digest ACK才派送结算，失败保pending不改SDK裁定 | ACK≠SDK结算；缺源/矛盾保UNKNOWN/NO_DATA，禁止因关停补成功 |
| 真实typedSource读取 | 银行组合只读同一SDK实际outbox，原producer/owner/session/input/event/sequence/schema/权威决策字段齐；正控由真实settlement写入 | 投递PENDING/SENT或HTTP202不能代decision；缺字段/错路径/跨输入拒绝，fixture Map只算机制测试，不冒真实来源 |
| 最后派送/关闭 | 真实poll→send的同batch/digest/attempt及ACK/outbox状态能关联关闭出口；正向ACK后结算/无在途关闭，与RETRY/pending/未知关闭分别核 | close仅shutdownNow或JVM0不能代ACK/清空/EOF；不在close补seal/终态，无回执保缺件/原队列；这是组件/原件门，实际HTTP与关停仍须具名窗 |
| 新制品装载 | 独立版本实际Jar核新增/改变及保留条目，实际加载当前owned APIs/选定SPI/Root API/配置默认off，禁旧c666混装 | 八SPI同字节不代全ABI；classpath overlay只算组件，兼容完整Jar另记 |
| 具名运行窗（后置） | 新当前银行候选一次normal输入，原task/generation birth-end持久源→同event平台ACK/lastdispatch→真实收尾；采适用请求/响应与冷读 | 必须新A1票/隔离资源/额度，当前NOT_RUN；不以组件或旧独立SDK分支绿签当前银行，也不代CANCEL/30m覆盖/Full |

私有编译、无监听装载/适用单测连续执行；需要新Redis/HTTP进程时先具名组件票，实际业务/模型/浏览器票另列。第一进展检查点20:00；A3交精确修改范围、真实argv/exit、候选/内嵌/配置、逐门状态与原件。只在真实风险或原准出要求下扩大fresh/整栈，不因单个功能重复全量。

<a id="test-java-06"></a>
### JAVA-06 原用例执行包

唯一交付负责人：Agent-3；一般独核：Agent-2。代码供给与必要交互沿[本包合同](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#java-06)；不按同一输入为源、消费者、复核者各开一套母案。

原用例映射：原M1-H01/H03/H04/H07、B7-42/44/46/47；需要检索时由JAVA-02承接H29，不重复计任务。

必须满足：实际账户/币种/客户范围→原SSE→同一手机入口一致；产品code、知识版本、引用和原检索阶段可追溯；EMPTY仅在实际检索发生时成立，fallback与失败分列。

必须能判失败/未齐：缺产品来源不重建RAG、不从最终HIT反推原vector；账户安全是必要门，不因后置UI而跳过。

<a id="test-java-07"></a>
### JAVA-07 原用例执行包

整包归口负责人：Agent-3。银行及组合入口由Agent-3交付、Agent-2唯一独核；平台及浏览器操作件由Agent-2交付、Agent-3唯一独核。Agent-1只排期、共享接收及证据范围复核，不接管E2E、不追加第三通用复核。代码供给与必要交互沿[本包合同](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#java-07)；不按同一输入为源、消费者、复核者各开一套母案。

原用例映射：原M1-H01～H07、四场景矩阵及适用OBS-MIG；不把本包标签计入正式94或25个补充用例分母。

必须满足：四场景×四信号逐适用门列结果，真实LLM与实际推荐项/选项点选、原请求/同轮终态/API/页面/冷读互证；手工与自动分开。P05/P06专项不互签，原母项尚缺必需门不报全PASS。

必须能判失败/未齐：来源/候选/入口前缀未齐不开整窗；失败只补受影响门，不为每个小修重跑全四场景，更不反复复制依赖/冻结包。

1115 当前实际操作与补门沿原JAVA-07用例，不增正式分母：Model页面先核本run原timeUnixNano字符串/BigInt推导的闭5分钟桶、同ID/单位/实际值，再核Session当前详情与Trace标准树；未启DIAG/Usage/可靠Root各保原状态。不得把同步first-chunk显示值当wire/streaming TTFT。

R2_NATIVE_UI_CAPTURE_SETTLE_01的启动编排与UI断言分层：UIidentity、backend启动、实际ready/余预算与原operator须在同一有界本地控制入口连续执行，不交回模型。后继05按具名裁决只将UI总租期150→180秒，controller同算180，浏览器启动余量125秒和采集90秒不变；须有实际身份/时序原件，late ready不得补准入。04在余124.965/ready=null时browser0正确失败，05实际余166.590501且ready才一次启动；旧失败与03导航FAIL分别保留。原图/API/DOM逐目标核，组件、CLI/marker0不代真实用户结果，不拼旧Full。

R2_NATIVE_UI_CAPTURE_SETTLE_01仅补采集等待：Logs须等精确当前traceId和sessionId过滤API完成、当前记录可见且相关加载结束后截图；点击当前行Trace/Session按钮后，只接受点击之后发起并返回的对应目标path/query响应，且目标详情当前ID及内容可见、相关请求已结算。前一路由仍在飞的Logs响应、仅URL含ID、壳层DOM、HTTP200或responseIdentityHit旗标均不能代签目标渲染。4documentLoads与3SPA分别记，目标缺件按实际FAIL/NOT_RUN，不刷新/补POST求绿。

最小补门复用本轮真实输入的闭合DB与已冻backend92d/frontend56a5，只Logs顶页及必要三SPA/三图；新票具名，0新Bank/Collector/LLM，原native窗保PARTIAL，UI-only定向绿不能拼成旧Full通过。原四场景母案、人工七问、权限与来源专项不随该补门升级。

<a id="test-hold-01"></a>
### HOLD-01 原用例执行包

唯一交付负责人：Agent-3；一般独核：Agent-2。代码供给与必要交互沿[本包合同](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#hold-01)；不按同一输入为源、消费者、复核者各开一套母案。

原用例映射：原P05完整响应时间线/辅助完成测试方案及p05_timeline_test/p05-sse-window-driver。

必须满足：沿原五层合同；同epoch单调时间可比较，缺源保缺，浏览器到达与实际绘制分开；THINK/Replay各有真实来源。

必须能判失败/未齐：源未齐只整理原件/详设，完整母案不重跑；LLM/Trace duration不充首字或绘制，delivery attempt不冒业务重试。

<a id="test-hold-02"></a>
### HOLD-02 原用例执行包

唯一交付负责人：Agent-2；一般独核：Agent-3。代码供给与必要交互沿[本包合同](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#hold-02)；不按同一输入为源、消费者、复核者各开一套母案。

原用例映射：原EVT-10/P06及OBS-MIG-13；run_p06_contract_suite、p06_span_layers_collect、scope inventory。

必须满足：逐执行scope/identity/attempt/phase与独立ledger、出口、Collector、接收、持久逐ID核；生产者独立证据不能来自同一Span导出结果。

必须能判失败/未齐：缺ledger/spec/有效双路保持WAITING_SOURCE/NOT_RUN；不能靠preSQL5/5、总数相等或轮后spec求绿。

<a id="test-hold-03"></a>
### HOLD-03 原用例执行包

唯一交付负责人：Agent-3；一般独核：Agent-2。代码供给与必要交互沿[本包合同](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#hold-03)；不按同一输入为源、消费者、复核者各开一套母案。

原用例映射：原SCT-05/06、P02/P04/P09及相应银行安全用例；需要P06的子范围仅按D06门选用。

必须满足：沿原确认/取消/拒办/恢复及唯一回执合同，模拟与真实办理分列，未知副作用须先裁定。

必须能判失败/未齐：未知资金状态不重试；缺规则不编造拒办；缺真实制品不以旧JAR或模拟成功代签。

<a id="test-hold-04"></a>
### HOLD-04 原用例执行包

<a id="reason-02-local-demo"></a>
#### 1122 REASON-02 本机 Demo 验收

- 定向组件验证复用已有输入和前端入口。同一 Trace/模型 Span/调用只认领一次，完整接收后指定测试会话能读。错 Trace、会话、未完响应、重复输入和关闭后的读请求保持拒绝。
- 本机组合步骤固定 1119 制品、回环端口、合成推荐和独立运行目录。先用可控供应商响应走实际接线验证，再在就绪窗口发一次真实合成理财推荐。实际 Trace 对应模型 Span 能在页面临时显示供应商返回的原文字段。缺真实字段按现场记录，组件数据不替代实际请求。
- 页面关闭、会话退出或到期后清空。文件、日志和数据库仅保留所需关联标识、计数与摘要，原文留进程内。已有生产治理用例独立保留。

- **本机组合（TEST_ONLY，1122 14:51 SGT）通过**。一笔合成推荐，4 次回环模型 HTTP，0 次外部模型调用。实际 Edge 从 Trace 瀑布选中同一次推荐的模型 Span，认证读取 46 个 UTF-8 字节，SHA-256 与采集侧一致，关闭抽屉清空。
- **单次真实模型（1122 15:17 SGT）**。SenseNova HTTP 401，外部请求 1 次、重试 0 次。真实原文、浏览器与截图均 NOT_RUN。16:12 SGT 按指定 E/1119 来源复跑一笔，SenseNova 仍为 HTTP 401，重试 0。复跑也未进入真实原文页面。同配置直连 curl HTTP 200。离线诊断确定本机转发把 options 对象格式化进 Bearer。修正后用模拟 HTTPS 验证默认传输构造的 Authorization、固定 URL、原请求和 SSE；A1 独核 5 组通过，真实整栈仍 NOT_RUN。
- **本机复现**。默认执行合成演示。加 `-CheckOnly` 只核冻结制品和回环端口。运行退出时回收本次进程，从 `run-receipt.json` 找到 Edge 结果和截图。

  ```powershell
  pwsh.exe -NoProfile -File "E:/worktree/1101/agent1/reason02-local-demo-producer-1122/tmp/test/reason02-local-demo/Run-Reason02LocalDemo.ps1"
  ```

唯一交付负责人：思维链；一般独核：Agent-2。代码供给与必要交互沿[本包合同](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#hold-04)；不按同一输入为源、消费者、复核者各开一套母案。

原用例映射：原REASON/RAW/UTR用例与OBS-MIG适用来源子范围，非新增正式案。

必须满足：原UTR-01～25及RAW硬门；公开/未公开、原文/摘要/事后解释分栏，字节/期限/撤权/不持久化沿原合同。

必须能判失败/未齐：供应商/权限未齐不反复探测求摘要，不用合成替真源；普通Java四信号不全局等RAW。

<a id="test-hold-05"></a>
### HOLD-05 原用例执行包

唯一交付负责人：Agent-3；一般独核：Agent-2。代码供给与必要交互沿[本包合同](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#hold-05)；不按同一输入为源、消费者、复核者各开一套母案。

原用例映射：原P10 A01～A12、FE-11、曝光/长流与性能用例。

必须满足：按原P10/FE-11/业务漏斗合同；A03 API对API200ms、同栈API对DOM1500ms门保留，实测失败不改等待社区。

必须能判失败/未齐：缺原响应不补造；装Meter不保证性能；全外观对齐和真实订单不挤入基础供数。

<a id="test-hold-06"></a>
### HOLD-06 原用例执行包

唯一交付负责人：Agent-1；一般独核：按原案指定一名未参与实施者。代码供给与必要交互沿[本包合同](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#hold-06)；不按同一输入为源、消费者、复核者各开一套母案。

原用例映射：原CAR-11、P11/P12、历史来源核查；94=85PASS/2FAIL/6NOT_RUN/1SKIP为原账本口径。

必须满足：历史事实有原件才闭；新运行仅签新候选。正式94各案沿原结果/原门，不将包数或组件数换成PASS数。

必须能判失败/未齐：无新原件/候选差异不循环跑旧FAIL；渲染/驱动UNKNOWN不归SDK；来源缺失不因本计划消失。

### 计量与来源的可失败判据（复用OBS-MIG-21，不新增父案）

在明确同一Agent执行边界的一次调用中，用两次实际LLM调用和一次真实工具body分别核模型数、工具数、Agent数。输入/输出Usage必须来自对应真实响应；流式只在实际获得有效Usage时记录，缺失/取消未获Usage不补0。传输重投不得重复计量，实际模型重试按原调用/物理attempt合同分别留源，不能混成传输重发。

Agent整体耗时按实际开始/结束的同epoch单调边界，不能用单LLM、服务端turn、子步骤耗时之和替代。父子Agent、重试/恢复是否纳入该Agent必须在所选原案/来源合同明确后验，不在本批暗改其计量分母。Agent名字标签不等归集完成；缺真实归属/结束只能签缺源呈现，不能签Agent整次计量。

模型RUN-005保原桶/单位门，Token沿RUN-011/012，工具沿AGT-020原资格；RUN-002是server turn耗时，不拿来签Agent整次耗时。Agent专属目录落点若现有映射没有，按D03在原任务范围先裁明，不能临时造ID、把业务分母替换为Span，或借本次文档降低原P07门。

### 一次可执行入口与结果交付

JAVA-07负责人复用既有driver/coordinator/browser helper，交一个候选入口（本身仍是剩余交付，不声称已存在可用新入口）：读取同一候选/用例/配置和受控凭据引用→启动/真实身份/ready→最多原案批准输入→原件/ACK/API/页面→银行停发、在途/派送、Collector排空、平台冷读→按owner清场和逐案结果。平台独立包由A2使用稳定子入口。启动、判据、清场均不靠多个Agent在窗口内逐步发命令。

运行前冻结实际执行命令、参数与模型预算，不把本文测试类名当已运行命令。新候选的package/装载/真实E2E必须有实际原件；本轮只做文档表格/链接/ID/角色/依赖一致性检查，不触发任何SUT测试。


> **1115研究接入清单已更新，继续暂停**：当前11项（5P0／6P1，4新增／7增强），原17个OJ编号保留处置；OJ-09/10/12移出上游接入前置，OJ-15合入OJ-03。上游产品自带查询／报表不作接入条件，我方平台原查询／展示验收保留。分类、顺序及原门边界见[现行接收裁决](../../plans/1112-可观测移植社区依赖与自研补源裁决.md#oj11-platform-intake-1115)。本次不改任务状态／owner／原准出门，不启动实施或验证。



<a id="java-recheck-tests-1115"></a>
### 1115 复核后的最小验收批次（仍NOT_RUN）

执行范围及估时沿[七包复核/R1～R3](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#java-package-recheck-1115)。R1先受影响实包装载/DI、execution8首持久前身份与隐私正负控和统一入口前缀；通过后才验同会话两轮只读余额（业务POST≤2、重试0、LLM0、资金0、RAW0），逐输入核日志/Trace/Session、完整ACK、派送/冷读/API/浏览器及清场。它只签确定性链子门，不签模型指标或四场景母项。

R2沿原P07/OBS-MIG-21逐ID验duration、真实Usage/Token、首有效输出（RUN-004/P07-LAT原门）、实际tool body与Agent同run归属/整体耗时。此前冻结候选NativeExecutionMeter.firstOutput为空、GenAiModelMeter仅证duration是历史状态；1115当前已采Model Token/耗时原点及新8dd Tool/Agent持久原件，按本页顶部actual10/current来源与逐项独核登记，不再据旧描述重开发Meter。当前累计Token仍不等独立逐call Usage，原目录/单元绿仍不签缺失的原生资格。先组件/真实协议再定向真实模型浏览器；无Usage保持缺数，Agent整体时延不冒用RUN-002。JAVA-05的可靠覆盖/业务分母沿原独立门。R3才按适用前置核四场景，人工七问另记；原94/25案及所有原母门不删、不合并结果，失败只定向重验实际影响范围。

<a id="four-signal-acceptance-1113"></a>
## 1113 四项最终效果验收对齐（定义更新，当前不开窗）

**Agent基础门与Usage边界**：同一Agent执行身份下核输入/输出Token归属及归集、整次总时延，不能以单LLM或工具耗时、子调用耗时相加、只有Agent名的标签替代。高级Token分布/P95不作本次新增基础前置，原P07桶/公式/SLO不撤销。OpenLIT1.45.0 agent_context只设名，framework duration默认未带Agent名；部分LangChain缺Usage路径会本地估算Token。只有独立供应商原件能证明的Usage才准入真实计量，估算/未知来源只作明示诊断，不冒充供应商Token或真实零。先复用现成LLM采集器及现有执行边界，确需框架桥接才列窄适配成本；新运行组合仍NOT_RUN。

**原用例映射**：OBS-MIG-21的一Agent两模型一工具子场景核三个分母、同一Agent Token与整体时延；OJ-14归已有Meter管线验证（Agent-2主责、Agent-3供源），具体失败才定向社区。OBS-MIG-20保NOT_RUN并标OJ-17可选P2，从当前SDK准入前置排除；不删历史ID，不增正式分母，不启动任何验证。依据[逐项复审](../../reviews/observability/Agent指标分层与17项需求逐项复审-1113.md)。


依据[主方案四项合同](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#four-signal-alignment-1113)和[72设计](../../specs/observability/design/72-openJiuwen七仓AI业务可观测整合-开发详细设计-0927.md#four-signal-design-1113)。原用例ID、正式94分母、判据和历史结果保留；本节是既有用例的验收映射，不新增整包强制回归或新结果。所有新候选/新路线未执行项为NOT_RUN。

| 四项 | 复用用例与最小正控 | 必须能失败的判据 | 执行／独核 |
|---|---|---|---|
| 日志 | OBS-MIG-14/19/22/23及既有AppLog门；同会话两真实轮，wire→持久→授权查询/页面 | session不能充trace_id；无Span不造ID，跨线程/轮清理不串，未知/部分身份拒绝，原隐私/默认关闭和冷读保真；HTTP200不代内容正确 | Agent-3银行源；Agent-2平台，运行者以新票具名、另一线独核 |
| 指标 | OBS-MIG-02/03/05～09/12/15/21及原P07/D73/D89/D97；先现有Model/Tool Meter、标准接线，条件派生另案 | 原Usage/真实body计数与MetricData/Fact/Query按ID单位窗口一致；缺Usage不是0，失败/取消/重试和双采集/重传可核；Agent count/duration、按名Token、单次总Token三个合同不互签；可靠分母不由Span替代 | Agent-2计量/消费主责，Agent-3真实边界/原件，另一线独核 |
| Trace | OBS-MIG-01/04/10/13/17/19/22/23及原native诊断；真实Root/模型/工具ID、历史查询 | 装载错误/跨system拒绝；同名并行/重试不串，缺父/边显示不完整，不把定义图涂成实走；P06缺独立ledger/spec不签四层完整性 | Agent-3执行源，Agent-2平台；原P06/EVT-10负责人不变 |
| 会话 | OBS-MIG-12/13/18/22及原生命周期/恢复门；两轮及重投、冷读 | 独立生命周期→outbox→ACK→投影逐ID守恒；跨attempt/乱序不多算，不以Trace OK推业务成功；零采样不抹事实；历史查看不证明资金恢复/分叉 | Agent-3发射，Agent-2幂等/投影，Agent-1只协调与复核安排 |

**增量验证原则**：先核原件的源码/配置/依赖/输入/判据覆盖。未变且适用的组件、包级检查、平台查询、共享RAG子门直接引用；候选或组合接缝变化才补受影响检查，不能用旧组件绿签新整链。文档更新本身只做链接/表格/ID一致性检查，不触发Maven/npm、DB、Collector、模型或浏览器。

恢复后由本线执行真实LLM＋浏览器四场景；另一线独立核原件。自动化/确定性无LLM、人工七问、正式准出分别记；推荐问须实际点击原入口和选项。主Agent-1不接管各线开发/E2E。Python→Swarm→Studio只选择该阶段差额，不能复制Java结果或把全部OBS-MIG用例设每窗前置。

> **1112 来源准入补充**：新增风险按[可观测移植补充用例](Jiuwen-Java可观测移植-来源准入与等价性补充用例-1112.md)选择受影响项验证。重点区分社区原生、进程内适配、span 派生与持久事实；先核 ABI/真实接缝、计量 owner、执行身份及覆盖，缺前置停止母项求绿。新用例全部 NOT_RUN，不新增正式分母，不替代原 P05/P06/P07/P10 或已签运行票。

本页更新执行顺序、跨线交接与最小观测判据。沿用现有 M1-H01–H07、D73、D89/D97、P10 A01–A12 的原适用范围与判据。本页索引不新增正式 94 案，不转签历史结果。四场景 `PARTIAL`，FE-11 `NOT_RUN`，A03 `RED`。本轮未开新窗。

| 执行单元 | 操作与对照 | 判定与原件 | 交付线 |
| --- | --- | --- | --- |
| M1 账户余额 | 固定候选和模拟账户，首页点击查余额，复用适用原件。校验实际账户读源与唯一同轮终态。 | 原请求、工具、会话、Trace、日志和指标按同轮关联。失败态、空余额与真实零可区分。 | JAVA-07唯一交付Agent-3，独核Agent-1；银行准备沿JAVA-06，A2提供既定平台消费；人工由实际操作者执行 |
| B7-37 余额工具同轮归属 | 固定 Workflow 和只读隔离 SQLite，公开银行 HTTP 各跑一次自有余额和跨账户拒绝。通过实际 Collector 留存两个原 Trace。 | 正控的 SSE 金额与 SQLite 一致。SSE 的请求、turn、session、Trace 连到本地 Graph Journal 和工具节点执行 ID、Span。负控保留入口 Span，查询工具执行为零。deterministic 路径缺真实 attempt 时保留空值。平台认证钻取另验。 | JAVA-03唯一交付Agent-2，Agent-3供真实工具执行/银行入口并独核其消费；不伪造余额SSOT工具 |
| M1 理财推荐 | 固定最小在售目录与受控风险输入，首页点击推荐，允许必要多轮。 | 推荐候选数只等于真实工具出口数。关联原产品工具、回执、四信号与页面。支持交互与证据已足即可。 | JAVA-07唯一交付Agent-3，独核Agent-1；银行准备沿JAVA-06，A2提供既定平台消费；人工由实际操作者执行 |
| M1 产品解读 | 正控固定「稳利宝稳健版」及 SKU `WLB-WJ`，两栈用同一手机入口。H04 保留菜单操作原件。H07 负控手输「解读 活钱A ETF的收益」，逐问核实际路由。 | 正控留检索和业务结果、知识版本、文档 ID、SSE 与平台同轮键。负控仅在真实进入 RAG 且检索为 `EMPTY` 时签无命中。目录回退、供应商或连接失败各自登记。 | JAVA-07唯一交付Agent-3，独核Agent-1；银行准备沿JAVA-06，A2提供既定平台消费；人工由实际操作者执行 |
| M1 受限模拟转账 | 用独立身份、模拟 Core、隔离版本及明确授权，从首页进入原会话并完成合法模拟。 | 同 operation/attempt 的唯一模拟回执和可信私有终态。重复、断流与超时仅按原合同判，旧 pending 不进入本轮。 | JAVA-07唯一交付Agent-3，独核Agent-1；银行准备沿JAVA-06，A2提供既定平台消费；人工由实际操作者执行 |
| M1-H01–H07 人工 | 依次从首页点余额、转账、理财产品、理财收益四问，再手输「转人工」「天气」「解读 活钱A ETF的收益」。需要追问时留在该会话。 | 保存实际手机操作证据。逐问记录业务状态、系统、请求、turn、session、Trace 及适用信号。自动浏览器结果单列。转人工与转账分开，H02 初次待输入单列。 | JAVA-07唯一交付Agent-3，独核Agent-1；银行准备沿JAVA-06，A2提供既定平台消费；人工由实际操作者执行 |
| 四场景 × 四信号 | 每个场景分别读取原采集、平台持久层、认证 API 与页面；同轮按实际 producer/request/session/trace/span/attempt 对账。 | 查指标缺值、错系统、丢轮、串链、错终态、工具错挂、日志钻取。指标目录、整窗库存和 200 不独立判绿。缺真实来源按 `WAITING_SOURCE` 或 `NO_DATA`。 | JAVA-07整体验收Agent-3收口、Agent-1独核；JAVA-02/03/04/05平台子包由Agent-2交付，不另起重复母案 |
| B7-59 授权播种 | 私有 H2 含三演示账号、白名单内外系统、人工 grant、另一账号的 `manual-seed` 哨兵。脚本连续执行两次，先查实际 `auth/me` 权限及 `readableSystemKeys`。 | 仅收回批准账号的白名单外旧种子行。保留人工 grant 和哨兵。许可查询 200；有权限无系统时显式查询 403、跨域详情 404；缺读权限 403。固定源码/JAR/库 SHA 和回收回执。 | 并发 Agent-2 |
| D73 / D89 / D97 | 保留已验隔离结果，仅按候选变化补银行真实发射、归属、冷读或迁移子门。 | 缺可信终态不得从只有分母或平坦样本补零，沿用同 Root 两输入、跨桶全失败和缺覆盖原负控。 | 并发 Agent-2 |
| D97-DEC-STOP-01 正常停发 | 实际银行请求在受控对端保持在途，调用获准本机停入入口，再发一条晚入请求。释放原请求后核银行停发回执和 sender journal。 | 晚入 503 且未被接收。原输入字节 SHA、request_id、run／scope／PID 与持久结算、sender 正常封尾一致。准入封口、在途完成、封尾和回执观测时间各自核对，封口时间不能代替在途完成。 | Agent-3 银行，Agent-2 独立读取 |
| D97-DEC-STOP-01 失败与权限 | 分别运行在途超时、强制离场、回执路径不可写、默认关闭和缺错 token。重复同一获准停发请求。 | 超时及缺回执不判正，强退只证进程离场。不可写返回失败，关闭 404，缺错 token 403。重复请求回同一回执，超时后的迟到完成不升级原回执。 | Agent-3 银行，Agent-2 独立读取 |
| D97-DEC-STOP-01 runner 接入 | 在私有 runner 读取新银行停发回执，再核实际首跳、Collector 下游排空及冷读。交换 run、scope、PID、输入 SHA 或 sender journal 作负控。 | 新银行回执和旧聚合 proof 保留来源。错绑定拒绝。私有银行及 runner 子门按实际证据登记，完整 P05 需冻结实际驱动和各层同轮原件。 | Agent-2 runner，主 Agent-1 排共享窗 |
| D97-OUTBOX-01 末次派送 | 同轮一次只读请求取得持久 terminal event，另置较早的无关 pending。封口后在 9 秒总预算内等待在途结算并按目标领取，分别测接受、重复确认、超时、拒收、错绑定与重复 stop。 | 按 receipt_event_id、sequence 核目标，持久原 SHA、独立实收 HTTP 字节 SHA 和幂等键一致。旧行保持字节与尝试次数。有效 202 或同字节 200 DUPLICATE 按完整真实 ACK 记。业务字段变更 409，仅格式变化仍可能返回 DUPLICATE，实际字节差异保留。响应头或首字节早到且完整体超预算时仍应超时。保留 claim／lease 及未证状态，重复 stop 回首次结果。平台按同 event 验唯一事实及会话，Trace 封尾单独核。 | Agent-3 银行，Agent-2 独立消费 |
| D97-OUTBOX-01 接收兼容 | 比对默认关闭时的受控停发与显式启用。分别施加在途等待中断、回执写失败、并发和重复 stop，另核配置前置及新包实际内嵌 SDK。 | 关闭时保留旧等待和异常 503 再请求语义，无末次派送。开启时只认同轮唯一目标，九秒覆盖等待和派送，重复异常回首次 503，无额外领取或 HTTP。固定 Workflow 专属 SDK 实际解析与唯一内嵌 SHA，历史窗口和既有 pending 零重发。 | Agent-3 私有 R4，主 Agent-1 接收复核 |
| D97-AUTH-01 首次改密 | 固定平台制品和原冷 H2 私有副本，实际登录后先查 Trace，再走首次改密与重登。另用错域 VIEWER 和匿名请求对照。 | 改密前 403，重登后 200 且 Span ID 与冷读逐一一致。角色、权限与域保持原绑定，错域 404，匿名 401。原窗、私有复验及正式 P05 各按证据登记。 | Agent-2 平台，主 Agent-1 复核 |
| P06 / P07 / P13 | 开窗前核 SDK 独立执行账本、逐轮 scope、双路行和 schema v2 spec；P07 与 P13 分别核真实工具/模型原件和历史身份。 | 缺输入停在取证。P06 保留五轮 preSQL 5/5，oracle 仍 `NOT_RUN`。禁止用结果倒冻 spec；AGT-020 按 `WAITING_SOURCE`。 | 分别归HOLD-02 Agent-2、JAVA-03 Agent-2、HOLD-06 Agent-1；源仍由原实施主责供给，不统一交给Agent-3 |
| P10 / FE-11 | 低优独立窗口。固定 JAR/nested、UI、DB、平台、Collector；v2 绑定原字节和 owner 端口。按原案补 ON/OFF、两栈 PL、认证四信号及 A01–A12。 | `0240` 每栈 22 EQUAL + 2 N/A 按历史闭包复用；历史 OFF 缺原业务回复。关态比较要有可区分的原工具值，余额只计稳定性。A03 API↔API 200 ms、同栈 API↔DOM 1500 ms，保留默认冷启动红灯。 | 并发 Agent-3，资源后置 |
| P11 / P12 | 升级、回退、发布与终审分别按原案及各自冻结候选执行。 | 缺前置保持 `NOT_RUN`。正式原账本 94 = 85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP。 | 主 Agent-1 按原案准出排期与独立复核 |

各执行线维护专项用例与结果，并向实际消费方交原件。最低字段为原案 ID、候选及配置 SHA、命令和真实 exit、完整原响应、实际加载、资源回收与未跑项。跨线验收由双方互验。两份共享总表按写入时段串行同步，正式结果按原合同独立复核后写入。主 Agent-1 接续共享登记时段、待签事项及 P11/P12 协调。手机银行前端源码更新在 `D:/GitHub/mobile-ai-bank-ui`，主线接线、原件与准出记录在 1101。[交接-01 裁决及原件](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#1110-交接-01-收尾与下一写入时段)。

相关原合同见 [M1 人工七问](../../plans/Jiuwen-Java高码-M1四场景最小观测基线-1106.md)、[最终接收](evidence/jiuwen-closure70-final-intake-1110.json)、[正式用例](Jiuwen高码银行业务验收载体-测试用例-1014.md) 和 [P10 A01–A12](Jiuwen-Java高码-P10真实双栈同数据对照-测试方案与用例-1104.md)。两套 1102 保留原证据，当前执行归口 1101。

## 1111 合批实机验证登记

按[具名验收排期](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#1111-具名验收排期)接原案子门；当前两窗均仅预留、NOT_RUN，收到启动票后各主责线执行，实际验收不由主 Agent-1 包办。已有反例和历史原件保留，不要求在正向窗无理由重复全部负控。

| 窗口与原案 | 实际执行和原件 | 可失败判据与范围 |
| --- | --- | --- |
| W1 D97-OUTBOX-01／D97 | 从冻结新SDK／R4银行及修后平台启动，一次确定性只读请求；封口、目标末次派送、实际Collector输入及输出原字节和完整ACK、会话持久冷读、认证浏览器逐跳核对。新配置日志按实际可用开关采集。 | 验实际加载及唯一内嵌SDK，run/session/turn/attempt/request/trace按原合同关联；旧pending不重发；目标HTTP原件、ACK和银行持久SENT互证，Collector两跳原字节分别留存及核SHA，不能以digest替原件。同轮会话和Trace、受控关停／排空及资源释放独立核，不把单跳通过写整链PASS。LLM调用0，仅传输和页面子门。 |
| W1 OBS-4SIG-SESSION-404 | 使用W1同轮真实持久原件走认证浏览器，授权钻取、错域404及受控503分开记录。 | 授权Span集合与冷库一致，404中性提示，实际503仍显示故障；503注入须注明受控负控，不能当真实银行故障。 |
| W2 BANK-REDIS-RUNTIME／B7-42／B7-47 | 同一手机UI／平台／物理账户DB／受控Redis实例／RAG服务；双栈真实LLM直连、实际浏览器银行入口、推荐项实点及必要续问。Agent-3逐案驱动，Agent-2独立核平台原件。 | 运行绑定证明共享，按客户/账户工具真值→原SSE→UI→同轮会话/Trace核对；续轮及隔离按原案判据，产品检索核知识版本/引用。每案按来源和结果登记，某案无源保原状态并继续其它就绪案，不用合计HTTP200或模块绿替整案。供应商调用按实际计数及已核封顶执行。 |

Workflow指标记录器／发射源缺口继续挂OBS-4SIG，D89新epoch/sourceOwner及30m覆盖缺件继续挂D89；不因本批部分信号齐备宣称四信号整案通过。普通推理须另核来源及平台候选后才可搭车，RAW及性能不在本批。自动实浏览器与人工七问分开，本批不要求用户重做人工七问。

## 双栈共享底座验收

本节按[双栈共享底座与当前接收顺序](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md#双栈共享底座与当前接收顺序)组合原用例。人工、自动、受控夹具、真实直连、正式签收分栏。D86 历史原件继续按 SDK 载体身份使用。测试者只提交候选明确支持的输入，未知和历史 pending 保持原状。

| 对照门 | 操作与通过判据 | 负控与边界 |
| --- | --- | --- |
| P10 A01/A06/A07 共用制品 | 用同一手机静态文件 SHA 和浏览器请求路径访问两银行后台。平台 UI、后端、Collector/H2 逐一锁实例和实际装载。SQLite 两边解析为同一绝对文件并经可信客户查同一账户。 | 换 UI 字节、路径别名误投、旧 JAR、错客户、同名不同库或相同 SHA 的独立副本均不足以证明本门。 |
| B7-44 账户库启动绑定 | 两个银行公开账户入口按命令行、环境变量、JVM 参数的顺序读取首个非空来源。隔离负控为三个来源各准备不同余额，同一 CLI 路径应得到同一账户事实。正式共享启动中 Java 与 Python 均绑定同一个绝对路径。 | 显式最高优先级路径缺失或非法时账户入口返回 503，无账户列表和汇总且不回落。空值允许继续读下一来源。私有银行 HTTP 子门与共享整栈实际绑定分开登记。 |
| B7-44 Spring 理财脚本继承 | 保留竞争环境库和 JVM 库，用同一个打包 Binder 驱动 Java 账户读取、ScriptExecutor 和 ExecuteScriptTool 的实际 Python 查询。三者应命中同一已选库，目录联接入口同判。 | 显式缺库或相对路径拒绝，其他脚本仍可启动。分别核实际 Windows 子进程及 Windows／POSIX 路径解析夹具。共享部署按原生门另验。 |
| A02/A04/A05 业务与页面 | 同条件各点余额、推荐及原选项，核实际 DB、工具、结构化卡/SSE、可见 DOM。账户可用余额、余额合计、总资产分开。产品比较固定 SKU、名称、NAV/年化字段、风险、只读或可操作状态。 | 共享错误值、错账户、静态镜像、截帧、重复卡、卡序漂移沿原负控。选金额只能保留对应推荐语义，出现购买等待须明确呈现，停在确认前。 |
| 共享平台 OTLP 指标 | 同一 Collector 与平台实例分别触发 Spring 和 Workflow 的已知业务样本。登记有效 exporter、端点、`service.name`、导出周期和输入时间，再核接收、`metric_fact`、查询和可观测页面的指标名称、标签、窗口及样本值。 | Spring 的历史窗口明确关闭指标，保持历史结论。进程健康、收到 Trace 或 Collector 自身计数只按各自证据计。新窗口未执行为 `NOT_RUN`。 |
| 共用 Redis | 双栈回执核实际 Redis 端点和引擎命名空间。 | 错库、同名独立实例、跨引擎读取 checkpoint 分别判失败。 |
| B7-47 共用业务 RAG | Spring 和 Workflow 访问同一索引 owner，分别提交同一产品，核 `retrievalOutcome`、`businessOutcome`、`knowledgeVersion`、`evidenceSource`、主文档 ID、SKU 及文档版本。采两边原 SSE 和 owner 的两条回执。 | 未知产品核 `EMPTY` 及空引用。缺失或错误 token 返回 403。服务停止后 Workflow 明确报资料不可用且无引用。检索 `ERROR` 或 `EMPTY` 后的目录回退只按 `FALLBACK_HIT` 计。 |
| P10 A03/A08–A12 与正式门 | 复用原 200 ms 和 1500 ms 阈值及四信号权限检查。ON/OFF 各持独立冻结和匹配的完整原响应。人工四首页实点、三手输，逐问核实际服务路由和终态。 | 旧 PL-4、历史恢复摘要、同窗总指标和新单点绿分别登记。新候选缺整套原生及独立复核，FE-11 保原状态。 |

首个新对照使用一份冻结手机制品和同一个 SQLite 文件，实际浏览器触发两栈余额、推荐和产品目录，共八条原 SSE。账户和只读产品字段通过夹具判据，推荐请求次数为 Spring 3、Workflow 1。适用范围为受控只读 `TEST_ONLY`。新共享平台实例、Redis 两引擎命名空间和业务 RAG 仍须独立实跑。 [原件](evidence/jiuwen-p10-fe11-entry-1110/a1-shared-stack-intake.json)

共享 RAG 的两银行 SSE 受控对照和真实 Embedding 复测均为 `PASS`。真实 Embedding 使用 `xop3qwen8bembedding`，索引含 49 条文档。稳利宝稳健版两栈均为 `HIT`，索引版本 `demo-product-catalog-v1`、主引用 `product:WLB-WJ`、文档版本 `product-catalog-v1` 一致。未知产品 `EMPTY`、缺凭据 403 和 owner 停止后的提示均通过。对话模型使用测试源。正式 H07 的原输入、浏览器 DOM、平台认证四信号仍为 `NOT_RUN`。 [真实 Embedding 原件](evidence/jiuwen-shared-product-rag-1110/real-embedding.json) · [历史受控与 403](evidence/jiuwen-shared-product-rag-1110/receipt.json)
### 1116 Run01实际执行结果（6080组，非整案PASS）

实际开始12:36:30、关闭12:36:58；outer/worker实际退出0。零输入prefix bf8ebb产生，A1 input/arm按原件签发成功；随后phase2为CANCELLED_NO_INPUT_BEFORE_PHASE2_ARM，原错误 `AttributeError:'str' object has no attribute 'astimezone'`，等待状态REJECTED_BEFORE_WAIT。A2出票器独立actual exit1，PSObject.Properties.Count失败；不能用外wrapper0代替。gateway/UI未启动，真实LLM与可见推荐click子案NOT_RUN；top modelCalls与SDKTask/Host保持NOT_CAPTURED，provider admissions0仅按其层。8角色自然exit0/句柄流全关，4.266秒收尾，A1核9原PID/5端口已离场。formalDelta=0。

原6080源、运行原件和签出票保护；新Run02只补真实execute到wait的时钟回调接缝，以及出票器真实JSON成员计数的必要行为回归，再进行一次差额peer。未影响9/32等历史测试不重复，静态绿不得倒签本轮真实链路。[实际原件回执](E:/CodexScratch/1101/agent1/java-resume-1115-025110/phase2-run01-cancelled-actual-intake/receipt.json)。

Run02组件回归收件：A3真实execute→wait及legacy回调类型定向1项actual0（原command记录与明确transcript-copy索引保留）；A2实际归档root/input/arm函数验证及缺字段/错类型负控actual0，并复现冻结Count异常。两者只按接缝/函数范围，完整新publisher、LLM和浏览器仍NOT_RUN；不汇总成整案PASS。来源见[限定接收](E:/CodexScratch/1101/agent1/java-resume-1115-025110/run01-actualpeer-and-run02-validator-scoped-intake/receipt.json)。

1116 Run02实际失败边界：原D89/JAVA-01下记录，不增正式分母。manifest59ea/Root6695的单次实际运行已使真实prefix→A1input/arm→A2票/watch通过，但执行至UI代理启动后str.isoformat异常，原phase2-ready/真实推荐问/LLM仍NOT_RUN；Top失败、worker2/入口1保原层。旧1项wait前sentinel只覆盖旧astimezone入口，不能作后续isoformat覆盖；修后必要回归须到实际失败路径、保真实时间回调类型，不mock业务结果。9关闭记录与UI191分别验，不以其余natural0合成PASS。[Run02实际原件限定接收](E:/CodexScratch/1101/agent1/java-resume-1115-025110/phase2-run02-failed-actual-intake/receipt.json)。

1116 时间格式修复组件边界：04源0c038f的1项unit实际0/0.021s，只证明real execute_phase2将legacy.utc既有ISO字符串原样交到arm参数边界并经A4.instant解析。Prefix/票验证、HTTP200响应、gateway/UI及coordinator有替身，未验真实准入/freshness/预算/完整arm/业务/浏览器/LLM；不得并入原生或正式PASS。保Run02真实失败原件，不为scope文案重跑。[时间格式组件限定接收](E:/CodexScratch/1101/agent1/java-resume-1115-025110/run03-timestamp-component-scoped-intake/receipt.json)。

1116 Run03实际执行边界：21:12:28入口调用一次、21:14:42关闭，入口/worker实际exit0仅作运行器退出。真实prefix→input/arm→A2票/watch→coordinator armed-once及phase2-ready已成立，实际跨过旧时间格式异常；随后21:14:26以DEADLINE_OR_OWNER_LOSS取消。A2 Chrome getTab约30秒超时，恢复库存约21秒但未获页面内容；未Mark、未点击/键入/直POST/重试，浏览器业务与真实模型链路NOT_RUN。Top模型/SDKtask/Host保持NOT_CAPTURED，provider logical/network与bankPOST为0，不能补零或推业务失败。结果COLLECTED_NO_NATIVE_VERDICT / WAITING_SOURCE，缺ONE_SETTLED_INPUT_NOT_CAPTURED；drain503/NOT_PROVEN、UI191/OWNED_JOB_TIMEOUT独立保留，8其余角色natural0、9句柄关闭、16.328秒收尾。A1独立核9原PID离场和5端口排他bind释放；Root129b已消耗不重开。Run04仅复用现成组件派生namespace/路径，预先实际读通本任务Chrome tab，按主方案新票验相同一次推荐问；不得用旧远端tab库存冒充SUT就绪。formalDelta=0。[Run03实际原件限定接收](E:/CodexScratch/1101/agent1/java-resume-1115-025110/phase2-run03-no-click-actual-intake/receipt.json)。

1117 启动编排差额：A1两次预检未写Root，第一项日期自动转换误用Parse导致实际相同PID/创建时间误拒；typed cast修后跨过身份门，旧wait余时不足仍拒签。120秒内部派发尝试未出票，原180秒恢复。新增仅控制准备的有界文件衔接：A2实际新wait与A3实际Rootwait的PID/创建/命令齐才允许A1签当前Root；A3仅在真实ISSUED/f93/4435/时间/入口4463核齐后调用既有入口一次。无Root/错Root/过期须不调用，setup等待到期为NOT_ATTEMPTED。AST0/PSparse0只是静态证据，实际联动尚未验；现有Run claim一次、Job360/close30、1POST/1SDKtask/1Host及4logical/network、0retry/funds/RAW完整保留，不因外层setup等待扩大。[有界文件衔接及启动编排修正](E:/CodexScratch/1101/agent1/java-resume-1115-025110/run04-automatic-root-coordination/receipt.json)。

1117 Run04实际环境拒绝：Root579与原4463入口于01:11:58一次调用，actualExit3/BLOCKED_BEFORE_START；缺browserTicket/watch/action三future文件的共同父目录，文件本身正确未提前出现。实际服务/socket/银行POST/模型0，sutAttempted=false；父票与claim已消费。后继新Run05须在新控制路径预建父目录、三future文件仍无，并在签前及实际Run侧校验环境；失败Run04父目录不修补、不清旧claim、不重试。旧Prepare/READY/consumer0不能作此门覆盖，不重跑未影响旧unit。[Run04实际准入拒绝原件](E:/CodexScratch/1101/agent1/java-resume-1115-025110/run04-actual-gate-refusal-intake/receipt.json)。

1117 REASON-02推荐窄包：私有candidate02六源SHA及组件原件分层接收，13panel/17wire/7内存HTTP/5Drawer/14既有ProcessTab不合成正式PASS；旧3FAIL、run02测试配置失败与早期可变测试快照缺口保留。A2真实合同闭集/metadata/ACL-CSRF/revoke-expiry/no-store及平台可信creator/actualUpload、思维链同owner桥、A3银行actualcaller/HTTP来源与原K02齐后，才安排新的合成推荐RAW-TEST：同一次真实调用的Trace/API、页面原图、临时内存字节对账及权限/到期/撤权/无持久化。购买不扩展、软件可信批准链不能被A1窗口票或TEST_ONLY替代。实际HTTP与模型/截图均NOT_RUN。[推荐原文私有候选限定收件](E:/CodexScratch/1101/agent1/java-resume-1115-025110/recommend-raw-ui-private-scoped-intake/receipt.json)。

1117 推荐RAW差额用例沿[读取合同裁决](../../plans/1112-RAW-K02-最小装配与授权边界裁决.md#1117-推荐-raw-test-读取合同与唯一分工裁决)：metadata封闭10字段、缺/错modelSpanId或profileRevision、选中span/profile版本变化清空、GET不创建/claim/续期、已关闭不复活；read五键/v1原合同复用。现synthetic-only窗口的拒绝保留，不能将真实供应商字节标synthetic通过；非fixture issuer/actualUpload另验。既有权限显式grant、CSRF/域/活会话/到期撤权/no-store按实际差额测；普通接口负控与真实调用正控分列。用户所需专用合成页面PNG按新具名票路径留证例外，其余落点零原文，不用图片代同调用和字节对账。A2实际HTTP/可信creator缺件、思维链页面、A3来源分别归唯一owner；组件/HTTP/模型/截图/正式仍分层，当前真实门NOT_RUN，不重跑旧矩阵补文案。
1117 metadata-association03首差额组件原件已提前限定接收：8关联helper与5 DOM各自actual0、9执行前锁定输入SHA齐；缺/变modelSpan或opaque revision清实际text node及abort、原metadata不复活、状态不回退/CLOSED tombstone及选中模型切走清空覆盖。API合法revision类型/decoder仍NOT_RUN，旧candidate02六源不变，新两源仅追加差额，不合并总PASS或替代真实HTTP/模型/页面验收。[组件原件接收](E:/CodexScratch/1101/agent1/java-resume-1115-025110/run05-prepared-entry-and-raw-association-intake/receipt.json)。

1117当前Spring typed metadata差额：严格decoder须拒非String或越原identifier界的profileRevision、零或非16lowerhex modelSpanId，以及错误实际-call/-stream binding；源类型取349416e3/82040325八源包，不能从fixture或OpenJiuwen modelName推。先前opaque guard8/DOM5仍仅关联连续性组件，不签新decoder已测；A2 receiver与Thought client各做必要差额，实际HTTP/issuer/Upload/model/browser与截图NOT_RUN。[类型依据与实际窗口边界](../../plans/1112-RAW-K02-最小装配与授权边界裁决.md#1117-当前spring类型来源与窗口实际结果补记)。
1117 metadata-client04组件限定接收：15新定向owner actual0，源/测试两输入执行前锁SHA同；仅in-memory Fetch，验证closed十键/转义重复键/source String revision与非零16lowerhex span/错窗Trace及invocation/过期/取消与晚响应失效/默认关闭单次no-store GET。32KiB与1ms余量仅client保护，不作正式性能/额度门。实际controller/鉴权HTTP/服务器可信windowId发现与同调用Upload、模型/截图仍NOT_RUN，组件不拼整案PASS。[原件](E:/CodexScratch/1101/agent1/java-resume-1115-025110/metadata-client04-scoped-intake/receipt.json)。

<a id="phase2-preload-close-tests-1117"></a>
### 1117 原D89阶段2预载与清场定向差额（不新增正式案）

复用未变JAR与业务矩阵；仅新runner/publisher/浏览器接缝做必要定向验证：
- 当前Root/prefix前不启预载；输入/arm缺失时chat gateway仍不开放；actual ready记录错run/manifest/owner、旧像或不存在均不签input。
- GET根路径200及blank AX不能替代实际推荐控件；跨turn旧tab失效应在输入90秒前处理。只允许具名票明确的账户/runtime GET与观测事件POST，预载所选实际quota/route admission计数须为0且原业务admission未开放；SDK/Host/模型完整实际结果缺源保NOT_CAPTURED，业务后另验，观测POST分账。
- 实际页面ready后才mint一次90秒input；过期/取消/owner丢失、whole/seal不足均拒，不延票或重试，Mark及实际推荐点击仍走原门。
- 收尾正控保producer停止/最后dispatch/在途结算先于receiver停；helper迟到、receiver份额被耗尽及未知ACK负控不得转自然成功。
- UI仅用经实际Windows验证、身份精确绑定的graceful停止；孤立child组件核退出/期限/非所属进程不受影响，不把POSIX假设代实际验证。
- 所有退出/句柄/冷库资格分别记录；30秒deadline超时保191/FAIL_CLEANUP，0输入503/NOT_PROVEN不改Root正向门。

本批仅设计/私有代码施工已放行，以上新增执行尚NOT_RUN。A3 04:10接口/04:30组件，A2 04:20 receiver；A1新运行票另门。

### 1117 原REASON-02 receiver typed seam必要定向差额（执行待交）

默认空registry/缺非fixture verifier/TEST_ONLY/外来或不同attempt claim-ACK不得注册；GET不触发注册、claim、续期或source start。注册后对象getter试图改变binding/modelSpan/revision应拒绝或不影响固定关联；错域/撤权/authVersion变化/过期和状态复活分别拒绝。未知与无权统一404，仅已授权而元数据不全的实际关联409；响应严格十键/no-store、不含payload。对象==只验本JVM辅助不当跨进程正控。
A2 04:45交实际编译/负控及最小冻结端口；Thought 04:55交默认关闭producer桥必要验证/缺件。fixture/源码组件不签真实HTTP/K02/Upload/供应商/页面；原REASON-02仍NOT_RUN，不新增正式分母。

1117 RAW完成语义澄清：原producer Wire仅状态码Publisher，localSubmitted/CLOSED_UNKNOWN不冒远端ACK，不为metadata新增上传wire/远端typed ACK。registry所需typed完成对象由A2在原V2 receiver验证真实claim/MAC/同attempt/完整frame及EOF后生成server-local VerifiedReceiverUploadCompletion；它证明receiver实际完成，不能代K02双侧装配load ACK、producer已收到远端ACK或本项目cohort最后批ACK。这些原门分别记录；缺receiver完整完成来源由A2补实际接缝，不要求Thought伪造。Thought仍沿原sixclaim/typedframe提供真实producer调用；当前这些实现/正向运行尚NOT_RUN。
新增定向区分：producer仅localSubmitted或HTTP202不得注册完成；receiver缺最终frame/EOF、错claim/MAC/attempt分别拒绝；receiver真实完成不更改producer CLOSED_UNKNOWN或替代双侧装配load ACK。当前新增断言执行待A2/Thought原件，不计已通过。

1117预载资格分层裁决：同Root/实际活owner/fresh runtime/原prefix守恒、原quota journal的logical/network admission零、proxy chat/unknown尝试零和原业务admission真实未开放，连同实际DOM/余量构成预载签票必要条件。不得仅凭硬编码closed=true通过。SDK/Host/模型/provider receipt、retry/funds/RAW完整实际结果缺源仍NOT_CAPTURED，留在业务后原验收门，不提前要求这些来源全齐才允许第一个输入；任何已观测到的违规调用/非零admission仍拒。控制边界证明不冒全局实际调用零，更不代SDK Task/Host/typedSource/ACK业务证据。原90/360/30秒、1POST/1SDKtask/1Host及4logical/network、0retry/funds/RAW限制不减。
最小变体必要定向：未知业务后counter保留但不作为新增prearm blocker；实际非零quota/已开chat gateway/未知路由/死owner/过期runtime/改prefix仍拒，硬编码closed而实际gate已开必红。当前新变体执行待交，不能用de1d旧绿签新源。

1117 Prepare顺序纠正：a2ReceiverDeltaPeer（当前overlay仅两JMX配置键）和a2BrowserInterface（新run/binding与三future路径）是MF前真实静态输入；绑定最终MF的lifecycle peer是另一份后置原件。A1漏排前两项，不能retag旧run或用模板占位。先A3供新run/路径与精确overlay refs→A2实核两输入→A3新MF/entry/实际Prepare→A2最终peer→A1实际发行链/活owner核票。旧05:20冻结缺件、05:30预留释放，非SUT失败；新05:30冻结、05:35 peer、05:42核票，仅条件预留05:45≤start<05:50/06:00结果清场，未齐必须释放。
可选页面telemetry分层：隔离允许路由的HTTP状态与计数照实保留，失败不签client信号/ACK，也不新增为余额首输入成功前置；未知/外部路由、超预算或实际业务admission违规仍拒。必须取得浏览器accounts/runtime GET真实响应来源及实际DOM，worker轮询/根页200不能替代。gateway适配器9d794cc8接口未变可按原路径/SHA复用；MF引用所有位置须一致，不引用不存在的新本地文件。

### 1117 原K02-G02/G03/G09受控批准来源差额（新增执行NOT_RUN）

执行依据：[原K02来源/verifier合同](../../plans/1112-RAW-K02-最小装配与授权边界裁决.md#k02-controlled-approval-source-contract-1117)。A2具体decision store及APPROVED factory须覆盖默认off/缺受信启动root或决策/任意路径、只有hash或APPROVED、错误批准方/完整scope/有效期、撤销索引失读/过期/版本回退、TEST_ONLY混入等拒绝；固定scopeDigest投影编码与单向basis引用，GET不建窗。已合格的人类session/RootACL或双load ACK仍不替独立批准。组件必须调用实际具体store/factory，不能仅模拟verifier返回true；合成输入正控仍仅组件。

A1实际批准记录/发布者与撤销源为独立运行前置，不从本设计或运行票制造授权；A2先交源码/必要编译及负控，Thought在真实可调用签名冻结后补原桥的编译/拒绝路径。实际受控来源装载、真实handle、双侧ACK、HTTP/RAW/模型/页面分别NOT_RUN，当前不新增正式分母、不合并旧测试总数。旧receiver03 fixture11源/14class及3publisher组件各保原范围。

1117 原D89跨目录运行依赖补门（新增执行NOT_RUN）：以实际固定MF/candidate ref装载真实runtimeAdapter和preload_issuance（含其余同runner相邻依赖），检查模块实际来源/摘要；缺路径、错候选、错SHA/bytes、同名未绑定副本须在服务前拒绝。绑定函数/argv/源码字符串断言与动态模块装载分账；实际Prepare、Run/PrefixWorker、浏览器/模型各层独立，不能以静态0升级。A3仅必要无监听装载/错ref负控，A2唯一差额peer，不重已成publisher/银行/JAR矩阵或复制未变工具。source06bindfix当前FAIL_STATIC_BINDING，原Prepare/3绑定函数绿保其范围；23:30预留因23:15冻结未齐释放，无新实际运行。

<a id="k02-bank-approved-assembly-tests-1118"></a>
### 1118 K02银行原入口APPROVED装配差额用例

沿[原最小装配合同](../../plans/1112-RAW-K02-最小装配与授权边界裁决.md#k02-bank-approved-assembly-1118)补K02-B-PROJECTION-01与REASON-02原子门，不增母案分母。必须实际调用具体bank loader/creator/installer，核默认关闭、裸root/map及反序列化proof、TEST_ONLY到生产、错独立decision/scope/revision/撤销、错运行witness或当前owner、错双ACK/launch配置、testWire、不同Handle/重复移交拒绝。两端scopeDigest同固定向量；当前许可只含编译和无SUT定向组件，不重旧矩阵，不把合成APPROVED shape或内部负控记真实授权。实际批准/当前运行观察/真实claim-Upload-EOF/远端撤权和清场须来源原件及新具名票，缺件保持WAITING_SOURCE或NOT_RUN；余额D89可独立推进。

<a id="ttft-source-tests-1127"></a>
### 1127 D64-T01有效首输出接线子门

仅按[现行TTFT合同](../../reviews/observability/TTFT真实来源与RUN指标差额核查-1127.md#ttft-source-1127)补当前子门，不新增父案分母，不重跑无关整栈。

| 子门 | 必要判据 | 范围 |
| --- | --- | --- |
| TTFT-P01 | 默认off透传原invoke/parser；on时单请求、非null parser/非零隐藏retry请求前拒绝，无invoke fallback | 原型组件20门复用；银行接线后补实际factory/Host调用门 |
| TTFT-P02 | metadata80/text300/complete900只认300；TOOL_CALL同witness/histogram事件；空/usage/reasoning不造0，原JSON/工具分片/usage/finish保真 | 用实际final JAR类，旧DC9 HTTP不代签新包 |
| TTFT-P03 | 同P05/Agent/模型Span；真实executionId；角色剩余wall预算、并发与有界取消/实际close/晚到body关闭，owner生命周期无泄漏 | 底层物理停止只签实际可见边界 |
| TTFT-Q01 | 9属性与整数时钟/同轮身份核对；无producer属性复用受保护银行根映射和实际祖先链，错producer/缺根/冲突根/断链不能晋级；坏版本/缺项/负数/单位/跨turn拒晋级 | 保普通OTLP；不污染原字段或补造0 |
| TTFT-Q02 | Instant.now纳秒编码与OTel转换基点不做严格Span包含门、不加任意容差；请求root→最终实际模型首输出与模型dispatch→首输出不同分母；最终模型缺源不借早模型；Session仅同system/producer/session/turn/trace join | 不改Session3E自由Map，不改Spring历史结论 |
| TTFT-M01 | 六统计整owner有效窗选源；秒→ms/count原数；缺bucket不跨源凑；通用timer带RUN004不能绕入，其他合法业务源可用 | 规则46门已证，装载与真实样本另验 |
| TTFT-E01 | 固定同候选后从正常UI预置真实模型核四案最终结果、同轮Span/Session/日志与真实指标源；共用原DB/产品/RAG，转账末端仍Mock | 一案一负责人；先必要窄门，不为补计量重复执行Mock转账 |
| TTFT-B01 | 被拒的私有前端/完整App浏览器动作维持NOT_RUN直到具体重试授权；不换现役绕过 | 银行/后端独立源码及组件工作继续，未跑页面不签页面 |
