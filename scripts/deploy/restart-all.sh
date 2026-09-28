#!/usr/bin/env bash
# /opt/bank/restart-all.sh —— **全栈重启**（不构建、不换 jar）
#
# 为什么需要它：`redeploy.sh` 只重启 bank-app + obs-backend（构建型部署脚本），
#   nginx / redis-server / otelcol / prometheus 从不重启 ⇒ 四者的启动时间会长期停在
#   上一次手动操作那天（0916 实测：它们还停在 09-14，而两个 Java 服务已是 09-15 23:29）。
#   改了 .env、掉了连接、或只是想"全部服务干净重启一次"时，需要这个脚本。
#
# 与 redeploy.sh 的分工：
#   redeploy.sh    = 拉代码/构建 + 换 jar + schema 迁移 + 重启（**会改产物**）
#   restart-all.sh = 只 restart，**不动任何产物/配置**（幂等、可反复跑）
#
# 用法：
#   sudo -n bash -l /opt/bank/restart-all.sh            # 按依赖序重启全部 6 个单元
#   sudo -n bash -l /opt/bank/restart-all.sh --verify   # 只体检，不重启
#
# 判据说明（踩过的坑，勿简化）：
#   ★ 就绪**禁止**用单次 `/actuator/health == 200` 判定 —— Spring Boot 崩溃前会有约 16s
#     的"200 假窗口"（§22.2）。本脚本轮询到 UP 后**再等 20s 二次确认**。
#   ★ `NRestarts` 必须为 0；非 0 说明进程在重启后自己崩过（Restart=always 会掩盖）。
#     这一条**落在退出码上**（不只打在表格里给人看），否则 `--verify` 会在崩溃循环面前返回 0。
#     超时窗口可用 `OBS_READY_TIMEOUT_SECONDS` / `OBS_READY_CONFIRM_SECONDS` 压小，默认即云端判据。
set -uo pipefail

UNITS=(redis-server otelcol prometheus nginx obs-backend bank-app)
VERIFY_ONLY=0
[ "${1:-}" = "--verify" ] && VERIFY_ONLY=1

OBS_HEALTH=http://127.0.0.1:9092/actuator/health
APP_HEALTH=http://127.0.0.1:8080/actuator/health
UI_URL=http://127.0.0.1/obs/

# 就绪窗口与二次确认时长可压小（本机契约测试要用桩 curl 跑完超时分支）；默认值就是云端判据。
READY_TIMEOUT="${OBS_READY_TIMEOUT_SECONDS:-120}"
CONFIRM_DELAY="${OBS_READY_CONFIRM_SECONDS:-20}"

ts() { date '+%H:%M:%S'; }

state_of() { systemctl is-active "$1" 2>/dev/null || echo inactive; }

# 轮询到 UP，再等 CONFIRM_DELAY 秒二次确认
wait_up() {   # $1=名称  $2=health url  $3=超时秒
  local name="$1" url="$2" limit="${3:-120}" i=0 body
  while [ "$i" -lt "$limit" ]; do
    body=$(curl -s -m 3 "$url" 2>/dev/null)
    case "$body" in
      *'"status":"UP"'*)
        printf '[%s] %-14s UP after %ss，二次确认中（+%ss）…\n' "$(ts)" "$name" "$i" "$CONFIRM_DELAY"
        sleep "$CONFIRM_DELAY"
        body=$(curl -s -m 3 "$url" 2>/dev/null)
        case "$body" in
          *'"status":"UP"'*)
            printf '[%s] %-14s STILL_UP ✅\n' "$(ts)" "$name"
            return 0
            ;;
        esac
        printf '[%s] %-14s 二次确认失败（拿到 200 窗口后崩了）❌\n' "$(ts)" "$name"
        return 1
        ;;
    esac
    sleep 3; i=$((i + 3))
  done
  printf '[%s] %-14s 超时 %ss 未 UP ❌\n' "$(ts)" "$name" "$limit"
  return 1
}

report() {
  printf '\n================ 全栈状态 ================\n'
  printf '%-16s %-9s %-9s %s\n' UNIT ACTIVE NRESTARTS "启动时间"
  local u
  for u in "${UNITS[@]}"; do
    printf '%-16s %-9s %-9s %s\n' "$u" "$(state_of "$u")" \
      "$(systemctl show "$u" -p NRestarts --value 2>/dev/null)" \
      "$(systemctl show "$u" -p ExecMainStartTimestamp --value 2>/dev/null)"
  done
  printf '\nHTTP: obs=%s  app=%s  ui=%s\n' \
    "$(curl -s -o /dev/null -w '%{http_code}' -m 5 "$OBS_HEALTH")" \
    "$(curl -s -o /dev/null -w '%{http_code}' -m 5 "$APP_HEALTH")" \
    "$(curl -s -o /dev/null -w '%{http_code}' -m 5 "$UI_URL")"
}

echo "=== $(ts) restart-all.sh 开始（VERIFY_ONLY=$VERIFY_ONLY）==="

if [ "$VERIFY_ONLY" = "0" ]; then
  # 依赖序：Redis（obs-backend 硬依赖）→ 采集（otelcol）→ 存储（prometheus）→ 入口（nginx）
  #        → obs-backend → bank-app（被测应用，最后起，便于它一醒来就能上报）
  for u in "${UNITS[@]}"; do
    printf '[%s] restart %-14s … ' "$(ts)" "$u"
    if systemctl restart "$u" 2>/dev/null; then
      sleep 2
      echo "-> $(state_of "$u")"
    else
      echo "-> 重启命令失败（继续，但请关注下表）"
    fi
  done
fi

rc=0
wait_up obs-backend "$OBS_HEALTH" "$READY_TIMEOUT" || rc=1
wait_up bank-app    "$APP_HEALTH" "$READY_TIMEOUT" || rc=1

# ★ NRestarts 也是判据，不只是表格里给人看：Restart=always 会把"起来又崩"伪装成 active，
#   只看 is-active 与 health 都可能读到 OK。取不到数字时不猜（下表人工确认）。
for u in "${UNITS[@]}"; do
  n="$(systemctl show "$u" -p NRestarts --value 2>/dev/null)"
  case "$n" in
    ''|*[!0-9]*) printf 'NRestarts  %-14s 取不到数值，跳过该项判定\n' "$u" ;;
    0) ;;
    *) printf 'NRestarts  %-14s =%s（重启后又崩过）❌\n' "$u" "$n"; rc=1 ;;
  esac
done

report

printf '\n判定：'
[ "$rc" = "0" ] && echo "两 Java 服务均 UP 并二次确认通过" || echo "有服务未通过就绪判据，请查 /opt/bank/logs/{bank-app,obs-backend}.log"
echo "=== $(ts) restart-all.sh 结束 ==="
exit "$rc"
