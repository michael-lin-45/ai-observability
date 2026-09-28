#!/usr/bin/env bash
# 幂等地设置云端 obs-backend 的 EnvironmentFile 变量（KEY=VALUE ...）。
#
# 用法（云端 root）：
#   普通开关    bash /tmp/update-obs-env.sh OBS_AI_INSIGHTS_ENABLED=false
#   秘密（值走标准输入，不走命令行）
#               read -rs OBS_INGEST_TOKEN
#               printf '%s' "$OBS_INGEST_TOKEN" | bash /tmp/update-obs-env.sh --stdin OBS_INGEST_TOKEN
#               unset OBS_INGEST_TOKEN
#   只看变量名  bash /tmp/update-obs-env.sh --show-keys
#   上线前核对  bash /tmp/update-obs-env.sh --check OBS_INGEST_TOKEN OBS_ADMIN_BOOTSTRAP_PASSWORD
#
# 背景：/opt/bank/obs/.env 由 obs-backend.service 的 `EnvironmentFile=` 加载，
#   里面此前只有一行中文注释、**没有任何变量**。要改运行期配置的「重启回落值」，
#   就得往这里写（比改 jar 里的 application.yml 更轻，且可随时回退）。
#   ★ 该文件被 .gitignore/流程视为「部署时写入，勿入库」，不入库、只存在于服务器。
#
# 三条硬约束（0928 安全返工加入，改这个脚本前先读）：
#   1) 任何输出都不出现值。旧版会回显每条 KEY=value 并 `cat` 整个文件；这个脚本常被
#      放进 SSH 命令串里执行，stdout 于是进终端、录屏、跳板审计与运维聊天窗口
#      —— 用它设 OBS_INGEST_TOKEN 就等于把秘密复制到不控密的通道里。
#   2) 秘密不走 argv。命令行参数在 `ps` 与 shell history 里对同机其他用户可见，
#      所以设值模式对「名字像秘密的 key」只接受 --stdin。
#   3) 文件与其备份固定 0600。EnvironmentFile 本身就是明文，权限放宽即同机可读泄露。
#
# 审计纪律：变更概览刻意**不记录 key 名**（只记条数）——仓库里存在 OBS_AUDIT_EVENT
# 这类合法审计事件名，按名字记会误导「这个 key 已注入」，而注入脚本正是来补它的。
set -uo pipefail

if [ "${BASH_VERSINFO[0]:-0}" -lt 4 ]; then
  echo "ERR: 需要 bash 4+（关联数组）；当前 ${BASH_VERSION:-未知}" >&2
  exit 2
fi

ENVF="${OBS_ENV_FILE:-/opt/bank/obs/.env}"
# systemd EnvironmentFile 认的标识符形状
SECRET_KEY_RE='PASSWD|PASSWORD|PWD|SECRET|TOKEN|_KEY$|APIKEY|CREDENTIAL'

die() { echo "ERR: $1" >&2; exit "${2:-2}"; }

usage() {
  cat >&2 <<'USAGE'
用法: update-obs-env.sh [KEY=VALUE ...]
      update-obs-env.sh --stdin KEY              # 值从标准输入读（秘密必须走这条）
      update-obs-env.sh --show-keys              # 只列变量名
      update-obs-env.sh --check KEY [KEY ...]    # 只报 已设置/值为空/未设置
输出永不含值。
USAGE
}

is_valid_key() {
  # 注意：case 里是 glob，`[A-Za-z0-9_]*` 的 `*` 能吞掉任意字符（含 - 和空格），
  # 不能当正则量词用。要按「整串只含合法字符」判，得反向排除。
  case "$1" in
    '') return 1 ;;
    [!A-Za-z_]*) return 1 ;;
    *[!A-Za-z0-9_]*) return 1 ;;
  esac
  return 0
}

has_key() { grep -qE "^[[:space:]]*$1[[:space:]]*=" "$ENVF"; }

# 只返回长度，不回显任何内容
value_len_of() {
  local line
  line="$(grep -E "^[[:space:]]*$1[[:space:]]*=" "$ENVF" | tail -n 1)"
  printf '%s' "${line#*=}" | wc -c | tr -d ' '
}

list_keys() {
  grep -oE "^[[:space:]]*[A-Za-z_][A-Za-z0-9_]*[[:space:]]*=" "$1" \
    | tr -d ' \t=' | sort
}

