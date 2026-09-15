import React, { Suspense, lazy, useEffect, useState } from 'react';
import { Routes, Route, Navigate, useLocation, useNavigate } from 'react-router-dom';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Grid from 'antd/es/grid';
import Layout from 'antd/es/layout';
import Select from 'antd/es/select';
import Typography from 'antd/es/typography';
import { ReloadOutlined } from '@ant-design/icons';
import Sidebar from './Sidebar';
import HealthBadge from './HealthBadge';
import PageSkeleton from './PageSkeleton';
import { useAppContext } from '../context/AppContext';
import { dispatchGlobalRefresh } from '../lib/pageRefresh';
import useRouteAutoRefresh from '../hooks/useRouteAutoRefresh';
import useAiInsightsEnabled from '../hooks/useAiInsightsEnabled';
import { registerNavigate } from '../utils/nav';

const DashboardPage = lazy(() => import('../pages/DashboardPage'));
const SessionViewerPage = lazy(() => import('../pages/SessionViewerPage'));
const TraceExplorerPage = lazy(() => import('../pages/TraceExplorerPage'));
const AIInsightsPage = lazy(() => import('../pages/AIInsightsPage'));
const MetricsMonitorPage = lazy(() => import('../pages/MetricsMonitorPage'));
const LogViewerPage = lazy(() => import('../pages/LogViewerPage'));
const AlertRulesPage = lazy(() => import('../pages/AlertRulesPage'));
const SettingsPage = lazy(() => import('../pages/SettingsPage'));
const DisplayConfigPage = lazy(() => import('../pages/display-config/DisplayConfigPage'));
const MetricDictionaryPage = lazy(() => import('../pages/metric-dictionary/MetricDictionaryPage'));

const { Content } = Layout;
const { Title } = Typography;
const { useBreakpoint } = Grid;

export const TIME_OPTIONS = [
  { value: '30m', label: '最近30分钟' },
  { value: '1h', label: '最近1小时' },
  { value: '6h', label: '最近6小时' },
  { value: '24h', label: '最近24小时' },
];

const ROUTE_META = {
  '/dashboard': { title: 'AI 业务可观测总览', subtitle: '健康、性能、质量与业务结果' },
  '/session': { title: '会话回放', subtitle: '逐轮对话、TraceID 与链路关联' },
  '/trace': { title: '链路追踪', subtitle: 'Graph Run、执行节点与原子调用' },
  '/insight': { title: 'AI 洞察', subtitle: '证据驱动的诊断与优化建议' },
  '/catalog': { title: '指标全景', subtitle: '指标字典 · 覆盖治理 · 实时趋势' },
  '/logs': { title: '日志查询', subtitle: '脱敏日志与 Trace 上下文检索' },
  '/alerts': { title: '告警中心', subtitle: '规则、事件与证据闭环' },
  '/display-config': { title: '指标展示配置', subtitle: '驾驶舱槽位与监控显隐，保存后即时生效' },
  '/metric-dictionary': { title: '指标字典', subtitle: '定义、证据、版本与发布治理' },
  '/settings': { title: '系统设置', subtitle: '存储、采集与运行状态' },
};

/**
 * RouteErrorBoundary — 路由级错误边界（Task B：止血整页白屏）。
 *
 * 背景：此前 <Routes> 外层无错误边界，任一非总览路由在渲染期抛错会向上冒泡、
 *       卸载整棵组件树 → 整页白屏（侧边栏/顶栏一并消失，导航"点不动"）。
 *
 * 该边界只包裹 <Routes>：
 *   - 捕获到错误时，仅内容区显示 antd <Alert type="error"> + 重试，
 *     侧边栏/顶栏/导航保持可用（导航到其它路由即恢复）。
 *   - key={location.pathname}：切换路由时边界以新 key 重挂载，
 *     hasError 复位，避免"卡在错误态"无法跳出。
 *   - 重试：复位错误态并（通过 onRetry 提升 key）强制重挂载当前路由，重新渲染。
 */
class RouteErrorBoundary extends React.Component {
  constructor(props) {
    super(props);
    this.state = { hasError: false, error: null };
  }

  static getDerivedStateFromError(error) {
    return { hasError: true, error };
  }

  componentDidCatch(error, errorInfo) {
    // 记录错误（含组件栈），便于浏览器 console 排错
    console.error('[RouteErrorBoundary] 路由渲染异常：', error, errorInfo);
  }

  handleRetry = () => {
    this.setState({ hasError: false, error: null });
    if (typeof this.props.onRetry === 'function') {
      this.props.onRetry();
    }
  };

  render() {
    if (this.state.hasError) {
      return (
        <Alert
          type="error"
          showIcon
          style={{ borderRadius: 8 }}
          message="页面渲染失败"
          description={
            <span>
              {this.state.error?.message || '未知错误'}
              <div style={{ marginTop: 8, fontSize: 12, color: 'rgba(0,0,0,.45)' }}>
                错误已记录到浏览器控制台（console），可贴出具体报错以便最终定位根因；
                也可点击右上角「重试」，或切换左侧其它导航恢复正常。
              </div>
            </span>
          }
          action={
            <Button size="small" danger onClick={this.handleRetry}>
              重试
            </Button>
          }
        />
      );
    }
    return this.props.children;
  }
}

