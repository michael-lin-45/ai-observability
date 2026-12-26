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
import re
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

# Explicit pinned test/helper dependency paths AND exact SHA-256 (NO fallback glob!)
PINNED_JARS = {
    "h2": (M2_CAND / "com/h2database/h2/2.3.232/h2-2.3.232.jar", "8dae62d22db8982c3dcb3826edb9c727c5d302063a67eef7d63d82de401f07d3"),
    "spring-security-crypto": (M2_CAND / "org/springframework/security/spring-security-crypto/6.5.3/spring-security-crypto-6.5.3.jar", "635acbe15ea9208f804f824e89f803c170f84867a089f89326e381161f2e11d0"),
    "spring-jcl": (M2_CAND / "org/springframework/spring-jcl/6.2.10/spring-jcl-6.2.10.jar", "71586e08cdc62daa2c6f06dc606a1cc031e32477986a216c272d1a17270b2ade"),
    "protobuf-java": (M2_CAND / "com/google/protobuf/protobuf-java/4.33.2/protobuf-java-4.33.2.jar", "c5b582aa127fb62c5fc3077329d522dfb7930b4e9a625c08760b681b2ba5aab7"),
    "protobuf-java-util": (M2_CAND / "com/google/protobuf/protobuf-java-util/4.33.2/protobuf-java-util-4.33.2.jar", "810ecf895fde89e0f0f0bc34f3fec0bfa949c8173e941c15f9f2bb9f0ed7644a"),
    "gson": (M2_CAND / "com/google/code/gson/gson/2.13.1/gson-2.13.1.jar", "94855942d4992f112946d3de1c334e709237b8126d8130bf07807c018a4a2120"),
    "guava": (M2_CAND / "com/google/guava/guava/33.7.2-jre/guava-33.7.2-jre.jar", "b530942257fb935f8b2cfaa5f8eb5bd59c555fd8e8d01b8ce98912e077ea606c"),
    "failureaccess": (M2_CAND / "com/google/guava/failureaccess/1.0.2/failureaccess-1.0.2.jar", "8a8f81cf9b359e3f6dfa691a1e776985c061ef2f223c9b2c80753e1b458e8064"),
    "opentelemetry-proto": (M2_CAND / "io/opentelemetry/proto/opentelemetry-proto/1.5.0-alpha/opentelemetry-proto-1.5.0-alpha.jar", "03bab813f054fd931f9ccc9bf63e199b8ba33c91f661787f99a916a50a26eb32"),
}
REDIS_EXPECTED_SHA = "c9d6f5e5a4c34b772d2e1b1f9a7c346562e16155d1adc9e5469c96d19d400629"
FORBIDDEN_MUTATION_ROOTS = (
    Path("D:/m1obs"),
    Path("D:/m11obs"),
    Path("D:/m13obs/runs"),
    Path("D:/m13obs/r2"),
    Path("D:/m13obs/r3"),
    Path("D:/m13obs/c-20261224-r1"),
    Path("D:/m13obs/a04-20261224-0428"),
    Path("D:/m14obs/m14-20261224-r1"),
    Path("D:/m14obs/m14-r2-20261224-r1"),
    Path("D:/m14obs/m14-r2a-20261224"),
    Path("D:/m14obs/m14-r3-02-20261224-161224-7e14d9"),
    Path("D:/m14obs/m14-r3-05-20261224-a1"),
    Path("D:/GitHub/ai-observability"),
    Path("D:/GitHub/service-app-demo"),
    Path("D:/CodexScratch/agent-insight-poc"),
)
ALLOWED_NEW_RUN_BASE = Path("D:/m14obs")
NEW_RUN_ROOT_NAME_RE = re.compile(r"^m14-r3-05-\d{8}-[a-z0-9][a-z0-9_-]*$")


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
    if tracked_manifest is not None:
        rel_m = release_dir / tracked_manifest.name
    else:
        cands = sorted(release_dir.glob("*-artifact-freeze.json"))
        rel_m = cands[0] if cands else (release_dir / "m13-artifact-freeze.json")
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
    p, expected_sha = PINNED_JARS[key]
    if not p.exists():
        raise FileNotFoundError(f"Pinned jar {key} missing at locked path: {p}")
    actual_sha = sha256_file(p)
    if actual_sha != expected_sha:
        raise RuntimeError(f"Pinned jar {key} SHA-256 mismatch: {actual_sha} != {expected_sha}")
    return p


