import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const scriptDir = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(scriptDir, '..');
const specsDir = path.join(repoRoot, 'docs', 'specs');
const sourceFragmentPath = path.join(specsDir, 'trace-detail-v3.fragment.html');
const sourceHostPath = path.join(specsDir, '可观测DEMO-v25.7-WorkBuddy-0828.html');
const fragmentPath = path.join(specsDir, 'trace-detail-v4.fragment.html');
const hostPath = path.join(specsDir, '可观测DEMO-v25.8-WorkBuddy-0829.html');
const standalonePath = path.join(specsDir, 'trace-detail-standalone-v4.html');

function replaceBlock(source, startMarker, endMarker, replacement) {
  const start = source.indexOf(startMarker);
  const end = source.indexOf(endMarker, start + startMarker.length);
  if (start < 0 || end < 0) {
    throw new Error(`Unable to replace block: ${startMarker} -> ${endMarker}`);
  }
  return source.slice(0, start) + replacement + source.slice(end + endMarker.length);
}

function replaceOnce(source, before, after) {
  const count = source.split(before).length - 1;
  if (count !== 1) throw new Error(`Expected one replacement for ${before.slice(0, 80)}, found ${count}`);
  return source.replace(before, after);
}

const code = (value) => value.replaceAll('§{', '${').replaceAll('\\`', '`');

let fragment = fs.readFileSync(sourceFragmentPath, 'utf8');
fragment = fragment
  .replaceAll('TraceDetailV3', 'TraceDetailV4')
  .replaceAll('v3.0 补全版', 'v4.0 聚焦双轨版')
  .replace('data-standalone-url="trace-detail-standalone-v3.html"', 'data-standalone-url="trace-detail-standalone-v4.html"');

