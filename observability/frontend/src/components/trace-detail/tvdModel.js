/**
 * tvdModel.js — Trace 详情数据适配层（后端契约 → TVD 渲染模型）
 *
 * 输入：fetchTraceDetail 的 TraceDetailVO（spanTree + waterfallSpans + trace 级指标）。
 * 输出：TVD Span 模型（规格 §8.1 字段表）+ 树/组/计数派生结构。
 *
 * 设计约束（见 docs/design/observability/08-…开发设计）：
 * - kind 语义/标题推导/脱敏沿用 utils/observabilityView.js 老代码口径；
 * - span 起点取 waterfallSpans.startOffsetMs（spanId 关联），缺失时回退父 span 起点；
 * - E2E 首响 = 后端 ttftMs（后端现状唯一的「入口→首响」口径字段）；
 * - IO 三层投影：脱敏（maskSensitiveText）→ 8192 截断 → rawReserve 关闭（ioRawEnabled=false）。
 */
import { maskSensitiveText, getSpanPresentation } from '../../utils/observabilityView';
import { TVD_KIND } from './tvdTokens';

export const IO_MAX_CHARS = 8192;
/** 前端永不接收未脱敏原文（规格 §6.3 D5 结论） */
export const IO_RAW_ENABLED = false;

const ERROR_STATES = new Set(['ERROR', 'ERR', 'FAILED']);

/* ── spanKind → 13 类 KIND（规格 §8.2 判定表，上游归一为主、此处兜底） ── */
export function toTvdType(spanKind, attributes = {}, operationName = '') {
  const kind = String(spanKind || '').trim().toUpperCase();
  const op = String(operationName || '').toLowerCase();
  if (kind === 'GRAPH_RUN') return 'graph';
  if (kind === 'GRAPH_NODE') return 'node';
  if (kind === 'GEN_AI' || kind === 'SPRING_AI_CALL' || kind === 'LLM') {
    const opName = String(attributes['gen_ai.operation.name'] || op);
    return /embed/i.test(opName) ? 'embedding' : 'llm';
  }
  if (kind === 'RAG') return 'retrieval';
  if (kind === 'MCP') return 'mcp';
  if (kind === 'TOOL') return 'tool';
  if (kind === 'SKILL') return 'skill';
  if (kind === 'GUARDRAIL') return 'guardrail';
  if (kind === 'AGENT') return 'agent';
  if (kind === 'HTTP') return 'http';
  if (kind === 'DB') return 'db';
  if (/retrieve|search|vector/.test(op)) return 'retrieval';
  if (/guardrail|safety|moderat/.test(op)) return 'guardrail';
  if (/^agent\.graph\.run/i.test(operationName || '')) return 'graph';
  if (/^agent\.graph\.node/i.test(operationName || '')) return 'node';
  return 'other';
}

function toNum(v) {
  const n = Number(v);
  return Number.isFinite(n) ? n : 0;
}

function isErrSpan(span) {
  return ERROR_STATES.has(String(span.statusCode || '').toUpperCase())
    || ERROR_STATES.has(String(span.outcome || '').toUpperCase());
}

function tokenPair(attributes, tokenBreakdown) {
  let tin = toNum(attributes['ai.token.input']);
  let tout = toNum(attributes['ai.token.output']);
  if (!tin && !tout && tokenBreakdown && typeof tokenBreakdown === 'object') {
    tin = toNum(tokenBreakdown.input ?? tokenBreakdown.prompt);
    tout = toNum(tokenBreakdown.output ?? tokenBreakdown.completion);
  }
  return tin || tout ? [tin, tout] : null;
}

/** IO 三层投影：L1 脱敏 → L2 8192 截断（标注截断前总长） */
export function projectIo(rawText) {
  if (rawText == null || String(rawText).trim() === '') return null;
  const masked = maskSensitiveText(String(rawText));
  const total = masked.length;
  if (total <= IO_MAX_CHARS) return { text: masked, total, truncated: false };
  return { text: `${masked.slice(0, IO_MAX_CHARS)}…`, total, truncated: true };
}

