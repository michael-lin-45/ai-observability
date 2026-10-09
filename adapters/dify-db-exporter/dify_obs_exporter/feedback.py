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
