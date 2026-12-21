r"""Studio 后端轨 A 探针（`studio_backend_probe.py`）的契约测试。

探针是给 `SP-A`..`SP-H` 留证的载体，它自己不能成为新的泄露面或假结论来源，所以钉住六件事：

1. 上游路径不存在时 `preflight` 必须 BLOCKED（退出码 2）并逐条给解除条件，不许静默跳过；
2. 任何 stdout/stderr 与落盘证据都不含疑似凭据（复用仓内 `secret_scan.py` 的判定），
   占位变量与 `[REDACTED]` 允许，`Bearer ` 后跟真实形态的串不允许；
3. `snapshot` 对“表不存在”与“列为空”给不同状态字段，必需物理表缺失必须 BLOCKED（72 D4.2）；
4. `plan` 产出的命令不含被 `main()` 忽略的端口参数，且必须含启动硬前提
   `INDEX_MANAGER_TYPE=chroma` 与两条 `alembic ... stamp head`；
5. `probe` 未给 `--base-url` 时一个请求都不发并判 `NOT_RUN`；非 localhost 基址同样拒发；
6. 证据只允许落在 `tmp/` 或系统临时目录之下，且探针不得往上游仓写任何东西。

测试不依赖真实后端，也不依赖上游 `agent-studio` 存在——上游与 sqlite 库都用临时目录造假夹具。

用法::

    python test/observability/studio_backend_probe_contract_test.py
"""

from __future__ import annotations

import importlib.util
import json
import os
import re
import shutil
import sqlite3
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Any

HERE = Path(__file__).resolve().parent
PROBE = HERE / "studio_backend_probe.py"
REPO_ROOT = HERE.parents[1]
CANARY_PLACEHOLDER = "CanaryPlaceholder-Sup3rS3cret-0123456789abcdef"
BARE_BEARER = re.compile(r"Bearer\s+[A-Za-z0-9\-._~+/]{12,}")

