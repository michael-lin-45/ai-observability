import React from 'react';
import { afterEach, expect, test, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { setActiveLocale } from './locale';
import { buildTvdTrace } from '../components/trace-detail/tvdModel';
import WaterfallView from '../components/trace-detail/WaterfallView';
import GraphRunView from '../components/trace-detail/GraphRunView';
import InspectorPanel from '../components/trace-detail/InspectorPanel';
import ChatBubble from '../components/ChatBubble';
import TraceDetailDrawer from '../components/trace-detail/TraceDetailDrawer';
import { getSpanPresentation } from '../utils/observabilityView';
import { I18nProvider, useI18n } from './I18nProvider';

afterEach(() => { setActiveLocale('zh-CN'); localStorage.removeItem('obs.locale'); window.history.replaceState(null, '', '/'); });
function model() {
  return buildTvdTrace({ traceId: 'locale-trace', totalDurationMs: 1200, e2eFirstMs: 830, status: 'OK',
    collectedSpans: [
      { spanId: 'http', operationName: 'POST /api/bank/chat', spanKind: 'HTTP', durationMs: 1200 },
      { spanId: 'agent', parentSpanId: 'http', operationName: 'L1-ChatService', spanKind: 'AGENT', durationMs: 1000 },
      { spanId: 'llm', parentSpanId: 'agent', operationName: 'model-call', spanKind: 'GEN_AI', durationMs: 800, attributes: { 'gen_ai.request.model': 'qwen-test' } },
    ],
    spanTree: [{ spanId: 'http', operationName: 'POST /api/bank/chat', spanKind: 'HTTP', durationMs: 1200,
      children: [{ spanId: 'agent', operationName: 'L1-ChatService', spanKind: 'AGENT', durationMs: 1000,
        ioPrompt: '原始输入保持不动', children: [{ spanId: 'llm', operationName: 'model-call', spanKind: 'GEN_AI',
          durationMs: 800, attributes: { 'gen_ai.request.model': 'qwen-test' }, children: [] }] }] }],
  });
}

test('the visible waterfall pseudo-label is localized and retains RUN-003 time', () => {
  setActiveLocale('en-US');
  const tvd = model();
  const { container } = render(<WaterfallView tvd={tvd} expanded={new Set(tvd.order)} selectedId="http"
    hiddenSet={new Set()} dimSet={new Set()} halfSet={new Set()} loopExpanded={new Set()}
    slowMarks={{ rankOf: new Map(), aggCount: new Map(), dim: new Set() }} onToggle={vi.fn()} onSelect={vi.fn()} />);
  const marker = container.querySelector('[data-label]');
  expect(marker).not.toBeNull();
  expect(marker.getAttribute('data-label')).toBe('Time to first visible content (E2E) 830ms');
  expect(tvd.e2eFirstMs).toBe(830);
});

test('execution-view kind labels are English without changing span identity or edges', () => {
  setActiveLocale('en-US');
  const tvd = model();
  const before = tvd.spans.map(span => [span.id, span.parentId, span.type]);
  const { container } = render(<GraphRunView tvd={tvd} selectedId="http" onSelect={vi.fn()} onHoverSpan={vi.fn()} onZoomChange={vi.fn()} />);
  expect(container.textContent).toContain('LLM call');
  expect(container.textContent).not.toContain('LLM 调用');
  expect(tvd.spans.map(span => [span.id, span.parentId, span.type])).toEqual(before);
});

test('inspector controls translate while original I/O stays verbatim', () => {
  setActiveLocale('en-US');
  const tvd = model();
  render(<InspectorPanel tvd={tvd} span={tvd.byId.get('agent')} activeTab="in" curRound={0}
    onTabChange={vi.fn()} onRoundChange={vi.fn()} onLocate={vi.fn()} onOpenReader={vi.fn()} />);
  expect(screen.getByText('Node input')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Copy', exact: true })).toBeInTheDocument();
  expect(screen.getByText('原始输入保持不动')).toBeInTheDocument();
});

test('session replay translates only the known routing-mode placeholder, not the reply', () => {
  setActiveLocale('en-US');
  render(<ChatBubble role="ai" content="历史回复保持原文" meta={{ model: '规则模式(确定性路由)' }} />);
  expect(screen.getByText('历史回复保持原文')).toBeInTheDocument();
  expect(screen.getByText(/Rule-based mode \(deterministic routing\)/)).toBeInTheDocument();
});

test('all trace kind badges and the header status translate without changing machine values', () => {
  setActiveLocale('en-US');
  const trace = { traceId: 'kind-trace', statusCode: 'OK', spanTree: [{ spanId: 'g', operationName: 'agent.graph.run Test', spanKind: 'GRAPH_RUN', outcome: 'COMPLETED', durationMs: 500, children: [
    { spanId: 'n', operationName: 'agent.graph.node extractParams', spanKind: 'GRAPH_NODE', durationMs: 100, children: [] },
  ] }] };
  const before = JSON.stringify(trace);
  const { container } = render(<TraceDetailDrawer visible trace={trace} onClose={vi.fn()} />);
  expect(screen.getByTestId('tvd-status-chip')).toHaveTextContent('Completed');
  expect(container.textContent).toContain('Graph run');
  expect(container.textContent).toContain('Graph node');
  expect(container.textContent).not.toMatch(/图运行|图节点|已完成/);
  expect(JSON.stringify(trace)).toBe(before);
});

test('only registered routing display names follow the observability locale', () => {
  setActiveLocale('en-US');
  const span = { operationName: 'L0-DomainRouter', spanKind: 'AGENT', attributes: { 'agent.name': 'DomainRouter', 'display.name': '领域路由', 'display.locale': 'zh-CN' } };
  expect(getSpanPresentation(span).title).toBe('Domain routing');
  expect(span.attributes['display.name']).toBe('领域路由');
  expect(getSpanPresentation({ ...span, attributes: { ...span.attributes, 'display.name': '自定义路由标题' } }).title).toBe('自定义路由标题');
  expect(getSpanPresentation({ ...span, operationName: 'custom-route', attributes: { 'display.name': '领域路由' } }).title).toBe('领域路由');
  setActiveLocale('zh-CN');
  expect(getSpanPresentation(span).title).toBe('领域路由');
});

test('derived lifecycle event descriptions use the UI language while event keys stay stable', () => {
  setActiveLocale('en-US');
  const tvd = model();
  render(<InspectorPanel tvd={tvd} span={tvd.byId.get('agent')} activeTab="ev" curRound={0}
    onTabChange={vi.fn()} onRoundChange={vi.fn()} onLocate={vi.fn()} onOpenReader={vi.fn()} />);
  expect(screen.getByTestId('tvd-tab-ev').textContent).toContain('Span started');
  expect(screen.getByTestId('tvd-tab-ev').textContent).toContain('Span ended');
  expect(screen.getByTestId('tvd-tab-ev').textContent).toContain('START');
});

test('changing trace UI language preserves the current search draft', () => {
  window.history.replaceState(null, '', '/trace?lang=en-US');
  setActiveLocale('en-US');
  const trace = { traceId: 'switch-trace', totalDurationMs: 500, statusCode: 'OK', spanTree: [
    { spanId: 'a', operationName: 'L0-DomainRouter', spanKind: 'AGENT', durationMs: 500, attributes: { 'agent.name': 'DomainRouter', 'display.name': '领域路由' }, children: [] },
  ] };
  const props = { visible: true, trace, onClose: vi.fn() };
  function SwitchLanguage() {
    const { setLocale } = useI18n();
    return <button data-testid="switch-locale" onClick={() => setLocale('zh-CN')}>Switch locale</button>;
  }
  const { container } = render(<I18nProvider><SwitchLanguage /><TraceDetailDrawer {...props} /></I18nProvider>);
  const input = container.querySelector('.tvd-search');
  expect(input).not.toBeNull();
  fireEvent.change(input, { target: { value: 'routing' } });
  fireEvent.click(screen.getByTestId('switch-locale'));
  expect(input.value).toBe('routing');
  window.history.replaceState(null, '', '/');
  localStorage.removeItem('obs.locale');
});
