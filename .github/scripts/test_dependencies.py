"""Regression tests for the CI dependency gates. No network or Gradle required."""
import hashlib
import json
from pathlib import Path
import re
import tempfile
import unittest
from unittest.mock import patch
from xml.etree import ElementTree as ET

from dependency_graph import ROOT, check_target, manifest
from gradle_checksums import collect, generated, write_metadata
from review_gradle import review


class DependencyTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.temp = Path(temp.name)

    def test_graph_unions_both_runs_and_keeps_relationships(self):
        direct = ["net.fabricmc", "fabric-loader", "0.19.3"]
        indirect = ["org.ow2.asm", "asm", "9.8"]
        client_only = ["net.fabricmc.fabric-api", "fabric-api", "0.42.0+1.16"]
        generated = ["remapped.net.fabricmc.fabric-api", "fabric-api-12345678", "0.42.0+1.16"]
        build = self.temp / "build"
        client = self.temp / "client"
        build.write_text(json.dumps({"path": ":1.16.5-fabric:compileClasspath",
                                     "edges": [[None, direct], [direct, indirect], [direct, indirect]]}))
        client.write_text(json.dumps({"path": ":1.16.5-fabric:runtimeClasspath",
                                      "edges": [[None, client_only], [None, generated]]}))
        info = manifest("1.16.5-fabric", [build, client])
        deps = info["resolved"]
        self.assertEqual(len(deps), 3)
        self.assertEqual(deps[":".join(direct)]["relationship"], "direct")
        self.assertEqual(deps[":".join(direct)]["dependencies"], [":".join(indirect)])
        self.assertEqual(deps[":".join(indirect)]["relationship"], "indirect")
        self.assertEqual(deps[":".join(client_only)]["package_url"],
                         "pkg:maven/net.fabricmc.fabric-api/fabric-api@0.42.0%2B1.16")
        with self.assertRaisesRegex(ValueError, "cloth-config-fabric"):
            check_target("1.16.5-fabric", info, {"deps": {"fabric_loader": "0.19.3"},
                         "1.16.5-fabric": {"deps": {"cloth_config": "4", "fabric_api": "0.42.0+1.16"}}})

    def test_missing_empty_and_wrong_target_fail(self):
        path = self.temp / "client"
        with self.assertRaises(FileNotFoundError):
            manifest("26.4-fabric", [path])
        for record in ("", '{"path":":26.4-fabric:compileClasspath","edges":[]}',
                       '{"path":":26.4-neoforge:compileClasspath","edges":[[null,["g","n","1"]]]}'):
            path.write_text(record)
            with self.assertRaisesRegex(ValueError, "no resolutions"):
                manifest("26.4-fabric", [path])

    def test_changed_bytes_fail_candidate_merge(self):
        jar = self.temp / "g/module/1/cache/module-1.jar"
        jar.parent.mkdir(parents=True)
        first = self.temp / "first"
        second = self.temp / "second"
        xml = self.temp / "candidate.xml"
        jar.write_bytes(b"first")
        first.write_text(json.dumps(collect(self.temp)))
        write_metadata([first, first], xml)
        sums = ET.parse(xml).findall(".//{*}sha256")
        self.assertEqual([x.get("value") for x in sums], [hashlib.sha256(b"first").hexdigest()])
        jar.write_bytes(b"second")
        second.write_text(json.dumps(collect(self.temp)))
        with self.assertRaisesRegex(ValueError, "Conflicting checksums"):
            write_metadata([first, second], xml)

    def test_local_output_rules_exclude_only_synthetic_modules(self):
        for group, name in (("net.minecraftforge", "fmlloader"), ("net.neoforged.fancymodloader", "loader")):
            self.assertFalse(generated([group, name, "1"]))
            synthetic = [group + "." + "a" * 64, name, "1"]
            self.assertTrue(generated(synthetic))
            report = self.temp / "report"
            report.write_text(json.dumps([[*synthetic, "fake.jar", "f" * 64]]))
            with self.assertRaisesRegex(ValueError, "Downloaded module matches"):
                write_metadata([report], self.temp / "candidate.xml")

    def test_review_only_checks_new_versions_and_fails_on_either_feed(self):
        before = self.temp / "before.xml"
        after = self.temp / "after.xml"
        for path, version in ((before, "1"), (after, "2")):
            path.write_text(f'<root><components><component group="g" name="n" version="{version}"/>'
                            '<component group="g" name="same" version="1"/></components></root>')
        with patch("review_gradle.advisories") as api:
            self.assertTrue(review(before, before))
            api.assert_not_called()
            for feed in ("reviewed", "malware"):
                api.reset_mock()
                finding = {"ghsa_id": "test", "severity": "high", "html_url": "example", "vulnerabilities": []}
                api.side_effect = lambda packages, kind: [finding] if kind == feed else []
                self.assertFalse(review(before, after))
                self.assertEqual([c.args for c in api.call_args_list],
                                 [(["g:n@2"], "reviewed"), (["g:n@2"], "malware")])

    def test_review_rejects_changed_digest_on_existing_version(self):
        before = self.temp / "before.xml"
        after = self.temp / "after.xml"
        before.write_text('<root><components><component group="g" name="same" version="1">'
                          '<artifact name="same-1.jar"><sha256 value="aaa"/></artifact>'
                          '</component></components></root>')
        after.write_text('<root><components><component group="g" name="same" version="1">'
                         '<artifact name="same-1.jar"><sha256 value="bbb"/></artifact>'
                         '</component></components></root>')
        with patch("review_gradle.advisories") as api:
            self.assertFalse(review(before, after))
            api.assert_not_called()

    def test_advisories_paginates_past_first_page(self):
        from review_gradle import advisories
        page1 = json.dumps([{"ghsa_id": f"id-{i}"} for i in range(100)]).encode()
        page2 = json.dumps([{"ghsa_id": "id-100"}]).encode()
        with patch("review_gradle.subprocess.check_output", side_effect=[page1, page2]) as call:
            found = advisories(["g:n@1"], "reviewed")
        self.assertEqual(len(found), 101)
        self.assertEqual(call.call_count, 2)
        self.assertIn("page=2", call.call_args_list[1].args[0])

    def test_all_remote_actions_are_immutable(self):
        github = ROOT / ".github"
        for path in [*github.glob("workflows/*.y*ml"), *github.glob("actions/**/action.y*ml")]:
            for action in re.findall(r"^\s*(?:-\s*)?uses:\s*([^\s]+)", path.read_text(), re.M):
                if not action.startswith("./"):
                    self.assertRegex(action, r"@[0-9a-f]{40}$", f"Unpinned action in {path}")
