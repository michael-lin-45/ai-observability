# Jiuwen Java高码：剩余约半量独立模块移交提示词（1102）

> **1103外包审查接收与新分工（134.2）**：当前以[审查分析报告](../reviews/Jiuwen-Java高码-外包半量审查接收与重新分工-1103.md)及[70/30完整模块计划](Jiuwen-Java高码-集成后70与30任务重分配-1103.md)为准。限定源码/组件已接收并修审查阻断；W0d3b5f9/S0ce0e55/Ua62187c，R63be299不变；后台64、A1最终382（381 PASS/1 SKIP）、S7、UI142及类型、Python/网关已验证，历史失败保留。外包新包完整拥有P06/P07、P09、P10、P05/P05a及逐ID工具Minor；旧“P05留主线/外包未接收”不再作现行结论。新70包工作树尚未创建；本轮停止扩展施工，先交文档。正式净变化0，主线下一仍135；新A1/S输入变化须核银行矩阵适用性，候选/native未签。

> **1103总体复核（134之后，仅文档）**：总体进展、P01–P14余项、外包实际交付与需讨论方案，以[总体进展与遗留方案复核](Jiuwen-Java高码-总体进展与遗留方案复核-1103.md)为当前摘要。P02已到134，135完整旧/新同源fresh及必要S新依赖回归仍待执行，候选/native另门；外部半量已有代码及返工，尚未主线接收。正式94仍85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE。下方按日期保留的107暂停、早期待选型、外包“未施工/全部完成”等只描述历史时点，不能覆盖本摘要；本轮未改生产、未执行135或合并外包。

> 1102最新准备回执：用户已授权并实际创建本件指定的 W/S/U 三个工作树和分支。W 固定从 `162cc456be687374c69dc2fedfff4b2a0980d7f2` 建立；本次交接文档提交同步到新 W，不改变生产施工基线。随后用户授权原 UI 的 7 个修改、4 个新文件提交和双端推送，已形成 `9348959257d66d1084c0b57272e35acf178b0286`，新 U 已快进到该提交并 clean。未启动 Agent、业务实施、构建或原生窗口。完整准备记录见《Jiuwen-Java高码-半量包工作区准备记录-1102》。下文旧暂停及 dirty 快照只保留历史来源，不再要求重复建树或重复提交 UI。

## 现行停点与交付归属

用户要求在最近独立完整模块收官后暂停主线，更新开发进展、方案、用例，再移交剩余约一半工程量。107已先收官（Runtime最终fresh659、Solution最终fresh66均零F/E/skip），随后用户追加的E01–E03审查/接收与新组合55/66已完成，当前停止；不得自动接108、恢复扫描或启动新原生窗口。这里的约50%是剩余工程投入估计，不是94正式案、任务编号或缺陷数的50%。

原外包 E01/E02/E03 已接收并组合验证：工作树 D:/GitHub/closures/r37-external-coverage-1101，分支 codex/r37-external-coverage-1101，HEAD 8b55571，起点 1cd9cba57cd3449f2ddb2df361a096b797d64d14；差分仅原允许四文件。报告记录 Python 原五族加 restart 共55绿，Java 三族默认fresh66绿，保留两次Java失败。主线现已审查并按序cherry-pick为78b29f7/fd1ee40/d639b10/572144d/b031fb7，最终新组合55/66通过；历史完整源SHA未找到，保留限制，新1244源/8270依赖SHA已绑定，不追认历史。正式案净变化0。保留该分支/报告/原件，不重置旧外包树，不以其旧依赖结果签新组合。

