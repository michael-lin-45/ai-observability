"""Check independent oracle against captured HTTP receipts, browser bodies, H2 and fault relay."""
import argparse
import json
from collections import Counter
from pathlib import Path
import re


def verify(root, suffix, include_recovery=True):
    online = "online" + suffix
    fault = "fault" + suffix
    checked = []

    def check(name, condition):
        if not condition:
            raise AssertionError(name)
        checked.append(name)

    def read(name):
        return (root / name).read_text(encoding="utf8")

    def capture(tag, prefix=online):
        return json.loads(read(prefix + "-" + tag + ".json"))

    def outcomes(rows):
        return [r["outcome"] for r in rows]

    def browser(tag, expected, prefix=online):
        snapshot = json.loads(read(prefix + tag + ".dom.json"))
        pages = snapshot["results"]
        check(tag + " pages", not snapshot["errors"] and len(pages) == 4 and
              len({(p["key"], p["route"]) for p in pages}) == 4)
        batch = capture(tag, prefix)
        expected_network = {k: (r["source"], (r.get("rangeSummary") or {}).get("value"))
                            for k, r in batch.items()}
        for i, page in enumerate(pages):
            check(tag + " values " + str(i), all(page["values"][k] == str(v) for k, v in expected.items()))
            responses = [r for r in page["network"] if r["items"]]
            check(tag + " network " + str(i), responses and all(r["code"] == 200 and
                  {k: (source, value) for k, source, value in r["items"]} == expected_network for r in responses))
            check(tag + " refresh " + str(i), page.get("refreshed") is True)
    log = read(online + ".out")
    check("reader and other domain", "reader denied 403" in log and "domain denied 403" in log)
    check("writer order", re.search(r"pair 0 .*\[403\]\]", log) and "pair 1 [[403], [200" in log)
    check("committed and preserved", "failed|\nERROR|" in log and "original|13|FALSE|9.0|" in log
          and "new|14|TRUE|9.0|" in log)
    check("session", [outcomes(v) for v in capture("sessionAck")] == [
        ["ACCEPTED", "DUPLICATE", "EVENT_CONFLICT", "EVENT_CONFLICT"], ["ACCEPTED"], ["SEQUENCE_CONFLICT"]])
    check("span", outcomes(capture("spanAck")) == ["COMMITTED", "DUPLICATE", "CONFLICT"])
    check("concurrent", Counter(outcomes(capture("original"))) == {"COMMITTED": 1, "DUPLICATE": 19})
    conflicts = capture("conflicts")
    check("versions", outcomes(conflicts)[-2:] == ["CONFLICT"] * 2 and
          [r["source_version"] for r in conflicts[-2:]] == [1, 2] and {r["revision"] for r in conflicts} == {13})
    check("replace", outcomes(capture("corrected")) == ["COMMITTED", "DUPLICATE"]
          and {r["revision"] for r in capture("corrected")} == {14})
    for encoding in "01":
        first, second = capture("pair" + encoding)
        check("primary " + encoding, outcomes(first) == ["COMMITTED", "DUPLICATE", "CONFLICT", "CONFLICT"]
              and outcomes(second) == ["COMMITTED", "DUPLICATE"] and second[0]["revision"] == first[0]["revision"] + 1)
        check("both routes " + encoding, outcomes(capture("both" + encoding)) == ["COMMITTED", "DUPLICATE"])
        group = capture("group" + encoding)
        check("ordinal " + encoding, outcomes(group) == ["COMMITTED", "COMMITTED", "REJECTED"]
              and [r["point_no"] for r in group] == [0, 1, 2] and group[2]["reason"] == "CLOCK_SKEW_NEGATIVE_DURATION")
        for route in "ab":
            timers = capture("timer" + encoding + route)
            check("mixed " + encoding + route, [outcomes(rs) for rs in timers] ==
                  [["COMMITTED", "CONFLICT"], ["COMMITTED"], ["COMMITTED"], ["REJECTED"], []])
    for name in ["gap119", "gap120", "race", "late"]:
        items = capture(name)
        check(name, len(items) == 6 and all(r["status"] == "WAITING_EVALUATION" and not r["points"]
              and not r.get("rangeSummary") for r in items.values()))
    check("double revision change", {r["source"] for r in capture("race").values()} == {"fixed-batch/version-changed"})
    check("visibility", float(re.search(r"visibleSeconds ([.0-9]+)", log)[1]) <= 60)
    check("watermark", "seals True False" in log and "seal2 True" in log)
    check("republished", capture("resealed")["REL-016"]["rangeSummary"]["value"] == 4)
    browser("six", {4: 6})
    for name, values in [("partial", [10, 3, 13]), ("closed", [12, 4, 16])]:
        result = capture(name)
        summaries = [r["rangeSummary"] for r in result.values()]
        check(name + " stamp", len({(s["source"], s["sourceUpdatedAt"], s["to"]) for s in summaries}) == 1)
        check(name + " state", {s["state"] for s in summaries} == ({"PARTIAL"} if name == "partial" else {"COMPLETE"}))
        browser(name, dict(enumerate(values)))
    for phase, systems in [("warm", 2), ("hot", 2), ("revoke", 1), ("restore", 2), ("empty", 0)]:
        ledger = json.loads(read("diag" + suffix + phase + ".json"))["ledger"]
        allowed = ["mbank-demo", "credit-mall-dify"][:systems]
        check("diagnostic " + phase, ledger[""] == ([sorted(allowed),
              [[s, "UNIT_MISMATCH", 1] for s in sorted(allowed)]] if allowed else 403) and
              all(ledger[s] == ([[s], [[s, "UNIT_MISMATCH", 1]]] if s in allowed else 403)
                  for s in ["mbank-demo", "credit-mall-dify"]))
    if include_recovery:
        def saved(tag):
            return capture(tag, fault)
        check("boundary open", saved("open")["REL-016"]["status"] == "WAITING_EVALUATION")
        check("boundary", [p["value"] for p in saved("boundaries")["REL-016"]["points"]] == [1, 1, 1])
        check("individual", all(saved("boundary" + str(i))["REL-016"]["rangeSummary"]["value"] == 1 for i in range(3)))
        check("relay", [r[1] for r in saved("relay")] == [r["digest"] for r in saved("ledger")] and
              [r[2] for r in saved("relay")] == [503] + [200] * 9)
        check("disconnected", float(re.search(r"offline seconds ([.0-9]+)", read(fault + ".out"))[1]) >= 30)
        check("cold", [outcomes(rs) for rs in saved("before")] == [[]] + [["COMMITTED"]] * 9)
        check("restart", [outcomes(rs) for rs in saved("after")] == [["COMMITTED"]] + [["COMMITTED", "DUPLICATE"]] * 9)
        check("net", saved("ten")["REL-016"]["rangeSummary"]["value"] == 10)
        check("cold rows", read(fault + ".before").splitlines()[-1] == "12|" and
              read(fault + ".after").splitlines()[-1] == "38|")
        check("recover25", [outcomes(rs) for rs in saved("recovery")] == [["COMMITTED"]] * 25)
        browser("twentyfive", {4: 25}, fault)
        sends = saved("wire")["sender"]
        check("retry", sends[1][1] >= 75000 and len([r for r in sends if r[0] == "exhausted"]) == 7)
    return checked


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("root", type=Path)
    parser.add_argument("suffix")
    parser.add_argument("--online-only", action="store_true")
    args = parser.parse_args()
    print(json.dumps(verify(args.root, args.suffix, not args.online_only)))
