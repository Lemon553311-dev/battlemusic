package me.lemon553311.battlemusic.warning;

/**
 * Match a local totem activation with an inventory change from two to one.
 * The server can send the entity event and slot updates on separate ticks.
 * Only one drop may consume an event. Ordinary damage is never sufficient.
 */
public final class TotemEdgeDetector {
	static final int SYNC_TICKS = 10;

	private int lastCount = -1;
	private int activationTicks;
	private int dropTicks;
	private boolean droppedToLast;

	public boolean update(boolean activated, int count) {
		if (count != lastCount) {
			boolean dropped = count < lastCount;
			droppedToLast = lastCount == 2 && count == 1;
			lastCount = count;
			// A 3 -> 2 pop must consume its own event, even when the slot
			// update arrives first. Otherwise a later manual transfer can fire.
			boolean matched = dropped && (activated || activationTicks > 0);
			activationTicks = 0;
			dropTicks = dropped && !matched ? SYNC_TICKS : 0;
			return matched && droppedToLast;
		}

		if (activated && dropTicks > 0) {
			dropTicks = 0;
			return droppedToLast;
		}
		if (dropTicks > 0) dropTicks--;
		if (activationTicks > 0) activationTicks--;
		if (activated && count == 2) activationTicks = SYNC_TICKS;
		return false;
	}

	public void reset() {
		lastCount = -1;
		activationTicks = 0;
		dropTicks = 0;
		droppedToLast = false;
	}
}
