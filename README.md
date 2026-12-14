<div align="center">
  <img src="fastlane/metadata/android/en-US/images/icon.png" alt="Metrolist icon" width="128" height="128" />
  <h1>Metrolist Web</h1>
  <p><b>The Metrolist YouTube Music client, running in your browser.</b><br />Nothing to install. Open the link and listen.</p>
  <p>
    <a href="https://hehbveh.github.io/metrolist-web/"><img src="https://img.shields.io/badge/Open_Metrolist_Web-6750A4?style=for-the-badge" alt="Open Metrolist Web" height="40" /></a>
  </p>
  <p>
    <a href="https://github.com/hehbveh/metrolist-web/actions/workflows/web-pages.yml"><img src="https://github.com/hehbveh/metrolist-web/actions/workflows/web-pages.yml/badge.svg" alt="Deploy status" /></a>
    <a href="LICENSE"><img src="https://img.shields.io/github/license/hehbveh/metrolist-web" alt="GPL-3.0 license" /></a>
  </p>
</div>

> [!IMPORTANT]
> This is an **unofficial** port of [Metrolist](https://github.com/MetrolistGroup/Metrolist). The Metrolist team doesn't make or support it, and a browser client is on their list of features they won't add. Please report problems with the web version [in this repository](https://github.com/hehbveh/metrolist-web/issues), not to them.

## What you get

- **YouTube Music without an app.** Play music signed out, or sign in to see your own library, playlists and recommendations.
- **The real Metrolist interface.** The same screens as the phone and desktop apps: home feed, search, artists, albums, playlists, library and listening history.
- **Crossfade.** Songs blend into each other using the app's own crossfade settings. The next song is buffered ahead, so tracks change without a pause even when crossfade is off.
- **Media keys.** Play, pause, skip and seek from your keyboard or your system's media controls.
- **Themes and player styles.** The settings from the app work here too.
- **Saved in your browser.** Your library, history and settings stay in this browser between visits.

## Signing in

Google's sign-in page can't hand its login to another website, so Metrolist Web signs in with your YouTube Music cookie instead:

1. Open the account menu (top right) and choose **Sign in**.
2. Paste the cookie from a browser where you're signed in to [music.youtube.com](https://music.youtube.com).

The cookie stays in your browser. Treat it like a password and don't share it.

## Not available in the browser

| Feature | Why |
| --- | --- |
| Google sign-in page | Websites can't read Google's login cookies. Sign in with your cookie instead. |
| Downloads and offline playback | The web version has no offline song storage. |
| Music videos | The browser player only handles plain audio streams. |
| Listen Together | Its server refuses connections from browsers. |
| Casting and Device Connect | Web pages can't find devices on your network. |
| Custom playlist covers, YouTube history import, Wrapped soundtrack | Not ported yet. |

## Requirements

A current browser with WebAssembly garbage collection: **Chrome or Edge 119+**, **Firefox 120+** or **Safari 18.2+**.

Use one tab at a time. Only the first tab can open your saved library; any other tab gets a temporary one.

## If a song won't play

YouTube sometimes rate-limits the proxy's addresses. Then a track fails with "This track is unavailable" while browsing still works. Wait a minute and try again. If it keeps happening, [run your own proxy](web/README.md#proxy).

## How it works

Metrolist is written once in Kotlin Multiplatform and Compose Multiplatform for Android, desktop and iOS. This repository compiles that same shared code to WebAssembly with Kotlin/Wasm and hosts it on GitHub Pages.

Browsers block websites from talking to YouTube directly, and they don't let a page set the headers YouTube checks. A small [Cloudflare Worker](web/proxy/worker.js) fills that gap. It forwards requests only to YouTube and Google, and only for this site.

```mermaid
flowchart LR
  pages["GitHub Pages"] -- "the app" --> browser["Your browser<br/>(Metrolist Web)"]
  browser -- "searches, pages, audio" --> proxy["Cloudflare Worker proxy"]
  proxy --> yt["YouTube Music"]
```

Your library is stored in SQLite, compiled to WebAssembly and saved in the browser's private file storage.

## Building it yourself

You need JDK 25.

```sh
web/scripts/fetch-deps.sh                          # fetch the libraries built from source
./gradlew -p web :app:wasmJsBrowserDevelopmentRun  # dev server on http://localhost:8080
```

To deploy your own copy of the proxy (the Cloudflare free plan is enough):

```sh
cd web/proxy
npx wrangler deploy
```

[web/README.md](web/README.md) covers the details: configuring the proxy, production builds, running the proxy on Deno, and how the port works. The web-specific code lives in [`web/`](web/) and [`.github/workflows/web-pages.yml`](.github/workflows/web-pages.yml). The rest of the repository is the Metrolist source this port builds on.

## Credits

Metrolist itself is the work of [the Metrolist development team](https://github.com/MetrolistGroup) and [its contributors](https://github.com/MetrolistGroup/Metrolist/graphs/contributors). It's built on projects such as [InnerTubeX](https://github.com/MetrolistGroup/innertubex) and [MusicRecognizer](https://github.com/aleksey-saenko/MusicRecognizer). This repository only adds the browser build.

If you enjoy it, consider [supporting the Metrolist developers](https://github.com/MetrolistGroup/Metrolist#support-the-project).

## License

GPL-3.0, the same as Metrolist. See [LICENSE](LICENSE).

> [!WARNING]
> **Disclaimer.** Using Metrolist to access YouTube Music may violate YouTube's Terms of Service, and you use it at your own risk. This project is not affiliated with, funded, authorized or endorsed by YouTube, Google LLC, MetroList MLS, the Metrolist development team, or their affiliates. All trademarks belong to their respective owners.
