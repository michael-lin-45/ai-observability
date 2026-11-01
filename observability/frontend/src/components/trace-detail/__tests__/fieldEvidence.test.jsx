import React from 'react';
import { afterEach, expect, test, vi } from 'vitest';
import { render, cleanup, screen } from '@testing-library/react';
import { buildTvdTrace } from '../tvdModel';
import InspectorPanel from '../InspectorPanel';
import SessionDetailModal from '../../SessionDetailModal';
import { normalizeSessionDetail } from '../../../api/normalizers';

afterEach(cleanup);
function trace(attributes={}) {
  return buildTvdTrace({traceId:'fixture',systemKey:'system-a',totalDurationMs:4,
    spanTree:[{spanId:'llm',operationName:'llm.model',spanKind:'GEN_AI',durationMs:4,attributes,children:[]}]});
}
test('an explicitly measured token zero survives rendering-model normalization',()=>{
  const tvd=trace({'gen_ai.usage.input_tokens':0,'gen_ai.usage.output_tokens':0});
  expect(tvd.spans[0].tok).toEqual([0,0]);
});
test('one missing token side remains missing rather than measured zero',()=>{
  const tvd=trace({'gen_ai.usage.input_tokens':7});
  expect(tvd.spans[0].tok).toEqual([7,null]);
});
test('overview with no token evidence cannot display an aggregate zero',()=>{
  const tvd=trace();render(<InspectorPanel tvd={tvd} span={tvd.spans[0]} isOverview activeTab="mt" onTabChange={vi.fn()} />);
  expect(screen.getByTestId('tvd-root-tokens')).toHaveTextContent('NOT_RECEIVED');
  expect(screen.getByTestId('tvd-token-table')).toHaveTextContent('NOT_IMPLEMENTED');
});
test.each(['NOT_IMPLEMENTED','NOT_RECEIVED','WAITING_SOURCE'])('replay exposes explicit %s without a fake zero',status=>{
  render(<SessionDetailModal visible session={{sessionId:'same',systemKey:'system-a',producer:'fixture-owner',
    status:'completed',tokens:null,durationText:'缺数',fieldEvidence:{tokens:{status,reason:'UPSTREAM_SIGNAL_ABSENT'}},turns:[]}} onClose={vi.fn()} />);
  expect(screen.getByTestId('evidence-session.tokens')).toHaveAttribute('data-evidence-state', status);
  expect(screen.queryByText('0 tokens')).toBeNull();
});

test.each([false, [], {}])('non-numeric token evidence %j cannot become measured zero',value=>{
  expect(trace({'gen_ai.usage.input_tokens':value}).spans[0].tok).toBeNull();
});
test('the summary footer uses the same missing-evidence contract as the session header',()=>{
  render(<SessionDetailModal visible session={normalizeSessionDetail({sessionId:'same',systemKey:'system-a',producer:'owner',
    tokens:null,totalDurationMs:null,turns:[],summary:{totalTokens:null}})} onClose={vi.fn()} />);
  expect(screen.getByTestId('evidence-session.summary.tokens')).toHaveAttribute('data-evidence-state','NOT_RECEIVED');
});
test('an observed zero wins over an unsupported capability declaration',()=>{
  render(<SessionDetailModal visible session={normalizeSessionDetail({sessionId:'zero',systemKey:'system-a',producer:'owner',
    tokens:0,totalDurationMs:0,fieldEvidence:{tokens:{status:'NOT_IMPLEMENTED',reason:'UPSTREAM_SIGNAL_ABSENT'}},turns:[]})} onClose={vi.fn()} />);
  expect(screen.getByTestId('evidence-session.tokens')).toHaveTextContent('0 tokens');
  expect(screen.getByTestId('evidence-session.tokens')).not.toHaveAttribute('data-evidence-state');
});
