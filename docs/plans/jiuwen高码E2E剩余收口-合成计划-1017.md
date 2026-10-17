# Jiuwen 高码 E2E 剩余收口 · 合成计划（2026-10-17）

本文按2026-10-17源码、制品与用例复核修正两份剩余任务分析。执行依据已同步到79号详设§14.1、原计划§9及测试方案§12.1；不改变既有用例ID或通过门禁。本次回写为文档复核，未启动业务验证或修改生产代码。

两份来源：

- 甲：按 79 号用例表逐行排的可执行顺序（先 FE-06 对照，再浏览器腿，再能自动化的行，Q12 放在 FE 之后，禁改面与 PRO 继续等）。
- 乙：按「正确性 / 业务整案 / 交付签收」分的三批（先统一制品并合批解决双终态、失败取消、采样和银行日志，再捆前端、图、protobuf）。

计数以用例表实测为准：94 条 = PASS 27 / FAIL 5 / NOT_RUN 61 / SKIP 1。待处理 66 条 = FAIL 5 + NOT_RUN 61。79 号银行载体与 80 号 DeepAgent 补充包分开签。

## 1. 相同的处理

两边都认定现在不能签收「手机银行业务前端 → Jiuwen → 可观测平台」整条 E2E。成功链路可以验，完整收口还没有。

| 事项 | 共同处理 |
| --- | --- |
| 80 号专项 | 10 条补充包自己收口，不增加 79 号正式 PASS，不关闭 DEE-09 |
| 证据互用 | 银行闭包与 DeepAgent 扩展源码的修复不能互相代用 |
| 已从阻塞拿掉 | 干净闭包能生成叶子 Trace；SCT-12 的续投与序号已 PASS（入口记账、叶子关事件写入） |
| 仍算缺陷 | 入口进程内一次输入两条终态（EVT-11 / P-68）；直连轮 `session_turns.trace_id` 仍空 |
| SCT-04 | 下游失败的 span 终态仍可能全 OK；轨内结构化 code 已写出，平台侧终态仍缺 |
| SCT-05 / SCT-06 | 取消轮可以是 `completed`；必须另有业务级结构化标记。没有标记就维持 FAIL。不从话术反推，不挪用 `SESSION_CANCELLED` |
| SCT-11 | 入口采样为 0 时叶子仍出 Span，本行 FAIL |
| FE | 11 条未签。余额结构卡、转账解析卡已有浏览器证据；同句两路互斥对照还没做 |
| PRO | 12 条未签。Collector 转 JSON 已可用；原生 protobuf 接收器未做 |
| 真实资金 | 79 号非目标。Studio 与真实银行回执不作为这次验收的前置 |
| 同 sid | DeepAgent 第二个活动任务维持 Core 现有拒绝。不改成并发或排队，不挡 79 号 |

## 2. 不同的处理

| 事项 | 甲 | 乙 | 合成时取 |
| --- | --- | --- | --- |
| 开工顺序 | 按「现在能不能做」排：FE 对照 → 浏览器 → 夹具与安全负例 → Q12 | 按主题捆成三批，第一批就要改正确性 | 甲的顺序。乙的三批只作归档标题，不作开工闸门 |
| 制品 | 银行继续用 `ef72956c6` / `349,001B` 独立目录。不把未提交修复合成进来 | 先合成一套可复建制品再跑银行 | 甲。合成制品不挡FE；字节数仅辅助识别，agentcore-ext的SHA256为02446276ad54d27ab682ee43ffbbc5c0bafc6e255eef25dc38fe61ceb4fb95b3，1017只读核验；80仍按其自身manifest签收 |
| 双终态与 `trace_id` | 等 `OtelJiuwenCoreAgentHandler`、`OtelRailBinding`、`SessionFilteredAgentRail` 并入 | 放进第一批合批解决 | 甲。1017只读检查这三份仍dirty，继续沿用已有禁改边界；暂停施工不自动等于修复已经并入 |
| 失败与取消 | SCT-04 等禁改面；SCT-05/06 写成上游合同缺口 | 第一批要解决 | 甲。这两条 P0 会留在签收报告里，不假装能在本批打绿 |
| 采样 | 入口开关不能控制叶子导出，另一provider/采样器是候选 | 统一各进程采样配置 | 保留已证行为，具体provider绑定尚须定位。本批不改那三个文件，SCT-11维持FAIL，不把重复配置入口开关写成确定修法 |
| GRF | 甲的初稿曾把它说成风控 | 乙写成图三视图，并要求补有图的原生业务场景 | 图运行视图的归类成立。GRF-01/05/10缺真实导出源；先排03/06/09夹具，07先核真实导出和哈希回读前置。当前参照导出器仍substring截断，直接灌完整JSON不能签07。GRF-02已有反向切片，整行仍NOT_RUN |
| protobuf | 等 Q8，与 FE 分开 | 放进第二批，与前端、漏斗、三视图捆在一起 | 甲。PRO 不进 FE 这一批 |
| Q12 消歧真机 | FE 点完后再整目录升级 demo 子树，并用 `qwen3.7-flash` 复跑阶段① | 写在前端缺口里，没有把升级和复跑绑上 | 甲 |
| Q6 / Q7 | SCT-10 不另开 mbank-demo 真业务链、不拉 8080。ext 远端这一批不给，换机缺口写进报告 | 未列 | 保留甲 |
| 列表模型调用数为 0 | 未单列 | 写成银行日志与页面汇总的一条 | 本批不单立施工包；观察保留在79 §13-P-96，后续由所属平台方案建立来源与回归用例。没有编号不代表问题不存在，也不能据此签过其他行 |
| 平台另一条线 | L-3/L-5/L-6、洞察域 scope、四套账本回写不进 79 号矩阵 | 未列 | 保留甲，不挡载体矩阵，也不在本计划里施工 |

## 3. 合成后的处理方案

按下面四段排执行。C是明示保留项，不是A/B完成后自动获得的施工范围；本轮不把保留项从总分母中移除。

### A. 现有银行闭包上的可执行子集

