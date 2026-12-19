package me.lemon553311.battlemusic.warning;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A local activation and an inventory change must refer to the same pop. */
class TotemEdgeDetectorTest {
	private final TotemEdgeDetector edge = new TotemEdgeDetector();

	@Test
	void baselineNeverFires() {
		assertFalse(edge.update(true, 1, 0));
		assertFalse(edge.update(false, 1, 0));
		assertFalse(edge.update(false, 2, 1));
		assertFalse(edge.update(false, 1, 0));
	}

	@Test
	void realPopFiresOnceEvenWithDuplicatePackets() {
		assertFalse(edge.update(false, 2, 1));
		assertTrue(edge.update(true, 1, 0));
		assertFalse(edge.update(true, 1, 0));
		assertFalse(edge.update(false, 1, 0));
		assertFalse(edge.update(false, 2, 1));
		assertFalse(edge.update(false, 1, 0), "the previous pop cannot authorize a manual transfer");
	}

	@Test
	void newPopAfterRestockingCanFireAgain() {
		assertFalse(edge.update(false, 2, 1));
		assertTrue(edge.update(true, 1, 0));
		assertFalse(edge.update(false, 2, 1));
		assertTrue(edge.update(true, 1, 0));
	}

	@Test
	void bigDropNeverFires() {
		assertFalse(edge.update(false, 3, 2));
		assertFalse(edge.update(true, 1, 0));
		assertFalse(edge.update(true, 1, 0));
		assertFalse(edge.update(false, 0, 0));
	}

	@Test
	void earlierPopCannotAuthorizeManualTransferInEitherPacketOrder() {
		for (int eventTick = 0; eventTick <= 2; eventTick++) {
			edge.reset();
			assertFalse(edge.update(false, 3, 2));
			assertFalse(edge.update(eventTick == 0, 3, 2));
			assertFalse(edge.update(eventTick == 1, 2, 1));
			assertFalse(edge.update(eventTick == 2, 2, 1));
			assertFalse(edge.update(false, 1, 0), "3 -> 2 event arrived on tick " + eventTick);
		}
	}

	@Test
	void consecutivePopsWarnOnlyForTheLastSpare() {
		assertFalse(edge.update(false, 3, 2));
		assertFalse(edge.update(true, 2, 1));
		assertFalse(edge.update(true, 2, 1));
		assertTrue(edge.update(false, 1, 0));
		assertFalse(edge.update(true, 0, 0));
	}

	@Test
	void chestMoveAndOrdinaryDamageStaySilentWithoutActivation() {
		assertFalse(edge.update(false, 2, 1));
		assertFalse(edge.update(false, 1, 0));
		waitTicks(TotemEdgeDetector.SYNC_TICKS + 1, 1);
	}

	@Test
	void movingASpareJustBeforePoppingTheLastTotemStaysQuiet() {
		assertFalse(edge.update(false, 2, 1));
		assertFalse(edge.update(false, 1, 1));
		assertFalse(edge.update(true, 1, 1));
		assertFalse(edge.update(false, 0, 0));
	}

	@Test
	void movingOneOfTwoSparesCannotSwallowTheNextPop() {
		assertFalse(edge.update(false, 3, 1));
		assertFalse(edge.update(false, 2, 1));
		assertFalse(edge.update(true, 2, 1));
		assertTrue(edge.update(false, 1, 0));
		assertFalse(edge.update(false, 1, 0));
	}

	@Test
	void activationBeforeSlotSyncMatchesAtLastValidTick() {
		assertFalse(edge.update(false, 2, 1));
		assertFalse(edge.update(true, 2, 1));
		waitTicks(TotemEdgeDetector.SYNC_TICKS - 1, 2);
		assertTrue(edge.update(false, 1, 0));
		assertFalse(edge.update(false, 1, 0));
	}

	@Test
	void slotSyncBeforeActivationMatchesAtLastValidTick() {
		assertFalse(edge.update(false, 2, 1));
		assertFalse(edge.update(false, 1, 0));
		waitTicks(TotemEdgeDetector.SYNC_TICKS - 1, 1);
		assertTrue(edge.update(true, 1, 0));
		assertFalse(edge.update(true, 1, 0));
	}

	@Test
	void staleActivationDoesNotAuthorizeDrop() {
		assertFalse(edge.update(false, 2, 1));
		assertFalse(edge.update(true, 2, 1));
		waitTicks(TotemEdgeDetector.SYNC_TICKS, 2);
		assertFalse(edge.update(false, 1, 0));
	}

	@Test
	void staleDropDoesNotMatchActivation() {
		assertFalse(edge.update(false, 2, 1));
		assertFalse(edge.update(false, 1, 0));
		waitTicks(TotemEdgeDetector.SYNC_TICKS, 1);
		assertFalse(edge.update(true, 1, 0));
	}

	@Test
	void pickupClearsPendingDrop() {
		assertFalse(edge.update(false, 2, 1));
		assertFalse(edge.update(false, 1, 0));
		assertFalse(edge.update(false, 2, 1));
		assertFalse(edge.update(false, 1, 0));
		waitTicks(TotemEdgeDetector.SYNC_TICKS, 1);
	}

	@Test
	void activationOnSameTickAsPickupDoesNotFirePendingAlert() {
		assertFalse(edge.update(false, 2, 1));
		assertFalse(edge.update(false, 1, 0));
		assertFalse(edge.update(true, 2, 1));
		assertFalse(edge.update(false, 1, 0));
	}

	@Test
	void resetClearsBothHalvesOfPendingPopAndRearmsBaseline() {
		assertFalse(edge.update(false, 2, 1));
		assertFalse(edge.update(true, 2, 1));
		edge.reset();
		assertFalse(edge.update(false, 2, 1));
		assertFalse(edge.update(false, 1, 0));
		edge.reset();
		assertFalse(edge.update(true, 1, 0));
		assertFalse(edge.update(false, 2, 1));
		assertTrue(edge.update(true, 1, 0));
	}

	private void waitTicks(int ticks, int count) {
		for (int i = 0; i < ticks; i++) {
			assertFalse(edge.update(false, count, count == 2 ? 1 : 0), "unexpected alert on waiting tick " + (i + 1));
		}
	}
}
