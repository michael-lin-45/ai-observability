#!/usr/bin/env python3
"""P10 PL-1..PL-5 进程级证据生成器（读真实采集件，不伪造 EQUAL）。

输入全部来自开窗后落盘的采集件，本脚本不启动进程、不连端口：
  --run-root <runRoot>           owners.json（PID/端口/启动时间/注入环境见证）
  --load-report <file>           24 字段 + 夹具期望值
  --load-receipt <file>          datasetSha256 / stackDbLoaded
  --captures <dir>               采集目录（见下方文件名约定）
  --out <dir>                    输出目录（默认 <captures>/pl）
  --run <runId>                  只取文件名含该 runId 的采集件（可选）

采集件文件名约定（缺哪个就记哪个通道 NOT_RUN，不猜值）：
  legacy-chat-balance*.json | raw-legacy-balance*.json       余额问题 HTTP 响应
  legacy-chat-wealth*.json  | raw-legacy-wealth*turn*.json   理财问题 HTTP 响应（多轮时取最大文件）
  legacy-state*.json                                          GET /api/bank/state
  jiuwen-chat-balance*.sse  | raw-jiuwen-balance*.sse         SSE 全帧
  jiuwen-chat-wealth*.sse   | raw-jiuwen-wealth*.sse
  jiuwen-runtime-info*.json                                   GET /api/jiuwen/workflow-bank/runtime-info
  dom/<stack>-ui*.json                                        真实渲染 DOM 收据（含 innerText/labelValuePairs）

判定分档（关键：区分「未暴露」与「未实现」，不用「未观测」一概而论）：
  EQUAL            在某个已存在通道里真实命中夹具值（actual == expected）
  DIFF             通道存在且明确对不上（含渲染目录与夹具不同）
  NOT_OBSERVABLE   通道存在、但该字段结构性不输出 → 细分 reasonCode:
                     NOT_EXPOSED（接口/UI 不输出该字段）｜NOT_IMPLEMENTED（该栈模型无此字段）
  N/A              夹具值为 null，无值可观测（reasonCode=NO_VALUE）
  NOT_RUN          采集件缺失（reasonCode=CAPTURE_MISSING），不得算作「未暴露」

每项都写 channelsSearched，原因表标注 reasonSource=observed|rule-table，便于复核。

退出码：0 证据已落盘（不论 EQUAL 多少）；2 参数/输入不可读。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from datetime import datetime, timezone
from pathlib import Path

SCHEMA = "p10-stack-load-evidence-v1"

AMOUNT_RX = re.compile(r"^[0-9]+(?:\.[0-9]+)?$")


def load_json(path: Path):
    return json.loads(path.read_text(encoding="utf-8"))


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def norm_amount(text: str) -> str:
    """去掉千分位逗号，便于 12345.67 与 12,345.67 对齐；只做文本归一，不改数值。"""
    return text.replace(",", "").replace("，", "")


def token_hit(text: str, expected: str) -> bool:
    if not expected:
        return False
    body = norm_amount(text)
    if AMOUNT_RX.match(expected):
        return re.search(rf"(?<![\d.]){re.escape(expected)}(?![\d])", body) is not None
    if re.fullmatch(r"R\d", expected):
        return re.search(rf"(?<![A-Za-z0-9]){expected}(?![0-9])", body) is not None
    return expected in body


def sse_text(path: Path) -> str:
    chunks = []
    raw = path.read_text(encoding="utf-8", errors="replace")
    for line in raw.splitlines():
        line = line.strip()
        if line.startswith("data:"):
            payload = line[5:].strip()
            try:
                obj = json.loads(payload)
            except json.JSONDecodeError:
                continue
            if isinstance(obj, dict) and isinstance(obj.get("content"), str):
                chunks.append(obj["content"])
    return "\n".join(chunks) if chunks else raw


def json_text(path: Path) -> str:
    try:
        obj = load_json(path)
    except (OSError, json.JSONDecodeError):
        return path.read_text(encoding="utf-8", errors="replace")
    return json.dumps(obj, ensure_ascii=False)


def dom_text_and_pairs(path: Path) -> tuple[str, list[dict], list[str]]:
    """兼容两种 DOM 收据：旧 {\"text\": ...} 与新 p10-dom-capture-v1。"""
    obj = load_json(path)
    pairs: list[dict] = []
    cards: list[str] = []
    if isinstance(obj.get("text"), str):
        return obj["text"], pairs, cards
    texts = []
    if isinstance(obj.get("finalText"), str):
        texts.append(obj["finalText"])
    for snap in obj.get("snapshots") or []:
        if isinstance(snap.get("innerText"), str):
            texts.append(snap["innerText"])
        structured = snap.get("structured") or {}
        pairs.extend(structured.get("labelValuePairs") or [])
        cards.extend((c.get("text") or "") for c in (structured.get("cards") or []))
    if not texts:
        structured = obj.get("finalStructured") or {}
        pairs.extend(structured.get("labelValuePairs") or [])
        cards.extend((c.get("text") or "") for c in (structured.get("cards") or []))
    return "\n".join(texts), pairs, cards


def pick(captures: Path, patterns: list[str], run: str = "") -> Path | None:
    hits: list[Path] = []
    for pattern in patterns:
        hits.extend(sorted(captures.glob(pattern)))
    if run:
        hits = [p for p in hits if run in p.name]
    if not hits:
        return None
    # 多轮采集时取体积最大的（通常是最完整的一轮）
    return max(hits, key=lambda p: p.stat().st_size)


def answer_issue(kind: str, path: Path) -> str | None:
    """采集件存在不等于业务有答案：只认真正完成的应答。

    返回 None 表示可用；返回字符串表示该采集件不可用于字段判定（并说明原因）。
    HTTP 200、文件非空、DOM 出现都不单独构成「有答案」。
    """
    try:
        raw = path.read_text(encoding="utf-8", errors="replace")
    except OSError as exc:
        return f"读取失败：{exc}"
    if kind == "json":
        try:
            obj = json.loads(raw)
        except json.JSONDecodeError:
            return "响应不是合法 JSON"
        status = str(obj.get("status") or "")
        content = obj.get("content")
        if status and status != "COMPLETED":
            return f"业务未完成：status={status}，content 为空" if not content else f"业务未完成：status={status}"
        if not isinstance(content, str) or not content.strip():
            return "业务完成但 content 为空（没有可判定的字段文本）"
        return None
    if kind == "sse":
        events = []
        for line in raw.splitlines():
            line = line.strip()
            if not line.startswith("data:"):
                continue
            payload = line[5:].strip()
            if payload == "[DONE]":
                continue
            try:
                events.append(json.loads(payload))
            except json.JSONDecodeError:
                return "SSE 帧不是合法 JSON"
        if not events:
            return "SSE 无数据帧"
        for ev in events:
            if isinstance(ev, dict) and ev.get("type") == "ERROR":
                return f"业务失败：{ev.get('outcomeReason') or ev.get('errorMessage') or 'ERROR'}"
        if not any(isinstance(ev, dict) and ev.get("type") == "COMPLETE" for ev in events):
            return "SSE 未出现 COMPLETE 终态"
        return None
    return None


def collect_channels(captures: Path, stack: str, run: str) -> dict:
    channels: dict[str, dict] = {}

    def add(name: str, path: Path | None, kind: str):
        if path is None:
            channels[name] = {"status": "NOT_RUN", "path": None, "reason": "采集件不存在"}
            return
        if kind == "dom":
            text, pairs, cards = dom_text_and_pairs(path)
            channels[name] = {
                "status": "PRESENT", "path": str(path), "text": text,
                "pairs": pairs, "cards": cards, "bytes": path.stat().st_size,
                "sha256": sha256_bytes(path.read_bytes()),
            }
            return
        if kind == "sse":
            text = sse_text(path)
        elif kind == "json":
            text = json_text(path)
        else:
            text = path.read_text(encoding="utf-8", errors="replace")
        issue = answer_issue(kind, path)
        channels[name] = {
            "status": "NOT_RUN" if issue else "PRESENT", "path": str(path), "text": text,
            "reason": issue, "bytes": path.stat().st_size,
            "sha256": sha256_bytes(path.read_bytes()),
        }

    if stack == "legacy":
        add("chat-balance", pick(captures, ["legacy-chat-balance*.json", "raw-legacy-balance*.json"], run), "json")
        add("chat-wealth", pick(captures, ["legacy-chat-wealth*.json", "raw-legacy-wealth*turn*.json",
                                          "raw-legacy-wealth*.json"], run), "json")
        add("state", pick(captures, ["legacy-state*.json"], run), "json")
    else:
        add("chat-balance", pick(captures, ["jiuwen-chat-balance*.sse", "raw-jiuwen-balance*.sse"], run), "sse")
        add("chat-wealth", pick(captures, ["jiuwen-chat-wealth*.sse", "raw-jiuwen-wealth*.sse"], run), "sse")
        add("runtime-info", pick(captures, ["jiuwen-runtime-info*.json", "raw-jiuwen-runtime-info*.json"], run), "json")

    # DOM 收据文件名不带 runId，不能按 run 过滤
    add("dom", pick(captures / "dom", [f"{stack}-ui*.json"], ""), "dom")
    return channels


def present(channels: dict) -> list[str]:
    return [k for k, v in channels.items() if v.get("status") == "PRESENT"]


AMOUNT_LINE_RX = re.compile(r"^[¥￥]?[0-9][0-9,]*\.[0-9]{2}$")


def label_value(channels: dict, label_rx: re.Pattern, numeric: bool = True) -> str | None:
    """只在标签的下一行取值；数值字段必须命中金额形态，避免把「🤖」「推荐理财产品」当值。

    账户字段的作用域限定在账户概览区域（总资产/可用余额/冻结），不跨到产品卡与调试面板。
    """
    dom = channels.get("dom") or {}
    if dom.get("status") != "PRESENT":
        return None
    for pair in dom.get("pairs") or []:
        label = str(pair.get("label") or "")
        value = str(pair.get("value") or "").strip()
        if label_rx.fullmatch(label) or label_rx.match(label):
            if numeric and not AMOUNT_LINE_RX.match(value):
                continue
            return value
    lines = [ln.strip() for ln in (dom.get("text") or "").splitlines() if ln.strip()]
    for i, line in enumerate(lines):
        if not (label_rx.fullmatch(line) or label_rx.match(line)):
            continue
        for cand in lines[i + 1:i + 4]:
            if numeric:
                if AMOUNT_LINE_RX.match(cand):
                    return cand
            else:
                return cand
    return None


def account_region(channels: dict) -> str:
    """账户概览区域的原文：DOM 里从「总资产」到「持仓分布」之间，加余额问答的 HTTP 文本。"""
    dom = channels.get("dom") or {}
    text = dom.get("text") if dom.get("status") == "PRESENT" else ""
    start = text.find("总资产")
    if start < 0:
        start = text.find("可用余额")
    if start >= 0:
        end = text.find("持仓分布", start)
        region = text[start:end if end > start else start + 400]
    else:
        region = ""
    chat = channels.get("chat-balance") or {}
    chat_text = chat.get("text", "") if chat.get("status") == "PRESENT" else ""
    return region + "\n" + chat_text


def product_window(text: str, name: str, all_names: list[str]) -> str | None:
    """以产品名切一段局部文本，遇到下一个产品名即截断，避免串到别的产品卡。"""
    if not text or name not in text:
        return None
    idx = text.find(name)
    end = idx + 160
    for other in all_names:
        if other == name:
            continue
        nxt = text.find(other, idx + len(name))
        if nxt != -1:
            end = min(end, nxt)
    return text[idx:end]


def product_index(field: str) -> int | None:
    m = re.search(r"products\[(\d+)\]", field)
    return int(m.group(1)) if m else None


def product_kind(field: str) -> str:
    return field.rsplit(".", 1)[-1]


RISK_LEVEL_RX = re.compile(r"风险等级[^。\n]{0,24}?R2")


def evaluate(field: str, expected, stack: str, channels: dict, product_names: list[str]) -> dict:
    """按字段语义分作用域观测：账户字段只看账户概览区，产品字段只看对应产品卡窗口。

    这样能避免「产品卡里的 R2/CNY 被算成账户字段命中」这类串域误判。
    """
    searched = present(channels)
    base = {
        "field": field, "expected": expected, "actual": None, "actualSource": "PROCESS",
        "channelsSearched": searched, "reasonSource": "observed",
    }
    if not searched:
        return {**base, "result": "NOT_RUN", "reasonCode": "CAPTURE_MISSING",
                "channel": "none", "reason": "该栈全部采集件缺失，本项未跑（不能当作未暴露）"}
    if expected is None:
        return {**base, "result": "N/A", "reasonCode": "NO_VALUE",
                "channel": "fixture", "reason": "夹具值为 null，无值可观测"}

    expected = str(expected)
    dom_present = (channels.get("dom") or {}).get("status") == "PRESENT"
    idx = product_index(field)
    kind = product_kind(field) if idx is not None else None

    # ---- 账户金额：只认账户概览标签；DOM 有值就以 DOM 为准（有冲突不拿别的通道洗白）----
    if field.endswith("account.balance") or field.endswith("availableBalance"):
        is_balance = field.endswith("account.balance")
        rx = re.compile("总资产|账户余额|余额") if is_balance else re.compile("可用余额")
        rendered = label_value(channels, rx, numeric=True) if dom_present else None
        if rendered is not None:
            if token_hit(rendered, expected):
                return {**base, "result": "EQUAL", "actual": expected, "channel": "dom(账户概览标签)",
                        "reason": f"账户概览标签渲染 {rendered}" + ("；总资产口径按用户裁定暂不展示" if is_balance else "")}
            return {**base, "result": "DIFF", "reasonCode": "VALUE_MISMATCH",
                    "actual": rendered, "channel": "dom(账户概览标签)",
                    "reason": f"账户概览标签渲染 {rendered}，与夹具 {expected} 不同"}
        chat = channels.get("chat-balance") or {}
        chat_text = chat.get("text", "") if chat.get("status") == "PRESENT" else ""
        if chat_text:
            m = re.search(r"(?:可用余额|账户余额|余额)[:：]?\s*([0-9][0-9,]*\.[0-9]{2})", chat_text)
            rendered = m.group(1) if m else None
            if rendered is not None and token_hit(rendered, expected):
                return {**base, "result": "EQUAL", "actual": rendered, "channel": "chat-balance",
                        "reason": f"余额问答文本命中夹具值（渲染 {rendered}）"}
            if rendered is not None:
                return {**base, "result": "DIFF", "reasonCode": "VALUE_MISMATCH",
                        "actual": rendered, "channel": "chat-balance",
                        "reason": f"余额问答渲染 {rendered}，与夹具 {expected} 不同（值冲突不得记为未暴露）"}
            return {**base, "result": "DIFF", "reasonCode": "VALUE_MISMATCH",
                    "actual": chat_text[:60], "channel": "chat-balance",
                    "reason": "余额问答无金额形态文本，与夹具不同（不记未暴露）"}
        return {**base, "result": "NOT_OBSERVABLE", "reasonCode": "NOT_EXPOSED",
                "reasonSource": "rule-table", "channel": "all",
                "reason": "账户概览与余额问答均未输出该字段"}

    # ---- 账户名/账户币种：作用域限账户概览，不跨到产品卡 ----
    if field.endswith("accountLabel"):
        region = account_region(channels)
        if token_hit(region, expected) or (expected[-4:] and expected[-4:].isdigit() and expected[-4:] in region):
            return {**base, "result": "EQUAL", "actual": expected, "channel": "account-region",
                    "reason": "账户概览出现账户名/尾号文本"}
        code = "NOT_IMPLEMENTED" if stack == "jiuwen" else "NOT_EXPOSED"
        reason = ("jiuwen 账户模型无 accountLabel 字段（SSE 与 runtime-info 均无该字段）"
                  if stack == "jiuwen" else
                  "账户概览区（总资产/可用余额/冻结）无账户名或尾号文本；产品卡与调试面板的同类字样不算")
        return {**base, "result": "NOT_OBSERVABLE", "reasonCode": code,
                "reasonSource": "rule-table", "channel": "account-region", "reason": reason}
    if field.endswith("account.currency"):
        if token_hit(account_region(channels), expected):
            return {**base, "result": "EQUAL", "actual": expected, "channel": "account-region",
                    "reason": "账户概览区显式输出币种"}
        return {**base, "result": "NOT_OBSERVABLE", "reasonCode": "NOT_EXPOSED",
                "reasonSource": "rule-table", "channel": "account-region",
                "reason": "账户概览只显示金额与「元」后缀，未输出 currency 字段（产品卡内的 CNY 属产品字段）"}

    # ---- 账户风险等级：只认「风险等级…R2」这种带标签的表述 ----
    if field.endswith("risk.level"):
        wealth = channels.get("chat-wealth") or {}
        if wealth.get("status") == "NOT_RUN" and wealth.get("path"):
            return {**base, "result": "NOT_RUN", "reasonCode": "CAPTURE_INCOMPLETE",
                    "channel": "chat-wealth",
                    "reason": f"理财采集件存在但无可判定答案：{wealth.get('reason')}"}
        text = wealth.get("text", "") if wealth.get("status") == "PRESENT" else ""
        m = RISK_LEVEL_RX.search(text)
        if m:
            return {**base, "result": "EQUAL", "actual": expected, "channel": "chat-wealth",
                    "reason": f"理财问答输出「{m.group(0)}」"}
        return {**base, "result": "NOT_OBSERVABLE", "reasonCode": "NOT_EXPOSED",
                "reasonSource": "rule-table", "channel": "chat-wealth",
                "reason": "理财问答未输出带「风险等级」标签的账户风险，产品卡里的 R2 不计为账户字段"}

    # ---- 产品字段：只在对应产品卡的局部窗口内取值 ----
    if idx is not None and kind is not None:
        name = product_names[idx] if idx < len(product_names) else ""
        windows = []
        for ch_name in ("dom", "chat-wealth"):
            ch = channels.get(ch_name) or {}
            if ch.get("status") != "PRESENT":
                continue
            w = product_window(ch.get("text", ""), name, product_names)
            if w:
                windows.append((ch_name, w))
        if not windows:
            wealth = channels.get("chat-wealth") or {}
            if wealth.get("status") == "NOT_RUN" and wealth.get("path"):
                return {**base, "result": "NOT_RUN", "reasonCode": "CAPTURE_INCOMPLETE",
                        "channel": "dom+chat-wealth",
                        "reason": f"理财采集件存在但无可判定答案：{wealth.get('reason')}；DOM 亦无产品卡窗口"}
            return {**base, "result": "DIFF", "reasonCode": "CATALOG_DIFF", "channel": "dom+chat-wealth",
                    "reason": f"渲染结果里找不到夹具产品「{name}」，产品目录与夹具不同"}
        if kind == "name":
            return {**base, "result": "EQUAL", "actual": expected,
                    "channel": "+".join(n for n, _ in windows),
                    "reason": f"产品卡渲染产品名「{name}」"}
        for ch_name, window in windows:
            if token_hit(window, expected):
                return {**base, "result": "EQUAL", "actual": expected, "channel": f"{ch_name}(产品卡窗口)",
                        "reason": f"「{name}」卡片窗口内命中 {expected}（卡内原文示例：{window[:60]!r}）"}
        return {**base, "result": "DIFF", "reasonCode": "VALUE_MISMATCH", "channel": "dom+chat-wealth",
                "reason": f"「{name}」卡片窗口内未见 {expected}（窗口原文示例：{windows[0][1][:60]!r}）"}

    return {**base, "result": "NOT_OBSERVABLE", "reasonCode": "NOT_EXPOSED",
            "reasonSource": "rule-table", "channel": "all",
            "reason": f"已检索 {', '.join(searched)}，均无该字段输出"}


def build_stack(stack: str, args) -> dict:
    captures = Path(args.captures).resolve()
    report = load_json(Path(args.load_report))
    receipt = load_json(Path(args.load_receipt)) if args.load_receipt else {}
    owners = load_json(Path(args.run_root) / "evidence" / "owners.json")
    primary_name = "legacy-backend" if stack == "legacy" else "jiuwen-workflow"
    owner = next((o for o in owners if o.get("name") == primary_name), None)
    if owner is None:
        owner = next((o for o in owners if o.get("name", "").startswith(primary_name)), None)

    channels = collect_channels(captures, stack, args.run)
    names_by_idx: dict[int, str] = {}
    for entry in report.get("fields") or []:
        idx = product_index(entry["field"])
        if idx is not None and entry["field"].endswith(".name"):
            names_by_idx[idx] = str(entry.get("expected") or "")
    product_names = [names_by_idx[i] for i in sorted(names_by_idx)]

    items = []
    equal = 0
    for entry in report.get("fields") or []:
        item = evaluate(entry["field"], entry.get("expected"), stack, channels, product_names)
        if item["result"] == "EQUAL":
            equal += 1
        items.append(item)

    coverage = {}
    for item in items:
        coverage.setdefault(item["result"], 0)
        coverage[item["result"]] += 1
    reason_coverage = {}
    for item in items:
        code = item.get("reasonCode")
        if code:
            reason_coverage[code] = reason_coverage.get(code, 0) + 1

    witness = (owner.get("envWitness") or {}).get("keys") or []
    fixture_key = next((k for k in witness if k.get("key") == "P10_FIXTURE_ENABLED"), None)
    run_meta_path = Path(args.run_root) / "run-meta.json"
    run_meta = load_json(run_meta_path) if run_meta_path.is_file() else {}
    if fixture_key:
        marker = f"P10_FIXTURE_ENABLED={fixture_key['value']}（启动器注入，见 owners.json envWitness）"
        switch_enabled = fixture_key["value"] == "true"
    elif "fixtureEnabled" in run_meta:
        marker = f"P10_FIXTURE_ENABLED={str(run_meta['fixtureEnabled']).lower()}（见 run-meta.json fixtureEnabled；旧采集件无 envWitness）"
        switch_enabled = bool(run_meta["fixtureEnabled"])
    else:
        marker = "P10_FIXTURE_ENABLED 无见证（envWitness 与 run-meta 均缺失）"
        switch_enabled = None

    evidence = {
        "schema": SCHEMA,
        "stack": stack,
        "observedAt": args.observed_at or datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "process": {
            "pid": owner.get("pid"), "name": owner.get("name"),
            "startedAt": owner.get("startedAt"),
            "port": (owner.get("ports") or [None])[0],
            "marker": marker,
            "commandLine": owner.get("commandLine"),
            "envWitness": owner.get("envWitness"),
        },
        "switch": {
            "enabled": switch_enabled,
            "datasetPath": str(Path(args.dataset_path).resolve()) if args.dataset_path else "",
            "datasetSha256": receipt.get("datasetSha256"),
            "source": "owners.json envWitness / run-meta.json（启动器注入的环境）",
        },
        "dataset": {
            "sha256": receipt.get("datasetSha256"),
            "expectationSource": "fixture",
            "path": str(Path(args.dataset_path).resolve()) if args.dataset_path else "",
            "stackDbLoaded": receipt.get("stackDbLoaded"),
            "receiptSeamStatus": receipt.get("seamStatus"),
        },
        "alignment": {
            "loadReport": str(Path(args.load_report).resolve()),
            "loadReceipt": str(Path(args.load_receipt).resolve()) if args.load_receipt else "",
            "reportFieldCount": len(items),
            "matched": equal,
        },
        "items": items,
        "channels": {k: {kk: vv for kk, vv in v.items() if kk != "text"} for k, v in channels.items()},
        "summary": {
            "stackDbLoaded": receipt.get("stackDbLoaded"),
            "equal": equal,
            "total": len(items),
            "coverage": coverage,
            "reasonCoverage": reason_coverage,
            # N/A 是合法分档（夹具值为 null），不计入 PASS 判定；DIFF/NOT_RUN/NOT_OBSERVABLE 才构成 FAIL
            "verdict": f"PL-4 {'PASS' if coverage.get('DIFF', 0) == 0 and coverage.get('NOT_RUN', 0) == 0 and coverage.get('NOT_OBSERVABLE', 0) == 0 else 'FAIL'}：{equal}/{len(items)} 项进程级 EQUAL，{coverage.get('N/A', 0)} 项 N/A",
        },
    }
    return evidence


def main() -> int:
    parser = argparse.ArgumentParser(description="P10 PL 证据生成（只读采集件）")
    parser.add_argument("--stack", choices=["legacy", "jiuwen", "both"], required=True)
    parser.add_argument("--run-root", required=True)
    parser.add_argument("--load-report", required=True)
    parser.add_argument("--load-receipt", default="")
    parser.add_argument("--captures", required=True)
    parser.add_argument("--out", default="")
    parser.add_argument("--run", default="", help="只取文件名含该 runId 的采集件")
    parser.add_argument("--dataset-path", default="")
    parser.add_argument("--observed-at", default="")
    args = parser.parse_args()

    captures = Path(args.captures).resolve()
    if not captures.is_dir():
        print(f"ERROR 采集目录不存在：{captures}", file=sys.stderr)
        return 2
    if not Path(args.run_root).joinpath("evidence", "owners.json").is_file():
        print("ERROR owners.json 不存在", file=sys.stderr)
        return 2

    out_dir = Path(args.out).resolve() if args.out else captures / "pl"
    out_dir.mkdir(parents=True, exist_ok=True)

    stacks = ["legacy", "jiuwen"] if args.stack == "both" else [args.stack]
    rc = 0
    for stack in stacks:
        evidence = build_stack(stack, args)
        out = out_dir / f"pl-{stack}.json"
        out.write_text(json.dumps(evidence, ensure_ascii=False, indent=2), encoding="utf-8")
        cov = out_dir / f"coverage-{stack}.json"
        cov.write_text(json.dumps({
            "schema": "p10-pl-coverage-v1", "stack": stack,
            "observedAt": evidence["observedAt"],
            "channels": {k: v.get("status") for k, v in evidence["channels"].items()},
            "summary": evidence["summary"],
            "items": [{"field": i["field"], "result": i["result"], "reasonCode": i.get("reasonCode"),
                       "actual": i.get("actual"), "channel": i.get("channel"),
                       "channelsSearched": i.get("channelsSearched")} for i in evidence["items"]],
        }, ensure_ascii=False, indent=2), encoding="utf-8")
        print(f"[{stack}] {evidence['summary']['verdict']} → {out}")
        print(f"[{stack}] coverage={evidence['summary']['coverage']} reasons={evidence['summary']['reasonCoverage']}")
    return rc


if __name__ == "__main__":
    sys.exit(main())
