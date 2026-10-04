# openJiuwen B1 进展与质量复核

日期：2026-10-03。基线：`dev-jiuwen @ 4ea1ec4`，审核变更范围 `a0a8935..4ea1ec4`（86 个文件）。对照 `00` 现行裁决、`71 v2.3 / 72 v1.17`、B1 施工报告及盘上代码。用户已有 56、60、专项测试方案/用例四份未提交修改，原样保留。

> 本件是施工前基线审核，正文“当前”均指4ea1ec4快照。随后Task1整改、返修与签收统一以72 N.8.1及《openJiuwen七仓AI业务可观测整合-第一包收口验证报告-1003.md》为准；不删历史反证，不把Task1进展外推为Task2–8或整案通过。

## 1. 结论

**72 可以继续作为主方案，但不能原样跳过 B1、把身份隔离与系统 ACL 当成已经收口。下一批应先做 B1-R 收口，再继续原排期。**本轮确认了普通列表过滤、真实 HTTP 404、事件物化三元组与常规指标授权范围方面的实质进展；同时发现授权重启扩域、关联补全串域、洞察和指标旁路、存量迁移等问题。全量测试绿灯不覆盖这些场景。

本件是审核与整改建议，不改变 `00` 的权威映射、不直接改正式账本判定、不授权新业务范围、不修改生产代码。正式回改 72 时，须同批同步 `00`、开发计划、测试方案/用例、账本及报告当前摘要；建议保留原条文并明确失效原因，不再靠追加历史段让实现者自行拼接现状。

## 2. 当前完成质量与证据分层

| 层次 | 已确认的进展 | 尚不能证明 |
|---|---|---|
| 写入底座 | SessionEvent 事实读取、Session 定位及 Turn 删除/重建已按三元组；实体/DDL 改为复合身份 | 旧库升级、Bridge、辅助汇总、outbox 归属完整性 |
| 普通查询 | logs、Trace、Session 列表已有授权集合 predicate；常规 SQL/Prometheus 指标范围与缓存指纹已收紧；拒收列表加权限及范围 | 所有补全/fallback、洞察、旧聚合端点都受范围约束 |
| 对象授权 | Trace/Session 无权与不存在返回真实、同形 404，并记录真实拒绝原因 | 同名对象选择、补全内容隔离、复合链接 |
| 真实 HTTP | B1 报告记 11 项 HTTP、22 项协议多租户测试通过；脚本经过真实认证、CSRF、写入口和数据库 | 数据是脚本人工构造，不是原版 Jiuwen 应用执行；没有证明 Collector、业务 receipt、adapter/outbox 恢复或原版前端 |
| 前端 | B1 报告有构建通过及一过一红的浏览器腿 | 未完成全量浏览器验收；systemKey、producer、applied_systems 尚无产品消费方 |
| Studio | 72 已按 R-42 区分 Agent 与 Workflow 读表、mode 与会话键 | SP 后端探针未跑；生产 reader、真实 DB/DSL/query/UI 均未签收 |

### 本轮实际重跑

1. `mvn -o -f observability/backend/pom.xml test`：**exit 0，764 tests / 0 failures / 0 errors / 0 skipped，BUILD SUCCESS**；149 份 Surefire XML 汇总与控制台总数相符。报告目录：`tmp/test/maven-targets/observability-backend/target-20261002-165645/surefire-reports`。运行结束时间为 2026-10-03 01:02:17 +08:00；目录时间戳使用构建时钟，不把目录名当作执行日期。
2. 在 `observability/frontend` 执行 `npm test -- src/security/__tests__/AuthShell.integration.test.jsx src/security/__tests__/permissionModel.test.js`：**exit 0，2 files / 29 tests passed**。仅定向权限壳，不是本轮全量 Vitest 或浏览器 E2E。
3. `python scripts/observability/table_pipe_audit.py`：**exit 0，真缺陷行 0**。
4. 本轮没有启动七仓业务应用、没有重跑两份 HTTP 脚本或 Playwright，旧报告的 11/22 仅作为既有证据审核，不冒充本轮运行结果。身份专项另有独立内存 H2 最小 SQL 复现；它只证明键/探测逻辑，不代表旧生产库已迁移。

