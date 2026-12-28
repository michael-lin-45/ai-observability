import React, { useLayoutEffect, useMemo, useRef, useState } from 'react';
import { wrapObservedPath } from './observedLayout';
import { CALL_WIDTH, packCalls, projectCalls } from './collectedLayout';
import { TVD_KIND, tvdKindMeta, fmtD, fmtSpanDuration, ic } from './tvdTokens';
import { snapshotGraphSvg } from './graphImageExport';
import {
  fitGraphClusters, graphPathPoints, terminalRail, routeAroundGraphBoxes, separateInteriorRail, separateGraphReturnRails, separateOpposingGraphPorts,
  separateReversedGraphPorts,
} from './graphPathLayout';
import { useI18n } from '../../i18n/I18nProvider';
import { difySourceStatus } from '../../utils/difyPresentation';
import { getExecutionStatusMeta } from '../../utils/observabilityView';
import { phrase } from '../../i18n/phrases';
import {
  buildBusinessChain, spanForNodeId, layoutDefinitionGraph,
  layoutCompositeRunPath, isCompositeRunPath, layoutCollectedForest, collectedSpanRecord,
  llmSatellitesOf, unplacedAiCalls, collectLayerEntries, GRAPH_NODE_W, GRAPH_NODE_H, GRAPH_END_GAP,
  satelliteBoxForAttach, pickSatelliteAttach, satelliteStackH, atomicExtraBelow,
  partitionSerialStub, serialStubGroup, serialStubPad, stubGroupRoundTrip, stubSerialPath,
  atomicSatelliteRects, orderAtomicSatellites, atomicSatellitesOf,
  endJoinPathAvoiding, buildReplaySteps, displayDuration, graphOverviewSpan, isLayerEntrySpan,
  GRAPH_GRID_X0, adjacentVisitHit, matchedBusinessRuns, compactBoundaryNodesInDef,
  nestedGraphRunsSummary, graphRunBreadcrumbs,
} from './tvdModel';
import { foldUnexecutedBranchClusters } from './graphSmartLayout';

/**
 * GraphRunView — 运行视图（规格 `5 + 0906 整合方案 P0-6/P1）：
 *
 * - 单意图、单 GRAPH_RUN 且有 graph.definition → **定义拓扑**（未执行灰节点、条件边）；
 * - 多 GRAPH_RUN / ORCHESTRATION → **复合运行路径**：层入口 + 编排 + 每张已执行图一列虚线框；
 * - 无定义时展示已采集调用，跨 HTTP 祖先虚线与原始父边分开，不提供业务回放。
 * - 三种形态共用节点组件/回放器/hover 弹卡；节点点击 → Inspector（单一详情入口）。
 */

const NODE_W = GRAPH_NODE_W;
const NODE_H = GRAPH_NODE_H;
const GAP_X = 40;
const ROW_STEP = 108;
const PER_ROW = 5;
const MARGIN_Y = 36;
const GRID_X0 = GRAPH_GRID_X0;
const END_CAPSULE_W = 56;
export const GRAPH_ZOOM_DEFAULT = 1;
const GRAPH_ZOOM_MIN = 0.6;
const GRAPH_ZOOM_MAX = 1.6;
const GRAPH_ZOOM_STEP = 0.10;
const GRAPH_ZOOM_FIT_MAX = 1;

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

function clampFitZoom(z) {
  const snapped = Math.round(Number(z) * 20) / 20;
  return Math.min(GRAPH_ZOOM_FIT_MAX, Math.max(GRAPH_ZOOM_MIN, snapped));
}

function canvasBox(item) {
  return { ...item, w: NODE_W, h: NODE_H };
}

function edgePath(a, b) {
  const ay = a.y + NODE_H / 2;
  const by = b.y + NODE_H / 2;
  if (a.row === b.row && b.x > a.x && Math.abs(a.y - b.y) < 1) {
    return `M ${a.x + NODE_W},${ay} L ${b.x - 6},${by}`;
  }
  if (b.y > a.y) {
    const ax = a.x + NODE_W / 2;
    const bx = b.x + NODE_W / 2;
    const start = a.y + NODE_H;
    const midY = (start + b.y) / 2;
    return `M ${ax},${start} L ${ax},${midY} L ${bx},${midY} L ${bx},${b.y - 6}`;
  }
  const midX = Math.min(a.x, b.x) - 28;
  return `M ${a.x},${ay} L ${midX},${ay} L ${midX},${by} L ${b.x},${by}`;
}

function layoutCanvasPaths(items, edges, endAnchor, collected) {
  const nodes = items.map(item => collected ? { ...canvasBox(item), w: CALL_WIDTH } : canvasBox(item));
  const satellites = nodes.flatMap((node, owner) =>
    atomicSatelliteRects(node, node.llmBranches || [], nodes, edges).map(box => ({ ...box, owner })));
  const obstacles = [...nodes, ...satellites];
  const initialRoutes = edges.map((edge, i) => {
    const from = nodes[edge.from];
    const to = nodes[edge.to];
    const path = edge.d || edgePath(from, to);
    return { ...edge, d: collected ? path : routeAroundGraphBoxes(path, from, to, obstacles, i) };
  });
  if (collected) return { obstacles, routedEdges: initialRoutes, end: null };
  if (endAnchor?.wrapped) return { obstacles, routedEdges: initialRoutes, end: endAnchor };
  const routedEdges = separateOpposingGraphPorts(initialRoutes, nodes, obstacles);

  const outgoing = new Set(edges.filter((edge) => !edge.backedge).map((edge) => edge.from));
  const terminals = nodes.filter((_, i) => !outgoing.has(i));
  if (!terminals.length) {
    const returns = separateGraphReturnRails(routedEdges, [], obstacles);
    return { obstacles, routedEdges: separateReversedGraphPorts(returns, nodes, obstacles), end: null };
  }

  const right = Math.max(...obstacles.map((box) => box.x + box.w));
  const x = Math.max(endAnchor?.x || 0, right + GRAPH_END_GAP);
  const cy = endAnchor?.cy ?? terminals.reduce((sum, node) => sum + node.y + NODE_H / 2, 0) / terminals.length;
  const capsule = { x, y: cy - 18, w: END_CAPSULE_W, h: 36 };
  const endRoutes = terminals.map((node, i) => {
    const { serial } = partitionSerialStub(node.llmBranches || []);
    const stub = serialStubGroup(node, serial.length)?.group;
    const path = endJoinPathAvoiding(node, stub, x, cy);
    return terminalRail(path, node, capsule, obstacles, i);
  });
  const paths = endRoutes.map((route, i) => {
    const node = terminals[i];
    const unrelatedPaths = routedEdges
      .filter((edge) => nodes[edge.from] !== node && nodes[edge.to] !== node)
      .map((edge) => edge.d);
    const peerPaths = endRoutes.filter((_, j) => j !== i);
    return separateInteriorRail(route, unrelatedPaths, obstacles, peerPaths);
  });
  const joins = paths.map((d, i) => ({ from: terminals[i].idx, d }));
  const returns = separateGraphReturnRails(routedEdges, joins, obstacles);
  return { obstacles, routedEdges: separateReversedGraphPorts(returns, nodes, obstacles, joins), end: { x, cy, paths, joins } };
}

function computeGraphViewBox({ obstacles, routedEdges, end }, clusters) {
  let minX = 0;
  let minY = 0;
  let maxX = GRID_X0 + NODE_W;
  let maxY = NODE_H;
  const occupied = [...obstacles, ...clusters];
  if (end) occupied.push({ x: end.x, y: end.cy - 18, w: END_CAPSULE_W, h: 36 });
  for (const box of occupied) {
    minX = Math.min(minX, box.x - 10);
    minY = Math.min(minY, box.y - 16);
    maxX = Math.max(maxX, box.x + box.w);
    maxY = Math.max(maxY, box.y + box.h);
  }
  for (const path of [...routedEdges.map((edge) => edge.d), ...(end?.paths || [])]) {
    for (const [x, y] of graphPathPoints(path)) {
      minX = Math.min(minX, x - 8);
      minY = Math.min(minY, y - 8);
      maxX = Math.max(maxX, x);
      maxY = Math.max(maxY, y);
    }
  }
  const contentBottom = Math.max(MARGIN_Y * 2 + NODE_H + 60, maxY + 24);
  return { vbW: maxX + 24 - minX, vbH: contentBottom - minY, minX, minY };
}

function filterDefinitionToExecuted(def, executedIds) {
  if (!def || !Array.isArray(def.nodes) || !executedIds || executedIds.size === 0) {
    return def;
  }
  const origNodeIds = new Set(def.nodes.map((n) => n.id));
  const origCondCount = new Map();
  for (const edge of def.edges || []) {
    if (edge.cond && typeof edge.cond === 'object') {
      const count = Object.values(edge.cond).filter((t) => origNodeIds.has(t)).length;
      origCondCount.set(edge.from, (origCondCount.get(edge.from) || 0) + count);
    }
  }
  const nodes = def.nodes
    .filter((n) => executedIds.has(n.id))
    .map((n) => ((origCondCount.get(n.id) || 0) >= 3 ? { ...n, preserveRouter: true } : n));
  if (nodes.length === 0 || nodes.length === def.nodes.length) {
    return def;
  }
  const keptIds = new Set(nodes.map((n) => n.id));
  const edges = [];
  for (const edge of def.edges || []) {
    if (edge.from === '__START__') {
      if (edge.to && keptIds.has(edge.to)) edges.push(edge);
      continue;
    }
    if (!keptIds.has(edge.from)) continue;
    if (edge.cond && typeof edge.cond === 'object') {
      const keptCond = Object.entries(edge.cond).filter(
        ([, target]) => keptIds.has(target) || target === '__END__',
      );
      if (keptCond.length > 0) {
        edges.push({ ...edge, cond: Object.fromEntries(keptCond) });
      }
    } else if (edge.to && (keptIds.has(edge.to) || edge.to === '__END__')) {
      edges.push(edge);
    }
  }
  return { ...def, nodes, edges };
}

/**
 * Props（zoom/expandAtomic/executedOnly/userZoomed 由 TraceDetailDrawer 持有，切 TAB 不丢；11-开发设计 `13）：
 * - expandAtomic：P2-1 展开原子步骤（默认开）
 * - executedOnly / onToggleExecutedOnly：仅看已执行节点（默认关）
 * - zoom / userZoomed / onZoomChange(next, isUser)：画布缩放；isUser=true 标记手动缩放（fit 不再覆盖）
 */
const CALL_MODES = [
  ['business', '隐藏 HTTP', '隐藏系统转发和 HTTP 调用'],
  ['compact', '关键 HTTP', '保留入口和中间 HTTP，折叠末端 HTTP'],
  ['full', '全部调用', '显示所有已采集调用和原始父子关系'],
];

export default function GraphRunView({ tvd, callMode, onCallModeChange, ...props }) {
  useI18n();
  const [localMode, setLocalMode] = useState('business');
  React.useLayoutEffect(() => setLocalMode('business'), [tvd.traceId]);
  const canSwitch = tvd.runCanvas === 'collected' && tvd.collectedSpans?.length > 0;
  const mode = canSwitch ? callMode ?? localMode : 'business';
  const canvas = useMemo(() => mode === 'business' || tvd.runCanvas === 'collected'
    ? tvd : { ...tvd, runCanvas: 'collected' }, [tvd, mode]);
  const modes = canSwitch && (
    <div className="tvd-call-modes" role="group" aria-label={phrase('运行视图模式')}>
      {CALL_MODES.map(([key, label, tip]) => (
        <button type="button" key={key} data-testid={`tvd-mode-${key}`} title={phrase(tip)}
          aria-pressed={mode === key} onClick={() => (onCallModeChange ?? setLocalMode)(key)}>
          {phrase(label)}
        </button>
      ))}
    </div>
  );
  return <RunModeCanvas key={mode} {...props} tvd={canvas} mode={mode} modes={modes}
    missingSource={tvd.runCanvas === 'collected'} />;
}

