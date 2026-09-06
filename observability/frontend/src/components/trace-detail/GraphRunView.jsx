import React, { useMemo, useRef, useState } from 'react';
import { TVD_KIND, fmtD, fmtTok } from './tvdTokens';
import {
  buildBusinessChain, spanForNodeId, FOLDED_KINDS, MAIN_PATH_KINDS, layoutDefinitionGraph,
  llmSatellitesOf, collectLayerEntries, GRAPH_NODE_W, GRAPH_NODE_H, GRAPH_END_GAP,
  endJoinPath, buildReplaySteps,
} from './tvdModel';

/**
 * GraphRunView — 运行视图（规格 §5 + 0906 整合方案 P0-6/P1）：
 *
 * - 有 graph.definition（Agent 快照）→ **定义拓扑**：全部定义节点（未执行 #fafafa）、
 *   未走边 unused 虚线、执行点亮回放；LLM/RAG/MCP 默认不进拓扑（P2-1 开关展开）；
 * - 无定义（历史数据）→ **降级 09-A 业务步骤链（收窄版）**：业务 kind span 按时序
 *   排列（含 LLM/RAG/MCP），HTTP/DB 折叠为父节点徽章，循环折叠 ×N；
 * - 两种形态共用节点组件/回放器/hover 弹卡；节点点击 → Inspector（单一详情入口）。
 */

const NODE_W = GRAPH_NODE_W;
const NODE_H = GRAPH_NODE_H;
const GAP_X = 44;
const ROW_STEP = 132;
const PER_ROW = 5;
const MARGIN_Y = 48;
const GRID_X0 = 104;
const END_CAPSULE_W = 64;

function layoutItems(items, rowStep = ROW_STEP) {
  return items.map((it, i) => ({
    ...it,
    idx: i,
    row: Math.floor(i / PER_ROW),
    x: GRID_X0 + (i % PER_ROW) * (NODE_W + GAP_X),
    y: MARGIN_Y + Math.floor(i / PER_ROW) * rowStep,
  }));
}

function withLlmBranches(items, pickSatellites) {
  return items.map((it) => ({
    ...it,
    llmBranches: it.span ? pickSatellites(it.span) : [],
  }));
}

