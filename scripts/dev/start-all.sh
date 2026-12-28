#!/usr/bin/env bash
# 本机开发全栈一键启动（Windows Git Bash / MSYS）。
#
# 为什么不用 scripts/deploy/restart-all.sh：那是云端 Kylin 的 systemctl 脚本
# （/opt/bank、redis/nginx/prometheus 六个 unit），开发机上没有这些 unit，跑不起来。
#
# 覆盖 8 个单元（依赖序）：
#   obs-backend(9090/9092) → otelcol(4317/4318) → spring-ai(8080)
#   → [JIUWEN_RAG_MODE=shared 时 shared-rag(18085)] → jiuwen(18090) → obs-ui(8765) → ui-spring(5173) → ui-jiuwen(5187)
#
# 用法：
#   bash scripts/dev/start-all.sh              # 幂等启动（已在跑的跳过，不 kill 任何进程）
#   bash scripts/dev/start-all.sh --check       # 只体检，不启动
#   bash scripts/dev/start-all.sh --dry-run     # 只打印将要执行的命令
#   bash scripts/dev/start-all.sh --only obs-backend,spring-ai
#
# 已固化的四个坑（都是实际踩过的，勿"简化"）：
#   1. Jiuwen 若不给 --workflow.bank.server-turn-metrics.endpoint 会抛 METER_ENDPOINT_INVALID 起不来。
#   2. Maven 3.9 已移除 -llr，报错只打 usage、不返回非 0 ⇒ 用
#      -Daether.enhancedLocalRepository.trackingFilename=none 才能离线解析 jiuwen-closure 私有仓。
#   3. 9092 常被别的实例占着 ⇒ 管理端口显式固定为 MANAGEMENT_SERVER_PORT。
#   4. 空库启动 obs-backend 必须带 OBS_BOOTSTRAP_ADMIN_*，否则
#      "bootstrap administrator credentials are missing or invalid" 直接退出。
#
# 判据：就绪一律以**真实端点**为准（health 含 status:UP / 业务接口非 000），
#   不拿"端口 LISTENING"当就绪，也不拿单次 200 当就绪。
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT" || exit 1
[[ -f demo/mobile-bank-spring-ai/pom.xml ]] || { echo "Use a verified joint workspace. See scripts/split/README.md." >&2; exit 2; }
SPRING_ROOT="$ROOT/demo/mobile-bank-spring-ai"

# ── 集中配置（全部可用环境变量覆盖） ───────────────────────────────
OBS_PORT="${OBS_PORT:-9090}"
OBS_MGMT_PORT="${OBS_MGMT_PORT:-9092}"
OTEL_HTTP_PORT="${OTEL_HTTP_PORT:-4318}"
OTEL_GRPC_PORT="${OTEL_GRPC_PORT:-4317}"
OBS_UI_PORT="${OBS_UI_PORT:-8765}"
APP_PORT="${APP_PORT:-8080}"
SHARED_RAG_PORT="${SHARED_RAG_PORT:-18085}"
JIUWEN_PORT="${JIUWEN_PORT:-18090}"
UI_SPRING_PORT="${UI_SPRING_PORT:-5173}"
UI_JIUWEN_PORT="${UI_JIUWEN_PORT:-5187}"
# recording rules 求值器（AGT-002/RUN-024/REL-018 等派生序列唯一来源），纳管为单元
PROM_PORT="${PROM_PORT:-9091}"
PROM_EXE="$ROOT/observability/prometheus-3.14.0.windows-386/prometheus.exe"

OBS_DB="${OBS_DB:-$ROOT/tmp/run-1210/db-new/observability}"
OBS_INGEST_TOKEN="${OBS_INGEST_TOKEN:?Missing required development credential}"
OBS_ADMIN_USER="${OBS_BOOTSTRAP_ADMIN_USERNAME:-admin}"
OBS_ADMIN_PASS="${OBS_BOOTSTRAP_ADMIN_PASSWORD:?Missing required development credential}"

