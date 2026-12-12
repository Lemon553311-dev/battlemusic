package me.lemon553311.battlemusic.config;

import me.lemon553311.battlemusic.BattleMusicClient;
import me.lemon553311.battlemusic.warning.WarningFiles;
import me.shedaniel.clothconfig2.api.ConfigBuilder;

import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import me.shedaniel.clothconfig2.api.AbstractConfigListEntry;
import me.lemon553311.battlemusic.audio.MusicChannel;
import me.lemon553311.battlemusic.audio.MusicLibrary;

import net.minecraft.client.gui.screens.Screen;
//? if >=1.19 {
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
//?} else {
/*import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextComponent;
*///?}
import net.minecraft.ChatFormatting;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * The Cloth Config settings screen, shared by all loaders. Only class-loaded
 * when the screen actually opens, so the mod runs fine without Cloth Config.
 */

public final class ClothConfigScreen {

	private ClothConfigScreen() {}

	// Component.literal is 1.19+, TextComponent before that
	//? if >=1.19 {
	private static MutableComponent txt(String s) {
		return Component.literal(s);
	}
	//?} else {
	/*private static MutableComponent txt(String s) {
		return new TextComponent(s);
	}
	*///?}

	/** Builds the settings screen; called lazily by each loader's config hook. */
	public static Screen build(Screen parent) {
		BattleMusicConfig cfg = BattleMusicClient.config();
		final BattleMusicConfig c = (cfg != null) ? cfg : new BattleMusicConfig();

		ConfigBuilder builder = ConfigBuilder.create()
				.setParentScreen(parent)
				.setTitle(txt("Battle Music"));

		// Persist + apply live the moment the player clicks Save.
		builder.setSavingRunnable(() -> {
			c.save(); // also clamps values into safe ranges
			if (BattleMusicClient.stateMachine() != null) {
				BattleMusicClient.stateMachine().onConfigChanged();
			}
			BattleMusicClient.debug("Config saved from ModMenu screen: enabled={}, "
					+ "aggroMobCount={}, detectionRadius={}, heavyHealthThreshold={}, bossRadius={}",
					c.enabled, c.aggroMobCount, c.detectionRadius,
					c.heavyHealthThreshold, c.bossRadius);
		});

		ConfigEntryBuilder eb = builder.entryBuilder();

		// General
		ConfigCategory general = builder.getOrCreateCategory(txt("General"));
		general.addEntry(eb.startBooleanToggle(txt("Enabled"), c.enabled)
				.setDefaultValue(true)
				.setTooltip(txt("Master on/off switch for the whole mod."))
				.setSaveConsumer(v -> c.enabled = v)
				.build());
		general.addEntry(eb.startBooleanToggle(txt("Debug logging"), c.debug)
				.setDefaultValue(false)
				.setTooltip(txt("Verbose [DBG] logging to the game log, for troubleshooting."))
				.setSaveConsumer(v -> c.debug = v)
				.build());

		// ---- Songs tab ----
		buildSongsCategory(builder, eb, c);
		buildWarningCategory(builder, eb, c);

		// Detection
		ConfigCategory detection = builder.getOrCreateCategory(txt("Detection"));
		detection.addEntry(eb.startIntSlider(txt("Detection radius (blocks)"),
						(int) Math.round(c.detectionRadius), 1, 128)
				.setDefaultValue(25)
				.setTooltip(txt("How far around you mobs are checked for aggro."))
				.setSaveConsumer(v -> c.detectionRadius = v)
				.build());
		detection.addEntry(eb.startIntSlider(txt("Aggroed mobs to start battle"),
						c.aggroMobCount, 1, 50)
				.setDefaultValue(5)
				.setTooltip(txt("How many mobs must be aggroed on you (within the radius) to start battle music."))
				.setSaveConsumer(v -> c.aggroMobCount = v)
				.build());
		detection.addEntry(eb.startIntSlider(txt("Head-aim tolerance (degrees)"),
						(int) Math.round(c.headAimToleranceDegrees), 1, 180)
				.setDefaultValue(60)
				.setTooltip(txt("How directly a mob must face you to count as aiming at you. Lower = stricter."))
				.setSaveConsumer(v -> c.headAimToleranceDegrees = v)
				.build());
		detection.addEntry(eb.startBooleanToggle(txt("Require line of sight"), c.requireLineOfSight)
				.setDefaultValue(true)
				.setTooltip(txt("Only count a mob if it has an unobstructed line of sight to you."))
				.setSaveConsumer(v -> c.requireLineOfSight = v)
				.build());
		detection.addEntry(eb.startDoubleField(txt("Aggro stickiness (seconds)"), c.aggroStickinessSeconds)
				.setDefaultValue(1.5)
				.setMin(0.0).setMax(30.0)
				.setTooltip(txt("How long a mob stays counted after its last aggro signal (anti-stutter)."))
				.setSaveConsumer(v -> c.aggroStickinessSeconds = v)
				.build());
		detection.addEntry(eb.startBooleanToggle(txt("Require active engagement"), c.requireActiveEngagement)
				.setDefaultValue(true)
				.setTooltip(txt("When on, mobs that just stand near you (stuck, out of reach, or only looking around) stop keeping the music going, it sustains only while mobs are actually approaching, circling, or attacking. Turn off for the old behavior, where any nearby hostile facing you keeps it alive."))
				.setSaveConsumer(v -> c.requireActiveEngagement = v)
				.build());
		detection.addEntry(eb.startBooleanToggle(txt("Count attacking neutral mobs"), c.includeAttackingNeutrals)
				.setDefaultValue(true)
				.setTooltip(txt("When on, normally-neutral mobs (wolves, iron golems, etc.) that are actively attacking you count toward a battle too. Detected from their actual attacks, so a calm animal nearby never triggers it."))
				.setSaveConsumer(v -> c.includeAttackingNeutrals = v)
				.build());
		detection.addEntry(eb.startBooleanToggle(txt("Ranged attacks count as engagement"), c.rangedAttacksCountAsEngagement)
				.setDefaultValue(true)
				.setTooltip(txt("When on, a mob shooting projectiles at you (skeleton, drowned, etc.) stays engaged even while standing still, so a perched archer keeps the music going. Only matters when Require active engagement is on."))
				.setSaveConsumer(v -> c.rangedAttacksCountAsEngagement = v)
				.build());
		detection.addEntry(eb.startBooleanToggle(txt("Engagement requires approach"), c.engagementRequiresClosing)
				.setDefaultValue(true)
				.setTooltip(txt("When on, only mobs genuinely closing in count as moving; a mob fidgeting or pacing at a steady distance (e.g. stuck below a tree you climbed) no longer keeps the music alive. Only matters when Require active engagement is on."))
				.setSaveConsumer(v -> c.engagementRequiresClosing = v)
				.build());
		detection.addEntry(eb.startBooleanToggle(txt("Check vertical aim"), c.headAimChecksPitch)
				.setDefaultValue(true)
				.setTooltip(txt("When on, a mob that can only crane near-straight up or down at you (you're on a pillar or up a tree it can't reach) is not counted as looking at you."))
				.setSaveConsumer(v -> c.headAimChecksPitch = v)
				.build());

		// Heavy battle
		ConfigCategory heavy = builder.getOrCreateCategory(txt("Heavy Battle"));
		heavy.addEntry(eb.startIntSlider(txt("Heavy HP threshold"),
						(int) Math.round(c.heavyHealthThreshold), 0, 40)
				.setDefaultValue(6)
				.setTextGetter(v -> txt(v + " HP (" + (v / 2.0) + " hearts)"))
				.setTooltip(txt("At or below this health, the music switches to heavy battle. 2 HP = 1 heart, so 6 HP = 3 hearts."))
				.setSaveConsumer(v -> c.heavyHealthThreshold = v)
				.build());
		heavy.addEntry(eb.startIntSlider(txt("Aggroed mobs to force heavy"),
						c.heavyAggroMobCount, 1, 50)
				.setDefaultValue(15)
				.setTooltip(txt("When this many mobs (or more) are aggroed on you, the fight is heavy no matter your health, a big swarm is always intense. Set above 'Aggroed mobs to start battle' to require a real horde."))
				.setSaveConsumer(v -> c.heavyAggroMobCount = v)
				.build());
		heavy.addEntry(eb.startDoubleField(txt("Regular -> Heavy crossfade (seconds)"), c.heavyCrossfadeSeconds)
				.setDefaultValue(2.0).setMin(0.0).setMax(30.0)
				.setTooltip(txt("Heavy Playlist only. How long the regular and heavy tracks overlap "
						+ "when a battle escalates. 0 = instant switch."))
				.setSaveConsumer(v -> c.heavyCrossfadeSeconds = v)
				.build());

		// PvP combat trigger
		ConfigCategory playerCombat = builder.getOrCreateCategory(txt("PvP Combat"));
		playerCombat.addEntry(eb.startBooleanToggle(txt("PvP trigger enabled"), c.playerDamageTriggerEnabled)
				.setDefaultValue(true)
				.setTooltip(txt("When on, taking a burst of damage from ANOTHER PLAYER forces heavy battle (and can start one), even with no mobs around. Great for PvP."))
				.setSaveConsumer(v -> c.playerDamageTriggerEnabled = v)
				.build());
		playerCombat.addEntry(eb.startIntSlider(txt("PvP damage to trigger heavy"),
						(int) Math.round(c.playerDamageThresholdHp), 1, 40)
				.setDefaultValue(6)
				.setTextGetter(v -> txt(v + " HP (" + (v / 2.0) + " hearts)"))
				.setTooltip(txt("How much damage you must take from another player within the window to force heavy battle. 2 HP = 1 heart, so 6 HP = 3 hearts."))
				.setSaveConsumer(v -> c.playerDamageThresholdHp = v)
				.build());
		playerCombat.addEntry(eb.startDoubleField(txt("PvP damage window (seconds)"), c.playerDamageWindowSeconds)
				.setDefaultValue(5.0).setMin(0.5).setMax(60.0)
				.setTooltip(txt("Rolling window over which PvP damage you take is summed toward the trigger."))
				.setSaveConsumer(v -> c.playerDamageWindowSeconds = v)
				.build());
		playerCombat.addEntry(eb.startDoubleField(txt("Combat timeout (seconds)"), c.playerCombatTimeoutSeconds)
				.setDefaultValue(15.0).setMin(1.0).setMax(600.0)
				.setTooltip(txt("How long PvP music keeps playing after the last hit from another player. It refreshes on every hit, so an active fight never cuts out, and the music ends this many calm seconds after the fight. This is the MAIN control for how long PvP music lingers, lower it for a snappier stop."))
				.setSaveConsumer(v -> c.playerCombatTimeoutSeconds = v)
				.build());
		playerCombat.addEntry(eb.startEnumSelector(txt("PvP music pool"),
						BattleMusicConfig.PvpMusicPool.class,
						c.playerCombatMusicPool == null ? BattleMusicConfig.PvpMusicPool.HEAVY : c.playerCombatMusicPool)
				.setDefaultValue(BattleMusicConfig.PvpMusicPool.HEAVY)
				.setEnumNameProvider(v -> {
					BattleMusicConfig.PvpMusicPool p = (BattleMusicConfig.PvpMusicPool) v;
					switch (p) {
						case REGULAR: return txt("Regular Battle pool");
						case BOTH: return txt("Regular + Heavy pool");
						case HEAVY: return txt("Heavy Battle pool");
						default: return txt("Heavy Battle pool");
					}
				})
				.setTooltip(txt("Chooses the folder for a PvP start in Heavy Playlist mode. In Seek Mode, "
						+ "Heavy starts at the seek point. Regular and Both start in the Regular section. "
						+ "Bosses and swarms can still force Heavy. Low HP alone does not escalate a Regular or Both PvP start."))
				.setSaveConsumer(v -> c.playerCombatMusicPool = v)
				.build());

		// Bosses
		ConfigCategory boss = builder.getOrCreateCategory(txt("Bosses"));
		boss.addEntry(eb.startIntSlider(txt("Boss detection radius (blocks)"),
						(int) Math.round(c.bossRadius), 1, 256)
				.setDefaultValue(48)
				.setTooltip(txt("Detection radius used for bosses (Warden, Ender Dragon, Wither, etc.). Bosses force heavy battle."))
				.setSaveConsumer(v -> c.bossRadius = v)
				.build());
		boss.addEntry(eb.startStrList(txt("Extra boss entity IDs"), new ArrayList<>(c.extraBossIds))
				.setDefaultValue(new ArrayList<>())
				.setTooltip(txt("Extra boss entity ids beyond the built-ins, e.g. minecraft:elder_guardian."))
				.setSaveConsumer(v -> c.extraBossIds = new ArrayList<>(v))
				.build());
		boss.addEntry(eb.startBooleanToggle(txt("Treat sub-bosses as bosses"), c.includeMiniBosses)
				.setDefaultValue(true)
				.setTooltip(txt("When on, Elder Guardian, Ravager, Evoker and Piglin Brute count as bosses: any one nearby forces heavy battle using the boss radius."))
				.setSaveConsumer(v -> c.includeMiniBosses = v)
				.build());

		// Fades & timing
		ConfigCategory fades = builder.getOrCreateCategory(txt("Fades & Timing"));
		fades.addEntry(eb.startDoubleField(txt("Fade-out delay (seconds)"), c.fadeOutDelaySeconds)
				.setDefaultValue(7.0).setMin(0.0).setMax(600.0)
				.setTooltip(txt("How long after the last aggro leaves before the music begins fading out."))
				.setSaveConsumer(v -> c.fadeOutDelaySeconds = v)
				.build());
		fades.addEntry(eb.startDoubleField(txt("Fade-out duration (seconds)"), c.fadeOutDurationSeconds)
				.setDefaultValue(7.0).setMin(0.05).setMax(60.0)
				.setTooltip(txt("Length of the fade-out itself."))
				.setSaveConsumer(v -> c.fadeOutDurationSeconds = v)
				.build());
		fades.addEntry(eb.startDoubleField(txt("Fade-in duration (seconds)"), c.fadeInDurationSeconds)
				.setDefaultValue(3.0).setMin(0.0).setMax(60.0)
				.setTooltip(txt("Length of the fade-in when a battle starts."))
				.setSaveConsumer(v -> c.fadeInDurationSeconds = v)
				.build());

		// Battle resume ("continue the heat")
		ConfigCategory resume = builder.getOrCreateCategory(txt("Battle Resume"));
		resume.addEntry(eb.startBooleanToggle(txt("Resume enabled"), c.battleResumeEnabled)
				.setDefaultValue(true)
				.setTooltip(txt("When on, a battle that starts soon after the last one continues the track where it faded out, instead of restarting from the beginning."))
				.setSaveConsumer(v -> c.battleResumeEnabled = v)
				.build());
		resume.addEntry(eb.startDoubleField(txt("Resume window (seconds)"), c.resumeWithinSeconds)
				.setDefaultValue(30.0).setMin(0.0).setMax(600.0)
				.setTooltip(txt("If a new battle begins within this many seconds of the previous one ending, the track continues where it left off. After this window, a fresh track plays from the start."))
				.setSaveConsumer(v -> c.resumeWithinSeconds = v)
				.build());
		resume.addEntry(eb.startIntSlider(txt("Resume-window mobs to continue"),
						c.resumeAggroMobCount, 1, 50)
				.setDefaultValue(3)
				.setTooltip(txt("While inside the resume window, this many aggroed mobs is enough to re-start a battle, instead of the normal 'Aggroed mobs to start battle'. Lets the adrenaline keep going with fewer mobs right after a fight."))
				.setSaveConsumer(v -> c.resumeAggroMobCount = v)
				.build());

		return builder.build();
	}

