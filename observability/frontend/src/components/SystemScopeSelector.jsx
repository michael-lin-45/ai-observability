import React, { useContext, useEffect, useMemo, useRef, useState } from 'react';
import { UNSAFE_LocationContext } from 'react-router-dom';
import {
  ALL_AUTHORIZED,
  useSystemScope,
} from '../context/SystemScopeContext';
import {
  requiredPermissionsForPath,
  resolveOperationScope,
} from '../lib/systemScopeModel';
import { useI18n } from '../i18n/I18nProvider';

/**
 * 顶栏多系统范围选择器（87 P2 §4.1）：
 * - 展示动态汇总（全部授权系统 · N 个）、单系统、多系统子集、重选警示、无授权五种状态；
 * - 下拉面板支持：动态全部快捷项、搜索过滤、非汇总系统明确标注且允许显式选择（B03）、
 *   全选当前（含真实 indeterminate 半选态，生成手工快照 subset，B04）、重置（回动态全部）、
 *   确定（0 项禁用，禁止提交空选择）；
 * - 自动感知当前页面所需权限（B16：例如日志页仅展示 OBS_LOG_READ 授权系统）。
 */
export default function SystemScopeSelector({ requiredPermissions, permissionCode } = {}) {
  const { locale } = useI18n();
  const isEn = locale === 'en-US';
  const scope = useSystemScope();
  const locationContext = useContext(UNSAFE_LocationContext);
  const pathname = locationContext?.location?.pathname || '';

  const [open, setOpen] = useState(false);
  const [search, setSearch] = useState('');
  const [draftKeys, setDraftKeys] = useState([]);
  const containerRef = useRef(null);
  const selectAllRef = useRef(null);

  const pagePermissions = useMemo(() => {
    if (Array.isArray(requiredPermissions) && requiredPermissions.length > 0) {
      return requiredPermissions;
    }
    if (typeof permissionCode === 'string' && permissionCode.trim()) {
      return [permissionCode.trim()];
    }
    return requiredPermissionsForPath(pathname);
  }, [requiredPermissions, permissionCode, pathname]);

  const opScope = useMemo(
    () => resolveOperationScope(scope, pagePermissions),
    [scope, pagePermissions],
  );

  const visibleKeys = opScope.visibleKeys;
  const rollupKeys = opScope.rollupKeys;
  const rollupSet = useMemo(() => new Set(rollupKeys), [rollupKeys]);
  const displays = scope.systemDisplays || {};

  const selectedKeys = useMemo(() => {
    if (scope.mode === 'single' && scope.selectedSystemKey) {
      return [scope.selectedSystemKey];
    }
    if (scope.mode === 'subset' && Array.isArray(scope.selectedSystemKeys)) {
      return scope.selectedSystemKeys;
    }
    return [];
  }, [scope.mode, scope.selectedSystemKey, scope.selectedSystemKeys]);

  // 检测跨页操作范围不匹配（B16）或无可汇总系统（B03）
  const isOperationMismatch = Boolean(
    opScope.operationScoped
    && (scope.mode === 'single' || scope.mode === 'subset')
    && selectedKeys.length > 0
    && !selectedKeys.every((k) => visibleKeys.includes(k)),
  );
  const isEmptyRollup = Boolean(
    scope.mode === 'all' && visibleKeys.length > 0 && rollupKeys.length === 0,
  );
  const isNoOperationSystems = Boolean(
    opScope.operationScoped && scope.mode !== 'loading' && visibleKeys.length === 0,
  );

  let effectiveMode = scope.mode;
  if (isNoOperationSystems) {
    effectiveMode = 'none';
  } else if (isOperationMismatch || isEmptyRollup) {
    effectiveMode = 'selection-required';
  }

  // 下拉打开时初始化草稿选中项
  const openDropdown = () => {
    if (effectiveMode === 'loading' || effectiveMode === 'none') return;
    if (open) {
      setOpen(false);
      return;
    }
    if (effectiveMode === 'single' && scope.selectedSystemKey && visibleKeys.includes(scope.selectedSystemKey)) {
      setDraftKeys([scope.selectedSystemKey]);
    } else if (effectiveMode === 'subset') {
      setDraftKeys(selectedKeys.filter((k) => visibleKeys.includes(k)));
    } else if (effectiveMode === 'all') {
      setDraftKeys([...rollupKeys]);
    } else {
      setDraftKeys([]);
    }
    setSearch('');
    setOpen(true);
  };

  // 点击外部或按 Escape 关闭面板
  useEffect(() => {
    if (!open) return undefined;
    const handleOutside = (event) => {
      if (containerRef.current && !containerRef.current.contains(event.target)) {
        setOpen(false);
      }
    };
    const handleKeyDown = (event) => {
      if (event.key === 'Escape') setOpen(false);
    };
    document.addEventListener('mousedown', handleOutside);
    document.addEventListener('keydown', handleKeyDown);
    return () => {
      document.removeEventListener('mousedown', handleOutside);
      document.removeEventListener('keydown', handleKeyDown);
    };
  }, [open]);

  // 范围代次变化时自动关闭打开的面板，避免残留旧草稿
  useEffect(() => {
    setOpen(false);
  }, [scope.generation]);

  const filteredKeys = useMemo(() => {
    const q = search.trim().toLowerCase();
    if (!q) return visibleKeys;
    return visibleKeys.filter((key) => {
      const label = (displays[key] || '').toLowerCase();
      return key.toLowerCase().includes(q) || label.includes(q);
    });
  }, [visibleKeys, search, displays]);

  const draftSet = useMemo(() => new Set(draftKeys), [draftKeys]);
  const checkedInFiltered = filteredKeys.filter((k) => draftSet.has(k)).length;
  const allFilteredChecked = filteredKeys.length > 0 && checkedInFiltered === filteredKeys.length;
  const someFilteredChecked = checkedInFiltered > 0 && checkedInFiltered < filteredKeys.length;

  useEffect(() => {
    if (selectAllRef.current) {
      selectAllRef.current.indeterminate = someFilteredChecked;
    }
  }, [someFilteredChecked, open]);

  if (scope.emptyPlatform) {
    return (
      <span role="status" data-testid="system-scope-selector" style={{ color: '#fff', fontSize: 13 }}>
        {isEn ? 'No agent systems connected' : '暂未接入业务 Agent 系统'}
      </span>
    );
  }

  const disabled = effectiveMode === 'loading' || effectiveMode === 'none';

  const labelForKey = (key) => displays[key] || key;

  let triggerLabel;
  if (effectiveMode === 'loading') {
    triggerLabel = isEn ? 'Loading scope...' : '系统范围尚未就绪';
  } else if (effectiveMode === 'none') {
    triggerLabel = isEn ? 'No authorized systems' : '尚未获系统授权';
  } else if (effectiveMode === 'selection-required') {
    triggerLabel = isEn ? 'Re-select systems' : '请重新选择系统';
  } else if (effectiveMode === 'single' && scope.selectedSystemKey) {
    triggerLabel = labelForKey(scope.selectedSystemKey);
  } else if (effectiveMode === 'subset') {
    if (selectedKeys.length <= 2) {
      triggerLabel = selectedKeys.map(labelForKey).join(' + ');
    } else {
      triggerLabel = isEn
        ? `${selectedKeys.length} systems selected`
        : `已选 ${selectedKeys.length} 个系统`;
    }
  } else {
    const count = rollupKeys.length;
    triggerLabel = isEn
      ? `All authorized · ${count}`
      : `全部授权系统 · ${count} 个`;
  }

  const warningText = isOperationMismatch
    ? (isEn ? 'Scope mismatch for this page, please re-select' : '当前页无权访问已选系统，请重新选择')
    : isEmptyRollup
      ? (isEn ? 'No rollup systems, please select explicitly' : '无可汇总系统，请显式选择')
      : (isEn ? 'System access changed, please re-select' : '系统授权已变化，请重新选择');

  const handleToggleKey = (key) => {
    setDraftKeys((prev) => (
      prev.includes(key) ? prev.filter((k) => k !== key) : [...prev, key]
    ));
  };

  const handleToggleSelectAllFiltered = () => {
    if (allFilteredChecked) {
      const filteredSet = new Set(filteredKeys);
      setDraftKeys((prev) => prev.filter((k) => !filteredSet.has(k)));
    } else {
      setDraftKeys((prev) => [...new Set([...prev, ...filteredKeys])]);
    }
  };

  const handleSelectAllDynamic = () => {
    if (rollupKeys.length === 0) return;
    if (typeof scope.selectAll === 'function') {
      scope.selectAll();
    } else if (typeof scope.selectSystem === 'function') {
      scope.selectSystem(ALL_AUTHORIZED);
    }
    setOpen(false);
  };

  const handleReset = () => {
    if (rollupKeys.length === 0) return;
    if (typeof scope.resetToAll === 'function') {
      scope.resetToAll();
    } else if (typeof scope.selectAll === 'function') {
      scope.selectAll();
    } else if (typeof scope.selectSystem === 'function') {
      scope.selectSystem(ALL_AUTHORIZED);
    }
    setOpen(false);
  };

  const handleConfirm = () => {
    const validDraft = draftKeys.filter((k) => visibleKeys.includes(k));
    if (validDraft.length === 0) return;
    if (validDraft.length === 1) {
      scope.selectSystem?.(validDraft[0]);
    } else if (typeof scope.selectSubset === 'function') {
      scope.selectSubset(validDraft);
    } else {
      scope.selectSystem?.(validDraft[0]);
    }
    setOpen(false);
  };

  return (
    <span
      ref={containerRef}
      data-testid="system-scope-selector"
      style={{ position: 'relative', display: 'inline-flex', alignItems: 'center', gap: 6 }}
    >
      {effectiveMode === 'selection-required' && (
        <span
          data-testid="system-scope-warning"
          role="alert"
          style={{ color: '#ffd666', fontSize: 12, whiteSpace: 'nowrap' }}
        >
          {warningText}
        </span>
      )}

      <button
        type="button"
        role="combobox"
        aria-label={isEn ? 'System scope' : '系统范围'}
        aria-haspopup="dialog"
        aria-expanded={open}
        data-testid="system-scope-select"
        disabled={disabled}
        onClick={openDropdown}
        className="app-topbar-select"
        style={{
          display: 'inline-flex',
          alignItems: 'center',
          justifyContent: 'space-between',
          gap: 8,
          minWidth: 168,
          maxWidth: 260,
          height: 24,
          padding: '0 10px',
          borderRadius: 4,
          fontSize: 12,
          lineHeight: '22px',
          cursor: disabled ? 'not-allowed' : 'pointer',
          opacity: disabled ? 0.65 : 1,
          color: effectiveMode === 'selection-required' ? '#ffd666' : '#fff',
          background: 'rgba(255, 255, 255, 0.12)',
          border: effectiveMode === 'selection-required'
            ? '1px solid #ffd666'
            : '1px solid rgba(255, 255, 255, 0.28)',
          whiteSpace: 'nowrap',
          overflow: 'hidden',
          textOverflow: 'ellipsis',
        }}
      >
        <span style={{ overflow: 'hidden', textOverflow: 'ellipsis' }}>{triggerLabel}</span>
        <span aria-hidden="true" style={{ fontSize: 10, opacity: 0.85 }}>{open ? '▲' : '▼'}</span>
      </button>

      {open && (
        <div
          role="dialog"
          aria-label={isEn ? 'Select systems' : '选择系统范围'}
          data-testid="system-scope-dropdown"
          style={{
            position: 'absolute',
            top: 'calc(100% + 6px)',
            right: 0,
            zIndex: 1050,
            width: 310,
            background: '#fff',
            color: 'rgba(0, 0, 0, 0.88)',
            borderRadius: 8,
            boxShadow: '0 6px 20px rgba(0, 0, 0, 0.18)',
            border: '1px solid #e5e7eb',
            padding: 10,
            display: 'flex',
            flexDirection: 'column',
            gap: 8,
          }}
        >
          {/* 顶部快捷项：全部授权系统（动态汇总） */}
          <button
            type="button"
            data-testid="scope-option-all"
            disabled={rollupKeys.length === 0}
            onClick={handleSelectAllDynamic}
            style={{
              width: '100%',
              textAlign: 'left',
              padding: '6px 8px',
              borderRadius: 6,
              border: effectiveMode === 'all' ? '1px solid #1677ff' : '1px solid #e5e7eb',
              background: effectiveMode === 'all' ? '#e6f4ff' : '#fafafa',
              color: rollupKeys.length === 0 ? 'rgba(0,0,0,0.35)' : '#1677ff',
              cursor: rollupKeys.length === 0 ? 'not-allowed' : 'pointer',
              fontSize: 12,
              fontWeight: 600,
              display: 'flex',
              flexDirection: 'column',
              gap: 2,
            }}
          >
            <span>
              {isEn
                ? `All authorized (dynamic) · ${rollupKeys.length}`
                : `全部授权系统（动态汇总）· ${rollupKeys.length} 个`}
            </span>
            {rollupKeys.length === 0 && (
              <span
                data-testid="scope-empty-rollup-hint"
                style={{ fontSize: 11, fontWeight: 400, color: '#fa8c16' }}
              >
                {isEn
                  ? 'No systems enabled for default rollup; select explicitly below'
                  : '当前无可计入默认汇总的系统，请在下方显式选择'}
              </span>
            )}
          </button>

          {/* 搜索框 */}
          <input
            type="text"
            data-testid="scope-search-input"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder={isEn ? 'Search system name or key...' : '搜索系统名称或标识…'}
            style={{
              width: '100%',
              boxSizing: 'border-box',
              padding: '5px 8px',
              fontSize: 12,
              borderRadius: 4,
              border: '1px solid #d9d9d9',
              outline: 'none',
            }}
          />

          {/* 授权系统多选列表 */}
          <div
            data-testid="scope-system-list"
            style={{
              maxHeight: 220,
              overflowY: 'auto',
              display: 'flex',
              flexDirection: 'column',
              gap: 4,
            }}
          >
            {filteredKeys.length === 0 ? (
              <div style={{ padding: '12px 4px', textAlign: 'center', fontSize: 12, color: 'rgba(0,0,0,0.45)' }}>
                {isEn ? 'No matching systems' : '无匹配的系统'}
              </div>
            ) : (
              filteredKeys.map((key) => {
                const checked = draftSet.has(key);
                const isNonRollup = !rollupSet.has(key);
                const displayName = labelForKey(key);
                return (
                  <label
                    key={key}
                    data-testid={`scope-item-${key}`}
                    style={{
                      display: 'flex',
                      alignItems: 'center',
                      gap: 8,
                      padding: '5px 6px',
                      borderRadius: 4,
                      cursor: 'pointer',
                      fontSize: 12,
                      background: checked ? '#f0f7ff' : 'transparent',
                    }}
                  >
                    <input
                      type="checkbox"
                      data-testid={`scope-checkbox-${key}`}
                      checked={checked}
                      onChange={() => handleToggleKey(key)}
                    />
                    <span style={{ flex: 1, minWidth: 0, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                      <span>{displayName}</span>
                      {displayName !== key && (
                        <span style={{ marginLeft: 4, fontSize: 11, color: 'rgba(0,0,0,0.45)' }}>
                          ({key})
                        </span>
                      )}
                    </span>
                    {isNonRollup && (
                      <span
                        data-testid={`scope-non-rollup-${key}`}
                        style={{
                          fontSize: 10,
                          padding: '1px 5px',
                          borderRadius: 3,
                          background: '#fff7e6',
                          border: '1px solid #ffd591',
                          color: '#d46b08',
                          whiteSpace: 'nowrap',
                        }}
                      >
                        {isEn ? 'Excluded from rollup' : '不计入默认汇总'}
                      </span>
                    )}
                  </label>
                );
              })
            )}
          </div>

          {/* 底部操作栏：全选当前（含半选态） / 重置 / 确定 */}
          <div
            style={{
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'space-between',
              gap: 8,
              borderTop: '1px solid #f0f0f0',
              paddingTop: 8,
            }}
          >
            <label
              style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: 12, cursor: 'pointer' }}
            >
              <input
                ref={selectAllRef}
                type="checkbox"
                data-testid="scope-select-all-checkbox"
                checked={allFilteredChecked}
                disabled={filteredKeys.length === 0}
                onChange={handleToggleSelectAllFiltered}
              />
              <span>{isEn ? 'Select all' : '全选当前'}</span>
            </label>

            <div style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
              <button
                type="button"
                data-testid="scope-reset-btn"
                disabled={rollupKeys.length === 0}
                onClick={handleReset}
                style={{
                  padding: '3px 10px',
                  fontSize: 12,
                  borderRadius: 4,
                  border: '1px solid #d9d9d9',
                  background: '#fff',
                  color: rollupKeys.length === 0 ? 'rgba(0,0,0,0.25)' : 'rgba(0,0,0,0.75)',
                  cursor: rollupKeys.length === 0 ? 'not-allowed' : 'pointer',
                }}
              >
                {isEn ? 'Reset' : '重置'}
              </button>
              <button
                type="button"
                data-testid="scope-confirm-btn"
                disabled={draftKeys.length === 0}
                onClick={handleConfirm}
                style={{
                  padding: '3px 12px',
                  fontSize: 12,
                  borderRadius: 4,
                  border: 'none',
                  background: draftKeys.length === 0 ? '#d9d9d9' : '#1677ff',
                  color: '#fff',
                  cursor: draftKeys.length === 0 ? 'not-allowed' : 'pointer',
                  fontWeight: 500,
                }}
              >
                {isEn ? 'Confirm' : '确定'}
              </button>
            </div>
          </div>
        </div>
      )}
    </span>
  );
}
