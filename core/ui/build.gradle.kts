plugins {
    id("stash.android.library")
    id("stash.compose.library")
}
android {
    namespace = "com.stash.core.ui"
}
dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:common"))
    implementation(libs.core.ktx)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.compose.animation)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.haze)
    implementation(libs.glass.blur)

    // SelectionState unit tests run on the JVM. The Compose BOM is only on the
    // main classpath (added by stash.compose.library), so re-apply it here to
    // version-align compose-runtime + runtime-saveable on the test classpath.
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
    // ArtSizeInterceptorTest builds real Coil ImageRequests, which need a (mocked) Context.
    testImplementation(libs.mockk)
    testImplementation(libs.compose.runtime)
    testImplementation(libs.compose.runtime.saveable)
}
