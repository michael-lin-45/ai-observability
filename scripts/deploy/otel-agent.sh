#!/usr/bin/env bash
# OTel Java Agent 开关（0915 方案1：恢复云端 TraceID）
# 用法：sudo bash /opt/bank/otel-agent.sh {enable|disable|status}
# 单元模板保存在 /opt/bank/unit/，本脚本只做「换文件 + daemon-reload + 重启」，不做 sed 改写。
set -euo pipefail

UNIT=/etc/systemd/system/bank-app.service
DIR=/opt/bank/unit
AGENT=/opt/bank/agent/opentelemetry-javaagent.jar
ON="$DIR/bank-app.service.otel-on"
OFF="$DIR/bank-app.service.otel-off"

case "${1:-}" in
enable)
  [ -f "$ON" ]  || { echo "缺少模板 $ON"; exit 1; }
  [ -f "$AGENT" ] || { echo "缺少 agent jar: $AGENT"; exit 1; }
  install -m 644 "$ON" "$UNIT"
  systemctl daemon-reload
  systemctl restart bank-app
  echo "[enable] 已启用 OTel Java Agent 并重启 bank-app"
  ;;
disable)
  [ -f "$OFF" ] || { echo "缺少模板 $OFF"; exit 1; }
  install -m 644 "$OFF" "$UNIT"
  systemctl daemon-reload
  systemctl restart bank-app
  echo "[disable] 已还原为无 Agent 单元并重启 bank-app"
  ;;
status)
  echo "--- 单元文件中的 ExecStart ---"
  grep -n 'ExecStart\|javaagent' "$UNIT" || true
  echo "--- systemd 生效 argv ---"
  systemctl show bank-app -p ExecStart --no-pager
  echo "--- agent jar ---"
  ls -la "$AGENT" 2>&1 || true
  echo "--- 运行中进程是否带 agent ---"
  pgrep -af 'mobile-ai-demo.jar' || true
  ;;
*)
  echo "用法: $0 {enable|disable|status}"; exit 1 ;;
esac
