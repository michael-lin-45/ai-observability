"""Frozen r2 contracts. No network, subprocess or database access."""
import hashlib
import json
import re
import zipfile
from pathlib import Path

import m13_checkers as chk
import m13_runtime as rt

RELEASE = "m14-20261224-r2"
FREEZE = "42740c5f981c4b16d791d2cfd9a01063634b6757f9f2226c1acefa8da7876978"
FULL = Path("D:/m11obs/input/full.json")
FULL_SHA = "ca584b06952857eb1d613c7db50c140074a523bae2d921ae343cd9710ea09061"
REUSE = Path("D:/m14obs/m14-r2a-20261224/runs/g2-006-clock-token-5")
RAW = "workbuddy_committed_window"
RULE = "workbuddy:metric:window_value"


def require(condition, message):
    if not condition:
        raise chk.SourceMismatchError(message)


def locked_candidate(release, tracked):
    require(release.name == RELEASE and rt.sha256_file(tracked) == FREEZE, "r2 manifest lock")
    doc = rt.load_manifest(release, tracked)
    require(doc["releaseId"] == RELEASE and doc["catalogPublication"]["status"] == "ACTIVE", "inactive release")
    files = rt.verify_frozen_artifacts(release, doc)
    deps = rt.pinned_deps_record()
    require(len(files) == 68 and deps == doc["pinnedDependencies"], "artifact or dependency drift")
    require(rt.sha256_file(FULL) == FULL_SHA, "fixed input drift")
    return {"manifestSha256": FREEZE, "fixedInputSha256": FULL_SHA, "artifacts": files, "dependencies": deps}


def envelope(status, body, name):
    if isinstance(body, (str, bytes)):
        body = json.loads(body)
    require(status == 200 and isinstance(body, dict) and type(body.get("code")) is int
            and body["code"] == 0 and isinstance(body.get("data"), dict), name + " envelope")
    return body["data"]


def catalog(release, tracked, response):
    data = envelope(*response, "catalog")
    require(rt.sha256_file(tracked) == FREEZE and rt.sha256_file(FULL) == FULL_SHA, "catalog input drift")
    doc = rt.load_manifest(release, tracked)
    pub = doc["catalogPublication"]
    with zipfile.ZipFile(release / "app.jar") as jar:
        yaml = jar.read("BOOT-INF/classes/observability/metric-catalog-v1.yaml")
    file_sha = hashlib.sha256(yaml).hexdigest()
    require(file_sha == pub["sourceSha256"] == doc["source"]["catalogYamlSha256"], "catalog YAML drift")
    header, = [line.split(":", 1)[1].strip().strip("\"'") for line in yaml.decode().splitlines()
               if line.strip().startswith("source_sha256:")]
    content = json.loads(FULL.read_bytes())[0]["contentSha256"]
    require(pub["status"] == "ACTIVE" and data.get("catalogVersion") == pub["version"] == "2026-12-12.1",
            "catalog version mismatch")
    require(data.get("sourceSha256") == header, "catalog source mismatch")
    require(data.get("contentSha256") == content, "catalog content mismatch")
    return {"activeVersion": data["catalogVersion"], "liveSourceSha256": data["sourceSha256"],
            "liveContentSha256": data["contentSha256"], "yamlHeaderSourceSha256": header,
            "manifestYamlFileSha256": file_sha, "fullJsonContentSha256": content}


def reuse_001():
    summary = REUSE / "g2_summary.json"
    dom = REUSE / "tc1_before_scrape.dom.json"
    require(rt.sha256_file(summary) == "275585713c2201ebe43ef9adbec453b0ca4220370b5900a93551f062f93bc668"
            and rt.sha256_file(dom) == "5501a6e823d631730691e999d013d60e58140fc2ab2611f5ff725c2ae3c32f5a",
            "14 cold/DOM evidence drift")
    doc = json.loads(summary.read_bytes())
    require(doc["releaseId"] == RELEASE, "reuse release")
    section = doc["sections"]["PLT-TC-001"]
    return {"scope": "review14 cold and DOM only, separate batch", "summary": str(summary),
            "summarySha256": rt.sha256_file(summary), "dom": str(dom), "domSha256": rt.sha256_file(dom),
            "coldReadSingle": section["coldReadSingle"], "coldReadBatch": section["coldReadBatch"]}


