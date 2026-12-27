"""Private APP-TC-035 comparison. A matching snapshot is never a closed business window."""

from .puller import _sort_key, db_instant
from .reliable import Closed, require, uid

# Drive the second read from presented messages, not from a feedback time cursor.
# Keep an explicit row for a verified answer without a vote. Never return an actor.
_BY_ANSWER = """
SELECT m.id, m.conversation_id, f.id, f.updated_at, f.rating,
       CASE WHEN f.id IS NULL OR (f.from_end_user_id=m.from_end_user_id
                 AND f.conversation_id=m.conversation_id AND f.from_account_id IS NULL)
            THEN 1 ELSE 0 END
FROM public.messages m
JOIN public.workflow_runs r ON r.id=m.workflow_run_id AND r.app_id=m.app_id
LEFT JOIN public.message_feedbacks f ON f.message_id=m.id AND f.app_id=m.app_id
                                    AND f.from_source='user'
WHERE m.app_id=%s AND r.tenant_id=%s AND r.workflow_id=%s AND r.version=%s
  AND m.from_end_user_id IS NOT NULL AND m.from_account_id IS NULL AND m.from_source='api'
  AND m.status='normal' AND r.status='succeeded' AND r.finished_at IS NOT NULL
  AND m.id IN ({keys})
ORDER BY m.id, f.id LIMIT %s
"""


def _by_answer(delivery, gateway, host, visible):
    scope = delivery.scope
    messages = sorted(visible)
    votes = {}
    for start in range(0, len(messages), 250):
        host._grant()
        delivery._grant()
        gateway._verify_reader()
        batch = messages[start:start + 250]
        sql = _BY_ANSWER.format(keys=",".join(["%s"] * len(batch)))
        params = (scope.app, scope.tenant, scope.release, scope.definition_version,
                  *batch, len(batch) + 1)
        try:
            with gateway._conn.cursor() as cursor:
                cursor.execute(sql, params)
                rows = cursor.fetchall()
        except Exception:
            raise Closed("FEEDBACK_REVIEW_READ") from None
        # A missing parent, truncated answer list or two current votes is ambiguous.
        require(isinstance(rows, list) and len(rows) == len(batch), "FEEDBACK_REVIEW_SET")
        for expected, (mid, conv, key, updated, rating, owned) in zip(batch, rows):
            require(uid(mid) == expected and uid(conv) == visible[expected] and owned == 1,
                    "FEEDBACK_REVIEW_OWNER")
            if key is None:
                require(updated is None and rating is None, "FEEDBACK_REVIEW_ROW")
                continue
            key, version = uid(key), _sort_key(updated)
            require(key not in votes and version is not None and rating in ("like", "dislike"),
                    "FEEDBACK_REVIEW_ROW")
            votes[key] = (expected, visible[expected], db_instant(version), rating)
    return votes


def _audit_feedback(delivery, gateway, host, start, end, *, page_size=500):
    """Compare the authorized journal's full cohort with a bounded raw feedback scan.

    Use a dedicated idle PgGateway connection. No review certificate, watermark,
    event, revision or metric may be inferred from this diagnostic.
    """
    scope = delivery.scope
    scope.validate()
    require(host.domain == (scope.tenant, scope.system, scope.app, scope.release,
                            scope.definition_version), "FEEDBACK_DOMAIN")
    delivery._grant()
    visible = host.visible()
    if not visible:
        return dict(status="WAITING_SOURCE", comparison="NO_PRESENTATION")
    visible = {uid(m): uid(c) for m, c in visible.items()}
    conn = gateway._conn
    require(conn.autocommit is True and conn.info.transaction_status.name == "IDLE",
            "FEEDBACK_REVIEW_CONNECTION")
    with conn.transaction(force_rollback=True):
        conn.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ, READ ONLY")
        gateway._verify_reader()
        host._grant()
        # None is intentional. The raw reader must never compute coverage here.
        raw = delivery.feedback_snapshot(gateway, start, end, expected_versions=None,
                                         trust_updated=True, page_size=page_size)
        require(raw["status"] == "WAITING_SOURCE" and "coverage" not in raw,
                "FEEDBACK_REVIEW_RESULT")
        with delivery._transaction():
            independent = _by_answer(delivery, gateway, host, visible)
        scanned = {}
        for row in raw["details"]:
            if row["message_id"] not in visible:
                continue
            require(row["version"] is not None and row["id"] not in scanned,
                    "FEEDBACK_REVIEW_VERSION")
            scanned[row["id"]] = (row["message_id"], row["conversation_id"],
                                  row["version"], row["rating"])
    require(host.visible() == visible, "FEEDBACK_REVIEW_CHANGED")
    delivery._grant()
    return dict(status="WAITING_SOURCE",
                comparison="MATCH" if independent == scanned else "MISMATCH")
