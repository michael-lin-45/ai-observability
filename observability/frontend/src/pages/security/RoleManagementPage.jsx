import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Card from 'antd/es/card';
import Descriptions from 'antd/es/descriptions';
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
  commitRoleAccess,
  createRole,
  deleteRole,
  fetchPermissions,
  fetchRoles,
  fetchSecuritySystems,
  previewRoleAccess,
  updateRole,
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
import {
  evaluatePermissionCatalog,
  getPermissionLabel,
} from '../../security/permissionCatalog';
import {
  formatSourceTag,
  getSourceDisplayLabel,
  getSourceMeta,
} from '../../security/accessSourceCatalog';
import RoleAccessEditor from '../../components/security/RoleAccessEditor';

const { Title, Paragraph, Text } = Typography;
const PAGE_SIZE = 20;
const ROLE_WRITE_PERMISSION = 'OBS_ROLE_WRITE';
const TEMPLATE_ASSIGN_PERMISSION = 'OBS_DASHBOARD_TEMPLATE_ASSIGN';
const CONFLICT_MESSAGE = '数据已被其他管理员修改，请刷新';
const CONFLICT_MESSAGE_EN = 'Data was modified by another administrator. Please refresh.';

function isConflict(error) {
  return error?.response?.status === 409 || error?.status === 409;
}

function errorMessage(error, fallback, isEn = false) {
  if (isConflict(error)) return isEn ? CONFLICT_MESSAGE_EN : CONFLICT_MESSAGE;
  const body = error?.response?.data;
  if (typeof body?.message === 'string' && body.message.trim()) return body.message;
  if (typeof error?.message === 'string' && error.message.trim()) return error.message;
  return fallback;
}

