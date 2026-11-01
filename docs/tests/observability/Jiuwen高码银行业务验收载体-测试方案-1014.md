# Jiuwen 高码银行业务验收载体 · 测试方案（2026-10-14）

1019合同确认后：用户确认五案消费合同及完整源锁，只准补模块/RED-GREEN计划。验签失败/旧响应缺扩展业务投影WAITING_SOURCE，不因此改根失败、不新增UNKNOWN；成功投影须真实注册query_balance原始COMPLETED、TOOL_STATUS/DEMO同显，矛盾/缺值/未注册不成功。拒办子判据本期不改、分类缺源继续挂账；施工及功能测试均未执行，94仍77/3/13/1。下方送审说明保留为前节点。

1019五案消费现行：SCT-03/04/05/06、EVT-06的合同及配套检查已独立出稿，见[五案业务结果消费测试设计](Jiuwen-五案业务结果消费-测试设计与用例-1019.md)。下段“五条尚未闭合”是前节点；新稿仍待审阅/实施，不代表已执行。真实拒办及分类指标缺源明示挂账，原失败/未跑状态不变；94仍77/3/13/1。一次原生窗口可复用成功/失败/确认/取消证据，但每案逐门签，不以组件绿或D6代真拒办。

1019源锁后现行：Core完整选定930308d7bb/原0.1.16，Runtime5839b98/solution7de1c14不变；旧f9fc268不再作为施工输入。详源锁报告及CR/WF测试件；未运行精确组合构建，94仍77/3/13/1。余16案全表见同日补充计划，五条消费合同尚未闭合；不能把Core保留组件绿代替业务码/Span/Replay或跨A2A验收。

1019统一复审补正：Core f9fc268与固定银行ConfirmationRail存在源码API阻断，先处理输入兼容选择再施工。具体证据、12项文档补正和原16条覆盖以《Jiuwen-Core与Workflow方案统一审核-1019》及CR/WF测试设计为准；三FAIL不因Core保留方案通过而改签。GRF-07压力腿须新namespace先OTLP、禁止API预灌掩盖、owned平台重启后受权全文回读；业务图和其他四案仍按自身原生证据。原94状态不变。

1019设计补充：Core接口签名、独立闭包、Workflow详设和CR/WF测试设计均已获用户批准；施工计划待审，尚未实施。测试方法/负控制以《Jiuwen-Core结果与Workflow模式-测试设计及用例-1019》为本批补充，CR/WF均未执行、不进94/26，SCT三FAIL与五图案NOT_RUN保持。G-07已批准同一构建器真实执行并标记`EXECUTABLE_BOUNDARY_FIXTURE`的大定义边界profile仅用于GRF-07尺寸压力腿；原手机UI、真实模型和该受控边界样本不得互相代签。

**1019现行执行覆盖**：用户已授权D14与剩余19案实施，详细方法及后续依赖见本批实施计划和报告；D14真实初始化五反例后16定向、1382全量及52表副本守恒通过。EVT-05/07/09补签，94实测77/3/13/1；EVT09最终fresh1386/241XML、前端1007/build、三种声明三次新owned库两系统各10会话/Trace实际API及页面比较status/reason通过，无LLM或共享写。26仍独立1/25；Core结果与原生图详细设计已批准，但实施计划待审，本轮不施工；以下历史暂停不覆盖已授权本地工作，也不授权未确认的新Core闭包。

P-161现行：方向已确认、补正合同及接口草案审阅，**现在不开工**。增量方案见同目录`Jiuwen-P161通用等待轮-测试方案-1018.md`及原26子用例，全部NOT_RUN不入94。C02/05补外部输入负控制、实际ExtHandler/动态入口、叶子不建Outbox；C10/11取消仅复用原1.0 SESSION_CANCELLED及TYPE_CANCEL，1.1不扩取消；C17/18断言UNKNOWN sessions零新增并守卫重启；C19精确64hex/规范化相异409。等待原因显式WAITING_USER；SCT-02签轮数/等待/摘要/同会话回放，FE-06像素和SCT-08思考独立。只从干净已提交树及新独立缓存/制品构建的前置不代表已执行。正式73/3/17/1、三FAIL SCT-04/05/06不变。

**1018末次现行（覆盖下方阶段快照）**：银行94=73 PASS/3 FAIL/17 NOT_RUN/1 SKIP，本批累计关闭11案；CAR-13最终最小环境档A原Java/原手机UI/平台11项对账通过，与真实qwen3.7-flash档B分别冻结，不互代模型效果。P-165/166尾注去重、fixture环境与失败回收三项局部意见已独立复核关闭；UI最终135/18文件、build2.21s，源561/82 XML及五跳过范围保持。39精选零命中。CAR-11完整升级、EVT-05、P-161及整包独立审核仍未完成；下方72/134/133及“末次A待验”等只对应此前节点，保库和79/80/229分账不变。详本批修复报告。

P-164/CAR-13补测：测试档A无真实env仍可启动、B缺env拒绝；非法模式/非有效回环端口拒绝，A不接受真实模型名。fixture先红后绿核未知模型/路径/写工具拒绝、调用真实只读工具前无余额、工具返回值原样用于结论、JSON/SSE、同会话重复及并发隔离。原Java进程和原手机UI实际跑档A余额、平台Replay/Trace/日志对账；档B引用自身已冻结真实调用，不改标签。只证明注入链路，EVT-07和真实模型效果不代签。

**1018末次执行**：94=72/3/18/1；P-163源fresh561/82 XML/0F0E5skip、closure-l2真实采样0三轮/页面及采样1原UI/平台11/11完成；UI最终133/build及真实双候选点选完成。EVT-13 owned6/6、52 WAITING全集、RUN-004正控制、恢复GET均完成。下文“最终fresh/原生待验”仅历史，不扩大成CAR-11/EVT-05/P-161或整包通过。测试输入和精选指纹见本批修复报告及evidence/jiuwen-bank-repair-1018/verification-summary.json。

1018 P-163补正：采样传播必须保留sampled及random两位，保留位清零；00/01/02/03分别核当前及stash，ff控制输出03。SDK上下文预期取实际flags，不能把固定01当兼容判据。最终fresh和新闭包真实零采样三轮/页面再验，旧559闭包证据保持原标识。

1018新缺口P-161（待批准）：真实双候选两输入续接完成，但可靠Replay只1轮；原SCT-02三轮判据不变、不签。拟新增通用TURN_WAITING_USER与服务端外部输入边界身份后，RED覆盖外部输入/内部重入差分、错误取消竞争、采样0、Outbox重启、乱序幂等与ACL，再重跑真实多轮和30轮唯一终态。未经合同批准不借图事件/网关双写绕开。

1018续包P-160补测：真实换卡双候选HTTP已返回DISAMBIGUATION、两个原intentId及server option；UI追问却忽略cards。按既定服务器卡优先合同，新增空正文/有前文各一例（只能渲染一张服务器卡）、无cards候选回退及旧开放追问四项；完整UI回归/build，最后原UI真实候选显示并点选续接、平台同会话终态核对。HTTP成功不得代签页面。

## 1018续包联合验证补充

现存未通过集按94行实际62/5/26/1核验，不按口述23/3撤案。源适配模块的显式错误终态、query可信请求上下文、相对classpath、日志真实开关与委托同偏移属于本包修复范围，先红后绿后集中原生验证。日志按实际API参数sessionId查询，sessionKeyword旧描述依79 P-86及本批补正；保留异会话0行负控制。

原手机UI成功/真实模型失败各验UI、可靠Replay、Trace业务子span、turnTraceId与日志；每条事实都保留systemKey和producer。30轮入口EVT-11必须同时核真实输入、唯一终态、SQL事实、Replay，Span通道独立观察；cascade.turn_index缺源不得伪装为0业务轮或用chain根数回填事实。

零采样必须入口和叶子共同配置0；新增真实SDK当前Span与异步stash两路traceparent flags=00回归，并保留既有01正控制。出现下游残留Trace先保留FAIL，再检查传播标志，不将新建真实根Span或SDK有效但未采样的上下文混为伪造ID。EVT-14/SCT-11须至少3个真实轮次与平台0 Trace、3 Replay逐项对照。

前端以唯一bank-e2e.json同时驱动Spring8080与Jiuwen两入口；FE-02/03只签真实代理去向与实际202，Spring业务fallback须单独披露，不改判为余额业务成功。FE-09签唯一manifest和真实消费；FE-10以原生产入口getIntentMeta核11项字典和两类上游未知ID保留原文。原生图、C5工具失败、业务取消不由这些切片代签。

**1018兼容线现行（报告§9、79 P-149至P-153）**：正式源整体换c2b801fac，130源/82版权/二次SHA与七仓守恒；owned源91/17 XML、明确测试判据补正后的bank44/11 XML、11模块构建绿，原上游42/1F保留，原生黑盒profile仍未跑。新指纹/成品守门与真实运行前置通过。结构化错误冒COMPLETE已先红后绿并原手机UI错误腿补证；模型两路均403 insufficient_quota，成功业务未过；Replay completed/Trace ERROR反例待F源治理。累计94=62/5/26/1，不代表c2b62案全部复验，229/80不变。下方版本待选/6cdf现行等均为历史。

