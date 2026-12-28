package me.lemon553311.battlemusic.mixin;

import me.lemon553311.battlemusic.BattleMusicClient;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MultiPlayerGameMode.class)
abstract class MultiPlayerGameModeMixin {
	// Capture melee damage estimate before vanilla resets attack strength cooldown.
	@Inject(method = "attack", at = @At("HEAD"))
	private void battlemusic$onLocalAttack(Player player, Entity target, CallbackInfo ci) {
		BattleMusicClient.onLocalPlayerAttack(player, target);
	}
}
