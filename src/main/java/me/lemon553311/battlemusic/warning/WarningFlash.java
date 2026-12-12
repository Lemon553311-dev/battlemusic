package me.lemon553311.battlemusic.warning;

import me.lemon553311.battlemusic.config.BattleMusicConfig;

/** Timing and layout shared by both warning images and all HUD versions. */
final class WarningFlash {
	private WarningFlash() {}

	static double duration(BattleMusicConfig c) {
		return c.warningTransitionSeconds + c.warningHoldSeconds + c.warningFadeSeconds;
	}

	static float opacity(BattleMusicConfig c, double elapsed) {
		if (elapsed < 0 || elapsed >= duration(c)) return 0f;
		double start = 1.0 - c.warningStartTransparency / 100.0;
		double end = 1.0 - c.warningEndTransparency / 100.0;
		if (elapsed < c.warningTransitionSeconds) {
			return (float) (start + (end - start) * elapsed / c.warningTransitionSeconds);
		}
		double fadeStart = c.warningTransitionSeconds + c.warningHoldSeconds;
		if (elapsed < fadeStart) return (float) end;
		return (float) (end * (duration(c) - elapsed) / c.warningFadeSeconds);
	}

	static float scale(int percent, int screenWidth, int screenHeight, int width, int height) {
		return percent / 100f * Math.min((float) screenWidth / width, (float) screenHeight / height);
	}
}
