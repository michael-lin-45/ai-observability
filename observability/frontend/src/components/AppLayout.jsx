import React, { Suspense, useEffect, useState } from 'react';
import { Routes, Route, Navigate, useLocation, useNavigate } from 'react-router-dom';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Grid from 'antd/es/grid';
import Layout from 'antd/es/layout';
import Select from 'antd/es/select';
import { ReloadOutlined } from '@ant-design/icons';
import Sidebar from './Sidebar';
import HealthBadge from './HealthBadge';
import PageSkeleton from './PageSkeleton';
import FirstSystemGuide from './FirstSystemGuide';
import SystemScopeSelector from './SystemScopeSelector';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import SourceGovernancePanel from './SourceGovernancePanel';
import { useAppContext } from '../context/AppContext';
import { metricDisplayRange } from '../hooks/useMetricDisplayRange';
import { DEMO_METRIC_RANGE } from '../lib/metricDisplayWindow';
import { useSystemScope } from '../context/SystemScopeContext';
import { dispatchGlobalRefresh } from '../lib/pageRefresh';
import useRouteAutoRefresh from '../hooks/useRouteAutoRefresh';
import useAiInsightsEnabled from '../hooks/useAiInsightsEnabled';
import { registerNavigate } from '../utils/nav';
import { useAuth } from '../security/AuthContext';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';
import RequireAuth from '../security/RequireAuth';
import RequirePermission from '../security/RequirePermission';
import { ROUTE_MANIFEST } from '../security/routeManifest';
import { getFirstAccessibleRoute } from '../security/permissionModel';
import LoginPage from '../pages/LoginPage';
import ChangePasswordPage from '../pages/ChangePasswordPage';

const { Content } = Layout;
const { useBreakpoint } = Grid;

export const TIME_OPTIONS = [
  { value: '30m', label: '最近30分钟' },
  { value: '1h', label: '最近1小时' },
  { value: '6h', label: '最近6小时' },
  { value: '24h', label: '最近24小时' },
];

/** AI 洞察：实时诊断（30m~24h，5m 步长）+ 周期复盘（7d 1h / 30d·90d 1d）。 */
export const INSIGHT_TIME_OPTIONS = [
  { value: '30m', label: '最近30分钟' },
  { value: '1h', label: '最近1小时' },
  { value: '6h', label: '最近6小时' },
  { value: '24h', label: '最近24小时' },
  { value: '7d', label: '最近7天' },
  { value: '30d', label: '最近30天' },
  { value: '90d', label: '最近90天' },
];