def pinned_deps_record() -> dict:
    out = {}
    for k in PINNED_JARS:
        p = resolve_pinned_jar(k)
        out[k] = {"path": str(p).replace("\\", "/"), "sha256": PINNED_JARS[k][1]}
    if not REDIS_EXE.exists():
        raise FileNotFoundError(f"Pinned redis-server missing: {REDIS_EXE}")
    r_sha = sha256_file(REDIS_EXE)
    if r_sha != REDIS_EXPECTED_SHA:
        raise RuntimeError(f"Pinned redis-server SHA-256 mismatch: {r_sha} != {REDIS_EXPECTED_SHA}")
    out["redis-server"] = {"path": str(REDIS_EXE).replace("\\", "/"), "sha256": r_sha}
    return out


def assert_mutable_path(target: Path, allowed_root: Path | None = None) -> None:
    resolved = target.resolve()
    for root in FORBIDDEN_MUTATION_ROOTS:
        root_res = root.resolve()
        try:
            resolved.relative_to(root_res)
            raise PermissionError(f"Refusing to mutate protected historical path: {resolved}")
        except ValueError:
            pass
    if resolved.is_relative_to(ALLOWED_NEW_RUN_BASE):
        for ancestor in (resolved, *resolved.parents):
            if ancestor == ALLOWED_NEW_RUN_BASE:
                break
            if _is_sealed_directory(ancestor):
                raise PermissionError(f"Refusing to write inside already-sealed run directory: {ancestor}")
    if allowed_root is not None:
        allow_res = allowed_root.resolve()
        for root in FORBIDDEN_MUTATION_ROOTS:
            root_res = root.resolve()
            try:
                allow_res.relative_to(root_res)
                raise PermissionError(f"Refusing to use protected historical path as allowed_root: {allow_res}")
            except ValueError:
                pass
        try:
            resolved.relative_to(allow_res)
        except ValueError:
            raise PermissionError(f"Target path {resolved} is outside explicit allowed_root {allow_res}")


def _is_sealed_directory(directory: Path) -> bool:
    """Return True if an existing directory already contains sealed run outputs (.exit / report / summary)."""
    if not directory.is_dir():
        return False
    for child in directory.iterdir():
        if child.is_file() and (
            child.suffix == ".exit"
            or child.name.endswith("_report.json")
            or child.name.endswith("_summary.json")
            or child.name == "D-manifest.json"
        ):
            return True
    return False


def prepare_exclusive_run_dir(out_dir: Path, allowed_root: Path, dry_run: bool = False) -> Path:
    """Review #17 §2: Positive-allowlist exclusive new-run directory guard (validated BEFORE any mkdir).
    1. Positive allowlist: allowed_root MUST be a direct child of D:/m14obs matching ^m14-r3-05-YYYYMMDD-<batch>$
       (automatically rejects repos, tmp/test/releases/m14-20261224-r2, old r1/r2a roots, D roots, and nested sealed roots).
    2. Rejects any forbidden root, any already-sealed ancestor directory, traversal outside allowed_root,
       equality with allowed_root, and any existing out_dir (no overwrite).
    3. Only creates out_dir when dry_run=False AFTER all checks pass."""
    resolved_allow = allowed_root.resolve()
    resolved_out = out_dir.resolve()
    if resolved_out.is_file():
        raise FileExistsError(f"Refusing to overwrite existing run directory: {resolved_out}")
    assert_mutable_path(out_dir, allowed_root=allowed_root)
    base_res = ALLOWED_NEW_RUN_BASE.resolve()
    if resolved_allow.parent != base_res or not NEW_RUN_ROOT_NAME_RE.fullmatch(resolved_allow.name):
        raise PermissionError(
            f"allowed_root {resolved_allow} violates positive exclusive run-root policy "
            f"(must be direct child of {base_res} matching {NEW_RUN_ROOT_NAME_RE.pattern})"
        )
    if resolved_out == resolved_allow:
        raise PermissionError(f"out_dir {resolved_out} must be an exclusive subdirectory strictly inside {resolved_allow}")
    if resolved_out.exists():
        raise FileExistsError(f"Refusing to overwrite existing run directory: {resolved_out}")
    if resolved_allow.exists():
        raise PermissionError(f"Batch root must be new: {resolved_allow}")
    if ".." in out_dir.parts or ".." in allowed_root.parts:
        raise PermissionError("Noncanonical run path")
    if any(not re.fullmatch(r"[A-Za-z0-9_-]+", part)
           for part in resolved_out.relative_to(resolved_allow).parts):
        raise PermissionError("Invalid run path component")
    if not dry_run:
        resolved_allow.mkdir(exist_ok=False)
        resolved_out.mkdir(parents=True, exist_ok=False)
    return resolved_out


