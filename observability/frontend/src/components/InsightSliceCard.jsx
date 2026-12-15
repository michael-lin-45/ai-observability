import React from 'react';
import Card from 'antd/es/card';
import { pointAgeTextOf } from './insightSliceAtoms';
import { ReasonLines } from './insightPresentation';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';
import { metricDisplayName, metricUnitLabel } from '../i18n/metricPresentation';

/**
 * InsightSliceKpiCard — 受治理切片上的 KPI 卡（P2-3 从 `AgentPerfTab.PerfKpiCard` 抽出）。
 *
 * ★ `kindLabel` 是**量纲标签**（计数 / 时延 / 并发 / 错误率 / Token），不是分类摆件：
 *   四张卡若被当成同一分母下的四个分项，读者会把「时延」与「错误率」相加。
 *
 * ★ 加载中一律显示 `—`，**绝不显示 0**：0 是合法观测，与「还没到」必须可区分（I-16）。
 *
 * ★ 时间文案用 `pointAgeSeconds`（本行数据点时刻），不用源级 `ageSeconds`（I-42）；
 *   没有真实观测点时明说「数据点时刻未知」，不回退成源级年龄。
 *
 * ── UI 重设计 2026-09-18 ────────────────────────────────────────────────────
 * 重设计前这张卡是**四行 11~12px 小字**叠在一个彩色底上：
 *     ① 名称 + 量纲标签   ② 数值（20px）   ③ `RUN-011 · p50（5m） · 样本 7`
 *     ④ `状态 有值 · 数据点 2 分钟前`   ⑤（多切片时）`取自 3 个切片最差者：…`
 * 四行辅助文字字号相同、颜色相同、间距都是 4px ⇒ **没有层级**，
 * 一眼看过去是「一格里一堆字」，而实际上这五条信息的性质完全不同：
 *   ② 是结论、① 是身份、③ 是口径凭据、④ 是新鲜度、⑤ 是范围限定。
 *
 * 现在按性质分档：数值 26px 等宽（主角）→ 身份 12px → 口径/新鲜度/范围 11px 灰。
 * **信息一条没删**（每条都有用例钉着），只是从「同权重堆叠」改成「有层级排布」。
 *
 * ★ 关于「文案一个字都不能动」：本卡的文本被 E2E 逐字比对
 *   （`样本 0` / `状态 有值` / `数据点 2 分钟前` / `取自 N 个切片最差者`），
 *   所以下面每一行的**文本拼接方式与原实现完全一致**，只换外壳的 className。
 */

/**
 * 量纲色：`spec` 只带浅底 `bg`（`#f0f5ff` 这类），顶部色条需要同族深色。
 * 这是**纯表现层映射**，不改各页 `KPI_SPECS` 的数据结构（那是单测的输入）。
 */
const BG_ACCENT = {
  '#f0f5ff': '#1677ff', // 蓝 —— 总览 / 计数
  '#f6ffed': '#52c41a', // 绿 —— 成功 / 产出
  '#fff7e6': '#fa8c16', // 橙 —— 观察
  '#fff2f0': '#ff4d4f', // 红 —— 失败
  '#e6fffb': '#13c2c2', // 青 —— 中性
  '#f9f0ff': '#722ed1', // 紫 —— 比值 / 质量
};

