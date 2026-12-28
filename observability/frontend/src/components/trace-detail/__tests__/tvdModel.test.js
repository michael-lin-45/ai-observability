import { describe, expect, test } from 'vitest';
import {
  buildTvdTrace,
  toTvdType,
  projectIo,
  parsePromptMessages,
  barGeom,
  selfDuration,
  slowTop5,
  errorClosure,
  buildTvdHash,
  parseTvdHash,
  IO_MAX_CHARS,
  SLOW_MS,
  MAIN_PATH_KINDS,
  flattenLayerSiblings,
  buildMainPathChain,
  llmSatellitesOf,
} from '../tvdModel';
import { computeSlowMarks, computeKindHidden } from '../WaterfallView';

/** 等价 SpanNodeVO（waterfallSpans 携带起点）。 */
function span(over = {}) {
  return {
    spanId: over.spanId || 's1',
    parentSpanId: over.parentSpanId || null,
    operationName: over.operationName || 'agent.graph.run bank.transfer',
    spanKind: over.spanKind || 'GRAPH_RUN',
    durationMs: over.durationMs ?? 1000,
    statusCode: over.statusCode || 'OK',
    outcome: over.outcome || 'OK',
    attributes: over.attributes || {},
    nodeId: over.nodeId || null,
    graphRunId: over.graphRunId || 'run-1',
    ioPrompt: over.ioPrompt,
    ioResponse: over.ioResponse,
    children: over.children || [],
  };
}

const baseTrace = () => ({
  traceId: 'trc_x1',
  totalDurationMs: 10000,
  ttftMs: 4000,
  statusCode: 'OK',
  spanTree: [
    span({
      spanId: 'root',
      children: [
        span({
          spanId: 'n1',
          parentSpanId: 'root',
          spanKind: 'GRAPH_NODE',
          operationName: 'agent.graph.node extract_params',
          nodeId: 'extract_params',
          durationMs: 380,
          attributes: { 'gen_ai.request.model': 'qwen-plus', 'ai.token.input': '180', 'ai.token.output': '20' },
        }),
        span({
          spanId: 'n2',
          parentSpanId: 'root',
          spanKind: 'GEN_AI',
          operationName: 'llm:chat qwen-plus',
          durationMs: 260,
          attributes: { 'gen_ai.request.model': 'qwen-plus', 'ai.token.input': '50', 'ai.token.output': '30' },
          children: [
            span({
              spanId: 'http1',
              parentSpanId: 'n2',
              spanKind: 'HTTP',
              operationName: 'GET /api',
              durationMs: 100,
            }),
          ],
        }),
      ],
    }),
  ],
  waterfallSpans: [
    { spanId: 'root', startOffsetMs: 0, durationMs: 10000 },
    { spanId: 'n1', startOffsetMs: 60, durationMs: 380 },
    { spanId: 'n2', startOffsetMs: 470, durationMs: 260 },
  ],
});

describe('TC-TVD-001 kind 映射', () => {
  test('spanKind 语义映射到 KIND（含辅助模型类型）', () => {
    expect(toTvdType('GRAPH_RUN')).toBe('graph');
    expect(toTvdType('GRAPH_NODE')).toBe('node');
    expect(toTvdType('GEN_AI')).toBe('llm');
    expect(toTvdType('GEN_AI', { 'gen_ai.operation.name': 'embed query' })).toBe('embedding');
    expect(toTvdType('EMBEDDING')).toBe('embedding');
    expect(toTvdType('RERANK')).toBe('rerank');
    expect(toTvdType('RECOMMENDATION')).toBe('recommendation');
    expect(toTvdType('RAG')).toBe('retrieval');
    expect(toTvdType('MCP')).toBe('mcp');
    expect(toTvdType('TOOL')).toBe('tool');
    expect(toTvdType('SKILL')).toBe('skill');
    expect(toTvdType('GUARDRAIL')).toBe('guardrail');
    expect(toTvdType('AGENT')).toBe('agent');
    expect(toTvdType('HTTP')).toBe('http');
    expect(toTvdType('DB')).toBe('db');
    expect(toTvdType('UNKNOWN')).toBe('other');
    expect(toTvdType('')).toBe('other');
  });

  test('徽章文案与规格 §2.4 单一来源', () => {
    // 延迟导入避免循环依赖问题（tvdTokens 无依赖，直接可用）
    return import('../tvdTokens').then(({ TVD_KIND }) => {
      expect(TVD_KIND.graph.label).toBe('图运行');
      expect(TVD_KIND.node.label).toBe('图节点');
      expect(TVD_KIND.llm.label).toBe('LLM 调用');
      expect(TVD_KIND.rerank.label).toBe('精排模型');
      expect(TVD_KIND.recommendation.label).toBe('推荐模型');
      expect(TVD_KIND.retrieval.label).toBe('RAG 检索');
      expect(TVD_KIND.mcp.label).toBe('MCP 工具');
      expect(TVD_KIND.guardrail.label).toBe('安全校验');
      expect(TVD_KIND.agent.label).toBe('Agent');
      expect(TVD_KIND.gateway.label).toBe('网关');
      expect(TVD_KIND.knowledge.label).toBe('知识检索流程');
      expect(toTvdType('OTHER', { 'rag.source': 'catalog', 'rag.retrieval.outcome': 'hit' })).toBe('knowledge');
      expect(toTvdType('RAG', { 'rag.source': 'catalog', 'rag.retrieval.outcome': 'hit' })).toBe('retrieval');
      expect(Object.keys(TVD_KIND)).toHaveLength(17);
    });
  });
});

describe('TC-TVD-002/003 起点与时长', () => {
  test('waterfallSpans 提供精确起点；durationMs 映射 d', () => {
    const tvd = buildTvdTrace(baseTrace());
    expect(tvd.byId.get('n1').s).toBe(60);
    expect(tvd.byId.get('n1').d).toBe(380);
    expect(tvd.byId.get('n2').s).toBe(470);
  });

  test('waterfallSpans 未覆盖的 span（HTTP）回退父起点，不产生 NaN', () => {
    const tvd = buildTvdTrace(baseTrace());
    const http = tvd.byId.get('http1');
    expect(http.s).toBe(470); // 父 n2 起点
    expect(Number.isFinite(http.d)).toBe(true);
  });

  test('保留后端时钟偏移原因供详情视图标注，不改变瀑布时长', () => {
    const input = baseTrace();
    input.spanTree[0].children[0].clockSkewReason = 'CLOCK_SKEW_OUT_OF_ORDER';
    const tvd = buildTvdTrace(input);
    const child = tvd.byId.get('n1');

    expect(child.clockSkewReason).toBe('CLOCK_SKEW_OUT_OF_ORDER');
    expect(child.d).toBe(380);
    expect(child.s).toBe(60);
  });
});

describe('TC-TVD-004 depth 计算', () => {
  test('pid 链推算 depth：根=0 逐层 +1', () => {
    const tvd = buildTvdTrace(baseTrace());
    expect(tvd.byId.get('root').depth).toBe(0);
    expect(tvd.byId.get('n1').depth).toBe(1);
    expect(tvd.byId.get('http1').depth).toBe(2);
  });
});

describe('TC-TVD-005/008/009 指标取值', () => {
  test('tokens/model 取值与老代码同键（ai.token.* / gen_ai.request.model）', () => {
    const tvd = buildTvdTrace(baseTrace());
    const n1 = tvd.byId.get('n1');
    expect(n1.tok).toEqual([180, 20]);
    expect(n1.model).toBe('qwen-plus');
    expect(tvd.byId.get('root').tok).toBeNull();
  });

  test('TC-TVD-007 E2E 首响用后端 e2eFirstMs；无该字段不回退 ttft', () => {
    expect(buildTvdTrace({ ...baseTrace(), e2eFirstMs: 5100 }).e2eFirstMs).toBe(5100);
    expect(buildTvdTrace(baseTrace()).e2eFirstMs).toBeNull();
    expect(buildTvdTrace({ ...baseTrace(), ttftMs: null, ttft: 3500 }).e2eFirstMs).toBeNull();
  });

  test('TC-TVD-009 span 级首 token（time_to_first_chunk）与流式标记', () => {
    const t = baseTrace();
    t.spanTree[0].children[1].attributes['gen_ai.response.time_to_first_chunk'] = '800';
    t.spanTree[0].children[1].attributes['gen_ai.response.stream'] = 'true';
    const tvd = buildTvdTrace(t);
    const llm = tvd.byId.get('n2');
    expect(llm.ttft).toBe(800);
    expect(llm.stream).toBe(true);
  });
});

describe('TC-TVD-006 错误态', () => {
  test('statusCode/outcome ∈ ERROR/ERR/FAILED → err=true', () => {
    const t = baseTrace();
    t.spanTree[0].children[0].statusCode = 'ERROR';
    t.spanTree[0].children[0].outcome = 'ERROR';
    const tvd = buildTvdTrace(t);
    expect(tvd.byId.get('n1').err).toBe(true);
    expect(tvd.byId.get('n2').err).toBe(false);
  });
});

describe('TC-TVD-010 循环组识别与徽章 token 口径', () => {
  test('同 nodeId 连续 ≥2 个 GRAPH_NODE → grp；代表行 tokens = 各轮子级之和（防双计）', () => {
    const t = baseTrace();
    const root = t.spanTree[0];
    const mkRound = (id, dur, childTok) => span({
      spanId: id,
      parentSpanId: 'root',
      spanKind: 'GRAPH_NODE',
      operationName: 'agent.graph.node plan_loop',
      nodeId: 'plan_loop',
      durationMs: dur,
      attributes: childTok ? { 'ai.token.input': String(childTok) } : {},
      children: childTok ? [span({
        spanId: `${id}-llm`,
        parentSpanId: id,
        spanKind: 'GEN_AI',
        operationName: 'llm:plan',
        durationMs: dur - 100,
        attributes: { 'ai.token.input': String(childTok) },
      })] : [],
    });
    root.children.push(mkRound('r1', 2100, 1046));
    root.children.push(mkRound('r2', 3000, 2759));
    root.children.push(mkRound('r3', 1800, 1798));
    const tvd = buildTvdTrace(t);
    const grp = tvd.loopGroups.find((g) => g.nodeId === 'plan_loop');
    expect(grp).toBeTruthy();
    expect(grp.count).toBe(3);
    const rep = tvd.byId.get('r1');
    expect(rep.loopRep).toBe(true);
    expect(rep.loopCount).toBe(3);
    // 正确口径：1046+2759+1798=5603（每轮取子级子树之和），而非 wrapper 双计
    expect(rep.loopTokens).toBe(5603);
    expect(tvd.byId.get('r2').roundIndex).toBe(2);
  });
});

describe('TC-TVD-011/012 IO 三层投影与脱敏', () => {
  test('projectIo 默认不脱敏；redactUserData 才掩码手机号/卡号', () => {
    const raw = '请给 13800138000 转账到 6222021234567890123';
    expect(projectIo(raw).text).toContain('13800138000');
    const io = projectIo(raw, { redactUserData: true });
    expect(io.text).not.toContain('13800138000');
    expect(io.text).toContain('138****8000');
    expect(io.truncated).toBe(false);
  });

  test('超长纯文本截断并标注总长', () => {
    const long = 'a'.repeat(IO_MAX_CHARS + 100);
    const io = projectIo(long);
    expect(io.truncated).toBe(true);
    expect(io.total).toBe(IO_MAX_CHARS + 100);
    expect(io.text.length).toBeLessThanOrEqual(IO_MAX_CHARS + 1);
  });

  test('超长 [ROLE] prompt 从尾部截，保住历史和末条 USER', () => {
    const prompt = `[SYSTEM] ${'规则'.repeat(20000)}\n[USER] 上一轮问余额\n[ASSISTANT] 100 元\n[USER] 对比一下稳利宝`;
    const io = projectIo(prompt);
    expect(io.truncated).toBe(true);
    expect(io.text).toContain('[USER] 对比一下稳利宝');
    expect(io.text).toContain('上一轮问余额');
    const msgs = parsePromptMessages(io.text);
    expect(msgs.current[0].text).toContain('对比一下稳利宝');
    expect(msgs.history.some((m) => m.text.includes('上一轮问余额'))).toBe(true);
  });

  test('空内容返回 null', () => {
    expect(projectIo('')).toBeNull();
    expect(projectIo(null)).toBeNull();
  });

  test('ROOT 概览 IO 来自 ioInput/ioOutput', () => {
    const t = baseTrace();
    t.ioInput = { label: '用户原始请求', content: '余额查询 13800138000' };
    t.ioOutput = { label: '最终输出', content: '余额 100 元' };
    const tvd = buildTvdTrace(t, { redactUserData: true });
    expect(tvd.rootIo.in.text).toContain('138****8000');
    expect(tvd.rootIo.out.text).toContain('余额 100 元');
  });
});

describe('几何与诊断集合', () => {
  test('barGeom：left ≥ -4%、width ≥ 0.2%', () => {
    const g1 = barGeom({ s: -500, d: 1 }, 1000);
    expect(parseFloat(g1.left)).toBe(-4);
    expect(parseFloat(g1.width)).toBeGreaterThanOrEqual(0.2);
    const g2 = barGeom({ s: 100, d: 5 }, 1000);
    expect(g2.left).toBe('10%');
    expect(g2.width).toBe('0.5%');
    const g3 = barGeom({ s: 493, d: 780 }, 1880);
    expect(parseFloat(g3.left) + parseFloat(g3.width)).toBeCloseTo((493 + 780) / 1880 * 100, 4);
    expect(parseFloat(g3.left)).toBeCloseTo(493 / 1880 * 100, 4);
    expect(parseFloat(g3.width)).toBeCloseTo(780 / 1880 * 100, 4);
  });

  test('selfDuration：自身 = 总 - 直接子级之和', () => {
    const spanA = { d: 1000 };
    const children = [{ d: 300 }, { d: 200 }];
    expect(selfDuration(spanA, children)).toBe(500);
    expect(selfDuration(spanA, [{ d: 300 }, { d: 900 }])).toBe(0);
  });

  test('slowTop5 聚合 grp 取代表', () => {
    const spans = [
      { id: 'a', d: 100, grp: null },
      { id: 'b', d: 900, grp: 'g1' },
      { id: 'c', d: 800, grp: 'g1' },
      { id: 'd', d: 700, grp: null },
    ];
    const top = slowTop5(spans);
    expect(top.has('b')).toBe(true);
    expect(top.has('c')).toBe(false); // 同 grp 只取代表
    expect(top.has('d')).toBe(true);
  });

  test('errorClosure 含祖先链', () => {
    const t = baseTrace();
    t.spanTree[0].children[1].children[0].statusCode = 'ERROR';
    const tvd = buildTvdTrace(t);
    const keep = errorClosure(tvd);
    expect(keep.has('http1')).toBe(true);
    expect(keep.has('n2')).toBe(true); // 祖先
    expect(keep.has('root')).toBe(true);
    expect(keep.has('n1')).toBe(false);
  });
});

