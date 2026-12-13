// A hint only: /auth/me remains the authority. Never copy request/body scope into auth state.
export const SYSTEM_SCOPE_FORBIDDEN = 'obs:system-scope-forbidden';
export const SYSTEM_SCOPE_UPDATED = 'obs:system-scope-updated';
export const SYSTEM_SCOPE_CHANNEL = 'obs:system-scope-channel';

export function notifySystemScopeUpdated() {
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new Event(SYSTEM_SCOPE_UPDATED));
  }
  if (typeof BroadcastChannel !== 'undefined') {
    try {
      const channel = new BroadcastChannel(SYSTEM_SCOPE_CHANNEL);
      channel.postMessage({ type: SYSTEM_SCOPE_UPDATED });
      channel.close();
    } catch {
      // Ignore environments where BroadcastChannel is unavailable or restricted.
    }
  }
}
