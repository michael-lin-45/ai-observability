import React, { useState, useEffect, useCallback } from 'react';
import Card from 'antd/es/card';
import Empty from 'antd/es/empty';
import Spin from 'antd/es/spin';
import Table from 'antd/es/table';
import ApiErrorAlert from '../components/ApiErrorAlert';
import ReactEChartsCore from '../components/charts/EChart';
import { fetchSatisfaction, fetchMetricBatch } from '../api/client';
import useGlobalRefresh from '../hooks/useGlobalRefresh';

/**
 * SatisfactionTab — 用户满意度 TAB
 *
 * - 满意度分布
 * - QLT-021/022 最终点赞/点踩回答数（回答级反馈事实投影）
 * - QLT-023 有评价回答覆盖率
 * - BUS-001 主动转人工次数
 * - 满意度趋势 / 不满意原因 / 低分会话
 */
function SatisfactionTab() {
  const [loading, setLoading] = useState(true);
  const [satData, setSatData] = useState(null);
  const [governed, setGoverned] = useState({});
  const [error, setError] = useState(null);

  const loadData = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const to = new Date();
      const from = new Date(to.getTime() - 24 * 60 * 60 * 1000);
      const [data, batch] = await Promise.all([
        fetchSatisfaction(),
        fetchMetricBatch({
          metricIds: ['QLT-021', 'QLT-022', 'QLT-023', 'BUS-001'],
          from: from.toISOString(),
          to: to.toISOString(),
          step: '5m',
        }).catch(() => ({})),
      ]);
      setSatData(data);
      setGoverned(batch || {});
    } catch (err) {
      console.error('Failed to load satisfaction data:', err);
      setError(err.message || '满意度数据加载失败');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadData();
  }, [loadData]);

  useGlobalRefresh(loadData);

  const distribution = satData?.distribution || {};
  const npsInfo = satData?.npsInfo;
  const likeCount = formatCount(latestMetricValue(governed['QLT-021']));
  const dislikeCount = formatCount(latestMetricValue(governed['QLT-022']));
  const coverageRate = formatPercent(latestMetricValue(governed['QLT-023']));
  const handoffCount = formatCount(latestMetricValue(governed['BUS-001']));

  return (
    <Spin spinning={loading}>
      <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
        <ApiErrorAlert error={error} onRetry={loadData} />
        {/* 满意度分布 */}
        <Card
          title="用户满意度分布"
          extra={<span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>{npsInfo || '—'}</span>}
        >
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, 1fr)', gap: 16 }}>
            <SatisfactionStat value={distribution.satisfied || '—'} label="👍 满意" color="#52c41a" />
            <SatisfactionStat value={distribution.neutral || '—'} label="😐 一般" color="#faad14" />
            <SatisfactionStat value={distribution.unsatisfied || '—'} label="👎 不满意" color="#ff4d4f" />
          </div>
        </Card>

        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))', gap: 16 }}>
          <Card title="答案点赞数 QLT-021">
            <GovernedStat value={likeCount} hint="最终状态为点赞的有效回答数" />
          </Card>
          <Card title="答案点踩数 QLT-022">
            <GovernedStat value={dislikeCount} hint="最终状态为点踩的有效回答数" />
          </Card>
          <Card title="有评价回答覆盖率 QLT-023">
            <GovernedStat value={coverageRate} hint="最终点赞或点踩回答数 / 回答总数" />
          </Card>
          <Card title="主动转人工次数 BUS-001">
            <GovernedStat value={handoffCount} hint="每条命中人工/转人工/转客服表达的用户消息计 1 次" />
          </Card>
        </div>

        {/* 满意度趋势 + 不满意原因 */}
        <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 16 }}>
          <Card title="满意度趋势（7天）">
            <SatTrendChart data={satData?.trend} />
          </Card>
          <Card title="不满意原因分布">
            <SatReasonPieChart data={satData?.reasons} />
          </Card>
        </div>

        {/* 低满意度会话列表 */}
        <Card title="低满意度会话（需关注）">
          <Table
            dataSource={satData?.lowScoreSessions || []}
            columns={LOW_SAT_COLUMNS}
            pagination={false}
            size="small"
            locale={{ emptyText: <Empty description="暂无低满意度会话" /> }}
          />
        </Card>
      </div>
    </Spin>
  );
}

/* ── 满意度分布统计 ── */

function latestMetricValue(result) {
  const points = result?.points || [];
  for (let i = points.length - 1; i >= 0; i -= 1) {
    const value = Number(points[i]?.value);
    if (Number.isFinite(value)) return value;
  }
  return null;
}

function formatPercent(value) {
  if (value == null || !Number.isFinite(value)) return '—';
  return `${(value * 100).toFixed(1)}%`;
}

function formatCount(value) {
  if (value == null || !Number.isFinite(value)) return '—';
  return String(Math.round(value));
}

