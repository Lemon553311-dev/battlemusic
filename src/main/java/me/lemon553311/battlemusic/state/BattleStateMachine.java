package me.lemon553311.battlemusic.state;

import me.lemon553311.battlemusic.BattleMusicClient;
import me.lemon553311.battlemusic.lastheart.LastHeartFeature;
import me.lemon553311.battlemusic.audio.AudioEngine;
import me.lemon553311.battlemusic.audio.MusicChannel;
import me.lemon553311.battlemusic.audio.MusicLibrary;
import me.lemon553311.battlemusic.config.BattleMusicConfig;
import me.lemon553311.battlemusic.detection.AggroTracker;
import me.lemon553311.battlemusic.detection.BossDetector;
import me.lemon553311.battlemusic.detection.PlayerDamageTracker;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
//? if >=1.19 {
import net.minecraft.network.chat.Component;
//?} else {
/*import net.minecraft.network.chat.TextComponent;
*///?}
import net.minecraft.sounds.SoundSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;

/**
 *
 * @author Lemon553311
 * @author uxokpro1234
 * @author user2378
 * 
 * it actually gets worse! 
 * 
 */

public class BattleStateMachine {
	private enum Phase { IDLE, REGULAR, HEAVY }

	private static final long LIBRARY_RETRY_TICKS = 20L;
	private static final long PLAYBACK_RETRY_TICKS = 40L;
	private static final long PROBLEM_NOTICE_TICKS = 200L;
	private static final double DEATH_HOLD_MAX_SECONDS = 15.0;

	private final BattleMusicConfig config;
	private final AudioEngine engine;
	private final MusicLibrary library;
	private final AggroTracker aggro;
	private final BossDetector bosses;
	private final PlayerDamageTracker damage;

	private final MusicChannel regularChannel;
	private final MusicChannel heavyChannel;

	// The battle phase controls track selection. The active channel can
	// keep playing while a replacement opens on the other channel.
	private Phase phase = Phase.IDLE;
	private Phase playingPhase = Phase.IDLE;
	private MusicChannel activeChannel;
	private MusicChannel pendingChannel;
	private boolean continuingPlaylist;
	private long nextTrackAttemptTick;
	private long nextProblemNoticeTick;
	private boolean lastHeartPending;
	// Null in Heavy Playlist mode. An encounter keeps its original seek points.
	private Map<Path, Double> battleSeekPoints;
	private boolean emptySeekNoticeShown;

	private ClientLevel lastWorld;
	private LocalPlayer lastPlayer;
	private boolean battleActive;
	private double graceSecondsLeft;
	private boolean battleHeldByMobsOrBoss;
	private double playerCombatSecondsLeft;
	private boolean playerCombatWasHot;
	private boolean playerWasDead;
	private double deathHoldSecondsLeft;
	private boolean regularUsesBothPool;
	private boolean pvpPoolBattle;

	private MusicChannel resumeChannel;
	private Path resumeFile;
	private long resumeFrame = -1L;
	private long resumeStampNanos;
	private Phase resumePhase = Phase.IDLE;
	private Double resumeSeekSeconds;
	private BasicFileAttributes resumeFileVersion;

	private long lastTickNanos = 0L;
	private double debugAccum = 0.0;
	// count ticks independently cuz time can stop apparently on servers
	// why is this even a thing
	private long clientTick = 0L;

	public BattleStateMachine(BattleMusicConfig config, AudioEngine engine, MusicLibrary library) {
		this.config = config;
		this.engine = engine;
		this.library = library;
		this.aggro = new AggroTracker(config);
		this.bosses = new BossDetector(config);
		this.damage = new PlayerDamageTracker(config);
		this.regularChannel = new MusicChannel(engine, "regular");
		this.heavyChannel = new MusicChannel(engine, "heavy");
	}

