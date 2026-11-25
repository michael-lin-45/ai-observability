# Observability ingest

Collector 只走 **OTLP/HTTP JSON**：

- `POST /v1/traces`
- `POST /v1/metrics`
- `POST /v1/logs`

`observability/otel-collector/config.yaml` 的 `otlp_http/json_backend` 已是 `encoding: json`。  
`POST /api/v1/{traces,metrics,logs}` 已返回 HTTP 410，不要再配这条重复入口。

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
