package me.lemon553311.battlemusic.clienttest;

import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public final class ClientTestAgent {
	private ClientTestAgent() {}

	public static void premain(String directory, Instrumentation instrumentation) throws Exception {
		Path workspace = Paths.get(directory);
		VanillaServer server = new VanillaServer(workspace.resolve("server"));
		Runtime.getRuntime().addShutdownHook(new Thread(server::close, "client-test-server-shutdown"));
		server.awaitReady();

		Thread scenarios = new Thread(() -> {
			try {
				RunningClient client = RunningClient.awaitConnection(instrumentation);
				new ClientScenarios(client, server).run();
				Files.createFile(workspace.resolve("passed"));
				System.out.println("[client-test] All scenarios passed");
				System.exit(0);
			} catch (Throwable failure) {
				System.err.println("[client-test] Scenario failed");
				failure.printStackTrace();
				System.exit(1);
			}
		}, "battle-music-client-tests");
		scenarios.setDaemon(true);
		scenarios.start();
	}
}
