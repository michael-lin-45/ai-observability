import React, { useLayoutEffect, useMemo, useRef } from 'react';
import { TVD_KIND, ic, fmtD, fmtTok } from './tvdTokens';
import { barGeom, selfDuration } from './tvdModel';

/**
 * WaterfallView — 瀑布分析（规格 §4）：结构树列 × 时间条列。
 *
 * 行 = [chevron][KIND 徽章][名称][慢标记/循环标记][迷你指标]，右列时间条按全局时间窗归一化；
 * E2E 标线（--tvd-gold 虚线）标出首响时刻；行点击选中进 Inspector（规格 §7.1 单一详情入口）。
 */

/** 可见行集合：对象筛选 ∩ 仅看错误（demo applyObjectFilters 语义）。
 * 搜索未命中的行不隐藏，改灰显（half）——对齐 DEMO applyDim。 */
export function computeVisibility(tvd, { kindFilter, errorOnly }) {
  const visible = new Set();
  for (const sp of tvd.spans) {
    if (!kindFilter.has(sp.type)) continue;
    if (errorOnly && !errorOnly.has(sp.id)) continue;
    visible.add(sp.id);
  }
  return visible;
}

/** 搜索灰显集合：命中行及其子树保持高亮，其余行降透明（demo matchQ 语义）。 */
export function computeSearchDim(tvd, visibleSet, q) {
  const dim = new Set();
  const needle = String(q || '').toLowerCase();
  if (!needle) return dim;
  const hit = (sp) => `${sp.name}${sp.model || ''}${TVD_KIND[sp.type].label}${sp.nodeId || ''}`.toLowerCase().includes(needle);
  for (const sp of tvd.spans) {
    if (visibleSet.has(sp.id) && !hit(sp)) dim.add(sp.id);
  }
  return dim;
}

/** 慢 TOP-5 标记（对齐 DEMO applyDim 语义：只加「慢 N」/「含慢×N」徽标，不做灰显）。
 * 0905 修复：此前自加的"非慢子树全量降透明"导致结构树大面积灰显，与 DEMO 不符。 */
export function computeSlowMarks(tvd, slowOn) {
  if (!slowOn) return { rankOf: new Map(), aggCount: new Map(), dim: new Set() };
  const sorted = [...tvd.spans].sort((a, b) => b.d - a.d);
  const seenGrp = new Set();
  const top5 = [];
  for (const sp of sorted) {
    const key = sp.grp || sp.id;
    if (seenGrp.has(key)) continue;
    seenGrp.add(key);
    top5.push(sp);
    if (top5.length >= 5) break;
  }
  const rankOf = new Map();
  top5.forEach((sp, i) => rankOf.set(sp.id, i + 1));
  const aggCount = new Map();
  for (const sp of top5) {
    let cur = sp;
    while (cur.parentId && tvd.byId.has(cur.parentId)) {
      cur = tvd.byId.get(cur.parentId);
      aggCount.set(cur.id, (aggCount.get(cur.id) || 0) + 1);
    }
  }
  return { rankOf, aggCount, dim: new Set() };
}

