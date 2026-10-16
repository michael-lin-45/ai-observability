# Jiuwen请求内SQL复用与回归防护验证（2026-10-12）

## 当前状态

本有限包完成：源码完整回归、保库新制品、原生兼容与两轮冷端测量已完成；性能仍OPEN，不签整体发布。承接72 N.29及[施工与测试设计](../../plans/jiuwen-resume-20261004/sql-request-reuse-1012.md)，dev-jiuwen HEAD2608496及当前dirty；只改SqlMetricQueryAdapter生产文件、无schema/profile/端点变化，不清共享历史，不升级七仓/SDK。正式84 PASS/121 NOT_RUN/24 BLOCKED保持。

## 已执行与失败保留

- 后端配对防护新增4例：多根首根、全零parent、坏根完整业务包络、最后L0实际不同HTTP父根；预期均手算。第一轮16例1F1E是夹具纯技术被列表过滤、误以为最后链丢实际HTTP父，已按既有策略修，不冒称产品RED。后续复核将共根改为旧1000/新400，必须指向新400才能通过，16/16已实际运行。
- 前端真实buildTvdTrace→WaterfallView父1000/子300起点200时长：轴、30%位置/20%宽度、原200ms及子选择4/4首绿；仅补覆盖不假造生产失败。
- 首性能夹具编译使用不存在的HISTOGRAM枚举，改本仓TIMER；sourceSeriesKey须64位digest已纠正，一次PowerShell逗号-Dtest未引用被拒已修。均保日志，不算预算RED。
- 有效预算RED：19例2F0E，真实H2授权三系统执行3SQL（期望1）、30事实重叠直方图141次JSON解析（期望不超过90）；数值/count/sum/P95手算均通过。然后最小请求内批读/按系统分回原聚合、IdentityHashMap惰性解码，默认fresh定向44/44，SQL1/JSON86、1441窗口样本读取5397预算保持。
- 复核发现新预取改变未知metric错误顺序；追加真实H220例1F0E（未知ID期待零SQL却1次），恢复空授权短路后catalog.describe、SQL之前校验。修后默认fresh全量target-20261012-020204已完成：201 XML求和1131/1131，0F0E0skip，BUILD SUCCESS、6:44、exit0；未知ID零SQL通过，不以修前44代签。
- 最新前端完整105文件898/898、421.61s、exit0，build50.38s、exit0。既有chunk/deprecation/React测试警告仍保留，不声称无警告。

## 独立限定复核

只读审查者identity_native_clock_review_1012：无Critical/Important；未知ID校验与最后L0夹具两个Minor在修后源码复核关闭，原AXIS-4及多策略配对覆盖亦补齐。不修改原审查历史快照，不称审查者独立运行测试。授权范围IN谓词/空授权零SQL、QLT-011 RAW、canonical原JSON去重、累计基线/reset/混代/DELTA/STALE及局部生命周期未见回退。

set-aside裁决：生产DB计划/大授权集合峰值内存需要容量证据，当前仅签Demo范围且不据静态推性能改善；动态目录跨系统一致快照非旧合同，本包不悄加；229全案/生产SLO/无关LangChain不在限定审查范围，继续开放。默认fresh全量/新部署/冷端/原生不能由静态复核代签。

## 证据入口

所有当次日志在tmp/test/jiuwen-task6/sql-request-reuse-20261012；[精选证据清单](evidence/jiuwen-sql-request-reuse-20261012/manifest.json)记录35份来源、字节及SHA256，均已核副本相同/JSON可解析/本机凭据无泄漏，含两轮冷端、原生/指标/页面/撤权、Java、停库/最终摘要和新制品provenance。正式判定仍只看OJ/T0账本，以下切片不批签。收尾ledger守卫10/10、remaining工具10/10、四账本check、table_pipe_audit真缺陷0、git diff --check均exit0；既有LF/CRLF提示保留。未新提交推送。

## 保库部署与第一轮原生结果

旧7树按身份停止，stopped-reuse只读正常关闭H2后严格脚本冷备：834199552字节，源/副本SHA256同为B67FF0B4356ACD4889AFBD974A1A16F046E948EC281E9B4C8A3C6298DCAD1705；未删锁。默认fresh manual-20261012-101522 READY7/7，实际Java63400加载target-20261012-021524，SqlMetricQueryAdapter及DecodedFacts类SHA已留证。启动日志明确retention.days=0。

原Swarm四角色+可靠源ACK丢失重投/平台事实/Replay/非空Trace/日志5/5，五页面/七Tab1/1，原值完整5m双跑1/1（955源点、70匹配、0差异、查询前窗口已闭合）、部署SQL2/2、六页撤权6/6，独立runner exit0。共15项兼容检查通过，另冷端测量1项，不拿它们批签229原案。截图自查大屏已收敛、900px诊断主要内容可见，缺数仍暂无数据。

