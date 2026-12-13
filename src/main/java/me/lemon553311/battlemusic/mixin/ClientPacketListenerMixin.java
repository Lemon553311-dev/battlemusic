package me.lemon553311.battlemusic.mixin;

import me.lemon553311.battlemusic.BattleMusicClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
abstract class ClientPacketListenerMixin {
	// Vanilla handles status 35 specially in the packet listener, before the
	// entity handler. RETURN runs on the client thread after packet handoff.
	@Inject(method = "handleEntityEvent", at = @At("RETURN"))
	private void battlemusic$onTotemActivation(ClientboundEntityEventPacket packet, CallbackInfo ci) {
		if (packet.getEventId() != 35) return;
		Minecraft client = Minecraft.getInstance();
		if (client.level != null && client.player != null && packet.getEntity(client.level) == client.player) {
			BattleMusicClient.onTotemActivation(client.player);
		}
	}
}
