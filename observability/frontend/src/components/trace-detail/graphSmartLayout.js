/**
 * graphSmartLayout.js — 大图全景可读性引擎（零外部依赖、同步确定性）：
 *
 * 1. foldUnexecutedBranchClusters：
 *    - 识别未触发的全局异常/取消汇合节点（如 fail_node / cancelExecution，inDegree >= 3），
 *      剪除满屏跨列长连线，改为源节点上的轻量出口徽章元数据（prunedHubsBySource）。
 *    - 识别连续未执行的子分支连通簇（size >= 3，如风险评估 7 节点），默认折叠成单个可点击展开的分支胶囊。
 * 2. minimizeLayerCrossings：
 *    - Sugiyama Phase 3 重心交叉最小化（双向多轮 Barycenter 扫描），稳定排序、已执行节点优先贴近主干。
 * 3. alignExecutedSpineY：
 *    - 把本次实际执行的路径拉直为同一水平主干（spineY），未执行分支自然挂在主干上下两侧，消除 Z 字形折返。
 */

const ERROR_HUB_RE = /(?:^|_)(?:fail|error|cancel|abort|timeout|fallback)(?:$|_|node|execution|handler)/i;

function extractDirectedEdges(def) {
  const nodeIds = new Set((def?.nodes || []).map((n) => n.id));
  const edges = [];
  for (const e of def?.edges || []) {
    if (!e || !nodeIds.has(e.from)) continue;
    if (e.cond && typeof e.cond === 'object') {
      for (const [label, to] of Object.entries(e.cond)) {
        if (nodeIds.has(to)) edges.push({ from: e.from, to, label, isCond: true });
      }
    } else if (e.to && nodeIds.has(e.to)) {
      edges.push({ from: e.from, to: e.to, label: null, isCond: false });
    }
  }
  return edges;
}

/** 根据簇内节点名猜测简明阶段标题，无明显业务模式则回退为「首节点 等 N 节点」。 */
function inferClusterLabel(componentIds, labelById) {
  const joined = componentIds.join(' ').toLowerCase();
  const count = componentIds.length;
  if (/(?:askrisk|riskscoring|risk)/.test(joined) && count >= 3) {
    return `风险评估分支 · ${count} 节点`;
  }
  if (/(?:auth|submit|orderstatus)/.test(joined) && count >= 3) {
    return `鉴权与下单 · ${count} 节点`;
  }
  if (/(?:confirm|verifyconfirm)/.test(joined) && count >= 3) {
    return `购买确认分支 · ${count} 节点`;
  }
  if (/(?:askfund|fundchoice|fundname)/.test(joined) && count >= 3) {
    return `基金定位追问 · ${count} 节点`;
  }
  if (/(?:amount|account|debit|assembly)/.test(joined) && count >= 3) {
    return `金额与账户分支 · ${count} 节点`;
  }
  const first = labelById.get(componentIds[0]) || componentIds[0];
  return `${first} 等 ${count} 节点`;
}

/**
 * 预处理大型定义图（nodes >= 10 且存在已执行节点）：
 * - 剪除未触发的全局异常/取消汇合节点长线（保留已触发的异常路径！）
 * - 将 >= 3 节点的连续未执行子分支折叠为可点击展开的胶囊节点
 */
