import React, { useEffect, useRef, useState } from 'react';
import { TVD_KIND, ic, fmtD, fmtTok, fmtInt } from './tvdTokens';
import { selfDuration, IO_RAW_ENABLED, ioEmptyReason, pairContextTurns } from './tvdModel';
import { getObsRedactUserData } from '../../lib/obsSettings';
import { maskSensitiveText } from '../../utils/observabilityView';

/**
 * InspectorPanel — Inspector 右栏（规格 §6）：全页唯一详情载体。
 *
 * - dhead 对象头：KIND 徽章 + 名称；meta 行首状态 chip + 时长/起点偏移/model/tokens/ttft/nodeId/grp；
 *   ROOT 追加 Tokens 汇总与 thread/采集时间（起点 +0ms 对整图无意义 → 隐藏，§6.1 0904 修订）；
 * - rtabs 轮次 TAB（grp≥2）：全部/#1…#N；「属性」页签组级例外（§5.5）；
 * - dtabs 五页签：输入/输出/用量·时延/属性/事件；纯前端态不进深链；
 * - readmodal 全屏阅读弹层由父级（drawer）统一管理 ESC 分层。
 */

const TABS = [
  { key: 'in', label: '输入' },
  { key: 'out', label: '输出' },
  { key: 'mt', label: '用量·时延' },
  { key: 'at', label: '属性' },
  { key: 'ev', label: '事件' },
];

const STATUS_CHIP = {
  OK: { cls: 'ok', label: '成功' },
  COMPLETED: { cls: 'ok', label: '已完成' },
  SUCCESS: { cls: 'ok', label: '成功' },
  WAITING_USER: { cls: 'warn', label: '等待用户补充' },
  INTERRUPTED: { cls: 'warn', label: '业务中断' },
  REROUTE: { cls: 'warn', label: '重新路由' },
  ERROR: { cls: 'tvd-chip-err', label: '失败' },
  FAILED: { cls: 'tvd-chip-err', label: '失败' },
  ERR: { cls: 'tvd-chip-err', label: '失败' },
};

function statusChipOf(span, tvd) {
  const raw = String((span ? span.outcome : '') || (span ? span.statusCode : '') || tvd.statusCode || 'OK').toUpperCase();
  return STATUS_CHIP[raw] || { cls: '', label: raw === 'UNSET' ? '成功' : raw };
}

