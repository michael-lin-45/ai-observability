"""Prepare a catalog-only demo DB for a joint dev workspace, without copying any accounts."""
from contextlib import closing
from pathlib import Path
import os
import sqlite3
import sys
import tempfile


def resolve(root, directory):
    # Reuse the companion repository's versioned seed and schema checks.
    sys.path.insert(0, str(root / "scripts/wealth"))
    import seed_demo_product_catalog_candidate as catalog
    seed = catalog.load_seed()
    seed_hash = catalog.sha256_file(catalog.SEED_PATH)
    schema_hash = catalog.sha256_file(catalog.SCHEMA_PATH)
    directory.mkdir(parents=True, exist_ok=True)
    target = directory / f"products-{seed_hash[:16]}-{schema_hash[:16]}.sqlite"
    if not target.exists():
        with tempfile.NamedTemporaryFile(dir=directory, delete=False) as temp:
            staging = Path(temp.name)
        try:
            # No mutable customer DB participates in this catalog-only seed.
            source_digest = catalog.sha256_file(staging)
            with closing(sqlite3.connect(staging)) as db:
                catalog.seed_catalog(db, seed, source_digest)
            try:
                os.link(staging, target)
            except FileExistsError:
                pass  # Another launcher published the same version. Validate below.
        finally:
            staging.unlink(missing_ok=True)
    with closing(sqlite3.connect(target.as_uri() + "?mode=ro", uri=True)) as db:
        releases = db.execute("SELECT seed_sha256, product_count FROM demo_product_catalog_release "
                              "WHERE catalog_key=? AND release_status='ACTIVE'", (seed["catalogKey"],)).fetchall()
        n = db.execute("SELECT count(*) FROM demo_product_catalog").fetchone()[0]
        if releases != [(seed_hash, len(seed["products"]))] or n != len(seed["products"]):
            raise ValueError("Unexpected demo catalog contents")
    return target


if __name__ == "__main__":
    workspace = Path(__file__).resolve().parents[2]
    print(resolve(workspace, workspace / "tmp/dev-run/catalog"))
