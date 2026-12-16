/* Metadata-only search in the Web Player's own origin. No playback, licence or
 * credential export. Use only search templates actually issued by the page.
 * The Top operation is experimental: absent or unsupported responses do not
 * generate a synthetic "best match". */
(() => {
  "use strict";
  if (location.origin !== "https://open.spotify.com" || window.SonoraCatalog) return;
  const endpoint = "https://api-partner.spotify.com/pathfinder/v2/query";
  const kinds = {
    track: ["searchTracks", "tracksV2", "tracks"],
    artist: ["searchArtists", "artists", "artists"],
    album: ["searchAlbums", "albumsV2", "albums"],
  };
  const topOps = ["searchTopResultsList", "searchDesktop"];
  const supported = [...Object.values(kinds).map(k => k[0]), ...topOps];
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
          if (supported.includes(body.operationName) && body.variables && body.extensions &&
              ["searchTerm", "query"].some(key => typeof body.variables[key] === "string")) {
            templates.set(body.operationName, {request:copy, body});
          }
        }).catch(() => {});
      } catch (_) { /* Original page request is never changed. */ }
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
    // The initial URL is the unfiltered search page. Give its own Top request
    // a chance to appear before switching to category pages.
    let deadline = performance.now() + 4000;
    while (active === job && !topOps.some(op => templates.has(op)) && performance.now() < deadline) await wait(100);
    for (const kind of Object.keys(kinds)) {
      const op = kinds[kind][0];
      if (templates.has(op)) continue;
      let clicked = clickCategory(kind);
      deadline = performance.now() + 9000;
      while (active === job && !templates.has(op) && performance.now() < deadline) {
        if (!clicked) clicked = clickCategory(kind);
        await wait(100);
      }
      if (active !== job || !templates.has(op)) return false;
    }
    return true;
  }

  function row(node, kind, position) {
    const wrapper = node.item ?? node;
    const e = wrapper.data ?? wrapper;
    const uri = e.uri ?? wrapper.uri;
    const m = new RegExp("^spotify:" + kind + ":([A-Za-z0-9]{22})$").exec(uri);
    if (!m || (e.id && e.id !== m[1])) throw Error("identity");
    const title = e.name ?? e.profile?.name;
    const artists = (e.artists?.items || []).map(a => a.profile?.name ?? a.data?.profile?.name).filter(Boolean);
    const artistIds = (e.artists?.items || []).map(a => a.uri ?? a.data?.uri)
      .filter(u => /^spotify:artist:[A-Za-z0-9]{22}$/.test(u)).map(u => u.split(":").pop());
    const album = kind === "album" ? e : e.albumOfTrack;
    const durationMs = e.duration?.totalMilliseconds ?? null;
    if (!title || (kind === "track" && (!album?.name || !artists.length || !Number.isInteger(durationMs) || durationMs <= 0))) throw Error("metadata");
    const sources = album?.coverArt?.sources ?? e.visuals?.avatarImage?.sources ?? [];
    const artworkUrl = Array.isArray(sources) ? sources.find(s => typeof s.url === "string" && /^https:\/\/i\.scdn\.co\/image\/[A-Za-z0-9]+$/.test(s.url))?.url ?? null : null;
    // Only identifiers attached to this track in the current search response.
    const recordingCode = kind === "track" ? (e.externalIds?.isrc ?? e.external_ids?.isrc ?? e.isrc) : null;
    const compactCode = typeof recordingCode === "string" ? recordingCode.trim().replace(/-/g, "") : "";
    const isrc = /^[A-Z]{2}[A-Z0-9]{3}[0-9]{7}$/i.test(compactCode) ? compactCode.toUpperCase() : null;
    const rating = e.contentRating?.label;
    const explicit = typeof e.explicit === "boolean" ? e.explicit :
      rating === "EXPLICIT" ? true : ["CLEAN","NOT_EXPLICIT"].includes(rating) ? false : null;
    const releaseType = typeof (album?.type ?? album?.albumType) === "string" ? (album.type ?? album.albumType).toLowerCase() : null;
    return {id:m[1],uri,title,artists,artistIds,album:album?.name ?? null,durationMs,artworkUrl,
      explicit,isrc,releaseType,releaseYear:album?.date?.year ?? null,position};
  }

  function rows(data, kind) {
    if (data.errors?.length) throw Error("graphql");
    const search = data.data?.searchV2 ?? data.data?.search;
    if (kind === "top") {
      const items = search?.topResultsV2?.itemsV2 ?? search?.topResults?.items;
      if (!Array.isArray(items)) throw Error("shape");
      return items.slice(0,20).flatMap((node,index) => {
        const wrapper = node.item ?? node;
        const uri = wrapper.data?.uri ?? wrapper.uri;
        if (typeof uri !== "string") return [];
        const m = /^spotify:(track|artist|album):[A-Za-z0-9]{22}$/.exec(uri);
        if (!m) return [];
        // Preserve the rank even if the lightweight Top wrapper omits details.
        // When complete metadata is available, keep the result even if it is
        // absent from the separately paged category list.
        try { return [row(node,m[1],index)]; }
        catch (_) { return [{uri,position:index}]; }
      });
    }
    const items = search?.[kinds[kind][1]]?.items;
    if (!Array.isArray(items)) throw Error("shape");
    return items.slice(0,10).map((node,index) => row(node,kind,index));
  }

  async function search(term, kind, job) {
    if (Date.now() < embargo) return {kind,error:"rate_limit_gate",retryAfterMs:embargo-Date.now()};
    const op = kind === "top" ? topOps.find(o => templates.has(o)) : kinds[kind][0];
    const template = templates.get(op);
    if (!template) return {kind,error:"template_unavailable"};
    const c = new AbortController();
    job.controllers.push(c);
    const timer = setTimeout(() => c.abort(),8000);
    try {
      const variables = {...template.body.variables};
      for (const key of ["searchTerm","query"]) if (typeof variables[key] === "string") variables[key] = term;
      const body = {...template.body,variables};
      const r = await original(endpoint,{method:"POST",headers:template.request.headers,
        credentials:template.request.credentials,mode:template.request.mode,redirect:"error",
        signal:c.signal,body:JSON.stringify(body)});
      if (!r.ok) {
        if (r.status === 429 || r.status === 503) {
          const value = r.headers.get("Retry-After");
          const delay = value == null ? 3000 : /^\d+$/.test(value) ? Number(value)*1000 : Date.parse(value)-Date.now();
          embargo = Math.max(embargo,Date.now()+(Number.isFinite(delay)?Math.max(0,delay):3000));
        }
        return {kind,status:r.status,error:"http",retryAfterMs:Math.max(0,embargo-Date.now())};
      }
      return {kind,status:r.status,rows:rows(await r.json(),kind)};
    } catch (_) {return {kind,error:"network_or_shape"};}
    finally {clearTimeout(timer);}
  }

  function cancel(token) {
    if (active && active.token === token) {
      const job=active;active=null;job.controllers.forEach(c=>c.abort());
    }
  }

  async function begin(term,token) {
    if(active)cancel(active.token);
    const job={token,controllers:[]};active=job;
    let payload;
    try {
      if(!await prepare(job))payload={token,error:"template_unavailable"};
      else payload={token,results:await Promise.all([...Object.keys(kinds),"top"].map(kind=>search(term,kind,job)))};
    } catch (_) {payload={token,error:"catalog_unavailable"};}
    if(active!==job)return;
    active=null;
    window.SonoraCatalogSink.postMessage(JSON.stringify(payload));
  }
  Object.defineProperty(window,"SonoraCatalog",{value:Object.freeze({begin,cancel}),configurable:false});
})();