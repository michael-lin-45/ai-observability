import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, expect, test, vi } from 'vitest';
import { AuthProvider, useAuth } from '../../security/AuthContext';
import { SystemScopeProvider, useSystemScope, ALL_AUTHORIZED } from '../SystemScopeContext';
import client, { fetchSessions } from '../../api/client';

/**
 * L8 共享系统范围（§N.10.1 单元2）状态机契约测试。
 * 走真实 AuthProvider 链（mock /auth/me），钉住：
 * me → normalizeUser → SystemScopeProvider 的完整投影，而不是各自单测拼接。
 */
const api = vi.hoisted(() => ({
  getCsrf: vi.fn(),
  login: vi.fn(),
  me: vi.fn(),
  changePassword: vi.fn(),
  logout: vi.fn(),
}));
vi.mock('../../api/security', () => api);

const ALICE = {
  username: 'alice',
  permissions: ['OBS_DASHBOARD_READ'],
  readableSystemKeys: ['mbank-demo', 'crm'],
  systemScopeRevision: 'rev-1',
};

const BOB = {
  username: 'bob',
  permissions: ['OBS_DASHBOARD_READ'],
  readableSystemKeys: ['crm'],
  systemScopeRevision: 'rev-bob',
};

let lastScope;

/** 探针：暴露 Context 关键字段，并提供驱动按钮 */
function Probe() {
  const authScope = useSystemScope();
  lastScope = authScope;
  const auth = useAuth();
  const [lastSelect, setLastSelect] = React.useState('(none)');
  const runSelect = (key) => setLastSelect(String(authScope.selectSystem(key)));
  return (
    <div>
      <output data-testid="mode">{authScope.mode}</output>
      <output data-testid="selected">{authScope.selectedSystemKey || ''}</output>
      <output data-testid="keys">{(authScope.readableSystemKeys || []).join(',')}</output>
      <output data-testid="generation">{authScope.generation}</output>
      <output data-testid="last-select">{lastSelect}</output>
      <button onClick={() => runSelect('mbank-demo')}>select-mbank</button>
      <button onClick={() => runSelect('crm')}>select-crm</button>
      <button onClick={() => runSelect('not-a-key')}>select-bogus</button>
      <button onClick={() => runSelect(ALL_AUTHORIZED)}>select-all</button>
      <button onClick={() => { void authScope.refreshScope(); }}>refresh-scope</button>
      <button onClick={async () => {
        const next = await authScope.refreshScope();
        setLastSelect(`${authScope.snapshotRef.current.mode}:${next.mode}`);
      }}>refresh-and-read</button>
      <button onClick={() => { void auth.login('bob', 'fixture-password'); }}>auth-login</button>
      <button onClick={() => { void auth.logout(); }}>auth-logout</button>
      <button onClick={() => { void fetchSessions().catch(() => {}); }}>query-forbidden</button>
    </div>
  );
}

function renderScopeChain() {
  return render(
    <MemoryRouter>
      <AuthProvider>
        <SystemScopeProvider>
          <Probe />
        </SystemScopeProvider>
      </AuthProvider>
    </MemoryRouter>,
  );
}

const mode = () => screen.getByTestId('mode').textContent;
const selected = () => screen.getByTestId('selected').textContent;
const keys = () => screen.getByTestId('keys').textContent;
const generation = () => Number(screen.getByTestId('generation').textContent);

beforeEach(() => {
  window.history.replaceState(null, '');
  vi.clearAllMocks();
  api.me.mockReset(); // a failed assertion must not leak queued refresh responses into the next test
  api.getCsrf.mockResolvedValue({ token: 'csrf-fixture', headerName: 'X-XSRF-TOKEN' });
  api.login.mockResolvedValue({});
  api.logout.mockResolvedValue({});
});

