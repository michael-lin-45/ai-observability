import React, { useMemo, useState } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Checkbox from 'antd/es/checkbox';
import Divider from 'antd/es/divider';
import Empty from 'antd/es/empty';
import Input from 'antd/es/input';
import Space from 'antd/es/space';
import Tag from 'antd/es/tag';
import Typography from 'antd/es/typography';
import { useI18n } from '../../i18n/I18nProvider';
import {
  evaluatePermissionCatalog,
  getGroupLabel,
  getPermissionDescription,
  getPermissionLabel,
  isExplicitOnlyPermission,
  isLockedForActor,
  isSensitivePermission,
} from '../../security/permissionCatalog';

const { Text } = Typography;

function matchesPermissionQuery(item, query) {
  if (!query) return true;
  const needle = query.toLowerCase();
  return [
    item.code,
    item.nameZh,
    item.nameEn,
    item.name,
    item.descriptionZh,
    item.descriptionEn,
    item.description,
  ].some((field) => typeof field === 'string' && field.toLowerCase().includes(needle));
}

function normalizeSystems(systems) {
  if (!Array.isArray(systems)) return [];
  return systems
    .filter((item) => item && typeof item.systemKey === 'string' && item.systemKey.trim() !== '')
    .map((item) => ({
      systemKey: item.systemKey.trim(),
      displayName: (typeof item.displayName === 'string' && item.displayName.trim()) || item.systemKey.trim(),
      status: item.status || 'ACTIVE',
      includedInAll: item.includedInAll !== false,
    }));
}

