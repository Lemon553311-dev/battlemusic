# Battle Music verification

## What the suite proves

The old multiplayer harness already checked real entity queries, settings and
Vorbis playback. Three long scenarios shared a single completion file. There
was no per-case evidence on success, and the seek check could pass if the
reported cursor moved while the wrong samples played. A separate Fabric
GameTest repeated the Wither and disconnect checks on just one version.
JUnit exercised only the checked-in source branches. Publishing could start
while client verification was still running.

GitHub Actions builds each of the 32 targets, tests its generated Java sources,
and runs the same Minecraft scenarios with the matching client and server.
The installed-client jobs then boot each collected jar on every published
Minecraft patch, including the 1.20.1 NeoForge fork of Forge. They also
exercise the minimum NeoForge version for 26.4. These launches check startup
with required dependencies only. The gameplay scenarios run separately
on the named development targets with Cloth Config installed.

Every push, pull request and manual build runs these checks. Matrix failures
do not cancel sibling targets. A release or publish dry run requires successful
builds, client runs, matching test reports and installed-jar checks. The
active Stonecutter checkout only controls editing. See the
[dependency checks](../.github/DEPENDENCIES.md) for checksum failures, proposed
upgrades and the dependency inventory collected by these same jobs.

## Reading a result

Open **Build & Release** for the commit being tested. The **Compare test
results across all targets** job summarizes the actual XML reports and
flags missing, skipped or different tests, even when counts happen to
match. The runner also discovers the plain zero-argument JUnit methods
directly from the test sources so a suite missing everywhere fails the gate. Each target has a build and unit-test job and a Minecraft job.
The latter writes a scenario table to the job summary. Download the
matching artifacts even on success.

- **Download `settings-<target>` for in-game screenshots**. Each archive contains PNGs of the seven Cloth Config tabs, including an expanded song, a second view with Seek Mode enabled and the new entity ID row. These use the test world's settings and songs. Captures run on the private Xvfb display before the opponent joins.
- `unit-tests-<target>` includes JUnit XML and the Gradle HTML report.
- `client-tests-<target>` includes `results.xml`, `results.md`, the incremental
  `events.tsv`, Gradle output, client and server logs, and the saved config.
  Look for `failure.txt`, crash reports or `opponent.log` when applicable.
- `installed-<game>-<loader-version>` contains the launcher output, crash
  reports and a success marker with the loaded class location and tick count.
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
| Vanilla mob registry | Construct each enabled vanilla mob on the client. Check idle, retreat, approach, stopping, close idle, a close hop and default boss classification. Report the exact mob IDs and disabled feature flags. |
| Enabled and radius | Cloth widget changes saved and reloaded, silence while disabled or out of range, audible stereo Wither playback, flush on disable |
| Chat warnings | Inspect the actual client chat history after removing the fixtures. Verify the saved opt-out, one tutorial, folder destination, clickable Cloth settings, zero Frequency help, recovery from malformed JSON, issue URL and log folder after an output failure, and audible retry |
| Optional and custom bosses | A Ravager ignored then recognized after enabling mini-bosses, and a cow recognized through the configured registry ID |
| Threshold, visibility and fades | One Creeper stays below threshold, a wall blocks detection, two start Regular, both channels overlap during escalation and the final line fades closed |
| Vanilla music mute | `SoundSource.MUSIC` fades smoothly to 0 during combat (exact 1× scaling, leaving `RECORDS` and the Music slider untouched), holds `MusicManager.tick()` and keeps any active music channel open at zero gain, then fades back to 1 after combat |
| Swarm and resume | Three attackers force Heavy, the recorded PCM cursor matches the saved frame, one attacker reopens the same track at that frame |
| Resume after song end | Four attackers stay quiet, five start a playlist, and the final short song drains during fade-out. Two attackers stay quiet, three restart audible Regular playback. |
| Contact mobs | Five live slimes at close range start Regular and sustain it past the detection timers. Three magma cubes resume the saved frame after the fade. |
| Song controls and recovery | Weight zero and invalid Vorbis force fallback, the failed track links to the music folder and latest.log, file replacement restores eligibility, start offset and live volume changes reach PCM |
| Warning files | The public tab has all ten controls and a folder action targeting the music root. Empty files stay quiet in chat and in game. Bad PNG and Ogg replacements generate chat warnings. A corrupt PNG allows sound. Muting the playing cue silences the remaining samples. A corrupt Ogg allows images. A replacement PNG flashes for the configured duration with sound muted. Disabling the feature suppresses both outputs. |
| Low HP warning | A health drop causes Heavy, loads the replacement landscape PNG and plays exactly one imported cue at half volume. The flash expires and healing leaves Heavy latched. |
| One totem warning | A manual move near nonlethal damage stays quiet. A lethal hit outside combat produces a warning with no battle channel. Real lethal hits in combat consume equipped totems with one spare and start audible Heavy playback. Both triggers select the totem image when present, fall back to low HP and play one cue. |
| PvP | With Seek Mode enabled, a second client joins the same server, a Heavy file without a split plays from the selected pool, hits accumulate to threshold, another hit refreshes the timer and playback stops after timeout. Strength II hits then meet the default threshold through ordinary health and absorption independently |
| Death and respawn | The death hold keeps audio open until a new player replaces the old one and the old line flushes |
| Invalid seek | An unrelated settings change saves via the real Cloth button despite a stale split and preserves a fractional song weight. An out-of-range timestamp is rejected during playback, the invalid timestamp and empty-pool messages appear in chat and the valid file stays playable |
| Seek and disconnect | The first section loops at 440 Hz, escalation flushes once and loops at 880 Hz on the same line, disabling in a 30-second fade clears resume, then disconnect clears both channels without draining or restarting |

