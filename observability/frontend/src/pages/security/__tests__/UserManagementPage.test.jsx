import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import UserManagementPage from '../UserManagementPage';

const api = vi.hoisted(() => ({
  fetchUsers: vi.fn(),
  fetchRoles: vi.fn(),
  createUser: vi.fn(),
  updateUser: vi.fn(),
  updateUserRoles: vi.fn(),
  resetUserPassword: vi.fn(),
  unlockUser: vi.fn(),
}));
const auth = vi.hoisted(() => ({ hasPermission: vi.fn(), logout: vi.fn(), invalidate: vi.fn() }));

vi.mock('../../../api/security', () => api);
vi.mock('../../../security/AuthContext', () => ({ useAuth: () => auth }));

const page = (content = []) => ({ content, page: 0, size: 20, totalElements: content.length, totalPages: 1, sort: 'username:asc' });

beforeEach(() => {
  vi.clearAllMocks();
  auth.hasPermission.mockImplementation((permission) => permission === 'OBS_USER_WRITE');
  api.fetchUsers.mockResolvedValue(page([{
    id: 7, username: 'alice', displayName: 'Alice', enabled: true, locked: false,
    mustChangePassword: false, version: 3, roles: ['VIEWER'], password: 'must-not-render',
  }]));
  api.fetchRoles.mockResolvedValue(page([
    { id: 1, code: 'VIEWER', name: '只读用户', systemRole: true, permissions: [], version: 1 },
  ]));
  api.createUser.mockResolvedValue({ id: 8, username: 'bob', displayName: 'Bob', roles: [] });
  api.updateUser.mockResolvedValue({});
  api.updateUserRoles.mockResolvedValue({});
  api.resetUserPassword.mockResolvedValue({});
  api.unlockUser.mockResolvedValue({});
});

test('READ-only users can filter and read users but do not see write controls', async () => {
  auth.hasPermission.mockReturnValue(false);
  render(<UserManagementPage />);

  expect(await screen.findByText('Alice')).toBeInTheDocument();
  expect(screen.getByLabelText('用户名筛选')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '新建用户' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: /编辑 Alice/ })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: /重置 Alice/ })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: /解锁 Alice/ })).not.toBeInTheDocument();
});

test('administrator creates a user, sends roles/version-safe fields, and clears password after success without echo', async () => {
  render(<UserManagementPage />);
  fireEvent.click(await screen.findByRole('button', { name: '新建用户' }));
  fireEvent.change(screen.getByLabelText('用户名', { selector: 'input' }), { target: { value: 'bob' } });
  fireEvent.change(screen.getByLabelText('展示名'), { target: { value: 'Bob' } });
  const passwordInput = screen.getByLabelText('初始密码');
  fireEvent.change(passwordInput, { target: { value: 'temporary-only' } });
  fireEvent.click(screen.getByLabelText(/只读用户/));
  fireEvent.click(screen.getByRole('button', { name: '创建用户' }));

  await waitFor(() => expect(api.createUser).toHaveBeenCalledWith({
    username: 'bob', displayName: 'Bob', password: 'temporary-only', roles: ['VIEWER'],
  }));
  await waitFor(() => expect(passwordInput).toHaveValue(''));
  expect(screen.queryByText('temporary-only')).not.toBeInTheDocument();
});

test('administrator can disable, unlock, assign roles and reset password with current versions', async () => {
  render(<UserManagementPage />);
  await screen.findByText('Alice');
  fireEvent.click(screen.getByRole('button', { name: '停用 Alice' }));
  await waitFor(() => expect(api.updateUser).toHaveBeenCalledWith(7, { displayName: 'Alice', enabled: false, version: 3 }));

  fireEvent.click(screen.getByRole('button', { name: '解锁 Alice' }));
  await waitFor(() => expect(api.unlockUser).toHaveBeenCalledWith(7, { version: 3 }));

  fireEvent.click(screen.getByRole('button', { name: '分配角色 Alice' }));
  expect(screen.getByLabelText(/只读用户/)).toBeChecked();
  fireEvent.click(screen.getByRole('button', { name: '保存角色' }));
  await waitFor(() => expect(api.updateUserRoles).toHaveBeenCalledWith(7, { roleCodes: ['VIEWER'], version: 3 }));

  fireEvent.click(screen.getByRole('button', { name: '重置 Alice' }));
  fireEvent.change(screen.getByLabelText('临时密码'), { target: { value: 'temporary-only' } });
  fireEvent.click(screen.getByRole('button', { name: '重置密码' }));
  await waitFor(() => expect(api.resetUserPassword).toHaveBeenCalledWith(7, {
    temporaryPassword: 'temporary-only', version: 3,
  }));
});

test('role assignment preserves existing roles when adding another role', async () => {
  api.fetchRoles.mockResolvedValueOnce(page([
    { id: 1, code: 'VIEWER', name: '只读用户', systemRole: true, permissions: [], version: 1 },
    { id: 2, code: 'OPERATOR', name: '操作员', systemRole: true, permissions: [], version: 1 },
  ]));
  render(<UserManagementPage />);
  await screen.findByText('Alice');

  fireEvent.click(screen.getByRole('button', { name: '分配角色 Alice' }));
  fireEvent.click(screen.getByLabelText(/操作员/));
  fireEvent.click(screen.getByRole('button', { name: '保存角色' }));

  await waitFor(() => expect(api.updateUserRoles).toHaveBeenCalledWith(7, {
    roleCodes: ['VIEWER', 'OPERATOR'], version: 3,
  }));
});

