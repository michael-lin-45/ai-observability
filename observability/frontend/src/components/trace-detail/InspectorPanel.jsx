import { SHOW_COVERAGE_OVERLAY } from './tvdModel';
import { useI18n } from '../../i18n/I18nProvider';
import { difySourceStatus } from '../../utils/difyPresentation';
import { phrase } from '../../i18n/phrases';
import React, { useEffect, useRef, useState } from 'react';
import { tvdKindMeta, ic, fmtD, fmtTok, fmtInt } from './tvdTokens';
import { selfDuration, IO_RAW_ENABLED, ioEmptyReason, pairContextTurns, isTraceOverviewSpan, wallClockWindow, parseRagIo, displayDuration, matchedBusinessRuns } from './tvdModel';
import useObsDisplayOption from '../../hooks/useObsDisplayOption';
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
 * - dtabs 六页签：输入/输出/用量·时延/属性/事件/推理过程；纯前端态不进深链；
 * - readmodal 全屏阅读弹层由父级（drawer）统一管理 ESC 分层。
 */

const TABS = [
  { key: 'in', label: '输入' },
  { key: 'out', label: '输出' },
  { key: 'mt', label: '用量·时延' },
  { key: 'at', label: '属性' },
  { key: 'ev', label: '事件' },
  { key: 'pr', label: '推理过程' },
];

