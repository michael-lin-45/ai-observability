#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
手机银行 AI Agent — 业务用例批量下发脚本 (business_seed.py)

用途:
    内置 35 个手机银行常见业务用例（转账/账单/账户查询/理财筛选·推荐·解读·
    购买·对比·风险评估·行情洞察/资产分析/理财规划/多意图编排 React/
    意图消歧/闲聊/不支持功能），
    支持批处理下发到被测 Agent，用于业务数据播种 / 可观测性指标训练 / 回归测试。

与参考脚本(test/seed.sh, test/seed_all.py)的差异:
    - 不再是固定 36 轮全量重播: 用例池化 + --count N 灵活选取前 N 个
    - 选取策略默认"跨类别均衡"(round-robin)，保证少量下发也能覆盖多领域
    - 每个用例标注期望领域(intent 前缀匹配软校验), 结束输出命中情况汇总表
    - UTF-8 直发(urllib), 绕过 Windows curl GBK 编码 400 问题(继承自 seed_all.py)
    - session 前缀随机化(biz-<runid>-*), 重播不污染旧会话(继承自 seed.sh)

核心业务逻辑来源(src/main/resources/application.yml routing 段):
    TRANSFER          转账给他人(写操作, 需确认)
    BILL_QUERY        账单收支明细查询
    BILL_ACCOUNT_QUERY 账户余额/持仓/总资产查询
    WEALTH_FILTER     理财产品筛选
    WEALTH_RECOMMEND  个性化理财推荐
    WEALTH_INTERPRET  理财产品解读
    WEALTH_PURCHASE   购买理财产品(写操作, 需确认)
    WEALTH_RISK_ASSESSMENT 风险评估问卷
    WEALTH_PORTFOLIO_COMPARE 产品组合对比
    WEALTH_MARKET_INSIGHT  市场行情洞察(SKILL)
    ACCOUNT_ASSET_ANALYSIS 账户资产综合分析(SKILL)
    WEALTH_PLANNING_REPORT 理财规划报告(SKILL, 触发编排)
    ORCHESTRATION     多意图 React 编排 (R01-R04)
    CHAT / UNSUPPORTED / DISAMBIGUATION(消歧组)

HTTP 传输:
    默认 Accept: application/json → 等管道结束后一次性返回。
    --sse 则 Accept: text/event-stream，按 CHUNK/THINK/COMPLETE 解析流。
    意图级 token 流还取决于 application.yml 的 streamable: true
    （WEALTH_RECOMMEND / WEALTH_INTERPRET / 部分 SKILL）。

用法示例:
    python business_seed.py --count 5            # 下发前5个用例(跨类别均衡)
    python business_seed.py                      # 全量35个
    python business_seed.py --sse                # 全量走 SSE
    python business_seed.py --count 8 --shuffle  # 随机抽8个
    python business_seed.py --ids T01,W10,C01    # 指定用例ID下发
    python business_seed.py --ids R01,R02,R03,R04,S03  # 多意图/编排
    python business_seed.py --count 35 --dry-run # 只打印选取结果不发送
    python business_seed.py --delay 2 --timeout 180
    python business_seed.py --users 3            # 3个真实可计 UV 的 userId 轮换
    python business_seed.py --no-emit-events     # 只打 Agent, 不上报客户端埋点/点赞
    python business_seed.py --no-feedback        # 流水线不停点赞/点踩
    python business_seed.py --no-handoff         # 流水线不报转人工

同一会话流水线（对齐手机端 App.tsx + useChat，只构造目录已接线的客户端行为）:
    打开会话 → 逛 Tab PV → 快捷办理点击(转账/理财/账户) → 提问
    → Agent → 客户端耗时(完成/取消) → session_complete
    账单问句走对话；解读/对比先逛理财页再提问；T02 模拟发送后停止(USG-015)。

退出码:
    0 = 全部请求送达成功; 非0 = 存在HTTP错误/超时(服务未启动或接口异常)
