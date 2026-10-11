import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import TraceDetailDrawer from '../TraceDetailDrawer';

const collectedTrace = {
  traceId: 'trace-collected-47',
  statusCode: 'OK',
  totalDurationMs: 1000,
  collectedSpans: [
    { spanId: 'http', parentSpanId: null, operationName: 'POST /v1/query', spanKind: 'SERVER', statusCode: 'OK', durationMs: 1000, attributes: {} },
    { spanId: 'llm', parentSpanId: 'http', operationName: 'chat-model', spanKind: 'GEN_AI', statusCode: 'OK', durationMs: 400, attributes: {} },
  ],
  spanTree: [
    {
      spanId: 'http',
      parentSpanId: null,
      operationName: 'POST /v1/query',
      spanKind: 'SERVER',
      statusCode: 'OK',
      durationMs: 1000,
      attributes: {},
      children: [
        {
          spanId: 'llm',
          parentSpanId: 'http',
          operationName: 'chat-model',
          spanKind: 'GEN_AI',
          statusCode: 'OK',
          durationMs: 400,
          attributes: {},
          children: [],
        },
      ],
    },
  ],
  waterfallSpans: [
    { spanId: 'http', startOffsetMs: 0, durationMs: 1000 },
    { spanId: 'llm', startOffsetMs: 20, durationMs: 400 },
  ],
};

describe('已采集调用页面', () => {
  beforeEach(() => {
    window.history.replaceState(null, '', '/trace');
  });

  test('AC-09 AC-10 AC-11 点击节点、隐藏回放、保留缩放', () => {
    render(<TraceDetailDrawer visible trace={collectedTrace} onClose={() => {}} />);
    fireEvent.click(screen.getByTestId('tvd-tabgraph'));
    expect(screen.getByTestId('tvd-collected-title')).toHaveTextContent('已采集调用');
    expect(screen.queryByTestId('tvd-replay')).toBeNull();
    expect(screen.queryByTestId('tvd-gstep')).toBeNull();
    expect(screen.queryByTestId('tvd-gexpand')).toBeNull();
    expect(screen.queryByTestId('tvd-graph-no-definition')).toBeNull();
    expect(screen.getByTestId('tvd-gsave')).toBeTruthy();
    expect(screen.getByTestId('tvd-gzoom-in')).toBeTruthy();
    expect(screen.getByTestId('tvd-gkind-http')).toBeTruthy();
    expect(screen.getByTestId('tvd-gkind-llm')).toBeTruthy();
    expect(screen.queryByTestId('tvd-gkind-tool')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: /chat-model/ }));
    expect(screen.getByTestId('tvd-span-id')).toHaveTextContent('llm');
  });

  test('AC-12 切回瀑布后仍是 spanTree，不含只在已采集列表里的节点', () => {
    const trace = {
      ...collectedTrace,
      collectedSpans: [
        ...collectedTrace.collectedSpans,
        { spanId: 'extra-collected', parentSpanId: 'http', operationName: '只在已采集列表', spanKind: 'SERVER', statusCode: 'OK', durationMs: 5, attributes: {} },
      ],
    };
    render(<TraceDetailDrawer visible trace={trace} onClose={() => {}} />);
    fireEvent.click(screen.getByTestId('tvd-tabgraph'));
    expect(screen.getByRole('button', { name: /只在已采集列表/ })).toBeTruthy();
    fireEvent.click(screen.getByTestId('tvd-tabwf'));
    const waterfall = screen.getByTestId('tvd-wfview');
    expect(waterfall).toHaveTextContent('POST /v1/query');
    expect(waterfall).toHaveTextContent('chat-model');
    expect(waterfall).not.toHaveTextContent('只在已采集列表');
  });

  test('AC-25 深链恢复孤儿选中，定位瀑布不切换', () => {
    const trace = {
      ...collectedTrace,
      collectedSpans: [
        ...collectedTrace.collectedSpans,
        { spanId: 'orphan', parentSpanId: 'missing', operationName: 'orphan-span', spanKind: 'SERVER', statusCode: 'OK', durationMs: 5, attributes: {} },
      ],
    };
    window.history.replaceState(null, '', '/trace#trace=trace-collected-47&view=graph&sel=orphan');
    render(<TraceDetailDrawer visible trace={trace} onClose={() => {}} />);
    expect(screen.getByTestId('tvd-span-id')).toHaveTextContent('orphan');
    fireEvent.click(screen.getByTestId('tvd-dloc'));
    expect(screen.getByTestId('tvd-locate-note')).toHaveTextContent('瀑布中无此节点');
    expect(screen.getByTestId('tvd-tabgraph')).toHaveAttribute('aria-selected', 'true');
  });
});