function atomicSatellitesOf(span) {
  return (span?.children || []).filter((c) =>
    !FOLDED_KINDS.includes(c.type) && !MAIN_PATH_KINDS.includes(c.type));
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
  const { items, edges, runsLabel, endAnchor, cluster } = useMemo(() => {
    if (isDefinition) {
      const layerEntries = collectLayerEntries(tvd);
      const rawAgents = layerEntries.map((span) => ({
        defNode: { id: `__layer:${span.id}`, label: span.name },
        span,
        executed: true,
        isRouter: false,
        folded: [],
        loopCount: 1,
        isLayerEntry: true,
      }));
      const rawNodes = tvd.graphDef.nodes.map((dn) => {
        const span = spanForNodeId(tvd, dn.id);
        const executed = tvd.occ.includes(dn.id);
        return {
          defNode: dn,
          span: executed ? span : null,
          executed,
          isRouter: false,
          folded: [],
          loopCount: 1,
        };
      });
      const raw = [...rawAgents, ...rawNodes];
      const laid = layoutDefinitionGraph(tvd.graphDef, {
        layerEntries: rawAgents.map((a) => ({ id: a.defNode.id, label: a.defNode.label })),
        executedNodeIds: tvd.occ,
        graphLabel: tvd.graphDef.graphId || tvd.graphDef.name
          || (tvd.spans.find((sp) => sp.type === 'graph') || {}).name,
      });
      const byDefId = new Map(raw.map((it) => [it.defNode.id, it]));
      const pickSat = expandAtomic ? atomicSatellitesOf : () => [];
      const items = laid.nodes.map((ln, i) => {
        const base = byDefId.get(ln.id) || { defNode: { id: ln.id, label: ln.label }, span: null, executed: false, folded: [], loopCount: 1 };
        return {
          ...base,
          idx: i,
          x: ln.x,
          y: ln.y,
          row: ln.layer || 0,
          isRouter: ln.isRouter,
          layer: ln.layer,
          llmBranches: base.span ? pickSat(base.span) : [],
        };
      });
      const idToIdx = new Map(items.map((it, i) => [it.defNode.id, i]));
      const edges = laid.edges
        .map((e) => {
          const from = idToIdx.get(e.from);
          const to = idToIdx.get(e.to);
          if (from == null || to == null) return null;
          return {
            from,
            to,
            cond: e.cond,
            label: e.label,
            d: e.d,
            backedge: e.backedge,
            horizontal: e.horizontal,
            skip: e.skip,
          };
        })
        .filter(Boolean);
      const runSpans = tvd.spans.filter((sp) => sp.type === 'graph');
      return {
        items,
        edges,
        endAnchor: laid.end,
        cluster: laid.cluster,
        runsLabel: `${runSpans.map((r) => `Run ${r.id.slice(0, 8)} · ${r.outcome}`).join('  ')} · 图定义快照`,
      };
    }
    // 降级 09-A：主路径仅 agent/graph/node；LLM 竖向附属；不要再叠 L0/L1 前置
    const rawChain = withLlmBranches(buildBusinessChain(tvd), llmSatellitesOf);
    const hasSat = rawChain.some((it) => (it.llmBranches || []).length > 0);
    const items = layoutItems(rawChain, hasSat ? 220 : ROW_STEP);
    const edges = [];
    for (let i = 0; i + 1 < items.length; i += 1) edges.push({ from: i, to: i + 1, cond: null });
    const runSpans = tvd.spans.filter((sp) => sp.type === 'graph');
    return {
      items,
      edges,
      endAnchor: null,
      cluster: null,
      runsLabel: runSpans.length > 0
        ? `${runSpans.map((r) => `Run ${r.id.slice(0, 8)} · ${r.outcome}`).join('  ')} · 业务步骤链`
        : '业务步骤链',
    };
  }, [tvd, isDefinition, expandAtomic]);

  /* ── 回放序列：逐节点 + 进入该节点的边 + Agent↔LLM 往返 ── */
  const buildSteps = () => buildReplaySteps(items, edges, isDefinition ? tvd.occ : []);

  const applyLit = (step) => {
    document.querySelectorAll('#tvd-gsvg .runedge').forEach((x) => x.classList.remove('runedge'));
    document.querySelectorAll('#tvd-gsvg .pulse').forEach((x) => x.classList.remove('pulse'));
    if (!step) return;
    if (step.type === 'edge') {
      const el = document.querySelector(`#tvd-gsvg [data-edge="${step.idx}"]`);
      if (el) el.classList.add('runedge');
      return;
    }
    if (step.type === 'llm') {
      const el = document.querySelector(`#tvd-gsvg [data-llm="${step.idx}-${step.llmIdx}"]`);
      if (el) {
        el.classList.add('pulse');
        el.querySelectorAll('.g-edge').forEach((p) => p.classList.add('runedge'));
        setTimeout(() => el.classList.remove('pulse'), 700);
      }
      return;
    }
    const el = document.querySelector(`#tvd-gsvg [data-node="${step.idx}"]`);
    if (el) {
      el.classList.add('pulse');
      setTimeout(() => el.classList.remove('pulse'), 700);
    }
  };

  const playAll = () => {
    clearTimers();
    let t = 0;
    for (const step of buildSteps()) {
      playTimers.current.push(setTimeout(() => applyLit(step), t));
      t += 700;
    }
  };

  const playStep = () => {
    clearTimers();
    const steps = buildSteps();
    if (steps.length === 0) return;
    stepSeq.current = (stepSeq.current + 1) % steps.length;
    applyLit(steps[stepSeq.current]);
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
          className={`tvd-tgl${graphColorMode === 'status' ? ' on' : ' off'}`}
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
            className={`tvd-tgl${expandAtomic ? ' on' : ' off'}`}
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
          expandAtomic={expandAtomic}
          endAnchor={endAnchor}
          cluster={cluster}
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
  expandAtomic, endAnchor, cluster,
}) {
  const maxX = items.reduce((m, it) => Math.max(m, (it.x || 0) + NODE_W), GRID_X0 + NODE_W);
  const maxY = items.reduce((m, it) => {
    const extra = (it.llmBranches || []).length * 70;
    return Math.max(m, (it.y || 0) + NODE_H + extra);
  }, NODE_H);
  const endX = endAnchor ? endAnchor.x : maxX + GRAPH_END_GAP;
  const vbW = Math.max(maxX + 16 + END_CAPSULE_W + 24, endX + END_CAPSULE_W + 24);
  let minY = 0;
  if (cluster) minY = Math.min(minY, cluster.y);
  for (const e of edges) {
    if (!e.d) continue;
    for (const m of String(e.d).matchAll(/,(-?[\d.]+)/g)) {
      minY = Math.min(minY, Number(m[1]) - 8);
    }
  }
  const contentBottom = Math.max(MARGIN_Y * 2 + NODE_H + 60, maxY + 80, cluster ? cluster.y + cluster.h + 16 : 0);
  const vbH = contentBottom - minY;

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

  /** 条件边命中：from 的下一执行节点 === 条件目标之一。未走边画 unused 虚线。 */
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
          viewBox={`0 ${minY} ${vbW} ${vbH}`}
          role="img"
          aria-label="Graph 执行画布"
          data-testid="tvd-gsvg"
        >
          <defs>
            <marker id="tvdarr" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto">
              <path d="M0 0L10 5L0 10z" fill="#a8a4b3" />
            </marker>
            <marker id="tvdarr-run" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto">
              <path d="M0 0L10 5L0 10z" fill="#1c3d6e" />
            </marker>
          </defs>

          {/* TransferGraph 虚线框（定义节点，不含 L0/L1） */}
          {cluster && (
            <g data-testid="tvd-g-cluster" pointerEvents="none">
              <rect
                x={cluster.x}
                y={cluster.y}
                width={cluster.w}
                height={cluster.h}
                rx="10"
                fill="none"
                stroke="#b7b7b7"
                strokeDasharray="6 4"
              />
              <text className="g-elabel" x={cluster.x + 12} y={cluster.y + 16}>{cluster.label}</text>
            </g>
          )}

          {/* START 桩（点击回整次图运行概览，§5.1） */}
          {items.length > 0 && (() => {
            const first = items.reduce((a, b) => ((a.x ?? 0) <= (b.x ?? 0) ? a : b));
            const midY = first.y + NODE_H / 2;
            const startY = midY - 18;
            return (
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
                <rect x={16} y={startY} width="64" height="36" rx="18" fill="none" stroke="#d9d9d9" strokeDasharray="4 3" />
                <text className="g-elabel" textAnchor="middle" x={48} y={startY + 22}>START</text>
              </g>
            );
          })()}

          {/* 边（定义边/链边；未走边 unused 虚线；续跑 skip 抬高） */}
          {edges.map((e, i) => {
            const a = items[e.from];
            const b = items[e.to];
            if (!a || !b) return null;
            const condHit = e.cond ? edgeCondHit(e) : null;
            const unused = e.cond
              ? condHit === false
              : (a.executed === false || b.executed === false);
            // 回放只给这条 path 加 runedge，禁止另算一条方向不同的 d
            let d = e.d;
            if (!d) {
              if (a.row === b.row && b.x > a.x && Math.abs((a.y || 0) - (b.y || 0)) < 1) {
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
                const midX = Math.min(a.x, b.x) - 28;
                d = `M ${a.x},${y1} L ${midX},${y1} L ${midX},${y2} L ${b.x},${y2}`;
              }
            }
            const fromId = a.isLayerEntry
              ? (a.span?.name || a.defNode?.id)
              : (a.defNode ? a.defNode.id : (a.span?.nodeId || a.span?.name));
            const toId = b.isLayerEntry
              ? (b.span?.name || b.defNode?.id)
              : (b.defNode ? b.defNode.id : (b.span?.nodeId || b.span?.name));
            return (
              <g key={`edge-${i}`}>
                <path
                  data-edge={i}
                  data-from={fromId || undefined}
                  data-to={toId || undefined}
                  data-skip={e.skip || undefined}
                  data-backedge={e.backedge || undefined}
                  className={`g-edge${e.cond ? ' cond' : ''}${unused ? ' unused' : ''}${e.backedge ? ' back' : ''}${e.skip ? ' skip' : ''}`}
                  d={d}
                  markerEnd="url(#tvdarr)"
                />
              </g>
            );
          })}

          {/* START → 首层最左节点（水平对齐） */}
          {items.length > 0 && (() => {
            const first = items.reduce((a, b) => ((a.x ?? 0) <= (b.x ?? 0) ? a : b));
            const y = first.y + NODE_H / 2;
            return (
              <path
                className="g-edge"
                data-testid="tvd-g-start-arrow"
                d={`M 80,${y} L ${first.x - 6},${y}`}
                markerEnd="url(#tvdarr)"
              />
            );
          })()}

          {/* END 桩：画布最右侧一枚，终端节点汇入 */}
          {items.length > 0 && (() => {
            const hasForward = new Set(edges.filter((e) => !e.backedge).map((e) => e.from));
            const terminals = items.filter((it, idx) => !hasForward.has(idx));
            if (terminals.length === 0) return null;
            const capsuleX = endAnchor ? endAnchor.x : Math.max(...items.map((it) => (it.x || 0) + NODE_W)) + GRAPH_END_GAP;
            const endCy = endAnchor && endAnchor.cy != null
              ? endAnchor.cy
              : terminals.reduce((s, it) => s + it.y + NODE_H / 2, 0) / terminals.length;
            return (
              <g pointerEvents="none">
                {terminals.map((it, i) => {
                  const midY = it.y + NODE_H / 2;
                  return (
                    <path
                      key={`end-arr-${i}`}
                      className="g-edge"
                      data-testid="tvd-g-end-arrow"
                      d={endJoinPath(it.x + NODE_W, midY, capsuleX, endCy)}
                      markerEnd="url(#tvdarr)"
                    />
                  );
                })}
                <g data-testid="tvd-g-end">
                  <rect x={capsuleX} y={endCy - 18} width={END_CAPSULE_W} height="36" rx="18" fill="none" stroke="#d9d9d9" strokeDasharray="4 3" />
                  <text className="g-elabel" textAnchor="middle" x={capsuleX + END_CAPSULE_W / 2} y={endCy + 4}>END</text>
                </g>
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
            const hideMetricBadge = expandAtomic || ((it.llmBranches || []).length > 0);
            const showBadge = badgeLines.length > 0 && (!hideMetricBadge || unexecuted);
            const badgeH = 18 + 16 * Math.max(0, badgeLines.length - 1);
            const dimByLegend = legendDim && kindKey !== legendDim;
            const isRouter = kindKey === 'router';
            const cx = it.x + NODE_W / 2;
            const cy = it.y + NODE_H / 2;
            const displayName = it.isLayerEntry
              ? (it.span?.name || it.defNode?.label || it.defNode?.id)
              : (it.defNode ? it.defNode.id : it.span.name);
            const nodeIdAttr = it.isLayerEntry
              ? (it.span?.name || it.defNode?.id)
              : (it.defNode ? it.defNode.id : (sp.nodeId || undefined));
            return (
              <g
                key={sp ? sp.id : `def-${it.defNode ? it.defNode.id : it.idx}`}
                data-node={it.idx}
                className={`g-node gnodedata${selected ? ' selg' : ''}${dimByLegend ? ' legend-dim' : ''}`}
                data-kind={kindKey}
                data-nodeid={nodeIdAttr}
                data-unexecuted={unexecuted || undefined}
                data-router={isRouter || undefined}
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
                {isRouter ? (
                  <>
                    <text className="g-nlabel" textAnchor="middle" x={cx} y={it.y + 21} title={displayName}>
                      {fitText(displayName, NODE_W - 36, 12)}
                    </text>
                    <text className="g-nsub" textAnchor="middle" x={cx} y={it.y + 38} fill={k.c} title={k.label}>
                      {fitText(k.label, NODE_W - 36, 11)}
                    </text>
                  </>
                ) : (
                  <>
                    <text className="g-nlabel" x={it.x + 10} y={it.y + 21} title={displayName}>
                      {fitText(displayName, NODE_W - 20, 12)}
                    </text>
                    <text className="g-nsub" x={it.x + 10} y={it.y + 38} fill={k.c} title={k.label}>
                      {fitText(k.label, NODE_W - 20, 11)}
                    </text>
                  </>
                )}
                {showBadge && (
                  <rect data-testid="tvd-g-badge" x={it.x} y={it.y + NODE_H + 4} width={NODE_W} height={badgeH} rx="4" fill="#fff" stroke="var(--tvd-border)" style={{ pointerEvents: 'none' }} />
                )}
                {showBadge && badgeLines.map((line, li) => (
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

          {items.flatMap((it) => (it.llmBranches || []).map((llm, i) => {
            const LLM_W = 120;
            const LLM_H = 40;
            const lx = it.x + (NODE_W - LLM_W) / 2;
            const ly = it.y + NODE_H + 16 + i * (LLM_H + 28);
            const cx = it.x + NODE_W / 2;
            const k = TVD_KIND[llm.type] || TVD_KIND.llm;
            return (
              <g
                key={`llm-${llm.id}`}
                className="g-node gnodedata"
                data-kind={llm.type}
                data-llm-branch="true"
                data-llm={`${it.idx}-${i}`}
                role="button"
                tabIndex={0}
                aria-label={`${k.label} ${llm.name}`}
                onClick={() => onSelect(llm.id)}
                onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') onSelect(llm.id); }}
                onMouseEnter={(e) => onHoverSpan(llm, e)}
                onMouseLeave={() => onHoverSpan(null)}
              >
                <path className="g-edge" d={`M ${cx},${it.y + NODE_H} L ${cx},${ly}`} markerEnd="url(#tvdarr)" />
                <path className="g-edge" d={`M ${cx + 10},${ly} L ${cx + 10},${it.y + NODE_H}`} markerEnd="url(#tvdarr)" />
                <rect className="g-box" x={lx} y={ly} width={LLM_W} height={LLM_H} rx="8" stroke={k.c} style={{ fill: '#fff' }} />
                <text className="g-nlabel" x={lx + 8} y={ly + 18}>{fitText(llm.name, LLM_W - 16, 12)}</text>
                <text className="g-nsub" x={lx + 8} y={ly + 32} fill={k.c}>{fitText(k.label, LLM_W - 16, 11)}</text>
              </g>
            );
          }))}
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
