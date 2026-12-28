/**
 * tvdModel.js — Trace 详情数据适配层（后端契约 → TVD 渲染模型）
 *
 * 输入：fetchTraceDetail 的 TraceDetailVO（spanTree + waterfallSpans + trace 级指标）。
 * 输出：TVD Span 模型（规格 §8.1 字段表）+ 树/组/计数派生结构。
 *
 * 设计约束（见 docs/design/observability/08-…开发设计）：
 * - kind 语义/标题推导/脱敏沿用 utils/observabilityView.js 老代码口径；
 * - span 起点优先使用原始时间戳，旧接口取 waterfallSpans.startOffsetMs；
 * - E2E 首响 = 后端 e2eFirstMs（RUN-003）；缺失则 null，不回退 ttftMs
 * - IO 三层投影：脱敏（maskSensitiveText）→ 32768 截断（与 Agent 治理通道对齐）→ rawReserve 关闭（ioRawEnabled=false）。
 */
import { maskSensitiveText, getSpanPresentation } from '../../utils/observabilityView';
import { difyNodeLabel, difyTechnicalType, difyWorkflowLabel, localizeDifyArchiveLabel } from '../../utils/difyPresentation';
import { TVD_KIND } from './tvdTokens';
import { projectJiuwenMessage } from './jiuwenMessageValue';
import { minimizeLayerCrossings, computeLayerYPositions } from './graphSmartLayout';

export const IO_MAX_CHARS = 32768;
/** Demo 默认明文；redactUserData=true 时前端再掩码（规格 v2.1，与采集 include-prompt 解耦） */
export const IO_RAW_ENABLED = false;
/** 慢调用阈值（毫秒）：打开「慢调用标记（≥2s）」后按时长 ≥ 此值标「慢」 */
export const SLOW_MS = 2000;
/** 运行视图水平主路径仅串 Agent / Graph / Node；LLM 竖向附属 */
export const MAIN_PATH_KINDS = ['graph', 'node', 'agent'];

const ERROR_STATES = new Set(['ERROR', 'ERR', 'FAILED']);

/* ── spanKind → 13 类 KIND（规格 §8.2 判定表，上游归一为主、此处兜底） ── */
export function toTvdType(spanKind, attributes = {}, operationName = '') {
  const kind = String(spanKind || '').trim().toUpperCase();
  const op = String(operationName || '').toLowerCase();
  if (kind === 'GRAPH_RUN') return 'graph';
  if (kind === 'GRAPH_NODE') return 'node';
  if (kind === 'EMBEDDING') return 'embedding';
  if (kind === 'RERANK') return 'rerank';
  if (kind === 'RECOMMENDATION') return 'recommendation';
  if (kind === 'GEN_AI' || kind === 'SPRING_AI_CALL' || kind === 'LLM') {
    const opName = String(attributes['gen_ai.operation.name'] || op);
    return /embed/i.test(opName) ? 'embedding' : 'llm';
  }
  if (kind === 'RAG') return 'retrieval';
  if (['', 'OTHER', 'INTERNAL'].includes(kind) && attributes['rag.source']
      && (attributes['rag.retrieval.outcome'] || attributes['rag.knowledge.version'])) return 'knowledge';
  if (kind === 'MCP') return 'mcp';
  if (kind === 'TOOL') return 'tool';
  if (kind === 'SKILL') return 'skill';
  if (kind === 'GUARDRAIL') return 'guardrail';
  if (kind === 'AGENT' || (['', 'OTHER', 'INTERNAL'].includes(kind) && attributes['ai.orchestration.stage'])) return 'agent';
  if (kind === 'HTTP') return 'http';
  if (kind === 'DB') return 'db';
  // Explicit infrastructure role takes precedence only for internal, untyped spans.
  // Older producers emitted gateway.<phase> without a role.
  if (kind === 'GATEWAY' || (['', 'INTERNAL', 'OTHER'].includes(kind) &&
      (attributes['obs.component.role'] === 'gateway' || /^gateway\.(?:admit|db\.[\w.-]+|activity|forward|finish)$/.test(op)))) return 'gateway';
  if (/^agent\.router/i.test(operationName || '') || /^L\d+-[A-Za-z0-9_]+/.test(operationName || '')) return 'agent';
  if (/retrieve|search|vector/.test(op)) return 'retrieval';
  if (/guardrail|safety|moderat/.test(op)) return 'guardrail';
  if (/^agent\.graph\.run/i.test(operationName || '')) return 'graph';
  if (/^agent\.graph\.node/i.test(operationName || '')) return 'node';
  if (/^workflow\.input$/i.test(operationName || '')) return 'http';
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
  let tin = readToken(attributes, 'ai.token.input', 'gen_ai.usage.input_tokens');
  let tout = readToken(attributes, 'ai.token.output', 'gen_ai.usage.output_tokens');
  if (tokenBreakdown && typeof tokenBreakdown === 'object') {
    if (tin == null) tin = optionalToken(tokenBreakdown.inputTokens ?? tokenBreakdown.input ?? tokenBreakdown.prompt);
    if (tout == null) tout = optionalToken(tokenBreakdown.outputTokens ?? tokenBreakdown.output ?? tokenBreakdown.completion);
  }
  return tin != null || tout != null ? [tin, tout] : null;
}

function optionalToken(value) {
  if (typeof value !== 'number' && typeof value !== 'string') return null;
  if (value == null || String(value).trim() === '') return null;
  const numeric = Number(value);
  return Number.isFinite(numeric) && numeric >= 0 ? numeric : null;
}

function readToken(attributes, primary, fallback) {
  if (attributes && attributes[primary] != null && String(attributes[primary]).trim() !== '') {
    return optionalToken(attributes[primary]);
  }
  if (attributes && attributes[fallback] != null && String(attributes[fallback]).trim() !== '') {
    return optionalToken(attributes[fallback]);
  }
  return null;
}

/** IO 三层投影：可选 L1 脱敏 → L2 32768 截断（标注截断前总长）。带 [ROLE] 的 prompt 从尾部截，保住历史和末条 USER。 */
export function projectIo(rawText, opts = {}) {
  if (rawText == null || String(rawText).trim() === '') return null;
  const redact = opts.redactUserData === true;
  const masked = redact ? maskSensitiveText(String(rawText)) : String(rawText);
  const total = masked.length;
  if (total <= IO_MAX_CHARS) return { text: masked, total, truncated: false };
  const rolePrefixed = /^\[(SYSTEM|USER|ASSISTANT|AI|TOOL|FUNCTION|MODEL)\]/im.test(masked);
  if (rolePrefixed) {
    let tail = masked.slice(Math.max(0, total - IO_MAX_CHARS));
    const roleAt = tail.search(/\[(SYSTEM|USER|ASSISTANT|AI|TOOL|FUNCTION|MODEL)\]/);
    if (roleAt > 0) tail = tail.slice(roleAt);
    return { text: tail, total, truncated: true };
  }
  return { text: `${masked.slice(0, IO_MAX_CHARS)}…`, total, truncated: true };
}

/** 在投影结果上附加按 ROLE 解析的消息分区（SYSTEM / 历史对话 USER·ASSISTANT / 当前输入），无 ROLE 前缀时为 null。 */
function withMessages(io) {
  if (io) io.msgs = parsePromptMessages(io.text);
  return io;
}

/**
 * 逐级取 span 正文。键优先级（先到先得）：
 *   1. 后端已投影的 node.ioPrompt / ioResponse
 *   2. 老口径 graph.node.input / graph.node.output
 *   3. 受治理口径 ai.io.prompt / ai.io.response
 *   4. GenAI 标准 gen_ai.input.messages / gen_ai.output.messages
 *   5. ★Dify CE 1.17.x 的 input.value / output.value（73 §1a；不认则 Dify 正文整页空）
 * 所有路径都只取「原始文本」，脱敏/截断仍由 projectIo 统一处理。
 */
function pickSpanIo(node, attributes, keyPrompt, keyAlt) {
  const isInput = keyPrompt === 'ioPrompt';
  return firstNonBlank(
    node[keyPrompt],
    attributes[keyAlt],
    attributes[isInput ? 'ai.io.prompt' : 'ai.io.response'],
    attributes[isInput ? 'gen_ai.input.messages' : 'gen_ai.output.messages'],
    attributes[isInput ? 'input.value' : 'output.value'],
  );
}

function projectSpanIo(node, attributes, isInput, ioOpts) {
  const canonical = firstNonBlank(node[isInput ? 'ioPrompt' : 'ioResponse'],
    attributes[isInput ? 'graph.node.input' : 'graph.node.output'],
    attributes[isInput ? 'ai.io.prompt' : 'ai.io.response']);
  if (canonical) return withMessages(projectIo(canonical, ioOpts));
  const standardMessage = firstNonBlank(attributes[isInput ? 'gen_ai.input.messages' : 'gen_ai.output.messages']);
  const message = firstNonBlank(standardMessage, attributes[isInput ? 'gen_ai.prompt' : 'gen_ai.completion']);
  if (message) {
    const projected = projectJiuwenMessage(message, attributes, !isInput);
    const io = projectIo(projected.text, ioOpts);
    io.valueStatus = projected.valueStatus;
    io.valueFormat = projected.valueFormat;
    // Undeclared non-Jiuwen JSON retains the existing generic display; invalid Jiuwen never upgrades.
    const stamped = attributes['obs.identity.mapping_profile'] === 'openjiuwen-v1';
    if (projected.valueStatus === 'PARSED' || (projected.valueStatus === 'UNDECLARED' && !stamped && standardMessage)) return withMessages(io);
    io.msgs = null;
    return io;
  }
  return withMessages(projectIo(pickSpanIo(node, attributes, isInput ? 'ioPrompt' : 'ioResponse',
    isInput ? 'graph.node.input' : 'graph.node.output'), ioOpts));
}

function firstNonBlank(...values) {
  for (const v of values) {
    if (v != null && String(v).trim() !== '') return String(v);
  }
  return null;
}

/**
 * 解析 ai.io.prompt（ObsChatModel.promptToText 格式：逐行 "[SYSTEM]/[USER]/[ASSISTANT]/[TOOL] 内容"）
 * 为消息序列 → 输入页签分区：
 * - SYSTEM 系统提示词
 * - 历史对话（报文角色 USER / ASSISTANT / TOOL；ai.io.prompt 没有名为 CONTEXT 的字段）
 * - 当前输入（最后一条 USER）
 * 无 ROLE 前缀的纯文本 → null（回退单卡展示）。
 */
export function parsePromptMessages(rawText) {
  if (rawText == null) return null;
  const text = String(rawText).replace(/\r\n/g, '\n').replace(/\r/g, '\n');
  const fromGenAiJson = genAiMessagesAsRoleText(text);
  const source = fromGenAiJson || text;
  if (!/^\[(SYSTEM|USER|ASSISTANT|AI|TOOL|FUNCTION|MODEL)\]/im.test(source)) return null;
  const messages = [];
  const lines = source.split('\n');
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
  const nonempty = messages.filter((m) => m.text != null && String(m.text).trim() !== '');
  if (nonempty.length === 0) return null;

  // ReactAgent 常把 instruction 再塞一条 USER；提到 SYSTEM，避免「当前输入」变成专家提示词。
  for (let i = nonempty.length - 1; i >= 0; i -= 1) {
    if (nonempty[i].role === 'USER' && looksLikeAgentInstruction(nonempty[i].text)) {
      nonempty[i] = { ...nonempty[i], role: 'SYSTEM' };
    }
  }

  // 旧 trace：同一条 USER 把原问和【对话历史】粘在一起。拆开后原问才是当前输入。
  const expanded = [];
  for (const m of nonempty) {
    if (m.role === 'USER') {
      const raw = String(m.text);
      const idx = raw.indexOf('【对话历史】');
      if (idx > 0) {
        const query = raw.slice(0, idx).trim();
        const hist = raw.slice(idx).trim();
        if (hist) expanded.push({ role: 'USER', text: hist });
        if (query) expanded.push({ role: 'USER', text: query });
        continue;
      }
    }
    expanded.push(m);
  }

  // 空/空白不进分区；CONTEXT 去掉与当前 USER 同文的历史 USER
  const lastUserIdx = expanded.map((m) => m.role).lastIndexOf('USER');
  const current = lastUserIdx >= 0 ? [expanded[lastUserIdx]] : [];
  const currentText = current[0] ? String(current[0].text).trim() : '';
  const system = expanded.filter((m) => m.role === 'SYSTEM');
  const history = expanded.filter((m, i) => {
    if (m.role === 'SYSTEM') return false;
    if (i === lastUserIdx) return false;
    if (m.role === 'USER' && String(m.text).trim() === currentText) return false;
    return true;
  });
  return { system, history, current };
}

/** GenAI JSON messages (`gen_ai.input.messages`) → the same `[ROLE] text` lines the role parser already understands. */
function genAiMessagesAsRoleText(text) {
  const trimmed = String(text || '').trim();
  if (!trimmed.startsWith('[') && !trimmed.startsWith('{')) return null;
  let parsed;
  try {
    parsed = JSON.parse(trimmed);
  } catch {
    return null;
  }
  const list = Array.isArray(parsed)
    ? parsed
    : (parsed && Array.isArray(parsed.messages) ? parsed.messages : null);
  if (!list || list.length === 0) return null;
  const lines = [];
  for (const item of list) {
    if (!item || typeof item !== 'object') continue;
    const role = genAiRole(item.role || item.type);
    const body = genAiContent(item);
    if (!role || !String(body).trim()) continue;
    lines.push(`[${role}] ${String(body).trim()}`);
  }
  return lines.length ? lines.join('\n') : null;
}

function genAiRole(role) {
  switch (String(role || '').trim().toLowerCase()) {
    case 'system': return 'SYSTEM';
    case 'user':
    case 'human': return 'USER';
    case 'assistant':
    case 'ai':
    case 'model': return 'ASSISTANT';
    case 'tool':
    case 'function': return 'TOOL';
    default: return null;
  }
}

function genAiContent(item) {
  if (typeof item.content === 'string') return item.content;
  if (typeof item.text === 'string') return item.text;
  const parts = Array.isArray(item.content) ? item.content : (Array.isArray(item.parts) ? item.parts : null);
  if (!parts) return '';
  return parts.map((part) => {
    if (typeof part === 'string') return part;
    if (part && typeof part === 'object') return part.text || part.content || '';
    return '';
  }).filter(Boolean).join('\n');
}

function looksLikeAgentInstruction(text) {
  const t = String(text || '').trim();
  if (t.length < 24) return false;
  return (t.startsWith('你是') && (t.includes('专家') || t.includes('助手') || t.includes('分析师')))
    || t.startsWith('You are')
    || t.includes('## Skills System');
}

/** 历史对话 → 轮次（问/答），与 SYSTEM、当前 USER 分区区分。 */
export function pairContextTurns(history) {
  const turns = [];
  const list = Array.isArray(history) ? history : [];
  let i = 0;
  while (i < list.length) {
    const m = list[i];
    if (!m) { i += 1; continue; }
    if (m.role === 'USER') {
      const nxt = list[i + 1];
      const a = nxt && nxt.role === 'ASSISTANT' ? nxt : null;
      turns.push({ n: turns.length + 1, q: m, a });
      i += a ? 2 : 1;
      continue;
    }
    if (m.role === 'ASSISTANT') {
      turns.push({ n: turns.length + 1, q: null, a: m });
      i += 1;
      continue;
    }
    i += 1;
  }
  return turns;
}

function readModelName(value) {
  const name = typeof value === 'string' ? value.trim() : '';
  return name && !/^(?:unknown|n\/?a|none|null|undefined|—|-)$/i.test(name) ? name : null;
}

function llmModelName(attributes, ...operationNames) {
  for (const key of ['gen_ai.response.model', 'gen_ai.request.model', 'model.name']) {
    const name = readModelName(attributes[key]);
    if (name && !/(?:^|-)LLM:/i.test(name)) return name;
  }
  // Legacy SpanNodeVO duplicates the raw operation in agentName. Display aliases are not model evidence.
  for (const operation of operationNames) {
    const name = readModelName(/(?:^|-)LLM:\s*(\S+)\s*$/i.exec(String(operation || ''))?.[1]);
    if (name) return name;
  }
  return null;
}

/** 结构树/对象头 LLM 展示名：去掉 `{caller}-LLM:`，只留模型。 */
export function displayLlmTitle(title, attributes = {}) {
  return llmModelName(attributes, title) || String(title || '');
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
        // Separate parents and separated visits of the same node are not one loop group.
        const grpKey = `grp:${JSON.stringify([span.parentId || null, span.nodeId, span.id])}`;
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
function flattenTree(nodes, startMap, parentId, depth, acc, traceStartEpochMs, seen, ioOpts) {
  for (const node of nodes || []) {
    // 重路由场景同一 span 可能在树中复用出现 —— 按 spanId 去重（保留首次，跳过重复子树）
    if (seen.has(node.spanId)) continue;
    if (node.spanId != null) seen.add(node.spanId);
    const attributes = node.attributes && typeof node.attributes === 'object' ? node.attributes : {};
    const presentation = getSpanPresentation(node);
    const type = (ioOpts.difyWorkflow ? difyTechnicalType(node.operationName) : null)
      || toTvdType(node.spanKind, attributes, node.operationName);
    const model = type === 'llm' ? llmModelName(attributes, node.operationName, node.agentName)
      : attributes['gen_ai.request.model'] || attributes['gen_ai.response.model'] || null;
    const resolvedParentId = parentId != null
      ? parentId
      : (node.parentSpanId && node.parentSpanId !== node.spanId ? node.parentSpanId : null);
    const observed = node.startEpochMs != null && traceStartEpochMs != null && Number.isFinite(Number(node.startEpochMs));
    const s = observed ? Number(node.startEpochMs) - traceStartEpochMs
      : Object.prototype.hasOwnProperty.call(startMap, node.spanId) ? startMap[node.spanId] : null;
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
      parentId: resolvedParentId,
      timingKnown: s != null && node.durationMs != null,
      recordedParent: node.parentSpanId || parentId,
      depth,
      type,
      name: (type === 'llm' && model) || presentation.title,
      operationName: node.operationName || '',
      rawKind: String(node.spanKind || '').toUpperCase(),
      s,
      d: Math.max(0, toNum(node.durationMs)),
      rawDurationMs: node.durationMs == null && ioOpts.difyWorkflow ? null : toNum(node.durationMs),
      durationMissing: ioOpts.difyWorkflow && node.durationMs == null,
      clockSkewReason: node.clockSkewReason || null,
      orphanReason: node.orphanReason || null,
      tok: tokenPair(attributes, node.tokenBreakdown),
      cache: attributes['ai.token.cache'] != null ? toNum(attributes['ai.token.cache']) : null,
      err: isErrSpan(node),
      stream: attributes['gen_ai.response.stream'] === 'true' || ttft != null,
      ttft,
      model,
      nodeId: node.nodeId || (ioOpts.difyWorkflow && attributes['node.id']) || null,
      graphId: node.graphId || attributes['graph.id'] || null,
      graphRunId: node.graphRunId || attributes['graph.run.id'] || null,
      systemKey: node.systemKey || attributes['system.key'] || null,
      grp: null,
      statusCode: String(node.statusCode || node.outcome || 'UNSET').toUpperCase(),
      outcome: String(node.outcome || node.statusCode || 'UNSET').toUpperCase(),
      attributes,
      io: {
        in: projectSpanIo(node, attributes, true, ioOpts),
        out: projectSpanIo(node, attributes, false, ioOpts),
      },
      statusLabel: node.outcome || node.statusCode || null,
      errInfo: node.errorSummary || null,
      children: [],
    };
    acc.push(span);
    flattenTree(node.children, startMap, node.spanId, depth + 1, acc, traceStartEpochMs, seen, ioOpts);
    // children 在 buildTvdTrace 中按 parentId 二次装配
  }
  return acc;
}

/**
 * 主入口：trace → TVD 模型。
 * 返回 { traceId, totalMs, e2eFirstMs, rootId, spans, byId, childrenOf, order,
 *        kindCounts, loopGroups, traceMeta, rootIo, statusCode }
 */
