#!/usr/bin/env python3
"""Prepare and run one real Minecraft client against its matching vanilla server."""

import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import sys
import tempfile
from urllib.request import urlopen


ROOT = Path(__file__).resolve().parents[2]
MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"


def targets():
    settings = (ROOT / "settings.gradle.kts").read_text()
    return re.findall(r'^\s*version\("([^"]+-(?:fabric|forge|neoforge))",', settings, re.M)


def client_matrix():
    jobs = []
    for target in targets():
        version, loader = target.rsplit("-", 1)
        # The 26.x NeoForge targets use ModDevGradle, which has its own asset directory.
        cache = "neoformruntime" if version.startswith("26.") and loader == "neoforge" else "fabric-loom"
        jobs.append({"target": target, "asset_cache": f"{cache}-{version}"})
    return {"include": jobs}


def get_json(url):
    with urlopen(url, timeout=60) as response:
        return json.load(response)


def download_server(version, destination):
    entry = next(entry for entry in get_json(MANIFEST)["versions"] if entry["id"] == version)
    artifact = get_json(entry["url"])["downloads"]["server"]
    digest = hashlib.sha1()
    with urlopen(artifact["url"], timeout=90) as response, destination.open("wb") as file:
        while chunk := response.read(1024 * 1024):
            digest.update(chunk)
            file.write(chunk)
    if digest.hexdigest() != artifact["sha1"]:
        raise RuntimeError(f"Minecraft {version} server download failed its SHA-1 check")


def run_client(target):
    target_dir = ROOT / "build" / "client-tests" / target
    target_dir.mkdir(parents=True, exist_ok=True)
    workspace = Path(tempfile.mkdtemp(prefix="run-", dir=target_dir))
    game = workspace / "client"
    config = game / "config"
    config.mkdir(parents=True)
    (config / "battlemusic.json").write_text(json.dumps({
        "enabled": False,
        "debug": True,
        "bossRadius": 8,
        "detectionRadius": 12,
        "aggroMobCount": 2,
        "heavyAggroMobCount": 15,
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
        ("Regular Battle", "regular.ogg", "mono.ogg"),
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
    if target.startswith("26.3-"):
        # SDL's GLX visual selection cannot find a matching visual on Xvfb.
        environment["SDL_VIDEO_FORCE_EGL"] = "1"
    subprocess.run([
        "xvfb-run", "-a", "-s", "-screen 0 1280x720x24",
        "bash", ".github/scripts/gradle-with-retry.sh", f":{target}:runClient",
        "--configure-on-demand", "--no-daemon", "--stacktrace", f"-PbattleMusicClientTest={workspace}",
    ], cwd=ROOT, env=environment, check=True)
    if not (workspace / "passed").is_file():
        raise RuntimeError(f"The client exited before finishing the scenarios. Logs are in {workspace}")


if __name__ == "__main__":
    if sys.argv[1:] == ["--matrix"]:
        print(json.dumps(client_matrix(), separators=(",", ":")))
    elif len(sys.argv) == 2 and sys.argv[1] in targets():
        run_client(sys.argv[1])
    else:
        sys.exit("Usage: client-test.py TARGET or --matrix")