export default function InspectorPanel({
  tvd,
  span,
  bodySpanOverride,
  activeTab,
  onTabChange,
  curRound,
  onRoundChange,
  onLocate,
  onOpenReader,
  showLocate = true,
}) {
  if (!span) {
    return (
      <aside className="tvd-detail" id="tvd-detail" data-testid="tvd-detail">
        <div className="tvd-empty" data-testid="tvd-detail-empty">
          未选中对象——点击左侧行或图节点查看详情
        </div>
      </aside>
    );
  }

  // 轮次切换语义（§5.5）：curRound>0 时详情全量重建到该轮子 Span（与他节点同构）；
  // 「属性」页签例外——内容保持组级（按 span 聚合）。
  const shown = bodySpanOverride || span;
  const isRoot = shown.id === tvd.rootId;
  const k = TVD_KIND[shown.type];
  const chip = statusChipOf(shown, tvd);
  const children = tvd.childrenOf.get(shown.id) || [];
  const isAttrsTab = activeTab === 'at';

  // 轮次组：当前 span 属于某 grp（含代表行）
  const roundMembers = span.grp ? (tvd.loopGroups.find((g) => g.key === span.grp)?.members || []) : [];
  const showRtabs = roundMembers.length >= 2 && !isAttrsTab;
  const tabsSpan = isAttrsTab ? span : shown;

  return (
    <aside className="tvd-detail" id="tvd-detail" data-testid="tvd-detail">
      <div className="tvd-dhead">
        <div className="tvd-dtitle" data-testid="tvd-dtitle">
          <span className="tvd-kbadge" title={k.en} style={{ '--kind': k.c, '--kind-ink': k.ink, '--kind-rgb': k.rgb }}>
            {k.label}
          </span>
          {' '}
          {isRoot ? rootTitle(shown, tvd) : shown.name}
        </div>
        <div className="tvd-dmeta" data-testid="tvd-dmeta">
          <span className={`tvd-chip ${chip.cls}`}>
            <span dangerouslySetInnerHTML={ic('check')} />
            {chip.label}
          </span>
          <span className="tvd-tag">
            <span dangerouslySetInnerHTML={ic('clock')} />
            {fmtD(shown.d)}
          </span>
          {!isRoot && <span className="tvd-tag">起点 +{fmtD(shown.s || 0)}</span>}
          {shown.model && <span className="tvd-tag">{shown.model}</span>}
          {shown.tok && (
            <span className="tvd-tag">
              Tokens {fmtTok((shown.tok[0] || 0) + (shown.tok[1] || 0))}
            </span>
          )}
          {shown.stream && shown.ttft != null && <span className="tvd-tag">首 token {fmtD(shown.ttft)}</span>}
          {shown.nodeId && <span className="tvd-tag">node_id={shown.nodeId}</span>}
          {shown.loopCount > 1 && <span className="tvd-tag">循环组 ×{shown.loopCount}</span>}
          {isRoot && <RootMetaTags tvd={tvd} />}
        </div>
        <div className="tvd-dactions">
          {showLocate !== false && (
            <button className="tvd-dbtn" id="tvd-dloc" type="button" onClick={onLocate} data-testid="tvd-dloc">
              在瀑布中定位
            </button>
          )}
        </div>
      </div>

      {showRtabs && (
        <div className="tvd-rtabs" role="tablist" aria-label="轮次切换" data-testid="tvd-rtabs">
          <button
            type="button"
            className={`tvd-rtab${curRound === 0 ? ' on' : ''}`}
            onClick={() => onRoundChange(0)}
          >
            全部
          </button>
          {roundMembers.map((m, i) => (
            <button
              key={m.id}
              type="button"
              className={`tvd-rtab${curRound === i + 1 ? ' on' : ''}`}
              onClick={() => onRoundChange(i + 1)}
            >
              #{i + 1}
            </button>
          ))}
          {curRound > 0 && roundMembers[curRound - 1] && (
            <span className="tvd-rsum">
              #{curRound} · {fmtD(roundMembers[curRound - 1].d)} · 起点 +{fmtD(roundMembers[curRound - 1].s || 0)}
            </span>
          )}
        </div>
      )}

      <div className="tvd-dtabs" role="tablist" aria-label="Span 详情页签">
        {TABS.map((t) => (
          <button
            key={t.key}
            type="button"
            className={`tvd-dtab${activeTab === t.key ? ' on' : ''}`}
            role="tab"
            aria-selected={activeTab === t.key}
            data-tab={t.key}
            onClick={() => onTabChange(t.key)}
            data-testid={`tvd-dtab-${t.key}`}
          >
            {t.label}
          </button>
        ))}
      </div>

      <div className="tvd-dbody" id="tvd-body" data-testid="tvd-dbody">
        {activeTab === 'in' && <IoTab tvd={tvd} span={tabsSpan} isRoot={isRoot} tone="in" onOpenReader={onOpenReader} />}
        {activeTab === 'out' && <IoTab tvd={tvd} span={tabsSpan} isRoot={isRoot} tone="out" onOpenReader={onOpenReader} />}
        {activeTab === 'mt' && <MetricsTab tvd={tvd} span={tabsSpan} isRoot={isRoot} childrenList={isAttrsTab ? tvd.childrenOf.get(span.id) || [] : children} />}
        {activeTab === 'at' && <AttrsTab span={span} isRoot={isRoot} tvd={tvd} />}
        {activeTab === 'ev' && <EventsTab span={tabsSpan} tvd={tvd} />}
      </div>
    </aside>
  );
}