export default function WaterfallView({
  tvd,
  expanded,
  selectedId,
  visibleSet,
  searchDim,
  slowMarks,
  onToggle,
  onSelect,
  onRowKeyDown,
  collapseAll,
  onCollapseAll,
  onHoverSpan,
  onTreeWidthChange,
}) {
  const total = tvd.totalMs || 1;
  const e2eFrac = tvd.e2eFirstMs != null && total > 0 ? tvd.e2eFirstMs / total : null;
  const rowsRef = useRef(null);

  const ticks = useMemo(() => {
    const list = [];
    for (let i = 0; i <= 5; i += 1) {
      const frac = i / 5;
      list.push({ left: `${frac * 100}%`, label: fmtD(total * frac), end: i === 5 });
    }
    return list;
  }, [total]);

  const visibleSpans = tvd.spans.filter(
    (sp) => visibleSet.has(sp.id) && ancestorsOpen(sp, tvd.byId, visibleSet, expanded),
  );
  const shownCount = visibleSpans.length;

  // 结构树宽度自适应（对齐 DEMO syncTreeWidth/measureTreeMax：min(容器×58%, max(300, 自然宽+14))）。
  // 必须用"离屏探针测自然宽度"：若测当前列的 scrollWidth，内容放得下时返回列宽本身，
  // +14 后触发重渲染 → 宽度正反馈棘轮（0905 实测涨到 58% 上限、时间条被挤没）。
  // 探针同步 append→测量→移除，不残留在 DOM 中（不影响可访问性查询）。
  useLayoutEffect(() => {
    const rows = rowsRef.current;
    if (!rows || !onTreeWidthChange) return undefined;
    const cells = rows.querySelectorAll('.tvd-structure-cell');
    if (cells.length === 0) return undefined;
    const probe = document.createElement('div');
    probe.className = 'tvd-tree-probe';
    probe.setAttribute('aria-hidden', 'true');
    probe.innerHTML = [...cells]
      .map((c) => `<div class="tvd-row"><div class="tvd-cl tvd-structure-cell">${c.innerHTML}</div></div>`)
      .join('');
    rows.appendChild(probe);
    let max = 0;
    probe.querySelectorAll('.tvd-structure-cell').forEach((cl) => {
      max = Math.max(max, cl.getBoundingClientRect().width);
    });
    rows.removeChild(probe);
    const left = rows.closest('.tvd-left');
    const avail = (left && left.parentElement ? left.parentElement.clientWidth : 0) || 1200;
    const w = Math.min(Math.round(avail * 0.58), Math.max(300, Math.ceil(max) + 14));
    onTreeWidthChange(w);
    return undefined;
  }, [visibleSpans, expanded, searchDim, onTreeWidthChange]);

  return (
    <div className="tvd-scroller" id="tvd-wfview" data-testid="tvd-wfview">
      <div className="tvd-column-heads" role="row">
        <div className="tvd-column-head structure" role="columnheader">
          <span>结构</span>
          <span className="tvd-column-count" data-testid="tvd-span-count">{shownCount} SPANS</span>
          <button className="tvd-column-action" id="tvd-collapseall" type="button" onClick={onCollapseAll}>
            {collapseAll ? '全部展开' : '全部折叠'}
          </button>
        </div>
        <div className="tvd-column-head time" role="columnheader">
          <span>时长分布</span>
          <span className="tvd-column-count">E2E {fmtD(tvd.totalMs)}</span>
        </div>
      </div>
      <div className="tvd-axiswrap">
        <div className="tvd-axis" id="tvd-axis">
          {ticks.map((t) => (
            <span key={`tick-${t.left}`} className={`tick${t.end ? ' end' : ''}`} style={{ left: t.left }}>{t.label}</span>
          ))}
        </div>
      </div>
      <div className="tvd-stage" id="tvd-stage">
        {e2eFrac != null && (
          <div
            className={`tvd-e2eline${e2eFrac > 0.5 ? ' flip' : ''}`}
            id="tvd-e2eline"
            data-testid="tvd-e2eline"
            data-label={`E2E 首响 ${fmtD(tvd.e2eFirstMs)}`}
            title={`E2E 首响 ${fmtD(tvd.e2eFirstMs)}`}
            style={{ left: `calc(var(--tvd-tree) + (100% - var(--tvd-tree)) * ${e2eFrac.toFixed(6)})` }}
          />
        )}
        <div
          ref={rowsRef}
          id="tvd-rows"
          data-testid="tvd-rows"
          role="listbox"
          aria-label="Span 瀑布行"
          onKeyDown={onRowKeyDown}
        >
          {visibleSpans.map((sp) => (
            <Row
              key={sp.id}
              span={sp}
              tvd={tvd}
              total={total}
              expanded={expanded.has(sp.id)}
              hasChildren={sp.children.length > 0}
              selected={sp.id === selectedId}
              rank={slowMarks.rankOf.get(sp.id)}
              agg={slowMarks.aggCount.get(sp.id)}
              dim={searchDim.has(sp.id)}
              onToggle={onToggle}
              onSelect={onSelect}
              onHoverSpan={onHoverSpan}
            />
          ))}
          {shownCount === 0 && (
            <div className="tvd-empty" data-testid="tvd-wf-empty">当前筛选无结果，试试放宽条件</div>
          )}
        </div>
      </div>
    </div>
  );
}

/** 行显隐：祖先被筛掉 → 隐藏；祖先被折叠 → 隐藏。 */
function ancestorsOpen(sp, byId, visibleSet, expanded) {
  let cur = sp;
  while (cur.parentId && byId.has(cur.parentId)) {
    cur = byId.get(cur.parentId);
    if (!visibleSet.has(cur.id) || !expanded.has(cur.id)) return false;
  }
  return true;
}

