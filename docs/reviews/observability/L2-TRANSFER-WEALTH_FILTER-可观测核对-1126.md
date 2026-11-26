# L2 TRANSFER / WEALTH_FILTER 可观测代码核对

2026-11-26；A3；规则 2026-11-05.r2。范围是两项 L2 的银行发射、平台消费接缝和同轮已有原件核对，不是正式准出。公共 Controller、L0/L1 和运行候选仍由 A4 单写；平台由 A2 接收。本文件由 A3 单写，不改两份总表、POM 或 Git 索引。

## 基点与本次差分

- 实际工作树 `E:/worktree/1101/jiuwen-dependency-upgrade-1119`，分支 `codex/jiuwen-dependency-upgrade-1119`，HEAD `d7c2b04d476c92ce701dde39da0ea85207aa9593`。开工索引为空，其他在途源码保留。D 盘 1101 仅查历史。
- 已有 A3 差分：模型 CLIENT span 显式携带 system/producer/session/turn；Core 工作线程有界复用实际 P05RequestContext，结束后清理；异常标 ERROR 并结束 span。
- 本次补齐两个理解组件的 `WorkflowModelObservation.request/response` 接缝，复用 A4 现有 `WorkflowModelObservation` 和 `WorkflowModelIo`。不增加第二个模型 span 或指标 owner。只读取模型配置的真实名称和供应商真实 PRESENT usage，缺失不补零；普通模型 IO 沿既有脱敏和长度限制，排除 reasoning 字段。
- 本次修复在 A3 私有模块并已交 A4。模型观测补丁不在 candidate5，留后续装配；财富五选项卡片是另一个补丁，已进入 candidate5。两者不能共用运行通过结论。

候选启动清单与源码的身份配置：system `mobile-bank-jiuwen-java`；service/producer `mobile-bank-jiuwen-java-workflow`；图 tracer scope `bank-workflow`。scope version 和 service.version 在 runtime2/runtime5 启动清单均为 NOT_CONFIGURED，源码此路径使用无版本的 `provider.get("bank-workflow")`。这些缺项明确保留，不能以 Maven 版本或候选 SHA 代填导出版本。模型 CLIENT 的来源属性为 `bank.observation.source=bank-owned-model-invocation`。制品绑定用下述各候选 SHA，实际导出 resource/scope 原始字段仍由 A2 按同轮原件独立核对。

## 逐项核对

| 范围 | 源码与消费路径 | 结果及准确边界 |
| --- | --- | --- |
| Trace | `ObservedGraphTracer.startUnderstandingModel`；`WorkflowAgentHost.understandTransfer/understandWealth`；`WorkflowBankPipeline`；两个 `ModelUnderstanding` 组件 | 理解图节点是实际父 span，模型是银行自有 CLIENT span；不是 SDK 原生 Agent span。私有定向测试核同 Trace、真实父节点及显式 session/turn。现役 candidate2 已回读同轮关联；新增模型名、IO、usage 接缝运行验证 NOT_RUN。 |
| Session | `WorkflowInputBoundary` → 唯一输入边界结算 → `SessionEventOutbox` → 平台 Session | 两 L2 共用原 request，不另开 turn、不二次结算。candidate2 转账四轮、财富首轮均有原始 SENT outbox 与平台 turn/trace 对应。TURN_COMPLETED 表示输入轮结束，不能等同转账执行成功。逐轮完整 Token 投影与推荐 business_result 仍按原缺口处理。 |
| 日志 | `WorkflowTurnLog` → 原 OTel logger/exporter → `LogQueryController` | 上述 Jiuwen 五轮各回读一条 INFO，trace/session/turn 与原事件吻合。没有把 Core 控制台日志当平台业务日志；L2 服务每个等待/取消分支没有独立阶段治理日志。 |
| 模型指标 | Controller 的同一 model supplier → `WorkflowGenAiOwner.observe` → `NativeModelMeterObservation.actualProvider` → 既有 `GenAiModelMeter` | 原 meter owner 与模型 Trace 字段是两条证据链。此次只补 Trace 模型边界，不凭 span 数推导独立 metric 或费用通过。P05 父键传播已测；完整原生 Agent 身份、provider point/usage 和平台 metric_fact 同轮归属仍待验证。 |
| 工具/Agent 指标 | `ObservedWorkflowNode` 的真实 delegate 与业务 capture；`WorkflowAgentHost.execute` 内旧 `WorkflowToolBodyLedger/WorkflowAgentMetrics` | 新 L2 直接执行 pipeline，未经过旧 ReAct 函数体 owner。L2-OBS-METRIC-01 保留 WAITING_SOURCE；真实图节点执行不能代替原生工具 body 计量。没有补假 Agent 身份或重复计数。 |
| Jiuwen 图定义 | WorkflowPlan → compileObserved → canonicalDefinition/planHash → GraphPublisher → journal → 平台 definitionRef | 转账理解 `bank.request.understand.v1`，财富理解 `bank.wealth.filter.understand.v1`；动作图 `bank.transfer.demo.v1`、`bank.wealth.recommend.v1`，财富目录子图 `bank.wealth.catalog.v1`。理解节点仍是 TOOL，模型子 span 另行显示；不能伪标 SDK LLM 节点。 |
| 实际路径与动态展示 | 实际 node executionId、token handoff/claim → 冻结 journal → graph-runs → `TraceQueryService.attachBusinessRuns` → `GraphRunView` | 平台按实际 run、内容哈希、revision 绑定定义；UI 的回放仅给有 OBSERVED evidenceIds 的边动画。缺图时回退采集视图，不能把 span 同父关系当定义边。当前五轮 API 都回读到定义和实际执行边；页面实证由 A2 复用原件独立验证。 |
| 完整性和服务层状态 | Service 中 ASK、CANCEL、重复确认等分支；平台 BusinessRunAssembler | 服务层分支没有独立图节点；理解图 end 仅证明理解完成。理解与动作是分开的 handle，没有伪造图内串联边。五轮 API 均为 `executionListComplete=false`、`telemetryCompleteness=NOT_PROVEN`，未命中分支保留 UNKNOWN。当前不能宣称完整 L2 状态图或实时逐节点流式展示。 |

## 复用原件及运行绑定

candidate2 JAR SHA256：`4FAD1DCC9DE6C7F0524A08581ABD65115A5BEA486F892C546E496F2D5890C1D3`。manifest/startup 在 `tmp/test/product-align-runtime2-1126/`。这是旧依赖 JAR 上 javac overlay 候选，不冒称 Maven 全新打包。runtime2 的账户文件只是与 Spring 同 SHA 的只读副本；历史 same physical 声明已由 A4 撤回。candidate5 另用实际 JVM 属性、Spring 进程路径和 Windows fileId/samefile 核了同一原文件，原件 `tmp/test/product-align-runtime5-1126/actual-database-binding.json`。该更正不修改历史原件。

证据根目录：`E:/CodexScratch/1101/agent3/runtime2-l2-20261126/`。

- `bank-receipt.json`：只读银行 SQLite outbox 和图 journal，包含五轮原事件、原 execution 和关联键。
- `signal-receipt.json`、`signal-detail-receipt.json`：用 R4 当前实例本机凭据引用认证回读 9090；只持久化安全投影，不保存凭据或 Cookie。四个 UI session 共十轮原输入均被复用，无新银行请求。
- Jiuwen 转账 session `s3bce688a765d`；实际确认轮 turn `bd0abd7c-4399-4f22-b473-8fb39cd678c2`、trace `ca754b17f7ad9687efe06a26680057f3`、run `wfrun-36e49fd1-e7d0-4844-996b-6cdc61e9feb8`。`execute_transfer` execution `wfexec-b54f8374-a969-402f-b5cc-cb805b3a39d2` 一次，Mock 回执 `TR-DEMO-0001`，未确认旧 pending。
- Jiuwen 财富首轮 session `s8aeb0bd2e492`、turn `08553770-8122-47f4-b579-b2fa332067fd`、trace `4dba0753a48c04c2f068d4e928427c0f`、run `wfrun-e5792a72-ac4e-438b-9754-a9f33f5fc7ac`。原 UI 错拆两选项，未点击无效项；其业务对齐 FAIL 保留。卡片修复包与后续复验单列。
- Spring 转账 session `s90db3ad1c4b5`，三轮 trace `b962382074d73429b7a332fb9f6bf43c`、`2cd522f23b408b7fe82d4db56692f24d`、`fa5b7875a66cb71dba87ec3de499bb2b`。财富 session `se9dc8a899f04`，两轮 trace `3db16eb8a278764117326474f7a379f8`、`7b93b8137eacf905d6359a6cea89b0bc`；已从预置首轮选择基金。

