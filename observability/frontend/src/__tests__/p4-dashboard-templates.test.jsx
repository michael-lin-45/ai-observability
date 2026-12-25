import React from 'react';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { I18nProvider } from '../i18n/I18nProvider';
import { setActiveLocale } from '../i18n/locale';
import { PERMISSION_CATALOG } from '../security/permissionCatalog';

const templateApi = vi.hoisted(() => ({
  fetchEffectiveDashboard: vi.fn(),
  listDashboardTemplates: vi.fn(),
  fetchDashboardTemplate: vi.fn(),
  createDashboardTemplate: vi.fn(),
  cloneDashboardTemplate: vi.fn(),
  saveDashboardTemplateDraft: vi.fn(),
  importDashboardTemplate: vi.fn(),
  exportDashboardTemplate: vi.fn(),
  previewDashboardTemplate: vi.fn(),
  publishDashboardTemplate: vi.fn(),
  fetchDashboardTemplateVersions: vi.fn(),
  rollbackDashboardTemplate: vi.fn(),
  fetchDashboardTemplateImpact: vi.fn(),
  disableDashboardTemplate: vi.fn(),
  fetchDashboardBindings: vi.fn(),
  upsertDashboardBinding: vi.fn(),
  deleteDashboardBinding: vi.fn(),
  fetchSystemCapabilities: vi.fn(),
}));

const clientApi = vi.hoisted(() => ({
  fetchMetricCatalog: vi.fn(),
  fetchMetricBatch: vi.fn(),
  fetchClockSkewRejections: vi.fn(),
  fetchDisplayConfig: vi.fn(),
  saveDisplayConfig: vi.fn(),
  fetchInsightsReport: vi.fn(),
  fetchInsightSnapshot: vi.fn(),
}));

const securityApi = vi.hoisted(() => ({
  fetchRoles: vi.fn(),
  fetchPermissions: vi.fn(),
  fetchSecuritySystems: vi.fn(),
  createRole: vi.fn(),
  updateRole: vi.fn(),
  deleteRole: vi.fn(),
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
}));

const authState = vi.hoisted(() => ({
  current: {
    user: { id: 10, username: 'abc', readableSystemKeys: ['A', 'B'], systemScopeRevision: 'r1' },
    permissions: ['OBS_DASHBOARD_READ', 'OBS_METRICS_READ'],
    isSuperAdmin: false,
    hasPermission: vi.fn((code) => authState.current.permissions.includes(code)),
    refreshMe: vi.fn(),
  },
}));

const displayConfigState = vi.hoisted(() => ({
  config: null,
  save: vi.fn(),
  reload: vi.fn(),
}));

const appState = vi.hoisted(() => ({
  timeRange: '24h',
  demoMetricTimeRange: '7d',
}));

const scopeMock = vi.hoisted(() => ({
  current: {
    ready: true,
    mode: 'subset',
    systemKey: undefined,
    systemKeys: ['A', 'B'],
    scopeParams: { systemKeys: ['A', 'B'] },
    scopeGeneration: 1,
    validateScope: false,
    expectedSystems: ['A', 'B'],
    expectedAccessRevision: 5,
    expectedRollupRevision: 1,
    selectionInvalidReason: null,
    allowedSystemsForPage: ['A', 'B'],
    isCurrent: () => true,
    scope: {
      isLegacy: false,
      readableSystemKeys: ['A', 'B'],
      systemDisplays: { A: '手机银行 A', B: '信用卡 B' },
      selectSystem: vi.fn(),
      selectSystems: vi.fn(),
      refreshScope: vi.fn(),
    },
  },
}));

vi.mock('../api/dashboardTemplates', () => templateApi);
vi.mock('../api/client', () => clientApi);
vi.mock('../api/security', () => securityApi);
vi.mock('../security/AuthContext', () => ({
  useAuth: () => authState.current,
  useOptionalAuth: () => authState.current,
}));
vi.mock('../context/AppContext', () => ({
  useAppContext: () => ({ state: appState, dispatch: () => {} }),
}));
vi.mock('../pages/display-config/DisplayConfigContext', () => ({
  useDisplayConfig: () => displayConfigState,
}));
vi.mock('../hooks/useScopedQuery', () => ({
  useScopedQuery: () => scopeMock.current,
  fetchWithScopeValidation: (fn) => fn(),
}));

import DashboardPage from '../pages/DashboardPage';
import DashboardTemplateManager from '../pages/display-config/DashboardTemplateManager';
import RoleManagementPage from '../pages/security/RoleManagementPage';
import UserManagementPage from '../pages/security/UserManagementPage';

