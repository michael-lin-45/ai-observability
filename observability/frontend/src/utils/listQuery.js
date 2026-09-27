/**
 * 列表查询共用：点「查询」时 onClick 会把事件对象传进来，绝不能当 page 发给后端。
 */
export function resolveListPage(pageNum) {
  if (typeof pageNum === 'number' && Number.isFinite(pageNum) && pageNum >= 0) {
    return Math.floor(pageNum);
  }
  return 0;
}

/**
 * 分页钳制：页大小变大或结果集变小后，原来的页码可能已经超出新的 `totalPages`，
 * 继续按旧页码请求只会拿到一个空页（看起来像「数据没了」）。统一钳回最后一页。
 * `totalElements` 用服务端回传的总数，不在前端另算一套判据。
 */
export function clampListPage(pageNum, totalElements, pageSize) {
  const size = Number.isFinite(pageSize) && pageSize > 0 ? Math.floor(pageSize) : 1;
  const total = Number.isFinite(totalElements) && totalElements > 0 ? Math.floor(totalElements) : 0;
  const lastPage = Math.max(Math.ceil(total / size) - 1, 0);
  return Math.min(resolveListPage(pageNum), lastPage);
}

/** 去掉空值和对象，避免 axios 把 React 事件序列化成 page[nativeEvent]=… 触发 400。 */
export function compactQuery(params) {
  const out = {};
  if (!params || typeof params !== 'object') return out;
  for (const [key, value] of Object.entries(params)) {
    if (value === undefined || value === null || value === '') continue;
    if (typeof value === 'object') continue;
    out[key] = value;
  }
  return out;
}