按实际模型边界，Jiuwen 转账四轮分别 2/3/2/2，其中 L0/L1 为 1/2/1/2、L2 为 1/1/1/0；Spring 三轮 L2 分别 extractParams/askReceiver/askAmount 一个模型，最后一次 executeTransfer 节点。数量是已观测边界，不是供应商网络尝试或计费数。Jiuwen 第三轮转账理解实际 span 耗时 33292ms，没有证据解释原因，不推断重试。Spring 三轮与 Jiuwen 四轮的额外摘要确认语义保留待核，不能据轮数删确认。

## 命令、回执及停止点

读库：`python E:/CodexScratch/1101/agent3/runtime2-l2-20261126/read-bank.py`，退出 0。

认证回读：`pwsh.exe -File E:/CodexScratch/1101/agent3/runtime2-l2-20261126/read-signals.ps1`，以及加 `-IncludeGraphs`，均退出 0。HTTP 200 仅是回读前提，上表结论另核原事件、身份、定义和执行记录。

定向回归（私有模块、离线私有 Maven 仓；不发模型或银行网络请求）：

```text
mvn.cmd -B -ntp -o -s E:/CodexScratch/1101/agent3/transfer-llm-20261126/settings.xml -Dmaven.repo.local=E:/worktree/1101/agent3/java06-art-1120/m2 -Dtest=TransferUnderstandingGraphTest,IndependentL2ServicesTest,L2ObservationIdentityTest -Dsurefire.failIfNoSpecifiedTests=false -f E:/CodexScratch/1101/agent3/transfer-llm-20261126/workflow-bank/pom.xml test
```

PowerShell 实际调用对完整 `-D...` 参数使用单引号。首次未引号的 dotted 参数被拆分，Maven 在编译前拒绝，exit 1，原日志 `l2-observation-tests-attempt01.log`。修正参数后 8 tests、0 failures/errors/skips，exit 0，2026-11-26 20:41:53 SGT，日志 `l2-observation-tests-attempt02.log`；不把两次执行拼成一次全绿。

测试覆盖：真实 Core 工作者与本地 exporter 的同 Trace 父子、P05 上下文传递/释放、普通 IO 脱敏、PRESENT input usage 保留与 MISSING output usage 不补零、供应商 invoke 次数、原两 L2 业务定向回归。模型和业务工具明确使用 fixture，不作为在线模型、推荐来源或原生计量验收。

补丁 `l2-observation-fix/fix.patch` SHA256 `f37bf818ccdf926a9f1fcc63e8bcb66dceb05fc174079f6132b81f33bd2afe29`；`receipt.json` SHA256 `b32a61ab760ede0a9e778536dbb48e9e7fea86f1d2641afbb818d4ab21b5a49f`，路径在证据根下。已直接交 A4 装配、A2 消费原件并同步 A1。停止点：模型观测新差分运行 NOT_RUN；独立模型/工具指标保留缺件；A2 对当前图实页独立复核在账户项之后；不改正式案状态。

## candidate5 财富卡片复验（任务1，独立于模型观测补丁）

已实核 JAR SHA256 `3C2A46737A0DC25B00180B31C75910F587B723F63817C02F8785CD943DE9CCD9`，手机 5186 → 银行 18089；不新开服务。新 session `sbd11d3cc2fe5` 从预置「看看有什么理财产品」进入，首轮正确显示理财、基金、股票、保险、黄金；点击实际第2项基金，续轮完成。截图 `jiuwen-wealth5-first.png`、`jiuwen-wealth5-result.png`，只读原件 `bank5-receipt.json`，均在前述证据根。未点买入或产品解读。

- 首轮 turn `b292ab4c-cfab-4472-ae59-8cafd13d5e71`、trace `f685e2941c8a154fc1a85122f2cd064f`。
- 续轮 turn `5a4077d8-ccfe-4933-a9e8-a67b3747ea53`、trace `25b0d0d6a2c489611749597c3f29c328`；主动作 run `wfrun-a6c39781-95f0-435a-a970-f6eb231e57de`，目录子 run `wfrun-child-recommend_catalog-6d9de29f-c212-44fb-9306-3a02593c4278`。两个 Session 事件均 SENT，四个图运行 PUBLISHED。

卡片缺陷在 candidate5 的实际 UI 已修复；结果产品身份仍与 Spring 对照不同：Jiuwen 为 JJ-HS300，Spring 为 HTF-WJ。源码明确发现共享 `SharedProductKnowledgeController.recommend` 调用三参数 `wealthFilter`，使 locale=null；Spring `WealthFilterGraphConfig.executeWealthFilterNode` 调用带 locale 的四参数客户分支。`MockBankingService` 的稳健基金分支对 localizedRequest 分别返回 HTF-WJ 和 JJ-HS300，并且只有客户分支执行 risk ceiling。该共享接口差额已报 A1/A4，A3 仅在私有准备修复；未经同源修复复验，不签推荐业务对齐 PASS。模型观测新增小差分不在 candidate5，此次两轮不能用于签该差分。

A1 已采纳共享接口最小修复并指定 A2 为公共源码接收/运行更新人。A3 私有包 `shared-filter-fix/fix.patch` SHA256 `75834e91453798d9a7fd1a6ab855441e0e2803fedf0c72aff3707a7490a3834d`：仅接口调用增加 `zh-CN` 客户分支；测试相应改四参桩并新增实际候选 DB 稳健基金合同。`pwsh.exe -File E:/CodexScratch/1101/agent3/runtime2-l2-20261126/test-shared-filter.ps1`，javac exit 0，JUnit 6/6、0 skip，java exit 0；测试覆盖结构化字段、HTF-WJ 身份、EMPTY/UNAVAILABLE 和认证拒绝。首次 runner 把应有 6 项误写为 7，6 项成功但进程 exit 1；`tests-attempt01.log` 和首回执保留，修正 runner 后复跑 exit 0。`test-receipt.json` SHA256 `EB5CE58E7A7DE2E48606FACBBF5226F89CAB1EA43F860D2757F87D828B6C636D`。只读共享候选 DB，不改公共源码、不启停服务。接口运行更新及更新后财富两轮 UI 复验仍 NOT_RUN。

## 续修：工具计量与真实路径（2026-11-26）

用户要求继续修复剩余缺口。A1 已裁决本候选不改变 L2 执行架构，不空套 SDK Agent 壳；原生 Agent 生命周期本候选没有调用该 API 时明示 `NOT_EMITTED`，母项保持 PARTIAL/WAITING_SOURCE。业务 L0/L1/L2 的实际角色 Span、执行次数和耗时保持其原业务语义，不能用 SDK Agent 缺席否定已执行的业务角色。

本轮私有写域 `E:/CodexScratch/1101/agent3/l2-observability-20261126/`，同一 HEAD，独立源码/target，沿用已存在的私有 Maven 仓，没有复制依赖仓、修改共享 POM/索引或自行启动服务。

- `WorkflowToolBodyObservation` 只装饰 `execute_transfer`、`recommend_wealth` 的真实 Core `LocalFunction` 函数体。Schema 校验仍由原 LocalFunction 在进入体前完成；不计校验拒绝、取消、等待或模型理解节点。支持原 plain/context function，异步返回等真实终态后记录。重复装饰不重复计数，不重试或替换业务结果。
- `WorkflowToolExecutionContext` 在 `ObservedWorkflowNode` 真正执行 delegate 时绑定实际 scope/nodeExecutionId，退出恢复线程原值。观测保存真实 ENTER/RETURN/THROW、单调钟、实际 Trace/Span 和 run/node execution；不保存业务入参、输出或异常文本。
- 复用 `WorkflowAgentMetrics` 现有唯一 meter provider 与 `bank.jiuwen.tool.execution.count`，维度仍为 `tool_name`。新来源明确为 `BANK_WORKFLOW_TOOL_BODY_V1`；`wfbody-*` 是真实银行函数体发生号，不是 kernel invocationId，不构造 `ToolBodyExecutionIdentity` 或 `AgentExecutionIdentity`。真实函数体异常也计一次实际执行；记录与 exporter ACK 分开，测试通过不能证明已导出。
- 在实际工具 node span 保留无内容见证 `bank.workflow.tool.body.source/id/terminal` 和原工具名。图仍来自真正执行的 Core 定义和 token 转移；`ObservedWorkflowNode` 已补 `Error` 路径的失败节点记录，避免失败漏出实际执行清单。
- 两 L2 的现有业务角色 span 增加 `bank.execution.source=CORE_WORKFLOW_L2_SERVICE_V1`、`bank.sdk.agent.lifecycle.state=NOT_EMITTED` 及 `SDK_AGENT_API_NOT_INVOKED` 原因，不发伪 Agent duration。旧 ReAct 的原生生命周期资格、旧工具体见证不改。
- 平台 `BusinessRunAssembler.external` 当前把外部 run 的 `executionListComplete` 写死为 false，已直接交 A2 按 Core 封账和原合同修复，不能全局放开 Dify 或仅凭数量相等认完整。A3 不改平台文件。未编入图的服务分支仍不伪造节点；完整 L2 状态图没有因此宣告交付。

