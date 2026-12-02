pluginManagement {
	repositories {
		// Resolve Stonecutter at its publisher before probing other repositories.
		maven("https://maven.kikugie.dev/releases") {
			name = "KikuGie Releases"
			content { includeGroupAndSubgroups("dev.kikugie") }
		}
		// Use Google's Maven Central mirror to avoid rate limits on central's public endpoint.
		maven("https://maven-central.storage-download.googleapis.com/maven2/") {
			name = "Maven Central mirror"
		}
		val pluginPortal = gradlePluginPortal()
		val fabric = maven("https://maven.fabricmc.net/") { name = "Fabric" }
		val architectury = maven("https://maven.architectury.dev/") { name = "Architectury" }
		val minecraftForge = maven("https://maven.minecraftforge.net/") { name = "MinecraftForge" }
		val neoForged = maven("https://maven.neoforged.net/releases/") { name = "NeoForged" }
		maven("https://maven.kikugie.dev/snapshots") { name = "KikuGie Snapshots" }

		// Maven Central can rate-limit probes for plugins hosted elsewhere.
		exclusiveContent {
			forRepositories(pluginPortal)
			filter {
				includeGroup("com.modrinth.minotaur")
			includeGroup("gradle.plugin.org.jetbrains.gradle.plugin.idea-ext")
				includeGroup("net.darkhax.curseforgegradle")
				includeGroupAndSubgroups("org.gradle.toolchains")
			}
		}
		exclusiveContent {
			forRepositories(fabric)
			filter { includeGroupAndSubgroups("net.fabricmc") }
		}
		exclusiveContent {
			forRepositories(architectury)
			filter { includeGroupAndSubgroups("dev.architectury") }
		}
		exclusiveContent {
			forRepository { maven("https://libraries.minecraft.net/") { name = "Mojang" } }
			filter { includeGroup("com.mojang") }
		}
		exclusiveContent {
			forRepositories(neoForged)
			filter {
				includeGroup("net.neoforged.moddev")
				includeModule("net.neoforged", "moddev-gradle")
			}
		}
		// Loom's Forge tooling publishes these groups on Forge Maven; routing them
		// there avoids a Central 429 when the Central mirror does not carry them.
		exclusiveContent {
			forRepositories(minecraftForge)
			filter {
				includeGroup("net.minecraftforge")
				includeGroupAndSubgroups("de.oceanlabs.mcp")
			}
		}
	}
	plugins {
		id("com.modrinth.minotaur") version "2.10.0"
		id("net.darkhax.curseforgegradle") version "1.3.32"
		// Builds every <=1.21.8 target on all three loaders (the platform comes
		// from loom.platform in versions/<id>/gradle.properties). Cannot build
		// 26.1+ - it requires mappings that no longer exist there (upstream
		// architectury/architectury-loom#328) - and it must never share a script
		// with the two plugins below: mixing Loom-family plugins in one script
		// breaks Kotlin DSL accessor generation for every target.
		id("dev.architectury.loom") version "1.17.494"
		id("net.fabricmc.fabric-loom") version "1.17.21"   // build.fabric26.gradle.kts only
		id("net.neoforged.moddev") version "2.0.147"      // build.neoforge26.gradle.kts only
	}
}

plugins {
	// Stonecutter: one source tree -> a jar per Minecraft version AND loader.
	id("dev.kikugie.stonecutter") version "0.9.6"
	// CI provisions the toolchains through setup-java. Local builds can download them.
	if (!providers.gradleProperty("ciToolchains").isPresent) {
		id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
	}
}

