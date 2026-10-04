# Jiuwen B1整改执行分包（2026-10-03）

本文件是主计划§0/0A的执行索引，不新建架构口径。权威：00 R-44～49、72 v1.19 N.1/N.5～N.10、专项测试件v1.16。用户已授权本轮开发和验证；此前“仅文档/待开工”是历史状态。沿用dev-jiuwen当前checkout，不动dev-obs-v3，保留已有文档改动。正式94/135/SP8不增号，未执行不签收。

## Global Constraints

- 不默认Demo、不伪造来源/指标/receipt/动态路径；WAITING_*不填0。
- 人类查询从已认证主体解析SystemQueryScope，参数只能收窄；零授权列表/聚合403+审计，详情无权/不存在同形404。
- scope贯穿辅助查询、fallback、缓存、快照、回读、统计；机器与人类域分离。会话完整身份(system_key, producer, session_id)。
- 不新建Snapshot表；真实审计表insight_finding_audit补范围。保留原页面、树/瀑布/动态路径；无图定义不猜。
- RED→GREEN→模块无排除回归→真实HTTP/浏览器→证据/文档。Maven同模块串行；日志进tmp/test，精选证据进docs/tests。
- 工作区不只有你一人，保留别人改动、不回滚无关文件；只提交自己的精确文件，不提交用户已有文档或任何凭据。不要推送、合并、改其他分支，不创建子代理。

## Task 1: Ra底座与L8后端范围合同

责任：backend security scope/bootstrap/auth、TraceQueryService辅助关联、MetricsQueryController/Service及相关仓储，调用清单中非洞察业务入口的范围/拒绝正确性；配套测试。禁止改Insight模块、SessionController/SessionService写入、materializer/outbox/migration probe、frontend。需要共享session仓储新scoped读方法可加，但保留下一包兼容入口直到迁完调用。

按72 N.1.2/R01完成一次资格冻结的scope播种：obs_migration_state与独立migration_key，旧账号资格首次冻结，不重启扫描新零scope用户，不随新系统扩授，清空后不恢复；受控scope审计保目标/动作/结果。schema改动只本任务必须表，后续包接续。

按N.6 R02/R04/R11收口Trace用户/turn/IO/token补全与指标REL-018 fallback、history/trend：授权交集贯穿SQL、缓存、每个分子分母；会话关联有可信producer才精确join，缺则不取最近同sid。无scope人类方法默认拒绝，machine用途明确隔离。全入口台账列Log/Trace/Metrics/rejection/skew/Satisfaction/TokenCost/AgentPerformance/ToolStats/Funnel/Alert/Invocation/BusinessEvent/PromptVersion，给scoped/纯配置/machine-only/禁用分类与依据，不能仅改主SELECT。

按N.10.1 C8-1新增SystemScopeView、SystemScopeService.snapshot(CurrentUserPrincipal)，auth/me附readableSystemKeys排序目录交集与systemScopeRevision（canonical JSON授权keys SHA256）；旧auth响应构造方式兼容。MetricBatchQueryRequest加optional systemKey，旧构造器/body兼容；batch参数落实每个查询及meta.applied_systems。不引入额外目录权限给普通用户。

先补失败测试：新账号/撤权/目录增量重启、A/B同sid+P/Q不同IO/user/token、REL-018 A正常/B失败fallback、零scope/显式越权真实HTTP、me范围及batch收窄。后定向绿+完整backend回归一次，保存命令/exit/XML计数与明确RED。模块编译失败不得通过排除测试解决。

## Task 2: Ra洞察完整范围与审计

责任：三个洞察Controller、Insight evidence/engine/snapshot/cache/audit/model/repository、相关schema增量及测试。消费Task1的SystemScopeService/SystemScopeView；不改frontend/Bridge。

