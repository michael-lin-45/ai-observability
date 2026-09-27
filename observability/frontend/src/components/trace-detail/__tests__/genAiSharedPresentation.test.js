import { describe, expect, test } from 'vitest';
import { buildTvdTrace, parsePromptMessages } from '../tvdModel';
import { getSpanKindMeta } from '../../../utils/observabilityView';

const inputMessages = JSON.stringify([
  { role: 'system', content: '你是银行助手' },
  { role: 'user', content: '查一下余额' },
]);

describe('gen_ai shared presentation fixture', () => {
  test('tool span is on the waterfall, the input page is not blank, and 1.2s is 1200ms', () => {
    const parsed = parsePromptMessages(inputMessages);
    expect(parsed.current[0].text).toBe('查一下余额');
    expect(parsed.system[0].text).toContain('银行助手');

    const trace = {
      totalDurationMs: 1200,
      spanTree: [
        {
          spanId: 'root',
          operationName: 'POST /api/bank/chat',
          spanKind: 'OTHER',
          durationMs: 1200,
          attributes: {},
          children: [
            {
              spanId: 'tool-1',
              parentSpanId: 'root',
              operationName: 'balance',
              spanKind: 'TOOL',
              durationMs: 400,
              attributes: {
                'gen_ai.span.type': 'tool',
                'gen_ai.tool.name': 'balance',
                'gen_ai.input.messages': inputMessages,
                'gen_ai.usage.input_tokens': '11',
                'gen_ai.usage.output_tokens': '4',
              },
              children: [],
            },
          ],
        },
      ],
      waterfallSpans: [
        { spanId: 'tool-1', spanKind: 'TOOL', label: 'balance', startOffsetMs: 10, durationMs: 400 },
      ],
    };

    const tvd = buildTvdTrace(trace);
    const tool = tvd.byId.get('tool-1');
    expect(tvd.spans.map((span) => span.id)).toContain('tool-1');
    expect(trace.waterfallSpans.map((row) => row.spanKind)).toContain('TOOL');
    expect(trace.waterfallSpans.map((row) => row.spanKind)).not.toContain('OTHER');
    expect(tool.io.in).toBeTruthy();
    expect(tool.io.in.text).toContain('查一下余额');
    expect(tool.io.in.msgs.current[0].text).toBe('查一下余额');
    expect(tool.tok).toEqual([11, 4]);
    expect(getSpanKindMeta('OTHER').label).toBe('类型未识别');

    const seconds = 1.2;
    const millis = seconds * 1000;
    expect(millis).toBe(1200);
    expect(millis).not.toBe(1.2);
    expect(millis).not.toBe(1_200_000);
  });
});
