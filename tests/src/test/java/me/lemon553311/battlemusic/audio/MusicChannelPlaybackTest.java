package me.lemon553311.battlemusic.audio;

import me.lemon553311.battlemusic.testing.RecordingAudioLine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioFormat;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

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

	private void awaitFinished() throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (!channel.isFinished() && System.nanoTime() < deadline) Thread.sleep(5);
		assertTrue(channel.isFinished(), "playback failed to terminate");
	}

	private RecordingAudioLine play(String fixture, boolean loop, long frame, double seconds,
			boolean holdOnSignal) throws Exception {
		Path track = temp.resolve(fixture);
		try (InputStream source = getClass().getResourceAsStream("/audio-fixtures/" + fixture)) {
			assertNotNull(source, "missing audio fixture: " + fixture);
			Files.copy(source, track);
		}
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
