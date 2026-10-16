import importlib.util
import json
import sqlite3
import tempfile
from contextlib import closing
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
READER_PATH = ROOT / "test/observability/fixtures/spring_native_reconciliation.py"
SPEC = importlib.util.spec_from_file_location("spring_native_reconciliation", READER_PATH)
READER = importlib.util.module_from_spec(SPEC) if SPEC else None
if SPEC and SPEC.loader and READER_PATH.exists():
    SPEC.loader.exec_module(READER)
else:
    READER = None


def test_reads_only_scoped_outbox_identity_columns_without_mutating_source_db():
    assert READER is not None, "read-only Spring SQLite reconciliation reader is implemented"
    allowed = ROOT / "tmp/test"
    allowed.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="spring-native-reconcile-", dir=allowed) as folder:
        database = Path(folder) / "memory.db"
        with closing(sqlite3.connect(database)) as connection:
            connection.execute(
                "CREATE TABLE session_outbox (event_id TEXT, producer TEXT, session_id TEXT, "
                "sequence_no INTEGER, event_type TEXT, status TEXT, payload_json TEXT)"
            )
            connection.executemany(
                "INSERT INTO session_outbox VALUES (?, ?, ?, ?, ?, ?, ?)",
                [
                    ("evt-1", "mobile-ai-bank-agent", "session-1", 1, "TURN_COMPLETED", "SENT",
                     json.dumps({"private_prompt": "must-not-be-read-or-returned"})),
                    ("evt-other", "mobile-ai-bank-agent", "other-session", 1, "TURN_COMPLETED", "DEAD", "{}"),
                ],
            )
            connection.commit()
        before = database.read_bytes()
        rows = READER.read_source_outbox(database, "session-1", "mobile-ai-bank-agent", project_root=ROOT)
        after = database.read_bytes()
        assert rows == [{
            "event_id": "evt-1",
            "producer": "mobile-ai-bank-agent",
            "session_id": "session-1",
            "sequence_no": 1,
            "event_type": "TURN_COMPLETED",
            "status": "SENT",
        }]
        assert before == after
        assert "payload_json" not in rows[0]
        assert "must-not-be-read-or-returned" not in json.dumps(rows)


def test_refuses_a_database_outside_the_owned_tmp_test_tree():
    assert READER is not None, "read-only Spring SQLite reconciliation reader is implemented"
    with tempfile.TemporaryDirectory(prefix="spring-native-outside-") as folder:
        database = Path(folder) / "memory.db"
        sqlite3.connect(database).close()
        try:
            READER.read_source_outbox(database, "session-1", "mobile-ai-bank-agent", project_root=ROOT)
        except ValueError as error:
            assert "owned tmp/test" in str(error)
        else:
            raise AssertionError("outside source database must be refused")


def test_refuses_a_missing_database_path():
    assert READER is not None, "read-only Spring SQLite reconciliation reader is implemented"
    try:
        READER.read_source_outbox(ROOT / "tmp/test/does-not-exist.db", "session-1", "mobile-ai-bank-agent", project_root=ROOT)
    except FileNotFoundError:
        pass
    else:
        raise AssertionError("missing source database must be refused")
