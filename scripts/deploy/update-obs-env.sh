#!/usr/bin/env bash
# 幂等地设置云端 obs-backend 的 EnvironmentFile 变量（KEY=VALUE ...）。
#
# 用法（云端 root）：bash /tmp/update-obs-env.sh OBS_AI_INSIGHTS_ENABLED=false
#
# 背景：/opt/bank/obs/.env 由 obs-backend.service 的 `EnvironmentFile=` 加载，
#   里面目前只有一行中文注释、**没有任何变量**。要改运行期配置的「重启回落值」，
#   就得往这里写（比改 jar 里的 application.yml 更轻，且可随时回退）。
#   ★ 该文件被 .gitignore/流程视为「部署时写入，勿入库」，不入库、只存在于服务器。
#
# 行为：先备份 → 已存在同名 key 就原地改值、不存在就追加 → 打印前后对照。
set -uo pipefail

ENVF=/opt/bank/obs/.env
[ -f "$ENVF" ] || { echo "ERR: 缺少 $ENVF"; exit 2; }
[ $# -ge 1 ] || { echo "ERR: 至少给一个 KEY=VALUE"; exit 2; }

BAK="$ENVF.bak-$(date +%Y%m%d-%H%M%S)"
cp -f "$ENVF" "$BAK" || { echo "ERR: 备份失败"; exit 3; }
echo "已备份 -> $BAK"

for kv in "$@"; do
  case "$kv" in
    *=*) ;;
    *) echo "ERR: 非法参数 '$kv'（应为 KEY=VALUE）"; exit 2 ;;
  esac
  key="${kv%%=*}"
  val="${kv#*=}"
  case "$key" in
    [A-Za-z_]*) ;;
    *) echo "ERR: 非法变量名 '$key'"; exit 2 ;;
  esac
  if grep -qE "^[[:space:]]*${key}=" "$ENVF"; then
    sed -i -E "s|^[[:space:]]*${key}=.*|${key}=${val}|" "$ENVF"
    echo "  更新 ${key}=${val}"
  else
    printf '%s=%s\n' "$key" "$val" >> "$ENVF"
    echo "  追加 ${key}=${val}"
  fi
done

echo "--- 当前 $ENVF ---"
cat "$ENVF"
echo "--- 生效方式：systemctl restart obs-backend ---"
