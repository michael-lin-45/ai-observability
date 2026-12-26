"""R3 review 20: isolated G2 observations. No observations are shared across cases."""
import concurrent.futures
import datetime as dt
import json
import time
import urllib.parse as enc

import m14_g2_contract as contract
from m14_g2_contract import require
import run_m13_b2_online as b2

STEP = 300000
REQUEST = "REL-016"
INPUT = "RUN-011"
METRIC = {"req": REQUEST, "input": INPUT, "output": "RUN-012"}


def now():
    return int(time.time() * 1000)


def iso(ms):
    return dt.datetime.fromtimestamp(ms / 1000, dt.timezone.utc).isoformat().replace("+00:00", "Z")


def when(text):
    return round(dt.datetime.fromisoformat(text.replace("Z", "+00:00")).timestamp() * 1000)


def event(producer, seq, name, end, kind="req", amount=1, request=None):
    return {"producer": producer, "seq_no": seq, "event_id": name, "request": request or name,
            "metric": METRIC[kind], "amount": amount, "endNs": end * 10**6, "point_no": 0, "source_version": 1}


def decode(wire):
    result = []
    for rm in json.loads(wire)["resourceMetrics"]:
        producer, = [a["value"]["stringValue"] for a in rm["resource"]["attributes"] if a["key"] == "producer.id"]
        scope, = rm["scopeMetrics"]
        metric, = scope["metrics"]
        require(metric["sum"]["aggregationTemporality"] == 1, "wire temporality")
        point, = metric["sum"]["dataPoints"]
        attrs = {a["key"]: a["value"]["stringValue"] for a in point["attributes"]}
        if metric["name"] == "ai.agent.http.request.count":
            mid = REQUEST
        else:
            require(metric["name"] == "gen_ai.client.token.usage", "wire metric")
            mid = {"input": INPUT, "output": "RUN-012"}[attrs["gen_ai.token.type"]]
        require(attrs["obs.m1.size"] == "1", "wire point size")
        result.append(dict(producer=producer, event_id=attrs["obs.m1.event"], request=attrs["obs.m1.request"],
                           point_no=int(attrs["obs.m1.ordinal"]), source_version=int(attrs["obs.m1.version"]),
                           seq_no=int(attrs["obs.m1.sequence"]), endNs=int(point["timeUnixNano"]),
                           metric=mid, amount=int(point["asInt"])))
    return result