export function foldUnexecutedBranchClusters(def, executedIds, opts = {}) {
  const emptyMeta = {
    def,
    foldedClusters: [],
    prunedErrorHubs: [],
    prunedHubsBySource: new Map(),
    hasFoldableClusters: false,
  };
  if (!def || !Array.isArray(def.nodes) || def.nodes.length < 10) return emptyMeta;
  const execSet = executedIds instanceof Set ? executedIds : new Set(executedIds || []);
  if (execSet.size === 0) return emptyMeta;

  const foldEnabled = opts.foldEnabled !== false;
  const pruneIdleHubs = opts.pruneIdleHubs !== false;
  const expandedClusterIds = opts.expandedClusterIds instanceof Set
    ? opts.expandedClusterIds
    : new Set(opts.expandedClusterIds || []);
  const minClusterSize = opts.minClusterSize || 3;

  const nodeById = new Map(def.nodes.map((n) => [n.id, n]));
  const labelById = new Map(def.nodes.map((n) => [n.id, n.label || n.id]));
  const directed = extractDirectedEdges(def);

  const inDeg = new Map();
  const outDeg = new Map();
  def.nodes.forEach((n) => { inDeg.set(n.id, 0); outDeg.set(n.id, 0); });
  directed.forEach((e) => {
    if (e.from === e.to) return;
    inDeg.set(e.to, (inDeg.get(e.to) || 0) + 1);
    outDeg.set(e.from, (outDeg.get(e.from) || 0) + 1);
  });

  // 1) 识别未触发的全局异常/取消汇合节点（入度 >= 3 且名称匹配异常/取消，或纯终结汇合入度 >= 4）
  const prunedErrorHubSet = new Set();
  if (pruneIdleHubs) {
    for (const n of def.nodes) {
      if (execSet.has(n.id)) continue;
      const ind = inDeg.get(n.id) || 0;
      const outd = outDeg.get(n.id) || 0;
      if ((ERROR_HUB_RE.test(n.id) && ind >= 3) || (outd === 0 && ind >= 4)) {
        prunedErrorHubSet.add(n.id);
      }
    }
  }

  const prunedHubsBySource = new Map();
  if (prunedErrorHubSet.size > 0) {
    for (const e of directed) {
      if (prunedErrorHubSet.has(e.to) && !prunedErrorHubSet.has(e.from)) {
        if (!prunedHubsBySource.has(e.from)) prunedHubsBySource.set(e.from, []);
        const list = prunedHubsBySource.get(e.from);
        if (!list.includes(e.to)) list.push(e.to);
      }
    }
  }

  // 2) 在剩余未执行节点中找出连通分量（size >= minClusterSize）
  const unexecAdj = new Map();
  for (const n of def.nodes) {
    if (!execSet.has(n.id) && !prunedErrorHubSet.has(n.id)) {
      unexecAdj.set(n.id, new Set());
    }
  }
  for (const e of directed) {
    if (e.from === e.to) continue;
    if (unexecAdj.has(e.from) && unexecAdj.has(e.to)) {
      unexecAdj.get(e.from).add(e.to);
      unexecAdj.get(e.to).add(e.from);
    }
  }

  const visited = new Set();
  const components = [];
  for (const n of def.nodes) {
    if (!unexecAdj.has(n.id) || visited.has(n.id)) continue;
    const comp = [];
    const queue = [n.id];
    visited.add(n.id);
    while (queue.length) {
      const cur = queue.shift();
      comp.push(cur);
      for (const nb of unexecAdj.get(cur) || []) {
        if (!visited.has(nb)) {
          visited.add(nb);
          queue.push(nb);
        }
      }
    }
    if (comp.length >= minClusterSize) {
      // 按定义顺序保持簇内节点稳定顺序
      const orderIndex = new Map(def.nodes.map((nd, idx) => [nd.id, idx]));
      comp.sort((a, b) => (orderIndex.get(a) ?? 0) - (orderIndex.get(b) ?? 0));
      components.push(comp);
    }
  }

  const hasFoldableClusters = components.length > 0;

  // 3) 确定哪些簇当前处于折叠态
  const nodeToClusterId = new Map();
  const foldedClusters = [];
  if (foldEnabled) {
    for (const comp of components) {
      const clusterId = `__fold:${comp[0]}`;
      if (expandedClusterIds.has(clusterId)) continue;
      const label = inferClusterLabel(comp, labelById);
      const meta = {
        id: clusterId,
        label,
        foldedNodeIds: comp,
        foldedLabels: comp.map((id) => labelById.get(id) || id),
        foldedCount: comp.length,
      };
      foldedClusters.push(meta);
      comp.forEach((id) => nodeToClusterId.set(id, clusterId));
    }
  }

  if (prunedErrorHubSet.size === 0 && foldedClusters.length === 0) {
    return {
      ...emptyMeta,
      hasFoldableClusters,
    };
  }

  // 4) 重写节点列表（折叠簇在首个成员位置插入单个虚拟胶囊节点）
  const clusterById = new Map(foldedClusters.map((c) => [c.id, c]));
  const emittedClusters = new Set();
  const nextNodes = [];
  for (const n of def.nodes) {
    if (prunedErrorHubSet.has(n.id)) continue;
    const cid = nodeToClusterId.get(n.id);
    if (cid) {
      if (!emittedClusters.has(cid)) {
        emittedClusters.add(cid);
        const c = clusterById.get(cid);
        nextNodes.push({
          id: c.id,
          label: c.label,
          isFoldedCluster: true,
          foldedNodeIds: c.foldedNodeIds,
          foldedLabels: c.foldedLabels,
          foldedCount: c.foldedCount,
        });
      }
      continue;
    }
    nextNodes.push(n);
  }

  // 5) 重写边（去重、去掉指向被剪除异常汇合点的边、合并进出折叠簇的边）
  const remap = (id) => {
    if (id === '__START__' || id === '__END__') return id;
    if (prunedErrorHubSet.has(id)) return null;
    return nodeToClusterId.get(id) || id;
  };

  const seenSimple = new Set();
  const nextEdges = [];
  for (const e of def.edges || []) {
    if (e.from === '__START__') {
      const to = remap(e.to);
      if (to) nextEdges.push({ ...e, to });
      continue;
    }
    const from = remap(e.from);
    if (!from) continue;

    if (e.cond && typeof e.cond === 'object') {
      const nextCond = {};
      const seenTargets = new Set();
      for (const [k, rawTo] of Object.entries(e.cond)) {
        const to = remap(rawTo);
        if (!to || to === from) continue;
        if (to !== '__END__' && seenTargets.has(to)) continue;
        seenTargets.add(to);
        nextCond[k] = to;
      }
      if (Object.keys(nextCond).length > 0) {
        nextEdges.push({ ...e, from, cond: nextCond });
      }
    } else if (e.to) {
      const to = remap(e.to);
      if (!to || to === from) continue;
      const key = `${from}->${to}`;
      if (seenSimple.has(key)) continue;
      seenSimple.add(key);
      nextEdges.push({ ...e, from, to });
    }
  }

  return {
    def: { ...def, nodes: nextNodes, edges: nextEdges },
    foldedClusters,
    prunedErrorHubs: [...prunedErrorHubSet].map((id) => ({
      id,
      label: labelById.get(id) || id,
      inDegree: inDeg.get(id) || 0,
    })),
    prunedHubsBySource,
    hasFoldableClusters,
  };
}

