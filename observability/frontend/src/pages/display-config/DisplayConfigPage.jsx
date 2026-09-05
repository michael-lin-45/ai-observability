import React, { useEffect, useMemo, useState } from 'react';
import Button from 'antd/es/button';
import Input from 'antd/es/input';
import Tabs from 'antd/es/tabs';
import message from 'antd/es/message';
import { fetchMetricCatalog } from '../../api/client';
import { normalizeCatalogPayload } from '../metric-monitor/metricMonitorModel';
import { useDisplayConfig } from './DisplayConfigContext';
import { collectMetricIds } from './displayFormula';
import {
  DIM_FILTERS,
  STATUS_FILTERS,
  applyMonitorBulk,
  filterMonitorMetrics,
} from './monitorVisibility';

const DIM_ORDER = ['D1', 'D2', 'D3', 'D4', 'D5', 'D6', 'D7'];

export default function DisplayConfigPage() {
  const { config, save } = useDisplayConfig();
  const [draft, setDraft] = useState(null);
  const [tab, setTab] = useState('dashboard');
  const [catalog, setCatalog] = useState([]);
  const [saving, setSaving] = useState(false);
  const [q, setQ] = useState('');
  const [dimFilter, setDimFilter] = useState('all');
  const [statusFilter, setStatusFilter] = useState('all');

  useEffect(() => {
    if (config && !draft) setDraft(structuredClone(config));
  }, [config, draft]);

  useEffect(() => {
    fetchMetricCatalog({ includeLow: true, envelope: true })
      .then((payload) => setCatalog(normalizeCatalogPayload(payload).metrics))
      .catch(() => {});
  }, []);

  const hidden = new Set(draft?.monitor?.hiddenMetricIds || []);
  const filteredCatalog = useMemo(
    () => filterMonitorMetrics(catalog, { dim: dimFilter, status: statusFilter, q }),
    [catalog, dimFilter, statusFilter, q],
  );
  const tree = useMemo(() => buildTree(filteredCatalog), [filteredCatalog]);

  const setHiddenIds = (hiddenMetricIds) => {
    setDraft({
      ...draft,
      monitor: { ...draft.monitor, hiddenMetricIds },
    });
  };

  const bulk = (action) => {
    setHiddenIds(applyMonitorBulk(draft?.monitor?.hiddenMetricIds || [], filteredCatalog, action));
  };

  if (!draft) {
    return <div style={{ padding: 40, color: 'rgba(0,0,0,.45)' }}>正在加载展示配置…</div>;
  }

  const toggleMetric = (id, on) => {
    const next = new Set(hidden);
    if (on) next.delete(id);
    else next.add(id);
    setDraft({
      ...draft,
      monitor: { ...draft.monitor, hiddenMetricIds: [...next] },
    });
  };

  const toggleMany = (ids, on) => {
    const next = new Set(hidden);
    ids.forEach((id) => (on ? next.delete(id) : next.add(id)));
    setDraft({
      ...draft,
      monitor: { ...draft.monitor, hiddenMetricIds: [...next] },
    });
  };

  const updateCard = (zoneIdx, cardIdx, patch) => {
    const zones = draft.dashboard.zones.map((zone, zi) => {
      if (zi !== zoneIdx) return zone;
      return {
        ...zone,
        cards: zone.cards.map((card, ci) => (ci === cardIdx ? { ...card, ...patch } : card)),
      };
    });
    setDraft({ ...draft, dashboard: { ...draft.dashboard, zones } });
  };

  const updateZone = (zoneIdx, patch) => {
    const zones = draft.dashboard.zones.map((zone, zi) => (zi === zoneIdx ? { ...zone, ...patch } : zone));
    setDraft({ ...draft, dashboard: { ...draft.dashboard, zones } });
  };

  const addCard = (zoneIdx) => {
    const zones = draft.dashboard.zones.map((zone, zi) => {
      if (zi !== zoneIdx) return zone;
      return {
        ...zone,
        cards: [...zone.cards, {
          id: `card-${Date.now()}`,
          title: '新卡片',
          color: null,
          primary: { expr: 'USG-001', label: '' },
          secondary: [],
        }],
      };
    });
    setDraft({ ...draft, dashboard: { ...draft.dashboard, zones } });
  };

  const removeCard = (zoneIdx, cardIdx) => {
    const zones = draft.dashboard.zones.map((zone, zi) => {
      if (zi !== zoneIdx) return zone;
      return { ...zone, cards: zone.cards.filter((_, ci) => ci !== cardIdx) };
    });
    setDraft({ ...draft, dashboard: { ...draft.dashboard, zones } });
  };

  const onSave = async () => {
    setSaving(true);
    try {
      (draft.dashboard.zones || []).forEach((zone) => {
        (zone.cards || []).forEach((card) => collectMetricIds(card.primary?.expr || ''));
      });
      await save(draft);
      message.success('已保存，总览与监控即时生效');
    } catch (err) {
      message.error(err.message || '保存失败');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div>
      <div style={{
        display: 'flex',
        alignItems: 'center',
        gap: 12,
        marginBottom: 12,
        position: 'sticky',
        top: 0,
        zIndex: 2,
        background: '#f0f2f5',
        padding: '4px 0 8px',
      }}>
        <div>
          <div style={{ fontSize: 16, fontWeight: 600 }}>指标展示配置</div>
          <div style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>
            驾驶舱按槽位配置；指标监控按目录显隐。保存后全员即时生效。
          </div>
        </div>
        <div style={{ flex: 1 }} />
        <Button onClick={() => config && setDraft(structuredClone(config))}>还原</Button>
        <Button type="primary" style={{ color: '#fff' }} loading={saving} onClick={onSave}>保存并生效</Button>
      </div>
      <Tabs
        activeKey={tab}
        onChange={setTab}
        items={[
          {
            key: 'dashboard',
            label: '驾驶舱',
            children: (
              <div style={{ display: 'grid', gridTemplateColumns: '1fr 320px', gap: 16 }}>
                <div>
                  {(draft.dashboard.zones || []).map((zone, zi) => (
                    <div key={zone.id} style={cardBox}>
                      <div style={{ display: 'flex', gap: 8, alignItems: 'center', marginBottom: 8 }}>
                        <strong>{zone.letter || '·'}</strong>
                        <Input
                          value={zone.name}
                          onChange={(e) => updateZone(zi, { name: e.target.value })}
                          style={{ maxWidth: 220 }}
                        />
                        <span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>{zone.kind}</span>
                        <Button size="small" onClick={() => addCard(zi)}>加卡片</Button>
                      </div>
                      {(zone.cards || []).map((card, ci) => (
                        <div key={card.id} style={rowBox}>
                          <Input
                            value={card.title}
                            onChange={(e) => updateCard(zi, ci, { title: e.target.value })}
                            style={{ width: 160 }}
                          />
                          <Input
                            value={card.primary?.expr || ''}
                            onChange={(e) => updateCard(zi, ci, {
                              primary: { ...card.primary, expr: e.target.value },
                            })}
                            placeholder="主指标公式，如 P95(RUN-003)"
                            style={{ flex: 1 }}
                          />
                          <Input
                            value={(card.secondary || []).map((s) => s.expr).join(' ; ')}
                            onChange={(e) => updateCard(zi, ci, {
                              secondary: e.target.value.split(';').map((expr) => ({
                                expr: expr.trim(),
                                label: expr.trim(),
                              })).filter((s) => s.expr),
                            })}
                            placeholder="副指标，分号分隔"
                            style={{ flex: 1 }}
                          />
                          <Button size="small" danger onClick={() => removeCard(zi, ci)}>删</Button>
                        </div>
                      ))}
                    </div>
                  ))}
                </div>
                <div style={cardBox}>
                  <div style={{ fontWeight: 600, marginBottom: 8 }}>预览 · 将展示的槽位</div>
                  {(draft.dashboard.zones || []).map((zone) => (
                    <div key={zone.id} style={{ marginBottom: 10, fontSize: 13 }}>
                      <div style={{ color: 'rgba(0,0,0,.45)', marginBottom: 4 }}>{zone.name}</div>
                      {(zone.cards || []).map((card) => (
                        <div key={card.id} style={{ padding: '4px 0', borderBottom: '1px solid #f0f0f0' }}>
                          {card.title}
                          <div style={{ fontFamily: 'JetBrains Mono, monospace', fontSize: 11, color: '#8c8c8c' }}>
                            {card.primary?.expr}
                          </div>
                        </div>
                      ))}
                    </div>
                  ))}
                </div>
              </div>
            ),
          },
          {
            key: 'monitor',
            label: '指标监控',
            children: (
              <div>
                <div style={pillRow}>
                  {DIM_FILTERS.map((item) => (
                    <button
                      key={item.key}
                      type="button"
                      style={pillStyle(dimFilter === item.key)}
                      onClick={() => setDimFilter(item.key)}
                    >
                      {item.label}
                    </button>
                  ))}
                </div>
                <div style={pillRow}>
                  {STATUS_FILTERS.map((item) => (
                    <button
                      key={item.key}
                      type="button"
                      style={pillStyle(statusFilter === item.key)}
                      onClick={() => setStatusFilter(item.key)}
                    >
                      {item.label}
                    </button>
                  ))}
                </div>
                <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, alignItems: 'center', marginBottom: 12 }}>
                  <Input
                    value={q}
                    onChange={(e) => setQ(e.target.value)}
                    placeholder="搜索 ID / 名称"
                    style={{ width: 220 }}
                    allowClear
                  />
                  <Button size="small" onClick={() => bulk('select-all')}>全选</Button>
                  <Button size="small" onClick={() => bulk('select-none')}>全不选</Button>
                  <Button size="small" onClick={() => bulk('hide-wait')}>当前筛选：关掉等待项</Button>
                  <Button size="small" onClick={() => bulk('hide-unavailable')}>当前筛选：关掉不可用</Button>
                </div>
                <div style={{ fontSize: 12, color: 'rgba(0,0,0,.45)', marginBottom: 8 }}>
                  将展示 {catalog.filter((m) => !hidden.has(m.metricId)).length} / {catalog.length}
                  {' · '}
                  当前筛选 {filteredCatalog.length} 项，已展示 {filteredCatalog.filter((m) => !hidden.has(m.metricId)).length}
                </div>
                <div style={cardBox}>
                  {tree.length === 0 ? (
                    <div style={{ padding: 24, color: 'rgba(0,0,0,.45)' }}>无匹配指标</div>
                  ) : tree.map((dim) => {
                    const ids = dim.metrics.map((m) => m.metricId);
                    const shown = ids.filter((id) => !hidden.has(id)).length;
                    return (
                      <div key={dim.key}>
                        <label style={dimRow}>
                          <input
                            type="checkbox"
                            checked={shown === ids.length && ids.length > 0}
                            ref={(el) => { if (el) el.indeterminate = shown > 0 && shown < ids.length; }}
                            onChange={(e) => toggleMany(ids, e.target.checked)}
                          />
                          <strong>{dim.label}</strong>
                          <span style={{ color: 'rgba(0,0,0,.45)' }}>{shown}/{ids.length}</span>
                        </label>
                        {dim.subs.map((sub) => (
                          <div key={sub.name}>
                            <div style={{ ...dimRow, paddingLeft: 28, color: 'rgba(0,0,0,.65)' }}>{sub.name}</div>
                            {sub.metrics.map((m) => (
                              <label key={m.metricId} style={{ ...dimRow, paddingLeft: 48, opacity: hidden.has(m.metricId) ? 0.5 : 1 }}>
                                <input
                                  type="checkbox"
                                  checked={!hidden.has(m.metricId)}
                                  onChange={(e) => toggleMetric(m.metricId, e.target.checked)}
                                />
                                <span style={{ fontFamily: 'JetBrains Mono, monospace', fontSize: 12 }}>{m.metricId}</span>
                                {m.displayName}
                                <span style={{ marginLeft: 'auto', fontSize: 11, color: 'rgba(0,0,0,.45)' }}>{m.status}</span>
                              </label>
                            ))}
                          </div>
                        ))}
                      </div>
                    );
                  })}
                </div>
              </div>
            ),
          },
        ]}
      />
    </div>
  );
}

