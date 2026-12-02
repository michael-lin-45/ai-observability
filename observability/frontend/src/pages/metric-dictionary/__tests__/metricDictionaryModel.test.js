import { describe, expect, test } from 'vitest';
import { buildDictionaryQuery, buildExportQuery, createNewMetricDraft } from '../metricDictionaryModel';

describe('metric dictionary query model', () => {
  test('keeps meaningful filters and removes empty or all values', () => {
    expect(buildDictionaryQuery({
      dimension: 'D5',
      subDimension: 'all',
      dataSource: '外部测评',
      implementationMethod: '',
      businessPriority: undefined,
      q: ' 准确率 ',
    }, 2)).toEqual({
      dimension: 'D5',
      dataSource: '外部测评',
      q: '准确率',
      page: 2,
      size: 20,
    });
  });

  test('exports with both selected states and omits cleared facets', () => {
    expect(buildExportQuery({ dimension: [], implementationStatus: ['WAITING_SOURCE', 'WAITING_EXTERNAL'] })).toEqual({
      implementationStatus: ['WAITING_SOURCE', 'WAITING_EXTERNAL'], version: 'ACTIVE',
    });
  });

  test('new metrics fail closed as WAITING_SOURCE', () => {
    expect(createNewMetricDraft()).toMatchObject({
      implementationStatus: 'WAITING_SOURCE',
      businessPriority: 'MEDIUM',
      implementationPriority: 'STANDARD',
    });
  });
});