| 完整责任组 | 外部Agent接手 | 主线保留 |
| --- | --- | --- |
| 观测全链 | P06 真SDK Span源集合对账；P07 原GenAI owner、指标导出、Fact/查询、原UI与目录准入；H-M9-HIST | P02/P03的执行身份与BODY语义，Core只读；外部不改恢复或执行许可 |
| 产品呈现 | P09 可信卡片从bank专用组合边界至平台、网关、原UI全链；P10 同数据双栈全链 | P05/P05a完整响应协议，排在外部分支交接后处理共享UI修改，不把同一响应协议拆两半 |
| 执行和交付 | 不拆分给外部 | P02余门、P03完整BODY、P04剩余MF、P05/P05a、P11升级回退、P12最终组合/正式签收 |
| 缺来源及Minor | 只接H-M9-HIST，随P06/07单独核销 | P08真实拒办、P13原两500保持BLOCKED；H-M10-CLOSURE、H-M10-CLEANUP、H-M11-INDEX、H-M12-ORIGINS、H-M12-METADATA、H-M12-CLEANUP、H-M13-ERROR-MAP、M36-M01、H-M02-REVIEW-TRACE逐项保留 |

> **失效标记（2026-11-04）**：上表“缺来源及Minor”列的“逐项保留”（即 H-M10-CLOSURE、H-M10-CLEANUP、H-M11-INDEX、H-M12-ORIGINS、H-M12-METADATA、H-M12-CLEANUP、H-M13-ERROR-MAP、M36-M01、H-M02-REVIEW-TRACE 的“主线保留”含义）**作废**，以《Jiuwen-Java高码-集成后70与30任务重分配-1103.md》为准（归 70% 外包包）。原文保留仅作历史。

P06与P07共用采集源，作为一个完整责任组；P09的签发/验收/透传/展示不横切给两人。两组均由同一外部Agent按顺序实施，可先做第一组以尽早产生独立可交付模块。不以“凑够一半”为由把P02协议或P03 BODY拆开。

## 可直接转发给外部Agent

你接手已经授权的 Jiuwen Java高码遗留整改，不是重新分析整个项目。原20%外包包已交付；本次扩大到上述两个完整责任组。你负责设计细化、实现、直接回归、最终同源fresh及本包规定原生取证和专项报告，交可审查commit；不自动合并、发布、推送或翻正式总账。主线107及E01–03接收单元均已完成并停止，待后续分工交接。

### 1. 最少必读与来源核验

按顺序定点读取：AGENTS.md §5/§6；00现行索引有关79§11.30.107及分工条目；本提示词；79开发详设§2、§5–7及§11.30.107、分工补记；剩余九案测试方案§C/D/E相关用例及39.107、分工补记；R37移交§2/2.1与1102更新。P02执行记录只读当前107收官和边界，不重跑已闭子门，不读旧聊天全文。

施工源锁：

- W 施工树 = D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102，codex/jiuwen-observation-closure-1102；固定创建基线 `162cc456be687374c69dc2fedfff4b2a0980d7f2`，包含 E01–E03 接收及组合证据。本次准备文档提交在该基线之上同步，不是新编译 pin；先核祖先关系和仅文档差分，不回退准备提交。
- 主线权威只读来源 = D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101，codex/jiuwen-mainline-1101；不得在主线施工或借用其 index。
- R = D:/GitHub/closures/r37-sp-runtime-1030，codex/r37-sp-restricted-recovery，源锁 37bd2101bfb0fcf91364d32d8623863f10cd499b。
- S = D:/GitHub/closures/r37-sp-solution-1030，codex/r37-sp-restricted-recovery，源锁 e56c9daed9160c9903d71fbaaa962afb823af15b。
- Core = D:/GitHub/closures/bank-result-consumer-1019/core，ac36747815034ea49af25e66f4887544a9be3696，只读。
- U 施工树 = D:/GitHub/worktrees/mobile-ai-bank-ui-observation-1102，codex/jiuwen-observation-ui-1102，当前 HEAD `9348959257d66d1084c0b57272e35acf178b0286`，clean；原 U = D:/GitHub/mobile-ai-bank-ui，dev-obs，同一 HEAD 且 clean。用户后续明确授权 11 文件提交/推送，GitCode 与 GitHub dev-obs 已核同 SHA；原 01a380f + dirty 为已留存的历史输入快照，不再是待提交状态。
- 私有R/S依赖闭包来源 = D:/GitHub/closures/r37-p02-sdk-durability-1102/repository；107受控install后的Runtime版本，必须复制前重核manifest/源静止。仅Runtime107已安装，Solution107只完成clean test、尚未install或形成新运行候选；缓存中的旧Solution包不能冒充107源，后续实际消费者需按输入变化重建并锁嵌套依赖。禁止使用默认M2或把96旧安装冒充107。

