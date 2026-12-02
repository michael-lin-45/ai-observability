export const DEFAULT_PAGE_SIZE = 20;

export const STATUS_META = {
  AVAILABLE: { label: '可用', color: 'success' },
  PROXY: { label: '代理指标', color: 'processing' },
  WAITING_SOURCE: { label: '等待数据源', color: 'warning' },
  WAITING_EXTERNAL: { label: '等待外部系统', color: 'default' },
  WAITING_EVALUATION: { label: '等待评测', color: 'purple' },
  NOT_IMPLEMENTED: { label: '未实现', color: 'error' },
  UNAVAILABLE: { label: '不可用', color: 'error' },
};

export function buildDictionaryQuery(filters = {}, page = 0, size = DEFAULT_PAGE_SIZE) {
  const query = {};
  Object.entries(filters).forEach(([key, raw]) => {
    if (Array.isArray(raw)) {
      const values = [...new Set(raw.filter((value) => value && value !== 'all'))];
      if (values.length) query[key] = values;
      return;
    }
    const value = typeof raw === 'string' ? raw.trim() : raw;
    if (value !== undefined && value !== null && value !== '' && value !== 'all') {
      query[key] = value;
    }
  });
  return { ...query, page, size };
}

export function buildExportQuery(filters = {}, version = 'ACTIVE') {
  const { page, size, ...query } = buildDictionaryQuery(filters);
  return { ...query, version };
}

export function createNewMetricDraft() {
  return {
    metricId: '',
    displayName: '',
    dimension: '',
    subDimension: '',
    dataSource: '',
    implementationMethod: '',
    collection: '',
    businessPriority: 'MEDIUM',
    implementationPriority: 'STANDARD',
    implementationStatus: 'WAITING_SOURCE',
    payload: {},
  };
}

export function facetOptions(values = []) {
  return values.map((value) => ({ label: value, value }));
}