def wire_keys(wire):
    keys = []
    for resource in json.loads(wire)["resourceMetrics"]:
        scope, = resource["scopeMetrics"]
        metric, = scope["metrics"]
        require(metric["name"] == "ai.agent.http.request.count", "wire metric")
        point, = metric["sum"]["dataPoints"]
        attrs = {a["key"]: a["value"]["stringValue"] for a in point["attributes"] if a["key"].startswith("obs.m1.")}
        producer, = [a["value"]["stringValue"] for a in resource["resource"]["attributes"] if a["key"] == "producer.id"]
        keys.append({"producer": producer, "event_id": attrs["obs.m1.event"], "seq_no": int(attrs["obs.m1.sequence"]),
                     "source_version": int(attrs["obs.m1.version"]), "point_no": int(attrs["obs.m1.ordinal"]),
                     "request": attrs["obs.m1.request"], "endMs": int(point["timeUnixNano"]) // 10**6})
        require(point["asInt"] == "1" and attrs["obs.m1.size"] == "1", "invalid request point")
    return keys


def check_receipt(key, rows):
    require(isinstance(rows, list) and len(rows) == 1, "receipt cardinality " + key["event_id"])
    row = rows[0]
    for field in ("producer", "event_id", "seq_no", "source_version", "point_no"):
        require(type(row.get(field)) is type(key[field]) and row[field] == key[field], "receipt mismatch " + field)
    require(row.get("outcome") == "COMMITTED" and row.get("reason") == ""
            and re.fullmatch("[0-9a-f]{64}", row.get("digest") or "") and row["digest"] != "0" * 64
            and type(row.get("receipt_id")) is int and row["receipt_id"] > 0
            and type(row.get("revision")) is int, "uncommitted or incomplete receipt " + key["event_id"])
    return row


def check_trace_page(page, ids):
    require(page.get("number") == 0 and page.get("size") == 50 and page.get("totalPages") == 1
            and page.get("totalElements") == len(ids) and page.get("applied_systems") == ["m1-a"],
            "trace page scope or cardinality")
    rows = page.get("content")
    require(isinstance(rows, list) and len(rows) == len(ids) and all(
        r.get("systemKey", r.get("system_key")) == "m1-a" for r in rows)
        and sorted(r["traceId"] for r in rows) == sorted(ids), "trace content identity mismatch")
    return [r["traceId"] for r in rows]


def first_scrapes(wal, instance, start_ms, end_ms, earliest_point_ms):
    """Read the first two actual slots, never search for a later convenient pair."""
    target = {"job": "m1-committed", "instance": instance}
    labels = dict(target, metric_id="REL-016", system_key="m1-a", statistic="value", window="5m")
    def samples(name):
        required = target if name == "up" else labels
        refs = [ref for ref, tags in wal["series"].items() if tags == dict(required, __name__=name)]
        require(len(refs) == 1, "missing or ambiguous WAL series " + name)
        return [dict(s, labels=wal["series"][refs[0]]) for s in wal["samples"] if str(s["ref"]) == refs[0]]

    raw, rule, up = samples(RAW), samples(RULE), samples("up")
    verdict = chk.check_prometheus_first_scrape(raw, rule, 20, labels, window_bounds_ms=(start_ms, end_ms))
    for stream in (raw, rule):
        require(all(s["value"] == 20 for s in stream), "non-exact WAL value")
        times = [s["timeMs"] for s in stream]
        require(all(14000 <= b - a <= 16000 for a, b in zip(times, times[1:])), "nonconsecutive WAL slots")
    require([s["timeMs"] for s in up[:2]] == [s["timeMs"] for s in raw[:2]]
            and all(s["value"] == 1 for s in up[:2]), "missed initial target scrape")
    require(earliest_point_ms > raw[1]["timeMs"] - 300000, "outside rolling trend window")
    pairs = []
    for i, point in enumerate(raw[:2]):
        t = point["timeMs"]
        stop = raw[i + 1]["timeMs"] if i + 1 < len(raw) else t + 16000
        matching = [s["timeMs"] for s in rule if t < s["timeMs"] < stop]
        require(len(matching) == 1, "missing corresponding WAL rule")
        pairs.append([t, matching[0]])
    return {**verdict, "pairsMs": pairs, "files": wal["files"], "raw": raw, "rule": rule, "up": up}
