# Jiuwen Java 高码主线并发执行方案（1110）

规则 2026-11-05.r2。执行位置 `D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101`，分支 `codex/jiuwen-mainline-1101`。银行代码和测试在 1101 维护，手机银行前端在 `D:/GitHub/mobile-ai-bank-ui` 的 `dev-obs` 维护。两个 1102 工作树停更并保留历史原件。当前优先级和交付线见 [Markdown 总表](2026-10-05-遗留任务总表.md) 与 [Excel 总表](Jiuwen-Java高码-任务总表.xlsx)。验收见[主线测试用例](../tests/observability/Jiuwen-Java高码-主线并发准出测试用例-1110.md)。

## 产品与排序

1. 可观测平台是交付主体。先闭合四场景实际用到的指标、会话、Trace、日志和页面钻取。保留七问作为人工入口基线。手机银行只提供固定数据、可操作入口和可信终态，体验一致性仅在实际阻碍展示或验证时施工。
2. 现有 D78/D79/D86/D87、D89/D97 依绑定的候选、输入和范围复用。D73 银行真发射和共享迁移各有独立门。原生供应商摘要、P06 独立 SDK 执行/恢复账本与先验 spec、P07/AGT-020、P05 THINK/Replay、C11 原凭据继续分项跟踪。Java 产品/RAG 复用已通过的共享检索和真实 Embedding 子门。同窗平台原件另列。
3. 双栈比较先锁共享运行底座及同一手机入口。原 P10/FE-11 全量门、A03 冷首调优化、公开办理漏斗和深度资金恢复后置。已知 A03 RED 保留，门槛 200 ms 和 1500 ms 沿用原案。升级回退及正式签收在对应准出门具备后另排。

## 双栈共享底座与当前接收顺序

Spring AI/SAA 和 OpenJiuwen 允许采用各自的银行执行引擎、业务工具适配和恢复实现。手机银行使用同一静态制品和统一浏览器路径，切换在代理层完成。可观测前端、后端、采集端和平台 H2 使用同一冻结候选与实例，按系统授权和 producer 隔离。两栈解析到同一受控业务 SQLite，按可信客户和账户读同一事实。Redis 使用同一受控实例，按引擎及版本隔离 checkpoint/session key。产品解读复用 Spring 进程中的一份 `RagKnowledgeService` 和内存索引。Spring 解读直接调用该服务，OpenJiuwen Workflow 通过回环内部入口调用，使用该次开窗独立凭据。两边按原检索结果、业务结果、知识版本和主引用对账。

1. **固定合并后候选。** 银行 1102 冻结头为 `b8d0f6b`，手机银行主仓为 `58b6add`。复核 D86 SDK 六角色、Workflow adapter 和 Spring AI 的实际入口。人工七问使用的 D86、D78 和私有 D83 平台/H2/Redis 原件仅适用于旧候选。
2. **验证最小双栈对照。** 先让两栈从同一手机制品、同一只读账户文件实点余额及推荐。静态资源逐 SHA 核，统一浏览器路径保持 query 和原 SSE，代理仅切换银行后台目标。按 DB→工具→SSE→页面及平台同轮键逐项对账。历史两个独立 SQLite 副本及两份 UI 构建的实测保留原范围。更换运行绑定后单独记候选与结果。
3. **按同一组运行绑定验证。** 启动时固定手机静态制品、平台前后端、Collector、H2、只读业务库、Redis 端点及命名空间、RAG 服务与索引版本。只切换银行后台地址。共享启动入口默认打开 Spring Micrometer OTLP 指标。共享 RAG 窗用 `-SharedProductRag`，由 Spring 装载索引、两边绑定同一个回环地址和独立 RAG token，并记录实际 Embedding 来源、索引就绪和引用。Spring 的目录回退必须保留检索原状态。Workflow 连接失败必须显式报资料服务不可用。D86 SDK 六角色沿原交付范围核证。
4. **按一套用例复核。** 继承原 P10 A01–A12、账户真源三件套、原人工七问及正式账本，按共享绑定、业务语义、平台信号、页面表现分层。PL-4 历史 22 EQUAL / 2 N/A、OFF 历史摘要和严格原响应对照分开登记。支持 A2 按同轮原回执互验，准出仍由独立复核。