/** 总览大屏和指标全景。时长与会话、链路筛选项对齐，并保留 30 分钟。 */
export const METRIC_TIME_OPTIONS = [
  { value: '30m', label: '最近30分钟' },
  { value: '1h', label: '最近1小时' },
  { value: '6h', label: '最近6小时' },
  { value: '12h', label: '最近12小时' },
  { value: '24h', label: '最近24小时' },
  { value: '7d', label: '最近7天' },
  { value: '30d', label: '最近30天' },
  { value: '90d', label: '最近90天' },
];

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

  componentDidCatch(error) {
    // 只记录报错本身：页面已经给了「可贴出具体报错」的出口，够定位。
    // errorInfo 里的组件栈会把内部目录结构与整棵组件树一起摊到 console，不外抛。
    console.error('[RouteErrorBoundary] 路由渲染异常：', error?.message || error);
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
          message={phrase('页面渲染失败')}
          description={
            <span>
              {this.state.error?.message || phrase('未知错误')}
              <div style={{ marginTop: 8, fontSize: 12, color: 'rgba(0,0,0,.45)' }}>
                {phrase('错误已记录到浏览器控制台（console），可贴出具体报错以便最终定位根因；也可点击右上角「重试」，或切换左侧其它导航恢复正常。')}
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

function RootRedirect({ auth, featureFlags }) {
  const target = getFirstAccessibleRoute(ROUTE_MANIFEST, {
    user: auth.user,
    permissions: auth.permissions,
    featureFlags,
    isLegacy: auth.isLegacy,
  }).path;
  return <Navigate to={target} replace />;
}

function ManifestRoutes({ auth, featureFlags, emptyPlatform }) {
  return (
    <Routes>
      <Route path="/" element={<RootRedirect auth={auth} featureFlags={featureFlags} />} />
      {ROUTE_MANIFEST.filter((route) => route.component).map((route) => {
        const Page = route.component;
        const guide = emptyPlatform && ['/dashboard', '/insight', '/trace', '/session', '/catalog', '/settings',
          '/logs', '/alerts'].includes(route.path);
        return (
          <Route
            key={route.path}
            path={route.path}
            element={(
              <RequirePermission route={route} featureFlags={featureFlags}>
                {guide && <FirstSystemGuide />}
                {(!guide || route.path === '/settings') && Page ? <Page /> : null}
              </RequirePermission>
            )}
          />
        );
      })}
      <Route path="*" element={<RootRedirect auth={auth} featureFlags={featureFlags} />} />
    </Routes>
  );
}

/**
 * AppLayout — 全局布局组件
 *
 * 结构：
 * - Sidebar（暗色，220px，固定定位）
 * - 右侧：Topbar + Content（React Router <Routes>）
 */
function AppLayout() {
  const { locale, setLocale, t } = useI18n();
  const { state, dispatch } = useAppContext();
  const auth = useAuth();
  const scope = useSystemScope();
  const location = useLocation();
  const insightHeader = location.pathname === '/insight';
  const navigate = useNavigate();
  const screens = useBreakpoint();
  const compactSidebar = screens.lg === false;
  const narrowHeader = screens.md === false;
  const path = location.pathname.replace(/\/+$/, '').toLowerCase();
  const metricHeader = path === '/dashboard' || path === '/catalog';
  const showTopbarTime = metricHeader || insightHeader;
  const demoMetricHeader = metricHeader && auth.featureFlags?.demoMetricWindow7d === true;
  const compactHeader = insightHeader || (narrowHeader && (demoMetricHeader || path === '/session'));
  const sidebarWidth = compactSidebar ? 72 : 200;
  const [refreshing, setRefreshing] = useState(false);
  // 「AI 洞察」显隐（系统设置可切）：关闭时 /insight 路由整体不可达，回落总览大屏。
  // Real AuthProvider state is projected from `/auth/me` and fails closed.
  // Keep the legacy hook only for isolated pre-auth component tests.
  const legacyAiInsightsEnabled = useAiInsightsEnabled();
  const showDiagnostics = useObsDisplayOption('showDiagnostics');
  const aiInsightsEnabled = auth.isLegacy
    ? legacyAiInsightsEnabled
    : auth.featureFlags?.aiInsights === true;
  const featureFlags = {
    ...auth.featureFlags,
    aiInsights: aiInsightsEnabled,
  };
  // L8 §N.10.1 规则3：业务路由子树以 userId+generation 组合 key 重挂，
  // 旧账户/旧代数据不闪现；壳层（侧栏/顶栏/时间偏好/当前 URL）保留。
  const scopeKey = `${auth.user?.id ?? auth.user?.username ?? 'anon'}@${scope.generation}`;

  // L8 §N.10.1 规则3：generation/账号切换时全局 alertCount 清零——
  // badge 属于账户会话状态，新代不沿用前账户的未读数。
  useEffect(() => {
    dispatch({ type: 'SET_ALERT_COUNT', payload: 0 });
  }, [dispatch, scopeKey]);

  useEffect(() => {
    registerNavigate(navigate);
  }, [navigate]);

  const scopeQueryable = scope.mode === 'all' || scope.mode === 'single' || scope.mode === 'subset';
  useRouteAutoRefresh(scopeQueryable ? location.pathname : '');

  const renderTimeRangeLabel = ({ value, label }) => {
    let compactLabel;
    if (value === DEMO_METRIC_RANGE) {
      compactLabel = locale === 'en-US' ? '7d DEMO' : '近7天 DEMO';
    } else if (narrowHeader && locale === 'en-US' && value === '24h') {
      compactLabel = 'Last 24h';
    } else {
      return label;
    }
    return (
      <span title={label}>
        <span className="app-topbar-time-label-compact" aria-hidden="true">{compactLabel}</span>
        <span className="app-topbar-time-label-full">{label}</span>
      </span>
    );
  };

  const handleTimeChange = (value) => {
    dispatch({
      type: demoMetricHeader ? 'SET_DEMO_METRIC_TIME_RANGE' : 'SET_TIME_RANGE',
      payload: value,
    });
  };

  const handleRefresh = () => {
    if (!scopeQueryable) return;
    setRefreshing(true);
    dispatchGlobalRefresh();
    window.setTimeout(() => setRefreshing(false), 600);
  };

  // Authentication is initialized above the shell. Public pages must not
  // inherit the shell's data probes or expose protected navigation.
  if (location.pathname === '/login') {
    return <Routes><Route path="/login" element={<LoginPage />} /></Routes>;
  }
  if (location.pathname === '/change-password') {
    return (
      <Routes>
        <Route path="/change-password" element={<RequireAuth allowMustChange><ChangePasswordPage /></RequireAuth>} />
      </Routes>
    );
  }

  // The compatibility entry can mount AppLayout without AuthRoot. Resolve its
  // redirect before committing business chrome, just as the real entry does.
  if (auth.status !== 'authenticated') {
    return <RequireAuth />;
  }

  return (
    <Layout style={{ minHeight: '100vh' }}>
      {/* 暗色侧边栏 */}
      <Sidebar collapsed={compactSidebar} />

      {/* 主内容区 */}
      <Layout style={{ marginLeft: sidebarWidth, transition: 'margin-left .2s', minWidth: 0 }}>
        {/* 顶部栏：DEMO 方案B 海军蓝渐变 + 顶部 2px 金线（.app-topbar::before，responsive.css） */}
        <div
          className={insightHeader
            ? 'app-topbar app-topbar--insight'
            : compactHeader ? 'app-topbar app-topbar--compact-controls' : 'app-topbar'}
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
          {!narrowHeader && !insightHeader && <HealthBadge />}
          <div className="app-topbar-actions" style={{ display: 'flex', alignItems: 'center', gap: 12, marginLeft: 'auto' }}>
            {/* L8：系统范围选择器（登录主体存在时呈现；窄屏也保留核心范围控制） */}
            {auth.user && <SystemScopeSelector />}
            {!scope.emptyPlatform && showTopbarTime && (!narrowHeader || compactHeader) && (
              <Select
                aria-label={phrase('时间范围')}
                value={metricHeader
                  ? metricDisplayRange(state, demoMetricHeader)
                  : ((insightHeader ? INSIGHT_TIME_OPTIONS : TIME_OPTIONS).some(option => option.value === state.timeRange)
                    ? state.timeRange
                    : '24h')}
                onChange={handleTimeChange}
                labelRender={demoMetricHeader ? renderTimeRangeLabel : undefined}
                options={(metricHeader ? METRIC_TIME_OPTIONS : insightHeader ? INSIGHT_TIME_OPTIONS : TIME_OPTIONS).map(option => ({
                  ...option,
                  label: phrase(demoMetricHeader && option.value === DEMO_METRIC_RANGE
                    ? '最近7天（DEMO）'
                    : option.label),
                }))}
                style={{ width: metricHeader ? 168 : 150 }}
                size="small"
                popupMatchSelectWidth={false}
                className="app-topbar-select app-topbar-time"
              />
            )}
            <Select
              aria-label={t('locale.switch')}
              value={locale}
              onChange={setLocale}
              options={[
                { value: 'zh-CN', label: t('locale.zh') },
                { value: 'en-US', label: t('locale.en') },
              ]}
              size="small"
              popupMatchSelectWidth={false}
              className="app-topbar-locale"
            />
            {auth.user && !compactHeader && (
              <>
                <span style={{ color: 'rgba(255,255,255,.82)', fontSize: 12 }}>
                  {auth.user.displayName || auth.user.username}
                </span>
                <Button size="small" aria-label={phrase('退出')} onClick={() => { void auth.logout(); }}>{phrase('退出')}</Button>
              </>
            )}
            {auth.user && compactHeader && (
              <details className="app-insight-account" style={{ position: 'relative', color: '#fff' }} data-testid="insight-account-menu">
                <summary style={{ cursor: 'pointer', whiteSpace: 'nowrap' }}>{auth.user.displayName || auth.user.username}</summary>
                <div style={{ position: 'absolute', right: 0, top: '100%', zIndex: 100, background: '#fff', padding: 12, display: 'grid', gap: 8, minWidth: 150, boxShadow: '0 4px 12px #0003' }}>
                  <HealthBadge />
                  <Button size="small" aria-label={phrase('退出')} onClick={() => { void auth.logout(); }}>{phrase('退出')}</Button>
                </div>
              </details>
            )}
            <Button
              icon={<ReloadOutlined spin={refreshing} />}
              size="small"
              onClick={handleRefresh}
              className="app-topbar-refresh"
              aria-label={phrase('刷新')}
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
          {showDiagnostics && !scope.emptyPlatform && <SourceGovernancePanel key={scopeKey} />}
          <RouteErrorBoundary key={location.pathname} onRetry={() => { /* key 由 location 变化驱动重挂载 */ }}>
            {/* 懒加载兜底：必须是骨架而不是裸文本（0915）。
                所有路由都是 React.lazy ⇒ 每次切页都会经过这里，
                旧的「一行小黑字 + 一片空白」会被当成页面坏了。 */}
            <Suspense fallback={<PageSkeleton />}>
              <RequireAuth>
                <ManifestRoutes
                  emptyPlatform={scope.emptyPlatform}
                  key={insightHeader ? scopeKey : `${scopeKey}:${location.search}`}
                  auth={auth}
                  featureFlags={featureFlags}
                />
              </RequireAuth>
            </Suspense>
          </RouteErrorBoundary>
        </Content>
      </Layout>
    </Layout>
  );
}

export default AppLayout;
