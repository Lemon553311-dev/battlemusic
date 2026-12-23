package me.lemon553311.battlemusic.audio;

/** Internal bridge implemented by SoundManager/SoundEngine mixins to push live music gain updates. */
public interface VanillaMusicRefresh {
	void battlemusic$refreshVanillaMusicVolume();
}