const v4Css = String.raw`
/* ── TraceDetailV4：聚焦双轨视觉覆盖 ── */
#traceDrawerV2{--tvd-pane:60%;--tvd-tree:42%;background:#f3f5f7;color:#172033;font-size:13px}
.tvd-head{min-height:56px;padding:10px 18px;gap:10px;flex-wrap:nowrap;border-bottom-color:#e5e9ef}
.tvd-title{font-size:16px;min-width:0}.tvd-title-label{white-space:nowrap}.tvd-title .tvd-mono{font-size:11px;margin-left:4px}
.tvd-head-actions{gap:6px}.tvd-head .tvd-chip{padding:2px 8px}
.tvd-ghost,.tvd-x{min-height:30px;border-radius:6px;font-weight:600}.tvd-x{width:auto;padding:0 10px;font-size:12px}
.tvd-stats{min-height:38px;padding:6px 18px;gap:8px;background:#fbfcfd;border-bottom-color:#e8ecf1;flex-wrap:nowrap}
.tvd-primary-fact{display:inline-flex;align-items:baseline;gap:6px;padding:3px 9px;border-radius:6px;color:#5b6678;background:#fff;border:1px solid #e7ebf0}
.tvd-primary-fact b{font-size:13px;color:#172033}.tvd-primary-fact.emphasis{border-color:#f3d38b;background:#fffbeb;color:#8a5a08}
.tvd-toolbar{min-height:50px;padding:8px 18px;gap:8px;flex-wrap:nowrap;border-bottom-color:#e5e9ef;overflow:visible}
.tvd-viewbtns{background:#eef1f5;border-radius:7px;padding:3px}.tvd-vbtn{min-height:30px;padding:4px 14px;border-radius:5px}
.tvd-search{width:230px;min-height:32px;margin-left:auto;border-radius:6px;background:#fbfcfd}
.tvd-menu-wrap{position:relative;flex:none}.tvd-menu-button{min-height:32px;padding:4px 11px;border:1px solid #d8dee8;border-radius:6px;background:#fff;color:#344054;font-size:12px;font-weight:600;cursor:pointer}
.tvd-menu-button:hover,.tvd-menu-button[aria-expanded="true"]{border-color:#8eb8ee;color:#0958d9;background:#f5f9ff}
.tvd-menu{position:absolute;right:0;top:38px;z-index:30;width:260px;padding:8px;background:#fff;border:1px solid #dfe4eb;border-radius:9px;box-shadow:0 12px 32px rgba(31,42,68,.16)}
.tvd-menu[hidden]{display:none}.tvd-menu-section{padding:5px 4px}.tvd-menu-section+.tvd-menu-section{border-top:1px solid #eef1f4;margin-top:4px;padding-top:9px}
.tvd-menu-title{display:flex;justify-content:space-between;align-items:center;margin:0 4px 5px;color:#7a8494;font-size:11px;font-weight:700;letter-spacing:.04em}
.tvd-menu label{display:flex;align-items:center;gap:8px;min-height:30px;padding:4px 6px;border-radius:5px;color:#344054;font-size:12px;cursor:pointer}.tvd-menu label:hover{background:#f6f8fb}
.tvd-menu input{accent-color:#1677ff}.tvd-menu-count{margin-left:auto;color:#98a2b3;font:11px Consolas,monospace}.tvd-menu-action{width:100%;min-height:30px;text-align:left;padding:4px 7px;border:0;border-radius:5px;background:#fff;color:#344054;font-size:12px;cursor:pointer}.tvd-menu-action:hover{background:#f6f8fb;color:#0958d9}
.tvd-main{gap:0}.tvd-left,.tvd-detail{border-color:#dfe4eb;box-shadow:0 1px 2px rgba(31,42,68,.04)}
.tvd-left{margin:10px 0 10px 10px;border-radius:8px 0 0 8px}.tvd-detail{margin:10px 10px 10px 0;border-radius:0 8px 8px 0;min-width:350px}.tvd-resizer{background:#f3f5f7;border-left:1px solid #e2e7ed;border-right:1px solid #e2e7ed}
.tvd-column-heads{position:sticky;top:0;z-index:8;display:grid;grid-template-columns:var(--tvd-tree) 1fr;height:36px;border-bottom:1px solid #dfe4eb;background:#fff}
.tvd-column-head{display:flex;align-items:center;gap:7px;padding:0 10px;font-size:11px;font-weight:700;color:#5b6678;letter-spacing:.03em}
.tvd-column-head.structure{background:#f7f8fa;border-right:1px solid #d7dde5}.tvd-column-head.time{background:#fff}.tvd-column-count{font:10px Consolas,monospace;color:#98a2b3;font-weight:500}
.tvd-column-action{margin-left:auto;border:0;background:none;color:#667085;font-size:11px;cursor:pointer;padding:3px 5px;border-radius:4px}.tvd-column-action:hover{background:#e9edf2;color:#0958d9}
.tvd-axiswrap{top:36px;margin-left:var(--tvd-tree);background:#fff;border-bottom-color:#e5e9ef}.tvd-e2etag{color:#8a5a08;background:#fffbeb;border-color:#f3d38b}
.tvd-row{grid-template-columns:var(--tvd-tree) 1fr;min-height:38px;border-bottom-color:#edf0f3}.tvd-structure-cell{background:#fafbfc;border-right:1px solid #d7dde5;padding-top:4px;padding-bottom:4px}.tvd-time-cell{background:#fff}
.tvd-row:hover .tvd-structure-cell{background:#f3f6f9}.tvd-row:hover .tvd-time-cell{background:#fbfdff}.tvd-row.selrow{background:transparent;box-shadow:none}.tvd-row.selrow .tvd-structure-cell{background:#eaf3ff;box-shadow:inset 3px 0 0 #1677ff}.tvd-row.selrow .tvd-time-cell{background:#f4f8ff}
.tvd-kbadge{background:#fff!important;color:var(--kind,#475467)!important;border:1px solid var(--kind,#98a2b3);font-size:10px;font-weight:650;padding:1px 5px}.tvd-name{color:#263142}.tvd-mini{font-size:11px}.tvd-modeltag,.tvd-cachetag,.tvd-subtag{background:#fff}
.tvd-bar{top:10px;height:16px;background:#718096;border-color:#5f6f82;color:#fff}.tvd-bar.grp{background-color:#718096;background-image:repeating-linear-gradient(-45deg,transparent,transparent 4px,rgba(255,255,255,.18) 4px,rgba(255,255,255,.18) 8px)}.tvd-bar.criticalbar{background:#315f91;border-color:#244a70}.tvd-bar.selectedbar{background:#1677ff;border-color:#0958d9;outline:2px solid rgba(22,119,255,.2);outline-offset:1px}.tvd-bar.errbar{background:#ef4444;border-color:#dc2626;outline:none}.tvd-topn{background:#fff3cd;color:#8a5a08}
.tvd-gtools{min-height:42px;border-bottom:1px solid #edf0f3;background:#fff}.tvd-gwrap{background:#f8fafc}.tvd-gseg{box-shadow:none;border-color:#dfe4eb}
.tvd-dhead{padding:16px 16px 12px;border-bottom-color:#e5e9ef;background:#fff}.tvd-dtitle{font-size:15px}.tvd-dmeta{gap:5px}.tvd-tag{background:#f7f8fa;border-color:#e2e7ed;color:#536074}.tvd-dactions{margin-top:12px}.tvd-dbtn{min-height:30px;border-radius:6px;padding:4px 10px;font-weight:600}.tvd-dtabs{padding:0 10px;gap:6px}.tvd-dtab{min-height:38px;padding:9px 10px}.tvd-dbody{padding:14px 16px 36px;background:#fff}
.tvd-attribute-group{border:1px solid #e1e6ed;border-radius:8px;margin-bottom:10px;overflow:hidden;background:#fff}.tvd-attribute-group summary{display:flex;align-items:center;gap:8px;min-height:38px;padding:8px 10px;background:#f7f8fa;color:#344054;font-size:12px;font-weight:700;cursor:pointer;list-style:none}.tvd-attribute-group summary::-webkit-details-marker{display:none}.tvd-attribute-group summary::before{content:'›';font-size:16px;color:#7a8494;transform:rotate(90deg)}.tvd-attribute-group:not([open]) summary::before{transform:none}.tvd-attribute-count{margin-left:auto;color:#667085;font:10px Consolas,monospace;background:#fff;border:1px solid #e1e6ed;border-radius:9px;padding:1px 6px}
.tvd-attribute-table{width:100%;border-collapse:collapse;table-layout:fixed;font-size:12px}.tvd-attribute-table th{height:30px;padding:6px 9px;text-align:left;background:#fcfcfd;color:#7a8494;font-size:10px;font-weight:700;border-top:1px solid #e9edf2;border-bottom:1px solid #e9edf2}.tvd-attribute-table th:nth-child(1){width:42%}.tvd-attribute-table th:nth-child(3){width:52px;text-align:center}.tvd-attribute-table td{padding:7px 9px;border-bottom:1px solid #edf0f3;vertical-align:top;word-break:break-word}.tvd-attribute-table tr:last-child td{border-bottom:0}.tvd-attribute-table tbody tr:nth-child(even){background:#fafbfc}.tvd-attribute-key{font:11px/1.45 Consolas,monospace;color:#0958d9}.tvd-attribute-value{font:11px/1.5 Consolas,monospace;color:#475467}.tvd-attribute-copy{border:0;background:none;color:#667085;font-size:11px;cursor:pointer;padding:2px 4px;border-radius:4px}.tvd-attribute-copy:hover{background:#edf4ff;color:#0958d9}
.tvd-row.kind-hidden,#tvd-gsvg .gnodedata.object-hidden{display:none}.gnodedata[role="button"]:focus{outline:none}.gnodedata[role="button"]:focus .g-box{stroke:#1677ff;stroke-width:3}
.tvd-footnote{padding:6px 18px;color:#7a8494;background:#f7f8fa}.tvd-empty{padding:30px;color:#7a8494}
@media(max-width:1099px){#traceDrawerV2{--tvd-pane:48%}.tvd-search{width:180px}.tvd-detail{min-width:330px}}
@media(max-width:760px){.tvd-head{flex-wrap:wrap}.tvd-head-actions{width:100%;margin-left:0}.tvd-toolbar{flex-wrap:wrap}.tvd-search{order:2;width:100%;margin-left:0}.tvd-main{flex-direction:column;overflow:auto}.tvd-left,.tvd-detail{width:auto!important;min-width:0;margin:8px;border-radius:8px;flex:none}.tvd-left{min-height:48vh}.tvd-detail{min-height:52vh}.tvd-resizer{display:none}.tvd-column-heads,.tvd-row{min-width:680px}.tvd-axiswrap{min-width:394px}.tvd-menu{left:0;right:auto}.tvd-menu-wrap:last-child .tvd-menu{left:auto;right:0}}
`;
fragment = replaceOnce(fragment, '</style>', `${v4Css}\n</style>`);

