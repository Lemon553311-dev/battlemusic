package me.lemon553311.battlemusic.warning;

import me.lemon553311.battlemusic.BattleMusicClient;
import me.lemon553311.battlemusic.config.BattleMusicConfig;
import me.lemon553311.battlemusic.audio.AudioEngine;
import me.lemon553311.battlemusic.audio.MusicChannel;
import me.lemon553311.battlemusic.audio.MusicLibrary;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.nio.file.Path;

//? if fabric && >=1.21.6 {
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
//?} elif fabric {
/*import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
*///?} elif forge && >=1.19 {
/*import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.common.MinecraftForge;
*///?} elif forge {
/*import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.common.MinecraftForge;
*///?} elif neoforge && >=26.4 {
/*import net.neoforged.neoforge.client.event.RenderHudEvent;
import net.neoforged.neoforge.common.NeoForge;
*///?} elif neoforge {
/*import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.common.NeoForge;
*///?}

import net.minecraft.client.Minecraft;
//? if >=26.1 {
/*import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
*///?} elif >=1.20 {
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
//?} else {
/*import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.GuiComponent;
import net.minecraft.resources.ResourceLocation;
*///?}
//? if >=26.4 {
/*import net.minecraft.client.gui.GuiPipeline;
*///?} elif >=1.21.6 {
import net.minecraft.client.renderer.RenderPipelines;
//?} elif >=1.21.2 {
/*import net.minecraft.client.renderer.RenderType;
*///?}
import net.minecraft.sounds.SoundSource;

/** Shared HUD and dedicated, non-looping audio channel for player-supplied warnings. */
public final class WarningCues {
	private final BattleMusicConfig config;
	private final WarningImage lowHp;
	private final WarningImage oneTotem;
	private final MusicChannel sound;
	private final Path soundPath;
	private final TotemEdgeDetector edge = new TotemEdgeDetector();
	private final WarningEvents events = new WarningEvents();
	private boolean activated;
	private boolean totemPending;
	private boolean lowHpPending;
	private long pausedAt;
	private LocalPlayer sampledPlayer;
	private ClientLevel sampledWorld;
	private WarningImage active;
	private long startedNanos;
	private long request;

	public WarningCues(BattleMusicConfig config, Path root, AudioEngine engine) {
		this.config = config;
		WarningFiles.createPlaceholders(root);
		lowHp = new WarningImage(root.resolve(WarningFiles.LOW_HP));
		oneTotem = new WarningImage(root.resolve(WarningFiles.ONE_TOTEM));
		sound = new MusicChannel(engine, "warning-cue");
		soundPath = root.resolve(WarningFiles.SOUND);
	}

	public void init() {
		//? if fabric && >=26.4 {
		/*HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
				mkId("warning_cues"), this::onHudRender);
		*///?} elif fabric && >=1.21.6 {
		HudElementRegistry.attachElementBefore(
				VanillaHudElements.CHAT,
				mkId("warning_cues"),
				(graphics, delta) -> onHudRender(graphics));
		//?} elif fabric {
		/*registerLegacyFabricHud();
		*///?} elif forge && >=1.20 {
		/*MinecraftForge.EVENT_BUS.addListener((RenderGuiEvent.Post e) -> onHudRender(e.getGuiGraphics()));
		*///?} elif forge && >=1.19 {
		/*MinecraftForge.EVENT_BUS.addListener((RenderGuiEvent.Post e) -> onHudRender(e.getPoseStack()));
		*///?} elif forge {
		/*MinecraftForge.EVENT_BUS.addListener((RenderGameOverlayEvent.Post e) -> {
			if (e.getType() == RenderGameOverlayEvent.ElementType.ALL) onHudRender(e.getMatrixStack());
		});
		*///?} elif neoforge && >=26.4 {
		/*NeoForge.EVENT_BUS.addListener((RenderHudEvent.Post e) -> onHudRender(e.getGuiGraphics()));
		*///?} elif neoforge {
		/*NeoForge.EVENT_BUS.addListener((RenderGuiEvent.Post e) -> onHudRender(e.getGuiGraphics()));
		*///?}
	}

	//? if fabric && <1.21.6 {
	/*// HudElementRegistry arrives in 1.21.6, while HudLayerRegistrationCallback is absent
	// from early 1.21.5 Fabric API releases still covered by fabric_api_compat = "*".
	@SuppressWarnings("deprecation")
	private void registerLegacyFabricHud() {
		HudRenderCallback.EVENT.register((graphics, tickDelta) -> onHudRender(graphics));
	}
	*///?}

