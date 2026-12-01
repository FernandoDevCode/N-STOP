/* Port of the validated Android catalog PoC. Credentials stay inside Spotify's own origin.
 * Observe only search operation templates issued by the page, never playback/license requests.
 * Do not alter ads, account access, or DRM. Only sanitized catalog results cross to Android.
 */
(() => {
  "use strict";
  if (location.origin !== "https://open.spotify.com" || window.SonoraCatalog) return;
  const endpoint = "https://api-partner.spotify.com/pathfinder/v2/query";
  const kinds = {
    track: ["searchTracks", "tracksV2", "tracks"],
    artist: ["searchArtists", "artists", "artists"],
    album: ["searchAlbums", "albumsV2", "albums"],
  };
  const supported = Object.values(kinds).map(k => k[0]);
  const original = window.fetch.bind(window);
  const templates = new Map();
  let active = null;
  let embargo = 0;
  const wait = ms => new Promise(resolve => setTimeout(resolve, ms));

  window.fetch = function (input, init) {
    const url = input instanceof Request ? input.url : String(input);
    if (url === endpoint) {
      try {
        const copy = new Request(input instanceof Request ? input.clone() : input, init);
        if (copy.method === "POST") copy.text().then(raw => {
          const body = JSON.parse(raw);
          if (supported.includes(body.operationName) && body.variables && body.extensions) {
            templates.set(body.operationName, {request: copy, body});
          }
        }).catch(() => {});
      } catch (_) { /* Site's own request remains untouched. */ }
    }
    return original(input, init);
  };

  function clickCategory(kind) {
    const suffix = "/" + kinds[kind][2];
    const link = Array.from(document.querySelectorAll("a[href]")).find(a => {
      const u = new URL(a.href, location.href);
      return u.origin === location.origin && /^\/(?:intl-[^/]+\/)?search\//.test(u.pathname) && u.pathname.endsWith(suffix);
    });
    if (!link) return false;
    link.click();
    return true;
  }

  async function prepare(job) {
    for (const kind of Object.keys(kinds)) {
      const op = kinds[kind][0];
      if (templates.has(op)) continue;
      let clicked = clickCategory(kind);
      const deadline = performance.now() + 9000;
      while (active === job && !templates.has(op) && performance.now() < deadline) {
        if (!clicked) clicked = clickCategory(kind);
        await wait(100);
      }
      if (active !== job || !templates.has(op)) return false;
    }
    return true;
  }

  function rows(data, kind) {
    if (data.errors?.length) throw Error("graphql");
    const items = data.data.searchV2[kinds[kind][1]].items;
    if (!Array.isArray(items)) throw Error("shape");
    return items.slice(0, 10).map((node, index) => {
      const e = (node.item ?? node).data;
      const m = new RegExp("^spotify:" + kind + ":([A-Za-z0-9]{22})$").exec(e.uri);
      if (!m || (e.id && e.id !== m[1])) throw Error("identity");
      const title = e.name ?? e.profile?.name;
      const artists = (e.artists?.items || []).map(a => a.profile?.name ?? a.data?.profile?.name).filter(Boolean);
      const album = e.albumOfTrack?.name ?? null;
      const durationMs = e.duration?.totalMilliseconds ?? null;
      if (!title || (kind === "track" && (!album || !artists.length || !Number.isInteger(durationMs)))) throw Error("metadata");
      const sources = e.albumOfTrack?.coverArt?.sources ?? e.coverArt?.sources ?? e.visuals?.avatarImage?.sources ?? [];
      const artworkUrl = Array.isArray(sources) ? sources.find(s => typeof s.url === "string" && /^https:\/\/i\.scdn\.co\/image\/[A-Za-z0-9]+$/.test(s.url))?.url ?? null : null;
      return {id:m[1], uri:e.uri, title, artists, album, durationMs, artworkUrl, position:index+1};
    });
  }

  async function search(term, kind, job) {
    if (Date.now() < embargo) return {kind, error:"rate_limit_gate", retryAfterMs:embargo-Date.now()};
    const template = templates.get(kinds[kind][0]);
    if (!template) return {kind, error:"template_unavailable"};
    const c = new AbortController();
    job.controllers.push(c);
    const timer = setTimeout(() => c.abort(), 8000);
    try {
      const body = {...template.body, variables:{...template.body.variables, searchTerm:term}};
      const r = await original(endpoint, {method:"POST", headers:template.request.headers,
        credentials:template.request.credentials, mode:template.request.mode, redirect:"error",
        signal:c.signal, body:JSON.stringify(body)});
      if (!r.ok) {
        if (r.status === 429 || r.status === 503) {
          const value = r.headers.get("Retry-After");
          const delay = value == null ? 3000 : /^\d+$/.test(value) ? Number(value)*1000 : Date.parse(value)-Date.now();
          embargo = Math.max(embargo, Date.now() + (Number.isFinite(delay) ? Math.max(0,delay) : 3000));
        }
        return {kind,status:r.status,error:"http",retryAfterMs:Math.max(0,embargo-Date.now())};
      }
      return {kind,status:r.status,rows:rows(await r.json(),kind)};
    } catch (_) {
      return {kind,error:"network_or_shape"};
    } finally { clearTimeout(timer); }
  }

  function cancel(token) {
    if (active && active.token === token) {
      const job = active;
      active = null;
      job.controllers.forEach(c => c.abort());
    }
  }

  async function begin(term, token) {
    if (active) cancel(active.token);
    const job = {token,controllers:[]};
    active = job;
    let payload;
    try {
      if (!await prepare(job)) payload = {token,error:"template_unavailable"};
      else payload = {token,results:await Promise.all(Object.keys(kinds).map(kind => search(term,kind,job)))};
    } catch (_) { payload = {token,error:"catalog_unavailable"}; }
    if (active !== job) return;
    active = null;
    window.SonoraCatalogSink.postMessage(JSON.stringify(payload));
  }
  Object.defineProperty(window, "SonoraCatalog", {value:Object.freeze({begin,cancel}),configurable:false});
})();
