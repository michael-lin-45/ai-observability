import React, { useMemo, useRef, useState } from 'react';
import { TVD_KIND, fmtD, fmtTok } from './tvdTokens';

/**
 * GraphRunView — 运行视图（规格 §5）：gtools 冻结工具条 + SVG 执行画布。
 *
 * 真实数据为本次 Run 的 GRAPH_NODE 执行序列（无图定义层数据），画布按执行链渲染：
 * 节点 140×48 rx8 + 下缘徽章条（耗时·占比 / tokens），START/END 虚线胶囊；
 * 回放按执行次序渐次点亮（runedge + pulse），节点点击 select 对应 Span（§5.5 第 1 层）。
 * 图定义层（router 菱形/条件边/gseg）待后端补充数据后启用，见遗留问题清单。
 */

const NODE_W = 140;
const NODE_H = 48;
const GAP_X = 44;
const ROW_STEP = 132;
const PER_ROW = 5;
const MARGIN_Y = 48;
/** 节点网格起点：START 胶囊（x=16..80）与 END 胶囊（行尾 +16..+80）不与节点重叠（0905 反馈修复） */
const GRID_X0 = 104;
const END_CAPSULE_W = 64;

/** 从 TVD spans 收集执行链：GRAPH_RUN 下的 GRAPH_NODE 序列，按实际执行时序（起点偏移升序）排序（0905 修正回放顺序）。 */
export function collectExecChain(tvd) {
  const runs = [];
  for (const sp of tvd.spans) {
    if (sp.type !== 'graph') continue;
    const chain = [];
    const walk = (node) => {
      for (const c of node.children || []) {
        if (c.type === 'node') chain.push(c);
        walk(c);
      }
    };
    walk(sp);
    // DFS 序 ≠ 实际执行序（spanTree 装配顺序不保证时序）；按起点偏移稳定排序
    chain.forEach((n, i) => { n._ord = i; });
    chain.sort((a, b) => ((a.s ?? 0) - (b.s ?? 0)) || (a._ord - b._ord));
    runs.push({ runSpan: sp, chain });
  }
  return runs;
}

/** 布局：执行链 → 节点坐标 + 连续回环弧线；跨行折行走右侧回绕。 */
export function layoutChain(chain) {
  const nodes = chain.map((sp, i) => ({
    span: sp,
    idx: i,
    row: Math.floor(i / PER_ROW),
    col: i % PER_ROW,
    x: GRID_X0 + (i % PER_ROW) * (NODE_W + GAP_X),
    y: MARGIN_Y + Math.floor(i / PER_ROW) * ROW_STEP,
  }));
  const byIdx = nodes;
  const edges = [];
  for (let i = 0; i + 1 < byIdx.length; i += 1) {
    const a = byIdx[i];
    const b = byIdx[i + 1];
    edges.push({ from: a, to: b, loop: b.nodeSpanBack || false });
  }
  return { nodes, edges };
}