describe('深链（规格 §7.3）', () => {
  test('build/parse 往返一致', () => {
    const h = buildTvdHash('trc 1', 'graph', 's/2');
    expect(h).toBe('#trace=trc%201&view=graph&sel=s%2F2');
    const st = parseTvdHash(h);
    expect(st).toEqual({ trace: 'trc 1', view: 'graph', sel: 's/2' });
  });

  test('parse 缺省与非法 view', () => {
    expect(parseTvdHash('')).toEqual({ trace: null, view: 'wf', sel: null });
    expect(parseTvdHash('#trace=t&view=bad').view).toBe('wf');
    expect(parseTvdHash('#trace=t&view=graph').view).toBe('graph');
  });
});

describe('TC-REG-090 空数据防御', () => {
  test('null trace → null；空 spanTree → rootId null', () => {
    expect(buildTvdTrace(null)).toBeNull();
    const tvd = buildTvdTrace({ traceId: 't', spanTree: [], waterfallSpans: [] });
    expect(tvd.rootId).toBeNull();
    expect(tvd.spans).toHaveLength(0);
  });
});

/* ── 0905 第二轮：RUN-003 首响 / 首 token 换算 / 消息分区 / 时序排序 ── */
import { parsePromptMessages } from '../tvdModel';

describe('0905 E2E 首响 RUN-003 口径', () => {
  test('优先取后端 e2eFirstMs，缺失则为 null（不回退 ttftMs/ttft）', () => {
    expect(buildTvdTrace({ ...baseTrace(), e2eFirstMs: 5100 }).e2eFirstMs).toBe(5100);
    expect(buildTvdTrace(baseTrace()).e2eFirstMs).toBeNull();
  });
});

describe('0905 span 级模型首 token（RUN-004 口径：llm.first_token_time 绝对 epoch 换算）', () => {
  test('ttft = first_token_time - (traceStartEpochMs + span 起点偏移)', () => {
    const t = baseTrace();
    t.traceStartEpochMs = 1_000_000;
    // n2 起点偏移 470ms → span 起点绝对 1_000_470；首 token 1_000_970 → ttft 500ms
    t.spanTree[0].children[1].attributes['llm.first_token_time'] = '1000970';
    const tvd = buildTvdTrace(t);
    const llm = tvd.byId.get('n2');
    expect(llm.ttft).toBe(500);
    expect(llm.stream).toBe(true);
  });

  test('无 traceStartEpochMs 时回退 gen_ai.response.time_to_first_chunk', () => {
    const t = baseTrace();
    t.spanTree[0].children[1].attributes['gen_ai.response.time_to_first_chunk'] = '800';
    expect(buildTvdTrace(t).byId.get('n2').ttft).toBe(800);
  });
});

describe('0905 IO 消息分区（SYSTEM/CONTEXT/当前输入）', () => {
  const prompt = [
    '[SYSTEM] 你是银行助手，遵守合规话术',
    '[USER] 查一下余额',
    '[ASSISTANT] 您的余额是 100 元',
    '[USER] 再转一笔3000',
  ].join('\n');

  test('解析 [ROLE] 前缀为 system/history/current 三区', () => {
    const m = parsePromptMessages(prompt);
    expect(m.system).toHaveLength(1);
    expect(m.system[0].role).toBe('SYSTEM');
    expect(m.system[0].text).toContain('银行助手');
    // 历史 = 非末条 user + assistant
    expect(m.history).toHaveLength(2);
    expect(m.history[0].text).toContain('查一下余额');
    expect(m.history[1].role).toBe('ASSISTANT');
    // 当前输入 = 最后一条 user
    expect(m.current).toHaveLength(1);
    expect(m.current[0].text).toContain('再转一笔3000');
  });

  test('纯文本（无 ROLE 前缀）返回 null 回退单卡', () => {
    expect(parsePromptMessages('我想转账')).toBeNull();
    expect(parsePromptMessages('')).toBeNull();
  });

  test('AI/MODEL 角色别名归一为 ASSISTANT；多行正文归属同一条消息', () => {
    const m = parsePromptMessages('[AI] line1\nline2\n[MODEL] next');
    expect(m.history[0].role).toBe('ASSISTANT');
    expect(m.history[0].text).toContain('line2');
    expect(m.history[1].text).toBe('next');
  });
});

describe('0905 执行时序排序与 ROOT 固定 GRAPH_RUN', () => {
  test('兄弟 span 按起点偏移升序重排（waterfall/graph/循环组共用）', () => {
    const t = baseTrace();
    // startMap 后写覆盖：n1 起点改为 600ms（晚于 n2 的 470ms）
    t.waterfallSpans.push({ spanId: 'n1', startOffsetMs: 600, durationMs: 380 });
    // spanTree 顺序 n1→n2，但 n2 起点 470 < n1 起点 600 → 时序应为 n2 在前
    const tvd = buildTvdTrace(t);
    const rootChildren = tvd.childrenOf.get('root');
    expect(rootChildren.map((c) => c.id)).toEqual(['n2', 'n1']);
  });

  test('ROOT 固定取 GRAPH_RUN（HTTP 根存在时不再充当 ROOT 概览）', () => {
    const t = baseTrace();
    // 在 HTTP 根之外再包一层 GRAPH_RUN 子树（真实数据：HTTP → … → GRAPH_RUN）
    const tvd = buildTvdTrace(t);
    expect(tvd.rootId).toBe('root'); // 本 fixture 的 root 即 GRAPH_RUN
    // 嵌套场景：GRAPH_RUN 位于 HTTP 根之下
    const nested = baseTrace();
    nested.spanTree = [{
      spanId: 'http-root', parentSpanId: null, spanKind: 'HTTP',
      operationName: 'POST /api/bank/chat', durationMs: 2000, attributes: {},
      children: nested.spanTree,
    }];
    nested.waterfallSpans = [
      { spanId: 'http-root', startOffsetMs: 0, durationMs: 2000 },
      ...nested.waterfallSpans.map((w) => ({ ...w, startOffsetMs: (w.startOffsetMs || 0) + 10 })),
    ];
    const tvd2 = buildTvdTrace(nested);
    expect(tvd2.rootId).toBe('root');
    expect(tvd2.byId.get('root').type).toBe('graph');
  });
});

/* ── 0906 P1：图定义解析与 09-A 业务步骤链 ── */
import { parseGraphDefinition, buildBusinessChain, executedNodeSequence, adjacentVisitHit } from '../tvdModel';

describe('0906 P1 graph.definition 解析', () => {
  test('合法 JSON → nodes/edges 结构化；条件边保留映射', () => {
    const def = parseGraphDefinition(JSON.stringify({
      graphId: 'TransferGraph',
      nodes: [{ id: 'a' }, { id: 'b' }],
      edges: [{ from: 'a', to: 'b' }, { from: 'b', cond: { CONTINUE: 'a', WAIT: 'b' } }],
    }));
    expect(def.nodes.map((n) => n.id)).toEqual(['a', 'b']);
    expect(def.edges[0]).toEqual({ from: 'a', to: 'b', cond: null });
    expect(def.edges[1].cond).toEqual({ CONTINUE: 'a', WAIT: 'b' });
  });

  test('非法/截断 JSON → null（降级执行链，不把半截图当拓扑）', () => {
    expect(parseGraphDefinition('{"nodes":[{"id":"a"}],"edges":')).toBeNull();
    expect(parseGraphDefinition('not json')).toBeNull();
    expect(parseGraphDefinition(null)).toBeNull();
    expect(parseGraphDefinition('{"nodes":[],"edges":[]}')).toBeNull(); // 空节点
  });

  test('executedNodeSequence 按 span 时序去重 nodeId（仅 GRAPH_NODE 计入）', () => {
    const t = baseTrace();
    t.spanTree[0].children[0].nodeId = 'a';
    // 同 nodeId 第二次执行（循环）→ 去重只保留一次
    t.spanTree[0].children.push({
      spanId: 'n1-again', parentSpanId: 'root', spanKind: 'GRAPH_NODE',
      operationName: 'agent.graph.node n1', nodeId: 'a', durationMs: 100,
      statusCode: 'OK', outcome: 'OK', attributes: {}, children: [],
    });
    const tvd = buildTvdTrace(t);
    expect(tvd.occ).toEqual(['a']);
    expect(tvd.visits).toEqual(['a', 'a']);
    expect(adjacentVisitHit('paramRouter', 'askAmount', [
      'extractParams', 'paramRouter', 'askAmount', 'paramRouter', 'executeTransfer',
    ])).toBe(true);
    expect(adjacentVisitHit('paramRouter', 'executeTransfer', [
      'extractParams', 'paramRouter', 'askAmount', 'paramRouter', 'executeTransfer',
    ])).toBe(true);
    expect(adjacentVisitHit('askReceiver', 'paramRouter', [
      'extractParams', 'paramRouter', 'askAmount', 'paramRouter', 'executeTransfer',
    ])).toBe(false);
  });
});

describe('0906 P0-6 09-A 业务步骤链', () => {
  test('HTTP/DB 折叠为父节点徽章；业务 kind 保留', () => {
    const t = baseTrace();
    const tvd = buildTvdTrace(t);
    const chain = buildBusinessChain(tvd);
    // root(graph) → n1(node) → n2(llm)；http1 折叠进 n2 徽章
    expect(chain.map((c) => c.span.type)).toEqual(['graph', 'node']);
    expect(chain.some((c) => c.span.type === 'llm')).toBe(false);
    expect(chain[1].folded).toEqual([{ kind: 'http', count: 1, ms: 100 }]);
  });
});

/* ── 0906 二轮：wrapAgentLayers / layoutDefinitionGraph / compact / IO 空态 ── */
import {
  layoutDefinitionGraph,
  shouldCompactTree,
  ioEmptyReason,
  routerLayerLabel,
  collectLayerEntries,
  isLayerEntrySpan,
  endJoinPath,
  endJoinPathAvoiding,
  serialStubPad,
  GRAPH_SAT_SIDE_GAP,
  buildReplaySteps,
  GRAPH_END_GAP,
  GRAPH_NODE_H,
  GRAPH_NODE_GAP_Y,
  GRAPH_MARGIN_Y,
  GRAPH_NODE_W,
  satelliteExtraBelow,
  pickSatelliteAttach,
  satelliteSideBox,
  parseRagIo,
  partitionSerialStub,
  serialStubBoxes,
  serialStubGroup,
  serialStubSize,
  stubGroupRoundTrip,
  atomicExtraBelow,
  orderAtomicSatellites,
  GRAPH_SAT_W,
  GRAPH_STUB_GAP_X,
  GRAPH_STUB_PAD_X,
  pairContextTurns,
  displayLlmTitle,
  l0ProcessingMs,
  displayDuration,
  isChatHttpHat,
  isTraceOverviewSpan,
  wallClockWindow,
  graphOverviewSpan,
  isCompositeRunPath,
  buildCompositeSlots,
  layoutCompositeRunPath,
  graphRunSpans,
} from '../tvdModel';
import { TVD_KIND } from '../tvdTokens';

const TRANSFER_DEF_JSON = JSON.stringify({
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
});

