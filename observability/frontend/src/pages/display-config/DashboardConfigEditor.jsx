import React, { useState } from 'react';
import Button from 'antd/es/button';
import Modal from 'antd/es/modal';
import { DeleteOutlined, EditOutlined, UpOutlined, DownOutlined } from '@ant-design/icons';
import { useI18n } from '../../i18n/I18nProvider';
import { getActiveLocale } from '../../i18n/locale';
import CardConfigDialog from './CardConfigDialog';
import { emptyNames, hasNamingConflict, slotName, visibleLetters, zoneName } from './displayConfigModel';
import { moveItem } from './displayOrder';
import { configCopy as c } from './configCopy';
import './display-config.css';

export default function DashboardConfigEditor({ draft, catalog, onChange }) {
  useI18n();
  const [editing, setEditing] = useState(null);
  const [naming, setNaming] = useState(null);
  const [deleting, setDeleting] = useState(null);
  const [previewLocale, setPreviewLocale] = useState(null);
  const activePreview = previewLocale ?? getActiveLocale();
  const zones = draft.dashboard.zones;
  const letters = visibleLetters(zones);
  const conflicts = zones.flatMap((zone) => zone.cards || []).filter(hasNamingConflict).length;
  const changeZones = (next) => onChange({ ...draft, dashboard: { ...draft.dashboard, zones: next } });
  const updateZone = (id, patch) => changeZones(zones.map((zone) => zone.id === id ? { ...zone, ...patch } : zone));
  const applyCard = (card) => {
    const zone = zones.find((item) => item.id === editing.zoneId);
    updateZone(zone.id, { cards: editing.isNew ? [...zone.cards, card] : zone.cards.map((item) => item.id === card.id ? card : item) });
    setEditing(null);
  };
  const startCard = (zone, card) => setEditing({ zoneId: zone.id, isNew: !card, card: card || {
    id: `card-${globalThis.crypto?.randomUUID?.() || Date.now()}`, title: '', color: null,
    primary: { expr: '', label: '', alias: emptyNames() }, secondary: [], legacyNamingResolved: true,
  } });
  const scope = Object.values(letters).join('、');
  return <div className="mc-editor">
    {conflicts > 0 && <div role="status" className="mc-conflict">{c(`有 ${conflicts} 张卡片的旧标题与标签不同。请逐卡确认后保存；原值保留。`, `${conflicts} cards have different legacy titles and labels. Review each before saving; originals stay preserved.`)}</div>}
    <div className="mc-editor-grid"><div className="mc-group-list">
      {zones.map((zone, zi) => <section className={`mc-zone ${zone.hidden ? 'mc-hidden' : ''}`} data-testid={`dashboard-zone-${zone.id}`} key={zone.id}>
        <header className="mc-zone-heading"><span className="mc-letter" data-testid={`group-letter-${zone.id}`}>{zone.kind === 'diagnosis' ? '·' : letters[zone.id] || '—'}</span>
          <div className="mc-zone-title"><strong>{zoneName(zone, getActiveLocale())}</strong>{getActiveLocale() === 'zh-CN' && <small>{zoneName(zone, 'en-US')}</small>}</div>
          <div className="mc-group-actions"><Button type="text" size="small" icon={<UpOutlined />} aria-label={c(`上移模块 ${zoneName(zone)}`, `Move group up ${zoneName(zone, 'en-US')}`)} disabled={zi === 0} onClick={() => changeZones(moveItem(zones, zi, -1))} />
            <Button type="text" size="small" icon={<DownOutlined />} aria-label={c(`下移模块 ${zoneName(zone)}`, `Move group down ${zoneName(zone, 'en-US')}`)} disabled={zi === zones.length - 1} onClick={() => changeZones(moveItem(zones, zi, 1))} />
            <Button size="small" icon={<EditOutlined />} data-testid={zone.kind === 'diagnosis' ? 'edit-diagnosis' : `edit-group-${zone.id}`} onClick={() => setNaming(zone)}>{c('编辑名称', 'Edit names')}</Button>
            {zone.kind !== 'diagnosis' && <Button size="small" data-testid={`add-card-${zone.id}`} onClick={() => startCard(zone)}>{c('添加卡片', 'Add card')}</Button>}
            <Button size="small" aria-label={zone.hidden ? c('显示', 'Show') : c('隐藏', 'Hide')} onClick={() => updateZone(zone.id, { hidden: !zone.hidden })}>{zone.hidden ? c('显示', 'Show') : c('隐藏', 'Hide')}</Button></div>
        </header>
        {zone.hidden && <p className="mc-muted">{c('已隐藏 · 配置仍保留，恢复后自动重新编号。', 'Hidden. Configuration is retained; visible groups are renumbered when restored.')}</p>}
        {zone.kind === 'diagnosis' ? <p className="mc-muted">{c(`诊断摘要只读取未隐藏展示区${scope ? `（${scope}）` : ''}的主/副指标；可配置名称与显隐，判定规则由系统维护。`, `Diagnosis reads primary and secondary metrics from visible groups${scope ? ` (${scope})` : ''}. Configure names and visibility here; judgment rules remain system managed.`)}</p>
          : <div className="mc-card-list">{zone.cards.map((card, ci) => <article className="mc-summary-card" key={card.id} data-testid={`dashboard-card-${card.id}`}>
            <div className="mc-summary-primary"><span className="mc-role">{c('主指标', 'Primary')}</span><strong data-testid={`card-title-${card.id}`}>{slotName(card.primary, catalog, getActiveLocale())}</strong><code>{card.primary?.expr}</code></div>
            {card.secondary.map((slot, index) => <div className="mc-summary-secondary" key={index}><span className="mc-role">{c('副指标', 'Secondary')}</span><span>{slotName(slot, catalog, getActiveLocale())}</span><code>{slot.expr}</code></div>)}
            <footer className="mc-card-actions">{hasNamingConflict(card) && <span className="mc-migration-tag">{c('待确认旧名称', 'Review legacy names')}</span>}
              <Button size="small" data-testid={`edit-card-${card.id}`} onClick={() => startCard(zone, card)}>{c('配置', 'Configure')}</Button>
              <span className="mc-spacer" />
              <Button type="text" size="small" icon={<UpOutlined />} aria-label={c(`上移指标 ${slotName(card.primary, catalog)}`, `Move card up ${slotName(card.primary, catalog, 'en-US')}`)} disabled={ci === 0} onClick={() => updateZone(zone.id, { cards: moveItem(zone.cards, ci, -1) })} />
              <Button type="text" size="small" icon={<DownOutlined />} aria-label={c(`下移指标 ${slotName(card.primary, catalog)}`, `Move card down ${slotName(card.primary, catalog, 'en-US')}`)} disabled={ci === zone.cards.length - 1} onClick={() => updateZone(zone.id, { cards: moveItem(zone.cards, ci, 1) })} />
              <Button type="text" size="small" danger icon={<DeleteOutlined />} aria-label={c(`删除卡片 ${slotName(card.primary, catalog)}`, `Delete card ${slotName(card.primary, catalog, 'en-US')}`)} onClick={() => setDeleting({ zone, card })} /></footer>
          </article>)}</div>}
      </section>)}
    </div><aside className="mc-dashboard-preview" data-testid="preview-pane"><div className="mc-preview-heading"><strong>{c('驾驶舱预览', 'Dashboard preview')}</strong><div>
      <Button size="small" type={activePreview === 'zh-CN' ? 'primary' : 'default'} data-testid="preview-zh" onClick={() => setPreviewLocale('zh-CN')}>{c('中文', 'Chinese')}</Button>
      <Button size="small" type={activePreview === 'en-US' ? 'primary' : 'default'} data-testid="preview-en" onClick={() => setPreviewLocale('en-US')}>English</Button></div></div>
      <p className="mc-muted">{c('仅预览结构和名称，无实时数据。', 'Structure and names only; no live data.')}</p>
      {zones.filter((zone) => !zone.hidden).map((zone) => <section className="mc-preview-zone" key={zone.id}>
        <h3>{letters[zone.id] ? `${letters[zone.id]} · ` : ''}{zoneName(zone, activePreview)}</h3>
        {zone.kind === 'diagnosis' ? <><p className="mc-muted">{c('诊断结论由系统计算', 'Diagnosis is calculated by the system')}</p><p className="mc-muted">{c(`扫描未隐藏展示区${scope ? `（${scope}）` : ''}`, `Scans visible groups${scope ? ` (${scope})` : ''}`)}</p></>
          : zone.cards.map((card) => <div className="mc-preview-card" key={card.id}><div className="mc-preview-primary">{slotName(card.primary, catalog, activePreview)}<b>—</b></div>
            {card.secondary.map((slot, i) => <div className="mc-preview-secondary" key={i}>{slotName(slot, catalog, activePreview)}<span>—</span></div>)}</div>)}
      </section>)}
      <p className="mc-muted">{c('隐藏组不占字母；所有配置在保存后生效。', 'Hidden groups do not take a letter. Changes take effect after saving.')}</p>
    </aside></div>
    {editing && <CardConfigDialog key={editing.card.id} card={editing.card} catalog={catalog} previewLocale={activePreview} onCancel={() => setEditing(null)} onApply={applyCard} />}
    {naming && <NameDialog key={naming.id} zone={naming} onCancel={() => setNaming(null)} onApply={(nameI18n) => { updateZone(naming.id, { nameI18n }); setNaming(null); }} />}
    {deleting && <Modal open title={c('删除卡片？', 'Delete card?')} okText={c('删除卡片', 'Delete card')} cancelText={c('取消', 'Cancel')} okButtonProps={{ danger: true }} onCancel={() => setDeleting(null)}
      onOk={() => { updateZone(deleting.zone.id, { cards: deleting.zone.cards.filter((card) => card.id !== deleting.card.id) }); setDeleting(null); }}>
      {c('只移除本卡片的展示引用，不删除目录指标及历史数据。', 'Only this card reference is removed. Catalog metrics and historical data are retained.')}</Modal>}
  </div>;
}

