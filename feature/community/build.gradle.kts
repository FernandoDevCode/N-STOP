plugins {
    id("stash.android.feature")
}
android {
    namespace = "com.stash.feature.community"

    testOptions {
        unitTests {
            // android.util.Log in ViewModels returns defaults instead of throwing "not mocked".
            isReturnDefaultValues = true
        }
    }
}
dependencies {
    implementation(project(":core:data"))
    implementation(project(":core:common"))
    implementation(project(":core:media"))
    implementation(libs.compose.material.icons.extended)
    implementation(libs.coil.compose)

    testImplementation("junit:junit:4.13.2")
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.truth)
    testImplementation(libs.mockk) // same version core/data uses
}