function rootTitle(span, tvd) {
  return `${span.name} 运行 ${tvd.traceId ? `#${tvd.traceId.slice(0, 8)}` : ''}`;
}

function RootMetaTags({ tvd }) {
  const totalIn = tvd.spans.reduce((a, s) => a + (s.tok ? s.tok[0] : 0), 0);
  const totalOut = tvd.spans.reduce((a, s) => a + (s.tok ? s.tok[1] : 0), 0);
  const totalCache = tvd.spans.reduce((a, s) => a + (s.cache || 0), 0);
  return (
    <>
      <span className="tvd-tag" data-testid="tvd-root-tokens">
        Tokens {fmtTok(totalIn + totalOut)}{totalCache > 0 ? ` · 缓存 ${fmtTok(totalCache)}` : ''}
      </span>
      {tvd.traceMeta.sessionId && <span className="tvd-tag">thread {tvd.traceMeta.sessionId}</span>}
      {tvd.traceMeta.userId && <span className="tvd-tag">用户 {tvd.traceMeta.userId}</span>}
    </>
  );
}

/** 输入/输出页签（§6.3 三层投影 + 0905 消息分区）：
 * 输入 = SYSTEM 系统提示词 / CONTEXT 上下文·历史对话（含记忆注入）/ 当前输入 三区（来自 ai.io.prompt 的 [ROLE] 序列）；
 * 输出 = 回复内容 + 流式指标（模型首 token，RUN-004 口径）；L2 截断提示 + L3 rawReserve 关闭态。 */
function IoTab({ tvd, span, isRoot, tone, onOpenReader }) {
  let io;
  let role = tone === 'in' ? 'user' : 'assistant';
  if (isRoot) {
    io = tone === 'in' ? (tvd.rootIo && tvd.rootIo.in) : (tvd.rootIo && tvd.rootIo.out);
  } else {
    io = tone === 'in' ? span.io.in : span.io.out;
  }

  const deterministic = span && span.attributes && span.attributes['routing.mode'] === 'deterministic';
  const redactOn = getObsRedactUserData();

  if (!io || !io.text) {
    return (
      <div>
        {deterministic && (
          <div className="tvd-empty" data-testid="tvd-io-deterministic">
            确定性路由（关键词命中），本层无 LLM 调用，不是漏埋点
          </div>
        )}
        <div className="tvd-empty">{ioEmptyReason(span, tone)}</div>
      </div>
    );
  }

  // 输入页签：有 [ROLE] 消息序列时按 SYSTEM/CONTEXT/当前输入 分区渲染
  const msgs = tone === 'in' ? io.msgs : null;
  const hasSections = msgs && (msgs.system.length > 0 || msgs.history.length > 0 || msgs.current.length > 0);

  return (
    <div className="tvd-sec" data-testid={`tvd-io-${tone}`}>
      {isRoot && (
        <div className="tvd-sect">
          {tone === 'in' ? '业务原始输入' : '业务最终输出'}
        </div>
      )}

      {deterministic && (
        <div className="tvd-empty" data-testid="tvd-io-deterministic" style={{ marginBottom: 8 }}>
          确定性路由（关键词命中），本层无 LLM 调用，不是漏埋点
        </div>
      )}
      {hasSections ? (
        <>
          {msgs.system.length > 0 && (
            <MsgSection
              testid="tvd-io-system"
              title={`SYSTEM 系统提示词（${msgs.system.length} 条）`}
              messages={msgs.system}
              onOpenReader={onOpenReader}
            />
          )}
          {msgs.history.length > 0 && (
            <ContextTurnsSection history={msgs.history} onOpenReader={onOpenReader} />
          )}
          {msgs.current.length > 0 && (
            <MsgSection
              testid="tvd-io-current"
              title="当前输入（USER）"
              messages={msgs.current}
              onOpenReader={onOpenReader}
            />
          )}
        </>
      ) : (
        <MessageCard text={io.text} role={role} onOpenReader={onOpenReader} readTestId={`tvd-io-read-${tone}`} />
      )}

      {tone === 'out' && span.stream && span.ttft != null && (
        <div className="tvd-sec">
          <div className="tvd-sect">流式指标</div>
          <div className="tvd-statgrid" data-testid="tvd-stream-metrics">
            <div className="tvd-stat">
              <div className="k">模型首 token</div>
              <div className="v" style={{ color: '#d46b08' }}>{fmtD(span.ttft)}</div>
            </div>
            <div className="tvd-stat">
              <div className="k">生成时长</div>
              <div className="v">{fmtD(span.d)}</div>
            </div>
          </div>
        </div>
      )}

      {io.truncated && (
        <div className="tvd-mtag" style={{ margin: '0 10px 8px', display: 'inline-block' }}>
          已截断，共 {fmtInt(io.total)} 字符
        </div>
      )}
      {redactOn && !IO_RAW_ENABLED && (
        <div className="tvd-rawreserve" title="查询侧脱敏生效中">
          <span dangerouslySetInnerHTML={ic('eye')} />
          <span>显示原文 · 未启用（查询侧脱敏生效中）</span>
        </div>
      )}
    </div>
  );
}