首冷端：应用新JVM/空浏览器/SQL缓存关、8授权系统/96目录、scan0→1，HTTP16791ms、DOM22624ms、七Tab28736ms；比旧样本更慢，性能仍OPEN。后续两次请求跨窗口而非稳定同窗hot，原始kind均WINDOW_ROLLOVER（6320/64ms），重建7083ms，不能擅改为两次hot样本。部署checkpoint与首次API登录/冷请求有时间重叠，明确作为非严格隔离诊断样本保留；不据此证明生产回归或免责，安排无此重叠再测。

保库摘要：历史604会话/1405轮次内容SHA与部署前相同，角色关联SHA相同；部署checkpoint时账号76。auth_user SHA在首次登录后改变，不能声称账号全行摘要不变。追加冷备诊断副本与当前库字段级只读比较（正式备份未打开且SHA再核守恒）：原76账号均仍在，只有四角色id4/5/6/7的last_login_at与updated_at改变，原凭据/版本/状态等其余字段全部一致；当前83含本轮新增验收账号，不把新增当迁移覆盖。只输出字段名不输出凭据/hash原值。48隔离均contract负例、非contract隔离0。

Java原仓Demo在第一新栈完成正常整链8/8（原UI/HTTP/SSE、同会话并行隔离与活跃取消、并行非流式、日志Collector/SQL/API/页面及ACL），终态已持久化后的ACK丢失/进程硬终止before/after各1/1，runner exit0；19304自有辅助进程结束。证据java-original-20261012-102645。不将其称任意执行中崩溃或生产Java前端验收。

## 第二冷端与最终状态

stopped-repeat于02:30:28Z结束后02:30:39Z完成第二冷备，834199552字节，源/副本SHA256均4228EDDDD17C18B35A0A6BBAA794D486D3D7AB4F0D8F43157340C0847434179C；启动前最终停库SHA再核相同且无锁。未覆盖首次备份。默认fresh manual-20261012-103121，实际JVM33752、target-20261012-023125；五个关键类与首次部署SHA全相同，retention=0。

冷请求期间不并发checkpoint/编译/其他验收，仍8系统/96项/24h/5m、SQL缓存关、空浏览器、首scan0→1。HTTP9247ms、首DOM12523ms、七Tab15869ms；同窗SNAPSHOT_HOT 73/44ms、重建6287ms。这是应用/浏览器冷，不是物理磁盘冷；生产bundle、SLO及P95未签。较旧8228/12495/16038ms，首HTTP反而更慢、七Tab仅小幅波动，不能宣称端到端稳定改善。第一轮16791/22624/28736ms及跨窗口6320/64ms原样保留，不挑最快数据。

第二栈四角色+原生对账5/5、五页/七Tab1/1，冷端另1，runner exit0；第一次完整指标/撤权与Java已针对同SHA制品完成，不冒称第二次又跑了这些门。最终历史604/1405及两内容SHA与部署前同，835会话/1666轮次含正常验收追加，隔离48/非contract0。两个Minor防护已闭，最终整包审核未闭。

只读EXPLAIN补证：RUN-004批IN与单system等值均使用idx_metric_fact_query，不能归因为已证的全表扫描；162/3ms是EXPLAIN自身时间，不是实际查询耗时。24h加前置基线窗事实量RUN005=12324、RUN004=9723、REL016=5169、RUN011=2623、RUN012=2597，来自本次时窗，不当全库总数。后续先冻结副本做旧/新同数据、同JVM预热条件的读取/聚合/分配profiling和授权系统规模容量；有证据再决定SQL投影/索引或前端生产bundle方案。本包不擅加索引/缩窗口/丢事实/跨请求缓存。

## 复跑与剩余门

完整签收构建必须默认fresh：

```powershell
cd D:\GitHub\mobile-ai-bank-demo\observability\backend
..\..\mvnw.cmd -o test
cd ..\frontend
npm test -- --maxWorkers=2 --minWorkers=2
npm run build
```

保库启停必须先status核归属，stop后离线摘要结束、无监听/无锁且备份SHA一致再start；不要删除锁或数据库。已READY的旧JVM不能用于首次冷测。

```powershell
cd D:\GitHub\mobile-ai-bank-demo
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1 -MeasureColdInsight -VerifyMetrics -VerifyNativeRevocation
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1 -CaptureLogs -ActiveCancellation -ReliableCrash
```

当前验收入口8765、原Swarm18767，凭据仅本机tmp/test/jiuwen-manual-durable/accounts.local.txt，不入报告。第二冷测已执行，当前再运行MeasureColdInsight会因scan非0拒绝，这是正确门禁；热栈只跑不带此开关的兼容验收。

整体剩145未签=92本地+13本地依赖+22Studio生产后续+18真实外门；正式121NOT_RUN、24BLOCKED不变。性能/生产容量/任意执行中崩溃、完整逐案、最终冻结整包独立审核及Git交付继续分包。Studio后续不是全部“外部做不了”，外门仅18，避免混称24外部阻塞。
