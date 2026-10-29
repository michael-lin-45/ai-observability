"""AR-04 返修前的宽松判据（反证用，**不是**逐字复原的历史代码）。

用途：`test_probe_auth_contract.py --baseline` 会把下面四个函数装回 probe_auth，
再用同一批断言跑一遍。若断言真的在「读证据」，这批用例就必然变红；若装回旧判据
以后仍然全绿，说明断言只是在描述现状、抓不住回归。

四个回退点对应 AR-04 点出的误绿：
  1. `ingest_verdict`   —— 只看 HTTP 状态，不看 parsed / quarantined / failed / partial，
                           于是 parsed=0、quarantined≠0、缺 failed、partial=true、
                           204、无计数对象 全部误绿。
  2. `query_metric_window` —— 不带 CSRF 头、step 发 1m，于是指标查询被安全链拒掉，
                           而「有桶」这件事根本观察不到。
  3. `session_revoked`  —— 只要不是 200 就算已回收，于是旧会话 HTTP 500 误绿。
  4. `series_is_available` —— 任何状态都算可用，于是 NO_DATA 误绿。
"""

import time


def legacy_ingest_verdict(module, signal, status, text):
    """HTTP 200/204 即算摄取成功（返修前的口径）。"""
    if status in (200, 204):
        return True, {"http": status, "reason": "legacy: any 200/204 was accepted"}
    return False, {"http": status, "reason": "legacy: not 200/204"}


def legacy_query_metric_window(module, opener, base, timeout_seconds=0.0, interval=5.0, window=None):
    """不带 CSRF、step=1m、只尝试一次（返修前的口径）。"""
    now = time.time()
    bounds = window or {}
    body = {
        "metricIds": [module.CANONICAL_METRIC_ID],
        "from": bounds.get("from") or time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(now - 1800)),
        "to": bounds.get("to") or time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(now - 120)),
        "step": "1m",
        "systemKey": "mbank-demo",
    }
    status, text, _ = module.call(opener, "POST", base + "/api/v1/metrics/query/batch", body, {})
    data = module.data_of(text)
    series = data.get(module.CANONICAL_METRIC_ID) if isinstance(data, dict) else None
    return {"http": status, "businessCode": module.error_code(text), "series": series,
            "csrfHttp": None, "csrfToken": False, "attempts": 1, "body": text[:300],
            "window": bounds}


def legacy_session_revoked(module, status, text):
    """不是 200 就算旧会话已回收（返修前的口径：500 也算）。"""
    return status != 200


def legacy_series_is_available(module, state):
    """任何状态都算可用（返修前的口径：NO_DATA 也算健康）。"""
    return True


def legacy_summarize(module, results):
    """整轮结论先看 BLOCKED（返修前的口径）。

    后果：已经抓到明确断言失败时，只要同时有一条 BLOCKED，整轮就被洗成「环境没准备好」。
    """
    counts = {}
    for item in results:
        counts[item["status"]] = counts.get(item["status"], 0) + 1
    if counts.get("BLOCKED"):
        return "BLOCKED", counts, 2
    if counts.get("FAIL"):
        return "FAIL", counts, 1
    return "PASS", counts, 0


def apply(module):
    """把四个旧判据装到已导入的 probe_auth 模块上。"""
    module.ingest_verdict = lambda signal, status, text: legacy_ingest_verdict(
        module, signal, status, text)
    module.query_metric_window = lambda opener, base, timeout_seconds=0.0, interval=5.0, window=None: \
        legacy_query_metric_window(module, opener, base, timeout_seconds, interval, window)
    module.session_revoked = lambda status, text: legacy_session_revoked(module, status, text)
    module.series_is_available = lambda state: legacy_series_is_available(module, state)
    module.summarize = lambda results: legacy_summarize(module, results)
