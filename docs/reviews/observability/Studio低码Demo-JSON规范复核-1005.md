# Studio 低码 Demo JSON · 规范复核（1005）

| 项 | 值 |
|---|---|
| 文档类型 | 复核记录（`docs/reviews/observability/`） |
| 日期 | 2026-10-05 |
| 复核对象 | `docs/reviews/observability/evidence/studio-lowcode-demo/demo1_check_balance.v2.json`、`demo2_readonly_branch.v2.json`、生成器 `tmp/debug/studio-fixture/gen-demo-v2.py`、夹具 `tmp/debug/studio-fixture/fixture_server.py` |
| 结论 | **两个 Demo 均不可按现状导入 Studio 执行**：节点 type 数字错、HTTP 节点 data 结构错、条件分支缺 `branches`/`sourcePortID`。**须重生成**（生成器同批修） |
| 证据基线 | 本地 `agent-studio`（浅克隆）源码 + 官方模板/官方 fixtures，逐项对照，非推测 |

> 另一条工作线提到"这 2 个 DEMO 可能还不是很 OK"。本轮实测：**该判断成立**，且问题比"不够优雅"严重——是**对不上官方 schema**。

---

## 1. 逐项缺陷

| # | 级别 | 问题 | 证据 | 后果 |
|---|---|---|---|---|
| **S-1** | **阻断** | **节点 type 数字错**：`code_0` 写 `"5"`、三个 HTTP 节点写 `"9"` | type 真值见 `agent-studio/backend/openjiuwen_studio/core/common/dsl.py:23-46` `ComponentType`，与前端 `frontend/packages/workflow-canvas/src/nodes/constants.ts:6-30` `WorkflowNodeType` **完全一致**：`1 Start / 2 End / 3 LLM / 4 IF / 5 LOOP / 6 INTENT / 7 QUESTION / 8 INPUT / 9 OUTPUT / 10 CODE / 19 PLUGIN / 20 HTTP_REQUEST / 21 REACT_AGENT / 22 KNOWLEDGE_RETRIEVAL`。旁证：`core/dsl_converter/converter/importer.py:559` 明确写 `node["type"] = "20"  # ComponentType.COMPONENT_TYPE_HTTP_REQUEST` | `5` = **Loop**（不是 Code）、`9` = **Output**（不是 HTTP）⇒ 导入后是"循环节点"和"输出节点"，HTTP 请求根本不会发出 |
| **S-2** | **阻断** | **HTTP 节点 data 结构错**：`url`/`method`/`headers`/`body` 被平铺在 `inputs` 下，`outputs` 自定义为 `{answer,intent,score,…}` | 真值 `importer.py:560-575`：`inputs = { method(常量对象), inputParameters, httpRequestParam{ url{type,content,schema}, method, headers, queryParams, body{contentType,content}, auth{...}, response{...}, advanced{...} } }`；`outputs` 固定 `{error_code, error_msg, data}`（`required`） | 即便 type 改对，请求也不会按预期构造；输出契约不符，下游 ref 取不到值 |
| **S-3** | **阻断** | **条件分支缺 `branches` 与 `sourcePortID`**：`condition_0` 把 `left/operator:"equal"/right:true` 塞进 `inputs.inputParameters`；两条出边无 `sourcePortID` | ① `schemas/node.py:296` `NodeData.branches: List[BranchInfo]`；`node.py:63-66` `BranchInfo{branchId, logic, conditions[{operator,left,right}]}`；② `node.py:305-308` `Edge{sourceNodeID, targetNodeID, sourcePortID(默认 "")}`；③ 路由按 `sourcePortID == branchId` 匹配（`converter_n8n.py:5339`） | 两条出边 `sourcePortID` 都取默认 `""` ⇒ **真假分支不可区分**；`SP-D/SP-E` 的"反分支/本分支"断言不成立 |
| **S-4** | 高 | **Code 节点契约不符**：`def main(args): … args.get("x")` | 官方 `core/dsl_converter/experimental/openJiuwen_workflows/codenode-export-2026-02-17.json` 的 type-10 节点：`def main(args: Args) → 取参用 args.params['input']`，且带 `exceptionConfig` | 运行期可能取不到参数（对象非 dict）；且缺 `exceptionConfig` |
| **S-5** | 中 | **顶层 `url` 为空字符串** | 官方三个模板（`examples/zh/workflow.{check_balance,money_transfer,check_weather}.template.json`）均为 `"url": "test"` | 导入是否接受空值**未验**；应以非空占位对齐 |
| **S-6** | 中 | **`end_0` 无 `inputs`** | 官方 `check_balance` 模板 end 节点带 `inputs.inputParameters.result` + `streaming` + `content{t:template}` | 工作流最终输出为空，评测/回放拿不到结果文本 |
| **S-7** | 中 | **`ref` 缺 `extra.index`** | 官方 ref 一律带 `"extra": {"index": 0}`（模板与 fixtures 均如此） | 可能可选项；以实例导入为准 |
| **S-8** | 中 | **Demo 入库却依赖 gitignore 夹具**：`demo*.v2.json` 在 `docs/reviews/.../evidence/`（要入库），而 `fixture_server.py` / `gen-demo-v2.py` 在 `tmp/debug/`（**gitignore**） | `AGENTS.md §2`：`test/` 只放"下次还要跑"的脚本、`tmp/debug/` 是草稿 | 换台机器/清 tmp 后**无法重跑复现**，违反"可重跑"要求 |
| **S-9** | 低 | **demo2 两条分支请求体完全相同**（都是 `{"message":"查询余额",…}`），标题"大额→只读查复核说明"与请求自相矛盾 | 对比 demo2 两个 HTTP 节点的 `body` | 即使修完 S-1~S-3，分支在**业务语义**上仍不可区分，只能靠 trace 里的 node_id 区分 |
| **S-10** | 低 | demo1 `code_0` 输出 `query` 无人消费（HTTP body 硬编码 `"查询余额"`）；demo2 两 HTTP 节点缺 `score` 输出，与 demo1 及 fixture 响应不一致 | 输出声明与 body 对照 | 输出契约冗余/不一致，评审时易误判 |

