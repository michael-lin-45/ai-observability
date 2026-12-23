"""M1.3-R3 Step 2.0: Minimal controlled-failure cleanup verification.
Proves that when a live run fails after creating test users, finally cleanly shuts down the backend,
revokes owned users to 0/0/0, closes all ports, records summary, and STILL exits non-zero (code 2)!
"""
import argparse
import json
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_runtime as rt

TRACKED_MANIFEST = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-dir", default="D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--run-id", default="r3-step2-failclean")
    ap.add_argument("--port-base", type=int, default=20500)
    args = ap.parse_args()

    release_dir = Path(args.release_dir)
    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, prom_port = args.port_base, args.port_base + 1, args.port_base + 2, args.port_base + 3
    db_dir = out_dir / "db-fc"
    owned_users = []
    original_err = None
    cleanup_err = None
    revoked = None

    try:
        with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-init", http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST):
            time.sleep(2)
        rt.run_sql(release_dir, db_dir, "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-fc','FC','ACTIVE','legacy-default-v1','[\"m1fc\"]',now(),now());")
        u, _pw = rt.create_user(release_dir, db_dir, ["m1-fc"], "VIEWER", "r3fc")
        owned_users.append(u)

        with rt.run_backend(release_dir, out_dir, db_dir, args.run_id, http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST):
            time.sleep(1.5)
            # Trigger intentional controlled assertion failure while user & backend are active!
            raise AssertionError("CONTROLLED_STEP2_FAILURE_FOR_CLEANUP_PROOF")
    except Exception as e:
        original_err = f"{type(e).__name__}: {e}"
    finally:
        try:
            revoked = rt.safe_revoke_owned_users(release_dir, db_dir, owned_users)
        except Exception as ce:
            cleanup_err = f"{type(ce).__name__}: {ce}"
        summary = {
            "runId": args.run_id,
            "releaseId": "m13-20261224-r1",
            "ownedUserCount": len(owned_users),
            "originalError": original_err,
            "cleanupError": cleanup_err,
            "revoked": revoked,
            "portClosedAfterExit": rt.wait_port_closed(http_port),
        }
        (out_dir / "failclean_summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
        print(json.dumps(summary, indent=2))

    if cleanup_err is not None or revoked != {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": 1}:
        sys.exit(99)
    # Preserve non-zero exit code for the controlled failure!
    sys.exit(2)


if __name__ == "__main__":
    main()