const focusedHeader = String.raw`<div class="tvd-head">
  <div class="tvd-title" id="tvd-dialog-title"><span class="tvd-title-label">链路详情 · wealth.consult</span><span class="tvd-mono" id="tvd-trace-id">trc_c3d4e5f6</span></div>
  <span class="tvd-chip ok">已完成</span>
  <div class="tvd-head-actions">
    <span class="tvd-hint">ESC 返回列表 · 选择结果跨视图联动</span>
    <a class="tvd-ghost" id="tvd-newtab" href="#" target="_blank" rel="noopener">新页签打开</a>
    <button class="tvd-x" id="tvd-close" title="返回列表 (ESC)">关闭</button>
  </div>
</div>
<div class="tvd-stats" id="tvd-stats" aria-label="Trace 核心指标"></div>
<div class="tvd-toolbar">
  <div class="tvd-viewbtns" role="tablist" aria-label="Trace 主视图">
    <button class="tvd-vbtn on" data-v="wf" id="tvd-tabwf" role="tab" aria-selected="true">瀑布分析</button>
    <button class="tvd-vbtn" data-v="graph" id="tvd-tabgraph" role="tab" aria-selected="false">Graph 运行</button>
  </div>
  <input class="tvd-search" id="tvd-search" aria-label="搜索 Span" placeholder="搜索 Span、节点或模型">
  <div class="tvd-menu-wrap">
    <button class="tvd-menu-button" id="tvd-object-menu-button" type="button" aria-haspopup="dialog" aria-expanded="false" aria-controls="tvd-object-menu">全部对象</button>
    <div class="tvd-menu" id="tvd-object-menu" role="dialog" aria-label="对象筛选" hidden><div id="tvd-object-groups"></div></div>
  </div>
  <div class="tvd-menu-wrap">
    <button class="tvd-menu-button" id="tvd-display-menu-button" type="button" aria-haspopup="dialog" aria-expanded="false" aria-controls="tvd-display-menu">显示模式</button>
    <div class="tvd-menu" id="tvd-display-menu" role="dialog" aria-label="显示模式" hidden>
      <div class="tvd-menu-section" id="tvd-menu-diagnosis">
        <div class="tvd-menu-title"><span>诊断重点</span></div>
        <label><input type="checkbox" id="tvd-mode-errors">仅看错误</label>
        <label><input type="checkbox" id="tvd-mode-critical">关键路径</label>
        <label><input type="checkbox" id="tvd-mode-slow" checked>最慢调用标记</label>
        <label><input type="checkbox" id="tvd-mode-tree">纯结构</label>
        <label><input type="checkbox" id="tvd-mode-compact">紧凑密度</label>
      </div>
      <div class="tvd-menu-section tvd-graph-only" id="tvd-menu-graph" hidden>
        <div class="tvd-menu-title"><span>Graph 运行</span></div>
        <button class="tvd-menu-action" id="tvd-gcolor" type="button">按状态着色</button>
        <button class="tvd-menu-action" id="tvd-gstep" type="button">单步回放</button>
      </div>
      <div class="tvd-menu-section">
        <div class="tvd-menu-title"><span>详情布局</span></div>
        <label><input type="radio" name="tvd-layout" value="std" checked>标准</label>
        <label><input type="radio" name="tvd-layout" value="detail">详情优先</label>
        <label><input type="radio" name="tvd-layout" value="zen">全屏详情</label>
      </div>
    </div>
  </div>
</div>
<div class="tvd-main">`;
fragment = replaceBlock(fragment, '<div class="tvd-head">', '<div class="tvd-main">', focusedHeader);

