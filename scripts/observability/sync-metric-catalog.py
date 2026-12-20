"""Synchronize the Spring AI copy with the platform catalog."""

import argparse
import hashlib
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RESOURCE = Path("src/main/resources/observability/metric-catalog-v1.yaml")
AUTHORITY = ROOT / "observability/backend" / RESOURCE
CONSUMER = ROOT / "demo/mobile-bank-spring-ai" / RESOURCE


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--check", action="store_true")
    mode.add_argument("--sync", action="store_true")
    args = parser.parse_args()

    try:
        authority = AUTHORITY.read_bytes()
        if args.sync:
            candidate = None
            try:
                with tempfile.NamedTemporaryFile(dir=CONSUMER.parent, delete=False) as temporary:
                    candidate = Path(temporary.name)
                    temporary.write(authority)
                candidate.replace(CONSUMER)
            finally:
                if candidate is not None:
                    candidate.unlink(missing_ok=True)
        authority_hash = hashlib.sha256(authority).hexdigest()
        consumer_hash = hashlib.sha256(CONSUMER.read_bytes()).hexdigest()
    except OSError as error:
        print(f"Catalog check failed: {error}")
        return 1
    if authority_hash != consumer_hash:
        print(f"Catalog SHA256 mismatch: platform={authority_hash} Spring AI={consumer_hash}")
        return 1
    print(f"Catalog SHA256 match: {authority_hash}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
