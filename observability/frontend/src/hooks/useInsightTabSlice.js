import { useCallback, useEffect, useRef, useState } from 'react';
import { fetchInsightTab } from '../api/client';
import { normalizeInsightTabSlice } from '../services/insightAdapters';
import { useInsightSnapshot } from '../context/InsightSnapshotContext';
import { fetchWithScopeValidation, useScopedQuery } from './useScopedQuery';

/**
 * useInsightTabSlice — 取**共享快照同窗同版本**的单 Tab 切片（设计 39 §4.1 / §6 第 3 步 P2-2）。
 *
 * 为什么不是「Tab 自己调 `/v2/tabs/x` 就完事」：
 *   `snapshotId` 尾部内嵌窗口终点（5 分钟步进），页头摘要条与 Tab 切片是**两次请求**。
 *   若不做校验，就会出现「页头写 A 快照、表里是 B 快照」而页面毫无提示 ——
 *   与 I-35「同一清单两个数」同族，只是这次跨的是请求。因此本 Hook 强制：
 *     1. 切片 `snapshotId` 必须等于共享快照的 `snapshotId`，否则**不落定**；
 *     2. 不一致 ⇒ 判定为「跨过了窗口边界」，主动推进共享快照让两者收敛（有次数上限）；
 *     3. 上限内仍不一致 ⇒ 仍返回切片，但打上 `windowMismatch` 让页面显式说明，
 *        而不是假装一致（也不把这条差异说成故障）。
 *
 * ★ 刷新必须**两套一起刷**（I-34）：同一个 5 分钟窗口内 `snapshot.reload()` 得到的
 *   `snapshotId` 不变 ⇒ 本 Hook 的 effect 不会重跑 ⇒ 只刷共享快照会让表格留在旧数据上。
 *   所以要同时调 `slice.reload()`，页面用 `refreshAll` 把它们绑在一起。
 */
const MAX_WINDOW_REALIGN = 3;

export default function useInsightTabSlice(tabKey) {
  const {
    range,
    snapshotId,
    loading: snapshotLoading,
    status: snapshotStatus,
    error: snapshotError,
    reload: reloadSnapshot,
  } = useInsightSnapshot();
  // 同一快照内的刷新状态切换不触发额外切片请求；快照 ID 变化或失败仍会重新处理。
  const snapshotFailure = snapshotStatus === 'error' ? snapshotError || '统一快照未取到数据' : null;
  // L8 §N.10.1 规则2 + 87 P2：Tab 切片与共享快照同一范围参数（all/single/subset）
  const {
    ready, scopeParams, scopeGeneration, expectedSystems,
    expectedAccessRevision, expectedRollupRevision, validateScope, scope, isCurrent,
  } = useScopedQuery({ permissionCode: 'OBS_INSIGHT_READ' });
  const [state, setState] = useState({
    loading: true,
    slice: null,
    error: null,
    windowMismatch: false,
  });
  const seq = useRef(0);
  const tabAbortRef = useRef(null);
  /**
   * 渲染期同步的「当前共享快照 ID」。
   * ★ 必须在**渲染期**赋值：自收敛循环里 `await` 之后要读到 Provider 刚更新的 ID，
   *   而放在 `useEffect` 里赋值会慢一拍，循环会一直读到旧 ID 而误判「仍不一致」。
   */
  const snapshotIdRef = useRef(snapshotId);
  snapshotIdRef.current = snapshotId;
  /** reloadSnapshot 的身份每次 Provider 渲染都会变，放进 ref 以免 effect 被无谓触发 */
  const reloadRef = useRef(reloadSnapshot);
  useEffect(() => {
    reloadRef.current = reloadSnapshot;
  }, [reloadSnapshot]);

  const load = useCallback(async () => {
    // 共享快照还没落定就先不取：否则必然与页头对不上，白白触发一轮重对齐
    if (!ready || !snapshotId) {
      // ★ 共享快照**失败**时不得让本 Tab 永远转圈：把失败如实上抛，页面才能显式说「没拿到数」
      if (snapshotFailure) {
        setState({
          loading: false,
          slice: null,
          error: snapshotFailure,
          windowMismatch: false,
        });
      }
      return;
    }
    const mine = ++seq.current;
    tabAbortRef.current?.abort();
    const controller = new AbortController();
    tabAbortRef.current = controller;
    setState((prev) => ({ ...prev, loading: true, error: null }));
    try {
      // ★ 自收敛循环，而不是「推进一次共享快照就 return 等 effect 重跑」：
      //   若推进后共享快照的 `snapshotId` **没变**（同一 5 分钟窗内），effect 不会重跑，
      //   页面就会**永久停在加载中**。这里逐轮自检，并且最多重对齐 MAX_WINDOW_REALIGN 次。
      for (let attempt = 0; attempt <= MAX_WINDOW_REALIGN; attempt += 1) {
        // ★ 每次都带上「我现在认定的快照 ID」：服务端仍在缓存里就回它那一份
        //   ⇒ 正常的跨窗口边界不再需要重对齐循环，这个循环退回为**异常路径**兜底
        const slice = normalizeInsightTabSlice(await fetchWithScopeValidation(() => fetchInsightTab(tabKey, {
          range,
          snapshotId: snapshotIdRef.current,
          ...scopeParams,
          signal: controller.signal,
        }), {
          expectedSystems,
          expectedAccessRevision,
          expectedRollupRevision,
          validate: validateScope,
          refreshScope: scope.refreshScope,
          metaOf: (value) => value,
          isCurrent: () => mine === seq.current && !controller.signal.aborted && isCurrent(scopeGeneration),
        }));
        if (mine !== seq.current) return; // ★ 过期响应：丢弃，不覆盖更新的结果
        if (controller.signal.aborted) return; // 旧代在途响应不落地
        if (slice && slice.snapshotId === snapshotIdRef.current) {
          setState({ loading: false, slice, error: null, windowMismatch: false });
          return;
        }
        if (attempt === MAX_WINDOW_REALIGN) {
          // 收敛不了就**如实说不一致**：既不当成故障，也不假装同窗
          setState({ loading: false, slice, error: null, windowMismatch: true });
          return;
        }
        // 让共享快照推进到切片所在的窗口，等它取完再自检一次
        await reloadRef.current();
        await new Promise((resolve) => { setTimeout(resolve, 0); });
        if (mine !== seq.current) return;
      }
    } catch (err) {
      if (mine !== seq.current || controller.signal.aborted || !isCurrent(scopeGeneration) || err?.name === 'AbortError') return; // abort 不是业务失败
      setState({
        loading: false,
        slice: null,
        error: err?.message || 'Tab 切片加载失败',
        windowMismatch: false,
      });
    }
  }, [tabKey, range, snapshotId, snapshotFailure, ready, scopeParams, scopeGeneration, expectedSystems, expectedAccessRevision, expectedRollupRevision, validateScope, scope.refreshScope, isCurrent]);

  useEffect(() => {
    setState({ loading: true, slice: null, error: null, windowMismatch: false });
    load();
    return () => { tabAbortRef.current?.abort(); seq.current += 1; };
  }, [load]);

  return {
    ...state,
    pending: !state.error && (state.loading || snapshotLoading || !snapshotId),
    /** 与页头摘要条同窗同版本的切片；未落定时为 null */
    metrics: state.slice?.metrics ?? [],
    sliceMetrics: state.slice?.sliceMetrics ?? state.slice?.metrics ?? [],
    snapshotStatus,
    reload: load,
  };
}
