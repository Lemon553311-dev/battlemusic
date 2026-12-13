# Dependency checks

Dependabot checks GitHub Actions, Gradle and the dev container weekly. Review each
update before merging. Minecraft, loader and mod API versions form a compatibility
set. Maintain those pins in `stonecutter.properties.toml` and
`tests/installation-pins.toml`. Leave automatic Gradle dependency submission
off when using the submission job below.

## What runs

- Each build and Minecraft client records Gradle's resolved modules and edges.
  This includes transitive libraries and plugin classpaths. The inventory job
  requires both reports for every declared target and checks the loader and
  mod coordinates against the Stonecutter pins. A development mod can raise
  the resolved Fabric Loader version above the one used by installation tests.
  The job reports any such difference. Inspect the
  `dependency-inventory` artifact for the snapshot.
- On pushes to `main`, an isolated job submits that snapshot to the
  [dependency graph](https://github.com/Lemon553311-dev/battlemusic/network/dependencies).
  It has no checkout and runs no Gradle code. Keep Dependabot alerts and malware
  alerts enabled in repository settings. Coverage depends on the package
  coordinates and advisories GitHub knows about.
- PRs, including Dependabot PRs, run the full [test suite](../tests/README.md).
  Dependency review checks GitHub's dependency diff and separately queries
  reviewed and malware advisories for new Maven versions in the checksum diff.
  Neither step needs write access. A dependency alert requires investigation
  even if gameplay tests pass.
- The Linux CI runners verify the Gradle wrapper JAR and use Gradle's strict
  verification for downloaded artifacts and metadata. The XML lives under
  `.github/gradle/` because other operating systems use different native
  libraries. To reproduce locally on Linux with the required JDKs installed,
  copy it to `gradle/verification-metadata.xml` in a clean checkout and run
  Gradle with `CI=true` in the environment and `-PciToolchains=true`. This uses the installed JDKs like CI and
  skips the local-only Foojay plugin and optional IDE source downloads.
  Loom's locally generated mappings, game and remapped outputs have specific
  exceptions. Their original Maven dependencies remain subject to verification.
  This check does not cover downloads outside Gradle's dependency resolver,
  files added by players or previously unknown malware.

## Updating the pins

1. Inspect the proposed versions, source repositories and upstream release notes.
   Review the full commit behind each Action SHA. For wrapper upgrades, check the
   JAR and distribution against [Gradle's published checksums](https://gradle.org/release-checksums/).
   Update `.github/gradle/wrapper.sha256` and `distributionSha256Sum` as needed.
2. For new Gradle dependencies, run **Build & Release** manually on the reviewed
   branch with **collect_checksums** enabled. This runs the matrix with clean
   dependency caches, without the old checksum allowlist. It can execute new
   dependencies. Use it only on a trusted revision. It cannot publish, submit
   to the dependency graph or update the allowlist automatically.
3. Compare the candidate `verification-metadata.xml` in `dependency-inventory`
   against the committed file. Verify additions against independent publisher
   checksums or signatures where available. Investigate changed bytes for an
   existing version. A generated checksum alone establishes no provenance.
4. Commit the reviewed changes to `.github/gradle/verification-metadata.xml`.
   Confirm the ordinary strict run, dependency review and full test matrix pass.
