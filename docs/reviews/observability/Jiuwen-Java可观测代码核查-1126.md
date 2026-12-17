# Jiuwen Java 可观测代码核查（2026-11-26）

依据[阶段二四场景基线](Jiuwen-Java可观测基线-1125.md)，正式验收仍为 PARTIAL。本阶段推进平台系统目录播种修复与私有 H2/API 核验；A3 对照 Spring AI 核银行埋点与发射，A2 核平台接收、会话投影和指标查询。

**11-27 现役核查。** R4 及 Prometheus 已切换，沿用原 H2 与 TSDB。现役读回确认财富、转账图执行清单完整，正向 INFO 和实际失败轮 ERROR 均可按同一 Trace 查询。Jiuwen 的 RUN-011/012/014 在查询窗由 Prometheus 提供；Jiuwen 现役已从真实余额页面可信上报一笔 2190 ms，6h 和 24h 指标页均为 FRESH，查询源为 SQL 投影。Spring 现役签发及其他逐问指标留原状态。最新基金519066 标准预置真实 RAG HIT，Session 已完成，意图、Agent 路径及 Token 汇总仍缺投影。详情与旧失败均按[现行总表](../../plans/2026-10-05-遗留任务总表.md)记录。

## 已确认问题

| 编号 | 现象及首次缺失 | 可复用实现 | 验收判据 |
| --- | --- | --- | --- |
| OBS-4SIG / GRAPH-SUBRUN-CANVAS | 理财推荐的目录子图已发布。选中子图时右侧切到目录运行，左侧仍显示推荐主图。画布布局只依赖 Trace 的单个图定义；选中的 Span 只影响高亮。 | 复用现有图定义查询和布局，按实际选中运行的 graph/run/definition 身份选择图与执行证据。 | 复用原推荐 Trace。选中目录运行，左侧展示目录子图的 4 个执行节点及已有实测边。切回可恢复推荐主图。若无本子图定义，展示明确缺因或已采集视图。 |

