#!/usr/bin/env python3
"""Generate a read-only provenance BOM for the seven local OpenJiuwen repos."""

from __future__ import annotations

import argparse
import hashlib
import json
import subprocess
import sys
import tomllib
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
from pathlib import Path
from typing import Sequence


REPOSITORIES = {
    "agent-core": "openjiuwen-agent-core",
    "agent-runtime": "agent-runtime",
    "jiuwenswarm": "jiuwenswarm",
    "agent-core-java": "agent-core-java",
    "agent-runtime-java": "agent-runtime-java",
    "agent-solution": "agent-solution",
    "agent-studio": "agent-studio",
}

COMPONENT_MANIFESTS = {
    "agent-runtime": (
        "foundation/pyproject.toml", "service/pyproject.toml", "management/pyproject.toml",
        "applications/a2a_service/pyproject.toml", "applications/agent_runtime/pyproject.toml",
        "applications/runtime_capabilities/pyproject.toml", "applications/versatile_adapter/pyproject.toml",
        "applications/manager/identity_center/pyproject.toml",
        "applications/manager/manager_server/pyproject.toml",
    ),
    "agent-studio": (
        "backend/pyproject.toml", "frontend/package.json", "plugin_server/pyproject.toml",
        "sandbox_server/gateway/pyproject.toml", "sandbox_server/sandbox/pyproject.toml",
    ),
}


def collect_declared_components(name: str, repo_root: Path) -> list[dict[str, object]]:
    """Read explicit delivery units, never recurse into examples or guess a root version."""
    components = []
    for relative in COMPONENT_MANIFESTS.get(name, ()):
        manifest = repo_root / relative
        version, digest, status = "UNDECLARED", None, "MISSING"
        try:
            manifest.resolve().relative_to(repo_root.resolve())
        except ValueError:
            status = "OUTSIDE_REPOSITORY"
        else:
            if manifest.is_file():
                version, _ = resolve_declared_version(manifest.parent)
                digest = hashlib.sha256(manifest.read_bytes()).hexdigest()
                status = "RECORDED" if version != "UNDECLARED" else "UNDECLARED"
        components.append({"path": relative, "version": version,
                           "source_sha256": digest, "status": status})
    return components


def summarize_remote_status(statuses: Sequence[str]) -> str:
    if "DRIFTED" in statuses:
        return "DRIFTED"
    return "IN_SYNC" if statuses and all(s == "IN_SYNC" for s in statuses) else "REMOTE_UNAVAILABLE"


def compare_schema_provenance(previous: dict, current: dict, previous_schema_hash: str, current_schema_hash: str) -> dict:
    """Wire-schema compatibility is separate from source provenance and binary compatibility.

    Hashes must come from retained actual schema artifacts; missing proof is never compatible.
    Both evidence quadruples are retained even when only the upstream commit changed.
    """
    import re
    fields = ('repository', 'ref', 'commit', 'version', 'version_source', 'fetch_depth', 'is_shallow')
    before = {field: previous.get(field) for field in fields}
    after = {field: current.get(field) for field in fields}
    hashes_present = all(isinstance(value, str) and re.fullmatch(r'[a-f0-9]{64}', value)
                         for value in (previous_schema_hash, current_schema_hash))
    provenance_complete = all(entry.get('commit') and entry.get('ref') and entry.get('repository')
                              for entry in (before, after))
    changed = before != after
    compatible = bool(hashes_present and provenance_complete
                      and before['repository'] == after['repository']
                      and previous_schema_hash == current_schema_hash)
    if not hashes_present or not provenance_complete:
        status = 'SCHEMA_EVIDENCE_MISSING'
    elif not compatible:
        status = 'SCHEMA_REVALIDATION_REQUIRED'
    elif changed:
        status = 'SCHEMA_COMPATIBLE_PROVENANCE_CHANGED'
    else:
        status = 'SCHEMA_AND_PROVENANCE_UNCHANGED'
    return {'status': status, 'schema_compatible': compatible, 'provenance_changed': changed,
            'previous_provenance': before, 'current_provenance': after,
            'previous_schema_sha256': previous_schema_hash, 'current_schema_sha256': current_schema_hash,
            'boundary': 'Wire schema evidence only; not an SDK binary/runtime upgrade approval.'}


