#!/bin/bash
# Dify CE 1.17.1 载体 · 腾讯云 Lighthouse 一键准备（幂等，可重复执行）
#
# 目标机：Ubuntu，4C4G，40GB SSD，3Mbps —— 即"路径 A（精简栈）"的推荐配置。
# 用途：装 Docker + 内网镜像加速 + 建 swap + 收防火墙 + 起 db。
#
# 用法：
#   sudo SWAP_GB=4 bash scripts/dify-lighthouse/bootstrap.sh
#   # 想临时开控制台（建应用/取 API Key）：
#   sudo CONSOLE_ALLOW_IP=203.0.113.9 bash scripts/dify-lighthouse/bootstrap.sh
#
# 设计纪律：
#   - 默认只放行 SSH。PG(5433) 与 API(5001)/Web(3000) 一律不放公网；
#     本地导出器走 SSH 隧道（见 README），比"开端口+白名单"更稳且不怕动态 IP。
#   - 幂等：重复执行不会重复建 swap / 重复写 daemon.json / 重启已在跑的容器。
#   - 失败即停（set -e），不静默继续。
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
DEMO_DIR="${REPO_ROOT}/demo/credit-mall-dify"
COMPOSE_FILE="${DEMO_DIR}/docker-compose.dify.yml"
ENV_FILE="${DEMO_DIR}/.env"

SWAP_GB="${SWAP_GB:-4}"
# 腾讯云内网容器镜像源：走内网、快，且不计公网流量包（3Mbps 公网拉 4.62GB 约需 3.5 小时）
MIRROR="${MIRROR:-https://mirror.ccs.tencentyun.com}"
CONSOLE_ALLOW_IP="${CONSOLE_ALLOW_IP:-}"
# ★ 共享主机逃生开关：脚本会自动探测同机既有服务并收紧危险步骤；
#   确需强制开 ufw 时才设 ENABLE_UFW=1（会切断既有服务的公网访问，谨慎）。
ENABLE_UFW="${ENABLE_UFW:-0}"

log()  { printf '\n\033[1m== %s\033[0m\n' "$*"; }
ok()   { printf '   [ok] %s\n' "$*"; }
warn() { printf '   [!!] %s\n' "$*"; }

log "0/7 前置检查"
[ "$(id -u)" -eq 0 ] || { echo "请用 sudo 运行"; exit 1; }
command -v apt-get >/dev/null || { echo "本脚本面向 Ubuntu/Debian"; exit 1; }
[ -f "$COMPOSE_FILE" ] || { echo "找不到 $COMPOSE_FILE"; exit 1; }
ok "Ubuntu / root / compose 文件就位"

log "0.5/7 共享主机体检（防误伤同机既有服务）"
SHARED=0
LISTEN_WEB=$(ss -tln 2>/dev/null | awk '$4 ~ /:(80|443)$/ {print $4}' | tr '\n' ' ')
RUNNING_C=$(docker ps -q 2>/dev/null | wc -l | tr -d ' ')
AVAIL_MB=$(free -m | awk '/^Mem:/{print $7}')
OTHER_SVC=$(systemctl list-units --type=service --state=running --no-legend --no-pager 2>/dev/null \
  | awk '{print $1}' \
  | grep -vE '^(docker|containerd|ssh|systemd|dbus|cron|rsyslog|networkd|networking|polkit|snapd|unattended|getty|serial-getty|user@|chrony|multipathd|udisks2|irqbalance|accounts|cloud-init|qcloud|barad|YD|apparmor|ModemManager|packagekit|thermald|whoopsie|acpid|fwupd|kmod|udev|apport|landscape)' \
  || true)

if [ -n "$LISTEN_WEB" ] || [ "${RUNNING_C:-0}" -gt 0 ] || [ -n "$OTHER_SVC" ]; then
  SHARED=1
  warn "这台机器上已有别的服务在跑 ⇒ 按【共享主机】模式处理（危险步骤自动收紧）"
  [ -n "$LISTEN_WEB" ] && warn "  已占用 80/443：${LISTEN_WEB}"
  [ "${RUNNING_C:-0}" -gt 0 ] && warn "  已有 ${RUNNING_C} 个运行中的容器（restart docker 会一并重启）"
  if [ -n "$OTHER_SVC" ]; then warn "  非本栈常驻服务："; echo "$OTHER_SVC" | sed 's/^/       /'; fi
  warn "  当前可用内存 ${AVAIL_MB}MB"
  warn "  ⇒ 本次将跳过：ufw 启用、swappiness 持久化、覆盖已存在的 daemon.json"