账本逐行实测：OJ **94 条：PASS 2、BLOCKED 2、未填 90**；T0 **135 条：PASS 2、未填 133**；SP **8 条全部未填**。三个顶部汇总表仍是骨架。SP 的明细也没有把报告声称的阻断写成正式 BLOCKED。未填不能算 PASS，也不等于完整测试已执行。

## 3. 必须先解决的 P1 问题

以下均有实际源码调用链，不是泛泛建议。P1 为进入多系统正式验收前必须修复；本轮未直接修改实现。

### B1-R01：新建零授权账号重启后被授予目录全集

- 位置：`security/SystemScopeBootstrap.java:60`、`:68`；`security/UserAdminService.java:113`。
- 每次 ApplicationReadyEvent 都扫描所有启用账号，以“没有 scope 行”当作“升级前存在”，随后写哨兵及全部登记系统。没有一次性升级窗口、迁移版本或账号创建界限，新建账号也没有零授权标记。
- 复现：先完成播种，再创建 VIEWER、不授系统；当前不可读，重启后自动获得全部系统。违背 72 N.4-bis 的新账号默认拒绝。
- 整改：把兼容授予约束在一次性、可审计的升级批次；新账号明确保持零授权状态。不得用“每次启动都修复空授权”实现迁移。
- 补测：升级前账号迁移一次、新账号重启仍无授权、撤销全部后重启不复活、新增系统不自动扩授、播种事务失败可恢复。

### B1-R02：Trace 授权后，会话补全仍可能读取外系统内容

- 位置：`service/TraceQueryService.java:316`、`:464`、`:534`、`:543`、`:570`。
- span 本体授权正确，但 userId、Turn/IO 补全仍按裸 sessionId 或 traceId 读取。授权 A 的 trace 带 `sessionId=shared`，B 有同名轮次而 A 没有时，可以补进 B 的用户标识与问答；时间邻近 fallback 也不校验返回行身份。
- 整改：补全接口携带 trace 归属及确定的 SessionIdentity；不能唯一确定 producer 就不补全，返回缺源原因，不能为了丰富卡片猜关联。缓存也须包含身份。
- 补测：只授权 A，B 同名 session 含独特秘密标记，A 无 turn/有 turn/晚到 turn 三场景；详情 IO、userId、列表补全都不出现 B 标记。

### B1-R03：洞察 HTTP 查询仍使用全系统机器范围及统一缓存

- 位置：`insight/InsightSnapshotService.java:149`、`:298`；`insight/InsightSnapshotController.java:56`、`:72`、`:89`；`InsightEvidenceService.java:53`。
- 人类 HTTP overview/tabs/refresh 没有传 principal/scope，却读取 `machineSystemKeys(directory)`；缓存仍为 PERMISSION_SCOPE_ALL。VIEWER 有 OBS_INSIGHT_READ，授权仅 A、甚至零授权的账号仍可能得到 B 的指标证据与结论。
- 整改：人类查询、快照、缓存键、snapshotId 回读、刷新和导出全程按用户授权作用域；后台机器生成独立入口和上下文，不得从公共查询入口借机器全集。
- 补测：A/B 数据与结论明显不同，两个授权账号交替查询、刷新、回读另一快照；零授权不得获得全域内容；缓存命中与权限撤销后复查。

### B1-R04：指标 fallback 与旧查询接口绕过已传播的 scope

- 位置：`service/MetricsQueryService.java:392`；`repository/SpanRepository.java:305`；`controller/MetricsQueryController.java:100`、`:117`。
- REL-018 的 queryLlmLifecycle 使用无系统 predicate 的 LLM span 查询，不消费 query.readableSystemKeys。只有 B 有失败 span 时，授权 A 的账号仍可从 sql-derived fallback 得到 B 的失败率。
- 同一控制器的 history/trend 没有 principal/scope，分别读全域 metrics_agg/root span。不能只验新 query/batch 接口就签收全域指标隔离。
- 整改：所有派生 operands、span fallback、旧 history/trend 同样受 scope；旧表没有归属时不得冒充多系统可用，可停用其多系统读或迁移到 governed port。
- 补测：关闭 Prometheus、无 metric_fact、仅 B 有 LLM 失败；A 应无源而非出现 B 比率；直接访问旧路径也不可泄漏；缓存和显式 systemKey=A 两腿一起验。

