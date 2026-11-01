# Jiuwen 高码 E2E 剩余收口 · 合成计划（2026-10-17）

**1019 D14与19案末次**：本批计划已落《Jiuwen-D14与剩余19案实施计划-1019》，D14只补缺、16定向、1382全量及52表副本守恒通过；EVT-05/07/09补签，94复算77/3/13/1。EVT09最终1386、前端1007及三态双系统矩阵通过。原生库指标/业务事件零行缺口仍在；Core结果合同及原生图草案仅待审、未施工。不靠造零/造图/文字取消签收；本批依赖表为后续排序，下方旧数字及暂停描述按历史读。

**1019执行覆盖**：用户已批准P-161开工，下段“现在不开工”为历史暂停记录。按《Jiuwen-P161-可信输入轮实施计划-1018》在三份独立已提交树施工；原WIP/运行闭包与共享历史库不动。当前组件接收/幂等/投影和查询已绿，前端996全量/build已核；源端和Runtime还在回归，未做本包原生签收。94仍73/3/17/1，26专项不入分母。

1018 P-161门状态：方向及用户补正已写入79-P161合同/原26用例，接口签名草案已出审阅，**现在不开工，不进入实施计划**。UNKNOWN sessions零新增、单owner且叶子Outbox不建、64hex/规范化相异409、显式WAITING_USER原因与SCT-02签收边界为硬门。运行取消复用原1.0 SESSION_CANCELLED，输出TYPE_CANCEL不变，1.1不扩取消。将来施工只在干净已提交检出，新改动先提交，再显式新独立缓存/制品构建，原WIP/运行闭包保留；先组件RED，模块合批fresh及owned/原生矩阵，不逐案重复全量。正式94仍73/3/17/1，三FAIL SCT-04/05/06，26专项不计分母。

**1018末次现行（覆盖下方阶段快照）**：银行94=73 PASS/3 FAIL/17 NOT_RUN/1 SKIP，本批累计关闭11案；CAR-13最终最小环境档A原Java/原手机UI/平台11项对账通过，与真实qwen3.7-flash档B分别冻结，不互代模型效果。P-165/166尾注去重、fixture环境与失败回收三项局部意见已独立复核关闭；UI最终135/18文件、build2.21s，源561/82 XML及五跳过范围保持。39精选零命中。CAR-11完整升级、EVT-05、P-161及整包独立审核仍未完成；下方72/134/133及“末次A待验”等只对应此前节点，保库和79/80/229分账不变。详本批修复报告。

**1018续接末次进度**：94=72 PASS/3 FAIL/18 NOT_RUN/1 SKIP，余21个未签收ID（另SKIP1）；本批新增10案。最终源fresh561/82 XML/0F0E5skip和UI133/build、L2 sample0三轮/页面与sample1原UI平台11/11已完成，不重复启动；EVT-13 owned6/6已签。最终候选UI实际两选项原ID点击同sid续接完成，但完整Q12/CAR-11和EVT-05未签；P-161等待合同批准。最新分组见本批修复报告“当前21个未签收ID”；旧70/71、559/132及待验仅历史，优先推进其余可独立施工项，再批量回归，不逐条重复全量。

**末次现行**：94=70/3/20/1，P-159零采样三轮与真实页面闭环，本批新增8案。源fresh559、UI完整132/build均绿；P-160候选卡UI已修，真实点击与平台对账继续，不提前签EVT-05。下方68/62等是历史阶段。

**1018续包当前**：已冻结六案（EVT-11、SCT-15、FE-02/03/09/10），94=68 PASS/4 FAIL/21 NOT_RUN/1 SKIP；下方62/5/26/1为施工起点。真实30轮唯一事实、原UI正负各11/11、双栈路由与共享场景已完成；Spring业务fallback另记，不代业务成功。新抓P-159采样标志固定01，定向8/8后最终fresh与原生零采样复验进行中；仍FAIL不预签。后续集中跑真实候选/多轮及A余项，不拆成逐条全量重编译。

**1018续包执行入口**：用户要求实施“23未跑、3失败”，当前94行逐行复算实际为62 PASS、26 NOT_RUN、5 FAIL、1 SKIP；尚无另外5行的正式签收证据，本包覆盖现存31个未通过ID，不撤案。过程见 `tmp/test/jiuwen-bank-repair-20261018/`，报告《Jiuwen高码银行剩余用例-修复与批量验收报告-1018》。qwen3.7-flash、qwen3.8-flash已恢复真实调用；原手机UI成功与原闭包对账5/5已核。当前修源终态、相对classpath、日志开关、委托端口偏移及旧query入口可信上下文。下文“所有模型均无配额”已过期；历史库、79/80/229分账保持。