> **1018当前执行状态**：94复算61 PASS/5 FAIL/27 NOT_RUN/1 SKIP，新签19行（FE-04、A6、PRO12），见1018施工报告§7及79 P-130～P-143。默认fresh1333/235 XML、协议67/原生16、661输入冻结，平台995/build，最终owned4/4及归属几何/停机SQL完整通过。SEC-12姓名仅共享策略单元覆盖，三路真实正控制仍缺，保持NOT_RUN；不降低三通道判据。旧“42/6/45/1、仍只出方案/接收器未实现”均为改造前历史，本包不签银行全案/229/80或独立审核。

> **本轮用户批复（2026-10-17）**：FE-04网关元数据到只读徽标、FE-05在现有观测台验归属、GRF-02补足隔离夹具、SEC-12保留三通道四项均已同意。其他AI已停工，本轮可自行启停相关服务（含8080）；原三文件的并行占用等待改为本轮保留WIP并核验接续，不视为修复已经入制品。具体操作和交接基线见剩余收口计划§6.7；历史“待裁定/等窗口/等另一AI”的协调结论不再生效，技术与验收门仍保留。此次仅记录批复，未新增PASS。

> **2026-10-17末轮现行依据**：79 §14.3、本件§12.2及剩余收口计划§6。94条实测42 PASS/6 FAIL/45 NOT_RUN/1 SKIP，待处理51条（不是45条）。银行与80号DeepAgent分开签收；本次只修订方案、协议判据和执行排序，不新跑业务或预签状态。旧27/5/61/1与§12.1的等待结论属于历史快照，已完成的FE-06及GRF-03/06/09不再作为开工前置。

| 项 | 值 |
|---|---|
| 文档类型 | 测试方案（`docs/tests/observability/`），设计阶段产物 |
| 版本 | v1.3 / 2026-10-17：末轮四项建议、协议补正与45条批量施工，详§12.2；v1.2及§12.1保留为历史 |
| 历史版本 | v1.1 / 2026-10-14（施工回写：§8 五条 BL 全部解除并给实测出处，§9 G-1～G-5 与 G-7 逐条闭合，用例基数 86 → 90；该数字为当时快照） |
| 被测设计 | `docs/specs/observability/design/79-Jiuwen高码银行业务验收载体-开发详细设计-1014.md` v1.4及§14.1执行复核；原v1.3指针为较早施工快照 |
| 计划依据 | `docs/plans/jiuwen高码验收载体与前端复刻-分阶段计划-1012.md`（§9 进度台账为唯一进度真相；场景行集只引用详设 §10，不另立） |
| 用例清单 | 同目录 `Jiuwen高码银行业务验收载体-测试用例-1014.md`，实测94条/7组：CAR 16、SEC 16、EVT 14、GRF 10、SCT 15、PRO 12、FE 11；P0 61/P1 31/P2 2；PASS 42/FAIL 6/NOT_RUN 45/SKIP 1/BLOCKED 0 |
| 历史清单（已由上一行取代） | v1.1当时90条/7组：CAR 13、SEC 16、EVT 14、GRF 10、SCT 14、PRO 12、FE 11；P0 58/P1 30/P2 2；PASS 17/NOT_RUN 72/SKIP 1/BLOCKED 0 |
| 口径入口 | `00-现行口径与作废条款索引-0922.md` §3 十四条不变式、§5 编号规则。本批**同批更新了 `00`**（§1 载体权威行、§5 登记行的目录与版本指针、§6 变更记录行）——理由：详设 §3.2-1 的清洗判据落点由"人翻 diff"变为"扫描器 12 条规则 + 豁免台账 + 快照脚本退出码"，属判据与落点变化，按 `AGENTS.md` §4 必须同批改索引。**并行会话事实**：`00`、`56`、`60`、`72` 与 `测试方案/用例-0927` 同批有他方未提交改动，暂存只按本批自己列出的路径，不代签 |
| 状态 | 1017末轮方案复核完成，42 PASS/6 FAIL/45 NOT_RUN/1 SKIP；先夹具与FE-04，再协议组，同步备好Q12和场景；真实图/终态缺源另门。完整阶段门未通过，本轮不施工、不新增签收 |
| 历史状态（1014，已由§12.1及上一行取代） | **阶段① 分层实跑**：静态、工具与构建类 **20 条**判 PASS（带证据路径）；业务链路腿已跑通（选卡中断→续接→200 元模拟，11.4s/19.1s，证据 `tmp/test/jiuwen-carrier-run/20261014-030506/`）；**BL-7 与 BL-8 均已解除（BL-8 见同节：会话事件桥原先只接在装饰器路径，入口那条路不出会话事件；现已接上且 trace_id 与 trace 对成同一条，真机复验）**——真因是 bank demo 的 fat jar 不含我方 ext（依赖缺失，非装饰器、非 Collector），改"炸开 + 显式类路径"启动并登记 `obs_system`+producer 后，`balance-agent` 单进程平台对账 **4/4 PASS**（trace 1 行、session 1 行、systemKey 逐行等于 `mobile-bank-jiuwen-java`、业务 span 名 `chain.BalanceAgent`/`llm.qwen3.8-27b`/`tool.query_balance`，证据 `tmp/test/otel-sink/recon-123732.json`）。**但只到"单服务闭环"这一层**：入口路由与 transfer 场景未起，故 EVT/GRF 全组与 SCT 多数行仍维持 `NOT_RUN`，未跑项一律写 `NOT_RUN` 加原因，不得空缺、不得"未覆盖即通过"、**不得把"端口在听"或"HTTP 200"写成验收通过** |

---

## 1. 被测范围与不测范围

**被测**（判据全部来自详设对应章节）：

| 面 | 来源 | 用例组 |
|---|---|---|
| `demo/mobile-bank-jiuwen-java/` 目录形状与 vendor 快照治理（四元组、只读 `upstream/`、版本配对两字段、产物不入库、零 fork） | 详设 §2、§3 | CAR |
| 凭据与 IP 清洗门禁、`system_key` 登记与授权、`UNKNOWN` 不回退猜、越权 403 与同形 404 | 详设 §3.2、§8 | SEC |
| `QueryChunk` 到前端 7 类事件（CHUNK、COMPLETE、INTERRUPTED、DISAMBIGUATION、ERROR、THINK，外加 cards 直发）的适配层与 `NOT_IMPLEMENTED` 口径 | 详设 §4 | EVT |
| 图定义导出与"无定义不画路径" | 详设 §5、`77` v1.3 | GRF |
| 场景矩阵 14 行逐行判据 | 计划 §6、详设 §10 | SCT |
| OTLP protobuf 原生接收与 json 双编码等价 | 详设 §7 | PRO |
| 前端单份复用、只读 `system_key` 徽标、`cards` 直发、`traceId` 不入契约 | 详设 §6 | FE |

**不测**（明确划出，防止顺手扩大）：Spring AI 业务链路整体移植（详设 §1 非目标，60 至 120 人日，解除条件见 §9-G-6）；真实资金交易；观测平台查询语义与授权口径本身的改造（本件只验证**新载体在该口径下的表现**）；上游七仓代码修改与提 MR；RAG 检索链路（SCT-07 记 `SKIP`）；性能与容量 SLO；低码 `agent-studio` 模板（详设 §13-P-07 实测 3 节点 2 边、无工具无分支，不作场景源）。

## 2. 不变式覆盖矩阵（写代码与写用例都按这个断言）

| 不变式 | 本件的落点 | 覆盖用例组 | 是否有专门反例 |
|---|---|---|---|
| **I-4 缺数不伪装、不猜会话身份** | 适配层不可得字段填 `NOT_IMPLEMENTED`；`WAITING_*` 不计成功；采样等于 0 时 Trace 空而会话在 | EVT-02、EVT-07、EVT-09、EVT-13、EVT-14、GRF-09、SCT-07、SCT-11、FE-05 | 有：EVT-09（预灌不少于 20 条缺数字段事件）、EVT-14（采样 0） |
| **I-7 调试态不计生产** | 载体分两档证据：档 A 为测试态注入确定性模型（`fast-` demo、不需密钥），档 B 为真实模型；两档不得互代。上游带运行模式标记时必须按模式分档，低码侧沿用 `mode` 闸门 | CAR-13（主落点）、CAR-10（构建档）、SCT-01 至 SCT-14 每行的档标注 | 有：CAR-13 断言"注入态被写成生产形态"即 FAIL |
| **I-14 空 `systemKey` 二分口径** | 列表与聚合的空值等于授权全集且逐行带 `system_key`、回显 `applied_systems`；详情与深链走对象级授权，越权与不存在同形 404；服务端无默认系统兜底 | SEC-04、SEC-05、SEC-06、SEC-07、SEC-08、FE-05、GRF-08、SCT-10 | 有：SEC-06（撤权差分 0 行泄漏，带正控制）、SEC-05（同形 404） |
| **一个边界一个 owner** | 适配层只改事件形状不产 span；LLM 与工具的 span 归 tracerotel；会话事实归 session events 通道；指标只允许一个 owner 入库；protobuf 与 json 共用同一份解析后模型 | EVT-10、EVT-11、EVT-12、GRF-02、PRO-05 | 有：EVT-10（适配层 span 增量恒 0）、PRO-05（第二套解析 grep 命中 0） |
| I-1 不猜系统 | 未登记 producer 落 `UNKNOWN` 并进台账，不回退按前缀猜 | SEC-03 | 有 |
| I-2 不静默丢弃 | 解码失败、超限、越权都要落可查台账 | SEC-03、PRO-06、PRO-07、PRO-08 | 有 |
| I-6 指纹防双计 | 双编码不得产生两行并存 | PRO-04 | 有 |
| I-10 默认拒绝且可归因 | 越权 403 带 actor、被拒路径、服务端 request_id | SEC-04、SEC-05 | 有 |

