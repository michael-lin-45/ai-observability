import React, { useState } from 'react';
import Modal from 'antd/es/modal';
import Button from 'antd/es/button';
import { DeleteOutlined, UpOutlined, DownOutlined } from '@ant-design/icons';
import { useI18n } from '../../i18n/I18nProvider';
import { dimensionLabel, subDimensionLabel } from '../../i18n/metricPresentation';
import { getActiveLocale } from '../../i18n/locale';
import { catalogName, emptyNames, filterPickerCatalog, hasNamingConflict, slotName, validateCard } from './displayConfigModel';
import { moveItem } from './displayOrder';
import { configCopy as c, configError } from './configCopy';

export default function CardConfigDialog({ card, catalog, previewLocale, availableCapabilities = [], onCancel, onApply }) {
  useI18n();
  const [draft, setDraft] = useState(() => structuredClone(card));
  const [error, setError] = useState('');
  const patchSlot = (index, patch) => setDraft((old) => index === -1
    ? { ...old, primary: { ...old.primary, ...patch } }
    : { ...old, secondary: old.secondary.map((slot, i) => i === index ? { ...slot, ...patch } : slot) });
  const submit = () => {
    const problem = validateCard(draft, catalog);
    setError(problem);
    if (!problem) onApply(draft);
  };
  return <Modal open title={c('配置指标卡片', 'Configure metric card')} width={1080} onCancel={onCancel}
    maskClosable={false} footer={<><Button data-testid="card-cancel" onClick={onCancel}>{c('取消', 'Cancel')}</Button>
      <Button type="primary" data-testid="card-apply" onClick={submit}>{c('完成配置', 'Apply to draft')}</Button></>}
    className="mc-card-dialog">
    <div data-testid="card-dialog">
      <p className="mc-muted">{c('完成仅更新页面草稿；取消或 ESC 不保留本次修改。', 'Apply updates the page draft only. Cancel or ESC discards these changes.')}</p>
      {error && <div role="alert" className="mc-error">{configError(error)}</div>}
      {hasNamingConflict(draft) && <section className="mc-conflict">
        <strong>{c('旧标题与旧标签不同，请明确合并方式', 'The legacy title and label differ. Choose how to merge them.')}</strong>
        <p>{c('原值将保留备查，之后只使用一套双语别名。', 'Original values remain preserved. The card will use one bilingual alias.')}</p>
        <Button onClick={() => setDraft({ ...draft, primary: { ...draft.primary, alias: { ...draft.primary.alias, 'zh-CN': draft.title } }, legacyNamingResolved: true })}>{c('使用旧标题：', 'Use legacy title: ')}{draft.title}</Button>
        <Button onClick={() => setDraft({ ...draft, primary: { ...draft.primary, alias: { ...draft.primary.alias, 'zh-CN': draft.primary.label } }, legacyNamingResolved: true })}>{c('使用旧标签：', 'Use legacy label: ')}{draft.primary.label}</Button>
        <Button onClick={() => setDraft({ ...draft, legacyNamingResolved: true })}>{c('确认使用下方别名', 'Confirm the aliases below')}</Button>
      </section>}
      <div className="mc-dialog-grid"><div>
        <MetricSlot slot={draft.primary} prefix="primary" primary catalog={catalog} onChange={(patch) => patchSlot(-1, patch)}
          onDelete={() => patchSlot(-1, { expr: '' })} />
        {(draft.secondary || []).map((slot, index) => <MetricSlot key={index} slot={slot} prefix={`secondary-${index}`}
          catalog={catalog} index={index} onChange={(patch) => patchSlot(index, patch)}
          onDelete={() => setDraft({ ...draft, secondary: draft.secondary.filter((_, i) => i !== index) })}
          order={<><Button type="text" size="small" icon={<UpOutlined />} aria-label={c('上移副指标', 'Move secondary up')} disabled={index === 0}
            onClick={() => setDraft({ ...draft, secondary: moveItem(draft.secondary, index, -1) })} />
            <Button type="text" size="small" icon={<DownOutlined />} aria-label={c('下移副指标', 'Move secondary down')} disabled={index === draft.secondary.length - 1}
              onClick={() => setDraft({ ...draft, secondary: moveItem(draft.secondary, index, 1) })} /></>} />)}
        <Button data-testid="add-secondary" onClick={() => setDraft({ ...draft, secondary: [...draft.secondary, { expr: '', label: '', alias: emptyNames() }] })}>{c('＋ 添加副指标', '＋ Add secondary metric')}</Button>
        <section style={{ marginTop: 12, padding: '10px 12px', border: '1px solid #f0f0f0', borderRadius: 6, background: '#fafafa', display: 'grid', gap: 8 }}>
          <strong style={{ fontSize: 12 }}>{c('业务能力约束（可选）', 'Business capability requirements (optional)')}</strong>
          <label style={{ display: 'flex', alignItems: 'center', gap: 6, fontSize: 12 }}>
            <input
              type="checkbox"
              data-testid="card-required-checkbox"
              checked={Boolean(draft.required)}
              onChange={(e) => setDraft({ ...draft, required: e.target.checked })}
            />
            <span>{c('必选卡（若目标范围无任何系统满足此卡能力，将阻止绑定或触发整页不适用）', 'Required card (blocks binding or marks page incompatible if no target system supports it)')}</span>
          </label>
          <label style={{ display: 'grid', gap: 4, fontSize: 12 }}>
            <span>{c('所需系统能力编码（逗号分隔）', 'Required capability codes (comma-separated)')}</span>
            <input
              data-testid="card-required-capabilities"
              value={Array.isArray(draft.requiredCapabilities) ? draft.requiredCapabilities.join(', ') : ''}
              placeholder={availableCapabilities.length ? availableCapabilities.slice(0, 3).join(', ') : 'e.g. CREDIT_CARD_BENEFITS'}
              onChange={(e) => {
                const list = e.target.value.split(',').map((s) => s.trim()).filter(Boolean);
                setDraft({ ...draft, requiredCapabilities: list });
              }}
            />
          </label>
        </section>
      </div><aside className="mc-local-preview"><strong>{c('卡片预览', 'Card preview')}</strong><p className="mc-muted">{c('别名为空时使用对应语言的目录名称。', 'Blank aliases use the catalog name in the same language.')}</p>
        <div className="mc-preview-primary">{slotName(draft.primary, catalog, previewLocale)}<b>—</b></div>
        {draft.secondary.map((slot, index) => <div className="mc-preview-secondary" key={index}>{slotName(slot, catalog, previewLocale)} <span>—</span></div>)}
        <p className="mc-muted">{c('结构预览，无实时数据，不执行公式。', 'Structure only. No live data or expression evaluation.')}</p>
      </aside></div>
    </div>
  </Modal>;
}