---

## 2. 一条重要澄清：type 误写是从哪来的

`core/dsl_converter/converter/converter_native.py:28-44` 有一张 `NODE_TYPE_PREFIX_MAP`，内容为
`1 start / 2 end / 3 llm / 4 condition / 5 code / 6 knowledge / 7 message / 8 variable / 9 http / 10 plugin / 11 loop …`。

它与 `ComponentType` **互相矛盾**（5=code vs LOOP；9=http vs OUTPUT）。判定：

- **`NODE_TYPE_PREFIX_MAP` 只用于生成节点 id 前缀**（`converter_native.py:299` `prefix = NODE_TYPE_PREFIX_MAP.get(...)`），
  其上方注释自述"End node 靠 `end_` 前缀识别，**不看 type 字段值**"；
- 真正的 type 真值是 `ComponentType`（导入 `importer.py:559` 与前端画布 enum 双向印证）。

⇒ 生成器很可能**照抄了这张前缀表**。这属于"名字像真值、其实是命名辅助"的**潜伏坑**，已在 `00 §2` 登记为 **R-61**，防止后来者再踩。

---

## 3. 正确的目标形状（重生成依据）

### 3.1 条件节点（type `4`）与出边

```json
{
  "id": "condition_0", "type": "4",
  "data": {
    "title": "是否大额",
    "inputs": { "inputParameters": { "amount": {"type":"ref","content":["start_0","amount"],"extra":{"index":0}} } },
    "branches": [
      { "branchId": "branch_big",   "logic": 0,
        "conditions": [ { "operator": ">=", "left": {"type":"ref","content":["start_0","amount"]},
                          "right": {"type":"constant","content":50000} } ] },
      { "branchId": "branch_small", "logic": 0,
        "conditions": [ { "operator": "<",  "left": {"type":"ref","content":["start_0","amount"]},
                          "right": {"type":"constant","content":50000} } ] }
    ]
  }
}
```
出边：
```json
{ "sourceNodeID": "condition_0", "targetNodeID": "http_review", "sourcePortID": "branch_big" }
{ "sourceNodeID": "condition_0", "targetNodeID": "http_direct", "sourcePortID": "branch_small" }
```
（实样见 `agent-studio/backend/openjiuwen_studio/core/dsl_converter/tests/fixtures/autonomous_market_analyst_workflow.json`）

