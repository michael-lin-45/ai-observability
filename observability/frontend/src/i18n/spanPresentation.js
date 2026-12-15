import { getActiveLocale } from './locale';

// Display-only aliases for roles registered by the bank's SpanDisplayNames.
// Neither arbitrary span text nor original record attributes are rewritten.
const ROLES = {
  DomainRouter: ['领域路由', 'Domain routing'],
  planNode: ['编排规划', 'Orchestration planning'],
  summarizeNode: ['结果汇总', 'Result summary'],
  extractParams: ['参数提取', 'Parameter extraction'],
  paramRouter: ['参数路由', 'Parameter routing'],
  executeWealthFilter: ['产品筛选', 'Product screening'],
  executeWealthInterpret: ['产品解读', 'Product explanation'],
  askClarify: ['补充提问', 'Clarifying question'],
  askProductName: ['确认产品', 'Confirm product'],
  executeBalanceQuery: ['账户查询', 'Account inquiry'],
  formatOutput: ['结果整理', 'Format result'],
  'graph.run': ['图执行', 'Graph run'],
  'mcp.tool': ['工具调用', 'Tool call'],
  'rag.retrieve': ['知识检索', 'Knowledge retrieval'],
  'rag.rerank': ['知识重排', 'Knowledge rerank'],
};

export function systemSpanTitle(span, originalTitle) {
  if (getActiveLocale() !== 'en-US') return originalTitle;
  const attrs = span.attributes || {};
  const operation = span.operationName || '';
  const opLower = operation.toLowerCase();
  const ragOp = attrs['rag.stage'] ? `rag.${String(attrs['rag.stage']).toLowerCase()}` : null;
  const role = span.nodeId || attrs['graph.node.id'] || attrs['agent.name']
    || (Object.prototype.hasOwnProperty.call(ROLES, operation) ? operation : null)
    || (Object.prototype.hasOwnProperty.call(ROLES, opLower) ? opLower : null)
    || (Object.prototype.hasOwnProperty.call(ROLES, ragOp) ? ragOp : null)
    || (operation === 'L0-DomainRouter' ? 'DomainRouter' : null)
    || (/^agent\.graph\.run\s/.test(operation) ? 'graph.run' : null);
  const row = Object.prototype.hasOwnProperty.call(ROLES, role) ? ROLES[role] : null;
  return row && originalTitle === row[0] ? row[1] : originalTitle;
}
