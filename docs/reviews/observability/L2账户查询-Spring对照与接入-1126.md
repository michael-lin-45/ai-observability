# L2 BILL_ACCOUNT_QUERY：Spring 对照与 Jiuwen Core 接入（A2，1126）

范围按用户最新指令：本批完成L2账户业务编码，能独立做的本地验证先做；等待A4完成L0/L1后统一集成。L0领域识别、L1跟进/取消/切换、意图识别与上下文改写不由本模块实现。

## Spring 实际依据

`src/main/java/com/mobileagent/app/workflow/AccountBalanceGraphConfig.java`：`START → executeBalanceQuery → END`，无追问、无interrupt、无业务参数提取；调用 `BankingPort.accountBalanceQuery(TurnContext.locale())`，返回 `_outputContent`、`_outputType=TEXT`、`_isFinal=true`、`_summaryContent`。

`src/main/java/com/mobileagent/app/mock/MockBankingService.java` 的 `accountBalanceQuery(String locale)`：只读当前客户默认账户，展示账户名、可用余额、币种；没有资产/持仓来源时明确提示尚未接入，不造总资产。账户数据源不可用或没有该客户账户时给不可用提示，不回退其他客户。`AccountLabels.display` 在英文轮次只投影类型和脱敏尾号，不修改原库。

## 本批实现

| Spring语义 | Jiuwen实现 |
| --- | --- |
| L2不再次路由、不追问账户 | 新 `AccountQueryL2Workflow` 提供已选定 `BILL_ACCOUNT_QUERY` 的业务入口，计划内没有ROUTER或LLM节点。旧readonly兼容计划未改。 |
| 当前客户默认账户一次查询 | 实际Core ToolComponent调用既有 `query_balance` 数据库工具一次，默认账户只在已配置客户范围内选择。格式化不再次读取SQLite。 |
| 文本/摘要/终态 | 返回Spring同名四字段，同时保留既有 `result → errCode/data`、`sourceTool`、余额字段和账户卡。账户卡与既有 `WorkflowReadonlyCards.from` 完全相同，避免组合渲染产生重复卡。 |
| 资产与持仓缺源不伪造 | 正常真源无总额时包含“资产合计与持仓数据尚未接入”；仅当实际工具给出totalBalance时才展示total。金额HALF_UP保留两位。 |
| 本地语言展示 | 中文消息与Spring正常DB分支一致；英文账户名沿Spring脱敏投影及不可用提示。 |
| 业务失败不冒充成功 | 缺源/客户无账户/工具结果损坏保留FAILED、稳定errorCode、空卡；原有外币NOT_EVALUABLE边界保留，本批未扩展多币种。 |
| 图和观测身份 | 保留 `BankWorkflowPlans.BALANCE` graphId，plan版本2.0.0；由同一immutable plan供普通/observed Core编译。调用者继续持有原 `WorkflowRequestContext`。 |

生产文件：`AccountQueryL2Workflow.java` 新文件；共享 `BankWorkflowComponents.java` 仅追加 action 白名单和分派两处，本线差分已交A4接收。该共享文件中的产品解读构造器/模型调用改动属于A4，不属于A2。之后公共装配由A4单写。

## A4 集成调用

在L1已选定 `BILL_ACCOUNT_QUERY` 后，使用现有请求身份及pipeline。11-26观测补强后，正式装配入口更新为：

```java
AccountQueryL2Observation.handle(
    pipeline, requestContext, locale,
    existingTracer, existingLogger);
```

该入口仍在内部调用原pipeline，不生成替代的服务端session/turn/request，不重做跟进/取消/切换；原始用户输入仍由上层保留用于会话/审计。provider复用容器原Tracer/Logger，不创建第二队列。`inputs(locale)`是L2唯一展示输入，不把原始文本再送一次模型。`execute(locale, WorkflowRunContext)`仅供独立Core执行与本地验证。外层捕获 `AccountQueryL2Observation.Failure`，使用其稳定code/guidance并结算失败，不能把Core技术COMPLETED当业务成功；A4已在公共控制器接入该入口和失败处理。

## 本地验证与边界

新增 `AccountQueryL2WorkflowTest`。最终6项：中文完整合同及源库字节不变；工具只读一次且之后即使DB变化也不重新取数；英文脱敏与四舍五入；其他客户账户不泄漏；缺源/破损工具信封不能成为成功余额；现有ObservedCompiler实际执行同一计划并保留调用者runId和真实节点顺序。

本地环境使用私有临时SQLite、冻结私有银行制品 `B3984DD8FA77965E04459B4EDD56B6C2B9C2416BB3096A0A06866E600992E6FB` 内的实际Core SDK与依赖，以javac编译受影响源码、JUnit Platform实际执行，不写共享Maven仓、不启动共享服务。Core依赖为候选内 `agent-core-java 0.1.17-bank-http-exchange-1120-04`。本地结果不是L0/L1浏览器验收，也不是新Boot包启动验收。