冻结交付 `delivery/fix.patch` SHA256 `6c743e61bd287ba929320d846a47c0c4c1d5c18216e2ac05e40e4398327fe05b`；`delivery/receipt.json` SHA256 `2f24c06894559d19ead3fd18a7679c0f3f216edbd0ea02a41869d1bbd7398eec`。9 个生产源、2 个测试，含每文件 baseline/after SHA，已直接交 A4 装配、A2 消费和 A1 管理。它与前次 `f37bf818` 模型观测包独立；candidate5 不包含本包，真实运行/指标回读仍 NOT_RUN。

实际命令在上述 receipt，参数沿用前节，模块替换为本轮私有 `workflow-bank/pom.xml`。`compile01.log`：71 源、compile exit 0。`tests01.log`：13 项，1 failure/3 errors，exit 1；旧 mock 未 stub 新编译器装饰方法、新夹具多包一层结果信封；修正后 `tests02.log`：13 项全过，exit 0。增加真实 Error 节点失败与上下文释放覆盖后 `tests03.log`：14 项、0 failure/error/skip，exit 0，2026-11-26 22:26:27 SGT 左右日志原时间保留。覆盖真实 Core 工作者、函数体而非组件入口、原 compiler 绑定、Schema 拒绝、双装饰、异步终态、观测故障不改原 throwable、disabled 不补样本及原两 L2 回归。受控模型和明确 fixture 不冒充在线来源。

## 共享接口更新后的 UI 首轮失败

A2 已于 21:44:14–21:44:58 SGT 交回共享 18085：新 PID 33788，JAR SHA256 `0CE3FACEAFC951E23D9710A17D35FD990018D9FDE05081ED5ADDA57AF05DCB4E`，49 文档/4 批/768 维发布；保护推荐入口返回唯一 HTF-WJ，知识入口 519066 为真实 RAG HIT。原件 `tmp/test/agent2-shared-filter-1126/switch-receipt.json`。A3 复用，不重复业务探测。

手机仍使用已实核 candidate5 SHA `3C2A4673...`、5186→18089。初始新 tab/session `sf34d2cd8bf01` 在点击前因会话中断丢失，点击工具明确拒绝，未提交银行业务。随后独立 session `s487f89d799d7` 实际点击预置「看看有什么理财产品」，首轮 2.7s 报工作流执行失败；未出现选项，未输入或点击第二轮。银行 outbox 为 `TURN_FAILED/SENT`，turn `04e90523-daae-4a60-9a6b-7b0e36afb9e9`、trace `4afc6cf56af63f697549f1b1eafb3c5e`，0 个图运行；stdout 错误链为 `ROUTING_MODEL_FAILED` / `ROUTING_RESPONSE_INVALID`。失败发生在 A4 路由前置，未把它归因共享接口。

原件在本轮私有写域：`ui-s487f89d799d7.json`、`wealth-after-update-first-failure.png`、`wealth-after-update-first-failure-dom.txt`；认证只读回执在前轮目录 `signal-ui-s487f89d799d7.json`，5 个 span，HTTP/API 均成功读取。`read-ui-run.py` 与 `read-signals.ps1 -Candidate5 -IncludeGraphs -SessionId s487f89d799d7` 均 exit 0。A4 已直接收到精确身份核原模型响应，A2 独立核收。该首败保留 FAIL，不以失败首轮替代要求的财富两轮终验；待路由差额处理后由 A3 唯一正常 UI 预置复验。

## 中断后补测及 r2 更正

对已交 `6c743e61` 包补充真实节点 Span 见证断言后，`trace-binding-tests04.log` 实际为 6 项、1 failure、exit 1。此前 14 项的工具体计数/run 绑定与 Error 路径范围保留，但旧包“node span 已记录 body 属性”的结论撤回：`OwnedSpanContexts.alias` 使用 `Span.wrap`，它有真实身份但不可写；不能通过 `Span.current()` 写入原节点 Span。

r2 由创建节点 Span 的 `WorkflowExecutionObserver.Observation.writableSpan()` 返回实际可写对象，仅在该节点调用期间绑定至 `WorkflowToolExecutionContext`，工具体捕获后写见证；结束恢复原线程上下文。原有 `OwnedSpanContexts.alias` 策略不变，不建第二个 span 或 exporter，也不借全局 last-span 关联。异步终态在原 LocalFunction 完成前写入该节点，仍不改变业务输出或调用次数。

修正后 `tests05.log`：14 项、0 failure/error/skip，Maven exit 0，2026-11-26 23:40:59 SGT；包含之前失败的实际 `graph.node.execute_transfer` 上 source/id/RETURN 断言。生产源 11 个、测试 2 个。新冻结包 `E:/CodexScratch/1101/agent3/l2-observability-20261126/delivery-r2/fix.patch` SHA256 `655dc447f61c8fd4a08311bb595ce45fd20bfcab6783675846cd0567e8ed7779`，`receipt.json` SHA256 `374ebf98d7afb7db3484fbd4c7b13ba55c8119f2b1390b317ba08934672f4d1c`。r2 相对原 baseline，完整替代 `6c743e61`，不是重复叠加；已直接交 A4、A2 和 A1，旧包与所有失败原件保留。源码组件通过，装载、实际 MetricData/metric_fact、平台实页与财富两轮终验仍未因此签通过。

失败路由的同 Trace 安全结构回读 `routing-response-shape.json`：唯一 `layered-routing.model` span `59255985c93d4286` 无普通 `ai.io.response` 属性。只读脚本未复制 prompt 或 reasoning。现有原件不足以断言哪个意图字段错误，已请 A4 核 null/空响应或包装解析；不凭猜测修改其路由或重复银行输入。

## 1127 重启恢复与财富两轮实测

重启后实核 5186/18089/18085/9090 等旧实例不再监听，旧 PID 不存在；旧 READY 不作为现况。A2 负责恢复平台/Collector/Prom/共享 Spring，A3 按银行实例归属恢复原 candidate5；没有停止未知进程或覆盖旧运行目录。

新运行目录 `tmp/test/agent3-bank-restore-1127-01/`，只读复用原 JAR SHA256 `3C2A46737A0DC25B00180B31C75910F587B723F63817C02F8785CD943DE9CCD9` 与原 `source-manifest.json`，另存 `restore-source-manifest.json` 绑定原件。新 startup/log/data 独立，旧 `product-align-runtime5-1126` 的 startup/data/log 保留。启动器仅更换本轮输出路径、引用原固定 JAR 路径及兼容健康响应字符串/byte[] 解码。首试因新 logs 目录未建，在 Start-Process 创建前 exit 1；补日志/数据目录后原启动器 exit 0，银行 18089 PID 15156，runtime-info 200/ready/owner_registered/Trace 均为真、closure 与固定 JAR 相符。UI 5186 PID 3680，源码 HEAD `d1f34a9498f2f93ea6eae065efee334cc5c61231`，原有未跟踪 output 保留。恢复及本轮操作均未确认旧 pending。

A2 恢复原共享 Spring `0CE3FACE...` PID 552 并证 49 文档/4 批/768 维发布及真实知识 HIT、基金 HTF-WJ 后，A3 唯一执行手机正常两轮：

| 实际 UI 操作 | 同轮身份 | 结果 |
| --- | --- | --- |
| 点击预置「看看有什么理财产品」 | session `s194eeb89ed7a`；turn `1f0d806b-e6bb-4704-a353-f9cb6f8b9678`；trace `94cb7c3c142927df51718daff28f2876` | 显示理财/基金/股票/保险/黄金五项，等待选择 |
| 点击实际第2项「基金」 | 同 session；turn `383b8ea3-01f0-4af0-8f25-1d6575ad9107`；trace `e3a6517c8a4966f2684bfb7f6465477f` | 返回唯一 HTF-WJ、汇添富稳健债券、R2，与既有 Spring 同入口/选基金对照一致 |

