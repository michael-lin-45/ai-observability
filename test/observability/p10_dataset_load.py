#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""P10 方案 A 数据集装载：夹具 → 各栈独立数据集，并回读逐字段自证。

本轮实现的是「装载物」层（可离线、可校验；不启服务、不碰数据库、不开端口）：
  build   把同一份夹具无损生成目标侧数据集 dataset.json + load-receipt.json（create-only）
  verify  回读 dataset.json 与夹具逐字段比对，输出 load-report.json；不一致即 FIXTURE_LOAD_MISMATCH
  status  报告目标侧栈内库接缝状态（无接缝即 SEAM_REQUIRED，不冒充已装载）

预期基线只取夹具：verify 的 expected 一律来自夹具，禁止从任一栈的实际输出回填。
退出码：0 PASS（含幂等复用）；1 不一致/拒绝装载；2 输入不可读。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sqlite3
import sys
from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "test" / "observability"))

from jiuwen_dual_stack_compare import fixture_file_sha256, fixture_sha  # noqa: E402

CONTRACT_PATH = ROOT / "test" / "observability" / "fixtures" / "p10_dual_stack_contract.json"
FIXTURE_PATH = ROOT / "test" / "observability" / "fixtures" / "jiuwen_dual_stack_fixture.json"
LOADER_VERSION = "p10-dataset-loader-1107"
TARGETS = {"legacy", "jiuwen"}
MISSING = object()

# 2026-11-10 裁决2+3（SSOT 收口）：
#  - 裁决3：运行时注入源的产品目录改由 fund_product 真表生成（--catalog-db），
#    适当性规则取自 suitability_rule（customer_risk_level 匹配）+ 仅在售，
#    确定性选样 fund_code 升序前 N（默认 3）——选择规则在构建器侧完成并记录回执，
#    运行时两栈零过滤改动、自动对称。
#  - 裁决2：OFF 态不再有第二套硬编码演示数据；OFF 窗以 P10_TRUTH_DATASET 装载
#    同一份 db-truth 数据集（生成逻辑与 ON 完全一致），残留硬编码仅作独立演示兜底。
#  - db-truth 数据集的 expectationSource='db-truth'；DB 无年化利率列，
#    产品以 nav（单位净值）为真字段，annualRatePct 不再出现在目录记录中。
CATALOG_DEFAULT_LIMIT = 3
ACCOUNT_ID = "ACC_SHEN_01"


def _catalog_selection(db_path: Path, customer_risk_label: str, limit: int) -> tuple[list[dict], dict]:
    """从真源库生成产品目录选样：适当性匹配 + 仅在售 + fund_code 升序前 N。"""
    con = sqlite3.connect(f"file:{db_path.as_posix()}?mode=ro", uri=True)
    try:
        matched = [r[0] for r in con.execute(
            "SELECT fund_risk_level FROM suitability_rule "
            "WHERE customer_risk_level=? AND result='matched' ORDER BY fund_risk_level",
            (customer_risk_label,))]
        if not matched:
            raise ValueError(f"suitability_rule 无 {customer_risk_label} 的 matched 规则")
        placeholders = ",".join("?" for _ in matched)
        rows = con.execute(
            f"SELECT fund_code, fund_name, currency, min_amount, nav, risk_level, sales_status "
            f"FROM fund_product WHERE is_on_sale=1 AND risk_level IN ({placeholders}) "
            f"ORDER BY fund_code ASC",
            matched).fetchall()
        total_on_sale = con.execute("SELECT count(*) FROM fund_product WHERE is_on_sale=1").fetchone()[0]
        total = con.execute("SELECT count(*) FROM fund_product").fetchone()[0]
    finally:
        con.close()
    selected = []
    for fund_code, fund_name, currency, min_amount, nav, risk_level, sales_status in rows[:limit]:
        selected.append({
            "id": fund_code,
            "name": fund_name,
            "currency": currency,
            "minAmount": f"{Decimal(str(min_amount)):.2f}",
            "nav": f"{Decimal(str(nav)):.4f}",
            "risk": risk_level,
        })
    provenance = {
        "kind": "db-truth-catalog",
        "dbPath": db_path.as_posix(),
        "customerRiskLabel": customer_risk_label,
        "matchedFundRisks": matched,
        "catalogTotal": total,
        "onSaleTotal": total_on_sale,
        "eligibleCount": len(rows),
        "selectionRule": f"on-sale + suitability-matched, ORDER BY fund_code ASC, LIMIT {limit}",
        "selectedIds": [p["id"] for p in selected],
    }
    if not selected:
        raise ValueError("目录选样为空：检查 is_on_sale / suitability_rule 数据")
    return selected, provenance


