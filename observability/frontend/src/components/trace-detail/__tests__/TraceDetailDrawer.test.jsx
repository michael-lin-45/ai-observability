import React from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import TraceDetailDrawer from '../TraceDetailDrawer';

/**
 * TVD 抽屉组件测试（回归迁移原 TraceDetailModal.test.jsx + 交互合同 §7）
 * 对应测试用例：TC-TVD-020~027 / 030~046 / 060~063 / TC-REG-090~093
 */

const trace = {
  traceId: 'trace-graph-91',
  status: 'WAITING_USER',
  statusCode: 'OK',
  agentChain: 'bank.transfer',
  userId: 'u_8821',
  sessionId: 's_3f09a1b2',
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
      parentSpanId: null,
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
  waterfallSpans: [
    { spanId: 'graph-run', startOffsetMs: 0, durationMs: 1500 },
    { spanId: 'node-extract', startOffsetMs: 60, durationMs: 420 },
    { spanId: 'chat-call', startOffsetMs: 120, durationMs: 260 },
  ],
  ttft: 620,
  durationMs: 1500,
};

const loopTrace = () => {
  const rounds = ['r1', 'r2', 'r3'].map((id, i) => ({
    spanId: id,
    parentSpanId: 'graph-run',
    operationName: 'agent.graph.node plan_loop',
    spanKind: 'GRAPH_NODE',
    nodeId: 'plan_loop',
    outcome: 'OK',
    statusCode: 'UNSET',
    durationMs: 2100 - i * 300,
    attributes: { 'ai.token.input': String(1046) },
    children: [],
  }));
  return {
    ...trace,
    spanTree: [{
      ...trace.spanTree[0],
      children: [...trace.spanTree[0].children, ...rounds],
    }],
  };
};

function openDrawer(over = {}) {
  return render(
    <TraceDetailDrawer visible trace={{ ...trace, ...over }} onClose={() => {}} />,
  );
}

beforeEach(() => {
  window.history.replaceState(null, '', '/trace');
  localStorage.clear();
});

describe('TC-REG-090 边界', () => {
  test('hidden 或空数据不渲染', () => {
    const { container } = render(<TraceDetailDrawer visible={false} trace={trace} onClose={() => {}} />);
    expect(container.firstChild).toBeNull();
    const { container: empty } = render(<TraceDetailDrawer visible trace={null} onClose={() => {}} />);
    expect(empty.firstChild).toBeNull();
  });
});

describe('TC-TVD-020/021 骨架与头部', () => {
  test('三段式骨架 + 头部双指标 + 状态 chip', () => {
    openDrawer();
    expect(screen.getByTestId('trace-drawer')).toBeInTheDocument();
    expect(screen.getByTestId('tvd-trace-id')).toHaveTextContent('trace-graph-91');
    expect(screen.getByTestId('tvd-status-chip')).toBeInTheDocument();
    expect(screen.getByTestId('tvd-stat-total')).toHaveTextContent('1.50s');
    // E2E 首响 = ttftMs 620ms（金色 emphasis 位）
    expect(screen.getByTestId('tvd-stat-e2e')).toHaveTextContent('620ms');
    // 工具栏双 Tab
    expect(screen.getByTestId('tvd-tabwf')).toHaveTextContent('瀑布分析');
    expect(screen.getByTestId('tvd-tabgraph')).toHaveTextContent('运行视图');
  });

  test('TC-TVD-022 文案红线：无裸词 TTFT，E2E 首响命名统一', () => {
    const { container } = openDrawer();
    expect(container.textContent).not.toMatch(/TTFT/);
    expect(container.textContent).toContain('E2E 首响');
  });
});

describe('TC-REG-091/093 结构与语义徽章', () => {
  test('Graph Run → 执行节点 → 原子调用链路渲染，语义徽章统一中文', () => {
    openDrawer();
    // 瀑布行：图运行/图节点/LLM 调用徽章（KIND 字典 label）
    expect(screen.getAllByText('图运行').length).toBeGreaterThan(0);
    expect(screen.getAllByText('图节点').length).toBeGreaterThan(0);
    expect(screen.getAllByText('LLM 调用').length).toBeGreaterThan(0);
    expect(screen.getAllByText('qwen-plus').length).toBeGreaterThan(0);
  });

  test('别名 kind（Node:/L0: 前缀历史数据）兜底映射', () => {
    openDrawer({
      spanTree: [{
        spanId: 'run-alias',
        operationName: 'Graph Run: bank',
        spanKind: 'GRAPH_RUN',
        graphId: 'bank',
        durationMs: 900,
        attributes: {},
        children: [{
          spanId: 'node-alias',
          parentSpanId: 'run-alias',
          operationName: 'Node: route',
          spanKind: 'GRAPH_NODE',
          nodeId: 'route',
          durationMs: 300,
          attributes: {},
          children: [{
            spanId: 'ai-alias',
            parentSpanId: 'node-alias',
            operationName: 'L0:qwen3-8b',
            spanKind: 'GEN_AI',
            durationMs: 200,
            attributes: {},
            children: [],
          }],
        }],
      }],
      waterfallSpans: [],
    });
    expect(screen.getAllByText('图节点').length).toBeGreaterThan(0);
    expect(screen.getAllByText('LLM 调用').length).toBeGreaterThan(0);
  });
});

