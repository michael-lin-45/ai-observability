import { useI18n } from '../../i18n/I18nProvider';
import { difySourceStatus } from '../../utils/difyPresentation';
import { phrase } from '../../i18n/phrases';
import useObsDisplayOption from '../../hooks/useObsDisplayOption';
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import './drawer.css';
import {
  buildTvdTrace, parseTvdHash, buildTvdHash, errorClosure, shouldCompactTree,
  collectedSpanRecord, selectGraphRunCanvas, missingGraphDefinitionRequests,
} from './tvdModel';
import { fetchGraphDefinition } from '../../api/client';
import { getObsRedactUserData } from '../../lib/obsSettings';
import { openTraceLogs } from '../../utils/nav';
import { useOptionalAuth } from '../../security/AuthContext';
import { hasPermissions } from '../../security/permissionModel';
import { TVD_KIND_GROUPS, tvdKindKeys, tvdKindMeta, ic, fmtD } from './tvdTokens';
import WaterfallView, { computeKindHidden, computeDimSets, computeSlowMarks, hoverCardModel, spanMatchesSearch } from './WaterfallView';
import GraphRunView, { GRAPH_ZOOM_DEFAULT } from './GraphRunView';
import InspectorPanel from './InspectorPanel';
import {
  MODEL_KIND_META as AUX_MODEL_KIND_META,
  formatCoverage as formatAuxCoverage,
  formatDurationMs as formatAuxDurationMs,
  formatModelScale as formatAuxModelScale,
  formatUsageCount as formatAuxUsageCount,
} from '../AuxModelSummarySection';

/**
 * TraceDetailDrawer — Trace 详情全屏抽屉（TVD / TraceDetailV4，规格 v2.0）
 *
 * 骨架（§3.1）：tvd-head（56px 深海军蓝）+ tvd-toolbar + tvd-main（左视图 + 中缝 + Inspector）
 * 全局交互合同（§7）：单一 Inspector 入口、ESC 分层、hash 深链、焦点陷阱、window.TVD 对外 API。
 *
 * Props:
 * - trace: fetchTraceDetail 的详情对象（SpanNodeVO 树）
 * - traces: 当前列表页的 Trace 行（上一条/下一条的回退数据源）
 * - visible: boolean
 * - onClose: () => void
 * - onNavigate: (trace) => void 跳到列表相邻条（无跨页能力时的回退）
 * - navCanPrev / navCanNext / onNavigateAdjacent: 父页跨页导航（有则覆盖列表下标）
 */

const LAYOUT_KEY = 'tvd.layout';
const PANE_MIN = 24;
const PANE_MAX = 78;
const STD_PANE = 60;
const LEAN_PANE = 38;

function loadLayout() {
  try {
    const raw = JSON.parse(localStorage.getItem(LAYOUT_KEY) || '{}');
    return {
      pane: Number.isFinite(raw.pane) ? Math.min(PANE_MAX, Math.max(PANE_MIN, raw.pane)) : STD_PANE,
      preset: raw.preset === 'lean' ? 'lean' : 'std',
    };
  } catch (e) {
    return { pane: STD_PANE, preset: 'std' };
  }
}

