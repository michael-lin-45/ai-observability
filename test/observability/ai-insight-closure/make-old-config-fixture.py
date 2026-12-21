# -*- coding: utf-8 -*-
"""W4 旧配置夹具构造（详设82 §7）。

自有文件 H2：
  1) 用默认种子起后端建库 → 正常停库（前态保存为 *.pre.bak）
  2) 仅在夹具准备阶段（H2 Shell 直改，声明为合成旧配置）：
     - 删除 obs_system 中 mobile-ai-demo 行（模拟旧库未登记该系统）
     - 给 mbank-demo 添加自定义别名 old-legacy-alias、旧迁移检查点清零
  3) 写 manifest：明确“合成旧配置，不冒历史备份”
随后由 W4 验证脚本起后端，断言迁移 appended=true 与守恒。
"""
from __future__ import annotations

import json
import os
import secrets
import shutil
import sys
import subprocess
import time
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]
RUN = REPO / "tmp" / "test" / "ai-insight-r3" / "w4" / "oldconfig"
H2JAR = Path(os.environ.get(
    "H2_JAR",
    Path.home() / ".m2/repository/com/h2database/h2/2.3.232/h2-2.3.232.jar"))
JAR = REPO / "observability/backend/target/observability-backend-0.1.0-SNAPSHOT.jar"
BACKEND_PORT = 19191
MGMT_PORT = 19193

RUN.mkdir(parents=True, exist_ok=True)
DB = RUN / "observability"


def h2(sql: str, label: str = "") -> str:
    url = f"jdbc:h2:file:{DB.as_posix()};MODE=MySQL;DATABASE_TO_LOWER=TRUE"
    r = subprocess.run(
        ["java", "-cp", str(H2JAR), "org.h2.tools.Shell",
         "-url", url, "-user", "sa", "-password", "", "-sql", sql],
        capture_output=True, text=True, timeout=120)
    out = (r.stdout + r.stderr).strip()
    print(f"[h2 {label}] rc={r.returncode} out={out[:120]}")
    if r.returncode != 0:
        raise SystemExit(f"H2 失败: {label}: {out[:300]}")
    return out


def start_backend():
    env = dict(os.environ)
    env.update({
        "SPRING_DATASOURCE_URL": f"jdbc:h2:file:{DB.as_posix()};MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "SPRING_DATASOURCE_USERNAME": "sa",
        "SPRING_DATASOURCE_PASSWORD": "",
        "OBS_RETENTION_DAYS": "0",
        "OBS_METRIC_QUERY_SOURCE": "sql",
        "OBS_PROMETHEUS_ENABLED": "false",
        "OBS_BACKEND_BIND_ADDRESS": "127.0.0.1",
        "OBS_BOOTSTRAP_ADMIN_USERNAME": "w4-admin",
        "OBS_BOOTSTRAP_ADMIN_PASSWORD": "A4!w" + secrets.token_hex(18),
        "OBS_INGEST_TOKEN": secrets.token_hex(32),
        "NO_PROXY": "*",
    })
    proc = subprocess.Popen(
        ["java", "-jar", str(JAR),
         f"--server.port={BACKEND_PORT}",
         f"--management.server.port={MGMT_PORT}",
         "--management.server.address=127.0.0.1"],
        cwd=str(RUN), env=env,
        stdout=open(RUN / "backend.out.log", "ab"),
        stderr=open(RUN / "backend.err.log", "ab"))
    print(f"[backend] pid={proc.pid}")
    return proc


def wait_ready(proc, timeout=420):
    import urllib.request
    deadline = time.time() + timeout
    while time.time() < deadline:
        if proc.poll() is not None:
            raise SystemExit(f"后端提前退出 code={proc.returncode}")
        try:
            with urllib.request.urlopen(
                    f"http://127.0.0.1:{MGMT_PORT}/actuator/health", timeout=3) as r:
                if r.status == 200:
                    print("[backend] READY")
                    return
        except Exception:
            pass
        time.sleep(5)
    raise SystemExit("后端未就绪")


def stop_backend(proc):
    proc.terminate()
    try:
        proc.wait(timeout=30)
    except subprocess.TimeoutExpired:
        proc.kill()
    time.sleep(6)
    print("[backend] stopped")


def main() -> int:
    if not JAR.is_file():
        raise FileNotFoundError(f"Missing current platform build: {JAR}")
    # ---- 1) 默认种子建库 ----
    db_dir = DB.parent
    for f in db_dir.glob("observability.*"):
        f.unlink()
    print("[step1] 默认种子建库（起后端）")
    proc = start_backend()
    try:
        wait_ready(proc)
    finally:
        stop_backend(proc)

    # ---- 2) 前态保存 ----
    pre_bak = RUN / "observability.mv.db.pre.bak"
    shutil.copy2(RUN / "observability.mv.db", pre_bak)
    print(f"[step2] 前态已存 {pre_bak.name}")

    # ---- 3) 合成旧配置（仅本未发布夹具） ----
    print("[step3] 合成旧配置：删 mobile-ai-demo / 加旧别名 / 清检查点")
    h2("DELETE FROM obs_system WHERE system_key='mobile-ai-demo'", "del mobile-ai-demo")
    h2("UPDATE obs_system SET resource_service_names='[\"mobile-ai-bank-agent\",\"old-legacy-alias\"]' "
       "WHERE system_key='mbank-demo'", "add legacy alias")
    # 清除迁移检查点（表可能不存在则忽略）
    try:
        h2("DELETE FROM schema_migration_checkpoint WHERE id LIKE '%alias%'", "clear checkpoint")
    except SystemExit:
        print("  检查点表不存在，跳过")

    # ---- 4) manifest ----
    manifest = {
        "fixture": "old-config-synthetic",
        "declaration": "合成旧配置夹具：默认种子建库后手工模拟旧库缺登记/旧别名，"
                       "不冒充历史备份；仅用于未发布 fixture 的迁移验证",
        "preBackup": pre_bak.name,
        "mutated": ["DELETE obs_system.mobile-ai-demo",
                    "mbank-demo.resource_service_names += old-legacy-alias",
                    "迁移检查点清零（如表存在）"],
        "runDir": str(RUN),
        "backendPort": BACKEND_PORT,
    }
    (RUN / "old-config-manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"[step4] manifest 写入 old-config-manifest.json")
    return 0


if __name__ == "__main__":
    sys.exit(main())