def _truth_account(db_path: Path) -> tuple[dict, dict]:
    con = sqlite3.connect(f"file:{db_path.as_posix()}?mode=ro", uri=True)
    try:
        row = con.execute(
            "SELECT account_label, balance, currency FROM customer_account "
            f"WHERE account_id='{ACCOUNT_ID}'").fetchone()
    finally:
        con.close()
    if row is None:
        raise ValueError(f"真源账户行缺失：{ACCOUNT_ID}")
    label, balance, currency = row
    record = {
        "accountLabel": label,
        "balance": f"{Decimal(str(balance)):.2f}",
        "availableBalance": f"{Decimal(str(balance)):.2f}",
        "currency": currency,
    }
    provenance = {
        "kind": "sqlite-truth",
        "table": "customer_account",
        "rowSelector": f"account_id='{ACCOUNT_ID}'",
        "availableBalanceRule": "可用余额=balance（无 available_balance 列）",
    }
    return record, provenance

# 目标侧栈内接缝：2026-11-07 获批并实现，默认关闭、只读、仅 tmp/test，窗口收尾恢复 false。
# 注意：接缝自证只证明读取器在 JVM 内按开关取数；两栈进程级装载仍为 NOT_RUN。
STACK_SEAMS = {
    "legacy": {
        "status": "SEAM_IMPLEMENTED",
        "defaultEnabled": False,
        "approved": True,
        "evidence": "MockBankingService 经 P10FixtureDataset 读取 tmp/test 内 dataset.json；关闭时仍走原硬编码 78650.00/328650.00",
        "touchpoints": [
            "demo/mobile-bank-spring-ai/src/main/java/com/mobileagent/app/mock/MockBankingService.java",
            "demo/mobile-bank-spring-ai/src/main/java/com/mobileagent/app/fixture/P10FixtureDataset.java",
            "demo/mobile-bank-spring-ai/src/main/resources/application.yml",
        ],
        "runtimeLoad": "NOT_RUN",
        "selfCheck": "tmp/test/p10-seam-selfcheck-1107/seam-selfcheck.json",
    },
    "jiuwen": {
        "status": "SEAM_IMPLEMENTED",
        "defaultEnabled": False,
        "approved": True,
        "evidence": "BankTools 经 P10FixtureDataset 读取 tmp/test 内 dataset.json；关闭时仍返回原硬编码 balance 12800.50 / 2.8% / 3.6%",
        "touchpoints": [
            "demo/mobile-bank-jiuwen-java/upstream/bank-intent-acceptance-demo/bank-demo-common/src/main/java/com/openjiuwen/example/bankintent/agent/BankTools.java",
            "demo/mobile-bank-jiuwen-java/upstream/bank-intent-acceptance-demo/bank-demo-common/src/main/java/com/openjiuwen/example/bankintent/agent/P10FixtureDataset.java",
        ],
        "runtimeLoad": "NOT_RUN",
        "selfCheck": "tmp/test/p10-seam-selfcheck-1107/seam-selfcheck.json",
    },
}


