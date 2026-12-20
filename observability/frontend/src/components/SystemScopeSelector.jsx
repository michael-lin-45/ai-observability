import React from 'react';
import Select from 'antd/es/select';
import { ALL_AUTHORIZED, useSystemScope } from '../context/SystemScopeContext';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';

/**
 * L8 顶栏系统范围选择器（§N.10.1 单元2）。
 * 放在顶栏时间选择器旁；默认"全部授权系统"只代表当前启用汇总的授权集合，不是全库。
 * loading/none 禁用并提示；selection-required 警示但保持可改选。
 */
const MODE_HINTS = {
  loading: '系统范围尚未就绪',
  none: '尚未获系统授权',
};

export default function SystemScopeSelector() {
  const { locale } = useI18n();
  const scope = useSystemScope();

  if (scope.emptyPlatform) {
    return <span role="status" data-testid="system-scope-selector" style={{ color: '#fff', fontSize: 13 }}>
      {locale === 'en-US' ? 'No agent systems connected' : '暂未接入业务 Agent 系统'}
    </span>;
  }

  const disabled = scope.mode === 'loading' || scope.mode === 'none';
  const value = scope.mode === 'single'
    ? scope.selectedSystemKey
    : scope.mode === 'all' ? ALL_AUTHORIZED : undefined;
  const placeholder = MODE_HINTS[scope.mode] || '请选择系统';
  const displays = scope.systemDisplays || {};
  const selectableKeys = Array.isArray(scope.rollupSystemKeys)
    ? scope.rollupSystemKeys
    : (scope.readableSystemKeys || []);
  const options = [
    { value: ALL_AUTHORIZED, label: phrase('全部授权系统') },
    ...selectableKeys.map((key) => ({ value: key, label: displays[key] || key })),
  ];

  return (
    <span data-testid="system-scope-selector" style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
      {scope.mode === 'selection-required' && (
        <span
          data-testid="system-scope-warning"
          style={{ color: '#ffd666', fontSize: 12, whiteSpace: 'nowrap' }}
        >
          系统授权已变化，请重新选择
        </span>
      )}
      <Select
        aria-label="系统范围"
        data-testid="system-scope-select"
        size="small"
        value={value}
        disabled={disabled}
        options={options}
        onChange={(key) => scope.selectSystem(key)}
        placeholder={placeholder}
        style={{ width: 170 }}
        popupMatchSelectWidth={false}
        className="app-topbar-select"
      />
    </span>
  );
}