同一 Trace 的[推荐主图](../../../tmp/test/agent3-wealth-r4-screenshots-20261126/trace-run-recommendation-69e0941eda812f35ba405eca4928b2d1-main.png)与[选中目录子图后的画面](../../../tmp/test/agent3-wealth-r4-screenshots-20261126/trace-run-recommendation-bank.wealth.catalog.v1-subgraph.png)显示上述差异。源码证据：[Trace 图定义解析](../../../observability/frontend/src/components/trace-detail/tvdModel.js#L528) · [画布定义布局](../../../observability/frontend/src/components/trace-detail/GraphRunView.jsx#L212) · [选中项高亮](../../../observability/frontend/src/components/trace-detail/GraphRunView.jsx#L458) · [现有图定义查询](../../../observability/backend/src/main/java/com/observability/controller/GraphDefinitionQueryController.java#L32)。

同一目录子运行的 R4 Span 已带内联定义。现有受权限约束的图定义接口以银行发布的内容哈希回读也返回 200，来源 `workflow_snapshot`，含 4 个节点和 3 条定义边。现象已定位到展示选图，当前样本可复用平台已有定义，无需新增 SDK 发射字段。[定义回读](../../../tmp/test/agent3-wealth-r4-screenshots-20261126/child-definition-readback-a1.json)

提交 `13aa9e1` 的真实页面复验可进入目录子图、点 `normalize_products` 保持子图并回主图。目录画布仍显示已采集调用：真实 `graph.definition` 使用 `graph_id`，前端解析只读 `graphId`，身份校验拒绝了这份定义。A2 补兼容并保持别名冲突拒绝，再用原 Trace 复验。[子节点截图](../../../output/playwright/a1-subgraph-regression-20261126/candidate-13aa9e1-child-node-fallback.png) · [回主图截图](../../../output/playwright/a1-subgraph-regression-20261126/candidate-13aa9e1-return-main.png)。

提交 `8e2d26b` 已在现役 8765 复验。在原推荐 Trace 上可查看目录 4 个节点，点击 `normalize_products` 保持在目录子图，从瀑布选择主运行后回到推荐主图。9 个 Trace 定向测试文件共 218 项通过。画布专项通过。[子图截图](../../../output/playwright/a1-subgraph-regression-20261126/candidate-8e2d26b-child-definition.png) · [浏览器回执](../../../output/playwright/a1-subgraph-regression-20261126/candidate-8e2d26b-browser-receipt.json)。

**1126 图一复核。** 这是「理财推荐」流程的商品目录子图 `bank.wealth.catalog.v1`。原手机会话点「理财」后返回 WLB-WJ。主图的 `recommend_catalog` 调用子图，真实图定义有三条串行边 `catalog-start → recommend_wealth_tool → normalize_products → catalog-end`。历史 `13aa9e1` 画面回退为 Span 父子关系，几个节点同属 `graph.run`。同一 Trace 已用 `8e2d26b` 回读正确定义并显示四个串行节点，仍须按实际证据另核执行边和覆盖完整性。[图定义回读](../../../tmp/test/agent3-wealth-r4-screenshots-20261126/child-definition-readback-a1.json) · [修复后同 Trace 截图](../../../output/playwright/a1-subgraph-regression-20261126/candidate-8e2d26b-child-definition.png)。

**1126 转账原件复核。** A4 的 `Confirm` 是 A3 手机端已跑会话的第 4 轮。A3 原件记录点转账快捷入口、选择 Tom、输入 CNY 1.00、点一次确认。A4 复用同会话做平台读回。此次可证 Demo 工具终态和同轮回执。后续正向统一从规定首页预置项进入并保存实际点击原件。[手机端回执](../../../tmp/test/agent3-transfer-r4-20261125-1605/transfer-e2e-receipt-20261125.json)。

## 其余缺口与处置

| 关联工作项 | 最先证实的缺口 | 后续范围与负责人 |
| --- | --- | --- |
| B7-14 / OBS-4SIG 会话用量 | 财富两案的实际银行 outbox 事件没有 Token 或 usage 字段。平台事件白名单已有 `tokens`。同轮 GenAI Span 有供应商用量。Spring AI 参考源码会发模型指标，但请求结束时给 SessionBridge 传的是占位 0，也不能作为逐轮用量真值。 | A3 核精确运行依赖的事件接口，优先复用现有类型，将可归属的真实模型总用量写入正确轮次。无来源保留未知；冻结接口不能承载，已按 SDK-SESSION-USAGE 登记最小可选字段，待核正式扩展签名。 |
| B7-14 / OBS-4SIG 业务结果 | 财富两案的 outbox 已携带 WAITING_SOURCE / NO_EXTENSION，且没有结构化 business_result。当前适配器生产 capture 仅接模拟转账。既有通用投影可以复用部分推荐字段。 | A3 在相同适配写域顺序补推荐和解读投影。先确定已有业务返回和权限白名单；保留真实失败与未知。 |
| B7-13 / Java 载体系统目录 | `WorkflowBankApplication.SYSTEM_KEY` 固定为 `mobile-bank-jiuwen-java`，但通用 `schema.sql` 漏播种；常用 mobile-bank 夹具曾有目录行、缺 workflow producer 映射，且显示名与 P05 夹具不同。新库是否带独立夹具会造成目录差异。 | 保留 Java 侧已批准 ID，在默认 schema 增幂等 system/producers，并与常用夹具及 P05 目录值对齐；只 CAS 升级精确旧别名基线，不覆盖管理员配置，不创建授权。`jiuwen-137-isolated` 六服务名单保持专用。7 项隔离 H2 通过；不改现役库、不重启 R4。 |
| D64-T01 / JAVA-03 指标 | R4 的已证读回显示 Prometheus 路由 UNAVAILABLE；SQL 仅回退到有样本的五分钟聚合。本机默认的 Prometheus 查询端口 9091 与标准采集导出端口 9464 均无监听。现役 4317 Collector 使用的运行配置只有 Trace 管道。标准 Collector 配置已有 MetricData 同时转存平台和导出 Prometheus 的路径，可复用该部分。 | A2 已修 RUN-004/005 fallback 的 `workbuddy_` 指标前缀，并用私有 Collector→Prometheus 验证 6 条预期序列及零计数缺席。现役路由与银行真实 MetricData、平台页面仍需同候选复验。 |

[银行事件字段回读](../../../tmp/test/agent3-wealth-recommendation-20261125-2110/session-projection-source-a1.json) · [平台会话字段白名单](../../../observability/backend/src/main/java/com/observability/session/SessionEventIngestService.java#L73) · [Jiuwen 业务结果采集](../../../demo/mobile-bank-jiuwen-java/adapter/workflow-bank/src/main/java/com/bankdemo/jiuwen/workflow/WorkflowBusinessResultCapture.java#L42) · [Spring 请求结束投影](D:/GitHub/mobile-ai-bank-demo/src/main/java/com/mobileagent/app/controller/BankController.java:221) · [平台查询与回退](../../../observability/backend/src/main/java/com/observability/service/MetricsQueryService.java#L314)。

阶段二四个精确运行已回读 Trace、会话和同轮 INFO，未见阻断该四条链的共同接收或日志故障。冻结业务包实际装载 `agent-service-adapters-agentcore-ext:0.1.3-bank-compat-1120-java06-01`（JAR SHA-256 `87C4C4782F3F592482682A99F021EF7B95C55A8D652B604FD64B15A2ADE923CE`）。已核其受控输入事件无公开 Token 字段接缝。维持 [SessionService 旧 Trace 回退范围](../../../observability/backend/src/main/java/com/observability/service/SessionService.java#L861)：仅旧 mbank-demo 使用历史回退，Jiuwen 不用它合计会话用量。

指标接线证据：[标准 Collector 导出](../../../observability/otel-collector/config.yaml#L117) · [Prometheus 抓取目标](../../../observability/prometheus/prometheus.yml#L14) · [现役 Collector 配置](../../../tmp/test/agent2-8080-maint-preflight-20261125/collector-4317-to-r3.yaml#L22)。整改时优先隔离 metric 管道，在新入口先验实际来源与查询命中，再协调共享服务。

Agent-1 正式预检回执和原始输出已收到：[receipt](../../../tmp/test/a1-metrics-preflight-20261126/rule-lint-receipt.json)、[stdout](../../../tmp/test/a1-metrics-preflight-20261126/promtool-lint-stdout.txt)、[stderr](../../../tmp/test/a1-metrics-preflight-20261126/promtool-lint-stderr.txt)。Prometheus 3.14.0 promtool SHA-256 为 773C3D4ED1ED05033C1C45AE70F901C5C0A7F4EEA1518B9A051C423EC42071D0，预检配置 SHA-256 为 BDF1E91772174E1C79FDD7911C81925679B224130B4FF5077DF94C3C91F5A5AF，预检规则 SHA-256 为 1C0ED18EA4EBFA58DDB766890E6BD022C3B3FA8108E88FD8991010AF970A4E83，实际退出码 3；原始输出确认 RUN-004、RUN-005 各有重复的固定标签 value recording rule。[现行规则](../../../observability/prometheus/recording-rules.yml)

### D64-T01：规则修正与隔离验证

**合同判定：保留毫秒与秒两种来源，每个 ID 只留一条固定标签 value 规则。** 物理名仍为 workbuddy:metric:window_value，标签合同仍为 metric_id/window/statistic/instrument；未增加 source 标签，也未改查询适配器。两侧使用相同的 sum without 标签清单归一来源及运行环境字段，保留 system_key、producer_id、endpoint 和其他业务查询标签。PromQL or 使用全标签集匹配：平台毫秒序列优先，GenAI 秒序列只在同标签集没有毫秒样本时回退，并乘 1000 转为毫秒。两个来源的 system_key 不同会保留为独立序列。正计数门过滤零计数窗口，避免 NaN 或伪造零。

本次新增隔离样本覆盖：

1. 仅平台毫秒源：RUN-004/005 输出原毫秒值；仅 GenAI 源：秒值乘 1000 后输出；两条路径各保留原 `system_key`，`metric_id/window/statistic/instrument` 与目录合同一致。
2. 同一 `system_key`、窗口和其余输出标签同时有两源时，只留下平台毫秒源的一个 `value` 序列；不同系统各自只有一种来源时，两系统都保留且不得串归属。
3. 零计数窗口结果缺席，不写 0 或 NaN；未修改现有无数据、Go 和半闭区间相关规则及用例。
4. Promtool 配置严格校验及规则用例均在私有环境运行；合成规则样本只证明规则，不证明银行业务运行发射。

使用同一 promtool SHA 和配置 SHA 独立复跑：check config --lint-fatal 退出 0；D64 三组定向规则用例退出 0；全量 test rules 退出 0（14 组，0 failure / error / skipped）。修复后 rules SHA-256 为 `09A742034947D72CCB523B7110DECCDBCDF848FBB5D235681B70CBCEFEAC67C7`，测试 SHA-256 为 `7596CA2AD369B73DE6701C1CA6E7B396558346CD73828ED57897ED7BDA0D5472`；逐命令结果及 JUnit 见 [规则回执](../../../tmp/test/agent2-d64t01-20261126/validation-receipt.json)。首次新增用例因 120ms 浮点表示误差退出 1；修正样本后14组全量规则用例通过，首次失败原件保存在 `tmp/test/agent2-d64t01-20261126-attempt-1`。

修正后的私有闭环已实际运行：loopback Collector 接收两次 OTLP HTTP 200，Prometheus 抓取 `up=1`，六条带 system/producer 标签的预期序列逐项匹配，零计数负控无结果；运行退出码 0，结束时四个私有端口均无监听。[本轮隔离回执](../../../tmp/test/agent2-d64t01-pipeline-20261126/runs/20261126-attempt-05/verification-receipt.json)。样本是合成 OTLP；真实银行候选 MetricData、现役路由和平台页面命中仍为 NOT_RUN/WAITING_SOURCE，私有闭环不替代这些门。

### B7-13：系统目录播种一致性与私有启动/API核验

项目规则要求 demo/mobile-bank-jiuwen-java 与平台 system_key 同名。WorkflowBankApplication.SYSTEM_KEY 已固定为 mobile-bank-jiuwen-java；不改 Java 常量。差异来自 E/1119 后端的默认 schema.sql 漏了该目录项，而仅验收夹具中存在，导致默认空库启动与显式场景夹具目录不同。

**修改**：默认 schema 增加幂等 ACTIVE 目录行、四个 service aliases 和 workflow/e2e 两个 producer 映射；常用 mobile-bank 夹具的显示名及 producer 映射与 P05 夹具对齐。只对精确匹配的旧三 service alias 基线做 CAS 加项，不覆盖管理员自有目录字段、不创建授权。jiuwen-137-isolated 的六服务名单保持独立。

**定向测试**：E/1119 MbankSystemSeedPreservationTest 7 项通过，Maven 实际退出码 0；覆盖默认 schema 重复初始化、service/producer resolver、常用夹具与 P05 等价、精确旧基线升级、管理员字段保留和不播种 ACL。原件与源码 SHA-256 见[验证回执](../../../tmp/test/agent2-systemdir-fix-20261126/verification-receipt.json)。

**候选启动与实际认证/授权 API**：打包候选 SHA-256 05326C30FFB2E13FE831B436E98E1E83A5CC20031E42DB2FD04E6AD09341B97F，只连本次私有文件 H2 与 loopback Redis；HTTP/管理/Redis 端口为 19390/19391/19392。健康检查 200，等待 SchemaInitializer 完成后才登录。管理员首登 /auth/me 为 mustChangePassword=true，改密、重新登录均 200，最终为 false 且能看到 Java 系统。新建两个私有 VIEWER：二者首登均强制改密；只给 VIEWER-A 授予 mobile-bank-jiuwen-java。管理端授权列表与 A 的 /auth/me 读回该单一范围；A 的 /metrics/history?systemKey=mobile-bank-jiuwen-java 返回 200 并回显 applied_systems；VIEWER-B /auth/me 范围为空，同一查询返回 403。运行脚本实际退出 0。

服务停止后重新打开私有 H2，SQL 实际退出 0：系统行是 ACTIVE，显示名为 Jiuwen Java 高码银行载体，service aliases 和两个 producer 均已落库；只有 VIEWER-A 有 Java system grant（另含一条内部播种标记），管理员与 VIEWER-B 的授权行数为 0，三账号 must_change_password=false。HTTP 和重开库证据见[运行回执](../../../tmp/test/agent2-systemdir-fix-20261126/runtime-api-attempt-17/runtime-api-receipt.json)及[重开库回执](../../../tmp/test/agent2-systemdir-fix-20261126/post-stop-h2-receipt.json)。私有端口已释放；现役数据库、R4 和 8080 未触碰。正式验收仍为 PARTIAL，本项只证明候选默认播种及私有认证/授权链。

### RUN-001 本机与云上对照

11-26 11:30 SGT，现役 R4 同一 API 和结束时间查询 RUN-001。本机 Spring AI（`mbank-demo`）和 Jiuwen（`mobile-bank-jiuwen-java`）的 6h、24h 共四个结果均为 `UNAVAILABLE`，查询源 `prometheus`，0 个点；API 本身返回 200。默认 Prometheus 端口 9091 实际拒绝连接，标准 scraper 出口 9464 无监听。A2 继续核有效路由及该窗客户端计时事件、Fact 和 SQL 回退，定位恢复范围。[API 对照回执](../../../tmp/test/a1-run001-readonly-20261126/same-platform-readback.json)。

用户提供的云上旧 Spring AI 截图里 RUN-001 的 6352.8 ms 来自 `sql-fallback`，标为陈旧，freshness 2009 秒。引用地址在本机访问索引，只用于对照页面和指标语义。截图只证明旧实例仍能查询历史点。

展示建议先复用已存有效指标点。大屏和全景的当前状态继续反映实时查询，在另一个「最近有效值」位置标注原时间、来源和陈旧程度。默认 24h 趋势保留，可按实际留存另加 7 天低分辨率趋势。扩查走既有 MetricQueryPort 的受治理范围，RUN-001 用原分布数据重新算分位数。无点保持空，不能把历史曲线填成新采样。留存和页面变更待设计确认及验证。

## 首批整改

- **A2 平台前端**负责 GRAPH-SUBRUN-CANVAS，只改 Trace 选图相关代码。使用既有推荐 Trace，核子图 4 个节点和 3 条定义边、实际执行标记及主图切回。先定向回归。
- **A3 银行适配**负责 B7-14 的事件来源与业务投影。先用现有回调验证推荐或解读的受控结构化结果。Token 的 SDK 扩展单独待核接口和用例。变更前确认既有在途文件归属，按一个模块串行。
- **A1**验收差分并核指标配置，随后排受影响场景最小复验。全程保留 OBS-4SIG PARTIAL 直至实际复验。

银行定向回归复用冻结包已用的 1119 Maven 写仓及三个只读尾仓。原候选 manifest 的测试退出为 0。本次只换目标测试，复用同一写仓，保持共享 POM 与活进程不变。[已核命令](../../../tmp/test/agent3-grpc-runtime-20261125-1258/candidate-source-manifest.json)

银行侧构建核查已确定：将旧 `business-result` 的坐标改为 1119 冻结依赖后，解析通过，整个模块在编译阶段缺 D86/P09 续接与恢复 SPI。这是现行方案已登记的整模块边界。本批先复用已验 H02 制品公开的推荐投影器和 capture 工厂，只在 workflow-bank 连接实际推荐工具并跑定向。解读单独核公开结算投影或最小独立投影模块；完整 D86/P09 依赖仍随原任务。指标下一步由 A2 仅准备隔离接线与真实样本验收，A1 复核后再安排窗口。

### B7-14 理财解读结果合同

冻结 H02 的编码器和现有平台验证器都没有理财解读类型。增加 `DEMO_PRODUCT_EXPLANATION_RESULT_V1`，沿用结果 schema v1。仅接受 `DEMO` 范围、`shared_product_knowledge` 工具、`COMPLETED` 结果、`TOOL_STATUS` 来源。回执只含 `product_code`、`document_id`、`source_version`，各为非空字符串，最长 128 字符，拒绝控制字符。

A3 负责从真实 `select_product` 执行回调取同一条 `HIT/HIT/RAG_KNOWLEDGE_BASE` 文档引用，沿用实际操作、尝试、结算与 outbox 身份。空结果、回退、无源和错误不生成成功回执。复用已有草稿及冻结源码，编出独立新候选。A4 负责平台校验、入库回读和会话页显示，覆盖错类型、错字段、错绑定与旧类型回归。A1 负责候选就绪后的真实模型和浏览器复验。当前实施中，实跑为 `NOT_RUN`。

共享 RAG 已定位到现役环回实例，沿上一轮候选启动器的本机凭据引用，仅供测试子进程使用。复验以实际共享 RAG 返回为准。[上轮实跑预检](../../../tmp/test/agent3-wealth-interpret-20261126-0205/source-preflight.json)

平台侧 `7c90eae` 已接收并展示三个字段，`07f5dbf` 的隔离 HTTP 用例核到接收 202、H2 同 producer 一条事实、授权 200 回读三值一致、无系统权限 404。受控事件的接收与回读通过，银行实际发射与页面 E2E 待验。[Surefire 回执](../../../tmp/test/maven-targets/observability-backend/target-20261125-230720/surefire-reports/TEST-com.observability.session.SessionBusinessResultHttpFileRestartTest.xml)

## SDK-SESSION-USAGE 接口设计

冻结制品的 `InputTurnBoundaryFactory.open(ServeRequest)` 与 `openOwned(ServeRequest)` 返回的输入边界在结算时冻结事件。现有 terminal 发布入口和业务结果 capture 分别处理终止事件和业务结果。候选扩展保留两个旧签名，给两个入口分别增加接收逐轮用量提供者的 overload。结算一次时读取可选整数并写入已有的 `safe_projection.tokens`。绑定完整的 session、turn、request、trace；正值和已测零值可写，未知、部分、越界或异轮用量省略字段。平台沿用现有字段白名单及其读侧。

11-26原设计拟验普通和 owned 两种入口、同轮正值和零值、缺一侧或非法输入、两轮串并行隔离、重复 finish/retry 的冻结字节和实际模型用量关联；“SDK未变更”仅为当日状态。

11-27已实施：SDK941新增可选来源overload，旧签名保留，来源归档dea1b9e；银行接线及图线程同一P05传播提交59da581。SDK31项/实际JAR44项、银行统一包120项、图上下文修复46项分别按各轮复用，不累加成Full。本次218包真实预置519066三条模型原usage合计3889，原outbox与平台同轮3889、意图及实际路径相符，本产品Token归集窄门通过。缺侧、未知、越界、异轮仍省略。逐内部modelExecutionId运行映射未捕获，仅组件/真实Core回环验证其去重与隔离；不以SpanID替代。原漏计2311及首传输超时保留，父案仍PARTIAL。[同轮UTF8原件摘要](../../../tmp/test/layered-routing-runtime13-context-1127/product-retry-01/projection-and-model-usage-utf8.json) · [原outbox回执](../../../tmp/test/layered-routing-runtime13-context-1127/product-retry-01/outbox-receipt.json)

## 11-26 账户首跑指标来源：独立只读核查

当前账户新L2路由FAIL仍由A4修复，A1通知固定候选后再复跑；本核查复用18:07–18:08两栈首跑原件，不重新发业务。固定查询窗为18:05–18:15 SGT。执行 `tmp/test/agent2-account-query-1126/read-metric-provenance.ps1` 与 `summarize-metric-provenance.py` 均退出0；14次认证平台指标查询、4次Prometheus历史查询均HTTP200。银行请求0、服务变更0、数据库文件打开0。原件与SHA：`tmp/test/agent2-account-metric-source-1126/attempt-01/receipt.json`；解析结果 `provenance-summary.json`。

### 生产修复

11-26 初核时尚未修改规则或运行配置。新增本线可独立整改项 `PROM-NATIVE-TOKEN-01`：Jiuwen原始 `workbuddy_gen_ai_client_token_usage_total` 已到Prometheus，具有系统、producer、模型和input/output类型标签，没有ai_metric_id/ai_metric_kind；初核时RUN-011/012 recording rules仅匹配这两个平台标签，故固定窗没有Jiuwen的RUN-011/012 recording序列。11-27 已完成兼容修复、同身份优先去重及错源/缺源/重启等20组规则验证；现役尚未装载，不能归因为银行没有Token源。源码/候选/实际命令及状态以[11-27专项续记](Agent2-重启恢复与平台接收-1127.md)为准。

### 测试与证据补强

| 项目 | 实查结果 | 结论范围 |
| --- | --- | --- |
| 两栈模型耗时 | Prometheus均有原始耗时序列及固定窗RUN-005 recording序列。Spring为毫秒源，Jiuwen为秒源。平台RUN-005两系统各经SQL回退返回历史点，状态STALE。 | 原始采集与平台查询来源已区分；SQL回退结果不是本次Prometheus命中，未直接读冷H2事实行。 |
| Jiuwen Token | Prometheus有input/output原始Token序列，但无该窗RUN-011/012 recording序列；平台相应查询各经SQL回退返回6点。 | 已有真实源，缺Prom规则接线；不能再统一写“银行Token未发射”。 |
| Spring Token | 原始Token及RUN-011/012 recording序列均存在；平台相应查询各为SQL回退3点。 | 仅确认窗口来源，不把桶合计当账户单轮。 |
| 逐轮归属 | 两栈原始Metric标签均无session/turn/trace；窗内Spring模型count首末差10，不等于账户Trace的1个模型调用。Jiuwen部分原始累计序列有首末下降。 | 有其他运行或计数重置等未核因素，不能用首末相减签逐轮；累计下降仅记现象，不武断归因。 |
| RUN-001/002/003 | RUN-001两系统在固定窗均NO_DATA；Spring RUN-002/003为SQL回退历史点，Jiuwen二者NO_DATA。 | 不复用16点旧RUN-001样本代签18点账户首跑；不借旧ReAct指标签新L2。 |

### 正式案净变化与下一步

OBS-4SIG/JAVA-03仍PARTIAL；新账户L2首跑路由FAIL不变。A2下一项可独立准备PROM-NATIVE-TOKEN-01私有规则与定向用例，无需A4银行候选或整栈窗口；完成后再交A1接收与安排运行配置装载。权限专项可用私有H2继续，图/日志可用冻结原件继续；不占用A4公共路由写域，不对现役权限或业务库写数据。
