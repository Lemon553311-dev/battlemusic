package me.lemon553311.battlemusic.mixin;

import me.lemon553311.battlemusic.audio.VanillaMusicRefresh;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(SoundManager.class)
abstract class SoundManagerMixin implements VanillaMusicRefresh {
	@Shadow
	@Final
	private SoundEngine soundEngine;

	@Override
	public void battlemusic$refreshVanillaMusicVolume() {
		((VanillaMusicRefresh) (Object) soundEngine).battlemusic$refreshVanillaMusicVolume();
	}
}