"""

import argparse
import json
import random
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

# Windows 控制台尽量走 UTF-8, 避免 cp936 打印异常
try:
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
except Exception:
    pass

DEFAULT_BASE = "http://127.0.0.1:8080/api/bank/chat"
DEFAULT_EVENTS = "http://127.0.0.1:9090/api/v1/public/business-events"

# Windows 本机直连，不走系统代理（否则 127.0.0.1 常被代理劫持超时）
_OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))

# ============================================================
# 用例池 — 35 个手机银行常见业务用例
# 结构: (case_id, 分类, 标题, 期望意图前缀列表, [各轮用户输入])
# 多轮用例共享同一 sessionId; 写操作需二轮"确认/取消"
# ============================================================
CASES = [
    # ---------- T 转账类 (6) ----------
    ("T01", "转账", "普通转账+确认完成",
     ["TRANSFER"],
     ["转账2000给李四", "确认"]),
    ("T02", "转账", "转账中途取消",
     ["TRANSFER"],
     ["转账500给张三", "取消"]),
    ("T03", "转账", "修改金额后重新确认",
     ["TRANSFER"],
     ["转账800到王五的账户", "改成1500再转", "确认"]),
    ("T04", "转账", "大额跨行转账",
     ["TRANSFER"],
     ["我要转账50000元给赵六，跨行转账", "确认转账"]),
    ("T05", "转账", "转账完成后闲聊收尾",
     ["TRANSFER", "CHAT"],
     ["帮我转600块给孙七", "确认", "好的谢谢"]),
    ("T06", "转账", "转入理财产品账户",
     ["TRANSFER", "WEALTH_PURCHASE"],
     ["把3万元转到朝朝盈里面", "确认"]),

    # ---------- B 账单/账户类 (5) ----------
    ("B01", "账单", "本月账单概览",
     ["BILL_QUERY"],
     ["查一下这个月的账单"]),
    ("B02", "账单", "时间段筛选+分类消费追问",
     ["BILL_QUERY"],
     ["查一下上月1号到15号的消费记录", "其中餐饮花了多少钱"]),
    ("B03", "账单", "近期收入流水查询",
     ["BILL_QUERY"],
     ["看看我最近一周的收入流水"]),
    ("B04", "账单", "可用余额查询",
     ["BILL_ACCOUNT_QUERY"],
     ["我现在卡里还有多少可用余额？"]),
    ("B05", "账单", "总资产与持仓明细",
     ["BILL_ACCOUNT_QUERY"],
     ["帮我看看我的总资产和持仓情况"]),

    # ---------- W 理财类 (12) ----------
    ("W01", "理财", "稳健型产品筛选",
     ["WEALTH_FILTER"],
     ["有哪些稳健型的理财产品？"]),
    ("W02", "理财", "科技板块基金筛选",
     ["WEALTH_FILTER"],
     ["帮我筛选科技类的基金"]),
    ("W03", "理财", "新能源板块理财筛选",
     ["WEALTH_FILTER"],
     ["列一下新能源板块的理财产品"]),
    ("W04", "理财", "稳健型个性化推荐",
     ["WEALTH_RECOMMEND"],
     ["给我推荐一些稳健的理财配置"]),
    ("W05", "理财", "激进型高收益推荐",
     ["WEALTH_RECOMMEND"],
     ["我风险承受能力强，推荐点激进的高收益产品"]),
    ("W06", "理财", "现金管理类产品解读",
     ["WEALTH_INTERPRET"],
     ["解读一下朝朝盈这款产品"]),
    ("W07", "理财", "指数基金产品解读",
     ["WEALTH_INTERPRET"],
     ["沪深300指数基金怎么样？给我详细说说"]),
    ("W08", "理财", "两款货币债券产品对比",
     ["WEALTH_PORTFOLIO_COMPARE"],
     ["对比一下稳利宝货币基金和汇添富稳健债券"]),
    ("W09", "理财", "主题基金收益风险比较",
     ["WEALTH_PORTFOLIO_COMPARE"],
     ["比较一下科技成长基金和新能源进取基金的收益和风险"]),
    ("W10", "理财", "购买理财含风控与二次确认",
     ["WEALTH_PURCHASE", "ORCHESTRATION"],
     ["我想买10000块的朝朝盈", "是", "30-45", "稳定", "1-3年", "不能接受亏损",
      "尾号1234", "基金名称: 朝朝盈，购买金额: 10000 元，扣款账户: 尾号****1234 储蓄卡"]),
    ("W11", "理财", "风险评估问卷作答",
     ["WEALTH_RISK_ASSESSMENT"],
     ["帮我做个风险评估问卷", "45岁左右，收入稳定，有一些投资经验，能承受少量亏损"]),
    ("W12", "理财", "市场行情洞察",
     ["WEALTH_MARKET_INSIGHT"],
     ["现在市场行情怎么样？大盘走势如何"]),

    # ---------- S 分析/规划类 (3) ----------
    ("S01", "分析", "账户资产综合分析",
     ["ACCOUNT_ASSET_ANALYSIS", "ORCHESTRATION"],
     ["帮我分析一下我的资产配置情况"]),
    ("S02", "分析", "月度收支模式分析",
     ["ACCOUNT_ASSET_ANALYSIS", "ORCHESTRATION"],
     ["分析下我这个月的收支模式"]),
    ("S03", "分析", "理财规划报告生成",
     ["WEALTH_PLANNING_REPORT", "ORCHESTRATION"],
     ["根据我的资产情况做一份理财规划报告"]),

    # ---------- R 多意图编排 / React (4) ----------
    # DomainRouter Rule B: 一句命中 ≥2 个域关键词 → ORCHESTRATION
    ("R01", "编排", "跨域关键词-转账+理财",
     ["ORCHESTRATION", "TRANSFER", "WEALTH"],
     ["转账理财"]),
    # DomainRouter Rule A/D: 然后|同时 分句且各句落不同域
    ("R02", "编排", "分句多意图-查账单再转账",
     ["ORCHESTRATION", "BILL", "TRANSFER"],
     ["查一下账单然后转账给李四"]),
    ("R03", "编排", "并列多意图-查余额同时推荐理财",
     ["ORCHESTRATION", "BILL", "WEALTH"],
     ["帮我查余额，同时推荐稳健理财"]),
    # 同域独立操作也会进编排（两笔转账）
    ("R04", "编排", "同域独立操作-两笔转账",
     ["ORCHESTRATION", "TRANSFER"],
     ["转账给妈，再转账给爸"]),

    # ---------- C 消歧/闲聊/兜底类 (4) ----------
    ("C01", "其他", "模糊诉求触发意图消歧",
     ["DISAMBIGUATION", "WEALTH", "CLARIFY"],
     ["我想看看理财", "产品筛选"]),
    ("C02", "其他", "闲聊问候",
     ["CHAT"],
     ["你好呀，今天天气真不错"]),
    ("U01", "其他", "不支持功能-贷款申请",
     ["UNSUPPORTED"],
     ["我想申请一笔装修贷款"]),
    ("U02", "其他", "不支持功能-信用卡积分",
     ["UNSUPPORTED"],
     ["信用卡积分怎么兑换礼品？"]),
    ("H01", "其他", "主动转人工关键词重复计次",
     ["CHAT"],
     ["人工", "你好", "转人工", "转客服", "转人工客服", "人工客服"]),
]

CATEGORY_ORDER = {"转账": 0, "账单": 1, "理财": 2, "分析": 3, "编排": 4, "其他": 5}


def balanced_order(cases):
    """跨类别轮询排序: T,B,W,S,C 交替取样, 少量下发也覆盖多领域"""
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
            bucket = buckets[cat]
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


def http_json(url, payload=None, timeout=30, method=None):
    """本机 JSON GET/POST，绕过系统代理。"""
    data = None
    headers = {"Accept": "application/json"}
    if payload is not None:
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json; charset=utf-8"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    with _OPENER.open(req, timeout=timeout) as resp:
        raw = resp.read().decode("utf-8", "replace")
        if not raw:
            return {}
        return json.loads(raw)


_SSE_TERMINAL = {"COMPLETE", "INTERRUPTED", "ERROR", "CANCELLED"}


def parse_sse_events(raw):
    """解析 OpenAI 兼容 SSE：data: {json} / data: [DONE]。"""
    events = []
    for block in raw.replace("\r\n", "\n").split("\n\n"):
        data_lines = []
        for line in block.split("\n"):
            if line.startswith("data:"):
                data_lines.append(line[5:].lstrip())
        if not data_lines:
            continue
        payload = "\n".join(data_lines).strip()
        if not payload or payload == "[DONE]":
            continue
        try:
            events.append(json.loads(payload))
        except json.JSONDecodeError:
            events.append({"type": "RAW", "content": payload[:200]})
    return events


def http_sse(url, payload, timeout=180):
    """POST 并读取 text/event-stream。返回 (events, content_type, first_byte_ms)。"""
    data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    headers = {
        "Accept": "text/event-stream",
        "Content-Type": "application/json; charset=utf-8",
    }
    req = urllib.request.Request(url, data=data, headers=headers, method="POST")
    t0 = time.time()
    first_byte_ms = None
    chunks = []
    with _OPENER.open(req, timeout=timeout) as resp:
        ctype = resp.headers.get("Content-Type") or ""
        while True:
            piece = resp.read(256)
            if not piece:
                break
            if first_byte_ms is None:
                first_byte_ms = max(0, int((time.time() - t0) * 1000))
            chunks.append(piece)
    raw = b"".join(chunks).decode("utf-8", "replace")
    return parse_sse_events(raw), ctype, first_byte_ms


def new_event_id():
    return "evt-%d-%04x" % (int(time.time() * 1000), random.randint(0, 0xFFFF))


def emit_event(events_url, timeout, event_type, session_id, user_id, extra=None):
    """对齐 mobile-ai-bank-ui track.ts 的受控事件字段（不含 prompt 原文）。"""
    body = {
        "eventId": new_event_id(),
        "sessionId": session_id,
        "userId": user_id,
        "agent": "bankAssistant",
        "eventType": event_type,
        "channel": "app",
        "appVersion": "0.1.0",
        "ts": time.strftime("%Y-%m-%dT%H:%M:%S+08:00", time.localtime()),
    }
    if extra:
        body.update(extra)
    try:
        http_json(events_url, body, timeout=min(timeout, 15))
        return True
    except Exception as e:
        print("    [event] %s 上报失败: %s" % (event_type, str(e)[:80]), flush=True)
        return False


def timing_result(http_ok, status):
    if not http_ok or str(status).upper() in ("ERROR", "ERR") or str(status).startswith("HTTP"):
        return "error"
    return "completed"


def journey_spec(cid, _cat=None):
    """按银行手机端真实路径推导客户端事件（只发目录已接线的行为）。

    已接线: PV/UV/提问/漏斗(USG-001/002/003/006/008/011/014/015/016/017)、
    首页/回答后提示问(BUS-007/008)、交互终态(BUS-002/003)、
    回答呈现与点赞(QLT-021/022/023)、客户端耗时(RUN-001/025)。
    旧 mbank_card_click 不再计入新版 BUS-007。
    """
    spec = {
        "tab": "chat", "click": None, "extra_pages": [],
        "abort": False, "heartbeats": 0,
        "feedback": None, "handoff": None,
    }
    if cid.startswith("T"):
        spec.update(tab="transfer", click="transfer")
    elif cid.startswith("W"):
        spec.update(tab="wealth", click="wealth")
    elif cid in ("B04", "B05"):
        spec.update(tab="account", click="account")
    # 账单问句来自对话，不是账户 Tab 快捷办理
    if cid in ("B01", "B02", "B03"):
        spec.update(tab="chat", click=None, extra_pages=["account"])
    # 看完理财持仓再回对话解读/对比，没有点「产品推荐」按钮
    if cid in ("W06", "W07", "W08", "W09"):
        spec.update(tab="chat", click=None, extra_pages=["wealth"])
    # 先逛理财页再开口「我想看看理财」
    if cid == "C01":
        spec["extra_pages"] = ["wealth"]
    # 打开 App 先滑转账/理财/账户再闲聊（提高人均 PV）
    if cid == "C02":
        spec["extra_pages"] = ["transfer", "wealth", "account"]
    # 转账发送后用户点停止：客户端 cancelled，不是再说一句「取消」
    if cid == "T02":
        spec["abort"] = True
    if cid in ("T03", "T05"):
        spec["heartbeats"] = 1
    if cid in ("T01", "B04", "W01", "C02", "S03"):
        spec["feedback"] = "satisfied"
    elif cid in ("T02", "W10", "U01", "U02"):
        spec["feedback"] = "unsatisfied"
    elif cid in ("B01", "S01", "C01"):
        spec["feedback"] = "neutral"
    if cid.startswith("U"):
        spec["handoff"] = "chat_bar"
    if cid == "H01":
        spec.update(tab="chat", click=None, extra_pages=[], abort=False, feedback="unsatisfied")
    if cid.startswith("R"):
        spec.update(tab="chat", click=None, extra_pages=["transfer", "wealth", "account"],
                    feedback="satisfied")
    return spec


def obs_origin(events_url):
    parsed = urllib.parse.urlparse(events_url)
    return "%s://%s" % (parsed.scheme, parsed.netloc)


def wait_session(origin, session_id, timeout, retries=30, interval=1.5):
    """OTLP 物化会话后再写满意度；编排图比单意图慢。"""
    url = origin + "/api/v1/sessions/" + urllib.parse.quote(session_id, safe="")
    last = "not-checked"
    for _ in range(max(1, retries)):
        try:
            d = http_json(url, timeout=min(timeout, 10))
            if d.get("code") == 0 and d.get("data"):
                return True, None
            last = "%s %s" % (d.get("code"), d.get("message") or "")
        except urllib.error.HTTPError as e:
            last = "HTTP %s" % e.code
        except Exception as e:
            last = str(e)[:100]
        time.sleep(interval)
    return False, last


def submit_feedback(origin, session_id, rating, timeout, retries=12, message_id=None):
    """Submit answer-level public feedback or authenticated session CSAT.

    回答级反馈以 ``answer_presented`` 事件为授权事实，事件可能先于
    Session 物化落库；因此携带 messageId 时不能先等待 Session，否则会把
    合法的回答反馈误判成 404。接口本身带有限次重试，覆盖事件异步入库窗口。
    仅旧版会话级反馈（没有 messageId）仍等待 Session 投影。
    """
    if not message_id:
        ready, wait_detail = wait_session(origin, session_id, timeout)
        if not ready:
            return False, "session not ready: %s" % wait_detail
    if message_id:
        url = origin + "/api/v1/public/answer-feedback"
    else:
        url = origin + "/api/v1/ai/satisfaction"
    reason = {
        "satisfied": "用户满意",
        "unsatisfied": "用户不满意",
        "neutral": "一般",
    }.get(rating, "")
    body = {
        "sessionId": session_id,
        "rating": rating,
        "reason": reason,
    }
    if message_id:
        body["messageId"] = message_id
    last = "unknown"
    for _ in range(max(1, retries)):
        try:
            d = http_json(url, body, timeout=min(timeout, 15))
            code = d.get("code")
            if code == 0:
                return True, d.get("message") or "ok"
            last = "%s %s" % (code, d.get("message") or "")
        except Exception as e:
            last = str(e)[:100]
        time.sleep(0.8)
    return False, last


def emit_ok(args, counters, event_type, session_id, user_id, extra=None):
    if not args.emit_events:
        return
    if emit_event(args.events_url, args.timeout, event_type, session_id, user_id, extra):
        counters[0] += 1
        print("    · %s" % event_type, flush=True)
    else:
        counters[1] += 1


def new_turn_id():
    return "t-%d-%04x" % (int(time.time() * 1000), random.randint(0, 0xFFFF))


def turn_outcome_kind(http_ok, status, intent, snippet, abort=False):
    if abort:
        return "cancelled"
    if not http_ok or str(status).upper() in ("ERROR", "ERR") or str(status).startswith("HTTP"):
        return "error"
    text = str(snippet or "")
    intent_u = str(intent or "").upper()
    if "功能暂不支持" in text or intent_u.startswith("UNSUPPORTED"):
        return "fallback"
    if intent_u == "CHAT" or intent_u.startswith("CHAT"):
        return "chitchat"
    return "completed"


def emit_suggestion_surface(args, counters, session_id, user_id, view_key, click_index=None):
    for position in range(4):
        suggestion_id = "prompt-%s-%d" % (view_key, position)
        exposure_id = "%s:%s" % (session_id, suggestion_id)
        emit_ok(args, counters, "mbank_suggestion_impression", session_id, user_id, {
            "page": view_key,
            "suggestionId": suggestion_id,
            "exposureId": exposure_id,
            "position": position,
        })
        if click_index == position:
            emit_ok(args, counters, "mbank_suggestion_click", session_id, user_id, {
                "page": view_key,
                "suggestionId": suggestion_id,
                "exposureId": exposure_id,
                "position": position,
            })


def send_turn(base_url, session_id, user_id, message, timeout, sse=False, turn_id=None):
    """发送一轮对话, 返回 (ok, status_text, intent_text, reply_snippet, outcome)"""
    url = "%s?sessionId=%s" % (base_url, urllib.parse.quote(session_id, safe=""))
    payload = {"message": message, "userId": user_id}
    if turn_id:
        payload["turnId"] = turn_id
    try:
        if sse:
            events, ctype, first_ms = http_sse(url, payload, timeout=timeout)
            n_chunk = sum(1 for e in events if str(e.get("type") or "").upper() == "CHUNK")
            n_think = sum(1 for e in events if str(e.get("type") or "").upper() == "THINK")
            last = None
            acc = []
            for ev in events:
                t = str(ev.get("type") or "").upper()
                if t == "CHUNK" and ev.get("content"):
                    acc.append(str(ev.get("content")))
                if t in _SSE_TERMINAL:
                    last = ev
            if last is None and events:
                last = events[-1]
            d = last or {}
            status = str(d.get("status") or d.get("type") or "?")
            intent = str(d.get("intent") or "-")
            reply = (d.get("content") or d.get("question")
                     or d.get("errorMessage") or "".join(acc))
            snippet = reply[:48].replace("\n", " ")
            stream_tag = "sse ct=%s ev=%d chunk=%d think=%d first=%sms" % (
                "event-stream" if "event-stream" in ctype else ctype[:24] or "?",
                len(events), n_chunk, n_think,
                first_ms if first_ms is not None else "-")
            return True, status, intent, ("%s | %s" % (stream_tag, snippet)).strip(" |"), d.get("outcome")
        d = http_json(url, payload, timeout=timeout)
        status = str(d.get("status") or "?")
        intent = str(d.get("intent") or "-")
        reply = (d.get("content") or d.get("question")
                 or d.get("errorMessage") or "")
        snippet = reply[:60].replace("\n", " ")
        return True, status, intent, snippet, d.get("outcome")
    except urllib.error.HTTPError as e:
        try:
            b = e.read().decode("utf-8", "replace")[:100]
        except Exception:
            b = ""
        return False, "HTTP%s" % e.code, "-", b.replace("\n", " "), None
    except Exception as e:
        return False, "ERR", "-", str(e)[:100].replace("\n", " "), None


def agent_health_url(base_url):
    parsed = urllib.parse.urlparse(base_url)
    origin = "%s://%s" % (parsed.scheme, parsed.netloc)
    return origin + "/actuator/health"


def probe_agent(health_url, timeout=8):
    try:
        d = http_json(health_url, timeout=timeout)
        return str(d.get("status") or "").upper() == "UP"
    except Exception:
        return False


def intent_matches(expected_prefixes, actual_intent):
    if actual_intent in ("-", "?"):
        return None
    for pfx in expected_prefixes:
        if actual_intent.upper().startswith(pfx) or pfx.startswith(actual_intent.upper()):
            return True
    return False


def main():
    ap = argparse.ArgumentParser(
        description="手机银行 AI 业务用例批量下发脚本 (内置35个常见业务用例)")
    ap.add_argument("--count", type=int, default=len(CASES),
                    help="本次下发用例个数(默认全部)")
    ap.add_argument("--ids", type=str, default=None,
                    help="指定用例ID列表, 如 --ids T01,W10,C01 (优先于--count)")
    ap.add_argument("--shuffle", action="store_true",
                    help="随机抽取用例(默认按跨类别均衡顺序取前N个)")
    ap.add_argument("--base-url", dest="base_url", default=DEFAULT_BASE,
                    help="Agent 接口地址(默认 %s)" % DEFAULT_BASE)
    ap.add_argument("--user-id", dest="user_id", default=None,
                    help="固定 userId(默认按 --users 轮换 seed-user-NN, 写入会话/UV)")
    ap.add_argument("--users", type=int, default=3,
                    help="轮换用户数(默认3; 与 --user-id 互斥). 勿用 test- 前缀, UV 会计入过滤")
    ap.add_argument("--emit-events", dest="emit_events", action="store_true", default=True,
                    help="同时上报手机端同类业务事件(PV/提问/客户端耗时, 默认开启)")
    ap.add_argument("--no-emit-events", dest="emit_events", action="store_false",
                    help="只打 Agent 对话, 不上报 business-events")
    ap.add_argument("--no-feedback", dest="feedback", action="store_false", default=True,
                    help="会话结束后不提交点赞/点踩")
    ap.add_argument("--no-handoff", dest="handoff", action="store_false", default=True,
                    help="不支持类用例结束后不上报转人工")
    ap.add_argument("--events-url", dest="events_url", default=DEFAULT_EVENTS,
                    help="业务事件入库地址(默认 %s)" % DEFAULT_EVENTS)
    ap.add_argument("--delay", type=float, default=1.0,
                    help="每轮对话之间的间隔秒数(默认1)")
    ap.add_argument("--timeout", type=float, default=180,
                    help="单次请求超时秒数(默认180, LLM模式首轮较慢建议>=120)")
    ap.add_argument("--prefix", type=str, default=None,
                    help="sessionId 前缀(默认自动生成 biz-<时间戳>-<随机>, 保证重播隔离)")
    ap.add_argument("--dry-run", action="store_true",
                    help="只打印将下发的用例清单, 不实际发送")
    ap.add_argument("--skip-health", action="store_true",
                    help="跳过 Agent /actuator/health 预检")
    ap.add_argument("--sse", action="store_true",
                    help="Accept: text/event-stream 流式读取（默认 JSON 一次性返回）")
    args = ap.parse_args()

    selected = select_cases(args)
    total_cases = len(selected)
    total_turns = sum(len(c[4]) for c in selected)

    run_id = args.prefix or ("biz-%d-%04x"
                             % (int(time.time()), random.randint(0, 0xFFFF)))
    user_pool = ([args.user_id] if args.user_id
                 else ["seed-user-%02d" % (i + 1) for i in range(max(1, args.users))])

    print("=" * 72)
    print("  手机银行 AI — 业务用例批量下发")
    print("  BASE   : %s" % args.base_url)
    print("  RUN_ID : %s   (sessionId 前缀: %s-*)" % (run_id, run_id))
    print("  选取   : %d 个用例 / 共 %d 轮对话" % (total_cases, total_turns))
    print("  USERS  : %s" % ",".join(user_pool))
    print("  PIPE   : events=%s feedback=%s handoff=%s"
          % (args.emit_events, args.feedback, args.handoff))
    print("  HTTP   : %s" % ("SSE text/event-stream" if args.sse else "JSON application/json"))
    print("=" * 72)

    if total_cases == 0:
        print("[ERROR] 未选中任何用例 (--count/--ids 配置有误)")
        return 2

    # 用例清单预览
    print("")
    print("--- 本次下发清单 ---")
    for c in selected:
        cid, cat, title, _exp, turns = c
        print("  %-4s [%s] %s  (%d轮)" % (cid, cat, title, len(turns)))
    print("-" * 72)
    if args.dry_run:
        print("[DRY-RUN] 仅展示清单, 未发送任何请求。")
        return 0

    health_url = agent_health_url(args.base_url)
    if not args.skip_health and not probe_agent(health_url):
        print("[ERROR] Agent 健康检查未通过: %s  (加 --skip-health 可强制下发)"
              % health_url)
        return 2

    ok_turns = fail_turns = 0
    event_ok = event_fail = 0
    fb_ok = fb_fail = 0
    results = []
    counters = [0, 0]  # event ok/fail, mutated by emit_ok
    t_start = time.time()
    origin = obs_origin(args.events_url)

    for ci, (cid, cat, title, exp, turns) in enumerate(selected, 1):
        sid_full = "%s-%s" % (run_id, cid.lower())
        user_id = user_pool[(ci - 1) % len(user_pool)]
        spec = journey_spec(cid, cat)
        print("")
        print(">>> [%d/%d] %-4s [%s] %s  user=%s  tab=%s click=%s pages=%s abort=%s"
              % (ci, total_cases, cid, cat, title, user_id,
                 spec["tab"], spec["click"] or "-",
                 ",".join(spec["extra_pages"]) or "-",
                 spec["abort"]))
        last_status, last_intent = "-", "-"
        last_turn_id = None
        sent_ok = 0

        # 1) 打开会话：首载 chat PV，再按银行路径逛 Tab / 快捷办理
        emit_ok(args, counters, "mbank_session_start", sid_full, user_id)
        emit_ok(args, counters, "mbank_online_heartbeat", sid_full, user_id)
        emit_ok(args, counters, "mbank_page_view", sid_full, user_id, {"page": "chat"})
        emit_suggestion_surface(args, counters, sid_full, user_id, "home", click_index=1)
        for page in spec["extra_pages"]:
            if page != "chat":
                emit_ok(args, counters, "mbank_page_view", sid_full, user_id, {"page": page})
        if spec["tab"] != "chat" and spec["tab"] not in spec["extra_pages"]:
            emit_ok(args, counters, "mbank_page_view", sid_full, user_id, {"page": spec["tab"]})
        if spec["click"]:
            emit_ok(args, counters, "mbank_card_click", sid_full, user_id,
                    {"cardType": spec["click"]})
        for _ in range(spec["heartbeats"]):
            emit_ok(args, counters, "mbank_online_heartbeat", sid_full, user_id)

        for ti, msg in enumerate(turns, 1):
            short = msg if len(msg) <= 26 else msg[:24] + ".."
            turn_id = new_turn_id()
            emit_ok(args, counters, "mbank_question_submit", sid_full, user_id, {
                "turnId": turn_id,
            })
            if spec["abort"] and ti == 1:
                t0 = time.time()
                s_ok, status, intent, snippet, sse_outcome = send_turn(
                    args.base_url, sid_full, user_id, msg,
                    min(0.5, args.timeout), sse=args.sse, turn_id=turn_id)
                duration_ms = max(400, int((time.time() - t0) * 1000))
                print("  L%d %-28s -> ⏹ abort [%s][%s] %s"
                      % (ti, short, status, intent, snippet), flush=True)
                emit_ok(args, counters, "mbank_turn_client_timing", sid_full, user_id, {
                    "durationMs": min(duration_ms, 3_600_000),
                    "result": "cancelled",
                    "endpoint": "/api/bank/chat",
                    "turnId": turn_id,
                })
                emit_ok(args, counters, "mbank_turn_outcome", sid_full, user_id, {
                    "turnId": turn_id,
                    "result": "cancelled",
                    "intent": intent,
                })
                last_status, last_intent = "CANCELLED", intent
                break
            t0 = time.time()
            s_ok, status, intent, snippet, sse_outcome = send_turn(
                args.base_url, sid_full, user_id, msg, args.timeout, sse=args.sse,
                turn_id=turn_id)
            duration_ms = max(0, int((time.time() - t0) * 1000))
            mark = "✅" if s_ok else "❌"
            print("  L%d %-28s -> %s [%s][%s] %s"
                  % (ti, short, mark, status, intent, snippet), flush=True)
            if s_ok:
                ok_turns += 1
                sent_ok += 1
                last_status, last_intent = status, intent
            else:
                fail_turns += 1
            result = timing_result(s_ok, status)
            outcome = sse_outcome or turn_outcome_kind(s_ok, status, intent, snippet)
            emit_ok(args, counters, "mbank_turn_client_timing", sid_full, user_id, {
                "durationMs": min(duration_ms, 3_600_000),
                "result": result,
                "endpoint": "/api/bank/chat",
                "turnId": turn_id,
            })
            emit_ok(args, counters, "mbank_turn_outcome", sid_full, user_id, {
                "turnId": turn_id,
                "result": outcome,
                "intent": intent,
            })
            if result == "completed":
                last_turn_id = turn_id
                emit_ok(args, counters, "mbank_answer_presented", sid_full, user_id, {
                    "turnId": turn_id,
                    "answerId": turn_id,
                    "answerStatus": "COMPLETED",
                    "presentationVersion": 1,
                    "intent": intent,
                    "page": "chat",
                    "source": "business_seed",
                })
                if ti == 1:
                    emit_suggestion_surface(
                        args, counters, sid_full, user_id, "post-answer", click_index=2)
                emit_ok(args, counters, "mbank_session_complete", sid_full, user_id)
            time.sleep(args.delay)

        # 3) 旧版显式转人工按钮补点：仅覆盖 mbank_human_click 兼容事件。
        # BUS-001 以用户每次提交的转人工关键词计次，由上面的 H01 对话轮次验证，
        # 不依赖 sessionId 去重，也不依赖外部客服系统接入。
        if args.handoff and spec["handoff"]:
            emit_ok(args, counters, "mbank_human_click", sid_full, user_id,
                    {"source": spec["handoff"]})

        # 4) 回答评价：前端评价始终绑定本轮 answer_presented；即使是
        # synthetic neutral 也走回答级接口，避免等待异步 Session 投影。
        if args.feedback and spec["feedback"] and sent_ok > 0:
            ok, detail = submit_feedback(
                origin, sid_full, spec["feedback"], args.timeout,
                message_id=last_turn_id)
            if ok:
                fb_ok += 1
                print("    · satisfaction %s messageId=%s"
                      % (spec["feedback"], last_turn_id or "-"), flush=True)
            else:
                fb_fail += 1
                print("    [feedback] %s 失败: %s" % (spec["feedback"], detail), flush=True)

        results.append((cid, cat, title, "%d/%d" % (sent_ok, len(turns)),
                        last_status, last_intent,
                        intent_matches(exp, last_intent)))

    event_ok, event_fail = counters[0], counters[1]

    elapsed = time.time() - t_start

    # ---------- 结果汇总 ----------
    print("")
    print("=" * 72)
    print("  下发完成: 用例 %d 个 / 对话 %d 轮 | ✅%d ❌%d | 耗时 %.0fs"
          % (total_cases, total_turns, ok_turns, fail_turns, elapsed))
    if args.emit_events:
        print("  业务事件: 成功 %d / 失败 %d" % (event_ok, event_fail))
    print("  点赞点踩: 成功 %d / 失败 %d" % (fb_ok, fb_fail))
    print("=" * 72)
    print("%-6s %-6s %-22s %-7s %-14s %-18s %s"
          % ("CASE", "类别", "标题", "成功轮", "末轮状态", "末轮意图", "期望命中"))
    for cid, cat, title, turns_stat, st, it, hit in results:
        hit_txt = "-" if hit is None else ("✔" if hit else "✘")
        print("%-6s %-6s %-22s %-7s %-14s %-18s %s"
              % (cid, cat, title[:20], turns_stat, st[:13], it[:17], hit_txt))
    print("")
    hits = sum(1 for r in results if r[6] is True)
    misses = sum(1 for r in results if r[6] is False)
    unknown = sum(1 for r in results if r[6] is None)
    print("意图期望命中: ✔ %d 个 | ✘ %d 个 | 无法判定 %d 个 (软校验,不影响退出码)" % (hits, misses, unknown))

    if fail_turns > 0:
        print("⚠️ 存在失败请求(%d 轮), 请检查上方 ❌ 行(后端未启动/接口异常/超时)" % fail_turns)
        return 1
    print("DONE ✓ 全部请求送达成功。可在前端(8765)/可观测页查看会话与指标。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