[业务对齐方案](两栈业务实现对齐需求与方案-1107.md) · [账户真源规格](../specs/spring-account-truth-ssot-1108/spec.md) · [P10 原用例](../tests/observability/Jiuwen-Java高码-P10真实双栈同数据对照-测试方案与用例-1104.md) · [1101 双栈共享验收](../tests/observability/Jiuwen-Java高码-主线并发准出测试用例-1110.md#双栈共享底座验收)

两份 Java 包的共享检索子门通过。更新后的 `xop3qwen8bembedding` 在隔离窗构建 49 条文档的共享索引。两栈对稳利宝稳健版均为 `HIT`，索引版本和主引用 `product:WLB-WJ` 一致，未知产品均为 `EMPTY`。对话模型为确定性回环测试源。上次供应商 403 保留为历史原件。共享 UI、认证平台及正式准出仍按各自原生门执行。 [真实 Embedding 回执](../tests/observability/evidence/jiuwen-shared-product-rag-1110/real-embedding.json) · [历史受控与 403](../tests/observability/evidence/jiuwen-shared-product-rag-1110/receipt.json)

## 分工与启用条件

| 交付线 | 第一项与后续顺序 | 独占写域与交付 |
| --- | --- | --- |
| 收尾 Agent | 先核本轮两表、方案、用例和四份外包规格的冲突项。登记 B7-59、Maven 来源与 P10 历史范围。把共享登记和整体验收的协调职责交给主 Agent-1 后结束首批。 | 本轮审核与文档收尾。交接时列出已核结果、未闭项、待签证据与后置 P11/P12。 |
| 主 Agent-1 | 四场景按余额、推荐、正向解读、受限模拟转账顺序核现有同轮证据，补真缺页和入口。七问人工基线；按需接 P05/P09 的端到端业务输入、P02/P03/P04 最小生产依赖。缺产品源时先完成其他场景。 | 银行 Java、银行网关、业务测试驱动。独立银行候选和入口身份。手机银行 UI 源码在 `D:/GitHub/mobile-ai-bank-ui`，涉及本项目的前端更新在该仓按单写协调；1101 保留接线和取证，1102 只读。 |
| 并发 Agent-2 | 先收敛平台认证、同轮查询和日志钻取，复现主线 B7-59 播种风险。继而核对 P05 的平台端缺口、D73 银行真实发射的接收与拒算、D89/D97 未闭平台门，以及 R07/R08 有来源的页面项。 | `observability/backend`、`observability/frontend`、平台启动脚本、平台端测试；用户批准的三账号、两系统边界用私有 H2 复验。消费 Agent-1 固定银行制品和关联键。 |
| 并发 Agent-3 | 条件启用。先做离线可执行的 P06 先验来源复核、P07/AGT-020 原始来源和 P13 历史取证，及 P10 v2 原响应工具与归档自检。有有效输入再补工具差异。 | 独立 `scripts/observability/p06*`、`p10*`、对应工具测试或只读原件。初始仅离线，写域和 A1/A2 交叉时先移交。完整 P10 窗等待四场景与资源顺位。 |

## 并发执行

- 收尾已交接，三条执行线按总表并行。Agent-1 接四场景准出和人工七问的候选冻结，先把可用的银行同轮回执交 Agent-2。Agent-2 执行 OBS-4SIG 和 D64-T01 的平台查询与负控。Agent-3 先用新包执行 B7-49 离线准入核对，并复核 P06-SOURCE 已登记输入，先验缺项按原状态挂起。三线先各自登记独立回执，再按单写时段汇总。
- 各执行线在本线范围内平级，独立负责实现、专项方案、用例和证据，可以按已通过的层级直接交付并推进下一就绪项。Agent-1 兼任集成协调，处理共享资源冲突与依赖。跨线同窗由双方互验，正式转签或发布由协调人组织独立复核，再按原合同签收。
- 各线随做随记自己的专项记录。两份共享总表同一时段只由一人按 ID 合并。持有写入时段的执行线可以直接同步自己的行，也可以请当班协调人批量合并。写前重新读取最新版本，写后回读两表对应行。收尾 Agent 已完成首次同步，此后由主 Agent-1 安排写入时段。Excel「使用说明」与本条一致。
- 所有会话在 1101 核 cwd、分支、HEAD、暂存区和 dirty。工作区同一文件仅一人写。共享 `pom.xml`、`application.yml`、00/79、任务表与索引须单写交接。写操作前复核 `git diff`；提交和索引操作串行，必须带文件白名单。隔离构建用 create-only 私有源码/输出和私有 Maven 仓，现有外包工作树只读。
- 同时只安排一个整栈窗口。A1 负责银行业务驱动，A2 负责平台认证及查询，开窗者记端口段、私有 H2/Redis/SQLite、输出路径、PID/时间和收尾。其他会话可跑小型组件门或离线核对。输出冻结 manifest 与逐关联键原件，归档并校 SHA 后依规则回收当轮可重建副本。
- 跨线交接使用任务 ID、当前状态、源码或候选 SHA、完整命令和实际退出、证据路径、剩余条件及下一位 owner。依赖证据直接交消费方，跨线准出或正式账本的变更再进入集成复核。无凭据、无源、无运行按其状态记录。手机银行模型直连，沿现行配置受控引用密钥。模拟资金和认证数据都用隔离环境。

## 本轮工作记录

完成标准是统一两表状态/责任线和准出索引、留出可复制的四份下发词，以及逐行对账原正式案和历史登记。此轮为规划、记录与测试用例更新，未执行新原生窗口。旧手工、资金、FE-11 和正式结果按原案证据判定。

- 首次下发基线（交接-01 前）。原 Excel 为「主线并发执行版」，SHA-256 `553190c5e33a7e852209332b22b0d3f23932da8c25b6f130898e38955ff988bf`。工作项 217、正式案 94、历史登记 180、场景/专题索引 10。93 条未完成工作项的 ID、状态、优先级、交付线、顺位与处理位置逐行对账。两张明细表有实际筛选范围，当前状态为固定值列表。
- 首次合并渲染与导出时，渲染完成后进程退出异常。保留三张预览做版式核对，最终改为独立导出，实际退出 0。重新打开导出件复核筛选、决策索引、原 94 案和 180 条历史登记；原 Excel SHA 守恒。正式案净变化 0。

## 1110 交接-01 收尾与下一写入时段

本轮规则 2026-11-05.r2。交接基线为 1101 的 `bddb471cce1a0b64286b9d03faf57a2d66ebe057`，1102 只读证据头为 `b8d0f6b61222a6146c8c5b26df3d8297807841dd`。四份旧规格保留为历史快照，当前裁决通过下表交叉引用。原 A01–A12 继续适用。

| 历史规格 | 1101 当前裁决 | 关闭范围或责任与待件 |
| --- | --- | --- |
| [P10 开发设计（1104）](../../../mobile-ai-bank-demo-observation-1102/docs/specs/observability/Jiuwen-Java高码-P10真实双栈同数据对照-开发设计-1104.md) | 1102 末段 11 个提交按交付切片接收。1101 `0e70b7b` 提交 P10 v2 采集、PL、恢复校验和 C11 网关身份报文校验。P05 r18 仅在 `bddb471` 的接收回执中登记历史离线范围，采购运行驱动仍保存在 1102。P06/P09 依各自回执。 | 提交口径纠正关闭。[1101 最终接收](../tests/observability/evidence/jiuwen-closure70-final-intake-1110.json) · [1102 源、命令与结果](../../../mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen-Java高码-外包70续作与证据交接-1110.md) |
| [P10 运行窗口申请（1105）](../../../mobile-ai-bank-demo-observation-1102/docs/specs/observability/Jiuwen-Java高码-P10运行窗口申请-1105.md) | 历史端口和目录只随原窗口复用。实际 Java 构建采用私有固定 Maven 依赖闭包，记录源、有效仓路径和依赖 SHA，候选按原合同核外层及 `BOOT-INF/lib` 中实际嵌入制品。直接运行已冻结包时先核原冻结及装载。 | 约束已交实际构建线。主 Agent-1 管银行构建及 B7-43，并发 Agent-2 管平台构建，并发 Agent-3 管 B7-49 窗口工具。新候选由实际构建者交闭包和嵌套 JAR SHA。[1101 Maven 来源裁决](../reviews/Jiuwen-Java高码-外包阶段审核与主线接收裁决-1105.md) |
| [P10 同数据源与对照表（1107）](../../../mobile-ai-bank-demo-observation-1102/docs/specs/observability/Jiuwen-Java高码-P10双栈同数据源与对照表定稿-1107.md) | `0240` 历史闭包每栈 22 EQUAL + 2 N/A。回执串绑已在离线层纠正。旧 `truth-off2` 的 OFF 启动、HTTP 汇总、DOM 和回收仅按原腿复用，四条业务恢复为 `NOT_RUN`。离线恢复自检 7 项和对照 10 组按原范围复用。 | B7-16 已关闭原 UI DOM 抓取子门。并发 Agent-3 条件启用后先做工具审计，B7-17/B7-18/P10-RESTORE/P10/FE-11 后置。待新候选的各栈 v2 原响应、实际 owner 和可区分的原工具回退值，余额只计稳定性。A03 `RED`，FE-11 `NOT_RUN`。[历史恢复锁](../../../mobile-ai-bank-demo-observation-1102/docs/tests/observability/evidence/closure70-p10-platform-1110/p10-restore-contrast-lock.json) · [1101 同窗原件](../tests/observability/evidence/jiuwen-p10-fe11-entry-1110/authenticated-pair-review.json) |
| [P10 测试方案与用例（1104）](../../../mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen-Java高码-P10真实双栈同数据对照-测试方案与用例-1104.md) | 2355-auth 原 VIEWER 具备四项读权限及目标系统 grant，旧探针错读 `visibleSystems`，真实字段为 `readableSystemKeys`。原 200 保留，越权归因撤回。原平台 JAR 隔离矩阵按历史范围复用，无读权限 403，跨域显式查询 403、详情 404。保留 0025 原采集 FAIL。 | 历史归因纠正关闭。1101 的 B7-59 仍 `PARTIAL`，并发 Agent-2 按批准三账号/两系统、人工 grant、异账号 `manual-seed` 哨兵与两次播种合同施工并交原件。[1101 纠正记录](2026-10-05-遗留任务总表.md#1110-主线并发执行队列) · [1102 冷读与新负控索引](../../../mobile-ai-bank-demo-observation-1102/docs/tests/observability/evidence/closure70-1110-handoff/originals-index.json) |

- B7-39 文档核对关闭。[00 的 R37 撤回段](../specs/observability/design/00-现行口径与作废条款索引-0922.md#1030-r37十八轮复核1236同批同步)和[正式用例](../tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md)均以 EVT-10 `NOT_RUN` 为当前正式状态。[P06 源门](../tests/observability/evidence/jiuwen-p06-admission-1108/source-recheck-1110.json)仍为 `WAITING_SOURCE`，五轮 preSQL 5/5 只证投前 SQL。B7-22/B7-23/B7-31 由主 Agent-1 协调实际 00/79 写者，等并发 Agent-3 交独立执行/恢复账本、同一执行身份与有效双路、先验 schema v2 spec，再按原清单同批落地。
- 待签事项由主 Agent-1 协调。四场景 `PARTIAL`，人工七问 `NOT_RUN`，银行交同轮业务原件，平台核四信号和认证钻取。P05 同轮 THINK/Replay、P06/EVT-10、P07/AGT-020、R07/R08 公开原生摘要、Java 产品/RAG、C11 原凭据和 Core 外部 smoke 按各自缺源 owner 等待。D73 银行真实发射及 D89/D97 剩余适用平台与迁移门分开接收。P10 兼容性排在四场景之后。
- P11 升级/启停/回退和 P12 独立终审由主 Agent-1 排期，均 `NOT_RUN`。先齐原案前置，再按实际候选冻结、装载、适用原生门和独立复核签收。正式 94 案为 **85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP**，本轮净变化 0。
- 本轮共享登记写入时段由收尾 Agent 完成并释放。下一时段由主 Agent-1 排定和通知。各线按 ID 维护本线专项方案、用例、证据与进度，交付含候选 SHA、实际命令和退出、原件及缺件。两份共享表同一时段一人写，写前重读、写后两表逐行核。整栈窗口串行，共享发布按原合同。
- 两表核对覆盖 Markdown 队列 93 行和全部正式 94 案。Excel 217 工作项、180 历史问题与 10 索引的分域保持，最终 SHA-256 为 `427658835fcecbb5bf199e39db4a9d2084e1ab54feef7c616a07ea84c1c7d4f6`。Excel 导出及逐单元格对比退出 0。本轮运行验证为 `NOT_RUN`，按原候选复用所列证据。

