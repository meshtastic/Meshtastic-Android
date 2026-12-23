// Loads a built web distribution in headless Chrome and fails on what a build that compiles can still get wrong: a
// vendored script that is not in the bundle or does not resolve, a module-resolution or page error, or a sqlite worker
// that never reaches "ready". Run through scripts/web-smoke.sh, which serves the directory and installs playwright-core.
//
//   node web-smoke.mjs <base url>
import { chromium } from "playwright-core";

const base = process.argv[2];
const failures = [];
const fail = (message) => failures.push(message);

const browser = await chromium.launch({
  channel: process.env.WEB_SMOKE_CHANNEL || "chrome",
  executablePath: process.env.CHROME_PATH || undefined,
  headless: true,
});
const page = await browser.newPage();
const appWorkers = [];
page.on("worker", (w) => appWorkers.push(w.url()));
page.on("pageerror", (e) => fail(`page error: ${e.message}`));
page.on("console", (m) => {
  // A failed load's console line names no URL; the requestfailed handler above reports it.
  if (m.type() === "error" && !m.text().startsWith("Failed to load resource")) fail(`console error: ${m.text()}`);
});
page.on("requestfailed", (r) => fail(`request failed: ${r.url()} (${r.failure()?.errorText})`));
page.on("response", (r) => {
  if (r.status() >= 400 && !r.url().endsWith("/favicon.ico")) fail(`HTTP ${r.status()}: ${r.url()}`);
});

await page.goto(base, { waitUntil: "load" });

for (const path of ["lib/jsqr/jsQR.js", "lib/sqlite-wasm/worker.js", "lib/sqlite-wasm/index.mjs", "lib/sqlite-wasm/sqlite3.wasm", "lib/maplibre-native/index.mjs", "lib/maplibre-native/tile_worker.js", "lib/maplibre-native/maplibre_native_c_bg.wasm"]) {
  const r = await page.request.get(new URL(path, base).href);
  if (!r.ok()) fail(`${path} is not in the bundle (HTTP ${r.status()})`);
}

// One import map, holding both the Toolchain's npm packages and webApp/import-map.json: browsers before Chrome 133 ignore a second.
const maps = await page.evaluate(() => [...document.querySelectorAll('script[type="importmap"]')].map((m) => m.textContent));
if (maps.length !== 1) fail(`${maps.length} import maps in the page, expected 1: ${maps.map((m) => m.slice(0, 120).replace(/\s+/g, " ")).join(" | ")}`);
else if (!maps[0].includes("@maplibre/native-ffi-runtime") || !maps[0].includes("/vendors/")) fail("the import map misses the maplibre entry or the Toolchain's vendors");

// jsQR must be callable, and must find nothing in a blank frame instead of throwing.
const jsqr = await page.evaluate(() => {
  if (typeof window.jsQR !== "function") return `window.jsQR is ${typeof window.jsQR}`;
  const blank = new Uint8ClampedArray(21 * 21 * 4).fill(255);
  return window.jsQR(blank, 21, 21) === null ? "ok" : "decoded a blank frame";
});
if (jsqr !== "ok") fail(`jsQR: ${jsqr}`);

// The worker, driven the way SqliteWasmWorker.kt does: a control port in the first message, then its state pushes. It
// runs in a context of its own with an empty page, because opfs-sahpool allows one connection per database and the
// app's worker may already hold it.
const probeContext = await browser.newContext();
await probeContext.route(base, (r) => r.fulfill({ contentType: "text/html", body: "<!doctype html><title>probe</title>" }));
const probe = await probeContext.newPage();
await probe.goto(base);
const state = await probe.evaluate(
  () =>
    new Promise((resolve) => {
      const worker = new Worker(new URL("lib/sqlite-wasm/worker.js", document.baseURI), { type: "module" });
      const { port1, port2 } = new MessageChannel();
      const timer = setTimeout(() => resolve("timeout"), 30000);
      worker.onerror = (e) => {
        clearTimeout(timer);
        resolve(`worker error: ${e.message}`);
      };
      port1.onmessage = (e) => {
        if (e.data.event === "state" && (e.data.state === "ready" || e.data.state === "failed")) {
          clearTimeout(timer);
          resolve(e.data.state === "ready" ? "ready" : `failed: ${e.data.error}`);
        }
      };
      worker.postMessage({ controlPort: port2 }, [port2]);
    }),
);
if (state !== "ready") fail(`sqlite worker: ${state}`);
await probeContext.close();

// The app starts the worker itself once Compose is up (the database opens on first read).
await page.waitForFunction(() => !document.getElementById("loading"), null, { timeout: 60000 }).catch(() => fail("the app never drew its first frame"));
await page.waitForTimeout(3000);
if (!appWorkers.some((u) => u.endsWith("lib/sqlite-wasm/worker.js"))) fail(`the app did not start the sqlite worker (workers: ${appWorkers.join(", ") || "none"})`);

await browser.close();
if (failures.length) {
  console.error(failures.map((f) => `FAIL ${f}`).join("\n"));
  process.exit(1);
}
console.log("web smoke ok: vendored scripts resolve, jsQR callable, sqlite worker ready, no page errors");