const STATUS_CHIP = {
  UNSET: { cls: '', label: '未知' },
  CANCELLED: { cls: '', label: '已取消' },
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
  const raw = String((span ? span.outcome : '') || (span ? span.statusCode : '') || tvd.statusCode || 'UNSET').toUpperCase();
  return STATUS_CHIP[raw] || { cls: '', label: raw };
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
  useI18n();
  if (!span) {
    return (
      <aside className="tvd-detail" id="tvd-detail" data-testid="tvd-detail">
        <div className="tvd-empty" data-testid="tvd-detail-empty">
          {phrase('未选中对象——点击左侧行或图节点查看详情')}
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
  const k = tvdKindMeta(shown.type);
  const chip = statusChipOf(shown, tvd);
  const runs = shown.type === 'graph' || shown.id === tvd.workflowOwnerId ? matchedBusinessRuns(tvd, shown) : [];
  const hasSourceStatus = runs.length === 1 && ['succeeded', 'partial-succeeded'].includes(runs[0].sourceStatus);
  const sourceStatus = tvd.difyWorkflow && shown.id === tvd.workflowOwnerId
    ? difySourceStatus(tvd.workflowStatus) : null;
  const children = tvd.childrenOf.get(shown.id) || [];
  const isAttrsTab = activeTab === 'at';

  // 轮次组：当前 span 属于某 grp（含代表行）
  const roundMembers = span.grp ? (tvd.loopGroups.find((g) => g.key === span.grp)?.members || []) : [];
  const showRtabs = roundMembers.length >= 2 && !isAttrsTab;
  const tabsSpan = isAttrsTab ? span : shown;
  const title = shown.type === 'llm' ? shown.model || shown.name : shown.name;

  return (
    <aside className="tvd-detail" id="tvd-detail" data-testid="tvd-detail">
      <div className="tvd-dhead">
        <div className="tvd-dtitle" data-testid="tvd-dtitle">
          <span className="tvd-kbadge" title={k.en} style={{ '--kind': k.c, '--kind-ink': k.ink, '--kind-rgb': k.rgb }}>
            {phrase(k.label)}
          </span>
          <span>{title}</span>
        </div>
        <div className="tvd-dmeta" data-testid="tvd-dmeta">
          <span className={`tvd-chip ${chip.cls}`}>
            <span dangerouslySetInnerHTML={ic('check')} />
            {(hasSourceStatus || sourceStatus) && <span>{phrase('Span 状态')} · </span>}
            {tvd.difyWorkflow && shown.statusCode === 'UNSET' ? phrase('未提供') : phrase(chip.label)}
          </span>
          {sourceStatus && (
            <span className={`tvd-chip ${sourceStatus.cls}`} title={sourceStatus.raw}>
              {phrase('原生运行状态')} · {sourceStatus.label}
            </span>
          )}
          {shown.orphanReason === 'PARENT_SPAN_MISSING' && (
            <span className="tvd-chip warn" data-testid="tvd-missing-parent-inspector">{phrase('父 Span 缺失')}</span>
          )}
          <span className="tvd-tag">
            <span dangerouslySetInnerHTML={ic('clock')} />
            {isOverview && <span>{phrase('Trace 概览')} · </span>}
            {isOverview && tvd.totalDurationMs == null && !(shown.rawDurationMs < 0) ? phrase('不可用')
              : shown.durationMissing && !isOverview ? phrase('耗时未提供')
              : fmtD(isOverview && (wall || tvd.difyWorkflow)
                ? (wall?.durationMs ?? tvd.totalDurationMs) : displayDuration(shown, tvd))}
          </span>
          {SHOW_COVERAGE_OVERLAY && shown.coverage?.childCount > 0 && shown.coverage.selfMs > 0 && shown.d > 0 && (
            <span className="tvd-tag tvd-coverage" data-testid="tvd-coverage"
              title={phrase('斜纹表示未被直接子调用覆盖的时间，可能包含自身执行、等待或未采集的调用。')}>
              {phrase('自身或未归因 {0}', [fmtD(shown.coverage.selfMs)])} · {(100 * shown.coverage.selfMs / shown.d).toFixed(1)}%
            </span>
          )}
          {isOverview && shown.type === 'graph' && (
            <span className="tvd-tag" data-testid="tvd-selected-span-duration">{phrase('当前图运行')} {shown.durationMissing ? phrase('耗时未提供') : fmtD(displayDuration(shown, tvd))}</span>
          )}
          {isOverview && tvd.durationReason === 'BUSINESS_ENVELOPE' && <span className="tvd-tag" data-testid="tvd-duration-source">{phrase('Trace 时长来源：业务网络')}</span>}
          {shown.clockSkewReason && shown.parentOverflow !== 0 && (
            <span
              className="tvd-tag tvd-clock-skew"
              data-testid="tvd-clock-skew"
              title={shown.parentOverflow > 0 ? phrase('超出父调用区间 {0} ms', [shown.parentOverflow]) : shown.clockSkewReason}
              aria-label={`${(shown.parentOverflow > 0 ? phrase('超出父调用区间') : phrase('时钟疑似偏移'))}：${shown.clockSkewReason}`}
            >
              {(shown.parentOverflow > 0 ? phrase('超出父调用区间') : phrase('时钟疑似偏移'))}
            </span>
          )}
          {isOverview && wallStart && (
            <span className="tvd-tag" data-testid="tvd-wall-start">{phrase(isOverview ? 'Trace 开始' : '开始')} {wallStart}</span>
          )}
          {isOverview && wallEnd && tvd.totalDurationMs != null && (
            <span className="tvd-tag" data-testid="tvd-wall-end">{phrase('Trace 结束')} {wallEnd}</span>
          )}
          {!isRoot && !isOverview && <span className="tvd-tag">{shown.timingKnown === false ? phrase('未采集起点') : phrase('起点 +') + fmtD(shown.s || 0)}</span>}
          {shown.type === 'llm' && !shown.model && <span className="tvd-tag">{phrase('模型未采集')}</span>}
          {!isOverview && shown.model && shown.model !== title && <span className="tvd-tag">{shown.model}</span>}
          {!isOverview && shown.tok && (
            <span className="tvd-tag">
              Tokens <EvidenceValue field="trace.headerTokens" evidence={tvd.fieldEvidence?.tokens}
                value={shown.tok.every(v => v != null) ? shown.tok[0] + shown.tok[1] : null} format={fmtInt} />
            </span>
          )}
          {!isOverview && shown.stream && shown.ttft != null && <span className="tvd-tag">{phrase('首 token')} {fmtD(shown.ttft)}</span>}
          <span className="tvd-tag" data-testid="tvd-span-id">{shown.id}</span>
          {!isOverview && shown.nodeId && <span className="tvd-tag">node_id={shown.nodeId}</span>}
          {tvd.difyWorkflow && shown.attributes?.['node.execution_id'] && (
            <span className="tvd-tag">{phrase('执行ID')} {shown.attributes['node.execution_id']}</span>
          )}
          {!isOverview && shown.loopCount > 1 && <span className="tvd-tag">{phrase('循环组 ×')}{shown.loopCount}</span>}
          {isOverview && (
            <>
              <span className="tvd-tag" data-testid="tvd-run-id">Run {(tvd.traceId || shown.id || '').slice(0, 8)}</span>
              <span className="tvd-tag" data-testid="tvd-graph-source">{tvd.graphDef ? phrase('图定义快照') : phrase('业务步骤链')}</span>
            </>
          )}
          {showLocate !== false && (
            <button className="tvd-dbtn" id="tvd-dloc" type="button" onClick={onLocate} data-testid="tvd-dloc">
              {phrase('在瀑布中定位')}
            </button>
          )}
        </div>
      </div>

      {showRtabs && (
        <div className="tvd-rtabs" role="tablist" aria-label={phrase('轮次切换')} data-testid="tvd-rtabs">
          <button
            type="button"
            className={`tvd-rtab${curRound === 0 ? ' on' : ''}`}
            onClick={() => onRoundChange(0)}
          >
            {phrase('全部')}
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
              #{curRound} · {fmtD(displayDuration(roundMembers[curRound - 1], tvd))}{phrase(' · 起点 +')}{fmtD(roundMembers[curRound - 1].s || 0)}
            </span>
          )}
        </div>
      )}

      <div className="tvd-dtabs" role="tablist" aria-label={phrase('Span 详情页签')}>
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
            {phrase(t.label)}
          </button>
        ))}
      </div>

      <div className={'tvd-dbody' + (activeTab === 'in' || activeTab === 'out' ? ' tvd-dbody-io' : '')} id="tvd-body" data-testid="tvd-dbody">
        {activeTab === 'in' && <IoTab tvd={tvd} span={tabsSpan} isRoot={isRoot} isOverview={isOverview} tone="in" onOpenReader={onOpenReader} />}
        {activeTab === 'out' && <IoTab tvd={tvd} span={tabsSpan} isRoot={isRoot} isOverview={isOverview} tone="out" onOpenReader={onOpenReader} />}
        {activeTab === 'mt' && <MetricsTab tvd={tvd} span={tabsSpan} isOverview={isOverview} childrenList={isAttrsTab ? tvd.childrenOf.get(span.id) || [] : children} />}
        {activeTab === 'at' && <AttrsTab span={span} isRoot={isRoot} isOverview={isOverview} tvd={tvd} />}
        {activeTab === 'ev' && <EventsTab span={tabsSpan} tvd={tvd} />}
        {activeTab === 'pr' && <ProcessTab tvd={tvd} span={shown} />}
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