test('409 keeps the reset-password form value and displays a refreshable conflict', async () => {
  api.resetUserPassword.mockRejectedValue({ response: { status: 409 } });
  render(<UserManagementPage />);
  await screen.findByText('Alice');
  fireEvent.click(screen.getByRole('button', { name: '重置 Alice' }));
  fireEvent.change(screen.getByLabelText('临时密码'), { target: { value: 'keep-on-conflict' } });
  fireEvent.click(screen.getByRole('button', { name: '重置密码' }));

  expect(await screen.findByRole('alert')).toHaveTextContent('数据已被其他管理员修改，请刷新');
  expect(screen.getByLabelText('临时密码')).toHaveValue('keep-on-conflict');
});

test('refresh after edit conflict updates the open row version before retry', async () => {
  api.fetchUsers.mockReset();
  api.fetchUsers
    .mockResolvedValueOnce(page([{ id: 7, username: 'alice', displayName: 'Alice', enabled: true, locked: false, version: 3, roles: ['VIEWER'] }]))
    .mockResolvedValue(page([{ id: 7, username: 'alice', displayName: 'Alice latest', enabled: true, locked: false, version: 4, roles: ['VIEWER'] }]));
  api.updateUser.mockRejectedValueOnce({ response: { status: 409 } });
  render(<UserManagementPage />);
  await screen.findByText('Alice');

  fireEvent.click(screen.getByRole('button', { name: '编辑 Alice' }));
  fireEvent.change(screen.getByLabelText('展示名'), { target: { value: 'Alice edited' } });
  fireEvent.click(screen.getByRole('button', { name: '保存用户' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('数据已被其他管理员修改，请刷新');
  expect(api.updateUser).toHaveBeenLastCalledWith(7, { displayName: 'Alice edited', version: 3 });

  fireEvent.click(screen.getByRole('button', { name: '刷新用户数据' }));
  await waitFor(() => expect(api.fetchUsers).toHaveBeenCalledTimes(2));
  fireEvent.click(screen.getByRole('button', { name: '保存用户' }));

  await waitFor(() => expect(api.updateUser).toHaveBeenLastCalledWith(7, {
    displayName: 'Alice edited', version: 4,
  }));
});

test('refresh after conflict disables retry when the user leaves the filtered result', async () => {
  const alice = { id: 7, username: 'alice', displayName: 'Alice', enabled: true, locked: false, version: 3, roles: ['VIEWER'] };
  api.fetchUsers.mockReset();
  api.fetchUsers
    .mockResolvedValueOnce(page([alice]))
    .mockResolvedValueOnce(page([alice]))
    .mockResolvedValueOnce(page([]));
  api.updateUser.mockRejectedValueOnce({ response: { status: 409 } });
  render(<UserManagementPage />);
  await screen.findByText('Alice');

  fireEvent.change(screen.getByLabelText('用户状态'), { target: { value: 'enabled' } });
  fireEvent.click(screen.getByRole('button', { name: '查询用户' }));
  await waitFor(() => expect(api.fetchUsers).toHaveBeenCalledWith({ page: 0, size: 20, enabled: true }));

  fireEvent.click(screen.getByRole('button', { name: '编辑 Alice' }));
  fireEvent.change(screen.getByLabelText('展示名'), { target: { value: 'Alice edited' } });
  fireEvent.click(screen.getByRole('button', { name: '保存用户' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('数据已被其他管理员修改，请刷新');

  fireEvent.click(screen.getByRole('button', { name: '刷新用户数据' }));
  await waitFor(() => expect(api.fetchUsers).toHaveBeenCalledTimes(3));

  expect(screen.getByRole('alert')).toHaveTextContent('该用户已不在当前筛选结果中');
  expect(screen.getByRole('button', { name: '保存用户' })).toBeDisabled();
  fireEvent.click(screen.getByRole('button', { name: '保存用户' }));
  expect(api.updateUser).toHaveBeenCalledTimes(1);
});

test('server-side user filtering sends the query to the list endpoint', async () => {
  render(<UserManagementPage />);
  await screen.findByText('Alice');
  fireEvent.change(screen.getByLabelText('用户名筛选'), { target: { value: 'ali' } });
  fireEvent.change(screen.getByLabelText('用户状态'), { target: { value: 'disabled' } });
  fireEvent.click(screen.getByRole('button', { name: '查询用户' }));

  await waitFor(() => expect(api.fetchUsers).toHaveBeenLastCalledWith({
    page: 0, size: 20, username: 'ali', enabled: false,
  }));
});

test('403 mutation errors stay on the page and do not invalidate the session', async () => {
  api.updateUser.mockRejectedValue({ response: { status: 403 } });
  render(<UserManagementPage />);
  await screen.findByText('Alice');
  fireEvent.click(screen.getByRole('button', { name: '停用 Alice' }));

  expect(await screen.findByRole('alert')).toHaveTextContent('没有权限');
  expect(auth.logout).not.toHaveBeenCalled();
  expect(auth.invalidate).not.toHaveBeenCalled();
});