原件：`E:/CodexScratch/1101/agent2/account-l2-native-1126-03/receipt.json`、`compile.log`、`test.log` 及 `source/`。执行入口 `tmp/test/agent2-account-query-1126/run-native-l2.ps1 -Attempt 03`；源冻结为HEAD加A2两处action接缝，未把A4在途公共差分计入本线。前两次通过日志各自保留，最终以03冻结源及实际退出为准。

接收包：`tmp/test/agent2-account-query-1126/l2-handoff-02/manifest.json` 与 `account-query-l2.patch`，补丁SHA256 `c66e61616fb463b5dd264c2cf658d7f2395f2e81dd2477dffe8c37071158175d`。独立基线目录的 `git apply --check` 退出0；公共工作区两处action已存在，请A4保留，不重复叠加。公共文件其余段为A4在途装配，本线不暂存、不单独提交共享索引，由A1按同一可用候选分归属接收。

状态：编码完成；本地定向验证PASS（6/6，编译/测试退出0）；L0/L1接入、统一新候选打包与真实浏览器联验NOT_RUN，按用户要求等A4编码后进行。原RUN-001现役余额样本来自旧冻结候选，不用于签本次新L2。

## 11-26 L2可观测代码核对与修复

本节更新上面的交付状态；02包及6/6保留为历史。当前以08轮冻结源、更新观测包和下表范围为准。用户要求先做代码级核对，不起整栈或代发真实银行输入。

| 信号/视图 | 核对与改动 | 本轮证据范围 |
| --- | --- | --- |
| Trace | 新增账户专属 `AccountQueryL2Observation`，显式以同一服务端请求Context为父，包 `L2-BILL_ACCOUNT_QUERY`；图运行以L2为父，四个节点以实际图Span为父。无新Root或模型调用。 | 实际OTel SDK内存出口核Trace、parentSpanId、system/session/turn、runId及OK/ERROR；故意设置另一个环境Trace也不串链。平台OTLP实链NOT_RUN。 |
| Session | 工具节点由executeBalanceQuery改回已登记的query_balance；格式节点为format_balance。L2工具将同一次查询余额精确投影为BigDecimal供严格回执校验，展示仍为两位小数字符串。FAILED保留原errorCode并提供实际工具失败形状；NOT_EVALUABLE不造成功或失败计数。 | 真Core查询零余额，捕获一条DEMO_QUERY_RESULT及唯一执行ID，真实Outbox持久结算、回读同session/turn/trace并投影AVAILABLE。缺库支路为FAILED操作及TURN_FAILED。 |
| 日志 | 复用原SDK Logger，输出固定事件体、同Trace/L2 Span、system/producer/session/turn/graph/run和business.outcome；不写金额、账户、输入原文或异常文本。 | SDK内存日志出口精确关联验证通过；内容负控通过。日志失败不反向修改业务结算。现役日志页新L2联验NOT_RUN。 |
| 图定义 | 同一不可变plan编译并导出canonical definition，graphId保留bank.balance.readonly.v1、version2.0.0；四节点三边，不复用旧七节点图或latest定义。 | 实际Core定义JSON、GRAPH_RUN Span内联定义、发布contentHash精确相等。外部拓扑ACK仅本地受控应答，不称平台发布通过。 |
| 实际路径动态展示 | 现有发布器用真实节点执行及私有前驱claim形成四条execution/三条转移。平台代码按system+graphId+contentHash绑定定义，页面只回放有业务前驱证据的边。 | 本轮真实Core产物转换为明确标记的本地TraceDetailVO形态夹具；前端三项账户专项通过：四节点三边回放、无前驱不回放、其他run不借证据。含邻近原有证据/推断用例的定向回归20/20。不是8765新L2浏览器验收。 |
| 指标 | client timing仍须银行终态签发；RUN-004/005/011/012由真实L0/L1 Model出口负责，新L2没有LLM，不能补零Token。既有native Agent/tool计量只覆盖ReActAgent回调/原BODY账本，直调Workflow当前缺该源。 | 保留缺值/WAITING，不把图耗时、节点数或业务回执冒充RUN-002/003或AGT-020。A1已裁决列入JAVA-03/OBS-4SIG任务2，银行实际body单一计量owner由A3评估；不阻止当前真实业务联验。 |

确定缺陷：`L2-OBS-01` 节点名错配使工具结果未被捕获；`L2-OBS-02` 字符串金额被严格数值投影拒绝；均仅改账户专属代码修复。共享捕获器与严格数值规则未放宽。`L2-OBS-03` 显式L2 Trace/日志接缝及业务失败抛出已补，公共装配由A4单写。