两事件为 `TURN_COMPLETED/SENT`。推荐主 run `wfrun-7c2e3729-4671-42e3-8fad-122fc9d65e3e`，目录子 run `wfrun-child-recommend_catalog-fe7a5001-3024-4ef9-8802-7e3398fd4300`，连同两轮理解图共 4 个 journal run 为 PUBLISHED。A3 认证只读回读两 Trace 各 11/22 span、各一条 INFO；A2 已独立认证回读并继续逐字段核收，不新增银行输入。

同目录 `wealth-two-turn-receipt.json` SHA256 `378893f9dbca55ba1af4d3d49b7527eb9226b6eb32a86681ec7c9ff0b160da8d`，包含原 outbox/graph 原件、启动及源清单哈希、UI 自动点击与只读自动验证分开登记，人工操作为 0。截图 `wealth-first.jpg`、`wealth-result.jpg` 和 DOM 原件同目录。`read-ui-run.py`、认证 `read-signals.ps1` 均 exit 0，源 JAR 前后 SHA 相同。只执行上述两轮，无买入/产品解读/转账。

共享推荐 locale 差额在本例实际验证修复；此前 `s487f89d799d7` 路由首败仍保留，不凭一次同候选重启后的成功关闭其根因。本轮 Session business_result 仍为 WAITING_SOURCE/NO_EXTENSION；r2 未装载，不能签真实工具计量或完整观测母项。现役平台仍原后端，A2 的图完整性新源码另有 37 项组件验证，未把本轮 UI 签成该新平台包通过。

重启后对旧首败做了一次同 Trace 认证读回，确认原 H2 的失败轮及 5 span 仍可读。`signal-ui-s487f89d799d7.json` 是当前回读安全投影，查询时间已刷新，不能冒称最初 HTTP 采集时间；银行事件/原截图未改。读回脚本现改为 CreateNew 输出：路径已有时另存带时间戳的读回文件，并支持显式本轮输出目录，避免后续覆盖旧投影。

## r2 与模型观测组合制品准备（1127）

不等待共享服务时，A3 已在私有源码合入前次 `f37bf818` 两模型源及其原身份/IO/usage 测试，与 r2 组合回归 `combined-tests06.log` 为 14 项、0 failure/error/skip，Maven exit 0，00:43:28 SGT。公共源码、POM、索引未改。

私有候选 `E:/CodexScratch/1101/agent3/l2-observability-20261126/candidate-prep-1127-01/workflow-bank-candidate.jar` SHA256 `8D1B92B603251801CD33C888FBAF6AD3936B2772BEBF5CA0522CEE03DBA4317A`。在原 3C2A 固定依赖 Boot JAR 上覆盖 13 个生产源对应的 43 个 class，逐 entry 校验其他 JAR 内容字节完全相同。`source-manifest.json` 列每个源/class 哈希及两个补丁来源。它是私有 class overlay，不冒称 fresh Maven package、正式完整准出或已运行候选，不包含 A4 路由修复。

为核实际装载闭包，另从该 JAR 提取生产 class，并逐一验证实际 216 个嵌套依赖：能复用既有提取物且字节相同则复用；缺件/不同时只从本候选 JAR 提取到私有 artifact-libs，不新建 Maven 仓。首次沿用旧 staging 目录的预检缺 `business-result` 精确版本，预检 exit 1 后脚本误继续，测试发现 class 缺失、exit 1；该次 `artifact-tests.log` / 首回执保留并视为无效类路径尝试。修正为依赖逐项精确路径、前置失败即停止后，`artifact-classpath-receipt-r2.json` 与 `artifact-tests-r2.log` 证该实际制品类路径下 14 项全部成功，java exit 0（00:51:12 SGT），无银行/模型网络输入。制品准备及装载组件范围已交 A4/A1，实际银行窗口/MetricData/metric_fact 及新平台实页仍 NOT_RUN，待单写装配与窗口协调。

## 单次明确确认：私有差分及公共接收（1127）

A1 采纳 Demo 内单次明确确认，优先于扩大观测。先复用双栈已留截图和实际请求核对：Spring 金额卡按钮为「确认转账」，现有 `InputFormCard` 发送模板文本 `转账500元`，收款人继承当前会话；Spring askAmount 经模型提取参数齐备后执行 Mock。该请求没有独立确认字段或请求内收款人。Jiuwen 原同类金额文本进入 ASK_CONFIRM，因此多一次确认。本次未重复发银行输入定位。

A3 私有写域 `E:/CodexScratch/1101/agent3/transfer-confirm-1127-01/`。仅修改 `TransferL2Service` 并增加 `TransferConfirmationSubmissionTest`：ASK_AMOUNT 服务端金额卡显示已选收款人，复用现有 form 协议提交 `确认向李小白转账 CNY {amount} 元`。原始提交必须与当前 session 的 ASK_AMOUNT、收款人一致，CNY 和正金额合法，且真实理解调用的提取结果与原始收款人/金额一致，才复用原 confirm 路径执行一次 Mock。普通补金额仍需单独确认；取消、错名、非法币种/金额、模型冲突、重复提交不得新增工具执行；未知工具结果不重试。不支持安全模板字符的姓名保留原分步确认。资金接口仍为 Mock，未加载或确认旧 pending。

冻结 `delivery/fix.patch` SHA256 `71ee9d4576070059b8ad19a786aa910093de272b3ce74b5528dca76323b51fe8`，`delivery/receipt.json` SHA256 `3e7a581d12c27275d63e94aff6e3dac8aedb21284a488381af3d3307dd11ebe3`，`delivery/A4-wiring.md` 给出两个公共 Controller 接缝：仅用 original 判定 CONFIRM_INPUT 并传原文；传递 reply.cards()。不以 L1 改写结果升级确认，不改共享 UI。

实际 Maven 命令与各测试 XML 在 receipt；`tests01.log`：7 项新确认测试及原 14 项 L2/观测回归共 21 项，0 failure/error/skip，exit 0，2026-11-27 01:00:22 SGT。模型为明确受控 stub，工具为真实 Core Workflow 内的 fixture LocalFunction；这是组件结果，不是在线模型、UI 或现役装载通过。私有 8D1B92B6 候选不含这次确认差分。

续作实核 E 工作树分支 `codex/jiuwen-dependency-upgrade-1119`、HEAD 已到 `9315fedccf931311d42b46b6f2fcee2efc8ec7d5`（共享推荐修复提交），暂存为空，在途修改保留。已只读看到 A4 接入两个公共钩子、转账源和测试，并补 `WorkflowTurnLog.failed` 及 catch 调用；A3 不重复写入。A4 当前组合回执 compile exit 0，60 项中 59 成功、1 失败（账户日志时间边界断言），test exit 1；不能写组合 PASS。待 A4 固定组合 JAR/source-manifest 与通过的实际回执，再由 A1 协调运行窗口。现役仍 3C2A，新增单次确认实际 UI 为 NOT_RUN。

## 旧失败日志缺源的接续边界

A2 独立原件 `tmp/test/agent2-joint-obs-1127/attempt-01/validation-scoped.json` 核新财富两轮身份、Trace、日志和四图一致；旧 `s487f89d799d7` 仍为失败 Session、ERROR Span、0 图，按 trace 查询日志 0 条，登记 `OBS-FAILED-TURN-LOG-01`。该回执总体状态 `PARTIAL_SOURCE_FAILURE_LOG_GAP`、exit 2，未以新成功覆盖旧失败。

缺源已交 A4 的真实总输入失败边界，当前源已有内容无关的 `workflow.turn.failed` ERROR 事件，绑定实际 root/request/session/turn，记录发生在结算前且不声称持久结算通过。原失败历史不回填、不改写；新候选的日志实际导出和认证读回仍 NOT_RUN。原生 SDK Agent 生命周期保持 NOT_EMITTED，工具计量的 MetricData/metric_fact 与平台新候选实页另门等待，正式母项状态不变。

## runtime6 正常单次确认实测与工具体核收（1127）