def resolve_declared_version(repo_root: Path) -> tuple[str, str]:
    """Return a declared root project version without executing project code."""
    pyproject = repo_root / "pyproject.toml"
    if pyproject.is_file():
        with pyproject.open("rb") as source:
            metadata = tomllib.load(source)
        version = metadata.get("project", {}).get("version")
        if version is None:
            version = metadata.get("tool", {}).get("poetry", {}).get("version")
        if isinstance(version, str) and version.strip():
            return version.strip(), "pyproject.toml"

    package_json = repo_root / "package.json"
    if package_json.is_file():
        with package_json.open(encoding="utf-8") as source:
            metadata = json.load(source)
        version = metadata.get("version")
        if isinstance(version, str) and version.strip():
            return version.strip(), "package.json"

    pom = repo_root / "pom.xml"
    if pom.is_file():
        tree = ET.parse(pom)
        root = tree.getroot()
        namespace = {"m": root.tag.partition("}")[0].lstrip("{")} if "}" in root.tag else {}
        version_element = root.find("m:version" if namespace else "version", namespace)
        version = version_element.text.strip() if version_element is not None and version_element.text else ""
        properties = root.find("m:properties" if namespace else "properties", namespace)
        if version.startswith("${") and version.endswith("}") and properties is not None:
            property_name = version[2:-1]
            property_element = properties.find(f"m:{property_name}" if namespace else property_name, namespace)
            if property_element is not None and property_element.text:
                version = property_element.text.strip()
        if version and not version.startswith("${"):
            return version, "pom.xml"

    return "UNDECLARED", "none"


def history_relation_status(is_shallow: bool) -> str:
    """Do not infer ancestry from incomplete history."""
    return "EVIDENCE_INSUFFICIENT" if is_shallow else "CHECKABLE"


def run_git(repo_root: Path, arguments: Sequence[str], *, required: bool = True) -> str:
    completed = subprocess.run(
        ["git", "-C", str(repo_root), *arguments],
        check=False,
        capture_output=True,
        text=True,
        encoding="utf-8",
        timeout=60,
    )
    output = completed.stdout.strip()
    if completed.returncode != 0 and required:
        detail = completed.stderr.strip() or f"git {' '.join(arguments)} failed"
        raise RuntimeError(f"{repo_root}: {detail}")
    return output


def get_remote_tip(repo_root: Path, ref: str) -> tuple[str | None, str]:
    """Return (remote_sha, status) for the remote tip tracked by the local checkout.

    status is one of: IN_SYNC, DRIFTED, REMOTE_UNAVAILABLE.
    Uses the branch's upstream ref (e.g. ``origin/develop``) when available, so
    local-only branches like ``dev-jiuwen`` still resolve to their real remote.
    Network/ls-remote failures degrade to REMOTE_UNAVAILABLE rather than failing the BOM.
    """
    upstream = run_git(repo_root, ["rev-parse", "--abbrev-ref", "--symbolic-full-name", "@{u}"], required=False)
    if upstream and "/" in upstream:
        remote_name, _, remote_ref = upstream.partition("/")
    else:
        remote_name, remote_ref = "origin", "HEAD"

    output = run_git(repo_root, ["ls-remote", remote_name, remote_ref], required=False)
    if not output:
        return None, "REMOTE_UNAVAILABLE"
    remote_sha = output.split()[0]
    local_sha = run_git(repo_root, ["rev-parse", "HEAD"], required=False)
    if not local_sha:
        return remote_sha, "REMOTE_UNAVAILABLE"
    status = "IN_SYNC" if remote_sha == local_sha else "DRIFTED"
    return remote_sha, status


def get_remote_latest_semver_tag(repo_root: Path) -> str | None:
    """Return the latest remote semver tag (e.g. v0.1.19) or None.

    Only plain vX.Y.Z tags are considered (peeled refs ``^{}`` and post/prerelease
    suffixes are excluded). Network failure returns None.
    """
    output = run_git(repo_root, ["ls-remote", "--tags", "origin"], required=False)
    if not output:
        return None
    tags: list[tuple[int, ...]] = []
    for line in output.splitlines():
        parts = line.split()
        if len(parts) < 2:
            continue
        ref = parts[1]
        if not ref.startswith("refs/tags/") or ref.endswith("^{}"):
            continue
        tag = ref[len("refs/tags/"):]
        # Only accept plain vMAJOR.MINOR.PATCH
        if not tag.startswith("v"):
            continue
        try:
            nums = tuple(int(p) for p in tag[1:].split("."))
        except ValueError:
            continue
        if len(nums) == 3:
            tags.append((nums, tag))
    if not tags:
        return None
    tags.sort(key=lambda item: item[0])
    return tags[-1][1]