function Row({ span, tvd, total, expanded, hasChildren, selected, rank, agg, dim, onToggle, onSelect, onHoverSpan }) {
  const k = TVD_KIND[span.type];
  const geom = barGeom(span, total);
  const sel = selected;
  const badgeTok = span.loopRep && span.loopTokens > 0
    ? `↑${fmtTok(span.loopTokens)}`
    : (span.tok ? `↑${fmtTok(span.tok[0])}${span.tok[1] ? ` ↓${fmtTok(span.tok[1])}` : ''}` : null);

  return (
    <div
      className={`tvd-row${sel ? ' selrow' : ''}${dim ? ' half' : ''}`}
      data-id={span.id}
      data-type={span.type}
      role="option"
      aria-selected={sel}
      tabIndex={0}
      aria-label={`${k.label} ${span.name} ${fmtD(span.d)}`}
      onClick={() => onSelect(span.id)}
      onKeyDown={(e) => { if (e.key === 'Enter') onSelect(span.id); }}
      onMouseEnter={(e) => onHoverSpan(span, e)}
      onMouseLeave={() => onHoverSpan(null)}
    >
      <StructureCell span={span} tvd={tvd} expanded={expanded} hasChildren={hasChildren} rank={rank} agg={agg} onToggle={onToggle} />
      <div className="tvd-cr tvd-time-cell">
        <div
          className={`tvd-bar${span.grp ? ' grp' : ''}${span.err ? ' errbar errtick' : ''}${sel ? ' selpill' : ''}`}
          data-id={span.id}
          style={geom}
          title={span.name}
        >
          {rank != null && <span className="tvd-topn">{rank}</span>}
        </div>
      </div>
    </div>
  );
}

/** 结构列单元格（行与树宽测量探针共用；探针场景事件回调为空）。 */
function StructureCell({ span, tvd, expanded, hasChildren, rank, agg, onToggle }) {
  const k = TVD_KIND[span.type];
  const badgeTok = span.loopRep && span.loopTokens > 0
    ? `↑${fmtTok(span.loopTokens)}`
    : (span.tok ? `↑${fmtTok(span.tok[0])}${span.tok[1] ? ` ↓${fmtTok(span.tok[1])}` : ''}` : null);

  return (
    <div className="tvd-cl tvd-structure-cell" style={{ paddingLeft: span.depth * 15 }}>
      <span
        className={`tvd-twisty${hasChildren ? (expanded ? ' open' : '') : ' leaf'}`}
        data-tw={span.id}
        onClick={(e) => { if (hasChildren && onToggle) { e.stopPropagation(); onToggle(span.id); } }}
      >
        <span dangerouslySetInnerHTML={ic('chevron')} />
      </span>
      <span className="tvd-kbadge" title={k.en} style={{ '--kind': k.c, '--kind-ink': k.ink, '--kind-rgb': k.rgb }}>
        {k.label}
      </span>
      <span className={`tvd-name${span.id === tvd.rootId ? ' rootname' : ''}`} title={span.name}>{span.name}</span>
      {span.loopRep && <span className="tvd-subtag">循环 ×{span.loopCount}</span>}
      {span.err && <span style={{ color: 'var(--tvd-error)', fontWeight: 700, fontSize: 11, flex: 'none' }}>失败</span>}
      {rank != null && <span className="tvd-slowb" title="本 Trace 最慢 TOP-5">慢 {rank}</span>}
      {agg > 0 && <span className="tvd-slowb agg" title="子树包含最慢 TOP-5 节点，展开查看">含慢×{agg}</span>}
      <span className="tvd-mini">
        {badgeTok && <span className="tvd-tok">{badgeTok}</span>}
        {span.model && <span className="tvd-modeltag">{span.model}</span>}
        {span.cache != null && span.cache > 0 && <span className="tvd-cachetag">缓存 {fmtTok(span.cache)}</span>}
        <span className="du">{fmtD(span.d)}</span>
      </span>
    </div>
  );
}

/** hover 弹卡数据（规格 §4.7 六区块）。 */
export function hoverCardModel(span, tvd) {
  const total = tvd.totalMs || 1;
  const children = tvd.childrenOf.get(span.id) || [];
  const e2ePct = tvd.e2eFirstMs ? Math.round((span.d / tvd.e2eFirstMs) * 100) : null;
  return {
    kind: TVD_KIND[span.type],
    name: span.name,
    start: fmtD(span.s || 0),
    dur: fmtD(span.d),
    e2ePct: e2ePct != null ? `${e2ePct}%` : null,
    tokens: span.tok ? `${(span.tok[0] || 0) + (span.tok[1] || 0)}` : null,
    cache: span.cache,
    model: span.model,
    stream: span.stream,
    ttft: span.ttft,
    selfT: fmtD(selfDuration(span, children)),
    subT: fmtD(span.d),
  };
}
