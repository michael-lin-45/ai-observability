"""``created_at`` incremental cursor with a lookback window.

``workflow_node_executions`` rows can be archived, so a pure
``created_at > watermark`` walk can miss late-committed rows. The window re-reads
the last ``lookback`` seconds each pass; duplicates are absorbed downstream by
the fingerprint idempotency rule (invariant I-6), never by advancing backwards.

The cursor only moves forward. A backwards ``max_created_at`` (clock skew, an
archived batch replay, a query bug) is ignored and recorded, not applied.
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timedelta, timezone


class BadCursor(RuntimeError):
    pass


def parse_instant(text: str) -> datetime:
    """Strict ISO-8601 parser: must carry a timezone, normalised to UTC."""
    if not isinstance(text, str) or not text.strip():
        raise BadCursor(f"cursor value is not a timestamp: {text!r}")
    cleaned = text.strip().replace("Z", "+00:00")
    try:
        moment = datetime.fromisoformat(cleaned)
    except ValueError as exc:  # noqa: PERF203
        raise BadCursor(f"cursor value is not ISO-8601: {text!r}") from exc
    if moment.tzinfo is None:
        raise BadCursor(f"cursor value has no timezone: {text!r}")
    return moment.astimezone(timezone.utc)


def iso(moment: datetime) -> str:
    return moment.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%fZ")


@dataclass
class Window:
    start: datetime
    end: datetime

    @property
    def start_iso(self) -> str:
        return iso(self.start)

    @property
    def end_iso(self) -> str:
        return iso(self.end)

    def contains(self, moment: datetime) -> bool:
        return self.start <= moment <= self.end


class IncrementalCursor:
    def __init__(
        self,
        *,
        watermark: str | None = None,
        lookback_seconds: int = 1800,
    ) -> None:
        if lookback_seconds < 0:
            raise BadCursor("lookback_seconds must be >= 0")
        self.lookback_seconds = lookback_seconds
        self.watermark = parse_instant(watermark) if watermark else None
        self.notes: list[str] = []

    def window(self, now: datetime) -> Window:
        end = now.astimezone(timezone.utc)
        base = self.watermark or end
        start = base - timedelta(seconds=self.lookback_seconds)
        return Window(start=start, end=end)

    def advance(self, max_created_at: datetime) -> bool:
        """Move the watermark forward. Returns True iff it actually moved."""
        candidate = max_created_at.astimezone(timezone.utc)
        if self.watermark is not None and candidate <= self.watermark:
            self.notes.append(
                "non-advancing max_created_at ignored "
                f"({iso(candidate)} <= {iso(self.watermark)})"
            )
            return False
        self.watermark = candidate
        return True

    def to_state(self) -> dict:
        return {
            "cursor_version": 1,
            "watermark": iso(self.watermark) if self.watermark else None,
            "lookback_seconds": self.lookback_seconds,
        }

    @classmethod
    def from_state(cls, state: dict) -> "IncrementalCursor":
        if not isinstance(state, dict):
            raise BadCursor("cursor state must be a dict")
        if int(state.get("cursor_version", 0)) != 1:
            raise BadCursor(f"unsupported cursor version: {state.get('cursor_version')!r}")
        return cls(
            watermark=state.get("watermark"),
            lookback_seconds=int(state.get("lookback_seconds", 1800)),
        )
