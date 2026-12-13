import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.ProtectionDomain;
import java.util.concurrent.TimeUnit;

/** Observes the installed jar without referencing named Minecraft classes. */
public final class InstalledClient implements ClassFileTransformer {
	private static final String LISTENER = System.getProperty("probe.listener");
	private static volatile boolean injected;

	private InstalledClient() {}

	// Observe the class the loader hands to the JVM after applying mixins.
	// Inspect its call to the stable mod API, independent of generated method
	// names. Reflecting over every handler could also load unrelated mod APIs.
	@Override
	public byte[] transform(ClassLoader loader, String name, Class<?> original, ProtectionDomain domain, byte[] bytes) {
		if (LISTENER.equals(name)) {
			String bytecode = new String(bytes, StandardCharsets.ISO_8859_1);
			injected = bytecode.contains("me/lemon553311/battlemusic/BattleMusicClient")
					&& bytecode.contains("onTotemActivation");
		}
		return null;
	}

	public static void premain(String directory, Instrumentation instrumentation) {
		instrumentation.addTransformer(new InstalledClient());
		Thread probe = new Thread(() -> {
			try {
				verify(Paths.get(directory), instrumentation);
				System.exit(0);
			} catch (Throwable failure) {
				failure.printStackTrace();
				System.exit(1);
			}
		}, "installed-client-check");
		probe.setDaemon(true);
		probe.start();
	}

	private static void verify(Path directory, Instrumentation instrumentation) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);
		Class<?> client = null;
		while (client == null && System.nanoTime() < deadline) {
			for (Class<?> type : instrumentation.getAllLoadedClasses()) {
				if (type.getName().equals("me.lemon553311.battlemusic.BattleMusicClient")) {
					client = type;
					break;
				}
			}
			Thread.sleep(200);
		}
		if (client == null) throw new AssertionError("Battle Music entrypoint never loaded");
		Object state = null;
		while (state == null && System.nanoTime() < deadline) {
			state = client.getMethod("stateMachine").invoke(null);
			Thread.sleep(100);
		}
		if (state == null) throw new AssertionError("Battle Music never initialized");
		Field tick = state.getClass().getDeclaredField("lastTickNanos");
		tick.setAccessible(true);
		long last = 0;
		int advances = 0;
		while (advances < 30 && System.nanoTime() < deadline) {
			long now = tick.getLong(state);
			if (now > last) advances++;
			last = now;
			Thread.sleep(100);
		}
		if (advances < 30) throw new AssertionError("Client stopped ticking after " + advances + " observations");
		// Title screens may defer loading the packet handler until the first connection.
		Class<?> listener = Class.forName(LISTENER.replace('/', '.'), false, client.getClassLoader());
		if (!injected) throw new AssertionError("Totem callback missing in " + listener);
		Path game = directory.resolve("run");
		for (String name : new String[] {"warning_cue.ogg", "low_hp.png", "one_totem.png"}) {
			Path file = game.resolve("battlemusic").resolve(name);
			if (!Files.isRegularFile(file) || Files.size(file) != 0) throw new AssertionError("Invalid placeholder " + file);
		}
		if (!Files.isRegularFile(game.resolve("config/battlemusic.json"))) throw new AssertionError("Missing config");
		String result = "Observed " + advances + " client updates and three empty warning files. Totem callback installed in "
				+ listener.getName() + ". Loaded "
				+ client.getResource("BattleMusicClient.class");
		System.out.println(result);
		Files.write(directory.resolve("passed.txt"), result.getBytes(StandardCharsets.UTF_8));
	}
}
