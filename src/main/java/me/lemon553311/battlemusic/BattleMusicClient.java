package me.lemon553311.battlemusic;

import me.lemon553311.battlemusic.audio.AudioEngine;
import me.lemon553311.battlemusic.audio.MusicLibrary;
import me.lemon553311.battlemusic.audio.VanillaMusicRefresh;
import me.lemon553311.battlemusic.chat.ChatWarnings;
import me.lemon553311.battlemusic.chat.ClientChat;
import me.lemon553311.battlemusic.config.BattleMusicConfig;
import me.lemon553311.battlemusic.warning.WarningCues;
import me.lemon553311.battlemusic.platform.Platform;
import me.lemon553311.battlemusic.state.BattleStateMachine;

//? if fabric {
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
//?}

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.sounds.SoundSource;

//? if >=1.17 {
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
//?} else {
/*import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
*///?}

/**
 * Loader-neutral core + the Fabric client entrypoint. Fabric wires its events
 * to the static hooks below; BattleMusicForge / BattleMusicNeoForge do the
 * same for their loaders, so the bootstraps stay tiny.
 */
//? if fabric {
public class BattleMusicClient implements ClientModInitializer {
//?} else {
/*public class BattleMusicClient {
*///?}
	public static final String MOD_ID = "battlemusic";
	//? if >=1.17 {
	public static final Logger LOGGER = LoggerFactory.getLogger("BattleMusic");
	//?} else {
	/*public static final Logger LOGGER = LogManager.getLogger("BattleMusic");
	*///?}
	private static BattleMusicConfig config;
	private static AudioEngine audioEngine;
	private static MusicLibrary library;
	private static BattleStateMachine stateMachine;
	private static WarningCues warningCues;
	private static ChatWarnings chatWarnings;
	private static float lastAppliedVanillaMusicGain = 1f;

	//? if fabric {
	@Override
	public void onInitializeClient() {
		init();

		ClientLifecycleEvents.CLIENT_STARTED.register(client -> onClientStarted());
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> onClientStopping());
		ClientTickEvents.END_CLIENT_TICK.register(BattleMusicClient::onEndClientTick);

		// Stop music on leave
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> onDisconnect());
	}
	//?}

	// loader-neutral startup, called from every loader's entrypoint
	public static void init() {
		config = BattleMusicConfig.load();
		//dir regular/heavy battle
		library = new MusicLibrary(Platform.gameDir().resolve(MOD_ID));
		library.ensureFolders();
		library.rescan();
		chatWarnings = ClientChat.create(config, library);

        //audio engine
		audioEngine = new AudioEngine();
		stateMachine = new BattleStateMachine(config, audioEngine, library, chatWarnings);
		lastAppliedVanillaMusicGain = 1f;

		warningCues = new WarningCues(config, library.getRootFolder(), audioEngine);
		warningCues.init();

		LOGGER.info("Battle Music initialized. Music folder: {} ({} regular, {} heavy track(s) found)",
				library.getRootFolder(), library.regularCount(), library.heavyCount());
		LOGGER.info("Battle Music config: enabled={}, debug={}, aggroMobCount={}, detectionRadius={}, "
						+ "heavyHealthThreshold={}, bossRadius={}, requireLineOfSight={} | "
						+ "pvpTrigger={} (>={} HP from players in {}s, combatTimeout {}s)",
				config.enabled, config.debug, config.aggroMobCount, config.detectionRadius,
				config.heavyHealthThreshold, config.bossRadius, config.requireLineOfSight,
				config.playerDamageTriggerEnabled, config.playerDamageThresholdHp,
				config.playerDamageWindowSeconds, config.playerCombatTimeoutSeconds);
	}

	/** client started -> bring up the audio engine */
	public static void onClientStarted() {
		if (audioEngine != null) audioEngine.init();
	}

	/** shutting down -> stop music, release resources */
	public static void onClientStopping() {
		if (warningCues != null) warningCues.reset();
		if (stateMachine != null) stateMachine.reset();
		if (audioEngine != null) audioEngine.shutdown();
	}

	/** every client tick -> drive the state machine */
	public static void onEndClientTick(Minecraft client) {
		if (stateMachine == null) return;
		// A logout callback can reset playback before Minecraft clears the old
		// player and level. A tick in that gap must not start another battle.
		ClientPacketListener packetListener = client.getConnection();
		boolean connected = packetListener != null && packetListener.getConnection().isConnected();
		float musicVolume = client.options.getSoundSourceVolume(SoundSource.MASTER)
				* client.options.getSoundSourceVolume(SoundSource.MUSIC);
		chatWarnings.tick(connected && client.player != null && client.level != null, audioEngine.initFailed());
		warningCues.onClientTick(client, connected);
		stateMachine.onClientTick(connected ? client.player : null, connected ? client.level : null,
				client.isPaused(), musicVolume);
		applyVanillaMusicGain(client);
		warningCues.finishClientTick(client);
	}

	private static void applyVanillaMusicGain(Minecraft client) {
		float gain = vanillaMusicGain();
		if (gain == lastAppliedVanillaMusicGain) return;
		lastAppliedVanillaMusicGain = gain;
		if (client.getSoundManager() != null) {
			((VanillaMusicRefresh) client.getSoundManager()).battlemusic$refreshVanillaMusicVolume();
		}
	}

	/** left a world/server -> stop the music */
	public static void onDisconnect() {
		if (warningCues != null) warningCues.reset();
		if (stateMachine != null) stateMachine.reset();
	}


	//DEBUGG
	public static void debug(String format, Object... args) {
		BattleMusicConfig c = config;
		if (c != null && c.debug) {
			LOGGER.info("[battlemusic DEBUG] " + format, args);
		}
	}

	public static BattleMusicConfig config() {
		return config;
	}

	public static MusicLibrary library() {
		return library;
	}

	public static BattleStateMachine stateMachine() {
		return stateMachine;
	}

	public static float vanillaMusicGain() {
		BattleStateMachine sm = stateMachine;
		return sm == null ? 1f : sm.getVanillaMusicGain();
	}

	public static boolean shouldHoldVanillaMusic() {
		BattleStateMachine sm = stateMachine;
		return sm != null && sm.shouldHoldVanillaMusic();
	}

	public static void onTotemActivation(LocalPlayer player) {
		if (warningCues != null) warningCues.onTotemActivation(player);
	}

	public static void onLocalPlayerAttack(net.minecraft.world.entity.player.Player attacker,
			net.minecraft.world.entity.Entity target) {
		if (stateMachine != null && attacker instanceof LocalPlayer) {
			stateMachine.onLocalAttack((LocalPlayer) attacker, target);
		}
	}

	public static void onConfirmedDamageEvent(net.minecraft.world.entity.Entity victim,
			net.minecraft.world.entity.Entity sourceCause) {
		LocalPlayer player = Minecraft.getInstance().player;
		if (stateMachine != null && player != null) {
			stateMachine.onConfirmedDamageEvent(player, victim, sourceCause);
		}
	}

	public static void onHeavyFromLowHp() {
		if (warningCues != null) warningCues.onHeavyFromLowHp();
	}

	public static void onCueFailure(java.nio.file.Path file) {
		chatWarnings.report(ChatWarnings.Problem.CUE, file);
	}

	public static void onAudioFailure() {
		chatWarnings.report(ChatWarnings.Problem.AUDIO, null);
	}
}