	public void onClientTick(Minecraft client, boolean connected) {
		LocalPlayer player = connected && client.level != null && enabled() ? client.player : null;
		if (player != sampledPlayer || (player != null && client.level != sampledWorld)) {
			reset();
			sampledPlayer = player;
			sampledWorld = player == null ? null : client.level;
		}
		if (player == null) return;
		if (sound.isFinished() && sound.getLoaded() != null) {
			if (sound.hasOutputFailure()) BattleMusicClient.onAudioFailure();
			else if (!sound.completedNaturally()) BattleMusicClient.onCueFailure(soundPath);
			sound.hardStop();
		}
		sound.setOutputVolume(gain(client));
		sound.setPaused(client.isPaused());
		if (client.isPaused()) {
			if (pausedAt == 0) pausedAt = System.nanoTime();
			return;
		}
		if (pausedAt != 0) {
			startedNanos += System.nanoTime() - pausedAt;
			pausedAt = 0;
		}
		if (config.oneTotemWarning) {
			int equipped = (isTotem(player.getMainHandItem()) ? 1 : 0)
					+ (isTotem(player.getOffhandItem()) ? 1 : 0);
			totemPending = edge.update(activated, countTotems(player), equipped);
		} else {
			edge.reset();
		}
		activated = false;
	}

	public void onTotemActivation(LocalPlayer player) {
		if (enabled() && config.oneTotemWarning && player == sampledPlayer) activated = true;
	}

	public void onHeavyFromLowHp() {
		if (enabled() && config.lowHpWarning && sampledPlayer != null) lowHpPending = true;
	}

	// Run after combat detection so both triggers can be considered together.
	public void finishClientTick(Minecraft client) {
		if (sampledPlayer == null || pausedAt != 0) return;
		WarningEvents.Cue cue = events.update(lowHpPending && config.lowHpWarning,
				totemPending && config.oneTotemWarning);
		lowHpPending = false;
		totemPending = false;
		if (cue == WarningEvents.Cue.NONE) return;
		BattleMusicClient.debug("Warning cue triggered for {}", cue);
		boolean merged = cue == WarningEvents.Cue.BOTH_AFTER_SOUND;
		if (!merged) playSound(client);

		long ticket = ++request;
		if (!merged) active = null;
		if (config.warningScalePercent == 0 || WarningFlash.duration(config) <= 0) return;
		if (cue == WarningEvents.Cue.LOW_HP || !config.oneTotemWarning) {
			show(client, ticket, lowHp, null);
		} else {
			boolean both = config.lowHpWarning && (merged || cue == WarningEvents.Cue.BOTH);
			show(client, ticket, oneTotem, both ? lowHp : null);
		}
	}

	public void reset() {
		request++;
		active = null;
		sampledPlayer = null;
		sampledWorld = null;
		activated = false;
		lowHpPending = false;
		totemPending = false;
		pausedAt = 0;
		edge.reset();
		events.reset();
		sound.hardStop();
	}

	private boolean enabled() {
		return config.enabled && config.warningCuesEnabled;
	}

	private float gain(Minecraft client) {
		return client.options.getSoundSourceVolume(SoundSource.MASTER) * config.warningVolumePercent / 100f;
	}

	private void playSound(Minecraft client) {
		if (gain(client) <= 0f || !WarningFiles.supplied(soundPath)) {
			sound.hardStop();
			return;
		}
		// A replacement cue can arrive outside a battle, between playlist scans.
		if (!MusicLibrary.isPlayable(soundPath)) BattleMusicClient.library().rescanIfChanged();
		if (sound.start(soundPath, false, 0, 0)) sound.fadeTo(1f, 0, false);
		else BattleMusicClient.onCueFailure(soundPath);
	}

	private long flashTime() {
		return pausedAt != 0 ? pausedAt : System.nanoTime();
	}

	private void show(Minecraft client, long ticket, WarningImage image, WarningImage fallback) {
		if (image == active) return;
		image.load(client, () -> request == ticket && enabled(), loaded -> {
			if (loaded) {
				active = image;
				startedNanos = flashTime();
			} else if (fallback != null) {
				show(client, ticket, fallback, null);
			}
		});
	}

	private int countTotems(LocalPlayer player) {
		//? if >=1.17 {
		Inventory inv = player.getInventory();
		//?} else {
		/*Inventory inv = player.inventory;
		*///?}
		int total = 0;
		int size = inv.getContainerSize();
		for (int i = 0; i < size; i++) {
			if (isTotem(inv.getItem(i))) {
				total += inv.getItem(i).getCount();
			}
		}
		// a totem held on the cursor lives on the open menu, not the inventory;
		// count it too to avoid a false dip to 1
		if (player.containerMenu != null) {
			//? if >=1.17 {
			ItemStack carried = player.containerMenu.getCarried();
			//?} else {
			/*ItemStack carried = player.inventory.getCarried();
			*///?}
			if (isTotem(carried)) {
				total += carried.getCount();
			}
		}
		return total;
	}

