package me.lemon553311.battlemusic.chat;

import me.lemon553311.battlemusic.audio.MusicLibrary;
import me.lemon553311.battlemusic.config.BattleMusicConfig;

import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BiConsumer;

/** Client-thread diagnostics. A session lasts until the game closes, across reconnects. */
public final class ChatWarnings {
	public enum Problem {
		CONFIG, AUDIO, EMPTY, ZERO_FREQUENCY, EMPTY_SEEK, BAD_SEEK, BAD_TRACK, PLAYBACK, CUE
	}

	private final BattleMusicConfig config;
	private final MusicLibrary library;
	private final BiConsumer<Problem, Path> display;
	private final EnumMap<Problem, Set<Path>> shown = new EnumMap<>(Problem.class);
	private int checkIn = 20;

	public ChatWarnings(BattleMusicConfig config, MusicLibrary library, BiConsumer<Problem, Path> display) {
		this.config = config;
		this.library = library;
		this.display = display;
	}

	public void tick(boolean inWorld, boolean audioFailed) {
		if (!inWorld || !enabled()) {
			checkIn = 20;
			return;
		}
		// Let the joining client finish resetting its chat. Recheck on changes
		// without walking folders on every client tick.
		if (--checkIn > 0) return;
		checkIn = 100;
		if (config.usingRecoveryDefaults()) report(Problem.CONFIG, null);
		if (audioFailed) report(Problem.AUDIO, null);
		library.rescanIfChanged();
		checkLibrary(false);
	}

	public void checkLibrary(boolean emptySeek) {
		if (!enabled()) return;
		if (library.regularCount() == 0 && library.heavyCount() == 0) {
			report(Problem.EMPTY, null);
		} else if (library.allFrequenciesZero()) {
			report(Problem.ZERO_FREQUENCY, null);
		} else if (emptySeek || (config.seekMode && library.seekPoints().isEmpty())) {
			report(Problem.EMPTY_SEEK, null);
		}
	}

	public void report(Problem problem, Path file) {
		if (!enabled()) return;
		// A broken track (or cue) can be retried many times. Different files
		// are independent, even when they share the same base name.
		if (shown.computeIfAbsent(problem, ignored -> new HashSet<>()).add(file)) {
			display.accept(problem, file);
		}
	}

	private boolean enabled() {
		return config.enabled && config.chatWarnings;
	}
}
