"""Metrics this source cannot produce. Callers must not render 0."""

from __future__ import annotations

UNAVAILABLE = {
    "RUN-004": "NOT_IMPLEMENTED",
    "AGT-016": "NOT_IMPLEMENTED",
    "AGT-017": "NOT_IMPLEMENTED",
    "AGT-018": "NOT_IMPLEMENTED",
}


def present(metric_id: str, value):
    status = UNAVAILABLE.get(metric_id)
    if status:
        return {"metric_id": metric_id, "status": status, "value": None, "display": "-"}
    if value is None:
        return {"metric_id": metric_id, "status": "WAITING_SOURCE", "value": None, "display": "-"}
    return {"metric_id": metric_id, "status": "FRESH", "value": value, "display": str(value)}