describe('0906 二轮 wrapAgentLayers', () => {
  test('UT-WRAP-01 LLM parent=HTTP 且 agent.layer=L0 → 虚拟父 L0-DomainRouter', () => {
    const nested = {
      traceId: 'chat-old',
      totalDurationMs: 3500,
      spanTree: [{
        spanId: 'http-root',
        parentSpanId: null,
        spanKind: 'HTTP',
        operationName: 'HTTP POST /api/bank/chat',
        durationMs: 3500,
        attributes: {},
        children: [
          {
            spanId: 'llm-l0',
            parentSpanId: 'http-root',
            spanKind: 'GEN_AI',
            operationName: 'L0:qwen3-30b-a3b',
            durationMs: 900,
            attributes: { 'agent.layer': 'L0', 'agent.name': 'DomainRouter', 'gen_ai.request.model': 'qwen3-30b-a3b' },
            children: [],
          },
          {
            spanId: 'llm-l1',
            parentSpanId: 'http-root',
            spanKind: 'GEN_AI',
            operationName: 'L1:qwen3-30b-a3b',
            durationMs: 2490,
            attributes: { 'agent.layer': 'L1-LLM1', 'agent.name': 'ContextRouter', 'gen_ai.request.model': 'qwen3-30b-a3b' },
            children: [],
          },
        ],
      }],
      waterfallSpans: [
        { spanId: 'http-root', startOffsetMs: 0, durationMs: 3500 },
        { spanId: 'llm-l0', startOffsetMs: 10, durationMs: 900 },
        { spanId: 'llm-l1', startOffsetMs: 956, durationMs: 2490 },
      ],
    };
    const tvd = buildTvdTrace(nested);
    const l0 = tvd.byId.get('llm-l0');
    const l1 = tvd.byId.get('llm-l1');
    expect(l0.parentId).not.toBe('http-root');
    expect(l1.parentId).not.toBe('http-root');
    expect(tvd.byId.get(l0.parentId).name).toBe('L0-DomainRouter');
    expect(tvd.byId.get(l0.parentId).type).toBe('agent');
    expect(tvd.byId.get(l1.parentId).name).toBe('L1-ContextRouter');
    expect(tvd.byId.get(l0.parentId).parentId).toBe('http-root');
  });

  test('UT-WRAP-03 layer=LLM 且 agent.name=模型名 不伪造 Agent', () => {
    const nested = {
      traceId: 'wealth-model-agent',
      totalDurationMs: 2000,
      spanTree: [{
        spanId: 'http-root',
        parentSpanId: null,
        spanKind: 'HTTP',
        operationName: 'HTTP POST /api/bank/chat',
        durationMs: 2000,
        attributes: {},
        children: [
          {
            spanId: 'l0',
            parentSpanId: 'http-root',
            spanKind: 'AGENT',
            operationName: 'L0-DomainRouter',
            durationMs: 10,
            attributes: { 'agent.layer': 'L0', 'agent.name': 'DomainRouter' },
            children: [],
          },
          {
            spanId: 'llm-orphan',
            parentSpanId: 'http-root',
            spanKind: 'GEN_AI',
            operationName: 'qwen3.5-35b-a3b-LLM:qwen3.5-35b-a3b',
            durationMs: 800,
            attributes: {
              'agent.layer': 'LLM',
              'agent.name': 'qwen3.5-35b-a3b',
              'gen_ai.request.model': 'qwen3.5-35b-a3b',
            },
            children: [],
          },
        ],
      }],
      waterfallSpans: [
        { spanId: 'http-root', startOffsetMs: 0, durationMs: 2000 },
        { spanId: 'l0', startOffsetMs: 8, durationMs: 10 },
        { spanId: 'llm-orphan', startOffsetMs: 40, durationMs: 800 },
      ],
    };
    const tvd = buildTvdTrace(nested);
    const llm = tvd.byId.get('llm-orphan');
    expect(llm.parentId).toBe('http-root');
    expect(llm.type).toBe('llm');
    const fake = [...tvd.byId.values()].filter((s) => /LLM-qwen/i.test(s.name));
    expect(fake).toHaveLength(0);
  });

  test('UT-WRAP-02 已有 sibling agent.router L0 时把 LLM 挂到它下面', () => {
    const nested = {
      traceId: 'xfer-old',
      totalDurationMs: 2000,
      spanTree: [{
        spanId: 'http-root',
        parentSpanId: null,
        spanKind: 'HTTP',
        operationName: 'HTTP POST /api/bank/chat',
        durationMs: 2000,
        attributes: {},
        children: [
          {
            spanId: 'router-l0',
            parentSpanId: 'http-root',
            spanKind: 'AGENT',
            operationName: 'agent.router L0',
            durationMs: 0,
            attributes: { 'agent.layer': 'L0', 'agent.name': 'DomainRouter', 'routing.mode': 'deterministic' },
            children: [],
          },
          {
            spanId: 'llm-l0',
            parentSpanId: 'http-root',
            spanKind: 'GEN_AI',
            operationName: 'L0:qwen3-30b-a3b',
            durationMs: 800,
            attributes: { 'agent.layer': 'L0', 'agent.name': 'DomainRouter' },
            children: [],
          },
        ],
      }],
      waterfallSpans: [
        { spanId: 'http-root', startOffsetMs: 0, durationMs: 2000 },
        { spanId: 'router-l0', startOffsetMs: 5, durationMs: 0 },
        { spanId: 'llm-l0', startOffsetMs: 10, durationMs: 800 },
      ],
    };
    const tvd = buildTvdTrace(nested);
    expect(tvd.byId.get('llm-l0').parentId).toBe('router-l0');
    const virtParents = tvd.spans.filter((s) => String(s.id).startsWith('virt:'));
    expect(virtParents).toHaveLength(0);
  });

  test('UT-WRAP-03 LLM parent 已是图节点则不 wrap', () => {
    const tvd = buildTvdTrace(baseTrace());
    expect(tvd.byId.get('n2').parentId).toBe('root');
    expect(tvd.byId.get('n2').type).toBe('llm');
  });

  test('routerLayerLabel 把 L1-LLM1 归一为 L1', () => {
    expect(routerLayerLabel('L0')).toBe('L0');
    expect(routerLayerLabel('L1-LLM1')).toBe('L1');
    expect(routerLayerLabel('L1-LLM2')).toBe('L1');
  });

  test('UT-WRAP-04 L1-LLM2 虚拟父为 L1-SubGraphRouter', () => {
    const nested = {
      traceId: 'chat-l2',
      totalDurationMs: 2000,
      spanTree: [{
        spanId: 'http-root',
        parentSpanId: null,
        spanKind: 'HTTP',
        operationName: 'HTTP POST /api/bank/chat',
        durationMs: 2000,
        attributes: {},
        children: [{
          spanId: 'llm-l1b',
          parentSpanId: 'http-root',
          spanKind: 'GEN_AI',
          operationName: 'L1:qwen3-30b-a3b',
          durationMs: 900,
          attributes: { 'agent.layer': 'L1-LLM2', 'agent.name': 'SubGraphRouter', 'gen_ai.request.model': 'qwen3-30b-a3b' },
          children: [],
        }],
      }],
      waterfallSpans: [
        { spanId: 'http-root', startOffsetMs: 0, durationMs: 2000 },
        { spanId: 'llm-l1b', startOffsetMs: 10, durationMs: 900 },
      ],
    };
    const tvd = buildTvdTrace(nested);
    expect(tvd.byId.get(tvd.byId.get('llm-l1b').parentId).name).toBe('L1-SubGraphRouter');
  });
});

describe('0906 二轮 layoutDefinitionGraph', () => {
  const laid = () => layoutDefinitionGraph(parseGraphDefinition(TRANSFER_DEF_JSON));

  test('UT-LAY-01 extractParams 与 paramRouter 同 y（水平对齐）', () => {
    const { nodes, edges } = laid();
    const extract = nodes.find((n) => n.id === 'extractParams');
    const router = nodes.find((n) => n.id === 'paramRouter');
    expect(extract.y).toBe(router.y);
    const hop = edges.find((e) => e.from === 'extractParams' && e.to === 'paramRouter');
    expect(hop.horizontal).toBe(true);
    expect(hop.d).toMatch(/M [\d.]+,([\d.]+) L [\d.]+,\1/);
  });

  test('UT-LAY-02 paramRouter 四路扇出 path 互不重合', () => {
    const { edges } = laid();
    const fan = edges.filter((e) => e.from === 'paramRouter');
    expect(fan).toHaveLength(4);
    const paths = fan.map((e) => e.d);
    expect(new Set(paths).size).toBe(4);
    fan.forEach((e) => {
      expect(e.d).toMatch(/ L /);
      expect(e.d).not.toMatch(/ C /);
    });
  });

  test('UT-LAY-03 仅 paramRouter 为菱形；askReceiver/askAmount 矩形', () => {
    const { nodes } = laid();
    const routers = nodes.filter((n) => n.isRouter).map((n) => n.id);
    expect(routers).toEqual(['paramRouter']);
    expect(nodes.find((n) => n.id === 'askReceiver').isRouter).toBe(false);
    expect(nodes.find((n) => n.id === 'askAmount').isRouter).toBe(false);
    expect(nodes.find((n) => n.id === 'executeTransfer').isRouter).toBe(false);
  });
});

describe('0906 二轮 shouldCompactTree / ioEmptyReason / projectIo 脱敏', () => {
  test('UT-CMP-01 未溢出不紧凑；行数×38 超出视口才紧凑', () => {
    expect(shouldCompactTree(5, 400)).toBe(false);
    expect(shouldCompactTree(20, 200)).toBe(true);
    expect(shouldCompactTree(0, 200)).toBe(false);
  });

  test('UT-IOE-01 图节点空态不含治理开关；LLM 空态谈采集', () => {
    const nodeMsg = ioEmptyReason({ type: 'node' }, 'in');
    const llmMsg = ioEmptyReason({ type: 'llm' }, 'in');
    expect(nodeMsg).not.toMatch(/治理开关/);
    expect(nodeMsg).toMatch(/图节点/);
    expect(llmMsg).not.toMatch(/治理开关关闭/);
    expect(llmMsg).toMatch(/prompt|采集/);
  });

  test('LLM 空输出且 empty_response 说明是模型空正文，不是采集漏了', () => {
    expect(ioEmptyReason({ type: 'llm', attributes: { 'error.type': 'empty_response' } }, 'out'))
      .toMatch(/empty_response/);
    expect(ioEmptyReason({ type: 'llm', attributes: { 'error.type': 'empty_response' } }, 'out'))
      .not.toMatch(/采集未包含/);
  });

  test('RAG 空态说明旧 trace 或治理开关', () => {
    expect(ioEmptyReason({ type: 'retrieval' }, 'in')).toMatch(/RAG/);
  });

  test('L2 信封空态指向子图节点', () => {
    expect(ioEmptyReason({ type: 'agent', name: 'L2-BILL_ACCOUNT_QUERY' }, 'in'))
      .toMatch(/L2 层信封/);
  });

  test('L1-OrchDecomposer 是层入口，出现在复合路径', () => {
    expect(isLayerEntrySpan({ type: 'agent', name: 'L1-OrchDecomposer' })).toBe(true);
    const tvd = buildTvdTrace({
      traceId: 'orch-decomp',
      intent: 'ORCHESTRATION',
      totalDurationMs: 2000,
      spanTree: [{
        spanId: 'http-root',
        spanKind: 'HTTP',
        operationName: 'HTTP POST /api/bank/chat',
        durationMs: 2000,
        attributes: {},
        children: [
          {
            spanId: 'l0', spanKind: 'AGENT', operationName: 'L0-DomainRouter', durationMs: 8,
            attributes: { 'agent.layer': 'L0', 'agent.name': 'DomainRouter' }, children: [],
          },
          {
            spanId: 'decomp', spanKind: 'AGENT', operationName: 'L1-OrchDecomposer', durationMs: 400,
            attributes: { 'agent.layer': 'L1', 'agent.name': 'OrchDecomposer' },
            children: [{
              spanId: 'decomp-llm', parentSpanId: 'decomp', spanKind: 'GEN_AI',
              operationName: 'OrchDecomposer-LLM:qwen3', durationMs: 390,
              attributes: { 'agent.layer': 'L1', 'agent.name': 'OrchDecomposer' }, children: [],
            }],
          },
          {
            spanId: 'g-orch', spanKind: 'GRAPH_RUN',
            operationName: 'agent.graph.run orchestration', graphId: 'orchestration',
            durationMs: 1500, attributes: { 'graph.id': 'orchestration' }, children: [],
          },
        ],
      }],
      waterfallSpans: [
        { spanId: 'http-root', startOffsetMs: 0, durationMs: 2000 },
        { spanId: 'l0', startOffsetMs: 1, durationMs: 8 },
        { spanId: 'decomp', startOffsetMs: 10, durationMs: 400 },
        { spanId: 'decomp-llm', startOffsetMs: 12, durationMs: 390 },
        { spanId: 'g-orch', startOffsetMs: 420, durationMs: 1500 },
      ],
    });
    expect(collectLayerEntries(tvd).map((s) => s.name)).toEqual(['L0-DomainRouter', 'L1-OrchDecomposer']);
    expect(buildCompositeSlots(tvd).map((s) => s.kind)).toEqual(['layer', 'layer', 'graph']);
  });

  test('UT-IOE-02 默认不脱敏；redactUserData 才掩码', () => {
    const raw = '帮我给 13800138000 转账';
    expect(projectIo(raw).text).toContain('13800138000');
    expect(projectIo(raw, { redactUserData: true }).text).toMatch(/138\*{4}8000/);
  });

  test('graph.node.input 作为图节点 IO 回退', () => {
    const t = baseTrace();
    t.spanTree[0].children[0].attributes['graph.node.input'] = '{"receiver":"张三","amount":"100"}';
    t.spanTree[0].children[0].attributes['graph.node.output'] = '{"outcome":"OK"}';
    const tvd = buildTvdTrace(t);
    expect(tvd.byId.get('n1').io.in.text).toContain('张三');
    expect(tvd.byId.get('n1').io.out.text).toContain('OK');
  });
});

/* ── 0906 四轮：flatten / slow ≥2s / IO 去重 / 主路径 / token（合并为一份） ── */

function keepOpenTransferTree() {
  return {
    traceId: '266a2e84-fixture',
    totalDurationMs: 7840,
    spanTree: [{
      spanId: 'http-root',
      parentSpanId: null,
      spanKind: 'HTTP',
      operationName: 'HTTP POST /api/bank/chat',
      durationMs: 7840,
      attributes: {},
      children: [{
        spanId: 'l0',
        parentSpanId: 'http-root',
        spanKind: 'AGENT',
        operationName: 'L0-DomainRouter',
        durationMs: 5480,
        attributes: { 'agent.layer': 'L0', 'agent.name': 'DomainRouter' },
        children: [
          {
            spanId: 'l1',
            parentSpanId: 'l0',
            spanKind: 'AGENT',
            operationName: 'L1-SubGraphRouter',
            durationMs: 3370,
            attributes: { 'agent.layer': 'L1-LLM2', 'agent.name': 'SubGraphRouter' },
            children: [{
              spanId: 'l1-llm',
              parentSpanId: 'l1',
              spanKind: 'GEN_AI',
              operationName: 'SubGraphRouter-LLM:qwen3-30b-a3b',
              durationMs: 3290,
              attributes: { 'agent.layer': 'L1-LLM2', 'agent.name': 'SubGraphRouter', 'ai.token.input': '1400', 'ai.token.output': '50' },
              children: [],
            }],
          },
          {
            spanId: 'g1',
            parentSpanId: 'l0',
            spanKind: 'GRAPH_RUN',
            operationName: 'agent.graph.run TransferGraph',
            durationMs: 1410,
            attributes: {},
            children: [{
              spanId: 'n-ex',
              parentSpanId: 'g1',
              spanKind: 'GRAPH_NODE',
              operationName: 'agent.graph.node extractParams',
              nodeId: 'extractParams',
              durationMs: 1270,
              attributes: {},
              children: [{
                spanId: 'ex-llm',
                parentSpanId: 'n-ex',
                spanKind: 'GEN_AI',
                operationName: 'extractParams-LLM:qwen3-30b-a3b',
                durationMs: 1230,
                attributes: { 'agent.layer': 'L2', 'agent.name': 'extractParams', 'ai.token.input': '214', 'ai.token.output': '25' },
                children: [],
              }],
            }],
          },
        ],
      }],
    }],
    waterfallSpans: [
      { spanId: 'http-root', startOffsetMs: 0, durationMs: 7840 },
      { spanId: 'l0', startOffsetMs: 0, durationMs: 5480 },
      { spanId: 'l1', startOffsetMs: 10, durationMs: 3370 },
      { spanId: 'l1-llm', startOffsetMs: 20, durationMs: 3290 },
      { spanId: 'g1', startOffsetMs: 3400, durationMs: 1410 },
      { spanId: 'n-ex', startOffsetMs: 3410, durationMs: 1270 },
      { spanId: 'ex-llm', startOffsetMs: 3420, durationMs: 1230 },
    ],
  };
}

