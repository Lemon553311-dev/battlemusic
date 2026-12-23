package me.lemon553311.battlemusic.state;

import me.lemon553311.battlemusic.BattleMusicClient;
import me.lemon553311.battlemusic.chat.ChatWarnings;
import me.lemon553311.battlemusic.audio.AudioEngine;
import me.lemon553311.battlemusic.audio.MusicChannel;
import me.lemon553311.battlemusic.audio.MusicLibrary;
import me.lemon553311.battlemusic.config.BattleMusicConfig;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.player.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BattleStateMachineTest {
	private static final long STEP_NANOS = 250_000_000L;

	@TempDir Path temp;
	private final BattleMusicConfig config = new BattleMusicConfig();
	private final AudioEngine engine = new AudioEngine();
	private final ClientLevel world = new ClientLevel();
	private final LocalPlayer player = new LocalPlayer();
	private final TestChannel regular = new TestChannel(engine, "regular");
	private final TestChannel heavy = new TestChannel(engine, "heavy");
	private MusicLibrary library;
	private BattleStateMachine battle;
	private Path regularTrack;
	private Path heavyTrack;
	private long now = 1L;

	@BeforeEach
	void setUp() throws Exception {
		config.aggroMobCount = 2;
		config.resumeAggroMobCount = 1;
		config.fadeInDurationSeconds = 0.5;
		config.heavyCrossfadeSeconds = 0.5;
		config.fadeOutDelaySeconds = 0.5;
		config.fadeOutDurationSeconds = 0.5;
		config.resumeWithinSeconds = 0.5;
		BattleMusicClient.setConfig(config);
		BattleMusicClient.heavyFromLowHpCalls = 0;
		engine.init();
		library = new MusicLibrary(temp);
		library.ensureFolders();
		regularTrack = Files.createFile(temp.resolve(MusicLibrary.REGULAR_DIR).resolve("regular.ogg"));
		heavyTrack = Files.createFile(temp.resolve(MusicLibrary.HEAVY_DIR).resolve("heavy.ogg"));
		library.rescan();
		world.addEntity(player);
		battle = new BattleStateMachine(config, engine, library,
				new ChatWarnings(config, library, (problem, file) -> {}), () -> now, regular, heavy);
	}

	@AfterEach
	void tearDown() {
		battle.reset();
		engine.shutdown();
		BattleMusicClient.setConfig(null);
	}

	@Test
	void thresholdStartsRegularAndLowHealthCrossfadesToLatchedHeavy() {
		addAggressiveMob();
		tick();
		assertNull(regular.getLoaded());
		assertEquals(1f, battle.getVanillaMusicGain());
		assertFalse(battle.shouldHoldVanillaMusic());

		addAggressiveMob();
		tick();
		tick();
		tick();
		assertEquals(regularTrack, regular.getLoaded());
		assertEquals(1f, regular.getCurrentGain());
		assertTrue(battle.getVanillaMusicGain() < 1f);
		assertTrue(battle.shouldHoldVanillaMusic());

		player.setHealth((float) config.heavyHealthThreshold);
		tick();
		assertEquals(1, BattleMusicClient.heavyFromLowHpCalls, "alert on escalation before the replacement is ready");
		assertEquals(heavyTrack, heavy.getLoaded());
		assertEquals(1f, regular.getCurrentGain(), "keep the old track until the replacement is ready");
		tick();
		assertEquals(0.5f, regular.getCurrentGain());
		assertEquals(0.5f, heavy.getCurrentGain());

		player.setHealth(20f);
		tick();
		tick();
		assertNull(regular.getLoaded());
		assertEquals(1f, heavy.getCurrentGain());
		assertEquals(1, regular.starts);
		assertEquals(1, heavy.starts);
		assertEquals(1, BattleMusicClient.heavyFromLowHpCalls);
	}

	@Test
	void lowHealthBattleStartAlertsWithNoSongs() throws Exception {
		Files.delete(regularTrack);
		Files.delete(heavyTrack);
		library.rescan();
		player.setHealth((float) config.heavyHealthThreshold);
		addAggressiveMob();
		addAggressiveMob();

		tick();
		assertEquals(1, BattleMusicClient.heavyFromLowHpCalls);
		tick();
		assertEquals(1, BattleMusicClient.heavyFromLowHpCalls);
		assertNull(regular.getLoaded());
		assertNull(heavy.getLoaded());
	}

	@Test
	void seekModeRetriesItsOnlySongAfterAnOutputFailure() {
		config.seekMode = true;
		BattleMusicConfig.SongSetting song = new BattleMusicConfig.SongSetting();
		song.seekSeconds = 0.5;
		config.songSettings.put(MusicLibrary.REGULAR_DIR + "/regular.ogg", song);
		regular.failNextSeek = true;
		addAggressiveMob();
		addAggressiveMob();

		tick(); // prepare the song
		tick(); // observe the playback failure
		for (int i = 0; i < 39; i++) tick();
		assertEquals(1, regular.starts, "wait for the retry cooldown");

		tick();
		assertEquals(2, regular.starts);
		assertEquals(regularTrack, regular.getLoaded());
		tick();
		assertEquals(1f, regular.getTargetGain());
	}

	@Test
	void defaultThresholdsSurviveNaturalSongEndDuringFade() throws Exception {
		BattleMusicConfig defaults = new BattleMusicConfig();
		config.aggroMobCount = defaults.aggroMobCount;
		config.resumeAggroMobCount = defaults.resumeAggroMobCount;
		config.resumeWithinSeconds = defaults.resumeWithinSeconds;
		Files.createFile(regularTrack.resolveSibling("second.ogg"));
		library.rescan();
		Creeper[] attackers = new Creeper[5];
		for (int i = 0; i < 4; i++) attackers[i] = addAggressiveMob();
		tick();
		assertEquals(0, regular.starts);
		attackers[4] = addAggressiveMob();
		tick();
		tick();
		tick();
		Path first = regular.getLoaded();
		assertNotNull(first);
		for (Creeper mob : attackers) world.removeEntity(mob);
		tick();
		tick();
		assertEquals(0f, regular.getTargetGain());
		regular.hardStop(); // no saved frame once the song ends
		for (int i = 0; i < 40; i++) tick();
		addAggressiveMob();
		addAggressiveMob();
		tick();
		assertEquals(1, regular.starts, "two mobs are below the restart threshold");
		addAggressiveMob();
		tick();
		assertEquals(2, regular.starts);
		assertNotEquals(first, regular.getLoaded());
		assertEquals(-1L, regular.startFrame);
	}

	@Test
	void expiredWindowWithoutAFrameDoesNotReduceTheThreshold() {
		fadeOutOfHeavyBattle();
		regular.hardStop();
		tick();
		tick();
		addAggressiveMob();
		tick();
		assertNull(regular.getLoaded());
		assertNull(heavy.getLoaded());
	}

	@Test
	void aPvpOnlyFightDoesNotDiscountTheMobThreshold() {
		config.resumeWithinSeconds = 30;
		config.playerCombatTimeoutSeconds = 0.5;
		beginPvpBattle();
		player.setHealth(20f);
		for (int i = 0; i < 8; i++) tick();
		assertEquals(1, regular.starts);
		addAggressiveMob();
		tick();
		assertNull(regular.getLoaded());
		assertNull(heavy.getLoaded());
	}

	@Test
	void mobGraceThenHeavyResumeUsesSavedFrameAndLowerThreshold() {
		fadeOutOfHeavyBattle();

		tick();
		assertNull(regular.getLoaded(), "the fade should stop the old playback");
		addAggressiveMob();
		tick(); // exactly at the resume deadline

		assertEquals(heavyTrack, regular.getLoaded());
		assertEquals(12345L, regular.startFrame);
		assertEquals(2, regular.starts);
		assertNull(heavy.getLoaded());
	}

	@Test
	void pauseDuringAndAfterFadePreservesTheRemainingResumeWindow() {
		fadeOutOfHeavyBattle();
		for (int i = 0; i < 20; i++) tick(true);
		assertEquals(heavyTrack, regular.getLoaded());
		tick(); // finish fading, with half the resume window remaining
		assertNull(regular.getLoaded());
		for (int i = 0; i < 20; i++) tick(true);
		addAggressiveMob();
		tick();
		assertEquals(heavyTrack, regular.getLoaded());
		assertEquals(12345L, regular.startFrame);
	}

	@Test
	void pauseDoesNotRestartAnAlreadyPartlyElapsedResumeWindow() {
		fadeOutOfHeavyBattle();
		tick();
		for (int i = 0; i < 20; i++) tick(true);
		tick();
		addAggressiveMob();
		tick(); // three unpaused ticks since fade, beyond the half-second window
		assertNull(regular.getLoaded());
		assertNull(heavy.getLoaded());
	}

	@Test
	void replacingAPlaylistFileDuringFadeStartsTheNewFileAtItsOwnOffset() throws Exception {
		config.resumeWithinSeconds = 30;
		config.fadeOutDurationSeconds = 30;
		fadeOutOfHeavyBattle();
		Files.write(heavyTrack, new byte[] {1, 2, 3});
		player.setHealth(4f);
		addAggressiveMob();
		addAggressiveMob();
		tick();
		tick();
		assertEquals(heavyTrack, heavy.getLoaded(), "the old decoder still holds the original audio");
		assertEquals(-1L, heavy.startFrame, "a replacement has no saved playback frame");
		assertNull(regular.getLoaded());
	}

	@Test
	void expiredResumeRequiresTheFullThresholdAndStartsFresh() {
		fadeOutOfHeavyBattle();
		tick();
		tick();
		addAggressiveMob();
		tick();
		assertNull(regular.getLoaded());
		assertNull(heavy.getLoaded());

		addAggressiveMob();
		tick();
		assertEquals(regularTrack, regular.getLoaded());
		assertEquals(-1L, regular.startFrame);
		assertEquals(2, regular.starts);
	}

	@Test
	void pauseHoldsPvpTimeoutAndFadeAndPvpOnlySkipsMobGrace() {
		config.playerCombatMusicPool = BattleMusicConfig.PvpMusicPool.REGULAR;
		config.playerDamageWindowSeconds = 0.05;
		config.playerCombatTimeoutSeconds = 1.0;
		beginPvpBattle();
		tick(); // activate the prepared track
		assertEquals(regularTrack, regular.getLoaded());
		assertNull(heavy.getLoaded(), "PvP regular selection holds even at low HP");
		assertEquals(0.5f, regular.getCurrentGain());

		for (int i = 0; i < 20; i++) tick(true);
		assertEquals(0.5f, regular.getCurrentGain());
		assertEquals(1f, regular.getTargetGain());

		tick();
		assertEquals(1f, regular.getCurrentGain());
		tick();
		assertEquals(1f, regular.getTargetGain());
		tick();
		assertEquals(0f, regular.getTargetGain(), "PvP timeout should fade without mob grace");
		tick();
		assertNull(regular.getLoaded());
	}

	@Test
	void smallPlayerHitRefreshesHotPvpButEnvironmentalDamageDoesNot() {
		config.playerCombatTimeoutSeconds = 4;
		config.playerDamageWindowSeconds = 0.5;
		Player attacker = new Player();
		boolean legacy = !Boolean.getBoolean("battleMusic.syncedDamage");
		if (legacy) {
			attacker.setPos(0.0, 0.0, -2.0);
			world.addEntity(attacker);
		}
		tick(); // baseline
		player.setHealth(14f);
		player.hurtTime = 10;
		player.setLastDamageSource(new DamageSource(attacker));
		attacker.swinging = legacy;
		tick();
		attacker.swinging = false;
		player.hurtTime = 0;
		for (int i = 0; i < 15; i++) tick(); // the 10-tick damage window is empty

		player.setHealth(13f);
		player.setLastDamageSource(new DamageSource(attacker));
		attacker.swinging = legacy;
		player.hurtTime = 10;
		tick(); // last quarter-second of the initial timeout
		attacker.swinging = false;
		player.hurtTime = 0;
		tick();
		assertEquals(1f, regular.getTargetGain(), "the second hit extended the original deadline");

		player.setHealth(12f);
		if (legacy) player.fallDistance = 4f;
		player.setLastDamageSource(new DamageSource(null));
		player.hurtTime = 10;
		for (int i = 0; i < 14; i++) tick();
		assertEquals(1f, regular.getTargetGain());
		tick();
		assertEquals(0f, regular.getTargetGain(), "only the second player hit moved the deadline");
	}

	private void bystanderHit(float health) {
		Player bystander = new Player();
		bystander.setPos(0, 0, -2);
		world.addEntity(bystander);
		bystander.swinging = true;
		player.setHealth(health);
		player.hurtTime = 10;
		tick();
		bystander.swinging = false;
	}

	@Test
	void correctedBystanderHitCannotStartMusicOnSyncedClients() {
		tick();
		bystanderHit(14f);
		player.hurtTime--;
		player.setLastDamageSource(new DamageSource(null));
		for (int i = 0; i < 6; i++) tick();
		assertEquals(Boolean.getBoolean("battleMusic.syncedDamage") ? 0 : 1, regular.starts);
	}

	@Test
	void correctedBystanderHitDoesNotExtendAnExistingDuel() {
		config.playerCombatTimeoutSeconds = 2;
		beginPvpBattle();
		player.hurtTime = 0;
		for (int i = 0; i < 4; i++) tick();
		bystanderHit(3f);
		player.setLastDamageSource(new DamageSource(null));
		player.hurtTime--;
		tick();
		tick();
		assertEquals(1f, regular.getTargetGain(), "the original duel still has time left");
		tick();
		assertEquals(Boolean.getBoolean("battleMusic.syncedDamage") ? 0f : 1f, regular.getTargetGain());
	}

	@Test
	void unconfirmedMeleeStillPlaysAfterTheSourceWindow() {
		tick();
		bystanderHit(14f);
		for (int i = 0; i < 6; i++) {
			player.hurtTime--;
			tick();
		}
		assertEquals(1, regular.starts);
		assertEquals(1f, regular.getTargetGain());
	}

	@Test
	void invalidSplitsReportEachFilenameEvenOnConsecutiveAttempts() {
		config.seekMode = true;
		for (Path file : List.of(regularTrack, heavyTrack)) {
			BattleMusicConfig.SongSetting setting = new BattleMusicConfig.SongSetting();
			setting.seekSeconds = 5.0;
			config.songSettings.put(library.keyFor(file), setting);
		}
		List<Path> notices = new ArrayList<>();
		battle = new BattleStateMachine(config, engine, library,
				new ChatWarnings(config, library, (problem, file) -> {
					if (problem == ChatWarnings.Problem.BAD_SEEK) notices.add(file);
				}), () -> now, regular, heavy);
		addAggressiveMob();
		addAggressiveMob();
		regular.invalidSplit = true;
		tick();
		tick();
		tick();
		assertEquals(2, notices.size());
		assertTrue(notices.contains(regularTrack) && notices.contains(heavyTrack));
	}

	@Test
	void defaultPvpPoolPlaysHeavyFolder() {
		beginPvpBattle();

		assertEquals(heavyTrack, regular.getLoaded());
		assertNull(heavy.getLoaded());
		assertEquals(0, BattleMusicClient.heavyFromLowHpCalls, "PvP is independent of low HP");
	}

	@Test
	void pvpIgnoresSeekModeForEveryPoolEvenWithoutSplits() {
		config.seekMode = true;
		for (BattleMusicConfig.PvpMusicPool pool : BattleMusicConfig.PvpMusicPool.values()) {
			config.playerCombatMusicPool = pool;
			battle.reset();
			player.hurtTime = 0;
			beginPvpBattle();
			tick();
			assertNotNull(regular.getLoaded(), pool.name());
			assertNull(regular.getSeekSeconds());
			if (pool != BattleMusicConfig.PvpMusicPool.BOTH) {
				assertEquals(pool == BattleMusicConfig.PvpMusicPool.REGULAR ? regularTrack : heavyTrack, regular.getLoaded());
			}
			assertEquals(0, BattleMusicClient.heavyFromLowHpCalls);
		}
	}

	@Test
	void pvpReopensSameSongWithoutSplitAndRestoresMobPlaybackOnTimeout() {
		config.seekMode = true;
		config.playerCombatMusicPool = BattleMusicConfig.PvpMusicPool.REGULAR;
		config.playerCombatTimeoutSeconds = 1;
		BattleMusicConfig.SongSetting song = new BattleMusicConfig.SongSetting();
		song.seekSeconds = 0.5;
		song.startSeconds = 0.25;
		config.songSettings.put(library.keyFor(regularTrack), song);
		addAggressiveMob();
		addAggressiveMob();
		tick();
		tick();
		assertEquals(0.5, regular.getSeekSeconds());
		beginPvpBattle();
		tick();
		assertEquals(regularTrack, heavy.getLoaded());
		assertNull(heavy.getSeekSeconds());
		assertEquals(0.25, heavy.offset);
		player.setHealth(20f);
		for (int i = 0; i < 5; i++) tick();
		assertEquals(0.5, regular.getSeekSeconds());
		assertEquals(2, regular.starts);
	}

	@Test
	void pvpTimeoutRestoresLatchedHeavyEvenAfterHealing() {
		config.playerCombatMusicPool = BattleMusicConfig.PvpMusicPool.REGULAR;
		config.playerCombatTimeoutSeconds = 1;
		player.setHealth(4);
		addAggressiveMob();
		addAggressiveMob();
		tick();
		tick();
		assertEquals(heavyTrack, regular.getLoaded());
		beginPvpBattle();
		tick();
		assertEquals(regularTrack, heavy.getLoaded());
		player.setHealth(20);
		for (int i = 0; i < 6; i++) tick();
		assertEquals(heavyTrack, regular.getLoaded());
		assertEquals(1, BattleMusicClient.heavyFromLowHpCalls, "Returning to Heavy must not replay the cue");
	}

	@Test
	void pvpTimeoutSilencesFullTrackWhenRemainingMobsHaveNoSeekSongs() {
		config.seekMode = true;
		config.playerCombatTimeoutSeconds = 1;
		beginPvpBattle();
		tick();
		assertEquals(heavyTrack, regular.getLoaded());
		addAggressiveMob();
		player.setHealth(20);
		for (int i = 0; i < 6; i++) tick();
		assertNull(regular.getLoaded());
		assertNull(heavy.getLoaded());
	}

	@Test
	void bothPvpPoolCanSelectAHeavyFileWithoutEnteringHeavyPhase() {
		config.playerCombatMusicPool = BattleMusicConfig.PvpMusicPool.BOTH;
		BattleMusicConfig.SongSetting disabled = new BattleMusicConfig.SongSetting();
		disabled.weight = 0.0;
		config.songSettings.put(MusicLibrary.REGULAR_DIR + "/regular.ogg", disabled);

		beginPvpBattle();
		tick();

		assertEquals(heavyTrack, regular.getLoaded());
		assertNull(heavy.getLoaded());
		assertEquals(0, BattleMusicClient.heavyFromLowHpCalls, "PvP Both started in the Regular phase");
	}

	@Test
	void respawnClearsMusicAndDeathScreenResumePoint() {
		addAggressiveMob();
		Creeper second = addAggressiveMob();
		tick();
		tick();
		assertEquals(regularTrack, regular.getLoaded());

		player.setHealth(0f);
		tick();
		assertEquals(regularTrack, regular.getLoaded(), "music should hold on the death screen");
		for (int i = 1; i < 60; i++) tick(); // 15-second death hold expires
		assertEquals(0f, regular.getTargetGain());
		assertEquals(regularTrack, regular.getLoaded());

		world.removeEntity(second);
		player.setHealth(20f);
		tick();
		assertNull(regular.getLoaded());
		tick();
		assertNull(regular.getLoaded(), "respawn must discard the previous battle's resume window");
		assertNull(heavy.getLoaded());
	}

	@Test
	void disablingDuringTheCombatFadeStopsPromptlyAndDiscardsResume() {
		config.fadeOutDurationSeconds = 30;
		config.resumeWithinSeconds = 30;
		fadeOutOfHeavyBattle();

		config.enabled = false;
		tick(); // longer than the 0.2-second disable fade
		assertNull(regular.getLoaded(), "turning the mod off should stop a long combat fade");
		config.enabled = true;
		addAggressiveMob();
		tick();
		assertNull(regular.getLoaded(), "disabling must discard the lower resume threshold");
		assertNull(heavy.getLoaded());
	}

	@Test
	void disablingWhileIdleDiscardsTheCachedBossSurvey() {
		WitherBoss boss = new WitherBoss();
		tick(); // cache an empty survey
		config.enabled = false;
		tick();
		world.addEntity(boss);
		config.enabled = true;
		tick();
		assertEquals(heavyTrack, regular.getLoaded());
	}

	@Test
	void bossOutlastsPvpTimeoutAndGetsMobGraceAfterItLeaves() {
		config.playerCombatMusicPool = BattleMusicConfig.PvpMusicPool.REGULAR;
		config.playerCombatTimeoutSeconds = 4;
		beginPvpBattle();
		tick();
		assertEquals(regularTrack, regular.getLoaded());
		WitherBoss boss = new WitherBoss();
		world.addEntity(boss);
		for (int i = 0; i < 20; i++) tick();
		assertEquals(heavyTrack, heavy.getLoaded());
		assertEquals(1f, heavy.getCurrentGain());

		world.removeEntity(boss);
		tick();
		assertEquals(1f, heavy.getTargetGain(), "the boss held the fight after PvP expired");
		tick();
		assertEquals(0f, heavy.getTargetGain());
		tick();
		assertNull(heavy.getLoaded());
	}

	@Test
	void disconnectClearsFadingMusicAndResumePoint() {
		fadeOutOfHeavyBattle();
		assertEquals(heavyTrack, regular.getLoaded());

		battle.reset();
		assertNull(regular.getLoaded());
		assertEquals(0f, regular.getCurrentGain());
		addAggressiveMob();
		tick();
		assertNull(regular.getLoaded());
		assertNull(heavy.getLoaded());
	}

	@Test
	void vanillaMusicFadesOutDuringBattleAndFadesBackInAfterCombat() {
		Creeper first = addAggressiveMob();
		Creeper second = addAggressiveMob();
		assertEquals(1f, battle.getVanillaMusicGain());
		assertFalse(battle.shouldHoldVanillaMusic());

		tick(); // start loading track
		assertEquals(1f, battle.getVanillaMusicGain());
		assertFalse(battle.shouldHoldVanillaMusic());

		tick(); // activate track (0.5 gain) -> vanilla drops 1.0 -> 0.75
		assertEquals(0.75f, battle.getVanillaMusicGain(), 0.0001f);
		assertTrue(battle.shouldHoldVanillaMusic());
		tick();
		assertEquals(0.5f, battle.getVanillaMusicGain(), 0.0001f);
		tick();
		assertEquals(0.25f, battle.getVanillaMusicGain(), 0.0001f);
		tick();
		assertEquals(0f, battle.getVanillaMusicGain(), 0.0001f);
		assertTrue(battle.shouldHoldVanillaMusic());

		world.removeEntity(first);
		world.removeEntity(second);
		tick(); // grace still running (0.25s left)
		assertEquals(0f, battle.getVanillaMusicGain(), 0.0001f);
		assertTrue(battle.shouldHoldVanillaMusic());
		tick(); // grace ends, battle fades to 0.5
		assertEquals(0f, battle.getVanillaMusicGain(), 0.0001f);
		assertTrue(battle.shouldHoldVanillaMusic());

		tick(); // battle channel stops at 0 -> vanilla fades 0.0 -> 0.25
		assertEquals(0.25f, battle.getVanillaMusicGain(), 0.0001f);
		assertTrue(battle.shouldHoldVanillaMusic());
		tick();
		assertEquals(0.5f, battle.getVanillaMusicGain(), 0.0001f);
		assertTrue(battle.shouldHoldVanillaMusic());
		tick();
		assertEquals(0.75f, battle.getVanillaMusicGain(), 0.0001f);
		assertTrue(battle.shouldHoldVanillaMusic());
		tick();
		assertEquals(1f, battle.getVanillaMusicGain(), 0.0001f);
		assertFalse(battle.shouldHoldVanillaMusic());
	}

	@Test
	void vanillaMusicStaysMutedWhilePausedAndRestoresOnDisableOrDisconnect() {
		addAggressiveMob();
		addAggressiveMob();
		for (int i = 0; i < 5; i++) tick();
		assertEquals(0f, battle.getVanillaMusicGain(), 0.0001f);
		assertTrue(battle.shouldHoldVanillaMusic());

		for (int i = 0; i < 4; i++) tick(true);
		assertEquals(0f, battle.getVanillaMusicGain(), 0.0001f);
		assertTrue(battle.shouldHoldVanillaMusic());

		config.enabled = false;
		tick(); // 0.2s disable fade finishes in one 0.25s tick -> vanilla begins fading back
		assertNull(regular.getLoaded());
		assertEquals(0.25f, battle.getVanillaMusicGain(), 0.0001f);
		assertTrue(battle.shouldHoldVanillaMusic());

		tick();
		assertEquals(0.5f, battle.getVanillaMusicGain(), 0.0001f);
		assertTrue(battle.shouldHoldVanillaMusic());

		battle.reset();
		assertEquals(1f, battle.getVanillaMusicGain(), 0.0001f);
		assertFalse(battle.shouldHoldVanillaMusic());
	}

	@Test
	void vanillaMusicIsNotMutedWithoutPlayableSongs() throws Exception {
		Files.delete(regularTrack);
		Files.delete(heavyTrack);
		library.rescan();
		addAggressiveMob();
		addAggressiveMob();

		for (int i = 0; i < 6; i++) tick();
		assertEquals(1f, battle.getVanillaMusicGain(), 0.0001f);
		assertFalse(battle.shouldHoldVanillaMusic());
	}

	@Test
	void vanillaMusicStaysMutedWhenMinecraftMusicSliderIsZeroDuringBattle() {
		addAggressiveMob();
		addAggressiveMob();
		for (int i = 0; i < 5; i++) tick();
		assertEquals(0f, battle.getVanillaMusicGain(), 0.0001f);

		for (int i = 0; i < 6; i++) tick(false, 0f);
		assertEquals(0f, battle.getVanillaMusicGain(), 0.0001f);
		assertTrue(battle.shouldHoldVanillaMusic());
	}

	private void fadeOutOfHeavyBattle() {
		Creeper first = addAggressiveMob();
		Creeper second = addAggressiveMob();
		player.setHealth(4f);
		tick();
		tick();
		tick();
		assertEquals(heavyTrack, regular.getLoaded());
		regular.playbackFrame = 12345L;

		world.removeEntity(first);
		world.removeEntity(second);
		player.setHealth(20f);
		tick();
		assertEquals(1f, regular.getTargetGain(), "losing all mobs should start grace");
		tick();
		assertEquals(0f, regular.getTargetGain(), "grace should end at the configured deadline");
	}

	private void beginPvpBattle() {
		Player attacker = new Player();
		attacker.setPos(3, 0, 0);
		attacker.setYHeadRot(90);
		world.addEntity(attacker);
		player.setHealth(10f);
		tick();
		attacker.swinging = true;
		player.setLastDamageSource(new DamageSource(attacker));
		player.setHealth(4f);
		player.hurtTime = 10;
		tick();
		attacker.swinging = false;
	}

	private Creeper addAggressiveMob() {
		Creeper mob = new Creeper();
		mob.setPos(3, 0, 0);
		mob.setIgnited(true);
		world.addEntity(mob);
		return mob;
	}

	private void tick() {
		tick(false, 1f);
	}

	private void tick(boolean paused) {
		tick(paused, 1f);
	}

	private void tick(boolean paused, float musicVolume) {
		now += STEP_NANOS;
		battle.onClientTick(player, world, paused, musicVolume);
	}

	/** Uses the real fade math while replacing worker playback and its reported frame. */
	private static final class TestChannel extends MusicChannel {
		private Path track;
		private long startFrame;
		private long playbackFrame;
		private BasicFileAttributes fileVersion;
		private int starts;
		private boolean stopAtZero;
		private Double split;
		private double offset;
		private boolean invalidSplit;
		private boolean failNextSeek;
		private boolean failed;

		TestChannel(AudioEngine engine, String name) {
			super(engine, name);
		}

		@Override
		public boolean start(Path track, boolean loop, long frame, double seconds) {
			hardStop();
			this.track = track;
			offset = seconds;
			split = null;
			try {
				fileVersion = Files.readAttributes(track, BasicFileAttributes.class);
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
			startFrame = frame;
			playbackFrame = frame;
			starts++;
			return true;
		}

		@Override
		public boolean startSeek(Path track, double seekSeconds, boolean heavy, long frame) {
			start(track, true, frame, 0.0);
			split = seekSeconds;
			failed = failNextSeek || invalidSplit;
			failNextSeek = false;
			return true;
		}

		@Override
		public void fadeTo(float target, double seconds, boolean stopAtZero) {
			super.fadeTo(target, seconds, stopAtZero);
			this.stopAtZero = stopAtZero;
		}

		@Override
		public void update(double dtSeconds) {
			super.update(dtSeconds);
			if (stopAtZero && !isAudible()) track = null;
		}

		@Override
		public void hardStop() {
			super.hardStop();
			track = null;
			stopAtZero = false;
			failed = false;
		}

		@Override public BasicFileAttributes getFileVersion() { return fileVersion; }
		@Override public Double getSeekSeconds() { return split; }
		@Override public Path getLoaded() { return track; }
		@Override public boolean isReady() { return track != null && !failed; }
		@Override public boolean hasInvalidSeekPoint() { return failed && invalidSplit; }
		@Override public boolean isFinished() { return track == null || failed; }
		@Override public long getPlaybackFrame() { return playbackFrame; }
	}
}
