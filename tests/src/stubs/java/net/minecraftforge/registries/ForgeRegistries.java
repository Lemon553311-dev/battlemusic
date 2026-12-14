package net.minecraftforge.registries;

import net.minecraft.core.registries.BuiltInRegistries;

/**
 * Forge registry stand-in backed by {@link BuiltInRegistries#ENTITY_TYPE} so
 * Forge Stonecutter slices exercise {@code ForgeRegistries.ENTITIES} and
 * {@code ForgeRegistries.ENTITY_TYPES} directly in unit tests.
 */
public final class ForgeRegistries {
	public static final BuiltInRegistries.FakeEntityTypeRegistry ENTITIES = BuiltInRegistries.ENTITY_TYPE;
	public static final BuiltInRegistries.FakeEntityTypeRegistry ENTITY_TYPES = BuiltInRegistries.ENTITY_TYPE;

	private ForgeRegistries() {}
}