> ⚠️ **1005 落地更正（C-1）**：上面的 `">="` / `"<"` 只是**语义示意**，不是可用的 operator 字面量。
> 后端 `core/manager/convertor/components/switch.py:36-49` 的 `operator_type_mapping` 只认
> `eq / neq / gt / gte / lt / lte / in / nin / contains / not_contains / is_empty / is_not_empty`；
> 写成 `">="` / `"<"` 会 `.get()` 落 `None`，在 `_bool_expression_assemble` 里产成
> **空布尔表达式**（等价于 AlwaysTrue）。前端枚举同口径，见
> `frontend/packages/workflow-canvas/src/form-materials/components/condition-context/op.ts`
> （其另有 `is_true` / `is_false`，后端**未映射**，故不可用）。
> ⇒ 生成器实际使用 **`gte` / `lt`**。

### 3.2 HTTP 节点（type `20`）

```json
{
  "id": "http_0", "type": "20",
  "data": {
    "title": "调本地只读 fixture",
    "inputs": {
      "method": { "type": "constant", "content": "POST" },
      "inputParameters": { "account_no": {"type":"ref","content":["code_0","account_no"]} },
      "httpRequestParam": {
        "url": { "type": "constant", "content": "http://127.0.0.1:18080/api/bank/chat",
                 "schema": {"type":"string"} },
        "method": "POST",
        "headers": {},
        "queryParams": {},
        "body": { "contentType": "application/json", "content": "{\"message\":\"查询余额\",\"account_no\":\"{{account_no}}\"}" },
        "auth": { "authType": "bearer", "token": "probe-test-token-not-a-real-credential",
                  "username": "", "password": "", "apiKey": "", "apiKeyLocation": "header", "apiKeyParamName": "X-API-Key" },
        "response": { "responseFormat": "auto", "successStatusCodes": [200], "failureStatusCodes": [],
                      "responseMode": "full", "dataProperty": null },
        "advanced": { "followRedirects": true, "ignoreSslIssues": true, "proxyUrl": null, "timeout": 60,
                      "retry": {"enabled": false,"maxRetries":3,"retryOnStatusCodes":[429,500,502,503,504],
                                "retryDelayMs":1000,"backoffType":"exponential"},
                      "rateLimit": {"enabled": false,"requestsPerUnit":10,"unit":"minute"} }
      }
    },
    "outputs": { "type": "object",
      "properties": { "error_code": {"type":"integer","extra":{"index":1}},
                      "error_msg": {"type":"string","extra":{"index":2}},
                      "data": {"type":"object","extra":{"index":3}} },
      "required": ["error_code","error_msg","data"] },
    "exceptionConfig": { "retryTimes": 0, "timeoutSeconds": 60, "processType": "break",
                         "executeStep": {"defaultStep":"0","errorStep":"1"} }
  }
}
```
> ⚠️ 真实 HTTP 节点的响应被包成 `data`，**不是** flat 的 `answer/intent/score`。若要在节点输出上拿到
> fixture 的 `outcome`，须走 `data` 内部（或改用"响应解析/代码节点"提取）。生成器须据此重写输出声明。
>
> ⚠️ **1005 落地更正（C-1）· headers 值形态**：上面示例把 `headers` 的值写成
> `{"type":"constant","content":...}`（抄自官方模板），**但当前转换器吃不下**：
> `core/manager/convertor/components/http_request.py:17-28` 的 `_http_request_params_convert`
> 仅对 `isinstance(value, BaseValue)` 的值做 `base_value_convert`，而 `httpRequestParam.headers`
> 的 schema 是 `Optional[Dict[str, Any]]`（`schemas/node.py:196`）⇒ 值原样保留为 dict，
> 随后 `core/executor/component/component_impl/http_request_comp.py:170-172` 执行 `str(h.value)`，
> 头值会变成 `"{'type': 'constant', 'content': 'application/json'}"` 这类 dict 字符串。
> 生成器因此把 **headers 的值写成纯字符串**（`"Content-Type": "application/json"`），
> 鉴权另走一等公民 `auth.authType=bearer`。该 upstream 不一致已在 §6 登记。

