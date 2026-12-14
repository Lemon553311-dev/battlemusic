package me.lemon553311.battlemusic.clienttest;

import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.TimeUnit;

/** Append each result immediately so a later crash leaves usable evidence. */
final class ScenarioReport {
	private final Path workspace;
	private final RunningClient client;
	private final ClientAudio audio;
	private final StringBuilder evidence = new StringBuilder();

	ScenarioReport(Path workspace, RunningClient client, ClientAudio audio) {
		this.workspace = workspace;
		this.client = client;
		this.audio = audio;
	}

	void observe(String value) {
		System.out.println("[client-test] " + value);
		evidence.append(value).append(" | ");
	}

	void check(String name, Scenario scenario) throws Exception {
		String startLine = "[client-test] START " + name;
		System.out.println(startLine);
		client.logInfo(startLine);
		evidence.setLength(0);
		long start = System.nanoTime();
		boolean passed = false;
		try {
			scenario.run();
			RunningClient.require(evidence.length() > 0, "No observations for " + name);
			passed = true;
		} finally {
			long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
			try {
				evidence.append(client.onClient(client::snapshot));
			} catch (Exception unavailable) {
				evidence.append("Snapshot unavailable: ").append(unavailable);
			}
			evidence.append(" lines=").append(audio.count()).append(" open=").append(audio.openLines().size());
			String row = name + "\t" + (passed ? "PASS" : "FAIL") + "\t" + elapsed + "\t"
					+ evidence.toString().replaceAll("[\\t\\r\\n]", " ") + "\n";
			Files.write(workspace.resolve("events.tsv"), row.getBytes(StandardCharsets.UTF_8),
					StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			String resultLine = "[client-test] " + row.trim();
			System.out.println(resultLine);
			client.logInfo(resultLine);
		}
	}

	static void failure(Path workspace, Throwable failure) {
		failure.printStackTrace();
		try (PrintWriter output = new PrintWriter(workspace.resolve("failure.txt").toFile(), "UTF-8")) {
			failure.printStackTrace(output);
		} catch (Exception error) {
			error.printStackTrace();
		}
	}

	interface Scenario {
		void run() throws Exception;
	}
}
