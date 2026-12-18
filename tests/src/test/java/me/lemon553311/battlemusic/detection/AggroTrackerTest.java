package me.lemon553311.battlemusic.detection;

import me.lemon553311.battlemusic.config.BattleMusicConfig;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Aggro counting against a fake world. Ticks are driven manually like the
 * state machine's clientTick.
 */
class AggroTrackerTest {

	private BattleMusicConfig config;
	private AggroTracker tracker;
	private ClientLevel world;
	private LocalPlayer player;

	@BeforeEach
	void setUp() {
		config = new BattleMusicConfig();
		tracker = new AggroTracker(config);
		world = new ClientLevel();
		player = TestMobs.playerAt(0.0D, 0.0D, 0.0D);
		world.addEntity(player);
	}

	private TestMobs.HostileMob hostileAt(double x) {
		TestMobs.HostileMob mob = new TestMobs.HostileMob();
		mob.setPos(x, 0.0D, 0.0D);
		TestMobs.facePlayer(mob, player);
		world.addEntity(mob);
		return mob;
	}

	private Mob contactMob(String id, double x) {
		Mob mob = hostileAt(x);
		EntityType<?> type = new EntityType<>();
		BuiltInRegistries.ENTITY_TYPE.register(type, id);
		mob.setType(type);
		return mob;
	}

	@Test
	void nearbyHopsSustainContactCombatWithoutApproachingOrSwinging() {
		Mob slime = contactMob("minecraft:slime", 1);
		Mob cube = contactMob("minecraft:magma_cube", -1);
		tracker.update(player, world, 1);
		assertEquals(0, tracker.getAggroCount(), "stationary on first sight");
		for (int tick = 2; tick <= 202; tick++) {
			// A vertical hop and a sideways jostle, neither closes the gap.
			boolean hop = tick % 20 == 2;
			slime.setPos(1, hop ? 0.1 : 0, 0);
			cube.setPos(-1, 0, hop ? 0.1 : 0);
			tracker.update(player, world, tick);
			assertEquals(2, tracker.getAggroCount(), "lost contact at tick " + tick);
		}
		tracker.update(player, world, 203);
		tracker.update(player, world, 300);
		assertEquals(0, tracker.getAggroCount(), "activity must expire after jumping stops");
	}

	@Test
	void aHopTowardAKnockedBackPlayerCountsEvenWhenTheGapGrows() {
		Mob slime = contactMob("minecraft:slime", 1);
		Mob cube = contactMob("minecraft:magma_cube", 1);
		hostileAt(1); // stationary control
		tracker.update(player, world, 1);
		player.setPos(-3, 0, 0);
		tracker.update(player, world, 2);
		assertEquals(0, tracker.getAggroCount(), "knockback alone must not trigger music");
		slime.setPos(0.5, 1.0, 0);
		cube.setPos(0.6, 2.0, 0);
		tracker.update(player, world, 3);
		assertEquals(2, tracker.getAggroCount(), "both mobs pursued the player through the air");
		player.setPos(-1, 0, 0);
		tracker.update(player, world, 4);
		assertEquals(2, tracker.getAggroCount(), "walking back toward a stationary mob");
	}

	@Test
	void aChaseAtConstantDistanceStaysActive() {
		Mob pursuer = hostileAt(6);
		hostileAt(9); // stationary control
		for (int tick = 0; tick <= 150; tick++) {
			player.setPos(-0.1 * tick, 0, 0);
			pursuer.setPos(6 - 0.1 * tick, 0, 0);
			tracker.update(player, world, tick);
			assertEquals(tick < 4 ? 0 : 1, tracker.getAggroCount(), "chase tick " + tick);
		}
		assertEquals(2, tracker.getLastInRangeCount());
	}

