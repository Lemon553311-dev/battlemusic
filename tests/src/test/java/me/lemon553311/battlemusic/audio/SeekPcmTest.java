package me.lemon553311.battlemusic.audio;

import me.lemon553311.battlemusic.testing.RecordingAudioLine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioFormat;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class SeekPcmTest {
	@TempDir Path temp;

	@Test
	void realSplitFixtureLoopsOnBothSidesOfOneFlush() throws Exception {
		Path song = temp.resolve("split.ogg");
		try (InputStream input = getClass().getResourceAsStream("/audio-fixtures/split.ogg")) {
			assertNotNull(input);
			Files.copy(input, song);
		}
		AudioEngine engine = new AudioEngine();
		engine.init();
		RecordingAudioLine line = new RecordingAudioLine(false);
		MusicChannel channel = new MusicChannel(engine, "seek-test", info -> line);
		try {
			assertTrue(channel.startSeek(song, 0.5, false, -1));
			channel.fadeTo(1f, 0, false);
			awaitLoops(line, 0);
			assertTrue(channel.jumpToHeavy());
			awaitLoops(line, 1);
		} finally {
			channel.hardStop();
			engine.shutdown();
		}
		assertTrue(line.awaitClosed());
	}

	private static void awaitLoops(RecordingAudioLine line, int flushes) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (System.nanoTime() < deadline) {
			if (line.flushCount() == flushes) {
				assertNull(line.seekFailure());
				if (line.verifiedSeekLoops() >= 2) return;
			}
			Thread.sleep(5);
		}
		fail("Observed " + line.verifiedSeekLoops() + " loops and " + line.flushCount() + " flushes");
	}

	@Test
	void rejectsSilenceAfterCorrectRegularTone() {
		rejectDamagedLoops(false, 0);
	}

	@Test
	void rejectsUnrelatedToneAfterCorrectHeavyTone() {
		rejectDamagedLoops(true, 220);
	}

	private static void rejectDamagedLoops(boolean heavy, int replacementHz) {
		RecordingAudioLine line = new RecordingAudioLine(false);
		line.open(new AudioFormat(24000, 16, 1, true, false), 16384);
		line.start();
		if (heavy) line.flush();
		for (int loop = 0; loop < 4; loop++) {
			// Four good blocks alone used to pass even if the remaining 65.9% of each loop was wrong.
			write(line, 4096, heavy ? 880 : 440);
			write(line, 4096, replacementHz);
			write(line, 3808, replacementHz);
		}
		assertEquals(4 * 12000 * 2, line.sectionBytes());
		assertNotNull(line.seekFailure());
		assertEquals(0, line.verifiedSeekLoops());
	}

	@Test
	void ignoresOnlyInitialFadeAndRequiresCompleteLoopsAcrossPartialWrites() {
		RecordingAudioLine line = new RecordingAudioLine(false);
		line.open(new AudioFormat(24000, 16, 1, true, false), 16384);
		line.start();
		write(line, 12000, 0);
		write(line, 23999, 440);
		assertEquals(1, line.verifiedSeekLoops());
		write(line, 1, 0);
		assertEquals(2, line.verifiedSeekLoops());
		assertNull(line.seekFailure());
		line.flush();
		assertEquals(0, line.verifiedSeekLoops());
		write(line, 1200, 0);
		assertNotNull(line.seekFailure(), "Heavy has no initial fade");
	}

	private static void write(RecordingAudioLine line, int frames, int hz) {
		byte[] pcm = new byte[frames * 2];
		for (int i = 0; i < frames; i++) {
			short sample = (short) (4096 * Math.sin(i * 2 * Math.PI * hz / 24000));
			pcm[2 * i] = (byte) sample;
			pcm[2 * i + 1] = (byte) (sample >> 8);
		}
		line.write(pcm, 0, pcm.length);
	}
}
