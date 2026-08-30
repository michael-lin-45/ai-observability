import React from 'react';
import { render, screen, fireEvent } from '@testing-library/react';
import TraceDetailModal from '../TraceDetailModal';
import GraphExecutionView from '../GraphExecutionView';
import SpanTree from '../SpanTree';
import { SPAN_KIND_META, getSpanKindMeta } from '../../utils/observabilityView';

/**
 * v1.2 Trace 链路可视化统一 —— 前端组件测试。
 * 对应《AI业务可观测测试用例-v1.2》§8.2：TRC-VIS-006/007/008/010/013。
 */

const graphTrace = {
  traceId: 'trace-vis-1',
  statusCode: 'OK',
  status: '🟢正常',
  durationMs: 1500,
  ioInput: { label: '用户原始请求', content: '帮我转账' },
  ioOutput: { label: '最终输出', content: '请补充收款人' },
  spanTree: [
    {
      spanId: 'run-1',
      operationName: 'agent.graph.run bank.transfer',
      spanKind: 'GRAPH_RUN',
      graphId: 'bank.transfer',
      graphRunId: 'graph-run-91',
      outcome: 'WAITING_USER',
      durationMs: 1500,
      attributes: {},
      children: [
        {
          spanId: 'n1',
          operationName: 'agent.graph.node extractParams',
          spanKind: 'GRAPH_NODE',
          nodeId: 'extractParams',
          outcome: 'OK',
          durationMs: 420,
          attributes: {},
          children: [
            {
              spanId: 'llm1',
              operationName: 'llm:qwen-max',
              spanKind: 'GEN_AI',
              outcome: 'OK',
              durationMs: 260,
              attributes: { 'gen_ai.request.model': 'qwen-max' },
              children: [],
            },
          ],
        },
        {
          spanId: 'n2',
          operationName: 'agent.graph.node askReceiver',
          spanKind: 'GRAPH_NODE',
          nodeId: 'askReceiver',
          outcome: 'INTERRUPTED',
          durationMs: 300,
          attributes: {},
          children: [],
        },
      ],
    },
  ],
};

// ── TRC-VIS-007：11 种语义徽章与统一色板 ──

