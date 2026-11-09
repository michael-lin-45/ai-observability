import React, { createContext, useContext, useEffect, useMemo, useState } from 'react'
import zhCN from 'antd/locale/zh_CN'
import enUS from 'antd/locale/en_US'
import {
  browserLanguages,
  detectLocale,
  localeFromLocation,
  readStoredLocale,
  setActiveLocale,
  writeStoredLocale,
} from './locale'
import { translate } from './messages'

const I18nContext = createContext(null)

function applyDocument(locale) {
  document.documentElement.lang = locale
}

export function I18nProvider({ children }) {
  const [locale, setLocaleState] = useState(() => {
    const initial = detectLocale({
      urlLang: localeFromLocation(),
      stored: readStoredLocale(),
      languages: browserLanguages(),
    })
    setActiveLocale(initial)
    return initial
  })

  useEffect(() => {
    setActiveLocale(locale)
    applyDocument(locale)
    writeStoredLocale(locale)
  }, [locale])

  const setLocale = (next) => {
    setActiveLocale(next)
    setLocaleState(next)
    const url = new URL(window.location.href)
    if (url.searchParams.has('lang')) {
      url.searchParams.set('lang', next)
      window.history.replaceState(window.history.state, '', url)
    }
  }

  const value = useMemo(() => ({
    locale,
    antdLocale: locale === 'en-US' ? enUS : zhCN,
    setLocale,
    t: (key, vars) => translate(locale, key, vars),
  }), [locale])

  return <I18nContext.Provider value={value}>{children}</I18nContext.Provider>
}

export function useI18n() {
  const value = useContext(I18nContext)
  if (!value) {
    return {
      locale: 'zh-CN',
      antdLocale: zhCN,
      setLocale: () => undefined,
      t: (key, vars) => translate('zh-CN', key, vars),
    }
  }
  return value
}
