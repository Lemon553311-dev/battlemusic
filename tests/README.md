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

## Fabric client smoke test

Pushes and pull requests run the separate test mod in `src/gametest` on Fabric 1.21.8.
It joins a flat world, moves a Wither into detection range, checks that
the Heavy track produces PCM with both music pools populated, and verifies
that disconnect stops and flushes playback.
The GameTest runner closes the client automatically. The same task runs
locally with a display or under Xvfb on Linux.

```sh
./gradlew :1.21.8-fabric:runClientGameTest --configure-on-demand --no-daemon
```

The test uses `versions/1.21.8-fabric/build/run/clientGameTest/` for its
config, world, playlist, and logs. GitHub Actions uploads those logs when
the job fails. The release matrix checks compilation across the supported
targets. The smoke test covers the Fabric client lifecycle on 1.21.8, while
HUD rendering, other loaders, and physical audio output need a matching
runtime check.
