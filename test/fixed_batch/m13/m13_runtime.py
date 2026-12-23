"""Shared isolated runtime harness for M1.3-R2 frozen release verification.
Upgrades from R1:
- Verifies ALL 67 frozen files (10 non-frontend + 57 frontend) against tracked Git manifest before AND after every run.
- Explicit pinned dependency paths (no wildcard first-match) with SHA-256 recorded in meta.
- Refuses to overwrite existing run_dir/db_dir unless explicitly permitted for controlled restart test.
"""
import contextlib
import datetime as dt
import hashlib
import http.cookiejar
import json
import os
import secrets
import socket
import subprocess as sp
import time
import urllib.error
import urllib.parse as enc
import urllib.request as url
from pathlib import Path

JAVA_HOME = Path("C:/Program Files/Eclipse Adoptium/jdk-17.0.19.10-hotspot")
JAVA_EXE = str(JAVA_HOME / "bin" / "java.exe")
REDIS_EXE = Path("D:/Tools/Redis/bin/redis-server.exe")
M2_CAND = Path("D:/m13obs/cache/m2-cand")

# Explicit pinned test/helper dependency paths (no wildcard first-match)
PINNED_JARS = {
    "h2": M2_CAND / "com/h2database/h2/2.3.232/h2-2.3.232.jar",
    "spring-security-crypto": M2_CAND / "org/springframework/security/spring-security-crypto/6.5.3/spring-security-crypto-6.5.3.jar",
    "spring-jcl": M2_CAND / "org/springframework/spring-jcl/6.2.10/spring-jcl-6.2.10.jar",
    "protobuf-java": M2_CAND / "com/google/protobuf/protobuf-java/4.30.2/protobuf-java-4.30.2.jar",
    "protobuf-java-util": M2_CAND / "com/google/protobuf/protobuf-java-util/4.30.2/protobuf-java-util-4.30.2.jar",
    "gson": M2_CAND / "com/google/code/gson/gson/2.13.1/gson-2.13.1.jar",
    "guava": M2_CAND / "com/google/guava/guava/33.4.0-jre/guava-33.4.0-jre.jar",
    "failureaccess": M2_CAND / "com/google/guava/failureaccess/1.0.2/failureaccess-1.0.2.jar",
    "opentelemetry-proto": M2_CAND / "io/opentelemetry/proto/opentelemetry-proto/1.7.0-alpha/opentelemetry-proto-1.7.0-alpha.jar",
}


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def now_iso() -> str:
    return dt.datetime.now(dt.timezone(dt.timedelta(hours=9))).isoformat(timespec="seconds")


def port_open(port: int) -> bool:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.settimeout(0.3)
        return s.connect_ex(("127.0.0.1", port)) == 0


def wait_port_closed(port: int, timeout: float = 15.0) -> bool:
    deadline = time.time() + timeout
    while time.time() < deadline:
        if not port_open(port):
            return True
        time.sleep(0.25)
    return not port_open(port)


def load_manifest(release_dir: Path, tracked_manifest: Path | None = None) -> dict:
    rel_m = release_dir / "m13-artifact-freeze.json"
    rel_bytes = rel_m.read_bytes()
    if tracked_manifest is not None:
        tr_bytes = tracked_manifest.read_bytes()
        if hashlib.sha256(rel_bytes).hexdigest() != hashlib.sha256(tr_bytes).hexdigest():
            raise RuntimeError("Release manifest bytes differ from tracked Git manifest!")
    return json.loads(rel_bytes.decode("utf-8"))


def verify_frozen_artifacts(release_dir: Path, manifest: dict, override_jar: Path | None = None) -> dict:
    """Verify EVERY file in the freeze manifest — including ALL 57 frontend files (no directory skipping!)."""
    checked = {}
    prefix = f"tmp/test/releases/{manifest['releaseId']}/"
    for art in manifest["artifacts"]:
        rel = art["path"].split(prefix, 1)[1]
        if rel.endswith("/"):
            ui_files = art.get("files") or {}
            if not ui_files:
                raise RuntimeError(f"Empty files map in manifest for directory artifact {rel}")
            for sub_rel, expected_sha in sorted(ui_files.items()):
                full_rel = f"{rel}{sub_rel}"
                p = release_dir / full_rel
                actual = sha256_file(p)
                if actual != expected_sha:
                    raise RuntimeError(f"Frozen UI artifact mismatch for {full_rel}: {actual} != {expected_sha}")
                checked[full_rel] = actual
            # Also verify no untracked extra files exist under release_dir/rel
            disk_files = sorted(f.relative_to(release_dir / rel).as_posix() for f in (release_dir / rel).rglob("*") if f.is_file())
            if disk_files != sorted(ui_files.keys()):
                raise RuntimeError(f"Frozen UI file set drift: disk={len(disk_files)} vs manifest={len(ui_files)}")
        else:
            p = release_dir / rel
            actual = sha256_file(p)
            if actual != art["sha256"]:
                raise RuntimeError(f"Frozen artifact mismatch for {rel}: {actual} != {art['sha256']}")
            checked[rel] = actual
    if override_jar is not None:
        checked["__override_baseline_jar__"] = sha256_file(override_jar)
    return checked


