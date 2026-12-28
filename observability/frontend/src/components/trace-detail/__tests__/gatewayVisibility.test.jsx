import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import TraceDetailDrawer from '../TraceDetailDrawer';

test('gateway visibility preserves business children and recorded parent edges', () => {
  const collectedSpans = [
    ['root', null, 'HTTP', 'POST /support'],
    ['forward', 'root', 'OTHER', 'gateway.forward'],
    ['inner', 'forward', 'HTTP', 'POST /support'],
    ['call', 'inner', 'GEN_AI', 'gateway.forward'],
    ['rag', 'forward', 'RAG', 'retrieve'],
    ['audit', 'root', 'INTERNAL', 'custom'],
    ['failed', 'root', 'OTHER', 'gateway.finish'],
  ].map(([spanId, parentSpanId, spanKind, operationName]) => ({
    spanId, parentSpanId, spanKind, operationName, durationMs: 10,
    attributes: spanId === 'audit' ? { 'obs.component.role': 'gateway' } : {},
    statusCode: spanId === 'failed' ? 'ERROR' : 'OK',
  }));
  const tree = s => ({ ...s, children: collectedSpans.filter(c => c.parentSpanId === s.spanId).map(tree) });
  const trace = { traceId: 'generic', durationMs: 10, spanTree: [tree(collectedSpans[0])], collectedSpans };
  window.history.replaceState(null, '', '/trace');
  const {container} = render(<TraceDetailDrawer visible trace={trace} onClose={() => {}} />);
  expect(container.querySelector('.tvd-uncovered,.tvd-gap-key,.tvd-coverage')).toBeNull();
  const rows = () => [...container.querySelectorAll('.tvd-row:not(.kind-hidden)')].map(n => n.dataset.id);
  expect(rows()).toEqual(['root','call','rag','failed']);
  fireEvent.click(screen.getByTestId('tvd-gateway'));
  expect(rows()).toContain('forward');
  fireEvent.click(container.querySelector('[data-tw="forward"]'));
  fireEvent.click(screen.getByTestId('tvd-gateway'));
  expect(rows()).toEqual(['root','call','rag','failed']);
  fireEvent.click(screen.getByTestId('tvd-tabgraph'));
  const ids = () => [...container.querySelectorAll('#tvd-gsvg .g-node')].map(n => n.dataset.spanId);
  expect(ids()).toEqual(['call','rag','failed']);
  fireEvent.click(screen.getByTestId('tvd-mode-compact'));
  expect(ids()).toEqual(['root','call','rag','failed']);
  expect(container.querySelector('[data-from="root"][data-to="call"]')).toHaveAttribute('data-skipped-gateway','1');
  fireEvent.click(screen.getByTestId('tvd-mode-full'));
  expect(ids()).toHaveLength(7);
  expect(container.querySelector('[data-from="inner"][data-to="call"]')).toBeTruthy();
});

test('recommendation shows actual summary values, preserving zero without exposing raw fields', () => {
  const aux = {spanId:'aux', parentSpanId:'root', operationName:'rank', spanKind:'RECOMMENDATION',
    durationMs:2,attributes:{'ai.aux.candidate_count': '789', 'ai.aux.result_count': '0',
      'ai.aux.input_tokens':'64','ai.aux.output_tokens':'90','ai.aux.private':'DO_NOT_SHOW'}};
  const trace = {traceId:'aux-trace',durationMs:10,spanTree:[
    {spanId:'root', operationName:'request',spanKind:'HTTP',durationMs:10,children:[aux]}]};
  window.history.replaceState(null, '', '/trace');
  const {container}=render(<TraceDetailDrawer visible trace={trace} onClose={()=>{}} />);
  fireEvent.click(container.querySelector('.tvd-row[data-id="aux"]'));
  fireEvent.click(screen.getByTestId('tvd-dtab-in'));
  expect(screen.getByTestId('tvd-aux-in')).toHaveTextContent('候选数789');
  fireEvent.click(screen.getByTestId('tvd-dtab-out'));
  expect(screen.getByTestId('tvd-aux-out')).toHaveTextContent('有效结果数0');
  expect(screen.getByTestId('tvd-aux-out')).not.toHaveTextContent('DO_NOT_SHOW');
});

test('recommendation renders governed catalogue IO ahead of aggregate counts', () => {
  const aux = {spanId:'aux', parentSpanId:'root', operationName:'rank', spanKind:'RECOMMENDATION',
    durationMs:2,attributes:{'ai.io.prompt':'{"candidateIds":["86103459"]}',
      'ai.io.response':'{"selectedIds":["86103459"]}','ai.aux.result_count':'1'}};
  const trace = {traceId:'rec-io',durationMs:10,spanTree:[
    {spanId:'root', operationName:'request',spanKind:'HTTP',durationMs:10,children:[aux]}]};
  window.history.replaceState(null, '', '/trace');
  const {container}=render(<TraceDetailDrawer visible trace={trace} onClose={()=>{}} />);
  fireEvent.click(container.querySelector('.tvd-row[data-id="aux"]'));
  for (const [tone,key] of [['in','candidateIds'], ['out','selectedIds']]) {
    fireEvent.click(screen.getByTestId('tvd-dtab-'+tone));
    expect(screen.getByTestId('tvd-detail')).toHaveTextContent(key);
    expect(screen.getByTestId('tvd-detail')).toHaveTextContent('86103459');
  }
});
