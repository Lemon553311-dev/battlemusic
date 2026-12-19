#!/usr/bin/env python3
"""Check the collected jar in a stock client, with only required dependencies."""
import argparse
import hashlib
import http.client
from io import BytesIO
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import time
import tomllib
from urllib.parse import quote
from urllib.request import Request, urlopen
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parents[2]
BASE = "me/lemon553311/battlemusic/"
MIXINS = "battlemusic.mixins.json"


def verify_jar(path, version, loader):
    """Check packaging independently of loader discovery and development launches."""
    game = tuple(map(int, version.split(".")))
    java = 25 if game >= (26,) else 21 if game >= (1, 20, 5) else 17 if game >= (1, 18) else 16 if game >= (1, 17) else 8
    with ZipFile(path) as jar:
        bad = jar.testzip()
        if bad:
            raise ValueError(f"{path} failed CRC check at {bad}")
        if "LICENSE" not in jar.namelist() or jar.read("LICENSE") != (ROOT / "LICENSE").read_bytes():
            raise ValueError(f"{path} must include the complete project LICENSE")
        required = {MIXINS, BASE + "BattleMusicClient.class", BASE + "warning/WarningCues.class",
                    BASE + "chat/ChatWarnings.class", BASE + "chat/ClientChat.class",
                    BASE + "mixin/ClientPacketListenerMixin.class", BASE + "mixin/ChatSettingsMixin.class"}
        missing = required.difference(jar.namelist())
        if missing:
            raise ValueError(f"Missing jar entries: {sorted(missing)}")
        for entry in jar.namelist():
            if entry.endswith(".ogg") or any(token in entry for token in (
                    "/lastheart/", "/lasttotem/", "last_heart_standing", "last_totem_standing",
                    "/testing/", "/clienttest/", "/gametest/", "InstalledClient.class")):
                raise ValueError(f"Unexpected legacy or test file in {path}: {entry}")
            if entry.endswith(".class"):
                header = jar.read(entry)[:8]
                if header[:4] != b"\xca\xfe\xba\xbe" or int.from_bytes(header[6:], "big") != java + 44:
                    raise ValueError(f"Expected Java {java} bytecode in {entry}, got {header.hex()}")
        config = json.loads(jar.read(MIXINS))
        for mixin in ("ClientPacketListenerMixin", "ChatSettingsMixin"):
            if mixin not in config.get("client", ()):
                raise ValueError(f"Missing client mixin {mixin}")
        if loader == "fabric":
            registered = MIXINS in json.loads(jar.read("fabric.mod.json"))["mixins"]
        elif loader == "forge" or game == (1, 20, 1):
            # The 1.20.1 NeoForge fork uses the same jar and manifest as Forge.
            registered = f"MixinConfigs: {MIXINS}" in jar.read("META-INF/MANIFEST.MF").decode()
        else:
            file = "neoforge.mods.toml" if game >= (1, 20, 5) else "mods.toml"
            metadata = tomllib.loads(jar.read("META-INF/" + file).decode())
            if game < (1, 20, 5):
                deps = metadata["dependencies"]["battlemusic"]
                if {dep["modId"] for dep in deps} != {"minecraft", "neoforge"} or any(
                        dep.get("mandatory") is not True or dep.get("type") != "required" for dep in deps):
                    raise ValueError("Expected dependencies for both FML 1 and 2")
            if game >= (26,) and "pack.mcmeta" in jar.namelist():
                raise ValueError("NeoForge 26.x should supply default resource pack metadata")
            registered = any(item["config"] == MIXINS for item in metadata.get("mixins", []))
        if not registered:
            raise ValueError(f"{path} does not register {MIXINS} for {loader}")
    # Read the actual remapped class literal. Forge, Fabric and non-obfuscated
    # Minecraft do not use the same binary name for the packet listener.
    description = subprocess.check_output([
        "javap", "-v", "-classpath", path, "me.lemon553311.battlemusic.mixin.ClientPacketListenerMixin"
    ], text=True)
    target = re.search(r"org\.spongepowered\.asm\.mixin\.Mixin\(\s*value=\[class L([\w$/]+);\]", description)
    if not target:
        raise ValueError(f"Missing packet listener target in {path}")
    print(f"Verified {path.name} (Java {java}), SHA-256 {hashlib.sha256(path.read_bytes()).hexdigest()}")
    return target.group(1)