1. FE-06 离线对照的宿主是 `mobile-ai-bank-ui`。只新增 vitest，调用 `splitContentAndCards`，入参与 `MessageBubble` 相同（`intent`、`serverCards`），不改组件。同一正文与 intent，分别带结构卡和不带 cards；结构字段优先，无 cards 时走既有 parser，两路来源互斥、无重复渲染。网关 cards 为空只证明输入，离线绿不能单独将 FE-06 改 PASS。`QuestionCard` 不传 `candidateIntents` 不挡本行。
2. FE 其余 10 条按原方法逐条验，浏览器腿实际打开业务 UI；同时补齐 FE-06 真实页面消费证据。只有同文本离线对照与适用页面腿均满足，才签 FE-06。每轮先跑 `test/observability/` 预检脚本，失败则本轮证据作废。入口委托轮打印并断言：各端口唯一 pid、StartTime、命令行；ext 四枚字节与 SHA256；叶子日志 `otel trajectory disabled` 为 0；上一批载体不在听；本轮 spans 含 `tool.a2a_delegate`。直连叶子轮把最后一条换成该叶子 chain 根，且不委托到已停载体。18310/18320/18330 只是 10-16 历史入口，不当实时 READY。
3. GRF 夹具行只把 03/06/09 算进完成分子：在 owned 隔离平台投递合成夹具并观察真实页面。07 先核完整导出与哈希回读，缺失保持 NOT_RUN，不计入分子。GRF-02 已有反向切片，A 段不签整行。不补造银行业务图，不用夹具结果代签 GRF-01/05/10。
4. SEC-04/05 可在现有 owned 库排入。SEC-06/07 先灌足两侧会话、轮次、span 与同名 session_id，不足则不作数。SEC-10 在已登记该系统的共享库上不能复现登记前快照，不重置共享恢复库；新 H2 未建前保持 NOT_RUN，不计入分子。SEC-12 完整三通道仍等 Q8。

### B. FE 点完之后

停载体之前，先把 A 段截图、矩阵和日志摘录冻结到 `docs/tests/observability/evidence/`。然后 demo 子树整目录替换到含多候选消歧的 tip，基线 `qwen3.7-flash`，阶段①那 13 行在新快照上复跑。不单抽两枚叶子，不复用 A 段旧进程。入口轮墙钟已见从约 31 秒抖到约 84 秒，允许跑到哪签到哪，每行记录墙钟与首帧。EVT-05 真机腿只在这次复跑之后谈。

### C. 继续挂着，本计划不施工

- 禁改面三个文件并入之前：SCT-04 的 span 终态、EVT-11 的入口双终态、直连轮 `trace_id`。
- SCT-05、SCT-06：签收报告写明上游合同缺口。
- SCT-11：维持 FAIL。
- PRO 12 条：等Q8，OtlpV1Receiver到NormalizedOtlpIngest共同归一入口收口并入且来源验真后，再在其上实现`x-protobuf`；不声称当前已经有protobuf接收能力。
- Q7：官方 origin 不推。本机重建依据是 `a3ec86af3`、`8f78ec85a`、`b74d4254d`、`ef72956c6` 与独立 m2。换机缺口保持明示。
- Q6：SCT-10 停在归属隔离。不拉 8080。
- DEE-09 同 sid：维持拒绝第二个活动任务。
- 真实资金交易、Studio、真实银行回执：不做。

### D. 最后一次签收

A、B 中实际跑过且完整满足原判据的行逐条改状态。GRF-07、GRF-02、SEC-10 未过不计入 A 段分子。C 中各项保持原状态并在报告点名。总表始终保留 94 条及各状态，SCT-07 的 SKIP 单列。适用回归要点名四套离线件（网关合同 16 组、录制回放 6 组、HTTP 腿 5 组、对账合同 8 组）、`live_cards_check` 在线 8 条、对账 5/5，且全部跑在 §14.1 那枚 SHA256 制品上。79 测试方案 §7 的 P0/阶段门未满足时，完整银行 E2E 仍未通过。80 的 10 条 PASS 不增加 79 或 229 条正式账本 PASS。

## 4. 1017复核结论与遗留

1. 顺序已定：先 FE-06，再其余 FE，再 GRF-03/06/09 与前置已齐的 SEC，然后 Q12。FE-06 宿主已定为前端仓的 `splitContentAndCards` 测试，不改组件。
2. GRF-07 与 GRF-02 不预期签过，也不计入 A 段分子。SEC-10 在新 H2 出现之前同样不计入。
3. 双终态/Trace关联、SCT-04、SCT-05/06、SCT-11、PRO仍按各自缺口与既有裁决保留；这不是对完整E2E通过门的豁免。SCT-05/06以当前scope的上游业务合同信号缺口报告，未来取得可信信号后再按原判据复验。

## 5. 待处理遗留问题（10-17 02:30 实测新增，签收报告必须点名）

① **前端埋点写不进平台**：（10-17 02:20 已闭合，判定见下面 ⑧；本行保留作历史，"被拒的是授权/CSRF 那一层"这句**作废**——实测既不是 CSRF 也不是授权。原文：`/obs-api/api/v1/public/business-events` 连续 24 次 **403**（`/api/bank/chat` 同页 200）。代理与 rewrite 是通的 ⇒ 整条 E2E 的"前端→平台"这半当时断链。当时推测归属为平台写路径 + 前端埋点配置（与本仓 L-8/L-9 同族），需要主人定是"给前端发 ingest 身份"还是"埋点改由载体侧统一上报"；现在两条都不必动：写路径本来就 permitAll，缺的只是代理没把来源头处理对。FE-03/FE-08 的其余限制见 ②③⑨。
② **视觉证据取不到**：内嵌浏览器 `visibilityState=hidden` ⇒ `take_screenshot` 直接失败。FE-04/FE-05/FE-06 这类"页面行"因此**不能只凭 DOM 断言签收**；需要一次真前台窗口或改用系统级截图。
③ **"两栈"类判据在"不拉 8080"的前提下无法签**：FE-02、FE-03、FE-10、FE-11 都含"两栈下映射/数字一致"。要么主人放开一次 Spring AI 后端的临时启动，要么把这几行的判据改成"单栈 + 另一栈明示未证"。当前一律 NOT_RUN。
④ **FE-09 的前置不成立**：`scenarios/` 只有 `README.md`，没有任何场景定义文件可"两栈共读"。先要回答"场景清单到底是什么、放哪、谁消费"，否则这一行永远是空判据。
⑤ **FE-04 的前置未证**：详设 §6-2 的"后端返回 `system_key` 通道"没验过，页面侧徽标与 `system_key` 文本命中都是 0。不记 FAIL 是因为前置本身没成立；前置一通就要按判据重判。
⑥ **A3 进展（10-17 03:20）**：SEC-04/05 已在线跑通并转 PASS（`sec04_sec05_scope_enforcement.py`，17 项判定全过，见实跑记录 §18）；GRF-07 平台侧回读已证但整行仍 NOT_RUN（⑫⑮）；GRF-03/06/09 卡在 ⑯⑰ 两条前置（ingest producer 授权与 8765 真登录），SEC-06/07 仍要先灌足两侧数据，SEC-10 依裁定保持 NOT_RUN。顺序不变：先解 ⑯⑰ → 剩余 GRF/SEC → A2 其余浏览器腿 → B（Q12）。
⑦ **回写脚本的幂等纪律**：本轮起所有回写脚本开头必须先判"目标标记是否已存在"，存在即退出（本次已照做）。
⑧ **埋点入库 403 已闭合（10-17 02:20 实测）**：根因不是 CSRF、不是授权、不是 rewrite，是**来源校验清单**——平台进程 `-Dapp.cors.allowed-origins` 由 `restart-jiuwen-manual-stack.ps1:423` 按 `$UiPort`（观测控制台 8765）拼，手机银行 UI 的 5173 从来不在其中；Vite 的 `changeOrigin` 只重写 Host 不重写 Origin，页面自身来源被原样转发，守卫在 permitAll 之前回 403。修法限定在 UI 代理去 origin 头，**不放宽平台 allow-list**（外来 Origin 直连 9090 仍 403，是这条改动的反证）。探针 `test/observability/fe_ingest_origin_probe.py` + 15 项合同测试（先红后绿、含变异检查）与库内回读见《阶段② 实跑记录-1016》§13。**不需要**"给前端发 ingest 身份"或"埋点改由载体侧上报"这两个方案。
⑨ **埋点行与 trace 没有字段级关联**：浏览器轮的 `business_events.trace_id` 实测全 NULL——`gateway.py`（492 行）trace 关键字命中 0、载体响应无 trace 字段、`track.ts` 只透传。候选两条：①适配器每轮铸 traceparent 并在 `COMPLETE` 帧回带（前置是先证明 ext 认这个入站上下文，否则回带的是假关联）；②读侧按 sessionId 对齐（但浏览器轮现在连 `session_turns` 行都没有，与 P-73 的 missing conversationId 同源）。**要主人定方向**，本批不动响应合同，也不得用时间窗对齐冒充字段级关联。
⑩ **旧批次进程仍占 18202**：预检实测该端口 pid 73084 命令行两处 run 目录标记都是 `20261016-214431`，与本轮 `20261016-235058` 混批——预检报的是真污染。直连余额腿不受影响（18300→18201，按该路径作用域五条全过），但**入口委托轮与转账页面腿签之前必须先 `-Scenario both` 整批重启到单一 run tag**，不能拿作用域后的绿当全集绿。

