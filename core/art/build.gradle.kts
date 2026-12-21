plugins {
    id("stash.android.library")
    id("stash.compose.library")
    alias(libs.plugins.kotlin.serialization)
}
android {
    namespace = "com.stash.core.art"
}
// Keep the desktop gallery, fixtures and Catalog.kt out of the Android build.
abstract class PrepareArtSources : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val input: DirectoryProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @get:Inject abstract val files: FileSystemOperations

    @TaskAction fun prepare() {
        files.sync {
            from(input) {
                include("nonstop/artlab/features/**", "nonstop/artlab/direction/**",
                    "nonstop/artlab/renderer/**", "nonstop/artlab/catalog/Album.kt")
            }
            into(output)
        }
    }
}

androidComponents.onVariants { variant ->
    val prepare = tasks.register<PrepareArtSources>("prepare${variant.name.replaceFirstChar { it.uppercase() }}ArtSources") {
        input.set(rootProject.layout.projectDirectory.dir("labs/art-lab/src/commonMain/kotlin"))
    }
    variant.sources.kotlin?.addGeneratedSourceDirectory(prepare, PrepareArtSources::output)
}
dependencies {
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation("junit:junit:4.13.2")
}
