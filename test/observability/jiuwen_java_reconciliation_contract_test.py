#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""载体对账工具的合同测试：它读的 JSON 键**必须**是平台 VO 真发出来的键。

为什么要有它：2026-10-14 实跑时，`jiuwen_java_carrier_reconciliation.py` 的
"trace 详情里能看到业务 span" 这条断言一直红。查下来不是平台缺数据，而是**我们自己的
脚本读了 `payload["spans"]` / `payload["observations"]` 两个平台从不发出的键**
（`TraceDetailVO` 发的是 `spanTree` 与 `collectedSpans`），于是把"数据其实到了"
误判成"数据没到" —— 这正是本仓老规矩"实跑红先怀疑脚本漏的合同步骤"的又一起。

所以这里不做通用断言，只做一件可核的事：**把脚本用到的键名与后端 DTO 源码里的字段名对表**。
平台改了字段名或脚本用了不存在的键，本测试立刻红。

运行：python test/observability/jiuwen_java_reconciliation_contract_test.py
退出码 0 = 合同成立。
"""

from __future__ import annotations

import pathlib
import re
import sys

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(HERE))

import jiuwen_java_carrier_reconciliation as rec  # noqa: E402

VO_FIELDS = {
    'TraceDetailVO': ROOT / 'observability/backend/src/main/java/com/observability/dto/TraceDetailVO.java',
    'SpanNodeVO': ROOT / 'observability/backend/src/main/java/com/observability/dto/SpanNodeVO.java',
}

failures: list[str] = []


def vo_fields(path: pathlib.Path) -> set[str]:
    """从 Java DTO 源码里抽字段名（`private <类型> <名字>;`）。"""
    src = path.read_text(encoding='utf-8')
    return set(re.findall(r'^\s*private\s+[\w<>,\[\]\s]+\s+(\w+)\s*[;=]', src, re.M))


def expect(cond: bool, msg: str) -> None:
    if not cond:
        failures.append(msg)


detail_fields = vo_fields(VO_FIELDS['TraceDetailVO'])
span_fields = vo_fields(VO_FIELDS['SpanNodeVO'])

# 1) 平台确实发出 spanTree / collectedSpans，且**没有** spans / observations
expect('spanTree' in detail_fields, 'TraceDetailVO 已无 spanTree 字段，本测试需同步改')
expect('collectedSpans' in detail_fields, 'TraceDetailVO 已无 collectedSpans 字段，本测试需同步改')
expect('spans' not in detail_fields and 'observations' not in detail_fields,
       '平台 VO 出现了 spans/observations 字段，脚本口径需重读')

# 2) 递归展平必须走真实键名，且能吃 children
tree = [{
    'operationName': 'chain.BalanceAgent', 'spanKind': 'AGENT',
    'children': [{'operationName': 'tool.query_balance', 'spanKind': 'TOOL', 'children': []}],
}, {'operationName': 'llm.qwen3.8-27b', 'spanKind': 'LLM', 'children': []}]
flat = rec.flatten_spans({'spanTree': tree})
expect([s['operationName'] for s in flat] ==
       ['chain.BalanceAgent', 'tool.query_balance', 'llm.qwen3.8-27b'],
       f'flatten_spans 未按 spanTree + children 展平，实得 {[s["operationName"] for s in flat]}')

# 3) 只喂平台从不发出的键 ⇒ 必须得空（证明断言不会把"脚本读错键"伪装成"平台没数据"）
expect(rec.flatten_spans({'spans': [{'operationName': 'ghost'}]}) == [],
       'flatten_spans 仍在读平台不存在的 spans 键')

# 4) 脚本取 span 名只能用 SpanNodeVO 真有的字段
names = {s['operationName'] for s in rec.flatten_spans({'collectedSpans': [
    {'operationName': 'chain.BalanceAgent', 'children': []}]})}
expect(names == {'chain.BalanceAgent'}, 'collectedSpans 未被采纳')
expect('operationName' in span_fields, 'SpanNodeVO 已无 operationName 字段，本测试需同步改')

# 5) 归属与根服务名也只能用真实字段
payload = {'systemKey': 'mobile-bank-jiuwen-java', 'rootServiceName': 'balance-agent',
           'sessionId': 'bank-x', 'spanTree': tree}
view = rec.summarize_detail(payload)
expect(view['systemKey'] == 'mobile-bank-jiuwen-java', 'systemKey 取值失败')
expect(view['rootServiceName'] == 'balance-agent',
       'rootServiceName 未取到（SpanNodeVO 无逐 span serviceName，只能取 trace 级根服务名）')
expect(view['spanCount'] == 3, f'详情 span 计数应为展平后的 3，实得 {view["spanCount"]}')

# 6) 预登记那一级的到达证据只能来自 span-stats：按 serviceName 挑样本，
#    没有匹配样本必须返回空——**不得**把"列表查不到"当成"到达已证"（空转断言的源头）
stats = {'totalSpans': 434782,
         'rootSpanSamples': [{'traceId': 't1', 'serviceName': 'balance-agent',
                              'opName': 'chain.BalanceAgent', 'startTime': '2026-10-14T04:11:20Z'},
                             {'traceId': 't2', 'serviceName': 'native-jiuwen-e2e',
                              'opName': 'agent.agent.work.normal.x', 'startTime': 'x'}]}
mine = rec.pick_carrier_spans(stats, ['balance-agent'])
expect([s['traceId'] for s in mine] == ['t1'], f'span-stats 未按载体服务名筛样，实得 {mine}')
expect(rec.pick_carrier_spans({'rootSpanSamples': []}, ['balance-agent']) == [],
       '空 span-stats 必须返回空：预登记腿没有样本时不得判"到达已证"')

# 7) Q9 换基线之后，判据**不许写死模型名**：LLM span 名要由当次 `modelName` 推出来
#    （形态实测两档都对：`llm.qwen3.8-27b`、`llm.qwen3.7-flash` ⇒ `llm.` + 模型名）
llm_name = getattr(rec, 'llm_span_name', None)
expect(callable(llm_name),
       'rec.llm_span_name 不存在 —— Q9 批复要求 span 名跟着当次 modelName 走，不能写死某一个模型')
if callable(llm_name):
    expect(llm_name('qwen3.7-flash') == 'llm.qwen3.7-flash',
           'llm_span_name 不是 "llm." + modelName 形态，实得 %r' % llm_name('qwen3.7-flash'))
    expect(llm_name('  qwen3.8-27b  ') == 'llm.qwen3.8-27b',
           'llm_span_name 没剥空白，实得 %r' % llm_name('  qwen3.8-27b  '))
    expect(llm_name('') == '', '没给 modelName 时 llm_span_name 必须给空串（不造一个名字出来）')

matches = getattr(rec, 'llm_span_matches', None)
expect(callable(matches), 'rec.llm_span_matches 不存在 —— 对账判据需要它，且必须能返回"不判"')
if callable(matches):
    names = ['chain.BalanceAgent', 'llm.qwen3.7-flash', 'tool.query_balance']
    expect(matches(names, 'qwen3.7-flash') is True,
           '当次模型名对上时必须 True，实得 %r' % matches(names, 'qwen3.7-flash'))
    # 反向控制：换个模型名还判 True ⇒ 这条断言就是空转
    expect(matches(names, 'qwen3.8-27b') is False,
           '模型名不对还判 True ⇒ 断言没咬人，实得 %r' % matches(names, 'qwen3.8-27b'))
    expect(matches(names, '') is None,
           '没给 modelName 必须返回 None（不判），不得当成通过 —— 静默放宽是 Q9 明令禁止的')

# 8) 反写死：对账脚本源码里不许出现写死的 LLM span 字面量
src = (HERE / 'jiuwen_java_carrier_reconciliation.py').read_text(encoding='utf-8')
literals = sorted(set(re.findall(r"['\"]llm\.[A-Za-z0-9.\-]+['\"]", src)))
expect(not literals,
       '对账脚本里出现写死的 LLM span 字面量 %s —— Q9 之后必须按当次 modelName 推' % literals)


if failures:
    for f in failures:
        print('FAIL  ' + f)
    print('合同测试失败 %d 条' % len(failures))
    sys.exit(1)
print('OK  jiuwen_java_carrier_reconciliation 读键与 span 命名合同成立（8 组）')
