package me.lemon553311.battlemusic.config;

import me.lemon553311.battlemusic.audio.MusicChannel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingInputsTest {
	@TempDir Path temp;

	@Test
	void timestampsRoundTripSavedSecondsAndRejectInvalidInput() {
		assertEquals("3:12", SettingInputs.timestamp(192));
		assertEquals("3:59.5", SettingInputs.timestamp(239.5));
		for (double value : new double[] {0, 0.00001, 59.99, 60, 185.125, 3600, 100000}) {
			assertEquals(value, SettingInputs.parseTimestamp(SettingInputs.timestamp(value)));
		}
		for (String invalid : new String[] {"", "3:6", "0:60", "4:60.5", "-1:23", "1:23.", "192", "NaN", "1666:41"}) {
			assertTrue(SettingInputs.startError(invalid).isPresent(), invalid);
		}
		assertFalse(SettingInputs.startError(" 3:12.5 ").isPresent());
	}

	@Test
	void untouchedSlidersPreserveFractionalValuesAndAllowExplicitZero() {
		BattleMusicConfig config = new BattleMusicConfig();
		config.heavyHealthThreshold = 6.5;
		BattleMusicConfig.SongSetting song = new BattleMusicConfig.SongSetting();
		song.weight = 0.4;
		Consumer<Integer> threshold = SettingInputs.onChange(SettingInputs.sliderPosition(config.heavyHealthThreshold),
				v -> config.heavyHealthThreshold = v);
		Consumer<Integer> weight = SettingInputs.onChange(SettingInputs.sliderPosition(song.weight), v -> song.weight = v);
		threshold.accept(7);
		weight.accept(SettingInputs.sliderPosition(song.weight));
		assertEquals(6.5, config.heavyHealthThreshold);
		assertEquals(0.4, song.weight);
		threshold.accept(8);
		weight.accept(0);
		assertEquals(8, config.heavyHealthThreshold);
		assertEquals(0, song.weight);
	}

	@Test
	void staleSavedSplitDoesNotBlockUnrelatedSavesOrStartInspection() {
		Function<String, Optional<String>> validate = SettingInputs.seekValidator("0:42.5", () -> {
			throw new AssertionError("Should inspect only newly entered valid timestamps");
		}, Runnable::run);
		assertFalse(validate.apply("0:42.5").isPresent());
		assertFalse(validate.apply("").isPresent());
		assertTrue(validate.apply("NaN").isPresent());
		assertTrue(validate.apply("-1").isPresent());
	}

	@Test
	void completedInspectionBecomesVisibleOnlyOnTheClientThread() throws Exception {
		Path song = temp.resolve("replacement.ogg");
		try (InputStream source = getClass().getResourceAsStream("/audio-fixtures/mono.ogg")) {
			Files.copy(source, song);
		}
		MusicChannel.TrackFormat format = MusicChannel.inspectTrack(song).get(5, TimeUnit.SECONDS);
		CompletableFuture<MusicChannel.TrackFormat> result = new CompletableFuture<>();
		Queue<Runnable> tasks = new ArrayDeque<>();
		Function<String, Optional<String>> validate = SettingInputs.seekValidator("0:42.5", () -> result, tasks::add);
		Optional<String> pending = validate.apply("0:00.5");
		assertTrue(pending.isPresent());
		result.complete(format);
		assertEquals(pending, validate.apply("0:00.5"));
		tasks.remove().run();
		assertFalse(validate.apply("0:00.5").isPresent());
		assertTrue(validate.apply("0:01.5").isPresent());
		assertFalse(validate.apply("0:42.5").isPresent());
	}

	@Test
	void exceptionalInspectionBecomesRecoverableValidationError() {
		CompletableFuture<MusicChannel.TrackFormat> rejected = new CompletableFuture<>();
		rejected.completeExceptionally(new IllegalStateException("test failure"));
		Function<String, Optional<String>> validate = SettingInputs.seekValidator("", () -> rejected, Runnable::run);
		assertTrue(validate.apply("0:00.2").get().contains("Could not read"));
		assertFalse(validate.apply("").isPresent());
	}
}