describe('0906 四轮 flattenLayerSiblings', () => {
  test('UT-FLAT-01 L1 与 Graph 与 L0 同 parent；L0 下不含 Graph/L1', () => {
    const tvd = buildTvdTrace(keepOpenTransferTree());
    const l0 = tvd.byId.get('l0');
    const l1 = tvd.byId.get('l1');
    const g1 = tvd.byId.get('g1');
    expect(l1.parentId).toBe(l0.parentId);
    expect(g1.parentId).toBe(l0.parentId);
    expect(l0.children.map((c) => c.id)).not.toContain('l1');
    expect(l0.children.map((c) => c.id)).not.toContain('g1');
    expect(l1.children.map((c) => c.id)).toEqual(['l1-llm']);
    expect(g1.children.map((c) => c.type)).toEqual(['node']);
    expect(typeof flattenLayerSiblings).toBe('function');
  });

  test('UT-FLAT-02 CHAT：L1-ChatService 与 L0 同 parent', () => {
    const tvd = buildTvdTrace({
      traceId: 'chat-flat',
      totalDurationMs: 3150,
      spanTree: [{
        spanId: 'http-root',
        parentSpanId: null,
        spanKind: 'HTTP',
        operationName: 'HTTP POST /api/bank/chat',
        durationMs: 3150,
        attributes: {},
        children: [{
          spanId: 'l0',
          parentSpanId: 'http-root',
          spanKind: 'AGENT',
          operationName: 'L0-DomainRouter',
          durationMs: 3150,
          attributes: { 'agent.layer': 'L0', 'agent.name': 'DomainRouter' },
          children: [
            {
              spanId: 'l0-llm',
              parentSpanId: 'l0',
              spanKind: 'GEN_AI',
              operationName: 'DomainRouter-LLM:qwen',
              durationMs: 1600,
              attributes: { 'agent.layer': 'L0', 'agent.name': 'DomainRouter' },
              children: [],
            },
            {
              spanId: 'l1',
              parentSpanId: 'l0',
              spanKind: 'AGENT',
              operationName: 'L1-ChatService',
              durationMs: 1470,
              attributes: { 'agent.layer': 'L1', 'agent.name': 'ChatService' },
              children: [{
                spanId: 'l1-llm',
                parentSpanId: 'l1',
                spanKind: 'GEN_AI',
                operationName: 'ChatService-LLM:qwen',
                durationMs: 1470,
                attributes: { 'agent.layer': 'L1', 'agent.name': 'ChatService' },
                children: [],
              }],
            },
          ],
        }],
      }],
      waterfallSpans: [
        { spanId: 'http-root', startOffsetMs: 0, durationMs: 3150 },
        { spanId: 'l0', startOffsetMs: 0, durationMs: 3150 },
        { spanId: 'l0-llm', startOffsetMs: 26, durationMs: 1600 },
        { spanId: 'l1', startOffsetMs: 1630, durationMs: 1470 },
        { spanId: 'l1-llm', startOffsetMs: 1630, durationMs: 1470 },
      ],
    });
    expect(tvd.byId.get('l1').parentId).toBe(tvd.byId.get('l0').parentId);
    expect(tvd.byId.get('l0').children.map((c) => c.id)).toEqual(['l0-llm']);
    expect(tvd.byId.get('l1').children.map((c) => c.id)).toEqual(['l1-llm']);
  });
});

describe('0906 四轮 slow ≥2s', () => {
  test('UT-SLOW-01 默认无徽标；≥2s 才标；1.6s 不标', () => {
    expect(SLOW_MS).toBe(2000);
    const tvd = buildTvdTrace({
      traceId: 'slow',
      totalDurationMs: 4000,
      spanTree: [{
        spanId: 'a',
        spanKind: 'AGENT',
        operationName: 'L0-DomainRouter',
        durationMs: 4000,
        attributes: {},
        children: [
          { spanId: 'fast', parentSpanId: 'a', spanKind: 'GEN_AI', operationName: 'ChatService-LLM:qwen', durationMs: 1600, attributes: {}, children: [] },
          { spanId: 'slow', parentSpanId: 'a', spanKind: 'GEN_AI', operationName: 'DomainRouter-LLM:qwen', durationMs: 2100, attributes: {}, children: [] },
        ],
      }],
      waterfallSpans: [
        { spanId: 'a', startOffsetMs: 0, durationMs: 4000 },
        { spanId: 'fast', startOffsetMs: 0, durationMs: 1600 },
        { spanId: 'slow', startOffsetMs: 1600, durationMs: 2100 },
      ],
    });
    const off = computeSlowMarks(tvd, false);
    expect(off.rankOf.size).toBe(0);
    expect(off.aggCount.size).toBe(0);
    const on = computeSlowMarks(tvd, true);
    expect(on.rankOf.has('slow')).toBe(true);
    expect(on.rankOf.has('fast')).toBe(false);
    expect(on.rankOf.has('a')).toBe(true);
    expect(on.aggCount.get('a')).toBe(1);
  });
});

describe('0906 四轮 parsePromptMessages 空区与去重', () => {
  test('空 SYSTEM / 空白消息不进分区；重复 USER 不进 CONTEXT', () => {
    const m = parsePromptMessages([
      '[SYSTEM]   ',
      '[USER] 今天天气不错',
      '[USER] 今天天气不错',
    ].join('\n'));
    expect(m.system).toHaveLength(0);
    expect(m.current).toHaveLength(1);
    expect(m.current[0].text).toContain('今天天气不错');
    expect(m.history.filter((x) => x.role === 'USER')).toHaveLength(0);
  });

  test('ReactAgent instruction 当作 SYSTEM，当前输入是用户原话', () => {
    const m = parsePromptMessages([
      '[USER] 先查询余额，然后再买1万的汇添富理财产品。',
      '[USER] 你是多意图编排规划专家。根据用户输入，生成执行计划。',
    ].join('\n'));
    expect(m.system[0].text).toContain('多意图编排规划专家');
    expect(m.current[0].text).toContain('先查询余额');
    expect(m.history).toHaveLength(0);
  });

  test('同一条 USER 粘了对话历史时，当前输入只留原问', () => {
    const m = parsePromptMessages([
      '[USER] 先查询余额，然后再买1万的汇添富理财产品。【对话历史】USER: 你好',
      '[USER] 你是多意图编排规划专家。根据用户输入，生成执行计划。',
    ].join('\n'));
    expect(m.system[0].text).toContain('多意图编排规划专家');
    expect(m.current[0].text).toBe('先查询余额，然后再买1万的汇添富理财产品。');
    expect(m.history.some((x) => x.text.includes('【对话历史】'))).toBe(true);
  });
});

describe('0906 四轮 09-A 主路径不含 LLM', () => {
  test('水平 chain 仅 agent/graph/node；LLM 通过 children 附属', () => {
    const tvd = buildTvdTrace(keepOpenTransferTree());
    expect(MAIN_PATH_KINDS).toEqual(['graph', 'node', 'agent']);
    const chain = buildMainPathChain(tvd);
    expect(chain.every((it) => MAIN_PATH_KINDS.includes(it.span.type))).toBe(true);
    expect(chain.some((it) => it.span.type === 'llm')).toBe(false);
    const graphItem = chain.find((it) => it.span.type === 'graph');
    expect(graphItem).toBeTruthy();
    const nodeItem = chain.find((it) => it.span.type === 'node');
    expect(llmSatellitesOf(nodeItem.span).map((s) => s.id)).toEqual(['ex-llm']);
  });
});

describe('0906 五轮 layoutDefinitionGraph 单 END / 共用 midX / 前置 L0L1', () => {
  const laid = () => layoutDefinitionGraph(parseGraphDefinition(TRANSFER_DEF_JSON));

  test('UT-LAY-04 同一 from 前向扇出 midX 相同', () => {
    const { edges } = laid();
    const fan = edges.filter((e) => e.from === 'paramRouter' && !e.backedge);
    expect(fan).toHaveLength(4);
    const midXs = fan.map((e) => {
      const m = String(e.d).match(/M\s+[\d.]+,[\d.]+\s+L\s+([\d.]+),/);
      expect(m).toBeTruthy();
      return m[1];
    });
    expect(new Set(midXs).size).toBe(1);
  });

  test('UT-LAY-05 返回单一 end 锚点', () => {
    const { end, nodes } = laid();
    expect(end).toBeTruthy();
    expect(end.x).toBeGreaterThan(Math.max(...nodes.map((n) => n.x + n.w)) - 1);
    expect(nodes.filter((n) => n.id === '__end__' || n.role === 'end')).toHaveLength(0);
  });

  test('UT-TOPO-03 层入口在 extractParams 左侧', () => {
    const tvd = buildTvdTrace(keepOpenTransferTree());
    const entries = collectLayerEntries(tvd);
    expect(entries.map((s) => s.name)).toEqual(['L0-DomainRouter', 'L1-SubGraphRouter']);
    const { nodes } = layoutDefinitionGraph(parseGraphDefinition(TRANSFER_DEF_JSON), {
      layerEntries: entries.map((s) => ({ id: `__layer:${s.id}`, label: s.name })),
    });
    const l0 = nodes.find((n) => n.id === '__layer:l0');
    const l1 = nodes.find((n) => n.id === '__layer:l1');
    const extract = nodes.find((n) => n.id === 'extractParams');
    expect(l0.x).toBeLessThan(l1.x);
    expect(l1.x).toBeLessThan(extract.x);
  });
});

