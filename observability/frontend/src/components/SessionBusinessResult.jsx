import React from 'react';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import { phrase } from '../i18n/phrases';
import { normalizeBusinessResult } from '../api/normalizers';
import { maskSensitiveText } from '../utils/observabilityView';

/** Read-only display of governed reliable facts, shared by the existing two session views. */
export default function SessionBusinessResult({ turn }) {
  const visible = useObsDisplayOption('showSessionBusinessResult');
  if (!visible) return null;
  const { businessResult: result, businessResultState: state, businessResultReason: reason } = normalizeBusinessResult(turn);
  const reasonText = { NOT_ENABLED: '推荐只读回执未启用', UNSUPPORTED_RECEIPT_KIND: '不支持的回执类型', INVALID_EXTENSION: '回执校验失败' }[reason];
  const awaitingReply = !result && state === 'WAITING_SOURCE' && reason === 'NO_EXTENSION'
    && String(turn?.status).toUpperCase() === 'WAITING_USER';
  const stateText = { NOT_RECEIVED: '未收到', NOT_IMPLEMENTED: '未实现', WAITING_SOURCE: reasonText || '缺源' }[state];
  const partial = state === 'WAITING_SOURCE' && result;
  const text = value => maskSensitiveText(String(value));
  const endedCancellation = result?.summary === 'CANCELLED' && String(turn?.status).toUpperCase() === 'COMPLETED';
  const demoQuery = result?.scope === 'DEMO' && result.operations.some(row => row.receiptKind === 'DEMO_QUERY_RESULT');
  const productExplanation = result?.scope === 'DEMO'
    && result.operations.some(row => row.receiptKind === 'DEMO_PRODUCT_EXPLANATION_RESULT_V1');
  return <section aria-label="业务结果" style={{ marginTop: 10, padding: '10px 12px', border: '1px solid #d9e3ec', borderRadius: 6, background: '#fafcff', fontSize: 12 }}>
    <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap', fontWeight: 600 }}>
      <span>业务结果</span>
      {result && <span style={{ color: '#ad6800' }}>{productExplanation ? '理财解读'
        : demoQuery ? 'DEMO 查询结果' : result.scope === 'DEMO' ? 'DEMO 演示结果' : 'LIVE 业务结果'}</span>}
      {awaitingReply ? <span>{phrase('等待用户回复')}</span> : stateText && <span style={{ color: '#8c6c24' }}>{partial ? '结果不完整 · ' : ''}{stateText}{reason ? `（${text(reason)}）` : ''}</span>}
      {endedCancellation && <span>本轮已结束 / 业务已取消（未执行）</span>}
      {result?.summary === 'MIXED' && <span>多项结果不一致，请逐项查看</span>}
    </div>
    {result?.operations.map(row => <div key={`${row.operationId}:${row.attempt}`} style={{ marginTop: 9, paddingTop: 8, borderTop: '1px solid #edf0f4' }}>
      <div>{row.receiptKind === 'DEMO_PRODUCT_EXPLANATION_RESULT_V1' ? '理财解读' : text(row.toolName)} · 尝试 {row.attempt} · {['DEMO_RECOMMENDATION_RESULT_V1', 'DEMO_PRODUCT_EXPLANATION_RESULT_V1'].includes(row.receiptKind) ? '工具执行已完成' : ({ COMPLETED: '操作已完成', FAILED: '操作失败', CANCELLED: '业务已取消（未执行）' })[row.outcome]}</div>
      {row.receiptKind !== 'DEMO_PRODUCT_EXPLANATION_RESULT_V1' && <div>结果码：{text(row.resultCode)} · 来源：{text(row.codeSource)}</div>}
      {row.confirmationDecision === 'CONFIRMED' && <div>已确认（以实际执行结果为准）</div>}
      {row.confirmationDecision && <div>{row.confirmationWaitMs == null ? '确认等待：缺源'
        : `确认等待：${row.confirmationWaitMs < 1 ? '小于1 ms' : `${row.confirmationWaitMs} ms`}`}</div>}
      {row.receiptKind === 'DEMO_RECOMMENDATION_RESULT_V1' && <div>工具返回 {row.receipt.recommendation_count} 条候选</div>}
      {row.receiptKind === 'DEMO_PRODUCT_EXPLANATION_RESULT_V1' && <>
        <div>商品代码：{text(row.receipt.product_code)}</div>
        <div>文档 ID：{text(row.receipt.document_id)}</div>
        <div>来源版本：{text(row.receipt.source_version)}</div>
      </>}
      {row.receiptKind === 'DEMO_QUERY_RESULT' && <div>余额：{row.receipt.balance == null ? '未收到' : text(row.receipt.balance)} {text(row.receipt.currency || '未收到')}</div>}
      {row.receiptKind === 'DEMO_SIMULATION_RESULT' && <div>演示金额：{row.receipt.amount == null ? '未收到' : text(row.receipt.amount)} {text(row.receipt.currency || '未收到')}
        {row.receipt.transferId && <span> · 演示单号：{text(row.receipt.transferId)}</span>}
        {row.receipt.purchaseId && <span> · 演示单号：{text(row.receipt.purchaseId)}</span>}</div>}
    </div>)}
  </section>;
}