function MetricSlot({ slot, prefix, primary = false, catalog, index, onChange, onDelete, order }) {
  const [dimension, setDimension] = useState('');
  const [subDimension, setSubDimension] = useState('');
  const [query, setQuery] = useState('');
  const dimensions = [...new Set(catalog.map((m) => m.dimension).filter(Boolean))];
  const subs = [...new Set(catalog.filter((m) => !dimension || m.dimension === dimension).map((m) => m.subDimension).filter(Boolean))];
  const options = filterPickerCatalog(catalog, { dimension, subDimension, query });
  const simple = /^[A-Z]{2,8}-\d{3}$/.test(slot.expr || '');
  const selected = catalog.find((entry) => entry.metricId === slot.expr);
  const keepSelection = simple && !options.some((entry) => entry.metricId === slot.expr);
  return <section className={`mc-slot ${primary ? 'mc-slot-primary' : 'mc-slot-secondary'}`}>
    <div className="mc-slot-heading"><strong>{primary ? c('主指标 · 必选', 'Primary metric · Required') : `${c('副指标', 'Secondary metric')} ${index + 1}`}</strong>
      <div>{order}<Button type="text" danger icon={<DeleteOutlined />} aria-label={primary ? c('清空主指标', 'Clear primary metric') : c('删除副指标', 'Remove secondary metric')} title={primary ? c('清空主指标', 'Clear primary metric') : c('删除副指标', 'Remove secondary metric')} onClick={onDelete} /></div></div>
    <div className="mc-field-pair">
      <label>{c('一级维度', 'Dimension')}<select data-testid={`${prefix}-dim`} value={dimension} onChange={(e) => { setDimension(e.target.value); setSubDimension(''); }}>
        <option value="">{c('全部一级维度', 'All dimensions')}</option>{dimensions.map((dim) => <option key={dim} value={dim}>{dim} · {dimensionLabel(dim)}</option>)}</select></label>
      <label>{c('二级维度', 'Sub-dimension')}<select data-testid={`${prefix}-subdim`} value={subDimension} onChange={(e) => setSubDimension(e.target.value)}>
        <option value="">{c('全部二级维度', 'All sub-dimensions')}</option>{subs.map((sub) => <option key={sub} value={sub}>{subDimensionLabel(sub)}</option>)}</select></label>
    </div>
    <label>{c('搜索中文、英文名称或 ID', 'Search Chinese / English name or ID')}<input data-testid={`${prefix}-search`} value={query} onChange={(e) => setQuery(e.target.value)} placeholder={c('例如：访问、visitors、USG-001', 'e.g. visitors, USG-001')} /></label>
    <label>{c('选择指标', 'Select metric')} <small>({options.length})</small><select data-testid={`${prefix}-metric`} value={simple ? slot.expr : ''} onChange={(e) => onChange({ expr: e.target.value })}>
      <option value="">{simple ? c('请选择', 'Select') : slot.expr ? c('保留高级公式；可重新选择单指标', 'Advanced expression retained; select to replace') : c('请选择', 'Select')}</option>
      {keepSelection && <option value={slot.expr}>{slot.expr} · {catalogName(selected || { metricId: slot.expr }, getActiveLocale())} ({c('已选', 'Selected')})</option>}
      {options.map((entry) => <option key={entry.metricId} value={entry.metricId}>{entry.metricId} · {catalogName(entry, 'zh-CN')} / {catalogName(entry, 'en-US')}</option>)}
    </select></label>
    <div className="mc-selected">{c('已选：', 'Selected: ')}{slot.expr || c('未选择', 'None')} {selected ? `· ${catalogName(selected, getActiveLocale())}` : ''}</div>
    <div className="mc-field-pair">
      <label>{c('中文别名（可选）', 'Alias in Chinese (optional)')}<input lang="zh-CN" data-testid={`${prefix}-alias-zh`} value={slot.alias?.['zh-CN'] || ''} onChange={(e) => onChange({ alias: { ...slot.alias, 'zh-CN': e.target.value } })} /></label>
      <label>{c('英文别名（可选）', 'Alias in English (optional)')}<input lang="en-US" data-testid={`${prefix}-alias-en`} value={slot.alias?.['en-US'] || ''} onChange={(e) => onChange({ alias: { ...slot.alias, 'en-US': e.target.value } })} /></label>
    </div>
    <details open={!simple && Boolean(slot.expr)}><summary>{c('高级公式 · 保留原表达式', 'Advanced expression · Original value retained')}</summary>
      <label>{c('指标表达式', 'Metric expression')}<input data-testid={`${prefix}-expr`} value={slot.expr || ''} onChange={(e) => onChange({ expr: e.target.value })} /></label>
    </details>
  </section>;
}
