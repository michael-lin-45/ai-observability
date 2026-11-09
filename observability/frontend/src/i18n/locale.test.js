import { detectLocale } from './locale'

test('obs locale prefers URL, then storage, then browser, and skips unsupported tags', () => {
  expect(detectLocale({ urlLang: 'en-GB', stored: 'zh-CN', languages: ['zh-CN'] })).toBe('en-US')
  expect(detectLocale({ urlLang: 'fr-FR', stored: null, languages: ['fr-FR', 'zh-HK'] })).toBe('zh-CN')
  expect(detectLocale({ urlLang: null, stored: null, languages: ['ja-JP'] })).toBe('zh-CN')
})