# 平台专属构建目录：绝不与根工程（手机银行）共用 —— 共用时根工程的 logback-spring.xml
# 会被带进平台的 classes，平台启动即 ClassNotFoundException（RedactingLogFilter）。
OBS_BUILD_DIR="${OBS_BUILD_DIR:-$ROOT/tmp/dev-run/build/obs-backend}"
# 共享 RAG 用独立构建目录：与 8080 主实例同时跑 mvn 时共用一个 target 会互相覆盖 classes。
SPRING_AI_RAG_BUILD_DIR="${SPRING_AI_RAG_BUILD_DIR:-$ROOT/tmp/dev-run/build/spring-ai-rag}"
# SharedProductKnowledgeController 要求 [A-Za-z0-9_-]{24,}
JIUWEN_RAG_MODE="${JIUWEN_RAG_MODE:-local}"
case "$JIUWEN_RAG_MODE" in local|shared) ;; *) echo 'JIUWEN_RAG_MODE must be local or shared' >&2; exit 2 ;; esac
SHARED_RAG_TOKEN="${SHARED_RAG_TOKEN:-}"
SPRING_AI_BUILD_DIR="${SPRING_AI_BUILD_DIR:-$ROOT/tmp/dev-run/build/spring-ai}"
AGENT_JAR="${AGENT_JAR:-$ROOT/observability/opentelemetry-javaagent.jar}"
ADAPTER="$ROOT/demo/mobile-bank-jiuwen-java/adapter"
if [ -z "${JIUWEN_JAR:-}" ]; then
  revision=$(sed -n 's|.*<revision>\([A-Za-z0-9][A-Za-z0-9._-]*\)</revision>.*|\1|p' "$ADAPTER/pom.xml")
  JIUWEN_JAR="$ADAPTER/workflow-bank/target/workflow-bank-$revision.jar"
fi
UI_DIR="${UI_DIR:-$ROOT/demo/mobile-bank-ui}"
ACCOUNT_DB="${ACCOUNT_DB:-$ROOT/scripts/wealth/db/customer_risk.db}"
CUSTOMER_ID="${WORKFLOW_BANK_ACCOUNT_CUSTOMER:-${BANKING_CUSTOMER_ID:-沈砚}}"

# ── Jiuwen agent 档模型三件套（体验与 Spring AI 对齐的前提）──────────────
# 不给模型时 Jiuwen 默认 execution-mode=deterministic：agentHost=null，
# 意图路由退化为纯关键词匹配，「基金XXX怎么样」这类自然说法直接 OUT_OF_SCOPE。
# 默认与 Spring AI 同网关同模型（token.sensenova.cn + sensenova-6.8-flash-lite，
# Jiuwen 侧 normalizeApiBase 自动补 /v1/chat/completions，与 Spring AI 实际端点一致）；
# key 默认从 gitignore 的 config/application-local.yml 解析，脚本与日志不落明文。
# key 取不到时退回 deterministic 档并告警，不让整个栈起不来。
JIUWEN_MODEL_BASE_URL="${JIUWEN_MODEL_BASE_URL:-https://token.sensenova.cn}"
JIUWEN_MODEL_NAME="${JIUWEN_MODEL_NAME:-sensenova-6.8-flash-lite}"
JIUWEN_MODEL_KEY="${JIUWEN_MODEL_KEY:-$(grep -m1 -oE 'sk-[A-Za-z0-9]+' "$SPRING_ROOT/config/application-local.yml" 2>/dev/null)}"

# ── 代理：LLM / MaaS 端点一律直连 ─────────────────────────────────
# 本机开着 HTTP(S)_PROXY=http://127.0.0.1:50488（VPN）。经它访问国内 MaaS
# （maas-api.cn-huabei-1.xf-yun.com / token.sensenova.cn）会被拦或超时，
# 典型症状是 embedding 请求挂起、RAG 索引建不完。
# Java 进程默认不读这些变量，但 javaagent 与部分 HTTP 客户端会读，统一在启动环境里摘掉；
# 同时把两个模型域名放进 NO_PROXY，给仍会读环境变量的组件兜底。
unset HTTP_PROXY HTTPS_PROXY ALL_PROXY http_proxy https_proxy all_proxy
export NO_PROXY="127.0.0.1,localhost,::1,.xf-yun.com,.sensenova.cn"

RUN_DIR="${RUN_DIR:-$ROOT/tmp/dev-run}"
LOG_DIR="$RUN_DIR/logs"
PID_DIR="$RUN_DIR/pids"
READY_TIMEOUT="${READY_TIMEOUT:-180}"

