#!/usr/bin/env bash
# 本机开发全栈停止（配套 scripts/dev/start-all.sh）。
#
# 安全边界（比功能重要）：
#   ★ 只停 tmp/dev-run/pids/ 里记录的、且**确实还占着对应端口**的 PID。
#   ★ 端口被其它进程占着但不在 pid 清单里 ⇒ 一律跳过并提示，绝不 kill 未知进程
#     （这台机器上还有主人自己的实例）。
#   ★ mvn spring-boot:run 会 fork 子 java 进程，所以先按 PID 树终止（taskkill /T）。
#
# 用法：
#   bash scripts/dev/stop-all.sh              # 停止清单内全部
#   bash scripts/dev/stop-all.sh --only jiuwen,obs-ui
#   bash scripts/dev/stop-all.sh --list        # 只列清单与占用，不动任何进程
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
RUN_DIR="${RUN_DIR:-$ROOT/tmp/dev-run}"
PID_DIR="$RUN_DIR/pids"

OBS_PORT="${OBS_PORT:-9090}"
OTEL_HTTP_PORT="${OTEL_HTTP_PORT:-4318}"
OBS_UI_PORT="${OBS_UI_PORT:-8765}"
APP_PORT="${APP_PORT:-8080}"
SHARED_RAG_PORT="${SHARED_RAG_PORT:-18085}"
JIUWEN_PORT="${JIUWEN_PORT:-18090}"
UI_SPRING_PORT="${UI_SPRING_PORT:-5173}"
UI_JIUWEN_PORT="${UI_JIUWEN_PORT:-5187}"
# 与 start-all 的 prometheus 单元对齐（recording rules 求值器）
PROM_PORT="${PROM_PORT:-9091}"

UNITS=(obs-backend otelcol prometheus spring-ai shared-rag jiuwen obs-ui ui-spring ui-jiuwen)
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
port_pid() { netstat -ano 2>/dev/null | grep -E ":$1[[:space:]].*LISTENING" | head -1 | awk '{print $5}'; }
ts() { date '+%H:%M:%S'; }
say() { printf '[%s] %s\n' "$(ts)" "$*"; }

MODE=stop; ONLY=""
while [ $# -gt 0 ]; do
  case "$1" in
    --list) MODE=list ;;
    --only) shift; ONLY="${1:-}" ;;
    -h|--help) sed -n '2,18p' "$0"; exit 0 ;;
    *) echo "未知参数：$1" >&2; exit 2 ;;
  esac
  shift
done

selected() {
  [ -z "$ONLY" ] && return 0
  case ",$ONLY," in *",$1,"*) return 0 ;; esac
  return 1
}

if [ "$MODE" = "list" ]; then
  printf '%-13s %-7s %-8s %s\n' UNIT PORT PID 来源
  for u in "${UNITS[@]}"; do
    p=$(primary_port "$u"); live=$(port_pid "$p")
    rec="-"; [ -f "$PID_DIR/$u.pid" ] && rec=$(cat "$PID_DIR/$u.pid" 2>/dev/null)
    if [ -z "$live" ]; then src="空闲"
    elif [ "$live" = "$rec" ]; then src="清单内（可停）"
    else src="非清单进程（跳过）"; fi
    printf '%-13s %-7s %-8s %s\n' "$u" "$p" "${live:--}" "$src"
  done
  exit 0
fi

say "停止清单内服务"
stopped=(); skipped=()
for u in "${UNITS[@]}"; do
  selected "$u" || continue
  p=$(primary_port "$u"); live=$(port_pid "$p")
  rec=""; [ -f "$PID_DIR/$u.pid" ] && rec=$(cat "$PID_DIR/$u.pid" 2>/dev/null)

  if [ -z "$live" ]; then
    say "$u：端口 $p 已空闲"
    rm -f "$PID_DIR/$u.pid"
    continue
  fi
  if [ -z "$rec" ] || [ "$live" != "$rec" ]; then
    say "$u：端口 $p 的 PID $live 不在本次清单（记录=${rec:-无}），跳过不动"
    skipped+=("$u")
    continue
  fi

  taskkill //PID "$live" //T >/dev/null 2>&1 || true
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    sleep 1; [ -z "$(port_pid "$p")" ] && break
  done
  if [ -n "$(port_pid "$p")" ]; then
    say "$u：优雅停止超时，强制终止 PID $live"
    taskkill //PID "$live" //T //F >/dev/null 2>&1 || true
    sleep 1
  fi
  if [ -z "$(port_pid "$p")" ]; then
    say "$u：已停止（端口 $p 释放）"; stopped+=("$u"); rm -f "$PID_DIR/$u.pid"
  else
    say "$u：仍占用端口 $p，需人工确认"; skipped+=("$u")
  fi
done

echo
say "已停：${stopped[*]:-无}"
[ ${#skipped[@]} -gt 0 ] && say "跳过/未停：${skipped[*]}（非本脚本启动或未释放）"
exit 0
