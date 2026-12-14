"""Unit tests for two-layer Gradle module caching and unified client asset cache planning."""

import json
from pathlib import Path
import runpy
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import cache_overlay


runner = runpy.run_path(str(Path(__file__).with_name("client-test.py")))


class CachingTests(unittest.TestCase):
    def test_tiers_and_scoped_target_hashes(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / ".github/gradle").mkdir(parents=True)
            (root / "gradle/wrapper").mkdir(parents=True)
            (root / "tests").mkdir(parents=True)
            for rel in (
                ".github/gradle/verification-metadata.xml",
                "gradle.properties",
                "settings.gradle.kts",
                "stonecutter.gradle.kts",
                "tests/build.gradle.kts",
                "gradle/wrapper/gradle-wrapper.properties",
                "build.gradle.kts",
                "build.fabric26.gradle.kts",
                "build.neoforge26.gradle.kts",
            ):
                (root / rel).write_text(f"initial:{rel}\n", encoding="utf-8")

            toml_template = (
                '[deps]\nfabric_loader = "0.19.3"\n\n'
                '["26.3-fabric".deps]\ncloth_config = "26.3.158"\n\n'
                '["26.3-neoforge".deps]\ncloth_config = "26.3.158"\n\n'
                '["1.21.8-neoforge".deps]\ncloth_config = "19.0.147"\n'
            )
            (root / "stonecutter.properties.toml").write_text(toml_template, encoding="utf-8")

            p_f26 = cache_overlay.cache_plan("26.3-fabric", root)
            p_nf26 = cache_overlay.cache_plan("26.3-neoforge", root)
            p_loom = cache_overlay.cache_plan("1.21.8-neoforge", root)
            self.assertEqual(p_f26["cache_tier"], "fabric26")
            self.assertEqual(p_nf26["cache_tier"], "neoforge26")
            self.assertEqual(p_loom["cache_tier"], "loom")

            # Editing 26.x neoforge deps must NOT invalidate 26.3-fabric or 1.21.8-neoforge.
            (root / "stonecutter.properties.toml").write_text(
                toml_template.replace('["26.3-neoforge".deps]\ncloth_config = "26.3.158"',
                                      '["26.3-neoforge".deps]\ncloth_config = "26.3.999"'),
                encoding="utf-8",
            )
            p_f26_after = cache_overlay.cache_plan("26.3-fabric", root)
            p_nf26_after = cache_overlay.cache_plan("26.3-neoforge", root)
            p_loom_after = cache_overlay.cache_plan("1.21.8-neoforge", root)
            self.assertEqual(p_f26["dep_hash"], p_f26_after["dep_hash"])
            self.assertEqual(p_loom["dep_hash"], p_loom_after["dep_hash"])
            self.assertNotEqual(p_nf26["dep_hash"], p_nf26_after["dep_hash"])

            # Editing build.neoforge26.gradle.kts must NOT invalidate fabric26 or loom bases.
            (root / "build.neoforge26.gradle.kts").write_text("changed\n", encoding="utf-8")
            self.assertEqual(p_f26["base_hash"], cache_overlay.cache_plan("26.3-fabric", root)["base_hash"])
            self.assertEqual(p_loom["base_hash"], cache_overlay.cache_plan("1.21.8-neoforge", root)["base_hash"])
            self.assertNotEqual(p_nf26["base_hash"], cache_overlay.cache_plan("26.3-neoforge", root)["base_hash"])

    def test_snapshot_prepare_merge_roundtrip(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            modules = root / "modules-2/files-2.1"
            (modules / "common/lib/1.0").mkdir(parents=True)
            (modules / "common/lib/1.0/base.jar").write_bytes(b"BASE")
            manifest = root / "base.txt"
            self.assertEqual(cache_overlay.snapshot_base(modules, manifest), 1)

            (modules / "target/mod/2.0").mkdir(parents=True)
            (modules / "target/mod/2.0/mod.jar").write_bytes(b"MOD")
            overlay = root / "overlay"
            self.assertEqual(cache_overlay.prepare_delta(modules, manifest, overlay), 1)
            self.assertTrue((overlay / "target/mod/2.0/mod.jar").is_file())
            self.assertFalse((overlay / "common/lib/1.0/base.jar").exists())

            fresh_modules = root / "fresh/files-2.1"
            self.assertEqual(cache_overlay.merge_overlay(overlay, fresh_modules), 1)
            self.assertEqual((fresh_modules / "target/mod/2.0/mod.jar").read_bytes(), b"MOD")

    def test_client_matrix_deduplicates_assets_and_has_unique_savers(self):
        jobs = runner["client_matrix"]()["include"]
        savers_by_key = {}
        for job in jobs:
            key = job["asset_cache"]
            if job["save_assets"]:
                savers_by_key.setdefault(key, []).append(job["target"])
            if job["target"].startswith("26.") and job["target"].endswith("-neoforge"):
                self.assertTrue(job["shared_neoform_assets"])
            else:
                self.assertFalse(job["shared_neoform_assets"])
        self.assertEqual(len(savers_by_key), 16)
        for key, savers in savers_by_key.items():
            self.assertEqual(len(savers), 1, f"Multiple asset cache writers for {key}: {savers}")


if __name__ == "__main__":
    unittest.main()
