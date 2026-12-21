"""Reconcile five E14 launcher receipts. This does not start services or certify a new run."""
import argparse
import json
from pathlib import Path

PRODUCERS = {"spring": "mobile-ai-bank-agent", "jiuwen": "mobile-bank-jiuwen-java-workflow"}


def check(root, phases):
    probes, traces, sessions, events = set(), set(), set(), set()
    for i, label in enumerate(phases):
        manual = i in (2, 3)
        receipt = json.loads((root / f"{label}.json").read_text(encoding="utf-8-sig"))
        facts = (root / f"{label}-facts.log").read_text(encoding="utf-8-sig")
        records = [[s.strip() for s in line.split("|")] for line in facts.splitlines()]
        assert receipt["phase"] == label and receipt["auth"] == [200, 401, 401], label
        assert receipt["source"] in {"sql", "sql-fallback"} and receipt["logHits"] > 0, label
        assert (receipt["metric"], receipt["metricValue"]) == (
            ("RUN-012", 563) if manual else ("RUN-011", 419)), label
        assert receipt["model"] and receipt["trace"] and receipt["model"] not in probes, label
        assert receipt["trace"] not in traces, label
        probes.add(receipt["model"])
        traces.add(receipt["trace"])
        expected = ["jiuwen", "spring"] if manual else ["spring"]
        assert sorted(b["bank"] for b in receipt["bank"]) == expected, label
        for bank in receipt["bank"]:
            assert bank["http"] == 200 and bank["contentType"] == "text/event-stream", label
            assert bank["balance"] and bank["amount"] and bank["complete"], label
            assert bank["readback"] == [200, 1] and bank["sid"] not in sessions, label
            sessions.add(bank["sid"])
            [(event, status)] = bank["outbox"]
            assert event and event not in events and status == "SENT", label
            events.add(event)
            assert [row for row in records if event in row] == [
                [PRODUCERS[bank["bank"]], event, "PROCESSED", "TURN_COMPLETED"]], label
        print("PASS", label, len(expected))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    parser.add_argument("--phases", nargs=5, default=["stdA", "stdB", "manualC", "manualD", "stdC"])
    args = parser.parse_args()
    if not __debug__:
        parser.error("Checks require Python assertions")
    check(args.root, args.phases)
