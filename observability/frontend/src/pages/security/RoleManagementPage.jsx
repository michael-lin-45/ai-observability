import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Card from 'antd/es/card';
import Checkbox from 'antd/es/checkbox';
import Empty from 'antd/es/empty';
import Input from 'antd/es/input';
import Modal from 'antd/es/modal';
import Spin from 'antd/es/spin';
import Table from 'antd/es/table';
import Tag from 'antd/es/tag';
import Typography from 'antd/es/typography';
import {
  createRole,
  deleteRole,
  fetchPermissions,
  fetchRoles,
  updateRole,
  updateRolePermissions,
} from '../../api/security';
import { useAuth } from '../../security/AuthContext';

const { Title, Paragraph, Text } = Typography;
const PAGE_SIZE = 20;
const ROLE_WRITE_PERMISSION = 'OBS_ROLE_WRITE';
const CONFLICT_MESSAGE = '数据已被其他管理员修改，请刷新';

function isConflict(error) {
  return error?.response?.status === 409 || error?.status === 409;
}

function errorMessage(error, fallback) {
  if (isConflict(error)) return CONFLICT_MESSAGE;
  const body = error?.response?.data;
  if (typeof body?.message === 'string' && body.message.trim()) return body.message;
  if (typeof error?.message === 'string' && error.message.trim()) return error.message;
  return fallback;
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
  const groups = new Map();
  (Array.isArray(permissions) ? permissions : []).forEach((permission) => {
    const groupName = permission?.permissionGroup || '未分组';
    if (!groups.has(groupName)) groups.set(groupName, []);
    groups.get(groupName).push(permission);
  });
  return [...groups.entries()]
    .sort(([left], [right]) => left.localeCompare(right, 'zh-Hans'))
    .map(([name, items]) => ({
      name,
      items: items.slice().sort((left, right) => {
        const leftOrder = Number.isFinite(left?.displayOrder) ? left.displayOrder : Number.MAX_SAFE_INTEGER;
        const rightOrder = Number.isFinite(right?.displayOrder) ? right.displayOrder : Number.MAX_SAFE_INTEGER;
        return leftOrder - rightOrder || String(left?.code || '').localeCompare(String(right?.code || ''));
      }),
    }));
}

function toggleSelection(current, code, checked) {
  if (checked) return current.includes(code) ? current : [...current, code];
  return current.filter((item) => item !== code);
}

function RolePermissionChoices({ groups, selected, onChange, disabled = false, catalogOnly = false }) {
  return (
    <div className="role-permission-groups" aria-label={catalogOnly ? '固定权限目录' : '角色权限矩阵'}>
      {groups.map((group) => (
        <section key={group.name} className="role-permission-group" data-testid={`permission-group-${group.name}`}>
          <h3 className="role-permission-group-title">{group.name}</h3>
          <div className="role-permission-items">
            {group.items.map((permission) => (
              catalogOnly ? (
                <span key={permission.code} className="role-permission-catalog-item">
                  <Text strong data-testid="permission-catalog-item">{permission.name}</Text>
                  <Text type="secondary">{permission.code}</Text>
                </span>
              ) : (
                <Checkbox
                  key={permission.code}
                  checked={selected.includes(permission.code)}
                  disabled={disabled}
                  aria-label={permission.name}
                  onChange={(event) => onChange(permission.code, event.target.checked)}
                >
                  <span>{permission.name}</span>
                  <Text type="secondary" style={{ marginLeft: 6 }}>{permission.code}</Text>
                </Checkbox>
              )
            ))}
          </div>
        </section>
      ))}
    </div>
  );
}

