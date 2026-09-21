import client from './client';

/** Authentication API wrappers. Raw passwords are only passed for the active request. */
export function getCsrf() {
  return client.get('/auth/csrf');
}

export async function login(username, password) {
  const csrf = await getCsrf();
  const headerName = csrf?.headerName || 'X-XSRF-TOKEN';
  return client.post('/auth/login', { username, password }, {
    skipCsrf: true,
    headers: { [headerName]: csrf?.token },
  });
}

export function me() {
  return client.get('/auth/me');
}

export async function changePassword(oldPassword, newPassword) {
  const csrf = await getCsrf();
  const headerName = csrf?.headerName || 'X-XSRF-TOKEN';
  return client.post('/auth/change-password', { oldPassword, newPassword }, {
    skipCsrf: true,
    headers: { [headerName]: csrf?.token },
  });
}

export async function logout() {
  const csrf = await getCsrf();
  const headerName = csrf?.headerName || 'X-XSRF-TOKEN';
  return client.post('/auth/logout', null, {
    skipCsrf: true,
    headers: { [headerName]: csrf?.token },
  });
}

export default { getCsrf, login, me, changePassword, logout };
