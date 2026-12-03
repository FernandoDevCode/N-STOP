/* Live metadata-only smoke check. Uses the same asset as the Android catalog.
 * Never logs auth headers, request bodies, cookies, media URLs or raw responses.
 * No login or playback. A blocked browser / unrecognized schema fails the check.
 */
const { chromium } = require("playwright");
const fs = require("node:fs");
const assert = require("node:assert/strict");
const path = require("node:path");
const asset = fs.readFileSync(path.join(__dirname, "../feature/search/src/main/assets/sonora_spotify_catalog.js"), "utf8");
const endpoint = "https://api-partner.spotify.com/pathfinder/v2/query";
const cases = ["chop suey", "plastic love", "pink floyd", "toxicity", "joão gilberto", "プラスティック・ラブ"];
const uriPattern = /^spotify:(track|artist|album):[A-Za-z0-9]{22}$/;
function topList(body) {
  const search = body?.data?.searchV2 ?? body?.data?.search;
  const rows = search?.topResultsV2?.itemsV2 ?? search?.topResults?.items;
  if (!Array.isArray(rows)) return null;
  return rows.flatMap((node, position) => {
    const wrapper = node.item ?? node;
    const uri = wrapper.data?.uri ?? wrapper.uri;
    return typeof uri === "string" && uriPattern.test(uri) ? [{ uri, position }] : [];
  });
}
(async () => {
  const browser = await chromium.launch({ channel: "chrome", headless: true });
  const results = [];
  try {
    const context = await browser.newContext({ locale: "pt-BR", viewport: { width: 1280, height: 800 } });
    for (const query of cases) {
      const started = Date.now();
      const page = await context.newPage();
      let providerTop = null;
      let observedResponse = false;
      try {
        // Observe successful metadata responses only, never save their bodies.
        page.on("response", async response => {
          if (response.url() !== endpoint || !response.ok()) return;
          try {
            const body = response.request().postDataJSON();
            if (!["searchTopResultsList", "searchDesktop"].includes(body.operationName)) return;
            if ((body.variables?.searchTerm ?? body.variables?.query) !== query) return;
            const rank = topList(await response.json());
            if (rank !== null && rank.length > 0 && !observedResponse) {
              observedResponse = true;
              providerTop = rank;
            }
          } catch (_) { /* An unrecognized response is not evidence. */ }
        });
        await page.addInitScript(() => {
          window.__sonoraSmokeResult = null;
          window.SonoraCatalogSink = { postMessage: raw => { window.__sonoraSmokeResult = JSON.parse(raw); } };
        });
        await page.addInitScript({ content: asset });
        await page.goto("https://open.spotify.com/search/" + encodeURIComponent(query), { waitUntil: "domcontentloaded", timeout: 30000 });
        await page.waitForFunction(() => typeof window.SonoraCatalog?.begin === "function", { timeout: 10000 });
        await page.evaluate(term => { window.SonoraCatalog.begin(term, 1); }, query);
        await page.waitForFunction(() => window.__sonoraSmokeResult !== null, { timeout: 50000 });
        const payload = await page.evaluate(() => window.__sonoraSmokeResult);
        const groups = payload.results ?? [];
        const byKind = Object.fromEntries(groups.map(g => [g.kind, g]));
        const counts = Object.fromEntries(groups.map(g => [g.kind, g.rows?.length ?? 0]));
        const errors = groups.filter(g => g.error).map(g => ({ kind: g.kind, error: g.error, status: g.status }));
        assert.equal(payload.token, 1, "request token");
        assert.equal(groups.length, 4, "missing catalog groups");
        assert.equal(errors.length, 0, JSON.stringify(errors));
        assert.ok(observedResponse && providerTop?.length, "no live mixed Top response");
        const top = byKind.top.rows.map(({uri, position}) => ({uri, position}));
        assert.deepEqual(top, providerTop.slice(0, top.length), "Top order differs from live provider response");
        assert.ok(top.length > 0, "empty music Top");
        for (const kind of ["track", "artist", "album"]) {
          assert.ok(Array.isArray(byKind[kind].rows), "missing category");
          assert.ok(byKind[kind].rows.every(row => uriPattern.test(row.uri)), "invalid URI");
        }
        // A real query must produce some useful track/artist/album metadata.
        assert.ok(counts.track + counts.artist + counts.album > 0, "empty catalog");
        const first = top.find(row => row.position === 0);
        const firstMetadata = groups.flatMap(g => g.rows ?? []).find(row => row.uri === first?.uri && row.title);
        assert.ok(!first || firstMetadata, "provider best match lacks displayable metadata");
        results.push({ query, status: "PASS", counts, providerTop: top,
          firstTitle: firstMetadata?.title ?? null, elapsedMs: Date.now() - started });
      } catch (error) {
        // Playwright exceptions may include full URLs: do not dump exception messages.
        const reason = error.name === "AssertionError" ? String(error.message).slice(0,180) : error.name;
        results.push({ query, status: "FAIL", reason, elapsedMs: Date.now() - started });
      } finally {
        await page.close();
      }
      console.log(JSON.stringify(results.at(-1)));
      // Bounded smoke test, no unbounded retries or high-rate polling.
      await new Promise(resolve => setTimeout(resolve, 1000));
    }
    await context.close();
  } finally { await browser.close(); }
  fs.writeFileSync("sonora-catalog-smoke.json", JSON.stringify(results, null, 2));
  if (results.length !== cases.length || results.some(r => r.status !== "PASS")) process.exitCode = 1;
})().catch(error => { console.error("Catalog smoke startup failed:", error.name); process.exitCode = 1; });