/** 在投影结果上附加按 ROLE 解析的消息分区（SYSTEM/CONTEXT/当前输入），无 ROLE 前缀时为 null。 */
function withMessages(io) {
  if (io) io.msgs = parsePromptMessages(io.text);
  return io;
}

/**
 * 解析 ai.io.prompt（ObsChatModel.promptToText 格式：逐行 "[SYSTEM]/[USER]/[ASSISTANT]/[TOOL] 内容"）
 * 为消息序列 → 输入页签分区（0905 用户裁决）：
 * - SYSTEM 系统提示词
 * - CONTEXT 上下文 · 历史对话（含记忆注入——记忆以消息形式并入 prompt，数据无独立标记）
 * - 当前输入（最后一条 USER）
 * 无 ROLE 前缀的纯文本 → null（回退单卡展示）。
 */
export function parsePromptMessages(rawText) {
  if (rawText == null) return null;
  const text = String(rawText);
  if (!/^\[(SYSTEM|USER|ASSISTANT|AI|TOOL|FUNCTION|MODEL)\]/im.test(text)) return null;
  const messages = [];
  const lines = text.split('\n');
  let cur = null;
  for (const line of lines) {
    const m = line.match(/^\[(SYSTEM|USER|ASSISTANT|AI|TOOL|FUNCTION|MODEL)\]\s?(.*)$/);
    if (m) {
      if (cur) messages.push(cur);
      const role = m[1] === 'AI' ? 'ASSISTANT' : m[1] === 'MODEL' ? 'ASSISTANT' : m[1];
      cur = { role, text: m[2] || '' };
    } else if (cur) {
      cur.text += `\n${line}`;
    }
  }
  if (cur) messages.push(cur);
  if (messages.length === 0) return null;

  // 分区：system 全部；历史 = assistant/tool + 非末条 user；当前输入 = 最后一条 user
  const lastUserIdx = messages.map((m) => m.role).lastIndexOf('USER');
  const system = messages.filter((m) => m.role === 'SYSTEM');
  const history = messages.filter((m, i) => m.role !== 'SYSTEM' && i !== lastUserIdx);
  const current = lastUserIdx >= 0 ? [messages[lastUserIdx]] : [];
  return { system, history, current };
}

/**
 * 循环组识别：同一父节点下连续的 GRAPH_NODE（type=node）且 nodeId 相同 ≥2 个 → grp。
 * 首个成员作为聚合代表行（loopRep），徽章 tokens = 各轮「子级子树 token 之和」口径防双计
 * （规格 §5.5 徽章 token 口径：轮次包装层自身 tok 不计）。
 * 输入为按父装配好的 spans 与 childrenOf（兄弟保序），返回组列表。
 */
function markLoopGroups(spans, childrenOf) {
  const groups = [];
  const siblingLists = [...childrenOf.values()];
  siblingLists.push(spans.filter((sp) => !sp.parentId));
  for (const siblings of siblingLists) {
    let i = 0;
    while (i < siblings.length) {
      const span = siblings[i];
      if (span.type !== 'node' || !span.nodeId) { i += 1; continue; }
      let j = i + 1;
      while (j < siblings.length && siblings[j].type === 'node' && siblings[j].nodeId === span.nodeId) j += 1;
      const count = j - i;
      if (count >= 2) {
        const members = siblings.slice(i, j);
        const grpKey = `grp:${span.nodeId}`;
        members.forEach((m, k) => {
          m.grp = grpKey;
          m.roundIndex = k + 1;
          m.loopCount = count;
        });
        span.loopRep = true;
        // 徽章 token 口径（§5.5 防双计）：各轮「子级」子树之和，
        // 轮次包装层自身 tok 与其子 Span 重复，禁止计入
        span.loopTokens = members.reduce(
          (a, m) => a + (m.children || []).reduce((s, c) => s + subtreeTokens(c), 0),
          0,
        );
        span.roundSubs = members.map((m) => m.name);
        groups.push({ key: grpKey, nodeId: span.nodeId, count, members });
      }
      i = j;
    }
  }
  return groups;
}

