# Observability ingest

Collector 向后端转发使用 **OTLP/HTTP JSON**；其接入端保留 gRPC 4317 / HTTP 4318：

- `POST /v1/traces`
- `POST /v1/metrics`
- `POST /v1/logs`

`observability/otel-collector/config.yaml` 的 `otlp_http/json_backend` 已是 `encoding: json`。  
`POST /api/v1/{traces,metrics,logs}` 保留为兼容别名，与标准 `/v1/*` 共用接收、Bearer 认证和来源范围检查。新配置优先使用 `/v1/*`；兼容别名不表示独立的第二条采集链路。

## 本机平台接入与联调

从工作树根目录查看本机访问索引 `observability/backend/data/local-platform-access.md`。它由实例启动或交接方维护，记录实际端口、用途、启动回执和凭据引用路径。文件受 Git 忽略，只记录引用位置。若索引缺失或与当前实例不符，按实际后端地址找该次启动回执，并由启动方更新索引。

| 用途 | 标准本机地址或配置 | 联调时核对 |
| --- | --- | --- |
| 人员登录、查 Trace、会话和指标 | 页面 `http://127.0.0.1:8765`，平台 API `http://127.0.0.1:9090` | 登录引用中的 `baseUrl` 对应后端 API。会话、角色和系统授权归该实例。 |
| 后端健康 | `GET /health`，管理端口默认 `9092` | 健康成功只证明进程响应。登录和采集分别用本轮原件验证。 |
| 服务写入观测数据 | 标准 Collector gRPC `127.0.0.1:4317`。会话 outbox 走后端 `POST /api/v1/sessions/events` | 采集路径按启动配置核对。接收端和发射端注入与该实例匹配的令牌。 |

共享实例和隔离实例各用自己的数据库、回环端口和凭据。Jiuwen Java 联调的系统键为 `mobile-bank-jiuwen-java`，Workflow 生产者为 `mobile-bank-jiuwen-java-workflow`。验收查询核对目标实例、系统、生产者和本轮会话或 Trace。切换实例时由启动方交接页面、API、OTLP 地址与两个凭据引用。

## 云端 Spring AI Demo 参考环境

云端仅有少量测试数据，没有持续业务流量。近窗无样本或数据陈旧是正常空闲状态。要核新数据，先在 云端手机银行（http://legacy-demo-b.invalid/，使用实际部署地址） 跑一笔会产生目标指标的预置业务，记录完成时间，再到 云端指标全景（http://legacy-demo-b.invalid/obs/catalog，使用实际部署地址） 选 Spring AI 系统 `mbank-demo` 和包含该时间的窗口，刷新检查数据来源及更新时间。

云端部署验收时记录 Collector 批处理 5 秒、Prometheus 每 15 秒抓取。仓库默认抓取和规则评估周期均为 15 秒。指标全景的查询步长是 5 分钟，查询上界也对齐到 5 分钟边界。实际检查可在业务完成后等 30–60 秒刷新一次，页面仍显示旧桶时跨下一个查询边界再核。云端现役抓取周期以实际运行配置为准。 [云端部署验收记录](../../docs/tests/observability/云端部署验收测试报告-20260914.md) · [Prometheus 配置](../prometheus/prometheus.yml) · [页面查询实现](../frontend/src/pages/metric-monitor/metricMonitorModel.js)