实际验证：`E:/CodexScratch/1101/agent2/account-l2-native-1126-08/receipt.json`、`source/`、`compile.log`、`test.log`、`actual-core-contract.json`；编译/测试退出0，原生组件8/8。冻结源同时编译当前只读接收的ObservedWorkflowNode、WorkflowBusinessResultCapture及business-result绑定/工厂/投影器，这些属于共享候选依赖，不算A2独有改动。旧jar仅供冻结SDK依赖与未受影响类，不能把其旧的仅转账捕获器当新账户候选；完整候选必须包含这些共享新源。

前端报告：`tmp/test/agent2-account-query-1126/frontend-observation-results.json`，退出0、20/20。夹具 `observability/frontend/src/components/trace-detail/__tests__/fixtures/account-query-l2-core-1126.json` 内保留原Core产物SHA与LOCAL_NATIVE_CORE_CONTRACT_NOT_LIVE_PAGE标识，来源/图前驱不凭空构造。

失败记录保留：04为冻结旧类无modelTracer方法导致测试编译失败，改为测试直接使用同一个SDK provider；05旧候选仅转账捕获导致两项失败，06冻结当前共享捕获源后还缺factory显式投影开关，07使用生产输入工厂后通过，08新增实际Span原件供页面契约验证后8/8。首次前端尝试路径不正确导致夹具缺失；修正实际路径后通过，不将其写成生产缺陷。

### L2-OBS-METRIC-01 决策登记

A1原裁决：归原JAVA-03/OBS-4SIG指标来源差额，当前任务1不以该指标缺失阻止真实业务联验。已有ReAct回调计量只签实际覆盖调用；直调Core Workflow缺Agent/tool原生来源就按目录合同显示缺值/WAITING。A2持有指标合同与平台映射，A3在任务2评估真实body的单一计量owner。不增加假Agent、额外模型或按节点计数。状态：DECIDED；来源接入仍WAITING_SOURCE，非指标整体PASS。

A3只读互验回执：当前没有已验或已批准的直接Core Workflow tool.body同资格来源。现有ToolBodyExecutionIdentity依赖真实AgentCallbackContext的invocationId、tool ordinal和retryAttempt，缺失返回null；WorkflowAgentMetrics要求实际active Agent scope。ObservedWorkflowNode的executionId只证明节点delegate及业务投影，不能充当SDK invocationId。NativeExecutionMeter接收接口可复用，直接Core原body身份与hook仍需单独实现和验证。本轮保持WAITING_SOURCE，不把接口可复用写成来源已存在。

### 当前接收包

`tmp/test/agent2-account-query-1126/l2-handoff-03/manifest.json` 与 `account-query-l2.patch` 替代02包；补丁SHA256为 `72b043067322a51fe372177251895bff596339fdecc58431222cc11280ac6b6b`。七个文件，仅账户专属生产/测试、共享Components两处action接缝以及账户图前端测试/实际Core夹具；独立基线 `git apply --check` 退出0。manifest逐项列冻结源码SHA和必须随候选重建的共享依赖，不包含A4其他公共改动。共享索引未暂存；完整候选、新L2平台入站及实际浏览器页面仍NOT_RUN，由A4统一装配后验证。

### 并行平台采集配置

A1批准17:25–17:40 SGT单次scope-only短切已完成：旧PID42956退出-1，新PID39028，原库、原token/账号、双计时issuer与jar92E8BD21保持，仅采集系统加mbank-demo。启动、原登录/权限、无效计时401及旧RUN-001四查均通过；原计时样本现在STALE，数值仍3789/5085。原件 `tmp/test/agent2-r4-dual-scope-1126/scope-pack-01/backend-deploy-01/receipt.json`、`post-switch-readback.json`，执行退出0，窗口已交回A1/A4。实际Spring业务Trace/Session入站等待A4本轮原件，不能以配置就绪代签。

## 18:07–18:11 SGT 双栈账户首跑：新L2路由门FAIL

### 生产修复

本次未改生产源码，未重启或切换公共服务；不修改账户L2来掩盖公共L1分类错误。A1已独立复核并交A4优先修复：routing.intents虽有description，BankRoutingConfiguration装配丢失description，L1 prompt仅给英文枚举，缺少与Spring一致的业务语义区分。候选3当时尚无该修复，不重复跑旧包；固定修正候选ready后由A1通知一次复跑。

### 测试与证据补强

对象：`tmp/test/product-align-runtime2-1126/workflow-bank-candidate.jar`，实际SHA256 `4FAD1DCC9DE6C7F0524A08581ABD65115A5BEA486F892C546E496F2D5890C1D3`，源码HEAD `d7c2b04d476c92ce701dde39da0ea85207aa9593`；runtime-info核execution_mode=agent、local_demo_business_enabled=false。候选含03的账户两类，但不含完整requiredSourceCohort，不能签03整包。Jiuwen手机5181→18086，Spring手机5182→18085，两者共享启动清单内同一账户SQLite及RAG18085。

