package me.lemon553311.battlemusic.config;

import me.lemon553311.battlemusic.audio.MusicChannel;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** Settings input handling shared across Cloth Config versions. */
final class SettingInputs {
	private SettingInputs() {}

	// Cloth saves all entries, including untouched sliders rounded for display.
	static <T> Consumer<T> onChange(T initial, Consumer<T> save) {
		return value -> {
			if (!Objects.equals(initial, value)) save.accept(value);
		};
	}

	static int sliderPosition(double saved) {
		// Keep a small positive weight or volume distinct from the explicit "off" position.
		return saved > 0 ? Math.max(1, (int) Math.round(saved)) : 0;
	}

	static Double parseSeekPoint(String text) {
		try {
			double seconds = Double.parseDouble(text.trim());
			return Double.isFinite(seconds) ? seconds : null;
		} catch (NumberFormatException e) {
			return null;
		}
	}

	static Function<String, Optional<String>> seekValidator(String initial,
			Supplier<CompletableFuture<MusicChannel.TrackFormat>> inspect, Executor client) {
		return new Function<String, Optional<String>>() {
			private boolean started;
			private boolean ready;
			private MusicChannel.TrackFormat format;

			@Override
			public Optional<String> apply(String text) {
				// An existing split may have gone stale after a file replacement.
				// Playback validates it again. Only edits should block saving this screen.
				if (text.trim().isEmpty() || text.trim().equals(initial)) return Optional.empty();
				Double seconds = parseSeekPoint(text);
				if (seconds == null || seconds <= 0.0) {
					return Optional.of("Enter a positive number of seconds or leave the field blank.");
				}
				if (!started) {
					started = true;
					// Cloth can query the same error twice during one render. Publish results
					// on the client thread so both reads see the same validation state.
					inspect.get().whenCompleteAsync((result, failure) -> {
						format = failure == null ? result : null;
						ready = true;
					}, client);
				}
				if (!ready) return Optional.of("Checking the song duration.");
				if (format == null) return Optional.of("Could not read this Ogg Vorbis track.");
				if (!format.supportsSeek(seconds)) {
					return Optional.of(String.format(Locale.ROOT,
							"Choose a point inside this %.3f-second track.", format.durationSeconds()));
				}
				return Optional.empty();
			}
		};
	}
}