function auxiliarySummary(span, tone) {
  if (!['recommendation', 'embedding', 'rerank'].includes(span?.type)) return null;
  const attrs = span.attributes || {};
  if (['redacted', 'disabled'].includes(attrs[tone === 'in' ? 'ai.io.input.status' : 'ai.io.output.status'])) return null;
  const fields = tone === 'in'
    ? [['candidate_count', '候选数'], ['item_count', '输入条数'], ['input_tokens', '输入 Token']]
    : [['result_count', '有效结果数'], ['output_tokens', '输出 Token'], ['total_tokens', '总 Token']];
  const rows = fields.flatMap(([key, label]) => {
    const value = attrs['ai.aux.' + key];
    return /^\d+$/.test(String(value)) ? [[label, value]] : [];
  });
  if (tone === 'out' && ['SUCCESS','ERROR','DEGRADED_EMPTY'].includes(attrs['ai.aux.outcome']))
    rows.push(['调用结果', attrs['ai.aux.outcome']]);
  if (!rows.length) return null;
  return <div className="tvd-sec" data-testid={`tvd-aux-${tone}`}>
    <div className="tvd-io-note">{phrase('调用摘要 · 未展示原始报文')}</div>
    <table className="tvd-kvt"><tbody>{rows.map(([label, value]) =>
      <tr key={label}><th>{phrase(label)}</th><td>{value}</td></tr>)}</tbody></table>
  </div>;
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

  if (!io || !io.text || (io.text.trim() === 'null' && (span.type === 'http' || isOverview))) {
    const summary = auxiliarySummary(span, tone);
    const hasErrorBanner = tone === 'out' && span && span.errInfo;
    return (
      <div>
        {hasErrorBanner && <ErrorBanner errInfo={span.errInfo} />}
        {deterministic && (
          <div className="tvd-empty" data-testid="tvd-io-deterministic">
            {phrase('确定性路由（关键词命中），本层无 LLM 调用。')}
          </div>
        )}
        {/* 失败 span 已有原始错误框时，"无输出内容"占位是噪音，不再渲染 */}
        {summary || (!hasErrorBanner && <div className="tvd-empty">{phrase(tvd.difyWorkflow ? 'Dify 原生链路未保留输入输出正文。可查看用量、时延和属性。' : ioEmptyReason(span, tone))}</div>)}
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
      {span.attributes?.[tone === 'in' ? 'ai.io.input.status' : 'ai.io.output.status'] === 'summary'
        && <div className="tvd-io-note">{phrase('状态摘要 · 仅展示已采集的字段变化、数量和标志')}</div>}
      {span.attributes?.[tone === 'in' ? 'ai.io.input.status' : 'ai.io.output.status'] === 'truncated'
        && <div className="tvd-io-note">{phrase('采集时已截断')}</div>}
      {io.valueStatus && (
        <div className="tvd-io-note" data-testid={`tvd-io-format-${tone}`} role="status">
          {io.valueStatus === 'PARSED'
            ? phrase('消息格式：{0} · 已解析（受治理投影）', [io.valueFormat])
            : io.valueStatus === 'UNDECLARED'
              ? phrase('消息格式：UNDECLARED · 来源格式未声明，沿用通用展示')
              : phrase('消息格式：{0} · 未解析，保留受治理原文', [io.valueStatus])}
        </div>
      )}
      { (isRoot || isOverview) && (
        <div className="tvd-sect">
          {tone === 'in' ? phrase('业务原始输入') : phrase('业务最终输出')}
        </div>
      )}
      {tone === 'out' && span && span.errInfo && <ErrorBanner errInfo={span.errInfo} />}

      {deterministic && (
        <div className="tvd-empty" data-testid="tvd-io-deterministic" style={{ marginBottom: 8 }}>
          {phrase('确定性路由（关键词命中），本层无 LLM 调用。')}
        </div>
      )}
      {ragIo ? (
        <RagIoCards rag={ragIo} tone={tone} onOpenReader={onOpenReader} />
      ) : hasSections ? (
        <>
          {msgs.system.length > 0 && (
            <MsgSection
              testid="tvd-io-system"
              title={phrase('SYSTEM 系统提示词（{0} 条）', [msgs.system.length])}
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
              title={phrase('当前输入（USER）')}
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
          <div className="tvd-sect">{phrase('流式指标')}</div>
          <div className="tvd-statgrid" data-testid="tvd-stream-metrics">
            <div className="tvd-stat">
              <div className="k">{phrase('模型首 token')}</div>
              <div className="v" style={{ color: '#d46b08' }}>{fmtD(span.ttft)}</div>
            </div>
            <div className="tvd-stat">
              <div className="k">{phrase('生成时长')}</div>
              <div className="v">{fmtD(displayDuration(span, tvd))}</div>
            </div>
          </div>
        </div>
      )}

      {io.truncated && (
        <div className="tvd-mtag" style={{ margin: '0 10px 8px', display: 'inline-block' }}>
          {phrase('已截断，共 ')}{fmtInt(io.total)}{phrase(' 字符')}
        </div>
      )}
      {redactOn && !IO_RAW_ENABLED && (
        <div className="tvd-rawreserve" title={phrase('查询侧脱敏生效中')}>
          <span dangerouslySetInnerHTML={ic('eye')} />
          <span>{phrase('显示原文 · 未启用（查询侧脱敏生效中）')}</span>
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
        const body = doc.content || phrase('（无正文）');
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
      {messages.some(m => m.role === 'USER' && m.text.trim() === 'null') &&
        <div className="tvd-io-note">{phrase('模型收到的 USER 消息是字面值 null，其他上下文请查看同次调用的消息。')}</div>}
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
    title: phrase('历史对话（{0} 轮）', [turns.length]),
    turns,
  });
  return (
    <div data-testid="tvd-io-context">
      <div className="tvd-sect tvd-ctx-head">
        <span>{phrase('历史对话（USER / ASSISTANT，{0} 轮）', [turns.length])}</span>
        {turns.length > 0 && (
          <button className="tvd-read" type="button" data-testid="tvd-io-context-read" onClick={openTable}>
            {phrase('全屏查看')}
          </button>
        )}
      </div>
      <div className="tvd-ctx-scroll">
        <table className="tvd-ctx-turns" data-testid="tvd-io-context-turns">
          <thead>
            <tr>
              <th>{phrase('轮次')}</th>
              <th>{phrase('问')}</th>
              <th>{phrase('答')}</th>
            </tr>
          </thead>
          <tbody>
            {turns.map((t) => (
              <tr key={t.n}>
                <td className="tvd-ctx-n">{phrase('第 ')}{t.n}{phrase(' 轮')}</td>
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
        <span className={`tvd-role ${role}`}>{phrase(label)}</span>
        {getObsRedactUserData() && <span className="tvd-mtag">{phrase('已脱敏')}</span>}
        <span className="tvd-mtag">{text.length}{phrase(' 字')}</span>
        <CopyButton text={text} />
        <button className="tvd-read" type="button" onClick={() => onOpenReader(text)} data-testid={readTestId}>
          {phrase('全屏查看')}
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
      {done ? phrase('已复制') : phrase(label)}
    </button>
  );
}

/** 用量·时延页签：时间分解条 + Token 用量表。墙钟已在概览对象头，这里不再重复。 */
function MetricsTab({ tvd, span, isOverview, childrenList }) {
  const negative = displayDuration(span, tvd) < 0;
  const selfMs = selfDuration(span, childrenList);
  const childSum = Math.max(0, span.d - selfMs);
  const total = Math.max(1, span.d);
  const k = tvdKindMeta(span.type);
  const agg = isOverview ? overviewTokenTotals(tvd) : null;
  const tokIn = agg ? agg.totalIn : (span.tok?.[0] ?? null);
  const tokOut = agg ? agg.totalOut : (span.tok?.[1] ?? null);
  const tokCache = agg ? agg.totalCache : (span.cache || 0);

  const isRerank = span.type === 'retrieval' && /rerank/i.test(String(span.name || ''));
  const tokenApplicable = isOverview
    || span.type === 'llm'
    || span.type === 'embedding'
    || (span.type === 'retrieval' && !isRerank)
    || tokIn != null
    || tokOut != null;

  return (
    <div className="tvd-sec" data-testid="tvd-tab-mt">
      <div className="tvd-sect">{phrase('时间分解')}</div>
      {!negative && selfMs != null && <div className="tvd-tbreak" data-testid="tvd-tbreak">
        <i style={{ width: `${(selfMs / total) * 100}%`, background: k.c }} title={phrase('自身执行 {0}', [fmtD(selfMs)])} />
        <i style={{ width: `${(childSum / total) * 100}%`, background: '#e5e5e5' }} title={phrase('子级调用 {0}', [fmtD(childSum)])} />
      </div>}
      <span style={{ fontFamily: 'var(--tvd-font-mono)', fontSize: 11.5, color: 'rgba(0,0,0,.55)' }} data-testid="tvd-tbreak-text">
        {negative ? `${phrase('时钟偏移：原始时长')} ${fmtD(displayDuration(span, tvd))}${phrase('，时间分解不可用')}` : selfMs == null ? phrase('起止时间不完整，时间分解不可用') : <>
          {isOverview ? '' : phrase('起点偏移 +{0}（相对 Trace 起点，不计入本段时长）｜ ', [fmtD(span.s || 0)])}
          {phrase('自身或未归因 ')}<b style={{ color: k.c }}>{fmtD(selfMs)}</b>{phrase(' ｜ 子级 ')}{fmtD(childSum)}
        </>}
      </span>

      <div style={{ marginTop: 14 }}>
        <div className="tvd-sect">{phrase('Token 用量')}</div>
        {tokenApplicable ? (
          <table className="tvd-kvt" data-testid="tvd-token-table">
            <tbody>
              <tr>
                <td>{phrase('输入 tokens')}</td>
                <td style={{ fontFamily: 'var(--tvd-font-mono)' }} data-testid={isOverview ? 'tvd-root-tokens' : undefined}>
                  <EvidenceValue field="trace.tokenInput" value={tokIn} evidence={tvd.fieldEvidence?.tokens} format={fmtInt} />
                  {tokCache > 0 && (
                    <span style={{ color: '#d48806' }}>{phrase(' (缓存命中 {0})', [fmtInt(tokCache)])}</span>
                  )}
                </td>
              </tr>
              <tr>
                <td>{phrase('输出 tokens')}</td>
                <td style={{ fontFamily: 'var(--tvd-font-mono)' }}><EvidenceValue field="trace.tokenOutput" value={tokOut} evidence={tvd.fieldEvidence?.tokens} format={fmtInt} /></td>
              </tr>
              <tr>
                <td>{phrase('总 tokens')}</td>
                <td style={{ fontFamily: 'var(--tvd-font-mono)' }}><EvidenceValue field="trace.tokenTotal" value={tokIn != null && tokOut != null ? tokIn + tokOut : null} evidence={tvd.fieldEvidence?.tokens} format={fmtInt} /></td>
              </tr>
              <tr>
                <td>{phrase('成本')}</td>
                <td style={{ fontFamily: 'var(--tvd-font-mono)' }}><EvidenceValue field="trace.cost" value={null} missingState="NOT_IMPLEMENTED" reason="PRICING_NOT_IMPLEMENTED" /></td>
              </tr>
            </tbody>
          </table>
        ) : (
          <table className="tvd-kvt" data-testid="tvd-token-table">
            <tbody>
              <tr>
                <td>{phrase('输入 tokens')}</td>
                <td style={{ fontFamily: 'var(--tvd-font-mono)', color: 'var(--tvd-text-3)' }}>—</td>
              </tr>
              <tr>
                <td>{phrase('输出 tokens')}</td>
                <td style={{ fontFamily: 'var(--tvd-font-mono)', color: 'var(--tvd-text-3)' }}>—</td>
              </tr>
              <tr>
                <td>{phrase('总 tokens')}</td>
                <td style={{ fontFamily: 'var(--tvd-font-mono)', color: 'var(--tvd-text-3)' }}>—</td>
              </tr>
              <tr>
                <td>{phrase('说明')}</td>
                <td style={{ color: 'var(--tvd-text-3)' }} data-testid="tvd-token-na">
                  {isRerank ? phrase('N/A（本地元数据精排，不调用生成/嵌入模型，无 token 用量）') : phrase('N/A（该节点不涉及模型调用，无 token 用量）')}
                </td>
              </tr>
            </tbody>
          </table>
        )}
        {(span.type === 'llm' || span.stream) && (
          <p style={{ fontSize: 11, color: 'var(--tvd-text-3)', marginTop: 5 }} data-testid="tvd-mt-ttft">
            {phrase('模型首 token（RUN-004 口径）：')}<span style={{ fontFamily: 'var(--tvd-font-mono)' }}><EvidenceValue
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

/** A 轨前端防御：过程保留键与 otel.events 中的过程事件不得进入通用属性/事件出口。 */
function isProcessAttrKey(key) {
  return String(key || '').startsWith('obs.process.');
}

function stripProcessAttrs(value) {
  if (Array.isArray(value)) return value.map(stripProcessAttrs);
  if (value && typeof value === 'object') {
    const out = {};
    for (const [k, v] of Object.entries(value)) {
      if (!isProcessAttrKey(k)) out[k] = stripProcessAttrs(v);
    }
    return out;
  }
  return value;
}

/** 返回可展示的 otel.events 文本；容器损坏或只剩过程事件时返回 null（整键不展示）。 */
function projectEventsAttr(value) {
  let events = value;
  if (typeof value === 'string') {
    try {
      events = JSON.parse(value);
    } catch {
      return null;
    }
  }
  if (!Array.isArray(events)) return null;
  const kept = events
    .filter((e) => !String((e && e.name) || '').startsWith('obs.process.'))
    .map(stripProcessAttrs);
  return JSON.stringify(kept);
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
      if (isProcessAttrKey(key)) continue;
      if (key === 'otel.events') {
        const projected = projectEventsAttr(value);
        if (projected == null) continue;
        entries.push([key, getObsRedactUserData() ? maskSensitiveText(projected) : projected]);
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
              <tr><th>{phrase('属性键')}</th><th>{phrase('值')}</th><th>{phrase('复制')}</th></tr>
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
      {done ? phrase('已复制') : phrase('复制')}
    </button>
  );
}

/** 事件页签（§6.2 ev）：由 span 数据派生的生命周期事件，时间正序。 */
function EventsTab({ span, tvd }) {
  const events = [];
  events.push({ t: span.s || 0, kind: 'START', text: phrase('Span 开始 · {0}', [span.name]) });
  if (span.stream && span.ttft != null) {
    events.push({ t: (span.s || 0) + span.ttft, kind: 'FIRST_CHUNK', text: phrase('模型首 token · {0}', [fmtD(span.ttft)]) });
  }
  if (span.err) events.push({ t: (span.s || 0) + span.d, kind: 'ERROR', text: phrase('Span 异常结束') });
  events.push({ t: (span.s || 0) + (span.rawDurationMs ?? span.d), kind: 'END', text: phrase('Span 结束 · 时长 {0}', [fmtD(span.rawDurationMs ?? span.d)]) });
  events.sort((a, b) => a.t - b.t);

  return (
    <table className="tvd-evtbl" data-testid="tvd-tab-ev">
      <thead>
        <tr><th>{phrase('时间点')}</th><th>{phrase('事件')}</th><th>{phrase('说明')}</th></tr>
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

/** 过程记录分类（设计 §11 公共 Trace 页面：公开计划/模型/工具/规则结果/推荐依据分别标注）。 */
const PROCESS_GROUPS = [
  { key: 'plan', title: '公开计划', kinds: ['PLAN_DECLARED'] },
  { key: 'model', title: '实际模型调用', kinds: ['MODEL_STARTED', 'MODEL_COMPLETED', 'MODEL_FAILED', 'MODEL_CANCELLED'] },
  { key: 'tool', title: '实际工具调用', kinds: ['TOOL_STARTED', 'TOOL_COMPLETED', 'TOOL_FAILED'] },
  { key: 'result', title: '工具/规则结果', kinds: ['RULE_EVALUATED', 'STEP_STARTED', 'STEP_COMPLETED', 'STEP_FAILED', 'STEP_WAITING'] },
  { key: 'basis', title: '推荐依据', kinds: ['PRESENTATION_OBSERVED'] },
  { key: 'explanation', title: '事后模型解释', kinds: ['EXPLANATION_PUBLISHED'] },
  { key: 'meta', title: '推理阶段记录', kinds: ['REASONING_OBSERVED', 'REASONING_MIRROR_OBSERVED'] },
];

const PROCESS_REASON_LABELS = {
  NONE: '无异常',
  CAPTURE_DISABLED: '过程采集未启用',
  SOURCE_NOT_EMITTED: '源端未上报过程记录',
  CHANNEL_NOT_BUILT: '该来源通道尚未接入',
  NOT_IMPLEMENTED: '该来源过程能力未实现',
  UNDECLARED_SOURCE: '来源未启用（未在 profile 中声明）',
  METADATA_UNAVAILABLE: '首写元数据缺失或非法，不提供过程内容',
  IDENTITY_CONFLICT: '检测到同身份重复行，不提供过程内容',
  RETENTION_EXPIRED: '过程内容已到期，平台不再返回',
  QUERY_LIMIT_REACHED: '已达到过程查询上限，仅返回前缀记录',
  TEMPLATE_UNAVAILABLE: '过程模板版本不可用，不提供过程内容',
  SOURCE_STATUS_UNKNOWN: '来源状态未知（读取异常或审计失败）',
  UNKNOWN: '来源不可确认',
};

function processReasonLabel(code) {
  return phrase(PROCESS_REASON_LABELS[code] || code);
}

function processTimeLabel(value) {
  if (!value) return '—';
  const parsed = Date.parse(value);
  if (!Number.isFinite(parsed)) return String(value);
  return new Date(parsed).toISOString().slice(11, 23);
}

function processJsonBrief(value, depth = 0) {
  if (value == null) return null;
  if (typeof value === 'string') return value;
  try {
    const text = JSON.stringify(value);
    return text.length > 360 && depth === 0 ? `${text.slice(0, 360)}…` : text;
  } catch (e) {
    return String(value);
  }
}

/** 到期可用时长 = expires_at - evaluated_at - RTT（单调时钟）；字段缺失返回 null（保持隐藏）。 */
function processRemainingMs(evidence) {
  if (!evidence || !evidence.retention) return null;
  const evaluated = Date.parse(evidence.retention.evaluatedAt);
  const expires = Date.parse(evidence.retention.expiresAt);
  if (!Number.isFinite(evaluated) || !Number.isFinite(expires)) return null;
  const { rttMs: rtt, receivedAtMono, receivedAtWall } = evidence;
  const monoNow = globalThis.performance?.now();
  if (![rtt, receivedAtMono, receivedAtWall, monoNow].every(Number.isFinite) || rtt < 0) return null;
  const window = expires - evaluated - rtt;
  if (window <= 0) return 0;
  return window - Math.max(0, monoNow - receivedAtMono, Date.now() - receivedAtWall);
}

/** 内容层（设计 v0.8 §6.4）：按 content_state 分派；METADATA_ONLY 只展示片段数与时间区间。 */
const CONTENT_SOURCE_LABELS = {
  VENDOR_SUMMARY: '供应商摘要',
  CAPTURE_SUMMARY: '采集端生成',
};

function processDataValue(data, key) {
  const node = data == null ? null : data[key];
  if (node == null) return null;
  if (typeof node === 'object') return node.value ?? null;
  return node;
}

function processDataInt(data, key) {
  const value = processDataValue(data, key);
  if (value == null || value === '') return null;
  const parsed = Number(value);
  return Number.isFinite(parsed) ? parsed : null;
}

function hasObservedReasoning(record) {
  return record.recordKind === 'REASONING_OBSERVED' && processDataInt(record.data, 'observed_fragments') > 0;
}

function readableReasoningSummary(record) {
  if (!hasObservedReasoning(record)) return null;
  const data = record.data;
  const state = String(processDataValue(data, 'content_state') || '').toUpperCase();
  const source = String(processDataValue(data, 'content_source') || '').toUpperCase();
  const text = processDataValue(data, 'content_text');
  return state === 'READABLE_SUMMARY' && Object.hasOwn(CONTENT_SOURCE_LABELS, source)
    && typeof text === 'string' && text.length > 0 ? { source, text } : null;
}

function ReasoningObservedContent({ record }) {
  const data = record?.data ?? null;
  const fragments = processDataInt(data, 'observed_fragments');
  const firstMs = processDataInt(data, 'first_offset_ms');
  const lastMs = processDataInt(data, 'last_offset_ms');

  const meta = (
    <div className="tvd-reasoning-meta" data-testid="tvd-reasoning-metadata">
      {fragments > 0 ? `片段 ${fragments} 段` : '未观察到独立推理'}
      {fragments > 0 && firstMs != null && lastMs != null
        ? ` · 时间区间 +${fmtD(firstMs)} ~ +${fmtD(lastMs)}（相对调用起点）`
        : ''}
    </div>
  );

  const summary = readableReasoningSummary(record);
  if (!summary) {
    return (
      <div data-testid="tvd-reasoning-metadata-only">
        {meta}
        <div>未取得可读内容</div>
        <div>证据定位：Span {record.spanId} · 记录 {record.recordId}</div>
        {fragments > 0 && <ReasoningFragmentProof evidence={record.fragmentEvidence} />}
      </div>
    );
  }

  const { source, text } = summary;
  const sourceLabel = CONTENT_SOURCE_LABELS[source];
  const sourceClass = source === 'VENDOR_SUMMARY' ? 'vendor' : 'capture';
  return (
    <div data-testid="tvd-reasoning-readable">
      {meta}
      <details className="tvd-reasoning-summary" data-testid="tvd-reasoning-summary">
        <summary>
          <span
            className={`tvd-reasoning-source ${sourceClass}`}
            data-testid="tvd-reasoning-source"
            data-source={source}
          >
            {sourceLabel}（{source}）
          </span>
        </summary>
        <div className={`tvd-reasoning-text ${sourceClass}`} data-testid="tvd-reasoning-text">{text}</div>
      </details>
      {fragments > 0 && <ReasoningFragmentProof evidence={record.fragmentEvidence} />}
    </div>
  );
}

function ReasoningFragmentProof({ evidence }) {
  if (evidence?.algorithm !== 'HMAC-SHA-256' || !evidence.fragments?.length) {
    return <div>未取得片段哈希证据</div>;
  }
  return (
    <details data-testid="tvd-reasoning-fragment-evidence">
      <summary>片段哈希证据（HMAC-SHA-256，{evidence.fragments.length} 段）</summary>
      <div>来源字段 <code>{evidence.sourcePath}</code> · 供应商调用 <code>{evidence.providerCallId}</code></div>
      <div>Trace <code>{evidence.traceId}</code> · Span <code>{evidence.spanId}</code></div>
      <div>调用定位 <code>{evidence.invocationId}</code> · 记录 <code>{evidence.recordId}</code></div>
      <ol>
        {evidence.fragments.map((fragment, index) => (
          <li key={index}>
            {fragment.utf8Bytes} UTF-8 字节 · <code>{fragment.hmacSha256}</code>
          </li>
        ))}
      </ol>
    </details>
  );
}

function ProcessRecordList({ rows }) {
  if (rows.length === 0) return null;
  return (
    <div className="tvd-process-record-list" data-testid="tvd-process-records">
      {rows.map((r) => {
        const appended = r.ruleId === 'SAA_RISK_BRANCH' ? processDataInt(r.data, 'output_count') : null;
        const riskBranch = r.actual?.type === 'TEXT' ? r.actual.value : null;
        const hasRiskFacts = r.recordKind === 'RULE_EVALUATED' && r.result === 'BRANCH_TAKEN'
          && Number.isInteger(appended) && appended >= 0 && ['激进', '保守', '稳健'].includes(riskBranch);
        return (
          <article className="tvd-process-record" key={r.recordId || `${r.spanId}-${r.recordKind}-${r.occurredAt}`}
            data-testid="tvd-process-record">
            <dl className="tvd-process-fields">
              <dt>{phrase("记录")}</dt>
              <dd>
                {r.recordKind === 'REASONING_OBSERVED'
                  ? (hasObservedReasoning(r) ? phrase("独立推理片段") : phrase("推理观测记录"))
                  : (r.recordKind === 'EXPLANATION_PUBLISHED' ? phrase("事后模型解释") : (r.summary || r.summaryCode || r.recordKind))}
                <code className="tvd-process-record-kind">{r.recordKind}</code>
              </dd>
              <dt>{phrase("来源")}</dt>
              <dd><code>{r.sourceKind || '—'} / {r.sourceChannel || '—'}</code></dd>
              {r.result && <>
                <dt>{phrase("状态")}</dt>
                <dd><code>{r.result}</code></dd>
              </>}
              <dt>{phrase("记录时间")}</dt>
              <dd>{processTimeLabel(r.occurredAt)}</dd>
            </dl>
            <div className="tvd-process-content">
              <div className="tvd-process-content-label">{phrase("内容与证据")}</div>
              {r.ruleId && <div>规则 {r.ruleId} · {r.operator || '—'} → {r.result || '—'}</div>}
              {hasRiskFacts
                ? <div data-testid="tvd-process-wealth-risk">{phrase('命中「{0}」风险分支，实际追加 {1} 条产品。', [riskBranch, appended])}</div>
                : r.actual != null && <div>实际：{processJsonBrief(r.actual)}</div>}
              {r.expected != null && <div>期望：{processJsonBrief(r.expected)}</div>}
              {r.recordKind === 'REASONING_OBSERVED'
                ? <ReasoningObservedContent record={r} />
                : r.recordKind === 'EXPLANATION_PUBLISHED'
                  ? <div data-testid="tvd-process-posthoc">{processDataValue(r.data, 'public_explanation')}</div>
                  : !hasRiskFacts && r.data != null && <div><code>{processJsonBrief(r.data)}</code></div>}
              {r.implementationRef && <div>实现位置：{r.implementationRef}</div>}
              {(r.evidenceRefs || []).length > 0 && (
                <div>
                  证据：
                  {r.evidenceRefs.map((ref, i) => (
                    <span key={i} className="tvd-tag" style={{ marginRight: 4 }}>
                      {ref.kind}:{ref.available ? ref.ref : phrase("不可用")}
                    </span>
                  ))}
                </div>
              )}
            </div>
          </article>
        );
      })}
    </div>
  );
}

/**
 * 推理过程页签（设计 §8.3 / §11）。
 *
 * 只服务已打开选定 Trace 的组件内存：不写 localStorage/IndexedDB，关闭或切换 Trace 即释放。
 * 到期以 expires_at-evaluated_at-RTT 计算，非正值/校时字段缺失都隐藏记录；到期文案只表示
 * 平台不再返回，绝不表述为“已删除”。SDK 原生映射恒标 NOT_PROVEN。
 */
function ProcessTab({ tvd, span }) {
  const showReasoningDiagnostics = useObsDisplayOption('showReasoningDiagnostics');
  const [tick, setTick] = useState(0);
  const expiredEvidence = useRef(null);
  const evidence = tvd.processEvidence || null;
  const remainingMs = processRemainingMs(evidence);

  useEffect(() => {
    if (!evidence) return undefined;
    const wake = () => {
      const remaining = processRemainingMs(evidence);
      if (remaining != null && remaining <= 0) expiredEvidence.current = evidence;
      setTick((n) => n + 1);
    };
    if (remainingMs != null && remainingMs <= 0) expiredEvidence.current = evidence;
    const timer = remainingMs > 0 && expiredEvidence.current !== evidence
      ? setTimeout(wake, Math.min(Math.ceil(remainingMs), 2_147_483_647))
      : null;
    document.addEventListener('visibilitychange', wake);
    window.addEventListener('pageshow', wake);
    return () => {
      if (timer != null) clearTimeout(timer);
      document.removeEventListener('visibilitychange', wake);
      window.removeEventListener('pageshow', wake);
    };
  }, [evidence, remainingMs, tick]);

  if (!evidence) {
    return (
      <div className="tvd-empty" data-testid="tvd-process-unrequested">
        {phrase('本次详情未请求推理过程（includeProcess=false）')}
      </div>
    );
  }

  const expired = expiredEvidence.current === evidence || (remainingMs != null && remainingMs <= 0);
  const records = expired || remainingMs == null ? [] : (evidence.records || []);
  const reasons = (evidence.reasonCodes || []).filter((code) => code && code !== 'NONE');
  const retention = evidence.retention;
  const observed = records.filter(hasObservedReasoning);
  const captureDisabled = evidence.captureState === 'DISABLED'
    || evidence.captureState === 'CAPTURE_DISABLED'
    || reasons.includes('CAPTURE_DISABLED');
  const reasoningDisabled = captureDisabled
    || evidence.capabilities?.reasoningCaptureEnabled === false
    || evidence.capabilities?.enabled === false;
  const readable = observed.some((record) => readableReasoningSummary(record) !== null);
  const allSystems = evidence.capabilities?.systems || [];
  const visibleSystems = reasoningDisabled && tvd?.systemKey
    ? allSystems.filter((s) => s.systemKey === tvd.systemKey)
    : allSystems;
  const formatSystemStatus = (status) => {
    if (reasoningDisabled && status === 'NOT_IMPLEMENTED') return '—（未启用）';
    return status || '—';
  };

  return (
    <div data-testid="tvd-tab-pr" data-tick={tick}>
      {showReasoningDiagnostics && (
        <div className="tvd-sec" data-testid="tvd-process-summary">
          <div className="tvd-mtag" data-testid="tvd-process-capture">采集状态：{expired ? 'EXPIRED' : evidence.captureState}</div>
          <div className="tvd-mtag" data-testid="tvd-process-reasoning-metadata">
            供应商推理元数据：{reasoningDisabled ? '未启用' : (observed.length > 0 ? '已观测' : '未观察到独立推理')}
          </div>
          {readable && (
            <div className="tvd-mtag" data-testid="tvd-process-readable-content">
              可读推理摘要：{'可查看'}
            </div>
          )}
          <div className="tvd-mtag" data-testid="tvd-process-native-reasoning">
            SDK 原生映射：{evidence.capabilities?.nativeReasoning || 'NOT_PROVEN'}
          </div>
          {visibleSystems.map((s) => (
            <div key={s.systemKey} className="tvd-mtag">
              来源 {s.systemKey}：{formatSystemStatus(s.status)}
            </div>
          ))}
          {(evidence.capabilities?.channels || []).length > 0 && (
            <div className="tvd-mtag">
              通道：{(evidence.capabilities.channels || []).map((c) => `${c.channel}=${c.status}`).join('，')}
            </div>
          )}
          {retention && (
            <div className="tvd-mtag" data-testid="tvd-process-retention">
              内容期限：{processTimeLabel(retention.expiresAt)}（到期只表示平台不再返回）
            </div>
          )}
        </div>
      )}
      {reasons.length > 0 && (
        <div className="tvd-empty" data-testid="tvd-process-reasons">
          {reasons.map((code) => `${processReasonLabel(code)}（${code}）`).join('；')}
        </div>
      )}

      {expired && (
        <div className="tvd-empty" data-testid="tvd-process-expired">
          过程内容已到期，平台不再返回本 Trace 的过程内容；普通链路字段不受影响。
        </div>
      )}

      {!expired && remainingMs != null && records.length === 0 && (
        <div className="tvd-empty" data-testid="tvd-process-empty">
          没有可展示的过程记录（采集状态 {evidence.captureState}）。
        </div>
      )}

      {!expired && remainingMs == null && (evidence.records || []).length > 0 && (
        <div className="tvd-empty" data-testid="tvd-process-hidden">
          校时字段缺失，过程内容保持隐藏。
        </div>
      )}

      {records.length > 0 && (() => {
        const bySpan = new Map();
        for (const record of records) {
          const key = record.spanId || 'unknown';
          if (!bySpan.has(key)) bySpan.set(key, []);
          bySpan.get(key).push(record);
        }
        const spanNames = tvd.byId instanceof Map ? tvd.byId : new Map();
        const ordered = [...bySpan.entries()].sort(([a], [b]) => {
          if (a === span?.id) return -1;
          if (b === span?.id) return 1;
          return 0;
        });
        return ordered.map(([spanId, spanRecords]) => {
          const spanName = spanNames.get(spanId)?.name || spanId;
          const known = new Set(PROCESS_GROUPS.flatMap((g) => g.kinds));
          const others = spanRecords.filter((r) => !known.has(r.recordKind));
          return (
            <div className="tvd-sec" key={spanId} data-testid={`tvd-process-span-${spanId}`}>
              <h4>
                {spanName}
                <span className="tvd-tag" style={{ marginLeft: 6 }}>{spanId}</span>
                {spanId === span?.id ? <span className="tvd-tag" style={{ marginLeft: 6 }}>当前 Span</span> : null}
              </h4>
              {PROCESS_GROUPS.map((group) => {
                const rows = spanRecords.filter((r) => group.kinds.includes(r.recordKind));
                if (rows.length === 0) return null;
                return (
                  <div key={group.key} data-testid={`tvd-process-${group.key}`}>
                    <div className="tvd-io-note" role="status">{group.title}</div>
                    <ProcessRecordList rows={rows} />
                  </div>
                );
              })}
              {others.length > 0 && (
                <div data-testid="tvd-process-other">
                  <div className="tvd-io-note" role="status">其它记录</div>
                  <ProcessRecordList rows={others} />
                </div>
              )}
            </div>
          );
        });
      })()}
    </div>
  );
}

/** 原始错误框：展示归一化的模型/上游原始错误码与描述（与源头程序无关的通用呈现）。 */
function ErrorBanner({ errInfo }) {
  return (
    <div data-testid="tvd-io-error" role="alert"
      style={{ border: '1px solid #ffccc7', background: '#fff2f0', color: '#cf1322',
               borderRadius: 6, padding: '8px 10px', fontSize: 12, overflowWrap: 'anywhere' }}>
      <strong>{phrase('原始错误')}{errInfo.code ? ` · ${errInfo.code}` : ''}</strong>
      {errInfo.source ? (
        <span style={{ color: '#8c6c24', marginInlineStart: 8 }}>
          {phrase('来源：')}{errInfo.source}
        </span>
      ) : null}
      {errInfo.message ? <div style={{ marginTop: 4 }}>{errInfo.message}</div> : null}
    </div>
  );
}