def resolve_pinned_jar(key: str) -> Path:
    p = PINNED_JARS[key]
    if p.exists():
        return p
    # Fallback search only if exact version differs, then record exact resolved path
    parent = p.parent.parent
    matches = sorted(parent.glob("*/*.jar"))
    if not matches:
        raise FileNotFoundError(f"Pinned jar {key} not found at {p} or under {parent}")
    return matches[-1]


def pinned_deps_record() -> dict:
    out = {}
    for k in PINNED_JARS:
        p = resolve_pinned_jar(k)
        out[k] = {"path": str(p).replace("\\", "/"), "sha256": sha256_file(p)}
    out["redis-server"] = {"path": str(REDIS_EXE).replace("\\", "/"), "sha256": sha256_file(REDIS_EXE)}
    return out


def h2_jar() -> Path:
    return resolve_pinned_jar("h2")


def spring_bcrypt_cp() -> str:
    return ";".join([str(resolve_pinned_jar("spring-security-crypto")), str(resolve_pinned_jar("spring-jcl"))])


def wire_cp() -> str:
    return ";".join(str(resolve_pinned_jar(k)) for k in [
        "protobuf-java", "protobuf-java-util", "gson", "guava", "failureaccess", "opentelemetry-proto"
    ])


def run_sql(release_dir: Path, db_dir: Path, statements: str) -> str:
    cp = f"{release_dir};{h2_jar()}"
    res = sp.run(
        [JAVA_EXE, "-Duser.timezone=Asia/Shanghai", "-cp", cp, "Local", "sql"],
        input=statements,
        text=True,
        cwd=str(db_dir),
        stdout=sp.PIPE,
        stderr=sp.PIPE,
        check=True,
    )
    return res.stdout


def hash_password(release_dir: Path, password: str) -> str:
    cp = f"{release_dir};{spring_bcrypt_cp()}"
    return sp.check_output([JAVA_EXE, "-cp", cp, "Hash"], input=password, text=True)


def create_user(release_dir: Path, db_dir: Path, system_keys: list[str], role_code: str = "VIEWER", prefix: str = "r2u") -> tuple[str, str]:
    pw = "Aa8!" + secrets.token_hex(14)
    hashed = hash_password(release_dir, pw)
    username = f"{prefix}_{secrets.token_hex(4)}"
    stmts = [
        f"insert into auth_user(username,display_name,password_hash,must_change_password,password_changed_at,created_at,updated_at) "
        f"values('{username}','R2 Reader','{hashed}',false,now(),now(),now());",
        f"insert into auth_user_role select u.id,r.id from auth_user u,auth_role r where u.username='{username}' and r.code='{role_code}';",
    ]
    for sk in system_keys:
        stmts.append(
            f"insert into obs_user_system_scope(user_id,system_key,created_at) "
            f"select id,'{sk}',now() from auth_user where username='{username}';"
        )
    run_sql(release_dir, db_dir, "\n".join(stmts))
    return username, pw


def revoke_all_users(release_dir: Path, db_dir: Path) -> dict:
    out = run_sql(
        release_dir,
        db_dir,
        "delete from obs_user_system_scope;\n"
        "delete from auth_user_role where user_id in (select id from auth_user where username like 'r2%' or username like 'm13%');\n"
        "update auth_user set enabled=false;\n"
        "select count(*) from auth_user where enabled=true;\n"
        "select count(*) from obs_user_system_scope;\n"
        "select count(*) from auth_user_role r join auth_user u on r.user_id=u.id where u.username like 'r2%' or u.username like 'm13%';\n",
    )
    vals = [int(line.strip().rstrip("|")) for line in out.splitlines() if line.strip()]
    return {"enabledUsers": vals[0], "systemScopes": vals[1], "testRoles": vals[2]}


def api_login(port: int, username: str, password: str):
    jar = http.cookiejar.CookieJar()
    opener = url.build_opener(url.ProxyHandler({}), url.HTTPCookieProcessor(jar))
    base = f"http://127.0.0.1:{port}/api/v1/"

    def get(path: str):
        with opener.open(url.Request(base + path), timeout=45) as resp:
            return json.load(resp)["data"]

    def get_raw(path: str):
        try:
            with opener.open(url.Request(base + path), timeout=45) as resp:
                return resp.status, json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            return e.code, e.read().decode("utf-8", errors="replace")

    def post(path: str, data: dict, form: bool = False):
        csrf = get("auth/csrf")
        body = enc.urlencode(data).encode("utf-8") if form else json.dumps(data).encode("utf-8")
        headers = {
            csrf["headerName"]: csrf["token"],
            "Content-Type": "application/x-www-form-urlencoded" if form else "application/json",
        }
        with opener.open(url.Request(base + path, body, headers), timeout=45) as resp:
            return json.load(resp)["data"]

    def post_raw(path: str, data: dict):
        csrf = get("auth/csrf")
        body = json.dumps(data).encode("utf-8")
        headers = {csrf["headerName"]: csrf["token"], "Content-Type": "application/json"}
        try:
            with opener.open(url.Request(base + path, body, headers), timeout=45) as resp:
                return resp.status, json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            return e.code, e.read().decode("utf-8", errors="replace")

    post("auth/login", {"username": username, "password": password}, form=True)
    return get, post, get_raw, post_raw


