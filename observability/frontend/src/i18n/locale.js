export const OBS_LOCALE_KEY = 'obs.locale'

let activeLocale = 'zh-CN'

export function getActiveLocale() {
  return activeLocale
}

export function setActiveLocale(locale) {
  activeLocale = locale === 'en-US' ? 'en-US' : 'zh-CN'
  return activeLocale
}

export function canonicalizeLocale(raw) {
  if (!raw) return null
  const token = String(raw).trim().replace('_', '-').toLowerCase()
  if (token.startsWith('zh')) return 'zh-CN'
  if (token.startsWith('en')) return 'en-US'
  return null
}

export function detectLocale({ urlLang, stored, languages = [] }) {
  for (const candidate of [urlLang, stored, ...languages]) {
    const mapped = canonicalizeLocale(candidate)
    if (mapped) return mapped
  }
  return 'zh-CN'
}

export function readStoredLocale() {
  try {
    return window.localStorage.getItem(OBS_LOCALE_KEY)
  } catch {
    return null
  }
}

export function writeStoredLocale(locale) {
  try {
    window.localStorage.setItem(OBS_LOCALE_KEY, locale)
    return true
  } catch {
    return false
  }
}

export function browserLanguages() {
  if (typeof navigator === 'undefined') return []
  const list = navigator.languages?.length ? navigator.languages : [navigator.language]
  return list.filter(Boolean)
}

export function localeFromLocation(search = window.location.search) {
  return new URLSearchParams(search).get('lang')
}