def hmc_version(version, loader, pin):
    # HeadlessMC uses Prism's NeoForge build name after the Minecraft prefix.
    # For 1.21 -> 21.0.110-beta this is 0.110-beta, for 26.4 -> 26.4.0.21-beta it is 0.21-beta.
    if loader == "neoforge" and version != "1.20.1":
        prefix = version.removeprefix("1.") + "."
        if not pin.startswith(prefix):
            raise ValueError(f"NeoForge {pin} does not target Minecraft {version}")
        return pin[len(prefix):]
    return pin


def install_api(mods, api):
    # Older Maven artifacts are metadata-only jars. The published distribution
    # includes the actual lifecycle, networking and rendering modules.
    name = f"fabric-api-{api}.jar"
    url = f"https://api.modrinth.com/v2/project/P7dR8mSH/version/{quote(api)}"
    headers = {"User-Agent": "Lemon553311-dev/battlemusic/client-tests"}
    for attempt in range(3):
        try:
            with urlopen(Request(url, headers=headers), timeout=60) as response:
                release = json.load(response)
            files = [file for file in release["files"] if file["filename"] == name]
            if release["version_number"] != api or len(files) != 1:
                raise ValueError(f"Expected one published distribution for {name}")
            artifact = files[0]
            with urlopen(Request(artifact["url"], headers=headers), timeout=90) as response:
                contents = response.read()
            if hashlib.sha512(contents).hexdigest() != artifact["hashes"]["sha512"]:
                raise ValueError(f"Invalid checksum for {name}")
            with ZipFile(BytesIO(contents)) as jar:
                metadata = json.loads(jar.read("fabric.mod.json"))
                if metadata["version"] != api or not metadata.get("jars"):
                    raise ValueError(f"Incorrect or incomplete Fabric API distribution for {name}")
                print(f"Verified {name} with {len(metadata['jars'])} nested modules", flush=True)
            (mods / name).write_bytes(contents)
            return
        except (OSError, http.client.HTTPException):
            if attempt == 2:
                raise
            time.sleep(5 * (attempt + 1))


TRANSIENT_LAUNCHER_ERROR_RE = re.compile(
    r"(?:"
    r"HTTP response code: (?:429|5\d\d)"
    r"|Server returned HTTP response code: (?:429|5\d\d)"
    r"|status code (?:429|5\d\d)"
    r"|java\.net\.(?:SocketException|SocketTimeoutException|ConnectException|UnknownHostException)"
    r"|javax\.net\.ssl\.SSLException"
    r"|Failed to download"
    r")"
)

def _is_forge_nightconfig_race(text: str) -> bool:
    return all(frame in text for frame in (
        'Exception in thread "main" java.util.ConcurrentModificationException',
        "com.electronwill.nightconfig.core@3.6.4/com.electronwill.nightconfig.core.ConfigSpec.correct(",
        "fmlloader@1.19.1-42.0.9/net.minecraftforge.fml.loading.FMLConfig.loadFrom(",
    ))


def _is_transient_launcher_failure(log: Path, game_dir: Path) -> bool:
    # Retry only failures before the mod starts. A first-run race in the
    # pinned Forge loader can interrupt NightConfig writing fml.toml.
    if any((game_dir / "crash-reports").glob("*")):
        return False
    latest = game_dir / "logs" / "latest.log"
    text = log.read_text(errors="replace") if log.is_file() else ""
    for output in (text, latest.read_text(errors="replace") if latest.is_file() else ""):
        if "Battle Music" in output or "BattleMusicClient" in output:
            return False
    return _is_forge_nightconfig_race(text) or bool(TRANSIENT_LAUNCHER_ERROR_RE.search(text))