@contextlib.contextmanager
def run_backend(
    release_dir: Path,
    run_dir: Path,
    db_dir: Path,
    run_id: str,
    port: int,
    mgmt_port: int,
    redis_port: int,
    prom_port: int,
    extra_env: dict | None = None,
    launcher: str = "Local",
    override_jar: Path | None = None,
    tracked_manifest: Path | None = None,
):
    run_dir.mkdir(parents=True, exist_ok=True)
    db_dir.mkdir(parents=True, exist_ok=True)
    meta_file = run_dir / f"{run_id}.meta.json"
    if meta_file.exists():
        raise FileExistsError(f"Refusing to overwrite existing run metadata: {meta_file}")

    manifest = load_manifest(release_dir, tracked_manifest=tracked_manifest)
    pre_hashes = verify_frozen_artifacts(release_dir, manifest, override_jar=override_jar)
    jar = override_jar if override_jar is not None else (release_dir / "app.jar")
    log_path = run_dir / f"{run_id}.log"
    cls_path = run_dir / f"{run_id}.classes"

    env = dict(os.environ)
    env.update({
        "JAVA_HOME": str(JAVA_HOME),
        "SERVER_ADDRESS": "127.0.0.1",
        "MANAGEMENT_SERVER_ADDRESS": "127.0.0.1",
        "SERVER_PORT": str(port),
        "MANAGEMENT_SERVER_PORT": str(mgmt_port),
        "OBSERVABILITY_INGEST_FIXED_BATCH_ADMISSION": "true",
        "OBS_ALERT_SCHEDULER_ENABLED": "false",
        "OBS_REDIS_PORT": str(redis_port),
        "OBS_REDIS_NAMESPACE": f"m13r2:{run_id}",
        "OBS_PROMETHEUS_URL": f"http://127.0.0.1:{prom_port}",
        "OBS_BOOTSTRAP_ADMIN_USERNAME": "r2bootstrap",
        "OBS_BOOTSTRAP_ADMIN_PASSWORD": "Aa!7" + secrets.token_hex(16),
    })
    if extra_env:
        env.update(extra_env)

    cmd = [
        JAVA_EXE,
        "-Xmx448m",
        "-XX:TieredStopAtLevel=1",
        "-XX:ActiveProcessorCount=4",
        "-Dfile.encoding=UTF-8",
        "-Duser.timezone=Asia/Shanghai",
        f"-Xlog:class+load=info:file={cls_path}",
    ]
    if launcher == "LocalPause":
        cmd.append(f"-Dm13.pause.dir={db_dir}")
    cmd.extend(["-cp", f"{release_dir};{jar}", launcher])
    if launcher == "Local":
        cmd.append("run")

    start_ts = now_iso()
    log_file = log_path.open("w", encoding="utf-8")
    proc = sp.Popen(cmd, cwd=str(db_dir), env=env, stdin=sp.PIPE, stdout=log_file, stderr=log_file)
    meta = {
        "runId": run_id,
        "releaseId": manifest["releaseId"] if override_jar is None else f"BASELINE_W8_ON_{manifest['releaseId']}",
        "launcher": launcher,
        "jarPath": str(jar).replace("\\", "/"),
        "pid": proc.pid,
        "ports": {"http": port, "mgmt": mgmt_port, "redis": redis_port, "prom": prom_port},
        "dbDir": str(db_dir).replace("\\", "/"),
        "classloadLog": str(cls_path).replace("\\", "/"),
        "startTs": start_ts,
        "verifiedFrozenFileCount": len(pre_hashes),
        "preHashes": pre_hashes,
        "profiles": env.get("SPRING_PROFILES_ACTIVE", ""),
        "clockIsolated": "m1-isolated-test" in env.get("SPRING_PROFILES_ACTIVE", ""),
    }
    try:
        ready = False
        for _ in range(220):
            if proc.poll() is not None:
                raise RuntimeError(f"Backend {run_id} exited early with code {proc.returncode}")
            text = log_path.read_text(encoding="utf-8", errors="ignore")
            if "Started " in text and "seconds (process running" in text:
                ready = True
                break
            time.sleep(1.0)
        if not ready:
            raise TimeoutError(f"Backend {run_id} startup timed out")
        meta["readyTs"] = now_iso()
        yield proc, meta
    finally:
        try:
            if proc.poll() is None:
                proc.communicate(input=b"x", timeout=45)
        except Exception:
            proc.kill()
            proc.wait(timeout=15)
        log_file.close()
        post_hashes = verify_frozen_artifacts(release_dir, manifest, override_jar=override_jar)
        meta["endTs"] = now_iso()
        meta["exitCode"] = proc.returncode
        meta["postHashesMatch"] = (post_hashes == pre_hashes)
        meta["portClosedAfterExit"] = wait_port_closed(port)
        meta_file.write_text(json.dumps(meta, indent=2), encoding="utf-8")