const focusedWaterfall = String.raw`<div class="tvd-scroller" id="tvd-wfview">
      <div class="tvd-column-heads" role="row">
        <div class="tvd-column-head structure" id="tvd-structure-head" role="columnheader"><span>结构</span><span class="tvd-column-count">23 SPANS</span><button class="tvd-column-action" id="tvd-collapseall" type="button">全部折叠</button></div>
        <div class="tvd-column-head time" id="tvd-time-head" role="columnheader"><span>时长分布</span><span class="tvd-column-count">E2E 11.52s</span></div>
      </div>
      <div class="tvd-axiswrap">
        <span class="tvd-e2etag">E2E 首响 9.40s</span>
        <div class="tvd-axis" id="tvd-axis"></div>
      </div>
      <div class="tvd-stage" id="tvd-stage">
        <div class="tvd-e2eline" id="tvd-e2eline" data-label="E2E 首响 9.40s"></div>
        <div id="tvd-rows"></div>
      </div>
      <div class="tvd-endmark">END</div>
    </div>`;
fragment = replaceBlock(fragment, '<div class="tvd-scroller" id="tvd-wfview">', '<div class="tvd-gwrap" id="tvd-graphview">', `${focusedWaterfall}\n    <div class="tvd-gwrap" id="tvd-graphview">`);
fragment = fragment
  .replace('<button class="tvd-tgl" id="tvd-replay">▶ 按执行时序回放</button>', '<button class="tvd-tgl" id="tvd-replay">执行路径回放</button>')
  .replace('<span>Run 8f3a12c4 · COMPLETED</span>', '<span>Run 8f3a12c4 · COMPLETED</span><span id="tvd-glegend" hidden aria-label="Graph 节点类型图例"></span>')
  .replaceAll('⏸ 业务中断', '业务中断')
  .replace('<button class="tvd-tgl tvd-zenpill" id="tvd-unzen">⤡ 显示结构区</button>', '<button class="tvd-tgl tvd-zenpill" id="tvd-unzen">显示结构区</button>')
  .replace('<div class="tvd-readhead"><b id="tvd-readtitle">单条内容全屏阅读</b><button class="tvd-x" id="tvd-readclose" style="margin-left:auto">✕</button></div>', '<div class="tvd-readhead"><b id="tvd-readtitle">单条内容全屏阅读</b><button class="tvd-x" id="tvd-readclose" style="margin-left:auto">关闭</button></div>');

