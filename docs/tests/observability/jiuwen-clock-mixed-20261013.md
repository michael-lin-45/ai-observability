# Jiuwen 时钟混合批次补验收（2026-10-13）

状态：本包限定通过。仅TC-SKEW-06/OJ-TRACE-04新增PASS，正式118/87/24→120 PASS/85 NOT_RUN/24 BLOCKED（229基数不变）；其他原案判定SHA与施工前相同。设计/步骤/oracle见[计划](../../plans/jiuwen-resume-20261004/clock-mixed-1013.md)及72 F1。以下“待/进行中”段落保留为阶段历史，以末次结果为准。

真实HTTP→隔离H2→认证聚合，Span和指标分别摄入。后续共享UI只追加合同数据，不清历史。目标TC-SKEW-06与OJ-TRACE-04，缺陷、RED/GREEN、全量、部署、判定及复跑方法待补。

## 过程证据与问题（历史阶段）

- CLOCK-1013-01：默认fresh red3b两入口2F/0E/exit1，RUN-005 baseline count999/sum1198800/mean1200，mixed count1000/sum1197800/mean1197.8。负Timer指标污染真实SQL聚合，不是Span检测失败。
- 最小修复仅目录确认TIMER后拒绝负value或sum；既有逐点拒绝集合确保同批正常继续、台账记一次、legacy不副写。Span原值/非Timer/合法零不变。定向默认fresh 9/9、0F0E0skip、exit0、02:23，含新HTTP3案和原时钟6案；最终full尚未结束。
- 旧共享运行栈deployed-red1实际SQL三事实含-1000，1F/exit1；证明旧部署同缺陷。该合同负事实保留不删，守卫不追改历史；历史坏值读防御/清理不在本包签收范围。
- browser2 2/2、exit0：SQL/API原时间/父边守恒，目视负值-1000ms与不可用时间轴、偏移徽章并存；子越父1.50s及原父边、WAITING_SOURCE均可见。最终部署后仍需复跑。
- 非产品失败分开保留：red1/red2正常基线NO_DATA为3m范围配5m步长错误；red3 Maven参数被PowerShell拆分未跑测试；browser1外显1.50s预期错。最终夹具用完整5m范围，非空且独立字面oracle。

## 末次结果

| 验证面 | 当次结果 | 边界 |
|---|---|---|
| 真实HTTP/隔离H2 | 两入口999/1非空对照、合法0ms，共3新案；定向联原时钟6案=9/9，exit0 | 不是共享库/客户Collector；Span与指标分别投递 |
| 默认fresh后端全量 | target-20261012-164456，1180/1180、210 XML，0F0E0skip，Maven/wrapper exit0，549.317秒 | 614输入SHA未变；不使用固定输出目录 |
| 前端 | 本包无修改，243输入SHA与前包914/build证据全同 | 明确复用，不宣称本轮重跑前端全量 |
| 保库部署 | manual-20261013-005657，实际READY7/7；834199552字节离线备份SHA一致 | 不删库/不手工删锁；启动wrapper后台管道未返回，不冒称exit0 |
| 时钟合同末次 | 3/3、22.2秒、exit0；原负值/父边/API/列表/瀑布/调用森林及新Timer持久/查询/台账全核 | SQL只保1200和0；拒-1000台账增1；FRESH count2/sum1200/mean600 |
| 指标角标 | 1/1、15.3秒、exit0；本案31=SQL31，页面逐角标一致 | 当时数值，后续新增异常会自然增加，不锁死31 |
| 原Swarm与平台 | 四角色+可靠源对账5/5、五页面七洞察Tab1/1、原生完整5m指标1/1、部署指标2/2，runner exit0 | 原UI18767；本机确定性模型，不代真实Finance |
| 原生指标窗 | 2026-10-12T16:59:21.488Z到17:04:21.488Z；973目录处理源点、79匹配、0失败 | 完整300秒源窗，不是以1.6分钟测试耗时冒称5分钟；无数据源仍WAITING |
| Java | 当前仓Demo UI/HTTP/SSE/日志7/7，1.4分钟、runner exit0 | 含2平台日志合同；本地新增Demo UI非上游官方UI |
| 历史守恒 | 部署前/离线/部署后/末次四检查604旧会话、1405旧轮内容SHA相同，非contract隔离0 | 本轮新增7会话/7轮保留；未清洗旧合同负指标事实 |

精选[manifest](evidence/jiuwen-clock-20261013/manifest.json)列28项及SHA，加manifest共29件；[closure-summary](evidence/jiuwen-clock-20261013/closure-summary.json)、[部署证明](evidence/jiuwen-clock-20261013/deployment-proof.json)、[末次Timer](evidence/jiuwen-clock-20261013/clock-deployed-timer.json)可直接核数。完整JUnit含随机认证属性，数据库和密码库不提升入库。备份SHA256为`6b698c0596faf892f44448db428f1d819d6d8ca7c7123ad805dbc0016f81578a`。

正式末次：OJ38/41/15，T082/44/9；剩109=56本地+13本地依赖+22Studio后续+18外门。原92本地已闭36。没有把JUnit9例换成9正式原案，MAPE01仍待裁决。本包作者限定复核不替代最终独立整包审核；其余拓扑、真实Redis等依赖、冷端性能/冻结、客户Collector、Finance receipt、Studio生产仍开放。守卫仅新摄入，旧负值事实查询读防御/清理另列待增强，不能由本包代签。

