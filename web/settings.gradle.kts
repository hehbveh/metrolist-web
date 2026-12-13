// Standalone Gradle build for the browser (Kotlin/Wasm) version of Metrolist.
// It compiles shared/src/commonMain from the main project so Android, desktop and iOS builds stay untouched.
// Run ./scripts/fetch-deps.sh once before the first build.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "metrolist-web"

include(":quackjs", ":innertubex", ":glyphmind", ":swipe", ":app")
project(":quackjs").projectDir = file("libs/quackjs")
project(":innertubex").projectDir = file("libs/innertubex")
project(":glyphmind").projectDir = file("libs/glyphmind")
project(":swipe").projectDir = file("libs/swipe")
