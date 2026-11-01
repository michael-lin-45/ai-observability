#!/usr/bin/env python3
"""AI 洞察遗留整改 · DIAG-06 故障轮驱动（M125-T12 / 1022 §14.5）。

对一个**独立自有 Collector**（collector-diag06-fault.yaml，validate 必须通过）执行：
  1) 故障输入：携带 diag.fault=int-fail 标记的 span → 运行时 Int() 转换异常（propagate）；
  2) 正常对照：无标记 span → 照常主链；
  3) 断言：错误如实记录（非 2xx + collector 日志 + collector 存活）、
     诊断副本不残留未脱敏载荷、主链文件含对照、对照仍 200。

只读本机文件与本地端口，不连数据库，不写生产数据。
退出码：0 = 全部断言通过；1 = 有断言失败；2 = 输入/环境错误。

运行：python diag06-fault-round.py --collector <otelcol> --config <fault.yaml> \
        --evidence-dir <dir> [--port 14318] [--health 19565]
"""

import argparse
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request

FAULT_MARKER = "int-fail"
CONTROL_MARKER = "control-ok"


def new_id(length):
    return "".join(random.choice("0123456789abcdef") for _ in range(length))


def attr(key, value):
    return {"key": key, "value": {"stringValue": value}}


def build_span_payload(marker_value, payload_value):
    span = {
        "traceId": new_id(32),
        "spanId": new_id(16),
        "name": "diag06-fault-probe",
        "kind": 2,
        "startTimeUnixNano": str(int(time.time() * 1_000_000_000)),
        "endTimeUnixNano": str(int(time.time() * 1_000_000_000) + 1_000_000),
        "attributes": [
            attr("diag.fault", marker_value),
            attr("diag.fault.payload", payload_value),
            attr("ai.metric.id", "AGT-001"),
        ],
        "events": [],
        "links": [],
        "status": {"code": 1},
    }
    return {"resourceSpans": [{
        "resource": {"attributes": [attr("service.name", "diag06-fault")]},
        "scopeSpans": [{"scope": {"name": "diag06-fault-probe", "version": "1.0.0"},
                        "spans": [span]}],
    }]}


def open_no_proxy():
    return urllib.request.build_opener(urllib.request.ProxyHandler({}))


def post_json(opener, url, payload):
    data = json.dumps(payload).encode("utf-8")
    request = urllib.request.Request(url, data=data, method="POST",
                                     headers={"Content-Type": "application/json"})
    try:
        with opener.open(request, timeout=10) as response:
            return response.status, response.read().decode("utf-8", "replace")[:200]
    except urllib.error.HTTPError as error:
        return error.code, error.read().decode("utf-8", "replace")[:200]


def wait_health(opener, health_url, timeout_seconds):
    deadline = time.time() + timeout_seconds
    while time.time() < deadline:
        try:
            with opener.open(health_url, timeout=3) as response:
                if response.status == 200:
                    return True
        except Exception:
            pass
        time.sleep(0.5)
    return False


