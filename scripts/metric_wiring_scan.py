#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""catalog yml(84项) 与 Prometheus 实际序列(135个) 的归一化比对 → 生成接线候选清单"""
import json, re, urllib.request

from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
YML = ROOT / "observability/backend/src/main/resources/observability/metric-catalog-v1.yaml"
OUT = ROOT / "output/metric-wiring-candidates.md"

def yml_metrics():
    metrics, cur = [], None
    for line in open(YML, encoding="utf-8"):
        m = re.match(r'\s+- id: "([A-Z]+-\d+)"', line)
        if m:
            cur = {"id": m.group(1)}
            metrics.append(cur)
            continue
        if cur is not None:
            m2 = re.match(r'\s+canonical_name: "(.+?)"', line)
            if m2: cur["cn"] = m2.group(1)
            m3 = re.match(r'\s+status: "(.+?)"', line)
            if m3: cur["status"] = m3.group(1)
            m4 = re.match(r'\s+display_name: "(.+?)"', line)
            if m4: cur["name"] = m4.group(1)
    return metrics

def norm(s):
    s = s.lower().replace("workbuddy_", "").replace("ai.agent.", "").replace("ai.llm.", "llm.")
    s = re.sub(r"(_total|_count|_sum)$", "", s)
    return re.sub(r"[._-]", "", s)

opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
with opener.open("http://127.0.0.1:9091/api/v1/label/__name__/values", timeout=15) as r:
    series = [n for n in json.loads(r.read().decode())["data"] if n.startswith("workbuddy")]
by_norm = {}
for s in series:
    by_norm.setdefault(norm(s), []).append(s)

rows, matched = [], set()
for m in yml_metrics():
    if m["status"] in ("WAITING_EVALUATION", "WAITING_EXTERNAL"):
        continue
    key = norm(m["cn"])
    hits = by_norm.get(key) or []
    for hk, hv in by_norm.items():
        if key and (key in hk or hk in key) and hk not in matched:
            hits = hv
            matched.add(hk)
            break
    if hits:
        for h in hits:
            matched.add(h)
        rows.append((m["id"], m["cn"], m["status"], ";".join(hits)))

lines = ["# 指标接线候选清单（自动比对，需人工核对语义后接入 Java 映射表）",
         f"- catalog 可接线项: {len(rows)}（AVAILABLE/PROXY/ALIAS，不含 WAITING_*）",
         f"- 已匹配 workbuddy 序列: {len(matched)}/{len(series)}", "",
         "| 指标ID | canonical_name | status | 实际序列 |", "|---|---|---|---|"]
for r in rows:
    lines.append("| " + " | ".join(r) + " |")
open(OUT, "w", encoding="utf-8").write("\n".join(lines))
print(f"候选 {len(rows)} 项，已匹配序列 {len(matched)}/{len(series)} → {OUT}")
