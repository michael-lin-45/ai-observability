"""Global offline audit for M1.4 isolated root D:/m14obs/m14-20261224-r1."""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_checkers as chk
import m13_runtime as rt

M14_ROOT = Path("D:/m14obs/m14-20261224-r1")
RUNS_DIR = M14_ROOT / "runs"
TOOLS_DIR = M14_ROOT / "tools"
OUT_FILE = M14_ROOT / "offline/final_m14_audit.json"


def main() -> int:
    metas = sorted(RUNS_DIR.rglob("*.meta.json"))
    meta_ok = 0
    meta_issues = []
    for mp in metas:
        m = json.loads(mp.read_text(encoding="utf-8"))
        cnt = m.get("verifiedFrozenFileCount") or len(m.get("preHashes") or {})
        if cnt not in (67, 68) or m.get("postHashesMatch") is not True or m.get("portClosedAfterExit") is not True:
            meta_issues.append({"path": str(mp), "cnt": cnt, "postMatch": m.get("postHashesMatch"), "portClosed": m.get("portClosedAfterExit")})
        else:
            meta_ok += 1

    dbs = sorted(RUNS_DIR.rglob("observability.mv.db"))
    db_checks = []
    for mv in dbs:
        db_dir = mv.parent.parent
        cr = rt.cold_read_revocation_check(db_dir, TOOLS_DIR)
        chk.check_cold_read_revocation(cr)
        db_checks.append(cr)

    total_bytes = sum(f.stat().st_size for f in M14_ROOT.rglob("*") if f.is_file())
    summary = {
        "ts": rt.now_iso(),
        "root": str(M14_ROOT).replace("\\", "/"),
        "sizeMiB": round(total_bytes / (1024 * 1024), 2),
        "metaTotal": len(metas),
        "metaAllValid": meta_ok == len(metas) and not meta_issues,
        "metaIssues": meta_issues,
        "dbTotal": len(dbs),
        "dbAllZeroColdRead": len(db_checks) == len(dbs),
        "dbChecks": db_checks,
    }
    OUT_FILE.parent.mkdir(parents=True, exist_ok=True)
    OUT_FILE.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"M14_GLOBAL_AUDIT_OK metas={meta_ok}/{len(metas)} dbs={len(db_checks)}/{len(dbs)} all_0_0_0={summary['dbAllZeroColdRead']} sizeMiB={summary['sizeMiB']}")
    return 0 if (summary["metaAllValid"] and summary["dbAllZeroColdRead"]) else 1


if __name__ == "__main__":
    raise SystemExit(main())
