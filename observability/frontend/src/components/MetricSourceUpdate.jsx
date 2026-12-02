import React from 'react';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';

export default function MetricSourceUpdate({ timestamp }) {
  const { locale } = useI18n();
  if (typeof timestamp !== 'string' || !Number.isFinite(Date.parse(timestamp))) return null;
  const time = new Date(timestamp);
  return (
    <div style={{ fontSize: 11, color: 'rgba(0,0,0,.55)', marginTop: 4 }}>
      {phrase('数据更新于')}{' '}
      <time dateTime={timestamp}>{time.toLocaleString(locale, { hour12: false })}</time>
    </div>
  );
}
