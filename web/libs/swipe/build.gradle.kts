import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

val depsDir = rootProject.extra["depsDir"] as File

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs { browser() }
    sourceSets {
        commonMain {
            kotlin.srcDir(depsDir.resolve("swipe/library/src/commonMain/kotlin"))
            dependencies {
                implementation(libs.runtime)
                implementation(libs.foundation)
            }
        }
    }
}
