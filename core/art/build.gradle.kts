plugins {
    id("stash.android.library")
    id("stash.compose.library")
    alias(libs.plugins.kotlin.serialization)
}
android {
    namespace = "com.stash.core.art"
}
// Keep the desktop gallery, fixtures and Catalog.kt out of the Android build.
val prepareArtSources by tasks.registering(Sync::class) {
    from(rootProject.file("labs/art-lab/src/commonMain/kotlin")) {
        include("nonstop/artlab/features/**", "nonstop/artlab/direction/**",
            "nonstop/artlab/renderer/**", "nonstop/artlab/catalog/Album.kt")
    }
    into(layout.buildDirectory.dir("generated/sonora/art"))
}
android.sourceSets.getByName("main").kotlin.srcDir(prepareArtSources)
dependencies {
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation("junit:junit:4.13.2")
}
