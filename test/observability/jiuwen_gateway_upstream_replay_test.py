#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""真上游 SSE 录制回放：网关必须从**上游真发出来的结构**出卡，且不得把正文发两遍。

为什么单独有这一件（而不是继续用合成 dict）：`jiuwen_java_bank_chat_gateway_test.py`
钉的是"翻译规则本身对不对"，它的输入是我手写的 chunk dict —— 于是它**证不了上游到底发不发
这份结构**。这一件把输入换成载体真跑录制的原始 SSE 块序列（夹具头部带 provenance），
所以它同时回答两个问题：① 入口（`intent-bank-router`）那条路到底有没有结构化 `tool_output`；
② 网关在真流上会不会重复正文 / 凭空造卡。

夹具来源（`test/observability/fixtures/jiuwen-upstream-streams/*.jsonl`，逐行一个 `data:` 块）：
* `leaf-direct-balance` = `tmp/test/jiuwen-bank-run/20261016-052027/turn-balance.json`
  （runner `-Only balance-agent`，叶子直连，`tool_output.payload.content` 是 dict）；
* `entry-delegated-balance` = `tmp/test/jiuwen-bank-run/20261016-053910/turn-balance.json`
  （入口 → a2a 委托叶子，模型 `qwen3.7-flash`，应答 295,135B 那一轮）。
  ★ 这一份的叶子结构**不在顶层**：入口把叶子的每一块转发成
  `{'content': <叶子的 QueryChunk>, 'metadata': {'agentEvent': {'type': 'output'}}}`
  （顶层 `type` 为空），实测里面确有 `tool_output` 且 `content` 是
  `{'balance': 12800.5, 'currency': 'CNY', 'account': '当前账户', 'status': 'COMPLETED'}`。

