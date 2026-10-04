"""OJ-JAVA-07 source gate for the locked 930 baseline.

This does not start the Java runtime and does not count as a live concurrent
HTTP pass. It only proves the known instance-field defect is still present on
origin/930, so a serial demo cannot be reported as the concurrency case.
"""

from __future__ import annotations

import subprocess
from pathlib import Path

REPO = Path(r"D:\GitHub\agent-core-java")
REF = "origin/930"
EXPECTED_COMMIT = "308d7bbf"
FIELD = "private TraceAgentSpan rootSpan"


def git(*args: str) -> str:
    completed = subprocess.run(
        ["git", "-C", str(REPO), *args],
        check=True,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    return completed.stdout


def main() -> None:
    head = git("rev-parse", "--short", REF).strip()
    if not head.startswith(EXPECTED_COMMIT):
        raise SystemExit(f"FAIL {REF} is {head}, expected {EXPECTED_COMMIT}")
    matches = [
        line for line in git("grep", "-n", FIELD, REF, "--", "**/OtelRail.java").splitlines()
        if FIELD in line
    ]
    if len(matches) != 1:
        raise SystemExit(f"FAIL expected one {FIELD} declaration, got {matches}")
    print(f"OJ-JAVA-07 SOURCE_DEFECT_PRESENT ref={REF}@{head}")
    print(matches[0])
    print("LIVE_CONCURRENCY NOT_RUN: do not treat a serial request as this case.")


if __name__ == "__main__":
    main()