## 3. 分层与每层的证明力边界

| 层 | 手法 | 能证明什么 | **证不出什么（边界）** |
|---|---|---|---|
| L0 静态与构建 | 目录与 SHA 清单、`git check-ignore`、pom 字段、版权头计数 | 载体形状、零 fork、快照只读、产物不入库、版本配对可追 | 证不出任何运行期行为；CAR 全绿不等于矩阵任何一行被覆盖 |
| L1 组件 | 适配层与解码器的离线测试、导出结构校验、UI 组件级测试 | 事件形状映射正确、定义四要素齐、cards 优先于文本解析 | **不抵 E2E**：组件级看不到真实 SSE 时序、真实 span 归属与真实授权链路（历史教训：组件级 7 条全绿曾掩盖 `TraceListVO` 缺 `systemKey` 的真实缺陷） |
| L2 接口 | 真实 HTTP：OTLP 双入口投递、查询 API、会话事件、越权与 404 | 落库、归属、授权二分、台账、双编码等价 | 证不出用户在页面上看到什么；空结果可能是空页而非"确实没有"，必须先过 §5 正控制 |
| L3 端到端 | 载体真实跑一轮：请求到平台到查询 | 链路形态与矩阵行是否成立、并发不串链、续投恢复 | 证不出渲染；浏览器腿仍要 L4 |
| L4 浏览器 | Playwright 或手工 Chromium：回放、Trace 树与图、日志、总览、徽标、卡片 | 最终可见性、只读徽标、`NOT_IMPLEMENTED` 徽标真的显示出来 | 单机 Chromium 不代生产容量与真客户 Collector；L4 红不因 L1 或 L2 绿而豁免 |

> **硬规矩**：签收必须到 L3 或 L4。**组件级与接口级绿灯不抵 E2E**（本仓 `AGENTS.md` 与既有教训一致）；矩阵第 9 行（并发多会话）踩到 OJD-52 时如实记 FAIL 或 BLOCKED，不得用低层绿灯抵。

## 4. 判据分类（每条用例的「判据类别」列取其一或其二）

- **正向**：期望存在的字段、事件、行数、结构确实存在且值来自真实来源（例：CAR-10 的 fat jar 数量、EVT-01 的逐块顺序）。
- **反向断言**：期望**不**发生的事，且必须给可数的 0（例：CAR-03 的 `upstream/` diff 为空、EVT-10 的适配层 span 增量恒 0、PRO-05 的第二套解析命中 0、SEC-04 不得回退全集）。
- **差分断言**：两个集合或两次快照逐项相减必须为 0 或全等（例：SEC-06 撤权后他系统行数、SEC-10 既有登记行守恒、PRO-02 双编码落库全等、EVT-11 两通道互抄为 0）。
- **缺数不伪装**：不可得的字段只能以 `NOT_IMPLEMENTED`、`WAITING_*`、"无图定义"呈现，渲染成 0、空串、"正常无数据"、由顺序反推的路径，一律 FAIL（例：EVT-09、EVT-13、EVT-14、GRF-02、GRF-09）。

凡"逐行都有某字段"这类断言，一律归入差分或缺数不伪装，并按 §5 先灌数再判。

## 5. 数据准备（先灌真实形态数据，禁止空页空转）

| 项 | 最低量（用例前置里逐条写死） | 用到的用例 |
|---|---|---|
| 每系统会话数 | 不少于 10 | SEC-04 至 SEC-08、SCT-10、FE-05、GRF-08 |
| 每系统轮次 | 不少于 30 | SEC-03、EVT-11、SCT-02 |
| 每系统 span | 不少于 50 | SEC-03、EVT-10、PRO-02 |
| 跨两系统同名 `session_id` | 每侧不少于 5 | SCT-10、SEC-11 |
| 含不可得字段的事件 | 不少于 20（两系统各不少于 10） | EVT-09 |
| 无定义的 GRAPH_NODE | 合计不少于 5，两系统各不少于 3 | GRF-02 |
| 双编码逻辑 payload 夹具 | traces、logs、metrics 各 1 组（同逻辑两份序列化） | PRO-02、PRO-03、PRO-04：**2026-10-16 已入库** `test/observability/fixtures/otlp-dual/`（`input/*.otlp.json` 三份、`*.otlp.pb` 三份、`bad-*.bin` 三份、`MANIFEST.json`），由 `test/observability/otlp_dual_encoding_probe.py` 复跑可重生成（protobuf 两次实跑 sha256 相同）；PRO-06、PRO-07 的坏报文夹具同批就位 |
| 4 类 PII canary | 每条走 OTLP json、OTLP protobuf、会话事件三路各 1 次 | SEC-12 |

**正控制先行**：任何"逐行 0 命中"或"行数恒 0"的断言，跑反例之前必须先证明灌数生效——用授权全集身份统计，命中行数不少于灌入量的 90%。正控制不过 ⇒ 判"前置不足"，该条**不得记 PASS，也不得记 FAIL**（记 `NOT_RUN` 并补数据）。这条专门防历史教训：空页让"逐行都有 system_key"断言空转，组件级全绿掩盖了真实缺陷。

## 6. 环境与依赖

