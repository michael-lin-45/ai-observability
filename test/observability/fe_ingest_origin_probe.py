"""前端埋点 → 观测平台 的在线探针（合成计划 §5-①）。

现场症状：手机银行页面（127.0.0.1:5173）里 track.ts 的 POST /obs-api/api/v1/public/business-events
连续 403，导致「浏览器动作 → 平台入库」这一条 FE 腿无法签收。

三条腿各自回答一个问题，缺任何一条都不算归因完成：
  ① browser-origin  —— 带页面自身 Origin 的请求经 Vite 同源代理打到平台，结果如何；
  ② no-origin        —— 同一 URL、同一身体但不带 Origin（机器请求形态）能否入库；
  ③ foreign-origin   —— 直连 9090 用一个外来 Origin，平台守卫是否仍然拒绝（反向控制，
                        防止有人为了绿灯把 app.cors.allowed-origins 调宽或关掉守卫）。

判定与取数分开：check_* 是纯函数，由 fe_ingest_origin_probe_contract_test.py 离线证明；
collect_* 才真的发 HTTP。探针只写合成数据（eventId 带 evt-probe-cors- 前缀、sessionId 带
probe-cors- 前缀），落在本机自有观测库的 business_events 表，不碰账号库、不改任何制品。

用法：
    python test/observability/fe_ingest_origin_probe.py
    python test/observability/fe_ingest_origin_probe.py --proxy-url http://127.0.0.1:5173/obs-api \\
        --direct-url http://127.0.0.1:9090 --run-stamp 20261017a
退出码 0=三条腿全满足，1=有腿不满足（判据原文随行走）。
"""
from __future__ import annotations

import argparse
import json
import sys
import time
import urllib.error
import urllib.request

UI_ORIGIN = "http://127.0.0.1:5173"
FOREIGN_ORIGIN = "http://probe.invalid:65000"
PROXY_URL = "http://127.0.0.1:5173/obs-api/api/v1/public/business-events"
DIRECT_URL = "http://127.0.0.1:9090/api/v1/public/business-events"
EVENT_TYPE = "mbank_page_view"


def build_probe_body(event_id: str) -> dict:
    """构造一条满足 PublicBusinessEventValidator 的合成 page_view。"""
    return {
        "eventId": event_id,
        "sessionId": "probe-cors-" + event_id.replace("evt-probe-cors-", ""),
        "traceId": None,
        "userId": "PROBE_FE_CORS",
        "agent": "bankAssistant",
        "eventType": EVENT_TYPE,
        "cardType": None,
        "source": "probe-fe-cors",
        "channel": "app",
        "page": "probe-cors",
        "durationMs": None,
        "result": None,
        "appVersion": "probe",
        "endpoint": None,
        "ts": time.strftime("%Y-%m-%dT%H:%M:%S.000Z", time.gmtime()),
    }


def parse_envelope_code(text):
    """从响应体取业务 code；取不到返回 None（不得当成 0）。"""
    if not text:
        return None
    try:
        payload = json.loads(text)
    except (ValueError, TypeError):
        return None
    if not isinstance(payload, dict):
        return None
    code = payload.get("code")
    return code if isinstance(code, int) else None


def check_browser_origin(status, text):
    """判据①：代理腿必须落到平台（HTTP 200/202 且 envelope code=0）。"""
    if status is None or text is None:
        return False, "①代理腿无响应，未测到"
    if status == 403:
        return False, "①代理腿 403（来源守卫拒绝，埋点写不进平台）：" + (text[:60] or "空体")
    if status not in (200, 202):
        code = parse_envelope_code(text)
        tag = "" if code is None else " code=%s" % code
        return False, "①代理腿 HTTP %s%s，非 200/202：%s" % (status, tag, (text or "")[:60])
    code = parse_envelope_code(text)
    if code is None:
        return False, "①代理腿 HTTP %s 但响应体无 code 字段，未确认入库" % status
    if code != 0:
        return False, "①代理腿 envelope code=%s（%s）" % (code, text[:60])
    return True, "①代理腿 HTTP %s code=0（%s）" % (status, _message(text))


