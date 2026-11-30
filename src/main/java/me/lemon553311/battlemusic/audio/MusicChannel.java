package me.lemon553311.battlemusic.audio;

import me.lemon553311.battlemusic.BattleMusicClient;

import org.lwjgl.stb.STBVorbisInfo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

import static org.lwjgl.stb.STBVorbis.*;
import static org.lwjgl.system.MemoryUtil.NULL;

/**
 * One playback voice: streams an ogg on a daemon thread via STB Vorbis +
 * javax.sound, independent of Minecraft's OpenAL engine. Gains/fades are
 * advanced by update() on the client tick and only read here.
 */

public class MusicChannel {
	private static final int SAMPLES_PER_CHUNK = 4096; // per channel

	private final AudioEngine engine;
	private final String name;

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
		Thread thread;
		SourceDataLine line;
		long startFrame;
		long firstLineFrame;
		long length;
		long stoppedFrame = -1L;
		boolean activated;
		volatile boolean ready;
		volatile boolean finished;
		volatile boolean completed;

		Playback(Path path, boolean loop) {
			this.path = path;
			this.loop = loop;
		}

		long frame() {
			if (line == null) return stoppedFrame;
			if (!ready || completed) return -1L;
			long position = startFrame + Math.max(0L, line.getLongFramePosition() - firstLineFrame);
			return loop ? position % length : Math.min(position, length - 1);
		}
	}

	public MusicChannel(AudioEngine engine, String name) {
		this.engine = engine;
		this.name = name;
	}

	// A nonnegative resume frame takes precedence over the configured start time.
	public synchronized boolean start(Path path, boolean loop, long startFrame, double startSeconds) {
		if (!engine.isReady() || !MusicLibrary.isPlayable(path) || !Files.isReadable(path)) return false;

		hardStop();
		stoppedFrame = -1L;
		Playback next = new Playback(path, loop);
		next.thread = new Thread(() -> streamLoop(next, startFrame, startSeconds), "battlemusic-" + name);
		next.thread.setDaemon(true);
		playback = next;
		next.thread.start();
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
			else playback.line.start();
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

	private synchronized boolean attachLine(Playback current, SourceDataLine line, long seekFrame, long length) {
		if (playback != current) return false;
		current.startFrame = seekFrame;
		current.firstLineFrame = line.getLongFramePosition();
		current.length = length;
		current.line = line;
		if (!paused) line.start();
		return true;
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
			byte[] fileBytes = Files.readAllBytes(path);
			if (!awaitPlayback(current, false)) return;
			encoded = MemoryUtil.memAlloc(fileBytes.length);
			encoded.put(fileBytes);
			encoded.flip();
			IntBuffer error = stack.mallocInt(1);
			decoder = stb_vorbis_open_memory(encoded, error, null);
			if (decoder == NULL) {
				warnUnplayable(path, fileBytes, fileVersion);
				return;
			}

			int channels;
			int sampleRate;
			STBVorbisInfo info = STBVorbisInfo.malloc();
			try {
				stb_vorbis_get_info(decoder, info);
				channels = info.channels();
				sampleRate = info.sample_rate();
			} finally {
				info.free();
			}
			long length = Integer.toUnsignedLong(stb_vorbis_stream_length_in_samples(decoder));
			if (channels < 1 || channels > 2 || length == 0) {
				BattleMusicClient.LOGGER.warn("[{}] unsupported or empty Vorbis track: {}", name, path);
				MusicLibrary.markUnplayable(path, fileVersion);
				return;
			}

			long seekFrame = startFrame >= 0L ? startFrame : (long) (startSeconds * sampleRate);
			if (seekFrame >= length || (seekFrame > 0L && !stb_vorbis_seek(decoder, (int) seekFrame))) {
				seekFrame = 0L;
				stb_vorbis_seek_start(decoder);
			}
			pcm = MemoryUtil.memAllocShort(SAMPLES_PER_CHUNK * channels);
			int frames = stb_vorbis_get_samples_short_interleaved(decoder, channels, pcm);
			if (frames <= 0) {
				warnUnplayable(path, fileBytes, fileVersion);
				return;
			}

			if (!awaitPlayback(current, false)) return;
			AudioFormat format = new AudioFormat(sampleRate, 16, channels, true, false);
			line = (SourceDataLine) AudioSystem.getLine(new DataLine.Info(SourceDataLine.class, format));
			line.open(format, SAMPLES_PER_CHUNK * channels * 2 * 2);
			if (!attachLine(current, line, seekFrame, length)) return;
			BattleMusicClient.debug("[{}] ready: {} ({} Hz, frame {}, loop={})", name, path.getFileName(),
					sampleRate, seekFrame, current.loop);
			current.ready = true;

			byte[] bytes = new byte[SAMPLES_PER_CHUNK * channels * 2];
			while (awaitPlayback(current, true)) {
				int count = frames * channels;
				float gain = currentGain * outputVolume * trackGain;
				for (int i = 0; i < count; i++) {
					int sample = (int) (pcm.get(i) * gain);
					sample = Math.max(-32768, Math.min(32767, sample));
					bytes[i * 2] = (byte) sample;
					bytes[i * 2 + 1] = (byte) (sample >> 8);
				}
				int written = 0;
				while (written < count * 2 && awaitPlayback(current, true)) {
					written += line.write(bytes, written, count * 2 - written);
				}
				if (!awaitPlayback(current, true)) return;

				pcm.clear();
				frames = stb_vorbis_get_samples_short_interleaved(decoder, channels, pcm);
				if (frames > 0) continue;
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

				stb_vorbis_seek_start(decoder);
				pcm.clear();
				frames = stb_vorbis_get_samples_short_interleaved(decoder, channels, pcm);
				if (frames <= 0) {
					warnUnplayable(path, fileBytes, fileVersion);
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
	private void warnUnplayable(Path path, byte[] fileBytes, BasicFileAttributes fileVersion) {
		if (!MusicLibrary.markUnplayable(path, fileVersion)) return; // already reported this session
		if (looksLikeOpus(fileBytes)) {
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

	private static boolean looksLikeOpus(byte[] bytes) {
		// OpusHead magic in the first Ogg page
		int limit = Math.min(bytes.length, 512) - 8;
		for (int i = 0; i <= limit; i++) {
			if (bytes[i] == 'O' && bytes[i + 1] == 'p' && bytes[i + 2] == 'u' && bytes[i + 3] == 's'
					&& bytes[i + 4] == 'H' && bytes[i + 5] == 'e' && bytes[i + 6] == 'a' && bytes[i + 7] == 'd') {
				return true;
			}
		}
		return false;
	}
}