const CATALOG = [
  { metricId: 'REL-016', displayName: '接口总请求量', dimension: 'D4', semanticType: 'COUNT', displayUnit: '次', status: 'AVAILABLE' },
  { metricId: 'USG-001', displayName: '活跃用户数 UV', dimension: 'D1', semanticType: 'COUNT', displayUnit: '人', status: 'AVAILABLE' },
  { metricId: 'BUS-019', displayName: '信用卡权益查询量', dimension: 'D6', semanticType: 'COUNT', displayUnit: '次', status: 'AVAILABLE' },
];

const CREDIT_DASHBOARD = {
  zones: [
    {
      id: 'Z1',
      kind: 'kpi',
      name: '核心指标',
      nameI18n: { 'zh-CN': '核心指标', 'en-US': 'Core KPIs' },
      color: '#1677ff',
      hidden: false,
      cards: [
        { id: 'card-req', title: '信用卡总请求', primary: { expr: 'REL-016' }, secondary: [] },
        { id: 'card-benefit', title: '权益查询量', primary: { expr: 'BUS-019' }, secondary: [], requiredCapabilities: ['CREDIT_CARD_BENEFITS'] },
      ],
    },
  ],
};

function renderWithI18n(ui) {
  return render(<I18nProvider>{ui}</I18nProvider>);
}

beforeEach(() => {
  vi.clearAllMocks();
  localStorage.clear();
  localStorage.setItem('obs.locale', 'zh-CN');
  setActiveLocale('zh-CN');
  displayConfigState.config = null;
  authState.current = {
    user: { id: 10, username: 'abc', readableSystemKeys: ['A', 'B'], systemScopeRevision: 'r1' },
    permissions: ['OBS_DASHBOARD_READ', 'OBS_METRICS_READ'],
    isSuperAdmin: false,
    hasPermission: vi.fn((code) => authState.current.permissions.includes(code)),
    refreshMe: vi.fn(),
  };
  scopeMock.current.scope.selectSystem = vi.fn();
  scopeMock.current.scope.selectSystems = vi.fn();
  scopeMock.current.scopeGeneration = 1;
  scopeMock.current.expectedSystems = ['A', 'B'];
  scopeMock.current.scopeParams = { systemKeys: ['A', 'B'] };
  scopeMock.current.mode = 'subset';

  clientApi.fetchMetricCatalog.mockResolvedValue(CATALOG);
  clientApi.fetchClockSkewRejections.mockResolvedValue({ count: 0, sourceStatus: 'FRESH' });
  clientApi.fetchMetricBatch.mockResolvedValue({
    'REL-016': { status: 'FRESH', points: [{ timestamp: '2026-12-24T10:00:00Z', value: 1100 }] },
    'BUS-019': { status: 'FRESH', points: [{ timestamp: '2026-12-24T10:00:00Z', value: 88 }] },
    'USG-001': { status: 'FRESH', points: [{ timestamp: '2026-12-24T10:00:00Z', value: 320 }] },
  });
});

afterEach(() => {
  cleanup();
  setActiveLocale('zh-CN');
});

