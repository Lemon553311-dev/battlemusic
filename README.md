# Minecraft Battle Music mod

![Minecraft](https://img.shields.io/badge/Minecraft-1.16.5+-green)
![Minecraft](https://img.shields.io/badge/Minecraft-26.3-green)

This mod plays your music files during mob/PVP battles.

**Version support: Minecraft 1.16.5 - 26.3 (Fabric/Forge/NeoForge)**

## Features

- **Mob battles:** starts when 5 hostile mobs are aggroed on you.
- **Heavy mode:** changes to a separate "heavy" playlist when the health drops low or a boss shows up.
- **PvP trigger:** Taking a set number damage from another player starts combat music. 
- **Boss detection:** Starts playing the heavy playlist when bosses are in range, plus optional mini-bosses (Elder Guardian, Ravager, Evoker, Piglin Brute) and any extra entity IDs configured.
- **Battle resume:** if a new fight starts right after the last, it picks the track back up where it faded.
- **Configurable everything:** detection range, thresholds, fade times, pools, and more, editable in-game (req. ModMenu and Cloth Config) or via the JSON config.

## Dependencies

1. Fabric: [Fabric Loader](https://fabricmc.net/use/) + [Fabric API](https://modrinth.com/mod/fabric-api)
2. Forge / NeoForge: matching loader for your Minecraft version
3. (optional, very recommended) [Mod Menu](https://modrinth.com/mod/modmenu) and [Cloth Config](https://modrinth.com/mod/cloth-config)


## Adding your music

On first launch the mod makes a `battlemusic` folder inside your Minecraft instance directory with two subfolders:

```
Regular Battle/
Heavy Battle/
```

Add your music corresponding to the folder.

**Requires Vorbis (`.ogg`) audio files.**
## Music play conditions

- **Regular battle** starts when a number of mobs (default 5) in the detection radius (default 25) are attacking the player.
- **Heavy battle** crossfades when your health is at/below a threshold (default 6HP / 3 hearts), or a boss is nearby. Once heavy, it stays heavy until the whole fight ends.
- **PvP** starts combat music after you take enough damage from another player (default 6 HP within 5 seconds). Further player hits refresh the PvP timeout (default 15 seconds). The music pool can be heavy, regular, or both.
- After mob or boss combat ends, music waits for the fade-out delay (default 7 seconds). PvP-only fights begin fading when their timeout expires.

## License

MIT
