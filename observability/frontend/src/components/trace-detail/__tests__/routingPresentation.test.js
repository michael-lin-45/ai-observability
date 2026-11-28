import { describe, expect, test } from 'vitest';
import { buildTvdTrace, collectLayerEntries, buildCompositeSlots } from '../tvdModel';
import account from './fixtures/routing-account-actual.json';
import spring from './fixtures/routing-spring-actual.json';

describe('observed routing source order', () => {
  test('actual account replay node sequence retains execution-index evidence', () => {
    const tvd=buildTvdTrace(account);
    expect(tvd.occ).toEqual(['start','query_balance','format_balance','end']);
  });
  test('actual account millisecond ties preserve source L0 Context SubGraph order', () => {
    const tvd=buildTvdTrace(account);
    const entries=collectLayerEntries(tvd);
    expect(entries.map(s=>s.name)).toEqual(['L0-DomainRouter','L1-ContextRouter','L1-SubGraphRouter']);
    expect(entries.map(s=>s.id)).toEqual(['ea6e843393e58f0a','3135686d23c669d6','44ea195c611844a5']);
  });
  test('actual Spring source keeps all observed layer entries rather than imposing new ranks', () => {
    const tvd=buildTvdTrace(spring);
    const source=tvd.spans.filter(s=>/^L[01]-(DomainRouter|ContextRouter|SubGraphRouter|ChatService|OrchDecomposer)$/.test(s.name));
    expect(collectLayerEntries(tvd).map(s=>s.id)).toEqual([...source].sort((a,b)=>a.s-b.s||a._ord-b._ord).map(s=>s.id));
  });
  test('tied repeated routing cycles remain repeated and keep actual source order', () => {
    const names=['L0-DomainRouter','L1-ContextRouter','L1-SubGraphRouter','L0-DomainRouter','L1-ContextRouter','L1-SubGraphRouter'];
    const spans=names.map((name,i)=>({id:String(100-i),name,type:'agent',s:1,_ord:i}));
    expect(collectLayerEntries({spans}).map(s=>s.name)).toEqual(names);
    expect(collectLayerEntries({spans}).map(s=>s.id)).toEqual(spans.map(s=>s.id));
  });
  test('measured time outranks layer names and does not force L0 first', () => {
    const spans=[{id:'a',name:'L0-DomainRouter',type:'agent',s:20,_ord:0},{id:'z',name:'L1-ContextRouter',type:'agent',s:10,_ord:1}];
    expect(collectLayerEntries({spans}).map(s=>s.id)).toEqual(['z','a']);
  });
  test('absent source ordinals never use span IDs as invented chronology', () => {
    const spans=[{id:'z',name:'L1-ContextRouter',type:'agent',s:1},{id:'a',name:'L0-DomainRouter',type:'agent',s:1}];
    expect(collectLayerEntries({spans}).map(s=>s.id)).toEqual(['z','a']);
  });
  test('composite same-ms graph and repeated layers interleave by provided source order', () => {
    const spans=[{id:'z0',name:'L0-DomainRouter',type:'agent',s:1,_ord:0},
      {id:'g1',name:'agent.graph.run first',type:'graph',s:1,_ord:1,children:[]},
      {id:'a0',name:'L0-DomainRouter',type:'agent',s:1,_ord:2},
      {id:'g2',name:'agent.graph.run second',type:'graph',s:1,_ord:3,children:[]}];
    const slots=buildCompositeSlots({spans,byId:Object.fromEntries(spans.map(s=>[s.id,s]))});
    expect(slots.filter(s=>s.span).map(s=>s.span.id)).toEqual(['z0','g1','a0','g2']);
  });
});
