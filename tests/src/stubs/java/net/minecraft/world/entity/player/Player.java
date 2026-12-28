package net.minecraft.world.entity.player;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;

/** Test stand-in: swinging is a public field, like vanilla. */
public class Player extends Entity {
	public boolean swinging = false;
	public int hurtTime = 0;
	public int armorValue = 0;
	public double armorToughness = 0.0D;

	public boolean isSwinging() { return swinging; }

	private float yHeadRot = 0.0F;

	public float getYHeadRot() {
		return yHeadRot;
	}

	public void setYHeadRot(float yHeadRot) {
		this.yHeadRot = yHeadRot;
	}

	public int getArmorValue() {
		return armorValue;
	}

	public double getAttributeValue(Object attribute) {
		if (Attributes.ARMOR_TOUGHNESS.equals(attribute)) return armorToughness;
		return 0.0D;
	}
}
