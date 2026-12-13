import React, { useCallback, useState, useEffect, useRef, Suspense } from 'react';
import { useLocation, useSearchParams } from 'react-router-dom';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Spin from 'antd/es/spin';
import InsightReadinessBar from '../components/InsightReadinessBar';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import { formatBeijingTime } from '../utils/time';
import { InsightSnapshotProvider, useInsightSnapshot } from '../context/InsightSnapshotContext';
import { useSystemScope } from '../context/SystemScopeContext';
import { on, openTraceDetail } from '../utils/nav';
import { InsightTabLoadError, TAB_ITEMS } from './aiInsights.tabs';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';
import '../styles/insightConsole.css';

/**
 * AI 洞察页 — TAB 框架（整合改造版）。
 *
 * 智能诊断（统一视图）→ 准确率分析 → Agent 性能 → Token 成本 → 外部调用 → 业务转化漏斗 → 用户满意度
 *
 * 整合后移除独立「智能洞察诊断驾驶舱」TAB（docs/system_design.md §1.4 / Q3）：
 *   - `diagnosis` 键指向统一组件 DiagnosisUnified（含原驾驶舱 5 区块 + 诊断快照 + 转化漏斗）
 *   - 不再引用 DiagnosisCockpit / cockpit 键
 *
 * 每个 TAB 使用懒加载独立组件，TAB 切换不重渲染已加载 TAB。
 * 订阅总览大屏下钻（itab('diagnosis') 等）→ 切换对应 TAB。
 */
const AIInsightsPage = () => {
  useI18n();
  const { saveScopeForReload } = useSystemScope();
  const [params, setParams] = useSearchParams();
  const { key: historyKey, state: historyState } = useLocation();
  const callType = params.get('callType');
  const callPage = params.get('callPage');
  const activeKey = resolveTab(params.get('tab')) ?? 'diagnosis';
  const loadedTabs = useRef(new Set());
  loadedTabs.current.add(activeKey);
  const tabButtons = useRef({});
  // 渲染失败时只重新挂载出错的页签，保留其他已访问页签的状态。
  const [retryCounts, setRetryCounts] = useState({});
  const handleTabRetry = key => setRetryCounts(counts => ({
    ...counts,
    [key]: (counts[key] ?? 0) + 1,
  }));

  // 订阅总览大屏下钻（itab('diagnosis') 等）→ 切换对应 TAB（兼容历史别名 rag -> external, agent -> perf）
  const setRouteParam = useCallback((name, value, resetParam) => {
    setParams(previous => {
      const next = new URLSearchParams(previous);
      if (!value) next.delete(name);
      else next.set(name, value);
      if (resetParam) next.delete(resetParam);
      return next;
    }, { replace: true });
  }, [setParams]);
  const selectTab = useCallback(key => setRouteParam('tab', key === 'diagnosis' ? '' : key), [setRouteParam]);
  useEffect(() => on('ai-insights:tab', event => {
    const key = resolveTab(event.detail?.tabKey);
    if (key && key !== activeKey) selectTab(key);
  }), [activeKey, selectTab]);
  const restoreTraceScroll = useCallback(() => {
    if (activeKey !== 'external' || !traceReturn) return;
    const returnedFromDrawer = historyState?.restoreExternalTraceScroll
      && callType === traceReturn.callType && callPage === traceReturn.callPage;
    if (traceReturn.key !== historyKey && !returnedFromDrawer) return;
    const { y } = traceReturn;
    traceReturn = null;
    window.scrollTo({ top: y, behavior: 'instant' });
  }, [activeKey, callPage, callType, historyKey, historyState]);

  const panelProps = {
    accuracy: {
      routeAgent: params.get('routeAgent') ?? '',
      onRouteAgentChange: agent => setRouteParam('routeAgent', agent),
    },
    external: {
      callType,
      onCallTypeChange: type => setRouteParam('callType', type === 'all' ? '' : type, 'callPage'),
      callPage,
      onCallPageChange: page => setRouteParam('callPage', page > 1 ? String(page) : ''),
      onOpenFailure: (traceId, sourceSystemKey, y) => {
        traceReturn = { key: historyKey, callType, callPage, y };
        openTraceDetail(traceId, { sourceSystemKey, returnTo: 'insight-external', callType, callPage, lang: params.get('lang') });
      },
      onCallsReady: restoreTraceScroll,
    },
    perf: {
      selectedDimension: params.get('perfDimension') === 'llm' ? 'llm' : 'agent',
      selectedModelFilter: params.get('perfModel') ?? '',
      onDimensionChange: dimension => setRouteParam('perfDimension', dimension === 'agent' ? '' : dimension),
      onModelChange: model => setRouteParam('perfModel', model),
    },
  };

  function moveTab(event, index) {
    const last = TAB_ITEMS.length - 1;
    const steps = { ArrowLeft: (index + last) % TAB_ITEMS.length, ArrowRight: (index + 1) % TAB_ITEMS.length,
      Home: 0, End: last };
    if (!Object.hasOwn(steps, event.key)) return;
    event.preventDefault();
    const key = TAB_ITEMS[steps[event.key]].key;
    selectTab(key);
    tabButtons.current[key]?.focus();
  }

  return (
    /* 统一证据快照（P1-4）：本次页面访问只取一份，七个 Tab 共享同一 from/to、目录版本与快照 ID（设计 §4.1） */
    <InsightSnapshotProvider>
      <div className="ix-scope ix-console">
        <InsightHeader />
        <div className="ix-workspace" data-active-insight={activeKey}>
          <div className="ix-tab-grid" role="tablist" aria-label={phrase('AI 洞察')}>
            {TAB_ITEMS.map((tab, index) => (
              <button key={tab.key} type="button" role="tab" id={`insight-tab-${tab.key}`}
                aria-selected={activeKey === tab.key} aria-controls={`insight-panel-${tab.key}`}
                tabIndex={activeKey === tab.key ? 0 : -1} onClick={() => selectTab(tab.key)}
                onKeyDown={event => moveTab(event, index)} ref={element => { tabButtons.current[tab.key] = element; }}>
                <span aria-hidden="true">{tab.icon}</span><span>{phrase(tab.label)}</span>
              </button>
            ))}
          </div>
          {TAB_ITEMS.map(({ key, component: TabComponent }) => (
            <section key={key} role="tabpanel" id={`insight-panel-${key}`} aria-labelledby={`insight-tab-${key}`}
              className="ix-tab-panel" tabIndex={0} hidden={activeKey !== key}>
              {loadedTabs.current.has(key) && (
                <TabErrorBoundary key={`${key}-${retryCounts[key] ?? 0}`} onReset={() => handleTabRetry(key)}
                  saveScopeForReload={saveScopeForReload}>
                  <Suspense fallback={<TabLoading />}><TabComponent active={activeKey === key} {...panelProps[key]} /></Suspense>
                </TabErrorBoundary>
              )}
            </section>
          ))}
        </div>
      </div>
    </InsightSnapshotProvider>
  );
};