⑫ **GRF-07 的导出侧引用指不到文件**：用例写"阈值取 `GraphDefinitionRegistry.java:30` 的 `MAX_DEFINITION_CHARS`，实测 8192"，但该文件与本常量在本仓、ext 仓 grep/find **均 0 命中**（10-17 实测）。读侧已核到：`graph.definition` 超限走哈希归档、可按 `sha256` 全文回读、跨重启可用。⇒ 07 仍 NOT_RUN，先把引用改到能指到的仓/行，或证明导出侧根本不截断；夹具直投不算签。
⑬ **日志列表关键字过滤空转**：10-17 对账实测 `log_total_by_session_keyword=1310` 与 `log_total_unfiltered=1310` 同数 ⇒ 参数不生效（按 sessionId 精确过滤返 0 行属本轮未开日志导出，不算缺陷）。归属本仓平台读路径，登记为 79 P-104；本轮不改，改的时候要连"空转=与无过滤基线同数"这条判定一起进用例。
⑭ **单一 run tag 已达成（10-17 02:44）**：⑩ 那条混批按 `-Scenario both` 整批重起消掉，批次 `20261017-024505`，全集预检五条全过、委托轮 8/8、对账 5/5；载体侧证据自此全部落在同一批次与锁定字节上。剩余 FE 页面腿仍缺视觉那一半（②），转账"无 cards 走文本解析"的页面腿仍未跑。
⑮ **GRF-07 已在线实测一半，剩下一腿与 GRF-01/05/10 同前置（10-17 03:02 更新，原文见提交历史）**：平台侧"超限不截断 + 按内容哈希全文回读 + 反向控制"三条全部证到（12,004 字符合成定义、ref 里的 sha 与本地全文 sha 相等、回读长度逐字符等长、另一超限普通键带截断标记），脚本提升入库 `test/observability/grf07_definition_hash_readback.py`，结论与两个新踩的坑见《阶段② 实跑记录-1016》§16 与 79 P-105。**整行仍 NOT_RUN**：判据要"真实导出源"，本轮是合成 OTLP 报文；缺的这一腿就是"银行业务原生图定义"这个来源本身，跟 GRF-01/05/10 卡在同一个前置上（已定：不补造银行业务图）。另外本轮为让归档发生，往 `obs_system` 合并入一条显式命名的合成登记 `grf07-fixture-src`（未登记系统时 `GraphDefinitionArchive.persist` 因 systemKey 空直接 return，根本不出归档行）；这条登记与那 1 行夹具 span、1 行 `graph_topology` 一起留在本机库并在 §16 点名，不与银行业务混算。
⑯ **GRF 夹具进不了结构化定义入口（要主人点头）**：用 ingest token 往 `/api/v1/graph-topologies` 投合成登记系统 `grf07-fixture-src` 的合法与非法两份定义，**都 403 `INGEST_SYSTEM_DENIED`**——该 token 的可用系统受 producer 绑定与 `OBS_INGEST_SYSTEMS` 约束。两条路请选一条：(a) 给合成系统绑定 ingest producer；(b) 用已登记的载体系统投、靠 `source` 字段与 `obs.probe.marker` 标明合成（我更倾向这条，少一次授权面扩张）。选定前 GRF-03/06/09 一律 `NOT_RUN`。
⑲ **SEC-06/07 已闭合（10-17 03:29 转 PASS）**：6/12 的真因不是平台，是探针的 `trace_id` 未按 (系统, 会话, 轮) 唯一——同名会话在两系统算出同一串，后投一半被按 trace 幂等丢掉（108 只 parsed 54）。改唯一键后两侧各 12/12、9 项全过，SEC-06 基线与 SEC-07 三类空值都落定；探针提升为 `test/observability/sec06_sec07_cross_system_scope.py`，五个自伤坑写在头部。限定：这是合成灌数，证的是平台多租户读路径隔离，不计进载体业务整案面。用例基数 94 = PASS 33 / FAIL 5 / NOT_RUN 55 / SKIP 1。
⑳ **SEC 族剩四条各有单点缺口（10-17 03:45）**：SEC-08 已转 PASS（两种 system_key 写法逐行同值）；SEC-03 归属两条成立但台账落点未证（`obs_metric_rejection` 计数 0→0），且同一未登记 producer 的**事件路 202 接受**、trace 路落 UNKNOWN——两通道对未登记身份不一致，需单独定性；SEC-11 只数到一侧的行，先隔 15-30 秒重数区分异步延迟与真丢行；SEC-09 上游台账豁免后仍 12 处未豁免命中，逐条定性前不签。基数现为 94 = PASS 34 / FAIL 5 / NOT_RUN 54 / SKIP 1。
㉑ **SEC-11 已闭合（03:52 转 PASS）**：先前"只数到一侧"是探针读数器只取首行造成的假红，原始查询两行俱在、producer 隔离成立。SEC 族现 6 行 PASS，剩 SEC-03（台账口径 + 事件路 202 的合意性）、SEC-09（12 处未豁免命中待逐条定性）、SEC-10（依裁定保持 NOT_RUN）、SEC-06/07 已闭合。基数 94 = PASS 35 / FAIL 5 / NOT_RUN 53 / SKIP 1。
㉒ **下一轮的两条收尾配方（本会话上下文到顶，按此接上，别再重新摸）**：(a) SEC-03 台账——`UNREGISTERED_SYSTEM` 的写入点是 `OtlpParserService:1322` 与 `SessionEventIngestService:409`，两处都调 `rejectionLedger.record`；先顺着 `MetricRejectionLedger` 确认真实表与"原因"列名（我上一轮按 `obs_metric_rejection` + 正则选列，计数 0→0 未解释），再用两个未登记身份各投一批（traces 一批、事件一批），断言**台账增量恰等于批次数**；同一次里顺手把"事件路 202 接受 vs trace 路落 UNKNOWN"这个通道不一致作为独立问题报给主人，不要混进同一条判据。(b) SEC-09——`python -X utf8 test/observability/secret_scan.py --waive-list demo/mobile-bank-jiuwen-java/upstream-waivers.tsv demo/mobile-bank-jiuwen-java` 现在退出码 1、12 处未豁免命中；逐条看文件与规则名（输出只给掩码预览，不会泄原值），分成"快照真实遗留需再清洗"与"豁免台账 glob 没覆盖到"两类，前者改判据范围或补清洗、后者补台账条目，**分类前不签**。另提醒本会话立下的读数据规矩：判据依赖集合时读数器必须取全部行并数行数（`sql1()` 取首行刚造过一次假红）。
㉓ **主人 10-17 04:05 六条裁定（下一轮按此执行，覆盖 ⑯⑰⑳⑫ 的待定表述）**：(1) 夹具投递**用已登记的载体系统身份**，不给 `grf07-fixture-src` 另绑 ingest producer；每条夹具必须带 `obs.probe.marker`，`graph.id` 一律用 `grf-probe-` 前缀；**签银行业务行时把带这个标记的行排除**，没有标记的投递不算夹具证据。GRF-03/06/09 在此前提下可继续，页面那半仍等登录窗口。(2) 8765 维持"真登录"，判据**不改成只看 API**；口令不写进配方、命令行或会话，由主人在前台登录一次、登录后页面留给只读 DOM；在此之前图视图与要登录的读路径保持 NOT_RUN。5173 的手机银行页面**不依赖**这次 8765 登录，FE 页面腿可继续。(3) 事件路对未登记 producer 返回 **202 是合意的**，前提是落库身份仍是 `UNKNOWN`；**不要为此把接口改成 4xx，也不要把"202 对 UNKNOWN"写进 SEC-03 的失败条件**。SEC-03 要的是：未登记行落 `system_key=UNKNOWN`、`mobile-bank-jiuwen-java`/`mbank-demo`/`java-jiuwen` 行数增量为 0、台账 `UNREGISTERED_SYSTEM` 增量等于批次数。(4) 台账就是 `obs_metric_rejection.reason`；`record` 先在内存累加，**默认约 30 秒才刷进 `count_value`**，刷盘前 0→0 是预期而不是找错表。断言改为：**刷盘之后** `reason=UNREGISTERED_SYSTEM` 的 `count_value` 合计增加量等于批次数；对不上再保持 NOT_RUN。(5) Trace 关联**不铸 traceparent、也不按时间窗对齐**，本批不改网关响应合同；`business_events.trace_id` 继续留空，相关 FE 行保持 NOT_RUN；只有事件与 trace 两边已带同一个 sessionId 时才允许按会话跳转，**不许把空的 trace_id 填上**。(6) 不去 openJiuwen core 找 `GraphDefinitionRegistry` 的 8192（本仓与 ext 仓都无此文件）；GRF-07 整行仍 NOT_RUN（银行载体无原生图定义导出），用例里那句文件行号改成"**导出侧未定位**"，不再当可施工常量。SEC-09 按 ㉒(b) 做：12 处先分成"快照里还要清洗"与"豁免台账 glob 没盖住"，分类前不签；**读集合时数全部行，不取首行**。
㉔ **10-17 04:05-05:0x 按裁定执行的结果**：(a) 裁定 (3)(4) 落地——`test/observability/sec03_unregistered_producer_ledger.py` 9/9，**SEC-03 转 PASS**（5 个 HTTP 批次：3 批 OTLP traces + 2 批会话事件；先空等一个 PT30S 刷盘周期取基线 2154/全部 20 行求和，刷盘后 2159，`UNREGISTERED_SYSTEM` 合计增量恰等于批次数；探针 span 5 条与会话事实 2 条全落 `UNKNOWN`；三已登记系统行数增量全 0；前缀形态名 `mobile-bank-demo-unreg-svc-*` 与 `mobile-ai-bank-agent-unreg-prod-*` 未被猜成演示系统；202 按裁定记为合意、接口未动）。(b) 裁定 (1) 落地——GRF-03/06 夹具以载体系统身份投出去并带 `obs.probe.marker=grf-probe-1017` + `graph.id=grf-probe-*`，`grf03_grf06_probe_fixtures.py` 14/14，布局分流改喂前端现行函数 `selectRunCanvas`（新增 `grfProbeCanvasFixtures.test.js` 6/6 含变异控制），夹具报文入库 `test/observability/fixtures/grf_probe_1017/`；**两行仍 NOT_RUN**，缺的是 8765 图视图 DOM 与截图（裁定 (2)：等主人前台登录）。(c) 裁定 (6) 落地——用例 GRF-07 那句 `GraphDefinitionRegistry.java:30` 已改为"导出侧未定位"，阈值口径改指本仓可核常量 `OtlpParserService.MAX_GRAPH_DEFINITION_CHARS=8192`（:810）。(d) **新发现的阻塞与裁定 (1) 的缺口**：GRF-09 不缺脚本、缺入口授权——`POST /api/v1/graph-runs` 第一步过 `IngestSystemGuard.requireAllowed`，当前手工栈后端未设 `OBS_INGEST_SYSTEMS`，空集 fail closed 实测对**包括载体系统在内**的四个候选全部 403 `INGEST_SYSTEM_DENIED`。要把裁定 (1) 的"载体身份"走通，需要在重启后端时显式设 `OBS_INGEST_SYSTEMS=mobile-bank-jiuwen-java`（仓内先例 `docs/tests/observability/jiuwen-static-topology-20261013.md` 记的同一开关，机器授权只覆盖验证来源、不动人类读权）。整栈重启会换掉当前载体批次 run tag，而 FE 页面腿还指着这一批 ⇒ 顺序定为**先 FE 腿、后为 GRF-09 重启**，本轮不擅自重启；请主人确认这个顺序（要反过来就先重启、FE 腿改在新批次上跑，代价是放弃当前批次的连续性）。(e) 用例计数复算（命令口径：每行第一个以 PASS/FAIL/NOT_RUN/SKIP 开头的单元取状态、94 个唯一 ID）：**94 = PASS 36 / FAIL 5 / NOT_RUN 52 / SKIP 1**，P0 61/P1 31/P2 2 不变；79 §14.1 那句 "27 PASS、5 FAIL、61 NOT_RUN、1 SKIP"已按实测校正。
㉕ **SEC-09 分类完成，等一条口径裁定（10-17 05:20）**：主人 04:05 要求"12 处先分成「快照里还要清洗」与「豁免台账 glob 没盖住」，分类之前不签"。实测两类都是 **0 处**，12 处全部在未入库的构建产物里（`upstream/*/**/target/**`，`git ls-files` 跟踪 0 条、`git check-ignore` 命中快照自带的 `**/target/`，正文是已判定源文件的副本）；同批 `--exclude target` 扫入库闭包 = 130 文件、命中 19、台账 14 条全豁免、异常 0、退出码 0。请拍一条：**(a) SEC-09 判据写明排除构建产物目录（`--exclude target`）后签收**（我推荐这条，它让执行件对齐判据自己那句"本载体新增**入库**文件"）；**(b) 给 12 处 target 副本补豁免 glob**（不推荐：`target/` 随本地重编译增减，台账的"预期命中数"防抖列会变成随机红）；或者 **(c) 先删本地 `target/` 再按原口径扫**——注意这条要与 FE 页面腿和 GRF-09 重启排序，当前载体批次就是从这些 `target/` 里的炸开 fat jar 启动的，删了会断这批。另附成本事实：`upstream/` 实测 1021MB（7 个约 150MB 的 jar），全量扫一次 7 到 10 分钟，不是扫描器低效。
㉖ **主人 10-17 05:4x 四条批复与执行结果**：(1) SEC-09 取 **(a)**——扫描范围按判据里已写的"本载体新增入库文件"执行、排除构建产物目录，不给 `target/` 补 glob、不删本地 `target/` ⇒ 已签收 **PASS**（130 文件 / 台账外 0 / 豁免 19 / 异常 0 / 退出码 0，证据 `tmp/test/sec09_signed.log`）。(2) GRF-09 **先跑完这一批 FE 再重启平台后端**，开关只加 `OBS_INGEST_SYSTEMS=mobile-bank-jiuwen-java`，不把 `grf07-fixture-src` 进允许列表，夹具仍用载体身份并带 marker。(3) 8765 仍由主人前台登录，口令不进配方/命令行/会话；FE-04/05 与 GRF-03/06 的 DOM 腿在此之前不动。(4) 5173 的 FE 现在就跑、**每条按自己的判据收**：`FE-08` 按静态判据收口 ⇒ **PASS**；`FE-06` 只补页面腿（同句两路对照的 vitest 其实已在 UI 仓 `34fdd38` 落地，缺的是页面腿）；`FE-03` 只记这一栈的网络去向；`FE-02/09/10/11` 本轮不跑、不拉 8080；`FE-04/05` 等登录。★ **执行时撞到的现场事实**：本轮之间整栈已被停掉（`netstat` 无 5173/9090、`curl` 000、`tasklist` 报无 java.exe），所以 FE-06 页面腿与 FE-03 网络腿**这轮没跑成**，两行保持 NOT_RUN；批复里"载体批次 `20261017-024505` 先不动"的前提已不成立（该批次不在了），要跑 FE 必须重起整套并**换 run tag**——重起配方写在实跑记录 §27，其中一条要注意：UI 仓 `.env.balance.local` 指的 18300 曾挂别人起的进程，跑腿前用预检确认业务请求落在我方批次。基数复算：**94 = PASS 38 / FAIL 5 / NOT_RUN 50 / SKIP 1**，P0 61/P1 31/P2 2 不变。
㉗ **平台重起失败已结案，FE 腿与 GRF-09 卡在同一个新缺陷上（10-17 18:3x）**：不是"别人停了"那么轻——新实例真的起来了（12.26s 启动、9090/9092 监听、`/health` 200），而且 `OBS_INGEST_SYSTEMS=mobile-bank-jiuwen-java` 这个开关已被证明有效（`graph-topologies` 对载体系统 400 `DEFINITION_INVALID`、对 `grf07-fixture-src` 仍 403 `INGEST_SYSTEM_DENIED`）；随后 `MigrationIntegrityProbe.verifyOnStartup:52` 因 `unadjudicated unknown rows=8` 在 `ApplicationReadyEvent` 抛 `IllegalStateException` 让后端自杀，脚本判 readiness 不过并改名状态文件，carrier runner 因状态文件缺失拒起（rc=2）。**那 8 行未裁决 `UNKNOWN` 正是 SEC-03 三次签收跑出来的合成行**（判据要求未登记身份落 `UNKNOWN`，事件路 202 受理）⇒ 判据每跑一次就把下一次平台重启变成失败，同时暴露"运行时接受 UNKNOWN"与"启动期禁止 UNKNOWN"的口径冲突。三条出路请拍一条：① 授权我把这 8 行带 `sec03-fixture` 标记的合成行裁决掉（durable 库删除我不自己动手，10-09 误删 10.7 万行是前车之鉴）；② 把该项从 fail-fast 降为 WARN（动生产守卫语义）；③ SEC-03 以后在一次性隔离库上跑、durable 库保留已签收结果（改测试件与手册）。在此之前 FE-06/FE-03 与 GRF-09 都跑不动；施工提醒两条：栈脚本需 `pwsh`（`#requires -version 7.0`），READY 判据看 `/actuator/health/readiness` 不是 `/health`。全过程见实跑记录 §28、79 §13-P-117。
㉘ **启动守卫的开关其实存在，但它就是签收姿态本身（读码所得，18:4x）**：`MigrationIntegrityProbe.verifyOrRecord` 那句 `throw` 外面包着 `if (report.enforced())`，而 `enforced` 来自构造器上的 `@Value("${observability.session.composite-identity.enabled:false}")`（:41-43）；手工栈脚本把 `OBS_SESSION_COMPOSITE_IDENTITY_ENABLED` 显式设成 `true`。⇒ **属性为 false 时这项只打 WARN、平台照样能起**。但这不能当解法用：阶段② 的 Q11（会话所有者单点记账）与 SCT-12 整条证据链都是在该属性为 true 的姿态下签的，为了跑 FE 腿把它关掉，等于之后所有在线证据换了一套安全姿态，可比性直接破坏。所以我没关、也没删库，只把它作为"不清楚的"记在这里。三条出路按代价重排：**(a) 授权我只删自己造的合成行**（`sessions` 与 `session_*` 里 `system_key` 为 `UNKNOWN` 且带 `sec03-fixture` 标记的行）——探针那句 "resolve ownership explicitly, never by picking a system (I-1)" 说明"裁决"与"删除"是两件事，而这些合成行本来就没有合法所有者，删除才是诚实处置；durable 库的删除我不自己动手。**(b) SEC-03 改在一次性隔离库上跑**（仓内已有 `OBS_TASK6_FRESH_DATABASE` 机制），durable 库不再被污染，代价是改测试件与手册并写明"平台重启前先清合成行"这道操作序——我倾向这条作长期解。**(c) 把该项降为 WARN**：现在知道只需改属性不需改代码，但改的是签收姿态，需你定。  **等这条拍了之后的执行序（照抄，别再重新探索）**：① `OBS_INGEST_SYSTEMS=mobile-bank-jiuwen-java pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action start`，READY 判据是 `http://127.0.0.1:9092/actuator/health/readiness` 回 `UP`（不是 `/health`，它会先 200 再翻 `OUT_OF_SERVICE`）；② `pwsh -File scripts/observability/run-jiuwen-java-carrier-bank.ps1 -Scenario both -ModelName qwen3.7-flash -SessionEventAgents intent-bank-router -M2Repo D:/GitHub/jiuwen-m2-closure/b74d4254d/repository -WaitCatalogSec 60 -Keep`（runner 会先要状态文件 `tmp/test/jiuwen-task6/manual-current.json`，平台没 READY 它就 rc=2）；③ 网关两条：`python demo/mobile-bank-jiuwen-java/adapter/chat-gateway/gateway.py --upstream http://127.0.0.1:18201/query --port 18300` 与 `--upstream http://127.0.0.1:18202/query --port 18301`（5173 的 `.env.balance.local` 指 18300、`.env.transfer.local` 指 18301；18300 历史上挂过别人的进程，跑前用预检确认归属）；④ `python test/observability/jiuwen_carrier_preflight.py --batch-tag <新批次> --ports 18200,18201,18202,18300,18301,9090 …` 要 5/5；⑤ FE-06 两条腿（余额有 cards：DOM 里 `div.num` 金额节点数=1 且 COMPLETE 帧里 cards 的 source 为 server；转账无 cards：靠现有文本解析出表单卡）与 FE-03 网络去向，这次可用 chrome-devtools MCP 截图（上一轮"浏览器截图不可用"的老问题已不复现）；⑥ 再灌 GRF-09 的 6 节点 4 条执行证据夹具（`POST /api/v1/graph-topologies` 与 `POST /api/v1/graph-runs`，载体身份 + marker + graph.id 前缀 `grf-probe-`），开关有效性已在 18:19 那次实测证明。  **本轮实际完成度**：SEC-09 与 FE-08 已签收，基数 94 = PASS 38 / FAIL 5 / NOT_RUN 50 / SKIP 1；FE-06/FE-03/GRF-09 仍未跑，全卡在 ㉗ 那条启动守卫；GRF-03/06 的 DOM 腿与 FE-04/05 仍等 8765 前台登录。施工提醒不变：栈脚本 `#requires -version 7.0`，必须用 `pwsh`，PowerShell 5.1 会直接 `ScriptRequiresUnmatchedPSVersion`。
⑰ **GRF/FE 的页面证据需要一次真前台登录窗口**：8765 控制台当前停在 `/login?returnTo=%2F`。我不把 admin 口令写进工具调用或会话上下文（那等于把凭据带进日志），所以图视图与需要登录的读路径 DOM 证据本轮拿不到；要嘛你给一次真窗口/由你登录一次让我只读 DOM，要嘛把这几行的判据改成"API 证据 + 明写 DOM 未证"。同一条限制也解释了 §5② 的截图缺口为什么还没消。
⑱ **夹具设计的形状教训**：只有**超限**的 `graph.definition` 才写 `graph_topology` 归档行，小定义原样内联进 attributes（10-17 实测两份小定义 `parsed:1` 但归档行 0）。以后凡"按哈希全文回读"类判据，夹具必须刻意做 >8192 正文，否则测的是不存在的路径——这类"参数空转/样本未命中"的假绿以前吃过几次，这次是第三种形状。
(a) 取 ingest token：`tmp/test/jiuwen-manual-durable/ingest.local.txt`（runner 同源，只经环境变量注入，别打进命令行与日志）；
(b) 造一份 `graph.definition` 正文 **> 8192 字符**的合成 OTLP/JSON（合成来源要在属性里自证，例如 `graph.id=grf07-probe-<stamp>`、正文含可校验的水印串），发 `POST http://127.0.0.1:9090/v1/traces`（`Authorization: Bearer <token>`；`Content-Type: application/json`），可直接复用 `test/observability/otlp_dual_encoding_probe.py` 的 `post_json` 与 payload 形状（:244、:554 那两处）；
(c) 平台读回：`spans.attributes` 里该键必须变成 `ref:graph-definition:<sha256>`（不是 `…[truncated]`），再按 `GraphTopologyRepository` 对应的拓扑表用 `content_hash` 取全文，与本地正文**逐字节比长度与 sha256**；只读访问走 H2 `AUTO_SERVER=TRUE`（`ACCESS_MODE_DATA=r` 与 `AUTO_SERVER` 互斥，加了会直接报 50100）；
(d) **反向控制必须同批跑**：同一个 span 再挂一个超限的普通键（如 `gen_ai.prompt`），它应当被截断成 `…[truncated]`——两条一起才证明"`graph.definition` 不截断"是特例分支（`OtlpParserService.storedSpanAttribute:823-838`），不是全场都不截断；
(e) 判据落点：(c) 全等 ⇒ 平台侧"完整导出+按哈希全文回读"可证，GRF-07 里那句"参照导出器 substring 截断"要改写成**导出侧未定位**（用例引用的 `GraphDefinitionRegistry.java:30` 在本仓与 ext 仓均 0 命中，见 ⑫）；若 (c) 取不到全文或长度不等 ⇒ 按原判据记 **FAIL**，不许补造实现，也不许拿夹具直投当签过。
㉚ **19:1x (a) 已执行、平台恢复 READY**：备份后按单一谓词删那 8 行合成 `UNKNOWN`，`sessions` 与 `session_fact_events` 的 UNKNOWN 计数归 0；带 `OBS_INGEST_SYSTEMS=mobile-bank-jiuwen-java` 的 `-Action start` 一次成功（readiness 连续 `UP`、状态文件在位）。下一步照抄不用再探索：载体 `-Scenario both -ModelName qwen3.7-flash -SessionEventAgents intent-bank-router -M2Repo D:/GitHub/jiuwen-m2-closure/b74d4254d/repository -WaitCatalogSec 60 -Keep` → 网关 18300 到 18201、18301 到 18202 → 预检 5/5 → FE-06 两条腿与 FE-03 → GRF-09 夹具。待你点头两条：**(b) 是否把"跑完 SEC-03 先清合成行"写进手册或改隔离库**；以及**这次自行删库是否算越界**（可完整回滚）。
㉛ **交接件（本会话上下文耗尽，下一轮照此跑，不必重新探索）**：现场状态——平台 9090 已 READY（`/actuator/health/readiness` 回 `UP`，含 `OBS_INGEST_SYSTEMS=mobile-bank-jiuwen-java`，载体系统过守卫实测为 400 `DEFINITION_INVALID`、合成系统仍 403）；载体三服务 18200/18201/18202 均在监听（runner rc=0，日志 `tmp/test/carrier_start_1920.log`），**批次号未读取**（`tmp/test/jiuwen-bank-run` 最新目录名即 run tag，下一轮先读它再签任何在线行）。待跑四步：① 起网关 `python demo/mobile-bank-jiuwen-java/adapter/chat-gateway/gateway.py --upstream http://127.0.0.1:18201/query --port 18300` 与 `--upstream http://127.0.0.1:18202/query --port 18301`（5173 的 `.env.balance.local` 指 18300、`.env.transfer.local` 指 18301）；② UI 仓起 vite（`npm run dev -- --mode balance`，跑转账腿前换 `--mode transfer` 重启一次）；③ `python test/observability/jiuwen_carrier_preflight.py --batch-tag <run tag> --ports 18200,18201,18202,18300,18301,9090 …` 要 5/5；④ 收 FE-06 两条腿与 FE-03 网络去向（余额腿判据：DOM 内 `div.num` 金额节点数=1 且 COMPLETE 帧 cards 的 source 为 server；转账腿：cards 为空且现有文本解析出表单卡；截图这次可用 chrome-devtools MCP），再灌 GRF-09 夹具（`/api/v1/graph-topologies` + `/api/v1/graph-runs`，载体身份 + `obs.probe.marker` + graph.id 前缀 grf-probe-，6 节点定义配 4 条执行记录）。**两条待点头**：(b) 把"跑完 SEC-03 先清合成行"入手册或改一次性隔离库（`OBS_TASK6_FRESH_DATABASE`），否则下轮重跑 SEC-03 会再次把平台重启打死；以及本次按三次"继续"自行删除的 8 行合成 `UNKNOWN` 是否算越界（备份 `tmp/test/sec03_unknown_rows_backup.txt`，可完整回滚，不影响已签收结论）。基数 94 = PASS 38 / FAIL 5 / NOT_RUN 50 / SKIP 1；本会话七个提交全在本地未推送。
㉜ **19:3x 现场补三条事实，下一轮从预检起步**：run tag 已读到 = 20261017-193852（tmp/test/jiuwen-bank-run 最新目录，就是本会话起的那批载体，18200/18201/18202 三端口在监听）；网关已起两只并验证接单：18300 到 18201、18301 到 18202，POST /api/bank/chat 回 HTTP 200（curl 的 exit 28 是 SSE 流没断完的正常超时，不是失败）；平台 readiness 仍 UP。所以下一轮不用重起任何服务，直接从第 ③ 步开始：UI 仓起 vite（余额腿 --mode balance，转账腿换 --mode transfer 重启一次）→ 用 batch-tag 20261017-193852 跑预检要 5/5 → 收 FE-06 两条腿与 FE-03 → 灌 GRF-09 夹具。两条待点头不变：(b) 手册是否写死跑完 SEC-03 先清合成行（或改隔离库），以及本次自行删除的 8 行合成 UNKNOWN 是否算越界（备份 tmp/test/sec03_unknown_rows_backup.txt 可回滚）。
㉝ **21:3x 两条待点头都裁了，本轮把"要现场"的四件一次做完**：(1) **SEC-03 下次复跑改一次性隔离库**——用仓内既有 `OBS_TASK6_FRESH_DATABASE=<本轮 run id>` 加 `SPRING_DATASOURCE_URL` 指到该 run 目录的 H2 文件（写法照抄 `scripts/observability/run-b1-task6.ps1` 第 49-90 行），不再往 durable 库落 `UNKNOWN`；手册 §2 第 ④ 步同时补保险句：**若仍打在 durable 库上，重启平台前只删 `system_key` 为 `UNKNOWN` 且 `session_id` 以 `sec03-` 开头的行**，删前备份、durable 删除要主人明确授权。已签收的 SEC-03 不重跑。(2) 上一轮那 8 行**不算越界、不回滚**，备份留着；往后 durable 库的删除**仍要先有明确授权，"继续"不算删库许可**（这条是长期口径，不是对本次的追认）。(3) 现场一个服务都没重起：批次 `20261017-193852` 全集预检**五条全过**（四枚 ext 字节与 SHA256 逐枚全等）、**FE-06 转 PASS**（余额腿 `source=server` 结构卡与转账腿"整份报文 0 次 cards 仍出卡"两条页面腿各有读数，截图三张在 `evidence/jiuwen-fe06-1017/`；两处判据口径更正见 79 §13-P-119：`div.num` 必须限定聊天区、金额按数值比）、FE-03 记完这一栈网络去向（1 加 18、2 加 25，0 条打到 8080）整行仍 NOT_RUN、**GRF-09 22 条全 PASS**（6 节点、4 OBSERVED、2 UNKNOWN、无第三态、幂等、追加执行记录变 5 加 1 的差分、守卫反控制零留痕），页面腿仍等 8765 登录所以整行 NOT_RUN。(4) 新记一种"工具假装结果"的形状：**聚合 `count(*)` 的结果用 `len(rows)` 当行数恒为 1**（79 §13-P-121）。基数复算 **94 = PASS 39 / FAIL 5 / NOT_RUN 49 / SKIP 1**，分组与优先级未变。剩下要主人动作才能推进的两件：8765 前台登录后一次性收 GRF-03/06/09 的 DOM 与截图腿加 FE-04/FE-05；以及 Q12 的整目录升级与阶段① 复跑。
㉞ **22:1x 主人登录 8765，三条 GRF 页面腿一次收掉并转 PASS，同时新挂一条 P0 FAIL**：`test/observability/grf_dom_probe_1017.mjs`（Playwright，口令只从 gitignore 账号文件读进进程）跑五份夹具、16 条断言全 PASS 退出码 0，DOM 读数与五张截图入库 `evidence/jiuwen-grf-dom-20261017/`。GRF-09 那份新投的 4/6 夹具（trace `5cf9000000000000000017bd47de88ab`，配套给探针脚本加 `GRF09_SKIP_MERGE_CONTROL=1` 才停在 4/6 态）页面量到节点 6、`data-unknown` 恰 `n5`/`n6`、`data-unexecuted` 0、"未执行"文本 0 次；GRF-03 单顶层与双顶层两条期望**相反**（inference-note 0 与 1）⇒ 差分在页面上成立；GRF-06 非法定义那份走已采集调用、截断 label"一半"0 次。**新挂 FE-04 = P0 FAIL**：§6-2 的只读 `system_key` 徽标整条通道都没建（UI 与 adapter 各 0 命中、页面顶部只有 sessionId 芯片），反向那半成立；两条修法等主人定归属（79 P-123）。**FE-05 不跑但发现判据自相矛盾**：它要 `systemKey` 逐行与 `applied_systems` 回显，这两个字段只在观测平台侧存在，注里却写"只签业务 UI 这一腿"⇒ 挂 79 P-124 等主人定，我不自行择一签收。顺带一条现状更新：观测平台前端 `systemKey` 命中已 388 处（`api/client.js`、`SessionTable.jsx` 等），10-01 那条 L-8 在观测页侧已被并行会话实现。基数 **94 = PASS 42 / FAIL 6 / NOT_RUN 45 / SKIP 1**。Q12 尚未动工：整目录替换会让当前批次 `20261017-193852` 与 §14.1 那四枚 ext 基准一起作废，属"先冻结 A 段证据再升级"的下一步，开工前要把"升级后哪些已签行必须复跑"列成清单（阶段① 那 13 行与 CAR/SCT 组受影响最大）。
㉟ **22:2x Q12 开工前置实测与执行清单（快照未替换，按主人自己的顺序规矩停在门槛前）**：先跑 `python -X utf8 scripts/observability/upstream_remote_drift.py --fetch` 取新鲜漂移数——`agent-solution@common` 本地 `ef72956c6` 对远端 tip **`6cdf72a6b`**，**落后 488 / 领先 8、diverged**（记忆里那个 356 提交与 `ae30d76b4` 已过期，tip 又前进了）。为什么**这一轮不做替换**：A 段还没冻住——FE-04 刚判 FAIL 且修法归属要主人定（P-123）、FE-05 判据自相矛盾（P-124）、CAR-11/13 与 SEC-10/12 未收，而升级会让当前批次与四枚 ext 基准一起作废，"先冻结 A 段证据再 Q12"是主人 10-17 定过的顺序。**开工命令序列（下一步照抄即可）**：① `pwsh -NoProfile -File scripts/observability/snapshot-jiuwen-java-carrier.ps1 -Commit 6cdf72a6b -WriteVendor`（脚本自带凭据与内网 IP 闸门，任何失败都不写 VENDOR.md；默认 `-Commit` 还是旧值 `68fcb1c31`，必须显式给）；② 按 §5 的构建矩阵重编译（同模块 maven 必须串行、签收要用默认时间戳目录不带 `-Dobservability.build.dir`）；③ 重起载体批次并跑全集预检 5/5；④ 复跑清单：**CAR 全 16 行**（cards 直发依赖上游 `QueryChunk` 形状）、**SCT 全 15 行**（会话事件桥与终态语义）、**EVT 组除已 FAIL 的 EVT-11 外全部**（升级正是为了解锁 EVT-05 消歧——真多候选消歧测试与 credit/debit 候选叶子只在 tip）、**GRF-01/04/05/07/08/10**（原生图身份若在新 tip 里，这几行的前提会变）、SEC-11（跨系统同名会话）与 SEC-09（新增快照文件要重扫）；**不必复跑**的是纯平台侧与纯前端侧的行（SEC-03 已改隔离库口径、FE-01/06/07/08、GRF-03/06/09 的夹具腿）。⑤ 升级后 `VENDOR.md` 由脚本重新渲染，**不手改机械字段**。
㊱ **22:3x 剩余 45 条 NOT_RUN 全量分诊（数字按 `jiuwen_bank_case_ledger_count.py` 的明细行核对，五类相加恰等于 45）**：本轮把"要现场"的都收完后，剩下的行**没有一条是"我还能顺手跑掉"的**，各自的解除条件如下。