function subtreeTokens(span) {
  let total = toNum(span.tok ? span.tok[0] + span.tok[1] : 0);
  (span.children || []).forEach((c) => { total += subtreeTokens(c); });
  return total;
}

/**
 * 构建展平 span 列表（DFS 保序），并对每个 span 完成 TVD 字段投影。
 * startMap：spanId → startOffsetMs（来自 waterfallSpans）。
 * traceStartEpochMs：trace 起点绝对 epoch —— 用于把 llm.first_token_time（绝对 epoch）
 * 换算为 span 级「模型首 token」时延（RUN-004 口径，0905）。
 */
function flattenTree(nodes, startMap, parentId, depth, acc, traceStartEpochMs, seen) {
  for (const node of nodes || []) {
    // 重路由场景同一 span 可能在树中复用出现 —— 按 spanId 去重（保留首次，跳过重复子树）
    if (seen.has(node.spanId)) continue;
    if (node.spanId != null) seen.add(node.spanId);
    const attributes = node.attributes && typeof node.attributes === 'object' ? node.attributes : {};
    const presentation = getSpanPresentation(node);
    const type = toTvdType(node.spanKind, attributes, node.operationName);
    const s = Object.prototype.hasOwnProperty.call(startMap, node.spanId)
      ? startMap[node.spanId]
      : (parentId ? null : 0); // 缺失起点：待父级回退（第二遍填充）；根缺省 0
    const startOffset = s != null ? s : 0;
    // RUN-004 口径：llm.first_token_time 为首 token 绝对 epoch ms（ObsChatModel 写入），
    // 减去 span 起点即「模型首 token」时延；仅流式/存在该属性时有效
    let ttft = null;
    if (attributes['llm.first_token_time'] != null && traceStartEpochMs != null) {
      const ftEpoch = toNum(attributes['llm.first_token_time']);
      const spanStartEpoch = traceStartEpochMs + startOffset;
      if (ftEpoch > 0 && ftEpoch >= spanStartEpoch) {
        ttft = ftEpoch - spanStartEpoch;
      }
    } else if (attributes['gen_ai.response.time_to_first_chunk'] != null) {
      ttft = toNum(attributes['gen_ai.response.time_to_first_chunk']);
    }
    const span = {
      id: node.spanId,
      parentId,
      depth,
      type,
      name: presentation.title,
      rawKind: String(node.spanKind || '').toUpperCase(),
      s,
      d: Math.max(0, toNum(node.durationMs)),
      tok: tokenPair(attributes, node.tokenBreakdown),
      cache: attributes['ai.token.cache'] != null ? toNum(attributes['ai.token.cache']) : null,
      err: isErrSpan(node),
      stream: attributes['gen_ai.response.stream'] === 'true' || ttft != null,
      ttft,
      model: attributes['gen_ai.request.model'] || attributes['gen_ai.response.model'] || null,
      nodeId: node.nodeId || null,
      grp: null,
      statusCode: String(node.statusCode || node.outcome || 'UNSET').toUpperCase(),
      outcome: String(node.outcome || node.statusCode || 'UNSET').toUpperCase(),
      attributes,
      io: { in: withMessages(projectIo(node.ioPrompt)), out: withMessages(projectIo(node.ioResponse)) },
      statusLabel: node.outcome || node.statusCode || null,
      children: [],
    };
    acc.push(span);
    flattenTree(node.children, startMap, node.spanId, depth + 1, acc, traceStartEpochMs, seen);
    // children 在 buildTvdTrace 中按 parentId 二次装配
  }
  return acc;
}

/**
 * 主入口：trace → TVD 模型。
 * 返回 { traceId, totalMs, e2eFirstMs, rootId, spans, byId, childrenOf, order,
 *        kindCounts, loopGroups, traceMeta, rootIo, statusCode }
 */
