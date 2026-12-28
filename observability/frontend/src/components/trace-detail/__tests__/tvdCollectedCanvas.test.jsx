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
    expect(screen.queryByTestId('tvd-gkind-http')).toBeNull();
    fireEvent.click(screen.getByTestId('tvd-mode-compact'));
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
    fireEvent.click(screen.getByTestId('tvd-mode-full'));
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

describe('无业务图的银行请求路由顺序', () => {
  const input = { spanId: 'request', operationName: 'workflow.input', spanKind: 'OTHER', durationMs: 3000, attributes: { intent: 'CHAT' } };
  const domain = { spanId: 'domain', parentSpanId: 'request', operationName: 'L0-DomainRouter', spanKind: 'AGENT', durationMs: 0, attributes: { 'routing.domain': 'CHAT' } };
  const context = { spanId: 'context', parentSpanId: 'request', operationName: 'L1-ContextRouter', spanKind: 'AGENT', durationMs: 0, attributes: { 'routing.decision': 'SWITCH' } };
  const subgraph = { spanId: 'subgraph', parentSpanId: 'request', operationName: 'L1-SubGraphRouter', spanKind: 'AGENT', durationMs: 2950, attributes: { 'routing.intent': 'CHAT' } };
  const llm = { spanId: 'call', parentSpanId: 'subgraph', operationName: 'layered-routing.model', spanKind: 'GEN_AI', durationMs: 2950, attributes: { 'gen_ai.request.model': 'qwen-test' } };

  function openRoute(input, stages, calls = []) {
    const collectedSpans = [input, ...stages, ...calls];
    const toTree = raw => ({ ...raw, children: collectedSpans.filter(span => span.parentSpanId === raw.spanId).map(toTree) });
    const trace = { traceId: 'bank-route-without-graph', durationMs: 3000, collectedSpans,
      spanTree: [toTree(input)], waterfallSpans: collectedSpans.map(span => ({ spanId: span.spanId, startOffsetMs: 0 })) };
    window.history.replaceState(null, '', '/trace');
    const { container } = render(<TraceDetailDrawer visible trace={trace} onClose={() => {}} />);
    fireEvent.click(screen.getByTestId('tvd-tabgraph'));
    return container;
  }

  function routingEdges(container) {
    return Array.from(container.querySelectorAll('[data-edge-state="ROUTING_ORDER"]'),
      edge => [edge.getAttribute('data-from'), edge.getAttribute('data-to')]);
  }

  test('同毫秒且原始列表乱序时，路由按领域、上下文、子图展示，LLM 归属子图路由', () => {
    const container = openRoute(input, [subgraph, context, domain], [llm]);
    expect(screen.getByTestId('tvd-routing-path-title')).toHaveTextContent('本次路由顺序');
    expect(routingEdges(container)).toEqual([['request', 'L0-DomainRouter'],
      ['L0-DomainRouter', 'L1-ContextRouter'], ['L1-ContextRouter', 'L1-SubGraphRouter']]);
    expect(container.querySelectorAll('[data-edge-state="COLLECTED_PARENT"], [data-edge-state="OBSERVED"]')).toHaveLength(0);
    expect(screen.queryByTestId('tvd-replay')).not.toBeInTheDocument();
    expect(screen.queryByText('人工客服指引')).not.toBeInTheDocument();
    const model = screen.getByRole('button', { name: /qwen-test/ });
    expect(model).toHaveAttribute('data-llm', '3-0');
    fireEvent.click(model);
    expect(screen.getByTestId('tvd-span-id')).toHaveTextContent('call');
  });

  test('无图路由保留嵌套检索调用，且不伪造路由边', () => {
    const retrieval = { ...llm, spanId: 'rag', parentSpanId: 'call', operationName: 'lookup', spanKind: 'RAG' };
    const container = openRoute(input, [domain, context, subgraph], [llm, retrieval]);
    expect(routingEdges(container)).toHaveLength(3);
    const node = container.querySelector('#tvd-gsvg [data-span-id="rag"]');
    expect(node).toHaveAttribute('data-kind', 'retrieval');
    fireEvent.click(node);
    expect(screen.getByTestId('tvd-span-id')).toHaveTextContent('rag');
  });

  test('Spring 显式转人工可直接从领域路由到指引处理，按已采集阶段绘制', () => {
    const request = { ...input, operationName: 'POST /api/bank/chat', spanKind: 'HTTP' };
    const handler = { ...context, spanId: 'handoff', operationName: 'L1-ChatService',
      attributes: { 'routing.mode': 'keyword_handoff', intent: 'CHAT' } };
    const container = openRoute(request, [handler, { ...domain, attributes: { intent: 'CHAT', 'routing.mode': 'llm_fallback' } }]);
    expect(routingEdges(container)).toEqual([['request', 'L0-DomainRouter'], ['L0-DomainRouter', 'L1-ChatService']]);
    expect(screen.getByText('人工客服指引')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /L1-SubGraphRouter/ })).not.toBeInTheDocument();
  });

  test('流式聊天仅连接同一入口下先后执行的路由与回答，保留路由的嵌套模型', () => {
    const request = { ...input, operationName: 'POST /api/chat/stream', spanKind: 'HTTP' };
    const gateway = { ...domain, spanId: 'gateway', operationName: 'gateway.forward', spanKind: 'OTHER' };
    const inner = { ...request, spanId: 'inner', parentSpanId: 'gateway' };
    const stage = { ...domain, operationName: 'domain', parentSpanId: 'inner', startEpochMs: 100, durationMs: 25,
      attributes: { 'ai.orchestration.stage': 'domain' } };
    const response = { ...llm, parentSpanId: 'inner', startEpochMs: 130, durationMs: 20,
      attributes: { 'ai.control.layer': 'CHAT', 'gen_ai.request.model': 'answer-model' } };
    const container = openRoute(request, [gateway, inner, stage], [response, { ...llm, spanId: 'nested', parentSpanId: 'domain' }]);
    expect(routingEdges(container)).toHaveLength(2);
    expect(container.querySelector('[data-span-id="call"]')).toHaveAttribute('data-kind', 'llm');
    expect(screen.getByRole('button', { name: /qwen-test/ })).toBeInTheDocument();
  });

  test('未支持的闲聊保留三段路由和模型', () => {
    const container = openRoute({ ...input, attributes: { intent: 'UNSUPPORTED' } },
      [domain, context, { ...subgraph, attributes: { 'routing.intent': 'UNKNOWN' } }], [llm]);
    expect(routingEdges(container)).toHaveLength(3);
    expect(screen.getByRole('button', { name: /qwen-test/ })).toBeInTheDocument();
  });

  test('槽位续接未命中后再次判域，按实例保留末尾的 L0', () => {
    const container = openRoute({ ...input, attributes: {} }, [
      { ...domain, spanId: 'retry', startEpochMs: 3000, attributes: { intent: 'CHAT', 'routing.mode': 'llm_fallback' } },
      { ...domain, startEpochMs: 1, attributes: { intent: 'WEALTH', 'routing.mode': 'slot_fill' } },
      { ...context, startEpochMs: 22, attributes: { intent: 'SWITCH' } },
      { ...subgraph, startEpochMs: 22, attributes: { intent: 'UNKNOWN' } },
    ], [llm, { ...llm, spanId: 'other', parentSpanId: 'retry' }]);
    expect(routingEdges(container)).toHaveLength(4);
    expect(routingEdges(container)[3]).toEqual(['L1-SubGraphRouter', 'L0-DomainRouter']);
    expect(screen.getAllByRole('button', { name: /qwen-test/ })).toHaveLength(2);
  });

  test('领域判定直接结束时，已返回的模型挂回路由并显示双向箭头', () => {
    const ui = openRoute({ ...input, operationName: 'POST /api/bank/chat', spanKind: 'HTTP', attributes: {} },
      [{ ...domain, attributes: { intent: 'CHAT' } }],
      [{ ...llm, parentSpanId: 'domain', attributes: { 'ai.io.response': 'CHAT' } }]);
    expect(routingEdges(ui)).toHaveLength(1);
    expect(ui.querySelectorAll('[data-llm]')).toHaveLength(1);
    expect(ui.querySelectorAll('path[marker-end="url(#tvdarr-llm)"]')).toHaveLength(2);
  });

  test('续办保留已声明的预校验技能和路由关系', () => {
    const ui = openRoute(input, [
      { ...domain, startEpochMs: 1, attributes: { intent: 'WEALTH' } },
      { ...context, startEpochMs: 2, attributes: { intent: 'FOLLOW' } },
      { spanId: 'preview', parentSpanId: 'request', spanKind: 'SKILL', operationName: 'skill:preview',
        startEpochMs: 5, durationMs: 5, attributes: { 'ai.orchestration.stage': 'PRECHECK' } },
    ]);
    expect(routingEdges(ui)).toHaveLength(3);
    expect(ui.querySelector('[data-span-id="preview"]')).toBeInTheDocument();
  });

  test('续办仅展示已执行的两级路由，不合成购买子图', () => {
    const first = { ...domain, startEpochMs: 12, attributes: { 'routing.domain': 'WEALTH' } };
    const follow = { ...context, startEpochMs: 12, attributes: { 'routing.decision': 'FOLLOW' } };
    const ui = openRoute({ ...input, attributes: { intent: 'wealth_purchase' } }, [follow, first],
      [{ ...llm, parentSpanId: 'context' }]);
    expect(routingEdges(ui)).toEqual([['request', 'L0-DomainRouter'], ['L0-DomainRouter', 'L1-ContextRouter']]);
    expect(screen.getByRole('button', { name: /qwen-test/ })).toHaveAttribute('data-llm', '2-0');
  });

  test('失败的子图路由仍可按实际顺序查看', () => {
    const request = { ...input, operationName: 'POST /api/bank/chat', spanKind: 'HTTP', attributes: {} };
    const ui = openRoute(request, [
      { ...domain, startEpochMs: 1, attributes: { intent: 'WEALTH' } },
      { ...context, startEpochMs: 2 },
      { ...subgraph, startEpochMs: 3, statusCode: 'ERROR', attributes: { intent: 'UNKNOWN' } },
    ], [llm]);
    expect(routingEdges(ui)).toHaveLength(3);
    expect(screen.getByRole('button', { name: /qwen-test/ })).toHaveAttribute('data-llm', '3-0');
  });

  test('上下文和领域路由并发时不合成续办顺序', () => {
    openRoute(input, [{ ...domain, startEpochMs: 0, durationMs: 100 },
      { ...context, startEpochMs: 10, attributes: { intent: 'FOLLOW' } }]);
    expect(screen.getByTestId('tvd-collected-title')).toBeInTheDocument();
  });

  test('缺少合法 SWITCH 证据时仍展示原始父子调用', () => {
    const follow = { ...context, attributes: { 'routing.decision': 'FOLLOW' } };
    const container = openRoute(input, [domain, follow, subgraph], [llm]);
    expect(screen.getByTestId('tvd-collected-title')).toHaveTextContent('已采集调用');
    expect(routingEdges(container)).toHaveLength(0);
    fireEvent.click(screen.getByTestId('tvd-mode-full'));
    expect(container.querySelectorAll('[data-edge-state="COLLECTED_PARENT"]')).toHaveLength(4);
  });
});
