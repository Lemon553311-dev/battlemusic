package me.lemon553311.battlemusic.warning;

import com.mojang.blaze3d.platform.NativeImage;
import me.lemon553311.battlemusic.BattleMusicClient;
import me.lemon553311.battlemusic.audio.MusicLibrary;
import net.minecraft.client.Minecraft;
//? if >=26.4 {
/*import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.TextureProvider2d;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.server.packs.resources.ResourceManager;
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
import java.util.function.Consumer;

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

	void load(Minecraft client, BooleanSupplier current, Consumer<Boolean> result) {
		if (!WarningFiles.supplied(path)) {
			result.accept(false);
			return;
		}
		if (MusicLibrary.isSameFileVersion(path, version)) {
			result.accept(true);
			return;
		}

		// Read and validate outside the game loop. Upload only if this warning
		// still belongs to the current player and has not been superseded.
		CompletableFuture.runAsync(() -> {
			try {
				BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
				byte[] png = WarningFiles.readPng(path);
				NativeImage image = NativeImage.read(new ByteArrayInputStream(png));
				client.execute(() -> {
					boolean transferred = false;
					try {
						if (!current.getAsBoolean()) return;
						int w = image.getWidth();
						int h = image.getHeight();
						//? if >=26.4 {
						/*// Consume the decoded image now. Reloads can use the retained PNG.
						ImportedTexture texture = new ImportedTexture(png, image);
						client.getTextureManager().registerProvider(id, texture);
						client.getTextureManager().getTexture(id);
						transferred = true;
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
						result.accept(true);
					} catch (RuntimeException e) {
						BattleMusicClient.LOGGER.warn("Could not register warning image {}", path, e);
						BattleMusicClient.onCueFailure(path);
						result.accept(false);
					} finally {
						if (!transferred) image.close();
					}
				});
			} catch (IOException | RuntimeException e) {
				BattleMusicClient.LOGGER.warn("Could not load warning image {}", path, e);
				client.execute(() -> {
					if (current.getAsBoolean()) {
						BattleMusicClient.onCueFailure(path);
						result.accept(false);
					}
				});
			}
		});
	}

	//? if >=26.4 {
	/*private static final class ImportedTexture extends TextureProvider2d {
		private final byte[] png;
		private NativeImage initial;

		ImportedTexture(byte[] png, NativeImage initial) {
			this.png = png;
			this.initial = initial;
		}

		@Override
		public synchronized TextureContents prepareState(ResourceManager resources, Identifier id) throws IOException {
			NativeImage pixels = initial != null ? initial : NativeImage.read(new ByteArrayInputStream(png));
			initial = null;
			return new TextureContents(pixels, new TextureMetadataSection(false, true, MipmapStrategy.AUTO, 0f));
		}
	}
	*///?}
}
