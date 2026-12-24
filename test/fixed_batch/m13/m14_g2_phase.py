"""RUN-011 phase probes. Forecast from live range selectors, certify against the stopped WAL."""
import hashlib
import json
import math
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

import m13_checkers as chk
from m14_g2_contract import RAW, RULE, require
from m14_g2_delta import Evidence, INPUT, STEP, event, iso, now, wait_until

GROUPS = ("first2", "zero", "offset0", "offset7", "offset14")
PERIOD = 15000


def remaining(path, digest):
    """Retry a failed timing group and its successors. Never give credit for skipped groups."""
    summary = Path(path).resolve()
    require(summary.name == "g2_summary.json" and summary.is_relative_to(Path("D:/m14obs").resolve())
            and summary.parents[1].name == "B" and summary.parents[2].name.startswith("m14-r3-05-"),
            "invalid continuation source")
    raw = summary.read_bytes()
    require(hashlib.sha256(raw).hexdigest() == digest, "prior digest")
    prev = json.loads(raw)
    require(prev["mode"] == "live" and prev["selectedCases"] == ["PLT-TC-006"]
            and prev["releaseId"] == "m14-20261224-r2" and not prev["cleanupErrors"]
            and prev["exitCode"] == int((summary.parent / "g2.exit").read_text()) == 1
            and prev["pass"] is False, "not a clean failed 006 run")
    attempted = prev["audit"]["groups"]
    start = GROUPS.index(attempted[0]["group"])
    require(tuple(g["group"] for g in attempted) == GROUPS[start:start+len(attempted)], "group order")
    for i, item in enumerate(attempted):
        p = summary.parent / item["group"]
        body = (p / "g2_summary.json").read_bytes()
        require(hashlib.sha256(body).hexdigest() == item["sha256"], "prior child digest")
        child = json.loads(body)
        failed = i == len(attempted) - 1
        require(child["exitCode"] == item["exitCode"] == int((p / "g2.exit").read_text()) == int(failed)
                and child["pass"] is (not failed) and not child["cleanupErrors"] and child["postVerified"]
                and child["runId"] == item["group"] and all(child["portClosed"].values()), "prior child exit")
        cold = child["coldReads"]["db-g2"]
        require(cold["enabledUsers"] == cold["systemScopes"] == cold["allUserRoles"] == 0, "prior cleanup")
    name = attempted[-1]["group"]
    require(name.startswith("offset") and child["error"]["message"] in
            ("nonconsecutive target slots", "phase timing miss"), "not a scheduling failure")
    return GROUPS[GROUPS.index(name):]


def target(io):
    return {"job": "m1-committed", "instance": f"127.0.0.1:{io.trend_port}"}


def labels(io, name):
    tags = dict(target(io), __name__=name)
    if name != "up":
        tags.update(system_key="m1-a", metric_id=INPUT, statistic="value", window="5m",
                    gen_ai_token_type="input", model="demo")
    return tags


def get(io, path):
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    with opener.open(f"http://127.0.0.1:{io.prom_port}" + path, timeout=3) as reply:
        require(reply.status == 200, "Prometheus status")
        return reply.read()


def ready(io):
    deadline = now() + 30000
    while now() < deadline:
        require(io.prom_proc.poll() is None, "premature Prometheus exit")
        try:
            get(io, "/-/ready")
            return now()
        except (urllib.error.URLError, TimeoutError):
            time.sleep(.2)
    raise TimeoutError("Prometheus readiness timeout")


def selector(io, name):
    # Instant endpoint with a range VECTOR. The result is the raw sample matrix, no step grid.
    tags = labels(io, name)
    expr = name + "{" + ",".join(k + "=" + json.dumps(v) for k, v in tags.items() if k != "__name__") + "}[180s]"
    body = json.loads(get(io, "/api/v1/query?" + urllib.parse.urlencode({"query": expr})))
    require(body["status"] == "success" and body["data"]["resultType"] == "matrix", "sample matrix required")
    series = body["data"]["result"]
    if not series:
        return []
    require(len(series) == 1 and series[0]["metric"] == tags, "selector labels")
    return [[round(t * 1000), float(v)] for t, v in series[0]["values"]]


def samples(io):
    wal = chk.parse_prometheus_wal_dir(io.out_dir / "tsdb/wal")
    streams = {}
    for name in ("up", RAW, RULE):
        refs = {int(k) for k, tags in wal["series"].items() if tags == labels(io, name)}
        rows = [[s["timeMs"], s["value"]] for s in wal["samples"] if s["ref"] in refs]
        require(rows and all(math.isfinite(v) for _, v in rows), "missing/nonfinite WAL " + name)
        require(all(y[0] > x[0] for x, y in zip(rows, rows[1:])), "unordered WAL")
        streams[name] = rows
    return wal, streams


def anchor(io, start):
    deadline = now() + 35000
    while now() < deadline:
        points = selector(io, "up")
        if points:
            t, v = points[-1]
            require(v == 1 and start <= t <= now() < t + PERIOD, "stale scrape anchor")
            return points
        time.sleep(.2)
    raise TimeoutError("no actual target scrape")


