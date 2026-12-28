package net.minecraft.world.effect;

/** Test stand-in for potion effect instances. */
public class MobEffectInstance {
	private final String descriptionId;
	private final int amplifier;

	public MobEffectInstance(String descriptionId, int amplifier) {
		this.descriptionId = descriptionId;
		this.amplifier = amplifier;
	}

	public String getDescriptionId() {
		return descriptionId;
	}

	public int getAmplifier() {
		return amplifier;
	}
}
