package me.lemon553311.battlemusic.detection;

import me.lemon553311.battlemusic.config.BattleMusicConfig;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PvP damage attribution against a fake world. Ticks are driven manually
 * (1, 2, ...) like the state machine's clientTick.
 */
class PlayerDamageTrackerTest {

	private BattleMusicConfig config;
	private PlayerDamageTracker tracker;
	private ClientLevel world;
	private LocalPlayer self;
	private Player foe;

	@BeforeEach
	void setUp() {
		config = new BattleMusicConfig();
		tracker = new PlayerDamageTracker(config);
		world = new ClientLevel();
		self = TestMobs.playerAt(0.0D, 0.0D, 0.0D);
		self.setHealth(20.0F);
		world.addEntity(self);
		foe = new Player();
		foe.setPos(3.0D, 0.0D, 0.0D);
		TestMobs.facePlayer(foe, self);
		world.addEntity(foe);
	}

	/** Arm a melee threat on the given tick (foe mid-swing, facing us). */
	private void swingAt(int tick) {
		foe.swinging = true;
		tracker.update(self, world, tick);
		foe.swinging = false;
	}

	@Test
	void meleeHitAttributedAndTriggers() {
		tracker.update(self, world, 1); // baselines only
		foe.swinging = true;
		self.setHealth(14.0F);
		self.hurtTime = 10;
		tracker.update(self, world, 2);
		assertTrue(tracker.receivedThisTick());
		assertTrue(tracker.isTriggered());
		assertEquals(6.0D, tracker.getRecentDamageHp());
	}

	@Test
	void absorbedPlayerDamageCountsTowardTheThreshold() {
		self.setAbsorptionAmount(8f);
		tracker.update(self, world, 1);
		self.setLastDamageSource(new DamageSource(foe));
		self.setAbsorptionAmount(2f);
		foe.swinging = !Boolean.getBoolean("battleMusic.syncedDamage");
		self.hurtTime = 10;
		tracker.update(self, world, 2);
		assertEquals(6.0, tracker.getRecentDamageHp());
		assertTrue(tracker.isTriggered());
	}

	@Test
	void mixedAbsorptionAndHealthCountOnceAndExpiringHeartsDoNotCount() {
		self.setAbsorptionAmount(8f);
		tracker.update(self, world, 1);
		self.setAbsorptionAmount(4f);
		swingAt(2); // absorption changed without a hit
		assertEquals(0.0, tracker.getRecentDamageHp());
		self.setAbsorptionAmount(0f);
		self.setHealth(18f);
		self.hurtTime = 10;
		tracker.update(self, world, 3);
		assertEquals(6.0, tracker.getRecentDamageHp());
		assertTrue(tracker.isTriggered());
	}

	@Test
	void maskedHitCountsNominalOneHp() {
		tracker.update(self, world, 1);
		foe.swinging = true;
		self.hurtTime = 10; // edge, but absorption hid the health change
		tracker.update(self, world, 2);
		assertTrue(tracker.receivedThisTick());
		assertEquals(1.0D, tracker.getRecentDamageHp());
		assertFalse(tracker.isTriggered());
	}

	// Older clients need a melee signal. On clients with a synchronized
	// attacker, keep the attacker outside the heuristic's reach.
	private void playerHit(int tick) {
		foe.setPos(Boolean.getBoolean("battleMusic.syncedDamage") ? 15.0 : 3.0, 0.0, 0.0);
		self.setLastDamageSource(new DamageSource(foe));
		self.hurtTime = 9;
		swingAt(tick);
	}

	@Test
	void delayedHealthReplacesEstimateAndTriggersAtOriginalHitTime() {
		tracker.update(self, world, 1);
		playerHit(2);
		assertEquals(1.0, tracker.getRecentDamageHp());
		self.setHealth(12f);
		tracker.update(self, world, 3); // same hurtTime
		assertEquals(8.0, tracker.getRecentDamageHp());
		assertTrue(tracker.isTriggered());
		assertTrue(tracker.receivedThisTick(), "the combat timer must see the threshold crossing");
		tracker.update(self, world, 4);
		assertFalse(tracker.receivedThisTick());
		tracker.update(self, world, 103);
		assertEquals(0.0, tracker.getRecentDamageHp(), "the correction must not extend the damage window");
	}

