import { metricDisplayName, dimensionLabel, subDimensionLabel } from '../../i18n/metricPresentation';
import { getActiveLocale } from '../../i18n/locale';
import { useI18n } from '../../i18n/I18nProvider';
import React, { useEffect, useMemo, useRef, useState } from 'react';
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
import { phrase } from '../../i18n/phrases';
import DashboardTemplateManager from './DashboardTemplateManager';
import { importDisplayDraft, prepareDisplayDraft, validateDisplayDraft } from './displayConfigModel';
import { configCopy as c, configError } from './configCopy';
import {
  buildOrderedMonitorTree,
  moduleKey,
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

function toggleFilter(selected, key) {
  if (key === 'all') return [];
  return selected.includes(key) ? selected.filter((value) => value !== key) : [...selected, key];
}

export default function DisplayConfigPage() {
  const { locale } = useI18n();
  const { config, save } = useDisplayConfig();
  const { hasPermission } = useAuth();
  const canWrite = hasPermission(DISPLAY_CONFIG_WRITE_PERMISSION);
  const [messageApi, messageContextHolder] = message.useMessage();
  const [draft, setDraft] = useState(null);
  const [tab, setTab] = useState('dashboard');
  const [catalog, setCatalog] = useState([]);
  const [saving, setSaving] = useState(false);
  const [importing, setImporting] = useState(false);
  const configFile = useRef(null);
  const [catalogError, setCatalogError] = useState('');
  const [q, setQ] = useState('');
  const [dimFilter, setDimFilter] = useState([]);
  const [statusFilter, setStatusFilter] = useState([]);

  useEffect(() => {
    if (config && !draft) setDraft(prepareDisplayDraft(config));
  }, [config, draft]);

  const loadCatalog = () => {
    setCatalogError('');
    return fetchMetricCatalog({ includeLow: true, envelope: true })
      .then((payload) => setCatalog(normalizeCatalogPayload(payload).metrics))
      .catch(() => setCatalogError(true));
  };
  useEffect(() => { loadCatalog(); }, []);

  const hidden = new Set(draft?.monitor?.hiddenMetricIds || []);
  const filteredCatalog = useMemo(
    () => filterMonitorMetrics(catalog, { dimensions: dimFilter, statuses: statusFilter, q }),
    [catalog, dimFilter, statusFilter, q, locale],
  );
  const tree = useMemo(
    () => buildOrderedMonitorTree(filteredCatalog, draft?.monitor, catalog),
    [catalog, draft?.monitor, filteredCatalog],
  );
  const fullTree = useMemo(
    () => buildOrderedMonitorTree(catalog, draft?.monitor, catalog),
    [catalog, draft?.monitor],
  );
  const monitorOrderLocked = Boolean(q.trim()) || statusFilter.length > 0;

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
    return <div style={{ padding: 40, color: 'rgba(0,0,0,.45)' }}>{phrase('正在加载展示配置…')}</div>;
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

  const onImport = async (event) => {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) return;

    setImporting(true);
    try {
      const imported = importDisplayDraft(await file.text(), config.version);
      setDraft(imported);
      messageApi.success(c(
        '已从 JSON 还原草稿。请核对预览后点击“保存并生效”。',
        'Draft restored from JSON. Review the preview, then save and apply.',
      ));
    } catch {
      messageApi.error(c('无法读取展示配置。请选择从本页面导出的 JSON 文件。', 'Could not read the display configuration. Choose a JSON file exported from this page.'));
    } finally {
      setImporting(false);
    }
  };

  const onRestoreSaved = () => {
    setDraft(prepareDisplayDraft(config));
    messageApi.success(c('草稿已恢复为当前保存的配置。', 'Draft reset to the saved configuration.'));
  };

  const onSave = async () => {
    setSaving(true);
    try {
      const error = validateDisplayDraft(draft, catalog);
      if (error) throw new Error(configError(error));
      if (catalogError || !catalog.length) throw new Error(c('请先成功加载指标目录', 'Load the metric catalog before saving.'));
      const saved = await save(draft);
      if (saved?.schemaVersion !== 2) throw new Error(c('后端未返回 v2 配置，请更新并重启可观测后端。', 'The backend did not return v2 configuration. Update and restart the observability backend.'));
      setDraft(prepareDisplayDraft(saved));
      messageApi.success(phrase('已保存，总览与监控即时生效'));
    } catch (err) {
      const conflict = /version conflict|409/i.test(err.message || '');
      messageApi.error(conflict ? c('配置已被他人修改。草稿已保留，请导出草稿后刷新并重新核对。', 'Configuration changed elsewhere. Your draft is retained. Export it before reloading and reviewing changes.') : err.message || phrase('保存失败'));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div>
      {messageContextHolder}
      <div style={{
        display: 'flex',
        flexWrap: 'wrap',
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
          <div style={{ fontSize: 16, fontWeight: 600 }}>{phrase('指标展示配置')}</div>
          <div style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>
            {phrase('驾驶舱按槽位配置，模块可隐藏（不是删除）。指标全景按目录显隐。保存后全员即时生效。')}
          </div>
        </div>
        <div style={{ flex: 1 }} />
        <Button onClick={() => downloadConfig(config)}>{c('导出已保存配置', 'Export saved configuration')}</Button>
        <Button onClick={() => downloadConfig(draft)}>{c('导出草稿', 'Export draft')}</Button>
        <Button disabled={saving || importing} onClick={onRestoreSaved}>{c('撤销草稿修改', 'Reset draft')}</Button>
        <input
          ref={configFile}
          type="file"
          accept=".json,application/json"
          aria-label={c('展示配置 JSON 文件', 'Display configuration JSON file')}
          hidden
          disabled={!canWrite || saving || importing}
          onChange={onImport}
        />
        <PermissionGate allowed={canWrite} code={DISPLAY_CONFIG_WRITE_PERMISSION}>
          <Button disabled={saving} loading={importing} onClick={() => configFile.current.click()}>
            {c('从 JSON 还原', 'Restore from JSON')}
          </Button>
        </PermissionGate>
        <PermissionGate allowed={canWrite} code={DISPLAY_CONFIG_WRITE_PERMISSION}>
          <Button type="primary" style={{ color: '#fff' }} disabled={importing} loading={saving} onClick={onSave}>{phrase('保存并生效')}</Button>
        </PermissionGate>
      </div>
      {catalogError && <div className="mc-page-error" role="alert"><p>{c('指标目录加载失败，请重试。', 'Metric catalog could not be loaded. Please retry.')}</p><Button onClick={loadCatalog}>{c('重试', 'Retry')}</Button></div>}
      <Tabs
        activeKey={tab}
        onChange={setTab}
        items={[
          {
            key: 'dashboard',
            label: phrase('驾驶舱'),
            children: (
              <DashboardTemplateManager
                legacyDraft={draft}
                onLegacyDraftChange={setDraft}
                catalog={catalog}
              />
            ),
          },
          {
            key: 'monitor',
            label: phrase('指标全景'),
            children: (
              <div>
                {[
                  { label: '一级维度', options: DIM_FILTERS, selected: dimFilter, setSelected: setDimFilter },
                  { label: '实现状态', options: STATUS_FILTERS, selected: statusFilter, setSelected: setStatusFilter },
                ].map(({ label, options, selected, setSelected }) => (
                  <div key={label} role="group" aria-label={phrase(label)} style={pillRow}>
                    {options.map((item) => {
                      const pressed = item.key === 'all' ? selected.length === 0 : selected.includes(item.key);
                      return (
                        <button key={item.key} type="button" aria-pressed={pressed} style={pillStyle(pressed)}
                          onClick={() => setSelected((current) => toggleFilter(current, item.key))}>
                          {phrase(item.label)}
                        </button>
                      );
                    })}
                  </div>
                ))}
                <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, alignItems: 'center', marginBottom: 12 }}>
                  <Input
                    value={q}
                    onChange={(e) => setQ(e.target.value)}
                    placeholder={phrase('搜索 ID / 名称')}
                    style={{ width: 220 }}
                    allowClear
                  />
                  <Button size="small" onClick={() => bulk('select-all')}>{phrase('全选')}</Button>
                  <Button size="small" onClick={() => bulk('select-none')}>{phrase('全不选')}</Button>
                  <Button size="small" onClick={() => bulk('hide-wait')}>{phrase('当前筛选：关掉等待项')}</Button>
                  <Button size="small" onClick={() => bulk('hide-unavailable')}>{phrase('当前筛选：关掉不可用')}</Button>
                </div>
                <div style={{ fontSize: 12, color: 'rgba(0,0,0,.45)', marginBottom: 8 }}>
                  {phrase('将展示 ')}{catalog.filter((m) => !hidden.has(m.metricId)).length} / {catalog.length}
                  {' · '}{phrase('当前筛选 ')}{filteredCatalog.length}{phrase(' 项，已展示 ')}{filteredCatalog.filter((m) => !hidden.has(m.metricId)).length}
                  {monitorOrderLocked && phrase(' · 清空搜索和状态筛选后可调整顺序')}
                </div>
                <div style={cardBox}>
                  {tree.length === 0 ? (
                    <div style={{ padding: 24, color: 'rgba(0,0,0,.45)' }}>{phrase('无匹配指标')}</div>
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
                          <strong>{getActiveLocale() === 'en-US' ? dimensionLabel(dim.key) : dim.label}</strong>
                          <span style={{ color: 'rgba(0,0,0,.45)' }}>{shown}/{ids.length}</span>
                        </label>
                        {dim.subs.map((sub) => {
                          const fullDimension = fullTree.find((item) => item.key === dim.key);
                          const fullSubIndex = fullDimension?.subs.findIndex((item) => item.name === sub.name) ?? -1;
                          const fullSub = fullDimension?.subs[fullSubIndex];
                          return (
                            <div key={sub.name} data-testid={`monitor-module-${moduleKey(dim.key, sub.name)}`}>
                              <div style={{ ...dimRow, paddingLeft: 28, color: 'rgba(0,0,0,.65)', background: '#fafafa' }}>
                                <span>{subDimensionLabel(sub.name)}</span>
                                <div style={{ flex: 1 }} />
                                <OrderButtons
                                  upLabel={phrase('上移二级模块 {0} {1}', [dim.key, subDimensionLabel(sub.name)])}
                                  downLabel={phrase('下移二级模块 {0} {1}', [dim.key, subDimensionLabel(sub.name)])}
                                  upDisabled={monitorOrderLocked || fullSubIndex <= 0}
                                  downDisabled={monitorOrderLocked || fullSubIndex < 0 || fullSubIndex === fullDimension.subs.length - 1}
                                  lockedReason={monitorOrderLocked ? phrase('清空搜索和状态筛选后可调整顺序') : null}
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
                                    <span style={{ minWidth: 0, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{metricDisplayName(m)}</span>
                                    <div style={{ flex: 1 }} />
                                    <OrderButtons
                                      upLabel={phrase('上移指标 {0}', [m.metricId])}
                                      downLabel={phrase('下移指标 {0}', [m.metricId])}
                                      upDisabled={monitorOrderLocked || fullMetricIndex <= 0}
                                      downDisabled={monitorOrderLocked || fullMetricIndex < 0 || fullMetricIndex === fullSub.metrics.length - 1}
                                      lockedReason={monitorOrderLocked ? phrase('清空搜索和状态筛选后可调整顺序') : null}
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
  useI18n();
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

function downloadConfig(config) {
  const url = URL.createObjectURL(new Blob([JSON.stringify(config, null, 2)], { type: 'application/json' }));
  const link = document.createElement('a');
  link.href = url;
  link.download = `display-config-v${config.version}-${Date.now()}.json`;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 0);
}
