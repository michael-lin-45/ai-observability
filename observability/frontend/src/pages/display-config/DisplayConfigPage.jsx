import React, { useEffect, useMemo, useState } from 'react';
import Button from 'antd/es/button';
import Input from 'antd/es/input';
import Tabs from 'antd/es/tabs';
import message from 'antd/es/message';
import { DownOutlined, UpOutlined } from '@ant-design/icons';
import { fetchMetricCatalog } from '../../api/client';
import { normalizeCatalogPayload } from '../metric-monitor/metricMonitorModel';
import { useDisplayConfig } from './DisplayConfigContext';
import PermissionGate from '../../components/PermissionGate';
import { useAuth } from '../../security/AuthContext';
import { collectMetricIds } from './displayFormula';
import { primaryLabelFor } from './dashboardPresentation';
import {
  buildOrderedMonitorTree,
  moduleKey,
  moveItem,
  moveMonitorMetric,
  moveMonitorModule,
} from './displayOrder';
import {
  DIM_FILTERS,
  STATUS_FILTERS,
  applyMonitorBulk,
  filterMonitorMetrics,
} from './monitorVisibility';

const DISPLAY_CONFIG_WRITE_PERMISSION = 'OBS_DISPLAY_CONFIG_WRITE';

export default function DisplayConfigPage() {
  const { config, save } = useDisplayConfig();
  const { hasPermission } = useAuth();
  const canWrite = hasPermission(DISPLAY_CONFIG_WRITE_PERMISSION);
  const [messageApi, messageContextHolder] = message.useMessage();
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
  const tree = useMemo(
    () => buildOrderedMonitorTree(filteredCatalog, draft?.monitor, catalog),
    [catalog, draft?.monitor, filteredCatalog],
  );
  const fullTree = useMemo(
    () => buildOrderedMonitorTree(catalog, draft?.monitor, catalog),
    [catalog, draft?.monitor],
  );
  const monitorOrderLocked = Boolean(q.trim()) || statusFilter !== 'all';

  // 诊断摘要只读取「未隐藏且非诊断自身」展示区的主/副指标。E 区默认隐藏，可见区可能继续变化，
  // 因此这里按当前配置动态推导范围，不能写死 A–E（否则与真实扫描范围不符）。
  const scannedScope = useMemo(() => {
    const letters = (draft?.dashboard?.zones || [])
      .filter((zone) => !zone.hidden && zone.kind !== 'diagnosis')
      .map((zone) => zone.letter || zone.id)
      .filter(Boolean);
    return letters.length ? `未隐藏展示区（${letters.join('、')}）` : '未隐藏展示区';
  }, [draft?.dashboard?.zones]);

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

  const moveZone = (zoneIdx, delta) => {
    const zones = moveItem(draft.dashboard.zones, zoneIdx, delta);
    if (zones === draft.dashboard.zones) return;
    setDraft({ ...draft, dashboard: { ...draft.dashboard, zones } });
  };

  const moveCard = (zoneIdx, cardIdx, delta) => {
    const zone = draft.dashboard.zones[zoneIdx];
    const cards = moveItem(zone.cards, cardIdx, delta);
    if (cards === zone.cards) return;
    const zones = draft.dashboard.zones.map((item, index) => (
      index === zoneIdx ? { ...item, cards } : item
    ));
    setDraft({ ...draft, dashboard: { ...draft.dashboard, zones } });
  };

  const moveModule = (dimension, subDimension, delta) => {
    const monitor = moveMonitorModule(draft.monitor, catalog, dimension, subDimension, delta);
    if (monitor === draft.monitor) return;
    setDraft({ ...draft, monitor });
  };

  const moveMetric = (metricId, delta) => {
    const monitor = moveMonitorMetric(draft.monitor, catalog, metricId, delta);
    if (monitor === draft.monitor) return;
    setDraft({ ...draft, monitor });
  };

  const updateSecondary = (zoneIdx, cardIdx, secondaryIdx, patch) => {
    const zones = draft.dashboard.zones.map((zone, zi) => {
      if (zi !== zoneIdx) return zone;
      return {
        ...zone,
        cards: zone.cards.map((card, ci) => {
          if (ci !== cardIdx) return card;
          const secondary = [...(card.secondary || [])];
          secondary[secondaryIdx] = { ...secondary[secondaryIdx], ...patch };
          return { ...card, secondary };
        }),
      };
    });
    setDraft({ ...draft, dashboard: { ...draft.dashboard, zones } });
  };

  const addSecondary = (zoneIdx, cardIdx) => {
    const zones = draft.dashboard.zones.map((zone, zi) => {
      if (zi !== zoneIdx) return zone;
      return {
        ...zone,
        cards: zone.cards.map((card, ci) => (
          ci === cardIdx
            ? { ...card, secondary: [...(card.secondary || []), { expr: '', label: '' }] }
            : card
        )),
      };
    });
    setDraft({ ...draft, dashboard: { ...draft.dashboard, zones } });
  };

  const removeSecondary = (zoneIdx, cardIdx, secondaryIdx) => {
    const zones = draft.dashboard.zones.map((zone, zi) => {
      if (zi !== zoneIdx) return zone;
      return {
        ...zone,
        cards: zone.cards.map((card, ci) => (
          ci === cardIdx
            ? { ...card, secondary: (card.secondary || []).filter((_, index) => index !== secondaryIdx) }
            : card
        )),
      };
    });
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
      messageApi.success('已保存，总览与监控即时生效');
    } catch (err) {
      messageApi.error(err.message || '保存失败');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div>
      {messageContextHolder}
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
            驾驶舱按槽位配置，模块可隐藏（不是删除）。指标全景按目录显隐。保存后全员即时生效。
          </div>
        </div>
        <div style={{ flex: 1 }} />
        <Button onClick={() => config && setDraft(structuredClone(config))}>还原</Button>
        <PermissionGate allowed={canWrite} code={DISPLAY_CONFIG_WRITE_PERMISSION}>
          <Button type="primary" style={{ color: '#fff' }} loading={saving} onClick={onSave}>保存并生效</Button>
        </PermissionGate>
      </div>
      <Tabs
        activeKey={tab}
        onChange={setTab}
        items={[
          {
            key: 'dashboard',
            label: '驾驶舱',
            children: (
              <div style={{ display: 'grid', gridTemplateColumns: 'minmax(0, 1fr) minmax(260px, 320px)', gap: 16 }}>
                <div>
                  {(draft.dashboard.zones || []).map((zone, zi) => (
                    <div
                      key={zone.id}
                      data-testid={`dashboard-zone-${zone.id}`}
                      style={{ ...cardBox, opacity: zone.hidden ? 0.58 : 1 }}
                    >
                      <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap', marginBottom: 8 }}>
                        <strong>{zone.letter || '·'}</strong>
                        <Input
                          value={zone.name}
                          onChange={(e) => updateZone(zi, { name: e.target.value })}
                          style={{ maxWidth: 220 }}
                        />
                        <span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>{zone.kind}</span>
                        {zone.hidden && (
                          <span style={{ fontSize: 12, color: '#d48806' }}>已隐藏 · 驾驶舱不展示</span>
                        )}
                        <div style={{ flex: 1 }} />
                        <OrderButtons
                          upLabel={`上移模块 ${zone.name}`}
                          downLabel={`下移模块 ${zone.name}`}
                          upDisabled={zi === 0}
                          downDisabled={zi === draft.dashboard.zones.length - 1}
                          onUp={() => moveZone(zi, -1)}
                          onDown={() => moveZone(zi, 1)}
                        />
                        {zone.kind !== 'diagnosis' && (
                          <Button size="small" onClick={() => addCard(zi)}>加卡片</Button>
                        )}
                        <Button
                          size="small"
                          onClick={() => updateZone(zi, { hidden: !zone.hidden })}
                        >
                          {zone.hidden ? '显示' : '隐藏'}
                        </Button>
                      </div>
                      {zone.kind === 'diagnosis' ? (
                        <div style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>
                          诊断摘要只读取{scannedScope}的主/副指标，本条仅可显示或隐藏。
                        </div>
                      ) : (zone.cards || []).map((card, ci) => (
                        <div key={card.id} data-testid={`dashboard-card-${card.id}`} style={{ ...rowBox, flexWrap: 'wrap' }}>
                          <Input
                            value={card.title}
                            onChange={(e) => updateCard(zi, ci, { title: e.target.value })}
                            placeholder="短标题"
                            style={{ width: 160 }}
                          />
                          <Input
                            value={card.primary?.expr || ''}
                            onChange={(e) => updateCard(zi, ci, {
                              primary: { ...card.primary, expr: e.target.value },
                            })}
                            placeholder="主指标公式，如 P95(RUN-003)"
                            style={{ flex: 1, minWidth: 180 }}
                          />
                          <Input
                            value={card.primary?.label || ''}
                            onChange={(e) => updateCard(zi, ci, {
                              primary: { ...card.primary, label: e.target.value },
                            })}
                            placeholder="主指标短标签"
                            data-testid={`dashboard-primary-label-${card.id}`}
                            style={{ width: 150 }}
                          />
                          <OrderButtons
                            upLabel={`上移指标 ${card.title}`}
                            downLabel={`下移指标 ${card.title}`}
                            upDisabled={ci === 0}
                            downDisabled={ci === zone.cards.length - 1}
                            onUp={() => moveCard(zi, ci, -1)}
                            onDown={() => moveCard(zi, ci, 1)}
                          />
                          <Button size="small" danger onClick={() => removeCard(zi, ci)}>删</Button>
                          <div style={{ width: '100%', display: 'flex', flexDirection: 'column', gap: 6 }}>
                            {(card.secondary || []).map((item, si) => (
                              <div key={`${card.id}-sec-${si}`} style={{ display: 'flex', gap: 8 }}>
                                <Input
                                  value={item.expr || ''}
                                  onChange={(e) => updateSecondary(zi, ci, si, { expr: e.target.value })}
                                  placeholder="副指标公式"
                                  data-testid={`dashboard-secondary-expr-${card.id}-${si}`}
                                  style={{ flex: 1 }}
                                />
                                <Input
                                  value={item.label || ''}
                                  onChange={(e) => updateSecondary(zi, ci, si, { label: e.target.value })}
                                  placeholder="短标签"
                                  data-testid={`dashboard-secondary-label-${card.id}-${si}`}
                                  style={{ width: 140 }}
                                />
                                <Button size="small" onClick={() => removeSecondary(zi, ci, si)}>去副指标</Button>
                              </div>
                            ))}
                            <Button size="small" onClick={() => addSecondary(zi, ci)}>加副指标</Button>
                          </div>
                        </div>
                      ))}
                    </div>
                  ))}
                </div>
                <div style={cardBox}>
                  <div style={{ fontWeight: 600, marginBottom: 8 }}>预览 · 将展示的槽位</div>
                  {(draft.dashboard.zones || []).filter((zone) => !zone.hidden).map((zone) => (
                    <div key={zone.id} style={{ marginBottom: 10, fontSize: 13 }}>
                      <div style={{ color: 'rgba(0,0,0,.45)', marginBottom: 4 }}>{zone.name}</div>
                      {(zone.cards || []).map((card) => {
                        if (zone.kind === 'diagnosis') {
                          return (
                            <div key={card.id} style={{ padding: '4px 0', borderBottom: '1px solid #f0f0f0' }}>
                              结论条 + 超阈值清单
                              <div style={{ fontFamily: 'JetBrains Mono, monospace', fontSize: 11, color: '#8c8c8c' }}>
                                {`扫描${scannedScope}`}
                              </div>
                            </div>
                          );
                        }
                        const primaryLabel = primaryLabelFor(card);
                        return (
                          <div key={card.id} style={{ padding: '4px 0', borderBottom: '1px solid #f0f0f0' }}>
                            {card.title}
                            <div style={{ fontFamily: 'JetBrains Mono, monospace', fontSize: 11, color: '#8c8c8c' }}>
                              {card.primary?.expr}
                            </div>
                            {primaryLabel && (
                              <div style={{ fontSize: 11, color: '#8c8c8c' }}>
                                主指标标签：{primaryLabel}
                              </div>
                            )}
                          </div>
                        );
                      })}
                      {zone.kind === 'diagnosis' && !(zone.cards || []).length && (
                        <div style={{ padding: '4px 0', fontSize: 13, color: 'rgba(0,0,0,.65)' }}>
                          结论条 + 超阈值清单
                          <div style={{ fontSize: 11, color: '#8c8c8c' }}>扫描{scannedScope}</div>
                        </div>
                      )}
                    </div>
                  ))}
                  {(draft.dashboard.zones || []).some((zone) => zone.hidden) && (
                    <div style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>
                      已隐藏 {(draft.dashboard.zones || []).filter((zone) => zone.hidden).map((zone) => zone.name).join('、')}
                      ，卡片配置仍保留，点「显示」后可加回驾驶舱。
                    </div>
                  )}
                </div>
              </div>
            ),
          },
          {
            key: 'monitor',
            label: '指标全景',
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
                  {monitorOrderLocked && ' · 清空搜索和状态筛选后可调整顺序'}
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
                        {dim.subs.map((sub) => {
                          const fullDimension = fullTree.find((item) => item.key === dim.key);
                          const fullSubIndex = fullDimension?.subs.findIndex((item) => item.name === sub.name) ?? -1;
                          const fullSub = fullDimension?.subs[fullSubIndex];
                          return (
                          <div key={sub.name} data-testid={`monitor-module-${moduleKey(dim.key, sub.name)}`}>
                            <div style={{ ...dimRow, paddingLeft: 28, color: 'rgba(0,0,0,.65)', background: '#fafafa' }}>
                              <span>{sub.name}</span>
                              <div style={{ flex: 1 }} />
                              <OrderButtons
                                upLabel={`上移二级模块 ${dim.key} ${sub.name}`}
                                downLabel={`下移二级模块 ${dim.key} ${sub.name}`}
                                upDisabled={monitorOrderLocked || fullSubIndex <= 0}
                                downDisabled={monitorOrderLocked || fullSubIndex < 0 || fullSubIndex === fullDimension.subs.length - 1}
                                lockedReason={monitorOrderLocked ? '清空搜索和状态筛选后可调整顺序' : null}
                                onUp={() => moveModule(dim.key, sub.name, -1)}
                                onDown={() => moveModule(dim.key, sub.name, 1)}
                              />
                            </div>
                            {sub.metrics.map((m) => {
                              const fullMetricIndex = fullSub?.metrics.findIndex((item) => item.metricId === m.metricId) ?? -1;
                              return (
                              <label key={m.metricId} style={{ ...dimRow, paddingLeft: 48, opacity: hidden.has(m.metricId) ? 0.5 : 1 }}>
                                <input
                                  type="checkbox"
                                  checked={!hidden.has(m.metricId)}
                                  onChange={(e) => toggleMetric(m.metricId, e.target.checked)}
                                />
                                <span style={{ fontFamily: 'JetBrains Mono, monospace', fontSize: 12 }}>{m.metricId}</span>
                                <span style={{ minWidth: 0, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{m.displayName}</span>
                                <div style={{ flex: 1 }} />
                                <OrderButtons
                                  upLabel={`上移指标 ${m.metricId}`}
                                  downLabel={`下移指标 ${m.metricId}`}
                                  upDisabled={monitorOrderLocked || fullMetricIndex <= 0}
                                  downDisabled={monitorOrderLocked || fullMetricIndex < 0 || fullMetricIndex === fullSub.metrics.length - 1}
                                  lockedReason={monitorOrderLocked ? '清空搜索和状态筛选后可调整顺序' : null}
                                  onUp={() => moveMetric(m.metricId, -1)}
                                  onDown={() => moveMetric(m.metricId, 1)}
                                />
                                <span style={{ flex: '0 0 112px', textAlign: 'right', fontSize: 11, color: 'rgba(0,0,0,.45)' }}>{m.status}</span>
                              </label>
                              );
                            })}
                          </div>
                          );
                        })}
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

function OrderButtons({
  upLabel,
  downLabel,
  upDisabled,
  downDisabled,
  lockedReason = null,
  onUp,
  onDown,
}) {
  return (
    <span style={orderActions} title={lockedReason || undefined}>
      <Button
        type="text"
        size="small"
        icon={<UpOutlined />}
        aria-label={upLabel}
        title={lockedReason || upLabel}
        disabled={upDisabled}
        onClick={onUp}
      />
      <Button
        type="text"
        size="small"
        icon={<DownOutlined />}
        aria-label={downLabel}
        title={lockedReason || downLabel}
        disabled={downDisabled}
        onClick={onDown}
      />
    </span>
  );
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
  flexWrap: 'wrap',
  gap: 8,
  alignItems: 'center',
  marginBottom: 8,
};

const orderActions = {
  display: 'inline-flex',
  flex: '0 0 auto',
  alignItems: 'center',
  whiteSpace: 'nowrap',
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