	@Test
	void secondHurtAnimationAndLateAbsorptionDoNotDuplicateTheHit() {
		self.setAbsorptionAmount(4f);
		tracker.update(self, world, 1);
		playerHit(2);
		self.hurtTime = 10;
		self.setHealth(18f);
		tracker.update(self, world, 3);
		assertEquals(2.0, tracker.getRecentDamageHp());
		assertFalse(tracker.receivedThisTick(), "a repeated animation must not re-arm combat");
		self.setAbsorptionAmount(0f);
		self.hurtTime = 9;
		tracker.update(self, world, 4);
		assertEquals(6.0, tracker.getRecentDamageHp());
		assertTrue(tracker.receivedThisTick());
		assertTrue(tracker.isTriggered());
	}

	@Test
	void healthBeforeSourceIsCreditedOnce() {
		tracker.update(self, world, 1);
		self.setHealth(12f);
		self.hurtTime = 9;
		if (Boolean.getBoolean("battleMusic.syncedDamage")) {
			tracker.update(self, world, 2);
			assertEquals(0.0, tracker.getRecentDamageHp());
		} else {
			swingAt(2);
			assertEquals(8.0, tracker.getRecentDamageHp());
		}
		self.setLastDamageSource(new DamageSource(foe));
		tracker.update(self, world, 3);
		assertEquals(8.0, tracker.getRecentDamageHp());
		assertTrue(tracker.isTriggered());
		assertEquals(Boolean.getBoolean("battleMusic.syncedDamage"), tracker.receivedThisTick());
	}

	@Test
	void earlyAbsorptionLossAwaitsTheAnimation() {
		self.setAbsorptionAmount(8f);
		tracker.update(self, world, 1);
		self.setAbsorptionAmount(2f);
		tracker.update(self, world, 2);
		assertFalse(tracker.receivedThisTick());
		playerHit(3);
		assertEquals(6.0, tracker.getRecentDamageHp());
		assertTrue(tracker.isTriggered());
	}

	@Test
	void lateHealthSyncDuringOneContinuousAnimationReplacesTheEstimateOnce() {
		tracker.update(self, world, 1);
		playerHit(2);
		for (int tick = 3; tick <= 9; tick++) {
			self.hurtTime--;
			if (tick == 9) self.setHealth(13f);
			tracker.update(self, world, tick);
		}
		assertEquals(7, tracker.getRecentDamageHp());
		assertTrue(tracker.receivedThisTick());
		assertTrue(tracker.isTriggered());
		self.hurtTime--;
		self.setHealth(10f);
		tracker.update(self, world, 10);
		assertEquals(7, tracker.getRecentDamageHp());
		assertFalse(tracker.receivedThisTick());
	}

	@Test
	void lateLossCannotInflateAnOldMaskedHit() {
		tracker.update(self, world, 1);
		playerHit(2);
		self.setHealth(12f);
		self.hurtTime = 4;
		tracker.update(self, world, 7);
		assertEquals(1.0, tracker.getRecentDamageHp());
		assertFalse(tracker.receivedThisTick());
		assertFalse(tracker.isTriggered());
	}

	@Test
	void environmentalHitCannotCompleteAPlayerHit() {
		tracker.update(self, world, 1);
		playerHit(2);
		self.setLastDamageSource(new DamageSource(null));
		self.setHealth(12f);
		self.hurtTime = 10;
		if (!Boolean.getBoolean("battleMusic.syncedDamage")) self.fallDistance = 4f;
		tracker.update(self, world, 3);
		assertEquals(1.0, tracker.getRecentDamageHp());
		assertFalse(tracker.receivedThisTick());
		assertFalse(tracker.isTriggered());
	}

