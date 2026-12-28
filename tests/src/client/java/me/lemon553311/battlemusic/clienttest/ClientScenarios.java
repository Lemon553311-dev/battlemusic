package me.lemon553311.battlemusic.clienttest;

import me.lemon553311.battlemusic.testing.RecordingAudioLine;

import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.nio.file.StandardCopyOption;
import java.nio.file.Files;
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

	private final Path workspace;
	private final ScenarioReport report;

	ClientScenarios(RunningClient client, VanillaServer server, Path workspace) {
		this.workspace = workspace;
		this.report = new ScenarioReport(workspace, client, audio);
		this.client = client;
		this.server = server;
	}

	void run() throws Exception {
		report.check("startup", this::setup);
		report.check("vanilla-mob-registry", () -> report.observe(client.onClient(() -> MobCoverage.check(client))));
		report.check("enabled-and-radius", this::testEnabledAndBossRadius);
		report.check("chat-warnings", this::testChatWarnings);
		report.check("optional-and-custom-bosses", this::testOptionalAndCustomBosses);
		report.check("threshold-los-crossfade", this::testMobThresholdAndCrossfade);
		report.check("vanilla-music-mute", this::testVanillaMusicMute);
		report.check("swarm-and-resume", this::testSwarmAndResume);
		report.check("resume-after-song-end", this::testPlaylistEnd);
		report.check("contact-mobs", this::testContactMobs);
		report.check("song-controls-and-recovery", this::testSongControlsAndRecovery);
		report.check("warning-files", this::testWarningFiles);
		report.check("low-hp-warning", this::testLowHpWarning);
		report.check("one-totem-warning", this::testOneTotemWarning);
		report.check("pvp", this::testPvp);
		report.check("death-and-respawn", this::testDeathAndRespawn);
		report.check("invalid-seek", this::testInvalidSeek);
		report.check("seek-and-disconnect", this::testSeekModeAndDisconnect);
	}

	private void setup() throws Exception {
		client.onClient(() -> {
			audio.record(client.channels(), read(client.feature("warningCues"), "sound"));
			return null;
		});
		server.command("fill -23 99 -23 23 99 23 minecraft:stone", "gamemode creative @a",
				"tp @a 0.5 100 0.5");
		client.await("the player to reach the test platform", 20, () -> coordinate(client.player(), "getY") >= 99);
		require(client.onClient(() -> call(client.library(), "regularCount").equals(1)
				&& call(client.library(), "heavyCount").equals(1)), "Expected one fixture per folder");
		report.observe(client.onClient(client::snapshot));
	}

	private void testChatWarnings() throws Exception {
		Path root = client.onClient(() -> (Path) call(client.library(), "getRootFolder"));
		Path regular = root.resolve("Regular Battle/regular.ogg");
		Path heavy = root.resolve("Heavy Battle/heavy.ogg");
		Path heldRegular = workspace.resolve("held-regular.ogg");
		Path heldHeavy = workspace.resolve("held-heavy.ogg");
		toggle("Setup and error notices in chat", "chatWarnings", true, false);
		Files.move(heavy, heldHeavy);
		Files.move(regular, heldRegular);
		try {
			quietForTicks(audio.count(), 25, "missing songs triggered playback");
			require(client.onClient(() -> client.notices("No music found!").isEmpty()), "Warning while muted");
			toggle("Setup and error notices in chat", "chatWarnings", false, true);
			client.await("the empty library tutorial in chat", 10, () -> !client.notices("No music found!").isEmpty());
			client.onClient(() -> {
				Object message = client.notices("No music found!").get(0);
				String text = (String) call(message, "getString");
				require(text.contains(".ogg (Vorbis)") && text.contains("Regular Battle/")
						&& text.contains("Heavy Battle/") && text.contains("5 enemy mobs"), "Incomplete tutorial");
				client.checkFileLink(message, "[Open Folder]", root);
				client.checkSettingsLink(message);
				report.observe(text.replace('\n', ' '));
				return null;
			});
			quietForTicks(audio.count(), 105, "empty folders triggered playback");
			require(client.onClient(() -> client.notices("No music found!").size() == 1), "Repeated tutorial");
			song(0, 1, 0, 0.5);
			Files.move(heldRegular, regular);
			client.await("a zero Weight warning", 10, () -> client.notices("Weight set to zero").size() == 1);
			report.observe(client.onClient(() -> (String) call(client.notices("Weight set to zero").get(0), "getString")));
		} finally {
			if (Files.exists(heldRegular)) Files.move(heldRegular, regular);
			if (Files.exists(heldHeavy)) Files.move(heldHeavy, heavy);
			song(50, 1, 0, 0.5);
			client.onClient(() -> call(client.library(), "rescan"));
		}

		client.onClient(() -> {
			client.checkRecoveryChat(root.toAbsolutePath().normalize().getParent().resolve("config"));
			report.observe("damaged config left untouched, one recovery warning with config folder action");
			return null;
		});
		audio.failNextOpen = true;
		RecordingAudioLine retry = startPair("regular.ogg");
		client.onClient(() -> {
			List<Object> failures = client.notices("Something went really wrong!");
			require(failures.size() == 1, "Expected one sound device setup warning");
			client.checkIssueLink(failures.get(0));
			client.checkFileLink(failures.get(0), "[Open log folder]", root.toAbsolutePath().normalize().getParent().resolve("logs"));
			report.observe("sound device setup failed once, checked issue URL and log folder, retry audible");
			return null;
		});
		server.command("kill @e[type=minecraft:creeper]");
		awaitClosed(retry);
	}

	private void testOptionalAndCustomBosses() throws Exception {
		int start = audio.count();
		server.command("summon minecraft:ravager 4 100 0.5 {NoAI:1b,NoGravity:1b}");
		client.await("the Ravager", 15, () -> client.livingEntities("Ravager").size() == 1);
		quietForTicks(start, 20, "a disabled mini-boss started music");
		toggle("Count mini bosses for boss battles", "includeMiniBosses", false, true);
		RecordingAudioLine mini = awaitTrack("heavy.ogg", start);
		server.command("kill @e[type=minecraft:ravager]");
		awaitClosed(mini);
		toggle("Count mini bosses for boss battles", "includeMiniBosses", true, false);

		server.command("summon minecraft:cow 4 100 0.5 {NoAI:1b,NoGravity:1b}");
		client.await("the configured custom boss", 15, () -> client.livingEntities("Cow").size() == 1);
		RecordingAudioLine custom = awaitTrack("heavy.ogg", start + 1);
		server.command("kill @e[type=minecraft:cow]");
		awaitClosed(custom);
	}

	private void testSwarmAndResume() throws Exception {
		toggle("Resume enabled", "battleResumeEnabled", false, true);
		int start = audio.count();
		summonCreeper(3);
		summonCreeper(5);
		awaitCreepers(2);
		RecordingAudioLine regular = awaitTrack("regular.ogg", start);
		summonCreeper(7);
		awaitCreepers(3);
		RecordingAudioLine heavy = awaitTrack("heavy.ogg", start + 1);
		awaitClosed(regular);
		server.command("kill @e[type=minecraft:creeper]");
		awaitClosed(heavy);
		client.await("the saved Heavy cursor", 10, () -> ((Number) read(client.state(), "resumeFrame")).longValue() >= 0);
		long saved = client.onClient(() -> ((Number) read(client.state(), "resumeFrame")).longValue());
		require(saved == heavy.getLongFramePosition() % 24000L, "Resume cursor differs from the played PCM");
		summonCreeper(3);
		awaitCreepers(1);
		RecordingAudioLine resumed = awaitTrack("heavy.ogg", start + 2);
		long opened = startFrame("heavy.ogg");
		report.observe("saved=" + saved + " reopened=" + opened);
		require(opened == saved, "A one-mob restart did not resume at the last played frame");
		toggle("Resume enabled", "battleResumeEnabled", true, false);
		server.command("kill @e[type=minecraft:creeper]");
		awaitClosed(resumed);
	}

	// Use the shipped combat thresholds for these encounters, leaving the short
	// timings and smaller two-mob setup of the other scenarios intact.
	private void mobSettings(boolean defaults) throws Exception {
		client.onClient(() -> {
			Object config = client.config();
			Object source = defaults ? config.getClass().getConstructor().newInstance() : client.savedConfig();
			for (String key : new String[] {"detectionRadius", "aggroMobCount", "resumeAggroMobCount", "heavyAggroMobCount",
					"battleResumeEnabled", "resumeWithinSeconds", "requireLineOfSight", "fadeOutDurationSeconds"}) {
				RunningClient.field(config, key).set(config, read(source, key));
			}
			call(client.state(), "reset");
			return null;
		});
	}

	private int aggro() throws Exception {
		return ((Number) call(read(client.state(), "aggro"), "getAggroCount")).intValue();
	}

	private void testPlaylistEnd() throws Exception {
		mobSettings(true);
		Path folder = client.onClient(() -> (Path) call(client.library(), "getRootFolder")).resolve("Regular Battle");
		Path second = Files.copy(folder.resolve("regular.ogg"), folder.resolve("second.ogg"));
		client.onClient(() -> call(client.library(), "rescan"));
		int start = audio.count();
		for (int z = 3; z <= 9; z += 2) summonCreeper(z);
		client.await("exactly four attackers", 15, () -> aggro() == 4);
		quietForTicks(start, 15, "four started a cold battle");
		summonCreeper(11);
		client.await("five attackers to start Regular", 15, () -> aggro() == 5 && audio.count() > start
				&& audio.line(start).hasSignal());
		report.observe("cold start " + client.onClient(client::snapshot));
		server.command("kill @e[type=minecraft:creeper]");
		// The one-second song must drain naturally inside the seven-second fade.
		client.await("the last playlist song to drain", 20, () -> !(Boolean) read(client.state(), "battleActive")
				&& audio.openLines().isEmpty() && audio.line(audio.count() - 1).wasDrained());
		int next = audio.count();
		summonCreeper(3);
		summonCreeper(5);
		client.await("two attackers inside the window", 10, () -> aggro() == 2);
		quietForTicks(next, 15, "two restarted the battle");
		summonCreeper(7);
		client.await("three attackers to restart after the track ended", 15, () -> aggro() == 3
				&& audio.count() > next && audio.line(next).hasSignal());
		require(audio.line(next).getFormat().getChannels() == 1, "Expected Regular, not Heavy");
		report.observe("restart after natural end " + client.onClient(client::snapshot));
		server.command("kill @e[type=minecraft:creeper]");
		client.await("cleared platform", 10, () -> aggro() == 0);
		mobSettings(false);
		Files.delete(second);
		client.onClient(() -> call(client.library(), "rescan"));
	}

	private void testContactMobs() throws Exception {
		mobSettings(true);
		// Keep real knockback and pursuit, but don't let a long chase knock the
		// player off the edge of the floating test platform.
		server.command("fill -23 100 -23 23 103 -23 minecraft:stone", "fill -23 100 23 23 103 23 minecraft:stone",
				"fill -23 100 -22 -23 103 22 minecraft:stone", "fill 23 100 -22 23 103 22 minecraft:stone",
				"effect give @a minecraft:resistance 120 5 true", "gamemode survival @a",
				"tp @a 0.5 100 0.5");
		int start = audio.count();
		summonRing("slime", 5);
		RecordingAudioLine regular = awaitTrack("regular.ogg", start);
		report.observe("close slimes " + client.onClient(client::snapshot));
		long first = client.onClient(client::ticks);
		client.await("continued engagement beyond the activity and stickiness windows", 25, () -> {
			require(regular.isOpen() && (Boolean) read(client.state(), "battleActive"), "Contact combat faded early");
			return client.ticks() - first >= 110 && aggro() > 0;
		});
		server.command("tp @e[type=minecraft:slime] 120 100 120", "tp @a 0.5 100 0.5");
		client.await("slime music to finish fading", 25, () -> !regular.isOpen() && aggro() == 0
				&& ((Number) read(client.state(), "resumeFrame")).longValue() >= 0);
		long saved = client.onClient(() -> ((Number) read(client.state(), "resumeFrame")).longValue());
		summonRing("magma_cube", 3);
		awaitTrack("regular.ogg", start + 1);
		require(startFrame("regular.ogg") == saved, "Magma cubes lost the slime fight's saved frame");
		report.observe("close magma cubes resumed at " + saved + " " + client.onClient(client::snapshot));
		server.command("gamemode creative @a", "tp @e[type=minecraft:magma_cube] 120 100 120",
				"effect clear @a", "tp @a 0.5 100 0.5", "fill -23 100 -23 23 103 23 minecraft:air");
		client.await("no remaining cubes", 15, () -> aggro() == 0 && client.livingEntities("MagmaCube").isEmpty());
		mobSettings(false);
	}

	private void summonRing(String id, int count) throws Exception {
		String[] commands = new String[count];
		for (int i = 0; i < count; i++) {
			double angle = 2 * Math.PI * i / count;
			// Brigadier cannot parse scientific notation for coordinates near zero.
			commands[i] = String.format(java.util.Locale.ROOT,
					"summon minecraft:%s %.4f 100 %.4f {Size:1,size:1,PersistenceRequired:1b}",
					id, 0.5 + Math.cos(angle), 0.5 + Math.sin(angle));
		}
		server.command(commands);
		String name = id.equals("slime") ? "Slime" : "MagmaCube";
		client.await(count + " live " + id + " mobs", 10, () -> client.livingEntities(name).size() == count);
	}

	private long startFrame(String track) throws Exception {
		return client.onClient(() -> ((Number) read(read(channelPlaying(track), "playback"), "startFrame")).longValue());
	}

	private void song(double weight, double volume, double offset, double split) throws Exception {
		client.onClient(() -> {
			Object config = client.config();
			Object song = ((java.util.Map<?, ?>) read(config, "songSettings")).get("Regular Battle/regular.ogg");
			RunningClient.field(song, "weight").set(song, weight);
			RunningClient.field(song, "volume").set(song, volume);
			RunningClient.field(song, "startSeconds").set(song, offset);
			RunningClient.field(song, "seekSeconds").set(song, split);
			RunningClient.field(config, "regularFolderVolume").set(config, volume);
			call(client.state(), "onConfigChanged");
			return null;
		});
	}

	private RecordingAudioLine startPair(String expected) throws Exception {
		int index = audio.count();
		summonCreeper(3);
		summonCreeper(5);
		awaitCreepers(2);
		return awaitTrack(expected, index);
	}

	private void testSongControlsAndRecovery() throws Exception {
		song(0, 1, 0, 0.5);
		RecordingAudioLine fallback = startPair("heavy.ogg");
		require(client.onClient(() -> read(client.state(), "phase").toString().equals("REGULAR")),
				"Weight-zero Regular should fall back to Heavy without escalating");
		server.command("kill @e[type=minecraft:creeper]");
		awaitClosed(fallback);

		Path track = client.onClient(() -> ((Path) call(client.library(), "getRootFolder"))
				.resolve("Regular Battle/regular.ogg"));
		byte[] original = Files.readAllBytes(track);
		song(50, 0.5, 0.25, 0.5);
		Files.write(track, new byte[] {1, 2, 3});
		RecordingAudioLine recovery = startPair("heavy.ogg");
		require(client.onClient(() -> call(client.library(), "playableRegularCount").equals(0)),
				"Corrupt Vorbis remained eligible");
		client.onClient(() -> {
			List<Object> failures = client.notices("Could not play regular.ogg");
			require(failures.size() == 1, "Expected one filename-specific playback warning");
			Object message = failures.get(0);
			Path root = track.getParent().getParent();
			client.checkFileLink(message, "[Open battle music folder]", root);
			client.checkFileLink(message, "[Open latest.log]", root.toAbsolutePath().normalize().getParent().resolve("logs/latest.log"));
			report.observe((String) call(message, "getString"));
			return null;
		});
		server.command("kill @e[type=minecraft:creeper]");
		awaitClosed(recovery);
		Files.write(track, original);

		RecordingAudioLine regular = startPair("regular.ogg");
		require(startFrame("regular.ogg") == 6000L, "Start at 0.25s did not open at frame 6000");
		client.await("quarter-volume PCM", 10, () -> gain(channelPlaying("regular.ogg")) == 1f
				&& regular.lastPeak() > 850 && regular.lastPeak() < 1300);
		report.observe("0.5 folder × 0.5 song peak=" + regular.lastPeak());
		int before = regular.bytesWritten();
		song(50, 1, 0, 0.5);
		client.await("full-volume PCM on the same line", 10,
				() -> regular.bytesWritten() > before && regular.lastPeak() > 3500);
		report.observe("live full-volume peak=" + regular.lastPeak());
		server.command("kill @e[type=minecraft:creeper]");
		awaitClosed(regular);
		client.verifyAllSettingsWidgets(workspace);
		report.observe("captured all 7 tabs, both Seek Mode states and a newly focused boss ID field");
	}

	private Object activeWarning() throws Exception {
		return read(client.feature("warningCues"), "active");
	}

	private void writePng(Path path, int width, int height) throws Exception {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) image.setRGB(x, y, (x + y) % 2 == 0 ? 0xFFFF8800 : 0x8077AAFF);
		}
		require(ImageIO.write(image, "png", path.toFile()), "Missing PNG writer");
	}

	private void expectFlash(String file, int width, int height) throws Exception {
		client.await("the uploaded " + file + " texture", 10, () -> {
			Object image = activeWarning();
			return image != null && read(image, "id").toString().endsWith("/" + file);
		});
		client.onClient(() -> {
			Object image = activeWarning();
			require(read(image, "id").toString().endsWith("/" + file), "Wrong warning texture");
			require(read(image, "width").equals(width) && read(image, "height").equals(height),
					"Warning texture dimensions differ from the imported image");
			report.observe(read(image, "id") + " " + width + "x" + height);
			return null;
		});
	}

	private void fireLowHpWarning() throws Exception {
		client.onClient(() -> call(client.feature("warningCues"), "onHeavyFromLowHp"));
	}

	private void testWarningFiles() throws Exception {
		Path root = client.onClient(() -> (Path) call(client.library(), "getRootFolder"));
		Path low = root.resolve("low_hp.png");
		Path totem = root.resolve("one_totem.png");
		Path sound = root.resolve("warning_cue.ogg");
		for (Path path : new Path[] {low, totem, sound}) {
			require(Files.isRegularFile(path) && Files.size(path) == 0, "Expected empty " + path);
		}
		report.observe("all three placeholders are empty");
		toggle("Enable warning cues", "warningCuesEnabled", false, true);
		awaitTotems(0);
		fireLowHpWarning();
		quietForTicks(audio.count(), 12, "empty warning files started combat");
		require(audio.cues.isEmpty() && client.onClient(this::activeWarning) == null, "Empty files produced a warning");

		String cueFailure = "Warning cue splash image or sound could not be loaded.";
		require(client.onClient(() -> client.notices(cueFailure).isEmpty()), "Empty cue files generated chat");
		// Earlier command receipts and playback warnings can cover half the HUD.
		// Keep both cue errors in history so their separate counts remain observable.
		client.clearTestChat();
		// Supply files after launch. A corrupt image must not suppress the sound.
		Files.copy(root.resolve("Regular Battle/regular.ogg"), sound, StandardCopyOption.REPLACE_EXISTING);
		Files.write(low, new byte[] {1, 2, 3});
		fireLowHpWarning();
		client.await("the first alert to reach the output", 8,
				() -> audio.cues.size() == 1 && audio.cues.get(0).hasSignal());
		RecordingAudioLine first = audio.cues.get(0);
		int initial = first.lastPeak();
		try {
			require(initial > 1750 && initial < 2400, "Alert did not start at half volume");
			client.onClient(() -> {
				RunningClient.field(client.config(), "warningVolumePercent").setInt(client.config(), 0);
				return null;
			});
			client.await("the live warning gain to reach zero", 5,
					() -> read(read(client.feature("warningCues"), "sound"), "outputVolume").equals(0f));
		} finally {
			first.releaseWrite();
		}
		awaitClosed(first);
		report.observe("live cue mute: peak " + initial + " -> " + first.lastPeak());
		require(first.wasDrained() && first.bytesWritten() == 48000 && first.lastPeak() == 0,
				"Muting the cue must silence the remaining PCM on the same line");
		quietForTicks(audio.count(), 12, "warning cue entered a playlist");
		require(client.onClient(this::activeWarning) == null, "A corrupt PNG produced a flash");

		client.await("a corrupt PNG warning", 5, () -> client.notices(cueFailure).size() == 1);
		client.onClient(() -> {
			client.checkFileLink(client.notices(cueFailure).get(0), "[Open Folder]", root);
			return null;
		});

		// Muting the sound must leave a replacement PNG usable on the very next warning.
		writePng(low, 32, 16);
		fireLowHpWarning();
		expectFlash("low_hp.png", 32, 16);
		long started = client.onClient(() -> (Long) read(client.feature("warningCues"), "startedNanos"));
		WarningPixels.check(workspace, report);
		client.await("the image-only flash to expire", 8, () -> activeWarning() == null);
		long elapsed = (System.nanoTime() - started) / 1_000_000;
		report.observe("transition + hold + fade=" + elapsed + "ms");
		require(elapsed >= 1500 && elapsed < 3500, "Expected the configured 1.5s animation");
		require(audio.cues.size() == 1, "Muted cue opened an audio line");
		client.onClient(() -> {
			RunningClient.field(client.config(), "warningVolumePercent").setInt(client.config(), 50);
			return null;
		});
		Files.write(sound, new byte[] {1, 2, 3});
		fireLowHpWarning();
		expectFlash("low_hp.png", 32, 16);
		client.await("a bad Ogg to finish without audio", 8, () -> activeWarning() == null
				&& (Boolean) call(read(client.feature("warningCues"), "sound"), "isFinished"));
		require(audio.cues.size() == 1, "Corrupt Ogg opened a line");
		client.await("a separate corrupt Ogg warning", 5, () -> client.notices(cueFailure).size() == 2);
		report.observe("empty cues quiet, both failed imports reported with music folder action");
		Files.copy(root.resolve("Regular Battle/regular.ogg"), sound, StandardCopyOption.REPLACE_EXISTING);
		writePng(low, 40, 20);
		writePng(totem, 12, 24);
		toggle("Enable warning cues", "warningCuesEnabled", true, false);
		fireLowHpWarning();
		quietForTicks(audio.count(), 12, "disabled warnings started combat");
		require(audio.cues.size() == 1 && client.onClient(this::activeWarning) == null,
				"Disabled warning produced output with valid files");
	}

	private float health() throws Exception {
		return ((Number) call(client.player(), "getHealth")).floatValue();
	}

	private void heal() throws Exception {
		server.command("effect give @a minecraft:instant_health 1 4 true");
		client.await("full health", 10, () -> health() == 20f);
	}

	private void checkCue(int index) throws Exception {
		client.await("exactly one decoded alert", 8, () -> audio.cues.size() == index + 1);
		RecordingAudioLine cue = audio.cues.get(index);
		awaitClosed(cue);
		require(cue.hasSignal() && cue.wasDrained(), "Alert must play audible PCM through the end");
		report.observe("alert bytes=" + cue.bytesWritten() + " peak=" + cue.lastPeak() + " " + cue.getFormat());
		require(cue.bytesWritten() == 48000 && cue.getFormat().getChannels() == 1
				&& cue.getFormat().getSampleRate() == 24000f, "Expected one complete user-supplied Ogg");
		require(cue.lastPeak() > 1750 && cue.lastPeak() < 2400, "Cue did not play at half volume");
	}

	private void testLowHpWarning() throws Exception {
		toggle("Enable warning cues", "warningCuesEnabled", false, true);
		server.command("gamemode survival @a");
		RecordingAudioLine regular = startPair("regular.ogg");
		int next = audio.count();
		require(client.onClient(this::activeWarning) == null, "Low HP warning fired at full health");
		server.command("effect give @a minecraft:instant_damage 1 1 true");
		client.await("8 HP", 10, () -> health() == 8f);
		expectFlash("low_hp.png", 40, 20);
		RecordingAudioLine heavy = awaitTrack("heavy.ogg", next);
		awaitClosed(regular);
		heal();
		client.await("the low HP flash to expire", 8, () -> activeWarning() == null);
		checkCue(1);
		require(heavy.isOpen() && client.onClient(() -> gain(channelPlaying("heavy.ogg")) == 1f),
				"Heavy must stay latched after healing");
		server.command("kill @e[type=minecraft:creeper]");
		awaitClosed(heavy);
		toggle("Heavy battle HP threshold image splash", "lowHpWarning", true, false);
		fireLowHpWarning();
		quietForTicks(audio.count(), 12, "disabled low HP warning started combat");
		require(audio.cues.size() == 2 && client.onClient(this::activeWarning) == null,
				"Low HP toggle did not suppress both outputs");
	}

	private void awaitTotems(int count) throws Exception {
		client.await("inventory sample of " + count + " totems", 10,
				() -> read(read(client.feature("warningCues"), "edge"), "lastCount").equals(count));
	}

	private void testOneTotemWarning() throws Exception {
		toggle("One totem left warning", "oneTotemWarning", true, false);
		toggle("One totem left warning", "oneTotemWarning", false, true);
		toggle("Heavy battle HP threshold image splash", "lowHpWarning", false, true);
		int start = audio.count();
		server.command("give @a minecraft:totem_of_undying 2");
		awaitTotems(2);
		server.command("clear @a minecraft:totem_of_undying 1");
		awaitTotems(1);
		quietForTicks(start, 15, "inventory move started battle music");
		require(client.onClient(this::activeWarning) == null && audio.cues.size() == 2, "Inventory move alone fired the alert");

		// The old detector mistook removing a totem near ordinary damage for a real pop.
		server.command("give @a minecraft:totem_of_undying 1");
		awaitTotems(2);
		server.command("effect give @a minecraft:instant_damage 1 0 true", "clear @a minecraft:totem_of_undying 1");
		awaitTotems(1);
		client.await("the nonlethal hit", 10, () -> health() == 14f);
		quietForTicks(start, 20, "Non-player damage started PvP music");
		require(client.onClient(this::activeWarning) == null && audio.cues.size() == 2,
				"Ordinary damage near an inventory move fired the last-totem alert");
		report.observe("14 HP and one manually removed totem produced no alert");
		server.command("clear @a minecraft:totem_of_undying");
		awaitTotems(0);
		heal();

		// Isolate a real last-spare alert without any qualifying combat trigger.
		server.command("clear @a", "give @a minecraft:totem_of_undying 2");
		awaitTotems(2);
		client.await("an equipped totem outside combat", 10, () -> !mainHandEmpty());
		int cue = audio.cues.size();
		server.command("effect give @a minecraft:instant_damage 1 2 true");
		awaitTotems(1);
		expectFlash("one_totem.png", 12, 24);
		checkCue(cue);
		quietForTicks(start, 15, "A standalone warning entered combat");
		report.observe(client.onClient(() -> "totem outside combat, cue only: " + client.snapshot()));
		server.command("effect clear @a", "clear @a minecraft:totem_of_undying");
		awaitTotems(0);
		heal();

		// When low HP and the last spare coincide, prefer the totem image. Either image
		// should still work on its own and the shared sound must play exactly once.
		Path root = client.onClient(() -> (Path) call(client.library(), "getRootFolder"));
		popTotem(true);
		Files.write(root.resolve("low_hp.png"), new byte[0]);
		popTotem(true);
		writePng(root.resolve("low_hp.png"), 40, 20);
		Files.write(root.resolve("one_totem.png"), new byte[0]);
		popTotem(false);
		toggle("Enable warning cues", "warningCuesEnabled", true, false);
	}

	private void popTotem(boolean totemImage) throws Exception {
		// Fill the selected slot and keep a spare. Only the server's death protection
		// can consume the equipped totem between the two inventory observations.
		server.command("clear @a", "give @a minecraft:totem_of_undying 2");
		awaitTotems(2);
		client.await("a totem in the selected slot", 10, () -> !mainHandEmpty());
		RecordingAudioLine regular = startPair("regular.ogg");
		int firstCue = audio.cues.size();
		int nextTrack = audio.count();
		server.command("effect give @a minecraft:instant_damage 1 2 true");
		awaitTotems(1);
		client.await("survival via a consumed totem", 10,
				() -> mainHandEmpty() && health() > 0 && health() < 8 && absorption() > 0);
		report.observe(client.onClient(() -> "totems 2 -> 1, absorption=" + absorption() + " " + client.snapshot()));
		if (totemImage) expectFlash("one_totem.png", 12, 24);
		else expectFlash("low_hp.png", 40, 20);
		RecordingAudioLine heavy = awaitTrack("heavy.ogg", nextTrack);
		awaitClosed(regular);
		client.await("the combined flash to expire", 8, () -> activeWarning() == null);
		checkCue(firstCue);
		require(audio.cues.size() == firstCue + 1, "The same hit played multiple warning sounds");
		server.command("kill @e[type=minecraft:creeper]", "effect clear @a", "clear @a minecraft:totem_of_undying");
		awaitTotems(0);
		client.await("totem effects to clear", 10, () -> absorption() == 0f);
		heal();
		awaitClosed(heavy);
	}

	private boolean mainHandEmpty() throws Exception {
		return (Boolean) call(call(client.player(), "getMainHandItem"), "isEmpty");
	}

	private float absorption() throws Exception {
		return ((Number) call(client.player(), "getAbsorptionAmount")).floatValue();
	}

	private void testPvp() throws Exception {
		// Only the regular fixture has a split. The selected Heavy pool must still play.
		toggle("Seek Mode", "seekMode", false, true);
		int start = audio.count();
		server.command("tag @a add subject", "spawnpoint @a 0 100 0");
		try (Opponent opponent = new Opponent(workspace)) {
			client.await("second client to join (see opponent.log)", 220, opponent::ready);
			server.command("gamemode survival @a", "tp @a[tag=subject] 0.5 100 0.5",
					"tp @a[tag=!subject] 0.5 100 -1.5 0 0");
			client.await("a nearby player", 15, () -> client.livingEntities("RemotePlayer").size() == 1);
			quietForTicks(start, 25, "nearby player alone started PvP");
			opponent.hit(1);
			// The hurt animation and updated health can arrive on separate ticks.
			client.await("one point of player damage", 12, () -> recentDamage() > 0 && health() < 20f);
			report.observe(client.onClient(client::snapshot));
			require(client.onClient(() -> health() == 19f && recentDamage() == 1.0),
					"First player hit should remove exactly 1 HP");
			server.command("tp @a[tag=subject] 0.5 100 0.5");
			quietForTicks(start, 15, "one hit met the two-point threshold");
			opponent.hit(2);
			client.await("the second player hit", 12, () -> recentDamage() > 1.0 && health() < 19f);
			report.observe(client.onClient(client::snapshot));
			require(client.onClient(() -> recentDamage() == 2.0 && health() == 18f), "PvP damage did not accumulate");
			RecordingAudioLine heavy = awaitTrack("heavy.ogg", start);
			server.command("tp @a[tag=subject] 0.5 100 0.5");
			client.await("PvP timer to count down", 8, () -> combatLeft() > 0 && combatLeft() < 2.4);
			opponent.hit(3);
			client.await("third hit to refresh the timer", 8, () -> combatLeft() > 2.55 && health() < 18f);
			require(heavy.isOpen(), "PvP ended before the third hit landed");
			report.observe(client.onClient(client::snapshot));
			require(client.onClient(() -> health() == 17f), "Third player hit should remove exactly 1 HP");
			awaitPvpEnd(heavy);

			// A one-point hit is indistinguishable from the tracker's masked-hit fallback.
			// Strength II raises an unarmed hit to 7 HP. Test the default threshold
			// against both red hearts and absorption with an empty damage window.
			client.onClient(() -> {
				RunningClient.field(client.config(), "playerDamageThresholdHp").setDouble(client.config(), 6.0);
				return null;
			});
			server.command("effect give @a[tag=!subject] minecraft:strength 60 1 true");
			testStrongHit(opponent, 4, false);
			testStrongHit(opponent, 5, true);
			testOutgoingHit();
			server.command("effect clear @a", "kick @a[tag=!subject] Duel complete");
		}
		client.await("opponent to leave", 20, () -> client.livingEntities("RemotePlayer").isEmpty());
		toggle("Seek Mode", "seekMode", true, false);
		heal();
	}

	private void testOutgoingHit() throws Exception {
		heal();
		server.command("effect clear @a", "tp @a[tag=subject] 0.5 100 0.5 180 0",
				"tp @a[tag=!subject] 0.5 100 -1.5 0 0",
				"effect give @a[tag=subject] minecraft:strength 60 1 true");
		client.await("a clean PvP damage window before outgoing hit", 15,
				() -> recentDamage() == 0.0 && recentDealtDamage() == 0.0 && combatLeft() == 0.0);
		int start = audio.count();
		client.prepareHit();
		client.onClient(() -> {
			client.attack();
			return null;
		});
		client.await("outgoing PvP hit to trigger combat", 12,
				() -> recentDealtDamage() >= 6.0 && recentDamage() == 0.0 && combatLeft() > 0);
		report.observe(client.onClient(client::snapshot));
		RecordingAudioLine heavy = awaitTrack("heavy.ogg", start);
		awaitPvpEnd(heavy);
	}

	private void testStrongHit(Opponent opponent, int index, boolean absorbed) throws Exception {
		heal();
		server.command("tp @a[tag=subject] 0.5 100 0.5", "tp @a[tag=!subject] 0.5 100 -1.5 0 0");
		if (absorbed) server.command("effect give @a[tag=subject] minecraft:absorption 30 1 true");
		client.await("a clean PvP damage window", 15,
				() -> recentDamage() == 0.0 && combatLeft() == 0.0 && absorption() == (absorbed ? 8f : 0f));
		int start = audio.count();
		quietForTicks(start, 12, "A new PvP fight started before the opponent attacked");
		report.observe(client.onClient(() -> "before hit: absorption=" + absorption() + " " + client.snapshot()));
		opponent.hit(index);
		client.await("7 HP attributed to a single " + (absorbed ? "absorbed" : "ordinary") + " player hit", 12,
				() -> health() == (absorbed ? 20f : 13f) && absorption() == (absorbed ? 1f : 0f)
						&& recentDamage() == 7.0 && combatLeft() > 0);
		report.observe(client.onClient(() -> "after hit: absorption=" + absorption() + " " + client.snapshot()));
		RecordingAudioLine heavy = awaitTrack("heavy.ogg", start);
		require(client.onClient(() -> health() == (absorbed ? 20f : 13f) && recentDamage() == 7.0),
				"Damage attribution changed while starting heavy PvP music");
		awaitPvpEnd(heavy);
		require(client.onClient(() -> combatLeft() == 0.0
				&& (recentDamage() == 7.0 || recentDamage() == 0.0)
				&& health() == (absorbed ? 20f : 13f)),
				"PvP timeout or damage attribution changed after the hit");
	}

	private void awaitPvpEnd(RecordingAudioLine line) throws Exception {
		// Slow frames are capped by the combat clock. Check the full countdown
		// separately from the wall-clock deadline for closing the audio device.
		client.await("the PvP timeout", 15, () -> {
			if (combatLeft() == 0.0) return true;
			require(line.isOpen(), "PvP ended before its timeout");
			return false;
		});
		awaitClosed(line);
	}

	private double recentDamage() throws Exception {
		return ((Number) call(read(client.state(), "damage"), "getRecentDamageHp")).doubleValue();
	}

	private double recentDealtDamage() throws Exception {
		return ((Number) call(read(client.state(), "damage"), "getRecentDealtDamageHp")).doubleValue();
	}

	private double combatLeft() throws Exception {
		return ((Number) read(client.state(), "playerCombatSecondsLeft")).doubleValue();
	}

	private void testDeathAndRespawn() throws Exception {
		server.command("tp @a 0.5 100 0.5", "spawnpoint @a 0 100 0");
		RecordingAudioLine regular = startPair("regular.ogg");
		Object previous = client.onClient(client::player);
		server.command("kill @a");
		client.await("the death screen hold", 10, () -> (Boolean) read(client.state(), "playerWasDead"));
		require(regular.isOpen(), "Death stopped music before the hold");
		server.command("kill @e[type=minecraft:creeper]");
		client.await("the creepers to disappear before respawn", 15, () -> client.entities("Creeper").isEmpty());
		client.onClient(() -> call(previous, "respawn"));
		client.await("new player after respawn", 15, () -> client.player() != null
				&& client.player() != previous && health() > 0);
		awaitClosed(regular);
		require(regular.wasFlushed() && !regular.wasDrained(), "Respawn failed to discard old playback");
		report.observe("respawn flushes=" + regular.flushCount());
		server.command("gamemode creative @a", "tp @a 0.5 100 0.5");
		quietForTicks(audio.count(), 20, "respawn restarted stale music");
	}

	private void testInvalidSeek() throws Exception {
		// A saved split may outlive the longer version of a song. An unrelated
		// edit must still be savable in Heavy Playlist mode without rounding a weight.
		song(0.4, 1, 0, 2.0);
		client.onClient(() -> call(client.config(), "save"));
		toggle("Debug logging", "debug", true, false);
		client.onClient(() -> {
			Object saved = ((java.util.Map<?, ?>) read(client.savedConfig(), "songSettings"))
					.get("Regular Battle/regular.ogg");
			report.observe("after unrelated save: split=" + read(saved, "seekSeconds") + " weight=" + read(saved, "weight"));
			require(Double.valueOf(2.0).equals(read(saved, "seekSeconds"))
					&& Double.valueOf(0.4).equals(read(saved, "weight")), "Unrelated save changed song settings");
			return null;
		});
		song(50, 1, 0, 0.5);
		toggle("Debug logging", "debug", false, true);
		toggle("Seek Mode", "seekMode", false, true);
		song(50, 1, 0, 2.0);
		int start = audio.count();
		summonCreeper(3);
		summonCreeper(5);
		awaitCreepers(2);
		client.await("invalid timestamp rejection and empty pool notice", 12, () ->
				client.notices("regular.ogg has an invalid split point timestamp").size() == 1
						&& client.notices("No configured Seek Mode songs.").size() == 1
						&& ((java.util.Map<?, ?>) read(client.state(), "battleSeekPoints")).isEmpty());
		report.observe(client.onClient(() -> (String) call(client.notices("No configured Seek Mode songs.").get(0), "getString")));
		quietForTicks(start, 25, "invalid split played audio or fell back to the playlist");
		require(client.onClient(() -> call(client.library(), "playableRegularCount").equals(1)),
				"Bad timestamp blacklisted a valid file");
		server.command("kill @e[type=minecraft:creeper]");
		client.await("the silent encounter to end", 15, () -> !(Boolean) read(client.state(), "battleActive"));
		song(50, 1, 0, 0.5);
	}

	private void testEnabledAndBossRadius() throws Exception {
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
		// Check overlap before waiting for a full audio block, which may take
		// several render ticks on a software-rendered client.
		client.await("overlapping gains in opposite directions", 8, () -> {
			float outgoing = gain(channelPlaying("regular.ogg"));
			float incoming = gain(channelPlaying("heavy.ogg"));
			return regular.isOpen() && outgoing > 0 && incoming > 0 && Math.abs(outgoing + incoming - 1f) < 0.02f;
		});
		report.observe(client.onClient(client::snapshot));
		awaitBossAt(4);
		RecordingAudioLine heavy = awaitTrack("heavy.ogg", heavyIndex);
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

	private void testVanillaMusicMute() throws Exception {
		// Ensure any prior fade finished before measuring baseline.
		client.await("vanilla music gain at baseline 1.0", 10, () -> {
			float gain = ((Number) call(client.state(), "getVanillaMusicGain")).floatValue();
			return gain == 1f && !(Boolean) call(client.state(), "shouldHoldVanillaMusic");
		});

		Object[] musicSetup = client.onClient(() -> {
			Object musicManager = client.musicManager();
			Object soundManager = client.soundManager();
			Object musicDummy = client.dummySoundInstance("MUSIC");
			Object recordsDummy = client.dummySoundInstance("RECORDS");
			RunningClient.field(musicManager, "nextSongDelay").setInt(musicManager, 0);
			call(musicManager, "tick");
			Object realMusic = read(musicManager, "currentMusic");
			boolean realActive = realMusic != null && Boolean.TRUE.equals(
					call(soundManager, "isActive",
							new Class<?>[] {client.type("net.minecraft.client.resources.sounds.SoundInstance")},
							realMusic));

			float baseMusic = client.calculateSoundVolume(musicDummy);
			float baseRecords = client.calculateSoundVolume(recordsDummy);
			Float baseSource = client.calculateSourceVolume(1.0f, "MUSIC");
			float slider = client.musicSliderVolume();
			require(slider > 0.99f, "Expected Music slider at 1.0, got " + slider);
			require(baseMusic > 0.99f, "Expected baseline MUSIC volume > 0.99, got " + baseMusic);
			require(baseRecords > 0.99f, "Expected baseline RECORDS volume > 0.99, got " + baseRecords);
			require(baseSource == null || baseSource.floatValue() > 0.99f,
					"Expected baseline source MUSIC volume > 0.99, got " + baseSource);
			return new Object[] {musicDummy, recordsDummy, realMusic, Boolean.valueOf(realActive)};
		});
		Object musicDummy = musicSetup[0];
		Object recordsDummy = musicSetup[1];
		Object realMusic = musicSetup[2];
		boolean realActive = Boolean.TRUE.equals(musicSetup[3]);
		report.observe("baseline realMusicActive=" + realActive);

		int heavyIndex = audio.count();
		summonBoss(4);
		awaitBossAt(4);
		float[] mid = new float[3];
		client.await("an intermediate vanilla music fade gain", 15, () -> {
			float gain = ((Number) call(client.state(), "getVanillaMusicGain")).floatValue();
			if (gain <= 0.05f || gain >= 0.95f) return false;
			float calcMusic = client.calculateSoundVolume(musicDummy);
			float calcRecords = client.calculateSoundVolume(recordsDummy);
			Float calcSource = client.calculateSourceVolume(1.0f, "MUSIC");
			float slider = client.musicSliderVolume();
			require(Math.abs(calcMusic - gain) < 0.02f,
					"Expected exact 1x scaling mid-fade: gain=" + gain + " calcMusic=" + calcMusic);
			require(calcSource == null || Math.abs(calcSource.floatValue() - gain) < 0.02f,
					"Expected exact 1x source scaling mid-fade: gain=" + gain + " calcSource=" + calcSource);
			require(calcRecords > 0.99f, "RECORDS volume changed during fade: " + calcRecords);
			require(slider > 0.99f, "Music slider option mutated during fade: " + slider);
			mid[0] = gain;
			mid[1] = calcMusic;
			mid[2] = calcRecords;
			return true;
		});
		report.observe("mid-fade gain=" + mid[0] + " calcMusic=" + mid[1] + " calcRecords=" + mid[2]);

		RecordingAudioLine heavy = awaitTrack("heavy.ogg", heavyIndex);
		client.await("vanilla music gain to reach 0.0", 15, () ->
				((Number) call(client.state(), "getVanillaMusicGain")).floatValue() == 0f);
		client.onClient(() -> {
			float calcMusic = client.calculateSoundVolume(musicDummy);
			Float calcSource = client.calculateSourceVolume(1.0f, "MUSIC");
			float calcRecords = client.calculateSoundVolume(recordsDummy);
			float slider = client.musicSliderVolume();
			require(calcMusic == 0f, "Expected MUSIC volume 0.0 when muted, got " + calcMusic);
			require(calcSource == null || calcSource.floatValue() == 0f,
					"Expected source MUSIC volume 0.0 when muted, got " + calcSource);
			require(calcRecords > 0.99f, "RECORDS volume changed while muted: " + calcRecords);
			require(slider > 0.99f, "Music slider option mutated while muted: " + slider);
			require((Boolean) call(client.state(), "shouldHoldVanillaMusic"), "Expected vanilla music held");
			if (realActive) {
				Object soundManager = client.soundManager();
				boolean stillActive = Boolean.TRUE.equals(call(soundManager, "isActive",
						new Class<?>[] {client.type("net.minecraft.client.resources.sounds.SoundInstance")},
						realMusic));
				float realVol = client.calculateSoundVolume(realMusic);
				require(stillActive, "Vanilla music channel was stopped instead of muted in place");
				require(realVol == 0f, "Active vanilla music volume was not 0.0 while muted: " + realVol);
			}

			Object musicManager = client.musicManager();
			call(musicManager, "stopPlaying");
			RunningClient.field(musicManager, "nextSongDelay").setInt(musicManager, 0);
			call(musicManager, "tick");
			require(read(musicManager, "currentMusic") == null, "MusicManager.tick() started music while muted");
			require(((Number) read(musicManager, "nextSongDelay")).intValue() == 0,
					"MusicManager.tick() modified nextSongDelay while muted");
			RunningClient.field(musicManager, "nextSongDelay").setInt(musicManager, 12000);
			report.observe("muted calcMusic=" + calcMusic + " calcRecords=" + calcRecords
					+ " slider=" + slider + " realStillActive=" + realActive);
			return null;
		});

		server.command("kill @e[type=minecraft:wither]");
		client.await("the Wither to disappear", 15, () -> client.livingEntities("WitherBoss").isEmpty());
		awaitClosed(heavy);
		client.await("vanilla music gain to restore to 1.0", 15, () -> {
			float gain = ((Number) call(client.state(), "getVanillaMusicGain")).floatValue();
			return gain == 1f && !(Boolean) call(client.state(), "shouldHoldVanillaMusic");
		});
		client.onClient(() -> {
			float restoredMusic = client.calculateSoundVolume(musicDummy);
			Float restoredSource = client.calculateSourceVolume(1.0f, "MUSIC");
			require(restoredMusic > 0.99f, "Expected restored MUSIC volume > 0.99, got " + restoredMusic);
			require(restoredSource == null || restoredSource.floatValue() > 0.99f,
					"Expected restored source MUSIC volume > 0.99, got " + restoredSource);
			Object musicManager = client.musicManager();
			call(musicManager, "stopPlaying");
			RunningClient.field(musicManager, "nextSongDelay").setInt(musicManager, 12000);
			report.observe("restored calcMusic=" + restoredMusic);
			return null;
		});
	}

	private void checkLoop(RecordingAudioLine track, boolean heavy) throws Exception {
		String section = heavy ? "Heavy" : "Regular";
		try {
			client.await(section + " to loop on the expected side of frame " + SEEK_FRAME, 15, () -> {
				if (track.flushCount() != (heavy ? 1 : 0)) return false;
				require(track.seekFailure() == null, section + " PCM mismatch: " + track.seekFailure());
				long frame = frame(channelPlaying("regular.ogg"));
				return (heavy ? frame >= SEEK_FRAME && frame < 2 * SEEK_FRAME : frame >= 0 && frame < SEEK_FRAME)
						&& track.verifiedSeekLoops() >= 2;
			});
		} finally {
			report.observe(section + " Hz=" + track.lastFrequency() + " bytes=" + track.sectionBytes()
					+ " flushes=" + track.flushCount() + " verified loops=" + track.verifiedSeekLoops()
					+ " PCM error=" + track.seekFailure());
		}
	}

	private void testSeekModeAndDisconnect() throws Exception {
		int firstLine = audio.count();
		summonCreeper(3);
		summonCreeper(5);
		awaitCreepers(2);
		RecordingAudioLine track = awaitTrack("regular.ogg", firstLine);
		checkLoop(track, false);
		summonBoss(4);
		awaitBossAt(4);
		checkLoop(track, true);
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
		client.saveToggle(label, before, after);
		client.onClient(() -> {
			report.observe(label + "=" + read(client.config(), setting));
			require(Boolean.valueOf(after).equals(read(client.config(), setting)), label + " did not apply live");
			require(Boolean.valueOf(after).equals(read(client.savedConfig(), setting)), label + " did not persist when reloaded from disk");
			return null;
		});
	}

	private void quietForTicks(int lines, int ticks, String problem) throws Exception {
		long initial = client.onClient(client::ticks);
		client.await("a quiet interval of " + ticks + " client world ticks", 15, () -> {
			require(audio.count() == lines && audio.openLines().isEmpty(), problem);
			require(!(Boolean) read(client.state(), "battleActive") || (Boolean) read(client.config(), "seekMode"),
					problem + " (combat active with no sound)");
			return client.ticks() - initial >= ticks;
		});
	}

	private RecordingAudioLine awaitTrack(String name, int index) throws Exception {
		client.await(name + " to produce audible PCM", 20, () ->
				audio.count() > index && audio.line(index).hasSignal());
		RecordingAudioLine line = audio.line(index);
		report.observe(name + " " + line.getFormat() + " bytes=" + line.bytesWritten() + " peak=" + line.lastPeak());
		require(line.getFormat().getSampleRate() == 24000f && line.getFormat().getSampleSizeInBits() == 16
				&& line.getFormat().getChannels() == (name.equals("heavy.ogg") ? 2 : 1)
				&& !line.getFormat().isBigEndian(), "Wrong output PCM format for " + name);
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
}