function buildTree(catalog) {
  const byDim = new Map();
  catalog.forEach((m) => {
    const key = m.dimension || 'D?';
    if (!byDim.has(key)) byDim.set(key, { key, label: m.dimensionName || key, subs: new Map(), metrics: [] });
    const dim = byDim.get(key);
    dim.metrics.push(m);
    const subName = m.subDimension || '未分组';
    if (!dim.subs.has(subName)) dim.subs.set(subName, { name: subName, metrics: [] });
    dim.subs.get(subName).metrics.push(m);
  });
  return DIM_ORDER.filter((d) => byDim.has(d)).map((d) => {
    const dim = byDim.get(d);
    return { ...dim, subs: [...dim.subs.values()] };
  });
}

const cardBox = {
  background: '#fff',
  borderRadius: 8,
  padding: 14,
  marginBottom: 12,
  boxShadow: '0 1px 2px rgba(0,0,0,.03)',
};

const rowBox = {
  display: 'flex',
  gap: 8,
  alignItems: 'center',
  marginBottom: 8,
};

const dimRow = {
  display: 'flex',
  gap: 8,
  alignItems: 'center',
  padding: '6px 8px',
  fontSize: 13,
};

const pillRow = {
  display: 'flex',
  flexWrap: 'wrap',
  gap: 8,
  alignItems: 'center',
  marginBottom: 8,
};

function pillStyle(on) {
  return {
    height: 28,
    padding: '0 10px',
    borderRadius: 14,
    border: on ? '1px solid #91caff' : '1px solid #d9d9d9',
    background: on ? '#e6f4ff' : '#fff',
    color: on ? '#1677ff' : 'rgba(0,0,0,.65)',
    fontSize: 12,
    fontWeight: on ? 600 : 400,
    cursor: 'pointer',
  };
}
