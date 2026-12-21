# Linux 与 macOS 部署与使用

本指南从源码启动 Spring AI 手机银行和可观测平台。以下命令使用 Bash，在仓库根目录运行，除非步骤另有说明。macOS 默认使用 zsh 时，先进入 Bash。每个服务可以在独立终端前台运行，便于查看日志和独立停止。

## 1. 系统依赖

需要 JDK 17、Node.js 22.12+（22.x）和 npm、Python 3、Redis、OpenSSL、curl 及 tar。首次构建需要访问 Maven 和 npm 依赖源。

### Linux

Debian 或 Ubuntu 示例。Node.js 从 [Node.js 官方下载页](https://nodejs.org/en/download) 选 22.x，安装后确认版本：

```bash
sudo apt update
sudo apt install openjdk-17-jdk python3 redis-server openssl curl ca-certificates tar
node --version
npm --version
java -version
python3 --version
redis-cli -h 127.0.0.1 -p 6379 ping
```

Redis 若尚未运行，systemd 主机可执行 `sudo systemctl start redis-server`。其他环境可以在独立终端运行 `redis-server --bind 127.0.0.1 --port 6379`。使用本机现有实例时，以 `redis-cli ping` 返回 `PONG` 为准。

### macOS

适用于 Apple Silicon 和 Intel。用 [Homebrew](https://brew.sh/) 安装软件，在要运行构建和服务的 shell 中使用这些 PATH 设置：

```bash
brew install openjdk@17 node@22 python redis
export JAVA_HOME="$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home"
export PATH="$JAVA_HOME/bin:$(brew --prefix node@22)/bin:$PATH"
java -version
node --version
npm --version
python3 --version
brew services start redis
redis-cli -h 127.0.0.1 -p 6379 ping
```

Homebrew 的 Redis 也可以在前台运行。已有可用实例时直接复用。 [Homebrew JDK](https://formulae.brew.sh/formula/openjdk@17) · [Homebrew Node.js](https://formulae.brew.sh/formula/node@22) · [Redis for macOS](https://redis.io/docs/latest/operate/oss_and_stack/install/install-redis/install-redis-on-mac-os/)

### Collector、Prometheus 和 Java Agent

用 `uname -m` 选择发行包架构。Linux 的 `x86_64` 对应 `linux-amd64`，`aarch64` 对应 `linux-arm64`。Intel Mac 选 `darwin-amd64`，Apple Silicon 选 `darwin-arm64`。Collector 的包名以相同的 OS 和架构标识、用下划线分隔。

| 组件 | 解包后的放置位置 |
| --- | --- |
| [Collector Contrib 0.156.0](https://github.com/open-telemetry/opentelemetry-collector-releases/releases/tag/v0.156.0) | 把对应 `otelcol-contrib` 放到 `tmp/local-observability/bin/otelcol-contrib`。 |
| [Prometheus 3.14.0](https://github.com/prometheus/prometheus/releases/tag/v3.14.0) | 完整解压对应发行包到 `tmp/local-observability/prometheus/`，使该目录直接包含 `prometheus` 和 `promtool`。 |
| [OpenTelemetry Java Agent 2.x](https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases) | 把 `opentelemetry-javaagent.jar` 放到 `tmp/local-observability/bin/`。 |

`tmp/local-observability/` 是本机运行目录。Prometheus 使用仓库的 [prometheus.yml](../../observability/prometheus/prometheus.yml) 及其相邻规则，抓取 Collector 的 `127.0.0.1:9464`。Redis 默认 DB 6 作为平台热缓存，Demo 的指标事实保存在 H2 的 `metric_fact`。

## 2. 构建与数据预处理

```bash
sh ./mvnw -f mobile-bank-memory-starter/pom.xml -DskipTests install
sh ./mvnw "-Dobservability.build.dir=$PWD/tmp/local-observability/build/bank" -DskipTests clean package
sh ./mvnw -f observability/backend/pom.xml "-Dobservability.build.dir=$PWD/tmp/local-observability/build/platform" -DskipTests clean package
npm ci --prefix observability/frontend
```

只运行可观测平台时，执行后两条即可。通过 `sh` 调用 Maven Wrapper，兼容当前仓库的文件权限。构建命令指定各 JAR 的输出目录，下面的启动命令使用对应制品。

首次运行银行时，复制 [模型配置模板](../../../service-app-demo/demo/mobile-bank-spring-ai/config/application-local.example.yml)（原路径 <code>config/application-local.example.yml</code>） 为 `config/application-local.yml`，填实际的模型地址和密钥。理财检索还需要匹配的 Embedding 配置。银行以仓库根为工作目录，会初始化自己的 SQLite 会话库。账户查询可使用仓库中的演示账户库 [customer_risk.db](../../scripts/wealth/db/customer_risk.db)。需要隔离修改时，先复制演示库，再将 `WORKFLOW_BANK_ACCOUNT_DB` 设置为副本的绝对路径。

观测后端在首次启动时创建 `observability/backend/data/observability.mv.db` 并执行 [schema.sql](../../observability/backend/src/main/resources/schema.sql)。复用已有实例时，沿用对应的库、登录账号和接入令牌。迁移历史库时使用已关闭的数据文件或一致性备份。每个独立实例需要自己的库、端口和凭据。

首次建立本机实例时，在仓库根创建采集令牌。此命令会保留已有文件：

```bash
(
  umask 077
  mkdir -p observability/backend/data tmp/local-observability &&
  token_file=observability/backend/data/obs-ingest-token.txt &&
  if [ ! -e "$token_file" ]; then
    set -C
    random_hex=$(openssl rand -hex 32) && printf '%s' "$random_hex" > "$token_file"
  fi
)
```

标准路径下的令牌供平台接收端和 Collector 共用。已有实例应读取它实际使用的文件引用。账号用于页面和查询，采集令牌用于服务上报。 [接入认证](../../observability/backend/README.md#采集认证)

## 3. 独立启动各组件

### 观测后端

在后端终端加载令牌和数据库路径。只有目标库没有用户时，才执行下面第二组命令设置首个管理员：

```bash
printf -v OBS_INGEST_TOKEN '%s' "$(cat observability/backend/data/obs-ingest-token.txt)"
export OBS_INGEST_TOKEN
export SPRING_DATASOURCE_URL="jdbc:h2:file:$PWD/observability/backend/data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE"
```

```bash
export OBS_BOOTSTRAP_ADMIN_USERNAME=admin
read -r -s -p '初始管理员密码（12–128 字符）: ' OBS_BOOTSTRAP_ADMIN_PASSWORD
printf '\n'
export OBS_BOOTSTRAP_ADMIN_PASSWORD
```

随后启动后端。密码应与账号名不同。首次登录完成改密后，用新密码登录，再为演示维护者或浏览者创建账号并授予目标系统权限。

```bash
OBS_METRIC_QUERY_SOURCE=prometheus \
OBS_PROMETHEUS_URL=http://127.0.0.1:9091 \
java -jar tmp/local-observability/build/platform/observability-backend-0.1.0-SNAPSHOT.jar
```

仅做 SQL 指标查询时，将 `OBS_METRIC_QUERY_SOURCE` 改为 `sql`，可跳过 Prometheus。Collector 仍负责 Trace、日志和指标入库。后端默认监听本机 `9090`，管理端口 `9092`。

### Collector

生成回环监听的本地配置副本，保持仓库配置和转发规则原样。在 Collector 终端执行：

```bash
printf -v OBS_INGEST_TOKEN '%s' "$(cat observability/backend/data/obs-ingest-token.txt)"
export OBS_INGEST_TOKEN
sed 's/endpoint: 0\.0\.0\.0:/endpoint: 127.0.0.1:/' \
  observability/otel-collector/config-demo.yaml > tmp/local-observability/collector.yaml

tmp/local-observability/bin/otelcol-contrib validate --config=tmp/local-observability/collector.yaml &&
tmp/local-observability/bin/otelcol-contrib --config=tmp/local-observability/collector.yaml
```

### Prometheus

```bash
tmp/local-observability/prometheus/promtool check config observability/prometheus/prometheus.yml &&
tmp/local-observability/prometheus/prometheus \
  --config.file=observability/prometheus/prometheus.yml \
  --web.listen-address=127.0.0.1:9091 \
  --storage.tsdb.path=tmp/local-observability/prometheus-data
```

### Spring AI 手机银行

在仓库根启动，业务 API 监听本机 `8080`。Java Agent 负责 Trace 和日志，银行的 Micrometer OTLP registry 负责指标：

```bash
printf -v OBS_INGEST_TOKEN '%s' "$(cat observability/backend/data/obs-ingest-token.txt)"
export OBS_INGEST_TOKEN

SPRING_PROFILES_ACTIVE=dev \
MANAGEMENT_OTLP_METRICS_EXPORT_ENABLED=true \
MANAGEMENT_OTLP_METRICS_EXPORT_URL=http://127.0.0.1:4318/v1/metrics \
java -javaagent:tmp/local-observability/bin/opentelemetry-javaagent.jar \
  -Dotel.service.name=mobile-ai-bank-agent \
  -Dotel.resource.attributes=system_key=mbank-demo,producer.id=mobile-ai-bank-agent \
  -Dotel.exporter.otlp.protocol=http/protobuf \
  -Dotel.exporter.otlp.endpoint=http://127.0.0.1:4318 \
  -Dotel.metrics.exporter=none -Dotel.logs.exporter=otlp \
  -Dotel.instrumentation.runtime-telemetry.enabled=false \
  -jar tmp/local-observability/build/bank/mobile-ai-demo-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=8080
```

### 前端

在本仓启动观测前端：

```bash
VITE_BASE=/ npm run dev --prefix observability/frontend
```

切换至仓内 [demo/mobile-bank-ui](../../demo/mobile-bank-ui/README.md) 目录后运行以下命令。

```bash
npm ci
VITE_BACKEND_HOST=127.0.0.1 VITE_BACKEND_PORT=8080 \
VITE_OBS_TARGET=http://127.0.0.1:9090 npm run dev -- --host 127.0.0.1
```

## 4. 验证、停止与长期运行

```bash
curl -fsS http://127.0.0.1:9092/actuator/health
curl -fsS http://127.0.0.1:13133/health
curl -fsS http://127.0.0.1:9091/-/ready
curl -fsS http://127.0.0.1:8080/actuator/health
```

跳过了哪个组件，就跳过对应探活。在 [手机银行](http://127.0.0.1:5173/) 发起余额查询，在 [观测页面](http://127.0.0.1:8765/) 按 `mbank-demo` 和请求时间检查本轮 Trace 或实际发出的指标。Prometheus 模式还应在 [抓取目标](http://127.0.0.1:9091/targets) 确认 Collector 为 UP。

前台运行时，在各自终端按 Ctrl+C 停止。需要长期运行时，Linux 可用 systemd、macOS 可用 launchd 管理各进程及其工作目录。前端用 `npm run build` 生成静态制品，观测页面挂载在 `/obs/` 时以 `VITE_BASE=/obs/ npm run build --prefix observability/frontend` 构建。Linux 云端 Demo 的静态目录和 API 转发可参考 [nginx 示例](../../scripts/deploy/nginx/)。

## Jiuwen Java 部署范围

如已有可运行的 Jiuwen Java 制品，可接入本指南启动的观测平台。按 [Jiuwen 载体指南](../../demo/mobile-bank-jiuwen-java/README.md) 准备对应运行时、模型和账户库，将 OTLP 指向本机 Collector，会话 outbox 指向平台 API，并使用同一目标实例的采集令牌。切换手机前端时，将 `VITE_BACKEND_PORT` 改为实际网关端口。

仓库的 1119 Workflow Bank 一键入口采用 PowerShell 脚本，绑定 Windows 本机已验制品、账户库和路径。Linux 与 macOS 的步骤覆盖共享观测平台和 Spring AI 银行，Jiuwen 进程使用对应平台已准备好的运行制品。
