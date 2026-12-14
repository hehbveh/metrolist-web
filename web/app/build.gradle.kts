import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.targets.js.webpack.KotlinWebpack
import java.io.File
import java.util.Locale
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.ksp)
}

compose {
    dependencyCompatibility {
        exclude("io.coil-kt.coil3")
    }
}

val sharedDir: File = rootProject.projectDir.resolve("../shared")
val rootGradleProperties =
    Properties().apply {
        rootProject.projectDir.resolve("../gradle.properties").inputStream().use(::load)
    }
val appVersion: String = rootGradleProperties.getProperty("appVersion")

// Same derivation as shared/build.gradle.kts: languages come from the translated catalogs, never a hardcoded list.
val bundledLanguageTags: List<String> =
    run {
        val parser =
            DocumentBuilderFactory
                .newInstance()
                .apply { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                .newDocumentBuilder()
        sharedDir
            .resolve("src/commonMain/composeResources")
            .listFiles()
            .orEmpty()
            .asSequence()
            .filter { it.isDirectory && it.name.startsWith("values-") && it.name != "values-xml" }
            .filter { directory ->
                val catalog = File(directory, "strings.xml").takeIf(File::isFile) ?: return@filter false
                val root = parser.parse(catalog).documentElement
                root.getElementsByTagName("string").length > 0 || root.getElementsByTagName("plurals").length > 0
            }.map { directory ->
                val qualifier = directory.name.removePrefix("values-")
                val languageTag =
                    if (qualifier.startsWith("b+")) {
                        qualifier.removePrefix("b+").replace('+', '-')
                    } else {
                        qualifier.replace(Regex("-r(?=[A-Z]{2}(?:$|-))"), "-")
                    }
                Locale.forLanguageTag(languageTag).toLanguageTag()
            }.filter { it.isNotBlank() && it != "und" }
            .distinct()
            .sorted()
            .toList()
    }

val lastFmProperties =
    Properties().apply {
        val file = rootProject.projectDir.resolve("../lastfm.properties")
        if (file.exists()) file.inputStream().use(::load)
    }

val generateBuildConfig =
    tasks.register("generateBuildConfig") {
        val outputDir = layout.buildDirectory.dir("generated/source/config/main/kotlin")
        val lastFmKey = lastFmProperties.getProperty("LASTFM_API_KEY").orEmpty().trim()
        val lastFmSecret = lastFmProperties.getProperty("LASTFM_SECRET").orEmpty().trim()
        val sourceRevision =
            providers
                .environmentVariable("GITHUB_SHA")
                .map(String::trim)
                .filter { it.matches(Regex("[0-9a-fA-F]{40}")) }
                .orElse("")
                .get()
        val debug = providers.gradleProperty("metrolist.debug").orNull?.toBooleanStrictOrNull() ?: false
        inputs.property("lastFmKey", lastFmKey)
        inputs.property("lastFmSecret", lastFmSecret)
        inputs.property("appVersion", appVersion)
        inputs.property("sourceRevision", sourceRevision)
        inputs.property("bundledLanguageTags", bundledLanguageTags.joinToString(","))
        inputs.property("debug", debug)
        outputs.dir(outputDir)
        doLast {
            val configFile = outputDir.get().asFile.resolve("com/metrolist/shared/BuildConfig.kt")
            configFile.parentFile.mkdirs()
            configFile.writeText(
                """
                package com.metrolist.shared

                object BuildConfig {
                    const val LASTFM_API_KEY = "$lastFmKey"
                    const val LASTFM_SECRET = "$lastFmSecret"
                    const val LYPRIO_BASE_URL = ""
                    const val LYPRIO_HMAC_KEY = ""
                    const val APP_VERSION = "$appVersion"
                    const val SOURCE_REVISION = "$sourceRevision"
                    const val BUNDLED_LANGUAGE_TAGS = "${bundledLanguageTags.joinToString(",")}"
                    const val DEBUG = $debug
                }
                """.trimIndent() + "\n",
            )
        }
    }

// androidx.sqlite's web driver only offers suspending prepare/step/execSQL. These shared files call them from
// plain helpers on JVM and Native (whose callers are already suspend or Room callbacks), so the web build
// compiles copies with those helpers marked suspend instead of the originals.
val sharedCommonKotlin: File = sharedDir.resolve("src/commonMain/kotlin")
val suspendSqliteSources =
    mapOf(
        "com/metrolist/shared/db/DatabaseMigrations.kt" to listOf("tableExists"),
        "com/metrolist/shared/db/LegacyUserLyricsRecovery.kt" to emptyList(),
        "com/metrolist/shared/db/SongPlayTimeRecovery.kt" to emptyList(),
        "com/metrolist/shared/backup/BackupDatabaseValidation.kt" to emptyList(),
        "com/metrolist/shared/backup/BackupRoomSchemaValidation.kt" to emptyList(),
        "com/metrolist/shared/backup/LegacyBackupConversion.kt" to emptyList(),
        "com/metrolist/shared/backup/ForeignLibraryImport.kt" to emptyList(),
    )

val webSuspendSqliteSources =
    tasks.register("webSuspendSqliteSources") {
        val outputDir = layout.buildDirectory.dir("generated/source/webSqlite/kotlin")
        inputs.files(suspendSqliteSources.keys.map(sharedCommonKotlin::resolve))
        inputs.property("localFunctions", suspendSqliteSources.toString())
        outputs.dir(outputDir)
        doLast {
            val root = outputDir.get().asFile
            root.deleteRecursively()
            val modifiers = """((?:(?:private|internal|public|inline)\s+)*)"""
            val receiverHelper = Regex("""(?m)^(\s*)${modifiers}fun (<[^>]+>\s+)?SQLiteConnection\.""")
            val parameterHelper = Regex("""(?m)^(\s*)${modifiers}fun (\w+)\(([^()]*?)SQLiteConnection""")
            val referenceUse = Regex("""\.use\(::(\w+)\)""")
            val referenceExec = Regex("""\.forEach\((?:(\w+))?::execSQL\)""")
            suspendSqliteSources.forEach { (path, localFunctions) ->
                var text = sharedCommonKotlin.resolve(path).readText()
                text = receiverHelper.replace(text) { "${it.groupValues[1]}${it.groupValues[2]}suspend fun ${it.groupValues[3]}SQLiteConnection." }
                text =
                    parameterHelper.replace(text) {
                        "${it.groupValues[1]}${it.groupValues[2]}suspend fun ${it.groupValues[3]}(${it.groupValues[4]}SQLiteConnection"
                    }
                text = referenceUse.replace(text) { ".use { ${it.groupValues[1]}(it) }" }
                text =
                    referenceExec.replace(text) {
                        val receiver = it.groupValues[1].takeIf(String::isNotEmpty)?.let { name -> "$name." }.orEmpty()
                        ".forEach { ${receiver}execSQL(it) }"
                    }
                localFunctions.forEach { name ->
                    text = Regex("""(?m)^(\s+)fun $name\(""").replace(text) { "${it.groupValues[1]}suspend fun $name(" }
                }
                root.resolve(path).apply { parentFile.mkdirs() }.writeText(text)
            }
        }
    }

// KSP reads whole source roots and ignores Gradle excludes, so both tools get one filtered copy of shared code.
val webSharedSources =
    tasks.register<Sync>("webSharedSources") {
        from(sharedCommonKotlin) { exclude(suspendSqliteSources.keys) }
        from(webSuspendSqliteSources)
        into(layout.buildDirectory.dir("generated/source/sharedCommon/kotlin"))
    }

// Skia and Compose-only actuals from the desktop/iOS source sets, compiled unchanged for the browser.
val portableIosActuals =
    listOf(
        "com/metrolist/shared/listentogether/network/ListenTogetherMessageCodec.ios.kt",
        "com/metrolist/shared/youtube/extraction/models/ProgressiveAudio.ios.kt",
        "com/metrolist/shared/ui/utils/Clipboard.ios.kt",
        "com/metrolist/shared/ui/sound/MetroHonk.ios.kt",
        "com/metrolist/shared/ui/utils/ArtworkBlur.ios.kt",
        "com/metrolist/shared/ui/utils/BlurCompat.ios.kt",
        "com/metrolist/shared/ui/components/TrackMarquee.ios.kt",
        "com/metrolist/shared/playback/VideoPlayer.ios.kt",
    )
val webPortableSources =
    tasks.register<Sync>("webPortableSources") {
        from(sharedDir.resolve("src/skikoMain/kotlin"))
        from(sharedDir.resolve("src/iosMain/kotlin")) { include(portableIosActuals) }
        into(layout.buildDirectory.dir("generated/source/portable/kotlin"))
    }

// Yarn copies the local worker package into node_modules once, and webpack's cache key does not cover it.
val sqliteWorkerDir = project.file("sqlite-worker")
rootProject.tasks.matching { it.name == "kotlinWasmNpmInstall" }.configureEach {
    inputs.dir(sqliteWorkerDir).withPropertyName("metrolistSqliteWorker")
}
tasks.withType<KotlinWebpack>().configureEach {
    inputs.dir(sqliteWorkerDir).withPropertyName("metrolistSqliteWorker")
}

val webIcon =
    tasks.register<Copy>("webIcon") {
        from(rootDir.resolve("../desktopApp/src/desktopMain/resources/logo.png")) { rename { "icon.png" } }
        into(layout.buildDirectory.dir("generated/webResources"))
    }

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("metrolist")
        browser {
            commonWebpackConfig {
                outputFileName = "metrolist.js"
            }
        }
        binaries.executable()
    }

    sourceSets {
        all {
            languageSettings.optIn("kotlin.RequiresOptIn")
            languageSettings.optIn("kotlin.ExperimentalStdlibApi")
        }
        commonMain {
            kotlin.srcDir(webSharedSources)
            kotlin.srcDir(generateBuildConfig)
            dependencies {
                implementation(project(":glyphmind"))
                api(project(":innertubex"))
                implementation(project(":swipe"))
                api(libs.runtime)
                api(libs.foundation)
                api(libs.androidx.navigationevent.compose)
                api(libs.material3)
                api(libs.material3.adaptive)
                api(libs.material3.adaptive.navigation.suite)
                api(libs.components.resources)
                implementation(libs.ui.tooling.preview)
                implementation(libs.compose.reorderable)
                api(libs.markdown.renderer)
                implementation(libs.markdown.renderer.m3)
                implementation(libs.markdown.renderer.coil3)
                implementation(libs.ktor.client.core)
                implementation(libs.ktor.client.content.negotiation)
                implementation(libs.ktor.client.encoding)
                implementation(libs.ktor.client.websockets)
                implementation(libs.ktor.serialization.json)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kaml)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.datetime)
                implementation(libs.room.runtime)
                implementation(libs.koin.core)
                api(libs.androidx.navigation3.runtime)
                api(libs.multiplatform.settings)
                implementation(libs.materialKolor)
                api(libs.shimmer)
                implementation("io.coil-kt.coil3:coil-compose:${libs.versions.coil.get()}")
                implementation("io.coil-kt.coil3:coil-network-core:${libs.versions.coil.get()}")
            }
        }
        wasmJsMain {
            kotlin.srcDir(webPortableSources)
            resources.srcDir(webIcon)
            dependencies {
                implementation("io.ktor:ktor-client-js:${libs.versions.ktor.get()}")
                implementation("io.coil-kt.coil3:coil-network-ktor3:${libs.versions.coil.get()}")
                implementation("androidx.sqlite:sqlite-web:2.8.0-alpha04")
                implementation("org.jetbrains.kotlinx:kotlinx-browser:0.6.1")
                implementation(npm("@sqlite.org/sqlite-wasm", "3.55.0-build1"))
                implementation(npm("metrolist-sqlite-worker", project.file("sqlite-worker")))
            }
        }
    }

    targets.all {
        compilations.all {
            compileTaskProvider.configure {
                compilerOptions.freeCompilerArgs.add("-Xexpect-actual-classes")
            }
        }
    }
}

compose.resources {
    packageOfResClass = "com.metrolist.shared.generated.resources"
    publicResClass = true
    customDirectory(
        sourceSetName = "commonMain",
        directoryProvider = provider { layout.projectDirectory.dir("../../shared/src/commonMain/composeResources") },
    )
}

dependencies {
    add("kspWasmJs", libs.room.compiler)
}

ksp {
    arg("room.schemaLocation", layout.buildDirectory.dir("room-schemas").get().asFile.path)
}
