package me.lemon553311.battlemusic.clienttest;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.TimeUnit;

/** Drives the real server session through vanilla console commands. */
final class VanillaServer implements AutoCloseable {
	private final Process process;
	private final BufferedWriter console;
	private final Path log;
	private long logPosition;
	private int sequence;

	VanillaServer(Path directory) throws IOException {
		String java = Paths.get(System.getProperty("java.home"), "bin", "java").toString();
		log = directory.resolve("console.log");
		process = new ProcessBuilder(java, "-Xms256m", "-Xmx1G", "-jar", "server.jar", "nogui")
				.directory(directory.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
		console = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
	}

	void awaitReady(boolean modern) throws Exception {
		awaitLog("For help, type", 180);
		if (modern) {
			command("gamerule minecraft:spawn_mobs false", "gamerule minecraft:natural_health_regeneration false",
					"gamerule minecraft:advance_time false", "gamerule minecraft:pvp true");
		} else {
			command("gamerule doMobSpawning false", "gamerule naturalRegeneration false",
					"gamerule doDaylightCycle false");
		}
		command("difficulty normal", "forceload add -23 -23 23 23");
	}

	void command(String... commands) throws Exception {
		for (String command : commands) {
			System.out.println("[client-test] > " + command);
			write(command);
		}
		String marker = "client-test-command-" + ++sequence + "-completed";
		write("say " + marker);
		awaitLog(marker, 25);
	}

	private void write(String command) throws IOException {
		console.write(command);
		console.newLine();
		console.flush();
	}

	private void awaitLog(String expected, int seconds) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
		try (RandomAccessFile output = new RandomAccessFile(log.toFile(), "r")) {
			output.seek(logPosition);
			while (System.nanoTime() < deadline && process.isAlive()) {
				long start = output.getFilePointer();
				String line = output.readLine();
				if (line != null) {
					logPosition = output.getFilePointer();
					if (line.contains(expected)) return;
				} else {
					output.seek(start);
					Thread.sleep(50);
				}
			}
		}
		throw new AssertionError("Minecraft server did not log '" + expected + "'. See " + log);
	}

	@Override
	public void close() {
		try {
			if (!process.isAlive()) return;
			write("stop");
			if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroyForcibly();
		} catch (IOException e) {
			process.destroyForcibly();
		} catch (InterruptedException e) {
			process.destroyForcibly();
			Thread.currentThread().interrupt();
		}
	}
}