const focusedStatsAndFilters = code(String.raw`function renderStats(){
 $('tvd-stats').innerHTML=
  \`<span class="tvd-primary-fact">E2E 总耗时 <b>§{fmtD(BYID[ROOT].d)}</b></span>\`+
  \`<span class="tvd-primary-fact emphasis" title="Agent 入口收到请求至首次返回用户">E2E 首响 <b>§{fmtD(E2E_FIRST_MS)}</b></span>\`;
}
function renderObjectMenu(){
 const cnt={};SPANS.forEach(s=>cnt[s.type]=(cnt[s.type]||0)+1);
 const groups=[['编排',['graph','node','agent']],['AI 调用',['llm','embedding','retrieval','skill']],['外部与系统',['mcp','tool','guardrail','http','db','other']]];
 const host=$('tvd-object-groups');
 host.innerHTML=groups.map(([title,types])=>{
  const available=types.filter(type=>cnt[type]);if(!available.length)return '';
  return \`<div class="tvd-menu-section"><div class="tvd-menu-title"><span>§{title}</span></div>§{available.map(type=>\`<label><input type="checkbox" data-kind="§{type}" §{filterType[type]?'checked':''}><span>§{KIND[type].label}</span><span class="tvd-menu-count">§{cnt[type]}</span></label>\`).join('')}</div>\`;
 }).join('');
  host.querySelectorAll('input[data-kind]').forEach(input=>input.addEventListener('change',()=>{
   filterType[input.dataset.kind]=input.checked;updateObjectMenuLabel();applyObjectFilters();
 }));
 updateObjectMenuLabel();
}
function updateObjectMenuLabel(){
 const active=Object.keys(filterType).filter(type=>filterType[type]&&SPANS.some(s=>s.type===type)).length;
 const total=Object.keys(filterType).filter(type=>SPANS.some(s=>s.type===type)).length;
 $('tvd-object-menu-button').textContent=active===total?'全部对象':\`已选 §{active} 类\`;
}
function applyObjectFilters(){
 applyDim();
 if(!gInit)return;
 document.querySelectorAll('#tvd-gsvg .gnodedata[data-kind]').forEach(node=>{
  const hidden=filterType[node.dataset.kind]===false;
  node.classList.toggle('object-hidden',hidden);
  node.setAttribute('aria-hidden',String(hidden));
  node.setAttribute('tabindex',hidden?'-1':'0');
 });
}

/* ═══════════ 行渲染 ═══════════ */`);
fragment = replaceBlock(fragment, 'function renderStats(){', '/* ═══════════ 行渲染 ═══════════ */', focusedStatsAndFilters);

fragment = replaceBlock(fragment, 'function previewOf(s){', 'function barGeom(sp){', 'function barGeom(sp){');

const focusedRows = code(String.raw`function rowHTML(s,depth){
 const kids=children(s.id),isRoot=s.id===ROOT,open=!collapsedAll&&exp.has(s.id);
 let extra='';
 if(!isRoot){
  if(s.sub)extra+=\`<span class="tvd-subtag">§{s.sub}</span>\`;
  if(s.grp)extra+=\`<span class="tvd-subtag">循环 ×§{s.grp}</span>\`;
  if(fSlowOn()&&SLOWSET.has(s.id))extra+=\`<span class="tvd-slowb" title="本 Trace 最慢 TOP-§{SLOWSET.size}">慢 §{SLOWSET.get(s.id)+1}</span>\`;
  if(s.cache)extra+=\`<span class="tvd-cachetag">cache §{s.cache}</span>\`;
 }
 if(s.err)extra+='<span style="color:#dc2626;font-weight:700">失败</span>';
 let met='';
 if(!isRoot&&s.grp)met=\`<span class="tvd-tok">↑§{fmtTok(s._aggTok[0])} ↓§{fmtTok(s._aggTok[1])}</span>\`;
 else if(!isRoot)met=(s.tok?\`<span class="tvd-tok">↑§{fmtTok(s.tok[0])}</span>\`:'')+(s.model?\`<span class="tvd-modeltag">§{s.model}</span>\`:'')+(s.cost&&!s.tok?\`<span class="tvd-tok">§{money(s.cost)}</span>\`:'');
 const kind=KIND[isRoot?'graph':s.type];
 return \`<div class="tvd-row" data-id="§{s.id}" data-type="§{s.type}" role="button" tabindex="0" aria-label="§{esc(kind.label+' '+s.name+' '+fmtD(s.d))}">
  <div class="tvd-cl tvd-structure-cell" style="padding-left:§{depth*15}px">
   <span class="tvd-twisty §{kids.length?(open?'open':''):'leaf'}" data-tw="§{s.id}">§{kids.length?'▶':''}</span>
   <span class="tvd-kbadge" title="§{kind.en}" style="--kind:§{kind.c}">§{kind.label}</span>
   <span class="tvd-name §{isRoot?'rootname':''}">§{esc(s.name)}</span>§{extra}<span class="tvd-mini">§{met||''}<span class="du">§{fmtD(s.d)}</span></span>
  </div>
  <div class="tvd-cr tvd-time-cell">§{railHTML(s,isRoot)}</div>
 </div>\`;
}
function railHTML(s,isRoot){
 if(isRoot)return '';
 const g=barGeom(s),slowHit=fSlowOn()&&SLOWSET.has(s.id),critical=fCp()&&CP.has(s.id);
 let inner='';
 if(s.stream&&s.ttft!=null)inner=\`<i class="tvd-ttdot" style="left:§{(s.ttft/s.d*100).toFixed(1)}%" title="模型首 token §{(s.ttft/1000).toFixed(2)}s"></i>\`;
 if(slowHit)inner=\`<span class="tvd-topn">§{SLOWSET.get(s.id)+1}</span>§{inner}\`;
 return \`<div class="tvd-bar§{s.err?' errbar':''}§{critical?' criticalbar':''}§{selected===s.id?' selectedbar':''}§{s.grp?' grp':''}§{s.err?' errtick':''}" data-id="§{s.id}" style="left:§{g.left};width:§{g.width}" title="§{esc(s.name)}">§{inner}</div>\`;
}
function renderRows(){`);
fragment = replaceBlock(fragment, 'function rowHTML(s,depth){', 'function renderRows(){', focusedRows);
fragment = replaceOnce(fragment, "function fCp(){return document.getElementById('tvd-cp').classList.contains('on');}", "function fCp(){return !!document.getElementById('tvd-mode-critical')?.checked;}");
fragment = replaceOnce(fragment, "function fSlowOn(){return document.getElementById('tvd-slow').classList.contains('on');}", "function fSlowOn(){return !!document.getElementById('tvd-mode-slow')?.checked;}");
fragment = replaceOnce(fragment, "if(filterType[s.type]===false)cls+='dim ';", "if(filterType[s.type]===false)cls+='kind-hidden ';");
fragment = replaceOnce(fragment, 'const treePct=56,firstPct=', 'const treePct=42,firstPct=');
fragment = replaceOnce(fragment, "function badge(t,size){const k=KIND[t];return `<span class=\"tvd-kbadge\" title=\"${k.en}\" style=\"background:${k.c}\">${k.label}</span>`}", "function badge(t,size){const k=KIND[t];return `<span class=\"tvd-kbadge\" title=\"${k.en}\" style=\"--kind:${k.c}\">${k.label}</span>`}");
fragment = replaceOnce(fragment, "function maskChips(){return `<span class=\"tvd-maskchip\" title=\"采集侧统一脱敏策略生效（masking.applied=true）\">🔒 已脱敏</span>`}", "function maskChips(){return `<span class=\"tvd-maskchip\" title=\"采集侧统一脱敏策略生效（masking.applied=true）\">已脱敏</span>`}");