describe('D02 / D03 / D05 / D12: DashboardPage effective template rendering & fallback safety', () => {
  test('D05 & D12: ordinary user with ONLY OBS_DASHBOARD_READ + OBS_METRICS_READ (no display-config/insight perms) renders effective template with zero edit/switch controls', async () => {
    templateApi.fetchEffectiveDashboard.mockResolvedValue({
      templateId: 2,
      templateCode: 'credit-card',
      nameZh: '信用卡驾驶舱',
      nameEn: 'Credit Card Dashboard',
      publishedVersion: 3,
      bindingSourceKind: 'ROLE_DEFAULT',
      bindingSourceDetail: 'ROLE_CREDIT',
      fallbackReason: null,
      adminWarning: null,
      dashboard: CREDIT_DASHBOARD,
      pageCompatible: true,
      cardApplicability: {
        'card-req': { status: 'COMPATIBLE', titleReviewWarning: '自定义标题含业务限定词，请人工复核' },
      },
      appliedSystems: ['A', 'B'],
      accessRevision: 5,
    });

    renderWithI18n(<DashboardPage />);

    expect(await screen.findByTestId('dashboard-template-header')).toBeInTheDocument();
    expect(screen.getByTestId('template-active-name')).toHaveTextContent('信用卡驾驶舱');
    expect(screen.getByTestId('template-active-version')).toHaveTextContent('v3');
    expect(screen.getByTestId('template-binding-source')).toHaveTextContent('角色默认');
    expect(screen.getByTestId('template-applied-scope')).toHaveTextContent('手机银行 A + 信用卡 B');

    // D13: original catalog metric name + scope + title review warning are visible alongside custom title
    expect(await screen.findByText('1100', {}, { timeout: 4000 })).toBeInTheDocument();
    expect(screen.getAllByTestId('metric-card-catalog-name')[0]).toHaveTextContent('接口总请求量');
    expect(screen.getByTestId('card-title-review-warning')).toHaveTextContent('标题待人工复核');

    // D05: ordinary user has ZERO template-edit or switch controls on DashboardPage
    expect(screen.queryByTestId('new-template-btn')).toBeNull();
    expect(screen.queryByTestId('preview-publish-btn')).toBeNull();
    expect(screen.queryByTestId('save-template-draft-btn')).toBeNull();

    // D12: no unauthorized /display-config or /ai/insights requests fired
    expect(clientApi.fetchDisplayConfig).not.toHaveBeenCalled();
    expect(clientApi.saveDisplayConfig).not.toHaveBeenCalled();
    expect(clientApi.fetchInsightsReport).not.toHaveBeenCalled();
    expect(clientApi.fetchInsightSnapshot).not.toHaveBeenCalled();
  });

  test('D12: user with OBS_DASHBOARD_READ but WITHOUT OBS_METRICS_READ does not fire metric batch queries', async () => {
    authState.current.permissions = ['OBS_DASHBOARD_READ'];
    templateApi.fetchEffectiveDashboard.mockResolvedValue({
      templateId: 1,
      templateCode: 'default',
      nameZh: '默认驾驶舱',
      publishedVersion: 1,
      bindingSourceKind: 'SYSTEM_DEFAULT',
      dashboard: CREDIT_DASHBOARD,
      pageCompatible: true,
      appliedSystems: ['A', 'B'],
    });

    renderWithI18n(<DashboardPage />);

    expect(await screen.findByTestId('dashboard-no-metrics-permission-alert')).toBeInTheDocument();
    expect(clientApi.fetchMetricBatch).not.toHaveBeenCalled();
  });

  test('D02: role priority tie conflict fallback renders conflict warning banner', async () => {
    templateApi.fetchEffectiveDashboard.mockResolvedValue({
      templateId: 1,
      templateCode: 'default',
      nameZh: '系统默认驾驶舱',
      publishedVersion: 2,
      bindingSourceKind: 'CONFLICT_FALLBACK',
      fallbackReason: 'ROLE_PRIORITY_CONFLICT',
      adminWarning: '角色 ROLE_A 与 ROLE_B 同为最高优先级 10 但绑定不同模板，已回退至 default',
      dashboard: CREDIT_DASHBOARD,
      pageCompatible: true,
      appliedSystems: ['A', 'B'],
    });

    renderWithI18n(<DashboardPage />);

    expect(await screen.findByTestId('template-binding-source')).toHaveTextContent('冲突回退');
    const alert = screen.getByTestId('template-fallback-alert');
    expect(alert).toHaveTextContent('角色模板优先级冲突');
    expect(alert).toHaveTextContent('ROLE_A');
  });

  test('D03: deactivated template fallback & safe empty fallback on corrupt default render safely without borrowing views', async () => {
    templateApi.fetchEffectiveDashboard.mockResolvedValueOnce({
      templateId: 1,
      templateCode: 'default',
      nameZh: '系统默认驾驶舱',
      publishedVersion: 1,
      bindingSourceKind: 'DISABLED_FALLBACK',
      fallbackReason: 'TEMPLATE_DISABLED',
      dashboard: CREDIT_DASHBOARD,
      pageCompatible: true,
      appliedSystems: ['A', 'B'],
    });

    const { unmount } = renderWithI18n(<DashboardPage />);
    expect(await screen.findByTestId('template-fallback-alert')).toHaveTextContent('原绑定模板已停用');
    unmount();

    // Corrupt default -> SAFE_EMPTY_FALLBACK
    templateApi.fetchEffectiveDashboard.mockResolvedValueOnce({
      templateId: null,
      templateCode: 'default',
      nameZh: '安全空布局',
      publishedVersion: 0,
      bindingSourceKind: 'SAFE_EMPTY_FALLBACK',
      fallbackReason: 'SAFE_EMPTY_FALLBACK',
      adminWarning: 'default 模板负载校验损坏',
      dashboard: { zones: [] },
      pageCompatible: true,
      appliedSystems: ['A', 'B'],
    });

    renderWithI18n(<DashboardPage />);
    expect(await screen.findByTestId('dashboard-safe-empty-layout')).toBeInTheDocument();
    expect(screen.getByTestId('template-fallback-alert')).toHaveTextContent('默认驾驶舱模板异常');
  });
});

