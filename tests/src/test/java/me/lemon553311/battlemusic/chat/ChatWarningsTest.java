package me.lemon553311.battlemusic.chat;

import me.lemon553311.battlemusic.BattleMusicClient;
import me.lemon553311.battlemusic.audio.MusicLibrary;
import me.lemon553311.battlemusic.chat.ChatWarnings.Problem;
import me.lemon553311.battlemusic.config.BattleMusicConfig;
import me.lemon553311.battlemusic.platform.Platform;
import me.lemon553311.battlemusic.warning.WarningFiles;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ChatWarningsTest {
	@TempDir Path temp;
	private MusicLibrary library;
	private final BattleMusicConfig config = new BattleMusicConfig();
	private final List<Problem> warnings = new ArrayList<>();
	private ChatWarnings chat;

	@BeforeEach
	void setUp() {
		Platform.setRoot(temp);
		BattleMusicClient.setConfig(config);
		library = new MusicLibrary(temp.resolve("battlemusic"));
		library.ensureFolders();
		WarningFiles.createPlaceholders(library.getRootFolder());
		library.rescan();
		chat = new ChatWarnings(config, library, (problem, file) -> warnings.add(problem));
	}

	private void ticks(int count, boolean inWorld, boolean audioFailed) {
		for (int i = 0; i < count; i++) chat.tick(inWorld, audioFailed);
	}

	@Test
	void tutorialWaitsForWorldAndDoesNotRepeatOnRetryOrReconnect() {
		ticks(400, false, false);
		ticks(19, true, false);
		assertTrue(warnings.isEmpty());
		ticks(500, true, false);
		ticks(5, false, false);
		ticks(500, true, false);
		chat.checkLibrary(true);
		assertEquals(List.of(Problem.EMPTY), warnings);
	}

	@Test
	void disabledWarningsStaySilentWithoutConsumingFutureNotices() {
		config.chatWarnings = false;
		ticks(300, true, true);
		chat.report(Problem.BAD_SEEK, temp);
		assertTrue(warnings.isEmpty());
		config.save();
		assertFalse(BattleMusicConfig.load().chatWarnings);
		config.chatWarnings = true;
		config.enabled = false;
		ticks(300, true, true);
		chat.report(Problem.CUE, temp);
		assertTrue(warnings.isEmpty());
		config.enabled = true;
		ticks(200, true, true);
		assertEquals(List.of(Problem.AUDIO, Problem.EMPTY), warnings);
	}

	@Test
	void damagedConfigReportsOnceAndLeavesOriginalIntact() throws Exception {
		Path file = Files.createDirectories(temp.resolve("config")).resolve("battlemusic.json");
		Files.writeString(file, "{broken");
		BattleMusicConfig recovered = BattleMusicConfig.load();
		chat = new ChatWarnings(recovered, library, (problem, path) -> warnings.add(problem));
		ticks(500, true, false);
		assertEquals(List.of(Problem.CONFIG, Problem.EMPTY), warnings);
		assertEquals("{broken", Files.readString(file));
	}

	@Test
	void onePopulatedPlaylistIsEnoughAndDecodeFailuresAreNotZeroWeight() throws Exception {
		Path file = Files.createFile(library.getRootFolder().resolve("Heavy Battle/test.ogg"));
		library.rescan();
		chat.checkLibrary(false);
		MusicLibrary.markUnplayable(file);
		chat.checkLibrary(false);
		assertTrue(warnings.isEmpty());
		BattleMusicConfig.SongSetting song = new BattleMusicConfig.SongSetting();
		config.songSettings.put(library.keyFor(file), song);
		song.weight = 0;
		chat.checkLibrary(false);
		chat.checkLibrary(true);
		assertEquals(List.of(Problem.ZERO_FREQUENCY), warnings);
	}

	@Test
	void seekModeNeedsAConfiguredSongAndDeduplicatesRetries() throws Exception {
		Path file = Files.createFile(library.getRootFolder().resolve("Regular Battle/test.ogg"));
		library.rescan();
		config.seekMode = true;
		BattleMusicConfig.SongSetting song = new BattleMusicConfig.SongSetting();
		song.seekSeconds = 12.5;
		config.songSettings.put(library.keyFor(file), song);
		ticks(100, true, false);
		assertTrue(warnings.isEmpty());
		song.seekSeconds = null;
		ticks(120, true, false);
		chat.checkLibrary(true);
		assertEquals(List.of(Problem.EMPTY_SEEK), warnings);
	}

	@Test
	void distinctFilesAndFailureTypesAreIndependent() {
		Path track = temp.resolve("Regular Battle/a.ogg");
		chat.report(Problem.BAD_TRACK, track);
		chat.report(Problem.BAD_TRACK, track);
		chat.report(Problem.BAD_TRACK, temp.resolve("Heavy Battle/a.ogg"));
		chat.report(Problem.BAD_SEEK, track);
		chat.report(Problem.CUE, temp.resolve("low_hp.png"));
		chat.report(Problem.CUE, temp.resolve("low_hp.png"));
		assertEquals(List.of(Problem.BAD_TRACK, Problem.BAD_TRACK, Problem.BAD_SEEK, Problem.CUE), warnings);
	}
}