生产修复：A4 已一次装配本线确认差分、r2、模型观测与其路由修复。必要源码及实际 JAR 类路径测试各 60/60、exit 0；此前 59/60 的账户时间断言失败保留 `tmp/test/layered-routing-1127/attempt-04-failed-clock`，负责人只修测试混钟判据，没有改生产时间逻辑。新固定 JAR `tmp/test/layered-routing-runtime6-1127/workflow-bank-candidate.jar` SHA256 `F7D366A2F57E51386AE63052D3ED13461DD7999F2D2D9ECBA5759A239A9291A7`，原依赖闭包上的 class overlay，不冒称 fresh Maven package。18090 PID 1952、手机 5187 PID 19036，原 18089/5186 保留。A3 的 `preflight-runtime6.py` 实读 runtime-info 指纹/owner/Trace、制品哈希和实际 JVM 数据库参数，和 Spring PID 552 `samefile=true`，原库 SHA `16A652CC...` 未变，exit 0；0 个业务输入。

测试/证据补强：A1 已明确授权 READY 后由 A3 唯一执行新会话转账。session `sb59ae2168217` 从实际预置「我想转账」进入，点击预置「李小白」，金额卡本地选择 ¥500，确认前保存页面/DOM并只读银行 journal 与认证 Trace。此时只有两轮理解图，0 转账图、0 `graph.node.execute_transfer`。随后只点击一次「确认转账」，UI 实际发出 `确认向李小白转账 CNY 500 元`；第 3 次输入后返回 `TR-DEMO-0001`、李小白、500 CNY，不再出现第 4 次确认。没有输入或确认历史 pending，没有扩跑取消/错名/重复在线分支；这些复用 21 项组件覆盖。

| 轮次 | turn | trace | 原件结果 |
| --- | --- | --- | --- |
| 预置入口 | `082ff86d-8d3f-49f8-b58f-ef4aa02a202b` | `56534f9c505057791dfb9b8bdda86a5d` | 等待收款人，11 spans、1 INFO |
| 选择李小白 | `86e9d58f-c653-4caa-a245-488afefa7999` | `a5169d4298ac2876838ec24d75e5d0cf` | 等待金额，11 spans、1 INFO |
| 金额卡明确确认 | `11e19cf1-4b08-49dd-af63-279277bd9a1f` | `1d1cfc06f0c1f95dd6bd84870ee0a6a9` | 16 spans、1 INFO，单笔 Mock 回执 |

三轮均 `TURN_COMPLETED/SENT`。确认轮 Session `business_result=AVAILABLE`，唯一 `execute_transfer` operation `op-xqhjnkzw-1`、attempt 1、receipt_kind `DEMO_SIMULATION_RESULT`。主 run `wfrun-f4e70e4c-eb81-4d5b-929b-a1d65ba50e7f`、工具 node execution `wfexec-fe0a2895-0288-4a0a-812d-0923b0b96291`、Span `090c374ee14a8f3e`，实际 `BANK_WORKFLOW_TOOL_BODY_V1` / `wfbody-067cca45-8bad-4856-a65d-8ff6dad62a35` / RETURN；绑定同 `bank.input.execution.id=87c602ed-bad1-4067-9e34-adfda6e1886a`。三轮各一个真实 `bank.transfer.understanding.model`，实际模型 sensenova-6.8-flash-lite，普通 `ai.io.prompt/response` 均存在，仅保存长度/哈希；确认轮 input/output usage 为 330/219。A2 独立认证回读同 body 的 ENTER/RETURN、run/node execution 和 Session 回执；原件 `tmp/test/agent2-joint-obs-1127/transfer-r2-01/`。

本线原件在 `E:/CodexScratch/1101/agent3/transfer-confirm-1127-01/runtime6-evidence/`，`before-confirm.jpg` / `after-confirm.jpg` 及 DOM、`preflight.json`、银行前后快照和认证回读分目录保留。`single-confirmation-receipt.json` SHA256 `4F2FC71FBACD1F11D2ED077DE9E0B683F8AAB15B7B597C35993CEBA942959821`；`verify-ui-receipt.py` exit 0，结论仅 `PASS_SCOPED_NORMAL_SINGLE_CONFIRMATION`。UI 操作为自动点击，人工操作 0；银行读取、平台认证验证另登记。

采集工具更正：最初 `read-signals.ps1` 沿用旧候选硬编码 `4FAD...` 且过滤掉 bank.workflow 属性，该投影的候选标签无效，不用于制品绑定；新回读 `after/signal-ui-sb59ae2168217-readback-20261126T1721182498722Z.json` 显式绑定实际 startup SHA，保留工具体属性及正确 `ai.io.prompt` 存在性。中间一次误查 `ai.io.request` 不作为 prompt 缺源。确认前 `before-check.json` 的 body 属性数因过滤未捕，已在最终回执降为 NOT_CAPTURED；确认前零执行由当时两理解图、0 转账图和0执行 Span及 A2 原始独立回读核收，不用漏字段作零证明。所有旧投影保留，没有重跑业务修饰证据。

正式案净变化：正常单次确认交互差额限定闭合，原生 SDK Agent 生命周期仍 NOT_EMITTED；本轮不是全部异常、多语言、服务完整状态图或正式父案准出。

## 确认轮工具指标只读核查（1127）

按 A1 要求，确认后未再发银行/确认请求，沿现有 Collector / Prom 原件核查。`audit-tool-metrics.py` exit 0，`metric-audit-receipt.json` 登记源、采集和归因范围。固定 F7D 源复用 `WorkflowAgentMetrics` 唯一 `OwnedSdkNativeMeterSource`，scope `bank.native-execution`；r2 的真实 Body.finish CAS 终态后对 `bank.jiuwen.tool.execution.count`、unit `{call}`、唯一 datapoint 维度 tool_name 加 1。启动每 10s 向 4318 发射，当前未配置逐 MetricData 或本轮指标 exporter 回执；`trace-sender.jsonl` 仅 Trace，不能代替指标发送原件。

现役 Collector PID 16504，配置 `tmp/test/collector-metrics-recovery-1126/candidate-http.yaml` SHA `8B9893E35EEF8A2626D670AA19A9579C67BD0E7788E4B5540C0CA4AA93EFB2F0`，metrics 经 transform/metric_mask 同时到 JSON 平台和 Prom exporter。9464 原始行实际存在 `workbuddy_bank_jiuwen_tool_execution_count_total{otel_scope_name="bank.native-execution",system_key="mobile-bank-jiuwen-java",producer_id="mobile-bank-jiuwen-java-workflow",tool_name="execute_transfer",...} 2`。Prom 相同系列在 17:16:40Z 采样为 1，17:17:55Z 为 2；本轮工具 result_returned 为 17:17:36.5781374Z。这个共享累计序列有确认窗口内 +1，但没有进程/实例/run/session/body 标签，不能把累计 2 签成本轮两次，也不把时间重合单独签成唯一 owner 的 MetricData 身份。

原 HTTP 和整响应 SHA 在 `metrics-readonly-02/collector.json`、`prom-instant.json`、`prom-range.json`。首查 `metrics-readonly-01` 漏实际 workbuddy 命名空间而返回空，保留为查询错误，不登记遥测缺源。当前首缺是本轮逐 MetricData/发送回执及共享累计源的进程归因；平台治理 metricId/query/fact 为何未命中的独立回执由 A2 继续核，已交原字段和工具时间。本线不改共享配置或 metric 维度，r2 Trace 见证不替代指标。指标母项仍 PARTIAL。

上述 14 份精选回执、前后银行/认证投影、指标 HTTP 和两张截图已按原字节复制到 `docs/tests/observability/evidence/l2-transfer-single-confirmation-1127/`；`manifest.json` 登记原始路径和逐文件 SHA，私有原件未动，归档命令 exit 0。启动模板 `startup.json` 的 sourceHead 仍为历史 d7c2b04，实际冻结 `source-manifest.json` 是 9315fed 加逐源快照，artifactTests 字段仍 PENDING；真实单独 `artifact-test-receipt.json` 为 exit 0。已交 A4 另存元数据更正，不覆盖已验原件，不把模板旧 HEAD 当本候选实际源码。

A2 随后发现接收端当前只允许 `workflow.turn.observed + INFO`，正在补严格匹配的 `workflow.turn.failed + ERROR/17` 及两入口测试。该新增事件的接收兼容差额与旧 3C2A catch 未调用失败日志分别记账，不能只凭接收白名单把旧零日志归因平台，也不能把新补丁回填为旧发送原件。现阶段新失败事件的实际导出/接收验证待 A2 原件，原 `OBS-FAILED-TURN-LOG-01` 保留。

### A2 独立平台核收与指标首阻层补记

A2 原件 `tmp/test/agent2-joint-obs-1127/transfer-r2-01/validation.json` 的独立校验 exit 0，限定状态 `PASS_SCOPED_SESSION_TRACE_LOG_AND_BODY_IDENTITY`：确认前两轮 0 实际工具体，确认轮唯一 body 的 ENTER/RETURN、run/node execution、单笔业务结果与三轮日志一致。逐 MetricData 原始发送仍 NOT_CAPTURED，SDK Agent 原生仍 NOT_EMITTED，父案 PARTIAL 不变。

