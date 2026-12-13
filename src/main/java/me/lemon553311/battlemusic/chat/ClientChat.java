package me.lemon553311.battlemusic.chat;

import me.lemon553311.battlemusic.BattleMusicClient;
import me.lemon553311.battlemusic.audio.MusicLibrary;
import me.lemon553311.battlemusic.config.BattleMusicConfig;
import me.lemon553311.battlemusic.config.ClothConfigScreen;
import me.lemon553311.battlemusic.platform.Platform;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.MutableComponent;
//? if >=1.19 {
import net.minecraft.network.chat.Component;
//?} else {
/*import net.minecraft.network.chat.TextComponent;
*///?}

import java.nio.file.Path;

/** Local system messages. Never send commands, filenames or paths to the server. */
public final class ClientChat {
	private static final String ISSUES = "https://github.com/Lemon553311-dev/battlemusic/issues/new";
	private static final String SEEK_HELP = "No playable Seek Mode songs. In the Battle Music settings \"Songs\" tab, "
			+ "set a valid \"Heavy starts at\" timestamp and a Frequency greater than zero for an Ogg Vorbis track.";
	private static ClickEvent settings;

	private ClientChat() {}

	public static ChatWarnings create(BattleMusicConfig config, MusicLibrary library) {
		return new ChatWarnings(config, library, ClientChat::show);
	}

	private static void show(ChatWarnings.Problem problem, Path file) {
		LocalPlayer player = Minecraft.getInstance().player;
		if (player == null) return;
		Path music = BattleMusicClient.library().getRootFolder();
		Path logs = Platform.gameDir().resolve("logs");
		MutableComponent message = text("[Battle Music] ");
		switch (problem) {
			case CONFIG:
				message.append("Failed to read/parse the configuration file. Fallback default settings are being used. "
						+ "Original config file ignored (delete battlemusic.json if you have no idea what's going on!) ")
						.append(fileLink(Platform.configDir(), "[Open Folder]"));
				break;
			case AUDIO:
				message.append("Something went really wrong! Please submit a ")
						.append(link("GitHub issue", issueLink())).append(" with your logs attached. ")
						.append(fileLink(logs, "[Open log folder]"));
				break;
			case EMPTY:
				message.append("No music found! Move .ogg (Vorbis) audio files into the battlemusic/ folder. ")
						.append(fileLink(music, "[Open Folder]"))
						.append("\nShort tutorial\nBy default, battle music plays from Regular Battle/ when at least 5 enemy mobs "
								+ "target you. With lots of mobs or low HP, music from Heavy Battle/ plays. "
								+ "Put your tracks in those subfolders. Check out the mod settings to tune it how you like. ")
						.append(settingsLink());
				break;
			case ZERO_FREQUENCY:
				message.append("All songs have their Frequency set to zero. In Songs, raise Frequency above zero "
						+ "on at least one track so it can play. ").append(settingsLink());
				break;
			case EMPTY_SEEK:
				message.append(SEEK_HELP + " ").append(settingsLink());
				break;
			case BAD_SEEK:
				message.append(file.getFileName() + " has an invalid Heavy starts at timestamp. "
						+ "Use a point inside the song. ").append(settingsLink());
				break;
			case BAD_TRACK:
			case PLAYBACK:
				message.append("Could not play " + file.getFileName() + (problem == ChatWarnings.Problem.BAD_TRACK
						? ". Check that it is Ogg Vorbis and see the game log. " : ". See the game log for details. "))
						.append(fileLink(music, "[Open battle music folder]")).append(" ")
						.append(fileLink(logs.resolve("latest.log"), "[Open latest.log]"));
				break;
			case CUE:
				message.append("Warning cue splash image or sound could not be loaded. (Corrupted file?) ")
						.append(fileLink(music, "[Open Folder]"));
				break;
			default:
				throw new IllegalArgumentException("Unknown chat warning " + problem);
		}
		//? if >=26.1 {
		/*player.sendSystemMessage(message);
		*///?} else {
		player.displayClientMessage(message, false);
		//?}
	}

	private static MutableComponent text(String value) {
		//? if >=1.19 {
		return Component.literal(value);
		//?} else {
		/*return new TextComponent(value);
		*///?}
	}

	private static MutableComponent link(String label, ClickEvent click) {
		return text(label).withStyle(style -> style.withColor(ChatFormatting.AQUA)
				.withUnderlined(true).withClickEvent(click));
	}

	public static MutableComponent fileLink(Path file, String label) {
		return link(label, openFile(file));
	}

	private static ClickEvent openFile(Path path) {
		Path absolute = path.toAbsolutePath().normalize();
		//? if >=1.21.5 {
		return new ClickEvent.OpenFile(absolute.toFile());
		//?} else {
		/*return new ClickEvent(ClickEvent.Action.OPEN_FILE, absolute.toString());
		*///?}
	}

	private static ClickEvent issueLink() {
		//? if >=1.21.5 {
		return new ClickEvent.OpenUrl(java.net.URI.create(ISSUES));
		//?} else {
		/*return new ClickEvent(ClickEvent.Action.OPEN_URL, ISSUES);
		*///?}
	}

	private static MutableComponent settingsLink() {
		if (!Platform.hasClothConfig()) return fileLink(Platform.configDir(), "[Open config folder]");
		if (settings == null) settings = openFile(Platform.configDir().resolve("battlemusic.json"));
		return link("[Open settings]", settings);
	}

	// Only the exact event object created above can open this screen. A server
	// message with identical text, a command or even an identical path cannot.
	public static boolean openSettings(ClickEvent click) {
		if (click == null || click != settings) return false;
		Minecraft client = Minecraft.getInstance();
		//? if >=26.2 {
		/*client.gui.setScreen(ClothConfigScreen.build(null));
		*///?} else {
		client.setScreen(ClothConfigScreen.build(null));
		//?}
		return true;
	}
}
