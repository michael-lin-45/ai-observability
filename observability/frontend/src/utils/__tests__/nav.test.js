import { describe, expect, test, vi } from 'vitest';
import { itab, openSessionReplay, registerNavigate } from '../nav';

describe('nav paths align with Sidebar', () => {
  test('itab and session replay use /insight and /session', () => {
    const navigate = vi.fn();
    registerNavigate(navigate);
    itab('diagnosis');
    expect(navigate).toHaveBeenCalledWith('/insight');
    openSessionReplay('s1');
    expect(navigate).toHaveBeenCalledWith('/session');
  });
});
