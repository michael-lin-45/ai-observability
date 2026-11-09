import React from 'react';
import ReactDOM from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import { AuthProvider } from './security/AuthContext';
import { SystemScopeProvider } from './context/SystemScopeContext';
import AuthRoot from './security/AuthRoot';
import { I18nProvider } from './i18n/I18nProvider';
import 'antd/dist/reset.css';
import './responsive.css';

/*
 * SPA 路由前缀（basename）必须与构建 base 保持一致：
 *   - 路径前缀部署（当前云端）：vite build --base=/obs/ → BASE_URL='/obs/' → basename='/obs'
 *   - 本地开发 / 独立端口 / 子域名根路径：BASE_URL='/' → basename='/'
 *
 * 不设置 basename 的后果（0915 实测）：
 *   1) 直接访问 /obs/dashboard 不匹配任何 Route → 侧栏/顶栏正常但内容区空白；
 *   2) 站内 navigate('/dashboard') 会把 /obs 前缀吃掉 → 地址栏变 /dashboard，
 *      此时一旦 F5，nginx 按 location / 兜底返回手机银行首页，等于"观测站点消失"。
 */
const BASENAME = (import.meta.env.BASE_URL || '/').replace(/\/+$/, '') || '/';

ReactDOM.createRoot(document.getElementById('root')).render(
  <React.StrictMode>
    <BrowserRouter basename={BASENAME}>
      <I18nProvider>
        <AuthProvider>
          {/* L8：共享系统范围挂在 AuthProvider 内、AuthRoot 外（§N.10.1 单元2）。 */}
          <SystemScopeProvider>
            <AuthRoot />
          </SystemScopeProvider>
        </AuthProvider>
      </I18nProvider>
    </BrowserRouter>
  </React.StrictMode>,
);
