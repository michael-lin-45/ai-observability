import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Card from 'antd/es/card';
import Empty from 'antd/es/empty';
import Input from 'antd/es/input';
import Modal from 'antd/es/modal';
import Space from 'antd/es/space';
import Spin from 'antd/es/spin';
import Table from 'antd/es/table';
import Tag from 'antd/es/tag';
import { EditOutlined, LockOutlined, PlusOutlined, ReloadOutlined, SafetyOutlined } from '@ant-design/icons';
import {
  createUser,
  fetchRoles,
  fetchUsers,
  resetUserPassword,
  unlockUser,
  updateUser,
  updateUserRoles,
} from '../../api/security';
import { clampListPage } from '../../utils/listQuery';
import { useAuth } from '../../security/AuthContext';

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
const STALE_USER_MESSAGE = '该用户已不在当前筛选结果中，请关闭对话框并清除筛选后重新加载';

function responseStatus(error) {
  return error?.response?.status || error?.status;
}

function errorMessage(error) {
  const status = responseStatus(error);
  if (status === 403) return '没有权限执行此操作';
  if (status === 409) return CONFLICT_MESSAGE;
  return error?.response?.data?.message || error?.message || '请求失败，请稍后重试';
}

function normalizeUser(user) {
  if (!user || typeof user !== 'object') return null;
  // Keep a deliberate allow-list. In case a test double or an intermediary
  // accidentally includes password/hash fields, they never enter React state.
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

function displayNameOf(user) {
  return user.displayName || user.username || String(user.id || '用户');
}

function formatDate(value) {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return '—';
  return date.toLocaleString('zh-CN', { hour12: false });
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

function RolesPicker({ roles, selected, onChange, disabled = false }) {
  if (!roles.length) {
    return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无可分配角色" />;
  }
  return (
    <div
      aria-label="角色选项"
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

export default function UserManagementPage() {
  const auth = useAuth();
  const canWrite = auth?.hasPermission?.('OBS_USER_WRITE') === true;
  const [draftFilters, setDraftFilters] = useState(EMPTY_FILTERS);
  const [filters, setFilters] = useState(EMPTY_FILTERS);
  const [page, setPage] = useState(0);
  const [pageSize, setPageSize] = useState(DEFAULT_PAGE_SIZE);
  const [userPage, setUserPage] = useState(EMPTY_PAGE);
  const [roles, setRoles] = useState([]);
  const [loadingUsers, setLoadingUsers] = useState(true);
  const [loadingRoles, setLoadingRoles] = useState(false);
  const [listError, setListError] = useState('');
  const [roleError, setRoleError] = useState('');
  const [actionError, setActionError] = useState('');
  const [modalError, setModalError] = useState('');
  const [modal, setModal] = useState(null);
  const [form, setForm] = useState({});
  const [saving, setSaving] = useState(false);
  const requestRef = useRef(0);
  const mountedRef = useRef(false);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      requestRef.current += 1;
    };
  }, []);

  // 改页大小或结果集变小之后，原来记的页码可能已经越过新的最后一页。
  // 请求与分页器都只认这一个钳制后的页码，避免「第 5 页 / 共 2 页」那种空页。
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
      setListError(errorMessage(error));
    } finally {
      if (mountedRef.current && requestId === requestRef.current) setLoadingUsers(false);
    }
  }, [requestedPage, pageSize, query]);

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
      setRoleError(errorMessage(error));
    } finally {
      if (mountedRef.current) setLoadingRoles(false);
    }
  }, [canWrite]);

  useEffect(() => {
    loadRoles();
  }, [loadRoles]);

  const updateForm = (name, value) => setForm((current) => ({ ...current, [name]: value }));

  const clearModalState = () => {
    setModal(null);
    // Never retain a raw password in component state after a successful submit
    // or when a form is dismissed.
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
    const message = errorMessage(error);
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
      if (!form.username?.trim()) return '请输入用户名';
      if (!form.displayName?.trim()) return '请输入展示名';
      if (!form.password) return '请输入初始密码';
      if (!form.roles?.length) return '请至少选择一个角色';
    }
    if (modal?.type === 'edit' && !form.displayName?.trim()) return '请输入展示名';
    if (modal?.type === 'reset' && !form.temporaryPassword) return '请输入临时密码';
    if (modal?.type === 'roles' && !form.roles?.length) return '请至少选择一个角色';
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
        // Clear the secret while keeping the controlled form mounted so the
        // browser input receives an explicit empty value before the user
        // dismisses the modal.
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
        // Do not keep or echo the temporary password after a successful reset;
        // leave the controlled field mounted with an empty value until cancel.
        setForm({});
      }
      await loadUsers();
    } catch (error) {
      // Keep the modal/form state untouched on 409 (and all other failures),
      // allowing the administrator to refresh and retry without retyping.
      showMutationError(error, true);
    } finally {
      setSaving(false);
    }
  };

  const columns = useMemo(() => [
    {
      title: '用户名', dataIndex: 'username', key: 'username', width: 150,
      render: (value) => <span style={{ fontWeight: 500 }}>{value || '—'}</span>,
    },
    { title: '展示名', dataIndex: 'displayName', key: 'displayName', width: 150 },
    {
      title: '状态', key: 'status', width: 100,
      render: (_, user) => user.enabled ? <Tag color="success">已启用</Tag> : <Tag color="default">已停用</Tag>,
    },
    {
      title: '角色', key: 'roles', width: 220,
      render: (_, user) => user.roles?.length
        ? <Space size={[4, 4]} wrap>{user.roles.map((role) => <Tag key={role}>{role}</Tag>)}</Space>
        : <span>—</span>,
    },
    {
      title: '锁定状态', key: 'locked', width: 110,
      render: (_, user) => user.locked ? <Tag color="error">已锁定</Tag> : <Tag>正常</Tag>,
    },
    {
      title: '最后登录', dataIndex: 'lastLoginAt', key: 'lastLoginAt', width: 180,
      render: formatDate,
    },
    ...(canWrite ? [{
      title: '操作', key: 'actions', width: 370,
      render: (_, user) => {
        const label = displayNameOf(user);
        return (
          <Space size={4} wrap>
            <Button type="link" size="small" icon={<EditOutlined />} aria-label={`编辑 ${label}`} onClick={() => openEdit(user)}>编辑</Button>
            <Button type="link" size="small" aria-label={`${user.enabled ? '停用' : '启用'} ${label}`} onClick={() => handleToggle(user)}>
              {user.enabled ? '停用' : '启用'}
            </Button>
            <Button type="link" size="small" icon={<SafetyOutlined />} aria-label={`分配角色 ${label}`} onClick={() => openRoles(user)}>分配角色</Button>
            <Button type="link" size="small" icon={<LockOutlined />} aria-label={`解锁 ${label}`} onClick={() => handleUnlock(user)}>解锁</Button>
            <Button type="link" size="small" aria-label={`重置 ${label}`} onClick={() => openReset(user)}>重置密码</Button>
          </Space>
        );
      },
    }] : []),
  ], [canWrite, loadUsers, roles]);

  const modalTitle = modal?.type === 'create'
    ? '新建用户'
    : modal?.type === 'edit'
      ? `编辑 ${displayNameOf(modal.user)}`
      : modal?.type === 'roles'
        ? `分配角色 ${displayNameOf(modal.user)}`
        : `重置 ${displayNameOf(modal?.user || {})} 的密码`;

  return (
    <div data-testid="user-management-page" style={{ display: 'grid', gap: 16 }}>
      <div>
        <h2 style={{ margin: 0, fontSize: 20 }}>用户管理</h2>
        <p style={{ margin: '6px 0 0', color: '#8c8c8c' }}>查看用户状态、角色与登录安全状态</p>
      </div>

      {actionError ? (
        <Alert
          role="alert"
          type={actionError === CONFLICT_MESSAGE ? 'warning' : 'error'}
          showIcon
          message={actionError}
          action={actionError === CONFLICT_MESSAGE ? <Button size="small" onClick={refreshAfterConflict}>刷新用户数据</Button> : null}
          closable
          onClose={() => setActionError('')}
        />
      ) : null}

      <Card>
        <form
          aria-label="用户筛选"
          onSubmit={(event) => {
            event.preventDefault();
            setPage(0);
            setFilters({ username: draftFilters.username.trim(), enabled: draftFilters.enabled });
          }}
          style={{ display: 'flex', alignItems: 'end', gap: 12, flexWrap: 'wrap' }}
        >
          <div style={{ display: 'grid', gap: 6 }}>
            <label htmlFor="user-username-filter">用户名筛选</label>
            <Input
              id="user-username-filter"
              aria-label="用户名筛选"
              value={draftFilters.username}
              placeholder="按用户名搜索"
              allowClear
              onChange={(event) => setDraftFilters((current) => ({ ...current, username: event.target.value }))}
            />
          </div>
          <div style={{ display: 'grid', gap: 6 }}>
            <label htmlFor="user-status-filter">用户状态</label>
            <select
              id="user-status-filter"
              aria-label="用户状态"
              value={draftFilters.enabled}
              onChange={(event) => setDraftFilters((current) => ({ ...current, enabled: event.target.value }))}
              style={{ minWidth: 120, height: 32, border: '1px solid #d9d9d9', borderRadius: 6, padding: '0 8px' }}
            >
              <option value="all">全部状态</option>
              <option value="enabled">已启用</option>
              <option value="disabled">已停用</option>
            </select>
          </div>
          <Button type="primary" htmlType="submit" aria-label="查询用户" icon={<ReloadOutlined />}>查询用户</Button>
          {canWrite ? <Button type="primary" aria-label="新建用户" icon={<PlusOutlined />} onClick={openCreate}>新建用户</Button> : null}
        </form>
      </Card>

      {listError ? (
        <Alert
          role="alert"
          type="error"
          showIcon
          message="用户列表加载失败"
          description={listError}
          action={<Button size="small" onClick={loadUsers}>重试</Button>}
        />
      ) : null}

      {roleError && canWrite ? (
        <Alert
          role="alert"
          type="warning"
          showIcon
          message="角色选项加载失败"
          description={roleError}
          action={<Button size="small" onClick={loadRoles}>重试</Button>}
        />
      ) : null}

      <Card>
        {loadingUsers ? <div role="status" aria-live="polite" style={{ marginBottom: 8 }}>正在加载用户…</div> : null}
        <Spin spinning={loadingUsers} tip="正在加载用户…">
          {!loadingUsers && !userPage.content.length && !listError ? (
            <Empty description="暂无用户" image={Empty.PRESENTED_IMAGE_SIMPLE} />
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
                showTotal: (total, range) => `${range[0]}-${range[1]} / 共 ${total} 项`,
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
              <UserField id="user-create-username" label="用户名" required>
                <Input id="user-create-username" aria-label="用户名" value={form.username || ''} autoComplete="username" onChange={(event) => updateForm('username', event.target.value)} />
              </UserField>
              <UserField id="user-create-display-name" label="展示名" required>
                <Input id="user-create-display-name" aria-label="展示名" value={form.displayName || ''} onChange={(event) => updateForm('displayName', event.target.value)} />
              </UserField>
              <UserField id="user-create-password" label="初始密码" required hint="密码仅用于本次请求，提交后不会在页面中保留。">
                <Input.Password id="user-create-password" aria-label="初始密码" value={form.password || ''} autoComplete="new-password" onChange={(event) => updateForm('password', event.target.value)} />
              </UserField>
              <fieldset style={{ border: 0, padding: 0, margin: 0 }}>
                <legend style={{ fontWeight: 500, marginBottom: 8 }}>角色</legend>
                {loadingRoles ? <div role="status">正在加载角色…</div> : <RolesPicker roles={roles} selected={form.roles || []} onChange={(value) => updateForm('roles', value)} />}
              </fieldset>
            </>
          ) : null}

          {modal?.type === 'edit' ? (
            <UserField id="user-edit-display-name" label="展示名" required>
              <Input id="user-edit-display-name" aria-label="展示名" value={form.displayName || ''} onChange={(event) => updateForm('displayName', event.target.value)} />
            </UserField>
          ) : null}

          {modal?.type === 'roles' ? (
            <>
              <p style={{ marginTop: 0, color: '#595959' }}>选择要替换为该用户的新角色集合。</p>
              <RolesPicker roles={roles} selected={form.roles || []} onChange={(value) => updateForm('roles', value)} disabled={loadingRoles} />
              {modal.initialRoles?.length ? <div style={{ marginTop: 10, color: '#8c8c8c', fontSize: 12 }}>当前角色：{modal.initialRoles.join('、')}</div> : null}
            </>
          ) : null}

          {modal?.type === 'reset' ? (
            <UserField id="user-reset-password" label="临时密码" required hint="密码仅用于本次请求，提交成功后会立即清除。">
              <Input.Password id="user-reset-password" aria-label="临时密码" value={form.temporaryPassword || ''} autoComplete="new-password" onChange={(event) => updateForm('temporaryPassword', event.target.value)} />
            </UserField>
          ) : null}

          {modal?.stale ? (
            <Alert
              role="alert"
              type="warning"
              showIcon
              message={STALE_USER_MESSAGE}
              description="为避免使用过期版本，保存已禁用。请关闭对话框、清除筛选后重新加载该用户。"
              style={{ marginBottom: 14 }}
            />
          ) : modalError ? (
            <Alert
              role="alert"
              type={modalError === CONFLICT_MESSAGE ? 'warning' : 'error'}
              showIcon
              message={modalError}
              action={modalError === CONFLICT_MESSAGE ? <Button size="small" onClick={refreshAfterConflict}>刷新用户数据</Button> : null}
              style={{ marginBottom: 14 }}
            />
          ) : null}

          <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8 }}>
            <Button onClick={clearModalState} disabled={saving}>取消</Button>
            <Button type="primary" htmlType="submit" loading={saving} disabled={modal?.stale} aria-label={modal?.type === 'create' ? '创建用户' : modal?.type === 'edit' ? '保存用户' : modal?.type === 'roles' ? '保存角色' : '重置密码'}>
              {modal?.type === 'create' ? '创建用户' : modal?.type === 'edit' ? '保存用户' : modal?.type === 'roles' ? '保存角色' : '重置密码'}
            </Button>
          </div>
        </form>
        )}
      </Modal>
    </div>
  );
}
