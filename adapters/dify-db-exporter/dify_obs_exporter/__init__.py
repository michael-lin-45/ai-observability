"""Credit-mall Dify observability DB exporter (third track).

Metric truth is the Dify PostgreSQL projection, not span derivation. The business
session is resolved through channel D (``conversation_id -> biz_session_id``);
``conversation_id`` is never used as a session id.
"""

from .config import DifyExporterConfig, load_config
from .cursor import IncrementalCursor
from .mask import BodyMasker, mask_text
from .puller import MessagePuller, PgGateway, PullResult, connect, fingerprint
from .session_sink import DifySessionSink, SessionMapping
from .reliable import Closed, Delivery, Point, Scope
from .loopback import Loopback
from .source import Binding

__all__ = [
    "Binding",
    "Closed",
    "Delivery",
    "Loopback",
    "Point",
    "Scope",
    "BodyMasker",
    "DifyExporterConfig",
    "DifySessionSink",
    "IncrementalCursor",
    "MessagePuller",
    "PgGateway",
    "PullResult",
    "SessionMapping",
    "connect",
    "fingerprint",
    "load_config",
    "mask_text",
]
