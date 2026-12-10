/**
 * 列表页（会话回放 / 链路追踪）统一「时间范围」筛选项与 ISO 8601 换算工具。
 *
 * 默认值为 ''（全部），不传 from 参数，后端走全量静态分页；
 * 选中具体范围时按当前时间减去对应时长生成 ISO from。
 */

const HOUR_MS = 60 * 60 * 1000;
const DAY_MS = 24 * HOUR_MS;

export const LIST_TIME_RANGE_OPTIONS = [
  { value: '', label: '全部', ms: null },
  { value: '1h', label: '1小时内', ms: 1 * HOUR_MS },
  { value: '6h', label: '6小时内', ms: 6 * HOUR_MS },
  { value: '12h', label: '12小时内', ms: 12 * HOUR_MS },
  { value: '1d', label: '1天内', ms: 1 * DAY_MS },
  { value: '7d', label: '7天内', ms: 7 * DAY_MS },
  { value: '30d', label: '30天内', ms: 30 * DAY_MS },
  { value: '90d', label: '90天内', ms: 90 * DAY_MS },
];

const RANGE_MS_BY_VALUE = new Map(
  LIST_TIME_RANGE_OPTIONS
    .filter((opt) => opt.ms != null)
    .map((opt) => [opt.value, opt.ms]),
);

export function resolveTimeRangeFrom(timeRange, nowMs = Date.now()) {
  if (!timeRange) return undefined;
  const ms = RANGE_MS_BY_VALUE.get(timeRange);
  if (ms == null) return undefined;
  return new Date(nowMs - ms).toISOString();
}
