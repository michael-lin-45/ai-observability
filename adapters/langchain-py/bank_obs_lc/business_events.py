"""Credit-mall events stay off the mobile-bank funnel ids."""

from __future__ import annotations

EVENTS = (
    "credit.points.balance.query",
    "credit.points.redeem.request",
    "credit.points.redeem.confirm",
    "credit.points.recommend",
    "credit.goods.compare",
    "credit.benefit.enter",
    "credit.hitl.interrupt",
    "credit.hitl.resume",
)

FORBIDDEN_IDS = frozenset({"BUS-012", "USG-001"})


def bind(event_name: str) -> dict:
    if event_name not in EVENTS:
        raise KeyError(event_name)
    return {"event": event_name, "metric_id": None, "ledger": "UNMAPPED"}


def forbidden(metric_id: str | None) -> bool:
    if not metric_id:
        return False
    if metric_id in FORBIDDEN_IDS:
        return True
    return metric_id.startswith("QLT-")
