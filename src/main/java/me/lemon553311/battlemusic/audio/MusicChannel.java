package me.lemon553311.battlemusic.audio;

import me.lemon553311.battlemusic.BattleMusicClient;

import org.lwjgl.stb.STBVorbisInfo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import static org.lwjgl.stb.STBVorbis.*;
import static org.lwjgl.system.MemoryUtil.NULL;

/**
 * One playback voice: streams an ogg on a daemon thread via STB Vorbis +
 * javax.sound, independent of Minecraft's OpenAL engine. Gains/fades are
 * advanced by update() on the client tick and only read here.
 */

public class MusicChannel {
	private static final int SAMPLES_PER_CHUNK = 4096; // per channel
	// STB retains the entire compressed file for the lifetime of a voice.
	static final int MAX_OGG_BYTES = 128 * 1024 * 1024;
	private static final int MAX_STALLED_WRITES = 25;
	private static final Executor TRACK_INSPECTION = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "battlemusic-track-inspection");
		thread.setDaemon(true);
		return thread;
	});

	private final AudioEngine engine;
	private final String name;
	private final LineFactory lineFactory;

	private volatile float currentGain = 0f;  // 0..1, pre-master
	private volatile float targetGain = 0f;
	private float fadeRate = 0f;               // gain units per second
	private boolean stopWhenSilent = false;
	private volatile float outputVolume = 1f;
	// folder volume * per-song volume from config
	private volatile float trackGain = 1f;

	private volatile Playback playback;
	private volatile boolean paused;
	private volatile int pauseGeneration;
	private long stoppedFrame = -1L;

	// Each worker owns its own status and audio line. The channel monitor
	// serializes attaching, pausing and stopping the current line.
	private static final class Playback {
		final Path path;
		final boolean loop;
		final Double seekSeconds;
		final boolean startHeavy;
		Thread thread;
		SourceDataLine line;
		BasicFileAttributes fileVersion;
		long startFrame;
		long firstLineFrame;
		long length;
		long sectionStart;
		long sectionEnd;
		long splitFrame;
		long stoppedFrame = -1L;
		boolean activated;
		volatile boolean heavyRequested;
		volatile boolean ready;
		volatile boolean finished;
		volatile boolean completed;
		volatile boolean invalidSeekPoint;
		volatile boolean outputFailed;

		Playback(Path path, boolean loop, Double seekSeconds, boolean startHeavy) {
			this.path = path;
			this.loop = loop;
			this.seekSeconds = seekSeconds;
			this.startHeavy = startHeavy;
		}

		long frame() {
			if (line == null) return stoppedFrame;
			if (!ready || completed) return -1L;
			if (heavyRequested) return splitFrame;
			long position = startFrame + Math.max(0L, line.getLongFramePosition() - firstLineFrame);
			return loop ? sectionStart + (position - sectionStart) % (sectionEnd - sectionStart)
					: Math.min(position, sectionEnd - 1);
		}
	}

	public static final class TrackFormat {
		private final int channels;
		private final int sampleRate;
		private final long length;

		TrackFormat(int channels, int sampleRate, long length) {
			this.channels = channels;
			this.sampleRate = sampleRate;
			this.length = length;
		}

		private boolean isPlayable() {
			return channels >= 1 && channels <= 2 && sampleRate > 0 && length > 0;
		}

		public boolean supportsSeek(double seconds) {
			long frame = (long) (seconds * sampleRate);
			return Double.isFinite(seconds) && seconds < durationSeconds() && frame > 0 && frame < length;
		}

		public double durationSeconds() {
			return (double) length / sampleRate;
		}
	}

	/** Inspect a song for the Songs screen without opening an output line or blocking the UI. */
	public static CompletableFuture<TrackFormat> inspectTrack(Path path) {
		return CompletableFuture.supplyAsync(() -> {
			ByteBuffer encoded = null;
			long decoder = NULL;
			try (MemoryStack stack = MemoryStack.stackPush()) {
				encoded = readEncoded(path, Files.readAttributes(path, BasicFileAttributes.class));
				if (encoded == null) return null;
				decoder = stb_vorbis_open_memory(encoded, stack.mallocInt(1), null);
				if (decoder != NULL) {
					TrackFormat format = readTrackFormat(decoder);
					if (format.isPlayable()) return format;
				}
			} catch (Exception | LinkageError e) {
				BattleMusicClient.debug("Could not inspect song {}: {}", path, e.toString());
			} finally {
				if (decoder != NULL) stb_vorbis_close(decoder);
				if (encoded != null) MemoryUtil.memFree(encoded);
			}
			return null;
		}, TRACK_INSPECTION);
	}

	// Read directly into one fixed native buffer. A replacement or growing file
	// cannot expand that allocation, even if it changes after the size check.
	private static ByteBuffer readEncoded(Path path, BasicFileAttributes version) throws IOException {
		long length = version.size();
		if (!version.isRegularFile() || length <= 0 || length > MAX_OGG_BYTES) {
			if (MusicLibrary.markUnplayable(path, version)) {
				BattleMusicClient.LOGGER.warn("Skipping {} ({} bytes). Expected a nonempty Ogg file up to {} MiB.",
						path, length, MAX_OGG_BYTES / (1024 * 1024));
			}
			return null;
		}
		ByteBuffer encoded;
		try {
			encoded = MemoryUtil.memAlloc((int) length);
		} catch (OutOfMemoryError unavailable) {
			throw new IOException("Could not allocate " + length + " bytes for " + path, unavailable);
		}
		try (FileChannel input = FileChannel.open(path)) {
			while (encoded.hasRemaining()) {
				if (input.read(encoded) <= 0) throw new IOException("Incomplete read of " + path);
			}
			if (input.size() != length) throw new IOException("File size changed while reading " + path);
			encoded.flip();
			return encoded;
		} catch (IOException | RuntimeException | Error failure) {
			MemoryUtil.memFree(encoded);
			throw failure;
		}
	}

	private static TrackFormat readTrackFormat(long decoder) {
		STBVorbisInfo info = STBVorbisInfo.malloc();
		try {
			stb_vorbis_get_info(decoder, info);
			return new TrackFormat(info.channels(), info.sample_rate(),
					Integer.toUnsignedLong(stb_vorbis_stream_length_in_samples(decoder)));
		} finally {
			info.free();
		}
	}

	public MusicChannel(AudioEngine engine, String name) {
		this(engine, name, MusicChannel::systemLine);
	}

	@FunctionalInterface
	interface LineFactory {
		SourceDataLine get(DataLine.Info info) throws LineUnavailableException;
	}

	MusicChannel(AudioEngine engine, String name, LineFactory lineFactory) {
		this.engine = engine;
		this.name = name;
		this.lineFactory = lineFactory;
	}

	private static SourceDataLine systemLine(DataLine.Info info) throws LineUnavailableException {
		return (SourceDataLine) AudioSystem.getLine(info);
	}

	// A nonnegative resume frame takes precedence over the configured start time.
	public boolean start(Path path, boolean loop, long startFrame, double startSeconds) {
		return startPlayback(new Playback(path, loop, null, false), startFrame, startSeconds);
	}

	public boolean startSeek(Path path, double seekSeconds, boolean heavy, long startFrame) {
		return startPlayback(new Playback(path, true, seekSeconds, heavy), startFrame, 0.0);
	}

	private synchronized boolean startPlayback(Playback next, long startFrame, double startSeconds) {
		if (!engine.isReady() || !MusicLibrary.isPlayable(next.path) || !Files.isReadable(next.path)) return false;

		hardStop();
		stoppedFrame = -1L;
		next.thread = new Thread(() -> streamLoop(next, startFrame, startSeconds), "battlemusic-" + name);
		next.thread.setDaemon(true);
		playback = next;
		next.thread.start();
		return true;
	}

	public synchronized boolean jumpToHeavy() {
		Playback current = playback;
		if (current == null || !current.ready || current.seekSeconds == null) return false;
		if (current.sectionStart != current.splitFrame && !current.heavyRequested) {
			current.heavyRequested = true;
			// Wake any blocked write. The worker discards queued Regular samples
			// and restarts the line only after seeking the decoder.
			current.line.stop();
		}
		return true;
	}

	public synchronized void fadeTo(float target, double seconds, boolean stopAtZero) {
		targetGain = Math.max(0f, Math.min(1f, target));
		stopWhenSilent = stopAtZero && targetGain == 0f;
		if (seconds <= 0.0) {
			currentGain = targetGain;
			fadeRate = 0f;
		} else {
			fadeRate = (float) (Math.abs(targetGain - currentGain) / seconds);
		}
		if (targetGain > 0f && playback != null) {
			playback.activated = true;
			notifyAll();
		}
	}

	public synchronized void hardStop() {
		targetGain = 0f;
		currentGain = 0f;
		stopWhenSilent = false;
		stopThread();
	}

	public synchronized void setPaused(boolean paused) {
		if (this.paused == paused) return;
		this.paused = paused;
		pauseGeneration++;
		if (playback != null && playback.line != null) {
			if (paused) playback.line.stop();
			else if (!playback.heavyRequested) playback.line.start();
		}
		notifyAll();
	}

	public void setOutputVolume(float volume) {
		outputVolume = Math.max(0f, Math.min(1f, volume));
	}

	public void setTrackGain(float gain) {
		trackGain = Math.max(0f, gain);
	}

	public synchronized void update(double dtSeconds) {
		if (paused) return;
		if (currentGain != targetGain) {
			float step = (float) (fadeRate * dtSeconds);
			if (currentGain < targetGain) {
				currentGain = Math.min(targetGain, currentGain + step);
			} else {
				currentGain = Math.max(targetGain, currentGain - step);
			}
		}
		if (stopWhenSilent && currentGain <= 0.0001f) {
			hardStop();
		}
	}

	public boolean isAudible() {
		return isReady() && !paused && currentGain * outputVolume * trackGain > 0.0001f;
	}

	/** True while this channel is actively outputting a non-muted track (independent of MC's slider). */
	public boolean hasActiveTrack() {
		return isReady() && !paused && currentGain * trackGain > 0.0001f;
	}

	public float getCurrentGain() {
		return currentGain;
	}

	public float getTargetGain() {
		return targetGain;
	}

	public Path getLoaded() {
		Playback current = playback;
		return current == null ? null : current.path;
	}

	public Double getSeekSeconds() {
		Playback current = playback;
		return current == null ? null : current.seekSeconds;
	}

	public BasicFileAttributes getFileVersion() {
		Playback current = playback;
		return current != null && current.ready ? current.fileVersion : null;
	}

	public boolean hasInvalidSeekPoint() {
		Playback current = playback;
		return current != null && current.invalidSeekPoint;
	}

	public boolean hasOutputFailure() {
		Playback current = playback;
		return current != null && current.outputFailed;
	}

	public synchronized long getPlaybackFrame() {
		return playback == null ? stoppedFrame : playback.frame();
	}

	/** This track has both a working output line and decoded samples. */
	public boolean isReady() {
		Playback current = playback;
		return current != null && current.ready && !current.finished;
	}

	public boolean isFinished() {
		Playback current = playback;
		return current == null || current.finished;
	}

	public boolean completedNaturally() {
		Playback current = playback;
		return current != null && current.finished && current.completed;
	}

	private synchronized void stopThread() {
		Playback current = playback;
		if (current == null) return;
		playback = null;
		if (current.line != null) {
			// Stopping the line wakes a blocked write or drain and freezes the
			// device's playback position before discarding queued samples.
			current.line.stop();
			current.stoppedFrame = current.frame();
			current.line.flush();
			current.line = null;
		}
		stoppedFrame = current.stoppedFrame;
		current.thread.interrupt();
		notifyAll();
	}

	private synchronized boolean awaitPlayback(Playback current, boolean requireActivation) throws InterruptedException {
		while (playback == current && (paused || (requireActivation && !current.activated))) {
			wait();
		}
		return playback == current;
	}

	private synchronized boolean attachLine(Playback current, SourceDataLine line, long seekFrame) {
		if (playback != current) return false;
		current.startFrame = seekFrame;
		current.firstLineFrame = line.getLongFramePosition();
		current.line = line;
		if (!paused) line.start();
		return true;
	}

	private synchronized boolean applyHeavyJump(Playback current, SourceDataLine line) {
		if (playback != current) return false;
		line.flush();
		current.sectionStart = current.splitFrame;
		current.sectionEnd = current.length;
		current.startFrame = current.splitFrame;
		current.firstLineFrame = line.getLongFramePosition();
		current.heavyRequested = false;
		if (!paused) line.start();
		return true;
	}

	private static boolean seek(long decoder, long frame) {
		return frame == 0L ? stb_vorbis_seek_start(decoder) : stb_vorbis_seek(decoder, (int) frame);
	}

	private static int decode(long decoder, int channels, ShortBuffer pcm, long remainingFrames) {
		pcm.clear();
		pcm.limit((int) Math.min(remainingFrames, pcm.capacity() / channels) * channels);
		return pcm.hasRemaining() ? stb_vorbis_get_samples_short_interleaved(decoder, channels, pcm) : 0;
	}

	private void writeChunk(Playback current, SourceDataLine line, byte[] bytes, int length)
			throws InterruptedException, LineUnavailableException {
		int written = 0;
		int stalled = 0;
		while (written < length && awaitPlayback(current, true) && !current.heavyRequested) {
			int generation = pauseGeneration;
			int n = line.write(bytes, written, length - written);
			if (n > 0) {
				written += n;
				stalled = 0;
			} else if (playback != current || current.heavyRequested) {
				return;
			} else if (paused || generation != pauseGeneration) {
				// Pausing can release a blocked write without consuming any samples.
				stalled = 0;
			} else if (!line.isOpen() || ++stalled >= MAX_STALLED_WRITES) {
				// Let the state machine retry the device. The track is still valid.
				throw new LineUnavailableException("Audio output stopped accepting samples");
			} else {
				Thread.sleep(10L);
			}
		}
	}

	private void streamLoop(Playback current, long startFrame, double startSeconds) {
		Path path = current.path;
		long decoder = NULL;
		SourceDataLine line = null;
		ShortBuffer pcm = null;
		ByteBuffer encoded = null;

		try (MemoryStack stack = MemoryStack.stackPush()) {
			// stb's filename API cannot open all Unicode paths on Windows.
			BasicFileAttributes fileVersion = Files.readAttributes(path, BasicFileAttributes.class);
			encoded = readEncoded(path, fileVersion);
			if (encoded == null || !awaitPlayback(current, false)) return;
			IntBuffer error = stack.mallocInt(1);
			decoder = stb_vorbis_open_memory(encoded, error, null);
			if (decoder == NULL) {
				warnUnplayable(path, encoded, fileVersion);
				return;
			}

			TrackFormat track = readTrackFormat(decoder);
			if (!track.isPlayable()) {
				BattleMusicClient.LOGGER.warn("[{}] unsupported or empty Vorbis track: {}", name, path);
				MusicLibrary.markUnplayable(path, fileVersion);
				return;
			}

			int channels = track.channels;
			int sampleRate = track.sampleRate;
			current.fileVersion = fileVersion;
			current.length = track.length;
			current.sectionEnd = track.length;
			if (current.seekSeconds != null) {
				if (!track.supportsSeek(current.seekSeconds)) {
					current.invalidSeekPoint = true;
					return;
				}
				current.splitFrame = (long) (current.seekSeconds * sampleRate);
				if (current.startHeavy) current.sectionStart = current.splitFrame;
				else current.sectionEnd = current.splitFrame;
			}

			long cursor = startFrame >= 0L ? startFrame : (long) (startSeconds * sampleRate);
			if (cursor < current.sectionStart || cursor >= current.sectionEnd) cursor = current.sectionStart;
			if (cursor > 0L && !seek(decoder, cursor)) {
				cursor = current.sectionStart;
				if (!seek(decoder, cursor)) {
					warnUnplayable(path, encoded, fileVersion);
					return;
				}
			}

			pcm = MemoryUtil.memAllocShort(SAMPLES_PER_CHUNK * channels);
			int frames = decode(decoder, channels, pcm,
					current.seekSeconds == null ? SAMPLES_PER_CHUNK : current.sectionEnd - cursor);
			if (frames <= 0) {
				warnUnplayable(path, encoded, fileVersion);
				return;
			}

			if (!awaitPlayback(current, false)) return;
			AudioFormat format = new AudioFormat(sampleRate, 16, channels, true, false);
			// Java Sound initializes lazily. Report device setup failures separately
			// from bad Vorbis data and leave the song eligible for retries.
			try {
				line = lineFactory.get(new DataLine.Info(SourceDataLine.class, format));
				line.open(format, SAMPLES_PER_CHUNK * channels * 2 * 2);
				if (!attachLine(current, line, cursor)) return;
			} catch (LineUnavailableException | RuntimeException | LinkageError e) {
				current.outputFailed = true;
				throw e;
			}
			BattleMusicClient.debug("[{}] ready: {} ({} Hz, frame {}, loop={})", name, path.getFileName(),
					sampleRate, cursor, current.loop);
			current.ready = true;

			byte[] bytes = new byte[SAMPLES_PER_CHUNK * channels * 2];
			while (awaitPlayback(current, true)) {
				if (current.heavyRequested) {
					cursor = current.splitFrame;
					if (!seek(decoder, cursor)) {
						warnUnplayable(path, encoded, fileVersion);
						return;
					}
					frames = decode(decoder, channels, pcm, current.length - cursor);
					if (frames <= 0) {
						warnUnplayable(path, encoded, fileVersion);
						return;
					}
					if (!applyHeavyJump(current, line)) return;
					continue;
				}
				int count = frames * channels;
				float gain = currentGain * outputVolume * trackGain;
				for (int i = 0; i < count; i++) {
					int sample = (int) (pcm.get(i) * gain);
					sample = Math.max(-32768, Math.min(32767, sample));
					bytes[i * 2] = (byte) sample;
					bytes[i * 2 + 1] = (byte) (sample >> 8);
				}
				try {
					writeChunk(current, line, bytes, count * 2);
				} catch (LineUnavailableException | RuntimeException | LinkageError e) {
					current.outputFailed = true;
					throw e;
				}
				if (!awaitPlayback(current, true)) return;
				if (current.heavyRequested) continue;

				cursor += frames;
				frames = decode(decoder, channels, pcm,
						current.seekSeconds == null ? SAMPLES_PER_CHUNK : current.sectionEnd - cursor);
				if (frames > 0) continue;
				if (current.seekSeconds != null && cursor < current.sectionEnd) {
					warnUnplayable(path, encoded, fileVersion);
					return;
				}
				if (!current.loop) {
					// Preserve the queued tail, including when interrupted by a pause.
					while (awaitPlayback(current, true)) {
						int generation = pauseGeneration;
						line.drain();
						synchronized (this) {
							if (playback != current) return;
							if (!paused && generation == pauseGeneration) {
								current.completed = true;
								return;
							}
						}
					}
					return;
				}

				cursor = current.sectionStart;
				frames = seek(decoder, cursor) ? decode(decoder, channels, pcm, current.sectionEnd - cursor) : 0;
				if (frames <= 0) {
					warnUnplayable(path, encoded, fileVersion);
					return;
				}
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Exception | LinkageError e) {
			if (playback == current) BattleMusicClient.LOGGER.warn("[{}] playback error for {}", name, path, e);
		} finally {
			synchronized (this) {
				if (current.line != null) {
					current.stoppedFrame = current.frame();
					current.line = null;
				}
				current.ready = false;
			}
			try {
				if (line != null) line.close();
			} finally {
				if (pcm != null) MemoryUtil.memFree(pcm);
				if (decoder != NULL) stb_vorbis_close(decoder);
				if (encoded != null) MemoryUtil.memFree(encoded);
				current.finished = true;
			}
		}
	}

	// decode-failure diagnostics. most common real-world cause: an "ogg" that is
	// actually Ogg OPUS (youtube rippers produce these). reported once per file
	// per session; the blacklist keeps the picker off the file afterwards.
	private void warnUnplayable(Path path, ByteBuffer encoded, BasicFileAttributes fileVersion) {
		if (!MusicLibrary.markUnplayable(path, fileVersion)) return; // already reported this session
		byte[] header = new byte[Math.min(encoded.remaining(), 512)];
		encoded.duplicate().get(header);
		if (new String(header, StandardCharsets.ISO_8859_1).contains("OpusHead")) {
			BattleMusicClient.LOGGER.warn(
					"[{}] '{}' is an Ogg OPUS file, not Ogg VORBIS, so it cannot be played. "
							+ "Re-encode it, e.g.: ffmpeg -i \"{}\" -c:a libvorbis \"{}\" . "
							+ "Skipping this file until the file or music folder changes.",
					name, path.getFileName(), path.getFileName(),
					path.getFileName().toString().replaceFirst("\\.ogg$", "") + "-vorbis.ogg");
		} else {
			BattleMusicClient.LOGGER.warn(
					"[{}] '{}' could not be decoded as Ogg Vorbis (corrupt file, or another format renamed to .ogg?). "
							+ "Skipping this file until the file or music folder changes.",
					name, path.getFileName());
		}
	}
}
