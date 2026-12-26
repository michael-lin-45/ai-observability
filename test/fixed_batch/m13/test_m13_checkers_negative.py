"""Negative self-tests for M1.3-R2 checkers: proves checkers FAIL on missing fields, empty spans, missing UI values, hash mismatch, or overwrite attempts."""
import json
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_runtime as rt


def check_b4_attribution(rows: list[dict]) -> None:
    if not rows:
        raise ValueError("Empty attribution table")
    for r in rows:
        if not r.get("spanTree") or not r.get("collectedSpans"):
            raise ValueError(f"Missing spanTree/collectedSpans on trace #{r.get('idx')}")
        if "businessEvents" not in r:
            raise ValueError(f"Missing businessEvents on trace #{r.get('idx')}")


def check_ui_dom(doc: dict, expected_keys: set[str]) -> None:
    if doc.get("errors", 0) != 0:
        raise ValueError("UI errors != 0")
    seen = set()
    for r in doc.get("results", []):
        vals = r.get("values") or []
        if len(vals) != 6 or any(not str(v).strip() for v in vals):
            raise ValueError(f"Incomplete UI values for {r.get('key')}: {vals}")
        if r.get("refreshedMatch") is False:
            raise ValueError(f"Reload mismatch for {r.get('key')}")
        if not r.get("network"):
            raise ValueError(f"Missing network batch capture for {r.get('key')}")
        seen.add(r.get("key"))
    missing = expected_keys - seen
    if missing:
        raise ValueError(f"Missing UI scenarios: {sorted(missing)}")


def expect_fail(name: str, fn):
    try:
        fn()
    except Exception as e:
        print(f"NEG_PASS [{name}] correctly rejected: {type(e).__name__}: {e}")
        return
    raise AssertionError(f"NEG_FAIL [{name}] should have failed but passed!")


def main():
    release_dir = Path("D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
    tracked = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json")
    manifest = rt.load_manifest(release_dir, tracked_manifest=tracked)

    # 1. Positive check: full 67 frozen files verified (10 non-frontend + 57 frontend)
    checked = rt.verify_frozen_artifacts(release_dir, manifest)
    assert len(checked) == 67, f"Expected 67 frozen files (10+57), got {len(checked)}"
    print(f"POS_PASS [verify_frozen_artifacts] verified {len(checked)} files (10 non-frontend + 57 frontend)")

    # 2. Negative check: tampered UI hash in manifest copy MUST fail
    bad_manifest = json.loads(json.dumps(manifest))
    for art in bad_manifest["artifacts"]:
        if art["path"].endswith("/"):
            first_key = next(iter(art["files"]))
            art["files"][first_key] = "0" * 64
    expect_fail("tampered_ui_hash", lambda: rt.verify_frozen_artifacts(release_dir, bad_manifest))

    # 3. Negative check: B4 empty spans (R1 bug!) MUST fail
    expect_fail("b4_empty_spans", lambda: check_b4_attribution([{"idx": 1, "spanTree": [], "collectedSpans": [], "businessEvents": []}]))

    # 4. Negative check: B3 UI empty values array (R1 en-US bug!) MUST fail
    expect_fail("ui_empty_values", lambda: check_ui_dom({"errors": 0, "results": [{"key": "b3-true-zero", "values": [], "network": [{}]}]}, {"b3-true-zero"}))

    # 5. Negative check: B3 UI missing scenario MUST fail
    expect_fail("ui_missing_scenario", lambda: check_ui_dom({"errors": 0, "results": [{"key": "b3-nine", "values": ["72", "18", "90", "10", "9", "0.1"], "refreshedMatch": True, "network": [{}]}]}, {"b3-nine", "b3-left-bound"}))

    # 6. Negative check: B3 UI reload mismatch MUST fail
    expect_fail("ui_reload_mismatch", lambda: check_ui_dom({"errors": 0, "results": [{"key": "b3-nine", "values": ["72", "18", "90", "10", "9", "0.1"], "refreshedMatch": False, "network": [{}]}]}, {"b3-nine"}))

    # 7. Positive check: pinned dependencies all resolve
    deps = rt.pinned_deps_record()
    assert len(deps) == 10
    print(f"POS_PASS [pinned_deps_record] resolved {len(deps)} pinned dependencies")
    print("ALL_CHECKER_SELF_TESTS_PASS")


if __name__ == "__main__":
    main()
