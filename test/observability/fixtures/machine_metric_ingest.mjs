// Machine credentials must never enter Playwright request logs or thrown causes.
export async function postMachineMetrics(baseURL, token, payload) {
  if (!token) throw new Error('Machine metric credential is unavailable');
  let status;
  try {
    const response = await fetch(new URL('/api/v1/metrics', baseURL), {
      method: 'POST', headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
      body: JSON.stringify(payload), signal: AbortSignal.timeout(10000),
    });
    status = response.status;
    await response.body?.cancel();
  } catch {
    // Intentionally discard the transport error, cause and request details.
    throw new Error('Machine metric transport failed; credentials omitted');
  }
  if (status !== 200) throw new Error(`Machine metric ingest refused (HTTP ${status})`);
}
