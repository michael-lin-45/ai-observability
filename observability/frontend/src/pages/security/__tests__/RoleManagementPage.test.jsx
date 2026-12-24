import React from 'react';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import RoleManagementPage from '../RoleManagementPage';
import { PERMISSION_CATALOG } from '../../../security/permissionCatalog';

const api = vi.hoisted(() => ({
  fetchRoles: vi.fn(),
  fetchPermissions: vi.fn(),
  fetchSecuritySystems: vi.fn(),
  createRole: vi.fn(),
  updateRole: vi.fn(),
  deleteRole: vi.fn(),
  updateRolePermissions: vi.fn(),
  previewRoleAccess: vi.fn(),
  commitRoleAccess: vi.fn(),
}));
const auth = vi.hoisted(() => ({
  hasPermission: vi.fn(),
  permissions: null,
  isSuperAdmin: true,
}));

vi.mock('../../../api/security', () => api);
vi.mock('../../../security/AuthContext', () => ({ useAuth: () => auth }));

const page = (content = [], overrides = {}) => ({
  content,
  page: 0,
  size: 20,
  totalElements: content.length,
  totalPages: content.length ? 1 : 0,
  sort: 'code:asc,id:asc',
  ...overrides,
});

const catalog = PERMISSION_CATALOG.map((entry) => ({
  code: entry.code,
  name: entry.nameZh,
  permissionGroup: entry.permissionGroup,
  description: entry.descriptionZh,
  displayOrder: entry.displayOrder,
  nameZh: entry.nameZh,
  nameEn: entry.nameEn,
  descriptionZh: entry.descriptionZh,
  descriptionEn: entry.descriptionEn,
  sensitive: entry.sensitive,
  explicitOnly: entry.explicitOnly,
}));

const roles = [
  {
    id: 1,
    code: 'SUPER_ADMIN',
    name: '超级管理员',
    description: 'all',
    systemRole: true,
    version: 2,
    accessRevision: 2,
    permissions: ['OBS_USER_WRITE'],
    systemKeys: ['mbank-a'],
    userCount: 1,
    permissionCount: 1,
  },
  {
    id: 2,
    code: 'CUSTOM',
    name: '自定义',
    description: 'custom',
    systemRole: false,
    version: 4,
    accessRevision: 4,
    permissions: ['OBS_LOG_READ'],
    systemKeys: [],
    userCount: 0,
    permissionCount: 1,
  },
];

beforeEach(() => {
  vi.clearAllMocks();
  auth.hasPermission.mockImplementation((permission) => permission === 'OBS_ROLE_WRITE');
  auth.permissions = catalog.map((item) => item.code);
  auth.isSuperAdmin = true;
  api.fetchPermissions.mockResolvedValue(catalog);
  api.fetchSecuritySystems.mockResolvedValue([
    { systemKey: 'mbank-a', displayName: '手机银行 A', status: 'ACTIVE', includedInAll: true },
  ]);
  api.fetchRoles.mockResolvedValue(page(roles));
  api.createRole.mockResolvedValue({});
  api.updateRole.mockResolvedValue({});
  api.deleteRole.mockResolvedValue({});
  api.updateRolePermissions.mockResolvedValue({});
  api.previewRoleAccess.mockResolvedValue({
    previewId: 'prev-1',
    roleId: 2,
    roleCode: 'CUSTOM',
    expectedRevision: 4,
    accessRevision: 4,
    affectedUserCount: 0,
    addedPermissions: ['OBS_USER_READ'],
    removedPermissions: [],
    addedSystems: [],
    removedSystems: [],
    addedPairs: [],
    removedPairs: [],
    remainingSources: [],
  });
  api.commitRoleAccess.mockResolvedValue({});
});

test('requests the server page and groups the fixed permission catalog by display order', async () => {
  render(<RoleManagementPage />);

  expect(await screen.findByText('SUPER_ADMIN')).toBeInTheDocument();
  expect(api.fetchRoles).toHaveBeenCalledWith({ page: 0, size: 20 });
  expect(api.fetchPermissions).toHaveBeenCalledTimes(1);

  const securityGroup = screen.getByTestId('permission-group-SECURITY');
  const securityPermissions = within(securityGroup).getAllByTestId('permission-catalog-item');
  expect(securityPermissions.map((item) => item.textContent)).toEqual([
    '查看用户',
    '管理用户',
    '查看角色与授权',
    '管理角色与授权',
    '查看安全审计',
  ]);
  expect(screen.getByTestId('permission-group-MONITOR')).toHaveTextContent('查询应用日志');
});

test('role-code filter is sent to the server-side list query', async () => {
  render(<RoleManagementPage />);
  await screen.findByText('SUPER_ADMIN');

  fireEvent.change(screen.getByLabelText('角色编码筛选'), { target: { value: 'CUSTOM' } });
  fireEvent.click(screen.getByRole('button', { name: '查询角色' }));

  await waitFor(() => expect(api.fetchRoles).toHaveBeenLastCalledWith({
    page: 0, size: 20, code: 'CUSTOM',
  }));
});