def read_json_array(path, notes, label):
    """R126-08 严格读取：file exporter NDJSON——缺文件/坏行记入 notes（调用方 FAIL），绝不静默吞。"""
    if not os.path.exists(path):
        notes.append("%s: missing file %s" % (label, os.path.basename(path)))
        return []
    documents = []
    saw_content = False
    with open(path, "r", encoding="utf-8", errors="replace") as handle:
        for number, line in enumerate(handle, 1):
            line = line.strip()
            if not line:
                continue
            saw_content = True
            try:
                documents.append(json.loads(line))
            except json.JSONDecodeError as failure:
                notes.append("%s: bad NDJSON line %d (%s)" % (label, number, str(failure)[:80]))
    if not saw_content:
        notes.append("%s: empty/blank file %s" % (label, os.path.basename(path)))
    return documents


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--collector", default="otelcol-contrib")
    parser.add_argument("--config", required=True)
    parser.add_argument("--evidence-dir", required=True)
    parser.add_argument("--port", default="14318")
    parser.add_argument("--health-port", default="19565")
    parser.add_argument("--wait-seconds", type=float, default=4.0)
    parser.add_argument("--result", default=None)
    args = parser.parse_args()

    os.makedirs(args.evidence_dir, exist_ok=True)
    collector_log_path = os.path.join(args.evidence_dir, "collector-diag06-fault.log")
    collector_log = open(collector_log_path, "wb")
    opener = open_no_proxy()
    endpoint = "http://127.0.0.1:" + args.port
    health_url = "http://127.0.0.1:" + args.health_port + "/"

    process = None
    checks = []

    def check(case_id, leg_id, detail, ok, actual="", expected="", status=None):
        resolved = status or ("PASS" if ok else "FAIL")
        checks.append({"case": case_id, "legId": leg_id, "status": resolved,
                       "detail": detail, "expected": expected, "actual": actual})
        return ok

    fault_payload_value = "not-a-number-" + new_id(8)
    try:
        # 1) validate：YAML 必须合法（YAML 错误不能替代运行时故障）
        validate = subprocess.run(
            [args.collector, "validate", "--config", args.config],
            capture_output=True, text=True, timeout=60)
        validate_ok = validate.returncode == 0
        checks.append({"case": "AIC-DIAG-06", "legId": "fault-config-validate",
                       "status": "PASS" if validate_ok else "FAIL",
                       "detail": "fault config validate exit=%d" % validate.returncode,
                       "expected": "exit=0", "actual": validate.stderr[-300:]})
        if not validate_ok:
            print(json.dumps({"checks": checks, "verdict": "FAIL"}, ensure_ascii=False))
            return 1

        # 2) 启动自有 collector（本轮自有进程；PID 记入证据）
        env = dict(os.environ)
        env["AIC_EVIDENCE_DIR"] = os.path.abspath(args.evidence_dir)
        env["NO_PROXY"] = "127.0.0.1,localhost"
        process = subprocess.Popen([args.collector, "--config", args.config],
                                   stdout=collector_log, stderr=subprocess.STDOUT, env=env)
        collector_pid = process.pid
        ready = wait_health(opener, health_url, 30)
        checks.append({"case": "AIC-DIAG-06", "legId": "fault-collector-ready",
                       "status": "PASS" if ready else "FAIL",
                       "detail": "collector pid=%d health ready=%s" % (collector_pid, ready),
                       "expected": "health 200", "actual": str(ready)})
        if not ready:
            process.destroyForcibly()
            print(json.dumps({"checks": checks, "verdict": "FAIL"}, ensure_ascii=False))
            return 1

        # 3) 故障输入：运行时 Int() 异常 → 响应必须非 2xx（错误如实记录）
        fault_status, fault_body = post_json(
            opener, endpoint + "/v1/traces", build_span_payload(FAULT_MARKER, fault_payload_value))
        fault_error_recorded = fault_status >= 400
        checks.append({"case": "AIC-DIAG-06", "legId": "runtime-error-recorded",
                       "status": "PASS" if fault_error_recorded else "FAIL",
                       "detail": "fault input http=%d body=%s" % (fault_status, fault_body),
                       "expected": ">=400", "actual": str(fault_status)})

        # 4) 正常对照：无标记 span → 200/202（主链影响可核）
        control_status, _ = post_json(
            opener, endpoint + "/v1/traces", build_span_payload(CONTROL_MARKER, "control-payload"))
        control_ok = control_status in (200, 202)
        checks.append({"case": "AIC-DIAG-06", "legId": "control-input-intact",
                       "status": "PASS" if control_ok else "FAIL",
                       "detail": "control input http=%d" % control_status,
                       "expected": "200/202", "actual": str(control_status)})

        # 5) collector 存活（contained：运行时错误不崩进程）
        time.sleep(args.wait_seconds)
        alive = process.isAlive() if hasattr(process, "isAlive") else process.poll() is None
        contained = check("AIC-DIAG-06", "collector-contained", "collector alive after runtime error",
                          alive, "pid=%d" % collector_pid, expected="alive")

        # 6) 排空后读证据文件（R126-08 严格读取：缺文件/坏 NDJSON 显式 FAIL，不折成空数组）
        time.sleep(2)
        strict_notes = []
        diag_documents = read_json_array(os.path.join(args.evidence_dir, "diag06-diag.json"), strict_notes, "diag")
        main_documents = read_json_array(os.path.join(args.evidence_dir, "diag06-main.json"), strict_notes, "main")
        strict_ok = not strict_notes
        checks.append({"case": "AIC-DIAG-06", "legId": "evidence-files-strict",
                       "status": "PASS" if strict_ok else "FAIL",
                       "detail": "; ".join(strict_notes) if strict_notes else "both files present, valid NDJSON",
                       "expected": "files exist, parse clean", "actual": "; ".join(strict_notes) or "clean"})
        diag_text = json.dumps(diag_documents, ensure_ascii=False)
        main_text = json.dumps(main_documents, ensure_ascii=False)

        # 7) 诊断副本：故障 span 不落盘（诊断转换失败被 propagate 丢弃）→ 无泄漏
        no_leak = fault_payload_value not in diag_text
        checks.append({"case": "AIC-DIAG-06", "legId": "no-ungoverned-leak",
                       "status": "PASS" if no_leak else "FAIL",
                       "detail": "diag copy leak=%s" % (not no_leak),
                       "expected": "payload absent（诊断转换失败不落不安全副本）",
                       "actual": "leak" if not no_leak else "absent"})

        # 8) 主链：故障 span 照常处理（主链 processors 干净）+ 对照在位
        fault_in_main = fault_payload_value in main_text
        control_in_main = CONTROL_MARKER in main_text or "control-payload" in main_text
        main_intact = fault_in_main and control_in_main
        checks.append({"case": "AIC-DIAG-06", "legId": "main-chain-impact-accounted",
                       "status": "PASS" if main_intact else "FAIL",
                       "detail": "fault span in main=%s control present=%s"
                                 % (fault_in_main, control_in_main),
                       "expected": "fault processed by intact main + control present",
                       "actual": "fault_in_main=%s control_in_main=%s"
                                 % (fault_in_main, control_in_main)})

        # 9) collector 日志含运行时错误证据
        collector_log.flush()
        with open(collector_log_path, "rb") as handle:
            log_text = handle.read().decode("utf-8", "replace")
        error_logged = ("fault" in log_text.lower() or "invalid" in log_text.lower()
                        or "error" in log_text.lower())
        checks.append({"case": "AIC-DIAG-06", "legId": "error-logged",
                       "status": "PASS" if error_logged else "FAIL",
                       "detail": "runtime error visible in collector log",
                       "expected": "error evidence", "actual": "found" if error_logged else "absent"})

        verdict = "PASS" if all(c["status"] == "PASS" for c in checks) else "FAIL"
        summary = {"case": "AIC-DIAG-06", "verdict": verdict,
                   "exitCode": 0 if verdict == "PASS" else 1,
                   "checks": checks,
                   "faultPayloadValue": fault_payload_value,
                   "collectorPid": collector_pid}
        destination = args.result or os.path.join(args.evidence_dir, "diag06-fault-result.json")
        with open(destination, "w", encoding="utf-8") as handle:
            json.dump(summary, handle, ensure_ascii=False, indent=2)
        for check_item in checks:
            print("%-8s %-28s %s" % (check_item["status"], check_item["legId"],
                                     check_item["detail"]))
        print("verdict=%s" % verdict)
        return 0 if verdict == "PASS" else 1
    finally:
        if process is not None:
            process.terminate()
            try:
                process.wait(15)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait(10)
        collector_log.close()


if __name__ == "__main__":
    sys.exit(main())