test('SPAN_KIND_META defines all 11 semantic kinds with unified palette', () => {
  const kinds = Object.keys(SPAN_KIND_META);
  expect(kinds).toHaveLength(11);
  expect(kinds).toEqual(expect.arrayContaining([
    'GRAPH_RUN', 'GRAPH_NODE', 'AGENT', 'GEN_AI', 'TOOL',
    'RAG', 'MCP', 'SKILL', 'HTTP', 'DB', 'OTHER',
  ]));
  for (const kind of kinds) {
    const meta = getSpanKindMeta(kind);
    expect(meta.label, `label of ${kind}`).toBeTruthy();
    expect(meta.color, `color of ${kind}`).toMatch(/^#[0-9a-f]{6}$/i);
    expect(meta.background, `background of ${kind}`).toMatch(/^#[0-9a-f]{6}$/i);
  }
  // 未知 kind 兜底为 OTHER，不抛异常
  expect(getSpanKindMeta('SOMETHING_NEW').label).toBe('原子 Span');
});

// ── TRC-VIS-006 / TRC-VIS-010：三视图 Tab 与 Graph 视图 ──

test('TraceDetailModal renders three view tabs with Span tree as default', () => {
  render(<TraceDetailModal visible trace={graphTrace} onClose={() => {}} />);

  const treeTab = screen.getByRole('tab', { name: 'Span 树' });
  const waterfallTab = screen.getByRole('tab', { name: '时间线' });
  const graphTab = screen.getByRole('tab', { name: 'Graph 视图' });

  expect(treeTab).toHaveAttribute('aria-selected', 'true');
  expect(waterfallTab).toBeInTheDocument();
  expect(graphTab).toBeInTheDocument();

  // 默认渲染 Span 树；Graph 视图未挂载
  expect(screen.getByTestId('trace-view-tree')).toBeInTheDocument();
  expect(screen.queryByTestId('trace-view-graph')).not.toBeInTheDocument();

  // 切换到 Graph 视图：按 run 分段、实际执行 Node 卡片链
  fireEvent.click(graphTab);
  expect(screen.getByTestId('trace-view-graph')).toBeInTheDocument();
  expect(screen.queryByTestId('trace-view-tree')).not.toBeInTheDocument();
  expect(screen.getAllByTestId('graph-run-segment')).toHaveLength(1);
  expect(screen.getAllByTestId('graph-node-card')).toHaveLength(2);
});

test('GraphExecutionView chains only executed nodes and marks interrupted run', () => {
  render(<GraphExecutionView nodes={graphTrace.spanTree} />);

  expect(screen.getByText('bank.transfer')).toBeInTheDocument();
  expect(screen.getByText('run graph-run-91')).toBeInTheDocument();
  expect(screen.getByText('extractParams')).toBeInTheDocument();
  expect(screen.getByText('askReceiver')).toBeInTheDocument();
  // 未执行 Node 不合成
  expect(screen.queryByText('executeTransfer')).not.toBeInTheDocument();
  // 中断 Run 段尾显示业务中断标记（业务状态色，非系统错误）
  expect(screen.getByText(/业务中断 · 等待用户补充/)).toBeInTheDocument();
});

test('GraphExecutionView shows empty state when trace has no GRAPH_RUN span', () => {
  render(
    <GraphExecutionView
      nodes={[{ spanId: 'http-1', operationName: 'POST /api/bank/chat', spanKind: 'HTTP', children: [] }]}
    />,
  );
  expect(screen.getByText(/暂无 Graph Run 数据/)).toBeInTheDocument();
});

// ── TRC-VIS-008 / TRC-VIS-013：span 级 IO 受控投影与脱敏 ──

test('SpanTree expands masked IO projection only for spans with projection', () => {
  const nodes = [
    {
      ...graphTrace.spanTree[0],
      ioPrompt: '帮我查余额，手机号 13800138000',
      ioResponse: '您尾号8888的储蓄卡余额为 1,234.56 元。',
      children: [
        {
          spanId: 'n1',
          operationName: 'agent.graph.node extractParams',
          spanKind: 'GRAPH_NODE',
          nodeId: 'extractParams',
          outcome: 'OK',
          durationMs: 420,
          attributes: {},
          children: [],
        },
      ],
    },
  ];

  render(<SpanTree nodes={nodes} />);

  // IO 折叠按钮仅出现在有受控投影的 GRAPH_RUN 节点；无投影的 GRAPH_NODE 不显示
  const toggle = screen.getByRole('button', { name: '输入/输出' });
  expect(screen.queryByTestId('span-io-panel')).not.toBeInTheDocument();

  fireEvent.click(toggle);

  const panel = screen.getByTestId('span-io-panel');
  expect(panel).toBeInTheDocument();
  // 渲染前统一脱敏：手机号掩码，不出现完整明文
  expect(screen.getByText(/138\*\*\*\*8000/)).toBeInTheDocument();
  expect(screen.queryByText(/13800138000/)).not.toBeInTheDocument();
  expect(screen.getByText(/尾号8888的储蓄卡余额/)).toBeInTheDocument();

  // 再次点击收起
  fireEvent.click(screen.getByRole('button', { name: '收起' }));
  expect(screen.queryByTestId('span-io-panel')).not.toBeInTheDocument();
});

// ── v1.3 D2/D4：两栏 Inspector + 瀑布图通用化 ──

test('two-column layout: selecting a span row shows Inspector with raw IO and masking toggle', () => {
  const trace = {
    ...graphTrace,
    spanTree: [
      {
        ...graphTrace.spanTree[0],
        children: [
          {
            spanId: 'llm1',
            operationName: 'llm:qwen-max',
            spanKind: 'GEN_AI',
            outcome: 'OK',
            durationMs: 260,
            ioPrompt: '帮我查余额，手机号 13800138000',
            ioResponse: '您尾号8888的储蓄卡余额为 1,234.56 元。',
            attributes: {
              'gen_ai.request.model': 'qwen-max',
              'ai.token.input': '120',
              'ai.token.output': '45',
            },
            children: [],
          },
        ],
      },
    ],
  };

  render(<TraceDetailModal visible trace={trace} onClose={() => {}} />);

  // 未选中：右栏显示 Trace 概要（B3）
  expect(screen.getByTestId('trace-summary')).toBeInTheDocument();

  // 左栏 span 列表可选中（B3）：点击 LLM 调用行
  fireEvent.click(screen.getByText('qwen-max'));
  expect(screen.getByTestId('span-inspector')).toBeInTheDocument();

  // IO 卡片默认脱敏渲染（B2）：手机号掩码，不出现完整明文
  expect(screen.getByTestId('span-inspector-io-input')).toHaveTextContent(/138\*\*\*\*8000/);
  expect(screen.queryByText(/13800138000/)).not.toBeInTheDocument();

  // 「显示原文」toggle 切换后显示 raw 原文（B2）
  fireEvent.click(screen.getByTestId('io-raw-toggle'));
  expect(screen.getByTestId('span-inspector-io-input')).toHaveTextContent(/13800138000/);
  expect(screen.getByTestId('io-raw-toggle')).toHaveAttribute('aria-pressed', 'true');
});

test('waterfall rows use generic operation-name labels with depth indentation, no custom L0/L2 text', () => {
  const trace = {
    ...graphTrace,
    waterfallSpans: [
      { spanId: 'run-1', label: 'bank.transfer', spanKind: 'GRAPH_RUN', depth: 0, startOffsetMs: 0, durationMs: 1500 },
      { spanId: 'n1', label: 'extractParams', spanKind: 'GRAPH_NODE', depth: 1, startOffsetMs: 40, durationMs: 420 },
      { spanId: 'llm1', label: 'qwen-max', spanKind: 'GEN_AI', depth: 2, startOffsetMs: 60, durationMs: 260 },
    ],
  };

  render(<TraceDetailModal visible trace={trace} onClose={() => {}} />);

  fireEvent.click(screen.getByRole('tab', { name: '时间线' }));

  // B4：行标签为 operation name 派生，无 L0/L1/L2 定制文案
  const rows = screen.getAllByTestId('waterfall-row');
  expect(rows).toHaveLength(3);
  expect(screen.getByText('bank.transfer')).toBeInTheDocument();
  expect(screen.getByText('extractParams')).toBeInTheDocument();
  expect(screen.getByText('qwen-max')).toBeInTheDocument();
  expect(screen.queryByText(/领域路由|业务执行|LLM选L1/)).not.toBeInTheDocument();

  // B4：depth 缩进——第二行 paddingLeft 大于第一行
  const firstRowLabel = rows[0].firstChild;
  const secondRowLabel = rows[1].firstChild;
  expect(Number(secondRowLabel.style.paddingLeft.replace('px', '')))
    .toBeGreaterThan(Number(firstRowLabel.style.paddingLeft.replace('px', '')));

  // 点击行选中 span → 右栏 Inspector（B3）
  fireEvent.click(screen.getByText('qwen-max'));
  expect(screen.getByTestId('span-inspector')).toBeInTheDocument();
});