test.each([
  ['同一账户仍有授权', ALICE, 'single', 'mbank-demo'],
  ['同一账户的授权已撤回', { ...ALICE, readableSystemKeys: ['crm'], systemScopeRevision: 'rev-2' }, 'selection-required', 'mbank-demo'],
  ['已切换账户，即使新账户可见原系统', { ...BOB, readableSystemKeys: ['mbank-demo', 'crm'] }, 'selection-required', ''],
])('模块重载恢复系统范围：%s', async (_, accountAfterReload, expectedMode, expectedKey) => {
  const entry = { idx: 3, key: 'insight-fixture', usr: { restoreExternalTraceScroll: true } };
  window.history.replaceState(entry, '');
  api.me.mockResolvedValue(ALICE);
  const before = renderScopeChain();
  await screen.findByTestId('mode');
  fireEvent.click(screen.getByRole('button', { name: 'select-mbank' }));
  expect(lastScope.saveScopeForReload()).toBe(true);
  before.unmount();

  api.me.mockResolvedValue(accountAfterReload);
  const reloaded = renderScopeChain();
  expect(await screen.findByTestId('mode')).toHaveTextContent(expectedMode);
  expect(selected()).toBe(expectedKey);
  expect(window.history.state).toEqual(entry);
  fireEvent.click(screen.getByRole('button', { name: 'auth-logout' }));
  await waitFor(() => expect(mode()).toBe('none'));
  api.me.mockResolvedValue(BOB);
  fireEvent.click(screen.getByRole('button', { name: 'auth-login' }));
  await waitFor(() => expect(mode()).toBe('all'));
  reloaded.unmount();

  renderScopeChain();
  expect(await screen.findByTestId('mode')).toHaveTextContent('all');
  expect(selected()).toBe('');
});

test('模块重载的旧提示无法清除时，选择全部系统后再次重载不沿用旧选项', async () => {
  const entry = { idx: 3, key: 'insight-fixture', usr: { restoreExternalTraceScroll: true } };
  window.history.replaceState({ ...entry, obsScopeForReload: { subject: 'alice', systemKey: 'mbank-demo' } }, '');
  api.me.mockResolvedValue(ALICE);
  const replace = vi.spyOn(window.history, 'replaceState').mockImplementationOnce(() => {
    throw new DOMException('History write denied', 'SecurityError');
  });
  try {
    const reloaded = renderScopeChain();
    expect(await screen.findByTestId('mode')).toHaveTextContent('single');
    expect(selected()).toBe('mbank-demo');
    expect(window.history.state.obsScopeForReload).toBeDefined();

    fireEvent.click(screen.getByRole('button', { name: 'select-all' }));
    expect(mode()).toBe('all');
    replace.mockImplementationOnce(() => {
      throw new DOMException('History write denied', 'SecurityError');
    });
    expect(lastScope.saveScopeForReload()).toBe(false);
    expect(lastScope.saveScopeForReload()).toBe(true);
    expect(window.history.state).toEqual(entry);

    reloaded.unmount();
    renderScopeChain();
    expect(await screen.findByTestId('mode')).toHaveTextContent('all');
    expect(selected()).toBe('');
  } finally {
    replace.mockRestore();
  }
});

test('me 携带范围字段：初始化为 all（授权全集），generation 从 1 起', async () => {
  api.me.mockResolvedValue(ALICE);

  renderScopeChain();

  expect(await screen.findByTestId('mode')).toHaveTextContent('all');
  expect(keys()).toBe('mbank-demo,crm');
  expect(selected()).toBe('');
  expect(generation()).toBe(1);
});

test('me 缺范围字段：进入 loading（系统范围尚未就绪），不沿用旧账户范围', async () => {
  api.me.mockResolvedValue({ username: 'legacy-user', permissions: ['OBS_DASHBOARD_READ'] });

  renderScopeChain();

  expect(await screen.findByTestId('mode')).toHaveTextContent('loading');
  expect(keys()).toBe('');
});

test('readableSystemKeys 类型异常（非数组）：fail closed 按"尚未就绪"处理', async () => {
  api.me.mockResolvedValue({ ...ALICE, readableSystemKeys: 'mbank-demo' });

  renderScopeChain();

  expect(await screen.findByTestId('mode')).toHaveTextContent('loading');
});

test('零授权进入 none：不伪装成全集，selectSystem 一律拒绝且不递增 generation', async () => {
  api.me.mockResolvedValue({ ...ALICE, readableSystemKeys: [], systemScopeRevision: 'rev-0' });

  renderScopeChain();
  expect(await screen.findByTestId('mode')).toHaveTextContent('none');
  expect(keys()).toBe('');

  fireEvent.click(screen.getByText('select-all'));
  expect(screen.getByTestId('last-select').textContent).toBe('false');
  expect(mode()).toBe('none');
  expect(generation()).toBe(1);
});