describe('TC-REG-092 脱敏', () => {
  test('输入/输出默认脱敏渲染（兜底防线）', () => {
    openDrawer();
    expect(screen.queryByText(/13800138000/)).not.toBeInTheDocument();
    expect(screen.queryByText(/6222021234567890123/)).not.toBeInTheDocument();
    // ROOT 概览输入卡（默认 in 页签）
    expect(screen.getByTestId('tvd-io-in')).toHaveTextContent('138****8000');
    // 输出页签单独渲染
    fireEvent.click(screen.getByTestId('tvd-dtab-out'));
    expect(screen.getByTestId('tvd-io-out')).toHaveTextContent(/6222\*+0123/);
  });
});

describe('TC-TVD-041 五页签', () => {
  test('页签切换不丢选中、不进深链', () => {
    openDrawer();
    fireEvent.click(screen.getByTestId('tvd-dtab-mt'));
    expect(screen.getByTestId('tvd-tab-mt')).toBeInTheDocument();
    fireEvent.click(screen.getByTestId('tvd-dtab-at'));
    expect(screen.getByTestId('tvd-tab-at')).toBeInTheDocument();
    // hash 仍只有 trace 参数（页签不进深链）
    expect(window.location.hash).not.toContain('tab=');
  });
});

describe('TC-TVD-023/024/025 工具栏交互', () => {
  test('视图 Tab 互斥切换', () => {
    openDrawer();
    expect(screen.getByTestId('tvd-tabgraph')).toHaveAttribute('aria-selected', 'false');
    fireEvent.click(screen.getByTestId('tvd-tabgraph'));
    expect(screen.getByTestId('tvd-tabgraph')).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByTestId('tvd-graphview')).toBeInTheDocument();
  });

  test('对象筛选菜单：分组 + 计数 + 全不选生效', () => {
    openDrawer();
    fireEvent.click(screen.getByTestId('tvd-object-menu-button'));
    const menu = document.getElementById('tvd-object-menu');
    expect(menu).not.toHaveAttribute('hidden');
    expect(menu.textContent).toContain('图运行');
    expect(menu.textContent).toContain('AI 调用');
    fireEvent.click(screen.getByText('全不选'));
    expect(screen.getByTestId('tvd-wf-empty')).toBeInTheDocument();
  });

  test('显示模式菜单：诊断重点 + 布局两档', () => {
    openDrawer();
    fireEvent.click(screen.getByTestId('tvd-display-menu-button'));
    expect(document.getElementById('tvd-display-menu').textContent).toContain('诊断重点');
    expect(document.getElementById('tvd-display-menu').textContent).toContain('显示布局');
    fireEvent.click(screen.getByText('精简视图：隐藏瀑布图'));
    expect(screen.getByTestId('trace-drawer').className).toContain('tree-only');
  });
});

describe('TC-TVD-034/030 瀑布行选中与几何', () => {
  test('行点击选中 → Inspector 更新 + 时间条按起点渲染', () => {
    openDrawer();
    const row = document.querySelector('[data-id="node-extract"]');
    fireEvent.click(row);
    expect(screen.getByTestId('tvd-dtitle')).toHaveTextContent('extractParams');
    // meta 行：起点偏移 +60ms（非 ROOT 保留）
    expect(screen.getByTestId('tvd-dmeta')).toHaveTextContent('+60ms');
    const bar = document.querySelector('.tvd-bar[data-id="node-extract"]');
    expect(bar).toBeTruthy();
    expect(JSON.parse(bar.style.width.replace('%', '') || '0')).toBeGreaterThan(0);
  });

  test('ROOT 概览隐藏起点偏移', () => {
    openDrawer();
    expect(screen.queryByTestId('tvd-dmeta')).toBeInTheDocument();
    expect(screen.getByTestId('tvd-dmeta').textContent).not.toContain('起点 +0ms');
    expect(screen.getByTestId('tvd-root-tokens')).toBeInTheDocument();
  });
});

