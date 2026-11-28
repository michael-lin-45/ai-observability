import React from 'react';
import Empty from 'antd/es/empty';
import Table from 'antd/es/table';
import Tag from 'antd/es/tag';
import Typography from 'antd/es/typography';
import { toInvocationRows } from '../services/insightAdapters';
import { useI18n } from '../i18n/I18nProvider';
import { phrase, localizeColumns } from '../i18n/phrases';

const { Text } = Typography;

const CATEGORY_COLOR = { rag: 'purple', tool: 'blue', skill: 'cyan', mcp: 'geekblue' };

/**
 * InvocationTable — 通用外部调用表格
 *
 * 被「全部 / RAG / 工具函数 / SKILL / MCP」多段复用，对齐 MCP 表列：
 *   工具 / 调用 / 成功 / 失败 / 平均 / P95 / 错误率 / 典型错误
 *
 * 内部经 toInvocationRows 归一（兼容后端 InvocationRecord VO 字段 callCount 等）。
 *
 * Props:
 * - dataSource: 原始调用记录数组（InvocationRecordMock 或 VO）
 * - showCategory: 是否显示「类别」列（默认 true；SKILL/MCP 单段可传 false）
 * - demo: mock 回退角标
 * - emptyText: 空态文案（缺省「暂无调用数据」；真实/DEMO 分区需给出各自口径说明）
 */
function InvocationTable({
  dataSource = [], showCategory = true, demo = false, emptyText = '暂无调用数据',
}) {
  useI18n();
  const rows = toInvocationRows(dataSource);

  if (rows.length === 0) {
    return <Empty description={phrase(emptyText)} image={Empty.PRESENTED_IMAGE_SIMPLE} />;
  }

  const columns = [
    ...(showCategory
      ? [{
          title: phrase('类别'), dataIndex: 'category', width: 100,
          render: (c) => <Tag color={CATEGORY_COLOR[c] || 'default'}>{c}</Tag>,
        }]
      : []),
    { title: phrase('工具'), dataIndex: 'name', render: (v) => <Text code>{v}</Text> },
    { title: phrase('调用'), dataIndex: 'calls', key: 'calls', align: 'right' },
    { title: phrase('成功'), dataIndex: 'success', key: 'success', align: 'right', render: (v) => <span style={{ color: '#52c41a' }}>{v}</span> },
    {
      title: phrase('失败'), dataIndex: 'failed', key: 'failed', align: 'right',
      render: (v) => <span style={{ color: v > 0 ? '#ff4d4f' : 'inherit' }}>{v}</span>,
    },
    { title: phrase('平均(ms)'), dataIndex: 'avgLatencyMs', key: 'avgLatencyMs', align: 'right' },
    { title: 'P95(ms)', dataIndex: 'p95LatencyMs', key: 'p95LatencyMs', align: 'right' },
    {
      title: phrase('错误率'), dataIndex: 'errorRate', key: 'errorRate', align: 'right',
      render: (v) => <Tag color={v > 5 ? 'red' : 'green'}>{v}%</Tag>,
    },
    {
      title: phrase('典型错误'), dataIndex: 'typicalError',
      render: (t) => <span style={{ color: 'rgba(0,0,0,.45)' }}>{t || '—'}</span>,
    },
  ];

  return (
    <Table
      dataSource={rows}
      rowKey={(r) => `${r.category || ''}:${r.name}`}
      pagination={false}
      size="small"
      columns={localizeColumns(columns)}
    />
  );
}

export default InvocationTable;