else
  ok "未发现同机既有服务（按独占主机处理）"
fi

log "1/7 磁盘余量"
AVAIL_GB=$(df -BG / | awk 'NR==2{gsub("G","",$4); print $4}')
ok "根分区可用 ${AVAIL_GB}GB（镜像 + 数据预计占 8-12GB）"
if [ "$AVAIL_GB" -lt 12 ]; then
  warn "磁盘偏紧，建议先 docker system prune -af 清理"
fi

log "2/7 swap（4GB 内存跑 Dify 的关键保险）"
CUR_SWAP=$(swapon --show --noheadings 2>/dev/null | wc -l)
if [ "$CUR_SWAP" -eq 0 ]; then
  if ! fallocate -l "${SWAP_GB}G" /swapfile 2>/dev/null; then
    warn "fallocate 不支持，改用 dd（较慢）"
    dd if=/dev/zero of=/swapfile bs=1M count=$((SWAP_GB * 1024)) status=none
  fi
  chmod 600 /swapfile
  mkswap /swapfile >/dev/null
  swapon /swapfile
  grep -q '^/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
  ok "已建 ${SWAP_GB}GB swap 并写入 fstab"
else
  ok "已有 swap，跳过"
fi
if [ "$SHARED" -eq 1 ]; then
  warn "共享主机 ⇒ 跳过 vm.swappiness 修改（不动同机既有服务的运行参数）"
else
  sysctl -qw vm.swappiness=10
  grep -q '^vm.swappiness' /etc/sysctl.conf || echo 'vm.swappiness=10' >> /etc/sysctl.conf
  ok "vm.swappiness=10（4GB 内存下降低换出，避免卡顿）"
fi

log "3/7 Docker 安装"
if command -v docker >/dev/null 2>&1; then
  ok "docker 已存在：$(docker --version)"
else
  export DEBIAN_FRONTEND=noninteractive
  apt-get update -qq
  apt-get install -y -qq docker.io docker-compose-v2
  systemctl enable --now docker
  ok "已安装 $(docker --version)"
fi
docker compose version >/dev/null 2>&1 || { apt-get install -y -qq docker-compose-v2; }

log "4/7 容器镜像加速（3Mbps 下这一步决定成败）"
mkdir -p /etc/docker
if [ -f /etc/docker/daemon.json ]; then
  if grep -q "$MIRROR" /etc/docker/daemon.json; then
    ok "镜像源已配置，跳过"
  else
    warn "已存在 /etc/docker/daemon.json 但未含本镜像源 ⇒ **不覆盖**（可能是同机别的服务的配置）"
    warn "  确需加速请手工合并 \"registry-mirrors\": [\"${MIRROR}\"] 后 systemctl restart docker"
    warn "  当前内容：$(head -c 200 /etc/docker/daemon.json | tr '\n' ' ')"
  fi
elif [ "${RUNNING_C:-0}" -gt 0 ]; then
  warn "有 ${RUNNING_C} 个容器在跑 ⇒ 跳过创建 daemon.json（免得 restart docker 把它们一起重启）"
else
  cat > /etc/docker/daemon.json <<JSON
{
  "registry-mirrors": ["${MIRROR}"],
  "log-driver": "json-file",
  "log-opts": { "max-size": "50m", "max-file": "3" }
}
JSON
  systemctl restart docker
  ok "已配置镜像源 ${MIRROR} + 日志轮转（40GB 盘必备，防日志撑爆）"
fi

log "5/7 防火墙（默认只放 SSH）"
if [ "$SHARED" -eq 1 ] && [ "$ENABLE_UFW" != "1" ]; then
  warn "共享主机 ⇒ **跳过 ufw**（这条闸门是拿真实事故换来的）"
  warn "  该机 ufw 若原本 inactive（靠云控制台防火墙管控），一旦 enable 且只放行 SSH，"
  warn "  上面那些监听 80/443 的服务会立刻失去公网访问。确需启用请用 ENABLE_UFW=1 重跑。"
