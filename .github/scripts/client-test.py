#!/usr/bin/env python3
"""Prepare and run one real Minecraft client against its matching vanilla server."""

import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import tomllib
import traceback
from xml.etree import ElementTree as ET
from urllib.request import urlopen


ROOT = Path(__file__).resolve().parents[2]
MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"


# Independent contract. A new scenario is required on every target. A clean
# process exit with missing, reordered or duplicate results is still a failure.
SCENARIOS = (
    "startup", "vanilla-mob-registry", "enabled-and-radius", "chat-warnings", "optional-and-custom-bosses",
    "threshold-los-crossfade", "vanilla-music-mute", "swarm-and-resume", "resume-after-song-end", "contact-mobs",
    "song-controls-and-recovery",
    "warning-files", "low-hp-warning", "one-totem-warning", "pvp", "death-and-respawn",
    "invalid-seek", "seek-and-disconnect",
)


def targets():
    settings = (ROOT / "settings.gradle.kts").read_text()
    declared = re.findall(r'^\s*version\("([^"]+)",\s*"([^"]+)"\)', settings, re.M)
    names = [name for name, _ in declared]
    properties = tomllib.loads((ROOT / "stonecutter.properties.toml").read_text())
    pinned = {key for key, value in properties.items() if isinstance(value, dict) and "-" in key}
    if not names or len(set(names)) != len(names) or set(names) != pinned:
        raise ValueError(f"Empty, duplicate or unmatched Stonecutter targets: {set(names) ^ pinned}")
    for name, version in declared:
        if not re.fullmatch(r"[0-9.]+-(fabric|forge|neoforge)", name) or name.split("-")[0] != version:
            raise ValueError(f"Invalid target {name} for Minecraft {version}")
    return names


def needs_egl(target):
    return tuple(map(int, target.split("-")[0].split("."))) >= (26, 3)


def client_matrix():
    jobs = []
    for target in targets():
        version, loader = target.rsplit("-", 1)
        # Every Minecraft version in targets() has a Fabric target, which owns
        # saving the shared asset cache; 26.x NeoForge links NeoFormRuntime assets
        # to the same directory so identical assets are never stored twice.
        jobs.append({
            "target": target,
            "asset_cache": version,
            "save_assets": loader == "fabric",
            "shared_neoform_assets": version.startswith("26.") and loader == "neoforge",
            "sdl_egl": needs_egl(target),
        })
    return {"include": jobs}


def installation_matrix():
    """Each advertised patch boots the same binary as its build target."""
    config = tomllib.loads((ROOT / "stonecutter.properties.toml").read_text())
    pins = tomllib.loads((ROOT / "tests/installation-pins.toml").read_text())
    jobs = []
    for target in targets():
        built, loader = target.rsplit("-", 1)
        deps = config[target]["deps"]
        for version in config[target]["mod"]["mc_releases"].split(","):
            version = version.strip()
            name = f"{version}-{loader}"
            api = "none"
            if loader == "fabric":
                release = deps.get("fabric_loader", config["deps"]["fabric_loader"])
                api = deps["fabric_api"] if version == built else pins[loader][version]
            else:
                release = deps[loader] if version == built else pins[loader][version]
            jobs.append((name, target, release, api))
        if target == "1.20.1-forge":
            # The Forge jar is also distributed as the 1.20.1 NeoForge mod.
            jobs.append(("1.20.1-neoforge", target, pins["neoforge"]["1.20.1"], "none"))
    # Exercise the new HUD's minimum supported loader as well as the build pin.
    minimum = config["26.4-neoforge"]["mod"]["loader_range"].split(",")[0][1:]
    if minimum != config["26.4-neoforge"]["deps"]["neoforge"]:
        jobs.append(("26.4-neoforge", "26.4-neoforge", minimum, "none"))
    matrix = []
    for name, target, release, api in jobs:
        version = tuple(map(int, name.split("-")[0].split(".")))
        java = 25 if version >= (26,) else 21 if version >= (1, 20, 5) else (
            17 if version >= (1, 18) else 16 if version >= (1, 17) else 8)
        # Forge 35 uses the ManifestEntryVerifier constructor removed in 8u322.
        # Only the offline, isolated 1.16.4 game process needs the legacy JDK.
        if name == "1.16.4-forge":
            java = "8.0.312"
        matrix.append(dict(game=name, target=target, loader=release, api=api, java=java, sdl_egl=needs_egl(name)))
    return {"include": matrix}


