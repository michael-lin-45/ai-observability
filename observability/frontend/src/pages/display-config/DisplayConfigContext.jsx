import React, { createContext, useCallback, useContext, useEffect, useState } from 'react';
import { fetchDisplayConfig, saveDisplayConfig } from '../../api/client';

const DisplayConfigContext = createContext(null);

export function DisplayConfigProvider({ children }) {
  const [config, setConfig] = useState(null);
  const [error, setError] = useState(null);

  const reload = useCallback(async () => {
    try {
      const data = await fetchDisplayConfig();
      setConfig(data);
      setError(null);
      return data;
    } catch (err) {
      setError(err.message);
      throw err;
    }
  }, []);

  useEffect(() => {
    reload().catch(() => {});
    const timer = setInterval(() => {
      reload().catch(() => {});
    }, 5000);
    return () => clearInterval(timer);
  }, [reload]);

  const save = useCallback(async (next) => {
    const saved = await saveDisplayConfig(next);
    setConfig(saved);
    return saved;
  }, []);

  return (
    <DisplayConfigContext.Provider value={{ config, error, reload, save }}>
      {children}
    </DisplayConfigContext.Provider>
  );
}

export function useDisplayConfig() {
  return useContext(DisplayConfigContext) || {
    config: null,
    error: null,
    reload: async () => null,
    save: async (next) => next,
  };
}
