"""Review 20 offline CLI probes. Only process, clock, FS, HTTP and DB boundaries are substituted."""
import concurrent.futures
import contextlib
import datetime as dt
import hashlib
import io
import json
import struct
import sys
import threading
import urllib.parse as parse
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import test_m14_g2_adapter as base

g = base.g
OUT = base.OUT
RACE = "PLT-TC-012"
UTC = "APP-TC-004"
PHASE = "PLT-TC-006"


def ms(text):
    return round(dt.datetime.fromisoformat(text.replace("Z", "+00:00")).timestamp() * 1000)


def response(data, bare=False):
    obj = data if bare else {"code": 0, "data": data}
    reply = io.BytesIO(json.dumps(obj).encode())
    reply.status = 200
    return reply


class Probe(base.Sandbox):
    def __init__(self, case, fault):
        super().__init__(fault)
        self.case = case
        self.reset_domain()

    def reset_domain(self):
        self.state = {"revision": 0, "generation": 0, "through_ms": 0, "test_time": None}
        self.seals = {"m1a": 0, "m1b": 0}
        self.entries = []
        self.entered = 0
        self.arm = 0
        self.releases = [threading.Event(), threading.Event()]
        self.arrived = [threading.Event(), threading.Event()]

    def launch(self, cmd, **kw):
        if self.case != PHASE:
            return super().launch(cmd, **kw)
        if cmd[-1] == "run":
            if "SPRING_PROFILES_ACTIVE" not in kw["env"]:
                base.OUT = Path(kw["cwd"]).parent
                self.group = base.OUT.name
                self.starts = 0
                self.owned = []
                self.reset_domain()
                self.commits = []
                self.history = []
            return super().launch(cmd, **kw)
        assert Path(cmd[0]).name == "prometheus.exe"
        assert cmd[2] == f"--storage.tsdb.path={base.OUT / 'tsdb'}"
        self.events.append("prom-up")
        self.launched = self.ms
        box = self

        class Prom(base.Process):
            def terminate(self):
                box.history.extend(box.streams())
                box.fs[base.OUT / "tsdb/wal/00000000"] = box.encode()
                box.events.append("prom-down")
                super().terminate()
        return Prom(3, self.fault)

    def streams(self):
        data = []
        for t in range(self.launched + 3000, self.ms + 1, 15000):
            offset = 800 if self.group == "offset0" and self.fault == "skew" and t > self.launched + 3000 else 0
            data.append((1, t + offset, 1))
            seen = [amount for at, amount in self.commits if at < t]
            if not seen:
                continue
            if self.group == "zero" and self.fault == "missing-zero":
                continue
            value = sum(seen)
            if self.group == "first2" and self.fault == "first":
                value = 0
            if self.group == "offset7" and len(seen) == 2:
                value = 4  # an alternate intermediate trend does not change the sealed sum
            if self.group == "offset14" and self.history and self.fault == "stale":
                continue
            data.append((2, t, value))
            if t + 4000 <= self.ms:
                data.append((3, t + 4000, 8 if self.history and self.fault == "wrong-rule" else value))
        return data

    def series(self):
        tags = dict(base.LABELS, system_key="m1-a", metric_id="RUN-011", statistic="value", window="5m",
                    model="demo", gen_ai_token_type="input")
        return {1: dict(base.LABELS, __name__="up"), 2: dict(tags, __name__="workbuddy_committed_window"),
                3: dict(tags, __name__="workbuddy:metric:window_value")}

    def prom(self, u):
        if u.path == "/-/ready":
            return response({}, True)
        assert u.path == "/api/v1/query"
        expr = parse.parse_qs(u.query)["query"][0]
        assert expr.endswith("[180s]")
        ref, = [k for k, tags in self.series().items() if tags["__name__"] == expr.split("{")[0]]
        pts = [[t / 1000, str(value)] for k, t, value in self.history + self.streams() if k == ref]
        data = [{"metric": self.series()[ref], "values": pts}] if pts else []
        return response({"status": "success", "data": {"resultType": "matrix", "result": data}}, True)

    def encode(self):
        def record(buf):
            return struct.pack(">BHI", 1, len(buf), g.chk._crc32c(buf)) + buf
        series = b"\x01"
        for ref, tags in self.series().items():
            if ref == 3 and self.group == "first2" and self.fault == "foreign":
                tags["instance"] = "other"
            series += struct.pack(">QB", ref, len(tags))
            for k, v in tags.items():
                series += bytes([len(k)]) + k.encode() + bytes([len(v)]) + v.encode()
        rows = self.history[:]
        if self.group == "offset14" and self.fault == "not-skipped" and self.history[0][1] < self.launched:
            rows.append((1, self.launched - 1000, 1))
            rows.sort(key=lambda r: r[1])
        return record(series) + b"".join(record(struct.pack(">BQqBBd", 2, k, t, 0, 0, v)) for k, t, v in rows)

    def java(self, cmd, **kw):
        if "javac.exe" in cmd[0]:
            src = self.fs[base.OUT / "tools/ColdReadCheck.java"]
            assert b"join metric_fact" in src and b"ACCESS_MODE_DATA=r;IFEXISTS=TRUE" in src
            return SimpleNamespace()
        assert cmd[-3] == "ColdReadCheck" and cmd[-1] == "effective"
        self.events.append("cold")
        n = len(self.entries)
        lines = []
        for i, row in enumerate(self.entries):
            data = list(row)
            if self.fault == "cold-key" and i == 0:
                data[1] = "unrelated"
            if self.fault == "cold-time" and i == 1:
                data[6] -= 1000000
            if self.fault == "cold-value" and i == 0:
                data[-1] += 1
            lines.append("|".join(map(str, data)))
        return SimpleNamespace(stdout="\n".join(lines + [f"0,0,0,{n},{n},0"]))

    def receive(self, req):
        if self.fault == "rejected":
            return response({"parsed": 1, "accepted": 0, "quarantined": 1})
        resources = json.loads(req.data)["resourceMetrics"]
        for rm in resources:
            writer = next(x["value"]["stringValue"] for x in rm["resource"]["attributes"] if x["key"] == "producer.id")
            metric = rm["scopeMetrics"][0]["metrics"][0]
            dp = metric["sum"]["dataPoints"][0]
            a = {x["key"]: x["value"]["stringValue"] for x in dp["attributes"]}
            mid = {None: "REL-016", "input": "RUN-011", "output": "RUN-012"}[a.get("gen_ai.token.type")]
            assert mid != "REL-016" or dp["asInt"] == "1"
            stamp = int(dp["timeUnixNano"])
            self.entries.append((writer, a["obs.m1.event"], int(a["obs.m1.sequence"]), int(a["obs.m1.version"]),
                                 int(a["obs.m1.ordinal"]), a["obs.m1.request"], stamp, mid, int(dp["asInt"])))
            if mid == "RUN-011":
                self.commits.append((self.ms, int(dp["asInt"])))
            self.state["generation"] += 1
            self.state["revision"] += 1
            self.seals[writer] = min(self.seals[writer], ((stamp - 1) // 300000000000) * 300000)
        self.state["through_ms"] = min(self.seals.values())
        if self.entered:
            self.releases[self.entered - 1].set()
        return response({"accepted": len(resources), "parsed": len(resources), "quarantined": 0})

    def batch(self, payload):
        left, end = ms(payload["from"]), ms(payload["to"])
        if self.arm:
            assert payload["metricIds"] == ["REL-016", "REL-001"]
            self.arm = 0
            for idx in range(2):
                self.entered += 1
                self.arrived[idx].set()
                if not self.releases[idx].wait(timeout=2):
                    break
            return response({k: {"metricId": k, "source": "fixed-batch/version-changed", "points": [],
                                 "status": "FRESH" if self.fault == "mixed" and k == "REL-001" else "WAITING_EVALUATION"}
                             for k in payload["metricIds"]})
        mid, = payload["metricIds"]
        source = "fixed-batch/online-r{revision}-g{generation}".format(**self.state)
        if self.state["through_ms"] < end or self.state["test_time"] < end + 120000:
            status = "UNAVAILABLE" if self.fault == "unavailable" else "WAITING_EVALUATION"
            if self.fault == "unbound":
                source = "fixed-batch/incomplete"
            return response({mid: {"metricId": mid, "source": source, "status": status, "points": []}})
        total = sum(row[-1] for row in self.entries if row[-2] == mid and left * 10**6 < row[6] <= end * 10**6)
        if self.fault == "slow6" and total == 6 or self.fault == "slow8" and total == 8:
            self.ms += 61000
        if self.fault == "sum" or (self.fault == "cut" and self.group == "offset14" and self.history):
            total += 1
        return response({mid: {"metricId": mid, "status": "FRESH", "source": source,
                               "rangeSummary": {"from": payload["from"], "to": payload["to"], "systemKey": "m1-a",
                                                "dataStatus": "FRESH", "state": "COMPLETE", "value": total, "source": source}}})

    def network(self, req, **kw):
        u = parse.urlparse(req if isinstance(req, str) else req.full_url)
        assert u.hostname == "127.0.0.1"
        if u.port == 20814:
            return self.prom(u)
        assert u.port == 20810
        path = u.path.removeprefix("/api/v1/")
        if path.startswith("auth/") or path == "metrics/catalog":
            return super().network(req, **kw)
        self.events.append(path)
        self.ms += 2
        body = json.loads(req.data) if req.data else {}
        if path == "/v1/metrics":
            return self.receive(req)
        if path == "admin/m1/receipts":
            params = dict(parse.parse_qsl(u.query))
            rows = []
            for idx, item in enumerate(self.entries, 1):
                if item[:2] == (params["producer"], params["event"]):
                    rows.append({"producer": item[0], "event_id": item[1], "seq_no": item[2], "point_no": item[4],
                                 "source_version": item[3], "outcome": "COMMITTED", "reason": "", "revision": idx,
                                 "receipt_id": idx, "digest": hashlib.sha256(str(item).encode()).hexdigest()})
            if self.fault == "seq" and rows:
                rows[0]["seq_no"] += 33
            return response(rows)
        if path == "admin/m1/state":
            state = dict(self.state)
            if self.fault == "watermark" and self.entries:
                state["through_ms"] = -100
            if self.fault == "clock":
                state["test_time"] = None
            return response(state)
        if path == "admin/m1/seal":
            writer, last = body["producer"], body["last"]
            if {r[2] for r in self.entries if r[0] == writer} != set(range(1, last + 1)):
                return response(self.fault == "premature")
            self.seals[writer] = ms(body["through"])
            self.state["through_ms"] = min(self.seals.values())
            self.state["generation"] += 1
            return response(True)
        if path == "admin/m1/test/control":
            if "now" in body:
                self.state["test_time"] = ms(body["now"])
                self.state["generation"] += 1
            if "passes" in body:
                self.arm = body["passes"]
                return response(0)
            if not body:
                idx = self.state["revision"] - 6
                if idx in (0, 1):
                    assert self.arrived[idx].wait(timeout=1)
                if self.fault == "no-second" and self.entered == 2:
                    return response(1)
            return response(self.entered)
        if path == "metrics/query/batch":
            return self.batch(body)
        raise AssertionError("unplanned path " + path)

    def run_case(self):
        with patch.object(base, "OUT", OUT), self.isolate(), patch.object(sys, "argv", base.ARGS[:-1] + [self.case]):
            code = g.main()
        doc = json.loads(self.fs[OUT / "g2_summary.json"])
        status = int(self.fs[OUT / "g2.exit"])
        assert doc["selectedCases"] == [self.case] and code == status == doc["exitCode"] == int(not doc["pass"])
        assert set(doc["sections"]).issubset({"catalogVerification", self.case})
        assert "tc001_seed_exclusive_window" not in doc["callTrace"]
        assert "/v1/traces" not in self.events and self.events.count("revoke") == self.events.count("cold") > 0
        if self.case == PHASE:
            if code == 0:
                assert [x["group"] for x in doc["audit"]["groups"]] == ["first2", "zero", "offset0", "offset7", "offset14"]
                assert self.events.count("cold") == 5
            assert len(doc["audit"]["groups"]) == self.events.count("revoke")
        if self.case != PHASE:
            assert self.starts == 2 and "start-prom" not in self.events
            assert all(r[1].startswith("d12-" if self.case == RACE else "utc-") for r in self.entries)
        if self.fault == "no-second":
            assert len(self.entries) == 7
        children = [json.loads(self.fs[Path(entry["path"])]) for entry in doc["audit"].get("groups", [])]
        if self.case == PHASE:
            assert all(r["event_id"].startswith("p6-" + child["runId"] + "-")
                       for child in children for r in child["audit"]["delta"]["plan"])
            assert all(self.fs[Path(item["path"]).parent / "m1-scrape.credential"] == b""
                       for item in doc["audit"]["groups"])
            if not code:
                assert [len(c["audit"]["prometheusRuns"]) for c in children] == [1, 1, 1, 1, 2]
                assert all(p["exitCode"] == 1 for c in children for p in c["audit"]["prometheusRuns"])
        return {"groups": [{"id": d["runId"], "exit": d["exitCode"], "error": d.get("error"),
                             "delta": d["audit"].get("delta"), "cold": d.get("coldReads")} for d in children],
                "case": self.case, "fault": self.fault, "commandExit": code, "fileExit": status,
                "summaryExit": doc["exitCode"], "trace": doc["callTrace"], "error": doc.get("error"),
                "cleanup": doc["cleanupErrors"], "revocations": self.events.count("revoke"),
                "coldReads": self.events.count("cold"), "sent": [r[1] for r in self.entries],
                "observations": doc["audit"].get("delta") if not code else None,
                "section": doc["sections"].get(self.case) if not code else None,
                "cold": doc.get("coldReads") if not code else None}


def exercise(spec):
    case, fault, reason = spec
    result = Probe(case, fault).run_case()
    result["expected"] = reason
    result["matches"] = result["commandExit"] == int(bool(reason)) and reason in str([result["error"], result["cleanup"]])
    return result


def main():
    if not __debug__:
        raise RuntimeError("assertions required")
    checks = {RACE: {"good": "", "watermark": "invalid online state", "clock": "clock/watermark",
                     "premature": "unexpected seal", "no-second": "TimeoutError", "mixed": "mixed revision",
                     "unbound": "missing sequence",
                     "slow6": "visibility SLA", "slow8": "visibility SLA", "cold-key": "cold key/time/value"},
              UTC: {"good": "", "seq": "receipt mismatch", "rejected": "acceptance mismatch",
                    "unavailable": "missing sequence", "premature": "unexpected seal", "sum": "formal result",
                    "unbound": "missing sequence", "cold-time": "cold key/time/value"}}
    checks[PHASE] = {"good": "", "missing-zero": "missing/nonfinite WAL", "first": "first raw or rule",
                     "skew": "nonconsecutive target", "foreign": "missing/nonfinite WAL",
                     "stale": "TimeoutError", "not-skipped": "samples during outage", "cut": "formal result",
                     "wrong-rule": "first recovery rule", "revoke-count": "nonzero revocation",
                     "cold-value": "cold key/time/value"}
    tasks = [(case, fault, reason) for case, faults in checks.items() for fault, reason in faults.items()
             if not sys.argv[1:] or case in sys.argv[1:]]
    assert tasks
    for args in [base.ARGS[:-2], base.ARGS + ["--case", UTC], base.ARGS[:-1] + ["PLT-TC-011"]]:
        box = base.Sandbox("selection")
        with box.isolate(), patch.object(sys, "argv", args), contextlib.redirect_stderr(io.StringIO()):
            try:
                g.main()
                raise AssertionError("unsafe case selection")
            except SystemExit as exc:
                assert exc.code == 2 and not box.events and not box.fs
    print(json.dumps({"synthetic": True, "selectionRejections": 3, "expected": tasks,
                      "scripts": {p.name: base.rt.sha256_file(p) for p in map(Path, (
                          __file__, base.__file__, g.__file__, g.delta.__file__, g.phase.__file__, g.rt.__file__, g.contract.__file__,
                          g.chk.__file__, g.b2mod.__file__))}}), flush=True)
    failures = []
    with concurrent.futures.ProcessPoolExecutor(max_workers=4) as pool:
        for row in pool.map(exercise, tasks):
            print(json.dumps(row), flush=True)
            if not row["matches"]:
                failures.append([row["case"], row["fault"]])
    print(json.dumps({"total": len(tasks), "mismatch": failures}))
    return int(bool(failures))


if __name__ == "__main__":
    sys.exit(main())