function NameDialog({ zone, onApply, onCancel }) {
  const [names, setNames] = useState({ ...zone.nameI18n });
  const [error, setError] = useState(false);
  const prefix = zone.kind === 'diagnosis' ? 'diagnosis' : 'group';
  return <Modal open title={zone.kind === 'diagnosis' ? c('编辑诊断名称', 'Edit diagnosis names') : c('编辑分组名称', 'Edit group names')}
    onCancel={onCancel} maskClosable={false} footer={<><Button onClick={onCancel}>{c('取消', 'Cancel')}</Button>
      <Button type="primary" data-testid={`${prefix}-apply`} onClick={() => {
        if (!names['zh-CN']?.trim() || !names['en-US']?.trim()) { setError(true); return; }
        onApply({ 'zh-CN': names['zh-CN'].trim(), 'en-US': names['en-US'].trim() });
      }}>{c('完成配置', 'Apply to draft')}</Button></>}>
    <div className="mc-name-dialog" data-testid={`${prefix}-dialog`}>
      {error && <p role="alert" className="mc-error">{c('请填写中文及英文名称', 'Enter both Chinese and English names.')}</p>}
      <label>{c('中文名称', 'Name in Chinese')}<input lang="zh-CN" data-testid={`${prefix}-name-zh`} value={names['zh-CN'] || ''} onChange={(e) => setNames({ ...names, 'zh-CN': e.target.value })} /></label>
      <label>{c('英文名称', 'Name in English')}<input lang="en-US" data-testid={`${prefix}-name-en`} value={names['en-US'] || ''} onChange={(e) => setNames({ ...names, 'en-US': e.target.value })} /></label>
    </div>
  </Modal>;
}
