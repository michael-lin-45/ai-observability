#!/bin/bash
# D1 · dump Dify PostgreSQL 四表结构（回填 schema_check.py 的唯一依据）
#
# 背景：Dify 的 DB schema 每 4-7 周漂移（73 §8），所以我们既锁服务端版本，也必须在
#       启动时校验物理 schema。首版 schema_check.py 的列名是"语义候选"，PROVISIONAL=True；
#       本脚本产出的就是把它定死所需的实测数据。
#
# ★ 2026-10-05 实例（1.17.1）实测后固化的两条：
#   ① 表由 api 的 alembic 迁移创建，而 1.17.x 的 /entrypoint.sh 只在
#      MIGRATION_ENABLED == "true" 时才跑 `flask upgrade-db`。漏设该变量时容器照样起、
#      日志照样干净，但迁移被**静默跳过**、四表永不创建。所以本脚本**自己补迁移**：
#      发现表缺失就用一次性 `MODE=migration` 容器跑（entrypoint 跑完 exit 0，不常驻占内存）。
#   ② 若目标机是共享主机（上面还跑着别的服务），本脚本只碰 db 与那个一次性容器，
#      不重启任何服务、不新增常驻进程。
#
# 用法（在目标机仓库根目录）：
#   bash scripts/dify-lighthouse/dump-schema.sh
#   bash scripts/dify-lighthouse/dump-schema.sh > /tmp/dify-schema-$(date +%F).txt
#
# 退出码：0 = 四表齐全；1 = 仍缺表（迁移失败，看步骤 1 输出）
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
ENV_FILE="${REPO_ROOT}/demo/credit-mall-dify/.env"
COMPOSE_FILE="${REPO_ROOT}/demo/credit-mall-dify/docker-compose.dify.yml"
TABLES="messages message_feedbacks workflow_node_executions workflow_runs"

[ -f "$ENV_FILE" ] || { echo "缺 ${ENV_FILE}，先跑 bootstrap.sh"; exit 1; }
[ -f "$COMPOSE_FILE" ] || { echo "缺 ${COMPOSE_FILE}"; exit 1; }

dc() { docker compose --env-file "$ENV_FILE" -f "$COMPOSE_FILE" "$@"; }

table_count() {
  dc exec -T db psql -U dify -d dify -tA -c \
    "SELECT count(*) FROM pg_tables WHERE schemaname='public'
       AND tablename IN ('messages','message_feedbacks','workflow_node_executions','workflow_runs');" \
    2>/dev/null | tr -d '\r ' || echo 0
}

echo "=============================================================="
echo "D1 · Dify PG schema dump   $(date -Iseconds)"
echo "=============================================================="

echo
echo "--- 0. db 是否就绪 ---"
if [ -z "$(dc ps -q --status running db 2>/dev/null)" ]; then
  echo "    [!!] db 没在跑。先起："
  echo "         docker compose --env-file demo/credit-mall-dify/.env \\"
  echo "           -f demo/credit-mall-dify/docker-compose.dify.yml up -d db redis"
  exit 1
fi
echo "    [ok] db 运行中"

N="$(table_count)"
if [ "${N:-0}" != "4" ]; then
  echo
  echo "--- 1. 四表不全（当前 ${N:-0}/4）⇒ 用一次性 MODE=migration 容器补迁移 ---"
  echo "    说明：1.17.x 只在 MIGRATION_ENABLED=true 时才迁移（compose 已设）。"
  echo "          该容器跑完即退，不会常驻。首次若需拉 api 镜像（约 4GB）会比较久。"
  dc run --rm -e MODE=migration api
fi

echo
echo "--- 2. 实例版本（须落在 >=1.17,<1.18）---"
dc exec -T db psql -U dify -d dify -c "SELECT version();" 2>/dev/null | head -3 || true

echo
echo "--- 3. alembic 迁移版本 ---"
dc exec -T db psql -U dify -d dify -tA -c "SELECT version_num FROM alembic_version;" 2>&1 \
  | tr -d '\r' | sed 's/^/    /'

echo
echo "--- 4. 四表逐列清单（喂给 schema_check.py 的原始数据）---"
echo "    格式: table | column | type | nullable | ordinal"
dc exec -T db psql -U dify -d dify -A -F' | ' -c "
SELECT table_name, column_name, data_type, is_nullable, ordinal_position
  FROM information_schema.columns
 WHERE table_schema='public'
   AND table_name IN ('messages','message_feedbacks','workflow_node_executions','workflow_runs')
 ORDER BY table_name, ordinal_position;" | tr -d '\r' | sed 's/^/    /'

echo
echo "--- 5. 每表详情（\\d+，含索引与注释）---"
for t in $TABLES; do
  echo "### ${t}"
  dc exec -T db psql -U dify -d dify -c "\\d+ ${t}" 2>&1 | tr -d '\r' | sed 's/^/    /'
  echo
done

echo "--- 6. 每表列数汇总 ---"
dc exec -T db psql -U dify -d dify -A -F' | ' -c "
SELECT table_name, count(*) AS cols
  FROM information_schema.columns
 WHERE table_schema='public'
   AND table_name IN ('messages','message_feedbacks','workflow_node_executions','workflow_runs')
 GROUP BY table_name
 ORDER BY table_name;" | tr -d '\r' | sed 's/^/    /'

echo
echo "--- 7. 只读账号能否读真实表（DFY2 权限闸门）---"
echo "    （返回数字=可读；permission denied=需补 GRANT SELECT）"
dc exec -T db psql -U dify_readonly -d dify -tA -c "SELECT count(*) FROM messages;" 2>&1 \
  | head -2 | sed 's/^/    /'

echo
if [ "$(table_count)" != "4" ]; then
  echo "结论：四表仍不齐 —— 迁移未成功，看上面步骤 1 的输出。"
  exit 1
fi
echo "结论：四表齐全。用上面的列清单回填 dify_obs_exporter/schema_check.py，并把 PROVISIONAL 改为 False。"
echo "      ★ 回填后必须重跑：cd adapters/dify-db-exporter && python -m unittest discover -s tests"
