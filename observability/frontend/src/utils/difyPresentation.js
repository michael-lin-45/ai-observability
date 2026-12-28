import { phrase } from '../i18n/phrases';

const NODE_LABELS = {
  start: ['开始', 'Start'],
  end: ['结束', 'End'],
  answer: ['直接回复', 'Answer'],
  llm: ['大模型', 'LLM'],
  'knowledge-retrieval': ['知识检索', 'Knowledge Retrieval'],
  'question-classifier': ['问题分类', 'Question Classifier'],
  'if-else': ['条件分支', 'If / Else'],
  condition: ['条件判断', 'Condition'],
  code: ['代码执行', 'Code'],
  'template-transform': ['模板转换', 'Template'],
  'variable-aggregator': ['变量聚合', 'Variable Aggregator'],
  'variable-assigner': ['变量聚合', 'Variable Aggregator'],
  assigner: ['变量赋值', 'Variable Assigner'],
  'parameter-extractor': ['参数提取', 'Parameter Extractor'],
  'http-request': ['HTTP 请求', 'HTTP Request'],
  tool: ['工具调用', 'Tool'],
  datasource: ['数据源', 'Data Source'],
  'list-operator': ['列表处理', 'List Operator'],
  iteration: ['迭代', 'Iteration'],
  'iteration-start': ['迭代入口', 'Iteration Start'],
  loop: ['循环', 'Loop'],
  'loop-start': ['循环入口', 'Loop Start'],
  'loop-end': ['循环出口', 'Loop End'],
  agent: ['智能体', 'Agent'],
  'document-extractor': ['文档提取', 'Document Extractor'],
  'human-input': ['人工输入', 'Human Input'],
  other: ['工作流节点', 'Node'],
};

const ARCHIVE_LABELS = new Map(Object.values(NODE_LABELS).map(([label, archived]) => [archived, label]));

const SOURCE_STATES = {
  succeeded: ['成功', 'ok'],
  'partial-succeeded': ['部分成功', 'warn'],
  failed: ['失败', 'tvd-chip-err'],
  running: ['执行中', 'warn'],
  stopped: ['已停止', ''],
  paused: ['已暂停', 'warn'],
};

export function difyNodeLabel(type) {
  return phrase(Object.hasOwn(NODE_LABELS, type) ? NODE_LABELS[type][0] : '工作流节点');
}

export function localizeDifyArchiveLabel(value) {
  const [, type, ordinal] = typeof value === 'string' ? value.match(/^(.+) ([1-9]\d*)$/) || [] : [];
  const label = ARCHIVE_LABELS.get(type);
  return label ? `${phrase(label)} · ${ordinal}` : null;
}

export function difyWorkflowLabel(trace) {
  return trace.workflowName?.trim() || phrase('Dify 工作流');
}

export function difySourceStatus(status) {
  const [label, cls] = Object.hasOwn(SOURCE_STATES, status) ? SOURCE_STATES[status] : ['未提供', ''];
  return { label: phrase(label), cls, raw: status || undefined };
}