export function buildTvdTrace(trace) {
  if (!trace) return null;
  const totalMs = Math.max(0, toNum(trace.totalDurationMs ?? trace.durationMs));
  // E2E 首响（RUN-003「服务端返回首个可见内容耗时」口径）：后端 e2eFirstMs；
  // 旧数据无该字段时回退 ttftMs/ttft
  const e2eFirstMs = trace.e2eFirstMs != null ? toNum(trace.e2eFirstMs)
    : (trace.ttftMs != null ? toNum(trace.ttftMs)
      : (trace.ttft != null ? toNum(trace.ttft) : null));
  const traceStartEpochMs = trace.traceStartEpochMs != null ? toNum(trace.traceStartEpochMs) : null;

  // spanId → startOffsetMs（waterfallSpans 是后端唯一携带起点的列表）
  const startMap = {};
  for (const ws of trace.waterfallSpans || []) {
    if (ws && ws.spanId != null && ws.startOffsetMs != null) {
      startMap[ws.spanId] = toNum(ws.startOffsetMs);
    }
  }

  const flat = flattenTree(trace.spanTree || [], startMap, null, 0, [], traceStartEpochMs, new Set());
  // 重建 children（flattenTree 里占位写法不成立，按 parentId 二次装配）
  const byId = new Map();
  flat.forEach((sp, i) => { sp._ord = i; byId.set(sp.id, sp); });
  for (const sp of flat) {
    // 起点回退：waterfallSpans 未覆盖的 span 继承父起点
    if (sp.s == null) {
      const parent = sp.parentId ? byId.get(sp.parentId) : null;
      sp.s = parent && parent.s != null ? parent.s : 0;
    }
    if (sp.parentId && byId.has(sp.parentId)) {
      byId.get(sp.parentId).children.push(sp);
    }
  }
  // 兄弟按实际执行时序（起点偏移升序，稳定）重排 —— L2 执行次序层；
  // 瀑布行序、循环组连续性判定、graph 执行链均依赖该时序
  for (const sp of flat) {
    if (sp.children.length > 1) {
      sp.children.sort((a, b) => ((a.s ?? 0) - (b.s ?? 0)) || (a._ord - b._ord));
    }
  }
  const roots = flat.filter((sp) => !sp.parentId || !byId.has(sp.parentId));
  roots.sort((a, b) => ((a.s ?? 0) - (b.s ?? 0)) || (a._ord - b._ord));
  // 按（重排后的）DFS 序重建展平序与 childrenOf
  const ordered = [];
  const childrenOf = new Map();
  const walkDfs = (list) => {
    for (const sp of list) {
      ordered.push(sp);
      if (sp.children.length > 0) {
        childrenOf.set(sp.id, sp.children);
        walkDfs(sp.children);
      }
    }
  };
  walkDfs(roots);
  const spans = ordered;
  const order = spans.map((sp) => sp.id);
  const loopGroups = markLoopGroups(spans, childrenOf);

  // ROOT：固定取 GRAPH_RUN 概览（0905 用户裁决）；无图运行时回退首个根 span
  const rootSpan = spans.find((sp) => sp.type === 'graph') || roots[0] || null;
  const rootId = rootSpan ? rootSpan.id : null;

  const kindCounts = {};
  for (const sp of spans) kindCounts[sp.type] = (kindCounts[sp.type] || 0) + 1;

  const traceMeta = {
    userId: trace.userId || null,
    sessionId: trace.sessionId || null,
    intent: trace.intent || null,
    agentChain: trace.agentChain || null,
    collectedAt: null,
  };

  // P1：图定义层（Agent 端 governed 属性，随 GRAPH_RUN span 上报）——非法/缺失 → null 降级
  const graphDef = parseGraphDefinition(trace.graphDefinition);

  // ROOT 概览的业务原始输入/输出（ioInput/ioOutput 对象或纯文本，均走三层投影）
  const pickIoText = (cardObj, plainText) => {
    if (cardObj && typeof cardObj === 'object' && cardObj.content) return String(cardObj.content);
    return plainText || null;
  };
  const rootIo = {
    in: withMessages(projectIo(pickIoText(trace.ioInput, trace.inputText))),
    out: withMessages(projectIo(pickIoText(trace.ioOutput, trace.outputText))),
  };

  return {
    traceId: trace.traceId,
    totalMs,
    e2eFirstMs,
    traceStartEpochMs,
    statusCode: String(trace.statusCode || trace.status || 'UNSET').toUpperCase(),
    statusLabel: trace.status || null,
    rootId,
    spans,
    byId,
    order,
    childrenOf,
    loopGroups,
    kindCounts,
    traceMeta,
    rootIo,
    graphDef,
    occ: executedNodeSequence({ spans }),
  };
}

