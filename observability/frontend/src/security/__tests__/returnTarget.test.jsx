import React from 'react';
import { render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { beforeEach, describe, expect, test, vi } from 'vitest';
import { AuthProvider } from '../AuthContext';
import RequireAuth from '../RequireAuth';
import { sanitizeReturnTarget } from '../permissionModel';

/**
 * T5-D（设计 72 §N.10.1 规则6）：安全返回路径不能继续只取 pathname 丢身份，
 * 须增加受控 query 白名单（N.7.1 允许的 sessionId/systemKey/producer/restoreSessionId 等），
 * 同时不放开现有拒绝外部/编码跳转的安全规则。
 */

const api = vi.hoisted(() => ({ me: vi.fn(), getCsrf: vi.fn(), login: vi.fn(), changePassword: vi.fn(), logout: vi.fn() }));
vi.mock('../../api/security', () => api);

describe('sanitizeReturnTarget 受控 query 白名单', () => {
  test('保留白名单身份 query，丢弃其余参数', () => {
    const result = sanitizeReturnTarget('/session?restoreSessionId=s1&systemKey=crm&producer=pa&evil=1&redirect=https://evil.com', '/', '/dashboard');
    const [path, query] = result.split('?');
    expect(path).toBe('/session');
    expect(Object.fromEntries(new URLSearchParams(query))).toEqual({
      restoreSessionId: 's1', systemKey: 'crm', producer: 'pa',
    });
  });

  test('N.7.1 全部允许键都被保留（固定顺序输出，缺省键不出现）', () => {
    expect(
      sanitizeReturnTarget('/trace?traceId=t1&returnTo=session&returnSessionId=s1&returnSystemKey=crm&returnProducer=pa&sessionId=s2', '/', '/dashboard'),
    ).toBe('/trace?sessionId=s2&traceId=t1&returnTo=session&returnSessionId=s1&returnSystemKey=crm&returnProducer=pa');
  });

  test('值含反斜杠的键被丢弃，合法键保留', () => {
    expect(
      sanitizeReturnTarget('/session?systemKey=a\\b&producer=pa', '/', '/dashboard'),
    ).toBe('/session?producer=pa');
  });

  test('path 部分沿用既有安全规则：协议相对/协议/未知路由均回退', () => {
    expect(sanitizeReturnTarget('//evil.com?systemKey=crm', '/', '/dashboard')).toBe('/dashboard');
    expect(sanitizeReturnTarget('https://evil.com?systemKey=crm', '/', '/dashboard')).toBe('/dashboard');
    expect(sanitizeReturnTarget('/unknown-route?systemKey=crm', '/', '/dashboard')).toBe('/dashboard');
  });

  test('无 query 返回纯路径，空值键不输出', () => {
    expect(sanitizeReturnTarget('/session', '/', '/dashboard')).toBe('/session');
    expect(sanitizeReturnTarget('/session?systemKey=&producer=', '/', '/dashboard')).toBe('/session');
  });
});

describe('RequireAuth 登录跳转保留白名单身份 query', () => {
  function LocationProbe() {
    const location = useLocation();
    return <div data-testid="login-location" data-search={location.search} />;
  }

  beforeEach(() => {
    vi.clearAllMocks();
    api.me.mockRejectedValue({ response: { status: 401 } });
  });

  test('匿名访问带身份的会话深链：returnTo 携带白名单 query，非白名单参数丢弃', async () => {
    render(
      <MemoryRouter initialEntries={['/session?sessionId=s1&systemKey=crm&producer=pa&evil=1']}>
        <AuthProvider>
          <Routes>
            <Route path="/login" element={<LocationProbe />} />
            <Route path="/session" element={<RequireAuth><div data-testid="session" /></RequireAuth>} />
          </Routes>
        </AuthProvider>
      </MemoryRouter>,
    );

    const probe = await screen.findByTestId('login-location');
    const search = new URLSearchParams(probe.dataset.search);
    const returnTo = search.get('returnTo') || '';
    expect(decodeURIComponent(returnTo)).toBe('/session?sessionId=s1&systemKey=crm&producer=pa');
    expect(screen.queryByTestId('session')).not.toBeInTheDocument();
  });
});
