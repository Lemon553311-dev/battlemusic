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
	maven("https://maven-central.storage-download.googleapis.com/maven2/")
	mavenCentral()
}

val lwjglVersion = "3.3.3"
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
	implementation("com.google.code.gson:gson:2.10.1")
	implementation("org.lwjgl:lwjgl:$lwjglVersion")
	implementation("org.lwjgl:lwjgl-stb:$lwjglVersion")
	testRuntimeOnly("org.lwjgl:lwjgl:$lwjglVersion:$lwjglNatives")
	testRuntimeOnly("org.lwjgl:lwjgl-stb:$lwjglVersion:$lwjglNatives")
	testImplementation("org.junit.jupiter:junit-jupiter-api:5.10.5")
	testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:5.10.5")
	// Gradle's test workers need the launcher on the runtime classpath.
	testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.10.5")
}

// Production slice: copy the game-boot-free sources raw. Stonecutter //?
// files are valid Java as-is (else-branches live by default), which matches
// the 1.21.8 API shape; the few 26.3 one-liner renames are covered by the
// per-target CI compiles, not here. Generation (not a symlink) keeps this
// working on Windows CI runners too.
val prodSlice = layout.buildDirectory.dir("generated-prod-slice")
val copyProdSlice = tasks.register<Copy>("copyProdSlice") {
	from("../src/main/java") {
		include(
			"me/lemon553311/battlemusic/config/BattleMusicConfig.java",
			"me/lemon553311/battlemusic/audio/AudioEngine.java",
			"me/lemon553311/battlemusic/audio/MusicChannel.java",
			"me/lemon553311/battlemusic/audio/MusicLibrary.java",
			"me/lemon553311/battlemusic/detection/AggroTracker.java",
			"me/lemon553311/battlemusic/detection/BossDetector.java",
			"me/lemon553311/battlemusic/detection/HostileStateSignals.java",
			"me/lemon553311/battlemusic/detection/PlayerDamageTracker.java",
			"me/lemon553311/battlemusic/detection/ProjectileThreat.java",
			"me/lemon553311/battlemusic/lasttotem/TotemEdgeDetector.java",
			"me/lemon553311/battlemusic/state/BattleStateMachine.java"
		)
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
	testLogging {
		events("failed")
		exceptionFormat = TestExceptionFormat.FULL
	}
}