function GovernedStat({ value, hint }) {
  return (
    <div style={{ textAlign: 'center', padding: 8 }}>
      <div style={{ fontSize: 28, fontWeight: 700, color: '#1677ff' }}>{value}</div>
      <div style={{ fontSize: 12, color: 'rgba(0,0,0,.45)', marginTop: 4 }}>{hint}</div>
    </div>
  );
}

function SatisfactionStat({ value, label, color }) {
  const pctNum = parseInt(value);
  return (
    <div style={{ textAlign: 'center', padding: 12 }}>
      <div style={{ fontSize: 32, fontWeight: 700, color, marginBottom: 4 }}>{value}</div>
      <div style={{ fontSize: 12, color: 'rgba(0,0,0,.65)', marginBottom: 8 }}>{label}</div>
      <div style={{ height: 8, background: '#f0f0f0', borderRadius: 4, overflow: 'hidden' }}>
        <div style={{ height: '100%', width: `${isNaN(pctNum) ? 0 : pctNum}%`, background: color, borderRadius: 4 }} />
      </div>
    </div>
  );
}

/* ── 满意度趋势折线图 ── */

function SatTrendChart({ data }) {
  if (!data) {
    return (
      <div style={{ height: 200, display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
        <Empty description="暂无趋势数据" image={Empty.PRESENTED_IMAGE_SIMPLE} />
      </div>
    );
  }

  const option = {
    tooltip: {
      trigger: 'axis',
      textStyle: { fontSize: 11, color: 'rgba(0,0,0,.65)' },
    },
    grid: { left: 40, right: 15, top: 15, bottom: 25 },
    xAxis: {
      type: 'category',
      data: data.categories || ['周一', '周二', '周三', '周四', '周五', '周六', '周日'],
      axisLabel: { fontSize: 10, color: 'rgba(0,0,0,.45)' },
    },
    yAxis: {
      type: 'value',
      min: data.yAxisMin != null ? data.yAxisMin : 60,
      max: data.yAxisMax != null ? data.yAxisMax : 100,
      axisLabel: { fontSize: 10, color: 'rgba(0,0,0,.45)', formatter: '{value}%' },
      splitLine: { lineStyle: { color: '#f0f0f0' } },
    },
    series: [
      {
        type: 'line',
        smooth: true,
        data: data.values || [],
        itemStyle: { color: '#52c41a' },
        areaStyle: { color: '#52c41a', opacity: 0.1 },
      },
    ],
  };

  return (
    <ReactEChartsCore
      option={option}
      style={{ height: 200 }}
      notMerge
      lazyUpdate
    />
  );
}

/* ── 不满意原因饼图 ── */

function SatReasonPieChart({ data }) {
  if (!data || data.length === 0) {
    return (
      <div style={{ height: 200, display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
        <Empty description="暂无原因数据" image={Empty.PRESENTED_IMAGE_SIMPLE} />
      </div>
    );
  }

  const option = {
    tooltip: {
      trigger: 'item',
      textStyle: { fontSize: 11, color: 'rgba(0,0,0,.65)' },
    },
    legend: {
      bottom: 0,
      textStyle: { fontSize: 11 },
    },
    series: [
      {
        type: 'pie',
        radius: ['35%', '60%'],
        center: ['50%', '42%'],
        data: data,
        label: {
          fontSize: 11,
        },
      },
    ],
  };

  return (
    <ReactEChartsCore
      option={option}
      style={{ height: 200 }}
      notMerge
      lazyUpdate
    />
  );
}

/* ── 低满意度会话列 ── */

const LOW_SAT_COLUMNS = [
  { title: 'Session ID', dataIndex: 'sessionId', key: 'sessionId', render: (v) => <span style={{ fontFamily: '"JetBrains Mono", monospace', fontSize: 12, color: '#1677ff', cursor: 'pointer' }}>{v}</span> },
  { title: 'User ID', dataIndex: 'userId', key: 'userId', render: (v) => <span style={{ fontFamily: '"JetBrains Mono", monospace', fontSize: 12 }}>{v}</span> },
  { title: '域', dataIndex: 'domain', key: 'domain' },
  {
    title: '满意度', dataIndex: 'rating', key: 'rating', align: 'center',
    render: (v) => (
      <span style={{ display: 'inline-flex', alignItems: 'center', gap: 4, padding: '2px 8px', borderRadius: 4, fontSize: 11, fontWeight: 500, background: '#fff2f0', color: '#ff4d4f', border: '1px solid #ffccc7' }}>
        👎 {v} 分
      </span>
    ),
  },
  { title: '原因', dataIndex: 'reason', key: 'reason' },
  { title: '会话时长', dataIndex: 'duration', key: 'duration', render: (v) => <span style={{ fontFamily: '"JetBrains Mono", monospace', fontSize: 12 }}>{v}</span> },
  {
    title: '操作', dataIndex: 'action', key: 'action', align: 'center',
    render: () => <span style={{ color: '#1677ff', cursor: 'pointer', fontSize: 13 }}>查看回放</span>,
  },
];

export default SatisfactionTab;
