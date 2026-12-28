// Display config conflicts are returned in the envelope even on HTTP 200.
export async function writeDisplayConfig(put, config, version) {
  if (!Number.isSafeInteger(version) || version < 0) throw new Error('Missing display config version');
  const response = await put({ ...config, version });
  if (response.status() !== 200) throw new Error('Display config HTTP ' + response.status());
  const result = await response.json();
  if (result.code !== 0 || result.data?.version !== version + 1) {
    throw new Error('Display config write rejected or stale, code ' + result.code);
  }
  return result.data.version;
}
