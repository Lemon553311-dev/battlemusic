#!/usr/bin/env python3
"""Fail-closed download and SHA-256 verification for legacy unsigned JDKs.

Modern Temurin releases (8u514+, 17, 21, 25) publish GPG signatures verified by
actions/setup-java with verify-signature=true. Legacy Temurin releases required
for older Minecraft targets (16.0.2+7 for 1.17/1.17.1; 8.0.312+7 for 1.16.4
Forge 35) lack upstream .sig files and therefore use pinned SHA-256 checksums
verified against Adoptium release metadata before archive extraction.
"""

from __future__ import annotations

import argparse
import hashlib
import hmac
import http.client
import os
import shutil
import sys
import time
import urllib.request
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class PinnedJdk:
    distribution: str
    version: str
    os: str
    arch: str
    filename: str
    url: str
    sha256: str


# Expected SHA-256 digests obtained independently from upstream Adoptium release
# .sha256.txt files and Adoptium v3 asset metadata (https://api.adoptium.net).
LEGACY_JDKS: dict[tuple[str, str, str, str], PinnedJdk] = {
    ("temurin", "16.0.2+7", "linux", "x64"): PinnedJdk(
        distribution="temurin",
        version="16.0.2+7",
        os="linux",
        arch="x64",
        filename="OpenJDK16U-jdk_x64_linux_hotspot_16.0.2_7.tar.gz",
        url="https://github.com/adoptium/temurin16-binaries/releases/download/jdk-16.0.2%2B7/OpenJDK16U-jdk_x64_linux_hotspot_16.0.2_7.tar.gz",
        sha256="323d6d7474a359a28eff7ddd0df8e65bd61554a8ed12ef42fd9365349e573c2c",
    ),
    ("temurin", "16.0.2+7", "linux", "aarch64"): PinnedJdk(
        distribution="temurin",
        version="16.0.2+7",
        os="linux",
        arch="aarch64",
        filename="OpenJDK16U-jdk_aarch64_linux_hotspot_16.0.2_7.tar.gz",
        url="https://github.com/adoptium/temurin16-binaries/releases/download/jdk-16.0.2%2B7/OpenJDK16U-jdk_aarch64_linux_hotspot_16.0.2_7.tar.gz",
        sha256="cb77d9d126f97898dfdc8b5fb694d1e0e5d93d13a0a6cb2aeda76f8635384340",
    ),
    ("temurin", "16.0.2+7", "mac", "x64"): PinnedJdk(
        distribution="temurin",
        version="16.0.2+7",
        os="mac",
        arch="x64",
        filename="OpenJDK16U-jdk_x64_mac_hotspot_16.0.2_7.tar.gz",
        url="https://github.com/adoptium/temurin16-binaries/releases/download/jdk-16.0.2%2B7/OpenJDK16U-jdk_x64_mac_hotspot_16.0.2_7.tar.gz",
        sha256="27975d9e695cfbb93861540926f9f7bcac973a254ceecbee549706a99cbbdf95",
    ),
    ("temurin", "16.0.2+7", "windows", "x64"): PinnedJdk(
        distribution="temurin",
        version="16.0.2+7",
        os="windows",
        arch="x64",
        filename="OpenJDK16U-jdk_x64_windows_hotspot_16.0.2_7.zip",
        url="https://github.com/adoptium/temurin16-binaries/releases/download/jdk-16.0.2%2B7/OpenJDK16U-jdk_x64_windows_hotspot_16.0.2_7.zip",
        sha256="40191ffbafd8a6f9559352d8de31e8d22a56822fb41bbcf45f34e3fd3afa5f9e",
    ),
    ("temurin", "8.0.312+7", "linux", "x64"): PinnedJdk(
        distribution="temurin",
        version="8.0.312+7",
        os="linux",
        arch="x64",
        filename="OpenJDK8U-jdk_x64_linux_hotspot_8u312b07.tar.gz",
        url="https://github.com/adoptium/temurin8-binaries/releases/download/jdk8u312-b07/OpenJDK8U-jdk_x64_linux_hotspot_8u312b07.tar.gz",
        sha256="699981083983b60a7eeb511ad640fae3ae4b879de5a3980fe837e8ade9c34a08",
    ),
    ("temurin", "8.0.312+7", "linux", "aarch64"): PinnedJdk(
        distribution="temurin",
        version="8.0.312+7",
        os="linux",
        arch="aarch64",
        filename="OpenJDK8U-jdk_aarch64_linux_hotspot_8u312b07.tar.gz",
        url="https://github.com/adoptium/temurin8-binaries/releases/download/jdk8u312-b07/OpenJDK8U-jdk_aarch64_linux_hotspot_8u312b07.tar.gz",
        sha256="87ff502eba3008cac71edeb9595398a73dc14883fe3072d152e731bf0877897e",
    ),
    ("temurin", "8.0.312+7", "mac", "x64"): PinnedJdk(
        distribution="temurin",
        version="8.0.312+7",
        os="mac",
        arch="x64",
        filename="OpenJDK8U-jdk_x64_mac_hotspot_8u312b07.tar.gz",
        url="https://github.com/adoptium/temurin8-binaries/releases/download/jdk8u312-b07/OpenJDK8U-jdk_x64_mac_hotspot_8u312b07.tar.gz",
        sha256="2428e7fbd0dfb7416783df89398c0ccc0fa883f4fabce0e9b83388bc2109268e",
    ),
    ("temurin", "8.0.312+7", "windows", "x64"): PinnedJdk(
        distribution="temurin",
        version="8.0.312+7",
        os="windows",
        arch="x64",
        filename="OpenJDK8U-jdk_x64_windows_hotspot_8u312b07.zip",
        url="https://github.com/adoptium/temurin8-binaries/releases/download/jdk8u312-b07/OpenJDK8U-jdk_x64_windows_hotspot_8u312b07.zip",
        sha256="d957ada22f53d201d78f0ad3844e9e55da0b279e67c1e6c9366276cb5d8a981a",
    ),
}

