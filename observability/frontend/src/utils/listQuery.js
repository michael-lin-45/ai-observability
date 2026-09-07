/**
 * 列表查询共用：点「查询」时 onClick 会把事件对象传进来，绝不能当 page 发给后端。
 */
export function resolveListPage(pageNum) {
  if (typeof pageNum === 'number' && Number.isFinite(pageNum) && pageNum >= 0) {
    return Math.floor(pageNum);
  }
  return 0;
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