	public void onClientTick(Minecraft client) {
		double dt = computeDeltaSeconds();

		if (!engine.isReady()) return;

		float mcVolume = client.options.getSoundSourceVolume(SoundSource.MASTER)
				* client.options.getSoundSourceVolume(SoundSource.MUSIC);
		regularChannel.setOutputVolume(mcVolume);
		heavyChannel.setOutputVolume(mcVolume);

		LocalPlayer player = client.player;
		ClientLevel world = client.level;
		if (lastPlayer != player || lastWorld != world) {
			if (lastPlayer != null || lastWorld != null) clearCombat();
			lastPlayer = player;
			lastWorld = world;
		}

		boolean paused = config.enabled && player != null && world != null && client.isPaused();
		regularChannel.setPaused(paused);
		heavyChannel.setPaused(paused);
		if (!config.enabled || player == null || world == null) {
			if (battleActive) beginFadeOut(true);
			playerCombatSecondsLeft = 0.0;
			playerCombatWasHot = false;
			damage.clear();
			tickChannels(dt);
			return;
		}
		if (paused) return;

		if (player.isDeadOrDying()) {
			if (!playerWasDead) {
				playerWasDead = true;
				cancelPendingStart();
				deathHoldSecondsLeft = DEATH_HOLD_MAX_SECONDS;
			}
			// handle fade out if player stay on death screen for some reason
			if (deathHoldSecondsLeft > 0.0) {
				deathHoldSecondsLeft -= dt;
				if (deathHoldSecondsLeft <= 0.0 && battleActive) {
					beginFadeOut(false);
				}
			}
			tickChannels(dt);
			suppressVanillaMusic(client);
			return;
		}
		if (playerWasDead) {
			clearCombat();
			return;
		}

		// Advance our own tick clock once per evaluated tick (see field doc).
		clientTick++;
		finishResumePoint();

		aggro.update(player, world, clientTick);
		int count = aggro.getAggroCount();
		boolean boss = bosses.anyBossNearby(player, world, clientTick);

		// pvp trigger: a burst of damage from another player forces heavy and can start
		// a battle on its own. the combat-heat timer refreshes on every player hit so a
		// long fight never cuts out; only player damage re-arms it (fall/lava after a
		// duel must not keep pvp music alive with nobody around).
		damage.update(player, world, clientTick);
		if (!config.playerDamageTriggerEnabled) {
			playerCombatSecondsLeft = 0.0;
		} else if (damage.receivedThisTick() && (damage.isTriggered() || playerCombatSecondsLeft > 0.0)) {
			playerCombatSecondsLeft = config.playerCombatTimeoutSeconds;
		} else {
			playerCombatSecondsLeft = Math.max(0.0, playerCombatSecondsLeft - dt);
		}
		boolean playerCombatHot = playerCombatSecondsLeft > 0.0;
		if (playerCombatHot && !playerCombatWasHot) {
			BattleMusicClient.debug("PVP TRIGGER: took {} HP from another player within {}s -> forcing HEAVY (combat timeout {}s)",
					String.format(java.util.Locale.ROOT, "%.1f", damage.getRecentDamageHp()),
					config.playerDamageWindowSeconds, config.playerCombatTimeoutSeconds);
		}
		playerCombatWasHot = playerCombatHot;

		// inside the resume window the bar to re-start drops to resumeAggroMobCount
		// ("adrenaline keeps going"); cold starts still need the full count
		int mobThreshold = config.aggroMobCount;
		if (!battleActive && config.resumeAggroMobCount <= count && count < mobThreshold && canResume()) {
			mobThreshold = config.resumeAggroMobCount;
		}
		boolean qualifies = count >= mobThreshold || count >= config.heavyAggroMobCount || boss || playerCombatHot;

		logStatusThrottled(dt, player, count, boss, qualifies, playerCombatHot);

		if (!battleActive) {
			if (qualifies) {
				if (mobThreshold < config.aggroMobCount && count >= mobThreshold
						&& count < config.aggroMobCount && !boss && !playerCombatHot) {
					BattleMusicClient.debug("RESUME-WINDOW RESTART: {} mob(s) >= resumeAggroMobCount {} (cold start needs {}) within {}s window",
							count, config.resumeAggroMobCount, config.aggroMobCount, config.resumeWithinSeconds);
				}
				startBattle(player, boss, playerCombatHot, count);
			}
		} else {
			boolean stillFighting = count > 0 || boss || playerCombatHot;
			if (stillFighting) {
				graceSecondsLeft = 0.0;
				maybeUpgradeToHeavy(player, boss, playerCombatHot, count);
				// what's actually holding the battle: mobs/boss can re-aggro so they get
				// the grace window; a pvp-timer-only battle doesn't need it
				battleHeldByMobsOrBoss = count > 0 || boss;
			} else if (battleHeldByMobsOrBoss) {
				// mobs/boss just emptied out: grace window before fading
				if (graceSecondsLeft <= 0.0) {
					graceSecondsLeft = config.fadeOutDelaySeconds;
					BattleMusicClient.debug("No aggro left; starting {}s grace timer before fade-out", config.fadeOutDelaySeconds);
				}
				graceSecondsLeft -= dt;
				if (graceSecondsLeft <= 0.0) {
					beginFadeOut(false);
				}
			} else {
				// pvp-only battle went cold: fade now instead of stacking grace on
				// top of the combat timeout
				BattleMusicClient.debug("PvP combat went cold with no mobs/boss; fading out now");
				beginFadeOut(false);
			}
		}

		if (battleActive) tickPlayback(player);
		tickChannels(dt);
		suppressVanillaMusic(client);
	}