	private static MutableComponent folderLink(String musicFolderPath, String label) {
		//? if >=1.21.5 {
		return txt(label).withStyle(s -> s
				.withColor(ChatFormatting.AQUA)
				.withUnderlined(true)
				.withClickEvent(new net.minecraft.network.chat.ClickEvent.OpenFile(new java.io.File(musicFolderPath))));
		//?} else {
		/*return txt(label).withStyle(s -> s
				.withColor(ChatFormatting.AQUA)
				.withUnderlined(true)
				.withClickEvent(new net.minecraft.network.chat.ClickEvent(
						net.minecraft.network.chat.ClickEvent.Action.OPEN_FILE, musicFolderPath)));
		*///?}
	}

	private static void buildWarningCategory(ConfigBuilder builder, ConfigEntryBuilder eb, BattleMusicConfig c) {
		ConfigCategory tab = builder.getOrCreateCategory(txt("Warning cues"));
		tab.addEntry(eb.startBooleanToggle(txt("Enable warning cues"), c.warningCuesEnabled)
				.setDefaultValue(false)
				.setTooltip(txt("Enable the selected image flashes and shared warning sound."))
				.setSaveConsumer(v -> c.warningCuesEnabled = v).build());

		tab.addEntry(eb.startTextDescription(txt("Replace the empty files directly in battlemusic. "
				+ "Keep the exact names below. Leave a file empty to skip it. Your changes apply on the next warning."))
				.build());
		MusicLibrary library = BattleMusicClient.library();
		if (library != null) {
			String folder = library.getRootFolder().toAbsolutePath().toString();
			tab.addEntry(eb.startTextDescription(folderLink(folder, "[ Open battlemusic folder ]")).build());
		}
		tab.addEntry(eb.startTextDescription(txt(WarningFiles.LOW_HP + "  •  Low HP image\n"
				+ WarningFiles.ONE_TOTEM + "  •  One totem left image\n"
				+ WarningFiles.SOUND + "  •  Shared Ogg Vorbis sound")
				.withStyle(s -> s.withColor(ChatFormatting.GOLD))).build());
		tab.addEntry(eb.startBooleanToggle(txt("Low HP warning"), c.lowHpWarning)
				.setDefaultValue(true)
				.setTooltip(txt("Triggers when low health starts or escalates a Heavy battle. "
						+ "Set the Heavy HP threshold in the Heavy Battle tab."))
				.setSaveConsumer(v -> c.lowHpWarning = v).build());
		tab.addEntry(eb.startBooleanToggle(txt("One totem left warning"), c.oneTotemWarning)
				.setDefaultValue(true)
				.setTooltip(txt("Triggers when taking damage drops your totem count from two to one."))
				.setSaveConsumer(v -> c.oneTotemWarning = v).build());

		tab.addEntry(eb.startIntSlider(txt("Cue volume"), c.warningVolumePercent, 0, 100)
				.setDefaultValue(100).setTextGetter(v -> txt(v + "%"))
				.setTooltip(txt("Multiplies Minecraft's master volume. Set to 0% for images only."))
				.setSaveConsumer(v -> c.warningVolumePercent = v).build());
		tab.addEntry(eb.startTextDescription(txt("Image flash").withStyle(s -> s.withColor(ChatFormatting.GOLD))).build());
		tab.addEntry(eb.startIntSlider(txt("Image size"), c.warningScalePercent, 0, 100)
				.setDefaultValue(40).setTextGetter(v -> txt(v + "%"))
				.setTooltip(txt("Fit the centered image within this share of the screen without stretching. "
						+ "Set to 0% for sound only."))
				.setSaveConsumer(v -> c.warningScalePercent = v).build());
		tab.addEntry(eb.startIntSlider(txt("Start transparency"), c.warningStartTransparency, 0, 100)
				.setDefaultValue(80).setTextGetter(v -> txt(v + "%"))
				.setTooltip(txt("Transparency when the image first appears. 0% is opaque and 100% is invisible."))
				.setSaveConsumer(v -> c.warningStartTransparency = v).build());
		tab.addEntry(eb.startIntSlider(txt("End transparency"), c.warningEndTransparency, 0, 100)
				.setDefaultValue(30).setTextGetter(v -> txt(v + "%"))
				.setTooltip(txt("Transparency before the final fade to invisible."))
				.setSaveConsumer(v -> c.warningEndTransparency = v).build());
		tab.addEntry(eb.startDoubleField(txt("Transition (seconds)"), c.warningTransitionSeconds)
				.setDefaultValue(3.0).setMin(0.0).setMax(60.0)
				.setTooltip(txt("Time to move from start to end transparency. Zero skips the transition."))
				.setSaveConsumer(v -> c.warningTransitionSeconds = v).build());
		tab.addEntry(eb.startDoubleField(txt("Hold (seconds)"), c.warningHoldSeconds)
				.setDefaultValue(0.0).setMin(0.0).setMax(60.0)
				.setTooltip(txt("Time to stay at the end transparency before fading out."))
				.setSaveConsumer(v -> c.warningHoldSeconds = v).build());
		tab.addEntry(eb.startDoubleField(txt("Final fade-out (seconds)"), c.warningFadeSeconds)
				.setDefaultValue(1.0).setMin(0.0).setMax(60.0)
				.setTooltip(txt("Time to fade completely away. Zero removes the image immediately after the hold."))
				.setSaveConsumer(v -> c.warningFadeSeconds = v).build());
	}