/**
 * Sugiyama Phase 3：双向重心扫描（Barycenter），减少相邻列之间的边交叉。
 * - 无已执行节点且小图（<= 8 节点）保持稳定原序，避免破坏既有静态图直觉。
 * - 对多列分支图做 2 轮前向 + 后向扫描，显著减少交叉线。
 */
export function minimizeLayerCrossings(layers, byLayer, allFwd, occSet, foldedIdSet = new Set()) {
  const totalNodes = layers.reduce((sum, L) => sum + (byLayer[L]?.length || 0), 0);
  if (layers.length <= 2 || totalNodes <= 6) return;

  const layerOf = new Map();
  layers.forEach((L) => (byLayer[L] || []).forEach((id) => layerOf.set(id, L)));

  const preds = new Map();
  const succs = new Map();
  for (const e of allFwd) {
    if (e.from === e.to) continue;
    const lFrom = layerOf.get(e.from);
    const lTo = layerOf.get(e.to);
    if (lFrom == null || lTo == null || lTo <= lFrom) continue; // 只用前向边算重心
    if (!succs.has(e.from)) succs.set(e.from, []);
    succs.get(e.from).push(e.to);
    if (!preds.has(e.to)) preds.set(e.to, []);
    preds.get(e.to).push(e.from);
  }

  const indexOfPos = () => {
    const pos = new Map();
    layers.forEach((L) => {
      (byLayer[L] || []).forEach((id, idx) => pos.set(id, idx));
    });
    return pos;
  };

  const sortLayerBy = (L, neighborMap, pos) => {
    const ids = byLayer[L];
    if (!ids || ids.length <= 1) return;
    const scored = ids.map((id, origIdx) => {
      const nbs = neighborMap.get(id) || [];
      let score = origIdx;
      if (nbs.length > 0) {
        score = nbs.reduce((s, nb) => s + (pos.get(nb) ?? origIdx), 0) / nbs.length;
      }
      // 折叠胶囊轻微偏离中心（放上/下外侧），避免插进主干中间
      const foldedBias = foldedIdSet.has(id) ? 0.15 : 0;
      const execBias = occSet.has(id) ? -0.05 : 0;
      return { id, score: score + foldedBias + execBias, origIdx };
    });
    scored.sort((a, b) => (Math.abs(a.score - b.score) > 1e-6 ? a.score - b.score : a.origIdx - b.origIdx));
    byLayer[L] = scored.map((s) => s.id);
  };

  for (let pass = 0; pass < 2; pass += 1) {
    // Forward sweep: left -> right
    for (let i = 1; i < layers.length; i += 1) {
      sortLayerBy(layers[i], preds, indexOfPos());
    }
    // Backward sweep: right -> left
    for (let i = layers.length - 2; i >= 0; i -= 1) {
      sortLayerBy(layers[i], succs, indexOfPos());
    }
  }
}

