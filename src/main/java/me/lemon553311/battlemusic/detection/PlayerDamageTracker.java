package me.lemon553311.battlemusic.detection;

import me.lemon553311.battlemusic.BattleMusicClient;
import me.lemon553311.battlemusic.config.BattleMusicConfig;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
//? if >=1.19.4 {
import net.minecraft.world.damagesource.DamageSource;
//?}
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * Estimates how much PvP damage the local player recently received FROM or
 * DEALT TO another player. Taken and dealt totals live in separate rolling
 * windows and are never summed together: either one reaching the threshold
 * triggers PvP music on its own.
 */

public class PlayerDamageTracker {
	// padded over vanilla (~3) for latency/hitbox slop, tight enough to reject bystanders
	private static final double MELEE_REACH = 4.5;
	// generous: an attacker strafes mid-swing
	private static final double AIM_TOLERANCE_DEG = 50.0;
	// player-owned projectile this close counts as an impact
	private static final double PROJECTILE_NEAR = 2.5;
	// threat sweep box; big enough to catch a fast arrow on its impact tick
	private static final double SCAN_INFLATE = 6.0;
	// how long a melee/projectile threat stays fresh for attribution (~0.4s of lag)
	private static final long LATENCY_TICKS = 8L;
	// The damage event, health and absorption can arrive in separate client ticks.
	// Keep the matching interval shorter than vanilla's normal damage cooldown.
	private static final long SYNC_TICKS = 3L;
	// HP used when a hit landed (hurtTime edge) but no loss of health or absorption was visible
	private static final double NOMINAL_MASKED_HP = 1.0;
	private static final double PROJECTILE_ESTIMATE_HP = 4.0;
	private static final double MAX_SINGLE_HIT_HP = 20.0;
	// min horizontal speed^2 treated as real knockback, well above sprinting (~0.017)
	// so running past a swinging bystander doesn't corroborate a hit
	private static final double KNOCKBACK_MIN_SPEED_SQ = 0.09;
	// fall distance above which a hit is plausibly environmental
	private static final double FALL_ENV_BLOCKS = 2.0;

	private final BattleMusicConfig config;

	// separate rolling windows for incoming (taken) and outgoing (dealt) pvp damage
	private final Deque<DmgEvent> window = new ArrayDeque<>();
	private final Deque<DmgEvent> dealtWindow = new ArrayDeque<>();
	private DmgEvent pendingHit;

	private float lastSelfHealth = Float.NaN;
	private float lastAbsorption;
	private int lastHurtTime = 0;
	private long lastMeleeThreatTick = Long.MIN_VALUE / 2;
	private long lastProjectileThreatTick = Long.MIN_VALUE / 2;
	private int lastMeleeAttackerId = -1;
	private int lastProjectileAttackerId = -1;
	private int lastAttackTargetId = -1;
	private long lastAttackTick = Long.MIN_VALUE / 2;
	private double lastAttackEstimateHp = 0.0;
	private final Map<Integer, Integer> lastRemoteHurtTime = new HashMap<>();
	//? if >=1.19.4 {
	private DamageSource lastDamageSource;
	private DamageSource pendingDamageSource;
	private long pendingDamageTick;
	//?}

	private double recentDamage = 0.0; // sum of taken window amounts, in HP
	private double recentDealtDamage = 0.0; // sum of dealt window amounts, in HP
	private boolean triggered = false; // recentDamage >= threshold || recentDealtDamage >= threshold
	private boolean receivedThisTick = false; // incoming PvP damage attributed this tick
	private boolean dealtThisTick = false; // outgoing PvP damage confirmed this tick
	private boolean dealtPendingRefresh = false;

	public PlayerDamageTracker(BattleMusicConfig config) {
		this.config = config;
	}

	public boolean isTriggered() {
		return triggered;
	}

	// true if incoming pvp damage was attributed this tick
	public boolean receivedThisTick() {
		return receivedThisTick;
	}