export default function RoleAccessEditor({
  permissions = [],
  systems = [],
  selectedPermissions = [],
  selectedSystems = [],
  onPermissionsChange,
  onSystemsChange,
  disabled = false,
  catalogOnly = false,
  actorPermissions = null,
  isSuperAdmin = false,
  catalogError = '',
  onRefreshCatalog = null,
  defaultTemplateSlot = null,
  showSystemSection = true,
}) {
  const { locale } = useI18n();
  const isEn = locale === 'en-US';
  const [permQuery, setPermQuery] = useState('');
  const [systemQuery, setSystemQuery] = useState('');

  const evaluation = useMemo(() => evaluatePermissionCatalog(permissions), [permissions]);
  const normalizedSystems = useMemo(() => normalizeSystems(systems), [systems]);
  const selectedPermSet = useMemo(() => new Set(selectedPermissions), [selectedPermissions]);
  const selectedSystemSet = useMemo(() => new Set(selectedSystems), [selectedSystems]);

  const trimmedPermQuery = permQuery.trim();
  const isPermFiltered = trimmedPermQuery.length > 0;

  const visibleGroups = useMemo(() => (
    evaluation.groups
      .map((group) => ({
        ...group,
        visibleItems: group.items.filter((item) => matchesPermissionQuery(item, trimmedPermQuery)),
      }))
      .filter((group) => group.visibleItems.length > 0)
  ), [evaluation.groups, trimmedPermQuery]);

  const trimmedSystemQuery = systemQuery.trim().toLowerCase();
  const visibleSystems = useMemo(() => {
    if (!trimmedSystemQuery) return normalizedSystems;
    return normalizedSystems.filter((sys) => (
      sys.systemKey.toLowerCase().includes(trimmedSystemQuery)
      || sys.displayName.toLowerCase().includes(trimmedSystemQuery)
    ));
  }, [normalizedSystems, trimmedSystemQuery]);

  const toggleSinglePermission = (code, checked) => {
    if (disabled || catalogOnly || !onPermissionsChange) return;
    if (checked) {
      if (!selectedPermSet.has(code)) {
        onPermissionsChange([...selectedPermissions, code]);
      }
    } else {
      onPermissionsChange(selectedPermissions.filter((item) => item !== code));
    }
  };

  const toggleGroupPermissions = (group) => {
    if (disabled || catalogOnly || !onPermissionsChange) return;
    // Never auto-select or modify sensitive, locked, unknown, explicit-only, or hidden items.
    const toggleable = group.visibleItems.filter((item) => (
      !item.unknown
      && !isSensitivePermission(item)
      && !isExplicitOnlyPermission(item)
      && !isLockedForActor(item, actorPermissions, isSuperAdmin)
    ));
    if (toggleable.length === 0) return;

    const allChecked = toggleable.every((item) => selectedPermSet.has(item.code));
    if (allChecked) {
      const toRemove = new Set(toggleable.map((item) => item.code));
      onPermissionsChange(selectedPermissions.filter((code) => !toRemove.has(code)));
    } else {
      const next = [...selectedPermissions];
      for (const item of toggleable) {
        if (!selectedPermSet.has(item.code)) next.push(item.code);
      }
      onPermissionsChange(next);
    }
  };

  const toggleSingleSystem = (systemKey, checked) => {
    if (disabled || catalogOnly || !onSystemsChange) return;
    if (checked) {
      if (!selectedSystemSet.has(systemKey)) {
        onSystemsChange([...selectedSystems, systemKey]);
      }
    } else {
      onSystemsChange(selectedSystems.filter((item) => item !== systemKey));
    }
  };

  const selectCurrentSystemSnapshot = () => {
    if (disabled || catalogOnly || !onSystemsChange) return;
    const activeVisible = visibleSystems
      .filter((sys) => sys.status === 'ACTIVE')
      .map((sys) => sys.systemKey);
    const next = [...selectedSystems];
    for (const key of activeVisible) {
      if (!selectedSystemSet.has(key)) next.push(key);
    }
    onSystemsChange(next);
  };

  const clearSystems = () => {
    if (disabled || catalogOnly || !onSystemsChange) return;
    onSystemsChange([]);
  };

  const showIncompleteBanner = !catalogOnly && (Boolean(catalogError) || !evaluation.complete);
  const showUnknownBanner = !catalogOnly && evaluation.hasUnknown;

  return (
    <div className="role-access-editor" data-testid="role-access-editor">
      {showIncompleteBanner && (
        <Alert
          role="alert"
          type="error"
          showIcon
          data-testid="catalog-incomplete-banner"
          message={isEn
            ? 'Permission catalog incomplete, submission blocked'
            : '权限目录加载不完整，禁止提交'}
          description={catalogError || (isEn
            ? `Missing ${evaluation.missingCodes.length} expected permission entries. Refresh to reload the complete catalog.`
            : `缺少 ${evaluation.missingCodes.length} 项预期权限目录条目，请刷新后重试。`)}
          action={onRefreshCatalog ? (
            <Button size="small" onClick={onRefreshCatalog}>
              {isEn ? 'Refresh' : '刷新目录'}
            </Button>
          ) : null}
          style={{ marginBottom: 12 }}
        />
      )}

      {showUnknownBanner && (
        <Alert
          role="alert"
          type="warning"
          showIcon
          data-testid="catalog-unknown-banner"
          message={isEn
            ? 'Catalog out of sync, please refresh'
            : '目录未同步，请刷新'}
          description={isEn
            ? `Unrecognized permission codes detected (${evaluation.unknownCodes.join(', ')}). Submission is disabled until refreshed.`
            : `检测到未同步的权限编码（${evaluation.unknownCodes.join('、')}），请刷新页面后再提交。`}
          action={onRefreshCatalog ? (
            <Button size="small" onClick={onRefreshCatalog}>
              {isEn ? 'Refresh' : '刷新'}
            </Button>
          ) : null}
          style={{ marginBottom: 12 }}
        />
      )}

      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 12, marginBottom: 10, flexWrap: 'wrap' }}>
        <Text strong>
          {isEn ? 'Feature Permissions' : '功能权限'}
          {!catalogOnly ? ` (${selectedPermissions.length}/${evaluation.items.length})` : ` (${evaluation.items.length})`}
        </Text>
        <Input
          allowClear
          size="small"
          style={{ maxWidth: 320 }}
          value={permQuery}
          onChange={(event) => setPermQuery(event.target.value)}
          placeholder={isEn
            ? 'Search by name, scope, or permission code'
            : '按中英文名称、边界说明或权限编码搜索'}
          aria-label={isEn ? 'Search permissions' : '搜索权限'}
          data-testid="permission-search-input"
        />
      </div>

      {visibleGroups.length === 0 ? (
        <Empty
          image={Empty.PRESENTED_IMAGE_SIMPLE}
          description={isEn ? 'No matching permissions' : '暂无匹配权限'}
        />
      ) : (
        <div
          className="role-permission-groups"
          aria-label={catalogOnly
            ? (isEn ? 'Permission catalog' : '固定权限目录')
            : (isEn ? 'Role permission matrix' : '角色权限矩阵')}
          style={{ display: 'grid', gap: 12 }}
        >
          {visibleGroups.map((group) => {
            const groupLabel = getGroupLabel(group.key, locale, group);
            const selectedInGroup = group.items.filter((item) => selectedPermSet.has(item.code)).length;
            const toggleable = group.visibleItems.filter((item) => (
              !item.unknown
              && !isSensitivePermission(item)
              && !isExplicitOnlyPermission(item)
              && !isLockedForActor(item, actorPermissions, isSuperAdmin)
            ));
            const allToggleableChecked = toggleable.length > 0
              && toggleable.every((item) => selectedPermSet.has(item.code));
            const someToggleableChecked = toggleable.some((item) => selectedPermSet.has(item.code));
            const groupIndeterminate = someToggleableChecked && !allToggleableChecked;
            const groupActionLabel = isPermFiltered
              ? (isEn ? 'Select filtered' : '选择筛选结果')
              : (isEn ? 'Select all' : '本组全选');

            return (
              <section
                key={group.key}
                className="role-permission-group"
                data-testid={`permission-group-${group.key}`}
                style={{
                  border: '1px solid #f0f0f0',
                  borderRadius: 6,
                  padding: '10px 12px',
                  background: '#fafafa',
                }}
              >
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 8, gap: 8, flexWrap: 'wrap' }}>
                  <Space size={8}>
                    <Text strong className="role-permission-group-title">{groupLabel}</Text>
                    <Tag>
                      {catalogOnly
                        ? `${group.visibleItems.length}/${group.items.length}`
                        : `${selectedInGroup}/${group.items.length}`}
                    </Tag>
                  </Space>
                  {!catalogOnly && !disabled && (
                    <Checkbox
                      checked={allToggleableChecked}
                      indeterminate={groupIndeterminate}
                      disabled={toggleable.length === 0}
                      aria-label={`${groupActionLabel} ${groupLabel}`}
                      data-testid={`group-select-all-${group.key}`}
                      onChange={() => toggleGroupPermissions(group)}
                    >
                      {groupActionLabel}
                    </Checkbox>
                  )}
                </div>

                <div
                  className="role-permission-items"
                  style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(270px, 1fr))', gap: 8 }}
                >
                  {group.visibleItems.map((item) => {
                    const label = getPermissionLabel(item, locale);
                    const scopeHint = getPermissionDescription(item, locale);
                    const sensitive = isSensitivePermission(item);
                    const explicitOnly = isExplicitOnlyPermission(item);
                    const locked = !catalogOnly && isLockedForActor(item, actorPermissions, isSuperAdmin);
                    const itemDisabled = disabled || item.unknown || locked;
                    const checked = selectedPermSet.has(item.code);

                    if (catalogOnly) {
                      return (
                        <div
                          key={item.code}
                          className="role-permission-catalog-item"
                          data-testid={`permission-item-${item.code}`}
                          style={{
                            padding: '6px 8px',
                            background: '#fff',
                            border: '1px solid #f0f0f0',
                            borderRadius: 4,
                            display: 'grid',
                            gap: 2,
                          }}
                        >
                          <Space size={4} wrap>
                            <Text strong data-testid="permission-catalog-item">{label}</Text>
                            {sensitive && <Tag color="red">{isEn ? 'Sensitive' : '敏感权限'}</Tag>}
                            {explicitOnly && <Tag color="orange">{isEn ? 'Explicit' : '显式授权'}</Tag>}
                            {item.unknown && (
                              <Tag color="error">
                                {isEn ? 'Catalog out of sync, please refresh' : '目录未同步，请刷新'}
                              </Tag>
                            )}
                          </Space>
                          {scopeHint && <Text type="secondary" style={{ fontSize: 12 }}>{scopeHint}</Text>}
                          <Text type="secondary" code style={{ fontSize: 11 }}>{item.code}</Text>
                        </div>
                      );
                    }

                    return (
                      <div
                        key={item.code}
                        data-testid={`permission-item-${item.code}`}
                        style={{
                          padding: '6px 8px',
                          background: checked ? '#f0f5ff' : '#fff',
                          border: `1px solid ${checked ? '#adc6ff' : '#e8e8e8'}`,
                          borderRadius: 4,
                          display: 'grid',
                          gap: 2,
                        }}
                      >
                        <Checkbox
                          checked={checked}
                          disabled={itemDisabled}
                          aria-label={`${label} (${item.code})`}
                          onChange={(event) => toggleSinglePermission(item.code, event.target.checked)}
                        >
                          <span style={{ fontWeight: 500 }}>{label}</span>
                        </Checkbox>
                        <div style={{ paddingLeft: 24, display: 'grid', gap: 2 }}>
                          <Space size={4} wrap>
                            {sensitive && <Tag color="red">{isEn ? 'Sensitive' : '敏感权限'}</Tag>}
                            {explicitOnly && <Tag color="orange">{isEn ? 'Explicit' : '显式授权'}</Tag>}
                            {locked && <Tag>{isEn ? 'Locked' : '已锁定'}</Tag>}
                            {item.unknown && (
                              <Tag color="error">
                                {isEn ? 'Catalog out of sync, please refresh' : '目录未同步，请刷新'}
                              </Tag>
                            )}
                            <Text type="secondary" style={{ fontSize: 11 }} title={item.code}>
                              {item.code}
                            </Text>
                          </Space>
                          {scopeHint && (
                            <Text type="secondary" style={{ fontSize: 12 }}>
                              {scopeHint}
                            </Text>
                          )}
                        </div>
                      </div>
                    );
                  })}
                </div>
              </section>
            );
          })}
        </div>
      )}

      {showSystemSection && !catalogOnly && (
        <>
          <Divider style={{ margin: '14px 0' }} />
          <div data-testid="role-system-scope-section">
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8, marginBottom: 6, flexWrap: 'wrap' }}>
              <Space size={8}>
                <Text strong>{isEn ? 'Business System Scope' : '业务系统范围'}</Text>
                <Tag>{`${selectedSystems.length}/${normalizedSystems.length}`}</Tag>
              </Space>
              <Space size={8} wrap>
                <Input
                  allowClear
                  size="small"
                  style={{ width: 220 }}
                  value={systemQuery}
                  onChange={(event) => setSystemQuery(event.target.value)}
                  placeholder={isEn ? 'Filter systems' : '搜索业务系统'}
                  aria-label={isEn ? 'Filter business systems' : '筛选业务系统'}
                  data-testid="system-search-input"
                />
                {!disabled && (
                  <>
                    <Button size="small" onClick={selectCurrentSystemSnapshot} data-testid="select-system-snapshot-btn">
                      {isEn ? 'Select current snapshot' : '选择当前快照'}
                    </Button>
                    <Button size="small" onClick={clearSystems} data-testid="clear-systems-btn">
                      {isEn ? 'Clear' : '清空'}
                    </Button>
                  </>
                )}
              </Space>
            </div>
            <Text type="secondary" style={{ display: 'block', fontSize: 12, marginBottom: 8 }}>
              {isEn
                ? 'Only the explicitly selected systems in this snapshot are granted. Newly registered systems are never inherited automatically.'
                : '仅授权当前显式勾选的系统快照，后续新增系统不会自动继承。新建角色默认不包含任何业务系统。'}
            </Text>

            {visibleSystems.length === 0 ? (
              <Empty
                image={Empty.PRESENTED_IMAGE_SIMPLE}
                description={isEn ? 'No registered business systems' : '暂无已登记业务系统'}
              />
            ) : (
              <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(240px, 1fr))', gap: 8 }}>
                {visibleSystems.map((sys) => {
                  const checked = selectedSystemSet.has(sys.systemKey);
                  const sysDisabled = disabled || sys.status !== 'ACTIVE';
                  return (
                    <div
                      key={sys.systemKey}
                      data-testid={`system-item-${sys.systemKey}`}
                      style={{
                        padding: '6px 8px',
                        background: checked ? '#f0f5ff' : '#fff',
                        border: `1px solid ${checked ? '#adc6ff' : '#e8e8e8'}`,
                        borderRadius: 4,
                        display: 'grid',
                        gap: 2,
                      }}
                    >
                      <Checkbox
                        checked={checked}
                        disabled={sysDisabled}
                        aria-label={`${sys.displayName} (${sys.systemKey})`}
                        onChange={(event) => toggleSingleSystem(sys.systemKey, event.target.checked)}
                      >
                        <span style={{ fontWeight: 500 }}>{sys.displayName}</span>
                      </Checkbox>
                      <div style={{ paddingLeft: 24, display: 'flex', gap: 4, flexWrap: 'wrap', alignItems: 'center' }}>
                        <Text type="secondary" style={{ fontSize: 11 }}>{sys.systemKey}</Text>
                        {sys.includedInAll === false && (
                          <Tag color="gold">
                            {isEn ? 'Excluded from default rollup' : '不计入默认汇总'}
                          </Tag>
                        )}
                        {sys.status !== 'ACTIVE' && <Tag>{sys.status}</Tag>}
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </div>
        </>
      )}

      {defaultTemplateSlot ? (
        <>
          <Divider style={{ margin: '14px 0' }} />
          <div data-testid="role-default-template-slot">{defaultTemplateSlot}</div>
        </>
      ) : null}
    </div>
  );
}
