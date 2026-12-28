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
			general.addEntry(eb.startTextDescription(txt("Could not read battlemusic.json config file! Using default settings for now.\n"
					+ "Saving backs up the failing config file in the same folder with a .bak extension.")
					.withStyle(s -> s.withColor(ChatFormatting.GOLD))).build());
		}
		general.addEntry(eb.startBooleanToggle(txt("Enabled"), c.enabled)
				.setDefaultValue(true)
				.setTooltip(txt("Enable or disable battle music entirely."))
				.setSaveConsumer(v -> c.enabled = v)
				.build());
		general.addEntry(eb.startBooleanToggle(txt("Setup and error notices in chat"), c.chatWarnings)
				.setDefaultValue(true)
				.setTooltip(txt("Enable or disable setup tips and error notices in in-game chat."))
				.setSaveConsumer(v -> c.chatWarnings = v)
				.build());
		general.addEntry(eb.startBooleanToggle(txt("Debug logging"), c.debug)
				.setDefaultValue(false)
				.setTooltip(txt("Enable or disable debug logging mode"))
				.setSaveConsumer(v -> c.debug = v)
				.build());

		buildWarningCategory(builder, eb, c);

		// Detection
		ConfigCategory detection = builder.getOrCreateCategory(txt("Detection"));
		detection.addEntry(roundedSlider(eb, "Detection radius (blocks)", c.detectionRadius, 1, 128,
				v -> c.detectionRadius = v).setDefaultValue(25)
				.setTooltip(txt("Aggroed mob scan radius"))
				.build());
		detection.addEntry(roundedSlider(eb, "Aggroed mobs to start battle", c.aggroMobCount, 1, 50,
				v -> c.aggroMobCount = v).setDefaultValue(5)
				.setTooltip(txt("Number of mobs that must be targeting you to begin battle music"))
				.build());
		detection.addEntry(roundedSlider(eb, "Head-aim tolerance (degrees)", c.headAimToleranceDegrees, 1, 180,
				v -> c.headAimToleranceDegrees = v).setDefaultValue(60)
				.setTooltip(txt("How directly a mob must face you to count as aggroed. (Lower = stricter, false positive prevention measure)"))
				.build());
		detection.addEntry(eb.startBooleanToggle(txt("Require line of sight"), c.requireLineOfSight)
				.setDefaultValue(true)
				.setTooltip(txt("Count a mob as aggroed only if it has no block obstruction to you"))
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
				.setTooltip(txt("Best effort guess whether the mobs are targeting and actively endangering you. Off = any hostile mob facing you is counted as aggroed."))
				.setSaveConsumer(v -> c.requireActiveEngagement = v)
				.build());
		detection.addEntry(eb.startBooleanToggle(txt("Count attacking neutral mobs"), c.includeAttackingNeutrals)
				.setDefaultValue(true)
				.setTooltip(txt("Count neutral mobs (wolves, iron golems, etc.) when they swing at or shoot at you"))
				.setSaveConsumer(v -> c.includeAttackingNeutrals = v)
				.build());
		detection.addEntry(eb.startBooleanToggle(txt("Ranged mobs active engagement"), c.rangedAttacksCountAsEngagement)
				.setDefaultValue(true)
				.setTooltip(txt("Best effort guess to whether a ranged attacker is actively targeting and attacking you. Requires active engagement to be enabled."))
				.setSaveConsumer(v -> c.rangedAttacksCountAsEngagement = v)
				.build());
		detection.addEntry(eb.startBooleanToggle(txt("Engagement requires approach"), c.engagementRequiresClosing)
				.setDefaultValue(true)
				.setTooltip(txt("Best effort guess to see whether a mob is actively attacking you and endangering you by checking if it's stuck or you are out of reach for it to attack (aka you're safe). Requires active engagement to be enabled."))
				.setSaveConsumer(v -> c.engagementRequiresClosing = v)
				.build());
		detection.addEntry(eb.startBooleanToggle(txt("Check vertical aim"), c.headAimChecksPitch)
				.setDefaultValue(true)
				.setTooltip(txt("Ignore mobs that aren't looking up or down toward your height"))
				.setSaveConsumer(v -> c.headAimChecksPitch = v)
				.build());

		// Heavy battle
		ConfigCategory heavy = builder.getOrCreateCategory(txt("Heavy Battle & PvP"));
		heading(heavy, eb, "Heavy Battle");
		heavy.addEntry(roundedSlider(eb, "Heavy HP threshold", c.heavyHealthThreshold, 0, 40,
				v -> c.heavyHealthThreshold = v).setDefaultValue(6)
				.setTextGetter(v -> txt(v + " HP (" + (v / 2.0) + " hearts)"))
				.setTooltip(txt("Begin heavy battle if your health is at or below this threshold (triggers only if a battle is already on-going)"))
				.build());
		heavy.addEntry(roundedSlider(eb, "Aggroed mobs to force heavy", c.heavyAggroMobCount, 1, 50,
				v -> c.heavyAggroMobCount = v).setDefaultValue(15)
				.setTooltip(txt("Begin heavy battle if this many mobs are targeting you (set this above the regular battle mob requirement!)"))
				.build());
		heavy.addEntry(eb.startDoubleField(txt("Regular -> Heavy crossfade (seconds)"), c.heavyCrossfadeSeconds)
				.setDefaultValue(2.0).setMin(0.0).setMax(30.0)
				.setTooltip(txt("Crossfade time (volume swaps) between two songs switching from regular to heavy battle."))
				.setSaveConsumer(v -> c.heavyCrossfadeSeconds = v)
				.build());

		// PvP combat trigger
		heading(heavy, eb, "PvP Combat");
		heavy.addEntry(eb.startTextDescription(txt("Deal or take enough damage against other players to start battle music")).build());
		heavy.addEntry(eb.startBooleanToggle(txt("Enable PvP music"), c.playerDamageTriggerEnabled)
				.setDefaultValue(true)
				.setTooltip(txt("Enable or disable PvP battle music trigger"))
				.setSaveConsumer(v -> c.playerDamageTriggerEnabled = v)
				.build());
		heavy.addEntry(roundedSlider(eb, "PvP damage threshold", c.playerDamageThresholdHp, 1, 40,
				v -> c.playerDamageThresholdHp = v).setDefaultValue(6)
				.setTextGetter(v -> txt(v + " HP (" + (v / 2.0) + " hearts)"))
				.setTooltip(txt("How much damage must be taken OR dealt to other players to trigger PvP battle music. Counted separately, not added together."))
				.build());
		heavy.addEntry(eb.startDoubleField(txt("Damage accumulation window (seconds)"), c.playerDamageWindowSeconds)
				.setDefaultValue(5.0).setMin(0.5).setMax(60.0)
				.setTooltip(txt("How much time window do you or others get to deal the threshold damage to trigger PvP music"))
				.setSaveConsumer(v -> c.playerDamageWindowSeconds = v)
				.build());
		heavy.addEntry(eb.startDoubleField(txt("PvP combat timeout (seconds)"), c.playerCombatTimeoutSeconds)
				.setDefaultValue(15.0).setMin(1.0).setMax(600.0)
				.setTooltip(txt("For how long should the music play while there's no damage dealt or taken"))
				.setSaveConsumer(v -> c.playerCombatTimeoutSeconds = v)
				.build());
		heavy.addEntry(eb.startEnumSelector(txt("PvP music folders (music pool)"),
						BattleMusicConfig.PvpMusicPool.class,
						c.playerCombatMusicPool == null ? BattleMusicConfig.PvpMusicPool.HEAVY : c.playerCombatMusicPool)
				.setDefaultValue(BattleMusicConfig.PvpMusicPool.HEAVY)
				.setEnumNameProvider(v -> {
					BattleMusicConfig.PvpMusicPool p = (BattleMusicConfig.PvpMusicPool) v;
					switch (p) {
						case REGULAR: return txt("Use Regular Battle");
						case BOTH: return txt("Use both Regular and Heavy");
						case HEAVY:
						default: return txt("Use Heavy Battle");
					}
				})
				.setTooltip(txt("From which folders should the PvP music be picked. (Seek Mode does not manage PvP music and is completely independent!)"))
				.setSaveConsumer(v -> c.playerCombatMusicPool = v)
				.build());

		// Bosses
		ConfigCategory boss = builder.getOrCreateCategory(txt("Bosses"));
		boss.addEntry(roundedSlider(eb, "Boss detection radius (blocks)", c.bossRadius, 1, 256,
				v -> c.bossRadius = v).setDefaultValue(48)
				.setTooltip(txt("Detection radius for bosses (Warden, Ender Dragon, Wither, etc.). Boss battles always play Heavy Battle."))
				.build());
		boss.addEntry(eb.startBooleanToggle(txt("Count mini bosses for boss battles"), c.includeMiniBosses)
				.setDefaultValue(true)
				.setTooltip(txt("Elder Guardians, Ravagers, Evokers, Piglin Brutes are counted as bosses"))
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
				.setTooltip(txt("Length of the fade-out where the music goes to 0% volume"))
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
				.setTooltip(txt("Keep the adrenaline going! Any battle triggers that start again in this window will pick up from the last played song at that time it stopped."))
				.setSaveConsumer(v -> c.battleResumeEnabled = v)
				.build());
		fades.addEntry(eb.startDoubleField(txt("Resume window (seconds)"), c.resumeWithinSeconds)
				.setDefaultValue(30.0).setMin(0.0).setMax(600.0)
				.setTooltip(txt("How much time should be allowed for another battle to be counted as a resumed battle"))
				.setSaveConsumer(v -> c.resumeWithinSeconds = v)
				.build());
		fades.addEntry(roundedSlider(eb, "Resume-window mobs to continue", c.resumeAggroMobCount, 1, 50,
				v -> c.resumeAggroMobCount = v).setDefaultValue(3)
				.setTooltip(txt("Number of mobs that must be targeting you while in the resume window. Keep it fun :)"))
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
				.setTooltip(txt("Enable or disable warning cues and image flashes during battles"))
				.setSaveConsumer(v -> c.warningCuesEnabled = v).build());

		tab.addEntry(eb.startTextDescription(txt("In the battlemusic folder, replace the empty png and ogg (Vorbis!!) files with the images and sounds you want to use. "
				+ "The file names must match the originals.\n"
				+ "As for where you get the images... well... get creative!"))
				.build());
		MusicLibrary library = BattleMusicClient.library();
		if (library != null) {
			tab.addEntry(eb.startTextDescription(ClientChat.fileLink(library.getRootFolder(), "[ Open battlemusic folder ]")).build());
		}
		tab.addEntry(eb.startTextDescription(txt(WarningFiles.LOW_HP + "  •  Heavy battle HP threshold splash image\n"
				+ WarningFiles.ONE_TOTEM + "  •  One totem left splash image\n"
				+ WarningFiles.SOUND + "  •  Sound effect for both")
				.withStyle(s -> s.withColor(ChatFormatting.GOLD))).build());
		tab.addEntry(eb.startBooleanToggle(txt("Heavy battle HP threshold image splash"), c.lowHpWarning)
				.setDefaultValue(true)
				.setTooltip(txt("Triggers when the set Heavy battle HP threshold is hit"))
				.setSaveConsumer(v -> c.lowHpWarning = v).build());
		tab.addEntry(eb.startBooleanToggle(txt("One totem left warning"), c.oneTotemWarning)
				.setDefaultValue(true)
				.setTooltip(txt("Triggers when you are at your last totem. (After using your second last totem)"))
				.setSaveConsumer(v -> c.oneTotemWarning = v).build());

		tab.addEntry(eb.startIntSlider(txt("Sound cue volume"), c.warningVolumePercent, 0, 100)
				.setDefaultValue(100).setTextGetter(v -> txt(v + "%"))
				.setTooltip(txt("Sound cue volume relative to master volume"))
				.setSaveConsumer(v -> c.warningVolumePercent = v).build());
		tab.addEntry(eb.startTextDescription(txt("Image flash").withStyle(s -> s.withColor(ChatFormatting.GOLD))).build());
		tab.addEntry(eb.startIntSlider(txt("Image size"), c.warningScalePercent, 0, 100)
				.setDefaultValue(40).setTextGetter(v -> txt(v + "%"))
				.setTooltip(txt("Image size relative to the resolution of the screen, where 100% is the entire screen."))
				.setSaveConsumer(v -> c.warningScalePercent = v).build());
		tab.addEntry(eb.startIntSlider(txt("Start transparency"), c.warningStartTransparency, 0, 100)
				.setDefaultValue(80).setTextGetter(v -> txt(v + "%"))
				.setTooltip(txt("Transparency of the image at the start, where 0% is fully solid and 100% is fully invisible."))
				.setSaveConsumer(v -> c.warningStartTransparency = v).build());
		tab.addEntry(eb.startIntSlider(txt("End transparency"), c.warningEndTransparency, 0, 100)
				.setDefaultValue(30).setTextGetter(v -> txt(v + "%"))
				.setTooltip(txt("Transparency to reach before the \"final fade\" of the image. (If you have no idea what this means, experiment!)"))
				.setSaveConsumer(v -> c.warningEndTransparency = v).build());
		tab.addEntry(eb.startDoubleField(txt("Transition (seconds)"), c.warningTransitionSeconds)
				.setDefaultValue(3.0).setMin(0.0).setMax(60.0)
				.setTooltip(txt("How long should the transparency change from start to end"))
				.setSaveConsumer(v -> c.warningTransitionSeconds = v).build());
		tab.addEntry(eb.startDoubleField(txt("Hold (seconds)"), c.warningHoldSeconds)
				.setDefaultValue(0.0).setMin(0.0).setMax(60.0)
				.setTooltip(txt("How long to stay at the end transparency before going to the final fade-out"))
				.setSaveConsumer(v -> c.warningHoldSeconds = v).build());
		tab.addEntry(eb.startDoubleField(txt("Final fade-out (seconds)"), c.warningFadeSeconds)
				.setDefaultValue(1.0).setMin(0.0).setMax(60.0)
				.setTooltip(txt("How long should the final fade out be. (Essentially time to reach transparency 100%/invisible)"))
				.setSaveConsumer(v -> c.warningFadeSeconds = v).build());
	}

	// Cloth normally draws an underline only on the selected row. Use Minecraft's
	// bordered fields, and insert directly under + so new rows are always in view.
	private static final class BossIds extends AbstractTextFieldListListEntry<String, BossId, BossIds> {
		private BossId added;

		BossIds(BattleMusicConfig c) {
			super(txt("Extra boss entity IDs"), new ArrayList<>(c.extraBossIds), true,
					() -> Optional.of(new Component[]{txt("Add mob IDs for scanning, for example minecraft:elder_guardian")}),
					values -> {
						c.extraBossIds = new ArrayList<>();
						for (String id : values) if (!id.trim().isEmpty()) c.extraBossIds.add(id.trim());
					}, ArrayList::new, txt("Reset"), false, true, true, BossId::new);
			setAddTooltip(txt("Add entity ID"));
			setRemoveTooltip(txt("Remove entity ID"));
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
				.append(txt("   Move .ogg Vorbis audio files into any of the two folders").withStyle(s -> s.withColor(ChatFormatting.WHITE).withUnderlined(false)))).build());

		AbstractConfigListEntry<Boolean> seek = eb.startBooleanToggle(txt("Seek Mode"), c.seekMode)
				.setDefaultValue(false)
				.setTooltip(txt("Each song you want to use for Seek Mode must be manually configured with a split point. Unconfigured songs will not be played."))
				.setSaveConsumer(v -> c.seekMode = v).build();
		songs.addEntry(seek);
		songs.addEntry(eb.startTextDescription(txt("Alternative playback mode: Seek mode. Instead of two playlists for regular and heavy battle, have one song be both.\n"
				+ "Each song must be manually configured with a split point, where the part of the song before the split is regular battle and after the splitting point the heavy battle. (Essentially a song cut)")).build());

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
				.setTooltip(txt("Change the folder volume relative to the song's current volume"))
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
					.setTooltip(txt("Start timestamp for full songs (Regular, Heavy with Seek Mode off, and PvP)"))
					.setErrorSupplier(v -> SettingInputs.startError(v).map(ClothConfigScreen::txt))
					.setSaveConsumer(SettingInputs.onChange(start, v -> setting(c, key).startSeconds = SettingInputs.parseTimestamp(v)))
					.build());

			Double savedSeek = lib.seekSecondsFor(path);
			String initial = savedSeek == null ? "" : SettingInputs.timestamp(savedSeek);
			Function<String, Optional<String>> validate = SettingInputs.seekValidator(initial,
					() -> MusicChannel.inspectTrack(path), Minecraft.getInstance()::execute);
			StringListEntry split = new StringListEntry(txt("[Seek Mode] Split point (m:ss)"), initial,
					txt("Reset"), () -> "", SettingInputs.onChange(initial, v -> {
						if (seek.getValue()) setting(c, key).seekSeconds = SettingInputs.parseTimestamp(v);
					}), () -> Optional.of(new Component[]{txt("Split the song in two for Seek Mode. Time before the split point is regular battle and after is heavy battle.")})) {
				@Override public boolean isEditable() {
					return seek.getValue() && super.isEditable();
				}
			};
			split.setErrorSupplier(() -> seek.getValue() ? validate.apply(split.getValue()).map(ClothConfigScreen::txt) : Optional.empty());
			kids.add(split);

			kids.add(roundedSlider(eb, "Volume", savedVolume(c, key) * 100, 0, 200,
					v -> setting(c, key).volume = v / 100.0).setDefaultValue(100)
					.setTextGetter(v -> txt(v + "%"))
					.build());
			kids.add(roundedSlider(eb, "Weight", savedWeight(c, key), 0, 100,
					v -> setting(c, key).weight = v).setDefaultValue(50)
					.setTextGetter(v -> txt(v == 0 ? "Never" : "Weight " + v))
					.setTooltip(txt("Increase the chance of this song to be played when a battle starts")).build());

			boolean unreadable = !MusicLibrary.isPlayable(path) || !Files.isReadable(path);
			String status = unreadable ? "Error" : path.toFile().length() == 0 ? "File is empty"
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