def recover(io, ev, end, sealed, pre, log):
    last = pre[RAW][-1][0]
    require(last == pre["up"][-1][0], "last successful scrape before stop")
    slots = [last + PERIOD, last + 2 * PERIOD]
    log.update(lastSuccessMs=last, skippedSlotsMs=slots)
    require(log["stoppedMs"] < slots[0], "first missing slot predates stop")
    wait_until(slots[-1] + 500)
    cut = ev.check(end, sealed, 9, INPUT)
    log["disconnected"] = cut
    require(cut["startMs"] > slots[-1] and now() < last + 3 * PERIOD, "cut interval")
    log["restartMs"] = now()
    io._start_prom("prom-restart.log")
    boundary = log["restartReadyMs"] = ready(io)
    # A replayed rule may precede the new raw. Never accept it as recovery.
    deadline = boundary + 60000
    while now() < deadline:
        raw = [s for s in selector(io, RAW) if s[0] > boundary]
        if raw:
            require(raw[0][1] == 9, "first recovery raw")
            rule = [s for s in selector(io, RULE) if s[0] > raw[0][0]]
            if rule:
                require(rule[0][1] == 9 and rule[0][0] < raw[0][0] + PERIOD, "first recovery rule")
                log["recoveryPair"] = [raw[0], rule[0]]
                break
        time.sleep(.25)
    else:
        raise TimeoutError("no fresh raw/rule pair")
    io._stop_prom()
    log["recoveryStoppedMs"] = now()
    wal, streams = samples(io)
    log["recovered"] = streams
    log["finalFiles"] = wal["files"]
    for name, old in pre.items():
        require(streams[name][:len(old)] == old, "pre-restart WAL prefix drift")
    require(not any(log["stoppedMs"] < t < log["restartMs"] for t, _ in streams["up"] + streams[RAW]),
            "samples during outage")
    raw, rule = log["recoveryPair"]
    require(raw in streams[RAW] and rule in streams[RULE] and [raw[0], 1] in streams["up"]
            and boundary < raw[0] < rule[0] <= log["recoveryStoppedMs"], "recovery WAL/selector disagreement")
    identity = labels(io, RAW)
    return chk.check_prometheus_wal_recovery(wal, INPUT, "m1-a", 9, boundary,
                                            extra_labels={k: v for k, v in identity.items() if k != "__name__"},
                                            skipped_scrape_slots_ms=slots)


def trial(io, group):
    ev = Evidence(io, group)
    if now() % STEP > 140000:
        wait_until((now() // STEP + 1) * STEP + 1000)
    if now() % STEP < 2000:
        time.sleep(2)
    end = (now() // STEP + 1) * STEP
    phase = group.startswith("offset")
    offset = int(group[6:]) * 1000 if phase else None
    increments = [2, 3, 4] if phase else [0 if group == "zero" else 2]
    log = ev.log["timing"] = {"intervalMs": PERIOD, "offsetMs": offset, "endMs": end}
    ev.control({"now": iso(end + 130000)})
    ev.seal("m1b", 0, end)
    if phase:
        log["startMs"] = now()
        io._start_prom("prom.log")
        log["readyMs"] = ready(io)
        log["anchorSamples"] = anchor(io, log["startMs"])
        base = log["anchorSamples"][-1][0]
        targets = [base + PERIOD * i + offset for i in (1, 2, 3)]
    else:
        targets = [now()]
    require(targets[-1] < end, "phase crosses fixed window")
    groups = []
    for i, (amount, stamp) in enumerate(zip(increments, targets)):
        name = f"p6-{group}-{i}"
        groups.append([event("m1a", i * 3 + n, name + "-" + kind, stamp, kind, val, name)
                       for n, (kind, val) in enumerate((("input", amount), ("output", 1), ("req", 1)), 1)])
    ev.plan([row for batch in groups for row in batch])
    for i, batch in enumerate(groups):
        # Avoid competing for the scheduler with the scrape at S+0. Keep the original
        # slot, nominal timestamp and strict 0..500 ms measured offset check below.
        dispatch = targets[i] + (150 if offset == 0 else 0)
        write = ev.send(batch, dispatch)
        write["dispatchTargetMs"] = dispatch
        write["scheduledMs"] = targets[i]
        ev.seal("m1a", batch[-1]["seq_no"], end)
        sealed = ev.snapshot(end, end + 130000, end)
        ev.check(end, sealed, sum(increments[:i+1]), INPUT)
    if not phase:
        log["startMs"] = now()
        io._start_prom("prom.log")
        log["readyMs"] = ready(io)
    time.sleep(36)
    log["stopRequestedMs"] = now()
    io._stop_prom()
    log["stoppedMs"] = now()
    wal, streams = samples(io)
    log.update(files=wal["files"], samples=streams, rawLabels=labels(io, RAW), ruleLabels=labels(io, RULE))
    up = streams["up"]
    require(all(log["startMs"] <= t <= log["stoppedMs"] and v == 1 for t, v in up), "failed target scrape")
    require(all(b[0] - a[0] == PERIOD for a, b in zip(up, up[1:])), "nonconsecutive target slots")
    require(all([t, 1] in up for t, _ in streams[RAW]), "unpaired raw")
    require(all(streams[RAW][0][0] <= t <= log["stoppedMs"] for t, _ in streams[RULE]), "rule time window")
    if not phase:
        first, rule = streams[RAW][0], streams[RULE][0]
        require(first[0] == up[0][0] and ev.log["writes"][0]["ackMs"] < first[0]
                and first[1] == rule[1] == increments[0] and first[0] < rule[0] < first[0] + PERIOD,
                "first raw or rule not backed by confirmed DELTA")
    else:
        require([base, 1] in up, "anchor not in WAL")
        for i, write in enumerate(ev.log["writes"]):
            slot = base + PERIOD * (i + 1)
            actual = write["sentMs"] - slot
            write.update(slotMs=slot, actualOffsetMs=actual)
            require([slot, 1] in up and offset <= actual <= offset + 500
                    and write["sentMs"] <= write["ackMs"] < slot + PERIOD, "phase timing miss")
        require(streams[RAW][-1][0] >= ev.log["writes"][-1]["ackMs"]
                and streams[RULE][-1][0] > ev.log["writes"][-1]["ackMs"], "missing post-commit trend")
        if group == "offset14":
            log["recovery"] = recover(io, ev, end, sealed, streams, log)
    ev.finish()
    return log
