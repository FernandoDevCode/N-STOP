pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven {
            url = uri("https://jitpack.io")
            content {
                includeGroup("com.github.MetrolistGroup.innertubex")
                includeGroup("com.github.MetrolistGroup.quackjs")
                includeGroup("com.github.nyxiereal.glyphmind")
            }
        }
    }
}

rootProject.name = "Stash"

include(":app")

include(":core:ui")
include(":core:model")
include(":core:common")
include(":core:data")
include(":core:media")
include(":core:auth")
include(":core:network")

include(":data:spotify")
include(":data:ytmusic")
include(":data:download")
include(":data:lyrics")

include(":feature:home")
include(":feature:library")
include(":feature:nowplaying")
include(":feature:sync")
include(":feature:settings")
include(":feature:search")
include(":feature:community")

include(":core:art")

val embeddedMusic = providers.gradleProperty("metrolistDir").orNull ?: "build/embeddedMusic-1b07c03f9"
if (!file("$embeddedMusic/androidApp/build.gradle.kts").isFile) {
    providers.exec {
        commandLine("python3", "backend/host/stage.py", file(embeddedMusic).absolutePath)
    }.result.get().assertNormalExitValue()
}
includeBuild(embeddedMusic) {
    dependencySubstitution {
        substitute(module("com.sonora.native:androidApp")).using(project(":androidApp"))
    }
}
