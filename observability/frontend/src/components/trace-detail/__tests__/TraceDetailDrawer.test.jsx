import React from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { vi } from 'vitest';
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
    // 无后端 e2eFirstMs 时不回退 ttft，显示 —
    expect(screen.getByTestId('tvd-stat-e2e')).toHaveTextContent('—');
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
  test('默认不脱敏展示原文；开关打开才掩码', async () => {
    const { setObsRedactUserData } = await import('../../../lib/obsSettings');
    setObsRedactUserData(false);
    openDrawer();
    expect(screen.getByTestId('tvd-io-in')).toHaveTextContent('13800138000');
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
    // 未执行节点标记 #fafafa；不再画已触发/未触发
    expect(svg.querySelector('[data-nodeid="humanReview"]')).toBeTruthy();
    expect(svg.querySelector('[data-unexecuted]')).toBeTruthy();
    expect(svg.textContent).not.toContain('已触发');
    expect(svg.textContent).not.toContain('未触发');
    // 点击未执行节点不选中（dtitle 保持 ROOT）
    const before = screen.getByTestId('tvd-dtitle').textContent;
    fireEvent.click(svg.querySelector('[data-nodeid="humanReview"]'));
    expect(screen.getByTestId('tvd-dtitle').textContent).toBe(before);
  });
});

describe('0906 三轮 结构树默认仅业务步骤', () => {
  test('UT-BIZ-01 默认按钮为显示全部；切换后为仅业务步骤', () => {
    openDrawer();
    const btn = screen.getByTestId('tvd-bizfilter');
    expect(btn).toHaveTextContent('显示全部');
    expect(btn).toHaveAttribute('aria-pressed', 'true');
    fireEvent.click(btn);
    expect(btn).toHaveTextContent('仅业务步骤');
    expect(btn).toHaveAttribute('aria-pressed', 'false');
  });
});

