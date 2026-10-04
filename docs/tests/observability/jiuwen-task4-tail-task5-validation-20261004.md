# Jiuwen Task4尾项、Task5及平台浏览器接续验证（2026-10-04）

## 结论与边界

本轮在`dev-jiuwen`、HEAD `7eeb703a3974d02139a97ff593778c63183f6890`的未提交工作树接续，不重做Task1–3，不暂存、提交或推送；保留其他在途修改。权威为00 R-54、72 N.10/N.11和`docs/plans/jiuwen-b1-remediation-20261003.md`。本报告不把模块回归代签正式OJ94/T0135/SP8，也不把平台浏览器代签原生七仓应用。

Task4四项遗留的代码、H2验证及维护方法已补齐；MySQL客户旧库门仍`BLOCKED_ENV`。平台浏览器第11轮强化实际dialog/归属、刷新/返回/前进后15/15、exit0；Task5另补会话React行key完整身份，定向5/5；最终前端96文件804/804、构建exit0。新增OJD-60满意度写安全缺口未关闭，故不声明整个Task5/6已收口。Trace三视图非空数据、完整授权切换矩阵和原生业务验证仍是后续必测。

## Task4四项尾项

| 尾项 | 本轮落点 | 证据与未签部分 |
|---|---|---|
| 未完成不开放多系统查询 | 新`SessionMigrationQueryGate`经`SystemScopeService.requireReadableSystems`作用于实际授权交集；COMPLETED、无隔离且probe健康才放行合并读。灰度false不绕门；单域/对象404、me和机器摄入不误伤 | 真实DB gate负例及后端全量；不是仅启动probe |
| 迁移/回滚运行方法 | 四表首照、冻结事实集合与来源hash、持久首照标记、FAILED重入；迁移模式暂停保留期清理；隔离恢复手册已落盘 | H2物理旧schema升级、二次幂等及另一DB恢复1例通过；非客户快照、非MySQL、非新增事实无损生产回退 |
| producer=NULL实体回填 | sessions和孤立turn的NULL/空白/unknown身份都枚举；按可靠事实戳重建或隔离，不能借orUnknown读兜底声称实体已改 | NULL及孤立turn反例、首照不刷新；无可靠证据仍隔离阻断 |
| 迁移触发入口 | 新`SessionIdentityMigrationStartup`：opt-in维护启动参数，顺序早于strict probe；新空库允许空检查点，有历史库不自动迁移 | 真实ApplicationReady启动用例；不新增管理HTTP写端点 |

维护方法见`docs/reviews/observability/Session复合身份迁移-维护与隔离恢复手册-20261004.md`。当前迁移不是分布式在线写冻结，必须停producer/Outbox投递/外部ingest并取得一致性离线备份。禁止在正在使用的Demo或生产库试跑恢复。

## Task5补正

- 顶栏共享范围、六页面/API收窄、返回meta校验、focus/业务403对账和代际取消贯通；缺scope不放全集。
- 回放身份三元组保存在canonical URL，刷新/前进/后退可复用；半身份拒绝降级，详情404不借列表兜底。关闭、换对象、卸载、同路由新query均使旧请求失效。
- 三列表StrictMode重放可重新加载；详情和相邻Trace读取都走范围校验。Trace列表/详情及日志逐行归属保留，不改树/瀑布/图算法。日志缺归属写“未提供”，不猜当前选择。
- 洞察按范围验证meta、取消旧代；HealthBadge只查有权限且在当前范围内的指标，跳过检查不冒充健康。
- scope校验错误给独立`clientQueryId`，明确“客户端校验编号”，不是已贯通服务端request_id/traceId。统一服务端关联仍未完成。
- JSX测试扩展名修正，真实加载；Dashboard与指标卸载后不再刷新me或重试旧查询，有两个有效RED反例后转绿。

## 可核回归

