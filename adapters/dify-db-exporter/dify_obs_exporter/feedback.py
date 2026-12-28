"""``message_feedbacks`` -> QLT feedback family (DFY-Q5, approved executable).

This is the one source in the whole project with a *real* user-feedback table, so
the QLT family finally has a truth source. Details stay out of scope this period
(the replay-page feedback badge is a later enhancement, DD-D4); only the three
aggregates are projected.

Ratings arrive as Dify's ``like`` / ``dislike`` strings. Anything else is counted
as an anomaly instead of being folded into up or down.
"""

from __future__ import annotations

from dataclasses import dataclass, field

UP_TOKENS = {"like", "up", "1", "true", "thumb_up"}
DOWN_TOKENS = {"dislike", "down", "-1", "false", "thumb_down"}

QLT_UP = "dify.feedback.rating.up.count"  # -> QLT-021
QLT_DOWN = "dify.feedback.rating.down.count"  # -> QLT-022
QLT_COVERAGE = "dify.feedback.rating.coverage"  # -> QLT-023


@dataclass
class FeedbackProjection:
    points: list[dict] = field(default_factory=list)
    up: int = 0
    down: int = 0
    rated: int = 0
    anomalies: list[dict] = field(default_factory=list)
    coverage_status: str = "OK"


def normalize_rating(raw) -> str | None:
    if raw is None:
        return None
    text = str(raw).strip().lower()
    if text in UP_TOKENS:
        return "up"
    if text in DOWN_TOKENS:
        return "down"
    return None


def project_feedback(
    rows: list[dict],
    *,
    rating_key: str = "rating",
    total_answers: int | None = None,
) -> FeedbackProjection:
    """Project feedback rows. Coverage is ``None`` (WAITING) when there is no denominator."""
    proj = FeedbackProjection()
    for index, row in enumerate(rows):
        verdict = normalize_rating(row.get(rating_key))
        if verdict == "up":
            proj.up += 1
        elif verdict == "down":
            proj.down += 1
        else:
            proj.anomalies.append({"row": index, "rating": row.get(rating_key)})
    proj.rated = proj.up + proj.down
    proj.points.append({"name": QLT_UP, "value": proj.up, "unit": "count", "attributes": {}})
    proj.points.append({"name": QLT_DOWN, "value": proj.down, "unit": "count", "attributes": {}})

    if total_answers is None or total_answers <= 0:
        # No denominator => coverage is not 0%, it is unknown. Do not fabricate.
        proj.coverage_status = "WAITING_SOURCE"
    else:
        proj.points.append(
            {
                "name": QLT_COVERAGE,
                "value": round(proj.rated / total_answers, 6),
                "unit": "ratio",
                "attributes": {"denominator": "answers_in_window"},
            }
        )
    return proj


def latest_feedback(rows, *, presented=None, expected_versions=None):
    """Local immutable-snapshot comparison only. Never sends feedback or invents a version.

    Both manifests must be independently obtained inside the authorized application.
    A rating without an exact trusted presentation contributes nothing.
    """
    from .reliable import require, uid
    from .source import _bound

    visible = {uid(message): uid(conversation) for message, conversation in (presented or {}).items()}
    seen, latest, owners = {}, {}, {}
    missing = False
    details = []
    for row in rows:
        key = uid(row["id"])
        message, conversation = uid(row["message_id"]), uid(row["conversation_id"])
        rating = row["rating"]
        require(rating in ("like", "dislike"), "FEEDBACK_RATING")
        version = _bound(row["version"]) if row.get("version") is not None else None
        identity = (message, conversation)
        require(owners.setdefault(key, identity) == identity, "FEEDBACK_PARENT_CONFLICT")
        record = (message, conversation, rating, row.get("subject_match") is True)
        if version is not None:
            if (key, version) in seen:
                require(seen[key, version] == record, "FEEDBACK_VERSION_CONFLICT")
                continue
            seen[key, version] = record
            latest[key] = max(latest.get(key, ""), version)
        else:
            missing = True
        details.append(dict(id=key, message_id=message, conversation_id=conversation,
                            rating=rating, version=version))
    result = dict(status="WAITING_SOURCE", details=details)
    if missing or not visible or expected_versions is None:
        return result
    expected = {uid(key): _bound(version) for key, version in expected_versions.items()}
    if expected != latest:
        return result
    votes = {}
    for key, version in latest.items():
        message, conversation, rating, matched = seen[key, version]
        if not matched or visible.get(message) != conversation:
            continue
        prior = votes.get(message)
        if prior and prior[0] == version:
            require(prior[1] == rating, "FEEDBACK_ORDER_CONFLICT")
        if not prior or prior[0] < version:
            votes[message] = (version, rating)
    up = sum(rating == "like" for _, rating in votes.values())
    return dict(result, status="OK", up=up, down=len(votes)-up, rated=len(votes),
                presented=len(visible), coverage=len(votes)/len(visible))


def feedback_snapshot(delivery, gateway, start, end, *, presented=None, expected_versions=None,
                      trust_updated=False, page_size=500):
    """Read the full authorized snapshot from the beginning, independent of live cursors."""
    from .puller import _sort_key
    from .reliable import number, require
    from .source import FEEDBACK, FIELDS, _bound, _identity, schema

    lower, upper = _bound(start), _bound(end)
    require(lower <= upper and number(page_size, 1, 10000), "SNAPSHOT_WINDOW")
    with delivery._transaction():
        clock, _ = schema(gateway.column_map(FIELDS), FEEDBACK, trust_updated)
        if clock != "updated_at":
            # Even an empty page needs a verified version clock for coverage.
            expected_versions = None
        after, rows = None, []
        while True:
            delivery._grant()
            page = gateway.read_page(delivery.scope, FEEDBACK, clock, lower, upper, after, page_size)
            require(isinstance(page, (list, tuple)), "SOURCE_READ_FAILED")
            require(len(page) <= page_size, "PAGE_OVERFLOW")
            if not page:
                break
            for row in page:
                after = _identity(delivery.scope, FEEDBACK, row, lower, upper, after)
                if row.get("subject_match") != 1:
                    continue
                version = _sort_key(row.get("source_version")) if clock == "updated_at" else None
                require(not version or _bound(version) == after[0], "FEEDBACK_CLOCK")
                rows.append(dict(id=after[1], message_id=row.get("message_id"),
                                 conversation_id=row.get("conversation_id"),
                                 rating=row.get("rating"), version=version, subject_match=True))
        return latest_feedback(rows, presented=presented, expected_versions=expected_versions)