The Java Sound recording lines measure decoded PCM before a physical device.
The split fixture is a one-second mono Vorbis file at 24 kHz with the tone
change at frame 12,000. The suite requires two
complete loops with the expected amplitude and tone in every 50 ms window
after the initial fade allowance. The client checks animation activation,
expiry and the rendered checkerboard on its private virtual display.
The registry check uses controlled positions and head direction on real mob instances.
It checks the detection rules for each type. Natural movement, targeting AI and
network synchronization need live encounters like the slime and magma cube checks.
Perceived audio quality and physical output devices still need a playtest.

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
procfs, Xvfb, xauth, ImageMagick, software OpenGL and the libraries installed by
`.github/workflows/client-tests.yml`. It creates an isolated directory
under `build/client-tests/<target>/` for every run. The server setup
writes `eula=true` in that directory.

```sh
python3 .github/scripts/client-test.py --matrix
python3 .github/scripts/client-test.py --installations
python3 -m unittest discover -s .github/scripts
# Set TARGET to the version-loader pair from the failed job.
./gradlew ":${TARGET}:buildAndCollect" :tests:test "-PtestTarget=$TARGET" --configure-on-demand --no-daemon
python3 .github/scripts/client-test.py "$TARGET"
```

For fast game-free iteration, `./gradlew :tests:test --configure-on-demand`
uses the checked-in sources. Only the complete Actions run verifies the matrix.


## Installed client checks

The installation matrix pairs each artifact with the Minecraft releases
listed in `stonecutter.properties.toml`. Extra patch dependency pins live in
`tests/installation-pins.toml`. For local reproduction, use the same
checksum-verified HeadlessMC jar as the installed job in `release.yml`,
point `HMC_JAR` at that file, set `GAME_JAVA_HOME` to the game's JDK,
and keep JDK 25 on PATH. Pass one row of the installation matrix and the
collected jar from its build target.

The installed check fails on unexpected runtime errors even when the game
reaches the startup marker. It retains the first launch log if it retries
a pre-start download failure or Forge 42.0.9's NightConfig initialization
race. The second launch must pass the same checks as a clean launch.

The isolated Forge 1.16.4 game uses Temurin 8u312. Its launcher calls a Java
constructor removed in 8u322. Keep the launcher itself on JDK 25. Fabric
checks use the full distribution from Modrinth and verify the SHA-512 hash
and nested modules. Older Maven jars contain only metadata.

```sh
python3 .github/scripts/installed-test.py "$GAME" "$LOADER_VERSION" "$API_VERSION" "$JAR"
```