def check_no_origin_baseline(status):
    """判据②：不带 Origin 的机器请求应本来就通；若这里也 403，则是整条写路径坏，不是来源问题。"""
    if status is None:
        return False, "②无 Origin 基线腿无响应，未测到"
    if status == 403:
        return False, "②无 Origin 也 403 ⇒ 整条写路径坏，不能归因到来源守卫"
    if status in (200, 202):
        return True, "②无 Origin 基线 HTTP %s ⇒ 写路径本身可用" % status
    return False, "②无 Origin 基线 HTTP %s，非 200/202" % status


def check_foreign_origin_guard(status):
    """判据③反向控制：外来 Origin 直连 9090 必须仍被拒（403）。"""
    if status is None:
        return False, "③外来 Origin 腿无响应，未测到"
    if status == 403:
        return True, "③外来 Origin 仍被 403 拒绝 ⇒ 平台来源守卫没被放宽"
    return False, "③外来 Origin 得到 HTTP %s ⇒ 来源守卫被放宽或关闭，本次改动不可接受" % status


def _message(text):
    try:
        payload = json.loads(text)
    except (ValueError, TypeError):
        return "?"
    return payload.get("message", "?") if isinstance(payload, dict) else "?"


def post_json(url: str, body: dict, origin=None, timeout: float = 10.0):
    """发一次 POST，返回 (status, text)。连不上返回 (None, None)。"""
    data = json.dumps(body).encode("utf-8")
    headers = {"Content-Type": "application/json"}
    if origin:
        headers["Origin"] = origin
    request = urllib.request.Request(url, data=data, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return response.status, response.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read().decode("utf-8", "replace")
    except Exception as exc:  # noqa: BLE001 - 探针要把连不上如实报成未测到
        return None, None


def summarize(rows):
    """全部腿通过才算通过；空清单不算通过。"""
    if not rows:
        return False
    return all(ok for _name, ok, _reason in rows)


def run(proxy_url: str, direct_url: str, run_stamp: str):
    rows = []
    body_a = build_probe_body("evt-probe-cors-%s-a" % run_stamp)
    status, text = post_json(proxy_url, body_a, origin=UI_ORIGIN)
    rows.append(("browser-origin", *check_browser_origin(status, text)[:2]))
    print("   POST %s  Origin=%s -> %s" % (proxy_url, UI_ORIGIN, status))

    body_b = build_probe_body("evt-probe-cors-%s-b" % run_stamp)
    status_no, _text_no = post_json(direct_url, body_b, origin=None)
    rows.append(("no-origin-baseline", *check_no_origin_baseline(status_no)))
    print("   POST %s  (无 Origin) -> %s" % (direct_url, status_no))

    body_c = build_probe_body("evt-probe-cors-%s-c" % run_stamp)
    status_foreign, _text_foreign = post_json(direct_url, body_c, origin=FOREIGN_ORIGIN)
    rows.append(("foreign-origin-guard", *check_foreign_origin_guard(status_foreign)))
    print("   POST %s  Origin=%s -> %s" % (direct_url, FOREIGN_ORIGIN, status_foreign))

    for name, ok, reason in rows:
        print("   %-22s %s  %s" % (name, "PASS" if ok else "FAIL", reason))
    return rows


def main(argv=None):
    parser = argparse.ArgumentParser(description="前端埋点入库来源探针")
    parser.add_argument("--proxy-url", default=PROXY_URL)
    parser.add_argument("--direct-url", default=DIRECT_URL)
    parser.add_argument("--run-stamp", default=time.strftime("%Y%m%d%H%M%S"))
    args = parser.parse_args(argv)
    rows = run(args.proxy_url, args.direct_url, args.run_stamp)
    ok = summarize(rows)
    print("RESULT %s" % ("PASS" if ok else "FAIL"))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