function RoleMetadataFields({ draft, onChange, includePermissions, groups, permissionSelection, onPermissionChange }) {
  return (
    <div className="role-form-fields">
      <label htmlFor="role-code">角色编码</label>
      <Input
        id="role-code"
        aria-label="角色编码"
        value={draft.code}
        disabled={Boolean(draft.version)}
        onChange={(event) => onChange({ ...draft, code: event.target.value })}
      />
      <label htmlFor="role-name">角色名称</label>
      <Input
        id="role-name"
        aria-label="角色名称"
        value={draft.name}
        onChange={(event) => onChange({ ...draft, name: event.target.value })}
      />
      <label htmlFor="role-description">角色描述</label>
      <Input.TextArea
        id="role-description"
        aria-label="角色描述"
        value={draft.description}
        rows={3}
        onChange={(event) => onChange({ ...draft, description: event.target.value })}
      />
      {includePermissions && (
        <div className="role-form-permissions">
          <div className="role-form-label">权限</div>
          <RolePermissionChoices
            groups={groups}
            selected={permissionSelection}
            onChange={onPermissionChange}
          />
        </div>
      )}
    </div>
  );
}

function RoleManagementPage() {
  const { hasPermission } = useAuth();
  const canWrite = hasPermission(ROLE_WRITE_PERMISSION);
  const [rolePage, setRolePage] = useState(normalizePage());
  const [permissions, setPermissions] = useState([]);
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
  const [permissionEditor, setPermissionEditor] = useState(null);
  const [permissionSelection, setPermissionSelection] = useState([]);
  const [deleteTarget, setDeleteTarget] = useState(null);
  const [saving, setSaving] = useState(false);
  const [alertMessage, setAlertMessage] = useState('');
  const rolesRequest = useRef(0);
  const permissionsRequest = useRef(0);

  const groupedPermissions = useMemo(() => sortPermissionCatalog(permissions), [permissions]);
  const loading = rolesLoading || permissionsLoading;
  const error = rolesError || permissionsError;

  const loadRoles = useCallback(async () => {
    const request = ++rolesRequest.current;
    setRolesLoading(true);
    setRolesError('');
    try {
      const query = { page: pageNumber, size: PAGE_SIZE };
      if (codeFilter) query.code = codeFilter;
      const response = await fetchRoles(query);
      if (request === rolesRequest.current) setRolePage(normalizePage(response));
    } catch (requestError) {
      if (request === rolesRequest.current) setRolesError(errorMessage(requestError, '角色列表加载失败，请重试'));
    } finally {
      if (request === rolesRequest.current) setRolesLoading(false);
    }
  }, [codeFilter, pageNumber]);

  useEffect(() => {
    loadRoles();
  }, [loadRoles, roleReloadKey]);

  useEffect(() => {
    const request = ++permissionsRequest.current;
    setPermissionsLoading(true);
    setPermissionsError('');
    fetchPermissions()
      .then((response) => {
        if (request === permissionsRequest.current) setPermissions(Array.isArray(response) ? response : []);
      })
      .catch((requestError) => {
        if (request === permissionsRequest.current) setPermissionsError(errorMessage(requestError, '权限目录加载失败，请重试'));
      })
      .finally(() => {
        if (request === permissionsRequest.current) setPermissionsLoading(false);
      });
  }, [catalogReloadKey]);

  const reloadRoles = useCallback(() => setRoleReloadKey((value) => value + 1), []);
  const retry = useCallback(() => {
    setRoleReloadKey((value) => value + 1);
    setCatalogReloadKey((value) => value + 1);
  }, []);

  const submitCodeFilter = (event) => {
    event.preventDefault();
    setPageNumber(0);
    setCodeFilter(draftCode.trim());
  };

  const openCreate = () => {
    setAlertMessage('');
    setMetadataDraft({ code: '', name: '', description: '', version: null });
    setPermissionSelection([]);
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

  const openPermissions = (role) => {
    setAlertMessage('');
    setMetadataEditor(null);
    setPermissionEditor({ role });
    setPermissionSelection(Array.isArray(role.permissions) ? [...role.permissions] : []);
  };

  const saveMetadata = async () => {
    setSaving(true);
    setAlertMessage('');
    try {
      if (metadataEditor.kind === 'create') {
        await createRole({
          code: metadataDraft.code,
          name: metadataDraft.name,
          description: metadataDraft.description,
          permissionCodes: permissionSelection,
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
      setAlertMessage(errorMessage(requestError, '角色保存失败，请重试'));
    } finally {
      setSaving(false);
    }
  };

  const savePermissions = async () => {
    const role = permissionEditor.role;
    setSaving(true);
    setAlertMessage('');
    try {
      await updateRolePermissions(role.id, {
        permissionCodes: permissionSelection,
        version: role.version,
      });
      setPermissionEditor(null);
      reloadRoles();
    } catch (requestError) {
      setAlertMessage(errorMessage(requestError, '角色权限保存失败，请重试'));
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
      setAlertMessage(errorMessage(requestError, '角色删除失败，请重试'));
    } finally {
      setSaving(false);
    }
  };

  const columns = useMemo(() => [
    {
      title: '角色编码',
      dataIndex: 'code',
      key: 'code',
      render: (value) => <Text code>{value}</Text>,
    },
    {
      title: '角色名称',
      dataIndex: 'name',
      key: 'name',
    },
    {
      title: '角色类型',
      key: 'type',
      render: (_, role) => role.systemRole ? <Tag>系统内置，只读</Tag> : <Tag color="blue">自定义</Tag>,
    },
    {
      title: '权限数',
      key: 'permissionCount',
      render: (_, role) => role.permissionCount ?? role.permissions?.length ?? 0,
    },
    {
      title: '用户数',
      key: 'userCount',
      render: (_, role) => role.userCount ?? 0,
    },
    {
      title: '操作',
      key: 'actions',
      render: (_, role) => (
        <div className="role-actions">
          {role.systemRole || !canWrite ? (
            <Button size="small" onClick={() => openPermissions(role)} aria-label={`查看权限 ${role.code}`}>
              查看权限
            </Button>
          ) : (
            <>
              <Button size="small" onClick={() => openEdit(role)} aria-label={`编辑 ${role.code}`}>
                编辑
              </Button>
              <Button size="small" onClick={() => openPermissions(role)} aria-label={`编辑权限 ${role.code}`}>
                编辑权限
              </Button>
              <Button size="small" danger onClick={() => setDeleteTarget(role)} aria-label={`删除 ${role.code}`}>
                删除
              </Button>
            </>
          )}
        </div>
      ),
    },
  ], [canWrite]);

  return (
    <div className="role-management-page" style={{ minWidth: 0 }}>
      <div className="role-page-header" style={{ display: 'flex', justifyContent: 'space-between', gap: 16, alignItems: 'flex-start', marginBottom: 16 }}>
        <div>
          <Title level={4} style={{ margin: 0 }}>角色与权限</Title>
          <Paragraph type="secondary" style={{ margin: '4px 0 0' }}>
            管理自定义角色及其固定权限目录，系统内置角色仅供查看。
          </Paragraph>
        </div>
        {canWrite && <Button type="primary" aria-label="新建角色" onClick={openCreate}>新建角色</Button>}
      </div>

      {alertMessage && (
        <Alert
          role="alert"
          type={alertMessage === CONFLICT_MESSAGE ? 'warning' : 'error'}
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
          description="请检查网络或权限后重试。"
          action={<Button size="small" onClick={retry} aria-label="重试加载角色">重试</Button>}
          style={{ marginBottom: 16 }}
        />
      )}

      {loading && (
        <div role="status" aria-label="正在加载角色" style={{ marginBottom: 16 }}>
          <Spin size="small" /> <span style={{ marginLeft: 8 }}>正在加载角色与权限目录…</span>
        </div>
      )}

      <Card title="角色列表" style={{ marginBottom: 16 }}>
        <form
          aria-label="角色筛选"
          onSubmit={submitCodeFilter}
          style={{ display: 'flex', alignItems: 'end', gap: 12, marginBottom: 12, flexWrap: 'wrap' }}
        >
          <div style={{ display: 'grid', gap: 6 }}>
            <label htmlFor="role-code-filter">角色编码筛选</label>
            <Input
              id="role-code-filter"
              aria-label="角色编码筛选"
              value={draftCode}
              placeholder="按角色编码搜索"
              onChange={(event) => setDraftCode(event.target.value)}
            />
          </div>
          <Button type="primary" htmlType="submit" aria-label="查询角色">查询角色</Button>
        </form>
        <div style={{ overflowX: 'auto' }}>
          <Table
            rowKey="id"
            loading={rolesLoading}
            dataSource={rolePage.content}
            columns={columns}
            size="small"
            scroll={{ x: 860 }}
            locale={{
              emptyText: rolesLoading ? null : (
                <div style={{ display: 'grid', justifyItems: 'center', gap: 8 }}>
                  <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无角色" />
                  <Button size="small" onClick={retry} aria-label="重试加载角色">重试</Button>
                </div>
              ),
            }}
            pagination={{
              current: (rolePage.page ?? pageNumber) + 1,
              pageSize: rolePage.size || PAGE_SIZE,
              total: rolePage.totalElements,
              showSizeChanger: false,
              showTotal: (total) => `共 ${total} 个角色`,
              onChange: (nextPage) => setPageNumber(nextPage - 1),
            }}
          />
        </div>
      </Card>

      <Card title="固定权限目录">
        {permissions.length === 0 && !permissionsLoading ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无权限目录" />
        ) : (
          <RolePermissionChoices groups={groupedPermissions} selected={[]} onChange={() => {}} disabled catalogOnly />
        )}
      </Card>

      <Modal
        open={Boolean(metadataEditor)}
        title={metadataEditor?.kind === 'create' ? '新建角色' : '编辑角色'}
        onCancel={() => { if (!saving) setMetadataEditor(null); }}
        footer={[
          <Button key="cancel" onClick={() => setMetadataEditor(null)} disabled={saving}>取消</Button>,
          <Button key="submit" type="primary" onClick={saveMetadata} loading={saving} aria-label={metadataEditor?.kind === 'create' ? '创建角色' : '保存角色'}>
            {metadataEditor?.kind === 'create' ? '创建角色' : '保存角色'}
          </Button>,
        ]}
      >
        {metadataEditor && (
          <RoleMetadataFields
            draft={metadataDraft}
            onChange={setMetadataDraft}
            includePermissions={metadataEditor.kind === 'create'}
            groups={groupedPermissions}
            permissionSelection={permissionSelection}
            onPermissionChange={(code, checked) => setPermissionSelection((current) => toggleSelection(current, code, checked))}
          />
        )}
      </Modal>

      <Modal
        open={Boolean(permissionEditor)}
        title={permissionEditor ? `${permissionEditor.role.systemRole ? '查看' : '编辑'}权限 · ${permissionEditor.role.code}` : ''}
        onCancel={() => { if (!saving) setPermissionEditor(null); }}
        footer={permissionEditor?.role.systemRole || !canWrite ? (
          <Button key="close" onClick={() => setPermissionEditor(null)}>关闭</Button>
        ) : [
          <Button key="cancel" onClick={() => setPermissionEditor(null)} disabled={saving}>取消</Button>,
          <Button key="submit" type="primary" onClick={savePermissions} loading={saving} aria-label="保存权限">保存权限</Button>,
        ]}
      >
        {permissionEditor && (
          <RolePermissionChoices
            groups={groupedPermissions}
            selected={permissionSelection}
            disabled={permissionEditor.role.systemRole || !canWrite}
            onChange={(code, checked) => setPermissionSelection((current) => toggleSelection(current, code, checked))}
          />
        )}
      </Modal>

      <Modal
        open={Boolean(deleteTarget)}
        title="确认删除角色"
        onCancel={() => { if (!saving) setDeleteTarget(null); }}
        footer={[
          <Button key="cancel" onClick={() => setDeleteTarget(null)} disabled={saving}>取消</Button>,
          <Button key="confirm" danger type="primary" onClick={confirmDelete} loading={saving} aria-label="确认删除角色">确认删除角色</Button>,
        ]}
      >
        <p>确定删除自定义角色「{deleteTarget?.code}」吗？删除后不可恢复。</p>
      </Modal>
    </div>
  );
}

export { CONFLICT_MESSAGE, sortPermissionCatalog };
export default RoleManagementPage;
