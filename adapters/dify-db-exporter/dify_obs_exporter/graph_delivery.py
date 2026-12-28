"""IF17 single-run delivery for the authorized platform host. No background work."""
from __future__ import annotations

from datetime import datetime, timezone
from hashlib import sha256
import json
import re
from threading import Lock

from .graph_facts import Publication, Prior, RUN_TERMINAL_STATUSES, _sha, _unique
from .graph_reader import read_graph
from .loopback import CREDENTIAL, MAX_RESPONSE, Loopback
from .reliable import Closed, Scope, alias, number, require, uid

_LOOKUP = "/api/v1/graph-runs/lookup"
_TOPOLOGY = "/api/v1/graph-topologies"
_RUN = "/api/v1/graph-runs"
_REF = {"tenant", "system", "app", "release", "definition_version", "run_id", "graph_id", "snapshot_sha256"}
_FIELDS = {"systemKey", "graphId", "runId", "contentHash", "difyWorkflowVersion", "finishedAt",
           "totalSteps", "sourceStatus", "executions"}
_ROW = {"executionId", "nodeId", "predecessorNodeId", "index"}
_HEX = re.compile("[0-9a-f]{64}")


class _Unknown(Exception):
    """The server supplied no conclusive answer."""


def _encode(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"),
                      allow_nan=False).encode("utf8")


def _utc(value):
    if not (type(value) is str and re.fullmatch(
            r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,6}0{0,3})?(?:Z|[+-][0-9]{2}:[0-9]{2})",
            value)):
        raise _Unknown
    try:
        return datetime.fromisoformat(value).astimezone(timezone.utc).isoformat()
    except (ValueError, OverflowError):
        raise _Unknown from None