test('system roles remain visibly read-only while custom roles expose version-safe CRUD controls', async () => {
  render(<RoleManagementPage />);

  expect(await screen.findByText('系统内置，只读')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '编辑 SUPER_ADMIN' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '删除 SUPER_ADMIN' })).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: '查看权限 SUPER_ADMIN' })).toBeInTheDocument();

  fireEvent.click(screen.getByRole('button', { name: '新建角色' }));
  fireEvent.change(screen.getByLabelText('角色编码'), { target: { value: 'CUSTOM_2' } });
  fireEvent.change(screen.getByLabelText('角色名称'), { target: { value: '自定义二' } });
  fireEvent.click(screen.getByLabelText(/查询应用日志/));
  fireEvent.click(screen.getByRole('button', { name: '创建角色' }));
  await waitFor(() => expect(api.createRole).toHaveBeenCalledWith({
    code: 'CUSTOM_2', name: '自定义二', description: '', permissionCodes: ['OBS_LOG_READ'], systemKeys: [],
  }));

  fireEvent.click(screen.getByRole('button', { name: '编辑 CUSTOM' }));
  fireEvent.change(screen.getByLabelText('角色名称'), { target: { value: '自定义更新' } });
  fireEvent.click(screen.getByRole('button', { name: '保存角色' }));
  await waitFor(() => expect(api.updateRole).toHaveBeenCalledWith(2, {
    code: 'CUSTOM', name: '自定义更新', description: 'custom', version: 4,
  }));

  fireEvent.click(screen.getByRole('button', { name: '编辑权限 CUSTOM' }));
  fireEvent.click(screen.getByLabelText(/查看用户/));
  fireEvent.click(screen.getByRole('button', { name: '预览变更' }));
  await waitFor(() => expect(api.previewRoleAccess).toHaveBeenCalledWith(2, {
    permissionCodes: ['OBS_LOG_READ', 'OBS_USER_READ'], systemKeys: [], expectedRevision: 4,
  }));
  fireEvent.click(await screen.findByRole('button', { name: '确认提交' }));
  await waitFor(() => expect(api.commitRoleAccess).toHaveBeenCalledWith(2, expect.objectContaining({
    permissionCodes: ['OBS_LOG_READ', 'OBS_USER_READ'],
    systemKeys: [],
    previewId: 'prev-1',
    expectedRevision: 4,
    requestId: expect.any(String),
  })));

  fireEvent.click(screen.getByRole('button', { name: '删除 CUSTOM' }));
  fireEvent.click(screen.getByRole('button', { name: '确认删除角色' }));
  await waitFor(() => expect(api.deleteRole).toHaveBeenCalledWith(2, 4));
}, 30000);

test('READ-only role viewers do not receive write controls', async () => {
  auth.hasPermission.mockReturnValue(false);
  render(<RoleManagementPage />);

  expect(await screen.findByText('CUSTOM')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '新建角色' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '编辑 CUSTOM' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '编辑权限 CUSTOM' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '删除 CUSTOM' })).not.toBeInTheDocument();
});

test('409 keeps metadata and checked permissions in place and exposes a refresh warning', async () => {
  api.updateRole.mockRejectedValueOnce({ response: { status: 409 } });
  api.previewRoleAccess.mockRejectedValueOnce({ response: { status: 409 } });
  render(<RoleManagementPage />);
  await screen.findByText('CUSTOM');

  fireEvent.click(screen.getByRole('button', { name: '编辑 CUSTOM' }));
  fireEvent.change(screen.getByLabelText('角色名称'), { target: { value: '冲突后的名称' } });
  fireEvent.click(screen.getByRole('button', { name: '保存角色' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('数据已被其他管理员修改，请刷新');
  expect(screen.getByLabelText('角色名称')).toHaveValue('冲突后的名称');

  fireEvent.click(screen.getByRole('button', { name: '编辑权限 CUSTOM' }));
  const userRead = screen.getByLabelText(/查看用户/);
  fireEvent.click(userRead);
  fireEvent.click(screen.getByRole('button', { name: '预览变更' }));
  expect(await screen.findByText('数据已被其他管理员修改，请刷新')).toBeInTheDocument();
  expect(screen.getByLabelText(/查看用户/)).toBeChecked();
  expect(screen.getByLabelText(/查询应用日志/)).toBeChecked();
});

test('referenced-role delete conflict leaves the role visible and recoverable', async () => {
  api.deleteRole.mockRejectedValueOnce({ response: { status: 409, data: { data: { referenceCount: 2 } } } });
  render(<RoleManagementPage />);
  await screen.findByText('CUSTOM');

  fireEvent.click(screen.getByRole('button', { name: '删除 CUSTOM' }));
  fireEvent.click(screen.getByRole('button', { name: '确认删除角色' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('数据已被其他管理员修改，请刷新');
  expect(screen.getByText('CUSTOM')).toBeInTheDocument();
});

test('loading, empty, and error states are explicit and retryable', async () => {
  let resolveRoles;
  api.fetchRoles.mockReturnValueOnce(new Promise((resolve) => { resolveRoles = resolve; }));
  render(<RoleManagementPage />);
  expect(screen.getByRole('status', { name: '正在加载角色' })).toBeInTheDocument();
  resolveRoles(page([]));
  expect(await screen.findByText('暂无角色')).toBeInTheDocument();

  api.fetchRoles.mockRejectedValueOnce(new Error('角色服务不可用'));
  fireEvent.click(screen.getByRole('button', { name: '重试加载角色' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('角色服务不可用');
});
