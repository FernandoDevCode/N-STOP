"""Prepare an embedded Android library in a disposable tree. Keep the pinned source read-only."""
from pathlib import Path
import shutil
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
target = Path(sys.argv[1]).resolve()
subprocess.run([sys.executable, root / 'backend/metrolist/prepare.py', target], check=True)
android = target / 'androidApp'
main = android / 'src/main'
code = main / 'kotlin/com/metrolist/android/App.kt'
code.write_text(code.read_text().replace('class App :\n', 'open class App :\n')
    .replace('listOf(MusicService::class.java, DownloadService::class.java)', 'listOf(MusicService::class.java)')
    .replace('IconUtils.syncWithPreference(this@App)', 'Unit'))
service = main / "kotlin/com/metrolist/android/playback/MusicService.kt"
service.write_text(service.read_text()
    .replace('Intent(this, MainActivity::class.java)', 'Intent().setClassName(this, "com.stash.app.MainActivity")')
    .replace('Intent(this@MusicService, MainActivity::class.java)', 'Intent().setClassName(this@MusicService, "com.stash.app.MainActivity")'))
# Sonora already owns these UI model classes. Only native Metrolist types cross the library boundary.
bridge = main / 'kotlin/com/sonora/music'
shutil.rmtree(bridge)
bridge.mkdir(parents=True)
music = (root / 'backend/metrolist/SonoraMusic.kt').read_text()
music = music[:music.index('    suspend fun results(')] + music[music.index('    suspend fun album('):]
(bridge / 'SonoraMusic.kt').write_text(music)
shutil.copyfile(root / "backend/host/LibraryAccess.kt", bridge / "LibraryAccess.kt")
# The host owns launcher, account screens, intents and media buttons. No second launcher.
(main / 'AndroidManifest.xml').write_text("""<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE"/>
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK"/>
    <application>
        <service android:name="com.metrolist.android.playback.MusicService"
            android:exported="false" android:foregroundServiceType="mediaPlayback" />
        <service android:name="com.metrolist.shared.youtube.playback.PoTokenService"
            android:exported="false" android:process=":potoken" />
    </application>
</manifest>
""")
build = android / 'build.gradle.kts'
s = build.read_text()
header = s[:s.index('sentry {')].replace('libs.plugins.android.application', 'libs.plugins.android.library').replace('    alias(libs.plugins.sentry.android)\n', '')
strings = s[s.index('val generateAndroidStrings ='):s.index('val composeStringsResource =')]
deps = s[s.index('dependencies {'):s.index('    if (includeCrashReporting) {', s.index('dependencies {'))]
deps = deps.replace('implementation(project(":shared"))', 'api(project(":shared"))').replace('implementation(libs.coil)', 'api(libs.coil)')
build.write_text(header + """
group = "com.sonora.native"
version = "1"
android {
    namespace = "com.metrolist.android"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        minSdk = 24
        buildConfigField("Long", "DISCORD_APP_ID", "1447278780795064401L")
        buildConfigField("Boolean", "UPDATER_ENABLED", "false")
        buildConfigField("String", "BUNDLED_LANGUAGE_TAGS", "\\"${bundledLanguageTags.joinToString(",")}\\"")
        buildConfigField("String", "APPLICATION_ID", "\\"com.stash.app\\"")
        buildConfigField("String", "VERSION_NAME", "\\"$appVersion\\"")
        buildConfigField("int", "VERSION_CODE", "157")
        buildConfigField("String", "FLAVOR", "\\"foss\\"")
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    sourceSets.getByName("release").kotlin.directories += "src/debug/kotlin"
}
""" + strings + """
androidComponents {
    onVariants { variant ->
        variant.sources.res?.addGeneratedSourceDirectory(generateAndroidStrings, GenerateAndroidStringsTask::outputDirectory)
    }
}
""" + deps + """
    coreLibraryDesugaring(libs.desugaring)
}
""")
