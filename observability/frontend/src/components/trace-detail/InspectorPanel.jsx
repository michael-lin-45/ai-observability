import React, { useEffect, useRef, useState } from 'react';
import { TVD_KIND, ic, fmtD, fmtTok, fmtInt } from './tvdTokens';
import { selfDuration, IO_RAW_ENABLED, ioEmptyReason, pairContextTurns, isTraceOverviewSpan, wallClockWindow, parseRagIo, displayDuration } from './tvdModel';
import { getObsRedactUserData } from '../../lib/obsSettings';
import { maskSensitiveText } from '../../utils/observabilityView';
import { formatCalendarDateTime } from '../../utils/time';
import EvidenceValue from '../EvidenceValue';

/**
 * InspectorPanel — Inspector 右栏（规格 §6）：全页唯一详情载体。
 *
 * - dhead 对象头：KIND 徽章 + 名称；meta 行首状态 chip + 时长；
 *   ROOT / 瀑布首行 / 路径 START：墙钟开始·结束、Run 短号、图定义快照/业务步骤链；
 *   概览不堆 Tokens / thread / userId / model / node_id（用量与属性页承担）；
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
  const isOverview = isTraceOverviewSpan(shown, tvd);
  const wall = wallClockWindow(tvd, shown);
  const wallStart = wall ? formatCalendarDateTime(wall.startMs) : null;
  const wallEnd = wall ? formatCalendarDateTime(wall.endMs) : null;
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
          {shown.name}
        </div>
        <div className="tvd-dmeta" data-testid="tvd-dmeta">
          <span className="tvd-tag" data-testid="tvd-span-id">{shown.id}</span>
          <span className={`tvd-chip ${chip.cls}`}>
            <span dangerouslySetInnerHTML={ic('check')} />
            {chip.label}
          </span>
          <span className="tvd-tag">
            <span dangerouslySetInnerHTML={ic('clock')} />
            {fmtD(isOverview && wall ? wall.durationMs : displayDuration(shown, tvd))}
          </span>
          {shown.clockSkewReason && (
            <span
              className="tvd-tag tvd-clock-skew"
              data-testid="tvd-clock-skew"
              title={shown.clockSkewReason}
              aria-label={`时钟疑似偏移：${shown.clockSkewReason}`}
            >
              时钟疑似偏移
            </span>
          )}
          {isOverview && wallStart && (
            <span className="tvd-tag" data-testid="tvd-wall-start">开始 {wallStart}</span>
          )}
          {isOverview && wallEnd && (
            <span className="tvd-tag" data-testid="tvd-wall-end">结束 {wallEnd}</span>
          )}
          {!isRoot && !isOverview && <span className="tvd-tag">起点 +{fmtD(shown.s || 0)}</span>}
          {!isOverview && shown.model && <span className="tvd-tag">{shown.model}</span>}
          {!isOverview && shown.tok && (
            <span className="tvd-tag">
              Tokens <EvidenceValue field="trace.headerTokens" evidence={tvd.fieldEvidence?.tokens}
                value={shown.tok.every(v => v != null) ? shown.tok[0] + shown.tok[1] : null} format={fmtInt} />
            </span>
          )}
          {!isOverview && shown.stream && shown.ttft != null && <span className="tvd-tag">首 token {fmtD(shown.ttft)}</span>}
          {!isOverview && shown.nodeId && <span className="tvd-tag">node_id={shown.nodeId}</span>}
          {!isOverview && shown.loopCount > 1 && <span className="tvd-tag">循环组 ×{shown.loopCount}</span>}
          {isOverview && (
            <>
              <span className="tvd-tag" data-testid="tvd-run-id">Run {(tvd.traceId || shown.id || '').slice(0, 8)}</span>
              <span className="tvd-tag" data-testid="tvd-graph-source">{tvd.graphDef ? '图定义快照' : '业务步骤链'}</span>
            </>
          )}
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
              #{curRound} · {fmtD(displayDuration(roundMembers[curRound - 1], tvd))} · 起点 +{fmtD(roundMembers[curRound - 1].s || 0)}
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
        {activeTab === 'in' && <IoTab tvd={tvd} span={tabsSpan} isRoot={isRoot} isOverview={isOverview} tone="in" onOpenReader={onOpenReader} />}
        {activeTab === 'out' && <IoTab tvd={tvd} span={tabsSpan} isRoot={isRoot} isOverview={isOverview} tone="out" onOpenReader={onOpenReader} />}
        {activeTab === 'mt' && <MetricsTab tvd={tvd} span={tabsSpan} isOverview={isOverview} childrenList={isAttrsTab ? tvd.childrenOf.get(span.id) || [] : children} />}
        {activeTab === 'at' && <AttrsTab span={span} isRoot={isRoot} isOverview={isOverview} tvd={tvd} />}
        {activeTab === 'ev' && <EventsTab span={tabsSpan} tvd={tvd} />}
      </div>
    </aside>
  );
}

function overviewTokenTotals(tvd) {
  const models = tvd.spans.filter(s => s.tok != null || ['llm', 'embedding'].includes(s.type));
  const totalFor = side => models.length > 0 && models.every(s => s.tok?.[side] != null)
    ? models.reduce((sum, s) => sum + s.tok[side], 0) : null;
  const totalIn = totalFor(0);
  const totalOut = totalFor(1);
  const totalCache = tvd.spans.reduce((a, s) => a + (s.cache || 0), 0);
  return { totalIn, totalOut, totalCache };
}

/** 输入/输出页签（§6.3 三层投影 + 0905 消息分区）：
 * 输入 = SYSTEM 系统提示词 / 历史对话（USER·ASSISTANT，报文无 CONTEXT 字段）/ 当前输入；
 * 输出 = 回复内容 + 流式指标（模型首 token，RUN-004 口径）；L2 截断提示 + L3 rawReserve 关闭态。 */
