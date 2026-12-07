# Battle Music tests

## Game-free JUnit suite

The plain Java test module compiles production sources against small Minecraft
stand-ins. The combat scenarios run the real state machine, detectors,
playlist lookup, and fade math with a controllable tick clock. The audio tests
run the production playback worker with native STB Vorbis and record PCM at
the Java Sound line. This suite needs no Minecraft download or audio device.

The `unit-tests` CI job runs this suite. To run it on a development machine
with Gradle's JDK and dependencies available, use:

```sh
./gradlew :tests:test --configure-on-demand --no-daemon
```

The HTML report lives in `tests/build/reports/tests/test/index.html`.

### Layout

- `copyProdSlice` copies selected production sources into `build/generated-prod-slice`.
  The checked-in Stonecutter branches match the 1.21.8 stubs.
- `src/stubs/java` supplies the Minecraft and loader stand-ins. Tests set
  entity membership and raycast results directly. The real client test
  exercises Minecraft's entity queries.
- `src/test/java` mirrors production packages. Each suite resets the static
  state it uses, including the playlist blacklist and stub config.
- `src/fixtures` holds the recording line and generated one-second, 24 kHz
  Vorbis sine tones. Both suites use these fixtures.

## Minecraft client suite

Pushes and pull requests run one client job for every target in
`settings.gradle.kts`. Each job launches the corresponding Fabric, Forge,
or NeoForge client and joins a matching vanilla server over loopback.

- Switch Enabled, Require line of sight, and Seek Mode through the Cloth
  Config widgets. Save, check the live configuration, and reload from disk.
- Check that one ignited Creeper is below the two-mob threshold, that a wall
  blocks detection while line of sight is required, and that moving a Wither
  in range triggers Heavy.
- Decode real Vorbis audio and verify Regular and Heavy output, overlapping
  crossfade, fade after combat, and both looping sections of a Seek Mode song. Disable during a long fade
  and start a fresh encounter in the Regular section.
- Disconnect mid-playback and check that both channels clear and the line
  flushes and closes.

On Linux with a JDK 25, Python 3, Xvfb, xauth, and software OpenGL installed,
run a single target with:

```sh
python3 .github/scripts/client-test.py 1.21.8-fabric
```

Each run gets its own config, music, and world under
`build/client-tests/<target>/`. GitHub Actions attaches the client and
server logs on failure. The harness records PCM at the Java Sound line.
Physical audio output and visual HUD quality remain outside these assertions.

### Fabric 1.21.8 PvP GameTest

The Fabric 1.21.8 client job also runs an integrated server. A server-side
Fabric fake player supplies the attacker for a six-HP hit beyond melee range.
The victim is a real Minecraft client. The test waits for the remote player
and absorption hearts to sync, then checks that losing six absorption HP
starts Heavy playback at full health and that the PvP timeout closes the line.
This covers server-to-client damage attribution with a simulated attacker.
Legacy melee heuristics and timeout refreshes are exercised in JUnit.

```sh
xvfb-run -a bash ./gradlew :1.21.8-fabric:runClientGameTest --configure-on-demand --no-daemon
```

The GameTest log is in `versions/1.21.8-fabric/build/run/clientGameTest/logs/`.