describe('D08: Stage-3 capability incompatibility on DashboardPage (no silent scope switch)', () => {
  test('incompatible card disables total, shows badge & explicit narrow action without auto-switching scope', async () => {
    templateApi.fetchEffectiveDashboard.mockResolvedValue({
      templateId: 2,
      templateCode: 'credit-card',
      nameZh: '信用卡驾驶舱',
      publishedVersion: 3,
      bindingSourceKind: 'ROLE_DEFAULT',
      dashboard: CREDIT_DASHBOARD,
      pageCompatible: true,
      cardApplicability: {
        'card-req': { status: 'COMPATIBLE' },
        'card-benefit': {
          status: 'INCOMPATIBLE',
          reason: '手机银行 A 未登记 CREDIT_CARD_BENEFITS 能力',
          requiredCapabilities: ['CREDIT_CARD_BENEFITS'],
          compatibleSystems: ['B'],
          incompatibleSystems: ['A'],
        },
      },
      appliedSystems: ['A', 'B'],
    });

    renderWithI18n(<DashboardPage />);

    // Generic card still renders total 1,100
    expect(await screen.findByText('1100', {}, { timeout: 4000 })).toBeInTheDocument();

    // Incompatible benefit card disables total (88 is NOT rendered) and shows explicit banner
    expect(screen.queryByText('88')).toBeNull();
    const banner = screen.getByTestId('card-applicability-card-benefit');
    expect(banner).toHaveTextContent('当前选择包含不适用系统');
    expect(banner).toHaveTextContent('信用卡 B');

    // Never auto-switched scope!
    expect(scopeMock.current.scope.selectSystem).not.toHaveBeenCalled();

    // Explicit user click narrows scope to B
    fireEvent.click(screen.getByTestId('card-narrow-scope-card-benefit'));
    expect(scopeMock.current.scope.selectSystem).toHaveBeenCalledWith('B');
  });

  test('pageCompatible=false hides incompatible cards and allows temporary generic layout view without changing scope', async () => {
    templateApi.fetchEffectiveDashboard.mockResolvedValue({
      templateId: 2,
      templateCode: 'credit-card',
      nameZh: '信用卡驾驶舱',
      publishedVersion: 3,
      bindingSourceKind: 'USER_OVERRIDE',
      dashboard: CREDIT_DASHBOARD,
      pageCompatible: false,
      pageIncompatibilityReason: '所选系统 A 不具备 CREDIT_CARD_BENEFITS 必选能力',
      requiredCapabilities: ['CREDIT_CARD_BENEFITS'],
      appliedSystems: ['A'],
    });

    renderWithI18n(<DashboardPage />);

    expect(await screen.findByTestId('template-page-incompatible-alert')).toHaveTextContent('当前选择范围不适用于该驾驶舱模板的必选能力');
    // Incompatible business card is hidden
    expect(screen.queryByText('权益查询量')).toBeNull();

    // Click temporary generic layout button
    fireEvent.click(screen.getByTestId('view-generic-layout-btn'));
    expect(await screen.findByTestId('temporary-generic-banner')).toBeInTheDocument();
    expect(await screen.findByText('接口总请求量')).toBeInTheDocument();

    // Scope was NEVER silently modified
    expect(scopeMock.current.scope.selectSystem).not.toHaveBeenCalled();
    expect(scopeMock.current.scope.selectSystems).not.toHaveBeenCalled();
  });
});