	// true if outgoing pvp damage was confirmed this tick
	public boolean dealtThisTick() {
		return dealtThisTick;
	}

	// Only the pending incoming hit can still be corrected. On clients with damage
	// sources, give a provisional swing a chance to be confirmed or vetoed
	// before changing playback or extending an existing duel. Outgoing hits are
	// already confirmed, so they refresh immediately.
	public boolean consumeCombatRefresh(long now, boolean inCombat) {
		boolean dealtRefresh = false;
		if (dealtPendingRefresh) {
			dealtPendingRefresh = false;
			dealtRefresh = triggered || inCombat;
		}
		boolean takenRefresh = false;
		if (pendingHit != null && pendingHit.attributed) {
			if (receivedThisTick && (triggered || inCombat)) pendingHit.refresh = true;
			if (pendingHit.refresh) {
				//? if >=1.19.4 {
				if (pendingHit.source != Source.UNKNOWN || now - pendingHit.tick > SYNC_TICKS) {
					pendingHit.refresh = false;
					takenRefresh = true;
				}
				//?} else {
				/*pendingHit.refresh = false;
				takenRefresh = true;
				*///?}
			}
		}
		return dealtRefresh || takenRefresh;
	}

	// pvp damage received within the rolling window, in HP
	public double getRecentDamageHp() {
		return recentDamage;
	}

	// pvp damage dealt within the rolling window, in HP
	public double getRecentDealtDamageHp() {
		return recentDealtDamage;
	}

	/**
	 * Record an outgoing melee attack initiated by the local player BEFORE vanilla
	 * resets the attack strength cooldown. Only credited once the server confirms
	 * the hit landed.
	 */
	public void onLocalAttack(LocalPlayer attacker, Entity target, long now) {
		if (!config.playerDamageTriggerEnabled || attacker == null || !(target instanceof Player)) return;
		if (target.getId() == attacker.getId()) return;
		Player victim = (Player) target;
		lastAttackTargetId = victim.getId();
		lastAttackTick = now;
		lastAttackEstimateHp = estimateMeleeDamage(attacker, victim);
		//? if <1.20 {
		/*lastRemoteHurtTime.put(victim.getId(), victim.hurtTime);
		*///?}
	}

	/**
	 * Record a server-confirmed damage event (1.20+). Only credits outgoing PvP
	 * when the local player is the cause and the victim is another player.
	 */
	public void onConfirmedDamageEvent(LocalPlayer self, Entity victim, Entity sourceCause, long now) {
		if (!config.playerDamageTriggerEnabled || self == null || !(victim instanceof Player)) return;
		if (victim.getId() == self.getId() || sourceCause == null || sourceCause.getId() != self.getId()) return;
		Player target = (Player) victim;
		double amount;
		if (lastAttackTargetId == target.getId() && now - lastAttackTick <= LATENCY_TICKS) {
			amount = lastAttackEstimateHp;
			lastAttackTargetId = -1;
		} else {
			amount = estimateArmorReduced(PROJECTILE_ESTIMATE_HP, target);
		}
		recordDealtHit(now, amount, target.getId());
	}

	private void recordDealtHit(long now, double amount, int targetId) {
		double clamped = Math.min(MAX_SINGLE_HIT_HP, Math.max(0.1, amount));
		DmgEvent ev = new DmgEvent(now);
		ev.amount = clamped;
		dealtWindow.addLast(ev);
		recentDealtDamage += clamped;
		dealtThisTick = true;
		dealtPendingRefresh = true;
		triggered = recentDamage >= config.playerDamageThresholdHp
				|| recentDealtDamage >= config.playerDamageThresholdHp;
		BattleMusicClient.debug("PvP hit DEALT at tick {}: {} HP (target#{}) -> dealtWindow {} HP",
				now, clamped, targetId, recentDealtDamage);
	}