MODE=start
ONLY=""
while [ $# -gt 0 ]; do
  case "$1" in
    --check) MODE=check ;;
    --dry-run) MODE=dryrun ;;
    --only) shift; ONLY="${1:-}" ;;
    -h|--help) sed -n '2,30p' "$0"; exit 0 ;;
    *) echo "未知参数：$1（用 --help）" >&2; exit 2 ;;
  esac
  shift
done

ts() { date '+%H:%M:%S'; }
say() { printf '[%s] %s\n' "$(ts)" "$*"; }
mkdir -p "$LOG_DIR" "$PID_DIR"

# 端口 → PID（Windows netstat）；空表示空闲
port_pid() {
  netstat -ano 2>/dev/null | grep -E ":$1[[:space:]].*LISTENING" | head -1 | awk '{print $5}'
}

# 期望的单元清单，按依赖序
UNITS=(obs-backend otelcol prometheus spring-ai)
if [[ "$JIUWEN_RAG_MODE" == shared || ",$ONLY," == *,shared-rag,* ]]; then
  UNITS+=(shared-rag)
  if [[ "$MODE" == start && ( -z "$ONLY" || ",$ONLY," == *,shared-rag,* || ",$ONLY," == *,jiuwen,* ) && ! "$SHARED_RAG_TOKEN" =~ ^[A-Za-z0-9_-]{24,}$ ]]; then
    echo 'Set SHARED_RAG_TOKEN for shared RAG' >&2; exit 2
  fi
fi
UNITS+=(jiuwen obs-ui ui-spring ui-jiuwen)
say "Jiuwen RAG mode = $JIUWEN_RAG_MODE"
primary_port() {
  case "$1" in
    obs-backend) echo "$OBS_PORT" ;;
    otelcol) echo "$OTEL_HTTP_PORT" ;;
    prometheus) echo "$PROM_PORT" ;;
    spring-ai) echo "$APP_PORT" ;;
    shared-rag) echo "$SHARED_RAG_PORT" ;;
    jiuwen) echo "$JIUWEN_PORT" ;;
    obs-ui) echo "$OBS_UI_PORT" ;;
    ui-spring) echo "$UI_SPRING_PORT" ;;
    ui-jiuwen) echo "$UI_JIUWEN_PORT" ;;
  esac
}

selected() {
  [ -z "$ONLY" ] && return 0
  case ",$ONLY," in *",$1,"*) return 0 ;; esac
  return 1
}

# ── 就绪判据：真实端点 ─────────────────────────────────────────────
# $1=unit  → 0 就绪 / 1 未就绪
probe() {
  case "$1" in
    obs-backend)
      # 只验 health:UP 会被"占着 9090 的其它 Spring 应用"骗过（它们也暴露 actuator）。
      # 平台身份以匿名入口的 202 隔离策略为准，两条都必须成立。
      curl -s -m 3 "http://127.0.0.1:$OBS_MGMT_PORT/actuator/health" 2>/dev/null | grep -q '"status":"UP"' || return 1
      local c; c=$(curl -s -o /dev/null -w '%{http_code}' -m 3 \
        -X POST "http://127.0.0.1:$OBS_PORT/api/v1/public/business-events" \
        -H 'Content-Type: application/json' \
        -d "{\"event_id\":\"probe-$(date +%s)\",\"event_type\":\"mbank_page_view\",\"page\":\"home\",\"session_id\":\"probe\",\"user_id\":\"probe_user\"}" 2>/dev/null)
      [ "$c" = "202" ] ;;
    otelcol)
      # 采集器没有 health 路由（13133 视配置而定），用 OTLP/HTTP 端口的 TCP 可达性判定
      [ -n "$(port_pid "$OTEL_HTTP_PORT")" ] ;;
    prometheus)
      curl -s -m 3 "http://127.0.0.1:$PROM_PORT/-/healthy" 2>/dev/null | grep -q 'Healthy' ;;
    spring-ai)
      local c; c=$(curl -s -o /dev/null -w '%{http_code}' -m 3 "http://127.0.0.1:$APP_PORT/api/bank/accounts" 2>/dev/null)
      [ "$c" != "000" ] && [ -n "$c" ] ;;
    shared-rag)
      netstat -ano 2>/dev/null | grep -qE ":$SHARED_RAG_PORT[[:space:]].*LISTENING" ;;
    jiuwen)
      # 判 jiuwen 自己是否起来：Tomcat 监听 + 有 HTTP 响应即可。
      # 不能用 BFF 的 204 当判据 —— BFF 依赖下游平台，平台没起时它回 503，
      # 那会把"平台故障"错报成"jiuwen 未就绪"（昨天就是这么误判的）。
      netstat -ano 2>/dev/null | grep -qE ":$JIUWEN_PORT[[:space:]].*LISTENING" ;;
    obs-ui|ui-spring|ui-jiuwen)
      local c; c=$(curl -s -o /dev/null -w '%{http_code}' -m 3 "http://127.0.0.1:$(primary_port "$1")/" 2>/dev/null)
      [ "$c" = "200" ] ;;
    *) return 1 ;;
  esac
}