describe('0906 六轮 END 横箭 / 续跑入口 / 回放含 LLM', () => {
  test('UT-END-01 跨行入边末段水平', () => {
    const d = endJoinPath(300, 80, 500, 200);
    expect(d).toMatch(/L 494,200$/);
    expect(d).not.toMatch(/L 500,\d+$/);
    const same = endJoinPath(300, 120, 500, 120);
    expect(same).toBe('M 300,120 L 494,120');
    expect(GRAPH_END_GAP).toBe(40);
  });

  test('UT-LAY-06 续跑 occ 从 paramRouter 起：L1 仍对接 extractParams，另有 skip 到 occ[0]', () => {
    const { edges } = layoutDefinitionGraph(parseGraphDefinition(TRANSFER_DEF_JSON), {
      layerEntries: [{ id: '__layer:l1', label: 'L1-ContextRouter' }],
      executedNodeIds: ['paramRouter', 'askReceiver'],
    });
    const dock = edges.find((e) => e.from === '__layer:l1' && e.to === 'extractParams');
    expect(dock).toBeTruthy();
    expect(dock.skip).toBe(false);
    const skip = edges.find((e) => e.from === '__layer:l1' && e.to === 'paramRouter');
    expect(skip).toBeTruthy();
    expect(skip.skip).toBe(true);
    expect(skip.d).not.toBe(dock.d);
  });

  test('UT-LAY-07 续跑 occ 从 askReceiver 起：skip 边不与 extractParams→paramRouter 共线', () => {
    const { edges } = layoutDefinitionGraph(parseGraphDefinition(TRANSFER_DEF_JSON), {
      layerEntries: [{ id: '__layer:l1', label: 'L1-ContextRouter' }],
      executedNodeIds: ['askReceiver', 'paramRouter', 'executeTransfer'],
    });
    const skip = edges.find((e) => e.from === '__layer:l1' && e.to === 'askReceiver');
    const dock = edges.find((e) => e.from === '__layer:l1' && e.to === 'extractParams');
    const seq = edges.filter((e) => e.from === 'extractParams' && e.to === 'paramRouter');
    expect(dock).toBeTruthy();
    expect(dock.skip).toBe(false);
    expect(skip).toBeTruthy();
    expect(skip.skip).toBe(true);
    expect(seq).toHaveLength(1);
    expect(skip.d).not.toBe(seq[0].d);
    const backs = edges.filter((e) => e.backedge && e.to === 'paramRouter');
    expect(backs.length).toBeGreaterThan(0);
    backs.forEach((be) => {
      expect(be.d).not.toBe(seq[0].d);
      expect(be.d.includes(seq[0].d.replace(/^M /, 'L '))).toBe(false);
    });
    expect(edges.some((e) => e.from === '__layer:l1' && e.to === 'paramRouter')).toBe(false);
  });

  test('UT-LAY-08 cluster 包住定义节点、不含层入口', () => {
    const { nodes, cluster } = layoutDefinitionGraph(parseGraphDefinition(TRANSFER_DEF_JSON), {
      layerEntries: [
        { id: '__layer:l0', label: 'L0-DomainRouter' },
        { id: '__layer:l1', label: 'L1-ContextRouter' },
      ],
      graphLabel: 'TransferGraph',
    });
    expect(cluster).toBeTruthy();
    expect(cluster.label).toBe('TransferGraph');
    const graphNodes = nodes.filter((n) => !n.isLayerEntry);
    const layerNodes = nodes.filter((n) => n.isLayerEntry);
    expect(graphNodes.length).toBeGreaterThan(0);
    graphNodes.forEach((n) => {
      expect(n.x).toBeGreaterThanOrEqual(cluster.x);
      expect(n.x + n.w).toBeLessThanOrEqual(cluster.x + cluster.w);
      expect(n.y).toBeGreaterThanOrEqual(cluster.y);
      expect(n.y + n.h).toBeLessThanOrEqual(cluster.y + cluster.h);
    });
    layerNodes.forEach((n) => {
      expect(n.x + n.w).toBeLessThanOrEqual(cluster.x + 1);
    });
  });

  test('UT-LAY-09 CONTINUE 回边落到菱形顶角而非右顶点', () => {
    const { nodes, edges } = layoutDefinitionGraph(parseGraphDefinition(TRANSFER_DEF_JSON), {
      layerEntries: [{ id: '__layer:l1', label: 'L1-ContextRouter' }],
    });
    const router = nodes.find((n) => n.id === 'paramRouter');
    const ask = nodes.find((n) => n.id === 'askReceiver');
    const be = edges.find((e) => e.from === 'askReceiver' && e.to === 'paramRouter' && e.backedge);
    expect(router).toBeTruthy();
    expect(be).toBeTruthy();
    const pts = [...String(be.d).matchAll(/(-?[\d.]+),(-?[\d.]+)/g)].map((m) => [Number(m[1]), Number(m[2])]);
    expect(pts[0][0]).toBeCloseTo(ask.x + ask.w / 2, 5);
    expect(pts[0][1]).toBeCloseTo(ask.y, 5);
    const tail = String(be.d).match(/L\s+([\d.]+),([\d.]+)\s*$/);
    expect(tail).toBeTruthy();
    expect(Number(tail[1])).toBeCloseTo(router.x + router.w / 2, 5);
    expect(Number(tail[2])).toBeCloseTo(router.y - 4, 5);
    expect(Number(tail[1])).not.toBeCloseTo(router.x + router.w, 0);
    expect(pts[pts.length - 2][1]).toBeLessThan(Number(tail[2]));
    const amt = nodes.find((n) => n.id === 'askAmount');
    const beAmt = edges.find((e) => e.from === 'askAmount' && e.to === 'paramRouter' && e.backedge);
    expect(beAmt).toBeTruthy();
    const amtPts = [...String(beAmt.d).matchAll(/(-?[\d.]+),(-?[\d.]+)/g)].map((m) => [Number(m[1]), Number(m[2])]);
    expect(amtPts).toHaveLength(4);
    expect(amtPts[0][0]).toBeCloseTo(amt.x + amt.w / 2, 5);
    expect(amtPts[0][1]).toBeCloseTo(amt.y, 5);
    expect(amtPts[amtPts.length - 1][0]).toBeCloseTo(router.x + router.w / 2, 5);
    expect(amtPts[amtPts.length - 1][1]).toBeCloseTo(router.y - 4, 5);
    expect(amtPts[amtPts.length - 2][1]).toBeLessThan(amtPts[amtPts.length - 1][1]);
    expect(amtPts[1][1]).toBeGreaterThan(ask.y + ask.h);
    expect(amtPts[1][1]).toBeLessThan(amt.y);
  });

  test('UT-REPLAY-01 buildReplaySteps 含 llm 往返', () => {
    const items = [
      { executed: true, llmBranches: [{ id: 'llm-a' }] },
      { executed: false, llmBranches: [{ id: 'llm-skip' }] },
      { executed: true, llmBranches: [] },
    ];
    const edges = [{ from: 0, to: 2 }];
    const steps = buildReplaySteps(items, edges);
    expect(steps.map((s) => s.type)).toEqual(['node', 'llm', 'edge', 'node']);
    expect(steps.find((s) => s.type === 'llm')).toEqual({ type: 'llm', idx: 0, llmIdx: 0 });
  });

  test('UT-REPLAY-02 续跑回放走 occ 相邻边含 CONTINUE 回边', () => {
    const items = [
      { idx: 0, executed: true, isLayerEntry: true, llmBranches: [], defNode: { id: '__layer:l0' } },
      { idx: 1, executed: true, isLayerEntry: true, llmBranches: [], defNode: { id: '__layer:l1' } },
      { idx: 2, executed: false, llmBranches: [], defNode: { id: 'extractParams' } },
      { idx: 3, executed: true, llmBranches: [], defNode: { id: 'paramRouter' } },
      { idx: 4, executed: true, llmBranches: [], defNode: { id: 'askReceiver' } },
      { idx: 5, executed: true, llmBranches: [], defNode: { id: 'executeTransfer' } },
    ];
    const edges = [
      { from: 0, to: 1 },
      { from: 1, to: 4, skip: true },
      { from: 2, to: 3 },
      { from: 3, to: 4 },
      { from: 4, to: 3, backedge: true },
      { from: 3, to: 5 },
    ];
    const steps = buildReplaySteps(items, edges, ['askReceiver', 'paramRouter', 'executeTransfer']);
    expect(steps.filter((s) => s.type === 'edge').map((s) => s.idx)).toEqual([0, 1, 4, 5]);
    expect(steps.filter((s) => s.type === 'node').map((s) => s.idx)).toEqual([0, 1, 4, 3, 5]);
  });
});

describe('0906 五轮 parsePromptMessages 保留非空 SYSTEM', () => {
  test('UT-IO-03 CRLF 非空 SYSTEM 进入 system 区', () => {
    const m = parsePromptMessages('[SYSTEM] 你是银行助手，遵守 L0 规则\r\n[USER] 今天天气不错');
    expect(m.system).toHaveLength(1);
    expect(m.system[0].text).toContain('银行助手');
    expect(m.system[0].text).toContain('L0 规则');
    expect(m.current[0].text).toContain('今天天气不错');
  });
});

describe('0906 八轮 LLM 展示名 / CONTEXT 轮次', () => {
  test('UT-LLM-03 displayLlmTitle 去掉调用方-LLM: 前缀', () => {
    expect(displayLlmTitle('ContextRouter-LLM:qwen3')).toBe('qwen3');
    expect(displayLlmTitle('extractParams-LLM:qwen3-30b-a3b')).toBe('qwen3-30b-a3b');
    expect(displayLlmTitle('ContextRouter-LLM:qwen3', { 'gen_ai.request.model': 'qwen3-30b-a3b' })).toBe('qwen3-30b-a3b');
  });

  test('UT-CTX-01 pairContextTurns：USER+ASSISTANT 合成第 N 轮', () => {
    const m = parsePromptMessages([
      '[SYSTEM] 你是银行助手',
      '[USER] 转人工',
      '[ASSISTANT] 您需要转接人工客服吗？',
      '[USER] 查看转账记录',
      '[ASSISTANT] 请问您要转给谁？',
      '[USER] 李白',
    ].join('\n'));
    const turns = pairContextTurns(m.history);
    expect(turns).toHaveLength(2);
    expect(turns[0]).toMatchObject({ n: 1, q: { text: '转人工' }, a: { text: '您需要转接人工客服吗？' } });
    expect(turns[1].q.text).toBe('查看转账记录');
    expect(turns[1].a.text).toBe('请问您要转给谁？');
    expect(m.current[0].text).toBe('李白');
  });
});

describe('0907 L0 真实耗时 / HTTP 帽 / 扇出肩线', () => {
  test('l0ProcessingMs 把 keep-open L0 裁到下一层入口', () => {
    const tvd = buildTvdTrace(keepOpenTransferTree());
    const l0 = tvd.byId.get('l0');
    expect(l0.d).toBe(5480);
    expect(l0ProcessingMs(l0, tvd)).toBe(10);
    expect(displayDuration(l0, tvd)).toBe(10);
  });

  test('仅业务步骤保留 POST /api/bank/chat', () => {
    const tvd = buildTvdTrace(keepOpenTransferTree());
    const http = tvd.byId.get('http-root');
    expect(isChatHttpHat(http)).toBe(true);
    const hidden = computeKindHidden(tvd, new Set(Object.keys(TVD_KIND)), true);
    expect(hidden.has('http-root')).toBe(false);
  });

  test('UT-LAY-10 扇出末段水平肩线 >= 28px', () => {
    const { edges } = layoutDefinitionGraph(parseGraphDefinition(TRANSFER_DEF_JSON));
    const fan = edges.filter((e) => e.from === 'paramRouter' && !e.backedge);
    expect(fan).toHaveLength(4);
    fan.forEach((e) => {
      const pts = [...String(e.d).matchAll(/(-?[\d.]+),(-?[\d.]+)/g)].map((m) => [Number(m[1]), Number(m[2])]);
      expect(pts.length).toBeGreaterThanOrEqual(3);
      const [x1, y1] = pts[pts.length - 2];
      const [x2, y2] = pts[pts.length - 1];
      expect(y1).toBeCloseTo(y2, 5);
      expect(x2 - x1).toBeGreaterThanOrEqual(28);
    });
  });

  test('UT-LAY-11 skip 与 CONTINUE 回边包在 cluster 内', () => {
    const { edges, cluster } = layoutDefinitionGraph(parseGraphDefinition(TRANSFER_DEF_JSON), {
      layerEntries: [{ id: '__layer:l1', label: 'L1-ContextRouter' }],
      executedNodeIds: ['askReceiver', 'paramRouter'],
    });
    expect(cluster).toBeTruthy();
    const skip = edges.find((e) => e.skip && e.to === 'askReceiver');
    const back = edges.find((e) => e.from === 'askReceiver' && e.to === 'paramRouter' && e.backedge);
    const skipPts = [...String(skip.d).matchAll(/(-?[\d.]+),(-?[\d.]+)/g)].map((m) => [Number(m[1]), Number(m[2])]);
    const backPts = [...String(back.d).matchAll(/(-?[\d.]+),(-?[\d.]+)/g)].map((m) => [Number(m[1]), Number(m[2])]);
    const inside = (pts) => pts.filter(([x]) => x >= cluster.x && x <= cluster.x + cluster.w).forEach(([, y]) => {
      expect(y).toBeGreaterThanOrEqual(cluster.y);
      expect(y).toBeLessThanOrEqual(cluster.y + cluster.h);
    });
    inside(skipPts);
    inside(backPts);
    expect(Math.min(...backPts.map((p) => p[1]))).toBeGreaterThanOrEqual(cluster.y);
  });

  test('UT-LAY-12 extraBelow 把同层后续节点顶下去', () => {
    const extra = satelliteExtraBelow(1);
    expect(extra).toBeGreaterThan(0);
    const plain = layoutDefinitionGraph(parseGraphDefinition(TRANSFER_DEF_JSON));
    const laid = layoutDefinitionGraph(parseGraphDefinition(TRANSFER_DEF_JSON), {
      extraBelowById: { askAmount: extra },
    });
    const ask0 = plain.nodes.find((n) => n.id === 'askAmount');
    const nxt0 = plain.nodes.find((n) => n.id === 'executeTransfer');
    const ask = laid.nodes.find((n) => n.id === 'askAmount');
    const nxt = laid.nodes.find((n) => n.id === 'executeTransfer');
    expect(ask.layer).toBe(nxt.layer);
    expect(nxt0.y - ask0.y).toBe(GRAPH_NODE_GAP_Y);
    expect(nxt.y - ask.y).toBe(GRAPH_NODE_GAP_Y + extra);
    expect(nxt.y).toBeGreaterThanOrEqual(ask.y + GRAPH_NODE_H + extra);
  });

  test('LLM 默认竖挂；下方占用才侧挂，并避开已占用的右端口', () => {
    const parent = { x: 416, y: 40, w: GRAPH_NODE_W, h: GRAPH_NODE_H, nested: [] };
    expect(pickSatelliteAttach(parent, []).mode).toBe('below');
    const below = {
      x: parent.x, y: parent.y + GRAPH_NODE_GAP_Y, w: GRAPH_NODE_W, h: GRAPH_NODE_H,
    };
    expect(pickSatelliteAttach(parent, [parent, below]).mode).toBe('side');
    expect(pickSatelliteAttach(parent, [parent, below]).side).toBe('right');
    const right = satelliteSideBox(parent, 'right', 0);
    expect(right.x).toBeGreaterThan(parent.x + parent.w);
    expect(pickSatelliteAttach({ ...parent, nested: [{ run: { id: 'n' } }] }, [parent, below]).side)
      .toBe('left');
    const last = { idx: 1, x: parent.x, y: parent.y + GRAPH_NODE_GAP_Y, w: GRAPH_NODE_W, h: GRAPH_NODE_H };
    const above = { idx: 0, ...parent };
    expect(pickSatelliteAttach(last, [above, last], [{ from: 0, to: 1 }]).mode).toBe('below');
    const blocked = { idx: 0, ...parent };
    const under = { idx: 1, ...below };
    const east = { idx: 2, x: parent.x + 220, y: parent.y, w: GRAPH_NODE_W, h: GRAPH_NODE_H };
    expect(pickSatelliteAttach(blocked, [blocked, under, east], [
      { from: 0, to: 2, fromSide: 'right', toSide: 'left' },
    ]).side).toBe('left');
  });

  test('UT-LAY-13 层入口 extraBelow 不抬高节点，L0/L1 中心对齐', () => {
    const extra = satelliteExtraBelow(1);
    const laid = layoutDefinitionGraph(parseGraphDefinition(TRANSFER_DEF_JSON), {
      layerEntries: [
        { id: '__layer:l0', label: 'L0-DomainRouter' },
        { id: '__layer:l1', label: 'L1-ContextRouter' },
      ],
      extraBelowById: { '__layer:l1': extra },
    });
    const l0 = laid.nodes.find((n) => n.id === '__layer:l0');
    const l1 = laid.nodes.find((n) => n.id === '__layer:l1');
    expect(l0.y).toBe(l1.y);
  });
});

