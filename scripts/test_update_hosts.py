#!/usr/bin/env python3
"""Unit tests for scripts/update_hosts.py."""
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import update_hosts  # noqa: E402


class UpdateHostsTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp_dir = tempfile.TemporaryDirectory()
        self.tmp_path = Path(self.tmp_dir.name)
        self.target = self.tmp_path / "hosts.json"
        self.state_file = self.tmp_path / "miss-state.json"

    def tearDown(self) -> None:
        self.tmp_dir.cleanup()

    def _write_hosts(self, hosts_map: dict[str, list[str]], version: int = 1, updated: str = "2026-12-09") -> None:
        doc = {
            "version": version,
            "updated": updated,
            "hosts": hosts_map,
        }
        self.target.write_text(json.dumps(doc, indent=2, sort_keys=True) + "\n", encoding="utf-8")

    def _base_hosts(self) -> dict[str, list[str]]:
        return {
            name: (
                list(update_hosts.CURATED_ANCHORS["exhentai.org"])
                if name == "exhentai.org"
                else ["1.1.1.1"] if name != "api.e-hentai.org"
                else ["5.79.104.110", "95.211.79.44", "172.66.132.196", "172.66.140.62"]
            )
            for name in update_hosts.HOSTS
        }

    def test_miss_threshold_prevents_single_run_flapping_and_drops_on_second_miss(self) -> None:
        self._write_hosts(self._base_hosts(), version=1, updated="2026-12-09")

        def fake_resolve_drop_one(name: str, rtype: str):
            if rtype == "AAAA":
                return set(), True
            if name == "api.e-hentai.org":
                return {"5.79.104.110"}, True
            return {"1.1.1.1"}, True

        # Run 1: 95.211.79.44 misses once -> kept, hosts.json untouched, miss=1 recorded
        with mock.patch.object(update_hosts, "resolve", side_effect=fake_resolve_drop_one):
            update_hosts.sync_hosts(self.target, self.state_file, miss_threshold=2, updated_date="2026-12-10")

        doc1 = json.loads(self.target.read_text(encoding="utf-8"))
        self.assertEqual(doc1["version"], 1)
        self.assertEqual(doc1["updated"], "2026-12-09")
        self.assertIn("95.211.79.44", doc1["hosts"]["api.e-hentai.org"])
        state1 = json.loads(self.state_file.read_text(encoding="utf-8"))
        self.assertEqual(state1["misses"]["api.e-hentai.org"], {"95.211.79.44": 1})

        # Run 2 if IP returns: miss cleared, still no hosts.json update
        def fake_resolve_recover(name: str, rtype: str):
            if rtype == "AAAA":
                return set(), True
            if name == "api.e-hentai.org":
                return {"5.79.104.110", "95.211.79.44"}, True
            return {"1.1.1.1"}, True

        with mock.patch.object(update_hosts, "resolve", side_effect=fake_resolve_recover):
            update_hosts.sync_hosts(self.target, self.state_file, miss_threshold=2, updated_date="2026-12-10")

        state_recovered = json.loads(self.state_file.read_text(encoding="utf-8"))
        self.assertEqual(state_recovered["misses"], {})
        doc_recovered = json.loads(self.target.read_text(encoding="utf-8"))
        self.assertEqual(doc_recovered["version"], 1)

        # Two consecutive misses -> IP removed and version incremented
        with mock.patch.object(update_hosts, "resolve", side_effect=fake_resolve_drop_one):
            update_hosts.sync_hosts(self.target, self.state_file, miss_threshold=2, updated_date="2026-12-11")
            update_hosts.sync_hosts(self.target, self.state_file, miss_threshold=2, updated_date="2026-12-11")

        doc2 = json.loads(self.target.read_text(encoding="utf-8"))
        self.assertEqual(doc2["version"], 2)
        self.assertEqual(doc2["updated"], "2026-12-11")
        self.assertNotIn("95.211.79.44", doc2["hosts"]["api.e-hentai.org"])
        self.assertIn("172.66.132.196", doc2["hosts"]["api.e-hentai.org"])
        state2 = json.loads(self.state_file.read_text(encoding="utf-8"))
        self.assertEqual(state2["misses"], {})

    def test_retired_ipv6_is_removed_while_resolver_failure_preserves_entries(self) -> None:
        hosts_map = self._base_hosts()
        hosts_map["e-hentai.org"] = ["172.66.132.196", "2606:4700:3034::6815:38ca"]
        self._write_hosts(hosts_map, version=3, updated="2026-12-09")

        # Complete resolver outage on AAAA keeps old IPv6 untouched without incrementing misses
        def fake_resolve_outage(name: str, rtype: str):
            if name == "e-hentai.org" and rtype == "AAAA":
                return set(), False
            if rtype == "AAAA":
                return set(), True
            if name == "api.e-hentai.org":
                return {"5.79.104.110", "95.211.79.44"}, True
            if name == "e-hentai.org":
                return {"172.66.132.196"}, True
            return {"1.1.1.1"}, True

        with mock.patch.object(update_hosts, "resolve", side_effect=fake_resolve_outage):
            update_hosts.sync_hosts(self.target, self.state_file, miss_threshold=1, updated_date="2026-12-10")

        doc_outage = json.loads(self.target.read_text(encoding="utf-8"))
        self.assertEqual(doc_outage["version"], 3)
        self.assertIn("2606:4700:3034::6815:38ca", doc_outage["hosts"]["e-hentai.org"])

        # Authoritative empty AAAA (ok=True) removes retired IPv6
        def fake_resolve_no_aaaa(name: str, rtype: str):
            if rtype == "AAAA":
                return set(), True
            if name == "api.e-hentai.org":
                return {"5.79.104.110", "95.211.79.44"}, True
            if name == "e-hentai.org":
                return {"172.66.132.196"}, True
            return {"1.1.1.1"}, True

        with mock.patch.object(update_hosts, "resolve", side_effect=fake_resolve_no_aaaa):
            update_hosts.sync_hosts(self.target, self.state_file, miss_threshold=1, updated_date="2026-12-10")

        doc_cleaned = json.loads(self.target.read_text(encoding="utf-8"))
        self.assertEqual(doc_cleaned["version"], 4)
        self.assertEqual(doc_cleaned["hosts"]["e-hentai.org"], ["172.66.132.196"])

    def test_query_checks_dns_status_and_normalizes_ipv6(self) -> None:
        class FakeResponse:
            def __init__(self, payload: dict) -> None:
                self._payload = payload

            def read(self) -> bytes:
                return json.dumps(self._payload).encode("utf-8")

            def __enter__(self):
                return self

            def __exit__(self, *args):
                return False

        # Non-zero Status raises RuntimeError
        with mock.patch("urllib.request.urlopen", return_value=FakeResponse({"Status": 2, "Answer": []})):
            with self.assertRaises(RuntimeError):
                update_hosts.query("https://dns.google/resolve?name={name}&type={rtype}", "ehgt.org", "AAAA")

        # Status == 0 normalizes IPv6 and drops private/invalid IPs
        payload = {
            "Status": 0,
            "Answer": [
                {"type": 28, "data": "2A00:7C80:0000:02C0:0000:0000:0000:CE3D"},
                {"type": 28, "data": "::1"},
                {"type": 28, "data": "fe80::1"},
                {"type": 1, "data": "185.132.132.76"},
            ],
        }
        with mock.patch("urllib.request.urlopen", return_value=FakeResponse(payload)):
            result = update_hosts.query("https://dns.google/resolve?name={name}&type={rtype}", "ehgt.org", "AAAA")
        self.assertEqual(result, {"2a00:7c80:0:2c0::ce3d"})


if __name__ == "__main__":
    unittest.main()
