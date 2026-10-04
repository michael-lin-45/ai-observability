import { request } from '@playwright/test';

// 仅由独立新库 runner 调用。通过真实认证/改密 API 完成一次性引导，
// 让后续 worker 重启也使用同一进程内新口令；不保存 cookie/storageState。
const baseURL = process.env.OBS_UI_BASE_URL;
if (!process.env.OBS_TASK6_FRESH_DATABASE || new URL(baseURL).hostname !== '127.0.0.1') {
  throw new Error('Fresh isolated loopback runner is required for admin bootstrap.');
}
const context = await request.newContext({ baseURL });
const credentials = {
  username: process.env.OBS_E2E_ADMIN_USERNAME,
  password: process.env.OBS_E2E_ADMIN_PASSWORD,
};
const newPassword = process.env.OBS_E2E_ROTATED_ADMIN_PASSWORD;
if (!credentials.username || !credentials.password || !newPassword) {
  throw new Error(`Process-only bootstrap inputs are missing (username=${Boolean(credentials.username)}, initialPassword=${Boolean(credentials.password)}, rotatedPassword=${Boolean(newPassword)}); no values logged.`);
}
async function csrf() {
  const response = await context.get('/api/v1/auth/csrf');
  if (!response.ok()) throw new Error(`CSRF bootstrap failed: HTTP ${response.status()}`);
  const { data } = await response.json();
  return { [data.headerName]: data.token };
}
try {
  const login = await context.post('/api/v1/auth/login', { form: credentials, headers: await csrf() });
  if (!login.ok()) throw new Error(`Fresh admin login failed: HTTP ${login.status()}`);
  const changed = await context.post('/api/v1/auth/change-password', {
    data: { oldPassword: credentials.password, newPassword }, headers: await csrf(),
  });
  if (!changed.ok()) throw new Error(`Fresh admin password change failed: HTTP ${changed.status()}`);
  console.log('Fresh admin bootstrap and real password change completed; credentials not persisted.');
} finally {
  await context.dispose();
}
