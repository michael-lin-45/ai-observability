import React from 'react';
import { render, screen, within } from '@testing-library/react';
import { test, expect } from 'vitest';
import SessionDetailModal from '../SessionDetailModal';
import { normalizeSessionDetail } from '../../api/normalizers';

const chain = [
  { eventId:'commit-a', eventType:'CONTEXT_COMMITTED',contextVersion:'cv1_a',turnId:'turn-a' },
  { eventId:'compact-a',eventType:'CONTEXT_COMPACTED',contextVersion:'cv1_a',causedByEventId:'commit-a',turnId:'turn-b' },
  { eventId:'commit-b',eventType:'CONTEXT_COMMITTED',contextVersion:'cv1_b',causedByEventId:'compact-a',turnId:'turn-b' },
];
function show(contextChain) {
  return render(<SessionDetailModal visible onClose={()=>{}} session={normalizeSessionDetail({
    sessionId:'context-test',systemKey:'native-jiuwen',producer:'native-jiuwen-e2e',turns:[],contextChain,
  })}/>);
}
test('current routed Modal preserves actual context versions and explicit predecessor references',()=>{
  show(chain);
  const region=screen.getByRole('region',{name:'上下文因果'});
  expect(within(region).getAllByRole('listitem')).toHaveLength(3);
  expect(region).toHaveTextContent('CONTEXT_COMPACTED');
  expect(region).toHaveTextContent('cv1_a');
  expect(region).toHaveTextContent('cv1_b');
  expect(region).toHaveTextContent('引用 commit-a');
  expect(region).toHaveTextContent('引用 compact-a');
});
test('no context facts must not manufacture a chain or context version',()=>{
  show(undefined);
  expect(screen.queryByRole('region',{name:'上下文因果'})).toBeNull();
});
test('missing references remain missing and literal metadata never becomes HTML',()=>{
  show([{eventId:'safe',eventType:'CONTEXT_COMMITTED',contextVersion:'<img src=x onerror=alert(1)>',turnId:'turn-safe'}]);
  const region=screen.getByRole('region',{name:'上下文因果'});
  expect(region).toHaveTextContent('<img src=x onerror=alert(1)>');
  expect(region).not.toHaveTextContent('引用');
  expect(region.querySelector('img')).toBeNull();
});
test('producer-supplied context reference metadata is masked before display',()=>{
  show([{eventId:'event-safe',eventType:'CONTEXT_COMMITTED',contextVersion:'13800138000',
    causedByEventId:'sk-local46fixtureNOTREAL',turnId:'6222021234567890',epoch:'110101199001011234'}]);
  const region=screen.getByRole('region',{name:'上下文因果'});
  for(const raw of ['13800138000','sk-local46fixtureNOTREAL','6222021234567890','110101199001011234']) expect(region).not.toHaveTextContent(raw);
  expect(region).toHaveTextContent('138****8000');
  expect(region).toHaveTextContent('[REDACTED_KEY]');
});
