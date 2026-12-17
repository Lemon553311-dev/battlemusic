package me.lemon553311.battlemusic.config;

import me.lemon553311.battlemusic.BattleMusicClient;
import me.lemon553311.battlemusic.chat.ClientChat;
import me.lemon553311.battlemusic.warning.WarningFiles;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import me.shedaniel.clothconfig2.api.AbstractConfigListEntry;
import me.shedaniel.clothconfig2.impl.builders.IntSliderBuilder;
import me.shedaniel.clothconfig2.gui.entries.StringListEntry;
import me.shedaniel.clothconfig2.gui.entries.AbstractTextFieldListListEntry;
import me.shedaniel.clothconfig2.gui.entries.AbstractTextFieldListListEntry.AbstractTextFieldListCell;
import me.lemon553311.battlemusic.audio.MusicChannel;
import me.lemon553311.battlemusic.audio.MusicLibrary;

import net.minecraft.client.Minecraft;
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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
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

		buildSongsCategory(builder, eb, c);

		// General
		ConfigCategory general = builder.getOrCreateCategory(txt("General"));
		if (c.usingRecoveryDefaults()) {
			general.addEntry(eb.startTextDescription(txt("Could not read battlemusic.json. Defaults are in use. "
					+ "Saving creates a .bak copy of the original in your config folder before replacing it.")
					.withStyle(s -> s.withColor(ChatFormatting.GOLD))).build());
		}
		general.addEntry(eb.startBooleanToggle(txt("Enabled"), c.enabled)
				.setDefaultValue(true)
				.setTooltip(txt("Master on/off switch for the whole mod."))
				.setSaveConsumer(v -> c.enabled = v)
				.build());
		general.addEntry(eb.startBooleanToggle(txt("Setup and error warnings in chat"), c.chatWarnings)
				.setDefaultValue(true)
				.setTooltip(txt("Show setup tips, missing files and playback errors in your chat. Warning cues and logging stay independent."))
				.setSaveConsumer(v -> c.chatWarnings = v)
				.build());
		general.addEntry(eb.startBooleanToggle(txt("Debug logging"), c.debug)
				.setDefaultValue(false)
				.setTooltip(txt("Verbose [DBG] logging to the game log, for troubleshooting."))
				.setSaveConsumer(v -> c.debug = v)
				.build());

		buildWarningCategory(builder, eb, c);

		// Detection
		ConfigCategory detection = builder.getOrCreateCategory(txt("Detection"));
		detection.addEntry(roundedSlider(eb, "Detection radius (blocks)", c.detectionRadius, 1, 128,
				v -> c.detectionRadius = v).setDefaultValue(25)
				.setTooltip(txt("How far around you mobs are checked for aggro."))
				.build());
		detection.addEntry(roundedSlider(eb, "Aggroed mobs to start battle", c.aggroMobCount, 1, 50,
				v -> c.aggroMobCount = v).setDefaultValue(5)
				.setTooltip(txt("How many mobs must be aggroed on you (within the radius) to start battle music."))
				.build());
		detection.addEntry(roundedSlider(eb, "Head-aim tolerance (degrees)", c.headAimToleranceDegrees, 1, 180,
				v -> c.headAimToleranceDegrees = v).setDefaultValue(60)
				.setTooltip(txt("How directly a mob must face you to count as aiming at you. Lower = stricter."))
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
		ConfigCategory heavy = builder.getOrCreateCategory(txt("Heavy Battle & PvP"));
		heading(heavy, eb, "Heavy Battle");
		heavy.addEntry(roundedSlider(eb, "Heavy HP threshold", c.heavyHealthThreshold, 0, 40,
				v -> c.heavyHealthThreshold = v).setDefaultValue(6)
				.setTextGetter(v -> txt(v + " HP (" + (v / 2.0) + " hearts)"))
				.setTooltip(txt("At or below this health, a mob battle becomes Heavy. Low health alone does not start a fight."))
				.build());
		heavy.addEntry(roundedSlider(eb, "Aggroed mobs to force heavy", c.heavyAggroMobCount, 1, 50,
				v -> c.heavyAggroMobCount = v).setDefaultValue(15)
				.setTooltip(txt("This many attackers start Heavy even at full health. Set above the regular mob threshold to reserve Heavy for swarms."))
				.build());
		heavy.addEntry(eb.startDoubleField(txt("Regular -> Heavy crossfade (seconds)"), c.heavyCrossfadeSeconds)
				.setDefaultValue(2.0).setMin(0.0).setMax(30.0)
				.setTooltip(txt("With Seek Mode off, how long the regular and heavy tracks overlap "
						+ "when a battle escalates. 0 = instant switch."))
				.setSaveConsumer(v -> c.heavyCrossfadeSeconds = v)
				.build());

		// PvP combat trigger
		heading(heavy, eb, "PvP Combat");
		heavy.addEntry(eb.startTextDescription(txt("Take enough damage from players to start the selected pool. PvP ignores Seek Mode.")).build());
		heavy.addEntry(eb.startBooleanToggle(txt("Enable PvP music"), c.playerDamageTriggerEnabled)
				.setDefaultValue(true)
				.setTooltip(txt("Player damage can start music even when no mobs are nearby. Damage you deal does not count."))
				.setSaveConsumer(v -> c.playerDamageTriggerEnabled = v)
				.build());
		heavy.addEntry(roundedSlider(eb, "Damage required to trigger PvP music", c.playerDamageThresholdHp, 1, 40,
				v -> c.playerDamageThresholdHp = v).setDefaultValue(6)
				.setTextGetter(v -> txt(v + " HP (" + (v / 2.0) + " hearts)"))
				.setTooltip(txt("Total damage taken from players during the rolling window, including damage absorbed by extra hearts."))
				.build());
		heavy.addEntry(eb.startDoubleField(txt("Damage accumulation window (seconds)"), c.playerDamageWindowSeconds)
				.setDefaultValue(5.0).setMin(0.5).setMax(60.0)
				.setTooltip(txt("Hits older than this stop counting toward the threshold."))
				.setSaveConsumer(v -> c.playerDamageWindowSeconds = v)
				.build());
		heavy.addEntry(eb.startDoubleField(txt("PvP combat timeout (seconds)"), c.playerCombatTimeoutSeconds)
				.setDefaultValue(15.0).setMin(1.0).setMax(600.0)
				.setTooltip(txt("Each hit from a player restarts this timer. When it runs out, PvP music fades unless another fight is active."))
				.setSaveConsumer(v -> c.playerCombatTimeoutSeconds = v)
				.build());
		heavy.addEntry(eb.startEnumSelector(txt("Music used during PvP"),
						BattleMusicConfig.PvpMusicPool.class,
						c.playerCombatMusicPool == null ? BattleMusicConfig.PvpMusicPool.HEAVY : c.playerCombatMusicPool)
				.setDefaultValue(BattleMusicConfig.PvpMusicPool.HEAVY)
				.setEnumNameProvider(v -> {
					BattleMusicConfig.PvpMusicPool p = (BattleMusicConfig.PvpMusicPool) v;
					switch (p) {
						case REGULAR: return txt("Regular Battle");
						case BOTH: return txt("Regular + Heavy");
						case HEAVY:
						default: return txt("Heavy Battle");
					}
				})
				.setTooltip(txt("Play full tracks from the selected pool using Start at. Seek Mode splits are ignored, even for Heavy Battle."))
				.setSaveConsumer(v -> c.playerCombatMusicPool = v)
				.build());

		// Bosses
		ConfigCategory boss = builder.getOrCreateCategory(txt("Bosses"));
		boss.addEntry(roundedSlider(eb, "Boss detection radius (blocks)", c.bossRadius, 1, 256,
				v -> c.bossRadius = v).setDefaultValue(48)
				.setTooltip(txt("Detection radius used for bosses (Warden, Ender Dragon, Wither, etc.). Bosses force heavy battle."))
				.build());
		boss.addEntry(eb.startBooleanToggle(txt("Treat mini-bosses as bosses"), c.includeMiniBosses)
				.setDefaultValue(true)
				.setTooltip(txt("When on, Elder Guardian, Ravager, Evoker and Piglin Brute count as bosses: any one nearby forces heavy battle using the boss radius."))
				.setSaveConsumer(v -> c.includeMiniBosses = v)
				.build());

		boss.addEntry(eb.startTextDescription(txt("Use + to add an entity ID. Select a row and press − to remove it.")).build());
		boss.addEntry(new BossIds(c));

		// Fades & timing
		ConfigCategory fades = builder.getOrCreateCategory(txt("Playback Behaviour"));
		heading(fades, eb, "Fades & Timing");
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
		heading(fades, eb, "Battle Resume");
		fades.addEntry(eb.startBooleanToggle(txt("Resume enabled"), c.battleResumeEnabled)
				.setDefaultValue(true)
				.setTooltip(txt("When on, a battle that starts soon after the last one continues the track where it faded out, instead of restarting from the beginning."))
				.setSaveConsumer(v -> c.battleResumeEnabled = v)
				.build());
		fades.addEntry(eb.startDoubleField(txt("Resume window (seconds)"), c.resumeWithinSeconds)
				.setDefaultValue(30.0).setMin(0.0).setMax(600.0)
				.setTooltip(txt("If a new battle begins within this many seconds of the previous one ending, the track continues where it left off. After this window, a fresh track plays from the start."))
				.setSaveConsumer(v -> c.resumeWithinSeconds = v)
				.build());
		fades.addEntry(roundedSlider(eb, "Resume-window mobs to continue", c.resumeAggroMobCount, 1, 50,
				v -> c.resumeAggroMobCount = v).setDefaultValue(3)
				.setTooltip(txt("While inside the resume window, this many aggroed mobs is enough to re-start a battle, instead of the normal 'Aggroed mobs to start battle'. Lets the adrenaline keep going with fewer mobs right after a fight."))
				.build());

		return builder.build();
	}

	private static IntSliderBuilder roundedSlider(ConfigEntryBuilder eb, String label, double saved,
			int min, int max, Consumer<Integer> save) {
		int initial = SettingInputs.sliderPosition(saved);
		return eb.startIntSlider(txt(label), initial, min, Math.max(max, initial))
				.setSaveConsumer(SettingInputs.onChange(initial, save));
	}

	private static void buildWarningCategory(ConfigBuilder builder, ConfigEntryBuilder eb, BattleMusicConfig c) {
		ConfigCategory tab = builder.getOrCreateCategory(txt("Warning cues"));
		tab.addEntry(eb.startBooleanToggle(txt("Enable warning cues"), c.warningCuesEnabled)
				.setDefaultValue(false)
				.setTooltip(txt("Enable the selected image flashes and shared warning sound."))
				.setSaveConsumer(v -> c.warningCuesEnabled = v).build());

		tab.addEntry(eb.startTextDescription(txt("Replace the empty files directly in battlemusic. "
				+ "Keep the exact names below. Leave a file empty to skip it."))
				.build());
		MusicLibrary library = BattleMusicClient.library();
		if (library != null) {
			tab.addEntry(eb.startTextDescription(ClientChat.fileLink(library.getRootFolder(), "[ Open battlemusic folder ]")).build());
		}
		tab.addEntry(eb.startTextDescription(txt(WarningFiles.LOW_HP + "  •  Low HP image\n"
				+ WarningFiles.ONE_TOTEM + "  •  One totem left image\n"
				+ WarningFiles.SOUND + "  •  Shared Ogg Vorbis sound")
				.withStyle(s -> s.withColor(ChatFormatting.GOLD))).build());
		tab.addEntry(eb.startBooleanToggle(txt("Low HP warning"), c.lowHpWarning)
				.setDefaultValue(true)
				.setTooltip(txt("Triggers when low health starts or escalates a Heavy battle. "
						+ "Set the Heavy HP threshold under Heavy Battle & PvP."))
				.setSaveConsumer(v -> c.lowHpWarning = v).build());
		tab.addEntry(eb.startBooleanToggle(txt("One totem left warning"), c.oneTotemWarning)
				.setDefaultValue(true)
				.setTooltip(txt("Triggers when using a totem leaves you with one spare, even outside combat."))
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

	// Cloth normally draws an underline only on the selected row. Use Minecraft's
	// bordered fields, and insert directly under + so new rows are always in view.
	private static final class BossIds extends AbstractTextFieldListListEntry<String, BossId, BossIds> {
		private BossId added;

		BossIds(BattleMusicConfig c) {
			super(txt("Extra boss entity IDs"), new ArrayList<>(c.extraBossIds), true,
					() -> Optional.of(new Component[]{txt("Add a mob by its registry ID, for example minecraft:elder_guardian.")}),
					values -> {
						c.extraBossIds = new ArrayList<>();
						for (String id : values) if (!id.trim().isEmpty()) c.extraBossIds.add(id.trim());
					}, ArrayList::new, txt("Reset"), false, true, true, BossId::new);
			setAddTooltip(txt("Add entity ID"));
			setRemoveTooltip(txt("Remove selected entity ID"));
		}

		@Override public BossIds self() { return this; }

		@Override
		public void updateSelected(boolean selected) {
			// Wait until the + click has finished assigning focus to the header.
			if (added != null && selected) {
				setFocused(added);
				added.setFocused(added.children().get(0));
				added = null;
			}
			super.updateSelected(selected);
		}
	}

	private static final class BossId extends AbstractTextFieldListCell<String, BossId, BossIds> {
		BossId(String value, BossIds list) {
			super(value, list);
			widget.setBordered(true);
			widget.setSuggestion(getValue().isEmpty() ? "minecraft:entity_id" : null);
			widget.setResponder(text -> widget.setSuggestion(text.isEmpty() ? "minecraft:entity_id" : null));
			if (value == null) list.added = this;
		}

		@Override protected String substituteDefault(String value) { return value == null ? "" : value; }
		@Override protected boolean isValidText(String text) { return true; }
		@Override public String getValue() { return widget.getValue(); }
		@Override public Optional<Component> getError() { return Optional.empty(); }

		// Cloth's selection underline crosses the text of a bordered EditBox.
		// updateSelected still controls keyboard focus and the native caret.
		//? if >=26.4 {
		/*@Override public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics,
				int index, int y, int x, int width, int height, boolean selected) {
			super.extractRenderState(graphics, index, y, x, width, height, false);
		}
		*///?} elif >=26.1 {
		/*@Override public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics,
				int index, int y, int x, int width, int height, int mouseX, int mouseY, boolean selected, float delta) {
			super.extractRenderState(graphics, index, y, x, width, height, mouseX, mouseY, false, delta);
		}
		*///?} elif >=1.20 {
		@Override public void render(net.minecraft.client.gui.GuiGraphics graphics,
				int index, int y, int x, int width, int height, int mouseX, int mouseY, boolean selected, float delta) {
			super.render(graphics, index, y, x, width, height, mouseX, mouseY, false, delta);
		}
		//?} else {
		/*@Override public void render(com.mojang.blaze3d.vertex.PoseStack graphics,
				int index, int y, int x, int width, int height, int mouseX, int mouseY, boolean selected, float delta) {
			super.render(graphics, index, y, x, width, height, mouseX, mouseY, false, delta);
		}
		*///?}
	}

	private static void heading(ConfigCategory tab, ConfigEntryBuilder eb, String label) {
		tab.addEntry(eb.startTextDescription(txt(label).withStyle(s -> s.withColor(ChatFormatting.GOLD).withBold(true))).build());
	}

	private static void buildSongsCategory(ConfigBuilder builder, ConfigEntryBuilder eb, BattleMusicConfig c) {
		ConfigCategory songs = builder.getOrCreateCategory(txt("Songs"));
		MusicLibrary lib = BattleMusicClient.library();
		if (lib == null) {
			songs.addEntry(eb.startTextDescription(txt("Music library unavailable.")).build());
			return;
		}
		lib.rescanIfChanged();
		songs.addEntry(eb.startTextDescription(ClientChat.fileLink(lib.getRootFolder(), "[ Open music folder ]")
				.append(txt("   Add Ogg Vorbis files to either playlist.").withStyle(s -> s.withColor(ChatFormatting.WHITE).withUnderlined(false)))).build());

		AbstractConfigListEntry<Boolean> seek = eb.startBooleanToggle(txt("Seek Mode"), c.seekMode)
				.setDefaultValue(false)
				.setTooltip(txt("Off uses separate playlists. On picks a song with a Heavy timestamp from either folder. "
						+ "The Heavy section loops until the battle ends, even after you heal. PvP always plays full tracks."))
				.setSaveConsumer(v -> c.seekMode = v).build();
		songs.addEntry(seek);
		songs.addEntry(eb.startTextDescription(txt("Split one song into two loops. Regular plays before the timestamp, Heavy after. PvP plays the full song.")).build());

		addFolderSongs(songs, eb, c, lib, false, seek);
		addFolderSongs(songs, eb, c, lib, true, seek);
	}

	private static void addFolderSongs(ConfigCategory songs, ConfigEntryBuilder eb, BattleMusicConfig c,
			MusicLibrary lib, boolean heavy, AbstractConfigListEntry<Boolean> seek) {
		String folder = heavy ? MusicLibrary.HEAVY_DIR : MusicLibrary.REGULAR_DIR;
		List<Path> tracks = heavy ? lib.heavyTracks() : lib.regularTracks();
		heading(songs, eb, folder + "   ·   " + tracks.size() + (tracks.size() == 1 ? " song" : " songs"));
		songs.addEntry(roundedSlider(eb, folder + " volume",
				(heavy ? c.heavyFolderVolume : c.regularFolderVolume) * 100, 0, 200,
				v -> {
					if (heavy) c.heavyFolderVolume = v / 100.0;
					else c.regularFolderVolume = v / 100.0;
				}).setDefaultValue(100)
				.setTextGetter(v -> txt(v + "%"))
				.setTooltip(txt("Multiplies the volume of every song in this folder. 100% keeps the original level."))
				.build());
		if (tracks.isEmpty()) {
			songs.addEntry(eb.startTextDescription(txt("Empty   ").withStyle(s -> s.withColor(ChatFormatting.GRAY))
					.append(ClientChat.fileLink(lib.getRootFolder().resolve(folder), "[ Open " + folder + " ]"))).build());
		}
		for (Path path : tracks) {
			String key = lib.keyFor(path);
			List<AbstractConfigListEntry> kids = new ArrayList<>();
			String start = SettingInputs.timestamp(savedStart(c, key));
			kids.add(eb.startStrField(txt("Start at (m:ss)"), start)
					.setDefaultValue("0:00")
					.setTooltip(txt("Start full tracks here, including PvP. Use 0:00 for the beginning or a time like 3:12.5."))
					.setErrorSupplier(v -> SettingInputs.startError(v).map(ClothConfigScreen::txt))
					.setSaveConsumer(SettingInputs.onChange(start, v -> setting(c, key).startSeconds = SettingInputs.parseTimestamp(v)))
					.build());

			Double savedSeek = lib.seekSecondsFor(path);
			String initial = savedSeek == null ? "" : SettingInputs.timestamp(savedSeek);
			Function<String, Optional<String>> validate = SettingInputs.seekValidator(initial,
					() -> MusicChannel.inspectTrack(path), Minecraft.getInstance()::execute);
			StringListEntry split = new StringListEntry(txt("[Seek Mode] Heavy starts at (m:ss)"), initial,
					txt("Reset"), () -> "", SettingInputs.onChange(initial, v -> {
						if (seek.getValue()) setting(c, key).seekSeconds = SettingInputs.parseTimestamp(v);
					}), () -> Optional.of(new Component[]{txt("Enable Seek Mode to set a split like 3:12 or 3:12.5. "
							+ "Leave blank to skip this song in Seek Mode.")})) {
				@Override public boolean isEditable() {
					return seek.getValue() && super.isEditable();
				}
			};
			split.setErrorSupplier(() -> seek.getValue() ? validate.apply(split.getValue()).map(ClothConfigScreen::txt) : Optional.empty());
			kids.add(split);

			kids.add(roundedSlider(eb, "Volume", savedVolume(c, key) * 100, 0, 200,
					v -> setting(c, key).volume = v / 100.0).setDefaultValue(100)
					.setTextGetter(v -> txt(v + "%"))
					.setTooltip(txt("Adjust this song on top of the folder volume.")).build());
			kids.add(roundedSlider(eb, "Frequency", savedWeight(c, key), 0, 100,
					v -> setting(c, key).weight = v).setDefaultValue(50)
					.setTextGetter(v -> txt(v == 0 ? "Never" : "Weight " + v))
					.setTooltip(txt("Twice the weight means twice the chance of selection. Zero excludes the song. "
							+ "Seek Mode compares songs with timestamps across both folders.")).build());

			boolean unreadable = !MusicLibrary.isPlayable(path) || !Files.isReadable(path);
			String status = unreadable ? "Unavailable" : path.toFile().length() == 0 ? "Empty"
					: savedWeight(c, key) == 0 ? "Off" : null;
			MutableComponent label = txt("♪ " + path.getFileName()).withStyle(s -> s.withColor(ChatFormatting.WHITE));
			if (status != null) label.append(txt("   " + status).withStyle(s -> s.withColor(ChatFormatting.RED)));
			songs.addEntry(eb.startSubCategory(label, kids).setExpanded(false).build());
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