	private void suppressVanillaMusic(Minecraft client) {
		// verified present on 26.3 too (same method on the non-obfuscated client)
		if (regularChannel.isAudible() || heavyChannel.isAudible()) {
			client.getMusicManager().stopPlaying();
		}
	}

	private void startBattle(LocalPlayer player, boolean boss, boolean playerCombatHot, int count) {
		library.rescanIfChanged();
		battleSeekPoints = config.seekMode ? library.seekPoints() : null;
		battleActive = true;
		graceSecondsLeft = 0.0;
		battleHeldByMobsOrBoss = count > 0 || boss;
		nextTrackAttemptTick = clientTick;
		continuingPlaylist = false;

		boolean lowHp = player.getHealth() <= config.heavyHealthThreshold;
		boolean manyMobs = count >= config.heavyAggroMobCount;
		BattleMusicConfig.PvpMusicPool pool = config.playerCombatMusicPool == null
				? BattleMusicConfig.PvpMusicPool.HEAVY : config.playerCombatMusicPool;
		pvpPoolBattle = playerCombatHot && !boss && !manyMobs && pool != BattleMusicConfig.PvpMusicPool.HEAVY;
		regularUsesBothPool = pvpPoolBattle && pool == BattleMusicConfig.PvpMusicPool.BOTH;
		lastHeartPending = lowHp && !boss && !manyMobs && !playerCombatHot;
		boolean resumeHeavy = canResume() && resumePhase == Phase.HEAVY;
		phase = (boss || manyMobs || (!pvpPoolBattle && (lowHp || playerCombatHot || resumeHeavy)))
				? Phase.HEAVY : Phase.REGULAR;

		BattleMusicClient.debug("BATTLE START (phase={}, boss={}, hp={}, pvp={}, mobs={})",
				phase, boss, player.getHealth(), playerCombatHot, count);
	}

	private void maybeUpgradeToHeavy(LocalPlayer player, boolean boss, boolean playerCombatHot, int count) {
		if (phase == Phase.HEAVY) return;
		boolean lowHp = player.getHealth() <= config.heavyHealthThreshold && !pvpPoolBattle;
		boolean manyMobs = count >= config.heavyAggroMobCount;
		boolean pvpHeavy = playerCombatHot && config.playerCombatMusicPool == BattleMusicConfig.PvpMusicPool.HEAVY;
		if (boss || manyMobs || lowHp || pvpHeavy) {
			phase = Phase.HEAVY;
			lastHeartPending = lowHp && !boss && !manyMobs && !playerCombatHot;
			nextTrackAttemptTick = clientTick;
			continuingPlaylist = false;
			if (battleSeekPoints == null) cancelPendingStart();
		}
	}