	@Test
	void contactRequiresTheRightSpeciesRangeAimAndVisibility() {
		Mob far = contactMob("minecraft:slime", 3);
		Mob zombie = contactMob("minecraft:zombie", 1);
		Mob other = contactMob("example:slime", 1);
		Mob cube = contactMob("minecraft:magma_cube", 1);
		cube.setYHeadRot(-90);
		tracker.update(player, world, 1);
		for (Mob mob : new Mob[]{far, zombie, other, cube}) mob.setPos(mob.getX(), 0.1, 0);
		tracker.update(player, world, 2);
		assertEquals(0, tracker.getAggroCount());
		TestMobs.facePlayer(cube, player);
		world.setClipType(net.minecraft.world.phys.HitResult.Type.BLOCK);
		tracker.update(player, world, 3);
		assertEquals(0, tracker.getAggroCount());
		world.setClipType(net.minecraft.world.phys.HitResult.Type.MISS);
		tracker.update(player, world, 4);
		assertEquals(1, tracker.getAggroCount());
	}

	@Test
	void swingingHostileFacingUsCounted() {
		TestMobs.HostileMob mob = hostileAt(10.0D);
		mob.swinging = true;
		tracker.update(player, world, 1);
		assertEquals(1, tracker.getAggroCount());
		assertEquals(1, tracker.getLastInRangeCount());
		assertEquals(1, tracker.getLastAggroSignalCount());
	}

	@Test
	void pitchAndYawAreCheckedIndependently() {
		TestMobs.HostileMob mob = hostileAt(10.0D);
		mob.swinging = true;
		mob.setXRot(90.0F);
		tracker.update(player, world, 1);
		assertEquals(0, tracker.getAggroCount(), "Swinging straight down should miss the player");

		config.headAimChecksPitch = false;
		mob.setYHeadRot(29.0F); // target yaw is 90, default tolerance is 60
		tracker.update(player, world, 2);
		assertEquals(0, tracker.getAggroCount(), "Disabling pitch must still enforce yaw");
		config.headAimToleranceDegrees = 61.0D;
		tracker.update(player, world, 3);
		assertEquals(1, tracker.getAggroCount(), "The exact tolerance boundary should count");
	}

	@Test
	void endermanAggroRequiresTheSyncedCreepyFlagWhenStationary() throws Exception {
		Mob mob = addEnderman();
		tracker.update(player, world, 1);
		assertEquals(0, tracker.getAggroCount());
		mob.getClass().getMethod("setCreepy", boolean.class).invoke(mob, true);
		tracker.update(player, world, 2);
		assertEquals(1, tracker.getAggroCount());
	}

	@Test
	void calmEndermanWalkingTowardPlayerStaysQuietInBothModes() throws Exception {
		Mob mob = addEnderman();
		TestMobs.facePlayer(mob, player);
		tracker.update(player, world, 1);
		mob.setPos(9.0D, 0.0D, 0.0D);
		tracker.update(player, world, 2);
		assertEquals(0, tracker.getAggroCount());
		config.requireActiveEngagement = false;
		mob.setPos(8.0D, 0.0D, 0.0D);
		tracker.update(player, world, 3);
		assertEquals(0, tracker.getAggroCount());
		mob.getClass().getMethod("setCreepy", boolean.class).invoke(mob, true);
		tracker.update(player, world, 4);
		assertEquals(1, tracker.getAggroCount());
	}

	private Mob addEnderman() throws Exception {
		// Only one spelling can be present on case-insensitive filesystems.
		String name = System.getProperty("battleMusic.enderman");
		Mob mob = (Mob) Class.forName("net.minecraft.world.entity.monster." + name)
				.getDeclaredConstructor().newInstance();
		mob.setPos(10.0D, 0.0D, 0.0D);
		world.addEntity(mob);
		return mob;
	}

	@Test
	void calmHostileNotCounted() {
		hostileAt(10.0D); // facing us but standing still, not attacking
		tracker.update(player, world, 1);
		assertEquals(0, tracker.getAggroCount());
		assertEquals(1, tracker.getLastInRangeCount());
		assertEquals(0, tracker.getLastAggroSignalCount());
	}

	@Test
	void genuineApproachCountsAsEngagement() {
		TestMobs.HostileMob mob = hostileAt(10.0D);
		mob.deltaMovement = new Vec3(-1.0D, 0.0D, 0.0D);
		tracker.update(player, world, 1); // sets the approach anchor only
		assertEquals(0, tracker.getAggroCount());
		mob.setPos(9.0D, 0.0D, 0.0D);
		tracker.update(player, world, 2); // meaningfully closer -> engaged
		assertEquals(1, tracker.getAggroCount());
	}

