import { getActiveLocale } from '../../i18n/locale';
export const configCopy = (zh, en) => getActiveLocale() === 'en-US' ? en : zh;
const errors = {
  '请确认旧标题与旧标签的合并方式': 'Confirm how to merge the legacy title and label.',
  '请选择主指标及已添加的副指标': 'Select a primary metric and every added secondary metric.',
  '公式引用了未知指标': 'The expression references an unknown metric.',
  '指标公式无效': 'Invalid metric expression.',
  '同一卡片不能重复配置相同表达式': 'Duplicate expressions are not allowed in one card.',
  '请填写中文及英文名称': 'Enter both Chinese and English names.',
};
export const configError = (value) => getActiveLocale() === 'en-US'
  ? String(value).replace(/请确认旧标题与旧标签的合并方式|请选择主指标及已添加的副指标|公式引用了未知指标|指标公式无效|同一卡片不能重复配置相同表达式|请填写中文及英文名称/g, (m) => errors[m]) : value;
