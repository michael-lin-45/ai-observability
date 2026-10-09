"""Class-four (档④) value-level masking for the DB puller path.

Dify CE has no in-process content redaction (``ENTERPRISE_INCLUDE_CONTENT`` is an
EE gate), so the DB rows arrive with full bodies. The masking duty is split in
two paths that must share the same rule constants (73 §1, DFY-Q5):

* Collector OTel path  -> otelcol ``transform`` processor (RE2 ``\\b`` only).
* DB puller path (here) -> this module, applied at the exporter exit.

Same patterns as ``bank_obs_lc/logs.py`` and the Java ``IngestMaskingPolicy``.
Bodies are kept verbatim except for the four sensitive value classes.
"""

from __future__ import annotations

import re

PHONE = re.compile(r"(?<!\d)(1[3-9]\d)\d{4}(\d{4})(?!\d)")
NATIONAL_ID = re.compile(r"(?<![0-9Xx])(\d{3})\d{11}(\d{3}[\dXx])(?![0-9Xx])")
BANK_CARD = re.compile(r"(?<!\d)([3-6]\d{3})\d{7,10}(\d{4})(?!\d)")
SECRET = re.compile(r"(?i)\b(?:sk|ak)-[A-Za-z0-9_\-]{8,}\b")

# Rule names shared with the profile's ``redaction.mask_value_patterns`` and the
# Collector transform. The profile block is a declaration, not an execution point
# (see 00 R-59); this module is the execution point on the DB path.
MASK_VALUE_PATTERNS = ("phone", "national_id", "bank_card", "secret")

# Keys whose values are governed as body/IO content on the Dify side (73 §1).
GOVERNED_IO_KEYS = ("input.value", "output.value", "ai.io.prompt", "ai.io.response")


def mask_text(raw: str | None) -> str | None:
    if raw is None or raw == "":
        return raw
    current = SECRET.sub("[REDACTED_KEY]", raw)
    current = NATIONAL_ID.sub(r"\1***********\2", current)
    current = PHONE.sub(r"\1****\2", current)
    current = BANK_CARD.sub(r"\1 **** **** \2", current)
    return current


class BodyMasker:
    """Exit gate for every body that leaves the exporter.

    Disabling the masker is allowed for debugging but is never silent: it records
    a warning so the run cannot look clean while emitting unmasked bodies.
    """

    def __init__(self, enabled: bool = True) -> None:
        self.enabled = enabled
        self.warnings: list[str] = []
        self.masked_count = 0

    def apply(self, raw: str | None) -> str | None:
        if raw is None or raw == "":
            return raw
        if not self.enabled:
            self.warnings.append("masking disabled; body emitted unmasked")
            return raw
        self.masked_count += 1
        return mask_text(raw)

    def apply_io(self, payload: dict) -> dict:
        """Mask values under governed io keys, keep everything else verbatim."""
        out: dict = {}
        for key, value in payload.items():
            if key in GOVERNED_IO_KEYS and isinstance(value, str):
                out[key] = self.apply(value)
            else:
                out[key] = value
        return out

    def apply_message(self, row: dict, *, query_key: str, answer_key: str) -> dict:
        """Return a copy of a ``messages`` row with query/answer bodies masked."""
        out = dict(row)
        if query_key in out:
            out[query_key] = self.apply(out.get(query_key))
        if answer_key in out:
            out[answer_key] = self.apply(out.get(answer_key))
        return out