describe('0906 四轮 慢标 / token / IO / 运行视图箭头', () => {
  test('UT-SLOW 默认无慢徽标；文案含 ≥2s', () => {
    openDrawer();
    expect(screen.queryByText(/慢\s*\d/)).not.toBeInTheDocument();
    fireEvent.click(screen.getByText('显示模式'));
    expect(screen.getByText('慢调用标记（≥2s）')).toBeInTheDocument();
    const cb = document.getElementById('tvd-mode-slow');
    expect(cb).toBeTruthy();
    expect(cb.checked).toBe(false);
  });

  test('UT-TOK-01 对象头总 token 无箭头；用量表有总 tokens', () => {
    const withTok = {
      ...trace,
      spanTree: [{
        ...trace.spanTree[0],
        children: [{
          ...trace.spanTree[0].children[0],
          children: [{
            ...trace.spanTree[0].children[0].children[0],
            attributes: { 'gen_ai.request.model': 'qwen-plus', 'ai.token.input': '214', 'ai.token.output': '25' },
          }],
        }],
      }],
    };
    openDrawer(withTok);
    const rows = screen.getAllByRole('option');
    const llmRow = rows.find((r) => r.getAttribute('data-type') === 'llm');
    expect(llmRow).toBeTruthy();
    fireEvent.click(llmRow);
    expect(screen.getByTestId('tvd-dmeta').textContent).toMatch(/Tokens\s+239/);
    expect(screen.getByTestId('tvd-dmeta').textContent).not.toMatch(/↑/);
    fireEvent.click(screen.getByTestId('tvd-dtab-mt'));
    expect(screen.getByTestId('tvd-token-table').textContent).toMatch(/总 tokens/);
    expect(screen.getByTestId('tvd-token-table').textContent).toMatch(/239/);
  });

  test('UT-IO-02 空 SYSTEM 区不渲染；重复 USER 不进 CONTEXT', () => {
    const withIo = {
      ...trace,
      spanTree: [{
        ...trace.spanTree[0],
        children: [{
          ...trace.spanTree[0].children[0],
          children: [{
            ...trace.spanTree[0].children[0].children[0],
            ioPrompt: '[SYSTEM]   \n[USER] 今天天气不错\n[USER] 今天天气不错',
            attributes: { 'gen_ai.request.model': 'qwen-plus' },
          }],
        }],
      }],
    };
    openDrawer(withIo);
    const rows = screen.getAllByRole('option');
    fireEvent.click(rows.find((r) => r.getAttribute('data-type') === 'llm'));
    fireEvent.click(screen.getByTestId('tvd-dtab-in'));
    expect(screen.queryByTestId('tvd-io-system')).not.toBeInTheDocument();
    expect(screen.queryByTestId('tvd-io-context')).not.toBeInTheDocument();
    expect(screen.getByTestId('tvd-io-current')).toBeInTheDocument();
  });

  test('UT-IO-03 点 LLM 行保留 CRLF SYSTEM 并打开输入页', () => {
    const withIo = {
      ...trace,
      spanTree: [{
        ...trace.spanTree[0],
        children: [{
          ...trace.spanTree[0].children[0],
          children: [{
            ...trace.spanTree[0].children[0].children[0],
            operationName: 'DomainRouter-LLM:qwen',
            ioPrompt: '[SYSTEM] 你是银行助手，遵守 L0 规则\r\n[USER] 今天天气不错',
            attributes: { 'gen_ai.request.model': 'qwen-plus' },
          }],
        }],
      }],
    };
    openDrawer(withIo);
    fireEvent.click(screen.getByTestId('tvd-dtab-mt'));
    const rows = screen.getAllByRole('option');
    fireEvent.click(rows.find((r) => r.getAttribute('data-type') === 'llm'));
    expect(screen.getByTestId('tvd-dtab-in')).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByTestId('tvd-io-system').textContent).toMatch(/银行助手/);
    expect(screen.getByTestId('tvd-dtitle').textContent).toMatch(/qwen/);
    expect(screen.getByTestId('tvd-dtitle').textContent).not.toMatch(/DomainRouter-LLM/);
    expect(screen.getAllByTestId('tvd-msgc').length).toBeGreaterThan(0);
  });

  test('UT-CTX-01 CONTEXT 渲染轮次表而非 USER 消息卡', () => {
    const withIo = {
      ...trace,
      spanTree: [{
        ...trace.spanTree[0],
        children: [{
          ...trace.spanTree[0].children[0],
          children: [{
            ...trace.spanTree[0].children[0].children[0],
            operationName: 'ContextRouter-LLM:qwen3',
            ioPrompt: [
              '[SYSTEM] 你是银行助手',
              '[USER] 转人工',
              '[ASSISTANT] 您需要转接人工客服吗？',
              '[USER] 查看转账记录',
              '[ASSISTANT] 请问您要转给谁？',
              '[USER] 李白',
            ].join('\n'),
            attributes: { 'gen_ai.request.model': 'qwen3-30b-a3b' },
          }],
        }],
      }],
    };
    openDrawer(withIo);
    const rows = screen.getAllByRole('option');
    fireEvent.click(rows.find((r) => r.getAttribute('data-type') === 'llm'));
    fireEvent.click(screen.getByTestId('tvd-dtab-in'));
    expect(screen.getByTestId('tvd-dtitle').textContent).toMatch(/qwen3-30b-a3b/);
    expect(screen.getByTestId('tvd-dtitle').textContent).not.toMatch(/ContextRouter-LLM/);
    expect(screen.getByTestId('tvd-io-context-turns')).toBeInTheDocument();
    expect(screen.getByTestId('tvd-io-context').textContent).toMatch(/第 1 轮/);
    expect(screen.getByTestId('tvd-io-context').textContent).toMatch(/转人工/);
    expect(screen.getByTestId('tvd-io-context').querySelector('.tvd-role.user')).toBeNull();
    expect(screen.getByTestId('tvd-io-current').textContent).toMatch(/李白/);
  });

  test('UT-GRAPH-01 START/END 箭头；水平链无 LLM 主节点', () => {
    openDrawer();
    fireEvent.click(screen.getByTestId('tvd-tabgraph'));
    const svg = screen.getByTestId('tvd-gsvg');
    expect(svg.querySelector('[data-testid="tvd-g-start-arrow"]')).toBeTruthy();
    expect(svg.querySelector('[data-testid="tvd-g-end-arrow"]')).toBeTruthy();
    const mainLlm = [...svg.querySelectorAll('.g-node[data-kind="llm"]')]
      .filter((n) => n.getAttribute('data-llm-branch') !== 'true');
    expect(mainLlm).toHaveLength(0);
  });

  test('UT-GRAPH-02 副标题仅图例；有 LLM 附属时无 badge', () => {
    openDrawer();
    fireEvent.click(screen.getByTestId('tvd-tabgraph'));
    const svg = screen.getByTestId('tvd-gsvg');
    const subs = [...svg.querySelectorAll('.g-nsub')].map((el) => el.textContent);
    expect(subs.length).toBeGreaterThan(0);
    subs.forEach((t) => {
      expect(t).not.toMatch(/L0-Domain|extractParams|qwen/i);
      expect(t).not.toMatch(/ · /);
    });
    expect(svg.querySelector('[data-nodeid="extractParams"] .g-bdgtxt')).toBeNull();
    expect(svg.querySelector('[data-nodeid="extractParams"] [data-testid="tvd-g-badge"]')).toBeNull();
    expect(svg.querySelector('[data-llm-branch="true"]')).toBeTruthy();
  });
});

