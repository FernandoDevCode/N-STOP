plugins {
    id("stash.android.feature")
}
android {
    namespace = "com.stash.feature.settings"

    testOptions {
        unitTests {
            // Return Kotlin defaults from stubbed Android SDK methods so
            // android.util.Log calls in production code don't throw in JVM tests.
            isReturnDefaultValues = true
        }
    }
}
dependencies {
    implementation(project(":core:auth"))
    implementation(project(":core:data"))
    implementation(project(":core:media"))
    implementation(project(":data:lyrics"))
    // For MoveLibraryCoordinator + MoveLibraryState (storage migration UI).
    implementation(project(":data:download"))
    implementation(libs.activity.compose)
    implementation(libs.compose.material.icons.extended)
    // Shared image loader: clear only its temporary bitmap memory/disk caches.
    implementation(libs.coil.compose)
    // For the "Fix wrong-version downloads" backfill trigger in Settings,
    // which enqueues YtLibraryBackfillWorker via WorkManager.
    implementation(libs.work.runtime.ktx)
    // For LoudnessFirstRunStore — shares the app-wide DataStore<Preferences>
    // with LoudnessStore / LoudnessProgressStore in :core:data and :core:media.
    implementation(libs.datastore.preferences)
    // Link Stash on the web: the QR scanner. CameraX + ZXing core, no Google Play services (spec 2026-10-10 link-sync §1).
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.zxing.core)

    testImplementation("junit:junit:4.13.2")
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.truth)
    testImplementation(libs.mockk)
}
