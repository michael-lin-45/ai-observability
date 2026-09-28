#!/usr/bin/env python3
"""Generate a read-only provenance BOM for the seven local OpenJiuwen repos."""

from __future__ import annotations

import argparse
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
    )
    output = completed.stdout.strip()
    if completed.returncode != 0 and required:
        detail = completed.stderr.strip() or f"git {' '.join(arguments)} failed"
        raise RuntimeError(f"{repo_root}: {detail}")
    return output


def collect_repo_entry(name: str, repo_root: Path) -> dict[str, object]:
    if not repo_root.is_dir():
        raise FileNotFoundError(f"repository directory is missing: {repo_root}")

    commit = run_git(repo_root, ["rev-parse", "HEAD"])
    branch = run_git(repo_root, ["branch", "--show-current"], required=False) or "DETACHED"
    is_shallow = run_git(repo_root, ["rev-parse", "--is-shallow-repository"]).lower() == "true"
    visible_commits = int(run_git(repo_root, ["rev-list", "--count", "HEAD"]))
    version, version_source = resolve_declared_version(repo_root)
    version_ref = run_git(repo_root, ["describe", "--tags", "--always"], required=False)

    return {
        "name": name,
        "repository": repo_root.name,
        "ref": branch,
        "commit": commit,
        "version": version,
        "version_source": version_source,
        "version_ref": version_ref or commit[:12],
        "fetch_depth": f"shallow; visible_commits={visible_commits}" if is_shallow else f"full; visible_commits={visible_commits}",
        "is_shallow": is_shallow,
        "history_relation_status": history_relation_status(is_shallow),
        "manifest_status": "INCOMPLETE_VERSION_UNDECLARED" if version == "UNDECLARED" else "RECORDED",
    }


def collect_bom(github_root: Path) -> dict[str, object]:
    entries = [
        collect_repo_entry(name, github_root / directory)
        for name, directory in REPOSITORIES.items()
    ]
    return {
        "generated_at": datetime.now(timezone.utc).isoformat(),
        "github_root": str(github_root.resolve()),
        "repositories": entries,
        "manifest_status": "INCOMPLETE" if any(
            entry["manifest_status"] != "RECORDED" for entry in entries
        ) else "RECORDED",
    }


def render_markdown(bom: dict[str, object]) -> str:
    lines = [
        "# OpenJiuwen seven-repository compatibility BOM",
        "",
        f"Generated: `{bom['generated_at']}`",
        f"Manifest status: **{bom['manifest_status']}**",
        "",
        "| Repository | Ref | Commit | Version | Version source | Fetch depth | History relation | Status |",
        "|---|---|---|---|---|---|---|---|",
    ]
    for entry in bom["repositories"]:
        lines.append(
            "| {name} | `{ref}` | `{commit}` | `{version}` | `{version_source}` | `{fetch_depth}` | `{history_relation_status}` | `{manifest_status}` |".format(**entry)
        )
    lines.extend([
        "",
        "> Shallow repositories are explicitly marked `EVIDENCE_INSUFFICIENT`; this manifest does not infer ancestry or fetch missing history.",
        "> `UNDECLARED` means no root package version was found; `version_ref` is a source revision label, not a substitute package version.",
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
    args = parser.parse_args(argv)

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