使用独立后台Edge新context，各点击一次实际“查一下我的账户余额”预置。现有透明记录代理原样转发网络，不mock银行响应；原始请求/响应保存在ACL本机目录，回执记录字节SHA。仅余额案，无额外理财、转账或重复业务输入。

| 栈 | 浏览器实际结果 | 本轮关联与实际执行 |
| --- | --- | --- |
| Spring AI | 一次点击、一次POST、HTTP200、COMPLETE completed；可见尾号1234账户85300.50CNY，renderedSameTurn=true。 | session `s855a1a5eb919`；turn `t-1795687699798-u0dr2c`；trace `e1e72104095695c4bfce848005515921`。平台同turn/trace精确一致；9个采集Span，1个真实模型Span；实际L2-BILL_ACCOUNT_QUERY及executeBalanceQuery。 |
| Jiuwen candidate2 | 一次点击、一次POST、HTTP200、COMPLETE completed；可见同账户同余额，renderedSameTurn=true。余额结果成功。 | session `s5cdbafcfeeeb`；turn `6e255165-854b-4dac-bf32-7f77d2e4bca2`；trace `6255721f5ebe8184c34e30e37bd85e1a`。平台同turn/trace精确一致；16个采集Span，3个真实模型Span。L1实际输出ACCOUNT_ASSET_ANALYSIS，公共分派回旧ReAct run_balance_workflow及version1七节点定义；新L2-BILL_ACCOUNT_QUERY未命中。 |

两栈Session/Trace HTTP200且读取内容与浏览器同轮关联一致；日志按system+trace查回，Jiuwen本轮仅workflow.turn.observed，没有新L2专属日志；Spring日志也能查回，但部分旧日志结构化session/turn缺字段，不能以trace命中代签这些字段。两栈本轮timingPosts=0，不签RUN-001。指标原生来源仍按任务2保WAITING_SOURCE。

执行入口：`tmp/test/agent2-account-query-1126/run-runtime2-account.ps1 -Stack jiuwen`、`-Stack spring`，各实际退出0；`read-current-platform.ps1 -RunDirectory output/playwright/agent2-account-l2-runtime2-1126-01` 与 `summarize-runtime2-account.py` 实际退出0。脚本退出0表示取证完成，不代表新L2路由通过。账户库前后SHA256均为 `16a652cc0898f818cf0fe64f7da4c47d96fe8ebe65aa5eeb0a8e3d99506cb766`，未写银行数据。

原件目录：`output/playwright/agent2-account-l2-runtime2-1126-01/`，含两份browser.json、各自platform-session/traceList/trace/logs.json、两份实际截图、runtime-before.json与 `account-parity-summary.json`；网络原件引用及SHA在browser.json中。原始首败保留，不以之后修正候选覆盖。

### 正式案净变化

本轮账户余额业务结果已对照；新账户L2路由门为 **FAIL**，原因是L1选错意图后进入旧兼容流程，而非账户新L2执行失败。03的本地8/8与前端20/20仍仅覆盖原范围，不能补成此次运行PASS。不变更父案正式状态。公共路由修复责任人A4，固定候选/切换通知责任人A1；A2接通知后复跑相同余额预置并核新L2及同轮平台原件，不再重复当前旧候选。

## 20:33 candidate4：新L2实际命中，观测仍PARTIAL

### 生产修复

A4交付candidate4，实际jar、startup、source-manifest与18088 runtime-info指纹均为 `D93C21DF3B44507AE6D8768A1EA3A23388AF3683AC3953F8AFBAB00532ED9796`，execution_mode=agent、local_demo_business_enabled=false。A2未改公共路由或启停服务。

本次实际联验发现本人缺陷 `L2-OBS-04`：`bank.account.query.completed`日志已接收，但事件时间为1970-01-01。账户Observation只设置Context、未显式给事件时间；现已沿既有WorkflowTurnLog方式增加 `setTimestamp(Instant.now())`。只改账户Observation和专属测试，未改运行中candidate4。私有09轮编译/测试退出0、8/8，新增成功日志时间在真实L2 Span起止内、失败日志时间非零断言。冻结Observation源SHA256 `F3FCF8364719B5DB8928D76DDD2950ED1942330F22CBEF8ECA132C17B09AE84D`；原件 `E:/CodexScratch/1101/agent2/account-l2-native-1126-09/receipt.json`。Context7本次只返回测试/设计片段，没有精确方法说明；签名与行为以候选实际1.64 SDK编译和真实内存出口验证为准。

更新04包 `tmp/test/agent2-account-query-1126/l2-handoff-04/manifest.json`，patch SHA256 `1913549f27175c0e73a482190c755c1efd35d26b87f25d7c841b3875259ca805`；独立apply-check退出0。该包替代03；前端无新生产改动，20/20仍为此前范围。已交A1/A4随下一统一候选接收，不额外重启或重复当前银行输入。

