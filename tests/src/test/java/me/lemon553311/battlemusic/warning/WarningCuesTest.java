package me.lemon553311.battlemusic.warning;

import me.lemon553311.battlemusic.audio.MusicLibrary;
import me.lemon553311.battlemusic.config.BattleMusicConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class WarningCuesTest {
	@TempDir Path root;
	private final BattleMusicConfig config = new BattleMusicConfig();

	@Test
	void createsOnlyEmptyExamplesAndNeverOverwritesAnImport() throws Exception {
		WarningFiles.createPlaceholders(root);
		for (String name : new String[] {"low_hp.png", "one_totem.png", "warning_cue.ogg"}) {
			Path path = root.resolve(name);
			assertEquals(0, Files.size(path));
			assertFalse(WarningFiles.supplied(path));
			Files.write(path, new byte[] {1, 2, 3});
		}
		WarningFiles.createPlaceholders(root);
		for (String name : new String[] {"low_hp.png", "one_totem.png", "warning_cue.ogg"}) {
			Path path = root.resolve(name);
			assertTrue(WarningFiles.supplied(path));
			assertArrayEquals(new byte[] {1, 2, 3}, Files.readAllBytes(path));
		}
		MusicLibrary library = new MusicLibrary(root);
		library.ensureFolders();
		library.rescan();
		assertEquals(0, library.regularCount());
		assertEquals(0, library.heavyCount());
	}

	@Test
	void rejectsBadOrOversizedPngHeadersBeforeDecoding() throws Exception {
		Path file = root.resolve("low_hp.png");
		assertFalse(WarningFiles.supplied(file));
		Files.write(file, new byte[] {1, 2, 3});
		assertThrows(IOException.class, () -> WarningFiles.readPng(file));
		byte[] header = ByteBuffer.allocate(24).putLong(0x89504E470D0A1A0AL)
				.putInt(13).putInt(0x49484452).putInt(8192).putInt(8192).array();
		Files.write(file, header);
		assertThrows(IOException.class, () -> WarningFiles.readPng(file));
	}

	@Test
	void preservesAspectRatioWithinTheSelectedScreenArea() {
		assertEquals(2.0f, WarningFlash.scale(50, 1600, 900, 400, 100), 0.0001);
		assertEquals(1.125f, WarningFlash.scale(50, 1600, 900, 100, 400), 0.0001);
		assertEquals(0f, WarningFlash.scale(0, 1600, 900, 400, 100));
	}

	@Test
	void transitionsHoldsAndFadesToInvisible() {
		config.warningStartTransparency = 90;
		config.warningEndTransparency = 20;
		config.warningTransitionSeconds = 2;
		config.warningHoldSeconds = 1;
		config.warningFadeSeconds = 4;
		assertEquals(7, WarningFlash.duration(config));
		assertEquals(0.1, WarningFlash.opacity(config, 0), 0.0001);
		assertEquals(0.45, WarningFlash.opacity(config, 1), 0.0001);
		assertEquals(0.8, WarningFlash.opacity(config, 2.5), 0.0001);
		assertEquals(0.4, WarningFlash.opacity(config, 5), 0.0001);
		assertEquals(0, WarningFlash.opacity(config, 7));
	}

	@Test
	void zeroDurationStagesAreSkippedWithoutDividingByZero() {
		config.warningTransitionSeconds = 0;
		config.warningHoldSeconds = 1;
		config.warningFadeSeconds = 0;
		assertEquals(0.7, WarningFlash.opacity(config, 0), 0.0001);
		assertEquals(0, WarningFlash.opacity(config, 1));
		config.warningHoldSeconds = 0;
		assertEquals(0, WarningFlash.opacity(config, 0));
	}

	@Test
	void transitionCanAlsoBecomeMoreTransparent() {
		config.warningStartTransparency = 0;
		config.warningEndTransparency = 100;
		assertEquals(1, WarningFlash.opacity(config, 0));
		assertEquals(0.5, WarningFlash.opacity(config, 1.5));
		assertEquals(0, WarningFlash.opacity(config, 3.5));
	}
}