export default function TraceDetailDrawer({
  trace, traces, visible, onClose, onNavigate,
  navCanPrev, navCanNext, onNavigateAdjacent, graphExportAccess, navigating = false,
}) {
  const { locale } = useI18n();
  const auth = useOptionalAuth();
  const canViewLogs = auth ? hasPermissions(auth.user, 'OBS_LOG_READ') : true;
  const [redactUserData, setRedactUserData] = useState(getObsRedactUserData);
  useEffect(() => {
    const onRedact = () => setRedactUserData(getObsRedactUserData());
    window.addEventListener('obs-redact-changed', onRedact);
    return () => window.removeEventListener('obs-redact-changed', onRedact);
  }, []);
  const [fetchedGraphDefs, setFetchedGraphDefs] = useState({});
  const inFlightDefKeysRef = useRef(new Set());
  const activeDefTraceIdRef = useRef(null);
  const showDiagnostics = useObsDisplayOption('showDiagnostics');
  const tvd = useMemo(
    () => (trace ? buildTvdTrace(trace, { redactUserData, graphDefinitions: fetchedGraphDefs }) : null),
    [trace, redactUserData, fetchedGraphDefs, locale],
  );

  const [view, setView] = useState('wf');
  const [selectedId, setSelectedId] = useState(null);
  const [locateNote, setLocateNote] = useState('');
  const [activeTab, setActiveTab] = useState('in');
  const [curRound, setCurRound] = useState(0);
  const [expanded, setExpanded] = useState(null); // Set，初始化于 tvd 就绪后
  const [collapseAll, setCollapseAll] = useState(false);
  const [q, setQ] = useState('');
  const [kindFilter, setKindFilter] = useState(null); // Set<type>，默认全选
  const [objMenuOpen, setObjMenuOpen] = useState(false);
  const [dispMenuOpen, setDispMenuOpen] = useState(false);
  const [errorOnly, setErrorOnly] = useState(false);
  const [criticalOnly, setCriticalOnly] = useState(false);
  const [slowMark, setSlowMark] = useState(false);
  const [preset, setPreset] = useState('std');
  const [pane, setPane] = useState(STD_PANE);
  const graphColorMode = 'status';
  // 运行视图设置（11-开发设计 §13）：GraphRunView 随 TAB 切换卸载，状态由抽屉持有 → 单次详情会话内切 TAB 不丢
  const [callMode, setCallMode] = useState('business');
  const [graphExecutedOnly, setGraphExecutedOnly] = useState(false); // 默认显示完整业务定义
  const [graphZoom, setGraphZoom] = useState(GRAPH_ZOOM_DEFAULT);
  const [graphUserZoomed, setGraphUserZoomed] = useState(false);
  const handleGraphZoom = useCallback((next, user) => {
    if (user) setGraphUserZoomed(true);
    setGraphZoom(next);
  }, []);
  // P0-4 业务步骤过滤（隐藏 HTTP/DB 系统噪声）
  const [gatewayDetails, setGatewayDetails] = useState(false);
  const [businessFilterOn, setBusinessFilterOn] = useState(true);
  // C-2 循环组默认折叠（保存展开的 grp key）
  const [loopExpanded, setLoopExpanded] = useState(new Set());
  const [auxPanelOpen, setAuxPanelOpen] = useState(false);
  const [compact, setCompact] = useState(false);
  const [readerText, setReaderText] = useState(null);
  const [readerTurns, setReaderTurns] = useState(null);
  const [readerTitle, setReaderTitle] = useState('单条内容全屏阅读');
  const [readerOpen, setReaderOpen] = useState(false);
  const [readerCopied, setReaderCopied] = useState(false);
  const readerCopiedTimer = useRef(null);
  const closeReader = () => {
    setReaderOpen(false);
    setReaderText(null);
    setReaderTurns(null);
  };
  const openReader = (payload) => {
    if (payload && typeof payload === 'object' && payload.kind === 'table') {
      setReaderTurns(payload.turns || []);
      setReaderTitle(payload.title || '历史对话（USER / ASSISTANT）');
      setReaderText((payload.turns || []).map((t) => `第 ${t.n} 轮\n问：${t.q ? t.q.text : ''}\n答：${t.a ? t.a.text : ''}`).join('\n\n'));
    } else {
      setReaderTurns(null);
      setReaderTitle('单条内容全屏阅读');
      setReaderText(typeof payload === 'string' ? payload : String(payload || ''));
    }
    setReaderCopied(false);
    setReaderOpen(true);
  };
  const copyReaderText = () => {
    const text = readerText || '';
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
      if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).catch(fallback);
      else fallback();
    } catch (e) { fallback(); }
    setReaderCopied(true);
    clearTimeout(readerCopiedTimer.current);
    readerCopiedTimer.current = setTimeout(() => setReaderCopied(false), 900);
  };
  const [hover, setHover] = useState(null); // {span, x, y}
  const hoverTimer = useRef(null);
  const closeBtnRef = useRef(null);
  const restoreFocusRef = useRef(null);
  const dragState = useRef(null);
  const graphViewportRef = useRef(null);
  const navStackRef = useRef([]);
  const [pendingRestore, setPendingRestore] = useState(null);
  const updateNavStack = useCallback((next) => {
    navStackRef.current = next;
  }, []);
  // 打开后的首次 hash 同步标记（replaceState，避免污染浏览历史）
  const firstHashSync = useRef(false);
  const openedTraceRef = useRef(null);

  // 布局恢复（localStorage tvd.layout）
  useEffect(() => {
    const l = loadLayout();
    setPane(l.pane);
    setPreset(l.preset);
  }, []);

  // 打开/切换 trace：重置选中与视图（深链恢复优先）
  useEffect(() => {
    if (!visible || !tvd) {
      openedTraceRef.current = null;
      activeDefTraceIdRef.current = null;
      inFlightDefKeysRef.current.clear();
      setFetchedGraphDefs((prev) => (Object.keys(prev).length === 0 ? prev : {}));
      updateNavStack([]);
      setPendingRestore(null);
      return;
    }
    const previous = openedTraceRef.current;
    if (previous?.traceId === tvd.traceId && previous.redactUserData === redactUserData) return;
    openedTraceRef.current = { traceId: tvd.traceId, redactUserData };
    if (previous?.traceId !== tvd.traceId) {
      activeDefTraceIdRef.current = tvd.traceId;
      inFlightDefKeysRef.current.clear();
      setFetchedGraphDefs((prev) => (Object.keys(prev).length === 0 ? prev : {}));
      updateNavStack([]);
      setPendingRestore(null);
    }
    restoreFocusRef.current = document.activeElement;
    const st = parseTvdHash(window.location.hash);
    const nextView = st.view === 'graph' ? 'graph' : 'wf';
    const collectedIds = new Set((tvd.collectedSpans || []).map((s) => s.spanId));
    const requestedSpan = st.trace === tvd.traceId ? st.sel : null;
    const hasRequestedSpan = requestedSpan && (tvd.byId.has(requestedSpan) || collectedIds.has(requestedSpan));
    const nextSel = hasRequestedSpan ? requestedSpan : (nextView === 'graph' && tvd.workflowOwnerId) || tvd.rootId;
    setLocateNote(requestedSpan && !hasRequestedSpan ? '此 Trace 未采集所请求的 Span' : '');
    setView(nextView);
    setSelectedId(nextSel);
    setGatewayDetails(tvd.byId.get(requestedSpan)?.type === 'gateway');
    setActiveTab(tvd.difyWorkflow ? 'mt' : 'in');
    setCurRound(0);
    setExpanded(new Set(tvd.spans.filter((sp) => sp.children.length > 0).map((sp) => sp.id)));
    setCollapseAll(false);
    setKindFilter(new Set(tvdKindKeys(tvd.difyWorkflow)));
    setQ('');
    setErrorOnly(false);
    setCriticalOnly(false);
    setSlowMark(false);
    setReaderOpen(false);
    setReaderText(null);
    setReaderTurns(null);
    setLoopExpanded(new Set());
    setAuxPanelOpen(false);
    // 运行视图设置恢复默认（会话边界：换 trace / 重开抽屉；切 TAB 不在此列）
    setCallMode('business');
    setGraphExecutedOnly(false);
    setGraphZoom(GRAPH_ZOOM_DEFAULT);
    setGraphUserZoomed(false);
    // 焦点落关闭按钮（§7.2 无障碍）
    setTimeout(() => { if (closeBtnRef.current) closeBtnRef.current.focus(); }, 0);
    // 仅在数据就绪（有 span）时改写 hash：详情异步到达前的首渲染会把深链 sel 抹掉
    if (tvd.spans.length > 0 && (st.sel || st.view)) {
      // 打开属程序性恢复 → replaceState（§7.3），避免抽屉开合污染浏览历史
      syncHash(true, tvd.traceId, nextView, nextSel || tvd.rootId);
      firstHashSync.current = true;
    }
  }, [visible, tvd, redactUserData]);

  const missingDefRequests = useMemo(
    () => (visible && tvd ? missingGraphDefinitionRequests(tvd) : []),
    [visible, tvd],
  );
  const missingDefSignature = missingDefRequests.map((r) => r.key).sort().join('|');
  useEffect(() => {
    if (!visible || !tvd?.traceId) return undefined;
    const currentTraceId = tvd.traceId;
    activeDefTraceIdRef.current = currentTraceId;
    const pending = missingDefRequests.filter((req) => (
      !Object.prototype.hasOwnProperty.call(fetchedGraphDefs, req.key)
      && !inFlightDefKeysRef.current.has(req.key)
    ));
    if (!pending.length) return undefined;
    pending.forEach((req) => inFlightDefKeysRef.current.add(req.key));
    setFetchedGraphDefs((prev) => {
      const next = { ...prev };
      let changed = false;
      for (const req of pending) {
        if (!Object.prototype.hasOwnProperty.call(next, req.key)) {
          next[req.key] = {
            status: 'loading',
            systemKey: req.systemKey,
            graphId: req.graphId,
            contentHash: req.contentHash,
          };
          changed = true;
        }
      }
      return changed ? next : prev;
    });
    pending.forEach((req) => {
      fetchGraphDefinition({
        systemKey: req.systemKey,
        graphId: req.graphId,
        contentHash: req.contentHash,
      })
        .then((data) => {
          inFlightDefKeysRef.current.delete(req.key);
          if (activeDefTraceIdRef.current !== currentTraceId) return;
          if (!data || typeof data.definitionJson !== 'string') {
            setFetchedGraphDefs((prev) => ({
              ...prev,
              [req.key]: {
                status: 'missing',
                systemKey: req.systemKey,
                graphId: req.graphId,
                contentHash: req.contentHash,
                reason: 'GRAPH_DEFINITION_NOT_FOUND',
              },
            }));
            return;
          }
          if (data.systemKey !== req.systemKey || data.graphId !== req.graphId || data.contentHash !== req.contentHash) {
            setFetchedGraphDefs((prev) => ({
              ...prev,
              [req.key]: {
                status: 'error',
                systemKey: req.systemKey,
                graphId: req.graphId,
                contentHash: req.contentHash,
                error: 'DEFINITION_IDENTITY_MISMATCH',
              },
            }));
            return;
          }
          setFetchedGraphDefs((prev) => ({
            ...prev,
            [req.key]: { ...data, status: 'ready' },
          }));
        })
        .catch((err) => {
          inFlightDefKeysRef.current.delete(req.key);
          if (activeDefTraceIdRef.current !== currentTraceId) return;
          if (err?.name === 'CanceledError' || err?.name === 'AbortError') return;
          const status = err?.response?.status;
          setFetchedGraphDefs((prev) => ({
            ...prev,
            [req.key]: status === 404
              ? {
                status: 'missing',
                systemKey: req.systemKey,
                graphId: req.graphId,
                contentHash: req.contentHash,
                reason: 'GRAPH_DEFINITION_NOT_FOUND',
              }
              : {
                status: 'error',
                systemKey: req.systemKey,
                graphId: req.graphId,
                contentHash: req.contentHash,
                error: err?.message || 'FETCH_ERROR',
              },
          }));
        });
    });
    return undefined;
  }, [visible, tvd?.traceId, missingDefSignature, fetchedGraphDefs]); // eslint-disable-line react-hooks/exhaustive-deps

  const collectedIndex = useMemo(() => {
    const map = new Map();
    for (const raw of tvd?.collectedSpans || []) {
      const rec = collectedSpanRecord(raw, tvd);
      if (rec) map.set(rec.id, rec);
    }
    return map;
  }, [tvd]);
  const selectedSpan = tvd && selectedId ? (tvd.byId.get(selectedId) || collectedIndex.get(selectedId) || null) : null;
  const graphCanvasTvd = useMemo(() => selectGraphRunCanvas(tvd, selectedId), [tvd, selectedId]);
  const rootSpan = tvd && tvd.rootId ? tvd.byId.get(tvd.rootId) : null;
  const inspectorSpan = selectedSpan || null;

  /* ── 深链（§7.3） ── */
  const syncHash = useCallback((replace, traceId, v, sel) => {
    if (typeof window === 'undefined') return;
    const hash = buildTvdHash(traceId, v, sel);
    try {
      const url = `${window.location.pathname}${window.location.search}${hash}`;
      if (replace) window.history.replaceState(null, '', url);
      else window.history.pushState(null, '', url);
    } catch (e) { /* jsdom/历史 API 异常静默 */ }
  }, []);

  useEffect(() => {
    if (!visible || !tvd) return;
    // 数据未就绪（详情异步到达前的首渲染）不改写 hash，防止深链 sel 丢失
    if (tvd.spans.length === 0) return;
    // 打开后的首次同步由 open effect 以 replaceState 完成，这里跳过；
    // 之后的视图/选中变化为用户主动操作 → pushState 产生历史记录（§7.3）
    if (firstHashSync.current) {
      firstHashSync.current = false;
      return;
    }
    syncHash(false, tvd.traceId, view, selectedId || tvd.rootId);
  }, [view, selectedId]); // eslint-disable-line react-hooks/exhaustive-deps

  const onPopState = useCallback(() => {
    if (!tvd) return;
    const st = parseTvdHash(window.location.hash);
    if (!st.trace) { onClose(); return; }
    if (st.trace === tvd.traceId) {
      setView(st.view);
      if (st.sel && tvd.byId.has(st.sel)) setSelectedId(st.sel);
    }
  }, [tvd, onClose]);

  useEffect(() => {
    if (!visible) return;
    window.addEventListener('popstate', onPopState);
    return () => window.removeEventListener('popstate', onPopState);
  }, [visible, onPopState]);

  /* ── 布局持久化（§3.5） ── */
  const persistLayout = (nextPane, nextPreset) => {
    try {
      localStorage.setItem(LAYOUT_KEY, JSON.stringify({ pane: nextPane, preset: nextPreset }));
    } catch (e) { /* 私隐模式静默 */ }
  };

  const setPresetBoth = (p) => {
    // std：左栏 60%；lean：缩左栏，把瀑布图腾出的空间给右侧详情
    const nextPane = p === 'lean' ? LEAN_PANE : STD_PANE;
    setPreset(p);
    setPane(nextPane);
    persistLayout(nextPane, p);
  };

  /* ── 中缝拖拽（§3.4 钳位 24%–78%） ── */
  const onResizerDown = (e) => {
    const mainEl = e.currentTarget.parentElement;
    dragState.current = { mainEl, rect: mainEl.getBoundingClientRect() };
    e.currentTarget.setPointerCapture && e.currentTarget.setPointerCapture(e.pointerId);
  };
  const onResizerMove = (e) => {
    if (!dragState.current) return;
    const { rect } = dragState.current;
    const pctNow = ((e.clientX - rect.left) / rect.width) * 100;
    setPane(Math.min(PANE_MAX, Math.max(PANE_MIN, pctNow)));
  };
  const onResizerUp = () => {
    if (!dragState.current) return;
    dragState.current = null;
    setPane((p) => { persistLayout(p, preset); return p; });
  };

  /* ── 对象筛选 / 诊断开关 / 搜索 → 可见集合 ── */
  const errClosure = useMemo(
    () => (tvd && errorOnly ? errorClosure(tvd) : null),
    [tvd, errorOnly],
  );
  const criticalSet = useMemo(() => {
    if (!tvd || !criticalOnly) return null;
    // 关键路径：从 ROOT 到最慢叶子的链（真实数据无 CP 预计算，按最慢叶子推导）
    const sorted = [...tvd.spans].sort((a, b) => b.d - a.d);
    const keep = new Set();
    if (sorted.length > 0) {
      let cur = sorted[0];
      while (cur) { keep.add(cur.id); cur = cur.parentId ? tvd.byId.get(cur.parentId) : null; }
    }
    return keep;
  }, [tvd, criticalOnly]);

  // 行隐藏集合（对象筛选 + 业务步骤过滤；demo kind-hidden 逐行语义）
  const hiddenSet = useMemo(() => {
    if (!tvd) return new Set();
    return computeKindHidden(tvd, kindFilter || new Set(tvdKindKeys(tvd.difyWorkflow)), businessFilterOn, gatewayDetails);
  }, [tvd, kindFilter, businessFilterOn, gatewayDetails]);

  // 灰显分层（demo applyDim）：仅看错误=dim；关键路径/搜索=half
  const { dim: dimSet, half: halfSet } = useMemo(() => {
    if (!tvd) return { dim: new Set(), half: new Set() };
    return computeDimSets(tvd, new Set(tvd.spans.map((sp) => sp.id)), {
      errorClosureSet: errClosure,
      criticalSet,
      q,
    });
  }, [tvd, errClosure, criticalSet, q]);

  const slowMarks = useMemo(
    () => (tvd ? computeSlowMarks(tvd, slowMark) : { rankOf: new Map(), aggCount: new Map(), dim: new Set() }),
    [tvd, slowMark],
  );

  /* ── 搜索 Enter 循环命中（§7.5） ── */
  const matchSeq = useMemo(
    () => (tvd && q.trim() ? tvd.spans.filter(sp => !hiddenSet.has(sp.id) && spanMatchesSearch(sp, q)).map(sp => sp.id) : []),
    [tvd, q, hiddenSet],
  );
  const matchCursor = useRef(-1);
  useEffect(() => { matchCursor.current = -1; }, [matchSeq]);
  const onSearchKey = (e) => {
    if (e.key !== 'Enter' || matchSeq.length === 0) return;
    e.preventDefault();
    matchCursor.current = e.shiftKey
      ? (matchCursor.current < 0 ? matchSeq.length - 1 : (matchCursor.current - 1 + matchSeq.length) % matchSeq.length)
      : (matchCursor.current + 1) % matchSeq.length;
    const id = matchSeq[matchCursor.current];
    select(id);
    if (view === 'wf') {
      setExpanded((previous) => {
        const next = new Set(previous || []);
        let span = tvd.byId.get(id);
        while (span?.parentId) {
          next.add(span.parentId);
          span = tvd.byId.get(span.parentId);
        }
        return next;
      });
    }
  };

  /* ── 选中（§7.1 单一入口） ── */
  const select = useCallback((id) => {
    if (!tvd || !id || (!tvd.byId.has(id) && !collectedIndex.has(id))) return;
    setLocateNote('');
    setSelectedId(id);
    setCurRound(0);
    setHover(null);
    const picked = tvd.byId.get(id);
    if (picked && (picked.type === 'llm' || picked.type === 'embedding')) {
      setActiveTab('in');
    }
  }, [tvd, collectedIndex]);

  const handleDrillIntoRun = useCallback((targetRunSpanId) => {
    if (!tvd || !targetRunSpanId || !tvd.byId.has(targetRunSpanId)) return;
    const currentRunSpanId = graphCanvasTvd?.rootRunSpanId || graphCanvasTvd?.rootId || tvd.rootId || null;
    if (currentRunSpanId && currentRunSpanId !== targetRunSpanId) {
      const vp = graphViewportRef.current?.getSnapshot?.() || { scrollLeft: 0, scrollTop: 0, playbackStep: -1 };
      const snapshot = {
        canvasRunSpanId: currentRunSpanId,
        selectedId,
        zoom: graphZoom,
        userZoomed: graphUserZoomed,
        scrollLeft: vp.scrollLeft || 0,
        scrollTop: vp.scrollTop || 0,
        playbackStep: typeof vp.playbackStep === 'number' ? vp.playbackStep : -1,
      };
      updateNavStack([...navStackRef.current, snapshot]);
    }
    setPendingRestore(null);
    setGraphUserZoomed(false);
    setGraphZoom(GRAPH_ZOOM_DEFAULT);
    select(targetRunSpanId);
  }, [tvd, graphCanvasTvd, selectedId, graphZoom, graphUserZoomed, updateNavStack, select]);

  const handleNavigateRun = useCallback((targetRunSpanId) => {
    if (!tvd || !targetRunSpanId) return;
    const stack = navStackRef.current;
    const idx = stack.findIndex((entry) => entry.canvasRunSpanId === targetRunSpanId);
    if (idx >= 0) {
      const snapshot = stack[idx];
      updateNavStack(stack.slice(0, idx));
      setGraphZoom(snapshot.zoom);
      setGraphUserZoomed(snapshot.userZoomed);
      setPendingRestore({
        canvasRunSpanId: snapshot.canvasRunSpanId,
        scrollLeft: snapshot.scrollLeft || 0,
        scrollTop: snapshot.scrollTop || 0,
        playbackStep: typeof snapshot.playbackStep === 'number' ? snapshot.playbackStep : -1,
      });
      select(snapshot.selectedId || targetRunSpanId);
      return;
    }
    if (stack.length > 0) updateNavStack([]);
    setPendingRestore(null);
    select(targetRunSpanId);
  }, [tvd, updateNavStack, select]);

  const handleRestoredViewport = useCallback(() => {
    setPendingRestore(null);
  }, []);

  const locateInWaterfall = useCallback(() => {
    if (!selectedId) return;
    if (!tvd?.byId.has(selectedId)) {
      setLocateNote('瀑布中无此节点');
      return;
    }
    setLocateNote('');
    setView('wf');
    const target = tvd.byId.get(selectedId);
    if (target?.type === 'gateway') setGatewayDetails(true);
    if (target?.type === 'http' || target?.type === 'db') setBusinessFilterOn(false);
    // 展开祖先链
    setExpanded((prev) => {
      const next = new Set(prev || []);
      let cur = tvd.byId.get(selectedId);
      while (cur && cur.parentId) { next.add(cur.parentId); cur = tvd.byId.get(cur.parentId); }
      return next;
    });
  }, [tvd, selectedId]);

  const jumpToAuxSpan = useCallback((targetId) => {
    if (!targetId || !tvd) return;
    if (tvd.byId.has(targetId)) {
      select(targetId);
      setView('wf');
      setExpanded((prev) => {
        const next = new Set(prev || []);
        let cur = tvd.byId.get(targetId);
        while (cur && cur.parentId) { next.add(cur.parentId); cur = tvd.byId.get(cur.parentId); }
        return next;
      });
    } else if (collectedIndex.has(targetId)) {
      select(targetId);
    }
  }, [tvd, collectedIndex, select]);

  /* ── 行键盘导航（§7.5）：↑/↓ 移动选中，← 折叠，→ 展开 ── */
  const onRowKeyDown = (e) => {
    if (!tvd) return;
    const seq = tvd.order.filter((id) => !hiddenSet.has(id));
    if (seq.length === 0) return;
    const curIdx = seq.indexOf(selectedId);
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      select(seq[Math.min(seq.length - 1, curIdx + 1)]);
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      select(seq[Math.max(0, curIdx - 1)]);
    } else if (e.key === 'ArrowLeft' && selectedId) {
      setExpanded((prev) => { const n = new Set(prev); n.delete(selectedId); return n; });
    } else if (e.key === 'ArrowRight' && selectedId) {
      setExpanded((prev) => { const n = new Set(prev); n.add(selectedId); return n; });
    }
  };

  const toggleNode = (id) => {
    setExpanded((prev) => {
      const next = new Set(prev || []);
      if (next.has(id)) next.delete(id); else next.add(id);
      setCollapseAll(next.size === 0);
      return next;
    });
  };

  const toggleLoop = (grp) => {
    setLoopExpanded((prev) => {
      const next = new Set(prev);
      if (next.has(grp)) next.delete(grp); else next.add(grp);
      return next;
    });
  };

  const collapseAllToggle = () => {
    if (collapseAll) {
      setExpanded(new Set(tvd.spans.filter((sp) => sp.children.length > 0).map((sp) => sp.id)));
      setCollapseAll(false);
    } else {
      setExpanded(new Set());
      setCollapseAll(true);
    }
  };

  /* ── hover 弹卡（§4.7）：300ms 延迟 + 位置钳位 ── */
  const onHoverSpan = (span, ev, foldedExits = null) => {
    clearTimeout(hoverTimer.current);
    if (!span) { setHover(null); return; }
    const x = ev.clientX;
    const y = ev.clientY;
    hoverTimer.current = setTimeout(() => setHover({ span, x, y, foldedExits }), 300);
  };

  /* ── ESC 分层关闭（§7.2）：菜单 → hover 弹卡 → readmodal → 抽屉 ── */
  useEffect(() => {
    if (!visible) return undefined;
    const onKey = (e) => {
      if (e.key !== 'Escape' || e.defaultPrevented) return;
      if (objMenuOpen) { setObjMenuOpen(false); return; }
      if (dispMenuOpen) { setDispMenuOpen(false); return; }
      if (hover) { setHover(null); return; }
      if (readerOpen) {
        closeReader();
        return;
      }
      onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [visible, objMenuOpen, dispMenuOpen, hover, readerOpen, onClose]);

  // 关闭时焦点归还（§7.2）
  const prevVisible = useRef(false);
  useEffect(() => {
    if (prevVisible.current && !visible && restoreFocusRef.current) {
      try { restoreFocusRef.current.focus(); } catch (e) { /* 元素可能已卸载 */ }
    }
    prevVisible.current = visible;
  }, [visible]);

  /* ── 对外 API（§7.4）：window.TVD ── */
  useEffect(() => {
    if (!visible) return undefined;
    const api = {
      open: (traceId, opts = {}) => {
        if (traceId && tvd && traceId !== tvd.traceId) return; // 异 trace 重载由列表页驱动
        if (opts.view) setView(opts.view);
        if (opts.sel && tvd && tvd.byId.has(opts.sel)) select(opts.sel);
      },
      close: () => onClose(),
      setView: (v) => { if (v === 'wf' || v === 'graph') setView(v); },
      select: (spanId) => select(spanId),
    };
    window.TVD = api;
    return () => { if (window.TVD === api) delete window.TVD; };
  }, [visible, tvd, select, onClose]);

  /* ── 轮次切换（§5.5）：切轮重绑定正文 ── */
  const handleRoundChange = (round) => {
    setCurRound(round);
    if (!selectedSpan || !selectedSpan.grp) return;
    const group = tvd.loopGroups.find((g) => g.key === selectedSpan.grp);
    if (group && round > 0 && group.members[round - 1]) {
      // 正文重绑定到该轮子 Span（属性页签保持组级，由 showRtabs 逻辑保证）
      setRoundBoundId(group.members[round - 1].id);
    } else {
      setRoundBoundId(null);
    }
  };
  const [roundBoundId, setRoundBoundId] = useState(null);
  const bodySpan = curRound > 0 && roundBoundId && tvd ? tvd.byId.get(roundBoundId) : selectedSpan;

  /* ── 菜单外点关闭 ── */
  const rootRef = useRef(null);
  useEffect(() => {
    if (!visible) return undefined;
    const onDown = (e) => {
      if (!rootRef.current || !rootRef.current.contains(e.target)) return;
      if (!e.target.closest('.tvd-menu-wrap')) {
        setObjMenuOpen(false);
        setDispMenuOpen(false);
      }
    };
    window.addEventListener('mousedown', onDown);
    return () => window.removeEventListener('mousedown', onDown);
  }, [visible]);

  useEffect(() => {
    if (!visible || view !== 'wf' || !tvd) {
      setCompact(false);
      return undefined;
    }
    const el = rootRef.current && rootRef.current.querySelector('.tvd-scroller');
    if (!el) return undefined;
    const apply = () => {
      setCompact(shouldCompactTree(tvd.spans.length, el.clientHeight));
    };
    apply();
    if (typeof ResizeObserver === 'undefined') return undefined;
    const ro = new ResizeObserver(apply);
    ro.observe(el);
    return () => ro.disconnect();
  }, [visible, view, tvd, expanded, collapseAll, businessFilterOn]);

  if (!visible || !trace || !tvd) return null;

  const traceErr = ['ERROR', 'FAILED', 'ERR'].includes(tvd.statusCode);
  const statusMeta = rootSpan ? {
    outcome: traceErr && !['ERROR', 'FAILED', 'ERR'].includes(String(rootSpan.outcome || '').toUpperCase())
      ? tvd.statusCode
      : String(rootSpan.outcome || tvd.statusCode).toUpperCase(),
  } : { outcome: tvd.statusCode };
  let headChipCls = ['ERROR', 'FAILED', 'ERR'].includes(statusMeta.outcome) ? 'tvd-chip-err'
    : ['WAITING_USER', 'INTERRUPTED', 'REROUTE'].includes(statusMeta.outcome) ? 'warn' : 'ok';
  let headChipLabel = headChipCls === 'tvd-chip-err' ? phrase('失败')
    : headChipCls === 'warn' ? phrase('业务中断') : phrase('已完成');
  let showHeadChip = true;
  if (trace.businessStatus != null) {
    const business = String(trace.businessStatus).toUpperCase();
    const labels = { FAILED: '业务失败', CANCELLED: '业务已取消', COMPLETED: '业务已完成', ACTIVE: '业务执行中', WAITING_USER: '业务等待用户' };
    if (labels[business]) {
      headChipLabel = phrase(labels[business]);
      headChipCls = business === 'FAILED' ? 'tvd-chip-err' : business === 'COMPLETED' ? 'ok' : 'warn';
    } else {
      showHeadChip = false;
    }
  }
  const workflowStatus = tvd.difyWorkflow ? difySourceStatus(tvd.workflowStatus) : null;
  const techStatus = String(trace.statusCode || '').toUpperCase();
  const techChipCls = ['ERROR', 'FAILED', 'ERR'].includes(techStatus) ? 'tvd-chip-err'
    : techStatus === 'OK' ? 'ok' : '';

  const traceList = Array.isArray(traces) ? traces : [];
  const navIdx = traceList.findIndex((row) => row && row.traceId === tvd.traceId);
  const parentNav = typeof onNavigateAdjacent === 'function';
  const canPrev = parentNav
    ? Boolean(navCanPrev)
    : navIdx > 0 && typeof onNavigate === 'function';
  const canNext = parentNav
    ? Boolean(navCanNext)
    : navIdx >= 0 && navIdx < traceList.length - 1 && typeof onNavigate === 'function';
  const goPrev = () => {
    if (!canPrev) return;
    if (parentNav) onNavigateAdjacent('prev');
    else onNavigate(traceList[navIdx - 1]);
  };
  const goNext = () => {
    if (!canNext) return;
    if (parentNav) onNavigateAdjacent('next');
    else onNavigate(traceList[navIdx + 1]);
  };

  const kindKeys = tvdKindKeys(tvd.difyWorkflow);
  const enabledKinds = kindFilter || new Set(kindKeys);
  const kindTotal = kindKeys.length;
  const enabledCount = [...enabledKinds].length;

  const hoverModel = hover ? hoverCardModel(hover.span, tvd) : null;
  const calls = Array.isArray(trace.auxModelCalls) ? trace.auxModelCalls : [];
  const auxCalls = [...new Map(calls.map((call, i) => [call.spanId || i, call])).values()];
  const auxSummary = trace.auxModelSummary;
  const count = (state) => auxCalls.filter(c => c.usageState === state).length;
  const auxCoverageLabel = formatAuxCoverage({
    reportedCount: count('MEASURED') + count('PARTIAL'), totalCalls: auxCalls.length,
  });

  return (
    <div
      id="traceDrawerV2"
      ref={rootRef}
      role="dialog"
      aria-modal="true"
      aria-labelledby="tvd-dialog-title"
      className={`${compact ? 'compact ' : ''}${view === 'graph' ? 'graph-mode' : ''}${inspectorSpan && view === 'graph' ? ' detail-preset' : ''}${preset === 'lean' ? ' tree-only' : ''}`.trim()}
      style={{ '--tvd-pane': `${pane}%` }}
      aria-busy={navigating}
      data-testid="trace-drawer"
      tabIndex={-1}
      onKeyDown={(e) => {
        // 焦点陷阱（§7.2）：Tab 循环于抽屉内
        if (e.key === 'Tab') {
          const focusables = rootRef.current.querySelectorAll('button, input, [tabindex]:not([tabindex="-1"])');
          if (focusables.length === 0) return;
          const list = [...focusables].filter((el) => el.offsetParent !== null || el === document.activeElement);
          if (list.length === 0) return;
          const first = list[0];
          const last = list[list.length - 1];
          if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); } else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
        }
      }}
    >
      {/* ── 头部（§3.2）：深海军蓝 + 金线 + 双指标 ── */}
      <div className="tvd-head">
        <div className="tvd-title" id="tvd-dialog-title">
          {tvd.difyWorkflow && <span className="tvd-workflow-name" title={tvd.workflowName}>{tvd.workflowName}</span>}
          <span className="tvd-title-label">{phrase('链路详情')}</span>
          <span
            className="tvd-mono"
            id="tvd-trace-id"
            data-testid="tvd-trace-id"
            title={phrase('点击复制 trace id')}
            style={{ cursor: 'pointer' }}
            onClick={() => {
              try { navigator.clipboard && navigator.clipboard.writeText(tvd.traceId); } catch (e) { /* noop */ }
            }}
          >
            {tvd.traceId}
          </span>
          {trace.systemKey && <span className="tvd-mono" aria-label={phrase('系统归属：{0}', [trace.systemKey])} title={trace.systemKey}>{trace.systemKey}</span>}
        </div>
        {workflowStatus && (
          <span className={`tvd-chip ${workflowStatus.cls}`} title={workflowStatus.raw} data-testid="tvd-workflow-status">
            {phrase('原生运行状态')} · {workflowStatus.label}
          </span>
        )}
        {showHeadChip && !tvd.difyWorkflow && <span className={`tvd-chip ${headChipCls}`} data-testid="tvd-status-chip">{headChipLabel}</span>}
        {(tvd.difyWorkflow || trace.businessStatus != null) && (
          <span
            className={`tvd-chip${techChipCls ? ` ${techChipCls}` : ''}`}
            data-testid="tvd-technical-status"
          >
            {phrase('技术状态')} {techStatus && (!tvd.difyWorkflow || techStatus !== 'UNSET') ? techStatus : phrase('未提供')}
          </span>
        )}
        {trace.telemetryCompleteness === 'PARTIAL' && <span className="tvd-chip warn" data-testid="tvd-completeness">{phrase('部分链路：缺少 {0} 个父Span', [trace.missingParentCount || 0])}</span>}
        {navigating && <span className="tvd-chip" role="status">{phrase('链路详情加载中')}</span>}
        <div className="tvd-stats" id="tvd-stats" aria-label={phrase('Trace 核心指标')}>
          <span className="tvd-primary-fact" data-testid="tvd-stat-total">
            <span dangerouslySetInnerHTML={ic('clock')} />
            <span className="tvd-pf-label">{phrase(tvd.difyWorkflow ? '全链路耗时'
              : trace.durationReason === 'BUSINESS_ENVELOPE' ? '业务网络时长' : 'E2E 总耗时')}</span>
            <b title={trace.durationReason || undefined}>{tvd.totalDurationMs == null ? phrase('不可用') : fmtD(tvd.totalDurationMs)}</b>
          </span>
          {tvd.difyWorkflow ? (
            <>
              <span className="tvd-primary-fact emphasis" data-testid="tvd-stat-dify-ttft">
                <span dangerouslySetInnerHTML={ic('zap')} />
                <span className="tvd-pf-label">{phrase('模型首 Token 时延')}</span>
                <b>{trace.ttftMs != null ? fmtD(trace.ttftMs) : phrase('未采集')}</b>
              </span>
              <span className="tvd-primary-fact" data-testid="tvd-stat-dify-tokens">
                <span className="tvd-pf-label">{phrase('总 Token')}</span>
                <b>{trace.tokenTotal != null ? trace.tokenTotal.toLocaleString(locale) : phrase('未采集')}</b>
              </span>
            </>
          ) : (
            <span className="tvd-primary-fact emphasis" title={phrase('Agent 入口收到请求至首次返回用户')} data-testid="tvd-stat-e2e">
              <span dangerouslySetInnerHTML={ic('zap')} />
              <span className="tvd-pf-label">{phrase('E2E 首响')}</span>
              <b>{tvd.e2eFirstMs != null ? fmtD(tvd.e2eFirstMs) : '—'}</b>
            </span>
          )}
        </div>
        {trace.durationReason !== 'BUSINESS_ENVELOPE' && tvd.totalDurationMs != null && tvd.e2eFirstMs != null && tvd.e2eFirstMs > tvd.totalDurationMs && (
          <span className="tvd-chip warn" data-testid="tvd-timing-interval-mismatch">{phrase('首响超过时长区间，计时口径待核')}</span>
        )}
        <div className="tvd-head-actions">
          {canViewLogs && tvd.traceId && (
            <button
              type="button"
              className="tvd-nav"
              data-testid="tvd-view-logs"
              title={phrase('查看该 Trace 关联日志')}
              onClick={() => openTraceLogs(tvd.traceId)}
            >
              {phrase('查看日志')}
            </button>
          )}
          <div className="tvd-trace-nav" role="group" aria-label={phrase('相邻 Trace')}>
            <button
              type="button"
              className="tvd-nav"
              data-testid="tvd-prev"
              disabled={!canPrev}
              title={phrase(parentNav ? '上一条（可跨页）' : '当前列表中的上一条')}
              onClick={goPrev}
            >
              {phrase('上一条')}
            </button>
            <button
              type="button"
              className="tvd-nav"
              data-testid="tvd-next"
              disabled={!canNext}
              title={phrase(parentNav ? '下一条（可跨页）' : '当前列表中的下一条')}
              onClick={goNext}
            >
              {phrase('下一条')}
            </button>
          </div>
          <span className="tvd-hint">{phrase('ESC 关闭 · 选择结果跨视图联动')}</span>
          <button
            className="tvd-x"
            id="tvd-close"
            ref={closeBtnRef}
            type="button"
            title={phrase('关闭 (ESC)')}
            aria-label={phrase('关闭')}
            onClick={onClose}
            data-testid="tvd-close"
          >
            <span dangerouslySetInnerHTML={ic('x')} />
          </button>
        </div>
      </div>

      {/* ── 工具栏（§3.3） ── */}
      <div className="tvd-toolbar">
        <div className="tvd-viewbtns" role="tablist" aria-label={phrase('Trace 主视图')}>
          <button
            className={`tvd-vbtn${view === 'wf' ? ' on' : ''}`}
            data-v="wf"
            role="tab"
            aria-selected={view === 'wf'}
            onClick={() => setView('wf')}
            data-testid="tvd-tabwf"
          >
            {phrase('瀑布分析')}
          </button>
          <button
            className={`tvd-vbtn${view === 'graph' ? ' on' : ''}`}
            data-v="graph"
            role="tab"
            aria-selected={view === 'graph'}
            onClick={() => {
              if (tvd.workflowOwnerId && selectedId === tvd.rootId) select(tvd.workflowOwnerId);
              setView('graph');
            }}
            data-testid="tvd-tabgraph"
          >
            {phrase('运行视图')}
          </button>
        </div>
        <input
          className="tvd-search"
          id="tvd-search"
          aria-label={phrase('搜索 Span')}
          placeholder={phrase('搜索 Span、节点或模型')}
          value={q}
          onChange={(e) => setQ(e.target.value)}
          onKeyDown={onSearchKey}
          data-testid="tvd-search"
        />
        <div className="tvd-menu-wrap">
          <button
            className="tvd-menu-button"
            id="tvd-object-menu-button"
            type="button"
            aria-haspopup="dialog"
            aria-expanded={objMenuOpen}
            onClick={() => { setObjMenuOpen((v) => !v); setDispMenuOpen(false); }}
            data-testid="tvd-object-menu-button"
          >
            {enabledCount === kindTotal ? phrase('全部对象') : phrase('对象筛选 {0}/{1}', [enabledCount, kindTotal])}
          </button>
          <div className="tvd-menu" id="tvd-object-menu" role="dialog" aria-label={phrase('对象筛选')} hidden={!objMenuOpen}>
            <div className="tvd-menu-batch">
              <button type="button" id="tvd-obj-all" onClick={() => setKindFilter(new Set(kindKeys))}>{phrase('全选')}</button>
              <button type="button" id="tvd-obj-none" onClick={() => setKindFilter(new Set())}>{phrase('全不选')}</button>
            </div>
            <div id="tvd-object-groups">
              {TVD_KIND_GROUPS.map((g) => (
                <div className="tvd-menu-section" key={g.title}>
                  <div className="tvd-menu-title"><span>{phrase(g.title)}</span></div>
                  {g.kinds.filter(kind => kindKeys.includes(kind)).map((kind) => (
                    <label key={kind}>
                      <input
                        type="checkbox"
                        data-kind={kind}
                        checked={enabledKinds.has(kind)}
                        onChange={() => {
                          const next = new Set(enabledKinds);
                          if (next.has(kind)) next.delete(kind); else next.add(kind);
                          setKindFilter(next);
                        }}
                      />
                      <span>{phrase(tvdKindMeta(kind).label)}</span>
                      <span className="tvd-menu-count">{tvd.kindCounts[kind] || 0}</span>
                    </label>
                  ))}
                </div>
              ))}
            </div>
          </div>
        </div>
        <div className="tvd-menu-wrap" id="tvd-display-wrap">
          <button
            className="tvd-menu-button"
            id="tvd-display-menu-button"
            type="button"
            aria-haspopup="dialog"
            aria-expanded={dispMenuOpen}
            onClick={() => { setDispMenuOpen((v) => !v); setObjMenuOpen(false); }}
            data-testid="tvd-display-menu-button"
          >
            {phrase('显示模式')}
          </button>
          <div className="tvd-menu" id="tvd-display-menu" role="dialog" aria-label={phrase('显示模式')} hidden={!dispMenuOpen}>
            <div className="tvd-menu-section" id="tvd-menu-diagnosis">
              <div className="tvd-menu-title"><span>{phrase('诊断重点')}</span></div>
              <label>
                <input type="checkbox" id="tvd-mode-errors" checked={errorOnly} onChange={(e) => setErrorOnly(e.target.checked)} />
                {phrase('仅看错误')}
              </label>
              <label>
                <input type="checkbox" id="tvd-mode-critical" checked={criticalOnly} onChange={(e) => setCriticalOnly(e.target.checked)} />
                {phrase('关键路径')}
              </label>
              <label>
                <input type="checkbox" id="tvd-mode-slow" checked={slowMark} onChange={(e) => setSlowMark(e.target.checked)} />
                {phrase('慢调用标记（≥2s）')}
              </label>
            </div>
            <div className="tvd-menu-section">
              <div className="tvd-menu-title"><span>{phrase('显示布局')}</span></div>
              <label>
                <input type="radio" name="tvd-layout" value="std" checked={preset === 'std'} onChange={() => setPresetBoth('std')} />
                {phrase('标准视图：结构树+瀑布图+Span详情')}
              </label>
              <label>
                <input type="radio" name="tvd-layout" value="lean" checked={preset === 'lean'} onChange={() => setPresetBoth('lean')} />
                {phrase('精简视图：隐藏瀑布图')}
              </label>
            </div>
          </div>
        </div>
      </div>

      {/* ── 辅助模型调用（独立于正文 LLM，仅在有记录时渲染） ── */}
      {showDiagnostics && auxCalls.length > 0 && (
        <section className="tvd-aux-section" data-testid="tvd-aux-section" aria-label={phrase('辅助模型调用')}>
          <div className="tvd-aux-head">
            <button
              type="button"
              className="tvd-aux-toggle"
              data-testid="tvd-aux-toggle"
              aria-expanded={auxPanelOpen}
              onClick={() => setAuxPanelOpen((v) => !v)}
            >
              <span className="tvd-aux-caret">{auxPanelOpen ? '▾' : '▸'}</span>
              <strong>{phrase('辅助模型调用')}</strong>
              <span className="tvd-aux-scope" data-testid="tvd-aux-scope">{phrase('已采集调用')}</span>
              <span className="tvd-aux-meta">{phrase('{0} 次逻辑调用', [auxCalls.length])}</span>
              <span className="tvd-aux-meta" data-testid="tvd-aux-coverage">
                {phrase('辅助用量覆盖 {0}', [auxCoverageLabel])}
              </span>
              <span className="tvd-aux-meta">
                {phrase('完整 {0} · 部分 {1} · 未报 {2} · 无效 {3}', [count('MEASURED'),count('PARTIAL'),count('UNREPORTED'),count('INVALID')])}
              </span>
              <span className="tvd-aux-meta">
                {phrase('正文 {0} · 全部 {1}', [formatAuxCoverage(auxSummary?.groups?.GENERATION?.usageCoverage),formatAuxCoverage(auxSummary?.all?.usageCoverage)])}
                {auxSummary?.truncated && phrase('（已截断）')}
              </span>
            </button>
          </div>
          {auxPanelOpen && (
            <div className="tvd-aux-body" data-testid="tvd-aux-body">
              <div className="tvd-aux-scroll">
                <table className="tvd-aux-table">
                  <thead>
                    <tr>
                      <th>{phrase('类型')}</th>
                      <th>{phrase('模型 / 版本')}</th>
                      <th>{phrase('规模')}</th>
                      <th className="num">{phrase('耗时')}</th>
                      <th className="num">{phrase('尝试 / 重试')}</th>
                      <th>{phrase('结果')}</th>
                      <th>{phrase('用量与 Token')}</th>
                      <th>{phrase('定位')}</th>
                    </tr>
                  </thead>
                  <tbody>
                    {auxCalls.map((call, idx) => {
                      const kindKey = String(call?.kind || '').toUpperCase();
                      const kindMeta = AUX_MODEL_KIND_META[kindKey] || { label: kindKey || 'UNKNOWN', color: '#595959', background: '#fafafa', border: '#d9d9d9' };
                      const usageState = String(call?.usageState || '').toUpperCase();
                      const usageInvalid = usageState === 'INVALID';
                      const usageUnreported = usageState === 'UNREPORTED';
                      const hasSpan = Boolean(call?.spanId && (tvd.byId.has(call.spanId) || collectedIndex.has(call.spanId)));
                      const hasNode = Boolean(call?.nodeSpanId && call.nodeSpanId !== call.spanId && (tvd.byId.has(call.nodeSpanId) || collectedIndex.has(call.nodeSpanId)));
                      return (
                        <tr key={`${call?.spanId || 'aux'}-${idx}`} data-testid={`tvd-aux-row-${idx}`}>
                          <td>
                            <span
                              className="tvd-aux-kind"
                              style={{ color: kindMeta.color, background: kindMeta.background, borderColor: kindMeta.border }}
                            >
                              {phrase(kindMeta.label)}
                            </span>
                          </td>
                          <td className="mono">
                            {call?.model || call?.operation || '—'}
                            {call?.version ? <span className="muted"> ({call.version})</span> : null}
                          </td>
                          <td>{formatAuxModelScale(call)}</td>
                          <td className="num mono">{formatAuxDurationMs(call?.durationMs)}</td>
                          <td className="num mono">
                            {call?.attemptCount ?? 1} / {call?.retryCount ?? 0}
                            {call?.childHttpAttemptCount > 0 ? (
                              <span className="muted block">
                                HTTP {call.childHttpAttemptCount}{call.failedHttpAttemptCount > 0 ? ` (${phrase('失败')} ${call.failedHttpAttemptCount})` : ''}
                              </span>
                            ) : null}
                          </td>
                          <td>
                            <span className={call?.failed ? 'err' : call?.degradedEmpty ? 'warn' : 'ok'}>
                              {call?.outcome || call?.statusCode || '—'}
                            </span>
                            {call?.degradedEmpty ? <span className="warn tag">{phrase('降级空')}</span> : null}
                            {call?.errorCode ? <span className="err tag">{call.errorCode}</span> : null}
                          </td>
                          <td className="mono">
                            {usageInvalid ? (
                              <span className="warn" data-testid={`tvd-aux-usage-${idx}`}>{phrase('无效')}</span>
                            ) : usageUnreported ? (
                              <span className="muted" data-testid={`tvd-aux-usage-${idx}`}>{phrase('未上报')}</span>
                            ) : (
                              <span data-testid={`tvd-aux-usage-${idx}`}>
                                {formatAuxUsageCount(call?.inputTokens, usageState)}
                                {' / '}
                                {formatAuxUsageCount(call?.outputTokens, usageState)}
                                {' / '}
                                {formatAuxUsageCount(call?.totalTokens, usageState)}
                                {call?.unit ? ` ${call.unit}` : ''}
                              </span>
                            )}
                          </td>
                          <td className="links">
                            {hasSpan && (
                              <button
                                type="button"
                                className="tvd-aux-link"
                                data-testid={`tvd-aux-jump-span-${idx}`}
                                onClick={() => jumpToAuxSpan(call.spanId)}
                              >
                                {phrase('Span')}
                              </button>
                            )}
                            {hasNode && (
                              <button
                                type="button"
                                className="tvd-aux-link"
                                data-testid={`tvd-aux-jump-node-${idx}`}
                                onClick={() => jumpToAuxSpan(call.nodeSpanId)}
                              >
                                {phrase('父节点')}
                              </button>
                            )}
                            {!hasSpan && !hasNode && <span className="muted">—</span>}
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
              <div className="tvd-aux-note">
                {phrase('辅助模型独立统计，不计入正文 LLM 的 TTFT 与总 Token。')}
              </div>
            </div>
          )}
        </section>
      )}

      {/* ── 主区（§3.4）：左视图 + 中缝 + Inspector ── */}
      <div className="tvd-main">
        <div className="tvd-left" id="tvd-left">
          {view === 'wf' ? (
            <WaterfallView
              tvd={tvd}
              expanded={expanded || new Set()}
              selectedId={selectedId}
              hiddenSet={hiddenSet}
              dimSet={dimSet}
              halfSet={halfSet}
              loopExpanded={loopExpanded}
              onToggleLoop={toggleLoop}
              slowMarks={slowMarks}
              onToggle={toggleNode}
              onSelect={select}
              onRowKeyDown={onRowKeyDown}
              collapseAll={collapseAll}
              onCollapseAll={collapseAllToggle}
              onHoverSpan={onHoverSpan}
              businessFilterOn={businessFilterOn}
              gatewayDetails={gatewayDetails}
              onToggleGateway={() => setGatewayDetails(value => !value)}
              onToggleBusinessFilter={() => {
                setGatewayDetails(false);
                setBusinessFilterOn(value => !value);
              }}
            />
          ) : (
            <GraphRunView
              tvd={graphCanvasTvd || tvd}
              graphExportAccess={graphExportAccess}
              callMode={callMode}
              onCallModeChange={setCallMode}
              selectedId={selectedId}
              onSelect={select}
              onDrillIntoRun={handleDrillIntoRun}
              onNavigateRun={handleNavigateRun}
              viewportApiRef={graphViewportRef}
              pendingRestore={pendingRestore}
              onRestoredViewport={handleRestoredViewport}
              onHoverSpan={onHoverSpan}
              graphColorMode={graphColorMode}
              executedOnly={graphExecutedOnly}
              onToggleExecutedOnly={() => setGraphExecutedOnly((v) => !v)}
              zoom={graphZoom}
              userZoomed={graphUserZoomed}
              onZoomChange={handleGraphZoom}
            />
          )}
        </div>
        <div
          className="tvd-resizer"
          id="tvd-resizer"
          title={phrase('拖拽调整左右比例')}
          onPointerDown={onResizerDown}
          onPointerMove={onResizerMove}
          onPointerUp={onResizerUp}
          data-testid="tvd-resizer"
        />
        {locateNote && <div data-testid="tvd-locate-note">{phrase(locateNote)}</div>}
        <InspectorPanel
          tvd={tvd}
          span={inspectorSpan}
          bodySpanOverride={bodySpan}
          activeTab={activeTab}
          onTabChange={(tab) => {
            // 行缺失重建模式（§5.5）：属性页签无 rtabs 行，切回其它页签时全量重建语义
            setActiveTab(tab);
          }}
          curRound={curRound}
          onRoundChange={handleRoundChange}
          onLocate={locateInWaterfall}
          showLocate={view !== 'wf'}
          onOpenReader={openReader}
        />
      </div>

      {/* ── hover 弹卡（§4.7） ── */}
      {hover && hoverModel && (
        <div
          className="tvd-pop"
          id="tvd-pop"
          data-testid="tvd-hover-pop"
          style={{
            display: 'block',
            left: Math.min(hover.x + 14, (window.innerWidth || 1200) - 330),
            top: Math.min(hover.y + 12, (window.innerHeight || 800) - (hover.foldedExits?.length ? 182 : 140)),
          }}
        >
          <h4>
            <span className="tvd-kbadge" style={{ '--kind': hoverModel.kind.c, '--kind-ink': hoverModel.kind.ink, '--kind-rgb': hoverModel.kind.rgb }}>
              {phrase(hoverModel.kind.label)}
            </span>
            {' '}
            {hoverModel.name}
          </h4>
          <div className="tvd-orow"><span>{phrase('起点')}</span><span>{hoverModel.start}</span></div>
          <div className="tvd-orow"><span>{phrase('时长')}</span><span>{hoverModel.dur}{hoverModel.e2ePct ? phrase(' · 占 E2E 首响 {0}', [hoverModel.e2ePct]) : ''}</span></div>
          {hover.foldedExits?.length > 0 && (
            <div className="tvd-orow">
              <span>{phrase('可达未触发出口')}</span>
              <span style={{ overflowWrap: 'anywhere' }}>{hover.foldedExits.join('、')}</span>
            </div>
          )}
          {hoverModel.tokens && <div className="tvd-orow"><span>Tokens</span><span>{hoverModel.tokens}{hoverModel.cache ? phrase(' · 缓存 {0}', [hoverModel.cache]) : ''}</span></div>}
          {hoverModel.model && <div className="tvd-orow"><span>{phrase('模型')}</span><span>{hoverModel.model}</span></div>}
          {hoverModel.stream && hoverModel.ttft != null && (
            <div className="tvd-orow"><span>{phrase('流式')}</span><span>{phrase('首 token')} {fmtD(hoverModel.ttft)}</span></div>
          )}
          <div className="tvd-orow"><span>{phrase('拆解')}</span><span>{phrase('自身')} {hoverModel.selfT} ｜ {phrase('含子级')} {hoverModel.subT}</span></div>
        </div>
      )}

      {/* ── 全屏阅读弹层（§6.4） ── */}
      {readerOpen && (
        <div className="tvd-readmodal" id="tvd-readmodal" role="dialog" aria-modal="true" aria-labelledby="tvd-readtitle" data-testid="tvd-readmodal">
          <div className="tvd-readhead">
            <b id="tvd-readtitle">{readerTitle}</b>
            <button className="tvd-readcopy" id="tvd-readcopy" type="button" onClick={copyReaderText} data-testid="tvd-readcopy">
              {readerCopied ? phrase('已复制') : phrase('复制报文')}
            </button>
            <button
              className="tvd-x"
              id="tvd-readclose"
              type="button"
              title={phrase('关闭 (ESC)')}
              aria-label={phrase('关闭')}
              onClick={closeReader}
              data-testid="tvd-readclose"
            >
              <span dangerouslySetInnerHTML={ic('x')} />
            </button>
          </div>
          {readerTurns ? (
            <div className="tvd-readbody tvd-readbody-table" id="tvd-readbody" data-testid="tvd-read-table">
              <table className="tvd-ctx-turns">
                <thead>
                  <tr>
                    <th>轮次</th>
                    <th>问</th>
                    <th>答</th>
                  </tr>
                </thead>
                <tbody>
                  {readerTurns.map((t) => (
                    <tr key={t.n}>
                      <td className="tvd-ctx-n">第 {t.n} 轮</td>
                      <td>{t.q ? t.q.text : '—'}</td>
                      <td>{t.a ? t.a.text : '—'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : (
            <div className="tvd-readbody" id="tvd-readbody">{readerText}</div>
          )}
        </div>
      )}
    </div>
  );
}