	private void tickPlayback(LocalPlayer player) {
		boolean seekMode = battleSeekPoints != null;
		if (pendingChannel != null) {
			if (pendingChannel.isReady()) {
				MusicChannel next = pendingChannel;
				pendingChannel = null;
				if (seekMode && phase == Phase.HEAVY) next.jumpToHeavy();
				activateTrack(next);
				return;
			}
			if (!pendingChannel.isFinished()) return;
			// A bad decode was already excluded by the library. Device and I/O
			// errors may recover, so retry them after a short cooldown.
			reportPlaybackFailure(player, pendingChannel.getLoaded(), pendingChannel.hasInvalidSeekPoint());
			cancelPendingStart();
		}

		if (activeChannel != null && activeChannel.isFinished()) {
			continuingPlaylist = activeChannel.completedNaturally() && playingPhase == phase;
			if (!continuingPlaylist && (seekMode || playingPhase == phase) && activeChannel.getTargetGain() > 0f
					&& activeChannel.getLoaded() != null) {
				reportPlaybackFailure(player, activeChannel.getLoaded(), activeChannel.hasInvalidSeekPoint());
			}
			activeChannel = null;
		}
		if (seekMode && activeChannel != null && activeChannel.getTargetGain() > 0f
				&& playingPhase == Phase.REGULAR && phase == Phase.HEAVY && activeChannel.jumpToHeavy()) {
			playingPhase = Phase.HEAVY;
			showLastHeartIfPending();
			return;
		}
		if (activeChannel != null && playingPhase == phase && activeChannel.getTargetGain() > 0f) return;
		if (clientTick < nextTrackAttemptTick) return;

		library.rescanIfChanged();
		boolean resume = resumePhase == phase && (!seekMode || battleSeekPoints.containsKey(resumeFile)) && canResume();
		Path current = activeChannel == null ? null : activeChannel.getLoaded();
		Path track;
		int eligible = 0;
		if (seekMode) {
			track = resume ? resumeFile : library.pickSeek(battleSeekPoints);
		} else {
			int regular = library.eligibleRegularCount();
			int heavy = library.eligibleHeavyCount();
			boolean both = phase == Phase.REGULAR && regularUsesBothPool;
			boolean heavyPool = phase == Phase.HEAVY ? heavy > 0 : regular == 0 && heavy > 0;
			eligible = both ? regular + heavy : (heavyPool ? heavy : regular);
			if (resume) track = resumeFile;
			else if (both) track = library.pickBoth();
			else track = heavyPool ? library.pickHeavy(current) : library.pickRegular(current);
		}
		if (track == null) {
			if (seekMode && !emptySeekNoticeShown) {
				emptySeekNoticeShown = true;
				showProblem(player, "No playable Seek Mode songs. In Songs, set Heavy starts at and a positive "
						+ "Frequency for an Ogg Vorbis track.");
			}
			nextTrackAttemptTick = clientTick + LIBRARY_RETRY_TICKS;
			return;
		}
		if (track.equals(current) && activeChannel.isReady() && (resume || activeChannel.getTargetGain() > 0f)) {
			// A returning fight or a heavy fallback can keep this voice and frame.
			activateTrack(activeChannel);
			return;
		}

		long frame = resume ? (resumeChannel == null ? resumeFrame : resumeChannel.getPlaybackFrame()) : -1L;
		MusicChannel next = activeChannel == regularChannel ? heavyChannel : regularChannel;
		// Save the old fade's final cursor before reusing that channel.
		if (next == resumeChannel) {
			next.hardStop();
			finishResumePoint();
		}
		next.setTrackGain(library.effectiveVolumeFor(track));
		boolean started = seekMode
				? next.startSeek(track, battleSeekPoints.get(track), phase == Phase.HEAVY, frame)
				: next.start(track, eligible <= 1, frame, library.startSecondsFor(track));
		if (started) {
			pendingChannel = next;
		} else {
			reportPlaybackFailure(player, track, false);
		}
	}

	private void reportPlaybackFailure(LocalPlayer player, Path track, boolean invalidSeekPoint) {
		if (battleSeekPoints != null) {
			battleSeekPoints.remove(track);
			if (track != null && track.equals(resumeFile)) clearResumePoint();
		} else {
			delayAfterFailure(track);
		}
		if (track == null || clientTick < nextProblemNoticeTick) return;
		nextProblemNoticeTick = clientTick + PROBLEM_NOTICE_TICKS;
		String file = track.getFileName().toString();
		if (invalidSeekPoint) {
			showProblem(player, file + " has an invalid Heavy starts at timestamp. Use a point inside the song.");
		} else {
			showProblem(player, "Could not play " + file + ". Check that it is Ogg Vorbis and see the game log.");
		}
	}