/** 含子级耗时（selfT，规格 §4.7 拆解）：自身 = 总 - 直接子级时长之和（下限 0）。 */
export function selfDuration(span, childrenList) {
  if (!span) return 0;
  const childSum = (childrenList || []).reduce((a, c) => a + (c ? c.d : 0), 0);
  return Math.max(0, span.d - childSum);
}

/** 时间条几何（规格 §4.3）：left ≥ -4%、width ≥ 0.2%。 */
export function barGeom(span, totalMs) {
  const w = totalMs > 0 ? totalMs : 1;
  let left = ((span.s || 0) / w) * 100;
  let width = (span.d / w) * 100;
  left = Math.max(left, -4);
  width = Math.min(Math.max(width, 0.2), 100 - left);
  return { left: `${left}%`, width: `${width}%` };
}

/** 慢 TOP-5（规格 §4.5）：聚合重复循环后取耗时最长 5 个 span id。 */
export function slowTop5(spans) {
  const seen = new Set();
  const list = [];
  for (const sp of [...spans].sort((a, b) => b.d - a.d)) {
    const key = sp.grp || sp.id;
    if (seen.has(key)) continue;
    seen.add(key);
    list.push(sp.id);
    if (list.length >= 5) break;
  }
  return new Set(list);
}

/** 仅看错误：err span 及其祖先链（规格 §4.5）。 */
export function errorClosure(tvd) {
  const keep = new Set();
  const byId = tvd.byId;
  for (const sp of tvd.spans) {
    if (sp.err) {
      let cur = sp;
      while (cur) {
        keep.add(cur.id);
        cur = cur.parentId ? byId.get(cur.parentId) : null;
      }
    }
  }
  return keep;
}

/** 深链（规格 §7.3）：#trace=<id>&view=<wf|graph>&sel=<spanId> */
export function buildTvdHash(traceId, view, sel) {
  return `#trace=${encodeURIComponent(traceId || '')}&view=${encodeURIComponent(view || 'wf')}&sel=${encodeURIComponent(sel || '')}`;
}

