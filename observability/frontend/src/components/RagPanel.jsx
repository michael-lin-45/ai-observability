import React from 'react';
import Empty from 'antd/es/empty';

/**
 * RagPanel — RAG 检索质量面板。
 * 目录状态 WAITING_SOURCE：无真实 5 子指标时展示空态，禁止 mock 填 LIVE 数字。
 */
function RagPanel() {
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      <Empty description="RAG 指标 WAITING_SOURCE，暂无真实数据" />
    </div>
  );
}

export default RagPanel;