	// ===== Songs tab =====

	private static void buildSongsCategory(ConfigBuilder builder, ConfigEntryBuilder eb, BattleMusicConfig c) {
		ConfigCategory songs = builder.getOrCreateCategory(txt("Songs"));
		songs.addEntry(eb.startBooleanToggle(txt("Seek Mode"), c.seekMode)
				.setDefaultValue(false)
				.setTooltip(txt("Pick one configured track from either folder. Regular loops before the seek "
						+ "point, and Heavy loops from that point to the end. Changes apply on the next battle."))
				.setSaveConsumer(v -> c.seekMode = v)
				.build());
		MusicLibrary lib = BattleMusicClient.library();
		if (lib == null) {
			songs.addEntry(eb.startTextDescription(
					txt("Music library unavailable.").withStyle(s -> s.withColor(ChatFormatting.GRAY)))
					.build());
			return;
		}

		// so new files show up the moment the screen opens
		lib.rescan();

		songs.addEntry(eb.startTextDescription(txt(
				"Per-song and per-folder controls for every track. Volumes are %, "
				+ "100% = unchanged. Frequency sets how often a track is picked. Seek Mode uses a "
				+ "shared pool of songs with a Heavy starts at timestamp. Click Save to apply.")
				.withStyle(s -> s.withColor(ChatFormatting.GRAY)))
				.build());

		// the path is a clickable link that opens the folder in the OS file browser
		// (vanilla OPEN_FILE click event; sealed record API from 1.21.5)
		final String musicFolderPath = lib.getRootFolder().toAbsolutePath().toString();
		songs.addEntry(eb.startTextDescription(
				txt("\uD83D\uDCC1 Music folder: ").withStyle(s -> s.withColor(ChatFormatting.GRAY))
						.append(folderLink(musicFolderPath, musicFolderPath)))
				.build());

		// Per-folder volume.
		songs.addEntry(eb.startIntSlider(txt("Regular Battle folder volume"),
						(int) Math.round(c.regularFolderVolume * 100), 0, 200)
				.setDefaultValue(100)
				.setTextGetter(v -> txt(v + "%"))
				.setTooltip(txt("Volume for the whole Regular Battle folder. Multiplies with each song's own volume."))
				.setSaveConsumer(v -> c.regularFolderVolume = v / 100.0)
				.build());
		songs.addEntry(eb.startIntSlider(txt("Heavy Battle folder volume"),
						(int) Math.round(c.heavyFolderVolume * 100), 0, 200)
				.setDefaultValue(100)
				.setTextGetter(v -> txt(v + "%"))
				.setTooltip(txt("Volume for the whole Heavy Battle folder. Multiplies with each song's own volume."))
				.setSaveConsumer(v -> c.heavyFolderVolume = v / 100.0)
				.build());

		addFolderSongs(songs, eb, c, lib, "Regular Battle", lib.regularTracks());
		addFolderSongs(songs, eb, c, lib, "Heavy Battle", lib.heavyTracks());
	}