test('selectSystem 仅接受 ALL_AUTHORIZED 或可见 key；真实切换递增 generation，重复选择不递增', async () => {
  api.me.mockResolvedValue(ALICE);

  renderScopeChain();
  expect(await screen.findByTestId('mode')).toHaveTextContent('all');
  expect(generation()).toBe(1);

  // 非法 key 被拒绝
  fireEvent.click(screen.getByText('select-bogus'));
  expect(screen.getByTestId('last-select').textContent).toBe('false');
  expect(mode()).toBe('all');
  expect(generation()).toBe(1);

  // 可见 key：进入 single，generation 递增
  fireEvent.click(screen.getByText('select-mbank'));
  expect(screen.getByTestId('last-select').textContent).toBe('true');
  expect(mode()).toBe('single');
  expect(selected()).toBe('mbank-demo');
  expect(generation()).toBe(2);

  // 重复选择同一系统：幂等，不额外失效
  fireEvent.click(screen.getByText('select-mbank'));
  expect(screen.getByTestId('last-select').textContent).toBe('true');
  expect(mode()).toBe('single');
  expect(generation()).toBe(2);

  // 切回全集
  fireEvent.click(screen.getByText('select-all'));
  expect(screen.getByTestId('last-select').textContent).toBe('true');
  expect(mode()).toBe('all');
  expect(selected()).toBe('');
  expect(generation()).toBe(3);
});

test('切换账号（B13）：彻底重置前账号选择并递增 generation，不继承旧选择', async () => {
  api.me.mockResolvedValueOnce(ALICE).mockResolvedValueOnce(BOB);

  renderScopeChain();
  expect(await screen.findByTestId('mode')).toHaveTextContent('all');

  fireEvent.click(screen.getByText('select-mbank'));
  expect(mode()).toBe('single');
  const generationBeforeSwitch = generation();

  // bob 登录：彻底重置选择，不继承 alice 的 mbank-demo，直接按 bob 自身范围生效
  fireEvent.click(screen.getByText('auth-login'));
  await waitFor(() => expect(keys()).toBe('crm'));
  expect(mode()).toBe('all');
  expect(selected()).toBe('');
  expect(generation()).toBe(generationBeforeSwitch + 1);

  // 可继续显式选择 bob 的可见系统
  fireEvent.click(screen.getByText('select-crm'));
  expect(screen.getByTestId('last-select').textContent).toBe('true');
  expect(mode()).toBe('single');
  expect(selected()).toBe('crm');
  expect(generation()).toBe(generationBeforeSwitch + 2);
});

test('范围 revision 变化（授权集合变化）：选中仍可见保持 single，generation 递增', async () => {
  const ALICE_V2 = {
    ...ALICE,
    readableSystemKeys: ['mbank-demo', 'crm', 'ops'],
    systemScopeRevision: 'rev-2',
  };
  api.me.mockResolvedValueOnce(ALICE).mockResolvedValueOnce(ALICE_V2);

  renderScopeChain();
  expect(await screen.findByTestId('mode')).toHaveTextContent('all');
  fireEvent.click(screen.getByText('select-mbank'));
  expect(mode()).toBe('single');
  const generationBeforeRefresh = generation();

  fireEvent.click(screen.getByText('refresh-scope'));
  await screen.findByText('mbank-demo,crm,ops');
  expect(mode()).toBe('single');
  expect(selected()).toBe('mbank-demo');
  expect(generation()).toBe(generationBeforeRefresh + 1);
});

test('内容相同的重复 me 刷新：identity 不变则 generation 不递增（查询不被无效失效）', async () => {
  api.me.mockResolvedValue(ALICE);

  renderScopeChain();
  expect(await screen.findByTestId('mode')).toHaveTextContent('all');
  expect(generation()).toBe(1);

  fireEvent.click(screen.getByText('refresh-scope'));
  // 确定性等待第二次 me 完成并被消费
  await waitFor(() => expect(api.me).toHaveBeenCalledTimes(2));
  expect(mode()).toBe('all');
  expect(generation()).toBe(1);
});

