# Sonora — scroll performance audit

Baseline: v234, commit 674baf05973000f95bac712ad168165547897b84. User reports intermittent dropped frames, particularly in the Liked collection while scrolling.

## Confirmed code-level work removed
- LibraryViewModel consumed the full player state before mapping artist images; identity-only distinct flow now feeds the last projection. Progress, pause and queue updates do not rebuild artists.
- Liked source playlists are observed by stable IDs; metadata-only changes do not cancel and reopen track subscriptions. Only search and sort controls affect liked list projection.
- Mineral glow has a bounded 2 MiB shared bitmap cache keyed by silhouette, physical size, density, direction and optical style. Inactive indicators do not rasterize. Same Gaussian profile and crisp core.
- Scrollbar average row extent no longer allocates a temporary list of pairs and a filtered list per draw.
- Mini-player rail animation has a separate drawing layer; glass, artwork, transport and hit regions remain in the existing layout. Per-frame liquid path reused.

These are static audit findings, not measurements of device FPS. Backdrop blur (Haze), image decoding/cache misses and debug build overhead are additional suspects; do not disable visual effects or change signing/build identity without evidence.

## Real-device verification (same phone, same Android refresh rate and thermal conditions)
Use an installed v234 and then candidate preview, same account/liked collection, music playing and paused, warm cover cache. Repeat each 30s scenario at least three times: normal swipe/fling in Liked; scroll with currently playing row entering/leaving the viewport; switch between Library/Home/Search. Use ADB connected over USB (or Wireless debugging).
```
adb shell dumpsys gfxinfo com.stash.app.debug reset
# Perform the 30s scenario, then:
adb shell dumpsys gfxinfo com.stash.app.debug framestats
```
Save outputs per build/scenario. Compare janky frames, frame count, p50/p90/p95/p99 and slow UI/bitmap/swap counters. Use refresh rate's frame budget (60 Hz = 16.67 ms; 120 Hz = 8.33 ms); prefer FrameTimeline in Perfetto when attribution between UI, RenderThread and GPU is needed. A lower jank percentage with no visual/functional regression is the acceptance criterion; CI/Robolectric screenshots alone cannot prove it.
