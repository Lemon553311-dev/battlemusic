package me.lemon553311.battlemusic.warning;

import me.lemon553311.battlemusic.BattleMusicClient;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Optional user files in the music root, never entries in either playlist. */
public final class WarningFiles {
	public static final String LOW_HP = "low_hp.png";
	public static final String ONE_TOTEM = "one_totem.png";
	public static final String SOUND = "warning_cue.ogg";

	private WarningFiles() {}

	public static void createPlaceholders(Path root) {
		for (String name : new String[] {LOW_HP, ONE_TOTEM, SOUND}) {
			try {
				Files.createFile(root.resolve(name));
			} catch (FileAlreadyExistsException existing) {
				// Atomic create only. Never truncate a file supplied by the player.
			} catch (IOException e) {
				BattleMusicClient.LOGGER.warn("Could not create warning placeholder {}", root.resolve(name), e);
			}
		}
	}

	static boolean supplied(Path path) {
		try {
			return Files.isRegularFile(path) && Files.size(path) > 0;
		} catch (IOException e) {
			BattleMusicClient.LOGGER.warn("Could not inspect warning file {}", path, e);
			BattleMusicClient.onCueFailure(path);
			return false;
		}
	}

	// Check the PNG signature and dimensions before allocating a native pixel buffer.
	static byte[] readPng(Path path) throws IOException {
		if (Files.size(path) > 64L * 1024 * 1024) throw new IOException("PNG exceeds 64 MiB");
		byte[] bytes = Files.readAllBytes(path);
		try (DataInputStream header = new DataInputStream(new java.io.ByteArrayInputStream(bytes))) {
			if (header.readLong() != 0x89504E470D0A1A0AL || header.readInt() != 13 || header.readInt() != 0x49484452) {
				throw new IOException("Expected a PNG image");
			}
			int width = header.readInt();
			int height = header.readInt();
			if (width < 1 || height < 1 || width > 8192 || height > 8192 || (long) width * height > 16777216) {
				throw new IOException("Unsupported warning image dimensions " + width + " x " + height);
			}
		}
		return bytes;
	}
}
