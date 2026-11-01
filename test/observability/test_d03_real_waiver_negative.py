# -*- coding: utf-8 -*-
"""D03 负控制（真实台账口径）：改动已豁免文件的内容后，必须被报出。"""
import io
import shutil
import sys
import tempfile
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]  # 导出树内即为导出根，不绕回主仓
sys.path.insert(0, str(REPO / "test" / "observability"))
import secret_scan as sc  # noqa: E402

TSV = REPO / "test" / "observability" / "ingest-token-waivers.tsv"
waivers = sc.load_waivers(TSV)
reports = []
def rec(name, ok, detail):
    reports.append((name, ok, detail))
    print(("[PASS] " if ok else "[FAIL] ") + name + " — " + detail)

# 取第一条有指纹的豁免
target_waiver = next((w for w in waivers if w[4]), None)
if target_waiver is None:
    print("SKIP：台账没有带指纹的记录")
    sys.exit(0)

glob, rule, _reason, expected, sha = target_waiver
rel = glob
target = REPO / rel
rec("D03R-1 台账已启用指纹", bool(sha), f"{rel} rule={rule} sha={sha} expected={expected}")

# 1) 原样扫描：应被豁免
orig_findings = [f for f in sc.scan_bytes(target.read_bytes(), target) if rule == '*' or f.rule == rule]
kept0, fail0, used0 = sc.apply_waivers(orig_findings, [target_waiver])
rec("D03R-2 原样内容被豁免", (len(kept0) == 0 and not fail0), f"kept={len(kept0)} used={used0} fails={fail0}")

# 2) 同数量替换：把命中行的内容换成另一个字面量，条数保持一致
tmpdir = Path(tempfile.mkdtemp())
copy = tmpdir / target.name
text = target.read_text(encoding="utf-8", errors="ignore")
lines = text.splitlines()
hits = [i for i, ln in enumerate(lines) if any(p.search(ln.encode("utf-8", "ignore")) for r, p in sc.RULES if r == rule)]
if not hits:
    print("SKIP：目标文件未找到命中行")
    sys.exit(0)
for i in hits:
    lines[i] = 'TOKEN = "ZQ7XLITERALREPLACED9"'
copy.write_text("\n".join(lines) + "\n", encoding="utf-8")

replaced = [f for f in sc.scan_bytes(copy.read_bytes(), copy) if rule == '*' or f.rule == rule]
rec("D03R-3 替换后命中数不变", len(replaced) == len(orig_findings), f"原 {len(orig_findings)} → 替换后 {len(replaced)}")

# 用原台账条目（glob 指向原文件）判定替换后的内容：把路径换成原文件以复用豁免
import dataclasses
replaced = [dataclasses.replace(f, path=target) for f in replaced]
kept1, fail1, used1 = sc.apply_waivers(replaced, [target_waiver])
rec("D03R-4 同数量替换被指纹拦下", (len(kept1) >= 1 or bool(fail1)),
    f"kept={len(kept1)} fails={len(fail1)}（>0 表示未被指纹豁免吞掉）")

shutil.rmtree(tmpdir, ignore_errors=True)
fail = sum(1 for _, ok, _ in reports if not ok)
print("")
print(f"合计 {len(reports)} 项，失败 {fail} 项")
sys.exit(0 if fail == 0 else 1)
