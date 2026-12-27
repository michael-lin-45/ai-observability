import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';
import React from 'react';
import './auth.css';

/** 抽象链路瀑布：与「链路追踪 / 指标全景」同一视觉语义，纯装饰。 */
function TraceMotif() {
  const bars = [
    { y: 8, x: 6, w: 168 },
    { y: 26, x: 34, w: 118 },
    { y: 44, x: 52, w: 150 },
    { y: 62, x: 20, w: 74 },
    { y: 80, x: 68, w: 132 },
    { y: 98, x: 44, w: 96 },
    { y: 116, x: 92, w: 118 },
  ];
  return (
    <svg className="obs-auth__motif" viewBox="0 0 320 160" aria-hidden="true" focusable="false">
      <g fill="none" stroke="#ffffff" strokeWidth="1.4">
        <path d="M14 148h292" opacity=".35" />
        <path d="M14 148V12" opacity=".35" />
        <path d="M62 148V12M134 148V12M206 148V12M270 148V12" opacity=".12" />
      </g>
      {bars.map((bar) => (
        <rect key={bar.y} x={bar.x} y={bar.y} width={bar.w} height="9" rx="4.5" fill="#ffffff" opacity=".5" />
      ))}
      <path
        d="M14 132l40-26 34 16 42-40 40 22 46-34 34 18"
        fill="none"
        stroke="#36cfc9"
        strokeWidth="2.4"
        strokeLinecap="round"
        opacity=".85"
      />
    </svg>
  );
}

/**
 * 公共页（登录 / 强制改密 / 403）的统一外壳：左侧品牌面板 + 右侧表单卡片。
 * 这些页面挂在 ConfigProvider 之下，因此样式自持，不复用 Ant Design 主题。
 */
export default function AuthShell({ children }) {
  const { locale, setLocale, t } = useI18n();
  return (
    <div className="obs-auth">
      <aside className="obs-auth__brand">
        <TraceMotif />
        <div className="obs-auth__brand-top">
          <span className="obs-auth__mark" aria-hidden="true">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round">
              <path d="M3 17l5-6 4 3 5-8" />
              <path d="M3 21h18" />
            </svg>
          </span>
          <div>
            <div className="obs-auth__brand-name">{phrase("AI 业务可观测")}</div>
            <div className="obs-auth__brand-sub">Business Observability Console</div>
          </div>
        </div>
        <div className="obs-auth__pitch">
          <h2>{phrase("看得见每一次对话")}<br />{phrase("说得清每一个指标")}</h2>
          <p>{phrase("会话回放、链路追踪、指标全景与脱敏日志集中在一处；写操作按角色受控。")}</p>
          <ul className="obs-auth__caps">
            <li><i aria-hidden="true" />{phrase("总览大屏与指标全景：目录 ID 为真值，缺数不伪装成 0")}</li>
            <li><i aria-hidden="true" />{phrase("会话回放与链路追踪：逐轮对话关联 TraceID 与执行节点")}</li>
            <li><i aria-hidden="true" />{phrase("用户与角色权限：后端强制，前端只做投影")}</li>
          </ul>
        </div>
        <div className="obs-auth__foot">
          {phrase("管理台访问需登录；连续 5 次认证失败将临时锁定账号 15 分钟。")}
        </div>
      </aside>
      <main className="obs-auth__panel">
        <div className="obs-auth__content">
          <select className="obs-auth__locale" aria-label={t('locale.switch')}
            value={locale} onChange={(event) => setLocale(event.target.value)}>
            <option value="zh-CN">{t('locale.zh')}</option>
            <option value="en-US">{t('locale.en')}</option>
          </select>
          {children}
        </div>
      </main>
    </div>
  );
}