def _digest(payload: dict) -> str:
    body = {key: value for key, value in payload.items()
            if key not in {"datasetSha256", "loadedAt", "destination"}}
    canonical = json.dumps(body, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


def _read_json(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def _decimal(value) -> Decimal:
    try:
        return Decimal(str(value))
    except (InvalidOperation, TypeError):
        raise ValueError(f"不是合法十进制值: {value!r}")


def _is_within_tmp(path: Path) -> bool:
    try:
        path.resolve().relative_to((ROOT / "tmp" / "test").resolve())
        return True
    except ValueError:
        return False


def _dataset_payload(fixture: dict, target: str,
                     catalog: list[dict] | None = None,
                     truth_account: dict | None = None) -> dict:
    if catalog is not None and truth_account is not None:
        records = {
            "account": truth_account,
            "risk": fixture["risk"],
            "products": catalog,
        }
        expectation_source = "db-truth"
    else:
        records = {
            "account": fixture["account"],
            "risk": fixture["risk"],
            "products": fixture["products"],
        }
        expectation_source = "fixture"
    return {
        "schema": "p10-fixture-dataset-v1",
        "target": target,
        "case": "FE-11",
        "fixtureId": fixture.get("fixtureId"),
        "fixtureVersion": fixture.get("version"),
        "fixtureFileSha256": fixture_file_sha256(FIXTURE_PATH),
        "fixtureBodyDigest": fixture_sha(fixture),
        "loaderVersion": LOADER_VERSION,
        "loadedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "expectationSource": expectation_source,
        "records": records,
    }


def cmd_build(args) -> int:
    out_dir = Path(args.out_dir)
    if not out_dir.is_absolute():
        out_dir = ROOT / out_dir
    if not _is_within_tmp(out_dir):
        print(json.dumps({"status": "REFUSED", "reason": "OUTSIDE_TMP_TEST",
                          "detail": str(out_dir)}, ensure_ascii=False))
        return 1

    dataset_path = out_dir / "dataset.json"
    receipt_path = out_dir / "load-receipt.json"
    fixture = _read_json(FIXTURE_PATH)
    fixture_sha_value = fixture_file_sha256(FIXTURE_PATH)

    contract = _read_json(CONTRACT_PATH)
    pinned = contract["sameDataSource"]["fixture"]["fixtureFileSha256"]
    if fixture_sha_value != pinned:
        print(json.dumps({"status": "REFUSED", "reason": "FIXTURE_REPIN",
                          "pinned": pinned, "actual": fixture_sha_value}, ensure_ascii=False))
        return 1

    if dataset_path.exists():
        if not receipt_path.is_file():
            if not args.reset:
                print(json.dumps({"status": "REFUSED", "reason": "DATASET_NOT_EMPTY_UNMANAGED",
                                  "detail": str(dataset_path)}, ensure_ascii=False))
                return 1
        else:
            receipt = _read_json(receipt_path)
            try:
                existing = _read_json(dataset_path)
            except json.JSONDecodeError:
                existing = None
            same_fixture = receipt.get("fixtureFileSha256") == fixture_sha_value
            # db-truth 模式：真源库变了就必须重build，不能凭夹具 pin 幂等复用
            if args.catalog_db and receipt.get("catalog"):
                db_path = Path(args.catalog_db)
                if not db_path.is_absolute():
                    db_path = ROOT / db_path
                same_fixture = same_fixture and (
                    receipt["catalog"].get("dbSha256") == hashlib.sha256(db_path.read_bytes()).hexdigest())
            digest_ok = bool(existing) and existing.get("datasetSha256") == _digest(existing)
            if same_fixture and digest_ok:
                print(json.dumps({"status": "REPEAT_LOAD_REUSED", "target": args.target,
                                  "dataset": str(dataset_path),
                                  "datasetSha256": existing["datasetSha256"],
                                  "note": "同一夹具已装载过，幂等复用，不覆盖"}, ensure_ascii=False))
                return 0
            if not args.reset:
                print(json.dumps({"status": "REFUSED", "reason": "FIXTURE_REPIN",
                                  "receiptFixtureSha256": receipt.get("fixtureFileSha256"),
                                  "fixtureFileSha256": fixture_sha_value}, ensure_ascii=False))
                return 1

    payload = _dataset_payload(fixture, args.target)
    catalog_provenance = None
    account_provenance = None
    if args.catalog_db:
        db_path = Path(args.catalog_db)
        if not db_path.is_absolute():
            db_path = ROOT / db_path
        if not db_path.is_file():
            print(json.dumps({"status": "REFUSED", "reason": "CATALOG_DB_UNREADABLE",
                              "detail": str(db_path)}, ensure_ascii=False))
            return 2
        catalog, catalog_provenance = _catalog_selection(db_path, args.catalog_customer,
                                                         args.catalog_limit)
        truth_account, account_provenance = _truth_account(db_path)
        payload = _dataset_payload(fixture, args.target, catalog=catalog,
                                   truth_account=truth_account)
    payload["destination"] = str(out_dir)
    payload["datasetSha256"] = _digest(payload)
    out_dir.mkdir(parents=True, exist_ok=True)
    dataset_path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    receipt = {
        "schema": "p10-load-receipt-v1",
        "target": args.target,
        "fixtureFileSha256": payload["fixtureFileSha256"],
        "fixtureBodyDigest": payload["fixtureBodyDigest"],
        "datasetSha256": payload["datasetSha256"],
        "expectationSource": payload["expectationSource"],
        "recordCount": {"account": 1, "risk": 1, "products": len(payload["records"]["products"])},
        "loaderVersion": LOADER_VERSION,
        "loadedAt": payload["loadedAt"],
        "stackDbLoaded": False,
        "seamStatus": STACK_SEAMS[args.target]["status"],
        "seamDefaultEnabled": STACK_SEAMS[args.target]["defaultEnabled"],
        "seamSelfCheck": STACK_SEAMS[args.target]["selfCheck"],
        "seamRuntimeLoad": "NOT_RUN",
    }
    if catalog_provenance is not None:
        receipt["catalog"] = catalog_provenance
        receipt["catalog"]["dbSha256"] = hashlib.sha256(
            Path(catalog_provenance["dbPath"]).read_bytes()).hexdigest()
        receipt["truthAccount"] = account_provenance
    receipt_path.write_text(json.dumps(receipt, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"status": "LOADED", "target": args.target, "dataset": str(dataset_path),
                      "datasetSha256": payload["datasetSha256"],
                      "stackDbLoaded": False,
                      "seamStatus": STACK_SEAMS[args.target]["status"],
                      "seamDefaultEnabled": STACK_SEAMS[args.target]["defaultEnabled"]}, ensure_ascii=False))
    return 0


def _check_field(field: str, expected, actual, results: list) -> None:
    result = "EQUAL"
    if actual is MISSING:
        result = "MISSING_FIELD"
    elif expected is MISSING:
        result = "EXTRA_FIELD"
    elif isinstance(expected, str) and isinstance(actual, str):
        if " ".join(expected.split()) != " ".join(actual.split()):
            result = "DIFF"
    elif expected != actual:
        result = "DIFF"
    results.append({"field": field, "expected": expected if expected is not MISSING else "<absent>",
                    "actual": actual if actual is not MISSING else "<absent>", "result": result})


def _check_decimal(field: str, expected, actual, results: list) -> None:
    if actual is MISSING:
        results.append({"field": field, "expected": expected, "actual": "<absent>",
                        "result": "MISSING_FIELD"})
        return
    try:
        expected_value = _decimal(expected)
        actual_value = _decimal(actual)
    except (ValueError, InvalidOperation) as broken:
        results.append({"field": field, "expected": expected, "actual": actual,
                        "result": "UNPARSABLE", "detail": str(broken)})
        return
    results.append({"field": field, "expected": str(expected_value), "actual": str(actual_value),
                    "result": "EQUAL" if expected_value == actual_value else "DIFF"})


def cmd_verify(args) -> int:
    out_dir = Path(args.dir)
    if not out_dir.is_absolute():
        out_dir = ROOT / out_dir
    dataset_path = out_dir / "dataset.json"
    report_path = Path(args.report) if args.report else out_dir / "load-report.json"
    if not report_path.is_absolute():
        report_path = ROOT / report_path

    results: list[dict] = []
    try:
        dataset = _read_json(dataset_path)
        fixture = _read_json(FIXTURE_PATH)
    except (OSError, json.JSONDecodeError) as broken:
        report = {"schema": "p10-load-report-v1", "verdict": "FIXTURE_LOAD_MISMATCH",
                  "errors": [f"UNREADABLE: {broken}"], "runtime": "NOT_RUN"}
        print(json.dumps(report, ensure_ascii=False, indent=2))
        return 2

    if dataset.get("datasetSha256") != _digest(dataset):
        results.append({"field": "datasetSha256", "expected": "<self-consistent>",
                        "actual": dataset.get("datasetSha256"), "result": "DIFF"})
    if dataset.get("fixtureFileSha256") != fixture_file_sha256(FIXTURE_PATH):
        results.append({"field": "fixtureFileSha256",
                        "expected": fixture_file_sha256(FIXTURE_PATH),
                        "actual": dataset.get("fixtureFileSha256"), "result": "DIFF"})
    db_mode = bool(args.catalog_db)
    expected_source = "db-truth" if db_mode else "fixture"
    if dataset.get("expectationSource") != expected_source:
        results.append({"field": "expectationSource", "expected": expected_source,
                        "actual": dataset.get("expectationSource"), "result": "DIFF"})

    # db-truth 模式：期望基线来自真源库（重新执行同一选样查询），禁止从夹具取
    catalog_provenance = None
    if db_mode:
        db_path = Path(args.catalog_db)
        if not db_path.is_absolute():
            db_path = ROOT / db_path
        try:
            catalog_products, catalog_provenance = _catalog_selection(
                db_path, args.catalog_customer, args.catalog_limit)
            truth_account_record, _ = _truth_account(db_path)
        except (ValueError, sqlite3.Error) as broken:
            report = {"schema": "p10-load-report-v1", "verdict": "FIXTURE_LOAD_MISMATCH",
                      "errors": [f"CATALOG_DB_UNREADABLE: {broken}"], "runtime": "NOT_RUN"}
            print(json.dumps(report, ensure_ascii=False, indent=2))
            return 2
        fixture_account = truth_account_record
        fixture_products = catalog_products
    else:
        fixture_account = fixture["account"]
        fixture_products = fixture["products"]

    records = dataset.get("records") or {}
    expected_account = fixture_account
    actual_account = records.get("account", MISSING)
    if not isinstance(actual_account, dict):
        results.append({"field": "records.account", "expected": "<record>",
                        "actual": "<absent>" if actual_account is MISSING else actual_account,
                        "result": "MISSING_FIELD"})
    else:
        for key in sorted(set(expected_account) | set(actual_account)):
            expected_value = expected_account.get(key, MISSING)
            actual_value = actual_account.get(key, MISSING)
            if key in {"balance", "availableBalance"}:
                _check_decimal(f"records.account.{key}", expected_value, actual_value, results)
            else:
                _check_field(f"records.account.{key}", expected_value, actual_value, results)
        for key in sorted(set(actual_account) - set(expected_account)):
            results.append({"field": f"records.account.{key}", "expected": "<absent>",
                            "actual": actual_account[key], "result": "EXTRA_FIELD"})

    expected_risk = fixture["risk"]
    actual_risk = records.get("risk", MISSING)
    for key in sorted(expected_risk):
        expected_value = expected_risk.get(key)
        if not isinstance(actual_risk, dict):
            results.append({"field": f"records.risk.{key}", "expected": expected_value,
                            "actual": "<absent>", "result": "MISSING_FIELD"})
            continue
        actual_value = actual_risk.get(key, MISSING)
        if expected_value is None or actual_value is None or actual_value is MISSING:
            equal = expected_value is None and actual_value is None
            results.append({"field": f"records.risk.{key}", "expected": expected_value,
                            "actual": "<absent>" if actual_value is MISSING else actual_value,
                            "result": "EQUAL" if equal else "DIFF"})
        else:
            _check_field(f"records.risk.{key}", expected_value, actual_value, results)
    if isinstance(actual_risk, dict):
        for key in sorted(set(actual_risk) - set(expected_risk)):
            results.append({"field": f"records.risk.{key}", "expected": "<absent>",
                            "actual": actual_risk[key], "result": "EXTRA_FIELD"})

    expected_products = fixture_products
    actual_products = records.get("products", MISSING)
    if not isinstance(actual_products, list):
        results.append({"field": "records.products", "expected": len(expected_products),
                        "actual": actual_products, "result": "MISSING_FIELD"})
    else:
        if len(actual_products) != len(expected_products):
            results.append({"field": "records.products.length", "expected": len(expected_products),
                            "actual": len(actual_products), "result": "DIFF"})
        for index, expected_item in enumerate(expected_products):
            actual_item = actual_products[index] if index < len(actual_products) else MISSING
            if not isinstance(actual_item, dict):
                results.append({"field": f"records.products[{index}]", "expected": "<record>",
                                "actual": actual_item, "result": "MISSING_FIELD"})
                continue
            for key in sorted(expected_item):
                expected_value = expected_item.get(key)
                actual_value = actual_item.get(key, MISSING)
                if key in {"minAmount", "annualRatePct", "nav"}:
                    _check_decimal(f"records.products[{index}].{key}", expected_value,
                                   actual_value, results)
                else:
                    _check_field(f"records.products[{index}].{key}", expected_value,
                                 actual_value, results)
            for key in sorted(set(actual_item) - set(expected_item)):
                results.append({"field": f"records.products[{index}].{key}", "expected": "<absent>",
                                "actual": actual_item[key], "result": "EXTRA_FIELD"})

    mismatches = [item for item in results if item["result"] != "EQUAL"]
    verdict = "FIXTURE_LOAD_MISMATCH" if mismatches else "PASS"
    report = {
        "schema": "p10-load-report-v1",
        "case": "FE-11",
        "target": dataset.get("target"),
        "verdict": verdict,
        "fixture": {"path": str(FIXTURE_PATH.relative_to(ROOT)),
                    "fixtureFileSha256": fixture_file_sha256(FIXTURE_PATH)},
        "dataset": {"path": str(dataset_path),
                    "datasetSha256": dataset.get("datasetSha256")},
        "expectationSource": expected_source,
        **({"catalog": catalog_provenance} if catalog_provenance is not None else {}),
        "checkedFieldCount": len(results),
        "mismatchCount": len(mismatches),
        "fields": results,
        "mismatchGate": "FIXTURE_LOAD_MISMATCH",
        "scope": "dataset-artifact-only",
        "stackDbLoaded": False,
        "seamStatus": STACK_SEAMS.get(dataset.get("target"), {}).get("status"),
        "seamDefaultEnabled": STACK_SEAMS.get(dataset.get("target"), {}).get("defaultEnabled"),
        "seamSelfCheck": STACK_SEAMS.get(dataset.get("target"), {}).get("selfCheck"),
        "seamRuntimeLoad": "NOT_RUN",
        "runtime": "NOT_RUN",
    }
    report_path.parent.mkdir(parents=True, exist_ok=True)
    report_path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"verdict": verdict, "target": report["target"],
                      "checkedFieldCount": report["checkedFieldCount"],
                      "mismatchCount": report["mismatchCount"],
                      "report": str(report_path)}, ensure_ascii=False))
    return 0 if verdict == "PASS" else 1


