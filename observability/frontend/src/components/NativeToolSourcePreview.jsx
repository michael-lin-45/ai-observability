import React, { useLayoutEffect, useRef, useState } from 'react';
import { fetchNativeToolSource } from '../api/client';
import { fetchWithScopeValidation, useScopedQuery } from '../hooks/useScopedQuery';
import { useAuth } from '../security/AuthContext';

const SYSTEM = 'mobile-bank-jiuwen-java';

/** Explicit source read inside the existing diagnostic panel, separate from catalog values. */
export default function NativeToolSourcePreview() {
  const auth = useAuth();
  const { ready, systemKey, scopeGeneration, expectedSystems, scope, isCurrent } = useScopedQuery();
  const allowed = ready && systemKey === SYSTEM && auth.permissions?.includes('OBS_METRICS_READ');
  const [tool, setTool] = useState('execute_transfer');
  const [hours, setHours] = useState('6');
  const [state, setState] = useState(null);
  const active = useRef(null);
  const sequence = useRef(0);
  // Clear the previous scope before the newly displayed query button can be used.
  useLayoutEffect(() => {
    sequence.current++;
    active.current?.abort();
    setState(null);
    return () => { sequence.current++; active.current?.abort(); };
  }, [scopeGeneration, allowed, tool, hours]);
  if (!allowed) return null;

  async function read() {
    active.current?.abort();
    const controller = new AbortController(); active.current = controller;
    const request = ++sequence.current;
    const current = () => !controller.signal.aborted && sequence.current === request && isCurrent(scopeGeneration);
    setState({ loading: true });
    const to = new Date();
    const from = new Date(to.getTime() - Number(hours) * 3600000);
    try {
      const result = await fetchWithScopeValidation(() => fetchNativeToolSource({ systemKey, toolName: tool,
        from: from.toISOString(), to: to.toISOString(), signal: controller.signal }),
      { expectedSystems, refreshScope: scope.refreshScope, isCurrent: current });
      if (!current()) return;
      const data = result.data;
      if (data?.version !== 'bank-native-tool-source-v1' || data.systemKey !== SYSTEM
          || data.producer !== 'mobile-bank-jiuwen-java-workflow' || data.scopeName !== 'bank.native-execution'
          || data.toolName !== tool || data.includedInFormalAggregation !== false) throw Error('SOURCE_CONTRACT_MISMATCH');
      setState({ data, generation: scopeGeneration });
    } catch (error) {
      if (current()) setState({ error: true, generation: scopeGeneration });
    }
  }

  const data = state?.generation === scopeGeneration ? state.data : null;
  return <section aria-label="Demo 工具计数来源" style={{ borderTop: '1px solid #eee', marginTop: 12, paddingTop: 8 }}>
    <h4>{scope.systemDisplays?.[systemKey] || systemKey} · 工具计数来源</h4>
    <p>共享来源的原始累计样点，不计入 AGT-020 正式聚合；不能据此分配到某轮或证明某个工具体调用。</p>
    <label>工具 <select aria-label="来源工具" value={tool} onChange={e => setTool(e.target.value)}>
      <option value="execute_transfer">execute_transfer</option><option value="recommend_wealth">recommend_wealth</option>
    </select></label>{' '}
    <label>窗口 <select aria-label="来源时间窗" value={hours} onChange={e => setHours(e.target.value)}>
      <option value="6">最近6小时</option><option value="24">最近24小时</option>
    </select></label>{' '}
    <button type="button" onClick={read} disabled={state?.loading}>查询来源</button>
    {state?.loading && <p role="status">正在查询原始样点…</p>}
    {state?.error && <p role="alert">工具计数来源暂不可用</p>}
    {data && <>
      <p><code>{data.rawMetricName}</code> · {data.status} · 每 {data.stepSeconds} 秒采样</p>
      <p>查询窗口：{data.from} 至 {data.to}；producer：{data.producer}；scope：{data.scopeName}</p>
      <p>未隔离系统实例。Collector 的 instance 标签不能证明实例归属。下降仅表示样点间观察到重置，采样间遗漏不可判；没有样点不补零。</p>
      {data.status === 'UNAVAILABLE' ? <p role="alert">工具计数来源暂不可用</p>
        : data.series.length === 0 ? <p>本窗口没有来源样点</p>
        : data.series.map((series, index) => <div key={index}>
          <p>序列 {index + 1}：累计末值 {series.samples.at(-1)?.value}；观察到重置 {series.observedResets} 次；共 {series.samples.length} 个样点</p>
          <details><summary>最近样点与来源标签</summary>
            <code>{JSON.stringify(series.labels)}</code>
            <table><thead><tr><th>样点时间</th><th>原始累计值</th></tr></thead>
              <tbody>{series.samples.slice(-12).map(sample => <tr key={sample.timestamp}><td>{sample.timestamp}</td><td>{sample.value}</td></tr>)}</tbody>
            </table>
          </details>
        </div>)}
    </>}
  </section>;
}
