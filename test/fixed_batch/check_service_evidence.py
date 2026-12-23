"""Offline verification of the redacted W12 receipts and browser captures. No network calls."""

import json
import math
import sys
from pathlib import Path


def verify(root):
    def read(name):
        return json.loads((root / name).read_text(encoding="utf-8"))

    def check(valid, label):
        if not valid:
            raise ValueError(label)

    ledger = (root / "external12.count").read_text(encoding="utf-8").splitlines()
    check(len(ledger) == 10, "outbound count")
    expected_stages = ["embedding", "rerank", "chat", "index", "retrieve", "rerank", "chat", "retrieve", "rerank"]
    check([s.split()[0] for s in ledger[1:]] == expected_stages, "outbound order")
    for tag, cold, stages in [("service12", "serviceRead12b", expected_stages[:3]),
                              ("ragLive12", "ragRead12", expected_stages[3:])]:
        rows = read(tag + ".receipts")
        outcomes = read(tag + "-outcomes.json")
        check([x["service"] for x in rows] == stages, tag + " stages")
        check([x["service"] for x in outcomes] == stages, tag + " receiver")
        expected = {}
        for row, ack in zip(rows, outcomes):
            check(row["ok"] and row["http"] == 200 and row["end"] > row["start"], tag + " receipt")
            check(ack["span"] == 1 and ack["code"] == "OK" and ack["delivery"] == 200, tag + " trace")
            stage = row["service"]
            metric = "RUN-005"
            if tag == "ragLive12":
                metric = {"retrieve": "RUN-006", "rerank": "RUN-007"}.get(stage, metric)
            expected.setdefault(metric, []).append(row["durationMs"])
            receipts = 1 if metric == "RUN-005" else 0
            if stage == "chat":
                u = row["usage"]
                check(row["done"] and row["finish"] == "stop" and 0 < row["firstMs"] <= row["durationMs"],
                      tag + " stream")
                check(u["prompt_tokens"] + u["completion_tokens"] == u["total_tokens"], tag + " usage")
                expected["RUN-011"] = [u["prompt_tokens"]]
                expected["RUN-012"] = [u["completion_tokens"]]
                receipts += 2
            check(ack["metricAck"] == ["COMMITTED"] * receipts, tag + " receipt coverage")
        trace = read(tag + "actualTrace.dom.json")
        check(not trace["errors"] and sorted((r["locale"], r["i"]) for r in trace["results"]) ==
              sorted((locale, i) for locale in ["zh-CN", "en-US"] for i in range(1, len(rows) + 1))
              and all("OK" in r["tech"] for r in trace["results"]), tag + " trace page")
        for kind in ["batch", "single"]:
            query = read(cold + "5m" + kind + ".json")
            for key, values in expected.items():
                observed = query[key]
                check(observed["status"] == "FRESH" and observed["source"] == "sql", key + " source")
                points = observed["points"]
                if key in ("RUN-006", "RUN-007"):
                    check(len(points) == 1 and points[0]["count"] == len(values)
                          and math.isclose(points[0]["sum"], sum(values)), key + " operands")
                    values = [sum(values) / len(values)]
                actual = sorted(p["value"] for p in points)
                check(len(actual) == len(values) and all(math.isclose(a, b) for a, b in zip(actual, sorted(values))),
                      key + " values")
                page = read(cold + key + ".dom.json")
                network = page["results"][0]["network"][0]
                check(not page["errors"] and network[:3] == [200, "sql", "FRESH"]
                      and sorted(p[1] for p in network[3]) == actual, key + " page")
        print(tag, len(rows), "calls", sum(map(len, expected.values())), "observations")
    hit, empty = read("ragLive12.summary")
    check(hit["retrieval"] == hit["business"] == "HIT" and hit["ids"][0] == "product:M12001", "hit")
    check(empty["retrieval"] == empty["business"] == "EMPTY" and not empty["ids"], "empty")
    check([x["above"] for x in read("ragLive12.receipts") if x["service"] == "rerank"] == [1, 0], "threshold")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
