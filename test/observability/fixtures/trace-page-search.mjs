export async function findTraceAcrossPages({ request, api, predicate, systemKey = null, size = 50, scanAllPages = false, traceId = null }) {
  if (!request || typeof request.get !== 'function') throw new TypeError('request.get is required');
  if (typeof predicate !== 'function') throw new TypeError('trace predicate is required');
  const pageSize = Number(size);
  if (!Number.isSafeInteger(pageSize) || pageSize < 1) throw new TypeError('size must be a positive integer');
  if (traceId != null && (typeof traceId !== 'string' || !traceId.trim() || traceId.trim().length > 128)) {
    throw new TypeError('traceId must be a non-empty string of at most 128 characters');
  }
  const selectedTraceId = traceId == null ? null : traceId.trim();

  const getListPage = async (page) => {
    const listUrl = new URL(`${api}/traces`);
    listUrl.searchParams.set('page', String(page));
    listUrl.searchParams.set('size', String(pageSize));
    if (systemKey) listUrl.searchParams.set('systemKey', systemKey);
    if (selectedTraceId) listUrl.searchParams.set('traceId', selectedTraceId);
    const response = await request.get(listUrl.toString());
    if (!response.ok()) throw new Error(`trace list page ${page} failed with HTTP error`);
    return (await response.json())?.data || {};
  };

  const firstPage = await getListPage(0);
  const advertisedPages = Number(firstPage.totalPages);
  const advertisedElements = Number(firstPage.totalElements);
  if (scanAllPages && !selectedTraceId && Number.isSafeInteger(advertisedElements) && advertisedElements > 1000) {
    throw new Error('full-history detail scan requires a preselected traceId above 1000 records');
  }
  const pageCount = selectedTraceId ? 1 : (scanAllPages && Number.isSafeInteger(advertisedPages) && advertisedPages >= 0
    ? advertisedPages : 1);

  const walk = (nodes, output) => (nodes || []).forEach((node) => {
    output.push(node);
    walk(node.children, output);
  });

  for (let page = 0; page < pageCount; page += 1) {
    const list = page === 0 ? firstPage : await getListPage(page);
    for (const item of list.content || []) {
      if (!item?.traceId) continue;
      if (selectedTraceId && item.traceId !== selectedTraceId) continue;
      const detailUrl = new URL(`${api}/traces/${encodeURIComponent(item.traceId)}`);
      if (systemKey) detailUrl.searchParams.set('systemKey', systemKey);
      const response = await request.get(detailUrl.toString());
      if (!response.ok()) continue;
      const detail = (await response.json())?.data;
      if (!detail || !Array.isArray(detail.spanTree) || detail.spanTree.length === 0) continue;
      const spans = [];
      walk(detail.spanTree, spans);
      if (predicate(detail, spans)) return { detail, spans };
    }
  }
  return null;
}
