import React from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import Layout from 'antd/es/layout';
import Menu from 'antd/es/menu';
import LiveIndicator from './LiveIndicator';
import { useAppContext } from '../context/AppContext';
import useAiInsightsEnabled from '../hooks/useAiInsightsEnabled';
import { useAuth } from '../security/AuthContext';
import { filterAccessibleRoutes } from '../security/permissionModel';
import { ROUTE_MANIFEST, groupLabel } from '../security/routeManifest';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';

const { Sider } = Layout;

/**
 * 导航项分组定义
 *
 * 监控组：总览 / 指标 / 会话 / 链路 / 日志 / AI洞察
 * 管理组：告警规则 / 系统设置
 *
 * @param {number} alertCount        未处理告警数（告警规则 badge）
 * @param {boolean} aiInsightsEnabled 「AI 洞察」显隐（系统设置可切）；false 时整项不渲染
 */
export function getMenuItems(alertCount, subject = {}) {
  const accessible = filterAccessibleRoutes(ROUTE_MANIFEST, subject)
    // 三个管理页（用户/角色/安全审计）已由 Task 6 交付组件，这里不再是「等页面补齐」的临时闸门；
    // 保留这层过滤只为了挡住 manifest 里 `component: null` 的未来占位条目 ——
    // 占位路由要对 router 可见（便于 403 深链校验），但不能变成点了没反应的死菜单。
    .filter((route) => route.component !== null);
  const byGroup = new Map();
  accessible.forEach((route) => {
    const label = phrase(route.menuLabel || route.title);
    const item = {
      key: route.path,
      icon: route.icon ? React.createElement(route.icon) : null,
      label: route.path === '/alerts' && alertCount > 0
        ? `${label} (${alertCount})`
        : label,
    };
    const current = byGroup.get(route.group) || [];
    byGroup.set(route.group, [...current, item]);
  });
  return [...byGroup.entries()]
    .filter(([, children]) => children.length > 0)
    .map(([group, children]) => ({
      type: 'group',
      label: phrase(groupLabel(group)),
      key: `group-${group}`,
      children,
    }));
}

/**
 * 侧边导航栏 — 映射 dashboard-v15 的 sidebar 设计
 * - 品牌区：Logo + 系统名
 * - 导航菜单：8个导航项，分两个分组，使用 react-router-dom NavLink 模式
 * - 底部状态：LIVE 脉冲指示器 + 版本信息
 */
function Sidebar({ collapsed = false }) {
  const { locale } = useI18n();
  const brand = locale === 'en-US' ? 'AI Observability' : 'AI可观测平台';
  const location = useLocation();
  const navigate = useNavigate();
  const { state } = useAppContext();
  const auth = useAuth();
  // The real auth projection comes from `/auth/me`; only legacy isolated
  // component tests use the old module-level compatibility hook.
  const legacyAiInsightsEnabled = useAiInsightsEnabled();
  const subject = {
    user: auth.user,
    // Keep the no-provider compatibility path permissive for existing
    // isolated shell tests; AuthProvider always supplies a real array.
    permissions: auth.isLegacy ? null : auth.permissions,
    featureFlags: auth.isLegacy
      ? { ...auth.featureFlags, aiInsights: legacyAiInsightsEnabled }
      : (auth.featureFlags || { aiInsights: false }),
    isLegacy: auth.isLegacy,
  };

  // 提取一级路径作为 selectedKey
  const selectedKey = '/' + location.pathname.split('/')[1];

  const handleClick = ({ key }) => {
    navigate(key);
  };

  return (
    <Sider
      width={200}
      collapsedWidth={72}
      collapsed={collapsed}
      trigger={null}
      style={{
        // 0905 壳层换肤：DEMO 方案B 海军蓝渐变（linear-gradient(180deg,#16305a,#122449)）
        background: 'linear-gradient(180deg,#16305a 0%,#122449 100%)',
        borderRight: 'none',
        display: 'flex',
        flexDirection: 'column',
        position: 'fixed',
        top: 0,
        left: 0,
        bottom: 0,
        zIndex: 100,
        overflow: 'auto',
      }}
    >
      {/* 品牌区：金色渐变 Logo（对应 demo .sidebar-logo .logo-icon） */}
      <div
        style={{
          height: 56,
          display: 'flex',
          alignItems: 'center',
          padding: collapsed ? '0 22px' : '0 20px',
          color: '#fff',
          fontSize: 15,
          fontWeight: 600,
          gap: 10,
          borderBottom: '1px solid rgba(255,255,255,.08)',
        }}
      >
        <svg width="28" height="28" viewBox="0 0 28 28" aria-hidden="true" style={{ flex: '0 0 auto' }}>
          <defs>
            <linearGradient id="obs-mark" x1="0" y1="0" x2="0" y2="1">
              <stop offset="0" stopColor="#ffe14a" />
              <stop offset="1" stopColor="#f0b000" />
            </linearGradient>
          </defs>
          <rect width="28" height="28" rx="7" fill="url(#obs-mark)" />
          <g fill="none" stroke="#1b2a4a" strokeWidth="0.7">
            <circle cx="14" cy="14" r="9.2" />
            <circle cx="14" cy="14" r="6.1" />
            <circle cx="14" cy="14" r="3.1" />
          </g>
          <circle cx="7.2" cy="11.4" r="0.7" fill="#1b2a4a" />
          <circle cx="11.6" cy="6.6" r="0.55" fill="#1b2a4a" />
          <path d="M14 14 L20.6 7.6" stroke="#1b2a4a" strokeWidth="0.7" strokeLinecap="round" />
          <path d="M5.2 14.2 H8.4 L9.5 14.2 L10.5 11.1 L11.7 17.4 L12.7 12.2 L13.6 14.2 H16.2 L17.2 10.6 L18.4 17.8 L19.4 13.2 L20.2 14.2 H22.8" fill="none" stroke="#c4891a" strokeWidth="1.05" strokeLinejoin="round" strokeLinecap="round" />
          <circle cx="14" cy="14" r="1.05" fill="#1b2a4a" />
        </svg>
        {!collapsed && (
          <div style={{ fontWeight: 600, fontSize: 14, color: '#e8edf4', lineHeight: 1.2 }}>
            {brand}
          </div>
        )}
      </div>

      {/* 导航菜单 */}
      <Menu
        mode="inline"
        theme="dark"
        selectedKeys={[selectedKey]}
        onClick={handleClick}
        items={getMenuItems(state.alertCount, subject)}
        style={{
          flex: 1,
          background: 'transparent',
          borderRight: 'none',
          padding: '8px 0',
        }}
      />

      {/* 底部状态 */}
      {!collapsed && <div
        style={{
          padding: '12px 20px',
          borderTop: '1px solid rgba(255,255,255,.08)',
          color: 'rgba(255,255,255,.65)',
          fontSize: 11,
          display: 'flex',
          alignItems: 'center',
          gap: 6,
        }}
      >
        <LiveIndicator />
        <span style={{ fontFamily: "'JetBrains Mono', monospace" }}>
          LIVE
        </span>
      </div>}
    </Sider>
  );
}

export default Sidebar;
