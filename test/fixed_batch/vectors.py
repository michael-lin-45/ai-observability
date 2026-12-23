"""Generate OTLP JSON in memory. Test-only short identities and non-customer inputs."""
import json


def attribute(key, value):
    return dict(key=key, value=dict(stringValue=value))


def payload(service, label, start, mixed=False):
    def point(i, value, direction=None, model=None):
        attrs = [attribute('gen_ai.request.model', model or label)]
        if direction:
            attrs.append(attribute('gen_ai.token.type', direction))
        return dict(startTimeUnixNano=str(start+i*10**9-10**9), timeUnixNano=str(start+i*10**9),
                    attributes=attrs, asInt=str(value))

    def counter(name, unit, points):
        return dict(name=name, unit=unit, sum=dict(aggregationTemporality=1, isMonotonic=True, dataPoints=points))

    def latency(i, value, unit, count):
        p = point(i, 0)
        del p['asInt']
        p.update(sum=value, count='1', explicitBounds=[1 if unit == 's' else 1000],
                 bucketCounts=[str(count), '0'] if value <= (1 if unit == 's' else 1000) else ['0', str(count)])
        return dict(name='gen_ai.client.operation.duration', unit=unit,
                    histogram=dict(aggregationTemporality=1, dataPoints=[p]))

    tokens = 'gen_ai.client.token.usage'
    request = 'ai.agent.http.request.count'
    metrics = [
        counter(tokens, '{token}', [point(1, 7, 'input'), point(1, 3, 'output'),
                                    point(2, 5, 'input'), point(2, 1, 'output')]),
        counter(request, '1', [point(1, 1), point(2, 1)]),
        latency(1, 1250, 'ms', 1), latency(2, .25, 's', 1), latency(3, 1000, 'ms', 1)]
    if mixed:
        fraction = point(7, 0, 'input')
        del fraction['asInt']
        fraction['asDouble'] = 1.5
        metrics += [counter(tokens, 'tok', [point(4, 11, 'input'), point(4, 12, 'output')]),
                    counter('dify.request.count', '1', [point(4, 1)]), latency(4, 1000, 'ms', 5),
                    counter(tokens, '{token}', [point(5, -1, 'input'), point(6, 13), fraction,
                                               point(8, 9007199254740993, 'input'), point(9, 0, 'output'),
                                               point(1, 19, 'input')])]
    data = dict(resourceMetrics=[dict(resource=dict(attributes=[attribute('service.name', service)]),
                                      scopeMetrics=[dict(scope=dict(name='m1'), metrics=metrics)])])
    return json.dumps(data, separators=(',', ':')).encode()
