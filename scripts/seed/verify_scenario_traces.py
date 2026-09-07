#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""按 session 前缀核对业务 seed 的 Trace：单意图图 vs React 编排图。"""
import argparse
import json
import sys
import time
import urllib.parse
import urllib.request

try:
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
except Exception:
    pass

_OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))

REACT_MARKERS = (
    "orchestration",
    "plannernode",
    "plannode",
    "executestepnode",
    "conditionchecknode",
    "reactagent",
    "summarizenode",
)
REACT_IDS = {"R01", "R02", "R03", "R04", "S01", "S02", "S03"}


def http_get(url, timeout=20):
    req = urllib.request.Request(url, headers={"Accept": "application/json"})
    with _OPENER.open(req, timeout=timeout) as resp:
        raw = resp.read().decode("utf-8", "replace")
    return json.loads(raw) if raw else {}


def walk(nodes, out):
    for n in nodes or []:
        out.append(n)
        walk(n.get("children") or [], out)


def blob_of(detail):
    parts = [
        str(detail.get("intent") or ""),
        str(detail.get("agentChain") or ""),
        str(detail.get("graphDefinition") or "")[:4000],
    ]
    flat = []
    walk(detail.get("spanTree") or [], flat)
    for s in flat:
        parts.append(str(s.get("operationName") or ""))
        parts.append(str(s.get("agentName") or ""))
        parts.append(str(s.get("graphId") or ""))
        parts.append(str(s.get("nodeId") or ""))
        parts.append(str(s.get("spanKind") or ""))
    return "\n".join(parts).lower()


def is_react(blob):
    return any(m in blob for m in REACT_MARKERS)


def case_id_from_session(session_id, prefix):
    if not session_id:
        return None
    tail = session_id
    if prefix and session_id.startswith(prefix + "-"):
        tail = session_id[len(prefix) + 1:]
    elif "-" in session_id:
        tail = session_id.rsplit("-", 1)[-1]
    return tail.upper()


def list_traces(api, size=200):
    url = "%s/traces?size=%d&limit=%d" % (api, size, size)
    body = http_get(url)
    data = body.get("data") if isinstance(body, dict) else None
    if isinstance(data, dict):
        return data.get("content") or []
    if isinstance(data, list):
        return data
    return []


def get_detail(api, trace_id):
    if not trace_id:
        return None
    body = http_get("%s/traces/%s" % (api, urllib.parse.quote(trace_id, safe="")))
    return body.get("data") if isinstance(body, dict) else None


def session_trace_ids(api, session_id):
    """Session 详情比 Trace 列表可靠：编排会话常因分页/intent 聚合从 traces?sessionId 漏掉。"""
    body = http_get("%s/sessions/%s" % (api, urllib.parse.quote(session_id, safe="")))
    data = body.get("data") if isinstance(body, dict) else None
    if not isinstance(data, dict):
        return [], None
    ids = []
    for turn in data.get("turns") or []:
        tid = turn.get("traceId")
        if tid and tid not in ids:
            ids.append(tid)
    return ids, data.get("agentChain") or data.get("intent")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--prefix", required=True, help="seed run_id，如 biz-1777-abcd")
    ap.add_argument("--api", default="http://127.0.0.1:9090/api/v1")
    ap.add_argument("--wait", type=int, default=12, help="OTLP 入库等待秒")
    ap.add_argument("--expect-ids", default="",
                    help="逗号分隔的用例 ID，缺省则按 prefix 扫到的 session 判定")
    args = ap.parse_args()

    if args.wait > 0:
        print("等待 OTLP 入库 %ds ..." % args.wait, flush=True)
        time.sleep(args.wait)

    rows = list_traces(args.api, 200)
    matched = []
    for row in rows:
        sid = str(row.get("sessionId") or "")
        if args.prefix in sid:
            matched.append(row)

    print("Trace 列表命中 %d 条 (prefix=%s, 窗口=%d)"
          % (len(matched), args.prefix, len(rows)), flush=True)

    by_case = {}
    for row in matched:
        cid = case_id_from_session(row.get("sessionId"), args.prefix)
        if not cid:
            continue
        by_case.setdefault(cid, []).append(row)

    expect = [x.strip().upper() for x in args.expect_ids.split(",") if x.strip()]
    ids = expect or sorted(by_case.keys())

    print("")
    print("%-6s %-8s %-18s %-10s %s" % ("CASE", "结果", "intent", "React?", "图/节点线索"))
    fail = 0
    react_ok = 0
    react_miss = 0
    for cid in ids:
        sid = "%s-%s" % (args.prefix, cid.lower())
        t_ids, chain = session_trace_ids(args.api, sid)
        row = (by_case.get(cid) or [{}])[0]
        if not t_ids and row.get("traceId"):
            t_ids = [row.get("traceId")]
        if not t_ids:
            print("%-6s %-8s %-18s %-10s %s" % (cid, "MISS", "-", "-", "无 Trace"))
            fail += 1
            if cid in REACT_IDS:
                react_miss += 1
            continue
        detail = get_detail(args.api, t_ids[0])
        if not detail:
            print("%-6s %-8s %-18s %-10s %s" % (cid, "FAIL", row.get("intent") or chain or "-", "-", "详情拉取失败"))
            fail += 1
            continue
        blob = blob_of(detail)
        # Session 桥接的 agentChain 也会带 ORCHESTRATION，即使图定义还没挂上 orchestration GRAPH_RUN
        blob_plus = blob + "\n" + str(chain or "").lower()
        react = is_react(blob_plus)
        intent = str(detail.get("intent") or chain or row.get("intent") or "-")
        clue = []
        if "orchestration" in blob_plus:
            clue.append("orchestration")
        if "plannode" in blob:
            clue.append("planNode")
        if "executestepnode" in blob:
            clue.append("executeStepNode")
        if "wealthfiltergraph" in blob:
            clue.append("WealthFilter")
        if "billquerygraph" in blob:
            clue.append("BillQuery")
        if "transfergraph" in blob:
            clue.append("Transfer")
        if "wealthrecommendgraph" in blob:
            clue.append("WealthRecommend")
        if "accountbalancegraph" in blob:
            clue.append("AccountBalance")
        want_react = cid in REACT_IDS
        if want_react:
            ok = react
            if ok:
                react_ok += 1
            else:
                react_miss += 1
                fail += 1
            mark = "PASS" if ok else "FAIL"
        else:
            mark = "PASS"
        print("%-6s %-8s %-18s %-10s %s"
              % (cid, mark, intent[:17], "YES" if react else "no",
                 ",".join(clue) or "-"))

    print("")
    print("React/编排: 命中 %d / 期望 %d  | 总失败 %d"
          % (react_ok, len([i for i in ids if i in REACT_IDS]), fail))
    return 1 if fail else 0


if __name__ == "__main__":
    sys.exit(main())
