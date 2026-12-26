"""Build & freeze M1.4 candidate release (Path B: independent copy, precompiled launchers, full manifest).

Never touches old m13-20261224-r1 release or manifest.
"""
import argparse
import datetime as dt
import hashlib
import json
import shutil
import subprocess as sp
import sys
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_runtime as rt

REPO = Path("D:/GitHub/ai-observability")
MANIFEST_NAME = "m14-artifact-freeze.json"

OLD_REL = REPO / "tmp/test/releases/m13-20261224-r1"
LAUNCHERS_SRC = REPO / "test/fixed_batch/m13/launchers"
RECEIPT_WIRE_SRC = REPO / "test/fixed_batch/ReceiptWire.java"
BACKEND_JAR = REPO / "observability/backend/target/observability-backend-0.1.0-SNAPSHOT.jar"
FRONTEND_DIST = REPO / "observability/frontend/dist"
DEPLOY_DIR = REPO / "observability/deploy"
JAVAC = str(rt.JAVA_HOME / "bin" / "javac.exe")


def git_out(*args: str) -> str:
    return sp.check_output(["git", "-C", str(REPO), *args], text=True).strip()


def mtime_iso(p: Path) -> str:
    return dt.datetime.fromtimestamp(p.stat().st_mtime, dt.timezone(dt.timedelta(hours=9))).isoformat(timespec="seconds")


