"""Freeze an immutable M1.3 release candidate and emit sanitized manifest."""
import argparse
import datetime as dt
import hashlib
import json
import os
import shutil
import stat
import subprocess as sp
import zipfile
from pathlib import Path


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def git_out(repo: Path, *args: str) -> str:
    return sp.check_output(["git", "-C", str(repo), *args], text=True).strip()


def set_readonly_tree(path: Path) -> None:
    if path.is_file():
        os.chmod(path, stat.S_IREAD)
        return
    for p in path.rglob("*"):
        if p.is_file():
            os.chmod(p, stat.S_IREAD)


def copy_no_link(src: Path, dst: Path) -> None:
    if dst.exists():
        raise FileExistsError(f"Refusing to overwrite existing frozen target: {dst}")
    if src.is_dir():
        dst.mkdir(parents=True, exist_ok=False)
        for item in sorted(src.rglob("*")):
            rel = item.relative_to(src)
            target = dst / rel
            if item.is_dir():
                target.mkdir(parents=True, exist_ok=True)
            else:
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(item, target)
    else:
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src, dst)


def jar_embedded_hashes(jar_path: Path) -> dict:
    embedded = {}
    with zipfile.ZipFile(jar_path) as z:
        for name in sorted(z.namelist()):
            if name.endswith((
                ".jar",
                ".yml",
                ".yaml",
                "m1-online.sql",
                "MetricsQueryService.class",
                "FixedBatchQuery.class",
                "OnlineMetricLedger.class",
                "OnlineSnapshot.class",
                "OnlineSignalLedger.class",
                "TraceQueryService.class",
                "CommittedTrendExporter.class",
            )):
                embedded[name] = hashlib.sha256(z.read(name)).hexdigest()
    return embedded


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo", required=True)
    ap.add_argument("--release-id", required=True)
    ap.add_argument("--round", default="M1.3")
    ap.add_argument("--backend-jar", required=True)
    ap.add_argument("--frontend-dist", required=True)
    ap.add_argument("--launchers-dir", required=True)
    ap.add_argument("--collector-exe", required=True)
    ap.add_argument("--prometheus-exe", required=True)
    ap.add_argument("--baseline-jar", required=True)
    ap.add_argument("--java-version", required=True)
    ap.add_argument("--maven-version", required=True)
    ap.add_argument("--node-version", required=True)
    args = ap.parse_args()

    repo = Path(args.repo).resolve()
    release_dir = repo / "tmp" / "test" / "releases" / args.release_id
    evidence_dir = repo / "docs" / "tests" / "observability" / "evidence" / args.release_id
    if release_dir.exists():
        raise FileExistsError(f"Release directory already exists: {release_dir}")
    evidence_dir.mkdir(parents=True, exist_ok=True)
    release_dir.mkdir(parents=True, exist_ok=False)

    head = git_out(repo, "rev-parse", "HEAD")
    branch = git_out(repo, "rev-parse", "--abbrev-ref", "HEAD")
    dirty = git_out(repo, "status", "--porcelain")

    source_trees = {}
    for sub in [
        "observability/backend/src/main",
        "observability/backend/pom.xml",
        "observability/frontend/src",
        "observability/frontend/package-lock.json",
        "observability/deploy",
        "test/fixed_batch/m13/launchers",
    ]:
        try:
            source_trees[sub] = git_out(repo, "rev-parse", f"HEAD:{sub}")
        except sp.CalledProcessError:
            source_trees[sub] = "UNTRACKED_OR_ABSENT"

    now_iso = dt.datetime.now(dt.timezone(dt.timedelta(hours=9))).isoformat(timespec="seconds")

    # Copy all runtime artifacts into immutable release_dir
    jar_src = Path(args.backend_jar).resolve()
    jar_dst = release_dir / "app.jar"
    copy_no_link(jar_src, jar_dst)

    ui_src = Path(args.frontend_dist).resolve()
    ui_dst = release_dir / "frontend"
    copy_no_link(ui_src, ui_dst)

    launchers_src = Path(args.launchers_dir).resolve()
    for cls in ["Local.class", "LocalPause.class", "Hash.class", "Wire.class"]:
        copy_no_link(launchers_src / cls, release_dir / cls)

    col_src = Path(args.collector_exe).resolve()
    col_dst = release_dir / "tools" / "collector.exe"
    copy_no_link(col_src, col_dst)

    prom_src = Path(args.prometheus_exe).resolve()
    prom_dst = release_dir / "tools" / "prometheus.exe"
    copy_no_link(prom_src, prom_dst)

    # Copy controlled deploy configs from repo
    cfg_map = {
        "config/config-m1-committed.yaml": repo / "observability/deploy/otel-collector/config-m1-committed.yaml",
        "config/prometheus-m1-committed.yml": repo / "observability/deploy/prometheus/prometheus-m1-committed.yml",
        "config/recording-m1-committed.yml": repo / "observability/deploy/prometheus/recording-m1-committed.yml",
    }
    for rel_dst, src_file in cfg_map.items():
        copy_no_link(src_file, release_dir / rel_dst)

    # Build artifact list with SHA-256 and built timestamps
    artifacts = []

    def add_art(rel_path: str, built_src: Path, extra: dict | None = None):
        p = release_dir / rel_path
        mtime = dt.datetime.fromtimestamp(built_src.stat().st_mtime, dt.timezone(dt.timedelta(hours=9))).isoformat(timespec="seconds")
        entry = {
            "path": f"tmp/test/releases/{args.release_id}/{rel_path.replace(os.sep, '/')}",
            "sha256": sha256_file(p),
            "size": p.stat().st_size,
            "built": mtime,
        }
        if extra:
            entry.update(extra)
        artifacts.append(entry)

    add_art("app.jar", jar_src, {"embeddedCount": len(jar_embedded_hashes(jar_dst)), "embedded": jar_embedded_hashes(jar_dst)})
    for cls in ["Local.class", "LocalPause.class", "Hash.class", "Wire.class"]:
        add_art(cls, launchers_src / cls)
    add_art("tools/collector.exe", col_src, {"role": "otelcol-contrib-0.156.0"})
    add_art("tools/prometheus.exe", prom_src, {"role": "prometheus-3.14.0"})
    for rel_dst, src_file in cfg_map.items():
        add_art(rel_dst, src_file)

    ui_assets = {}
    for f in sorted(ui_dst.rglob("*")):
        if f.is_file():
            rel = f.relative_to(ui_dst).as_posix()
            ui_assets[rel] = sha256_file(f)
    ui_index_hash = hashlib.sha256(json.dumps(ui_assets, sort_keys=True).encode()).hexdigest()
    artifacts.append({
        "path": f"tmp/test/releases/{args.release_id}/frontend/",
        "sha256": ui_index_hash,
        "fileCount": len(ui_assets),
        "built": now_iso,
        "files": ui_assets,
    })

    baseline_path = Path(args.baseline_jar).resolve()
    manifest = {
        "round": args.round,
        "releaseId": args.release_id,
        "generatedAt": now_iso,
        "source": {
            "repo": "ai-observability",
            "branch": branch,
            "commit": head,
            "workingTreeClean": (dirty == ""),
            "dirtySummary": dirty.splitlines() if dirty else [],
            "trees": source_trees,
            "catalogYamlSha256": sha256_file(repo / "observability/backend/src/main/resources/metrics/metric-catalog-v1.yaml")
            if (repo / "observability/backend/src/main/resources/metrics/metric-catalog-v1.yaml").exists()
            else "SEE_EMBEDDED_JAR",
            "packageLockSha256": sha256_file(repo / "observability/frontend/package-lock.json"),
        },
        "toolchain": {
            "java": args.java_version,
            "maven": args.maven_version,
            "node": args.node_version,
        },
        "baseline": {
            "w8RollbackJarPath": str(baseline_path).replace("\\", "/"),
            "w8RollbackJarSha256": sha256_file(baseline_path),
            "w8SourceCommit": "e4da0acd318d9e93376f58187a0fd6eb829e9cb1",
        },
        "artifacts": artifacts,
    }

    manifest_bytes = (json.dumps(manifest, indent=2, ensure_ascii=False) + "\n").encode("utf-8")
    (release_dir / "m13-artifact-freeze.json").write_bytes(manifest_bytes)
    (evidence_dir / "m13-artifact-freeze.json").write_bytes(manifest_bytes)

    set_readonly_tree(release_dir)

    print(json.dumps({
        "releaseId": args.release_id,
        "releaseDir": str(release_dir),
        "evidenceManifest": str(evidence_dir / "m13-artifact-freeze.json"),
        "manifestSha256": hashlib.sha256(manifest_bytes).hexdigest(),
        "appJarSha256": sha256_file(jar_dst),
        "uiFileCount": len(ui_assets),
        "uiIndexSha256": ui_index_hash,
    }, indent=2))


if __name__ == "__main__":
    main()