	private static boolean isTotem(ItemStack stack) {
		return !stack.isEmpty() && stack.getItem() == Items.TOTEM_OF_UNDYING;
	}

	//? if >=26.1 {
	/*private void onHudRender(GuiGraphicsExtractor graphics) {
	*///?} elif >=1.20 {
	private void onHudRender(GuiGraphics graphics) {
	//?} else {
	/*private void onHudRender(PoseStack matrices) {
	*///?}
		if (active == null) return;
		double elapsed = (flashTime() - startedNanos) / 1_000_000_000.0;
		if (!enabled() || elapsed >= WarningFlash.duration(config)) {
			active = null;
			return;
		}
		float alpha = WarningFlash.opacity(config, elapsed);
		if (alpha <= 0f || config.warningScalePercent == 0) return;

		Minecraft mc = Minecraft.getInstance();
		int screenW = mc.getWindow().getGuiScaledWidth();
		int screenH = mc.getWindow().getGuiScaledHeight();
		int width = active.width;
		int height = active.height;
		float scale = WarningFlash.scale(config.warningScalePercent, screenW, screenH, width, height);
		int drawW = Math.max(1, Math.round(width * scale));
		int drawH = Math.max(1, Math.round(height * scale));
		int drawX = (screenW - drawW) / 2;
		int drawY = (screenH - drawH) / 2;

		int a = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
		int color = (a << 24) | 0x00FFFFFF; // white tint, animated alpha

		//? if >=26.4 {
		/*graphics.blit(GuiPipeline.TEXTURED, active.id, drawX, drawY, 0, 0,
				drawW, drawH, width, height, width, height, color);
		*///?} elif >=1.21.6 {
		graphics.blit(
				RenderPipelines.GUI_TEXTURED,
				active.id,
				drawX, drawY,
				0, 0,
				drawW, drawH,
				width, height,
				width, height,
				color);
		//?} elif >=1.21.2 {
		/*// 1.21.2-1.21.5: same shape, first arg is RenderType::guiTextured
		graphics.blit(
				RenderType::guiTextured,
				active.id,
				drawX, drawY,
				0, 0,
				drawW, drawH,
				width, height,
				width, height,
				color);
		*///?} elif >=1.20 {
		/*// legacy scaled blit, tint via shader color
		com.mojang.blaze3d.systems.RenderSystem.enableBlend();
		com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1f, 1f, 1f, alpha);
		graphics.blit(
				active.id,
				drawX, drawY,
				drawW, drawH,
				0f, 0f,
				width, height,
				width, height);
		com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
		com.mojang.blaze3d.systems.RenderSystem.disableBlend();
		*///?} elif >=1.17 {
		/*// pre-GuiGraphics: PoseStack + GuiComponent.blit, shader-color tint
		com.mojang.blaze3d.systems.RenderSystem.setShaderTexture(0, active.id);
		com.mojang.blaze3d.systems.RenderSystem.enableBlend();
		com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1f, 1f, 1f, alpha);
		GuiComponent.blit(
				matrices,
				drawX, drawY,
				drawW, drawH,
				0f, 0f,
				width, height,
				width, height);
		com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
		com.mojang.blaze3d.systems.RenderSystem.disableBlend();
		*///?} else {
		/*// 1.16.5: no 1.17 shader API; TextureManager bind + fixed-function color4f
		mc.getTextureManager().bind(active.id);
		com.mojang.blaze3d.systems.RenderSystem.enableBlend();
		com.mojang.blaze3d.systems.RenderSystem.color4f(1f, 1f, 1f, alpha);
		GuiComponent.blit(
				matrices,
				drawX, drawY,
				drawW, drawH,
				0f, 0f,
				width, height,
				width, height);
		com.mojang.blaze3d.systems.RenderSystem.color4f(1f, 1f, 1f, 1f);
		com.mojang.blaze3d.systems.RenderSystem.disableBlend();
		*///?}
	}

	//? if >=26.1 {
	/*static Identifier mkId(String path) {
		return Identifier.fromNamespaceAndPath(BattleMusicClient.MOD_ID, path);
	}
	*///?} elif >=1.21 {
	static ResourceLocation mkId(String path) {
		return ResourceLocation.fromNamespaceAndPath(BattleMusicClient.MOD_ID, path);
	}
	//?} else {
	/*// 2-arg constructor is deprecated-for-removal on newer MC but is the only
	// option pre-1.21
	@SuppressWarnings({"deprecation", "removal"})
	static ResourceLocation mkId(String path) {
		return new ResourceLocation(BattleMusicClient.MOD_ID, path);
	}
	*///?}
}
