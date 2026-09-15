import React, { useState } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Modal from 'antd/es/modal';
import Space from 'antd/es/space';
import Statistic from 'antd/es/statistic';
import Upload from 'antd/es/upload';
import { InboxOutlined } from '@ant-design/icons';

const { Dragger } = Upload;

export default function MetricImportModal({ open, preview, loading, onValidate, onCommit, onCancel }) {
  const [file, setFile] = useState(null);
  const errors = preview?.errors || [];
  const diff = preview?.diff || preview || {};
  return (
    <Modal
      title="导入指标字典"
      open={open}
      footer={null}
      width={680}
      onCancel={onCancel}
    >
      <Alert type="info" showIcon message="导入只替换 DRAFT，校验和发布前不会影响在线指标" style={{ marginBottom: 16 }} />
      <Dragger
        accept=".xlsx"
        maxCount={1}
        fileList={file ? [file] : []}
        beforeUpload={(next) => { setFile(next); return false; }}
        onRemove={() => setFile(null)}
      >
        <p className="ant-upload-drag-icon"><InboxOutlined /></p>
        <p className="ant-upload-text">选择或拖入 .xlsx 指标字典</p>
        <p className="ant-upload-hint">仅解析“指标字典”工作表；公式读取已保存缓存值</p>
      </Dragger>
      <Button type="primary" style={{ marginTop: 12 }} disabled={!file} loading={loading} onClick={() => onValidate(file)}>预检文件</Button>
      {preview && (
        <div className="metric-dictionary-import-preview">
          <Space size="large">
            <Statistic title="新增" value={diff.added || 0} />
            <Statistic title="修改" value={diff.changed || 0} />
            <Statistic title="删除" value={diff.removed || 0} />
            <Statistic title="错误" value={errors.length} valueStyle={errors.length ? { color: '#cf1322' } : undefined} />
          </Space>
          {preview.fullSnapshot && preview.exportScope === 'FULL' && (preview.clearedTotal > 0 || preview.removedTotal > 0) && (
            <Alert
              type="warning"
              showIcon
              message={`${preview.clearedTotal > 0 ? `将清空 ${preview.clearedTotal} 个字段` : ''}${preview.clearedTotal > 0 && preview.removedTotal > 0 ? '；' : ''}${preview.removedTotal > 0 ? `将删除 ${preview.removedTotal} 个指标` : ''}`}
              description={(preview.cleared || []).slice(0, 5).map((item) => `${item.metricId}.${item.field}`).join('；')}
              style={{ marginTop: 12 }}
            />
          )}
          {errors.length > 0 && <Alert type="error" showIcon message={errors.map((issue) => issue.message).join('；')} />}
        </div>
      )}
      <div className="metric-dictionary-modal-footer">
        <Button aria-label="关闭导入" onClick={onCancel}>关闭</Button>
        <Button
          type="primary"
          disabled={!preview?.jobId || errors.length > 0 || preview.exportScope === 'FILTERED'}
          loading={loading}
          onClick={() => onCommit(preview.jobId)}
        >
          {preview?.fullSnapshot && (preview.clearedTotal > 0 || preview.removedTotal > 0)
            ? '确认清空/删除并提交' : '提交到草稿'}
        </Button>
      </div>
    </Modal>
  );
}
