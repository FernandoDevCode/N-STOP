#!/usr/bin/env python3
"""CI gate: prevent user-visible legacy branding and excluded Sonora music sources.

This deliberately does NOT rename com.stash namespaces, database fields, old
encrypted preferences, legacy App Links or mandatory GPL attribution.
"""
from __future__ import annotations

from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
LEGACY = re.compile(
    r"\bStash\b|NØNSTOP|NØSTOP|\bQobuz\b|\bLast\.fm\b|\bListenBrainz\b|"
    r"\bApple Music\b|rawna?ldclark|ko-fi\.com/rawnald|play\.stashfm\.app",
    re.IGNORECASE,
)
DISPLAY_CALL = re.compile(
    r'\b(?:Text|SourceEmptyHint|setContentTitle|setContentText)\s*\(\s*'
    r'(?:text\s*=\s*)?"([^"]+)"', re.MULTILINE,
)
DISPLAY_PROP = re.compile(
    r'\b(?:serviceName|label|contentDescription|title)\s*=\s*"([^"]+)"',
    re.MULTILINE,
)
VIOLATIONS: list[str] = []

def fail(path: Path, location: str, display: str) -> None:
    VIOLATIONS.append(f"{path.relative_to(ROOT)}:{location}: {display[:140]}")

# Scan text values, not resource *keys*. Historical IDs must stay stable.
for xml in ROOT.glob("**/src/main/res/values*/strings.xml"):
    try:
        tree = ET.parse(xml)
    except ET.ParseError as exc:
        fail(xml, "xml", f"Malformed resources: {exc}")
        continue
    for node in tree.getroot():
        if node.tag not in ("string", "plurals", "string-array"):
            continue
        value = "".join(node.itertext())
        match = LEGACY.search(value)
        if match:
            fail(xml, node.get("name", "?"), match.group(0))

# Scan literal UI-facing strings; comments, persisted field names and package
# names are intentionally ignored. Broader visual QA remains mandatory.
roots = [ROOT / "app/src/main/kotlin", ROOT / "core/ui/src/main/kotlin"]
roots += list((ROOT / "feature").glob("*/src/main/kotlin"))
for base in roots:
    if not base.is_dir():
        continue
    for source in base.rglob("*.kt"):
        contents = source.read_text(encoding="utf-8")
        for pattern in (DISPLAY_CALL, DISPLAY_PROP):
            for match in pattern.finditer(contents):
                found = LEGACY.search(match.group(1))
                if found:
                    line = contents.count("\n", 0, match.start()) + 1
                    fail(source, str(line), match.group(1))

# Every download entry point must use the approved audio routes. Keep the legacy
# file reader available while blocking a resolver reintroduced through DI or a helper.
download_root = ROOT / "data/download/src/main/kotlin/com/stash/data/download"
for route in (
    download_root / "DownloadManager.kt",
    download_root / "search/SearchDownloadCoordinator.kt",
    download_root / "files/SwapCoordinator.kt",
    ROOT / "feature/sync/src/main/kotlin/com/stash/feature/sync/FailedMatchesViewModel.kt",
):
    if not route.exists():
        VIOLATIONS.append(f"{route.name}: download route could not be inspected")
        continue
    body = route.read_text(encoding="utf-8")
    if re.search(r"(?i)jiosaavn(?:resolver|client)|tryjiosaavndownload|saavncdn[.]com", body):
        VIOLATIONS.append(f"{route.name}: excluded music provider in download route")
    if route.name == "DownloadManager.kt" and re.search(r"HybridSearchExecutor|AlbumMatchExecutor|MatchScorer|resolveUrl[(]", body):
        VIOLATIONS.append(f"{route.name}: unverified candidate selection in the download queue")
    if route.name == "SearchDownloadCoordinator.kt" and re.search(r"find(?:SameSong|Reusable)ByWords", body):
        VIOLATIONS.append(f"{route.name}: a selected video may be replaced by a text match")
    if route.name == "FailedMatchesViewModel.kt" and re.search(r"downloadExecutor[.]download|downloadQueueDao[.]updateStatus", body):
        VIOLATIONS.append(f"{route.name}: manual approval bypasses the download queue")

