package me.lemon553311.battlemusic.clienttest;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;

/** Check the pixels composited by Minecraft on the client runner's private display. */
final class WarningPixels {
	private WarningPixels() {}

	static void check(Path workspace, ScenarioReport report) throws Exception {
		Path png = workspace.resolve("warning-render.png");
		// Give the renderer time to present the uploaded texture. Retry during
		// the hold interval if a slow frame still showed the previous screen.
		for (int delay : new int[] {450, 225}) {
			Thread.sleep(delay);
			capture(png);
			BufferedImage frame = ImageIO.read(png.toFile());
			int score = checkerScore(frame);
			report.observe("HUD " + frame.getWidth() + "x" + frame.getHeight()
					+ " centered 60% checkerboard score=" + score + "/128");
			if (score >= 64) return;
		}
		throw new AssertionError("Missing or incorrectly scaled warning. See warning-render.png");
	}

	private static void requirePrivateDisplay() {
		String display = System.getenv("DISPLAY");
		String auth = System.getenv("XAUTHORITY");
		if (display == null || !display.matches(":[0-9]+") || auth == null
				|| !auth.matches(".*/xvfb-run\\.[^/]+/Xauthority")) {
			throw new AssertionError("Game capture requires the isolated xvfb-run display");
		}
	}

	static void capture(Path png) throws Exception {
		requirePrivateDisplay();
		// Remove Xvfb's black margins to measure the actual game area.
		Process capture = new ProcessBuilder("import", "-silent", "-window", "root",
				"-trim", "+repage",
				"-define", "png:compression-level=1", png.toString()).inheritIO().start();
		if (!capture.waitFor(5, TimeUnit.SECONDS)) {
			capture.destroyForcibly();
			throw new AssertionError("Timed out capturing game screen");
		}
		if (capture.exitValue() != 0) throw new AssertionError("Could not capture game screen");
	}

	// Independently predict each texel center for the 32x16 fixture. Compare
	// diagonals of 2x2 groups so background color and gamma need not be exact.
	// Chat, the crosshair and tutorial toasts can obscure some of the image.
	static int checkerScore(BufferedImage frame) {
		double cell = 0.60 * Math.min(frame.getWidth() / 32.0, frame.getHeight() / 16.0);
		int score = 0;
		for (int y = 0; y < 16; y += 2) {
			for (int x = 0; x < 32; x += 2) {
				int diagonal = contrast(frame, cell, x, y) + contrast(frame, cell, x + 1, y + 1)
						- contrast(frame, cell, x + 1, y) - contrast(frame, cell, x, y + 1);
				if (diagonal > 100) score++;
				if (diagonal < -100) score--;
			}
		}
		return score;
	}

	private static int contrast(BufferedImage frame, double cell, int x, int y) {
		int px = (int) (frame.getWidth() / 2.0 + (x + 0.5 - 16) * cell);
		int py = (int) (frame.getHeight() / 2.0 + (y + 0.5 - 8) * cell);
		int rgb = frame.getRGB(px, py);
		return ((rgb >> 16) & 255) - (rgb & 255);
	}
}
