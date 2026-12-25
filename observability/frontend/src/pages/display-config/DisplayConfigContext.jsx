import React, { createContext, useCallback, useContext, useEffect, useState } from 'react';
import { fetchDisplayConfig, saveDisplayConfig } from '../../api/client';
import { fetchEffectiveDashboard } from '../../api/dashboardTemplates';
import { useAuth } from '../../security/AuthContext';

const DisplayConfigContext = createContext(null);

/**
 * 展示配置读取需要 OBS_DISPLAY_CONFIG_READ；驾驶舱有效布局读取仅需要 OBS_DASHBOARD_READ（D12）。
 * 按权限决定是否发起 /display-config 请求，避免无配置编辑/查看权限的普通用户在驾驶舱页吃 403。
 */
function useDisplayConfigState() {
  const auth = useAuth();
  const [config, setConfig] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const canRead = auth?.hasPermission ? auth.hasPermission('OBS_DISPLAY_CONFIG_READ') : true;
  const canReadDashboard = auth?.hasPermission ? auth.hasPermission('OBS_DASHBOARD_READ') : true;

  const reload = useCallback(async () => {
    if (!canRead) return null;
    setLoading(true);
    try {
      const data = await fetchDisplayConfig();
      setConfig(data);
      setError(null);
      return data;
    } catch (err) {
      setError(err.message);
      throw err;
    } finally {
      setLoading(false);
    }
  }, [canRead]);

  useEffect(() => {
    if (!canRead) return;
    reload().catch(() => {});
  }, [canRead, reload]);

  const save = useCallback(async (next) => {
    const saved = await saveDisplayConfig(next);
    setConfig(saved);
    return saved;
  }, []);

  const fetchEffectiveDashboardForScope = useCallback(async (scopeParams = {}, options = {}) => {
    if (!canReadDashboard) return null;
    return fetchEffectiveDashboard({ ...scopeParams, signal: options.signal });
  }, [canReadDashboard]);

  return {
    config,
    monitor: config?.monitor || null,
    loading,
    error,
    reload,
    refresh: reload,
    save,
    fetchEffectiveDashboardForScope,
  };
}

export function DisplayConfigProvider({ children }) {
  const value = useDisplayConfigState();
  return <DisplayConfigContext.Provider value={value}>{children}</DisplayConfigContext.Provider>;
}

export function useDisplayConfig() {
  return useContext(DisplayConfigContext) || {
    config: null,
    monitor: null,
    loading: false,
    error: null,
    reload: async () => null,
    refresh: async () => null,
    save: async (next) => next,
    fetchEffectiveDashboardForScope: async () => null,
  };
}