	@Test
	void knownEnvironmentalSourceSurvivesDelayedHealthAndBystanderSwing() {
		tracker.update(self, world, 1);
		self.setLastDamageSource(new DamageSource(null));
		self.hurtTime = 9;
		tracker.update(self, world, 2);
		self.hurtTime = 10;
		self.setHealth(12f);
		self.fallDistance = 3f;
		// Only the synced-source API can rule out a simultaneous nearby swing.
		foe.swinging = Boolean.getBoolean("battleMusic.syncedDamage");
		tracker.update(self, world, 3);
		assertFalse(tracker.receivedThisTick());
		assertEquals(0.0, tracker.getRecentDamageHp());
	}

	@Test
	void newHitDoesNotReopenACompletedAnimation() {
		tracker.update(self, world, 1);
		playerHit(2);
		self.hurtTime = 0;
		tracker.update(self, world, 3);
		self.setHealth(14f);
		playerHit(4);
		assertEquals(7.0, tracker.getRecentDamageHp());
	}

	@Test
	void delayedAbsorptionReplacesEstimateUsingNearbyAttackAlone() {
		self.setAbsorptionAmount(8f);
		tracker.update(self, world, 1);
		self.hurtTime = 10;
		swingAt(2);
		self.hurtTime = 9;
		self.setAbsorptionAmount(2f);
		tracker.update(self, world, 3);
		assertTrue(tracker.receivedThisTick());
		assertEquals(6.0, tracker.getRecentDamageHp());
		assertTrue(tracker.isTriggered());
	}

	@Test
	void swingAfterDamageCreditsTheOriginalHitOnce() {
		tracker.update(self, world, 1);
		self.setHealth(13f);
		self.hurtTime = 10;
		tracker.update(self, world, 2);
		assertFalse(tracker.isTriggered());
		self.hurtTime = 9;
		swingAt(3);
		assertEquals(7.0, tracker.getRecentDamageHp());
		assertTrue(tracker.receivedThisTick());
		assertTrue(tracker.isTriggered());
		swingAt(4);
		assertEquals(7.0, tracker.getRecentDamageHp());
		assertFalse(tracker.receivedThisTick());
	}

	@Test
	void swingCanTrailDamageThroughTheLastContinuousHurtTick() {
		for (int delay : new int[] {4, 8, 9}) {
			tracker.clear();
			self.setHealth(20f);
			self.hurtTime = 0;
			tracker.update(self, world, 1);
			self.setHealth(19f);
			self.hurtTime = 10;
			tracker.update(self, world, 2);
			for (int offset = 1; offset < delay; offset++) {
				self.hurtTime--;
				tracker.update(self, world, 2 + offset);
			}
			self.hurtTime--;
			swingAt(2 + delay);
			assertEquals(delay <= 8 ? 1.0 : 0.0, tracker.getRecentDamageHp());
		}
	}

	@Test
	void lateSwingCannotClaimAnInterruptedAnimation() {
		tracker.update(self, world, 1);
		self.setHealth(14f);
		self.hurtTime = 10;
		tracker.update(self, world, 2);
		self.hurtTime = 6;
		swingAt(6);
		assertEquals(0.0, tracker.getRecentDamageHp());
	}

	@Test
	void burningDoesNotHideDelayedHealthFromAKnownAttacker() {
		self.setOnFire(true);
		tracker.update(self, world, 1);
		playerHit(2);
		self.hurtTime--;
		self.setHealth(14f);
		tracker.update(self, world, 3);
		assertEquals(Boolean.getBoolean("battleMusic.syncedDamage") ? 6.0 : 1.0, tracker.getRecentDamageHp());
	}