正式状态仍94 = 85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT020 WAITING_SOURCE；SCT05/06 FAIL。组件、制品、实际进程、原生与正式案分开报告。

模型依赖只用当前受控配置引用，先核实际读取路径及project/workspace endpoint，不把换工作树后的相对旧路径当同配置；403不自动归因额度。真实额度不足时按用户授权候选轮换qwen3.5-flash-2026-02-23、qwen3.6-flash、qwen3.6-flash-2026-04-16、qwen3.7-plus-2026-05-26、qwen-plus-2025-12-01；当前原候选qwen3.7-flash-2026-07-15。密钥不入聊天、报告或证据。

### 2. 隔离及文件所有权

本次明确选择新目录/新工作树/新分支，不复用旧 r37 外包目录。以下 W/S/U 已于1102实际创建并核源；主线未派发 Agent，用户可将本件直接转发给另一 Agent。

| 角色 | 新包施工目录 | 分支及起点 |
| --- | --- | --- |
| W | D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102 | codex/jiuwen-observation-closure-1102；从162cc456be687374c69dc2fedfff4b2a0980d7f2建立，其上仅同步本次准备文档 |
| S | D:/GitHub/closures/r37-observation-solution-1102 | codex/jiuwen-observation-solution-1102；从上述Solution107源锁建立 |
| U | D:/GitHub/worktrees/mobile-ai-bank-ui-observation-1102 | codex/jiuwen-observation-ui-1102；创建于01a380f，随后无损快进到已发布9348959，当前clean |
| 私有缓存/临时区 | D:/GitHub/closures/r37-observation-1102-cache | 本包独占；tmp、npm-cache、evidence、logs及来源快照已建。cacheCopied=false，Maven依赖尚未复制/验证 |
| R | 不新建可写R施工树 | 原R107只读供核源；确需重建依赖再建自有R工作树/输出，不在原R上编译或install |

旧D:/GitHub/closures/r37-external-coverage-1101保留原分支、提交与证据，继续作为原20%交付包。主线已按序接收五提交并完成新组合55/66，旧树不变。新 W 的创建基线固定为162cc45，后续交接文档提交不能被误当作新生产基线；不从早期107文档提交起步，不自行重复merge/cherry-pick旧包。后续新生产包接收仍须单独集成验证。


接手先只读核已建 W/S/U 的branch/status/HEAD、readiness.json、磁盘和运行引用，不重复建树，不切换/重置这些分支。R保持源锁只读，确需重建时才在独立R工作树/输出执行，不能写主线R；不直接写主线树，不reset/merge旧外包树，不借用主线index。依赖/cache、npm cache、构建输出、证据、Redis/H2/SQLite和动态端口均自有；受控复制缓存用真实副本，不用硬链接，不复制settings/凭据。依赖尚未复制，本次未运行新 W/S/U 的构建或基线测试；首次构建仍须保留解析输入和exit。

U的历史11文件输入已真实备份到 D:/GitHub/closures/r37-observation-1102-cache/source-snapshots/ui-1102，含tracked.patch、source-status.z、11原文件及manifest.json。首次patch应用受Git换行转换影响，5文件原始SHA不等但LF归一内容一致；已按备份原件重现并逐文件核原始字节，原U未被覆盖。用户随后授权提交：9348959恰11文件，原U完整18测试文件/135测试及类型检查均actual0，GitCode/GitHub已发布同SHA。新U先核暂存树恰等于该提交树，再带旧SHA保护快进分支，文件原始字节保留且当前clean。不要重复提交/推送这11文件。上述测试使用原U现有依赖，不冒充新U私有依赖验收，更不代P06/P07/P09/P10原生门。

