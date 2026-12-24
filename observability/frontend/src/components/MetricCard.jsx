import React from 'react';
import MiniSpark from './charts/MiniSpark';
import DataSourceStatusBadge from './DataSourceStatusBadge';
import { formatChartNumber, isDiscreteDisplayUnit } from '../pages/metric-monitor/metricMonitorModel';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';
import './skeleton.css';

/**
 * MetricCard — KPI 指标卡片
 *
 * 参照 dashboard-v15 metric-card:
 * - 指标名 + 图标
 * - 主数值 28px 700 字重
 * - 环比变化（绿↓好 / 红↑差）
 * - 副指标 12px 灰色
 * - Mini Spark 折线图（32px 高）
 *
 * Props:
 * - label: 指标名称
 * - primaryLabel: 主指标短标签（大号数字是什么指标），空则不渲染（由 presentDashboardCard 判定）
 * - icon: 图标（emoji 字符串）
 * - value: 主数值
 * - unit: 单位
 * - delta: 环比变化文本（如 '↑ 12.3%'）。**锚定在曲线区块的右上角**（`position:'absolute'; top:0; right:0`，
 *   见 `data-testid="card-spark-block"`），与曲线顶部的距离是固定值 —— 因此**不受主数值下方 0~2 行副指标的影响**，
 *   永远贴着曲线。不再是卡片左侧的独立描述行，也不再挂在主数值那一行（挂数值行时，副指标一多就把 delta 顶离曲线）。
 *   无曲线数据时退化为单独的右对齐小字行。
 * - deltaUp: true=红色（变差）, false=绿色（变好）, null=灰色（仅观察）
 * - deltaNote: 变化口径说明（如 '所选时间内'）—— 只在 delta 的 tooltip 里出现，不占卡片正面
 * - subLines: 副指标文本数组（一行一项，由大屏 presentDashboardCard 生成）
 * - sparkData: mini spark 数据 number[]
 * - sparkColor: mini spark 颜色
 * - empty: true 时显示 Empty 占位
 * - emptyText: 空状态文本
 * - loading: true 且 empty 时渲染**骨架占位**而不是「暂无数据」（0915）
 *   ——「还没拿到数」≠「确实没有数」：首屏 batch 未返回时不能对用户宣称无数据。
 *   加载期间同时抑制数据源徽章、曲线与变化标注（没有数就没有形）。
 */
function formatCardValue(value, unit) {
  if (value == null || value === '' || value === '-') return value;
  if (!isDiscreteDisplayUnit(unit)) return value;
  if (typeof value === 'string' && /[^\d.+eE-]/.test(value.trim())) return value;
  return formatChartNumber(value, 0);
}