/**
 * 计算各层 Y 坐标：
 * - 若有已执行节点（occSet.size > 0），将每层中的主已执行节点（及层入口）强制对齐到同一水平主干 spineY，
 *   其余未执行分支自然向上/向下展开，最后整体平移保证 minY === marginY。
 * - 若无已执行节点，沿用居中对称布局，保持与旧测试完全兼容。
 */
export function computeLayerYPositions({
  layers,
  byLayer,
  occ,
  layerEntryIds,
  extraBelowById,
  nodeGapY,
  nodeH,
  marginY,
  allFwd,
}) {
  const occSet = new Set(occ || []);
  const entrySet = new Set(layerEntryIds || []);
  const occOrder = new Map((occ || []).map((id, i) => [id, i]));
  const yById = {};

  const layerSpan = (ids) => {
    if (!ids.length) return 0;
    let y = 0;
    ids.forEach((_, i) => {
      if (i > 0) y += nodeGapY + (extraBelowById[ids[i - 1]] || 0);
    });
    return y + nodeH;
  };

  if (occSet.size === 0) {
    let totalH = 0;
    layers.forEach((L) => { totalH = Math.max(totalH, layerSpan(byLayer[L])); });
    for (const L of layers) {
      const ids = byLayer[L];
      const h = layerSpan(ids);
      let y = marginY + Math.max(0, totalH - h) / 2;
      ids.forEach((id, i) => {
        yById[id] = y;
        if (i < ids.length - 1) y += nodeGapY + (extraBelowById[id] || 0);
      });
    }
    return yById;
  }

  // 构建前向父节点映射，便于纯未执行列对齐其上游父节点的平均 Y
  const layerOf = new Map();
  layers.forEach((L) => (byLayer[L] || []).forEach((id) => layerOf.set(id, L)));
  const preds = new Map();
  for (const e of allFwd || []) {
    if (e.from === e.to) continue;
    const lf = layerOf.get(e.from);
    const lt = layerOf.get(e.to);
    if (lf != null && lt != null && lt > lf) {
      if (!preds.has(e.to)) preds.set(e.to, []);
      preds.get(e.to).push(e.from);
    }
  }

  const spineY = 0;
  for (const L of layers) {
    const ids = byLayer[L];
    if (!ids || !ids.length) continue;

    // 优先找本层的层入口或最早执行的节点作为水平主干锚点
    let anchorIdx = ids.findIndex((id) => entrySet.has(id));
    if (anchorIdx < 0) {
      let bestOrder = Infinity;
      ids.forEach((id, i) => {
        if (occSet.has(id)) {
          const ord = occOrder.get(id) ?? Infinity;
          if (ord < bestOrder) {
            bestOrder = ord;
            anchorIdx = i;
          }
        }
      });
    }

    if (anchorIdx >= 0) {
      // 主干节点钉在 spineY，其上方节点向上堆叠，下方节点向下堆叠
      yById[ids[anchorIdx]] = spineY;
      for (let i = anchorIdx - 1; i >= 0; i -= 1) {
        yById[ids[i]] = yById[ids[i + 1]] - (nodeGapY + (extraBelowById[ids[i]] || 0));
      }
      for (let i = anchorIdx + 1; i < ids.length; i += 1) {
        yById[ids[i]] = yById[ids[i - 1]] + (nodeGapY + (extraBelowById[ids[i - 1]] || 0));
      }
    } else {
      // 纯未执行列：以所有上游父节点的平均 Y 为中心展开（无父节点则以 spineY 为中心）
      const parentYs = [];
      ids.forEach((id) => {
        (preds.get(id) || []).forEach((p) => {
          if (yById[p] != null) parentYs.push(yById[p]);
        });
      });
      const centerY = parentYs.length
        ? parentYs.reduce((a, b) => a + b, 0) / parentYs.length
        : spineY;
      const span = layerSpan(ids);
      let y = centerY - (span - nodeH) / 2;
      ids.forEach((id, i) => {
        yById[id] = y;
        if (i < ids.length - 1) y += nodeGapY + (extraBelowById[id] || 0);
      });
    }
  }

  // 整体平移使最小 y === marginY
  const allYs = Object.values(yById);
  if (allYs.length) {
    const minY = Math.min(...allYs);
    const shift = marginY - minY;
    for (const id of Object.keys(yById)) {
      yById[id] += shift;
    }
  }
  return yById;
}
