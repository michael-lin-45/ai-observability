"""Dify CE four-table read side. Raw messages, answers and node I/O never enter this path."""
from __future__ import annotations

from dataclasses import dataclass, field
from hashlib import sha256
from datetime import datetime, timezone
import json

from .puller import _sort_key, db_instant
from .reliable import Closed, Point, Scope, digest, number, require, uid

MESSAGES = "messages"
FEEDBACK = "message_feedbacks"
RUNS = "workflow_runs"
NODES = "workflow_node_executions"

# Physical identities from the D1 snapshot. No guessed fallback names for identities.
FIELDS = {
    MESSAGES: ("id", "app_id", "created_at", "status", "conversation_id", "workflow_run_id",
               "message_tokens", "answer_tokens"),
    FEEDBACK: ("id", "app_id", "created_at", "conversation_id", "message_id", "rating"),
    RUNS: ("id", "app_id", "created_at", "tenant_id", "workflow_id", "status", "version"),
    NODES: ("id", "app_id", "created_at", "tenant_id", "workflow_id", "workflow_run_id",
            "node_execution_id", "node_id", "node_type", "status"),
}
OPTIONAL = {
    MESSAGES: ("updated_at", "provider_response_latency"),
    FEEDBACK: ("updated_at",),
    RUNS: ("finished_at", "elapsed_time"),
    NODES: ("finished_at", "elapsed_time"),
}


@dataclass(frozen=True)
class Binding:
    """Server-owned acceptance, obtained by exact message lookup within the approved scope."""
    scope: Scope
    request_id: str
    conversation_id: str
    message_id: str
    workflow_run_id: str
    accepted_ns: int
    model: str
    version: int = 1
    measured_zero: tuple[str, ...] = ()
    call_id: str = ""
    attempt_id: str = ""
    usage_sha256: str = ""


@dataclass(frozen=True)
class UsageReceipt:
    """Trusted host only. Bind the original usage object before plugin fallback.

    The acceptance digest must come from an independent capture. A digest alone
    cannot authenticate the issuer. Never derive a receipt from the Dify row.
    Resolve one immutable original by (scope, message, version), never by a
    caller-selected attempt. Return None on temporary unavailability (retry
    the page), or an explicit missing origin for definitive lack of proof.
    """
    binding: Binding
    origin: str
    raw_usage: bytes = field(repr=False)


def _unique_fields(pairs):
    result = dict(pairs)
    if len(result) != len(pairs):
        raise ValueError("duplicate usage field")
    return result


def _invalid_constant(_):
    raise ValueError("non-finite usage")


def _measured(lookup, binding):
    try:
        if any(type(k) is not str or uid(k) != k for k in (binding.call_id, binding.attempt_id)):
            return {}
    except Closed:
        return {}
    try:
        receipt = lookup(binding.scope, binding.message_id, binding.version)
    except Exception:
        raise Closed("USAGE_LOOKUP") from None
    require(receipt is not None, "USAGE_UNAVAILABLE")
    if (type(receipt) is not UsageReceipt or receipt.origin != "pre_plugin"
            or type(receipt.binding) is not Binding or receipt.binding != binding
            or not number(receipt.binding.version) or not number(receipt.binding.accepted_ns)
            or not number(receipt.binding.scope.source_epoch)):
        return {}
    raw = receipt.raw_usage
    if (type(raw) is not bytes or not 0 < len(raw) <= 16384
            or sha256(raw).hexdigest() != binding.usage_sha256):
        return {}
    try:
        usage = json.loads(raw.decode("utf-8"), object_pairs_hook=_unique_fields,
                           parse_constant=_invalid_constant)
    except (ValueError, RecursionError):
        return {}
    if type(usage) is not dict or "input_tokens" in usage or "output_tokens" in usage:
        return {}
    return {direction: usage[key] for direction, key in
            (("input", "prompt_tokens"), ("output", "completion_tokens"))
            if number(usage.get(key), 0, 9999999)}


def schema(actual, table, trust_updated):
    require(table in FIELDS, "UNKNOWN_TABLE")
    dependencies = {table: FIELDS[table]}
    if table != RUNS:
        dependencies[RUNS] = FIELDS[RUNS]
    if table in (MESSAGES, FEEDBACK):
        dependencies[table] = (*FIELDS[table], "from_end_user_id", "from_source", "from_account_id")
    if table == FEEDBACK:
        dependencies[MESSAGES] = ("id", "app_id", "workflow_run_id", "conversation_id",
                                  "from_end_user_id", "from_account_id", "from_source", "status")
    for name, fields in dependencies.items():
        if not set(fields).issubset(actual.get(name, ())):
            raise Closed("MISSING_COLUMNS_" + name)
    degraded = tuple(name for name in OPTIONAL[table] if name not in actual[table])
    clock = "updated_at" if (trust_updated and "updated_at" in OPTIONAL[table]
                             and "updated_at" not in degraded) else "created_at"
    return clock, degraded