def _ledger(data, system, run_id):
    """Only an exact successful negative envelope authorizes the first-write path."""
    if type(data) is not dict or type(data.get("found")) is not bool:
        raise _Unknown
    if data["found"] is False and set(data) == {"found"}:
        return Prior.ABSENT
    run = data.get("run")
    if not (data["found"] and set(data) == {"found", "run"} and type(run) is dict and (set(run) == _FIELDS or set(run) == _FIELDS | {"difySource"})):
        raise _Unknown
    if not (run["systemKey"] == system and run["runId"] == run_id and alias(run["graphId"])
            and type(run["contentHash"]) is str and _HEX.fullmatch(run["contentHash"])
            and (run["sourceStatus"] is None or type(run["sourceStatus"]) is str
                 and run["sourceStatus"] in RUN_TERMINAL_STATUSES)
            and (run["totalSteps"] is None or number(run["totalSteps"], 0, 2**31 - 1))
            and (run["difyWorkflowVersion"] is None or type(run["difyWorkflowVersion"]) is str
                 and 0 < len(run["difyWorkflowVersion"]) <= 128)
            and type(run["executions"]) is list):
        raise _Unknown
    if "difySource" in run:
        source = run["difySource"]
        if not (type(source) is dict and set(source) == {"tenant", "app", "release"}
                and all(type(v) is str and re.fullmatch(
                    r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}", v) for v in source.values())):
            raise _Unknown
    seen = set()
    for e in run["executions"]:
        if not (type(e) is dict and set(e) == _ROW and alias(e["nodeId"]) and alias(e["executionId"])
                and e["executionId"] not in seen and number(e["index"], 0, 2**31 - 1)
                and (e["predecessorNodeId"] is None or alias(e["predecessorNodeId"]))):
            raise _Unknown
        seen.add(e["executionId"])
    if run["finishedAt"] is not None:
        run["finishedAt"] = _utc(run["finishedAt"])
    return run


def _merged(prior, incoming):
    if prior is Prior.ABSENT:
        return incoming
    require("difySource" not in prior or prior["difySource"] == incoming.get("difySource"),
            "GRAPH_SOURCE_CONFLICT")
    for k in _FIELDS - {"executions"}:
        require(prior[k] is None or prior[k] == incoming[k], "GRAPH_BINDING_CONFLICT")
    rows = {r["executionId"]: r for r in prior["executions"]}
    for row in incoming["executions"]:
        old = rows.get(row["executionId"])
        if old:
            require(all(old[k] == row[k] for k in ("nodeId", "index")), "GRAPH_REPLAY_CONFLICT")
            before, after = old["predecessorNodeId"], row["predecessorNodeId"]
            require(not before or not after or before == after, "GRAPH_REPLAY_CONFLICT")
            if before:
                continue
        rows[row["executionId"]] = row
    return dict(incoming, executions=list(rows.values()))


def _same(left, right):
    if left is Prior.ABSENT or right is Prior.ABSENT:
        return left is right
    def ordered(run):
        return dict(run, executions=sorted(run["executions"], key=lambda e: e["executionId"]))
    return ordered(left) == ordered(right)


class GraphDelivery:
    """One explicit call per run. The host owns the system's sole writer and grants."""

    def __init__(self, scope, gateway, source, *, port, credentials, enabled=False, bind_native_source=False):
        require(enabled is True, "GRAPH_DISABLED")
        require(type(scope) is Scope and number(port, 1024, 65535) and callable(credentials),
                "GRAPH_CONFIG")
        scope.validate()
        require(type(bind_native_source) is bool, "GRAPH_CONFIG")
        self._bind_native_source = bind_native_source
        self._scope, self._gateway, self._source = scope, gateway, source
        self._port, self._credentials = port, credentials
        self._active = Lock()

    def _authorize(self, scope, run, purpose):
        require(scope == self._scope and purpose in ("definition", "executions"), "GRAPH_SCOPE")
        try:
            allowed = self._source.authorize(run, purpose)
        except Exception:
            raise Closed("GRAPH_AUTH_UNAVAILABLE") from None
        require(allowed is True, "GRAPH_DENIED")
        return True

    def _resolve(self, run):
        scope = self._scope
        self._authorize(scope, run, "executions")
        self._authorize(scope, run, "definition")
        try:
            ref = self._source.resolve(run)
        except Exception:
            raise Closed("GRAPH_SOURCE_UNAVAILABLE") from None
        require(type(ref) is dict and set(ref) == _REF and all(type(v) is str for v in ref.values())
                and ref["run_id"] == run and alias(ref["graph_id"]) and _HEX.fullmatch(ref["snapshot_sha256"])
                and all(ref[k] == getattr(scope, k) for k in ("tenant", "system", "app", "release",
                                                              "definition_version")), "GRAPH_SOURCE_SCOPE")
        return Publication(scope, ref["graph_id"], ref["snapshot_sha256"])

    def _post(self, path, request, run, publication):
        raw = _encode(request)
        require(len(raw) <= MAX_RESPONSE, "GRAPH_REQUEST_LIMIT")
        try:
            token = self._credentials()
        except Exception:
            raise Closed("GRAPH_CREDENTIALS") from None
        require(type(token) is str and CREDENTIAL.fullmatch(token), "GRAPH_CREDENTIALS")
        require(self._resolve(run) == publication, "GRAPH_SOURCE_CHANGED")
        self._authorize(self._scope, run, "executions")
        self._authorize(self._scope, run, "definition")
        try:
            status, payload, _ = Loopback._request(self._port, "POST", path, {
                "Authorization": "Bearer " + token, "Content-Type": "application/json",
                "Accept": "application/json"}, raw)
        except (OSError, ValueError, OverflowError):
            raise _Unknown from None
        if status in (401, 403):
            raise Closed("GRAPH_PERMISSION")
        if status == 409:
            raise Closed("GRAPH_CONFLICT")
        if 300 <= status < 400:
            raise Closed("GRAPH_REDIRECT")
        if path != _LOOKUP and status in (400, 404, 405, 413, 415, 422):
            raise Closed("GRAPH_REQUEST_REJECTED")
        if status != 200 or not 0 < len(payload) <= MAX_RESPONSE:
            raise _Unknown
        try:
            result = json.loads(payload.decode("utf8"), object_pairs_hook=_unique)
        except (ValueError, Closed, RecursionError):
            raise _Unknown from None
        if type(result) is not dict:
            raise _Unknown
        return result

    def _lookup(self, run, pub):
        result = self._post(_LOOKUP, dict(systemKey=self._scope.system, runId=run), run, pub)
        return _ledger(result, self._scope.system, run)

    def deliver(self, run_id):
        require(self._active.acquire(blocking=False), "GRAPH_WRITER_BUSY")
        result = {"outcome": "UNKNOWN"}
        try:
            self._deliver(uid(run_id), result)
        except _Unknown:
            pass
        except Closed:
            raise
        except Exception:
            raise Closed("GRAPH_DELIVERY_FAILED") from None
        finally:
            self._active.release()
        return result

    def _deliver(self, run, result):
        scope = self._scope
        pub = self._resolve(run)
        facts = read_graph(self._gateway, scope, run, authorize=self._authorize,
                           publication=pub, enabled=True)
        top = facts.topology_request(scope, self._authorize)
        desired = dict(systemKey=scope.system, graphId=pub.graph_id, runId=run,
                       contentHash=_sha(top["definition"]), difyWorkflowVersion=scope.definition_version,
                       finishedAt=facts.finished_at, totalSteps=facts.total_steps, sourceStatus=facts.source_status,
                       executions=[e.wire() for e in facts.executions])
        if self._bind_native_source:
            desired["difySource"] = dict(tenant=uid(scope.tenant), app=uid(scope.app), release=uid(scope.release))
        prior = self._lookup(run, pub)
        expected = _merged(prior, desired)
        if self._bind_native_source:
            require(_same(expected, desired), "GRAPH_SOURCE_EXECUTION_SET_CONFLICT")
        if _same(prior, expected):
            result["outcome"] = "UNCHANGED"
            return
        require(len(_encode(dict(found=True, run=expected))) <= MAX_RESPONSE, "GRAPH_LEDGER_LIMIT")
        try:
            receipt = self._post(_TOPOLOGY, top, run, pub)
            if not (set(receipt) == {"revision", "contentHash", "created"} and number(receipt["revision"])
                    and type(receipt["created"]) is bool and receipt["contentHash"] == desired["contentHash"]):
                raise _Unknown
        except _Unknown:
            # A lookup cannot substitute for the missing synchronous topology receipt.
            self._lookup(run, pub)
            return
        result["topology"] = dict(receipt=receipt, requestSha256=sha256(_encode(top)).hexdigest(),
                                  systemKey=scope.system, graphId=pub.graph_id, runId=run,
                                  difyWorkflowVersion=scope.definition_version)
        current = self._lookup(run, pub)
        if not _same(prior, current):
            raise _Unknown
        # Only explicitly null legacy fields may be filled. Never infer absence from a failed read.
        previous = prior
        if prior is not Prior.ABSENT:
            previous = {k: desired[k] if v is None else v for k, v in prior.items()}
        body = facts.run_request(scope, self._authorize, top, receipt, previous=previous)
        body["sourceStatus"] = facts.source_status
        if "difySource" in desired:
            body["difySource"] = desired["difySource"]
        require(body == desired, "GRAPH_REQUEST_DRIFT")
        try:
            ack = self._post(_RUN, body, run, pub)
            if set(ack) != {"accepted"} or ack["accepted"] is not True:
                raise _Unknown
        except _Unknown:
            pass
        try:
            actual = self._lookup(run, pub)
        except Closed:
            # A refusal to read after the write cannot prove the write was rejected.
            return
        if _same(actual, expected):
            result["outcome"] = "COMMITTED"