describe('D04 / D06 / D09 / D10 / D13: DashboardTemplateManager lifecycle & validation', () => {
  const TEMPLATES = [
    {
      id: 1, code: 'default', nameZh: '系统默认', nameEn: 'Default',
      status: 'PUBLISHED', systemDefault: true, draftRevision: 2, publishedVersion: 2,
      version: 2, boundRoleCount: 3, boundUserCount: 0, requiredCapabilities: [],
    },
    {
      id: 2, code: 'credit-card', nameZh: '信用卡模板', nameEn: 'Credit Card',
      status: 'PUBLISHED', systemDefault: false, draftRevision: 5, publishedVersion: 1,
      version: 5, boundRoleCount: 1, boundUserCount: 2, requiredCapabilities: ['CREDIT_CARD_BENEFITS'],
    },
  ];

  beforeEach(() => {
    authState.current.permissions = [
      'OBS_DISPLAY_CONFIG_READ',
      'OBS_DISPLAY_CONFIG_WRITE',
      'OBS_DASHBOARD_TEMPLATE_PUBLISH',
      'OBS_DASHBOARD_TEMPLATE_ASSIGN',
    ];
    templateApi.listDashboardTemplates.mockResolvedValue(TEMPLATES);
    templateApi.fetchSystemCapabilities.mockResolvedValue([
      { systemKey: 'B', capabilityCode: 'CREDIT_CARD_BENEFITS', capabilityVersion: '1.0', supportStatus: 'SUPPORTED' },
    ]);
    templateApi.fetchDashboardTemplate.mockImplementation(async (id) => ({
      ...(TEMPLATES.find((t) => t.id === id) || TEMPLATES[0]),
      draftPayload: { dashboard: CREDIT_DASHBOARD },
      publishedPayload: { dashboard: CREDIT_DASHBOARD },
    }));
  });

  test('D06 & D13: Stage-1 validation displays card-localized blockers & title review warning and blocks publish', async () => {
    templateApi.saveDashboardTemplateDraft.mockResolvedValue({
      template: { ...TEMPLATES[1], draftRevision: 6 },
      validation: {
        valid: false,
        blockers: [
          { zoneId: 'Z1', cardId: 'card-req', code: 'FIXED_SYSTEM_FORBIDDEN', message: '禁止固化系统键 systemKey=B' },
          { zoneId: 'Z1', cardId: 'card-benefit', code: 'INVALID_DRILL_URL', message: '禁止非法外链 URL' },
          { zoneId: 'Z1', cardId: 'card-benefit', code: 'FORMULA_CYCLE', message: '检测到公式循环引用' },
        ],
        warnings: [
          { zoneId: 'Z1', cardId: 'card-req', code: 'TITLE_REVIEW_REQUIRED', message: '自定义标题含业务限定词，请人工复核' },
        ],
      },
    });

    renderWithI18n(<DashboardTemplateManager catalog={CATALOG} legacyDraft={{ dashboard: CREDIT_DASHBOARD, monitor: { hiddenMetricIds: [] } }} />);

    // Select custom template
    fireEvent.click(await screen.findByTestId('template-item-credit-card'));
    await waitFor(() => expect(templateApi.fetchDashboardTemplate).toHaveBeenCalledWith(2));

    // Save draft triggers Stage-1 validation response
    fireEvent.click(screen.getByTestId('save-template-draft-btn'));

    const blockersBox = await screen.findByTestId('template-validation-blockers');
    expect(blockersBox).toHaveTextContent('Z1');
    expect(blockersBox).toHaveTextContent('card-req');
    expect(blockersBox).toHaveTextContent('FIXED_SYSTEM_FORBIDDEN');
    expect(blockersBox).toHaveTextContent('INVALID_DRILL_URL');
    expect(blockersBox).toHaveTextContent('FORMULA_CYCLE');

    const warningsBox = screen.getByTestId('template-validation-warnings');
    expect(warningsBox).toHaveTextContent('TITLE_REVIEW_REQUIRED');

    // Publish button is disabled while blockers exist
    expect(screen.getByTestId('preview-publish-btn')).toBeDisabled();
  });

  test('D09 & D10: Preview -> Publish 2-step flow, version history rollback, protected default & disable impact', async () => {
    templateApi.previewDashboardTemplate.mockResolvedValue({
      previewId: 'prev-tpl-99',
      draftRevision: 5,
      catalogVersion: 'cat-v10',
      accessRevision: 12,
      affectedRoleCount: 1,
      affectedUserCount: 2,
      blockers: [],
      warnings: [],
      cardChecks: [],
    });
    templateApi.publishDashboardTemplate.mockResolvedValue({ publishedVersion: 2 });
    templateApi.fetchDashboardTemplateVersions.mockResolvedValue([
      { version: 2, publishedBy: 'admin', publishedAt: '2026-12-25T09:00:00Z' },
      { version: 1, publishedBy: 'admin', publishedAt: '2026-12-24T09:00:00Z' },
    ]);
    templateApi.rollbackDashboardTemplate.mockResolvedValue({ publishedVersion: 3 });
    templateApi.fetchDashboardTemplateImpact.mockResolvedValue({
      affectedRoles: [{ roleId: 2, roleCode: 'ROLE_CREDIT' }],
      affectedUsers: [{ userId: 10, username: 'abc' }],
    });
    templateApi.disableDashboardTemplate.mockResolvedValue({ status: 'DISABLED' });

    renderWithI18n(<DashboardTemplateManager catalog={CATALOG} legacyDraft={{ dashboard: CREDIT_DASHBOARD, monitor: { hiddenMetricIds: [] } }} />);

    // Default template is selected first and protected from disable
    expect(await screen.findByTestId('default-protected-badge')).toBeInTheDocument();
    expect(screen.getByTestId('disable-template-btn')).toBeDisabled();

    // Switch to custom template
    fireEvent.click(screen.getByTestId('template-item-credit-card'));
    await waitFor(() => expect(templateApi.fetchDashboardTemplate).toHaveBeenCalledWith(2));
    expect(screen.getByTestId('disable-template-btn')).not.toBeDisabled();

    // Step 1: Preview -> Step 2: Confirm Publish
    fireEvent.click(screen.getByTestId('preview-publish-btn'));
    const publishModal = await screen.findByTestId('template-publish-modal');
    expect(publishModal).toHaveTextContent('prev-tpl-99');
    expect(publishModal).toHaveTextContent('cat-v10');

    fireEvent.click(screen.getByTestId('confirm-publish-btn'));
    await waitFor(() => expect(templateApi.publishDashboardTemplate).toHaveBeenCalledWith(2, expect.objectContaining({
      previewId: 'prev-tpl-99',
      draftRevision: 5,
      expectedPublishedVersion: 1,
      requestId: expect.any(String),
    })));

    // Version history & rollback
    fireEvent.click(screen.getByTestId('template-versions-btn'));
    expect(await screen.findByTestId('template-versions-modal')).toBeInTheDocument();
    fireEvent.click(screen.getByTestId('rollback-v-1'));
    await waitFor(() => expect(templateApi.rollbackDashboardTemplate).toHaveBeenCalledWith(2, expect.objectContaining({
      targetVersion: 1,
      requestId: expect.any(String),
    })));

    // Disable & Impact
    fireEvent.click(screen.getByTestId('disable-template-btn'));
    const disableModal = await screen.findByTestId('template-disable-modal');
    expect(disableModal).toHaveTextContent('ROLE_CREDIT');
    expect(disableModal).toHaveTextContent('abc');
    fireEvent.click(screen.getByTestId('confirm-disable-template-btn'));
    await waitFor(() => expect(templateApi.disableDashboardTemplate).toHaveBeenCalledWith(2, expect.any(Object)));
  });
});

