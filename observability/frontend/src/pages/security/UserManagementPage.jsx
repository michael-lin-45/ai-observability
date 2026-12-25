import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Card from 'antd/es/card';
import Descriptions from 'antd/es/descriptions';
import Divider from 'antd/es/divider';
import Drawer from 'antd/es/drawer';
import Empty from 'antd/es/empty';
import Input from 'antd/es/input';
import Modal from 'antd/es/modal';
import Space from 'antd/es/space';
import Spin from 'antd/es/spin';
import Table from 'antd/es/table';
import Tag from 'antd/es/tag';
import Tooltip from 'antd/es/tooltip';
import Typography from 'antd/es/typography';
import {
  EditOutlined,
  EyeOutlined,
  LockOutlined,
  PlusOutlined,
  ReloadOutlined,
  SafetyOutlined,
} from '@ant-design/icons';
import {
  createUser,
  fetchRoles,
  fetchSecuritySystems,
  fetchUserEffectiveAccess,
  fetchUsers,
  grantUserScopePair,
  resetUserPassword,
  revokeUserScopePair,
  unlockUser,
  updateUser,
  updateUserRoles,
} from '../../api/security';
import {
  deleteDashboardBinding,
  fetchDashboardBindings,
  listDashboardTemplates,
  upsertDashboardBinding,
} from '../../api/dashboardTemplates';
import { clampListPage } from '../../utils/listQuery';
import { useAuth } from '../../security/AuthContext';
import { useI18n } from '../../i18n/I18nProvider';
import { getPermissionLabel } from '../../security/permissionCatalog';
import {
  canRevokeSource,
  formatSourceInstanceBadge,
  formatSourceTag,
  getSourceDisplayLabel,
  getSourceMeta,
  isLegacyManagedSource,
} from '../../security/accessSourceCatalog';

const { Text } = Typography;

const DEFAULT_PAGE_SIZE = 20;
const EMPTY_PAGE = {
  content: [],
  page: 0,
  size: DEFAULT_PAGE_SIZE,
  totalElements: 0,
  totalPages: 0,
  sort: 'username:asc,id:asc',
};
const EMPTY_FILTERS = { username: '', enabled: 'all' };
const CONFLICT_MESSAGE = '数据已被其他管理员修改，请刷新后重试';
const CONFLICT_MESSAGE_EN = 'Data was modified by another administrator. Please refresh and retry.';
const STALE_USER_MESSAGE = '该用户已不在当前筛选结果中，请关闭对话框并清除筛选后重新加载';
const STALE_USER_MESSAGE_EN = 'This user is no longer in the current filtered result. Close this dialog, clear filters, and reload.';

function responseStatus(error) {
  return error?.response?.status || error?.status;
}

function errorMessage(error, isEn = false) {
  const status = responseStatus(error);
  if (status === 403) return isEn ? 'Permission denied for this operation' : '没有权限执行此操作';
  if (status === 409) return isEn ? CONFLICT_MESSAGE_EN : CONFLICT_MESSAGE;
  return error?.response?.data?.message || error?.message || (isEn ? 'Request failed. Please retry later.' : '请求失败，请稍后重试');
}

function normalizeUser(user) {
  if (!user || typeof user !== 'object') return null;
  return {
    id: user.id,
    username: user.username || '',
    displayName: user.displayName || user.username || '',
    enabled: user.enabled !== false,
    locked: user.locked === true,
    mustChangePassword: user.mustChangePassword === true,
    lastLoginAt: user.lastLoginAt || null,
    passwordChangedAt: user.passwordChangedAt || null,
    authVersion: user.authVersion,
    version: user.version,
    roles: Array.isArray(user.roles) ? user.roles.filter((role) => typeof role === 'string') : [],
  };
}

function normalizePage(payload, fallback = EMPTY_PAGE) {
  const content = Array.isArray(payload?.content)
    ? payload.content.map(normalizeUser).filter(Boolean)
    : [];
  return {
    ...fallback,
    ...(payload && typeof payload === 'object' ? payload : {}),
    content,
    page: Number.isFinite(payload?.page) ? payload.page : fallback.page,
    size: Number.isFinite(payload?.size) && payload.size > 0 ? payload.size : fallback.size,
    totalElements: Number.isFinite(payload?.totalElements) ? payload.totalElements : content.length,
    totalPages: Number.isFinite(payload?.totalPages) ? payload.totalPages : (content.length ? 1 : 0),
  };
}

function normalizeRolePage(payload) {
  if (Array.isArray(payload)) return payload;
  return Array.isArray(payload?.content) ? payload.content : [];
}

function displayNameOf(user, isEn = false) {
  return user.displayName || user.username || String(user.id || (isEn ? 'User' : '用户'));
}

function formatDate(value, locale = 'zh-CN') {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return '—';
  return date.toLocaleString(locale === 'en-US' ? 'en-US' : 'zh-CN', { hour12: false });
}

function isScopeConflictError(error) {
  const status = responseStatus(error) ?? error?.code;
  const body = error?.response?.data;
  const code = body?.code || error?.code;
  const msg = `${body?.message || ''} ${error?.message || ''}`;
  return status === 409
    || code === 'SCOPE_SOURCE_AMBIGUOUS'
    || msg.includes('SCOPE_SOURCE_AMBIGUOUS');
}

function getSourceInstanceKey(src, sameKindSources, idx) {
  const roleCode = typeof src?.sourceRoleCode === 'string' ? src.sourceRoleCode.trim() : '';
  const roleId = src?.sourceRoleId !== undefined && src?.sourceRoleId !== null && src?.sourceRoleId !== ''
    ? String(src.sourceRoleId).trim()
    : '';
  const rawSourceId = src?.sourceId !== undefined && src?.sourceId !== null && src?.sourceId !== ''
    ? String(src.sourceId).trim()
    : '';

  if (roleCode) {
    const duplicateRoleCodeCount = sameKindSources.filter(
      (item) => (typeof item?.sourceRoleCode === 'string' ? item.sourceRoleCode.trim() : '') === roleCode,
    ).length;
    if (duplicateRoleCodeCount === 1) return roleCode;
    return rawSourceId || `${roleCode}:${idx}`;
  }
  if (roleId) {
    const duplicateRoleIdCount = sameKindSources.filter(
      (item) => item?.sourceRoleId !== undefined && item?.sourceRoleId !== null && String(item.sourceRoleId).trim() === roleId,
    ).length;
    if (duplicateRoleIdCount === 1) return roleId;
    return rawSourceId || `${roleId}:${idx}`;
  }
  return rawSourceId || String(idx);
}

function roleLabel(role) {
  return role?.name ? `${role.name}（${role.code}）` : role?.code || '';
}

function UserField({ id, label, children, required = false, hint }) {
  return (
    <div style={{ display: 'grid', gap: 6, marginBottom: 14 }}>
      <label htmlFor={id} style={{ fontWeight: 500 }}>
        {label}{required ? <span aria-hidden="true" style={{ color: '#ff4d4f', marginLeft: 4 }}>*</span> : null}
      </label>
      {children}
      {hint ? <div style={{ color: '#8c8c8c', fontSize: 12 }}>{hint}</div> : null}
    </div>
  );
}

