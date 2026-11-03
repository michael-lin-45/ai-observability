#!/usr/bin/env python3
"""Read-only counterexamples against a supplied half-pack checkout.

Only writes independent JSON/CSV inputs under TemporaryDirectory. No mocks,
production edits, services, or DB calls. Each child CLI decides its own verdict.
Exit 1 means a false-green counterexample was reproduced; 0 means none reproduced.
"""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--source-root', required=True)
    args = parser.parse_args()
    source = Path(args.source_root).resolve()
    scripts = source / 'test' / 'observability'
    results = []

    def run(case, script, arguments, required):
        env = dict(os.environ, PYTHONDONTWRITEBYTECODE='1')
        command = [sys.executable, '-B', '-X', 'utf8', str(scripts / script), *arguments]
        child = subprocess.run(command, capture_output=True, text=True, encoding='utf-8', env=env)
        try:
            body = json.loads(child.stdout)
        except json.JSONDecodeError:
            body = {'stdout': child.stdout, 'stderr': child.stderr}
        results.append({'case': case, 'command': command, 'actualExit': child.returncode,
                        'required': required, 'observed': body,
                        'falseGreen': child.returncode == 0 and body.get('verdict') == 'PASS',
                        'requiredPassed': child.returncode == 1 and body.get('verdict') == 'RED'})

    with tempfile.TemporaryDirectory(prefix='halfpack-platform-repro-') as tmp:
        root = Path(tmp)
        spans = [{'spanId': 'a', 'traceId': 'trace-a', 'attributes': {'run.id': 'run-a'}}]
        def diff_case(name, export, downstream):
            arguments = []
            for layer, payload in [('export', export), ('collector', downstream),
                                   ('ingest', downstream), ('persist', downstream)]:
                target = root / (name + '-' + layer + '.json')
                target.write_text(json.dumps(payload), encoding='utf-8')
                arguments += ['--' + layer, str(target)]
            run(name, 'jiuwen_sdk_span_source_diff.py', arguments + ['--run-id', 'run-a'],
                'must reject absent or changed span/run/trace identity')
        diff_case('same-id-wrong-downstream-trace-and-run', spans,
                  [{'spanId': 'a', 'traceId': 'trace-b', 'attributes': {'run.id': 'run-b'}}])
        diff_case('all-layers-lack-span-id', [{'traceId': 'trace-a'}], [{'traceId': 'trace-a'}])

        def round_inputs(directory, sessions):
            directory.mkdir()
            rows = [{'spanId': session, 'traceId': 'trace-' + session,
                     'attributes': {'session.id': session, 'run.id': session}}
                    for session in sessions]
            for name in ['export-tap.jsonl', 'ingest-tap.jsonl']:
                (directory / name).write_text(json.dumps({'spans': rows}) + '\n', encoding='utf-8')
            docs = []
            for row in rows:
                wire = dict(row, attributes=[{'key': key, 'value': {'stringValue': value}}
                                             for key, value in row['attributes'].items()])
                docs.append({'resourceSpans': [{'scopeSpans': [{'spans': [wire]}]}]})
            (directory / 'collector-traces.jsonl').write_text(
                ''.join(json.dumps(doc) + '\n' for doc in docs), encoding='utf-8')
            csv = directory / 'spans.csv'
            csv.write_text('SPAN_ID,TRACE_ID\n' + ''.join(
                row['spanId'] + ',' + row['traceId'] + '\n' for row in rows), encoding='utf-8')
            return ['--group-by-session', '--dirs', str(directory), '--spans-csv', str(csv)]
        run('extra-complete-session', 'p06_span_layers_collect.py',
            round_inputs(root / 'extra', ['a', 'b']) + ['--expected-sessions', 'a'],
            'must reject observed session b outside the declared expected session set')
        run('duplicate-expected-session', 'p06_span_layers_collect.py',
            round_inputs(root / 'duplicate', ['a']) + ['--expected-sessions', 'a,a'],
            'must reject duplicate expected identities when used as independent-round declaration')

        fixture = scripts / 'fixtures' / 'jiuwen_dual_stack_fixture.json'
        fixture_body = json.loads(fixture.read_text(encoding='utf-8'))
        empty = root / 'empty-stack.json'
        empty.write_text(json.dumps({'fixtureSha256': fixture_body['sha256']}), encoding='utf-8')
        run('both-stack-data-missing', 'jiuwen_dual_stack_compare.py',
            ['--fixture', str(fixture), '--legacy', str(empty), '--jiuwen', str(empty)],
            'must reject absent account/risk/products data despite correct claimed fixture digest')
    found = sum(result['falseGreen'] for result in results)
    intended_exit = 0 if all(result['requiredPassed'] for result in results) else 1
    print(json.dumps({'sourceRoot': str(source), 'counterexamples': results,
                      'falseGreenCount': found, 'scriptExit': intended_exit}, ensure_ascii=False, indent=2))
    return intended_exit


if __name__ == '__main__':
    sys.exit(main())
