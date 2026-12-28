import { SHOW_COVERAGE_OVERLAY } from './tvdModel';
import { phrase } from '../../i18n/phrases';
import { useI18n } from '../../i18n/I18nProvider';
import React, { useMemo, useRef } from 'react';
import { tvdKindMeta, ic, fmtD, fmtSpanDuration, fmtTok } from './tvdTokens';
import { barGeom, selfDuration, SLOW_MS, displayDuration } from './tvdModel';

/**
 * WaterfallView — 瀑布分析（规格 §4）：结构树列 × 时间条列。
 *
 * 行 = [chevron][KIND 徽章][名称][慢标记/循环标记][迷你指标]，右列时间条按全局时间窗归一化；
 * E2E 标线（--tvd-gold 虚线）标出首响时刻；行点击选中进 Inspector（规格 §7.1 单一详情入口）。
 */

/**
 * 过滤只作用于当前行，后代投影到可见祖先。
 * systemFilterOn=true 时额外隐藏 HTTP/DB 系统噪声（P0-4 业务步骤过滤）。
 */
export function computeKindHidden(tvd, kindFilter, systemFilterOn, gatewayDetails = false) {
  const hidden = new Set();
  for (const sp of tvd.spans) {
    if (!kindFilter.has(sp.type)) hidden.add(sp.id);
    else if (systemFilterOn && tvd.difyWorkflow && !sp.err
        && ['http', 'db', 'cache', 'queue', 'internal', 'request'].includes(sp.type)) {
      hidden.add(sp.id);
    } else if (systemFilterOn && !tvd.difyWorkflow && !sp.err &&
      ((sp.type === 'gateway' && !gatewayDetails) || sp.type === 'db' || (sp.type === 'http' && sp.parentId))) hidden.add(sp.id);
  }
  return hidden;
}

export function spanMatchesSearch(span, query) {
  const needle = String(query || '').trim().toLowerCase();
  const kind = tvdKindMeta(span.type);
  return [span.name, span.id, span.model, span.nodeId, span.operationName, span.attributes?.['node.type'],
    span.attributes?.['node.execution_id'], phrase(kind.label), kind.en]
    .some(value => value != null && String(value).toLowerCase().includes(needle));
}

/** 灰显分层（demo applyDim 语义）：仅看错误 → dim（含错误子树外全部）；关键路径/搜索 → half。dim 优先级高于 half。 */
export function computeDimSets(tvd, visibleSet, { errorClosureSet, criticalSet, q }) {
  const dim = new Set();
  const half = new Set();
  const needle = String(q || '').trim();
  for (const sp of tvd.spans) {
    if (!visibleSet.has(sp.id)) continue; // 被对象筛选隐藏的行不再叠加灰显
    if (errorClosureSet && !errorClosureSet.has(sp.id)) { dim.add(sp.id); continue; }
    if (criticalSet && !criticalSet.has(sp.id)) half.add(sp.id);
    else if (needle && !spanMatchesSearch(sp, needle)) half.add(sp.id);
  }
  return { dim, half };
}

/** 慢调用标记：打开后按时长 ≥ SLOW_MS（2s）标「慢」；含慢×N = 子树（不含自身）里 ≥2s 的节点数。 */
export function computeSlowMarks(tvd, slowOn) {
  if (!slowOn) return { rankOf: new Map(), aggCount: new Map(), dim: new Set() };
  const rankOf = new Map();
  for (const sp of tvd.spans) {
    if (sp.d >= SLOW_MS) rankOf.set(sp.id, true);
  }
  const countSlowDesc = (sp) => {
    let n = 0;
    for (const child of sp.children || []) {
      if (child.d >= SLOW_MS) n += 1;
      n += countSlowDesc(child);
    }
    return n;
  };
  const aggCount = new Map();
  for (const sp of tvd.spans) {
    const n = countSlowDesc(sp);
    if (n > 0) aggCount.set(sp.id, n);
  }
  return { rankOf, aggCount, dim: new Set() };
}