#: 子进程里必须清掉的键：机器残留会把判据带偏，代理变量会让「没发请求」这个断言失真
SCRUB = ("DB_TYPE", "INDEX_MANAGER_TYPE", "SQLITE_DB_PATH", "OPS_SQLITE_DB", "AGENT_SQLITE_DB",
         "BACKEND_PORT", "HOST", "OBS_PROBE_TOKEN", "STUDIO_UPSTREAM",
         "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "http_proxy", "https_proxy", "no_proxy")


def _load(name: str, path: Path) -> Any:
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


probe = _load("studio_backend_probe_under_test", PROBE)
scanner = _load("secret_scan_under_test", HERE / "secret_scan.py")


def _child_env(**extra: str) -> dict[str, str]:
    env = {key: value for key, value in os.environ.items() if key not in SCRUB}
    env["PYTHONIOENCODING"] = "utf-8"
    env.update(extra)
    return env


def _run(*cli_args: str, env: dict[str, str] | None = None) -> subprocess.CompletedProcess[str]:
    return subprocess.run([sys.executable, str(PROBE), *cli_args], capture_output=True,
                          text=True, encoding="utf-8", errors="replace",
                          env=env if env is not None else _child_env(), timeout=180)


def _make_databases(root: Path) -> tuple[Path, Path]:
    agent = root / "agent.db"
    conn = sqlite3.connect(agent)
    conn.execute("CREATE TABLE workflow_execution (id INTEGER PRIMARY KEY, workflow_id VARCHAR,"
                 " workflow_version VARCHAR, trace_id VARCHAR, mode INTEGER DEFAULT 0,"
                 " status VARCHAR, inputs JSON, outputs JSON)")
    conn.execute("CREATE TABLE workflow_execution_details (id INTEGER,"
                 " workflow_execution_id INTEGER, invoke_id VARCHAR, parent_invoke_id VARCHAR,"
                 " child_invokes_id JSON, component_type VARCHAR, inputs JSON, outputs JSON)")
    conn.execute("CREATE TABLE trace_detail (span_id VARCHAR, parent_span_id VARCHAR)")
    conn.commit()
    conn.close()
    ops = root / "ops.db"
    conn = sqlite3.connect(ops)
    conn.execute("CREATE TABLE unrelated_ops_table (id INTEGER)")
    conn.commit()
    conn.close()
    return agent, ops


def _workspace() -> dict[str, Any]:
    """造假上游 + 假库 + 六个子命令的真实输出，只建一次供全部断言复用。"""
    cached = getattr(_workspace, "cached", None)
    if cached:
        return cached
    root = Path(tempfile.mkdtemp(prefix="sp-probe-contract-"))
    upstream = root / "upstream"
    (upstream / "backend" / "logs" / "run").mkdir(parents=True)
    # 秘密形态的键故意放进假 .env：探针只许报键名，值一旦浮面就被第 2 条断言抓到
    (upstream / ".env").write_text(
        "DB_TYPE=sqlite\nINDEX_MANAGER_TYPE=chroma\nSQLITE_DB_PATH=data/databases\n"
        f"AGENT_SQLITE_DB=agent.db\nOPS_SQLITE_DB=ops.db\nLLM_API_TOKEN={CANARY_PLACEHOLDER}\n"
        f"DB_PASSWORD={CANARY_PLACEHOLDER}\n", encoding="utf-8")
    agent, ops = _make_databases(root)
    out_dir = root / "out"
    cli = ["--out-dir", str(out_dir), "--upstream", str(upstream)]
    runs = {
        "preflight": _run(*cli, "preflight"),
        "plan": _run(*cli, "--json", "plan"),
        "snapshot": _run(*cli, "--json", "snapshot", "--agent-db", str(agent), "--ops-db", str(ops)),
        "probe_no_url": _run(*cli, "--json", "probe"),
        "probe_remote": _run(*cli, "--json", "probe", "--base-url", "http://10.20.30.40:8000",
                             env=_child_env(OBS_PROBE_TOKEN=CANARY_PLACEHOLDER)),
        "probe_no_auth": _run(*cli, "--json", "probe", "--base-url", "http://127.0.0.1:8123"),
    }
    payload = {"root": root, "upstream": upstream, "out_dir": out_dir, "runs": runs,
               "upstream_tree": sorted(str(p.relative_to(upstream)) for p in upstream.rglob("*"))}
    _workspace.cached = payload
    return payload


def _json_of(name: str) -> dict[str, Any]:
    return json.loads(_workspace()["runs"][name].stdout)


def _all_blobs() -> dict[str, str]:
    """四路子命令的 stdout/stderr 加证据目录里的每一个文件，都在扫描范围内。"""
    workspace = _workspace()
    blobs = {f"stdout:{name}": (done.stdout or "") for name, done in workspace["runs"].items()}
    blobs.update({f"stderr:{name}": (done.stderr or "") for name, done in workspace["runs"].items()})
    for path in sorted(Path(workspace["out_dir"]).rglob("*")):
        if path.is_file():
            blobs[path.name] = path.read_text(encoding="utf-8", errors="replace")
    return blobs


# ---------------------------------------------------------------------------
def test_evidence_writes_stay_inside_tmp_and_never_touch_upstream():
    workspace = _workspace()
    outside = REPO_ROOT / "test" / "observability" / "probe-evidence"
    refused = _run("--out-dir", str(outside), "plan")
    assert refused.returncode == probe.EXIT_USAGE, "写盘目录越界必须按用法错误退出"
    assert not outside.exists(), "拒绝必须发生在建目录之前"
    upstream_out = Path(workspace["upstream"]) / "evidence"
    refused = _run("--upstream", str(workspace["upstream"]), "--out-dir", str(upstream_out), "plan")
    assert refused.returncode == probe.EXIT_USAGE and not upstream_out.exists()
    after = sorted(str(p.relative_to(workspace["upstream"])) for p in
                   Path(workspace["upstream"]).rglob("*"))
    assert after == workspace["upstream_tree"], "上游仓只读：跑完子命令后不得出现新增文件"


def test_no_output_or_evidence_leaks_credentials():
    for label, text in _all_blobs().items():
        hits = scanner.scan_bytes(text.encode("utf-8"), Path(label))
        assert not hits, f"{label} 出现疑似凭据：{[(h.rule, h.preview) for h in hits]}"
        assert CANARY_PLACEHOLDER not in text, f"{label} 回显了夹具里的秘密值"
        stray = [m.group(0) for m in BARE_BEARER.finditer(text)]
        assert not stray, f"{label} 出现非占位的 Bearer 串：{stray}"
    assert "[REDACTED]" in probe.redact(f'"access_token": "{CANARY_PLACEHOLDER}"'), "真实令牌必须被掩掉"
    assert "${OBS_PROBE_TOKEN}" in probe.redact("Authorization: Bearer ${OBS_PROBE_TOKEN}"), \
        "占位符不该被当成秘密改掉"


def test_plan_commands_keep_startup_prerequisites_and_drop_ignored_port_flag():
    commands = _json_of("plan")["commands"]
    blob = "\n".join(commands)
    assert "--port" not in blob, "main() 不解析 argv，端口参数会被忽略，命令里不得出现"
    assert "INDEX_MANAGER_TYPE=chroma" in blob, "不显式设 chroma 后端起不来"
    assert "alembic -n alembic_sqlite_agent stamp head" in blob
    assert "alembic -n alembic_sqlite_ops stamp head" in blob
    assert "/api/v1/workflows/import" in blob and "validate_strict" in blob
    assert "/api/health" in blob, "SP-A 健康检查判据要求记健康与版本"
    script = next(Path(_workspace()["out_dir"]).rglob("plan.*.sh"))
    assert "--port" not in script.read_text(encoding="utf-8"), "落盘脚本同样不得带端口参数"

    for source in (blob, script.read_text(encoding="utf-8")):
        assert '--data-urlencode password@-' in source
        assert 'password=$' not in source
        assert 'curl -q -H @-' in source and 'set +x' in source
        assert source.count('probe_curl -s') == 13
        assert 'unset OBS_PROBE_TOKEN_INPUT' in source and 'unset -f probe_curl' in source
        for line in source.splitlines():
            if 'curl ' in line:
                assert 'OBS_PROBE_TOKEN' not in line.split('curl ', 1)[1]
        assert 'IFS= read -r OBS_PROBE_TOKEN < <(' in source and '| python -c' in source


def test_preflight_blocks_with_unblock_when_upstream_missing():
    root = Path(_workspace()["root"])
    gone = str(root / "no-such-upstream")
    human = _run("--out-dir", str(root / "out"), "--upstream", gone, "preflight")
    assert human.returncode == probe.EXIT_BLOCKED, f"上游缺失必须退出 2，实得 {human.returncode}"
    assert "解除条件" in human.stdout, "人读表必须给出解除条件"
    machine = _run("--out-dir", str(root / "out"), "--upstream", gone, "--json", "preflight")
    body = json.loads(machine.stdout)
    blocked = [f for f in body["findings"] if f["verdict"] == probe.BLOCKED]
    assert blocked, "上游缺失必须产出 BLOCKED"
    assert all(f["unblock"] for f in blocked), "BLOCKED 必须逐条带解除条件"
    assert any("upstream" in f["subject"] for f in blocked), "必须点名上游路径这条判据"
    assert human.returncode != probe.EXIT_USAGE, "上游缺失是 BLOCKED，不是用法错误"


def test_probe_sends_no_request_without_base_url_or_outside_whitelist():
    no_url = _json_of("probe_no_url")
    assert no_url["requests_attempted"] == 0, "未给 --base-url 就一个请求都不许发"
    assert {f["verdict"] for f in no_url["findings"]} == {probe.NOT_RUN}, \
        "未起后端只能记 NOT_RUN"
    assert {f["checkpoint"] for f in no_url["findings"]} == {"SP-B", "SP-C", "SP-D", "SP-E", "SP-F"}
    assert _run("--out-dir", str(Path(_workspace()["root"]) / "out"), "probe").returncode \
        == probe.EXIT_BLOCKED, "NOT_RUN 不得被当成通过退出 0"

    remote = _json_of("probe_remote")
    assert remote["requests_attempted"] == 0, "非 localhost 基址必须在发请求前被白名单拒掉"
    assert any(f["verdict"] == probe.BLOCKED and f["checkpoint"] == "SP-C"
               for f in remote["findings"]), "白名单拒绝必须点名 SP-C 并给解除条件"

    no_auth = _json_of("probe_no_auth")
    assert no_auth["requests_attempted"] == 0, "令牌缺失时不得用匿名请求碰运气"


def test_snapshot_separates_absent_table_from_empty_columns():
    assert probe.column_status(False, 0) == "TABLE_ABSENT"
    assert probe.column_status(True, 0) == "COLUMNS_EMPTY"
    assert probe.column_status(True, 3) == "PRESENT"
    body = _json_of("snapshot")
    states = {f["detail"].split("-> ")[1].split(" ")[0] for f in body["findings"]}
    assert {"PRESENT", "TABLE_ABSENT"} <= states, f"两种缺失必须给不同状态，实得 {states}"
    assert body["status_vocabulary"][:3] == ["PRESENT", "COLUMNS_EMPTY", "TABLE_ABSENT"]
    missing = [f for f in body["findings"]
                  if "TABLE_ABSENT" in f["detail"] and f["subject"].endswith("trace_summary")]
    assert missing, "必须明确实际 trace_summary 缺表"
    assert all(f["verdict"] == probe.BLOCKED and "create_all" in f["unblock"] for f in missing), \
        "不能用 SQLite 迁移脚本缺表豁免实际必需表缺失"
    fingerprints = body["databases"][0]["fingerprints"]
    assert set(fingerprints) == {"workflow", "agent"}, "fingerprint 按轨分别采集，不共用一条 key"
    assert fingerprints["workflow"]["sha256"] != fingerprints["agent"]["sha256"]
    assert fingerprints["workflow"]["dialect"] == "sqlite", "方言必须进 fingerprint key"


def test_effective_sqlite_path_prefers_process_environment():
    from unittest.mock import patch
    root = Path(_workspace()["root"])
    with patch.dict(os.environ, {"SQLITE_DB_PATH": str(root), "AGENT_SQLITE_DB": "actual.db"}):
        actual = probe.resolve_db_path("", {"SQLITE_DB_PATH": "wrong", "AGENT_SQLITE_DB": "wrong.db"}, root, "AGENT_SQLITE_DB")
        assert Path(actual) == root / "actual.db", "snapshot 必须使用进程有效配置，不是过期 .env"


def test_preflight_accepts_complete_process_configuration_without_env_file():
    from unittest.mock import patch
    from argparse import Namespace
    root = Path(_workspace()["root"]) / "process-only"
    (root / "backend/logs/run").mkdir(parents=True, exist_ok=True)
    settings = {"DB_TYPE": "sqlite", "INDEX_MANAGER_TYPE": "chroma", "SQLITE_DB_PATH": str(root), "AGENT_SQLITE_DB": "a.db", "OPS_SQLITE_DB": "o.db",
                "SECRET_KEY": CANARY_PLACEHOLDER, "SERVER_AES_MASTER_KEY_ENV": CANARY_PLACEHOLDER}
    with patch.dict(os.environ, settings):
        findings = probe.preflight_findings(Namespace(upstream=str(root), python_bin=sys.executable))
    config = [f for f in findings if f.subject == "env-file"]
    assert config and config[0].verdict == probe.PROBE_PASS, "有效进程配置不能因没有 .env 被阻断"
    assert all(f.verdict == probe.PROBE_PASS for f in findings if f.subject.startswith("sqlite-config:"))


def test_fixture_rejected_before_any_request_and_no_redirects():
    from types import SimpleNamespace
    for url in ("https://outside.invalid/", "http://user@localhost/", "file://localhost/",
                "http://localhost:99999/", "http://[::1", "http://localhost:1\\n"):
        journal = probe.HttpJournal()
        findings = probe.probe_findings(SimpleNamespace(base_url="http://localhost", fixture_url=url), journal)
        assert journal.attempted == 0 and findings[0].verdict == probe.BLOCKED
        assert url not in findings[0].detail
    for url in ("http://localhost:8080/", "http://127.0.0.1", "https://[::1]:8443"):
        assert probe._local_only(url, origin=True)
    assert not probe._local_only("http://localhost/?value=private", origin=True)
    assert not probe._NoRedirect().redirect_request(None, None, 302, "", {}, "https://outside.invalid/")


def test_plan_login_parser_accepts_only_one_valid_token():
    import shlex
    command = next(c for c in _json_of("plan")["commands"] if "password@-" in c)
    parser = shlex.split(command.split("| python -c ")[1].removesuffix(") || exit 1"))[0]
    for value, valid in (("a.b-c_d", True), (None, False), ("", False), (1, False), ("a\\nb", False)):
        result = subprocess.run([sys.executable, "-c", parser], capture_output=True,
                                input=json.dumps({"access_token": value}).encode(), timeout=10)
        assert (result.returncode == 0) == valid
        assert result.stdout.strip() == (value.encode() if valid else b"")
        assert not result.stderr


def _main() -> int:
    tests = [obj for name, obj in sorted(globals().items()) if name.startswith("test_")]
    failed = 0
    try:
        for test in tests:
            try:
                test()
                print(f"  PASS {test.__name__}")
            except AssertionError as exc:
                failed += 1
                print(f"  FAIL {test.__name__}: {exc}")
            except Exception as exc:  # noqa: BLE001  # 夹具炸掉也计失败，不让套件静默半程退出
                failed += 1
                print(f"  FAIL {test.__name__}: {type(exc).__name__}: {exc}")
        print(f"\n{len(tests) - failed}/{len(tests)} 通过")
    finally:
        cached = getattr(_workspace, "cached", None)
        if cached:
            shutil.rmtree(cached["root"], ignore_errors=True)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(_main())
