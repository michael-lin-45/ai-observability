# -*- coding: utf-8 -*-
"""D03 负控制：命中数不变、内容被替换成字面量时，豁免必须失效。"""
import sys
import tempfile
from pathlib import Path

# 从实际 __file__ 定位：导出树内也能独立运行，不绕回主仓
_HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(_HERE))
import secret_scan as sc  # noqa: E402

reports = []
def rec(name, ok, detail):
    reports.append((name, ok, detail))
    print(("[PASS] " if ok else "[FAIL] ") + name + " — " + detail)

tmp = Path(tempfile.mkdtemp())
target = tmp / "sample.ps1"

# 原始内容：env 赋值形态（命中 bootstrap-env / token-assignment）
original = 'password = abcd1234\n'
target.write_text(original, encoding="utf-8")

findings = sc.scan_bytes(original.encode("utf-8"), target)
if not findings:
    print("SKIP：样例未命中任何规则，无法构造该反例")
    sys.exit(0)

rule = findings[0].rule
sha = sc.group_fingerprint(findings)  # 与实现一致：一条豁免对应多行时用组指纹
rec("D03-1 原始内容产生命中", True, f"rule={rule} code_sha={sha}")

# 豁免台账：glob + 规则 + 理由 + 命中数1 + 指纹
waiver = (str(target).replace("\\", "/"), rule, "测试豁免", 1, sha)

kept, failures, used = sc.apply_waivers(findings, [waiver])
rec("D03-2 指纹一致时被豁免", (len(kept) == 0 and not failures), f"kept={len(kept)} used={used} failures={failures}")

# 同命中数替换为另一个字面量：规则相同、条数相同，只有内容变了
replaced = 'password = zzzz9999\n'
target.write_text(replaced, encoding="utf-8")
findings2 = sc.scan_bytes(replaced.encode("utf-8"), target)
rec("D03-3 替换后仍有命中", len(findings2) >= 1, f"count={len(findings2)} rule={findings2[0].rule if findings2 else 'none'}")

kept2, failures2, used2 = sc.apply_waivers(findings2, [waiver])
rec(
    "D03-4 同命中数替换为字面量 → 豁免失效",
    len(kept2) >= 1,
    f"kept={len(kept2)} used={used2}（kept>0 表示新内容仍被报出，未被指纹豁免吞掉）",
)

fail = sum(1 for _, ok, _ in reports if not ok)
print("")
print(f"合计 {len(reports)} 项，失败 {fail} 项")
sys.exit(0 if fail == 0 else 1)
