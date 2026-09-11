import React, { useEffect, useState } from 'react';
import Alert from 'antd/es/alert';
import Input from 'antd/es/input';
import Modal from 'antd/es/modal';
import Typography from 'antd/es/typography';

const { TextArea } = Input;

export default function MetricPublishModal({ open, revision, validation, loading, onPublish, onCancel }) {
  const [summary, setSummary] = useState('');
  useEffect(() => { if (open) setSummary(''); }, [open]);
  const errors = validation?.errors || [];
  const warnings = validation?.warnings || [];
  return (
    <Modal
      title="发布指标字典草稿"
      open={open}
      okText="确认发布"
      cancelText="取消"
      confirmLoading={loading}
      okButtonProps={{ disabled: !summary.trim() || errors.length > 0 }}
      onOk={() => onPublish(revision, summary.trim())}
      onCancel={onCancel}
    >
      <Alert
        type={errors.length ? 'error' : warnings.length ? 'warning' : 'success'}
        showIcon
        message={errors.length ? `${errors.length} 项错误，不能发布` : `校验通过${warnings.length ? `，${warnings.length} 项提醒` : ''}`}
        style={{ marginBottom: 16 }}
      />
      {(errors.length > 0 || warnings.length > 0) && (
        <ul className="metric-dictionary-issue-list">
          {[...errors, ...warnings].slice(0, 8).map((issue, index) => (
            <li key={`${issue.code || 'issue'}-${index}`}>{issue.metricId ? `${issue.metricId}：` : ''}{issue.message}</li>
          ))}
        </ul>
      )}
      <Typography.Text strong>变更摘要</Typography.Text>
      <TextArea aria-label="变更摘要" value={summary} onChange={(event) => setSummary(event.target.value)} rows={3} maxLength={300} showCount placeholder="说明本次新增、修改或删除了哪些指标" />
    </Modal>
  );
}
