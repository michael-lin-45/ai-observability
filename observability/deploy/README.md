# 可观测平台独立部署

从独立的 `observability/` 目录执行 `pwsh -File deploy/build-obs-bundle.ps1 -StageOnly`。脚本用 Maven 构建后端，并生成根路径与 `/obs/` 两套平台静态包。默认包含 ARM64 Collector 和 Prometheus。离线打包时可用 `-OfflineBinsDirectory` 提供指定版本的发布归档，归档名见脚本。需要交付压缩包时省略 `-StageOnly`。

目标机应具备 Java 17、Nginx、systemd、Bash、curl 和 tar。复制完整 stage 后，可先执行 `bash setup-obs.sh --check` 校验目标机架构、systemd 和制品哈希。安装时执行 `sudo bash setup-obs.sh`。首次安装按下节配置。默认采用 SQL 指标查询，设置 `OBS_METRIC_QUERY_SOURCE=prometheus` 可启用 Prometheus。后端与管理端口绑定回环，Collector 的 4317/4318 由目标机网络策略限制至受控发送方。

同机共用 80 端口时，安装平台套件使用 `setup-obs.sh --mode subpath`，银行套件的站点包含平台片段。部署在独立主机时使用默认 standalone。选择端口前检查目标 Nginx 现有站点。使用独立域名或监听端口时，将 `OBS_GATEWAY_URL` 改为实际体检入口。共享 Nginx 由控制器启动和重载，停止平台时仅停止平台单元。每次安装创建独立 release，H2 和 Prometheus 数据保存在 `/opt/observability/data/`。

## 首次安装的 Demo

Linux 空库用一个管理员登录，用户名默认为 `admin`。部署者设置临时密码，采集令牌自动生成。没有通用登录密码。已有实例升级请跳过初始化，继续使用原库、原配置及改密后的账号。

1. 在目标机安装完套件，启动前执行 `sudo python3 /opt/observability/current/bin/init-demo.py`。这个辅助工具需要 Python 3.8+，只接受交互终端。按提示输入两次临时密码，可用 8 到 64 位英文字母、数字和 `_ . @ % + = ! -`。工具不显示输入或生成的令牌，只写未编辑过的安装模板。检测到现有 H2 库、非空配置或输入不一致时会退出。
2. 执行 `sudo /opt/observability/current/bin/obs-ctl.sh restart`，再运行 `sudo /opt/observability/current/bin/obs-ctl.sh verify`。独立站点打开根路径，同机子路径模式打开 `/obs/`。
3. 用 `admin` 和临时密码首次登录，按页面提示改密。退出后用新密码登录复核。用 `sudoedit /opt/observability/config/obs.env` 清空两个 `OBS_BOOTSTRAP_ADMIN_*` 字段，保留 `OBS_INGEST_TOKEN`。已有用户时修改初始化字段不会重置账号。
4. 需要银行上报时，通过受控方式把同一采集令牌填入银行的 `bank-demo.env`。两端值不一致会导致采集鉴权失败。发送一笔测试请求，在可观测 UI 核对对应系统和时间的会话或 Trace。不要向银行端提供管理员密码。

**手工配置。** 不用辅助工具时，首次启动前用 `sudoedit /opt/observability/config/obs.env` 填写下表。保留文件原属主与组，权限为 `0640`。此文件由 Bash 和 systemd 读取，使用单引号包住含特殊字符的值，避免嵌入单引号或换行。JVM 参数列表内的空格必须置于整组单引号中。环境文件留在目标机，不放回发布包或 Git。

| 字段 | 用途 |
|---|---|
| `OBS_BOOTSTRAP_ADMIN_USERNAME`、`OBS_BOOTSTRAP_ADMIN_PASSWORD` | 空库首次创建管理员。可自行指定用户名。后端接受 8 到 128 个字符的密码，不得与用户名相同。辅助工具使用上面较窄的字符集，方便配置文件兼容。 |
| `OBS_INGEST_TOKEN` | 平台启动和采集鉴权必需。手工配置请用密码管理器生成至少 32 个字符的独立随机值，避免每次启动重新生成。 |
| `OBS_ACTUATOR_USERNAME`、`OBS_ACTUATOR_PASSWORD` | 只有访问受保护的管理端点时才需另配。普通页面登录、总体健康检查和就绪检查不用这组凭据。 |

专用回放脚本的 `OBS_E2E_ADMIN_PASSWORD` 只供对应测试登录。Shared RAG 服务凭据、银行模型密钥和 UI 密码用途各自独立。历史文档中的示例值不用于部署。

## Windows 本地启停

在独立平台目录的 `frontend/` 执行 `npm ci`，准备 Collector 与 Prometheus 可执行文件。可通过 `OBS_OTELCOL_EXE`、`OBS_PROMETHEUS_EXE` 指定其路径。首次运行先在平台目录执行以下 PowerShell 7 命令生成本地摄入凭据文件。

```powershell
. ./scripts/Resolve-IngestToken.ps1
Initialize-IngestToken -RepoRoot $PWD.Path -CredentialMode Shared | Out-Null
```

空库在同一 PowerShell 7 窗口执行下列命令。口令由启动子进程继承，脚本结束后从当前终端清除。首次登录并改密后，后续启动直接执行 `pwsh -File scripts/start-observability-stack.ps1`。

```powershell
$env:OBS_BOOTSTRAP_ADMIN_USERNAME = 'admin'
try {
    $env:OBS_BOOTSTRAP_ADMIN_PASSWORD = Read-Host '初始密码' -MaskInput
    pwsh -File scripts/start-observability-stack.ps1
} finally {
    Remove-Item Env:OBS_BOOTSTRAP_ADMIN_PASSWORD, Env:OBS_BOOTSTRAP_ADMIN_USERNAME -ErrorAction SilentlyContinue
}
```

执行 `pwsh -File scripts/stop-observability-stack.ps1` 停止。默认运行目录为 `.run/`。使用 `OBS_STACK_LOG_DIR`、`OBS_STACK_DATA_DIR` 可选择测试专用日志和 H2 落点，继续使用同一份平台摄入凭据文件。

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

## 后端内存设置

Linux 的 obs-backend.service 读取 /opt/observability/config/obs.env，再执行当前 release 中的 bin/run-obs-backend.sh。未配置时保持 -Xms256m -Xmx768m。需要调大时只改服务器的环境文件，先核算可用内存和服务的 cgroup 限额，给堆外内存及其他进程留出余量。例如为有足够可用内存的演示服务器设置如下参数。

    OBS_JVM_OPTS='-Xms1g -Xmx2g -XX:+UseG1GC'

允许且必须有一个 -Xmx，可选 -Xms，单位为 m 或 g。可选垃圾收集器有 G1、Parallel、Serial、Z。脚本将空格分隔的参数作为独立参数传给 Java。保存后在维护时间执行 sudo systemctl restart obs-backend，再检查 systemctl status obs-backend 及管理端口健康状态。需要恢复时注释该行并重启。升级不会替换已有的 obs.env。

本机开发入口 scripts/dev/start-all.ps1、start-all.sh 和 test/card_a/stack.py 不读取这个服务器选项。不要把服务器堆配置写进全局 JAVA_TOOL_OPTIONS、JDK_JAVA_OPTIONS 或开发机的 Maven 设置。