function MetricCard({
  label,
  primaryLabel,
  catalogMetricName,
  scopeTag,
  titleReviewWarning,
  applicabilityBanner,
  icon,
  value,
  unit,
  delta,
  deltaUp,
  deltaNote,
  subLines,
  sourceUpdate,
  coverageFooter,
  sparkData,
  sparkColor,
  sourceStatus,
  sourceStatusLabel,
  metricId,
  clockSkewRejectionCount = null,
  empty = false,
  emptyText = '暂无',
  loading = false,
  title,
}) {
  useI18n();
  // 「要显示骨架」= 正在加载 **且** 没有值可显示。有值时即使正在刷新也照常显示旧值，
  // 否则每次全局刷新都会把已看到的数据闪成骨架。
  const showSkeleton = Boolean(loading && empty);
  const hasSpark = !empty && Array.isArray(sparkData) && sparkData.length > 0;
  // 语义色：变差=红、变好=绿、仅观察=灰（与卡片内其它红绿保持同一套 token）
  const deltaColor = deltaUp === true ? '#ff4d4f'
    : deltaUp === false ? '#52c41a'
    : 'rgba(0,0,0,.45)';
  // 标注文字样式（两处复用：曲线右上角的绝对定位版 + 无曲线时的右对齐行版）
  const deltaTextStyle = {
    fontSize: 11,
    fontFamily: "'JetBrains Mono', monospace",
    color: deltaColor,
    whiteSpace: 'nowrap',
    lineHeight: 1.2,
  };
  // 曲线顶部相对区块顶部的固定偏移：标注行高 11px × 1.2 ≈ 13.2px，取 15px ⇒ 标注底边距曲线顶约 2px。
  // 这个距离是**常量**，不随卡片内容变化，所以 delta 永远贴着曲线右上角。
  const DELTA_BAND = 15;
  return (
    <div
      title={title || undefined}
      style={{
        background: '#fff',
        borderRadius: 8,
        boxShadow: '0 1px 2px rgba(0,0,0,.03), 0 1px 6px -1px rgba(0,0,0,.02), 0 2px 4px rgba(0,0,0,.02)',
        padding: 20,
        cursor: 'default',
        transition: 'all .2s',
        border: '1px solid transparent',
        display: 'flex',
        flexDirection: 'column',
        gap: 4,
      }}
      onMouseEnter={(e) => {
        e.currentTarget.style.borderColor = '#1677ff';
        e.currentTarget.style.boxShadow = '0 2px 12px rgba(22,119,255,.12)';
        e.currentTarget.style.transform = 'translateY(-1px)';
      }}
      onMouseLeave={(e) => {
        e.currentTarget.style.borderColor = 'transparent';
        e.currentTarget.style.boxShadow = '0 1px 2px rgba(0,0,0,.03), 0 1px 6px -1px rgba(0,0,0,.02)';
        e.currentTarget.style.transform = 'translateY(0)';
      }}
    >
      {/* 指标名 + 图标 */}
      <div
        style={{
          fontSize: 13,
          color: 'rgba(0,0,0,.65)',
          marginBottom: 4,
          display: 'flex',
          alignItems: 'flex-start',
          justifyContent: 'space-between',
          gap: 8,
        }}
      >
        <span style={{ display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap', minWidth: 0 }}>
          <span>{label}</span>
          {scopeTag && (
            <span
              data-testid="metric-card-scope"
              style={{
                fontSize: 10,
                padding: '1px 6px',
                borderRadius: 999,
                background: '#f5f5f5',
                color: 'rgba(0,0,0,.55)',
                border: '1px solid #e8e8e8',
                whiteSpace: 'nowrap',
                lineHeight: 1.4,
              }}
            >
              {scopeTag}
            </span>
          )}
          {titleReviewWarning && (
            <span
              data-testid="card-title-review-warning"
              title={typeof titleReviewWarning === 'string' ? titleReviewWarning : undefined}
              style={{
                fontSize: 10,
                padding: '1px 6px',
                borderRadius: 999,
                background: '#fffbe6',
                color: '#ad6800',
                border: '1px solid #ffe58f',
                whiteSpace: 'nowrap',
                lineHeight: 1.4,
              }}
            >
              {phrase('标题待人工复核')}
            </span>
          )}
        {Number.isSafeInteger(clockSkewRejectionCount) && clockSkewRejectionCount > 0 && (
          <span
            data-testid="metric-clock-skew-rejections"
            role="status"
            aria-label={phrase('因时钟偏移剔除 {0} 条', [clockSkewRejectionCount])}
            title={phrase('累计拒绝台账计数，不随当前指标查询时间窗筛选')}
            style={{
              display: 'inline-flex',
              alignItems: 'center',
              marginLeft: 8,
              padding: '1px 7px',
              borderRadius: 999,
              color: '#ad6800',
              background: '#fff7e6',
              border: '1px solid #ffd591',
              fontSize: 10,
              lineHeight: 1.5,
              whiteSpace: 'nowrap',
            }}
          >
            {phrase('因时钟偏移剔除 {0} 条', [clockSkewRejectionCount])}
          </span>
        )}
        </span>
        <span style={{ display: 'flex', alignItems: 'center', gap: 6, flexShrink: 0, whiteSpace: 'nowrap' }}>
          {/* 加载期间不渲染徽章：徽章是「数据源状态」的结论，数还没到就不该下结论 */}
          {sourceStatus && !showSkeleton && (
            <DataSourceStatusBadge status={sourceStatus} label={sourceStatusLabel} compact showValue={false} />
          )}
          {icon && <span style={{ fontSize: 16 }}>{icon}</span>}
        </span>
      </div>

      {/* 原始目录指标名称：自定义标题与目录指标名不同时始终并列显示，防止误导（D13） */}
      {catalogMetricName && String(catalogMetricName).trim() !== String(label || '').trim() && (
        <div
          data-testid="metric-card-catalog-name"
          style={{ fontSize: 11, color: 'rgba(0,0,0,.45)', marginTop: -2, marginBottom: 2 }}
        >
          {catalogMetricName}
        </div>
      )}

      {/* 主数值 + 单位（变化标注不在这行：见下方曲线区块，避免被副指标顶离曲线） */}
      <div style={{ display: 'flex', alignItems: 'flex-end', gap: 6, minWidth: 0 }}>
        {showSkeleton ? (
          // 加载态：明确是「正在取数」，不是「没有数据」
          <div
            data-testid="metric-card-skeleton"
            role="status"
            aria-live="polite"
            style={{ display: 'flex', alignItems: 'flex-end', gap: 8, minWidth: 0 }}
          >
            <span
              className="obs-skeleton-bar"
              aria-hidden="true"
              style={{ width: 96, height: 26, borderRadius: 5 }}
            />
            <span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)', marginBottom: 3 }}>{phrase('加载中…')}</span>
          </div>
        ) : empty ? (
          <span
            style={{
              fontSize: 28,
              fontWeight: 700,
              lineHeight: 1.2,
              color: 'rgba(0,0,0,.25)',
            }}
          >
            {emptyText}
          </span>
        ) : (
          <>
            <span
              style={{
                fontSize: 28,
                fontWeight: 700,
                lineHeight: 1.2,
                color: 'rgba(0,0,0,.88)',
                whiteSpace: 'nowrap',
              }}
            >
              {formatCardValue(value, unit)}
            </span>
            {unit && (
              <span
                style={{
                  fontSize: 13,
                  fontWeight: 400,
                  color: 'rgba(0,0,0,.45)',
                  marginBottom: 3,
                  whiteSpace: 'nowrap',
                }}
              >
                {unit}
              </span>
            )}
          </>
        )}
        {/* 变化标注不在这行：它锚定在曲线区块的右上角（见下方 card-spark-block），
            否则主数值下方每多一行副指标，就会把 delta 往远离曲线的方向顶一次。
            「所选时间内」这类口径说明只进 tooltip，不在卡片正面占字。 */}
      </div>

      {/* 主指标短标签：说明上面的大号数字是什么指标（未配置/与标题重复时不渲染） */}
      {primaryLabel && (
        <div style={{ fontSize: 12, color: 'rgba(0,0,0,.45)', marginTop: 2 }}>
          {primaryLabel}
        </div>
      )}

      {/* 副指标：一行一项，避免多个副指标挤在同一行被折行截断 */}
      {Array.isArray(subLines) && subLines.length > 0 && (
        <div style={{ fontSize: 12, color: 'rgba(0,0,0,.45)', marginTop: 2 }}>
          {subLines.map((line, index) => (
            <div key={line + index} style={{ marginTop: index === 0 ? 0 : 2 }}>{line}</div>
          ))}
        </div>
      )}

      {sourceUpdate}

      {applicabilityBanner}

      {coverageFooter}

      {metricId && (
        <code style={{ fontSize: 9, color: '#8c8c8c', marginTop: 2 }}>{metricId}</code>
      )}

      {/* 曲线区块：变化标注锚在本区块的**右上角**（固定距离），因而永远紧贴曲线 ——
          与主数值下方挂了 0 行还是 2 行副指标完全无关（挂在数值行的写法就会被副指标顶离曲线）。
          曲线本身仍是整行宽度：标注只向上吃一条纵向预留带，不占横向空间。 */}
      {hasSpark && (
        <div data-testid="card-spark-block" style={{ position: 'relative', marginTop: 4, minWidth: 0 }}>
          {delta && (
            <span
              data-testid="card-delta"
              title={deltaNote || undefined}
              style={{ ...deltaTextStyle, position: 'absolute', top: 0, right: 0 }}
            >
              {delta}
            </span>
          )}
          <div
            data-testid="card-spark"
            style={{ height: 32, marginTop: delta ? DELTA_BAND : 0, minWidth: 0 }}
          >
            <MiniSpark data={sparkData} color={sparkColor} />
          </div>
        </div>
      )}

      {/* 无曲线数据时标注无处可锚，退化为单独的右对齐小字行。
          加载期间整条抑制：数还没到就没有「环比」可言（否则会显示旧值的百分比）。 */}
      {!showSkeleton && !hasSpark && delta && (
        <div data-testid="card-delta-row" style={{ display: 'flex', justifyContent: 'flex-end', marginTop: 4 }}>
          <span data-testid="card-delta" title={deltaNote || undefined} style={deltaTextStyle}>
            {delta}
          </span>
        </div>
      )}
    </div>
  );
}

export default MetricCard;
