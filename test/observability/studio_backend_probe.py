"""openJiuwen agent-studio 后端轨 A 探针（`SP-A`..`SP-H` 检查点载体，0927 测试件第十一节）。

这个脚本**不能**证明生产可得性，只可能产出 `BACKEND_PROBE_PASS` / `BACKEND_PROBE_FAIL` /
`BLOCKED` / `NOT_RUN`，因为三条结构性事实（`00` R-42，随每次输出一起打印）：轨 A 低码工作流的
节点级证据在 `workflow_execution` 加 `workflow_execution_details`，**一行 `trace_detail` 都不写**；
轨 A 样本 `mode` 恒 0，我方生产口径闸门 `mode == 1` 会全量拒收；`workflow_execution` 没有
`conversation_id` 列 ⇒ 会话关联按 `WAITING_SOURCE` 记，不得用 `trace_id` 或 `business_id` 猜。
不启前端 ⇒ 结论永远不等于二期 `OJ-STUDIO-01..06` 六条签收。

脚本自身不装依赖、不启后端、不跑评测：只做环境体检、按步骤生成可复制命令与留证骨架，
只有显式给了 `--base-url`（且基址在 localhost 白名单内）与 `--token-env` 时才发请求。
上游仓一律只读；任何写盘只进 `tmp/test/studio-probe/`。

用法（全局选项放子命令之前）::

    python test/observability/studio_backend_probe.py preflight
    python test/observability/studio_backend_probe.py plan
    python test/observability/studio_backend_probe.py --upstream D:/GitHub/agent-studio snapshot
    python test/observability/studio_backend_probe.py probe --base-url http://127.0.0.1:8000

退出码：`0` 全通过 / `1` 有 FAIL / `2` BLOCKED 或 NOT_RUN / `3` 用法错误。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import asdict, dataclass
from datetime import datetime
from pathlib import Path
from typing import Any

# 探针要当提交前检查用：GBK 控制台下打印 ⇒ 这类字符会先崩在编码上，判据反而看不到
for _stream in (sys.stdout, sys.stderr):
    if hasattr(_stream, "reconfigure"):
        _stream.reconfigure(encoding="utf-8", errors="replace")

REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_OUT_DIR = REPO_ROOT / "tmp" / "test" / "studio-probe"
DEFAULT_UPSTREAM = Path(os.environ.get("STUDIO_UPSTREAM", "D:/GitHub/agent-studio"))
MIN_PYTHON = (3, 11, 4)

EXIT_OK = 0
EXIT_FAIL = 1
EXIT_BLOCKED = 2
EXIT_USAGE = 3

PROBE_PASS = "BACKEND_PROBE_PASS"
PROBE_FAIL = "BACKEND_PROBE_FAIL"
BLOCKED = "BLOCKED"
NOT_RUN = "NOT_RUN"

# 判读证据的人（含后续 agent）最常犯的错就是按 Agent 轨查工作流表，所以口径随输出强制带出。
TRACK_A_CAVEATS = [
    "工作流轨不写 trace_detail：载体是 workflow_execution + workflow_execution_details"
    "（invoke_id、parent_invoke_id、child_invokes_id、component_type、inputs、outputs、"
    "start_time、end_time）。查不到 trace_detail 是我方读错表，不等于上游缺节点级事实。",
    "轨 A 的 mode 恒 0（列默认 0、执行链无赋值、trace_summary 搬运写 mode=wf_exec.mode or 0）"
    "⇒ 生产口径闸门 mode==1 全量拒收；BACKEND_PROBE_PASS 不得写成生产可度量。",
    "轨 A 无 conversation_id 列，trace_summary.inputs 系工作流入参原样搬运"
    "⇒ 会话关联记 WAITING_SOURCE，禁止改用 trace_id 或 business_id 猜。",
    "不启动 Studio 前端（无 vite dev、无 build）⇒ 只可能签 BACKEND_PROBE_*，"
    "不得写成 OJ-STUDIO-01..06 六条签收。",
    "导入会重生成节点 ID：workflow_id 与 node ID 一律回读导入响应，不得沿用导出件旧 ID。",
    "登录限流 10 次/60s/IP：撞 429 按 BLOCKED 记并给等待窗口，不算 FAIL。",
]

TRACK_TABLES = {
    "workflow": ["workflow_execution", "workflow_execution_details"],
    "agent": ["trace_summary", "trace_detail"],
}

#: INDEX_MANAGER_TYPE 的代码默认值与 .env.example:149 不一致，是启动硬伤，必须实测核。
CODE_DEFAULTS = {"INDEX_MANAGER_TYPE": "milvus", "HOST": "0.0.0.0", "BACKEND_PORT": "8000"}

NON_SECRET_KEYS = {
    "DB_TYPE", "INDEX_MANAGER_TYPE", "HOST", "BACKEND_PORT",
    "SQLITE_DB_PATH", "OPS_SQLITE_DB", "AGENT_SQLITE_DB",
}
SECRET_NAME = re.compile(
    r"(token|secret|password|passwd|pwd|api[_-]?key|credential|access[_-]?key|private[_-]?key"
    r"|dsn|connection[_-]?string)", re.I)
_ENV_LINE = re.compile(r"^\s*(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$")

_BEARER = re.compile(r"(Bearer\s+)(?!\[REDACTED\]|\$\{)[A-Za-z0-9\-._~+/=]{8,}")
_BASIC = re.compile(r"(Basic\s+)(?!\[REDACTED\]|\$\{)[A-Za-z0-9+/]{8,}={0,2}")
_SECRET_ASSIGN = re.compile(
    r"((?:access_token|refresh_token|password|passwd|secret|api[_-]?key|credential)s?"
    r"(?:\"|')?\s*[:=]\s*)(?!\[REDACTED\]|\$\{|\"\$\{|'\$\{)(\"[^\"]*\"|'[^']*'|[^\s,;&]{4,})",
    re.I)
_URL_CREDENTIALS = re.compile(r"(//)[^/\s:@]+:[^@\s]+@")

PLACEHOLDER_TOKENS = {"[REDACTED]", "${OBS_PROBE_TOKEN}", "${OBS_PROBE_TOKEN_INPUT}",
                      "${OBS_PROBE_USER}", "$OBS_PROBE_TOKEN"}


@dataclass
class Finding:
    checkpoint: str
    subject: str
    verdict: str
    detail: str
    unblock: str = ""


def redact(text: str) -> str:
    """落盘与打印前的最后一道：token、口令、URL 内嵌凭据一律换成 [REDACTED]，且幂等。"""
    out = _BEARER.sub(lambda m: m.group(1) + "[REDACTED]", text)
    out = _BASIC.sub(lambda m: m.group(1) + "[REDACTED]", out)
    out = _SECRET_ASSIGN.sub(lambda m: m.group(1) + "[REDACTED]", out)
    return _URL_CREDENTIALS.sub(r"\1[REDACTED]@", out)


def column_status(exists: bool, column_count: int) -> str:
    """SP-G 要求区分“表不存在”与“列为空”，两者解除条件完全不同。"""
    if not exists:
        return "TABLE_ABSENT"
    if column_count == 0:
        return "COLUMNS_EMPTY"
    return "PRESENT"


# --------------------------------------------------------------------------
# 通用工具
# --------------------------------------------------------------------------


def _run(cmd: list[str], cwd: Path | None = None, timeout: int = 20) -> tuple[int, str, str]:
    try:
        done = subprocess.run(cmd, cwd=str(cwd) if cwd else None, capture_output=True,
                              text=True, encoding="utf-8", errors="replace", timeout=timeout)
        return done.returncode, (done.stdout or "").strip(), (done.stderr or "").strip()
    except (OSError, subprocess.SubprocessError) as exc:
        return 127, "", f"{type(exc).__name__}: {exc}"


def _stamp() -> str:
    return datetime.now().strftime("%Y%m%dT%H%M%S%f")


def _within(child: Path, parent: Path) -> bool:
    try:
        child.relative_to(parent)
        return True
    except ValueError:
        return False


def resolve_out_dir(raw: str | None) -> Path:
    """写盘白名单：本仓 tmp/ 之下或系统临时目录，杜绝把探针产物写进上游仓。"""
    resolved = (Path(raw) if raw else DEFAULT_OUT_DIR).expanduser().resolve()
    allowed = [(REPO_ROOT / "tmp").resolve(), Path(tempfile.gettempdir()).resolve()]
    # A disposable checkout can itself live under TEMP. Its source tree remains off limits.
    if _within(resolved, REPO_ROOT) and not _within(resolved, REPO_ROOT / "tmp"):
        raise SystemExit("--out-dir 不能写入本仓源码目录")
    if not any(_within(resolved, base) for base in allowed):
        raise SystemExit(f"--out-dir 必须落在 {allowed[0]} 或 {allowed[1]} 之下，拒绝 {resolved}")
    return resolved


def write_evidence(out_dir: Path, kind: str, payload: dict[str, Any]) -> Path:
    out_dir.mkdir(parents=True, exist_ok=True)
    path = out_dir / f"{kind}.{_stamp()}.json"
    path.write_text(redact(json.dumps(payload, ensure_ascii=False, indent=2)) + "\n", encoding="utf-8")
    return path


def upstream_env_candidates(upstream: Path) -> list[Path]:
    # core/config.py:104-107 的 env_file="../.env" 相对 CWD(=backend)，等价于仓库根 .env；
    # openjiuwen_studio/main.py:17-18 又显式 load 同一份 ⇒ 只认这两个落点。
    return [upstream / ".env", upstream / "backend" / ".env"]


def load_env(upstream: Path) -> tuple[dict[str, str], list[dict[str, Any]], list[Path]]:
    """只回读非秘密键的值；秘密键仅登记“存在且是否有值”，值本体永不离开解析函数。"""
    values: dict[str, str] = {}
    listing: list[dict[str, Any]] = []
    seen: set[str] = set()
    for path in upstream_env_candidates(upstream):
        if not path.is_file():
            continue
        for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
            match = _ENV_LINE.match(line)
            if not match:
                continue
            key = match.group(1)
            value = re.sub(r"\s+#.*$", "", match.group(2).strip()).strip().strip('"').strip("'")
            if key not in seen:
                seen.add(key)
                listing.append({"name": key, "has_value": bool(value),
                                "secret_like_name": bool(SECRET_NAME.search(key)),
                                "value_reported": key in NON_SECRET_KEYS,
                                "source": path.name})
            if key in NON_SECRET_KEYS and not SECRET_NAME.search(key):
                values.setdefault(key, value)
    return values, listing, [p for p in upstream_env_candidates(upstream) if p.is_file()]


def resolve_key(name: str, env_values: dict[str, str]) -> tuple[str, str]:
    if os.environ.get(name):
        return os.environ[name], "process-env"
    if env_values.get(name):
        return env_values[name], "upstream-env-file"
    if name in CODE_DEFAULTS:
        return CODE_DEFAULTS[name], "code-default"
    return "", "unset"


def example_keys(upstream: Path) -> list[str]:
    example = upstream / ".env.example"
    if not example.is_file():
        return []
    return [m.group(1) for line in
            example.read_text(encoding="utf-8", errors="replace").splitlines()
            if (m := _ENV_LINE.match(line))]


def read_index_manager_default(upstream: Path) -> str:
    src = upstream / "backend" / "openjiuwen_studio" / "memory_engine_start.py"
    if not src.is_file():
        return ""
    match = re.search(r'os\.getenv\(\s*"INDEX_MANAGER_TYPE"\s*,\s*"([^"]*)"',
                      src.read_text(encoding="utf-8", errors="replace"))
    return match.group(1) if match else ""


def git_state(upstream: Path) -> dict[str, str]:
    code, head, _ = _run(["git", "-C", str(upstream), "rev-parse", "--short", "HEAD"])
    _, shallow, _ = _run(["git", "-C", str(upstream), "rev-parse", "--is-shallow-repository"])
    _, branch, _ = _run(["git", "-C", str(upstream), "rev-parse", "--abbrev-ref", "HEAD"])
    return {"commit": head if code == 0 else "", "branch": branch,
            "shallow": shallow or "unknown",
            "grafted": str((upstream / ".git" / "shallow").is_file()).lower()}


def python_version(binary: str) -> tuple[str, tuple[int, ...]]:
    code, out, _ = _run([binary, "-c",
                         "import sys;print('.'.join(map(str,sys.version_info[:3])))"])
    if code != 0:
        return "", ()
    return out, tuple(int(x) for x in out.split(".")[:3] if x.isdigit())


# --------------------------------------------------------------------------
# preflight
# --------------------------------------------------------------------------


def preflight_findings(args: argparse.Namespace) -> list[Finding]:
    findings: list[Finding] = []
    upstream = Path(args.upstream).expanduser()

    label, version = python_version(args.python_bin)
    requirement = ".".join(map(str, MIN_PYTHON))
    if not version:
        findings.append(Finding("SP-A", "python-runtime", BLOCKED,
                                f"无法执行候选解释器 {args.python_bin}",
                                "用 --python-bin 指定可运行的解释器"))
    elif version >= MIN_PYTHON:
        findings.append(Finding("SP-A", "python-runtime", PROBE_PASS,
                                f"{label} >= {requirement}"))
    else:
        findings.append(Finding("SP-A", "python-runtime", BLOCKED,
                                f"{label} < {requirement}（backend/pyproject.toml:9 requires-python）",
                                "装 Python >= 3.11.4 并用 --python-bin 指向它"))

    uv_path = shutil.which("uv")
    findings.append(Finding("SP-A", "uv-cli", PROBE_PASS if uv_path else BLOCKED,
                            f"uv = {uv_path or '缺失'}（包管理走 uv，脚本不代为安装）",
                            "" if uv_path else "先装 uv 再跑 SP-A"))

    if not upstream.is_dir():
        findings.append(Finding("SP-A", "upstream-repo", BLOCKED, f"上游路径不存在：{upstream}",
                                "把 agent-studio（develop @ ba3826e，浅克隆）放到该路径，"
                                "或用 --upstream 传入实际位置；证据四元组必须含 commit"))
        findings.append(Finding("SP-G", "sqlite-schema", NOT_RUN,
                                "上游缺失 ⇒ 取不到 sqlite 库文件", "先解除 SP-A 的 upstream-repo"))
        return findings

    state = git_state(upstream)
    findings.append(Finding("SP-A", "upstream-commit",
                            PROBE_PASS if state["commit"] else BLOCKED,
                            f"四元组 agent-studio @ {state['branch'] or 'detached'} @ "
                            f"{state['commit'] or '取不到'} @ shallow={state['shallow']} "
                            f"grafted={state['grafted']}",
                            "" if state["commit"] else "确认 --upstream 是 git 仓且可执行 git rev-parse"))

    locks = [p for p in (upstream / "backend" / "uv.lock", upstream / "uv.lock",
                         upstream / "backend" / "requirements.txt",
                         upstream / "requirements.txt") if p.is_file()]
    findings.append(Finding("SP-A", "dependency-reproducibility",
                            PROBE_PASS if locks else BLOCKED,
                            f"锁文件命中 {len(locks)} 个（上游实测 0 ⇒ 依赖不可复现）",
                            "" if locks else "SP-A 证据必须记 uv sync 退出码与解析到的包版本"))

    env_values, listing, env_paths = load_env(upstream)
    process_keys = ("DB_TYPE", "INDEX_MANAGER_TYPE", "SQLITE_DB_PATH", "OPS_SQLITE_DB", "AGENT_SQLITE_DB", "SECRET_KEY", "SERVER_AES_MASTER_KEY_ENV")
    effective_process_config = all(os.environ.get(key) for key in process_keys)
    if env_paths:
        empties = ", ".join(i["name"] for i in listing if not i["has_value"]) or "无"
        findings.append(Finding("SP-A", "env-file", PROBE_PASS,
                                f"存在 {', '.join(p.as_posix() for p in env_paths)}；"
                                f"键名 {len(listing)} 个：" + ", ".join(i["name"] for i in listing) +
                                f"；空值键：{empties}（只报键名与是否为空，绝不报值）"))
    elif effective_process_config:
        findings.append(Finding("SP-A", "env-file", PROBE_PASS,
                                "无 .env，但必需进程配置完整（仅报告键名，不记录值）：" + ", ".join(process_keys)))
    else:
        findings.append(Finding("SP-A", "env-file", BLOCKED,
                                f"{(upstream / '.env').as_posix()} 与 backend/.env 均不存在"
                                f"（只有 .env.example，实测键名 {len(example_keys(upstream))} 个）",
                                "复制 .env.example 为 .env，设 DB_TYPE=sqlite 与 INDEX_MANAGER_TYPE=chroma；"
                                "口令与密钥只走环境变量注入，不写进文件"))

    index_value, index_source = resolve_key("INDEX_MANAGER_TYPE", env_values)
    code_default = read_index_manager_default(upstream)
    findings.append(Finding("SP-A", "INDEX_MANAGER_TYPE",
                            PROBE_PASS if index_value == "chroma" else BLOCKED,
                            f"解析值 {index_value or 'unset'}（来源 {index_source}；代码默认 "
                            f"{code_default or CODE_DEFAULTS['INDEX_MANAGER_TYPE']}）"
                            "⇒ MemoryEngineManager.init() 无 try/except",
                            "" if index_value == "chroma"
                            else "显式设 INDEX_MANAGER_TYPE=chroma，否则后端起不来（SP-A 硬前提）"))

    db_value, db_source = resolve_key("DB_TYPE", env_values)
    findings.append(Finding("SP-A", "DB_TYPE",
                            PROBE_PASS if db_value in {"sqlite", "mysql", "none"} else BLOCKED,
                            f"解析值 {db_value or 'unset'}（来源 {db_source}）；"
                            "方言只支持 mysql/sqlite/none，无 PostgreSQL",
                            "" if db_value in {"sqlite", "mysql", "none"}
                            else "轨 A 用 DB_TYPE=sqlite，并同时配 SQLITE_DB_PATH、"
                                 "OPS_SQLITE_DB、AGENT_SQLITE_DB"))

    logs_run = upstream / "backend" / "logs" / "run"
    findings.append(Finding("SP-A", "logs-run",
                            PROBE_PASS if logs_run.is_dir() else BLOCKED,
                            f"{logs_run.as_posix()} 存在={logs_run.is_dir()}"
                            "（conf/config.yaml:9,31-43 是硬前提，且 CWD 必须是 backend/）",
                            "" if logs_run.is_dir() else "mkdir -p backend/logs backend/logs/run"))

    for key in ("SQLITE_DB_PATH", "OPS_SQLITE_DB", "AGENT_SQLITE_DB"):
        value, _ = resolve_key(key, env_values)
        findings.append(Finding("SP-G", f"sqlite-config:{key}",
                                PROBE_PASS if value else NOT_RUN,
                                f"{key} {'已配置' if value else '未配置'}"
                                "（snapshot 需要它来定位只读库文件）",
                                "" if value
                                else "跑通 SP-A 后由后端生成库，或给 snapshot 显式传 --agent-db/--ops-db"))

    findings.append(Finding("SP-C", "local-fixture", NOT_RUN,
                            "轨 A 的 http 节点只允许指向探针自建的本地只读 fixture（127.0.0.1 白名单）；"
                            "本脚本不启动任何服务",
                            "按 plan 第 8 步自建 fixture，再给 probe 传 --fixture-url"))
    return findings


# --------------------------------------------------------------------------
# plan
# --------------------------------------------------------------------------


def plan_commands(upstream: Path) -> list[str]:
    """按 SP-A..SP-H 顺序的可复制命令：全占位变量、无真实凭据、无被忽略的端口参数。"""
    backend = (upstream / "backend").as_posix()
    return [
        "# SP-A 环境与启动。CWD 必须是 backend/：core/config.py 的 env_file 相对 CWD 解析",
        f"cd {backend}",
        "uv venv .venv --python 3.11",
        "# 上游无锁文件 ⇒ 必须留证：sync 退出码 + 解析到的包版本",
        "uv sync; echo \"uv-sync-exit=$?\"",
        "uv pip list > \"${OBS_PROBE_EVIDENCE_DIR}/resolved-packages.txt\"",
        "# 首启靠 create_all 建表；官方只要求 stamp，不要求 upgrade",
        "alembic -n alembic_sqlite_agent stamp head",
        "alembic -n alembic_sqlite_ops stamp head",
        "mkdir -p logs logs/run",
        "# INDEX_MANAGER_TYPE 代码默认 milvus 而 .env.example 写 chroma ⇒ 不显式设 chroma 起不来",
        "# main() 不解析 argv（Dockerfile 里的端口参数会被忽略）⇒ 端口只能走 BACKEND_PORT",
        "DB_TYPE=sqlite SQLITE_DB_PATH=data/databases OPS_SQLITE_DB=ops.db "
        "AGENT_SQLITE_DB=agent.db INDEX_MANAGER_TYPE=chroma HOST=127.0.0.1 BACKEND_PORT=8000 "
        "python main.py",
        "curl -q --noproxy \"*\" -s http://127.0.0.1:8000/api/health",
        "",
        "# SP-C 自建本地只读 fixture：轨 A http 节点唯一允许的目标（白名单仅 127.0.0.1）",
        "mkdir -p \"${OBS_PROBE_EVIDENCE_DIR}/fixture\"",
        "printf '{\"fixture\":\"readonly-echo\"}' > \"${OBS_PROBE_EVIDENCE_DIR}/fixture/echo.json\"",
        "python -m http.server 8799 --bind 127.0.0.1 "
        "--directory \"${OBS_PROBE_EVIDENCE_DIR}/fixture\"",
        "",
        "# SP-B 认证 + 导入。OAuth2 表单字段 username，password 可空；",
        "# routers/auth.py:34-71 legacy 路径不校验密码且用户不存在即自动注册并建 space",
        "# 登录限流 10 次/60s/IP ⇒ 反复重跑会撞 429，按 BLOCKED 记",
        "# 关闭跟踪和自动导出。口令与令牌仅通过内建 printf 和管道传递。",
        "set +x",
        "set +a",
        "unset OBS_PROBE_TOKEN OBS_PROBE_TOKEN_INPUT",
        "IFS= read -r -s OBS_PROBE_TOKEN_INPUT",
        "IFS= read -r OBS_PROBE_TOKEN < <(printf '%s' \"$OBS_PROBE_TOKEN_INPUT\" | curl -q --noproxy \"*\" -fsS -X POST http://127.0.0.1:8000/api/v1/auth/login --data-urlencode \"username=${OBS_PROBE_USER}\" --data-urlencode password@- | python -c 'import json,re,sys; t=json.load(sys.stdin).get(\"access_token\"); isinstance(t,str) and re.fullmatch(r\"[A-Za-z0-9._~+/-]+=*\",t) or sys.exit(1); print(t)') || exit 1",
        "unset OBS_PROBE_TOKEN_INPUT",
        "probe_curl() { printf '%s\\n' \"Authorization: Bearer ${OBS_PROBE_TOKEN}\" | curl -q -H @- --noproxy \"*\" \"$@\"; }",
        "probe_curl -s "
        "http://127.0.0.1:8000/api/v1/spaces/",
        "probe_curl -s -X POST "
        "-F \"file=@${OBS_PROBE_DSL_FILE}\" -F \"space_id=${OBS_PROBE_SPACE_ID}\" "
        "-F \"validate_strict=false\" http://127.0.0.1:8000/api/v1/workflows/import",
        "# 正例的 workflow_id 必须从导入响应回读：导入会重生成节点 ID，不得沿用导出件旧 ID",
        "# 负例一：未认证",
        "curl -q --noproxy \"*\" -s -o /dev/null -w 'unauth=%{http_code}\\n' -X POST "
        "-F \"file=@${OBS_PROBE_DSL_FILE}\" -F \"space_id=${OBS_PROBE_SPACE_ID}\" "
        "http://127.0.0.1:8000/api/v1/workflows/import",
        "# 负例二：缺 space_id",
        "probe_curl -s -o /dev/null -w 'nospace=%{http_code}\\n' -X POST -F \"file=@${OBS_PROBE_DSL_FILE}\" "
        "http://127.0.0.1:8000/api/v1/workflows/import",
        "# 负例三：畸形 DSL 配 validate_strict=true，严格校验不得静默放行",
        "probe_curl -s -X POST "
        "-F \"file=@${OBS_PROBE_MALFORMED_DSL_FILE}\" -F \"space_id=${OBS_PROBE_SPACE_ID}\" "
        "-F \"validate_strict=true\" http://127.0.0.1:8000/api/v1/workflows/import",
        "",
        "# SP-D 条件为真：SSE 执行。ExecuteParas = space_id/id/version/conversation_id/inputs",
        "probe_curl -sN -X POST "
        "-H \"Content-Type: application/json\" "
        "-d '{\"space_id\":\"${OBS_PROBE_SPACE_ID}\",\"id\":\"${OBS_PROBE_WORKFLOW_ID}\","
        "\"version\":\"${OBS_PROBE_WORKFLOW_VERSION}\","
        "\"conversation_id\":\"${OBS_PROBE_CONVERSATION_ID}\","
        "\"inputs\":{\"condition\":true}}' http://127.0.0.1:8000/api/v1/execution/workflow",
        "# SP-E 条件为假：同一 DSL，inputs.condition 取 false；真分支 http 节点不得被调用",
        "# 区分实走路径按轨取表：工作流轨用 workflow_execution_details.child_invokes_id",
        "# （配 parent_invoke_id、component_type、loop_node_id、loop_index），",
        "# 只有 Agent 轨才用 trace_detail.parent_span_id 链；两轨都不得用节点存在性或时间排序冒充实走",
        "probe_curl -sN -X POST "
        "-H \"Content-Type: application/json\" "
        "-d '{\"space_id\":\"${OBS_PROBE_SPACE_ID}\",\"id\":\"${OBS_PROBE_WORKFLOW_ID}\","
        "\"version\":\"${OBS_PROBE_WORKFLOW_VERSION}\","
        "\"conversation_id\":\"${OBS_PROBE_CONVERSATION_ID}\","
        "\"inputs\":{\"condition\":false}}' http://127.0.0.1:8000/api/v1/execution/workflow",
        "",
        "# SP-F 评测：create / task add / run start（立即返回 run_id，后台执行）/ 轮询 / results",
        "probe_curl -s -X POST "
        "-H \"Content-Type: application/json\" -d @${OBS_PROBE_EVAL_CREATE_BODY} "
        "http://127.0.0.1:8000/api/v1/evaluation/create",
        "probe_curl -s -X POST "
        "-H \"Content-Type: application/json\" -d @${OBS_PROBE_EVAL_TASK_BODY} "
        "http://127.0.0.1:8000/api/v1/evaluation/task/add",
        "probe_curl -s -X POST "
        "-H \"Content-Type: application/json\" -d @${OBS_PROBE_EVAL_RUN_BODY} "
        "http://127.0.0.1:8000/api/v1/evaluation/run/start",
        "probe_curl -s "
        "\"http://127.0.0.1:8000/api/v1/evaluation/run/${OBS_PROBE_RUN_ID}"
        "?space_id=${OBS_PROBE_SPACE_ID}\"",
        "probe_curl -s "
        "\"http://127.0.0.1:8000/api/v1/evaluation/results/${OBS_PROBE_RUN_ID}"
        "?space_id=${OBS_PROBE_SPACE_ID}\"",
        "# 源侧对账键：workflow_execution 的 workflow_id/workflow_version/trace_id，",
        "# 经 workflow_execution_details.workflow_execution_id 关联明细；不是 trace_detail。",
        "# 评测 run 复用同一个 WorkflowRunner ⇒ 评测样本 mode 同样为 0，join 成功不等于可进生产口径",
        "",
        "# SP-G 只读载体与 sqlite schema fingerprint（fingerprint key 必须含方言）",
        "sqlite3 \"file:${OBS_PROBE_AGENT_DB}?mode=ro\" \".schema workflow_execution\"",
        "sqlite3 \"file:${OBS_PROBE_AGENT_DB}?mode=ro\" \".schema workflow_execution_details\"",
        "sqlite3 \"file:${OBS_PROBE_AGENT_DB}?mode=ro\" \".schema trace_detail\"",
        "# trace_summary 只存在于 backend/upgrade/mysql/ 的两份迁移，sqlite 迁移集零命中",
        "# ⇒ sqlite 下按 dialect 记 fingerprint，不因方言报 SOURCE_SCHEMA_DRIFT",
        "# 只读 summary 查询端点（共 6 个）示例",
        "probe_curl -s -X POST "
        "-H \"Content-Type: application/json\" "
        "-d '{\"space_id\":\"${OBS_PROBE_SPACE_ID}\"}' "
        "http://127.0.0.1:8000/api/v1/execution/get_trace_summary_list",
        "",
        "# SP-H 失败路径各一次：SSE 客户端中途断连、错误鉴权、错误节点输出",
        "# 断连可用 head -c 提前关闭管道；三类失败分别记 failure_class",
        "probe_curl -sN -X POST "
        "-H \"Content-Type: application/json\" "
        "-d '{\"space_id\":\"${OBS_PROBE_SPACE_ID}\",\"id\":\"${OBS_PROBE_WORKFLOW_ID}\"}' "
        "http://127.0.0.1:8000/api/v1/execution/workflow | head -c 1",
        "unset -f probe_curl",
        "unset OBS_PROBE_TOKEN",
        "# SP-A 资源峰值与失败日志：另开一路把后端 stdout/stderr 与 RSS 记进证据目录",
    ]


# --------------------------------------------------------------------------
# snapshot
# --------------------------------------------------------------------------


def _open_ro(path: Path) -> sqlite3.Connection:
    return sqlite3.connect("file:" + urllib.parse.quote(path.as_posix(), safe="/:") + "?mode=ro",
                           uri=True)


def inspect_database(path: Path, dialect: str) -> dict[str, Any]:
    entry: dict[str, Any] = {"path": path.as_posix(), "dialect": dialect,
                             "file_exists": path.is_file(), "tables": {}, "fingerprints": {}}
    if not entry["file_exists"]:
        entry["status"] = "FILE_ABSENT"
        return entry
    try:
        conn = _open_ro(path)
    except sqlite3.Error as exc:
        entry["status"] = f"OPEN_FAILED:{type(exc).__name__}"
        return entry
    try:
        for track, tables in TRACK_TABLES.items():
            for name in tables:
                exists = conn.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?"
                                      " LIMIT 1", (name,)).fetchone() is not None
                columns = conn.execute(f"PRAGMA table_info({name})").fetchall() if exists else []
                names = [f"{row[1]}:{row[2]}" for row in columns]
                entry["tables"][name] = {
                    "track": track,
                    "status": column_status(exists, len(columns)),
                    "column_count": len(columns),
                    "columns": names,
                    "row_count": (conn.execute(f"SELECT COUNT(*) FROM {name}").fetchone()[0]
                                  if exists and columns else None),
                }
            joined = ";".join(f"{name}=" + ",".join(entry["tables"][name]["columns"])
                               for name in tables if name in entry["tables"])
            entry["fingerprints"][track] = {"dialect": dialect, "tables": tables,
                                            "sha256": hashlib.sha256(joined.encode("utf-8")).hexdigest()}
    finally:
        conn.close()
    entry["status"] = "CAPTURED"
    return entry


def resolve_db_path(raw: str, env_values: dict[str, str], upstream: Path, key: str) -> str:
    if raw:
        return raw
    name, _ = resolve_key(key, env_values)
    if not name:
        return ""
    configured_base, _ = resolve_key("SQLITE_DB_PATH", env_values)
    base = Path(configured_base or "data/databases")
    if not base.is_absolute():
        base = upstream / "backend" / base
    return (base / name).as_posix()


def snapshot_entries(args: argparse.Namespace) -> tuple[list[dict[str, Any]], list[Finding]]:
    upstream = Path(args.upstream).expanduser()
    env_values, _, _ = load_env(upstream) if upstream.is_dir() else ({}, [], [])
    entries: list[dict[str, Any]] = []
    findings: list[Finding] = []
    for role, key, raw in (("agent", "AGENT_SQLITE_DB", args.agent_db),
                          ("ops", "OPS_SQLITE_DB", args.ops_db)):
        resolved = resolve_db_path(raw, env_values, upstream, key)
        if not resolved:
            entries.append({"role": role, "status": "PATH_UNSET", "tables": {}, "fingerprints": {}})
            findings.append(Finding("SP-G", f"snapshot:{role}", NOT_RUN,
                                    f"{role} 库路径无法解析（--{role}-db 未给且 {key} 未配置）",
                                    "先跑 SP-A 生成库文件，或显式传 --agent-db/--ops-db"))
            continue
        path = Path(resolved).expanduser()
        entry = inspect_database(path, args.dialect)
        entry["role"] = role
        entries.append(entry)
        if entry["status"] != "CAPTURED":
            findings.append(Finding("SP-G", f"snapshot:{role}", BLOCKED,
                                    f"{path.as_posix()} -> {entry['status']}",
                                    "以 file:...?mode=ro 打开；确认文件存在且未被后端独占"))
            continue
        for name, table in sorted(entry["tables"].items()):
            unblock = ""
            if table["status"] == "TABLE_ABSENT":
                verdict = BLOCKED
                unblock = f"核对实际后端启动 create_all 与库路径，使必需物理表 {name} 建出；不因方言豁免"
            elif table["status"] == "COLUMNS_EMPTY":
                verdict = PROBE_FAIL
                unblock = f"{name} 存在但无列定义，需核对建表路径与迁移版本"
            else:
                verdict = PROBE_PASS
            findings.append(Finding("SP-G", f"table:{name}", verdict,
                                    f"{role} 库 {name} -> {table['status']} "
                                    f"(columns={table['column_count']}, rows={table['row_count']}, "
                                    f"dialect={entry['dialect']})", unblock))
    return entries, findings


# --------------------------------------------------------------------------
# probe
# --------------------------------------------------------------------------


class HttpJournal:
    """SP-C 判据「未记基址即判 NOT_RUN」⇒ 基址、端口、方法必须逐条落进证据。"""

    def __init__(self) -> None:
        self.attempted = 0
        self.records: list[dict[str, Any]] = []

    def reserve(self, checkpoint: str, method: str, url: str) -> dict[str, Any]:
        parsed = urllib.parse.urlparse(url)
        self.attempted += 1
        record = {"checkpoint": checkpoint, "base_url": f"{parsed.scheme}://{parsed.netloc}",
                  "port": parsed.port or (443 if parsed.scheme == "https" else 80),
                  "method": method, "path": parsed.path}
        self.records.append(record)
        return record


def _classify(status: int | None) -> str:
    if status is None:
        return "no_status"
    return "" if 200 <= status < 300 else "non_2xx"


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def _request(journal: HttpJournal, checkpoint: str, method: str, url: str, *,
             headers: dict[str, str] | None = None, data: bytes | None = None,
             content_type: str = "", timeout: float = 15.0) -> dict[str, Any]:
    if not _local_only(url):
        raise ValueError("请求地址不在本地白名单内")
    result = journal.reserve(checkpoint, method, url)
    req_headers = dict(headers or {})
    if content_type:
        req_headers["Content-Type"] = content_type
    request = urllib.request.Request(url, data=data, headers=req_headers, method=method)
    try:
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), _NoRedirect())
        with opener.open(request, timeout=timeout) as response:
            body = response.read(65536).decode("utf-8", "replace")
            result.update({"status": response.status, "failure_class": _classify(response.status),
                           "body_excerpt": redact(body[:4000]), "sse_events":
                               body.count("data:") if "text/event-stream" in
                               response.headers.get("Content-Type", "") else None})
    except urllib.error.HTTPError as exc:
        try:
            body = exc.read(65536).decode("utf-8", "replace")
        except Exception:  # noqa: BLE001  # 读不到错误体也不能丢掉失败分类
            body = ""
        result.update({"status": exc.code, "failure_class": "non_2xx",
                       "body_excerpt": redact(body[:4000])})
    except urllib.error.URLError as exc:
        reason = getattr(exc, "reason", None)
        timed_out = isinstance(reason, TimeoutError) or "timed out" in str(reason)
        result.update({"status": None, "failure_class": "timeout" if timed_out else "conn_error",
                       "error": redact(str(reason))})
    except (OSError, TimeoutError) as exc:
        result.update({"status": None,
                       "failure_class": "timeout" if isinstance(exc, TimeoutError) else "conn_error",
                       "error": redact(str(exc))})
    return result


def _json_field(result: dict[str, Any], *path: str) -> str:
    try:
        node: Any = json.loads(result.get("body_excerpt") or "")
    except (json.JSONDecodeError, TypeError):
        return ""
    for key in path:
        if not isinstance(node, dict):
            return ""
        node = node.get(key)
    return "" if node is None else str(node)


def _multipart(fields: dict[str, str], file_field: str, filename: str, payload: bytes,
               boundary: str) -> tuple[bytes, str]:
    parts: list[bytes] = []
    for key, value in fields.items():
        parts.append(f"--{boundary}\r\nContent-Disposition: form-data; name=\"{key}\"\r\n\r\n"
                     f"{value}\r\n".encode("utf-8"))
    parts.append(f"--{boundary}\r\nContent-Disposition: form-data; name=\"{file_field}\"; "
                 f"filename=\"{filename}\"\r\nContent-Type: application/octet-stream\r\n\r\n"
                 .encode("utf-8"))
    parts.append(payload + b"\r\n")
    parts.append(f"--{boundary}--\r\n".encode("utf-8"))
    return b"".join(parts), f"multipart/form-data; boundary={boundary}"


def _local_only(url: str, *, origin: bool = False) -> bool:
    if re.search(r"[\s\\\x00-\x1f\x7f]", url):
        return False
    try:
        parsed = urllib.parse.urlsplit(url)
        return (parsed.scheme in {"http", "https"}
                and parsed.port != 0
                and re.fullmatch(r"(?:127\.0\.0\.1|localhost|\[::1\])(?::[0-9]+)?",
                                 parsed.netloc, re.I | re.ASCII) is not None
                and (not origin or (parsed.path in {"", "/"} and not parsed.query and not parsed.fragment)))
    except ValueError:
        return False


def _gate_findings(reason: str, unblock: str, checkpoints: tuple[str, ...]) -> list[Finding]:
    return [Finding(cp, "probe-gate", NOT_RUN, reason, unblock) for cp in checkpoints]


def probe_findings(args: argparse.Namespace, journal: HttpJournal) -> list[Finding]:
    if not args.base_url:
        return _gate_findings("未给 --base-url ⇒ 未发出任何 HTTP 请求",
                              "起后端后给 --base-url http://127.0.0.1:<BACKEND_PORT> 重跑",
                              ("SP-B", "SP-C", "SP-D", "SP-E", "SP-F"))
    if not _local_only(args.base_url, origin=True):
        return [Finding("SP-C", "base-url-whitelist", BLOCKED,
                        "基址不在 127.0.0.1/localhost 白名单内，请求已拒发",
                        "探针只允许本地只读目标；改成 127.0.0.1 后重跑")]
    if args.fixture_url and not _local_only(args.fixture_url):
        return [Finding("SP-C", "fixture", BLOCKED, "fixture 地址不在本地白名单内，未发请求",
                        "只使用本地只读 fixture")]
    bearer = os.environ.get(args.token_env, "")
    if not bearer:
        return _gate_findings(f"环境变量 {args.token_env} 未设置或为空（令牌值一律 [REDACTED]，不回显）",
                              f"通过受控环境注入 {args.token_env} 后重跑",
                              ("SP-B", "SP-C", "SP-D", "SP-E", "SP-F"))

    findings: list[Finding] = []
    base = args.base_url.rstrip("/")
    auth = {"Authorization": f"Bearer {bearer}"}

    health = _request(journal, "SP-A", "GET", f"{base}/api/health")
    findings.append(Finding("SP-A", "health",
                            PROBE_PASS if health.get("status") and not health.get("failure_class")
                            else BLOCKED,
                            f"GET /api/health -> {health.get('failure_class') or health.get('status')}"
                            f"（基址 {health['base_url']} 端口 {health['port']}）",
                            "后端未起 ⇒ 先按 plan 跑 SP-A；探针不代为启动"))

    login = _request(journal, "SP-B", "POST", f"{base}/api/v1/auth/login",
                     content_type="application/x-www-form-urlencoded",
                     data=urllib.parse.urlencode({"username": args.username}).encode("utf-8"))
    if login.get("status") == 429:
        findings.append(Finding("SP-B", "login", BLOCKED,
                                "命中登录限流 10 次/60s/IP（security_manager.py:13-14,126-141）",
                                "等 60s 窗口再重跑；不得多身份绕过"))
        return findings
    if login.get("failure_class"):
        findings.append(Finding("SP-B", "login", BLOCKED,
                                f"login -> {login['failure_class']} ({login.get('status')})",
                                "确认后端在线；鉴权写死 Depends(get_current_user)，无法用配置关闭"))
        return findings
    token_field = _json_field(login, "data", "access_token") or _json_field(login, "access_token")
    findings.append(Finding("SP-B", "login", PROBE_PASS,
                            f"POST /api/v1/auth/login -> {login['status']}；"
                            f"access_token {'已取用' if token_field else '未取到'}（值 [REDACTED]）"))

    spaces = _request(journal, "SP-B", "GET", f"{base}/api/v1/spaces/", headers=auth)
    space_id = args.space_id or ""
    if spaces.get("failure_class"):
        findings.append(Finding("SP-B", "spaces", PROBE_FAIL,
                                f"GET /api/v1/spaces/ -> {spaces['failure_class']} "
                                f"({spaces.get('status')})"))
    else:
        space_id = space_id or _json_field(spaces, "data", "0", "id") or _json_field(spaces, "0", "id")
        findings.append(Finding("SP-B", "spaces", PROBE_PASS if space_id else PROBE_FAIL,
                                f"space_id {'取到' if space_id else '取不到（需 --space-id）'}"))

    if not args.dsl_file:
        findings.append(Finding("SP-B", "import", NOT_RUN, "未给 --dsl-file（无 LLM DSL 导出件）",
                                "准备修正后的无 LLM DSL，并用 --dsl-file 传入"))
        return findings
    payload = Path(args.dsl_file).read_bytes()
    body, ctype = _multipart({"space_id": space_id, "validate_strict": "false"},
                             "file", Path(args.dsl_file).name, payload, "probe-boundary")
    imported = _request(journal, "SP-B", "POST", f"{base}/api/v1/workflows/import",
                        headers=auth, data=body, content_type=ctype)
    workflow_id = args.workflow_id or (_json_field(imported, "data", "workflow_id")
                                       or _json_field(imported, "workflow_id"))
    if imported.get("failure_class"):
        findings.append(Finding("SP-B", "import", PROBE_FAIL,
                                f"POST /workflows/import -> {imported['failure_class']} "
                                f"({imported.get('status')})"))
    else:
        findings.append(Finding("SP-B", "import", PROBE_PASS if workflow_id else PROBE_FAIL,
                                f"导入响应 workflow_id={'已回读' if workflow_id else '缺失'}；"
                                "节点 ID 由导入重生成，不得沿用导出件旧 ID"))

    fixture = _request(journal, "SP-C", "GET", args.fixture_url or f"{base}/api/health")
    if not args.fixture_url:
        findings.append(Finding("SP-C", "fixture", NOT_RUN,
                                f"基址 {fixture['base_url']} 端口 {fixture['port']} 方法 GET "
                                "已记入证据，但未给 --fixture-url（探针自建只读服务）",
                                "按 plan 第 8 步自建本地 fixture 后重跑"))
    elif fixture.get("status") != 200 or _json_field(fixture, "fixture") != "readonly-echo":
        findings.append(Finding("SP-C", "fixture", PROBE_FAIL, "未收到预期的本地只读回显"))
    else:
        findings.append(Finding("SP-C", "fixture", PROBE_PASS,
                                f"fixture 目标 {fixture['base_url']}:{fixture['port']} "
                                f"{fixture['method']} 只读回显可用"))

    for checkpoint, condition in (("SP-D", "true"), ("SP-E", "false")):
        if not workflow_id or not space_id:
            findings.append(Finding(checkpoint, f"execute-{condition}", NOT_RUN,
                                    "缺 workflow_id 或 space_id ⇒ 无法执行",
                                    "先让 SP-B 导入成功并回读 workflow_id"))
            continue
        paras = json.dumps({"space_id": space_id, "id": workflow_id, "version": args.version,
                            "conversation_id": args.conversation_id,
                            "inputs": {"condition": condition == "true"}}).encode("utf-8")
        executed = _request(journal, checkpoint, "POST", f"{base}/api/v1/execution/workflow",
                            headers=auth, data=paras, content_type="application/json", timeout=60.0)
        target = f"基址 {executed['base_url']} 端口 {executed['port']} 方法 {executed['method']}"
        if executed.get("failure_class") in {"timeout", "conn_error"}:
            findings.append(Finding(checkpoint, f"execute-{condition}", BLOCKED,
                                    f"SSE -> {executed['failure_class']}（{target}）",
                                    "确认 LLM/依赖非启动必需项未被打开；轨 A 无 LLM 应可直接跑通"))
        elif executed.get("failure_class"):
            findings.append(Finding(checkpoint, f"execute-{condition}", PROBE_FAIL,
                                    f"SSE -> non_2xx {executed.get('status')}（{target}）"))
        else:
            findings.append(Finding(checkpoint, f"execute-{condition}", PROBE_PASS,
                                    f"SSE {executed.get('status')}，data 事件 "
                                    f"{executed.get('sse_events')} 条；会话关联按 WAITING_SOURCE 记"))

    if not workflow_id or not space_id:
        findings.append(Finding("SP-F", "evaluation", NOT_RUN, "缺 workflow_id 或 space_id",
                                "先完成 SP-B 导入"))
    else:
        run_id = ""
        for subject, method, path, data in (
            ("create", "POST", "/api/v1/evaluation/create",
             json.dumps({"space_id": space_id, "workflow_id": workflow_id})),
            ("task-add", "POST", "/api/v1/evaluation/task/add",
             json.dumps({"space_id": space_id, "workflow_id": workflow_id})),
            ("run-start", "POST", "/api/v1/evaluation/run/start",
             json.dumps({"space_id": space_id, "workflow_id": workflow_id})),
        ):
            made = _request(journal, "SP-F", method, f"{base}{path}", headers=auth,
                            data=data.encode("utf-8"), content_type="application/json")
            run_id = run_id or (_json_field(made, "data", "run_id") or _json_field(made, "run_id"))
            if made.get("failure_class"):
                findings.append(Finding("SP-F", subject, PROBE_FAIL,
                                        f"{method} {path} -> {made['failure_class']} "
                                        f"({made.get('status')})"))
        if run_id:
            for subject, path in (("run-status", f"/api/v1/evaluation/run/{run_id}"),
                                  ("results", f"/api/v1/evaluation/results/{run_id}")):
                polled = _request(journal, "SP-F", "GET",
                                  f"{base}{path}?space_id={urllib.parse.quote(space_id)}", headers=auth)
                findings.append(Finding("SP-F", subject,
                                        PROBE_FAIL if polled.get("failure_class") else PROBE_PASS,
                                        f"GET {path} -> "
                                        f"{polled.get('failure_class') or polled.get('status')}"))
        else:
            findings.append(Finding("SP-F", "run-id", PROBE_FAIL, "run/start 未返回 run_id"))
    return findings


# --------------------------------------------------------------------------
# 输出与退出码
# --------------------------------------------------------------------------


def render_table(findings: list[Finding]) -> str:
    lines = [f"{'检查点':<6} {'判据':<32} {'判定':<19} 说明 / 解除条件", "-" * 104]
    for item in findings:
        lines.append(f"{item.checkpoint:<6} {item.subject[:32]:<32} {item.verdict:<19} {item.detail}")
        if item.unblock:
            lines.append(f"{'':<6} {'':<32} {'':<19} 解除条件：{item.unblock}")
    return "\n".join(lines)


def exit_code_for(findings: list[Finding]) -> int:
    if any(item.verdict == BLOCKED for item in findings):
        return EXIT_BLOCKED
    if any(item.verdict == PROBE_FAIL for item in findings):
        return EXIT_FAIL
    if any(item.verdict == NOT_RUN for item in findings):
        return EXIT_BLOCKED
    return EXIT_OK


def verdict_counts(findings: list[Finding]) -> dict[str, int]:
    counts: dict[str, int] = {}
    for item in findings:
        counts[item.verdict] = counts.get(item.verdict, 0) + 1
    return counts


def emit(args: argparse.Namespace, command: str, findings: list[Finding],
         payload: dict[str, Any], out_dir: Path, extra_lines: list[str] | None = None) -> int:
    code = exit_code_for(findings)
    body = {"command": command, "generated_at": datetime.now().isoformat(timespec="seconds"),
            "exit_code": code, "counts": verdict_counts(findings),
            "caveats": TRACK_A_CAVEATS, "findings": [asdict(f) for f in findings], **payload}
    evidence = write_evidence(out_dir, command, body)
    if args.json:
        body["evidence_file"] = evidence.as_posix()
        print(redact(json.dumps(body, ensure_ascii=False, indent=2)))
        return code
    print(f"== studio 后端轨 A 探针 / {command} ==")
    for line in extra_lines or []:
        print(line)
    print(render_table(findings))
    print(f"\n判定分布：{verdict_counts(findings)}")
    print(f"退出码 {code}（0 全通过 / 1 有 FAIL / 2 BLOCKED 或 NOT_RUN / 3 用法错误）")
    print(f"证据 {evidence.as_posix()}（脱敏后落盘；token/口令一律 [REDACTED]）")
    print("口径提示（判读前必读）：")
    for line in TRACK_A_CAVEATS:
        print(f"  - {line}")
    return code


# --------------------------------------------------------------------------
# 子命令
# --------------------------------------------------------------------------


def cmd_preflight(args: argparse.Namespace) -> int:
    upstream = Path(args.upstream).expanduser()
    findings = preflight_findings(args)
    return emit(args, "preflight", findings,
                {"upstream": upstream.as_posix(),
                 "git": git_state(upstream) if upstream.is_dir() else {},
                 "python_bin": args.python_bin,
                 "min_python": ".".join(map(str, MIN_PYTHON))},
                args.out_dir)


def cmd_plan(args: argparse.Namespace) -> int:
    upstream = Path(args.upstream).expanduser()
    lines = plan_commands(upstream)
    findings = [Finding(cp, "plan-commands", NOT_RUN, "plan 只生成命令，本脚本不装依赖也不启后端")
                for cp in ("SP-A", "SP-B", "SP-C", "SP-D", "SP-E", "SP-F", "SP-G", "SP-H")]
    args.out_dir.mkdir(parents=True, exist_ok=True)
    script = args.out_dir / f"plan.{_stamp()}.sh"
    script.write_text(redact("#!/usr/bin/env bash\nset -euo pipefail\n" + "\n".join(lines) + "\n"),
                      encoding="utf-8")
    return emit(args, "plan", findings,
                {"upstream": upstream.as_posix(), "commands": lines,
                 "plan_script": script.as_posix()},
                args.out_dir,
                extra_lines=[f"命令序列（@ {upstream.as_posix()}，未执行）：", *lines, ""])


def cmd_snapshot(args: argparse.Namespace) -> int:
    entries, findings = snapshot_entries(args)
    return emit(args, "snapshot", findings,
                {"databases": entries, "track_tables": TRACK_TABLES,
                 "status_vocabulary": ["PRESENT", "COLUMNS_EMPTY", "TABLE_ABSENT",
                                       "FILE_ABSENT", "OPEN_FAILED", "PATH_UNSET"],
                 "note": "TABLE_ABSENT 与 COLUMNS_EMPTY 是两种状态，解除条件不同；"
                         "以实际 create_all 后的必需物理表为准，缺表 BLOCKED，不因 SQLite 迁移脚本豁免"},
                args.out_dir)


def cmd_probe(args: argparse.Namespace) -> int:
    journal = HttpJournal()
    findings = probe_findings(args, journal)
    safe_base = args.base_url if _local_only(args.base_url, origin=True) else ""
    return emit(args, "probe", findings,
                {"requests_attempted": journal.attempted, "requests": journal.records,
                 "token_env_name": args.token_env, "token_value_recorded": False,
                 "authorization_recorded_as": "Bearer [REDACTED]",
                 "base_url": safe_base,
                 "port": (urllib.parse.urlparse(safe_base).port
                          if safe_base else None)},
                args.out_dir)


class _Parser(argparse.ArgumentParser):
    def exit(self, status: int = 0, message: str | None = None) -> None:
        # argparse 解析失败默认退 2，会和本脚本的 BLOCKED=2 撞车，让判读方误以为「只是没过体检」
        if status:
            if message:
                sys.stderr.write(message)
            raise SystemExit(EXIT_USAGE)
        super().exit(status, message)


def build_parser() -> argparse.ArgumentParser:
    parser = _Parser(prog="studio_backend_probe.py",
                     description="openJiuwen agent-studio 后端轨 A 探针（SP-A..SP-H）")
    parser.add_argument("--upstream", default=str(DEFAULT_UPSTREAM),
                        help="agent-studio 仓路径（只读），默认 D:/GitHub/agent-studio")
    parser.add_argument("--out-dir", default="", dest="out_dir_raw",
                        help="证据目录，默认 tmp/test/studio-probe")
    parser.add_argument("--json", action="store_true", help="输出机器可读 JSON")
    sub = parser.add_subparsers(dest="command", required=True)

    preflight = sub.add_parser("preflight", help="环境体检并输出结论表")
    preflight.add_argument("--python-bin", default=sys.executable,
                           help="跑后端用的候选解释器，默认当前解释器")

    sub.add_parser("plan", help="打印 SP-A..SP-H 可复制命令序列（不执行）")

    snapshot = sub.add_parser("snapshot", help="只读采集 sqlite 表存在性与列 fingerprint")
    snapshot.add_argument("--agent-db", default="", help="AGENT_SQLITE_DB 对应的库文件")
    snapshot.add_argument("--ops-db", default="", help="OPS_SQLITE_DB 对应的库文件")
    snapshot.add_argument("--dialect", default="sqlite", help="fingerprint key 里的方言，默认 sqlite")

    probe = sub.add_parser("probe", help="仅显式给开关时才发请求")
    probe.add_argument("--base-url", default="", help="后端基址，只允许 127.0.0.1/localhost")
    probe.add_argument("--token-env", default="OBS_PROBE_TOKEN",
                       help="存放令牌的环境变量名；脚本只读用，绝不打印或落盘")
    probe.add_argument("--username", default="probe-track-a", help="测试身份（非秘密）")
    probe.add_argument("--space-id", default="", help="留空则由 GET /api/v1/spaces/ 取")
    probe.add_argument("--dsl-file", default="", help="待导入的无 LLM DSL 文件")
    probe.add_argument("--workflow-id", default="", help="导入响应回读出的 workflow_id")
    probe.add_argument("--version", default="1", help="ExecuteParas.version")
    probe.add_argument("--conversation-id", default="probe-track-a-session",
                       help="仅作执行入参透传；轨 A 无 conversation_id 列，会话仍记 WAITING_SOURCE")
    probe.add_argument("--fixture-url", default="", help="探针自建本地只读 fixture 基址")
    return parser


def main(argv: list[str]) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        args.out_dir = resolve_out_dir(args.out_dir_raw)
        if _within(args.out_dir, Path(args.upstream).expanduser().resolve()):
            raise SystemExit("--out-dir 不能写入上游仓")
    except SystemExit as exc:
        print(f"ERR: {exc}", file=sys.stderr)
        return EXIT_USAGE
    handlers = {"preflight": cmd_preflight, "plan": cmd_plan,
                "snapshot": cmd_snapshot, "probe": cmd_probe}
    handler = handlers[args.command]
    try:
        return handler(args)
    except KeyboardInterrupt:
        return EXIT_BLOCKED


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
