import { afterEach, describe, expect, test } from 'vitest'
import { setActiveLocale } from '../locale'
import { metricSourceSheet, metricTarget, metricUnitLabel } from '../metricPresentation'

/** T-REG-01：写库默认值保持 canonical 中文，展示层按当前语言本地化。 */
const CANONICAL_ENTRY = {
  target: '待设定',
  sourceSheet: '页面维护',
  displayUnit: '次',
}

afterEach(() => setActiveLocale('zh-CN'))

describe('T-REG-01 写库默认值的展示层本地化', () => {
  test('英文界面不显示 canonical 中文默认值', () => {
    setActiveLocale('en-US')
    expect(metricTarget(CANONICAL_ENTRY)).toBe('Not set')
    expect(metricSourceSheet(CANONICAL_ENTRY)).toBe('Page-maintained')
    expect(metricUnitLabel(CANONICAL_ENTRY.displayUnit)).toBe('events')
    const visible = [
      metricTarget(CANONICAL_ENTRY),
      metricSourceSheet(CANONICAL_ENTRY),
      metricUnitLabel(CANONICAL_ENTRY.displayUnit),
    ].join(' ')
    expect(visible).not.toMatch(/[\u4e00-\u9fff]/)
  })

  test('中文界面保留 canonical 值', () => {
    setActiveLocale('zh-CN')
    expect(metricTarget(CANONICAL_ENTRY)).toBe('待设定')
    expect(metricSourceSheet(CANONICAL_ENTRY)).toBe('页面维护')
    expect(metricUnitLabel(CANONICAL_ENTRY.displayUnit)).toBe('次')
  })
})
