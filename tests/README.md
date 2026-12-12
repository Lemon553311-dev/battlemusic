# Battle Music verification

## What the suite proves

The old multiplayer harness already checked real entity queries, settings and
Vorbis playback. Three long scenarios shared a single completion file. There
was no per-case evidence on success, and the seek check could pass if the
reported cursor moved while the wrong samples played. A separate Fabric
GameTest repeated the Wither and disconnect checks on just one version.
JUnit exercised only the checked-in source branches. Publishing could start
while client verification was still running.

GitHub Actions now uses one matrix for builds, unit tests, client runs and
publication. The target list comes from `settings.gradle.kts` and must match
the pins in `stonecutter.properties.toml`. A target means one named
Minecraft and loader pair. Compatibility ranges in publication metadata
can list additional patches for a shared jar. Those additional patches do
not get separate launches unless they have their own target.

Every push, pull request and manual build runs the same checks. Matrix
failures do not cancel sibling targets. A release or publish dry run needs
all builds and both test suites to pass. The active Stonecutter checkout
only controls editing.

## Reading a result

Open **Build & Release** for the commit being tested. The **Compare test
results across all targets** job summarizes the actual XML reports and
flags missing, skipped or different tests, even when counts happen to
match. Each target has a build and unit-test job and a Minecraft job.
The latter writes a scenario table to the job summary. Download the
matching artifacts even on success.

- `unit-tests-<target>` includes JUnit XML and the Gradle HTML report.
- `client-tests-<target>` includes `results.xml`, `results.md`, the incremental
  `events.tsv`, Gradle output, client and server logs, and the saved config.
  Look for `failure.txt`, crash reports or `opponent.log` when applicable.
- Start at the first incomplete case. Compare its last phase, aggro count,
  HP, PvP damage, grace timer, tracks, PCM measurements and gains with
  the preceding server commands. If the JVM dies early, the runner log
  and completed events can still identify where it stopped.

The runner requires an ordered result with observations for every case and a
successful process exit. Missing, extra, malformed and failed results fail
the job. A failure stops that client session because subsequent encounters
depend on the previous cleanup. Unfinished cases are marked explicitly.

## Shared in-game scenarios

The test agent launches a matching offline vanilla server bound to loopback.
It connects the real modded client and runs checks on its game thread.
The agent, recording lines, generated world and fixtures stay outside the mod jar.

| Scenario | Evidence required |
| --- | --- |
| Startup | A connected player on the platform and both fixture folders scanned |
| Enabled and radius | Cloth widget changes saved and reloaded, silence while disabled or out of range, audible stereo Wither playback, flush on disable |
| Optional and custom bosses | A Ravager ignored then recognized after enabling mini-bosses, and a cow recognized through the configured registry ID |
| Threshold, visibility and fades | One Creeper stays below threshold, a wall blocks detection, two start Regular, both channels overlap during escalation and the final line fades closed |
| Swarm and resume | Three attackers force Heavy, the recorded PCM cursor matches the saved frame, one attacker reopens the same track at that frame |
| Song controls and recovery | Weight zero and invalid Vorbis force fallback, file replacement restores eligibility, start offset and live volume changes reach PCM |
| Warning files | The public tab has all ten controls and a folder action targeting the music root. Empty files stay quiet. A corrupt PNG allows sound and a corrupt Ogg allows images. A replacement PNG flashes for the configured duration with sound muted. Disabling the feature suppresses both outputs. |
| Low HP warning | A health drop causes Heavy, loads the replacement landscape PNG and plays exactly one imported cue at half volume. The flash expires and healing leaves Heavy latched. |
| One totem warning | An inventory move stays quiet. A damage-associated two-to-one drop selects the portrait PNG and plays the shared sound. Unrelated damage stays out of PvP. |
| PvP | A second client joins the same server, hits accumulate to threshold, another hit refreshes the timer and playback stops after timeout |
| Death and respawn | The death hold keeps audio open until a new player replaces the old one and the old line flushes |
| Invalid seek | An out-of-range timestamp is rejected, the empty-pool notice is raised and the valid file stays playable |
| Seek and disconnect | The first section loops at 440 Hz, escalation flushes once and loops at 880 Hz on the same line, disconnect clears both channels without draining or restarting |

The Java Sound recording lines measure decoded PCM before a physical device.
The split fixture is a one-second mono Vorbis file at 24 kHz with the tone
change at frame 12,000. The client checks animation activation and expiry.
It does not compare HUD pixels, assess perceived sound quality or exercise
every possible combination of settings.

## Unit tests

`tests/build.gradle.kts` copies the selected target's actual Stonecutter
source set into `build/generated-prod-slice`. The plain Java test module
compiles those files against `src/stubs/java`. It exercises deterministic
edge cases including projectile attribution, neutral mobs, head pitch and yaw,
Enderman and Warden signals, boss ID changes, aggro stickiness,
PvP pools, pause, fade math, resume expiry, playlist selection, config repair
and alert timing. Older versions without synchronized damage sources have
explicit expectations for their nearby-attack heuristic. No cases are skipped.

## Reproducing a job

Use JDK 25 and Python 3.11 or newer. The client harness needs Linux with
procfs, Xvfb, xauth, software OpenGL and the libraries installed by
`.github/workflows/client-tests.yml`. It creates an isolated directory
under `build/client-tests/<target>/` for every run. The server setup
writes `eula=true` in that directory.

```sh
python3 .github/scripts/client-test.py --matrix
python3 -m unittest discover -s .github/scripts
# Set TARGET to the version-loader pair from the failed job.
./gradlew ":${TARGET}:buildAndCollect" :tests:test "-PtestTarget=$TARGET" --configure-on-demand --no-daemon
python3 .github/scripts/client-test.py "$TARGET"
```

For fast game-free iteration, `./gradlew :tests:test --configure-on-demand`
uses the checked-in sources. Only the complete Actions run verifies the matrix.
