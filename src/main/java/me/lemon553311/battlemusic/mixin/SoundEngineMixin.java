package me.lemon553311.battlemusic.mixin;

import com.google.common.collect.Multimap;
import me.lemon553311.battlemusic.BattleMusicClient;
import me.lemon553311.battlemusic.audio.VanillaMusicRefresh;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.sounds.SoundSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;

@Mixin(SoundEngine.class)
abstract class SoundEngineMixin implements VanillaMusicRefresh {
	@Shadow
	private boolean loaded;

	@Shadow
	@Final
	private Multimap<SoundSource, SoundInstance> instanceBySource;

	@Shadow
	@Final
	private Map<SoundInstance, ChannelAccess.ChannelHandle> instanceToChannel;

	@Shadow
	private float calculateVolume(SoundInstance sound) {
		throw new AssertionError();
	}

	//? if >=1.19 {
	@Unique
	private boolean battlemusic$inInstanceVolume;

	@Inject(method = "calculateVolume(Lnet/minecraft/client/resources/sounds/SoundInstance;)F", at = @At("HEAD"))
	private void battlemusic$enterInstanceVolume(SoundInstance sound, CallbackInfoReturnable<Float> ci) {
		battlemusic$inInstanceVolume = true;
	}
	//?}

	@Inject(method = "calculateVolume(Lnet/minecraft/client/resources/sounds/SoundInstance;)F", at = @At("RETURN"), cancellable = true)
	private void battlemusic$scaleInstanceMusicVolume(SoundInstance sound, CallbackInfoReturnable<Float> ci) {
		//? if >=1.19 {
		battlemusic$inInstanceVolume = false;
		//?}
		if (sound != null && sound.getSource() == SoundSource.MUSIC) {
			ci.setReturnValue(ci.getReturnValueF() * BattleMusicClient.vanillaMusicGain());
		}
	}

	//? if >=1.19 {
	@Inject(method = "calculateVolume(FLnet/minecraft/sounds/SoundSource;)F", at = @At("RETURN"), cancellable = true)
	private void battlemusic$scaleSourceMusicVolume(float volume, SoundSource source, CallbackInfoReturnable<Float> ci) {
		if (!battlemusic$inInstanceVolume && source == SoundSource.MUSIC) {
			ci.setReturnValue(ci.getReturnValueF() * BattleMusicClient.vanillaMusicGain());
		}
	}
	//?}

	@Override
	public void battlemusic$refreshVanillaMusicVolume() {
		if (!loaded) return;
		for (SoundInstance sound : instanceBySource.get(SoundSource.MUSIC)) {
			ChannelAccess.ChannelHandle handle = instanceToChannel.get(sound);
			if (handle != null) {
				float volume = calculateVolume(sound);
				handle.execute(channel -> channel.setVolume(volume));
			}
		}
	}
}
