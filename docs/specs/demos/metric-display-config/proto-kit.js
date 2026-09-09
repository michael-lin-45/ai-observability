/* Shared catalog helpers for metric-display-config HTML prototypes. Not product code. */
(function (w) {
  var CATALOG = w.METRIC_CATALOG || [];
  var D_ORDER = ["D1", "D2", "D3", "D4", "D5", "D6", "D7"];
  var STATUS_META = {
    AVAILABLE: { label: "已接通", tone: "ok" },
    WAITING_SOURCE: { label: "待数据源", tone: "wait" },
    WAITING_EXTERNAL: { label: "需外部输入", tone: "wait" },
    WAITING_EVALUATION: { label: "待评测", tone: "eval" },
  };
  var REASON_LABEL = {
    no_source: "无外部数据接入",
    blocked: "技术暂无法解决",
    demo_scope: "演示范围外",
  };
  var DASHBOARD_ZONES = [
    { id: "A", name: "系统健康", color: "#1677ff", cards: [
      { id: "USG-001", label: "访问用户量 (DAU)" },
      { id: "USG-002", label: "访问次数 / QPS" },
      { id: "AGT-001", label: "Agent 调用 L0/L1/L2" },
    ]},
    { id: "B", name: "AI 性能", color: "#722ed1", cards: [
      { id: "RUN-014", label: "Token 调用量" },
      { id: "RUN-004", label: "首 Token 时延 P95" },
      { id: "RUN-001", label: "系统时延 P95" },
    ]},
    { id: "C", name: "语义质量", color: "#13c2c2", cards: [
      { id: "QLT-003", label: "综合正确率" },
      { id: "QLT-021", label: "答案点赞率" },
      { id: "QLT-022", label: "答案点踩率" },
    ]},
    { id: "D", name: "业务效果", color: "#fa8c16", cards: [
      { id: "BUS-020", label: "业务办结率" },
      { id: "BUS-007", label: "引导办理点击" },
      { id: "BUS-001", label: "转人工会话" },
    ]},
    { id: "E", name: "知识检索", color: "#52c41a", cards: [
      { id: "QLT-011", label: "无有效检索占比" },
      { id: "RUN-006", label: "向量检索耗时" },
    ]},
  ];

  function byId() {
    var map = {};
    CATALOG.forEach(function (m) { map[m.id] = m; });
    return map;
  }

  function buildTree() {
    var tree = [];
    var index = {};
    CATALOG.forEach(function (m) {
      if (!index[m.d]) {
        index[m.d] = { d: m.d, label: m.dLabel, subs: [], subIndex: {} };
        tree.push(index[m.d]);
      }
      var dim = index[m.d];
      if (!dim.subIndex[m.sub]) {
        dim.subIndex[m.sub] = { name: m.sub, metrics: [] };
        dim.subs.push(dim.subIndex[m.sub]);
      }
      dim.subIndex[m.sub].metrics.push(m);
    });
    tree.sort(function (a, b) { return D_ORDER.indexOf(a.d) - D_ORDER.indexOf(b.d); });
    return tree;
  }

  function defaultVisible() {
    var vis = {};
    CATALOG.forEach(function (m) { vis[m.id] = m.status === "AVAILABLE"; });
    return vis;
  }

  function allVisible() {
    var vis = {};
    CATALOG.forEach(function (m) { vis[m.id] = true; });
    return vis;
  }

  function triState(ids, vis) {
    var on = 0;
    ids.forEach(function (id) { if (vis[id]) on += 1; });
    if (on === 0) return "off";
    if (on === ids.length) return "on";
    return "mix";
  }

  function setMany(vis, ids, value) {
    var next = Object.assign({}, vis);
    ids.forEach(function (id) { next[id] = value; });
    return next;
  }

  function dimIds(treeNode) {
    var ids = [];
    treeNode.subs.forEach(function (s) {
      s.metrics.forEach(function (m) { ids.push(m.id); });
    });
    return ids;
  }

  function subIds(subNode) {
    return subNode.metrics.map(function (m) { return m.id; });
  }

  function counts(vis) {
    var shown = 0;
    var hidden = 0;
    var byStatusShown = { AVAILABLE: 0, WAITING_SOURCE: 0, WAITING_EXTERNAL: 0, WAITING_EVALUATION: 0 };
    var byDim = {};
    CATALOG.forEach(function (m) {
      if (vis[m.id]) {
        shown += 1;
        byStatusShown[m.status] += 1;
      } else {
        hidden += 1;
      }
      byDim[m.d] = byDim[m.d] || { shown: 0, total: 0 };
      byDim[m.d].total += 1;
      if (vis[m.id]) byDim[m.d].shown += 1;
    });
    return { shown: shown, hidden: hidden, total: CATALOG.length, byStatusShown: byStatusShown, byDim: byDim };
  }

  function dashboardImpact(vis) {
    return DASHBOARD_ZONES.map(function (z) {
      var cards = z.cards.filter(function (c) { return vis[c.id]; });
      return { id: z.id, name: z.name, color: z.color, cards: cards, hidden: z.cards.length - cards.length, empty: cards.length === 0 };
    });
  }

  function monitorTabs(vis) {
    var tree = buildTree();
    return tree.map(function (d) {
      var n = dimIds(d).filter(function (id) { return vis[id]; }).length;
      return { d: d.d, label: d.label, shown: n, total: dimIds(d).length };
    });
  }

  function statusChip(status) {
    var meta = STATUS_META[status] || { label: status, tone: "wait" };
    return '<span class="chip chip-' + meta.tone + '">' + meta.label + '</span>';
  }

  function applyPreset(name) {
    if (name === "available") return defaultVisible();
    if (name === "all") return allVisible();
    if (name === "hide_eval") {
      var vis = allVisible();
      CATALOG.forEach(function (m) {
        if (m.status === "WAITING_EVALUATION") vis[m.id] = false;
      });
      return vis;
    }
    return defaultVisible();
  }

  w.MDC = {
    CATALOG: CATALOG,
    D_ORDER: D_ORDER,
    STATUS_META: STATUS_META,
    REASON_LABEL: REASON_LABEL,
    DASHBOARD_ZONES: DASHBOARD_ZONES,
    byId: byId(),
    buildTree: buildTree,
    defaultVisible: defaultVisible,
    allVisible: allVisible,
    triState: triState,
    setMany: setMany,
    dimIds: dimIds,
    subIds: subIds,
    counts: counts,
    dashboardImpact: dashboardImpact,
    monitorTabs: monitorTabs,
    statusChip: statusChip,
    applyPreset: applyPreset,
  };
})(window);