export function InsightSliceKpiCard({ testIdPrefix, spec, row, loading, valueNote }) {
  useI18n();
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  const hasRow = !!row;
  const hasValue = !!row?.hasValue;
  const valueText = !loading && hasValue ? row.valueText : '—';
  const displayUnit = row?.displayUnit ? metricUnitLabel(row.displayUnit.trim()) : '';
  const unitSuffix = displayUnit && valueText?.length > displayUnit.length && valueText.endsWith(displayUnit)
    ? displayUnit : '';
  const stateText = !hasRow ? phrase('目录未纳入') : phrase(row.stateText);
  const dimmed = !hasValue;
  const pointAge = pointAgeTextOf(row);
  const accent = BG_ACCENT[spec.bg];
  const specLabel = phrase(metricDisplayName({ metricId: spec.metricId, displayName: spec.label }));
  const specKindLabel = phrase(spec.kindLabel);

  return (
    <div
      data-testid={`${testIdPrefix}-${spec.metricId}`}
      data-state={hasRow ? row.queryStatus : 'ABSENT'}
      data-has-value={hasValue ? '1' : '0'}
      data-point-age-seconds={row?.pointAgeSeconds == null ? '' : row.pointAgeSeconds}
      className={dimmed ? 'ix-kpi ix-kpi--muted' : 'ix-kpi'}
      style={accent ? { '--ix-accent': accent } : undefined}
    >
      <div className="ix-kpi__top">
        <span className="ix-kpi__label" title={specLabel}>{specLabel}</span>
        {diagnostics && <span className="ix-kpi__kind">{specKindLabel}</span>}
      </div>
      <div className="ix-kpi__value">
        {unitSuffix ? <>
          <span>{valueText.slice(0, -unitSuffix.length)}</span>
          <span className="ix-kpi__unit" data-unit={unitSuffix.trim()}>{unitSuffix}</span>
        </> : valueText}
      </div>
      {diagnostics ? (
        <>
          <div className="ix-kpi__meta">
            {spec.metricId}
            {hasRow && ` · ${row.statistic || '—'}（${row.statisticWindow || '—'}） · ${phrase('样本')} ${row.sampleSize ?? '—'}`}
          </div>
          <div className="ix-kpi__state">
            {phrase('状态')} {loading ? phrase('加载中') : stateText}
            {!loading && pointAge && ` · ${phrase('数据点')} ${pointAge}`}
            {!loading && hasValue && !pointAge && ` · ${phrase('数据点时刻未知')}`}
          </div>
          {!loading && row?.sliceCount > 1 && (
            <div className="ix-kpi__slice">{phrase('取自 {0} 个切片最差者：{1}', [row.sliceCount, row.scopeText])}</div>
          )}
        </>
      ) : !loading && (
        <div className="ix-kpi__state">
          {!hasValue ? phrase('暂无数据') : (stateText === phrase('有值') || row?.queryStatus === 'STALE')
            ? [row.partial || row.sliceCount > 1 ? phrase('部分来源') : null,
              row.sampleLabel ? phrase('已评价 {0} / {1}', row.sampleLabel) : null].filter(Boolean).join(' · ')
            : stateText}
          {hasValue && valueNote && <div>{valueNote}</div>}
        </div>
      )}
    </div>
  );
}

/**
 * InsightWaitingCard — 「需要数据合同才能画」的图位。
 *
 * ★ 显式等待态，**不画替代图**：宁可不呈现，也不拿点级聚合或假分布填充（§5 脚注 / §2.3）。
 *
 * ★ 外壳**必须保留 antd `<Card>`**（2026-09-18 差点改错）：
 *   E2E `e2e-ai-insights-p0.spec.mjs` 用
 *     `page.locator('.ant-card').filter({ has: getByTestId('accuracy-eval-confusion-waiting') })`
 *     `.locator('.ant-card-head-title')` 断言标题含 `QLT-026` / `Cramér's V`。
 *   把它换成自研 `.ix-card` 会让这两条断言**找不到元素**（红在「定位不到」，而不是红在「文案变了」）。
 *   所以本组件只重排**内芯**（`.ix-hold` / `ReasonLines`），外壳与 antd Card 行为保持原样。
 *
 * UI 重设计 2026-09-18：内芯由「三段居中白文」改为「标题 + 分段理由 + 指引」三档，
 *   理由走 `ReasonLines` 分段（I-63），不再是 120+ 字无换行长串。
 */
export function InsightWaitingCard({ testId, title, reason, guidance }) {
  useI18n();
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  if (!diagnostics) return null;
  return (
    <Card title={<span className="ix-card__title">{phrase(title)}</span>} styles={{ body: { padding: 14 } }}>
      <div className="ix-hold" data-testid={testId}>
        <div className="ix-hold__title">{phrase('等待数据合同，本图暂不呈现')}</div>
        {/* ★ 理由走 ReasonLines 分段排版（I-63）：不再拼成「缺什么：{一句话}」的长串 ——
            现场把「状态位 + 缺的合同 + 目录说明」压成 120+ 字无换行的一句，且状态说两遍。 */}
        <ReasonLines reason={reason} />
        {guidance ? <div className="ix-hold__meta">{phrase(guidance)}</div> : null}
      </div>
    </Card>
  );
}

export default InsightSliceKpiCard;