# Pinned legacy version aliases (e.g. mod.java=16 -> final 16.0.2+7 release;
# installation-pins.toml "8.0.312" -> 8.0.312+7). Any other legacy or unpinned
# Temurin 8.0.<old>/16.* specifier is rejected rather than silently downgraded.
PINNED_LEGACY_ALIASES: dict[tuple[str, str], str] = {
    ("temurin", "16"): "16.0.2+7",
    ("temurin", "16.0.2+7"): "16.0.2+7",
    ("temurin", "8.0.312"): "8.0.312+7",
    ("temurin", "8.0.312+7"): "8.0.312+7",
}

SIGNED_MAJORS: set[str] = {"8", "17", "21", "25"}

OS_ALIASES: dict[str, str] = {
    "linux": "linux",
    "macos": "mac",
    "mac": "mac",
    "darwin": "mac",
    "windows": "windows",
    "win32": "windows",
}

ARCH_ALIASES: dict[str, str] = {
    "x64": "x64",
    "x86_64": "x64",
    "amd64": "x64",
    "arm64": "aarch64",
    "aarch64": "aarch64",
}


def normalize_os(raw_os: str) -> str:
    norm = OS_ALIASES.get(raw_os.strip().lower())
    if not norm:
        raise ValueError(f"Unsupported runner OS for JDK verification: {raw_os!r}")
    return norm


def normalize_arch(raw_arch: str) -> str:
    norm = ARCH_ALIASES.get(raw_arch.strip().lower())
    if not norm:
        raise ValueError(f"Unsupported runner architecture for JDK verification: {raw_arch!r}")
    return norm


def resolve_jdk_policy(distribution: str, version: str, raw_os: str, raw_arch: str) -> dict[str, str]:
    dist = distribution.strip().lower()
    ver = version.strip()
    norm_os = normalize_os(raw_os)
    norm_arch = normalize_arch(raw_arch)

    if dist != "temurin":
        raise ValueError(f"Unsupported JDK distribution {distribution!r}; only 'temurin' is configured")

    pinned_ver = PINNED_LEGACY_ALIASES.get((dist, ver))
    if pinned_ver is not None:
        spec = LEGACY_JDKS.get((dist, pinned_ver, norm_os, norm_arch))
        if spec is None:
            raise ValueError(
                f"No verified checksum pinned for legacy JDK {dist} {pinned_ver} on {norm_os}/{norm_arch}"
            )
        return {
            "mode": "pinned-checksum",
            "resolved-version": pinned_ver,
            "setup-java-arch": norm_arch,
            "sha256": spec.sha256,
        }

    if ver in SIGNED_MAJORS:
        return {
            "mode": "gpg-signature",
            "resolved-version": ver,
            "setup-java-arch": norm_arch,
        }

    raise ValueError(
        f"JDK {dist} {ver!r} is neither a verified signed major {sorted(SIGNED_MAJORS)} "
        f"nor a pinned legacy checksum release"
    )


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        while True:
            chunk = handle.read(1024 * 1024)
            if not chunk:
                break
            digest.update(chunk)
    return digest.hexdigest()


