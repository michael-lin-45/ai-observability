import { useAppContext } from '../context/AppContext';
import { useAuth } from '../security/AuthContext';
import { DEMO_METRIC_RANGE, STANDARD_METRIC_RANGE_MS } from '../lib/metricDisplayWindow';

export const DEFAULT_METRIC_RANGE = '24h';

export function metricDisplayRange(state, demoEnabled) {
  const selected = demoEnabled ? state.demoMetricTimeRange : state.timeRange;
  if (Object.hasOwn(STANDARD_METRIC_RANGE_MS, selected)) return selected;
  return demoEnabled ? DEMO_METRIC_RANGE : DEFAULT_METRIC_RANGE;
}

export default function useMetricDisplayRange() {
  const auth = useAuth();
  const { state } = useAppContext();
  return metricDisplayRange(state, auth?.featureFlags?.demoMetricWindow7d === true);
}
