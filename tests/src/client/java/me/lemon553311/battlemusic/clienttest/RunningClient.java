package me.lemon553311.battlemusic.clienttest;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Bindings to the mod and the named Minecraft APIs shared by development launches. */
final class RunningClient {
	private static final Class<?>[] NO_ARGUMENTS = {};
	private final Class<?> mod;
	private final Object minecraft;
	private final Method execute;

	private RunningClient(Class<?> mod, Class<?> clientType, Object minecraft) throws Exception {
		this.mod = mod;
		this.minecraft = minecraft;
		execute = clientType.getMethod("execute", Runnable.class);
	}

	static RunningClient awaitConnection(Instrumentation instrumentation) throws Exception {
		long deadline = deadline(150);
		while (System.nanoTime() < deadline) {
			Class<?> mod = null;
			Class<?> minecraft = null;
			for (Class<?> type : instrumentation.getAllLoadedClasses()) {
				if (type.getName().equals("me.lemon553311.battlemusic.BattleMusicClient")) mod = type;
				if (type.getName().equals("net.minecraft.client.Minecraft")) minecraft = type;
			}
			if (mod != null && minecraft != null) {
				Object instance = invoke(minecraft.getMethod("getInstance"), null);
				if (instance != null) {
					RunningClient client = new RunningClient(mod, minecraft, instance);
					client.await("the player to join the local Minecraft server", 100, () -> client.player() != null);
					return client;
				}
			}
			Thread.sleep(100);
		}
		throw new AssertionError("Minecraft and the Battle Music client entrypoint failed to load");
	}

	void await(String description, int seconds, Check<Boolean> condition) throws Exception {
		long deadline = deadline(seconds);
		do {
			if (onClient(condition)) return;
			Thread.sleep(50);
		} while (System.nanoTime() < deadline);
		throw new AssertionError("Timed out waiting for " + description);
	}

	<T> T onClient(Check<T> check) throws Exception {
		CompletableFuture<T> result = new CompletableFuture<>();
		invoke(execute, minecraft, (Runnable) () -> {
			try {
				result.complete(check.run());
			} catch (Throwable failure) {
				result.completeExceptionally(failure);
			}
		});
		return result.get(15, TimeUnit.SECONDS);
	}

	Object player() throws Exception {
		return read(minecraft, "player");
	}

	long ticks() throws Exception {
		return ((Number) read(player(), "tickCount")).longValue();
	}

	Object config() throws Exception {
		return invoke(mod.getMethod("config"), null);
	}

	Object[] channels() throws Exception {
		Object state = invoke(mod.getMethod("stateMachine"), null);
		return new Object[] {read(state, "regularChannel"), read(state, "heavyChannel")};
	}

	List<Object> livingEntities(String simpleName) throws Exception {
		Object player = player();
		Object level = read(minecraft, "level");
		Object box = call(call(player, "getBoundingBox"), "inflate", new Class<?>[] {double.class}, 40.0);
		List<?> nearby = (List<?>) call(level, "getEntities",
				new Class<?>[] {type("net.minecraft.world.entity.Entity"), box.getClass()}, player, box);
		List<Object> matching = new ArrayList<>();
		for (Object candidate : nearby) {
			if (candidate.getClass().getSimpleName().equals(simpleName) && (Boolean) call(candidate, "isAlive")) {
				matching.add(candidate);
			}
		}
		return matching;
	}

	void saveToggle(String label, boolean oldValue, boolean newValue) throws Exception {
		Class<?> screenClass = type("net.minecraft.client.gui.screens.Screen");
		Class<?> factory = type("me.lemon553311.battlemusic.config.ClothConfigScreen");
		Object screen = invoke(factory.getMethod("build", screenClass), null, (Object) null);
		call(minecraft, "setScreen", new Class<?>[] {screenClass}, screen);

		Map<?, ?> categories = (Map<?, ?>) call(screen, "getCategorizedEntries");
		for (Object category : categories.values()) {
			for (Object entry : (List<?>) category) {
				Object fieldName = call(entry, "getFieldName");
				if (!label.equals(call(fieldName, "getString"))) continue;
				require(Boolean.valueOf(oldValue).equals(call(entry, "getValue")), "Unexpected initial value for " + label);
				Object button = read(entry, "buttonWidget");
				press(button);
				require(Boolean.valueOf(newValue).equals(call(entry, "getValue")), "The " + label + " widget did not change");
				call(screen, "saveAll", new Class<?>[] {boolean.class}, true);
				return;
			}
		}
		throw new AssertionError("The settings screen has no " + label + " entry");
	}

	private void press(Object button) throws Exception {
		Method press;
		try {
			press = button.getClass().getMethod("onPress");
		} catch (NoSuchMethodException unavailable) {
			// Newer input APIs pass an input event to Button.onPress. Its callback
			// still receives the button, which is all a Cloth Config toggle needs.
			Object handler = read(button, "onPress");
			Class<?> buttonType = type("net.minecraft.client.gui.components.Button");
			Class<?> handlerType = type("net.minecraft.client.gui.components.Button$OnPress");
			invoke(handlerType.getMethod("onPress", buttonType), handler, button);
			return;
		}
		invoke(press, button);
	}

	boolean savedSetting(String field) throws Exception {
		Object reloaded = invoke(config().getClass().getMethod("load"), null);
		return (Boolean) read(reloaded, field);
	}

	private Class<?> type(String name) throws ClassNotFoundException {
		return Class.forName(name, false, mod.getClassLoader());
	}

	static Object read(Object object, String name) throws Exception {
		return field(object, name).get(object);
	}

	static Field field(Object object, String name) throws NoSuchFieldException {
		for (Class<?> type = object.getClass(); type != null; type = type.getSuperclass()) {
			try {
				Field field = type.getDeclaredField(name);
				field.setAccessible(true);
				return field;
			} catch (NoSuchFieldException missing) {
				// Search the superclass for public game APIs implemented by a base class.
			}
		}
		throw new NoSuchFieldException(object.getClass().getName() + "." + name);
	}

	static Object call(Object object, String name) throws Exception {
		return call(object, name, NO_ARGUMENTS);
	}

	static Object call(Object object, String name, Class<?>[] parameters, Object... args) throws Exception {
		return invoke(object.getClass().getMethod(name, parameters), object, args);
	}

	static Object invoke(Method method, Object object, Object... args) throws Exception {
		try {
			method.setAccessible(true);
			return method.invoke(object, args);
		} catch (InvocationTargetException e) {
			Throwable cause = e.getCause();
			if (cause instanceof Error) throw (Error) cause;
			if (cause instanceof Exception) throw (Exception) cause;
			throw e;
		}
	}

	static void require(boolean passed, String message) {
		if (!passed) throw new AssertionError(message);
	}

	private static long deadline(int seconds) {
		return System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
	}

	interface Check<T> {
		T run() throws Exception;
	}
}
