package me.lemon553311.battlemusic.clienttest;

import me.lemon553311.battlemusic.testing.RecordingAudioLine;

import java.nio.file.Path;
import java.util.List;

import static me.lemon553311.battlemusic.clienttest.RunningClient.call;
import static me.lemon553311.battlemusic.clienttest.RunningClient.read;
import static me.lemon553311.battlemusic.clienttest.RunningClient.require;

final class ClientScenarios {
	private static final int SEEK_FRAME = 12_000; // 0.5 seconds in the 24 kHz Regular fixture
	private final RunningClient client;
	private final VanillaServer server;
	private final ClientAudio audio = new ClientAudio();

	ClientScenarios(RunningClient client, VanillaServer server) {
		this.client = client;
		this.server = server;
	}

	void run() throws Exception {
		client.onClient(() -> {
			audio.record(client.channels());
			return null;
		});
		server.command("fill -23 99 -23 23 99 23 minecraft:stone", "gamemode creative @a",
				"tp @a 0.5 100 0.5");
		client.await("the player to reach the test platform", 20, () -> coordinate(client.player(), "getY") >= 99);
		testEnabledAndBossRadius();
		testMobThresholdAndCrossfade();
		testSeekModeAndDisconnect();
	}

	private void testEnabledAndBossRadius() throws Exception {
		scenario("Settings enable and disable live playback. A Wither must be in range.");
		summonBoss(4);
		awaitBossAt(4);
		quietForTicks(0, 20, "a nearby Wither played music while disabled");

		moveBoss(16);
		awaitBossAt(16);
		toggle("Enabled", "enabled", false, true);
		quietForTicks(0, 20, "a Wither outside the configured radius started playback");

		moveBoss(4);
		awaitBossAt(4);
		RecordingAudioLine heavy = awaitTrack("heavy.ogg", 0);
		require(heavy.getFormat().getChannels() == 2, "The Heavy fixture must play stereo PCM");
		toggle("Enabled", "enabled", true, false);
		awaitClosed(heavy);
		require(heavy.wasFlushed(), "Disabling Battle Music must flush the current line");
		quietForTicks(1, 20, "music restarted while disabled");

		server.command("kill @e[type=minecraft:wither]");
		client.await("the Wither to disappear", 15, () -> client.livingEntities("WitherBoss").isEmpty());
		toggle("Enabled", "enabled", false, true);
	}

	private void testMobThresholdAndCrossfade() throws Exception {
		scenario("Mob count and line of sight gate Regular. A Wither crossfades to Heavy.");
		int regularIndex = audio.count();
		summonCreeper(3);
		awaitCreepers(1);
		quietForTicks(regularIndex, 20, "one hostile met the two-mob threshold");

		server.command("fill -3 100 2 3 103 2 minecraft:stone");
		toggle("Require line of sight", "requireLineOfSight", false, true);
		summonCreeper(5);
		awaitCreepers(2);
		quietForTicks(regularIndex, 20, "mobs behind a wall ignored the line-of-sight setting");
		toggle("Require line of sight", "requireLineOfSight", true, false);
		RecordingAudioLine regular = awaitTrack("regular.ogg", regularIndex);
		server.command("fill -3 100 2 3 103 2 minecraft:air");
		require(regular.getFormat().getChannels() == 1, "The Regular fixture must play mono PCM");
		client.await("the Regular track to fade in", 10,
				() -> gain(channelPlaying("regular.ogg")) > 0.95f);

		int heavyIndex = audio.count();
		summonBoss(4);
		awaitBossAt(4);
		RecordingAudioLine heavy = awaitTrack("heavy.ogg", heavyIndex);
		require(regular.isOpen(), "Regular should overlap Heavy during the configured crossfade");
		awaitClosed(regular);
		require(heavy.isOpen(), "Heavy playback must survive the end of the crossfade");

		server.command("kill @e[type=minecraft:wither]", "kill @e[type=minecraft:creeper]");
		client.await("the fight to end", 15, () -> client.livingEntities("WitherBoss").isEmpty()
				&& client.livingEntities("Creeper").isEmpty());
		client.await("the ending track to fade before its audio line closes", 10, () -> {
			Object channel = channelPlaying("heavy.ogg");
			return channel != null && ((Number) call(channel, "getTargetGain")).floatValue() == 0f
					&& gain(channel) > 0f && heavy.isOpen();
		});
		awaitClosed(heavy);
		quietForTicks(heavyIndex + 1, 20, "music reopened a line after combat ended");
	}

