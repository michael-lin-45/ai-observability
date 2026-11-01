"""窗口内打一轮对话：确认银行在本 run 私有库上真的能答，并留下 HTTP 原件。

用法：
    python window-chat.py --base-url http://127.0.0.1:8080 --session-id win1-s1 \
        --message "查一下我的账户余额" --out tmp/test/h127-1031-win1/evidence/chat-1.json

输出：逐轮 httpStatus / intent / userVisibleText 前 120 字 / 响应 sha256，便于 L7 分账时对上
"这一轮对话产生的 outbox 事件"。

判据（R127 修正）：`COMPLETED` 要求正文非空；`INTERRUPTED`/`DISAMBIGUATION` 要求追问
（`question`）非空 —— 中断不是失败，是"等用户回答"。旧版一律按"必须有正文且
status==COMPLETED"判，会把合法中断误判成 FAIL。
"""
import argparse
import hashlib
import io
import json
import os
import sys
import time
import urllib.error
import urllib.request

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..', '..'))
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def rel(p):
    return os.path.relpath(p, REPO).replace('\\', '/')


def send(base, session_id, message, timeout=120):
    url = '%s/api/bank/chat?sessionId=%s' % (base.rstrip('/'), session_id)
    body = json.dumps({'message': message}, ensure_ascii=False).encode('utf-8')
    req = urllib.request.Request(url, data=body, method='POST',
                                 headers={'Content-Type': 'application/json; charset=utf-8'})
    t0 = time.time()
    try:
        with OPENER.open(req, timeout=timeout) as r:
            raw = r.read().decode('utf-8', 'replace')
            return r.status, raw, round(time.time() - t0, 2)
    except urllib.error.HTTPError as e:
        return e.code, e.read(2000).decode('utf-8', 'replace'), round(time.time() - t0, 2)
    except Exception as e:  # noqa: BLE001
        return None, '%s: %s' % (type(e).__name__, e), round(time.time() - t0, 2)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--base-url', default='http://127.0.0.1:8080')
    ap.add_argument('--session-id', required=True)
    ap.add_argument('--message', action='append', required=True)
    ap.add_argument('--out', required=True)
    ap.add_argument('--timeout', type=float, default=300.0,
                    help='单轮 HTTP 超时（秒）。财务推荐类收尾要跑 LLM+RAG，实测可超 120s')
    a = ap.parse_args()

    turns = []
    for msg in a.message:
        status, raw, secs = send(a.base_url, a.session_id, msg, timeout=a.timeout)
        try:
            doc = json.loads(raw)
        except Exception:  # noqa: BLE001
            doc = None
        # 银行返回体是 {status, content, intent, ...}；`answer` 是旧字段名，两者都认。
        answer = None
        if isinstance(doc, dict):
            answer = doc.get('answer') or doc.get('content')
        question = (doc or {}).get('question') if isinstance(doc, dict) else None
        agent_status = (doc or {}).get('status') if isinstance(doc, dict) else None
        paused = agent_status in ('INTERRUPTED', 'DISAMBIGUATION')
        # 用户实际看到的文本：有正文看正文，中断看追问
        visible = (answer or '').strip() or (question or '').strip()
        turns.append({'message': msg, 'httpStatus': status, 'seconds': secs,
                      'intent': (doc or {}).get('intent') if isinstance(doc, dict) else None,
                      'agentStatus': agent_status,
                      'paused': paused,
                      'question': question,
                      'candidateIntents': (doc or {}).get('candidateIntents') if isinstance(doc, dict) else None,
                      'score': (doc or {}).get('score') if isinstance(doc, dict) else None,
                      'answerHead': (answer or '')[:120],
                      'answerLength': len(answer or ''),
                      'userVisibleText': visible[:120],
                      'userVisibleLength': len(visible),
                      'ok': bool(status == 200 and isinstance(doc, dict) and visible),
                      'jsonOk': isinstance(doc, dict),
                      'responseSha256': hashlib.sha256(raw.encode('utf-8')).hexdigest()[:16]})

    def turn_ok(t):
        # 合法终态只有两种：完成且有正文 / 中断且有追问；其余（含 200 但两空）都算失败
        if t['httpStatus'] != 200 or not t['jsonOk']:
            return False
        if t['paused']:
            return bool((t['question'] or '').strip())
        return (t['answerLength'] or 0) > 0

    result = {'sessionId': a.session_id, 'baseUrl': a.base_url,
              'at': time.strftime('%Y-%m-%dT%H:%M:%S%z'), 'turns': turns,
              'pausedTurns': sum(1 for t in turns if t['paused']),
              'verdict': 'PASS' if all(turn_ok(t) for t in turns) else 'FAIL'}
    os.makedirs(os.path.dirname(os.path.abspath(a.out)), exist_ok=True)
    io.open(a.out, 'w', encoding='utf-8', newline='\n').write(
        json.dumps(result, ensure_ascii=False, indent=2) + '\n')
    print(json.dumps({'verdict': result['verdict'], 'out': rel(os.path.abspath(a.out)),
                      'pausedTurns': result['pausedTurns'],
                      'turns': [{k: t[k] for k in ('httpStatus', 'intent', 'seconds',
                                                   'agentStatus', 'paused',
                                                   'userVisibleLength')} for t in turns]},
                     ensure_ascii=False))
    return 0 if result['verdict'] == 'PASS' else 1


if __name__ == '__main__':
    sys.exit(main())
