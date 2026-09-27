#!/usr/bin/env bash
# 云端：只换 observability-backend.jar 并重启（不重建 bundle、不迁 schema）
#
# 用法（云端 root）：bash /tmp/obs-jar-swap.sh
#   ★ 由 scripts/deploy/deploy-obs-backend-jar.py 上传后调用，勿单独手工跑。
#   ★ 走 /tmp 而非 /opt/bank/incoming：后者是 root:root 755，ubuntu 无法直接 scp 写入。
#
# 为什么可以不迁 schema：本次改动只涉及 TraceQueryService 的常量/候选池上限与 javadoc，
#   实体与 repository 一行未动 ⇒ 库结构与新 jar 自洽（对比 redeploy.sh v3 的场景：
#   新 jar 实体多一列而 sql.init.mode=never + ddl-auto=none ⇒ 崩溃循环且不报错）。
#   若将来 obs 改动触及实体，必须改走 redeploy.sh / migrate-obs-schema.sh。
#
# ★ 就绪判据：禁止"health==200 单判"——历史故障里崩溃前存在约 16s 的 200 窗口，
#   故此处「轮询到 UP」之后必须再等 20s 二次确认，并且失败即自动回滚旧 jar。
set -uo pipefail

NEW=/tmp/observability-backend-new.jar
TARGET=/opt/bank/obs/observability-backend.jar
TS=$(date +%Y%m%d-%H%M%S)
BAK=$TARGET.bak-jar-$TS
LOG=/opt/bank/logs/obs-backend.log

is_up() {  # stdout: YES / NO
  body=$(curl -s -m 5 http://127.0.0.1:9092/actuator/health || true)
  case "$body" in
    *'"status":"UP"'*) echo YES ;;
    *) echo NO ;;
  esac
}

rollback() {
  echo "ROLLBACK: 用旧 jar 回滚并重启"
  cp -f "$BAK" "$TARGET"
  chown appuser:appuser "$TARGET"
  systemctl restart obs-backend
  for i in $(seq 1 40); do
    [ "$(is_up)" = YES ] && { echo "ROLLBACK_OK (${i}s)"; return 0; }
    sleep 1
  done
  echo "ROLLBACK_FAILED"
  return 1
}

echo "=== [0/6] 前置检查 ==="
[ -f "$NEW" ] || { echo "FAIL_PRECOND: 新 jar 不存在 $NEW"; exit 2; }
ls -l "$NEW"
echo "  当前 jar: $(ls -l "$TARGET" | awk '{print $5" bytes "$6" "$7" "$8}')"

echo "=== [1/6] 备份旧 jar ==="
cp -f "$TARGET" "$BAK" || { echo "FAIL_BACKUP"; exit 3; }
echo "  bak=$BAK ($(du -h "$BAK" | cut -f1))"

echo "=== [2/6] 安装新 jar ==="
install -o appuser -g appuser -m 644 "$NEW" "$TARGET" || { echo "FAIL_INSTALL"; exit 4; }
ls -l "$TARGET"

echo "=== [3/6] 记录重启前日志行数（便于只看本轮）==="
BEFORE=$(wc -l < "$LOG" 2>/dev/null || echo 0)
echo "  before_lines=$BEFORE"

echo "=== [4/6] 重启 obs-backend ==="
systemctl restart obs-backend
echo "  restart_rc=$?"

echo "=== [5/6] 就绪轮询（/actuator/health -> UP，最长 90s）==="
UP=0
for i in $(seq 1 90); do
  if [ "$(is_up)" = YES ]; then UP=1; echo "  UP after ${i}s"; break; fi
  sleep 1
done
if [ "$UP" != 1 ]; then
  echo "FAIL_NOT_UP (90s 内未 UP)"
  rollback || true
  exit 5
fi

echo "=== [6/6] 二次确认：再等 20s，必须仍然 UP ==="
sleep 20
if [ "$(is_up)" != YES ]; then
  echo "FAIL_FLAPPED（UP 后 20s 内掉下去 ⇒ 疑似崩溃循环）"
  rollback || true
  exit 6
fi
echo "  STILL_UP"

echo "=== 本轮新增日志（异常扫描）==="
tail -n +$((BEFORE + 1)) "$LOG" 2>/dev/null | grep -iE "ERROR|Exception|Caused by|Started ObservabilityBackend|Tomcat started" | tail -n 20 || true
grep -c "Started Observability" "$LOG" 2>/dev/null | sed 's/^/  Started 累计次数=/'

echo "SWAP_OK bak=$BAK"