准备回执：D:/GitHub/closures/r37-observation-1102-cache/readiness.json；UI发布回执ui-publication.json；本批纯文档提交及同步后的W/mainline HEAD另见handoff-doc-sync.json。具体SHA、真实命令/exit、首失败及处置见《半量包工作区准备记录-1102》。缓存仍未复制，未启动监听端点或新原生窗口。正式账本沿用主线权威，本次未转签。

你可修改自己分支内：W的A1 meter与interaction（bank专用）、观测平台指标/映射/查询及BoundInteraction/Funnel、既有gateway卡片透传、P06/07/09/10的测试/脚本/专项设计与报告；S的bank专用meter rail装配、专用card boundary配置及必要原观测适配；U的卡片/指标呈现及双栈映射。生产落点须先用实际类名、依赖和当前调用关系核对，发现新大选型再对齐。

禁止改R的controller/a2a、input、orchestrator、全局A2A配置与hosting及其恢复合同；禁止改S的原输入结算、恢复/确认/并发控制与107透明store语义；禁止改Core/upstream。P02/P03和其他主线文件均只读。P06/07若发现执行源缺字段/传播能力，提交实际缺源和最小接口需求给主线，不能自行接管BODY或通过观测回调授予执行。P09只组合bank专用边界，原唯一边界结算、回执和许可仍由主线合同负责。

共享文件需要改时先列精确路径/接口及责任人，暂停该冲突文件；可继续独立部分。正式00/79/总用例/总账由主线单写；外部在自己专项设计/用例/报告写对应修订稿供集成，不能两个分支分别宣称同一权威已签收。原UI或原生窗口仍为共享资源，实际使用先交角色/候选/配置/数据/端口清单并确认无人占用；不kill未知PID、不连共享活库，不操作历史pending。无窗口时保留NOT_RUN，不能用fixture或HTTP200顶替。

### 3. 第一完整责任组：P06 + P07

目标与责任层：框架观测适配至平台指标/页面，复用真实原SDK tracer与既有truth owner。先冻结同run的源出口、实际scope/provider、instrument/单位/维度、logical call/attempt、采样/过滤/重试/ACK口径及目录批准状态，写可失败oracle后再实施。原GenAI owner未有同版本差分证据不能替换。

P06必须保留真实SDK出口的Span ID集合和每个身份到collector/ingest/persistence的逐ID差分，包含已批准过滤与重试去重归因；adapter同边界Span增量0。正控和空源、错run、等数却缺失与多发抵消、缺ID/重复ID分别能判红；总数相等和原R35平台oracle不代此门。原SDK采样0与源缺失分开，collector总量不当原SDK源。

P07沿原GenAI owner证明同调用唯一入metric_fact，另一观察路有可核排除理由；seconds与milliseconds独立验证，histogram桶/count/sum一致。真实reader/exporter样本→平台Fact→MetricQueryPort原查询→原UI逐层保留原件。无SDK、关导出、零采样、缺数与真实0独立负控；等待/取消无真实body不补Tool调用。原Tool Span、工具耗时、业务码/回执与调用数分别可核，不以dispatch Span冒Tool。

H-M9-HIST按真实样本合同修旧fixture并独立证明桶/sum/count一致，不以新正控自动销旧缺口。G-M01无批准工具目录ID时，保留WAITING_SOURCE，先提交现有ID/单位/owner/消费者比选；未经批准不能新增ID、偷用RUN-005或自动ACTIVE。原生五轮按既定同源合同保留每轮前后增量、SDK/meter原导出、平台事实/查询、原UI；构建/原生因缺窗口未跑则准确NOT_RUN。

