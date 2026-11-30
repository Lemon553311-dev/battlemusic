package net.minecraft.world.damagesource;

import net.minecraft.world.entity.Entity;

public final class DamageSource {
	private final Entity attacker;

	public DamageSource(Entity attacker) {
		this.attacker = attacker;
	}

	public Entity getEntity() {
		return attacker;
	}
}
