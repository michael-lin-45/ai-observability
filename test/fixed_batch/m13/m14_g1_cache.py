"""M1.4-R3 A5. Produce a frozen Java witness separately from the Python key computation."""
import hashlib
import json
import re
import subprocess
import zipfile
from pathlib import Path

import m13_checkers as chk
import m13_runtime as rt
import m14_g2_contract as lock
from m14_g2_contract import require

REPO = Path(__file__).resolve().parents[3]
RELEASE = REPO / 'tmp/test/releases' / lock.RELEASE
MANIFEST = REPO / 'docs/tests/observability/evidence' / lock.RELEASE / 'm14-artifact-freeze.json'
JAR = RELEASE / 'app.jar'
SOURCE = Path(__file__).with_name('G1CacheWitness.java')
NS = "m13r2:g1-tc005-live"
WINDOW = {"from": "2026-12-23T02:00:00Z", "to": "2026-12-23T02:05:00Z", "step": "5m", "systemKey": "c-tc005"}
TARGETS = {"REL-016": (777, 20), "RUN-014": (0, 2050)}


def save(path, data):
    with path.open("x", encoding="utf-8", newline="\n") as stream:
        json.dump(data, stream, indent=2, ensure_ascii=False, allow_nan=False)
        stream.write("\n")


def witness(out):
    # Extract only compile-time inputs. Execution uses the original nested JAR, never this compile path.
    require(".." not in out.parts, "witness traversal")
    out = out.resolve()
    base = rt.ALLOWED_NEW_RUN_BASE.resolve()
    require(out.is_relative_to(base) and len(out.relative_to(base).parts) >= 3, "witness outside isolated root")
    batch, stage, *_ = out.relative_to(base).parts
    require(rt.NEW_RUN_ROOT_NAME_RE.fullmatch(batch) and stage in ("A", "B"), "witness root")
    rt.assert_mutable_path(out, allowed_root=base/batch)
    out.mkdir(exist_ok=False)
    before = lock.locked_candidate(RELEASE, MANIFEST)
    save(out/"pre.json", before)
    cp, classes = out/"compile", out/"helper"
    cp.mkdir()
    classes.mkdir()
    yaml = out/"catalog.yaml"
    spec = dict(WINDOW, namespace=NS, grants=[WINDOW["systemKey"]],
                targets=[dict(metricId=k, value=v[0]) for k, v in TARGETS.items()])
    save(out/"request.json", spec)
    with zipfile.ZipFile(JAR) as jar:
        yaml.write_bytes(jar.read("BOOT-INF/classes/observability/metric-catalog-v1.yaml"))
        for name in jar.namelist():
            if re.fullmatch(r"BOOT-INF/lib/(spring-(data-(redis|keyvalue|commons)|context|beans|core|tx|aop|security-core)|jackson-(core|annotations|databind))-\d[^/]+\.jar", name):
                (cp/Path(name).name).write_bytes(jar.read(name))
            if re.fullmatch(r"BOOT-INF/classes/com/observability/(metrics/[A-Za-z0-9_$]+|redis/ObservabilityRedisKeys)\.class", name):
                path = cp/name.removeprefix("BOOT-INF/classes/")
                path.parent.mkdir(exist_ok=True, parents=True)
                path.write_bytes(jar.read(name))
    commands = [[str(rt.JAVA_HOME/"bin/javac.exe"), "-proc:none", "-encoding", "UTF-8", "-cp",
                 f"{cp};{cp}/*", "-d", str(classes), str(SOURCE)],
                [rt.JAVA_EXE, "-Xlog:class+load=info:file=helper.classes", "-Dloader.path=helper/",
                 "-Dloader.main=com.observability.metrics.G1CacheWitness", "-cp", str(JAR),
                 "org.springframework.boot.loader.launch.PropertiesLauncher"]]
    save(out/"commands.json", dict(commands=commands, sourceSha=rt.sha256_file(SOURCE)))
    for name, cmd in zip(("compile", "witness"), commands):
        with (out/(name+".log")).open("xb") as stdout, (out/(name+".err")).open("xb") as stderr:
            proc = subprocess.run(cmd, env=rt.isolated_env(), cwd=out, stdout=stdout, stderr=stderr,
                                  input=json.dumps(spec).encode(), timeout=120)
        (out/(name+".exit")).write_text(str(proc.returncode), encoding="ascii")
        proc.check_returncode()
    raw, = [line.removeprefix("G1_WITNESS=") for line in (out/"witness.log").read_text().splitlines()
            if line.startswith("G1_WITNESS=")]
    proof = json.loads(raw)
    save(out/"java.json", proof)
    require(before == lock.locked_candidate(RELEASE, MANIFEST), "post-witness candidate mismatch")
    return proof