function RunModeCanvas({
  tvd, mode, modes, missingSource,
  selectedId,
  onSelect,
  onDrillIntoRun,
  onNavigateRun,
  viewportApiRef,
  pendingRestore,
  onRestoredViewport,
  graphColorMode,
  onHoverSpan,
  expandAtomic = true,
  executedOnly = false,
  onToggleExecutedOnly,
  zoom = GRAPH_ZOOM_DEFAULT,
  userZoomed = false,
  onZoomChange,
  graphExportAccess,
}) {
  useI18n();
  const collectedMode = tvd.runCanvas === 'collected';
  const routingMode = tvd.runCanvas === 'routing';
  const graphMode = !collectedMode && !routingMode;
  const composite = graphMode && isCompositeRunPath(tvd);
  const isDefinition = graphMode && !!tvd.graphDef && !composite;
  const sourceTvd = tvd.sourceTvd || tvd;
  const childGraphDefinitionUnavailable = tvd.graphDefinitionUnavailableReason === 'CHILD_GRAPH_DEFINITION_UNAVAILABLE';
  const defStatus = tvd.canvasDefinitionStatus || tvd.graphDefinitionStatus || null;
  const defMeta = tvd.canvasDefinitionMeta || tvd.graphDefinitionMeta || null;
  const collectedStatusText = tvd.graphDefinitionUnavailableReason === 'SENSITIVE_ID_REDACTED'
    ? phrase('图标识已按隐私规则脱敏，无法精确关联定义；当前仅展示已采集调用')
    : defStatus === 'loading'
      ? phrase('正在按版本哈希加载图定义…')
      : defStatus === 'missing'
        ? phrase('未找到与当前版本哈希匹配的图定义；当前仅展示已采集调用（原始 Span 已保留）')
        : defStatus === 'error'
          ? phrase('图定义加载失败；当前仅展示已采集调用（原始 Span 已保留）')
          : childGraphDefinitionUnavailable
            ? phrase('所选子图没有与本次运行身份匹配的图定义；当前仅展示已采集调用')
            : phrase('业务动态图 WAITING_SOURCE：未提供图定义');
  const canvasGraphId = tvd.canvasGraphId || tvd.graphDef?.graphId || undefined;
  const canvasGraphRunId = tvd.canvasGraphRunId || undefined;
  const activeRunSpanId = tvd.rootRunSpanId || tvd.rootId || null;
  const canvasRunKey = `${tvd.traceId || ''}::${canvasGraphRunId || activeRunSpanId || 'root'}`;
  const breadcrumbs = useMemo(
    () => (activeRunSpanId ? graphRunBreadcrumbs(activeRunSpanId, sourceTvd) : []),
    [activeRunSpanId, sourceTvd],
  );
  const [saveMenuOpen, setSaveMenuOpen] = useState(false);
  const activeExportRef = useRef(null);
  useLayoutEffect(() => () => activeExportRef.current?.abort(), [tvd, graphExportAccess]);
  const [hiddenKinds, setHiddenKinds] = useState(() => new Set());
  const [foldBranches, setFoldBranches] = useState(true);
  const [expandedClusterIds, setExpandedClusterIds] = useState(() => new Set());
  const [callWidth, setCallWidth] = useState(840);
  const [subflowMenu, setSubflowMenu] = useState(null); // { nodeSpanId, runs, anchorX, anchorY, triggerEl }
  const playTimers = useRef([]);
  const svgRef = useRef(null);
  const scrollRef = useRef(null);
  const stepSeq = useRef(-1);

  const clearTimers = React.useCallback(() => {
    playTimers.current.forEach(clearTimeout);
    playTimers.current = [];
  }, []);
  React.useEffect(() => () => clearTimers(), [clearTimers]);
  React.useLayoutEffect(() => {
    setHiddenKinds(new Set());
    setExpandedClusterIds(new Set());
    setSubflowMenu(null);
  }, [tvd.traceId]);
  React.useLayoutEffect(() => {
    clearTimers();
    setSubflowMenu(null);
    stepSeq.current = -1;
    if (typeof document !== 'undefined') {
      svgRef.current?.querySelectorAll('.runedge').forEach((x) => x.classList.remove('runedge'));
      svgRef.current?.querySelectorAll('.pulse').forEach((x) => x.classList.remove('pulse'));
    }
  }, [canvasRunKey, clearTimers, executedOnly, foldBranches, expandedClusterIds, hiddenKinds]);
  React.useImperativeHandle(viewportApiRef, () => ({
    getSnapshot: () => ({
      scrollLeft: scrollRef.current?.scrollLeft || 0,
      scrollTop: scrollRef.current?.scrollTop || 0,
      playbackStep: stepSeq.current,
    }),
  }), []);

  React.useLayoutEffect(() => {
    const el = scrollRef.current;
    if ((!collectedMode && !tvd.graphDef?.wrapObserved) || !el) return undefined;
    const measure = () => { if (el.clientWidth) setCallWidth(el.clientWidth); };
    measure();
    if (typeof ResizeObserver === 'undefined') return undefined;
    const observer = new ResizeObserver(measure);
    observer.observe(el);
    return () => observer.disconnect();
  }, [collectedMode, tvd.traceId, tvd.graphDef?.wrapObserved]);

  const toggleExpandCluster = (clusterId) => {
    setExpandedClusterIds((prev) => {
      const next = new Set(prev);
      if (next.has(clusterId)) next.delete(clusterId);
      else next.add(clusterId);
      return next;
    });
  };

  /* ── 显示序列与边 ── */
  const { items, edges, endAnchor, clusters: initialClusters, missingDefinition, hasFoldableClusters, prunedErrorHubs } = useMemo(() => {
    if (routingMode) {
      const { input, stages, llmCalls } = tvd.routingPath;
      const items = layoutItems([input, ...stages].map(raw => ({
        defNode: { id: raw.spanId, label: raw.operationName },
        span: collectedSpanRecord(raw),
        isLayerEntry: raw !== input,
        executed: true,
        llmBranches: llmCalls.filter(call => call.parentSpanId === raw.spanId).map(collectedSpanRecord),
      })));
      const edges = stages.map((_, i) => ({ from: i, to: i + 1, routingOrder: true }));
      return { items, edges, endAnchor: null, clusters: [], missingDefinition: false };
    }
    if (collectedMode) {
      const { items, edges } = projectCalls(layoutCollectedForest(tvd.collectedSpans, tvd), mode);
      return { items, edges: packCalls(items, edges, callWidth), endAnchor: null,
        clusters: [], missingDefinition: false };
    }
    if (composite) {
      const laid = layoutCompositeRunPath(tvd);
      const items = laid.nodes.map((ln, i) => ({
        defNode: { id: ln.id, label: ln.label },
        span: ln.span,
        evidenceGraphSpan: ln.graphSpan,
        executed: ln.executed !== false,
        isRouter: false,
        folded: [],
        loopCount: 1,
        isLayerEntry: ln.slotKind === 'layer',
        isOrch: ln.slotKind === 'orch',
        idx: i,
        x: ln.x,
        y: ln.y,
        row: ln.layer || 0,
        llmBranches: ln.executed === false
          ? []
          : (ln.slotKind === 'orch'
          ? (ln.llms || [])
          : (expandAtomic ? orderAtomicSatellites(ln.span) : [])),
        nested: ln.nested || [],
      }));
      const idToIdx = new Map(items.map((it, i) => [it.defNode.id, i]));
      const edges = (laid.edges || [])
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
            fromSide: e.fromSide,
            toSide: e.toSide,
            inferred: true,
          };
        })
        .filter(Boolean);
      return {
        items,
        edges,
        endAnchor: laid.end,
        clusters: laid.clusters || [],
        missingDefinition: false,
      };
    }
    if (isDefinition) {
      const layerEntries = collectLayerEntries(tvd);
      const hasChain = layerEntries.at(-1)?.attributes?.['ai.orchestration.stage'] === 'dispatch';
      const rawAgents = layerEntries.map((span) => ({
        defNode: { id: `__layer:${span.id}`, label: span.attributes?.['ai.orchestration.stage'] === 'dispatch'
          ? [phrase('业务分发'), span.attributes['ai.agent.name'] || span.name].join(' · ') : span.name },
        span,
        executed: true,
        isRouter: false,
        folded: [],
        loopCount: 1,
        isLayerEntry: true,
      }));
      const rawNodes = tvd.graphDef.nodes.map((dn) => {
        const native = tvd.difyWorkflow && tvd.workflowNodeSpans?.get(dn.id)?.[0];
        const span = tvd.difyWorkflow
          ? native && (tvd.byId.get(native.spanId) || collectedSpanRecord(native, tvd))
          : spanForNodeId(tvd, dn.id);
        const executed = tvd.difyWorkflow ? Boolean(span) : tvd.occ.includes(dn.id);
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
      const extraBelowById = {};
      const satPadById = {};
      raw.forEach((it) => {
        extraBelowById[it.defNode.id] = it.span ? atomicExtraBelow(it.span) : 0;
        if (expandAtomic && it.span) {
          const { serial } = partitionSerialStub(atomicSatellitesOf(it.span));
          if (serial.length) satPadById[it.defNode.id] = serialStubPad(serial.length);
        }
      });
      const pickSat = expandAtomic ? orderAtomicSatellites : () => [];
      const spanByDefId = new Map(raw.map((it) => [it.defNode.id, it.span]));
      const compactedDef = compactBoundaryNodesInDef(tvd.graphDef, spanByDefId);
      const executedSet = new Set(tvd.occ || []);
      // Received business nodes can lack a Span. Include them without inventing a visit.
      for (const node of sourceRun(tvd)?.nodes || []) {
        if (node.state === 'OBSERVED') executedSet.add(node.nodeId);
      }
      let effectiveDef = executedOnly ? filterDefinitionToExecuted(compactedDef, executedSet) : compactedDef;
      let foldMeta = {
        foldedClusters: [],
        prunedErrorHubs: [],
        prunedHubsBySource: new Map(),
        hasFoldableClusters: false,
      };
      if (!executedOnly) {
        foldMeta = foldUnexecutedBranchClusters(compactedDef, executedSet, {
          foldEnabled: foldBranches,
          pruneIdleHubs: foldBranches,
          expandedClusterIds,
        });
        effectiveDef = foldMeta.def;
      }
      if (executedOnly && tvd.graphDef.wrapObserved && (!rawAgents.length || hasChain)) {
        const runs = matchedBusinessRuns(tvd);
        const active = rawNodes.filter(it => it.executed);
        if (runs.length === 1 && active.length === tvd.occ.length) {
          const wrapped = wrapObservedPath(tvd.graphDef, runs[0], active.map(it => ({
            ...it, llmBranches: it.span ? pickSat(it.span) : [],
          })), callWidth, rawAgents.map(it => ({ ...it, llmBranches: pickSat(it.span) })));
          if (wrapped) return wrapped;
        }
      }
      const laid = layoutDefinitionGraph(effectiveDef, {
        layerEntries: rawAgents.map((a) => ({ id: a.defNode.id, label: a.defNode.label })),
        executedNodeIds: tvd.occ,
        graphLabel: tvd.workflowName || effectiveDef.graphId || effectiveDef.name
          || (tvd.spans.find((sp) => sp.type === 'graph') || {}).name,
        extraBelowById,
        satPadById,
      });
      const byDefId = new Map(raw.map((it) => [it.defNode.id, it]));
      const items = laid.nodes.map((ln, i) => {
        const base = byDefId.get(ln.id) || { defNode: { id: ln.id, label: ln.label }, span: null, executed: false, folded: [], loopCount: 1 };
        const prunedExits = foldMeta.prunedHubsBySource.get(ln.id) || [];
        return {
          ...base,
          idx: i,
          x: ln.x,
          y: ln.y,
          row: ln.layer || 0,
          isRouter: ln.isRouter,
          layer: ln.layer,
          isFoldedCluster: ln.isFoldedCluster === true,
          foldedNodeIds: ln.foldedNodeIds || null,
          foldedLabels: ln.foldedLabels || null,
          foldedCount: ln.foldedCount || 0,
          prunedErrorExits: prunedExits.length ? prunedExits : null,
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
            routingOrder: hasChain && items[from].isLayerEntry && (items[to].isLayerEntry || items[to].executed),
            cond: e.cond,
            label: e.label,
            d: e.d,
            backedge: e.backedge,
            horizontal: e.horizontal,
            skip: e.skip,
          };
        })
        .filter(Boolean);
      return {
        items,
        edges,
        endAnchor: laid.end,
        clusters: laid.cluster ? [laid.cluster] : [],
        missingDefinition: false,
        hasFoldableClusters: foldMeta.hasFoldableClusters,
        prunedErrorHubs: foldMeta.prunedErrorHubs,
      };
    }
    const rawChain = withLlmBranches(buildBusinessChain(tvd), llmSatellitesOf)
      .filter((it) => it.span && (it.span.type === 'graph' || it.span.type === 'node'));
    if (rawChain.length === 0) {
      return {
        items: [],
        edges: [],
        endAnchor: null,
        clusters: [],
        missingDefinition: true,
      };
    }
    const maxSat = rawChain.reduce((m, it) => Math.max(m, (it.llmBranches || []).length), 0);
    const satRow = maxSat > 0 ? NODE_H + satelliteStackH(maxSat) + 24 : ROW_STEP;
    const chainItems = layoutItems(rawChain, satRow);
    const chainEdges = [];
    for (let i = 0; i + 1 < chainItems.length; i += 1) chainEdges.push({ from: i, to: i + 1, cond: null, inferred: true });
    return {
      items: chainItems,
      edges: chainEdges,
      endAnchor: null,
      clusters: [],
      missingDefinition: true,
    };
  }, [tvd, isDefinition, composite, collectedMode, routingMode, expandAtomic, executedOnly, foldBranches, expandedClusterIds, mode, callWidth]);

  const canvas = useMemo(
    () => layoutCanvasPaths(items, edges, endAnchor, collectedMode),
    [items, edges, endAnchor, collectedMode],
  );
  const clusters = useMemo(() => fitGraphClusters(initialClusters, canvas), [initialClusters, canvas]);
  const showExtraCalls = routingMode || (graphMode && expandAtomic);
  const extraCalls = useMemo(() => showExtraCalls ? unplacedAiCalls(tvd, items) : [],
    [showExtraCalls, tvd, items]);
  const viewBox = useMemo(() => {
    const bounds = computeGraphViewBox(canvas, clusters);
    if (!extraCalls.length) return bounds;
    // 在原画布上方留出独立区域，原有节点、边和回放步骤的坐标不变。
    const columns = Math.max(1, Math.floor((bounds.vbW - 12) / EXTRA_CALL_PITCH));
    const height = 32 + Math.ceil(extraCalls.length / columns) * EXTRA_ROW_PITCH;
    return { ...bounds, columns, minY: bounds.minY - height, vbH: bounds.vbH + height };
  }, [canvas, clusters, extraCalls]);

  const applyFitZoom = React.useCallback(() => {
    if (userZoomed) return;
    const el = scrollRef.current;
    if (!el || !viewBox.vbW) return;
    const avail = el.clientWidth;
    if (!avail || avail < 40) return;
    const next = clampFitZoom(avail / viewBox.vbW);
    if (Math.abs(zoom - next) >= 0.001) onZoomChange(next, false);
  }, [viewBox.vbW, userZoomed, zoom, onZoomChange]);

  React.useLayoutEffect(() => { applyFitZoom(); }, [applyFitZoom, expandAtomic, tvd.traceId]);
  React.useEffect(() => {
    const el = scrollRef.current;
    if (!el || typeof ResizeObserver === 'undefined') return undefined;
    const ro = new ResizeObserver(() => applyFitZoom());
    ro.observe(el);
    return () => ro.disconnect();
  }, [applyFitZoom]);

  const bumpZoom = (delta) => {
    const next = Math.round((zoom + delta) * 100) / 100;
    onZoomChange(Math.min(GRAPH_ZOOM_MAX, Math.max(GRAPH_ZOOM_MIN, next)), true);
  };

  const toggleKind = (key) => {
    setHiddenKinds((prev) => {
      const next = new Set(prev);
      if (next.has(key)) next.delete(key);
      else next.add(key);
      return next;
    });
  };

  /* ── 回放序列：逐节点 + 进入该节点的边 + Agent↔LLM 往返 ── */
  const buildSteps = () => {
    const runs = isDefinition ? matchedBusinessRuns(tvd) : [];
    const visits = runs.length === 1 ? runs[0].executions : null;
    // Prefer a complete, explicitly ordered execution list to millisecond span order.
    const observed = visits?.map(v => v.nodeId);
    const order = observed?.length && runs[0].executionListComplete === true
      && observed.every(id => tvd.occ.includes(id)) && tvd.occ.every(id => observed.includes(id))
      ? observed : tvd.occ;
    return buildReplaySteps(items, edges, isDefinition ? order : [], {
      sequential: composite || !!endAnchor?.wrapped,
    }).filter(step => {
      if (step.type !== 'edge') return true;
      const edge = edges[step.idx];
      return edge && (edge.routingOrder || businessEdgeProofIds(tvd, items[edge.from], items[edge.to]).length > 0);
    }).flatMap(step => {
      if (step.type !== 'llm') return [step];
      const calls = items[step.idx].llmBranches;
      const { serial } = partitionSerialStub(calls);
      const index = serial.indexOf(calls[step.llmIdx]);
      if (index < 0) return [step, { ...step, returning: true }];
      return index === serial.length - 1 ? [step, { ...step, returning: true, stub: true }] : [step];
    });
  };

  const applyLit = (step) => {
    svgRef.current?.querySelectorAll('.runedge').forEach((x) => x.classList.remove('runedge'));
    svgRef.current?.querySelectorAll('.pulse').forEach((x) => x.classList.remove('pulse'));
    if (!step) return;
    if (step.type === 'edge') {
      const el = svgRef.current?.querySelector(`[data-edge="${step.idx}"]`);
      if (el) el.classList.add('runedge');
      return;
    }
    if (step.type === 'llm') {
      const el = svgRef.current?.querySelector(`[data-llm="${step.idx}-${step.llmIdx}"]`);
      if (el) {
        const stub = svgRef.current?.querySelector(`[data-stub-for="${step.idx}"]`);
        const paths = el.querySelectorAll('.g-edge');
        const line = step.returning
          ? (step.stub ? stub : el)?.querySelectorAll('.g-edge')[1]
          : paths[0] || stub?.querySelector('.g-edge');
        line?.classList.add('runedge');
        if (!step.returning) el.classList.add('pulse');
        playTimers.current.push(setTimeout(() => el.classList.remove('pulse'), 700));
      }
      return;
    }
    const el = svgRef.current?.querySelector(`[data-node="${step.idx}"]`);
    if (el) {
      el.classList.add('pulse');
      playTimers.current.push(setTimeout(() => el.classList.remove('pulse'), 700));
    }
  };

  const playAll = () => {
    clearTimers();
    let t = 0;
    stepSeq.current = -1;
    for (const [index, step] of buildSteps().entries()) {
      playTimers.current.push(setTimeout(() => { stepSeq.current = index; applyLit(step); }, t));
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

  React.useLayoutEffect(() => {
    if (!pendingRestore || pendingRestore.canvasRunSpanId !== activeRunSpanId) return;
    const el = scrollRef.current;
    if (el) {
      el.scrollLeft = pendingRestore.scrollLeft || 0;
      el.scrollTop = pendingRestore.scrollTop || 0;
    }
    if (typeof pendingRestore.playbackStep === 'number' && pendingRestore.playbackStep >= 0) {
      const steps = buildSteps();
      if (pendingRestore.playbackStep < steps.length) {
        stepSeq.current = pendingRestore.playbackStep;
        applyLit(steps[pendingRestore.playbackStep]);
      }
    } else {
      stepSeq.current = -1;
    }
    if (onRestoredViewport) onRestoredViewport();
  }, [pendingRestore, activeRunSpanId, items.length]); // eslint-disable-line react-hooks/exhaustive-deps

  const handleDrill = React.useCallback((runSpanId) => {
    clearTimers();
    setSubflowMenu(null);
    if (onDrillIntoRun) onDrillIntoRun(runSpanId);
    else onSelect(runSpanId);
  }, [clearTimers, onDrillIntoRun, onSelect]);

  const handleNavigateCrumb = React.useCallback((runSpanId) => {
    clearTimers();
    setSubflowMenu(null);
    if (onNavigateRun) onNavigateRun(runSpanId);
    else onSelect(runSpanId);
  }, [clearTimers, onNavigateRun, onSelect]);

  const handleOpenSubflowMenu = React.useCallback((payload) => {
    setSubflowMenu((prev) => (prev && prev.nodeSpanId === payload.nodeSpanId ? null : payload));
  }, []);

  /* ── 保存图片（规格 `5.9） ── */
  const saveImage = (fmt) => {
    setSaveMenuOpen(false);
    const svg = svgRef.current;
    if (!svg || typeof document === 'undefined' || !graphExportAccess?.isCurrent()) return;
    activeExportRef.current?.abort();
    const request = new AbortController();
    const { signal } = request;
    activeExportRef.current = request;
    try {
      const clone = snapshotGraphSvg(svg);
      const xml = new XMLSerializer().serializeToString(clone);
      const blob = new Blob([xml], { type: 'image/svg+xml;charset=utf-8' });
      const img = new Image();
      const url = URL.createObjectURL(blob);
      signal.addEventListener('abort', () => {
        img.onload = null;
        img.onerror = null;
        URL.revokeObjectURL(url);
        if (activeExportRef.current === request) activeExportRef.current = null;
      }, { once: true });
      img.onload = async () => {
        try {
          if (signal.aborted || !graphExportAccess.isCurrent()) return;
          const canvas = document.createElement('canvas');
          canvas.width = clone.viewBox.baseVal.width || 1240;
          canvas.height = clone.viewBox.baseVal.height || 440;
          const ctx = canvas.getContext('2d');
          if (!ctx) return;
          ctx.fillStyle = '#ffffff';
          ctx.fillRect(0, 0, canvas.width, canvas.height);
          ctx.drawImage(img, 0, 0, canvas.width, canvas.height);
          const link = document.createElement('a');
          const runSuffix = canvasGraphRunId
            ? `-${String(canvasGraphRunId).replace(/[^a-zA-Z0-9._-]+/g, '_')}`
            : '';
          link.download = `trace-${tvd.traceId}${runSuffix}-graph.${fmt === 'jpeg' ? 'jpg' : 'png'}`;
          link.href = canvas.toDataURL(`image/${fmt}`);
          // Re-read the exact object after rasterizing, just before handing bytes to the browser.
          if (!await graphExportAccess.revalidate(signal) || signal.aborted || !graphExportAccess.isCurrent()) return;
          link.click();
        } catch {
          if (!signal.aborted) console.warn('[TVD] graph export failed');
        } finally {
          request.abort();
        }
      };
      img.onerror = () => {
        request.abort();
        console.warn('[TVD] graph export image decode failed');
      };
      img.src = url;
    } catch (e) {
      request.abort();
      if (activeExportRef.current === request) activeExportRef.current = null;
      console.warn('[TVD] graph export failed:', e);
    }
  };

  if (items.length === 0 && extraCalls.length === 0) {
    return (
      <div className="tvd-gwrap" id="tvd-graphview" data-testid="tvd-graphview"
        data-graph-id={canvasGraphId} data-graph-run-id={canvasGraphRunId}
        data-graph-hash={defMeta?.contentHash || undefined}
        data-graph-revision={defMeta?.revision != null ? String(defMeta.revision) : undefined}
        style={{ display: 'flex' }}>
        <div className="tvd-gtools">
          {breadcrumbs.length > 1 && (
            <nav className="tvd-gcrumbs" aria-label={phrase('子流程路径')} data-testid="tvd-gcrumbs">
              <ol>
                {breadcrumbs.map((crumb, idx) => (
                  <li key={crumb.spanId}>
                    {idx > 0 && <span className="tvd-gcrumb-sep" aria-hidden="true">/</span>}
                    {crumb.isCurrent ? (
                      <span className="tvd-gcrumb-current" aria-current="page" data-testid={`tvd-gcrumb-${idx}`}>
                        {crumb.label}{crumb.instanceCount > 1 ? ` #${crumb.instanceIndex}` : ''}
                      </span>
                    ) : (
                      <button type="button" className="tvd-gcrumb-btn" data-testid={`tvd-gcrumb-${idx}`}
                        data-run-span-id={crumb.spanId} onClick={() => handleNavigateCrumb(crumb.spanId)}>
                        {crumb.label}{crumb.instanceCount > 1 ? ` #${crumb.instanceIndex}` : ''}
                      </button>
                    )}
                  </li>
                ))}
              </ol>
            </nav>
          )}
          <div className="tvd-gcommands">{modes || phrase('运行视图')}</div>
        </div>
        <div className="tvd-gbody">
          {collectedMode && missingSource && <span data-testid="tvd-business-graph-status">{collectedStatusText}</span>}
          <div className="tvd-empty" data-testid="tvd-graph-empty">
            {collectedMode && mode === 'business' && tvd.collectedSpans?.length
              ? phrase('当前仅有 HTTP 调用，请选择全部调用')
              : defStatus === 'loading'
                ? phrase('正在按版本哈希加载图定义…')
                : childGraphDefinitionUnavailable
                  ? phrase('所选子图没有可展示的图定义或采集调用')
                  : missingDefinition ? phrase('无图定义') : phrase('该 Trace 无业务执行步骤（仅系统调用），请在瀑布分析查看')}
          </div>
        </div>
      </div>
    );
  }

  const kindsInCanvas = [...new Set([
    ...extraCalls.map((s) => s.type),
    ...items.map((it) => nodeKind(it)),
    ...items.flatMap((it) => (it.llmBranches || []).map((s) => s.type)),
  ])];
  const selIdx = selectedId ? items.findIndex((it) => (it.span?.id || it.span?.spanId) === selectedId) : -1;

  return (
    <div className="tvd-gwrap" id="tvd-graphview" data-testid="tvd-graphview"
      data-graph-id={canvasGraphId} data-graph-run-id={canvasGraphRunId}
      data-graph-hash={defMeta?.contentHash || undefined}
      data-graph-revision={defMeta?.revision != null ? String(defMeta.revision) : undefined}
      style={{ display: 'flex' }}>
      <div className="tvd-gtools">
        {breadcrumbs.length > 1 && (
          <nav className="tvd-gcrumbs" aria-label={phrase('子流程路径')} data-testid="tvd-gcrumbs">
            <ol>
              {breadcrumbs.map((crumb, idx) => (
                <li key={crumb.spanId}>
                  {idx > 0 && <span className="tvd-gcrumb-sep" aria-hidden="true">/</span>}
                  {crumb.isCurrent ? (
                    <span className="tvd-gcrumb-current" aria-current="page" data-testid={`tvd-gcrumb-${idx}`}>
                      {crumb.label}{crumb.instanceCount > 1 ? ` #${crumb.instanceIndex}` : ''}
                    </span>
                  ) : (
                    <button
                      type="button"
                      className="tvd-gcrumb-btn"
                      data-testid={`tvd-gcrumb-${idx}`}
                      data-run-span-id={crumb.spanId}
                      onClick={() => handleNavigateCrumb(crumb.spanId)}
                    >
                      {crumb.label}{crumb.instanceCount > 1 ? ` #${crumb.instanceIndex}` : ''}
                    </button>
                  )}
                </li>
              ))}
            </ol>
          </nav>
        )}
        <div className="tvd-gcommands">
          {modes}
          {routingMode && <span data-testid="tvd-routing-path-title">{phrase('本次路由顺序')}</span>}
          {routingMode && tvd.routingPath.handoff && <span>{phrase('人工客服指引')}</span>}
          {collectedMode && <span data-testid="tvd-collected-title">{phrase('已采集调用')}</span>}
          {collectedMode && missingSource && <span data-testid="tvd-business-graph-status" data-def-status={defStatus || undefined} title={phrase('原始父调用关系不是业务执行路径')}>
            {collectedStatusText}
          </span>}
          {collectedMode && edges.some(e => e.skipped) && (
            <span className="tvd-call-bridge">{phrase('虚线跨过已隐藏的系统调用')}</span>
          )}
          {missingDefinition && !collectedMode && <span data-testid="tvd-graph-no-definition">{phrase('无图定义')}</span>}
          {composite && <span data-testid="tvd-inference-note">{phrase('虚线为推断展示关系，不计事实路径')}</span>}
          {isDefinition && onToggleExecutedOnly && (
            <div className="tvd-call-modes" role="group" aria-label={phrase('运行视图模式')}>
              <button type="button" data-testid="tvd-gfull" aria-pressed={!executedOnly}
                onClick={() => { if (executedOnly) onToggleExecutedOnly(); }}>{phrase('完整视图')}</button>
              <button type="button" data-testid="tvd-gexecuted-only" aria-pressed={executedOnly}
                onClick={() => { if (!executedOnly) onToggleExecutedOnly(); }}>{phrase('仅当前分支视图')}</button>
            </div>
          )}
          {isDefinition && !executedOnly && (hasFoldableClusters || (prunedErrorHubs && prunedErrorHubs.length > 0)) && (
            <button
              className={`tvd-tgl${foldBranches ? ' on' : ' off'}`}
              id="tvd-gfold-branches"
              type="button"
              title={phrase('折叠未执行的连续子分支并简化未触发异常汇合连线；点击未执行分支可原地展开')}
              aria-pressed={foldBranches}
              onClick={() => {
                setFoldBranches((v) => !v);
                setExpandedClusterIds(new Set());
              }}
              data-testid="tvd-gfold-branches"
            >
              {phrase('智能折叠分支')}
            </button>
          )}
          {graphMode && <button className="tvd-tgl" id="tvd-replay" type="button" onClick={playAll} data-testid="tvd-replay">
            <span dangerouslySetInnerHTML={{ __html: '<svg class="tvd-ic" viewBox="0 0 16 16" aria-hidden="true"><path d="M4.5 2.5l9 5.5-9 5.5z"/></svg>' }} />
            {phrase('观测回放')}
          </button>}
          {graphMode && <button className="tvd-tgl" id="tvd-gstep" type="button" title={phrase('按展示顺序浏览已采集节点；仅高亮有业务证据的边，不表示串行因果')} onClick={playStep} data-testid="tvd-gstep">
            {phrase('单步回放')}
          </button>}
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
              {phrase('保存图片')}
            </button>
            <div className="tvd-menu tvd-save-menu" id="tvd-save-menu" role="dialog" aria-label={phrase('导出格式')} hidden={!saveMenuOpen}>
              <div className="tvd-menu-section">
                <div className="tvd-menu-title"><span>{phrase('导出格式')}</span></div>
                <button className="tvd-menu-action" type="button" data-save-fmt="png" onClick={() => saveImage('png')}>{phrase('PNG（无损 · 推荐）')}</button>
                <button className="tvd-menu-action" type="button" data-save-fmt="jpeg" onClick={() => saveImage('jpeg')}>{phrase('JPEG（体积小）')}</button>
            </div>
          </div>
        </div>
        </div>
        <div className="tvd-gguide">
          <span className="tvd-glegend" id="tvd-glegend" role="group" aria-label={phrase('节点类型显隐')}>
            {presentKinds(kindsInCanvas).map(([key, k]) => {
              const hidden = hiddenKinds.has(key);
              return (
                <button
                  key={key}
                  type="button"
                  className={`tvd-chipT${hidden ? ' off' : ''}`}
                  data-kind={key}
                  data-testid={`tvd-gkind-${key}`}
                  style={{ color: k.c, borderColor: `${k.c}55` }}
                  aria-pressed={!hidden}
                  title={hidden ? phrase('显示 {0}', [phrase(k.label)]) : phrase('隐藏 {0}', [phrase(k.label)])}
                  onClick={() => toggleKind(key)}
                >
                  {phrase(k.label)}
                </button>
              );
            })}
          </span>
          <span className="tvd-gzoom" role="group" aria-label={phrase('画布缩放')}>
            <button
              className="tvd-tgl tvd-gzoom-btn"
              type="button"
              title={phrase('缩小')}
              disabled={zoom <= GRAPH_ZOOM_MIN + 0.001}
              onClick={() => bumpZoom(-GRAPH_ZOOM_STEP)}
              data-testid="tvd-gzoom-out"
            >
              <span dangerouslySetInnerHTML={ic('minus')} />
            </button>
            <span className="tvd-gzoom-pct" data-testid="tvd-gzoom-pct">{Math.round(zoom * 100)}%</span>
            <button
              className="tvd-tgl tvd-gzoom-btn"
              type="button"
              title={phrase('放大')}
              disabled={zoom >= GRAPH_ZOOM_MAX - 0.001}
              onClick={() => bumpZoom(GRAPH_ZOOM_STEP)}
              data-testid="tvd-gzoom-in"
            >
              <span dangerouslySetInnerHTML={ic('plus')} />
            </button>
          </span>
        </div>
      </div>
      {isDefinition && <RunEvidenceSummary tvd={tvd} />}
      <div className="tvd-gbody">
        <GraphCanvas
          extraCalls={extraCalls}
          items={items}
          edges={canvas.routedEdges}
          tvd={tvd}
          sourceTvd={sourceTvd}
          total={tvd.totalMs}
          selectedId={selectedId}
          selIdx={selIdx}
          onSelect={onSelect}
          onDrillIntoRun={handleDrill}
          onNavigateRun={handleNavigateCrumb}
          subflowMenu={subflowMenu}
          onOpenSubflowMenu={handleOpenSubflowMenu}
          onCloseSubflowMenu={() => setSubflowMenu(null)}
          onHoverSpan={onHoverSpan}
          onExpandCluster={toggleExpandCluster}
          colorMode={graphColorMode}
          hiddenKinds={hiddenKinds}
          expandAtomic={expandAtomic}
          end={canvas.end}
          obstacles={canvas.obstacles}
          clusters={clusters}
          svgRef={svgRef}
          scrollRef={scrollRef}
          viewBox={viewBox}
          zoom={zoom}
          onZoomStep={bumpZoom}
        />
      </div>
    </div>
  );
}

function sourceRun(tvd) {
  const runs = matchedBusinessRuns(tvd);
  if (runs.length !== 1) return null;
  const { sourceStatus, totalSteps } = runs[0];
  return tvd.difyWorkflow || sourceStatus === 'succeeded' || sourceStatus === 'partial-succeeded'
    || (Number.isSafeInteger(totalSteps) && totalSteps >= 0) ? runs[0] : null;
}

function RunEvidenceSummary({ tvd }) {
  const run = sourceRun(tvd);
  if (!run) return null;
  const { sourceStatus, totalSteps, executions } = run;
  const partial = sourceStatus === 'partial-succeeded';
  const hasSteps = Number.isSafeInteger(totalSteps) && totalSteps >= 0;

  // A source step can produce multiple rows. Neither count measures business success.
  const status = tvd.difyWorkflow ? difySourceStatus(sourceStatus).label
    : phrase(partial ? '部分成功' : sourceStatus === 'succeeded' ? '成功' : '未知');
  return (
    <dl className="tvd-run-evidence" aria-label={phrase('工作流运行概况')}>
      <div><dt>{phrase('原生运行状态')}</dt>
        <dd className={partial ? 'tvd-run-partial' : undefined}>{status}</dd>
      </div>
      <div><dt>{phrase('原生步骤数')}</dt><dd>{hasSteps ? totalSteps : phrase('未知')}</dd></div>
      <div><dt>{phrase('已收到执行条数')}</dt><dd>{Array.isArray(executions) ? executions.length : phrase('未知')}</dd></div>
    </dl>
  );
}

function businessEdgeProofIds(tvd, a, b) {
  if (!a || !b || tvd.runCanvas === 'collected' || tvd.runCanvas === 'routing') return [];
  if (a.evidenceGraphSpan && b.evidenceGraphSpan && a.evidenceGraphSpan.id !== b.evidenceGraphSpan.id) return [];
  const from = canvasEndpointId(a), to = canvasEndpointId(b);
  return [...new Set(matchedBusinessRuns(tvd, a.evidenceGraphSpan || b.evidenceGraphSpan)
    .flatMap(run => run.edges || [])
    .filter(edge => edge.from === from && edge.to === to && edge.state === 'OBSERVED')
    .flatMap(edge => edge.evidenceIds || [])
    .filter(id => typeof id === 'string' && id.trim()))];
}

function observedNodeExecutions(tvd, item) {
  if (tvd.runCanvas === 'collected') return null;
  const runs = matchedBusinessRuns(tvd, item.evidenceGraphSpan);
  if (runs.length !== 1) return null;
  const nodeId = canvasEndpointId(item);
  const ids = [...new Set((runs[0].executions || [])
    .filter(row => row.nodeId === nodeId && typeof row.executionId === 'string' && row.executionId.trim())
    .map(row => row.executionId))];
  if (!ids.length) return null;
  return { ids, complete: runs[0].executionListComplete === true };
}

function difyCallSubtitle(span) {
  const duration = span.durationMissing ? phrase('耗时未提供') : fmtSpanDuration(span.rawDurationMs, { subMs: true });
  const status = span.statusCode && span.statusCode !== 'UNSET'
    ? getExecutionStatusMeta(span.statusCode).label : phrase('未提供');
  return `${duration} · ${status}`;
}

function absentNodeLabel(tvd, nodeId, owner) {
  const runs = matchedBusinessRuns(tvd, owner);
  const complete = runs.length === 1 && runs[0].executionListComplete === true;
  const observed = runs.some((run) => (run.nodes || []).some((node) => node.nodeId === nodeId && node.state === 'OBSERVED'));
  if (observed) return { text: '已观测执行', attr: 'observed', title: '已有业务执行证据；未采集该节点的调用 span 元数据' };
  if (complete && !observed) {
    return { text: '未执行', attr: 'unexecuted', title: '该节点在本次运行中未执行' };
  }
  return { text: '未知', attr: 'unknown', title: '该节点没有执行记录' };
}

function nodeKind(item) {
  if (item.isRouter) return 'router';
  if (item.isLayerEntry && item.span?.type === 'llm') return 'llm';
  if (item.isOrch) return 'agent';
  if (item.span?.attributes?.['ai.orchestration.stage'] === 'dispatch') return 'agent';
  if (item.isLayerEntry || (item.span && isLayerEntrySpan(item.span))) return 'layer';
  if (item.atomic) return item.span.type;
  if (item.defNode) return item.span ? item.span.type : 'node';
  return item.span.type;
}

function canvasNodeLabel(it) {
  if (it.isOrch) return it.defNode?.label || phrase('编排');
  if (it.isLayerEntry && it.span?.attributes?.['ai.orchestration.stage'] === 'dispatch') return it.defNode.label;
  if (it.isLayerEntry) return it.span?.name || it.defNode?.label || it.defNode?.id;
  if (it.span?.type === 'llm') return it.span.model || it.span.name;
  if (it.span?.nodeId) return it.span.nodeId;
  if (it.defNode?.label) return it.defNode.label;
  if (it.defNode) return it.defNode.id;
  return it.span?.name;
}

function canvasNodeId(it) {
  if (it.isOrch) return '编排';
  if (it.isLayerEntry) return it.span?.name || it.defNode?.id;
  if (it.span?.nodeId) return it.span.nodeId;
  if (it.defNode) return it.defNode.id;
  return undefined;
}

function canvasEndpointId(it) {
  return canvasNodeId(it) || it.span?.name;
}

const KIND_CHIP_ORDER = ['graph', 'node', 'layer', 'router', 'agent', 'llm', 'embedding', 'rerank', 'recommendation', 'retrieval', 'mcp', 'tool', 'skill', 'guardrail', 'http', 'db', 'gateway', 'cache', 'queue', 'request', 'internal', 'other'];

function presentKinds(kinds) {
  return KIND_CHIP_ORDER
    .filter((k) => kinds.includes(k))
    .map((k) => {
      if (k === 'router') return [k, { label: phrase('路由'), c: '#b8860b' }];
      if (k === 'layer') return [k, { label: phrase('层路由'), c: '#2f54eb' }];
      return [k, tvdKindMeta(k)];
    });
}

const EXTRA_CALL_PITCH = 208;
const EXTRA_ROW_PITCH = 52;

function GraphCanvas({
  extraCalls,
  items, edges, tvd, sourceTvd, total, selectedId, selIdx, onSelect,
  onDrillIntoRun, onNavigateRun, subflowMenu, onOpenSubflowMenu, onCloseSubflowMenu,
  onHoverSpan, onExpandCluster, colorMode, hiddenKinds,
  expandAtomic, end, obstacles, clusters = [], svgRef, scrollRef, viewBox, zoom = 1, onZoomStep,
}) {
  useI18n();
  const collectedMode = tvd.runCanvas === 'collected';
  const routingMode = tvd.runCanvas === 'routing';
  const graphMode = !collectedMode && !routingMode;
  const vbW = viewBox?.vbW || 400;
  const vbH = viewBox?.vbH || 200;
  const minX = viewBox?.minX || 0;
  const minY = viewBox?.minY || 0;
  const hidden = hiddenKinds || new Set();
  const pan = useRef(null);
  const svgBoxRef = useRef(null);
  const menuRef = useRef(null);
  const openByDefault = !collectedMode && !end?.wrapped;
  const [minimapOpen, setMinimapOpen] = useState(openByDefault);
  React.useEffect(() => setMinimapOpen(openByDefault), [openByDefault, tvd.traceId]);
  React.useEffect(() => {
    if (!subflowMenu) return undefined;
    const focusFirst = setTimeout(() => {
      const first = menuRef.current?.querySelector('[role="menuitem"]');
      if (first) first.focus();
    }, 0);
    const onDocDown = (e) => {
      if (menuRef.current?.contains(e.target)) return;
      if (e.target.closest?.('[data-testid="tvd-subflow-trigger"]')) return;
      if (onCloseSubflowMenu) onCloseSubflowMenu();
    };
    window.addEventListener('mousedown', onDocDown);
    return () => {
      clearTimeout(focusFirst);
      window.removeEventListener('mousedown', onDocDown);
    };
  }, [subflowMenu, onCloseSubflowMenu]);
  const nodeWidth = collectedMode ? CALL_WIDTH : NODE_W;
  const [vpRect, setVpRect] = useState({ sl: 0, st: 0, cw: 0, ch: 0 });
  const graphPaths = edges.map(({ d }) => d);
  const sourceEvidence = graphMode && sourceRun(tvd);
  // A retried execution may have multiple native Spans. Keep every exact
  // child and let the viewer choose, without inferring a retry sequence.
  const [choice, setChoice] = useState(null);
  const nativeSpans = sourceEvidence ? tvd.workflowNodeSpans : null;
  const nativeCall = (raw) => tvd.byId.get(raw.spanId) || collectedSpanRecord(raw, tvd);
  const choices = choice && choice.trace === tvd.traceId && choice.owner === tvd.workflowOwnerId
    ? nativeSpans?.get(choice.node) : null;

  const syncViewport = React.useCallback(() => {
    const el = scrollRef && scrollRef.current;
    if (!el) return;
    setVpRect({ sl: el.scrollLeft, st: el.scrollTop, cw: el.clientWidth, ch: el.clientHeight });
  }, [scrollRef]);

  React.useEffect(() => {
    syncViewport();
    const el = scrollRef && scrollRef.current;
    if (!el) return undefined;
    el.addEventListener('scroll', syncViewport, { passive: true });
    return () => el.removeEventListener('scroll', syncViewport);
  }, [scrollRef, syncViewport, vbW, vbH, zoom]);

  const onCanvasWheel = (e) => {
    if (!(e.ctrlKey || e.metaKey) || !onZoomStep) return;
    e.preventDefault();
    onZoomStep(e.deltaY < 0 ? GRAPH_ZOOM_STEP : -GRAPH_ZOOM_STEP);
  };

  const itemHidden = (it) => !!(it && hidden.has(nodeKind(it)));

  const nodeFill = (it) => {
    if (it.executed === false) return '#fafafa'; // 规格 `5.4 未执行态
    if (collectedMode && !it.span?.err) {
      const kind = tvdKindMeta(nodeKind(it));
      return 'rgba(' + kind.rgb + ',0.045)';
    }
    if (colorMode === 'status') return it.span && it.span.err ? '#fef2f2' : '#f0fdf4';
    return '#ffffff';
  };
  const nodeStroke = (it) => {
    if (it.executed === false) return '#b7b7b7';
    if (colorMode === 'status' && it.span && it.span.err) return 'var(--tvd-error)';
    return kindColor(it);
  };

  /** 条件边命中：访问序里 from 的下一次就是这条边的 to。未走边画 unused 虚线。 */
  const edgeCondHit = (e) => {
    const fromIt = items[e.from];
    const toIt = items[e.to];
    if (!e.cond || !fromIt || !toIt) return false;
    const fromId = fromIt.defNode ? fromIt.defNode.id : fromIt.span?.nodeId;
    const toId = toIt.defNode ? toIt.defNode.id : toIt.span?.nodeId;
    return adjacentVisitHit(fromId, toId, tvd.visits || tvd.occ || []);
  };

  const onPanDown = (e) => {
    if (e.button !== 0) return;
    if (e.target.closest('.g-node, .g-gost, .g-subflow-badge, button, [role="button"]')) return;
    const el = scrollRef && scrollRef.current;
    if (!el) return;
    pan.current = { x: e.clientX, y: e.clientY, sl: el.scrollLeft, st: el.scrollTop };
    try { e.currentTarget.setPointerCapture(e.pointerId); } catch (err) { /* jsdom */ }
    el.classList.add('is-panning');
  };
  const onPanMove = (e) => {
    if (!pan.current) return;
    const el = scrollRef && scrollRef.current;
    if (!el) return;
    el.scrollLeft = pan.current.sl - (e.clientX - pan.current.x);
    el.scrollTop = pan.current.st - (e.clientY - pan.current.y);
  };
  const onPanUp = () => {
    const el = scrollRef && scrollRef.current;
    if (el) el.classList.remove('is-panning');
    pan.current = null;
  };

  return (
    <>
    {choices?.length > 1 && (
      <label className="tvd-gtools">
        {phrase('选择节点调用')}
        <select autoFocus value={choices.some(raw => raw.spanId === selectedId) ? selectedId : ''}
          onChange={e => onSelect(e.target.value)}>
          <option value="" disabled>{phrase('按 Span ID 查看')}</option>
          {choices.map((raw, index) => (
            <option key={raw.spanId} value={raw.spanId}>
              {tvd.difyWorkflow
                ? `#${index + 1} · ${difyCallSubtitle(nativeCall(raw))} · ${raw.spanId}`
                : raw.spanId}
            </option>
          ))}
        </select>
      </label>
    )}
    <div className="tvd-gsvgbox" id="tvd-gbox" ref={svgBoxRef}>
      <div
        className="tvd-gscroll"
        ref={scrollRef}
        data-testid="tvd-gscroll"
        tabIndex={0}
        role="region"
        aria-label={phrase('Graph 执行画布')}
        onPointerDown={onPanDown}
        onPointerMove={onPanMove}
        onPointerUp={onPanUp}
        onPointerCancel={onPanUp}
        onWheel={onCanvasWheel}
      >
        <svg
          id="tvd-gsvg"
          data-collected={collectedMode || undefined}
          style={collectedMode || end?.wrapped ? { margin: '0 auto' } : undefined}
          ref={svgRef}
          width={Math.round(vbW * zoom)}
          height={Math.round(vbH * zoom)}
          viewBox={`0 ${minY} ${vbW} ${vbH}`}
          role="img"
          aria-label={phrase('Graph 执行画布')}
          data-testid="tvd-gsvg"
        >
          <defs>
            <marker id="tvdarr" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="5.5" markerHeight="5.5" orient="auto">
              <path d="M0 0L10 5L0 10z" fill="#a8a4b3" />
            </marker>
            <marker id="tvdarr-back" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="5.5" markerHeight="5.5" orient="auto">
              <path d="M0 0L10 5L0 10z" fill="#0e8f8c" />
            </marker>
            <marker id="tvdarr-run" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="5" markerHeight="5" orient="auto">
              <path d="M0 0L10 5L0 10z" fill="#1c3d6e" />
            </marker>
            <marker id="tvdarr-llm" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="3.2" markerHeight="3.2" orient="auto">
              <path d="M0 0L10 5L0 10z" fill="#a8a4b3" />
            </marker>
            <marker id="tvdarr-llm-run" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="3.4" markerHeight="3.4" orient="auto">
              <path d="M0 0L10 5L0 10z" fill="#1c3d6e" />
            </marker>
          </defs>

          {extraCalls.length > 0 && (
            <g data-testid="tvd-extra-calls" transform={`translate(12 ${minY + 16})`}>
              <text className="g-elabel">{phrase('图外调用')}
                <title>{phrase('同一链路中的独立调用，未关联到当前工作流节点')}</title>
              </text>
              {extraCalls.map((call, i) => {
                const kind = TVD_KIND[call.type];
                const control = call.attributes?.['ai.model.role'] === 'control'
                  ? [phrase('中控'), call.attributes['ai.control.layer']].filter(Boolean).join(' ') : null;
                const label = call.model || call.name;
                const sub = [control, phrase(kind.label), fmtD(displayDuration(call, tvd))].filter(Boolean).join(' · ');
                const off = hidden.has(call.type);
                return (
                  <g key={call.id} role="button" tabIndex={off ? -1 : 0} aria-label={`${sub} ${label}`}
                    className={`g-node gnodedata${selectedId === call.id ? ' selg' : ''}${off ? ' legend-hide' : ''}`}
                    data-kind={call.type} data-span-id={call.id}
                    transform={`translate(${(i % viewBox.columns) * EXTRA_CALL_PITCH} ${10 + Math.floor(i / viewBox.columns) * EXTRA_ROW_PITCH})`}
                    onClick={() => onSelect(call.id)}
                    onKeyDown={(e) => {
                      if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); onSelect(call.id); }
                    }}
                    onMouseEnter={(e) => onHoverSpan(call, e)} onMouseLeave={() => onHoverSpan(null)}>
                    <title>{`${label} · ${sub}`}</title>
                    <rect className="g-box" width={EXTRA_CALL_PITCH - 12} height="42" rx="8" stroke={kind.c} fill="#fff" />
                    <text className="g-nlabel" x="9" y="17">{fitText(label, EXTRA_CALL_PITCH - 30, 12)}</text>
                    <text className="g-nsub" x="9" y="33" fill={kind.c}>{fitText(sub, EXTRA_CALL_PITCH - 30, 10.5)}</text>
                  </g>
                );
              })}
            </g>
          )}
          {/* GRAPH_RUN 虚线框（定义节点或复合路径的已执行图，不含 L0/L1/编排） */}
          {(clusters || []).map((cluster, ci) => (
            <g key={`cluster-${ci}-${cluster.label || ci}`} data-testid="tvd-g-cluster" pointerEvents="none">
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
          ))}

          {/* START 桩：子图返回父图；顶层图回到整次图运行概览，§5.1 */}
          {graphMode && items.length > 0 && (() => {
            const first = items.reduce((a, b) => ((a.x ?? 0) <= (b.x ?? 0) ? a : b));
            const midY = first.y + NODE_H / 2;
            const startY = midY - 18;
            const returnSpanId = tvd.canvasParentGraphRunId || (graphOverviewSpan(tvd) || {}).id || tvd.rootId;
            const returnLabel = tvd.canvasParentGraphRunId ? phrase('返回父图运行') : phrase('回到整次图运行概览');
            return (
              <g
                className="g-gost gnodedata"
                data-k="__start__"
                role="button"
                tabIndex={0}
                aria-label={returnLabel}
                data-return-span-id={returnSpanId}
                onClick={() => (onNavigateRun ? onNavigateRun(returnSpanId) : onSelect(returnSpanId))}
                onKeyDown={(e) => {
                  if (e.key === 'Enter' || e.key === ' ') {
                    e.preventDefault();
                    if (onNavigateRun) onNavigateRun(returnSpanId);
                    else onSelect(returnSpanId);
                  }
                }}
              >
                <title>{phrase('点击')}{returnLabel}</title>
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
            const fromId = collectedMode ? a.span.id : canvasEndpointId(a);
            const toId = collectedMode ? b.span.id : canvasEndpointId(b);
            const proofIds = businessEdgeProofIds(tvd, a, b);
            const observed = proofIds.length > 0;
            const inferred = !collectedMode && !observed && e.inferred === true;
            const unused = !observed && (!!sourceEvidence || (e.cond
              ? edgeCondHit(e) === false
              : a.executed === false || b.executed === false));
            return (
              <g key={`edge-${i}`}>
                <path
                  data-edge={i}
                  data-from={fromId || undefined}
                  data-to={toId || undefined}
                  data-edge-state={e.routingOrder ? 'ROUTING_ORDER' : e.skipped ? 'COLLECTED_ANCESTOR' : collectedMode ? 'COLLECTED_PARENT' : observed ? 'OBSERVED' : inferred ? 'INFERRED' : 'UNKNOWN'}
                  data-skipped-http={(e.skipped - (e.gateways || 0)) || undefined}
                  data-skipped-gateway={e.gateways || undefined}
                  strokeDasharray={inferred || e.routingOrder || e.skipped ? '5 4' : undefined}
                  data-evidence-count={proofIds.length || undefined}
                  data-skip={e.skip || undefined}
                  data-backedge={e.backedge || undefined}
                  className={`g-edge${observed ? ' observed' : ''}${e.cond ? ' cond' : ''}${unused ? ' unused' : ''}${e.backedge ? ' back' : ''}${e.skip ? ' skip' : ''}${itemHidden(a) || itemHidden(b) ? ' legend-hide' : ''}`}
                  d={e.d}
                  markerEnd={e.backedge && !unused ? 'url(#tvdarr-back)' : 'url(#tvdarr)'}
                ><title>{e.routingOrder ? phrase('同一请求的路由阶段顺序') : e.skipped ? phrase('跨过 {0} 个系统调用，仅表示祖先关系', [e.skipped]) : collectedMode ? '原始 parentSpanId 关系，非业务步骤证据' : observed ? `已观测业务转移；证据 ${proofIds.join(', ')}` : inferred ? '推断展示关系；不计事实路径，不参与业务边回放' : '定义关系；尚无业务转移证据'}</title></path>
              </g>
            );
          })}

          {/* START → 首层最左节点（水平对齐） */}
          {graphMode && items.length > 0 && (() => {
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

          {graphMode && end && (
            <g pointerEvents="none">
              {end.paths.map((path, i) => (
                <path key={i} className="g-edge" data-testid="tvd-g-end-arrow" d={path} markerEnd="url(#tvdarr)" />
              ))}
              <g data-testid="tvd-g-end">
                <rect x={end.x} y={end.cy - 18} width={END_CAPSULE_W} height="36" rx="18" fill="none" stroke="#d9d9d9" strokeDasharray="4 3" />
                <text className="g-elabel" textAnchor="middle" x={end.x + END_CAPSULE_W / 2} y={end.cy + 4}>END</text>
              </g>
            </g>
          )}

          {/* 节点 */}
          {items.map((it) => {
            const kindKey = nodeKind(it);
            const k = kindKey === 'router'
              ? { label: phrase('路由'), en: 'ROUTER', c: '#b8860b', ink: '#8a6508', rgb: '184,134,11' }
              : kindKey === 'layer'
                ? { label: phrase('层路由'), en: 'LAYER', c: '#2f54eb', ink: '#2643bc', rgb: '47,84,235' }
                : tvdKindMeta(kindKey);
            const sp = it.span;
            const calls = nativeSpans?.get(canvasNodeId(it));
            const nativeIds = calls?.map(raw => raw.spanId);
            const selected = selIdx === it.idx || nativeIds?.includes(selectedId);
            const canInspect = Boolean((sp && it.executed !== false) || nativeIds?.length);
            const inspect = () => {
              if (nativeIds?.length > 1) {
                setChoice({ trace: tvd.traceId, owner: tvd.workflowOwnerId, node: canvasNodeId(it) });
              } else if (canInspect) {
                setChoice(null);
                onSelect(nativeIds?.[0] || sp.id);
              }
            };
            const unexecuted = it.executed === false;
            const absent = unexecuted ? absentNodeLabel(tvd, it.defNode && it.defNode.id, it.evidenceGraphSpan) : null;
            const kindHidden = itemHidden(it);
            const isRouter = kindKey === 'router';
            const cx = it.x + nodeWidth / 2;
            const cy = it.y + NODE_H / 2;
            const displayName = collectedMode || ((tvd.difyWorkflow || tvd.graphDef?.wrapObserved) && it.defNode?.label)
              ? it.defNode.label : canvasNodeLabel(it);
            const nodeIdAttr = collectedMode ? sp.id : canvasNodeId(it);
            const dur = graphMode ? displayDuration(it.span, tvd) : sp?.rawDurationMs;
            const durationLabel = !graphMode && sp?.durationMissing
              ? phrase('耗时未提供')
              : fmtSpanDuration(dur, { subMs: (tvd.totalDurationMs || 0) > 0 && !unexecuted });
            let subLabel = unexecuted ? `${phrase(k.label)} · ${phrase(absent.text)}` : `${phrase(k.label)} · ${durationLabel}`;
            const executions = observedNodeExecutions(tvd, it);
            if (tvd.difyWorkflow) {
              const current = calls?.find(raw => raw.spanId === selectedId) || (calls?.length === 1 ? calls[0] : null);
              if (current) subLabel = difyCallSubtitle(nativeCall(current));
              else if (calls?.length > 1) subLabel = phrase('已收到 {0} 次调用', [calls.length]);
              else if (!unexecuted && sp) subLabel = difyCallSubtitle(sp);
              else subLabel = phrase(absent.text);
            } else if (it.wrappedStep) {
              subLabel = `${String(it.wrappedStep).padStart(2, '0')} · ${durationLabel}`;
            } else if (executions) {
              subLabel += unexecuted && absent.attr === 'observed'
                ? `×${executions.ids.length}` : ` · ${phrase('已观测执行')}×${executions.ids.length}`;
            } else if (!unexecuted && (it.loopCount > 1 || sp?.loopCount > 1)) {
              subLabel += ` · ${phrase('本组已采集调用')}×${Math.max(it.loopCount || 1, sp?.loopCount || 1)}`;
            }
            const executionTitle = executions
              ? `；${phrase('执行ID')}：${executions.ids.join('、')}；${executions.complete ? phrase('执行列表完整') : phrase('完整性未知，不代表总循环次数')}` : '';
            const subTitle = subLabel;
            const isFolded = it.isFoldedCluster === true;
            if (isFolded) {
              const clusterId = it.defNode?.id;
              const memberList = (it.foldedLabels || it.foldedNodeIds || []).join(' → ');
              const foldTitle = `${it.defNode?.label || clusterId}（${phrase('点击原地展开')}）\n${memberList}`;
              return (
                <g
                  key={`fold-${clusterId}`}
                  data-node={it.idx}
                  className={`g-node gnodedata folded-cluster${kindHidden ? ' legend-hide' : ''}`}
                  data-kind="folded"
                  data-nodeid={clusterId}
                  data-folded-cluster="true"
                  data-folded-count={it.foldedCount || 0}
                  role="button"
                  tabIndex={0}
                  aria-label={`${it.defNode?.label || clusterId} ${phrase('点击展开')}`}
                  onClick={() => onExpandCluster && onExpandCluster(clusterId)}
                  onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); onExpandCluster && onExpandCluster(clusterId); } }}
                  style={{ cursor: 'pointer' }}
                >
                  <title>{foldTitle}</title>
                  <rect
                    className="g-fold-stack"
                    x={it.x + 4}
                    y={it.y + 4}
                    width={NODE_W}
                    height={NODE_H}
                    rx="8"
                  />
                  <rect
                    className="g-box g-fold-box"
                    x={it.x}
                    y={it.y}
                    width={NODE_W}
                    height={NODE_H}
                    rx="8"
                  />
                  <text className="g-nlabel g-fold-label" x={it.x + 10} y={it.y + 18}>
                    {fitText(it.defNode?.label || clusterId, NODE_W - 20, 12)}
                  </text>
                  <text className="g-nsub g-fold-sub" x={it.x + 10} y={it.y + 34}>
                    {fitText(phrase('未执行分支 · 点击展开'), NODE_W - 20, 10.5)}
                  </text>
                </g>
              );
            }
            const childRuns = !unexecuted && sp && (graphMode || collectedMode)
              ? nestedGraphRunsSummary(sp, sourceTvd || tvd)
              : [];
            const hasSubflows = childRuns.length > 0 && !collectedMode;
            const subflowLabel = childRuns.length === 1
              ? phrase('进入子流程')
              : phrase('子流程 ×{0}', [childRuns.length]);
            const subflowBadgeW = childRuns.length === 1 ? 68 : Math.max(66, Math.ceil(textWidthPx(subflowLabel, 10) + 14));
            const triggerSubflow = (e) => {
              e.stopPropagation();
              if (childRuns.length === 1) {
                if (onDrillIntoRun) onDrillIntoRun(childRuns[0].spanId);
                else onSelect(childRuns[0].spanId);
                return;
              }
              const boxRect = svgBoxRef.current?.getBoundingClientRect?.();
              const targetRect = e.currentTarget?.getBoundingClientRect?.();
              const rawX = boxRect && targetRect ? (targetRect.left - boxRect.left) : 24;
              const rawY = boxRect && targetRect ? (targetRect.bottom - boxRect.top + 6) : 24;
              const maxW = boxRect?.width ? Math.max(180, boxRect.width - 340) : 480;
              const maxH = boxRect?.height ? Math.max(100, boxRect.height - 240) : 320;
              if (onOpenSubflowMenu) {
                onOpenSubflowMenu({
                  nodeSpanId: sp.id,
                  nodeLabel: displayName,
                  runs: childRuns,
                  anchorX: Math.max(8, Math.min(rawX, maxW)),
                  anchorY: Math.max(8, Math.min(rawY, maxH)),
                  triggerEl: e.currentTarget,
                });
              }
            };
            const isMenuOpen = subflowMenu?.nodeSpanId === sp?.id;
            return (
              <g
                key={sp ? sp.id : `def-${it.defNode ? it.defNode.id : it.idx}`}
                data-node={it.idx}
                className={`g-node gnodedata${selected ? ' selg' : ''}${kindHidden ? ' legend-hide' : ''}`}
                data-kind={kindKey}
                data-nodeid={nodeIdAttr}
                data-span-id={sp?.id}
                data-unknown={absent && absent.attr === 'unknown' ? '' : undefined}
                data-observed={absent && absent.attr === 'observed' ? '' : undefined}
                data-unexecuted={absent && absent.attr === 'unexecuted' ? '' : undefined}
                data-router={isRouter || undefined}
                role={canInspect ? 'button' : undefined}
                tabIndex={canInspect ? 0 : -1}
                aria-label={`${phrase(k.label)} ${displayName}`}
                onClick={canInspect ? inspect : undefined}
                onKeyDown={(e) => { if ((e.key === 'Enter' || e.key === ' ') && canInspect) { e.preventDefault(); inspect(); } }}
                onMouseEnter={(e) => { if (sp) onHoverSpan(sp, e, it.prunedErrorExits); }}
                onMouseLeave={() => onHoverSpan(null)}
                style={{ cursor: canInspect ? 'pointer' : 'default' }}
              >
                <title>{(tvd.difyWorkflow ? `${displayName} · ${subTitle}`
                  : unexecuted ? phrase(absent.title) : `${phrase(k.label)} ${displayName} · ${fmtD(displayDuration(it.span, tvd))}`) + executionTitle + (it.prunedErrorExits ? `；${phrase('可达未触发出口')}：${it.prunedErrorExits.join('、')}` : '')}</title>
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
                    width={nodeWidth}
                    height={NODE_H}
                    rx="8"
                    stroke={nodeStroke(it)}
                    style={{ fill: nodeFill(it) }}
                  />
                )}
                {isRouter ? (
                  <>
                    <text className="g-nlabel" textAnchor="middle" x={cx} y={it.y + 18} title={displayName}>
                      {fitText(displayName, NODE_W - 32, 12)}
                    </text>
                    <text className="g-nsub" textAnchor="middle" x={cx} y={it.y + 34} fill={k.c} title={subTitle}>
                      {fitText(subLabel, NODE_W - 32, 10.5)}
                    </text>
                  </>
                ) : (
                  <>
                    <text className="g-nlabel" x={it.x + 10} y={it.y + 18} title={displayName}>
                      {fitText(displayName, nodeWidth - 20, 12)}
                    </text>
                    <text className="g-nsub" x={it.x + 10} y={it.y + 34} fill={k.c} title={subTitle}>
                      {fitText(subLabel, nodeWidth - 20, 10.5)}
                    </text>
                  </>
                )}
                {hasSubflows && (
                  <g
                    className={`g-subflow-badge${isMenuOpen ? ' open' : ''}`}
                    data-testid="tvd-subflow-trigger"
                    data-subflow-count={childRuns.length}
                    data-nodeid={nodeIdAttr}
                    role="button"
                    tabIndex={0}
                    aria-haspopup={childRuns.length > 1 ? 'menu' : undefined}
                    aria-expanded={childRuns.length > 1 ? isMenuOpen : undefined}
                    aria-label={childRuns.length === 1
                      ? phrase('进入子流程 {0}', [childRuns[0].label])
                      : phrase('选择子流程实例（共 {0} 次）', [childRuns.length])}
                    onClick={triggerSubflow}
                    onKeyDown={(e) => {
                      if (e.key === 'Enter' || e.key === ' ') {
                        e.preventDefault();
                        triggerSubflow(e);
                      } else if (e.key === 'Escape' && isMenuOpen) {
                        e.preventDefault();
                        e.stopPropagation();
                        if (onCloseSubflowMenu) onCloseSubflowMenu();
                      }
                    }}
                    style={{ cursor: 'pointer' }}
                  >
                    <title>{childRuns.length === 1
                      ? phrase('点击进入子流程运行：{0}', [childRuns[0].runId || childRuns[0].label])
                      : phrase('点击选择 {0} 个子流程执行实例', [childRuns.length])}</title>
                    <rect
                      x={it.x + nodeWidth - subflowBadgeW - 4}
                      y={it.y - 11}
                      width={subflowBadgeW}
                      height={17}
                      rx="8.5"
                    />
                    <text
                      x={it.x + nodeWidth - subflowBadgeW / 2 - 4}
                      y={it.y + 1}
                      textAnchor="middle"
                    >
                      {subflowLabel}
                    </text>
                  </g>
                )}
              </g>
            );
          })}

          {items.flatMap((it) => {
            const sats = it.llmBranches || [];
            if (!sats.length) return [];
            const parent = { x: it.x, y: it.y, w: NODE_W, h: NODE_H, nested: it.nested };
            const { serial, rest } = partitionSerialStub(sats);
            const laid = serialStubGroup(parent, serial.length);
            const restAttach = serial.length
              ? { mode: 'below', side: 'bottom' }
              : pickSatelliteAttach(it, items, edges);
            const drawn = [];
            if (laid) {
              const trips = stubGroupRoundTrip(parent, laid.group);
              const satHidden = itemHidden(it) || serial.every((s) => hidden.has(s.type));
              drawn.push(
                <g
                  key={`stub-${it.idx}`}
                  data-testid="tvd-g-stub" data-stub-for={it.idx}
                  data-llm-attach="stub"
                  className={satHidden ? 'legend-hide' : undefined}
                  pointerEvents="none"
                >
                  {!hidden.has(serial[0].type) && trips.map((d, ti) => (
                    <path key={ti} className="g-edge g-edge-llm" d={d} markerEnd="url(#tvdarr-llm)" />
                  ))}
                  <rect
                    className="g-stub-frame"
                    x={laid.group.x}
                    y={laid.group.y}
                    width={laid.group.w}
                    height={laid.group.h}
                    rx="8"
                  />
                  <text className="g-elabel" x={laid.group.x + 10} y={laid.group.y + 12}>{phrase('检索流水线')}</text>
                </g>,
              );
            }
            serial.forEach((llm, i) => {
              const box = laid.boxes[i];
              const trips = i === 0 || hidden.has(serial[i - 1].type)
                ? [] : [stubSerialPath(laid.boxes[i - 1], box)];
              drawn.push(renderSatellite({
                it, llm, i: sats.indexOf(llm), box, trips, attach: { mode: 'below', side: 'bottom' },
                tvd, hidden, itemHidden, onSelect, onHoverSpan,
                stub: true,
              }));
            });
            rest.forEach((llm, i) => {
              const box = satelliteBoxForAttach(parent, restAttach, i);
              // Skill descendants share its column. Start their connectors at the
              // recorded Skill, never at the containing workflow node.
              const owner = rest.findIndex(s => s.type === 'skill' && s.id && s.id === llm.parentId);
              const skillBox = owner >= 0 && owner < i ? satelliteBoxForAttach(parent, restAttach, owner) : null;
              const paths = skillBox
                ? llmRoundTripPaths(skillBox, box, { mode: 'below' }, i - owner - 1)
                : llmRoundTripPaths(it, box, restAttach, i);
              // Secondary below-node branches can meet a business return at the shoulder.
              const trips = restAttach.mode === 'below' && i > 0
                ? paths.map((path, j) => separateInteriorRail(path, graphPaths, obstacles, paths.filter((_, k) => j !== k)))
                : paths;
              drawn.push(renderSatellite({
                it, llm, i: sats.indexOf(llm), box, trips, attach: restAttach,
                tvd, hidden, itemHidden, onSelect, onHoverSpan,
                stub: false,
              }));
            });
            return drawn;
          })}
        </svg>
      </div>
      {subflowMenu && subflowMenu.runs?.length > 1 && (
        <div
          ref={menuRef}
          className="tvd-subflow-menu"
          role="menu"
          aria-label={phrase('选择子流程实例')}
          data-testid="tvd-subflow-menu"
          style={{ left: subflowMenu.anchorX, top: subflowMenu.anchorY }}
          onKeyDown={(e) => {
            if (e.key === 'Escape') {
              e.preventDefault();
              e.stopPropagation();
              const trigger = subflowMenu.triggerEl;
              if (onCloseSubflowMenu) onCloseSubflowMenu();
              try { trigger?.focus?.(); } catch { /* noop */ }
              return;
            }
            if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
              e.preventDefault();
              const options = [...(menuRef.current?.querySelectorAll('[role="menuitem"]') || [])];
              if (!options.length) return;
              const cur = options.indexOf(document.activeElement);
              const next = e.key === 'ArrowDown'
                ? (cur + 1) % options.length
                : (cur - 1 + options.length) % options.length;
              options[next].focus();
            }
          }}
        >
          <div className="tvd-subflow-menu-head">
            <span>{subflowMenu.nodeLabel} · {phrase('子流程实例（{0}）', [subflowMenu.runs.length])}</span>
          </div>
          {subflowMenu.runs.map((run) => (
            <button
              key={run.spanId}
              type="button"
              role="menuitem"
              className={`tvd-subflow-option${run.hasError ? ' is-err' : ''}`}
              data-testid="tvd-subflow-option"
              data-run-span-id={run.spanId}
              data-run-id={run.runId || undefined}
              onClick={() => {
                if (onDrillIntoRun) onDrillIntoRun(run.spanId);
                else onSelect(run.spanId);
              }}
            >
              <span className="tvd-subflow-opt-main">
                <span className="tvd-subflow-opt-idx">#{run.instanceIndex}</span>
                <span className="tvd-subflow-opt-name">{run.label}</span>
              </span>
              <span className="tvd-subflow-opt-meta">
                <span className={`tvd-subflow-opt-status${run.hasError ? ' err' : ' ok'}`}>
                  {run.hasError ? phrase('失败') : phrase('成功')}
                </span>
                <span className="tvd-subflow-opt-dur">
                  {run.durationMs != null ? fmtD(run.durationMs) : '—'}
                </span>
                {run.runId && (
                  <span className="tvd-subflow-opt-id" title={run.runId}>
                    {run.runId.length > 14 ? `…${run.runId.slice(-10)}` : run.runId}
                  </span>
                )}
              </span>
            </button>
          ))}
        </div>
      )}
      {items.length >= 8 && (
        <div className="tvd-gminimap" data-testid="tvd-gminimap">
          <button
            type="button"
            className="tvd-gminimap-toggle"
            onClick={() => setMinimapOpen((v) => !v)}
            title={minimapOpen ? phrase('收起小地图') : phrase('展开小地图')}
          >
            {minimapOpen ? phrase('小地图 ▾') : phrase('小地图 ▸')}
          </button>
          {minimapOpen && (() => {
            const mmW = 168;
            const mmH = Math.max(64, Math.min(110, Math.round((vbH / Math.max(1, vbW)) * mmW)));
            const scale = Math.min(mmW / Math.max(1, vbW), mmH / Math.max(1, vbH));
            const offX = (mmW - vbW * scale) / 2;
            const offY = (mmH - vbH * scale) / 2;
            const onMiniClick = (e) => {
              const el = scrollRef && scrollRef.current;
              if (!el) return;
              const rect = e.currentTarget.getBoundingClientRect();
              const gx = (e.clientX - rect.left - offX) / scale + minX;
              const gy = (e.clientY - rect.top - offY) / scale + minY;
              el.scrollLeft = Math.max(0, (gx - minX) * zoom - el.clientWidth / 2);
              el.scrollTop = Math.max(0, (gy - minY) * zoom - el.clientHeight / 2);
            };
            const vpW = vpRect.cw > 0 ? Math.min(vbW, vpRect.cw / Math.max(0.1, zoom)) : vbW;
            const vpH = vpRect.ch > 0 ? Math.min(vbH, vpRect.ch / Math.max(0.1, zoom)) : vbH;
            const vpX = offX + (vpRect.sl / Math.max(0.1, zoom)) * scale;
            const vpY = offY + (vpRect.st / Math.max(0.1, zoom)) * scale;
            return (
              <svg
                className="tvd-gminimap-svg"
                width={mmW}
                height={mmH}
                onClick={onMiniClick}
                role="presentation"
              >
                {items.map((it) => (
                  <rect
                    key={`mm-${it.idx}`}
                    x={offX + (it.x - minX) * scale}
                    y={offY + (it.y - minY) * scale}
                    width={Math.max(4, nodeWidth * scale)}
                    height={Math.max(3, NODE_H * scale)}
                    rx="1.5"
                    fill={it.isFoldedCluster ? '#faad14' : it.executed === false ? '#d9d9d9' : '#1c3d6e'}
                    opacity={it.executed === false && !it.isFoldedCluster ? 0.75 : 0.92}
                  />
                ))}
                <rect
                  className="tvd-gminimap-vp"
                  x={Math.max(0, vpX)}
                  y={Math.max(0, vpY)}
                  width={Math.max(10, Math.min(mmW, vpW * scale))}
                  height={Math.max(8, Math.min(mmH, vpH * scale))}
                  rx="2"
                />
              </svg>
            );
          })()}
        </div>
      )}
    </div>
    </>
  );
}