**1018兼容线现行（报告§9、79 P-149至P-153）**：用户已选兼容提交优先；正式源整体换c2b801fac、130源/82版权/二次SHA与七仓守恒。源边界修复owned全新构建91/17 XML；原bank42/1F保留，测试判据补正后44/11 XML、11模块构建绿，原生黑盒profile仍未跑。新3旧+1指纹与成品守门、预检24/15及实际运行5门通过。原手机UI抓到结构化错误冒COMPLETE，17组先红后绿并真实错误腿通过；模型两路直连均403 insufficient_quota，成功业务未过，Replay completed与Trace ERROR反例仍需F源修。累计94=62 PASS/5 FAIL/26 NOT_RUN/1 SKIP，不是c2b62案全部复验；共享历史保留、只新增真实失败观测，229/80及独立审核不变。下方版本待定/6cdf现行/源边界未修均为较早节点。

**1018当前执行结果（覆盖下方旧建议/等待快照）**：新增19正式PASS，94=61 PASS/5 FAIL/27 NOT_RUN/1 SKIP；FE-04、A6及PRO12本包完成。A余EVT-07/09/13，B余SEC-12三通道姓名控制，C2/D8/E4/F9和5原FAIL仍待。默认后端fresh1333/235 XML、67协议/16原生与661输入冻结，平台995/build、最终owned4/4及可见几何/停机SQL通过。Q12候选6cdf72a6b先导至tmp、126文件扫描0未豁免命中，正式upstream/VENDOR未换；后续按§6.8接续，不等用户再开8080窗口或交接WIP。共享旧网关停止被策略拒绝仍不绕过。

> **本轮用户批复（2026-10-17）**：FE-04网关元数据到只读徽标、FE-05在现有观测台验归属、GRF-02补足隔离夹具、SEC-12保留三通道四项均已同意。其他AI已停工，本轮可自行启停相关服务（含8080）；原三文件的并行占用等待改为本轮保留WIP并核验接续，不视为修复已经入制品。具体操作和交接基线见剩余收口计划§6.7；历史“待裁定/等窗口/等另一AI”的协调结论不再生效，技术与验收门仍保留。此次仅记录批复，未新增PASS。

> **末轮方案建议入口：§6。** 当前实测94条=42 PASS/6 FAIL/45 NOT_RUN/1 SKIP；45条不是全部遗留，完整未通过项还有6条FAIL。§5㊱的17/8/4/4/12保留为当时分诊，新的依赖与优先级取§6；本次建议与文档更新不代表新验收通过或已实施生产变更。

本文按2026-10-17源码、制品与用例复核修正两份剩余任务分析。**§1至§5为各轮历史分析/进展，已经被§6明确取代的计数、等待状态与施工顺序不再作为指令**；最新建议同步79 §7.1/§14.3、原计划§9及测试方案§12.2，不改变既有用例ID或通过门禁。本次回写为文档复核，未启动业务验证或修改生产代码。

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

## 6. 末轮四项建议与45条完整排期（本轮方案建议）

本节按79 §14.3、实际源码和逐条用例重分依赖。§5㊱的分类计数本身正确，但“17条都要真模”“8条升级后就能解决”不能当作技术结论。当前94=42 PASS/6 FAIL/45 NOT_RUN/1 SKIP，完整未通过是51，不是45；本次不改任何状态。

### 6.1 四项统一建议

1. FE-04：gateway返回服务端部署归属，UI读取并显示只读徽标。建议新增GET /api/bank/runtime-info；system_key不取用户query、模型文案或UI构建常量，失败显式未确认，不改变授权，不增业务POST字段。只改gateway及单份UI，不改上游或观测后端。
2. FE-05：纠正用例界面归属，验“新银行载体在现有观测平台里的多系统列表、聚合、详情”，保留原灌数/字段/权限/比率判据，删除与其矛盾的“只签业务UI”限制，不给手机UI增加第二份跨系统页面。
3. GRF-02：补owned隔离夹具，保留两系统各≥3个GRAPH_NODE、无定义的原前置；合计至少6个。合法定义正控制与无定义反向同形对照，实际页面验无虚构路径，不依赖真模或Q12。
4. SEC-12：保留三通道并与PRO批同库执行。Q8旧占用已由共同入口的已提交源码/clean状态重新验真；沿NormalizedOtlpIngest开发，不等Q12，不另开第二归一模型。三通道未齐前只记部分证据。

