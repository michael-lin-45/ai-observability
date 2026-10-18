"""EVT-14/SCT-11 native sampled-out trace versus durable session facts; requires a live zero-sampled bank pair."""
import argparse
import json
import pathlib
import sys
import time
import urllib.parse

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import jiuwen_java_carrier_matrix_scenarios as matrix
import jiuwen_java_carrier_reconciliation as reader


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--gateway', required=True)
    parser.add_argument('--session', required=True)
    parser.add_argument('--output', required=True)
    parser.add_argument('--base', default='http://127.0.0.1:9090')
    args = parser.parse_args()
    root = pathlib.Path(__file__).resolve().parents[2]
    manifest_path = root / 'demo/mobile-bank-jiuwen-java/scenarios/bank-e2e.json'
    manifest = json.loads(manifest_path.read_text(encoding='utf-8'))
    message = next(row for row in manifest['scenarios'] if row['id'] == 'balance-read')['steps'][0]['message']
    rounds = []
    for index in range(3):
        events, _ = matrix.post_turn(args.gateway, args.session, message)
        terminal = [event for event in events if event.get('type') in matrix.TERMINAL]
        rounds.append({'index': index + 1, 'terminalTypes': [event['type'] for event in terminal]})
    time.sleep(35)
    opener, jar = reader.build_opener()
    reader.call(opener, jar, 'GET', args.base + '/api/v1/auth/csrf')
    status, _ = reader.call(opener, jar, 'POST', args.base + '/api/v1/auth/login',
                            {'username': 'jiuwen-admin', 'password': reader.read_admin_password(root)}, form=True)
    assert status == 200
    system = 'mobile-bank-jiuwen-java'
    query = urllib.parse.urlencode({'systemKey': system, 'producer': system + '-e2e'})
    status, body = reader.call(opener, jar, 'GET', args.base + '/api/v1/sessions/' + args.session + '?' + query)
    detail = reader.unwrap(body)
    frm = time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime(time.time() - 3600))
    status_traces, body_traces = reader.call(opener, jar, 'GET', args.base + '/api/v1/traces?' + urllib.parse.urlencode(
        {'systemKey': system, 'sessionId': args.session, 'from': frm, 'size': 100}))
    traces = reader.unwrap(body_traces)
    turns = detail.get('turns', [])
    checks = {
        'threeActualSuccessfulInputs': len(rounds) == 3 and all(row['terminalTypes'] == ['COMPLETE'] for row in rounds),
        'durableThreeTurns': status == 200 and detail.get('turnCount') == 3 and len(turns) == 3,
        'completedTurns': bool(turns) and all(row.get('status') == 'completed' for row in turns),
        'zeroTraces': status_traces == 200 and traces.get('totalElements') == 0 and traces.get('content') == [],
        'systemIdentity': detail.get('systemKey') == system and detail.get('producer') == system + '-e2e',
        'durationIsNotAFakeZero': detail.get('totalDurationMs', 0) > 0,
    }
    proof = {'sessionId': args.session, 'rounds': rounds, 'checks': checks, 'pass': all(checks.values()),
             'traceCount': traces.get('totalElements'), 'replayTurns': detail.get('turnCount'),
             'totalDurationMs': detail.get('totalDurationMs'), 'tokenSource': detail.get('tokenSource'),
             'turnStatuses': [row.get('status') for row in turns],
             'turnTraceIds': [row.get('traceId') for row in turns]}
    pathlib.Path(args.output).write_text(json.dumps(proof, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps(proof, ensure_ascii=False))
    return 0 if proof['pass'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