/**
 * AppLayout — 全局布局组件
 *
 * 结构：
 * - Sidebar（暗色，220px，固定定位）
 * - 右侧：Topbar + Content（React Router <Routes>）
 */
function AppLayout() {
  const { state, dispatch } = useAppContext();
  const location = useLocation();
  const navigate = useNavigate();
  const screens = useBreakpoint();
  const compactSidebar = screens.lg === false;
  const narrowHeader = screens.md === false;
  const sidebarWidth = compactSidebar ? 72 : 200;
  const routeMeta = ROUTE_META[location.pathname] || ROUTE_META['/dashboard'];
  const [refreshing, setRefreshing] = useState(false);
  // 「AI 洞察」显隐（系统设置可切）：关闭时 /insight 路由整体不可达，回落总览大屏。
  const aiInsightsEnabled = useAiInsightsEnabled();

  useEffect(() => {
    registerNavigate(navigate);
  }, [navigate]);

  useRouteAutoRefresh(location.pathname);

  const handleTimeChange = (value) => {
    dispatch({ type: 'SET_TIME_RANGE', payload: value });
  };

  const handleRefresh = () => {
    setRefreshing(true);
    dispatchGlobalRefresh();
    window.setTimeout(() => setRefreshing(false), 600);
  };

  return (
    <Layout style={{ minHeight: '100vh' }}>
      {/* 暗色侧边栏 */}
      <Sidebar collapsed={compactSidebar} />

      {/* 主内容区 */}
      <Layout style={{ marginLeft: sidebarWidth, transition: 'margin-left .2s' }}>
        {/* 顶部栏：DEMO 方案B 海军蓝渐变 + 顶部 2px 金线（.app-topbar::before，responsive.css） */}
        <div
          className="app-topbar"
          style={{
            height: 56,
            background: 'linear-gradient(180deg,#1c3d6e 0%,#16305a 100%)',
            borderBottom: '1px solid #122449',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            padding: narrowHeader ? '0 12px' : '0 24px',
            position: 'sticky',
            top: 0,
            zIndex: 50,
          }}
        >
          <div style={{ display: 'flex', alignItems: 'center', gap: 10, minWidth: 0 }}>
            <Title
              level={5}
              style={{
                margin: 0,
                fontSize: narrowHeader ? 14 : 16,
                whiteSpace: 'nowrap',
                overflow: 'hidden',
                textOverflow: 'ellipsis',
                color: '#fff',
                letterSpacing: '.3px',
              }}
            >
              {routeMeta.title}
            </Title>
            {!narrowHeader && (
              <span style={{ color: 'rgba(255,255,255,.55)', fontSize: 11 }}>{routeMeta.subtitle}</span>
            )}
          </div>
          <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
            {!narrowHeader && <HealthBadge />}
            {!narrowHeader && (
              <Select
                value={state.timeRange}
                onChange={handleTimeChange}
                options={TIME_OPTIONS}
                style={{ width: 150 }}
                size="small"
                popupMatchSelectWidth={false}
                className="app-topbar-select"
              />
            )}
            <Button
              icon={<ReloadOutlined spin={refreshing} />}
              size="small"
              onClick={handleRefresh}
              className="app-topbar-refresh"
              aria-label="刷新"
            />
          </div>
        </div>

        {/* 页面内容 */}
        <Content
          style={{
            padding: narrowHeader ? 12 : '20px 24px',
            background: '#f0f2f5',
            minHeight: 'calc(100vh - 56px)',
            overflowX: 'hidden',
          }}
        >
          <RouteErrorBoundary key={location.pathname} onRetry={() => { /* key 由 location 变化驱动重挂载 */ }}>
            {/* 懒加载兜底：必须是骨架而不是裸文本（0915）。
                所有路由都是 React.lazy ⇒ 每次切页都会经过这里，
                旧的「一行小黑字 + 一片空白」会被当成页面坏了。 */}
            <Suspense fallback={<PageSkeleton />}>
              <Routes>
                <Route path="/" element={<Navigate to="/dashboard" replace />} />
                <Route path="/dashboard" element={<DashboardPage />} />
                <Route path="/session" element={<SessionViewerPage />} />
                <Route path="/trace" element={<TraceExplorerPage />} />
                <Route
                  path="/insight"
                  element={aiInsightsEnabled ? <AIInsightsPage /> : <Navigate to="/dashboard" replace />}
                />
                <Route path="/catalog" element={<MetricsMonitorPage />} />
                <Route path="/logs" element={<LogViewerPage />} />
                <Route path="/alerts" element={<AlertRulesPage />} />
                <Route path="/display-config" element={<DisplayConfigPage />} />
                <Route path="/metric-dictionary" element={<MetricDictionaryPage />} />
                <Route path="/settings" element={<SettingsPage />} />
              </Routes>
            </Suspense>
          </RouteErrorBoundary>
        </Content>
      </Layout>
    </Layout>
  );
}

export default AppLayout;
