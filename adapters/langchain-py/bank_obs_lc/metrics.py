"""In-process metric recorder. Histograms stay in seconds. Missing usage is not a zero."""

from __future__ import annotations

MAX_QUERY_TAGS = 8
MAX_TAG_VALUE_LENGTH = 128

TOKEN_ATTR = {
    "input_tokens": "input",
    "output_tokens": "output",
    "input_token_details": None,
}


class Recorder:
    def __init__(self, enabled: bool = True) -> None:
        self.enabled = enabled
        self.points: list[dict] = []
        self.skipped: list[dict] = []
        self.warnings: list[str] = []

    def record_operation(self, *, provider=None, model=None, error_type=None) -> None:
        if not self.enabled:
            return
        self._add(
            "gen_ai.client.operation.count",
            1,
            {"provider": provider, "model": model, "error.type": error_type},
        )

    def record_duration_seconds(self, seconds, *, provider=None, model=None) -> None:
        if not self.enabled or seconds is None:
            return
        self._add(
            "gen_ai.client.operation.duration",
            float(seconds),
            {"provider": provider, "model": model},
            unit="s",
        )

    def record_usage(self, usage, *, model=None) -> None:
        if not self.enabled:
            return
        if usage is None:
            self.skipped.append({"reason": "usage_missing"})
            return
        if not isinstance(usage, dict):
            self.skipped.append({"reason": "usage_missing"})
            return
        wrote = False
        for key, token_type in (("input_tokens", "input"), ("output_tokens", "output")):
            if key not in usage or usage[key] is None:
                continue
            wrote = True
            self._add(
                "gen_ai.client.token.usage",
                int(usage[key]),
                {"gen_ai.token.type": token_type, "model": model},
                unit="tok",
            )
        if not wrote:
            self.skipped.append({"reason": "usage_missing"})

    def record_tool(self, name: str, *, duration_seconds=None, error_type=None) -> None:
        if not self.enabled:
            return
        self._add("gen_ai.tool.call.count", 1, {"gen_ai.tool.name": name, "error.type": error_type})
        if duration_seconds is not None:
            self._add(
                "gen_ai.tool.duration",
                float(duration_seconds),
                {"gen_ai.tool.name": name},
                unit="s",
            )
        if error_type:
            self._add(
                "gen_ai.tool.error.count",
                1,
                {"gen_ai.tool.name": name, "error.type": error_type},
            )

    def record_cost(self, model: str, prices: dict | None) -> None:
        if not self.enabled:
            return
        table = prices or {}
        if model not in table:
            self.skipped.append({"metric": "cost", "status": "WAITING_EXTERNAL", "model": model})
            self.warnings.append(f"cost table missing {model}")
            return
        self._add("gen_ai.client.cost", float(table[model]), {"model": model})

    def _add(self, name: str, value, attributes: dict, unit: str | None = None) -> None:
        clean = {}
        for key, raw in attributes.items():
            if raw is None or raw == "":
                continue
            text = str(raw)
            if len(text) > MAX_TAG_VALUE_LENGTH:
                self.warnings.append(f"dropped tag {key}: value length")
                continue
            if len(clean) >= MAX_QUERY_TAGS:
                self.warnings.append(f"dropped tag {key}: cardinality")
                continue
            clean[key] = text
        point = {"name": name, "value": value, "attributes": clean}
        if unit:
            point["unit"] = unit
        self.points.append(point)

    def count(self, name: str) -> int:
        return sum(1 for point in self.points if point["name"] == name)

    def token_points(self) -> list[dict]:
        return [point for point in self.points if point["name"] == "gen_ai.client.token.usage"]
