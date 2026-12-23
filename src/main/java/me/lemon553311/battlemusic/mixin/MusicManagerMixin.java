package me.lemon553311.battlemusic.mixin;

import me.lemon553311.battlemusic.BattleMusicClient;
import net.minecraft.client.sounds.MusicManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MusicManager.class)
abstract class MusicManagerMixin {
	@Inject(method = "tick", at = @At("HEAD"), cancellable = true)
	private void battlemusic$holdVanillaMusic(CallbackInfo ci) {
		if (BattleMusicClient.shouldHoldVanillaMusic()) {
			ci.cancel();
		}
	}
}
