package me.lemon553311.battlemusic.clienttest;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static me.lemon553311.battlemusic.clienttest.RunningClient.call;
import static me.lemon553311.battlemusic.clienttest.RunningClient.invoke;
import static me.lemon553311.battlemusic.clienttest.RunningClient.read;
import static me.lemon553311.battlemusic.clienttest.RunningClient.require;

/** Probe the real mob classes in this runtime without adding them to the live world. */
final class MobCoverage {
	private static final Set<String> BOSSES = new HashSet<>(Arrays.asList(
			"ender_dragon", "wither", "warden", "elder_guardian", "ravager", "evoker", "piglin_brute"));

	private MobCoverage() {}

	private enum Motion {
		IDLE(0, 8, 0), RETREAT(1, 9, 0), APPROACH(2, 7, 0), STOPPED(102, 7, 0),
		CLOSE_IDLE(103, 1, 0), CLOSE_HOP(104, 1, 0.15);

		final long tick;
		final double distance, height;

		Motion(long tick, double distance, double height) {
			this.tick = tick;
			this.distance = distance;
			this.height = height;
		}
	}

	static String check(RunningClient client) throws Exception {
		Class<?> entity = client.type("net.minecraft.world.entity.Entity");
		Class<?> mob = client.type("net.minecraft.world.entity.Mob");
		Class<?> enemy = client.type("net.minecraft.world.entity.monster.Enemy");
		Class<?> type = client.type("net.minecraft.world.entity.EntityType");
		Class<?> level = client.type("net.minecraft.world.level.Level");
		Class<?> attributes = client.type("net.minecraft.world.entity.ai.attributes.DefaultAttributes");
		Method hasAttributes = attributes.getMethod("hasSupplier", type);
		Method getKey = type.getMethod("getKey", type);
		Object player = client.player();
		Object world = client.level();
		Method create;
		Object[] args;
		try {
			create = type.getMethod("create", level);
			args = new Object[] {world};
		} catch (NoSuchMethodException modern) {
			Class<?> reason = client.type("net.minecraft.world.entity.EntitySpawnReason");
			create = type.getMethod("create", level, reason);
			args = new Object[] {world, reason.getField("COMMAND").get(null)};
		}

		// Isolate each mob from the game world's other actors. Only the signal
		// count is meaningful for entities that aren't in the world's ID map.
		Class<?> configType = client.config().getClass();
		Object config = configType.getConstructor().newInstance();
		configType.getField("requireLineOfSight").setBoolean(config, false);
		Class<?> trackerType = read(client.state(), "aggro").getClass();
		Object tracker = trackerType.getConstructor(configType).newInstance(config);
		Method evaluate = trackerType.getDeclaredMethod("evaluate", client.type("net.minecraft.client.player.LocalPlayer"),
				client.type("net.minecraft.client.multiplayer.ClientLevel"), long.class, List.class);
		Class<?> bossType = read(client.state(), "bosses").getClass();
		Object bosses = bossType.getConstructor(configType).newInstance(config);
		Method isBoss = bossType.getDeclaredMethod("isBoss", entity);
		Method setPos = entity.getMethod("setPos", double.class, double.class, double.class);
		Method setId = entity.getMethod("setId", int.class);
		Method face = mob.getMethod("setYHeadRot", float.class);
		double x = ((Number) call(player, "getX")).doubleValue();
		double y = ((Number) call(player, "getY")).doubleValue();
		double z = ((Number) call(player, "getZ")).doubleValue();
		List<String> attackers = new ArrayList<>(), quiet = new ArrayList<>(), disabled = new ArrayList<>();
		List<String> failures = new ArrayList<>();
		int nextId = -1;
		for (Object kind : registry(client)) {
			String key = invoke(getKey, null, kind).toString();
			if (!key.startsWith("minecraft:") || !(Boolean) invoke(hasAttributes, null, kind)) continue;
			String id = key.substring("minecraft:".length());
			if (id.equals("player")) continue;
			try {
				Object instance = invoke(create, kind, args);
				if (instance == null) {
					// Some versions register experimental mobs in a world without their feature flag.
					Object flags = call(world, "enabledFeatures");
					require(!(Boolean) call(kind, "isEnabled", new Class<?>[] {flags.getClass()}, flags),
							"Enabled living type has no factory");
					disabled.add(id);
					continue;
				}
				if (!mob.isInstance(instance)) continue; // e.g. armor stands
				// Current clients assign IDs when the server adds a mob to the world.
				invoke(setId, instance, nextId--);
				require((Boolean) invoke(isBoss, bosses, instance) == BOSSES.contains(id), "Unexpected boss status");
				for (Motion motion : Motion.values()) {
					// Start close contact separately so teleporting in cannot count as pursuit.
					if (motion == Motion.IDLE || motion == Motion.CLOSE_IDLE) call(tracker, "clear");
					invoke(setPos, instance, x, y + motion.height, z - motion.distance);
					invoke(face, instance, 0f);
					invoke(evaluate, tracker, player, world, motion.tick, Collections.singletonList(instance));
					boolean signalled = ((Number) call(tracker, "getLastAggroSignalCount")).intValue() == 1;
					boolean expected = id.equals("warden")
							|| (motion == Motion.APPROACH && enemy.isInstance(instance) && !id.equals("enderman"))
							|| (motion == Motion.CLOSE_HOP && (id.equals("slime") || id.equals("magma_cube")));
					require(signalled == expected, motion + " signalled=" + signalled + ", expected=" + expected);
					if (motion == Motion.APPROACH) (signalled ? attackers : quiet).add(id);
				}
			} catch (Exception | AssertionError failure) {
				failures.add(key + " " + failure);
			}
		}
		require(failures.isEmpty(), "Mob coverage failed for " + failures);
		require(attackers.containsAll(Arrays.asList("zombie", "skeleton", "slime", "magma_cube", "creeper"))
				&& quiet.containsAll(Arrays.asList("enderman", "cow", "wolf", "villager"))
				&& attackers.size() + quiet.size() >= 60, "Incomplete vanilla mob registry");
		return "tested=" + (attackers.size() + quiet.size()) + " approach=" + attackers
				+ " quiet=" + quiet + " disabled features=" + disabled;
	}

	private static Iterable<?> registry(RunningClient client) throws Exception {
		Class<?> registries;
		try {
			registries = client.type("net.minecraft.core.registries.BuiltInRegistries");
		} catch (ClassNotFoundException legacy) {
			registries = client.type("net.minecraft.core.Registry");
		}
		return (Iterable<?>) registries.getField("ENTITY_TYPE").get(null);
	}
}