### B1-R05：会话主体隔离了，辅助统计和 Bridge 仍按裸身份

- 位置：`service/SessionService.java:130`、`:137`、`:238`、`:321`、`:463`、`:479`、`:504`、`:682`。
- 列表 token 汇总、agents、详情 token 与 trace 回退、缓存仍使用裸 sessionId。A 10 tokens、B 999 tokens 时，A 可能显示 1009 或 B 的 agent 信息。当前两系统夹具都写 tokens=88、intent=transfer，不能识别这类串数。
- Bridge upsert 裸 findBySessionId：仅外系统存在同名行时会静默改外系统会话；已有两行时发生非唯一异常。新增 turns 又落 mbank-demo/unknown 默认身份，可能与父会话不一致。
- 整改：全部业务辅助读取和 Bridge 写入按显式三元组；Bridge 由受信来源配置确定身份，不靠客户端猜；删除裸查询生产调用后才能保留仅供明确历史工具使用的兼容接口。
- 补测：跨系统同 sid、同系统不同 producer、同 turnId，不同 token/agent/intent/input/trace 标记；Bridge 外来源仅一行与已有两行均不改变他域。

### B1-R06：存量 producer 回填 unknown 导致旧新双投影

- 位置：`src/main/resources/schema.sql:791`、`:792`；`session/SessionMaterializer.java:51`、`:144`。
- 所有旧 Session/Turn 被补 producer=unknown，没有从事实恢复来源的迁移；后续事件按实际 producer=P 找不到旧行，创建第二份 Session，删除也只覆盖 P 的 turns。unknown 历史投影仍显示，旧库升级会重复。
- 独立内存 H2 已证明 unknown 与 P 两行能同时合法存在；新空库 schema 连跑两次不会抓到此问题。
- 整改：先影子备份与对账；按可靠事实为可唯一归属行恢复来源，无法定源者隔离、人工裁决；再事务性迁移/重建投影。保留历史和迁移记录，不自动删数据或把所有行拍成同一 producer。
- 补测：旧版真实 DDL+Session/Turn/事实→升级→追加事件→重启，逻辑会话、轮次及统计不重复；多 producer 歧义必须阻断迁移而非任选。

### B1-R07：fail-fast 把新模型允许的同名会话当成迁移错误

- 位置：`session/MigrationIntegrityProbe.java:46`、`:81`。
- 每次启动按裸 sessionId 判断跨系统多行，有合法 `(A,P,sid)` 与 `(B,Q,sid)` 时也判 collision。开启 composite-identity.enabled 后，B1 脚本刚验成功的库会重启失败。独立 H2 执行同一探测 SQL 得 probe_collisions=1。
- 整改：迁移前检测“不确定旧身份”，运行期检查“三元组为空/重复、约束缺失、迁移未完成”；合法跨域同 sid 不应是故障。必须修改 72 N.1.2 的错误判据，不能照旧把所有跨系统同名都要求人工裁决。
- 补测：合法同名新库开启开关启动成功；歧义旧库迁移前失败；索引缺失/空身份失败；关闭开关行为与文档一致。

### B1-R08：同名详情静默选最近，列表无法链接到指定身份

- 位置：`service/SessionService.java:176`；`controller/SessionController.java:98`。
- controller 忽略 ambiguous，裸 sessionId 在授权集合内多行命中时返回最新一行。管理员点 A，B 更晚就看到 B；同系统不同 producer 更无法区别。详情没有身份选择参数，响应也未完整回显 producer。
- 整改：列表及详情回显三元组并提供可定位链接；旧裸链接唯一命中才按 72 既定规则兼容，多命中返回 409 和仅含授权内的候选。72 已定此口径，报告 L-3 不应再把“409 还是候选”当作未裁决选择，409 可以携带候选。
- 补测：管理员跨系统同 sid、同系统不同 producer、受限账号候选不泄漏、选中链接对应原行、旧链接唯一跳转与多命中409。

## 4. P2 完备性与证据问题

### B1-R09：Outbox 归属只增加了列，没有真实写入来源

`schema.sql:793` 添加 system_key 且默认 mbank-demo；`lifecycle/persistence/JdbcReliableFactPublisher.java:145` INSERT 不传该列，公共发布调用也未携带完整身份。外系统发布可能被结构化列错误归到 Demo。当前 HTTP 脚本绕过该 outbox，不能证明跨系统重放归属成立。