function renderSatellite({ it, llm, i, box, trips, attach, tvd, hidden, itemHidden, onSelect, onHoverSpan, stub }) {
  const k = TVD_KIND[llm.type] || TVD_KIND.llm;
  const satHidden = itemHidden(it) || hidden.has(llm.type);
  const label = llm.type === 'llm' ? llm.model || llm.name : llm.name;
  const llmDur = displayDuration(llm, tvd);
  const role = llm.attributes?.['ai.model.role'] === 'control'
    ? [phrase('中控'), llm.attributes['ai.control.layer']].filter(Boolean).join(' ') : phrase(k.label);
  const llmSub = `${role} · ${fmtD(llmDur)}`;
  return (
    <g
      key={`llm-${llm.id}`}
      className={`g-node gnodedata${satHidden ? ' legend-hide' : ''}`}
      data-kind={llm.type}
      data-span-id={llm.id}
      data-llm-branch="true"
      data-llm-attach={stub ? 'stub' : attach.mode}
      data-llm-side={attach.side}
      data-llm={`${it.idx}-${i}`}
      role="button"
      tabIndex={0}
      aria-label={`${phrase(k.label)} ${label}`}
      onClick={() => onSelect(llm.id)}
      onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') onSelect(llm.id); }}
      onMouseEnter={(e) => onHoverSpan(llm, e)}
      onMouseLeave={() => onHoverSpan(null)}
    >
      {trips.map((d, ti) => (
        <path key={ti} className="g-edge g-edge-llm" d={d} markerEnd="url(#tvdarr-llm)" />
      ))}
      <rect className="g-box" x={box.x} y={box.y} width={box.w} height={box.h} rx="8" stroke={k.c} style={{ fill: '#fff' }} />
      <text className="g-nlabel" x={box.x + 8} y={box.y + 16}>{fitText(label, box.w - 16, 12)}</text>
      <text className="g-nsub" x={box.x + 8} y={box.y + 28} fill={k.c}>{fitText(llmSub, box.w - 16, 10.5)}</text>
    </g>
  );
}