const attributeBranch = code(String.raw` }else if(curTab==='at'){
  h=attrsOf(s).map(([title,attrs],index)=>{
   const rows=Object.entries(attrs);if(!rows.length)return '';
   return \`<details class="tvd-attribute-group" §{index===0?'open':''}><summary><span>§{esc(title)}</span><span class="tvd-attribute-count">§{rows.length} 字段</span></summary><table class="tvd-attribute-table"><thead><tr><th>属性</th><th>值</th><th>操作</th></tr></thead><tbody>§{rows.map(([key,value])=>\`<tr><td class="tvd-attribute-key">§{esc(key)}</td><td class="tvd-attribute-value">§{esc(String(value))}</td><td><button class="tvd-attribute-copy" type="button" data-copy-value="§{esc(String(value))}" aria-label="复制 §{esc(key)}">复制</button></td></tr>\`).join('')}</tbody></table></details>\`;
  }).join('');
 }else{
  h=eventsOf`);
fragment = replaceBlock(fragment, " }else if(curTab==='at'){", " }else{\n  h=eventsOf", attributeBranch);

const attributeBinding = String.raw`function bindAttributeCopyButtons(host){
 host.querySelectorAll('.tvd-attribute-copy').forEach(button=>button.onclick=async()=>{
  try{await navigator.clipboard.writeText(button.dataset.copyValue||'');button.textContent='已复制';setTimeout(()=>button.textContent='复制',900);}catch(e){button.textContent='复制失败';}
 });
}
function renderDetail(id){`;
fragment = replaceOnce(fragment, 'function renderDetail(id){', attributeBinding);
fragment = replaceOnce(fragment, ' bindReaderButtons(el);\n}', ' bindReaderButtons(el);\n bindAttributeCopyButtons(el);\n}');
fragment = fragment
  .replace('<button class="tvd-dbtn" id="tvd-dloc">⤢ 在瀑布中定位</button>', '<button class="tvd-dbtn" id="tvd-dloc">在瀑布中定位</button>')
  .replace('<button class="tvd-dbtn" id="tvd-dcopy">⧉ 复制 JSON</button>', '<button class="tvd-dbtn" id="tvd-dcopy">复制 JSON</button>')
  .replace("this.textContent='✓ 已复制';setTimeout(()=>this.textContent='⧉ 复制 JSON',900);", "this.textContent='已复制';setTimeout(()=>this.textContent='复制 JSON',900);");

const rootMetaBefore = "   ${s.grp?`<span class=\"tvd-tag\">循环组 ×${s.grp}</span>`:''}\n   <span class=\"tvd-maskchip\">🔒 IO 已脱敏</span>";
const rootMetaAfter = "   ${s.grp?`<span class=\"tvd-tag\">循环组 ×${s.grp}</span>`:''}\n   ${s.id===ROOT?`<span class=\"tvd-tag\">Tokens ↑${fmtTok(tIn)} ↓${fmtTok(tOut)} · 缓存 ${fmtTok(tCache)}</span><span class=\"tvd-tag\">成本 ${money(tCost)} · CNY DEMO</span><span class=\"tvd-tag\">thread ${TRACE.threadId}</span><span class=\"tvd-tag\">${TRACE.ts} · 用户 ${TRACE.user}</span>`:''}\n   <span class=\"tvd-maskchip\">IO 已脱敏</span>";
fragment = replaceOnce(fragment, rootMetaBefore, rootMetaAfter);