	@Test
	void repeatedPacingCannotRefreshAggroAcrossActivityWindows() {
		TestMobs.HostileMob mob = hostileAt(10.0D);
		for (int tick = 0; tick < 1000; tick++) {
			// Each 18-tick trip returns to exactly the initial closest point.
			int step = tick % 18;
			mob.setPos(10.0D + 0.1D * Math.min(step, 18 - step), 0.0D, 0.0D);
			tracker.update(player, world, tick);
			assertEquals(0, tracker.getAggroCount(), "pacing at tick " + tick);
		}
		for (int step = 1; step <= 4; step++) {
			mob.setPos(10.0D - 0.1D * step, 0.0D, 0.0D);
			tracker.update(player, world, 999 + step);
		}
		assertEquals(1, tracker.getAggroCount(), "small steps can still add up to a real approach");
	}

	@Test
	void pursuitCanResumeFromFartherAwayAfterLeavingTheAnchor() {
		TestMobs.HostileMob mob = hostileAt(10.0D);
		tracker.update(player, world, 1);
		mob.setPos(14.0D, 0.0D, 0.0D);
		for (int tick = 2; tick <= 65; tick++) tracker.update(player, world, tick);
		assertEquals(0, tracker.getAggroCount());
		mob.setPos(13.5D, 0.0D, 0.0D);
		tracker.update(player, world, 66);
		assertEquals(1, tracker.getAggroCount());
	}

	@Test
	void playerChasingARetreatingMobDoesNotCountAsMobApproach() {
		TestMobs.HostileMob mob = hostileAt(10.0D);
		mob.deltaMovement = new Vec3(0.1D, 0.0D, 0.0D);
		for (int tick = 0; tick < 20; tick++) {
			player.setPos(0.3D * tick, 0.0D, 0.0D);
			mob.setPos(10.0D + 0.1D * tick, 0.0D, 0.0D);
			tracker.update(player, world, tick);
			assertEquals(0, tracker.getAggroCount(), "retreat at tick " + tick);
		}
		mob.setPos(11.0D, 0.0D, 0.0D);
		tracker.update(player, world, 20);
		assertEquals(1, tracker.getAggroCount(), "mob now approaching the stationary player");
	}

	@Test
	void anyMovementCountsWhenClosingNotRequired() {
		config.engagementRequiresClosing = false;
		TestMobs.HostileMob mob = hostileAt(10.0D);
		mob.deltaMovement = new Vec3(0.0D, 0.0D, 1.0D); // strafing, not closing
		tracker.update(player, world, 1);
		assertEquals(1, tracker.getAggroCount());
	}

	@Test
	void legacyModeNeedsNonRecedingMob() {
		config.requireActiveEngagement = false;
		TestMobs.HostileMob mob = hostileAt(10.0D);
		mob.deltaMovement = new Vec3(-1.0D, 0.0D, 0.0D); // toward us
		tracker.update(player, world, 1);
		assertEquals(1, tracker.getAggroCount());
	}

	@Test
	void stickinessHoldsThenExpires() {
		TestMobs.HostileMob mob = hostileAt(10.0D);
		mob.swinging = true;
		tracker.update(player, world, 1);
		assertEquals(1, tracker.getAggroCount());
		mob.swinging = false; // goes quiet but keeps staring
		tracker.update(player, world, 2);
		assertEquals(1, tracker.getAggroCount());
		tracker.update(player, world, 30);
		assertEquals(1, tracker.getAggroCount());
		tracker.update(player, world, 100);
		assertEquals(0, tracker.getAggroCount());
	}

	@Test
	void calmNeutralIgnored() {
		TestMobs.NeutralMob wolf = new TestMobs.NeutralMob();
		wolf.setPos(3.0D, 0.0D, 0.0D);
		TestMobs.facePlayer(wolf, player);
		world.addEntity(wolf);
		tracker.update(player, world, 1);
		assertEquals(0, tracker.getAggroCount());
	}

