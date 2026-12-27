import { useI18n } from "../i18n/I18nProvider";
import { phrase } from "../i18n/phrases";
import React from 'react';
import { LIST_TIME_RANGE_OPTIONS } from '../utils/timeRange';
import { EXECUTING_AGENT_OPTIONS } from './agentFilterOptions';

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
    padding: '6px 10px',
    border: '1px solid #d9d9d9',
    borderRadius: 6,
    fontSize: 13,
    flex: '0 1 116px',
    minWidth: 88,
    maxWidth: 132,
    height: 32,
    outline: 'none',
    boxSizing: 'border-box',
  };

  const selectStyle = {
    flex: '0 1 120px',
    minWidth: 96,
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
    <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: filters.timeRange === 'custom' ? 'wrap' : 'nowrap', overflowX: 'auto' }}>
      <input
        style={{ ...inputStyle, flex: '0 1 128px', minWidth: 100, maxWidth: 148, fontFamily: 'ui-monospace, SFMono-Regular, Menlo, monospace' }}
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
        {EXECUTING_AGENT_OPTIONS.map((agent) => (
          <option key={agent} value={agent}>{agent}</option>
        ))}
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
      <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, flex: '0 0 auto' }}>
        <span style={{ fontSize: 12, color: 'rgba(0,0,0,.65)', whiteSpace: 'nowrap' }}>
          {phrase("时间范围")}
        </span>
        <select
          aria-label={phrase("时间范围")}
          data-testid="session-time-range"
          style={{ ...selectStyle, flex: '0 0 auto', minWidth: 88, width: filters.timeRange === 'custom' ? 202 : 96 }}
          value={filters.timeRange || ''}
          onChange={handleChange('timeRange')}
        >
          {LIST_TIME_RANGE_OPTIONS.map((opt) => (
            <option key={opt.value || 'all'} value={opt.value}>
              {phrase(opt.label)}
            </option>
          ))}
          <option value="custom">{phrase("自定义日期（北京时间）")}</option>
        </select>
      </label>
      {filters.timeRange === 'custom' && (
        <>
          <input aria-label={phrase('起始日期')} type="date" value={filters.fromDate || ''}
            onChange={handleChange('fromDate')} style={{ ...inputStyle, flex: '0 0 152px', maxWidth: 152 }} />
          <span>–</span>
          <input aria-label={phrase('结束日期')} type="date" value={filters.toDate || ''}
            onChange={handleChange('toDate')} style={{ ...inputStyle, flex: '0 0 152px', maxWidth: 152 }} />
        </>
      )}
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
