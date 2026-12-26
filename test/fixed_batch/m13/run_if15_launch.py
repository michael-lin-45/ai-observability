"""Launch one independently authorized IF15 batch and stage its stop dossier."""

import argparse
from dataclasses import dataclass
from datetime import datetime
import hashlib
import re
import sys
from pathlib import Path

from if15_launch_review import REVIEWED_LAUNCH
import run_if15_link as link


ROOTS = Path("D:/m14obs")
GUARD_ROOT = Path(link.GUARD).parent
GUARD_CODE_SHA = "1b279386c5e2480977a233b03fe62cc29a5537761fa134fab497a2c6cb4546e8"
DB_REL = "C/db-if15"
STATE_REL = "C/if15-state"
STAGES = ["if15-init", "if15-live"]
OWNERS = [
    {"label": "bootstrap", "roles": ["SUPER_ADMIN"], "scopes": []},
    {"label": "reader", "roles": ["DIAG_SCOPED"], "scopes": ["m1-a"]},
]
WRITERS = [{"system": "m1-a", "producer": "m1a", "lane": "collector-a"}]
BATCH = re.compile(r"m14-r3-05-[0-9]{8}-guard-[a-z0-9]{16}")
HEX = re.compile(r"[0-9a-f]{64}")
STAMP = re.compile(r"[0-9a-f]{32}")
CODE = (
    "test/fixed_batch/m13/run_if15_launch.py",
    "test/fixed_batch/m13/if15_launch_native.py",
    "test/fixed_batch/m13/run_if15_link.py",
    "test/fixed_batch/m13/m13_runtime.py",
    "adapters/external-python/delivery.py",
    "adapters/external-python/if15_wire.py",
)


def require(condition, code):
    link.require(condition, code)


def keys(value, names, code):
    require(type(value) is dict and set(value) == set(names.split()), code)


def digest(value):
    return hashlib.sha256(value).hexdigest()


def timestamp(text):
    value = datetime.fromisoformat(text)
    require(value.tzinfo is not None, "TIMEZONE_REQUIRED")
    return value


@dataclass(frozen=True)
class Admission:
    batch: str
    launch_sha: str
    guard_sha: str
    armed_sha: str
    nonce: str
    armed_at: str
    encoding: str
    base: int
    source_epoch: int
    lease_epoch: int

    @property
    def root(self):
        return ROOTS / self.batch

    @property
    def proposal(self):
        return link.plan(self.encoding, self.batch, self.base)

    @property
    def reserved(self):
        return list(range(self.base, self.base + 9))


def check_request(batch, document, approval, armed, now):
    keys(document, "schema permit batch encoding portBase ports routes release manifestSha256 "
         "writers cleanup guardApprovalSha armedSha code validUntil sourceEpoch leaseEpoch", "LAUNCH_FORMAT")
    require(type(document["schema"]) is int and document["schema"] == 1
            and document["permit"] == "04_AUTHORIZED_IF15_LAUNCH" and document["batch"] == batch,
            "LAUNCH_PERMIT")
    proposal = link.plan(document["encoding"], batch, document["portBase"])
    require(document["ports"] == proposal["ports"] and document["routes"] == proposal["routes"],
            "ROUTE_BINDING")
    require(document["release"] == link.RELEASE and document["manifestSha256"] == link.MANIFEST_SHA,
            "RELEASE_BINDING")
    require(document["writers"] == WRITERS, "WRITER_BINDING")
    require(document["cleanup"] == "45-stop-review-only", "CLEANUP_MODE")
    require(set(document["code"]) == set(CODE)
            and all(HEX.fullmatch(v) for v in document["code"].values()), "CODE_BINDING")
    root = (ROOTS / batch).as_posix()
    require(approval["batch"] == batch and approval["dbRel"] == DB_REL
            and approval["stages"] == STAGES and approval["owners"] == OWNERS
            and approval["ports"] == list(range(document["portBase"], document["portBase"] + 9))
            and approval["guardSha"] == GUARD_CODE_SHA, "GUARD_BINDING")
    keys(armed, "batch approvalSha root nonce at", "ARMED_FORMAT")
    require(armed["batch"] == batch and armed["root"] == root
            and armed["approvalSha"] == document["guardApprovalSha"]
            and STAMP.fullmatch(armed["nonce"]), "ARMED_BINDING")
    require(timestamp(armed["at"]) <= now < timestamp(document["validUntil"]), "LAUNCH_WINDOW")
    require(all(type(document[name]) is int and 1 <= document[name] < 2**63
                for name in ("sourceEpoch", "leaseEpoch")), "EPOCH_BINDING")