function IoTab({ tvd, span, isRoot, isOverview, tone, onOpenReader }) {
  let io;
  if (isRoot || isOverview) {
    io = tone === 'in' ? (tvd.rootIo && tvd.rootIo.in) : (tvd.rootIo && tvd.rootIo.out);
    // A parentless native LLM may itself be the root. Do not hide its own IO when no business IO exists.
    if (!io && span.type === 'llm') io = tone === 'in' ? span.io.in : span.io.out;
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
            确定性路由（关键词命中），本层无 LLM 调用。
          </div>
        )}
        <div className="tvd-empty">{ioEmptyReason(span, tone)}</div>
      </div>
    );
  }

  // 输入页签：有 [ROLE] 消息序列时按 SYSTEM / 历史对话 / 当前输入 分区渲染
  const msgs = tone === 'in' ? io.msgs : null;
  const hasSections = msgs && (msgs.system.length > 0 || msgs.history.length > 0 || msgs.current.length > 0);
  const ragIo = span && span.type === 'retrieval' ? parseRagIo(io.text) : null;
  const llmLike = span && span.type === 'llm';
  const fallbackRole = llmLike ? (tone === 'in' ? 'user' : 'assistant') : (tone === 'in' ? 'node-in' : 'node-out');
  const fallbackRoleLabel = llmLike
    ? (tone === 'in' ? 'USER' : 'ASSISTANT')
    : (tone === 'in' ? '节点输入' : '节点输出');

  return (
    <div className="tvd-sec" data-testid={`tvd-io-${tone}`}>
      {io.valueStatus && (
        <div className="tvd-io-note" data-testid={`tvd-io-format-${tone}`} role="status">
          {io.valueStatus === 'PARSED'
            ? `消息格式：${io.valueFormat} · 已解析（受治理投影）`
            : io.valueStatus === 'UNDECLARED'
              ? '消息格式：UNDECLARED · 来源格式未声明，沿用通用展示'
              : `消息格式：${io.valueStatus} · 未解析，保留受治理原文`}
        </div>
      )}
      { (isRoot || isOverview) && (
        <div className="tvd-sect">
          {tone === 'in' ? '业务原始输入' : '业务最终输出'}
        </div>
      )}

      {deterministic && (
        <div className="tvd-empty" data-testid="tvd-io-deterministic" style={{ marginBottom: 8 }}>
          确定性路由（关键词命中），本层无 LLM 调用。
        </div>
      )}
      {ragIo ? (
        <RagIoCards rag={ragIo} tone={tone} onOpenReader={onOpenReader} />
      ) : hasSections ? (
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
        <MessageCard
          text={io.text}
          role={fallbackRole}
          roleLabel={fallbackRoleLabel}
          onOpenReader={onOpenReader}
          readTestId={`tvd-io-read-${tone}`}
        />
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
              <div className="v">{fmtD(displayDuration(span, tvd))}</div>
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

/** RAG 输入/输出：QUERY 卡 + 文档卡（精排输入也会带上候选文档）。 */
function RagIoCards({ rag, tone, onOpenReader }) {
  const metaBits = Object.entries(rag.meta || {})
    .filter(([, v]) => v)
    .map(([k, v]) => `${k}=${v}`);
  return (
    <div data-testid={`tvd-rag-io-${tone}`}>
      {tone === 'in' && rag.query != null && (
        <MessageCard
          text={rag.query}
          role="query"
          roleLabel="QUERY"
          onOpenReader={onOpenReader}
          readTestId="tvd-io-read-in"
        />
      )}
      {metaBits.length > 0 && tone === 'in' && (
        <div className="tvd-mtag" style={{ margin: '0 10px 8px', display: 'inline-block' }} data-testid="tvd-rag-meta">
          {metaBits.join(' · ')}
        </div>
      )}
      {rag.error && (
        <MessageCard text={rag.error} role="error" roleLabel="ERROR" onOpenReader={onOpenReader} />
      )}
      {rag.empty && !rag.docs.length && (
        <MessageCard text={rag.empty} role="empty" roleLabel="EMPTY" onOpenReader={onOpenReader} />
      )}
      {rag.docs.map((doc) => {
        const bits = [
          doc.score != null ? `score ${doc.score}` : null,
          doc.match ? `match ${doc.match}` : null,
          doc.name || null,
          doc.id ? `id=${doc.id}` : null,
        ].filter(Boolean);
        const body = doc.content || '（无正文）';
        return (
          <MessageCard
            key={doc.n}
            text={bits.length ? `${bits.join(' · ')}\n${body}` : body}
            role="doc"
            roleLabel={`DOC ${doc.n}`}
            onOpenReader={onOpenReader}
            readTestId={tone === 'out' ? 'tvd-io-read-out' : undefined}
          />
        );
      })}
    </div>
  );
}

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
  const openTable = () => onOpenReader({
    kind: 'table',
    title: `历史对话（${turns.length} 轮）`,
    turns,
  });
  return (
    <div data-testid="tvd-io-context">
      <div className="tvd-sect tvd-ctx-head">
        <span>{`历史对话（USER / ASSISTANT，${turns.length} 轮）`}</span>
        {turns.length > 0 && (
          <button className="tvd-read" type="button" data-testid="tvd-io-context-read" onClick={openTable}>
            全屏查看
          </button>
        )}
      </div>
      <div className="tvd-ctx-scroll">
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
                <td><ContextCell text={t.q ? t.q.text : ''} /></td>
                <td><ContextCell text={t.a ? t.a.text : ''} /></td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}

function ContextCell({ text }) {
  const value = text == null ? '' : String(text);
  if (!value.trim()) return <span className="tvd-ctx-empty">—</span>;
  return (
    <div className="tvd-ctx-cell">
      <div className="tvd-ctx-text">{value}</div>
    </div>
  );
}

/** 消息卡（demo msgHTML 同构）：role 头 + 字数/脱敏标记 + 复制/全屏查看 + 正文。 */
function MessageCard({ text, role, roleLabel, onOpenReader, readTestId }) {
  const label = roleLabel || String(role || '').toUpperCase();
  return (
    <div className="tvd-msg">
      <div className="tvd-msgh">
        <span className={`tvd-role ${role}`}>{label}</span>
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

/** 用量·时延页签：时间分解条 + Token 用量表。墙钟已在概览对象头，这里不再重复。 */
function MetricsTab({ tvd, span, isOverview, childrenList }) {
  const negative = displayDuration(span, tvd) < 0;
  const selfMs = selfDuration(span, childrenList);
  const childSum = Math.max(0, span.d - selfMs);
  const total = Math.max(1, span.d);
  const k = TVD_KIND[span.type];
  const agg = isOverview ? overviewTokenTotals(tvd) : null;
  const tokIn = agg ? agg.totalIn : (span.tok?.[0] ?? null);
  const tokOut = agg ? agg.totalOut : (span.tok?.[1] ?? null);
  const tokCache = agg ? agg.totalCache : (span.cache || 0);

  return (
    <div className="tvd-sec" data-testid="tvd-tab-mt">
      <div className="tvd-sect">时间分解</div>
      {!negative && <div className="tvd-tbreak" data-testid="tvd-tbreak">
        <i style={{ width: `${(selfMs / total) * 100}%`, background: k.c }} title={`自身执行 ${fmtD(selfMs)}`} />
        <i style={{ width: `${(childSum / total) * 100}%`, background: '#e5e5e5' }} title={`子级调用 ${fmtD(childSum)}`} />
      </div>}
      <span style={{ fontFamily: 'var(--tvd-font-mono)', fontSize: 11.5, color: 'rgba(0,0,0,.55)' }} data-testid="tvd-tbreak-text">
        {negative ? `时钟偏移：原始时长 ${fmtD(displayDuration(span, tvd))}，时间分解不可用` : <>
          {isOverview ? '' : `起点偏移 +${fmtD(span.s || 0)}（相对 Trace 起点，不计入本段时长）｜ `}
          自身 <b style={{ color: k.c }}>{fmtD(selfMs)}</b> ｜ 子级 {fmtD(childSum)}
        </>}
      </span>

      <div style={{ marginTop: 14 }}>
        <div className="tvd-sect">Token 用量</div>
        <table className="tvd-kvt" data-testid="tvd-token-table">
          <tbody>
            <tr>
              <td>输入 tokens</td>
              <td style={{ fontFamily: 'var(--tvd-font-mono)' }} data-testid={isOverview ? 'tvd-root-tokens' : undefined}>
                <EvidenceValue field="trace.tokenInput" value={tokIn} evidence={tvd.fieldEvidence?.tokens} format={fmtInt} />
                {tokCache > 0 && (
                  <span style={{ color: '#d48806' }}>{` (缓存命中 ${fmtInt(tokCache)})`}</span>
                )}
              </td>
            </tr>
            <tr>
              <td>输出 tokens</td>
              <td style={{ fontFamily: 'var(--tvd-font-mono)' }}><EvidenceValue field="trace.tokenOutput" value={tokOut} evidence={tvd.fieldEvidence?.tokens} format={fmtInt} /></td>
            </tr>
            <tr>
              <td>总 tokens</td>
              <td style={{ fontFamily: 'var(--tvd-font-mono)' }}><EvidenceValue field="trace.tokenTotal" value={tokIn != null && tokOut != null ? tokIn + tokOut : null} evidence={tvd.fieldEvidence?.tokens} format={fmtInt} /></td>
            </tr>
            <tr>
              <td>成本</td>
              <td style={{ fontFamily: 'var(--tvd-font-mono)' }}><EvidenceValue field="trace.cost" value={null} missingState="NOT_IMPLEMENTED" reason="PRICING_NOT_IMPLEMENTED" /></td>
            </tr>
          </tbody>
        </table>
        {(span.type === 'llm' || span.stream) && (
          <p style={{ fontSize: 11, color: 'var(--tvd-text-3)', marginTop: 5 }} data-testid="tvd-mt-ttft">
            模型首 token（RUN-004 口径）：<span style={{ fontFamily: 'var(--tvd-font-mono)' }}><EvidenceValue
              field="trace.ttft" value={span.ttft} evidence={tvd.fieldEvidence?.ttft} format={fmtD} /></span>
          </p>
        )}
        {span.type === 'retrieval' && (
          <p style={{ fontSize: 11, color: 'var(--tvd-text-3)', marginTop: 5 }} data-testid="tvd-rag-token-note">
            {/rerank/i.test(String(span.name || ''))
              ? '本地元数据精排，不调用生成/嵌入模型，无 token 用量。'
              : (tokIn != null
                ? '输入 tokens 为本次查询向量化的估算（字符/1.5）；检索本身不产生输出 tokens。'
                : '本次检索未记录嵌入 token。')}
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
function AttrsTab({ span, isRoot, isOverview, tvd }) {
  const entries = [];
  const collect = (sp, prefixRoot) => {
    for (const [key, value] of Object.entries(sp.attributes || {})) {
      if (key === 'graph.definition' || key === 'ai.io.prompt' || key === 'ai.io.response'
          || key === 'graph.node.input' || key === 'graph.node.output') {
        continue;
      }
      const text = String(value);
      entries.push([key, getObsRedactUserData() ? maskSensitiveText(text) : text]);
    }
    if (prefixRoot) {
      // ROOT：汇总核心业务标签
      if (tvd.traceMeta.intent) entries.push(['ai.intent', tvd.traceMeta.intent]);
      if (tvd.traceMeta.agentChain) entries.push(['ai.agent.chain', tvd.traceMeta.agentChain]);
    }
  };
  collect(span, isRoot || isOverview);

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
  events.push({ t: (span.s || 0) + (span.rawDurationMs ?? span.d), kind: 'END', text: `Span 结束 · 时长 ${fmtD(span.rawDurationMs ?? span.d)}` });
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
