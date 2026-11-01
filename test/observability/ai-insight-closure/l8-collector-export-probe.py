#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L8 观测层采集（AI 洞察闭环 S2 · CP 层 L8 = collector 导出链）。

判据：collector 的**自身 telemetry**（默认 127.0.0.1:18887/metrics）里必须有
  * otelcol_exporter_sent_spans > 0（真的导出成功过，不是自证配置）
  * otelcol_exporter_send_failed_spans == 0
  * otelcol_exporter_enqueue_failed_spans == 0
  * otelcol_exporter_queue_size == 0（发完后队列排空）

纪律：
  * 抓不到指标 / 计数为 0 → verdict=BLOCKED 并写 missingEvidence，不默认 true；
  * 探针只负责「造一条真实 span 让导出链动起来」，不做任何断言替代；
  * 若 collector 未运行，由调用方负责启停（本脚本只读 telemetry + 投递探针）。

用法：
  python l8-collector-export-probe.py --collector http://127.0.0.1:14318 \
      --token-file observability/backend/data/obs-ingest-token.txt \
      --telemetry http://127.0.0.1:18887/metrics \
      --out tmp/test/h127-1030/l8-evidence.json
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import sys
import time
import urllib.error
import urllib.request

REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', '..'))
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import probe_diag as pd  # noqa: E402  复用同一套 OTLP 载荷构造，避免第二套协议实现

OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
SCHEMA = 'cp-layer-evidence/1'


def now_iso() -> str:
    return dt.datetime.now().astimezone().isoformat(timespec='seconds')


def post(base: str, path: str, payload: dict, token: str) -> tuple[int | None, str]:
    body = json.dumps(payload).encode('utf-8')
    request = urllib.request.Request(base.rstrip('/') + path, data=body, method='POST',
                                     headers={'Content-Type': 'application/json',
                                              'Authorization': 'Bearer ' + token})
    try:
        with OPENER.open(request, timeout=20) as resp:
            return resp.status, resp.read(300).decode('utf-8', 'replace')
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read(300).decode('utf-8', 'replace')
    except Exception as exc:  # noqa: BLE001
        return None, str(exc)


def scrape(url: str) -> tuple[int | None, str]:
    try:
        with OPENER.open(urllib.request.Request(url), timeout=15) as resp:
            return resp.status, resp.read(4_000_000).decode('utf-8', 'replace')
    except urllib.error.HTTPError as exc:
        return exc.code, ''
    except Exception as exc:  # noqa: BLE001
        return None, str(exc)


