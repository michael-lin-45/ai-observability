import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import GraphRunView from '../GraphRunView';
import account from './fixtures/routing-account-actual.json';
import spring from './fixtures/routing-spring-actual.json';
import { ioEmptyReason, buildTvdTrace, unplacedAiCalls, orchestrationEntries } from '../tvdModel';

const kinds = {
  GEN_AI: 'llm', SPRING_AI_CALL: 'llm', LLM: 'llm', RAG: 'retrieval', EMBEDDING: 'embedding',
  RECOMMENDATION: 'recommendation', RERANK: 'rerank', TOOL: 'tool', SKILL: 'skill',
  MCP: 'mcp', GUARDRAIL: 'guardrail',
};

test('missing Skill content is explicit and never borrowed from a sibling model', () => {
  expect(ioEmptyReason({ type: 'skill' }, 'in')).toBe('本次未采集 Skill 输入');
  expect(ioEmptyReason({ type: 'skill' }, 'out')).toBe('本次未采集 Skill 输出');
});

function sample(nested = false) {
  const span = (spanId, spanKind, parentSpanId, props = {}) => ({
    spanId, spanKind, parentSpanId, operationName: spanId, durationMs: 12, children: [], ...props,
  });
  const calls = Object.keys(kinds).map(kind => span(kind, kind, 'fetch'));
  if (nested) {
    calls.find(c => c.spanId === 'SKILL').children = [
      span('inner-chat', 'GEN_AI', 'SKILL'), span('inner-tool', 'TOOL', 'SKILL'),
    ];
  }
  const node = span('fetch', 'GRAPH_NODE', 'flow', { nodeId: 'fetch', children: calls });
  const flow = span('flow', 'GRAPH_RUN', 'http', { graphId: 'catalog', graphRunId: 'r', children: [node] });
  const router = span('dispatch', 'GEN_AI', 'http', {
    attributes: { 'ai.model.role': 'control', 'ai.control.layer': 'L1', 'gen_ai.request.model': 'model-x' },
  });
  const http = span('http', 'HTTP', null, { children: [router, flow] });
  return buildTvdTrace({
    traceId: 'example', durationMs: 120, systemKey: 'demo',
    graphDefinition: JSON.stringify({ graphId: 'catalog', nodes: [{ id: 'fetch' }], edges: [] }),
    spanTree: [http], collectedSpans: [http, router, flow, node, ...calls],
  });
}

test('workflow views preserve AI kinds and exact IDs without inventing workflow edges', () => {
  const onSelect = vi.fn();
  const { container } = render(<GraphRunView tvd={sample()} onSelect={onSelect} />);
  const extra = screen.getByTestId('tvd-extra-calls');
  expect(extra.querySelectorAll('[data-span-id]')).toHaveLength(1);
  expect(extra.querySelector('path')).toBeNull();
  expect(extra).toHaveTextContent('中控 L1');
  fireEvent.click(extra.querySelector('[role="button"]'));
  expect(onSelect).toHaveBeenCalledWith('dispatch');
  const verify = () => {
    for (const [id, kind] of Object.entries({ ...kinds, dispatch: 'llm' })) {
      const nodes = container.querySelectorAll(`#tvd-gsvg [data-span-id="${id}"]`);
      expect(nodes).toHaveLength(1);
      expect(nodes[0]).toHaveAttribute('data-kind', kind);
      expect(screen.getByTestId(`tvd-gkind-${kind}`)).toBeInTheDocument();
    }
  };
  verify();
  fireEvent.click(screen.getByTestId('tvd-gkind-llm'));
  expect(extra.querySelector('[role="button"]')).toHaveClass('legend-hide');
  expect(screen.queryByTestId('tvd-mode-compact')).toBeNull();
  fireEvent.click(screen.getByTestId('tvd-gkind-llm'));
  verify();
});

test('collapsed subflows keep their calls, and the atomic toggle controls unplaced calls', () => {
  const tvd = sample();
  const nested = { type: 'graph', id: 'nested', parentId: 'fetch' };
  const call = { type: 'llm', id: 'child-call', parentId: 'nested' };
  tvd.byId.set(nested.id, nested);
  tvd.spans.push(nested, call);
  expect(unplacedAiCalls(tvd, []).map(s => s.id)).not.toContain(call.id);
  expect(unplacedAiCalls({ spans: [nested, call], byId: new Map([[nested.id, nested]]) }, [])).toEqual([call]);
  expect(unplacedAiCalls({ spans: [nested], byId: tvd.byId }, [])).toEqual([]);
  render(<GraphRunView tvd={sample()} expandAtomic={false} />);
  expect(screen.queryByTestId('tvd-extra-calls')).toBeNull();
});

