"""OJ-METRIC-01 source inventory check against the actual Jiuwen checkout.

No telemetry is invented: this only audits names/kinds/units, not runtime values.
The companion Maven disposition test validates catalog/profile ownership.
"""
import ast
import json
import os
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def test_actual_swarm_instruments_match_the_disposition_inventory():
    source = Path(os.environ.get("JIUWEN_SWARM_SOURCE_ROOT", "D:/GitHub/jiuwenswarm"))
    tree = ast.parse((source / "jiuwenswarm/telemetry/metrics.py").read_text(encoding="utf-8"))
    declaration = next(node for node in tree.body if isinstance(node, ast.AnnAssign)
                       and getattr(node.target, "id", None) == "METRIC_SPECS")
    names = [ast.literal_eval(key) for key in declaration.value.keys]
    assert len(names) == len(set(names)) == 21
    instruments = {name: {"kind": ast.literal_eval(value.args[0]),
                          "unit": ast.literal_eval(value.args[1])}
                   for name, value in zip(names, declaration.value.values)}
    document = json.loads((ROOT / "observability/backend/src/main/resources/semantic-mapping/"
                           "openjiuwen-disposition-v1.json").read_text(encoding="utf-8"))
    rows = document["metrics"]
    assert len(rows) == len({row["name"] for row in rows}) == 21
    assert instruments == {row["name"]: {"kind": row["kind"], "unit": row["unit"]}
                           for row in rows}
    assert all(row["disposition"] and row["rationale"] for row in rows)
