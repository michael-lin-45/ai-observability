import React, { useMemo, useRef, useState } from 'react';
import { TVD_KIND, fmtD, fmtTok } from './tvdTokens';
import { buildBusinessChain, spanForNodeId, FOLDED_KINDS } from './tvdModel';

/**
 * GraphRunView — 运行视图（规格 §5 + 0906 整合方案 P0-6/P1）：
 *
 * - 有 graph.definition（Agent 快照）→ **定义拓扑**：全部定义节点（未执行 #fafafa）、
 *   条件边「已触发/未触发」、执行点亮回放；LLM/RAG/MCP 默认不进拓扑（P2-1 开关展开）；
 * - 无定义（历史数据）→ **降级 09-A 业务步骤链（收窄版）**：业务 kind span 按时序
 *   排列（含 LLM/RAG/MCP），HTTP/DB 折叠为父节点徽章，循环折叠 ×N；
 * - 两种形态共用节点组件/回放器/hover 弹卡；节点点击 → Inspector（单一详情入口）。
 */

const NODE_W = 140;
const NODE_H = 48;
const GAP_X = 44;
const ROW_STEP = 132;
const PER_ROW = 5;
const MARGIN_Y = 48;
const GRID_X0 = 104;
const END_CAPSULE_W = 64;

function layoutItems(items) {
  return items.map((it, i) => ({
    ...it,
    idx: i,
    row: Math.floor(i / PER_ROW),
    x: GRID_X0 + (i % PER_ROW) * (NODE_W + GAP_X),
    y: MARGIN_Y + Math.floor(i / PER_ROW) * ROW_STEP,
  }));
}