function RolesPicker({ roles, selected, onChange, disabled = false, isEn = false }) {
  if (!roles.length) {
    return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={isEn ? 'No assignable roles' : '暂无可分配角色'} />;
  }
  return (
    <div
      aria-label={isEn ? 'Role options' : '角色选项'}
      style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))', gap: 8 }}
    >
      {roles.map((role) => {
        const code = role.code;
        const checked = selected.includes(code);
        const inputId = `user-role-${code}`;
        return (
          <label
            key={code}
            htmlFor={inputId}
            style={{
              display: 'flex', alignItems: 'center', gap: 8, padding: '8px 10px',
              border: '1px solid #d9d9d9', borderRadius: 6, cursor: disabled ? 'not-allowed' : 'pointer',
              background: checked ? '#f0f5ff' : '#fff',
            }}
          >
            <input
              id={inputId}
              type="checkbox"
              checked={checked}
              disabled={disabled}
              onChange={(event) => {
                if (event.target.checked) onChange([...selected, code]);
                else onChange(selected.filter((item) => item !== code));
              }}
            />
            <span>{roleLabel(role)}</span>
          </label>
        );
      })}
    </div>
  );
}

function EffectiveAccessDrawer({
  user,
  canWrite,
  canAssignTemplate = false,
  userBinding = null,
  publishedTemplates = [],
  onBindingsChanged,
  locale,
  onClose,
}) {
  const isEn = locale === 'en-US';
  const isEnRef = useRef(isEn);
  isEnRef.current = isEn;
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [data, setData] = useState(null);
  const [systems, setSystems] = useState([]);
  const [grantPermission, setGrantPermission] = useState('');
  const [grantSystem, setGrantSystem] = useState('');
  const [grantApprovalRef, setGrantApprovalRef] = useState('');
  const [mutating, setMutating] = useState(false);
  const [mutationError, setMutationError] = useState('');
  const [mutationErrorType, setMutationErrorType] = useState('error');
  const [mutationNotice, setMutationNotice] = useState('');
  const [selectedTemplateId, setSelectedTemplateId] = useState('');
  const [templateBusy, setTemplateBusy] = useState(false);
  const [templateError, setTemplateError] = useState('');
  const [templateSuccess, setTemplateSuccess] = useState('');

  const loadEffectiveAccess = useCallback(async () => {
    if (!user?.id) return;
    setLoading(true);
    setError('');
    try {
      const systemsPromise = typeof fetchSecuritySystems === 'function'
        ? fetchSecuritySystems().catch(() => [])
        : Promise.resolve([]);
      const [effectiveResp, systemsResp] = await Promise.all([
        fetchUserEffectiveAccess(user.id),
        systemsPromise,
      ]);
      setData(effectiveResp || null);
      const sysList = Array.isArray(systemsResp)
        ? systemsResp
        : (Array.isArray(systemsResp?.systems) ? systemsResp.systems : []);
      setSystems(sysList);
      if (effectiveResp?.permissions?.length && !grantPermission) {
        setGrantPermission(effectiveResp.permissions[0]);
      }
    } catch (err) {
      setError(errorMessage(err, isEnRef.current));
    } finally {
      setLoading(false);
    }
  }, [user?.id]);

  useEffect(() => {
    if (user) {
      setMutationError('');
      setMutationErrorType('error');
      setMutationNotice('');
      setTemplateError('');
      setTemplateSuccess('');
      setSelectedTemplateId(userBinding?.templateId != null ? String(userBinding.templateId) : '');
      setGrantPermission('');
      setGrantSystem('');
      setGrantApprovalRef('');
      loadEffectiveAccess();
    } else {
      setData(null);
    }
  }, [user, loadEffectiveAccess, userBinding?.templateId]);

  const handleSaveUserTemplate = async () => {
    if (!user?.id || !canAssignTemplate || !selectedTemplateId) return;
    setTemplateBusy(true);
    setTemplateError('');
    setTemplateSuccess('');
    try {
      await upsertDashboardBinding('user', user.id, {
        templateId: Number.isNaN(Number(selectedTemplateId)) ? selectedTemplateId : Number(selectedTemplateId),
        ...(userBinding?.version != null ? { expectedRevision: userBinding.version } : {}),
      });
      setTemplateSuccess(isEn ? 'User template override saved.' : '用户覆盖模板已保存。');
      if (typeof onBindingsChanged === 'function') await onBindingsChanged();
    } catch (err) {
      setTemplateError(errorMessage(err, isEn));
    } finally {
      setTemplateBusy(false);
    }
  };

  const handleUnbindUserTemplate = async () => {
    if (!user?.id || !canAssignTemplate) return;
    setTemplateBusy(true);
    setTemplateError('');
    setTemplateSuccess('');
    try {
      await deleteDashboardBinding('user', user.id);
      setSelectedTemplateId('');
      setTemplateSuccess(isEn ? 'User template override removed.' : '已解除用户覆盖模板。');
      if (typeof onBindingsChanged === 'function') await onBindingsChanged();
    } catch (err) {
      setTemplateError(errorMessage(err, isEn));
    } finally {
      setTemplateBusy(false);
    }
  };

  const handleGrantPair = async (event) => {
    event.preventDefault();
    if (!user?.id || !grantPermission || !grantSystem.trim()) return;
    setMutating(true);
    setMutationError('');
    setMutationErrorType('error');
    setMutationNotice('');
    try {
      await grantUserScopePair(user.id, {
        permissionCode: grantPermission,
        systemKey: grantSystem.trim(),
        ...(grantApprovalRef.trim() ? { approvalRef: grantApprovalRef.trim() } : {}),
      });
      setGrantApprovalRef('');
      await loadEffectiveAccess();
    } catch (err) {
      setMutationErrorType('error');
      setMutationError(errorMessage(err, isEn));
    } finally {
      setMutating(false);
    }
  };

  const handleRevokeSource = async (permissionCode, systemKey, src, allSourcesOnRow) => {
    if (!user?.id) return;
    const sourceKind = typeof src === 'string' ? src : src?.sourceKind;
    if (!sourceKind) return;
    setMutating(true);
    setMutationError('');
    setMutationErrorType('error');
    setMutationNotice('');
    const sameKindCount = Array.isArray(allSourcesOnRow)
      ? allSourcesOnRow.filter((item) => item?.sourceKind === sourceKind).length
      : 0;
    const payload = { permissionCode, systemKey, sourceKind };
    const hasStringSourceId = typeof src?.sourceId === 'string' && src.sourceId.trim().length > 0;
    const hasAnySourceId = src
      && typeof src === 'object'
      && src.sourceId !== undefined
      && src.sourceId !== null
      && src.sourceId !== '';
    if (hasAnySourceId && (sameKindCount > 1 || hasStringSourceId)) {
      payload.sourceId = hasStringSourceId ? src.sourceId.trim() : src.sourceId;
    }
    try {
      await revokeUserScopePair(user.id, payload);
      const sourceLabel = getSourceMeta(sourceKind, locale).label;
      const instanceNote = sameKindCount > 1
        ? formatSourceInstanceBadge(src, sameKindCount, locale)
        : '';
      const suffix = instanceNote ? ` [${instanceNote}]` : '';
      setMutationNotice(isEn
        ? `Revoked ${sourceLabel} (${sourceKind})${suffix} for ${permissionCode} × ${systemKey}.`
        : `已撤销 ${permissionCode} × ${systemKey} 的${sourceLabel}（${sourceKind}）${suffix}。`);
      await loadEffectiveAccess();
    } catch (err) {
      if (isScopeConflictError(err)) {
        setMutationErrorType('warning');
        setMutationError(isEn
          ? 'Multiple active sources or state changed; refreshed latest sources, please retry revoking a specific source.'
          : '该权限存在多个生效来源或状态已变更，已自动刷新最新来源，请按具体来源重试撤销。');
        await loadEffectiveAccess();
      } else {
        setMutationErrorType('error');
        setMutationError(errorMessage(err, isEn));
      }
    } finally {
      setMutating(false);
    }
  };

  const systemsByPermissionEntries = useMemo(() => {
    const map = data?.systemsByPermission;
    if (!map || typeof map !== 'object') return [];
    return Object.entries(map).map(([permissionCode, sysList]) => ({
      permissionCode,
      systems: Array.isArray(sysList) ? sysList : [],
    }));
  }, [data]);

  const effectivePairs = useMemo(
    () => (Array.isArray(data?.effectivePairs) ? data.effectivePairs : []),
    [data],
  );

  const hasLegacyDirect = useMemo(() => {
    if (Array.isArray(data?.legacyDirectSystems) && data.legacyDirectSystems.length > 0) return true;
    return effectivePairs.some((pair) => (
      Array.isArray(pair.sources) && pair.sources.some((src) => isLegacyManagedSource(src))
    ));
  }, [data, effectivePairs]);

  const heldPermissions = Array.isArray(data?.permissions) ? data.permissions : [];

  return (
    <Drawer
      open={Boolean(user)}
      onClose={onClose}
      width={720}
      title={user
        ? (isEn
          ? `Effective Access · ${displayNameOf(user, isEn)}`
          : `实际生效权限 · ${displayNameOf(user, isEn)}`)
        : ''}
      destroyOnClose
    >
      <div data-testid="effective-access-drawer" style={{ display: 'grid', gap: 16 }}>
        {error && (
          <Alert
            role="alert"
            type="error"
            showIcon
            message={error}
            action={<Button size="small" onClick={loadEffectiveAccess}>{isEn ? 'Retry' : '重试'}</Button>}
          />
        )}

        {mutationError && (
          <Alert
            role="alert"
            type={mutationErrorType}
            showIcon
            data-testid={mutationErrorType === 'warning' ? 'scope-conflict-alert' : 'scope-mutation-error'}
            message={mutationError}
            closable
            onClose={() => {
              setMutationError('');
              setMutationErrorType('error');
            }}
          />
        )}

        {mutationNotice && (
          <Alert
            type="success"
            showIcon
            data-testid="scope-mutation-notice"
            message={mutationNotice}
            closable
            onClose={() => setMutationNotice('')}
          />
        )}

        <Spin spinning={loading}>
          {data && (
            <div style={{ display: 'grid', gap: 16 }}>
              <Descriptions bordered size="small" column={2}>
                <Descriptions.Item label={isEn ? 'Username' : '用户名'}>
                  <Text strong>{data.username}</Text>
                </Descriptions.Item>
                <Descriptions.Item label={isEn ? 'Status' : '状态'}>
                  <Space size={4}>
                    {data.enabled !== false
                      ? <Tag color="success">{isEn ? 'Enabled' : '已启用'}</Tag>
                      : <Tag>{isEn ? 'Disabled' : '已停用'}</Tag>}
                    {data.isSuperAdmin && <Tag color="gold">SUPER_ADMIN</Tag>}
                  </Space>
                </Descriptions.Item>
                <Descriptions.Item label={isEn ? 'Access revision' : '授权修订号'}>
                  {data.accessRevision ?? '—'}
                </Descriptions.Item>
                <Descriptions.Item label={isEn ? 'Rollup revision' : '汇总修订号'}>
                  {data.rollupRevision ?? '—'}
                </Descriptions.Item>
                <Descriptions.Item label={isEn ? 'Assigned roles' : '已分配角色'} span={2}>
                  {Array.isArray(data.roles) && data.roles.length > 0 ? (
                    <Space size={[4, 4]} wrap>
                      {data.roles.map((r) => (
                        <Tag key={typeof r === 'string' ? r : r.code}>
                          {typeof r === 'string' ? r : r.code}
                        </Tag>
                      ))}
                    </Space>
                  ) : <Text type="secondary">{isEn ? 'None' : '无'}</Text>}
                </Descriptions.Item>
              </Descriptions>

              {hasLegacyDirect && (
                <Alert
                  type="warning"
                  showIcon
                  data-testid="legacy-direct-grants-indicator"
                  message={isEn
                    ? 'Legacy direct system grants detected'
                    : '存在历史兼容直授来源'}
                  description={isEn
                    ? `Legacy systems: ${(data.legacyDirectSystems || []).join(', ') || 'see legacy source tags below'}. Consider migrating to role-based grants.`
                    : `历史直授系统：${(data.legacyDirectSystems || []).join('、') || '见下方历史兼容来源标签'}。建议按角色收敛授权。`}
                />
              )}

              <div>
                <Text strong style={{ display: 'block', marginBottom: 4 }}>
                  {isEn ? 'Per-operation Effective Systems' : '按操作生效的业务系统矩阵'}
                </Text>
                <Text type="secondary" style={{ display: 'block', fontSize: 12, marginBottom: 8 }}>
                  {isEn
                    ? 'Effective access is the union of paired (operation, system) grants per role or direct grant, not a Cartesian product.'
                    : '实际生效权限按单个角色或直授的「操作 × 系统」配对取并集，而非权限与系统的笛卡尔积。'}
                </Text>
                {systemsByPermissionEntries.length === 0 ? (
                  <Empty
                    image={Empty.PRESENTED_IMAGE_SIMPLE}
                    description={isEn ? 'No operation-system grants' : '暂无操作级业务系统授权'}
                  />
                ) : (
                  <Table
                    rowKey="permissionCode"
                    size="small"
                    pagination={false}
                    dataSource={systemsByPermissionEntries}
                    columns={[
                      {
                        title: isEn ? 'Operation' : '操作权限',
                        dataIndex: 'permissionCode',
                        key: 'permissionCode',
                        render: (code) => (
                          <div>
                            <div style={{ fontWeight: 500 }}>{getPermissionLabel(code, locale)}</div>
                            <Text type="secondary" style={{ fontSize: 11 }}>{code}</Text>
                          </div>
                        ),
                      },
                      {
                        title: isEn ? 'Effective systems' : '生效业务系统',
                        dataIndex: 'systems',
                        key: 'systems',
                        render: (sysList) => sysList.length === 0
                          ? <Text type="secondary">{isEn ? 'None' : '无'}</Text>
                          : (
                            <Space size={[4, 4]} wrap>
                              {sysList.map((key) => <Tag color="geekblue" key={key}>{key}</Tag>)}
                            </Space>
                          ),
                      },
                    ]}
                  />
                )}
              </div>

              <div>
                <Text strong style={{ display: 'block', marginBottom: 8 }}>
                  {isEn ? 'Effective (Permission, System) Pairs & Provenance' : '生效授权对与来源追溯'}
                </Text>
                {effectivePairs.length === 0 ? (
                  <Empty
                    image={Empty.PRESENTED_IMAGE_SIMPLE}
                    description={isEn ? 'No effective (permission, system) pairs' : '暂无生效授权对'}
                  />
                ) : (
                  <Table
                    rowKey={(row) => `${row.permissionCode}::${row.systemKey}`}
                    size="small"
                    pagination={false}
                    dataSource={effectivePairs}
                    columns={[
                      {
                        title: isEn ? 'Permission' : '功能权限',
                        dataIndex: 'permissionCode',
                        key: 'permissionCode',
                        render: (code) => (
                          <div>
                            <div>{getPermissionLabel(code, locale)}</div>
                            <Text type="secondary" style={{ fontSize: 11 }}>{code}</Text>
                          </div>
                        ),
                      },
                      {
                        title: isEn ? 'System' : '业务系统',
                        dataIndex: 'systemKey',
                        key: 'systemKey',
                        render: (key) => <Tag color="geekblue">{key}</Tag>,
                      },
                      {
                        title: isEn ? 'Sources' : '授权来源',
                        dataIndex: 'sources',
                        key: 'sources',
                        render: (sources, row) => {
                          const list = Array.isArray(sources) ? sources : [];
                          const sourcesByKind = new Map();
                          for (const item of list) {
                            const kindKey = typeof item?.sourceKind === 'string' && item.sourceKind.trim()
                              ? item.sourceKind.trim()
                              : 'UNKNOWN';
                            if (!sourcesByKind.has(kindKey)) sourcesByKind.set(kindKey, []);
                            sourcesByKind.get(kindKey).push(item);
                          }
                          return (
                            <Space size={[6, 4]} wrap>
                              {list.map((src, idx) => {
                                const kindKey = typeof src?.sourceKind === 'string' && src.sourceKind.trim()
                                  ? src.sourceKind.trim()
                                  : 'UNKNOWN';
                                const sameKindSources = sourcesByKind.get(kindKey) || [];
                                const sameKindCount = sameKindSources.length;
                                const meta = getSourceMeta(src?.sourceKind, locale);
                                const tagText = formatSourceTag(src, locale);
                                const displayLabel = getSourceDisplayLabel(src, locale);
                                const instanceBadge = formatSourceInstanceBadge(src, sameKindCount, locale);
                                const revocable = canRevokeSource(src, canWrite);
                                const hasOnlyNumericMockId = typeof src?.sourceId === 'number'
                                  && !src?.sourceRoleCode
                                  && src?.sourceRoleId == null;
                                const needsUniqueAriaSuffix = sameKindCount > 1 && !hasOnlyNumericMockId;
                                const ariaSuffix = needsUniqueAriaSuffix
                                  ? ` ${getSourceInstanceKey(src, sameKindSources, idx)}`
                                  : '';
                                const revokeBaseTitle = isEn
                                  ? `Revoke ${displayLabel} (${src?.sourceKind})`
                                  : `撤销${displayLabel}（${src?.sourceKind}）`;
                                const revokeTitle = instanceBadge
                                  ? `${revokeBaseTitle} · ${instanceBadge}`
                                  : revokeBaseTitle;
                                const badgeTooltip = src?.sourceId != null && src.sourceId !== ''
                                  ? `${displayLabel} · ${src.sourceId}`
                                  : displayLabel;
                                return (
                                  <Space
                                    key={`${src?.sourceKind || 'UNKNOWN'}-${src?.sourceRoleCode || src?.roleCode || src?.sourceId || idx}-${idx}`}
                                    size={4}
                                    align="center"
                                    data-testid={`source-item-${row.permissionCode}-${row.systemKey}-${kindKey}-${idx}`}
                                  >
                                    <Tooltip title={badgeTooltip}>
                                      <Tag color={meta.color} title={badgeTooltip} data-source-kind={src?.sourceKind || 'UNKNOWN'}>
                                        {tagText}
                                      </Tag>
                                    </Tooltip>
                                    {instanceBadge && (
                                      <Tag
                                        color="default"
                                        data-testid="source-instance-badge"
                                        title={src?.sourceId != null ? String(src.sourceId) : instanceBadge}
                                        style={{ marginInlineEnd: 0, fontSize: 11 }}
                                      >
                                        {instanceBadge}
                                      </Tag>
                                    )}
                                    <Text type="secondary" style={{ fontSize: 11 }}>{displayLabel}</Text>
                                    {revocable && (
                                      <Button
                                        type="link"
                                        size="small"
                                        danger
                                        loading={mutating}
                                        title={revokeTitle}
                                        aria-label={isEn
                                          ? `Revoke ${row.permissionCode} ${row.systemKey} ${src.sourceKind}${ariaSuffix}`
                                          : `撤销 ${row.permissionCode} ${row.systemKey} ${src.sourceKind}${ariaSuffix}`}
                                        onClick={() => handleRevokeSource(row.permissionCode, row.systemKey, src, list)}
                                      >
                                        {isEn ? 'Revoke' : '撤销'}
                                      </Button>
                                    )}
                                  </Space>
                                );
                              })}
                            </Space>
                          );
                        },
                      },
                    ]}
                  />
                )}
              </div>

              {canWrite && (
                <>
                  <Divider style={{ margin: '8px 0' }} />
                  <form
                    onSubmit={handleGrantPair}
                    aria-label={isEn ? 'Supplemental scope grant' : '用户补授权'}
                    data-testid="supplemental-grant-form"
                    style={{ display: 'grid', gap: 10 }}
                  >
                    <Text strong>{isEn ? 'Grant Supplemental (Permission, System) Pair' : '新增用户补授权（操作 × 系统）'}</Text>
                    <Text type="secondary" style={{ fontSize: 12 }}>
                      {isEn
                        ? 'Only permissions already held by this user can be supplemented with a business system.'
                        : '仅可为用户已持有的功能权限补充业务系统范围，补授权不会超出角色功能权限。'}
                    </Text>
                    <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 10 }}>
                      <div style={{ display: 'grid', gap: 4 }}>
                        <label htmlFor="grant-pair-permission">{isEn ? 'Held permission' : '已有功能权限'}</label>
                        <select
                          id="grant-pair-permission"
                          aria-label={isEn ? 'Held permission' : '已有功能权限'}
                          value={grantPermission}
                          onChange={(event) => setGrantPermission(event.target.value)}
                          disabled={heldPermissions.length === 0 || mutating}
                          style={{ height: 32, border: '1px solid #d9d9d9', borderRadius: 6, padding: '0 8px' }}
                        >
                          <option value="">{isEn ? 'Select permission' : '请选择权限'}</option>
                          {heldPermissions.map((code) => (
                            <option key={code} value={code}>
                              {getPermissionLabel(code, locale)} ({code})
                            </option>
                          ))}
                        </select>
                      </div>
                      <div style={{ display: 'grid', gap: 4 }}>
                        <label htmlFor="grant-pair-system">{isEn ? 'Business system' : '业务系统'}</label>
                        {systems.length > 0 ? (
                          <select
                            id="grant-pair-system"
                            aria-label={isEn ? 'Business system' : '业务系统'}
                            value={grantSystem}
                            onChange={(event) => setGrantSystem(event.target.value)}
                            disabled={mutating}
                            style={{ height: 32, border: '1px solid #d9d9d9', borderRadius: 6, padding: '0 8px' }}
                          >
                            <option value="">{isEn ? 'Select system' : '请选择业务系统'}</option>
                            {systems.map((sys) => (
                              <option key={sys.systemKey} value={sys.systemKey}>
                                {sys.displayName || sys.systemKey} ({sys.systemKey})
                              </option>
                            ))}
                          </select>
                        ) : (
                          <Input
                            id="grant-pair-system"
                            aria-label={isEn ? 'Business system' : '业务系统'}
                            value={grantSystem}
                            onChange={(event) => setGrantSystem(event.target.value)}
                            placeholder={isEn ? 'Enter systemKey' : '输入业务系统键'}
                            disabled={mutating}
                          />
                        )}
                      </div>
                    </div>
                    <div style={{ display: 'grid', gap: 4 }}>
                      <label htmlFor="grant-pair-approval">{isEn ? 'Approval reference (optional)' : '审批单号（可选）'}</label>
                      <Input
                        id="grant-pair-approval"
                        aria-label={isEn ? 'Approval reference' : '审批单号'}
                        value={grantApprovalRef}
                        onChange={(event) => setGrantApprovalRef(event.target.value)}
                        placeholder={isEn ? 'e.g. CHG-2026-001' : '例如：CHG-2026-001'}
                        disabled={mutating}
                      />
                    </div>
                    <div>
                      <Button
                        type="primary"
                        htmlType="submit"
                        loading={mutating}
                        disabled={!grantPermission || !grantSystem.trim()}
                        aria-label={isEn ? 'Add supplemental grant' : '添加补授权'}
                      >
                        {isEn ? 'Add supplemental grant' : '添加补授权'}
                      </Button>
                    </div>
                  </form>
                </>
              )}
              <Divider style={{ margin: '8px 0' }} />
              <div data-testid="user-template-override-section" style={{ display: 'grid', gap: 8 }}>
                <Text strong>{isEn ? 'User Dashboard Template Override' : '用户驾驶舱覆盖模板'}</Text>
                <Text type="secondary" style={{ fontSize: 12 }}>
                  {isEn
                    ? 'Overrides role default templates for this user. Binding never grants extra business systems.'
                    : '优先级高于角色默认模板；绑定模板不会向用户授予任何额外业务系统权限。'}
                </Text>
                {templateError && (
                  <Alert role="alert" type="error" showIcon message={templateError} />
                )}
                {templateSuccess && (
                  <Alert type="success" showIcon message={templateSuccess} />
                )}
                {canAssignTemplate ? (
                  <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, alignItems: 'center' }}>
                    <select
                      id="user-template-select"
                      data-testid="user-template-select"
                      aria-label={isEn ? 'User override template' : '用户覆盖模板'}
                      value={selectedTemplateId}
                      disabled={templateBusy}
                      onChange={(e) => setSelectedTemplateId(e.target.value)}
                      style={{ height: 32, minWidth: 220, border: '1px solid #d9d9d9', borderRadius: 6, padding: '0 8px' }}
                    >
                      <option value="">{isEn ? 'Select published template' : '请选择已发布模板'}</option>
                      {publishedTemplates.map((tpl) => (
                        <option key={tpl.id} value={String(tpl.id)}>
                          {isEn ? (tpl.nameEn || tpl.nameZh || tpl.code) : (tpl.nameZh || tpl.nameEn || tpl.code)} ({tpl.code})
                        </option>
                      ))}
                    </select>
                    <Button
                      type="primary"
                      size="small"
                      loading={templateBusy}
                      disabled={!selectedTemplateId}
                      data-testid="user-template-save-btn"
                      onClick={handleSaveUserTemplate}
                    >
                      {isEn ? 'Save override' : '保存覆盖模板'}
                    </Button>
                    {userBinding && (
                      <Button
                        size="small"
                        danger
                        loading={templateBusy}
                        data-testid="user-template-unbind-btn"
                        onClick={handleUnbindUserTemplate}
                      >
                        {isEn ? 'Unbind' : '解除绑定'}
                      </Button>
                    )}
                  </div>
                ) : (
                  <div data-testid="user-template-override-readonly">
                    {userBinding ? (
                      <Tag color="purple">{userBinding.templateCode || userBinding.templateId}</Tag>
                    ) : (
                      <Text type="secondary">{isEn ? 'No user override (uses role default or system default)' : '未设置覆盖模板（沿用角色或系统默认）'}</Text>
                    )}
                  </div>
                )}
              </div>
            </div>
          )}
        </Spin>
      </div>
    </Drawer>
  );
}