[ $# -ge 1 ] || { usage; exit 2; }
[ -f "$ENVF" ] || die "缺少 $ENVF" 2

MODE="set"
case "$1" in
  --show-keys) MODE="show"; shift ;;
  --check)     MODE="check"; shift ;;
  --stdin)     MODE="stdin"; shift ;;
  -h|--help)   usage; exit 0 ;;
esac

pairs=()
case "$MODE" in
  show)
    echo "--- $ENVF 中的变量名（值不打印）---"
    list_keys "$ENVF"
    exit 0
    ;;
  check)
    [ $# -ge 1 ] || { usage; exit 2; }
    missing=0
    for key in "$@"; do
      is_valid_key "$key" || die "非法变量名 '$key'"
      if ! has_key "$key"; then
        echo "  未设置   $key"; missing=$((missing + 1))
      elif [ "$(value_len_of "$key")" -eq 0 ]; then
        echo "  值为空   $key"; missing=$((missing + 1))
      else
        echo "  已设置   $key"
      fi
    done
    [ "$missing" -eq 0 ] || die "$missing 项未就绪" 4
    echo "全部就绪（值未打印）"
    exit 0
    ;;
  stdin)
    [ $# -eq 1 ] || die "--stdin 只接受一个 KEY"
    key="$1"
    is_valid_key "$key" || die "非法变量名 '$key'"
    val="$(cat)"
    val="${val%$'\r'}"                       # 容忍 printf 之外手输带回车
    [ -n "$val" ] || die "标准输入为空，未写入" 2
    pairs=("$key=$val")
    ;;
  set)
    for kv in "$@"; do
      case "$kv" in
        *=*) ;;
        *) die "非法参数（应为 KEY=VALUE）" ;;
      esac
      key="${kv%%=*}"
      is_valid_key "$key" || die "非法变量名 '$key'"
      if printf '%s' "$key" | grep -qE "$SECRET_KEY_RE"; then
        die "$key 名字像秘密，不接受命令行传值：改用 --stdin $key"
      fi
    done
    pairs=("$@")
    ;;
esac

BAK="$ENVF.bak-$(date +%Y%m%d-%H%M%S)"
cp -f "$ENVF" "$BAK" || die "备份失败" 3
chmod 600 "$BAK" 2>/dev/null || true
echo "已备份 -> $BAK（0600；值不打印）"

umask 077
TMP="$(mktemp "${ENVF}.tmp.XXXXXX")" || die "无法创建临时文件" 3
cleanup() { [ -n "${TMP:-}" ] && rm -f "$TMP"; }
trap cleanup EXIT

declare -A DONE=()
while IFS= read -r line || [ -n "$line" ]; do
  rest="${line#"${line%%[![:space:]]*}"}"
  key=""
  replaced=0
  case "$rest" in
    \#* | "") ;;
    *=*) key="${rest%%=*}"; key="${key%"${key##*[![:space:]]}"}" ;;
  esac
  if [ -n "$key" ] && [ -z "${DONE[$key]+x}" ]; then
    for kv in "${pairs[@]}"; do
      if [ "${kv%%=*}" = "$key" ]; then
        printf '%s\n' "$kv" >> "$TMP" || die "写临时文件失败" 3
        DONE[$key]=1
        replaced=1
        break
      fi
    done
  fi
  [ "$replaced" -eq 1 ] && continue
  printf '%s\n' "$line" >> "$TMP" || die "写临时文件失败" 3
done < "$BAK"

for kv in "${pairs[@]}"; do
  key="${kv%%=*}"
  [ -n "${DONE[$key]+x}" ] && continue
  printf '%s\n' "$kv" >> "$TMP" || die "写临时文件失败" 3
done

changed=0
for kv in "${pairs[@]}"; do
  if grep -qxF "$kv" "$BAK"; then
    echo "  未变化（1 项）"
  else
    changed=$((changed + 1))
  fi
done

chmod 600 "$TMP" 2>/dev/null || true
mv -f "$TMP" "$ENVF" || die "替换 $ENVF 失败" 3
TMP=""

echo "本次变更 ${changed} 项（key 名与值均不打印，见上表纪律）"
echo "--- $ENVF 现状（仅变量名）---"
list_keys "$ENVF"
echo "--- 生效方式：systemctl restart obs-backend ---"