test.each([account, spring])('recorded $systemKey calls survive each mode switch', (trace) => {
  const tvd = buildTvdTrace(trace);
  const { container, rerender } = render(<GraphRunView tvd={tvd} />);
  const models = trace.collectedSpans.filter(s => s.spanKind === 'GEN_AI');
  expect(models.length).toBeGreaterThan(0);
  for (const executedOnly of [false, true, false]) {
    rerender(<GraphRunView tvd={tvd} executedOnly={executedOnly} />);
    const nodes = container.querySelectorAll('#tvd-gsvg [data-kind="llm"]');
    expect([...nodes].map(n => n.dataset.spanId).sort()).toEqual(models.map(m => m.spanId).sort());
  }
});

test('only explicit predecessor IDs connect decisions to the dispatch owning this graph', () => {
  const tvd = sample();
  const make = (id, stage, prev) => ({ id, name: id, type: 'agent', parentId: 'http', children: [],
    attributes: { 'ai.orchestration.stage': stage, 'ai.orchestration.previous_span_id': prev } });
  const entry = make('classify', 'decision');
  const send = make('send', 'dispatch', entry.id);
  const model = tvd.byId.get('dispatch');
  entry.children.push(model);
  model.parentId = entry.id;
  tvd.byId.get('flow').parentId = send.id;
  for (const sp of [send, make('other', 'decision'), entry]) {
    tvd.spans.push(sp);
    tvd.byId.set(sp.id, sp);
  }
  expect(orchestrationEntries(tvd).map(s => s.id)).toEqual(['classify', 'send']);
  const {container} = render(<GraphRunView tvd={tvd} />);
  expect(screen.queryByTestId('tvd-extra-calls')).toBeNull();
  expect(container.querySelectorAll('[data-edge-state="ROUTING_ORDER"]')).toHaveLength(2);
  expect(container.querySelectorAll('#tvd-gsvg [data-span-id="dispatch"]')).toHaveLength(1);
  const step = () => fireEvent.click(screen.getByTestId('tvd-gstep'));
  step();
  expect(container.querySelector('.pulse')).toHaveAttribute('data-span-id', 'classify');
  const arrows = container.querySelectorAll('[data-span-id="dispatch"] .g-edge');
  for (const arrow of arrows) {
    step();
    expect([...container.querySelectorAll('.runedge')]).toEqual([arrow]);
  }
  step();
  expect(container.querySelector('.runedge')).toHaveAttribute('data-edge-state', 'ROUTING_ORDER');
  step();
  expect(container.querySelector('.pulse')).toHaveAttribute('data-span-id', 'send');
  expect(orchestrationEntries({...tvd,canvasParentGraphRunId:'parent'})).toEqual([]);
  entry.attributes['ai.orchestration.previous_span_id'] = entry.id;
  expect(orchestrationEntries(tvd)).toEqual([]);
  entry.attributes['ai.orchestration.previous_span_id'] = 'missing';
  expect(orchestrationEntries(tvd)).toEqual([]);
});

test('RAG behind a verified internal wrapper replays in pipeline order without changing raw parents', () => {
  const tvd = sample();
  const owner = tvd.byId.get('fetch');
  const rag = tvd.byId.get('RAG');
  const wrapper = { id: 'wrapped', type: 'other', parentId: owner.id, children: [rag] };
  rag.parentId = wrapper.id;
  owner.children = [wrapper];
  tvd.byId.set(wrapper.id, wrapper);
  const { container } = render(<GraphRunView tvd={tvd} />);
  expect(screen.getByTestId('tvd-extra-calls').querySelector('[data-span-id="RAG"]')).toBeNull();
  const arrows = screen.getByTestId('tvd-g-stub').querySelectorAll('path');
  expect(arrows).toHaveLength(2);
  const step = () => fireEvent.click(screen.getByTestId('tvd-gstep'));
  step();
  for (const arrow of arrows) {
    step();
    expect([...container.querySelectorAll('.runedge')]).toEqual([arrow]);
  }
  expect(rag.parentId).toBe(wrapper.id);
});

test('nested model and tool paths start at Skill even alongside a separate RAG branch', () => {
  const { container } = render(<GraphRunView tvd={sample(true)} onSelect={vi.fn()} />);
  const graph = container.querySelector('#tvd-gsvg');
  const skill = graph.querySelector('[data-span-id="SKILL"] rect');
  const bottom = Number(skill.getAttribute('y')) + Number(skill.getAttribute('height'));
  for (const id of ['inner-chat', 'inner-tool']) {
    const matches = graph.querySelectorAll(`[data-span-id="${id}"]`);
    expect(matches).toHaveLength(1);
    expect(matches[0]).toHaveAttribute('data-llm-branch', 'true');
    expect(matches[0].querySelector('path').getAttribute('d').split(',')[1].split(' ')[0]).toBe(String(bottom));
  }
});
