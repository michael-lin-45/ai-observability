# Observability ingest

Collector 向后端转发使用 **OTLP/HTTP JSON**；其接入端保留 gRPC 4317 / HTTP 4318：

- `POST /v1/traces`
- `POST /v1/metrics`
- `POST /v1/logs`

`observability/otel-collector/config.yaml` 的 `otlp_http/json_backend` 已是 `encoding: json`。  
`POST /api/v1/{traces,metrics,logs}` 保留为兼容别名，与标准 `/v1/*` 共用接收、Bearer 认证和来源范围检查。新配置优先使用 `/v1/*`；兼容别名不表示独立的第二条采集链路。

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