describe('D07 & Binding Governance: Role & User template bindings gated on OBS_DASHBOARD_TEMPLATE_ASSIGN', () => {
  const FULL_PERMS = PERMISSION_CATALOG.map((p) => ({ ...p, name: p.nameZh, description: p.descriptionZh }));
  const PUBLISHED_TEMPLATES = [
    { id: 1, code: 'default', nameZh: '系统默认', nameEn: 'Default', status: 'PUBLISHED', systemDefault: true },
    { id: 2, code: 'credit-card', nameZh: '信用卡模板', nameEn: 'Credit Card', status: 'PUBLISHED', systemDefault: false },
  ];

  beforeEach(() => {
    securityApi.fetchPermissions.mockResolvedValue(FULL_PERMS);
    securityApi.fetchSecuritySystems.mockResolvedValue([
      { systemKey: 'A', displayName: '手机银行 A', status: 'ACTIVE', includedInAll: true },
      { systemKey: 'B', displayName: '信用卡 B', status: 'ACTIVE', includedInAll: true },
    ]);
    securityApi.fetchRoles.mockResolvedValue({
      content: [
        { id: 2, code: 'ROLE_CREDIT', name: '信用卡分析员', systemRole: false, version: 1, accessRevision: 1, permissions: ['OBS_DASHBOARD_READ'], systemKeys: ['B'], userCount: 1, permissionCount: 1 },
      ],
      page: 0, size: 20, totalElements: 1, totalPages: 1,
    });
    securityApi.fetchUsers.mockResolvedValue({
      content: [
        { id: 10, username: 'only_a', displayName: 'Only A', enabled: true, locked: false, version: 1, roles: ['ROLE_A'] },
      ],
      page: 0, size: 20, totalElements: 1, totalPages: 1,
    });
    securityApi.fetchUserEffectiveAccess.mockResolvedValue({
      username: 'only_a',
      enabled: true,
      roles: ['ROLE_A'],
      permissions: ['OBS_DASHBOARD_READ'],
      systemsByPermission: { OBS_DASHBOARD_READ: ['A'] },
      effectivePairs: [],
    });
    templateApi.listDashboardTemplates.mockResolvedValue(PUBLISHED_TEMPLATES);
    templateApi.fetchDashboardBindings.mockResolvedValue({
      roleBindings: [{ roleId: 2, roleCode: 'ROLE_CREDIT', templateId: 2, templateCode: 'credit-card', priority: 10, version: 1 }],
      userBindings: [{ userId: 10, username: 'only_a', templateId: 1, templateCode: 'default', version: 1 }],
    });
    templateApi.upsertDashboardBinding.mockResolvedValue({});
    templateApi.deleteDashboardBinding.mockResolvedValue({});
  });

  test('RoleManagementPage gates template binding on OBS_DASHBOARD_TEMPLATE_ASSIGN and supports explicit unbind', async () => {
    // 1. Actor WITHOUT OBS_DASHBOARD_TEMPLATE_ASSIGN sees read-only binding
    authState.current.permissions = ['OBS_ROLE_READ', 'OBS_ROLE_WRITE'];
    const { unmount } = renderWithI18n(<RoleManagementPage />);
    expect(await screen.findByTestId('role-template-badge-2')).toHaveTextContent('credit-card');
    fireEvent.click(screen.getByRole('button', { name: '编辑权限 ROLE_CREDIT' }));
    expect(await screen.findByTestId('role-template-binding-readonly')).toHaveTextContent('credit-card');
    expect(screen.queryByTestId('role-template-save-btn')).toBeNull();
    unmount();

    // 2. Actor WITH OBS_DASHBOARD_TEMPLATE_ASSIGN can save and explicitly unbind
    authState.current.permissions = ['OBS_ROLE_READ', 'OBS_ROLE_WRITE', 'OBS_DASHBOARD_TEMPLATE_ASSIGN'];
    renderWithI18n(<RoleManagementPage />);
    await screen.findByTestId('role-template-badge-2');
    fireEvent.click(screen.getByRole('button', { name: '编辑权限 ROLE_CREDIT' }));
    expect(await screen.findByTestId('role-template-select')).toBeInTheDocument();

    fireEvent.change(screen.getByTestId('role-template-priority'), { target: { value: '20' } });
    fireEvent.click(screen.getByTestId('role-template-save-btn'));
    await waitFor(() => expect(templateApi.upsertDashboardBinding).toHaveBeenCalledWith('role', 2, {
      templateId: 2,
      priority: 20,
      expectedRevision: 1,
    }));

    fireEvent.click(screen.getByTestId('role-template-unbind-btn'));
    await waitFor(() => expect(templateApi.deleteDashboardBinding).toHaveBeenCalledWith('role', 2));
  });

  test('D07: UserManagementPage displays Stage-2 binding rejection when binding B-only template to A-only user', async () => {
    authState.current.permissions = ['OBS_USER_READ', 'OBS_USER_WRITE', 'OBS_DASHBOARD_TEMPLATE_ASSIGN'];
    templateApi.upsertDashboardBinding.mockRejectedValueOnce({
      response: {
        status: 400,
        data: { message: '目标用户无任何兼容系统满足模板必选能力 CREDIT_CARD_BENEFITS，拒绝绑定' },
      },
    });

    renderWithI18n(<UserManagementPage />);
    expect(await screen.findByTestId('user-template-badge-10')).toHaveTextContent('default');

    fireEvent.click(screen.getByRole('button', { name: /实际生效权限 Only A/ }));
    expect(await screen.findByTestId('user-template-override-section')).toBeInTheDocument();

    fireEvent.change(screen.getByTestId('user-template-select'), { target: { value: '2' } });
    fireEvent.click(screen.getByTestId('user-template-save-btn'));

    expect(await screen.findByRole('alert')).toHaveTextContent('CREDIT_CARD_BENEFITS');

    // Explicit unbind works
    fireEvent.click(screen.getByTestId('user-template-unbind-btn'));
    await waitFor(() => expect(templateApi.deleteDashboardBinding).toHaveBeenCalledWith('user', 10));
  });
});

