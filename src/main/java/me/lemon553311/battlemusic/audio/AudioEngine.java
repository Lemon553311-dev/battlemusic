package me.lemon553311.battlemusic.audio;

import me.lemon553311.battlemusic.BattleMusicClient;

//java Sound ships with the JRE, nothing to allocate up front
//lines are opened lazily per track on the playback threads

public class AudioEngine {
	private volatile boolean ready = false;
	private volatile boolean initFailed;
	public synchronized void init() {
		try {
			initFailed = false;
			ready = true;
			BattleMusicClient.LOGGER.info("Battle music audio engine ready (Java Sound, independent of Minecraft audio)");
		} catch (Throwable t) {
			ready = false;
			initFailed = true;
			BattleMusicClient.LOGGER.error("Audio engine init failed; battle music disabled", t);
		}
	}

	public synchronized void shutdown() {
		ready = false;
		BattleMusicClient.debug("Audio engine shutdown");
	}

	public boolean initFailed() {
		return initFailed;
	}

	public boolean isReady() {
		return ready;
	}
}