// Loom can add direct Maven Central repositories while applying plugins. Add the
// mirror to every project, then remove those direct endpoints after evaluation.
gradle.addProjectEvaluationListener(object : org.gradle.api.ProjectEvaluationListener {
	override fun beforeEvaluate(project: org.gradle.api.Project) {
		// Legacy Loom/Forge plugins can add Maven Central repositories after the
		// project has been evaluated. Rewrite them as soon as they are registered,
		// including buildscript repositories used by detached plugin configurations.
		val redirectMavenCentral: (org.gradle.api.artifacts.repositories.ArtifactRepository) -> Unit = { repository ->
			val mavenRepository = repository as? org.gradle.api.artifacts.repositories.MavenArtifactRepository
			if (mavenRepository != null && (mavenRepository.url.host == "repo.maven.apache.org" || mavenRepository.url.host == "repo1.maven.org")) {
				mavenRepository.url = project.uri("https://maven-central.storage-download.googleapis.com/maven2/")
			}
		}
		project.repositories.whenObjectAdded(org.gradle.api.Action<org.gradle.api.artifacts.repositories.ArtifactRepository> { repository ->
			redirectMavenCentral(repository)
		})
		project.buildscript.repositories.whenObjectAdded(org.gradle.api.Action<org.gradle.api.artifacts.repositories.ArtifactRepository> { repository ->
			redirectMavenCentral(repository)
		})
		project.repositories.forEach(redirectMavenCentral)
		project.buildscript.repositories.forEach(redirectMavenCentral)

		project.repositories.maven {
			name = "Maven Central mirror"
			url = project.uri("https://maven-central.storage-download.googleapis.com/maven2/")
		}
		val fabric = project.repositories.maven {
			name = "Fabric"
			url = project.uri("https://maven.fabricmc.net/")
		}
		val architectury = project.repositories.maven {
			name = "Architectury"
			url = project.uri("https://maven.architectury.dev/")
		}
		val minecraftForge = project.repositories.maven {
			name = "MinecraftForge"
			url = project.uri("https://maven.minecraftforge.net/")
		}
		val neoForged = project.repositories.maven {
			name = "NeoForged"
			url = project.uri("https://maven.neoforged.net/releases/")
		}
		val neoForgedMojangMeta = project.repositories.maven {
			name = "NeoForged Mojang metadata"
			url = project.uri("https://maven.neoforged.net/mojang-meta/")
		}
		val terraformers = project.repositories.maven {
			name = "TerraformersMC"
			url = project.uri("https://maven.terraformersmc.com/releases")
		}
		val shedaniel = project.repositories.maven {
			name = "Shedaniel"
			url = project.uri("https://maven.shedaniel.me/")
		}
		val mojang = project.repositories.maven {
			name = "Mojang"
			url = project.uri("https://libraries.minecraft.net/")
		}
		val modrinth = project.repositories.maven {
			name = "Modrinth"
			url = project.uri("https://api.modrinth.com/maven")
		}

		project.repositories.exclusiveContent {
			forRepositories(fabric)
			filter { includeGroupAndSubgroups("net.fabricmc") }
		}
		project.repositories.exclusiveContent {
			forRepositories(architectury)
			filter { includeGroupAndSubgroups("dev.architectury") }
		}
		project.repositories.exclusiveContent {
			// Forge and NeoForge share artifacts across their standard Maven hosts.
			// NeoForge publishes Minecraft metadata dependencies on a separate endpoint.
			forRepositories(minecraftForge, neoForged, neoForgedMojangMeta)
			filter {
				includeGroup("net.minecraftforge")
				includeGroup("de.oceanlabs.mcp")
				includeGroup("cpw.mods")
				includeGroup("net.neoforged")
				// Don't capture Loom's generated hash-suffixed library coordinates.
				includeGroupByRegex("net\\.neoforged\\.[^.]+")
			}
		}
		project.repositories.exclusiveContent {
			forRepositories(terraformers)
			filter { includeGroupAndSubgroups("com.terraformersmc") }
		}
		project.repositories.exclusiveContent {
			forRepositories(shedaniel)
			filter { includeGroupAndSubgroups("me.shedaniel") }
		}
		project.repositories.exclusiveContent {
			forRepositories(mojang)
			filter { includeGroup("com.mojang") }
		}
		project.repositories.exclusiveContent {
			forRepositories(modrinth)
			filter { includeGroup("maven.modrinth") }
		}
	}

	override fun afterEvaluate(
		project: org.gradle.api.Project,
		state: org.gradle.api.ProjectState,
	) = Unit
})

gradle.projectsEvaluated {
	gradle.rootProject.allprojects.forEach { project ->
		val directMavenCentralRepos = project.repositories
			.filterIsInstance<org.gradle.api.artifacts.repositories.MavenArtifactRepository>()
			.filter { it.url.host == "repo.maven.apache.org" || it.url.host == "repo1.maven.org" }
		directMavenCentralRepos.forEach {
			it.url = project.uri("https://maven-central.storage-download.googleapis.com/maven2/")
		}
	}
}

stonecutter {
	create(rootProject) {
		// Each id must have a matching section in stonecutter.properties.toml.
		// ---- Fabric ----
		version("1.16.5-fabric", "1.16.5")
		version("1.17.1-fabric", "1.17.1")
		version("1.18.2-fabric", "1.18.2")
		version("1.19.2-fabric", "1.19.2")
		version("1.19.4-fabric", "1.19.4")
		version("1.20.1-fabric", "1.20.1")
		version("1.20.4-fabric", "1.20.4")
		version("1.20.6-fabric", "1.20.6")
		version("1.21.1-fabric", "1.21.1")
		version("1.21.4-fabric", "1.21.4")
		version("1.21.5-fabric", "1.21.5")
		version("1.21.8-fabric", "1.21.8")

		// ---- Forge (1.16.5 - 1.20.1). The 1.20.1 jar also runs on NeoForge
		// 1.20.1: the fork only diverged (package rename) at 1.20.2. ----
		version("1.16.5-forge", "1.16.5")
		version("1.17.1-forge", "1.17.1")
		version("1.18.2-forge", "1.18.2")
		version("1.19.2-forge", "1.19.2")
		version("1.19.4-forge", "1.19.4")
		version("1.20.1-forge", "1.20.1")

		// ---- NeoForge (1.20.4+) ----
		version("1.20.4-neoforge", "1.20.4")
		version("1.20.6-neoforge", "1.20.6")
		version("1.21.1-neoforge", "1.21.1")
		version("1.21.4-neoforge", "1.21.4")
		version("1.21.5-neoforge", "1.21.5")
		version("1.21.8-neoforge", "1.21.8")

		// ---- 26.1+ (non-obfuscated Minecraft): separate build scripts, since
		// Architectury Loom can't build these and must not share a script with
		// the plugins they need. ----
		version("26.1.2-fabric", "26.1.2").buildscript = "build.fabric26.gradle.kts"
		version("26.2-fabric", "26.2").buildscript = "build.fabric26.gradle.kts"
		version("26.3-fabric", "26.3").buildscript = "build.fabric26.gradle.kts"
		version("26.1.2-neoforge", "26.1.2").buildscript = "build.neoforge26.gradle.kts"
		version("26.2-neoforge", "26.2").buildscript = "build.neoforge26.gradle.kts"
		version("26.3-neoforge", "26.3").buildscript = "build.neoforge26.gradle.kts"

		vcsVersion = "1.21.8-fabric"
	}
}

rootProject.name = "battlemusic"

// Plain-Java unit tests (no Loom, no Minecraft boot). This module is NOT a
// Stonecutter version: it compiles a raw slice of src/main/java (whose //?
// files are valid Java as-is) against hand-written stubs, plus JUnit suites.
// See tests/README.md. Runs on CI (:tests:test); runnable locally too.
include("tests")