跑法：`python test/observability/jiuwen_gateway_upstream_replay_test.py`（退出码 0=全成立）。
只用标准库，不联网、不起载体 —— 输入是录制件，翻译层是纯函数。
"""

from __future__ import annotations

import json
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'demo' / 'mobile-bank-jiuwen-java' / 'adapter' / 'chat-gateway'))

from gateway import translate_stream                            # noqa: E402

FIXTURES = ROOT / 'test' / 'observability' / 'fixtures' / 'jiuwen-upstream-streams'
failures = []


def expect(cond, msg):
    if not cond:
        failures.append(msg)


def load(name):
    path = FIXTURES / (name + '.jsonl')
    if not path.exists():
        expect(False, '夹具缺失：%s（真上游录制回放没法跑）' % path)
        return []
    return [json.loads(line) for line in
            path.read_text(encoding='utf-8').splitlines()
            if line.strip() and not line.startswith('#')]


def texts(events, kind='CHUNK'):
    return [e.get('content') for e in events if e.get('type') == kind]


def answer_of(chunks):
    """上游真给的全文（顶层 `answer.payload.output`），用来对照"正文只发一遍"。"""
    for c in chunks:
        if c.get('type') == 'answer':
            return ((c.get('payload') or {}).get('output') or '')
    return ''


def nested_tool_output(chunks):
    """把入口转发件里的叶子 `tool_output` 挑出来（结构在 `content` 里、顶层无 `type`）。"""
    out = []
    for c in chunks:
        ae = (c.get('metadata') or {}).get('agentEvent') or {}
        body = c.get('content')
        if ae.get('type') == 'output' and isinstance(body, dict) and body.get('type') == 'tool_output':
            out.append(body)
    return out


def card_total(events):
    for e in events:
        for card in (e.get('cards') or []):
            if card.get('kind') == 'account':
                return (card.get('account') or {}).get('total')
    return None


# ── 1) 叶子直连：正向控制 —— 结构真在顶层时，卡必须直发且量取自结构 ────────────
leaf = load('leaf-direct-balance')
leaf_events = translate_stream(leaf)
leaf_cards = [c for e in leaf_events for c in (e.get('cards') or [])]
expect([e['type'] for e in leaf_events][-1] == 'COMPLETE',
       '叶子直连收尾应为 COMPLETE，实得 %s' % [e['type'] for e in leaf_events][-3:])
expect(any(c.get('kind') == 'account' for c in leaf_cards),
       '叶子直连必须从顶层 tool_output 出 account 卡，实得 %s' % leaf_cards)
expect(all(c.get('source') == 'server' for c in leaf_cards),
       '网关直发的卡 source 必须是 server（前端 richParse 才让位），实得 %s'
       % [c.get('source') for c in leaf_cards])
expect(card_total(leaf_events) == '12,800.50',
       '卡上的余额必须取自上游结构量 12800.5（千分位两位小数），实得 %r' % card_total(leaf_events))
expect(''.join(texts(leaf_events)) == answer_of(leaf),
       '叶子直连正文必须与上游全文一致且不重复：拼接 %r / 上游 %r'
       % (''.join(texts(leaf_events)), answer_of(leaf)))

# ── 2) 入口委托：这一轮要解的那半 —— 结构在转发件里也得认 ────────────────────
entry = load('entry-delegated-balance')
expect(len(nested_tool_output(entry)) == 1,
       '夹具里应恰好有 1 条入口转发出来的叶子 tool_output（实测形状），实得 %d'
       % len(nested_tool_output(entry)))
entry_events = translate_stream(entry)
entry_cards = [c for e in entry_events for c in (e.get('cards') or [])]
expect([e['type'] for e in entry_events][-1] == 'COMPLETE',
       '入口委托收尾应为 COMPLETE，实得 %s' % [e['type'] for e in entry_events][-3:])
expect(any(c.get('kind') == 'account' for c in entry_cards),
       '★ 入口委托也必须出 account 卡：上游把叶子块转发成 '
       'metadata.agentEvent.type=output 的 content 件，里面确有结构化 tool_output '
       '（夹具实测），网关不认它就是**把真到了的结构丢掉**、让前端退回按措辞猜卡。实得 %s'
       % entry_cards)
expect(card_total(entry_events) == '12,800.50',
       '入口那条卡上的余额也必须取自转发件里的结构量，实得 %r' % card_total(entry_events))

# ── 3) 反控制 A：正文不得因为认了转发件而被发两遍 ────────────────────────────
entry_chunk_text = ''.join(texts(entry_events))
expect(entry_chunk_text == answer_of(entry),
       '入口正文只能来自顶层增量/全文其中一条，不得把叶子转发的同句再铺一遍：'
       '拼接 %r / 上游 %r' % (entry_chunk_text, answer_of(entry)))
def is_reasoning(chunk):
    inner = chunk.get('content')
    return chunk.get('type') == 'llm_reasoning' or (
        isinstance(inner, dict) and inner.get('type') == 'llm_reasoning'
    )


expect(any(is_reasoning(chunk) for chunk in entry), '历史录制必须覆盖供应商原文输入')
expect(not any(event.get('type') == 'THINK' for event in entry_events),
       '普通银行 SSE 不透传供应商原文')
without_reasoning = translate_stream(chunk for chunk in entry if not is_reasoning(chunk))
expect(without_reasoning == entry_events, '有无供应商原文的正文、卡片与终态必须相同')

# ── 4) 反控制 B：把结构源拿掉就必须不出卡（证明卡不是从文案猜出来的） ─────────
without_nested = [c for c in entry
                  if not ((c.get('metadata') or {}).get('agentEvent') or {}).get('type')
                  == 'output' or not isinstance(c.get('content'), dict)
                  or c['content'].get('type') != 'tool_output']
ev_no = translate_stream(without_nested)
expect(all(not e.get('cards') for e in ev_no),
       '删掉入口转发件里的叶子 tool_output 后**不得**再出卡（还出卡就是从正文猜的）：%s'
       % [e.get('cards') for e in ev_no if e.get('cards')])
expect(''.join(texts(ev_no)) == entry_chunk_text,
       '只删结构件不得改变正文：删后 %r / 删前 %r' % (''.join(texts(ev_no)), entry_chunk_text))

# ── 5) 反控制 C：转发件里是话术串而不是 dict ⇒ 不出卡 ────────────────────────
prose = []
for c in entry:
    ae = ((c.get('metadata') or {}).get('agentEvent') or {})
    body = c.get('content')
    if ae.get('type') == 'output' and isinstance(body, dict) and body.get('type') == 'tool_output':
        body = dict(body)
        body['payload'] = dict(body.get('payload') or {})
        body['payload']['content'] = '您的当前账户余额为 12800.5 CNY。'   # 话术，非结构量
        c = dict(c)
        c['content'] = body
    prose.append(c)
ev_prose = translate_stream(prose)
expect(all(not e.get('cards') for e in ev_prose),
       '转发件 content 是自然语言时不得出卡（I-4：不从展示文案反推结构）：%s'
       % [e.get('cards') for e in ev_prose if e.get('cards')])

# ── 6) 确定性：同一份输入两次翻译结果必须逐字相同 ─────────────────────────────
expect(translate_stream(entry) == entry_events, '同一份录制回放两次结果必须一致')

if failures:
    for f in failures:
        print('FAIL  ' + f)
    print('真上游录制回放失败 %d 条' % len(failures))
    sys.exit(1)

print('OK  真上游录制回放成立（6 组：叶子直连正向、入口委托认转发件、正文不重复、'
      '供应商原文关闭、删结构源不出卡、话术不出卡）')