落实72 H1/N.6 R03/R11：build/buildFresh/tab接受显式scope；缓存键含排序集合指纹、授权版本、目录版本/窗口；find(snapshotId)授权敏感，refresh仅当前范围，cache diagnostics不泄漏他域keys/数量。七Tab共用同scope快照，不用machineSystemKeys/PERMISSION_SCOPE_ALL向人类给数据。

InsightSnapshot是内存record，补范围元数据而非新表。真实insight_finding_audit追加scope_kind/applied_systems_json/scope_fingerprint/authorization_version，单域nullable system_key。旧unknown审计不对普通人公开，来源从可信证据而非body。record/eventId幂等回读/recent/timeline均授权，actor真实principal；他域snapshot/finding/event猜测同形404；零scope403+审计。全集聚合明确AUTHORIZED_SET与可合并证据，不平均ratio/分位数，不另建双输出产品。

补A/B同窗快照隔离、撤权旧ID/缓存、七Tab、refresh、审计事件猜测/零写等失败测试→修复→定向+完整backend回归；交付实现报告。

## Task 3: Rb会话读写、L9兼容入口与L3深链

责任：SessionController/SessionService及会话仓储/cache/辅助统计，LegacySessionBridgeRequest/Service/SessionEventHttpResponses/SessionEventIngestController与可靠ingest并发事务；配套测试。消费前两包scope，不做迁移执行/outbox SPI/frontend。

按72 N.6 R05与N.10.2旧POST /api/v1/sessions保人类OBS_ADMIN_DIAGNOSTICS+CSRF，不变machine/public。typed record(String systemKey, SessionEventIngestRequest event)及ingest(request, CurrentUserPrincipal)校验source登记==body、当前授权；未登记/缺稳定身份400，冲突409，越权403审计零写。缺幂等材料旧flat map拒绝LEGACY_BRIDGE_IDENTITY_REQUIRED。不留裸upsert第二投影写路径，唯一可靠ingest→materializer，保Demo Outbox既有路线。

共用HTTP结果：202接受、200重复、400无效、409sequence冲突、422schema不支持。相同event并发冲突在已回滚事务之外核实并返回duplicate；不同event同sequence409不500。事实与缓存/turn使用canonical完整身份；缺/空/trim冲突不得串扰。统计、token/agent/详情enrich同scope，不用裸key缓存。

按N.7.1精确详情需systemKey+producer同时给，否则400；旧兼容只授权内0/1/多命中=404/200带canonicalUrl/409带授权候选；resolve-link唯一302同源/obs/session三元组，JSON详情不重定向HTML，多候选分页，不静默选最新。不泄漏他域候选/内容。列表回显producer/system。

先补同sid A/B/P/Q、只有他域行、重复/重启/并发守恒、flat零写、人类与machine域不可互换、0/1/多命中及编码/安全返回测试→修复→定向及backend全量。

## Task 4: Rb迁移、可靠重放与来源

责任：SessionMaterializer、MigrationIntegrityProbe、schema旧库升级、一次性迁移/隔离报告、JdbcReliableFactPublisher与SPI/配置、DemoSystemRegistrar可信producer；相关测试及安全运维脚本。

按72 N.1.2/N.1.4/N.6 R06/07/09/10：真实旧schema备份副本、冻结稳定事实集合、来源配置hash、复合实际约束校验。unknown唯一可靠归属才事务重建；歧义隔离/阻断，允许合法跨系统/同系统多producer裸id碰撞并可重启。重复升级/追加不双投影，不无条件UPDATE producer。scope播种与身份迁移不同key；未完成不开放多系统查询。

outbox INSERT写可信system_key，重试/重启不按变更注册配置重猜；统一canonical identity入事实/序列/缓存/投影，不默认Demo。登记mobile-ai-bank-agent→mbank-demo只缺则加，冲突拒绝不覆盖，不猜service.name。灰度严格probe true不放宽ACL；模拟adapter停写/只读前向恢复，在隔离副本备份恢复，不回滚生产成无授权读/裸唯一约束。H2与MySQL证据分开。

