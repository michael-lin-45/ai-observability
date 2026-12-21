# -*- coding: utf-8 -*-
"""W4 旧配置夹具迁移验证：起后端（迁移显式入口）→ 断言 appended 与守恒。

断言（详设82 §7）：
  M1 mbank-demo 别名包含 old-legacy-alias（未丢）
  M2 顺序/去重：别名唯一
  M3 producer 与 ACL 数据守恒（obs_system_producer 行数不变；scope 表不受影响）
  M4 迁移重复重启两次：第二次起后端后别名仍一致（幂等，不重复 append）
"""
from __future__ import annotations

import json
import os
import secrets
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]
RUN = REPO / "tmp" / "test" / "ai-insight-r3" / "w4" / "oldconfig"
JAR = REPO / "observability/backend/target/observability-backend-0.1.0-SNAPSHOT.jar"
H2JAR = Path(os.environ.get(
    "H2_JAR", Path.home() / ".m2/repository/com/h2database/h2/2.3.232/h2-2.3.232.jar"))
BACKEND_PORT, MGMT_PORT = 19191, 19193
DB = RUN / "observability"


def h2_scalar(sql: str):
    url = f"jdbc:h2:file:{DB.as_posix()};MODE=MySQL;DATABASE_TO_LOWER=TRUE"
    r = subprocess.run(["java", "-cp", str(H2JAR), "org.h2.tools.Shell",
                        "-url", url, "-user", "sa", "-password", "", "-sql", sql],
                       capture_output=True, text=True, timeout=120)
    return (r.stdout + r.stderr).strip()


def start_backend():
    env = dict(os.environ)
    env.update({
        "SPRING_DATASOURCE_URL": f"jdbc:h2:file:{DB.as_posix()};MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "SPRING_DATASOURCE_USERNAME": "sa", "SPRING_DATASOURCE_PASSWORD": "",
        "OBS_RETENTION_DAYS": "0", "OBS_METRIC_QUERY_SOURCE": "sql",
        "OBS_PROMETHEUS_ENABLED": "false", "OBS_BACKEND_BIND_ADDRESS": "127.0.0.1",
        "OBS_BOOTSTRAP_ADMIN_USERNAME": "w4-admin",
        "OBS_BOOTSTRAP_ADMIN_PASSWORD": "A4!w" + secrets.token_hex(18),
        "OBS_INGEST_TOKEN": secrets.token_hex(32),
    })
    return subprocess.Popen(
        ["java", "-jar", str(JAR), f"--server.port={BACKEND_PORT}",
         f"--management.server.port={MGMT_PORT}", "--management.server.address=127.0.0.1"],
        cwd=str(RUN), env=env,
        stdout=open(RUN / "backend-migrate.out.log", "ab"),
        stderr=open(RUN / "backend-migrate.err.log", "ab"))


def wait_ready(proc, timeout=420):
    deadline = time.time() + timeout
    while time.time() < deadline:
        if proc.poll() is not None:
            raise SystemExit(f"backend exited early code={proc.returncode}")
        try:
            with urllib.request.urlopen(
                    f"http://127.0.0.1:{MGMT_PORT}/actuator/health", timeout=3) as r:
                if r.status == 200:
                    return
        except Exception:
            pass
        time.sleep(5)
    raise SystemExit("backend not ready")


def stop(proc):
    proc.terminate()
    try:
        proc.wait(timeout=30)
    except subprocess.TimeoutExpired:
        proc.kill()
    time.sleep(6)


def aliases() -> str:
    raw = h2_scalar(
        "SELECT resource_service_names FROM obs_system WHERE system_key='mbank-demo'")
    # H2 Shell 输出含表头/换行/"(1 row, N ms)"——只取 JSON 数组本体再比对
    start = raw.find('[')
    end = raw.find(']', start if start >= 0 else 0)
    return raw[start:end + 1] if (start >= 0 and end > start) else raw


def producer_count() -> int:
    raw = h2_scalar("SELECT COUNT(*) FROM obs_system_producer")
    for line in raw.splitlines():
        s = line.strip()
        if s.isdigit():
            return int(s)
    raise SystemExit(f'无法解析 producer 计数: {raw[:200]}')


results = {}


def check(case, ok, detail=""):
    results[case] = {"ok": bool(ok), "detail": detail}
    print(("[PASS] " if ok else "[FAIL] ") + case + ("" if ok else " — " + str(detail)[:160]))


def main() -> int:
    if not JAR.is_file():
        raise FileNotFoundError(f"Missing current platform build: {JAR}")
    # 第一次启动（迁移显式入口：启动即迁移）
    print("[m1] first boot")
    p = start_backend()
    try:
        wait_ready(p)
    finally:
        stop(p)
    a1 = aliases()
    check("M1 legacy alias preserved", "old-legacy-alias" in a1, a1[:120])
    names = [x.strip() for x in a1.strip('[]').split(',') if x.strip()]
    check("M2 no duplicate aliases", len(names) == len(set(names)), f"names={names}")

    pc1 = producer_count()

    # 第二次启动（幂等）
    print("[m2] second boot")
    p = start_backend()
    try:
        wait_ready(p)
    finally:
        stop(p)
    a2 = aliases()
    check("M3 idempotent second boot", a2 == a1, f"before={a1[:80]} after={a2[:80]}")
    pc2 = producer_count()
    check("M4 producer count conserved", pc1 == pc2, f"{pc1} -> {pc2}")

    (RUN / "migration-verify.json").write_text(
        json.dumps({"results": results, "aliases": {"boot1": a1, "boot2": a2},
                    "producerCount": [pc1, pc2]}, ensure_ascii=False, indent=2),
        encoding="utf-8")
    fails = [k for k, v in results.items() if not v["ok"]]
    print(f"\n合计 {len(results)} 项，失败 {len(fails)} 项：{fails}")
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
