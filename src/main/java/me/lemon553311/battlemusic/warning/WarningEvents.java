package me.lemon553311.battlemusic.warning;

/**
 * Coalesce a totem activation and Heavy escalation from the same hit.
 * Inventory and health updates can straddle the client's tick boundary.
 */
final class WarningEvents {
	enum Cue {
		NONE, LOW_HP, ONE_TOTEM, BOTH, BOTH_AFTER_SOUND
	}

	private int recentLowHp;
	private int recentTotem;

	Cue update(boolean lowHp, boolean totem) {
		boolean paired = (lowHp && recentTotem > 0) || (totem && recentLowHp > 0);
		if (lowHp && totem || paired) {
			reset();
			return paired ? Cue.BOTH_AFTER_SOUND : Cue.BOTH;
		}
		if (recentLowHp > 0) recentLowHp--;
		if (recentTotem > 0) recentTotem--;
		if (totem) {
			recentTotem = TotemEdgeDetector.SYNC_TICKS;
			return Cue.ONE_TOTEM;
		}
		if (lowHp) {
			recentLowHp = TotemEdgeDetector.SYNC_TICKS;
			return Cue.LOW_HP;
		}
		return Cue.NONE;
	}

	void reset() {
		recentLowHp = 0;
		recentTotem = 0;
	}
}
