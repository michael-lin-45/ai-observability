"""Check redacted evidence for one isolated M1 run. Does not start services or read credentials."""
import argparse
import hashlib
import json
from pathlib import Path
import re


def verify(root, suffix, cache=None, phases=None, sql=None, acl=None):
    checks = {}

    def read(name):
        return (root / name).read_text(encoding="utf-8")

    def capture(text, name):
        return json.loads(next(s for s in text.splitlines() if s.startswith(name + " ")).split(" ", 1)[1])

    systems = ["mbank-demo", "credit-mall-dify"]
    expected = [[8777, 1283, 10060, 2515, 4, None], [5860, 3633, 9493, 1186.625, 14, None]]
    for mode in ("sql", "acl"):
        prefix = {"sql": sql, "acl": acl}[mode] or mode + suffix
        log = read(prefix + ".out")
        for phase, allowed, total in (("warm", 2, 18), ("hot", 2, 18), ("revoke", 1, 7),
                                      ("restore", 2, 18), ("empty", 0, None)):
            row = json.loads(read(prefix + phase + ".json"))
            key = mode + "_" + phase
            checks[key + "_scope"] = sorted(row["me"]) == sorted(systems[:allowed])
            if mode == "sql":
                checks[key + "_usage"] = all(
                    (row[k] == 403 if not allowed else row[k][1] == total) for k in ("one", "many"))
                checks[key + "_missing"] = row["traces/abcdef0123456789abcd000000000999"] == 404
                visible = [i for i in range(8) if i % 2 < allowed]
                checks[key + "_pages"] = all(row["pages"][k] == ([len(visible), visible] if allowed else 403)
                                             for k in ("logs", "traces"))
            for i, system in enumerate(systems):
                active = i < allowed
                detail = row["traces/abcdef0123456789abcd" + format(i, "012x")]
                checks[key + "_detail_" + system] = detail == ([None, True] if active else 404)
                checks[key + "_admin_" + system] = row["admin/metric-rejections?systemKey=" + system] == 403
                for route in ("logs", "traces"):
                    for page in range(2 if mode == "sql" else 1):
                        value = row[f"{route}?size=1&page={page}&systemKey={system}"]
                        checks[f"{key}_{system}_{route}_{page}"] = (
                            value[0] == (4 if mode == "sql" else 1) if active else value == 403)
                if mode == "acl":
                    field = ["bankA", "full"][i]
                    checks[key + "_formula_" + system] = (
                        row[field] == (expected[i] if active else 403)
                        and row[field + "single"] == (expected[i] if active else [403] * 6))
        for system in systems:
            checks[prefix + "_ledger_" + system] = f"admin {system} 1 ['{system}']" in log.splitlines()
            checks[prefix + "_forged_" + system] = f"forgery {system} [403]" in log.splitlines()
        browser, after = capture(log, "browser"), capture(log, "DOM")
        checks[prefix + "_dom"] = (browser["dom"] == browser["graph"] == 0 and browser["button"] == 1
                                   and bool(browser["before"]) and all(s == [200, 0] for s in browser["before"])
                                   and after["detail"] == after["save"] == after["hits"] == 0)
        for fmt in ("png", "jpeg"):
            item = browser[fmt]
            data = (root / f"{prefix}.{fmt}").read_bytes()
            checks[prefix + "_" + fmt] = (item["svg"] > 0 and item["size"] == len(data) > 0
                                          and item["hits"] == item["fileHits"] == 0
                                          and item["digest"] == hashlib.sha256(data).hexdigest())
        checks[prefix + "_redis"] = (bool(re.search(r"^Redis [1-9]\d* matches 0 string 0$", log, re.M))
                                     and "list-hit 0" in log.splitlines())
        checks[prefix + "_storage"] = (
            "log False" in log.splitlines() and "db bytes [('observability.mv.db', False)]" in log.splitlines()
            and all(re.search(rf"^sql {table} [1-9]\d* False$", log, re.M) for table in
                    ("spans", "logs", "observation_identity_quarantine", "obs_metric_rejection", "security_audit_event")))
    for step, values in (("bad", {"dip": 8, "epoch": 12}),
                         ("recover", {"dip": 12, "epoch": 12, "gap": 4, "unknown": 3})):
        text = read("cum" + suffix + step + ".prom")
        matches = re.findall(r'^workbuddy_committed_window\{.*?model="([^"]+)".*?statistic="value"\} (\S+)$', text, re.M)
        checks["cumulative_" + step] = (sorted((k, float(v)) for k, v in matches)
                                       == sorted((k + str(n), v) for k, v in values.items() for n in range(2)))
    checks["decreases"] = "m1-a|CUMULATIVE_DECREASE|2|" in read("cum" + suffix + ".out").splitlines()
    mask = read("privacy" + suffix + ".report")
    checks["boundaries"] = all(re.search(rf"^{k} {limit+d} [a-f0-9]+ 200 False$", mask, re.M)
                               for k, limit in (("node", 128), ("display", 256), ("event", 8192))
                               for d in (-1, 0, 1))
    checks["replay"] = all(f"replay {i} 200" in mask.splitlines() and f"read {i} False" in mask.splitlines()
                           for i in range(9))
    checks["mask"] = ("reject 403 False" in mask.splitlines() and "log marker hits 0 SQL marker hits []" in mask
                      and re.search(r"^raw observability.mv.db \d+ 0$", mask, re.M) is not None)
    if cache:
        for phase, sources, expected_total in (
                ("warm", ["sql", "redis-cache"], 18),
                ("hot", ["redis-cache", "redis-cache"], 18),
                ("revoke", ["sql", "redis-cache"], 7),
                ("restore", ["redis-cache", "redis-cache"], 18)):
            row = json.loads(read(cache + phase + ".json"))
            checks["redis_" + phase] = [row["one"], row["many"]] == [[s, expected_total] for s in sources]
        empty = json.loads(read(cache + "empty.json"))
        checks["redis_empty"] = empty["one"] == empty["many"] == 403
        lines = read(cache + ".out").splitlines()
        checks["redis_values"] = (
            all(any(line.startswith("cached revoke ") and line.endswith(f"('RUN-011', {v})") for line in lines)
                for v in (7.0, 18.0))
            and "list-hit 0" in lines
            and any(line.startswith("Redis ") and line.endswith("matches 0 string 0") for line in lines))
    if phases:
        times = []
        for stage in ("ok", "gap1", "gap2", "return"):
            stamp, raw, recorded, history, up = json.loads(read(phases + stage + ".json"))
            at = float(stamp[0]["value"][1])
            times.append(at)
            if stage.startswith("gap"):
                checks[stage] = up[0]["value"][1] == "0" and not raw and (stage == "gap1" or not recorded)
                continue
            expected = {"delta0": 9.0, "zero0": 0.0}
            observed = {(s["metric"]["__name__"], s["metric"]["model"]): float(s["value"][1])
                        for s in recorded}
            checks["values_" + stage] = (
                up[0]["value"][1] == "1" and len(raw) == 2 and len(recorded) == 192
                and {s["metric"]["model"]: float(s["value"][1]) for s in raw} == expected
                and observed == {(f"m1phase{i}", model): v for i in range(96) for model, v in expected.items()})
            offsets = [(s["values"][-1][0] - at) % 15 for s in history]
            checks["phases_" + stage] = (len(offsets) == 96 and
                                          all(min(abs(x - k) for x in offsets) < .5 for k in (0, 7, 14)))
        checks["scrape_period"] = all(abs(t - times[0] - offset) < .5
                                      for t, offset in zip(times, (0, 15, 30, 60)))
    failed = [k for k, ok in checks.items() if not ok]
    print(json.dumps({"checked": len(checks), "failed": failed}, sort_keys=True))
    return not failed


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("root", type=Path)
    parser.add_argument("suffix", type=int)
    parser.add_argument("--cache", help="Evidence prefix for the cache-enabled control")
    parser.add_argument("--phases", help="Evidence prefix for the 96 rule groups")
    parser.add_argument("--sql", help="SQL run prefix when repeating the isolated bootstrap")
    parser.add_argument("--acl", help="Fixed cohort run prefix when repeating the isolated bootstrap")
    args = parser.parse_args()
    raise SystemExit(0 if verify(args.root, str(args.suffix), args.cache, args.phases, args.sql, args.acl) else 1)
