# Jiuwen Java 与 Spring AI 双栈拉齐交接说明

**v0.2 · 定稿 · 2026-11-28（东京时间）**

这次只接两项优先任务：**手机银行业务拉齐**、**可观测拉齐**。业务以 Spring AI 的正常手机入口与共享业务数据为对照，Jiuwen Java 走自己的实现，比较用户可见结果、错误和副作用。可观测以同一轮真实请求为单位，从业务源查到平台的 Trace、Session、日志、指标及关联页面。两项总体仍为 **PARTIAL**。本文用于分派与接续，正式状态以主账本及对应专项原件为准。

## 2026-11-30 接续

- 1119 工作树的日常开发分支是 `dev-jiuwen`，跟踪个人 GitHub 的 `origin/dev-jiuwen`。发布分支为 `master`，从已验收的 PR 分批合入。同名分支各自同步到个人 GitCode 的 `gitcode`。下文 11-28 的分支名、HEAD、依赖和运行状态均为当时的快照。1101 仍保留旧工作树和未提交内容。
- DEMO 正式分支已收录驾驶舱 V2、Spring 模拟购买绑定与共享 SQLite 账户、Jiuwen 工作流银行升级和 Spring 余额卡终态传输。对应 GitHub PR [#1](https://github.com/michael-lin-45/mobile-ai-bank-demo/pull/1)、[#2](https://github.com/michael-lin-45/mobile-ai-bank-demo/pull/2)、[#3](https://github.com/michael-lin-45/mobile-ai-bank-demo/pull/3)、[#4](https://github.com/michael-lin-45/mobile-ai-bank-demo/pull/4)、[#5](https://github.com/michael-lin-45/mobile-ai-bank-demo/pull/5)。常规推荐和筛选仍缺结构化卡的数据生产端，产品展示的夹具证据维持原范围。
- Java 银行的新依赖以 [11-30 七仓和银行源锁](../../demo/mobile-bank-jiuwen-java/adapter/owned-sdk/bank-java-post1-1130/source.lock.json) 为准。正式候选 407 项测试通过，194 个嵌套依赖与开发包逐项 SHA 一致，隔离启动 `runtime-info` 返回 200。真实手机、模型、向量 RAG 和订单卡复验仍为 `NOT_RUN`。Python Core、Python Runtime、Swarm 和 Studio 作为独立消费者验证，Swarm 和 Studio 的原始官方测试异常保留在源锁。
- 本机正式包从批次目录使用独立 Maven 仓 `E:/worktree/1101/jiuwen-seven-upgrade-1130/maven-repository`，并将同批 `m2-solution` 作为只读补充缓存。异机先按源锁重建 Java 定制坐标并校验旧锁定材料，再从仓库根显式传入 Maven 仓和工作流银行 POM。Git 交付包含源码补丁与指纹。
- 手机 UI 仍从独立仓的 `dev-obs` 接续。双语专项 `4d43ad0` 已是该分支祖先。UI [PR #1](https://github.com/michael-lin-45/mobile-ai-bank-ui/pull/1) 保持草稿，正式候选的真实手机订单卡仍待核验。

## 1. 从哪个工作树开工

| 位置 | 快照与用途 |
| --- | --- |
| `E:/worktree/1101/jiuwen-dependency-upgrade-1119` | **本任务主工作树**，`codex/jiuwen-dependency-upgrade-1119`，核对时 HEAD `71052d0966d989ff5a8f8a219eb6563cee8cb767`。含银行适配、平台、源锁和近期证据。已有未提交代码、配置、总表与证据，不能把当前工作目录当成可覆盖的干净基线。 |
| `D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101` | 原 1101 银行集成工作树，`codex/jiuwen-mainline-1101`，核对时 HEAD `6dad249`。保留既有改动与历史，和 1119 属同一产品 Git 历史的不同分支。 |
| `D:/GitHub/mobile-ai-bank-ui` | **1119 双栈共用的手机银行 UI 基线**，独立前端仓，分支 `dev-obs`。1119 的 runtime21 启动回执记录 UI HEAD `d1f34a9498f2f93ea6eae065efee334cc5c61231`，启动入口见下。 |
| `D:/GitHub/worktrees/mobile-ai-bank-ui-observation-1102` | 同一手机 UI 仓的观测专项工作树，分支 `codex/jiuwen-closure70-ui-1103`，HEAD `f6e88c7`。其 11 个已跟踪文件改动和 6 个未跟踪源文件已由 `3e6c978` 收录，经 `3d8270b` 合入 `dev-obs`，1119 联调从上面的共用基线启动。 |
| `D:/GitHub/` 下七个 Jiuwen 开源仓 | 框架源码仓。Python Core 实际目录是 `openjiuwen-agent-core`，其余为 `agent-runtime`、`jiuwenswarm`、`agent-core-java`、`agent-runtime-java`、`agent-solution`、`agent-studio`。原工作树保留，六个有本地改动。 |
| `E:/worktree/1101/jiuwen-tag-merge-1127/` | 上述七仓各自的独立合并工作树，可在这组目录复核官方 Tag 和本地合并结果。详细分歧、定向验证及 Fork/PR 状态见 [分支合并记录](../../../jiuwen-tag-merge-1127/分支合并.md)。 |
| `E:/worktree/1101/agent{2,3,4}/`、1119 的 `tmp/test/` | 原作者当次运行、产物、失败、补丁与交接回执。异机 agent 只能看到已移交的文件；仓内精选证据优先，私有原件按需取用。 |

**七仓合并和银行依赖升级是两个动作。** 1119 按 [Java 基线源锁](../../demo/mobile-bank-jiuwen-java/adapter/owned-sdk/bank-jiuwen-release-1119/source.lock.json) 和 [银行消费 POM](../../demo/mobile-bank-jiuwen-java/adapter/workflow-bank/pom.xml) 解析依赖，官方起点是 Java Core `v0.1.17`、Java Runtime `v0.1.4`、Solution `v0.1.3`，再加银行受控制品和源归档。候选包还固定会话/推荐 SDK `0.1.3-bank-session-recommendation-20261127-01` 与 GenAI `0.1.2-bank-workflow-server-turn-20261127-01`。七仓 checkout 改动不会自动进入 1119 的 Maven 解析或已冻结 JAR。两条优先任务继续用现有锁，版本迁移需要新候选与实际运行证据。

| 2026-11-27 七仓合并快照 | 结果 |
| --- | --- |
| Python Core `v0.1.21`、Python Runtime `v0.1.1`、Swarm `v0.2.9`、Studio `v0.2.1.post6` | 使用各自官方稳定 Tag。 |
| Java Core `v0.1.17.post1` / `ec715667` | 保留本地 Span 会话标识，草稿 PR #553。 |
| Java Runtime `v0.1.4.post1` / `2c8c09d5` | 保留 `getAgent()` 只读扩展入口，草稿 PR #274。 |
| Solution `v0.1.3` / `5b228d147` | 官方 SkillHub/Guardrail 与本地会话桥接的冲突已解决，本地定向回归通过。P161 请求身份与延迟结算仍按用户决定另行迁移。 |

代码入口：Spring AI 从根 `pom.xml`、`src/main/` 开始。Jiuwen 银行适配在 `demo/mobile-bank-jiuwen-java/adapter/workflow-bank/`，源锁与可重建交付在 `adapter/owned-sdk/`。平台在 `observability/backend/`、`observability/frontend/`。采集与录制规则在 `observability/otel-collector/`、`observability/prometheus/recording-rules.yml`。先读 [项目 AGENTS.md](../../AGENTS.md)、[银行载体入口](../../demo/mobile-bank-jiuwen-java/README.md) 和 [根 README](../../README.md)。

### 配置与运行接续

- **1119 手机 UI 启动入口。** 在 `D:/GitHub/mobile-ai-bank-ui` 下运行 `node node_modules/vite/bin/vite.js --host 127.0.0.1 --port 5187 --strictPort`。Jiuwen 运行实例向 Vite 进程传入 `VITE_BACKEND_HOST=127.0.0.1`、`VITE_BACKEND_PORT=18090`、`VITE_API_PATH=/api/jiuwen/workflow-bank/chat`、`VITE_OBS_TARGET=http://127.0.0.1:9090`，手机入口为 `http://127.0.0.1:5187/`。启动前核当前 UI HEAD、端口和后端身份。对照 Spring AI 时复用同一 UI 源码，按其已核实的后端端口和 API 路径设置代理。双栈脚本通过 `-LegacyUiRoot` 指定共用 UI 目录。[实际启动脚本](../../../agent3/nested-run-e2e-1127/runtime21-nested-owner-1127/start-uis.ps1) · [启动回执](../../../agent3/nested-run-e2e-1127/runtime21-nested-owner-1127/ui-startup.json) · [双栈窗口入口](../../scripts/observability/p10-dual-stack-window.ps1)。
- 两栈对照应核实共用手机 UI、物理账户 DB、产品目录和 RAG 服务、需要时的 Redis 与同一观测平台。记录服务实际解析的引用、版本、SHA 和端口。比较同场景时尽量使用同聊天模型、同模型选项，同源身份通过各栈真实配置区分。共享 DB 对照走只读核验，转账只用 Demo 模拟执行。
- **Embedding 按用户确认使用讯飞 `xop3qwen8bembedding`，768 维。** 1119 的 `config/application-local.yml` 与当前工作文件 `src/main/resources/application.yml` 已核到相同模型与端点。交接核查时，讯飞 RAG 配置已在 D 盘集成分支提交为 `6dad249`，1119 接续以本分支的配置提交和本机生效配置为准；`application-local.yml` 被 Git 忽略，凭据由本机受控配置提供。接续业务仅切聊天/路由模型，沿用已确认的 embedding。
- SenseNova `sensenova-6.8-flash-lite` 在 runtime21 两次请求被限流，已保留首败和唯一重试。`qwen3.6-flash` 作为受控运行级备选，已经实际完成推荐。两次失败、旧 runtime22 只到选择卡、成功的 runtime23 各有独立回执。
- 最近成功银行制品 `BA84AEFAC4EF27E7E79EAD7F096F1B80B190EDE4C4705BDEF18FEEF9229E421B` 来自源码 `1d3b427`，46 项 Maven 与实际包 46 方法分别通过。runtime23 已停止。交接核查时在本机未找到下列既往端口的监听，旧 PID 仅用于原件溯源。接续应从真实配置和所有者重新确认，按 [载体 README](../../demo/mobile-bank-jiuwen-java/README.md) 先查状态再安排启动。
- 既往端口用于找入口：手机 `5187`，Jiuwen 银行 `18090`，Spring AI/共享 RAG `18085`，平台 UI `8765`，R4 API/管理 `9090/9092`，Prometheus `9091`，Collector OTLP `4317/4318`、Prom scrape `9464`。旧健康记录不能代替当前运行绑定。

## 2. 已完成到哪一步

### 手机银行业务

| 场景 | 已有真实证据 | 下一项验收 |
| --- | --- | --- |
| 账户余额 | 正常手机预置查到 `85300.50 CNY`。同轮账户业务回执、实际模型 Token、Session、Trace、日志和四节点账户图有原件。 | 新统一候选中核两栈同一账户、币种、金额及卡片。账户缺失按既有合同验收。见 [账户专项](../reviews/observability/L2账户查询-Spring对照与接入-1126.md)。 |
| 理财筛选与推荐 | 最新使用 BA84/runtime23，从手机实际点“看看有什么理财产品”再选“基金”，返回一张 `HTF-WJ / R2` 卡，第二轮 `recommend_wealth` 回执为 AVAILABLE、推荐数 1。 | 保留追问轮 → 选项轮；比较结果卡、推荐数、取消或空结果口径。手机首轮显示等待用户且带 INTERRUPTED，后端记 completed，先比对设计和已有事件，判断预期语义还是展示缺陷。 |
| 模拟转账 | 正常 UI 输入后仅一次明确确认，确认前 0 执行，确认后唯一模拟操作、500 CNY、`TR-DEMO-0001`、attempt 1。 | 继续守住确认前 0 执行及确认后唯一业务执行，独立验证相关取消/重放缺口。历史只有部分计时 ACK 证据，逐事件 SQL 关联仍缺。见 [推荐与转账专项](../reviews/observability/L2-TRANSFER-WEALTH_FILTER-可观测核对-1126.md)。 |
| 产品解读 | 手机标准预置 `519066`，已真实完成 RAG HIT、产品资料和模型解释，引用 `product:519066`，源/平台 API 有产品业务回执。混合系统 Trace 的产品图已在 213D 后端认证读回 7 执行、6 边，保留全局混合系统语义。 | 用原 Trace 收尾 Session 产品回执 UI 和完整平台页面门。之后按统一候选核两栈同 RAG 版本、引用、可见字段和当前 B7-47 要求的 HIT/EMPTY。见 [产品业务复验](../reviews/observability/产品解读-真实模型与capture验收-1127.md) 与 [混合系统图](../reviews/observability/PRODUCT-GRAPH-INTAKE混合系统图查询核查-1127.md)。 |

runtime23 原始索引为 [最终回执](../../../agent3/qwen-runtime-e2e-1127/runtime23-qwen-wealth-1127/final-receipt.json) 和 [手机截图](../../../agent3/qwen-runtime-e2e-1127/runtime23-qwen-wealth-1127/evidence/phone-wealth-result.png)。Session `s0cc1e70c4d44`，两条 Trace `2641873d576e7d3aead4ef260c90a0e0`、`6afc6db24055b15e8119fd022e769ac1`。两轮共 4 次 Qwen 调用，认证 API 两轮皆 completed，11/22 spans、各 1 条同轮日志，Token 2440/319，按请求起点的 TTFT 2442/1062 ms。Outbox 两事件 SENT/attempt 1，平台读回 4 个完整图运行、16 个节点执行，含推荐目录子图。该成功轮补足 BA84 可真实进入子图的证据，SDK 原始父子纳秒及结束顺序仍需按生命周期专项判据核收；旧 429、基金轮/账户当时 NOT_RUN 的记录继续保留。

### 可观测

| 项目 | 已证范围与剩余缺口 |
| --- | --- |
| 接入、Trace、Session、日志 | 平台默认 ALL，Jiuwen、Spring 与普通第三系统的合法来源可接入；同源 Trace/Log/Metric 与认证回读已有实际证据。明确来源资格、身份与 ACL 仍适用。失败轮 ERROR 日志和真实失败根状态已有窄验。Session 路径、逐轮 Token、业务回执可同源对账，细分 Token 与遥测完整性继续按来源状态展示。见 [全源接入](../reviews/observability/Agent2-默认全源接入-1127.md)、[Session 投影](../reviews/observability/B7-14-Session投影与图线程修复-1127-A4.md)。 |
| 路由图与产品回执实页 | PNG 正常导出已实页验收。后续核同毫秒路由排序、事实边回放、同域 SWITCH 显示、Session 产品回执 `INVALID_EXTENSION` 的修复是否进入实际前端包。账本记录私有组合 159 项及 build 通过，实际完整 App 门未签。失败 Trace 后端 `ERROR` 和产品图 API 后续已通过窄验，页面仍独立验证。 |
| `RUN-001` | 客户端签名计时已有真实余额单轮 ACK、SQL 投影、6h/24h 平台页回读。Spring 等价新样本、逐 `metric_fact` 事件关联按实际缺件标记；6h/24h 卡片按窗口解释。 |
| `RUN-002 / RUN-003` | 分别是服务端业务轮时长、首个可见业务内容发布时间。原业务实跑曾遇到 DELTA 覆盖与空统计被标 FRESH。Collector 已将累计转换限于 Prometheus 分支，后端保留 DELTA；查询有效性已修，随后真实产品/账户窗口读到累计原始计数 2 和有效 Prometheus 窗口。仍需补两栈同口径和页面对照，按需核取消及 ACK。RUN-003 是业务帧发布时间，包含合同定义的可见错误/追问，浏览器收到的时间需另有证据。 |
| `RUN-004` 与其他指标 | RUN-004 是已验证 streaming 模型的首有效输出，保留 model dispatch→首输出与 root→首输出两种分母，分别与模型和请求字段对齐。四场景已有实源，旧转账脱敏、旧产品 clock 异常留历史；新产品/账户及 Qwen 推荐有正证。RUN-005/011/012/014 各有历史系统窗口证据，统一候选需核各自来源与有效值。Qwen 这轮有 12 批工具 MetricData 留样，Prometheus/MetricQueryPort 未运行。 |
| 工具计量 `AGT-020` | 既有来源页显示共享累计且 STALE，正式目录仍 `WAITING_SOURCE`。下一步核实际工具执行身份、计量语义和正式映射资格。空值保持空值，窗口增量不能回推单轮或代替真实工具执行。 |

计量依据：[TTFT 合同](../reviews/observability/TTFT真实来源与RUN指标差额核查-1127.md) · [四场景真实模型](../reviews/observability/TTFT-四场景真实模型复验-1127.md) · [真实产品与账户](../reviews/observability/产品父子时钟修复-真实预置复验-1127.md) · [服务端业务轮](../reviews/observability/服务端业务轮-RUN002003-双入口运行回执-1127.md) · [Collector 转换](../reviews/observability/Collector-DELTA-Prom累计转换核查-1127.md) · [工具来源](../reviews/observability/Agent2-工具原生计量来源诊断-1127.md)。

## 3. 可分派的三个工作包

| 工作包 | 建议负责人和写域 | 第一件事与可交付结果 |
| --- | --- | --- |
| **业务对照与统一候选** | 一位业务 agent，限银行适配与需要的对照测试。共享 UI 变更先与页面负责人对齐。 | 用第 2 节的原件对齐四场景的入口、数据和预期。冻结一组 Jiuwen/Spring 候选与环境绑定，再按授权窗口从正常 UI 执行必要差异门，重点补 Spring 侧的新同环境原件。交逐场景对照、差异归因、失败停点及可复跑入口。 |
| **观测页面与图回放** | 一位前端/平台 agent，限平台前端与明确需要的查询接缝。 | 先用原账户 Trace、`57582ca5e8c06ada308e3f4eb19e7c5d` 产品 Trace、runtime23 两个 Trace 核实际页面。接收私有修复前先以当前源码和实际制品判定仍缺哪些路径；历史完整 12/14 路径补丁含已接后端差额，按当前前端缺口提取。交同轮 Session 回执、Trace → 图 → 节点/日志钻取及截图。此前一次完整 App 尝试被自动审批拦截，按当前可用权限重核该动作。 |
| **指标和来源闭环** | 一位计量 agent，限平台指标、Collector/Prometheus 或银行计量源中明确划定的文件。 | 先复用既有 RUN-001/002/003/004 原件，列 Spring 与 Jiuwen 的来源、单位、起止点、标签、时窗、有效样本判据和回退。优先补统一候选的合法 QueryPort 与页面对照，核 AGT-020 首缺后提交最小接缝。交源证据 → 接收/事实或规则 → 查询 → 页面矩阵。 |

主线接收人负责 1119 的共享索引、最终提交、运行资源串行调度及账本更新。每个执行 agent 先报实际基线、所领任务、拟改文件、证据判据和运行资源。独立工单使用隔离 worktree 或分支、输出目录与缓存。共享端口、DB、Collector、Maven 缓存与 Git 索引需指明所有者，安排统一装载时只消费已锁定的候选与已保留的回退包。先完成所领任务的只读定位与定向实现；真实输入按已授权窗口执行，遇到供应商限流保留首败和未运行场景。历史父案及七仓升级、P161、无关总表事项后置，只有明确挡住上述工作包时才提到本批。

## 4. 怎么验收和回传给主线

1. **业务验收。** 针对每个正常预置入口给出两栈候选绑定、实际 UI 步骤、同源数据口径与业务结果。推荐以实际点选选项为证；转账提供确认前后执行数和操作身份；产品提供真实 RAG 分支及引用。各案可按影响范围复用原件，重跑记录绑定新候选。
2. **观测验收。** 对同轮绑定 `systemKey / producer / sessionId / turnId / requestId / traceId`，按场景另附 attempt 或 graphRunId；核源事件、平台 API、页面。指标另记来源、区间、单位、计数与聚合语义。`FRESH`、HTTP 200、组件 PASS、窗口总量和真实单轮结论分别记录。
3. **回传材料（同机 Agent）。**

   - **交付目录。** 接手 Agent 将本次材料放在自己的独立目录 `E:/worktree/1101/<agent>/<任务ID>/delivery/`，实际回传时给出完整绝对路径。目录内交 `HANDOFF.md`、`manifest.json` 及必要的补丁和精选证据。交付说明列出精确文件清单、基线与提交号或补丁 SHA、制品 SHA 与实际加载确认、实际命令及退出码、原件路径、回退入口、当前状态和下一步。失败、未观测、缺来源和未运行分别记为 `FAIL`、`NOT_CAPTURED`、`WAITING_SOURCE`、`NOT_RUN`。
   - **在主协调对话回传。** 接手 Agent 先在自己的任务对话回复摘要，由任务发起人把这四项贴到发出本交接稿的主协调对话：`任务 ID｜当前状态｜交付目录绝对路径｜下一步或阻塞`。
   - **统一核收。** 由主协调对话中的 Codex 担任汇总者，在 `E:/worktree/1101/jiuwen-dependency-upgrade-1119` 主工作树核对交付清单、SHA 和证据范围，统一接收入仓范围内的文件，并依据同场景矩阵更新验收父案。交付原件保留在各 Agent 的目录。
4. **外部 agent 最小移交清单。** 本文、1119 的可获取 Git 引用、协商纳入的未提交补丁、所领工作包的源锁/重建配方、专项报告和精选证据。异机接手优先给可重建的源码及原件索引；凭据、私有配置、整库、完整业务 I/O 与整份 Maven 缓存保留本机，凭据通过各自授权入口注入。

权威入口：[遗留任务总表](2026-10-05-遗留任务总表.md)（`OBS-4SIG`、`D64-T01`、`B7-14`、`B7-47`） · [可观测项目规则](../agents/src/06-obs-project.md) · [现行设计口径](../specs/observability/design/00-现行口径与作废条款索引-0922.md)。账本部分行保留了当时的开放状态，接手续读后续专项实证和本文件所列最新运行原件。
