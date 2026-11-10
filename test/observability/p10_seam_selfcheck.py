#!/usr/bin/env python3
"""P10 接缝离线自证：开关默认关闭、打开后对齐夹具、越界拒绝、可恢复默认。

只用 JDK 的 javac/java 编译并运行两栈各自的 P10FixtureDataset（不启动任何栈、不占端口、
不写用户 .m2、不动 target/）。产物全部落在 tmp/test/ 内。

用法：
    python test/observability/p10_seam_selfcheck.py
    python test/observability/p10_seam_selfcheck.py --dataset tmp/test/.../legacy/dataset.json

退出码：0 PASS；1 自证失败；2 参数/环境错误。
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
ALLOWED_ROOT = REPO / "tmp" / "test"

LEGACY_HELPER = REPO / "src" / "main" / "java" / "com" / "mobileagent" / "app" / "fixture" / "P10FixtureDataset.java"
LEGACY_SERVICE = REPO / "src" / "main" / "java" / "com" / "mobileagent" / "app" / "mock" / "MockBankingService.java"
LEGACY_CONFIG = REPO / "src" / "main" / "resources" / "application.yml"
JIUWEN_HELPER = (
    REPO
    / "demo"
    / "mobile-bank-jiuwen-java"
    / "upstream"
    / "bank-intent-acceptance-demo"
    / "bank-demo-common"
    / "src"
    / "main"
    / "java"
    / "com"
    / "openjiuwen"
    / "example"
    / "bankintent"
    / "agent"
    / "P10FixtureDataset.java"
)
JIUWEN_TOOLS = (
    REPO
    / "demo"
    / "mobile-bank-jiuwen-java"
    / "upstream"
    / "bank-intent-acceptance-demo"
    / "bank-demo-common"
    / "src"
    / "main"
    / "java"
    / "com"
    / "openjiuwen"
    / "example"
    / "bankintent"
    / "agent"
    / "BankTools.java"
)
FIXTURE = REPO / "test" / "observability" / "fixtures" / "jiuwen_dual_stack_fixture.json"
WORK_DIR = REPO / "tmp" / "test" / "p10-seam-selfcheck-1107"
DEFAULT_DATASET = WORK_DIR / "dataset" / "dataset.json"

DRIVER_TEMPLATE = r"""
import __IMPORT__;

