# -*- coding: utf-8 -*-
"""云端 obs-backend(9090) 的 trace 静态分页 + 跨页导航验收。

设计要点（每条都对应一个已知坑）：
1) 不传 from 必须等于「全表」——修复前缺省是 24h 窗口（实测只得 8 条）。
2) 相邻页不得重叠、整体时间必须非递增 —— SQL 是 ORDER BY MIN(start_time) DESC LIMIT/OFFSET，
   若排序键不稳定会出现「同一条出现在两页」或「漏条」，表现为「下一条」跳变。
3) 末页必须真正拿到数据、越界页必须为空 —— 这正是主人说的「到最后一条不能卡住/显示空」。
4) intent 筛选下 limit=10 与 limit=500 的 totalElements 必须相等 ——
   修复前候选池 cap 会截断 totalElements（实测 65 vs 138），会让「下一条」提前变灰。
5) 断言 URL 一律用 urlencode 拼（手写 +08:00 会被 %%2B 编码吃掉并静默回落到默认窗）。

本脚本在**云端**用 python3 跑（业务 API 监听 127.0.0.1:9090，管理探针监听 127.0.0.1:9092）。
"""
import json
import sys
import urllib.parse
import urllib.request

BASE = "http://127.0.0.1:9090"
MANAGEMENT_BASE = "http://127.0.0.1:9092"
FAILS = []


def get(path, **params):
    qs = urllib.parse.urlencode({k: v for k, v in params.items() if v is not None})
    url = BASE + path + ("?" + qs if qs else "")
    with urllib.request.urlopen(url, timeout=120) as resp:
        body = json.loads(resp.read().decode("utf-8"))
    return body.get("data") if isinstance(body, dict) and "data" in body else body, url


def ok(cond, msg):
    print(("  [PASS] " if cond else "  [FAIL] ") + msg)
    if not cond:
        FAILS.append(msg)


def ids_of(page):
    return [r.get("traceId") for r in (page.get("content") or [])]


def times_of(page):
    # ★ 字段是 timestamp（不是 startTime）——猜错会导致排序断言被静默跳过（本脚本踩过）。
    return [r.get("timestamp") for r in (page.get("content") or []) if r.get("timestamp")]


print("=== A. 健康 ===")
with urllib.request.urlopen(MANAGEMENT_BASE + "/actuator/health", timeout=120) as response:
    health_body = json.loads(response.read().decode("utf-8"))
health = health_body.get("data") if isinstance(health_body, dict) and "data" in health_body else health_body
print("  status=%s db=%s redis=%s" % (health.get("status"),
                                     (health.get("components", {}).get("db") or {}).get("status"),
                                     (health.get("components", {}).get("redis") or {}).get("status")))
ok(health.get("status") == "UP", "actuator/health == UP")

print("=== B. 不传 from = 全表静态分页 ===")
p0, u0 = get("/api/v1/traces", page=0, size=10)
print("  url=%s" % u0)
total = p0.get("totalElements")
pages = p0.get("totalPages")
print("  totalElements=%s totalPages=%s returned=%d" % (total, pages, len(ids_of(p0))))
ok(isinstance(total, int) and total > 100, "不传 from 得到全表条数（不是 24h 的几条）: %s" % total)
ok(len(ids_of(p0)) == 10, "首页返回整页 10 条")

print("=== C. 与显式 from=1970 口径一致 ===")
p1970, _ = get("/api/v1/traces", page=0, size=10, **{"from": "1970-01-01T00:00:00Z"})
ok(p1970.get("totalElements") == total,
   "不传 from 与 from=1970 的 totalElements 相等: %s vs %s" % (total, p1970.get("totalElements")))

print("=== D. 相邻页不重叠、时间非递增 ===")
p1, _ = get("/api/v1/traces", page=1, size=10)
a, b = ids_of(p0), ids_of(p1)
ok(len(set(a) & set(b)) == 0, "第 0 页与第 1 页 traceId 无重叠")
ta, tb = times_of(p0), times_of(p1)
if ta and tb:
    ok(min(ta) >= max(tb), "第 0 页最早时间 >= 第 1 页最晚时间（整体倒序无错位）")
ok(len(b) == 10, "第 1 页返回整页 10 条")

print("=== E. 末页/越界页（主人问的「到最后一条」）===")
last_page = max(0, (pages or 1) - 1)
plast, _ = get("/api/v1/traces", page=last_page, size=10)
nl = len(ids_of(plast))
print("  末页 page=%d returned=%d" % (last_page, nl))
ok(nl > 0, "末页非空（能翻到表尾，不是空白）: %d 条" % nl)
pover, _ = get("/api/v1/traces", page=last_page + 1, size=10)
ok(len(ids_of(pover)) == 0, "越界页返回空 content（前端据此判定到底）")
ok(pover.get("totalElements") == total, "越界页 totalElements 仍为真实全表数（envelope 契约）")
lt = times_of(plast)
if lt:
    print("  末页最早一条 timestamp = %s（应等于库中最早业务 trace）" % min(lt))
    ok(min(lt) < "2026-09-09", "末页已翻到 09-08 的历史数据（不再是 24h 窗内的几条）")

print("=== F. cap 截断回归：intent 筛选下 limit 不影响 totalElements ===")
first_intent = (p0.get("content") or [{}])[0].get("intent")
print("  取首页首条 intent = %s" % first_intent)
if first_intent:
    f_small, _ = get("/api/v1/traces", page=0, size=10, limit=10, intent=first_intent)
    f_large, _ = get("/api/v1/traces", page=0, size=10, limit=500, intent=first_intent)
    print("  limit=10 -> totalElements=%s ; limit=500 -> totalElements=%s"
          % (f_small.get("totalElements"), f_large.get("totalElements")))
    ok(f_small.get("totalElements") == f_large.get("totalElements"),
       "候选池 cap 不再截断 totalElements（修复前 65 vs 138）")
    ok(f_small.get("totalElements") != 2000 and f_small.get("totalElements") != 500,
       "totalElements 未顶在旧 cap 边界（500/2000）")
else:
    print("  [SKIP] 首页无 intent 可取样")

print("=== G. 详情接口（上一条/下一条要打开的那条）===")
first_id = (a or [None])[0]
if first_id:
    det, _ = get("/api/v1/traces/%s" % first_id)
    has_tree = bool(det.get("spanTree") or det.get("waterfallSpans"))
    ok(det.get("traceId") == first_id, "详情的 traceId 为 32 位完整值")
    ok(has_tree, "详情含 spanTree/waterfallSpans（字段名别再猜 spans）")
else:
    print("  [SKIP] 首页无 trace")

print()
if FAILS:
    print("VERIFY_FAILED (%d 项)：\n  - %s" % (len(FAILS), "\n  - ".join(FAILS)))
    sys.exit(1)
print("VERIFY_ALL_PASS")
