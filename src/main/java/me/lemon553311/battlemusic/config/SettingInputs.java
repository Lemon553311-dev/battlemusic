package me.lemon553311.battlemusic.config;

import me.lemon553311.battlemusic.audio.MusicChannel;

import java.math.BigDecimal;
import java.util.regex.Pattern;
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

	private static final Pattern TIMESTAMP = Pattern.compile("[0-9]+:[0-5][0-9](?:[.][0-9]+)?");

	static String timestamp(double seconds) {
		BigDecimal[] parts = BigDecimal.valueOf(seconds).abs().divideAndRemainder(BigDecimal.valueOf(60));
		String rest = parts[1].stripTrailingZeros().toPlainString();
		return (seconds < 0 ? "-" : "") + parts[0].toBigInteger() + ":"
				+ (parts[1].intValue() < 10 ? "0" : "") + rest;
	}

	static Double parseTimestamp(String text) {
		String value = text.trim();
		if (!TIMESTAMP.matcher(value).matches()) return null;
		int colon = value.indexOf(':');
		double seconds = new BigDecimal(value.substring(0, colon)).multiply(BigDecimal.valueOf(60))
				.add(new BigDecimal(value.substring(colon + 1))).doubleValue();
		return Double.isFinite(seconds) ? seconds : null;
	}

	static Optional<String> startError(String text) {
		Double seconds = parseTimestamp(text);
		if (seconds == null) return Optional.of("Use m:ss, for example 3:12 or 3:12.5.");
		return seconds <= 100000 ? Optional.empty() : Optional.of("Maximum start time is 1666:40.");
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
				Double seconds = parseTimestamp(text);
				if (seconds == null || seconds <= 0.0) {
					return Optional.of("Enter a timestamp after 0:00, such as 3:12.5, or leave blank.");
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
					return Optional.of("Choose a point before " + timestamp(format.durationSeconds()) + ".");
				}
				return Optional.empty();
			}
		};
	}
}