### 6.2 45个NOT_RUN的唯一主分组

每个ID只归一个主批，跨批依赖另记。实施前再次核前置；分组是执行目标，不预期必然PASS。

| 批次 | 现有用例ID | 数量 | 前置与目标 |
|---|---|---|---|
| A 现有契约与夹具 | SEC-10、FE-05、GRF-02、GRF-04、GRF-08、EVT-02、EVT-07、EVT-09、EVT-13 | 9 | 新owned H2一次完成登记前后守恒、双系统数据、内联定义/同名图隔离、空回复/无THINK/缺数/WAITING页面。现有判据未要求这些行必须由银行原生图或真模产生，合成来源如实标注 |
| B 原生协议及脱敏 | PRO-01、PRO-02、PRO-03、PRO-04、PRO-05、PRO-06、PRO-07、PRO-08、PRO-09、PRO-10、PRO-11、PRO-12、SEC-12 | 13 | 共同归一入口上实现三信号与六别名，补规范ACK、合法未知字段兼容、体积/条数/慢发与拒收台账；一套三通道canary合批，一次默认fresh后端回归。按79 §7.1纠正旧PRO-07 |
| C Q12直接目标 | CAR-11、EVT-05 | 2 | 已有A证据连同未通过项先冻结；整目录换锁定tip，过vendor闸门和构建，实跑多候选。只把升级行为与消歧计为直接解锁，不假设自动有图 |
| D 场景工程与真实业务批 | CAR-13、FE-09、EVT-10、EVT-12、SCT-01、SCT-02、SCT-08、SCT-14 | 8 | 先补唯一可执行scenario manifest及两档模型入口，再按少量业务轨迹合批收owner、usage、指标卡、多轮澄清、思考流与漏斗。遇到真实实现缺口立即归因，不因脚本跑过便签PASS |
| E 第二栈一次窗口 | FE-02、FE-03、FE-10、FE-11 | 4 | 既有“不启动8080”约束保持，取得一次窗口后集中两栈对照。同一UI/manifest、两个启动目标，统一9090/8765观测平台、同一账号库；不逐行重复申请或启停 |
| F 明确来源或实现依赖 | EVT-06、EVT-14、GRF-01、GRF-05、GRF-07、GRF-10、SCT-03、SCT-13、SCT-15 | 9 | 分别依赖可信错误信号、全链采样控制、真实图导出/身份/执行事实、轮次Trace桥、银行OTLP日志。这不是“再跑一次真模”能替代的前置；来源或实现交付后各按原案复验 |

数量合计9+13+2+8+4+9=45。A+B覆盖首波22条NOT_RUN；FE-04是另1条FAIL修复目标，故首波合计23条目标，不承诺23条会自动PASS。C+D+E为14条，F为9条。

### 6.3 六条FAIL必须另外推进

FE-04进A的gateway/UI小改动；其余EVT-11、SCT-04、SCT-05、SCT-06、SCT-11仍为五条FAIL。按根因而非按case重复施工：请求级终态认领与Trace桥、下游错误终态、可信业务取消信号、叶子实际provider采样。agent-solution三个禁改文件目前仍dirty，后端Javaclean不等于这三个文件的边界解除；要完整E2E收口须安排它们的明确交接/修复，不能把保留FAIL写成“全部完成”。

### 6.4 具体实施顺序与减少耗时

