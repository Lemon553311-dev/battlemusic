package me.lemon553311.battlemusic.clienttest;

import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** A second development client, using the same loader and game as the subject. */
final class Opponent implements AutoCloseable {
	private final Process process;
	private final Path workspace;

	Opponent(Path workspace) throws Exception {
		this.workspace = workspace;
		// The Linux runner already resolved the loader's launch class, native
		// libraries, JVM arguments and classpath. Reuse them without invoking
		// a second Gradle build or sharing the primary client's game directory.
		String command = new String(Files.readAllBytes(Paths.get("/proc/self/cmdline")), StandardCharsets.UTF_8);
		List<String> args = new ArrayList<>(Arrays.asList(command.split("\0")));
		args.add(1, "-DbattleMusic.opponent=true");
		args.add("--username=BMOpponent");
		Path directory = Files.createDirectory(workspace.resolve("opponent"));
		process = new ProcessBuilder(args).directory(directory.toFile()).redirectErrorStream(true)
				.redirectOutput(workspace.resolve("opponent.log").toFile()).start();
		Runtime.getRuntime().addShutdownHook(new Thread(this::close, "stop-test-opponent"));
	}

	boolean ready() {
		RunningClient.require(process.isAlive(), "Second client exited. See opponent.log");
		return Files.exists(workspace.resolve("joined"));
	}

	void hit(int index) throws Exception {
		Files.createFile(workspace.resolve("attack-" + index));
	}

	static void join(Path workspace, int port, Instrumentation instrumentation) {
		Thread worker = new Thread(() -> {
			try {
				RunningClient client = RunningClient.awaitStartup(instrumentation);
				client.connect(port);
				client.awaitWorld();
				Files.createFile(workspace.resolve("joined"));
				for (int i = 1; i <= 3; i++) {
					Path signal = workspace.resolve("attack-" + i);
					client.await("the next attack", 90, () -> Files.exists(signal));
					client.prepareHit();
					client.onClient(() -> {
						client.attack();
						return null;
					});
				}
			} catch (Throwable failure) {
				failure.printStackTrace();
				System.exit(1);
			}
		}, "battle-music-opponent");
		worker.setDaemon(true);
		worker.start();
	}

	@Override
	public void close() {
		if (process.isAlive()) process.destroyForcibly();
	}
}
