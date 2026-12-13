plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.kotlin.ksp) apply false
}

val depsDir = layout.projectDirectory.dir(".deps")
extra["depsDir"] = depsDir.asFile

gradle.taskGraph.whenReady {
    check(depsDir.dir("innertubex").asFile.isDirectory) {
        "Missing web/.deps. Run web/scripts/fetch-deps.sh first."
    }
}
