import React, { createContext, useCallback, useContext, useEffect, useState } from 'react';
import { fetchDisplayConfig, saveDisplayConfig } from '../../api/client';
import { useAuth } from '../../security/AuthContext';

const DisplayConfigContext = createContext(null);

/**
 * 展示配置读取需要 OBS_DISPLAY_CONFIG_READ。它是监控页的渲染输入，VIEWER 也已默认授予；
 * 但自定义角色可能没有该权限，所以这里按权限决定是否发起请求，而不是发出去吃 403 再回落默认。
 */
function useDisplayConfigState() {
  const auth = useAuth();
  const [config, setConfig] = useState(null);
  const [error, setError] = useState(null);
  const canRead = auth.hasPermission ? auth.hasPermission('OBS_DISPLAY_CONFIG_READ') : true;

  const reload = useCallback(async () => {
    if (!canRead) return null;
    try {
      const data = await fetchDisplayConfig();
      setConfig(data);
      setError(null);
      return data;
    } catch (err) {
      setError(err.message);
      throw err;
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

  return { config, error, reload, save };
}

export function DisplayConfigProvider({ children }) {
  const value = useDisplayConfigState();
  return <DisplayConfigContext.Provider value={value}>{children}</DisplayConfigContext.Provider>;
}

export function useDisplayConfig() {
  return useContext(DisplayConfigContext) || {
    config: null,
    error: null,
    reload: async () => null,
    save: async (next) => next,
  };
}
