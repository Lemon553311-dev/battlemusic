package me.lemon553311.battlemusic.mixin;

import me.lemon553311.battlemusic.chat.ClientChat;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Style;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

//? if >=26.1 {
/*@Mixin(ChatScreen.class)
*///?} else {
@Mixin(Screen.class)
//?}
abstract class ChatSettingsMixin {
	@Inject(method = "handleComponentClicked", at = @At("HEAD"), cancellable = true)
	//? if >=26.1 {
	/*private void battlemusic$settings(Style style, boolean insertion, CallbackInfoReturnable<Boolean> ci) {
		if (insertion) return;
	*///?} else {
	private void battlemusic$settings(Style style, CallbackInfoReturnable<Boolean> ci) {
	//?}
		if (style != null && ClientChat.openSettings(style.getClickEvent())) ci.setReturnValue(true);
	}
}
