package me.lemon553311.battlemusic.audio;

import me.lemon553311.battlemusic.testing.RecordingAudioLine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.SourceDataLine;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class MusicChannelPlaybackTest {
	private static final int SAMPLE_RATE = 24000;
	private static final int FRAME_OFFSET = SAMPLE_RATE / 4;

	@TempDir Path temp;
	private final AudioEngine engine = new AudioEngine();
	private MusicChannel channel;

	@BeforeEach
	void setUp() {
		engine.init();
		new MusicLibrary(temp).rescan();
	}

	@AfterEach
	void tearDown() {
		if (channel != null) channel.hardStop();
		engine.shutdown();
	}

	@Test
	void decodesMonoToSignedLittleEndianPcmAndDrainsAtEnd() throws Exception {
		RecordingAudioLine line = play("mono.ogg", false, 0, 0, false);

		assertTrue(line.awaitClosed(), "mono playback did not reach EOF");
		assertFormat(line.getFormat(), 1);
		assertEquals(SAMPLE_RATE * 2, line.bytesWritten());
		assertTrue(line.hasSignal());
		ShortBuffer samples = ByteBuffer.wrap(line.firstSignalChunk()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
		int peak = 0;
		while (samples.hasRemaining()) peak = Math.max(peak, Math.abs((int) samples.get()));
		assertTrue(peak > 3000 && peak < 5500, "unexpected amplitude for the 440 Hz tone: " + peak);
		assertTrue(line.wasDrained());
		assertFalse(line.wasFlushed());
	}

	@Test
	void resumesStereoAtFrameOffsetAheadOfConfiguredStartTime() throws Exception {
		RecordingAudioLine line = play("stereo.ogg", false, FRAME_OFFSET, 0.75, false);

		assertTrue(line.awaitClosed(), "stereo playback did not reach EOF");
		assertFormat(line.getFormat(), 2);
		assertEquals((SAMPLE_RATE - FRAME_OFFSET) * 4, line.bytesWritten());
		assertTrue(line.hasSignal());
	}

	@Test
	void seeksToConfiguredStartTimeForFreshPlayback() throws Exception {
		RecordingAudioLine line = play("mono.ogg", false, -1, 0.25, false);

		assertTrue(line.awaitClosed(), "seeked playback did not reach EOF");
		assertEquals((SAMPLE_RATE - FRAME_OFFSET) * 2, line.bytesWritten());
		assertTrue(line.hasSignal());
	}

	@Test
	void hardStopInterruptsAWriteAndFlushesTheLine() throws Exception {
		RecordingAudioLine line = play("mono.ogg", true, 0, 0, true);

		assertTrue(line.awaitSignal(), "playback did not write audible PCM");
		channel.hardStop();

		assertTrue(line.awaitClosed(), "playback did not close after hard stop");
		assertFalse(line.isRunning());
		assertTrue(line.wasFlushed());
		assertFalse(line.wasDrained());
		assertNull(channel.getLoaded());
	}

	@Test
	void stalledDeviceClosesWithoutRejectingTheSongAndAllowsRetry() throws Exception {
		Path song = fixture("mono.ogg");
		RecordingAudioLine line = new RecordingAudioLine(false);
		AtomicInteger writes = new AtomicInteger();
		channel = new MusicChannel(engine, "test", info -> withWriter(line, (bytes, offset, length) -> {
			writes.incrementAndGet();
			return 0;
		}));
		assertTrue(channel.start(song, false, 0, 0));
		channel.fadeTo(1f, 0, false);
		awaitFinished();
		assertTrue(writes.get() > 0 && writes.get() < 100, "unexpected retry count: " + writes);
		assertTrue(line.awaitClosed());
		assertFalse(line.wasDrained());
		assertFalse(channel.completedNaturally());
		assertFalse(channel.isAudible());
		assertTrue(channel.hasOutputFailure());
		assertTrue(MusicLibrary.isPlayable(song));
		channel = new MusicChannel(engine, "test", info -> new RecordingAudioLine(false));
		assertTrue(channel.start(song, false, 0, 0));
		channel.fadeTo(1f, 0, false);
		awaitFinished();
		assertTrue(channel.completedNaturally());
		assertFalse(channel.hasOutputFailure());
	}

	@Test
	void transientZeroAndPartialWritesPreserveAllFrames() throws Exception {
		RecordingAudioLine line = new RecordingAudioLine(false);
		AtomicInteger calls = new AtomicInteger();
		channel = new MusicChannel(engine, "test", info -> withWriter(line, (bytes, offset, length) -> {
			int attempt = calls.incrementAndGet();
			if (attempt == 1 || attempt == 3) return 0;
			return line.write(bytes, offset, attempt == 2 ? length / 2 : length);
		}));
		assertTrue(channel.start(fixture("mono.ogg"), false, 0, 0));
		channel.fadeTo(1f, 0, false);
		awaitFinished();
		assertTrue(channel.completedNaturally());
		assertEquals(SAMPLE_RATE * 2, line.bytesWritten());
	}

	@Test
	void pausedZeroWriteCanJumpToHeavyBeforeResuming() throws Exception {
		RecordingAudioLine line = new RecordingAudioLine(true);
		CountDownLatch paused = new CountDownLatch(1);
		channel = new MusicChannel(engine, "test", info -> withWriter(line, (bytes, offset, length) -> {
			if (paused.getCount() > 0) {
				channel.setPaused(true);
				paused.countDown();
				return 0;
			}
			return line.write(bytes, offset, length);
		}));
		assertTrue(channel.startSeek(fixture("split.ogg"), 0.5, false, -1));
		channel.fadeTo(1f, 0, false);
		assertTrue(paused.await(5, TimeUnit.SECONDS));
		assertFalse(channel.isAudible());
		assertTrue(channel.jumpToHeavy());
		channel.setPaused(false);
		assertTrue(line.awaitSignal());
		assertEquals(880.0, line.lastFrequency(), 30.0);
		assertEquals(1, line.flushCount());
		channel.hardStop();
		assertTrue(line.awaitClosed());
	}

	@Test
	void oversizedOggIsRejectedForInspectionAndPlaybackUntilReplaced() throws Exception {
		Path song = temp.resolve("theme.ogg");
		try (RandomAccessFile sparse = new RandomAccessFile(song.toFile(), "rw")) {
			sparse.setLength(MusicChannel.MAX_OGG_BYTES + 1L);
		}
		assertNull(MusicChannel.inspectTrack(song).get(5, TimeUnit.SECONDS));
		assertFalse(MusicLibrary.isPlayable(song));

		MusicLibrary library = new MusicLibrary(temp);
		library.rescan(); // independently exercise playback without the inspection rejection
		RecordingAudioLine line = new RecordingAudioLine(false);
		channel = new MusicChannel(engine, "test", info -> line);
		assertTrue(channel.start(song, false, 0, 0));
		awaitFinished();
		assertFalse(MusicLibrary.isPlayable(song));
		assertNull(line.getFormat());
		assertFalse(channel.start(song, false, 0, 0));

		Files.copy(fixture("mono.ogg"), song, StandardCopyOption.REPLACE_EXISTING);
		assertTrue(library.rescanIfChanged());
		assertNotNull(MusicChannel.inspectTrack(song).get(5, TimeUnit.SECONDS));
		assertTrue(channel.start(song, false, 0, 0));
		channel.fadeTo(1f, 0, false);
		awaitFinished();
		assertTrue(line.hasSignal());
	}

	@Test
	void invalidVorbisIsBlacklistedBeforeAnyLineIsOpened() throws Exception {
		Path corrupt = Files.writeString(temp.resolve("corrupt.ogg"), "not a Vorbis file");
		CountDownLatch lineRequested = new CountDownLatch(1);
		channel = new MusicChannel(engine, "test", info -> {
			lineRequested.countDown();
			return new RecordingAudioLine(false);
		});
		assertTrue(channel.start(corrupt, false, -1, 0));

		awaitFinished();
		assertFalse(MusicLibrary.isPlayable(corrupt));
		assertEquals(1, lineRequested.getCount(), "invalid Vorbis requested a sound line");
		assertFalse(channel.start(corrupt, false, -1, 0), "a blacklisted file was retried");
	}

	@Test
	void invalidSplitLeavesTheSongPlayableInPlaylistMode() throws Exception {
		Path song = temp.resolve("theme.ogg");
		try (InputStream source = getClass().getResourceAsStream("/audio-fixtures/mono.ogg")) {
			Files.copy(source, song);
		}
		RecordingAudioLine line = new RecordingAudioLine(false);
		channel = new MusicChannel(engine, "test", info -> line);
		assertTrue(channel.startSeek(song, 2.0, true, -1));
		awaitFinished();
		assertTrue(channel.hasInvalidSeekPoint());
		assertTrue(MusicLibrary.isPlayable(song));
		assertFalse(line.isOpen());

		assertTrue(channel.start(song, false, -1, 0));
		channel.fadeTo(1f, 0, false);
		assertTrue(line.awaitClosed());
		assertEquals(SAMPLE_RATE * 2, line.bytesWritten());
		assertTrue(line.hasSignal());
	}

	@Test
	void audioDeviceSetupFailureLogsExceptionAndRecoversCleanly() throws Exception {
		Path track = fixture("mono.ogg");
		java.util.List<Throwable> loggedThrowables = new java.util.concurrent.CopyOnWriteArrayList<>();
		java.util.List<String> loggedMessages = new java.util.concurrent.CopyOnWriteArrayList<>();
		CountDownLatch failureLogged = new CountDownLatch(1);
		me.lemon553311.battlemusic.BattleMusicClient.LOGGER.setListener((level, message, args) -> {
			loggedMessages.add(level + ":" + message);
			if ("WARN".equals(level) && args != null) {
				for (Object arg : args) {
					if (arg instanceof Throwable) {
						loggedThrowables.add((Throwable) arg);
						// Simulate nested diagnostic logging during failure handling
						me.lemon553311.battlemusic.BattleMusicClient.LOGGER.info("post-warning check");
						failureLogged.countDown();
					}
				}
			}
		});
		try {
			AtomicInteger attempts = new AtomicInteger();
			RecordingAudioLine recoveryLine = new RecordingAudioLine(false);
			MusicChannel.LineFactory failingOnce = (MusicChannel.LineFactory) Proxy.newProxyInstance(
					MusicChannel.LineFactory.class.getClassLoader(),
					new Class<?>[] {MusicChannel.LineFactory.class},
					(proxy, method, args) -> {
						if (attempts.getAndIncrement() == 0) {
							throw new IllegalArgumentException("Simulated unavailable sound output");
						}
						return recoveryLine;
					});
			channel = new MusicChannel(engine, "regular", failingOnce);
			assertTrue(channel.start(track, false, 0, 0));
			awaitFinished();
			assertTrue(failureLogged.await(2, TimeUnit.SECONDS), "expected warning log with exception");
			assertTrue(channel.hasOutputFailure(), "expected audio setup failure flag");
			assertEquals(1, loggedThrowables.size());
			Throwable logged = loggedThrowables.get(0);
			assertInstanceOf(IllegalArgumentException.class, logged);
			assertEquals("Simulated unavailable sound output", logged.getMessage());
			assertTrue(java.util.Arrays.stream(logged.getStackTrace())
					.anyMatch(e -> e.getClassName().endsWith("MusicChannel") && "streamLoop".equals(e.getMethodName())),
					"expected MusicChannel.streamLoop in preserved stack trace");
			assertTrue(loggedMessages.stream().anyMatch(m -> m.startsWith("INFO:post-warning check")),
					"logging system should remain usable after exception");

			assertTrue(channel.start(track, false, 0, 0));
			channel.fadeTo(1f, 0, false);
			assertTrue(recoveryLine.awaitClosed(), "recovery playback did not finish");
			assertTrue(recoveryLine.hasSignal(), "recovery playback produced no audio signal");
			assertFalse(channel.hasOutputFailure(), "unexpected secondary audio failure during recovery");
		} finally {
			me.lemon553311.battlemusic.BattleMusicClient.LOGGER.setListener(null);
		}
	}

	private void awaitFinished() throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (!channel.isFinished() && System.nanoTime() < deadline) Thread.sleep(5);
		assertTrue(channel.isFinished(), "playback failed to terminate");
	}

	@FunctionalInterface
	private interface Writer {
		int write(byte[] bytes, int offset, int length);
	}

	private static SourceDataLine withWriter(RecordingAudioLine line, Writer writer) {
		return (SourceDataLine) Proxy.newProxyInstance(MusicChannelPlaybackTest.class.getClassLoader(),
				new Class<?>[] {SourceDataLine.class}, (proxy, method, args) -> {
					if (method.getName().equals("write")) {
						return writer.write((byte[]) args[0], (int) args[1], (int) args[2]);
					}
					return method.invoke(line, args);
				});
	}

	private Path fixture(String fixture) throws Exception {
		Path track = temp.resolve(fixture);
		try (InputStream source = getClass().getResourceAsStream("/audio-fixtures/" + fixture)) {
			assertNotNull(source, "missing audio fixture: " + fixture);
			Files.copy(source, track);
		}
		return track;
	}

	private RecordingAudioLine play(String fixture, boolean loop, long frame, double seconds,
			boolean holdOnSignal) throws Exception {
		Path track = fixture(fixture);
		RecordingAudioLine line = new RecordingAudioLine(holdOnSignal);
		channel = new MusicChannel(engine, "test", info -> line);
		assertTrue(channel.start(track, loop, frame, seconds));
		channel.fadeTo(1f, 0, false);
		return line;
	}

	private static void assertFormat(AudioFormat format, int channels) {
		assertEquals(AudioFormat.Encoding.PCM_SIGNED, format.getEncoding());
		assertEquals(16, format.getSampleSizeInBits());
		assertEquals(SAMPLE_RATE, format.getSampleRate());
		assertEquals(channels, format.getChannels());
		assertEquals(channels * 2, format.getFrameSize());
		assertFalse(format.isBigEndian());
	}
}