def collect_repo_entry(name: str, repo_root: Path) -> dict[str, object]:
    if not repo_root.is_dir():
        raise FileNotFoundError(f"repository directory is missing: {repo_root}")

    commit = run_git(repo_root, ["rev-parse", "HEAD"])
    branch = run_git(repo_root, ["branch", "--show-current"], required=False) or "DETACHED"
    is_shallow = run_git(repo_root, ["rev-parse", "--is-shallow-repository"]).lower() == "true"
    visible_commits = int(run_git(repo_root, ["rev-list", "--count", "HEAD"]))
    version, version_source = resolve_declared_version(repo_root)
    components = collect_declared_components(name, repo_root) if version == "UNDECLARED" else []
    components_complete = bool(components) and all(c["status"] == "RECORDED" for c in components)
    version_ref = run_git(repo_root, ["describe", "--tags", "--always"], required=False)

    remote_tip, remote_status = get_remote_tip(repo_root, branch)

    entry: dict[str, object] = {
        "name": name,
        "repository": repo_root.name,
        "ref": branch,
        "commit": commit,
        "version": version,
        "version_source": version_source,
        "version_scope": "root" if version != "UNDECLARED" else "components" if components else "none",
        "components": components,
        "version_ref": version_ref or commit[:12],
        "fetch_depth": f"shallow; visible_commits={visible_commits}" if is_shallow else f"full; visible_commits={visible_commits}",
        "is_shallow": is_shallow,
        "history_relation_status": history_relation_status(is_shallow),
        "remote_tip": remote_tip,
        "remote_status": remote_status,
        "manifest_status": "RECORDED" if version != "UNDECLARED" else
            "RECORDED_COMPONENTS" if components_complete else "INCOMPLETE_VERSION_UNDECLARED",
    }

    # Python SDK dual-version rule (R-52②): record both pyproject and remote tag.
    if version_source == "pyproject.toml":
        entry["version_remote_tag"] = get_remote_latest_semver_tag(repo_root)

    # Java dev-jiuwen disclosure note (R-52①): distinguish our patch line from the
    # delivery baseline pinned by agent-runtime-java pom (0.1.16/core 0.1.16/930).
    if branch == "dev-jiuwen" and version_source == "pom.xml":
        entry["note"] = "dev-jiuwen is our patched line; delivery baseline is runtime-java pom 0.1.3 / core 0.1.16 / 930 (OJ-DD-14)."

    return entry


def collect_bom(github_root: Path) -> dict[str, object]:
    entries = [
        collect_repo_entry(name, github_root / directory)
        for name, directory in REPOSITORIES.items()
    ]
    return {
        "schema_version": 2,
        "generated_at": datetime.now(timezone.utc).isoformat(),
        "github_root": str(github_root.resolve()),
        "repositories": entries,
        "manifest_status": "INCOMPLETE" if any(
            entry["manifest_status"] not in {"RECORDED", "RECORDED_COMPONENTS"} for entry in entries
        ) else "RECORDED",
        "drift_status": summarize_remote_status([entry["remote_status"] for entry in entries]),
    }


