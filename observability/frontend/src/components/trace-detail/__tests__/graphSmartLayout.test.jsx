import React from 'react';
import { describe, expect, test } from 'vitest';
import { render, fireEvent, screen } from '@testing-library/react';
import { buildReplaySteps, layoutDefinitionGraph } from '../tvdModel';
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
  });
});
