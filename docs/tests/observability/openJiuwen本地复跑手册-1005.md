# OpenJiuwen 可观测本地复跑手册（2026-10-05）

这份手册记录可复跑入口。自动化凭据只在当前进程环境；手工入口另有固定本地账号库，首次随机口令仅存ignored `tmp/test/jiuwen-manual-durable/accounts.local.txt`，不进聊天/仓库。二者不能混用。脚本发现端口占用退出，不盲停其他服务。

要留下一套给自己点的 Jiuwen 栈，用 `scripts/observability/restart-jiuwen-manual-stack.ps1`。逐步点击说明在 `docs/tests/observability/openJiuwen四种形态手工验收-1006.md`。该脚本不碰 Spring AI。

## 1. 平台权限与系统范围

入口：`scripts/observability/run-b1-task6.ps1`。需要 PowerShell 7（`pwsh`），不要用 Windows PowerShell 5。

开工前在当前进程设置：

- `OBS_E2E_ADMIN_USERNAME`
- `OBS_E2E_ADMIN_PASSWORD`

默认后端 `19090`，界面 `18765`。脚本自己生成摄入令牌，并使用该轮目录下的独立 H2：`tmp/test/jiuwen-task6/<runId>/db`。CORS 通过 JVM 参数把该界面端口放进允许名单。首次登录会改密码，后续用例读 `OBS_E2E_PREBOOTSTRAP_ADMIN`。

成功时后端 `/health` 返回，迁移检查点 `session-identity-v1` 为 `COMPLETED`，再灌入 `test/observability/fixtures/b1-scope-systems.sql`。失败看同一轮的 `backend.log` 与 `ui.log`。

## 2. 原生 Swarm 纵切片

同一脚本加 `-NativeReconciliation`。它再调用 `scripts/observability/run-native-jiuwen-reconciliation.ps1`。

还需要：

- `D:\GitHub\jiuwenswarm\.venv\Scripts\python.exe`
- 本仓 `observability/otelcol-contrib.exe`
- 端口 19301、19302、19303、19305、19310、19311、19318、19320、18767 都空着

产出仍在该轮 `tmp/test/jiuwen-task6/<runId>`。原生 producer 是 `native-jiuwen-e2e`。本机模型和本机 Collector 不能当成 Finance 回执或客户 Collector。

可选的 core 覆盖层只能放在 `tmp/test` 下，并且 metadata 必须仍是 `Version: 0.1.16`。不设置 `JIUWEN_NATIVE_CORE_OVERLAY` 时用已安装的 SDK。

### 2.1 失败、取消、零采样和真实重启（1005）

在仓根 `D:\GitHub\mobile-ai-bank-demo` 的 PowerShell 7 执行。先按§1将当次随机账号/密码注入环境（密码须满足控制台强度要求），不要把实际凭据写进脚本或报告。测试自动在认证浏览器中改首次密码，结束后只停止本轮自有进程，保留独立库和workspace；故浏览器验收不是手填静态事件。

```powershell
pwsh -NoProfile -File scripts/observability/run-b1-task6.ps1 -BackendPort 19091 -UiPort 18766 -NativeReconciliation -NativeScenario failure
pwsh -NoProfile -File scripts/observability/run-b1-task6.ps1 -BackendPort 19091 -UiPort 18766 -NativeReconciliation -NativeScenario cancel
pwsh -NoProfile -File scripts/observability/run-b1-task6.ps1 -BackendPort 19091 -UiPort 18766 -NativeReconciliation -NativeScenario sample0
pwsh -NoProfile -File scripts/observability/run-b1-task6.ps1 -BackendPort 19091 -UiPort 18766 -NativeReconciliation -NativeScenario restart
```

四条必须逐条等退出，不能并行（同端口/后端构建目录）。本轮前提还包括原Swarm前端已安装依赖、本仓Node依赖、Java/Maven、H2 jar和本地Collector可用；当前Swarm实际安装的旧SDK与最新源码不一致，需要如下隔离wheel，不覆盖共享`.venv`。

在 `D:\GitHub\openjiuwen-agent-core` 构建含本轮修补的源码（0.1.16），使用一个**新的**本仓tmp/test目录，避免覆盖既有wheel：

```powershell
uv build --wheel --out-dir D:/GitHub/mobile-ai-bank-demo/tmp/test/native-user-rerun/core-wheel
```

回到本仓，解包到不存在的目录并设置overlay（已有目录先换新名字，不删除旧证据）：

```powershell
$wheelPath='D:/GitHub/mobile-ai-bank-demo/tmp/test/native-user-rerun/core-wheel/openjiuwen-0.1.16-py3-none-any.whl'
$overlayPath='D:/GitHub/mobile-ai-bank-demo/tmp/test/native-user-rerun/core-overlay'
if (Test-Path -LiteralPath $overlayPath) { throw 'Use a new overlay directory; preserve old evidence' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
[IO.Compression.ZipFile]::ExtractToDirectory($wheelPath,$overlayPath)
Get-FileHash -Algorithm SHA256 -LiteralPath $wheelPath
$env:JIUWEN_NATIVE_CORE_OVERLAY=$overlayPath
$env:JIUWEN_NATIVE_DIAGNOSTICS='false'
```

