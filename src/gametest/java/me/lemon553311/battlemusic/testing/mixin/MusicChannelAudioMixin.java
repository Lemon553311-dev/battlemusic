package me.lemon553311.battlemusic.testing.mixin;

import me.lemon553311.battlemusic.audio.MusicChannel;
import me.lemon553311.battlemusic.testing.BattleMusicClientGameTest;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import javax.sound.sampled.Line;

@Mixin(value = MusicChannel.class, remap = false)
abstract class MusicChannelAudioMixin {
	@Redirect(
			method = "systemLine",
			at = @At(value = "INVOKE", target = "Ljavax/sound/sampled/AudioSystem;getLine(Ljavax/sound/sampled/Line$Info;)Ljavax/sound/sampled/Line;")
	)
	private static Line recordPcm(Line.Info info) {
		return BattleMusicClientGameTest.openRecordingLine();
	}
}