def read_page(conn, scope, table, clock, lower, upper, after, limit):
    """All interpolated identifiers come from the local allowlist. Values are bound."""
    require(table in FIELDS and clock in ("created_at", "updated_at"), "PAGE_FIELDS")
    where = ["s.app_id = %s"]
    params = [scope.app]
    source = f'public."{table}" s'
    child = table in (MESSAGES, FEEDBACK)
    # A nullable/missing parent must not turn into a successful empty window.
    # Return a null sentinel, never the unresolved row's values or identifiers.
    def project(expr, name):
        value = f"CASE WHEN r.id IS NOT NULL THEN {expr} END" if child else expr
        return f'{value} AS "{name}"'

    columns = [project(f's."{name}"', name) for name in FIELDS[table]]
    if table == FEEDBACK:
        source += (" LEFT JOIN public.messages m ON m.id=s.message_id AND m.app_id=s.app_id"
                   " AND m.conversation_id=s.conversation_id")
        columns.append(project(
            "CASE WHEN s.from_source='user' AND s.from_account_id IS NULL"
            " AND m.from_source='api' AND m.from_account_id IS NULL"
            " AND s.from_end_user_id=m.from_end_user_id AND m.status='normal'"
            " AND r.status='succeeded' THEN 1 ELSE 0 END", "subject_match"))
    if table == MESSAGES:
        columns.append(project("CASE WHEN s.from_source='api' AND s.from_account_id IS NULL"
                               " AND s.from_end_user_id IS NOT NULL THEN 1 ELSE 0 END", "end_user"))
    if table != RUNS:
        parent = "m" if table == FEEDBACK else "s"
        join = "LEFT JOIN" if child else "JOIN"
        source += (f" {join} public.workflow_runs r ON r.id={parent}.workflow_run_id"
                   " AND r.app_id=s.app_id")
        if table == NODES:
            where.extend(("s.tenant_id=r.tenant_id", "s.workflow_id=r.workflow_id"))
        columns.extend(("r.tenant_id AS bound_tenant", "r.workflow_id AS bound_workflow",
                        "r.version AS bound_version", "r.status AS run_status"))
        run = "r"
    else:
        run = "s"
    bound = f"{run}.tenant_id=%s AND {run}.workflow_id=%s AND {run}.version=%s"
    where.append(f"(r.id IS NULL OR ({bound}))" if child else bound)
    params.extend((scope.tenant, scope.release, scope.definition_version))
    time = 's."created_at"' if clock == "created_at" else 'COALESCE(s."updated_at",s."created_at")'
    if clock == "updated_at":
        columns.append(project('s."updated_at"', "source_version"))
    columns.append(project(time, "scan_time"))
    where.append(f"{time} >= %s AND {time} <= %s")
    params.extend((lower, upper))
    if after:
        where.append(f"({time}, s.id) > (%s, %s)")
        params.extend(after)
    sql = (f"SELECT {', '.join(columns)} FROM {source} WHERE {' AND '.join(where)} "
           f"ORDER BY {time}, s.id LIMIT %s")
    with conn.cursor() as cur:
        cur.execute(sql, (*params, limit))
        names = [desc[0] for desc in cur.description]
        rows = [dict(zip(names, values)) for values in cur.fetchall()]
        require(not child or all(row.get("id") is not None for row in rows), "PARENT_UNVERIFIED")
        return rows


def _messages(delivery, db, row, lookup, directions):
    require(row.get("status") == "normal" and row.get("run_status") == "succeeded",
            "TERMINAL_UNVERIFIED")
    require(row.get("end_user") == 1, "END_USER_UNVERIFIED")
    mid = uid(row["id"])
    try:
        binding = lookup(delivery.scope, mid)
    except Exception:
        raise Closed("ACCEPTANCE_LOOKUP") from None
    require(type(binding) is Binding and binding.scope == delivery.scope
            and uid(binding.message_id) == mid
            and uid(binding.conversation_id) == uid(row.get("conversation_id"))
            and uid(binding.workflow_run_id) == uid(row.get("workflow_run_id"))
            and number(binding.accepted_ns, 2), "ACCEPTANCE_BINDING")
    require(type(binding.measured_zero) is tuple and all(
        d in ("input", "output") for d in binding.measured_zero), "ZERO_EVIDENCE")
    measured = _measured(delivery._usage_lookup, binding)
    added = 0
    for direction in directions:
        value = row.get("message_tokens" if direction == "input" else "answer_tokens")
        if type(value) is not int or measured.get(direction) != value:
            value = None
        added += delivery._append(db, Point(
            mid, binding.request_id, direction, value, binding.model,
            binding.accepted_ns - 1, binding.accepted_ns, binding.version))
    return added


