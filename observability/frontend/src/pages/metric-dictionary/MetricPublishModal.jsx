import React, { useEffect, useState } from 'react';
import Alert from 'antd/es/alert';
import Input from 'antd/es/input';
import Modal from 'antd/es/modal';
import Typography from 'antd/es/typography';

const { TextArea } = Input;

export default function MetricPublishModal({ open, revision, validation, releaseCheck, loading, onPublish, onCancel }) {
  const [summary, setSummary] = useState('');
  useEffect(() => { if (open) setSummary(''); }, [open]);
  const errors = validation?.errors || [];
  const warnings = validation?.warnings || [];
  const releaseBlocked = releaseCheck?.status && releaseCheck.status !== 'READY';
  const releaseChanges = releaseCheck?.changes || [];
  const baselineDrift = releaseCheck?.baselineContentStatus
    && releaseCheck.baselineContentStatus !== 'MATCH';
  return (
    <Modal
      title="发布指标字典草稿"
      open={open}
      okText="确认发布"
      cancelText="取消"
      confirmLoading={loading}
      okButtonProps={{ disabled: !summary.trim() || errors.length > 0 || releaseBlocked }}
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
      {baselineDrift && (
        <Alert
          type="info"
          showIcon
          message="YAML 基线内容存在漂移"
          description={`内容状态：${releaseCheck.baselineContentStatus}；技术状态：${releaseCheck.baselineTechnicalStatus || '未知'}；技术漂移 ${releaseCheck.baselineDriftCount || 0} 项。该提示不阻断展示字段发布。`}
          style={{ marginBottom: 16 }}
        />
      )}
      {releaseBlocked && (
        <Alert
          type="warning"
          showIcon
          message="技术契约变更需要先部署新的 YAML"
          description={releaseCheck.message}
          style={{ marginBottom: 16 }}
        />
      )}
      {releaseBlocked && releaseChanges.length > 0 && (
        <ul className="metric-dictionary-issue-list">
          {releaseChanges.slice(0, 8).map((change, index) => (
            <li key={`${change.metricId}-${change.field}-${index}`}>{change.metricId}：{change.field}</li>
          ))}
        </ul>
      )}
      <Typography.Text strong>变更摘要</Typography.Text>
      <TextArea aria-label="变更摘要" value={summary} onChange={(event) => setSummary(event.target.value)} rows={3} maxLength={300} showCount placeholder="说明本次新增、修改或删除了哪些指标" />
    </Modal>
  );
}
