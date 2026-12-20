# 可观测平台独立部署

从独立的 `observability/` 目录执行 `pwsh -File deploy/build-obs-bundle.ps1 -StageOnly`。脚本用 Maven 构建后端，并生成根路径与 `/obs/` 两套平台静态包。默认包含 ARM64 Collector 和 Prometheus。离线打包时可用 `-OfflineBinsDirectory` 提供指定版本的发布归档，归档名见脚本。需要交付压缩包时省略 `-StageOnly`。

目标机应具备 Java 17、Nginx、systemd、Bash、curl 和 tar。复制完整 stage 后，可先执行 `bash setup-obs.sh --check` 校验目标机架构、systemd 和制品哈希。安装时执行 `sudo bash setup-obs.sh`。在 `/opt/observability/config/obs.env` 写入初次启动的管理员和摄入凭据，然后执行 `sudo /opt/observability/current/bin/obs-ctl.sh restart` 以及 `verify`。默认采用 SQL 指标查询，设置 `OBS_METRIC_QUERY_SOURCE=prometheus` 可启用 Prometheus。后端与管理端口绑定回环，Collector 的 4317/4318 由目标机网络策略限制至受控发送方。

同机共用 80 端口时，安装平台套件使用 `setup-obs.sh --mode subpath`，银行套件的站点包含平台片段。部署在独立主机时使用默认 standalone。选择端口前检查目标 Nginx 现有站点。使用独立域名或监听端口时，将 `OBS_GATEWAY_URL` 改为实际体检入口。共享 Nginx 由控制器启动和重载，停止平台时仅停止平台单元。每次安装创建独立 release，H2 和 Prometheus 数据保存在 `/opt/observability/data/`。

## Windows 本地启停

在独立平台目录的 `frontend/` 执行 `npm ci`，准备 Collector 与 Prometheus 可执行文件。可通过 `OBS_OTELCOL_EXE`、`OBS_PROMETHEUS_EXE` 指定其路径。首次运行先在平台目录执行以下 PowerShell 7 命令生成本地摄入凭据文件。

```powershell
. ./scripts/Resolve-IngestToken.ps1
Initialize-IngestToken -RepoRoot $PWD.Path -CredentialMode Shared | Out-Null
```

空数据库首次启动需要设置 `OBS_BOOTSTRAP_ADMIN_USERNAME` 与 `OBS_BOOTSTRAP_ADMIN_PASSWORD`。执行 `pwsh -File scripts/start-observability-stack.ps1` 启动平台，执行 `pwsh -File scripts/stop-observability-stack.ps1` 停止。默认运行目录为 `.run/`。使用 `OBS_STACK_LOG_DIR`、`OBS_STACK_DATA_DIR` 可选择测试专用日志和 H2 落点，继续使用同一份平台摄入凭据文件。

## 首次接入与演示模式

独立平台默认没有演示系统。用初始管理员完成改密后，按界面引导向 Collector 发送带 `service.name`、`obs.system.key`、`producer.id` 的首条 Trace。自动发现需 ALL 范围的摄入凭据。配置团队范围后，再用各自的受限凭据上报。登录用户可通过 `/api/v1/auth/me` 核对可读范围。

仅在演示环境设置 `OBS_DEMO_SEED_SYSTEMS=true` 并重启，或使用 demo profile。重复启动不会覆盖已编辑的系统，关闭开关不会清空数据。验证零接入时请指定独立空库，并隔离仍在向同一 Collector 发送数据的客户端。关闭种子后，持有 ALL 权限的采集器仍可按资源属性自动注册系统。已有系统可以在设置中改名，也可在外部 Spring 配置中覆盖。

```yaml
observability:
  systems:
    display-name-overrides:
      customer-service-agent: 客服助手
```

包内 `docs/contracts/` 包含 OpenAPI、OTLP 资源约定、事件 JSON Schema 和兼容矩阵。会话按生产者注册，业务事件必须声明系统和生产者。新客户端可使用已公布的 `app_*` 别名。历史 `mbank_*` 继续有效。未知身份先查隔离和拒绝记录，勿通过开启演示模式绕过身份校验。

## 独立运行与 WP-6

只复制 observability 目录也可在 backend 执行 ./mvnw.cmd clean package，在 frontend 执行 npm ci 和 npm run build。启动脚本默认不带银行。默认后端从 backend/target 复制到运行目录，正式验收可用 -BackendJar 指向已校验的冻结副本。缺包时请重新构建。

同机并行可设 OBS_STACK_PORT_OFFSET、OBS_STACK_LOG_DIR 和 OBS_STACK_DATA_DIR。所有启停命令沿用同一组值。偏移会同时应用于采集器、Prometheus、后端、管理口及前端，运行配置另存，源模板保持不变。不要共用正在运行的 H2 或 PID 账本。网关透传浏览器原始 Host（含非默认端口）。