def required_units():
    """Discover the plain, zero-argument JUnit methods independently of Gradle reports."""
    base = ROOT / "tests/src/test/java"
    required = set()
    for path in base.rglob("*.java"):
        source = path.read_text()
        names = re.findall(r"@Test\s+(?:public\s+)?void\s+(\w+)\s*\(\s*\)", source)
        if len(set(names)) != len(re.findall(r"^\s*@Test\b", source, re.M)):
            raise ValueError(f"Unrecognized or duplicate JUnit declarations in {path}")
        suite = ".".join(path.relative_to(base).with_suffix("").parts)
        required.update(f"{suite}.{name}()" for name in names)
    if not required:
        raise ValueError("No required JUnit methods found")
    return required


def compare_results(root, names):
    """Compare actual test identities across runners, including skipped and missing cases."""
    suites = {}
    expected_units = required_units()
    for target in names:
        cases = {}
        for path in (root / f"unit-tests-{target}").rglob("TEST-*.xml"):
            for case in ET.parse(path).iter("testcase"):
                key = case.attrib["classname"] + "." + case.attrib["name"]
                cases[key] = key not in cases and not any(
                    case.find(status) is not None for status in ("failure", "error", "skipped"))
        suites[target] = cases
        expected_units.update(cases)

    lines = ["## Battle Music verification", "",
             "| Target | JUnit passed | In-game passed | Scenario time | Problems |",
             "|---|---:|---:|---:|---|"]
    complete = True
    for target, cases in suites.items():
        problems = sorted(k for k in expected_units if not cases.get(k))
        if not cases:
            problems = ["No JUnit results"]
        played = 0
        seconds = 0.0
        paths = list((root / f"client-tests-{target}").rglob("results.xml"))
        if len(paths) != 1:
            problems.append(f"Expected one game report, found {len(paths)}")
        else:
            suite = ET.parse(paths[0]).getroot()
            if suite.get("name") != target or [c.get("name") for c in suite.findall("testcase")] != list(SCENARIOS):
                problems.append("Unexpected game report or scenario list")
            for case in suite.findall("testcase"):
                if (case.findtext("system-out") or "").strip() and all(
                        case.find(status) is None for status in ("failure", "error", "skipped")):
                    played += 1
                    seconds += float(case.attrib["time"])
                else:
                    problems.append(case.get("name", "Unnamed scenario"))
        if problems:
            complete = False
            print(target, *problems, sep="\n  ")
        details = ", ".join(problems[:3]) or "—"
        if len(problems) > 3:
            details += f" (+{len(problems) - 3} more)"
        lines.append(f"| {target} | {sum(cases.values())}/{len(expected_units)} | {played}/{len(SCENARIOS)} "
                     f"| {seconds:.1f} s | {details} |")
    lines.extend(["", "Scenario time includes passed cases only. Download `client-tests-<target>` "
                  "for state, PCM measurements and logs, or `unit-tests-<target>` for JUnit details."])
    write_summary("\n".join(lines) + "\n")
    return complete and bool(expected_units)


