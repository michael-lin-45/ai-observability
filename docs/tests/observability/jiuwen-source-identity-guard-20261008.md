# Jiuwen 原指标来源身份拒收守卫验证报告（1008）

## 结论

R19-OTLP的**静默漏字段风险已按72 N.24/R-81的拒收路线封住**，不是通用复合AnyValue/scope属性已支持。原源码与真实HTTP先红，修后后端无排除982/982、184 XML，package成功；原Swarm前端→可靠事件→平台对账、四角色登录5/5与五页七Tab1/1，新第一精确5分钟指标双跑1/1通过。保留dev-jiuwen全部既有增量，无提交推送、无历史事实回填/删除。

正式判定不因这20个组件子检查自动增加：OJ94为26 PASS/15 BLOCKED/53 NOT_RUN；T0135为29 PASS/9 BLOCKED/97 NOT_RUN；共55 PASS/150 NOT_RUN/24 BLOCKED。SP8仍仅后端8 BACKEND_PROBE_PASS；R03-A2A取消及Java日志来源、Finance/Studio/客户Collector等门仍OPEN。旧[四包报告](jiuwen-fourpack-acceptance-20261008.md)的962后端及两个P1为此小包前快照，此处只补R19限定守卫。

## 1. 改动与代价

- OtlpMetricPayload：复合/未来AnyValue字段只记录出现标志，不保值；scope属性、resource/scope丢失计数可用于拒收，不进入原v1序列序列化。0、false、空字符串与empty AnyValue仍有意义；空scope属性及0丢失计数合法。
- OtlpParserService：sum/gauge/histogram（含raw RAG分支）写入前统一校验，复合/未知类型、非空scope属性、非零丢失计数、重复/无效属性key与多scalar oneof拒收。台账理由为UNSUPPORTED_SOURCE_IDENTITY，不含属性key/value；同批合法点继续，坏点不进入metric_fact、metrics_agg或Redis。
- v1摘要/64字符SHA、已有指纹及schema不变，固定字面输入的SHA回归通过；原NULL/key累计混窗硬门不变。新代码不能修复历史已碰撞数据；原始来源缺证的旧窗口不签精确、不猜填。
- 代价：合法的复杂OTLP类型目前也拒收，用户须查询管理员拒收台账；非空scope attributes即使标量也暂不摄入。未来完整canonical支持须独立版本化与切窗；当前parsed字段仍为遍历数，不是成功写入数。本包不是标准OTLP partialSuccess接口或客户Collector准出。