describe('R6: DashboardPage PARTIAL_COMPATIBLE / totalEnabled=false guard & diagnosis exclusion', () => {
  test('R6: PARTIAL_COMPATIBLE with totalEnabled=false suppresses full total & FULL coverage badge, keeps user scope, and shows compatible-only breakdown', async () => {
    scopeMock.current.expectedSystems = ['A', 'B', 'LAB'];
    scopeMock.current.allowedSystemsForPage = ['A', 'B', 'LAB'];
    scopeMock.current.scope.readableSystemKeys = ['A', 'B', 'LAB'];
    scopeMock.current.scope.systemDisplays = { A: '手机银行 A', B: '信用卡 B', LAB: '实验系统' };
    scopeMock.current.scopeParams = { systemKeys: ['A', 'B', 'LAB'] };

    // Both cards point to REL-016 (total=205 across 3 systems), mimicking Screenshot 08 where benefit card was mis-rendered as 205 (FULL 3/3)
    const dashboardWithPartialCard = {
      zones: [
        {
          id: 'Z1',
          kind: 'kpi',
          name: '核心指标',
          color: '#1677ff',
          hidden: false,
          cards: [
            { id: 'card-req', title: '接口总请求量', primary: { expr: 'REL-016' }, secondary: [] },
            {
              id: 'card-benefit',
              title: '权益查询请求量',
              primary: { expr: 'REL-016' },
              secondary: [],
              requiredCapabilities: ['CREDIT_CARD_BENEFITS'],
            },
          ],
        },
      ],
    };

    templateApi.fetchEffectiveDashboard.mockResolvedValue({
      templateId: 2,
      templateCode: 'credit-card-ops',
      nameZh: '信用卡专项驾驶舱',
      nameEn: 'Credit Card Ops',
      publishedVersion: 1,
      bindingSourceKind: 'ROLE_DEFAULT',
      dashboard: dashboardWithPartialCard,
      pageCompatible: true,
      cardApplicability: {
        'card-req': {
          status: 'COMPATIBLE',
          totalEnabled: true,
          compatibleSystems: ['A', 'B', 'LAB'],
          incompatibleSystems: [],
          unknownSystems: [],
        },
        'card-benefit': {
          status: 'PARTIAL_COMPATIBLE',
          reason: 'NOT_APPLICABLE',
          totalEnabled: false,
          compatibleSystems: ['B'],
          incompatibleSystems: ['A', 'LAB'],
          unknownSystems: [],
        },
      },
      appliedSystems: ['A', 'B', 'LAB'],
      accessRevision: 7,
    });

    clientApi.fetchMetricBatch.mockResolvedValue({
      'REL-016': {
        status: 'FRESH',
        coverage: 'FULL',
        aggregatedValue: 205,
        contributingSystems: ['A', 'B', 'LAB'],
        perSystemValues: {
          A: { value: 120, status: 'FRESH' },
          B: { value: 80, status: 'FRESH' },
          LAB: { value: 5, status: 'FRESH' },
        },
        points: [
          { timestamp: '2026-12-24T10:00:00Z', value: 120, systemKey: 'A' },
          { timestamp: '2026-12-24T10:00:00Z', value: 80, systemKey: 'B' },
          { timestamp: '2026-12-24T10:00:00Z', value: 5, systemKey: 'LAB' },
        ],
      },
    });

    renderWithI18n(<DashboardPage />);

    // 1. card-req still renders full total 205
    expect(await screen.findByText('205', {}, { timeout: 4000 })).toBeInTheDocument();
    // Only ONE card shows 205 — card-benefit MUST NOT render 205!
    expect(screen.getAllByText('205')).toHaveLength(1);

    // 2. card-benefit shows PARTIAL_COMPATIBLE banner with totalEnabled=false & n/N (1/3)
    const banner = await screen.findByTestId('card-applicability-card-benefit');
    expect(banner).toHaveAttribute('data-applicability-status', 'PARTIAL_COMPATIBLE');
    expect(banner).toHaveAttribute('data-total-enabled', 'false');
    expect(screen.getByTestId('card-applicability-badge-card-benefit')).toHaveTextContent('部分系统适用 · 已禁用完整合计 (1/3)');

    // 3. Compatible-only breakdown lists ONLY B (80), NEVER A (120) or LAB (5) as benefit requests!
    const breakdown = screen.getByTestId('card-compatible-breakdown-card-benefit');
    expect(breakdown).toHaveTextContent('适用系统分列（非全量合计）');
    expect(breakdown).toHaveTextContent('信用卡 B');
    expect(breakdown).toHaveTextContent('80');
    expect(breakdown).not.toHaveTextContent('120');
    expect(breakdown).not.toHaveTextContent('205');

    // 4. User's selected scope is NOT altered automatically
    expect(scopeMock.current.scope.selectSystem).not.toHaveBeenCalled();
    expect(scopeMock.current.scope.selectSystems).not.toHaveBeenCalled();

    // 5. Clicking explicit "仅看适用系统" narrows scope ONLY on user action
    fireEvent.click(screen.getByTestId('card-narrow-scope-card-benefit'));
    expect(scopeMock.current.scope.selectSystem).toHaveBeenCalledWith('B');
  });

  test('R6: buildDiagnosisInsight excludes PARTIAL_COMPATIBLE / totalEnabled=false cards from full-scope alarms', async () => {
    const { buildDiagnosisInsight } = await import('../pages/display-config/diagnosisInsight');
    const insight = buildDiagnosisInsight({
      config: {
        dashboard: {
          zones: [
            {
              id: 'Z1',
              kind: 'kpi',
              name: '核心指标',
              hidden: false,
              cards: [
                { id: 'card-err', title: '错误率', primary: { expr: 'REL-005' }, secondary: [] },
              ],
            },
          ],
        },
      },
      samples: {
        'REL-005': { value: 0.5, status: 'FRESH', coverage: 'FULL', serverGoverned: true },
      },
      catalogEntries: [
        {
          metricId: 'REL-005',
          displayName: '错误率',
          direction: 'HIGH_BAD',
          targetStatus: 'ACTIVE',
          warningThreshold: '1%',
          riskThreshold: '5%',
          displayUnit: '%',
        },
      ],
      cardApplicabilityMap: {
        'card-err': { status: 'PARTIAL_COMPATIBLE', totalEnabled: false },
      },
    });
    expect(insight.state).toBe('unjudgable');
    expect(insight.severity).toBe('UNKNOWN');
    expect(insight.rows).toHaveLength(0);
    expect(insight.reasons.TEMPLATE_INCOMPATIBLE).toBe(1);
  });
});