整改时让受信 envelope/identity 随首次持久化、重试和恢复保持不变；unknown 明示而不猜 Demo。补外系统 enqueue→失败→重启→ACK、同 key/payload 冲突和归属对账测试。这是未闭合的扩展，不声称已经发现运行中的外系统事故。

### B1-R10：首尾空格身份收件成功但不物化

`session/SessionIdentity.java:13` trim，`SessionFactEvent.java:95` 保存原值，`SessionEventIngestService.java:143` 用规范化身份重建。合法输入 `" session-x "` 被接受后事实与投影查询键不同，查不到事实仍回 202。

建议入口统一规范化且贯穿幂等/事实/投影，或明确拒绝非规范键；补入站到落库的同一键断言，不能仅测试 Identity 对象相等。

### B1-R11：零 scope、聚合归属和审计语义仍需收口

- 零 scope 返回 200 空列表/NO_DATA，安全上不读数据，但与 72 N.2.1 要求403+ACCESS_DENIED冲突。建议按现行默认拒绝判据统一为真实403和可归因原因；详情继续保持404，不泄漏存在性。
- `metrics/SqlMetricQueryAdapter.java:257` 的 QLT-011、RecordingRuleDerivedQuery 的 ratio/sum/REL-001 跨系统合并并输出无 systemKey 点，I-14 逐行归属没有兑现。**需要明确聚合模型**：建议先提供按系统序列，再提供显式的授权范围聚合，聚合带 applied_systems、aggregation_scope 与样本/分母，不给聚合伪造单一 systemKey。跨系统比率应加权重算而非简单平均，分位数不能直接平均。此项需在72/I-14文字中明确后实施。
- `controller/AdminSystemScopeController.java:83` 授予/撤销审计 details=空Map，不能知道改了哪个系统。补受控目标 systemKey、动作及变更结果；秘密不入审计。
- `controller/ClockSkewRejectionSummaryController.java:30` 全局拒收计数与前端 `api/client.js:141` 的消费没有范围。另有满意度/Token/Agent/告警/旧洞察端点，需建立入口台账逐个声明用户/机器边界；不能因为没列进本批六个 controller 就漏掉真实页面取数。

### B1-R12：前端、浏览器失败和验收签收存在覆盖差距

- 产品前端没有消费 systemKey/applied_systems，也无 producer 选择。当前不能从页面区分多系统同名行；B1 后端已做的字段还未转为用户能力。应复用原页面，新增共享系统范围状态、请求传播、行归属、身份深链和授权管理交互，不另建 Jiuwen 专用页面。
- `test/observability/e2e-auth-rbac.spec.mjs:73` 要求 VIEWER 完全没有“管理”组；真实 VIEWER 已授 OBS_DISPLAY_CONFIG_READ，`routeManifest.jsx` 又将展示配置放管理组，因此该断言与现行权限/菜单模型冲突。应断言禁止的具体条目与 API，而非整个组不存在；如产品不希望出现组，应另明确只读配置读取与配置页访问分离，不能为了消除标签撤销监控渲染必需权限。
- 本次读取失败 `error-context.md`，顶栏主体是 **e2e-admin**，而不是 viewer。auth.setup.mjs 的默认 page 绑定 authenticatedAdmin，测试另建 viewerPage；因此这份自动 snapshot 不能证明 VIEWER 看到了所有管理项。必须显式附 viewerPage 的截图、me 权限和请求证据。本轮未替其补跑，不凭此断言产品权限泄漏。
- HTTP 多租户脚本只断言同 sid 有两行、受限详情一轮，未严格断言身份集合、精确 turn/input/trace/token，也未覆盖管理员多命中、同系统不同producer、Bridge、旧库和重启。
- **OJ-IDENT-01 应重新打开**，因为“会话/turn/回放零串扰”已被上述调用链否定；现有写入与主体turn隔离证据仍可保留为子场景证据。**TC-QRY-09 的 PASS 应缩回未完成状态**：正式判据有大屏/指标曲线/Trace/Session/log五面及显式收窄，账本证据只记三种列表。TC-QRY-10/OJ-LOG-01 的已测404/日志谓词证据保留，但不能由此推导G-QUERY全闭环。
- 更新账本顶部汇总和 SP 实际阻断状态；每案记录 commit、命令、exit code、确定的产物路径、数据前提及断言。人工构造报文的验证建议命名“真实HTTP + 合成源载荷协议集成测试”，避免误读成真实Jiuwen运行时E2E。

