import React from 'react';
import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { normalizeBusinessResult } from '../normalizers';
import SessionDetailModal from '../../components/SessionDetailModal';
import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import actual from './fixtures/product-normal-6292-api.json';

afterEach(() => {
 cleanup();
 setObsDisplayOptions(null);
});
const actualTurn=actual.data.turns[0];
test('unchanged actual authenticated API product receipt renders AVAILABLE in the real Modal',()=>{
 expect(actualTurn.traceId).toBe('57582ca5e8c06ada308e3f4eb19e7c5d');
 expect(actualTurn.tokens).toBe(6292);
 const value=normalizeBusinessResult(actualTurn);
 expect(value.businessResultState).toBe('AVAILABLE');
 expect(value.businessResultReason).toBeNull();
 expect(value.businessResult.operations).toHaveLength(1);
 expect(value.businessResult.operations[0].receipt).toEqual({product_code:'519066',document_id:'product:519066',source_version:'demo-catalog-2026-11-25-v1'});
 setObsDisplayOptions({ showSessionBusinessResult: true });
 render(<SessionDetailModal session={actual.data} visible onClose={()=>{}}/>);
 expect(screen.getByText('商品代码：519066')).toBeInTheDocument();
 expect(screen.getByText('文档 ID：product:519066')).toBeInTheDocument();
 expect(screen.getByText('来源版本：demo-catalog-2026-11-25-v1')).toBeInTheDocument();
 expect(screen.queryByText(/回执校验失败|INVALID_EXTENSION/)).toBeNull();
});
test('original SDK snake-case operation timestamp is accepted without changing the receipt',()=>{
 const turn=structuredClone(actualTurn);const op=turn.businessResult.operations[0];
 op.result_returned_at_utc=op.resultReturnedAtUtc;delete op.resultReturnedAtUtc;
 expect(normalizeBusinessResult(turn).businessResultState).toBe('AVAILABLE');
});
test('older product operation without optional timestamp remains accepted',()=>{
 const turn=structuredClone(actualTurn);delete turn.businessResult.operations[0].resultReturnedAtUtc;
 expect(normalizeBusinessResult(turn).businessResultState).toBe('AVAILABLE');
});
test.each(['not-a-date','',123,{},'2026-11-26T21:18:30.1234567890Z'])('invalid optional product timestamp is refused: %j',timestamp=>{
 const turn=structuredClone(actualTurn);turn.businessResult.operations[0].resultReturnedAtUtc=timestamp;
 expect(normalizeBusinessResult(turn)).toMatchObject({businessResultState:'WAITING_SOURCE',businessResultReason:'INVALID_EXTENSION',businessResult:null});
});
test.each(['operationExtra','receiptExtra','wrongTool','wrongScope','wrongKind'])('closed receipt and binding still refuse %s',kind=>{
 const turn=structuredClone(actualTurn);const op=turn.businessResult.operations[0];
 if(kind==='operationExtra')op.future_secret='not accepted';
 if(kind==='receiptExtra')op.receipt.future_field='not accepted';
 if(kind==='wrongTool')op.toolName='query_balance';
 if(kind==='wrongScope')turn.businessResult.scope='LIVE';
 if(kind==='wrongKind')op.receiptKind='DEMO_QUERY_RESULT';
 expect(normalizeBusinessResult(turn)).toMatchObject({businessResultState:'WAITING_SOURCE',businessResultReason:'INVALID_EXTENSION',businessResult:null});
});
