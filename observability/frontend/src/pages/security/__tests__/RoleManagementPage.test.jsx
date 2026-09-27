import React from 'react';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import RoleManagementPage from '../RoleManagementPage';

const api = vi.hoisted(() => ({
  fetchRoles: vi.fn(),
  fetchPermissions: vi.fn(),
  createRole: vi.fn(),
  updateRole: vi.fn(),
  deleteRole: vi.fn(),
  updateRolePermissions: vi.fn(),
}));
const auth = vi.hoisted(() => ({ hasPermission: vi.fn() }));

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

const catalog = [
  { code: 'OBS_USER_READ', name: '用户读取', permissionGroup: '用户', description: 'read users', displayOrder: 2 },
  { code: 'OBS_LOG_READ', name: '日志读取', permissionGroup: '监控', description: 'read logs', displayOrder: 1 },
  { code: 'OBS_USER_WRITE', name: '用户写入', permissionGroup: '用户', description: 'write users', displayOrder: 1 },
];

const roles = [
  {
    id: 1,
    code: 'SUPER_ADMIN',
    name: '超级管理员',
    description: 'all',
    systemRole: true,
    version: 2,
    permissions: ['OBS_USER_WRITE'],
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
    permissions: ['OBS_LOG_READ'],
    userCount: 0,
    permissionCount: 1,
  },
];

beforeEach(() => {
  vi.clearAllMocks();
  auth.hasPermission.mockImplementation((permission) => permission === 'OBS_ROLE_WRITE');
  api.fetchPermissions.mockResolvedValue(catalog);
  api.fetchRoles.mockResolvedValue(page(roles));
  api.createRole.mockResolvedValue({});
  api.updateRole.mockResolvedValue({});
  api.deleteRole.mockResolvedValue({});
  api.updateRolePermissions.mockResolvedValue({});
});

test('requests the server page and groups the fixed permission catalog by display order', async () => {
  render(<RoleManagementPage />);

  expect(await screen.findByText('SUPER_ADMIN')).toBeInTheDocument();
  expect(api.fetchRoles).toHaveBeenCalledWith({ page: 0, size: 20 });
  expect(api.fetchPermissions).toHaveBeenCalledTimes(1);

  const userGroup = screen.getByTestId('permission-group-用户');
  const userPermissions = within(userGroup).getAllByTestId('permission-catalog-item');
  expect(userPermissions.map((item) => item.textContent)).toEqual(['用户写入', '用户读取']);
  expect(screen.getByTestId('permission-group-监控')).toHaveTextContent('日志读取');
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

// This deliberately keeps the full administrator flow in one contract: four
// Ant Design portal/modal transitions make it exceed the shared 15s Windows
// jsdom budget under the full-suite CPU load. The 30s bound is explicit and
// still fails a stalled interaction; all payload/read-only assertions remain.
test('system roles remain visibly read-only while custom roles expose version-safe CRUD controls', async () => {
  render(<RoleManagementPage />);

  expect(await screen.findByText('系统内置，只读')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '编辑 SUPER_ADMIN' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '删除 SUPER_ADMIN' })).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: '查看权限 SUPER_ADMIN' })).toBeInTheDocument();

  fireEvent.click(screen.getByRole('button', { name: '新建角色' }));
  fireEvent.change(screen.getByLabelText('角色编码'), { target: { value: 'CUSTOM_2' } });
  fireEvent.change(screen.getByLabelText('角色名称'), { target: { value: '自定义二' } });
  fireEvent.click(screen.getByLabelText(/日志读取/));
  fireEvent.click(screen.getByRole('button', { name: '创建角色' }));
  await waitFor(() => expect(api.createRole).toHaveBeenCalledWith({
    code: 'CUSTOM_2', name: '自定义二', description: '', permissionCodes: ['OBS_LOG_READ'],
  }));

  fireEvent.click(screen.getByRole('button', { name: '编辑 CUSTOM' }));
  fireEvent.change(screen.getByLabelText('角色名称'), { target: { value: '自定义更新' } });
  fireEvent.click(screen.getByRole('button', { name: '保存角色' }));
  await waitFor(() => expect(api.updateRole).toHaveBeenCalledWith(2, {
    code: 'CUSTOM', name: '自定义更新', description: 'custom', version: 4,
  }));

  fireEvent.click(screen.getByRole('button', { name: '编辑权限 CUSTOM' }));
  fireEvent.click(screen.getByLabelText(/用户读取/));
  fireEvent.click(screen.getByRole('button', { name: '保存权限' }));
  await waitFor(() => expect(api.updateRolePermissions).toHaveBeenCalledWith(2, {
    permissionCodes: ['OBS_LOG_READ', 'OBS_USER_READ'], version: 4,
  }));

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
  api.updateRolePermissions.mockRejectedValueOnce({ response: { status: 409 } });
  render(<RoleManagementPage />);
  await screen.findByText('CUSTOM');

  fireEvent.click(screen.getByRole('button', { name: '编辑 CUSTOM' }));
  fireEvent.change(screen.getByLabelText('角色名称'), { target: { value: '冲突后的名称' } });
  fireEvent.click(screen.getByRole('button', { name: '保存角色' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('数据已被其他管理员修改，请刷新');
  expect(screen.getByLabelText('角色名称')).toHaveValue('冲突后的名称');

  fireEvent.click(screen.getByRole('button', { name: '编辑权限 CUSTOM' }));
  const userRead = screen.getByLabelText(/用户读取/);
  fireEvent.click(userRead);
  fireEvent.click(screen.getByRole('button', { name: '保存权限' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('数据已被其他管理员修改，请刷新');
  expect(screen.getByLabelText(/用户读取/)).toBeChecked();
  expect(screen.getByLabelText(/日志读取/)).toBeChecked();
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