function generateRequestId() {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `req-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

function normalizePage(value) {
  return {
    content: Array.isArray(value?.content) ? value.content : [],
    page: Number.isFinite(value?.page) ? value.page : 0,
    size: Number.isFinite(value?.size) ? value.size : PAGE_SIZE,
    totalElements: Number.isFinite(value?.totalElements) ? value.totalElements : 0,
    totalPages: Number.isFinite(value?.totalPages) ? value.totalPages : 0,
    sort: value?.sort || 'code:asc,id:asc',
  };
}

function sortPermissionCatalog(permissions) {
  return evaluatePermissionCatalog(permissions).groups.map((group) => ({
    name: group.nameZh,
    key: group.key,
    items: group.items,
  }));
}

function formatPair(pair, locale) {
  if (!pair) return '';
  const perm = pair.permissionCode || pair.permission || '';
  const sys = pair.systemKey || pair.system || '';
  const label = getPermissionLabel(perm, locale);
  return `${label} (${perm}) × ${sys}`;
}

function PreviewDiffSummary({ preview, locale }) {
  const isEn = locale === 'en-US';
  if (!preview) return null;
  const addedPerms = Array.isArray(preview.addedPermissions) ? preview.addedPermissions : [];
  const removedPerms = Array.isArray(preview.removedPermissions) ? preview.removedPermissions : [];
  const addedSystems = Array.isArray(preview.addedSystems) ? preview.addedSystems : [];
  const removedSystems = Array.isArray(preview.removedSystems) ? preview.removedSystems : [];
  const addedPairs = Array.isArray(preview.addedPairs) ? preview.addedPairs : [];
  const removedPairs = Array.isArray(preview.removedPairs) ? preview.removedPairs : [];
  const remainingSources = Array.isArray(preview.remainingSources) ? preview.remainingSources : [];

  return (
    <div data-testid="role-access-preview-summary" style={{ display: 'grid', gap: 12 }}>
      <Alert
        type="info"
        showIcon
        message={isEn
          ? `Preview ready · ${preview.affectedUserCount ?? 0} user(s) affected`
          : `变更预览就绪 · 预计影响 ${preview.affectedUserCount ?? 0} 名用户`}
        description={isEn
          ? 'Review the added and removed (permission, system) pairs below before confirming.'
          : '请核对下方新增与移除的授权对及剩余有效来源，确认无误后再提交。'}
      />

      <Descriptions bordered size="small" column={1}>
        <Descriptions.Item label={isEn ? 'Affected users' : '受影响用户数'}>
          <Text strong>{preview.affectedUserCount ?? 0}</Text>
        </Descriptions.Item>
        <Descriptions.Item label={isEn ? 'Added permissions' : '新增功能权限'}>
          {addedPerms.length === 0 ? <Text type="secondary">{isEn ? 'None' : '无'}</Text> : (
            <Space size={[4, 4]} wrap>
              {addedPerms.map((code) => <Tag color="green" key={code}>{getPermissionLabel(code, locale)} ({code})</Tag>)}
            </Space>
          )}
        </Descriptions.Item>
        <Descriptions.Item label={isEn ? 'Removed permissions' : '移除功能权限'}>
          {removedPerms.length === 0 ? <Text type="secondary">{isEn ? 'None' : '无'}</Text> : (
            <Space size={[4, 4]} wrap>
              {removedPerms.map((code) => <Tag color="red" key={code}>{getPermissionLabel(code, locale)} ({code})</Tag>)}
            </Space>
          )}
        </Descriptions.Item>
        <Descriptions.Item label={isEn ? 'Added systems' : '新增业务系统'}>
          {addedSystems.length === 0 ? <Text type="secondary">{isEn ? 'None' : '无'}</Text> : (
            <Space size={[4, 4]} wrap>
              {addedSystems.map((key) => <Tag color="green" key={key}>{key}</Tag>)}
            </Space>
          )}
        </Descriptions.Item>
        <Descriptions.Item label={isEn ? 'Removed systems' : '移除业务系统'}>
          {removedSystems.length === 0 ? <Text type="secondary">{isEn ? 'None' : '无'}</Text> : (
            <Space size={[4, 4]} wrap>
              {removedSystems.map((key) => <Tag color="red" key={key}>{key}</Tag>)}
            </Space>
          )}
        </Descriptions.Item>
        <Descriptions.Item label={isEn ? 'Added (permission, system) pairs' : '新增授权对'}>
          {addedPairs.length === 0 ? <Text type="secondary">{isEn ? 'None' : '无'}</Text> : (
            <Space size={[4, 4]} wrap>
              {addedPairs.map((pair, idx) => (
                <Tag color="green" key={`add-${pair.permissionCode}-${pair.systemKey}-${idx}`}>
                  {formatPair(pair, locale)}
                </Tag>
              ))}
            </Space>
          )}
        </Descriptions.Item>
        <Descriptions.Item label={isEn ? 'Removed (permission, system) pairs' : '移除授权对'}>
          {removedPairs.length === 0 ? <Text type="secondary">{isEn ? 'None' : '无'}</Text> : (
            <Space size={[4, 4]} wrap>
              {removedPairs.map((pair, idx) => (
                <Tag color="red" key={`rem-${pair.permissionCode}-${pair.systemKey}-${idx}`}>
                  {formatPair(pair, locale)}
                </Tag>
              ))}
            </Space>
          )}
        </Descriptions.Item>
        {remainingSources.length > 0 && (
          <Descriptions.Item label={isEn ? 'Remaining active sources' : '仍有效的其他来源'}>
            <Space size={[4, 4]} wrap>
              {remainingSources.map((src, idx) => {
                if (typeof src === 'string') {
                  const meta = getSourceMeta(src, locale);
                  return (
                    <Tooltip key={`rem-src-${idx}`} title={meta.label}>
                      <Tag color={meta.color} title={meta.label}>{src}</Tag>
                    </Tooltip>
                  );
                }
                const meta = getSourceMeta(src?.sourceKind, locale);
                const tagText = formatSourceTag(src, locale);
                const displayLabel = getSourceDisplayLabel(src, locale);
                const pairSuffix = src?.permissionCode
                  ? ` (${src.permissionCode} × ${src.systemKey || ''})`
                  : '';
                return (
                  <Tooltip key={`rem-src-${idx}`} title={`${displayLabel}${pairSuffix}`}>
                    <Tag color={meta.color} title={`${displayLabel}${pairSuffix}`}>
                      {`${tagText}${pairSuffix}`}
                    </Tag>
                  </Tooltip>
                );
              })}
            </Space>
          </Descriptions.Item>
        )}
      </Descriptions>
    </div>
  );
}

function RoleManagementPage() {
  const { hasPermission, permissions: actorPermissions, isSuperAdmin } = useAuth();
  const { locale } = useI18n();
  const isEn = locale === 'en-US';
  const canWrite = hasPermission(ROLE_WRITE_PERMISSION);
  const canAssignTemplate = hasPermission(TEMPLATE_ASSIGN_PERMISSION);

  const [rolePage, setRolePage] = useState(normalizePage());
  const [permissions, setPermissions] = useState([]);
  const [systems, setSystems] = useState([]);
  const [roleBindings, setRoleBindings] = useState([]);
  const [publishedTemplates, setPublishedTemplates] = useState([]);
  const [bindingTemplateId, setBindingTemplateId] = useState('');
  const [bindingPriority, setBindingPriority] = useState(0);
  const [bindingBusy, setBindingBusy] = useState(false);
  const [bindingError, setBindingError] = useState('');
  const [bindingSuccess, setBindingSuccess] = useState('');
  const [rolesLoading, setRolesLoading] = useState(true);
  const [permissionsLoading, setPermissionsLoading] = useState(true);
  const [rolesError, setRolesError] = useState('');
  const [permissionsError, setPermissionsError] = useState('');
  const [pageNumber, setPageNumber] = useState(0);
  const [draftCode, setDraftCode] = useState('');
  const [codeFilter, setCodeFilter] = useState('');
  const [roleReloadKey, setRoleReloadKey] = useState(0);
  const [catalogReloadKey, setCatalogReloadKey] = useState(0);

  const [metadataEditor, setMetadataEditor] = useState(null);
  const [metadataDraft, setMetadataDraft] = useState({ code: '', name: '', description: '', version: null });
  const [createPermissions, setCreatePermissions] = useState([]);
  const [createSystems, setCreateSystems] = useState([]);

  const [accessEditor, setAccessEditor] = useState(null);
  const [accessPermissions, setAccessPermissions] = useState([]);
  const [accessSystems, setAccessSystems] = useState([]);
  const [accessPreview, setAccessPreview] = useState(null);
  const [accessValidationError, setAccessValidationError] = useState('');
  const [accessConflictError, setAccessConflictError] = useState('');

  const [deleteTarget, setDeleteTarget] = useState(null);
  const [saving, setSaving] = useState(false);
  const [alertMessage, setAlertMessage] = useState('');

  const mountedRef = useRef(false);
  const rolesRequest = useRef(0);
  const permissionsRequest = useRef(0);
  const catalogRequest = useRef(null);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      rolesRequest.current += 1;
    };
  }, []);

  const catalogEvaluation = useMemo(() => evaluatePermissionCatalog(permissions), [permissions]);
  const loading = rolesLoading || permissionsLoading;
  const error = rolesError || permissionsError;
  const requestedPage = clampListPage(pageNumber, rolePage.totalElements, PAGE_SIZE);

  const loadRoles = useCallback(async () => {
    const request = ++rolesRequest.current;
    setRolesLoading(true);
    setRolesError('');
    try {
      const query = { page: requestedPage, size: PAGE_SIZE };
      if (codeFilter) query.code = codeFilter;
      const response = await fetchRoles(query);
      if (!mountedRef.current || request !== rolesRequest.current) return;
      setRolePage(normalizePage(response));
    } catch (requestError) {
      if (!mountedRef.current || request !== rolesRequest.current) return;
      setRolesError(errorMessage(
        requestError,
        isEn ? 'Failed to load roles. Please retry.' : '角色列表加载失败，请重试',
        isEn,
      ));
    } finally {
      if (mountedRef.current && request === rolesRequest.current) setRolesLoading(false);
    }
  }, [codeFilter, requestedPage, isEn]);

  useEffect(() => {
    loadRoles();
  }, [loadRoles, roleReloadKey]);

  const loadTemplateBindings = useCallback(async () => {
    try {
      const [bindingsResp, templatesResp] = await Promise.all([
        fetchDashboardBindings().catch(() => null),
        listDashboardTemplates().catch(() => []),
      ]);
      if (!mountedRef.current) return;
      if (bindingsResp && Array.isArray(bindingsResp.roleBindings)) {
        setRoleBindings(bindingsResp.roleBindings);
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
  }, [loadTemplateBindings, roleReloadKey]);

  const roleBindingByRoleId = useMemo(
    () => new Map(roleBindings.map((b) => [b.roleId, b])),
    [roleBindings],
  );

  useEffect(() => {
    let active = true;
    if (!catalogRequest.current || catalogRequest.current.key !== catalogReloadKey) {
      const systemsPromise = typeof fetchSecuritySystems === 'function'
        ? fetchSecuritySystems().catch(() => [])
        : Promise.resolve([]);
      catalogRequest.current = {
        key: catalogReloadKey,
        request: ++permissionsRequest.current,
        promise: Promise.all([fetchPermissions(), systemsPromise]),
      };
      setPermissionsLoading(true);
      setPermissionsError('');
    }
    const pending = catalogRequest.current;
    pending.promise
      .then(([permResponse, sysResponse]) => {
        if (!active || pending.request !== permissionsRequest.current) return;
        setPermissions(Array.isArray(permResponse) ? permResponse : []);
        const sysList = Array.isArray(sysResponse)
          ? sysResponse
          : (Array.isArray(sysResponse?.systems) ? sysResponse.systems : []);
        setSystems(sysList);
      })
      .catch((requestError) => {
        if (!active || pending.request !== permissionsRequest.current) return;
        setPermissionsError(errorMessage(
          requestError,
          isEn ? 'Failed to load permission catalog. Please retry.' : '权限目录加载失败，请重试',
          isEn,
        ));
      })
      .finally(() => {
        if (!active || pending.request !== permissionsRequest.current) return;
        setPermissionsLoading(false);
      });
    return () => { active = false; };
  }, [catalogReloadKey, isEn]);

  const reloadRoles = useCallback(() => setRoleReloadKey((value) => value + 1), []);
  const reloadCatalog = useCallback(() => setCatalogReloadKey((value) => value + 1), []);
  const retry = useCallback(() => {
    setRoleReloadKey((value) => value + 1);
    setCatalogReloadKey((value) => value + 1);
  }, []);

  const submitCodeFilter = (event) => {
    event.preventDefault();
    setPageNumber(0);
    setCodeFilter(draftCode.trim());
    setRoleReloadKey((value) => value + 1);
  };

  const openCreate = () => {
    setAlertMessage('');
    setMetadataDraft({ code: '', name: '', description: '', version: null });
    setCreatePermissions([]);
    setCreateSystems([]);
    setMetadataEditor({ kind: 'create' });
  };

  const openEdit = (role) => {
    setAlertMessage('');
    setMetadataDraft({
      code: role.code || '',
      name: role.name || '',
      description: role.description || '',
      version: role.version,
    });
    setMetadataEditor({ kind: 'edit', role });
  };

  const openAccessEditor = (role) => {
    setAlertMessage('');
    setAccessValidationError('');
    setAccessConflictError('');
    setAccessPreview(null);
    setMetadataEditor(null);
    setAccessEditor({ role });
    setAccessPermissions(Array.isArray(role.permissions) ? [...role.permissions] : []);
    setAccessSystems(Array.isArray(role.systemKeys) ? [...role.systemKeys] : []);
    const existingBinding = roleBindingByRoleId.get(role.id);
    setBindingTemplateId(existingBinding?.templateId != null ? String(existingBinding.templateId) : '');
    setBindingPriority(Number.isFinite(existingBinding?.priority) ? existingBinding.priority : 0);
    setBindingError('');
    setBindingSuccess('');
  };

  const handleSaveRoleBinding = async () => {
    const role = accessEditor?.role;
    if (!role || !canAssignTemplate || !bindingTemplateId) return;
    const priority = Math.max(0, Math.floor(Number(bindingPriority) || 0));
    setBindingBusy(true);
    setBindingError('');
    setBindingSuccess('');
    try {
      const existing = roleBindingByRoleId.get(role.id);
      await upsertDashboardBinding('role', role.id, {
        templateId: Number.isNaN(Number(bindingTemplateId)) ? bindingTemplateId : Number(bindingTemplateId),
        priority,
        ...(existing?.version != null ? { expectedRevision: existing.version } : {}),
      });
      setBindingSuccess(isEn ? 'Role template binding saved.' : '角色默认模板绑定已保存。');
      await loadTemplateBindings();
    } catch (err) {
      setBindingError(errorMessage(err, isEn ? 'Failed to bind template' : '绑定默认模板失败', isEn));
    } finally {
      setBindingBusy(false);
    }
  };

  const handleUnbindRoleTemplate = async () => {
    const role = accessEditor?.role;
    if (!role || !canAssignTemplate) return;
    setBindingBusy(true);
    setBindingError('');
    setBindingSuccess('');
    try {
      await deleteDashboardBinding('role', role.id);
      setBindingTemplateId('');
      setBindingPriority(0);
      setBindingSuccess(isEn ? 'Role template binding removed.' : '已解除角色默认模板绑定。');
      await loadTemplateBindings();
    } catch (err) {
      setBindingError(errorMessage(err, isEn ? 'Failed to unbind template' : '解除模板绑定失败', isEn));
    } finally {
      setBindingBusy(false);
    }
  };

  const saveMetadata = async () => {
    if (metadataEditor.kind === 'create' && !catalogEvaluation.canSubmit) {
      return;
    }
    setSaving(true);
    setAlertMessage('');
    try {
      if (metadataEditor.kind === 'create') {
        await createRole({
          code: metadataDraft.code,
          name: metadataDraft.name,
          description: metadataDraft.description,
          permissionCodes: createPermissions,
          systemKeys: createSystems,
        });
      } else {
        await updateRole(metadataEditor.role.id, {
          code: metadataDraft.code,
          name: metadataDraft.name,
          description: metadataDraft.description,
          version: metadataDraft.version,
        });
      }
      setMetadataEditor(null);
      reloadRoles();
    } catch (requestError) {
      setAlertMessage(errorMessage(
        requestError,
        isEn ? 'Failed to save role. Please retry.' : '角色保存失败，请重试',
        isEn,
      ));
    } finally {
      setSaving(false);
    }
  };

  const handlePreviewAccess = async () => {
    const role = accessEditor?.role;
    if (!role || !catalogEvaluation.canSubmit) return;
    setAccessConflictError('');
    setAlertMessage('');
    if (accessPermissions.length === 0) {
      setAccessValidationError(isEn ? 'Select at least one permission.' : '请至少选择一项权限');
      return;
    }
    setAccessValidationError('');
    setSaving(true);
    try {
      const expectedRevision = role.accessRevision ?? role.version ?? 0;
      const preview = await previewRoleAccess(role.id, {
        permissionCodes: accessPermissions,
        systemKeys: accessSystems,
        expectedRevision,
      });
      setAccessPreview(preview);
    } catch (requestError) {
      const msg = errorMessage(
        requestError,
        isEn ? 'Failed to preview access changes.' : '预览授权变更失败，请重试',
        isEn,
      );
      if (isConflict(requestError)) {
        setAccessConflictError(msg);
      } else {
        setAlertMessage(msg);
      }
    } finally {
      setSaving(false);
    }
  };

  const handleCommitAccess = async () => {
    const role = accessEditor?.role;
    if (!role || !accessPreview) return;
    setAccessConflictError('');
    setAlertMessage('');
    setSaving(true);
    try {
      const expectedRevision = accessPreview.expectedRevision ?? role.accessRevision ?? role.version ?? 0;
      await commitRoleAccess(role.id, {
        permissionCodes: accessPermissions,
        systemKeys: accessSystems,
        previewId: accessPreview.previewId,
        expectedRevision,
        requestId: generateRequestId(),
      });
      setAccessEditor(null);
      setAccessPreview(null);
      reloadRoles();
    } catch (requestError) {
      const msg = errorMessage(
        requestError,
        isEn ? 'Failed to apply access changes.' : '提交授权变更失败，请重试',
        isEn,
      );
      if (isConflict(requestError)) {
        setAccessPreview(null);
        setAccessConflictError(msg);
      } else {
        setAlertMessage(msg);
      }
    } finally {
      setSaving(false);
    }
  };

  const confirmDelete = async () => {
    const role = deleteTarget;
    if (!role) return;
    setSaving(true);
    setAlertMessage('');
    try {
      await deleteRole(role.id, role.version);
      setDeleteTarget(null);
      reloadRoles();
    } catch (requestError) {
      setDeleteTarget(null);
      setAlertMessage(errorMessage(
        requestError,
        isEn ? 'Failed to delete role. Please retry.' : '角色删除失败，请重试',
        isEn,
      ));
    } finally {
      setSaving(false);
    }
  };

  const columns = useMemo(() => [
    {
      title: isEn ? 'Role code' : '角色编码',
      dataIndex: 'code',
      key: 'code',
      render: (value) => <Text code>{value}</Text>,
    },
    {
      title: isEn ? 'Role name' : '角色名称',
      dataIndex: 'name',
      key: 'name',
    },
    {
      title: isEn ? 'Role type' : '角色类型',
      key: 'type',
      render: (_, role) => role.systemRole
        ? <Tag>{isEn ? 'Built-in, read-only' : '系统内置，只读'}</Tag>
        : <Tag color="blue">{isEn ? 'Custom' : '自定义'}</Tag>,
    },
    {
      title: isEn ? 'Authorized systems' : '授权业务系统',
      key: 'systemKeys',
      render: (_, role) => {
        const keys = Array.isArray(role.systemKeys) ? role.systemKeys : [];
        if (keys.length === 0) {
          return <Text type="secondary">{isEn ? 'None' : '无业务系统'}</Text>;
        }
        return (
          <Space size={[4, 4]} wrap>
            {keys.map((key) => <Tag color="geekblue" key={key}>{key}</Tag>)}
          </Space>
        );
      },
    },
    {
      title: isEn ? 'Default template' : '默认驾驶舱模板',
      key: 'dashboardTemplate',
      render: (_, role) => {
        const binding = roleBindingByRoleId.get(role.id);
        if (!binding) return <Text type="secondary">{isEn ? 'Default (unbound)' : '未绑定（系统默认）'}</Text>;
        return (
          <Space size={4} wrap>
            <Tag color="cyan" data-testid={`role-template-badge-${role.id}`}>{binding.templateCode || binding.templateId}</Tag>
            <Tag>{isEn ? `P${binding.priority ?? 0}` : `优先级 ${binding.priority ?? 0}`}</Tag>
          </Space>
        );
      },
    },
    {
      title: isEn ? 'Permissions' : '权限数',
      key: 'permissionCount',
      render: (_, role) => role.permissionCount ?? role.permissions?.length ?? 0,
    },
    {
      title: isEn ? 'Users' : '用户数',
      key: 'userCount',
      render: (_, role) => role.userCount ?? 0,
    },
    {
      title: isEn ? 'Actions' : '操作',
      key: 'actions',
      render: (_, role) => (
        <Space size={4} wrap className="role-actions">
          {role.systemRole || !canWrite ? (
            <Button
              size="small"
              onClick={() => openAccessEditor(role)}
              aria-label={isEn ? `View access ${role.code}` : `查看权限 ${role.code}`}
            >
              {isEn ? 'View access' : '查看权限'}
            </Button>
          ) : (
            <>
              <Button
                size="small"
                onClick={() => openEdit(role)}
                aria-label={isEn ? `Edit ${role.code}` : `编辑 ${role.code}`}
              >
                {isEn ? 'Edit' : '编辑'}
              </Button>
              <Button
                size="small"
                onClick={() => openAccessEditor(role)}
                aria-label={isEn ? `Edit access ${role.code}` : `编辑权限 ${role.code}`}
              >
                {isEn ? 'Edit access' : '编辑权限'}
              </Button>
              <Button
                size="small"
                danger
                onClick={() => setDeleteTarget(role)}
                aria-label={isEn ? `Delete ${role.code}` : `删除 ${role.code}`}
              >
                {isEn ? 'Delete' : '删除'}
              </Button>
            </>
          )}
        </Space>
      ),
    },
  ], [canWrite, isEn, roleBindingByRoleId]);

  const conflictActive = alertMessage === CONFLICT_MESSAGE || alertMessage === CONFLICT_MESSAGE_EN;

  return (
    <div className="role-management-page" style={{ minWidth: 0 }}>
      <div className="role-page-header" style={{ display: 'flex', justifyContent: 'space-between', gap: 16, alignItems: 'flex-start', marginBottom: 16 }}>
        <div>
          <Title level={4} style={{ margin: 0 }}>{isEn ? 'Roles and Permissions' : '角色与权限'}</Title>
          <Paragraph type="secondary" style={{ margin: '4px 0 0' }}>
            {isEn
              ? 'Manage custom roles, feature permissions, and explicit business system scopes. Built-in roles are read-only.'
              : '管理自定义角色、功能权限与显式业务系统范围，系统内置角色仅供查看。'}
          </Paragraph>
        </div>
        {canWrite && (
          <Button
            type="primary"
            aria-label={isEn ? 'Create role' : '新建角色'}
            onClick={openCreate}
          >
            {isEn ? 'Create role' : '新建角色'}
          </Button>
        )}
      </div>

      {alertMessage && (
        <Alert
          role="alert"
          type={conflictActive ? 'warning' : 'error'}
          showIcon
          message={alertMessage}
          closable
          onClose={() => setAlertMessage('')}
          style={{ marginBottom: 16 }}
        />
      )}

      {error && (
        <Alert
          role="alert"
          type="error"
          showIcon
          message={error}
          description={isEn ? 'Check network connectivity or permissions and retry.' : '请检查网络或权限后重试。'}
          action={(
            <Button size="small" onClick={retry} aria-label={isEn ? 'Retry loading roles' : '重试加载角色'}>
              {isEn ? 'Retry' : '重试'}
            </Button>
          )}
          style={{ marginBottom: 16 }}
        />
      )}

      {loading && (
        <div role="status" aria-label={isEn ? 'Loading roles' : '正在加载角色'} style={{ marginBottom: 16 }}>
          <Spin size="small" />
          <span style={{ marginLeft: 8 }}>
            {isEn ? 'Loading roles and permission catalog…' : '正在加载角色与权限目录…'}
          </span>
        </div>
      )}

      <Card title={isEn ? 'Roles' : '角色列表'} style={{ marginBottom: 16 }}>
        <form
          aria-label={isEn ? 'Filter roles' : '角色筛选'}
          onSubmit={submitCodeFilter}
          style={{ display: 'flex', alignItems: 'end', gap: 12, marginBottom: 12, flexWrap: 'wrap' }}
        >
          <div style={{ display: 'grid', gap: 6 }}>
            <label htmlFor="role-code-filter">{isEn ? 'Role code filter' : '角色编码筛选'}</label>
            <Input
              id="role-code-filter"
              aria-label={isEn ? 'Role code filter' : '角色编码筛选'}
              value={draftCode}
              placeholder={isEn ? 'Search by role code' : '按角色编码搜索'}
              onChange={(event) => setDraftCode(event.target.value)}
            />
          </div>
          <Button type="primary" htmlType="submit" aria-label={isEn ? 'Search roles' : '查询角色'}>
            {isEn ? 'Search roles' : '查询角色'}
          </Button>
        </form>
        <div style={{ overflowX: 'auto' }}>
          <Table
            rowKey="id"
            loading={rolesLoading}
            dataSource={rolePage.content}
            columns={columns}
            size="small"
            scroll={{ x: 960 }}
            locale={{
              emptyText: rolesLoading ? null : (
                <div style={{ display: 'grid', justifyItems: 'center', gap: 8 }}>
                  <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={isEn ? 'No roles found' : '暂无角色'} />
                  <Button size="small" onClick={retry} aria-label={isEn ? 'Retry loading roles' : '重试加载角色'}>
                    {isEn ? 'Retry' : '重试'}
                  </Button>
                </div>
              ),
            }}
            pagination={{
              current: requestedPage + 1,
              pageSize: rolePage.size || PAGE_SIZE,
              total: rolePage.totalElements,
              showSizeChanger: false,
              showTotal: (total) => (isEn ? `${total} roles total` : `共 ${total} 个角色`),
              onChange: (nextPage) => setPageNumber(clampListPage(nextPage - 1, rolePage.totalElements, PAGE_SIZE)),
            }}
          />
        </div>
      </Card>

      <Card title={isEn ? 'Permission Catalog' : '固定权限目录'}>
        {permissions.length === 0 && !permissionsLoading ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={isEn ? 'No permission catalog loaded' : '暂无权限目录'} />
        ) : (
          <RoleAccessEditor
            permissions={permissions}
            systems={systems}
            selectedPermissions={[]}
            selectedSystems={[]}
            disabled
            catalogOnly
            showSystemSection={false}
          />
        )}
      </Card>

      <Modal
        open={Boolean(metadataEditor)}
        width={metadataEditor?.kind === 'create' ? 860 : 520}
        title={metadataEditor?.kind === 'create'
          ? (isEn ? 'Create role' : '新建角色')
          : (isEn ? 'Edit role' : '编辑角色')}
        onCancel={() => { if (!saving) setMetadataEditor(null); }}
        footer={[
          <Button key="cancel" onClick={() => setMetadataEditor(null)} disabled={saving}>
            {isEn ? 'Cancel' : '取消'}
          </Button>,
          <Button
            key="submit"
            type="primary"
            onClick={saveMetadata}
            loading={saving}
            disabled={metadataEditor?.kind === 'create' && !catalogEvaluation.canSubmit}
            aria-label={metadataEditor?.kind === 'create'
              ? (isEn ? 'Create role submit' : '创建角色')
              : (isEn ? 'Save role' : '保存角色')}
          >
            {metadataEditor?.kind === 'create'
              ? (isEn ? 'Create role' : '创建角色')
              : (isEn ? 'Save role' : '保存角色')}
          </Button>,
        ]}
      >
        {metadataEditor && (
          <div className="role-form-fields" style={{ display: 'grid', gap: 10 }}>
            <div>
              <label htmlFor="role-code">{isEn ? 'Role code' : '角色编码'}</label>
              <Input
                id="role-code"
                aria-label={isEn ? 'Role code' : '角色编码'}
                value={metadataDraft.code}
                disabled={Boolean(metadataDraft.version)}
                onChange={(event) => setMetadataDraft({ ...metadataDraft, code: event.target.value })}
              />
            </div>
            <div>
              <label htmlFor="role-name">{isEn ? 'Role name' : '角色名称'}</label>
              <Input
                id="role-name"
                aria-label={isEn ? 'Role name' : '角色名称'}
                value={metadataDraft.name}
                onChange={(event) => setMetadataDraft({ ...metadataDraft, name: event.target.value })}
              />
            </div>
            <div>
              <label htmlFor="role-description">{isEn ? 'Description' : '角色描述'}</label>
              <Input.TextArea
                id="role-description"
                aria-label={isEn ? 'Description' : '角色描述'}
                value={metadataDraft.description}
                rows={2}
                onChange={(event) => setMetadataDraft({ ...metadataDraft, description: event.target.value })}
              />
            </div>
            {metadataEditor.kind === 'create' && (
              <div style={{ marginTop: 8 }}>
                <RoleAccessEditor
                  permissions={permissions}
                  systems={systems}
                  selectedPermissions={createPermissions}
                  selectedSystems={createSystems}
                  onPermissionsChange={setCreatePermissions}
                  onSystemsChange={setCreateSystems}
                  actorPermissions={actorPermissions}
                  isSuperAdmin={isSuperAdmin}
                  catalogError={permissionsError}
                  onRefreshCatalog={reloadCatalog}
                />
              </div>
            )}
          </div>
        )}
      </Modal>

      <Modal
        open={Boolean(accessEditor)}
        width={880}
        title={accessEditor
          ? (accessEditor.role.systemRole || !canWrite
            ? (isEn ? `View access · ${accessEditor.role.code}` : `查看权限 · ${accessEditor.role.code}`)
            : (isEn ? `Edit access · ${accessEditor.role.code}` : `编辑权限 · ${accessEditor.role.code}`))
          : ''}
        onCancel={() => {
          if (!saving) {
            setAccessValidationError('');
            setAccessConflictError('');
            setAccessPreview(null);
            setAccessEditor(null);
          }
        }}
        footer={accessEditor?.role.systemRole || !canWrite ? (
          <Button
            key="close"
            onClick={() => {
              setAccessValidationError('');
              setAccessConflictError('');
              setAccessPreview(null);
              setAccessEditor(null);
            }}
          >
            {isEn ? 'Close' : '关闭'}
          </Button>
        ) : accessPreview ? [
          <Button
            key="back"
            onClick={() => setAccessPreview(null)}
            disabled={saving}
            aria-label={isEn ? 'Back to edit' : '返回修改'}
          >
            {isEn ? 'Back to edit' : '返回修改'}
          </Button>,
          <Button
            key="confirm"
            type="primary"
            onClick={handleCommitAccess}
            loading={saving}
            aria-label={isEn ? 'Confirm and apply' : '确认提交'}
          >
            {isEn ? 'Confirm & Apply' : '确认提交'}
          </Button>,
        ] : [
          <Button
            key="cancel"
            onClick={() => {
              setAccessValidationError('');
              setAccessConflictError('');
              setAccessPreview(null);
              setAccessEditor(null);
            }}
            disabled={saving}
          >
            {isEn ? 'Cancel' : '取消'}
          </Button>,
          <Button
            key="preview"
            type="primary"
            onClick={handlePreviewAccess}
            loading={saving}
            disabled={!catalogEvaluation.canSubmit}
            aria-label={isEn ? 'Preview changes' : '预览变更'}
          >
            {isEn ? 'Preview changes' : '预览变更'}
          </Button>,
        ]}
      >
        {accessEditor && (
          <>
            {accessConflictError && (
              <Alert
                role="alert"
                type="warning"
                showIcon
                message={accessConflictError}
                description={isEn
                  ? 'Reload roles and preview again with the latest revision.'
                  : '请刷新角色列表获取最新版本后重新预览提交。'}
                action={(
                  <Button
                    size="small"
                    onClick={() => {
                      setAccessConflictError('');
                      setAccessPreview(null);
                      reloadRoles();
                    }}
                  >
                    {isEn ? 'Reload' : '刷新角色'}
                  </Button>
                )}
                style={{ marginBottom: 12 }}
              />
            )}
            {accessValidationError && (
              <Alert
                role="alert"
                type="warning"
                showIcon
                message={accessValidationError}
                style={{ marginBottom: 12 }}
              />
            )}
            {accessPreview ? (
              <PreviewDiffSummary preview={accessPreview} locale={locale} />
            ) : (
              <RoleAccessEditor
                permissions={permissions}
                systems={systems}
                selectedPermissions={accessPermissions}
                selectedSystems={accessSystems}
                disabled={accessEditor.role.systemRole || !canWrite}
                actorPermissions={actorPermissions}
                isSuperAdmin={isSuperAdmin}
                catalogError={permissionsError}
                onRefreshCatalog={reloadCatalog}
                onPermissionsChange={(next) => {
                  setAccessPermissions(next);
                  if (next.length > 0) setAccessValidationError('');
                }}
                onSystemsChange={setAccessSystems}
                defaultTemplateSlot={(
                  <div data-testid="role-template-binding-section" style={{ display: 'grid', gap: 8 }}>
                    <Text strong>{isEn ? 'Default Dashboard Template Binding' : '角色默认驾驶舱模板绑定'}</Text>
                    {bindingError && (
                      <Alert role="alert" type="error" showIcon message={bindingError} />
                    )}
                    {bindingSuccess && (
                      <Alert type="success" showIcon message={bindingSuccess} />
                    )}
                    {canAssignTemplate ? (
                      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, alignItems: 'end' }}>
                        <div style={{ display: 'grid', gap: 4, minWidth: 220 }}>
                          <label htmlFor="role-template-select" style={{ fontSize: 12 }}>
                            {isEn ? 'Published template' : '已发布模板'}
                          </label>
                          <select
                            id="role-template-select"
                            data-testid="role-template-select"
                            aria-label={isEn ? 'Published template' : '已发布模板'}
                            value={bindingTemplateId}
                            disabled={bindingBusy}
                            onChange={(e) => setBindingTemplateId(e.target.value)}
                            style={{ height: 32, border: '1px solid #d9d9d9', borderRadius: 6, padding: '0 8px' }}
                          >
                            <option value="">{isEn ? 'Select published template' : '请选择已发布模板'}</option>
                            {publishedTemplates.map((tpl) => (
                              <option key={tpl.id} value={String(tpl.id)}>
                                {isEn ? (tpl.nameEn || tpl.nameZh || tpl.code) : (tpl.nameZh || tpl.nameEn || tpl.code)} ({tpl.code})
                              </option>
                            ))}
                          </select>
                        </div>
                        <div style={{ display: 'grid', gap: 4, width: 120 }}>
                          <label htmlFor="role-template-priority" style={{ fontSize: 12 }}>
                            {isEn ? 'Priority (>= 0)' : '优先级（非负整数）'}
                          </label>
                          <Input
                            id="role-template-priority"
                            data-testid="role-template-priority"
                            aria-label={isEn ? 'Template priority' : '模板优先级'}
                            type="number"
                            min={0}
                            value={bindingPriority}
                            disabled={bindingBusy}
                            onChange={(e) => setBindingPriority(Math.max(0, Number(e.target.value) || 0))}
                          />
                        </div>
                        <Button
                          type="primary"
                          size="small"
                          loading={bindingBusy}
                          disabled={!bindingTemplateId}
                          data-testid="role-template-save-btn"
                          onClick={handleSaveRoleBinding}
                        >
                          {isEn ? 'Save binding' : '保存绑定'}
                        </Button>
                        {roleBindingByRoleId.has(accessEditor.role.id) && (
                          <Button
                            size="small"
                            danger
                            loading={bindingBusy}
                            data-testid="role-template-unbind-btn"
                            onClick={handleUnbindRoleTemplate}
                          >
                            {isEn ? 'Unbind' : '解除绑定'}
                          </Button>
                        )}
                      </div>
                    ) : (
                      <div data-testid="role-template-binding-readonly">
                        {roleBindingByRoleId.has(accessEditor.role.id) ? (
                          <Space size={6}>
                            <Tag color="cyan">{roleBindingByRoleId.get(accessEditor.role.id)?.templateCode}</Tag>
                            <Tag>
                              {isEn
                                ? `Priority ${roleBindingByRoleId.get(accessEditor.role.id)?.priority ?? 0}`
                                : `优先级 ${roleBindingByRoleId.get(accessEditor.role.id)?.priority ?? 0}`}
                            </Tag>
                          </Space>
                        ) : (
                          <Text type="secondary">{isEn ? 'No custom template bound (system default)' : '未绑定自定义模板（使用系统默认）'}</Text>
                        )}
                      </div>
                    )}
                  </div>
                )}
              />
            )}
          </>
        )}
      </Modal>

      <Modal
        open={Boolean(deleteTarget)}
        title={isEn ? 'Confirm role deletion' : '确认删除角色'}
        onCancel={() => { if (!saving) setDeleteTarget(null); }}
        footer={[
          <Button key="cancel" onClick={() => setDeleteTarget(null)} disabled={saving}>
            {isEn ? 'Cancel' : '取消'}
          </Button>,
          <Button
            key="confirm"
            danger
            type="primary"
            onClick={confirmDelete}
            loading={saving}
            aria-label={isEn ? 'Confirm delete role' : '确认删除角色'}
          >
            {isEn ? 'Delete role' : '确认删除角色'}
          </Button>,
        ]}
      >
        <p>
          {isEn
            ? `Delete custom role "${deleteTarget?.code}"? This action cannot be undone.`
            : `确定删除自定义角色「${deleteTarget?.code}」吗？删除后不可恢复。`}
        </p>
      </Modal>
    </div>
  );
}

export { CONFLICT_MESSAGE, sortPermissionCatalog };
export default RoleManagementPage;
