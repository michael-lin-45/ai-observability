"""Reconcile the mixed latency batches with cold facts, bucket boundaries and authorized pages."""
import argparse
from collections import Counter
from datetime import datetime, timedelta, timezone
import json
from pathlib import Path
import re


def verify(prefix):
    def read(ext):
        return Path(str(prefix) + "." + ext).read_text(encoding="utf8")

    ledger = json.loads(read("ledger"))
    expected = Counter()
    for domain in "ab":
        for encoding in "01":
            model = domain + encoding
            rows = [row for row in ledger if row[2] == model]
            assert [(r[3], r[4], r[6], r[7]) for r in rows] == [
                (0, 0, 1250, "accepted"), (0, 1, 250, "accepted"),
                (1, 0, 1000, "accepted"), (1, 1, -7, "negative"), (1, 2, 1800, "conflict")]
            assert rows[0][5] == rows[-1][5]
            for row in rows[:3]:
                expected[("m1-" + domain, model, row[5], row[6])] += 1
    assert len(ledger) == 20 and len({r[0] for r in ledger}) == 8
    observed = Counter()
    log = read("out")
    for line in log.splitlines():
        if "|RUN-005|" not in line:
            continue
        domain, _, value, count, total, buckets, limits, tags, at, _ = line.split("|")
        timestamp = datetime.fromisoformat(at).replace(tzinfo=timezone(timedelta(hours=8)))
        assert float(count) == 1 and float(total) == float(value)
        assert json.loads(limits) == [1000]
        assert json.loads(buckets) == ([1, 0] if float(value) <= 1000 else [0, 1])
        observed[(domain, json.loads(tags)["model"], int(timestamp.timestamp()), float(value))] += 1
    assert observed == expected
    for reason in ("CLOCK_SKEW_NEGATIVE_DURATION", "POINT_CONFLICT"):
        assert log.count("|" + reason + "|2|") == 2
    assert len(re.findall(r'"dropped_data_points": 2', read("collector"))) == 2
    dom = json.loads(read("dom.json"))
    assert not dom["errors"] and {r["key"] for r in dom["results"]} == {"a", "b"}
    for page in dom["results"]:
        assert "833.3" in page["numbers"]
        assert any(row[:3] == [200, "prometheus", "FRESH"] and
                   len(row[3]) == 2 and len({p[4] for p in row[3]}) == 1 and
                   {p[5]["model"] for p in row[3]} == {page["key"] + v for v in "01"} and
                   all(p[:4] == ["m1-" + page["key"], 2500 / 3, 3, 2500] for p in row[3])
                   for row in page["network"])
    return {"attempts": len(ledger), "accepted": len(observed), "rejected": 8,
            "missing": sum((expected - observed).values()), "extra": sum((observed - expected).values())}


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("prefix")
    print(json.dumps(verify(parser.parse_args().prefix)))