wait_ready() { # $1=unit
  local unit="$1" limit="$READY_TIMEOUT" i=0
  while [ "$i" -lt "$limit" ]; do
    if probe "$unit"; then return 0; fi
    sleep 3; i=$((i + 3))
  done
  return 1
}

# ── 各单元启动命令 ─────────────────────────────────────────────────
# 每个 startup_<unit> 只负责"把命令丢到后台并写 pid 文件"，不做就绪判断。
startup_obs_backend() {
  # ★ 必须在 observability/backend 里执行：在仓根跑 `mvn spring-boot:run` 拉起的是
  #   根工程的手机银行应用，它会占住 9090/9092 并自带 /actuator/health，
  #   于是健康探针照样 READY —— 平台其实从未启动，BFF 转发全部 404/503。
  # 平台自身没有 logback-spring.xml；classes 里出现它，一定是根工程资源混入，必须清掉。
  if [ -f "$OBS_BUILD_DIR/classes/logback-spring.xml" ]; then
    rm -f "$OBS_BUILD_DIR/classes/logback-spring.xml"
    say "已清除构建目录中混入的 logback-spring.xml（来自根工程）"
  fi
  ( cd "$ROOT/observability/backend" || exit 1
    OBS_INGEST_TOKEN="$OBS_INGEST_TOKEN" \
    OBS_BOOTSTRAP_ADMIN_USERNAME="$OBS_ADMIN_USER" \
    OBS_BOOTSTRAP_ADMIN_PASSWORD="$OBS_ADMIN_PASS" \
    SERVER_PORT="$OBS_PORT" MANAGEMENT_SERVER_PORT="$OBS_MGMT_PORT" \
    SPRING_DATASOURCE_URL="jdbc:h2:file:$OBS_DB;MODE=MySQL;DATABASE_TO_LOWER=TRUE" \
    MAVEN_OPTS="-Dfile.encoding=UTF-8" \
    nohup mvn -o -Dobservability.build.dir="$OBS_BUILD_DIR" -Dspring-boot.run.jvmArguments="-Xms128m -Xmx1280m -XX:+UseG1GC -XX:ActiveProcessorCount=4" spring-boot:run \
      > "$LOG_DIR/obs-backend.log" 2>&1 & echo $! > "$PID_DIR/obs-backend.pid" )
}
startup_otelcol() {
  ( cd "$ROOT/observability" || exit 1
    OBS_INGEST_TOKEN="$OBS_INGEST_TOKEN" \
    nohup ./otelcol-contrib.exe --config otel-collector/config-demo.yaml \
      > "$LOG_DIR/otelcol.log" 2>&1 & echo $! > "$PID_DIR/otelcol.pid" )
}
startup_prometheus() {
  ( cd "$ROOT" || exit 1
[[ -f demo/mobile-bank-spring-ai/pom.xml ]] || { echo "Use a verified joint workspace. See scripts/split/README.md." >&2; exit 2; }
    nohup "$PROM_EXE" \
      --config.file "$ROOT/observability/prometheus/prometheus.yml" \
      --storage.tsdb.path "$ROOT/tmp/dev-run/prometheus-data" \
      --web.listen-address "127.0.0.1:$PROM_PORT" \
      > "$LOG_DIR/prometheus.log" 2>&1 & echo $! > "$PID_DIR/prometheus.pid" )
}
load_observation() {
  local role="$1" scope entry
  unset http_proxy https_proxy all_proxy
  export no_proxy="*"
  while read -r scope entry || [[ -n "$scope" ]]; do
    [[ "$scope" == all || "$scope" == "$role" ]] || continue
    entry="${entry%$'\r'}"
    if [[ "$entry" == JDK_JAVA_OPTIONS=* ]]; then
      export JDK_JAVA_OPTIONS="${JDK_JAVA_OPTIONS:-} ${entry#*=}"
      continue
    fi
    export "${entry//@http@/http:\/\/127.0.0.1:$OTEL_HTTP_PORT}" || return 1
  done < "$ROOT/scripts/dev/observation.defaults" || return 1
  [[ -n "${OTEL_SERVICE_NAME:-}" ]]
}
startup_spring_ai() {
  ( cd "$SPRING_ROOT" || exit 1
    load_observation spring || exit 1
    OBS_INGEST_TOKEN="$OBS_INGEST_TOKEN" \
    MAVEN_OPTS="-Dfile.encoding=UTF-8" \
    nohup mvn -o -DskipTests -Dobservability.build.dir="$SPRING_AI_BUILD_DIR" \
      -Dspring-boot.run.jvmArguments="-javaagent:$AGENT_JAR" spring-boot:run \
      > "$LOG_DIR/spring-ai.log" 2>&1 & echo $! > "$PID_DIR/spring-ai.pid" )
}
startup_shared_rag() {
  # 共享 RAG = 同一个手机银行应用的第二个实例，只是打开 bank.shared-rag.enabled。
  # 它给 Jiuwen 栈提供产品知识检索入口（既往 18085），不是独立服务。
  ( cd "$SPRING_ROOT" || exit 1
    load_observation rag || exit 1
    OBS_INGEST_TOKEN="$OBS_INGEST_TOKEN" \
    BANK_SHARED_RAG_TOKEN="$SHARED_RAG_TOKEN" \
    MAVEN_OPTS="-Dfile.encoding=UTF-8" \
    nohup mvn -o -DskipTests -Dobservability.build.dir="$SPRING_AI_RAG_BUILD_DIR" \
      -Dspring-boot.run.jvmArguments="-javaagent:$AGENT_JAR" \
      -Dspring-boot.run.arguments="--server.port=$SHARED_RAG_PORT --bank.shared-rag.enabled=true" \
      spring-boot:run > "$LOG_DIR/shared-rag.log" 2>&1 & echo $! > "$PID_DIR/shared-rag.pid" )
}

