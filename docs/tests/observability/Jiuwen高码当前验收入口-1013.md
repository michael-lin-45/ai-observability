# Jiuwen高码当前验收入口（2026-10-13）

本轮最新实测：manual-20261013-210955保库READY7/7、8765平台及18767原Swarm保持运行；原Swarm/四角色/五页七洞察Tab6项通过。Java当前制品自动验收7/7通过（含两平台日志合同），临时19304已自动停止；按下文保持服务后再手工点。历史604/1405内容未变，详jiuwen-insight-implementation-20261013。

本文覆盖旧四形态手册中启动地址/状态：平台共用9090/8765。19304是Java当前验收端口，8090有10月8日旧Java进程，不将其healthy当作新制品验收，不结束该旧进程。

## 一、现在直接可体验：Python高码／原Swarm

1. 打开 http://127.0.0.1:18767/ 。这是源码仓Swarm原UI，bank_obs加载Python高码链；不是桌面exe，也不是手机银行UI。
2. 输入 `Please reply with the local verification phrase. Do not use tools or perform transactions.`，等待 `NATIVE_UI_OK`。当前模型为本机确定性验收模型，不是真实银行/商业LLM效果验收。
3. 打开 http://127.0.0.1:8765/ ，用本机密码库中的jiuwen-admin登录。密码文件用记事本打开 `D:\GitHub\mobile-ai-bank-demo\tmp\test\jiuwen-manual-durable\accounts.local.txt`，不要发密码/Cookie截图。
4. 顶栏系统范围选择native-jiuwen，打开会话回放，按刚才时间找会话，核system=native-jiuwen、producer=native-jiuwen-e2e和输入/输出。复制sessionId，核同笔Trace树/瀑布/调用画布及日志session.id查询。没有graph definition不应凭span顺序出现业务路径。
5. 总览/指标/洞察是同系统时间窗聚合，不要求逐卡出现sessionId；WAITING/缺数不当0。真实模型配置请另行切换场景，当前不要覆盖正在施工使用的验收栈配置。

PowerShell7只读状态检查：

```powershell
cd D:\GitHub\mobile-ai-bank-demo
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
```

本轮实测登记7/7、平台与Swarm HTTP200、9092健康UP；这是可达性，不代替每次新业务对账。不要同时restart共享栈。

## 二、Java高码：先验证或启动当前制品

Java有本地新增演示UI，位于agent-runtime-java的Demo，**不是上游官方业务前端**。无需再编译7仓才能体验。既有自动化入口会核Demo内嵌app/spec/adapters/extension与当前安装制品SHA，再启动19304、真实开页/HTTP/SSE/对账；结束自动停止自有Java，因此跑完19304不可访问是预期。

```powershell
cd D:\GitHub\mobile-ai-bank-demo
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1 -CaptureLogs
```

不要与手工19304服务同时执行，脚本遇端口占用退出、不杀占用者。报告和日志在tmp/test/jiuwen-task6/java-original-时间/。

若要自己保持页面运行，另开PowerShell7窗口，先完成上条制品检查，再执行以下命令（前台Java，按Ctrl+C只结束该进程；平台/Swarm不停止）。

```powershell
cd D:\GitHub\mobile-ai-bank-demo
$state = Get-Content -LiteralPath tmp/test/jiuwen-task6/manual-current.json -Raw | ConvertFrom-Json
if ($state.phase -ne 'READY') { throw '先确认共用手工栈READY，不要清库重启。' }
if (Get-NetTCPConnection -LocalPort 19304 -State Listen -ErrorAction SilentlyContinue) { throw '19304已占用，不要结束未知进程。' }
$env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN = (Get-Content -LiteralPath tmp/test/jiuwen-manual-durable/ingest.local.txt -Tail 1).Trim()
$env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_ENDPOINT = $state.backendUrl + '/api/v1/sessions/events'
$env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_PRODUCER = 'java-jiuwen-e2e'
$env:OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_OUTBOX = 'D:/GitHub/mobile-ai-bank-demo/tmp/test/jiuwen-manual-durable/java-manual-outbox.db'
$env:OPENJIUWEN_SERVICE_OTEL_ENDPOINT = 'http://127.0.0.1:19318'
$env:OPENJIUWEN_SERVICE_OTEL_LOGS_ENABLED = 'true'
$env:OPENJIUWEN_SERVICE_OTEL_SAMPLE_RATE = '1'
$env:OTEL_EXPORTER_OTLP_ENDPOINT = 'http://127.0.0.1:19318'
$env:OTEL_EXPORTER_OTLP_PROTOCOL = 'http'
$env:OPENJIUWEN_SERVICE_LLM_PROVIDER = 'demo-balance'
# 下方仅适用于本地受控模型。隔离请求使用每次新建的占位输入，不传真实模型凭据。
$env:OPENJIUWEN_SERVICE_LLM_API_KEY = [Guid]::NewGuid().ToString('N')
$env:OPENJIUWEN_SERVICE_LLM_API_BASE = 'mirror://demo-balance'
$env:OPENJIUWEN_SERVICE_LLM_MODEL_NAME = 'demo-balance'
cd D:\GitHub\agent-runtime-java
java -jar service/agent-service-demo/target/agent-service-demo-0.1.3.jar --server.port=19304 --server.address=127.0.0.1 --openjiuwen.service.otel.enabled=true
```

1. 等服务启动，另一个浏览器打开 http://127.0.0.1:19304/health ，须agent_loaded=true；再打开 http://127.0.0.1:19304/ 。命令尚未在手工前台模式实跑时，不以文档存在声明已启动。
2. 点查余额或输入“查余额”，本地余额夹具应返回1280.50；转账问题应说明不办理，不执行真实交易。
3. 页面复制会话号/点击观测回放链接，平台登录后选java-jiuwen，核producer=java-jiuwen-e2e、相同conversationId与问答。不要拿Swarm的native-jiuwen范围查询Java会话。
4. 核同笔Trace与日志，无上游graph definition只显示已采集调用，不要求业务动态路径。模型/工具真实效果、金融receipt、生产ACL/Collector不在余额夹具验收内。

源码改过而jar未重构时，禁止只启动旧jar。构建与四模块SHA守门详verify-jiuwen-java-demo.ps1及jiuwen-java-native-logs-20261009报告；将报错原文（不含凭据）交给施工方，不自行删除DB/环境或结束所有Java进程。
