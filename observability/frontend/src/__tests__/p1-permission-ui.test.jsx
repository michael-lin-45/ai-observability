import React from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, test, vi } from 'vitest';
import { I18nProvider, useI18n } from '../i18n/I18nProvider';
import {
  EXPECTED_PERMISSION_CODES,
  PERMISSION_CATALOG,
  PERMISSION_GROUPS,
  evaluatePermissionCatalog,
  getPermissionDescription,
  getPermissionLabel,
} from '../security/permissionCatalog';
import {
  REVOCABLE_SOURCE_KINDS,
  canRevokeSource,
  formatShortSourceId,
  formatSourceInstanceBadge,
  formatSourceTag,
  getSourceDisplayLabel,
  getSourceMeta,
  isLegacyManagedSource,
} from '../security/accessSourceCatalog';
import RoleAccessEditor from '../components/security/RoleAccessEditor';
import RoleManagementPage from '../pages/security/RoleManagementPage';
import UserManagementPage from '../pages/security/UserManagementPage';
import { AuthProvider, useAuth } from '../security/AuthContext';

const api = vi.hoisted(() => ({
  getCsrf: vi.fn(),
  login: vi.fn(),
  me: vi.fn(),
  changePassword: vi.fn(),
  logout: vi.fn(),
  fetchRoles: vi.fn(),
  fetchPermissions: vi.fn(),
  fetchSecuritySystems: vi.fn(),
  createRole: vi.fn(),
  updateRole: vi.fn(),
  deleteRole: vi.fn(),
  updateRolePermissions: vi.fn(),
  previewRoleAccess: vi.fn(),
  commitRoleAccess: vi.fn(),
  fetchUsers: vi.fn(),
  createUser: vi.fn(),
  updateUser: vi.fn(),
  updateUserRoles: vi.fn(),
  resetUserPassword: vi.fn(),
  unlockUser: vi.fn(),
  fetchUserEffectiveAccess: vi.fn(),
  grantUserScopePair: vi.fn(),
  revokeUserScopePair: vi.fn(),
  migrateUserLegacyToRole: vi.fn(),
}));

const authState = vi.hoisted(() => ({
  current: {
    hasPermission: vi.fn(),
    permissions: [],
    isSuperAdmin: true,
    logout: vi.fn(),
    invalidate: vi.fn(),
  },
}));

vi.mock('../api/security', () => api);
vi.mock('../security/AuthContext', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    useAuth: () => authState.current,
  };
});

