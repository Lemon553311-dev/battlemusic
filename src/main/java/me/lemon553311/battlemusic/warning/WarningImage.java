package me.lemon553311.battlemusic.warning;

import com.mojang.blaze3d.platform.NativeImage;
import me.lemon553311.battlemusic.BattleMusicClient;
import me.lemon553311.battlemusic.audio.MusicLibrary;
import net.minecraft.client.Minecraft;
//? if >=26.4 {
/*import net.minecraft.client.renderer.texture.Base64TextureProvider2d;
import net.minecraft.resources.Identifier;
*///?} elif >=26.1 {
/*import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
*///?} else {
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
//?}

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/** One stable texture ID per file. Minecraft owns and replaces the registered textures. */
final class WarningImage {
	private final Path path;
	//? if >=26.1 {
	/*final Identifier id;
	*///?} else {
	final ResourceLocation id;
	//?}
	private BasicFileAttributes version;
	int width;
	int height;

	WarningImage(Path path) {
		this.path = path;
		this.id = WarningCues.mkId("warnings/" + path.getFileName());
	}

	void load(Minecraft client, BooleanSupplier current, Runnable ready) {
		if (!WarningFiles.supplied(path)) return;
		if (MusicLibrary.isSameFileVersion(path, version)) {
			ready.run();
			return;
		}

		// Read and validate outside the game loop. Upload only if this warning
		// still belongs to the current player and has not been superseded.
		CompletableFuture.runAsync(() -> {
			try {
				BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
				byte[] png = WarningFiles.readPng(path);
				NativeImage image = NativeImage.read(new ByteArrayInputStream(png));
				//? if >=26.4 {
				/*String encoded = java.util.Base64.getEncoder().encodeToString(png);
				*///?}
				client.execute(() -> {
					boolean transferred = false;
					try {
						if (!current.getAsBoolean()) return;
						int w = image.getWidth();
						int h = image.getHeight();
						//? if >=26.4 {
						/*// The provider retains the PNG for resource reloads.
						client.getTextureManager().registerProvider(id, new Base64TextureProvider2d(encoded));
						*///?} elif >=1.21.5 {
						client.getTextureManager().register(id, new DynamicTexture(path::toString, image));
						transferred = true;
						//?} else {
						/*client.getTextureManager().register(id, new DynamicTexture(image));
						transferred = true;
						*///?}
						version = attributes;
						width = w;
						height = h;
						ready.run();
					} catch (RuntimeException e) {
						BattleMusicClient.LOGGER.warn("Could not register warning image {}", path, e);
					} finally {
						if (!transferred) image.close();
					}
				});
			} catch (IOException | RuntimeException e) {
				BattleMusicClient.LOGGER.warn("Could not load warning image {}", path, e);
			}
		});
	}
}