export default function WaterfallView({
  tvd,
  expanded,
  selectedId,
  hiddenSet,
  dimSet,
  halfSet,
  loopExpanded,
  onToggleLoop,
  slowMarks,
  onToggle,
  onSelect,
  onRowKeyDown,
  collapseAll,
  onCollapseAll,
  onHoverSpan,
  businessFilterOn,
  gatewayDetails, onToggleGateway,
  onToggleBusinessFilter,
}) {
  useI18n();
  const total = tvd.totalMs || 1;
  const timeScaleAvailable = tvd.totalDurationMs != null;
  const e2eFrac = timeScaleAvailable && tvd.e2eFirstMs != null && total > 0 ? tvd.e2eFirstMs / total : null;
  const rowsRef = useRef(null);

  const ticks = useMemo(() => {
    if (tvd.totalDurationMs == null) return [];
    const list = [];
    for (let i = 0; i <= 5; i += 1) {
      const frac = i / 5;
      list.push({ left: `${frac * 100}%`, label: fmtD(tvd.totalDurationMs * frac), end: i === 5 });
    }
    return list;
  }, [tvd.totalDurationMs]);

  // 行渲染集合：祖先展开 ∪ 循环组展开；对象筛选/灰显按行叠加（demo 语义）
  const gatewayCount = tvd.spans.filter(sp => sp.type === 'gateway' && !sp.err).length;
  const { visibleSpans, parents } = useMemo(() => {
    const parents = new Set();
    const visibleSpans = [];
    // Flattened spans are in tree preorder. A filtered row passes its visible parent
    // down to its children, independently of that row's own expansion state.
    const nearest = new Map();
    for (const span of tvd.spans) {
      const parent = nearest.get(span.parentId);
      if (hiddenSet.has(span.id)) {
        nearest.set(span.id, parent);
        continue;
      }
      if (parent) parents.add(parent.id);
      const depth = parent ? parent.depth + 1 : 0;
      const open = (!parent || (parent.open && expanded.has(parent.id)))
        && !(span.grp && span.roundIndex > 1 && !loopExpanded.has(span.grp));
      nearest.set(span.id, { id: span.id, depth, open });
      if (open) visibleSpans.push(depth === span.depth ? span : { ...span, depth });
    }
    return { visibleSpans, parents };
  }, [tvd, expanded, hiddenSet, loopExpanded]);
  const shownCount = visibleSpans.length;

  return (
    <div className="tvd-scroller" id="tvd-wfview" data-testid="tvd-wfview">
      <div className="tvd-column-heads" role="row">
        <div className="tvd-column-head structure" role="columnheader">
          <span>{phrase('结构')}</span>
          <span className="tvd-column-count" data-testid="tvd-span-count">{shownCount}{tvd.difyWorkflow ? ' / ' + tvd.spans.length : ''} SPANS</span>
          <button
            className="tvd-column-action"
            id="tvd-bizfilter"
            type="button"
            aria-pressed={businessFilterOn}
            title={businessFilterOn ? phrase('显示网关、HTTP 和数据库调用') : phrase('仅业务步骤')}
            onClick={onToggleBusinessFilter}
            data-testid="tvd-bizfilter"
          >
            {businessFilterOn ? phrase('显示全部') : phrase('仅业务步骤')}
          </button>
          {businessFilterOn && gatewayCount > 0 && (
            <button type="button" className="tvd-column-action" data-testid="tvd-gateway"
              aria-pressed={gatewayDetails} onClick={onToggleGateway}>
              {gatewayDetails ? phrase('收起网关') : phrase('网关明细 ({0})', [gatewayCount])}
            </button>
          )}
          <button className="tvd-column-action" id="tvd-collapseall" type="button" onClick={onCollapseAll}>
            {collapseAll ? phrase('全部展开') : phrase('全部折叠')}
          </button>
        </div>
        <div className="tvd-column-head time" role="columnheader">
          <div className="tvd-time-heading">
            <span>{phrase('时长分布')}</span>
            <span className="tvd-column-count" data-testid="tvd-waterfall-duration">{tvd.difyWorkflow ? phrase('全链路耗时') : tvd.durationReason === 'BUSINESS_ENVELOPE' ? phrase('业务网络时长') : 'E2E'} {tvd.totalDurationMs == null ? phrase("不可用") : fmtD(tvd.totalDurationMs)}</span>
            {SHOW_COVERAGE_OVERLAY && tvd.spans.some(sp => sp.coverage?.childCount && sp.coverage.selfMs > 0) &&
              <span className="tvd-column-count tvd-gap-key"
                title={phrase('斜纹表示直接子调用未覆盖的时间，可能包含自身处理、等待或未采集的调用。实色表示有子调用覆盖。')}>
                {phrase('斜纹 · 子调用未覆盖')}
              </span>}
          </div>
          <div className="tvd-axis" id="tvd-axis">
            {!timeScaleAvailable && <span className="tvd-column-count" data-testid="tvd-time-scale-unavailable">{phrase('无可信时间尺度')}</span>}
            {ticks.map((t) => (
              <span key={`tick-${t.left}`} className={`tick${t.end ? ' end' : ''}`} style={{ left: t.left }}>{t.label}</span>
            ))}
          </div>
        </div>
      </div>
      <div className="tvd-stage" id="tvd-stage">
        {e2eFrac != null && (
          <div
            className={`tvd-e2eline${e2eFrac > 0.5 ? ' flip' : ''}`}
            id="tvd-e2eline"
            data-testid="tvd-e2eline"
            data-label={phrase('E2E 首响 {0}', [fmtD(tvd.e2eFirstMs)])}
            title={phrase('E2E 首响 {0}', [fmtD(tvd.e2eFirstMs)])}
            style={{ left: `calc(var(--tvd-tree) + (100% - var(--tvd-tree)) * ${e2eFrac.toFixed(6)})` }}
          />
        )}
        <div
          ref={rowsRef}
          id="tvd-rows"
          data-testid="tvd-rows"
          role="listbox"
          aria-label={phrase('Span 瀑布行')}
          onKeyDown={onRowKeyDown}
        >
          {visibleSpans.map((sp) => (
            <Row
              key={sp.id}
              span={sp}
              tvd={tvd}
              total={total}
              timeScaleAvailable={timeScaleAvailable}
              expanded={expanded.has(sp.id)}
              hasChildren={parents.has(sp.id)}
              selected={sp.id === selectedId}
              rank={slowMarks.rankOf.get(sp.id)}
              agg={slowMarks.aggCount.get(sp.id)}
              dim={dimSet.has(sp.id)}
              half={halfSet.has(sp.id) && !dimSet.has(sp.id)}
              loopExpanded={loopExpanded.has(sp.grp)}
              onToggle={onToggle}
              onSelect={onSelect}
              onHoverSpan={onHoverSpan}
            />
          ))}
          {shownCount === 0 && (
            <div className="tvd-empty" data-testid="tvd-wf-empty">{phrase('当前筛选无结果，试试放宽条件')}</div>
          )}
        </div>
      </div>
    </div>
  );
}

