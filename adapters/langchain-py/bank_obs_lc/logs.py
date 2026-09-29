"""Application log records. Bodies are masked before they leave the process.

LC-Q3 (OTLP logs versus exception-derived fallback) is not an approved product choice.
Both shapes exist so a later decision can pick one without inventing a third path.
"""

from __future__ import annotations

import re

PHONE = re.compile(r"(?<!\d)(1[3-9]\d)\d{4}(\d{4})(?!\d)")
NATIONAL_ID = re.compile(r"(?<![0-9Xx])(\d{3})\d{11}(\d{3}[\dXx])(?![0-9Xx])")
BANK_CARD = re.compile(r"(?<!\d)([3-6]\d{3})\d{7,10}(\d{4})(?!\d)")
SECRET = re.compile(r"(?i)\b(?:sk|ak)-[A-Za-z0-9_\-]{8,}\b")

LEVELS = {
    "DEBUG": "DEBUG",
    "INFO": "INFO",
    "WARN": "WARN",
    "WARNING": "WARN",
    "ERROR": "ERROR",
    "CRITICAL": "ERROR",
    "FATAL": "ERROR",
}


def mask_text(raw: str | None) -> str | None:
    if raw is None or raw == "":
        return raw
    current = SECRET.sub("[REDACTED_KEY]", raw)
    current = NATIONAL_ID.sub(r"\1***********\2", current)
    current = PHONE.sub(r"\1****\2", current)
    current = BANK_CARD.sub(r"\1 **** **** \2", current)
    return current


def build_log(trace_id: str, span_id: str, body: str, severity: str = "INFO") -> dict:
    level = LEVELS.get(str(severity).upper())
    return {
        "trace_id": trace_id,
        "span_id": span_id,
        "body": mask_text(body),
        "severity": level or str(severity),
        "severity_unmapped": level is None,
        "derived": False,
    }


def derived_exception(trace_id: str, error_type: str) -> dict:
    return {
        "trace_id": trace_id,
        "span_id": None,
        "body": error_type,
        "severity": "ERROR",
        "severity_unmapped": False,
        "derived": True,
        "status": "WAITING_SOURCE",
    }