	private void showProblem(LocalPlayer player, String message) {
		String text = "[Battle Music] " + message;
		//? if >=26.1 {
		/*player.sendSystemMessage(Component.literal(text));
		*///?} else if >=1.19 {
		player.displayClientMessage(Component.literal(text), false);
		//?} else {
		/*player.displayClientMessage(new TextComponent(text), false);
		*///?}
	}

	private void delayAfterFailure(Path track) {
		long retryTick = clientTick + (MusicLibrary.isPlayable(track) ? PLAYBACK_RETRY_TICKS : 0L);
		nextTrackAttemptTick = Math.max(nextTrackAttemptTick, retryTick);
	}

	private void activateTrack(MusicChannel next) {
		double fadeIn = continuingPlaylist ? Math.min(0.25, config.fadeInDurationSeconds) : config.fadeInDurationSeconds;
		if (activeChannel != null && activeChannel != next) {
			boolean sameTrack = next.getLoaded().equals(activeChannel.getLoaded());
			boolean escalating = phase == Phase.HEAVY && playingPhase == Phase.REGULAR
					&& activeChannel.isAudible() && activeChannel.getTargetGain() > 0f;
			double fadeOut = sameTrack ? 0.0 : 0.25;
			if (escalating && !sameTrack) {
				fadeOut = config.heavyCrossfadeSeconds;
				fadeIn = fadeOut;
			}
			activeChannel.fadeTo(0f, fadeOut, true);
		}
		next.fadeTo(1f, fadeIn, false);
		activeChannel = next;
		playingPhase = phase;
		continuingPlaylist = false;
		clearResumePoint();
		if (battleSeekPoints != null) emptySeekNoticeShown = false;

		showLastHeartIfPending();
	}

	private void showLastHeartIfPending() {
		if (lastHeartPending && phase == Phase.HEAVY) {
			lastHeartPending = false;
			LastHeartFeature feature = BattleMusicClient.lastHeart();
			if (feature != null) feature.onHeavyFromLowHp();
		}
	}

	private void cancelPendingStart() {
		if (pendingChannel != null) {
			pendingChannel.hardStop();
			pendingChannel = null;
		}
	}

	private void beginFadeOut(boolean immediate) {
		cancelPendingStart();
		clearResumePoint();
		if (!immediate && config.battleResumeEnabled && activeChannel != null && activeChannel.isReady()) {
			resumeChannel = activeChannel;
			resumeFile = activeChannel.getLoaded();
			resumePhase = playingPhase;
			resumeStampNanos = System.nanoTime();
			resumeSeekSeconds = activeChannel.getSeekSeconds();
			resumeFileVersion = activeChannel.getFileVersion();
		}

		double duration = immediate ? 0.2 : config.fadeOutDurationSeconds;
		regularChannel.fadeTo(0f, duration, true);
		heavyChannel.fadeTo(0f, duration, true);
		phase = Phase.IDLE;
		battleActive = false;
		battleSeekPoints = null;
		lastHeartPending = false;
		graceSecondsLeft = 0.0;
		aggro.clear();
	}

	private boolean canResume() {
		if (!config.battleResumeEnabled || resumeFile == null || config.seekMode != (resumeSeekSeconds != null)) {
			return false;
		}
		return (resumeChannel != null ? resumeChannel.isReady() : resumeFrame >= 0L)
				&& (System.nanoTime() - resumeStampNanos) / 1_000_000_000.0 <= config.resumeWithinSeconds
				&& library.isEligible(resumeFile) && Files.isReadable(resumeFile)
				&& (resumeSeekSeconds == null || (resumeSeekSeconds.equals(library.seekSecondsFor(resumeFile))
						&& MusicLibrary.isSameFileVersion(resumeFile, resumeFileVersion)));
	}

