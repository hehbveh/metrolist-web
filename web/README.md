# Metrolist for the web

This folder builds the shared Metrolist app (`shared/src/commonMain`) for the browser with Kotlin/Wasm and Compose Multiplatform. It is deployed to GitHub Pages by `.github/workflows/web-pages.yml`.

## Proxy

YouTube refuses requests that come from another website, so the web app sends YouTube traffic through a small proxy, [`proxy/worker.js`](proxy/worker.js). The proxy only forwards to YouTube and Google hosts, and only for the origins listed in `ALLOWED_ORIGINS` (localhost is always allowed).

Deploy it to Cloudflare Workers (the free plan is enough):

```sh
cd web/proxy
npx wrangler deploy
```

Wrangler prints the worker URL, for example `https://metrolist-web-proxy.<account>.workers.dev`. Then do one of these:

- Set the repository variable `METROLIST_PROXY_URL` (Settings → Secrets and variables → Actions → Variables) and rerun the Pages workflow. Every visitor then uses that proxy.
- Open the site and paste the URL into the setup screen. It is saved in that browser only.
- Open the site with `?proxy=<url>` to set it, or `?proxy=` to clear it.

If you host the site somewhere other than `https://hehbveh.github.io`, add that origin to `ALLOWED_ORIGINS` in [`proxy/wrangler.toml`](proxy/wrangler.toml).

The worker uses only the standard fetch API, so it also runs on Deno: `deno serve --port 8787 web/proxy/worker.js`.

Stream URLs from YouTube are tied to the IP address that requested them. The proxy requests both the stream URL and the audio, so this normally works. YouTube also rate-limits some Cloudflare addresses, which shows up as HTTP 429 responses in the browser console. If playback fails with 403 or 429 while browsing still works, running the proxy on a host with a fixed IP (Deno on a VPS or your own machine) avoids both.

## Building locally

Requires JDK 25.

```sh
web/scripts/fetch-deps.sh                                       # InnerTubeX, QuackJS, Glyphmind and Swipe sources
./gradlew -p web :app:wasmJsBrowserDevelopmentRun               # dev server on http://localhost:8080
./gradlew -p web :app:wasmJsBrowserDistribution                 # optimized build in web/app/build/dist/wasmJs/productionExecutable
```

For local testing, run the proxy with `deno serve --port 8787 web/proxy/worker.js` and open `http://localhost:8080/?proxy=http://localhost:8787`.

## How the port works

- The shared code is compiled unchanged. A few files that call SQLite synchronously are rewritten at build time to `suspend` calls, because the browser SQLite driver is asynchronous (`webSuspendSqliteSources` in `app/build.gradle.kts`).
- The database is SQLite compiled to WebAssembly, running in a worker and stored in the browser's origin-private file system (`app/sqlite-worker`). Only one tab can hold it; a second tab falls back to an in-memory database.
- Playback uses two HTML `<audio>` elements with plain audio streams: one plays the current song while the other buffers the next, which is how crossfade works. SABR and HLS streams are not used. On iOS, where element volume is fixed, the fades run through Web Audio.
- InnerTubeX, QuackJS, Glyphmind and Swipe are built from source (`libs/`) because they publish no Wasm artifacts.

## Not available on the web

Downloads and offline playback, Google sign-in (sign in by pasting cookies instead), casting, Device Connect, music videos and video canvases, the Wrapped soundtrack, YouTube history import and custom playlist covers. Listen Together is hidden because its server refuses browser connections with 403.