1. 在当前银行闭包先冻结已有证据、已知FAIL、四枚SHA及运行输入；冻结不以FE-04/05全绿为前提。补FE-04小改动与FE-05判据归属，把A数据准备、场景manifest骨架一次建好。开工前同时列清F组及其余5个FAIL的源合同/交接需求，不等本地可执行批完成后才提依赖。
2. A验收准备与B代码可独立准备，最终环境变更、同模块Maven串行。B按RED→GREEN定向→一次fresh全量→一次owned部署→三信号/三通道/页面合批；无需等真模或Q12。补接收器不是只加consumes，真实exporter须能解析ACK且持久数据可查。
3. D的manifest先设计成JSON一份真值，两栈driver只负责连接和输入适配。旧闭包的未变fixture可先验A，原生业务批在Q12新输入确定后一次跑。Spring端点窗口由E一次集中使用；未给窗口保持4条未签，不偷改成单栈通过。
4. Q12从VENDOR的68fcb1c3186b96042df9db9dbaa2b91eb198c27c到锁定6cdf72a6bad793b5fb077ddbce56afa112bc271d评估影响；目前三棵demo子树16文件+1282/-1。488落后/8领先是分支漂移而非vendor工作量。依赖版本未变时核四枚SHA，不能预先宣称其全部失效，也不追新的浮动tip。
5. 回归按变更输入定范围：CAR机械闸门自动重算，网关/录制/HTTP/对账等既有离线件一次批跑；真实业务复跑变更影响的路由、消歧、中断/确认与身份链。失败/缺源原案留在矩阵，禁止只过滤PASS或跳过FAILED案例后报告整批全绿。
6. F和五个原FAIL先交付“根因、所需源字段/代码、owner边界、解除验证”的短清单；不要反复启动LLM。尤其Q12字面检索尚未找到银行原生建图源，图相关行先做能力探针，再决定真实图导出实现或另出范围建议，不能把Span时间排序当图。

执行中每包更新同一份清单和证据索引；每个case复用同批原生数据并独立断言。仅生产代码变更的模块跑相应fresh全量，无变化的已冻结输入按SHA复用证据。最终整案复核仍覆盖适用范围，不能把减少重复回归解释为降低验收门槛。

### 6.5 可直接交接的施工单与停止条件

以下均为待确认施工项；先完成设计/测试件，再按RED→GREEN实施。单个执行者也按此顺序连续完成，不要求另开会话或增加并行进程。

- [ ] **准备与冻结**：记录当前94行状态、旧银行四枚SHA、UI输入指纹与owned库/run路径；一次核验后端共同入口版本，不重启共享栈、不清历史库。台账与输入变更时才使对应证据过期。
- [ ] **徽标小改动**：本仓改`demo/mobile-bank-jiuwen-java/adapter/chat-gateway/gateway.py`的`Handler.do_GET`和启动配置，新增只读runtime-info；UI仓改`src/lib/api.ts`、`src/App.tsx`、`src/components/StatusBar.tsx`。先在`test/observability/jiuwen_java_bank_chat_gateway_test.py`与UI的API/状态栏测试中写红例：正常、缺配置、失败、用户输入不能覆盖服务端身份；再实现。缺配置返回未确认而不虚构身份；如需Spring共用同端点，缺端点也只显示未确认，不改其现有业务。前后两仓静态/定向绿后各一次全量及UI build，真实页面完成FE-04。
- [ ] **A组可测批**：复用现有`test/observability/grf02_no_definition_probe.mjs`及GRF夹具/DOM工具，补正控制、数据量断言和多系统同名图；新增一份可复跑A组数据manifest/断言入口，不再分9套临时脚本。EVT-07必须由受控上游或运行钩子确实不发THINK，不能仅过滤网关输出造0；EVT-02仍要真实SSE到页面，其他字段走真实摄入与UI。遇到新的产品缺陷按ID立FAIL并整改，不以“夹具已经准备”签整行。
- [ ] **B组先红**：在`observability/backend/src/test/java/com/observability/controller/`新增`OtlpProtobufReceiverTest.java`，在`.../openjiuwen/`新增`OtlpProtobufDecoderTest.java`；先锁六入口415基线、三信号canonical/Export ACK、合法未知字段、非法wire及超限0写入。先用现有slow-body探针确认容器提前400时的可归因落点；若控制器收不到异常，需在读取/容器边界提供实测机制，不能仅写一个控制器try/catch便宣称PRO-09闭环。
- [ ] **B组实现与合批**：仅在`OtlpV1Receiver.java`、`OTLPReceiverController.java`及新增`com/observability/openjiuwen/OtlpProtobufDecoder.java`接线；必要的有界读取组件单独负责byte/时间预算，解码后进既有`NormalizedOtlpIngest`。先验证锁定官方消息依赖的版本配对及本机缓存，缺依赖如实记录，不绕成手写第二协议栈。三信号codec定向绿→默认fresh后端全量一次→owned部署→PRO与SEC-12、真实exporter直投一批。原JSON和Collector保留。
- [ ] **Q12及D组**：A证据与已知未过项冻结后，显式锁`6cdf72a6bad793b5fb077ddbce56afa112bc271d`整目录升级，遵守凭据/版权/vendor脚本门禁；不改上游源。新增`demo/mobile-bank-jiuwen-java/scenarios/bank-e2e.json`作为唯一业务场景真值，定义输入、轮次、期望事实/页面、反向断言及模型分档；两个driver只适配协议，不各写一份期望。先在确定性上游验证scenario执行和计数，再用真实模型集中跑消歧/澄清/业务/漏斗；8条不保证场景脚本一落地就全部通过。
- [ ] **E组集中窗口**：取得一次8080使用窗口，两栈读取同一场景定义，观测平台仍共用9090/8765及同一密码库；4条一次跑完，不把“单栈代理未误投”当完整双栈对照。
- [ ] **F与5个原FAIL单列源合同**：表内每个ID登记真实源字段、owner文件、可安全修改边界、正反验证和交付时间。三份禁改文件需明确交接；业务取消必须能区分“取消本次办理”与任务终态，不用SESSION_CANCELLED冒充。若bank本身没有图执行源，要先评审新增真实编排/源导出的范围，不把该开发隐藏在Q12或夹具包中。
- [ ] **整包收口**：各模块最后一处生产改动后才取正式fresh全量；所有适用原生/UI腿在最终输入上批跑，重新复算94行、保留FAIL与缺源，更新同一报告及00索引，再做独立整包审核。独立审核未执行不得写完成。

