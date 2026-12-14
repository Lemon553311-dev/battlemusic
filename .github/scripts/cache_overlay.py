#!/usr/bin/env python3
"""Manage two-layer Gradle module caches (shared tier base + per-target delta).

The base layer caches shared Gradle/Loom/Minecraft libraries once per buildscript
tier. The target layer extracts and merges only files absent from the base
file manifest so 32 targets do not store 32 full copies of shared JARs.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import sys
import tomllib


ROOT = Path(__file__).resolve().parents[2]
BASE_SAVE_REPRESENTATIVES = frozenset({"1.21.8-neoforge", "26.3-fabric", "26.3-neoforge"})
SHARED_INPUT_FILES = (
    ".github/gradle/verification-metadata.xml",
    "gradle.properties",
    "settings.gradle.kts",
    "stonecutter.gradle.kts",
    "tests/build.gradle.kts",
    "gradle/wrapper/gradle-wrapper.properties",
)


def tier_for_target(target: str) -> tuple[str, str]:
    if "-" not in target:
        return "loom", "build.gradle.kts"
    version, loader = target.rsplit("-", 1)
    try:
        major = int(version.split(".", 1)[0])
    except ValueError:
        return "loom", "build.gradle.kts"
    if major >= 26:
        if loader == "fabric":
            return "fabric26", "build.fabric26.gradle.kts"
        if loader == "neoforge":
            return "neoforge26", "build.neoforge26.gradle.kts"
    return "loom", "build.gradle.kts"


def cache_plan(target: str, root: Path = ROOT) -> dict[str, str]:
    tier, buildscript = tier_for_target(target)
    base_digest = hashlib.sha256()
    for rel in (*SHARED_INPUT_FILES, buildscript):
        file_path = root / rel
        base_digest.update(rel.encode("utf-8"))
        base_digest.update(b"\0")
        base_digest.update(file_path.read_bytes())
        base_digest.update(b"\0")
    base_hash = base_digest.hexdigest()[:32]

    properties = tomllib.loads((root / "stonecutter.properties.toml").read_text(encoding="utf-8"))
    target_section = properties.get(target, {})
    target_payload = {
        "base_hash": base_hash,
        "global_deps": properties.get("deps", {}),
        "target_deps": target_section.get("deps", {}),
        "target_build": target_section.get("build", {}),
    }
    dep_hash = hashlib.sha256(
        json.dumps(target_payload, sort_keys=True, separators=(",", ":")).encode("utf-8")
    ).hexdigest()[:32]

    return {
        "cache_tier": tier,
        "save_base": "true" if target in BASE_SAVE_REPRESENTATIVES else "false",
        "base_hash": base_hash,
        "dep_hash": dep_hash,
    }


def _rel_files(root: Path) -> list[str]:
    if not root.exists():
        return []
    files: list[str] = []
    for path in root.rglob("*"):
        if path.is_file():
            files.append(path.relative_to(root).as_posix())
    files.sort()
    return files


def snapshot_base(root: Path, out_manifest: Path) -> int:
    files = _rel_files(root)
    out_manifest.parent.mkdir(parents=True, exist_ok=True)
    out_manifest.write_text("\n".join(files) + ("\n" if files else ""), encoding="utf-8")
    return len(files)


def _link_or_copy(src: Path, dst: Path) -> None:
    dst.parent.mkdir(parents=True, exist_ok=True)
    if dst.exists():
        return
    try:
        os.link(src, dst)
    except OSError:
        shutil.copy2(src, dst)


def merge_overlay(src: Path, dst: Path) -> int:
    if not src.exists():
        return 0
    count = 0
    for path in src.rglob("*"):
        if not path.is_file():
            continue
        rel = path.relative_to(src)
        target = dst / rel
        if not target.exists():
            _link_or_copy(path, target)
            count += 1
    return count


def prepare_delta(root: Path, base_manifest: Path, out_overlay: Path) -> int:
    if out_overlay.exists():
        shutil.rmtree(out_overlay)
    base_files: set[str] = set()
    if base_manifest.is_file():
        base_files = {line.strip() for line in base_manifest.read_text(encoding="utf-8").splitlines() if line.strip()}

    copied = 0
    for rel in _rel_files(root):
        if rel in base_files:
            continue
        _link_or_copy(root / rel, out_overlay / rel)
        copied += 1
    return copied


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_plan = sub.add_parser("plan", help="Compute tier and scoped dependency hashes for a target")
    p_plan.add_argument("--target", required=True)

    p_snap = sub.add_parser("snapshot", help="Record base cache relative file paths")
    p_snap.add_argument("--root", type=Path, required=True)
    p_snap.add_argument("--out", type=Path, required=True)

    p_merge = sub.add_parser("merge", help="Merge overlay files into modules-2/files-2.1")
    p_merge.add_argument("--src", type=Path, required=True)
    p_merge.add_argument("--dst", type=Path, required=True)

    p_prep = sub.add_parser("prepare", help="Extract files not in base manifest into overlay dir")
    p_prep.add_argument("--root", type=Path, required=True)
    p_prep.add_argument("--base-list", type=Path, required=True)
    p_prep.add_argument("--out", type=Path, required=True)

    args = parser.parse_args()
    gh_out = os.environ.get("GITHUB_OUTPUT")
    if args.cmd == "plan":
        plan = cache_plan(args.target)
        print(json.dumps(plan, sort_keys=True))
        if gh_out:
            with open(gh_out, "a", encoding="utf-8") as fh:
                for k, v in plan.items():
                    fh.write(f"{k}={v}\n")
    elif args.cmd == "snapshot":
        n = snapshot_base(args.root, args.out)
        print(f"Snapshotted {n} base module files")
    elif args.cmd == "merge":
        n = merge_overlay(args.src, args.dst)
        print(f"Merged {n} target overlay files")
    elif args.cmd == "prepare":
        n = prepare_delta(args.root, args.base_list, args.out)
        print(f"Prepared {n} target delta files")
        if gh_out:
            with open(gh_out, "a", encoding="utf-8") as fh:
                fh.write(f"nonempty={'true' if n > 0 else 'false'}\n")
                fh.write(f"count={n}\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
