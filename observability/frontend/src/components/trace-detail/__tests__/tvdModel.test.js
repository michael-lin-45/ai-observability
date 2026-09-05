import { describe, expect, test } from 'vitest';
import {
  buildTvdTrace,
  toTvdType,
  projectIo,
  barGeom,
  selfDuration,
  slowTop5,
  errorClosure,
  buildTvdHash,
  parseTvdHash,
  IO_MAX_CHARS,
} from '../tvdModel';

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
  test('spanKind 语义映射到 13 类 KIND', () => {
    expect(toTvdType('GRAPH_RUN')).toBe('graph');
    expect(toTvdType('GRAPH_NODE')).toBe('node');
    expect(toTvdType('GEN_AI')).toBe('llm');
    expect(toTvdType('GEN_AI', { 'gen_ai.operation.name': 'embed query' })).toBe('embedding');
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
      expect(TVD_KIND.retrieval.label).toBe('RAG 检索');
      expect(TVD_KIND.mcp.label).toBe('MCP 工具');
      expect(TVD_KIND.guardrail.label).toBe('安全校验');
      expect(TVD_KIND.agent.label).toBe('Agent');
      expect(Object.keys(TVD_KIND)).toHaveLength(13);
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

  test('TC-TVD-007 E2E 首响 = ttftMs', () => {
    expect(buildTvdTrace(baseTrace()).e2eFirstMs).toBe(4000);
    expect(buildTvdTrace({ ...baseTrace(), ttftMs: null, ttft: 3500 }).e2eFirstMs).toBe(3500);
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
  test('projectIo 脱敏手机号/卡号', () => {
    const io = projectIo('请给 13800138000 转账到 6222021234567890123');
    expect(io.text).not.toContain('13800138000');
    expect(io.text).toContain('138****8000');
    expect(io.truncated).toBe(false);
  });

  test('超 8192 字符截断并标注总长', () => {
    const long = 'a'.repeat(IO_MAX_CHARS + 100);
    const io = projectIo(long);
    expect(io.truncated).toBe(true);
    expect(io.total).toBe(IO_MAX_CHARS + 100);
    expect(io.text.length).toBeLessThanOrEqual(IO_MAX_CHARS + 1);
  });

  test('空内容返回 null', () => {
    expect(projectIo('')).toBeNull();
    expect(projectIo(null)).toBeNull();
  });

  test('ROOT 概览 IO 来自 ioInput/ioOutput', () => {
    const t = baseTrace();
    t.ioInput = { label: '用户原始请求', content: '余额查询 13800138000' };
    t.ioOutput = { label: '最终输出', content: '余额 100 元' };
    const tvd = buildTvdTrace(t);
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
  test('优先取后端 e2eFirstMs，旧数据回退 ttftMs/ttft', () => {
    expect(buildTvdTrace({ ...baseTrace(), e2eFirstMs: 5100 }).e2eFirstMs).toBe(5100);
    expect(buildTvdTrace(baseTrace()).e2eFirstMs).toBe(4000);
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
import { parseGraphDefinition, buildBusinessChain, executedNodeSequence } from '../tvdModel';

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
  });
});

describe('0906 P0-6 09-A 业务步骤链', () => {
  test('HTTP/DB 折叠为父节点徽章；业务 kind 保留', () => {
    const t = baseTrace();
    const tvd = buildTvdTrace(t);
    const chain = buildBusinessChain(tvd);
    // root(graph) → n1(node) → n2(llm)；http1 折叠进 n2 徽章
    expect(chain.map((c) => c.span.type)).toEqual(['graph', 'node', 'llm']);
    expect(chain[2].folded).toEqual([{ kind: 'http', count: 1, ms: 100 }]);
  });
});
