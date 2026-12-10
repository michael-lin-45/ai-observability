import React from 'react';
import { fireEvent, render, screen, within } from '@testing-library/react';
import { expect, test, vi } from 'vitest';
import WaterfallView from '../WaterfallView';
import { buildTvdTrace } from '../tvdModel';

function show(durationMs, extra = {}, ...children) {
  const tvd = buildTvdTrace({ traceId: 'scale-proof', durationMs, ...extra,
    spanTree: [{ spanId: 'root', operationName: 'http.request', spanKind: 'HTTP',
      durationMs: durationMs ?? 517, children }],
    waterfallSpans: [{ spanId: 'root', startOffsetMs: 0, durationMs: durationMs ?? 517 },
      ...children.map(child => ({ spanId: child.spanId, startOffsetMs: 300, durationMs: child.durationMs }))],
  });
  const onSelect = vi.fn();
  const view = render(<WaterfallView tvd={tvd} expanded={new Set(tvd.order)} selectedId={null}
    hiddenSet={new Set()} dimSet={new Set()} halfSet={new Set()} loopExpanded={new Set()}
    slowMarks={{ rankOf: new Map(), aggCount: new Map() }} onToggle={() => {}}
    onSelect={onSelect} onRowKeyDown={() => {}} onCollapseAll={() => {}} onHoverSpan={() => {}}
    businessFilterOn={false} onToggleBusinessFilter={() => {}} />);
  return { ...view, onSelect };
}

test('unavailable positive raw root keeps selection and raw value, never fabricates 1ms scale', () => {
  const { container, onSelect } = show(517, { durationStatus: 'UNAVAILABLE', durationReason: 'CLOCK_SKEW', e2eFirstMs: 12 });
  expect(container.querySelector('#tvd-axis')).toHaveTextContent('无可信时间尺度');
  expect(container.querySelectorAll('#tvd-axis .tick')).toHaveLength(0);
  expect(container.querySelectorAll('.tvd-bar')).toHaveLength(0);
  expect(screen.queryByTestId('tvd-e2eline')).not.toBeInTheDocument();
  expect(container.querySelector('.du')).toHaveTextContent('517ms');
  fireEvent.click(screen.getByRole('option'));
  expect(onSelect).toHaveBeenCalledWith('root');
});

test('missing effective duration cannot render fallback as numeric time', () => {
  const { container } = show(null, { durationStatus: 'UNAVAILABLE', durationReason: 'WAITING_SOURCE' });
  expect(container.querySelector('#tvd-axis')).toHaveTextContent('无可信时间尺度');
  expect(container.querySelectorAll('#tvd-axis .tick, .tvd-bar')).toHaveLength(0);
});

test('measured zero uses zero axis labels rather than internal division guard', () => {
  const { container } = show(0, { durationStatus: 'AVAILABLE' });
  expect([...container.querySelectorAll('#tvd-axis .tick')].map(node => node.textContent))
    .toEqual(['0ms', '0ms', '0ms', '0ms', '0ms', '0ms']);
  expect(container.querySelector('.du')).toHaveTextContent('0ms');
});

test('trusted positive scale retains measured ticks and time bars', () => {
  const { container, onSelect } = show(1000, { durationStatus: 'AVAILABLE' }, {
    spanId: 'child', parentSpanId: 'root', operationName: 'llm.child', spanKind: 'GEN_AI',
    durationMs: 200, children: [],
  });
  expect([...container.querySelectorAll('#tvd-axis .tick')].map(node => node.textContent))
    .toEqual(['0ms', '200ms', '400ms', '600ms', '800ms', '1.00s']);
  expect(container.querySelectorAll('.tvd-bar')).toHaveLength(2);
  expect(container.querySelector('.tvd-bar[data-id="root"]')).toHaveStyle({ left: '0%', width: '100%' });
  expect(container.querySelector('.tvd-bar[data-id="child"]')).toHaveStyle({ left: '30%', width: '20%' });
  expect(container.querySelector('.tvd-row[data-id="child"] .du')).toHaveTextContent('200ms');
  fireEvent.click(container.querySelector('.tvd-row[data-id="child"]'));
  expect(onSelect).toHaveBeenCalledWith('child');
});