describe('0907 Trace 墙钟时间', () => {
  test('ROOT 与 HTTP 首节点用整条 Trace 起止，不输出 epoch', () => {
    const origin = Date.UTC(2026, 8, 7, 4, 18, 3);
    const tvd = buildTvdTrace({ ...keepOpenTransferTree(), traceStartEpochMs: origin });
    const root = tvd.byId.get(tvd.rootId);
    const http = tvd.byId.get('http-root');
    expect(isTraceOverviewSpan(root, tvd)).toBe(true);
    expect(isTraceOverviewSpan(http, tvd)).toBe(true);
    const win = wallClockWindow(tvd, root);
    expect(win.startMs).toBe(origin);
    expect(win.endMs).toBe(origin + 7840);
    expect(wallClockWindow(tvd, http)).toEqual(win);
    const child = tvd.byId.get('n-ex');
    expect(isTraceOverviewSpan(child, tvd)).toBe(false);
    expect(wallClockWindow(tvd, child).startMs).toBe(origin + 3410);
  });

  test('无 traceStartEpochMs 不给墙钟窗口', () => {
    const tvd = buildTvdTrace(keepOpenTransferTree());
    expect(wallClockWindow(tvd, tvd.byId.get(tvd.rootId))).toBeNull();
  });

  test('路径 START 绑到首个 GRAPH_RUN', () => {
    const tvd = buildTvdTrace(keepOpenTransferTree());
    const ov = graphOverviewSpan(tvd);
    expect(ov).toBeTruthy();
    expect(ov.type).toBe('graph');
    expect(isTraceOverviewSpan(ov, tvd)).toBe(true);
    expect(graphOverviewSpan(tvd).id).toBe(tvd.rootId);
  });
});

function w08MultiGraphTrace() {
  const interpretRun = (runId) => ({
    spanId: runId,
    spanKind: 'GRAPH_RUN',
    operationName: 'agent.graph.run WealthInterpretGraph',
    graphId: 'WealthInterpretGraph',
    durationMs: 100,
    attributes: { 'graph.id': 'WealthInterpretGraph' },
    children: [
      {
        spanId: `${runId}-extract`,
        parentSpanId: runId,
        spanKind: 'GRAPH_NODE',
        operationName: 'agent.graph.node extractParams',
        nodeId: 'extractParams',
        durationMs: 20,
        attributes: {},
        children: [],
      },
      {
        spanId: `${runId}-param`,
        parentSpanId: runId,
        spanKind: 'GRAPH_NODE',
        operationName: 'agent.graph.node paramRouter',
        nodeId: 'paramRouter',
        durationMs: 3,
        attributes: {},
        children: [],
      },
      {
        spanId: `${runId}-exec`,
        parentSpanId: runId,
        spanKind: 'GRAPH_NODE',
        operationName: 'agent.graph.node executeWealthInterpret',
        nodeId: 'executeWealthInterpret',
        durationMs: 40,
        attributes: {},
        children: [],
      },
    ],
  });
  return {
    traceId: '018c02cbb84415c5bf277a3239d013b1',
    intent: 'ORCHESTRATION',
    totalDurationMs: 5000,
    spanTree: [{
      spanId: 'http-root',
      parentSpanId: null,
      spanKind: 'HTTP',
      operationName: 'HTTP POST /api/bank/chat',
      durationMs: 5000,
      attributes: {},
      children: [
        {
          spanId: 'l0a', spanKind: 'AGENT', operationName: 'L0-DomainRouter', durationMs: 9,
          attributes: { 'agent.layer': 'L0', 'agent.name': 'DomainRouter' }, children: [],
        },
        {
          spanId: 'l1c', spanKind: 'AGENT', operationName: 'L1-ContextRouter', durationMs: 20,
          attributes: { 'agent.layer': 'L1-LLM1', 'agent.name': 'ContextRouter' }, children: [],
        },
        {
          spanId: 'l1s', spanKind: 'AGENT', operationName: 'L1-SubGraphRouter', durationMs: 20,
          attributes: { 'agent.layer': 'L1-LLM2', 'agent.name': 'SubGraphRouter' }, children: [],
        },
        {
          spanId: 'l0b', spanKind: 'AGENT', operationName: 'L0-DomainRouter', durationMs: 30,
          attributes: { 'agent.layer': 'L0', 'agent.name': 'DomainRouter' },
          children: [{
            spanId: 'l0b-llm', parentSpanId: 'l0b', spanKind: 'GEN_AI',
            operationName: 'DomainRouter-LLM:qwen3', durationMs: 25,
            attributes: { 'agent.layer': 'L0', 'agent.name': 'DomainRouter' }, children: [],
          }],
        },
        {
          spanId: 'plan-llm', spanKind: 'GEN_AI', operationName: 'Planner-LLM:qwen3',
          durationMs: 80, attributes: {}, children: [],
        },
        interpretRun('g-int-1'),
        interpretRun('g-int-2'),
        interpretRun('g-int-3'),
        {
          spanId: 'g-cmp', spanKind: 'GRAPH_RUN',
          operationName: 'agent.graph.run PortfolioCompareGraph',
          graphId: 'PortfolioCompareGraph', durationMs: 120,
          attributes: { 'graph.id': 'PortfolioCompareGraph' },
          children: [
            {
              spanId: 'cmp-extract', parentSpanId: 'g-cmp', spanKind: 'GRAPH_NODE',
              operationName: 'agent.graph.node extractParams', nodeId: 'extractParams',
              durationMs: 20, attributes: {}, children: [],
            },
            {
              spanId: 'cmp-param', parentSpanId: 'g-cmp', spanKind: 'GRAPH_NODE',
              operationName: 'agent.graph.node paramRouter', nodeId: 'paramRouter',
              durationMs: 3, attributes: {}, children: [],
            },
            {
              spanId: 'cmp-exec', parentSpanId: 'g-cmp', spanKind: 'GRAPH_NODE',
              operationName: 'agent.graph.node executePortfolioCompare', nodeId: 'executePortfolioCompare',
              durationMs: 40, attributes: {}, children: [],
            },
          ],
        },
        {
          spanId: 'tail-llm', spanKind: 'GEN_AI', operationName: 'Skill-LLM:qwen3',
          durationMs: 40, attributes: {}, children: [],
        },
      ],
    }],
    waterfallSpans: [
      { spanId: 'http-root', startOffsetMs: 0, durationMs: 5000 },
      { spanId: 'l0a', startOffsetMs: 1, durationMs: 9 },
      { spanId: 'l1c', startOffsetMs: 12, durationMs: 20 },
      { spanId: 'l1s', startOffsetMs: 35, durationMs: 20 },
      { spanId: 'l0b', startOffsetMs: 60, durationMs: 30 },
      { spanId: 'l0b-llm', startOffsetMs: 62, durationMs: 25 },
      { spanId: 'plan-llm', startOffsetMs: 100, durationMs: 80 },
      { spanId: 'g-int-1', startOffsetMs: 200, durationMs: 100 },
      { spanId: 'g-int-1-extract', startOffsetMs: 201, durationMs: 20 },
      { spanId: 'g-int-1-param', startOffsetMs: 222, durationMs: 3 },
      { spanId: 'g-int-1-exec', startOffsetMs: 226, durationMs: 40 },
      { spanId: 'g-int-2', startOffsetMs: 400, durationMs: 100 },
      { spanId: 'g-int-2-extract', startOffsetMs: 401, durationMs: 20 },
      { spanId: 'g-int-2-param', startOffsetMs: 422, durationMs: 3 },
      { spanId: 'g-int-2-exec', startOffsetMs: 426, durationMs: 40 },
      { spanId: 'g-int-3', startOffsetMs: 600, durationMs: 100 },
      { spanId: 'g-int-3-extract', startOffsetMs: 601, durationMs: 20 },
      { spanId: 'g-int-3-param', startOffsetMs: 622, durationMs: 3 },
      { spanId: 'g-int-3-exec', startOffsetMs: 626, durationMs: 40 },
      { spanId: 'g-cmp', startOffsetMs: 800, durationMs: 120 },
      { spanId: 'cmp-extract', startOffsetMs: 801, durationMs: 20 },
      { spanId: 'cmp-param', startOffsetMs: 822, durationMs: 3 },
      { spanId: 'cmp-exec', startOffsetMs: 826, durationMs: 40 },
      { spanId: 'tail-llm', startOffsetMs: 930, durationMs: 40 },
    ],
    graphDefinition: JSON.stringify({
      graphId: 'WealthInterpretGraph',
      nodes: [
        { id: 'extractParams' },
        { id: 'paramRouter' },
        { id: 'askProductName' },
        { id: 'executeWealthInterpret' },
        { id: 'cancelExecution' },
      ],
      edges: [
        { from: 'extractParams', to: 'paramRouter' },
        {
          from: 'paramRouter',
          cond: {
            ALL_GOOD: 'executeWealthInterpret',
            ASK: 'askProductName',
            CANCEL: 'cancelExecution',
          },
        },
      ],
    }),
  };
}