## 采集认证
OTLP 和 `POST /api/v1/sessions/events` 使用平台配置的 `OBS_INGEST_TOKEN` 验证 Bearer 令牌。该配置默认空值。如何为本机平台生成和复用令牌，见[仓库启动说明](../../README.md#3-接入令牌启动前必须有)。下节的账号用于页面和查询 API 登录。

### 业务来源范围与首次登记

业务采集范围默认 `OBS_INGEST_SYSTEMS=ALL`，未设置或空值也按 ALL 处理，覆盖所有框架和系统。首次收到完整合法的 OTLP resource `system_key`、`producer.id`、`service.name` 时，平台在现有 `obs_system` / `obs_system_producer` 表中自动登记；重投不重复，已有管理员映射和属性保持原值。系统标识支持点、下划线和横杠，系统与 producer 各受现有主键列 64 字符限制。身份缺失留在通用 UNKNOWN 来源，冲突明确记录，不能归到手机银行。自动发现不授予平台用户权限，也不为未发出的业务指标造值。

新业务在发射端配置以下 OTLP resource 字符串属性后即可首次发送；这里是字段示例，不是接入令牌：

```text
system_key=orders_api
producer.id=inventory.api_worker
service.name=inventory.api
```

服务名沿现有 Trace/Log 存储列限制为 64 字符。其他框架的合法普通 OTLP 字段直接保留；尚不能识别的框架版本标记为未转换，已识别协议的字段冲突、非法数值和银行专属身份仍按原规则检查。

需要显式收窄某个接收实例时，设置逗号分隔的系统列表，例如 `OBS_INGEST_SYSTEMS=mbank-demo,orders_api`；该模式只接受名单内已登记来源。`NONE` 关闭此令牌的系统采集范围，Bearer 令牌认证仍单独生效。标准启动脚本显式传递该配置，默认 ALL；范围变化要按实际运行进程重启后核实。

Shared-RAG 是共享产品推荐和知识查询的凭据。Jiuwen 通过 `WORKFLOW_BANK_SHARED_RAG_URL`、`WORKFLOW_BANK_SHARED_RAG_TOKEN` 连接已配对的共享服务，从本机访问索引查实际地址和引用。模型与 Embedding 配置另沿本地 profile。缺引用时报告目标实例、变量名和实际错误，交 A1 统一补入口。

## 登录账号存放和取用

运行库的 H2 `auth_user` 保存账号与 `password_hash`，`auth_user_role` 保存角色关联，`obs_user_system_scope` 保存系统范围。可登录的口令从同一实例交接的本机引用读取。账号预置脚本写入 `<CredentialDirectory>/<username>.json`，包含 `baseUrl`、`username` 和 `password`。现役实例和早期独立启动器可能用其他引用文件名，查本机访问索引即可。

页面打开实例对应的 UI 地址，用引用里的账号和口令登录。脚本可在当前进程读取 JSON 并交给正常登录接口。首次登录提示改密时，完成改密，用新口令重新登录，并由凭据持有方更新本机引用。查询前用 `/api/v1/auth/me` 核角色和目标系统范围。没有预置明文口令，也无需从数据库取口令。已有实例先核对交接引用，再由启动方处理缺失或失效的账号。

定位错误时先看路径。页面或查询 API 的 `401` 查登录会话及实例，采集 POST 的 `401` 查 Bearer 令牌。查询出现 `403` 或对象详情 `404` 时，先核账号角色、系统可见范围及本轮对象 ID。凭据值只在本机受控进程内读取。

## 本机 Demo 账号预置
使用 [initialize-demo-accounts.ps1](../scripts/initialize-demo-accounts.ps1)。空库模式启动指定后端 JAR，由应用执行 `schema.sql`、初始化内置角色和首个管理员。脚本通过平台接口创建其余账号、完成首次改密，并以独立会话重新登录核对角色。

| 账号 | 角色 | 用途 |
| --- | --- | --- |
| `demo-obs-admin` | `SUPER_ADMIN` | 共享联调，读取当前实例已登记的全部系统 |
| `demo-obs-operator` | `OPERATOR` | 以维护角色登录，系统读取范围按授权 |
| `demo-obs-reader` | `VIEWER` | 登录后浏览，系统读取范围按授权 |

在 Windows PowerShell 7.4 或以上，从工作树根目录运行。下例的 JAR 路径换成本次实际构建产物；运行和凭据目录用本机新路径。

```powershell
./observability/scripts/initialize-demo-accounts.ps1 -BaseUrl http://127.0.0.1:19190 -ManagementPort 19192 -BackendJar E:/path/to/observability-backend.jar -RunDirectory E:/worktree/obs-demo/run-01 -CredentialDirectory E:/worktree/obs-demo/credentials-01 -SystemKey mbank-demo
```

已有回环平台使用下列方式。管理员引用为本机 ACL 保护的 JSON 文件，包含 `baseUrl`、`username` 和已完成首改的 `password`。后续重复执行复用同一个凭据目录，已有账号和授权会读回核对；如需给维护和浏览账号补授其他已登记系统，传入实际的 `-SystemKey` 列表。账号口令保存在指定目录，脚本只输出账号名、角色、系统范围、凭据路径及新启动的 PID。

```powershell
./observability/scripts/initialize-demo-accounts.ps1 -BaseUrl http://127.0.0.1:19190 -AdminReference E:/worktree/obs-demo/credentials-01/demo-obs-admin.json -CredentialDirectory E:/worktree/obs-demo/credentials-01 -SystemKey mbank-demo
```