def admit(batch, access, reviewed):
    require(BATCH.fullmatch(batch) is not None, "BATCH_ONLY")
    require(reviewed is not None and reviewed[0] == batch and HEX.fullmatch(reviewed[1]), "AWAITING_04")
    launch_sha = reviewed[1]
    document = access.read_launch(batch, launch_sha)
    approval, armed = access.read_guard(batch, document["guardApprovalSha"], document["armedSha"])
    check_request(batch, document, approval, armed, access.now())
    access.verify_code(document["code"])
    return Admission(batch, launch_sha, document["guardApprovalSha"], document["armedSha"],
                     armed["nonce"], armed["at"],
                     document["encoding"], document["portBase"], document["sourceEpoch"],
                     document["leaseEpoch"])


def stop_dossier(run, stopped, access):
    keys(stopped, "exits owners support stopped observedAt", "STOP_FORMAT")
    require(stopped["stopped"] is True and [p["stage"] for p in stopped["support"]]
            == ["redis", "collector", "submit", "reconcile"][:len(stopped["support"])],
            "STOP_RESOURCES")
    require(bool(stopped["support"]) and all(type(p["pid"]) is int and p["pid"] > 0
                and type(p["exit"]) is int for p in stopped["support"]), "STOP_PROCESS")
    pids = [p["pid"] for p in stopped["support"]] + [p["pid"] for p in stopped["exits"]]
    require(len(set(pids)) == len(pids), "STOP_PID_REUSE")
    evidence = {
        "batch": run.batch, "approvalSha": run.guard_sha, "nonce": run.nonce,
        "dataRoot": run.root.as_posix(), "exits": stopped["exits"],
        "owners": stopped["owners"], "observedAt": stopped["observedAt"],
    }
    access.check_stop(run, evidence)
    return evidence


def run_batch(batch, access, runtime, reviewed):
    run = admit(batch, access, reviewed)
    with runtime.exclusive(run):
        runtime.preflight(run)
        runtime.open_run(run)
        business_error = None
        try:
            runtime.start(run)
            runtime.client_round(run)
        except BaseException as exc:
            business_error = str(exc) if isinstance(exc, link.GateError) else type(exc).__name__
        finally:
            stop_error = None
            stop_sha = None
            try:
                stopped = runtime.stop(run)
                runtime.record(run, "stopped", stopped)
                evidence = stop_dossier(run, stopped, access)
                stop_sha = runtime.record(run, "stop-candidate", evidence)
            except Exception as exc:
                stop_error = str(exc) if isinstance(exc, link.GateError) else type(exc).__name__
            runtime.record(run, "result", {
                "business": "PASS" if business_error is None else "FAIL",
                "businessError": business_error, "stopError": stop_error,
                "candidateStopSha256": stop_sha, "cleanup": "AWAITING_04",
            })
        return 1 if business_error or stop_error else 0


def main(argv=None, *, access=None, runtime=None, reviewed=REVIEWED_LAUNCH):
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--batch", required=True)
    args = parser.parse_args(argv)
    try:
        if access is None:
            from if15_launch_native import NativeAccess, NativeRuntime
            access = NativeAccess()
            runtime = NativeRuntime(access)
        return run_batch(args.batch, access, runtime, reviewed)
    except Exception as exc:
        # External exceptions may contain request or credential data.
        print(str(exc) if isinstance(exc, link.GateError) else type(exc).__name__, file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
