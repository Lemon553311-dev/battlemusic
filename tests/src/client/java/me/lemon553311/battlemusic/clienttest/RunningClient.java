package me.lemon553311.battlemusic.clienttest;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Bindings to the mod and the named Minecraft APIs shared by development launches. */
final class RunningClient {
	private static final Class<?>[] NO_ARGUMENTS = {};
	private final Class<?> mod;
	private final Object minecraft;
	private final boolean screensOnGui;
	private final Class<?> screenClass;
	private final Method execute;

	private RunningClient(Class<?> mod, Class<?> clientType, Object minecraft) throws Exception {
		this.mod = mod;
		this.minecraft = minecraft;
		screenClass = type("net.minecraft.client.gui.screens.Screen");
		screensOnGui = usesGuiScreens(clientType, screenClass);
		execute = clientType.getMethod("execute", Runnable.class);
	}

	static RunningClient awaitStartup(Instrumentation instrumentation) throws Exception {
		long deadline = deadline(150);
		while (System.nanoTime() < deadline) {
			for (Class<?> mod : instrumentation.getAllLoadedClasses()) {
				if (!mod.getName().equals("me.lemon553311.battlemusic.BattleMusicClient")) continue;
				if (invoke(mod.getMethod("config"), null) == null) continue;
				Class<?> minecraft = Class.forName("net.minecraft.client.Minecraft", false, mod.getClassLoader());
				Object instance = invoke(minecraft.getMethod("getInstance"), null);
				if (instance != null) {
					RunningClient client = new RunningClient(mod, minecraft, instance);
					client.await("the resource loading overlay to clear", 120,
							() -> client.screen() != null && client.overlay() == null);
					return client;
				}
			}
			Thread.sleep(100);
		}
		throw new AssertionError("Minecraft and the Battle Music client entrypoint failed to load");
	}

	void connect(int port) throws Exception {
		onClient(() -> {
			Class<?> clientClass = type("net.minecraft.client.Minecraft");
			Class<?> connectScreen = type("net.minecraft.client.gui.screens.ConnectScreen");
			Object parent = screen();
			// 1.16.5 opens a connection when its ConnectScreen is constructed.
			try {
				Constructor<?> legacy = connectScreen.getConstructor(screenClass, clientClass, String.class, int.class);
				Object screen = legacy.newInstance(parent, minecraft, "127.0.0.1", port);
				setScreen(screen);
				return null;
			} catch (NoSuchMethodException newerClient) {
				// Later clients expose a static connect method.
			}

			Class<?> addressClass = type("net.minecraft.client.multiplayer.resolver.ServerAddress");
			Class<?> dataClass = type("net.minecraft.client.multiplayer.ServerData");
			String ip = "127.0.0.1:" + port;
			Object address = invoke(addressClass.getMethod("parseString", String.class), null, ip);
			Object data = serverData(dataClass, ip);
			Class<?>[] required = {screenClass, clientClass, addressClass, dataClass};
			for (Method method : connectScreen.getMethods()) {
				if (!method.getName().equals("startConnecting")) continue;
				Class<?>[] parameters = method.getParameterTypes();
				if (!Arrays.equals(Arrays.copyOf(parameters, required.length), required)) continue;
				Object[] arguments = Arrays.copyOf(new Object[] {parent, minecraft, address, data}, parameters.length);
				for (int index = required.length; index < arguments.length; index++) {
					if (parameters[index] == boolean.class) arguments[index] = false;
				}
				invoke(method, null, arguments);
				return null;
			}
			throw new AssertionError("This client did not expose a compatible connection screen");
		});
		await("the player to join the local Minecraft server", 60, () -> player() != null);
	}

	private static boolean usesGuiScreens(Class<?> clientType, Class<?> screenClass) {
		try {
			clientType.getMethod("setScreen", screenClass);
			return false;
		} catch (NoSuchMethodException newerClient) {
			// Minecraft 26.2 moved the current screen and loading overlay to Gui.
			return true;
		}
	}

	private Object screen() throws Exception {
		if (!screensOnGui) return read(minecraft, "screen");
		Object gui = read(minecraft, "gui");
		return gui == null ? null : call(gui, "screen");
	}

