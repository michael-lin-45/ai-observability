/**
 * Token 页同窗两组数字的口径对账（2026-12-13 实页核对）。
 *
 * 「已归属 Token 分布 / 按意图与模型拆解」统计调用 span 上带意图归属的用量，另含只记录在
 * 业务调用包装上的用量；「所选时段模型用量」只统计模型调用记录。两者覆盖同一时间窗却不必相等。
 * 实页曾同时出现 189,506 与 176,615 而没有任何说明 —— 这正是 WP-4 要消除的「同页数字打架」。
 * 页面不替任何一方改数，只把差额与原因说出来。
 */

const finite = value => (Number.isFinite(value) ? value : 0);

/** @returns {{ intentTotal: number, modelTotal: number, diff: number } | null } 相等、缺任一侧或无用量时返回 null。 */
export function tokenSourceReconciliation(usageByIntent, modelTotals) {
  const intentTotal = (usageByIntent || []).reduce((sum, row) => sum
    + finite(row?.inputTokens) + finite(row?.outputTokens), 0);
  const modelTotal = modelTotals?.totalTokens;
  if (!(intentTotal > 0) || !Number.isFinite(modelTotal) || intentTotal === modelTotal) return null;
  return { intentTotal, modelTotal, diff: Math.abs(intentTotal - modelTotal) };
}