### 3.3 Code 节点（type `10`）

```json
{ "id": "code_0", "type": "10",
  "data": { "title": "解析入参",
    "inputs": { "inputParameters": { "account_no": {"type":"ref","content":["start_0","account_no"],"extra":{"index":0}} },
                "language": "python",
                "code": "def main(args: Args):\n    return {'account_no': args.params.get('account_no',''), ...}" },
    "outputs": { "type":"object", "properties": {...}, "required": [...] },
    "exceptionConfig": { "retryTimes": 3, "timeoutSeconds": 30, "processType": "break",
                         "executeStep": {"defaultStep":"0","errorStep":"1"} } } }
```

### 3.4 顶层与 end 节点

- 顶层 `url` 给非空占位（官方用 `"test"`）。
- `end_0` 补 `inputs.inputParameters.result`（ref 到上游输出）+ `streaming` + `content` 模板。

---

## 4. 处置建议

| # | 动作 | 归属 |
|---|---|---|
| 1 | 修 `gen-demo-v2.py`：type 改 `10`/`20`；HTTP 节点改 `httpRequestParam` 真实结构；条件节点改 `branches` + 出边 `sourcePortID`；Code 节点改 `args.params` + 补 `exceptionConfig`；end 节点补 inputs；顶层 `url` 非空 | 生成器（下一轮切片） |
| 2 | 让 fixture 对"大额复核"返回**专属 outcome/reason_code**（如 `NEED_REVIEW`），使 S-9 的分支在业务语义上可区分 | fixture + 生成器 |
| 3 | 把 `fixture_server.py` 与 `gen-demo-v2.py`（或重生成后的版本）从 `tmp/debug/` **提升到 `test/studio-lowcode/`**，满足可重跑（`AGENTS.md §2`） | 仓库整理 |
| 4 | 生成器自检增加：**type 白名单**（只允许 `ComponentType` 里的编号）、**分支边必须带 `sourcePortID` 且等于某 `branchId`**、**HTTP 节点必须有 `inputs.httpRequestParam`** 三条断言（现有自检只查节点 id/悬空边/悬空 ref，**抓不到本次全部三类缺陷**） | 生成器 |
| 5 | 重生成后按 `SP-A~SP-H` 重跑一遍，报告里不得沿用本轮旧 JSON 的任何结论 | 测试 |

**（首版写入时）未动任何既有文件**：该声明**只适用于 1005 复核轮**；随后的 C-1 落地轮已按 §4 修改生成器/夹具并重生成 `demo*.v2.json`，详见 **§6**。

---

## 5. 变更记录

| 日期 | 变更 |
|---|---|
| 2026-10-05 | 首版：10 项缺陷（3 阻断 / 4 中 / 3 低）、type 误写来源澄清、正确形状与重生成依据、5 条处置建议 |
| 2026-10-05 | 追加 **§6 C-1 落地**：更正 §3.1 operator 字面量（`gte`/`lt`）与 §3.2 headers 值形态；§4 第 1~4 项执行完毕，第 5 项归 C-2；补证伪测试与 SP-C 账本登记项 |
| 2026-10-05 | 追加 **§6 C-2 前置**：自检补 `F/G/H/I`（例证伪 7/7）；fixture 基址**已实际登记进** `验收账本-sp.md`（`SP-C` 行，判定 `NOT_RUN`，守卫可留存，已实证）；SP-A~H 仍阻塞于 Studio 环境未就绪 |

---

## 6. C-1 落地（1005 · 生成器 rev3）

> 承接 §4 的五条处置。**本轮只改生成器/夹具/自检并重生成 2 个 v2 JSON；不执行 SP-A~SP-H**（属 C-2）。

### 6.1 处置项对照

