package me.lemon553311.battlemusic;

import me.lemon553311.battlemusic.config.BattleMusicConfig;

/**
 * Test stand-in for the loader-neutral core. The real BattleMusicClient pulls
 * in Minecraft/loader classes; the tested slice only needs config access,
 * debug logging and a logger, which this provides. Tests run against the
 * REAL BattleMusicConfig class.
 */
public final class BattleMusicClient {
	public static final String MOD_ID = "battlemusic";

	public static final StubLogger LOGGER = new StubLogger();
	public static int heavyFromLowHpCalls;

	private static BattleMusicConfig config = new BattleMusicConfig();

	private BattleMusicClient() {}

	public static BattleMusicConfig config() {
		return config;
	}

	public static void setConfig(BattleMusicConfig c) {
		config = (c != null) ? c : new BattleMusicConfig();
	}

	public static void debug(String format, Object... args) {
		// no-op: production debug logging is off in tests
	}

	public static void onHeavyFromLowHp() {
		heavyFromLowHpCalls++;
	}

	public static void onCueFailure(java.nio.file.Path path) {}

	/** Minimal logger matching the call shapes production code uses. */
	public static final class StubLogger {
		@FunctionalInterface
		public interface Listener {
			void onLog(String level, String message, Object... args);
		}

		private volatile Listener listener;

		public void setListener(Listener listener) {
			this.listener = listener;
		}

		public void info(String message, Object... args) {
			Listener l = listener;
			if (l != null) l.onLog("INFO", message, args);
		}

		public void warn(String message, Object... args) {
			Listener l = listener;
			if (l != null) l.onLog("WARN", message, args);
		}

		public void error(String message, Object... args) {
			Listener l = listener;
			if (l != null) l.onLog("ERROR", message, args);
		}
	}
}
