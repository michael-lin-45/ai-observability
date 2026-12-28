import React from 'react';
import { describe, expect, test } from 'vitest';
import { render, fireEvent, screen } from '@testing-library/react';
import { buildReplaySteps, layoutDefinitionGraph, isLayerEntrySpan, collectLayerEntries } from '../tvdModel';
import { foldUnexecutedBranchClusters } from '../graphSmartLayout';
import GraphRunView from '../GraphRunView';

function buildWealthPurchaseDef() {
  return {
    graphId: 'WealthPurchaseGraph',
    nodes: [
      { id: 'extractParams', label: 'extractParams' },
      { id: 'paramRouter', label: 'paramRouter' },
      { id: 'askFundName', label: 'askFundName' },
      { id: 'resolveFundNode', label: 'resolveFundNode' },
      { id: 'askFundChoice', label: 'askFundChoice' },
      { id: 'askFundNameRetry', label: 'askFundNameRetry' },
      { id: 'riskCheckNode', label: 'riskCheckNode' },
      { id: 'askRiskWillingness', label: 'askRiskWillingness' },
      { id: 'askRiskQ1', label: 'askRiskQ1' },
      { id: 'askRiskQ2', label: 'askRiskQ2' },
      { id: 'askRiskQ3', label: 'askRiskQ3' },
      { id: 'askRiskQ4', label: 'askRiskQ4' },
      { id: 'riskScoringNode', label: 'riskScoringNode' },
      { id: 'declineNode', label: 'declineNode' },
      { id: 'batchEligibilityNode', label: 'batchEligibilityNode' },
      { id: 'amountRouter', label: 'amountRouter' },
      { id: 'askAmount', label: 'askAmount' },
      { id: 'listAccountsNode', label: 'listAccountsNode' },
      { id: 'askDebitAccount', label: 'askDebitAccount' },
      { id: 'batchAssemblyNode', label: 'batchAssemblyNode' },
      { id: 'askAmountRetry', label: 'askAmountRetry' },
      { id: 'prepareConfirmationInput', label: 'prepareConfirmationInput' },
      { id: 'confirmationSkill', label: 'confirmationSkill' },
      { id: 'authNode', label: 'authNode' },
      { id: 'submitNode', label: 'submitNode' },
      { id: 'getOrderStatusNode', label: 'getOrderStatusNode' },
      { id: 'formatResult', label: 'formatResult' },
      { id: 'fail_node', label: 'fail_node' },
      { id: 'cancelExecution', label: 'cancelExecution' },
    ],
    edges: [
      { from: '__START__', to: 'extractParams' },
      { from: 'extractParams', to: 'paramRouter' },
      { from: 'paramRouter', cond: { fund: 'resolveFundNode', ask: 'askFundName', risk: 'riskCheckNode', fail: 'fail_node' } },
      { from: 'askFundName', to: 'askFundChoice' },
      { from: 'askFundChoice', to: 'askFundNameRetry' },
      { from: 'resolveFundNode', cond: { ok: 'riskCheckNode', fail: 'fail_node', cancel: 'cancelExecution' } },
      { from: 'riskCheckNode', cond: { pass: 'batchEligibilityNode', assess: 'askRiskWillingness', fail: 'fail_node' } },
      { from: 'askRiskWillingness', cond: { yes: 'askRiskQ1', no: 'declineNode', cancel: 'cancelExecution' } },
      { from: 'askRiskQ1', to: 'askRiskQ2' },
      { from: 'askRiskQ2', to: 'askRiskQ3' },
      { from: 'askRiskQ3', to: 'askRiskQ4' },
      { from: 'askRiskQ4', to: 'riskScoringNode' },
      { from: 'riskScoringNode', to: 'batchEligibilityNode' },
      { from: 'batchEligibilityNode', cond: { ok: 'amountRouter', fail: 'fail_node' } },
      { from: 'amountRouter', cond: { ok: 'listAccountsNode', ask: 'askAmount', cancel: 'cancelExecution' } },
      { from: 'listAccountsNode', cond: { next: 'askDebitAccount', fail: 'fail_node' } },
      { from: 'askDebitAccount', to: 'batchAssemblyNode' },
      { from: 'batchAssemblyNode', cond: { ok: 'prepareConfirmationInput', retry: 'askAmountRetry', cancel: 'cancelExecution' } },
      { from: 'prepareConfirmationInput', to: 'confirmationSkill' },
      { from: 'confirmationSkill', to: 'authNode' },
      { from: 'authNode', to: 'submitNode' },
      { from: 'submitNode', to: 'getOrderStatusNode' },
      { from: 'getOrderStatusNode', to: 'formatResult' },
      { from: 'formatResult', to: '__END__' },
      { from: 'fail_node', to: '__END__' },
      { from: 'cancelExecution', to: '__END__' },
    ],
  };
}

