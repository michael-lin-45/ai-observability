import React, { useState, useEffect, useCallback } from 'react';
import Button from 'antd/es/button';
import Card from 'antd/es/card';
import Empty from 'antd/es/empty';
import Space from 'antd/es/space';
import Spin from 'antd/es/spin';
import Statistic from 'antd/es/statistic';
import Table from 'antd/es/table';
import ApiErrorAlert from '../components/ApiErrorAlert';
import { fetchInvocations } from '../api/client';
import { splitByProvenance, summarizeInvocations } from '../services/insightAdapters';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import { useI18n } from '../i18n/I18nProvider';
import { localizeColumns, phrase } from '../i18n/phrases';

/**
 * 工具函数调用子视图（V23 B4 / 任务分解 M10）。
 *
 * 作为「外部调用」TAB 的「工具函数」分段内容。展示业务系统工具函数（crm / risk / ots / doc）
 * 的聚合指标与明细。数据来自 GET /invocations?category=tool。
 *
 * ★ 数据来源分区（AIINS-P0-03 · 设计 39 §2.4 / §5.1）：
 *   该接口当前返回 `InvocationRecordService.seed()` 固定台账（tool 段合计 5,010 次），
 *   与真实运行无关。因此总调用/成功率/P95/错误率**只统计 `provenance === 'live'` 的记录**；
 *   seed 隔离到 DEMO 区，默认折叠、不计入汇总。
 */
function ToolCallTab() {
  useI18n();
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [rows, setRows] = useState([]);
  const [showDemo, setShowDemo] = useState(false);

  const loadData = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await fetchInvocations('tool');
      setRows(Array.isArray(data) ? data : []);
    } catch (err) {
      console.error('[ToolCallTab] load failed:', err);
      setError(err.message || '工具函数调用数据加载失败');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => { loadData(); }, [loadData]);

  useGlobalRefresh(loadData);

  const { live, demo } = splitByProvenance(rows);
  const demoActive = showDemo && demo.length > 0;
  const active = demoActive ? demo : live;

  const summary = summarizeInvocations(active);
  const totalCalls = summary.totalCalls;
  const successRate = totalCalls > 0
    ? ((summary.totalSuccess / totalCalls) * 100).toFixed(1)
    : null;
  // P95 取段内最大点级值，仅代表该批记录；无记录 ⇒ 不展示（不写 0ms）
  // ★ 0919 全景审核 PANO-10：旧实现 `Number(r?.p95LatencyMs) || 0` 全 null 时会算出 0，
  //   恰好违反了上面这行注释——先过滤再取 max，一条有效值都没有就是 null。
  const p95Values = active
    .map((r) => Number(r?.p95LatencyMs))
    .filter((n) => Number.isFinite(n));
  const p95 = p95Values.length > 0 ? Math.max(...p95Values) : null;
  const errorRate = summary.errorRate == null ? null : summary.errorRate.toFixed(2);

  return (
    <Card size="small" title={phrase('工具函数调用')}>
      <ApiErrorAlert error={error ? phrase(error) : error} onRetry={loadData} />
      <Spin spinning={loading}>
        <Space wrap style={{ marginBottom: 12 }}>
          <Statistic title={phrase('总调用')} value={totalCalls == null ? '—' : totalCalls} />
          <Statistic title={phrase('成功率')} value={successRate == null ? '—' : successRate} suffix={successRate == null ? '' : '%'} valueStyle={{ color: '#52c41a' }} />
          <Statistic title={phrase('P95 耗时')} value={p95 == null ? '—' : p95} suffix={p95 == null ? '' : 'ms'} valueStyle={{ color: '#faad14' }} />
          <Statistic title={phrase('错误率')} value={errorRate == null ? '—' : errorRate} suffix={errorRate == null ? '' : '%'} valueStyle={{ color: '#cf1322' }} />
        </Space>

        {demo.length > 0 && (
          <div
            style={{
              display: 'flex',
              alignItems: 'center',
              gap: 8,
              flexWrap: 'wrap',
              marginBottom: 12,
              padding: '8px 10px',
              background: '#fffbe6',
              border: '1px solid #ffe7ba',
              borderRadius: 6,
            }}
          >
            <span style={{ fontSize: 12, color: 'rgba(0,0,0,.65)', lineHeight: 1.6, flex: 1, minWidth: 220 }}>
              {live.length > 0
                ? phrase('另有 {0} 条固定 DEMO 台账未计入上方汇总（调用级真实埋点接入前不参与统计）。', [demo.length])
                : phrase('工具函数调用级明细尚未接入真实埋点（AGT-016 / AGT-017 / AGT-018 等待来源），上方汇总无可用数据；下方 {0} 条为固定 DEMO 台账。', [demo.length])}
            </span>
            <Button size="small" onClick={() => setShowDemo((v) => !v)}>
              {demoActive ? phrase('隐藏 DEMO 台账') : phrase('查看 DEMO 台账（{0} 条）', [demo.length])}
            </Button>
          </div>
        )}

        {active.length === 0 && !loading ? (
          <Empty description={phrase('暂无工具函数调用')} image={Empty.PRESENTED_IMAGE_SIMPLE} />
        ) : (
          <Table
            dataSource={active}
            rowKey="name"
            pagination={false}
            size="small"
            columns={localizeColumns([
              { title: '工具名称', dataIndex: 'name', render: (t) => <span style={{ fontFamily: '"JetBrains Mono", monospace', fontSize: 12 }}>{t}</span> },
              { title: '调用次数', dataIndex: 'calls', align: 'center' },
              { title: '成功', dataIndex: 'success', align: 'center', render: (v) => <span style={{ color: '#52c41a' }}>{v}</span> },
              { title: '失败', dataIndex: 'failed', align: 'center', render: (v) => <span style={{ color: v > 0 ? '#ff4d4f' : 'inherit' }}>{v}</span> },
              { title: '平均耗时', dataIndex: 'avgLatencyMs', align: 'center' },
              { title: 'P95 耗时', dataIndex: 'p95LatencyMs', align: 'center', render: (v) => <span style={{ color: '#faad14' }}>{v}</span> },
              {
                title: '错误率',
                dataIndex: 'errorRate',
                align: 'center',
                render: (v) => <span style={{ color: v > 5 ? '#ff4d4f' : v > 0 ? '#faad14' : '#52c41a', fontFamily: '"JetBrains Mono", monospace', fontSize: 12 }}>{v}%</span>,
              },
              { title: '典型错误', dataIndex: 'lastError', render: (t) => <span style={{ color: 'rgba(0,0,0,.45)' }}>{t || '—'}</span> },
            ])}
          />
        )}
      </Spin>
    </Card>
  );
}

export default ToolCallTab;