| 组件 | 要求 | 备注 |
|---|---|---|
| 载体 | `demo/mobile-bank-jiuwen-java/`，`upstream/` 取 `agent-solution@common 68fcb1c31` 快照 | 首选 `fast-intent-versatile-routing-demo`（36 文件、单 jar :8088、测试态注入确定性模型、不需密钥）；次选 `bank-intent-acceptance-demo`（73 文件、6 服务、18200 至 18204，需 tool-call 模型） |
| 上游克隆 | `D:\GitHub\` 下七仓加 `D:\GitHub\upstream-worktrees\` | 不重新 clone、不在原工作树 checkout（详设 §3.2-5）；该 worktree 目录被并行会话共用，不清别人目录 |
| Java 线 | 交付线 runtime 0.1.3、core 0.1.16、branch 930；JDK17 | 上游 0.1.4 与 core 0.1.17 线仍有 1 加 9 处编译错误未修（详设 §13-P-06），本批不切 |
| 平台 | 观测后端 9090、H2（MySQL 模式）权威库、Collector json 出口（阶段① 与②）、protobuf 原生接收（阶段③） | 阶段① 不阻塞在 protobuf 上（计划 §1 任务 3） |
| 登记 | `obs_system` 新增 `mobile-bank-jiuwen-java` 与 `obs_system_producer` 按真实 `service.name` 登记；producer 不复用 `java-jiuwen-e2e` | 既有登记参考 `test/observability/fixtures/java-demo-systems.sql` 与 `b1-scope-systems.sql` 的幂等写法 |
| 前端 | `D:\GitHub\mobile-ai-bank-ui`（独立仓，路径带 `src/` 前缀） | 复用既有 `test/e2e_v2/` 与 `test/observability/fixtures/mobile-ui-fixtures.mjs` 的入口 |
| 模型端点 | 公网 MaaS，**仅用于链路形态验收**；语料一律夹具或合成，禁真实客户数据 | 真凭据只放 gitignore 的 `tmp/`（权限 600），文档与入库文件一律掩码 |
| 可复跑资产 | 扫描 `test/observability/secret_scan.py`；多租户越权范式 `test/observability/b1_multi_tenant_verification.py`；五状态账本 `test/observability/acceptance_ledger.py` | 新脚本入 `test/observability/`（要入库、能重跑），当次产物入 `tmp/test/`（gitignore） |

## 7. 通过门禁（什么状态才算可签收）

| 门 | 条件（全部满足才签） |
|---|---|
| **阶段① 载体点亮** | CAR 组无 FAIL；SEC-01 扫描退出码 0（提交前硬门禁，含 SEC-13 至 SEC-16 四条工具判据）；SEC-03、SEC-04、SEC-05、SEC-06、SEC-07、SEC-10 全 PASS；SCT 组按详设 §10 的阶段① 行集（第 2/3/4/5/6/10 行 + 第 9 行登记 + 第 13 行原料）全 PASS；第 9 行对 OJD-52 的结论如实登记（FAIL 或 BLOCKED 均允许签收为"已如实记录"，但**不得记 PASS 掩盖**）。**2026-10-14 更新**：BL-1 已解除 ⇒ 依赖真模的行不再挂 BLOCKED，改为 `NOT_RUN` 并必须真跑；`NOT_RUN` 不等于"不计入覆盖"，签收时必须逐行给出状态 |
| **阶段② 适配层与前端** | EVT 组无 FAIL（阶段① 未完的行按 `NOT_RUN` 登记，不得记 PASS）；EVT-10、EVT-11 两条 owner 差分必须 PASS；GRF 组无 FAIL 且 GRF-02 的"无定义不画路径"必须有 L4 浏览器证据；FE 组无 FAIL，其中 FE-04、FE-05、FE-06 必须有浏览器腿；矩阵第 8、13、14 行由缺口转覆盖 |
| **阶段③ protobuf 原生接收** | PRO-01 至 PRO-07、PRO-11 全 PASS（双编码等价 PRO-02、PRO-03、PRO-04 是全案承重）；PRO-08、PRO-09、PRO-10 的阈值已在详设 §7-3 定值（8 MiB、2000 span、10s/30s），**判据不再挂空**，但三条仍属阶段③ 实做范围；PRO-12 用默认构建目录（不带 `-D`，见 `AGENTS.md` §5）跑出的全量 0 失败 0 错误 |
| **通用红线** | 任何层的绿都不代签任何其他层；`PASS` 只在完整原判据、独立来源与适用 UI 证据都取齐后回写；固定目录跑出的结果不得作为签收证据；改判据要同批回写用例与本表 |

## 8. 阻塞项清单（2026-10-14 施工回写：原五条 BL 全部解除并给实测出处；实跑新增 BL-6、BL-7，其中 BL-6 业务腿已解除）

| 编号 | 阻塞（原始表述） | 影响用例（数） | 现状与解除证据 |
|---|---|---|---|
| **BL-1** | 模型端点 2026-10-13 实测 403 `insufficient_quota` ⇒ 需要支持 tool-call 的真实模型的用例全部阻塞 | EVT-05、EVT-06、EVT-08、EVT-12、GRF-10、SCT-03、SCT-04、SCT-05、SCT-06、SCT-13（10 条） | **已解除**。真因是**按模型名单独计的额度耗尽**，不是端点或凭据失效：同端点同 key 换 `qwen3.8-27b` 后，非流式带 tools 返回 `finish_reason=tool_calls`、流式带 tools 出 `tool_calls` 增量（实测见详设 §9 与 `00 §6` 2026-10-14 行）。10 条由 `BLOCKED` 改 **`NOT_RUN`**（前置已具备，执行属阶段① 施工）。派生约束随批生效：脚本超时预算 ≥90s、时延指标只核形态、reasoning 段不得用正文伪装 |
| **BL-2** | 仓内扫描器实测 10 条规则中 0 条 IP 形态规则，而详设 §3.2-1 要求同时扫明文凭据与内网或公网 IP | SEC-02（1 条） | **已解除**。扫描器现为 10 条凭据 + 2 条 IPv4 形态（私有/CGNAT/链路本地无条件报，公网段要求"被当网络地址用"的证据），合同测试 7 → 13 条全绿；真实上游对照 `agent-runtime-java@icbc_shanghai 4261937d` 的 10 个含四段数字文件由 **5 处命中（0 IP）→ 10 处（5 IP）**。SEC-02 改 **`NOT_RUN`**。新增判据面见本表 §12 的 SEC-13 至 SEC-16 |
| **BL-3** | 详设 §7-3 只写"请求体大小上限与连接超时"无数值 | PRO-08、PRO-09、PRO-10（3 条） | **已解除（判据侧）**。详设 §7-3 定值：单请求体 ≤8 MiB、单请求 ≤2000 span、连接超时 10s / 读超时 30s，超限与解码失败一律 fail-closed 进拒收台账。三条改 **`NOT_RUN`**，仍待阶段③ 实做（详设 §13-P-10 记录：三条 OTLP 入口当前无体积守卫，属**新增**防护而非复用既有 64 KiB 守卫） |
| **BL-4** | 阶段① 行集在计划 §1、计划 §6、详设 §10 三处互不相等 | SCT-02、SCT-06、SCT-13 的归属判定 | **已解除**。详设 **§10 为唯一权威**（阶段① = 第 2/3/4/5/6/10 行 + 第 9 行登记 + 第 13 行原料），计划改为只引用不另立（详设 §13-P-08） |
| **BL-5** | 详设 §1 状态"待评审、确认前不施工"，§14-Q2/Q3/Q4 未批复 | 全部用例的执行时点 | **已解除**。主人 2026-10-14 批复 `system_key = mobile-bank-jiuwen-java` 并放行施工；Q1-Q4 全部闭合（详设 §14） |
| **BL-6**（2026-10-14 实跑新增） | **阶段① 场景端到端未通**：fast-intent jar 档 B 启动就绪（8088 监听）后，`/query` 在 120s 与 200s 两种预算下**全部无响应**（balance 两轮 + transfer 三轮共 5 次超时），会话事件 outbox 零写入；上游 demo 把 logback ROOT 设为 OFF，`--logging.level.root=INFO` 程序参数不生效 ⇒ 拿不到服务端失败点 | EVT-01 至 EVT-05、SCT-02 至 SCT-06、SCT-09、SCT-10 的实跑腿（十余条，全部维持 `NOT_RUN`） | **业务腿已解除（2026-10-14 二次实跑）**。真因不是慢也不是模型端点：Otel 开关走环境变量时被三个 L2 子上下文一起继承，而 ext 的 `otelAgentHandler` 需要一个 L2 已排除的自动配置才提供的 bean ⇒ L2 启动期 `APPLICATION FAILED TO START`，而 `HttpServer.create()` 已先绑端口，于是表现成"连得上、永不应答"（详设 §13-P-22 的 D1）。改成**程序参数**（`main()` 只把 args 交给父上下文，L2 不带 args）后，同一 jar 完成真实两段续接：turn1 `state=input_required` 选卡中断、turn2 "尾号为5678的卡余额为200元（模拟）"，同 `conversation_id`，11.4s 与 19.1s。证据 `tmp/test/jiuwen-carrier-run/20261014-030506/`（两回合原始响应体）。**签收仍受 BL-7 约束** |
| **BL-7**（2026-10-14 新增，BL-6 的下一层） | **Java 载体的可观测数据 0 条到达平台**：对账脚本实测 trace 列表与 session 列表对本会话**均 0 命中**，列表最新行时间停在 `18:09:07Z`（本次运行在 `19:05Z` 之后）。根因三层：D1 同上；D2——试过在 `adapter/` 注入上游自带的 `ExternalSvcAdapterRegistrar.noop()` 补位件，L2 确实起来（`agent_loaded=true`），但 ext 的 handler 拿 `openjiuwen.service.agent-id` 字符串去全局 Runner 取 agent，A2A 执行报 `agent not exist`；父级上下文不设 `agent-id` ⇒ 该 handler 根本不创建 ⇒ 无 trajectory | EVT 全 14 条、GRF 全 10 条、SCT 全 14 行、SEC-03/06/11、FE 徽标与 cards 腿（依赖真实遥测合计 40+ 条） | **需主人定方向，本轮不自行选**：① 向上游提案（把该参数改 `ObjectProvider` 或按 agent 实例注入，0.5 pd 级，根治 D1/D2）；② 改部署形态为"每 runtime 独立 JVM"（消除同 JVM 共享全局 Runner，约 2-4 pd，仍需 agent-id 与 handler 匹配）；③ 降级阶段① 签收口径为"业务链路形态 + 前端契约"，Java 遥测推到 ①/② 之后另验。当前**不签收任何 EVT/GRF/SCT 行**，`obs_system` 与 producer 登记按"宁缺不造"暂停（实测 ext 默认 `service.name` = `edp-agent`，不可用作本载体身份）。补位件已从仓里删除：它把"启动失败"换成"服务失败"，属更坏。**2026-10-14 二次收窄（探针实测）**：本机起 OTLP/HTTP 收件探针让 `balance-agent` 直连，服务 9.5s 返回 HTTP 200 / 52KB 业务应答，探针**零收件** ⇒ Collector 与协议两因排除，`--openjiuwen.service.otel.protocol=http` 是必要非充分；另查实 m2 里 ext 0.1.2 制品含我方类（`JavaSessionEventBridge`、`OtelAgentHandlerDecorationAutoConfiguration`）⇒ 缺口在我方 `agent-solution@dev-jiuwen` 线上（详设 §13-P-24），修它属"动另一个仓的代码"，需主人批准后动手。**已解除（2026-10-14 三次实跑，下面这段取代以上三条待选方向；旧文保留作历史，其"需主人批准动那个仓"的结论已作废——最终没动那个仓一行代码）**：只起 `balance-agent` 读三件事即定位真因——**bank demo 五个叶子服务的 fat jar 里没有我方 ext**（入口 `intent-agent-runtime` 除外，其 pom 本来就声明了该 ext，实测 fat jar 内已有）（`BOOT-INF/lib` 无 `agent-service-adapters-agentcore-ext`，而 fast-intent 有；活体堆里 `io.opentelemetry` 0 行、handler 是裸 `JiuwenCoreAgentHandler`、条件评估报告零 Otel 候选），于是"装饰器只匹配精确类"这条假设无从生效（详设 §13-P-25）。修复全在载体侧启动方式：炸开 fat jar + 显式类路径，按服务只补缺失的 ext 件，`upstream/` 与我方 ext 均未改；`-Dloader.path` 那条捷径在 Spring Boot 4.0.7 实测无效。登记侧按 §13-P-28 的**两级到达判据**走：先用不带 `system_key` 谓词的 `GET /api/v1/traces/debug/span-stats` 证明落库（实测见 `chain.BalanceAgent` / serviceName `balance-agent`），再登 `obs_system`（fixture `test/observability/fixtures/mobile-bank-jiuwen-java-systems.sql`，`resource_service_names` 与 `obs_system_producer` **两条都要**，否则一半证据落 UNKNOWN）后用业务读路径归属。对账工具此前"详情看不到业务 span"是**它自己读了平台不存在的 `spans`/`observations` 键**（平台发的是 `spanTree`/`collectedSpans`），已修并补读键合同测试 `test/observability/jiuwen_java_reconciliation_contract_test.py`（5 项，先红后绿）（详设 §13-P-29）。最终实测：`balance-agent` 单进程 4/4 PASS。未解除部分：**入口 `intent-bank-router`、transfer 续接场景与其余三个服务仍未起**，故本条只解锁 CAR-15/CAR-16，EVT/GRF 与 SCT 多数行维持 `NOT_RUN`。取证 `tmp/test/otel-sink/`（diag 四组 + recon 三份）与 `tmp/test/jiuwen-bank-run/20261014-123732/` |

执行时点另受两条**非阻塞前置**约束，按状态如实登记：① 阶段① 的 Java 遥测必须先经 Collector 显式 `encoding: json` 出口（protobuf 原生接收器属阶段③）——**BL-7 之后这条已不是主要障碍**，数据根本没离开进程；② `obs_system` 登记与 producer 实测映射未做，SCT 组在此之前的任何"跑通了"都不构成验收证据。BL-6 只解到"业务链路能应答"这一层，**它不解除 BL-7**：载体侧 HTTP 200 与平台侧收到可归属遥测是两件事，本方案按后者签收。

`SKIP` 一条：SCT-07（RAG 检索），理由是计划 §6 第 7 行无阶段归属且详设 §1 非目标未承诺；只登记缺口，禁止由其他组代签。

## 8.1 阶段① 这批的签收范围（2026-10-14 按外部评审收窄，判据见详设 §13-P-34）

- 只起 `intent-bank-router` + `transfer-agent`：第 3 行签"入口委托到余额"这一条工具链，**不得**写成"8 个工具已覆盖"；第 4/5/6/10 行按各自场景对账后逐行签。
- 第 2 行属 fast-intent 三段续接，不在这批；第 9 行只记录是否踩中 OJD-52，不修；第 13 行多意图原料另开一轮；18203–18205 不起、不登记。
- **10-16 拍板落地的两条口径改动**（判据文字已同步用例，基数不变）：① **Q9 换基线到 `qwen3.7-flash`** ⇒ 判据里写死的 LLM span 名一律改成"`llm.` + 当次 `modelName`"形态，历史 `qwen3.8-27b` 轮次的证据**保持原标签不重标**；token 类判据必须用换基线后新跑的数字重测，flash 的 usage 不含 `reasoning_tokens` ⇒ 缺数保持缺数（禁 0、禁 `WAITING_SOURCE` 之外自造值）。② **Q5 / P-79 判据拆分**：`SCT-04` 拆成"轨内结构化 `ok=false` + `code` 已写出"（已证）与"span 终态仍缺"（仍缺）两句；`SCT-05`/`SCT-06` 取消轮出 `completed` **不再算踩反向**（与上游 D6 合同一致），改为要求"取消要能看出是取消"的真信号（`CANCELLED` 或等价结构化标记），真信号未到位则继续 FAIL；拒办仍归 Q5，不与 D6 合并。**三条都不通过放宽判据换绿灯**，也不动平台读路径去派生 `businessStatus`。
- **这批不签 EVT/GRF 任何一行**：多数判据要等阶段② 事件适配层或指标映射档；SCT 只签"trace/session 形态已满足"的行。
- 入口走 `JiuwenCoreAgentExtHandler` 自绑 trajectory，与叶子的装饰器路径不同 ⇒ balance 的 4/4 不可外推，入口留一次"起了但 0 导出"的排查预算。
- 对账前置判据：按 `sessionId` 收窄**且带 `from`**的 traces 查询在 90s 内返回（实测 19.7s；不带 from 150s 不过）。不带 from 若也要达标，属平台"入库不得等待 Redis"小补丁，单独计工，不并进这批。

| **BL-8**（2026-10-14 阶段① 第 3 行实跑新增） | **双服务同 sessionId 时会话事件腿没产出 sessions 行**：trace 腿达标（入口 `chain.IntentBankRouter` / `tool.intent_match` / `llm.qwen3.8-27b` 可归属、按 `sessionId` 收窄且带 `from` 命中本会话 1 行），但 `sessions` 表里只有 12:37 单服务那轮的一行；两个 outbox 都建了、入口也打出 `Succeed to save agent checkpoint`，平台侧却没有会话行（详设 §13-P-35） | SCT 中依赖会话行的行、矩阵第 3 行的会话侧签收 | **已解除（2026-10-15 两版修复 + 真机复验）**：原判"双服务并发"是错的，真因是会话事件桥只接在装饰器路径上，入口 `JiuwenCoreAgentExtHandler` 那条路压根没这个协作者 ⇒ 只出 trace 不出会话事件。修复分两版：第一版把桥接进 ExtHandler（outbox 由 0 行变 1 行 `status=SENT`、平台出现会话行）；第二版把取号源从"抄装饰器的 requestSpan/traceId"（真机仍 null，因为 `/query` 不过 HttpRequestSpanFilter）换成入口自己那条 rail 绑定交号（`OtelRailBinding.traceId()`，无效即 null、不编造），真机 `bank-20261015-010113` 会话事件 `trace_id=b88cebbc1d88571ca65265b5e9ccb622` 与同轮入口 span 的 traceId 逐字符相同。**注意**：修复目前只在 `agent-solution@dev-jiuwen` 工作区与本机 m2 的 363518 字节 jar 里，**该仓改动按主人指示尚未提交**；`upstream/` 未动。第 3 行仍不签，但原因已换成 BL-9（入口 `intent_match` 30/30 抛 `IntentMatchException`，叶子同轮 0 span）而非会话腿；第 4/5/6/10 行维持 `NOT_RUN`。排查三步见详设 P-35 末列（outbox 是否积压 → ingest 返回码 → 单起入口拆变量） |
| 状态（同批） | 读路径判据已按 **`sessionId` 收窄且带 `from`** 达标（实测 19.7s）；不带 `from` 的 150s 超时保持为**平台欠账**，不并进阶段① 的 1 人日 | 部分 | 完成 |

## 9. 详设缺判据（本方案发现，回吐详设；2026-10-14 逐条复核处置）

- **G-1**：`NOT_IMPLEMENTED` 的呈现形态只有口径没有判据。**已补**：详设 §10.1 统一呈现规则（不得渲染成 0 或空串、不参与排序、计入缺数卡片统计）。
- **G-2**：意图名数量不符（写 12 个，实测 11 个映射键 + 1 兜底）。**已校正**：详设 §6-5 按实测改为"11 个意图键 + 1 兜底名"。
- **G-3**：IP 与凭据清洗只写"扫描并剔除或掩码"，未定扫描器、规则集与退出码语义。**已定**：详设 §3.2-1 固定工具、规则面（10 + 2）、退出码语义（非 0 阻断）、`--waive-list` 台账四列格式与"条目空转/数量不符即阻断"，并如实登记公网裸地址的已知漏报面（P-15）。
- **G-4**：protobuf 阈值无数值。**已定**：见 BL-3 现状列（详设 §7-3）。
- **G-5**：I-7 在高码 JVM 侧没有落点。**已落**：详设 §11 按实测写明"上游无运行模式字段"（`^\s*mode\s*:` 0 处；22 处 `input-modes`/`output-modes` 是内容类型；唯一 `mode` 变量是 `BANK_DEMO_AUTH_MODE` 鉴权开关），本条在高码**不适用并有替代判据**（证据分档）。
- **G-6**：暂缓项解除条件缺可度量阈值。**仍开**（属主人再批复项，不阻塞阶段①②）：详设 §14-Q3 的"矩阵仍缺不少于 4 行"需要指定统计阶段与统计人；SCT 组覆盖列可作数据源。
- **G-7**：详设 §6 引用的前端文件路径缺 `src/` 前缀。**已改**：`src/lib/api.ts`、`src/types/chat.ts`、`src/lib/richParse.ts`、`src/lib/track.ts`、`src/data/accounts.ts`、`src/data/productMeta.ts`、`src/lib/intent.ts` 七个路径实测全部可解析；`traceId` 一条补了实测证据（全仓除 `track.ts` 自身外零处赋值）。

## 10. 工作量估算（测试侧，不含开发人日）

| 阶段 | 内容 | 人日 |
|---|---|---|
| 准备 | 灌数脚本与正控制、SHA256 清单工具、双编码夹具、canary 三路扩展、台账与五状态账本接线 | 4-6 |
| L0 与 L2 | CAR 13 条加 SEC 12 条（含扫描器扩规则） | 3-5 |
| L1 与 L2 | EVT 14 条加 GRF 10 条的组件与接口部分 | 5-8 |
| L3 与 L4 | SCT 14 行端到端与浏览器腿（矩阵是本件主证据） | 6-10 |
| L2 | PRO 12 条（双编码等价与 fail-closed 台账） | 3-5 |
| L1 与 L4 | FE 11 条（静态计数加浏览器徽标与卡片腿） | 3-5 |
| 报告 | 汇总、缺陷跟踪、BL 复验、账本回写 | 2-4 |
| **合计** | | **26-43** |

对照详设 §12 的开发工作量（阶段① 1 至 3、阶段② 25 至 50、阶段③ 5 至 10，合计 31 至 63 人日）：测试约为其 0.7 至 0.9 倍，且不含 BL-1 解除后的真模轨补跑（预计另 4 至 6 人日）。

## 11. 计数与自查（本方案的数字必须可核）

文头「规模」与本表统计全部来自命令输出，改一条用例都要重跑：

```bash
# 唯一用例 ID 总数（预期 86）
grep -oE '\b(CAR|SEC|EVT|GRF|SCT|PRO|FE)-[0-9]+' \
  docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md | sort -u | wc -l

