import hashlib
import io
import tempfile
import unittest
from pathlib import Path

import dependency_graph
import verify_jdk


class FakeResponse(io.BytesIO):
    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        self.close()
        return False


class VerifyJdkTests(unittest.TestCase):
    def test_pinned_legacy_jdk_policy_resolves_exact_release(self):
        policy = verify_jdk.resolve_jdk_policy("temurin", "16", "Linux", "X64")
        self.assertEqual(policy["mode"], "pinned-checksum")
        self.assertEqual(policy["resolved-version"], "16.0.2+7")
        self.assertEqual(policy["setup-java-arch"], "x64")

        policy8 = verify_jdk.resolve_jdk_policy("temurin", "8.0.312", "Linux", "X64")
        self.assertEqual(policy8["mode"], "pinned-checksum")
        self.assertEqual(policy8["resolved-version"], "8.0.312+7")

    def test_signed_modern_jdk_policy_uses_gpg_signature(self):
        for major in ("8", "17", "21", "25"):
            policy = verify_jdk.resolve_jdk_policy("temurin", major, "Linux", "X64")
            self.assertEqual(policy["mode"], "gpg-signature")
            self.assertEqual(policy["resolved-version"], major)

    def test_unpinned_or_unsupported_jdk_fails_closed(self):
        with self.assertRaises(ValueError):
            verify_jdk.resolve_jdk_policy("temurin", "16.0.1+9", "Linux", "X64")
        with self.assertRaises(ValueError):
            verify_jdk.resolve_jdk_policy("temurin", "8.0.302+8", "Linux", "X64")
        with self.assertRaises(ValueError):
            verify_jdk.resolve_jdk_policy("temurin", "16.0.2+7", "macOS", "ARM64")
        with self.assertRaises(ValueError):
            verify_jdk.resolve_jdk_policy("zulu", "16.0.2+7", "Linux", "X64")

    def test_download_and_verify_succeeds_on_matching_sha256_and_fails_on_mismatch(self):
        payload = b"verified-jdk-archive-bytes"
        expected_sha = hashlib.sha256(payload).hexdigest()
        key = ("temurin", "16.0.2+7", "linux", "x64")
        orig = verify_jdk.LEGACY_JDKS[key]
        verify_jdk.LEGACY_JDKS[key] = verify_jdk.PinnedJdk(
            distribution=orig.distribution,
            version=orig.version,
            os=orig.os,
            arch=orig.arch,
            filename=orig.filename,
            url=orig.url,
            sha256=expected_sha,
        )
        try:
            with tempfile.TemporaryDirectory() as tmp:
                dest = Path(tmp) / "jdks"
                out = verify_jdk.download_and_verify(
                    "temurin",
                    "16.0.2+7",
                    "Linux",
                    "X64",
                    dest,
                    urlopen=lambda req, timeout=120: FakeResponse(payload),
                )
                self.assertTrue(out.is_file())
                self.assertEqual(out.read_bytes(), payload)

            with tempfile.TemporaryDirectory() as tmp:
                dest = Path(tmp) / "jdks"
                with self.assertRaises(ValueError):
                    verify_jdk.download_and_verify(
                        "temurin",
                        "16.0.2+7",
                        "Linux",
                        "X64",
                        dest,
                        urlopen=lambda req, timeout=120: FakeResponse(b"tampered-bytes"),
                    )
                self.assertEqual(list(dest.iterdir()), [])

            attempts = {"count": 0}

            def flaky_urlopen(req, timeout=120):
                attempts["count"] += 1
                if attempts["count"] == 1:
                    raise OSError("transient connection reset")
                return FakeResponse(payload)

            with tempfile.TemporaryDirectory() as tmp:
                dest = Path(tmp) / "jdks"
                orig_sleep = verify_jdk.time.sleep
                verify_jdk.time.sleep = lambda _s: None
                try:
                    out = verify_jdk.download_and_verify(
                        "temurin",
                        "16.0.2+7",
                        "Linux",
                        "X64",
                        dest,
                        urlopen=flaky_urlopen,
                    )
                finally:
                    verify_jdk.time.sleep = orig_sleep
                self.assertEqual(attempts["count"], 2)
                self.assertEqual(out.read_bytes(), payload)
        finally:
            verify_jdk.LEGACY_JDKS[key] = orig


class DependencyLoaderConstraintTests(unittest.TestCase):
    def test_unexpected_fabric_loader_resolution_fails(self):
        properties = {
            "deps": {"fabric_loader": "0.19.3"},
            "26.3-fabric": {
                "deps": {
                    "cloth_config": "26.3.158",
                    "fabric_api": "0.161.0+26.3",
                    "fabric_loader": "0.19.3",
                }
            },
        }
        good = {
            "resolved": {
                "me.shedaniel.cloth:cloth-config-fabric:26.3.158": {"relationship": "direct"},
                "net.fabricmc:fabric-loader:0.19.3": {"relationship": "direct"},
                "net.fabricmc.fabric-api:fabric-api:0.161.0+26.3": {"relationship": "direct"},
                "net.fabricmc.fabric-api:fabric-api-base:2.0.6+fcdff87f5d": {"relationship": "indirect"},
            }
        }
        dependency_graph.check_target("26.3-fabric", good, properties)

        upgraded = {
            "resolved": {
                "me.shedaniel.cloth:cloth-config-fabric:26.3.158": {"relationship": "direct"},
                "net.fabricmc:fabric-loader:0.19.5": {"relationship": "direct"},
                "net.fabricmc.fabric-api:fabric-api:0.161.0+26.3": {"relationship": "direct"},
                "net.fabricmc.fabric-api:fabric-api-base:2.0.6+fcdff87f5d": {"relationship": "indirect"},
            }
        }
        with self.assertRaises(ValueError):
            dependency_graph.check_target("26.3-fabric", upgraded, properties)


if __name__ == "__main__":
    unittest.main()
