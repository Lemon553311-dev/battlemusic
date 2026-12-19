# Minecraft Battle Music mod

![Minecraft](https://img.shields.io/badge/Minecraft-1.16.5+-green)
![Minecraft](https://img.shields.io/badge/Minecraft-26.4-green)

Mod that plays your music files during mob/PVP battles. Pretty cool stuff! 

**Version support: Minecraft 1.16.5 - 26.4 (Fabric/Forge/NeoForge)**

## Features

- **Mob battles:** starts when 5 hostile mobs are aggroed on you.
- **Heavy mode:** changes to a separate "heavy" playlist when the health drops low or a boss shows up.
- **PvP trigger** starts your selected playlist when you take enough damage from players.
- **Boss detection:** Triggers Heavy combat when bosses are in range, including optional mini-bosses (Elder Guardian, Ravager, Evoker, Piglin Brute) and any extra entity IDs configured.
- **Battle resume:** if a new fight starts right after the last, it picks the track back up where it faded.
- **Warning cues** can flash your own images and play a shared sound for low HP or one totem left.
- **Configurable everything:** detection range, thresholds, fade times, pools, and more, editable in-game (req. Cloth Config, plus Mod Menu on Fabric) or via the JSON config.

## Dependencies

1. Fabric: [Fabric Loader](https://fabricmc.net/use/) + [Fabric API](https://modrinth.com/mod/fabric-api)
2. Forge / NeoForge: matching loader for your Minecraft version
3. (optional, very recommended) [Mod Menu](https://modrinth.com/mod/modmenu) and [Cloth Config](https://modrinth.com/mod/cloth-config)


Use NeoForge 26.4.0.6-beta or later on Minecraft 26.4. On Minecraft 1.20.5 and 1.21 the minimum NeoForge builds are 20.5.14-beta and 21.0.110-beta respectively. The 1.16.5 Fabric jar requires Fabric API 0.30.0 or later and Minecraft 1.16.2 or later in the 1.16 series.

## Adding your music

On first launch the mod makes a `battlemusic` folder inside your Minecraft instance directory with two subfolders:

```
Regular Battle/
Heavy Battle/
```

Open **Songs** and click **Open music folder**. Drop tracks into either subfolder, then reopen settings. Expand a song to set its volume, frequency and start time. Enter minutes and seconds such as `3:12` or `3:12.5`. **Start at** applies to full tracks, including PvP.

**Use mono or stereo Ogg Vorbis files up to 128 MiB each.** This limit also applies to the warning sound.

### Seek Mode

In **Songs**, enable **Seek Mode** and set **[Seek Mode] Heavy starts at (m:ss)** on each song you want to use, for example `0:42.5`. The mod picks one configured song from either folder. Regular combat loops from the beginning to the timestamp. Heavy combat jumps to that timestamp in the same song and loops through the end. Heavy stays active until combat ends. PvP uses full tracks from the chosen pool and ignores this timestamp.

The JSON equivalents are `"seekMode": true` and a numeric `"seekSeconds"` in the track's `songSettings` entry. Remove the timestamp to exclude that song from Seek Mode. Separate playlists are the default. The JSON file still stores both timestamps in seconds.

## Chat warnings

**General → Setup and error warnings in chat** is on by default. Battle Music shows setup tips and playback errors in your own chat. These messages stay on your client. Turning them off leaves combat warnings and the game log alone.

- When both playlists are empty, **Open Folder** takes you to `battlemusic/`. Put music in its `Regular Battle/` or `Heavy Battle/` subfolder. A single populated folder works.
- In **Songs**, **Frequency** controls a track’s relative chance of being picked. Zero excludes it. Seek Mode also needs a **Heavy starts at** timestamp inside the track.
- **Open settings** opens the mod’s screen with Cloth Config installed. Without Cloth Config, use **Open config folder** to find `battlemusic.json`.
- A failed track links to your music folder and `latest.log`. Audio device errors link to the issue tracker and your log folder. Review logs for personal information before attaching them to a public issue.

The same warning is shown once per game session, with file errors tracked separately for each file. Empty cue placeholders are intentional and stay quiet.

## Warning cues

1. Choose **Warning cues** in the settings and click **Open battlemusic folder**.
2. Replace any of the three empty files directly in that folder. Keep the filenames below, including their extensions. Leave a file empty to skip that part of the warning.
3. Turn on **Enable warning cues**, select the triggers you want and save. You can replace files while playing.

| File in `battlemusic/` | When it plays or appears |
| --- | --- |
| `low_hp.png` | Low health causes a battle to start in Heavy mode or switch to Heavy. **Heavy Battle & PvP → Heavy HP threshold** controls the health level. |
| `one_totem.png` | Using a totem leaves you with one spare. Moving a totem stays quiet even if you just took damage. |
| `warning_cue.ogg` | Either selected trigger plays this sound once. Use a mono or stereo Ogg Vorbis file. |

If both warnings fire together, the totem image takes priority. If it is empty or invalid, the low HP image can still appear. The shared sound plays once.

Both images use the same controls. **Image size** fits the image inside a percentage of the screen and keeps its proportions. The default is 40%. The flash changes from 80% to 30% transparency over 3 seconds, holds for 0 seconds, then fades completely over 1 second. At 0% transparency the image is opaque. At 100% it is invisible.

Set **Cue volume** to 0% for images only or **Image size** to 0% for sound only. Cue volume follows Minecraft's master volume independently of music volume. The mod creates missing placeholders at startup and leaves existing files untouched. No warning media is included.

Use PNGs up to 64 MiB, 8,192 pixels per side and 16,777,216 pixels total. If a file cannot be decoded, check the game log for its filename. The other parts of the warning still work.

Warning cues start disabled on new installs. Upgrading preserves previously enabled triggers. If you use `config/battlemusic.json`, set `warningCuesEnabled` to `true` and choose `lowHpWarning` and `oneTotemWarning` individually.

## Music play conditions

- **Regular battle** starts at five detected attackers within 25 blocks by default. Slimes and magma cubes can stay engaged by hopping within contact range. Aim and line-of-sight settings still apply.
- **Heavy battle** starts for a nearby boss or swarm. Low health can also start a qualifying mob fight in Heavy or escalate a Regular fight. A totem warning can play outside combat without starting music.
- **PvP** starts combat music after you take enough damage from another player (default 6 HP within 5 seconds). Further player hits refresh the PvP timeout (default 15 seconds). Choose Regular, Heavy or both under **Heavy Battle & PvP**. Bosses and swarms take priority.
- Set fades and resume options under **Playback Behaviour**. By default a mob or boss fight starts fading after seven quiet seconds. For 30 seconds from the start of that fade, three attackers can restart the music. If the last song finished, the playlist picks a new track. PvP-only fights fade when their timeout expires and leave the normal mob threshold in place.

If the mod cannot read your settings, it uses defaults for that session. Before saving replacements it backs up the original as `config/battlemusic.json.<id>.bak`. If that backup fails, the original stays in place. Check the game log for the filename.

## License

MIT
