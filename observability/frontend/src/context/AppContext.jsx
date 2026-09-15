import React, { createContext, useContext, useEffect, useReducer } from 'react';
import { fetchSettings } from '../api/client';
import { setObsAiInsightsEnabled, setObsRedactUserData } from '../lib/obsSettings';

const AppContext = createContext();

const initialState = {
  /**
   * 全局时间范围：与受治理批量查询一致，仅支持 30m / 1h / 6h / 24h。
   * 默认 24h —— 总览大屏与顶栏下拉共用此初值（后端批量查询上限即 24h）。
   */
  timeRange: '24h',
  /** 未处理告警数量（Sidebar badge 计数） */
  alertCount: 0,
  /** Collector 在线状态 */
  collectorOnline: true,
};

function appReducer(state, action) {
  switch (action.type) {
    case 'SET_TIME_RANGE':
      return { ...state, timeRange: action.payload };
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
 */
export function AppProvider({ children }) {
  const [state, dispatch] = useReducer(appReducer, initialState);
  useEffect(() => {
    fetchSettings()
      .then((data) => {
        const on = !!(data?.redactUserData ?? data?.collection?.redactUserData);
        setObsRedactUserData(on);
        // 缺字段一律视为开启（保持现状），避免后端未升级时误隐藏 AI 洞察。
        setObsAiInsightsEnabled(data?.aiInsightsEnabled !== false);
      })
      .catch(() => {});
  }, []);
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