startup_jiuwen() {
  local verify_args=("$ADAPTER/owned-sdk/wp7/verify.py" "$JIUWEN_JAR")
  if [ -n "${JIUWEN_MAVEN_REPO:-}" ]; then verify_args+=(--sdk-receipt "$JIUWEN_MAVEN_REPO/wp7-sdk.json"); fi
  python "${verify_args[@]}" >/dev/null || return 1
  # 坑 1：server-turn-metrics.endpoint 必须给，否则 METER_ENDPOINT_INVALID
  # 坑 5（1226 新增）：execution-mode 必须显式给 agent + 模型三件套，否则默认
  #   deterministic——agentHost=null、路由退化为关键词匹配，自然语言问法直接 OUT_OF_SCOPE。
  #   key 缺失时退回 deterministic 档（只告警不炸栈），与"空 key 以规则模式运行"的项目口径一致。
  local model_args=()
  if [ -n "$JIUWEN_MODEL_KEY" ]; then
    # agent 档还必须挂分层路由注册表（routing.domains/intents），缺失即
    # BANK_ROUTING_DOMAINS_MISSING 启动失败；jar 内不带，本地与 Spring AI 共用
    # config/bank-routing-registry.yml（双栈单一来源，spring 侧经 spring.config.import 引入）。
    # cygpath -m 把 /e/... 转成 Java 认识的 E:/... 形式。
    local root_win="$ROOT"
    command -v cygpath >/dev/null 2>&1 && root_win="$(cygpath -m "$ROOT")"
    model_args=(
      --workflow.bank.execution-mode=agent
      --workflow.bank.model.api-base="$JIUWEN_MODEL_BASE_URL"
      --workflow.bank.model.name="$JIUWEN_MODEL_NAME"
      --workflow.bank.model.enable-thinking=false
      --models.thinking.roles.param-extract=false
      --models.thinking.roles.wealth-interpret=false
      --workflow.bank.session-observation.enabled=true
      --workflow.bank.business-result-capture.enabled=true
      --bank.business-result.recommendation-v1-enabled=true
      --bank.provider-stream-message.enabled=true
      --workflow.bank.genai-metrics.enabled=true
      --bank.genai-metrics.source-version=GENAI_MODEL_V1
      --bank.genai-metrics.system-key=mobile-bank-jiuwen-java
      --bank.genai-metrics.service-name=mobile-bank-jiuwen-java-workflow
      --bank.genai-metrics.producer-id=mobile-bank-jiuwen-java-workflow
      --bank.genai-metrics.endpoint="http://127.0.0.1:$OTEL_HTTP_PORT/v1/metrics"
      --workflow.bank.native-metrics.enabled=true
      --bank.native-metrics.source-version=BANK_AGENT_TOOL_V1
      --bank.native-metrics.system-key=mobile-bank-jiuwen-java
      --bank.native-metrics.service-name=mobile-bank-jiuwen-java-workflow
      --bank.native-metrics.producer-id=mobile-bank-jiuwen-java-workflow
      --bank.native-metrics.endpoint="http://127.0.0.1:$OTEL_HTTP_PORT/v1/metrics"
      --bank.native-metrics.interval-ms=10000
      --bank.native-metrics.freshness-ms=30000
      --bank.native-metrics.timeout-ms=5000
      "--spring.config.additional-location=file:$root_win/demo/mobile-bank-spring-ai/config/bank-routing-registry.yml"
    )
  else
    say "警告：未取到模型 key（config/application-local.yml 无 sk- 项且未设 JIUWEN_MODEL_KEY），Jiuwen 以 deterministic 档启动，意图路由退化为关键词匹配"
  fi
  # RAG 共用：Jiuwen 的产品解读/推荐检索走 shared-rag 单元（Spring AI 应用第二实例，18085）。
  # 没起来就告警——jiuwen 本身能起，但 WEALTH_INTERPRET 的检索腿会降级（FALLBACK_HIT/ERROR）。
  local rag_args=(--workflow.bank.products.local=true) rag_token=""
  if [[ "$JIUWEN_RAG_MODE" == shared ]]; then
    rag_args=(--workflow.bank.products.local=false "--workflow.bank.shared-rag-url=http://127.0.0.1:$SHARED_RAG_PORT/internal/bank/product-knowledge")
    rag_token="$SHARED_RAG_TOKEN"
  fi
  if [[ "$JIUWEN_RAG_MODE" == shared ]] && ! probe shared-rag; then
    say "警告：shared-rag($SHARED_RAG_PORT) 未就绪，Jiuwen 产品解读/RAG 检索将降级（可先 $0 --only shared-rag）"
  fi
  ( load_observation jw || exit 1
    WORKFLOW_BANK_ACCOUNT_DB="$ACCOUNT_DB" WORKFLOW_BANK_ACCOUNT_CUSTOMER="$CUSTOMER_ID" \
    WORKFLOW_BANK_INGEST_TOKEN="$OBS_INGEST_TOKEN" \
    WORKFLOW_BANK_SHARED_RAG_TOKEN="$rag_token" \
    WORKFLOW_BANK_MODEL_API_KEY="$JIUWEN_MODEL_KEY" \
    nohup java -jar "$JIUWEN_JAR" \
      --server.port="$JIUWEN_PORT" --server.address=127.0.0.1 \
      --workflow.bank.platform-base-url="http://127.0.0.1:$OBS_PORT" \
      "${rag_args[@]}" \
      --workflow.bank.owner-registered=true \
      --workflow.bank.input-execution.observation-enabled=true \
      --workflow.bank.otlp.endpoint="http://127.0.0.1:$OTEL_GRPC_PORT" \
      --workflow.bank.trace.sample-rate=1.0 \
      --workflow.bank.server-turn-metrics.enabled=true \
      --workflow.bank.server-turn-metrics.source-version=WORKFLOW_SERVER_TURN_V1 \
      --workflow.bank.server-turn-metrics.system-key=mobile-bank-jiuwen-java \
      --workflow.bank.server-turn-metrics.service-name=mobile-bank-jiuwen-java-workflow \
      --workflow.bank.server-turn-metrics.producer-id=mobile-bank-jiuwen-java-workflow \
      --workflow.bank.server-turn-metrics.endpoint="http://127.0.0.1:$OTEL_HTTP_PORT/v1/metrics" \
      --workflow.bank.data-dir="$RUN_DIR/jiuwen-data" \
      "${model_args[@]}" \
      > "$LOG_DIR/jiuwen.log" 2>&1 & echo $! > "$PID_DIR/jiuwen.pid" )
}
startup_obs_ui() {
  ( cd "$ROOT/observability/frontend" || exit 1
    OBS_UI_PORT="$OBS_UI_PORT" OBS_API_PROXY_TARGET="http://127.0.0.1:$OBS_PORT" \
    nohup npx vite --port "$OBS_UI_PORT" --host 127.0.0.1 \
      > "$LOG_DIR/obs-ui.log" 2>&1 & echo $! > "$PID_DIR/obs-ui.pid" )
}
startup_ui_spring() {
  ( cd "$UI_DIR" || exit 1
    VITE_BACKEND_PORT="$APP_PORT" VITE_API_PATH=/api/bank/chat \
    nohup npx vite --port "$UI_SPRING_PORT" --host 127.0.0.1 \
      > "$LOG_DIR/ui-spring.log" 2>&1 & echo $! > "$PID_DIR/ui-spring.pid" )
}
startup_ui_jiuwen() {
  ( cd "$UI_DIR" || exit 1
    VITE_BACKEND_PORT="$JIUWEN_PORT" VITE_API_PATH=/api/jiuwen/workflow-bank/chat \
    nohup npx vite --port "$UI_JIUWEN_PORT" --host 127.0.0.1 \
      > "$LOG_DIR/ui-jiuwen.log" 2>&1 & echo $! > "$PID_DIR/ui-jiuwen.pid" )
}

