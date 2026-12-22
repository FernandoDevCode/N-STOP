"""Build the Android backend in a disposable checkout, never inside the pinned submodule."""
import pathlib
import shutil
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
SOURCE = ROOT / "vendor/Metrolist"
TARGET = pathlib.Path(sys.argv[1]).resolve()
PIN = "1b07c03f977f7dbe761405c633a81a8a0d749486"
if TARGET.exists():
    raise SystemExit("Choose a new staging directory")
if subprocess.check_output(["git", "-C", SOURCE, "rev-parse", "HEAD"], text=True).strip() != PIN:
    raise SystemExit("Initialize the pinned Metrolist submodule before building")
subprocess.run(["git", "clone", "--local", "--no-checkout", SOURCE, TARGET], check=True)
subprocess.run(["git", "-C", TARGET, "checkout", "--detach", PIN], check=True)
for sub in ("metroproto", "opusDecoder/src/main/jni/libopus"):
    revision = subprocess.check_output(["git", "-C", SOURCE, "rev-parse", f"HEAD:{sub}"], text=True).strip()
    if subprocess.check_output(["git", "-C", SOURCE / sub, "rev-parse", "HEAD"], text=True).strip() != revision:
        raise SystemExit(f"Initialize recursive submodule {sub}")
    subprocess.run(["git", "clone", "--local", "--no-checkout", SOURCE / sub, TARGET / sub], check=True)
    subprocess.run(["git", "-C", TARGET / sub, "checkout", "--detach", revision], check=True)
src = TARGET / "androidApp/src"
app = src / "main/kotlin/com/metrolist/android/App.kt"
code = app.read_text()
# The library importer belongs to the host. Never restore a playback account,
# mark consent as given, or depend on a Metrolist onboarding screen.
for old, new in [
    ("import com.metrolist.shared.auth.AuthManager\n", ""),
    ("AuthManager().restorePersistedSession()", 'GlobalYouTube.updateSession(null, null, null, "0", false)'),
    ("setPlaybackServicesEnabled(onboardingManager.isComplete)", "setPlaybackServicesEnabled(true)"),
]:
    if code.count(old) != 1:
        raise SystemExit("Unexpected upstream startup implementation")
    code = code.replace(old, new)
app.write_text(code)
for variant, name in [("main", "SonoraMusic.kt"), ("test", "SonoraMusicTest.kt")]:
    directory = src / variant / "kotlin/com/sonora/music"
    directory.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(ROOT / "backend/metrolist" / name, directory / name)
# Reuse the Sonora presentation contract, never the old search or player implementation.
ui = ROOT / "feature/search/src/main/kotlin/com/stash/feature/search/contract/SearchContractModels.kt"
shutil.copyfile(ui, src / "main/kotlin/com/sonora/music/SearchContractModels.kt")
shutil.copyfile(ROOT / "feature/search/src/main/kotlin/com/stash/feature/search/MusicSearchRows.kt", src / "main/kotlin/com/sonora/music/MusicSearchRows.kt")
model = ROOT / "core/model/src/main/kotlin/com/stash/core/model"
for ui_type in ("PlayerState", "Track", "MusicSource", "PlaybackSource"):
    shutil.copyfile(model / (ui_type + ".kt"), src / "main/kotlin/com/sonora/music" / (ui_type + ".kt"))
shutil.copyfile(ROOT / "core/media/src/main/kotlin/com/stash/core/media/VisibleQueue.kt", src / "main/kotlin/com/sonora/music/VisibleQueue.kt")

# Debug only. Report the native failure category without session, URL or song data.
reporter = src / "debug/kotlin/com/metrolist/android/playback/PlaybackErrorReporter.kt"
debug = reporter.read_text()
stub = "context: PlaybackErrorContext,\n    ) = Unit"
if debug.count(stub) != 1:
    raise SystemExit("Unexpected debug playback reporter")
reporter.write_text(debug.replace(stub, """context: PlaybackErrorContext,
    ) {
        val failure = generateSequence(error) { it.cause }.take(12)
            .filterIsInstance<com.metrolist.innertubex.extraction.StreamResolveException>()
            .firstOrNull()
        failure?.diagnostics?.attempts?.forEach { attempt ->
            val outcome = attempt.outcome
            val category = when {
                outcome.startsWith("playability:") -> when (outcome.substringAfter(':').substringBefore(':').uppercase()) {
                    "LOGIN_REQUIRED" -> "LOGIN_REQUIRED"
                    "UNPLAYABLE" -> "UNPLAYABLE"
                    "AGE_CHECK_REQUIRED" -> "AGE_CHECK_REQUIRED"
                    "ERROR" -> "ERROR"
                    else -> "PLAYABILITY"
                }
                outcome == "playable_response" -> "PLAYABLE"
                outcome == "po_token_unavailable" -> "TOKEN_UNAVAILABLE"
                outcome.startsWith("request:") -> "REQUEST"
                outcome.startsWith("transport:") -> "TRANSPORT"
                else -> "OTHER"
            }
            android.util.Log.i("GuestAudio", "ATTEMPT_" + category)
        }
        android.util.Log.i("GuestAudio", "NATIVE_REASON_" + (failure?.reason?.name ?: "OTHER"))
    }"""))
