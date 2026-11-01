"""R32-T07: a sealed SQLite backup must include committed WAL events and refuse overwrites."""
import json
from contextlib import closing
from pathlib import Path
import sqlite3
import subprocess
import sys
import tempfile
import unittest
import importlib.util

SCRIPT = Path(__file__).resolve().parents[2] / "scripts/observability/backup-jiuwen-outbox.py"
SPEC = importlib.util.spec_from_file_location('owned_outbox_backup', SCRIPT)
BACKUP = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(BACKUP)

class BackupContractTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.source = self.root / "source.db"
        self.db = sqlite3.connect(self.source)
        self.addCleanup(self.db.close)
        self.db.execute("PRAGMA journal_mode=WAL")
        self.db.execute("PRAGMA wal_autocheckpoint=0")
        self.db.execute("CREATE TABLE session_event_outbox(event_id TEXT PRIMARY KEY, payload TEXT)")
        self.db.execute("CREATE TABLE session_event_sequence(session_id TEXT PRIMARY KEY, seq INTEGER)")
        self.db.execute("INSERT INTO session_event_sequence VALUES('session', 2)")
        self.db.executemany("INSERT INTO session_event_outbox VALUES(?,?)", [('one','first'),('two','second')])
        self.db.commit()

    def run_backup(self, destination):
        return subprocess.run([sys.executable, str(SCRIPT), "--source", str(self.source),
                "--destination-directory", str(destination)], capture_output=True, text=True)

    def test_live_wal_is_included_and_verified_after_reopening_backup(self):
        destination = self.root / "sealed"
        result = self.run_backup(destination)
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        manifest = json.loads((destination / "backup-manifest.json").read_text(encoding="utf-8"))
        self.assertEqual(manifest['tables']['session_event_outbox']['rows'], 2)
        with closing(sqlite3.connect(destination / 'root-outbox.db')) as backup:
            self.assertEqual(backup.execute('SELECT payload FROM session_event_outbox ORDER BY event_id').fetchall(),
                             [('first',), ('second',)])
        self.assertTrue(Path(str(self.source) + '-wal').is_file())
        self.assertEqual(self.db.execute('SELECT COUNT(*) FROM session_event_outbox').fetchone()[0], 2)

    def test_existing_seal_is_never_overwritten(self):
        destination = self.root / 'sealed'; destination.mkdir()
        marker = destination / 'keep'; marker.write_bytes(b'existing evidence')
        result = self.run_backup(destination)
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(marker.read_bytes(), b'existing evidence')
        self.assertEqual(list(destination.iterdir()), [marker])

    def test_missing_business_tables_are_rejected_even_when_quick_check_is_ok(self):
        self.db.execute('DROP TABLE session_event_outbox'); self.db.commit()
        self.assertEqual(self.db.execute('PRAGMA quick_check').fetchone()[0], 'ok')
        destination = self.root / 'sealed'
        self.assertNotEqual(self.run_backup(destination).returncode, 0)
        self.assertFalse((destination / 'backup-manifest.json').exists())

    def test_a_transaction_not_committed_on_source_is_not_in_the_seal(self):
        self.db.execute("INSERT INTO session_event_outbox VALUES('uncommitted','hidden')")
        destination = self.root / 'sealed'
        result = self.run_backup(destination)
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        with closing(sqlite3.connect(destination / 'root-outbox.db')) as backup:
            self.assertEqual(backup.execute('SELECT COUNT(*) FROM session_event_outbox').fetchone()[0], 2)
        self.db.rollback()

    def test_same_rows_and_table_sql_do_not_hide_missing_index(self):
        self.db.execute('CREATE UNIQUE INDEX owned_payload_unique ON session_event_outbox(payload)')
        self.db.commit()
        before = BACKUP.table_evidence(self.db)
        self.db.execute('DROP INDEX owned_payload_unique')
        self.db.commit()
        after = BACKUP.table_evidence(self.db)
        self.assertNotEqual(before, after, 'Index-only schema drift must change sealed evidence')

    def test_partial_index_trigger_and_columns_survive_independent_reopen(self):
        self.db.execute("CREATE INDEX owned_partial ON session_event_outbox(payload) WHERE payload <> ''")
        self.db.execute("CREATE TRIGGER owned_trigger AFTER UPDATE ON session_event_outbox BEGIN SELECT 1; END")
        self.db.commit()
        destination = self.root/'sealed'
        result = self.run_backup(destination)
        self.assertEqual(0, result.returncode, result.stderr)
        manifest = json.loads((destination/'backup-manifest.json').read_text(encoding='utf-8'))
        evidence = manifest['tables']['session_event_outbox']
        self.assertIn('columns', evidence)
        objects = evidence.get('schema_objects', [])
        self.assertTrue(any(row['name'] == 'owned_partial' and row['type'] == 'index'
                            and 'WHERE' in row['sql'] for row in objects))
        self.assertTrue(any(row['name'] == 'owned_trigger' and row['type'] == 'trigger' for row in objects))
        with closing(sqlite3.connect(destination/'root-outbox.db')) as db:
            self.assertEqual(BACKUP.table_evidence(self.db), BACKUP.table_evidence(db))

if __name__ == '__main__':
    unittest.main()