const tabAliases = { rag: 'external', agent: 'perf' };
const validTabs = new Set(TAB_ITEMS.map(tab => tab.key));
let traceReturn;

function resolveTab(key) {
  const resolved = tabAliases[key] ?? key;
  return validTabs.has(resolved) ? resolved : null;
}

function InsightHeader() {
  const { window } = useInsightSnapshot();
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  const isReviewWindow = window?.mode === 'review' || window?.step === '1h' || window?.step === '1d';
  return (
    <>
      {window?.from && window.to && (
        <p className="ix-window-caption">
          <time dateTime={window.from}>{formatBeijingTime(window.from)}</time>
          {' – '}
          <time dateTime={window.to}>{formatBeijingTime(window.to)}</time>
          {' (UTC+8)'}
          {isReviewWindow && (
            <span className="ix-period-tag" data-testid="insight-review-mode-tag" style={{ marginLeft: 8 }}>
              {phrase('周期复盘')} · {window.step}
            </span>
          )}
        </p>
      )}
      {diagnostics && <InsightReadinessBar />}
    </>
  );
}

function TabLoading() {
  return (
    <div style={{ display: 'flex', justifyContent: 'center', alignItems: 'center', minHeight: 300 }}>
      <Spin size="default" />
    </div>
  );
}

/**
 * TabErrorBoundary — TAB 级错误边界（任务3：止血「整页白屏」）。
 *
 * 背景：AIInsightsPage 各 TAB 用 React.lazy + <Suspense> 加载，但此前
 * 没有 ErrorBoundary。任一 TAB 在渲染期抛错、或其 lazy 动态 import 失败，
 * React18 会向上找最近边界；找不到则卸载整棵组件树 → 整页白屏（"系统空白"）。
 *
 * 该边界包住每个 TAB 的 Suspense，使单 TAB 崩溃被隔离：
 *   - 崩溃时仅该 TAB 内显示 antd <Alert type="error"> 错误卡 + 重试按钮
 *   - 不再拖垮整页的其他 TAB
 *   - componentDidCatch 记录报错本身（不含组件栈），便于浏览器 console 排错
 *
 * 渲染出错时，onReset 触发边界重新挂载。模块加载失败由 React.lazy 和浏览器记住，
 * 需要重新加载当前地址，才能在新页面内再次请求该模块。
 */
class TabErrorBoundary extends React.Component {
  constructor(props) {
    super(props);
    this.state = { hasError: false, error: null, reloadBlocked: false };
  }

  static getDerivedStateFromError(error) {
    return { hasError: true, error };
  }

  componentDidCatch(error) {
    // 只记录报错本身（组件栈不外抛，见 AppLayout 的 RouteErrorBoundary 同口径）
    console.error('[TabErrorBoundary] TAB 渲染异常：', error?.message || error);
  }

  handleRetry = () => {
    if (this.state.error instanceof InsightTabLoadError) {
      if (this.props.saveScopeForReload?.() === false) {
        this.setState({ reloadBlocked: true });
        return;
      }
      window.location.reload();
      return;
    }
    this.setState({ hasError: false, error: null });
    if (typeof this.props.onReset === 'function') {
      this.props.onReset();
    }
  };

  render() {
    if (this.state.hasError) {
      const loadFailed = this.state.error instanceof InsightTabLoadError;
      return (
        <Alert
          type="error"
          showIcon
          style={{ borderRadius: 8, marginTop: 8 }}
          message={phrase('该 TAB 加载失败')}
          description={this.state.reloadBlocked ? phrase('暂时无法保留当前系统范围，请重试。') : undefined}
          action={
            <Button size="small" danger onClick={this.handleRetry}>
              {phrase(loadFailed ? '重新加载页面' : '重试')}
            </Button>
          }
        />
      );
    }
    return this.props.children;
  }
}

export default AIInsightsPage;
