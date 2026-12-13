package me.lemon553311.battlemusic.warning;

import org.junit.jupiter.api.Test;

import static me.lemon553311.battlemusic.warning.WarningEvents.Cue.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class WarningEventsTest {
	private final WarningEvents events = new WarningEvents();

	@Test
	void simultaneousTriggersRequestBothImagesWithOneSound() {
		assertEquals(NONE, events.update(false, false));
		assertEquals(BOTH, events.update(true, true));
		assertEquals(NONE, events.update(false, false));
		assertEquals(LOW_HP, events.update(true, false), "a matched pair leaves no pending totem");
	}

	@Test
	void lowHpFollowedBySlotSyncUsesExistingSoundOnce() {
		assertEquals(LOW_HP, events.update(true, false));
		waitTicks(TotemEdgeDetector.SYNC_TICKS - 1);
		assertEquals(BOTH_AFTER_SOUND, events.update(false, true));
		assertEquals(ONE_TOTEM, events.update(false, true), "another pop is an independent warning");
	}

	@Test
	void totemFollowedByDelayedHealthUsesExistingSoundOnce() {
		assertEquals(ONE_TOTEM, events.update(false, true));
		assertEquals(BOTH_AFTER_SOUND, events.update(true, false));
		assertEquals(LOW_HP, events.update(true, false));
	}

	@Test
	void unrelatedEventsOutsideTheWindowKeepBothSounds() {
		assertEquals(ONE_TOTEM, events.update(false, true));
		waitTicks(TotemEdgeDetector.SYNC_TICKS);
		assertEquals(LOW_HP, events.update(true, false));
		waitTicks(TotemEdgeDetector.SYNC_TICKS);
		assertEquals(ONE_TOTEM, events.update(false, true));
	}

	@Test
	void resettingOnDisconnectOrDisableClearsBothPendingTriggers() {
		assertEquals(ONE_TOTEM, events.update(false, true));
		events.reset();
		assertEquals(LOW_HP, events.update(true, false));
		events.reset();
		assertEquals(ONE_TOTEM, events.update(false, true));
	}

	private void waitTicks(int ticks) {
		for (int i = 0; i < ticks; i++) {
			assertEquals(NONE, events.update(false, false), "unexpected cue on waiting tick " + (i + 1));
		}
	}
}
