import React from 'react';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';
import { metricEvidenceWindow } from '../pages/metric-monitor/metricMonitorModel';
import { useAuth } from '../security/AuthContext';
import { currentBasename } from '../security/permissionModel';
import { formatMetricValue } from '../services/insightAdapters';
import { formatBeijingTime } from '../utils/time';
import { sw } from '../utils/nav';

const LATENCY_METRICS = [
  { id: 'RUN-004', zh: '模型首包耗时', en: 'Model first-chunk latency' },
  { id: 'RUN-005', zh: '模型调用耗时', en: 'Model call latency' },
];

export default function InsightModelPerformance({ models, selectedModel, onModelChange, rows, snapshotWindow }) {
  const { locale } = useI18n();
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  const { hasPermission } = useAuth();
  const evidenceWindow = hasPermission('OBS_METRICS_READ') ? metricEvidenceWindow(snapshotWindow ?? undefined) : null;
  const copy = (zh, en) => locale === 'en-US' ? en : zh;

  if (models.length === 0) return null;

  return (
    <div className="ix-perf-model" data-testid="perf-model-evidence">
      <label className="ix-perf-model__filter">
        <span>{copy('按模型筛选', 'Filter by model')}</span>
        <select value={selectedModel} onChange={(event) => onModelChange(event.target.value)}>
          <option value="">{copy('全部模型', 'All models')}</option>
          {models.map((model) => <option key={model} value={model}>{model}</option>)}
        </select>
      </label>
      {selectedModel && (
        <>
          <div className="ix-perf-grid">
            {LATENCY_METRICS.map((metric) => (
              <MetricEvidence
                key={metric.id}
                metric={metric}
                rows={rows.filter((row) => row.metricId === metric.id)}
                evidenceWindow={evidenceWindow}
                diagnostics={diagnostics}
                copy={copy}
              />
            ))}
          </div>
          <p className="ix-note">
            {copy('两项指标可能来自不同窗口或样本组，请按各行统计量和观测时间解读。',
              'Read each metric with its statistic and point time. Windows and sampled calls can differ.')}
          </p>
        </>
      )}
    </div>
  );
}

function metricScopeLabel(scope, copy) {
  const streaming = String(scope?.streaming);
  return [
    scope?.system_key,
    streaming === 'true' ? copy('流式', 'Streaming') : streaming === 'false' ? copy('非流式', 'Non-streaming') : null,
  ].filter(Boolean).join(' · ');
}

function MetricEvidence({ metric, rows, evidenceWindow, diagnostics, copy }) {
  const basename = currentBasename();
  const catalogPath = evidenceWindow ? `/catalog?${new URLSearchParams({
    metricId: metric.id,
    evidenceFrom: evidenceWindow.from,
    evidenceTo: evidenceWindow.to,
    evidenceStep: evidenceWindow.step,
  })}` : null;
  const title = copy(metric.zh, metric.en);
  return (
    <section className="ix-perf-metric" data-testid={`perf-model-${metric.id}`} aria-label={title}>
      <div className="ix-perf-metric__title">
        <strong>{title}</strong>
        {diagnostics && <code>{metric.id}</code>}
      </div>
      {rows.length ? rows.map((row) => {
        const label = diagnostics ? row.scopeText : metricScopeLabel(row.scope, copy);
        return (
          <div className="ix-perf-metric__point" key={row.scopeText}>
            <div className="ix-perf-metric__reading">
              <strong>{formatMetricValue(row.value, row.unit, row.unit === 'ms' ? ' ms' : row.displayUnit)}</strong>
              <span>{row.statistic || '—'} · {row.statisticWindow || '—'}</span>
              <span>{phrase(row.stateText)}</span>
            </div>
            {label && <div className="ix-note ix-perf-metric__scope">{label}</div>}
            <div className="ix-note">
              {copy('样本', 'Samples')} {row.sampleSize ?? '—'} · {' '}
              {row.latestPointAt
                ? <time dateTime={row.latestPointAt}>{diagnostics ? row.latestPointAt : formatBeijingTime(row.latestPointAt)}</time>
                : copy('观测时刻未知', 'Point time unavailable')}
            </div>
          </div>
        );
      }) : <p className="ix-note">{copy('本窗没有该模型的指标切片', 'No metric slice for this model in the current window')}</p>}
      {catalogPath && rows.length > 0 && (
        <a
          href={`${basename === '/' ? '' : basename}${catalogPath}`}
          className="ix-perf-metric__link"
          onClick={(event) => {
            if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
            event.preventDefault();
            sw(catalogPath);
          }}
        >
          {diagnostics ? copy(`在指标全景查看 ${metric.id}`, `View ${metric.id} in Metric catalog`)
            : copy('在指标全景查看', 'View in Metric catalog')}
        </a>
      )}
    </section>
  );
}