	@Test
	void attackingNeutralCountedWhileFresh() {
		TestMobs.NeutralMob wolf = new TestMobs.NeutralMob();
		wolf.setPos(3.0D, 0.0D, 0.0D);
		TestMobs.facePlayer(wolf, player);
		wolf.swinging = true;
		world.addEntity(wolf);
		tracker.update(player, world, 1);
		assertEquals(1, tracker.getAggroCount());
		wolf.swinging = false;
		tracker.update(player, world, 200); // past the 5s neutral window
		assertEquals(0, tracker.getAggroCount());
	}

	@Test
	void neutralToggleOffIgnoresAttacks() {
		config.includeAttackingNeutrals = false;
		TestMobs.NeutralMob wolf = new TestMobs.NeutralMob();
		wolf.setPos(3.0D, 0.0D, 0.0D);
		TestMobs.facePlayer(wolf, player);
		wolf.swinging = true;
		world.addEntity(wolf);
		tracker.update(player, world, 1);
		assertEquals(0, tracker.getAggroCount());
	}

	@Test
	void perchedArcherShootingUsCounted() {
		TestMobs.HostileMob archer = hostileAt(10.0D); // still, not swinging
		Projectile arrow = new Projectile();
		arrow.setPos(5.0D, 0.0D, 0.0D);
		arrow.deltaMovement = new Vec3(-1.0D, 0.0D, 0.0D);
		arrow.setOwner(archer);
		world.addEntity(arrow);
		tracker.update(player, world, 1);
		assertEquals(1, tracker.getAggroCount());
		arrow.tickCount = 200;
		arrow.xo = arrow.getX(); // earlier clients can retain velocity after a block hit
		tracker.update(player, world, 200);
		assertEquals(0, tracker.getAggroCount());
	}

	@Test
	void rangedToggleOffDropsPerchedArcher() {
		config.rangedAttacksCountAsEngagement = false;
		TestMobs.HostileMob archer = hostileAt(10.0D);
		Projectile arrow = new Projectile();
		arrow.setPos(5.0D, 0.0D, 0.0D);
		arrow.deltaMovement = new Vec3(-1.0D, 0.0D, 0.0D);
		arrow.setOwner(archer);
		world.addEntity(arrow);
		tracker.update(player, world, 1);
		assertEquals(0, tracker.getAggroCount());
	}

	@Test
	void blockedLineOfSightNotCounted() {
		world.setClipType(net.minecraft.world.phys.HitResult.Type.BLOCK);
		TestMobs.HostileMob mob = hostileAt(10.0D);
		mob.swinging = true;
		tracker.update(player, world, 1);
		assertEquals(0, tracker.getAggroCount());
	}

	@Test
	void fusingCreeperCountsWithoutFacing() {
		Creeper creeper = new Creeper();
		creeper.setPos(10.0D, 0.0D, 0.0D);
		creeper.setYHeadRot(0.0F); // looking away, but fusing
		creeper.setSwellDir(1);
		world.addEntity(creeper);
		tracker.update(player, world, 1);
		assertEquals(1, tracker.getAggroCount());
	}

	@Test
	void despawnedMobPruned() {
		TestMobs.HostileMob mob = hostileAt(10.0D);
		mob.swinging = true;
		tracker.update(player, world, 1);
		assertEquals(1, tracker.getAggroCount());
		world.removeEntity(mob);
		tracker.update(player, world, 2);
		assertEquals(0, tracker.getAggroCount());
	}

	@Test
	void mobLeavingRadiusPruned() {
		TestMobs.HostileMob mob = hostileAt(10.0D);
		mob.swinging = true;
		tracker.update(player, world, 1);
		assertEquals(1, tracker.getAggroCount());
		mob.setPos(100.0D, 0.0D, 0.0D);
		tracker.update(player, world, 2);
		assertEquals(0, tracker.getAggroCount());
	}

	@Test
	void clearResetsCountAndSnapshots() {
		TestMobs.HostileMob mob = hostileAt(10.0D);
		mob.swinging = true;
		tracker.update(player, world, 1);
		tracker.clear();
		assertEquals(0, tracker.getAggroCount());
		assertEquals(0, tracker.getLastInRangeCount());
		assertEquals(0, tracker.getLastAggroSignalCount());
	}
}