指标现役认证查询原件 `tmp/test/agent2-joint-obs-1127/transfer-r2-01/metrics-03/batch.json` 与 `receipt.json` 已消费：`POST /api/v1/metrics/query/batch`，Java system、5m 桶、17:10–17:25Z，AGT-020 / canonical `ai.agent.tool.execution.count` 返回 `status=WAITING_SOURCE`、`source=catalog`、`points=[]`。**当前可确认的首阻层是目录治理直接短路查询**，不是这份响应证明 H2 无 Fact。旧“平台为何未命中待核”据此收敛；本轮实际 MetricData 是否逐点通过接收/H2 的缺件仍保留。

源码 `semantic-mapping/openjiuwen-v1.yaml` 已把 `bank.jiuwen.tool.execution.count` 映射 AGT-020。`requireNativeToolSource` 要求 ACTIVE/openjiuwen-v1 系统登记、scope `bank.native-execution`、producer 登记及 resource.system_key；point 只有 tool_name 单属性，且为整型 monotonic counter、合法 temporality 与时间。当前 9464 可见标签与该来源身份吻合，但不能倒推未捕获 MetricData 的每个 point 都通过完整接收合同。A2 的 15 秒采样原件为 17:16:45Z=1、17:18:00Z=2，本线 5 秒采样为 17:16:40Z=1、17:17:55Z=2，分别保留各自采样时刻；该段未见 reset，仍不替代共享 owner 的逐轮归因。没有新增银行输入，没有修改平台目录、共享配置或正式状态。

## 任务2：工具来源与推荐投影准备（1127）

本单元按 2026-11-05.r2 接续，实核 E 分支，开工 HEAD `f4d51589b4ac0407d65a467d11bf88f8596bfe57`，随后 A4 银行模块提交 `79e0ce2`；制品仍按各自冻结原件绑定，不以当前 HEAD 追签历史。私有写域 `E:/CodexScratch/1101/agent3/task2-source-closure-1127-01/`，复用既有 216 依赖和 Maven 缓存，无新银行/模型输入。转账复用前节 F7D 同轮，财富复用 s194 两轮及共享 HTTP 原件；余额和产品解读沿 A2/A4 原件，不为计量重跑。

### 工具指标最小接线与 Demo 边界

生产准备：私有 `WorkflowToolMetricEvidenceExporter` 在原唯一 MetricExporter 路径同步保存真实 SDK MetricData 的受控 typed snapshot，保留 resource/scope、类型、单位、monotonic、temporality、原 start/end nanos、tool_name 和 long 值。异步完成单独保存 snapshot SHA 与 delegate 的真实成功/失败；不保留可复用 MetricData 对象引用，不改集合、返回或异常，不重导，不新建 reader/provider。run/PID/候选 SHA 只在证据外壳，不作为指标标签；不是 OTLP wire bytes，也不代表平台落库 ACK。空批不补零，非法额外内容不复制。

私有 `WorkflowAgentMetrics.source` 增加显式 opt-in 分支，以既有公开 `OwnedSdkNativeMeterSource` 构造器装饰同一 exporter；关闭时仍用旧 otlp 工厂。保旧端点、header、timeout 和周期约束，无需 business-result/genai-metrics/Core 新接口。四项待装配配置是 `workflow.bank.tool-metric-evidence.enabled`、绝对 `directory`、最终实际 `candidate-sha256` 和真实 startup 的 `runtime-id`；当前未启用，不改现役实例。需注意 meter 源虽在 business-result 目录，实际由 genai-metrics POM include、business-result POM exclude；只改并重建后者不会改变该 provider。

测试/证据：`attempt-03/receipt.json`，7 项 SDK/exporter/配置窄测，compile/test exit 0。真实本地 SDK collection 只向原 delegate 导出一次，验证复用内存快照、异步完成、记录失败不重试/不改原结果、原 delegate 失败/throw、标签裁剪、空批及生命周期透传。`delivery/fix.patch` SHA `96687e7f780fcf05c1cdbcc90cbb9c5a47851a17255acc2a1cbe20fadbd85bcd`，只为私有接线和用例；现役 MetricData 留证仍 NOT_RUN。

最小 Demo 展示边界已交 A2：正式 AGT-020 保持 WAITING_SOURCE。在来源诊断页以单独白名单 MetricQueryPort 复用 PrometheusRangeClient，只查固定原始工具 family、服务端系统 ACL、producer/scope/tool/time，展示实际累计点、采样时刻和 reset/共享 owner 边界，不并入正式目录结果、不允许任意 PromQL或伪 run 标签。现有 MetricsQueryService 与 PrometheusMetricQueryAdapter 都有目录门，不应全局跳过它们；现成转账桥只读已有原件。H2 Fact 未有原件则不签，目录空响应不能当无 Fact。