def verify_sha256(path: Path, expected_sha256: str) -> None:
    actual = sha256_file(path)
    if not hmac.compare_digest(actual.lower(), expected_sha256.lower()):
        raise ValueError(
            f"SHA-256 mismatch for {path.name}: expected {expected_sha256.lower()}, got {actual.lower()}"
        )


def download_and_verify(
    distribution: str,
    version: str,
    raw_os: str,
    raw_arch: str,
    dest_dir: Path,
    urlopen=urllib.request.urlopen,
) -> Path:
    policy = resolve_jdk_policy(distribution, version, raw_os, raw_arch)
    if policy["mode"] != "pinned-checksum":
        raise ValueError(f"JDK {distribution} {version} does not use pinned-checksum download mode")

    norm_os = normalize_os(raw_os)
    norm_arch = normalize_arch(raw_arch)
    spec = LEGACY_JDKS[(distribution.strip().lower(), policy["resolved-version"], norm_os, norm_arch)]
    dest_dir.mkdir(parents=True, exist_ok=True)
    target = dest_dir / spec.filename
    if target.exists():
        try:
            verify_sha256(target, spec.sha256)
            return target
        except ValueError:
            target.unlink(missing_ok=True)
            raise

    partial = dest_dir / f".{spec.filename}.part.{os.getpid()}"
    for attempt in range(3):
        try:
            req = urllib.request.Request(spec.url, headers={"User-Agent": "battlemusic-ci-jdk-verify/1.0"})
            with urlopen(req, timeout=120) as resp, partial.open("wb") as out:
                shutil.copyfileobj(resp, out, length=1024 * 1024)
            verify_sha256(partial, spec.sha256)
            partial.replace(target)
            return target
        except (OSError, http.client.HTTPException):
            partial.unlink(missing_ok=True)
            if attempt == 2:
                raise
            time.sleep(5 * (attempt + 1))
        except Exception:
            partial.unlink(missing_ok=True)
            raise
    raise RuntimeError(f"Unreachable retry failure downloading {spec.filename}")


def write_github_outputs(output_path: Path | None, values: dict[str, str]) -> None:
    if output_path is None:
        return
    with output_path.open("a", encoding="utf-8") as handle:
        for key, value in values.items():
            if "\n" in value or "\r" in value:
                raise ValueError(f"Multiline output not allowed for {key}")
            handle.write(f"{key}={value}\n")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Resolve and verify legacy JDK downloads")
    sub = parser.add_subparsers(dest="command", required=True)

    for name in ("resolve", "download"):
        cmd = sub.add_parser(name)
        cmd.add_argument("--distribution", required=True)
        cmd.add_argument("--version", required=True)
        cmd.add_argument("--os", required=True)
        cmd.add_argument("--arch", required=True)
        cmd.add_argument("--github-output", type=Path)
        if name == "download":
            cmd.add_argument("--dest", type=Path, required=True)

    args = parser.parse_args(argv)
    if args.command == "resolve":
        result = resolve_jdk_policy(args.distribution, args.version, args.os, args.arch)
        write_github_outputs(args.github_output, result)
        print(f"Resolved JDK {args.distribution} {args.version} -> {result['mode']} ({result['resolved-version']})")
        return 0

    jdk_path = download_and_verify(args.distribution, args.version, args.os, args.arch, args.dest)
    write_github_outputs(args.github_output, {"jdk-file": str(jdk_path)})
    print(f"Verified SHA-256 for {jdk_path.name}")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        raise SystemExit(1)
