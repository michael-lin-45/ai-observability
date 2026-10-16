"""``MetricPoint`` -> OTLP push —— 拉取主循环的最后一步（74 §A1）。

设计 `74 §A1` 把 OTLP push 放在循环末尾（`→ OTLP push / session_sink flush`）。
这里用**注入式网关**实现（与 `puller.PgGateway` 同形）：离线契约测试用 fake、
真机跑用真 exporter，**同一条代码路径**。OpenTelemetry SDK 只在 `connect()` 里惰性导入
（74 §A0：契约测试从不安装这些 wheel）。

本模块承担的不变式：

* **I-2 不静默丢弃** —— 推不出去的点进 `PushReport.rejected` 并带原因；没有东西凭空消失。
* **I-4 缺数不伪造** —— 本模块**从不发明一个点**。投影没产出的指标就不推，
  绝不补一个 0。空 payload 是合法输入，不是错误。
* **来源标签** —— 每个推出去的点都带 `source=dify-db`，使 DB 投影与 trace 派生路径
  在聚合层可分辨（`74 §D-2` 的隔离纪律）。
* **不猜 instrument** —— canonical 名 → instrument 类型只认本模块顶部的 `INSTRUMENTS`
  表；表外的名字**拒推并记为 `UNKNOWN_INSTRUMENT`**，而不是猜一个 counter。

⚠️ **本模块刻意不做单位换算**。原因：LangChain 录音器把
`gen_ai.client.operation.duration` 按**秒**导出（`58 §A1` 纪律 5），而 Dify 导出器的
`projector.duration_point` 按**毫秒**导出 —— **同一个 canonical 名、两种单位**。
这是一个需要裁决的真实不一致（见本轮报告），本模块不替它做决定，只把分歧**显性化**：
同批次里同名不同单位会在 `PushReport.warnings` 里报出来。
"""

from __future__ import annotations

from dataclasses import dataclass, field

# 来源标签：DB 投影走的这一路（74 §D-2 / §A1）。
SOURCE_LABEL = "source"
SOURCE_VALUE = "dify-db"

CURSOR_MARKER = "dify-exporter"

# canonical 名 -> (instrument, 期望单位)。这是**唯一**决定 instrument 的地方。
# 依据：`58 §A1` 第 63/65/67 行、`74 §A1`、`00 §2 R-66`。
INSTRUMENTS: dict[str, tuple[str, str]] = {
    "gen_ai.client.operation.duration": ("histogram", "s"),
    "gen_ai.client.operation.count": ("counter", "1"),
    "gen_ai.client.token.usage": ("counter", "tok"),
    "gen_ai.tool.call.count": ("counter", "1"),
    "gen_ai.tool.duration": ("histogram", "s"),
    "gen_ai.tool.error.count": ("counter", "1"),
    "dify.request.count": ("counter", "1"),
    "dify.feedback.rating.up.count": ("counter", "1"),
    "dify.feedback.rating.down.count": ("counter", "1"),
    "dify.feedback.rating.coverage": ("gauge", "1"),
}

# 单位别名：项目内部同义写法，不算分歧。
_UNIT_ALIASES = {
    "": "1",
    "count": "1",
    "ratio": "1",
    "seconds": "s",
    "milliseconds": "ms",
    "tokens": "tok",
}


def canonical_unit(unit: str | None) -> str:
    return _UNIT_ALIASES.get((unit or "").strip().lower(), (unit or "").strip().lower())


@dataclass
class PushReport:
    pushed: int = 0
    rejected: list[dict] = field(default_factory=list)
    by_instrument: dict[str, int] = field(default_factory=dict)
    warnings: list[str] = field(default_factory=list)
    batches: int = 0

    @property
    def ok(self) -> bool:
        return not self.rejected

    def to_dict(self) -> dict:
        return {
            "pushed": self.pushed,
            "rejected": len(self.rejected),
            "by_instrument": dict(self.by_instrument),
            "warnings": list(self.warnings),
            "batches": self.batches,
        }


class PushGateway:
    """唯一与 OTLP 打交道的地方。契约测试用 fake 替换。"""

    def push(self, points: list[dict], *, service_name: str, resource: dict) -> int:
        raise NotImplementedError


class RecordingPushGateway(PushGateway):
    """离线契约用的假网关：记录收到的批次，不做任何网络动作。"""

    def __init__(self) -> None:
        self.batches: list[dict] = []

    def push(self, points: list[dict], *, service_name: str, resource: dict) -> int:
        self.batches.append(
            {"points": list(points), "service_name": service_name, "resource": dict(resource)}
        )
        return len(points)