export function parseTvdHash(hash) {
  const out = { trace: null, view: 'wf', sel: null };
  const raw = String(hash || '').replace(/^#/, '');
  if (!raw) return out;
  for (const part of raw.split('&')) {
    const eq = part.indexOf('=');
    if (eq < 0) continue;
    const k = part.slice(0, eq);
    const v = decodeURIComponent(part.slice(eq + 1) || '');
    if (k === 'trace') out.trace = v || null;
    else if (k === 'view') out.view = v === 'graph' ? 'graph' : 'wf';
    else if (k === 'sel') out.sel = v || null;
  }
  return out;
}


/* ══════════ P1/P0-6：图定义层与 09-A 降级业务步骤链（0906 整合方案） ══════════ */

export const BUSINESS_CHAIN_KINDS = ['graph', 'node', 'agent', 'llm', 'embedding', 'retrieval', 'mcp', 'tool', 'skill', 'guardrail'];
/** 降级链/拓扑图上被折叠为父节点徽章的系统 kind */
export const FOLDED_KINDS = ['http', 'db'];

/**
 * 解析 graph.definition（Agent 端 governed 属性，JSON 字符串）→ 严格校验，
 * 非法/截断返回 null（前端降级，绝不把半截图当拓扑）。
 * 形状：{"graphId","version"?,"nodes":[{"id"}],"edges":[{"from","to"}|{"from","cond":{"值":"目标节点"}}]}
 */
export function parseGraphDefinition(raw) {
  if (!raw || typeof raw !== 'string') return null;
  try {
    const def = JSON.parse(raw);
    if (!def || !Array.isArray(def.nodes) || !Array.isArray(def.edges)) return null;
    const nodes = def.nodes
      .filter((n) => n && typeof n.id === 'string' && n.id.trim() !== '')
      .map((n) => ({ id: n.id, label: typeof n.label === 'string' ? n.label : n.id }));
    if (nodes.length === 0) return null;
    const nodeIds = new Set(nodes.map((n) => n.id));
    const edges = [];
    for (const e of def.edges || []) {
      if (!e || typeof e.from !== 'string' || !nodeIds.has(e.from)) continue;
      if (typeof e.to === 'string' && nodeIds.has(e.to)) {
        edges.push({ from: e.from, to: e.to, cond: null });
      } else if (e.cond && typeof e.cond === 'object') {
        const cond = {};
        for (const [value, target] of Object.entries(e.cond)) {
          if (typeof target === 'string' && nodeIds.has(target)) cond[value] = target;
        }
        if (Object.keys(cond).length > 0) edges.push({ from: e.from, to: null, cond });
      }
    }
    return { graphId: def.graphId || null, nodes, edges };
  } catch (e) {
    return null;
  }
}

/**
 * 执行占用序列（occ）：本次 Run 实际执行的节点 id，按起点时序去重。
 * 由 type==='node' 的 span（nodeId 非空）推导。
 */
export function executedNodeSequence(tvd) {
  const seq = [];
  const seen = new Set();
  for (const sp of tvd.spans) {
    if (sp.type === 'node' && sp.nodeId && !seen.has(sp.nodeId)) {
      seen.add(sp.nodeId);
      seq.push(sp.nodeId);
    }
  }
  return seq;
}

/**
 * 条件边命中判定：from/to 均在 occ 且 from 先于 to → 已触发；否则未触发。
 */
export function condEdgeHit(edge, occ) {
  if (edge.cond) {
    const i = occ.indexOf(edge.from);
    return Object.values(edge.cond).some((t) => {
      const j = occ.indexOf(t);
      return i >= 0 && j > i;
    });
  }
  return null; // 无条件边无命中语义
}

/** nodeId → 对应 GRAPH_NODE span（取起点最早的一个，供节点点击下钻）。 */
export function spanForNodeId(tvd, nodeId) {
  let best = null;
  for (const sp of tvd.spans) {
    if (sp.type === 'node' && sp.nodeId === nodeId && (best == null || sp.s < best.s)) best = sp;
  }
  return best;
}

/**
 * 09-A 业务步骤链（降级形态，收窄版）：业务 kind span 按时序排列；
 * HTTP/DB 不成节点，聚合为前一业务节点的折叠徽章；循环同 nodeId 连续折叠 ×N。
 * 返回 [{span, folded:[{kind,count,ms}], loopCount?}]
 */
export function buildBusinessChain(tvd) {
  const items = [];
  for (const sp of tvd.spans) {
    if (sp.type === 'http' || sp.type === 'db') {
      if (items.length > 0) {
        const last = items[items.length - 1];
        const f = last.folded.find((x) => x.kind === sp.type);
        if (f) { f.count += 1; f.ms += sp.d; } else last.folded.push({ kind: sp.type, count: 1, ms: sp.d });
      }
      continue;
    }
    if (!BUSINESS_CHAIN_KINDS.includes(sp.type)) continue;
    // 循环折叠：与前一业务节点同 grp
    const prev = items[items.length - 1];
    if (prev && prev.span.grp && prev.span.grp === sp.grp) {
      prev.loopCount = (prev.loopCount || 1) + 1;
      continue;
    }
    items.push({ span: sp, folded: [], loopCount: 1 });
  }
  return items;
}
