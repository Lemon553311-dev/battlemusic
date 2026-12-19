// Build script for the non-obfuscated NeoForge targets (26.1+).
// ModDevGradle (NeoForge's own plugin) instead of Architectury Loom, which
// can't build 26.1+ and must never share a script with another build plugin
// (see settings.gradle.kts). Not a Loom fork: no modImplementation/remapJar,
// plain implementation + the standard jar task.

plugins {
	id("net.neoforged.moddev")
	id("com.modrinth.minotaur")
	id("net.darkhax.curseforgegradle")
}

val mcVersion: String = project.name.substringBeforeLast("-neoforge")

val modVersion: String = System.getenv("MOD_VERSION")
	?.trim()?.removePrefix("v")?.takeIf { it.isNotEmpty() }
	?: property("mod.version") as String

// Loader-suffixed, matching the scheme build.gradle.kts uses for Forge/NeoForge.
version = "$modVersion+$mcVersion-neoforge"
base.archivesName = property("mod.id") as String

java {
	withSourcesJar()
	sourceCompatibility = JavaVersion.VERSION_25
	targetCompatibility = JavaVersion.VERSION_25
	toolchain {
		vendor = JvmVendorSpec.ADOPTIUM
		languageVersion = JavaLanguageVersion.of(25)
	}
}

neoForge {
	version = property("deps.neoforge") as String

	// Used by the cross-loader client suite and local launches.
	runs {
		register("client") {
			client()
			gameDirectory = rootProject.file("run/$mcVersion-neoforge")
			if (!providers.gradleProperty("battleMusicClientTest").isPresent) programArgument("--username=Dev")
		}
	}
}

dependencies {
	implementation("me.shedaniel.cloth:cloth-config-neoforge:${property("deps.cloth_config")}")
}

if (providers.gradleProperty("battleMusicClientTest").isPresent) {
	apply(from = rootProject.file("gradle/client-tests.gradle"))
}

val mcVersionParts: List<Int> = mcVersion.split(".").map { it.toIntOrNull() ?: 0 }
fun mcAtLeast(minVersion: String): Boolean {
	val target = minVersion.split(".").map { it.toIntOrNull() ?: 0 }
	for (i in 0 until maxOf(mcVersionParts.size, target.size)) {
		val a = mcVersionParts.getOrElse(i) { 0 }
		val b = target.getOrElse(i) { 0 }
		if (a != b) return a > b
	}
	return true
}

tasks {
	processResources {
		from(rootProject.file("LICENSE"))
		val props = mapOf(
			"version" to modVersion,
			"name" to project.property("mod.name"),
			"loader_dep_id" to "neoforge",
			"loader_range" to (project.findProperty("mod.loader_range") ?: ""),
			"mc_range_maven" to (project.findProperty("mod.mc_range_maven") ?: ""),
			"client_side_only_line" to (project.findProperty("mod.client_side_only_line") ?: "clientSideOnly=true"),
			"mod_logo_entry" to (if (mcAtLeast("26.3")) "iconFile=\"battlemusic_icon.png\"" else "logoFile=\"battlemusic_icon.png\""),
		)
		props.forEach { (key, value) -> inputs.property(key, value) }
		filesMatching("META-INF/neoforge.mods.toml") { expand(props) }
		// Let NeoForge generate matching pack metadata for this game patch.
		// The older pack_format-only schema crashes the 26.1 resource loader.
		exclude("pack.mcmeta", "fabric.mod.json", "META-INF/mods.toml")
	}

	register<Copy>("buildAndCollect") {
		group = "build"
		description = "Builds the mod and collects jars into build/libs/<mod version>/"
		// depend on "build" and copy build/libs/ - no task-name knowledge needed
		dependsOn("build")
		from(layout.buildDirectory.dir("libs"))
		into(rootProject.layout.buildDirectory.dir("libs/$modVersion"))
	}
}

// CI publishes its previously verified artifact. Local publishing builds the jar.
val publishedArtifact = providers.gradleProperty("publishJar")
	.map { rootProject.layout.projectDirectory.file(it) }
val uploadJar = publishedArtifact.orElse(tasks.jar.flatMap { it.archiveFile })
if (publishedArtifact.isPresent) {
	tasks.named("modrinth") { setDependsOn(emptyList<Any>()) }
}

modrinth {
	System.getenv("MODRINTH_TOKEN")?.takeIf { it.isNotBlank() }?.let { token.set(it) }
	projectId.set(property("mod.modrinth_id") as String)

	versionNumber.set(version.toString())
	versionName.set("Battle Music $modVersion ($mcVersion, neoforge)")
	versionType.set("release")

	uploadFile.set(uploadJar)

	gameVersions.set(
		(property("mod.mc_releases") as String).split(",").map { it.trim() }
	)
	loaders.add("neoforge")

	dependencies {
		optional.project("cloth-config")
	}

	debugMode.set(System.getenv("MODRINTH_DRY_RUN") == "true")
	changelog.set(System.getenv("CHANGELOG") ?: "See the GitHub release for changes.")
}

// CurseForge mirror of the block above.
tasks.register<net.darkhax.curseforgegradle.TaskPublishCurseForge>("publishCurseforge") {
	group = "publishing"
	description = "Uploads this version's jar to CurseForge."
	if (!publishedArtifact.isPresent) dependsOn(tasks.jar)

	apiToken = System.getenv("CURSEFORGE_TOKEN") ?: ""
	debugMode = System.getenv("CURSEFORGE_DRY_RUN") == "true"
	disableVersionDetection()

	// must be project.property(...) here - bare property() resolves against the task
	val mainFile = upload(
		project.property("mod.curseforge_id") as String,
		uploadJar
	)
	mainFile.displayName = "Battle Music $modVersion ($mcVersion, neoforge)"
	mainFile.releaseType = "release"
	mainFile.changelogType = "markdown"
	mainFile.changelog = System.getenv("CHANGELOG") ?: "See the GitHub release for changes."

	(project.property("mod.mc_releases") as String).split(",").map { it.trim() }
		.forEach { mainFile.addGameVersion(it) }
	mainFile.addModLoader("NeoForge")
	mainFile.addEnvironment("Client")
	// no Java tag: "Java 25" isn't confirmed in CurseForge's tag list yet

	mainFile.addOptional("cloth-config")
}
