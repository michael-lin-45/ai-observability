"""Load the same collector settings as both start-all launchers."""
from pathlib import Path
from urllib.parse import urlsplit


def observation_environment(role, endpoint, overrides=None):
    url = urlsplit(endpoint)
    if (url.scheme not in ('http', 'https') or not url.hostname or url.username is not None
            or url.query or url.fragment or url.path not in ('', '/') or url.port == 0
            or any(c.isspace() for c in endpoint)):
        raise ValueError('Expected OTLP HTTP collector origin')
    defaults = Path(__file__).resolve().parents[2] / 'scripts/dev/observation.defaults'
    settings = {}
    for line in defaults.read_text(encoding='utf-8-sig').splitlines():
        scope, entry = line.split(' ', 1)
        if scope in ('all', role):
            key, value = entry.split('=', 1)
            settings[key] = value.replace('@http@', endpoint.rstrip('/'))
    settings.update(overrides or {})
    if role not in ('spring', 'jw', 'rag', 'card') or not settings.get('OTEL_SERVICE_NAME'):
        raise ValueError('Unknown observation role')
    return settings