class Evidence:
    def __init__(self, io, group):
        self.io = io
        self.log = io.audit["delta"] = {"group": group, "writes": [], "controls": [], "states": [],
                                         "seals": [], "reads": [], "plan": []}
        self.confirmed = []
        self.receipts = []
        self.initial = self.state()
        require(self.initial["revision"] == self.initial["generation"] == self.initial["through_ms"] == 0
                and self.initial.get("test_time") is None, "new empty online domain required")

    def state(self):
        row = self.io.get_adm("admin/m1/state?system=m1-a")
        self.log["states"].append(dict(row, atMs=now()))
        require(all(type(row.get(k)) is int and row[k] >= 0 for k in ("revision", "generation", "through_ms")),
                "invalid online state")
        require(row["revision"] == len(self.confirmed), "revision not bound to receipts")
        return row

    def control(self, payload):
        result = self.io.post_adm("admin/m1/test/control", payload)
        self.log["controls"].append({"request": payload, "entered": result, "atMs": now()})
        require(type(result) is int, "missing entered counter")
        return result

    def seal(self, writer, last, end, accepted=True):
        payload = dict(system="m1-a", producer=writer, last=last, through=iso(end))
        ok = self.io.post_adm("admin/m1/seal", payload)
        self.log["seals"].append(dict(payload, accepted=ok, atMs=now()))
        require(ok is accepted, "unexpected seal response " + writer)

    def plan(self, rows):
        self.log["plan"] = rows
        self.io._seal_record("expected", {"group": self.log["group"], "rows": rows})

    def send(self, rows, target=None, barrier=None):
        writer, = {k["producer"] for k in rows}
        token = {"m1a": self.io.tok_a, "m1b": self.io.tok_b}[writer]
        points = [b2.make_metric_row(writer, r["seq_no"], r["event_id"], r["request"], r["amount"],
                                     {v: k for k, v in METRIC.items()}[r["metric"]], r["endNs"] // 10**6)
                  for r in rows]
        wire, witness = b2.serialize_and_presend_check(self.io.release_dir, points)
        decoded = decode(wire)
        require(witness["pass"] and decoded == rows, "serialized key/time/value mismatch")
        entry = {"wire": decoded, "witness": witness, "receipts": []}
        self.log["writes"].append(entry)
        if target is not None:
            wait_until(target)
        if barrier:
            barrier()
        entry["sentMs"] = now()
        status, body = b2.send_wire(self.io.http_port, token, wire)
        entry["ackMs"] = now()  # immediately after the accepted HTTP response, before administrative reads
        entry["reply"] = reply = contract.envelope(status, body, "metric")
        require(reply.get("accepted") == reply.get("parsed") == len(rows) and reply.get("quarantined") == 0,
                "acceptance mismatch")
        for key in decoded:
            receipts = self.lookup(writer, key["event_id"])
            row = contract.check_receipt(key, receipts)
            entry["receipts"].append(row)
            self.receipts.append(row)
            self.confirmed.append(key)
        n = len(self.confirmed)
        require(len({r["receipt_id"] for r in self.receipts}) == n and
                {r["revision"] for r in self.receipts} == set(range(1, n + 1)), "receipt revision set")
        return entry

    def lookup(self, writer, key):
        return self.io.get_adm("admin/m1/receipts?" + enc.urlencode(
            {"system": "m1-a", "producer": writer, "event": key}))

    def missing(self, key):
        reply = self.lookup(key["producer"], key["event_id"])
        self.log["missing"] = {"key": key, "receipts": reply, "atMs": now()}
        require(reply == [], "gap already committed")

    def snapshot(self, end, clock, through):
        state = self.state()
        require(state["test_time"] == clock and state["through_ms"] == through, "clock/watermark mismatch")
        require(through <= end, "invalid through boundary")
        return state

    def query(self, end, ids):
        payload = {"systemKey": "m1-a", "from": iso(end - STEP), "to": iso(end), "step": "5m", "metricIds": ids}
        record = {"request": payload, "startMs": now()}
        self.log["reads"].append(record)
        results = self.io.post_rd("metrics/query/batch", payload)
        record.update(endMs=now(), results=results)
        require(set(results) == set(ids) and all(results[k]["metricId"] == k for k in ids), "batch members")
        return record

    def check(self, end, state, expected, mid=REQUEST, since=None):
        read = self.query(end, [mid])
        row = read["results"][mid]
        if since is not None:
            require(0 <= read["endMs"] - since <= 60000, "visibility SLA exceeded")
        # Aligned pending windows also pass through FixedBatchFormula.evaluate (online revision).
        source = f"fixed-batch/online-r{state['revision']}-g{state['generation']}"
        if expected is None:
            require(row["status"] == "WAITING_EVALUATION" and row.get("rangeSummary") is None
                    and not row.get("points") and row["source"] == source,
                    "missing sequence must wait without data")
        else:
            summary = row.get("rangeSummary") or {}
            require(row["status"] == summary.get("dataStatus") == "FRESH" and summary.get("state") == "COMPLETE"
                    and summary.get("source") == row["source"] == source
                    and type(summary.get("value")) in (float, int) and summary["value"] == expected
                    and summary["systemKey"] == "m1-a" and when(summary["from"]) == end - STEP
                    and when(summary["to"]) == end, "formal result scope/value")
        return read

    def finish(self):
        require(self.confirmed == self.log["plan"], "committed key plan mismatch")
        self.io._seal_record("confirmed", self.log)


def midnight(io):
    ev = Evidence(io, "APP-TC-004")
    day = (max(now(), ev.initial["through_ms"]) // 86400000 + 1) * 86400000
    end = day + 2 * STEP
    clock = end + 130000
    rows = [event("m1a", i, f"utc-k{i}", stamp) for i, stamp in
            ((1, day), (3, day + STEP + 1), (2, day + STEP))]
    ev.plan(rows)
    ev.send(rows[:2])
    ev.control({"now": iso(clock)})
    ev.seal("m1b", 0, end)
    ev.missing(rows[2])
    ev.seal("m1a", 3, end, False)
    before = ev.snapshot(end, clock, 0)
    pending = ev.check(day + STEP, before, None)["results"][REQUEST]
    ev.send(rows[2:])
    ev.seal("m1a", 3, end)
    after = ev.snapshot(end, clock, end)
    values = [ev.check(t, after, 1)["results"][REQUEST]["rangeSummary"]["value"] for t in (day, day + STEP, end)]
    submitted = [{"key": row["event_id"], "sequence": row["seq_no"],
                  "eventTimeUtc": iso(row["endNs"] // 10**6)} for row in ev.confirmed]
    ev.finish()
    return dict(submittedEvents=submitted, preBackfillSealed=pending["status"] == "FRESH", postBackfillWindows=values)


def race(io):
    ev = Evidence(io, "PLT-TC-012")
    end = now() // STEP * STEP
    def request(writer, n):
        return event(writer, n, f"d12-{writer}-{n}", end - STEP + n * 1000)
    a = [request("m1a", i) for i in (1, 2, 3, 4, 5)]
    b = [request("m1b", i) for i in (1, 3, 2)]
    ev.plan(a[:3] + b + a[3:])
    ev.send(a[:3])
    ev.seal("m1a", 3, end)
    ev.send(b[:2])
    ev.missing(b[2])
    gap = []
    for offset in (119000, 120000):
        ev.control({"now": iso(end + offset)})
        ev.seal("m1b", 3, end, False)
        gap.append(ev.snapshot(end, end + offset, 0))
        ev.check(end, gap[-1], None)
    ack6 = ev.send(b[2:])["ackMs"]
    ev.seal("m1b", 3, end)
    before = ev.snapshot(end, gap[-1]["test_time"], end)
    grace = before["through_ms"]
    require([s["test_time"] - grace for s in gap] == [119000, 120000], "grace interval")
    six = ev.check(end, before, 6, since=ack6)
    observations = ev.log["barriers"] = []
    revisions = [before["revision"]]
    require(ev.control({"passes": 2}) == 0, "barrier arm failed")
    with concurrent.futures.ThreadPoolExecutor(max_workers=1) as executor:
        active = executor.submit(ev.query, end, [REQUEST, "REL-001"])
        for count, key in enumerate(a[3:], 1):
            deadline = now() + 4500
            while now() < deadline:
                require(not active.done(), "query completed before barrier")
                entered = ev.control({})
                require(entered in (count - 1, count), "unexpected barrier count")
                if entered == count:
                    break
                time.sleep(0.05)
            else:
                raise TimeoutError("barrier entry timeout")
            observations.append({"entered": entered, "atMs": now()})
            def active_barrier():
                require(not active.done() and now() < deadline, "in-flight barrier expired")
            write = ev.send([key], barrier=active_barrier)
            observations[-1].update(sentMs=write["sentMs"], ackMs=write["ackMs"])
            # A seal changes generation too. Do not release barrier 2 by resealing barrier 1.
            late = ev.snapshot(end, before["test_time"], end - STEP)
            revisions.append(late["revision"])
            require(late["generation"] == before["generation"] + count, "unexpected generation during query")
        mixed = active.result(timeout=15)
    entered = ev.control({})
    require(entered == len(observations) == 2 and mixed["startMs"] <= observations[0]["atMs"]
            and observations[-1]["sentMs"] <= mixed["endMs"], "in-flight bounds")
    for item in mixed["results"].values():
        require(item["status"] == "WAITING_EVALUATION" and item["source"] == "fixed-batch/version-changed"
                and not item.get("points") and item.get("rangeSummary") is None, "mixed revision escaped")
    ev.seal("m1a", 5, end)
    final = ev.snapshot(end, before["test_time"], end)
    settled = ev.check(end, final, 8, since=write["ackMs"])
    ev.finish()
    row = mixed["results"][REQUEST]
    return dict(barrierPasses=len(observations), barrierEnteredCount=entered, revisionsObserved=revisions,
                inFlightStatus=row["status"], inFlightSource=row["source"],
                inFlightValue=(row.get("rangeSummary") or {}).get("value"),
                watermarkBeforeMs=before["through_ms"], watermarkAfterMs=final["through_ms"], graceStartMs=grace,
                commitAtMs=write["ackMs"], settledObservedAtMs=settled["endMs"],
                initialVisibilityMs=six["endMs"] - ack6,
                settledValue=settled["results"][REQUEST]["rangeSummary"]["value"])


def wait_until(target):
    left = target - now()
    if left > 0:
        time.sleep(left / 1000)


def reconcile(cold, log):
    keys = log["plan"]
    counts = cold["businessCounts"]
    require(counts == {"metric_fact": len(keys), "m1_receipt": len(keys), "obs_trace": 0}, "cold group counts")
    received = cold["effectiveFacts"]
    require(len(received) == len(keys) and all(r in received for r in keys), "cold key/time/value mismatch")
    if log["group"] == "APP-TC-004":
        day = keys[0]["endNs"]
        width = STEP * 10**6
        bins = [[r["event_id"] for r in received if end - width < r["endNs"] <= end]
                for end in (day, day + width, day + 2 * width)]
        require(bins == [["utc-k1"], ["utc-k2"], ["utc-k3"]], "cold UTC membership")
        cold["utcWindows"] = bins
