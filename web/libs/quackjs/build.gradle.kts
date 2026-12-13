import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

val depsDir = rootProject.extra["depsDir"] as File

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs { browser() }
    sourceSets {
        commonMain {
            kotlin.srcDir(depsDir.resolve("quackjs/src/commonMain/kotlin"))
        }
    }
}