def _bound(moment):
    require(isinstance(moment, datetime) and moment.tzinfo is not None, "UTC_REQUIRED")
    return db_instant(moment.astimezone(timezone.utc))


def _identity(scope, table, row, lower, upper, after):
    moment = _sort_key(row.get("scan_time"))
    require(moment is not None, "MISSING_CLOCK")
    at, key = db_instant(moment), uid(row.get("id"))
    require(lower <= at <= upper and (not after or (at, key) > after), "PAGE_ORDER")
    tenant, release = (("tenant_id", "workflow_id") if table == RUNS
                       else ("bound_tenant", "bound_workflow"))
    require(str(row.get("app_id")) == scope.app and str(row.get(tenant)) == scope.tenant
            and str(row.get(release)) == scope.release
            and row.get("version" if table == RUNS else "bound_version")
            == scope.definition_version, "ROW_SCOPE")
    return at, key


def scan(delivery, gateway, table, start, end, *, page_size=500, lane="live", lookup=None,
         directions=("input", "output"), trust_updated=False):
    """Scan one page. Repeat to an empty page; restart resumes the original fixed window.

    Explicit history windows have a different position but share the same event identity.
    A completed window may be replayed to detect late inserts. Without trusted update times
    the caller must also rescan retained history and compare the 16 ordered shard digests.
    """
    require(lane in ("live", "history") and number(page_size, 1, 10000), "SCAN_POLICY")
    if table == MESSAGES:
        require(delivery._usage_lookup is not None, "USAGE_LOOKUP")
        require(callable(lookup) and directions in (("input",), ("output",), ("input", "output")),
                "MESSAGE_POLICY")
    lower, upper = _bound(start), _bound(end)
    require(lower <= upper, "WINDOW_ORDER")
    with delivery._transaction() as db:
        clock, degraded = schema(gateway.column_map(FIELDS), table, trust_updated)
        prior = db.execute("SELECT * FROM cursor WHERE source=? AND lane=?", (table, lane)).fetchone()
        after = None
        shards = [""] * 16
        policy = list(directions) if table == MESSAGES else []
        if prior:
            summary = json.loads(prior["summary"])
            require(type(summary) is dict and summary.get("directions") == policy, "DIRECTION_CHANGED")
        if prior and not prior["done"]:
            require(prior["clock"] == clock, "CLOCK_CHANGED")
            lower, upper = prior["lower_bound"], prior["upper_bound"]
            after = (prior["at"], prior["row_id"])
            shards = summary["shards"]
        elif prior and lane == "live":
            require(lower <= prior["upper_bound"] <= upper, "LIVE_WINDOW_GAP")
        limit = page_size
        if table == MESSAGES:
            require(not db.execute("SELECT 1 FROM queue WHERE state='VERIFY' LIMIT 1").fetchone(),
                    "RECONCILE_FIRST")
            limit = min(limit, delivery._room(db) // len(directions))
        result = dict(done=False, full=limit == 0, rows=0, added=0, degraded=degraded, clock=clock,
                      lower=lower, upper=upper, rescan_required=clock == "created_at")
        if not limit:
            return result
        delivery._grant()
        rows = gateway.read_page(delivery.scope, table, clock, lower, upper, after, limit)
        require(len(rows) <= limit, "PAGE_OVERFLOW")
        for row in rows:
            at, key = _identity(delivery.scope, table, row, lower, upper, after)
            if table == MESSAGES:
                result["added"] += _messages(delivery, db, row, lookup, directions)
            if table == NODES:
                require(row.get("node_execution_id") and row.get("status"), "NODE_IDENTITY")
            if table == RUNS:
                require(row.get("status"), "RUN_STATUS")
            if table == FEEDBACK:
                require(row.get("rating") in ("like", "dislike"), "FEEDBACK_RATING")
                if row.get("subject_match") == 1:
                    result.setdefault("feedback", []).append(dict(
                        id=key, message_id=uid(row.get("message_id")),
                        conversation_id=uid(row.get("conversation_id")), rating=row["rating"], at=at))
            shard = int(digest(key)[0], 16)
            shards[shard] = digest([shards[shard], at, [str(row.get(c)) for c in FIELDS[table]]])
            after = (at, key)
        result.update(rows=len(rows), done=not rows)
        if not rows:
            result["shards"] = shards
        db.execute("INSERT OR REPLACE INTO cursor VALUES (?,?,?,?,?,?,?,?,?)",
                   (table, lane, clock, lower, upper, *(after or (None, None)),
                    not rows, json.dumps(dict(directions=policy, shards=shards))))
        return result
