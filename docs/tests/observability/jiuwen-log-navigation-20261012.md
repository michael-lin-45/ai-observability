# Jiuwen 日志归属与响应码整改（2026-10-12）

结论：本包已完成开发、保库部署及完整正反例验证，签收OJ-LOG-03与OJ-LOG-06两个原案。正式合计113 PASS/92 NOT_RUN/24 BLOCKED（OJ32/47/15，T081/45/9）；未签116=63本地+13本地依赖+22Studio后续+18外门。下方“执行中/未签/待复验”保留为当时阶段历史，以本节末次为准；不以作者自测替最终独立整包审核。

## 末次验证与证据

| 层次 | 实际结果 | 限定 |
|---|---|---|
| 后端默认fresh全量 | 1173/1173，208 XML，0F0E0skip，09:15，exit0 | target-20261012-115730；612输入启动冻结且未变，重点HTTP8/8 |
| 前端末次全量与build | 106文件908/908，743.40秒；build 33.08秒，两命令exit0 | 244输入冻结且未变；旧902/907不是末次，Router/chunk警告保留 |
| Java演示UI与真实源链 | 正常7/7（1.4分钟），sample0 1/1（24.5秒），runner exit0 | 正常七例含两条明确标注的platform contract；Java UI是本仓添加的Demo入口，不冒称上游官方UI或真实银行receipt |
| Swarm原UI与共享页面 | 四角色登录+原UI对账5/5（1.5分钟），五页面/七洞察Tab矩阵1/1（46.7秒），六页撤权6/6（2.4分钟），runner exit0 | 实际可靠事件与重试对账；功能验证，不签性能、生产身份或客户Collector |

OJ-LOG-03：Java原UI发起→源outbox单事实→实际Collector两日志→SQL/API同trace/session→日志按钮实际点击Trace/Session；无手工goto代替点击。同名会话两个系统分别回放自己的内容；有目标Trace授权但来源系统不符时不打开抽屉，缺/冲突producer不猜；撤权显式403、合并过滤0、同页旧日志清除。sample0仍有完整可靠回放，实际Trace点击为受控404而非列表兜底。

OJ-LOG-06：明确标注合同夹具，真实HTTP→SQL/API/UI验证vendor原值含两侧空格、0/200都UNKNOWN，缺码NOT_PROVIDED、别名冲突CONFLICT不任选，PII按既有治理掩码。查询前后SQL事实相同，未从INFO/HTTP猜成功。不是由本例签OJ-LOG-04四类PII全链/Redis门。

精选证据：[manifest](evidence/jiuwen-lognav-20261012/manifest.json)、[完整摘要](evidence/jiuwen-lognav-20261012/closure-summary.json)、[保库证明](evidence/jiuwen-lognav-20261012/deployment-proof.json)。23件精选文件逐件SHA匹配原产物，连manifest共24文件秘密扫描0命中。backend/frontend是启动前输入冻结；根E2E脚本SHA在测试后捕获，不冒称整仓启动冻结。作者实际查看最终日志页、未知码、错来源和sample0截图，无该包内容遮挡；不将截图静态检查代替浏览器断言。

## 复跑及当前进程

收口检查：四套账本重生成/校验exit0，只有上述两OJ原ID变更；排除两目标ID后的四套人工判定SHA均不变。账本守卫与剩余矩阵工具20/20、178 subtests通过；00四节及其余文档共9份末次口径核对通过，23件精选原/选文件SHA逐件相同；表格列数审计0真缺陷，git diff --check退出0（LF/CRLF提示保留）。精选24件加本报告/计划共26文件秘密扫描0命中。正式229条与分组基数未变，LC/SP单列不混入。