### 测试与证据补强

20:33:49–20:33:56 SGT，5184新浏览器context实际点击一次余额预置，POST1、HTTP200、COMPLETE completed，手机显示尾号1234账户85300.50CNY。session `s4b85d66f8464`，turn `065c077b-a54a-4310-b1a0-c425a4e07328`，trace `693c172b3fcdd0e813df2800704998bc`。冻结清单、前后运行探活及网络原件引用/SHA均在 `output/playwright/agent2-account-l2-runtime4-1126-01/`；核心回执 `account-l2-validation.json`，截图 `mobile-bank-jiuwen-java-mobile.png`。

真实模型Span存在，L1实际routing.intent=BILL_ACCOUNT_QUERY，新L2-BILL_ACCOUNT_QUERY为唯一对应层；图version2.0.0实际四节点start→query_balance→format_balance→end，三条边均为OBSERVED且绑定本run实际execution前驱。图Span的父为本L2，L2父为本请求；canonical definitionRef contentHash为 `b106490a107d10bea3c0a6694e7e50d0aa50f0ea444507dff712792b45365ad1`。本次平台返回executionListComplete=false，因此只签实际四execution及三前驱，不签完整性标志通过。

平台Session与Trace同turn/trace一致，11个采集Span。businessResultState=AVAILABLE，唯一query_balance操作为COMPLETED/DEMO_QUERY_RESULT，balance=85300.5、currency=CNY，同一回执数据对应手机85300.50展示。两条INFO日志同trace/turn可读；新L2日志时间错误已单独登记，不以日志能查到替代时间正确。

Session仍显示intent=UNKNOWN、agentLevel=L0、agentPath空、Token未知，不能用Trace正确结果代签Session路由字段或用量。timingPosts=0，本次不签RUN-001或其它逐轮Metric。Spring对照复用18:08同预置原件，未重发Spring输入。

### 同物理库声明更正与正式案净变化

A1转A4更正：Spring18085实际绑定 `tmp/test/a4-product-catalog-20261125/customer_risk_candidate.db`；candidate4绑定 `tmp/test/product-align-runtime4-1126/customer_risk_candidate.db` 独立copy。SHA相同不代表同一物理文件/hardlink。startup.accountDatabaseMode的same physical文字错误，前文沿该说明写“两者共享同一SQLite”的结论撤回；旧原件保留，不覆盖。当前仅签同快照SHA及余额结果，同物理库门 **FAIL**；先前candidate2也不能只凭startup说明签同物理共用。

当前新L2的实际业务与模型路由范围PASS，首败candidate2记录保持FAIL，二者不拼接成正式父案PASS。完整观测保持PARTIAL，04日志修正尚未实际装载验证。A4下一统一candidate5绑定Spring原物理库并收日志修正；A1通知固定候选后，A2仅做受影响实际绑定、日志时间核对及必要一次余额验证，不再重复candidate4。

## 20:57 candidate5：同物理DB与日志时间窄复验PASS

### 生产修复

A4 candidate5指纹为 `3C2A46737A0DC25B00180B31C75910F587B723F63817C02F8785CD943DE9CCD9`，jar/startup/source-manifest/18089 runtime-info一致；包含04的Observation显式时间修正。A2此次未改源码、未启停共享服务，按A1授权只核受影响DB与日志，不重跑旧candidate4或全矩阵。

### 测试与证据补强

从实际监听端口取得Spring18085 PID36360、Jiuwen18089 PID45116。Spring实际进程仅提取 `--workflow.bank.account.db`，银行实际JVM以其可执行文件相邻jcmd查询VM.system_properties，仅留workflow.bank.account.db一行，退出0；未输出或持久化全命令行/全系统属性。源码AccountTruthEnvironmentBinder/AccountTruthProvider的命令行绑定优先规则与此取值一致。

两者解析路径均为 `E:/worktree/1101/jiuwen-dependency-upgrade-1119/tmp/test/a4-product-catalog-20261125/customer_risk_candidate.db`；独立os.path.samefile=true，device=14139665397197969340、fileId=562949955002473一致。该门用真实路径和文件身份通过，未用同SHA或启动器说明替代。此前candidate4同物理库FAIL及错误声明更正保持历史，不回写为通过。

20:57:35–20:57:43 SGT，5186独立新context只点击一次余额预置、POST1、HTTP200、COMPLETE completed、BILL_ACCOUNT_QUERY、新L2存在，仍显示85300.50CNY。session `sbaef222fc138`，turn `9f6666e1-e474-4cf0-a232-68388db0d538`，trace `3a25730378c5351865cf304694124fb0`；平台Session/Trace同轮一致。新L2 INFO日志 `bank.account.query.completed` 精确关联本L2 spanId，事件时间为 `2026-11-26T12:57:41.872Z`（20:57:41.872 SGT），落在此次真实浏览器起止内，不再为1970。DB前后SHA均16A652CC…，无源库字节改动。

