export const messages = {
  'zh-CN': {
    'nav.monitor': '监控',
    'nav.admin': '管理',
    'nav.dashboard': '总览大屏',
    'nav.catalog': '指标全景',
    'nav.session': '会话回放',
    'nav.trace': '链路追踪',
    'nav.logs': '日志查询',
    'nav.insight': 'AI 洞察',
    'nav.alerts': '告警规则',
    'nav.display': '指标展示配置',
    'nav.dictionary': '指标字典',
    'nav.settings': '系统设置',
    'locale.switch': '切换语言',
    'locale.zh': '中文',
    'locale.en': 'English',
  },
  'en-US': {
    'nav.monitor': 'Monitor',
    'nav.admin': 'Admin',
    'nav.dashboard': 'Overview',
    'nav.catalog': 'Metric Catalog',
    'nav.session': 'Sessions',
    'nav.trace': 'Traces',
    'nav.logs': 'Logs',
    'nav.insight': 'AI Insights',
    'nav.alerts': 'Alert Rules',
    'nav.display': 'Display Config',
    'nav.dictionary': 'Metric Dictionary',
    'nav.settings': 'Settings',
    'locale.switch': 'Change language',
    'locale.zh': '中文',
    'locale.en': 'English',
  },
}

export function translate(locale, key, vars) {
  const table = messages[locale] || messages['zh-CN']
  const template = table[key] || messages['zh-CN'][key] || key
  if (!vars) return template
  return template.replace(/\{(\w+)\}/g, (_, name) => String(vars[name] ?? ''))
}