迭代调试用定向套件，签收后端命令在`observability/backend/`执行（按AGENTS默认新时间戳输出）：

```powershell
./mvnw.cmd -o test
```

UI仓已有`test`与`build`脚本，正式末次分别执行`npm test`、`npm run build`。所有E2E产物置`tmp/test/<run>/`，报告只提升必要脱敏证据。以上命令在本次方案复核中均未作为开发验收执行；实际构建、慢体实现和业务源交付仍是待完成工作。

**加速的可承诺边界**：可取消逐条启停、重复全量、重复LLM、七仓无差别重编，按A/B、Q12+D/E、F依赖三段组织连续施工；不能承诺45条一次全绿。B的慢体台账、D的真实业务信号及F的图/日志/终态源都可能暴露新增开发，须当天更新同一清单，不继续拆成无结束条件的小包。每段输出为“逐ID状态+剩余根因+输入SHA+证据位置”，不只报测试条数。

### 6.6 本次方案复核的核验记录（不作业务验收）

- 94行复算器`--expect-total 94`退出0，42 PASS/6 FAIL/45 NOT_RUN/1 SKIP；与HEAD逐行比对，94个ID、优先级及完整状态单元格均未变。
- 读取§6.2表格的“现有用例ID”列做集合对账：A9/B13/C2/D8/E4/F9，45个唯一ID，无重复/遗漏，集合恰为全部NOT_RUN。初版核验脚本误扫整行，把说明列再提及的PRO-07重复计入而报红；改为只读ID列后通过，未改分组去迁就工具。
- 六件变更文档表格列数体检退出0，真缺陷0；`git diff --check`退出0，仅有Git的LF/CRLF提示。
- 秘密扫描全六件不是零命中：既有00历史字段说明1处token-assignment匹配，HEAD原文同样命中且本轮未改。增量扫描新增行0命中，基线1/当前1；不为省事新增宽泛豁免。扫描器不支持`--help`，用源码内用法确认后按路径执行。
- 以上只证明方案文件与清单一致性；未启动服务、未跑Maven/浏览器/真实业务、未替换快照、未改生产代码、未提交或推送。表内42个PASS为既有证据，不是本轮新签。

### 6.7 用户批复、双栈操作与三文件接管基线

**用户本轮已确认**：四项建议全部同意；其他AI工具均停工，由本轮独占协调并可自行重启相关服务。这解除的是并行占用/启停许可等待，不是删库、覆盖现有代码、合成79/80证据或预签用例的授权。本轮只核实文件状态与记录批复，尚未启停服务或进行生产代码整改。

**8080窗口无需用户手工实施**。执行E组时由本轮集中处理：

