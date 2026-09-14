import { ingestBusinessEvent, fetchBusinessEventCount } from '../api/client';

/**
 * 业务埋点 SDK 封装（V23 M1/M2，§7.1）。
 *
 * 统一收口前端埋点 track 调用，禁止在各组件内散写 fetch。
 * track 事件名 / 属性维度严格对齐任务分解：
 *   track('mbank_card_click',  { session_id, trace_id, agent, card_type, ts })
 *   track('mbank_human_click', { session_id, trace_id, agent, card_type, source, ts })
 *
 * `mbank_human_click` remains a legacy event-plane UI click. It is not the
 * source of BUS-001; BUS-001 is recorded server-side for each matching user
 * message and deliberately does not deduplicate by session_id.
 *
 * 时间统一北京时间（UTC+8），ts 输出 ISO-8601（+08:00）。
 */

const DEFAULT_AGENT = 'bankAssistant';
const MAX_ATTEMPTS = 2;
const diagnostics = {
  attempted: 0,
  delivered: 0,
  failed: 0,
  retries: 0,
  lastStatus: 'idle',
  lastFailureAt: null,
};

/** 当前北京时间 ISO-8601（+08:00） */
function nowBeijingIso() {
  const local = new Date(Date.now() + 8 * 60 * 60000);
  return local.toISOString().replace('Z', '+08:00');
}

function newEventId() {
  if (globalThis.crypto?.randomUUID) {
    return globalThis.crypto.randomUUID();
  }
  return `evt-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 12)}`;
}

/**
 * 通用埋点上报。
 * @param {string} eventName mbank_card_click | mbank_human_click
 * @param {object} props 埋点属性
 */
export async function track(eventName, props = {}) {
  const eventId = props.event_id || newEventId();
  const payload = {
    event_id: eventId,
    session_id: props.session_id || null,
    trace_id: props.trace_id || null,
    user_id: props.user_id || null,
    agent: props.agent || DEFAULT_AGENT,
    event_type: eventName,
    card_type: props.card_type || null,
    source: props.source || null,
    channel: props.channel || null,
    page: props.page || null,
    duration_ms: props.duration_ms ?? null,
    result: props.result || null,
    app_version: props.app_version || null,
    endpoint: props.endpoint || null,
    ts: props.ts || nowBeijingIso(),
  };
  diagnostics.attempted += 1;
  diagnostics.lastStatus = 'sending';
  for (let attempt = 0; attempt < MAX_ATTEMPTS; attempt += 1) {
    try {
      await ingestBusinessEvent(payload);
      diagnostics.delivered += 1;
      diagnostics.lastStatus = 'delivered';
      return;
    } catch {
      if (attempt + 1 < MAX_ATTEMPTS) {
        diagnostics.retries += 1;
        continue;
      }
    }
  }
  diagnostics.failed += 1;
  diagnostics.lastStatus = 'failed';
  diagnostics.lastFailureAt = new Date().toISOString();
  // Keep product actions independent while exposing a safe acceptance signal.
  console.warn('[businessEvents] delivery failed');
}

export function getBusinessEventDiagnostics() {
  return { ...diagnostics };
}

export function resetBusinessEventDiagnosticsForTest() {
  diagnostics.attempted = 0;
  diagnostics.delivered = 0;
  diagnostics.failed = 0;
  diagnostics.retries = 0;
  diagnostics.lastStatus = 'idle';
  diagnostics.lastFailureAt = null;
}

/** 业务引导办理埋点（必传 card_type） */
export function trackCardClick({ session_id, trace_id, agent, card_type, channel, ts }) {
  return track('mbank_card_click', { session_id, trace_id, agent, card_type, channel, ts });
}

/** 旧版转人工入口埋点（必传 source: chat_bar|card_menu|timeout；不投影 BUS-001） */
export function trackHumanClick({ session_id, trace_id, agent, source, channel, ts }) {
  return track('mbank_human_click', { session_id, trace_id, agent, source, channel, ts });
}

/** 查询业务引导办理次数（mbank_card_click） */
export async function getCardClickCount(from, to) {
  return fetchBusinessEventCount('mbank_card_click', from, to);
}

/** 查询旧版转人工入口点击次数（mbank_human_click；不等同 BUS-001） */
export async function getHumanClickCount(from, to) {
  return fetchBusinessEventCount('mbank_human_click', from, to);
}

export default {
  track,
  trackCardClick,
  trackHumanClick,
  getBusinessEventDiagnostics,
  getCardClickCount,
  getHumanClickCount,
};