def jar_embedded_hashes(jar_path: Path) -> dict:
    embedded = {}
    key_prefixes = (
        "BOOT-INF/classes/application",
        "BOOT-INF/classes/m1-online.sql",
        "BOOT-INF/classes/observability/metric-catalog-v1.yaml",
        "BOOT-INF/classes/semantic-mapping/",
        "BOOT-INF/classes/com/observability/metrics/FixedBatchQuery.class",
        "BOOT-INF/classes/com/observability/metrics/OnlineMetricLedger.class",
        "BOOT-INF/classes/com/observability/metrics/OnlineSignalLedger.class",
        "BOOT-INF/classes/com/observability/metrics/OnlineSnapshot.class",
        "BOOT-INF/classes/com/observability/security/CommittedTrendExporter.class",
        "BOOT-INF/classes/com/observability/service/MetricsQueryService.class",
        "BOOT-INF/classes/com/observability/service/TraceQueryService.class",
        "BOOT-INF/lib/",
    )
    with zipfile.ZipFile(jar_path, "r") as zf:
        for name in sorted(zf.namelist()):
            if name.endswith("/"):
                continue
            if any(name.startswith(p) for p in key_prefixes):
                embedded[name] = hashlib.sha256(zf.read(name)).hexdigest()
    return embedded


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-id", default="m14-20261224-r2")
    ap.add_argument("--round", default="M1.4-R2-OptionA")
    args = ap.parse_args()
    RELEASE_ID = args.release_id
    RELEASE_DIR = REPO / "tmp/test/releases" / RELEASE_ID
    TRACKED_DIR = REPO / "docs/tests/observability/evidence" / RELEASE_ID

    if RELEASE_DIR.exists():
        raise FileExistsError(f"Refusing to overwrite existing release dir: {RELEASE_DIR}")
    if (TRACKED_DIR / MANIFEST_NAME).exists():
        raise FileExistsError(f"Refusing to overwrite existing tracked manifest: {TRACKED_DIR / MANIFEST_NAME}")
    dirty_lines = [l for l in git_out("status", "--porcelain").splitlines() if l.strip()]
    if dirty_lines:
        raise RuntimeError(f"Working tree must be clean before freezing candidate! dirty={dirty_lines}")
    assert BACKEND_JAR.is_file(), f"Freshly built backend JAR missing: {BACKEND_JAR}"
    assert FRONTEND_DIST.is_dir() and (FRONTEND_DIST / "index.html").is_file(), f"Freshly built frontend dist missing: {FRONTEND_DIST}"

    RELEASE_DIR.mkdir(parents=True, exist_ok=False)
    (RELEASE_DIR / "tools").mkdir()
    (RELEASE_DIR / "config").mkdir()

    # 1. Copy freshly built backend JAR
    dst_jar = RELEASE_DIR / "app.jar"
    shutil.copy2(BACKEND_JAR, dst_jar)

    # 2. Precompile launchers against fresh app.jar / pinned deps
    sp.run([JAVAC, "-cp", str(dst_jar), "-d", str(RELEASE_DIR), str(LAUNCHERS_SRC / "Local.java"), str(LAUNCHERS_SRC / "LocalPause.java")], check=True)
    sp.run([JAVAC, "-cp", rt.spring_bcrypt_cp(), "-d", str(RELEASE_DIR), str(LAUNCHERS_SRC / "Hash.java")], check=True)
    wire_cp = ";".join([
        str(rt.resolve_pinned_jar("protobuf-java")),
        str(rt.resolve_pinned_jar("protobuf-java-util")),
        str(rt.resolve_pinned_jar("gson")),
        str(rt.resolve_pinned_jar("guava")),
        str(rt.resolve_pinned_jar("failureaccess")),
        str(rt.resolve_pinned_jar("opentelemetry-proto")),
    ])
    sp.run([JAVAC, "-cp", wire_cp, "-d", str(RELEASE_DIR), str(LAUNCHERS_SRC / "Wire.java"), str(RECEIPT_WIRE_SRC)], check=True)

    # 3. Independent copy of collector & prometheus binaries + deploy configs
    shutil.copy2(OLD_REL / "tools/collector.exe", RELEASE_DIR / "tools/collector.exe")
    shutil.copy2(OLD_REL / "tools/prometheus.exe", RELEASE_DIR / "tools/prometheus.exe")
    shutil.copy2(REPO / "observability/otel-collector/config-m1-committed.yaml", RELEASE_DIR / "config/config-m1-committed.yaml")
    shutil.copy2(REPO / "observability/prometheus/prometheus-m1-committed.yml", RELEASE_DIR / "config/prometheus-m1-committed.yml")
    shutil.copy2(REPO / "observability/prometheus/recording-m1-committed.yml", RELEASE_DIR / "config/recording-m1-committed.yml")

    # 4. Independent copy of freshly built frontend dist
    dst_ui = RELEASE_DIR / "frontend"
    shutil.copytree(FRONTEND_DIST, dst_ui)

    # 5. Build manifest
    embedded = jar_embedded_hashes(dst_jar)
    artifacts = [
        {
            "path": f"tmp/test/releases/{RELEASE_ID}/app.jar",
            "sha256": rt.sha256_file(dst_jar),
            "size": dst_jar.stat().st_size,
            "built": mtime_iso(dst_jar),
            "embeddedCount": len(embedded),
            "embedded": embedded,
        }
    ]
    for cls in ("Local.class", "LocalPause.class", "Hash.class", "Wire.class", "ReceiptWire.class"):
        p = RELEASE_DIR / cls
        artifacts.append({
            "path": f"tmp/test/releases/{RELEASE_ID}/{cls}",
            "sha256": rt.sha256_file(p),
            "size": p.stat().st_size,
            "built": mtime_iso(p),
        })
    for rel, role in (("tools/collector.exe", "otelcol-contrib-0.156.0"), ("tools/prometheus.exe", "prometheus-3.14.0")):
        p = RELEASE_DIR / rel
        artifacts.append({
            "path": f"tmp/test/releases/{RELEASE_ID}/{rel}",
            "sha256": rt.sha256_file(p),
            "size": p.stat().st_size,
            "built": mtime_iso(p),
            "role": role,
        })
    for cfg in ("config/config-m1-committed.yaml", "config/prometheus-m1-committed.yml", "config/recording-m1-committed.yml"):
        p = RELEASE_DIR / cfg
        artifacts.append({
            "path": f"tmp/test/releases/{RELEASE_ID}/{cfg}",
            "sha256": rt.sha256_file(p),
            "size": p.stat().st_size,
            "built": mtime_iso(p),
        })

    ui_files = {}
    ui_hash_acc = hashlib.sha256()
    for f in sorted(dst_ui.rglob("*")):
        if f.is_file():
            rel = f.relative_to(dst_ui).as_posix()
            h = rt.sha256_file(f)
            ui_files[rel] = h
            ui_hash_acc.update(f"{rel}:{h}\n".encode("utf-8"))
    artifacts.append({
        "path": f"tmp/test/releases/{RELEASE_ID}/frontend/",
        "sha256": ui_hash_acc.hexdigest(),
        "fileCount": len(ui_files),
        "built": rt.now_iso(),
        "files": ui_files,
    })

    catalog_yaml = REPO / "observability/backend/src/main/resources/observability/metric-catalog-v1.yaml"
    pkg_lock = REPO / "observability/frontend/package-lock.json"
    manifest = {
        "round": args.round,
        "releaseId": RELEASE_ID,
        "generatedAt": rt.now_iso(),
        "catalogPublication": {
            "version": "2026-12-12.1",
            "status": "ACTIVE",
            "sourceSha256": rt.sha256_file(catalog_yaml),
        },
        "source": {
            "repo": "ai-observability",
            "branch": git_out("rev-parse", "--abbrev-ref", "HEAD"),
            "commit": git_out("rev-parse", "HEAD"),
            "workingTreeClean": True,
            "dirtySummary": [],
            "trees": {
                "observability/backend/src/main": git_out("rev-parse", "HEAD:observability/backend/src/main"),
                "observability/backend/pom.xml": git_out("rev-parse", "HEAD:observability/backend/pom.xml"),
                "observability/frontend/src": git_out("rev-parse", "HEAD:observability/frontend/src"),
                "observability/frontend/package-lock.json": git_out("rev-parse", "HEAD:observability/frontend/package-lock.json"),
                "observability/deploy": git_out("rev-parse", "HEAD:observability/deploy"),
                "test/fixed_batch/m13/launchers": git_out("rev-parse", "HEAD:test/fixed_batch/m13/launchers"),
            },
            "catalogYamlSha256": rt.sha256_file(catalog_yaml),
            "packageLockSha256": rt.sha256_file(pkg_lock),
        },
        "toolchain": {
            "java": "Temurin 17.0.19+10 (C:/Program Files/Eclipse Adoptium/jdk-17.0.19.10-hotspot)",
            "maven": "Apache Maven 3.9.16 (D:/Program Files/apache-maven-3.9.16, JAVA_HOME=Temurin 17.0.19+10, -Dfile.encoding=UTF-8)",
            "node": "Node 24.16.0 / npm 11.16.0 / Vite / Vitest / Playwright",
        },
        "baseline": {
            "w8RollbackJarPath": "D:/m13obs/baseline/w8/app.jar",
            "w8RollbackJarSha256": rt.sha256_file(Path("D:/m13obs/baseline/w8/app.jar")),
            "w8SourceCommit": "e4da0acd318d9e93376f58187a0fd6eb829e9cb1",
        },
        "pinnedDependencies": rt.pinned_deps_record(),
        "totalFrozenFileCount": (len(artifacts) - 1) + len(ui_files),
        "artifacts": artifacts,
    }

    manifest_bytes = (json.dumps(manifest, indent=2, ensure_ascii=False) + "\n").encode("utf-8")
    (RELEASE_DIR / MANIFEST_NAME).write_bytes(manifest_bytes)
    TRACKED_DIR.mkdir(parents=True, exist_ok=True)
    (TRACKED_DIR / MANIFEST_NAME).write_bytes(manifest_bytes)

    # Self-verify immediately
    verified = rt.verify_frozen_artifacts(RELEASE_DIR, rt.load_manifest(RELEASE_DIR, TRACKED_DIR / MANIFEST_NAME))
    m_sha = hashlib.sha256(manifest_bytes).hexdigest()
    print(f"M14_FREEZE_OK releaseId={RELEASE_ID} files={len(verified)} manifestSha256={m_sha}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
