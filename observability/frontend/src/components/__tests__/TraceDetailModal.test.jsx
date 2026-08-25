import React from 'react';
import { render, screen } from '@testing-library/react';
import TraceDetailModal from '../TraceDetailModal';

vi.mock('../charts/WaterfallChart', () => ({
  default: ({ spans }) => <div data-testid="waterfall">{spans.length} spans</div>,
}));

const trace = {
  traceId: 'trace-graph-91',
  status: 'WAITING_USER',
  statusCode: 'OK',
  agentChain: 'bank.transfer',
  ioInput: {
    label: '用户原始请求',
    content: '请给 13800138000 转账到 6222021234567890123',
  },
  ioOutput: {
    label: '最终输出',
    content: '请补充收款人，当前账号 6222021234567890123',
  },
  spanTree: [
    {
      spanId: 'graph-run',
      operationName: 'agent.graph.run bank.transfer',
      spanKind: 'GRAPH_RUN',
      graphId: 'bank.transfer',
      graphRunId: 'graph-run-91',
      outcome: 'WAITING_USER',
      statusCode: 'UNSET',
      durationMs: 1500,
      attributes: {},
      children: [
        {
          spanId: 'node-extract',
          parentSpanId: 'graph-run',
          operationName: 'agent.graph.node extractParams',
          spanKind: 'GRAPH_NODE',
          graphRunId: 'graph-run-91',
          nodeId: 'extractParams',
          outcome: 'OK',
          statusCode: 'UNSET',
          durationMs: 420,
          attributes: {},
          children: [
            {
              spanId: 'chat-call',
              parentSpanId: 'node-extract',
              operationName: 'chat qwen-plus',
              spanKind: 'GEN_AI',
              outcome: 'OK',
              statusCode: 'UNSET',
              durationMs: 260,
              attributes: { 'gen_ai.request.model': 'qwen-plus' },
              children: [],
            },
          ],
        },
      ],
    },
  ],
  waterfallSpans: [{ name: 'graph run', start: 0, end: 1500 }],
  ttft: 620,
  durationMs: 1500,
};

test('hidden or empty detail does not render', () => {
  const { container } = render(
    <TraceDetailModal visible={false} trace={trace} onClose={() => {}} />,
  );
  expect(container.firstChild).toBeNull();

  const { container: empty } = render(
    <TraceDetailModal visible trace={null} onClose={() => {}} />,
  );
  expect(empty.firstChild).toBeNull();
});

test('renders Graph Run to executed Node to atomic call without planned nodes', () => {
  render(<TraceDetailModal visible trace={trace} onClose={() => {}} />);

  expect(screen.getByText('Graph Run')).toBeInTheDocument();
  expect(screen.getByText('bank.transfer')).toBeInTheDocument();
  expect(screen.getByText('执行节点')).toBeInTheDocument();
  expect(screen.getByText('extractParams')).toBeInTheDocument();
  expect(screen.getByText('LLM 调用')).toBeInTheDocument();
  expect(screen.getAllByText('qwen-plus').length).toBeGreaterThan(0);
  expect(screen.queryByText('executeTransfer')).not.toBeInTheDocument();
  expect(screen.queryByText(/Grafana/i)).not.toBeInTheDocument();

  const waitingBadges = screen.getAllByText('等待用户补充');
  expect(waitingBadges.length).toBeGreaterThan(0);
  expect(waitingBadges[0].closest('[data-status-tone]')).toHaveAttribute('data-status-tone', 'waiting');
});

test('masks sensitive values before rendering trace input and output', () => {
  render(<TraceDetailModal visible trace={trace} onClose={() => {}} />);

  expect(screen.queryByText(/13800138000/)).not.toBeInTheDocument();
  expect(screen.queryByText(/6222021234567890123/)).not.toBeInTheDocument();
  expect(screen.getByText(/138\*{4}8000/)).toBeInTheDocument();
  expect(screen.getAllByText(/6222\*+0123/).length).toBeGreaterThan(0);
});

test('maps backend Graph semantic aliases to business-node and Spring AI labels', () => {
  const semanticTrace = {
    ...trace,
    spanTree: [{
      spanId: 'run-alias',
      operationName: 'Graph Run: bank',
      spanKind: 'GRAPH_RUN',
      graphId: 'bank',
      children: [{
        spanId: 'node-alias',
        operationName: 'Node: route',
        spanKind: 'BUSINESS_NODE',
        nodeId: 'route',
        children: [{
          spanId: 'ai-alias',
          operationName: 'L0:qwen3-8b',
          spanKind: 'SPRING_AI_CALL',
          children: [],
        }],
      }],
    }],
  };
  render(<TraceDetailModal visible trace={semanticTrace} onClose={() => {}} />);

  expect(screen.getByText('执行节点')).toBeInTheDocument();
  expect(screen.getByText('Spring AI 原子调用')).toBeInTheDocument();
});
