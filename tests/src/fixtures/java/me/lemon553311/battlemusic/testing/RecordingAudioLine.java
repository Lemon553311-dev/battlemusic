package me.lemon553311.battlemusic.testing;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.Control;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineListener;
import javax.sound.sampled.SourceDataLine;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Records PCM and line lifecycle calls without accessing a sound device. */
public final class RecordingAudioLine implements SourceDataLine {
	private final CountDownLatch holdWrite = new CountDownLatch(1);
	private final CountDownLatch signalWritten = new CountDownLatch(1);
	private final CountDownLatch closed = new CountDownLatch(1);
	private final boolean holdOnSignal;
	private volatile AudioFormat format;
	private volatile int bufferSize;
	private volatile int bytesWritten;
	private volatile byte[] firstSignalChunk;
	private volatile boolean open;
	private volatile boolean running;
	private volatile boolean drained;
	private volatile int flushCount;
	private volatile int lastPeak;
	private volatile double lastFrequency;
	private volatile int sectionBytes;

	// split.ogg has two 12,000-frame sections. A 50 ms window spans exactly
	// 22 or 44 cycles. Keep counting across writes, even short partial writes.
	private static final int WINDOW_FRAMES = 1200;
	private static final int WINDOWS_PER_LOOP = 10;
	private int windowFrames;
	private int windowCrossings;
	private int windowAudible;
	private int previousSample;
	private int windows;
	private volatile int verifiedSeekLoops;
	private volatile String seekFailure;

	public RecordingAudioLine(boolean holdOnSignal) {
		this.holdOnSignal = holdOnSignal;
	}

	@Override
	public void open(AudioFormat format, int bufferSize) {
		this.format = format;
		this.bufferSize = bufferSize;
		open = true;
	}

	@Override
	public void start() {
		running = true;
	}

	@Override
	public int write(byte[] pcm, int offset, int length) {
		// Estimate the first channel's tone independently of the decoder cursor.
		int peak = 0;
		int crossings = 0;
		int previous = 0;
		for (int i = offset; i < offset + length; i += format.getFrameSize()) {
			int sample = (pcm[i] & 255) | (pcm[i + 1] << 8);
			if (previous <= 0 && sample > 0) crossings++;
			peak = Math.max(peak, Math.abs(sample));
			previous = sample;
		}
		int frames = length / format.getFrameSize();
		lastPeak = peak;
		lastFrequency = crossings * (double) format.getSampleRate() / frames;
		recordSection(pcm, offset, length);
		bytesWritten += length;
		if (!hasSignal()) {
			for (int i = offset; i < offset + length; i++) {
				if (pcm[i] != 0) {
					firstSignalChunk = Arrays.copyOfRange(pcm, offset, offset + length);
					signalWritten.countDown();
					break;
				}
			}
		}
		if (holdOnSignal && hasSignal()) awaitPlaybackGate(holdWrite);
		return length;
	}

	private synchronized void recordSection(byte[] pcm, int offset, int length) {
		sectionBytes += length;
		if (seekFailure != null) return;
		if (format.getFrameSize() != 2 || format.getSampleRate() != 24000 || format.getChannels() != 1) {
			seekFailure = "Expected 24 kHz mono split fixture, got " + format;
			return;
		}
		boolean heavy = flushCount != 0;
		int expected = heavy ? 44 : 22;
		for (int i = offset; i < offset + length; i += 2) {
			int sample = (pcm[i] & 255) | (pcm[i + 1] << 8);
			if (previousSample <= 0 && sample > 0) windowCrossings++;
			if (Math.abs(sample) > 100) windowAudible++;
			previousSample = sample;
			if (++windowFrames < WINDOW_FRAMES) continue;
			windows++;
			// The initial Regular loop may be fading in. The Heavy jump has no fade.
			if (heavy || windows > WINDOWS_PER_LOOP) {
				if (windowAudible < WINDOW_FRAMES * 9 / 10 || Math.abs(windowCrossings - expected) > 1) {
					seekFailure = "window " + windows + " expected " + expected * 20 + " Hz, measured "
							+ windowCrossings * 20 + " Hz, audible frames " + windowAudible + "/" + WINDOW_FRAMES;
					return;
				}
				if (windows % WINDOWS_PER_LOOP == 0) verifiedSeekLoops++;
			}
			windowFrames = windowCrossings = windowAudible = 0;
		}
	}

	private static void awaitPlaybackGate(CountDownLatch gate) {
		try {
			if (!gate.await(15, TimeUnit.SECONDS)) {
				throw new IllegalStateException("Recording audio line was left waiting for the test");
			}
		} catch (InterruptedException stopped) {
			Thread.currentThread().interrupt();
		}
	}

	public void releaseWrite() { holdWrite.countDown(); }
	public boolean hasSignal() { return signalWritten.getCount() == 0; }
	public boolean awaitSignal() throws InterruptedException { return signalWritten.await(5, TimeUnit.SECONDS); }
	public boolean awaitClosed() throws InterruptedException { return closed.await(5, TimeUnit.SECONDS); }
	public int lastPeak() { return lastPeak; }
	public double lastFrequency() { return lastFrequency; }
	public int sectionBytes() { return sectionBytes; }
	public int verifiedSeekLoops() { return verifiedSeekLoops; }
	public String seekFailure() { return seekFailure; }
	public int bytesWritten() { return bytesWritten; }
	public byte[] firstSignalChunk() { return firstSignalChunk.clone(); }
	public boolean wasDrained() { return drained; }
	public boolean wasFlushed() { return flushCount > 0; }
	public int flushCount() { return flushCount; }

	@Override public void drain() { drained = true; }
	@Override public synchronized void flush() {
		windowFrames = windowCrossings = windowAudible = previousSample = 0;
		sectionBytes = windows = verifiedSeekLoops = 0;
		seekFailure = null;
		flushCount++;
	}
	@Override public void stop() { running = false; }
	@Override public void close() {
		open = false;
		closed.countDown();
	}

	@Override public boolean isOpen() { return open; }
	@Override public boolean isRunning() { return running; }
	@Override public boolean isActive() { return running; }
	@Override public AudioFormat getFormat() { return format; }
	@Override public int getBufferSize() { return bufferSize; }
	@Override public int getFramePosition() { return bytesWritten / format.getFrameSize(); }
	@Override public long getLongFramePosition() { return getFramePosition(); }
	@Override public long getMicrosecondPosition() { return (long) (getFramePosition() * 1_000_000.0 / format.getFrameRate()); }
	@Override public DataLine.Info getLineInfo() { return new DataLine.Info(SourceDataLine.class, format); }
	@Override public void open(AudioFormat format) { open(format, 0); }
	@Override public void open() { throw new UnsupportedOperationException("An audio format is required"); }
	@Override public int available() { return bufferSize; }
	@Override public float getLevel() { return -1f; }
	@Override public Control[] getControls() { return new Control[0]; }
	@Override public boolean isControlSupported(Control.Type type) { return false; }
	@Override public Control getControl(Control.Type type) { throw new IllegalArgumentException("Unsupported control: " + type); }
	@Override public void addLineListener(LineListener listener) {}
	@Override public void removeLineListener(LineListener listener) {}
}
