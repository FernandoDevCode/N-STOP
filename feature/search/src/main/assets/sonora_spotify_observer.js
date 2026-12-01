/* Passive browser media telemetry. No media data, URLs, account data, or ad decisions.
 * Attach listeners to real HTMLMediaElements, including ones created off-DOM.
 * Never call play/pause/seek on behalf of the observer.
 */
(() => {
  "use strict";
  if (location.origin !== "https://open.spotify.com" || window.__sonoraMediaObserved) return;
  window.__sonoraMediaObserved = true;
  const seen = new WeakSet();
  const progressAt = new WeakMap();
  const events = ["playing","pause","waiting","stalled","ended","error","seeking","seeked","timeupdate"];
  const millis = n => Number.isFinite(n) && n >= 0 ? Math.min(86400000,Math.round(n*1000)) : -1;
  function send(event,media) {
    try {
      const payload = {event,positionMs:media ? millis(media.currentTime) : -1,
        durationMs:media ? millis(media.duration) : -1};
      window.SonoraPlaybackSink.postMessage(JSON.stringify(payload));
    } catch (_) { /* No impact on playback. */ }
  }
  function attach(media) {
    if (!(media instanceof HTMLMediaElement) || seen.has(media)) return;
    seen.add(media);
    for (const event of events) media.addEventListener(event, () => {
      if (event === "timeupdate") {
        if (media.paused || media.ended) return;
        const now = performance.now();
        if (now - (progressAt.get(media) ?? -20000) < 10000) return;
        progressAt.set(media,now);
        send("progress",media);
      } else send(event,media);
    });
  }
  const originalPlay = HTMLMediaElement.prototype.play;
  try {
    HTMLMediaElement.prototype.play = function(...args) {
      try { attach(this); } catch (_) {}
      return Reflect.apply(originalPlay,this,args);
    };
  } catch (_) { /* Document listeners remain available if the prototype is locked. */ }
  document.addEventListener("play",e => { try { attach(e.target); } catch (_) {} },true);
  window.addEventListener("online",() => send("online"));
  window.addEventListener("offline",() => send("offline"));
  document.addEventListener("visibilitychange",() => send(document.hidden?"hidden":"visible"));
})();
