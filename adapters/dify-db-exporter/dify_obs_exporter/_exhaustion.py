"""Private host hook for a trusted, bounded, idempotent local receiver.

An exhausted event/version is terminal in this queue. Receipt state belongs
to the receiver. It never authorizes changes to usage, leases or watermarks.
"""
from dataclasses import astuple, dataclass

from .dispatch import MAX_ATTEMPTS
from .reliable import digest, number


@dataclass(frozen=True)
class Notice:
    key: str
    system: str
    producer: str
    event: str
    version: int
    seq: int
    attempts: int
    reason: str
    content_sha: str

    @property
    def fingerprint(self):
        return digest(astuple(self))


def _lookup(receiver, notice):
    reply = receiver.lookup(notice.key)
    if type(reply) is not dict or reply.get("key") != notice.key:
        return None
    if reply == {"key": notice.key, "status": "ABSENT"}:
        return False
    if (reply.get("status") == "FOUND" and reply.get("body") == notice.fingerprint
            and number(reply.get("receipt"))):
        return reply["receipt"]
    return None


def _check_lease(delivery):
    # A receiver may have yielded to a new owner. Never hold a queue
    # transaction during an IPC call, including a read-only lookup.
    with delivery._transaction():
        pass


def _report(delivery, notice):
    receiver = delivery._exhaustion_alerts
    _check_lease(delivery)
    receipt = _lookup(receiver, notice)
    if receipt is not False:
        return receipt
    _check_lease(delivery)
    try:
        receiver.submit(notice)
    except Exception:
        # The receiver may already have committed. Do not retry the write.
        pass
    _check_lease(delivery)
    return _lookup(receiver, notice) or None


def report(delivery, seq=None):
    """On open scan terminal rows. After a commit check only the new exhaustion."""
    with delivery._transaction() as db:
        sql = ("SELECT seq,event,version,attempts,reason,content_sha FROM queue "
               "WHERE state='EXHAUSTED' AND reason='RETRY_EXHAUSTED' AND attempts=?")
        args = (MAX_ATTEMPTS,)
        if seq is not None:
            sql += " AND seq=?"
            args += (seq,)
        rows = db.execute(sql + " ORDER BY seq", args).fetchall()
    results = []
    scope = delivery.scope
    for row in rows:
        event, version = row["event"], row["version"]
        key = digest(["retry-exhausted", astuple(scope), event, version])
        notice = Notice(key, scope.system, scope.producer, event, version, row["seq"],
                        row["attempts"], row["reason"], row["content_sha"])
        try:
            receipt = _report(delivery, notice)
        except Exception:
            # No untrusted exception detail in delivery state. A failed lookup
            # is not evidence of absence, and must not suppress other keys.
            receipt = None
        results.append((key, receipt))
    return tuple(results)
