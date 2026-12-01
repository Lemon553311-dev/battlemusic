package me.lemon553311.battlemusic.testing;

import me.lemon553311.battlemusic.BattleMusicClient;
import me.lemon553311.battlemusic.audio.MusicChannel;
import me.lemon553311.battlemusic.audio.MusicLibrary;
import me.lemon553311.battlemusic.config.BattleMusicConfig;
import me.lemon553311.battlemusic.testing.mixin.BattleStateMachineAccessor;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.wither.WitherBoss;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;

public final class BattleMusicClientGameTest implements FabricClientGameTest {
	private static final int BOSS_RADIUS = 8;
	private static final int FAR_DISTANCE = 16;
	private static final int NEAR_DISTANCE = 4;
	private static final Queue<RecordingAudioLine> LINES = new ConcurrentLinkedQueue<>();

	public static RecordingAudioLine openRecordingLine() {
		RecordingAudioLine line = new RecordingAudioLine(true);
		LINES.add(line);
		return line;
	}

	@Override
	public void runTest(ClientGameTestContext context) {
		try {
			verifyBossPlaybackAndDisconnect(context);
		} catch (IOException e) {
			throw new AssertionError("Could not install the track fixtures", e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new AssertionError("Interrupted while waiting for audio cleanup", e);
		}
	}

	private void verifyBossPlaybackAndDisconnect(ClientGameTestContext context)
			throws IOException, InterruptedException {
		LINES.clear();
		AtomicBoolean stoppedOnDisconnect = new AtomicBoolean();
		Path track = context.computeOnClient(client -> {
			BattleMusicConfig config = BattleMusicClient.config();
			check(config != null, "Fabric did not initialize Battle Music");
			config.bossRadius = BOSS_RADIUS;
			config.fadeInDurationSeconds = 0;
			MusicLibrary library = BattleMusicClient.library();
			Path root = library.getRootFolder();
			// A Regular battle can fall back to a Heavy track if its own pool is empty.
			installTrack(root.resolve(MusicLibrary.REGULAR_DIR).resolve("regular-test.ogg"));
			Path heavyTrack = root.resolve(MusicLibrary.HEAVY_DIR).resolve("heavy-test.ogg");
			installTrack(heavyTrack);
			library.rescan();
			ClientPlayConnectionEvents.DISCONNECT.register((handler, minecraft) -> {
				BattleStateMachineAccessor channels = channels();
				stoppedOnDisconnect.set(isStopped(channels.getHeavyChannel())
						&& isStopped(channels.getRegularChannel()));
			});
			return heavyTrack;
		});

		RecordingAudioLine line;
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			context.runOnClient(client -> {
				client.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(1.0);
				client.options.getSoundSourceOptionInstance(SoundSource.MUSIC).set(1.0);
			});
			int bossId = world.getServer().computeOnServer(server -> {
				ServerPlayer player = server.getPlayerList().getPlayers().getFirst();
				ServerLevel level = player.level();
				WitherBoss boss = EntityType.WITHER.create(level, EntitySpawnReason.COMMAND);
				check(boss != null, "Could not create the Wither");
				boss.setNoAi(true);
				boss.setNoGravity(true);
				boss.setPos(player.getX() + FAR_DISTANCE, player.getY(), player.getZ());
				check(level.addFreshEntity(boss), "Could not spawn the Wither");
				return boss.getId();
			});

			context.waitFor(client -> seesBoss(client, bossId, false), 200);
			context.waitTicks(20); // twice the boss detection interval
			context.runOnClient(client -> {
				check(isStopped(channels().getHeavyChannel()) && isStopped(channels().getRegularChannel()),
						"An out-of-range Wither started battle music");
				check(LINES.isEmpty(), "An out-of-range Wither opened an audio line");
			});

			world.getServer().runOnServer(server -> {
				ServerPlayer player = server.getPlayerList().getPlayers().getFirst();
				Entity boss = player.level().getEntity(bossId);
				check(boss instanceof WitherBoss, "The server lost the test Wither");
				boss.teleportTo(player.getX() + NEAR_DISTANCE, player.getY(), player.getZ());
			});
			context.waitFor(client -> seesBoss(client, bossId, true), 200);
			context.waitFor(client -> {
				RecordingAudioLine recording = LINES.peek();
				return recording != null && recording.hasSignal();
			}, 200);
			context.runOnClient(client -> {
				BattleStateMachineAccessor channels = channels();
				check(track.equals(channels.getHeavyChannel().getLoaded())
						|| track.equals(channels.getRegularChannel().getLoaded()),
						"An in-range Wither did not select the Heavy Battle track");
			});
			line = LINES.peek();
			check(line.isOpen(), "Heavy playback closed before disconnect");
		}

		check(stoppedOnDisconnect.get(), "The client disconnect callback did not clear both channels");
		check(line.awaitClosed(), "The heavy stream did not close on disconnect");
		check(line.wasFlushed() && !line.wasDrained(), "Disconnect did not flush the heavy stream");
		check(LINES.size() == 1, "The battle opened more than one audio stream");
		BattleMusicClient.LOGGER.info("Battle Music client test passed: Wither playback and disconnect");
	}

	private static void installTrack(Path track) throws IOException {
		try (InputStream source = BattleMusicClientGameTest.class.getResourceAsStream("/audio-fixtures/mono.ogg")) {
			check(source != null, "Missing client test audio fixture");
			Files.copy(source, track);
		}
	}

	private static boolean seesBoss(Minecraft client, int bossId, boolean inRange) {
		if (client.level == null || client.player == null) return false;
		Entity boss = client.level.getEntity(bossId);
		return boss instanceof WitherBoss
				&& (boss.distanceToSqr(client.player) <= BOSS_RADIUS * BOSS_RADIUS) == inRange;
	}

	private static BattleStateMachineAccessor channels() {
		return (BattleStateMachineAccessor) BattleMusicClient.stateMachine();
	}

	private static boolean isStopped(MusicChannel channel) {
		return channel.getLoaded() == null && channel.getCurrentGain() == 0f;
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