	@Test
	void splitHealthAndAbsorptionCanArriveInEitherOrderAcrossFourTicks() {
		for (boolean healthFirst : new boolean[] {true, false}) {
			tracker.clear();
			self.setHealth(20f);
			self.setAbsorptionAmount(4f);
			self.hurtTime = 0;
			tracker.update(self, world, 1);
			playerHit(2);
			for (int offset = 1; offset <= 4; offset++) {
				self.hurtTime--;
				if (offset == (healthFirst ? 1 : 4)) self.setHealth(18f);
				if (offset == (healthFirst ? 4 : 1)) self.setAbsorptionAmount(0f);
				tracker.update(self, world, offset + 2);
			}
			assertEquals(6.0, tracker.getRecentDamageHp());
			assertTrue(tracker.isTriggered());
			assertTrue(tracker.receivedThisTick());
		}
	}

	@Test
	void lateSwingCannotReclassifyKnownOrEnvironmentalDamage() {
		tracker.update(self, world, 1);
		if (Boolean.getBoolean("battleMusic.syncedDamage")) self.setLastDamageSource(new DamageSource(null));
		else self.fallDistance = 4;
		self.setHealth(12f);
		self.hurtTime = 10;
		tracker.update(self, world, 2);
		self.fallDistance = 0;
		swingAt(3);
		assertEquals(0, tracker.getRecentDamageHp());
		assertFalse(tracker.receivedThisTick());
	}

	@Test
	void absorptionSyncCanArriveLateDuringTheSameMaskedHit() {
		self.setAbsorptionAmount(8f);
		tracker.update(self, world, 1);
		playerHit(2);
		assertEquals(1, tracker.getRecentDamageHp());
		for (int tick = 3; tick <= 7; tick++) {
			self.hurtTime--;
			tracker.update(self, world, tick);
		}
		self.setAbsorptionAmount(1f);
		tracker.update(self, world, 8);
		assertEquals(7, tracker.getRecentDamageHp());
		assertTrue(tracker.receivedThisTick());
		assertTrue(tracker.isTriggered());
		self.setAbsorptionAmount(0f);
		tracker.update(self, world, 9);
		assertEquals(7, tracker.getRecentDamageHp());
		assertFalse(tracker.receivedThisTick());
	}

	@Test
	void adjacentPlayerHitsRemainDistinct() {
		tracker.update(self, world, 1);
		self.setHealth(17f);
		playerHit(2);
		if (!Boolean.getBoolean("battleMusic.syncedDamage")) {
			self.hurtTime = 8;
			tracker.update(self, world, 3);
		}
		self.setHealth(14f);
		playerHit(4); // synchronized sources can distinguish hits without a timer increase
		assertEquals(6.0, tracker.getRecentDamageHp());
		assertTrue(tracker.receivedThisTick());
		assertTrue(tracker.isTriggered());
	}

	@Test
	void singleHitCappedAtTwentyHp() {
		self.setHealth(40.0F);
		tracker.update(self, world, 1);
		foe.swinging = true;
		self.setHealth(10.0F);
		self.hurtTime = 10;
		tracker.update(self, world, 2);
		assertEquals(20.0D, tracker.getRecentDamageHp());
	}

	@Test
	void windowExpiryUntriggers() {
		tracker.update(self, world, 1);
		foe.swinging = true;
		self.setHealth(14.0F);
		self.hurtTime = 10;
		tracker.update(self, world, 2);
		assertTrue(tracker.isTriggered());
		tracker.update(self, world, 103); // past the 5s (100-tick) window
		assertFalse(tracker.isTriggered());
		assertEquals(0.0D, tracker.getRecentDamageHp());
	}

	@Test
	void fallingWithStaleThreatNotAttributed() {
		tracker.update(self, world, 1); // baselines only
		swingAt(2); // threat, but no damage lands
		foe.swinging = false;
		self.fallDistance = 3.0F;
		self.setHealth(15.0F);
		self.hurtTime = 10;
		tracker.update(self, world, 3);
		assertFalse(tracker.receivedThisTick());
		assertEquals(0.0D, tracker.getRecentDamageHp());
	}