入口 `tmp/test/agent2-account-query-1126/run-candidate5-account.ps1`、`read-current-platform.ps1 -RunDirectory output/playwright/agent2-account-l2-runtime5-1126-01 -Stack jiuwen`、`validate-candidate5-narrow.py` 实际退出均0。16项窄断言全true，状态PASS。原件 `output/playwright/agent2-account-l2-runtime5-1126-01/narrow-validation.json` 逐份列SHA，含独立实际DB绑定回执、file identity、浏览器网络字节引用、平台Session/Trace/日志、实际截图和候选清单。取证结束代理19578无监听、独立浏览器已关闭。首次结果20:57已交A1/A4。

### 正式案净变化

当前受影响的同物理库门和L2-OBS-04日志时间窄门PASS，新L2业务路径复用candidate4实际证据并在本次一笔余额确认。Session路由投影、Token、直接工具计量、动态图完整性等任务2仍按实保留，不将这16项窄断言扩大成完整观测/正式父案通过；OBS-4SIG保持PARTIAL。

## 11-27 04:40 新cohort：账户Session与Token补齐，保留两项平台展示差额

### 生产修复

本轮未改生产源码、未启停服务。按A1在A3推荐两轮封账后的执行点，复用现有余额driver，仅执行一次实际默认预置，不重跑推荐或Spring。银行固定包 `E65D4F45C1B6601EC75D73512DA164655046D9112242B872DFD07D4AC7BBEDB0`，bank PID24092/18090、phone PID13060/5187；点击前后实际runtime-info均核同SHA/READY。A3实际同物理库证明与该SHA相绑，沿Spring原账户库及RAG18085；R4 PID15180/0DB、平台UI540沿A1现役绑定。

### 测试与证据补强

04:40:27–04:40:31 SGT，后台手机新context实际点击一次“查一下我的账户余额”，bankPosts=1；新L2完成，UI显示85300.50 CNY。session `s1f9a0a2b76d3`、turn `ac8b17f4-5ecf-43a5-8ab4-4071370b4db5`、trace `db8b6d7855177294dce475492d33b222`。同一COMPLETE的签名绑定被可信计时接口接收：ACK200、replay=false、**1898ms**，没有重发余额。

| 项目 | 本账户轮次实际结果 | 范围与未通过门 |
| --- | --- | --- |
| 业务对照 | SDK源唯一query_balance，op-5920fn5lk-1/attempt1，DEMO_QUERY_RESULT/COMPLETED；源与平台business_result均balance=85300.5、currency=CNY、AVAILABLE，手机两位小数85300.50。 | 与既有Spring同默认账户/同预置快照对照，未新跑Spring、未扩签其它业务或异常场景。 |
| Trace | 11个采集Span，同session/turn/trace；实际账户L2，L2内无额外模型；账户图四个真实execution及三条OBSERVED前驱边完整。 | telemetryCompleteness仍NOT_PROVEN；Trace.intent仍错误显示BILL_QUERY→SWITCH→BILL_QUERY，已登记DISPLAY-02。 |
| Session与模型用量 | 唯一真实layered-routing.model，输入2092+输出78=**2170**；同轮SDK Outbox SENT/attempt1、safe_projection.tokens、平台Session/turn均2170，tokenSource=TURN_PROJECTION。意图BILL_ACCOUNT_QUERY，实际路径L0→Context→SubGraph→L2均一致。 | 这是账户自己的新实证，不借用理财解读3889；Token input/output拆分等未收到的Session字段不补造。 |
| 日志 | 同轮两条INFO：workflow.turn.observed与bank.account.query.completed，时间非1970，账户日志精确关联本L2 Span；实际日志页查询和钻取同Trace成功。 | 正常支路范围；不扩签缺库/失败支路的实机页面。 |
| 图页面 | 实际打开账户图并点击回放；start/query_balance/format_balance/end及三条带证据边可见。 | 复合画布外层从左到右却为Context→SubGraph→L0，与源路径不同，DISPLAY-01 OPEN；账户子图正确不等于整张层路由图已对齐。 |
| 指标与计时页面 | 单轮可信ACK1898ms；4:45自然边界后RUN-001 6h/24h API与实页均FRESH/sql-fallback，分别显示窗口加权均值22,760.2ms/19,814.3ms；相应响应可见count1/sum1898的匹配投影样点。 | 页面均值不冒充1898ms。未直接取得逐metric_fact事件ID原件，该关系NOT_PROVEN；AGT-020仍WAITING_SOURCE。 |