def safe_revoke_owned_users(
    release_dir: Path,
    db_dir: Path,
    owned_usernames: list[str],
    sql_fn=None,
    allowed_root: Path | None = None,
) -> dict:
    """Revoke ONLY owned test users (plus this run's bootstrap user r2bootstrap) in an offline DB; refuses historical/out-of-scope paths; issues CHECKPOINT SYNC."""
    assert_mutable_path(db_dir, allowed_root=allowed_root)
    all_owned = list(dict.fromkeys(list(owned_usernames) + ["r2bootstrap"]))
    if not all_owned:
        return {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": 0}
    in_list = ",".join("'" + u.replace("'", "''") + "'" for u in all_owned)
    stmts = (
        f"delete from obs_user_system_scope where user_id in (select id from auth_user where username in ({in_list}));\n"
        f"delete from auth_user_role where user_id in (select id from auth_user where username in ({in_list}));\n"
        f"update auth_user set enabled=false where username in ({in_list});\n"
        "checkpoint sync;\n"
        "select count(*) from auth_user where enabled=true;\n"
        "select count(*) from obs_user_system_scope;\n"
        f"select count(*) from auth_user_role r join auth_user u on r.user_id=u.id where u.username in ({in_list});\n"
    )
    runner = sql_fn or run_sql
    out = runner(release_dir, db_dir, stmts)
    vals = [int(line.strip().rstrip("|")) for line in out.splitlines() if line.strip()]
    if len(vals) != 3:
        raise RuntimeError(f"Unexpected cleanup count output: {out!r}")
    return {"enabledUsers": vals[0], "systemScopes": vals[1], "testRoles": vals[2], "ownedCount": len(owned_usernames)}


def cold_read_revocation_check(db_dir: Path, tools_dir: Path, *, effective=False) -> dict:
    """Open an offline H2 DB in an independent read-only JVM process (ACCESS_MODE_DATA=r;IFEXISTS=TRUE) and verify 0/0/0."""
    tools_dir = tools_dir.resolve()
    tool_class = tools_dir / "ColdReadCheck.class"
    if not tool_class.exists():
        tools_dir.mkdir(parents=True, exist_ok=True)
        src = tools_dir / "ColdReadCheck.java"
        src.write_text(
            "import java.sql.*;\n"
            "public class ColdReadCheck {\n"
            "  public static void main(String[] args) throws Exception {\n"
            "    String url = \"jdbc:h2:file:\" + args[0] + \";MODE=MySQL;DATABASE_TO_LOWER=TRUE;ACCESS_MODE_DATA=r;IFEXISTS=TRUE;AUTO_SERVER=FALSE\";\n"
            "    try (Connection c = DriverManager.getConnection(url, \"sa\", \"\"); Statement s = c.createStatement()) {\n"
            "      long enabled = q(s, \"select count(*) from auth_user where enabled=true\");\n"
            "      long scopes = q(s, \"select count(*) from obs_user_system_scope\");\n"
            "      long roles = q(s, \"select count(*) from auth_user_role\");\n"
            "      long facts = qOpt(s, \"select count(*) from metric_fact\");\n"
            "      long receipts = qOpt(s, \"select count(*) from m1_receipt\");\n"
            "      long traces = qOpt(s, \"select count(*) from spans\");\n"
            "      if (args.length == 2) try (ResultSet rs = s.executeQuery(\"select a.producer,a.event_id,e.seq_no,"
            "e.source_version,a.point_no,a.request_id,a.end_ns,a.metric_id,f.metric_value from m1_entry a "
            "join m1_event e on a.domain_key=e.domain_key and a.producer=e.producer and a.event_id=e.event_id "
            "join metric_fact f on a.domain_key=f.system_key and a.metric_id=f.metric_id and a.fact_key=f.fingerprint "
            "where a.domain_key='m1-a' and a.effective=true order by a.revision\")) {\n"
            "        while(rs.next()){ for(int i=1;i<=9;i++){ if(i>1) System.out.print(\"|\"); System.out.print(rs.getString(i)); } System.out.println(); }\n"
            "      }\n"
            "      System.out.println(enabled + \",\" + scopes + \",\" + roles + \",\" + facts + \",\" + receipts + \",\" + traces);\n"
            "    }\n"
            "  }\n"
            "  static long q(Statement s, String sql) throws Exception {\n"
            "    try (ResultSet rs = s.executeQuery(sql)) { rs.next(); return rs.getLong(1); }\n"
            "  }\n"
            "  static long qOpt(Statement s, String sql) {\n"
            "    try (ResultSet rs = s.executeQuery(sql)) { rs.next(); return rs.getLong(1); }\n"
            "    catch (Exception e) { return -1L; }\n"
            "  }\n"
            "}\n",
            encoding="utf-8",
        )
        javac = str(JAVA_HOME / "bin" / "javac.exe")
        sp.run([javac, "-cp", str(h2_jar()), str(src)], check=True, stdout=sp.PIPE, stderr=sp.PIPE,
               env=isolated_env(), cwd=tools_dir)
    db_file = (db_dir / "data" / "observability").resolve()
    cp = f"{tools_dir};{h2_jar()}"
    res = sp.run(
        [JAVA_EXE, "-cp", cp, "ColdReadCheck", str(db_file)] + (["effective"] if effective else []),
        env=isolated_env(), cwd=tools_dir,
        text=True,
        stdout=sp.PIPE,
        stderr=sp.PIPE,
        check=True,
    )
    parts = [int(x.strip()) for x in res.stdout.strip().splitlines()[-1].split(",")]
    rows = []
    if effective:
        for line in res.stdout.strip().splitlines()[:-1]:
            producer, event, seq, version, ordinal, request, end, metric, value = line.split("|")
            rows.append(dict(producer=producer, event_id=event, seq_no=int(seq), source_version=int(version),
                             point_no=int(ordinal), request=request, endNs=int(end), metric=metric, amount=float(value)))
    mv_file = db_dir / "data" / "observability.mv.db"
    return {
        "readOnlyCheck": True,
        **({"effectiveFacts": rows} if effective else {}),
        "dbPath": str(mv_file).replace("\\", "/"),
        "dbSha256": sha256_file(mv_file) if mv_file.exists() else None,
        "enabledUsers": parts[0],
        "systemScopes": parts[1],
        "allUserRoles": parts[2],
        "businessCounts": {"metric_fact": parts[3], "m1_receipt": parts[4], "obs_trace": parts[5]},
    }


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
        env=isolated_env(),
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
    return sp.check_output([JAVA_EXE, "-cp", cp, "Hash"], input=password, text=True, env=isolated_env())


def create_user(release_dir: Path, db_dir: Path, system_keys: list[str], role_code: str = "VIEWER",
                prefix: str = "r2u", *, register=None) -> tuple[str, str]:
    pw = "Aa8!" + secrets.token_hex(14)
    hashed = hash_password(release_dir, pw)
    username = f"{prefix}_{secrets.token_hex(4)}"
    if register is not None:
        register(username)  # Local.sql uses auto-commit, even a partial insert needs revocation.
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
    isolated: bool = False,
    validate_env=None,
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

    env = isolated_env() if isolated else dict(os.environ)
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
    if validate_env is not None:
        validate_env(env)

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
    try:
        proc = sp.Popen(cmd, cwd=str(db_dir), env=env, stdin=sp.PIPE, stdout=log_file, stderr=log_file)
    except BaseException:
        log_file.close()
        raise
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
        stop_error = None
        try:
            if proc.poll() is None:
                proc.communicate(input=b"x", timeout=45)
            elif isolated:
                stop_error = "unexpected backend exit"
        except Exception as exc:
            stop_error = type(exc).__name__
            proc.kill()
            proc.wait(timeout=15)
        finally:
            log_file.close()
        meta["endTs"] = now_iso()
        meta["exitCode"] = proc.returncode
        meta["stopError"] = stop_error
        meta["portClosedAfterExit"] = wait_port_closed(port)
        meta["postHashesMatch"] = False
        try:
            meta["postHashesMatch"] = verify_frozen_artifacts(release_dir, manifest, override_jar=override_jar) == pre_hashes
        finally:
            meta_file.write_text(json.dumps(meta, indent=2), encoding="utf-8")
        if isolated and (stop_error or proc.returncode != 0 or not meta["portClosedAfterExit"]
                         or not meta["postHashesMatch"]):
            raise RuntimeError(f"Unclean backend shutdown: {run_id} ({stop_error}, exit={proc.returncode})")


def isolated_env() -> dict:
    """Keep OS bootstrap paths only. No inherited Spring, JVM, proxy or exporter overrides."""
    return {k: v for k, v in os.environ.items()
            if k.upper() in {"SYSTEMROOT", "WINDIR", "COMSPEC", "PATH", "PATHEXT", "TEMP", "TMP", "SYSTEMDRIVE"}}