1. 记录现有进程身份、端点、启动状态与配置指纹，按需有序停机；保留历史数据库与密码库。负例及合成数据走owned验收库，不运行会reset或重建恢复库的路径。
2. 只保留一套观测平台9090/8765、同一密码库与明确的Collector/机器身份配置；启动Spring银行后端8080及Jiuwen载体/网关。不是把两套观测backend/UI都各起一份。
3. 使用同一份`mobile-ai-bank-ui`代码依次指向Spring和Jiuwen；两份业务后端可以同时运行，不复制前端或场景期望。核请求的真实去向、系统归属、cards与前端字典/数字，再集中验FE-02/03/10/11。
4. 启停参考为`observability/scripts/start-observability-stack.ps1`的`-Component agent`及`scripts/observability/run-jiuwen-java-carrier-bank.ps1`。**不得直接盲跑all/Force**：前者Agent默认OTLP指4318、后者Collector默认19318，须按本轮实际Collector及token来源对齐；两者默认值本身不是同一条已验证管线。脚本启动成功不代业务/平台对账。
5. 本窗口统一留证，按PID/path/start time回收本轮进程并恢复需要保留的服务状态；停机重启无需再逐次向用户索要窗口。若涉及删除数据或扩大业务功能仍另行确认。

**三份原禁改文件**位于`D:/GitHub/agent-solution/`的同一目录：

```text
common/agent-runtime-ext-java/agent-service-adapters/agent-service-adapters-agentcore-ext/src/main/java/com/openjiuwen/service/adapters/agentcore/ext/middleware/otel/
```

| 文件 | 相关职责 | 本轮核验的现有工作树SHA-256 |
|---|---|---|
| OtelJiuwenCoreAgentHandler.java | Agent请求观察生命周期，以及本轮需核验的终态/Trace关联入口 | 658071c4f95b6b8e7fb3f80834f54cd36c74e4848597d28a201e954a4c51e21e |
| OtelRailBinding.java | 请求Rail绑定/解绑及所属链Trace关联 | 05ff21df8550ce6e1d4ac0c2e4aa941c68a692f4355850b9468274ba74ebcbfc |
| SessionFilteredAgentRail.java | 按请求/会话筛选回调并桥接所属上下文 | 104cb864299ceece947f95df304cca4f3c19ac8828d10dfb6a971dfe427e453f |

接管时HEAD为`ef72956c6628a2deeec035b5c9bcfa375b5f85a6`，三文件均有未提交差异，合计240新增/28删除；邻近自动配置、egress、session及logs目录也有现存修改，不能把三文件机械抽出就称完整闭包。用户无需搬文件或自行整理补丁，本轮以现有工作区为交接对象：保留全部已有修改，先冻结diff/哈希及关联测试清单，再定位哪些修复已存在、哪些仍缺，增量补齐后构建新的可追溯闭包。现有银行ef72956c6干净制品及其证据先保留；新闭包验证前不宣称已替代旧基线。

后续不再把“等待另一AI交接”当作阻塞；依旧需要源码/依赖配对、定向与fresh回归、原生链路证据。四项批复与服务独占不自动消除EVT-11/SCT-04/05/06/11的真实缺陷，也不把可靠终态与业务取消混为一谈。

### 6.8 开工执行记录（持续回写）

**1018 09时最新执行与接续**：用户已选兼容提交优先，c2b完整三子树/VENDOR切换成功，130源/82版权/二次SHA/七仓守恒。源1文件+4边界测试先2F2E后绿，owned新源含格式门clean install91/17 XML；原bank42/1F保留，测试补正只在owned副本后44/11 XML及11模块绿。3旧+1新指纹与成品选择守门已经落地，预检24/PowerShell15均通过；新balance18601直连实际五门通过。原手机UI新增真实负例抓GW结构化error假COMPLETE，17组先红后绿与真实错误页已补。所有新测试进程已回收，旧服务未停、历史仅新增真实观测。正式累计62/5/26/1，不作新闭包全量签收，见报告§9/P149–153。

**接下来的可施工排序**：先将本轮真实403负例用于F可靠终态治理，旧桥`SessionEventStreamObserver.onNext`仅识别外层TYPE_ERROR，未识别data内answer.result_type=error，正常onComplete落COMPLETED与实际Replay相符。修复落点是源`SessionEventProjection`的结构化标记识别及`SessionEventStreamObserver`，须保留delegate取消仲裁、单终态和重投幂等；Map/JSON字符串/先delta后error/错误后重复/正常同文案都要RED→GREEN。不能改平台GET派生状态或重写该历史事件；集成现有OTel WIP须新的完整桥接闭包、全套来源回归与同类原生负例再对账，不把3旧+1新BOM悄换成80号制品。这个F包不依赖模型成功配额，可先推进。

