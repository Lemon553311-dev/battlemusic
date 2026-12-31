"""Regression tests for the CI gate, independent of Minecraft downloads."""

from contextlib import redirect_stdout
import io
from pathlib import Path
import runpy
import tempfile
import unittest
from unittest.mock import patch
from xml.etree import ElementTree as ET


runner = runpy.run_path(str(Path(__file__).with_name("client-test.py")))


class ClientRunnerTest(unittest.TestCase):
    def test_discovery(self):
        required = runner["required_units"]()
        self.assertIn("me.lemon553311.battlemusic.audio.FadeMathTest.hardStop_clearsImmediately()", required)
        self.assertIn("me.lemon553311.battlemusic.detection.PlayerDamageTrackerTest.absorbedPlayerDamageCountsTowardTheThreshold()", required)

    def test_compare_results(self):
        names = ["old", "new"]
        rows = [f"{name}\tPASS\t120\tobservations" for name in runner["SCENARIOS"]]
        with tempfile.TemporaryDirectory() as tmp, redirect_stdout(io.StringIO()), patch.dict(
                "os.environ", {"GITHUB_STEP_SUMMARY": ""}):
            root = Path(tmp)
            compare = runner["compare_results"]
            self.assertFalse(compare(root, names))
            for name in names:
                game = root / ("client-tests-" + name) / name / "run"
                game.mkdir(parents=True)
                (game / "events.tsv").write_text("\n".join(rows))
                self.assertTrue(runner["report"](name, game))
                unit = root / ("unit-tests-" + name) / "test-results" / "test"
                unit.mkdir(parents=True)
                xml = unit / "TEST-example.xml"
                xml.write_text('<testsuite><testcase classname="A" name="check"/></testsuite>')
            # All runners dropping the same suite must fail too.
            self.assertFalse(compare(root, names))
            with patch.dict(compare.__globals__, {"required_units": lambda: {"A.check"}}):
                self.check_invalid_reports(compare, names, root, game, xml)

    def check_invalid_reports(self, compare, names, root, game, xml):
        self.assertTrue(compare(root, names))
        original = xml.read_text()
        for bad in (original.replace("check", "different"), original.replace("/>", "><skipped/></testcase>"),
                    original.replace("/>", "><failure/></testcase>"), "<testsuite/>"):
            xml.write_text(bad)
            self.assertFalse(compare(root, names))
        xml.write_text(original)
        (game / "results.xml").unlink()
        self.assertFalse(compare(root, names))

    def test_matrix(self):
        jobs = runner["client_matrix"]()["include"]
        targets = [job["target"] for job in jobs]
        self.assertEqual(len(targets), len(set(targets)))
        self.assertIn("1.16.5-forge", targets)
        for loader in ("fabric", "neoforge"):
            job = next(job for job in jobs if job["target"] == "26.4-" + loader)
            self.assertTrue(job["sdl_egl"])

    def test_installations(self):
        jobs = runner["installation_matrix"]()["include"]
        self.assertEqual(set(runner["targets"]()), {j["target"] for j in jobs})
        self.assertEqual(len(jobs), len({(j["game"], j["loader"]) for j in jobs}))
        for job in jobs:
            self.assertEqual(job["game"].endswith("-fabric"), job["api"] != "none")
        self.assertEqual(["8.0.312"], [j["java"] for j in jobs if j["game"] == "1.16.4-forge"])
        self.assertIn(("1.20.1-neoforge", "1.20.1-forge"), {(j["game"], j["target"]) for j in jobs})
        self.assertIn(("26.4-neoforge", "26.4.0.6-beta"), {(j["game"], j["loader"]) for j in jobs})
        self.assertIn(("26.4.1-fabric", "26.4-fabric"), {(j["game"], j["target"]) for j in jobs})
        self.assertIn(("26.4.1-neoforge", "26.4-neoforge"), {(j["game"], j["target"]) for j in jobs})
        self.assertFalse(next(j for j in jobs if j["game"] == "1.20-fabric")["sdl_egl"])
        self.assertTrue(next(j for j in jobs if j["game"] == "26.4-fabric")["sdl_egl"])
        self.assertTrue(next(j for j in jobs if j["game"] == "26.4.1-fabric")["sdl_egl"])
        self.assertTrue(next(j for j in jobs if j["game"] == "26.4.1-neoforge")["sdl_egl"])

    def test_complete_run_required(self):
        rows = [f"{name}\tPASS\t120\tobservations" for name in runner["SCENARIOS"]]
        for events, error, expected in [
            (rows, "", True),
            ([], "", False),
            (rows[:-1], "", False),
            (rows + rows[-1:], "", False),
            (rows[::-1], "", False),
            ([rows[0].replace("PASS", "FAIL")] + rows[1:], "", False),
            ([rows[0].replace("observations", "")] + rows[1:], "", False),
            (rows, "crash after final test", False),
        ]:
            with self.subTest(events=events, error=error), tempfile.TemporaryDirectory() as tmp:
                workspace = Path(tmp)
                (workspace / "events.tsv").write_text("\n".join(events))
                with redirect_stdout(io.StringIO()), patch.dict("os.environ", {"GITHUB_STEP_SUMMARY": ""}):
                    self.assertEqual(expected, runner["report"]("test", workspace, error))
                suite = ET.parse(workspace / "results.xml").getroot()
                self.assertEqual(expected, suite.get("failures") == "0")
                self.assertEqual(len(suite.findall(".//failure")), int(suite.get("failures")))

    def test_only_the_known_forge_bootstrap_race_is_retried(self):
        installed = runpy.run_path(str(Path(__file__).with_name("installed-test.py")))
        is_transient = installed["_is_transient_launcher_failure"]
        trace = (
            'Exception in thread "main" java.util.ConcurrentModificationException\n'
            ' at MC-BOOTSTRAP/com.electronwill.nightconfig.core@3.6.4/com.electronwill.nightconfig.core.ConfigSpec.correct(ConfigSpec.java:655)\n'
            ' at MC-BOOTSTRAP/fmlloader@1.19.1-42.0.9/net.minecraftforge.fml.loading.FMLConfig.loadFrom(FMLConfig.java:54)\n'
        )
        with tempfile.TemporaryDirectory() as tmp:
            game = Path(tmp) / "run"
            log = Path(tmp) / "launch.log"
            log.write_text(trace)
            self.assertTrue(is_transient(log, game))
            for other in (trace.replace("42.0.9", "other"), trace.replace("ConfigSpec.correct", "Other"),
                          trace.replace("ConcurrentModificationException", "RuntimeException"),
                          "BattleMusicClient started\n" + trace):
                log.write_text(other)
                self.assertFalse(is_transient(log, game))

    def test_installed_transient_launcher_detection(self):
        installed = runpy.run_path(str(Path(__file__).with_name("installed-test.py")))
        is_transient = installed["_is_transient_launcher_failure"]
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            game = root / "run"
            (game / "crash-reports").mkdir(parents=True)
            (game / "logs").mkdir(parents=True)
            log = root / "launch.log"

            log.write_text("java.io.IOException: Server returned HTTP response code: 502 for URL: https://example.com\n")
            self.assertTrue(is_transient(log, game))

            (game / "logs" / "latest.log").write_text("Battle Music initialised\n")
            self.assertFalse(is_transient(log, game))
            (game / "logs" / "latest.log").unlink()

            (game / "crash-reports" / "crash.txt").write_text("boom\n")
            self.assertFalse(is_transient(log, game))