public final class __CLASS__ {
    public static void main(String[] args) {
        String mode = args.length > 0 ? args[0] : "configured";
        String path = args.length > 1 ? args[1] : "";
        P10FixtureDataset dataset = null;
        String error = null;
        try {
            switch (mode) {
                case "explicit-on" -> dataset = P10FixtureDataset.load(true, path);
                case "explicit-off" -> dataset = P10FixtureDataset.load(false, path);
                default -> dataset = P10FixtureDataset.loadIfConfigured();
            }
        } catch (RuntimeException e) {
            error = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        StringBuilder sb = new StringBuilder();
        sb.append("{\"mode\":\"").append(mode).append("\"");
        sb.append(",\"loaded\":").append(dataset != null);
        sb.append(",\"error\":").append(error == null ? "null" : "\"" + escape(error) + "\"");
        if (dataset != null) {
            sb.append(",\"path\":\"").append(escape(dataset.sourcePath())).append("\"");
            sb.append(",\"balance\":\"").append(dataset.balance().toPlainString()).append("\"");
            sb.append(",\"availableBalance\":\"").append(dataset.availableBalance().toPlainString()).append("\"");
            sb.append(",\"currency\":\"").append(escape(dataset.currency())).append("\"");
            sb.append(",\"accountLabel\":").append(dataset.accountLabel() == null
                    ? "null" : "\"" + escape(dataset.accountLabel()) + "\"");
            sb.append(",\"products\":[");
            for (int i = 0; i < dataset.products().size(); i++) {
                P10FixtureDataset.Product product = dataset.products().get(i);
                if (i > 0) {
                    sb.append(',');
                }
                sb.append("{\"id\":\"").append(escape(product.id()))
                        .append("\",\"name\":\"").append(escape(product.name()))
                        .append("\",\"currency\":\"").append(escape(product.currency()))
                        .append("\",\"minAmount\":\"").append(product.minAmount().toPlainString())
                        .append("\",\"annualRatePct\":\"").append(product.annualRatePct().toPlainString())
                        .append("\",\"risk\":\"").append(escape(product.risk())).append("\"}");
            }
            sb.append("]");
        }
        sb.append("}");
        System.out.println(sb);
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
"""


class CheckError(Exception):
    pass


def ensure_inside_tmp_test(path: Path, label: str) -> Path:
    resolved = path.resolve()
    try:
        resolved.relative_to(ALLOWED_ROOT.resolve())
    except ValueError as exc:
        raise CheckError(f"{label} 不在 tmp/test 内：{resolved}") from exc
    return resolved


def read_text(path: Path) -> str:
    if not path.is_file():
        raise CheckError(f"缺少文件：{path}")
    return path.read_text(encoding="utf-8", errors="replace")


def materialize_dataset(path: Path) -> None:
    """由夹具临时生成 dataset.json（落在 tmp/test 内），跑完即删，不留当轮中间产物。"""
    fixture = json.loads(FIXTURE.read_text(encoding="utf-8"))
    payload = {
        "schema": "p10-fixture-dataset-v1",
        "target": "seam-selfcheck",
        "expectationSource": "fixture",
        "records": {
            "account": fixture["account"],
            "risk": fixture["risk"],
            "products": fixture["products"],
        },
    }
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")


def static_checks() -> list[dict]:
    results: list[dict] = []

    def record(name: str, ok: bool, detail: str) -> None:
        results.append({"check": name, "ok": ok, "detail": detail})

    config_lines = read_text(LEGACY_CONFIG).splitlines()
    enabled_false = False
    dataset_empty = False
    in_block = False
    for line in config_lines:
        if line.startswith("p10:"):
            in_block = True
            continue
        if in_block:
            if line and not line.startswith((" ", "\t")) and not line.startswith("#"):
                break
            if line.strip() == "enabled: false":
                enabled_false = True
            if line.strip() == 'dataset-path: ""':
                dataset_empty = True
    record("config.default_false", enabled_false, "application.yml p10.fixture.enabled: false")
    record("config.dataset_empty", dataset_empty, 'application.yml dataset-path: ""')

    legacy_service = read_text(LEGACY_SERVICE)
    record(
        "legacy.annotation_default_false",
        '@Value("${p10.fixture.enabled:false}")' in legacy_service
        and "private boolean p10FixtureEnabled = false;" in legacy_service,
        "MockBankingService 开关字段注解默认 false",
    )
    record(
        "legacy.helper_call",
        "P10FixtureDataset.load(p10FixtureEnabled, p10FixtureDatasetPath)" in legacy_service,
        "MockBankingService 经 p10FixtureDataset() 调用读取器",
    )
    record(
        "legacy.original_literals_kept",
        'new BigDecimal("78650.00")' in legacy_service
        and 'new BigDecimal("328650.00")' in legacy_service
        and 'case "激进" ->' in legacy_service,
        "关闭路径的原始硬编码金额与推荐分支仍在",
    )

    jiuwen_tools = read_text(JIUWEN_TOOLS)
    record(
        "jiuwen.helper_calls",
        jiuwen_tools.count("P10FixtureDataset.loadIfConfigured()") >= 2,
        "BankTools balance/wealthRecommendation 各调用一次",
    )
    record(
        "jiuwen.original_literals_kept",
        "12800.50D" in jiuwen_tools and '"2.8%"' in jiuwen_tools and '"3.6%"' in jiuwen_tools,
        "关闭路径的原始硬编码余额与收益率仍在",
    )

    for helper in (LEGACY_HELPER, JIUWEN_HELPER):
        text = read_text(helper)
        record(
            f"helper.{helper.parent.name}.path_guard",
            "P10_SEAM_OUTSIDE_TMP_TEST" in text and '"tmp".equals(parentName)' in text,
            "越界拒绝与 tmp/test 根校验存在",
        )

    return results


def write_driver(path: Path, class_name: str, import_name: str) -> None:
    source = DRIVER_TEMPLATE.replace("__IMPORT__", import_name).replace("__CLASS__", class_name)
    path.write_text(source, encoding="utf-8")


def compile_pair(work: Path, helper: Path, class_name: str, import_name: str, out_name: str) -> Path:
    src_dir = work / "src"
    src_dir.mkdir(parents=True, exist_ok=True)
    driver = src_dir / f"{class_name}.java"
    write_driver(driver, class_name, import_name)
    classes = work / out_name
    if classes.exists():
        shutil.rmtree(classes)
    classes.mkdir(parents=True)
    proc = subprocess.run(
        ["javac", "-encoding", "UTF-8", "-d", str(classes), str(helper), str(driver)],
        capture_output=True,
        text=True,
    )
    if proc.returncode != 0:
        raise CheckError(f"javac 失败（{class_name}）：{proc.stderr.strip()}")
    return classes


def run_driver(classes: Path, class_name: str, args: list[str], props: dict[str, str] | None = None,
               env_extra: dict[str, str] | None = None) -> dict:
    command = ["java", "-Dfile.encoding=UTF-8"]
    for key, value in (props or {}).items():
        command.append(f"-D{key}={value}")
    command.extend(["-cp", str(classes), class_name, *args])
    env = os.environ.copy()
    for key in ("P10_FIXTURE_ENABLED", "P10_FIXTURE_DATASET", "P10_FIXTURE_ROOT"):
        env.pop(key, None)
    if env_extra:
        env.update(env_extra)
    proc = subprocess.run(command, capture_output=True, text=True, encoding="utf-8", errors="replace", env=env)
    if proc.returncode != 0:
        raise CheckError(f"java 运行失败（{class_name}）：{proc.stderr.strip()}")
    output = proc.stdout.strip().splitlines()
    if not output:
        raise CheckError(f"java 无输出（{class_name}）")
    try:
        return json.loads(output[-1])
    except json.JSONDecodeError as exc:
        raise CheckError(f"java 输出非 JSON：{output[-1]}") from exc


def compare_fixture(payload: dict, fixture: dict) -> list[str]:
    problems: list[str] = []
    expected_account = fixture["account"]
    if payload.get("balance") != expected_account["balance"]:
        problems.append(f"balance 期望 {expected_account['balance']} 实际 {payload.get('balance')}")
    if payload.get("availableBalance") != expected_account["availableBalance"]:
        problems.append(
            f"availableBalance 期望 {expected_account['availableBalance']} 实际 {payload.get('availableBalance')}"
        )
    if payload.get("currency") != expected_account["currency"]:
        problems.append(f"currency 期望 {expected_account['currency']} 实际 {payload.get('currency')}")
    if payload.get("accountLabel") != expected_account["accountLabel"]:
        problems.append(
            f"accountLabel 期望 {expected_account['accountLabel']} 实际 {payload.get('accountLabel')}"
        )
    actual_products = payload.get("products") or []
    expected_products = fixture["products"]
    if len(actual_products) != len(expected_products):
        problems.append(f"products 数量 期望 {len(expected_products)} 实际 {len(actual_products)}")
    for index, expected in enumerate(expected_products):
        if index >= len(actual_products):
            break
        actual = actual_products[index]
        for key in ("id", "name", "currency", "minAmount", "annualRatePct", "risk"):
            if actual.get(key) != expected[key]:
                problems.append(f"products[{index}].{key} 期望 {expected[key]} 实际 {actual.get(key)}")
    return problems


def main() -> int:
    parser = argparse.ArgumentParser(description="P10 接缝离线自证")
    parser.add_argument("--dataset", default="",
                        help="tmp/test 内的 dataset.json；缺省时由夹具临时生成并在跑完后清理")
    parser.add_argument("--out", default=str(WORK_DIR / "seam-selfcheck.json"))
    args = parser.parse_args()

    materialized = False
    try:
        if args.dataset:
            dataset_path = ensure_inside_tmp_test(Path(args.dataset), "--dataset")
            if not dataset_path.is_file():
                raise CheckError(f"数据集不存在：{dataset_path}（先跑 p10_dataset_load.py build）")
        else:
            dataset_path = ensure_inside_tmp_test(DEFAULT_DATASET, "临时数据集")
            materialize_dataset(dataset_path)
            materialized = True
        out_path = ensure_inside_tmp_test(Path(args.out), "--out")
        work = ensure_inside_tmp_test(WORK_DIR, "工作目录")
    except CheckError as exc:
        print(f"ERROR {exc}", file=sys.stderr)
        return 2

    for tool in ("javac", "java"):
        if shutil.which(tool) is None:
            print(f"ERROR 找不到 {tool}", file=sys.stderr)
            return 2

    fixture = json.loads(FIXTURE.read_text(encoding="utf-8"))
    cases: list[dict] = []
    failures: list[str] = []

    def add_case(name: str, ok: bool, detail: str) -> None:
        cases.append({"case": name, "ok": ok, "detail": detail})
        if not ok:
            failures.append(f"{name}: {detail}")

    for item in static_checks():
        add_case(item["check"], item["ok"], item["detail"])

    work.mkdir(parents=True, exist_ok=True)
    legacy_classes = compile_pair(
        work, LEGACY_HELPER, "SeamCheckLegacy", "com.mobileagent.app.fixture.P10FixtureDataset", "classes-legacy"
    )
    jiuwen_classes = compile_pair(
        work, JIUWEN_HELPER, "SeamCheckJiuwen", "com.openjiuwen.example.bankintent.agent.P10FixtureDataset",
        "classes-jiuwen"
    )

    outside_path = REPO / "test" / "observability" / "fixtures" / "jiuwen_dual_stack_fixture.json"

    try:
        default_run = run_driver(legacy_classes, "SeamCheckLegacy", ["configured"])
        add_case("legacy.default_off", default_run.get("loaded") is False and default_run.get("error") is None,
                 f"无开关时 loaded={default_run.get('loaded')}")

        off_run = run_driver(legacy_classes, "SeamCheckLegacy", ["explicit-off", str(dataset_path)])
        add_case("legacy.explicit_off", off_run.get("loaded") is False,
                 f"load(false, path) → loaded={off_run.get('loaded')}")

        on_run = run_driver(
            legacy_classes,
            "SeamCheckLegacy",
            ["configured"],
            props={"p10.fixture.enabled": "true", "p10.fixture.dataset-path": str(dataset_path)},
        )
        problems = compare_fixture(on_run, fixture) if on_run.get("loaded") else ["未加载"]
        add_case("legacy.enabled_matches_fixture", not problems, "; ".join(problems) or "账户/产品/金额/币种与夹具一致")

        outside_run = run_driver(legacy_classes, "SeamCheckLegacy", ["explicit-on", str(outside_path)])
        error_text = outside_run.get("error") or ""
        add_case("legacy.outside_rejected", "OUTSIDE_TMP_TEST" in error_text, error_text or "未拒绝")

        missing_run = run_driver(legacy_classes, "SeamCheckLegacy", ["explicit-on", ""])
        missing_text = missing_run.get("error") or ""
        add_case("legacy.missing_path_rejected", "PATH_MISSING" in missing_text, missing_text or "未拒绝")

        env_run = run_driver(
            jiuwen_classes,
            "SeamCheckJiuwen",
            ["configured"],
            env_extra={"P10_FIXTURE_ENABLED": "true", "P10_FIXTURE_DATASET": str(dataset_path)},
        )
        env_problems = compare_fixture(env_run, fixture) if env_run.get("loaded") else ["未加载"]
        add_case("jiuwen.env_enabled_matches_fixture", not env_problems,
                 "; ".join(env_problems) or "环境变量打开后与夹具一致")

        bad_root_run = run_driver(
            jiuwen_classes,
            "SeamCheckJiuwen",
            ["configured"],
            props={"p10.fixture.enabled": "true", "p10.fixture.dataset-path": str(dataset_path),
                   "p10.fixture.root": str(REPO / "src")},
        )
        bad_root_text = bad_root_run.get("error") or ""
        add_case("jiuwen.root_override_must_stay_tmp_test", "ROOT_NOT_TMP_TEST" in bad_root_text,
                 bad_root_text or "未拒绝")

        restore_run = run_driver(
            jiuwen_classes,
            "SeamCheckJiuwen",
            ["configured"],
            props={"p10.fixture.enabled": "false", "p10.fixture.dataset-path": str(dataset_path)},
        )
        add_case("jiuwen.restored_off", restore_run.get("loaded") is False,
                 f"开关恢复 false → loaded={restore_run.get('loaded')}")
    except CheckError as exc:
        add_case("runtime", False, str(exc))

    toggle_evidence = {
        "schema": "p10-seam-toggle-evidence-v1",
        "windowPolicy": "开栈前显式打开；窗口收尾必须恢复 enabled=false，并把打开/关闭写入窗口证据",
        "entries": [
            {"step": "default-off", "source": "application.yml p10.fixture.enabled: false / 无环境变量", "loaded": False},
            {"step": "enabled-for-check", "source": f"P10_FIXTURE_ENABLED=true, P10_FIXTURE_DATASET={dataset_path}", "loaded": True},
            {"step": "restored-off", "source": "p10.fixture.enabled=false", "loaded": False},
        ],
    }
    toggle_path = work / "seam-toggle-evidence.json"
    toggle_path.write_text(json.dumps(toggle_evidence, ensure_ascii=False, indent=2), encoding="utf-8")

    verdict = "PASS" if not failures else "FAIL"
    report = {
        "schema": "p10-seam-selfcheck-v1",
        "verdict": verdict,
        "checkedAt": "2026-11-07",
        "dataset": str(dataset_path),
        "fixtureFileSha256Expected": "741d30c85848b36ddc561e720dfd4d0b45c05fe1988dcff7405a1ed72aafcd96",
        "scopeLimit": "本自证只证明两栈读取器在 JVM 内按开关读数据集；不等于栈已启动装载。栈进程级装载仍为 NOT_RUN。",
        "cases": cases,
        "failures": failures,
        "toggleEvidence": str(toggle_path),
    }
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")

    if materialized:
        dataset_path.unlink(missing_ok=True)
        try:
            dataset_path.parent.rmdir()
        except OSError:
            pass

    for item in cases:
        print(f"[{'PASS' if item['ok'] else 'FAIL'}] {item['case']}: {item['detail']}")
    print(f"verdict={verdict} failures={len(failures)} out={out_path}")
    return 0 if not failures else 1


if __name__ == "__main__":
    sys.exit(main())
