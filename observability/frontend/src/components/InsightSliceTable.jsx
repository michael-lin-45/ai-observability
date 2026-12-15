import React from 'react';
import Table from 'antd/es/table';
import Empty from 'antd/es/empty';
import { Mono, StateTag, PointAgeCell } from './insightSliceAtoms';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import { useI18n } from '../i18n/I18nProvider';
import { localizeColumns, phrase } from '../i18n/phrases';
import { metricDisplayName } from '../i18n/metricPresentation';

/**
 * InsightSliceTable — 受治理切片明细表的共用列与容器（P2-3 抽取）。
 *
 * ★ 抽取理由：`COMMON_COLUMNS` 原先内嵌在 `AgentPerfTab`，每一列都对应一条实测纪律：
 *   值列有值才着色（缺值为 `—`）、状态列四态分色、切片列必须写「取自 N 个切片最差者」、
 *   阈值列只能用后端出的短短语（`thresholdPhrase`）。第 3 个 Tab 再抄一遍必然漂移。
 *
 * ★ 「数据点时刻」取代原「最新点」列（★ I-42）：
 *   原列渲染 `ageSeconds`，而它是**源级**基准、同一次查询里所有行相同 ——
 *   实测 token 切片 4 行完全相同（70,697s），却把 `RUN-024`（末点 16:10）的 22.2 小时
 *   陈旧报成 19.6 小时。改渲染 `pointAgeSeconds`，无观测点时显式写「时刻未知」。
 */

/** 通用列：**不含**「切片标识」列，调用方把它拼在最前，各 Tab 按维度自定。 */
export const SLICE_COMMON_COLUMNS = [
  {
    title: '指标',
    key: 'metric',
    render: (_, row) => (
      <span style={{ fontSize: 12 }}>
        <span style={{ fontWeight: 600 }}>{phrase(metricDisplayName(row))}</span>
        <span style={{ marginLeft: 6, color: 'rgba(0,0,0,.45)' }}>{row.metricId}</span>
      </span>
    ),
  },
  {
    title: '统计量 / 窗',
    key: 'statistic',
    align: 'center',
    render: (_, row) => (
      <span style={{ fontSize: 11, color: 'rgba(0,0,0,.65)' }}>
        {row.statistic || '—'}（{row.statisticWindow || '—'}）
      </span>
    ),
  },
  {
    title: '值',
    key: 'value',
    align: 'right',
    render: (_, row) => (
      <Mono style={{ color: row.hasValue ? 'inherit' : 'rgba(0,0,0,.25)' }}>{row.valueText}</Mono>
    ),
  },
  {
    title: '状态',
    key: 'state',
    align: 'center',
    render: (_, row) => <StateTag text={row.stateText} />,
  },
  {
    title: '样本',
    key: 'sampleSize',
    align: 'center',
    render: (_, row) => <Mono>{row.sampleSize ?? '—'}</Mono>,
  },
  {
    title: '切片',
    key: 'scope',
    render: (_, row) => (
      <span style={{ fontSize: 11, color: 'rgba(0,0,0,.65)' }}>
        {row.scopeText}
        {row.sliceCount > 1 ? `（${phrase('取自 {0} 个切片最差者', [row.sliceCount])}）` : ''}
      </span>
    ),
  },
  {
    title: '数据点时刻',
    key: 'pointAge',
    align: 'center',
    render: (_, row) => <PointAgeCell row={row} />,
  },
  {
    title: '阈值',
    key: 'threshold',
    render: (_, row) => (
      <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>
        {/* 只用后端出的短短语：前端二次拼装必然与后端漂移（I-38） */}
        {row.thresholdPhrase || row.thresholdNote || phrase('未定义')}
      </span>
    ),
  },
  {
    title: '责任域',
    key: 'owner',
    render: (_, row) => (
      <span style={{ fontSize: 11, color: 'rgba(0,0,0,.65)' }}>{row.responsibilityDomain || '—'}</span>
    ),
  },
];

/** 把「切片标识列」拼在通用列之前。 */
export function sliceColumns(firstColumn) {
  return [firstColumn, ...SLICE_COMMON_COLUMNS];
}

export function insightTableColumns(columns, diagnostics) {
  if (diagnostics) return columns;
  const technical = new Set(['statistic', 'sampleSize', 'scope', 'pointAge', 'threshold', 'owner']);
  return columns.filter(({ key }) => !technical.has(key)).map((column) => {
    if (column.key === 'metric') return {
      ...column,
      render: (_, row) => <span className="ix-table-metric">{phrase(metricDisplayName(row))}</span>,
    };
    if (column.key === 'value') return {
      ...column, width: 164,
      render: (_, row) => (
        <span className="ix-table-value">
          {row.valueText}{row.hasValue && (row.partial || row.sliceCount > 1) && <small>{phrase('部分来源')}</small>}
        </span>
      ),
    };
    if (column.key === 'state') return { ...column, width: 116,
      render: (_, row) => <StateTag text={row.stateText === '当窗无观测点' ? phrase('暂无数据') : row.stateText} /> };
    return column;
  });
}

/**
 * 明细表容器：统一空态文案与分页口径（不分页 —— 本表是「当窗有哪些行」的完整清单，
 * 分页会让「行数」与「切片行数」的对账关系失真）。
 */
export default function InsightSliceTable({ testId, columns, rows, emptyText }) {
  useI18n();
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  return (
    <Table
      /* UI 重设计 2026-09-18：表头从 antd 缺省（14px 深字白底）退成「栏位说明」
         （11px 灰 + 浅底 + 字距）—— 原来表头与表体几乎同重，抢了数据的注意力。
         类名只影响表现，`data-testid` / `data-row-count` 一个不动。 */
      className="ix-table"
      data-testid={testId}
      data-row-count={rows.length}
      columns={localizeColumns(insightTableColumns(columns, diagnostics))}
      dataSource={rows}
      pagination={false}
      size="middle"
      scroll={{ x: diagnostics ? 940 : 500 }}
      rowKey={(row) => `${row.metricId}|${row.scopeText}`}
      locale={{
        emptyText: <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={phrase(diagnostics && emptyText ? emptyText : '所选时段暂无数据')} />,
      }}
    />
  );
}