	private void finishResumePoint() {
		if (resumeChannel != null && resumeChannel.isFinished()) {
			resumeFrame = resumeChannel.getPlaybackFrame();
			resumeChannel = null;
		}
	}

	private void clearResumePoint() {
		resumeChannel = null;
		resumeFile = null;
		resumeFrame = -1L;
		resumeStampNanos = 0L;
		resumePhase = Phase.IDLE;
		resumeSeekSeconds = null;
		resumeFileVersion = null;
	}

	private void tickChannels(double dt) {
		regularChannel.update(dt);
		heavyChannel.update(dt);
		finishResumePoint();
	}

	// once-per-second status snapshot, gated by config.debug
	private void logStatusThrottled(double dt, LocalPlayer player, int count, boolean boss, boolean qualifies, boolean playerCombatHot) {
		debugAccum += dt;
		if (debugAccum < 1.0) return;
		debugAccum = 0.0;
		BattleMusicClient.debug(
				"status: phase={} active={} playingPhase={} | aggro={}/{} signals={} inRange={} boss={} qualifies={} "
						+ "| pvpDmg={}/{}HP combatHot={} combatLeft={}s | hp={} grace={}s | regGain={} heavyGain={}",
				phase, battleActive, playingPhase,
				count, config.aggroMobCount, aggro.getLastAggroSignalCount(), aggro.getLastInRangeCount(),
				boss, qualifies,
				String.format(java.util.Locale.ROOT, "%.1f", damage.getRecentDamageHp()),
				String.format(java.util.Locale.ROOT, "%.1f", config.playerDamageThresholdHp),
				playerCombatHot,
				String.format(java.util.Locale.ROOT, "%.1f", playerCombatSecondsLeft),
				String.format(java.util.Locale.ROOT, "%.1f", player.getHealth()),
				String.format(java.util.Locale.ROOT, "%.1f", graceSecondsLeft),
				String.format(java.util.Locale.ROOT, "%.2f", regularChannel.getCurrentGain()),
				String.format(java.util.Locale.ROOT, "%.2f", heavyChannel.getCurrentGain()));
	}

	private double computeDeltaSeconds() {
		long now = System.nanoTime();
		if (lastTickNanos == 0L) {
			lastTickNanos = now;
			return 1.0 / 20.0;
		}
		double dt = (now - lastTickNanos) / 1_000_000_000.0;
		lastTickNanos = now;
		// clamp huge jumps after a freeze/GC pause
		return Math.max(0.0, Math.min(0.25, dt));
	}

	private void clearCombat() {
		regularChannel.hardStop();
		heavyChannel.hardStop();
		activeChannel = null;
		pendingChannel = null;
		phase = Phase.IDLE;
		playingPhase = Phase.IDLE;
		battleActive = false;
		battleSeekPoints = null;
		graceSecondsLeft = 0.0;
		battleHeldByMobsOrBoss = false;
		playerCombatSecondsLeft = 0.0;
		playerCombatWasHot = false;
		deathHoldSecondsLeft = 0.0;
		playerWasDead = false;
		regularUsesBothPool = false;
		pvpPoolBattle = false;
		continuingPlaylist = false;
		lastHeartPending = false;
		nextTrackAttemptTick = 0L;
		clearResumePoint();
		aggro.clear();
		damage.clear();
		bosses.clear();
	}

	public void reset() {
		clearCombat();
		lastPlayer = null;
		lastWorld = null;
		lastTickNanos = 0L;
	}

	// re-read config-derived state (settings screen saved)
	public void onConfigChanged() {
		bosses.refreshExtraIds();
		nextTrackAttemptTick = clientTick;
		if (!battleActive) emptySeekNoticeShown = false;
		// folder/song volumes from the Songs tab apply to whatever is already
		// playing, so the tab feels live (gain is baked per audio chunk, so
		// this takes effect within ~0.1s)
		Path reg = regularChannel.getLoaded();
		if (reg != null) regularChannel.setTrackGain(library.effectiveVolumeFor(reg));
		Path hvy = heavyChannel.getLoaded();
		if (hvy != null) heavyChannel.setTrackGain(library.effectiveVolumeFor(hvy));
	}
}

// easter egg
