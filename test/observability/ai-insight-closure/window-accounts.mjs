// UI23 generates one set per run. Never fall back to a previous window's file.
const names = ['admin', 'h127-u4a', 'h127-u4ab'];

function validate(accounts, required) {
  for (const name of required) {
    const entry = accounts?.[name];
    if (![entry?.user, entry?.pass].every(v => typeof v === 'string' && v.trim())) {
      throw new Error('Missing or invalid H127 window account');
    }
  }
  return accounts;
}

export function readWindowAccounts(required = names, env = process.env) {
  let accounts;
  try {
    accounts = JSON.parse(env.H127_WINDOW_ACCOUNTS);
  } catch {
    throw new Error('Missing or invalid H127_WINDOW_ACCOUNTS');
  }
  return validate(accounts, required);
}

export function windowEnv(accounts, output, env = process.env) {
  return { ...env, H127_WINDOW_ACCOUNTS: JSON.stringify(validate(accounts, names)),
    H127_WINDOW_OUTPUT: output };
}

export function redactWindowLog(text, accounts) {
  let result = text || '';
  for (const { pass } of Object.values(accounts)) {
    if (pass) result = result.replaceAll(pass, '[REDACTED]');
  }
  return result;
}
