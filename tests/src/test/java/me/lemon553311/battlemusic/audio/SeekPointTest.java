package me.lemon553311.battlemusic.audio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeekPointTest {
	@Test
	void bothSectionsNeedAtLeastOneFrame() {
		MusicChannel.TrackFormat format = new MusicChannel.TrackFormat(2, 48000, 48005);

		assertFalse(format.supportsSeek(0.0));
		assertFalse(format.supportsSeek(0.5 / 48000));
		assertTrue(format.supportsSeek(0.5));
		assertFalse(format.supportsSeek(format.durationSeconds()));
	}
}