export default function GraphRunView({
  tvd,
  selectedId,
  onSelect,
  graphColorMode,
  onGraphColorMode,
  onHoverSpan,
}) {
  const isDefinition = !!tvd.graphDef;
  const [saveMenuOpen, setSaveMenuOpen] = useState(false);
  const [legendDim, setLegendDim] = useState(null);
  const [expandAtomic, setExpandAtomic] = useState(false); // P2-1，默认关
  const playTimers = useRef([]);
  const svgRef = useRef(null);
  const stepSeq = useRef(-1);

  const clearTimers = () => { playTimers.current.forEach(clearTimeout); playTimers.current = []; };
  React.useEffect(() => () => clearTimers(), []);

  /* ── 显示序列与边 ── */
  const { items, edges, runsLabel } = useMemo(() => {
    if (isDefinition) {
      // 定义拓扑：定义节点顺序布局；router = 含条件出边的节点
      const routerIds = new Set(
        tvd.graphDef.edges.filter((e) => e.cond).map((e) => e.from),
      );
      const raw = tvd.graphDef.nodes.map((dn) => {
        const span = spanForNodeId(tvd, dn.id);
        const executed = tvd.occ.includes(dn.id);
        return {
          defNode: dn,
          span: executed ? span : null,
          executed,
          isRouter: routerIds.has(dn.id),
          folded: [],
          loopCount: 1,
        };
      });
      if (expandAtomic) {
        // P2-1：把已执行节点内的 LLM/RAG/MCP 子调用插入其后（Langfuse Expanded 形态）
        const withAtomic = [];
        for (const it of raw) {
          withAtomic.push(it);
          if (it.span && it.executed) {
            for (const child of it.span.children || []) {
              if (!FOLDED_KINDS.includes(child.type)) {
                withAtomic.push({ span: child, executed: true, atomic: true, folded: [], loopCount: 1 });
              }
            }
          }
        }
        var displayItems = withAtomic;
      } else {
        displayItems = raw;
      }
      const items = layoutItems(displayItems);
      const edges = [];
      tvd.graphDef.edges.forEach((e) => {
        const fromIdx = displayItems.findIndex((it) => it.defNode && it.defNode.id === e.from);
        if (e.cond) {
          // 每个条件目标一条边（DEMO 形态：已触发/未触发各自独立标注）
          for (const [value, toId] of Object.entries(e.cond)) {
            const toIdx = displayItems.findIndex((it) => it.defNode && it.defNode.id === toId);
            if (toIdx >= 0) edges.push({ from: fromIdx, to: toIdx, cond: { [value]: toId }, label: value });
          }
        } else {
          const toIdx = displayItems.findIndex((it) => it.defNode && it.defNode.id === e.to);
          if (toIdx >= 0) edges.push({ from: fromIdx, to: toIdx, cond: null });
        }
      });
      const runSpans = tvd.spans.filter((sp) => sp.type === 'graph');
      return {
        items,
        edges,
        runsLabel: `${runSpans.map((r) => `Run ${r.id.slice(0, 8)} · ${r.outcome}`).join('  ')} · 图定义快照`,
      };
    }
    // 降级 09-A 业务步骤链（收窄版）：业务 span 按时序，跨 Run 合并一条链
    const items = layoutItems(buildBusinessChain(tvd));
    const edges = [];
    for (let i = 0; i + 1 < items.length; i += 1) edges.push({ from: i, to: i + 1, cond: null });
    const runSpans = tvd.spans.filter((sp) => sp.type === 'graph');
    return {
      items,
      edges,
      runsLabel: runSpans.length > 0
        ? `${runSpans.map((r) => `Run ${r.id.slice(0, 8)} · ${r.outcome}`).join('  ')} · 业务步骤链`
        : '业务步骤链',
    };
  }, [tvd, isDefinition, expandAtomic]);

  /* ── 回放序列：逐节点 + 进入该节点的边 ── */
  const buildSteps = () => {
    const steps = [];
    items.forEach((it, idx) => {
      if (it.executed === false) return;
      const inEdge = edges.findIndex((e) => e.to === idx);
      if (inEdge >= 0) steps.push({ type: 'edge', idx: inEdge });
      steps.push({ type: 'node', idx });
    });
    return steps;
  };

  const applyLit = (edgeIdx, nodeIdx) => {
    document.querySelectorAll('#tvd-gsvg .runedge').forEach((x) => x.classList.remove('runedge'));
    document.querySelectorAll('#tvd-gsvg .pulse').forEach((x) => x.classList.remove('pulse'));
    if (edgeIdx != null) {
      const el = document.querySelector(`#tvd-gsvg [data-edge="${edgeIdx}"]`);
      if (el) el.classList.add('runedge');
    }
    if (nodeIdx != null) {
      const el = document.querySelector(`#tvd-gsvg [data-node="${nodeIdx}"]`);
      if (el) {
        el.classList.add('pulse');
        setTimeout(() => el.classList.remove('pulse'), 700);
      }
    }
  };

  const playAll = () => {
    clearTimers();
    let t = 0;
    for (const step of buildSteps()) {
      const { type, idx } = step;
      playTimers.current.push(setTimeout(
        () => applyLit(type === 'edge' ? idx : null, type === 'node' ? idx : null),
        t,
      ));
      t += 700;
    }
  };

  const playStep = () => {
    clearTimers();
    const steps = buildSteps();
    if (steps.length === 0) return;
    stepSeq.current = (stepSeq.current + 1) % steps.length;
    const { type, idx } = steps[stepSeq.current];
    applyLit(type === 'edge' ? idx : null, type === 'node' ? idx : null);
  };

  /* ── 保存图片（规格 §5.9） ── */
  const saveImage = (fmt) => {
    setSaveMenuOpen(false);
    const svg = svgRef.current;
    if (!svg || typeof document === 'undefined') return;
    try {
      const clone = svg.cloneNode(true);
      clone.querySelectorAll('.runedge,.pulse').forEach((x) => x.classList.remove('runedge', 'pulse'));
      const xml = new XMLSerializer().serializeToString(clone);
      const blob = new Blob([xml], { type: 'image/svg+xml;charset=utf-8' });
      const url = URL.createObjectURL(blob);
      const img = new Image();
      img.onload = () => {
        const canvas = document.createElement('canvas');
        canvas.width = clone.viewBox.baseVal.width || 1240;
        canvas.height = clone.viewBox.baseVal.height || 440;
        const ctx = canvas.getContext('2d');
        if (ctx) {
          ctx.fillStyle = '#ffffff';
          ctx.fillRect(0, 0, canvas.width, canvas.height);
          ctx.drawImage(img, 0, 0);
          const link = document.createElement('a');
          link.download = `trace-${tvd.traceId}-graph.${fmt === 'jpeg' ? 'jpg' : 'png'}`;
          link.href = canvas.toDataURL(`image/${fmt}`);
          link.click();
        }
        URL.revokeObjectURL(url);
      };
      img.src = url;
    } catch (e) {
      console.warn('[TVD] graph export failed:', e);
    }
  };

  if (items.length === 0) {
    return (
      <div className="tvd-gwrap" id="tvd-graphview" data-testid="tvd-graphview" style={{ display: 'flex' }}>
        <div className="tvd-gtools">运行视图</div>
        <div className="tvd-gbody">
          <div className="tvd-empty" data-testid="tvd-graph-empty">
            该 Trace 无业务执行步骤（仅系统调用），请在瀑布分析查看
          </div>
        </div>
      </div>
    );
  }

  const kindsInCanvas = [...new Set(items.map((it) => nodeKind(it)))];
  const selIdx = selectedId ? items.findIndex((it) => it.span && it.span.id === selectedId) : -1;

  return (
    <div className="tvd-gwrap" id="tvd-graphview" data-testid="tvd-graphview" style={{ display: 'flex' }}>
      <div className="tvd-gtools">
        <button className="tvd-tgl primary" id="tvd-replay" type="button" onClick={playAll} data-testid="tvd-replay">
          <span dangerouslySetInnerHTML={{ __html: '<svg class="tvd-ic" viewBox="0 0 16 16" aria-hidden="true"><path d="M4.5 2.5l9 5.5-9 5.5z"/></svg>' }} />
          执行路径回放
        </button>
        <button className="tvd-tgl" id="tvd-gstep" type="button" title="按执行顺序逐个高亮节点/边" onClick={playStep} data-testid="tvd-gstep">
          单步回放
        </button>
        <button
          className="tvd-tgl"
          id="tvd-gcolor"
          type="button"
          title="切换节点填充色依据"
          aria-pressed={graphColorMode === 'status'}
          onClick={() => onGraphColorMode(graphColorMode === 'status' ? 'kind' : 'status')}
          data-testid="tvd-gcolor"
        >
          按状态着色
        </button>
        {isDefinition && (
          <button
            className="tvd-tgl"
            id="tvd-gexpand"
            type="button"
            title="把已执行节点内的 LLM/RAG/MCP 子调用画进图（P2-1，默认关）"
            aria-pressed={expandAtomic}
            onClick={() => setExpandAtomic((v) => !v)}
            data-testid="tvd-gexpand"
          >
            展开原子步骤
          </button>
        )}
        <div className="tvd-menu-wrap" id="tvd-save-wrap">
          <button
            className="tvd-tgl"
            id="tvd-gsave"
            type="button"
            aria-haspopup="dialog"
            aria-expanded={saveMenuOpen}
            onClick={() => setSaveMenuOpen((v) => !v)}
            data-testid="tvd-gsave"
          >
            保存图片
          </button>
          <div className="tvd-menu tvd-save-menu" id="tvd-save-menu" role="dialog" aria-label="导出格式" hidden={!saveMenuOpen}>
            <div className="tvd-menu-section">
              <div className="tvd-menu-title"><span>导出格式</span></div>
              <button className="tvd-menu-action" type="button" data-save-fmt="png" onClick={() => saveImage('png')}>PNG（无损 · 推荐）</button>
              <button className="tvd-menu-action" type="button" data-save-fmt="jpeg" onClick={() => saveImage('jpeg')}>JPEG（体积小）</button>
            </div>
          </div>
        </div>
        <span>{runsLabel}</span>
        <span id="tvd-glegend" aria-label="Graph 节点类型图例">
          {presentKinds(kindsInCanvas).map(([key, k]) => (
            <button
              key={key}
              type="button"
              className={`tvd-chipT${legendDim && legendDim !== key ? ' off' : ''}`}
              data-kind={key}
              style={{ color: k.c, borderColor: `${k.c}55` }}
              onClick={() => setLegendDim((cur) => (cur === key ? null : key))}
            >
              {k.label}
            </button>
          ))}
        </span>
      </div>
      <div className="tvd-gbody">
        <GraphCanvas
          items={items}
          edges={edges}
          tvd={tvd}
          total={tvd.totalMs}
          selectedId={selectedId}
          selIdx={selIdx}
          onSelect={onSelect}
          onHoverSpan={onHoverSpan}
          colorMode={graphColorMode}
          legendDim={legendDim}
          isDefinition={isDefinition}
          svgRef={svgRef}
        />
      </div>
    </div>
  );
}