	@Test
	void knockbackOverridesEnvironmentalVeto() {
		tracker.update(self, world, 1); // baselines only
		swingAt(2);
		foe.swinging = false;
		self.fallDistance = 3.0F;
		self.deltaMovement = new Vec3(0.5D, 0.0D, 0.0D);
		self.setHealth(15.0F);
		self.hurtTime = 10;
		tracker.update(self, world, 3);
		assertTrue(tracker.receivedThisTick());
		assertEquals(5.0D, tracker.getRecentDamageHp());
	}

	@Test
	void sameTickSwingOverridesEnvironmentalVeto() {
		tracker.update(self, world, 1);
		self.fallDistance = 3.0F;
		foe.swinging = true; // swinging exactly as the hit lands
		self.setHealth(15.0F);
		self.hurtTime = 10;
		tracker.update(self, world, 2);
		assertTrue(tracker.receivedThisTick());
	}

	@Test
	void nearbyPlayerProjectileAttributed() {
		tracker.update(self, world, 1);
		world.removeEntity(foe);
		Player archer = new Player();
		archer.setPos(30.0D, 0.0D, 0.0D);
		world.addEntity(archer);
		Projectile arrow = new Projectile();
		arrow.setPos(1.0D, 0.0D, 0.0D);
		arrow.deltaMovement = new Vec3(-1.0D, 0.0D, 0.0D);
		arrow.setOwner(archer);
		world.addEntity(arrow);
		self.setHealth(17.0F);
		self.hurtTime = 10;
		tracker.update(self, world, 2);
		assertTrue(tracker.receivedThisTick());
		assertEquals(3.0D, tracker.getRecentDamageHp());
	}

	@Test
	void stationaryPlayerProjectileDoesNotAttributeUnrelatedDamage() {
		tracker.update(self, world, 1);
		Projectile arrow = new Projectile();
		arrow.setPos(1.0D, 0.0D, 0.0D);
		arrow.setOwner(foe);
		world.addEntity(arrow);
		self.setHealth(14.0F);
		self.hurtTime = 10;
		tracker.update(self, world, 2);
		assertFalse(tracker.receivedThisTick());
	}

	@Test
	void nonPlayerSourceOverridesSwingOnlyWithSyncedSources() {
		tracker.update(self, world, 1);
		foe.swinging = true;
		self.setLastDamageSource(new DamageSource(null));
		self.setHealth(14.0F);
		self.hurtTime = 10;
		tracker.update(self, world, 2);
		assertEquals(!Boolean.getBoolean("battleMusic.syncedDamage"), tracker.receivedThisTick());
	}

	@Test
	void distantAttackerNeedsSyncedPlayerSource() {
		tracker.update(self, world, 1);
		foe.setPos(30.0D, 0.0D, 0.0D);
		self.setLastDamageSource(new DamageSource(foe));
		self.setHealth(14.0F);
		self.hurtTime = 10;
		tracker.update(self, world, 2);
		assertEquals(Boolean.getBoolean("battleMusic.syncedDamage"), tracker.isTriggered());
	}

	@Test
	void disabledTriggerClearsState() {
		tracker.update(self, world, 1);
		foe.swinging = true;
		self.setHealth(14.0F);
		self.hurtTime = 10;
		tracker.update(self, world, 2);
		assertTrue(tracker.isTriggered());
		config.playerDamageTriggerEnabled = false;
		tracker.update(self, world, 3);
		assertFalse(tracker.isTriggered());
		assertEquals(0.0D, tracker.getRecentDamageHp());
		config.playerDamageTriggerEnabled = true;
		tracker.update(self, world, 4); // re-baselines, no spurious hit
		assertFalse(tracker.receivedThisTick());
		assertEquals(0.0D, tracker.getRecentDealtDamageHp());
	}

	@Test
	void outgoingDamageAloneTriggersWithoutTakingDamage() {
		tracker.update(self, world, 1);
		self.attackDamage = 7.0D;
		self.attackStrengthScale = 1.0F;
		tracker.onLocalAttack(self, foe, 2);
		tracker.onConfirmedDamageEvent(self, foe, self, 2);
		tracker.update(self, world, 2);
		assertEquals(0.0D, tracker.getRecentDamageHp());
		assertEquals(7.0D, tracker.getRecentDealtDamageHp());
		assertTrue(tracker.dealtThisTick());
		assertTrue(tracker.isTriggered());
		assertTrue(tracker.consumeCombatRefresh(2, false));
	}