export default function GraphRunView({ tvd, selectedId, onSelect, graphColorMode, onGraphColorMode }) {
  const runs = useMemo(() => collectExecChain(tvd), [tvd]);
  const [saveMenuOpen, setSaveMenuOpen] = useState(false);
  const [legendDim, setLegendDim] = useState(null);
  const playTimers = useRef([]);
  const svgRef = useRef(null);

  const clearTimers = () => { playTimers.current.forEach(clearTimeout); playTimers.current = []; };
  React.useEffect(() => () => clearTimers(), []);

  const litEdge = useRef(null);
  const litNode = useRef(null);

  const applyLit = (edgeIdx, nodeIdx) => {
    document.querySelectorAll('#tvd-gsvg .runedge').forEach((x) => x.classList.remove('runedge'));
    document.querySelectorAll('#tvd-gsvg .pulse').forEach((x) => x.classList.remove('pulse'));
    if (edgeIdx != null) {
      const el = document.querySelector(`#tvd-gsvg [data-edge="${edgeIdx}"]`);
      if (el) el.classList.add('runedge');
      litEdge.current = edgeIdx;
    }
    if (nodeIdx != null) {
      const el = document.querySelector(`#tvd-gsvg [data-node="${nodeIdx}"]`);
      if (el) el.classList.add('pulse');
      litNode.current = nodeIdx;
      setTimeout(() => el && el.classList.remove('pulse'), 700);
    }
  };

  const playAll = () => {
    clearTimers();
    const maxSteps = runs.reduce((a, r) => Math.max(a, r.chain.length * 2), 0);
    let t = 0;
    for (let step = 0; step < maxSteps; step += 1) {
      const isNode = step % 2 === 1;
      const idx = Math.floor(step / 2);
      const runIdx = 0;
      const chain = runs[runIdx] ? runs[runIdx].chain : [];
      if (idx >= chain.length) break;
      playTimers.current.push(setTimeout(
        () => applyLit(isNode ? null : idx, isNode ? idx : null),
        t,
      ));
      t += 700;
    }
  };

  const playStep = () => {
    clearTimers();
    const chain = runs[0] ? runs[0].chain : [];
    const total = chain.length * 2;
    const next = (stepSeq.current + 1) % total;
    stepSeq.current = next;
    const isNode = next % 2 === 1;
    applyLit(isNode ? null : Math.floor(next / 2), isNode ? Math.floor(next / 2) : null);
  };
  const stepSeq = useRef(-1);

  /** 保存图片（规格 §5.9）：SVG 序列化 → canvas → PNG/JPEG。 */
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
      /* 导出失败静默（demo 同策略），控制台留痕 */
      console.warn('[TVD] graph export failed:', e);
    }
  };

  if (runs.length === 0) {
    return (
      <div className="tvd-gwrap" id="tvd-graphview" data-testid="tvd-graphview" style={{ display: 'flex' }}>
        <div className="tvd-gtools">运行视图</div>
        <div className="tvd-gbody">
          <div className="tvd-empty" data-testid="tvd-graph-empty">
            该 Trace 无 Graph Run（不含 agent.graph.* span），请在瀑布分析查看
          </div>
        </div>
      </div>
    );
  }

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
        {runs.map((r) => (
          <span key={r.runSpan.id}>
            Run {r.runSpan.id.slice(0, 8)} · {r.runSpan.outcome}
          </span>
        ))}
        <span id="tvd-glegend" aria-label="Graph 节点类型图例">
          {Object.entries(TVD_KIND)
            .filter(([key]) => runs.some((r) => r.chain.some((n) => n.type === key)))
            .map(([key, k]) => (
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
        {runs.map((run, i) => (
          <GraphCanvas
            key={run.runSpan.id}
            run={run}
            runIndex={i}
            tvd={tvd}
            total={tvd.totalMs}
            selectedId={selectedId}
            onSelect={onSelect}
            colorMode={graphColorMode}
            legendDim={legendDim}
            svgRef={i === 0 ? svgRef : null}
          />
        ))}
      </div>
    </div>
  );
}

function GraphCanvas({ run, runIndex, tvd, total, selectedId, onSelect, colorMode, legendDim, svgRef }) {
  const svgId = runIndex === 0 ? 'tvd-gsvg' : `tvd-gsvg-${runIndex}`;
  const testId = runIndex === 0 ? 'tvd-gsvg' : `tvd-gsvg-${runIndex}`;
  const markerId = runIndex === 0 ? 'tvdarr' : `tvdarr-${runIndex}`;
  const { nodes, edges } = useMemo(() => layoutChain(run.chain), [run]);
  const chainLen = run.chain.length;
  const rows = Math.max(1, Math.ceil(chainLen / PER_ROW));
  const lastNode = nodes[nodes.length - 1];
  const vbW = Math.max(
    GRID_X0 + PER_ROW * NODE_W + (PER_ROW - 1) * GAP_X,
    (lastNode ? lastNode.x + NODE_W + 16 + END_CAPSULE_W : 0) + 16,
  );
  const vbH = MARGIN_Y * 2 + (rows - 1) * ROW_STEP + NODE_H + 60;
  const byId = tvd.byId;

  const nodeFill = (sp) => {
    if (colorMode === 'status') {
      return sp.err ? '#fef2f2' : '#f0fdf4';
    }
    return '#ffffff';
  };
  const nodeStroke = (sp) => {
    if (colorMode === 'status' && sp.err) return 'var(--tvd-error)';
    return TVD_KIND[sp.type].c;
  };

  const selNodeId = selectedId
    ? nodes.find((n) => n.span.id === selectedId || (n.span.grp && byId.get(selectedId)?.grp === n.span.grp))?.idx
    : null;

  return (
    <div className="tvd-gsvgbox" id="tvd-gbox">
      <div className="tvd-gscroll">
        <svg
          id={svgId}
          ref={svgRef}
          viewBox={`0 0 ${vbW} ${vbH}`}
          role="img"
          aria-label="Graph 执行链画布"
          data-testid={testId}
        >
          <defs>
            <marker id={markerId} viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">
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

          {/* 执行链边 */}
          {edges.map((e, i) => {
            const { from, to } = e;
            const sameRow = from.row === to.row;
            let d;
            if (sameRow) {
              d = `M ${from.x + NODE_W},${from.y + NODE_H / 2} L ${to.x - 6},${to.y + NODE_H / 2}`;
            } else if (to.row > from.row) {
              const x1 = from.x + NODE_W / 2;
              const y1 = from.y + NODE_H;
              const x2 = to.x + NODE_W / 2;
              const y2 = to.y;
              d = `M ${x1},${y1} L ${x1},${(y1 + y2) / 2} L ${x2},${(y1 + y2) / 2} L ${x2},${y2 - 6}`;
            } else {
              // 回绕（跨行向回连）：走行间空隙
              const x1 = from.x + NODE_W / 2;
              const y1 = from.y + NODE_H / 2;
              const x2 = to.x + NODE_W / 2;
              const y2 = to.y + NODE_H / 2;
              d = `M ${x1},${y1} C ${x1},${y1 - 56} ${x2},${y2 - 56} ${x2},${y2}`;
            }
            return (
              <path
                key={i}
                data-edge={i}
                className="g-edge"
                d={d}
                markerEnd={`url(#${markerId})`}
              />
            );
          })}

          {/* START → 首节点 */}
          {nodes.length > 0 && (
            <path
              className="g-edge"
              d={`M 80,${MARGIN_Y + 28} L ${nodes[0].x - 6},${nodes[0].y + NODE_H / 2}`}
              markerEnd={`url(#${markerId})`}
            />
          )}

          {/* END 桩（幽灵元素，pointer-events:none） */}
          {nodes.length > 0 && (() => {
            const last = nodes[nodes.length - 1];
            return (
              <g pointerEvents="none">
                <rect x={last.x + NODE_W + 16} y={last.y + 6} width={END_CAPSULE_W} height="36" rx="18" fill="none" stroke="#d9d9d9" strokeDasharray="4 3" />
                <text className="g-elabel" textAnchor="middle" x={last.x + NODE_W + 16 + END_CAPSULE_W / 2} y={last.y + 28}>END</text>
              </g>
            );
          })()}

          {/* 节点 */}
          {nodes.map((n) => {
            const sp = n.span;
            const k = TVD_KIND[sp.type];
            const selected = selNodeId === n.idx;
            const tokTotal = sp.tok ? (sp.tok[0] || 0) + (sp.tok[1] || 0) : 0;
            const badgeLines = [
              `${fmtD(sp.d)} · ${total > 0 ? Math.round((sp.d / total) * 100) : 0}%${sp.loopCount > 1 ? ` · 循环×${sp.loopCount}` : ''}`,
            ];
            if (sp.loopRep && sp.loopTokens > 0) badgeLines.push(`${fmtTok(sp.loopTokens)} token`);
            else if (tokTotal > 0) badgeLines.push(`${fmtTok(tokTotal)} token`);
            else if (sp.err) badgeLines[0] = `${fmtD(sp.d)} · 失败`;
            const badgeH = 18 + 16 * (badgeLines.length - 1);
            const dimByLegend = legendDim && sp.type !== legendDim;
            return (
              <g
                key={sp.id}
                data-node={n.idx}
                className={`g-node gnodedata${selected ? ' selg' : ''}${dimByLegend ? ' legend-dim' : ''}`}
                data-kind={sp.type}
                data-nodeid={sp.nodeId}
                role="button"
                tabIndex={0}
                aria-label={`${k.label} ${sp.name}`}
                onClick={() => onSelect(sp.id)}
                onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') onSelect(sp.id); }}
              >
                <title>{`${k.label} ${sp.name} · ${fmtD(sp.d)}`}</title>
                <rect
                  className="g-box selanchor"
                  x={n.x}
                  y={n.y}
                  width={NODE_W}
                  height={NODE_H}
                  rx="8"
                  stroke={nodeStroke(sp)}
                  style={{ fill: nodeFill(sp) }}
                />
                <text className="g-nlabel" x={n.x + 10} y={n.y + 21} title={sp.name}>{fitText(sp.name, NODE_W - 20, 15)}</text>
                <text className="g-nsub" x={n.x + 10} y={n.y + 38} fill={k.c} title={`${k.label} · ${sp.nodeId || ''}`}>{fitText(`${k.label} · ${sp.nodeId || ''}`, NODE_W - 20, 13)}</text>
                <rect x={n.x} y={n.y + NODE_H + 4} width={NODE_W} height={badgeH} rx="4" fill="#fff" stroke="var(--tvd-border)" />
                {badgeLines.map((line, li) => (
                  <text
                    key={li}
                    className={`g-bdgtxt${sp.err ? ' bad' : ''}`}
                    x={n.x + 10}
                    y={n.y + NODE_H + 17 + 16 * li}
                  >
                    {line}
                  </text>
                ))}
                <rect x={n.x} y={n.y} width={NODE_W} height={NODE_H + 4 + badgeH} rx="8" fill="transparent" />
              </g>
            );
          })}
        </svg>
      </div>
    </div>
  );
}

/** SVG 文本像素级截断：CJK 字符宽 ≈ fontSize，拉丁/数字 ≈ 0.6×fontSize（JetBrains Mono 实测近似）。 */
function textWidthPx(text, fontSize) {
  let w = 0;
  for (const ch of String(text || '')) {
    w += /[⺀-鿿豈-﷿！-｠　-〿]/.test(ch) ? fontSize : fontSize * 0.6;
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