| # | §4 处置 | 状态 | 落实位置 |
|---|---|---|---|
| 1 | 修生成器：type 改 `10`/`20`；HTTP 改 `httpRequestParam`；条件改 `branches` + `sourcePortID`；Code 改 `args.params` + `exceptionConfig`；end 补 inputs；顶层 `url` 非空 | ✅ | `test/studio-lowcode/gen-demo-v2.py`（rev3，**已从 `tmp/debug/` 迁入**） |
| 2 | fixture 对「大额复核」返回专属 outcome | ✅ | `test/studio-lowcode/fixture_server.py`：`outcome=NEED_REVIEW` / `reason_code=FIXTURE_AMOUNT_REVIEW_REQUIRED` |
| 3 | 生成器与夹具提升到 `test/studio-lowcode/` | ✅ | 两文件已迁入；`tmp/debug/studio-fixture/` 下旧同名件已删除（已确认无同目录/仓库引用） |
| 4 | 自检新增三条断言 | ✅（**共 6 条**：A/A2/B/C/D/E；**C-2 前置又补 F/G/H/I**） | `gen-demo-v2.py::check()`：**A** type 白名单 / **A2** id 前缀↔type / **B** 分支边 `sourcePortID` / **C** HTTP 结构 / **D** ref 字段存在性 / **E** IF 条件形态；**F** end `streaming` 模板非空 / **G** outputs type 白名单 / **H** HTTP 方法合法 / **I** 常量非空 |
| 5 | 重生成后按 `SP-A~SP-H` 重跑 | ⬜ | **归 C-2**；本轮**不得**沿用旧 JSON 的任何结论 |

### 6.2 对 §3 的两处更正

见 §3.1、§3.2 的「1005 落地更正」块。摘要：

1. **条件 operator 必须是映射表内的字符串**：用 `gte` / `lt`（`">="` / `"<"` 会 `.get()` 落 `None` ⇒ 空表达式）。
2. **`httpRequestParam.headers` 的值必须是纯字符串**：写 `{"type":...,"content":...}` 会被 `str(dict)` 破坏。

### 6.3 自检「真能抓缺陷」的证伪证据（新增）

> 恒绿的自检没有价值。`test/studio-lowcode/check_demo_json.py --negatives` 用**已知缺陷反例**
> 跑同一套 `check()`，逐条断言必须 FAIL 且报出期望标签；`check()` 复用生成器实现（单一真源）。

| 反例 | 期望标签 | 实测 |
|---|---|---|
| `evidence/studio-lowcode-demo/demo1_check_balance.json`（v1 旧件：code 写 5、http 写 9、`url` 空） | `[A2]` | ✅ 命中 `[A2]` |
| `evidence/studio-lowcode-demo/demo2_transfer_branch.json`（v1 旧件：同上 + IF 缺 `branches`/`sourcePortID`） | `[A2]`,`[B]` | ✅ 命中 |
| 合成反例（`type=20` 但无 `inputs.httpRequestParam`） | `[C]` | ✅ 命中 `[C]`（另附 `[H]`） |
| 合成反例（`end.streaming=True` 但 `content.content` 置空） | `[F]` | ✅ 命中 `[F]` |
| 合成反例（输出属性 `type="str"`） | `[G]` | ✅ 命中 `[G]` |
| 合成反例（HTTP `inputs.method="FETCH"`） | `[H]` | ✅ 命中 `[H]` |
| 合成反例（`constant` 的 `content` 置空） | `[I]` | ✅ 命中 `[C]`,`[I]` |

> ★ **重要边界（对 §4-4 的修正）**：原写「type 白名单」——**实测白名单抓不到 S-1**。
> 旧件用的是**合法** ComponentType 编号（`5`=LOOP、`9`=OUTPUT），白名单只能拦越界值（如 `99`）。
> 故额外增设 **A2：id 前缀 ↔ type 一致性**（`code_*`⇒10、`http_*`⇒20、`condition_*`⇒4、`start_*`⇒1、`end_*`⇒2），
> 这才是能证伪「S-1 同类错配」的断言。

### 6.4 复现命令与实测结果

```bash
python test/studio-lowcode/fixture_server.py --selftest      # ALL PASS（10 项，含"分支语义可区分"）
python test/studio-lowcode/gen-demo-v2.py                    # 两件自检 OK，exit 0
python test/studio-lowcode/check_demo_json.py --negatives    # 7/7 反例命中期望标签，exit 0
python test/studio-lowcode/check_demo_json.py \
  docs/reviews/observability/evidence/studio-lowcode-demo/demo1_check_balance.v2.json \
  docs/reviews/observability/evidence/studio-lowcode-demo/demo2_readonly_branch.v2.json
                                                             # 两件新件 OK，exit 0
```

