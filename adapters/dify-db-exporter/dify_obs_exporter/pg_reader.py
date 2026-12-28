"""Private 007 PostgreSQL checks. No business table is scanned by the admission query."""
from __future__ import annotations

from datetime import datetime, timezone
from .reliable import Closed, number, require, uid

# The source account has database TEMP on the deployment. TEMP never
# authorizes writes to public tables. All relations below are schema-qualified.
GUARD = """
SELECT current_user = 'dify_insight_ro' AND session_user = current_user,
       current_setting('transaction_read_only') = 'on'
           AND current_setting('default_transaction_read_only') = 'on',
       current_setting('TimeZone') = 'UTC',
       current_setting('server_version_num')::int / 10000 = 15,
       NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles r WHERE r.rolname = current_user
                    AND (r.rolsuper OR r.rolcreaterole OR r.rolcreatedb OR r.rolbypassrls
                         OR r.rolreplication OR EXISTS
                         (SELECT 1 FROM pg_catalog.pg_auth_members a WHERE a.member = r.oid)))
           AND NOT has_schema_privilege('public', 'CREATE')
           AND NOT has_database_privilege(current_database(), 'CREATE'),
       NOT EXISTS (
           SELECT 1 FROM pg_catalog.pg_class c
           JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
           WHERE n.nspname = 'public' AND c.relkind IN ('r','p','v','m','f')
             AND (has_table_privilege(c.oid, 'INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
                  OR has_any_column_privilege(c.oid, 'INSERT,UPDATE,REFERENCES')
                  OR (has_any_column_privilege(c.oid, 'SELECT') AND
                      (c.relkind <> 'r' OR c.relrowsecurity OR c.relname NOT IN
                       ('messages','message_feedbacks','workflow_runs','workflow_node_executions')))))
"""
CHECKS = ("READER_IDENTITY", "READER_WRITABLE", "READER_TIMEZONE", "READER_VERSION",
          "READER_ELEVATED", "READER_SCOPE")


def check_reader(conn):
    try:
        with conn.cursor() as cur:
            cur.execute(GUARD)
            flags = cur.fetchone()
    except Exception:
        raise Closed("READER_UNAVAILABLE") from None
    require(isinstance(flags, (tuple, list)) and len(flags) == len(CHECKS), "READER_METADATA")
    for allowed, reason in zip(flags, CHECKS):
        require(allowed is True, reason)


# The host must resolve a native EndUser UUID from its own authenticated mapping.
# Never accept an EndUser ID or a completion timestamp from a public request.
TERMINAL = """
SELECT m.id, m.conversation_id, r.id, r.finished_at
FROM public.messages m JOIN public.workflow_runs r ON r.id=m.workflow_run_id AND r.app_id=m.app_id
WHERE m.app_id=%s AND r.tenant_id=%s AND r.workflow_id=%s AND r.version=%s
  AND m.id=%s AND m.from_end_user_id=%s AND m.from_source='api' AND m.from_account_id IS NULL
  AND m.status='normal' AND r.status='succeeded' AND r.finished_at IS NOT NULL
LIMIT 2
"""
RATING = """
SELECT f.rating, f.updated_at, f.created_at
FROM public.message_feedbacks f
JOIN public.messages m ON m.id=f.message_id AND m.app_id=f.app_id AND m.conversation_id=f.conversation_id
JOIN public.workflow_runs r ON r.id=m.workflow_run_id AND r.app_id=m.app_id
WHERE m.app_id=%s AND r.tenant_id=%s AND r.workflow_id=%s AND r.version=%s
  AND f.id=%s AND m.id=%s AND m.conversation_id=%s AND f.from_end_user_id=%s
  AND f.from_end_user_id=m.from_end_user_id AND f.from_source='user' AND f.from_account_id IS NULL
  AND m.from_source='api' AND m.from_account_id IS NULL
  AND m.status='normal' AND r.status='succeeded' AND r.finished_at IS NOT NULL
LIMIT 2
"""


def _one(gateway, scope, sql, *args):
    scope.validate()
    params = (uid(scope.app), uid(scope.tenant), uid(scope.release), scope.definition_version, *args)
    gateway._verify_reader()
    try:
        with gateway._conn.cursor() as cur:
            cur.execute(sql, params)
            rows = cur.fetchall()
    except Exception:
        raise Closed("SOURCE_READ_FAILED") from None
    require(len(rows) == 1, "SOURCE_UNVERIFIED")
    return rows[0]


def _micros(value):
    from .puller import _sort_key
    moment = _sort_key(value)
    require(moment is not None, "SOURCE_CLOCK")
    delta = moment - datetime(1970, 1, 1, tzinfo=timezone.utc)
    return (delta.days * 86400 + delta.seconds) * 1_000_000 + delta.microseconds


def terminal(gateway, scope, message_id, end_user_id, completed_us):
    """Confirm the exact successful run. The supplied completion is a trusted host fact."""
    row = _one(gateway, scope, TERMINAL, uid(message_id), uid(end_user_id))
    require(uid(row[0]) == uid(message_id) and number(completed_us)
            and 0 < _micros(row[3]) <= completed_us, "UNVERIFIED_COMPLETION")
    return dict(tenant_id=scope.tenant, system=scope.system, app_id=scope.app,
                workflow_id=scope.release, version=scope.definition_version, id=uid(row[0]),
                conversation_id=uid(row[1]), workflow_run_id=uid(row[2]), status="normal",
                run_status="succeeded", completed_us=completed_us)


def verify_feedback(gateway, scope, domain, row, *, resolve_end_user, trust_updated=False):
    """81A verifier. A missing timestamp guarantee or unproven actor is a hard stop."""
    require(domain == (scope.tenant, scope.system, scope.app, scope.release, scope.definition_version),
            "FEEDBACK_DOMAIN")
    require(trust_updated is True and type(row) is dict and number(row.get("version"))
            and number(row.get("occurred_us")), "FEEDBACK_CLOCK")
    actor = uid(row.get("actor_id"))
    try:
        end_user = uid(resolve_end_user(domain, actor))
    except Exception:
        raise Closed("END_USER_UNVERIFIED") from None
    rating, updated, created = _one(gateway, scope, RATING, uid(row.get("id")),
                                    uid(row.get("message_id")), uid(row.get("conversation_id")), end_user)
    return (rating in ("like", "dislike") and row.get("rating") == rating
            and 0 < _micros(created) <= _micros(updated) == row["version"] == row["occurred_us"])