## 5. 72 下一版必须补正的施工条款

> **1003方案同步**：建议已纳入72 v1.18 §N.5–N.9、00 R-44~R-48及计划/测试件，是文档完成而非整改完成。L-1“先改表”不适用，Snapshot为内存record；L-6e源码确认mobile-ai-bank-agent来源，实际投递/归属未闭。L-3的409加授权候选已定，L-8前端接线/L-9 Bridge写/L-10浏览器定性独立；IDENT-01与QRY-09整案签收已回收，成功切片保留。施工仍等用户安排。

1. **N.1.2**：旧数据归属裁决与合法新三元组碰撞分开；补producer迁移，不再以跨系统同sid本身阻止启动。
2. **N.1.3 / N.0-bis**：列出所有辅助汇总、IO补全、缓存、Bridge及兼容接口，不限主列表和主turn查询；深链完整身份和409已定，不能静默择新。
3. **N.1.4**：目前开关只控制探针严厉度，不是实际“旧键双读/新键单写/读路径回滚”开关；“旧索引保留30天”又与N.1.1删除旧唯一索引冲突。应区分保留非唯一lookup索引/影子备份与保留裸唯一约束，明确实际灰度、兼容和回滚步骤，禁止把探针开关当作数据迁移开关。
4. **N.2 / H**：授权必须覆盖人类查询全调用图、缓存、快照回读、派生fallback和旧端点；机器全集只用于明确的后台服务入口。补零scope HTTP合同、一次性播种、授权写入审计及聚合归属模型。
5. **N.4与首页状态**：当前仍写五读路径全未接、审计未做、开关未落；B1报告后批已经做了一部分。将它们标为历史，并加最新完成/未完成矩阵，避免重复开发。I-6 的projection store等状态亦须与现实现/报告对齐。保留已完成贡献，不用“全部未做”覆盖进展。
6. **D4.2**：保留Studio一期后端-only轨A；无上游锁文件是依赖可复现性前置，不是要用户永远等待的产品能力缺陷。允许在隔离工作副本生成锁/依赖清单、记录解析版本与uv sync退出码；检查器须识别这些解除证据。进程环境已有配置时，不应仅因无.env判硬阻断；DB路径检查需与上游实际env解析一致。当前preflight第296-315行只检查文件存在，解除条件与实际检查不闭合。
7. **D4 / L**：Agent读trace表与Workflow读execution表必须以不同source schema明确实现；mode=0、无会话键仍不能算生产。源码没有sqlite迁移不等于启动create_all后物理表必缺，SP-G要读实际schema、不能预先豁免不符合profile的缺表。L第9条“一期Studio用例全范围外”应加上SP八点例外，与已批准的一期后端探针一致。

以上不是改总体架构；契约中枢、双平面、原UI复用、Collector协议转换、Java锁.16/930、禁止猜动态路径及Studio生产二期仍应保留。

## 6. 可直接执行的补测整改顺序

### B1-Ra：授权安全收口

先建立RED：R01重启扩授、R02 Trace IO泄漏、R03用户洞察scope/缓存、R04 REL-018fallback与旧接口。范围：security、Trace补全、metrics查询、insight。修复后执行定向service/HTTP负例，再跑无排除后端全量。准出：A/B标记差分、新账号重启、scope撤销、缓存命中均不串域，显式越权403/详情404与审计成立。

### B1-Rb：身份与迁移收口

RED覆盖R05辅助汇总/Bridge、R06旧库升级、R07合法碰撞重启、R08完整链接、R09outbox来源、R10入站规范化。范围：Session及关联仓储、投影/Bridge、迁移脚本/探针、可靠事实publisher。准出：单系统旧Demo对账不退化；跨系统与同系统双producer的会话/turn/token/agent/IO零串扰；升级、追加、重启、重试后身份及行数守恒，歧义旧数据明确阻断。

### B1-Rc：共享UI和真实浏览器收口

