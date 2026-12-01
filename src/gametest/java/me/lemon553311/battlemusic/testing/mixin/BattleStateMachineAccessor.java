package me.lemon553311.battlemusic.testing.mixin;

import me.lemon553311.battlemusic.audio.MusicChannel;
import me.lemon553311.battlemusic.state.BattleStateMachine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = BattleStateMachine.class, remap = false)
public interface BattleStateMachineAccessor {
	@Accessor("regularChannel")
	MusicChannel getRegularChannel();

	@Accessor("heavyChannel")
	MusicChannel getHeavyChannel();
}
