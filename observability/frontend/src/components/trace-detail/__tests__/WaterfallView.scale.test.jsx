import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { expect, test, vi } from 'vitest';
import WaterfallView from '../WaterfallView';
import { buildTvdTrace } from '../tvdModel';

function show(durationMs, extra = {}, child = null) {
  const tvd = buildTvdTrace({ traceId: 'scale-proof', durationMs, ...extra,
    spanTree: [{ spanId: 'root', operationName: 'http.request', spanKind: 'HTTP',
      durationMs: durationMs ?? 517, children: child ? [child] : [] }],
    waterfallSpans: [{ spanId: 'root', startOffsetMs: 0, durationMs: durationMs ?? 517 },
      ...(child ? [{ spanId: child.spanId, startOffsetMs: 300, durationMs: 200 }] : [])],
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
