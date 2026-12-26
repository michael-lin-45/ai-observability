"""DEPRECATED M1.4-R2-A generator (pre-filled PASS table removed per M1.4-R3 A1).

Historical R2-A report and ledger remain read-only for audit traceability.
For M1.4-R3 and beyond, use the strictly data-driven m14_r3_generate_deliverables.py
which computes verdicts solely from pre-locked expectations and verified raw artifacts.
"""


def main() -> int:
    raise RuntimeError(
        "Deprecated pre-filled R2-A deliverable generator removed per M1.4-R3 A1. "
        "Use data-driven m14_r3_generate_deliverables.py instead."
    )


if __name__ == "__main__":
    raise SystemExit(main())