以下日志均在`D:\GitHub\mobile-ai-bank-demo\tmp\test\jiuwen-resume-20261004\`，当次产物不入库。轮次重叠，不累加为验收数量。

| 验证 | 当前结果 | 日志 |
|---|---|---|
| Task4尾项定向 | 25/25，exit0 | t4-tail-green-run3.log |
| 物理旧schema及隔离恢复 | 1/1，exit0；已纳入最新全量 | t4-physical-schema-recovery-run1.log |
| 后端最终全量第三轮 | 889条，0失败/错误/跳过，172 XML，BUILD SUCCESS，exit0 | backend-full-regression-run3.log |
| 前端最终全量第四轮 | 96文件，804/804，exit0；新行key反例已纳入 | frontend-full-regression-run4.log |
| 前端最终构建第四轮 | exit0，46.30s；保留大chunk告警 | frontend-build-run4.log |
| 平台浏览器第7轮 | 12通过3失败，exit1，不签通过 | task6-browser-run7.log |
| 平台浏览器最终第11轮 | 15/15，exit0；实际回放dialog/归属与刷新/返回/前进已核 | task6-browser-run11.log |
| 会话行React身份定向 | 5条1F有效RED→5/5，exit0 | t5-row-identity-red.log、t5-row-identity-green.log |
| runner安全前置 | 4条1F（缺凭据exit1而非2）→4/4，exit0 | task6-runner-contract-red.log、task6-runner-contract-green.log |

后端XML目录为`tmp/test/maven-targets/observability-backend/target-20261004-064717/surefire-reports`，命令实测172个TEST XML。后端第一轮888条9F/5E与第二轮888全绿保留历史；失败为controller-only mock没有实现新公共入口及跨类残留无事实孤立行，修夹具和清理自身数据，没有关闭query gate或放宽安全oracle。

浏览器失败历史均保留：端口/management冲突、PowerShell5无BOM解码、引导强制改密与worker口令漂移、旧403文案断言、Ant Select定位、重复登录、SPA导航生命周期等待、隐藏候选项误当选中值，以及第8轮全局setup无baseURL导致相对me URL错误。第9轮14通过1失败，撤权计数窗口包含尚未完成的初始切页查询；等待初始列表200后测撤权，并额外点刷新验证无新会话/指标请求，仍保原零查询断言。第10轮15绿但深链只有URL，补实际dialog后第11轮再15绿。最终脚本使用实际SPA URL轮询并额外核验真实me主体；没有调整产品权限换绿。

精选截图及出处：`docs/tests/observability/evidence/jiuwen-task4-task5-20261004/README.md`。第11轮完整当次目录`tmp/test/jiuwen-task6/20261004-152949-c5a69cbe`；进程exit0且自有19091/18766监听已结束。表格体检真缺陷0；报告、精选证据与最终浏览器日志6文件秘密扫描0命中。此扫描范围不是全仓所有源文件卫生门。

## 复跑准备与方法

具备JDK/Maven、Node/npm、已安装前端依赖、Chromium及PowerShell7。凭据在当前进程环境中设置`OBS_E2E_ADMIN_USERNAME`/`OBS_E2E_ADMIN_PASSWORD`，不写到脚本或报告。使用两个空闲端口；现有服务不能为复跑被杀掉。

```powershell
mvn -f observability/backend/pom.xml test
cd observability/frontend
npm test -- --reporter=default --maxWorkers=2
npm run build
cd ../..
pwsh -NoProfile -File scripts/observability/run-b1-task6.ps1 -BackendPort 19091 -UiPort 18766
python test/observability/task6_runner_contract_test.py
python scripts/observability/table_pipe_audit.py
```

runner每次建唯一绝对路径H2，后端/UI loopback、management随机端口、停告警调度、指标缓存关闭、Redis独立namespace。等待迁移空检查点后播种已登记scope-a/b及producer-p/q/r；真实API强制改密且不保存cookie/storageState。通过真实machine events制造A/P、A/Q、B/R同sid会话，再创建零授/单授/双授用户。finally只清理本次启动的进程树，保留DB、日志和截图。`*.ps1`全局忽略加了仅该脚本的例外，确保可入库。

15个浏览器子检查对应固定VIEWER菜单/直达路由/API、退出与角色撤销、me集合与revision、指标收窄、六页切换、晚到响应、撤选、meta不符拒呈现、深链身份、Bridge、幂等重放、并发/409、凭据分离/CSRF及零scope壳。该夹具是平台合成回归，不是原生Jiuwen业务，且没有非空OTLP Trace/日志数据：六页请求正确不等于Trace三视图已完成验收。

## 后续必测与门禁

1. Task6补非空OTLP Trace/日志、可信图定义和三视图、实际模态框身份内容、obs basename深链；不得用空页面或从span顺序猜图。
2. Task7开启原始Python/Java应用前端，Studio按已批准轨A只起后端；补业务产物与平台查询关联、可靠事件重启/重试守恒。不得执行真实银行交易。
3. MySQL实例/客户旧库副本、客户Collector G-OTEL-1、Finance权威receipt、生产身份和ACL/TLS/proxy仍独立开放；需要可控环境及真实出处，不制造PASS。
4. Task8逐条94/135/SP8核证据、完整代码审核与最小重构。当前未新增正式ID、未改整案PASS、未提交推送。

## 新发现OJD-60：反馈写不能借读路径完成而签收

已核源码：`SessionDetailModal.jsx`评价状态key为裸sessionId，发送也只有sid，失败catch仍显示“已提交”；`satisfactionDisabled`未实际消费且页面固定传false。`SatisfactionController`没有当前数据scope解析，`SatisfactionService:148/189`仍findBySessionId；`SecurityConfig:296`对控制台POST有OBS_SESSION_READ与CSRF，**不是匿名公共接口**，但功能权限不等于可写他系统。独立public/mobile反馈入口复用service，必须分开核可信来源，不能直接施加管理端登录伤害原流程。

判断：属于本期未闭写边界，源码足以拒签安全，但当前没有实际越权写复现，不把推断记成实测泄漏。整改合同已写72 N节、00 R-55和原ID子检查：完整身份＋当前授权解析、他域/未知同形404、歧义409且零写；保留既定角色和有效Demo/mobile反馈，不相信payload自报归属；前端三元组状态、真成功才标已提交、禁用生效。下一包须先补行为RED/真实HTTP/DB正反例并实现，不是直接遗留下一期。