末次目视复核负值瀑布与总览角标截图：-1000ms未归零、原开始晚于结束、轴明确不可用，角标31与SQL同；没有由时间顺序造路径。顺带观察总览“单轮交互平均总Token显示0、周期总量38534”，仅凭总量不能断定平均值错误，需下一洞察包核分母/窗口/零值有效性；登记观察而非确认缺陷，不因此改当前时钟判定或推造值。

卫生门末次：28项manifest逐一重算SHA一致；29精选加报告/计划共31文件秘密扫描0命中；表格审计真缺陷0，四账本检查及非目标判定SHA守恒通过，工具测试10+10通过，git diff --check exit0（既有CRLF提示不作失败）。本包没有提交、推送或合并。

## 复跑方法

历史阶段记录（现以末次结果为准）：默认fresh后端full已完成，target-20261012-164456，1180/1180、210 XML、0F0E0skip、Maven/wrapper exit0，549.317秒，614输入SHA未变。前端未改，当前243输入SHA与前包914/build证据完全相同；明确复用，不写成本轮重跑。正常停旧7进程，离线834199552字节备份SHA核实，manual-20261013-005657实际READY7/7，历史604会话/1405轮至部署后三检查内容摘要相同。部署路径校验脚本首误用模块相对路径，停栈前拒绝，修后成功，旧失败保留。

历史部署阶段结果（当时待项现已按末次结果完成）：原Swarm四角色及可靠对账5/5、五页面七洞察Tab1/1、Java当前仓Demo UI/HTTP/SSE/日志7/7均实际通过且Java runner exit0；角标TC-SKEW-04 1/1通过。完整五分钟原生指标与新Timer合同当时仍待，未提前改正式判定。

在仓库根目录使用PowerShell 7。以下HTTP测试使用随机内存H2及随机端口，自建临时账号，不读写共享库：

```powershell
.\mvnw.cmd -o -f observability/backend/pom.xml '-Dtest=ClockMixedBatchHttpAcceptanceTest,OtlpParserClockSkewTest,ClockSkewMetricEligibilityTest,ClockSkewRejectionQueryIntegrationTest' test
.\mvnw.cmd -o -f observability/backend/pom.xml test
```

首命令期望9例全部通过；第二条是默认新目录后端全量（以当次XML实际计数为准）。不要加固定build.dir做正式签收。对照案同时检查999正常Span及1负Span、两个目录时延的非空曲线/count/sum/平均/分位数、三来源台账；零案确认0ms有count1且FRESH，不误作空心跳。

共享实际浏览器需统一9090/8765栈READY7/7并使用本机密码库，不重置账号。先用既有入口确认状态，再用手工指南的运行时环境设置方式读取凭据；不得打印或提交账号/ingest文件。运行以下入库spec，输出目录每次用新名字：

在新的PowerShell 7窗口内先配置以下环境（口令只进入该窗口环境，不输出、不保存storageState，结束关闭窗口）：

```powershell
Set-Location D:/GitHub/mobile-ai-bank-demo
$state = Get-Content -Raw tmp/test/jiuwen-task6/manual-current.json | ConvertFrom-Json
if ($state.phase -ne 'READY') { throw '需要READY栈，请先按四形态启动指南启动' }
$account = Get-Content tmp/test/jiuwen-manual-durable/accounts.local.txt |
  Where-Object { $_ -match '^jiuwen-admin\s+' } | Select-Object -First 1
$parts = $account.Trim() -split '\s+'
if ($parts.Count -ne 3) { throw '本机账号记录缺失，请勿重置密码' }
$env:OBS_E2E_ADMIN_USERNAME = $parts[0]
Set-Item Env:OBS_E2E_ADMIN_PASSWORD -Value $parts[2]
$env:OBS_E2E_PREBOOTSTRAP_ADMIN = 'false'
$env:OBS_UI_BASE_URL = $state.observabilityUi
$env:OBS_T0_BACKEND_URL = 'http://127.0.0.1:9090'
Set-Item Env:OBS_E2E_INGEST_TOKEN -Value ((Get-Content tmp/test/jiuwen-manual-durable/ingest.local.txt |
  Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Select-Object -Last 1).Trim())
$env:JIUWEN_NATIVE_H2_JAR = (Get-ChildItem (Join-Path $env:USERPROFILE '.m2/repository/com/h2database/h2') -Recurse -Filter 'h2-*.jar' |
  Sort-Object FullName -Descending | Select-Object -First 1).FullName
$env:SPRING_DATASOURCE_URL = 'jdbc:h2:file:D:/GitHub/mobile-ai-bank-demo/observability/backend/data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE'
```

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
npx.cmd playwright test test/observability/e2e-jiuwen-clock-truth.spec.mjs --workers=1 --reporter=line --output tmp/test/clock-manual-unique
npx.cmd playwright test test/observability/e2e-t0-admission-ledger.spec.mjs --grep TC-SKEW-04 --workers=1 --reporter=line --output tmp/test/clock-badge-manual-unique
Remove-Item Env:OBS_E2E_ADMIN_PASSWORD,Env:OBS_E2E_INGEST_TOKEN -ErrorAction SilentlyContinue
```

前三合同必须3/3通过，角标1/1通过；不要把浏览器未运行或SQL错误当零行。新Timer合同仅追加独立model标记1200/-1000/0，期望SQL只保存1200和0、台账增加1、认证查询count2/sum1200/mean600。它是平台合同，不是原生业务故障注入。原生回归仍须原Swarm UI的可靠对账及Java当前仓Demo UI/HTTP/SSE/日志，使用已有两个verify runner；不以这些替代真实Finance、客户Collector、Studio生产或生产性能门。