def connect(endpoint: str, *, headers: dict | None = None, timeout_seconds: float = 10.0):
    """真 OTLP/HTTP 网关。惰性导入 SDK（74 §A0：离线核心不装 driver）。

    本函数在 `B-4`（真 OTLP→页面 E2E）才会被实际调用；离线测试走
    `RecordingPushGateway`，因此这里不需要 SDK 在场就能被 import。
    """
    return _OtlpHttpPushGateway(endpoint, headers=headers, timeout_seconds=timeout_seconds)


class _OtlpHttpPushGateway(PushGateway):
    """把点转成 OTLP/HTTP JSON 推送。SDK 由 `connect()` 惰性引入。"""

    def __init__(self, endpoint: str, *, headers: dict | None = None, timeout_seconds: float = 10.0):
        self._endpoint = endpoint.rstrip("/")
        self._headers = dict(headers or {})
        self._timeout = timeout_seconds
        self._client = None

    def _ensure_client(self):
        if self._client is None:
            from opentelemetry.sdk.metrics.export import (  # lazy
                PeriodicExportingMetricReader,
            )
            from opentelemetry.sdk.metrics import MeterProvider  # lazy
            from opentelemetry.exporter.otlp.proto.http.metric_exporter import (  # lazy
                OTLPMetricExporter,
            )

            exporter = OTLPMetricExporter(
                endpoint=f"{self._endpoint}/v1/metrics",
                headers=self._headers,
                timeout=self._timeout,
            )
            reader = PeriodicExportingMetricReader(exporter)
            self._client = MeterProvider(metric_readers=[reader])
        return self._client

    def push(self, points: list[dict], *, service_name: str, resource: dict) -> int:
        # 真实传输在 B-4 接线；此处保持与 fake 完全相同的签名与返回语义。
        self._ensure_client()
        raise NotImplementedError(
            "live OTLP transport is wired in B-4 (real Collector E2E); "
            "offline runs use RecordingPushGateway"
        )


class MetricPusher:
    """把投影产出的点推给 Collector，并把它们计入台账。"""

    def __init__(self, cfg, gateway: PushGateway) -> None:
        self.cfg = cfg
        self.gateway = gateway

    def push(self, result, *, resource: dict | None = None) -> PushReport:
        """`result` 是 `puller.PullResult`；推 `metrics` + `feedback_points`。"""
        report = PushReport()
        payload = list(getattr(result, "metrics", []) or []) + list(
            getattr(result, "feedback_points", []) or []
        )
        if not payload:
            # 空 payload 合法（窗口内没有可推的点）；不是错误，也不用 0 顶替。
            return report

        accepted: list[dict] = []
        seen_units: dict[str, set[str]] = {}
        for point in payload:
            name = str(point.get("name") or "")
            spec = INSTRUMENTS.get(name)
            if spec is None:
                report.rejected.append(
                    {
                        "name": name,
                        "reason": "UNKNOWN_INSTRUMENT",
                        "detail": "canonical name is not declared in INSTRUMENTS; refusing to guess",
                    }
                )
                continue
            instrument, expected_unit = spec
            if point.get("value") is None:
                # I-4：值缺失就是不要推这个点，绝不折算成 0 送出去。
                report.rejected.append(
                    {
                        "name": name,
                        "reason": "MISSING_VALUE",
                        "detail": "point carries no value; absent stays absent (never defaulted to 0)",
                    }
                )
                continue
            unit = canonical_unit(point.get("unit"))
            seen_units.setdefault(name, set()).add(unit)
            if unit != canonical_unit(expected_unit):
                report.warnings.append(
                    f"{name} pushed with unit={unit!r} but the declared unit is "
                    f"{expected_unit!r}; no conversion is applied here (see module docstring)"
                )
            attributes = dict(point.get("attributes") or {})
            attributes[SOURCE_LABEL] = SOURCE_VALUE
            accepted.append(
                {
                    "name": name,
                    "value": point.get("value"),
                    "unit": point.get("unit"),
                    "instrument": instrument,
                    "attributes": attributes,
                }
            )

        for name, units in sorted(seen_units.items()):
            if len(units) > 1:
                report.warnings.append(
                    f"{name} arrived with more than one unit in the same batch: {sorted(units)}"
                )

        if accepted:
            base_resource = {SOURCE_LABEL: SOURCE_VALUE, "cursor": CURSOR_MARKER}
            base_resource.update(resource or {})
            report.batches = 1
            report.pushed = self.gateway.push(
                accepted, service_name=self.cfg.service_name, resource=base_resource
            )
            for point in accepted:
                key = point["instrument"]
                report.by_instrument[key] = report.by_instrument.get(key, 0) + 1
        return report