	private static void addFolderSongs(ConfigCategory songs, ConfigEntryBuilder eb, BattleMusicConfig c,
			MusicLibrary lib, String folderLabel, List<Path> tracks) {
		songs.addEntry(eb.startTextDescription(
				txt("\u2500\u2500 " + folderLabel + " (" + tracks.size() + ") \u2500\u2500")
						.withStyle(s -> s.withColor(ChatFormatting.GOLD)))
				.build());

		if (tracks.isEmpty()) {
			songs.addEntry(eb.startTextDescription(
					txt("No .ogg files in this folder yet.").withStyle(s -> s.withColor(ChatFormatting.DARK_GRAY)))
					.build());
			return;
		}

		// total saved weight, for the approximate % readout
		double folderTotal = 0.0;
		for (Path p : tracks) folderTotal += savedWeight(c, lib.keyFor(p));
		final double folderTotalAtOpen = folderTotal;

		for (Path path : tracks) {

			final String key = lib.keyFor(path);
			final String fileName = path.getFileName().toString();
			final double savedVol = savedVolume(c, key);
			final double savedStartSec = savedStart(c, key);
			final double savedW = savedWeight(c, key);

			List<AbstractConfigListEntry> kids = new ArrayList<>();


			// Per-song volume.
			kids.add(eb.startIntSlider(txt("Volume"),
							(int) Math.round(savedVol * 100), 0, 200)
					.setDefaultValue(100)
					.setTextGetter(v -> txt(v + "%"))
					.setTooltip(txt("This track's volume. Multiplies with the folder volume. 100% = unchanged, >100% boosts a quiet track."))
					.setSaveConsumer(v -> setting(c, key).volume = v / 100.0)
					.build());

			// Start at (seconds).
			kids.add(eb.startDoubleField(txt("Start at (seconds)"), savedStartSec)
					.setDefaultValue(0.0).setMin(0.0).setMax(100000.0)
					.setTooltip(txt("Heavy Playlist only. Seconds into the track where fresh playback starts. "
							+ "0 = from the beginning."))
					.setSaveConsumer(v -> setting(c, key).startSeconds = v)
					.build());

			Double savedSeek = lib.seekSecondsFor(path);
			kids.add(eb.startStrField(txt("Heavy starts at (seconds)"), savedSeek == null ? "" : savedSeek.toString())
					.setDefaultValue("")
					.setTooltip(txt("Seek Mode split point in seconds, for example 42.5. Clear this field "
							+ "to exclude the song. Changes apply on the next battle."))
					.setErrorSupplier(validateSeekPoint(path))
					.setSaveConsumer(v -> setting(c, key).seekSeconds = parseSeekPoint(v))
					.build());

			// Frequency / pick weight, with a live normalized % readout.
			kids.add(eb.startIntSlider(txt("Frequency"),
							(int) Math.round(savedW), 0, 100)
					.setDefaultValue(50)
					.setTextGetter(v -> {
						if (v <= 0) return txt("never");
						double denom = folderTotalAtOpen - savedW + v;
						double pct = denom > 0 ? (v * 100.0 / denom) : 0.0;
						return txt(String.format("\u2248%.0f%% of this folder", pct));
					})
					.setTooltip(txt("Relative selection weight. Seek Mode compares eligible songs across both "
							+ "folders. The percentage shown here is for this folder. 0 = never plays."))
					.setSaveConsumer(v -> setting(c, key).weight = v)
					.build());

			songs.addEntry(eb.startSubCategory(txt("\u266A " + fileName), kids)
					.setExpanded(false)
					.build());
		}
	}