# 分组数（预期 7）
grep -oE '\b(CAR|SEC|EVT|GRF|SCT|PRO|FE)-[0-9]+' \
  docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md \
  | grep -oE '^[A-Z]+' | sort -u | wc -l

# 逐组条数、优先级计数、五状态计数（用 Python 按列切分，避免 shell 吞反斜杠竖线）
python -X utf8 -c "import re,collections;f='docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md';r=[[c.strip() for c in l.strip().strip('|').split('|')] for l in open(f,encoding='utf-8') if re.match(r'^\|\s*(CAR|SEC|EVT|GRF|SCT|PRO|FE)-\d+\s*\|',l)];print(len(r));print(collections.Counter((x[0].split('-')[0],x[1]) for x in r));print(collections.Counter(x[7].split('（')[0] for x in r))"

# 表格列数体检（退出码 0 才算合格）
python -X utf8 scripts/observability/table_pipe_audit.py
```

实测：2026-10-15 第二次回填（方案 §11 三条命令全部重跑）—— 唯一 ID **93** 个、每条 **8 列**、行数 93；按组 = CAR 16、SEC 16、EVT 14、GRF 10、SCT 14、PRO 12、FE 11；P0 61、P1 30、P2 2；状态 **PASS 24、FAIL 3、BLOCKED 0、NOT_RUN 65、SKIP 1**。本轮新出三行 FAIL：SCT-04（下游运行期宕机被吞成一句道歉文本，span 全 OK、会话 completed）、SCT-05 与 SCT-06（取消/拒办被渲染成 completed），都是真机跑出来的判据不满足，不是脚本失败；详见《Jiuwen高码载体阶段①实跑记录-1015.md》与详设 79 §13-P-51..P-55。上一次回填（同日，PASS 24 / NOT_RUN 68 / FAIL 0）已被本次取代。

实测：2026-10-16 第三次回填（同样三条命令 + `table_pipe_audit.py` 退出码 0 重跑）—— 唯一 ID **94** 个、每条 **8 列**、行数 94；按组 = CAR 16、SEC 16、SCT 15、EVT 14、PRO 12、FE 11、GRF 10；P0 61、P1 31、P2 2；状态 **PASS 26、FAIL 3、BLOCKED 0、NOT_RUN 64、SKIP 1**。相对上一版的两处变化：① 上一批把"日志按 `session.id` 命中/隔离"那一腿从 SCT-01/04/09/10 拆成独立一行 **SCT-15（NOT_RUN）**，基数 93 → 94、P1 30 → 31（详设 79 §13-P-57）；② **SCT-10 整行 PASS**（矩阵第 10 行的 Trace 腿补齐：会话 `row10-20261016-a`，载体半边真跑 3 条 trace，对照半边按已登记 producer `mobile-ai-bank-agent` 灌 1 条 trace + 1 条会话事件，读回 4 行逐行带 systemKey、两系统 traceId 不相交、turnCount 1 与 1 不相加、裸 id 409 `AMBIGUOUS_SESSION_ID`；对照半边属**探针数据不是该系统业务真跑**，详设 79 §13-P-65）。FAIL 仍是三条（SCT-04/05/06），本轮没有减少：SCT-04 的第一刀已落地但真机看不到 span 错误，根因改判到内核 `ObservabilityRail`（79 §13-P-63）。上一行的 93/PASS 24 与本行的 PASS 26/FAIL 3 均为当时的快照，被下面第四次回填取代（第 11、12 行跑完各转 FAIL）。
实测：2026-10-16 第四次回填（同样三条命令 + `table_pipe_audit.py` 全仓退出码 0）—— 唯一 ID **94** 个、每条 **8 列**、行数 94；按组 = CAR 16、SEC 16、SCT 15、EVT 14、PRO 12、FE 11、GRF 10；P0 61、P1 31、P2 2；状态 **PASS 26、FAIL 5、BLOCKED 0、NOT_RUN 62、SKIP 1**。相对上一版是**两行由 NOT_RUN 转 FAIL**（都是把"本轮没跑"清掉时实测出来的，不是回头改判）：SCT-11 采样置 0 —— 入口侧确实归零，但**叶子侧仍 3 条 trace × 5 span**，判据①"无 span 入库"不成立（79 §13-P-66，ext 那条采样接线本身是对的：`OtelTrajectoryProperties` → `OtelAutoConfiguration:81` → `OtelSdkFactory:77`）；SCT-12 崩溃重启续投 —— 机制成立（同一份 outbox 库起回后 4 行全部离开 PENDING、seq 连续无洞、event_id 无重复、平台没有重复轮），但**2 行转 `DEAD`（`HTTP_409`）永久丢**，因为三个服务共用一个 producer 而 `sequence_no` 是每进程本地计数，撞平台唯一键 (producer, session_id, sequence_no)（79 §13-P-67）。另记一条与本行无关但会影响事件级统计的实测：入口**每个用户输入落 2 条 `TURN_COMPLETED`**（同 turn、两条不同 trace），轮次没虚高而事件翻倍（79 §13-P-68，落点在对方未提交的装饰器一侧，本轮不动）。EVT-14 仍 NOT_RUN —— 前置"Trace 侧为空"在整载体上造不出来，属"无法评估"，不是验过通过，也未踩它自己的反向断言。（本行的 PASS 26/FAIL 5 是当时快照，被下面第五次回填取代：EVT-11 打满 30 轮后转 FAIL。）
实测：2026-10-16 第五次回填（同样三条命令 + `table_pipe_audit.py` 全仓退出码 0）—— 唯一 ID **94** 个、每条 **8 列**、行数 94；按组不变（CAR 16、SEC 16、SCT 15、EVT 14、PRO 12、FE 11、GRF 10）；P0 61、P1 31、P2 2；状态 **PASS 26、FAIL 6、BLOCKED 0、NOT_RUN 61、SKIP 1**。相对第四次只有一处变化：**P0 的 EVT-11 由 NOT_RUN 转 FAIL** —— 用 `test/observability/jiuwen_java_carrier_evt11_turn_reconciliation.py` 打满 30 轮（会话 `evt11-20261016`）：网关侧 30 条终结事件、回放 `turnCount=30`、outcome 全 completed，但 `session_fact_events` 落 60 行 / 30 个不同 turn_id ⇒ 判据"回放轮数 = 会话事实行数"不成立（30 ≠ 60）。同一轮还量到 span 通道拿不到轮次索引：`cascade.turn_index` 到达平台 **0 个取值**（63 条 trace、前 40 条展平 225 span 全无该属性），"由 span 派生的轮数"这一路只能退化成数 chain 根（也是 60），按"不冒充"处理。根因与三条出路见详设 79 §13-P-68 / P-69。
实测：2026-10-16 第六次回填（同样三条命令 + `table_pipe_audit.py` 全仓退出码 0）—— 唯一 ID **94** 个、每条 **8 列**、行数 94；按组不变（CAR 16、SEC 16、SCT 15、EVT 14、PRO 12、FE 11、GRF 10）；P0 61、P1 31、P2 2；五状态 **PASS 26 / FAIL 6 / NOT_RUN 61 / SKIP 1**（合计 94）。本轮**没有状态翻转**：PRO 组八条（PRO-01、02、03、04、06、07、08、11）只把前置与判据材料补成有出处（双编码夹具、四类归一实测计数、415 基线、坏报文夹具），接收器仍未实现，六条继续 `NOT_RUN`。两处如实限定写在详设：415/400 之后**没做**“落库行数增量为 0”的核对（留 PRO-06 一起断言）；9090 上跑的后端制品归属同 79 §13-P-73。根因与材料见 79 §7 第 6 至 9 条、§13-P-72 至 P-76。
实测：2026-10-17 第七次回填（口径固化为一条可复跑命令：`python -X utf8 test/observability/jiuwen_bank_case_ledger_count.py docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md --expect-total 94`，反向自证取 93 必须红、退出码 1）—— 唯一 ID **94** 个、每条 **8 列**；按组不变（CAR 16、SEC 16、SCT 15、EVT 14、PRO 12、FE 11、GRF 10）；P0 61、P1 31、P2 2；五状态 **PASS 39 / FAIL 5 / NOT_RUN 49 / SKIP 1**（合计 94，BLOCKED 0）。本日四次翻转全部按各自判据逐条收、不整族一起改：**SEC-03 PASS**（未登记 producer 的台账合计增量恰等于投递批次数 5、探针行全落 `UNKNOWN`、三已登记系统增量全为 0、前缀形态名未被猜成演示系统）；**SEC-09 PASS**（按裁定 (a) 取"本载体新增入库文件"口径，`--exclude target`，130 文件、豁免 19、退出码 0）；**FE-08 PASS**（只按静态判据收，自动化那半不存在已如实写明，签收不依赖他人未提交件）；**FE-06 PASS**（页面两腿各有读数：余额腿 `COMPLETE` 帧带 `source=server` 的 `account` 卡且聊天区 `div.num` 恰 1 个，转账腿整份 SSE 报文里 `cards` 出现 **0 次**而页面仍出卡，来源是前端 `richParse.ts:842` 的预置清单）。另两行**加了证据但不签**：GRF-09 的接口与库侧 22 条全过（6 节点、4 OBSERVED、2 UNKNOWN、无第三态、重投幂等、追加执行记录变 5 加 1 的差分、允许列表外 systemKey 回 403 且零留痕），缺 8765 动态路径页面腿；FE-03 记完本栈网络去向（业务 1 与 2 条、观测 18 与 25 条、0 条打到 8080，平台 `business_events` 自 21:05 起加 52 行且全归 `mbank-demo`），缺"两栈下映射不变"那一半。本行取代本节上方各行末尾的旧快照，也取代 §1 清单行里"PASS 27 / FAIL 5 / NOT_RUN 61 / SKIP 1"与 §12.1 里同族旧数（那是 10-17 04:5x 之前的数；且这些行属并行会话未提交改动，我不在他们行上动刀，由该文件下一次提交时一并校正）。

## 12. 执行纪律与产物

1. 每轮灌数、登记、撤权负例只在本轮owned隔离H2副本建立基线与快照，禁止把“恢复基线”解释为重置共享恢复数据库。脚本入 `scripts/` 与 `test/observability/`，当次日志、原始响应、失败截图入 `tmp/test/`（gitignore），报告点名的证据拷入 `docs/tests/observability/Jiuwen高码银行业务验收载体-*-1014/evidence/`。
2. 每条用例记录：载体 commit 与四元组、Java 线与 m2 版本、`semantic_mapping_version`、实际结果、证据路径、BLOCKED 的阻断原因与解除条件（与 `test/observability/acceptance_ledger.py` 的列对齐）。
3. 阶段① 实跑记录（计划 §1 任务 5）是本方案的 L3 主证据，缺它不得把任何 SCT 行记 PASS。
4. 开发与测试中撞到新判据冲突，按 `AGENTS.md` §1 回写详设 §13 的问题跟踪并同步本表；影响"以谁为准"的口径必须同批更新 `00` 索引（本批不影响）。

### 12.1 1017执行分组与完整签收条件

1. 银行制品锁定ef72956c6干净闭包及独立Maven仓，349001字节和SHA见79 §14.1；80号制品、10条PASS和运行证据独立。各轮记录UI输入指纹、实际业务路由和委托目标，历史端口表不当当前健康证明。
2. 先 FE-06 离线同文本两路对照，再 FE 其余腿及 FE-06 页面消费，之后只把 GRF-03/06/09 与前置已齐的 SEC 算进 A 段分子；A 段证据冻结后再 Q12 整目录升级、清洗与阶段①原定 13 行复跑。禁改面和 PRO 不与 FE 捆绑施工。入口轮允许跑到哪签到哪，每行记录墙钟与首帧。
3. FE-06 宿主是 `mobile-ai-bank-ui`，只新增 vitest，调用 `splitContentAndCards`，入参与 `MessageBubble` 相同。server 腿取结构字段，无 cards 腿解析已有正文，两路来源与渲染互斥。网关 cards 为空或接口返回 200 均不足以签整行；组件证据与本制品适用的真实 UI 证据齐全后，才转 PASS。`QuestionCard` 不传 `candidateIntents` 不挡本行。旧余额/转账截图按各自原制品标注。
4. 每轮浏览器证据之前先跑 `test/observability/` 预检脚本。入口委托轮断言端口唯一进程、ext 四枚字节与 SHA256、叶子 `otel trajectory disabled` 为 0、上一批载体不在听、spans 含 `tool.a2a_delegate`。直连轮最后一条改为该叶子 chain 根。预检失败的轮次不写入签收。
5. GRF-03/06/09 在 owned 平台上用明确标识的合成夹具，校验入库、授权和真实页面，这三行才计入 A 段分子。GRF-07按G-07使用同一WorkflowPlan构建器生成并真实执行、显式标记`EXECUTABLE_BOUNDARY_FIXTURE`的超门槛profile，完整走导出、OTLP、归档与哈希全文回读；这只签大定义压力腿，不能代普通业务图或GRF-01/05/10/SCT-13。未完整执行记 NOT_RUN，执行中截断或无法全文取回记 FAIL；不以完整JSON直灌代替构建与执行。GRF-02反向切片不签整行。
6. SEC-04/05 可在现有 owned 库执行。SEC-06/07 先灌足两侧数据，不足则不作数。SEC-10 在已登记该系统的共享库上不可复现登记前快照，不重置共享恢复库；另建从未登记该系统的新 H2 之前保持 NOT_RUN，不计入分子。SEC-12 完整三通道仍等 Q8。
7. 保留项：EVT-11双终态、轮次Trace关联与SCT-15源日志等待既有边界；SCT-04为Q5上游内核缺陷，SCT-05/06为业务取消信号缺口，SCT-11入口采样不能控制叶子导出，均不由话术、属性派生或减少判据转PASS。PRO-01..12等待Q8。SCT-12配置层PASS和叶子Trace已生成不再列为阻塞。
8. 94 条总表、各状态及 SCT-07 的 SKIP 始终完整展示；当前只可计划“可执行子集收口”。适用回归要点名四套离线件（网关合同 16 组、录制回放 6 组、HTTP 腿 5 组、对账合同 8 组）、`live_cards_check` 在线 8 条、对账 5/5，且全部跑在 79 §14.1 的 SHA256 制品上。§7 原阶段门和 P0 要求不变。DEE-09 同 sid、真实资金、Studio 及真实银行 receipt 不作为本轮银行 FE 前置。
9. 本次复核只改文档，94个ID、每个状态、优先级及历史证据保持；后续跑测按完整判据逐条回写。平台列表汇总观察见79 P-96，由所属方案另立回归，不因暂缺用例编号而删除问题。A 段预检脚本与 FE-06 的 vitest 尚未落地。

### 12.2 1017末轮四项处置与批量验收建议（待确认施工）

本节取代§12.1中已经过期的计数、FE-06等待及Q8“仅WIP、不能施工”结论；证据分层、银行/80独立闭包和原阶段门继续有效。可执行计划与完整ID分组见剩余收口计划§6。

1. **FE-04**：由我方银行网关提供部署身份元数据（建议GET `/api/bank/runtime-info`），现有业务UI渲染只读system_key徽标；来源失败显示归属未确认，不以启动环境变量伪装服务端已确认身份。部署配置必须与实际producer登记一致。业务POST及traceId禁入契约不变；保持FAIL直到真实页面正反控制完成。
2. **FE-05**：纠正被测UI归属，不降低原断言。两系统各不少于10会话、包含新银行载体，在现有观测台验证行身份、服务端applied_systems、canonical详情和ACL；不在银行UI新造跨系统查询界面。旧“只签业务UI”备注作废。
3. **GRF-02**：补owned新H2夹具，保留两系统各至少3个GRAPH_NODE（总数至少6）；先有定义正控制，再同形缺定义样本，依次验证持久化、scope API和真实页面。该夹具只签通用降级，不声称银行原生图已导出；不修改共享恢复库。
4. **SEC-12**：保留json、protobuf、SessionEvent三通道。随PRO组一起投canary并查各路持久化/展示残留与正常文本正控制；两通道通过只记局部证据，不签整行。
5. **协议补正**：79 §7.1为接收器施工前提。OTLP合法未知消息字段应被忽略且已知数据守恒；未知业务身份不放行，非法wire与越界长度仍拒绝。PRO-07改前向兼容，PRO-06另补第三枚真正损坏夹具。PRO-01需可被真实exporter解码的Export响应，不只查2xx。JSON规范基线是lowerCamelCase、整数枚举、hex ID；历史枚举名/snake_case属于兼容问题，不能混称规范。依据：[OTLP官方协议](https://opentelemetry.io/docs/specs/otlp/)。
6. **Q8入口**：已提交的OtlpV1Receiver/NormalizedOtlpIngest共享模型先核当前SHA和JSON回归，protobuf只新增解码与协议响应，不复制身份/脱敏/指纹/落库。遵守8MiB、2000span整体拒绝和body空闲10s/总30s预算；慢体实测服务端释放及台账，不以已有容器400当闭环。TDD先红、定向绿、默认fresh后端全量串行一次。
7. **批量证据**：先做A组9条+FE-04修复，再B组13条（PRO12+SEC-12）；共22条NOT_RUN及1条FAIL为首轮目标，不承诺未跑先绿。所有canary/差分使用owned隔离库；一套数据manifest供API与浏览器复用。相同制品先一次完整预检，再批量页面；模块末次改动后一次正式fresh全量，不是每条94全回归。
8. **后续窗口**：Q12只直接解锁CAR-11/EVT-05，不能预期它自动提供原生graph.definition；场景脚本8条与一次8080比较窗口4条集中执行。另9条缺真实源/实现依赖，必须先明确生产者及合同。6条既有FAIL单独跟踪，不能藏在45条NOT_RUN之外；SCT-05/06仍需业务级取消事实，SCT-04仍受内核缺陷约束。
9. **保留签收边界**：79银行、80 DeepAgent、229正式总账分开；夹具不代真实业务，缺图不猜路径，默认fresh产物才可签。Q12后按差异做阶段①实跑及受影响回归，未变ext保留原SHA证据；不机械重编七仓、也不复用被升级改变的业务样本作新版本证明。

## 13. 问题处理及跟踪记录

1018 A组合跑新增`run-b1-task6.ps1 -BankClosure`：只起owned新H2与独立端口，先`prepare-bank-closure-owned.mjs`导出五个既有系统及producer全字段CSV，登记前必须确证银行键不存在，登记后旧行逐字节守恒；再跑`e2e-jiuwen-bank-owned-closure.spec.mjs`。覆盖SEC-10、GRF-02/04/08、FE-05，图均显式合成标记，GRF-02两系统各3个无定义GRAPH_NODE及独立有定义正控制；FE-05两系统各10会话、含同名sid、按现有每页10条跨页核，真实授权账号/后端范围回显/canonical身份。不签原生图或receipt。FE-05新增回显缺口已按79 P-139先红后绿（定向26/26），完整前端与浏览器仍需跑，不预改正式状态。

1018补测以79 P-133至P-137为准：原生Tomcat加临时H2，真实SDK gzip、双编码入库/防重、原生Status错误、三枚确定非法wire、未知字段兼容、8MiB减1/等于/加1、2000/2001，以及三通道存储与登录后查询均需逐项完成。数组/kvlist/事件属性必须有固定值正控制，不接受“两路都为空”；proto3默认省略与显式0仅按已定义的语义归一比较，不推造当前时间。普通标量序列化逐字节守恒；结构值仍不得作为身份别名。SessionEvent只治理新写入的合法safe_projection，保留历史事实/幂等与因果身份，敏感因果引用拒收不改写。原Future读取模型被真实线程栈证伪，改ReadListener；慢体后活动读取/排队均归零且无后台socket reader，随后正常大请求必须通过。Mock异步测试不能代真实Tomcat，固定构建目录不能代最终fresh。

**1017施工补测**：PRO沿79 P-131增加none/gzip、压缩前后8MiB边界、原生google.rpc.Status失败体，以及8worker/8排队有界读取下的总30s与既有idle10s实测；沿用原ID，不新增分母。FE-04的owned元数据/UI切片不调用模型且屏蔽页面埋点以避免污染共享库，不能代签业务/漏斗。固定目录15项codec绿只属调试，仍须fresh全量和真实投递。其他问题及暂不签收原因见79 P-130至P-132、剩余计划§6.8。

| 编号 | 问题 | 现状与处置 |
|---|---|---|
| T-17 | 剩余施工计划曾把合成制品、禁改面、FE和PRO捆绑，并有离线/夹具证据代签整行的风险 | 1017按79 P-95及§14.1修正，执行见§12.1；FE-06需UI消费证据，GRF-07须真实导出/哈希回读，SEC-12须三通道。只改计划不预签，原阶段门与94条分母不变 |
| T-18 | 末轮表头滞后、45条分诊过粗且漏计6条FAIL | 现行42/6/45/1，完整未通过51条；按§12.2与剩余计划§6拆依赖/合批执行，不改状态 |
| T-19 | PRO-07拒绝合法未知字段、PRO-06把未知字段当损坏、PRO-01只验2xx会误签 | 依OTLP现行协议更正用例；规范/兼容分层，响应需真实解码，坏报文先完整解码后写。尚未施工与验收 |
| T-20 | Q12兼容线仍有FastIntent消息所有权和null会话边界缺陷、上游UTF16测试自相矛盾 | 按79 P-149：开发源新4例先见2F2E，空sid仍应到recognizer为空串、不可变注入/可信恢复均实际成功且只做一次、可变调用者原列表亦不被修改。最终owned新源完整模块test/package不跳功能测试；开发checkout格式门先失败须独立记，不能冒作功能RED。上游唯一错误长度断言补正只应用owned副本，不删/跳任何用例，另有精确3999/4000及完整代理对控制，原只读vendor字节守恒 |
| T-21 | 新指纹与owned成品选择须可验，旧基线不能被常量覆盖；无run标签的进程原先会误放行 | P-150：显式manifest形状/四件集合/大小/哈希/版本负例、CLI真文件同大小变更必拒绝、无标签进程不算owned，24项通过；成品路径/重复条目/越界及字节漂移RED后15项通过。真实运行再核唯一PID、本轮目录、新四件SHA、日志及真实平台span，5/5只是前置而非业务签收 |
| T-22 | 上游结构化error曾被网关伪装成COMPLETE，旧ERROR合同只覆盖传输失败 | P-151：非空错误正文、已出delta再错误、错误后重复answer均只能一个ERROR，不漏内部错误文案/成功卡；同文案但result_type=answer仍为普通回答。第17组5断言先红后绿，原四离线件合批通过；真实原手机UI错误腿与截图证明CHUNK0/COMPLETE0，原生成功腿因模型insufficient_quota仍未通过。平台可靠Replay completed反例单列P-153，不能用到达5/5替代终态一致性 |

1018工具补测（79 P-144至P-148）：秘密扫描器新增Windows长目录及显式长文件正控制，原排除/报告路径不变，15项契约通过，候选实扫130而非126。`jiuwen_bank_artifacts_test.ps1`的11项守门覆盖同长度异字节必须换包、相同内容不换、源哈希漂移/越界清单/未列源文件/VENDOR版本不符拒绝、target生成物与mock owned目录。Q12两版bank各42例3F1E保留，同commit intent84绿不代完整bank绿；编译API断层、3项消息/session源缺陷和1项UTF-16测试判据矛盾分别跟踪，不跳测试放行。

SEC-12补证入口为owned合批第五条：`JiuwenBankPiiSdk.java`官方SDK/gzip真实HTTP，另JSON和可靠事件各一路；每路核姓名/19位订单/正常标签保留，四类敏感原值从SQL和登录查询消失。SQL仅三行聚合计数，不发布原始canary或cookie；SDK只取已核fresh XML的classpath属性、不输出其他属性。7项工具正反控制通过，owned5/5实际exit0、停机只读副本/源SHA守恒和精选3件零命中后SEC-12补签。94现62/5/26/1，报告§8为本节点权威，下面旧61与姓名缺口为历史。

| 编号 | 问题 | 现状与处置 |
|---|---|---|
| T-01 | 阶段① 行集三处不一致 | **已闭合**：详设 §10 唯一权威，计划只引用（见 §8-BL-4） |
| T-02 | 详设 §9 的"模型当前不可用"与 10-14 复测（按模型名计额度）存在口径差 | **已闭合**：详设 §9 按实测重写，BL-1 解除，10 条用例转 NOT_RUN 等阶段① 实跑 |
| T-03 | 前端路径缺 `src/` 前缀、意图名数量不符 | **已闭合**：详设 §6 七处路径实测可解析、意图数改"11 键 + 1 兜底"（§9-G-2 与 §9-G-7） |
| T-04 | 扫描器无 IP 规则 | **已闭合**：10 + 2 条 IPv4 形态、合同测试 13 项全绿、真实上游差分 5 → 10 处（含 5 处 IP）。属测试工具缺口，非产品缺陷。新增 SEC-13～SEC-16 四条把该能力钉成判据 |
| T-05 | protobuf 阈值缺值 | **判据闭合**：详设 §7-3 定值 8 MiB / 2000 span / 10s 与 30s；实做仍属阶段③（详设 P-10） |
| T-06 | I-7 在高码 JVM 侧无落点 | **已闭合**：详设 §11 按快照实测写明"无运行模式字段"（`^\s*mode\s*:` 0 处），替代判据为证据分档（§9-G-5） |
| T-07 | 本批是否动 `00` 索引 | **动了，同批**：`00 §1` 载体权威行、`§5` 登记行（目录名与版本指针）、`§6` 变更记录行。理由如首行所述——清洗判据的落点变了，属 `AGENTS.md §4` 的"判据/落点"变更，不改索引即视为未完成。阶段③ 若实现 protobuf 接收器，会改变"平台仅收 OTLP/JSON"这条现行表述，届时另批同更 `00` 与 `71/72`。**10-16 追加一条敞口（本批实测）**：`00` 自 2026-10-11（`2608496`）起**再没有过一次提交**，我今天写进去的载体行指针与变更记录行，和并行会话约 541 行未提交改动混在同一文件里（`git diff --stat` 实测 549 行插入，HEAD 版里 `mobile-bank-jiuwen-java` 零命中）⇒ 单独提交 `00` 会把别人的未提交内容一并拖进来，不提交又留一个"索引落后于正文"的敞口。处置：本批**不提交 `00`**，正文与夹具全部入库；谁落 `00` 那一批，必须带上我今天这两条（阶段③ 前置取证的权威指针 + 变更记录行）。这不是"改了正文不改索引"的偷懒，而是该文件已属混合未提交状态、拆不出干净闭包 —— 与本仓"混合 hunk 不许硬贴"的既有纪律一致 |
| T-08 | 快照脚本与豁免台账是本批新建件，历史上无等价物 | 台账判据由 SEC-14 钉住（缺理由退 2、空转退 1、数量不符退 1）；脚本自身的可入库性由 SEC-16 钉住（`00 §6` 与本表同时记 `AGENTS.md` 全局 `*.ps1` 陷阱） |
