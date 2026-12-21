"""Read-only audit of the current monorepo metric catalog and its source references."""
import csv
import hashlib
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SPRING = "demo/mobile-bank-spring-ai/"
UI = "demo/mobile-bank-ui/"
JIUWEN = "demo/mobile-bank-jiuwen-java/"
CATALOG = "src/main/resources/observability/metric-catalog-v1.yaml"
EVIDENCE = "tools/observability/metric-implementation-evidence.tsv"


def locate(reference):
    if reference.startswith("../mobile-ai-bank-ui/"):
        return "ui", UI + reference.removeprefix("../mobile-ai-bank-ui/")
    if reference.startswith("src/"):
        return "spring", SPRING + reference
    for owner, base in (("platform", "observability/"), ("jiuwen", JIUWEN),
                        ("spring", SPRING), ("ui", UI)):
        if reference.startswith(base):
            return owner, reference
    raise ValueError(f"Unclassified metric reference: {reference}")


def audit():
    platform = (ROOT / "observability/backend" / CATALOG).read_bytes()
    if platform != (ROOT / SPRING / CATALOG).read_bytes():
        raise ValueError("Bank catalog differs from the platform authority")
    paths = {key: set() for key in ("platform", "spring", "jiuwen", "ui")}
    metrics = {key: set() for key in paths}
    with (ROOT / EVIDENCE).open(encoding="utf-8-sig", newline="") as data:
        for row in csv.DictReader(data, delimiter="\t"):
            for field in ("producer_ref", "query_ref", "test_ref"):
                for ref in row[field].split(";"):
                    name = ref.strip().split("#", 1)[0]
                    if not name:
                        continue
                    group, relative = locate(name)
                    path = (ROOT / relative).resolve()
                    if not path.is_relative_to(ROOT) or not path.is_file():
                        raise ValueError(f"{row['metric_id']} {field}: {name}")
                    paths[group].add(relative)
                    metrics[group].add(row["metric_id"])
    bank = metrics["spring"] | metrics["jiuwen"] | metrics["ui"]
    return {
        "catalogSha256": hashlib.sha256(platform).hexdigest(),
        "evidenceSha256": hashlib.sha256((ROOT / EVIDENCE).read_bytes()).hexdigest(),
        "bothSides": sorted(bank & metrics["platform"]),
        "byOwner": {key: {"metrics": sorted(metrics[key]), "paths": sorted(paths[key])}
                    for key in paths},
    }


if __name__ == "__main__":
    print(json.dumps(audit(), ensure_ascii=False, indent=2))
