"""Read-only check of a fully metered session, including explicitly expected failures.

Example: python -B verify_turn_receipts.py <browser-evidence-dir> --failed 3 4
Turn numbers are one-based. This checks accounting, not successful business graphs.
"""
import argparse
import json
from pathlib import Path

from stack import login, system
from verify_card_b_metrics import _get


def verify_receipts(run, failed):
    turns = run['turns']
    assert turns and not run['failures']
    assert failed <= set(range(1, len(turns) + 1))
    client = login()
    sid = turns[0]['session']
    session = _get(client, 'sessions/' + sid, systemKey=system, producer='card-gateway')
    assert len({row['trace'] for row in turns}) == len(turns)
    result = []
    for index, (row, turn) in enumerate(zip(turns, session['turns'], strict=True), 1):
        tid = row['trace']
        assert row['session'] == sid and turn['traceId'] == tid and row['done'] and not row['internalLeak'], tid
        trace = _get(client, 'traces/' + tid, systemKey=system)
        assert trace['sessionId'] == sid and trace['systemKey'] == system and trace['traceId'] == tid
        state = 'FAILED' if index in failed else 'COMPLETED'
        assert turn['status'].upper() == trace['businessStatus'] == state, tid
        models = [span for span in trace['collectedSpans'] if span['spanKind'] == 'GEN_AI']
        split = dict(control=0, business=0, control_calls=0)
        layers = []
        for span in models:
            usage = span.get('tokenBreakdown')
            assert usage is not None, (tid, span['spanId'], 'incomplete model usage')
            control = span['attributes'].get('ai.model.role') == 'control'
            if control:
                layers.append(span['attributes']['ai.control.layer'])
                split['control_calls'] += 1
            split['control' if control else 'business'] += usage['inputTokens'] + usage['outputTokens']
        split['total'] = split['control'] + split['business']
        assert turn['tokens'] == split['total'], tid
        assert turn['modelTokenSplit'] == trace['modelTokenSplit'] == split, tid
        result.append(dict(traceId=tid, state=state, technical=trace['statusCode'],
                           modelTokenSplit=split, controlLayers=layers, modelCalls=len(models)))
    assert session['tokens'] == sum(t['modelTokenSplit']['total'] for t in result)
    if failed:
        assert any(t['state'] == 'FAILED' and t['modelTokenSplit']['total'] > 0 for t in result)
    return dict(session=sid, tokens=session['tokens'], turns=result)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('directory', type=Path)
    parser.add_argument('--failed', type=int, nargs='+', default=[])
    args = parser.parse_args()
    browser = json.loads((args.directory / 'browser.json').read_text('utf8'))
    print(json.dumps(verify_receipts(browser, set(args.failed)), ensure_ascii=False, indent=2))
