import { useI18n } from "../i18n/I18nProvider";
import { phrase } from "../i18n/phrases";
import React from 'react';
import { LIST_TIME_RANGE_OPTIONS } from '../utils/timeRange';

/**
 * SessionFilter — 会话回放筛选栏
 *
 * 7个筛选：Session ID / User ID / 渠道 / 意图 / 智能体 / 状态 / 时间范围
 *
 * Props:
 * - filters: { sessionId, userId, channel, intent, agent, status, timeRange }
 * - onChange: (name, value) => void
 * - onSearch: () => void
 */
function SessionFilter({ filters = {}, onChange, onSearch }) {
  useI18n();
  const inputStyle = {
    padding: '6px 12px',
    border: '1px solid #d9d9d9',
    borderRadius: 6,
    fontSize: 13,
    flex: '1 1 130px',
    minWidth: 120,
    height: 32,
    outline: 'none',
    boxSizing: 'border-box',
  };

  const selectStyle = {
    flex: '1 1 110px',
    minWidth: 110,
    height: 32,
    padding: '6px 28px 6px 12px',
    border: '1px solid #d9d9d9',
    borderRadius: 6,
    fontSize: 13,
    background: '#fff',
    cursor: 'pointer',
    appearance: 'none',
    outline: 'none',
    boxSizing: 'border-box',
  };

  const handleChange = (name) => (e) => {
    onChange(name, e.target.value);
  };

  return (
    <div style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
      <input
        style={{ ...inputStyle, flex: '1.5 1 180px', minWidth: 160, fontFamily: 'ui-monospace, SFMono-Regular, Menlo, monospace' }}
        placeholder="session.id"
        value={filters.sessionId || ''}
        onChange={handleChange('sessionId')}
        onFocus={(e) => { e.target.style.borderColor = '#1677ff'; e.target.style.boxShadow = '0 0 0 2px rgba(22,119,255,.1)'; }}
        onBlur={(e) => { e.target.style.borderColor = '#d9d9d9'; e.target.style.boxShadow = 'none'; }}
      />
      <input
        style={inputStyle}
        placeholder="user.id"
        value={filters.userId || ''}
        onChange={handleChange('userId')}
        onFocus={(e) => { e.target.style.borderColor = '#1677ff'; e.target.style.boxShadow = '0 0 0 2px rgba(22,119,255,.1)'; }}
        onBlur={(e) => { e.target.style.borderColor = '#d9d9d9'; e.target.style.boxShadow = 'none'; }}
      />
      <select
        style={selectStyle}
        value={filters.channel || ''}
        onChange={handleChange('channel')}
      >
        <option value="">{phrase("全部渠道")}</option>
        <option value="app">APP</option>
        <option value="miniprogram">{phrase("小程序")}</option>
      </select>
      <select
        style={selectStyle}
        value={filters.intent || ''}
        onChange={handleChange('intent')}
      >
        <option value="">{phrase("全部意图")}</option>
        <option value="CHAT">CHAT</option>
        <option value="TRANSFER">TRANSFER</option>
        <option value="WEALTH">WEALTH</option>
        <option value="BILL_QUERY">BILL_QUERY</option>
        <option value="ORCHESTRATION">ORCHESTRATION</option>
      </select>
      <select
        style={selectStyle}
        value={filters.agent || ''}
        onChange={handleChange('agent')}
      >
        <option value="">{phrase("全部智能体")}</option>
        <option value="L0">L0</option>
        <option value="TransferService">TransferService</option>
        <option value="BillService">BillService</option>
        <option value="WealthConsult">WealthConsult</option>
      </select>
      <select
        style={selectStyle}
        value={filters.status || ''}
        onChange={handleChange('status')}
      >
        <option value="">{phrase("全部状态")}</option>
        <option value="completed">{phrase("正常")}</option>
        <option value="error">{phrase("异常")}</option>
        <option value="slow">{phrase("偏慢")}</option>
      </select>
      <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, flex: '1 1 160px', minWidth: 150 }}>
        <span style={{ fontSize: 12, color: 'rgba(0,0,0,.65)', whiteSpace: 'nowrap' }}>
          {phrase("时间范围")}
        </span>
        <select
          aria-label={phrase("时间范围")}
          data-testid="session-time-range"
          style={{ ...selectStyle, flex: '1 1 96px', minWidth: 96 }}
          value={filters.timeRange || ''}
          onChange={handleChange('timeRange')}
        >
          {LIST_TIME_RANGE_OPTIONS.map((opt) => (
            <option key={opt.value || 'all'} value={opt.value}>
              {phrase(opt.label)}
            </option>
          ))}
        </select>
      </label>
      <button
        onClick={onSearch}
        style={{
          flex: '0 0 auto',
          height: 32,
          whiteSpace: 'nowrap',
          padding: '6px 16px',
          background: '#1677ff',
          color: '#fff',
          border: 'none',
          borderRadius: 6,
          fontSize: 13,
          cursor: 'pointer',
        }}
      >{phrase("查询")}</button>
    </div>
  );
}

export default SessionFilter;
