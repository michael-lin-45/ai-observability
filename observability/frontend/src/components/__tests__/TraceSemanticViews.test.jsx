import React from 'react';
import { render, screen, fireEvent, within } from '@testing-library/react';
import TraceDetailDrawer from '../trace-detail/TraceDetailDrawer';
import GraphExecutionView from '../GraphExecutionView';
import SpanTree from '../SpanTree';
import { SPAN_KIND_META, getSpanKindMeta } from '../../utils/observabilityView';

// 深链是规格 §7.3 行为：前一用例遗留的 #trace hash 会驱动下一用例直达 graph 视图，
// 每个用例前重置 URL，保证互不干扰。
beforeEach(() => {
  window.history.replaceState(null, '', '/trace');
});

/**
 * v1.2 Trace 链路可视化统一 —— 前端组件测试（迁移至 TVD v2.0 抽屉）。
 * 原《AI业务可观测测试用例-v1.2》§8.2：TRC-VIS-006/007/008/010/013。
 * 0905：详情弹窗升级为 TVD（规格 v2.0），三视图 Tab 收敛为「瀑布分析|运行视图」双轨，
 * 「显示原文」toggle 按规格 §6.3（D5 采集侧脱敏优先）改为 rawReserve 关闭态。
 */

const graphTrace = {
  traceId: 'trace-vis-1',
  statusCode: 'OK',
  status: '🟢正常',
  durationMs: 1500,
  ttftMs: 620,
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
          parentSpanId: 'run-1',
          operationName: 'agent.graph.node extractParams',
          spanKind: 'GRAPH_NODE',
          nodeId: 'extractParams',
          outcome: 'OK',
          durationMs: 420,
          attributes: {},
          children: [
            {
              spanId: 'llm1',
              parentSpanId: 'n1',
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
          parentSpanId: 'run-1',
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
  waterfallSpans: [
    { spanId: 'run-1', label: 'bank.transfer', spanKind: 'GRAPH_RUN', depth: 0, startOffsetMs: 0, durationMs: 1500 },
    { spanId: 'n1', label: 'extractParams', spanKind: 'GRAPH_NODE', depth: 1, startOffsetMs: 40, durationMs: 420 },
    { spanId: 'n2', label: 'askReceiver', spanKind: 'GRAPH_NODE', depth: 1, startOffsetMs: 60, durationMs: 300 },
    { spanId: 'llm1', label: 'qwen-max', spanKind: 'GEN_AI', depth: 2, startOffsetMs: 60, durationMs: 260 },
  ],
};

// ── TRC-VIS-007：11 种语义徽章与统一色板 ──

test('SPAN_KIND_META keeps the 14 shared semantic kinds independent of Dify technical filters', () => {
  const kinds = Object.keys(SPAN_KIND_META);
  expect(kinds).toHaveLength(14);
  expect(kinds).toEqual(expect.arrayContaining([
    'GRAPH_RUN', 'GRAPH_NODE', 'AGENT', 'GEN_AI', 'TOOL',
    'EMBEDDING', 'RERANK', 'RECOMMENDATION',
    'RAG', 'MCP', 'SKILL', 'HTTP', 'DB', 'OTHER',
  ]));
  for (const kind of kinds) {
    const meta = getSpanKindMeta(kind);
    expect(meta.label, `label of ${kind}`).toBeTruthy();
    expect(meta.color, `color of ${kind}`).toMatch(/^#[0-9a-f]{6}$/i);
    expect(meta.background, `background of ${kind}`).toMatch(/^#[0-9a-f]{6}$/i);
  }
  // 未知 kind 兜底为 OTHER，不抛异常
  expect(getSpanKindMeta('SOMETHING_NEW').label).toBe('类型未识别');
});

// ── TRC-VIS-006 / TRC-VIS-010：双视图 Tab（TVD v2.0） ──

test('TVD drawer renders two view tabs with waterfall as default', () => {
  render(<TraceDetailDrawer visible trace={graphTrace} onClose={() => {}} />);

  const wfTab = screen.getByTestId('tvd-tabwf');
  const graphTab = screen.getByTestId('tvd-tabgraph');
  expect(wfTab).toHaveTextContent('瀑布分析');
  expect(graphTab).toHaveTextContent('运行视图');
  expect(wfTab).toHaveAttribute('aria-selected', 'true');

  // 默认渲染瀑布；运行视图未挂载
  expect(screen.getByTestId('tvd-wfview')).toBeInTheDocument();
  expect(screen.queryByTestId('tvd-graphview')).not.toBeInTheDocument();

  // 切换到运行视图：SVG 画布按执行链渲染实际执行 Node
  fireEvent.click(graphTab);
  expect(screen.getByTestId('tvd-graphview')).toBeInTheDocument();
  expect(screen.queryByTestId('tvd-wfview')).not.toBeInTheDocument();
  const svg = screen.getByTestId('tvd-gsvg');
  expect(svg.querySelector('[data-nodeid="extractParams"]')).toBeTruthy();
  expect(svg.querySelector('[data-nodeid="askReceiver"]')).toBeTruthy();
  // 未执行 Node 不合成
  expect(svg.querySelector('[data-nodeid="executeTransfer"]')).toBeNull();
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

// ── v1.3 D2/B2 → TVD §6.3：Inspector IO 受控投影（原文入口为关闭态保留位） ──

test('TVD inspector shows masked IO with disabled raw reserve (no front-end reversal)', () => {
  const trace = {
    ...graphTrace,
    spanTree: [
      {
        ...graphTrace.spanTree[0],
        children: [
          {
            spanId: 'llm1',
            parentSpanId: 'run-1',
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
    waterfallSpans: [
      { spanId: 'run-1', label: 'bank.transfer', spanKind: 'GRAPH_RUN', depth: 0, startOffsetMs: 0, durationMs: 1500 },
      { spanId: 'llm1', label: 'qwen-max', spanKind: 'GEN_AI', depth: 1, startOffsetMs: 60, durationMs: 260 },
    ],
  };

  render(<TraceDetailDrawer visible trace={trace} onClose={() => {}} />);

  // 选中 LLM span 行 → Inspector 展示
  fireEvent.click(document.querySelector('[data-id="llm1"]'));
  expect(screen.getByTestId('tvd-dtitle')).toHaveTextContent('qwen-max');

  // 脱敏默认关：原文可见，不显示「已脱敏」/「显示原文」关闭态
  expect(screen.getByTestId('tvd-io-in')).toHaveTextContent('13800138000');
  expect(screen.queryByText('已脱敏')).not.toBeInTheDocument();
  expect(screen.queryByText(/显示原文 · 未启用/)).not.toBeInTheDocument();
  expect(screen.queryByTestId('io-raw-toggle')).not.toBeInTheDocument();
});

// ── v1.3 D4 → TVD §4：瀑布行 operation-name 标签 + depth 缩进 ──

test('waterfall rows use generic operation-name labels with depth indentation, no custom L0/L2 text', () => {
  render(<TraceDetailDrawer visible trace={graphTrace} onClose={() => {}} />);

  // B4：行标签为 operation name 派生，无 L0/L1/L2 定制文案
  const rows = [...document.querySelectorAll('#tvd-rows .tvd-row')];
  expect(rows.length).toBe(4);
  expect(within(document.querySelector('#tvd-rows')).getByText('bank.transfer')).toBeInTheDocument();
  expect(within(document.querySelector('#tvd-rows')).getByText('extractParams')).toBeInTheDocument();
  expect(screen.queryByText(/领域路由|业务执行|LLM选L1/)).not.toBeInTheDocument();

  // B4：depth 缩进——子行 paddingLeft 大于父行（depth × 15px）
  const cell = (row) => row.querySelector('.tvd-structure-cell');
  expect(Number(cell(rows[1]).style.paddingLeft.replace('px', '')))
    .toBeGreaterThan(Number(cell(rows[0]).style.paddingLeft.replace('px', '')));

  // 点击行选中 span → Inspector（单一详情入口）
  fireEvent.click(document.querySelector('[data-id="llm1"]'));
  expect(screen.getByTestId('tvd-dtitle')).toHaveTextContent('qwen-max');
});
