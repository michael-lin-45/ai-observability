# -*- coding: utf-8 -*-
"""模型可用性探针：换模型后**先跑它**，避免踩「请求参数与模型能力不兼容」的坑。

背景（0916 实测）
-----------------
`ModelConfig.buildChatModel()` 对**所有**模型硬编码下发
`.extraBody(Map.of("enable_thinking", false))`。
而名称带 `-thinking` 的「思考强制」模型拒收 `enable_thinking=false`：

    400 The value of the enable_thinking parameter is restricted to True.

⇒ 模型名在 yml 里写得完全正确、启动行也正常，但每次调用都 400
→ `NonTransientAiException`（不重试）→ 路由得 `UNKNOWN` → 退化成「请选择」消歧追问。
症状与「占位符缺右花括号」几乎一样，只有 trace 里的状态码不同（本坑 400 / 那类 404）。

用法
----
    python test/model_param_matrix_probe.py
    python test/model_param_matrix_probe.py --model qwen3-14b --model foo-bar

默认矩阵覆盖本项目历史上用过的候选模型 + `enable_thinking` 三态（不下发 / false / true）。
判读：**只有 `enable_thinking=false` 列返回 200 的模型，才能放进 application.yml 直接使用**；
其余要么改成「不下发该参数」（需改码），要么换模型。

凭证来源：`config/application-local.yml`（gitignore，不入库）；也可用环境变量
`DOMAIN_BASE_URL` / `DOMAIN_API_KEY` 覆盖。

★ 适用范围：**只测 chat 类模型**（走 `/chat/completions`）。
  嵌入类模型（如 `qwen3.7-text-embedding-flash`）拿本脚本测会恒得 400
  `Field required: input.contents` —— 那是接口不对，**不是模型不可用**，别误判。
  嵌入模型要用 `/embeddings`（body: `{"model": ..., "input": {"contents": [...]}}`）。
"""
import argparse
import json
import os
import re
import sys
import urllib.error
import urllib.request

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_BASE = "https://ws-et7odty5cdhpdj1l.cn-beijing.maas.aliyuncs.com/compatible-mode/v1/chat/completions"

DEFAULT_MODELS = [
    "qwen3-14b",
    "qwen3-next-80b-a3b-thinking",
    "qwen3-30b-a3b-thinking-2507",
    "qwen3-vl-30b-a3b-instruct",
    "qwen3.8-27b",
]

# None = 不下发该参数；False/True = 显式下发
THINKING_STATES = [None, False, True]

OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))  # 绕本机代理


def load_credential():
    """从 config/application-local.yml 取 base-url / api-key（本地联调凭据）。"""
    path = os.path.join(REPO, "config", "application-local.yml")
    key = None
    if os.path.exists(path):
        for line in open(path, encoding="utf-8"):
            m = re.search(r"api-key:\s*(\S+)", line)
            if m:
                key = m.group(1)
                break
    key = os.environ.get("DOMAIN_API_KEY") or key
    base = os.environ.get("MODEL_PROBE_URL") or DEFAULT_BASE
    if not key:
        print("!! 未取到 api-key：请确认 config/application-local.yml 存在，或设置 DOMAIN_API_KEY",
              file=sys.stderr)
    return base, key


def call(base, key, model, enable_thinking, prompt="只回复：ok"):
    body = {"model": model, "messages": [{"role": "user", "content": prompt}],
            "max_tokens": 32}
    if enable_thinking is not None:
        body["enable_thinking"] = enable_thinking
    req = urllib.request.Request(
        base,
        data=json.dumps(body, ensure_ascii=False).encode("utf-8"),
        headers={"Content-Type": "application/json", "Authorization": "Bearer " + (key or "")},
    )
    try:
        with OPENER.open(req, timeout=60) as r:
            return r.status, r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        try:
            return e.code, json.loads(raw)["error"]["message"]
        except Exception:
            return e.code, raw[:200]
    except Exception as e:  # noqa: BLE001
        return None, f"{type(e).__name__}: {e}"


def main():
    ap = argparse.ArgumentParser(description="模型 × enable_thinking 兼容性矩阵探针")
    ap.add_argument("--model", action="append", default=None,
                    help="待测模型名（可重复）；不传则用内置候选清单")
    args = ap.parse_args()
    models = args.model or DEFAULT_MODELS

    base, key = load_credential()
    print(f"endpoint : {base}")
    print(f"api-key  : {(key or '(none)')[:18]}...")
    print("=" * 100)

    header = f"{'模型':34}" + "".join(f"{t:>16}" for t in ("不下发", "false", "true"))
    print(header)
    print("-" * 100)
    verdict = {}
    for model in models:
        cells = []
        for et in THINKING_STATES:
            code, detail = call(base, key, model, et)
            cells.append(code)
            verdict[(model, et)] = (code, detail)
        def fmt(c):
            if c == 200:
                return "200 ✅"
            return f"{c} ❌" if c else "ERR ❌"
        print(f"{model:34}" + "".join(f"{fmt(c):>16}" for c in cells))
    print("-" * 100)

    print("\n【错误明细】")
    for (model, et), (code, detail) in verdict.items():
        if code != 200:
            tag = "不下发" if et is None else f"enable_thinking={et}"
            print(f"  {model} / {tag} -> {code}: {str(detail)[:140]}")

    ok = [m for m in models if verdict.get((m, False), (None,))[0] == 200]
    print("\n【结论】可在当前硬编码 `enable_thinking=false` 下直接使用的模型：")
    if ok:
        for m in ok:
            print("   ✅", m)
    else:
        print("   （无）—— 这些模型需要改成「不下发该参数」才能用")
    return 0


if __name__ == "__main__":
    sys.exit(main())
