import React, { useEffect, useState } from 'react';
import { fetchSourceCapabilities, fetchMetricRejections } from '../api/client';
import { useAuth } from '../security/AuthContext';
import { useScopedQuery, fetchWithScopeValidation } from '../hooks/useScopedQuery';
import UnknownDiagnostics from './UnknownDiagnostics';
import NativeToolSourcePreview from './NativeToolSourcePreview';

const READ = ['OBS_DASHBOARD_READ', 'OBS_METRICS_READ', 'OBS_SESSION_READ', 'OBS_TRACE_READ', 'OBS_LOG_READ', 'OBS_INSIGHT_READ'];
const FEATURES = { metrics: '指标', logs: '日志', sessions: '会话', traces: '链路', topology: '业务拓扑', insights: '洞察' };

/** One shared, read-only source status surface. Declarations never manufacture data or grants. */
export default function SourceGovernancePanel() {
  const auth = useAuth();
  const query = useScopedQuery();
  const { ready, validateScope, systemKey, scopeGeneration, expectedSystems, scope, isCurrent } = query;
  const allowed = ready && validateScope && auth.status === 'authenticated'
    && READ.some(permission => auth.permissions?.includes(permission));
  const diagnostics = auth.permissions?.includes('OBS_ADMIN_DIAGNOSTICS') === true;
  const [state, setState] = useState({ generation: null, loading: false, rows: [], rejections: [], error: false, rejectionError: false });
  useEffect(() => {
    const controller = new AbortController();
    let active = true;
    const current = () => active && !controller.signal.aborted && isCurrent(scopeGeneration);
    setState({ generation: scopeGeneration, loading: allowed, rows: [], rejections: [], error: false, rejectionError: false });
    if (allowed) {
      const options = { systemKey, signal: controller.signal };
      const validate = attempt => fetchWithScopeValidation(attempt, { expectedSystems,
        validate: true, refreshScope: scope.refreshScope, metaOf: result => result, isCurrent: current });
      const capabilities = validate(() => fetchSourceCapabilities(options))
        .then(result => ({ result }), () => ({ error: true }));
      const rejections = diagnostics
        ? validate(() => fetchMetricRejections(options)).then(result => ({ result }), () => ({ error: true }))
        : Promise.resolve({ result: { rows: [] } });
      Promise.all([capabilities, rejections]).then(([capability, rejection]) => {
        if (!current()) return;
        const source = capability.result || {};
        setState({ generation: scopeGeneration, loading: false, rows: source.rows || [],
          rejections: rejection.result?.rows || [], dispositions: source.metric_dispositions || {},
          toolPreview: source.native_tool_source_preview === 'bank-native-tool-source-v1', error: capability.error === true, rejectionError: rejection.error === true });
      }).catch(() => {
        if (current()) setState({ generation: scopeGeneration, loading: false, rows: [], rejections: [], error: true, rejectionError: diagnostics });
      });
    }
    return () => { active = false; controller.abort(); };
  }, [allowed, diagnostics, systemKey, scopeGeneration, expectedSystems, scope.refreshScope, isCurrent]);
  if (!allowed) return <UnknownDiagnostics />;
  const current = state.generation === scopeGeneration;
  const rows = current ? state.rows : [];
  const top = current ? state.rejections.filter(row => row.reason === 'UNMAPPED')
    .sort((a, b) => Number(b.count_value) - Number(a.count_value)).slice(0, 10) : [];
  return (<>
    <details data-testid="source-governance-panel" style={{ marginBottom: 12, padding: '8px 12px', background: '#fff', border: '1px solid #d9d9d9', borderRadius: 8, overflowWrap: 'anywhere' }}>
      <summary style={{ cursor: 'pointer', fontWeight: 600 }}>来源与能力状态</summary>
      {!current || state.loading ? <p role="status">正在读取来源状态…</p> : state.error
        ? <p role="alert">来源状态暂不可用</p> : <>
          <p style={{ color: '#666', margin: '8px 0' }}>能力声明不是业务数据；未声明不推断，缺源不显示为零。</p>
          {rows.map(row => <section key={row.system_key} aria-label={`来源 ${row.system_key}`}>
            <strong>{row.system_key}</strong>
            <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', margin: '6px 0 10px' }}>
              {Object.entries(row.features || {}).map(([feature, value]) => <span key={feature} style={{ border: '1px solid #e8e8e8', borderRadius: 4, padding: '3px 6px' }}>
                {FEATURES[feature] || feature}：<code>{value.status}</code> · <code>{value.reason}</code>
              </span>)}
            </div>
          </section>)}
          {Object.entries(state.dispositions || {}).map(([profile, metrics]) => <section key={profile} aria-label={`映射候选 ${profile}`}>
            <h4>映射候选 · {profile}</h4>
            <p style={{ color: '#666' }}>以下是批准清单，不代表当前载体均已实发；MAPPING_DECLARED 不是实时数据状态。</p>
            <div style={{ overflowX: 'auto' }}><table style={{ width: '100%', textAlign: 'left', tableLayout: 'fixed' }}>
              <thead><tr><th>来源指标</th><th>Disposition</th><th>Readiness</th></tr></thead>
              <tbody>{metrics.map(metric => <tr key={metric.name}>
                <td>{metric.name}</td><td>{metric.disposition}</td><td>{metric.readiness}</td>
              </tr>)}</tbody>
            </table></div>
          </section>)}
        </>}
      {diagnostics && current && !state.loading && <section aria-label="未映射 Top-N">
        <h4 style={{ margin: '8px 0' }}>未映射 Top-N</h4>
        {state.rejectionError ? <p role="alert">未映射台账暂不可用</p> : top.length === 0 ? <p>当前授权范围没有未映射记录</p>
          : <div style={{ overflowX: 'auto' }}><table style={{ width: '100%', textAlign: 'left', tableLayout: 'fixed' }}>
            <thead><tr><th>系统</th><th>来源名称</th><th>计数</th></tr></thead>
            <tbody>{top.map(row => <tr key={`${row.system_key}:${row.source_metric_name}`}>
              <td>{row.system_key}</td><td>{row.source_metric_name}</td><td>{row.count_value}</td>
            </tr>)}</tbody>
          </table></div>}
      </section>}
      {current && state.toolPreview && <NativeToolSourcePreview />}
    </details>
    <UnknownDiagnostics />
    </>
  );
}