# Guard against accidentally retaining user-selectable excluded sources.
stream = (ROOT / "core/media/src/main/kotlin/com/stash/core/media/streaming/StreamSourceRegistry.kt").read_text(encoding="utf-8")
# Streaming now dispatches directly. Constructor-only compatibility parameters
# must never be invoked, handed to a roster, or passed to a fallback.
active_stream = stream.partition("suspend fun resolve(")[2]
calls = set(re.findall(r"\b(\w+)\s*\.\s*(?:resolve|renew|access)\s*\(", active_stream))
if calls != {"youtube"} or re.search(r"\b(?:kennyy|qobuz|qbdlx|jiosaavn)\b", active_stream, re.I):
    VIOLATIONS.append(f"StreamSourceRegistry: expected YouTube-only dispatch, got {sorted(calls)!r}")
lossless = (ROOT / "data/download/src/main/kotlin/com/stash/data/download/lossless/LosslessSourceRegistry.kt").read_text(encoding="utf-8")
if not re.search(r"private suspend fun chain\(\): List<LosslessSource>\s*=\s*emptyList\(\)", lossless):
    VIOLATIONS.append("LosslessSourceRegistry: excluded music providers may be reachable")
home = (ROOT / "feature/home/src/main/kotlin/com/stash/feature/home/HomeViewModel.kt").read_text(encoding="utf-8")
begin = home.find("private val discoveryFlow:")
finish = home.find("/** Select a genre chip", begin)
if begin < 0 or finish < begin or re.search(r"homeDiscoveryRepository\.", home[begin:finish]):
    VIOLATIONS.append("HomeViewModel: excluded Qobuz discovery fetch is reachable")
gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
if 'buildConfigField("Boolean", "WEB_LINK_ENABLED", "true")' in gradle:
    VIOLATIONS.append("app/build.gradle.kts: unsupported external Stash web sync is enabled")

# Excluded music catalogs must also be unreachable from artist/album flows,
# background discovery, and restored strict-lossless download preferences.
weekly = (ROOT / "feature/home/src/main/kotlin/com/stash/feature/home/SonoraWeeklyDiscoveryEngine.kt").read_text(encoding="utf-8")
if re.search(r"lastfm\s*\.\s*get(?:TagTopTracks|ArtistTopTags)", weekly):
    VIOLATIONS.append("SonoraWeeklyDiscoveryEngine: active Last.fm catalog request")
discography = (ROOT / "data/download/src/main/kotlin/com/stash/data/download/lossless/qbdlx/QobuzDiscographyProvider.kt").read_text(encoding="utf-8")
active_merge = discography.split("override suspend fun mergeInto(", 1)[-1].split("private fun unchanged(", 1)[0]
if "apiClient." in active_merge:
    VIOLATIONS.append("QobuzDiscographyProvider: restored artist route may query Qobuz")
album_cache = (ROOT / "core/data/src/main/kotlin/com/stash/core/data/cache/AlbumCache.kt").read_text(encoding="utf-8")
if re.search(r"AlbumSource\.QOBUZ(?:_PLAYLIST)?\s*->\s*qobuzFetcher\.", album_cache):
    VIOLATIONS.append("AlbumCache: restored Qobuz album route may call excluded provider")
prefs = (ROOT / "data/download/src/main/kotlin/com/stash/data/download/lossless/LosslessSourcePreferences.kt").read_text(encoding="utf-8")
if "val enabled: Flow<Boolean> = kotlinx.coroutines.flow.flowOf(false)" not in prefs:
    VIOLATIONS.append("LosslessSourcePreferences: old strict-FLAC flag may block downloads")
if "val youtubeFallbackEnabled: Flow<Boolean> = kotlinx.coroutines.flow.flowOf(true)" not in prefs:
    VIOLATIONS.append("LosslessSourcePreferences: YouTube fallback can be disabled by a stale flag")
if "https://stash-tipjar.rawnaldclark.workers.dev" in gradle:
    VIOLATIONS.append("app/build.gradle.kts: obsolete supporter server remains configured")

if VIOLATIONS:
    print("SONORA IDENTITY GATE FAILED:")
    for item in sorted(set(VIOLATIONS)):
        print(f"  - {item}")
    sys.exit(1)
print("Sonora identity gate passed: visible strings and excluded source routing checked.")
