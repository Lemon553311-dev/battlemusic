plugins {
	// Deliberately the plain java plugin: this module must never apply a
	// Loom-family plugin (see the "three build scripts" rule in AGENTS.md).
	// It compiles a slice of the mod's SOURCES, not the game.
	java
}

import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.logging.TestExceptionFormat

repositories {
	mavenCentral()
}

val lwjglVersion = "3.4.3"
val osName = providers.systemProperty("os.name").get().lowercase()
val architecture = providers.systemProperty("os.arch").get().lowercase()
val arm64 = architecture in setOf("aarch64", "arm64")
val lwjglNatives = when {
	osName.startsWith("windows") && arm64 -> "natives-windows-arm64"
	osName.startsWith("windows") && architecture == "x86" -> "natives-windows-x86"
	osName.startsWith("windows") -> "natives-windows"
	osName.startsWith("mac") && arm64 -> "natives-macos-arm64"
	osName.startsWith("mac") -> "natives-macos"
	osName.startsWith("linux") && arm64 -> "natives-linux-arm64"
	osName.startsWith("linux") && architecture.startsWith("arm") -> "natives-linux-arm32"
	osName.startsWith("linux") -> "natives-linux"
	else -> error("No LWJGL natives configured for $osName ($architecture)")
}

dependencies {
	// BattleMusicConfig is Gson-based.
	implementation("com.google.code.gson:gson:2.15.0")
	implementation("org.lwjgl:lwjgl:$lwjglVersion")
	implementation("org.lwjgl:lwjgl-stb:$lwjglVersion")
	testRuntimeOnly("org.lwjgl:lwjgl:$lwjglVersion:$lwjglNatives")
	testRuntimeOnly("org.lwjgl:lwjgl-stb:$lwjglVersion:$lwjglNatives")
	testImplementation("org.junit.jupiter:junit-jupiter-api:5.10.5")
	testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:5.10.5")
	// Gradle's test workers need the launcher on the runtime classpath.
	testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.10.5")
}

// CI consumes the same preprocessed source set as the target's compileJava.
// Without a target the fast, game-free local task uses the checked-in source.
val testTarget = providers.gradleProperty("testTarget").orNull
val targetProject = testTarget?.let { evaluationDependsOn(":$it") }
val production = targetProject?.extensions?.getByType<SourceSetContainer>()?.getByName("main")?.java
val testVersion = testTarget ?: rootProject.file("stonecutter.gradle.kts").useLines { lines ->
	lines.first { it.trim().startsWith("stonecutter active ") }.substringAfter('"').substringBefore('"')
}
val game = testVersion.substringBeforeLast('-').split('.').map(String::toInt)
fun atLeast(major: Int, minor: Int, patch: Int = 0): Boolean {
	return compareValuesBy(game, listOf(major, minor, patch),
		{ it[0] }, { it[1] }, { it.getOrElse(2) { 0 } }) >= 0
}

val prodSlice = layout.buildDirectory.dir("generated-prod-slice")
val copyProdSlice = tasks.register<Sync>("copyProdSlice") {
	if (targetProject != null) dependsOn(targetProject.tasks.named("compileJava"))
	from(production ?: rootProject.file("src/main/java")) {
		include(
			"me/lemon553311/battlemusic/config/BattleMusicConfig.java",
			"me/lemon553311/battlemusic/chat/ChatWarnings.java",
			"me/lemon553311/battlemusic/config/SettingInputs.java",
			"me/lemon553311/battlemusic/audio/AudioEngine.java",
			"me/lemon553311/battlemusic/audio/MusicChannel.java",
			"me/lemon553311/battlemusic/audio/MusicLibrary.java",
			"me/lemon553311/battlemusic/detection/AggroTracker.java",
			"me/lemon553311/battlemusic/detection/BossDetector.java",
			"me/lemon553311/battlemusic/detection/HostileStateSignals.java",
			"me/lemon553311/battlemusic/detection/PlayerDamageTracker.java",
			"me/lemon553311/battlemusic/detection/ProjectileThreat.java",
			"me/lemon553311/battlemusic/warning/TotemEdgeDetector.java",
			"me/lemon553311/battlemusic/warning/WarningEvents.java",
			"me/lemon553311/battlemusic/warning/WarningFiles.java",
			"me/lemon553311/battlemusic/warning/WarningFlash.java",
			"me/lemon553311/battlemusic/state/BattleStateMachine.java"
		)
	}
	// EnderMan and Enderman cannot coexist on a case-insensitive filesystem.
	if (atLeast(26, 3)) {
		from("src/stubs/java") {
			include("**/EnderMan.java")
			rename("EnderMan.java", "Enderman.java")
			filter { line -> line.replace("EnderMan", "Enderman") }
		}
	}
	into(prodSlice)
}

sourceSets {
	main {
		java {
			// Hand-written stand-ins for the Minecraft/loader types the slice
			// touches (src/stubs/java), plus the generated production slice.
			// Everything else in src/main/java (bootstraps, screens, render
			// features) is intentionally NOT compiled here.
			srcDir("src/stubs/java")
			if (atLeast(26, 3)) exclude("**/EnderMan.java")
			srcDir(prodSlice)
		}
	}
	test {
		java.srcDir("src/fixtures/java")
		resources.srcDir("src/fixtures/resources")
	}
}

tasks.named<JavaCompile>("compileJava") {
	dependsOn(copyProdSlice)
}

tasks.named<Test>("test") {
	useJUnitPlatform()
	systemProperty("battleMusic.warden", atLeast(1, 19))
	systemProperty("battleMusic.enderman", if (atLeast(26, 3)) "Enderman" else "EnderMan")
	systemProperty("battleMusic.syncedDamage", atLeast(1, 19, 4))
	inputs.property("testTarget", testTarget ?: "checkout")
	testLogging {
		events("failed")
		exceptionFormat = TestExceptionFormat.FULL
	}
}