原件工作目录 `tmp/test/agent2-account-cohort-1127/account-01/`，分组回执 `final-receipt.json`；精选原件与截图见 [账户新cohort清单](../../tests/observability/evidence/account-l2-cohort-1127/manifest.json)。银行签名网络原字节保留在ACL本机目录，不复制签名到仓库。银行Outbox仅mode=ro/query_only，严格只读本session，没有读/确认别人的pending；不打开活H2。

首 `readback-01/assessment.json` 保留：错误要求任意查询范围必须产生count1/sum1898的独立点，因此该断言false；当时查询桶实际count2/sum27757。4:45对齐窗口后自然分开，原始两个响应都保留，不倒改前者、不做减法归因。初assessment的passed字段在追加断言前计算而过期为true，最终分组回执显式忽略它，未称全部检查通过。

页面自动化首轮在已捕获Session/Trace/图后，因日志文本包含producer前缀而exact定位超时；第二轮捕获Session后Trace步骤超时，原FAIL保留。已有完成页面按同一session/trace复用，只对未完成日志与钻取做只读resume；不拼成完整回归FULL PASS。所有浏览器与私有录制端口均由driver结束关闭，未保留额外服务。

### 正式案净变化与待办登记

本轮确认正常账户业务、四信号主数据和账户子图的上述窄范围，**完整五项一致性仍PARTIAL**。旧账户轮次UNKNOWN/空路径/Token缺值不回填；本轮2170是新事件原生投影。OBS-4SIG/D64-T01沿原父案，不另造顶层问题。

- `ACCOUNT-OBS-DISPLAY-01`：复合图外层路由顺序错误，账户四节点子图正确；平台A2登记给A1，下一步只复用本轮Trace私有定位，不追加银行输入，不碰A4图导出在途。
- `ACCOUNT-OBS-DISPLAY-02`：Trace列表/详情intent序列错误包含SWITCH，与同轮SDK/Session账户意图及domainSwitches=0不一致；平台A2登记给A1，需核既有Trace意图推导。

两项展示差额尚未修复；不能因账户业务、Token和子图完成而签“全部与Spring AI一致”。本轮无共享表/索引写入，交A1单写汇总。

## ROUTING-PRESENTATION-01：两项展示差额的私有修复（11-27）

### 生产修复

本节为A1交办的私有修复阶段，不改上节账户原图/原Trace快照，不新增银行或模型请求。现役尚未装载；账户原验收仍按原子门PARTIAL。

前端源因：L0、Context、SubGraph在后端展示偏移中同为1ms，`tvdModel`却用随机Span ID字典序打破同毫秒，导致Context→SubGraph→L0。另复合anchors的同kind比较恒返回-1，不满足反对称。现在实际时间优先，同毫秒保留已有源顺序 `_ord`/稳定输入顺序；不按L0/L1名称硬排，保留真实重复层路由与图的交错。没有源序号时也不以随机ID伪装时序。A4图片paint helper与GraphRunView组件未改。

同根问题还影响节点访问序：实际账户 `occ` 被排成query_balance→start→format_balance→end，使三条事实边中仅末边参与回放。首页面探针最初疑为采样漏边；MutationObserver复核及新增真实原件断言确认是真实访问序问题。已对executedNodeSequence/Visits使用同一源顺序规则；既有业务执行ID、前驱证据和回放动画逻辑不改，不能为动画连无证据边。

后端源因：`TraceQueryService`把Context首次/同域的SWITCH直接拼成领域变化，并按最后L0段截断已观测重复路由。现在保留Trace内已观测各段；只有两侧都存在、属于已识别且不同业务领域时才保留SWITCH提示。同域、欠领域或UNKNOWN不猜切换，原始控制Span/属性不删；FOLLOW/CANCEL/RESUME保持兼容，不修改rerouted源标志。Trace领域标签仍为BILL_QUERY，Session具体意图仍为BILL_ACCOUNT_QUERY。

冻结交付 [routing-delivery-02](../../../tmp/test/agent2-account-cohort-1127/routing-delivery-02/manifest.json)：仅2份生产源（TraceQueryService、tvdModel）和必要测试/过滤夹具，共9路径。JAR SHA `D81349B5DD9D3E31D8D731D1DAEB13766F915A33E0EEB3F03F6361C52E145664`，相对现役0DB只差TraceQueryService及其$1两个class，依赖/资源无额外差异；class与已测输出逐字节相同。前端zip及完整patch SHA在manifest。canonical未改，不提前触发现役Vite热加载。

### 测试与证据补强

后端最终43/43、package实际退出0；前端112/112、bundle实际退出0。覆盖同域首次SWITCH、不同领域、重复L0段、欠领域/UNKNOWN、原列表筛选/瀑布兼容；前端覆盖本轮db8、既有Spring样本、同毫秒循环、时间优先而非硬排L0、缺源序号不按ID排序、graph与重复层交错，以及实际账户节点访问序。旧测试TRANSFER→SWITCH→TRANSFER是原错误口径，已按用户/A1要求改为同域TRANSFER；真实不同领域SWITCH仍保留。测试夹具从原件过滤提取，只保路由/时序/图所需字段并列原件SHA，不复制模型prompt。

