import React from 'react';
import { describe, expect, test } from 'vitest';
import { render, screen } from '@testing-library/react';
import { buildTvdTrace } from '../tvdModel';
import InspectorPanel from '../InspectorPanel';

const PYTHON = { 'obs.identity.mapping_profile': 'openjiuwen-v1',
  'obs.identity.producer_flavor': 'oj-python-highcode', 'obs.identity.service_language': 'python' };
const JAVA = { ...PYTHON, 'obs.identity.producer_flavor': 'oj-java-develop', 'obs.identity.service_language': 'java' };
function fixture(raw, identity = PYTHON, key = 'gen_ai.input.messages', extra = {}) {
  return { traceId: 'format-contract', systemKey: 'native-jiuwen', totalDurationMs: 100,
    spanTree: [{ spanId: 'model', operationName: 'llm.call', spanKind: 'GEN_AI', durationMs: 100,
      statusCode: 'OK', attributes: { ...identity, [key]: raw }, children: [], ...extra }],
    waterfallSpans: [{ spanId: 'model', startOffsetMs: 0, durationMs: 100 }] };
}
function project(raw, identity, key, extra) {
  const trace = fixture(raw, identity, key, extra);
  const before = JSON.stringify(trace);
  const tvd = buildTvdTrace(trace, { redactUserData: false });
  expect(JSON.stringify(trace)).toBe(before);
  return tvd.byId.get('model');
}

