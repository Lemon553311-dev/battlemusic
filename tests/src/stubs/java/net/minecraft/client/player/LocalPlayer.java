package net.minecraft.client.player;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Test stand-in: every client-visible damage/state field is settable. */
public class LocalPlayer extends Player {
	private float health = 20.0F;
	private float absorption;
	public float fallDistance = 0.0F;
	public double attackDamage = 1.0D;
	public float attackStrengthScale = 1.0F;
	public boolean onGround = true;
	public boolean climbable = false;
	public boolean inWater = false;
	public boolean passenger = false;
	public boolean sprinting = false;
	public final List<MobEffectInstance> activeEffects = new ArrayList<>();
	private boolean onFire = false;
	private boolean inLava = false;
	private DamageSource lastDamageSource;
	private AABB boundingBox = new AABB(-1.0D, -1.0D, -1.0D, 1.0D, 1.0D, 1.0D);

	public Collection<MobEffectInstance> getActiveEffects() {
		return activeEffects;
	}

	@Override
	public double getAttributeValue(Object attribute) {
		if (Attributes.ATTACK_DAMAGE.equals(attribute)) return attackDamage;
		return super.getAttributeValue(attribute);
	}

	public float getAttackStrengthScale(float adjustTicks) {
		return attackStrengthScale;
	}

	public boolean onGround() {
		return onGround;
	}

	public boolean isOnGround() {
		return onGround;
	}

	public boolean onClimbable() {
		return climbable;
	}

	public boolean isInWater() {
		return inWater;
	}

	public boolean isPassenger() {
		return passenger;
	}

	public boolean isSprinting() {
		return sprinting;
	}

	public float getHealth() {
		return health;
	}

	public void setHealth(float health) {
		this.health = health;
	}

	public float getAbsorptionAmount() {
		return absorption;
	}

	public void setAbsorptionAmount(float absorption) {
		this.absorption = absorption;
	}

	public boolean isDeadOrDying() {
		return health <= 0.0F;
	}

	public boolean isOnFire() {
		return onFire;
	}

	public void setOnFire(boolean onFire) {
		this.onFire = onFire;
	}

	public boolean isInLava() {
		return inLava;
	}

	public void setInLava(boolean inLava) {
		this.inLava = inLava;
	}

	public AABB getBoundingBox() {
		return boundingBox;
	}

	public DamageSource getLastDamageSource() {
		return lastDamageSource;
	}

	public void setLastDamageSource(DamageSource source) {
		lastDamageSource = source;
	}
}