describe('0907 多意图 composite 运行路径', () => {
  test('单 GRAPH_RUN 转账不走复合路径', () => {
    const tvd = buildTvdTrace(keepOpenTransferTree());
    expect(isCompositeRunPath(tvd)).toBe(false);
    expect(graphRunSpans(tvd)).toHaveLength(1);
  });

  test('W08 多 GRAPH_RUN + ORCHESTRATION 走复合路径', () => {
    const tvd = buildTvdTrace(w08MultiGraphTrace());
    expect(tvd.byId.get('g-int-1').graphId).toBe('WealthInterpretGraph');
    expect(isCompositeRunPath(tvd)).toBe(true);
    expect(graphRunSpans(tvd).map((s) => s.graphId)).toEqual([
      'WealthInterpretGraph', 'WealthInterpretGraph', 'WealthInterpretGraph', 'PortfolioCompareGraph',
    ]);
    const ov = graphOverviewSpan(tvd);
    expect(ov.type).toBe('http');
    expect(isChatHttpHat(ov)).toBe(true);
  });

  test('同起点复合路径按Span树观测顺序排列路由和图', () => {
    const children = [
      span({
        spanId: 'ea6e843393e58f0a',
        parentSpanId: 'http-root',
        spanKind: 'AGENT',
        operationName: 'L0-DomainRouter',
        durationMs: 100,
        attributes: { 'agent.layer': 'L0', intent: 'BILL', 'routing.domain': 'BILL' },
      }),
      span({
        spanId: '3135686d23c669d6',
        parentSpanId: 'http-root',
        spanKind: 'AGENT',
        operationName: 'L1-ContextRouter',
        durationMs: 50,
        attributes: { 'agent.layer': 'L1', intent: 'SWITCH', 'routing.decision': 'SWITCH' },
      }),
      span({
        spanId: '44ea195c611844a5',
        parentSpanId: 'http-root',
        spanKind: 'AGENT',
        operationName: 'L1-SubGraphRouter',
        durationMs: 40,
        attributes: { 'agent.layer': 'L1', intent: 'BILL_ACCOUNT_QUERY', 'routing.intent': 'BILL_ACCOUNT_QUERY' },
      }),
      span({
        spanId: 'z-bank-graph',
        parentSpanId: 'http-root',
        spanKind: 'GRAPH_RUN',
        operationName: 'agent.graph.run bank.balance.readonly.v1',
        attributes: { 'graph.id': 'bank.balance.readonly.v1' },
      }),
      span({
        spanId: 'a-summary-graph',
        parentSpanId: 'http-root',
        spanKind: 'GRAPH_RUN',
        operationName: 'agent.graph.run account.summary',
        attributes: { 'graph.id': 'account.summary' },
      }),
    ];
    const tvd = buildTvdTrace({
      traceId: 'b0f3cf1d256217e0c4f7cf1b34b7846d',
      totalDurationMs: 1000,
      spanTree: [{
        spanId: 'http-root',
        parentSpanId: null,
        spanKind: 'HTTP',
        operationName: 'POST /api/bank/chat',
        durationMs: 1000,
        attributes: {},
        children,
      }],
      waterfallSpans: [
        { spanId: 'http-root', startOffsetMs: 0, durationMs: 1000 },
        ...children.map((child) => ({ spanId: child.spanId, startOffsetMs: 1, durationMs: child.durationMs })),
      ],
    });

    expect(collectLayerEntries(tvd).map((item) => item.id)).toEqual([
      'ea6e843393e58f0a', '3135686d23c669d6', '44ea195c611844a5',
    ]);
    expect(buildCompositeSlots(tvd).map((slot) => slot.span.id)).toEqual([
      'ea6e843393e58f0a', '3135686d23c669d6', '44ea195c611844a5', 'z-bank-graph', 'a-summary-graph',
    ]);
  });

  test('槽位：两 L0 + L1 + 编排夹在图前/后 + 四次 GRAPH_RUN', () => {
    const tvd = buildTvdTrace(w08MultiGraphTrace());
    const kinds = buildCompositeSlots(tvd).map((s) => s.kind);
    expect(kinds).toEqual([
      'layer', 'layer', 'layer', 'layer', 'orch', 'graph', 'graph', 'graph', 'graph',
    ]);
    const slots = buildCompositeSlots(tvd);
    expect(slots[4].llms.map((s) => s.id)).toEqual(['plan-llm']);
    expect(slots.some((s) => (s.llms || []).some((l) => l.id === 'tail-llm'))).toBe(false);
    expect(slots[5].nodes.map((n) => n.nodeId)).toEqual(['extractParams', 'paramRouter', 'executeWealthInterpret']);
    expect(slots[8].nodes.map((n) => n.nodeId)).toEqual(['extractParams', 'paramRouter', 'executePortfolioCompare']);
  });

  test('画布含 Compare、三次 interpret extract 不塌、不拿 Interpret 定义当底图', () => {
    const tvd = buildTvdTrace(w08MultiGraphTrace());
    const laid = layoutCompositeRunPath(tvd);
    expect(laid.clusters.map((c) => c.label)).toEqual([
      'WealthInterpretGraph #1',
      'WealthInterpretGraph #2',
      'WealthInterpretGraph #3',
      'PortfolioCompareGraph',
    ]);
    expect(laid.nodes.some((n) => n.label === 'askProductName')).toBe(false);
    expect(laid.nodes.some((n) => n.label === 'cancelExecution')).toBe(false);
    expect(laid.nodes.some((n) => n.label === 'executePortfolioCompare')).toBe(true);
    const interpretExtracts = laid.nodes.filter((n) =>
      n.label === 'extractParams' && n.graphSpan && n.graphSpan.graphId === 'WealthInterpretGraph');
    expect(interpretExtracts).toHaveLength(3);
    expect(new Set(interpretExtracts.map((n) => n.id)).size).toBe(3);
    expect(new Set(interpretExtracts.map((n) => n.graphSpan.id)).size).toBe(3);
    expect(laid.nodes.filter((n) => n.slotKind === 'orch').map((n) => n.label)).toEqual(['编排']);
    const colXs = [...new Set(laid.nodes.map((n) => n.x))];
    expect(colXs.length).toBeGreaterThanOrEqual(9);
  });

  test('复合回放按画布时序，不先播完所有层入口', () => {
    const tvd = buildTvdTrace(w08MultiGraphTrace());
    const laid = layoutCompositeRunPath(tvd);
    const items = laid.nodes.map((ln, i) => ({
      ...ln, defNode: { id: ln.id, label: ln.label }, idx: i, executed: true, llmBranches: [],
      isLayerEntry: ln.slotKind === 'layer',
    }));
    const idToIdx = new Map(items.map((it, i) => [it.id, i]));
    const edges = laid.edges.map((e) => ({ from: idToIdx.get(e.from), to: idToIdx.get(e.to) }));
    const steps = buildReplaySteps(items, edges, tvd.occ, { sequential: true });
    const labels = steps.filter((s) => s.type === 'node').map((s) => items[s.idx].label);
    expect(labels[0]).toBe('L0-DomainRouter');
    const orchAt = labels.indexOf('编排');
    const firstExtract = labels.indexOf('extractParams');
    expect(orchAt).toBeGreaterThan(0);
    expect(firstExtract).toBeGreaterThan(orchAt);
    expect(labels.indexOf('executePortfolioCompare')).toBeGreaterThan(labels.lastIndexOf('executeWealthInterpret'));
  });

  test('嵌套 L2 回放：bill_agent 下一步是 executeBalanceQuery，不是 conditionCheck', () => {
    const tvd = buildTvdTrace(orchNestedBalanceTrace());
    const laid = layoutCompositeRunPath(tvd);
    const items = laid.nodes.map((ln, i) => ({
      ...ln, defNode: { id: ln.id, label: ln.label }, idx: i,
      executed: ln.executed !== false, llmBranches: [],
      isLayerEntry: ln.slotKind === 'layer',
    }));
    const idToIdx = new Map(items.map((it, i) => [it.id, i]));
    const edges = laid.edges.map((e) => ({ from: idToIdx.get(e.from), to: idToIdx.get(e.to) }));
    const steps = buildReplaySteps(items, edges, tvd.occ, { sequential: true });
    const labels = steps.filter((s) => s.type === 'node').map((s) => items[s.idx].label);
    const billAt = labels.indexOf('bill_agent');
    const queryAt = labels.indexOf('executeBalanceQuery');
    const condAt = labels.indexOf('conditionCheckNode');
    expect(billAt).toBeGreaterThanOrEqual(0);
    expect(queryAt).toBe(billAt + 1);
    expect(condAt).toBe(queryAt + 1);
  });

  test('编排到竖列首节点 y 对齐，入边是水平直线', () => {
    const tvd = buildTvdTrace(w08MultiGraphTrace());
    const laid = layoutCompositeRunPath(tvd);
    const orchIdx = laid.nodes.findIndex((n) => n.slotKind === 'orch');
    const orch = laid.nodes[orchIdx];
    const firstGraph = laid.nodes.slice(orchIdx + 1).find((n) => n.slotKind === 'graph');
    expect(orch.y).toBe(GRAPH_MARGIN_Y);
    expect(firstGraph.y).toBe(orch.y);
    const edge = laid.edges.find((e) => e.from === orch.id && e.to === firstGraph.id);
    expect(edge).toBeTruthy();
    expect(edge.horizontal).toBe(true);
    expect(edge.d).not.toMatch(/L [\d.]+,[\d.]+ L [\d.]+,/);
  });

  test('编排嵌套 L2：agent → 子图 → conditionCheck，summarizeNode 不接到 L2', () => {
    const tvd = buildTvdTrace(orchNestedTransferTrace());
    expect(isCompositeRunPath(tvd)).toBe(false);
    expect(buildCompositeSlots(tvd).filter((s) => s.kind === 'graph').map((s) => s.span.graphId))
      .toEqual(['orchestration']);
    const laid = layoutCompositeRunPath(tvd);
    const labels = laid.nodes.map((n) => n.label);
    expect(labels).toContain('transfer_agent');
    expect(labels).toContain('extractParams');
    expect(labels).toContain('conditionCheckNode');
    expect(labels).toContain('summarizeNode');
    const agent = laid.nodes.find((n) => n.label === 'transfer_agent');
    const extract = laid.nodes.find((n) => n.label === 'extractParams');
    const param = laid.nodes.find((n) => n.label === 'paramRouter');
    const cond = laid.nodes.find((n) => n.label === 'conditionCheckNode');
    const summary = laid.nodes.find((n) => n.label === 'summarizeNode');
    expect(extract.x).toBeGreaterThan(agent.x);
    expect(laid.edges.some((e) => e.from === agent.id && e.to === extract.id)).toBe(true);
    expect(laid.edges.some((e) => e.from === param.id && e.to === cond.id)).toBe(true);
    expect(laid.edges.some((e) => e.from === agent.id && e.to === cond.id)).toBe(false);
    expect(laid.edges.some((e) => e.from === summary.id && e.to === extract.id)).toBe(false);
    expect(summary.executed).toBe(false);
    const ret = laid.edges.find((e) => e.from === param.id && e.to === cond.id);
    const pts = [...String(ret.d).matchAll(/(-?[\d.]+),(-?[\d.]+)/g)].map((m) => [Number(m[1]), Number(m[2])]);
    expect(pts[0][0]).toBe(param.x);
    expect(pts[pts.length - 1][0]).toBeCloseTo(cond.x + cond.w + 6, 5);
    expect(pts[pts.length - 1][0]).toBeLessThan(param.x);
  });

  test('单节点 L2 左端已被入边占用时，回边从下端接到 conditionCheck 右缘', () => {
    const tvd = buildTvdTrace(orchNestedBalanceTrace());
    const laid = layoutCompositeRunPath(tvd);
    const agent = laid.nodes.find((n) => n.label === 'bill_agent');
    const query = laid.nodes.find((n) => n.label === 'executeBalanceQuery');
    const cond = laid.nodes.find((n) => n.label === 'conditionCheckNode');
    expect(agent).toBeTruthy();
    expect(query).toBeTruthy();
    expect(cond).toBeTruthy();
    const enter = laid.edges.find((e) => e.from === agent.id && e.to === query.id);
    const ret = laid.edges.find((e) => e.from === query.id && e.to === cond.id);
    expect(enter.toSide).toBe('left');
    expect(ret.fromSide).toBe('bottom');
    expect(ret.toSide).toBe('right');
    const pts = [...String(ret.d).matchAll(/(-?[\d.]+),(-?[\d.]+)/g)].map((m) => [Number(m[1]), Number(m[2])]);
    expect(pts).toHaveLength(3);
    expect(pts[0][0]).toBeCloseTo(query.x + query.w / 2, 5);
    expect(pts[0][1]).toBeCloseTo(query.y + query.h, 5);
    expect(pts[pts.length - 1][0]).toBeCloseTo(cond.x + cond.w + 6, 5);
  });

  test('原子开关不改布局；虚框有边距且编排/嵌套框不重叠', () => {
    const tvd = buildTvdTrace(orchNestedBalanceTrace());
    const on = layoutCompositeRunPath(tvd, { expandAtomic: true });
    const off = layoutCompositeRunPath(tvd, { expandAtomic: false });
    const l0 = on.nodes.find((n) => n.label === 'L0-DomainRouter');
    const bill = on.nodes.find((n) => n.label === 'bill_agent');
    const query = on.nodes.find((n) => n.label === 'executeBalanceQuery');
    const orch = on.clusters.find((c) => c.label === 'orchestration');
    const bal = on.clusters.find((c) => c.label === 'AccountBalanceGraph');
    expect(orch).toBeTruthy();
    expect(bal).toBeTruthy();
    const overlap = (a, b) => a.x < b.x + b.w && a.x + a.w > b.x && a.y < b.y + b.h && a.y + a.h > b.y;
    expect(overlap(orch, { x: l0.x, y: l0.y, w: l0.w, h: l0.h })).toBe(false);
    expect(overlap(orch, { x: bill.x, y: bill.y, w: bill.w, h: bill.h })).toBe(true);
    expect(orch.x).toBeLessThan(bill.x - 8);
    expect(orch.y).toBeLessThan(bill.y - 8);
    expect(overlap(bal, { x: bill.x, y: bill.y, w: bill.w, h: bill.h })).toBe(false);
    expect(overlap(orch, bal)).toBe(false);
    expect(query.x).toBeGreaterThanOrEqual(bal.x + 8);
    expect(query.x + query.w).toBeLessThanOrEqual(bal.x + bal.w - 8);
    expect(query.y).toBeGreaterThanOrEqual(bal.y + 8);
    expect(query.y + query.h).toBeLessThanOrEqual(bal.y + bal.h - 8);
    const plan = on.nodes.find((n) => n.label === 'planNode');
    const planSat = satelliteSideBox(plan, 'right', 0);
    expect(planSat.x).toBeGreaterThanOrEqual(orch.x);
    expect(planSat.x + planSat.w).toBeLessThanOrEqual(orch.x + orch.w);
    const billSat = satelliteSideBox(bill, 'left', 0);
    expect(billSat.x).toBeGreaterThanOrEqual(orch.x);
    expect(billSat.x + billSat.w).toBeLessThanOrEqual(orch.x + orch.w);
    const offOrch = off.clusters.find((c) => c.label === 'orchestration');
    const offBal = off.clusters.find((c) => c.label === 'AccountBalanceGraph');
    expect(offOrch.w).toBe(orch.w);
    expect(offOrch.h).toBe(orch.h);
    expect(offBal.w).toBe(bal.w);
    expect(offBal.h).toBe(bal.h);
  });
});

function orchNestedTransferTrace() {
  return {
    traceId: 'orch-nested',
    intent: 'ORCHESTRATION',
    totalDurationMs: 3000,
    spanTree: [{
      spanId: 'http-root',
      spanKind: 'HTTP',
      operationName: 'HTTP POST /api/bank/chat',
      durationMs: 3000,
      attributes: {},
      children: [
        {
          spanId: 'l0', spanKind: 'AGENT', operationName: 'L0-DomainRouter', durationMs: 10,
          attributes: { 'agent.layer': 'L0', 'agent.name': 'DomainRouter' }, children: [],
        },
        {
          spanId: 'g-orch', spanKind: 'GRAPH_RUN',
          operationName: 'agent.graph.run orchestration', graphId: 'orchestration',
          durationMs: 2800, attributes: { 'graph.id': 'orchestration' },
          children: [
            {
              spanId: 'plan', spanKind: 'GRAPH_NODE', operationName: 'agent.graph.node planNode',
              nodeId: 'planNode', durationMs: 20, attributes: {}, children: [],
            },
            {
              spanId: 'exec', spanKind: 'GRAPH_NODE', operationName: 'agent.graph.node executeStepNode',
              nodeId: 'executeStepNode', durationMs: 5, attributes: {}, children: [],
            },
            {
              spanId: 'xfer', spanKind: 'GRAPH_NODE', operationName: 'agent.graph.node transfer_agent',
              nodeId: 'transfer_agent', durationMs: 800, attributes: {},
              children: [{
                spanId: 'l2', spanKind: 'AGENT', operationName: 'L2-TRANSFER', durationMs: 700,
                attributes: {},
                children: [{
                  spanId: 'g-xfer', spanKind: 'GRAPH_RUN',
                  operationName: 'agent.graph.run TransferGraph', graphId: 'TransferGraph',
                  durationMs: 600, attributes: { 'graph.id': 'TransferGraph' },
                  children: [
                    {
                      spanId: 'ex', spanKind: 'GRAPH_NODE', operationName: 'agent.graph.node extractParams',
                      nodeId: 'extractParams', durationMs: 50, attributes: {}, children: [],
                    },
                    {
                      spanId: 'pr', spanKind: 'GRAPH_NODE', operationName: 'agent.graph.node paramRouter',
                      nodeId: 'paramRouter', durationMs: 3, attributes: {}, children: [],
                    },
                  ],
                }],
              }],
            },
            {
              spanId: 'cond', spanKind: 'GRAPH_NODE', operationName: 'agent.graph.node conditionCheckNode',
              nodeId: 'conditionCheckNode', durationMs: 8, attributes: {}, children: [],
            },
          ],
        },
      ],
    }],
    waterfallSpans: [
      { spanId: 'http-root', startOffsetMs: 0, durationMs: 3000 },
      { spanId: 'l0', startOffsetMs: 1, durationMs: 10 },
      { spanId: 'g-orch', startOffsetMs: 20, durationMs: 2800 },
      { spanId: 'plan', startOffsetMs: 21, durationMs: 20 },
      { spanId: 'exec', startOffsetMs: 42, durationMs: 5 },
      { spanId: 'xfer', startOffsetMs: 48, durationMs: 800 },
      { spanId: 'l2', startOffsetMs: 50, durationMs: 700 },
      { spanId: 'g-xfer', startOffsetMs: 52, durationMs: 600 },
      { spanId: 'ex', startOffsetMs: 53, durationMs: 50 },
      { spanId: 'pr', startOffsetMs: 104, durationMs: 3 },
      { spanId: 'cond', startOffsetMs: 850, durationMs: 8 },
    ],
    graphDefinition: JSON.stringify({
      graphId: 'orchestration',
      nodes: [
        { id: 'planNode' }, { id: 'executeStepNode' }, { id: 'transfer_agent' },
        { id: 'conditionCheckNode' }, { id: 'prepareSummary' }, { id: 'summarizeNode' },
      ],
      edges: [
        { from: 'transfer_agent', to: 'conditionCheckNode' },
        { from: 'prepareSummary', to: 'summarizeNode' },
      ],
    }),
  };
}

