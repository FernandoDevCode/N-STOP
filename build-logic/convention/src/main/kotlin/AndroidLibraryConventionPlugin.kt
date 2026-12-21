import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.api.artifacts.VersionCatalogsExtension

class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.library")
            val versions = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

            extensions.configure<LibraryExtension> {
                compileSdk {
                    version = release(versions.findVersion("compileSdk").get().requiredVersion.toInt()) {
                        minorApiLevel = versions.findVersion("compileSdkMinor").get().requiredVersion.toInt()
                    }
                }

                // Use the app's runtime target for library tests, independently of compileSdk.
                testOptions.targetSdk = versions.findVersion("targetSdk").get().requiredVersion.toInt()
                defaultConfig {
                    minSdk = versions.findVersion("minSdk").get().requiredVersion.toInt()
                    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
                    // Some modules have no consumer rules. AGP 9 rejects missing inputs.
                    val rules = target.layout.projectDirectory.file("consumer-rules.pro").asFile
                    if (rules.isFile) {
                        consumerProguardFiles(rules)
                    }
                }

                compileOptions {
                    sourceCompatibility = org.gradle.api.JavaVersion.VERSION_17
                    targetCompatibility = org.gradle.api.JavaVersion.VERSION_17
                }
            }
        }
    }
}
