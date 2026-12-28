"""Join end-of-stream receipts. The provider's output already includes reasoning tokens."""
MAX_TOKENS = 2_147_483_647


def reconcile(domain, usage, control, expected, finished, *, failed_domains=()):
    if not finished:
        return {}
    if not expected and not control:
        # Compatibility with older intent services. Never invent a control component.
        if domain and len(usage) == 1 and usage[0][0] == domain:
            return {'total': usage[0][1]}
        return {}
    if len(control) != 1 or not isinstance(control[0], dict):
        return {}
    c = control[0]
    keys = ('version', 'calls', 'reported', 'input', 'output', 'dispatches')
    if any(type(c.get(k)) is not int or not 0 <= c[k] <= MAX_TOKENS for k in keys):
        return {}
    if c['version'] != 1 or c['reported'] != c['calls']:
        return {}
    routed = c['input'] + c['output']
    if not c['calls'] and routed:
        return {}
    # An error can precede STEP_RESULT/COMPLETE. Only a negotiated, unambiguous
    # dispatch may supply the missing domain for accounting, never for routing.
    if (domain is None and expected and c['dispatches'] == 1 and len(usage) == 1
            and isinstance(usage[0][0], str) and usage[0][0] in failed_domains):
        domain = usage[0][0]
    if c['dispatches'] == 1 and domain and len(usage) == 1 and usage[0][0] == domain:
        business = usage[0][1]
    elif not c['dispatches'] and not domain and not usage and c['calls']:
        business = 0
    else:
        return {}
    if type(business) is not int or not 0 <= business <= MAX_TOKENS - routed:
        return {}
    return {'control': routed, 'business': business, 'total': routed + business,
            'control_calls': c['calls']}


def attributes(split):
    return {'ai.turn.' + key: value for key, value in split.items()} if 'control' in split else {}