本次已验证wheel SHA256为 `12b2ab126796c3ff915feea577b5ea551607ee620bc9a573308031f2c8871e4d`；重新构建hash可能变化，记录实际hash及源码dirty，不默认同包。参考修补文件为Core `openjiuwen/harness/deep_agent.py`、本地 `adapters/openjiuwen-python/bank_obs/rail.py`；Swarm原UI生产代码未改。实际原应用入口是run_one_round的error-only结果，而Core stream归一覆盖另一入口，不能相互代签。

浏览器实际步骤由 `test/observability/e2e-native-jiuwen-exceptions.spec.mjs` 可重跑实现：打开原UI `http://127.0.0.1:18767`、等待连接、依赖arm后向真实编辑器发送不使用工具/交易的短任务。failure接受模型实际500与chat.error；cancel等模型真正开始再点原停止按钮、观察chat.interrupt；sample0观察实际回答和chat.final；restart观察完成后开始事件仍未ACK、平台已有唯一事实，保持ACK扣住等实际遥测闭合，再停启本轮app、原UI重新连接并读取旧回答。

平台 `http://127.0.0.1:18766/obs/`：查询带systemKey/producer/sessionId的同一业务，检查回放、列表终态和Token缺数；非零采样核同trace结构树/瀑布真实条、无图定义提示及两条精确日志。sample0整独立DB spans=0/日志0但可靠事件与回放完整，model/TTFT缺数；缺Trace详情页面降级另属R13，不在此绿签。重启核旧进程退出/新PID、同outbox、同body/producer/sequence、最终SENT2、duplicate200、facts2/session1/turn1与原span ID集保留。此子例不保证任意时点崩溃遥测无损。

成功须真实退出码0和Playwright `1 passed`，不是“服务已启动”或无输出。产物在当轮 `tmp/test/jiuwen-task6/<runId>/native-playwright`；restart的测试输出另在 `native-restart-playwright.log`，进程证据为 `native-restart-result.json`。raw服务日志可能含业务prompt，不作为精选证据分享。测试模型不是真实Finance交易，不签客户Collector。端口被其他服务占用时应调查/换计划，不盲杀。

## 3. 七仓基线

```text
python scripts/observability/openjiuwen_compatibility_bom.py --markdown tmp/test/observability-openjiuwen-progress/openjiuwen-compatibility-bom.md
```

退出码 0 只表示清单状态是 `RECORDED`。浅克隆会标 `EVIDENCE_INSUFFICIENT`。`DRIFTED` 表示本地 HEAD 和远端 tip 不一致。这个脚本不自动 fetch，也不升级依赖。

## 4. 定向测试

会话投影与取消轮，以及拆开后的两个会话测试类：

```text
mvn -f observability/backend/pom.xml "-Dtest=SessionEventIngestServiceTest,SessionIdentityIsolationTest" test
```

会话页候选分页：

```text
npx vitest run src/pages/__tests__/SessionViewerPage.identity.test.jsx src/api/__tests__/normalizers.test.js
```

在 `observability/frontend` 下执行。

## 5. Java 原服务 HTTP

仓：`D:\GitHub\agent-runtime-java`，分支 `dev-jiuwen`。启动类 `com.openjiuwen.service.demo.DemoAgentApplication`，默认端口 8090，接口 `GET /health`、`POST /v1/query`。测试不连外部大模型，使用内存假模型。

```text
mvn -pl service/agent-service-demo -am "-Dtest=DemoAgentApplicationTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -pl service/agent-service-demo "-Dtest=DemoMcpToolCallEndToEndTest" test
mvn -pl service/agent-service-demo/example/a2a "-Dtest=ExpenseReviewWorkflowTest" test
```

2026-10-05 这三条都是 BUILD SUCCESS：健康与查询 3 通过，工具链 1 通过，workflow 2 通过。打进观测平台的 trace 和日志仍不在这三条里。

同一天在 930 工作树又跑了进程内测试，BUILD SUCCESS，合计 43：team 监控 23，采样率 0 时 span 不记录。命令是 `mvn -f core/pom.xml "-Dtest=OtelTracerSetupTest,OtelTeamMonitorHandlerTest" test`。这不能代替 HTTP 载体上的采样 0 回放。

依赖的 core 是本机安装的 `agent-core-java` 0.1.16。930 上的 root span 修复在工作树 `D:\GitHub\agent-core-java-930-otel`，分支 `otelrail-root-per-context`。

## 6. 还不能用本手册签收的门

Finance真实交易、客户Collector、生产身份与TLS缺环境仍阻断。1007 Studio八探针已8/8 BACKEND_PROBE_PASS，无须重复安装；生产库/query/UI与回答表跨系统升级仍须真实库/身份，不能用mode=0探针或Demo旧凭据代签。MySQL按1005裁决延期。Java交付保持`.16/930`，不并入origin/develop；进程内测试不代签Demo HTTP整链。手工入口status/安全停止及新进程记录已补，17/17隔离回归与语法通过，整栈受占用端口影响未新签。操作步骤和外部准备见四形态指南，状态以72 N.15–N.16、R-70及1007报告为准。
