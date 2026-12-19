"""Generate reviewable Gradle verification metadata from isolated Linux CI runs."""
from collections import defaultdict
import hashlib
import json
import os
from pathlib import Path
import re
from xml.etree import ElementTree as ET


# Published inputs (including Forge's original fmlloader and NeoForge's
# original loader) must still have digests. Only Loom's local outputs use
# these synthetic coordinates.
LOOM_OUTPUTS = (
    (r"loom", r"mappings"),
    (r"net\.minecraft", r"minecraft-merged-[0-9a-f]{10}"),
    (r"net\.minecraft", r"(neo)?forge-[0-9.]+(-[0-9.]+)?-minecraft-merged"),
    (r"remapped\..+", r".+-[0-9a-f]{8}"),
    (r"net\.minecraftforge\.[0-9a-f]{64}", r"fmlloader"),
    (r"net\.neoforged\.fancymodloader\.[0-9a-f]{64}", r"loader"),
)


def generated(module):
    return any(re.fullmatch(group, module[0]) and re.fullmatch(name, module[1])
               for group, name in LOOM_OUTPUTS)


def collect(cache):
    # Loom's --write-verification-metadata additionally resolves legacy native
    # classifiers for other operating systems, some of which no longer exist.
    rows = []
    for artifact in sorted(cache.glob("*/*/*/*/*")):
        if not artifact.is_file():
            continue
        group, module, version, _, name = artifact.relative_to(cache).parts
        with artifact.open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        rows.append([group, module, version, name, digest])
    if not rows:
        raise ValueError(f"No artifacts found in {cache}")
    return rows


def write_metadata(reports, output):
    components = defaultdict(dict)
    for report in reports:
        rows = json.loads(report.read_text())
        if not rows:
            raise ValueError(f"Empty checksum report {report}")
        for group, module, version, filename, digest in rows:
            if not re.fullmatch("[0-9a-f]{64}", digest):
                raise ValueError(f"Invalid digest for {filename}")
            if generated((group, module, version)):
                raise ValueError(f"Downloaded module matches a local output rule: {group}:{module}")
            artifacts = components[group, module, version]
            if artifacts.setdefault(filename, digest) != digest:
                raise ValueError(f"Conflicting checksums for {group}:{module}:{version} {filename}")

    root = ET.Element("verification-metadata", xmlns="https://schema.gradle.org/dependency-verification")
    config = ET.SubElement(root, "configuration")
    ET.SubElement(config, "verify-metadata").text = "true"
    ET.SubElement(config, "verify-signatures").text = "false"
    # Loom builds these in local Maven repositories from the downloaded
    # inputs. They contain machine-specific output, not published modules.
    trusted = ET.SubElement(config, "trusted-artifacts")
    for group, name in LOOM_OUTPUTS:
        ET.SubElement(trusted, "trust", group=group, name=name, regex="true")
    entries = ET.SubElement(root, "components")
    for (group, module, version), artifacts in sorted(components.items()):
        component = ET.SubElement(entries, "component", group=group, name=module, version=version)
        for filename, digest in sorted(artifacts.items()):
            artifact = ET.SubElement(component, "artifact", name=filename)
            ET.SubElement(artifact, "sha256", value=digest)
    ET.indent(root, space="  ")
    output.write_bytes(ET.tostring(root, encoding="utf-8", xml_declaration=True) + b"\n")
    print(f"{len(components)} components, {len(entries.findall('.//artifact'))} checksums in {output}")


if __name__ == "__main__":
    home = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    digests = collect(home / "caches/modules-2/files-2.1")
    Path("build/checksums.json").write_text(json.dumps(digests))
    print(f"Collected {len(digests)} artifact digests for review")
