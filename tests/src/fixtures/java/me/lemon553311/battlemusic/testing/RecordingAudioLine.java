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
	private volatile int lowChunks;
	private volatile int highChunks;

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
		// Only classify sufficiently long audible blocks of the split fixture.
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
		if (frames >= 1024 && peak > 100) {
			if (Math.abs(lastFrequency - 440) < 30) lowChunks++;
			if (Math.abs(lastFrequency - 880) < 30) highChunks++;
		}
		sectionBytes += length;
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

	private static void awaitPlaybackGate(CountDownLatch gate) {
		try {
			if (!gate.await(15, TimeUnit.SECONDS)) {
				throw new IllegalStateException("Recording audio line was left waiting for the test");
			}
		} catch (InterruptedException stopped) {
			Thread.currentThread().interrupt();
		}
	}

	public boolean hasSignal() { return signalWritten.getCount() == 0; }
	public boolean awaitSignal() throws InterruptedException { return signalWritten.await(5, TimeUnit.SECONDS); }
	public boolean awaitClosed() throws InterruptedException { return closed.await(5, TimeUnit.SECONDS); }
	public int lastPeak() { return lastPeak; }
	public double lastFrequency() { return lastFrequency; }
	public int sectionBytes() { return sectionBytes; }
	public int lowChunks() { return lowChunks; }
	public int highChunks() { return highChunks; }
	public int bytesWritten() { return bytesWritten; }
	public byte[] firstSignalChunk() { return firstSignalChunk.clone(); }
	public boolean wasDrained() { return drained; }
	public boolean wasFlushed() { return flushCount > 0; }
	public int flushCount() { return flushCount; }

	@Override public void drain() { drained = true; }
	@Override public void flush() {
		sectionBytes = lowChunks = highChunks = 0;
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
