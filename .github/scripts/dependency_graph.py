"""Combine the build and client resolutions into one GitHub dependency snapshot."""
import argparse
from collections import defaultdict
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import runpy
import tomllib
from urllib.parse import quote

from gradle_checksums import generated, write_metadata

ROOT = Path(__file__).resolve().parents[2]


def purl(module):
    group, name, version = module
    return f"pkg:maven/{quote(group, safe='')}/{quote(name, safe='')}@{quote(version, safe='')}"


def manifest(target, reports):
    edges = defaultdict(set)
    direct, runtime = set(), set()
    for path in reports:
        seen_target = False
        for line in path.read_text().splitlines():
            record = json.loads(line)
            config = record["path"]
            project_config = config.startswith(f":{target}:")
            seen_target |= project_config and bool(record["edges"])
            development = not project_config or "test" in config.lower() or "tool" in config.lower()
            for parent, child in record["edges"]:
                if generated(child):
                    continue
                child = tuple(child)
                edges.setdefault(child, set())
                if parent is None:
                    direct.add(child)
                elif not generated(parent):
                    edges[tuple(parent)].add(child)
                if not development:
                    runtime.add(child)
        if not seen_target:
            raise ValueError(f"{path} has no resolutions for {target}")

    # IDs are local to a manifest. Stable, distinct manifest names keep
    # different versions of the same Java package visible in the graph.
    ids = {module: ":".join(module) for module in sorted(edges)}
    if len(set(ids.values())) != len(ids):
        raise ValueError(f"Ambiguous module names for {target}")
    resolved = {
        key: {"package_url": purl(module),
              "relationship": "direct" if module in direct else "indirect",
              "scope": "runtime" if module in runtime else "development",
              "dependencies": sorted(ids[child] for child in edges[module])}
        for module, key in ids.items()
    }
    game, loader = target.rsplit("-", 1)
    build_file = f"build.{loader}26.gradle.kts" if game.startswith("26.") else "build.gradle.kts"
    return {"name": f"{target}/{build_file}", "file": {"source_location": build_file}, "resolved": resolved}


def check_target(target, info, properties):
    game, loader = target.rsplit("-", 1)
    deps = properties[target]["deps"]
    required = {f'me.shedaniel.cloth:cloth-config-{loader}:{deps["cloth_config"]}'}
    if loader == "fabric":
        version = deps.get("fabric_loader", properties["deps"]["fabric_loader"])
        # A development mod can raise the selected loader (e.g. 26.3).
        # Report Gradle's actual result and retain the independent install pin.
        loaders = [key for key in info["resolved"] if key.startswith("net.fabricmc:fabric-loader:")]
        if not loaders:
            raise ValueError(f"Fabric loader absent for {target}")
        if f"net.fabricmc:fabric-loader:{version}" not in loaders:
            print(f"{target} requested loader {version}, resolved {loaders}")
        required.add(f'net.fabricmc.fabric-api:fabric-api:{deps["fabric_api"]}')
    elif loader == "neoforge":
        required.add(f'net.neoforged:neoforge:{deps["neoforge"]}')
    else:
        required.add(f'net.minecraftforge:forge:{game}-{deps["forge"]}')
    resolved = info["resolved"]
    missing = required.difference(resolved)
    if missing or not any(dep["relationship"] == "indirect" for dep in resolved.values()):
        raise ValueError(f"Missing loader, mod or transitive dependencies for {target}: {sorted(missing)}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("inventory", type=Path)
    parser.add_argument("--checksums", action="store_true", help="generate a candidate for manual review")
    args = parser.parse_args()
    targets = runpy.run_path(str(ROOT / ".github/scripts/client-test.py"))["targets"]()
    properties = tomllib.loads((ROOT / "stonecutter.properties.toml").read_text())
    manifests = {}
    checksums = []
    for target in targets:
        folders = [args.inventory / f"dependencies-{phase}-{target}" for phase in ("build", "client")]
        info = manifest(target, [folder / "dependencies.jsonl" for folder in folders])
        check_target(target, info, properties)
        manifests[info["name"]] = info
        checksums.extend(folder / "checksums.json" for folder in folders)
        print(f'{target}: {len(info["resolved"])} packages including indirect dependencies')

    snapshot = {
        "version": 0, "sha": os.environ["GITHUB_SHA"], "ref": os.environ["GITHUB_REF"],
        "job": {"id": os.environ["GITHUB_RUN_ID"], "correlator": "battle-music-gradle-matrix"},
        "detector": {"name": "battle-music-gradle", "version": "1",
                     "url": f'https://github.com/{os.environ["GITHUB_REPOSITORY"]}'},
        "scanned": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "manifests": manifests,
    }
    output = Path("build/dependency-report")
    output.mkdir(parents=True, exist_ok=True)
    (output / "snapshot.json").write_text(json.dumps(snapshot, separators=(",", ":")))
    print(f"Validated {len(manifests)} manifests from {len(checksums)} resolutions")
    if args.checksums:
        write_metadata(checksums, output / "verification-metadata.xml")


if __name__ == "__main__":
    main()
