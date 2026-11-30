import React, { lazy } from 'react';
import {
  AlertOutlined,
  ApartmentOutlined,
  BookOutlined,
  BulbOutlined,
  DashboardOutlined,
  FileTextOutlined,
  LineChartOutlined,
  MessageOutlined,
  SettingOutlined,
  SlidersOutlined,
} from '@ant-design/icons';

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
const UserManagementPage = lazy(() => import('../pages/security/UserManagementPage'));
const RoleManagementPage = lazy(() => import('../pages/security/RoleManagementPage'));
const SecurityAuditPage = lazy(() => import('../pages/security/SecurityAuditPage'));

/**
 * Single source for route metadata, page component, menu group and read
 * permission. Task 6 can attach its management components without creating a
 * second menu/router mapping.
 */
export const ROUTE_MANIFEST = [
  {
    path: '/dashboard', title: 'AI 业务可观测总览', menuLabel: '总览大屏', subtitle: '健康、性能、质量与业务结果',
    group: 'monitor', permission: 'OBS_DASHBOARD_READ', icon: DashboardOutlined, component: DashboardPage,
  },
  {
    path: '/catalog', title: '指标全景', menuLabel: '指标全景', subtitle: '指标字典 · 覆盖治理 · 实时趋势',
    group: 'monitor', permission: 'OBS_METRICS_READ', icon: LineChartOutlined, component: MetricsMonitorPage,
  },
  {
    path: '/session', title: '会话回放', menuLabel: '会话回放', subtitle: '逐轮对话、TraceID 与链路关联',
    group: 'monitor', permission: 'OBS_SESSION_READ', icon: MessageOutlined, component: SessionViewerPage,
  },
  {
    path: '/trace', title: '链路追踪', menuLabel: '链路追踪', subtitle: 'Graph Run、执行节点与原子调用',
    group: 'monitor', permission: 'OBS_TRACE_READ', icon: ApartmentOutlined, component: TraceExplorerPage,
  },
  {
    path: '/logs', title: '日志查询', menuLabel: '日志查询', subtitle: '脱敏日志与 Trace 上下文检索',
    group: 'monitor', permission: 'OBS_LOG_READ', icon: FileTextOutlined, component: LogViewerPage,
  },
  {
    path: '/insight', title: 'AI 洞察', menuLabel: 'AI 洞察', subtitle: '证据驱动的诊断与优化建议',
    group: 'monitor', permission: 'OBS_INSIGHT_READ', feature: 'aiInsights', icon: BulbOutlined, component: AIInsightsPage,
  },
  {
    path: '/alerts', title: '告警中心', menuLabel: '告警规则', subtitle: '规则、事件与证据闭环',
    group: 'admin', permission: 'OBS_ALERT_READ', icon: AlertOutlined, component: AlertRulesPage,
  },
  {
    path: '/display-config', title: '指标展示配置', menuLabel: '指标展示配置', subtitle: '驾驶舱槽位与监控显隐，保存后即时生效',
    group: 'admin', permission: 'OBS_DISPLAY_CONFIG_WRITE', icon: SlidersOutlined, component: DisplayConfigPage,
  },
  {
    path: '/metric-dictionary', title: '指标字典', menuLabel: '指标字典', subtitle: '定义、证据、版本与发布治理',
    group: 'admin', permission: 'OBS_METRIC_DICT_READ', icon: BookOutlined, component: MetricDictionaryPage,
  },
  {
    path: '/settings', title: '系统设置', menuLabel: '系统设置', subtitle: '存储、采集与运行状态',
    group: 'admin', permission: 'OBS_SETTINGS_READ', icon: SettingOutlined, component: SettingsPage,
  },
  // Task 6 supplies the page components. Keeping metadata here now makes its
  // route/menu permission projection deterministic without a fake CRUD page.
  { path: '/admin/users', title: '用户管理', subtitle: '用户、状态与角色配置', group: 'admin', permission: 'OBS_USER_READ', icon: SettingOutlined, component: UserManagementPage },
  { path: '/admin/roles', title: '角色权限', subtitle: '角色与权限矩阵', group: 'admin', permission: 'OBS_ROLE_READ', icon: SettingOutlined, component: RoleManagementPage },
  { path: '/admin/security-audit', title: '安全审计', subtitle: '登录与权限变更记录', group: 'admin', permission: 'OBS_SECURITY_AUDIT_READ', icon: SettingOutlined, component: SecurityAuditPage },
];

export function routeByPath(pathname) {
  return ROUTE_MANIFEST.find((route) => route.path === pathname);
}

export function routeMetaByPath(pathname) {
  return routeByPath(pathname) || ROUTE_MANIFEST[0];
}

export function groupLabel(group) {
  return group === 'admin' ? '管理' : '监控';
}
