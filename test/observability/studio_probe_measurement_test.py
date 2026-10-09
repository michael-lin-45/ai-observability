"""Behavior contracts for evidence captured by the Studio Track A probe."""
import os
from contextlib import closing
from pathlib import Path
import sqlite3
import time
import unittest

import psutil
import studio_track_a_e2e as probe


class StudioProbeMeasurementTest(unittest.TestCase):
    def test_read_only_row_query_releases_sqlite_database_handle(self):
        db = Path(self.enterContext(_TemporaryDatabase()))
        with closing(sqlite3.connect(db)) as con:
            with con:
                con.execute("CREATE TABLE source_probe (id INTEGER PRIMARY KEY)")

        self.assertEqual(len(probe.rows(db, "PRAGMA table_info(source_probe)")), 1)
        open_handles = [
            opened.path for opened in psutil.Process().open_files()
            if opened.path.lower() == str(db).lower()
        ]
        self.assertEqual(open_handles, [], "read-only probe query must close its SQLite handle")

    def test_schema_fingerprints_are_separate_by_track_and_include_dialect(self):
        with self.subTest("required behavior exists"):
            self.assertTrue(
                callable(getattr(probe, "schema_fingerprint", None)),
                "the backend probe must emit schema fingerprints, not only raw columns",
            )
        if not callable(getattr(probe, "schema_fingerprint", None)):
            return

        with self.subTest("track and dialect behavior"):
            db = Path(self.enterContext(_TemporaryDatabase()))
            with closing(sqlite3.connect(db)) as con:
                con.executescript(
                    "CREATE TABLE workflow_execution (id INTEGER PRIMARY KEY, mode INTEGER NOT NULL);"
                    "CREATE TABLE workflow_execution_details (id INTEGER PRIMARY KEY, workflow_execution_id INTEGER);"
                    "CREATE TABLE trace_summary (id TEXT PRIMARY KEY, mode INTEGER NOT NULL);"
                    "CREATE TABLE trace_detail (id TEXT PRIMARY KEY, span_id TEXT);"
                )

            tables = {
                "workflow": ("workflow_execution", "workflow_execution_details"),
                "agent": ("trace_summary", "trace_detail"),
            }
            sqlite_result = probe.schema_fingerprint(db, tables, dialect="sqlite")
            self.assertEqual(set(sqlite_result["tracks"]), {"workflow", "agent"})
            workflow_hash = sqlite_result["tracks"]["workflow"]["sha256"]
            agent_hash = sqlite_result["tracks"]["agent"]["sha256"]
            self.assertEqual(len(workflow_hash), 64)
            self.assertEqual(len(agent_hash), 64)
            self.assertNotEqual(workflow_hash, agent_hash)

            mysql_key_result = probe.schema_fingerprint(db, tables, dialect="mysql")
            self.assertNotEqual(
                sqlite_result["tracks"]["workflow"]["sha256"],
                mysql_key_result["tracks"]["workflow"]["sha256"],
                "dialect must be part of each track fingerprint key",
            )

            with closing(sqlite3.connect(db)) as con:
                con.execute("ALTER TABLE workflow_execution ADD COLUMN fail_reason TEXT")
                con.commit()
            changed = probe.schema_fingerprint(db, tables, dialect="sqlite")
            self.assertNotEqual(changed["tracks"]["workflow"]["sha256"], workflow_hash)
            self.assertEqual(changed["tracks"]["agent"]["sha256"], agent_hash)

    def test_backend_process_tree_peak_rss_is_sampled_from_a_real_process(self):
        sampler_type = getattr(probe, "ResourcePeakSampler", None)
        self.assertTrue(
            callable(sampler_type),
            "the backend probe must record sampled process-tree peak RSS",
        )
        if not callable(sampler_type):
            return

        sampler = sampler_type(os.getpid(), interval_seconds=0.005)
        sampler.start()
        time.sleep(0.03)
        result = sampler.stop()

        self.assertGreaterEqual(result["sample_count"], 1)
        self.assertGreater(result["peak_rss_bytes"], 0)
        self.assertEqual(result["scope"], "process_tree_rss")


class _TemporaryDatabase:
    def __enter__(self):
        import tempfile

        self.directory = tempfile.TemporaryDirectory()
        return Path(self.directory.name) / "studio-schema.db"

    def __exit__(self, exc_type, exc_value, traceback):
        self.directory.cleanup()


if __name__ == "__main__":
    unittest.main()