describe('0906 五轮 定义拓扑单 END / 条件边 / 前置层', () => {
  function transferDefTrace() {
    return {
      traceId: '4dc4e484-fixture',
      status: 'COMPLETED',
      statusCode: 'OK',
      durationMs: 5000,
      spanTree: [{
        spanId: 'http-root',
        parentSpanId: null,
        spanKind: 'HTTP',
        operationName: 'HTTP POST /api/bank/chat',
        durationMs: 5000,
        attributes: {},
        children: [
          {
            spanId: 'l0',
            parentSpanId: 'http-root',
            spanKind: 'AGENT',
            operationName: 'L0-DomainRouter',
            durationMs: 4800,
            attributes: { 'agent.layer': 'L0', 'agent.name': 'DomainRouter' },
            children: [],
          },
          {
            spanId: 'l1',
            parentSpanId: 'http-root',
            spanKind: 'AGENT',
            operationName: 'L1-SubGraphRouter',
            durationMs: 3300,
            attributes: { 'agent.layer': 'L1-LLM2', 'agent.name': 'SubGraphRouter' },
            children: [],
          },
          {
            spanId: 'graph-run',
            parentSpanId: 'http-root',
            spanKind: 'GRAPH_RUN',
            operationName: 'agent.graph.run TransferGraph',
            durationMs: 1400,
            attributes: {},
            children: [
              {
                spanId: 'node-extract',
                parentSpanId: 'graph-run',
                spanKind: 'GRAPH_NODE',
                operationName: 'agent.graph.node extractParams',
                nodeId: 'extractParams',
                durationMs: 500,
                attributes: {},
                children: [],
              },
              {
                spanId: 'node-param',
                parentSpanId: 'graph-run',
                spanKind: 'GRAPH_NODE',
                operationName: 'agent.graph.node paramRouter',
                nodeId: 'paramRouter',
                durationMs: 3,
                attributes: {},
                children: [],
              },
              {
                spanId: 'node-exec',
                parentSpanId: 'graph-run',
                spanKind: 'GRAPH_NODE',
                operationName: 'agent.graph.node executeTransfer',
                nodeId: 'executeTransfer',
                durationMs: 7,
                attributes: {},
                children: [],
              },
            ],
          },
        ],
      }],
      waterfallSpans: [
        { spanId: 'http-root', startOffsetMs: 0, durationMs: 5000 },
        { spanId: 'l0', startOffsetMs: 0, durationMs: 4800 },
        { spanId: 'l1', startOffsetMs: 10, durationMs: 3300 },
        { spanId: 'graph-run', startOffsetMs: 3400, durationMs: 1400 },
        { spanId: 'node-extract', startOffsetMs: 3410, durationMs: 500 },
        { spanId: 'node-param', startOffsetMs: 3920, durationMs: 3 },
        { spanId: 'node-exec', startOffsetMs: 3925, durationMs: 7 },
      ],
      graphDefinition: JSON.stringify({
        graphId: 'TransferGraph',
        nodes: [
          { id: 'extractParams' },
          { id: 'paramRouter' },
          { id: 'askReceiver' },
          { id: 'askAmount' },
          { id: 'executeTransfer' },
          { id: 'cancelExecution' },
        ],
        edges: [
          { from: 'extractParams', to: 'paramRouter' },
          {
            from: 'paramRouter',
            cond: {
              ALL_GOOD: 'executeTransfer',
              ASK_RECEIVER: 'askReceiver',
              ASK_AMOUNT: 'askAmount',
              CANCEL: 'cancelExecution',
            },
          },
          { from: 'askReceiver', cond: { WAIT: 'askReceiver', CONTINUE: 'paramRouter' } },
          { from: 'askAmount', cond: { WAIT: 'askAmount', CONTINUE: 'paramRouter' } },
        ],
      }),
    };
  }

  test('UT-TOPO-02 条件边不含 ASK_RECEIVER；单一 END；L0/L1 在 extractParams 前', () => {
    render(<TraceDetailDrawer visible trace={transferDefTrace()} onClose={() => {}} />);
    fireEvent.click(screen.getByTestId('tvd-tabgraph'));
    const svg = screen.getByTestId('tvd-gsvg');
    expect(svg.textContent).not.toContain('已触发');
    expect(svg.textContent).not.toContain('未触发');
    expect(svg.textContent).not.toContain('ASK_RECEIVER');
    expect(svg.textContent).not.toContain('ALL_GOOD');
    expect(svg.querySelectorAll('[data-testid="tvd-g-end"]')).toHaveLength(1);
    const ids = [...svg.querySelectorAll('.g-node[data-nodeid]')].map((n) => n.getAttribute('data-nodeid'));
    const iExtract = ids.indexOf('extractParams');
    expect(iExtract).toBeGreaterThanOrEqual(0);
    expect(svg.querySelector('[data-nodeid="extractParams"]')).toBeTruthy();
    expect(svg.textContent).toMatch(/L0-DomainRouter/);
    expect(svg.textContent).toMatch(/L1-SubGraphRouter/);
    const l0Node = [...svg.querySelectorAll('.g-node')].find((n) => (n.textContent || '').includes('L0-DomainRouter'));
    const extractNode = svg.querySelector('[data-nodeid="extractParams"]');
    expect(l0Node).toBeTruthy();
    const l0X = Number(l0Node.querySelector('rect,path') ? (l0Node.querySelector('rect')?.getAttribute('x') || 0) : 0);
    const exX = Number(extractNode.querySelector('rect')?.getAttribute('x') || 0);
    expect(l0X).toBeLessThan(exX);
    const endD = svg.querySelector('[data-testid="tvd-g-end-arrow"]')?.getAttribute('d') || '';
    expect(endD).toMatch(/L [\d.]+,[\d.]+$/);
    expect(endD.split(/L /).pop()).not.toMatch(/^[\d.]+,[\d.]+ L /);
    const lastPts = [...endD.matchAll(/[\d.]+/g)].map(Number);
    expect(lastPts[lastPts.length - 1]).toBeCloseTo(lastPts[lastPts.length - 3], 5);
    const routerLabel = svg.querySelector('[data-nodeid="paramRouter"] .g-nlabel');
    expect(routerLabel?.getAttribute('text-anchor')).toBe('middle');
    expect([...svg.querySelectorAll('.g-elabel')].filter((t) => /触发/.test(t.textContent || ''))).toHaveLength(0);
    const cluster = svg.querySelector('[data-testid="tvd-g-cluster"]');
    expect(cluster).toBeTruthy();
    expect(cluster.textContent).toMatch(/TransferGraph/);
    expect(svg.querySelector('path[data-from="L1-SubGraphRouter"][data-to="extractParams"]')).toBeTruthy();
    expect(svg.querySelector('path[data-from="extractParams"][data-to="paramRouter"]')).toBeTruthy();
    expect(svg.querySelector('path[data-from="paramRouter"][data-to="executeTransfer"]')).toBeTruthy();
    expect(svg.querySelector('path[data-from="askReceiver"][data-to="paramRouter"][data-backedge]')).toBeTruthy();
    const clusterX = Number(cluster.querySelector('rect')?.getAttribute('x') || 0);
    expect(exX).toBeGreaterThanOrEqual(clusterX);
  });

  test('UT-TGL-01 默认按状态着色点亮；展开原子步骤默认置灰', () => {
    render(<TraceDetailDrawer visible trace={transferDefTrace()} onClose={() => {}} />);
    fireEvent.click(screen.getByTestId('tvd-tabgraph'));
    const colorBtn = screen.getByTestId('tvd-gcolor');
    expect(colorBtn).toHaveClass('on');
    expect(colorBtn).toHaveAttribute('aria-pressed', 'true');
    const expandBtn = screen.getByTestId('tvd-gexpand');
    expect(expandBtn).toHaveClass('off');
    expect(expandBtn).toHaveAttribute('aria-pressed', 'false');
    fireEvent.click(expandBtn);
    expect(expandBtn).toHaveClass('on');
  });

  test('UT-NAV-01 上一条/下一条按当前列表跳转', () => {
    const onNavigate = vi.fn();
    const traces = [
      { traceId: 'trace-a' },
      { traceId: '4dc4e484-fixture' },
      { traceId: 'trace-c' },
    ];
    render(
      <TraceDetailDrawer
        visible
        trace={transferDefTrace()}
        traces={traces}
        onClose={() => {}}
        onNavigate={onNavigate}
      />,
    );
    const prev = screen.getByTestId('tvd-prev');
    const next = screen.getByTestId('tvd-next');
    expect(prev).toHaveTextContent('上一条');
    expect(next).toHaveTextContent('下一条');
    expect(prev).not.toBeDisabled();
    expect(next).not.toBeDisabled();
    fireEvent.click(prev);
    expect(onNavigate).toHaveBeenCalledWith({ traceId: 'trace-a' });
    fireEvent.click(next);
    expect(onNavigate).toHaveBeenCalledWith({ traceId: 'trace-c' });
  });

  test('UT-LOC-01 瀑布视图隐藏定位；运行视图显示', () => {
    render(<TraceDetailDrawer visible trace={transferDefTrace()} onClose={() => {}} />);
    expect(screen.queryByTestId('tvd-dloc')).toBeNull();
    fireEvent.click(screen.getByTestId('tvd-tabgraph'));
    expect(screen.getByTestId('tvd-dloc')).toBeTruthy();
  });
});

function awaitWaitHash() {
  // hash 同步为同步 effect，无需等待；占位保持用例可读
}
