import React from 'react';
import { cleanup, render, screen, within } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { DetailModalBody } from '../MetricsMonitorPage';
import { toMetricView } from '../metric-monitor/metricMonitorModel';
import retained from './fixtures/run005-d64.json';
vi.mock('../../hooks/useECharts', () => ({ default: () => ({ chartRef: { current: null }, initChart: () => null, setOption: () => {} }) }));
afterEach(cleanup);
const entry = { metricId:'RUN-005', canonicalName:'gen_ai.client.operation.duration', status:'AVAILABLE', semanticType:'DURATION', instrument:'TIMER', unit:'ms', displayUnit:'ms', dimension:'D2', targetStatus:'WAITING_SOURCE' };
const result = () => { const r=structuredClone(retained.metric);r.rangeSummaryQuery={from:r.rangeSummary.from,to:r.rangeSummary.to,systemKey:r.rangeSummary.systemKey};return r; };
function show(value, metric = entry) { const view=toMetricView(metric,value);render(<DetailModalBody entry={metric} view={view} range={{key:'24h'}} onRetry={()=>{}} />);return view; }
function card() { return screen.getByText(/^(5分钟趋势统计|最近已接收5分钟桶均值)$/).parentElement; }
function availableSummary(value) { return {...value.rangeSummary,state:'AVAILABLE',reason:'RECEIVED_INTERVALS',count:17,sum:47108.9283,value:47108.9283/17,sourceUpdatedAt:value.sourceUpdatedAt,freshnessSeconds:1,dataStatus:'FRESH'}; }
test('D64 unequal buckets show the final bucket3047.1 rather than whole-window2771.1',()=>{ const view=show(result());expect(view.current).toBe(2771.1);expect(card()).toHaveTextContent('3047.1');expect(card()).not.toHaveTextContent('2771.1');expect(card()).toHaveTextContent('桶时间'); });
test('source ordering does not change which received bucket is latest',()=>{const r=result();r.points.reverse();show(r);expect(card()).toHaveTextContent('3047.1');});
test('disabled range summary does not turn the header into a hidden range mean',()=>{const r=result();show(r);expect(screen.getByText('范围汇总未启用')).toBeInTheDocument();expect(card()).toHaveTextContent('3047.1');});
test('enabled summary stays separate and cannot overwrite the bucket',()=>{const r=result();r.rangeSummary=availableSummary(r);r.rangeSummaryQuery={from:r.rangeSummary.from,to:r.rangeSummary.to,systemKey:r.rangeSummary.systemKey};show(r);expect(screen.getByTestId('range-summary')).toHaveTextContent('样本数 17');expect(card()).toHaveTextContent('3047.1');expect(card()).not.toHaveTextContent('2771.1');});
test('STALE retains the received bucket and its diagnostic',()=>{const r=result();r.status='STALE';show(r);expect(card()).toHaveTextContent('3047.1');expect(screen.getByText('以下为陈旧数据，请勿作为当前健康结论')).toBeInTheDocument();});
test('valid range summary cannot bypass unavailable five-minute source',()=>{const r=result();r.points=[];r.status='UNAVAILABLE';r.rangeSummary=availableSummary(r);r.rangeSummaryQuery={from:r.rangeSummary.from,to:r.rangeSummary.to,systemKey:r.rangeSummary.systemKey};show(r);expect(card()).not.toHaveTextContent('2771.1');expect(card()).toHaveTextContent('—');expect(card()).toHaveTextContent('桶时间缺数');});
test('NO_DATA cannot render retained point numbers as a received bucket',()=>{const r=result();r.status='NO_DATA';show(r);expect(card()).not.toHaveTextContent('3047.1');expect(card()).not.toHaveTextContent('2771.1');expect(card()).toHaveTextContent('—');});
test('explicit final-bucket zero is preserved',()=>{const r=result();r.points[1].value=0;r.points[1].sum=0;show(r);expect(card()).toHaveTextContent('0.0 ms');});
test('invalid bucket timestamp cannot label a numeric sample',()=>{const r=result();r.points=[{...r.points[1],timestamp:'invalid-bucket-time',value:123,sum:861}];show(r);expect(card()).not.toHaveTextContent('123');expect(card()).toHaveTextContent('桶时间缺数');});
test('other metrics retain their existing window aggregation',()=>{show({...result(),metricId:'USG-002',points:[{timestamp:'2026-11-07T23:00:00Z',value:10},{timestamp:'2026-11-07T23:05:00Z',value:7}]},{...entry,metricId:'USG-002',semanticType:'COUNT',instrument:'COUNTER',unit:'1',displayUnit:'次',aggregation:'SUM'});expect(screen.getByText('窗口合计').parentElement).toHaveTextContent('17');});