def pick(text: str, needles) -> dict:
    """从 Prometheus 文本里挑出指定指标族的第一条样本值。"""
    found = {}
    for line in text.splitlines():
        if not line or line.startswith('#'):
            continue
        for needle in needles:
            if line.startswith(needle):
                value = line.rsplit(' ', 1)[-1]
                try:
                    found[needle] = float(value)
                except ValueError:
                    found[needle] = None
                break
    return found


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument('--collector', default='http://127.0.0.1:14318')
    ap.add_argument('--token-file', required=True)
    ap.add_argument('--telemetry', default='http://127.0.0.1:18887/metrics')
    ap.add_argument('--wait-seconds', type=float, default=60.0)
    ap.add_argument('--out', required=True)
    args = ap.parse_args()

    token = open(args.token_file, encoding='utf-8').read().strip()
    run_id = 'l8-%d' % int(time.time())
    evidence = {'schemaVersion': SCHEMA, 'layer': 'L8', 'runId': run_id,
                'takenAt': now_iso(), 'collector': args.collector,
                'telemetry': args.telemetry, 'checks': {}, 'missingEvidence': []}

    # 1) 先取一次基线 telemetry（区分「原本就有计数」与「本次导出产生」）
    st, text = scrape(args.telemetry)
    evidence['checks']['telemetryBaseline'] = {'httpStatus': st}
    if st != 200:
        evidence['missingEvidence'].append('telemetry:unreachable')
        evidence['verdict'] = 'BLOCKED'
        evidence['note'] = 'collector self-telemetry 不可达：不能把「抓不到」当成「没失败」'
        json.dump(evidence, open(args.out, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
        print('[BLOCKED] telemetry http=%s' % st)
        return 2

    base = pick(text, ['otelcol_exporter_sent_spans',
                       'otelcol_exporter_send_failed_spans',
                       'otelcol_exporter_enqueue_failed_spans'])
    evidence['checks']['telemetryBaseline']['samples'] = base

    # 2) 投一条真实 span 到 collector（走 14318 HTTP）
    # build_traces 返回 (payload, traceId, spanId) 三元组：直接投递元组会被序列化成 JSON **数组**，
    # collector 报 `ReadObject: expect { or , ...` 400（1030 实测）。必须只取 payload。
    payload, trace_id, span_id = pd.build_traces('L8', 'l8-probe', 'demo', 'mbank-demo', run_id, run_id)
    code, body = post(args.collector, '/v1/traces', payload, token)
    evidence['checks']['probeSpan'] = {'httpStatus': code, 'bodyHead': body[:200],
                                       'spanName': run_id, 'traceId': trace_id, 'spanId': span_id}
    if code not in (200, 202):
        evidence['missingEvidence'].append('probe-span:not-accepted')

    # 3) 等导出计数变化（collector 默认批量导出，需要给它时间）
    deadline = time.time() + args.wait_seconds
    sent = failed = enq_failed = queue = None
    while time.time() < deadline:
        st, text = scrape(args.telemetry)
        if st == 200:
            samples = pick(text, ['otelcol_exporter_sent_spans',
                                  'otelcol_exporter_send_failed_spans',
                                  'otelcol_exporter_enqueue_failed_spans',
                                  'otelcol_exporter_queue_size'])
            sent = samples.get('otelcol_exporter_sent_spans')
            failed = samples.get('otelcol_exporter_send_failed_spans')
            enq_failed = samples.get('otelcol_exporter_enqueue_failed_spans')
            queue = samples.get('otelcol_exporter_queue_size')
            base_sent = base.get('otelcol_exporter_sent_spans') or 0.0
            if sent is not None and sent > base_sent and (queue or 0.0) == 0.0:
                break
        time.sleep(3)

    evidence['checks']['exporter'] = {
        'sentSpansTotal': sent,
        'sendFailedSpansTotal': failed,
        'enqueueFailedSpansTotal': enq_failed,
        'queueSize': queue,
        'baselineSentSpansTotal': base.get('otelcol_exporter_sent_spans'),
    }

    if sent is None:
        evidence['missingEvidence'].append('exporter:sent-spans-missing')
    else:
        base_sent = base.get('otelcol_exporter_sent_spans') or 0.0
        if sent <= base_sent:
            evidence['missingEvidence'].append('exporter:sent-spans-not-increased')
    # 失败计数器只在「发生过失败」时才被创建：缺席=从未失败，不是「没观测到」。
    # 因此不把缺席当 0 静默放过，而是显式记进 absentCounters，由报告原样披露。
    absent = []
    if failed is None:
        absent.append('otelcol_exporter_send_failed_spans')
    elif failed > 0:
        evidence['missingEvidence'].append('exporter:send-failed-nonzero')
    if enq_failed is None:
        absent.append('otelcol_exporter_enqueue_failed_spans')
    elif enq_failed > 0:
        evidence['missingEvidence'].append('exporter:enqueue-failed-nonzero')
    evidence['checks']['exporter']['absentCounters'] = absent
    if queue not in (0.0, 0):
        evidence['missingEvidence'].append('exporter:queue-not-drained')

    evidence['verdict'] = 'PASS' if not evidence['missingEvidence'] else 'BLOCKED'
    json.dump(evidence, open(args.out, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print('[%s] sent=%s base=%s failed=%s enq_failed=%s queue=%s missing=%s'
          % (evidence['verdict'], sent, base.get('otelcol_exporter_sent_spans'),
             failed, enq_failed, queue, evidence['missingEvidence']))
    return 0 if evidence['verdict'] == 'PASS' else 1


if __name__ == '__main__':
    sys.exit(main())