describe('buildReplaySteps without layer entries (orchestration replay order)', () => {
  test('follows occ execution order instead of static def.nodes order when hasLayer is false', () => {
    // Static order puts summarizeNode BEFORE prepareSummary, while actual occ is conditionCheckNode -> prepareSummary -> summarizeNode
    const items = [
      { idx: 0, defNode: { id: 'planNode' }, executed: true, isLayerEntry: false },
      { idx: 1, defNode: { id: 'executeStepNode' }, executed: true, isLayerEntry: false },
      { idx: 2, defNode: { id: 'wealth_agent' }, executed: true, isLayerEntry: false },
      { idx: 3, defNode: { id: 'conditionCheckNode' }, executed: true, isLayerEntry: false },
      { idx: 4, defNode: { id: 'summarizeNode' }, executed: true, isLayerEntry: false },
      { idx: 5, defNode: { id: 'prepareSummary' }, executed: true, isLayerEntry: false },
    ];
    const edges = [
      { from: 0, to: 1 },
      { from: 1, to: 2 },
      { from: 2, to: 3 },
      { from: 3, to: 5 },
      { from: 5, to: 4 },
    ];
    const occ = ['planNode', 'executeStepNode', 'wealth_agent', 'conditionCheckNode', 'prepareSummary', 'summarizeNode'];
    const steps = buildReplaySteps(items, edges, occ);
    const nodeSeq = steps.filter((s) => s.type === 'node').map((s) => items[s.idx].defNode.id);
    expect(nodeSeq).toEqual(occ);
  });
});

describe('graphSmartLayout (20+ node WealthPurchaseGraph)', () => {
  const executed = [
    'extractParams', 'paramRouter', 'resolveFundNode', 'riskCheckNode',
    'batchEligibilityNode', 'amountRouter', 'listAccountsNode',
  ];

  test('folds unexecuted branch clusters (>=3 nodes) and prunes idle error/cancel hubs', () => {
    const def = buildWealthPurchaseDef();
    const res = foldUnexecutedBranchClusters(def, new Set(executed));
    expect(res.hasFoldableClusters).toBe(true);
    expect(res.prunedErrorHubs.map((h) => h.id).sort()).toEqual(['cancelExecution', 'fail_node']);
    expect(res.prunedHubsBySource.get('resolveFundNode')).toContain('fail_node');
    expect(res.foldedClusters.length).toBeGreaterThanOrEqual(2);
    // Risk assessment 7-node branch should be folded into one capsule
    const riskCluster = res.foldedClusters.find((c) => c.foldedNodeIds.includes('askRiskQ1'));
    expect(riskCluster).toBeTruthy();
    expect(riskCluster.foldedCount).toBe(7);
    expect(riskCluster.label).toContain('风险评估分支');
    // Total visible nodes drops dramatically from 29 to <= 13
    expect(res.def.nodes.length).toBeLessThanOrEqual(13);
  });

  test('preserves fail_node when it was actually executed', () => {
    const def = buildWealthPurchaseDef();
    const res = foldUnexecutedBranchClusters(def, new Set([...executed, 'fail_node']));
    expect(res.prunedErrorHubs.map((h) => h.id)).not.toContain('fail_node');
    expect(res.def.nodes.some((n) => n.id === 'fail_node')).toBe(true);
  });

  test('aligns executed spine nodes horizontally onto the same Y coordinate', () => {
    const def = buildWealthPurchaseDef();
    const folded = foldUnexecutedBranchClusters(def, new Set(executed));
    const laid = layoutDefinitionGraph(folded.def, { executedNodeIds: executed });
    const spineYs = executed.map((id) => laid.nodes.find((n) => n.id === id)?.y);
    expect(spineYs.every((y) => typeof y === 'number')).toBe(true);
    expect(new Set(spineYs).size).toBe(1);
  });

  test('GraphRunView renders folded pills, expands on click, shows minimap and smart-fold toggle', () => {
    const def = buildWealthPurchaseDef();
    const spans = executed.map((id, idx) => ({
      id: `sp-${id}`,
      name: id,
      nodeId: id,
      type: 'node',
      startMs: idx * 10,
      durMs: 10,
      children: [],
    }));
    const tvd = {
      traceId: '773ca25222a6724b6a5921fc7c4d9117',
      runCanvas: 'definition',
      graphDef: def,
      occ: executed,
      visits: executed,
      spans,
      totalMs: 100,
      totalDurationMs: 100,
      rootId: 'sp-extractParams',
      businessRuns: [],
    };
    render(
      <GraphRunView
        tvd={tvd}
        selectedId={null}
        onSelect={() => {}}
        graphColorMode="kind"
        onHoverSpan={() => {}}
        executedOnly={false}
        onToggleExecutedOnly={() => {}}
        onZoomChange={() => {}}
      />,
    );
    // Smart fold toggle and minimap appear
    const foldBtn = screen.getByTestId('tvd-gfold-branches');
    expect(foldBtn).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByTestId('tvd-gminimap')).toBeTruthy();

    // Folded risk cluster pill is present; askRiskQ1 is hidden until expanded
    const svg = screen.getByTestId('tvd-gsvg');
    expect(screen.queryByTestId('tvd-g-exit-badge')).toBeNull();
    expect(svg.querySelector('[data-nodeid="resolveFundNode"] title')).toHaveTextContent('fail_node');
    expect(svg.querySelector('[data-nodeid="fail_node"]')).toBeNull();
    const foldedPills = svg.querySelectorAll('[data-folded-cluster="true"]');
    expect(foldedPills.length).toBeGreaterThanOrEqual(2);
    expect(svg.querySelector('[data-nodeid="askRiskQ1"]')).toBeNull();

    // Clicking the risk pill expands it in-place
    const riskPill = [...foldedPills].find((el) => (el.textContent || '').includes('风险评估'));
    expect(riskPill).toBeTruthy();
    fireEvent.click(riskPill);
    expect(svg.querySelector('[data-nodeid="askRiskQ1"]')).toBeTruthy();

    // Clicking smart fold toggle off expands everything including fail_node
    fireEvent.click(foldBtn);
    expect(foldBtn).toHaveAttribute('aria-pressed', 'false');
    expect(svg.querySelector('[data-nodeid="fail_node"]')).toBeTruthy();
    expect(svg.querySelector('[data-nodeid="resolveFundNode"] title')).not.toHaveTextContent('可达未触发出口');
    fireEvent.click(foldBtn);
    expect(svg.querySelector('[data-nodeid="fail_node"]')).toBeNull();
    expect(svg.querySelector('[data-nodeid="resolveFundNode"] title')).toHaveTextContent('fail_node');
  });
});

