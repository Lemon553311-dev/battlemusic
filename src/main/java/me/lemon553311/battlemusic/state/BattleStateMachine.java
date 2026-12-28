package me.lemon553311.battlemusic.state;

import me.lemon553311.battlemusic.BattleMusicClient;
import me.lemon553311.battlemusic.chat.ChatWarnings;
import me.lemon553311.battlemusic.chat.ChatWarnings.Problem;
import me.lemon553311.battlemusic.audio.AudioEngine;
import me.lemon553311.battlemusic.audio.MusicChannel;
import me.lemon553311.battlemusic.audio.MusicLibrary;
import me.lemon553311.battlemusic.config.BattleMusicConfig;
import me.lemon553311.battlemusic.config.BattleMusicConfig.PvpMusicPool;
import me.lemon553311.battlemusic.detection.AggroTracker;
import me.lemon553311.battlemusic.detection.BossDetector;
import me.lemon553311.battlemusic.detection.PlayerDamageTracker;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;
import java.util.function.LongSupplier;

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
	private enum Phase { IDLE, REGULAR, HEAVY, PVP }

	private static final long LIBRARY_RETRY_TICKS = 20L;
	private static final long PLAYBACK_RETRY_TICKS = 40L;
	private static final double DEATH_HOLD_MAX_SECONDS = 15.0;
	private static final double VANILLA_MUTE_FADE_SECONDS = 1.0;

	private final BattleMusicConfig config;
	private final AudioEngine engine;
	private final ChatWarnings chatWarnings;
	private final MusicLibrary library;
	private final AggroTracker aggro;
	private final BossDetector bosses;
	private final PlayerDamageTracker damage;

	private final MusicChannel regularChannel;
	private final MusicChannel heavyChannel;
	private final LongSupplier nanoTime;

	// The battle phase controls track selection. The active channel can
	// keep playing while a replacement opens on the other channel.
	private Phase phase = Phase.IDLE;
	private Phase playingPhase = Phase.IDLE;
	private MusicChannel activeChannel;
	private MusicChannel pendingChannel;
	private boolean continuingPlaylist;
	private long nextTrackAttemptTick;
	// Null in Heavy Playlist mode. An encounter keeps its original seek points.
	private Map<Path, Double> battleSeekPoints;

	private ClientLevel lastWorld;
	private LocalPlayer lastPlayer;
	private boolean battleActive;
	private boolean wasEnabled;
	private double graceSecondsLeft;
	private boolean battleHeldByMobsOrBoss;
	private double playerCombatSecondsLeft;
	private boolean playerCombatWasHot;
	private boolean playerWasDead;
	private double deathHoldSecondsLeft;
	// A duel can temporarily take over a Heavy mob battle. Keep its latch
	// independently of the voice currently playing.
	private boolean mobHeavy;
	private PvpMusicPool pvpPool;
	private PvpMusicPool resumePool;

	private MusicChannel resumeChannel;
	private Path resumeFile;
	private long resumeFrame = -1L;
	// A recent mob fight can restart even if its song ended during the fade.
	private boolean mobResumeWindow;
	private double resumeElapsedSeconds;
	private Phase resumePhase = Phase.IDLE;
	private Double resumeSeekSeconds;
	private BasicFileAttributes resumeFileVersion;

	private volatile float vanillaMusicGain = 1f;
	private volatile boolean vanillaMusicSuppressed;

	private long lastTickNanos = 0L;
	private double debugAccum = 0.0;
	// count ticks independently cuz time can stop apparently on servers
	// why is this even a thing
	private long clientTick = 0L;

	public BattleStateMachine(BattleMusicConfig config, AudioEngine engine, MusicLibrary library, ChatWarnings chatWarnings) {
		this(config, engine, library, chatWarnings, System::nanoTime,
				new MusicChannel(engine, "regular"), new MusicChannel(engine, "heavy"));
	}

	BattleStateMachine(BattleMusicConfig config, AudioEngine engine, MusicLibrary library,
			ChatWarnings chatWarnings, LongSupplier nanoTime, MusicChannel regularChannel, MusicChannel heavyChannel) {
		this.config = config;
		this.chatWarnings = chatWarnings;
		this.engine = engine;
		this.library = library;
		this.aggro = new AggroTracker(config);
		this.bosses = new BossDetector(config);
		this.damage = new PlayerDamageTracker(config);
		this.nanoTime = nanoTime;
		this.regularChannel = regularChannel;
		this.heavyChannel = heavyChannel;
	}

	public void onClientTick(LocalPlayer player, ClientLevel world, boolean clientPaused, float musicVolume) {
		double dt = computeDeltaSeconds();

		if (!engine.isReady()) return;

		regularChannel.setOutputVolume(musicVolume);
		heavyChannel.setOutputVolume(musicVolume);
		if (lastPlayer != player || lastWorld != world) {
			if (lastPlayer != null || lastWorld != null) clearCombat();
			lastPlayer = player;
			lastWorld = world;
		}

		boolean paused = config.enabled && player != null && world != null && clientPaused;
		regularChannel.setPaused(paused);
		heavyChannel.setPaused(paused);
		if (wasEnabled && !config.enabled) {
			// A finished encounter can still own a fading voice and a resume point.
			beginFadeOut(true);
			bosses.clear();
			playerWasDead = false;
		}
		wasEnabled = config.enabled;
		if (!config.enabled || player == null || world == null) {
			playerCombatSecondsLeft = 0.0;
			playerCombatWasHot = false;
			damage.clear();
			tickChannels(dt);
			updateVanillaMusic(dt);
			return;
		}
		if (paused) return;
		// Use the same unpaused clock as fades and the PvP timeout.
		if (mobResumeWindow || resumeFile != null) resumeElapsedSeconds += dt;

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
			updateVanillaMusic(dt);
			return;
		}
		if (playerWasDead) {
			clearCombat();
			updateVanillaMusic(dt);
			return;
		}

		// Advance our own tick clock once per evaluated tick (see field doc).
		clientTick++;
		finishResumePoint();

		aggro.update(player, world, clientTick);
		int count = aggro.getAggroCount();
		boolean boss = bosses.anyBossNearby(player, world, clientTick);

		// A burst of damage from another player can start a battle using the
		// configured PvP pool. The timer refreshes on every player hit so a
		// long fight never cuts out; only player damage re-arms it (fall/lava after a
		// duel must not keep pvp music alive with nobody around).
		damage.update(player, world, clientTick);
		if (!config.playerDamageTriggerEnabled) {
			playerCombatSecondsLeft = 0.0;
		} else if (damage.consumeCombatRefresh(clientTick, playerCombatSecondsLeft > 0.0)) {
			playerCombatSecondsLeft = config.playerCombatTimeoutSeconds;
		} else {
			playerCombatSecondsLeft = Math.max(0.0, playerCombatSecondsLeft - dt);
		}
		boolean playerCombatHot = playerCombatSecondsLeft > 0.0;
		if (config.debug && playerCombatHot && !playerCombatWasHot) {
			BattleMusicClient.debug("PVP TRIGGER: taken={} HP, dealt={} HP within {}s (pool={}, combat timeout {}s)",
					String.format(java.util.Locale.ROOT, "%.1f", damage.getRecentDamageHp()),
					String.format(java.util.Locale.ROOT, "%.1f", damage.getRecentDealtDamageHp()),
					config.playerDamageWindowSeconds, config.playerCombatMusicPool, config.playerCombatTimeoutSeconds);
		}
		playerCombatWasHot = playerCombatHot;

		// inside the resume window the bar to re-start drops to resumeAggroMobCount
		// ("adrenaline keeps going"); cold starts still need the full count
		int mobThreshold = config.aggroMobCount;
		if (!battleActive && mobResumeWindow && inResumeWindow()) {
			mobThreshold = Math.min(mobThreshold, config.resumeAggroMobCount);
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
				updateBattle(player, boss, playerCombatHot, count);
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

		if (battleActive) tickPlayback();
		tickChannels(dt);
		updateVanillaMusic(dt);
	}

	private void updateVanillaMusic(double dt) {
		boolean suppress = regularChannel.hasActiveTrack() || heavyChannel.hasActiveTrack();
		vanillaMusicSuppressed = suppress;
		float step = (float) (dt / VANILLA_MUTE_FADE_SECONDS);
		if (suppress) {
			vanillaMusicGain = Math.max(0f, vanillaMusicGain - step);
		} else if (vanillaMusicGain < 1f) {
			vanillaMusicGain = Math.min(1f, vanillaMusicGain + step);
		}
	}

	public float getVanillaMusicGain() {
		return vanillaMusicGain;
	}

	public boolean shouldHoldVanillaMusic() {
		return vanillaMusicSuppressed || vanillaMusicGain < 1f;
	}

	private void startBattle(LocalPlayer player, boolean boss, boolean playerCombatHot, int count) {
		library.rescanIfChanged();
		battleActive = true;
		graceSecondsLeft = 0.0;
		battleHeldByMobsOrBoss = count > 0 || boss;
		boolean forcedHeavy = boss || count >= config.heavyAggroMobCount;
		boolean lowHp = player.getHealth() <= config.heavyHealthThreshold;
		boolean resumeHeavy = resumePhase == Phase.HEAVY && canResume();
		mobHeavy = forcedHeavy || (!playerCombatHot && (lowHp || resumeHeavy));
		if (playerCombatHot && !forcedHeavy) selectPlayback(Phase.PVP);
		else selectPlayback(mobHeavy ? Phase.HEAVY : Phase.REGULAR);
		if (lowHp && !forcedHeavy && !playerCombatHot) BattleMusicClient.onHeavyFromLowHp();

		BattleMusicClient.debug("BATTLE START (phase={}, boss={}, hp={}, pvp={}, mobs={})",
				phase, boss, player.getHealth(), playerCombatHot, count);
	}

	private void updateBattle(LocalPlayer player, boolean boss, boolean playerCombatHot, int count) {
		boolean forcedHeavy = boss || count >= config.heavyAggroMobCount;
		if (playerCombatHot && !forcedHeavy) {
			selectPlayback(Phase.PVP);
			return;
		}
		if (forcedHeavy) mobHeavy = true;
		if (!mobHeavy && player.getHealth() <= config.heavyHealthThreshold) {
			mobHeavy = true;
			BattleMusicClient.onHeavyFromLowHp();
		}
		selectPlayback(mobHeavy ? Phase.HEAVY : Phase.REGULAR);
	}

	private void selectPlayback(Phase next) {
		if (phase == next) return;
		// Regular -> Heavy keeps its frozen split points and pending decoder.
		// Crossing the PvP boundary must reopen even the same file as a full song.
		if (phase == Phase.IDLE || phase == Phase.PVP || next == Phase.PVP) {
			battleSeekPoints = next != Phase.PVP && config.seekMode ? library.seekPoints() : null;
			pvpPool = next == Phase.PVP ? config.playerCombatMusicPool : null;
			cancelPendingStart();
		} else if (battleSeekPoints == null) {
			cancelPendingStart();
		}
		phase = next;
		nextTrackAttemptTick = clientTick;
		continuingPlaylist = false;
	}

	private void tickPlayback() {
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
			reportPlaybackFailure(pendingChannel.getLoaded(), pendingChannel);
			cancelPendingStart();
		}

		if (activeChannel != null && activeChannel.isFinished()) {
			continuingPlaylist = activeChannel.completedNaturally() && playingPhase == phase;
			if (!continuingPlaylist && (seekMode || playingPhase == phase) && activeChannel.getTargetGain() > 0f
					&& activeChannel.getLoaded() != null) {
				reportPlaybackFailure(activeChannel.getLoaded(), activeChannel);
			}
			activeChannel = null;
		}
		if (seekMode && activeChannel != null && activeChannel.getTargetGain() > 0f
				&& playingPhase == Phase.REGULAR && phase == Phase.HEAVY && activeChannel.jumpToHeavy()) {
			playingPhase = Phase.HEAVY;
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
			boolean both = phase == Phase.PVP && pvpPool == PvpMusicPool.BOTH;
			boolean preferHeavy = phase == Phase.HEAVY || (phase == Phase.PVP && pvpPool == PvpMusicPool.HEAVY);
			boolean heavyPool = heavy > 0 && (preferHeavy || regular == 0);
			eligible = both ? regular + heavy : (heavyPool ? heavy : regular);
			if (resume) track = resumeFile;
			else if (both) track = library.pickBoth();
			else {
				// A non-looping song can reach its end before the fade completes.
				Path avoid = current == null && mobResumeWindow && inResumeWindow() ? resumeFile : current;
				track = heavyPool ? library.pickHeavy(avoid) : library.pickRegular(avoid);
			}
		}
		if (track == null) {
			// An empty Seek pool after a duel must not keep the PvP track looping.
			if (activeChannel != null && playingPhase == Phase.PVP && phase != Phase.PVP
					&& activeChannel.getTargetGain() > 0f) {
				activeChannel.fadeTo(0f, config.fadeOutDurationSeconds, true);
			}
			chatWarnings.checkLibrary(seekMode);
			nextTrackAttemptTick = clientTick + LIBRARY_RETRY_TICKS;
			return;
		}
		if (track.equals(current) && activeChannel.isReady()
				&& seekMode == (activeChannel.getSeekSeconds() != null)
				&& (resume || activeChannel.getTargetGain() > 0f)) {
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
			reportPlaybackFailure(track, null);
		}
	}

	private void reportPlaybackFailure(Path track, MusicChannel failed) {
		boolean invalidSeekPoint = failed != null && failed.hasInvalidSeekPoint();
		boolean playable = MusicLibrary.isPlayable(track);
		if (battleSeekPoints != null && (invalidSeekPoint || !playable || Files.notExists(track))) {
			battleSeekPoints.remove(track);
			if (track != null && track.equals(resumeFile)) clearResumePoint();
		} else {
			delayAfterFailure(track);
		}
		if (failed != null && failed.hasOutputFailure()) {
			chatWarnings.report(Problem.AUDIO, null);
			return;
		}
		// ChatWarnings deduplicates per file. A rejected track may never be retried.
		if (track == null) return;
		chatWarnings.report(invalidSeekPoint ? Problem.BAD_SEEK
				: playable ? Problem.PLAYBACK : Problem.BAD_TRACK, track);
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
		mobResumeWindow = !immediate && config.battleResumeEnabled
				&& (phase == Phase.REGULAR || phase == Phase.HEAVY);
		if (!immediate && config.battleResumeEnabled && activeChannel != null && activeChannel.isReady()) {
			resumeChannel = activeChannel;
			resumeFile = activeChannel.getLoaded();
			resumePhase = playingPhase;
			resumePool = pvpPool;
			resumeSeekSeconds = activeChannel.getSeekSeconds();
			resumeFileVersion = activeChannel.getFileVersion();
		}

		double duration = immediate ? 0.2 : config.fadeOutDurationSeconds;
		regularChannel.fadeTo(0f, duration, true);
		heavyChannel.fadeTo(0f, duration, true);
		phase = Phase.IDLE;
		battleActive = false;
		battleSeekPoints = null;
		graceSecondsLeft = 0.0;
		aggro.clear();
	}

	private boolean inResumeWindow() {
		return config.battleResumeEnabled && resumeElapsedSeconds <= config.resumeWithinSeconds;
	}

	private boolean canResume() {
		if (!inResumeWindow() || resumeFile == null) return false;
		if (resumePhase == Phase.PVP) {
			if (phase != Phase.PVP || resumePool != pvpPool) return false;
		} else if (config.seekMode != (resumeSeekSeconds != null)) {
			return false;
		}
		return (resumeChannel != null ? resumeChannel.isReady() : resumeFrame >= 0L)
				&& library.isEligible(resumeFile) && Files.isReadable(resumeFile)
				&& (resumeSeekSeconds == null || resumeSeekSeconds.equals(library.seekSecondsFor(resumeFile)))
				&& MusicLibrary.isSameFileVersion(resumeFile, resumeFileVersion);
	}

	private void finishResumePoint() {
		if (resumeChannel != null && resumeChannel.isFinished()) {
			resumeFrame = resumeChannel.getPlaybackFrame();
			resumeChannel = null;
		}
	}

	private void clearResumePoint() {
		mobResumeWindow = false;
		resumeChannel = null;
		resumeFile = null;
		resumeFrame = -1L;
		resumeElapsedSeconds = 0.0;
		resumePhase = Phase.IDLE;
		resumeSeekSeconds = null;
		resumePool = null;
		resumeFileVersion = null;
	}

	private void tickChannels(double dt) {
		regularChannel.update(dt);
		heavyChannel.update(dt);
		finishResumePoint();
	}

	// once-per-second status snapshot, gated by config.debug
	private void logStatusThrottled(double dt, LocalPlayer player, int count, boolean boss, boolean qualifies, boolean playerCombatHot) {
		if (!config.debug) return;
		debugAccum += dt;
		if (debugAccum < 1.0) return;
		debugAccum = 0.0;
		BattleMusicClient.debug(
				"status: phase={} active={} playingPhase={} | aggro={}/{} signals={} inRange={} boss={} qualifies={} "
						+ "| pvpTaken={}HP pvpDealt={}HP thresh={}HP combatHot={} combatLeft={}s | hp={} grace={}s | regGain={} heavyGain={}",
				phase, battleActive, playingPhase,
				count, config.aggroMobCount, aggro.getLastAggroSignalCount(), aggro.getLastInRangeCount(),
				boss, qualifies,
				String.format(java.util.Locale.ROOT, "%.1f", damage.getRecentDamageHp()),
				String.format(java.util.Locale.ROOT, "%.1f", damage.getRecentDealtDamageHp()),
				String.format(java.util.Locale.ROOT, "%.1f", config.playerDamageThresholdHp),
				playerCombatHot,
				String.format(java.util.Locale.ROOT, "%.1f", playerCombatSecondsLeft),
				String.format(java.util.Locale.ROOT, "%.1f", player.getHealth()),
				String.format(java.util.Locale.ROOT, "%.1f", graceSecondsLeft),
				String.format(java.util.Locale.ROOT, "%.2f", regularChannel.getCurrentGain()),
				String.format(java.util.Locale.ROOT, "%.2f", heavyChannel.getCurrentGain()));
	}

	public void onLocalAttack(LocalPlayer attacker, net.minecraft.world.entity.Entity target) {
		damage.onLocalAttack(attacker, target, clientTick);
	}

	public void onConfirmedDamageEvent(LocalPlayer self, net.minecraft.world.entity.Entity victim,
			net.minecraft.world.entity.Entity sourceCause) {
		damage.onConfirmedDamageEvent(self, victim, sourceCause, clientTick);
	}

	private double computeDeltaSeconds() {
		long now = nanoTime.getAsLong();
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
		pvpPool = null;
		continuingPlaylist = false;
		nextTrackAttemptTick = 0L;
		clearResumePoint();
		aggro.clear();
		damage.clear();
		bosses.clear();
	}

	public void reset() {
		clearCombat();
		vanillaMusicSuppressed = false;
		vanillaMusicGain = 1f;
		lastPlayer = null;
		lastWorld = null;
		lastTickNanos = 0L;
	}

	// re-read config-derived state (settings screen saved)
	public void onConfigChanged() {
		bosses.refreshExtraIds();
		nextTrackAttemptTick = clientTick;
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