def build_agent(workspace):
    source = ROOT / "tests/src/installed/java/InstalledClient.java"
    subprocess.run(["javac", "--release", "8", "-d", workspace, source], check=True)
    agent = workspace / "probe.jar"
    with ZipFile(agent, "w") as jar:
        jar.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nPremain-Class: InstalledClient\n\n")
        jar.write(workspace / "InstalledClient.class", "InstalledClient.class")
    return agent


def run(target, pin, api, jar):
    version, loader = target.rsplit("-", 1)
    if not re.fullmatch(r"[0-9.]+-(fabric|forge|neoforge)", target):
        raise ValueError(f"Invalid target {target}")
    if (loader == "fabric") != (api != "none"):
        raise ValueError(f"Expected a Fabric API pin only for Fabric, got {target} with {api}")
    listener = verify_jar(jar, version, loader)
    directory = ROOT / "build/installed-tests" / target
    directory.mkdir(parents=True, exist_ok=True)
    workspace = Path(tempfile.mkdtemp(prefix="run-", dir=directory))
    print(f"Testing {target} on {loader} {pin} in {workspace}", flush=True)
    game = workspace / "run"
    mods = game / "mods"
    mods.mkdir(parents=True)
    shutil.copyfile(jar, mods / jar.name)
    if loader == "fabric":
        install_api(mods, api)
    agent = build_agent(workspace)
    hmc = workspace / "HeadlessMC"
    hmc.mkdir()
    game_java = os.environ.get("GAME_JAVA_HOME") or os.environ["JAVA_HOME"]
    cache = Path(os.environ.get("HMC_MC_DIR", ROOT / "build/installed-cache")).resolve()
    (hmc / "config.properties").write_text(
        f"hmc.java.versions={game_java}\nhmc.files.game={game}\nhmc.files.mc={cache}\n"
        "hmc.files.game-for-each-version=false\nhmc.jline.enabled=false\nhmc.assets.dummy=true\n"
    )
    env = dict(os.environ, HMC_FILES_LOCATION=str(hmc), LIBGL_ALWAYS_SOFTWARE="1", ALSOFT_DRIVERS="null")
    if tuple(map(int, version.split("."))) >= (26, 3):
        env["SDL_VIDEO_FORCE_EGL"] = "1"
    command = [
        "xvfb-run", "-a", "-s", "-screen 0 1280x720x24 +extension GLX +render -noreset",
        "java", "-Dhmc.xvfb.check=true", "-jar", Path(os.environ["HMC_JAR"]).resolve(),
        "launch", "--offline", "--jvm", f"-Xmx2G -Dprobe.listener={listener} -javaagent:{agent}={workspace}",
        loader, version, hmc_version(version, loader, pin),
    ]
    log = workspace / "launch.log"
    marker = workspace / "passed.txt"
    for attempt in range(2):
        with log.open("wb") as stream:
            result = subprocess.run(command, cwd=workspace, env=env, stdout=stream, stderr=subprocess.STDOUT)
        if result.returncode == 0 and marker.is_file():
            break
        if attempt == 0 and not marker.exists() and _is_transient_launcher_failure(log, game):
            log_text = log.read_text(errors="replace")
            log.rename(workspace / "launch-attempt-1.log")
            fml_toml = game / "config" / "fml.toml"
            if _is_forge_nightconfig_race(log_text) and fml_toml.is_file():
                fml_toml.unlink()
            print(f"::warning::Transient launcher failure before mod startup for {target}. Retrying once in 10s.", flush=True)
            time.sleep(10)
            continue
        break
    if result.returncode or not marker.is_file():
        print("\n".join(log.read_text(errors="replace").splitlines()[-100:]))
        raise RuntimeError(f"{target} failed packaged client startup (exit {result.returncode}), see {log}")
    print(marker.read_text())
    import log_audit
    audit = log_audit.audit_installed_dir(target, workspace)
    if not audit.ok:
        raise RuntimeError(log_audit.render_markdown_summary([audit]))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("target")
    parser.add_argument("loader_version")
    parser.add_argument("fabric_api")
    parser.add_argument("jar", type=Path)
    args = parser.parse_args()
    run(args.target, args.loader_version, args.fabric_api, args.jar)