模型两路直连已确认HTTP403/insufficient_quota，异步请求用户恢复配额或更新本机env.sh。配额恢复后一次集中复跑新闭包原生余额成功/多候选/多轮/阶段①及页面；共享场景工程和8080双栈仍按原计划接续，不重复已冻结的backend1333/前端995，除非实际输入再变。EVT-09状态分层裁决仍待；原生图缺源、业务取消合同、SCT工具C5、日志/采样及独立审核仍留各自闸门，未删案/预签。

1018用户已选Q12兼容提交优先：先核最后API切换前c2b801fac完整源、三demo快照与旧Core/Runtime配对，不直接升级全栈。按79 P-149把三个FastIntent边界缺陷在源开发仓同一文件TDD修，原OTel WIP及旧制品不动；UTF16错误断言独立测试覆盖件只应用owned构建副本，原版唯一失败保留，不伪称原上游原样全绿。兼容全套构建/输入与新jar SHA冻结后再换正式快照和真机；原94仍62/5/26/1，不预签。

**1018本轮最新结点**：SEC-12已补签，94复算62/5/26/1。新owned20261018-080004-70d34e0e合批5/5、runner实际exit0；SDK原生protobuf/gzip、JSON、事件三路姓名/订单与四类PII均经真实SQL/登录查询，停机副本只读及源SHA守恒，精选3件零命中。不改backend661或前端输入，复用原fresh1333/995/build。下面“姓名仍缺/61”仅该步骤前快照。

**Q12候选配对进一步裁决**：799ca8971的intent单模块84/84绿，新jar只装独立库后完整bank仍42例3F1E，不能报已找可用闭包。79 P-148分清3项源边界缺陷与1项错误UTF-16精确长度断言；与6cdf新API不兼容分别治理。已询问版本路线，未改源fork/正式VENDOR或跳过失败，后续应在选定闭包先红后绿修3项、修正测试的有界完整字符判据，再完整构建/阶段①/场景与双栈批跑。全栈升级也不能假定自动解决这4项。独立整包审核仍在最终阶段，不把当前工具自审当其替代。

**1018 Q12后续事实（79 P-144至P-147）**：完整291文件备份后，首次snapshot被旧mock工作目录占用而中断；恢复全部文件并核SHA后，只正常重启已核身份的18099 mock到owned目录，未触碰被策略拒绝的20196网关。重试6cdf72a6b整目录成功，130源文件/82版权命中、二次导出相等、七仓状态守恒，VENDOR已更新；旧171构建输出在备份可恢复。扫描器长路径2RED后15GREEN，候选重新扫130，替代下文126历史数；启动工具11项守门核SHA换包、显式快照报告与完整源清单、mock owned cwd。

**真实阻点**：6cdf新版示例配旧银行四枚制品，package42例3F1E；同6cdf新版intent配旧Core新API编译失败。旧四枚前后SHA守恒、未向旧仓install；独立依赖副本探针不合并80/WIP。已询问完整兼容提交或全新版闭包路线。Git定位多候选引入799ca8971，完整临时导出扫描130过；同commit intent独立package84/84、BUILD SUCCESS，尚需与整套示例配对，未替换正式快照。SEC-12外部官方SDK/JSON/事件姓名三路已在owned合批5/5通过，待精选与正式逐案回写；正式数先保持61/5/27/1。

**1018本包完成**：详1018施工报告§7及94行复算61/5/27/1，19新PASS。FE-04原手机UI3/3；A组完成SEC-10/FE-05/GRF-02/04/08/EVT-02共6条，最终owned批次20261018-040939-8ca0b874浏览器4/4（23.7s）、runner exit0，另原手机零回复2/2。归属producer目视裁剪已P-142先红后绿、完整995/build、真实td边界/scrollWidth与最终截图核可见；原API/DOM全绿旧图不冒充修复后证据。停机后源进程已退、SHA相同H2副本只读验5 Trace/双系统各3无定义节点/20会话/同sid两身份，源库SHA守恒、未删残留锁。PRO01～12全签：默认新target-20261017-195709，1333/235 XML、0F0E0skip、11:47、实际exit0，67协议含16原生；661输入SHA核未晚于fresh开始。SEC-12只缺真实三路姓名不误掩（P-143），保留NOT_RUN，不以共享策略单元替代。两次完整失败与所有RED留档，229与80不变，独立整包审核仍待。