先与现权限目录校正浏览器断言，分离admin和viewer证据；补共享scope状态与API传播、列表归属、完整身份详情链接、授权管理交互；保留总览/指标/回放/结构树/瀑布/动态路径图/日志/洞察原页面。浏览器用两账号两系统和相同sid真实选择，验证默认授权全集、显式收窄、复合链接、刷新/后退、零scope与授权撤销。串行套件第一红不得阻断其他关键API安全负例的独立运行。

### B2：恢复原排期，但按证据面推进

1. 注册真实Python/Java producer并确认归属；运行原版业务前端→runtime→Collector→平台原页面，不能用协议fixture代签。Collector三信号G-OTEL-1、PII和业务关联单独留证。
2. Finance公共Lifecycle/Terminal与真实权威receipt闭环；交易成功不以HTTP200/SSE关闭/卡片显示推断，失败/重试/重复receipt必须对账；先用安全测试交易环境，不自动发送真实转账。
3. Studio SP-A..H可与上述非共享部分并行准备，仍只起原版后端、不构建前端、轨A无LLM/无真实交易。先解决可复现环境，再执行认证导入/双分支/评测DB关联。生产reader、mutable-row复访、DSL版本、mode语义、查询/UI另批，不能拿SP绿灯提前签OJ-STUDIO。
4. Java动态路径缺graph definition继续WAITING_SOURCE，保留结构树/瀑布；未提供定义不能按span顺序补假的路径。
5. 专项94/T0 135逐案补齐。新回归场景挂现有ID，不为凑通过数擅自增减基数；需要新增正式ID时再同步00/方案/用例/账本。可选sink不开启不计PASS。

### 交付与审核门槛

每批提交可复跑命令、隔离环境启动方法、身份/授权准备、测试步骤、数据对账、原始应用及平台两端截图和明确未完成项。全实现结束后，再进行本次代码的独立审核和有证据的重构，保持旧API字段与UI能力，不将重构作为先绕过隔离问题的理由。

## 7. 需要共同确认与不需要重新裁决的事项

- **不需重裁**：新账号默认零授权；客户端参数只能收窄；多命中409且候选仅授权内；Studio后端-only轨A一期、生产二期；.16交付；Java没有图定义不猜路径。这些已在当前方案/用户决定中确定。
- **需确认一次**：跨系统指标/洞察是否提供“按系统明细 + 授权范围总计”双层输出；总计的比率/分位数与I-14归属表述同步。建议采纳双层，避免将匿名合并点伪装成某一系统。
- **需提供或核定外部前提**：Finance权威receipt schema及安全交易环境、客户Collector可控配置、生产身份登记、真实源DB/凭据。缺前提记录BLOCKED和解除条件，不修改业务成功判据。
- **可以直接施工的环境准备**：Studio隔离依赖锁定、env/目录创建与启动证据属于既定探针准备，不必要求上游先提交lockfile才继续。

## 8. 审核范围边界

两个独立只读专项审查分别覆盖授权/查询与身份/迁移，主审对照设计、报告、账本、前端权限模型和现有测试证据。没有对七仓重新做完整源码能力取证，没有重编七仓，没有假称完整安全渗透测试或94/135验收。机器后台告警求值、保留期清理、摄入对账的全域读取不自动视为用户越权；但被人类HTTP调用复用时必须经过用户范围约束。

## 9. L-8～10落地方案补正（用户要求；未施工）

现行执行设计为72 v1.19 N.10，主计划v1.15 §0A、专项测试件v1.16。三项均本期必做，不只是挂账：L8补auth/me范围投影、batch systemKey与前端meta保留后，接共享状态和原页面；L9旧POST实为人类诊断域，保权限/CSRF与可信登记校验，只转可靠事件单一投影，不保裸upsert；L10修已知错误组断言与主体取证后，用独立VIEWER固定oracle做菜单/路由/API正反例，产品实缺陷按层同批修复。组名调整是可选增强，不阻塞完成当前权限契约整改。

本轮只完善文件/接口/依赖/RED-GREEN/验收断言，不改变本报告已有代码证据与未完成结论。文档体检、四套账本守卫及6项守卫契约通过不等于L8～10产品整改通过；未执行新业务E2E，无生产代码改动。
