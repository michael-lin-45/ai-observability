# Windows 本机部署与使用

本指南适用于仓库当前的 Windows 本机联调入口。以下命令在仓库根目录的 PowerShell 7 中执行。已有平台的使用者先查 [本机平台接入与联调](../../observability/backend/README.md#本机平台接入与联调)，使用该实例交接的端口、登录凭据引用和接入令牌引用。首次部署按下列步骤准备。

## 1. 环境和二进制

- 安装 JDK 17、PowerShell 7（账号预置及 Workflow Bank 手工入口要求 7.4+）、与前端锁文件兼容的 Node.js（如 22.12+ 的 22.x）及 npm。使用仓库的 `mvnw.cmd`，首次构建需要下载 Maven 和依赖。
- 准备可运行的 Python 3，银行业务工具会从 Java 调用 Python 脚本。启动本机 Redis（默认 `127.0.0.1:6379`）。标准脚本不启动 Redis，平台默认使用 Redis DB 6 做指标热缓存。
- 按下表放置二进制。Collector 和 Prometheus 可用环境变量指定可执行文件，也可由链接工作树复用 Git 主检出目录的默认位置。Java Agent 使用当前工作树中的固定路径。

| 用途 | 默认位置及来源 |
| --- | --- |
| Collector | `observability/otelcol-contrib.exe`。解包 Windows 对应架构的 [Collector Contrib 0.156.0](https://github.com/open-telemetry/opentelemetry-collector-releases/releases/tag/v0.156.0)。可用 `OBS_OTELCOL_EXE` 覆盖。 |
| Prometheus | 完整解压 [Prometheus 3.14.0](https://github.com/prometheus/prometheus/releases/tag/v3.14.0) 的 `prometheus-3.14.0.windows-386.zip` 到 `observability/`。脚本默认从该发行目录找 `prometheus.exe`，保留同目录的 `promtool.exe`。其他安装位置或架构可用 `OBS_PROMETHEUS_EXE` 指定实际程序。 |
| Spring AI 银行自动插桩 | `observability/opentelemetry-javaagent.jar`。使用 [OpenTelemetry Java Agent 2.x](https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases)。标准栈给银行 JVM 传入 `-javaagent`，并向 Collector 的 HTTP 端口 `4318` 导出 Trace 和日志。 |

Prometheus 加载仓库的 [prometheus.yml](../../observability/prometheus/prometheus.yml) 及相邻的规则文件。默认每 15 秒抓取 Collector 的 `127.0.0.1:9464`，时序库由 Prometheus 在 `observability/data/` 下创建。H2 的 `metric_fact` 存放 Demo 的权威指标事实，平台通过 `MetricQueryPort` 查询，Redis 只做热缓存。

安装观测前端依赖。运行 Spring AI 银行时，同时把仓内的记忆模块安装到当前 Maven 本地仓：

```powershell
npm ci --prefix observability/frontend
.\mvnw.cmd -f mobile-bank-memory-starter/pom.xml '-DskipTests' install
```

## 2. H2、账号和接入令牌

### H2 观测数据库

标准栈使用 `observability/backend/data/observability.mv.db`。首次启动时，H2 在该目录创建文件，观测后端的 `SchemaInitializer` 执行 [schema.sql](../../observability/backend/src/main/resources/schema.sql)。应用内嵌 H2 驱动，空库可直接启动预置。连接使用 H2 文件模式和 MySQL 兼容模式。标准脚本固定当前工作树的绝对库路径，并启用 `AUTO_SERVER`。直接启动后端时，相对数据库路径以进程的工作目录为准。

复用已有实例时沿用它的实际库路径和账号。部署独立实例时给它独立的数据库路径、凭据和端口，避免两个实例写入同一份 H2。需要备份或迁移历史数据时，在数据库停止写入后复制已关闭的库，或使用受控的一致性备份。

银行业务侧另用 SQLite。Spring AI 的会话记忆文件 `data/memory-20260827.db` 会自动创建。银行演示账户和业务数据默认可从仓内的 `scripts/wealth/db/customer_risk.db` 取用，需要隔离写入时使用该演示库的副本，并通过 `WORKFLOW_BANK_ACCOUNT_DB` 显式指定。仓内 `init_db.py` 会重建其目标库，日常启动无需运行。银行演示客户由 `BANKING_CUSTOMER_ID` 等应用配置决定。

### 观测平台登录账号

全新 H2 的用户表为空时，在启动后端的窗口设置首个管理员，用户名最多 64 个字符，使用小写字母、数字或 `._@-`。密码长度 12–128，且与用户名不同。下面的命令在输入时遮蔽口令：

```powershell
$env:OBS_BOOTSTRAP_ADMIN_USERNAME = 'admin'
Set-Item Env:OBS_BOOTSTRAP_ADMIN_PASSWORD (Read-Host '输入本机初始管理员密码' -MaskInput)
```

启动后在观测页面完成首次改密，再用新密码登录。已有用户的 H2 继续使用原账号。完成首启后可从启动窗口清理这两个环境变量。需要演示管理员、维护者和浏览者时，使用 [Demo 账号预置脚本及示例](../../observability/backend/README.md#本机-demo-账号预置)。脚本支持指定后端 JAR 在空库预置，也支持用已有实例管理员为已登记系统创建和授权账号。角色及系统范围可用登录后的 `GET /api/v1/auth/me` 核对。

### 接入令牌

给本机首次启动的标准平台生成令牌：

```powershell
pwsh -NoProfile -File scripts/observability/initialize-ingest-token.ps1 -BackendUri http://127.0.0.1:9090
```

脚本在目标端口空闲时创建或复用 `observability/backend/data/obs-ingest-token.txt`；标准栈启动器读取这个文件。已有平台从实例交接中取用原令牌，通常在本机 `observability/backend/data/local-platform-access.md` 查引用。新开隔离联调时可以为该轮单独生成令牌：

```powershell
pwsh -NoProfile -File scripts/observability/initialize-ingest-token.ps1 -CredentialMode Owned -OwnedRunRoot tmp/test/local-observability-01
```

隔离令牌在运行目录的 `credentials/ingest-token.txt`，由该轮启动器读取。平台接收端和转发到该平台的 Collector 使用同值的 `OBS_INGEST_TOKEN`。Jiuwen Workflow 的会话 outbox 使用同值的 `WORKFLOW_BANK_INGEST_TOKEN`，直接向平台发送 OTLP 的银行进程使用 `OBS_INGEST_TOKEN`。平台登录、业务采集、模型与 Embedding、共享 RAG 各有独立凭据。凭据保存在仅授权账号可读的目录，交接文件只记录路径与目标实例。

默认采集范围是 `OBS_INGEST_SYSTEMS=ALL`。填有合法 `system_key`、`producer.id` 和 `service.name` 的新 OTLP 来源可以自动登记。人员仍按角色及系统范围授权。仅接收指定已登记系统的实例可配置显式名单。详见 [业务来源范围与首次登记](../../observability/backend/README.md#业务来源范围与首次登记)。

## 3. Spring AI 银行配置

仅在启动 Spring AI 银行时准备此节。首次配置时复制模板：

```powershell
Copy-Item config/application-local.example.yml config/application-local.yml
```

在 `config/application-local.yml` 填写各模型槽的 `api-key`，按实际提供商填写 `base-url` 和 `model`。聊天槽的 `base-url` 不带尾部 `/v1`，客户端会拼接接口路径。模型槽的默认值与环境变量见 [application.yml](../../../service-app-demo/demo/mobile-bank-spring-ai/src/main/resources/application.yml)（原路径 <code>src/main/resources/application.yml</code>）。运行理财 RAG 时，根据实际部署检查 Embedding 的地址、模型及凭据（`RAG_EMBEDDING_BASE_URL`、`RAG_EMBEDDING_MODEL`、`RAG_EMBEDDING_API_KEY`）。本地配置受 Git 忽略。应用从进程工作目录导入它，因此手工运行银行 JAR 也要从仓库根启动。

## 4. 启动和使用

第一次启动 Spring AI 联调栈时，在设置好首启环境变量的窗口执行：

```powershell
pwsh -File observability/scripts/start-observability-stack.ps1
```

默认 `prom` 模式启动观测后端、Collector、Prometheus、Spring AI 银行后端和观测前端。已有采集环境、只需 SQL 指标查询时可在启动命令加 `-Profile sql`，此模式跳过 Prometheus，仍可使用 Collector。需要只启动观测平台时使用：

```powershell
pwsh -Command '& ./observability/scripts/start-observability-stack.ps1 -StartAgent:$false'
```

启动已有栈的单个组件时可选 `-Component backend`、`collector`、`prometheus`、`agent` 或 `frontend`。只启动后端以外的组件时，脚本要求目标后端已运行，并通过本启动器的进程身份及采集凭据校验。停止和重启使用同目录 [stop](../../observability/scripts/stop-observability-stack.ps1) 和 [restart](../../observability/scripts/restart-observability-stack.ps1)。`restart` 会停止并重新拉起标准全栈，包含 Spring AI 银行后端。启动日志在 `output/audit/observability/stack-logs/`。

在仓内 [demo/mobile-bank-ui](../../demo/mobile-bank-ui/README.md) 目录执行 `npm ci` 和 `npm run dev`。银行 API 默认由 Vite 转发至 `127.0.0.1:8080`。切换银行运行时用 `VITE_BACKEND_HOST`、`VITE_BACKEND_PORT` 和 `VITE_API_PATH`，并重新启动 Vite。可用 `VITE_OBS_TARGET` 指定页面采集的观测后端。

| 入口 | 默认地址 |
| --- | --- |
| 手机银行前端 | <http://127.0.0.1:5173/> |
| Spring AI 银行 API | `POST http://127.0.0.1:8080/api/bank/chat?sessionId=...` |
| Spring AI 银行健康 | <http://127.0.0.1:8080/actuator/health> |
| 观测前端 | <http://127.0.0.1:8765/> |
| 观测 API / 管理健康 | <http://127.0.0.1:9090/> / <http://127.0.0.1:9092/actuator/health> |
| Collector OTLP / 健康 | `4317`（gRPC）、`4318`（HTTP）/ <http://127.0.0.1:13133/health> |
| Prometheus 就绪 / 抓取目标 | <http://127.0.0.1:9091/-/ready> / <http://127.0.0.1:9091/targets> |

联调时先确认所选组件就绪，再在手机银行发起一次余额查询。在观测页面登录，选择实际系统（Spring AI 默认 `mbank-demo`），按请求时间和会话查本轮 Trace、会话或该请求实际发出的指标。Prometheus 模式还要确认 Collector 抓取目标为 UP。采集 POST 返回 `401` 时核对目标实例和令牌，页面或查询返回 `401` 时核对登录会话，遇到 `403` 时核对采集名单或账号的系统授权。健康检查成功与采集链路验证是两项检查。

## 构建部署制品

本机联调使用开发启动器。部署到独立主机时，可从当前源码构建两个后端 JAR 和观测前端静态文件。下例沿用仓库云端 Demo 的 `/obs/` 挂载路径。在已安装前端依赖和记忆模块后，从仓库根目录执行：

```powershell
$localBuildDir = Join-Path $PWD 'tmp/local-observability/build'
.\mvnw.cmd "-Dobservability.build.dir=$localBuildDir/bank" '-DskipTests' clean package
.\mvnw.cmd -f observability/backend/pom.xml "-Dobservability.build.dir=$localBuildDir/platform" '-DskipTests' clean package
$env:VITE_BASE = '/obs/'
npm run build --prefix observability/frontend
Remove-Item Env:VITE_BASE
```

银行和观测后端的 JAR 分别生成于 `tmp/local-observability/build/bank/` 和 `tmp/local-observability/build/platform/`。观测页面制品位于 `observability/frontend/dist/`，手机银行页面由独立 UI 仓的 `npm run build` 生成。部署时为两个后端指定各自的工作目录、配置及数据路径，分别管理进程。仓库的 nginx Demo 配置公开银行页面 `/` 和观测页面 `/obs/`，将 `/api/bank/` 转发到银行后端，将 `/api/v1/` 转发到观测后端。配置入口与其引用的片段一并使用，按目标主机调整地址、证书与访问控制。 [nginx 配置](../../scripts/deploy/nginx/) · [观测部署剖面](../specs/observability/design/04-配置与部署剖面.md)

银行页面制品可用 `python scripts/deploy/deploy-ui.py --plan-only` 在本地列出文件和哈希，`--dist` 可指定实际制品目录。该脚本的 `--dry-run` 会上传并校验远端临时目录。

## Jiuwen Java 路径

标准联调脚本只启动 Spring AI 银行。新环境要运行 Jiuwen Java，先按 [WP-7 源码构建说明](../../demo/mobile-bank-jiuwen-java/adapter/owned-sdk/wp7/README.md) 构建 Workflow Bank，再看 [载体接入指南](../../demo/mobile-bank-jiuwen-java/README.md)，按要运行的场景准备对应制品、模型配置、账户数据、接入和共享 RAG 凭据。Workflow Bank 的平台系统键为 `mobile-bank-jiuwen-java`，生产者为 `mobile-bank-jiuwen-java-workflow`。

已有 1119 本机制品、受控输入和归档的环境，可先执行 Workflow Bank 的只读预检：

```powershell
pwsh -File scripts/observability/restart-jiuwen-manual-stack.ps1 -WorkflowBank -Action preflight
```

预检通过后，使用同一入口的 `-Action start` 启动。该手工入口绑定 1119 本机路径和已验制品，运行时复制自己的观测 H2 和账户库，并占用标准平台的部分端口。使用同一组端口前，先确认当前运行实例及其所有者。