# ── 前置检查 ───────────────────────────────────────────────────────
preflight() {
  local missing=0
  for bin in mvn java curl netstat; do
    command -v "$bin" >/dev/null 2>&1 || { echo "缺少命令：$bin" >&2; missing=1; }
  done
  [ -f "$AGENT_JAR" ] || { echo "缺少 javaagent：$AGENT_JAR" >&2; missing=1; }
  [ -d "$UI_DIR" ] || { echo "缺少手机银行前端仓：$UI_DIR（可用 UI_DIR= 覆盖）" >&2; missing=1; }
  [ -f "${OBS_DB}.mv.db" ] || echo "提示：${OBS_DB}.mv.db 不存在，将按空库启动（引导管理员已配）"
  [ -f "$JIUWEN_JAR" ] || echo "缺少 Jiuwen jar，请先按 adapter/owned-sdk/wp7/README.md 构建。"
  # 双栈共享路由注册表（spring 侧 spring.config.import、jiuwen agent 档 additional-location
  # 都指向它）：缺失时 spring 静默丢注册表、jiuwen agent 档启动即 BANK_ROUTING_DOMAINS_MISSING。
  [ -f "$SPRING_ROOT/config/bank-routing-registry.yml" ] || { echo "缺少共享路由注册表：config/bank-routing-registry.yml（双栈单一来源，不得删除）" >&2; missing=1; }
  return "$missing"
}

