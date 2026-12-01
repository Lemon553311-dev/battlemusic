package me.lemon553311.battlemusic.detection;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

final class ProjectileThreat {
	private static final double MIN_MOVEMENT_SQ = 1.0e-4;

	private ProjectileThreat() {}

	static boolean isApproaching(Projectile projectile, LocalPlayer player) {
		Vec3 velocity = projectile.getDeltaMovement();
		double speedSq = velocity.lengthSqr();
		if (!projectile.isAlive() || speedSq < MIN_MOVEMENT_SQ) return false;

		// Test the flight direction against the player's torso with some room for
		// hitboxes, server interpolation and the curvature of an arrow's path.
		double x = player.getX() - projectile.getX();
		double y = player.getY() + 0.9 - projectile.getY();
		double z = player.getZ() - projectile.getZ();
		double along = x * velocity.x + y * velocity.y + z * velocity.z;
		double distanceSq = x * x + y * y + z * z;
		boolean onCourse = distanceSq <= 0.25 || (along > 0.0 && distanceSq - along * along / speedSq <= 1.5 * 1.5);
		if (!onCourse) return false;
		if (projectile.tickCount <= 1) return true; // just spawned, no previous position yet

		// An embedded arrow can retain its last velocity on older clients.
		double dx = projectile.getX() - projectile.xo;
		double dy = projectile.getY() - projectile.yo;
		double dz = projectile.getZ() - projectile.zo;
		return dx * dx + dy * dy + dz * dz >= MIN_MOVEMENT_SQ;
	}
}
