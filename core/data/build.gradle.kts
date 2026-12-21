plugins {
    id("stash.android.library")
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
}
android {
    namespace = "com.stash.core.data"

    // MigrationTestHelper reads schema JSONs from test assets so
    // runMigrationsAndValidate can compare the migrated DB to the target
    // schema. Without this, `helper.runMigrationsAndValidate(..., 19, ...)`
    // throws FileNotFoundException for "19.json".
    sourceSets["test"].assets.srcDir("$projectDir/schemas")

    testOptions {
        unitTests {
            // Return Kotlin defaults (Unit) from stubbed Android SDK methods —
            // needed so android.util.Log.d calls inside production code don't
            // throw "not mocked" in JVM unit tests.
            isReturnDefaultValues = true
            // Robolectric needs the merged AGP resources to boot its
            // Android runtime shim during JVM unit tests.
            isIncludeAndroidResources = true
        }
    }
}
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
    arg("room.generateKotlin", "true")
}
dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:common"))
    implementation(project(":core:auth"))
    implementation(project(":data:spotify"))
    implementation(project(":data:ytmusic"))
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.datastore.preferences)
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
    implementation(libs.work.runtime.ktx)
    implementation(libs.hilt.work)
    ksp(libs.hilt.work.compiler)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    // DocumentFile: SAF-aware deletion of tracks stored on external SD card /
    // USB-OTG via the user's ACTION_OPEN_DOCUMENT_TREE grant. See the
    // deleteTrackFile helper in MusicRepositoryImpl.
    implementation(libs.androidx.documentfile)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.room.testing)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.work.testing)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.mockito.core)
    testImplementation(libs.mockito.kotlin)
    testImplementation(libs.mockk)
    // ListenBrainzApiClientTest asserts the wire payload — listened_at in seconds
    // rather than millis, and listen_type single vs import. Both are accepted
    // silently when wrong, so they need an HTTP-level test, not a mocked client.
    testImplementation(libs.mockwebserver)

    // SyncCryptoAndroidTest: sync-v1's P-256 ECDH and AES-GCM on the device's own providers (Conscrypt, Android Keystore).
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