	private static double estimateMeleeDamage(LocalPlayer attacker, Player victim) {
		double base = attacker.getAttributeValue(Attributes.ATTACK_DAMAGE);
		// Attributes.ATTACK_DAMAGE is not synced for potion effects on vanilla clients,
		// so read Strength/Weakness directly via description ID (stable across versions).
		double effectBonus = 0.0;
		for (MobEffectInstance effect : attacker.getActiveEffects()) {
			String id = effect.getDescriptionId();
			if ("effect.minecraft.strength".equals(id)) {
				effectBonus += 3.0 * (effect.getAmplifier() + 1);
			} else if ("effect.minecraft.weakness".equals(id)) {
				effectBonus -= 4.0 * (effect.getAmplifier() + 1);
			}
		}
		float charge = attacker.getAttackStrengthScale(0.5F);
		double raw = Math.max(0.0, base + effectBonus) * (0.2 + charge * charge * 0.8);
		//? if >=1.20 {
		boolean onGround = attacker.onGround();
		//?} else {
		/*boolean onGround = attacker.isOnGround();
		*///?}
		boolean crit = charge > 0.9F && attacker.fallDistance > 0.0F && !onGround
				&& !attacker.onClimbable() && !attacker.isInWater()
				&& !attacker.isPassenger() && !attacker.isSprinting();
		if (crit) raw *= 1.5;
		return estimateArmorReduced(raw, victim);
	}