test('重复同内容me后刷新回调引用稳定，仍读取下一次真实撤权', async () => {
  api.me.mockResolvedValueOnce(ALICE)
    .mockResolvedValueOnce({ ...ALICE, readableSystemKeys: [...ALICE.readableSystemKeys] })
    .mockResolvedValueOnce({ ...ALICE, readableSystemKeys: [], systemScopeRevision: 'rev-none' });
  renderScopeChain();
  expect(await screen.findByTestId('mode')).toHaveTextContent('all');
  const first = lastScope;
  fireEvent.click(screen.getByText('refresh-scope'));
  await waitFor(() => expect(api.me).toHaveBeenCalledTimes(2));
  expect(generation()).toBe(1);
  expect(lastScope.refreshScope).toBe(first.refreshScope);
  fireEvent.click(screen.getByText('refresh-scope'));
  await waitFor(() => expect(mode()).toBe('none'));
  expect(first.snapshotRef.current.mode).toBe('none');
  expect(generation()).toBe(2);
});

test('退出登录：范围清空进入 none，generation 递增使旧代查询失效', async () => {
  api.me.mockResolvedValue(ALICE);

  renderScopeChain();
  expect(await screen.findByTestId('mode')).toHaveTextContent('all');

  fireEvent.click(screen.getByText('auth-logout'));
  expect(await screen.findByText('none')).toBeInTheDocument();
  expect(keys()).toBe('');
  expect(selected()).toBe('');
  expect(generation()).toBe(2);
});

test('刷新 me 在重渲染前就把撤销后的快照交给进行中的查询', async () => {
  api.me.mockResolvedValueOnce(ALICE).mockResolvedValueOnce({
    ...ALICE, readableSystemKeys: ['crm'], systemScopeRevision: 'rev-revoked',
  });
  renderScopeChain();
  expect(await screen.findByTestId('mode')).toHaveTextContent('all');
  fireEvent.click(screen.getByText('select-mbank'));
  fireEvent.click(screen.getByText('refresh-and-read'));
  expect(await screen.findByTestId('last-select')).toHaveTextContent('selection-required:selection-required');
});

test('窗口重新聚焦拉取授权：撤销当前选择后停在 selection-required，不自动扩大', async () => {
  api.me.mockResolvedValueOnce(ALICE).mockResolvedValueOnce({
    ...ALICE, readableSystemKeys: ['crm'], systemScopeRevision: 'rev-revoked',
  });
  renderScopeChain();
  expect(await screen.findByTestId('mode')).toHaveTextContent('all');
  fireEvent.click(screen.getByText('select-mbank'));
  fireEvent(window, new Event('focus'));
  await waitFor(() => expect(mode()).toBe('selection-required'));
  expect(keys()).toBe('crm');
  expect(selected()).toBe('mbank-demo');
});

test('业务查询403刷新me并清空已撤销范围，但不伪装为退出登录', async () => {
  api.me.mockResolvedValueOnce(ALICE).mockResolvedValueOnce({
    ...ALICE, readableSystemKeys: [], systemScopeRevision: 'rev-none',
  });
  const oldAdapter = client.defaults.adapter;
  client.defaults.adapter = async (config) => {
    throw Object.assign(new Error('forbidden'), { config, response: { status: 403, data: { code: 403001 } } });
  };
  try {
    renderScopeChain();
    expect(await screen.findByTestId('mode')).toHaveTextContent('all');
    fireEvent.click(screen.getByText('query-forbidden'));
    await waitFor(() => expect(mode()).toBe('none'));
    expect(keys()).toBe('');
    expect(generation()).toBe(2);
  } finally {
    client.defaults.adapter = oldAdapter;
  }
});

test('计入汇总列表（rollupSystemKeys）变化时递增 generation；显式选中的非汇总系统仍可继续查看（B03）', async () => {
  api.me
    .mockResolvedValueOnce({ ...ALICE, rollupSystemKeys: ['mbank-demo', 'crm'] })
    .mockResolvedValueOnce({ ...ALICE, rollupSystemKeys: ['mbank-demo'] });

  renderScopeChain();
  expect(await screen.findByTestId('mode')).toHaveTextContent('all');
  expect(generation()).toBe(1);

  fireEvent.click(screen.getByText('select-crm'));
  expect(mode()).toBe('single');
  expect(selected()).toBe('crm');
  expect(generation()).toBe(2);

  fireEvent.click(screen.getByText('refresh-scope'));
  await waitFor(() => expect(generation()).toBe(3));
  // B03：crm 仍有授权，移出默认汇总后显式单选仍有效
  expect(mode()).toBe('single');
  expect(selected()).toBe('crm');
});