function llmRoundTripPaths(parent, box, attach, index) {
  if (attach.mode === 'side') {
    const left = attach.side === 'left';
    const x = left ? parent.x : parent.x + NODE_W;
    const tip = left ? box.x + box.w : box.x;
    const gap = (tip - x) / 3;
    const y = parent.y + NODE_H / 2;
    const mid = box.y + box.h / 2;
    if (!index) {
      return [
        `M ${x},${y - 8} L ${tip},${mid - 8}`,
        `M ${tip},${mid + 8} L ${x},${y + 8}`,
      ];
    }
    return [
      `M ${x},${y - 8} L ${x + gap},${y - 8} L ${x + gap},${mid - 8} L ${tip},${mid - 8}`,
      `M ${tip},${mid + 8} L ${tip - gap},${mid + 8} L ${tip - gap},${y + 8} L ${x},${y + 8}`,
    ];
  }
  const y = parent.y + (parent.h || NODE_H);
  const cx = parent.x + (parent.w || NODE_W) / 2;
  if (!index) {
    return [
      `M ${cx - 10},${y} L ${cx - 10},${box.y}`,
      `M ${cx + 10},${box.y} L ${cx + 10},${y}`,
    ];
  }
  // Separate tracks outside the earlier tiles keep each round trip visible.
  const offset = 4 + index * 3;
  const left = box.x - offset;
  const right = box.x + box.w + offset;
  const mid = box.y + box.h / 2;
  const shoulder = y + 9;
  return [
    `M ${box.x + 5},${y} L ${box.x + 5},${shoulder} L ${left},${shoulder} L ${left},${mid} L ${box.x},${mid}`,
    `M ${box.x + box.w},${mid} L ${right},${mid} L ${right},${shoulder} L ${box.x + box.w - 5},${shoulder} L ${box.x + box.w - 5},${y}`,
  ];
}

function kindColor(it) {
  const key = nodeKind(it);
  if (key === 'router') return '#b8860b';
  if (key === 'layer') return '#2f54eb';
  return tvdKindMeta(key).c;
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