实际Java投影回放另含原Spring账户trace `e1e72104095695c4bfce848005515921`、本轮Jiuwen db8及现存Spring FOLLOW样本；前两者均投影BILL_QUERY，FOLLOW兼容不变。自包含测试资源随源码交付，不依赖本机外部路径；未提供fixture属性的独立单门实际1/1通过。

私有组件实页page-03已实际核L0→Context→SubGraph的x顺序，以及start→query_balance、query_balance→format_balance、format_balance→end三条OBSERVED边的真实class回放变化，浏览器关闭。该页明确为本轮原Trace及实际Java输出的呈现回放，**不是新OTLP/H2接收或现役页面**。首page-01/02 FAIL、新节点序断言首红均保留，未为探针改变生产动画。

最终D813实际在19590/19592以原04:22审计冷备的私有副本启动（PID17648），原私有引用登录/auth/me200、不需改密；原Jiuwen账户313…11spans、原Spring账户e1e…9spans均认证HTTP200/intent=BILL_QUERY。不是当前db8在私有库的新入站；db8按实际原件组件/投影门另签。未打开或复制活H2，未发银行/ingest。JVM17648、前一私有JVM20524及组件UI24564均已核本人归属停止，冷库/日志保留。

额外“新启动Vite 19665、绑定私有API 19590，再执行完整App浏览器联验”的命令于05:13:29.608 SGT被自动审批拒绝。原工具输出仅为 `CreateProcess ... rejected: blocked by policy`，没有具体原因或审批ID；`call_cbb998818ac14e338541375490b64541`是工具调用ID，不是审批ID。进程未启动，未换入口重试。该项NOT_RUN，已启动私有JAR的只读认证API核对及此前组件实页按各自范围保留，未将两者冒充完整App浏览器通过。[本阶段精选原件](../../tests/observability/evidence/account-l2-cohort-1127/routing-presentation/manifest.json)保留原输出、原记录与确切命令文本；完整Trace/模型内容继续只留私有目录。

### 正式案净变化

私有源码/制品、定向门、组件实页及实际包认证API在上述范围通过，**完整私有App联验、现役装载及修后现役账户图与列表复核仍NOT_RUN**。A1已核原拒绝记录并负责向用户说明、请求该具体动作的重试授权；当前不重试，也不以现役平台替代绕过拒绝。已准备的现役前向/回退入口只做静态预检，授权文件仍为 `PENDING_A1_RELEASE`，未执行、未apply canonical源码。首预检因交付DTO字段映射不符而失败的记录保留，修正后的只读预检退出0。

OBS-4SIG父案与账户本轮原始PARTIAL不变，AGT-020、逐Fact事件ID关系、telemetryCompleteness不借此扩签。原账户数据/指标回执已由A1提交8b644be6，修复不回填它们。本阶段不暂存、不写共享总表，交A1单写接收；私有实例与浏览器均已关闭。

### 与产品回执UI修复的私有组合（05:34 SGT）

A1另交A4已核的 `SESSION-PRODUCT-RECEIPT-UI-01` 三路径，在同一未运行私有前端副本接收：仅normalizers产品分支允许并校验既有可选UTC返回时间戳，另含原认证Session夹具与定向测试。源交付patch SHA `5DB778395733E7A39A0FFC79E538D647DA3A7608E68177842C1F81C6DA34F236`，源/基线与A1复核记录均按SHA绑定。没有修改后端D813、GraphRunView或图片paint helper。

组合后前端6文件**159/159**通过（原路由112、产品新13、既有回执23、normalizer11）；构建实际退出0。组合交付12路径、3份生产源，前端zip SHA `3386392EE05526B19DD2EE62D048A93788544D3DFFAB222B17ED0EFB44730CF9`，完整patch SHA `FA8B23A66BEE6AC6DC7C23F1FE5503650F8CC2B6D2ECD9F1D6E581AA54ADF033`，后端仍为原D813。仅做组合测试/构建及静态apply-check，不把新normalizer追签到旧112门或组件页面。[组合原件清单](../../tests/observability/evidence/account-l2-cohort-1127/routing-presentation/combined-ui/manifest.json)与私有 `routing-combined-ui-03/delivery/manifest.json` 分别保留证据和完整源码/制品绑定。

本组合没有启动服务、浏览器或新增业务输入，没有apply canonical；完整App和现役复核仍NOT_RUN。先前9路径现役切换准备不适用于本12路径组合，后续执行前必须重新绑定清单与明确授权。完整观测父案仍PARTIAL。
