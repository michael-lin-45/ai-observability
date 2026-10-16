"""Tier-4 value masking before durable bodies leave the application.

These four rules mirror IngestMaskingPolicy and the Collector policy; the
SessionEvent outbox does not pass through the Collector. Keep normal business
text, email, timestamps and 19-digit order numbers; do not hash entire bodies.
"""
import re

PHONE = re.compile(r"(?<!\d)(1[3-9]\d)\d{4}(\d{4})(?!\d)")
NATIONAL_ID = re.compile(r"(?<![0-9Xx])(\d{3})\d{11}(\d{3}[\dXx])(?![0-9Xx])")
BANK_CARD = re.compile(r"(?<!\d)([3-6]\d{3})\d{7,10}(\d{4})(?!\d)")
SECRET = re.compile(r"(?i)(?<![A-Za-z0-9_])(?:sk|ak)-[A-Za-z0-9_\-]{8,}")


def mask_text(raw: str) -> str:
    current = SECRET.sub("[REDACTED_KEY]", raw)
    current = NATIONAL_ID.sub(r"\1***********\2", current)
    current = PHONE.sub(r"\1****\2", current)
    return BANK_CARD.sub(r"\1 **** **** \2", current)
