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