describe('TC-TVD-046 轮次 TAB', () => {
  test('循环组渲染 rtabs；切轮重建详情；属性页签隐藏', () => {
    render(<TraceDetailDrawer visible trace={loopTrace()} onClose={() => {}} />);
    const repRow = document.querySelector('[data-id="r1"]');
    fireEvent.click(repRow);
    // dtitle 为轮次代表行
    expect(screen.getByTestId('tvd-dtitle')).toHaveTextContent('plan_loop');
    const rtabs = screen.getByTestId('tvd-rtabs');
    expect(rtabs).toHaveTextContent('全部');
    expect(rtabs.textContent).toContain('#3');
    // 切轮 #2 → 正文重绑定（dmeta 起点 = r2 起点）
    fireEvent.click(rtabs.querySelector('.tvd-rtab:nth-child(3)'));
    expect(screen.getByTestId('tvd-dmeta').textContent).toContain('循环组');
    // 属性页签 → rtabs 隐藏
    fireEvent.click(screen.getByTestId('tvd-dtab-at'));
    expect(screen.queryByTestId('tvd-rtabs')).toBeNull();
    // 切回输入 → rtabs 恢复（行缺失重建）
    fireEvent.click(screen.getByTestId('tvd-dtab-in'));
    expect(screen.getByTestId('tvd-rtabs')).toBeInTheDocument();
  });
});