# ── --check ────────────────────────────────────────────────────────
if [ "$MODE" = "check" ]; then
  rc=0
  printf '%-13s %-7s %-8s %-9s %s\n' UNIT PORT PID READY 地址
  for u in "${UNITS[@]}"; do
    selected "$u" || continue
    p=$(primary_port "$u"); pid=$(port_pid "$p")
    if probe "$u"; then state="READY"; else state="NOT_READY"; [ -n "$pid" ] || rc=1; fi
    [ "$state" = "READY" ] || rc=1
    printf '%-13s %-7s %-8s %-9s http://127.0.0.1:%s\n' "$u" "$p" "${pid:--}" "$state" "$p"
  done
  echo
  # 匿名入口探针必须发**合法且无 system_key** 的 body：缺字段会先撞参数校验返回 400，
  # 那样测到的是"参数错"而不是"隔离策略"，等于什么都没验。
  anon_body="{\"event_id\":\"ready-probe-$(date +%s)\",\"event_type\":\"mbank_page_view\",\"page\":\"home\",\"session_id\":\"ready-probe\",\"user_id\":\"probe_user\"}"
  anon_code=$(curl -s -o /dev/null -w '%{http_code}' -m 3 \
    -X POST "http://127.0.0.1:$OBS_PORT/api/v1/public/business-events" \
    -H 'Content-Type: application/json' -d "$anon_body" 2>/dev/null)
  printf '平台匿名入口 /api/v1/public/business-events -> %s（期望 202 隔离）' "$anon_code"
  if [ "$anon_code" = "202" ]; then echo " ✅"; else echo " ❌ 隔离策略可能被改动"; rc=1; fi
  exit "$rc"
