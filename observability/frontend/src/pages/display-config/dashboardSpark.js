import { collectMetricIds } from './displayFormula';
import { DASHBOARD_ALIAS_METRICS } from './evaluateDashboard';
import {
  formatDeltaSemantic,
  metricDirection,
  reduceMetricResult,
  toDisplayValue,
  toMetricView,
} from '../metric-monitor/metricMonitorModel';

const PERCENTILE = /^(P50|P95|P99)\(([A-Z]{2,8}-\d{3})\)$/;

export function primarySparkSeries(expr, result, catalogEntry) {
  const formula = String(expr || '').trim();
  const percentile = formula.match(PERCENTILE);
  if (percentile) {
    const field = percentile[1].toLowerCase();
    // Timer cards aggregate all model/dimension series at each timestamp for
    // the main value. Build the percentile spark from that same reduction;
    // returning every raw dimension point would otherwise make the curve say
    // something different from the number above it.
    if (catalogEntry?.instrument === 'TIMER') {
      const byTimestamp = new Map();
      sortedPoints(result).forEach((point) => {
        const timestamp = point.timestamp;
        if (!byTimestamp.has(timestamp)) byTimestamp.set(timestamp, []);
        byTimestamp.get(timestamp).push(point);
      });
      return [...byTimestamp.values()]
        .map((points) => reduceMetricResult(catalogEntry, { status: 'FRESH', points })?.[field])
        .filter((value) => value != null && Number.isFinite(Number(value)))
        .map(Number);
    }
    return sortedPoints(result)
      // ⚠️ 必须先显式排除 null/undefined 再转数字：`Number(null) === 0` 且 0 是 finite，
      // 直接 `.map(Number).filter(isFinite)` 会把「该桶没有样本」静默变成「值为 0」——
      // 后果是曲线被大量虚假 0 拉平，且末点恒为 0（最近的桶常常是空的）。
      // 0913 实测 `P95(RUN-003)`/`P95(RUN-004)` 的 sparkData 里 71 个点只有 14 个是真实值，
      // 其余 57 个都是这样漏出来的 0 —— 这也正是它们"有曲线却无变化标注"的真因。
      // 与非百分位分支（下方 `value != null && Number.isFinite(Number(value))`）口径对齐。
      .map((point) => (point?.[field] == null ? null : Number(point[field])))
      .filter((value) => value != null && Number.isFinite(value));
  }
  let ids = [];
  try {
    ids = collectMetricIds(formula)
      .map((id) => DASHBOARD_ALIAS_METRICS[id] || id)
      .filter((id) => id && id !== 'WINDOW_SECONDS' && !String(id).startsWith('COCKPIT.'));
  } catch {
    return [];
  }
  if (ids.length !== 1) return [];
  return (toMetricView(catalogEntry || { metricId: ids[0] }, result).points || [])
    .map((point) => point.value)
    .filter((value) => value != null && Number.isFinite(Number(value)))
    .map(Number);
}

/**
 * 窗口变化率 —— 基准取**首个非零值**，而不是首点。
 *
 * 窗口起始的几个 5m 桶常常是空桶（该桶无请求/无样本，计数口径下取值为 0）。
 * 拿首点当基准会让整卡直接放弃标注 —— 0913 实测 4 张无 delta 的卡全部栽在这一行
 * （REL-016：72 点里仅 16 个非零、首 8 个全 0；P95(RUN-003)/P95(RUN-004) 同理）。
 * 监控页对应的口径就是 `points.find((point) => point.value !== 0)`，这里与之对齐。
 *
 * 末点刻意**保持原样**：末尾的 0 可能是真实归零（QLT-011 从 50 降到 0，应报 -100%），
 * 跳过它会抹掉真实信号。
 */
export function windowChangePct(series) {
  const values = (series || []).filter((value) => Number.isFinite(Number(value))).map(Number);
  if (values.length < 2) return null;
  const baseIndex = values.findIndex((value) => value !== 0);
  if (baseIndex < 0) return null; // 整段全 0 ⇒ 没有可比基准
  const first = values[baseIndex];
  const last = values[values.length - 1];
  return ((last - first) / Math.abs(first)) * 100;
}

/**
 * 由 spark 序列算出「变化标注」的展示对象。
 *
 * ⚠️ 大屏卡片请优先使用 `presentDashboardDelta`（带同源门禁），不要直接调用本函数。
 */
export function presentWindowChange(series, catalogEntry) {
  const deltaPct = windowChangePct(series);
  const semantic = formatDeltaSemantic(deltaPct, metricDirection(catalogEntry));
  if (deltaPct == null) {
    return { text: null, deltaUp: null, note: null };
  }
  return {
    text: semantic.text,
    deltaUp: semantic.good == null ? null : !semantic.good,
    note: '所选时间内',
  };
}

/**
 * 大屏卡片的变化标注 —— 比 `presentWindowChange` 多一道**同源门禁**。
 *
 * 背景：一张卡上的三个信号本来就不是同源的 ——
 *   主数值 / 曲线 ← `evaluateFormula` ← `reduceMetricResult`（**会查 seriesCount**）
 *   delta        ← `toMetricView`（**不查 seriesCount**，按时间戳混算多维度）
 * 于是会造出「主数值判空 ⇒ 曲线不画，delta 却照算」的组合：
 * 0913 实测 RUN-006 被判 `MULTI_DIMENSION`（主数值为空、曲线不画），却仍标出 ↑15.0%
 * —— 那个百分比是 `toMetricView` 把两个维度混算得来的。
 *
 * 卡片上的主数值与变化标注必须在说同一件事，所以主数值为空（`empty`）时一律不给 delta。
 */
export function presentDashboardDelta(series, catalogEntry, { empty } = {}) {
  if (empty) return { text: null, deltaUp: null, note: null };
  return presentWindowChange(series, catalogEntry);
}

export function sparkDisplaySeries(expr, result, catalogEntry) {
  const formula = String(expr || '').trim();
  if (PERCENTILE.test(formula)) {
    return primarySparkSeries(formula, result, catalogEntry)
      .map((value) => toDisplayValue(value, catalogEntry))
      .filter((value) => value != null && Number.isFinite(Number(value)));
  }
  return primarySparkSeries(formula, result, catalogEntry);
}

function sortedPoints(result) {
  return (Array.isArray(result?.points) ? result.points : [])
    .slice()
    .sort((left, right) => new Date(left.timestamp).getTime() - new Date(right.timestamp).getTime());
}