function Row({ span, tvd, total, timeScaleAvailable, expanded, hasChildren, selected, rank, agg, dim, half, loopExpanded, onToggle, onSelect, onHoverSpan, onToggleLoop }) {
  const k = tvdKindMeta(span.type);
  const dShow = displayDuration(span, tvd);
  const geom = barGeom({ ...span, d: dShow }, total);
  const sel = selected;

  return (
    <div
      className={`tvd-row${sel ? ' selrow' : ''}${dim ? ' dim' : ''}${half ? ' half' : ''}`}
      data-id={span.id}
      data-type={span.type}
      role="option"
      aria-selected={sel}
      tabIndex={0}
      aria-label={`${phrase(k.label)} ${span.name} ${span.durationMissing ? phrase('耗时未提供') : fmtD(dShow)}`}
      onClick={() => { onSelect(span.id); }}
      onKeyDown={(e) => { if (e.key === 'Enter') onSelect(span.id); }}
      onMouseEnter={(e) => onHoverSpan(span, e)}
      onMouseLeave={() => onHoverSpan(null)}
    >
      <StructureCell
        span={span}
        tvd={tvd}
        expanded={expanded}
        hasChildren={hasChildren}
        rank={rank}
        agg={agg}
        loopExpanded={loopExpanded}
        onToggleLoop={onToggleLoop}
        onToggle={onToggle}
      />
      <div className="tvd-cr tvd-time-cell">
        {timeScaleAvailable && span.timingKnown === false && <span className="tvd-column-count">{phrase('未采集起点')}</span>}
        {timeScaleAvailable && span.timingKnown !== false && <div
          className={`tvd-bar${span.grp ? ' grp' : ''}${span.err ? ' errbar errtick' : ''}${sel ? ' selpill' : ''}`}
          data-id={span.id}
          data-start={span.s || 0}
          data-dur={span.d}
          style={geom}
          title={span.name}
        >
          {SHOW_COVERAGE_OVERLAY && span.coverage?.childCount > 0 && span.d > 0 && dShow === span.d && span.coverage.gaps.map(g =>
            <i key={g.start} className="tvd-uncovered" data-gap-ms={g.duration}
              title={phrase('自身或未归因 {0}', [fmtD(g.duration)])}
              style={{ left: (100 * g.start / span.d) + '%', width: (100 * g.duration / span.d) + '%' }} />)}
          {rank != null && <span className="tvd-topn">{rank}</span>}
        </div>}
      </div>
    </div>
  );
}

