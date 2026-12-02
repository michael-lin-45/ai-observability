import { formatMetricValue } from './insightAdapters';

export function observationRow(row, metricId, observations, systems, displayUnit) {
  if (!observations) return row;
  const result = observations[metricId];
  const hasValue = Number.isFinite(result?.value);
  return {
    ...row,
    metricId,
    hasValue,
    value: hasValue ? result.value : null,
    valueText: hasValue ? formatMetricValue(result.value, undefined, displayUnit) : '—',
    stateText: hasValue ? '有值' : '当窗无观测点',
    queryStatus: hasValue ? 'OBSERVED' : 'NO_DATA',
    partial: hasValue && Array.isArray(systems) && (result.systems?.length ?? 0) < systems.length,
    sampleLabel: hasValue && Number.isFinite(result.eligible) ? [result.rated, result.eligible] : null,
    sliceCount: 0,
  };
}