直接回归只覆盖实际受影响采集适配、映射/Fact/查询与UI组件，稳定后最终同源fresh，必要制品真实冻结再跑规定原生；不因覆盖补强重建所有服务。每轮源/依赖/配置变化与扩测理由登记。停止点：第一组组件/原生门逐条有PASS、FAIL-OPEN、BLOCKED或NOT_RUN，提交报告与commit，保留未齐门；再进入第二组，不跨称正式案已闭。

### 4. 第二完整责任组：P09 + P10

P09整条可信卡片链由你负责。复用TrustedInteractionIssuer、BoundInteractionService/Configuration、BoundBusinessEventController；OBS_INTERACTION_BINDING_V1仅shown/clicked，默认TTL300秒、偏移30秒、上限4096。密钥与A2A独立且走既有配置引用，不入日志、URL、标签或证据。开关默认关，开启缺key/弱key/歧义配置启动拒绝。

bank专用BankBoundCardBoundaryFactory实现中立ServeInputBoundaryFactory并组合原边界，S根应用只提供一个明确SPI Bean，原ConditionalOnMissingBean退让；不新增第二次结算或全局BPP。真实登记工具结构化产卡才签发固定cardId/flowId，受信system/producer/session/turn从原边界来；无合法turn/结构时只呈现未绑定卡，不能从话术猜卡或补身份。同卡重放复用binding，不重新nonce增计。

gateway只透传opaque binding，U保存typed结构，shown/clicked只POST既有bound端点；旧trackEvent仍诊断，不补漏斗步骤。校验签名/未知key/过期/跨系统producer/字段类型/动作/篡改；拒收时business/inbox/funnel/UNKNOWN均无新增。同ID同内容可重试回放，同ID异内容409，并发不泄露唯一约束错误。不能将interaction token写进可靠业务receipt/Replay正文。

原UI真实展示→shown→clicked→用户明确办理→确认→原DEMO工具成功，逐身份核事实与漏斗；缺click、缺success、ACL撤权各独立负控。取消/失败不补成功，shown/clicked无资金执行权，缺步显示缺源。原native资金腿只能在已明确的批准用例、候选和自有窗口中执行，不把“交开发任务”当历史pending操作授权。

P10冻结一个版本/SHA的只读账户/产品/风险夹具，两栈同语义，保用户原输入/备注、快捷项不自动提交；对比金额十进制、币种、产品、风险/收益率、空值/排序。复用原8080栈与Jiuwen原UI，锁实际API/进程/数据，保存真实API响应+DOM；禁止mock fetch/注入页面代签。真实差异修adapter/字典，不在比较器中加忽略。既定新增fixture和e2e脚本路径沿79§7；原栈不可用只阻原生腿，对比器负控可先做。该组不触发额外资金动作。

停止点：第二组按同样分层报告及commit交付；不接P02/P03/P11，不自动组合/激活，不宣称94全收官。

### 5. 交付格式

每个独立单元先在自己专项进度写七要素：问题ID、责任层、源/依赖、可失败判据、直接回归、原生准出、停止点；再补设计与用例，既批方案不重复请示。报告固定生产修复/测试证据补强/正式案净变化三栏。保存源前后SHA、完整实际命令/exit、原XML/原响应、配置受控引用、PID+birth及阶段回执秒数，CPU/计费未知写未知；失败/skip/NOT_RUN不抹除，不拼旧Full+新定向绿。

逐模块交：commit和允许文件差分清单、专项设计/用例/报告、原件路径与hash、缓存变化/制品manifest、可复用子门及未完成项/唯一下一步。原20%四文件已接收，禁止重复cherry-pick；新生产包独立交审，不自动合并。请从第一组的真实SDK源与owner现状只读核验开始，独立可执行部分继续；大目录决策、真正缺来源或共享窗口冲突才提问，不能自行发明缺失来源。
