import { layoutCollectedForest, selectRunCanvas } from '../tvdModel';

const def = JSON.stringify({
  graphId: 'g1',
  nodes: [{ id: 'a' }],
  edges: [],
});

describe('已采集调用', () => {
  test('原始父边保留，兄弟之间没有边，孤儿并排', () => {
    const laid = layoutCollectedForest([
      { spanId: 'http', parentSpanId: null, operationName: 'POST' },
      { spanId: 'llm', parentSpanId: 'http', operationName: 'llm' },
      { spanId: 'tool', parentSpanId: 'http', operationName: 'tool' },
      { spanId: 'orphan', parentSpanId: 'missing', operationName: 'orphan' },
      { spanId: 'virt:router', parentSpanId: 'http', operationName: 'virtual' },
    ]);
    expect(laid.nodes.map((n) => n.span.id)).toEqual(['http', 'llm', 'tool', 'orphan']);
    expect(laid.edges).toEqual([
      { from: 'http', to: 'llm' },
      { from: 'http', to: 'tool' },
    ]);
  });

  test('自环不生成指向自己的边', () => {
    const laid = layoutCollectedForest([
      { spanId: 'loop', parentSpanId: 'loop', operationName: 'loop' },
    ]);
    expect(laid.edges).toEqual([]);
    expect(laid.nodes).toHaveLength(1);
  });

  test('一个顶层图运行加编排意图不进复合路径', () => {
    expect(selectRunCanvas({
      intent: 'ORCHESTRATION',
      graphDefinition: def,
      collectedSpans: [
        { spanId: 'run', spanKind: 'GRAPH_RUN', graphId: 'g1', attributes: { 'graph.id': 'g1', 'graph.definition': def } },
      ],
    })).toBe('definition');
  });

  test('没有图运行时编排意图走已采集调用', () => {
    expect(selectRunCanvas({
      intent: 'ORCHESTRATION',
      collectedSpans: [{ spanId: 'http', spanKind: 'SERVER', parentSpanId: null }],
    })).toBe('collected');
  });

  test('两个顶层图运行走复合路径', () => {
    expect(selectRunCanvas({
      collectedSpans: [
        { spanId: 'a', spanKind: 'GRAPH_RUN', parentSpanId: null },
        { spanId: 'b', spanKind: 'GRAPH_RUN', parentSpanId: null },
      ],
    })).toBe('composite');
  });

  test('内联定义身份匹配才进入动态路径', () => {
    expect(selectRunCanvas({
      graphDefinition: def,
      collectedSpans: [
        { spanId: 'run', spanKind: 'GRAPH_RUN', graphId: 'other', attributes: { 'graph.id': 'other', 'graph.definition': def } },
      ],
    })).toBe('collected');
  });

  test('AC-08 两个根之间没有边，开始时间也不补边', () => {
    const spans = [
      { spanId: 'a', parentSpanId: null, operationName: 'a' },
      { spanId: 'b', parentSpanId: '', operationName: 'b' },
    ];
    expect(layoutCollectedForest(spans).edges).toEqual([]);
    expect(layoutCollectedForest([
      { ...spans[0], startTime: 1 },
      { ...spans[1], startTime: 9 },
    ]).edges).toEqual([]);
  });

  test('AC-25 缺失父节点标未知且没有边', () => {
    const laid = layoutCollectedForest([
      { spanId: 'root', parentSpanId: null, operationName: 'root' },
      { spanId: 'lost', parentSpanId: 'missing', operationName: 'lost' },
      { spanId: 'zero', parentSpanId: '0000000000000000', operationName: 'zero' },
    ]);
    expect(laid.edges).toEqual([]);
    expect(laid.nodes.find((node) => node.span.id === 'lost').unresolvedParent).toBe(true);
    expect(laid.nodes.find((node) => node.span.id === 'zero').unresolvedParent).toBe(false);
  });

  test('AC-27 重复 span id 只画一份，另一份记冲突', () => {
    const laid = layoutCollectedForest([
      { spanId: 'a', parentSpanId: null, operationName: 'one' },
      { spanId: 'a', parentSpanId: 'gone', operationName: 'dup' },
    ]);
    expect(laid.nodes).toHaveLength(1);
    expect(laid.conflicts).toEqual([{ spanId: 'a', reason: 'duplicate-span-id' }]);
    expect(laid.edges).toEqual([]);
  });

  test('AC-28 四个兄弟只有指向父节点的边', () => {
    const laid = layoutCollectedForest([
      { spanId: 'http', parentSpanId: null, operationName: 'http' },
      { spanId: 's1', parentSpanId: 'http', operationName: 's1' },
      { spanId: 's2', parentSpanId: 'http', operationName: 's2' },
      { spanId: 's3', parentSpanId: 'http', operationName: 's3' },
      { spanId: 's4', parentSpanId: 'http', operationName: 's4' },
    ]);
    expect(laid.edges).toEqual([
      { from: 'http', to: 's1' },
      { from: 'http', to: 's2' },
      { from: 'http', to: 's3' },
      { from: 'http', to: 's4' },
    ]);
  });

  test('AC-01 没有图运行也没有定义时走已采集调用', () => {
    expect(selectRunCanvas({
      collectedSpans: [{ spanId: 'http', spanKind: 'SERVER', parentSpanId: null }],
    })).toBe('collected');
  });

  test('AC-03 非法定义退回已采集调用', () => {
    expect(selectRunCanvas({
      graphDefinition: '{not-json',
      collectedSpans: [{ spanId: 'run', spanKind: 'GRAPH_RUN', parentSpanId: null, attributes: { 'graph.definition': '{not-json' } }],
    })).toBe('collected');
  });

  test('AC-13 内联定义就是当次快照', () => {
    expect(selectRunCanvas({
      collectedSpans: [
        { spanId: 'run', spanKind: 'GRAPH_RUN', graphId: 'g1', attributes: { 'graph.id': 'g1', 'graph.definition': def } },
      ],
    })).toBe('definition');
  });

  test('AC-24 虚拟节点不进已采集调用，原始父边保留', () => {
    const laid = layoutCollectedForest([
      { spanId: 'http', parentSpanId: null, operationName: 'POST' },
      { spanId: 'llm', parentSpanId: 'http', operationName: 'llm' },
      { spanId: 'virt:L0-DomainRouter:1', parentSpanId: 'http', operationName: 'virtual' },
    ]);
    expect(laid.nodes.map((node) => node.span.id)).toEqual(['http', 'llm']);
    expect(laid.edges).toEqual([{ from: 'http', to: 'llm' }]);
  });

  test('AC-45 嵌套子图不把单个顶层运行送进复合路径', () => {
    expect(selectRunCanvas({
      graphDefinition: def,
      collectedSpans: [
        { spanId: 'outer', spanKind: 'GRAPH_RUN', parentSpanId: null, graphId: 'g1', attributes: { 'graph.id': 'g1', 'graph.definition': def } },
        { spanId: 'inner', spanKind: 'GRAPH_RUN', parentSpanId: 'outer', graphId: 'g2', attributes: { 'graph.id': 'g2' } },
      ],
    })).toBe('definition');
  });
});
