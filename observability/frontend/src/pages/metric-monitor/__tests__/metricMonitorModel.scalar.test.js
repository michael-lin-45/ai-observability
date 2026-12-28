import {expect,test} from 'vitest';
import {pointValue,toDisplayValue,roundChartNumber,toMetricView,reduceMetricResult} from '../metricMonitorModel';
const ratio={metricId:'BUS-003',status:'AVAILABLE',displayUnit:'%',semanticType:'RATIO'};
const at='2026-11-12T09:00:00Z';
test.each(['','   ',false,true,[],[0],{},null,undefined,NaN,Infinity])('invalid scalar %# remains missing and excluded from health',value=>{
  expect(pointValue({value})).toBeNull();
  expect(toDisplayValue(value,ratio)).toBeNull();
  expect(roundChartNumber(value)).toBeNull();
  const view=toMetricView(ratio,{status:'FRESH',thresholdStatus:'OK',points:[{timestamp:at,value}]});
  expect(view).toMatchObject({current:null,points:[],classification:{dataState:'NO_DATA',includeInHealth:false}});
});
test('actual zero remains a fresh healthy sample and numeric strings stay compatible',()=>{
  for(const value of [0,'0',0.5,'0.5'])expect(toDisplayValue(value,ratio)).toBe(Number(value)*100);
  expect(toMetricView(ratio,{status:'FRESH',thresholdStatus:'OK',points:[{timestamp:at,value:0}]})).toMatchObject({current:0,classification:{dataState:'FRESH',includeInHealth:true}});
});
test('absent or malformed timer percentiles do not become zero',()=>{
  const timer={instrument:'TIMER',displayUnit:'ms',unit:'ms'};
  expect(reduceMetricResult(timer,{status:'FRESH',points:[{timestamp:at,value:20,count:1,sum:20,p50:null,p95:' ',p99:false}]})).toMatchObject({value:20,p50:null,p95:null,p99:null});
  expect(reduceMetricResult(timer,{status:'FRESH',points:[{timestamp:at,value:20,count:1,sum:20,p95:null},{timestamp:at,value:40,count:1,sum:40,p95:80}]})).toMatchObject({value:30,p95:80});
});
test('a missing primary sample may still use a real percentile fallback',()=>{
  expect(pointValue({value:'',p95:18})).toBe(18);
});

test.each(['BUS-018', 'BUS-002', 'BUS-022'])('%s sums only the final cumulative count per system', metricId => {
  const entry = { metricId, semanticType: 'COUNT', aggregation: metricId === 'BUS-018' ? 'Distinct Count' : 'Sum' };
  const points = [['one', 2], ['two', 3], ['one', 5]].map(([systemKey,value], i) =>
    ({systemKey, tags:{system_key:systemKey}, timestamp:new Date(Date.parse(at)+i*1000).toISOString(), value}));
  expect(reduceMetricResult(entry,{status:'STALE',source:'business-event',points})).toMatchObject({value:8,status:'STALE'});
});