补旧库升级/二次/追加/合法碰撞/歧义阻断、非Demo outbox失败重试/重启身份一致、登记冲突RED→GREEN，定向及backend全量；产迁移/回滚运行方法。

## Task 5: Rc L8共享前端、身份导航与L10产品门禁

责任：平台frontend api/context/components/pages/hooks/nav/security及其Vitest，不改Jiuwen七仓UI。严格消费72 N.10.1与前四包真实API合同，保留原页面三视图。

新增SystemScopeContext/Selector，AuthProvider内AuthRoot外。mode loading/all/single/none/selection-required，默认授权全集；generation用于账号/系统/授权变更/401/logout失效，清旧数据/modal/snapshot/cache/badge。取消请求+generation拒晚到响应，撤选中不自动扩全集；focus或403 refreshMe。无me范围停业务查询、零授权提示非假0；核applied_systems与expected范围，不符刷新一次仍不符拒呈现。

API显式systemKey/signal，仅业务查询；includeMeta=true返回{data,meta}且默认旧data兼容，normalizeScopeMeta处理两种范围落点。批量指标保meta、不作metricID。五页面+洞察全部同共享范围/缓存代际。行归属+producer；fetchSessionDetail三元组，旧string仅授权解析；restoreSessionId/canonical/multiple候选、互跳、刷新/后退/登录query白名单与obs basename，防open redirect。

L10产品侧按已证实反例修菜单/路由subject与predicate，未就绪不渲染敏感页；保41/42种子权限和展示配置只读，不为组名改角色。组件测试先RED→GREEN→全量Vitest及build，报告现真实接口字段与无mock代签边界。

## Task 6: Rc真实HTTP/浏览器补测

责任：test/observability可复跑HTTP/fixture/E2E及运行脚本，不改产品代码（发现反例交回对应包）。校正e2e-auth-rbac组断言、独立viewerPage证据、拆003/004/010不serial掩盖。新e2e-system-scope覆盖专项用例附录B1-L8/9/10每条。

绝对路径隔离干净库，独立backend/UI端口，单/双/零授权、A/B与P/Q差异且非空夹具。逐页参数/meta/归属、切账号/范围/撤权/晚到响应、完整深链/候选/404/三视图；真实VIEWER固定菜单oracle、直达页和API读写403、CSRF/审计/DB零变更、退出旧Session。凭据只环境变量。还跑真实旧库迁移/灰度恢复与Demo producer运行投递对账。失败不弱化判据；补测试报告和精选证据建议。

## Task 7: B2原版应用与一期Studio验证

先核七仓checkout/ref/dirty/构建合同，只改有明确原因/文件记录的源端。Python/Java开原版业务前端进行真实来源→Collector→平台业务验证；Java严格.16/930交付，不升级红线.17 runtime。Finance公共Rail/SSE需真实权威receipt、安全测试环境；禁止自动真实转账。无权威环境则记录具体缺项并继续其他可验证项，不造交易成功。

Studio只后端/API-only无LLM轨A，按72 D4.1/D4.2与SP-A～H解除隔离依赖/env/目录前置再探针；不构建/启动Studio前端，不放宽mode=1生产门，不用Agent载体代workflow。客户Collector G-OTEL-1只在真实客户配置可控时签，不以本机Collector代签。完整可启动运行手册交付；生产Studio DB/query/UI是后续独立阶段，不因“所有开发”默默覆盖一期裁决。

## Task 8: 全量验收、最终代码审核及安全重构

按专项94、T0135、SP8逐案映射现代码与本轮证据，不是全量单测数换算PASS；明确PASS/FAIL/BLOCKED/NOT_RUN/可选未选。文档00/72/计划/测试方案/用例/报告/账本同批同步，表格/守卫/secret scan/diff检查。最终基于本轮新代码独立审查，修复重要问题、受保护最小重构并复跑覆盖测试与整体回归。产启动/准备/验证用例/成功失败oracle/证据位置手册；不推送/合并旧分支，不掩盖外部生产门。