function buildFullCatalog() {
  return PERMISSION_CATALOG.map((entry) => ({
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
}

const SAMPLE_SYSTEMS = [
  { systemKey: 'mbank-a', displayName: '手机银行 A', status: 'ACTIVE', includedInAll: true },
  { systemKey: 'credit-b', displayName: '信用卡 B', status: 'ACTIVE', includedInAll: false },
];

function LocaleSwitchWrapper({ initialLocale = 'zh-CN', children }) {
  return (
    <I18nProvider>
      <LocaleController initialLocale={initialLocale}>{children}</LocaleController>
    </I18nProvider>
  );
}

function LocaleController({ initialLocale, children }) {
  const { locale, setLocale } = useI18n();
  React.useEffect(() => {
    if (locale !== initialLocale) {
      setLocale(initialLocale);
    }
  }, [initialLocale]);
  return (
    <div>
      <button type="button" data-testid="switch-zh" onClick={() => setLocale('zh-CN')}>ZH</button>
      <button type="button" data-testid="switch-en" onClick={() => setLocale('en-US')}>EN</button>
      {children}
    </div>
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  window.localStorage.clear();
  authState.current = {
    hasPermission: vi.fn(() => true),
    permissions: EXPECTED_PERMISSION_CODES,
    isSuperAdmin: true,
    logout: vi.fn(),
    invalidate: vi.fn(),
  };
  api.fetchPermissions.mockResolvedValue(buildFullCatalog());
  api.fetchSecuritySystems.mockResolvedValue(SAMPLE_SYSTEMS);
  api.fetchRoles.mockResolvedValue({
    content: [
      {
        id: 1,
        code: 'SUPER_ADMIN',
        name: '超级管理员',
        description: 'Built-in',
        systemRole: true,
        version: 1,
        accessRevision: 1,
        permissions: EXPECTED_PERMISSION_CODES,
        systemKeys: ['mbank-a', 'credit-b'],
        userCount: 1,
        permissionCount: 28,
      },
      {
        id: 2,
        code: 'OPS_ANALYST',
        name: '运维分析员',
        description: 'Custom role',
        systemRole: false,
        version: 3,
        accessRevision: 5,
        permissions: ['OBS_DASHBOARD_READ', 'OBS_METRICS_READ'],
        systemKeys: ['mbank-a'],
        userCount: 2,
        permissionCount: 2,
      },
    ],
    page: 0,
    size: 20,
    totalElements: 2,
    totalPages: 1,
  });
  api.createRole.mockResolvedValue({ id: 3, code: 'NEW_ROLE' });
  api.previewRoleAccess.mockResolvedValue({
    previewId: 'prev-001',
    roleId: 2,
    roleCode: 'OPS_ANALYST',
    expectedRevision: 5,
    accessRevision: 5,
    affectedUserCount: 2,
    addedPermissions: ['OBS_LOG_READ'],
    removedPermissions: [],
    addedSystems: ['credit-b'],
    removedSystems: [],
    addedPairs: [
      { permissionCode: 'OBS_LOG_READ', systemKey: 'mbank-a' },
      { permissionCode: 'OBS_LOG_READ', systemKey: 'credit-b' },
    ],
    removedPairs: [],
    remainingSources: [],
  });
  api.commitRoleAccess.mockResolvedValue({ id: 2, code: 'OPS_ANALYST', accessRevision: 6 });
});

describe('Topic 87 P1 · Permission Catalog & D11 Bilingual UI', () => {
  test('catalog contains all 26 existing + 2 new template permissions across 5 canonical groups', () => {
    expect(PERMISSION_CATALOG).toHaveLength(28);
    expect(PERMISSION_GROUPS.map((g) => g.key)).toEqual([
      'MONITOR', 'GOVERNANCE', 'CONFIGURATION', 'SECURITY', 'SYSTEM',
    ]);
    expect(EXPECTED_PERMISSION_CODES).toContain('OBS_DASHBOARD_TEMPLATE_PUBLISH');
    expect(EXPECTED_PERMISSION_CODES).toContain('OBS_DASHBOARD_TEMPLATE_ASSIGN');

    const full = evaluatePermissionCatalog(buildFullCatalog());
    expect(full.complete).toBe(true);
    expect(full.hasUnknown).toBe(false);
    expect(full.canSubmit).toBe(true);

    for (const item of PERMISSION_CATALOG) {
      expect(getPermissionLabel(item, 'zh-CN')).toBe(item.nameZh);
      expect(getPermissionLabel(item, 'en-US')).toBe(item.nameEn);
      expect(getPermissionDescription(item, 'zh-CN')).toBe(item.descriptionZh);
      expect(getPermissionDescription(item, 'en-US')).toBe(item.descriptionEn);
    }
  });

  test('D11: switching ZH/EN renders all 28 permissions with readable bilingual labels & descriptions, and technical codes are searchable', async () => {
    const onPermissionsChange = vi.fn();
    render(
      <LocaleSwitchWrapper initialLocale="zh-CN">
        <RoleAccessEditor
          permissions={buildFullCatalog()}
          systems={SAMPLE_SYSTEMS}
          selectedPermissions={[]}
          selectedSystems={[]}
          onPermissionsChange={onPermissionsChange}
          onSystemsChange={vi.fn()}
          actorPermissions={EXPECTED_PERMISSION_CODES}
          isSuperAdmin
        />
      </LocaleSwitchWrapper>,
    );

    // Chinese labels & groups
    expect(screen.getByText('监控与分析')).toBeInTheDocument();
    expect(screen.getByText('监控治理')).toBeInTheDocument();
    expect(screen.getByText('查看总览大屏')).toBeInTheDocument();
    expect(screen.getByText('发布驾驶舱模板')).toBeInTheDocument();
    expect(screen.getByText('分配驾驶舱模板')).toBeInTheDocument();
    expect(screen.getByText('查看测试链路原文')).toBeInTheDocument();

    // Switch to English
    fireEvent.click(screen.getByTestId('switch-en'));
    expect(await screen.findByText('Monitoring')).toBeInTheDocument();
    expect(screen.getByText('Governance')).toBeInTheDocument();
    expect(screen.getByText('View dashboard')).toBeInTheDocument();
    expect(screen.getByText('Publish dashboard templates')).toBeInTheDocument();
    expect(screen.getByText('Assign dashboard templates')).toBeInTheDocument();
    expect(screen.getByText('View raw test traces')).toBeInTheDocument();
    expect(screen.getByText('Excluded from default rollup')).toBeInTheDocument();

    // Search by technical code
    fireEvent.change(screen.getByTestId('permission-search-input'), {
      target: { value: 'OBS_DASHBOARD_TEMPLATE_PUBLISH' },
    });
    expect(screen.getByText('Publish dashboard templates')).toBeInTheDocument();
    expect(screen.queryByText('View dashboard')).not.toBeInTheDocument();
  });

  test('D11: group select-all/deselect-all/indeterminate works and NEVER selects sensitive, explicit-only, or locked permissions', () => {
    function ControlledEditor() {
      const [perms, setPerms] = React.useState(['OBS_DASHBOARD_READ']);
      return (
        <LocaleSwitchWrapper initialLocale="zh-CN">
          <RoleAccessEditor
            permissions={buildFullCatalog()}
            systems={SAMPLE_SYSTEMS}
            selectedPermissions={perms}
            selectedSystems={[]}
            onPermissionsChange={setPerms}
            onSystemsChange={vi.fn()}
            // Non-super-admin actor lacks OBS_INSIGHT_ACTION and OBS_ADMIN_DIAGNOSTICS
            actorPermissions={EXPECTED_PERMISSION_CODES.filter(
              (c) => c !== 'OBS_INSIGHT_ACTION' && c !== 'OBS_ADMIN_DIAGNOSTICS',
            )}
            isSuperAdmin={false}
          />
          <output data-testid="selected-perms">{perms.join(',')}</output>
        </LocaleSwitchWrapper>
      );
    }

    render(<ControlledEditor />);

    // MONITOR starts with 1/6 toggleable selected -> indeterminate
    const monitorSelectAll = screen.getByTestId('group-select-all-MONITOR');
    expect(monitorSelectAll.indeterminate).toBe(true);

    // Locked permission checkbox is disabled
    const insightActionCb = screen.getByLabelText(/执行洞察操作/);
    expect(insightActionCb).toBeDisabled();

    // Click group select-all on MONITOR -> selects all non-locked items, skips locked OBS_INSIGHT_ACTION
    fireEvent.click(monitorSelectAll);
    const afterMonitor = screen.getByTestId('selected-perms').textContent.split(',');
    expect(afterMonitor).toContain('OBS_DASHBOARD_READ');
    expect(afterMonitor).toContain('OBS_METRICS_READ');
    expect(afterMonitor).toContain('OBS_LOG_READ');
    expect(afterMonitor).not.toContain('OBS_INSIGHT_ACTION');

    // Click group select-all on GOVERNANCE -> skips explicit-only OBS_DASHBOARD_TEMPLATE_PUBLISH/ASSIGN
    fireEvent.click(screen.getByTestId('group-select-all-GOVERNANCE'));
    const afterGov = screen.getByTestId('selected-perms').textContent.split(',');
    expect(afterGov).toContain('OBS_ALERT_READ');
    expect(afterGov).not.toContain('OBS_DASHBOARD_TEMPLATE_PUBLISH');
    expect(afterGov).not.toContain('OBS_DASHBOARD_TEMPLATE_ASSIGN');

    // SYSTEM group has OBS_ADMIN_DIAGNOSTICS (locked) + 2 sensitive items -> select-all disabled and cannot select sensitive
    const systemSelectAll = screen.getByTestId('group-select-all-SYSTEM');
    expect(systemSelectAll).toBeDisabled();
    expect(afterGov).not.toContain('OBS_TRACE_RAW_TEST_READ');
    expect(afterGov).not.toContain('OBS_TRACE_RAW_TEST_MANAGE');

    // Deselect all MONITOR
    fireEvent.click(monitorSelectAll);
    const afterDeselect = screen.getByTestId('selected-perms').textContent.split(',').filter(Boolean);
    expect(afterDeselect).not.toContain('OBS_DASHBOARD_READ');
    expect(afterDeselect).not.toContain('OBS_LOG_READ');
    expect(afterDeselect).toContain('OBS_ALERT_READ');
  });

  test('D11: search + Select filtered only toggles visible non-sensitive items without modifying hidden items', () => {
    function ControlledEditor() {
      const [perms, setPerms] = React.useState(['OBS_DASHBOARD_READ']);
      return (
        <LocaleSwitchWrapper initialLocale="zh-CN">
          <RoleAccessEditor
            permissions={buildFullCatalog()}
            systems={SAMPLE_SYSTEMS}
            selectedPermissions={perms}
            selectedSystems={[]}
            onPermissionsChange={setPerms}
            onSystemsChange={vi.fn()}
            actorPermissions={EXPECTED_PERMISSION_CODES}
            isSuperAdmin
          />
          <output data-testid="selected-perms">{perms.join(',')}</output>
        </LocaleSwitchWrapper>
      );
    }

    render(<ControlledEditor />);

    // Search for "日志" -> only OBS_LOG_READ is visible in MONITOR; OBS_DASHBOARD_READ is hidden!
    fireEvent.change(screen.getByTestId('permission-search-input'), {
      target: { value: '日志' },
    });

    const monitorGroup = screen.getByTestId('permission-group-MONITOR');
    expect(within(monitorGroup).getByText('选择筛选结果')).toBeInTheDocument();

    // Toggle select filtered ON -> adds OBS_LOG_READ, keeps hidden OBS_DASHBOARD_READ
    fireEvent.click(screen.getByTestId('group-select-all-MONITOR'));
    expect(screen.getByTestId('selected-perms').textContent.split(',')).toEqual(
      expect.arrayContaining(['OBS_DASHBOARD_READ', 'OBS_LOG_READ']),
    );

    // Toggle select filtered OFF -> removes OBS_LOG_READ, STILL preserves hidden OBS_DASHBOARD_READ!
    fireEvent.click(screen.getByTestId('group-select-all-MONITOR'));
    const finalPerms = screen.getByTestId('selected-perms').textContent.split(',').filter(Boolean);
    expect(finalPerms).toEqual(['OBS_DASHBOARD_READ']);
  });
});

describe('Topic 87 P1 · RoleManagementPage Rectification', () => {
  test('incomplete permission catalog shows error banner and disables create submission (D11)', async () => {
    api.fetchPermissions.mockResolvedValueOnce(buildFullCatalog().slice(0, 5));
    render(
      <LocaleSwitchWrapper initialLocale="zh-CN">
        <RoleManagementPage />
      </LocaleSwitchWrapper>,
    );

    await screen.findByText('OPS_ANALYST');
    fireEvent.click(screen.getByRole('button', { name: '新建角色' }));

    expect(screen.getByTestId('catalog-incomplete-banner')).toHaveTextContent('权限目录加载不完整，禁止提交');
    expect(screen.getByRole('button', { name: '创建角色' })).toBeDisabled();
  });

  test('unknown permission code marks checkbox disabled with warning and blocks submission', async () => {
    api.fetchPermissions.mockResolvedValueOnce([
      ...buildFullCatalog(),
      { code: 'OBS_FUTURE_UNKNOWN', name: 'Future', permissionGroup: 'SYSTEM', displayOrder: 99 },
    ]);
    render(
      <LocaleSwitchWrapper initialLocale="zh-CN">
        <RoleManagementPage />
      </LocaleSwitchWrapper>,
    );

    await screen.findByText('OPS_ANALYST');
    fireEvent.click(screen.getByRole('button', { name: '新建角色' }));

    expect(screen.getByTestId('catalog-unknown-banner')).toHaveTextContent('目录未同步，请刷新');
    expect(screen.getByLabelText(/OBS_FUTURE_UNKNOWN/)).toBeDisabled();
    expect(screen.getByRole('button', { name: '创建角色' })).toBeDisabled();
  });

  test('new role defaults to empty systemKeys: [] and submits selected permissions', async () => {
    render(
      <LocaleSwitchWrapper initialLocale="zh-CN">
        <RoleManagementPage />
      </LocaleSwitchWrapper>,
    );

    await screen.findByText('OPS_ANALYST');
    fireEvent.click(screen.getByRole('button', { name: '新建角色' }));
    fireEvent.change(screen.getByLabelText('角色编码'), { target: { value: 'BRAND_NEW' } });
    fireEvent.change(screen.getByLabelText('角色名称'), { target: { value: '新角色' } });
    fireEvent.click(screen.getByLabelText(/查询应用日志/));
    fireEvent.click(screen.getByRole('button', { name: '创建角色' }));

    await waitFor(() => expect(api.createRole).toHaveBeenCalledWith({
      code: 'BRAND_NEW',
      name: '新角色',
      description: '',
      permissionCodes: ['OBS_LOG_READ'],
      systemKeys: [],
    }));
  });

  test('2-step Preview -> Confirm flow calls access-preview then commitRoleAccess with previewId, expectedRevision, requestId', async () => {
    render(
      <LocaleSwitchWrapper initialLocale="zh-CN">
        <RoleManagementPage />
      </LocaleSwitchWrapper>,
    );

    await screen.findByText('OPS_ANALYST');
    // Authorized systems column renders mbank-a
    expect(screen.getAllByText('mbank-a').length).toBeGreaterThan(0);

    fireEvent.click(screen.getByRole('button', { name: '编辑权限 OPS_ANALYST' }));
    fireEvent.click(screen.getByLabelText(/查询应用日志/));
    fireEvent.click(screen.getByLabelText(/信用卡 B/));

    // Step 1: Preview
    fireEvent.click(screen.getByRole('button', { name: '预览变更' }));
    await waitFor(() => expect(api.previewRoleAccess).toHaveBeenCalledWith(2, {
      permissionCodes: ['OBS_DASHBOARD_READ', 'OBS_METRICS_READ', 'OBS_LOG_READ'],
      systemKeys: ['mbank-a', 'credit-b'],
      expectedRevision: 5,
    }));

    expect(await screen.findByTestId('role-access-preview-summary')).toHaveTextContent('预计影响 2 名用户');

    // Step 2: Confirm & Apply
    fireEvent.click(screen.getByRole('button', { name: '确认提交' }));
    await waitFor(() => expect(api.commitRoleAccess).toHaveBeenCalledWith(2, expect.objectContaining({
      permissionCodes: ['OBS_DASHBOARD_READ', 'OBS_METRICS_READ', 'OBS_LOG_READ'],
      systemKeys: ['mbank-a', 'credit-b'],
      previewId: 'prev-001',
      expectedRevision: 5,
      requestId: expect.any(String),
    })));
  });

  test('409 conflict on commit clears preview and prompts administrator to reload', async () => {
    api.commitRoleAccess.mockRejectedValueOnce({ response: { status: 409 } });
    render(
      <LocaleSwitchWrapper initialLocale="zh-CN">
        <RoleManagementPage />
      </LocaleSwitchWrapper>,
    );

    await screen.findByText('OPS_ANALYST');
    fireEvent.click(screen.getByRole('button', { name: '编辑权限 OPS_ANALYST' }));
    fireEvent.click(screen.getByRole('button', { name: '预览变更' }));
    await screen.findByTestId('role-access-preview-summary');

    fireEvent.click(screen.getByRole('button', { name: '确认提交' }));
    expect(await screen.findByText('数据已被其他管理员修改，请刷新')).toBeInTheDocument();
    expect(screen.queryByTestId('role-access-preview-summary')).not.toBeInTheDocument();
  });
});

describe('Topic 87 P1 · UserManagementPage Effective Access Drawer', () => {
  beforeEach(() => {
    api.fetchUsers.mockResolvedValue({
      content: [
        {
          id: 7,
          username: 'abc',
          displayName: 'ABC User',
          enabled: true,
          locked: false,
          version: 2,
          roles: ['LOG_A', 'METRIC_B'],
        },
      ],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
    });
    api.fetchUserEffectiveAccess.mockResolvedValue({
      userId: 7,
      username: 'abc',
      displayName: 'ABC User',
      enabled: true,
      isSuperAdmin: false,
      accessRevision: 11,
      rollupRevision: 3,
      roles: ['LOG_A', 'METRIC_B'],
      permissions: ['OBS_LOG_READ', 'OBS_METRICS_READ'],
      systemsByPermission: {
        OBS_LOG_READ: ['mbank-a'],
        OBS_METRICS_READ: ['credit-b'],
      },
      rollupSystemsByPermission: {
        OBS_LOG_READ: ['mbank-a'],
        OBS_METRICS_READ: ['credit-b'],
      },
      effectivePairs: [
        {
          permissionCode: 'OBS_LOG_READ',
          systemKey: 'mbank-a',
          sources: [{ sourceKind: 'ROLE', roleId: 10, roleCode: 'LOG_A', status: 'ACTIVE' }],
        },
        {
          permissionCode: 'OBS_METRICS_READ',
          systemKey: 'credit-b',
          sources: [
            { sourceKind: 'ROLE', roleId: 11, roleCode: 'METRIC_B', status: 'ACTIVE' },
            { sourceKind: 'USER_DIRECT', sourceId: 99, status: 'ACTIVE' },
          ],
        },
      ],
      legacyDirectSystems: ['mbank-a'],
      directPairs: [],
    });
    api.grantUserScopePair.mockResolvedValue({});
    api.revokeUserScopePair.mockResolvedValue({});
  });


  test('sixthReview LEGACY_API_DIRECT can be revoked independently', async () => {
    api.fetchUserEffectiveAccess.mockResolvedValue({
      userId: 7, permissionCodes: ['OBS_METRICS_READ'],
      effectivePairs: [{ permissionCode: 'OBS_METRICS_READ', systemKey: 'credit-b',
        sources: ['USER_DIRECT','LEGACY_API_DIRECT'].map(sourceKind => ({ sourceKind, status: 'ACTIVE' })) }],
      legacyDirectSystems: [], directPairs: [],
    });
    render(<LocaleSwitchWrapper initialLocale="zh-CN"><UserManagementPage /></LocaleSwitchWrapper>);
    await screen.findByText('ABC User');
    fireEvent.click(screen.getByRole('button', { name: '实际生效权限 ABC User' }));
    const drawer = within(await screen.findByTestId('effective-access-drawer'));
    await drawer.findByText('LEGACY_API_DIRECT');
    expect(drawer.getByRole('button', {name: '撤销 OBS_METRICS_READ credit-b USER_DIRECT'})).toBeInTheDocument();
    fireEvent.click(drawer.getByRole('button', { name: '撤销 OBS_METRICS_READ credit-b LEGACY_API_DIRECT' }));
    await waitFor(() => expect(api.revokeUserScopePair).toHaveBeenCalledWith(7, {
      permissionCode: 'OBS_METRICS_READ', systemKey: 'credit-b', sourceKind: 'LEGACY_API_DIRECT',
    }));
  });
  test('displays paired (p, s) matrix, provenance sources, legacy indicator, supplemental grant, and revoke (A03/A07)', async () => {
    render(
      <LocaleSwitchWrapper initialLocale="zh-CN">
        <UserManagementPage />
      </LocaleSwitchWrapper>,
    );

    await screen.findByText('ABC User');
    fireEvent.click(screen.getByRole('button', { name: '实际生效权限 ABC User' }));

    const drawer = await screen.findByTestId('effective-access-drawer');
    expect(api.fetchUserEffectiveAccess).toHaveBeenCalledWith(7);
    expect(within(drawer).getByTestId('legacy-direct-grants-indicator')).toHaveTextContent('存在历史兼容直授来源');
    expect(within(drawer).getByText('ROLE:LOG_A')).toBeInTheDocument();
    expect(within(drawer).getByText('ROLE:METRIC_B')).toBeInTheDocument();
    expect(within(drawer).getByText('USER_DIRECT')).toBeInTheDocument();

    // Supplemental grant only offers permissions held by the user
    const permSelect = within(drawer).getByLabelText('已有功能权限');
    const optionValues = Array.from(permSelect.querySelectorAll('option')).map((o) => o.value).filter(Boolean);
    expect(optionValues).toEqual(['OBS_LOG_READ', 'OBS_METRICS_READ']);

    fireEvent.change(permSelect, { target: { value: 'OBS_METRICS_READ' } });
    fireEvent.change(within(drawer).getByLabelText('业务系统'), { target: { value: 'mbank-a' } });
    fireEvent.change(within(drawer).getByLabelText('审批单号'), { target: { value: 'CHG-87' } });
    fireEvent.click(within(drawer).getByRole('button', { name: '添加补授权' }));

    await waitFor(() => expect(api.grantUserScopePair).toHaveBeenCalledWith(7, {
      permissionCode: 'OBS_METRICS_READ',
      systemKey: 'mbank-a',
      approvalRef: 'CHG-87',
    }));

    // Revoke USER_DIRECT source
    fireEvent.click(within(drawer).getByRole('button', { name: '撤销 OBS_METRICS_READ credit-b USER_DIRECT' }));
    await waitFor(() => expect(api.revokeUserScopePair).toHaveBeenCalledWith(7, {
      permissionCode: 'OBS_METRICS_READ',
      systemKey: 'credit-b',
      sourceKind: 'USER_DIRECT',
    }));
  });
});

describe('Topic 87 P1 · AuthContext per-operation effective systems', () => {
  test('exposes effectiveSystemsByPermission, rollupSystemsByPermission, accessRevision, and helpers', async () => {
    api.me.mockResolvedValue({
      username: 'abc',
      permissions: ['OBS_LOG_READ', 'OBS_METRICS_READ'],
      readableSystemKeys: ['mbank-a', 'credit-b'],
      rollupSystemKeys: ['mbank-a'],
      effectiveSystemsByPermission: {
        OBS_LOG_READ: ['mbank-a'],
        OBS_METRICS_READ: ['credit-b'],
      },
      rollupSystemsByPermission: {
        OBS_LOG_READ: ['mbank-a'],
        OBS_METRICS_READ: [],
      },
      accessRevision: 18,
      rollupRevision: 3,
    });

    // Use real AuthContext via importActual for this probe
    const { AuthProvider: RealAuthProvider, useAuth: realUseAuth } = await vi.importActual('../security/AuthContext');
    function AuthProbe() {
      const a = realUseAuth();
      return (
        <div>
          <output data-testid="log-sys">{a.systemsForPermission('OBS_LOG_READ').join(',')}</output>
          <output data-testid="metric-sys">{a.systemsForPermission('OBS_METRICS_READ').join(',')}</output>
          <output data-testid="other-sys">{a.systemsForPermission('OBS_TRACE_READ').join(',')}</output>
          <output data-testid="rollup-metric-sys">{a.rollupSystemsForPermission('OBS_METRICS_READ').join(',')}</output>
          <output data-testid="access-rev">{String(a.accessRevision)}</output>
          <output data-testid="rollup-rev">{String(a.rollupRevision)}</output>
        </div>
      );
    }

    render(
      <MemoryRouter>
        <RealAuthProvider>
          <AuthProbe />
        </RealAuthProvider>
      </MemoryRouter>,
    );

    expect(await screen.findByTestId('log-sys')).toHaveTextContent('mbank-a');
    expect(screen.getByTestId('metric-sys')).toHaveTextContent('credit-b');
    // Missing permission in map returns empty array (not fallback to readableSystemKeys)
    expect(screen.getByTestId('other-sys')).toHaveTextContent('');
    expect(screen.getByTestId('rollup-metric-sys')).toHaveTextContent('');
    expect(screen.getByTestId('access-rev')).toHaveTextContent('18');
    expect(screen.getByTestId('rollup-rev')).toHaveTextContent('3');
  });
});

describe('Topic 87 Round 7 · Pillar P Access Source Catalog & Capability UI', () => {
  const baseUser = {
    id: 7,
    username: 'abc',
    displayName: 'ABC User',
    enabled: true,
    locked: false,
    version: 2,
    roles: ['OPS_ANALYST'],
  };

  beforeEach(() => {
    api.fetchUserEffectiveAccess.mockReset();
    api.revokeUserScopePair.mockReset();
    api.fetchUsers.mockResolvedValue({
      content: [baseUser],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
    });
    api.revokeUserScopePair.mockResolvedValue({});
  });

  test('accessSourceCatalog exposes unified metadata, revocability priority, and legacy detection', () => {
    expect(Array.from(REVOCABLE_SOURCE_KINDS)).toEqual(
      expect.arrayContaining(['USER_DIRECT', 'LEGACY_COMPAT', 'LEGACY_API_DIRECT']),
    );
    expect(REVOCABLE_SOURCE_KINDS.size).toBe(3);

    expect(getSourceMeta('ROLE', 'zh-CN')).toMatchObject({ color: 'blue', label: '角色授权', revocableByKind: false });
    expect(getSourceMeta('ROLE', 'en-US')).toMatchObject({ color: 'blue', label: 'Role grant', revocableByKind: false });
    expect(getSourceMeta('USER_DIRECT', 'zh-CN')).toMatchObject({ color: 'purple', label: '用户直授', revocableByKind: true });
    expect(getSourceMeta('USER_DIRECT', 'en-US')).toMatchObject({ color: 'purple', label: 'User direct grant', revocableByKind: true });
    expect(getSourceMeta('LEGACY_COMPAT', 'zh-CN')).toMatchObject({ color: 'orange', label: '历史迁移兼容', revocableByKind: true });
    expect(getSourceMeta('LEGACY_COMPAT', 'en-US')).toMatchObject({ color: 'orange', label: 'Migrated legacy grant', revocableByKind: true });
    expect(getSourceMeta('LEGACY_API_DIRECT', 'zh-CN')).toMatchObject({ color: 'volcano', label: '旧接口兼容直授', revocableByKind: true });
    expect(getSourceMeta('LEGACY_API_DIRECT', 'en-US')).toMatchObject({ color: 'volcano', label: 'Legacy API direct grant', revocableByKind: true });
    expect(getSourceMeta('LEGACY_UNMIGRATED', 'zh-CN')).toMatchObject({ color: 'gold', label: '未迁移历史授权', revocableByKind: false });
    expect(getSourceMeta('LEGACY_UNMIGRATED', 'en-US')).toMatchObject({ color: 'gold', label: 'Unmigrated legacy grant', revocableByKind: false });
    expect(getSourceMeta('SUPER_ADMIN', 'zh-CN')).toMatchObject({ color: 'gold', label: '超级管理员', revocableByKind: false });
    expect(getSourceMeta('UNKNOWN_KIND', 'zh-CN')).toMatchObject({ color: 'default', label: '未知来源', revocableByKind: false });
    expect(getSourceMeta(undefined, 'en-US')).toMatchObject({ kind: 'UNKNOWN', color: 'default', label: 'Unknown source', revocableByKind: false });

    expect(formatSourceTag({ sourceKind: 'ROLE', roleCode: 'OPS_ANALYST' })).toBe('ROLE:OPS_ANALYST');
    expect(getSourceDisplayLabel({ sourceKind: 'ROLE', roleCode: 'OPS_ANALYST' }, 'zh-CN')).toBe('角色授权（OPS_ANALYST）');
    expect(getSourceDisplayLabel({ sourceKind: 'ROLE', roleCode: 'OPS_ANALYST' }, 'en-US')).toBe('Role grant (OPS_ANALYST)');

    expect(canRevokeSource({ sourceKind: 'LEGACY_API_DIRECT' }, true)).toBe(true);
    expect(canRevokeSource({ sourceKind: 'LEGACY_API_DIRECT', revocable: false }, true)).toBe(false);
    expect(canRevokeSource({ sourceKind: 'LEGACY_API_DIRECT', revocable: true }, false)).toBe(false);
    expect(canRevokeSource({ sourceKind: 'ROLE', revocable: true }, true)).toBe(false);
    expect(canRevokeSource({ sourceKind: 'LEGACY_UNMIGRATED', revocable: true }, true)).toBe(false);
    expect(canRevokeSource({ sourceKind: 'SUPER_ADMIN', revocable: true }, true)).toBe(false);
    expect(canRevokeSource({ sourceKind: 'UNKNOWN_KIND', revocable: true }, true)).toBe(false);

    expect(isLegacyManagedSource({ sourceKind: 'LEGACY_COMPAT' })).toBe(true);
    expect(isLegacyManagedSource({ sourceKind: 'LEGACY_API_DIRECT' })).toBe(true);
    expect(isLegacyManagedSource({ sourceKind: 'LEGACY_UNMIGRATED' })).toBe(true);
    expect(isLegacyManagedSource({ sourceKind: 'USER_DIRECT' })).toBe(false);
    expect(isLegacyManagedSource({ sourceKind: 'ROLE' })).toBe(false);
  });

  test('bilingual labels and independent revoke of LEGACY_API_DIRECT and USER_DIRECT (revoke one keeps other, revoke last clears)', async () => {
    api.fetchUserEffectiveAccess
      .mockResolvedValueOnce({
        userId: 7,
        username: 'abc',
        permissions: ['OBS_METRICS_READ'],
        effectivePairs: [
          {
            permissionCode: 'OBS_METRICS_READ',
            systemKey: 'credit-b',
            sources: [
              { sourceKind: 'USER_DIRECT', status: 'ACTIVE', revocable: true },
              { sourceKind: 'LEGACY_API_DIRECT', status: 'ACTIVE', revocable: true },
            ],
          },
        ],
        legacyDirectSystems: [],
      })
      .mockResolvedValueOnce({
        userId: 7,
        username: 'abc',
        permissions: ['OBS_METRICS_READ'],
        effectivePairs: [
          {
            permissionCode: 'OBS_METRICS_READ',
            systemKey: 'credit-b',
            sources: [{ sourceKind: 'USER_DIRECT', status: 'ACTIVE', revocable: true }],
          },
        ],
        legacyDirectSystems: [],
      })
      .mockResolvedValueOnce({
        userId: 7,
        username: 'abc',
        permissions: ['OBS_METRICS_READ'],
        effectivePairs: [],
        legacyDirectSystems: [],
      });

    render(
      <LocaleSwitchWrapper initialLocale="zh-CN">
        <UserManagementPage />
      </LocaleSwitchWrapper>,
    );

    await screen.findByText('ABC User');
    fireEvent.click(screen.getByRole('button', { name: '实际生效权限 ABC User' }));
    const drawer = within(await screen.findByTestId('effective-access-drawer'));

    expect(await drawer.findByText('旧接口兼容直授')).toBeInTheDocument();
    expect(drawer.getByText('用户直授')).toBeInTheDocument();
    expect(drawer.getByTestId('legacy-direct-grants-indicator')).toBeInTheDocument();

    // Switch to English and verify bilingual labels
    fireEvent.click(screen.getByTestId('switch-en'));
    expect(await drawer.findByText('Legacy API direct grant')).toBeInTheDocument();
    expect(drawer.getByText('User direct grant')).toBeInTheDocument();

    // Revoke LEGACY_API_DIRECT first -> USER_DIRECT remains
    fireEvent.click(drawer.getByRole('button', { name: 'Revoke OBS_METRICS_READ credit-b LEGACY_API_DIRECT' }));
    await waitFor(() => expect(api.revokeUserScopePair).toHaveBeenCalledWith(7, {
      permissionCode: 'OBS_METRICS_READ',
      systemKey: 'credit-b',
      sourceKind: 'LEGACY_API_DIRECT',
    }));
    await waitFor(() => expect(drawer.queryByText('LEGACY_API_DIRECT')).not.toBeInTheDocument());
    expect(drawer.getByText('USER_DIRECT')).toBeInTheDocument();
    expect(drawer.getByTestId('scope-mutation-notice')).toBeInTheDocument();

    // Revoke last remaining USER_DIRECT -> empty effective pairs
    fireEvent.click(drawer.getByRole('button', { name: 'Revoke OBS_METRICS_READ credit-b USER_DIRECT' }));
    await waitFor(() => expect(api.revokeUserScopePair).toHaveBeenCalledWith(7, {
      permissionCode: 'OBS_METRICS_READ',
      systemKey: 'credit-b',
      sourceKind: 'USER_DIRECT',
    }));
    expect(await drawer.findByText('No effective (permission, system) pairs')).toBeInTheDocument();
  });

  test('non-revocable sources, server revocable:false, and users without OBS_ROLE_WRITE render ZERO revoke buttons', async () => {
    api.fetchUserEffectiveAccess.mockResolvedValue({
      userId: 7,
      username: 'abc',
      permissions: ['OBS_METRICS_READ'],
      effectivePairs: [
        {
          permissionCode: 'OBS_METRICS_READ',
          systemKey: 'credit-b',
          sources: [
            { sourceKind: 'ROLE', roleCode: 'METRIC_B', status: 'ACTIVE' },
            { sourceKind: 'SUPER_ADMIN', status: 'ACTIVE' },
            { sourceKind: 'LEGACY_UNMIGRATED', status: 'ACTIVE' },
            { sourceKind: 'UNKNOWN_KIND', status: 'ACTIVE' },
            { sourceKind: 'USER_DIRECT', status: 'ACTIVE', revocable: false },
            { sourceKind: 'LEGACY_COMPAT', status: 'ACTIVE', revocable: false },
          ],
        },
      ],
      legacyDirectSystems: [],
    });

    const { unmount } = render(
      <LocaleSwitchWrapper initialLocale="zh-CN">
        <UserManagementPage />
      </LocaleSwitchWrapper>,
    );

    await screen.findByText('ABC User');
    fireEvent.click(screen.getByRole('button', { name: '实际生效权限 ABC User' }));
    const drawer = within(await screen.findByTestId('effective-access-drawer'));
    await drawer.findByText('未迁移历史授权');
    expect(drawer.queryAllByRole('button', { name: /^撤销 / })).toHaveLength(0);
    unmount();

    // Now test user with OBS_USER_WRITE=true but OBS_ROLE_WRITE=false -> still ZERO revoke buttons even for revocable sources
    authState.current = {
      ...authState.current,
      hasPermission: vi.fn((perm) => perm === 'OBS_USER_WRITE'),
    };
    api.fetchUserEffectiveAccess.mockResolvedValue({
      userId: 7,
      username: 'abc',
      permissions: ['OBS_METRICS_READ'],
      effectivePairs: [
        {
          permissionCode: 'OBS_METRICS_READ',
          systemKey: 'credit-b',
          sources: [
            { sourceKind: 'USER_DIRECT', status: 'ACTIVE', revocable: true },
            { sourceKind: 'LEGACY_API_DIRECT', status: 'ACTIVE', revocable: true },
          ],
        },
      ],
      legacyDirectSystems: [],
    });

    render(
      <LocaleSwitchWrapper initialLocale="zh-CN">
        <UserManagementPage />
      </LocaleSwitchWrapper>,
    );

    await screen.findByText('ABC User');
    fireEvent.click(screen.getByRole('button', { name: '实际生效权限 ABC User' }));
    const roDrawer = within(await screen.findByTestId('effective-access-drawer'));
    await roDrawer.findByText('LEGACY_API_DIRECT');
    expect(roDrawer.queryAllByRole('button', { name: /^撤销 / })).toHaveLength(0);
    expect(roDrawer.queryByTestId('supplemental-grant-form')).not.toBeInTheDocument();
  });

  test('HTTP 409 SCOPE_SOURCE_AMBIGUOUS conflict shows bilingual warning and auto-refreshes sources', async () => {
    api.fetchUserEffectiveAccess.mockResolvedValue({
      userId: 7,
      username: 'abc',
      permissions: ['OBS_METRICS_READ'],
      effectivePairs: [
        {
          permissionCode: 'OBS_METRICS_READ',
          systemKey: 'credit-b',
          sources: [{ sourceKind: 'LEGACY_API_DIRECT', status: 'ACTIVE', revocable: true }],
        },
      ],
      legacyDirectSystems: [],
    });
    api.revokeUserScopePair.mockRejectedValueOnce({
      response: {
        status: 409,
        data: { code: 'SCOPE_SOURCE_AMBIGUOUS', message: 'SCOPE_SOURCE_AMBIGUOUS' },
      },
    });

    render(
      <LocaleSwitchWrapper initialLocale="zh-CN">
        <UserManagementPage />
      </LocaleSwitchWrapper>,
    );

    await screen.findByText('ABC User');
    fireEvent.click(screen.getByRole('button', { name: '实际生效权限 ABC User' }));
    const drawer = within(await screen.findByTestId('effective-access-drawer'));
    await drawer.findByText('LEGACY_API_DIRECT');
    expect(api.fetchUserEffectiveAccess).toHaveBeenCalledTimes(1);

    fireEvent.click(drawer.getByRole('button', { name: '撤销 OBS_METRICS_READ credit-b LEGACY_API_DIRECT' }));
    const conflictAlert = await drawer.findByTestId('scope-conflict-alert');
    expect(conflictAlert).toHaveTextContent('该权限存在多个生效来源或状态已变更，已自动刷新最新来源，请按具体来源重试撤销。');
    await waitFor(() => expect(api.fetchUserEffectiveAccess).toHaveBeenCalledTimes(2));

    // Verify English conflict warning too
    api.revokeUserScopePair.mockRejectedValueOnce({
      status: 409,
      message: 'SCOPE_SOURCE_AMBIGUOUS',
    });
    fireEvent.click(screen.getByTestId('switch-en'));
    fireEvent.click(await drawer.findByRole('button', { name: 'Revoke OBS_METRICS_READ credit-b LEGACY_API_DIRECT' }));
    expect(await drawer.findByTestId('scope-conflict-alert')).toHaveTextContent(
      'Multiple active sources or state changed; refreshed latest sources, please retry revoking a specific source.',
    );
    await waitFor(() => expect(api.fetchUserEffectiveAccess).toHaveBeenCalledTimes(3));
  });

  test('multi-permission on same system revokes exact (permissionCode, systemKey, sourceKind) and sends sourceId when duplicated', async () => {
    api.fetchUserEffectiveAccess.mockResolvedValue({
      userId: 7,
      username: 'abc',
      permissions: ['OBS_LOG_READ', 'OBS_METRICS_READ'],
      effectivePairs: [
        {
          permissionCode: 'OBS_LOG_READ',
          systemKey: 'sys-a',
          sources: [
            { sourceKind: 'LEGACY_API_DIRECT', sourceId: 101, status: 'ACTIVE', revocable: true },
          ],
        },
        {
          permissionCode: 'OBS_METRICS_READ',
          systemKey: 'sys-a',
          sources: [
            { sourceKind: 'USER_DIRECT', sourceId: 201, status: 'ACTIVE', revocable: true },
            { sourceKind: 'USER_DIRECT', sourceId: 202, status: 'ACTIVE', revocable: true },
          ],
        },
      ],
      legacyDirectSystems: [],
    });

    render(
      <LocaleSwitchWrapper initialLocale="zh-CN">
        <UserManagementPage />
      </LocaleSwitchWrapper>,
    );

    await screen.findByText('ABC User');
    fireEvent.click(screen.getByRole('button', { name: '实际生效权限 ABC User' }));
    const drawer = within(await screen.findByTestId('effective-access-drawer'));
    await drawer.findByText('OBS_LOG_READ');

    // Unique sourceKind on OBS_LOG_READ row -> exact payload without forcing sourceId
    fireEvent.click(drawer.getByRole('button', { name: '撤销 OBS_LOG_READ sys-a LEGACY_API_DIRECT' }));
    await waitFor(() => expect(api.revokeUserScopePair).toHaveBeenCalledWith(7, {
      permissionCode: 'OBS_LOG_READ',
      systemKey: 'sys-a',
      sourceKind: 'LEGACY_API_DIRECT',
    }));

    // Sibling OBS_METRICS_READ row has two USER_DIRECT sources -> includes sourceId
    const metricRevokeButtons = drawer.getAllByRole('button', { name: '撤销 OBS_METRICS_READ sys-a USER_DIRECT' });
    expect(metricRevokeButtons).toHaveLength(2);
    fireEvent.click(metricRevokeButtons[1]);
    await waitFor(() => expect(api.revokeUserScopePair).toHaveBeenCalledWith(7, {
      permissionCode: 'OBS_METRICS_READ',
      systemKey: 'sys-a',
      sourceKind: 'USER_DIRECT',
      sourceId: 202,
    }));
  });
});

describe('Topic 87 Round 8 · Multi-Instance Source Provenance & Independent Revoke', () => {
  const baseUser = {
    id: 7,
    username: 'abc',
    displayName: 'ABC User',
    enabled: true,
    locked: false,
    version: 2,
    roles: ['ROLE_A', 'ROLE_B'],
  };

  beforeEach(() => {
    api.fetchUserEffectiveAccess.mockReset();
    api.revokeUserScopePair.mockReset();
    api.fetchUsers.mockResolvedValue({
      content: [baseUser],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
    });
    api.revokeUserScopePair.mockResolvedValue({});
  });

  test('formatSourceInstanceBadge surfaces provenance only when sameKindCount > 1', () => {
    expect(formatShortSourceId('mig:batch-1:legacy:41')).toBe('legacy:41');
    expect(formatShortSourceId('hist-legacy:7:sys-a:99')).toBe('sys-a:99');
    expect(formatShortSourceId('mig-local:batch-2:legacy:12')).toBe('legacy:12');

    const srcA = {
      sourceKind: 'LEGACY_COMPAT',
      sourceId: 'mig:batch-1:legacy:41',
      sourceRoleId: 10,
      sourceRoleCode: 'ROLE_A',
      revocable: true,
    };
    expect(formatSourceTag(srcA)).toBe('LEGACY_COMPAT');
    expect(formatSourceInstanceBadge(srcA, 1, 'zh-CN')).toBe('');
    expect(formatSourceInstanceBadge(srcA, 2, 'zh-CN')).toBe('ROLE_A · legacy:41');
    expect(formatSourceInstanceBadge({ sourceKind: 'LEGACY_COMPAT', sourceRoleId: 12, sourceId: 'mig:b1:legacy:5' }, 2, 'zh-CN')).toBe('角色 #12 · legacy:5');
    expect(formatSourceInstanceBadge({ sourceKind: 'LEGACY_COMPAT', sourceRoleId: 12, sourceId: 'mig:b1:legacy:5' }, 2, 'en-US')).toBe('Role #12 · legacy:5');
  });

  test('distinguishes two migrated LEGACY_COMPAT instances (ROLE_A & ROLE_B) in zh-CN/en-US and revokes each by exact sourceId', async () => {
    const srcA = {
      sourceKind: 'LEGACY_COMPAT',
      sourceId: 'mig:batch-r8:legacy:101',
      sourceRoleId: 10,
      sourceRoleCode: 'ROLE_A',
      status: 'ACTIVE',
      revocable: true,
    };
    const srcB = {
      sourceKind: 'LEGACY_COMPAT',
      sourceId: 'mig:batch-r8:legacy:202',
      sourceRoleId: 20,
      sourceRoleCode: 'ROLE_B',
      status: 'ACTIVE',
      revocable: true,
    };

    api.fetchUserEffectiveAccess
      .mockResolvedValueOnce({
        userId: 7,
        username: 'abc',
        permissions: ['OBS_METRICS_READ'],
        effectivePairs: [
          {
            permissionCode: 'OBS_METRICS_READ',
            systemKey: 'credit-b',
            sources: [srcA, srcB],
          },
        ],
        legacyDirectSystems: [],
      })
      .mockResolvedValueOnce({
        userId: 7,
        username: 'abc',
        permissions: ['OBS_METRICS_READ'],
        effectivePairs: [
          {
            permissionCode: 'OBS_METRICS_READ',
            systemKey: 'credit-b',
            sources: [srcB],
          },
        ],
        legacyDirectSystems: [],
      })
      .mockResolvedValueOnce({
        userId: 7,
        username: 'abc',
        permissions: ['OBS_METRICS_READ'],
        effectivePairs: [],
        legacyDirectSystems: [],
      });

    render(
      <LocaleSwitchWrapper initialLocale="zh-CN">
        <UserManagementPage />
      </LocaleSwitchWrapper>,
    );

    await screen.findByText('ABC User');
    fireEvent.click(screen.getByRole('button', { name: '实际生效权限 ABC User' }));
    const drawer = within(await screen.findByTestId('effective-access-drawer'));

    // Both instances visibly distinguished in zh-CN
    const badgesZh = await drawer.findAllByTestId('source-instance-badge');
    expect(badgesZh.map((el) => el.textContent)).toEqual([
      'ROLE_A · legacy:101',
      'ROLE_B · legacy:202',
    ]);
    expect(drawer.getByRole('button', { name: '撤销 OBS_METRICS_READ credit-b LEGACY_COMPAT ROLE_A' })).toBeInTheDocument();
    expect(drawer.getByRole('button', { name: '撤销 OBS_METRICS_READ credit-b LEGACY_COMPAT ROLE_B' })).toBeInTheDocument();

    // Switch to en-US and verify both instances remain distinguished
    fireEvent.click(screen.getByTestId('switch-en'));
    expect(await drawer.findByRole('button', { name: 'Revoke OBS_METRICS_READ credit-b LEGACY_COMPAT ROLE_A' })).toBeInTheDocument();
    expect(drawer.getByRole('button', { name: 'Revoke OBS_METRICS_READ credit-b LEGACY_COMPAT ROLE_B' })).toBeInTheDocument();

    // Revoke Instance 1 (ROLE_A) -> forwards exact sourceId and keeps Instance 2 (ROLE_B) alive
    fireEvent.click(drawer.getByRole('button', { name: 'Revoke OBS_METRICS_READ credit-b LEGACY_COMPAT ROLE_A' }));
    await waitFor(() => expect(api.revokeUserScopePair).toHaveBeenCalledWith(7, {
      permissionCode: 'OBS_METRICS_READ',
      systemKey: 'credit-b',
      sourceKind: 'LEGACY_COMPAT',
      sourceId: 'mig:batch-r8:legacy:101',
    }));
    await waitFor(() => expect(drawer.queryAllByTestId('source-instance-badge')).toHaveLength(0));
    expect(drawer.getByText('LEGACY_COMPAT')).toBeInTheDocument();

    // Switch back to zh-CN and revoke Instance 2 (ROLE_B) -> single-instance aria-label preserved AND real string sourceId still forwarded
    fireEvent.click(screen.getByTestId('switch-zh'));
    fireEvent.click(await drawer.findByRole('button', { name: '撤销 OBS_METRICS_READ credit-b LEGACY_COMPAT' }));
    await waitFor(() => expect(api.revokeUserScopePair).toHaveBeenCalledWith(7, {
      permissionCode: 'OBS_METRICS_READ',
      systemKey: 'credit-b',
      sourceKind: 'LEGACY_COMPAT',
      sourceId: 'mig:batch-r8:legacy:202',
    }));
    expect(await drawer.findByText('暂无生效授权对')).toBeInTheDocument();
  });
});
