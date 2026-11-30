import React, { useState, useEffect, Suspense } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Card from 'antd/es/card';
import Spin from 'antd/es/spin';
import Tabs from 'antd/es/tabs';
import InsightReadinessBar from '../components/InsightReadinessBar';
import { InsightSnapshotProvider } from '../context/InsightSnapshotContext';
import { on } from '../utils/nav';
import { TAB_ITEMS } from './aiInsights.tabs';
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
  const [activeKey, setActiveKey] = useState('diagnosis');
  // 重试计数器：点击错误边界「重试」时自增，使对应 TAB 错误边界以新 key 重新挂载并重新加载 lazy chunk
  const [retryTick, setRetryTick] = useState(0);
  const handleTabRetry = () => setRetryTick((t) => t + 1);

  // 订阅总览大屏下钻（itab('diagnosis') 等）→ 切换对应 TAB（兼容历史别名 rag -> external, agent -> perf）
  useEffect(() => {
    const TAB_ALIASES = { rag: 'external', agent: 'perf' };
    const VALID_KEYS = new Set(TAB_ITEMS.map((t) => t.key));
    const off = on('ai-insights:tab', (e) => {
      const rawKey = e.detail && e.detail.tabKey;
      const tabKey = TAB_ALIASES[rawKey] || rawKey;
      if (tabKey && VALID_KEYS.has(tabKey)) {
        setActiveKey(tabKey);
        loadedTabs.add(tabKey);
      }
    });
    return off;
  }, []);

  // 记录已加载的 TAB
  if (!loadedTabs.has(activeKey)) {
    loadedTabs.add(activeKey);
  }

  /** 构建 Tab items，未加载的渲染空占位 */
  const tabItems = TAB_ITEMS.map((tab) => {
    const TabComponent = tab.component;
    const isLoaded = loadedTabs.has(tab.key);
    return {
      key: tab.key,
      label: (
        <span style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
          {tab.icon}
          <span>{phrase(tab.label)}</span>
          {/* 角色标签（诊断看 / 算法看 / …）只在**激活态**显示：
              七个 TAB 各带一枚灰字会在导航上形成第二道文字墙，而角色只对
              「正在看的这一个」有用（`insightConsole.css` 里用 CSS 收起，不动数据结构）。 */}
          <span className="ix-tab-role">{phrase(tab.subtitle)}</span>
        </span>
      ),
      children: (
        <TabErrorBoundary key={`${tab.key}-${retryTick}`} onReset={handleTabRetry}>
          {isLoaded ? (
            <Suspense fallback={<TabLoading />}>
              <TabComponent />
            </Suspense>
          ) : (
            <TabLoading />
          )}
        </TabErrorBoundary>
      ),
    };
  });

  return (
    /* 统一证据快照（P1-4）：本次页面访问只取一份，七个 Tab 共享同一 from/to、目录版本与快照 ID（设计 §4.1） */
    <InsightSnapshotProvider>
      <div className="ix-scope" style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
        {/* 页头 —— UI 重设计 0918：原来只有一行 12px 面包屑，页面**没有标题层级**
            （读者拿不到"我在哪、这一页多大范围"的第一眼信息）。现在标题与面包屑分开：
            面包屑降为等宽小字，并把「数据以接口为准」这条口径声明固定到右端。 */}
        <div className="ix-pagehead">
          <span className="ix-crumb">
            home / <span className="ix-crumb__here">{phrase('AI 洞察')}</span>
          </span>
          <span className="ix-pagehead__note">{phrase('数据以接口为准')}</span>
        </div>

        {/* 覆盖 / 新鲜度 / 规则覆盖摘要（I-09：顶栏探针徽章不能替代业务数据健康判断） */}
        <InsightReadinessBar />

        {/* TAB 导航 + 内容 */}
        <Card styles={{ body: { padding: '18px 20px 14px' } }}>
          <Tabs
            className="insights-tabs"
            activeKey={activeKey}
            onChange={(key) => {
              setActiveKey(key);
              if (!loadedTabs.has(key)) {
                loadedTabs.add(key);
              }
            }}
            items={tabItems}
            more={{ icon: phrase('更多') }}
            size="large"
            tabBarStyle={{ marginBottom: 16, borderBottom: '1px solid #f0f0f0' }}
          />
        </Card>
      </div>
    </InsightSnapshotProvider>
  );
};

/** 已加载过的 TAB keys 缓存 */
const loadedTabs = new Set();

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
 * key 用 `${tab.key}-${retryTick}` 隔离各 TAB 实例；点击重试通过 onReset 清
 * 错误态并自增 retryTick → 边界以新 key 重挂载，lazy chunk 重新 import。
 */
class TabErrorBoundary extends React.Component {
  constructor(props) {
    super(props);
    this.state = { hasError: false, error: null };
  }

  static getDerivedStateFromError(error) {
    return { hasError: true, error };
  }

  componentDidCatch(error) {
    // 只记录报错本身（组件栈不外抛，见 AppLayout 的 RouteErrorBoundary 同口径）
    console.error('[TabErrorBoundary] TAB 渲染异常：', error?.message || error);
  }

  handleRetry = () => {
    this.setState({ hasError: false, error: null });
    if (typeof this.props.onReset === 'function') {
      this.props.onReset();
    }
  };

  render() {
    if (this.state.hasError) {
      return (
        <Alert
          type="error"
          showIcon
          style={{ borderRadius: 8, marginTop: 8 }}
          message={phrase('该 TAB 加载失败')}
          description={
            <span>
              {this.state.error?.message || phrase('未知错误')}
              <div style={{ marginTop: 8, fontSize: 12, color: 'rgba(0,0,0,.45)' }}>
                {phrase('错误已记录到浏览器控制台（console），可贴出具体报错以便最终定位根因。')}
              </div>
            </span>
          }
          action={
            <Button size="small" danger onClick={this.handleRetry}>
              {phrase('重试')}
            </Button>
          }
        />
      );
    }
    return this.props.children;
  }
}

export default AIInsightsPage;