describe('OJ-TRACE-05 actual TVD projection', () => {
  test('historical Python dict/list repr becomes actual role messages, not quoted raw text', () => {
    const io = project("[{'role': 'system', 'content': 'rules'}, {'role': 'user', 'content': 'balance', 'ok': True, 'optional': None}]").io.in;
    expect(io).toMatchObject({ valueStatus: 'PARSED', valueFormat: 'PYTHON_REPR' });
    expect(io.msgs.system).toEqual([{ role: 'SYSTEM', text: 'rules' }]);
    expect(io.msgs.current).toEqual([{ role: 'USER', text: 'balance' }]);
    expect(JSON.parse(io.text)[1]).toMatchObject({ ok: true, optional: null });
  });
  test.each([JAVA, PYTHON])('current declared producer JSON stays JSON (%j)', (identity) => {
    const io = project('[{"role":"user","content":"balance"}]', identity, 'gen_ai.prompt').io.in;
    expect(io).toMatchObject({ valueStatus: 'PARSED', valueFormat: 'JSON' });
    expect(io.msgs.current).toEqual([{ role: 'USER', text: 'balance' }]);
  });
  test('Java never switches to the Python parser', () => {
    const raw = "[{'role': 'user', 'content': 'balance'}]";
    expect(project(raw, JAVA).io.in).toMatchObject({ text: raw, valueStatus: 'VALUE_FORMAT_FALLBACK', msgs: null });
  });
  test('Python tuple and escaped quote/backslash/newline preserve content', () => {
    const io = project("({'role': 'user', 'content': 'it\\\'s \\\\ ok\\nnext'},)").io.in;
    expect(io.valueStatus).toBe('PARSED');
    expect(JSON.parse(io.text)[0].content).toBe("it's \\ ok\nnext");
  });
  test('Python completion outputs wrapper does not turn other metadata into a response', () => {
    const io = project("{'outputs': [{'role': 'assistant', 'content': 'done'}], 'internal': 'not-a-message'}", PYTHON, 'gen_ai.completion').io.out;
    expect(io.valueStatus).toBe('PARSED');
    expect(JSON.parse(io.text)).toEqual([{ role: 'assistant', content: 'done' }]);
    expect(io.text).not.toContain('not-a-message');
  });
  test('canonical governed IO beats producer message projection', () => {
    const node = project("[{'role':'user','content':'old'}]", PYTHON, 'gen_ai.prompt', { ioPrompt: '[USER] canonical' });
    expect(node.io.in.msgs.current).toEqual([{ role: 'USER', text: 'canonical' }]);
    expect(node.io.in.valueFormat).toBeUndefined();
  });
  test('standard messages beat older prompt alias', () => {
    const trace = fixture('[{"role":"user","content":"standard"}]');
    trace.spanTree[0].attributes['gen_ai.prompt'] = "[{'role':'user','content':'legacy'}]";
    expect(buildTvdTrace(trace).byId.get('model').io.in.msgs.current[0].text).toBe('standard');
  });
  test.each([{}, { ...PYTHON, 'obs.identity.mapping_profile': 'legacy-local-v1' },
    { ...PYTHON, 'obs.identity.service_language': 'java' }, { ...PYTHON, 'obs.identity.producer_flavor': 'studio' }])(
  'unknown/contradictory declarations never acquire a parser (%j)', (identity) => {
    const raw = "[{'role':'user','content':'no-guess'}]";
    expect(project(raw, identity).io.in).toMatchObject({ valueStatus: 'UNDECLARED', text: raw, msgs: null });
  });
  test.each(["[{'role':'user','content':__import__('os').getcwd()}]",
    "[Message(role='user', content='no')]", "[{'role':'user','role':'assistant'}]",
    "[{'__proto__': {'polluted': True}}]", "[{'constructor': {}}]", "[{'content': 'unterminated}]",
    '[{"role":"user"}] trailing', '[{"role":"user","role":"assistant"}]',
    '[{"prototype":{}}]', '[1e9999]', '42'])('invalid input remains explicit fallback: %s', (raw) => {
      const io = project(raw).io.in;
      expect(io.valueStatus).toBe('VALUE_FORMAT_FALLBACK');
      expect(io.msgs).toBeNull();
      expect({}.polluted).toBeUndefined();
    });
  test.each(['['.repeat(26) + '0' + ']'.repeat(26), '[' + '0,'.repeat(4096) + '0]',
    '[{"role":"user","content":"' + 'a'.repeat(32768) + '"}]'])('oversized inputs have a bounded fallback', (raw) => {
    expect(project(raw).io.in.valueStatus).toBe('VALUE_FORMAT_FALLBACK');
  });
  test('decoded secrets are masked even when Demo display redaction is off', () => {
    const raw = '[{"role":"user","content":"密钥\\u0073k-abcdefgh1234 手机\\u00313800138000 身份\\u0031101101199001011234 卡\\u003622202123456789012"}]';
    const io = project(raw, JAVA).io.in;
    expect(io.valueStatus).toBe('PARSED');
    expect(io.msgs.current[0].text).not.toMatch(/sk-abcdefgh1234|13800138000|110110199001011234|622202123456789012/);
    expect(io.msgs.current[0].text).toContain('[REDACTED_KEY]');
    const python = project("[{'role':'user','content':'密钥\\x73k-abcdefgh1234'}]").io.in;
    expect(python.msgs.current[0].text).toBe('密钥[REDACTED_KEY]');
  });
  test('Inspector tells the user the actual representation and explicit failure', () => {
    const tvd = buildTvdTrace(fixture("[{'role':'user','content':'balance'}]", JAVA));
    const span = tvd.byId.get('model');
    render(<InspectorPanel tvd={tvd} span={span} activeTab="in" onTabChange={() => {}} curRound={0} onRoundChange={() => {}} onLocate={() => {}} onOpenReader={() => {}} />);
    expect(screen.getByTestId('tvd-io-format-in')).toHaveTextContent('VALUE_FORMAT_FALLBACK');
    expect(screen.getByTestId('tvd-io-format-in')).toHaveTextContent('未解析');
  });
  test('unsafe integer metadata never becomes a rounded successful projection', () => {
    const io = project('[{"role":"user","content":"balance","request":9007199254740993}]', JAVA).io.in;
    expect(io.valueStatus).toBe('VALUE_FORMAT_FALLBACK');
    expect(io.text).toContain('9007199254740993');
    const safe = project('[{"role":"user","content":"balance","request":9007199254740991}]', JAVA).io.in;
    expect(safe.valueStatus).toBe('PARSED');
    expect(JSON.parse(safe.text)[0].request).toBe(9007199254740991);
  });
  test('generic non-Jiuwen JSON keeps its existing role rendering without a false unparsed claim', () => {
    const tvd = buildTvdTrace(fixture('[{"role":"user","content":"generic balance"}]', {}));
    const span = tvd.byId.get('model');
    expect(span.io.in.msgs.current).toEqual([{ role: 'USER', text: 'generic balance' }]);
    render(<InspectorPanel tvd={tvd} span={span} activeTab="in" onTabChange={() => {}} curRound={0} onRoundChange={() => {}} onLocate={() => {}} onOpenReader={() => {}} />);
    expect(screen.getByTestId('tvd-io-format-in')).toHaveTextContent('UNDECLARED');
    expect(screen.getByTestId('tvd-io-format-in')).not.toHaveTextContent('未解析');
  });
});