def write_summary(summary):
    if os.getenv("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as out:
            out.write(summary)
    print(summary)


def get_json(url):
    for attempt in range(3):
        try:
            with urlopen(url, timeout=60) as response:
                return json.load(response)
        except (OSError, http.client.HTTPException, json.JSONDecodeError):
            if attempt == 2:
                raise
            time.sleep(5 * (attempt + 1))


def download_server(version, destination):
    entry = next(entry for entry in get_json(MANIFEST)["versions"] if entry["id"] == version)
    artifact = get_json(entry["url"])["downloads"]["server"]
    partial = destination.with_name(f".{destination.name}.part.{os.getpid()}")
    for attempt in range(3):
        digest = hashlib.sha1()
        try:
            with urlopen(artifact["url"], timeout=90) as response, partial.open("wb") as file:
                while chunk := response.read(1024 * 1024):
                    digest.update(chunk)
                    file.write(chunk)
            if digest.hexdigest() != artifact["sha1"]:
                raise RuntimeError(f"Minecraft {version} server download failed its SHA-1 check")
            partial.replace(destination)
            return
        except (OSError, http.client.HTTPException):
            partial.unlink(missing_ok=True)
            if attempt == 2:
                raise
            time.sleep(5 * (attempt + 1))
        except Exception:
            partial.unlink(missing_ok=True)
            raise


def run_client(target):
    target_dir = ROOT / "build" / "client-tests" / target
    target_dir.mkdir(parents=True, exist_ok=True)
    workspace = Path(tempfile.mkdtemp(prefix="run-", dir=target_dir))
    print(f"Testing {target} in {workspace}")
    try:
        launch(target, workspace)
    except Exception:
        opponent = workspace / "opponent.log"
        if opponent.exists():
            print("Last lines from the second Minecraft client")
            print("\n".join(opponent.read_text(errors="replace").splitlines()[-35:]))
        report(target, workspace, traceback.format_exc())
        raise
    if not report(target, workspace):
        raise RuntimeError(f"Incomplete or failed scenario results in {workspace}")
    import log_audit
    audit = log_audit.audit_client_dir(target, workspace)
    if not audit.ok:
        raise RuntimeError(log_audit.render_markdown_summary([audit]))


def report(target, workspace, error=""):
    events = workspace / "events.tsv"
    rows = events.read_text().splitlines() if events.exists() else []
    failure = workspace / "failure.txt"
    if failure.exists():
        error = failure.read_text() + error
    suite = ET.Element("testsuite", name=target)
    lines = [f"### Battle Music · {target}", "", "| Scenario | Result | Seconds |", "|---|---|---:|"]
    failures = 0
    for index, name in enumerate(SCENARIOS):
        case = ET.SubElement(suite, "testcase", classname=target, name=name)
        row = rows[index].split("\t", 3) if index < len(rows) else []
        if (len(row) == 4 and row[0] == name and row[1] == "PASS"
                and row[2].isdigit() and row[3].strip()):
            seconds = f"{int(row[2]) / 1000:.3f}"
            case.set("time", seconds)
            ET.SubElement(case, "system-out").text = row[3]
            lines.append(f"| {name} | PASS | {seconds} |")
        else:
            failures += 1
            message = f"Expected PASS for {name}, got {row or 'no result'}"
            ET.SubElement(case, "failure", message=message).text = error if failures == 1 else message
            lines.append(f"| {name} | {'FAILED' if row else 'NOT COMPLETED'} | — |")
    if len(rows) > len(SCENARIOS) or (error and not failures):
        failures += 1
        case = ET.SubElement(suite, "testcase", classname=target, name="runner")
        ET.SubElement(case, "failure", message="Unexpected results or process failure").text = error or str(rows)
        lines.append("| runner | FAILED | — |")
    suite.set("tests", str(len(suite)))
    suite.set("failures", str(failures))
    ET.indent(suite)
    ET.ElementTree(suite).write(workspace / "results.xml", encoding="utf-8", xml_declaration=True)
    summary = "\n".join(lines) + "\n"
    (workspace / "results.md").write_text(summary)
    write_summary(summary)
    return not failures


def launch(target, workspace):
    (workspace / "target").write_text(target)
    game = workspace / "client"
    config = game / "config"
    config.mkdir(parents=True)
    # Fit the expanded song controls in one frame on the private 1280x1100 display.
    (game / "options.txt").write_text("overrideWidth:1260\noverrideHeight:1080\nguiScale:2\ntutorialStep:none\n")
    (config / "battlemusic.json").write_text(json.dumps({
        "enabled": False,
        "debug": True,
        "bossRadius": 8,
        "detectionRadius": 12,
        "aggroMobCount": 2,
        "heavyAggroMobCount": 3,
        "resumeAggroMobCount": 1,
        "resumeWithinSeconds": 20,
        "includeMiniBosses": False,
        "extraBossIds": ["cow"],
        "heavyHealthThreshold": 8,
        "playerDamageThresholdHp": 2,
        "playerCombatTimeoutSeconds": 3,
        "warningVolumePercent": 50,
        "warningScalePercent": 60,
        "warningStartTransparency": 60,
        "warningEndTransparency": 20,
        "warningTransitionSeconds": 0.6,
        "warningHoldSeconds": 0.4,
        "warningFadeSeconds": 0.5,
        "requireLineOfSight": False,
        "fadeInDurationSeconds": 0.2,
        "heavyCrossfadeSeconds": 0.7,
        "fadeOutDelaySeconds": 0.5,
        "fadeOutDurationSeconds": 0.5,
        "battleResumeEnabled": False,
        "songSettings": {"Regular Battle/regular.ogg": {"seekSeconds": 0.5}},
    }))
    fixtures = ROOT / "tests" / "src" / "fixtures" / "resources" / "audio-fixtures"
    for folder, name, fixture in [
        ("Regular Battle", "regular.ogg", "split.ogg"),
        ("Heavy Battle", "heavy.ogg", "stereo.ogg"),
    ]:
        playlist = game / "battlemusic" / folder
        playlist.mkdir(parents=True)
        shutil.copyfile(fixtures / fixture, playlist / name)

    server = workspace / "server"
    server.mkdir()
    with socket.socket() as binding:
        binding.bind(("127.0.0.1", 0))
        port = binding.getsockname()[1]
    (workspace / "port").write_text(str(port))
    (server / "eula.txt").write_text("eula=true\n")
    (server / "server.properties").write_text(
        f"server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\n"
        "white-list=false\nenforce-whitelist=false\npause-when-empty-seconds=-1\n"
        "enforce-secure-profile=false\nview-distance=4\nsimulation-distance=4\n"
        "spawn-protection=0\nlevel-type=flat\nlevel-seed=42\n"
    )
    download_server(target.rsplit("-", 1)[0], server / "server.jar")

    classes = workspace / "classes"
    classes.mkdir()
    test_sources = sorted((ROOT / "tests" / "src" / "client" / "java").rglob("*.java"))
    recording_line = ROOT / "tests/src/fixtures/java/me/lemon553311/battlemusic/testing/RecordingAudioLine.java"
    subprocess.run(["javac", "--release", "8", "-d", classes, *test_sources, recording_line], check=True)
    manifest = workspace / "agent.mf"
    manifest.write_text("Premain-Class: me.lemon553311.battlemusic.clienttest.ClientTestAgent\n")
    subprocess.run(["jar", "cfm", workspace / "client-test.jar", manifest, "-C", classes, "."], check=True)

    environment = dict(os.environ, LIBGL_ALWAYS_SOFTWARE="1", ALSOFT_DRIVERS="null")
    if needs_egl(target):
        # SDL's GLX visual selection cannot find a matching visual on Xvfb.
        environment["SDL_VIDEO_FORCE_EGL"] = "1"
    subprocess.run([
        "xvfb-run", "-a", "-s", "-screen 0 1280x1100x24",
        "bash", ".github/scripts/gradle-with-retry.sh", f":{target}:runClient",
        "--configure-on-demand", "--no-daemon", "--stacktrace", f"-PbattleMusicClientTest={workspace}",
    ], cwd=ROOT, env=environment, check=True)


if __name__ == "__main__":
    if sys.argv[1:] == ["--matrix"]:
        print(json.dumps(client_matrix(), separators=(",", ":")))
    elif sys.argv[1:] == ["--installations"]:
        print(json.dumps(installation_matrix(), separators=(",", ":")))
    elif len(sys.argv) == 3 and sys.argv[1] == "--summary":
        if not compare_results(Path(sys.argv[2]), targets()):
            sys.exit("Incomplete or inconsistent results across targets")
    elif len(sys.argv) == 2 and sys.argv[1] in targets():
        run_client(sys.argv[1])
    else:
        sys.exit("Usage: client-test.py TARGET or --matrix, --installations or --summary REPORT_DIRECTORY")