const interactionBlock = String.raw`function setView(v){
 curView=v;
 const rootEl=$('traceDrawerV2');rootEl.classList.toggle('graph-mode',v==='graph');
 $('tvd-graphview').style.display=v==='graph'?'block':'none';
 $('tvd-wfview').style.display=v==='graph'?'none':'block';
 $('tvd-tabwf').classList.toggle('on',v==='wf');$('tvd-tabwf').setAttribute('aria-selected',String(v==='wf'));
 $('tvd-tabgraph').classList.toggle('on',v==='graph');$('tvd-tabgraph').setAttribute('aria-selected',String(v==='graph'));
 $('tvd-menu-graph').hidden=v!=='graph';
 ['tvd-mode-critical','tvd-mode-tree'].forEach(id=>$(id).disabled=v==='graph');
 if(v==='graph')initGraphOnce();
  applyObjectFilters();syncHash(true);
}
$('tvd-tabwf').onclick=()=>setView('wf');
$('tvd-tabgraph').onclick=()=>setView('graph');
function setPreset(p){
 const rootEl=$('traceDrawerV2'),pane=p==='std'?'60%':p==='detail'?'35%':'0px';layoutPreset=p;
 rootEl.style.setProperty('--tvd-pane',pane);rootEl.dataset.layout=p;
 rootEl.classList.toggle('zen',p==='zen');rootEl.classList.toggle('detail-preset',p==='detail');
 $('tvd-left').classList.toggle('zenhide',p==='zen');
 try{localStorage.setItem('tvd.layout',p)}catch(e){}
 document.querySelectorAll('input[name="tvd-layout"]').forEach(input=>input.checked=input.value===p);
 renderAxis();syncHash(true);
}
$('tvd-unzen').onclick=()=>setPreset('std');
try{setPreset(localStorage.getItem('tvd.layout')||'std')}catch(e){setPreset('std')}
(function(){const rz=$('tvd-resizer');let on=false;
 rz.addEventListener('pointerdown',e=>{on=true;rz.setPointerCapture(e.pointerId);});
 rz.addEventListener('pointermove',e=>{if(!on)return;const rootRect=$('traceDrawerV2').getBoundingClientRect();const pct=Math.min(78,Math.max(24,(e.clientX-rootRect.left)/rootRect.width*100));$('traceDrawerV2').style.setProperty('--tvd-pane',pct.toFixed(1)+'%');renderAxis();});
 rz.addEventListener('pointerup',()=>{on=false;});rz.addEventListener('dblclick',()=>setPreset(layoutPreset));
})();
const menuPairs=[['tvd-object-menu-button','tvd-object-menu'],['tvd-display-menu-button','tvd-display-menu']];
 function closeMenus(except,restoreFocus=false){menuPairs.forEach(([buttonId,menuId])=>{if(menuId===except)return;const wasOpen=!$(menuId).hidden;$(menuId).hidden=true;$(buttonId).setAttribute('aria-expanded','false');if(wasOpen&&restoreFocus)$(buttonId).focus();});}
 menuPairs.forEach(([buttonId,menuId])=>$(buttonId).onclick=e=>{e.stopPropagation();const open=$(menuId).hidden;closeMenus();$(menuId).hidden=!open;$(buttonId).setAttribute('aria-expanded',String(open));if(open)requestAnimationFrame(()=>$(menuId).querySelector('input,button')?.focus());});
document.addEventListener('click',e=>{if(!e.target.closest('.tvd-menu-wrap'))closeMenus();});
$('tvd-collapseall').onclick=function(){collapsedAll=!collapsedAll;if(!collapsedAll)exp=new Set(['s1']);this.textContent=collapsedAll?'展开根节点':'全部折叠';rerenderAll();};
$('tvd-mode-errors').addEventListener('change',e=>{fErr=e.target.checked;rerenderAll();});
$('tvd-mode-critical').addEventListener('change',()=>rerenderAll());
$('tvd-mode-slow').addEventListener('change',()=>rerenderAll());
$('tvd-mode-tree').addEventListener('change',e=>{$('traceDrawerV2').classList.toggle('tree-only',e.target.checked);renderAxis();});
$('tvd-mode-compact').addEventListener('change',e=>{$('traceDrawerV2').classList.toggle('compact',e.target.checked);});
document.querySelectorAll('input[name="tvd-layout"]').forEach(input=>input.addEventListener('change',()=>{if(input.checked)setPreset(input.value);}));
$('tvd-search').addEventListener('input',e=>{q=e.target.value.trim();qi=-1;qhits=[];if(q)SPANS.forEach(s=>{if(matchQ(s))qhits.push(s.id)});applyDim();});
$('tvd-search').addEventListener('keydown',e=>{if(e.key==='Enter'&&qhits.length){qi=(qi+1)%qhits.length;ancestorsOpen(qhits[qi]).forEach(a=>exp.add(a));locate(qhits[qi]);select(qhits[qi]);}});
$('tvd-close').onclick=close;`;
fragment = replaceBlock(fragment, 'function setView(v){', "$('tvd-close').onclick=close;", interactionBlock);
fragment = replaceOnce(fragment, "if(!window.__tvdInited){renderStats();renderChips();renderRows();renderAxis();window.__tvdInited=true;}", "if(!window.__tvdInited){renderStats();renderObjectMenu();renderRows();renderAxis();window.__tvdInited=true;}");
fragment = replaceOnce(fragment, "if(e.key==='Escape'){e.stopPropagation();if(!$('tvd-readmodal').hidden)closeReader();else close();return;}", "if(e.key==='Escape'){e.stopPropagation();const menuOpen=menuPairs.some(([,menuId])=>!$(menuId).hidden);if(menuOpen){closeMenus(undefined,true);return;}if(!$('tvd-readmodal').hidden)closeReader();else close();return;}");
fragment = fragment
  .replaceAll('▶ 按执行时序回放', '执行路径回放')
  .replaceAll('⇄ ', '循环 ')
  .replaceAll('🔒 IO 已脱敏', 'IO 已脱敏')
  .replaceAll('TraceDetailV4 · 合并双轨（结构↔时间同屏）', 'TraceDetailV4 · 聚焦双轨（结构区与时间区同屏硬分区）');
