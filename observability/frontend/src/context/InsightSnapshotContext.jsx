import React, { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import { fetchInsightSnapshot, refreshInsightSnapshot } from '../api/client';
import {
  normalizeInsightSnapshot,
  normalizeHistoricalReferences,
  summarizeDataBacklog,
} from '../services/insightAdapters';
import AppContext from './AppContext';
import { fetchWithScopeValidation, useScopedQuery } from '../hooks/useScopedQuery';

/**
 * InsightSnapshotContext — **一次页面访问只取一份统一证据快照**，七个 Tab 共享（设计 39 §4.1 / §6 P1-4）。
 *
 * 为什么要有这一层：
 *   - 设计 §4.1 要求「同一次页面访问共享 `from/to`、目录版本/源 SHA、规则版本、快照 ID」。
 *     若七个 Tab 各自请求，会出现七套时间窗/状态处理漂移，跨指标结论无法审计。
 *   - 时间窗**唯一入口是顶栏控件**（`AppContext.timeRange`），本层只消费、不自建控件。
 *
 * 三条硬约束（均有单测钉住）：
 *   1. **业务失败绝不渲染成 0/空数据**：本接口 HTTP 恒 200、失败在 body 的 `code`；
 *      `api/client.js` 响应拦截器已在 `code!==0` 时 reject、在 `code===0` 时**解包出 `data`**，
 *      因此本层拿到的必然是 `data` 本体，失败则落入 `catch` 的 error 态。
 *      （注意：这是**前端**路径；命令行探针不经过该拦截器，必须自行按 `body.code` 判定。）
 *   2. **过期响应必须丢弃**：顶栏周期快速切换时，先发的慢响应不得覆盖后发的快响应（序号比对）。
 *   3. **非法窗口不静默**：`timeRange` 不在支持集内时回落 24h，并**在 notices 里说明回落事实**。
 */

/** 与后端 `InsightWindow.RANGES` 及 `InsightTabKey` 对齐；顶栏非法值时回落 */
export const SUPPORTED_INSIGHT_RANGES = ['30m', '1h', '6h', '24h', '7d', '30d', '90d'];
export const DEFAULT_INSIGHT_RANGE = '24h';

const InsightSnapshotContext = createContext(null);

function pickRange(candidate) {
  return SUPPORTED_INSIGHT_RANGES.includes(candidate) ? candidate : DEFAULT_INSIGHT_RANGE;
}

/**
 * @param {object}   props
 * @param {React.ReactNode} props.children
 * @param {string}  [props.range] 仅测试/特殊页显式指定；正常路径取顶栏 `timeRange`
 */
export function InsightSnapshotProvider({ children, range: rangeProp }) {
  const app = useContext(AppContext);           // 直接读 Context：无 Provider 时不抛错（便于单测与嵌入）
  const requested = rangeProp ?? app?.state?.timeRange;
  const range = pickRange(requested);
  const rangeFellBack = requested != null && requested !== range;
  // L8 §N.10.1 规则2/4 + 87 P2：按 OBS_INSIGHT_READ 解析范围，支持 all/single/subset + 跨页校验
  const {
    ready, mode, scopeParams, scopeGeneration, expectedSystems,
    expectedAccessRevision, expectedRollupRevision, selectionInvalidReason,
    validateScope, scope, isCurrent,
  } = useScopedQuery({ permissionCode: 'OBS_INSIGHT_READ' });

  const [state, setState] = useState({ status: 'loading', snapshot: null, notices: [], error: null });
  const requestSeq = useRef(0);
  const fetchAbortRef = useRef(null);

  const load = useCallback(
    async ({ refresh = false } = {}) => {
      if (!ready) {
        requestSeq.current += 1; // 使在途旧响应全部过期
        fetchAbortRef.current?.abort();
        setState({
          status: 'error',
          snapshot: null,
          notices: [],
          errorKind: mode === 'none' || mode === 'selection-required' ? 'scope' : 'scope-pending',
          error: mode === 'none'
            ? '尚未获系统授权，洞察数据查询已停用。'
            : mode === 'selection-required'
              ? (selectionInvalidReason === 'OPERATION_SCOPE_MISMATCH'
                ? '当前选中的系统包含本页无权访问的范围，请重新选择系统范围。'
                : selectionInvalidReason === 'EMPTY_ROLLUP'
                  ? '当前没有计入默认汇总的系统，请显式选择系统范围。'
                  : '当前选中的系统已不在授权范围内，请重新选择系统范围。')
              : '系统范围尚未就绪，洞察数据暂无法查询。',
        });
        return;
      }
      const seq = ++requestSeq.current;
      fetchAbortRef.current?.abort();
      const controller = new AbortController();
      fetchAbortRef.current = controller;
      setState((prev) => ({
        ...prev,
        status: prev.snapshot ? 'refreshing' : 'loading',
        error: null,
        errorKind: null,
      }));
      try {
        const queryArgs = { range, ...scopeParams, signal: controller.signal };
        if (refresh) {
          // 设计 §4.1：refresh 只重算只读快照，不返回数据本体 ⇒ 重算后再取一次
          await refreshInsightSnapshot(queryArgs);
        }
        const payload = await fetchWithScopeValidation(() => fetchInsightSnapshot(queryArgs), {
          expectedSystems,
          expectedAccessRevision,
          expectedRollupRevision,
          validate: validateScope,
          refreshScope: scope.refreshScope,
          metaOf: (value) => value,
          isCurrent: () => seq === requestSeq.current && !controller.signal.aborted && isCurrent(scopeGeneration),
        });
        if (seq !== requestSeq.current || controller.signal.aborted || !isCurrent(scopeGeneration)) {
          return; // ★ 过期响应：丢弃，不覆盖更新的结果
        }
        const snapshot = normalizeInsightSnapshot(payload);
        setState({
          status: 'ready',
          snapshot,
          readVersion: seq,
          notices: snapshot.notices || [],
          error: snapshot.ok ? null : snapshot.notices?.[0] || '统一快照数据不完整',
        });
      } catch (err) {
        if (seq !== requestSeq.current || controller.signal.aborted || !isCurrent(scopeGeneration) || err?.name === 'AbortError') {
          return; // abort 产生的取消不是业务失败
        }
        const status = err?.response?.status;
        const code = err?.response?.data?.code;
        let errorKind = 'query';
        if (status === 401 || code === 401) errorKind = 'unauthenticated';
        else if (status === 403 || code === 403) errorKind = 'forbidden';
        else if (err?.code === 'OBS_SCOPE_MISMATCH') errorKind = 'scope';
        setState({
          status: 'error',
          snapshot: null,
          notices: [],
          errorKind,
          error: err?.message || '统一快照加载失败',
        });
      }
    },
    [range, ready, mode, scopeParams, scopeGeneration, expectedSystems, expectedAccessRevision, expectedRollupRevision, selectionInvalidReason, validateScope, scope.refreshScope, isCurrent]
  );

  useEffect(() => {
    setState({ status: 'loading', snapshot: null, notices: [], error: null });
    load();
    return () => { fetchAbortRef.current?.abort(); requestSeq.current += 1; };
  }, [load]);

  const value = useMemo(() => {
    const snapshot = state.snapshot;
    const notices = rangeFellBack
      ? [`顶栏周期「${requested}」不在统一快照支持范围内（${SUPPORTED_INSIGHT_RANGES.join(' / ')}），已按 24h 呈现。`, ...state.notices]
      : state.notices;
    // 派生放在 useMemo 内：快照未落定时恒为空数组 / null，不会因为「还没拿到」而伪造出结构
    const normalizedReferences = normalizeHistoricalReferences(snapshot?.historicalReferences);
    const normalizedBacklog = summarizeDataBacklog(snapshot?.dataBacklog);
    return {
      range,
      rangeFellBack,
      status: state.status,
      /** LOADING / REFRESHING 期间都为 true；只读挂点须据此挂 `data-loading`（I-16） */
      loading: state.status === 'loading' || state.status === 'refreshing',
      error: state.error,
      errorKind: state.errorKind ?? null,
      notices,
      snapshotId: snapshot?.snapshotId ?? null,
      catalogVersion: snapshot?.catalogVersion ?? null,
      sourceSha256: snapshot?.sourceSha256 ?? null,
      ruleVersion: snapshot?.ruleVersion ?? null,
      generatedAt: snapshot?.generatedAt ?? null,
      readVersion: state.readVersion ?? null,
      window: snapshot?.window ?? null,
      appliedSystems: snapshot?.appliedSystems ?? [],
      diagnosisObservations: snapshot?.diagnosisObservations ?? null,
      coverage: snapshot?.coverage ?? [],
      dataReadiness: snapshot?.dataReadiness ?? null,
      topInsights: snapshot?.topInsights ?? [],
      factEvidenceRefs: snapshot?.factEvidenceRefs ?? [],
      factEvidenceStatus: snapshot?.factEvidenceStatus ?? 'NOT_CONFIGURED',
      /**
       * P2-1：越阈但已过新鲜度 SLA 的项。**不是当前告警** ——
       * 行内的 `referenceOnly` 恒为 true，且没有 `severity` 字段（只有 `referenceSeverity`）。
       * 消费方若把它们与 `topInsights` 合并排序，就等于把 12 小时前的点变回当前故障（I-29）。
       */
      historicalReferences: normalizedReferences,
      /** P2-1：缺口与依赖责任方；`null` 表示契约缺失，页面须显式说明而非渲染成「无缺口」 */
      dataBacklog: normalizedBacklog,
      tabSummaries: snapshot?.tabSummaries ?? {},
      /** 取某 Tab 的切片；未知 tab 返回空数组而非抛出，交由调用方决定呈现 */
      tab: (tabKey) => snapshot?.tabSummaries?.[tabKey] ?? [],
      reload: () => load(),
      refresh: () => load({ refresh: true }),
    };
  }, [state, range, rangeFellBack, requested, load]);

  return (
    <InsightSnapshotContext.Provider value={value}>{children}</InsightSnapshotContext.Provider>
  );
}

/** 消费共享快照；未包 Provider 时显式报错，避免静默拿到空数据 */
export function useInsightSnapshot() {
  const ctx = useContext(InsightSnapshotContext);
  if (!ctx) {
    throw new Error('useInsightSnapshot must be used within an InsightSnapshotProvider');
  }
  return ctx;
}

export default InsightSnapshotContext;