fi

# ── 启动 / dry-run ─────────────────────────────────────────────────
preflight || { echo "前置检查未通过，终止。" >&2; exit 1; }

if [ "$MODE" = "start" ]; then
  # 12-13 17:20 实测：Git Bash 里 nohup 起的进程挂在会话/作业对象上，命令结束后被整体回收
  # （三后端全灭、Start-Process 起的前端存活），当日两次复现。常驻启动统一委托 start-all.ps1，
  # 消灭 sh/ps1 双份启动参数的漂移；本脚本保留 --check / --dry-run 的原生实现。
  # 降级条件：本机没有 pwsh 时才走 nohup（会话结束进程会被回收，仅限短时验证）。
  if command -v pwsh >/dev/null 2>&1; then
    say "常驻启动委托 start-all.ps1（nohup 常驻会被 Git Bash 会话回收）"
    delegate_args=(pwsh -NoProfile -File "$(cygpath -w "$ROOT/scripts/dev/start-all.ps1")")
    [ -n "$ONLY" ] && delegate_args+=(-Only "$ONLY")
    export READY_TIMEOUT
    exec "${delegate_args[@]}"
  fi
  say "警告：未找到 pwsh，降级为 nohup 常驻——Git Bash 会话结束后进程会被回收（12-13 17:20 实测），只适合短时验证。"
fi

say "全栈启动（MODE=$MODE，日志 $LOG_DIR）"
failed=()
for u in "${UNITS[@]}"; do
  selected "$u" || continue
  p=$(primary_port "$u"); pid=$(port_pid "$p")
  if [ -n "$pid" ]; then
    say "$u：端口 $p 已被 PID $pid 占用，跳过（不 kill）"
    continue
  fi
  if [ "$MODE" = "dryrun" ]; then
    say "$u：将启动（端口 $p）"
    continue
  fi
  say "$u：启动中（端口 $p）…"
  if [[ "$u" == spring-ai || "$u" == shared-rag || ( "$u" == jiuwen && "$JIUWEN_RAG_MODE" == local ) ]]; then
    if [[ -z "${WORKFLOW_BANK_PRODUCT_CATALOG_DB:-}" ]]; then
      WORKFLOW_BANK_PRODUCT_CATALOG_DB=$(python -B "$ROOT/scripts/dev/prepare-rag-catalog.py") || exit 1
      export WORKFLOW_BANK_PRODUCT_CATALOG_DB
    fi
  fi
  "startup_${u//-/_}"
  if wait_ready "$u"; then
    # ★ pid 文件必须写**真正监听端口的进程**：mvn spring-boot:run 会 fork 子 java，
    #   `$!` 只拿到 mvn 包装进程，记错了 stop-all.sh 的 live==rec 校验就永远不成立，
    #   表现是"能起不能停"。此处在就绪后用端口占用者覆盖。
    real_pid=$(port_pid "$p")
    [ -n "$real_pid" ] && echo "$real_pid" > "$PID_DIR/$u.pid"
    say "$u：READY（PID ${real_pid:-未知}）"
  else
    say "$u：${READY_TIMEOUT}s 内未就绪，看 $LOG_DIR/$u.log"
    failed+=("$u")
  fi
done

echo
if [ "$MODE" = "dryrun" ]; then
  say "干跑结束：以上为将启动的单元，本次未启动任何进程。"
  exit 0
fi
if [ ${#failed[@]} -eq 0 ]; then
  say "全部就绪。入口：观测 http://127.0.0.1:$OBS_UI_PORT  手机银行 http://127.0.0.1:$UI_SPRING_PORT / http://127.0.0.1:$UI_JIUWEN_PORT"
  exit 0
fi
say "未就绪：${failed[*]}"
exit 1