def render_markdown(bom: dict[str, object]) -> str:
    lines = [
        "# OpenJiuwen seven-repository compatibility BOM",
        "",
        f"Generated: `{bom['generated_at']}`",
        f"Manifest status: **{bom['manifest_status']}**",
        f"Drift status: **{bom['drift_status']}**",
        "",
        "| Repository | Ref | Commit | Version | Version source | Remote tag | Remote tip | Remote status | Fetch depth | History relation | Status |",
        "|---|---|---|---|---|---|---|---|---|---|---|",
    ]
    for entry in bom["repositories"]:
        remote_tag = entry.get("version_remote_tag", "-") or "-"
        remote_tip = entry.get("remote_tip")
        remote_tip_short = remote_tip[:12] if remote_tip else "-"
        lines.append(
            "| {name} | `{ref}` | `{commit}` | `{version}` | `{version_source}` | `{remote_tag}` | `{remote_tip_short}` | `{remote_status}` | `{fetch_depth}` | `{history_relation_status}` | `{manifest_status}` |".format(
                remote_tag=remote_tag,
                remote_tip_short=remote_tip_short,
                **entry,
            )
        )
    notes = []
    seen_notes: set[str] = set()
    for entry in bom["repositories"]:
        note = entry.get("note")
        if note and note not in seen_notes:
            seen_notes.add(note)
            notes.append(note)
    if notes:
        lines.extend(["", "**Notes:**", *[f"- {note}" for note in notes]])
    for entry in bom["repositories"]:
        if entry.get("components"):
            lines.extend(["", f"## {entry['name']} declared components (no unified root version)", "",
                          "| Path | Declared version | Manifest SHA256 | Status |", "|---|---|---|---|"])
            for component in entry["components"]:
                lines.append("| `{path}` | `{version}` | `{source_sha256}` | `{status}` |".format(**component))
    lines.extend([
        "",
        "> Shallow repositories are explicitly marked `EVIDENCE_INSUFFICIENT`; this manifest does not infer ancestry or fetch missing history.",
        "> `UNDECLARED` means no root package version was found; `RECORDED_COMPONENTS` means the explicit component versions are complete, not a unified root version or compatibility pass. `version_ref` is not a substitute package version.",
        "> `remote_status` compares local `HEAD` with `origin <ref>` via `git ls-remote`; `DRIFTED` means the remote tip differs from the local checkout. `REMOTE_UNAVAILABLE` means the remote could not be reached (network/offline) and does not fail the BOM.",
        "> For Python SDKs, `version` comes from `pyproject.toml` and `Remote tag` is the latest remote semver tag — both are recorded because the two can diverge (e.g. pyproject=0.1.16 vs tag=v0.1.19).",
        "",
    ])
    return "\n".join(lines)


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--github-root", type=Path, default=Path(r"D:\GitHub"))
    parser.add_argument(
        "--output",
        type=Path,
        default=Path("tmp/test/observability-openjiuwen-progress/openjiuwen-compatibility-bom.json"),
    )
    parser.add_argument("--markdown", type=Path)
    parser.add_argument("--previous-entry", type=Path)
    parser.add_argument("--current-entry", type=Path)
    parser.add_argument("--previous-schema", type=Path)
    parser.add_argument("--current-schema", type=Path)
    parser.add_argument("--comparison-output", type=Path)
    args = parser.parse_args(argv)

    comparison = (args.previous_entry, args.current_entry, args.previous_schema, args.current_schema, args.comparison_output)
    if any(comparison):
        if not all(comparison):
            parser.error("Schema comparison requires both entries, both retained schema files, and an explicit comparison output")
        try:
            if args.comparison_output.resolve() in {path.resolve() for path in comparison[:-1]}:
                raise ValueError("Comparison output cannot overwrite evidence inputs")
            previous = json.loads(args.previous_entry.read_text(encoding='utf-8'))
            current = json.loads(args.current_entry.read_text(encoding='utf-8'))
            if not isinstance(previous, dict) or not isinstance(current, dict):
                raise ValueError("Evidence entries must be objects")
            result = compare_schema_provenance(previous, current,
                    hashlib.sha256(args.previous_schema.read_bytes()).hexdigest(),
                    hashlib.sha256(args.current_schema.read_bytes()).hexdigest())
            args.comparison_output.parent.mkdir(parents=True, exist_ok=True)
            args.comparison_output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
            print('SCHEMA_COMPARISON_STATUS=' + result['status'])
            return 0 if result['schema_compatible'] else 1
        except (OSError, ValueError, TypeError) as error:
            print('Schema comparison failed: ' + type(error).__name__, file=sys.stderr)
            return 2

    try:
        bom = collect_bom(args.github_root)
    except (FileNotFoundError, RuntimeError, OSError, ET.ParseError, json.JSONDecodeError) as error:
        print(f"BOM generation failed: {error}", file=sys.stderr)
        return 2

    markdown_path = args.markdown or args.output.with_suffix(".md")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    markdown_path.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(bom, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    markdown_path.write_text(render_markdown(bom), encoding="utf-8")
    print(f"BOM_JSON={args.output}")
    print(f"BOM_MARKDOWN={markdown_path}")
    print(f"BOM_STATUS={bom['manifest_status']}")
    return 0 if bom["manifest_status"] == "RECORDED" else 1


if __name__ == "__main__":
    raise SystemExit(main())