	@Test
	void takenAndDealtDamageDoNotSumToTrigger() {
		tracker.update(self, world, 1);
		// Take 4 HP (below 6 HP threshold)
		foe.swinging = true;
		self.setHealth(16.0F);
		self.hurtTime = 10;
		tracker.update(self, world, 2);
		foe.swinging = false;
		assertEquals(4.0D, tracker.getRecentDamageHp());
		assertFalse(tracker.isTriggered());

		// Deal 4 HP (also below 6 HP threshold)
		self.attackDamage = 4.0D;
		self.attackStrengthScale = 1.0F;
		tracker.onLocalAttack(self, foe, 3);
		tracker.onConfirmedDamageEvent(self, foe, self, 3);
		tracker.update(self, world, 3);
		assertEquals(4.0D, tracker.getRecentDamageHp());
		assertEquals(4.0D, tracker.getRecentDealtDamageHp());
		assertFalse(tracker.isTriggered(), "Taken and dealt totals must never be summed");

		// Deal 2 more HP -> dealt hits 6.0 -> triggers!
		self.attackDamage = 2.0D;
		tracker.onLocalAttack(self, foe, 4);
		tracker.onConfirmedDamageEvent(self, foe, self, 4);
		tracker.update(self, world, 4);
		assertEquals(6.0D, tracker.getRecentDealtDamageHp());
		assertTrue(tracker.isTriggered());
	}

	@Test
	void unconfirmedLocalSwingDoesNotCreditDamage() {
		tracker.update(self, world, 1);
		self.attackDamage = 8.0D;
		tracker.onLocalAttack(self, foe, 2);
		tracker.update(self, world, 2);
		tracker.update(self, world, 12);
		assertEquals(0.0D, tracker.getRecentDealtDamageHp());
		assertFalse(tracker.isTriggered());
	}

	@Test
	void outgoingEstimateAccountsForArmorAndExpires() {
		foe.armorValue = 15; // full iron
		foe.armorToughness = 0.0D;
		tracker.update(self, world, 1);
		self.attackDamage = 7.0D; // diamond sword
		self.attackStrengthScale = 1.0F;
		tracker.onLocalAttack(self, foe, 2);
		tracker.onConfirmedDamageEvent(self, foe, self, 2);
		tracker.update(self, world, 2);
		assertEquals(3.78D, tracker.getRecentDealtDamageHp(), 0.01D);
		assertFalse(tracker.isTriggered());
		// Expires after playerDamageWindowSeconds (default 5s = 100 ticks)
		tracker.update(self, world, 103);
		assertEquals(0.0D, tracker.getRecentDealtDamageHp());
	}

	@Test
	void strengthAndWeaknessAdjustOutgoingMeleeEstimate() {
		tracker.update(self, world, 1);
		self.attackDamage = 1.0D; // bare hand base (ATTACK_DAMAGE is not synced for potions)
		self.attackStrengthScale = 1.0F;
		self.activeEffects.add(new net.minecraft.world.effect.MobEffectInstance("effect.minecraft.strength", 1));
		tracker.onLocalAttack(self, foe, 2);
		tracker.onConfirmedDamageEvent(self, foe, self, 2);
		tracker.update(self, world, 2);
		assertEquals(7.0D, tracker.getRecentDealtDamageHp(), 0.01D);
		assertTrue(tracker.isTriggered());

		self.activeEffects.add(new net.minecraft.world.effect.MobEffectInstance("effect.minecraft.weakness", 0));
		tracker.onLocalAttack(self, foe, 3);
		tracker.onConfirmedDamageEvent(self, foe, self, 3);
		tracker.update(self, world, 3);
		assertEquals(10.0D, tracker.getRecentDealtDamageHp(), 0.01D); // +3.0 (1 + 6 - 4)
	}
}