function orchNestedBalanceTrace() {
  return {
    traceId: 'orch-balance',
    intent: 'ORCHESTRATION',
    totalDurationMs: 2000,
    spanTree: [{
      spanId: 'http-root',
      spanKind: 'HTTP',
      operationName: 'HTTP POST /api/bank/chat',
      durationMs: 2000,
      attributes: {},
      children: [
        {
          spanId: 'l0', spanKind: 'AGENT', operationName: 'L0-DomainRouter', durationMs: 8,
          attributes: { 'agent.layer': 'L0', 'agent.name': 'DomainRouter' }, children: [],
        },
        {
          spanId: 'g-orch', spanKind: 'GRAPH_RUN',
          operationName: 'agent.graph.run orchestration', graphId: 'orchestration',
          durationMs: 1800, attributes: { 'graph.id': 'orchestration' },
          children: [
            {
              spanId: 'plan', spanKind: 'GRAPH_NODE', operationName: 'agent.graph.node planNode',
              nodeId: 'planNode', durationMs: 10, attributes: {},
              children: [{
                spanId: 'plan-llm', spanKind: 'GEN_AI', operationName: 'Planner-LLM:qwen',
                durationMs: 8, attributes: {}, children: [],
              }],
            },
            {
              spanId: 'exec', spanKind: 'GRAPH_NODE', operationName: 'agent.graph.node executeStepNode',
              nodeId: 'executeStepNode', durationMs: 4, attributes: {}, children: [],
            },
            {
              spanId: 'bill', spanKind: 'GRAPH_NODE', operationName: 'agent.graph.node bill_agent',
              nodeId: 'bill_agent', durationMs: 400, attributes: {},
              children: [
                {
                  spanId: 'bill-llm', spanKind: 'GEN_AI', operationName: 'bill_agent-LLM:qwen',
                  durationMs: 12, attributes: {}, children: [],
                },
                {
                  spanId: 'l2', spanKind: 'AGENT', operationName: 'L2-BILL_ACCOUNT_QUERY', durationMs: 350,
                  attributes: {},
                  children: [{
                    spanId: 'g-bal', spanKind: 'GRAPH_RUN',
                    operationName: 'agent.graph.run AccountBalanceGraph', graphId: 'AccountBalanceGraph',
                    durationMs: 300, attributes: { 'graph.id': 'AccountBalanceGraph' },
                    children: [{
                      spanId: 'q', spanKind: 'GRAPH_NODE', operationName: 'agent.graph.node executeBalanceQuery',
                      nodeId: 'executeBalanceQuery', durationMs: 6, attributes: {}, children: [],
                    }],
                  }],
                },
              ],
            },
            {
              spanId: 'cond', spanKind: 'GRAPH_NODE', operationName: 'agent.graph.node conditionCheckNode',
              nodeId: 'conditionCheckNode', durationMs: 33, attributes: {}, children: [],
            },
          ],
        },
      ],
    }],
    waterfallSpans: [
      { spanId: 'http-root', startOffsetMs: 0, durationMs: 2000 },
      { spanId: 'l0', startOffsetMs: 1, durationMs: 8 },
      { spanId: 'g-orch', startOffsetMs: 10, durationMs: 1800 },
      { spanId: 'plan', startOffsetMs: 12, durationMs: 10 },
      { spanId: 'plan-llm', startOffsetMs: 13, durationMs: 8 },
      { spanId: 'exec', startOffsetMs: 24, durationMs: 4 },
      { spanId: 'bill', startOffsetMs: 30, durationMs: 400 },
      { spanId: 'bill-llm', startOffsetMs: 31, durationMs: 12 },
      { spanId: 'l2', startOffsetMs: 32, durationMs: 350 },
      { spanId: 'g-bal', startOffsetMs: 34, durationMs: 300 },
      { spanId: 'q', startOffsetMs: 36, durationMs: 6 },
      { spanId: 'cond', startOffsetMs: 440, durationMs: 33 },
    ],
    graphDefinition: JSON.stringify({
      graphId: 'orchestration',
      nodes: [
        { id: 'planNode' }, { id: 'executeStepNode' }, { id: 'bill_agent' },
        { id: 'conditionCheckNode' }, { id: 'prepareSummary' }, { id: 'summarizeNode' },
      ],
      edges: [],
    }),
  };
}

describe('RAG I/O 解析与串行 stub', () => {
  test('parseRagIo 拆 QUERY / meta / DOC', () => {
    const parsed = parseRagIo([
      '[QUERY] 帮我看看稳利宝',
      'index: demo-product-catalog-v1',
      'top_k: 8',
      'retriever: simple',
      '',
      '[DOC 1] score=0.9100 match=EXACT_NAME id=product:P0001234 name=稳利宝',
      '业绩比较基准：6.8%',
      '',
      '[DOC 2] score=0.4000 match=NONE id=other',
      '另一篇',
    ].join('\n'));
    expect(parsed.query).toBe('帮我看看稳利宝');
    expect(parsed.meta.top_k).toBe('8');
    expect(parsed.docs).toHaveLength(2);
    expect(parsed.docs[0].score).toBe('0.9100');
    expect(parsed.docs[0].content).toContain('业绩比较基准');
    expect(parsed.docs[1].id).toBe('other');
  });

  test('parseRagIo 识别 EMPTY / ERROR', () => {
    expect(parseRagIo('[EMPTY] 未召回文档').empty).toMatch(/未召回/);
    expect(parseRagIo('[ERROR] IllegalStateException').error).toBe('IllegalStateException');
    expect(parseRagIo('plain text')).toBeNull();
  });

  test('仅 LLM 不进串行 stub；retrieve→rerank→LLM 才串', () => {
    const llmOnly = partitionSerialStub([{ id: 'l', type: 'llm', s: 10 }]);
    expect(llmOnly.serial).toEqual([]);
    expect(llmOnly.rest).toHaveLength(1);
    const pipeline = partitionSerialStub([
      { id: 'llm', type: 'llm', s: 30 },
      { id: 'rerank', type: 'retrieval', name: 'RAG:rerank', s: 20 },
      { id: 'ret', type: 'retrieval', name: 'RAG:retrieve', s: 10 },
    ]);
    expect(pipeline.serial.map((s) => s.id)).toEqual(['ret', 'rerank', 'llm']);
    expect(pipeline.rest).toEqual([]);
  });

  test('串行 stub 右侧垂直居中，整框往返，不顶同列节点', () => {
    const parent = { x: 400, y: 40, w: GRAPH_NODE_W, h: GRAPH_NODE_H };
    const laid = serialStubGroup(parent, 3);
    expect(laid.group.x).toBe(parent.x + parent.w + GRAPH_SAT_SIDE_GAP);
    expect(laid.group.y).toBe(parent.y + (parent.h - laid.group.h) / 2);
    expect(laid.boxes).toHaveLength(3);
    expect(laid.boxes[0].x).toBe(laid.group.x + GRAPH_STUB_PAD_X);
    expect(laid.boxes[0].y).toBe(laid.boxes[2].y);
    expect(laid.boxes[1].x).toBeGreaterThan(laid.boxes[0].x + GRAPH_SAT_W);
    expect(serialStubSize(3).w).toBe(3 * GRAPH_SAT_W + 2 * GRAPH_STUB_GAP_X);
    const trips = stubGroupRoundTrip(parent, laid.group);
    expect(trips).toHaveLength(2);
    expect(trips[0]).toMatch(/L /);
    expect(trips[1]).toMatch(/L /);
    expect(trips[0]).toContain(String(parent.x + parent.w));
    const span = {
      children: [
        { type: 'retrieval', s: 1 },
        { type: 'retrieval', s: 2 },
        { type: 'llm', s: 3 },
      ],
    };
    expect(atomicExtraBelow(span)).toBe(0);
    expect(orderAtomicSatellites(span).map((s) => s.type)).toEqual(['retrieval', 'retrieval', 'llm']);
    expect(serialStubBoxes(parent, 3)).toEqual(laid.boxes);
    const pad = serialStubPad(3);
    expect(pad.right).toBe(GRAPH_SAT_SIDE_GAP + laid.group.w);
    expect(pad.above).toBeGreaterThan(0);
    expect(pad.below).toBe(pad.above);
  });

  test('satPad 延长虚线框和 END；同列 ask/execute/cancel 等距', () => {
    const def = {
      graphId: 'WealthInterpret',
      nodes: [
        { id: 'extractParams' },
        { id: 'paramRouter' },
        { id: 'askProductName' },
        { id: 'executeWealthInterpret' },
        { id: 'cancelExecution' },
      ],
      edges: [
        { from: 'extractParams', to: 'paramRouter' },
        {
          from: 'paramRouter',
          cond: {
            ASK: 'askProductName',
            ALL_GOOD: 'executeWealthInterpret',
            CANCEL: 'cancelExecution',
          },
        },
      ],
    };
    const pad = serialStubPad(3);
    const plain = layoutDefinitionGraph(def);
    const laid = layoutDefinitionGraph(def, { satPadById: { executeWealthInterpret: pad } });
    const ask = laid.nodes.find((n) => n.id === 'askProductName');
    const exe = laid.nodes.find((n) => n.id === 'executeWealthInterpret');
    const can = laid.nodes.find((n) => n.id === 'cancelExecution');
    expect(exe.y - ask.y).toBe(GRAPH_NODE_GAP_Y);
    expect(can.y - exe.y).toBe(GRAPH_NODE_GAP_Y);
    expect(laid.end.x).toBeGreaterThanOrEqual(exe.x + exe.w + pad.right + GRAPH_END_GAP - 1);
    expect(laid.cluster.x + laid.cluster.w).toBeGreaterThan(exe.x + exe.w + pad.right);
    expect(plain.end.x).toBeLessThan(laid.end.x);
  });

  test('END 入边从节点顶边绕开右侧流水线', () => {
    const parent = { x: 400, y: 100, w: GRAPH_NODE_W, h: GRAPH_NODE_H };
    const laid = serialStubGroup(parent, 3);
    const pad = serialStubPad(3);
    const capsuleX = parent.x + parent.w + pad.right + GRAPH_END_GAP;
    const endCy = parent.y + parent.h / 2;
    const d = endJoinPathAvoiding(parent, laid.group, capsuleX, endCy);
    const through = endJoinPath(parent.x + parent.w, endCy, capsuleX, endCy);
    expect(d).not.toBe(through);
    expect(d).toMatch(new RegExp(`L ${capsuleX - 6},${endCy}$`));
    const ys = [...d.matchAll(/,(-?[\d.]+)/g)].map((m) => Number(m[1]));
    expect(Math.min(...ys)).toBeLessThan(laid.group.y);
  });
});

describe('Dify span 正文键（input.value / output.value）', () => {
  const difyTrace = (attributes) => ({
    traceId: 'trc_dify',
    totalDurationMs: 900,
    statusCode: 'OK',
    spanTree: [
      span({
        spanId: 'task',
        spanKind: 'GRAPH_NODE',
        operationName: 'workflow-node',
        attributes: { 'gen_ai.span.kind': 'TASK' },
        children: [
          span({
            spanId: 'llm',
            parentSpanId: 'task',
            spanKind: 'GEN_AI',
            operationName: 'llm-node',
            attributes,
          }),
        ],
      }),
    ],
    waterfallSpans: [
      { spanId: 'task', startOffsetMs: 0 },
      { spanId: 'llm', startOffsetMs: 10 },
    ],
  });

  test('Dify 的 input.value / output.value 能进 IO 投影', () => {
    const tvd = buildTvdTrace(difyTrace({
      'gen_ai.span.kind': 'LLM',
      'input.value': '查一下我的账户余额',
      'output.value': '您的可用余额为 12500.00 元',
    }));
    const llm = tvd.byId.get('llm');
    expect(llm.io.in.text).toBe('查一下我的账户余额');
    expect(llm.io.out.text).toBe('您的可用余额为 12500.00 元');
    // Dify 键不是 ROLE 前缀文本 → 不做消息分区，回退单卡
    expect(llm.io.in.msgs).toBeNull();
  });

  test('受治理键优先于 Dify 键（同 span 双写时以受治理为准）', () => {
    const tvd = buildTvdTrace(difyTrace({
      'ai.io.prompt': '[USER] 治理后的提问',
      'ai.io.response': '[ASSISTANT] 治理后的回答',
      'input.value': 'Dify 原始输入',
      'output.value': 'Dify 原始输出',
    }));
    const llm = tvd.byId.get('llm');
    expect(llm.io.in.text).toBe('[USER] 治理后的提问');
    expect(llm.io.out.text).toBe('[ASSISTANT] 治理后的回答');
  });

  test('Dify 键同样受 32768 截断与脱敏投影约束', () => {
    const long = 'x'.repeat(IO_MAX_CHARS + 100);
    const tvd = buildTvdTrace(difyTrace({ 'input.value': long }), { redactUserData: true });
    const llm = tvd.byId.get('llm');
    expect(llm.io.in.truncated).toBe(true);
    expect(llm.io.in.total).toBe(IO_MAX_CHARS + 100);
  });

  test('后端归一后的 Dify RETRIEVER span（spanKind=RAG）落 retrieval 且正文可读', () => {
    // 契约：kind 归一是后端职责（gen_ai.span.kind=RETRIEVER → RAG，见后端
    // TraceWaterfallSemanticTest#difySpansEnterWaterfall）。前端只负责按已归一的
    // spanKind 渲染；此处锁住「前端不得要求自己再认 Dify 原始键」。
    const trace = difyTrace({
      'gen_ai.span.kind': 'RETRIEVER',
      'input.value': '积分兑换规则',
      'output.value': '命中文档 3 篇',
    });
    trace.spanTree[0].children[0].spanKind = 'RAG';
    const tvd = buildTvdTrace(trace);
    const retriever = tvd.byId.get('llm');
    expect(retriever.type).toBe('retrieval');
    expect(retriever.io.in.text).toBe('积分兑换规则');
    expect(retriever.io.out.text).toBe('命中文档 3 篇');
  });
});

test('interval overrun identifies only the offending child and preserves raw flags', () => {
  const input = baseTrace();
  const root = input.spanTree[0];
  root.clockSkewReason = root.children[0].clockSkewReason = 'CLOCK_SKEW_OUT_OF_ORDER';
  root.durationMs = 401;
  const tvd = buildTvdTrace(input);
  expect(tvd.byId.get(root.spanId).parentOverflow).toBe(0);
  expect(tvd.byId.get('n1').parentOverflow).toBe(39);
  expect(tvd.byId.get('n1').clockSkewReason).toBe('CLOCK_SKEW_OUT_OF_ORDER');
});
