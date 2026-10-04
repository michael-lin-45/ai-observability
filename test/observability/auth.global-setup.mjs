import { chromium } from '@playwright/test';
import { loginAs } from './auth.setup.mjs';

/**
 * Prepare a stable in-memory-only admin credential before Playwright workers
 * start. Bootstrap password rotation changes the DB state, so doing it in a
 * test worker would leave replacement workers with the stale parent env value.
 * The changed password is returned only through this process environment; it
 * is never written to disk, a URL, stdout, or a browser storageState file.
 */
export default async function globalSetup() {
  const username = process.env.OBS_E2E_ADMIN_USERNAME || process.env.OBS_E2E_USERNAME || '';
  const password = process.env.OBS_E2E_ADMIN_PASSWORD || process.env.OBS_E2E_PASSWORD || '';
  if (!username || !password) {
    throw new Error('Task 8 browser E2E requires process-only administrator credentials.');
  }

  const browser = await chromium.launch({ headless: true });
  try {
    const context = await browser.newContext({
      baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765',
    });
    const page = await context.newPage();
    const authenticated = await loginAs(page, username, password, { bootstrap: true });
    process.env.OBS_E2E_ADMIN_PASSWORD = authenticated.password;
    await context.close();
  } finally {
    await browser.close();
  }
}
