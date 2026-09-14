#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
手机银行客户端埋点播种脚本 (client_event_seed.py)

默认行为: 转发到 business_seed.py 的同一会话流水线
（进页 → 快捷点击 → 提问 → Agent → 客户端耗时 → 点赞/转人工）。

孤立补点（不调 Agent、会话对不上真实对话）仅用于接口连通性调试:
    python client_event_seed.py --orphan
    python client_event_seed.py --orphan --ids CLK-T,HUM-BAR
"""

import argparse
import json
import os
import random
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

try:
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
except Exception:
    pass

DEFAULT_EVENTS = "http://127.0.0.1:9090/api/v1/business-events"
_OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))

# (event_type, extra) extra 为 dict 或 None
# page / cardType / source / result / durationMs 按后端 40002 必填

def ev(event_type, **extra):
    return (event_type, extra or None)


# 结构: (case_id, 分类, 标题, [事件])
CASES = [
    ("PV-CHAT", "页面", "打开对话 Tab",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="chat"),
      ev("mbank_online_heartbeat")]),
    ("PV-TABS", "页面", "切换转账/理财/账户 Tab",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="chat"),
      ev("mbank_page_view", page="transfer"),
      ev("mbank_page_view", page="wealth"),
      ev("mbank_page_view", page="account")]),
    ("CLK-T", "点击", "转账页快捷办理",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="transfer"),
      ev("mbank_card_click", cardType="transfer")]),
    ("CLK-W", "点击", "理财页快捷办理",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="wealth"),
      ev("mbank_card_click", cardType="wealth")]),
    ("CLK-A", "点击", "账户页快捷办理",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="account"),
      ev("mbank_card_click", cardType="account")]),
    ("ASK-OK", "提问", "提问并完成一轮客户端计时",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="chat"),
      ev("mbank_question_submit"),
      ev("mbank_turn_client_timing", durationMs=1280, result="completed",
         endpoint="/api/bank/chat"),
      ev("mbank_session_complete")]),
    ("ASK-CANCEL", "提问", "用户中途取消（会话中断率）",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="chat"),
      ev("mbank_question_submit"),
      ev("mbank_turn_client_timing", durationMs=420, result="cancelled",
         endpoint="/api/bank/chat")]),
    ("ASK-ERR", "提问", "客户端请求失败",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="chat"),
      ev("mbank_question_submit"),
      ev("mbank_turn_client_timing", durationMs=8600, result="error",
         endpoint="/api/bank/chat")]),
    ("HUM-BAR", "转人工", "对话栏转人工",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="chat"),
      ev("mbank_human_click", source="chat_bar")]),
    ("HUM-MENU", "转人工", "卡片菜单转人工",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="chat"),
      ev("mbank_human_click", source="card_menu")]),
    ("HUM-TO", "转人工", "超时转人工",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="chat"),
      ev("mbank_human_click", source="timeout")]),
    ("JOURNEY", "旅程", "理财引导完整路径（PV+点击+提问+完成）",
     [ev("mbank_session_start"),
      ev("mbank_online_heartbeat"),
      ev("mbank_page_view", page="chat"),
      ev("mbank_page_view", page="wealth"),
      ev("mbank_card_click", cardType="wealth"),
      ev("mbank_question_submit"),
      ev("mbank_turn_client_timing", durationMs=2100, result="completed",
         endpoint="/api/bank/chat"),
      ev("mbank_session_complete")]),
    ("SUG-UI", "提示问", "首页与回答后提示问曝光/点击",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="chat"),
      ev("mbank_suggestion_impression", page="home", suggestionId="prompt-home-0",
         exposureId="exp-home-0", position=0),
      ev("mbank_suggestion_impression", page="home", suggestionId="prompt-home-1",
         exposureId="exp-home-1", position=1),
      ev("mbank_suggestion_impression", page="home", suggestionId="prompt-home-2",
         exposureId="exp-home-2", position=2),
      ev("mbank_suggestion_impression", page="home", suggestionId="prompt-home-3",
         exposureId="exp-home-3", position=3),
      ev("mbank_suggestion_click", page="home", suggestionId="prompt-home-2",
         exposureId="exp-home-2", position=2),
      ev("mbank_question_submit", turnId="turn-home-1", searchId="turn-home-1"),
      ev("mbank_answer_presented", turnId="turn-home-1", answerId="turn-home-1",
         answerStatus="COMPLETED", presentationVersion=1, page="chat",
         source="client_event_seed"),
      ev("mbank_turn_outcome", turnId="turn-home-1", result="completed"),
      ev("mbank_suggestion_impression", page="post-answer",
         suggestionId="prompt-post-0", exposureId="exp-post-0", position=0),
      ev("mbank_suggestion_impression", page="post-answer",
         suggestionId="prompt-post-1", exposureId="exp-post-1", position=1),
      ev("mbank_suggestion_impression", page="post-answer",
         suggestionId="prompt-post-2", exposureId="exp-post-2", position=2),
      ev("mbank_suggestion_impression", page="post-answer",
         suggestionId="prompt-post-3", exposureId="exp-post-3", position=3),
      ev("mbank_suggestion_click", page="post-answer", suggestionId="prompt-post-1",
         exposureId="exp-post-1", position=1),
      ev("mbank_session_complete")]),
    ("CARD-OPEN", "结果卡", "搜索结果卡曝光与普通打开点击",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="chat"),
      ev("mbank_question_submit", turnId="turn-card-open", searchId="search-card-open"),
      ev("mbank_answer_presented", turnId="turn-card-open", answerId="turn-card-open",
         answerStatus="COMPLETED", presentationVersion=1, page="chat",
         source="client_event_seed"),
      ev("mbank_result_card_impression", turnId="turn-card-open",
         searchId="search-card-open", cardId="card-product-a",
         exposureId="exp-product-a", cardType="WEALTH_PRODUCT", position=0),
      ev("mbank_result_card_impression", turnId="turn-card-open",
         searchId="search-card-open", cardId="card-product-b",
         exposureId="exp-product-b", cardType="WEALTH_PRODUCT", position=1),
      ev("mbank_result_card_click", turnId="turn-card-open",
         searchId="search-card-open", cardId="card-product-a",
         exposureId="exp-product-a", cardType="WEALTH_PRODUCT", actionType="open"),
      ev("mbank_session_complete")]),
    ("FLOW-ACCEPT", "业务漏斗", "理财购买引导并受理",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="chat"),
      ev("mbank_question_submit", turnId="turn-search-accept", searchId="search-accept"),
      ev("mbank_answer_presented", turnId="turn-search-accept",
         answerId="turn-search-accept", answerStatus="COMPLETED",
         presentationVersion=1, page="chat", source="client_event_seed"),
      ev("mbank_result_card_impression", turnId="turn-search-accept",
         searchId="search-accept", cardId="card-accept", exposureId="exp-accept",
         cardType="WEALTH_PRODUCT", position=0),
      ev("mbank_result_card_click", turnId="turn-search-accept",
         searchId="search-accept", cardId="card-accept", exposureId="exp-accept",
         cardType="WEALTH_PRODUCT", actionType="primary_action"),
      ev("mbank_question_submit", turnId="turn-flow-accept", searchId="search-accept"),
      ev("mbank_business_flow_started", turnId="turn-flow-accept",
         searchId="search-accept", cardId="card-accept", flowId="flow-accept",
         businessType="WEALTH_PURCHASE"),
      ev("mbank_question_submit", turnId="turn-confirm-accept", searchId="search-accept"),
      ev("mbank_business_flow_completed", turnId="turn-confirm-accept",
         searchId="search-accept", cardId="card-accept", flowId="flow-accept",
         businessType="WEALTH_PURCHASE", result="ACCEPTED"),
      ev("mbank_session_complete")]),
    ("FLOW-SUCCESS", "业务漏斗", "转账办理引导并成功",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="chat"),
      ev("mbank_question_submit", turnId="turn-search-success", searchId="search-success"),
      ev("mbank_result_card_impression", turnId="turn-search-success",
         searchId="search-success", cardId="card-success", exposureId="exp-success",
         cardType="TRANSFER_ACTION", position=0),
      ev("mbank_result_card_click", turnId="turn-search-success",
         searchId="search-success", cardId="card-success", exposureId="exp-success",
         cardType="TRANSFER_ACTION", actionType="primary_action"),
      ev("mbank_question_submit", turnId="turn-flow-success", searchId="search-success"),
      ev("mbank_business_flow_started", turnId="turn-flow-success",
         searchId="search-success", cardId="card-success", flowId="flow-success",
         businessType="TRANSFER"),
      ev("mbank_question_submit", turnId="turn-confirm-success", searchId="search-success"),
      ev("mbank_business_flow_completed", turnId="turn-confirm-success",
         searchId="search-success", cardId="card-success", flowId="flow-success",
         businessType="TRANSFER", result="SUCCESS"),
      ev("mbank_session_complete")]),
    ("FLOW-FAIL", "业务漏斗", "卡片点击后依赖失败且未进入办理",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="chat"),
      ev("mbank_question_submit", turnId="turn-search-fail", searchId="search-fail"),
      ev("mbank_result_card_impression", turnId="turn-search-fail",
         searchId="search-fail", cardId="card-fail", exposureId="exp-fail",
         cardType="WEATHER_SERVICE", position=0),
      ev("mbank_result_card_click", turnId="turn-search-fail",
         searchId="search-fail", cardId="card-fail", exposureId="exp-fail",
         cardType="WEATHER_SERVICE", actionType="primary_action"),
      ev("mbank_turn_outcome", turnId="turn-search-fail", result="fallback",
         outcomeReason="DEPENDENCY_UNAVAILABLE"),
      ev("mbank_session_complete")]),
    ("QLT-MIX", "质量", "拒答失败分类与同轮最新结果",
     [ev("mbank_session_start"),
      ev("mbank_page_view", page="chat"),
      ev("mbank_question_submit", turnId="turn-weather"),
      ev("mbank_turn_outcome", turnId="turn-weather", result="fallback",
         outcomeReason="DEPENDENCY_UNAVAILABLE"),
      ev("mbank_question_submit", turnId="turn-handoff"),
      ev("mbank_turn_outcome", turnId="turn-handoff", result="fallback",
         outcomeReason="DEPENDENCY_UNAVAILABLE"),
      ev("mbank_question_submit", turnId="turn-outscope"),
      ev("mbank_turn_outcome", turnId="turn-outscope", result="fallback",
         outcomeReason="OUT_OF_SCOPE"),
      ev("mbank_question_submit", turnId="turn-upstream"),
      ev("mbank_turn_outcome", turnId="turn-upstream", result="error",
         outcomeReason="UPSTREAM_ERROR"),
      ev("mbank_question_submit", turnId="turn-chat"),
      ev("mbank_turn_outcome", turnId="turn-chat", result="chitchat"),
      ev("mbank_question_submit", turnId="turn-latest"),
      ev("mbank_turn_outcome", turnId="turn-latest", result="error",
         outcomeReason="UPSTREAM_ERROR"),
      ev("mbank_turn_outcome", turnId="turn-latest", result="completed"),
      ev("mbank_session_complete")]),
]

CATEGORY_ORDER = {
    "页面": 0,
    "点击": 1,
    "提问": 2,
    "转人工": 3,
    "旅程": 4,
    "提示问": 5,
    "结果卡": 6,
    "业务漏斗": 7,
    "质量": 8,
}


def balanced_order(cases):
    buckets = {}
    for c in cases:
        buckets.setdefault(c[1], []).append(c)
    for b in buckets.values():
        b.sort(key=lambda x: x[0])
    order = sorted({c[1] for c in cases}, key=lambda k: CATEGORY_ORDER.get(k, 9))
    result, idx = [], 0
    while len(result) < len(cases):
        progressed = False
        for cat in order:
            bucket = buckets.get(cat) or []
            if idx < len(bucket):
                result.append(bucket[idx])
                progressed = True
        if not progressed:
            break
        idx += 1
    return result


def select_cases(args):
    pool = list(CASES)
    if args.ids:
        wanted = {x.strip().upper() for x in args.ids.split(",") if x.strip()}
        pool = [c for c in pool if c[0] in wanted]
        missing = wanted - {c[0] for c in CASES}
        if missing:
            print("[WARN] 未识别的用例ID: %s (可选: %s)"
                  % (",".join(sorted(missing)), ",".join(c[0] for c in CASES)))
        return pool
    ordered = balanced_order(pool) if not args.shuffle else random.sample(pool, len(pool))
    return ordered[: max(0, args.count)]


def http_json(url, payload=None, timeout=15):
    data = None
    headers = {"Accept": "application/json"}
    if payload is not None:
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json; charset=utf-8"
    req = urllib.request.Request(url, data=data, headers=headers)
    with _OPENER.open(req, timeout=timeout) as resp:
        raw = resp.read().decode("utf-8", "replace")
        return json.loads(raw) if raw else {}


def new_event_id():
    return "cevt-%d-%04x" % (int(time.time() * 1000), random.randint(0, 0xFFFF))


def emit_event(events_url, event_type, session_id, user_id, extra, channel, timeout):
    body = {
        "eventId": new_event_id(),
        "sessionId": session_id,
        "userId": user_id,
        "agent": "bankAssistant",
        "eventType": event_type,
        "channel": channel,
        "appVersion": "0.1.0",
        "ts": time.strftime("%Y-%m-%dT%H:%M:%S+08:00", time.localtime()),
    }
    if extra:
        body.update(extra)
    d = http_json(events_url, body, timeout=timeout)
    code = d.get("code")
    if code not in (0, None):
        raise RuntimeError("code=%s %s" % (code, d.get("message")))
    return d.get("message") or "ok"


def probe_backend(health_url):
    try:
        return str(http_json(health_url, timeout=8).get("status") or "").upper() == "UP"
    except Exception:
        return False


def main():
    ap = argparse.ArgumentParser(description="手机银行客户端埋点播种（不调用 Agent）")
    ap.add_argument("--count", type=int, default=len(CASES),
                    help="本次下发旅程个数(默认全部 %d 个)" % len(CASES))
    ap.add_argument("--ids", type=str, default=None,
                    help="指定用例ID, 如 --ids SUG-UI,CARD-OPEN,FLOW-ACCEPT")
    ap.add_argument("--shuffle", action="store_true",
                    help="随机抽取(默认跨类别均衡取前 N 个)")
    ap.add_argument("--events-url", dest="events_url", default=DEFAULT_EVENTS,
                    help="业务事件入库地址")
    ap.add_argument("--users", type=int, default=3,
                    help="轮换用户数(默认3; 勿用 test- 前缀)")
    ap.add_argument("--user-id", dest="user_id", default=None,
                    help="固定 userId")
    ap.add_argument("--channel", default="app",
                    help="channel 维度(默认 app, 可改为 web 测 USG-011)")
    ap.add_argument("--delay", type=float, default=0.05,
                    help="事件间隔秒(默认 0.05)")
    ap.add_argument("--timeout", type=float, default=15,
                    help="单次上报超时")
    ap.add_argument("--prefix", type=str, default=None,
                    help="sessionId 前缀(默认 ui-<时间戳>)")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--skip-health", action="store_true")
    args = ap.parse_args()

    selected = select_cases(args)
    total_cases = len(selected)
    total_events = sum(len(c[3]) for c in selected)
    run_id = args.prefix or ("ui-%d-%04x" % (int(time.time()), random.randint(0, 0xFFFF)))
    user_pool = ([args.user_id] if args.user_id
                 else ["seed-ui-%02d" % (i + 1) for i in range(max(1, args.users))])

    print("=" * 72)
    print("  手机银行 — 客户端埋点播种")
    print("  EVENTS : %s" % args.events_url)
    print("  RUN_ID : %s" % run_id)
    print("  选取   : %d 个旅程 / 共 %d 条事件" % (total_cases, total_events))
    print("  USERS  : %s   channel=%s" % (",".join(user_pool), args.channel))
    print("=" * 72)

    if total_cases == 0:
        print("[ERROR] 未选中任何用例")
        return 2

    print("")
    print("--- 本次下发清单 ---")
    for cid, cat, title, events in selected:
        types = ",".join(e[0].replace("mbank_", "") for e in events)
        print("  %-10s [%s] %s  (%d) %s" % (cid, cat, title, len(events), types))
    print("-" * 72)
    if args.dry_run:
        print("[DRY-RUN] 仅展示清单, 未发送任何请求。")
        return 0

    health = urllib.parse.urlunparse(
        urllib.parse.urlparse(args.events_url)._replace(path="/actuator/health", query="", fragment=""))
    if not args.skip_health and not probe_backend(health):
        print("[ERROR] 观测后端健康检查未通过: %s" % health)
        return 2

    ok = fail = 0
    t_start = time.time()
    for ci, (cid, cat, title, events) in enumerate(selected, 1):
        sid = "%s-%s" % (run_id, cid.lower())
        user_id = user_pool[(ci - 1) % len(user_pool)]
        print("")
        print(">>> [%d/%d] %-10s [%s] %s  user=%s" % (ci, total_cases, cid, cat, title, user_id))
        for event_type, extra in events:
            try:
                msg = emit_event(args.events_url, event_type, sid, user_id, extra,
                                 args.channel, args.timeout)
                ok += 1
                print("  ✓ %-28s %s" % (event_type, msg), flush=True)
            except Exception as e:
                fail += 1
                print("  ✗ %-28s %s" % (event_type, str(e)[:100]), flush=True)
            time.sleep(args.delay)

    elapsed = time.time() - t_start
    print("")
    print("=" * 72)
    print("  完成: 旅程 %d / 事件 ✅%d ❌%d | 耗时 %.1fs"
          % (total_cases, ok, fail, elapsed))
    print("  可在 8765 大屏及 /catalog 查看 BUS-017/BUS-009/BUS-018/BUS-012/QLT-027。")
    print("=" * 72)
    return 1 if fail else 0


if __name__ == "__main__":
    if "--orphan" not in sys.argv:
        script = os.path.join(os.path.dirname(os.path.abspath(__file__)), "business_seed.py")
        print("客户端埋点已并入 business_seed 同一会话流水线，正在转发。")
        print("仅测事件入库、不调 Agent 时请加 --orphan")
        os.execv(sys.executable, [sys.executable, script] + sys.argv[1:])
    sys.argv = [a for a in sys.argv if a != "--orphan"]
    sys.exit(main())
