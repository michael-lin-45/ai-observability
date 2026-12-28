import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch
from uuid import uuid4

from dify_obs_exporter import graph_export as ge


class CommandTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name).resolve()
        self.config = root / "writer.json"
        self.token = root / "token"
        self.token.write_bytes(b"test-only")
        self.token.chmod(0o600)
        self.settings = dict(enabled=True, allow_observed=True, writer="graphw",
                             scope=dict(tenant=str(uuid4()), system="df", app=str(uuid4()),
                                        release=str(uuid4()), definition_version="v1"),
                             catalog=str(root), lock_dir=str(root), port=53412,
                             pg_dsn_file=str(root / "dsn"), token_file=str(self.token))
        self.save()
        self.factory = Mock()
        self.runs = [str(uuid4()) for _ in range(3)]
        self.factory.return_value.pending.return_value = self.runs

    def save(self):
        self.config.write_text(json.dumps(self.settings), encoding="utf8")
        self.config.chmod(0o600)

    def export(self, run=None):
        return ge.export(str(self.config), self.factory, run_id=run)

    def test_disabled_and_invalid_do_not_connect(self):
        with patch.object(ge, "_reader") as connect:
            for value in (False, None, 1, "true"):
                self.settings["enabled"] = value
                self.save()
                with self.assertRaises(ge.Closed):
                    self.export()
            self.settings.update(enabled=True, extra=True)
            self.save()
            with self.assertRaises(ge.Closed):
                self.export()
            with self.assertRaises(ge.Closed):
                ge._config(b'{"enabled":false,"enabled":true}')
            connect.assert_not_called()
            self.factory.assert_not_called()

    def test_writer_exclusive_across_versions_and_release_on_close(self):
        with ge._lease(self.settings["lock_dir"], "df"):
            with self.assertRaisesRegex(ge.Closed, "GRAPH_WRITER_BUSY"):
                self.export()
            self.factory.assert_not_called()
        with ge._lease(self.settings["lock_dir"], "df"):
            pass

    @patch.object(ge, "_reader")
    @patch.object(ge, "GraphDelivery")
    def test_stop_at_unknown_and_close(self, delivery, reader):
        delivery.return_value.deliver.side_effect = [{"outcome": "COMMITTED"}, {"outcome": "UNKNOWN"}]
        self.assertEqual(self.export(), dict(COMMITTED=1, UNCHANGED=0, UNKNOWN=1))
        self.assertEqual([c.args[0] for c in delivery.return_value.deliver.call_args_list], self.runs[:2])
        reader.return_value.close.assert_called_once()

    @patch.object(ge, "_reader")
    @patch.object(ge, "GraphDelivery")
    def test_recheck_authority_and_no_enumeration(self, delivery, reader):
        delivery.return_value.deliver.return_value = {"outcome": "UNCHANGED"}
        self.assertEqual(self.export(self.runs[1])["UNCHANGED"], 1)
        self.factory.return_value.pending.assert_not_called()
        grant = self.factory.call_args.kwargs["authorized"]
        domain = tuple(self.settings["scope"][k] for k in ge._DOMAIN)
        self.assertTrue(grant(domain))
        self.assertFalse(grant((*domain[:-1], "other")))
        self.settings.update(enabled=False)
        self.save()
        self.assertFalse(grant(domain))
        with self.assertRaises(ge.Closed):
            delivery.call_args.kwargs["credentials"]()

    @patch.object(ge, "_reader")
    @patch.object(ge, "GraphDelivery")
    def test_stop_if_config_replaced(self, delivery, reader):
        def first(_run):
            self.settings.update(port=53413)
            self.save()
            return {"outcome": "COMMITTED"}
        delivery.return_value.deliver.side_effect = first
        with self.assertRaisesRegex(ge.Closed, "GRAPH_CONFIG_CHANGED"):
            self.export()
        self.assertEqual(delivery.return_value.deliver.call_count, 1)
        reader.return_value.close.assert_called_once()