def validate_java(proof, yaml):
    # Constructor snapshot uses definitions.toString(); live publication uses the activated document digest.
    # Neither is a key dimension. Bind embedded bytes/header/version here and the live envelope separately.
    pub = json.loads(MANIFEST.read_bytes())["catalogPublication"]
    require(rt.sha256_file(MANIFEST) == lock.FREEZE and rt.sha256_file(yaml) == pub["sourceSha256"], "embedded YAML")
    header, = [s.split(":", 1)[1].strip().strip("\"'") for s in yaml.read_text(encoding="utf-8").splitlines()
               if s.strip().startswith("source_sha256:")]
    require(proof["sourceSha256"] == header and proof["catalogVersion"] == pub["version"] == "2026-12-12.1",
            "catalog version/header")
    origin = "jar:nested:/" + JAR.as_posix() + "/!BOOT-INF/classes/!/"
    for field, path in {"cacheClass": "com/observability/metrics/CachedMetricQueryService.class",
                        "catalogClass": "com/observability/metrics/BackendMetricCatalog.class",
                        "catalogResource": "observability/metric-catalog-v1.yaml"}.items():
        require(proof[field] == origin + path, "Java code source")
    require(proof["keyPrefix"] == NS + ":metrics:query:" and set(proof["targets"]) == set(TARGETS),
            "missing target witness/prefix")
    names = chk.load_catalog_canonical_names(yaml)
    for mid, (dirty, _) in TARGETS.items():
        row = proof["targets"][mid]
        query = dict(metricId=mid, canonicalName=names[mid], window="5m", tags={},
                     grantedSystemKeys=["c-tc005"], **{k: WINDOW[k] for k in ("systemKey", "from", "to")})
        require(row["query"] == query and row["authorized"] == ["c-tc005"], "Java query scope/window/tags")
        key = chk.compute_real_metric_cache_key(proof["catalogVersion"], mid, names[mid], 1797991200000,
                                               1797991500000, "5m", "c-tc005", ["c-tc005"], {}, NS)
        chk.check_redis_cache_key_binding(row["observedGetKey"], key)
        require(key == proof["keyPrefix"] + row["fingerprint"], "Java/Python target key")
        obj = json.loads(row["encoded"])
        hit = row["hit"]
        require(obj["source"] == "dirty-redis" and hit["source"] == "redis-cache"
                and obj["sourceUpdatedAt"] == hit["sourceUpdatedAt"] and obj["points"] == hit["points"]
                and len(hit["points"]) == 1, "Java cache miss")
        for r in (obj, hit):
            pt = r["points"][0]
            require(r["metricId"] == mid and r["canonicalName"] == names[mid] and r["status"] == "FRESH"
                    and r["window"] == "5m" and pt["timestamp"] == WINDOW["to"] and pt["tags"] == {}
                    and pt["systemKey"] == "c-tc005" and type(pt["value"]) in (float, int) and pt["value"] == dirty,
                    "cache identity/value")
    return proof["targets"]


def redis(port, *args):
    # Parse RESP completely, including null, errors and partial TCP reads. No KEYS scans.
    import socket
    fields = [a.encode("utf-8") for a in args]
    packet = f"*{len(fields)}\r\n".encode() + b"".join(b"$%d\r\n" % len(s) + s + b"\r\n" for s in fields)
    with socket.create_connection(("127.0.0.1", port), timeout=5) as conn:
        conn.sendall(packet)
        with conn.makefile("rb") as stream:
            line = stream.readline(1024)
            require(line.endswith(b"\r\n"), "truncated RESP")
            if line[:1] == b"+":
                return line[1:-2].decode()
            require(line[:1] == b"$", "unexpected RESP")
            size = int(line[1:-2])
            require(0 < size <= 262144, "missing/invalid Redis value")
            value = stream.read(size)
            require(len(value) == size and stream.read(2) == b"\r\n", "truncated bulk response")
            return value.decode("utf-8")


def exercise(proof, yaml, port, post, log):
    targets = validate_java(proof, yaml)
    operations = log["operations"] = []
    def op(action, mid):
        item = targets[mid]
        args = [action, item["observedGetKey"]]
        if action == "SET":
            args += [item["encoded"]]
        rec = dict(command=action, metric=mid, key=args[1], at=rt.now_iso())
        operations.append(rec)
        rec["reply"] = redis(port, *args)
        require(rec["reply"] == ("OK" if action == "SET" else item["encoded"]), "target SET/GET mismatch")
        return rec["reply"]

    for mid in TARGETS:
        op("SET", mid)
    before = {k: op("GET", k) for k in TARGETS}
    request = dict(WINDOW, metricIds=list(TARGETS))
    log["request"] = request
    operations.append(dict(command="formal", at=rt.now_iso()))
    try:
        log["formal"] = formal = post("metrics/query/batch", request)
    finally:
        after = {k: op("GET", k) for k in TARGETS}
    require(set(formal) == set(TARGETS) and request == dict(WINDOW, metricIds=list(TARGETS)), "formal members")
    for mid, (dirty, expected) in TARGETS.items():
        r = formal[mid]
        summary = r.get("rangeSummary") or {}
        item = targets[mid]
        require(r["metricId"] == mid and r["canonicalName"] == item["query"]["canonicalName"]
                and r["status"] == summary.get("dataStatus") == "FRESH" and summary.get("state") == "COMPLETE"
                and r["source"] == summary["source"] == "fixed-batch/v1"
                and all(summary[k] == WINDOW[k] for k in ("systemKey", "from", "to")), "formal scope/source")
        chk.check_redis_pollution_plan(yaml, proof["catalogVersion"], mid, r["canonicalName"],
            before_key(operations, mid), 1797991200000, 1797991500000, "5m", "c-tc005", ["c-tc005"],
            NS, before[mid], after[mid], dirty, summary["value"], expected, item["observedGetKey"], {})
    return log


def before_key(operations, mid):
    keys = [r["key"] for r in operations if r.get("metric") == mid]
    require(len(keys) == 3 and len(set(keys)) == 1, "pollution operation identity")
    return keys[0]