	private static double estimateArmorReduced(double rawDamage, Player victim) {
		return estimateDamageAfterArmor(rawDamage,
				victim.getArmorValue(),
				victim.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
	}

	static double estimateDamageAfterArmor(double rawDamage, double armor, double toughness) {
		if (rawDamage <= 0.0) return 0.1;
		double clampedArmor = Math.max(0.0, Math.min(20.0, armor));
		double effective = Math.max(clampedArmor / 5.0,
				clampedArmor - rawDamage / (2.0 + Math.max(0.0, toughness) / 4.0));
		double reduction = Math.min(20.0, effective) / 25.0;
		return Math.min(MAX_SINGLE_HIT_HP, Math.max(0.1, rawDamage * (1.0 - reduction)));
	}

	// now is a monotonic client-tick counter, NOT world.getGameTime() - that is
	// frozen on time-locked servers (hypixel etc.), which latched the window on forever
	public void update(LocalPlayer player, ClientLevel world, long now) {
		receivedThisTick = false;
		dealtThisTick = dealtPendingRefresh;

		if (!config.playerDamageTriggerEnabled || player == null || world == null) {
			clear();
			return;
		}

		final float cur = player.getHealth();
		final float absorption = player.getAbsorptionAmount();
		final int hurt = player.hurtTime;

		// first sighting: baselines only, no detection
		if (Float.isNaN(lastSelfHealth)) {
			lastSelfHealth = cur;
			lastAbsorption = absorption;
			lastHurtTime = hurt;
			//? if >=1.19.4 {
			lastDamageSource = player.getLastDamageSource();
			//?}
			return;
		}

		// Expire both windows independently before checking thresholds.
		long windowTicks = Math.max(1L, Math.round(config.playerDamageWindowSeconds * 20.0));
		while (!window.isEmpty() && now - window.peekFirst().tick > windowTicks) {
			recentDamage -= window.pollFirst().amount;
		}
		if (recentDamage < 0.0) recentDamage = 0.0;
		while (!dealtWindow.isEmpty() && now - dealtWindow.peekFirst().tick > windowTicks) {
			recentDealtDamage -= dealtWindow.pollFirst().amount;
		}
		if (recentDealtDamage < 0.0) recentDealtDamage = 0.0;
		if (pendingHit != null && (now - pendingHit.tick > Math.min(LATENCY_TICKS, windowTicks)
				|| (pendingHit.hurt && hurt == 0))) {
			pendingHit = null;
		}
		//? if <1.20 {
		/*if (lastAttackTargetId != -1) {
			if (now - lastAttackTick > LATENCY_TICKS) {
				lastRemoteHurtTime.remove(lastAttackTargetId);
				lastAttackTargetId = -1;
			} else {
				Entity target = world.getEntity(lastAttackTargetId);
				if (target instanceof Player) {
					Player victim = (Player) target;
					Integer prev = lastRemoteHurtTime.put(lastAttackTargetId, victim.hurtTime);
					if (prev != null && victim.hurtTime > prev) {
						recordDealtHit(now, lastAttackEstimateHp, lastAttackTargetId);
						lastAttackTargetId = -1;
					}
				}
			}
		}
		*///?}
		observeThreats(player, world, now);

		// Both a damage event and a health update can reset hurtTime to 10.
		// A second packet can therefore leave it unchanged, or raise it again.
		Source source = takeSource(player, now);
		boolean hit = hurt > lastHurtTime || source != Source.UNKNOWN;
		float hpLoss = Math.max(0f, lastSelfHealth - cur);
		float absorptionLoss = Math.max(0f, lastAbsorption - absorption);
		if (pendingHit != null && pendingHit.hurt && hurt == lastHurtTime - 1) {
			pendingHit.countdownTicks++;
		}
		if (hit || hpLoss > 0 || absorptionLoss > 0) {
			// Health can trail a player hit by several ticks. Only replace a
			// provisional estimate while the same hurt animation has counted
			// down continuously. Absorption sync has its own mask as evidence.
			if (pendingHit != null && now - pendingHit.tick > SYNC_TICKS
					&& (hit || !pendingHit.matchesLateLoss(now, hpLoss, absorptionLoss))) {
				pendingHit = null;
			}
			BattleMusicClient.debug("Damage tick {}: source={} hurt={} HP={} (-{}) absorption={} (-{})",
					now, source, hurt, cur, hpLoss, absorption, absorptionLoss);
			reconcile(player, now, hit, source, hpLoss, absorptionLoss);
		}
		// Older servers can deliver the attack before the attacker's swing.
		// Never reverse a known non-player source or a fall/fire veto.
		if (pendingHit != null && pendingHit.allowLateSwing && !pendingHit.attributed
				&& pendingHit.source == Source.UNKNOWN
				// Beyond the usual packet skew, require an uninterrupted hurt
				// animation. The pending hit already expires at LATENCY_TICKS.
				&& (now - pendingHit.tick <= SYNC_TICKS || pendingHit.countdownTicks == now - pendingHit.tick)
				&& lastMeleeThreatTick == now && !environmentalCauseActive(player)) {
			pendingHit.attributed = true;
			creditPendingHit();
		}

		lastSelfHealth = cur;
		lastAbsorption = absorption;
		lastHurtTime = hurt;
		triggered = recentDamage >= config.playerDamageThresholdHp
				|| recentDealtDamage >= config.playerDamageThresholdHp;
	}

	// record the most recent tick a credible enemy melee or ranged threat was seen
	private void observeThreats(LocalPlayer self, ClientLevel world, long now) {
		final int selfId = self.getId();
		final double reachSq = MELEE_REACH * MELEE_REACH;
		final double projNearSq = PROJECTILE_NEAR * PROJECTILE_NEAR;
		final AABB area = self.getBoundingBox().inflate(SCAN_INFLATE);

		for (Entity e : world.getEntities(self, area)) {
			if (e.getId() == selfId) continue;

			if (e instanceof Player) {
				Player other = (Player) e;
				//? if >=26.3 {
				/*boolean swinging = other.isSwinging();
				*///?} else {
				boolean swinging = other.swinging;
				//?}
				if (!other.isAlive() || !swinging) continue;
				double distanceSq = other.distanceToSqr(self);
				boolean facing = facingToward(other, self);
				if (config.debug && self.hurtTime > 0) {
					BattleMusicClient.debug("Swing tick {}: player={} distanceSq={} facing={} hurt={} environmental={}",
							now, other.getId(), distanceSq, facing, self.hurtTime, environmentalCauseActive(self));
				}
				if (distanceSq <= reachSq && facing) {
					lastMeleeThreatTick = now;
					lastMeleeAttackerId = other.getId();
				}
				continue;
			}

			if (e instanceof Projectile) {
				Projectile proj = (Projectile) e;
				Entity owner = proj.getOwner();
				if (owner instanceof Player) {
					Player p = (Player) owner;
					if (p.getId() != selfId && proj.distanceToSqr(self) <= projNearSq
							&& ProjectileThreat.isApproaching(proj, self)) {
						lastProjectileThreatTick = now;
						lastProjectileAttackerId = p.getId();
					}
				}
			}
		}
	}

	private enum Source { UNKNOWN, PLAYER, OTHER }

	// A fresh server source wins over the nearby-attack heuristic, including
	// when the health update arrived before the server identified the attacker.
	private Source takeSource(LocalPlayer player, long now) {
		//? if >=1.19.4 {
		DamageSource source = player.getLastDamageSource();
		if (source != lastDamageSource) {
			lastDamageSource = source;
			pendingDamageSource = source;
			pendingDamageTick = now;
		}
		if (pendingDamageSource != null && player.hurtTime > 0) {
			Entity attacker = pendingDamageSource.getEntity();
			pendingDamageSource = null;
			if (now - pendingDamageTick <= LATENCY_TICKS) {
				return attacker instanceof Player && attacker.getId() != player.getId()
						? Source.PLAYER : Source.OTHER;
			}
		}
		//?}
		return Source.UNKNOWN;
	}

	private void reconcile(LocalPlayer player, long now, boolean hit, Source source,
			float hpLoss, float absorptionLoss) {
		boolean loss = hpLoss > 0 || absorptionLoss > 0;
		boolean environmental = source == Source.UNKNOWN && environmentalCauseActive(player);
		// Match each component of the damage once. A second source or another
		// loss from the same pool belongs to a different damage instance.
		boolean join = pendingHit != null
				&& (hpLoss == 0 || pendingHit.health == 0)
				&& (absorptionLoss == 0 || pendingHit.absorption == 0)
				&& (source == Source.UNKNOWN || pendingHit.source == Source.UNKNOWN)
				// Burning or falling cannot veto a known player hit when the
				// missing amount arrives during the same hurt animation.
				&& (!environmental || pendingHit.source == Source.OTHER
						|| (pendingHit.source == Source.PLAYER && !hit && pendingHit.countdownTicks == now - pendingHit.tick))
				// A health update may raise hurtTime again as part of the same hit.
				&& (!hit || !pendingHit.hurt || source != Source.UNKNOWN || loss);
		if (!join) pendingHit = new DmgEvent(now);
		pendingHit.health += hpLoss;
		pendingHit.absorption += absorptionLoss;
		if (hit && !pendingHit.hurt) {
			pendingHit.hurt = true;
			pendingHit.maskedByAbsorption = lastAbsorption > 0;
			pendingHit.allowLateSwing = !environmental;
			pendingHit.attributed = nearbyAttack(player, now);
		}
		if (source != Source.UNKNOWN) {
			pendingHit.source = source;
			pendingHit.attributed = source == Source.PLAYER;
		}
		// A loss on its own (e.g. expiring absorption) never starts PvP.
		if (!pendingHit.hurt) {
			if (environmental) pendingHit = null;
			return;
		}

		creditPendingHit();
	}

	private void creditPendingHit() {
		// Replace the provisional amount in the original window entry. A
		// correction should wake combat on a threshold crossing without
		// treating every late packet as another hit for the timeout.
		double old = pendingHit.amount;
		double measured = pendingHit.health + pendingHit.absorption;
		double amount = pendingHit.attributed
				? Math.min(measured > 0.01 ? measured : NOMINAL_MASKED_HP, MAX_SINGLE_HIT_HP) : 0.0;
		if (amount == old) return;
		if (old == 0) window.addLast(pendingHit);
		if (amount == 0) window.removeLast();
		pendingHit.amount = amount;
		double before = recentDamage;
		recentDamage += amount - old;
		receivedThisTick = old == 0 || (before < config.playerDamageThresholdHp
				&& recentDamage >= config.playerDamageThresholdHp);
		BattleMusicClient.debug("PvP hit at tick {}: {} HP (source={} melee#{} proj#{}) -> window {} HP",
				pendingHit.tick, amount, pendingHit.source, lastMeleeAttackerId, lastProjectileAttackerId, recentDamage);
	}

	private boolean nearbyAttack(LocalPlayer self, long now) {
		final boolean meleeRecent = (now - lastMeleeThreatTick) <= LATENCY_TICKS;
		final boolean projRecent = (now - lastProjectileThreatTick) <= LATENCY_TICKS;

		if (!meleeRecent && !projRecent) {
			return false; // no nearby player cause -> pve/environment, don't guess
		}

		if (environmentalCauseActive(self)) {
			// fall/fire/lava in play: only an immediate strong signal overrides it
			boolean meleeNow = lastMeleeThreatTick == now;
			boolean projNow = lastProjectileThreatTick == now;
			boolean meleeByKnockback = meleeRecent && hasOutwardKnockback(self);
			return meleeNow || projNow || meleeByKnockback;
		}

		return true;
	}

	// true if the attacker's head is roughly pointed at the player
	private boolean facingToward(Player from, LocalPlayer target) {
		double dx = target.getX() - from.getX();
		double dz = target.getZ() - from.getZ();
		if (dx * dx + dz * dz < 1.0e-6) return true; // basically on top of us
		double targetYaw = Math.toDegrees(Math.atan2(-dx, dz));
		double diff = Math.abs(Mth.wrapDegrees(targetYaw - from.getYHeadRot()));
		return diff <= AIM_TOLERANCE_DEG;
	}

	private boolean hasOutwardKnockback(LocalPlayer self) {
		Vec3 v = self.getDeltaMovement();
		return (v.x * v.x + v.z * v.z) >= KNOCKBACK_MIN_SPEED_SQ;
	}

	private boolean environmentalCauseActive(LocalPlayer self) {
		return self.fallDistance > FALL_ENV_BLOCKS || self.isOnFire() || self.isInLava();
	}

	public void clear() {
		window.clear();
		dealtWindow.clear();
		pendingHit = null;
		recentDamage = 0.0;
		recentDealtDamage = 0.0;
		triggered = false;
		receivedThisTick = false;
		dealtThisTick = false;
		dealtPendingRefresh = false;
		lastSelfHealth = Float.NaN;
		lastHurtTime = 0;
		lastMeleeThreatTick = Long.MIN_VALUE / 2;
		lastProjectileThreatTick = Long.MIN_VALUE / 2;
		lastMeleeAttackerId = -1;
		lastProjectileAttackerId = -1;
		lastAttackTargetId = -1;
		lastAttackTick = Long.MIN_VALUE / 2;
		lastAttackEstimateHp = 0.0;
		lastRemoteHurtTime.clear();
		//? if >=1.19.4 {
		lastDamageSource = null;
		pendingDamageSource = null;
		//?}
	}

	private static final class DmgEvent {
		final long tick;
		Source source = Source.UNKNOWN;
		boolean hurt;
		boolean attributed;
		boolean refresh;
		boolean maskedByAbsorption;
		boolean allowLateSwing;
		int countdownTicks;
		float health;
		float absorption;
		double amount;

		DmgEvent(long tick) {
			this.tick = tick;
		}

		boolean matchesLateLoss(long now, float hpLoss, float absorptionLoss) {
			if (!attributed || (hpLoss > 0 && health > 0) || (absorptionLoss > 0 && absorption > 0)) return false;
			if (absorptionLoss > 0 && !maskedByAbsorption) return false;
			// A delayed absorption-only packet can arrive with a repeated
			// animation. For a split hit, require the same countdown throughout.
			if (hpLoss == 0 && health == 0) return true;
			return countdownTicks == now - tick;
		}
	}
}
