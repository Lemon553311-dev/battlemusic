# Minecraft Battle Music mod

Mod that plays your music files during mob/PVP battles. Pretty cool stuff!

**Note: The Battle Music mod does not include any songs. You are required to set up the mod before hand with your own .ogg Vorbis music files before hand.**

If you don't feel like reading all this, just refer to the chat warnings i guess.........

## Features

- **Mob battles:** starts when 5 hostile mobs are aggroed on you.
- **Heavy Battle:** changes to a separate "heavy" playlist when the health drops low or a boss shows up.
    - **Seek mode:** as an alternative to a separate playlist instead, seeks to a point in a song on heavy battle trigger.
- **PvP trigger** starts your selected playlist when you take enough damage from players. (best effort at detecting pvp, sorry!)
- **Boss detection:** Triggers heavy combat/instant seek when bosses are in range, including optional mini-bosses (Elder Guardian, Ravager, Evoker, Piglin Brute) and any extra entity IDs configured.
- **Warning cues:** flash your own warning image and play a cue sound for low HP or one totem left.
- **Configurable everything:** detection range, thresholds, fade times, opacity timing, and a lot more.

## Dependencies

Pretty much none except the obvious
1. For Fabric Loader: [Fabric API](https://modrinth.com/mod/fabric-api).
2. For Forge/NeoForge: no dependencies except the matching mod loader for the running Minecraft version
2. Both mod loaders: **(optional, very recommended)** [Mod Menu](https://modrinth.com/mod/modmenu) and [Cloth Config](https://modrinth.com/mod/cloth-config)

## Adding your music

On first launch the mod makes a `battlemusic` folder inside your Minecraft instance directory with two subfolders:

```
Regular Battle/
Heavy Battle/
```

Alternatively in the mod's config menu open **Songs** tab and click **Open music folder**. Move tracks into either subfolder and you're set. Expand a song to adjust its volume, weight (chance of getting picked) and start time.

**You must use Ogg Vorbis music files only. Other file formats are not supported.** Game restarts are not required.

## Default music play conditions

- **Regular battle** starts when a number of mobs (default 5) in the detection radius (default 25) are attacking the player.
- **Heavy battle** starts when your health reaches a threshold (default 6 HP / 3 hearts), a boss is nearby, or enough mobs are aggroed (default 15).
- **PvP** starts combat music after you take enough damage from another player (default 6 HP within 5 seconds). Further player hits refresh the PvP timeout (default 15 seconds).
- After mob or boss combat ends, music waits for the fade-out delay (default 7 seconds). PvP-only fights begin fading when their timeout expires.

### Seek Mode

**Alternative playback method for Heavy Battles.** Instead of having two different playlist, both playlist will get merged and only configured songs will play. Essentially the timestamp splits a single song into regular and heavy battle.

In the **Songs** tab, enable **Seek Mode** and set **[Seek Mode] Heavy starts at (m:ss)** on each song you want to use for Seek Mode. **Any unconfigured song will *not* be played.** 

Regular combat loops from the beginning to the timestamp. Heavy combat jumps to that timestamp in the same song and loops through the end. Heavy battle stays active until combat ends. PvP uses full tracks from the chosen pool and ignores Seek Mode.

## Warning cues

Spice up your battle with even more adrenaline! Flash an image and play a sound cue.

1. Select the **Warning cues** tab in the mod's settings and click **Open battlemusic folder**.
2. Replace any of the three empty files directly in that folder. **Do not change the filenames as shown below, including their extensions.** Leave a file empty to skip that part of the warning.
3. Make sure to turn on **Enable warning cues**, select the triggers you want and save.

---

* `low_hp.png` - Flashes when heavy battle is triggered
* `one_totem.png` - Flashes when your second last totem breaks
* `warning_cue.gg` - Plays when any of the two are triggered. (Do not mistake this with music! Should be a sound effect!)

You are able to configure the size of the image and it's scaling, transparency, time, etc. Refer to the in-game settings.

## License

MIT