describe('localized L0-DomainRouter and executed-only resume layout (43207d41)', () => {
  test('isLayerEntrySpan matches L0-DomainRouter even when display.name localizes span.name to 领域路由', () => {
    const l0 = { id: 'sp-l0', type: 'agent', name: '领域路由', operationName: 'L0-DomainRouter', s: 1 };
    expect(isLayerEntrySpan(l0)).toBe(true);
    expect(collectLayerEntries({ spans: [l0] }).map((s) => s.id)).toEqual(['sp-l0']);
  });

  test('executedOnly resume trace (askReceiver -> paramRouter) keeps L0 entry, askReceiver left of paramRouter, and diamond router shape', () => {
    const transferDef = {
      graphId: 'TransferGraph',
      nodes: [
        { id: 'extractParams', label: 'extractParams' },
        { id: 'paramRouter', label: 'paramRouter' },
        { id: 'askReceiver', label: 'askReceiver' },
        { id: 'askAmount', label: 'askAmount' },
        { id: 'askConfirm', label: 'askConfirm' },
        { id: 'executeTransfer', label: 'executeTransfer' },
        { id: 'cancelExecution', label: 'cancelExecution' },
      ],
      edges: [
        { from: '__START__', to: 'extractParams' },
        { from: 'extractParams', to: 'paramRouter' },
        { from: 'paramRouter', cond: { receiver: 'askReceiver', amount: 'askAmount', confirm: 'askConfirm', cancel: 'cancelExecution' } },
        { from: 'askReceiver', to: 'paramRouter' },
        { from: 'askAmount', to: 'paramRouter' },
        { from: 'askConfirm', to: 'executeTransfer' },
      ],
    };
    const tvd = {
      traceId: '43207d41f93832ce1f7ef36ac2b326a6',
      runCanvas: 'definition',
      graphDef: transferDef,
      occ: ['askReceiver', 'paramRouter'],
      visits: ['askReceiver', 'paramRouter'],
      spans: [
        { id: 'sp-l0', type: 'agent', name: '领域路由', operationName: 'L0-DomainRouter', s: 1, d: 19, children: [] },
        { id: 'sp-ask', type: 'node', name: 'askReceiver', nodeId: 'askReceiver', s: 25, d: 1700, children: [] },
        { id: 'sp-router', type: 'node', name: '参数路由', nodeId: 'paramRouter', s: 1726, d: 2, children: [] },
      ],
      totalMs: 1760,
      totalDurationMs: 1760,
      rootId: 'sp-l0',
      businessRuns: [],
    };
    render(
      <GraphRunView
        tvd={tvd}
        selectedId={null}
        onSelect={() => {}}
        graphColorMode="kind"
        onHoverSpan={() => {}}
        executedOnly
        onToggleExecutedOnly={() => {}}
        onZoomChange={() => {}}
      />,
    );
    const svg = screen.getByTestId('tvd-gsvg');
    const l0El = svg.querySelector('[data-nodeid="领域路由"]');
    const askEl = svg.querySelector('[data-nodeid="askReceiver"]');
    const routerEl = svg.querySelector('[data-nodeid="paramRouter"]');
    expect(l0El).toBeTruthy();
    expect(askEl).toBeTruthy();
    expect(routerEl).toBeTruthy();
    // paramRouter preserves diamond router shape even when unexecuted branches are filtered out
    expect(routerEl.getAttribute('data-router')).toBe('true');
    // Order from left to right: 领域路由 -> askReceiver -> paramRouter
    const xOf = (el) => Number(el.querySelector('rect, path')?.getAttribute('x') || el.querySelector('text')?.getAttribute('x') || 0);
    expect(xOf(l0El)).toBeLessThan(xOf(askEl));
    expect(xOf(askEl)).toBeLessThan(xOf(routerEl));
  });
});