	private static Function<String, Optional<Component>> validateSeekPoint(Path path) {
		return new Function<String, Optional<Component>>() {
			private CompletableFuture<MusicChannel.TrackFormat> inspection;

			@Override
			public Optional<Component> apply(String text) {
				if (text.trim().isEmpty()) return Optional.empty();
				Double seconds = parseSeekPoint(text);
				if (seconds == null || seconds <= 0.0) {
					return Optional.of(txt("Enter a positive number of seconds or leave the field blank."));
				}
				if (inspection == null) inspection = MusicChannel.inspectTrack(path);
				if (!inspection.isDone()) return Optional.of(txt("Checking the song duration."));
				MusicChannel.TrackFormat format = inspection.getNow(null);
				if (format == null) return Optional.of(txt("Could not read this Ogg Vorbis track."));
				if (!format.supportsSeek(seconds)) {
					return Optional.of(txt(String.format(Locale.ROOT,
							"Choose a point inside this %.3f-second track.", format.durationSeconds())));
				}
				return Optional.empty();
			}
		};
	}

	private static Double parseSeekPoint(String text) {
		try {
			double seconds = Double.parseDouble(text.trim());
			return Double.isFinite(seconds) ? seconds : null;
		} catch (NumberFormatException e) {
			return null;
		}
	}

	private static BattleMusicConfig.SongSetting setting(BattleMusicConfig c, String key) {
		if (c.songSettings == null) c.songSettings = new java.util.HashMap<>();
		return c.songSettings.computeIfAbsent(key, k -> new BattleMusicConfig.SongSetting());
	}
	private static double savedVolume(BattleMusicConfig c, String key) {
		BattleMusicConfig.SongSetting s = (c.songSettings == null) ? null : c.songSettings.get(key);
		return s != null ? s.volume : 1.0;
	}
	private static double savedStart(BattleMusicConfig c, String key) {
		BattleMusicConfig.SongSetting s = (c.songSettings == null) ? null : c.songSettings.get(key);
		return s != null ? s.startSeconds : 0.0;
	}
	private static double savedWeight(BattleMusicConfig c, String key) {
		BattleMusicConfig.SongSetting s = (c.songSettings == null) ? null : c.songSettings.get(key);
		return s != null ? s.weight : 50.0;
	}
}
