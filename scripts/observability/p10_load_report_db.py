#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""P10 PL 期望表生成（SSOT 口径：账户/产品/目录全部取 SQLite 真源与 db-truth 数据集）。

口径依据（用户 2026-11-08 裁定 + 2026-11-10 SSOT 初衷确认 + 裁决2/3）：
  - 双栈只有手机银行后台 Agent 框架不同；数据（DB/产品/期望）必须同一套。
  - 账户：认 customer_risk.db customer_account（ACC_SHEN_01）；该库无 available_balance 列，
    可用余额 = balance；总资产口径暂不展示 → expected=null（PL 判 N/A）。
  - 风险：risk 是夹具注入数据（两栈 seam 同一 records），期望取夹具值 R2；
    DB 画像（customer_risk_assessment）仅语义旁证。
  - 产品（裁决3）：运行时注入源已切换为 fund_product 真目录 —— dataset.json 由
    p10_dataset_load build --catalog-db 生成（expectationSource=db-truth），
    期望取同一份 dataset.json 的 records.products（与运行时同源同文件）；
    DB 无年化利率列，产品以 nav（单位净值）为真字段。

用法：python p10_load_report_db.py --out <path.json> [--dataset <dataset.json>]
退出码：0 成功；2 输入不可读 / 真源行缺失。
"""
from __future__ import annotations

import argparse
import hashlib
import io
import json
import sqlite3
import sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DB = ROOT / "scripts" / "wealth" / "db" / "customer_risk.db"
FIXTURE = ROOT / "test" / "observability" / "fixtures" / "jiuwen_dual_stack_fixture.json"
DATASET_PATH: Path | None = None  # --dataset 传入时生效（db-truth 产品期望源）
FIXTURE_PINNED_SHA = None  # 由 p10_dataset_load 的契约 pin 校验负责，这里只引用
ACCOUNT_ID = "ACC_SHEN_01"


def sha256_file(p: Path) -> str:
    return hashlib.sha256(p.read_bytes()).hexdigest()


def load_fixture_products() -> list[dict]:
    """产品期望：db-truth 数据集优先（裁决3，与运行时同源同文件）；否则退回夹具 api.products。"""
    if DATASET_PATH is not None and DATASET_PATH.is_file():
        ds = json.loads(DATASET_PATH.read_text(encoding="utf-8"))
        products = ((ds.get("records") or {}).get("products")) or []
        if not products:
            raise SystemExit(f"ERROR db-truth 数据集无 products：{DATASET_PATH}")
        return products
    fx = json.loads(FIXTURE.read_text(encoding="utf-8"))
    node = fx.get("api") if isinstance(fx.get("api"), dict) else fx
    products = node.get("products") if isinstance(node, dict) else None
    if not isinstance(products, list) or not products:
        raise SystemExit("ERROR 夹具文件无 products")
    return products


def load_truth() -> dict:
    con = sqlite3.connect(f"file:{DB.as_posix()}?mode=ro", uri=True)
    try:
        row = con.execute(
            "SELECT account_id, account_label, balance, currency FROM customer_account "
            f"WHERE account_id='{ACCOUNT_ID}'"
        ).fetchone()
        risk = con.execute(
            "SELECT risk_level, assessment_status FROM customer_risk_assessment "
            "WHERE assessment_status='valid' LIMIT 1"
        ).fetchone()
    finally:
        con.close()
    if row is None:
        print(f"ERROR 真源账户行缺失：{ACCOUNT_ID}", file=sys.stderr)
        sys.exit(2)
    return {"row": row, "validRisk": risk}


def fmt_amount(v) -> str:
    return f"{v:.2f}"


def main() -> int:
    global DATASET_PATH
    parser = argparse.ArgumentParser(description="P10 DB 真源版 PL 期望表")
    parser.add_argument("--out", required=True)
    parser.add_argument("--window", default="", help="关联窗口 RunId（仅记录）")
    parser.add_argument("--dataset", default="",
                        help="db-truth 数据集路径（裁决3：产品期望与其同源同文件）")
    args = parser.parse_args()

    if args.dataset:
        dataset_path = Path(args.dataset)
        if not dataset_path.is_absolute():
            dataset_path = ROOT / dataset_path
        DATASET_PATH = dataset_path

    truth = load_truth()
    account_id, label, balance, currency = truth["row"]

    fx = json.loads(FIXTURE.read_text(encoding="utf-8"))
    fixture_risk = (fx.get("api") if isinstance(fx.get("api"), dict) else fx).get("risk") or {}
    fixture_risk_level = fixture_risk.get("level") or "R2"

    # risk.level 期望固定取夹具值：运行时 seam 注入源就是夹具 records（两栈同一份）。
    # DB 的 customer_risk_assessment 是客户画像（中文等级），不是注入源，仅作语义旁证记录。
    db_risk_witness = con_note = truth["validRisk"]
    if con_note and str(con_note[0]) not in ("稳健", "R2"):
        print(f"WARN DB 风险画像（{con_note[0]}）与夹具等级（{fixture_risk_level}）语义不一致，请人工核对", file=sys.stderr)

    # 账户期望：DB 真源；balance（总资产）=null（裁定暂不展示）
    overrides = {
        "records.account.accountLabel": label,
        "records.account.availableBalance": fmt_amount(balance),
        "records.account.balance": None,
        "records.account.currency": currency,
        "records.risk.level": fixture_risk_level,
        "records.risk.assessmentNote": None,
    }

    # 24 字段骨架：账户 4 + 风险 2 + 产品 3×6（顺序与夹具版 load-report 一致）
    skeleton: list[tuple[str, object]] = [
        ("records.account.accountLabel", None),
        ("records.account.availableBalance", None),
        ("records.account.balance", None),
        ("records.account.currency", None),
        ("records.risk.assessmentNote", None),
        ("records.risk.level", None),
    ]
    products = load_fixture_products()
    for i, prod in enumerate(products):
        for k in ("currency", "id", "minAmount", "name", "nav", "risk"):
            skeleton.append((f"records.products[{i}].{k}", prod.get(k)))

    out_fields = []
    for field, default in skeleton:
        expected = overrides.get(field, default)
        out_fields.append({
            "field": field,
            "expected": (None if expected is None else str(expected)),
            "expectedSource": (
                "sqlite-truth" if field in ("records.account.accountLabel", "records.account.availableBalance",
                                            "records.account.currency")
                else "user-ruling-null" if field == "records.account.balance"
                else "fixture-injection" if field == "records.risk.level"
                else "null-fixture" if field == "records.risk.assessmentNote"
                else "fixture"
            ),
        })

    report = {
        "schema": "p10-load-report-v1",
        "case": "PL-24",
        "target": "both",
        "verdict": "EXPECTATION_ONLY",
        "generatedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "window": args.window,
        "expectationSource": {
            "account": {"kind": "sqlite-truth", "dbPath": DB.as_posix(), "dbSha256": sha256_file(DB),
                        "table": "customer_account", "rowSelector": f"account_id='{ACCOUNT_ID}'",
                        "availableBalanceRule": "可用余额=balance（无 available_balance 列）",
                        "balanceRuling": "总资产口径暂不展示 → expected=null"},
            "risk": {"kind": "fixture-injection",
                     "table": "customer_risk_assessment",
                     "dbValidRisk": (list(db_risk_witness) if db_risk_witness else None),
                     "fixtureFallback": fixture_risk_level,
                     "note": "运行时注入源=夹具 records.risk.level（两栈同一份）；DB 画像仅语义旁证"},
            "products": (
                {"kind": "db-truth-dataset", "datasetPath": str(DATASET_PATH),
                 "datasetSha256": sha256_file(DATASET_PATH),
                 "note": "运行时注入源=fund_product 真目录选样（裁决3），期望与其同源同文件；"
                         "DB 无年化列 → 以 nav 为真字段"}
                if DATASET_PATH is not None else
                {"kind": "fixture", "fixturePath": FIXTURE.as_posix(),
                 "fixtureSha256": sha256_file(FIXTURE),
                 "note": "夹具 3 款（未启用 --catalog-db 时的旧口径）"}
            ),
        },
        "fixture": {"path": FIXTURE.as_posix(), "fixtureFileSha256": sha256_file(FIXTURE)},
        "checkedFieldCount": len(out_fields),
        "fields": out_fields,
    }
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"WROTE {out} fields={len(out_fields)}")
    print(json.dumps({f["field"]: f["expected"] for f in out_fields}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
