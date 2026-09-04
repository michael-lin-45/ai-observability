import React from 'react';
import ReactDOM from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import ConfigProvider from 'antd/es/config-provider';
import AppLayout from './components/AppLayout';
import { AppProvider } from './context/AppContext';
import { DisplayConfigProvider } from './pages/display-config/DisplayConfigContext';
import antdTheme from './theme/antdTheme';
import 'antd/dist/reset.css';
import './responsive.css';

ReactDOM.createRoot(document.getElementById('root')).render(
  <React.StrictMode>
    <BrowserRouter>
      <ConfigProvider theme={antdTheme}>
        <AppProvider>
          <DisplayConfigProvider>
            <AppLayout />
          </DisplayConfigProvider>
        </AppProvider>
      </ConfigProvider>
    </BrowserRouter>
  </React.StrictMode>,
);
