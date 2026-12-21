import React, { createContext, useContext, useReducer } from 'react';
import { useSystemScope } from './SystemScopeContext';

const AppContext = createContext();

const initialState = {
  /** 全局时间范围，与标准受治理窗口一致。 */
  timeRange: '24h',
  /** DEMO 范围选择由总览和指标全景共享。 */
  demoMetricTimeRange: '7d',
  /** 未处理告警数量（Sidebar badge 计数） */
  alertCount: 0,
  /** Collector 在线状态 */
  collectorOnline: true,
};

function appReducer(state, action) {
  switch (action.type) {
    case 'SET_TIME_RANGE':
      return { ...state, timeRange: action.payload };
    case 'SET_DEMO_METRIC_TIME_RANGE':
      return { ...state, demoMetricTimeRange: action.payload };
    case 'SET_ALERT_COUNT':
      return { ...state, alertCount: action.payload };
    case 'SET_COLLECTOR_STATUS':
      return { ...state, collectorOnline: action.payload };
    default:
      return state;
  }
}

/**
 * AppProvider — 全局状态容器
 *
 * 覆盖：时间范围 / 告警计数 / Collector 状态
 * 各页面独立管理自身数据状态（本地 useState + useCallback）
 *
 * 脱敏开关不在这里取：它是 /auth/me 的投影，由 AuthProvider 统一镜像到 lib/obsSettings。
 * 原先在此处 fetchSettings() 会让没有 OBS_SETTINGS_READ 的角色（VIEWER）每次登录都吃一个 403，
 * 并且静默回落成「不脱敏」。
 */
export function AppProvider({ children }) {
  const { reloadTimeRange } = useSystemScope();
  const [state, dispatch] = useReducer(appReducer, reloadTimeRange,
    timeRange => (timeRange ? { ...initialState, timeRange } : initialState));
  return (
    <AppContext.Provider value={{ state, dispatch }}>
      {children}
    </AppContext.Provider>
  );
}

/**
 * useAppContext — 获取全局状态
 */
export function useAppContext() {
  const context = useContext(AppContext);
  if (!context) {
    throw new Error('useAppContext must be used within an AppProvider');
  }
  return context;
}

export default AppContext;
