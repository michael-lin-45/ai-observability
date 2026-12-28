"""Load the same collector settings as both start-all launchers."""
from pathlib import Path
from urllib.parse import urlsplit


def observation_environment(role, endpoint, overrides=None):
    url = urlsplit(endpoint)
    if (url.scheme not in ('http', 'https') or not url.hostname or url.username is not None
            or url.query or url.fragment or url.path not in ('', '/') or url.port == 0
            or any(c.isspace() for c in endpoint)):
        raise ValueError('Expected OTLP HTTP collector origin')
    settings = _settings(role, endpoint)
    settings.update(overrides or {})
    if role not in ('spring', 'jw', 'rag', 'card') or not settings.get('OTEL_SERVICE_NAME'):
        raise ValueError('Unknown observation role')
    return settings


def _settings(role, endpoint):
    defaults = Path(__file__).resolve().parents[2] / 'scripts/dev/observation.defaults'
    settings = {}
    for line in defaults.read_text(encoding='utf-8-sig').splitlines():
        scope, entry = line.split(' ', 1)
        if scope in ('all', role):
            key, value = entry.split('=', 1)
            settings[key] = value.replace('@http@', endpoint.rstrip('/'))
    return settings


def direct_model_environment(environment):
    # A restored process can carry the proxy variables from its original parent.
    child = {k: v for k, v in environment.items()
             if k.upper() not in ('HTTP_PROXY', 'HTTPS_PROXY', 'ALL_PROXY', 'NO_PROXY')}
    child['NO_PROXY'] = '*'
    options = child.get('JDK_JAVA_OPTIONS', '').split()
    required = _settings('all', '')['JDK_JAVA_OPTIONS']
    missing = [opt for opt in required.split() if opt not in options]
    child['JDK_JAVA_OPTIONS'] = ' '.join([child.get('JDK_JAVA_OPTIONS', ''), *missing]).strip()
    return child