	private Object overlay() throws Exception {
		return screensOnGui ? call(read(minecraft, "gui"), "overlay") : call(minecraft, "getOverlay");
	}

	private void setScreen(Object screen) throws Exception {
		Object screens = screensOnGui ? read(minecraft, "gui") : minecraft;
		call(screens, "setScreen", new Class<?>[] {screenClass}, screen);
	}

	private Object serverData(Class<?> dataClass, String ip) throws Exception {
		try {
			return dataClass.getConstructor(String.class, String.class, boolean.class)
					.newInstance("Battle Music tests", ip, false);
		} catch (NoSuchMethodException newerClient) {
			Class<?> serverType = type("net.minecraft.client.multiplayer.ServerData$Type");
			return dataClass.getConstructor(String.class, String.class, serverType)
					.newInstance("Battle Music tests", ip, serverType.getField("OTHER").get(null));
		}
	}

	void await(String description, int seconds, Check<Boolean> condition) throws Exception {
		long deadline = deadline(seconds);
		do {
			try {
				if (onClient(condition)) return;
			} catch (TimeoutException discarded) {
				// Changing worlds can discard a queued observation.
			}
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

	Object level() throws Exception {
		return read(minecraft, "level");
	}

	long ticks() throws Exception {
		return ((Number) read(player(), "tickCount")).longValue();
	}

	Object config() throws Exception {
		return invoke(mod.getMethod("config"), null);
	}

	Object state() throws Exception {
		return invoke(mod.getMethod("stateMachine"), null);
	}

	Object library() throws Exception {
		return invoke(mod.getMethod("library"), null);
	}

	Object feature(String name) throws Exception {
		Field field = mod.getDeclaredField(name);
		field.setAccessible(true);
		return field.get(null);
	}

	Object[] channels() throws Exception {
		Object state = state();
		return new Object[] {read(state, "regularChannel"), read(state, "heavyChannel")};
	}

	String snapshot() throws Exception {
		Object state = state();
		StringBuilder result = new StringBuilder();
		result.append("player=").append(player() == null ? "absent" : ticks() + "t hp=" + call(player(), "getHealth"));
		if (player() != null) result.append(" absorption=").append(call(player(), "getAbsorptionAmount"))
				.append(" hurt=").append(read(player(), "hurtTime"));
		result.append(" phase=").append(read(state, "phase"));
		result.append(" aggro=").append(call(read(state, "aggro"), "getAggroCount"));
		result.append(" pvpHP=").append(call(read(state, "damage"), "getRecentDamageHp"));
		result.append(" pvpDealtHP=").append(call(read(state, "damage"), "getRecentDealtDamageHp"));
		result.append(" pvpSeconds=").append(read(state, "playerCombatSecondsLeft"));
		result.append(" grace=").append(read(state, "graceSecondsLeft"));
		result.append(" vanillaGain=").append(call(state, "getVanillaMusicGain"));
		for (Object channel : channels()) {
			result.append(" [").append(call(channel, "getLoaded"))
					.append(" frame=").append(call(channel, "getPlaybackFrame"))
					.append(" gain=").append(call(channel, "getCurrentGain"))
					.append(" target=").append(call(channel, "getTargetGain")).append("]");
		}
		return result.toString();
	}

	void awaitWorld() throws Exception {
		await("the opponent's loading screen to close", 60, () -> player() != null && ticks() >= 60
				&& screen() == null && overlay() == null);
	}

	// Leave room for server/client skew when waiting for a full-strength hit.
	void prepareHit() throws Exception {
		long start = onClient(this::ticks);
		long sent = System.nanoTime();
		await("the unarmed attack cooldown", 10, () -> ticks() >= start + 8
				&& System.nanoTime() - sent >= TimeUnit.MILLISECONDS.toNanos(350));
	}

	void attack() throws Exception {
		List<Object> players = livingEntities("RemotePlayer");
		require(players.size() == 1, "Expected exactly one opponent, found " + players);
		Object target = players.get(0);
		System.out.println("[client-test] attack at tick " + ticks() + " from " + player() + " to " + target);
		call(read(minecraft, "gameMode"), "attack",
				new Class<?>[] {type("net.minecraft.world.entity.player.Player"),
						type("net.minecraft.world.entity.Entity")}, player(), target);
		// Vanilla swings immediately after sending the attack. Swinging before
		// the cooldown wait can leave older clients with no visible attacker.
		Class<?> hand = type("net.minecraft.world.InteractionHand");
		try {
			call(player(), "swing", new Class<?>[] {hand}, hand.getField("MAIN_HAND").get(null));
		} catch (NoSuchMethodException newerAnimation) {
			// The newer protocol sends the animation with the attack.
			type("net.minecraft.world.entity.LivingEntity").getMethod("isSwinging");
		}
	}

	List<Object> livingEntities(String simpleName) throws Exception {
		return entities(simpleName, true);
	}

	List<Object> entities(String simpleName) throws Exception {
		return entities(simpleName, false);
	}

	private List<Object> entities(String simpleName, boolean livingOnly) throws Exception {
		Object player = player();
		Object level = level();
		Object box = call(call(player, "getBoundingBox"), "inflate", new Class<?>[] {double.class}, 40.0);
		List<?> nearby = (List<?>) call(level, "getEntities",
				new Class<?>[] {type("net.minecraft.world.entity.Entity"), box.getClass()}, player, box);
		List<Object> matching = new ArrayList<>();
		for (Object candidate : nearby) {
			if (candidate.getClass().getSimpleName().equals(simpleName)
					&& (!livingOnly || (Boolean) call(candidate, "isAlive"))) {
				matching.add(candidate);
			}
		}
		return matching;
	}

	// The chat HUD moved under Gui.hud in 26.2.
	private Object chatHud() throws Exception {
		Object gui = read(minecraft, "gui");
		return call(screensOnGui ? read(gui, "hud") : gui, "getChat");
	}

	void clearTestChat() throws Exception {
		onClient(() -> call(chatHud(), "clearMessages", new Class<?>[] {boolean.class}, false));
	}

	// Inspect Minecraft's actual local history, including each component's click event.
	List<Object> notices(String fragment) throws Exception {
		List<Object> found = new ArrayList<>();
		for (Object line : (List<?>) read(chatHud(), "allMessages")) {
			Object message;
			try {
				message = call(line, "content");
			} catch (NoSuchMethodException legacy) {
				message = call(line, "getMessage");
			}
			String text = (String) call(message, "getString");
			if (text.startsWith("[Battle Music] ") && text.contains(fragment)) found.add(message);
		}
		return found;
	}

	private Object action(Object message, String label) throws Exception {
		for (Object part : (List<?>) call(message, "getSiblings")) {
			if (!label.equals(call(part, "getString"))) continue;
			Object style = call(part, "getStyle");
			require(call(style, "getClickEvent") != null, "Missing click event for " + label);
			return style;
		}
		throw new AssertionError("Missing chat action " + label + " in " + call(message, "getString"));
	}

	void checkFileLink(Object message, String label, java.nio.file.Path target) throws Exception {
		Object click = call(action(message, label), "getClickEvent");
		String path;
		if (click.getClass().getSimpleName().equals("OpenFile")) {
			path = (String) call(click, "path");
		} else {
			require(call(click, "getAction").toString().equals("OPEN_FILE"), "Expected OPEN_FILE");
			path = (String) call(click, "getValue");
		}
		require(java.nio.file.Paths.get(path).toAbsolutePath().normalize().equals(target.toAbsolutePath().normalize()),
				label + " targets " + path + " instead of " + target);
	}

	void checkIssueLink(Object message) throws Exception {
		Object click = call(action(message, "GitHub issue"), "getClickEvent");
		String url;
		if (click.getClass().getSimpleName().equals("OpenUrl")) {
			url = call(click, "uri").toString();
		} else {
			require(call(click, "getAction").toString().equals("OPEN_URL"), "Expected OPEN_URL");
			url = (String) call(click, "getValue");
		}
		require("https://github.com/Lemon553311-dev/battlemusic/issues/new".equals(url), "Unexpected issue URL " + url);
	}

	// Exercise recovery against a damaged copy in the test instance. Keep the
	// current gameplay config active so later scenarios keep their fixtures.
	void checkRecoveryChat(java.nio.file.Path configDir) throws Exception {
		java.nio.file.Path file = configDir.resolve("battlemusic.json");
		byte[] original = java.nio.file.Files.readAllBytes(file);
		byte[] damaged = "{broken".getBytes(java.nio.charset.StandardCharsets.UTF_8);
		try {
			java.nio.file.Files.write(file, damaged);
			Object recovered = savedConfig();
			Class<?> adapter = type("me.lemon553311.battlemusic.chat.ClientChat");
			Object chat = invoke(adapter.getMethod("create", recovered.getClass(), library().getClass()),
					null, recovered, library());
			Method tick = chat.getClass().getMethod("tick", boolean.class, boolean.class);
			for (int i = 0; i < 150; i++) invoke(tick, chat, true, false);
			List<Object> found = notices("Failed to read/parse the configuration file.");
			require(found.size() == 1, "Expected one recovery message");
			require(call(found.get(0), "getString").toString().contains("Fallback default settings"), "Missing fallback advice");
			checkFileLink(found.get(0), "[Open Folder]", configDir);
			require(Arrays.equals(damaged, java.nio.file.Files.readAllBytes(file)), "Recovery overwrote the config");
		} finally {
			java.nio.file.Files.write(file, original);
		}
	}

	void checkSettingsLink(Object message) throws Exception {
		Object style = action(message, "[Open settings]");
		Class<?> styleClass = type("net.minecraft.network.chat.Style");
		Class<?> chat = type("net.minecraft.client.gui.screens.ChatScreen");
		Object screen;
		try {
			screen = chat.getConstructor(String.class).newInstance("");
		} catch (NoSuchMethodException modern) {
			screen = chat.getConstructor(String.class, boolean.class).newInstance("", false);
		}
		setScreen(screen);
		try {
			try {
				invoke(chat.getDeclaredMethod("handleComponentClicked", styleClass, boolean.class), screen, style, false);
			} catch (NoSuchMethodException legacy) {
				invoke(screenClass.getDeclaredMethod("handleComponentClicked", styleClass), screen, style);
			}
			require(screen() != null && call(call(screen(), "getTitle"), "getString").equals("Battle Music"),
					"Chat did not open Battle Music settings");
			checkWarningTab((Map<?, ?>) call(screen(), "getCategorizedEntries"));
		} finally {
			setScreen(null);
		}
	}

	void saveToggle(String label, boolean oldValue, boolean newValue) throws Exception {
		Object settings = onClient(() -> editToggle(label, oldValue, newValue));
		awaitSaveAndDone(settings, "an enabled Save and Done button after editing " + label);
	}

	private void awaitSaveAndDone(Object settings, String description) throws Exception {
		// Cloth computes the button label and enabled state during rendering. Let it
		// render on the game thread before trying to save the edited setting.
		await(description, 10, () -> {
			if (screen() != settings) return false;
			Class<?> buttonType = type("net.minecraft.client.gui.components.Button");
			Method translate = type("net.minecraft.client.resources.language.I18n")
					.getMethod("get", String.class, Object[].class);
			Object saveLabel = invoke(translate, null, "text.cloth-config.save_and_done", new Object[0]);
			for (Object child : (List<?>) call(settings, "children")) {
				if (!buttonType.isInstance(child) || !(Boolean) read(child, "active")
						|| !(Boolean) read(child, "visible")) continue;
				if (!saveLabel.equals(call(call(child, "getMessage"), "getString"))) continue;
				press(child);
				return true;
			}
			return false;
		});
	}

	void verifyAllSettingsWidgets(Path workspace) throws Exception {
		Object initialPool = onClient(() -> read(config(), "playerCombatMusicPool"));
		Object cycledPool = onClient(() -> inspectWidgetsAndCyclePool(null));
		Path screenshots = Files.createDirectories(workspace.resolve("settings"));
		int tabCount = onClient(() -> ((Map<?, ?>) call(screen(), "getCategorizedEntries")).size());
		for (int i = 0; i < tabCount; i++) {
			final int idx = i;
			String tab = onClient(() -> {
				// Changing just the index leaves the previous tab's list on screen.
				Object button = ((List<?>) read(screen(), "tabButtons")).get(idx);
				if (idx != 0) pressTab(button);
				return (String) call(call(screen(), "getSelectedCategory"), "getString");
			});
			String file = tab.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
			captureTab(screenshots.resolve(file + ".png"), tab);
			if (tab.equals("Songs")) {
				Object toggle = onClient(() -> read(entry("Seek Mode"), "buttonWidget"));
				onClient(() -> {
					Object split = songEntry("[Seek Mode] Split point (m:ss)");
					require(Boolean.FALSE.equals(call(split, "isEditable")), "Split editable with Seek Mode off");
					press(toggle);
					require(Boolean.TRUE.equals(call(split, "isEditable")), "Seek Mode failed to enable split");
					call(split, "setValue", new Class<?>[]{String.class}, "3:60");
					require(((java.util.Optional<?>) call(split, "getConfigError")).isPresent(), "Invalid time accepted");
					call(split, "setValue", new Class<?>[]{String.class}, "0:00.5");
					return null;
				});
				captureTab(screenshots.resolve("songs-seek.png"), tab);
				onClient(() -> { press(toggle); return null; });
			}
			if (tab.equals("Bosses")) {
				onClient(() -> { clickBossList(17); return null; });
				captureTab(screenshots.resolve("bosses-new-row.png"), tab);
				onClient(() -> {
					Object ids = entry("Extra boss entity IDs");
					require(Arrays.asList("", "cow").equals(call(ids, "getValue")), "Missing new ID field");
					clickBossList(30);
					require(Arrays.asList("cow").equals(call(ids, "getValue")), "Remove did not target the new field");
					return null;
				});
			}
		}
		awaitSaveAndDone(onClient(this::screen), "Save and Done after cycling PvP music pool");
		onClient(() -> {
			require(cycledPool.equals(read(savedConfig(), "playerCombatMusicPool")),
					"Cycled EnumSelector playerCombatMusicPool did not persist");
			return null;
		});

		Object restoreScreen = onClient(() -> inspectWidgetsAndCyclePool(initialPool));
		awaitSaveAndDone(restoreScreen, "Save and Done after restoring PvP music pool");
		onClient(() -> {
			require(initialPool.equals(read(savedConfig(), "playerCombatMusicPool")),
					"Restored EnumSelector playerCombatMusicPool did not persist");
			return null;
		});
	}

	private Object songEntry(String name) throws Exception {
		for (Object field : (List<?>) call(entry("♪ regular.ogg"), "getValue")) {
			if (name.equals(call(call(field, "getFieldName"), "getString"))) return field;
		}
		throw new AssertionError("Missing song control " + name);
	}

	private Object entry(String name) throws Exception {
		for (Object list : ((Map<?, ?>) call(screen(), "getCategorizedEntries")).values()) {
			for (Object entry : (List<?>) list) {
				if (name.equals(call(call(entry, "getFieldName"), "getString"))) return entry;
			}
		}
		throw new AssertionError("Missing entry " + name);
	}

	private void captureTab(Path png, String tab) throws Exception {
		// Keep the test cursor off the controls. Cloth computes the + and -
		// hitboxes only while the pointer is inside the scrolling list, so
		// park it in the empty space below the boss IDs for those captures.
		long before = onClient(() -> {
			Object mouse = read(minecraft, "mouseHandler");
			field(mouse, "xpos").setDouble(mouse, 8);
			double height = ((Number) call(call(minecraft, "getWindow"), "getHeight")).doubleValue();
			field(mouse, "ypos").setDouble(mouse, tab.equals("Bosses") ? height * 0.7 : 8);
			return ticks();
		});
		await("render " + tab, 10, () -> ticks() >= before + 6
				&& tab.equals(call(call(screen(), "getSelectedCategory"), "getString")) && overlay() == null);
		WarningPixels.capture(png);
	}

	private void pressTab(Object button) throws Exception {
		for (Method method : button.getClass().getMethods()) {
			if (!method.getName().equals("onPress")) continue;
			// Newer Cloth accepts an unused InputWithModifiers argument.
			invoke(method, button, new Object[method.getParameterCount()]);
			return;
		}
		throw new AssertionError("No Cloth tab action");
	}

	private void clickBossList(int offset) throws Exception {
		Object rectangle = read(read(entry("Extra boss entity IDs"), "labelWidget"), "rectangle");
		require(((Number) read(rectangle, "width")).intValue() > 0, "Cloth did not lay out the boss ID buttons");
		double x = ((Number) read(rectangle, "x")).doubleValue() + offset;
		double y = ((Number) read(rectangle, "y")).doubleValue() + 8;
		Object list = read(screen(), "listWidget");
		try {
			call(list, "mouseClicked", new Class<?>[]{double.class, double.class, int.class}, x, y, 0);
		} catch (NoSuchMethodException modern) {
			Class<?> info = type("net.minecraft.client.input.MouseButtonInfo");
			Class<?> event = type("net.minecraft.client.input.MouseButtonEvent");
			Object left = info.getConstructor(int.class, int.class).newInstance(0, 0);
			Object click = event.getConstructor(double.class, double.class, info).newInstance(x, y, left);
			call(list, "mouseClicked", new Class<?>[]{event, boolean.class}, click, false);
		}
	}

	private Object inspectWidgetsAndCyclePool(Object targetPool) throws Exception {
		Class<?> factory = type("me.lemon553311.battlemusic.config.ClothConfigScreen");
		Object screen = invoke(factory.getMethod("build", screenClass), null, (Object) null);
		setScreen(screen);

		Map<?, ?> categories = (Map<?, ?>) call(screen, "getCategorizedEntries");
		List<String> expectedTabs = new ArrayList<>(Arrays.asList(
				"Songs", "General", "Warning cues", "Detection", "Heavy Battle & PvP", "Bosses", "Playback Behaviour"));
		require(categories.size() == expectedTabs.size(), "Unexpected settings category count");
		require("Songs".equals(call(call(screen, "getSelectedCategory"), "getString")), "Songs must open first");
		Map<String, Object> entries = new java.util.HashMap<>();
		for (Map.Entry<?, ?> category : categories.entrySet()) {
			String tabName = (String) call(category.getKey(), "getString");
			expectedTabs.remove(tabName);
			for (Object entry : (List<?>) category.getValue()) {
				String entryLabel = (String) call(call(entry, "getFieldName"), "getString");
				entries.put(entryLabel, entry);
			}
		}
		require(expectedTabs.isEmpty(), "Missing settings categories: " + expectedTabs);
		checkWarningTab(categories);

		require(Boolean.TRUE.equals(call(entries.get("Enabled"), "getValue")), "Expected Enabled toggle = true");
		require(Integer.valueOf(100).equals(call(entries.get("Regular Battle volume"), "getValue")),
				"Expected IntSlider Regular Battle volume = 100");
		require(call(entries.get("Fade-out duration (seconds)"), "getValue") instanceof Double,
				"Expected DoubleListEntry for Fade-out duration (seconds)");
		Object bossIds = call(entries.get("Extra boss entity IDs"), "getValue");
		require(bossIds instanceof List && ((List<?>) bossIds).contains("cow"),
				"Expected StringListListEntry Extra boss entity IDs to contain cow");

		Object regularSub = entries.get("\u266A regular.ogg");
		require(regularSub != null, "Missing SubCategoryListEntry for regular.ogg");
		call(regularSub, "setExpanded", new Class<?>[] {boolean.class}, true);
		List<?> subChildren = (List<?>) call(regularSub, "getValue");
		Map<String, Object> subEntries = new java.util.HashMap<>();
		for (Object child : subChildren) {
			subEntries.put((String) call(call(child, "getFieldName"), "getString"), child);
		}
		require(Integer.valueOf(100).equals(call(subEntries.get("Volume"), "getValue")),
				"Expected sub-category Volume IntSlider = 100");
		require("0:00".equals(call(subEntries.get("Start at (m:ss)"), "getValue")),
				"Expected Start at (m:ss) = 0:00");
		require("0:00.5".equals(call(subEntries.get("[Seek Mode] Split point (m:ss)"), "getValue")),
				"Expected sub-category StringListEntry Split point (m:ss) = 0:00.5");
		require(Integer.valueOf(50).equals(call(subEntries.get("Weight"), "getValue")),
				"Expected sub-category Weight IntSlider = 50");

		Object poolEntry = entries.get("PvP music folders (music pool)");
		require(poolEntry != null, "Missing EnumSelector entry PvP music pool");
		Object beforePool = call(poolEntry, "getValue");
		Object poolButton = read(poolEntry, "buttonWidget");
		for (int attempt = 0; attempt < 6; attempt++) {
			press(poolButton);
			Object currentPool = call(poolEntry, "getValue");
			if (targetPool == null ? !currentPool.equals(beforePool) : targetPool.equals(currentPool)) {
				return targetPool == null ? currentPool : screen;
			}
		}
		throw new AssertionError("Failed to cycle PvP music pool EnumSelector widget");
	}

	private Object editToggle(String label, boolean oldValue, boolean newValue) throws Exception {
		Class<?> factory = type("me.lemon553311.battlemusic.config.ClothConfigScreen");
		Object screen = invoke(factory.getMethod("build", screenClass), null, (Object) null);
		setScreen(screen);

		Map<?, ?> categories = (Map<?, ?>) call(screen, "getCategorizedEntries");
		if ("Enable warning cues".equals(label)) checkWarningTab(categories);
		for (Object category : categories.values()) {
			for (Object entry : (List<?>) category) {
				Object fieldName = call(entry, "getFieldName");
				if (!label.equals(call(fieldName, "getString"))) continue;
				require(Boolean.valueOf(oldValue).equals(call(entry, "getValue")), "Unexpected initial value for " + label);
				Object button = read(entry, "buttonWidget");
				press(button);
				require(Boolean.valueOf(newValue).equals(call(entry, "getValue")), "The " + label + " widget did not change");
				return screen;
			}
		}
		throw new AssertionError("The settings screen has no " + label + " entry");
	}

	private void checkWarningTab(Map<?, ?> categories) throws Exception {
		boolean folderFound = false;
		List<String> controls = new ArrayList<>(Arrays.asList("Enable warning cues",
				"Heavy battle HP threshold image splash",
				"One totem left warning", "Sound cue volume", "Image size", "Start transparency",
				"End transparency", "Transition (seconds)", "Hold (seconds)", "Final fade-out (seconds)"));
		for (Map.Entry<?, ?> category : categories.entrySet()) {
			String name = (String) call(category.getKey(), "getString");
			require(!name.equals("Fun"), "Old password tab is still present");
			if (!name.equals("Warning cues")) continue;
			for (Object entry : (List<?>) category.getValue()) {
				controls.remove(call(call(entry, "getFieldName"), "getString"));
				if (!entry.getClass().getSimpleName().equals("TextListEntry")) continue;
				Object component = read(entry, "text");
				if (!call(component, "getString").toString().contains("Open battlemusic folder")) continue;
				Object click = call(call(component, "getStyle"), "getClickEvent");
				require(click != null, "Folder action has no click event");
				String path;
				if (click.getClass().getSimpleName().equals("OpenFile")) {
					path = (String) call(click, "path");
				} else {
					require(call(click, "getAction").toString().equals("OPEN_FILE"), "Expected OPEN_FILE");
					path = (String) call(click, "getValue");
				}
				folderFound = java.nio.file.Files.isSameFile(java.nio.file.Paths.get(path),
						(java.nio.file.Path) call(library(), "getRootFolder"));
			}
		}
		require(controls.isEmpty(), "Missing Warning cues controls " + controls);
		require(folderFound, "Warning cues must open the music root");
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

	Object savedConfig() throws Exception {
		return invoke(config().getClass().getMethod("load"), null);
	}

	Object soundManager() throws Exception {
		return call(minecraft, "getSoundManager");
	}

	Object soundEngine() throws Exception {
		return read(soundManager(), "soundEngine");
	}

	Object musicManager() throws Exception {
		return call(minecraft, "getMusicManager");
	}

	float calculateSoundVolume(Object soundInstance) throws Exception {
		Object engine = soundEngine();
		Method method = engine.getClass().getDeclaredMethod("calculateVolume",
				type("net.minecraft.client.resources.sounds.SoundInstance"));
		return ((Number) invoke(method, engine, soundInstance)).floatValue();
	}

	Float calculateSourceVolume(float volume, String soundSourceName) throws Exception {
		Object engine = soundEngine();
		Class<?> sourceClass = type("net.minecraft.sounds.SoundSource");
		Method method;
		try {
			method = engine.getClass().getDeclaredMethod("calculateVolume", float.class, sourceClass);
		} catch (NoSuchMethodException pre119) {
			return null;
		}
		Object source = invoke(sourceClass.getMethod("valueOf", String.class), null, soundSourceName);
		return ((Number) invoke(method, engine, volume, source)).floatValue();
	}

	private Object emptySound() throws Exception {
		Class<?> soundManagerClass = type("net.minecraft.client.sounds.SoundManager");
		for (String name : new String[] {"EMPTY_SOUND", "INTENTIONALLY_EMPTY_SOUND"}) {
			try {
				Field field = soundManagerClass.getDeclaredField(name);
				field.setAccessible(true);
				return field.get(null);
			} catch (NoSuchFieldException ignored) {
				// Renamed or removed in newer releases (e.g. 26.4).
			}
		}
		Class<?> soundClass = type("net.minecraft.client.resources.sounds.Sound");
		for (Field field : soundManagerClass.getDeclaredFields()) {
			if (java.lang.reflect.Modifier.isStatic(field.getModifiers())
					&& soundClass.isAssignableFrom(field.getType())) {
				field.setAccessible(true);
				return field.get(null);
			}
		}
		return null;
	}

	Object dummySoundInstance(String soundSourceName) throws Exception {
		Class<?> sourceClass = type("net.minecraft.sounds.SoundSource");
		Object source = invoke(sourceClass.getMethod("valueOf", String.class), null, soundSourceName);
		Object emptySound = emptySound();
		Class<?> soundInstanceClass = type("net.minecraft.client.resources.sounds.SoundInstance");
		return java.lang.reflect.Proxy.newProxyInstance(
				mod.getClassLoader(),
				new Class<?>[] {soundInstanceClass},
				(proxy, method, args) -> {
					String name = method.getName();
					if ("getSource".equals(name)) return source;
					if ("getVolume".equals(name) || "getPitch".equals(name)) return Float.valueOf(1.0f);
					if ("getSound".equals(name)) return emptySound;
					if ("hashCode".equals(name)) return Integer.valueOf(System.identityHashCode(proxy));
					if ("equals".equals(name)) return Boolean.valueOf(args != null && args.length == 1 && proxy == args[0]);
					if ("toString".equals(name)) return "DummySoundInstance(" + soundSourceName + ")";
					Class<?> ret = method.getReturnType();
					if (ret == boolean.class) return Boolean.FALSE;
					if (ret == byte.class) return Byte.valueOf((byte) 0);
					if (ret == short.class) return Short.valueOf((short) 0);
					if (ret == int.class) return Integer.valueOf(0);
					if (ret == long.class) return Long.valueOf(0L);
					if (ret == float.class) return Float.valueOf(0f);
					if (ret == double.class) return Double.valueOf(0d);
					if (ret == char.class) return Character.valueOf('\0');
					return null;
				});
	}

	float musicSliderVolume() throws Exception {
		Class<?> sourceClass = type("net.minecraft.sounds.SoundSource");
		Object music = invoke(sourceClass.getMethod("valueOf", String.class), null, "MUSIC");
		Object options = read(minecraft, "options");
		return ((Number) call(options, "getSoundSourceVolume", new Class<?>[] {sourceClass}, music)).floatValue();
	}

	void logInfo(String message) {
		try {
			Field field = mod.getField("LOGGER");
			Object logger = field.get(null);
			field.getType().getMethod("info", String.class).invoke(logger, message);
		} catch (Exception ignored) {
			// Best-effort marker forwarding so Forge/NeoForge latest.log mirrors stdout scenario markers.
		}
	}

	Class<?> type(String name) throws ClassNotFoundException {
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