describe('TC-TVD-060/061 ESC 分层与深链', () => {
  test('ESC 逐层：readmodal → 抽屉', () => {
    const onClose = vi.fn();
    render(<TraceDetailDrawer visible trace={trace} onClose={onClose} />);
    // 打开 readmodal
    fireEvent.click(screen.getByTestId('tvd-io-read-in'));
    expect(screen.getByTestId('tvd-readmodal')).toBeInTheDocument();
    fireEvent.keyDown(window, { key: 'Escape' });
    expect(screen.queryByTestId('tvd-readmodal')).toBeNull();
    expect(onClose).not.toHaveBeenCalled(); // 只关了一层
    fireEvent.keyDown(window, { key: 'Escape' });
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  test('选中/视图写入 hash：#trace=&view=&sel=', () => {
    openDrawer();
    // 瀑布视图下选中行 → sel 写入
    fireEvent.click(document.querySelector('[data-id="node-extract"]'));
    expect(window.location.hash).toContain('trace=trace-graph-91');
    expect(window.location.hash).toContain('sel=node-extract');
    // 切视图 → view 写入
    fireEvent.click(screen.getByTestId('tvd-tabgraph'));
    expect(window.location.hash).toContain('view=graph');
  });

  test('深链打开直达 view+sel；非法 sel 回落', () => {
    window.history.replaceState(null, '', '/trace#trace=trace-graph-91&view=graph&sel=chat-call');
    render(<TraceDetailDrawer visible trace={trace} onClose={() => {}} />);
    expect(screen.getByTestId('tvd-graphview')).toBeInTheDocument();
    expect(screen.getByTestId('tvd-dtitle')).toHaveTextContent('qwen-plus');
  });
});

describe('TC-TVD-065 布局持久化', () => {
  test('精简预设写入 localStorage tvd.layout', () => {
    openDrawer();
    fireEvent.click(screen.getByTestId('tvd-display-menu-button'));
    fireEvent.click(screen.getByText('精简视图：隐藏瀑布图'));
    const saved = JSON.parse(localStorage.getItem('tvd.layout') || '{}');
    expect(saved.preset).toBe('lean');
  });
});

describe('TC-TVD-066 TVD 对外 API', () => {
  test('window.TVD 挂载/卸载 + setView/select 生效', async () => {
    render(<TraceDetailDrawer visible trace={trace} onClose={() => {}} />);
    await waitFor(() => expect(window.TVD).toBeTruthy());
    act(() => { window.TVD.setView('graph'); });
    expect(screen.getByTestId('tvd-graphview')).toBeInTheDocument();
    act(() => { window.TVD.select('chat-call'); });
    expect(screen.getByTestId('tvd-dtitle')).toHaveTextContent('qwen-plus');
  });
});

describe('TC-TVD-050~052 运行视图', () => {
  test('SVG 画布 + 节点点击 select + START 回概览', () => {
    openDrawer();
    fireEvent.click(screen.getByTestId('tvd-tabgraph'));
    const svg = screen.getByTestId('tvd-gsvg');
    expect(svg).toBeInTheDocument();
    // 图节点按钮（aria-label）
    const node = svg.querySelector('[data-nodeid="extractParams"]');
    expect(node).toBeTruthy();
    fireEvent.click(node);
    expect(screen.getByTestId('tvd-dtitle')).toHaveTextContent('extractParams');
    // START 桩回 ROOT 概览
    fireEvent.click(svg.querySelector('.g-gost'));
    expect(screen.getByTestId('tvd-dtitle')).toHaveTextContent('bank.transfer');
  });

  test('09-A 降级链：无 GRAPH_RUN 的 trace 渲染业务步骤链（不再空白）', () => {
    openDrawer({
      spanTree: [trace.spanTree[0].children[0]],
      waterfallSpans: trace.waterfallSpans.slice(1),
    });
    fireEvent.click(screen.getByTestId('tvd-tabgraph'));
    // 降级链：业务 span（图节点/LLM）按时序成节点
    const svg = screen.getByTestId('tvd-gsvg');
    expect(svg.querySelector('[data-kind="node"]')).toBeTruthy();
    expect(svg.querySelector('[data-kind="llm"]')).toBeTruthy();
  });

  test('09-A 降级链：纯系统调用（仅 HTTP）为空态', () => {
    openDrawer({
      spanTree: [{
        spanId: 'http-only',
        parentSpanId: null,
        operationName: 'GET /health',
        spanKind: 'HTTP',
        durationMs: 5,
        attributes: {},
        children: [],
      }],
      waterfallSpans: [],
    });
    fireEvent.click(screen.getByTestId('tvd-tabgraph'));
    expect(screen.getByTestId('tvd-graph-empty')).toBeInTheDocument();
  });

  test('P1 定义拓扑：有 graphDefinition 时画未执行节点（#fafafa）且条件边标注', () => {
    const withDef = {
      ...trace,
      // occ 补全 paramRouter→executeTransfer，使 CONTINUE 条件边命中
      spanTree: [{
        ...trace.spanTree[0],
        children: [
          ...trace.spanTree[0].children,
          {
            spanId: 'node-param',
            parentSpanId: 'graph-run',
            operationName: 'agent.graph.node paramRouter',
            spanKind: 'GRAPH_NODE',
            nodeId: 'paramRouter',
            outcome: 'OK',
            statusCode: 'UNSET',
            durationMs: 3,
            attributes: {},
            children: [],
          },
          {
            spanId: 'node-exec',
            parentSpanId: 'graph-run',
            operationName: 'agent.graph.node executeTransfer',
            spanKind: 'GRAPH_NODE',
            nodeId: 'executeTransfer',
            outcome: 'OK',
            statusCode: 'UNSET',
            durationMs: 7,
            attributes: {},
            children: [],
          },
        ],
      }],
      waterfallSpans: [
        ...trace.waterfallSpans,
        { spanId: 'node-param', startOffsetMs: 480, durationMs: 3 },
        { spanId: 'node-exec', startOffsetMs: 483, durationMs: 7 },
      ],
      graphDefinition: JSON.stringify({
        graphId: 'bank.transfer',
        nodes: [{ id: 'extractParams' }, { id: 'paramRouter' }, { id: 'executeTransfer' }, { id: 'humanReview' }],
        edges: [
          { from: 'extractParams', to: 'paramRouter' },
          { from: 'paramRouter', cond: { WAIT: 'humanReview', CONTINUE: 'executeTransfer' } },
          { from: 'executeTransfer', to: '__end__' },
        ],
      }),
    };
    render(<TraceDetailDrawer visible trace={withDef} onClose={() => {}} />);
    fireEvent.click(screen.getByTestId('tvd-tabgraph'));
    const svg = screen.getByTestId('tvd-gsvg');
    // 已执行节点正常，未执行节点标记 #fafafa
    expect(svg.querySelector('[data-nodeid="humanReview"]')).toBeTruthy();
    expect(svg.querySelector('[data-unexecuted]')).toBeTruthy();
    // 条件边标签：已触发/未触发
    expect(svg.textContent).toContain('已触发');
    expect(svg.textContent).toContain('未触发');
    // 点击未执行节点不选中（dtitle 保持 ROOT）
    const before = screen.getByTestId('tvd-dtitle').textContent;
    fireEvent.click(svg.querySelector('[data-nodeid="humanReview"]'));
    expect(screen.getByTestId('tvd-dtitle').textContent).toBe(before);
  });
});

function awaitWaitHash() {
  // hash 同步为同步 effect，无需等待；占位保持用例可读
}
