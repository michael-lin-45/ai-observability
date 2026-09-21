import { useMemo } from 'react';
import { useInsightSnapshot } from '../context/InsightSnapshotContext';
import { toMetricRows } from '../services/insightAdapters';

/**
 * useInsightCatalogRows — 从**共享快照的全目录覆盖**里取指定指标行（P2-4 新增）。
 *
 * ★ 为什么需要它（而不是让 Tab 自己再调一个接口）：
 *   设计 §4.1 要求「同一次页面访问共享一套坐标」。但某些 Tab 必须展示
 *   **不属于本 Tab 规则**的目录项，例如：
 *     - 业务转化漏斗要引 BUS-020（`WAITING_EXTERNAL`）来说明「真实办结率尚不可得」；
 *     - 准确率要引 QLT-003/025/026（`WAITING_EXTERNAL`）来说明「真实评测尚未接入」。
 *   这些 ID 没有规则、因而不在 `/v2/tabs/{key}` 切片里。若为它们单独发请求，
 *   就会引入第二个时间窗与第二个快照版本 —— 正是 I-34/I-35「同页两套时点」的成因。
 *   共享快照的 `coverage` 本就是**全 96 项逐项清点**，直接在这里查即可。
 *
 * ★ 只读、不改写：`coverage` 行与切片行字段同名，因此统一走 `toMetricRows`
 *   归一成同一种行结构，组件不必区分「这行来自切片还是目录」。
 *
 * @param {string[]} metricIds 需要的目录 ID
 * @returns {{ rowsById: Map<string, object>, rows: object[], missing: string[] }}
 *   `missing` 是**目录里根本没有**的 ID —— 调用方须显式呈现，
 *   不得把「目录没有这一项」与「这一项没数据」混为一谈。
 */
export default function useInsightCatalogRows(metricIds) {
  const { coverage } = useInsightSnapshot();
  /** 依赖用 join：调用方常传字面量数组，直接进依赖会让每次渲染都重算 */
  const key = Array.isArray(metricIds) ? metricIds.join(',') : '';

  return useMemo(() => {
    const ids = key ? key.split(',') : [];
    const normalized = toMetricRows(coverage);
    const byId = new Map();
    normalized.forEach((row) => {
      if (row.metricId) byId.set(row.metricId, row);
    });
    const rows = ids.map((id) => byId.get(id) || null).filter(Boolean);
    const missing = ids.filter((id) => !byId.has(id));
    return { rowsById: byId, rows, missing };
  }, [coverage, key]);
}
