import React from 'react';
import MiniSpark from './charts/MiniSpark';
import DataSourceStatusBadge from './DataSourceStatusBadge';
import { formatChartNumber, isDiscreteDisplayUnit } from '../pages/metric-monitor/metricMonitorModel';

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
 * - icon: 图标（emoji 字符串）
 * - value: 主数值
 * - unit: 单位
 * - delta: 环比变化文本（如 '↑ 12.3%'）
 * - deltaUp: true=红色箭头（变差）, false=绿色箭头（变好）, null=无箭头
 * - deltaNote: 变化说明（如 '较昨日'）
 * - subLines: 副指标文本数组（一行一项，由大屏 presentDashboardCard 生成）
 * - sparkData: mini spark 数据 number[]
 * - sparkColor: mini spark 颜色
 * - empty: true 时显示 Empty 占位
 * - emptyText: 空状态文本
 */
function formatCardValue(value, unit) {
  if (value == null || value === '' || value === '-') return value;
  if (!isDiscreteDisplayUnit(unit)) return value;
  if (typeof value === 'string' && /[^\d.+eE-]/.test(value.trim())) return value;
  return formatChartNumber(value, 0);
}

function MetricCard({
  label,
  icon,
  value,
  unit,
  delta,
  deltaUp,
  deltaNote,
  subLines,
  sparkData,
  sparkColor,
  sourceStatus,
  metricId,
  empty = false,
  emptyText = '暂无',
  title,
}) {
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
          alignItems: 'center',
          justifyContent: 'space-between',
        }}
      >
        <span>{label}</span>
        <span style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
          {sourceStatus && <DataSourceStatusBadge status={sourceStatus} compact showValue={false} />}
          {icon && <span style={{ fontSize: 16 }}>{icon}</span>}
        </span>
      </div>

      {/* 主数值 */}
      {empty ? (
        <div
          style={{
            fontSize: 28,
            fontWeight: 700,
            lineHeight: 1.2,
            color: 'rgba(0,0,0,.25)',
          }}
        >
          {emptyText}
        </div>
      ) : (
        <div style={{ fontSize: 28, fontWeight: 700, lineHeight: 1.2, color: 'rgba(0,0,0,.88)' }}>
          {formatCardValue(value, unit)}
          {unit && (
            <span style={{ fontSize: 13, fontWeight: 400, color: 'rgba(0,0,0,.45)', marginLeft: 4 }}>
              {unit}
            </span>
          )}
        </div>
      )}

      {/* 环比变化 */}
      {delta && (
        <div
          style={{
            fontSize: 12,
            marginTop: 4,
            display: 'flex',
            alignItems: 'center',
            gap: 4,
            color: deltaUp === true ? '#ff4d4f'
              : deltaUp === false ? '#52c41a'
              : 'rgba(0,0,0,.45)',
          }}
        >
          {delta}
          {deltaNote && (
            <span style={{ color: 'rgba(0,0,0,.45)' }}>{deltaNote}</span>
          )}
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

      {metricId && (
        <code style={{ fontSize: 9, color: '#8c8c8c', marginTop: 2 }}>{metricId}</code>
      )}

      {/* Mini Spark 折线图 */}
      {!empty && Array.isArray(sparkData) && sparkData.length > 0 && (
        <div style={{ height: 32, marginTop: 4 }}>
          <MiniSpark data={sparkData} color={sparkColor} />
        </div>
      )}
    </div>
  );
}

export default MetricCard;
