"""Prepare the IF15 isolated link and exercise the imported client lifecycle."""

import argparse
import json
from pathlib import Path
import re
import sys

ADAPTER = Path(__file__).resolve().parents[3] / "adapters" / "external-python"
sys.path.insert(0, str(ADAPTER))
from delivery import GateError, RECEIPT_PATH, SEND_PATH


RELEASE = "m14-20261224-r2"
MANIFEST_SHA = "42740c5f981c4b16d791d2cfd9a01063634b6757f9f2226c1acefa8da7876978"
GUARD_SHA = "33e5a1f67ac88d7cdcb8dfbfc973d7fcd779fbfcb17678f34eb428f9c10b883e"
GUARD = "D:/m14obs/parallel-m1-20261224-2233/01-revoke-guard/guard.py"
SERVICES = {
    "http": 0, "management": 1, "redis": 2, "prometheus": 4,
    "collector_a": 5, "trend": 7, "collector_metrics": 8,
}


def require(condition, code):
    if not condition:
        raise GateError(code)


def plan(encoding, batch, base):
    """Propose a blank isolated run. No file, port or process is opened here."""
    require(encoding in ("json", "proto"), "ENCODING")
    require(re.fullmatch(r"m14-r3-05-[0-9]{8}-guard-[a-z0-9]{16}", batch), "GUARD_BATCH")
    require(type(base) is int and 20700 <= base <= 20981, "PORT_RANGE")
    ports = {name: base + offset for name, offset in SERVICES.items()}
    return {
        "authorization": "PROPOSAL_ONLY",
        "encoding": encoding,
        "release": RELEASE,
        "manifestSha256": MANIFEST_SHA,
        "runtimeRoot": "D:/m14obs/" + batch,
        "databaseRel": "C/db-if15",
        "privateRel": "C/if15-state",
        "loopback": "127.0.0.1",
        "ports": ports,
        "reservedUnused": [base + 3, base + 6],
        "routes": {
            "send": ["POST", ports["collector_a"], SEND_PATH],
            "query": ["GET", ports["http"], RECEIPT_PATH],
        },
        "profile": {"observability.metrics.query-source": "sql",
                    "observability.metrics.prometheus.base-url":
                        f"http://127.0.0.1:{ports['prometheus']}",
                    "spring.data.redis.host": "127.0.0.1",
                    "spring.data.redis.port": str(ports["redis"])},
        "scope": {"system": "m1-a", "producer": "m1a", "activeWriters": 1},
        "readerPermission": "OBS_ADMIN_DIAGNOSTICS",
        "guardIndexSha256": GUARD_SHA,
        "armAfterReview": ["python", "-B", "-X", "utf8", GUARD, "arm",
                           "--batch", batch, "--approval-sha", "<approval-sha>"],
        "cleanupAfterReview": ["python", "-B", "-X", "utf8", GUARD, "execute",
                               "--batch", batch, "--approval-sha", "<approval-sha>",
                               "--stop-sha", "<stop-sha>"],
    }


def check_binding(run, scope, private_dir):
    """Check route identity. Only a separately approved launcher may open the ledger."""
    require(run["release"] == RELEASE and run["manifestSha256"] == MANIFEST_SHA, "RELEASE")
    require((scope.system, scope.producer) == ("m1-a", "m1a"), "WRITER_LANE")
    require((scope.send_port, scope.read_port) ==
            (run["ports"]["collector_a"], run["ports"]["http"]), "RUN_ROUTE")
    require(private_dir == Path(run["runtimeRoot"]) / run["privateRel"], "RUN_STATE_ROOT")


def submit(client, points, encoding, witness):
    """One POST via the default client. Save each durable state before going on."""
    events = client.prepare(points, encoding)
    before = client.snapshot()
    witness("before-submit", before)
    expected = list(range(1, len(points) + 1))
    require([row["position"] for row in before["positions"]] == expected
            and all(row["state"] == "PREPARED" for row in before["positions"])
            and before["scan"] == len(points) and before["confirmed"] == 0, "PREPARED_STATE")
    summary = client.send(points, encoding)
    after = client.snapshot()
    witness("after-summary", after)
    require(after["confirmed"] == 0 and after["scan"] == before["scan"]
            and all(row["state"] == "PENDING" for row in after["positions"])
            and {row["event"] for row in after["positions"]} == set(events), "PENDING_STATE")
    require(summary == ("UNKEYED", 0, False), "SUMMARY_NOT_CLEAN")


def reconcile_once(client, witness, stage):
    """Read back using a freshly opened client, retaining the snapshot even on denial."""
    try:
        return client.reconcile()
    finally:
        witness(stage, client.snapshot())


def verify_confirmed(client, count, witness):
    first = client.snapshot()
    rows = first["positions"]
    require(first["confirmed"] == count and len(rows) == count
            and all(row["state"] == "CONFIRMED" and row["receipt_id"] and row["rev"]
                    and row["observation"] in ("COMMITTED", "DUPLICATE_MATCHED")
                    for row in rows), "CONFIRMATION_INCOMPLETE")
    reconcile_once(client, witness, "second-readback")
    require(client.snapshot() == first, "CONFIRMATION_DRIFT")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--plan", action="store_true", required=True)
    parser.add_argument("--encoding", required=True, choices=("json", "proto"))
    parser.add_argument("--batch", required=True)
    parser.add_argument("--port-base", required=True, type=int)
    args = parser.parse_args(argv)
    try:
        result = plan(args.encoding, args.batch, args.port_base)
    except GateError as exc:
        parser.error(str(exc))
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