/** 节点显示 kind：条件出边节点 → router（金色菱形）；其余用 span kind / 定义缺省 node。 */
function nodeKind(item) {
  if (item.isRouter) return 'router';
  if (item.atomic) return item.span.type;
  if (item.defNode) return item.span ? item.span.type : 'node';
  return item.span.type;
}

const KIND_CHIP_ORDER = ['graph', 'node', 'router', 'agent', 'llm', 'embedding', 'retrieval', 'mcp', 'tool', 'skill', 'guardrail', 'http', 'db', 'other'];

function presentKinds(kinds) {
  return KIND_CHIP_ORDER
    .filter((k) => kinds.includes(k))
    .map((k) => [k, k === 'router'
      ? { label: '路由', c: '#b8860b' }
      : (TVD_KIND[k] || { label: k, c: '#8c8c8c' })]);
}

function GraphCanvas({
  items, edges, tvd, total, selectedId, selIdx, onSelect, onHoverSpan, colorMode, legendDim, svgRef,
}) {
  const rows = Math.max(1, ...items.map((it) => it.row + 1));
  const last = items[items.length - 1];
  const vbW = Math.max(
    GRID_X0 + PER_ROW * NODE_W + (PER_ROW - 1) * GAP_X,
    (last ? last.x + NODE_W + 16 + END_CAPSULE_W : 0) + 16,
  );
  const vbH = MARGIN_Y * 2 + (rows - 1) * ROW_STEP + NODE_H + 60;

  const nodeFill = (it) => {
    if (it.executed === false) return '#fafafa'; // 规格 §5.4 未执行态
    if (colorMode === 'status') return it.span && it.span.err ? '#fef2f2' : '#f0fdf4';
    return '#ffffff';
  };
  const nodeStroke = (it) => {
    if (it.executed === false) return '#b7b7b7';
    if (colorMode === 'status' && it.span && it.span.err) return 'var(--tvd-error)';
    return kindColor(it);
  };

  // U2 防重叠：同一 from 节点的多条条件边标签按 18px 步进垂直错位
  const condLabelRow = {};
  edges.forEach((e) => {
    if (e.cond) {
      const key = `${e.from}`;
      condLabelRow[key] = (condLabelRow[key] || 0) + 1;
      e.labelRow = condLabelRow[key] - 1;
    }
  });

  /** 条件边命中：from 的下一执行节点 === 条件目标之一 → 已触发。 */
  const edgeCondHit = (e) => {
    const fromIt = items[e.from];
    if (!e.cond || !fromIt) return false;
    const fromId = fromIt.defNode ? fromIt.defNode.id : fromIt.span?.nodeId;
    const fromOcc = tvd.occ.indexOf(fromId);
    if (fromOcc < 0 || fromOcc + 1 >= tvd.occ.length) return false;
    return Object.values(e.cond).includes(tvd.occ[fromOcc + 1]);
  };

  return (
    <div className="tvd-gsvgbox" id="tvd-gbox">
      <div className="tvd-gscroll">
        <svg
          id="tvd-gsvg"
          ref={svgRef}
          viewBox={`0 0 ${vbW} ${vbH}`}
          role="img"
          aria-label="Graph 执行画布"
          data-testid="tvd-gsvg"
        >
          <defs>
            <marker id="tvdarr" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">
              <path d="M0 0L10 5L0 10z" fill="#a8a4b3" />
            </marker>
          </defs>

          {/* START 桩（点击回整次图运行概览，§5.1） */}
          <g
            className="g-gost gnodedata"
            data-k="__start__"
            role="button"
            tabIndex={0}
            aria-label="回到整次图运行概览"
            onClick={() => onSelect(tvd.rootId)}
            onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') onSelect(tvd.rootId); }}
          >
            <title>点击回到整次图运行概览</title>
            <rect x={16} y={MARGIN_Y + 10} width="64" height="36" rx="18" fill="none" stroke="#d9d9d9" strokeDasharray="4 3" />
            <text className="g-elabel" textAnchor="middle" x={48} y={MARGIN_Y + 32}>START</text>
          </g>

          {/* 边（定义边/链边；条件边虚线 + 已触发/未触发） */}
          {edges.map((e, i) => {
            const a = items[e.from];
            const b = items[e.to];
            if (!a || !b) return null;
            const condHit = e.cond ? edgeCondHit(e) : null;
            let d;
            if (a.row === b.row && b.x > a.x && b.x - a.x <= NODE_W + GAP_X + 2) {
              d = `M ${a.x + NODE_W},${a.y + NODE_H / 2} L ${b.x - 6},${b.y + NODE_H / 2}`;
            } else if (b.y > a.y) {
              const x1 = a.x + NODE_W / 2;
              const y1 = a.y + NODE_H;
              const x2 = b.x + NODE_W / 2;
              const y2 = b.y;
              d = `M ${x1},${y1} L ${x1},${(y1 + y2) / 2} L ${x2},${(y1 + y2) / 2} L ${x2},${y2 - 6}`;
            } else {
              const x1 = a.x + NODE_W / 2;
              const y1 = a.y + NODE_H / 2;
              const x2 = b.x + NODE_W / 2;
              const y2 = b.y + NODE_H / 2;
              d = `M ${x1},${y1} C ${x1},${y1 - 56} ${x2},${y2 - 56} ${x2},${y2}`;
            }
            return (
              <g key={`edge-${i}`}>
                <path
                  data-edge={i}
                  className={`g-edge${e.cond ? ' cond' : ''}${condHit === false ? ' unused' : ''}`}
                  d={d}
                  markerEnd="url(#tvdarr)"
                />
                {e.cond && (
                  <text className={`g-elabel${condHit ? ' hit' : ''}`} textAnchor="middle" x={b.x + NODE_W / 2} y={b.y - 20}>
                    <tspan x={b.x + NODE_W / 2} dy="0">{e.label}</tspan>
                    <tspan x={b.x + NODE_W / 2} dy="15">{condHit ? '已触发' : '未触发'}</tspan>
                  </text>
                )}
              </g>
            );
          })}

          {/* START → 首节点 */}
          {items.length > 0 && (
            <path
              className="g-edge"
              d={`M 80,${MARGIN_Y + 28} L ${items[0].x - 6},${items[0].y + NODE_H / 2}`}
              markerEnd="url(#tvdarr)"
            />
          )}

          {/* END 桩（幽灵元素，跟随末节点行） */}
          {items.length > 0 && (() => {
            const lastIt = items[items.length - 1];
            return (
              <g pointerEvents="none">
                <rect x={lastIt.x + NODE_W + 16} y={lastIt.y + 6} width={END_CAPSULE_W} height="36" rx="18" fill="none" stroke="#d9d9d9" strokeDasharray="4 3" />
                <text className="g-elabel" textAnchor="middle" x={lastIt.x + NODE_W + 16 + END_CAPSULE_W / 2} y={lastIt.y + 28}>END</text>
              </g>
            );
          })()}

          {/* 节点 */}
          {items.map((it) => {
            const kindKey = nodeKind(it);
            const k = kindKey === 'router'
              ? { label: '路由', en: 'ROUTER', c: '#b8860b', ink: '#8a6508', rgb: '184,134,11' }
              : (TVD_KIND[kindKey] || TVD_KIND.other);
            const sp = it.span;
            const selected = selIdx === it.idx;
            const unexecuted = it.executed === false;
            const tokTotal = sp && sp.tok ? (sp.tok[0] || 0) + (sp.tok[1] || 0) : 0;
            const badgeLines = [];
            if (unexecuted) {
              badgeLines.push('未执行');
            } else {
              badgeLines.push(`${fmtD(it.span.d)} · ${total > 0 ? Math.round((it.span.d / total) * 100) : 0}%${it.loopCount > 1 ? ` · 循环×${it.loopCount}` : ''}`);
              if (tokTotal > 0) badgeLines.push(`${fmtTok(tokTotal)} token`);
              else if (it.span.err) badgeLines[0] = `${fmtD(it.span.d)} · 失败`;
              for (const f of it.folded || []) {
                badgeLines.push(`${(TVD_KIND[f.kind] || {}).label || f.kind} ×${f.count} · ${fmtD(f.ms)}`);
              }
            }
            const badgeH = 18 + 16 * Math.max(0, badgeLines.length - 1);
            const dimByLegend = legendDim && kindKey !== legendDim;
            const isRouter = kindKey === 'router';
            const cx = it.x + NODE_W / 2;
            const cy = it.y + NODE_H / 2;
            const displayName = it.defNode ? it.defNode.id : it.span.name;
            const subName = it.defNode ? it.defNode.label : (it.span.nodeId || it.span.name);
            return (
              <g
                key={sp ? sp.id : `def-${it.defNode ? it.defNode.id : it.idx}`}
                data-node={it.idx}
                className={`g-node gnodedata${selected ? ' selg' : ''}${dimByLegend ? ' legend-dim' : ''}`}
                data-kind={kindKey}
                data-nodeid={it.defNode ? it.defNode.id : (sp.nodeId || undefined)}
                data-unexecuted={unexecuted || undefined}
                role={unexecuted ? undefined : 'button'}
                tabIndex={unexecuted ? -1 : 0}
                aria-label={`${k.label} ${displayName}`}
                onClick={unexecuted ? undefined : () => onSelect(it.span.id)}
                onKeyDown={(e) => { if ((e.key === 'Enter' || e.key === ' ') && !unexecuted) onSelect(it.span.id); }}
                onMouseEnter={(e) => { if (sp) onHoverSpan(sp, e); }}
                onMouseLeave={() => onHoverSpan(null)}
                style={{ cursor: unexecuted ? 'default' : 'pointer' }}
              >
                <title>{unexecuted ? '该节点在本次运行中未执行' : `${k.label} ${displayName} · ${fmtD(it.span.d)}`}</title>
                {isRouter ? (
                  <path
                    className="g-box"
                    d={`M ${cx},${it.y} L ${cx + NODE_W / 2},${cy} L ${cx},${it.y + NODE_H} L ${cx - NODE_W / 2},${cy} Z`}
                    stroke={nodeStroke(it)}
                    style={{ fill: unexecuted ? '#fafafa' : (colorMode === 'status' ? nodeFill(it) : '#fdf6e3') }}
                  />
                ) : (
                  <rect
                    className="g-box"
                    x={it.x}
                    y={it.y}
                    width={NODE_W}
                    height={NODE_H}
                    rx="8"
                    stroke={nodeStroke(it)}
                    style={{ fill: nodeFill(it) }}
                  />
                )}
                <text className="g-nlabel" x={it.x + 10} y={it.y + 21} title={displayName}>
                  {fitText(displayName, NODE_W - 20, 15)}
                </text>
                <text className="g-nsub" x={it.x + 10} y={it.y + 38} fill={k.c} title={`${k.label} · ${subName}`}>
                  {fitText(`${k.label} · ${subName}`, NODE_W - 20, 13)}
                </text>
                {badgeLines.length > 0 && (
                  <rect x={it.x} y={it.y + NODE_H + 4} width={NODE_W} height={badgeH} rx="4" fill="#fff" stroke="var(--tvd-border)" style={{ pointerEvents: 'none' }} />
                )}
                {badgeLines.map((line, li) => (
                  <text
                    key={li}
                    className={`g-bdgtxt${sp && sp.err ? ' bad' : ''}`}
                    x={it.x + 10}
                    y={it.y + NODE_H + 17 + 16 * li}
                    style={{ pointerEvents: 'none' }}
                  >
                    {line}
                  </text>
                ))}
              </g>
            );
          })}
        </svg>
      </div>
    </div>
  );
}

function kindColor(it) {
  const key = nodeKind(it);
  if (key === 'router') return '#b8860b';
  return (TVD_KIND[key] || TVD_KIND.other).c;
}

/** SVG 文本像素级截断：CJK ≈ fontSize，拉丁 ≈ 0.6×fontSize（JetBrains Mono 实测近似）。 */
function textWidthPx(text, fontSize) {
  let w = 0;
  for (const ch of String(text || '')) {
    w += /[\u2E80-\u9FFF\uF900-\uFDFF\uFF01-\uFF60\u3000-\u303F]/.test(ch) ? fontSize : fontSize * 0.6;
  }
  return w;
}

function fitText(text, maxPx, fontSize) {
  const str = String(text || '');
  if (textWidthPx(str, fontSize) <= maxPx) return str;
  let out = str;
  while (out.length > 1 && textWidthPx(`${out}…`, fontSize) > maxPx) {
    out = out.slice(0, -1);
  }
  return `${out}…`;
}