test.each([
  { operationName: 'extractParams-LLM:qwen-legacy', attributes: {}, model: 'qwen-legacy' },
  { operationName: 'product.extract.model', attributes: { 'gen_ai.request.model': 'qwen-native' }, model: 'qwen-native' },
  { operationName: 'LLM:qwen-historical', attributes: {}, model: 'qwen-historical' },
])('LLM 行仅显示一次真实模型名，省略 Token 计数和重复名称', ({ operationName, attributes, model }) => {
  const { container } = show(1000, {}, {
    spanId: 'child', parentSpanId: 'root', operationName, spanKind: 'GEN_AI',
    attributes: { ...attributes, 'display.name': '参数提取', 'gen_ai.usage.input_tokens': 17, 'gen_ai.usage.output_tokens': 9 },
    durationMs: 200, children: [],
  });
  const cell = container.querySelector('.tvd-row[data-id="child"] .tvd-structure-cell');
  expect(cell.querySelector('.tvd-modeltag')).toHaveTextContent(model);
  expect(cell.querySelector('.tvd-name, .tvd-tok')).toBeNull();
  expect(cell.querySelector('.du')).toHaveTextContent('200ms');
  expect(container.querySelector('.tvd-column-head.time #tvd-axis')).toBeInTheDocument();
});

test('产品解读的两条 LLM 各显示本次模型，保留父级业务步骤名称', () => {
  show(6000, {}, ...[
    { id: 'extract', role: '参数提取', operationName: 'product.extract.model',
      attributes: { 'gen_ai.request.model': 'sensenova-6.8-flash-lite' } },
    { id: 'interpret', role: '产品解读', operationName: 'product.interpret.model',
      attributes: { 'gen_ai.request.model': 'qwen-alias', 'gen_ai.response.model': 'qwen-resolved-version' } },
  ].map(({ id, role, operationName, attributes }) => ({
    spanId: id, operationName: id, spanKind: 'GRAPH_NODE', durationMs: 1000,
    attributes: { 'display.name': role }, children: [{
      spanId: id + '-call', operationName, spanKind: 'GEN_AI', durationMs: 900,
      attributes: { ...attributes, 'display.name': role, 'gen_ai.usage.input_tokens': 271 }, children: [],
    }],
  })));
  expect(screen.getByText('参数提取')).toBeVisible();
  expect(screen.getByText('产品解读')).toBeVisible();
  const rows = screen.getAllByRole('option', { name: /^LLM 调用/ });
  expect(rows).toHaveLength(2);
  expect(within(rows[0]).getByText('sensenova-6.8-flash-lite')).toBeVisible();
  expect(within(rows[1]).getByText('qwen-resolved-version')).toBeVisible();
  expect(rows[0]).not.toHaveTextContent('271');
  expect(rows[1]).not.toHaveTextContent('qwen-alias');
});

test('保留旧原始调用名中的模型，只有业务别名时明确显示缺少模型', () => {
  const { container } = show(1000, {}, {
    spanId: 'legacy', operationName: 'product.extract.model', agentName: 'extractParams-LLM:qwen-legacy',
    spanKind: 'GEN_AI', durationMs: 100, attributes: { 'display.name': '参数提取', 'gen_ai.response.model': 'unknown' },
    children: [],
  }, {
    spanId: 'missing-model', operationName: 'product.interpret.model', spanKind: 'GEN_AI', durationMs: 200,
    attributes: { 'display.name': '产品解读' }, children: [],
  });
  expect(within(container.querySelector('[data-id="legacy"]')).getByText('qwen-legacy')).toBeVisible();
  const unbound = within(container.querySelector('[data-id="missing-model"]'));
  expect(unbound.getByText('模型未采集')).toBeVisible();
  expect(unbound.queryByText('产品解读')).not.toBeInTheDocument();
});
