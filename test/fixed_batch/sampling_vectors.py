"""Synthetic source ledger for three sampling levels. Each acceptance has its own interval."""
from vectors import attribute


def sample_group(group, start_ms, service="m1a"):
    keep = (200, 20, 0)[group]
    ledger, spans, points = [], [], []
    for position in range(200):
        sequence = 200 * group + position + 1
        end_ms = start_ms + 100 * sequence
        key = f"{sequence:032x}"
        ledger.append((key, end_ms, 1, position < keep))
        start, end = str((end_ms - 100) * 1000000), str(end_ms * 1000000)
        points.append(dict(startTimeUnixNano=start, timeUnixNano=end, asInt="1"))
        if position < keep:
            root = dict(traceId=key, spanId=f"{2 * sequence:016x}", kind=2, name="request",
                        startTimeUnixNano=start, endTimeUnixNano=end, status=dict(code=1))
            child = dict(root, spanId=f"{2 * sequence + 1:016x}", parentSpanId=root["spanId"],
                         kind=3, name="child")
            spans.extend([root, child] if position % 2 == 0 else [child, root])
    resource = dict(attributes=[attribute("service.name", service), attribute("producer.id", service)])
    metric = dict(name="ai.agent.http.request.count", unit="1",
                  sum=dict(aggregationTemporality=1, isMonotonic=True, dataPoints=points))
    return (ledger, dict(resourceMetrics=[dict(resource=resource, scopeMetrics=[
        dict(scope=dict(name="m1"), metrics=[metric])])]),
        dict(resourceSpans=[dict(resource=resource, scopeSpans=[dict(scope=dict(name="m1"), spans=spans)])]))

def verify_run(prefix):
    """Compare each accepted interval, its value, the sampled span count and both trend series."""
    import datetime as dt
    import json
    from pathlib import Path

    def read(extension):
        return Path(str(prefix) + extension).read_text(encoding="utf-8")

    rows = json.loads(read(".ledger"))
    start = rows[0][1] - 100
    expected = [list(row) for group in range(3) for row in sample_group(group, start)[0]]
    zone = dt.timezone(dt.timedelta(hours=8))
    wanted = []
    for _, end, _, _ in expected:
        stamp = dt.datetime.fromtimestamp(end / 1000, zone).strftime("%Y-%m-%d %H:%M:%S.%f")
        wanted.append(["m1-a", "REL-016", "1.0", stamp.rstrip("0").rstrip("."), ""])
    actual = [row.split("|") for row in read(".facts").splitlines()]
    log = read(".out").splitlines()
    deliveries = [line for line in log if line.startswith("delivery ")]
    routes = [[([0], [200]), ([1], [200])], [([1], [200]), ([0], [200])], [([0, 1], [200, 200])]]
    checks = {
        "source": rows == expected and len({r[0] for r in expected}) == 600,
        "facts": actual == wanted,
        "delivery": deliveries == [f"delivery {i} {pos} {route} {statuses}"
                                   for i, pairs in enumerate(routes) for route, statuses in pairs
                                   for pos in range(0, 200, 25)],
        "traces": "440|220|" in log,
        "shadow": all(f"shadow {n} [403]" in log for n in range(3)),
        "denied": all(f"unauthorized {n} [403]" in log for n in (1, 2)),
        "conflict": "POINT_CONFLICT|1|" in log and read("group2.prom") == read("final.prom"),
        "rules": all(any(row.startswith(name + " ") and row.endswith(", '600']]") for row in log)
                     for name in ("workbuddy:committed:points", "workbuddy:metric:window_value")),
        "query": "api prometheus [600.0]" in log,
    }
    for i in range(3):
        values = [line.split()[-1] for line in read(f"group{i}.prom").splitlines()
                  if 'statistic="value"' in line]
        checks[f"sample_{i}"] = values == [str(float((i + 1) * 200))]
    print(json.dumps(checks, sort_keys=True))
    return all(checks.values())


if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser()
    parser.add_argument("prefix")
    raise SystemExit(0 if verify_run(parser.parse_args().prefix) else 1)