fragment = replaceOnce(fragment,
  'return `<g class="g-node gnodedata" data-k="${n.k}" data-kind="${kind}">',
  'return `<g class="g-node gnodedata" data-k="${n.k}" data-kind="${kind}" role="button" tabindex="0" aria-label="${esc(KIND[kind].label+\' \'+n.label)}">');
fragment = replaceOnce(fragment,
  " $('tvd-gsvg').addEventListener('dblclick',e=>{",
  ` $('tvd-gsvg').addEventListener('keydown',e=>{
   if(e.key!=='Enter'&&e.key!==' ')return;
   const g=e.target.closest('.gnodedata');if(!g)return;const occ=occOf(g.dataset.k);if(!occ||!occ.length)return;
   e.preventDefault();
   if(occ.length>1){const r=g.getBoundingClientRect();showPop(g.dataset.k,r.left+r.width/2,r.bottom);return;}
   select(occ[0].id);
  });
  $('tvd-gsvg').addEventListener('dblclick',e=>{`);

if (fragment.includes('id="tvd-summary"') || fragment.includes('data-preview=') || fragment.includes('⚡ IO')) {
  throw new Error('V4 focus cleanup left a request summary or inline IO control behind.');
}
if (!fragment.includes('id="tvd-object-menu"') || !fragment.includes('id="tvd-display-menu"')) {
  throw new Error('V4 aggregated menus are incomplete.');
}

fs.writeFileSync(fragmentPath, fragment, 'utf8');

const sourceHost = fs.readFileSync(sourceHostPath, 'utf8');
const fragmentStart = sourceHost.indexOf('<!--TVD-FRAGMENT-START-->');
const fragmentEndMarker = '<!--TVD-FRAGMENT-END-->';
const fragmentEnd = sourceHost.indexOf(fragmentEndMarker, fragmentStart);
if (fragmentStart < 0 || fragmentEnd < 0) throw new Error('V25.7 host Trace fragment boundaries are missing.');

let host = sourceHost.slice(0, fragmentStart) + fragment.trim() + sourceHost.slice(fragmentEnd + fragmentEndMarker.length);
host = host
  .replace(/<title>[^<]*<\/title>/, '<title>Bank AI Observability — V25.8 · Trace 聚焦双轨版</title>')
  .replaceAll('V25.7：旧三视图弹窗已移除，链路详情由 TraceDetailV3 全屏抽屉接管。', 'V25.8：TraceDetailV4 聚焦双轨接管详情；基线文件保持不变。');
fs.writeFileSync(hostPath, host, 'utf8');

const standalone = `<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width,initial-scale=1.0">
  <title>Trace 详情 · 独立路由 V4</title>
  <style>html,body{margin:0;width:100%;height:100%;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI","PingFang SC","Microsoft YaHei",sans-serif;background:#f3f5f7}</style>
</head>
<body>
${fragment.trim()}
</body>
</html>
`;
fs.writeFileSync(standalonePath, standalone, 'utf8');

const pageIds = [...host.matchAll(/<div class="page(?: active)?" id="([^"]+)"/g)].map((match) => match[1]);
if (new Set(pageIds).size !== 8) throw new Error(`Expected eight unique demo pages, found ${pageIds.join(', ')}`);

console.log(JSON.stringify({ fragmentPath, hostPath, standalonePath, pageIds, bytes: Buffer.byteLength(host) }, null, 2));