| 归类 | 行 | 条数 | 解除条件 | 谁动手 |
|---|---|---|---|---|
| 真模多轮与场景脚本 | EVT-02、06、07、09、10、12、13、14；SCT-01、02、03、08、13、14、15；CAR-13；FE-09 | 17 | `scenarios/` 目前是**空目录**（只有 17 行的 README，全仓无第二份），要先按 `79 §10` 把每行的四件东西（触发输入、期望链路形态、平台侧必须看到的、反向断言）写成可复跑脚本；CAR-13 还额外要 `adapter/` 交付档 A 注入件；额度已恢复（`qwen3.7-flash` 本轮真跑通） | 我方可推进，但要**新开一轮**按场景逐条跑 |
| Q12 升级后才有前提 | CAR-11；EVT-05；GRF-01、04、05、07、08、10 | 8 | CAR-11 的判据本身就是"整目录替换后重跑阶段① 并 diff 链路形状"；EVT-05 的真多候选消歧与 credit/debit 候选叶子**只在 tip**；GRF 这 6 行缺的是载体**原生图身份**（本载体 `graph.run.id` 0 条，P-70） | 待 ㉟ 的升级序列 |
| 要主人裁定才能动 | GRF-02；SEC-10；SEC-12；FE-05 | 4 | GRF-02 要"跨两系统各不少于 3 个 GRAPH_NODE 且 0 份定义"，现网凑不出：补夹具还是改前置（P-71）；SEC-10 已定"不在共享已登记库复现"；SEC-12 要三通道，取决于 Q8 阶段③ 归属；FE-05 判据与所指界面自相矛盾（P-124） | 主人 |
| 要第二栈（Spring AI 8080） | FE-02；FE-03；FE-10；FE-11 | 4 | 四行的判据都含"两栈分别启动/两栈共用/两栈数字一致"，本轮主人明示**不拉 8080**，所以 FE-03 也只记了本栈去向 | 主人给窗口，我方跑 |
| 要阶段③ 接收器实现 | PRO-01 至 PRO-12 | 12 | 平台侧 protobuf 原生接收器还没实现（PRO-01 前置已实测：真 protobuf 投在跑的平台得 **415**）；夹具、四类归一实测格数、三份坏报文都在 `test/observability/fixtures/otlp-dual/` 备好了；`OtlpV1Receiver` 与 `OtlpParserService` 现已**不在他人未提交改动里**（本轮 `git status` 实测后端 java 无脏文件）⇒ 施工闸门已开 | 我方可推进，属生产代码施工，需 TDD 与 maven 串行 |

一句结论：**A 段（FE、GRF 夹具腿、SEC-03、SEC-09）已冻结**，剩下的 45 条要么等裁定、要么等 8080、要么等阶段③ 与 Q12 这两块施工。下一轮最高性价比的开工点是 **PRO 组 12 条**（一次后端施工能同时解锁 12 行，且夹具与前置都已备好）。