/** 消息分区（SYSTEM / 当前输入）：分组标题 + 逐条消息卡。CONTEXT 走轮次表。 */
function MsgSection({ title, messages, onOpenReader, testid }) {
  return (
    <div data-testid={testid}>
      <div className="tvd-sect">{title}</div>
      {messages.map((m, i) => (
        <MessageCard key={i} text={m.text} role={m.role.toLowerCase()} onOpenReader={onOpenReader} compact />
      ))}
    </div>
  );
}

function ContextTurnsSection({ history, onOpenReader }) {
  const turns = pairContextTurns(history);
  return (
    <div data-testid="tvd-io-context">
      <div className="tvd-sect">
        {`CONTEXT 上下文 · 历史对话（${turns.length} 轮，含记忆注入）`}
      </div>
      <table className="tvd-ctx-turns" data-testid="tvd-io-context-turns">
        <thead>
          <tr>
            <th>轮次</th>
            <th>问</th>
            <th>答</th>
          </tr>
        </thead>
        <tbody>
          {turns.map((t) => (
            <tr key={t.n}>
              <td className="tvd-ctx-n">第 {t.n} 轮</td>
              <td><ContextCell text={t.q ? t.q.text : ''} onOpenReader={onOpenReader} /></td>
              <td><ContextCell text={t.a ? t.a.text : ''} onOpenReader={onOpenReader} /></td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function ContextCell({ text, onOpenReader }) {
  const value = text == null ? '' : String(text);
  if (!value.trim()) return <span className="tvd-ctx-empty">—</span>;
  return (
    <div className="tvd-ctx-cell">
      <div className="tvd-ctx-text">{value}</div>
      <button className="tvd-read" type="button" onClick={() => onOpenReader(value)}>全屏查看</button>
    </div>
  );
}

/** 消息卡（demo msgHTML 同构）：role 头 + 字数/脱敏标记 + 复制/全屏查看 + 正文。 */
function MessageCard({ text, role, onOpenReader, readTestId }) {
  return (
    <div className="tvd-msg">
      <div className="tvd-msgh">
        <span className={`tvd-role ${role}`}>{role.toUpperCase()}</span>
        {getObsRedactUserData() && <span className="tvd-mtag">已脱敏</span>}
        <span className="tvd-mtag">{text.length} 字</span>
        <CopyButton text={text} />
        <button className="tvd-read" type="button" onClick={() => onOpenReader(text)} data-testid={readTestId}>
          全屏查看
        </button>
      </div>
      <div className="tvd-msgc" data-testid="tvd-msgc">{text}</div>
    </div>
  );
}

function CopyButton({ text, label = '复制' }) {
  const [done, setDone] = useState(false);
  const timer = useRef(null);
  useEffect(() => () => clearTimeout(timer.current), []);
  const onCopy = () => {
    const fallback = () => {
      const ta = document.createElement('textarea');
      ta.value = text;
      ta.style.cssText = 'position:fixed;opacity:0;left:-9999px';
      document.body.appendChild(ta);
      ta.select();
      try { document.execCommand('copy'); } catch (e) { /* noop */ }
      ta.remove();
    };
    try {
      if (navigator.clipboard && navigator.clipboard.writeText) {
        navigator.clipboard.writeText(text).catch(fallback);
      } else fallback();
    } catch (e) { fallback(); }
    setDone(true);
    clearTimeout(timer.current);
    timer.current = setTimeout(() => setDone(false), 900);
  };
  return (
    <button className="tvd-read" type="button" onClick={onCopy} data-copied={done || undefined}>
      {done ? '已复制' : label}
    </button>
  );
}

/** 用量·时延页签（demo mt tab 同构）：时间分解条（自身/子级）+ Token 用量表（输入/输出/成本）。
 * 0905 对齐 DEMO：移除自加 statgrid 与「占 E2E 首响」；ROOT 隐藏父级偏移行。 */
function MetricsTab({ tvd, span, isRoot, childrenList }) {
  const selfMs = selfDuration(span, childrenList);
  const childSum = Math.max(0, span.d - selfMs);
  const total = Math.max(1, span.d);
  const k = TVD_KIND[span.type];

  return (
    <div className="tvd-sec" data-testid="tvd-tab-mt">
      <div className="tvd-sect">时间分解</div>
      <div className="tvd-tbreak" data-testid="tvd-tbreak">
        <i style={{ width: `${(selfMs / total) * 100}%`, background: k.c }} title={`自身执行 ${fmtD(selfMs)}`} />
        <i style={{ width: `${(childSum / total) * 100}%`, background: '#e5e5e5' }} title={`子级调用 ${fmtD(childSum)}`} />
      </div>
      <span style={{ fontFamily: 'var(--tvd-font-mono)', fontSize: 11.5, color: 'rgba(0,0,0,.55)' }} data-testid="tvd-tbreak-text">
        {isRoot ? '' : `起点偏移 +${fmtD(span.s || 0)}（相对 Trace 起点，不计入本段时长）｜ `}
        自身 <b style={{ color: k.c }}>{fmtD(selfMs)}</b> ｜ 子级 {fmtD(childSum)}
      </span>

      <div style={{ marginTop: 14 }}>
        <div className="tvd-sect">Token 用量</div>
        <table className="tvd-kvt" data-testid="tvd-token-table">
          <tbody>
            <tr>
              <td>输入 tokens</td>
              <td style={{ fontFamily: 'var(--tvd-font-mono)' }}>
                {span.tok ? fmtInt(span.tok[0] || 0) : '—'}
                {span.cache != null && span.cache > 0 && (
                  <span style={{ color: '#d48806' }}>{` (缓存命中 ${fmtInt(span.cache)})`}</span>
                )}
              </td>
            </tr>
            <tr>
              <td>输出 tokens</td>
              <td style={{ fontFamily: 'var(--tvd-font-mono)' }}>{span.tok ? fmtInt(span.tok[1] || 0) : '—'}</td>
            </tr>
            <tr>
              <td>总 tokens</td>
              <td style={{ fontFamily: 'var(--tvd-font-mono)' }}>{span.tok ? fmtInt((span.tok[0] || 0) + (span.tok[1] || 0)) : '—'}</td>
            </tr>
            <tr>
              <td>成本</td>
              <td style={{ fontFamily: 'var(--tvd-font-mono)' }}>—</td>
            </tr>
          </tbody>
        </table>
        {span.stream && span.ttft != null && (
          <p style={{ fontSize: 11, color: 'var(--tvd-text-3)', marginTop: 5 }} data-testid="tvd-mt-ttft">
            模型首 token（RUN-004 口径）：<span style={{ fontFamily: 'var(--tvd-font-mono)' }}>{fmtD(span.ttft)}</span>
          </p>
        )}
      </div>

      {span.loopRep && span.loopCount > 1 && (
        <p style={{ color: 'var(--tvd-text-2)', marginTop: 8 }} data-testid="tvd-loop-agg">
          循环组合计 ↑{fmtTok(span.loopTokens)} tokens · {span.loopCount} 轮
        </p>
      )}
    </div>
  );
}

/** 属性页签（§6.2 at）：OTel 风格键值表（组级：ROOT/循环节点显示组级聚合）。 */
function AttrsTab({ span, isRoot, tvd }) {
  const entries = [];
  const collect = (sp, prefixRoot) => {
    for (const [key, value] of Object.entries(sp.attributes || {})) {
      const text = String(value);
      entries.push([key, getObsRedactUserData() ? maskSensitiveText(text) : text]);
    }
    if (prefixRoot) {
      // ROOT：汇总核心业务标签
      if (tvd.traceMeta.intent) entries.push(['ai.intent', tvd.traceMeta.intent]);
      if (tvd.traceMeta.agentChain) entries.push(['ai.agent.chain', tvd.traceMeta.agentChain]);
    }
  };
  collect(span, isRoot);

  // 按前缀分组（gen_ai.* / ai.* / graph.* / 其它）
  const groups = new Map();
  for (const [key, value] of entries) {
    const prefix = key.split('.')[0];
    if (!groups.has(prefix)) groups.set(prefix, []);
    groups.get(prefix).push([key, value]);
  }

  if (entries.length === 0) {
    return <div className="tvd-empty">无可展示属性</div>;
  }

  return (
    <div data-testid="tvd-tab-at">
      {[...groups.entries()].map(([prefix, kvs]) => (
        <details key={prefix} className="tvd-attribute-group" open={groups.size <= 3}>
          <summary>
            {prefix}.*
            <span className="tvd-attribute-count">{kvs.length}</span>
          </summary>
          <table className="tvd-attribute-table">
            <thead>
              <tr><th>属性键</th><th>值</th><th>复制</th></tr>
            </thead>
            <tbody>
              {kvs.map(([key, value]) => (
                <tr key={key}>
                  <td className="tvd-attribute-key">{key}</td>
                  <td className="tvd-attribute-value">{value}</td>
                  <td><CopyAttrButton text={value} /></td>
                </tr>
              ))}
            </tbody>
          </table>
        </details>
      ))}
    </div>
  );
}

function CopyAttrButton({ text }) {
  const [done, setDone] = useState(false);
  return (
    <button
      className="tvd-attribute-copy"
      type="button"
      onClick={() => {
        try { navigator.clipboard && navigator.clipboard.writeText(text); } catch (e) { /* noop */ }
        setDone(true);
        setTimeout(() => setDone(false), 900);
      }}
    >
      {done ? '已复制' : '复制'}
    </button>
  );
}

/** 事件页签（§6.2 ev）：由 span 数据派生的生命周期事件，时间正序。 */
function EventsTab({ span, tvd }) {
  const events = [];
  events.push({ t: span.s || 0, kind: 'START', text: `Span 开始 · ${span.name}` });
  if (span.stream && span.ttft != null) {
    events.push({ t: (span.s || 0) + span.ttft, kind: 'FIRST_CHUNK', text: `模型首 token · ${fmtD(span.ttft)}` });
  }
  if (span.err) events.push({ t: (span.s || 0) + span.d, kind: 'ERROR', text: 'Span 异常结束' });
  events.push({ t: (span.s || 0) + span.d, kind: 'END', text: `Span 结束 · 时长 ${fmtD(span.d)}` });
  events.sort((a, b) => a.t - b.t);

  return (
    <table className="tvd-evtbl" data-testid="tvd-tab-ev">
      <thead>
        <tr><th>时间点</th><th>事件</th><th>说明</th></tr>
      </thead>
      <tbody>
        {events.map((e, i) => (
          <tr key={i}>
            <td className="tvd-evts">+{fmtD(e.t)}</td>
            <td className="tvd-evkind">{e.kind}</td>
            <td>{e.text}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