def cmd_status(_args) -> int:
    print(json.dumps({"schema": "p10-load-status-v1",
                      "targets": STACK_SEAMS,
                      "datasetArtifact": "READY",
                      "stackDbLoaded": False,
                      "seamRuntimeLoad": "NOT_RUN",
                      "note": "接缝自证只到 JVM 读取器；两栈进程级装载未执行"}, ensure_ascii=False, indent=2))
    return 0


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description="P10 方案 A 数据集装载与自证（离线）")
    sub = parser.add_subparsers(dest="command", required=True)

    build = sub.add_parser("build", help="夹具 → 目标侧数据集（create-only）")
    build.add_argument("--target", required=True, choices=sorted(TARGETS))
    build.add_argument("--out-dir", required=True)
    build.add_argument("--reset", action="store_true", help="仅限 tmp/test 内重建")
    build.add_argument("--catalog-db", default="",
                       help="真源库路径；提供时产品目录与账户取自 DB（expectationSource=db-truth）")
    build.add_argument("--catalog-customer", default="稳健",
                       help="适当性匹配的客户风险等级标签（默认 稳健=R2）")
    build.add_argument("--catalog-limit", type=int, default=CATALOG_DEFAULT_LIMIT,
                       help="目录选样条数（fund_code 升序前 N，默认 3）")

    verify = sub.add_parser("verify", help="回读数据集并对夹具逐字段核验")
    verify.add_argument("--dir", required=True)
    verify.add_argument("--report")
    verify.add_argument("--catalog-db", default="",
                        help="真源库路径；与 build --catalog-db 配对（db-truth 模式）")
    verify.add_argument("--catalog-customer", default="稳健")
    verify.add_argument("--catalog-limit", type=int, default=CATALOG_DEFAULT_LIMIT)

    sub.add_parser("status", help="报告栈内库接缝状态")
    args = parser.parse_args(argv)
    if args.command == "build":
        return cmd_build(args)
    if args.command == "verify":
        return cmd_verify(args)
    return cmd_status(args)


if __name__ == "__main__":
    sys.exit(main())