**下一合批与节省重启**：A余3与SEC-12控制合入下一owned验收窗口；姓名可用官方SDK小型发送器加JSON/SessionEvent，不需要仅为增加canary内容去改backend测试常量和再跑一轮13分钟全量。Q12先冻结本包A证据再整目录替换；candidate 6cdf72a6b已预扫描126文件，14条精确豁免覆盖19个已审非秘密代码/演示形态。source三份WIP SHA与§6.7交接基线一致；不能因此视为已装入银行闭包。Q12整目录版本、共享场景、8080双栈、原5FAIL来源治理及最终独立审核继续推进。

**1018 03:20自动接续**：上轮默认fresh已自然结束exit1，235 XML/1330例/8F/0E/0SKIP，未签PRO-12。8项为4个MockMvc传输环境、2个固定样本时钟、1个历史读侧夹具与新写前治理冲突、1个真实idle关闭竞争（79 P-138）。修正后先串行定向再默认fresh；新增六别名非空落库与双系统同Trace/Span ID两编码等价守门，不能以空ACK充数。中间定向又抓到STALE负例仍用实际日期，保留失败并统一固定时钟。主仓dev-jiuwen、历史库及外部WIP未动；正式94仍42/6/45/1，A9/Q12/双栈/来源治理和最终审核继续未完成。

**接续合批推进**：定向55例54P/1F，唯一剩余为同一测试类的STALE造数时钟漏改；修正后启动第二轮默认fresh（backend-fresh-resume2.log，target-20261017-192848），不并行起第二个Maven。等待期间补A组owned runner模式BankClosure、准备脚本与四个浏览器测试（涵盖SEC-10/GRF-02/04/08/FE-05），仅独立新库/端口。FE-05新增实际范围回显RED16例1F后最小实现，定向26/26通过，平台前端全量在跑；正式仍未签。该模式不属于原生业务、不能签GRF原生来源或receipt；EVT余项单独保留真实前提。

1018接续现行：FE-04 owned页面已补第三项原POST形状反向，3/3且无业务/埋点写共享库；UI全量126/build与网关HTTP5方法已通过。B组真实主链8/8后再补严格正反边界，59例合批3F，不能签整组：结构值默认省略的比较需按既定proto3语义归一；实际慢体reader未释放及2000正控制误408是产品问题。线程栈证明Future.cancel不够，依79 P-137改Servlet AsyncContext+ReadListener，仍8活动/8排队、idle10s/总30s。共同DTO/事件属性丢失及新事件safe_projection明文已在本包整改，尚待最终联合与默认fresh。所有历史RED保留；正式94仍42/6/45/1，不把单测数量当正式PASS。A/Q12/双栈/F尚未完成，8080无需用户另行操作或交接文件。

本轮目录`tmp/test/jiuwen-bank-closure-20261017150503/`，主仓起点f556371、dev-jiuwen。基线UI113/113、网关16组/HTTP5组；UI现存track两文件与solution OTel目录WIP的diff已冻结。施工日志在本轮progress.md，不写任何凭据。

- FE-04：网关HTTP新增5方法先红后绿；UI新增13例先红，全量因字号10px再红，修至13px后16文件126/126及build通过；owned真实同份手机UI2/2，正向服务端元数据及只读徽标、控制503后未确认且聊天输入可用，截图已目视。该UI-only探针阻断埋点写共享库，不代SCT/指标/业务整案；正式FE-04暂不预签。
- 重启旧18300进程的命令被执行环境策略拒绝，未执行、不绕过。采用本轮新18302/5174子进程验收并在结束回收；共享9090/8765、原载体和历史库不变。部署旧入口仍是后续工作。
- B组：默认fresh HTTP RED8例7F（六别名415）；decoder类缺失RED后实现官方消息投影和两路由接线，固定目录迭代GREEN15/15（不当正式签收）。原生4xx/5xx Status、gzip、body上限与超时继续TDD，尚不签PRO。
- 新协议细化见79 P-131：官方proto1.5.0-alpha、google common2.70.0/runtime4.33.2，none/gzip、压缩前后8MiB、有界读取8worker/8排队、总30s含排队、容器idle10s不放宽；真实HTTP证明后才签慢体。
- 正式94行仍42 PASS/6 FAIL/45 NOT_RUN/1 SKIP；未验项无预增签。阶段③尚在施工，未声称已有共享部署、native exporter全链或独立审核。
