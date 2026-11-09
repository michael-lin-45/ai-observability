import { afterEach, expect, test } from 'vitest'
import { setActiveLocale } from './locale'
import { copyPlaceholderMismatches, localizeColumns, phrase } from './phrases'
import { messages } from './messages'
import { emptyTextForStatus } from '../pages/DashboardPage'
import { getSourceStatusMeta } from '../utils/observabilityView'

afterEach(() => {
  setActiveLocale('zh-CN')
})

test('Chinese and English copy keep the same keys and placeholders', () => {
  const zh = messages['zh-CN']
  const en = messages['en-US']
  expect(Object.keys(en).sort()).toEqual(Object.keys(zh).sort())
  const tokens = (text) => (String(text).match(/\{[^{}]+\}/g) || []).sort().join('|')
  const messageMismatches = Object.keys(zh).filter((key) => tokens(zh[key]) !== tokens(en[key]))
  expect(messageMismatches).toEqual([])
  expect(copyPlaceholderMismatches()).toEqual([])
})

test('Chinese remains the default system copy', () => {
  expect(phrase('暂无数据')).toBe('暂无数据')
  expect(emptyTextForStatus('NO_DATA')).toBe('暂无数据')
  expect(getSourceStatusMeta('LOADING').label).toBe('加载中')
})

test('English locale translates system status and page chrome without changing the status code', () => {
  setActiveLocale('en-US')
  expect(phrase('告警中心')).toBe('Alerts')
  expect(emptyTextForStatus('NO_DATA')).toBe('No data')
  expect(emptyTextForStatus('LOADING')).toBe('Loading…')
  const meta = getSourceStatusMeta('NO_DATA')
  expect(meta.status).toBe('NO_DATA')
  expect(meta.label).toBe('No data')
  expect(localizeColumns([{ title: '规则名', dataIndex: 'name' }])[0].title).toBe('Rule')
})