/** 结构列单元格（行与树宽测量探针共用；探针场景事件回调为空）。 */
function StructureCell({ span, tvd, expanded, hasChildren, rank, agg, loopExpanded, onToggleLoop, onToggle }) {
  const k = tvdKindMeta(span.type);
  const isLoopRep = !!span.loopRep;
  const loopOpen = !!loopExpanded;
  const compactLlm = span.type === 'llm';
  const control = compactLlm && span.attributes?.['ai.model.role'] === 'control';
  const badgeTok = span.loopRep && span.loopTokens > 0
    ? fmtTok(span.loopTokens)
    : (span.tok ? fmtTok((span.tok[0] || 0) + (span.tok[1] || 0)) : null);

  return (
    <div className="tvd-cl tvd-structure-cell" style={{ paddingLeft: span.depth * 15 }}>
      <span
        className={`tvd-twisty${isLoopRep ? (loopOpen ? ' open' : '') : hasChildren ? (expanded ? ' open' : '') : ' leaf'}`}
        data-tw={span.id}
        title={isLoopRep ? (loopOpen ? phrase('收起循环轮次') : phrase('展开循环 {0} 轮', [span.loopCount])) : undefined}
        onClick={(e) => {
          e.stopPropagation();
          if (isLoopRep && onToggleLoop) onToggleLoop(span.grp);
          else if (hasChildren && onToggle) onToggle(span.id);
        }}
      >
        <span dangerouslySetInnerHTML={ic('chevron')} />
      </span>
      <span className="tvd-kbadge" title={k.en} style={{ '--kind': k.c, '--kind-ink': k.ink, '--kind-rgb': k.rgb }}>
        {control ? [phrase('中控'), span.attributes['ai.control.layer']].filter(Boolean).join(' ') : phrase(k.label)}
      </span>
      {(!compactLlm || (!span.model && !span.attributes?.['display.name'])) && (
        <span className={`tvd-name${span.id === tvd.rootId ? ' rootname' : ''}`} title={span.name}>{span.name}</span>
      )}
      {compactLlm && (span.model
        ? <span className="tvd-modeltag tvd-llm-model" title={span.model}>{span.model}</span>
        : <span className="tvd-model-missing" title={span.name}>{phrase('模型未采集')}</span>
      )}
      {span.orphanReason === 'PARENT_SPAN_MISSING' && (
        <span className="tvd-subtag" data-testid="tvd-missing-parent-row">{phrase('父 Span 缺失')}</span>
      )}
      {span.clockSkewReason && span.parentOverflow !== 0 && (
        <span
          className="tvd-subtag tvd-clock-skew"
          title={span.parentOverflow > 0 ? phrase('超出父调用区间 {0} ms', [span.parentOverflow]) : span.clockSkewReason}
          aria-label={`${(span.parentOverflow > 0 ? phrase('超出父调用区间') : phrase('时钟疑似偏移'))}：${span.clockSkewReason}`}
        >
          {(span.parentOverflow > 0 ? phrase('超出父调用区间') : phrase('时钟疑似偏移'))}
        </span>
      )}
      {span.loopRep && <span className="tvd-subtag">{phrase('循环 ×')}{span.loopCount}</span>}
      {span.err && <span style={{ color: 'var(--tvd-error)', fontWeight: 700, fontSize: 11, flex: 'none' }}>{phrase('失败')}</span>}
      {rank != null && <span className="tvd-slowb" title={phrase('耗时 ≥ 2s')}>{phrase('慢')}</span>}
      {agg > 0 && <span className="tvd-slowb agg" title={phrase('子树含 ≥2s 节点，展开查看')}>{phrase('含慢×')}{agg}</span>}
      <span className="tvd-mini">
        {!compactLlm && badgeTok && <span className="tvd-tok">{badgeTok}</span>}
        {!compactLlm && span.model && <span className="tvd-modeltag">{span.model}</span>}
        {!compactLlm && span.cache != null && span.cache > 0 && <span className="tvd-cachetag">{phrase('缓存')} {fmtTok(span.cache)}</span>}
        <span className="du">{span.durationMissing ? phrase('耗时未提供')
          : fmtSpanDuration(displayDuration(span, tvd), { subMs: (tvd.totalDurationMs || 0) > 0 && span.id !== tvd.rootId })}</span>
      </span>
    </div>
  );
}

/** hover 弹卡数据（规格 §4.7 六区块）。 */
export function hoverCardModel(span, tvd) {
  const total = tvd.totalMs || 1;
  const children = tvd.childrenOf.get(span.id) || [];
  const negative = displayDuration(span, tvd) < 0;
  const e2ePct = !negative && tvd.e2eFirstMs ? Math.round((span.d / tvd.e2eFirstMs) * 100) : null;
  return {
    kind: tvdKindMeta(span.type),
    name: span.name,
    start: fmtD(span.s || 0),
    dur: span.durationMissing ? phrase('耗时未提供') : fmtD(displayDuration(span, tvd)),
    e2ePct: e2ePct != null ? `${e2ePct}%` : null,
    tokens: span.tok ? `${(span.tok[0] || 0) + (span.tok[1] || 0)}` : null,
    cache: span.cache,
    model: span.model,
    stream: span.stream,
    ttft: span.ttft,
    selfT: negative || span.coverage === null || span.durationMissing ? '—' : fmtD(selfDuration(span, children)),
    subT: span.durationMissing ? phrase('耗时未提供') : fmtD(displayDuration(span, tvd)),
  };
}