export default function UserManagementPage() {
  const auth = useAuth();
  const { locale } = useI18n();
  const isEn = locale === 'en-US';
  const canWrite = auth?.hasPermission?.('OBS_USER_WRITE') === true;
  const canWriteScopePairs = auth?.hasPermission?.('OBS_ROLE_WRITE') === true;
  const canAssignTemplate = auth?.hasPermission?.('OBS_DASHBOARD_TEMPLATE_ASSIGN') === true;

  const [draftFilters, setDraftFilters] = useState(EMPTY_FILTERS);
  const [filters, setFilters] = useState(EMPTY_FILTERS);
  const [page, setPage] = useState(0);
  const [pageSize, setPageSize] = useState(DEFAULT_PAGE_SIZE);
  const [userPage, setUserPage] = useState(EMPTY_PAGE);
  const [roles, setRoles] = useState([]);
  const [userBindings, setUserBindings] = useState([]);
  const [publishedTemplates, setPublishedTemplates] = useState([]);
  const [loadingUsers, setLoadingUsers] = useState(true);
  const [loadingRoles, setLoadingRoles] = useState(false);
  const [listError, setListError] = useState('');
  const [roleError, setRoleError] = useState('');
  const [actionError, setActionError] = useState('');
  const [modalError, setModalError] = useState('');
  const [modal, setModal] = useState(null);
  const [form, setForm] = useState({});
  const [saving, setSaving] = useState(false);
  const [effectiveAccessUser, setEffectiveAccessUser] = useState(null);
  const requestRef = useRef(0);
  const mountedRef = useRef(false);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      requestRef.current += 1;
    };
  }, []);

  const requestedPage = clampListPage(page, userPage.totalElements, pageSize);

  const query = useMemo(() => {
    const next = { page: requestedPage, size: pageSize };
    if (filters.username.trim()) next.username = filters.username.trim();
    if (filters.enabled !== 'all') next.enabled = filters.enabled === 'enabled';
    return next;
  }, [filters, requestedPage, pageSize]);

  const loadUsers = useCallback(async () => {
    const requestId = ++requestRef.current;
    setLoadingUsers(true);
    setListError('');
    try {
      const payload = await fetchUsers(query);
      if (!mountedRef.current || requestId !== requestRef.current) return;
      const nextPage = normalizePage(payload, { ...EMPTY_PAGE, size: pageSize, page: requestedPage });
      setUserPage(nextPage);
      setModal((current) => {
        if (!current?.user) return current;
        const refreshedUser = nextPage.content.find((item) => item.id === current.user.id);
        if (!refreshedUser) return { ...current, stale: true };
        return {
          ...current,
          stale: false,
          user: refreshedUser,
          ...(current.type === 'roles' ? { initialRoles: [...refreshedUser.roles] } : {}),
        };
      });
    } catch (error) {
      if (!mountedRef.current || requestId !== requestRef.current) return;
      setListError(errorMessage(error, isEn));
    } finally {
      if (mountedRef.current && requestId === requestRef.current) setLoadingUsers(false);
    }
  }, [requestedPage, pageSize, query, isEn]);

  useEffect(() => {
    loadUsers();
  }, [loadUsers]);

  const loadRoles = useCallback(async () => {
    if (!canWrite) return;
    setLoadingRoles(true);
    setRoleError('');
    try {
      const payload = await fetchRoles({ page: 0, size: 200 });
      if (!mountedRef.current) return;
      setRoles(normalizeRolePage(payload).filter((role) => role?.code));
    } catch (error) {
      if (!mountedRef.current) return;
      setRoleError(errorMessage(error, isEn));
    } finally {
      if (mountedRef.current) setLoadingRoles(false);
    }
  }, [canWrite, isEn]);

  useEffect(() => {
    loadRoles();
  }, [loadRoles]);

  const loadTemplateBindings = useCallback(async () => {
    try {
      const [bindingsResp, templatesResp] = await Promise.all([
        fetchDashboardBindings().catch(() => null),
        listDashboardTemplates().catch(() => []),
      ]);
      if (!mountedRef.current) return;
      if (bindingsResp && Array.isArray(bindingsResp.userBindings)) {
        setUserBindings(bindingsResp.userBindings);
      }
      const list = Array.isArray(templatesResp)
        ? templatesResp
        : (Array.isArray(templatesResp?.items) ? templatesResp.items : []);
      setPublishedTemplates(list.filter((tpl) => (
        ['PUBLISHED', 'ACTIVE'].includes(String(tpl?.status || '').toUpperCase())
      )));
    } catch {
      // Optional P4 binding metadata; degrade cleanly if unavailable
    }
  }, []);

  useEffect(() => {
    loadTemplateBindings();
  }, [loadTemplateBindings]);

  const userBindingByUserId = useMemo(
    () => new Map(userBindings.map((b) => [b.userId, b])),
    [userBindings],
  );

  const updateForm = (name, value) => setForm((current) => ({ ...current, [name]: value }));

  const clearModalState = () => {
    setModal(null);
    setForm({});
    setModalError('');
  };

  const openCreate = () => {
    setActionError('');
    setModalError('');
    setForm({ username: '', displayName: '', password: '', roles: [] });
    setModal({ type: 'create' });
  };

  const openEdit = (user) => {
    setActionError('');
    setModalError('');
    setForm({ displayName: user.displayName || '', version: user.version });
    setModal({ type: 'edit', user });
  };

  const openRoles = (user) => {
    setActionError('');
    setModalError('');
    const currentRoles = Array.isArray(user.roles) ? [...user.roles] : [];
    setForm({ roles: currentRoles });
    setModal({ type: 'roles', user, initialRoles: currentRoles });
  };

  const openReset = (user) => {
    setActionError('');
    setModalError('');
    setForm({ temporaryPassword: '' });
    setModal({ type: 'reset', user });
  };

  const showMutationError = (error, inModal = false) => {
    const message = errorMessage(error, isEn);
    if (inModal) setModalError(message);
    else setActionError(message);
  };

  const refreshAfterConflict = async () => {
    setActionError('');
    await loadUsers();
  };

  const handleToggle = async (user) => {
    setActionError('');
    try {
      const result = await updateUser(user.id, {
        displayName: user.displayName,
        enabled: !user.enabled,
        version: user.version,
      });
      if (result?.id != null) {
        setUserPage((current) => ({
          ...current,
          content: current.content.map((item) => item.id === user.id ? normalizeUser(result) : item),
        }));
      }
      await loadUsers();
    } catch (error) {
      showMutationError(error);
    }
  };

  const handleUnlock = async (user) => {
    setActionError('');
    try {
      const result = await unlockUser(user.id, { version: user.version });
      if (result?.id != null) {
        setUserPage((current) => ({
          ...current,
          content: current.content.map((item) => item.id === user.id ? normalizeUser(result) : item),
        }));
      }
      await loadUsers();
    } catch (error) {
      showMutationError(error);
    }
  };

  const validateForm = () => {
    if (modal?.type === 'create') {
      if (!form.username?.trim()) return isEn ? 'Enter a username' : '请输入用户名';
      if (!form.displayName?.trim()) return isEn ? 'Enter a display name' : '请输入展示名';
      if (!form.password) return isEn ? 'Enter an initial password' : '请输入初始密码';
      if (!form.roles?.length) return isEn ? 'Select at least one role' : '请至少选择一个角色';
    }
    if (modal?.type === 'edit' && !form.displayName?.trim()) return isEn ? 'Enter a display name' : '请输入展示名';
    if (modal?.type === 'reset' && !form.temporaryPassword) return isEn ? 'Enter a temporary password' : '请输入临时密码';
    if (modal?.type === 'roles' && !form.roles?.length) return isEn ? 'Select at least one role' : '请至少选择一个角色';
    return '';
  };

  const handleSubmit = async (event) => {
    event?.preventDefault?.();
    setModalError('');
    if (modal?.stale) return;
    const validationError = validateForm();
    if (validationError) {
      setModalError(validationError);
      return;
    }
    setSaving(true);
    try {
      if (modal.type === 'create') {
        const rawPassword = form.password;
        await createUser({
          username: form.username.trim(),
          displayName: form.displayName.trim(),
          password: rawPassword,
          roles: [...form.roles],
        });
        setForm({});
      } else if (modal.type === 'edit') {
        const result = await updateUser(modal.user.id, {
          displayName: form.displayName.trim(),
          version: modal.user.version,
        });
        if (result?.id != null) {
          setUserPage((current) => ({
            ...current,
            content: current.content.map((item) => item.id === modal.user.id ? normalizeUser(result) : item),
          }));
        }
        clearModalState();
      } else if (modal.type === 'roles') {
        const selectedRoles = [...(form.roles || [])];
        const result = await updateUserRoles(modal.user.id, {
          roleCodes: selectedRoles,
          version: modal.user.version,
        });
        if (result?.id != null) {
          setUserPage((current) => ({
            ...current,
            content: current.content.map((item) => item.id === modal.user.id ? normalizeUser(result) : item),
          }));
        }
        clearModalState();
      } else if (modal.type === 'reset') {
        const rawPassword = form.temporaryPassword;
        await resetUserPassword(modal.user.id, {
          temporaryPassword: rawPassword,
          version: modal.user.version,
        });
        setForm({});
      }
      await loadUsers();
    } catch (error) {
      showMutationError(error, true);
    } finally {
      setSaving(false);
    }
  };

  const columns = useMemo(() => [
    {
      title: isEn ? 'Username' : '用户名', dataIndex: 'username', key: 'username', width: 150,
      render: (value) => <span style={{ fontWeight: 500 }}>{value || '—'}</span>,
    },
    { title: isEn ? 'Display name' : '展示名', dataIndex: 'displayName', key: 'displayName', width: 150 },
    {
      title: isEn ? 'Status' : '状态', key: 'status', width: 100,
      render: (_, user) => user.enabled
        ? <Tag color="success">{isEn ? 'Enabled' : '已启用'}</Tag>
        : <Tag color="default">{isEn ? 'Disabled' : '已停用'}</Tag>,
    },
    {
      title: isEn ? 'Roles' : '角色', key: 'roles', width: 200,
      render: (_, user) => user.roles?.length
        ? <Space size={[4, 4]} wrap>{user.roles.map((role) => <Tag key={role}>{role}</Tag>)}</Space>
        : <span>—</span>,
    },
    {
      title: isEn ? 'Template override' : '驾驶舱覆盖模板', key: 'templateOverride', width: 150,
      render: (_, user) => {
        const binding = userBindingByUserId.get(user.id);
        return binding
          ? <Tag color="purple" data-testid={`user-template-badge-${user.id}`}>{binding.templateCode || binding.templateId}</Tag>
          : <Text type="secondary">—</Text>;
      },
    },
    {
      title: isEn ? 'Lock status' : '锁定状态', key: 'locked', width: 110,
      render: (_, user) => user.locked
        ? <Tag color="error">{isEn ? 'Locked' : '已锁定'}</Tag>
        : <Tag>{isEn ? 'Normal' : '正常'}</Tag>,
    },
    {
      title: isEn ? 'Last login' : '最后登录', dataIndex: 'lastLoginAt', key: 'lastLoginAt', width: 180,
      render: (value) => formatDate(value, locale),
    },
    {
      title: isEn ? 'Actions' : '操作', key: 'actions', width: canWrite ? 460 : 140,
      render: (_, user) => {
        const label = displayNameOf(user, isEn);
        return (
          <Space size={4} wrap>
            <Button
              type="link"
              size="small"
              icon={<EyeOutlined />}
              aria-label={isEn ? `Effective access ${label}` : `实际生效权限 ${label}`}
              onClick={() => setEffectiveAccessUser(user)}
            >
              {isEn ? 'Effective access' : '实际生效权限'}
            </Button>
            {canWrite && (
              <>
                <Button type="link" size="small" icon={<EditOutlined />} aria-label={isEn ? `Edit ${label}` : `编辑 ${label}`} onClick={() => openEdit(user)}>
                  {isEn ? 'Edit' : '编辑'}
                </Button>
                <Button type="link" size="small" aria-label={isEn ? `${user.enabled ? 'Disable' : 'Enable'} ${label}` : `${user.enabled ? '停用' : '启用'} ${label}`} onClick={() => handleToggle(user)}>
                  {user.enabled ? (isEn ? 'Disable' : '停用') : (isEn ? 'Enable' : '启用')}
                </Button>
                <Button type="link" size="small" icon={<SafetyOutlined />} aria-label={isEn ? `Assign roles ${label}` : `分配角色 ${label}`} onClick={() => openRoles(user)}>
                  {isEn ? 'Assign roles' : '分配角色'}
                </Button>
                <Button type="link" size="small" icon={<LockOutlined />} aria-label={isEn ? `Unlock ${label}` : `解锁 ${label}`} onClick={() => handleUnlock(user)}>
                  {isEn ? 'Unlock' : '解锁'}
                </Button>
                <Button type="link" size="small" aria-label={isEn ? `Reset ${label}` : `重置 ${label}`} onClick={() => openReset(user)}>
                  {isEn ? 'Reset password' : '重置密码'}
                </Button>
              </>
            )}
          </Space>
        );
      },
    },
  ], [canWrite, loadUsers, roles, isEn, locale, userBindingByUserId]);

  const conflictActive = actionError === CONFLICT_MESSAGE || actionError === CONFLICT_MESSAGE_EN;
  const modalConflictActive = modalError === CONFLICT_MESSAGE || modalError === CONFLICT_MESSAGE_EN;

  const modalTitle = modal?.type === 'create'
    ? (isEn ? 'Create user' : '新建用户')
    : modal?.type === 'edit'
      ? (isEn ? `Edit ${displayNameOf(modal.user, isEn)}` : `编辑 ${displayNameOf(modal.user, isEn)}`)
      : modal?.type === 'roles'
        ? (isEn ? `Assign roles · ${displayNameOf(modal.user, isEn)}` : `分配角色 ${displayNameOf(modal.user, isEn)}`)
        : (isEn ? `Reset password · ${displayNameOf(modal?.user || {}, isEn)}` : `重置 ${displayNameOf(modal?.user || {}, isEn)} 的密码`);

  return (
    <div data-testid="user-management-page" style={{ display: 'grid', gap: 16 }}>
      <div>
        <h2 style={{ margin: 0, fontSize: 20 }}>{isEn ? 'User Management' : '用户管理'}</h2>
        <p style={{ margin: '6px 0 0', color: '#8c8c8c' }}>
          {isEn
            ? 'Inspect user status, assigned roles, effective (operation, system) access, and login security.'
            : '查看用户状态、角色、实际生效权限与登录安全状态'}
        </p>
      </div>

      {actionError ? (
        <Alert
          role="alert"
          type={conflictActive ? 'warning' : 'error'}
          showIcon
          message={actionError}
          action={conflictActive ? (
            <Button size="small" onClick={refreshAfterConflict}>
              {isEn ? 'Refresh users' : '刷新用户数据'}
            </Button>
          ) : null}
          closable
          onClose={() => setActionError('')}
        />
      ) : null}

      <Card>
        <form
          aria-label={isEn ? 'Filter users' : '用户筛选'}
          onSubmit={(event) => {
            event.preventDefault();
            setPage(0);
            setFilters({ username: draftFilters.username.trim(), enabled: draftFilters.enabled });
          }}
          style={{ display: 'flex', alignItems: 'end', gap: 12, flexWrap: 'wrap' }}
        >
          <div style={{ display: 'grid', gap: 6 }}>
            <label htmlFor="user-username-filter">{isEn ? 'Username filter' : '用户名筛选'}</label>
            <Input
              id="user-username-filter"
              aria-label={isEn ? 'Username filter' : '用户名筛选'}
              value={draftFilters.username}
              placeholder={isEn ? 'Search by username' : '按用户名搜索'}
              allowClear
              onChange={(event) => setDraftFilters((current) => ({ ...current, username: event.target.value }))}
            />
          </div>
          <div style={{ display: 'grid', gap: 6 }}>
            <label htmlFor="user-status-filter">{isEn ? 'User status' : '用户状态'}</label>
            <select
              id="user-status-filter"
              aria-label={isEn ? 'User status' : '用户状态'}
              value={draftFilters.enabled}
              onChange={(event) => setDraftFilters((current) => ({ ...current, enabled: event.target.value }))}
              style={{ minWidth: 120, height: 32, border: '1px solid #d9d9d9', borderRadius: 6, padding: '0 8px' }}
            >
              <option value="all">{isEn ? 'All statuses' : '全部状态'}</option>
              <option value="enabled">{isEn ? 'Enabled' : '已启用'}</option>
              <option value="disabled">{isEn ? 'Disabled' : '已停用'}</option>
            </select>
          </div>
          <Button type="primary" htmlType="submit" aria-label={isEn ? 'Search users' : '查询用户'} icon={<ReloadOutlined />}>
            {isEn ? 'Search users' : '查询用户'}
          </Button>
          {canWrite ? (
            <Button type="primary" aria-label={isEn ? 'Create user' : '新建用户'} icon={<PlusOutlined />} onClick={openCreate}>
              {isEn ? 'Create user' : '新建用户'}
            </Button>
          ) : null}
        </form>
      </Card>

      {listError ? (
        <Alert
          role="alert"
          type="error"
          showIcon
          message={isEn ? 'Failed to load users' : '用户列表加载失败'}
          description={listError}
          action={<Button size="small" onClick={loadUsers}>{isEn ? 'Retry' : '重试'}</Button>}
        />
      ) : null}

      {roleError && canWrite ? (
        <Alert
          role="alert"
          type="warning"
          showIcon
          message={isEn ? 'Failed to load role options' : '角色选项加载失败'}
          description={roleError}
          action={<Button size="small" onClick={loadRoles}>{isEn ? 'Retry' : '重试'}</Button>}
        />
      ) : null}

      <Card>
        {loadingUsers ? (
          <div role="status" aria-live="polite" style={{ marginBottom: 8 }}>
            {isEn ? 'Loading users…' : '正在加载用户…'}
          </div>
        ) : null}
        <Spin spinning={loadingUsers} tip={isEn ? 'Loading users…' : '正在加载用户…'}>
          {!loadingUsers && !userPage.content.length && !listError ? (
            <Empty description={isEn ? 'No users found' : '暂无用户'} image={Empty.PRESENTED_IMAGE_SIMPLE} />
          ) : (
            <Table
              rowKey={(user) => user.id ?? user.username}
              size="small"
              dataSource={userPage.content}
              columns={columns}
              pagination={{
                current: requestedPage + 1,
                pageSize,
                total: userPage.totalElements,
                showSizeChanger: true,
                pageSizeOptions: ['20', '50', '100'],
                showTotal: (total, range) => (isEn ? `${range[0]}-${range[1]} of ${total}` : `${range[0]}-${range[1]} / 共 ${total} 项`),
                onChange: (nextPage, nextPageSize) => {
                  setPageSize(nextPageSize);
                  setPage(clampListPage(nextPage - 1, userPage.totalElements, nextPageSize));
                },
              }}
            />
          )}
        </Spin>
      </Card>

      <Modal
        open={Boolean(modal)}
        title={modalTitle}
        onCancel={saving ? undefined : clearModalState}
        destroyOnHidden
        maskClosable={false}
        footer={null}
        aria-label={modalTitle}
      >
        {modal && (
          <form onSubmit={handleSubmit} aria-label={modalTitle}>
            {modal?.type === 'create' ? (
              <>
                <UserField id="user-create-username" label={isEn ? 'Username' : '用户名'} required>
                  <Input id="user-create-username" aria-label={isEn ? 'Username' : '用户名'} value={form.username || ''} autoComplete="username" onChange={(event) => updateForm('username', event.target.value)} />
                </UserField>
                <UserField id="user-create-display-name" label={isEn ? 'Display name' : '展示名'} required>
                  <Input id="user-create-display-name" aria-label={isEn ? 'Display name' : '展示名'} value={form.displayName || ''} onChange={(event) => updateForm('displayName', event.target.value)} />
                </UserField>
                <UserField
                  id="user-create-password"
                  label={isEn ? 'Initial password' : '初始密码'}
                  required
                  hint={isEn
                    ? 'The password is used for this request only and cleared immediately after submission.'
                    : '密码仅用于本次请求，提交后不会在页面中保留。'}
                >
                  <Input.Password id="user-create-password" aria-label={isEn ? 'Initial password' : '初始密码'} value={form.password || ''} autoComplete="new-password" onChange={(event) => updateForm('password', event.target.value)} />
                </UserField>
                <fieldset style={{ border: 0, padding: 0, margin: 0 }}>
                  <legend style={{ fontWeight: 500, marginBottom: 8 }}>{isEn ? 'Roles' : '角色'}</legend>
                  {loadingRoles
                    ? <div role="status">{isEn ? 'Loading roles…' : '正在加载角色…'}</div>
                    : <RolesPicker roles={roles} selected={form.roles || []} onChange={(value) => updateForm('roles', value)} isEn={isEn} />}
                </fieldset>
              </>
            ) : null}

            {modal?.type === 'edit' ? (
              <UserField id="user-edit-display-name" label={isEn ? 'Display name' : '展示名'} required>
                <Input id="user-edit-display-name" aria-label={isEn ? 'Display name' : '展示名'} value={form.displayName || ''} onChange={(event) => updateForm('displayName', event.target.value)} />
              </UserField>
            ) : null}

            {modal?.type === 'roles' ? (
              <>
                <p style={{ marginTop: 0, color: '#595959' }}>
                  {isEn ? 'Select the new role set for this user.' : '选择要替换为该用户的新角色集合。'}
                </p>
                <RolesPicker roles={roles} selected={form.roles || []} onChange={(value) => updateForm('roles', value)} disabled={loadingRoles} isEn={isEn} />
                {modal.initialRoles?.length ? (
                  <div style={{ marginTop: 10, color: '#8c8c8c', fontSize: 12 }}>
                    {isEn ? `Current roles: ${modal.initialRoles.join(', ')}` : `当前角色：${modal.initialRoles.join('、')}`}
                  </div>
                ) : null}
              </>
            ) : null}

            {modal?.type === 'reset' ? (
              <UserField
                id="user-reset-password"
                label={isEn ? 'Temporary password' : '临时密码'}
                required
                hint={isEn
                  ? 'The password is used for this request only and cleared immediately after success.'
                  : '密码仅用于本次请求，提交成功后会立即清除。'}
              >
                <Input.Password id="user-reset-password" aria-label={isEn ? 'Temporary password' : '临时密码'} value={form.temporaryPassword || ''} autoComplete="new-password" onChange={(event) => updateForm('temporaryPassword', event.target.value)} />
              </UserField>
            ) : null}

            {modal?.stale ? (
              <Alert
                role="alert"
                type="warning"
                showIcon
                message={isEn ? STALE_USER_MESSAGE_EN : STALE_USER_MESSAGE}
                description={isEn
                  ? 'Saving is disabled to prevent stale updates. Close this dialog, clear filters, and reload.'
                  : '为避免使用过期版本，保存已禁用。请关闭对话框、清除筛选后重新加载该用户。'}
                style={{ marginBottom: 14 }}
              />
            ) : modalError ? (
              <Alert
                role="alert"
                type={modalConflictActive ? 'warning' : 'error'}
                showIcon
                message={modalError}
                action={modalConflictActive ? (
                  <Button size="small" onClick={refreshAfterConflict}>
                    {isEn ? 'Refresh users' : '刷新用户数据'}
                  </Button>
                ) : null}
                style={{ marginBottom: 14 }}
              />
            ) : null}

            <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8 }}>
              <Button onClick={clearModalState} disabled={saving}>{isEn ? 'Cancel' : '取消'}</Button>
              <Button
                type="primary"
                htmlType="submit"
                loading={saving}
                disabled={modal?.stale}
                aria-label={modal?.type === 'create'
                  ? (isEn ? 'Create user submit' : '创建用户')
                  : modal?.type === 'edit'
                    ? (isEn ? 'Save user' : '保存用户')
                    : modal?.type === 'roles'
                      ? (isEn ? 'Save roles' : '保存角色')
                      : (isEn ? 'Reset password submit' : '重置密码')}
              >
                {modal?.type === 'create'
                  ? (isEn ? 'Create user' : '创建用户')
                  : modal?.type === 'edit'
                    ? (isEn ? 'Save user' : '保存用户')
                    : modal?.type === 'roles'
                      ? (isEn ? 'Save roles' : '保存角色')
                      : (isEn ? 'Reset password' : '重置密码')}
              </Button>
            </div>
          </form>
        )}
      </Modal>

      <EffectiveAccessDrawer
        user={effectiveAccessUser}
        canWrite={canWriteScopePairs}
        canAssignTemplate={canAssignTemplate}
        userBinding={effectiveAccessUser ? userBindingByUserId.get(effectiveAccessUser.id) || null : null}
        publishedTemplates={publishedTemplates}
        onBindingsChanged={loadTemplateBindings}
        locale={locale}
        onClose={() => setEffectiveAccessUser(null)}
      />
    </div>
  );
}