接口查证使用 find-docs/Context7，并对照本机 1.64.0；版本固定的 [MetricExporter](https://github.com/open-telemetry/opentelemetry-java/blob/v1.64.0/sdk/metrics/src/main/java/io/opentelemetry/sdk/metrics/export/MetricExporter.java) 与 [MetricData](https://github.com/open-telemetry/opentelemetry-java/blob/v1.64.0/sdk/metrics/src/main/java/io/opentelemetry/sdk/metrics/data/MetricData.java) 是本次装饰和同步快照边界的参考，没有引用 main 分支变化代替当前版本。

### B7-14 / OBS-4SIG 推荐投影的确定阻点和私有适配

银行已存在 opt-in 推荐 binding，只输出 `DEMO_RECOMMENDATION_RESULT_V1` 的 `recommendation_count`，不输出产品、收益、质量。父图 compileObservedCore 将同一输入 capture 传给目录子图；共享响应经现有 SharedProductRecommendationClient 别名归一后可被 projector 接受。现役未开 `bank.business-result.recommendation-v1-enabled`，历史 no-extension 不回填。

新用例重放已存在 `tmp/test/agent2-shared-filter-1126/post-switch-recommend.json`，实际运行 Core 推荐父子图、同一 admitted input 的 capture、SDK durable settlement/outbox，不访问共享 HTTP 服务。`attempt-01` 12 项，10 成功、2 失败，exit 1：一项是测试 exporter 未 stub flush（已修）；另一项是确定兼容缺口——银行已产唯一推荐 op，但固定 `agent-service-adapters-agentcore-ext:0.1.3-bank-product-explanation-20261126-01` 的中心 `BusinessResultProjectionEncoder` 不允许推荐 kind，持久结算抛 BUSINESS_RESULT_INVALID。因此不能只开银行开关，更不能让观测摘要破坏真实业务终态。

按 A1 裁决，Core 与 SDK 现役原目录未改。私有适配只在该 SDK 中心编码器沿 PRODUCT_EXPLANATION 机制新增推荐 kind，与 recommend_wealth 双向绑定、限 DEMO/COMPLETED/TOOL_STATUS，receipt 只准 0..32 整数 count；保原身份、attempt、returnedAt、大小与字段限制，不借用别的 kind、不绕过中心编码器。`attempt-04-sdk-private` compile/test exit 0、19/19：7 项计量/配置、6 项推荐 capture/outbox、4 项中心推荐编码与负控、2 项既有产品解读兼容。开关关闭、EMPTY/UNAVAILABLE、错误产品、错误 node/tool、重复执行观察及未进入工具的澄清轮都不造推荐成功；新 SDK 私有中心适配后的真实父子图输入可结算出唯一 count=1，原子图/输入身份保持。

冻结 `sdk-delivery/fix.patch` SHA `94f7845808dac842c5dcad314b270fad02b6b7e001d2fa0cace0f2875ff36ae8`，`sdk-delivery/receipt.json` 列实际旧依赖 SHA、源 SHA、独立测试和拟新坐标 `0.1.3-bank-recommendation-20261127-01`。这是单类私有编译适配，不是 SDK 全模块 fresh 发布、银行装载或实际平台准出。平台 validator 源已有同类合同，实际接收版本由 A2 核；只有新 SDK 固定载体与接收方同窗 READY，才一次装配 opt-in + MetricData 留证并用唯一正常财富两轮验证。本轮未开启，也未重发既有财富输入。

## business-result 可重建修复及新 producer 版本（1127）

生产修复：依 A1 明确唯一写域，先逐项核 runtime7 的 `business-result-provenance.json` 与 run23，原 62 份主源一致、已装 53070054 JAR 未变。当前 POM 相对发布 POM 仅 spec 与测试 agentcore-ext 两版本差，已对齐 `0.1.3-d86-h02-p09dispatch-abi-compat-1119-01` 和 `0.1.3-bank-product-explanation-20261126-01`。主源/测试在新私有 root 离线 package，不复制 Maven 仓、不 install、不改现役 consumer。

窄测另发现并修两项真实问题：内部 `NOT_ENABLED` 不在固定 SDK wire reason 枚举，现仅 wire 映射已有 `NO_EXTENSION`，内部/restored snapshot 仍保留 NOT_ENABLED；`NativeExecutionMeter*.class` 误排银行自己的 NativeExecutionMeterRail 与 OpenLlm（旧已发布包也漏），现收窄为接口与其内部类型的精确排除。后者由实际 JAR 类型装载确认：旧包 exit 1，新包 Rail 实例化与自动配置方法解析 exit 0，未发模型/银行请求。

测试/证据：`E:/CodexScratch/1101/agent3/business-result-repro-1127-01/` 首轮31项1 error（NOT_ENABLED），第二轮31项全过/package0但实包漏Rail，第三轮31项、0 failure/error/skip，offline package0；115个 class 与本次编译逐字节相等，canonical HandoffKeyword 继续从同一原源生成。所有原日志/失败输出保留，未拼成旧整体通过。

A1 要求 producer 避免旧坐标覆写后，canonical 自身版本已独立改为 `com.bankdemo.jiuwen:business-result:0.1.2-bank-result-repro-20261127-01`；两个依赖和现役银行 consumer 的旧锁不变。仅版本增量 package 明确 Nothing to compile、tests skipped，复用31项；115class全字节不变，新旧包仅 MANIFEST、pom.xml、pom.properties 三项版本元数据差。最终独立 create-new 制品和7份源码快照在 `delivery-r3/`，JAR SHA `BA3899B4375D53C069499A1224186BD799BB965E58EFA1CE1694E4F27BCAE7CA`，receipt列7个待暂存文件/SHA，由 A1 单写。原53070054 JAR/POM SHA前后未变、新坐标未 install；新库是普通 JAR，没有 BOOT-INF，不冒称银行整包验证。

文件更正：版本写入脚本曾将 CRLF 写成 CRCRLF，r2 metadata 包撤回；已恢复原行尾，diff --check exit 0。r2日志/回执保留，但其私有 target 二进制被更正 package 覆盖，原 F4D 哈希已不能重验，不能宣称该旧二进制还在。未影响现役或已装缓存。r3 另建独立副本与源快照，不再以可变 target 作交付。SDK 新发布、银行新装配、正常财富 opt-in 实测及指标正式目录均未因此转签；正式案净变化仍为0。

### producer 接收与 MetricData 独立拆包

A1 已将 r3 七文件提交为 `1048dbf34b9d1bf6e83d0b2b2fb4b5b5a0000d12`，现役 consumer 仍用原制品。新 producer 的可重建与定向结果不转签当前银行运行。

依 A1 要求，旧 `96687e` 混合准备包不得整包应用。计量部分已独立冻结到 `E:/CodexScratch/1101/agent3/metricdata-only-1127-02/delivery/`：`fix.patch` SHA `B1F3A3421D00B4707276212B552EAFE929475DE0796BEF9FE1E849B8B012A471`，只有 workflow-bank 两个生产源与一个测试类。推荐回执、SDK 编码器、Controller 和 POM 均不在本包。仓库根按 `--directory=demo/mobile-bank-jiuwen-java/adapter/workflow-bank` 应用，已执行 `git apply --check` exit 0，未写共享源或索引。精确 source baseline/after SHA、命令及范围见该包 receipt/README。

这个独立版本默认关闭，只在实际 `workflow.bank.data-dir/tool-metric-evidence` 留证，runtime-id 必须匹配本轮父目录名、候选 SHA 必须等于现有 closure-fingerprint。默认上限为6个有效批、每批2个固定工具点、总64KiB（含完成回执预算）、首个有效捕获起120秒；批数/字节/时间可在固定边界内收紧或调整，达到任一上限即纯透传原导出。没有额外 provider/reader、没有 run/session/trace 等指标标签，没有用户/模型IO或秘密；本地证据身份外壳与 metric 维度明确分离。没有工具点的空批不造0或启动采样窗。

`metricdata-only-1127-02/attempt-01` 仅此一个测试类，javac/java exit 0，10/10、0 skip。新增预算、默认关闭、候选与运行目录负控及负 nanoTime 窗口覆盖，与此前7项混合包结果分记；未选择或编译推荐/SDK适配测试，当前模块不含已知 SDK 拒绝的失败用例。真实留证装载仍 NOT_RUN，AGT-020正式目录仍 WAITING_SOURCE。

本次已固定的 CodexScratch 原件按 A1 要求原位保留；后续新运行与缓存落在用户指定 `E:/worktree/1101/agent3` 下，不再新建其他根目录。

独立包随后补完低字节预算边界：显式最小预算首批放不下时立即锁为预算耗尽，后续纯透传，不再尝试读/序列化 MetricData。`attempt-02` 同10个测试方法再次全过，包含第二次调用对原 MetricData 的 `verifyNoInteractions`。最终用 `metricdata-only-1127-02/delivery-r2/fix.patch`，SHA `A6BA5969C8C001B603EAB9371B3F94337622063697B848C9B47077E1B7A834C2`，原 baseline 的 apply-check exit 0；若别处已经接过 b1，仅用 `from-b1.patch`（SHA `04F8247B246B30693C66D608A5F94298ED0F9C45C72357F1AEA77EF075E853D6`），两种补丁不叠用。旧 b1 原件保留，当前没有实际留证运行签收。

A2 后续交回平台批次结果：图完整性与 failed 窄合同 FDE6 已运行，Token规则DD8已装载。新 failed 线格式用 A4 既有独占 protobuf 在同候选私有 HTTP/H2验证，legacy缺severityText拒1/0行、fixed显式ERROR17收0/1行，原件 `tmp/test/agent2-failed-wire-1127/private-wire-http-01/receipt.json`；不升级decoder、不回填旧失败。这是 A2 的独立窄合同原件，不能改写本线旧3C2A发送缺口，也不代替AGT-020目录与本轮原始MetricData。A1已另安排A2唯一余额验收输入，本线不追加银行流量。

## B7-14：既有基金/余额会话源首缺与私有采集组件（1127）

接续实核 E 分支 `codex/jiuwen-dependency-upgrade-1119`；本段封账前 HEAD 为 `3fc0cc884f1aa993cb8b4364c8f19c6c582e8f46`，暂存为空，他人在途均保留。本线私有输出已改到 `E:/worktree/1101/agent3/b7-14-session-source-1127-01/`，只写本组件与本报告，不改 Controller、Core、平台、共享 POM 或启动；MetricData 最终 r2 已由 A1 提交 `78731f3`，不重发原包。

生产修复/准备：复用基金 `s6eb253eda86e / 86e42b1a-d51a-405c-8d16-e05eb362e269 / 0b8ec769ca211431694417db3b0fe16b` 和余额 `s2a3df0b0ce13 / dd17e238-4007-4736-985e-d275ff24ad66 / 31392d8822f229dcacd3cc2e5c0e93e5` 的原件，只读银行 SQLite outbox，两原事件均 SENT 且没有 intent/agent_path/tokens。实际 Trace 分别明确进入 WEALTH_INTERPRET 与 BILL_ACCOUNT_QUERY 的 L2；平台已有三字段白名单/物化，当前 UNKNOWN、空路径、未知用量与原发送一致。空路径的读侧默认 L0 不能当实际未进 L2；首缺是发送源和固定 SDK Session 接缝，不是再次误路由或平台系统 scope。用户新增默认接收所有业务源的整改由 A2 独立处理，本线不以旧两栈范围阻塞。

原模型 Span 的基金 2455/108、167/47、380/563，余额 2321/109，仅可作 Trace 诊断加和 3720/2430。历史子 Span 没有完整原生 modelExecutionId，不回填为逐轮 Session Token。`actual-dependency-match.json` 实读两候选 B02B6F14… / 3C11F41C… 的内嵌五项 Core/spec/spec-ext/agentcore-ext/genai-metrics，均与测试固定依赖逐字节相同，未扩大为全候选装载证明。

银行私有新类 `WorkflowSessionObservationSource` 围绕原 NativeExecutionMeter，按 session/turn/server request/trace 与实际 modelExecutionId 隔离，记录实际入口角色与已裁决意图；已测零才写0，缺侧、未结束、冲突、越界、重复所有者或限量丢源都省略 Token，首冻后不变。没有新 publisher/provider/Agent 或指标标签。暂未接入 owner 或 durable settlement，当前现役字段未因此修复。

测试/证据补强：私有 `verify.ps1 -Attempt attempt-05`，javac/java exit0，11/11、0失败/跳过；包括真实固定 SDK + SQLite outbox 的负向合同：把三字段放 QueryResponse Map，当前 factory 仍不转发，重复 finish 只发同一事件。其余用受控真实接口回调测并行、未知/零、去重、冻结、流式与限量负控；没有模型/业务请求。首轮夹具用了 JDK17 不支持的 ExecutorService close，编译失败、测试 NOT_RUN；改为显式 shutdown 后通过，原失败日志保留。后续改动的每次窄跑独立保存，最终 receipt 只绑定最终源。

`HANDOFF.md` 给出保旧 open/openOwned 签名的可选 Session source-overload 合同、中心编码/恢复白名单差额、A4 的确切 owner/路由/结算接线点、兼容依赖和新唯一版本配方及回退。SDK 桥尚未编码/发布，正常 UI 同轮仍 NOT_RUN；本次两场景不依赖推荐 receiptKind，19项私有推荐编码独立保留。正式案净变化0、父案 PARTIAL 不变。独立两文件补丁只作 apply --check，由 A1 协调是否接收；不得把未接线的组件通过扩写为运行字段已齐。

### SDK-SESSION-USAGE 私有接缝实现与独立制品门

A1 接收源定位后明确指定：A3 做 SDK 私有接缝与中央校验/恢复，A4 做银行共享路由/结算，ALL 接收后统一装配。新独立目录 `E:/worktree/1101/agent3/sdk-session-projection-1127-01/`。本段推进的是上一节尚未实现的 SDK 源码/制品，不更改历史原件或现役结论。

生产修复/准备：基于实际 `agentcore-ext:0.1.3-bank-product-explanation-20261126-01` / JAR `9D0411B7…` 的受控源码，新增 `open(request, serverRequestId, InputTurnObservationSource)`、`openOwned` 同形 overload；原公开签名保留。source 接收 SDK 原 producer/system/session/minted turn/server request/trace，返回同六维身份的 typed Observation，仅可选 intent、agentPath、Integer tokens。缺身份、错配、null、非法值或 RuntimeException 都省略可选元数据，已有银行终态保留。首次 source freeze 缓存，反复 finish/重试不再采集；CANCELLED 不增加字段、不改旧1.0事件。没有从客户端metadata/返回Map附加投影的通道，也没有新增模型/Agent/指标源。

中心 `InputTurnObservationProjection` 和 `FrozenInputSettlement` 统一有界/类型校验；普通v1快照恢复允许既有三键且拒绝非法类型，重用原冻结终态和身份；ownedInputV1 仍拒绝 restore。新字段编码顺序固定，独立新 JVM 解析冻结快照、重建 SQLite outbox 后，实际完整报文字节与原事件一致。银行组件负控中实际没有进入 ContextRouter 的路径不会补出该级，供应商缺侧 Token 仍未知。

新 producer `com.openjiuwen:agent-service-adapters-agentcore-ext:0.1.3-bank-session-projection-20261127-01`，实际 JAR SHA `941E5A2320993FA614D2C78F9E63C323AFA4AF20E87292E8BD0303EF4E42F8D5`。POM 自身版本独立、父坐标固定缓存值，显式锁 revision/runtime/Core 为旧受控值，避免 consumer 未传CLI属性时回退到父默认非定制版本；Core 源码和现役依赖锁未动。新包288类全与本轮编译字节一致，旧284类中280类原字节不变，只有预期结算工厂/内部类及冻结封装4类变化；新增4类、无删类。真实 javap 旧 factory 公开成员全部保留。不是完整SDK ABI/七仓Tag验收。

测试/证据补强：最终 `build.ps1 -Attempt attempt-05` 离线编译整个私有模块，31项选定SDK测试、package exit0；`artifact-test.ps1 -Attempt artifact-03 -BuildAttempt attempt-05` 排除target/classes和旧SDK，断言4个关键类型实际来自新JAR，44/44、0失败/跳过。其中31 SDK、11银行采集器和2银行源→SDK→真实SQLite/outbox，使用受控供应商回调；与31项重叠，不能相加为总数。首父POM解析失败、第二轮两项跨session顺序夹具失败、首制品门漏AssertJ的16项失败均保留各自日志；只修夹具/测试classpath，不改生产outbox顺序。最终增加跨新JVM报文恢复门后重新打包/验证，没有拼接旧结果签新包。

冻结交付 `sdk-session-projection-1127-01/delivery/`，`fix.patch` SHA `93E02598870DA62FEF2FBBE0615A2FAF45D2069F7EDABB98B166BC8538F8FD99`，相对 SDK agentcore-ext 模块根仅7文件；私有基线 apply-check exit0。源码 before/after SHA、实际Maven参数/退出、制品门及依赖清单均见 receipt.json。没有 install，新坐标未进入 M2，旧9D0411 JAR未变，现役银行/平台未改。推荐中心编码类也与旧JAR原字节相同，19项私有推荐适配不并入本包、旧推荐opt-in仍关闭。

正式案净变化：0。SDK私有制品可接收，银行实际装载、同轮实模/手机UI/平台投影仍 NOT_RUN。已把实际API及接线范例直交A4、同轮来源缺口直交A2；由A1在ALL接收后组织一次银行集成及必要验证，不另发历史财富/余额或重复转账输入。

## E65 推荐与受限模拟转账：实际运行及精选归档（1127）

生产修复/集成：A1 已单写提交 consumer POM、P05精确指纹测试和推荐SDK小型归档，commit `cd4f94a2a0e4c4f610d990af5d3fdadb8dcc7594`。SDK固定3E，在已接941基础仅改中央推荐编码器，保Session与产品解读合同；本线正常Maven64项及实际银行包64项通过（两门重叠不相加），216依赖仅该SDK替换，银行class/resource与218逐字节相同。实际E65候选 SHA `E65D4F45C1B6601EC75D73512DA164655046D9112242B872DFD07D4AC7BBEDB0`，明确仅替换已知银行/手机实例，保持同物理DB、原RAG/issuer；完整交接见[本批HANDOFF](../../tests/observability/evidence/e65-recommendation-transfer-1127/README.md)。上节的 SDK/运行 NOT_RUN 是当时停点，不用于覆盖本批实际结果。

测试/证据补强：只从UI正常预置进入两案，推荐 `s3a1f63a702e2` 点预置再实际选基金，共两轮，count=1/HTF-WJ/R2，Token2743/511逐轮与真实模型Span一致，SDK outbox与平台同轮推荐kind、op/attempt1一致。转账 `s8d983f07f69e` 为新独立Session，正常预置→李小白→本地500→一次明确确认，共三轮；确认前0执行体/0op，确认后唯一Mock500CNY、TR-DEMO-0001、attempt1，Token2315/560/580与真实模型来源相符，三轮Trace/log及权威服务端身份已核同。没有第四确认或旧pending；旧F7D只作历史对照，不作为本新包结果。两案各4个图原件PUBLISHED，实际细节、run/node/body和同轮关联键在各案receipt中。

精选23份原件已原字节复制至[证据目录](../../tests/observability/evidence/e65-recommendation-transfer-1127/manifest.json)，共928605字节（不含新manifest与行尾规则），逐文件原路径、SHA、大小和范围由manifest登记；私有完整原件不动。推荐SDK typed MetricData总共6批，仓内只选1批及completion，6批的身份/值/哈希仍在推荐receipt及原冻结目录；不是只采1批，也不把选1批称全量。原artifact审计沿用历史sameAs3C11键名，本轮实际基线是其记录的runtime13/218 SHA，标签不替代真实制品身份。

正式案净变化：本线不升级父B7-14/OBS-4SIG。推荐浏览器network trace第二响应未完整，完整UI debug、SDK和平台原件分别保留；转账可信timing仅原binding匹配与HTTP200 headers，ACK body未采、SQL未验；转账typed工具MetricData因同E65六批预算在推荐时耗尽而缺，不以Trace工具体代替指标、不跨签AGT020/共享累计。没有为这些缺件追加输入、重启或等桶边界。本次仅归档和文档自检，不重跑64/44/57门或业务，A1继续负责索引与证据提交。