elif command -v ufw >/dev/null 2>&1; then
  ufw allow OpenSSH >/dev/null 2>&1 || ufw allow 22/tcp >/dev/null 2>&1 || true
  if [ -n "$CONSOLE_ALLOW_IP" ]; then
    ufw allow from "$CONSOLE_ALLOW_IP" to any port 3000 proto tcp >/dev/null
    ufw allow from "$CONSOLE_ALLOW_IP" to any port 5001 proto tcp >/dev/null
    ok "控制台 3000/5001 仅放行 ${CONSOLE_ALLOW_IP}"
  else
    warn "未开控制台端口。要建应用/取 Key 时用 CONSOLE_ALLOW_IP=<你的出口IP> 重跑本脚本"
  fi
  ufw --force enable >/dev/null 2>&1 || true
  ok "ufw 已启用（5433/5001/3000 默认不放公网）"
else
  warn "无 ufw；请在腾讯云 Lighthouse 控制台防火墙自行放行（它独立于 CVM 安全组）"
fi

log "6/7 生成 .env（随机密钥）"
if [ -f "$ENV_FILE" ]; then
  ok ".env 已存在，保留不动"
else
  SECRET=$(head -c 32 /dev/urandom | base64 | tr -d '/+=' | head -c 42)
  DBPASS=$(head -c 24 /dev/urandom | base64 | tr -d '/+=' | head -c 30)
  cat > "$ENV_FILE" <<ENV
# 由 bootstrap.sh 生成 $(date -Iseconds)。勿入库。
DIFY_SECRET_KEY=${SECRET}
DIFY_DB_USER=dify
DIFY_DB_PASSWORD=${DBPASS}
DIFY_PG_BIND=127.0.0.1
DIFY_API_BIND=127.0.0.1
DIFY_WEB_BIND=127.0.0.1
DIFY_CONSOLE_API_URL=http://127.0.0.1:5001
DIFY_APP_API_URL=http://127.0.0.1:5001
OTEL_EXPORTER_OTLP_ENDPOINT=http://host.docker.internal:4318
OTEL_EXPORTER_OTLP_PROTOCOL=http/protobuf
ENV
  chmod 600 "$ENV_FILE"
  ok "已生成 ${ENV_FILE}（含只读账号用的库密码）"
fi
grep -q '^\.env$' "$DEMO_DIR/.gitignore" 2>/dev/null || echo '.env' >> "$DEMO_DIR/.gitignore"

log "7/7 拉 db/redis 镜像并起 db"
ok "db + redis 镜像小、拉取快；真正的大头（api 4.08GB）在下一步，故意分开跑。"
docker compose --env-file "$ENV_FILE" -f "$COMPOSE_FILE" pull db redis
docker compose --env-file "$ENV_FILE" -f "$COMPOSE_FILE" up -d db redis
ok "db + redis 已启动"

log "完成。下一步（★ 顺序不能颠倒：表由 api 的 alembic 迁移创建）"
cat <<'NEXT'
   ★ 此刻四张表还不存在。Dify 的表是 api 容器启动时跑 alembic 迁移建出来的，
     所以必须先起 api，才能 dump schema。

   1) 拉 api 镜像（最耗时，约 4.08GB）：
        docker compose --env-file demo/credit-mall-dify/.env \
          -f demo/credit-mall-dify/docker-compose.dify.yml pull api
   2) 起 api（触发迁移）+ worker：
        docker compose --env-file demo/credit-mall-dify/.env \
          -f demo/credit-mall-dify/docker-compose.dify.yml up -d api worker
      等 1-2 分钟，用 `docker compose ps` 看 api 状态、`docker compose logs -f api`
      看迁移日志（出现 "Running upgrade" / gunicorn 启动即为成功）。
   3) 拿四表结构（D1）：
        bash scripts/dify-lighthouse/dump-schema.sh
   4) 用输出回填 adapter：
        adapters/dify-db-exporter/dify_obs_exporter/schema_check.py
      并把 PROVISIONAL 改为 False，然后重跑 adapter 单测。
   5) 本地导出器连数据：走 SSH 隧道，别开 PG 公网端口（见 scripts/dify-lighthouse/README.md §5）。
NEXT