实测计数：demo1 = **4 节点 / 3 边 / 5 ref**；demo2 = **6 节点 / 6 边 / 10 ref / 2 分支**。

### 6.5 SP-C 账本须登记（SP-C 判据「未记基址即判 NOT_RUN」）

| 项 | 值 |
|---|---|
| 基址 | `http://127.0.0.1:18080` |
| 端点 | `POST /api/bank/chat`（辅助只读：`GET /health`、`GET /fixture/balance`） |
| 鉴权 | `Authorization: Bearer probe-test-token-not-a-real-credential`（**占位串，非真实凭据**） |
| 探针头 | `X-Probe-Scene`；`X-Probe-Delay-Ms`（≤10000，配合 `advanced.timeout` 触发超时）；`X-Probe-Status`（400~599，验证非 2xx 不得被包装成成功）；`Accept: text/event-stream` 走 SSE |
| 归属 | **我方本地 fixture**（`/api/bank/chat` **不是** agent-studio 端点，见 `SP-C` 行） |

> **2026-10-05 · C-2 前置已落地**：上表基址/端点/鉴权/探针头/归属已**实际登记进**
> `docs/tests/observability/验收账本-sp.md` 的 `SP-C` 行（判定 `NOT_RUN`，**非** `PASS`；
> 阻断原因=Studio 后端环境未就绪，解除条件=按轨 A 手册装好环境后跑 `studio_backend_probe.py probe`）。
> ★ **登记必须带合法判定词才不被冲掉**：账本生成器 `acceptance_ledger.py` 的覆盖守卫
> （`parse_ledger_verdicts`）**只读回判定列属 `_VERDICTS` 的行**（`⬜` 骨架行整行丢弃）⇒
> 若把判定留 `⬜`，下次 `--write` 会把基址登记一并抹掉。已实证：`--write --suite sp`
> 提示「读回并保留 1 条已填判定」，`--check --suite sp` 通过。本表是**登记内容的来源说明**，
> 真源是账本那一行。

### 6.6 有意变更与未闭环项

- **SSE 不再挂主链**：v1 对**每个** http 节点强制 `Accept: text/event-stream`，会让 happy path 的输出被 SSE 文本污染。rev3 主链走 JSON，SSE 交由 `SP-H` 单独探针驱动（fixture 已具备该能力）。**这是有意的口径变更，不是遗漏。**
- **双分支合流**用「同一 `end` 节点挂两个 ref」承袭官方 `autonomous_market_analyst_workflow.json` 形态。注意上游 `end_outputs_convert` 取**最后一个** `end` 节点做 workflow 级 outputs（上游行为，非本件问题，登记备查）。
- **v1 两件保留作证伪反例**：`demo1_check_balance.json`、`demo2_transfer_branch.json`。其中 `demo2_transfer_branch.json` 是「移除真实转账调用」改造**之前**的版本（见 `71-72与测试件第二轮联合审核报告-20260929` §6A），**仅供证伪，不得用作探针素材**。
- **upstream 待登记的不一致**：`httpRequestParam.headers` 的 BaseValue 形态在 `_http_request_params_convert` → `str(h.value)` 链路会被破坏（§3.2 更正块）。官方模板/fixtures 里都写作 BaseValue 形态 ⇒ 值得作为上游问题记录（本轮不改 upstream）。
- **仍未验证的部分**（须 C-2 实测，不得预先签字）：严格导入（`SP-B`，含 ID 重写后回读）、双分支实走路径（`SP-D/E`）、`timeout=1s` 传播与 503 不被包装成成功（`SP-C`）、SSE 断连（`SP-H`）。
- **C-2 前置（2026-10-05 追加）**：① 生成器自检补 `F/G/H/I` 四条**上游判据静态等价断言**，并配 4 个合成反例（证伪 **7/7**）——它们是**离线可跑**的等价校验，**不能替代** `SP-B` 的真实导入（`agent-studio/backend/.venv` 为空壳、无 `openjiuwen`，真导入需先装环境）；② fixture 基址已登记进 `验收账本-sp.md`（见 §6.5 注）。