	private void testSeekModeAndDisconnect() throws Exception {
		scenario("Seek Mode loops the Regular section, jumps within the same line, and stops on disconnect.");
		toggle("Seek Mode", "seekMode", false, true);
		int firstLine = audio.count();
		summonCreeper(3);
		summonCreeper(5);
		awaitCreepers(2);
		RecordingAudioLine track = awaitTrack("regular.ogg", firstLine);
		client.await("the Regular section to play past one section of PCM", 10, () -> {
			Object channel = channelPlaying("regular.ogg");
			long frame = frame(channel);
			return track.bytesWritten() > SEEK_FRAME * 2 && frame >= 0 && frame < SEEK_FRAME;
		});

		summonBoss(4);
		awaitBossAt(4);
		client.await("the decoder to jump into the Heavy section and flush queued Regular samples", 15,
				() -> track.wasFlushed() && frame(channelPlaying("regular.ogg")) > SEEK_FRAME);
		require(track.isOpen() && audio.count() == firstLine + 1,
				"Seek Mode opened a replacement audio line on escalation");

		int afterJump = track.bytesWritten();
		client.await("the Heavy section to loop on the same line", 10, () -> {
			long position = frame(channelPlaying("regular.ogg"));
			return track.bytesWritten() - afterJump > SEEK_FRAME * 2
					&& position >= SEEK_FRAME && position < 2 * SEEK_FRAME;
		});

		// Make the ordinary end-of-combat fade much longer than the disable fade.
		client.onClient(() -> {
			RunningClient.field(client.config(), "fadeOutDurationSeconds").setDouble(client.config(), 30.0);
			return null;
		});
		server.command("kill @e[type=minecraft:wither]", "kill @e[type=minecraft:creeper]");
		client.await("the Heavy section to begin its combat fade", 15, () -> {
			Object channel = channelPlaying("regular.ogg");
			return channel != null && ((Number) call(channel, "getTargetGain")).floatValue() == 0f;
		});
		toggle("Enabled", "enabled", true, false);
		awaitClosed(track);
		toggle("Enabled", "enabled", false, true);
		int restartedIndex = audio.count();
		summonCreeper(3);
		summonCreeper(5);
		awaitCreepers(2);
		RecordingAudioLine restarted = awaitTrack("regular.ogg", restartedIndex);
		client.await("a fresh fight to play the Regular section again", 10, () -> {
			long position = frame(channelPlaying("regular.ogg"));
			return restarted.bytesWritten() > SEEK_FRAME * 2 && position >= 0 && position < SEEK_FRAME;
		});

		Object[] channels = client.onClient(client::channels);
		int beforeDisconnect = restarted.flushCount();
		server.command("kick @a Battle Music client test complete");
		awaitClosed(restarted);
		require(restarted.flushCount() > beforeDisconnect && !restarted.wasDrained(),
				"Disconnect must discard queued audio");
		client.await("the old player to be cleared after disconnect", 20, () -> client.player() == null);
		require(audio.openLines().isEmpty(), "A playback line survived disconnect");
		require(audio.count() == restartedIndex + 1, "Playback restarted during disconnect");
		for (Object channel : channels) {
			require(call(channel, "getLoaded") == null && gain(channel) == 0f,
					"Disconnect must clear both playback channels");
		}
	}

	private void toggle(String label, String setting, boolean before, boolean after) throws Exception {
		client.onClient(() -> {
			client.saveToggle(label, before, after);
			require(Boolean.valueOf(after).equals(read(client.config(), setting)), label + " did not apply live");
			require(client.savedSetting(setting) == after, label + " did not persist when reloaded from disk");
			return null;
		});
	}

	private void quietForTicks(int lines, int ticks, String problem) throws Exception {
		long initial = client.onClient(client::ticks);
		client.await("a quiet interval of " + ticks + " client world ticks", 15, () -> {
			require(audio.count() == lines && audio.openLines().isEmpty(), problem);
			return client.ticks() - initial >= ticks;
		});
	}

	private RecordingAudioLine awaitTrack(String name, int index) throws Exception {
		client.await(name + " to produce audible PCM", 20, () ->
				audio.count() > index && audio.line(index).hasSignal());
		RecordingAudioLine line = audio.line(index);
		require(client.onClient(() -> channelPlaying(name) != null), name + " was not the selected track");
		require(line.isOpen(), name + " stopped before the test could observe playback");
		return line;
	}

	private void awaitClosed(RecordingAudioLine line) throws Exception {
		require(line.awaitClosed(), "Playback failed to close its audio line");
	}

	private Object channelPlaying(String name) throws Exception {
		for (Object channel : client.channels()) {
			Path loaded = (Path) call(channel, "getLoaded");
			if (loaded != null && loaded.getFileName().toString().equals(name)) return channel;
		}
		return null;
	}

	private void summonBoss(int x) throws Exception {
		server.command("summon minecraft:wither " + x + " 100 0.5 {NoAI:1b,NoGravity:1b}");
	}

	private void moveBoss(int x) throws Exception {
		server.command("tp @e[type=minecraft:wither,limit=1] " + x + " 100 0.5");
	}

	private void awaitBossAt(int x) throws Exception {
		client.await("the client to see the Wither at x=" + x, 20, () -> {
			List<Object> bosses = client.livingEntities("WitherBoss");
			return bosses.size() == 1 && Math.abs(coordinate(bosses.get(0), "getX") - x) < 1;
		});
	}

	private void summonCreeper(int z) throws Exception {
		server.command("summon minecraft:creeper 0.5 100 " + z
				+ " {NoAI:1b,NoGravity:1b,Fuse:32767s,fuse:32767s,ignited:1b}");
	}

	private void awaitCreepers(int count) throws Exception {
		client.await(count + " ignited Creeper(s) on the client", 20, () -> {
			List<Object> creepers = client.livingEntities("Creeper");
			if (creepers.size() != count) return false;
			for (Object creeper : creepers) if (!(Boolean) call(creeper, "isIgnited")) return false;
			return true;
		});
	}

	private static double coordinate(Object entity, String getter) throws Exception {
		return ((Number) call(entity, getter)).doubleValue();
	}

	private static float gain(Object channel) throws Exception {
		return channel == null ? 0f : ((Number) call(channel, "getCurrentGain")).floatValue();
	}

	private static long frame(Object channel) throws Exception {
		return channel == null ? -1 : ((Number) call(channel, "getPlaybackFrame")).longValue();
	}

	private static void scenario(String name) {
		System.out.println("[client-test] " + name);
	}
}