export function buildTvdTrace(trace, opts = {}) {
  if (!trace) return null;
  const difyWorkflow = trace.difyWorkflow === true;
  const ioOpts = { redactUserData: opts.redactUserData === true, difyWorkflow };
  const rawTotal = trace.totalDurationMs ?? trace.durationMs;
  const totalDurationMs = trace.durationStatus !== 'UNAVAILABLE'
    && rawTotal != null && rawTotal !== '' && Number.isFinite(Number(rawTotal)) && Number(rawTotal) >= 0
    ? Number(rawTotal) : null;
  const totalMs = totalDurationMs ?? 0; // geometry only; never render this fallback as a measurement
  // E2E 首响（RUN-003）：只用后端 e2eFirstMs；旧数据无该字段则 null（头部 —），禁止用 LLM TTFT 冒充
  const e2eFirstMs = trace.e2eFirstMs != null ? toNum(trace.e2eFirstMs) : null;
  const traceStartEpochMs = trace.traceStartEpochMs != null ? toNum(trace.traceStartEpochMs) : null;

  // spanId → startOffsetMs（兼容旧版服务端）
  const startMap = {};
  for (const ws of trace.waterfallSpans || []) {
    if (ws && ws.spanId != null && ws.startOffsetMs != null) {
      startMap[ws.spanId] = toNum(ws.startOffsetMs);
    }
  }

  const flat = flattenTree(trace.spanTree || [], startMap, null, 0, [], traceStartEpochMs, new Set(), ioOpts);
  // 重建 children（flattenTree 里占位写法不成立，按 parentId 二次装配）
  const byId = new Map();
  flat.forEach((sp, i) => { sp._ord = i; byId.set(sp.id, sp); });
  for (const sp of flat) {
    // 起点回退：waterfallSpans 未覆盖的 span 继承父起点
    if (sp.s == null) {
      const parent = sp.parentId ? byId.get(sp.parentId) : null;
      sp.s = parent && parent.s != null ? parent.s : 0;
    }
  }
  // Compute before display reparenting. Include recorded transport children hidden by the business view.
  const recorded = new Map(flat.map(sp => [sp.id, sp]));
  for (const node of trace.collectedSpans || []) {
    if (node?.spanId && !recorded.has(node.spanId) && node.startEpochMs != null && traceStartEpochMs != null) {
      recorded.set(node.spanId, { recordedParent: node.parentSpanId, s: node.startEpochMs - traceStartEpochMs,
        d: node.durationMs, clockSkewReason: node.clockSkewReason, timingKnown: node.durationMs != null });
    }
  }
  // Ingest flags both ends of an interval violation. Locate the offending edge
  // before any presentation-only reparenting; preserve the raw timing gate.
  for (const sp of flat) {
    if (sp.clockSkewReason !== 'CLOCK_SKEW_OUT_OF_ORDER') continue;
    const parent = recorded.get(sp.recordedParent);
    if (!parent?.timingKnown || !sp.timingKnown) {
      if (!sp.recordedParent || /^0+$/.test(sp.recordedParent)) sp.parentOverflow = 0;
      continue;
    }
    sp.parentOverflow = Math.max(0, parent.s - sp.s, sp.s + sp.d - parent.s - parent.d);
  }
  const direct = new Map();
  for (const item of recorded.values()) {
    if (!direct.has(item.recordedParent)) direct.set(item.recordedParent, []);
    direct.get(item.recordedParent).push(item);
  }
  for (const sp of flat) sp.coverage = childCoverage(sp, direct.get(sp.id) || []);
  wrapAgentLayers(flat, byId);
  flattenLayerSiblings(flat);
  for (const sp of flat) sp.children = [];
  for (const sp of flat) {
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
  const walkDfs = (list, depth = 0) => {
    for (const sp of list) {
      sp.depth = depth;
      ordered.push(sp);
      if (sp.children.length > 0) {
        childrenOf.set(sp.id, sp.children);
        walkDfs(sp.children, depth + 1);
      }
    }
  };
  walkDfs(roots, 0);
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
  const graphDefinitions = opts.graphDefinitions || null;
  const workflow = workflowProjection(trace);
  let graphDef = workflow ? workflow.definition : parseGraphDefinition(trace.graphDefinition);

  // ROOT 概览的业务原始输入/输出（ioInput/ioOutput 对象或纯文本，均走三层投影）
  const pickIoText = (cardObj, plainText) => {
    if (cardObj && typeof cardObj === 'object' && cardObj.content) return String(cardObj.content);
    return plainText || null;
  };
  const rootIo = {
    in: withMessages(projectIo(pickIoText(trace.ioInput, trace.inputText), ioOpts)),
    out: withMessages(projectIo(pickIoText(trace.ioOutput, trace.outputText), ioOpts)),
  };

  let runCanvas = selectRunCanvas(trace, workflow);
  const businessRuns = Array.isArray(trace.businessRuns) ? trace.businessRuns : [];
  let graphDefinitionMeta = null;
  let graphDefinitionStatus = null;
  const tvd = {
    traceId: trace.traceId,
    difyWorkflow,
    workflowStatus: difyWorkflow ? trace.workflowStatus : null,
    workflowName: difyWorkflow ? difyWorkflowLabel(trace) : null,
    systemKey: trace.systemKey || null,
    fieldEvidence: trace.fieldEvidence || {},
    totalMs,
    totalDurationMs,
    durationReason: trace.durationReason ?? null,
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
    graphDefinitions,
    graphDefinitionMeta,
    graphDefinitionStatus,
    workflowOwnerId: workflow?.ownerId,
    graphDefinitionUnavailableReason: trace.graphDefinitionUnavailableReason || null,
    collectedSpans: Array.isArray(trace.collectedSpans) ? trace.collectedSpans : [],
    businessRuns,
    // 过程子对象只在 includeProcess=true 的详情响应里出现；缺省 null 表示未请求。
    // 组件内存持有，关闭/切换 Trace 时随 tvD 一起释放，不写入任何持久缓存。
    processEvidence: trace.processEvidence && typeof trace.processEvidence === 'object'
      ? trace.processEvidence : null,
    runCanvas,
    routingPath: null,
    occ: executedNodeSequence({ spans }),
    visits: executedNodeVisits({ spans }),
  };

  // Multi-run traces may omit global trace.graphDefinition while each run carries
  // a versioned definitionRef. Resolve the single top-level root run strictly by
  // (systemKey, graphId, contentHash) without guessing or altering multi-root traces.
  if (!workflow && !graphDef && runCanvas !== 'composite' && tvd.graphDefinitionUnavailableReason !== 'SENSITIVE_ID_REDACTED') {
    const topRuns = topLevelGraphRuns(tvd);
    if (topRuns.length === 1) {
      const rootRun = topRuns[0];
      const rootGraphId = strictGraphIdOf(rootRun);
      const rootRunId = graphRunIdOf(rootRun);
      const resolved = resolveGraphDefinitionForRun(rootRun, tvd, rootGraphId, rootRunId);
      if (resolved.def) {
        graphDef = resolved.def;
        tvd.graphDef = resolved.def;
        tvd.graphDefinitionMeta = resolved.meta;
        tvd.graphDefinitionStatus = 'ready';
        if (runCanvas === 'collected' || runCanvas === null) {
          runCanvas = Array.isArray(trace.collectedSpans) ? 'definition' : runCanvas;
          tvd.runCanvas = runCanvas;
        }
      } else if (resolved.status) {
        tvd.graphDefinitionStatus = resolved.status;
        tvd.graphDefinitionMeta = resolved.meta;
      }
    }
  }

  tvd.workflowNodeSpans = collectWorkflowNodeSpans(tvd);
  if (difyWorkflow) decorateDifyWorkflow(tvd, trace);
  const routingPath = !difyWorkflow && !workflow && runCanvas === 'collected' ? selectRoutingPath(trace) : null;
  if (routingPath) {
    tvd.runCanvas = 'routing';
    tvd.routingPath = routingPath;
  }
  return tvd;
}

// Native attempts are direct children of the verified owner and share an exact
// execution-key and node-key pair with the current run. Missing matches stay absent.
function collectWorkflowNodeSpans(tvd) {
  const groups = new Map();
  if (!tvd.workflowOwnerId) return groups;
  const [run] = tvd.businessRuns;
  const rows = new Map();
  for (const row of run?.executions || []) {
    if (!row.executionId || !row.nodeId) continue;
    rows.set(row.executionId, rows.has(row.executionId) ? null : row.nodeId);
  }
  for (const raw of tvd.collectedSpans) {
    const node = raw?.attributes?.['node.id'];
    const execution = raw?.attributes?.['node.execution_id'];
    if (!node || !execution || !raw.spanId || raw.parentSpanId !== tvd.workflowOwnerId
      || rows.get(execution) !== node || (raw.nodeId && raw.nodeId !== node)) continue;
    if (!groups.has(node)) groups.set(node, []);
    groups.get(node).push(raw);
  }
  return groups;
}

function decorateDifyWorkflow(tvd, trace) {
  const [run] = tvd.businessRuns;
  const def = tvd.graphDef;
  const key = tvd.workflowOwnerId && graphDefinitionCacheKey(run?.systemKey, def?.graphId, run?.definitionRef?.contentHash);
  const archived = key ? tvd.graphDefinitions?.[key] : null;
  const suppliedLabels = tvd.workflowOwnerId ? {
    ...trace.nodeLabels,
    ...(archived?.status === 'ready' ? archived.nodeLabels : null),
  } : null;
  const labels = new Map();
  const rawById = new Map(tvd.collectedSpans.map(raw => [raw.spanId, raw]));
  const counters = new Map();
  const addLabel = (id, type, supplied) => {
    const base = typeof supplied === 'string' && supplied.trim() && supplied !== id
      ? localizeDifyArchiveLabel(supplied) || maskSensitiveText(supplied.trim())
      : difyNodeLabel(type);
    const index = (counters.get(base) || 0) + 1;
    counters.set(base, index);
    labels.set(id, index > 1 ? `${base} · ${index}` : base);
  };
  for (const node of def?.nodes || []) {
    const matches = tvd.workflowNodeSpans.get(node.id);
    const type = matches?.[0]?.attributes?.['node.type'];
    const supplied = suppliedLabels && Object.hasOwn(suppliedLabels, node.id) ? suppliedLabels[node.id] : node.label;
    addLabel(node.id, type, supplied);
  }
  // Some observed nodes (for example internal iteration steps) do not appear in the definition.
  for (const [nodeId, raws] of tvd.workflowNodeSpans.entries()) {
    if (!labels.has(nodeId)) addLabel(nodeId, raws[0]?.attributes?.['node.type']);
  }

  if (def && tvd.workflowOwnerId) {
    tvd.graphDef = { ...def, nodes: def.nodes.map(node => ({ ...node, label: labels.get(node.id) })) };
  }
  const names = new Map();
  for (const [node, raws] of tvd.workflowNodeSpans.entries()) {
    for (const raw of raws) names.set(raw.spanId, labels.get(node));
  }

  // The collected fallback is useful even without a business-run binding.
  // Its identities are scoped by the actual parent and node key in the span forest.
  const byParent = new Map();
  const collectedOnly = tvd.collectedSpans.filter(raw => raw?.spanId && !tvd.byId.has(raw.spanId))
    .map(raw => collectedSpanRecord(raw, tvd));
  for (const span of [...tvd.spans, ...collectedOnly]) {
    if (names.has(span.id)) continue;
    const raw = rawById.get(span.id);
    if (span.id === tvd.workflowOwnerId || (span.type === 'graph' && !tvd.workflowOwnerId)) {
      names.set(span.id, tvd.workflowName);
      continue;
    }
    const type = span.attributes?.['node.type'];
    if (span.type !== 'node' && !type) continue;
    const parentId = raw?.parentSpanId ?? span.parentId;
    if (!byParent.has(parentId)) byParent.set(parentId, { labels: new Map(), counts: new Map() });
    const siblings = byParent.get(parentId);
    const id = span.attributes?.['node.id'] || span.nodeId || span.id;
    if (!siblings.labels.has(id)) {
      const base = difyNodeLabel(type);
      const count = (siblings.counts.get(base) || 0) + 1;
      siblings.counts.set(base, count);
      siblings.labels.set(id, count > 1 ? `${base} · ${count}` : base);
    }
    names.set(span.id, siblings.labels.get(id));
  }
  for (const span of tvd.spans) {
    if (names.has(span.id)) span.name = names.get(span.id);
  }
  tvd.difySpanNames = names;
  if (tvd.workflowOwnerId) {
    const executionIds = new Set([...tvd.workflowNodeSpans.values()].flat().map(raw => raw.spanId));
    const scoped = { spans: tvd.spans.filter(span => executionIds.has(span.id)) };
    tvd.occ = executedNodeSequence(scoped);
    tvd.visits = executedNodeVisits(scoped);
  }
}

/** 含子级耗时（selfT，规格 §4.7 拆解）：自身 = 总 - 直接子级时长之和（下限 0）。 */
/** Complement of the union of measured direct-child intervals, clipped to the parent. */
export function childCoverage(parent, children) {
  const valid = sp => sp && sp.timingKnown !== false && Number.isFinite(sp.s) && Number.isFinite(sp.d)
    && sp.d >= 0 && !(sp.rawDurationMs < 0) && !sp.clockSkewReason;
  if (!valid(parent) || !children.every(valid)) return null;
  const ranges = children.map(c => [Math.max(0, c.s - parent.s), Math.min(parent.d, c.s + c.d - parent.s)])
    .filter(([left, right]) => left < right).sort((a, b) => a[0] - b[0]);
  let cursor = 0;
  const gaps = [];
  for (const [left, right] of ranges) {
    if (left > cursor) gaps.push({ start: cursor, duration: left - cursor });
    cursor = Math.max(cursor, right);
  }
  if (cursor < parent.d) gaps.push({ start: cursor, duration: parent.d - cursor });
  return { gaps, childCount: children.length, selfMs: gaps.reduce((sum, g) => sum + g.duration, 0) };
}

export function selfDuration(span, childrenList) {
  if (!span) return 0;
  if ('coverage' in span) return span.coverage?.selfMs ?? null;
  const measured = childCoverage(span, childrenList || []);
  if (measured) return measured.selfMs;
  // Legacy callers passing durations only (no recorded start coordinates).
  if (span.s != null) return null;
  return Math.max(0, span.d - (childrenList || []).reduce((a, c) => a + (c?.d || 0), 0));
}

/** 时间条几何（规格 §4.3）：s/d 相对 Trace E2E；left ≥ -4%、width ≥ 0.2%。 */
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

const AI_CALL_KINDS = ['llm', 'embedding', 'rerank', 'recommendation', 'retrieval', 'mcp', 'tool', 'skill', 'guardrail'];
export const BUSINESS_CHAIN_KINDS = [...MAIN_PATH_KINDS, ...AI_CALL_KINDS];
/** 降级链/拓扑图上被折叠为父节点徽章的系统 kind */
export const FOLDED_KINDS = ['http', 'db', 'gateway'];

function readStringAliases(source, keys) {
  const present = keys.filter((key) => Object.prototype.hasOwnProperty.call(source || {}, key) && source[key] != null);
  if (present.some((key) => typeof source[key] !== 'string')) return { valid: false, value: null };
  const values = [...new Set(present.map((key) => source[key]))];
  return values.length > 1
    ? { valid: false, value: null }
    : { valid: true, value: values[0] ?? null };
}

/**
 * 解析 graph.definition（Agent 端 governed 属性，JSON 字符串）→ 严格校验，
 * 非法/截断返回 null（前端降级，绝不把半截图当拓扑）。
 * 标识支持 graphId / graph_id；若两者并存但冲突则拒用。
 * 形状：{"graphId"|"graph_id","version"?,"nodes":[{"id"}],"edges":[{"from","to"}|{"from","cond":{"值":"目标节点"}}]}
 */
export function parseGraphDefinition(raw) {
  if (!raw || typeof raw !== 'string') return null;
  try {
    const def = JSON.parse(raw);
    if (!def || !Array.isArray(def.nodes) || !Array.isArray(def.edges)) return null;
    const graphIdAliases = readStringAliases(def, ['graphId', 'graph_id']);
    if (!graphIdAliases.valid) return null;
    const nodes = def.nodes
      .filter((n) => n && typeof n.id === 'string' && n.id.trim() !== '')
      .map((n) => ({
        id: n.id,
        label: typeof n.label === 'string' ? n.label : n.id,
        // WF-14: optional sub-graph reference on the definition node; it only ever
        // RESOLVES an already-nested child run to its spawning node - it never
        // creates an edge or promotes the child to a top-level run.
        childGraphId: typeof n.childGraphId === 'string' && n.childGraphId.trim() !== ''
          ? n.childGraphId : undefined,
      }));
    if (nodes.length === 0 || new Set(nodes.map((n) => n.id)).size !== nodes.length) return null;
    const nodeIds = new Set(nodes.map((n) => n.id));
    const edges = [];
    for (const e of def.edges || []) {
      if (!e || typeof e.from !== 'string' || !nodeIds.has(e.from)) continue;
      if (typeof e.to === 'string' && nodeIds.has(e.to)) {
        edges.push({ from: e.from, to: e.to, cond: null });
      } else if (e.cond && typeof e.cond === 'object') {
        const cond = {};
        for (const [value, target] of Object.entries(e.cond)) {
          if (Object.prototype.hasOwnProperty.call(cond, value)) return null;
          if (typeof target === 'string' && nodeIds.has(target)) cond[value] = target;
        }
        if (Object.keys(cond).length > 0) edges.push({ from: e.from, to: null, cond });
      }
    }
    const graphId = graphIdAliases.value;
    const presentation = def.layoutHint === 'wrap-observed'
      ? { wrapObserved: true, name: typeof def.name === 'string' ? maskSensitiveText(def.name) : undefined } : {};
    return { graphId: graphId && graphId.trim() ? graphId : null, nodes, edges, ...presentation };
  } catch (e) {
    return null;
  }
}

function isCollectedGraphRun(span) {
  const kind = String(span?.spanKind || span?.attributes?.['ai.span.kind'] || span?.attributes?.['span.kind'] || span?.type || '').toUpperCase();
  return kind === 'GRAPH_RUN' || kind === 'GRAPH';
}

function inlineDefinitionMatches(raw, graphRun) {
  const parsed = parseGraphDefinition(typeof raw === 'string' ? raw : JSON.stringify(raw));
  if (!parsed) return false;
  let obj = raw;
  if (typeof raw === 'string') {
    try { obj = JSON.parse(raw); } catch (e) { return false; }
  }
  if (!graphRun) return true;
  const spanSystem = graphRun.systemKey;
  if (obj.system && spanSystem && obj.system !== spanSystem) return false;
  const spanGraph = graphRun.graphId || graphRun.attributes?.['graph.id'];
  if (parsed.graphId && spanGraph && parsed.graphId !== spanGraph) return false;
  return true;
}

// The server owns the run-to-workflow match. Never turn an arbitrary root or
// a nearby execution into a graph span, or recover a denied definition inline.
function workflowProjection(trace) {
  const runs = trace?.businessRuns;
  // Legacy bank snapshots also carry a span reference, without native workflow status.
  const spans = trace?.collectedSpans;
  if (!Array.isArray(spans) || !Array.isArray(runs) || !runs.some(r =>
    r?.definitionRef?.spanId != null && r.definitionRef.contentHash
    && (trace.difyWorkflow === true || ['succeeded', 'partial-succeeded'].includes(r.sourceStatus)))) return null;
  const [run] = runs;
  const ownerId = run?.definitionRef?.spanId;
  const unavailable = { definition: null, ownerId: null };
  if (runs.length !== 1 || !run?.runId || !run.systemKey || trace.graphDefinitionUnavailableReason
    || typeof ownerId !== 'string' || !ownerId.trim() || ownerId.startsWith('virt:')
    || (Array.isArray(trace.systemKeys) && trace.systemKeys.some(key => key !== run.systemKey))) return unavailable;
  const owners = spans.filter(s => s?.spanId === ownerId);
  if (owners.length !== 1 || resolveGraphSystemKey(owners[0], trace) !== run.systemKey
    || spans.some(s => s?.systemKey && s.systemKey !== run.systemKey)) return unavailable;
  const definition = parseGraphDefinition(trace.graphDefinition);
  if (!definition || !inlineDefinitionMatches(trace.graphDefinition, owners[0])
    || [owners[0].graphRunId, owners[0].attributes?.['graph.run.id']].some(id => id && id !== run.runId)) return unavailable;
  return { definition, ownerId };
}

/** 运行视图分流：composite / definition / collected。没有 collectedSpans 时返回 null，沿用旧画布。 */
export function selectRunCanvas(trace, workflow = workflowProjection(trace)) {
  if (workflow) return workflow.ownerId ? 'definition' : 'collected';
  if (!trace || !Array.isArray(trace.collectedSpans)) return null;
  const spans = trace.collectedSpans.filter((s) => s && s.spanId && !String(s.spanId).startsWith('virt:'));
  const byId = new Map(spans.map((s) => [s.spanId, s]));
  const hasGraphAncestor = (s) => {
    const seen = new Set([s.spanId]);
    let cur = s.parentSpanId ? byId.get(s.parentSpanId) : null;
    while (cur && !seen.has(cur.spanId)) {
      if (isCollectedGraphRun(cur)) return true;
      seen.add(cur.spanId);
      cur = cur.parentSpanId ? byId.get(cur.parentSpanId) : null;
    }
    return false;
  };
  const top = spans.filter(isCollectedGraphRun).filter((s) => !hasGraphAncestor(s));
  if (top.length >= 2) return 'composite';
  const intent = String(trace.intent || '').toUpperCase();
  if (top.length === 0 && intent === 'ORCHESTRATION') return 'collected';
  const candidates = [];
  if (trace.graphDefinition) candidates.push(trace.graphDefinition);
  for (const span of spans) {
    const raw = span.attributes?.['graph.definition'];
    if (raw) candidates.push(raw);
  }
  const run = top[0] || null;
  if (candidates.some((raw) => inlineDefinitionMatches(raw, run))) {
    return 'definition';
  }
  return 'collected';
}

/** Ordered routing stages observed before a workflow, including early termination. */
function selectRoutingPath(trace) {
  const spans = trace.collectedSpans;
  if (trace.graphDefinitionUnavailableReason || spans.some(isCollectedGraphRun)) return null;
  const byId = new Map(spans.map(span => [span?.spanId, span]));
  if (byId.size !== spans.length || spans.some(span => !span?.spanId || String(span.spanId).startsWith('virt:')
      || (span.parentSpanId && !byId.has(span.parentSpanId)))) return null;
  const roots = spans.filter(span => !span.parentSpanId);
  if (roots.length !== 1) return null;
  const [input] = roots;
  const systems = new Set([trace.systemKey, ...spans.map(span => span.systemKey || span.attributes?.['system.key'])].filter(Boolean));
  if (systems.size > 1 || spans.some(span => String(span.spanKind || '').toUpperCase() === 'GRAPH_NODE')) return null;

  // Explicit orchestration metadata also covers streamed requests behind a gateway.
  // Only order non-overlapping siblings. Never turn concurrent calls into a pipeline.
  if (collectedKind(input) === 'http' && input.attributes?.intent === 'CHAT'
      && spans.some(s => s.attributes?.['ai.orchestration.stage'])) {
    const business = spans.filter(s => !['http', 'gateway'].includes(collectedKind(s)));
    const stages = business.filter(s => s.attributes?.['ai.orchestration.stage']
      || (collectedKind(s) === 'llm' && s.attributes?.['ai.control.layer'] === 'CHAT'));
    const ids = new Set(stages.map(s => s.spanId));
    const llmCalls = business.filter(s => !ids.has(s.spanId) && ids.has(s.parentSpanId) && collectedKind(s) === 'llm');
    const parentId = stages[0]?.parentSpanId;
    let ancestor = byId.get(parentId);
    const seen = new Set();
    while (ancestor && ancestor !== input && !seen.has(ancestor) && ['http', 'gateway'].includes(collectedKind(ancestor))) {
      seen.add(ancestor);
      ancestor = byId.get(ancestor.parentSpanId);
    }
    stages.sort((a, b) => a.startEpochMs - b.startEpochMs);
    if (ancestor === input && stages.length >= 2 && stages.length + llmCalls.length === business.length
        && systems.size <= 1 && !spans.some(isErrSpan)
        && stages.every((s, i) => s.parentSpanId === parentId && Number.isFinite(s.startEpochMs)
          && (!i || s.startEpochMs >= stages[i-1].startEpochMs + stages[i-1].durationMs - 1))) {
      return { input, stages, llmCalls, handoff: false };
    }
  }
  if (collectedKind(input) !== 'http' || !/^(?:workflow\.input|(?:https?\s+)?(?:POST\s+)?\/api\/bank\/chat)$/i.test(input.operationName || '')) return null;
  const children = spans.filter(span => span.parentSpanId === input.spanId);
  // A second domain decision may follow a failed slot continuation. Preserve both span identities.
  const fallback = children.find(s => s.attributes?.['routing.mode'] === 'slot_fill') && children.find(span => span.operationName === 'L0-DomainRouter'
    && span.attributes?.['routing.mode'] === 'llm_fallback');
  const primary = children.filter(span => span !== fallback);
  const childrenByName = new Map(primary.map(span => [span.operationName, span]));
  if (childrenByName.size !== primary.length) return null;
  const domain = childrenByName.get('L0-DomainRouter');
  const context = childrenByName.get('L1-ContextRouter');
  const subgraph = childrenByName.get('L1-SubGraphRouter');
  const chat = childrenByName.get('L1-ChatService');
  const decision = (span, key) => span?.attributes?.[key] || span?.attributes?.intent;
  if (!domain) return null;
  const routeDomain = decision(fallback || domain, 'routing.domain');
  const contextDecision = decision(context, 'routing.decision');
  // These are siblings in OTLP. Only connect known stages with consistent
  // decisions and timing. A failed decision still represents an executed stage.
  const precheck = children.find(s => collectedKind(s) === 'skill'
    && s.attributes?.['ai.orchestration.stage'] === 'PRECHECK');
  const continuation = children.length === (precheck ? 3 : 2) && contextDecision === 'FOLLOW';
  const stopped = children.length === 3 && contextDecision === 'SWITCH' && subgraph
    && (decision(subgraph, 'routing.intent') === 'UNKNOWN' || isErrSpan(subgraph));
  if (!fallback && routeDomain && (continuation || stopped)) {
    const stages = continuation ? [domain, context, ...(precheck ? [precheck] : [])] : [domain, context, subgraph];
    if (stages.every((s, i) => (s === precheck || collectedKind(s) === 'agent') && Number.isFinite(s.startEpochMs)
        && (!i || s.startEpochMs >= stages[i-1].startEpochMs + stages[i-1].durationMs - 1))) {
      const ids = new Set(stages.map(s => s.spanId));
      const llmCalls = spans.filter(s => ids.has(s.parentSpanId) && collectedKind(s) === 'llm');
      return { input, stages, llmCalls, handoff: false };
    }
  }
  if (routeDomain !== 'CHAT') return null;

  const handoffHandler = chat?.attributes?.['routing.mode'] === 'keyword_handoff';
  const unresolved = decision(subgraph, 'routing.intent') === 'UNKNOWN';
  let stages;
  if (children.length === 1 && !fallback && spans.some(s => s.parentSpanId === domain.spanId
      && collectedKind(s) === 'llm' && !isErrSpan(s)
      && (s.attributes?.['ai.io.response'] || Number(s.attributes?.['ai.token.output']) > 0))) {
    stages = [domain];
  } else if (fallback) {
    stages = [domain, context, subgraph, fallback];
    if (children.length !== 4 || domain.attributes?.['routing.mode'] !== 'slot_fill'
        || decision(context, 'routing.decision') !== 'SWITCH' || !unresolved
        || !stages.every((stage, i) => Number.isFinite(stage.startEpochMs)
          && (!i || stage.startEpochMs >= stages[i - 1].startEpochMs))
        || fallback.startEpochMs < subgraph.startEpochMs + subgraph.durationMs - 1) return null;
  } else if (handoffHandler && children.length === 2) {
    stages = [domain, chat];
  } else if (children.length === (handoffHandler ? 4 : 3) && decision(context, 'routing.decision') === 'SWITCH'
      && subgraph && (handoffHandler || input.attributes?.intent === 'CHAT'
        || (unresolved && input.attributes?.intent === 'UNSUPPORTED'))) {
    stages = handoffHandler ? [domain, context, subgraph, chat] : [domain, context, subgraph];
  } else {
    return null;
  }
  const stageIds = new Set(stages.map(span => span.spanId));
  const llmCalls = spans.filter(span => stageIds.has(span.parentSpanId) && collectedKind(span) === 'llm');
  if (stages.some(span => isErrSpan(span) || collectedKind(span) !== 'agent')) return null;
  const handoff = handoffHandler || ['HUMAN_SERVICE', 'TRANSFER_TO_HUMAN'].includes(subgraph?.attributes?.['routing.intent']);
  return { input, stages, llmCalls, handoff };
}

/** 已采集调用：只连原始 parentSpanId，孤儿并排，不补时间边。 */
function hasCollectedParentReference(parent) {
  return typeof parent === 'string' && parent.trim() !== '' && !/^0+$/.test(parent.trim());
}

function collectedKind(span) {
  const kind = String(span?.spanKind || span?.attributes?.['ai.span.kind'] || '').toUpperCase();
  if (kind === 'SERVER' || kind === 'CLIENT') return 'http';
  const type = toTvdType(kind, span?.attributes || {}, span?.operationName);
  if (type !== 'other') return type;
  return kind.includes('LLM') ? 'llm' : 'node';
}

export function layoutCollectedForest(spans, tvd) {
  const incoming = (spans || []).filter((s) => s && s.spanId && !String(s.spanId).startsWith('virt:'));
  const nodes = [];
  const conflicts = [];
  const seenIds = new Set();
  for (const span of incoming) {
    if (seenIds.has(span.spanId)) {
      conflicts.push({ spanId: span.spanId, reason: 'duplicate-span-id' });
      continue;
    }
    seenIds.add(span.spanId);
    nodes.push(span);
  }
  const ids = new Set(nodes.map((s) => s.spanId));
  const children = new Map();
  const roots = [];
  for (const span of nodes) {
    const parent = span.parentSpanId;
    if (hasCollectedParentReference(parent) && parent !== span.spanId && ids.has(parent)) {
      if (!children.has(parent)) children.set(parent, []);
      children.get(parent).push(span);
    } else {
      roots.push(span);
    }
  }
  const placed = [];
  const edges = [];
  const seen = new Set();
  // Preorder keeps child subtrees contiguous. A stack also handles deep call chains.
  for (const root of [...roots, ...nodes]) {
    if (seen.has(root.spanId)) continue;
    const stack = [{ span: root }];
    while (stack.length) {
      const { span, parent } = stack.pop();
      if (seen.has(span.spanId)) continue;
      seen.add(span.spanId);
      if (parent) edges.push({ from: parent, to: span.spanId });
      const record = collectedSpanRecord(span, tvd);
      const attrs = record.attributes;
      if (span.spanKind === 'GRAPH_RUN') record.type = 'graph';
      record.err = record.status === 'ERROR';
      const label = tvd?.difySpanNames?.get(record.id)
        || (record.type === 'node' && attrs['graph.node.name'])
        || (record.type === 'graph' && attrs['graph.name']) || record.nodeId || record.name;
      placed.push({
        defNode: { id: span.spanId, label: maskSensitiveText(String(label)) }, span: record,
        executed: true, isRouter: false, folded: [], loopCount: 1, llmBranches: [], nested: [],
        unresolvedParent: hasCollectedParentReference(span.parentSpanId) && !ids.has(span.parentSpanId),
        idx: placed.length,
      });
      const kids = children.get(span.spanId) || [];
      for (let i = kids.length - 1; i >= 0; i--) stack.push({ span: kids[i], parent: span.spanId });
    }
  }
  return { nodes: placed, edges, conflicts };
}

export function collectedSpanRecord(raw, tvd) {
  if (!raw || !raw.spanId) return null;
  const attributes = raw.attributes || {};
  const type = tvd?.difyWorkflow
    ? difyTechnicalType(raw.operationName) || toTvdType(raw.spanKind, attributes, raw.operationName)
    : collectedKind(raw);
  const model = type === 'llm' ? llmModelName(attributes, raw.operationName, raw.agentName) : null;
  return {
    id: raw.spanId,
    parentId: raw.parentSpanId || null,
    err: isErrSpan(raw),
    orphanReason: raw.orphanReason || null,
    name: tvd?.difySpanNames?.get(raw.spanId) || model || raw.operationName || raw.spanId,
    type,
    model,
    status: raw.statusCode || 'UNSET',
    statusCode: raw.statusCode || 'UNSET',
    d: Math.max(0, raw.durationMs ?? 0),
    rawDurationMs: raw.durationMs ?? null,
    durationMissing: raw.durationMs == null,
    s: 0,
    io: { in: null, out: null },
    attributes: raw.attributes || {},
    nodeId: raw.nodeId || (tvd?.difyWorkflow && attributes['node.id']) || null,
    children: [],
  };
}

/**
 * 执行占用序列（occ）：本次 Run 实际执行的节点 id，按起点时序去重。
 * 由 type==='node' 的 span（nodeId 非空）推导。
 */
export function executedNodeSequence(tvd) {
  const found = [];
  const seen = new Set();
  for (const sp of tvd.spans) {
    if (sp.type === 'node' && sp.nodeId && !seen.has(sp.nodeId)) {
      seen.add(sp.nodeId);
      found.push(sp);
    }
  }
  found.sort(compareObservedSpanOrder);
  return found.map((sp) => sp.nodeId);
}

/** 含循环的访问序：同 nodeId 多次进入都保留，供条件边命中。 */
export function executedNodeVisits(tvd) {
  const found = [];
  for (const sp of tvd.spans) {
    if (sp.type === 'node' && sp.nodeId) found.push(sp);
  }
  found.sort(compareObservedSpanOrder);
  return found.map((sp) => sp.nodeId);
}

/** 相邻访问：from 的下一次就是 to（循环里 paramRouter 可出现多次）。 */
export function adjacentVisitHit(fromId, toId, visits) {
  if (!fromId || !toId || !Array.isArray(visits)) return false;
  for (let i = 0; i + 1 < visits.length; i += 1) {
    if (visits[i] === fromId && visits[i + 1] === toId) return true;
  }
  return false;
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
    if (!MAIN_PATH_KINDS.includes(sp.type)) continue;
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

/** 运行视图水平主路径（与 buildBusinessChain 同口径：仅 agent/graph/node）。 */
export function buildMainPathChain(tvd) {
  return buildBusinessChain(tvd);
}

/** 节点附属的 AI 调用，不进水平主链。 */
export function llmSatellitesOf(span) {
  if (!span || !Array.isArray(span.children)) return [];
  return span.children.filter((c) => AI_CALL_KINDS.includes(c.type));
}

// 仅补充当前画布未挂接的真实调用。子图在逐层下钻时自行展示，不把父子关系推断成业务转移。
export function unplacedAiCalls(tvd, items) {
  const shown = new Set();
  for (const item of items) {
    if (item.span) shown.add(item.span.id);
    for (const call of item.llmBranches || []) shown.add(call.id);
  }
  return (tvd.spans || []).filter((span) => {
    if (!AI_CALL_KINDS.includes(span.type) || !span.id || span.id.startsWith('virt:') || shown.has(span.id)) return false;
    const owner = nearestGraphRun(span, tvd);
    if (owner && isNestedGraphRun(owner, tvd)) return false;
    shown.add(span.id);
    return true;
  });
}

export const TREE_ROW_PX = 38;
export const TREE_ROW_COMPACT_PX = 27;
export const TREE_HEADER_PX = 80;

/** 以 38px 口径判定是否紧凑，避免 27↔38 振荡。 */
export function shouldCompactTree(rowCount, viewportHeight, headerPx = TREE_HEADER_PX) {
  if (!rowCount || !viewportHeight) return false;
  return rowCount * TREE_ROW_PX + headerPx > viewportHeight;
}

export function ioEmptyReason(span, tone = 'in') {
  const side = tone === 'in' ? '输入' : '输出';
  const status = span?.attributes?.[tone === 'in' ? 'ai.io.input.status' : 'ai.io.output.status'];
  const messages = { disabled: '采集已关闭', redacted: '内容已脱敏隐藏', not_applicable: '此节点无适用的 IO',
    empty: '采集内容为空', no_change: '状态摘要无变化', not_collected: '未采集到内容' };
  if (Object.hasOwn(messages, status)) return messages[status];
  if (['recommendation', 'embedding', 'rerank'].includes(span?.type))
    return tone === 'in' ? '未采集辅助模型输入摘要' : '未采集辅助模型输出摘要';
  if (span?.type === 'skill') return tone === 'in' ? '本次未采集 Skill 输入' : '本次未采集 Skill 输出';
  if (span?.type === 'http') return tone === 'in' ? '未采集 HTTP 请求体' : '未采集 HTTP 响应体';
  const errType = span && span.attributes ? span.attributes['error.type'] : null;
  if (span && span.type === 'llm' && tone === 'out' && errType === 'empty_response') {
    return '模型没有返回文本（error.type=empty_response）。ReAct 调工具的那一轮正文常为空；若结构树随后有 L2 子图，说明工具已执行，不是采集漏了。';
  }
  if (span && span.type === 'node') {
    return `该图节点未采集到状态${side}（无对应的 graph.node.input/output）`;
  }
  if (span && span.type === 'agent' && /^L2-/.test(String(span.name || ''))) {
    return `L2 层信封，${side}在子图节点或 LLM 上`;
  }
  if (span && span.type === 'retrieval') {
    return `无${side}内容（旧 trace 未采集 RAG 查询/文档，或治理开关关闭）`;
  }
  if (span && (span.type === 'llm' || span.type === 'embedding' || span.type === 'agent')) {
    return `无${side}内容（采集未包含 prompt/completion，或本 span 无 IO）`;
  }
  return `无${side}内容（非 LLM / 图节点 span）`;
}

/**
 * RAG I/O 文本（[QUERY] / [DOC n] / [EMPTY] / [ERROR]）→ 详情卡分区。
 * 无法识别时返回 null，回退普通消息卡。
 */
export function parseRagIo(rawText) {
  if (rawText == null) return null;
  const text = String(rawText).replace(/\r\n/g, '\n').replace(/\r/g, '\n').trim();
  if (!text) return null;
  if (!/^\[(QUERY|DOC \d+|EMPTY|ERROR)\]/m.test(text)) return null;
  const queryMatch = text.match(/^\[QUERY\]\s?(.*)$/m);
  const emptyMatch = text.match(/^\[EMPTY\]\s?(.*)$/m);
  const errorMatch = text.match(/^\[ERROR\]\s?(.*)$/m);
  const meta = {};
  for (const line of text.split('\n')) {
    const m = line.match(/^(index|top_k|retriever|reranker|candidates):\s*(.*)$/);
    if (m) meta[m[1]] = m[2].trim();
  }
  const docs = [];
  const docRe = /\[DOC (\d+)\]([^\n]*)\n?([\s\S]*?)(?=\n\[DOC \d+\]|\n\[EMPTY\]|\n\[ERROR\]|$)/g;
  let dm;
  while ((dm = docRe.exec(text)) != null) {
    const head = String(dm[2] || '').trim();
    const fields = {};
    for (const part of head.split(/\s+/)) {
      const kv = part.match(/^([a-z_]+)=(.*)$/i);
      if (kv) fields[kv[1]] = kv[2];
    }
    docs.push({
      n: Number(dm[1]),
      score: fields.score || null,
      match: fields.match || null,
      id: fields.id || null,
      name: fields.name || null,
      content: String(dm[3] || '').trim(),
    });
  }
  return {
    query: queryMatch ? String(queryMatch[1] || '').trim() : null,
    meta,
    docs,
    empty: emptyMatch ? String(emptyMatch[1] || '未召回文档').trim() : null,
    error: errorMatch ? String(errorMatch[1] || 'Error').trim() : null,
  };
}

export function routerLayerLabel(layer) {
  const s = String(layer || '');
  const m = s.match(/^L(\d+)/i);
  return m ? `L${m[1]}` : s;
}

function isHttpLike(span) {
  if (!span) return false;
  if (span.type === 'http') return true;
  const raw = String(span.rawKind || '').toUpperCase();
  if (raw === 'HTTP' || raw === 'SERVER') return true;
  return /^(HTTP\s|POST |GET |PUT |DELETE )/i.test(span.name || '');
}

function existingRouterSibling(spans, parentId, llmId, layer) {
  return spans.find((sp) => {
    if (sp.id === llmId || sp.parentId !== parentId) return false;
    const fromAttr = sp.attributes && sp.attributes['agent.layer'];
    const fromName = String(sp.name || '').match(/agent\.router\s+(\S+)/i);
    const newName = String(sp.name || '').match(/^(L\d+)-(\S+)/);
    const spLayer = routerLayerLabel(fromAttr || (fromName ? fromName[1] : (newName ? newName[1] : '')));
    const isRouter = sp.type === 'agent'
      || /^agent\.router/i.test(sp.name || '')
      || /^(L\d+)-(DomainRouter|ContextRouter|SubGraphRouter|ChatService)$/i.test(sp.name || '');
    return isRouter && spLayer === layer;
  });
}

export function routerSpanName(layerRaw, agentName) {
  const layer = routerLayerLabel(layerRaw);
  const name = agentName || defaultRouterAgentName(layerRaw);
  return `${layer}-${name}`;
}

function defaultRouterAgentName(layerRaw) {
  const s = String(layerRaw || '');
  if (/L1-LLM2/i.test(s)) return 'SubGraphRouter';
  if (/L1-LLM1/i.test(s) || /^L1/i.test(s)) return 'ContextRouter';
  return 'DomainRouter';
}

/**
 * 旧 trace 兜底：LLM 挂在 HTTP 下且带 agent.layer → 虚拟父 L0-DomainRouter / L1-ContextRouter / L1-SubGraphRouter；
 * 若已有 sibling（含旧名 agent.router L0/L1）则把 LLM 挂过去。
 */
function isWrappableRouterLayer(layerRaw) {
  const layer = routerLayerLabel(layerRaw);
  return layer === 'L0' || layer === 'L1';
}

function looksLikeModelAgentName(name, attributes = {}) {
  const raw = String(name || '').trim();
  if (!raw) return true;
  if (raw === 'LLM' || raw === 'unknown' || raw === 'UNKNOWN') return true;
  const model = attributes['gen_ai.request.model'] || attributes['gen_ai.response.model'] || attributes['model.name'];
  if (model && raw === String(model)) return true;
  return /^(qwen|gpt-|glm-|deepseek|llama|moonshot)/i.test(raw);
}

export function wrapAgentLayers(spans, byId) {
  if (!Array.isArray(spans) || spans.length === 0) return spans;
  const index = byId || new Map(spans.map((sp) => [sp.id, sp]));
  const virtuals = [];
  for (const llm of [...spans]) {
    if (llm.type !== 'llm') continue;
    const layerRaw = llm.attributes && llm.attributes['agent.layer'];
    if (!layerRaw) continue;
    const parent = llm.parentId ? index.get(llm.parentId) : null;
    if (!isHttpLike(parent)) continue;
    const layer = routerLayerLabel(layerRaw);
    const existing = existingRouterSibling(spans, parent.id, llm.id, layer);
    if (existing) {
      llm.parentId = existing.id;
      continue;
    }
    // 只给 L0/L1 路由层补虚拟父。ModelConfig 兜底 layer=LLM、name=模型名 时不要伪造 Agent。
    if (!isWrappableRouterLayer(layerRaw)) continue;
    const attrName = llm.attributes && llm.attributes['agent.name'];
    const agentName = looksLikeModelAgentName(attrName, llm.attributes || {})
      ? defaultRouterAgentName(layerRaw)
      : (attrName || defaultRouterAgentName(layerRaw));
    const virtName = routerSpanName(layerRaw, agentName);
    const virtId = `virt:${virtName}:${llm.id}`;
    const virt = {
      id: virtId,
      parentId: parent.id,
      depth: (parent.depth || 0) + 1,
      type: 'agent',
      name: virtName,
      rawKind: 'AGENT',
      s: llm.s,
      d: llm.d,
      tok: null,
      cache: null,
      err: !!llm.err,
      stream: false,
      ttft: null,
      model: null,
      nodeId: null,
      grp: null,
      statusCode: 'OK',
      outcome: 'OK',
      attributes: {
        'agent.layer': layerRaw,
        'agent.name': agentName,
        'virt.wrap': 'true',
      },
      io: { in: null, out: null },
      statusLabel: 'OK',
      children: [],
      _ord: llm._ord,
    };
    virtuals.push(virt);
    index.set(virtId, virt);
    llm.parentId = virtId;
  }
  for (const virt of virtuals) spans.push(virt);
  return spans;
}

function spanLayerNames(span) {
  if (!span) return [];
  const out = [];
  if (span.operationName) out.push(String(span.operationName));
  if (span.name && span.name !== span.operationName) out.push(String(span.name));
  return out;
}

function isL0Entry(span) {
  return spanLayerNames(span).some((name) => /^L0-DomainRouter$/i.test(name) || /^agent\.router\s+L0/i.test(name));
}

function isHoistableLayerEntry(span, byId) {
  if (!span) return false;
  if (span.type === 'graph') {
    return !spanAncestors(span, byId).some((a) => a.type === 'graph');
  }
  return spanLayerNames(span).some((name) => (
    /^(L1)-(ContextRouter|SubGraphRouter|ChatService|OrchDecomposer)$/i.test(name)
    || /^agent\.router\s+L1/i.test(name)
  ));
}

export function isLayerEntrySpan(span) {
  if (!span || span.type !== 'agent') return false;
  return spanLayerNames(span).some((name) => (
    /^L0-DomainRouter$/i.test(name)
    || /^(L1)-(ContextRouter|SubGraphRouter|ChatService|OrchDecomposer)$/i.test(name)
    || /^agent\.router\s+L[01]/i.test(name)
  ));
}

/** 仅业务步骤时保留的 E2E 帽：HTTP POST /api/bank/chat */
export function isChatHttpHat(span) {
  return !!span && span.type === 'http' && /\/api\/bank\/chat/i.test(String(span.name || ''));
}

/** 瀑布首行 / 路径 START / 默认 ROOT / 首个 GRAPH_RUN：展示整条 Trace 的墙钟时间。 */
export function isTraceOverviewSpan(span, tvd) {
  if (!span || !tvd) return false;
  if (span.id === tvd.rootId) return true;
  if (span.type === 'http') return !span.recordedParent && tvd.order?.[0] === span.id;
  if (Array.isArray(tvd.order) && tvd.order[0] === span.id) return true;
  if (span.type === 'graph') {
    const first = (tvd.spans || []).find((s) => s.type === 'graph');
    return !!(first && first.id === span.id);
  }
  return false;
}

/** 路径图 START 绑定的概览对象：优先首个 GRAPH_RUN，否则 ROOT。多图/编排绑 HTTP 帽。 */
export function graphOverviewSpan(tvd) {
  if (!tvd) return null;
  if (tvd.workflowOwnerId) {
    return tvd.byId.get(tvd.workflowOwnerId)
      || collectedSpanRecord(tvd.collectedSpans.find(span => span?.spanId === tvd.workflowOwnerId), tvd);
  }
  if (isCompositeRunPath(tvd)) {
    const hat = (tvd.spans || []).find(isChatHttpHat);
    if (hat) return hat;
    if (tvd.rootId && tvd.byId) return tvd.byId.get(tvd.rootId);
  }
  const run = (tvd.spans || []).find((s) => s.type === 'graph');
  if (run) return run;
  return tvd.rootId && tvd.byId ? tvd.byId.get(tvd.rootId) : null;
}

/**
 * 墙钟窗口。概览用 Trace 起止；其它 span 用自身相对起点 + 时长。
 * 缺 traceStartEpochMs 时返回 null（不展示 epoch 数字）。
 */
export function wallClockWindow(tvd, span) {
  const origin = tvd && tvd.traceStartEpochMs != null ? Number(tvd.traceStartEpochMs) : NaN;
  if (!Number.isFinite(origin)) return null;
  const overview = isTraceOverviewSpan(span, tvd);
  if (!overview && span?.timingKnown === false) return null;
  const negative = span && Number.isFinite(span.rawDurationMs) && span.rawDurationMs < 0;
  const startMs = overview && !negative ? origin : origin + ((span && span.s) || 0);
  const durationMs = negative ? span.rawDurationMs : overview
    ? Math.max(0, tvd.totalMs || (span && span.d) || 0)
    : Math.max(0, (span && span.d) || 0);
  return { startMs, endMs: startMs + durationMs, durationMs, overview };
}

/**
 * L0 keep-open 时 duration = 整轮。展示用「下一层入口开始 − L0 开始」，
 * 即真实路由耗时（含本层 LLM）。新流量 L0 已在 route() 结束，d 本身就是该值。
 */
export function l0ProcessingMs(span, tvd) {
  if (!span) return 0;
  if (!isL0Entry(span)) return span.d || 0;
  const others = (tvd && Array.isArray(tvd.spans) ? tvd.spans : [])
    .filter((s) => s && s.id !== span.id && (isLayerEntrySpan(s) || s.type === 'graph'))
    .filter((s) => (s.s || 0) > (span.s || 0) + 1)
    .sort((a, b) => (a.s || 0) - (b.s || 0));
  if (others.length) return Math.max(1, others[0].s - (span.s || 0));
  const llmKids = (span.children || []).filter((c) => c && c.type === 'llm');
  if (llmKids.length) {
    const end = Math.max(...llmKids.map((c) => (c.s || 0) + (c.d || 0)));
    return Math.max(1, end - (span.s || 0));
  }
  return span.d || 0;
}

export function displayDuration(span, tvd) {
  if (!span) return 0;
  // Geometry d may be clamped, but a clock-skew sample must remain visibly raw.
  if (Number.isFinite(span.rawDurationMs) && span.rawDurationMs < 0) return span.rawDurationMs;
  return isL0Entry(span) ? l0ProcessingMs(span, tvd) : (span.rawDurationMs ?? span.d ?? 0);
}

// Source order survives the backend's sub-millisecond ordering when display offsets tie.
// Never use random span IDs or unconditional L0/L1 ranks to reorder repeated routes.
function compareObservedSpanOrder(a, b) {
  const byStart = (a.s ?? 0) - (b.s ?? 0);
  if (byStart !== 0) return byStart;
  const aOrder = Number.isFinite(a._ord) ? a._ord : null;
  const bOrder = Number.isFinite(b._ord) ? b._ord : null;
  return aOrder != null && bOrder != null ? aOrder - bOrder : 0;
}

export function matchedBusinessRuns(tvd, owner) {
  const graph = owner || graphOverviewSpan(tvd);
  const ownerSystem = resolveGraphSystemKey(graph, tvd);
  const runId = graph?.graphRunId || graph?.attributes?.['graph.run.id'];
  return (Array.isArray(tvd?.businessRuns) ? tvd.businessRuns : []).filter(run =>
    run && ownerSystem && run.systemKey === ownerSystem && graph
      && (runId ? run.runId === runId : run.definitionRef?.spanId === graph.id));
}

/**
 * Resolve the owning systemKey for a specific graph run span. Mixed-system traces
 * leave tvd.systemKey null, so per-span system metadata binds each run without
 * letting a single-system trace mismatch or a foreign owner leak in.
 */
export function resolveGraphSystemKey(graphSpan, tvd) {
  const spanSystem = graphSpan?.systemKey || graphSpan?.attributes?.['system.key'] || null;
  const traceSystem = tvd?.systemKey || null;
  if (spanSystem && traceSystem && String(spanSystem) !== String(traceSystem)) return null;
  return spanSystem || traceSystem || null;
}

/** 定义拓扑左侧前置的层入口，按时间序。09-A 链不要调用。 */
// Anchor the chain to the dispatch that actually owns the selected workflow.
// Never use names, timestamps or a sibling LLM to infer a decision.
export function orchestrationEntries(tvd) {
  if (tvd?.canvasParentGraphRunId || !tvd?.byId) return [];
  const roots = topLevelGraphRuns(tvd);
  if (roots.length !== 1) return [];
  const stage = span => span?.attributes?.['ai.orchestration.stage'];
  const dispatch = spanAncestors(roots[0], tvd.byId).find(s => stage(s) === 'dispatch');
  if (!dispatch || dispatch.type !== 'agent') return [];
  const seen = new Set();
  const chain = [];
  let current = dispatch;
  while (current) {
    if (seen.has(current.id) || current.type !== 'agent' || !stage(current)
        || current.parentId !== dispatch.parentId || !tvd.spans.includes(current)) return [];
    seen.add(current.id);
    chain.push(current);
    const prev = current.attributes['ai.orchestration.previous_span_id'];
    if (!prev) break;
    current = tvd.byId.get(prev);
    if (!current || stage(current) === 'dispatch') return [];
  }
  return chain.reverse();
}

export function collectLayerEntries(tvd) {
  if (!tvd || !Array.isArray(tvd.spans)) return [];
  const chain = orchestrationEntries(tvd);
  if (chain.length) return chain;
  return tvd.spans
    .filter(isLayerEntrySpan)
    .sort(compareObservedSpanOrder);
}

export function graphIdOf(span) {
  if (!span) return null;
  if (span.graphId) return String(span.graphId);
  const attr = span.attributes && span.attributes['graph.id'];
  if (attr) return String(attr);
  const name = String(span.name || '');
  const m = name.match(/^agent\.graph\.run\s+(.+)$/i);
  if (m) return m[1].trim();
  return name || null;
}

export function graphRunSpans(tvd) {
  return (tvd?.spans || [])
    .filter((s) => s.type === 'graph')
    .sort(compareObservedSpanOrder);
}

/**
 * 多图 / 编排：不要拿第一条 GRAPH_RUN 的定义当整张底图。
 * 单意图单图（转账/筛选）仍走定义拓扑。
 */
export function isCompositeRunPath(tvd) {
  if (!tvd) return false;
  const runs = topLevelGraphRuns(tvd);
  return runs.length > 1;
}

/** 挂在另一张 GRAPH_RUN 下面的子图（如 transfer_agent 里的 TransferGraph）。 */
export function isNestedGraphRun(span, tvd) {
  if (!span || span.type !== 'graph') return false;
  return spanAncestors(span, tvd && tvd.byId).some((a) => a.type === 'graph');
}

export function topLevelGraphRuns(tvd) {
  return graphRunSpans(tvd).filter((s) => !isNestedGraphRun(s, tvd));
}

export function spawningGraphNode(runSpan, tvd) {
  return resolveGraphRunAttachment(tvd).attach.get(runSpan.id) || null;
}

export function nestedGraphRunsOf(nodeSpan, tvd) {
  if (!nodeSpan) return [];
  return resolveGraphRunAttachment(tvd).nested
    .filter((run) => resolveGraphRunAttachment(tvd).attach.get(run.id)?.id === nodeSpan.id);
}

function nearestGraphRun(span, tvd) {
  const seen = new Set();
  let current = span;
  while (current && !seen.has(current.id)) {
    if (current.type === 'graph') return current;
    seen.add(current.id);
    current = current.parentId ? tvd?.byId?.get(current.parentId) : null;
  }
  return null;
}

function isWithinSpanTree(span, rootId, tvd) {
  const seen = new Set();
  let current = span;
  while (current && !seen.has(current.id)) {
    if (current.id === rootId) return true;
    seen.add(current.id);
    current = current.parentId ? tvd?.byId?.get(current.parentId) : null;
  }
  return false;
}

const GRAPH_HASH_RE = /^[a-f0-9]{64}$/;

export function graphDefinitionCacheKey(systemKey, graphId, contentHash) {
  if (!systemKey || !graphId || !contentHash) return null;
  const sys = String(systemKey).trim();
  const gid = String(graphId).trim();
  const hash = String(contentHash).trim();
  if (!sys || !gid || !GRAPH_HASH_RE.test(hash)) return null;
  return `${sys}::${gid}::${hash}`;
}

function strictGraphIdOf(span) {
  if (!span) return null;
  if (span.graphId != null && String(span.graphId).trim() !== '') return String(span.graphId).trim();
  const attr = span.attributes && span.attributes['graph.id'];
  if (attr != null && String(attr).trim() !== '') return String(attr).trim();
  const m = String(span.name || span.operationName || '').match(/^agent\.graph\.run\s+(.+)$/i);
  return m && m[1].trim() ? m[1].trim() : null;
}

function graphRunIdOf(span) {
  if (!span) return null;
  const raw = span.graphRunId ?? span.attributes?.['graph.run.id'];
  if (raw == null || String(raw).trim() === '') return null;
  return String(raw).trim();
}

function readGraphDefEntry(graphDefinitions, key) {
  if (!graphDefinitions || !key) return undefined;
  if (graphDefinitions instanceof Map) return graphDefinitions.get(key);
  if (typeof graphDefinitions === 'object' && Object.prototype.hasOwnProperty.call(graphDefinitions, key)) {
    return graphDefinitions[key];
  }
  return undefined;
}

function matchedBusinessRunForSpan(runSpan, tvd, graphId, graphRunId) {
  const ownerSystem = resolveGraphSystemKey(runSpan, tvd);
  if (!ownerSystem || !runSpan) return null;
  const runs = Array.isArray(tvd?.businessRuns) ? tvd.businessRuns : [];
  const matches = runs.filter((run) =>
    run && run.systemKey === ownerSystem
    && (graphRunId ? run.runId === graphRunId : run.definitionRef?.spanId === runSpan.id));
  if (matches.length !== 1) return null;
  const matched = matches[0];
  if (matched.graphId && graphId && String(matched.graphId) !== String(graphId)) return null;
  return matched;
}

function parseValidatedGraphDefinition(raw, runSpan, tvd, graphId, graphRunId) {
  if (!raw) return null;
  let definitionObject = raw;
  if (typeof raw === 'string') {
    try { definitionObject = JSON.parse(raw); } catch { return null; }
  }
  if (!definitionObject || typeof definitionObject !== 'object' || Array.isArray(definitionObject)) return null;
  const parsed = parseGraphDefinition(typeof raw === 'string' ? raw : JSON.stringify(raw));
  // Older anonymous StateGraph snapshots have an explicit null ID. Only bind a
  // snapshot carried by this very run, never a fetched or cross-run definition.
  if (parsed && graphId && graphRunId && definitionObject.graphId === null
      && !Object.hasOwn(definitionObject, 'graph_id') && runSpan.attributes?.['graph.definition'] === raw
      && runSpan.attributes['graph.id'] === graphId && runSpan.attributes['graph.run.id'] === graphRunId
      && !matchedBusinessRunForSpan(runSpan, tvd, graphId, graphRunId)?.definitionRef?.contentHash) {
    const visits = graphNodesOfRun(runSpan);
    const ids = new Set(parsed.nodes.map(n => n.id));
    if (visits.length && visits.every(node => ids.has(node.nodeId)
        && node.graphId === graphId && node.graphRunId === graphRunId
        && (!node.systemKey || !runSpan.systemKey || node.systemKey === runSpan.systemKey))) {
      parsed.graphId = graphId;
    }
  }
  if (!parsed || !graphId || parsed.graphId !== graphId) return null;
  const ownerSystem = resolveGraphSystemKey(runSpan, tvd);
  if (definitionObject.system != null
      && (!ownerSystem || String(definitionObject.system) !== String(ownerSystem))) return null;
  const runIdAliases = readStringAliases(definitionObject, ['graphRunId', 'runId', 'graph.run.id']);
  if (!runIdAliases.valid) return null;
  const boundRunId = runIdAliases.value && runIdAliases.value.trim() ? runIdAliases.value : null;
  if (boundRunId != null && (!graphRunId || boundRunId !== String(graphRunId))) return null;
  return parsed;
}

function resolveGraphDefinitionForRun(runSpan, tvd, graphId, graphRunId, overrideDefs = null) {
  // 1) Inline definition on the GRAPH_RUN span takes strict precedence.
  //    If explicitly present and invalid/conflicting, NEVER fall back or guess.
  const hasInline = runSpan?.attributes && Object.prototype.hasOwnProperty.call(runSpan.attributes, 'graph.definition')
    && runSpan.attributes['graph.definition'] != null && runSpan.attributes['graph.definition'] !== '';
  if (hasInline) {
    const parsed = parseValidatedGraphDefinition(runSpan.attributes['graph.definition'], runSpan, tvd, graphId, graphRunId);
    const matched = matchedBusinessRunForSpan(runSpan, tvd, graphId, graphRunId);
    const meta = matched?.definitionRef?.contentHash
      ? {
        contentHash: matched.definitionRef.contentHash,
        revision: matched.definitionRef.revision ?? null,
        source: 'INLINE',
      }
      : { contentHash: null, revision: null, source: 'INLINE' };
    return { def: parsed, meta, status: parsed ? 'ready' : 'invalid' };
  }

  // 2) Exact lookup by (systemKey, graphId, contentHash) from resolved definitions cache.
  const ownerSystem = resolveGraphSystemKey(runSpan, tvd);
  const matched = matchedBusinessRunForSpan(runSpan, tvd, graphId, graphRunId);
  const ref = matched?.definitionRef;
  const contentHash = ref?.contentHash ? String(ref.contentHash).trim() : null;
  const key = graphDefinitionCacheKey(ownerSystem, graphId, contentHash);
  const baseMeta = contentHash
    ? { contentHash, revision: ref?.revision ?? null, source: null }
    : null;
  if (!key) {
    return { def: null, meta: baseMeta, status: null };
  }

  const map = overrideDefs || tvd?.graphDefinitions;
  const entry = readGraphDefEntry(map, key);
  if (entry == null) {
    return { def: null, meta: baseMeta, status: null };
  }
  if (typeof entry === 'object' && !Array.isArray(entry) && entry.status && entry.status !== 'ready') {
    return { def: null, meta: baseMeta, status: entry.status, reason: entry.reason || entry.error || null };
  }
  if (typeof entry === 'object' && !Array.isArray(entry)) {
    if (entry.systemKey != null && String(entry.systemKey) !== String(ownerSystem)) {
      return { def: null, meta: baseMeta, status: 'invalid' };
    }
    if (entry.graphId != null && String(entry.graphId) !== String(graphId)) {
      return { def: null, meta: baseMeta, status: 'invalid' };
    }
    if (entry.contentHash != null && String(entry.contentHash) !== contentHash) {
      return { def: null, meta: baseMeta, status: 'invalid' };
    }
    if (entry.revision != null && ref?.revision != null && Number(entry.revision) !== Number(ref.revision)) {
      return { def: null, meta: baseMeta, status: 'invalid' };
    }
  }
  const raw = typeof entry === 'string' ? entry : entry.definitionJson;
  const parsed = parseValidatedGraphDefinition(raw, runSpan, tvd, graphId, graphRunId);
  if (!parsed) {
    return { def: null, meta: baseMeta, status: 'invalid' };
  }
  return {
    def: parsed,
    meta: {
      contentHash,
      revision: (typeof entry === 'object' && entry.revision != null) ? entry.revision : (ref?.revision ?? null),
      source: (typeof entry === 'object' && entry.source) ? entry.source : 'ARCHIVE',
    },
    status: 'ready',
  };
}

function graphDefinitionForRun(runSpan, tvd, graphId, graphRunId) {
  return resolveGraphDefinitionForRun(runSpan, tvd, graphId, graphRunId).def;
}

/**
 * List deduplicated (systemKey, graphId, contentHash) definitions needed by any
 * GRAPH_RUN (root, child, or grandchild) that lacks an inline definition.
 */
export function missingGraphDefinitionRequests(tvd) {
  if (!tvd || tvd.graphDefinitionUnavailableReason === 'SENSITIVE_ID_REDACTED') return [];
  const source = tvd.sourceTvd || tvd;
  const seen = new Set();
  const requests = [];
  if (source.difyWorkflow && source.workflowOwnerId && source.graphDef?.graphId) {
    const [run] = matchedBusinessRuns(source);
    const { systemKey, definitionRef, runId } = run || {};
    const graphId = source.graphDef.graphId;
    const contentHash = definitionRef?.contentHash;
    const key = graphDefinitionCacheKey(systemKey, graphId, contentHash);
    if (key && (!run.graphId || run.graphId === graphId)) {
      seen.add(key);
      requests.push({ key, systemKey, graphId, contentHash, runId, spanId: source.workflowOwnerId });
    }
  }
  for (const runSpan of graphRunSpans(source)) {
    const hasInline = runSpan?.attributes && Object.prototype.hasOwnProperty.call(runSpan.attributes, 'graph.definition')
      && runSpan.attributes['graph.definition'] != null && runSpan.attributes['graph.definition'] !== '';
    if (hasInline) continue;
    // If this is the single top-level root and tvd already has a valid global graphDef
    // matching its identity, no remote fetch is needed.
    const isRoot = !isNestedGraphRun(runSpan, source);
    const graphId = strictGraphIdOf(runSpan);
    const graphRunId = graphRunIdOf(runSpan);
    const ownerSystem = resolveGraphSystemKey(runSpan, source);
    if (!ownerSystem || !graphId) continue;
    if (isRoot && source.graphDef && (!source.graphDef.graphId || source.graphDef.graphId === graphId)
        && source.graphDefinitionStatus !== 'ready' && !source.graphDefinitionMeta?.contentHash) {
      continue;
    }
    const matched = matchedBusinessRunForSpan(runSpan, source, graphId, graphRunId);
    const ref = matched?.definitionRef;
    const contentHash = ref?.contentHash ? String(ref.contentHash).trim() : null;
    const key = graphDefinitionCacheKey(ownerSystem, graphId, contentHash);
    if (!key || seen.has(key)) continue;
    seen.add(key);
    requests.push({
      key,
      systemKey: ownerSystem,
      graphId,
      contentHash,
      revision: ref?.revision ?? null,
      runId: matched.runId,
      spanId: runSpan.id,
    });
  }
  return requests;
}

/**
 * Summarize real executed nested GRAPH_RUN instances spawned by nodeSpan.
 * Static childGraphId without an executed nested GRAPH_RUN returns [].
 */
export function nestedGraphRunsSummary(nodeSpan, tvd) {
  if (!nodeSpan || !tvd) return [];
  const source = tvd.sourceTvd || tvd;
  const runs = nestedGraphRunsOf(nodeSpan, source).sort(compareObservedSpanOrder);
  if (!runs.length) return [];
  const counts = new Map();
  for (const run of runs) {
    const key = strictGraphIdOf(run) || run.name || run.id;
    counts.set(key, (counts.get(key) || 0) + 1);
  }
  const seenIdx = new Map();
  return runs.map((run) => {
    const graphId = strictGraphIdOf(run);
    const runId = graphRunIdOf(run);
    const key = graphId || run.name || run.id;
    const nextIdx = (seenIdx.get(key) || 0) + 1;
    seenIdx.set(key, nextIdx);
    const totalOfKey = counts.get(key) || 1;
    const resolved = resolveGraphDefinitionForRun(run, source, graphId, runId);
    const rawStatus = String(run.statusCode || run.outcome || (run.err ? 'ERROR' : 'OK')).toUpperCase();
    const hasError = run.err === true || ['ERROR', 'FAILED', 'ERR'].includes(rawStatus);
    const durationMs = run.rawDurationMs != null ? run.rawDurationMs : (run.d != null ? run.d : null);
    return {
      spanId: run.id,
      runId,
      graphId,
      label: resolved.def?.name || graphId || shortGraphName(run) || run.name || run.id,
      status: hasError ? 'ERROR' : rawStatus,
      hasError,
      durationMs,
      instanceIndex: nextIdx,
      instanceCount: totalOfKey,
      definitionMeta: resolved.meta,
      definitionStatus: resolved.def ? 'ready' : resolved.status,
    };
  });
}

/**
 * Build ancestor-to-current breadcrumb list for a GRAPH_RUN span.
 * Length > 1 only when viewing a nested (child/grandchild) run.
 */
export function graphRunBreadcrumbs(runSpanId, tvd) {
  if (!runSpanId || !tvd) return [];
  const source = tvd.sourceTvd || tvd;
  const startSpan = source.byId?.get(runSpanId);
  const startRun = startSpan ? nearestGraphRun(startSpan, source) : null;
  if (!startRun) return [];
  const chain = [];
  let cur = startRun;
  const seen = new Set();
  while (cur && !seen.has(cur.id)) {
    seen.add(cur.id);
    chain.unshift(cur);
    cur = cur.parentId ? nearestGraphRun(source.byId?.get(cur.parentId), source) : null;
  }
  return chain.map((run, idx) => {
    const graphId = strictGraphIdOf(run);
    const runId = graphRunIdOf(run);
    const resolved = resolveGraphDefinitionForRun(run, source, graphId, runId);
    let instanceIndex = 1;
    let instanceCount = 1;
    if (idx > 0) {
      const parentNode = spawningGraphNode(run, source);
      if (parentNode) {
        const siblings = nestedGraphRunsSummary(parentNode, source);
        const match = siblings.find((s) => s.spanId === run.id);
        if (match) {
          instanceIndex = match.instanceIndex;
          instanceCount = match.instanceCount;
        }
      }
    }
    const label = resolved.def?.name || graphId || shortGraphName(run) || run.name || run.id;
    return {
      spanId: run.id,
      runId,
      graphId,
      label: idx === 0 && !graphId ? '主流程' : label,
      isRoot: idx === 0,
      isCurrent: idx === chain.length - 1,
      instanceIndex,
      instanceCount,
      contentHash: resolved.meta?.contentHash || null,
      revision: resolved.meta?.revision ?? null,
    };
  });
}

function rawCollectedRunSpans(tvd, runSpan, descendants) {
  const rawSpans = Array.isArray(tvd?.collectedSpans) ? tvd.collectedSpans : [];
  const childIds = new Set([runSpan.id]);
  const children = new Map();
  for (const raw of rawSpans) {
    if (!raw?.spanId || String(raw.spanId).startsWith('virt:')) continue;
    if (!children.has(raw.parentSpanId)) children.set(raw.parentSpanId, []);
    children.get(raw.parentSpanId).push(raw.spanId);
  }
  const queue = [runSpan.id];
  while (queue.length) {
    const parentId = queue.shift();
    for (const childId of children.get(parentId) || []) {
      if (childIds.has(childId)) continue;
      childIds.add(childId);
      queue.push(childId);
    }
  }
  const fromCollector = rawSpans.filter((raw) => childIds.has(raw?.spanId));
  if (fromCollector.length) {
    return fromCollector.map((raw) => ({
      ...raw,
      // The selected GRAPH_RUN becomes the local root; keep only actual parentSpanId edges.
      parentSpanId: childIds.has(raw.parentSpanId) && raw.parentSpanId !== raw.spanId
        ? raw.parentSpanId : null,
    }));
  }
  const descendantIds = new Set(descendants.map((span) => span.id));
  return descendants.map((span) => ({
    spanId: span.id,
    parentSpanId: descendantIds.has(span.parentId) && span.parentId !== span.id ? span.parentId : null,
    operationName: span.operationName || span.name || span.id,
    spanKind: span.rawKind || String(span.type || '').toUpperCase(),
    durationMs: span.rawDurationMs ?? span.d ?? null,
    statusCode: span.statusCode,
    attributes: span.attributes || {},
    nodeId: span.nodeId || undefined,
    graphId: span.graphId || undefined,
    graphRunId: span.graphRunId || undefined,
    systemKey: tvd.systemKey || undefined,
  }));
}

/**
 * Bind the run canvas to the exact selected GRAPH_RUN.
 * - For a nested child/grandchild run: scopes spans/occ/visits/duration/businessRuns
 *   strictly to that run, resolves its definition inline or via exact
 *   (systemKey, graphId, contentHash), and falls back to that run's collected forest.
 * - For a single top-level root run that has nested children: keeps the root canvas
 *   concise by scoping occ/visits/graphSpans strictly to the root run (never mixing
 *   child nodes or durations into root replay), while preserving sourceTvd so parent
 *   nodes can still expose nested subflow triggers.
 */
export function selectGraphRunCanvas(tvd, selectedId, overrideDefs = null) {
  if (!tvd) return tvd;
  const source = tvd.sourceTvd || tvd;
  const selectedSpan = selectedId ? source.byId?.get(selectedId) : null;
  const runSpan = selectedSpan ? nearestGraphRun(selectedSpan, source) : null;

  // Single root run with nested children: scope root canvas to own spans only.
  if (!runSpan || !isNestedGraphRun(runSpan, source)) {
    const topRuns = topLevelGraphRuns(source);
    const hasNested = graphRunSpans(source).some((r) => isNestedGraphRun(r, source));
    if (topRuns.length !== 1 || !hasNested) {
      return overrideDefs ? { ...source, graphDefinitions: overrideDefs } : source;
    }
    const rootRun = topRuns[0];
    const rootOwnSpans = source.spans.filter((sp) => {
      const nearest = nearestGraphRun(sp, source);
      return nearest == null || nearest.id === rootRun.id;
    });
    const rootGraphId = strictGraphIdOf(rootRun);
    const rootGraphRunId = graphRunIdOf(rootRun);
    const effectiveDefs = overrideDefs || source.graphDefinitions;
    const resolved = resolveGraphDefinitionForRun(rootRun, source, rootGraphId, rootGraphRunId, effectiveDefs);
    const effectiveDef = source.graphDef || resolved.def;
    const effectiveMeta = source.graphDefinitionMeta || resolved.meta;
    const effectiveStatus = source.graphDef ? (source.graphDefinitionStatus || 'ready') : resolved.status;
    return {
      ...source,
      sourceTvd: source,
      rootRunSpanId: rootRun.id,
      canvasGraphId: rootGraphId || source.graphDef?.graphId || undefined,
      canvasGraphRunId: undefined,
      canvasParentGraphRunId: null,
      canvasDefinitionMeta: effectiveMeta,
      canvasDefinitionStatus: effectiveStatus,
      graphDef: effectiveDef,
      runCanvas: source.runCanvas === 'collected' && effectiveDef ? 'definition' : source.runCanvas,
      occ: executedNodeSequence({ spans: rootOwnSpans }),
      visits: executedNodeVisits({ spans: rootOwnSpans }),
    };
  }

  const graphId = strictGraphIdOf(runSpan);
  const graphRunId = graphRunIdOf(runSpan);
  const parentGraphRun = runSpan.parentId
    ? nearestGraphRun(source.byId?.get(runSpan.parentId), source)
    : null;
  const descendants = source.spans.filter((span) => isWithinSpanTree(span, runSpan.id, source));
  const graphSpans = descendants.filter((span) => nearestGraphRun(span, source)?.id === runSpan.id);
  const clonedSpans = graphSpans.map((span) => ({ ...span, parentId: span.id === runSpan.id ? null : span.parentId, children: [] }));
  const byId = new Map(clonedSpans.map((span) => [span.id, span]));
  const childrenOf = new Map();
  for (const span of clonedSpans) {
    if (!span.parentId || !byId.has(span.parentId)) continue;
    const parent = byId.get(span.parentId);
    parent.children.push(span);
    if (!childrenOf.has(parent.id)) childrenOf.set(parent.id, []);
    childrenOf.get(parent.id).push(span);
  }
  const effectiveDefs = overrideDefs || source.graphDefinitions;
  const resolved = resolveGraphDefinitionForRun(runSpan, source, graphId, graphRunId, effectiveDefs);
  const graphDef = resolved.def;
  const ownerSystem = resolveGraphSystemKey(runSpan, source);
  const businessRuns = graphRunId && ownerSystem
    ? (source.businessRuns || []).filter((run) => run?.systemKey === ownerSystem && run.runId === graphRunId)
    : [];

  return {
    ...source,
    sourceTvd: source,
    rootId: runSpan.id,
    totalMs: runSpan.rawDurationMs ?? runSpan.d ?? source.totalMs,
    spans: clonedSpans,
    byId,
    order: clonedSpans.map((span) => span.id),
    childrenOf,
    graphDef,
    graphDefinitions: effectiveDefs,
    graphDefinitionUnavailableReason: graphDef ? null : 'CHILD_GRAPH_DEFINITION_UNAVAILABLE',
    canvasDefinitionMeta: resolved.meta,
    canvasDefinitionStatus: resolved.status,
    canvasDefinitionReason: resolved.reason || null,
    collectedSpans: rawCollectedRunSpans(source, runSpan, descendants),
    businessRuns,
    runCanvas: graphDef ? null : 'collected',
    occ: executedNodeSequence({ spans: clonedSpans }),
    visits: executedNodeVisits({ spans: clonedSpans }),
    canvasGraphId: graphId,
    canvasGraphRunId: graphRunId,
    canvasParentGraphRunId: parentGraphRun?.id || null,
  };
}

/**
 * WF-14 shared ancestor classification: every GRAPH_RUN is either top-level (no graph
 * ancestor) or nested. The spawning node is the first node ancestor on the real span
 * chain; when the kernel inlines the child under the parent GRAPH span (no node in
 * between), the parent's own definition resolves the node whose childGraphId names the
 * child - definition metadata only, never an edge, never a promotion to top-level.
 * Unresolved nested runs stay nested-unattached: 缺父链不猜.
 */
export function resolveGraphRunAttachment(tvd) {
  const byId = tvd && tvd.byId;
  const attach = new Map();
  const topLevel = [];
  const nested = [];
  for (const run of graphRunSpans(tvd)) {
    const anc = spanAncestors(run, byId);
    if (!anc.some((a) => a.type === 'graph')) {
      topLevel.push(run);
      attach.set(run.id, null);
      continue;
    }
    nested.push(run);
    let node = anc.find((a) => a.type === 'node') || null;
    if (!node) {
      const parentGraph = anc.find((a) => a.type === 'graph') || null;
      const childGraphId = strictGraphIdOf(run);
      const parentDef = parentGraph
        ? (graphDefinitionForRun(parentGraph, tvd, strictGraphIdOf(parentGraph), graphRunIdOf(parentGraph))
          || (!isNestedGraphRun(parentGraph, tvd) && tvd.graphDef
            && (!tvd.graphDef.graphId || tvd.graphDef.graphId === strictGraphIdOf(parentGraph))
            ? tvd.graphDef : null))
        : null;
      if (parentDef && childGraphId) {
        const wanted = parentDef.nodes
          .filter((dn) => dn.childGraphId === childGraphId)
          .map((dn) => dn.id);
        node = graphNodesOfRun(parentGraph).find((ns) => wanted.includes(ns.nodeId)) || null;
      }
    }
    attach.set(run.id, node);
  }
  return { topLevel, nested, attach };
}

function spanAncestors(span, byId) {
  const out = [];
  let cur = span;
  const seen = new Set();
  while (cur && cur.parentId && byId && byId.has(cur.parentId)) {
    if (seen.has(cur.parentId)) break;
    seen.add(cur.parentId);
    cur = byId.get(cur.parentId);
    if (cur) out.push(cur);
  }
  return out;
}

/** parent 不是 graph/node/层入口的规划 LLM：编排槽。改写/拆解等孤儿 LLM 不冒充编排 Agent。 */
export function isOrphanPlannerLlm(span, tvd) {
  if (!span || span.type !== 'llm') return false;
  const attrs = span.attributes || {};
  const hay = [span.name, span.operationName, attrs['agent.name']].filter(Boolean).join(' ');
  if (!/planNode|Planner|orch-planner/i.test(hay)) return false;
  const anc = spanAncestors(span, tvd && tvd.byId);
  if (anc.some((a) => a.type === 'graph' || a.type === 'node')) return false;
  if (anc.some((a) => isLayerEntrySpan(a))) return false;
  return true;
}

function isPureBoundaryNodeId(id) {
  const s = String(id || '').trim().toLowerCase();
  return s === 'start' || s === 'end' || s === '__start__' || s === '__end__';
}

/** 折叠图运行内部的纯起止占位节点（start/end），避免与外层 START/END 胶囊重复展示。 */
export function compactBoundaryNodesInDef(graphDef, spanByNodeId = null) {
  if (!graphDef || !Array.isArray(graphDef.nodes)) return graphDef;
  const nonBoundary = graphDef.nodes.filter((n) => !isPureBoundaryNodeId(n.id));
  if (nonBoundary.length === 0) return graphDef;
  const dropIds = new Set();
  for (const n of graphDef.nodes) {
    if (!isPureBoundaryNodeId(n.id)) continue;
    const sp = spanByNodeId ? spanByNodeId.get(n.id) : null;
    if (sp && (sp.err || (sp.children && sp.children.length > 0))) continue;
    dropIds.add(n.id);
  }
  if (dropIds.size === 0) return graphDef;
  const nodes = graphDef.nodes.filter((n) => !dropIds.has(n.id));
  const edges = (graphDef.edges || []).filter((e) => !dropIds.has(e.from) && !dropIds.has(e.to));
  return { ...graphDef, nodes, edges };
}

function graphNodesOfRun(runSpan) {
  const out = [];
  const walk = (sp) => {
    for (const child of sp.children || []) {
      if (child.type === 'graph') continue;
      if (child.type === 'node') out.push(child);
      walk(child);
    }
  };
  walk(runSpan);
  const sorted = out.sort(compareObservedSpanOrder);
  const nonBoundary = sorted.filter((sp) => !isPureBoundaryNodeId(sp.nodeId || sp.name));
  if (nonBoundary.length === 0) return sorted;
  return sorted.filter((sp) => !isPureBoundaryNodeId(sp.nodeId || sp.name) || sp.err || (sp.children && sp.children.length > 0));
}

/**
 * 复合路径槽：层入口 + 夹在中间的编排 LLM 组 + 每个 GRAPH_RUN。
 * 不伪造 planNode / 编排 GRAPH_RUN。
 */
export function buildCompositeSlots(tvd) {
  const layers = collectLayerEntries(tvd);
  const runs = graphRunSpans(tvd);
  const orphans = (tvd?.spans || [])
    .filter((s) => isOrphanPlannerLlm(s, tvd))
    .sort(compareObservedSpanOrder);

  const anchors = [
    ...layers.map((span) => ({ kind: 'layer', span, s: span.s || 0 })),
    ...runs.map((span) => ({ kind: 'graph', span, s: span.s || 0 })),
  ].sort((a, b) => compareObservedSpanOrder(a.span, b.span)
    || ((a.kind === 'layer' ? 0 : 1) - (b.kind === 'layer' ? 0 : 1)));

  const slots = [];
  const usedOrphans = new Set();
  const takeOrphansBefore = (t) => {
    const group = orphans.filter((o) => !usedOrphans.has(o.id) && (o.s || 0) < t);
    group.forEach((o) => usedOrphans.add(o.id));
    return group;
  };

  for (const anc of anchors) {
    const pending = takeOrphansBefore(anc.s);
    if (pending.length) {
      slots.push({ kind: 'orch', span: pending[0], llms: pending });
    }
    if (anc.kind === 'graph') {
      if (isNestedGraphRun(anc.span, tvd)) continue;
      slots.push({ kind: 'graph', span: anc.span, nodes: graphNodesOfRun(anc.span) });
    } else {
      slots.push({ kind: 'layer', span: anc.span });
    }
  }
  const rest = orphans.filter((o) => !usedOrphans.has(o.id));
  if (rest.length) slots.push({ kind: 'orch', span: rest[0], llms: rest });
  return slots;
}

export function shortGraphName(span) {
  const id = graphIdOf(span);
  if (!id) return 'Graph';
  return String(id).replace(/^agent\.graph\.run\s+/i, '') || 'Graph';
}

/**
 * keep-open 信封 L0 只为 E2E 时长：把子孙中的 L1 / Graph 提升为与 L0 同父。
 * 不 hoist GRAPH_NODE / LLM。旧 trace 同样生效。
 */
export function flattenLayerSiblings(spans) {
  if (!Array.isArray(spans) || spans.length === 0) return spans;
  const childrenOf = new Map();
  for (const sp of spans) {
    if (!sp.parentId) continue;
    if (!childrenOf.has(sp.parentId)) childrenOf.set(sp.parentId, []);
    childrenOf.get(sp.parentId).push(sp);
  }
  const descendantsOf = (id) => {
    const out = [];
    const walk = (pid) => {
      for (const child of childrenOf.get(pid) || []) {
        out.push(child);
        walk(child.id);
      }
    };
    walk(id);
    return out;
  };
  const byId = new Map(spans.map((s) => [s.id, s]));
  for (const l0 of spans.filter(isL0Entry)) {
    const hoistParent = l0.parentId;
    for (const desc of descendantsOf(l0.id)) {
      if (isHoistableLayerEntry(desc, byId)) desc.parentId = hoistParent;
    }
  }
  return spans;
}

export const GRAPH_NODE_W = 148;
export const GRAPH_NODE_H = 44;
export const GRAPH_LAYER_GAP_X = 200;
export const GRAPH_NODE_GAP_Y = 84;
/** 首列 x：START 胶囊右缘 80，再留一段与 L0↔L1 同量级的箭头。 */
export const GRAPH_GRID_X0 = 160;
export const GRAPH_MARGIN_Y = 40;
/** 复合路径列距：给虚线框左右 padding，避免相邻 GRAPH_RUN 框重叠。 */
export const GRAPH_COMPOSITE_COL_GAP = GRAPH_LAYER_GAP_X + 56;
/** END 胶囊与最右节点的水平间隙，保证入边横轴可见（不被 marker 吃掉）。 */
export const GRAPH_END_GAP = 40;
export const GRAPH_SAT_W = 118;
export const GRAPH_SAT_H = 36;
/** 父节点侧缘到卫星盒。 */
export const GRAPH_SAT_SIDE_GAP = 14;
/** 父节点底边到第一颗卫星顶边（仅旧竖挂计算）。 */
export const GRAPH_SAT_GAP = 20;
/** 卫星顶边到下一颗卫星顶边。 */
export const GRAPH_SAT_PITCH = 56;

/** 卫星栈相对父节点底边占用的高度（无卫星为 0）。 */
export function satelliteStackH(count) {
  const n = Number(count) || 0;
  if (n <= 0) return 0;
  return GRAPH_SAT_GAP + (n - 1) * GRAPH_SAT_PITCH + GRAPH_SAT_H;
}

/** 同层下一节点需要额外下移的距离，避免和卫星重叠。 */
export function satelliteExtraBelow(count) {
  const stack = satelliteStackH(count);
  if (!stack) return 0;
  return Math.max(0, GRAPH_NODE_H + stack + 16 - GRAPH_NODE_GAP_Y);
}

export function satelliteTop(parentY, index = 0) {
  return parentY + GRAPH_NODE_H + GRAPH_SAT_GAP + index * GRAPH_SAT_PITCH;
}

export function satelliteSideBox(parent, side, index = 0) {
  const y = (parent.y || 0) + (GRAPH_NODE_H - GRAPH_SAT_H) / 2 + index * GRAPH_SAT_PITCH;
  const x = side === 'left'
    ? (parent.x || 0) - GRAPH_SAT_SIDE_GAP - GRAPH_SAT_W
    : (parent.x || 0) + (parent.w || GRAPH_NODE_W) + GRAPH_SAT_SIDE_GAP;
  return { x, y, w: GRAPH_SAT_W, h: GRAPH_SAT_H, side };
}

export function satelliteBelowBox(parent, index = 0) {
  return {
    x: (parent.x || 0) + ((parent.w || GRAPH_NODE_W) - GRAPH_SAT_W) / 2,
    y: satelliteTop(parent.y || 0, index),
    w: GRAPH_SAT_W,
    h: GRAPH_SAT_H,
    side: 'bottom',
  };
}

/** 串行 stub 盒之间的水平间隙（retrieve → rerank → LLM）。 */
export const GRAPH_STUB_GAP_X = 22;
export const GRAPH_STUB_PAD_X = 10;
export const GRAPH_STUB_PAD_Y = 8;
export const GRAPH_STUB_LABEL_H = 14;

function skillCalls(skill, seen = new Set()) {
  if (!skill.id || seen.has(skill.id)) return [];
  seen.add(skill.id);
  const nodes = [skill];
  for (const child of skill.children || []) {
    if (!child.id || child.parentId !== skill.id || !AI_CALL_KINDS.includes(child.type) || seen.has(child.id)) continue;
    if (child.type === 'skill') nodes.push(...skillCalls(child, seen));
    else { seen.add(child.id); nodes.push(child); }
  }
  return nodes;
}

export function atomicSatellitesOf(span) {
  return (span?.children || []).flatMap(c => {
    if (FOLDED_KINDS.includes(c.type) || MAIN_PATH_KINDS.includes(c.type)) return [];
    // Project a transparent internal wrapper only when its direct children are
    // verified AI calls. Keep the original trace tree and graph boundaries intact.
    if (['other', 'knowledge'].includes(c.type) && c.id && c.parentId === span.id && c.children?.length &&
        c.children.every(child => child.parentId === c.id && AI_CALL_KINDS.includes(child.type))) {
      return c.children.flatMap(child => child.type === 'skill' ? skillCalls(child) : [child]);
    }
    if (c.type === 'skill' && c.parentId === span.id) return skillCalls(c);
    return [c];
  });
}

/**
 * 父节点下若有 RAG（retrieve/rerank/embed），把 RAG + 随后的 LLM 画成串行 stub；
 * 仅 LLM 时仍走卫星往返线。
 */
export function partitionSerialStub(sats) {
  const list = Array.isArray(sats) ? sats : [];
  const sorted = [...list].sort((a, b) => (a.s || 0) - (b.s || 0)
    || String(a.id || '').localeCompare(String(b.id || '')));
  const skills = new Set(list.filter(s => s.type === 'skill' && s.id).map(s => s.id));
  const hasRag = sorted.some(s => !skills.has(s.parentId) && (s.type === 'retrieval' || s.type === 'embedding'));
  if (!hasRag) return { serial: [], rest: list };
  const serial = [];
  const rest = [];
  for (const s of sorted) {
    if (!skills.has(s.parentId) && (s.type === 'retrieval' || s.type === 'embedding' || s.type === 'llm')) serial.push(s);
    else rest.push(s);
  }
  // Keep the tree traversal order for Skill groups. Sorting by start/id
  // alone can put a same-millisecond child above its parent.
  if (rest.some(s => skills.has(s.parentId))) {
    const grouped = new Set(rest);
    return { serial, rest: list.filter(s => grouped.has(s)) };
  }
  return { serial, rest };
}

export function serialStubSize(count) {
  const n = Number(count) || 0;
  if (n <= 0) return { w: 0, h: 0 };
  return {
    w: n * GRAPH_SAT_W + Math.max(0, n - 1) * GRAPH_STUB_GAP_X,
    h: GRAPH_SAT_H,
  };
}

/**
 * 检索流水线框：默认挂在父节点右侧并垂直居中，避免插进同列 ask/execute/cancel 之间。
 * 往返线画在父节点 ↔ 整框，框内 retrieve → rerank → LLM 单向箭头。
 */
export function serialStubGroup(parent, count, opts = {}) {
  const n = Number(count) || 0;
  if (n <= 0) return null;
  const inner = serialStubSize(n);
  const w = inner.w + GRAPH_STUB_PAD_X * 2;
  const h = GRAPH_STUB_LABEL_H + GRAPH_STUB_PAD_Y * 2 + inner.h;
  const pw = parent.w || GRAPH_NODE_W;
  const ph = parent.h || GRAPH_NODE_H;
  const side = opts.side === 'below' ? 'below' : 'right';
  const x = side === 'below'
    ? (parent.x || 0)
    : (parent.x || 0) + pw + GRAPH_SAT_SIDE_GAP;
  const y = side === 'below'
    ? (parent.y || 0) + ph + GRAPH_SAT_GAP
    : (parent.y || 0) + (ph - h) / 2;
  const boxes = Array.from({ length: n }, (_, i) => ({
    x: x + GRAPH_STUB_PAD_X + i * (GRAPH_SAT_W + GRAPH_STUB_GAP_X),
    y: y + GRAPH_STUB_LABEL_H + GRAPH_STUB_PAD_Y,
    w: GRAPH_SAT_W,
    h: GRAPH_SAT_H,
    side: side === 'below' ? 'bottom' : 'right',
  }));
  return { group: { x, y, w, h, side }, boxes };
}

/** 定义图虚线框 / END 占位：流水线在右侧时向右、上下各扩多少。 */
export function serialStubPad(count) {
  const laid = serialStubGroup({ x: 0, y: 0, w: GRAPH_NODE_W, h: GRAPH_NODE_H }, count);
  if (!laid) return { right: 0, above: 0, below: 0 };
  const extraY = Math.max(0, (laid.group.h - GRAPH_NODE_H) / 2);
  return {
    right: GRAPH_SAT_SIDE_GAP + laid.group.w,
    above: extraY,
    below: extraY,
  };
}

export function serialStubBoxes(parent, count) {
  return serialStubGroup(parent, count)?.boxes || [];
}

export function stubGroupRoundTrip(parent, group) {
  if (!parent || !group) return [];
  const pw = parent.w || GRAPH_NODE_W;
  const ph = parent.h || GRAPH_NODE_H;
  const parentRight = (parent.x || 0) + pw;
  const parentBottom = (parent.y || 0) + ph;
  if ((group.x || 0) >= parentRight - 1) {
    const cy = (parent.y || 0) + ph / 2;
    return [
      `M ${parentRight},${cy - 8} L ${group.x},${cy - 8}`,
      `M ${group.x},${cy + 8} L ${parentRight},${cy + 8}`,
    ];
  }
  const cx = (parent.x || 0) + pw / 2;
  return [
    `M ${cx - 10},${parentBottom} L ${cx - 10},${group.y}`,
    `M ${cx + 10},${group.y} L ${cx + 10},${parentBottom}`,
  ];
}

export function stubInboundPath(parent, box) {
  const cx = (parent.x || 0) + (parent.w || GRAPH_NODE_W) / 2;
  const bx = box.x + box.w / 2;
  const fromY = (parent.y || 0) + (parent.h || GRAPH_NODE_H);
  if (Math.abs(cx - bx) < 1) {
    return `M ${cx},${fromY} L ${bx},${box.y}`;
  }
  const midY = fromY + GRAPH_SAT_GAP / 2;
  return `M ${cx},${fromY} L ${cx},${midY} L ${bx},${midY} L ${bx},${box.y}`;
}

export function stubSerialPath(fromBox, toBox) {
  const y = fromBox.y + fromBox.h / 2;
  return `M ${fromBox.x + fromBox.w},${y} L ${toBox.x},${y}`;
}

/** RAG 流水线侧挂，不把同列 ask/cancel 顶下去；其余原子步骤仍预留下方高度。 */
export function atomicExtraBelow(span) {
  const { rest } = partitionSerialStub(atomicSatellitesOf(span));
  return satelliteExtraBelow(rest.length);
}

export function orderAtomicSatellites(span) {
  const sats = atomicSatellitesOf(span);
  const { serial, rest } = partitionSerialStub(sats);
  return serial.length ? [...serial, ...rest] : sats;
}

export function atomicSatelliteRects(parent, sats, items = [], edges = []) {
  const { serial, rest } = partitionSerialStub(sats);
  const rects = [];
  if (serial.length) {
    const laid = serialStubGroup(parent, serial.length);
    if (laid) {
      rects.push(laid.group, ...laid.boxes);
    }
    const attach = { mode: 'below', side: 'bottom' };
    rest.forEach((_, i) => rects.push(satelliteBoxForAttach(parent, attach, i)));
    return rects;
  }
  const attach = pickSatelliteAttach(parent, items, edges);
  (sats || []).forEach((_, i) => rects.push(satelliteBoxForAttach(parent, attach, i)));
  return rects;
}

function rectsOverlap(a, b, pad = 2) {
  return a.x < b.x + b.w + pad && a.x + a.w + pad > b.x
    && a.y < b.y + b.h + pad && a.y + a.h + pad > b.y;
}

function sameItem(a, b) {
  if (!a || !b) return false;
  if (a === b) return true;
  if (a.idx != null && b.idx != null) return a.idx === b.idx;
  const aid = a.id || a.defNode?.id;
  const bid = b.id || b.defNode?.id;
  return aid != null && aid === bid;
}

function itemId(item) {
  if (!item) return null;
  if (item.id != null) return item.id;
  if (item.defNode && item.defNode.id != null) return item.defNode.id;
  return item.idx;
}

function edgeOther(e, item, items = []) {
  const idx = item?.idx;
  const id = itemId(item);
  let otherKey = null;
  if (idx != null && (e.from === idx || e.to === idx)) {
    otherKey = e.from === idx ? e.to : e.from;
    if (items[otherKey]) return items[otherKey];
  }
  if (id != null && (e.from === id || e.to === id)) {
    otherKey = e.from === id ? e.to : e.from;
    return (items || []).find((n) => itemId(n) === otherKey) || items[otherKey] || null;
  }
  return null;
}

function edgeTouches(e, item) {
  const idx = item?.idx;
  const id = itemId(item);
  return (idx != null && (e.from === idx || e.to === idx))
    || (id != null && (e.from === id || e.to === id));
}

function occupiedPorts(item, items = [], edges = []) {
  const sides = new Set();
  (edges || []).forEach((e) => {
    const other = edgeOther(e, item, items);
    if (!other) return;
    const fromHere = (item.idx != null && e.from === item.idx)
      || (itemId(item) != null && e.from === itemId(item));
    const side = fromHere
      ? (e.fromSide || defaultFromSide(item, other))
      : (e.toSide || defaultToSide(item, other));
    if (side) sides.add(side);
  });
  const hasOut = (edges || []).some((e) => {
    if (e.backedge || e.skip) return false;
    if (item.idx != null && e.from === item.idx) return true;
    return itemId(item) != null && e.from === itemId(item);
  });
  if ((edges || []).length && !hasOut) sides.add('right');
  return sides;
}

function rectHitsItems(box, item, items = []) {
  return (items || []).some((other) => {
    if (!other || sameItem(other, item)) return false;
    return rectsOverlap(box, {
      x: other.x || 0,
      y: other.y || 0,
      w: other.w || GRAPH_NODE_W,
      h: other.h || GRAPH_NODE_H,
    });
  });
}

function belowBlocked(item, items = [], edges = []) {
  if (rectHitsItems(satelliteBelowBox(item), item, items)) return true;
  return (edges || []).some((e) => {
    if (!edgeTouches(e, item)) return false;
    const other = edgeOther(e, item, items);
    if (!other) return false;
    return Math.abs((other.x || 0) - (item.x || 0)) < 1
      && (other.y || 0) > (item.y || 0) + 8;
  });
}

function sideBlocked(item, side, items = [], edges = []) {
  if (occupiedPorts(item, items, edges).has(side)) return true;
  return rectHitsItems(satelliteSideBox(item, side), item, items);
}

/**
 * LLM 挂点：
 * 1. 下方走廊空闲 → 竖挂（纵向往返两根线）；
 * 2. 下方被同列节点/向下主路径占用 → 侧挂（水平往返两根线）；
 * 3. 侧挂选边：嵌套子图在右 → 左；右边已被主路径/END 占用或会撞节点 → 左；否则右。
 */
export function pickSatelliteAttach(item, items = [], edges = []) {
  if (item.wrappedStep || item.wrappedRoute) return { mode: 'below', side: 'bottom' };
  if ((item?.nested || []).length) {
    if (!sideBlocked(item, 'left', items, edges)) return { mode: 'side', side: 'left' };
    if (!belowBlocked(item, items, edges)) return { mode: 'below', side: 'bottom' };
    return { mode: 'side', side: 'right' };
  }
  if (!belowBlocked(item, items, edges)) return { mode: 'below', side: 'bottom' };
  if (!sideBlocked(item, 'right', items, edges)) return { mode: 'side', side: 'right' };
  if (!sideBlocked(item, 'left', items, edges)) return { mode: 'side', side: 'left' };
  return { mode: 'below', side: 'bottom' };
}

export function satelliteBoxForAttach(parent, attach, index = 0) {
  if (attach?.mode === 'side') return satelliteSideBox(parent, attach.side, index);
  return satelliteBelowBox(parent, index);
}

const CLUSTER_PAD_X = 22;
const CLUSTER_PAD_Y = 18;
const CLUSTER_CLEAR = 10;

function nodeRect(n) {
  return { x: n.x, y: n.y, w: n.w || GRAPH_NODE_W, h: n.h || GRAPH_NODE_H };
}

function unionRect(rects, padX = 0, padY = 0) {
  const minX = Math.min(...rects.map((r) => r.x));
  const minY = Math.min(...rects.map((r) => r.y));
  const maxX = Math.max(...rects.map((r) => r.x + r.w));
  const maxY = Math.max(...rects.map((r) => r.y + r.h));
  return {
    x: minX - padX,
    y: minY - padY,
    w: (maxX + padX) - (minX - padX),
    h: (maxY + padY) - (minY - padY),
  };
}

function shrinkClusterFromForeign(box, foreignRects, keep) {
  for (const f of foreignRects) {
    if (!rectsOverlap(box, f)) continue;
    if (f.x + f.w <= keep.x + 4) {
      const nx = f.x + f.w + CLUSTER_CLEAR;
      if (nx > box.x && nx <= keep.x) {
        box.w -= (nx - box.x);
        box.x = nx;
      }
    } else if (f.x >= keep.x + keep.w - 4) {
      box.w = Math.min(box.w, f.x - CLUSTER_CLEAR - box.x);
    } else if (f.y + f.h <= keep.y + 4) {
      const ny = f.y + f.h + CLUSTER_CLEAR;
      if (ny > box.y && ny <= keep.y) {
        box.h -= (ny - box.y);
        box.y = ny;
      }
    } else if (f.y >= keep.y + keep.h - 4) {
      box.h = Math.min(box.h, f.y - CLUSTER_CLEAR - box.y);
    }
  }
  box.w = Math.max(8, box.w);
  box.h = Math.max(8, box.h);
}

function separateClusterBoxes(clusters, keeps) {
  const gap = 8;
  for (let i = 0; i < clusters.length; i += 1) {
    for (let j = i + 1; j < clusters.length; j += 1) {
      const a = clusters[i];
      const b = clusters[j];
      if (!rectsOverlap(a, b, gap)) continue;
      const aLeft = (a.x + a.w / 2) <= (b.x + b.w / 2);
      const L = aLeft ? a : b;
      const R = aLeft ? b : a;
      const lKeep = aLeft ? keeps[i] : keeps[j];
      const rKeep = aLeft ? keeps[j] : keeps[i];
      const split = (Math.min(L.x + L.w, R.x + R.w) + Math.max(L.x, R.x)) / 2;
      const lMaxRight = split - gap / 2;
      const rMinLeft = split + gap / 2;
      L.w = Math.max(lKeep.x + lKeep.w + CLUSTER_PAD_X - L.x, Math.min(L.w, lMaxRight - L.x));
      const right = R.x + R.w;
      R.x = Math.min(rKeep.x - CLUSTER_PAD_X, Math.max(R.x, rMinLeft));
      R.w = Math.max(8, right - R.x);
    }
  }
}

/**
 * END 入边：末段必须水平进入胶囊（与 START 同构）。
 * 跨行时先到 gutter 再竖切，最后 `L capsuleX-6,endCy`，避免 marker 落在竖线上。
 */
export function endJoinPath(fromRightX, midY, capsuleX, endCy) {
  const tip = capsuleX - 6;
  if (Math.abs(midY - endCy) < 1) {
    return `M ${fromRightX},${midY} L ${tip},${endCy}`;
  }
  const gutterX = Math.max(fromRightX + 12, capsuleX - 24);
  return `M ${fromRightX},${midY} L ${gutterX},${midY} L ${gutterX},${endCy} L ${tip},${endCy}`;
}

/** 父节点右侧有检索流水线时，从节点顶边绕过整框再进 END，避免横穿流水线。 */
export function endJoinPathAvoiding(parent, avoid, capsuleX, endCy) {
  const midY = (parent.y || 0) + (parent.h || GRAPH_NODE_H) / 2;
  const fromRight = (parent.x || 0) + (parent.w || GRAPH_NODE_W);
  const tip = capsuleX - 6;
  const corridor = {
    x: fromRight,
    y: Math.min(midY, endCy) - 3,
    w: Math.max(8, tip - fromRight),
    h: Math.abs(endCy - midY) + 6,
  };
  if (!avoid || !rectsOverlap(corridor, avoid, 6)) {
    return endJoinPath(fromRight, midY, capsuleX, endCy);
  }
  const cx = (parent.x || 0) + (parent.w || GRAPH_NODE_W) / 2;
  const clearY = Math.min(parent.y || 0, avoid.y) - 12;
  const busX = Math.min(Math.max(avoid.x + avoid.w + 16, fromRight + 12), tip - 16);
  return `M ${cx},${parent.y || 0} L ${cx},${clearY} L ${busX},${clearY} L ${busX},${endCy} L ${tip},${endCy}`;
}

/**
 * 路径回放步骤：层入口时序 + occ 相邻边（含回边）+ 已渲染的 Agent↔LLM 竖向往返。
 * 未执行节点跳过；llmBranches 未挂上时不插入隐形 LLM。
 * occ 为空时退回已执行 items 布局序。
 * sequential：复合路径按画布路径回放（层入口与 GRAPH_RUN 交错；嵌套 L2 插在触发节点之后）。
 */
export function buildReplaySteps(items, edges, occ, opts = {}) {
  const list = (items || []).map((it, i) => ({ ...it, idx: it.idx != null ? it.idx : i }));
  const live = [];
  if (opts.sequential) {
    const idOf = (it) => (it && (it.id != null ? it.id : it.defNode && it.defNode.id));
    const byId = new Map();
    list.forEach((it) => {
      const id = idOf(it);
      if (id != null) byId.set(id, it);
    });
    const nestedIds = new Set();
    list.forEach((it) => {
      (it.nested || []).forEach((nest) => {
        (nest.nodes || []).forEach((n) => { if (n && n.id != null) nestedIds.add(n.id); });
      });
    });
    const seen = new Set();
    const pushLive = (it) => {
      if (!it || it.executed === false || seen.has(it.idx)) return;
      seen.add(it.idx);
      live.push(it);
      (it.nested || []).forEach((nest) => {
        (nest.nodes || []).forEach((n) => { if (n && n.id != null) pushLive(byId.get(n.id)); });
      });
    };
    list.forEach((it) => {
      if (nestedIds.has(idOf(it))) return;
      pushLive(it);
    });
  } else {
    const hasLayer = list.some((it) => it.isLayerEntry);
    if (hasLayer) {
      list.forEach((it) => { if (it.isLayerEntry && it.executed !== false) live.push(it); });
    }
    const occIds = Array.isArray(occ) ? occ : [];
    if (occIds.length) {
      const byId = new Map();
      list.forEach((it) => {
        if (!it.isLayerEntry && it.defNode && it.defNode.id) byId.set(it.defNode.id, it);
      });
      occIds.forEach((id) => {
        const it = byId.get(id);
        if (it && it.executed !== false) live.push(it);
      });
    } else {
      list.forEach((it) => { if (!it.isLayerEntry && it.executed !== false) live.push(it); });
    }
  }
  const steps = [];
  live.forEach((it, i) => {
    if (i > 0) {
      const from = live[i - 1].idx;
      const to = it.idx;
      const edgeIdx = (edges || []).findIndex((e) => e.from === from && e.to === to);
      if (edgeIdx >= 0) steps.push({ type: 'edge', idx: edgeIdx });
    }
    steps.push({ type: 'node', idx: it.idx });
    (it.llmBranches || []).forEach((_, llmIdx) => {
      steps.push({ type: 'llm', idx: it.idx, llmIdx });
    });
  });
  return steps;
}

export const GRAPH_SKIP_GAP_Y = 28;

function pathPoints(d) {
  return [...String(d || '').matchAll(/(-?[\d.]+),(-?[\d.]+)/g)].map((m) => [Number(m[1]), Number(m[2])]);
}

function orthogonalPath(a, b, opts = {}) {
  const ax = a.x + a.w;
  const ay = a.y + a.h / 2;
  const bx = b.x;
  const by = b.y + b.h / 2;
  const backedge = !!opts.backedge;
  const peakY = Math.min(a.y, b.y) - GRAPH_SKIP_GAP_Y;
  if (opts.skip) {
    return `M ${ax},${ay} L ${ax + 10},${ay} L ${ax + 10},${peakY} L ${bx - 10},${peakY} L ${bx - 10},${by} L ${bx - 6},${by}`;
  }
  if (backedge && opts.toRouter) {
    const cx = b.x + b.w / 2;
    const lane = Math.abs(opts.laneOffset || 0);
    if (opts.toBottom) {
      const fx = a.x + a.w / 2;
      const fy = a.y + a.h;
      const botY = b.y + b.h;
      const dropY = Math.max(fy, botY) + 28 + lane;
      return `M ${fx},${fy} L ${fx},${dropY} L ${cx},${dropY} L ${cx},${botY + 4}`;
    }
    const fx = a.x + a.w / 2;
    const fy = a.y;
    const topY = b.y;
    const roofY = opts.roofY != null ? opts.roofY : (Math.min(fy, topY) - 40 - lane);
    return `M ${fx},${fy} L ${fx},${roofY} L ${cx},${roofY} L ${cx},${topY - 4}`;
  }
  if (backedge && b.x < a.x) {
    const gutter = (b.x + b.w + a.x) / 2 + (opts.laneOffset || 0);
    const tip = b.x + b.w + 6;
    return `M ${a.x},${ay} L ${gutter},${ay} L ${gutter},${by} L ${tip},${by}`;
  }
  if (!backedge && b.x > a.x) {
    const gap = Math.max(48, bx - ax);
    const stub = Math.min(20, Math.max(14, gap * 0.16));
    const inboundLen = Math.max(28, gap * 0.32);
    const tip = bx - 6;
    const corridor = {
      x: ax,
      y: Math.min(ay, by) - 3,
      w: Math.max(8, tip - ax),
      h: Math.abs(by - ay) + 6,
    };
    if (opts.avoid && rectsOverlap(corridor, opts.avoid, 6)) {
      const cx = a.x + a.w / 2;
      const clearY = Math.min(a.y, opts.avoid.y) - 12;
      const busX = Math.min(Math.max(opts.avoid.x + opts.avoid.w + 16, ax + 12), tip - 16);
      return `M ${cx},${a.y} L ${cx},${clearY} L ${busX},${clearY} L ${busX},${by} L ${tip},${by}`;
    }
    if (Math.abs(ay - by) < 1) {
      return `M ${ax},${ay} L ${bx - 6},${by}`;
    }
    const shared = opts.midX != null ? opts.midX : ax + stub;
    const busX = Math.min(Math.max(shared, ax + stub), tip - inboundLen);
    return `M ${ax},${ay} L ${busX},${ay} L ${busX},${by} L ${tip},${by}`;
  }
  const loopX = Math.min(a.x, b.x) - 32 - Math.abs(opts.laneOffset || 0);
  return `M ${a.x},${ay} L ${loopX},${ay} L ${loopX},${by} L ${bx},${by}`;
}

/**
 * 分层 DAG 布局：同层 x 对齐、层内垂直居中；菱形仅 cond 目标 ≥ 3。
 * opts.layerEntries: [{id,label}] 前置 L0/L1；CHAT 09-A 不要传。
 * opts.executedNodeIds: 本 trace occ；层入口始终接到定义根；occ[0]≠根时另画 skip。
 * opts.graphLabel: 虚线框标题（TransferGraph）。
 * opts.extraBelowById: 节点 id → 额外下移（展开原子步骤时给 LLM 留空）。
 * opts.satPadById: 节点 id → { right, above, below }，检索流水线侧挂时扩虚线框和 END。
 */
export function layoutDefinitionGraph(def, opts = {}) {
  if (!def || !Array.isArray(def.nodes) || def.nodes.length === 0) {
    return { nodes: [], edges: [], end: null, cluster: null, vbW: 400, vbH: 200 };
  }
  const layerEntries = Array.isArray(opts.layerEntries) ? opts.layerEntries : [];
  const prefixN = layerEntries.length;
  const nodeIds = def.nodes.map((n) => n.id);
  const allFwd = [];
  const condCountByFrom = {};
  for (const e of def.edges || []) {
    if (e.cond) {
      const targets = Object.entries(e.cond).filter(([, to]) => nodeIds.includes(to));
      condCountByFrom[e.from] = targets.length;
      for (const [label, to] of targets) {
        allFwd.push({ from: e.from, to, label, cond: { [label]: to } });
      }
    } else if (e.to && nodeIds.includes(e.to)) {
      allFwd.push({ from: e.from, to: e.to, label: null, cond: null });
    }
  }

  const inCount = {};
  nodeIds.forEach((id) => { inCount[id] = 0; });
  for (const e of allFwd) {
    if (e.from !== e.to && inCount[e.to] != null) inCount[e.to] += 1;
  }
  const adj = {};
  nodeIds.forEach((id) => { adj[id] = []; });
  for (const e of allFwd) {
    if (adj[e.from] && e.from !== e.to) adj[e.from].push(e.to);
  }

  const occSeq = Array.isArray(opts.executedNodeIds) ? opts.executedNodeIds.filter((id) => nodeIds.includes(id)) : [];
  const layerOf = {};
  const roots = nodeIds.filter((id) => inCount[id] === 0);
  const startNodes = roots.length ? roots : [occSeq[0] || nodeIds[0]];
  startNodes.forEach((id) => { layerOf[id] = 0; });
  const queue = [...startNodes];
  while (queue.length) {
    const u = queue.shift();
    for (const v of adj[u] || []) {
      if (!nodeIds.includes(v)) continue;
      const nextLayer = (layerOf[u] || 0) + 1;
      if (layerOf[v] == null) {
        layerOf[v] = nextLayer;
        queue.push(v);
      } else if (layerOf[v] > 0 && nextLayer > layerOf[v] && layerOf[v] >= layerOf[u]) {
        // ignore back-edges to earlier or equal layers
      }
    }
  }
  nodeIds.forEach((id) => { if (layerOf[id] == null) layerOf[id] = 0; });
  // 当最短路 BFS 把连续执行的两个节点压进同一列（如 paramRouter→resolveFundNode 与 paramRouter→riskCheckNode），
  // 将后继主干节点顺推到下一列，避免主路径在同列内上下折返。
  if (occSeq.length >= 2) {
    const baseLayer = { ...layerOf };
    for (let i = 0; i + 1 < occSeq.length; i += 1) {
      const u = occSeq[i];
      const v = occSeq[i + 1];
      if (u === v || !(adj[u] || []).includes(v)) continue;
      if (layerOf[v] === layerOf[u]) {
        layerOf[v] = layerOf[u] + 1;
        const propQ = [v];
        const visitedProp = new Set([v]);
        while (propQ.length) {
          const cur = propQ.shift();
          for (const nxt of adj[cur] || []) {
            if (!nodeIds.includes(nxt) || visitedProp.has(nxt)) continue;
            if ((baseLayer[nxt] ?? 0) > (baseLayer[cur] ?? 0) && layerOf[nxt] <= layerOf[cur]) {
              layerOf[nxt] = layerOf[cur] + 1;
              visitedProp.add(nxt);
              propQ.push(nxt);
            }
          }
        }
      }
    }
  }
  if (prefixN > 0) {
    nodeIds.forEach((id) => { layerOf[id] += prefixN; });
  }

  const byLayer = {};
  layerEntries.forEach((entry, i) => {
    (byLayer[i] ||= []).push(entry.id);
  });
  for (const n of def.nodes) {
    const L = layerOf[n.id];
    (byLayer[L] ||= []).push(n.id);
  }
  const layers = Object.keys(byLayer).map(Number).sort((a, b) => a - b);
  const extraBelowById = opts.extraBelowById || {};
  const satPadById = opts.satPadById || {};
  const occIdsRaw = Array.isArray(opts.executedNodeIds) ? opts.executedNodeIds.filter((id) => nodeIds.includes(id)) : [];
  const occSet = new Set(occIdsRaw);
  const foldedIdSet = new Set(def.nodes.filter((n) => n.isFoldedCluster).map((n) => n.id));
  minimizeLayerCrossings(layers, byLayer, allFwd, occSet, foldedIdSet);
  const yById = computeLayerYPositions({
    layers,
    byLayer,
    occ: occIdsRaw,
    layerEntryIds: layerEntries.map((e) => e.id),
    extraBelowById,
    nodeGapY: GRAPH_NODE_GAP_Y,
    nodeH: GRAPH_NODE_H,
    marginY: GRAPH_MARGIN_Y,
    allFwd,
  });

  const positions = {};
  let x = GRAPH_GRID_X0;
  for (const L of layers) {
    const ids = byLayer[L];
    ids.forEach((id) => {
      positions[id] = {
        id,
        x,
        y: yById[id] ?? GRAPH_MARGIN_Y,
        w: GRAPH_NODE_W,
        h: GRAPH_NODE_H,
        layer: L,
      };
    });
    const right = Math.max(0, ...ids.map((id) => satPadById[id]?.right || 0));
    x += Math.max(GRAPH_LAYER_GAP_X, GRAPH_NODE_W + right + 40);
  }

  const nodes = [
    ...layerEntries.map((e) => ({
      ...positions[e.id],
      label: e.label || e.id,
      isRouter: false,
      condTargetCount: 0,
      isLayerEntry: true,
    })),
    ...def.nodes.map((n) => ({
      ...positions[n.id],
      label: n.label || n.id,
      isRouter: !n.isFoldedCluster && (n.preserveRouter === true || (condCountByFrom[n.id] || 0) >= 3),
      condTargetCount: condCountByFrom[n.id] || 0,
      ...(n.isFoldedCluster ? {
        isFoldedCluster: true,
        foldedNodeIds: n.foldedNodeIds,
        foldedLabels: n.foldedLabels,
        foldedCount: n.foldedCount,
      } : {}),
    })),
  ];

  const firstRootId = startNodes[0];
  const occ = Array.isArray(opts.executedNodeIds) ? opts.executedNodeIds.filter((id) => nodeIds.includes(id)) : [];
  const extraFwd = [];
  for (let i = 0; i + 1 < layerEntries.length; i += 1) {
    extraFwd.push({ from: layerEntries[i].id, to: layerEntries[i + 1].id, label: null, cond: null, skip: false });
  }
  if (layerEntries.length && firstRootId) {
    extraFwd.push({
      from: layerEntries[layerEntries.length - 1].id,
      to: firstRootId,
      label: null,
      cond: null,
      skip: false,
    });
  }
  const liveEntry = occ[0];
  if (layerEntries.length && liveEntry && liveEntry !== firstRootId) {
    extraFwd.push({
      from: layerEntries[layerEntries.length - 1].id,
      to: liveEntry,
      label: null,
      cond: null,
      skip: true,
    });
  }
  const pathSrc = [...extraFwd, ...allFwd];

  const midXByFrom = {};
  for (const e of pathSrc) {
    const a = positions[e.from];
    const b = positions[e.to];
    if (!a || !b || e.from === e.to) continue;
    const backedge = b.layer <= a.layer;
    if (!backedge && b.x > a.x && midXByFrom[e.from] == null) {
      const gap = Math.max(48, b.x - (a.x + a.w));
      midXByFrom[e.from] = a.x + a.w + Math.max(36, gap * 0.42);
    }
  }

  const graphPositions = def.nodes.map((n) => positions[n.id]).filter(Boolean);

  const laidEdges = [];
  let backLane = 0;
  for (const e of pathSrc) {
    const a = positions[e.from];
    const b = positions[e.to];
    if (!a || !b) continue;
    if (e.from === e.to) {
      // Keep an explicit definition self-edge. Repetition counts alone never create one.
      // Left-side ports avoid atomic satellites below/right and the graph title above.
      const y1 = a.y + a.h * 0.25, y2 = a.y + a.h * 0.75;
      laidEdges.push({ from: e.from, to: e.to, label: e.label, cond: e.cond,
        d: `M ${a.x},${y1} L ${a.x - 24},${y1} L ${a.x - 24},${y2} L ${a.x - 2},${y2}`,
        backedge: true, horizontal: false, skip: false });
      continue;
    }
    const backedge = b.layer <= a.layer;
    const horizontal = !backedge && Math.abs(a.y - b.y) < 1;
    const toRouter = (condCountByFrom[e.to] || 0) >= 3;
    const laneOffset = backedge ? ((backLane++ % 4) * 8 - 12) : 0;
    const fromTop = !Object.values(positions).some((n) => {
      if (n.id === a.id || Math.abs((n.x || 0) - a.x) >= 1 || (n.y || 0) >= a.y - 8) return false;
      return pathSrc.some((pe) => (
        pe.from !== pe.to
        && ((pe.from === a.id && pe.to === n.id) || (pe.to === a.id && pe.from === n.id))
      ));
    });
    const toBottom = !!(backedge && toRouter && !fromTop);
    let roofY;
    if (backedge && toRouter && fromTop) {
      const above = Object.values(positions).filter((n) => (
        n.id !== a.id
        && Math.abs((n.x || 0) - a.x) < 1
        && (n.y || 0) < a.y - 8
      ));
      roofY = above.length
        ? (Math.max(...above.map((n) => n.y + n.h)) + a.y) / 2 + (laneOffset || 0)
        : Math.min(a.y, b.y) - 40 - Math.abs(laneOffset || 0);
    }
    const fromPad = satPadById[e.from] || {};
    const avoid = fromPad.right
      ? {
        x: a.x + a.w + GRAPH_SAT_SIDE_GAP,
        y: a.y - (fromPad.above || 0),
        w: Math.max(0, fromPad.right - GRAPH_SAT_SIDE_GAP),
        h: a.h + (fromPad.above || 0) + (fromPad.below || 0),
      }
      : null;
    laidEdges.push({
      from: e.from,
      to: e.to,
      label: e.label,
      cond: e.cond,
      d: orthogonalPath(a, b, {
        midX: midXByFrom[e.from],
        laneOffset,
        backedge,
        skip: !!e.skip,
        toRouter,
        fromTop,
        fromBottom: !fromTop,
        toBottom,
        roofY,
        avoid,
      }),
      backedge,
      horizontal: horizontal && !e.skip,
      skip: !!e.skip,
    });
  }

  let cluster = null;
  if (graphPositions.length) {
    const padX = 28;
    const padY = 22;
    let minX = Math.min(...graphPositions.map((n) => n.x));
    let minY = Math.min(...graphPositions.map((n) => n.y - ((satPadById[n.id] || {}).above || 0)));
    let maxXc = Math.max(...graphPositions.map((n) => n.x + n.w + ((satPadById[n.id] || {}).right || 0)));
    let maxYc = Math.max(...graphPositions.map((n) => (
      n.y + n.h + Math.max(extraBelowById[n.id] || 0, (satPadById[n.id] || {}).below || 0)
    )));
    const colLeft = minX;
    const colRight = maxXc;
    for (const e of laidEdges) {
      for (const [x, y] of pathPoints(e.d)) {
        if (x < colLeft - 8 || x > colRight + 8) continue;
        minX = Math.min(minX, x);
        maxXc = Math.max(maxXc, x);
        minY = Math.min(minY, y);
        maxYc = Math.max(maxYc, y);
      }
    }
    cluster = {
      x: minX - padX,
      y: minY - padY,
      w: (maxXc + padX) - (minX - padX),
      h: (maxYc + padY) - (minY - padY),
      label: opts.graphLabel || def.graphId || def.name || 'Graph',
    };
    const keep = { x: minX, y: minY, w: maxXc - minX, h: maxYc - minY };
    const graphIds = new Set(graphPositions.map((n) => n.id));
    const foreign = nodes.filter((n) => !graphIds.has(n.id)).map((n) => ({
      x: n.x, y: n.y, w: n.w, h: n.h,
    }));
    shrinkClusterFromForeign(cluster, foreign, keep);
  }

  const fwdFrom = new Set(laidEdges.filter((e) => !e.backedge).map((e) => e.from));
  const terminals = nodes.filter((n) => !fwdFrom.has(n.id));
  const maxX = Math.max(
    400,
    ...nodes.map((n) => n.x + n.w + ((satPadById[n.id] || {}).right || 0)),
  );
  const maxY = Math.max(200, ...nodes.map((n) => n.y + n.h));
  const endCy = terminals.length
    ? terminals.reduce((s, n) => s + n.y + n.h / 2, 0) / terminals.length
    : GRAPH_MARGIN_Y + GRAPH_NODE_H / 2;
  const end = {
    x: maxX + GRAPH_END_GAP,
    y: endCy - 18,
    w: 64,
    h: 36,
    cy: endCy,
  };
  return { nodes, edges: laidEdges, end, cluster, vbW: end.x + end.w + 24, vbH: Math.max(maxY + 90, cluster ? cluster.y + cluster.h + 24 : 0) };
}

function atomicChildCount(span) {
  return atomicSatellitesOf(span).length;
}

function sideCenter(n, side) {
  const cx = n.x + n.w / 2;
  const cy = n.y + n.h / 2;
  if (side === 'left') return { x: n.x, y: cy };
  if (side === 'right') return { x: n.x + n.w, y: cy };
  if (side === 'top') return { x: cx, y: n.y };
  return { x: cx, y: n.y + n.h };
}

function stubOut(pt, side, dist) {
  if (side === 'left') return { x: pt.x - dist, y: pt.y };
  if (side === 'right') return { x: pt.x + dist, y: pt.y };
  if (side === 'top') return { x: pt.x, y: pt.y - dist };
  return { x: pt.x, y: pt.y + dist };
}

function defaultFromSide(a, b) {
  const dx = (b.x + b.w / 2) - (a.x + a.w / 2);
  const dy = (b.y + b.h / 2) - (a.y + a.h / 2);
  if (Math.abs(dx) >= Math.abs(dy)) return dx >= 0 ? 'right' : 'left';
  return dy >= 0 ? 'bottom' : 'top';
}

function defaultToSide(a, b) {
  const dx = (b.x + b.w / 2) - (a.x + a.w / 2);
  const dy = (b.y + b.h / 2) - (a.y + a.h / 2);
  if (Math.abs(dx) >= Math.abs(dy)) return dx >= 0 ? 'left' : 'right';
  return dy >= 0 ? 'top' : 'bottom';
}

function pickFreeSide(n, used, toward, preferred) {
  const taken = used.get(n.id) || new Set();
  if (preferred && !taken.has(preferred)) return preferred;
  const tx = toward.x + toward.w / 2;
  const ty = toward.y + toward.h / 2;
  const sides = ['bottom', 'left', 'right', 'top'];
  const free = sides.filter((s) => !taken.has(s));
  const pool = free.length ? free : sides;
  return pool.slice().sort((s1, s2) => {
    const p1 = sideCenter(n, s1);
    const p2 = sideCenter(n, s2);
    const d1 = (p1.x - tx) ** 2 + (p1.y - ty) ** 2;
    const d2 = (p2.x - tx) ** 2 + (p2.y - ty) ** 2;
    return d1 - d2;
  })[0];
}

function occupySide(used, id, side) {
  if (!used.has(id)) used.set(id, new Set());
  used.get(id).add(side);
}

function portEdgePath(a, fromSide, b, toSide) {
  const p = sideCenter(a, fromSide);
  const q = sideCenter(b, toSide);
  const s = stubOut(p, fromSide, 14);
  const inbound = stubOut(q, toSide, 6);
  if (fromSide === 'left' && toSide === 'right') {
    const gutter = (b.x + b.w + a.x) / 2;
    if (Math.abs(p.y - inbound.y) < 1) {
      return { d: `M ${p.x},${p.y} L ${inbound.x},${inbound.y}`, horizontal: true };
    }
    return {
      d: `M ${p.x},${p.y} L ${gutter},${p.y} L ${gutter},${inbound.y} L ${inbound.x},${inbound.y}`,
      horizontal: false,
    };
  }
  if (fromSide === 'right' && toSide === 'left') {
    if (Math.abs(p.y - inbound.y) < 1) {
      return { d: `M ${p.x},${p.y} L ${inbound.x},${inbound.y}`, horizontal: true };
    }
    const gutterX = a.x + a.w + Math.max(12, (b.x - (a.x + a.w)) / 2);
    return {
      d: `M ${p.x},${p.y} L ${gutterX},${p.y} L ${gutterX},${inbound.y} L ${inbound.x},${inbound.y}`,
      horizontal: false,
    };
  }
  if (fromSide === 'bottom' && toSide === 'right') {
    return {
      d: `M ${p.x},${p.y} L ${p.x},${inbound.y} L ${inbound.x},${inbound.y}`,
      horizontal: false,
    };
  }
  if (fromSide === 'bottom' && toSide === 'top') {
    return { d: `M ${p.x},${p.y} L ${inbound.x},${inbound.y}`, horizontal: false };
  }
  return {
    d: `M ${p.x},${p.y} L ${s.x},${s.y} L ${inbound.x},${s.y} L ${inbound.x},${inbound.y}`,
    horizontal: false,
  };
}

function compositeEdgePath(a, b, opts = {}) {
  const fromSide = opts.fromSide || defaultFromSide(a, b);
  const toSide = opts.toSide || defaultToSide(a, b);
  return portEdgePath(a, fromSide, b, toSide);
}

/**
 * 多意图 / 多 GRAPH_RUN 运行路径：按结构树对象层级画已执行步骤。
 * 每个顶层 GRAPH_RUN 一列虚线框；嵌套 L2（transfer_agent 内的 TransferGraph）挂在
 * 触发它的图节点右侧，走完再回到下一编排节点（conditionCheck / summarizeNode）。
 * 不把 Interpret 定义里的灰 askProductName 画进对比场景。
 */
export function layoutCompositeRunPath(tvd, opts = {}) {
  // 原子模式是默认布局：始终预留卫星空间。expandAtomic 只控制是否画出 LLM。
  void opts.expandAtomic;
  const slots = buildCompositeSlots(tvd);
  const nodes = [];
  const clusters = [];
  const totalByName = {};
  const seenByName = {};
  const slotColumns = [];

  const bumpName = (span) => {
    const name = shortGraphName(span);
    totalByName[name] = (totalByName[name] || 0) + 1;
  };
  for (const slot of slots) {
    if (slot.kind === 'graph') bumpName(slot.span);
  }
  for (const run of graphRunSpans(tvd)) {
    if (isNestedGraphRun(run, tvd)) bumpName(run);
  }

  const pushLaid = (partial) => {
    const node = {
      w: GRAPH_NODE_W,
      h: GRAPH_NODE_H,
      isRouter: false,
      executed: true,
      ...partial,
    };
    nodes.push(node);
    return node;
  };

  const satPad = GRAPH_SAT_SIDE_GAP + GRAPH_SAT_W;
  const defaultGutter = GRAPH_COMPOSITE_COL_GAP - GRAPH_NODE_W;
  const padsForSpans = (spans) => {
    let left = 0;
    let right = 0;
    (spans || []).forEach((sp, i) => {
      const sats = atomicSatellitesOf(sp);
      if (!sats.length) return;
      const { serial } = partitionSerialStub(sats);
      if (serial.length) {
        const pad = serialStubPad(serial.length);
        right = Math.max(right, pad.right);
      }
      if (nestedGraphRunsOf(sp, tvd).length > 0) {
        left = Math.max(left, satPad);
        return;
      }
      if (i + 1 < spans.length) right = Math.max(right, satPad);
    });
    return { left, right };
  };
  const extraYForSpan = (sp, spans, i) => {
    if (atomicChildCount(sp) <= 0) return 0;
    if (partitionSerialStub(atomicSatellitesOf(sp)).serial.length) return atomicExtraBelow(sp);
    if (nestedGraphRunsOf(sp, tvd).length > 0) return 0;
    if (i + 1 < spans.length) return 0;
    return atomicExtraBelow(sp);
  };

  const pendingClusters = [];
  let rightEdge = GRAPH_GRID_X0 - defaultGutter;
  for (const slot of slots) {
    if (slot.kind === 'layer' || slot.kind === 'orch') {
      const rightSat = 0;
      const x = rightEdge + defaultGutter;
      const id = slot.kind === 'layer' ? `__layer:${slot.span.id}` : `__orch:${slot.span.id}`;
      const laid = pushLaid({
        id,
        label: slot.kind === 'orch' ? '编排' : slot.span.name,
        x,
        y: GRAPH_MARGIN_Y,
        layer: 0,
        slotKind: slot.kind,
        span: slot.span,
        llms: slot.llms || [],
      });
      slotColumns.push({ kind: slot.kind, nodes: [laid] });
      rightEdge = x + GRAPH_NODE_W + rightSat;
      continue;
    }

    const inners = (slot.nodes && slot.nodes.length) ? slot.nodes : [slot.span];
    const pads = padsForSpans(inners);
    const x = Math.max(
      rightEdge + defaultGutter,
      rightEdge + CLUSTER_CLEAR + pads.left + CLUSTER_PAD_X,
    );
    let y = GRAPH_MARGIN_Y;
    const columnNodes = [];
    inners.forEach((sp, i) => {
      const nodeId = sp.type === 'node' ? (sp.nodeId || sp.name) : shortGraphName(sp);
      const extra = extraYForSpan(sp, inners, i);
      const laid = pushLaid({
        id: `${slot.span.id}:${nodeId}:${i}`,
        label: nodeId,
        x,
        y,
        layer: i,
        slotKind: 'graph',
        span: sp,
        graphSpan: slot.span,
        extraBelow: extra,
        satBelowH: extra > 0 ? atomicExtraBelow(sp) : 0,
      });
      columnNodes.push(laid);
      y += GRAPH_NODE_GAP_Y + extra;
    });
    const extras = appendUnexecutedCompletePath(tvd, columnNodes, x, y);
    extras.forEach((extra) => {
      nodes.push(extra);
      columnNodes.push(extra);
    });
    pendingClusters.push({ span: slot.span, nodes: columnNodes });
    slotColumns.push({ kind: 'graph', nodes: columnNodes });

    let nestedRight = x + GRAPH_NODE_W + pads.right;
    columnNodes.forEach((pn) => {
      if (!pn.span) return;
      const nestedRuns = nestedGraphRunsOf(pn.span, tvd);
      nestedRuns.forEach((run, ri) => {
        const nestedInners = graphNodesOfRun(run);
        const nPads = padsForSpans(nestedInners);
        const nx = Math.max(
          x + (ri + 1) * GRAPH_COMPOSITE_COL_GAP,
          x + GRAPH_NODE_W + pads.right + CLUSTER_PAD_X * 2 + CLUSTER_CLEAR
            + nPads.left + ri * GRAPH_COMPOSITE_COL_GAP,
        );
        let ny = pn.y;
        const nestedLaid = [];
        nestedInners.forEach((sp, i) => {
          const nodeId = sp.type === 'node' ? (sp.nodeId || sp.name) : shortGraphName(sp);
          const extra = extraYForSpan(sp, nestedInners, i);
          const laid = pushLaid({
            id: `${run.id}:${nodeId}:${i}`,
            label: nodeId,
            x: nx,
            y: ny,
            layer: i,
            slotKind: 'graph',
            span: sp,
            graphSpan: run,
            spawnId: pn.id,
            extraBelow: extra,
            satBelowH: extra > 0 ? atomicExtraBelow(sp) : 0,
          });
          nestedLaid.push(laid);
          ny += GRAPH_NODE_GAP_Y + extra;
        });
        pendingClusters.push({ span: run, nodes: nestedLaid });
        pn.nested = (pn.nested || []).concat([{ run, nodes: nestedLaid }]);
        nestedRight = Math.max(nestedRight, nx + GRAPH_NODE_W + nPads.right);
      });
    });
    rightEdge = Math.max(x + GRAPH_NODE_W + pads.right, nestedRight);
  }

  const edges = [];
  const usedPorts = new Map();
  const pushEdge = (a, b, extra = {}) => {
    if (!a || !b) return;
    const fromSide = pickFreeSide(a, usedPorts, b, extra.fromSide || defaultFromSide(a, b));
    const toSide = pickFreeSide(b, usedPorts, a, extra.toSide || defaultToSide(a, b));
    occupySide(usedPorts, a.id, fromSide);
    occupySide(usedPorts, b.id, toSide);
    const { d, horizontal } = compositeEdgePath(a, b, { fromSide, toSide });
    edges.push({
      from: a.id,
      to: b.id,
      cond: extra.cond || null,
      label: extra.label || null,
      d,
      horizontal,
      backedge: false,
      skip: false,
      fromSide,
      toSide,
    });
  };

  for (let i = 0; i + 1 < slotColumns.length; i += 1) {
    const aList = slotColumns[i].nodes;
    const bList = slotColumns[i + 1].nodes;
    if (aList.length && bList.length) pushEdge(aList[aList.length - 1], bList[0]);
  }

  for (const column of slotColumns) {
    if (column.kind !== 'graph') continue;
    const list = column.nodes;
    for (let i = 0; i + 1 < list.length; i += 1) {
      if (list[i].nested && list[i].nested.length) continue;
      pushEdge(list[i], list[i + 1]);
    }
    for (let i = 0; i < list.length; i += 1) {
      const pn = list[i];
      for (const nest of pn.nested || []) {
        if (!nest.nodes.length) continue;
        pushEdge(pn, nest.nodes[0]);
        for (let j = 0; j + 1 < nest.nodes.length; j += 1) {
          pushEdge(nest.nodes[j], nest.nodes[j + 1]);
        }
        const next = list[i + 1];
        if (next) pushEdge(nest.nodes[nest.nodes.length - 1], next);
      }
    }
  }

  const clusterKeeps = [];
  pendingClusters.forEach((group) => {
    if (!group.nodes.length) return;
    const rects = [];
    group.nodes.forEach((n) => {
      rects.push(nodeRect(n));
      const sats = atomicSatellitesOf(n.span);
      if (!sats.length) return;
      atomicSatelliteRects(n, sats, nodes, edges).forEach((box) => rects.push(box));
    });
    const keep = unionRect(rects, 0, 0);
    const box = unionRect(rects, CLUSTER_PAD_X, CLUSTER_PAD_Y);
    const memberIds = new Set(group.nodes.map((n) => n.id));
    const foreign = nodes.filter((n) => !memberIds.has(n.id)).map(nodeRect);
    shrinkClusterFromForeign(box, foreign, keep);
    const gName = shortGraphName(group.span);
    seenByName[gName] = (seenByName[gName] || 0) + 1;
    const label = totalByName[gName] > 1 ? `${gName} #${seenByName[gName]}` : gName;
    clusters.push({ ...box, label });
    clusterKeeps.push(keep);
  });
  separateClusterBoxes(clusters, clusterKeeps);

  const last = nodes[nodes.length - 1];
  const maxX = Math.max(
    400,
    ...nodes.map((n) => n.x + n.w),
    ...clusters.map((c) => c.x + c.w),
  );
  const endCy = last ? last.y + last.h / 2 : GRAPH_MARGIN_Y + GRAPH_NODE_H / 2;
  const end = {
    x: maxX + GRAPH_END_GAP,
    y: endCy - 18,
    w: 64,
    h: 36,
    cy: endCy,
  };
  return {
    nodes,
    edges,
    end,
    clusters,
    cluster: clusters[0] || null,
    vbW: end.x + end.w + 24,
    vbH: Math.max(200, ...nodes.map((n) => n.y + n.h + 90), ...clusters.map((c) => c.y + c.h + 24)),
  };
}

function appendUnexecutedCompletePath(tvd, columnNodes, x, y) {
  const def = tvd && tvd.graphDef;
  if (!def || !Array.isArray(def.nodes) || !columnNodes.length) return [];
  const defIds = new Set(def.nodes.map((n) => n.id));
  const have = new Set(columnNodes.map((n) => n.label));
  const extras = [];
  let nextY = y;
  for (const id of ['prepareSummary', 'summarizeNode']) {
    if (!defIds.has(id) || have.has(id)) continue;
    extras.push({
      id: `__pending:${id}`,
      label: id,
      x,
      y: nextY,
      w: GRAPH_NODE_W,
      h: GRAPH_NODE_H,
      layer: columnNodes.length + extras.length,
      isRouter: false,
      slotKind: 'graph',
      span: null,
      executed: false,
    });
    nextY += GRAPH_NODE_GAP_Y;
  }
  return extras;
}

// Presentation only. Keep raw coverage for timing diagnostics.
export const SHOW_COVERAGE_OVERLAY = false;