依据：[OTel官方AnyValue与属性定义](https://github.com/open-telemetry/opentelemetry-specification/blob/main/specification/common/README.md)说明复杂与空值有意义；本平台应支持或明确拒绝，不能静默丢掉后当精确来源。此次选择后者，保持当前平台架构及合法标量链路。

## 2. 实测证据

| 对象 | 结果 | 证据/边界 |
|---|---|---|
| JSON→真实parser→SQL初始RED | 15例14F/0E | source-identity-red-1008.log；合法标量1通过，不把编译失败作RED |
| 首次定向GREEN | 35/35 | source-identity-green-1008.log；包含新16、原来源隔离7与旧摄入12；随后再补4个分支回归 |
| 最新无排除后端/package | 982/982、184 XML、0skip、BUILD SUCCESS | backend-full-source-identity-1008.log，target-20261008-125856；新增守卫最终20/20；耗时34:18，不当生产性能证明 |
| 真实HTTP旧运行版本RED | 1F：预期1事实，实际4 | source-identity-http-red2.log；9点中复合/缺scope等被静默存储或误去重；首轮/v1被Vite代理404不算功能RED |
| 最新HTTP/真实H2/台账 | 1/1、10.1s | source-identity-http-green.log；9遍历/1合法事实值2/8持久拒收；台账无原属性值；未删除旧RED夹具 |
| 重启后原Swarm UI及四角色 | 5/5、46.1s | source-identity-native-1008.log；run214257/browser214642，源2=facts2/turn1，ACK丢失重投唯一，Trace7/瀑布4/模型1/日志2，无图定义 |
| 五页面与七洞察Tab | 1/1、19.9s | 同log；真实原回合引用/授权范围/目录窗口，不签生产洞察业务结论 |
| 新原始支路限定双跑 | 1/1、12.9s | source-identity-metric-dual-1008.log；973源点/79匹配/0失败，4来源通过/3目录门/7已观察未映射/7缺源 |

双跑UTC窗口为13:44:50.173–13:49:50.173（本地21:44:50.173–21:49:50.173），source JSON在平台映射前独立捕获，事实与查询最终评估点同窗。不是全部21项已获得目录ID或客户Collector实测。原UI与平台Replay截图已实际查看，正文NATIVE_UI_OK同文；未把HTTP200、合成指标夹具或组件数折算为完整逐案通过。

精选13件证据：[jiuwen-source-identity-20261008](evidence/jiuwen-source-identity-20261008/)，含精简JUnit方法清单、HTTP台账/H2证明、原事件/投影/Trace/日志/截图及独立指标对账。原日志在tmp/test/jiuwen-task6，JUnit原XML不提升入库，避免包含环境属性。实际后台执行中断后继续完成，最终读取退出码0及XML统计，不以无输出签收。

## 3. 可复跑准备与方法

先按[四形态手工指南](openJiuwen四种形态手工验收-1006.md)准备固定账号库、系统scope-a/b和生产者p/q/r登记。启动器已有登记逻辑；不改密码、不清库。当前normal/CaptureMetrics栈READY，原UI18767、平台18766/obs、后端19091，日志run214257。无其他人操作时，源码变更后重新启动：

```powershell
cd D:\GitHub\mobile-ai-bank-demo
$env:JIUWEN_NATIVE_CORE_OVERLAY='D:/GitHub/mobile-ai-bank-demo/tmp/test/jiuwen-native-exception-20261005/core-overlay3'
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
# 已READY且代码未改则不必重启；只停止身份吻合的本轮进程。
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action restart -Scenario normal -CaptureMetrics
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1 -Scenario normal
```

验证脚本会真正打开原Swarm前端、输入受控提示并核原outbox与平台，随后五页七Tab；不是人工补发事件。再在同一PowerShell进程设置**本机运行时**参数（不在聊天提供口令、不打印变量、不导出storageState）：

```powershell
$accountLine=Get-Content tmp/test/jiuwen-manual-durable/accounts.local.txt | Where-Object { $_ -match '^jiuwen-admin\s+' } | Select-Object -First 1
$accountParts=$accountLine.Trim() -split '\s+'
$env:OBS_E2E_ADMIN_USERNAME=$accountParts[0]
Set-Item -Path Env:OBS_E2E_ADMIN_PASSWORD -Value $accountParts[2]
$env:OBS_E2E_PREBOOTSTRAP_ADMIN='false'
$env:OBS_UI_BASE_URL='http://127.0.0.1:18766/obs/'
Set-Item -Path Env:OBS_E2E_INGEST_TOKEN -Value (Get-Content tmp/test/jiuwen-manual-durable/ingest.local.txt -Tail 1).Trim()
$env:JIUWEN_NATIVE_H2_JAR='C:/Users/Administrator/.m2/repository/com/h2database/h2/2.3.232/h2-2.3.232.jar'
$env:SPRING_DATASOURCE_URL='jdbc:h2:file:D:/GitHub/mobile-ai-bank-demo/tmp/test/jiuwen-manual-durable/db/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE'
$manualState=Get-Content tmp/test/jiuwen-task6/manual-current.json -Raw | ConvertFrom-Json
$env:JIUWEN_RAW_METRICS_PATH=Join-Path $manualState.logDir 'native-metrics.jsonl'
npx.cmd playwright test test/observability/e2e-jiuwen-source-identity-rejection.spec.mjs --workers=1 --reporter=line --output tmp/test/jiuwen-task6/source-identity-user-run
# 独立源文件至少三次累计导出；精确5m窗口及各类型样本由用例硬验，不改期望值迁就结果。
npx.cmd playwright test test/observability/e2e-jiuwen-native-metric-dual-run.spec.mjs --workers=1 --reporter=line --output tmp/test/jiuwen-task6/source-identity-user-dual
mvn.cmd -f observability/backend/pom.xml package
```

账号/机器token/H2 jar缺失就先按手册准备，不以skip代签；H2地址由默认固定库构造，若实际配置不同须指向同一个授权测试库。输出目录可加新后缀，保留失败轮。指标测试只能用同原库中的对应独立来源窗口，新库无事实不得拿旧JSON代签。完成后保持normal栈运行，stop仍用记录身份校验脚本。

## 4. 自审与后续

完成作者限定自审，未做独立整包review，不声称R19完整审查/重构包结束。已检查：三instrument同守卫、raw RAG不能绕过；拒收原因长度可存；不持久化复杂值；v1散列稳定；同批合法点保留；没有新schema、授权放宽或历史改写。

后续R03原Java CancelTask端点已由[协议子包](jiuwen-java-cancel-route-20261008.md)限定补齐；下一内部包优先活跃Task精确取消→可靠取消事实→平台防迟到覆盖及真实日志，不能用S-21禁用例、此次负例或内部回调单测代签。后续通用AnyValue/scope canonical支持、全目录/多工具/多Agent/图生命周期、共享T0其余原ID继续按[去重清单](../../reviews/observability/jiuwen-remaining-work-inventory-20261004.md)执行；外部门解除条件见四包报告与174案JSON。此包不消除150 NOT_RUN/24 BLOCKED，不签生产Finance/Studio/Collector。
