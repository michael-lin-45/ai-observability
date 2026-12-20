import React, { useState } from 'react';
import Button from 'antd/es/button';
import { useI18n } from '../i18n/I18nProvider';
import { useSystemScope } from '../context/SystemScopeContext';

export default function FirstSystemGuide() {
  const english = useI18n().locale === 'en-US';
  const { refreshScope } = useSystemScope();
  const [status, setStatus] = useState('');
  async function check() {
    setStatus('loading');
    try {
      const next = await refreshScope();
      setStatus(next?.mode === 'none' ? 'empty' : '');
    } catch {
      setStatus('failed');
    }
  }
  return (
    <section aria-labelledby="first-system-title" style={{
      maxWidth: 720, margin: '32px auto', padding: '28px 32px', borderRadius: 10,
      background: '#fff', border: '1px solid #dce4ee', color: '#243853', lineHeight: 1.75,
    }}>
      <h2 id="first-system-title" style={{ margin: 0, fontSize: 21 }}>
        {english ? 'No agent systems connected' : '暂未接入业务 Agent 系统'}
      </h2>
      <p>{english ? 'Connect your first system using OTLP or an Ingestion Token.'
        : '请使用 OTLP 或 Ingestion Token 接入首个系统。'}</p>
      <ol style={{ paddingInlineStart: 22 }}>
        <li>{english ? 'Configure your collector with the platform endpoint and ingestion token.'
          : '在采集器中配置平台地址和摄入令牌。'}</li>
        <li>{english ? 'Send a trace with these OTLP resource attributes.'
          : '上报一条 Trace，并在 OTLP Resource 中设置以下属性。'}</li>
      </ol>
      <pre style={{ background: '#f4f7fb', padding: 16, overflowX: 'auto' }}>
        {'service.name = support-api\nobs.system.key = customer-service-agent\nproducer.id = support-backend'}
      </pre>
      <p>{english ? 'Automatic registration requires a token with access to all systems. Grant team members access after registration.'
        : '自动注册需要具有全部系统权限的令牌。注册后，请为团队成员分配系统访问权限。'}</p>
      <Button type="primary" loading={status === 'loading'} onClick={check}>
        {english ? 'Check connection' : '检查接入状态'}
      </Button>
      <span role="status" style={{ marginInlineStart: 12 }}>
        {status === 'empty' && (english ? 'No system found yet.' : '尚未检测到接入系统。')}
        {status === 'failed' && (english ? 'Check failed. Try again.' : '检查失败，请重试。')}
      </span>
    </section>
  );
}
