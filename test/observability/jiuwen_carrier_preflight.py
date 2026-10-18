"""载体在线轮次的**开工前预检**（详设 79 §14.1 的 A2 前置、§13-P-97）。

为什么要有它：10-16 在"证据归属"上连踩三次，三次都是**跑完才发现**，白跑一轮还差点写进签收——
① 18301 端口上同时挂着两只网关（一只是前一天的陈旧副本），"哪份字节在服务"不确定；
② `-PortOffset` 只平移了各 JVM 自己的 `server.port`，入口的 a2a 委托目标端口不跟着动，
   第二轮的委托**串到了旧一轮还活着的叶子**（79 §13-P-94）；
③ 冷启动那一轮**根本没发生委托**（spans 里没有 `tool.a2a_delegate`、正文「未匹配」），
   却被当成 `P-68` 的对照读数用过一次。

所以判据固定成五条，**任一不过就把本轮判为"不写入签收"**：
1 每个要求的端口上**恰好一只**进程（0 只 = 没起来，2 只 = 归属不确定）；
2 这只进程的命令行属于**本轮批次**（不含别的 run 目录），排除旧载体还在听；
3 ext 四枚 jar 的**字节数与 SHA256** 等于 §14.1 那一行（归属只靠字节数不够，同尺寸不同内容是可能的）；
4 叶子日志里 `otel trajectory disabled` 计数为 **0**（`P-91` 那行的形状；读不到日志按失败算，不静默通过）；
5 本轮真的产生了该有的轨迹：**委托轮**要 `tool.a2a_delegate`；**直连轮**要那只叶子自己的 chain 根
   （直连本来就没有 a2a，用同一条判据会把正常轮误判成"没委托"）。

用法（采集需要 PowerShell 与平台可读；纯函数部分由合同测试自证）::

    python -X utf8 test/observability/jiuwen_carrier_preflight.py \\
        --ports 18200,18201 --mode delegated --leaf-chain chain.BalanceAgent \\
        --batch-tag 20261016-235058 --jar-dir D:/GitHub/jiuwen-m2-closure/b74d4254d/repository \\
        --leaf-log tmp/test/jiuwen-bank-run/20261016-235058/java-balance-agent.log \\
        --spans-json tmp/test/jiuwen-bank-run/spans-<session>.json

退出码：0 = 五条全过；1 = 有不过（本轮证据作废）；2 = 用法/采集错误。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys

# §14.1 那一行的制品基准（10-17 只读核过：字节数与 SHA256 都对得上工作树 clean 的 ef72956c6 闭包）
EXPECTED_EXT = {
    'agent-service-adapters-agentcore-ext': {
        'bytes': 349001,
        'sha256': '02446276ad54d27ab682ee43ffbbc5c0bafc6e255eef25dc38fe61ceb4fb95b3',
    },
    'agent-service-spec-ext': {'bytes': 11791,
        'sha256': '26b10f6cf428d96b8675b50595d05479e66d585b0490a86bc93dff1aff2d114a'},
    'agent-core-ext-tool-guardrail': {'bytes': 48408,
        'sha256': '336a1488a44ad216de84cd0c81762b2b66d88ed29ee19ef0a839c00518c94285'},
    'agent-core-ext-intent-suite': {'bytes': 133853,
        'sha256': '79c55e63d8e4bd6984881bffd56b71ac41628da2558f97ecb5f33f54ea6c10c6'},
}
TRAJECTORY_WARN = 'otel trajectory disabled'
LISTENER_RE = re.compile(r'TCP\s+(\S+?):(\d+)\s+(?:\S+\s+)?LISTENING\s+(\d+)')


# ────────────────────────── 纯函数（合同测试覆盖这一层） ──────────────────────────

def parse_listeners(text):
    """netstat 文本 → {端口: set(pid)}。"""
    out = {}
    for line in (text or '').splitlines():
        m = LISTENER_RE.search(line)
        if m:
            out.setdefault(m.group(2), set()).add(m.group(3))
    return out


def check_unique_owners(owners, required_ports):
    bad = []
    for port in [str(p) for p in required_ports]:
        pids = sorted(owners.get(port, set()))
        if not pids:
            bad.append('端口 %s 上没人监听（载体没起来或端口表过期）' % port)
        elif len(pids) > 1:
            bad.append('端口 %s 上有两只进程 %s ⇒ 哪份字节在服务不确定，本轮作废' % (port, pids))
    return bad


def check_no_stale_batch(procs, port_pid_map, batch_tag):
    """要求监听的进程命令行都指向**同一个本轮 run 目录**，否则就是上一批还在听。"""
    bad = []
    for port, pid in sorted(port_pid_map.items()):
        cmd = (procs.get(str(pid)) or {}).get('cmd', '')
        if not cmd:
            bad.append('端口 %s 的 pid %s 取不到命令行，无法证明它属于本轮' % (port, pid))
            continue
        tags = set(re.findall(r'jiuwen-bank-run[/\\](\d{8}-\d{6})', cmd))
        stale = sorted(t for t in tags if t != batch_tag)
        if not tags:
            bad.append('端口 %s 的进程没有可识别的本轮 run 标签，不能证明归属' % port)
        elif stale:
            bad.append('端口 %s 的进程属于旧批次 %s（本轮批次 %s）⇒ 委托会串到旧叶子，本轮作废'
                       % (port, ', '.join(stale), batch_tag))
        elif tags and batch_tag not in tags:
            bad.append('端口 %s 的进程 run 目录标签是 %s，与 --batch-tag %s 不符'
                       % (port, ', '.join(sorted(tags)), batch_tag))
    return bad


def sha256_of(path):
    h = hashlib.sha256()
    with open(path, 'rb') as f:
        for chunk in iter(lambda: f.read(1 << 20), b''):
            h.update(chunk)
    return h.hexdigest()


def check_ext_jars(found, expected_bytes, expected_sha):
    """found: {artifact: {'path':…, 'sha256':…}}；缺件、字节不等、SHA 不等、基准缺失都要报，不许静默通过。"""
    bad = []
    for art in sorted(expected_bytes):
        if art not in found:
            bad.append('缺 ext 制品 %s ⇒ 本轮跑的不是闭包那一套' % art)
            continue
        size = os.path.getsize(found[art]['path']) if os.path.exists(found[art]['path']) else -1
        if size != expected_bytes[art]:
            bad.append('%s 字节数 %s 与基准 %s 不等' % (art, size, expected_bytes[art]))
        sha = found[art].get('sha256') or ''
        base = (expected_sha or {}).get(art)
        if base is None:
            bad.append('%s 的 SHA256 基准未登记（§14.1 那一行要补上，不能只比字节数）' % art)
        elif sha != base:
            bad.append('%s 的 SHA256 与 §14.1 不等：实 %s… 期望 %s…' % (art, sha[:12], base[:12]))
    return bad


def check_no_trajectory_disabled(log_texts):
    bad = []
    for idx, text in enumerate(log_texts):
        if not text:
            bad.append('第 %d 份叶子日志读不到 ⇒ 不能按"没有 WARN"算通过' % (idx + 1))
            continue
        n = text.count(TRAJECTORY_WARN)
        if n:
            bad.append('叶子日志里 `otel trajectory disabled` 出现 %d 次（P-91 的形状），本轮轨迹不可用' % n)
    return bad


def check_trace_shape(span_names, mode, leaf_chain):
    names = set(span_names or [])
    if not names:
        return ['没取到本轮 span 清单（要 --spans-json；取不到就不签，别默认通过）']
    if mode == 'delegated':
        if 'tool.a2a_delegate' not in names:
            return ['委托轮缺 `tool.a2a_delegate` ⇒ 本轮其实没走入口委托，不能当委托腿证据']
    else:
        if leaf_chain not in names:
            return ['直连轮缺该叶子的 chain 根 %s ⇒ 轨迹没生成' % leaf_chain]
    return []


def summarize(checks):
    lines, ok = [], True
    for name, passed, detail in checks:
        lines.append('%s %s ｜ %s' % ('PASS' if passed else 'FAIL', name, detail or ''))
        ok = ok and passed
    if not ok:
        lines.append('预检不通过 ⇒ 本轮证据不写入签收（79 §14.1 A2）')
    else:
        lines.append('预检五条全过')
    return ok, lines


# ────────────────────────── 采集（真机侧，合同测试不覆盖） ──────────────────────────

def _ps(script):
    out = subprocess.run(['powershell', '-NoProfile', '-Command', script],
                         capture_output=True, text=True)
    if out.returncode != 0:
        raise RuntimeError(out.stderr.strip()[:200] or 'PowerShell 采集失败')
    return out.stdout


def collect_listeners(ports):
    # 逐端口查（Get-NetTCPConnection 的 -LocalPort 不接受数组，且一次全量再过滤在 PS5.1 下
    # 会因字符串切分写错而静默返回空——空结果会被读成"没人监听"，是假红，必须逐端口查并原样记 pid）
    owners = {}
    for p in ports:
        text = _ps('Get-NetTCPConnection -State Listen -LocalPort %d -ErrorAction SilentlyContinue | '
                   'ForEach-Object { "%d `t $($_.OwningProcess)" }' % (int(p), int(p)))
        for line in text.splitlines():
            m = re.match(r'\s*(\d+)\s+(\d+)\s*$', line)
            if m:
                owners.setdefault(m.group(1), set()).add(m.group(2))
    return owners


def collect_processes(pids):
    """用 CIM 取回 pid/名/命令行。分隔符用 `~~`，且**不用 %-格式化**——
    PowerShell 脚本里满是 `%` 和 `|`，拼进 % 格式串一定会炸（10-17 实测就是这么红的）。"""
    if not pids:
        return {}
    ids = ','.join(str(int(p)) for p in sorted({int(x) for x in pids}))
    # WQL 那层必须用**单引号**：整段脚本作为单个 argv 传给 powershell -Command，
    # 里面的高引号会被命令行解析吃掉，变成 -Filter 后跟两个裸参数 -> "Invalid query"（10-17 实测）
    # Get-CimInstance 的 -Filter 不认 `ProcessId in (...)`（与 Get-WmiObject 不同，10-17 实测报 Invalid query），
    # 所以列全部再在 PS 侧过滤；分隔符 ~~，命令行里出现它的概率极低且只用于本地判定
    script = ('$ids=@(' + ids + '); Get-CimInstance Win32_Process | Where-Object { $ids -contains $_.ProcessId } | '
              'ForEach-Object { [string]$_.ProcessId + "~~" + $_.Name + "~~" + $_.CommandLine }')
    out = {}
    for line in _ps(script).splitlines():
        parts = line.split('~~', 2)
        if len(parts) >= 3:
            out[parts[0].strip()] = {'name': parts[1].strip(), 'cmd': parts[2].strip()}
    return out


def load_span_names(path):
    if not path:
        return []
    with io_open(path) as f:
        data = json.load(f)
    if isinstance(data, list):
        return [str(x) for x in data]
    names = []
    for v in (data.get('evidence', data) or {}).values() if isinstance(data, dict) else []:
        if isinstance(v, dict) and isinstance(v.get('spanNames'), list):
            names += [str(x) for x in v['spanNames']]
    for v in (data.values() if isinstance(data, dict) else []):
        if isinstance(v, dict):
            for key in ('operation_name', 'operationName', 'name'):
                if isinstance(v.get(key), list):
                    names += [str(x) for x in v[key]]
    return names


def io_open(path):
    return open(path, encoding='utf-8')


def load_expected_manifest(path):
    """Load an explicitly frozen build identity; never infer expected values from live jars."""
    with io_open(path) as stream:
        data = json.load(stream)
    if (not isinstance(data, dict) or type(data.get('schemaVersion')) is not int
            or data.get('schemaVersion') != 1
            or not isinstance(data.get('upstreamCommit'), str)
            or not re.fullmatch(r'[a-f0-9]{40}', data['upstreamCommit'])):
        raise ValueError('Invalid closure manifest header')
    artifacts = data.get('artifacts')
    if not isinstance(artifacts, dict) or set(artifacts) != set(EXPECTED_EXT):
        raise ValueError('Closure manifest must contain exactly the four bank extension artifacts')
    for row in artifacts.values():
        if (not isinstance(row, dict) or type(row.get('bytes')) is not int or row['bytes'] <= 0
                or not isinstance(row.get('sha256'), str) or not re.fullmatch(r'[a-f0-9]{64}', row['sha256'])):
            raise ValueError('Invalid closure artifact size or SHA256')
    return artifacts


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument('--ports', default='18200,18201')
    ap.add_argument('--mode', choices=['delegated', 'direct'], default='delegated')
    ap.add_argument('--leaf-chain', default='chain.BalanceAgent')
    ap.add_argument('--batch-tag', required=True, help='本轮 run 目录名，如 20261016-235058')
    ap.add_argument('--jar-dir', default='', help='闭包 m2 根 repository 目录')
    ap.add_argument('--expected-manifest', default='', help='构建时冻结的显式四件指纹；不传保留旧银行基线')
    ap.add_argument('--leaf-log', action='append', default=[], help='可重复；叶子日志路径')
    ap.add_argument('--spans-json', default='', help='本轮 span 名清单（reconciliation 的 --json-out 或 SQL 导出）')
    args = ap.parse_args(argv)
    try:
        expected = load_expected_manifest(args.expected_manifest) if args.expected_manifest else EXPECTED_EXT
    except (OSError, ValueError) as exc:
        print('显式闭包指纹不可用：%s' % type(exc).__name__, file=sys.stderr)
        return 2

    ports = [p.strip() for p in args.ports.split(',') if p.strip()]
    try:
        owners = collect_listeners(ports)
    except Exception as exc:  # 采集失败要报，不能当"没有进程"混过去
        print('采集 netstat 失败：%s' % exc, file=sys.stderr)
        return 2
    port_pid = {p: sorted(owners.get(p, set()))[0] for p in ports if owners.get(p)}
    try:
        procs = collect_processes({pid for pids in owners.values() for pid in pids})
    except Exception as exc:
        print('采集进程命令行失败：%s' % exc, file=sys.stderr)
        return 2

    found, sha_map = {}, {}
    for art in expected:
        p = os.path.join(args.jar_dir, 'com/openjiuwen', art, '0.1.2', '%s-0.1.2.jar' % art) \
            if args.jar_dir else ''
        if p and os.path.exists(p):
            found[art] = {'path': p, 'sha256': sha256_of(p)}
            sha_map[art] = expected[art]['sha256']

    logs = [open(p, encoding='utf-8', errors='replace').read() if p and os.path.exists(p) else None
            for p in args.leaf_log]

    checks = [
        ('①端口唯一归属', None, None),
        ('②本轮批次独占', None, None),
        ('③制品字节与 SHA256', None, None),
        ('④轨迹未被关掉', None, None),
        ('⑤轨迹形状（%s）' % args.mode, None, None),
    ]
    b1 = check_unique_owners(owners, ports)
    b2 = check_no_stale_batch(procs, port_pid, args.batch_tag)
    if not port_pid:
        # 没有任何监听数据时，"没有旧批次"这句没有依据，不许算通过
        b2 = (b2 or []) + ['②无监听数据可依（①已红），不能按"独占"算通过']
    b3 = check_ext_jars(found, {k: v['bytes'] for k, v in expected.items()},
                        {k: v['sha256'] for k, v in expected.items() if v['sha256']})
    b4 = check_no_trajectory_disabled(logs)
    b5 = check_trace_shape(load_span_names(args.spans_json), args.mode, args.leaf_chain)
    results = [('①端口唯一归属', b1, '端口 %s 各一只进程' % ','.join(ports)),
               ('②本轮批次独占（%s）' % args.batch_tag, b2, '监听进程命令行都指向本轮 run 目录'),
               ('③制品字节与 SHA256', b3, '、'.join('%s=%sB' % (k, os.path.getsize(v['path']))
                                                    for k, v in sorted(found.items())) or '一份都没找到'),
               ('④轨迹未被关掉', b4, '`otel trajectory disabled` 计数 0'),
               ('⑤轨迹形状（%s）' % args.mode, b5, args.spans_json and 'span 清单已取到' or '未给 --spans-json')]
    checks = [(name, not bad, ('; '.join(bad) if bad else detail)) for name, bad, detail in results]
    ok, lines = summarize(checks)
    print('\n'.join(lines))
    return 0 if ok else 1


if __name__ == '__main__':
    sys.exit(main())
