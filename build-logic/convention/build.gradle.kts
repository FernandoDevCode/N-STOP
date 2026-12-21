plugins {
    `java-gradle-plugin`
    kotlin("jvm") version embeddedKotlinVersion
}

dependencies {
    compileOnly(gradleKotlinDsl())
    compileOnly(libs.plugins.android.library.toDep())
}

fun Provider<PluginDependency>.toDep() = map {
    "${it.pluginId}:${it.pluginId}.gradle.plugin:${it.version}"
}

gradlePlugin {
    plugins {
        register("androidLibrary") {
            id = "stash.android.library"
            implementationClass = "AndroidLibraryConventionPlugin"
        }
        register("androidFeature") {
            id = "stash.android.feature"
            implementationClass = "AndroidFeatureConventionPlugin"
        }
        register("composeLibrary") {
            id = "stash.compose.library"
            implementationClass = "ComposeConventionPlugin"
        }
    }
}