先确认共享库已备份、端口空闲且无别的AI/人工启停；不要删除DB或锁、不要在运行库上做文件复制。已有栈只读检查后直接验证，不为测试清库；必要重启先按保库运维说明正常停机并离线备份。

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
# 无运行栈且已完成保库准备时；默认fresh，不加IncrementalBuild
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action start -Scenario normal -CaptureMetrics
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1 -VerifyNativeRevocation
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1 -CaptureLogs
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1 -CaptureLogs -SampleZero
```

凭据由脚本从本机统一密码库读取，勿粘贴到命令/截图/报告。当前manual-20261012-201219仍READY、7/7，观测UI8765/后端9090、Swarm原UI18767；Java19304辅助进程两轮后按runner身份校验正常退出。历史604会话/1405轮在部署前、部署后、验证后内容SHA完全相同；测试仅追加自身遥测/合同事实及临时E2E用户/授权，登录元数据正常变化，不称测试后全账号表字节不变。无历史删除/锁手删/共享库故障注入。

## 仍开放（不由本包代签）

SKEW06非空逐指标基线、真实Redis PII整案、客户Collector、生产身份/ACL、Studio生产、完整冷端性能、最终独立审核及余下原案；MAPE01仍等96项判据裁决，不静默降低。完整人工验收总手册和长期Java辅助入口仍属总体交付收尾，不因本包20条浏览器测试冒称全项目完成。

## 根因与实现边界

LOG-1012-01：SQL已存治理后的session属性，但LogEntryVO只返回旧字段/系统。LogViewerPage只有Trace裸链接，无直接Session入口。补安全标量sessionId/producer，producer取显式别名或serviceName精确登记，归属必须与行systemKey相同；冲突/跨系统显式值不得退回serviceName，坏JSON不猜。每页所有候选producer一次findAllById批查，不做跨请求缓存。没有新表、没有历史实体回填、没有暴露完整attributes。

LOG-1012-02：未知response code留在存储JSON而无投影。新增responseCode/responseCodeStatus；仅三个显式别名，保既有PII治理后的标量原值；未知或200一律UNKNOWN，无码NOT_PROVIDED、alias冲突CONFLICT，不从传输码/日志级别猜业务终态。页面可辨未知/冲突，旧响应字段保留。

新日志Trace URL带行systemKey，Session URL有完整三元组才可点击。原Trace对象API不接受systemKey收窄，因此还须目标页来源归属核验；不能把“URL带参”说成已实现服务端新ACL。原对象ACL/404与多系统Trace查询合同不变。

## 真实测试过程（含失败，阶段历史）

1. 前端首轮4例3F/1P（Trace按钮/Session按钮/UNKNOWN显示缺失），最小实现后与既有scope/StrictMode/撤权测试共2文件18/18，exit0、18.97秒。React Router future-flag警告保留，未称零警告。
2. 后端fresh red1为3例2F/1P。两个真实失败是缺sessionId和UNKNOWN；负例方法的首绿被复核发现为空循环：serviceName换producer但没登记resource alias，落unknown系统而授权查询零行。补alias及严格5行/行系统断言，不删除原失败。
3. 后端fresh red2为3F/0E/0skip，03:08、exit1；三个原缺口均真实出现。修后fresh green1为8个真实HTTP方法+8个旧日志过滤/scope例，共16/16、0F0E0skip、03:18、exit0。正例B Trace ID后来校正为B实际源Trace，最后全量须重验。
4. 冻结backend/src、backend/pom及根catalog共612输入，SHA树ee1ebd008ba24b205f93b84328cd6da83635f35df8720e01475ada953bd13a25；默认fresh full1（target-20261012-115730）1173/1173、208 XML、0F0E0skip、09:15、exit0，源逐项未变。聚合summary记录日志SHA与重点XML原SHA，但不提升含认证属性的原JUnit XML。
5. 第一轮前端全量106文件902/902（857.62秒、exit0）。随后补Trace目标来源校验：新增4例修前全失败，修后连旧用例5文件36/36（26.05秒、exit0）。普通Trace列表入口的对象授权集合保持原规则，带来源systemKey的深链要求实际返回恰为来源单系统；URL参数不是服务端新ACL。hash入口清来源还在补例，最终全量/build另跑，不沿用此前全量。

## 阶段进度记录（旧待复验表述以末次为准）

LOG-1012-03修复已获真实RED→GREEN：授权外来源先挡初始化，避免首查列表抹去拒绝提示，两个业务请求都不发。最后定向5文件38/38、24.59秒、exit0；末次全量/build在跑，源码244输入SHA树f42fe2a0726eb003b577d15c85877603d048830632f59aa912f911b4dbf39af8。Java第二轮7/7、1.3分钟、exit0；两合同夹具与真实Java链分开标注。Swarm已实际登录四角色并完成原UI可靠对账5/5，页面/洞察及撤权矩阵继续，不把已过切片扩签其它原案。

保库部署已完成：manual-20261012-201219，READY且7/7；离线备份834199552字节、SHA256 E02E26C1486E1141082A7A3F1D6163EAF8D1C61E1046BC5FE1B7D2F42DF9F241。前后历史604会话/1405轮内容摘要、账号83与角色摘要均不变，迁移COMPLETED、非合同隔离0；正常启动只增加自己的遥测，不删历史。该证明不是MySQL迁移或生产安全签收。

前端第二轮全量106文件907/907、810.15秒，build退出0、40.55秒；大于500kB的chunk警告保留。最后补授权外来源提示测试又真实1F/3P：首查列表清error会覆盖拒绝提示（未打开越权详情）；另包小修后须再全量/build，907不是最终修复签收。

Java原生浏览器首轮6P/1F（1.7分钟）：源日志→Collector→SQL/API、直接Trace/Session点击和同页撤权已过，未知码SQL/API/UI合同已过；同名会话合同测试误将可靠事件接口202/SESSION_EVENT_ACCEPTED写成通用200/0，失败发生在夹具断言。对照真实Controller及原契约测试只修该断言，保留首轮失败，第二轮在跑。机器接收不等于最终业务结果，仍须校验回放输出。系统Python无pytest，改用已安装的Swarm .venv实际执行runner身份三例3/3、4.62秒；直接执行pytest文件的空输出未当通过。

真实HTTP使用独有UUID H2 mem、实际机器摄入、真实VIEWER与scope；Redis recent-list仍是mock，不能代OJ-LOG-04。原生Java/Swarm业务日志点击与同名会话/撤权/采样零404交互还待保库部署。共享栈只读核实0/7后通过既有stop退休旧状态（没有存活进程被杀）；数据库未删除，残留H2锁不手删，部署前须正常只读关闭、离线备份及内容摘要核对。

TC-SKEW-06须有999正常+1负耗时的非空逐指标基线，不用空metric_fact或只测标记计数冒签。TC-MAPE-01仍待用户明确原96项数值判据。最终审核、冷端性能、Studio/生产/客户外门均开放。
