<div align="center">

<img src="assets/banner.png" width="740" alt="InstaRush">

**Open Instagram inside the app. Save what's on screen.**

Photos, reels, active stories and highlights to the `DCIM/InstaRush` album.
Android 10 or later.

[![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-2ea043?style=flat-square)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-Android%2010%2B-238636?style=flat-square)](#development)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org/)

[Download](#download) · [Features](#features) · [How it works](#how-it-works) ·
[Architecture](#architecture) · [Development](#development) · [License](#license)

</div>

<!-- TODO(screenshot): capture the app (emulator or device), save it as
     assets/screenshot.png and add it below the header, tuick-tack style:
     ![InstaRush saving the file currently visible in the integrated
     Instagram browser](assets/screenshot.png) -->

## Download

There is no GitHub release yet. The first release of this rewrite will be
v0.2.0 (its `versionName`/`versionCode` are set by the release bump on
`main`), succeeding the external v0.2.0 snapshot. To use it today, build
the debug APK from source (see [Development](#development)) and sideload
it on an Android 10+ device.

## Features

| Feature | What you get |
|---|---|
| **Quick download** | Use **Share → InstaRush** to open a floating window over Instagram. Save a photo, reel or story in one tap, choose an item from a carousel, or browse a profile's photo, active stories and posts. |
| **In-app Instagram** | Open InstaRush from its icon to paste a link or tap **Abrir Instagram** (Open Instagram) and browse from there. |
| **Desktop view** | If Instagram's mobile login flow does not load, tap **Ordenador** in the top bar to reload the current page with a desktop user-agent; tap **Móvil** to switch back. |
| **Save what's on screen** | Leave the media you want visible in the home feed or open its post, reel, story or highlight. Tap **Detectar archivo** (Detect file), then confirm with **Guardar** (Save). In a carousel or highlight, slide to the exact item first. |
| **Video playback files** | When Instagram's player data identifies the visible video, InstaRush can save a progressive MP4 or join separate video and audio tracks into one MP4 without re-encoding. |
| **Gallery album** | Saved files land in the `DCIM/InstaRush` album through MediaStore. **Ver archivo** (View file) opens the last saved file. |
| **Local session** | Sign in with Instagram's own form in the integrated browser; the session stays on this device. **Cuenta → Reabrir último enlace** resumes the last content, and **Cuenta → Borrar sesión local** clears the local session (gallery files are kept). |
| **Honest failures** | The app distinguishes "nothing visible found", "the page changed during detection", "detected video has no matching file", unsupported playback formats and Instagram rate limits, instead of failing silently. |

## How it works

From Instagram, use **Share → InstaRush**. Swipe a carousel or tap a
thumbnail, then tap **Descargar selección**. For a shared profile, choose
**Foto de perfil**, **Historias** or **Publicaciones**. Photo, video and
story downloads go straight to the InstaRush album. If the window can't
load all the content, use **Abrir en el navegador**. If no posts appear
after loading a profile, you can also tap **Reintentar**.

The window and the in-app browser share the same InstaRush login. If
Instagram requires authentication, use **Iniciar sesión** in the window or
**Cuenta → Iniciar sesión** in the browser. Both show Instagram's own form.

To save while browsing in InstaRush, open the post, reel, carousel, story
or highlight, leave the file you want on screen, then tap
**Detectar archivo → Guardar**. **Ver archivo** opens the last saved file.

InstaRush corrects the story viewer's height when an embedded WebView
collapses it and clips the close button and the top of the story.

Besides direct files, InstaRush can save a video when it identifies the
player's MP4 in the data Instagram uses to play it
(progressive MP4, or separate video/audio tracks joined without
re-encoding). Opening a reel by its individual link also lets InstaRush
match it against the reel code in those data. In the home feed, InstaRush
can identify a post by the link on its timestamp and use the active
carousel position to match the selected video. It can also match carousel
videos when you open the post from a profile. When you open a story from
the home feed, InstaRush can match the active item before Instagram adds
its ID to the address. In highlights, InstaRush
can match a video against the collection and the active item, including
a highlight with a single item. If the player exposes no compatible
file, the app tells you.
Only save content you own or have permission to save.

**Cuenta → Borrar sesión local** clears the InstaRush session. On older
Android System WebView versions, the app also explains how to clear the
remaining web data from Android Settings (update Android System WebView, or
clear InstaRush storage there).

## Architecture

```text
app/                   Compose (Material 3) UI, browser screen, account menu
domain/                pure Kotlin logic, no Android
platform/              WebView, download, gallery/MediaStore, MP4 mux
platform/detector-ts/  TypeScript detector, bundled with esbuild into assets
                       (detector.js, detector-bootstrap.js)
macrobenchmark/        macrobenchmark module
baselineprofile/       baseline profile module
```

Full specification and decisions: [`docs/REWRITE-SPEC.md`](docs/REWRITE-SPEC.md).

## Development

On Windows, development requires JDK 21 (toolchain of `:domain`; the target
bytecode is JVM 17) and Android SDK 36. From the repository root:

```powershell
.\gradlew.bat lintDebug lintVitalRelease
.\gradlew.bat :domain:test :app:testDebugUnitTest :platform:testDebugUnitTest
.\gradlew.bat assembleDebug bundleRelease
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

Regenerate the TypeScript detector (Node.js):

```powershell
cd platform\detector-ts
npm install
npm run build
```

## Troubleshooting

| Symptom | What to check |
|---|---|
| Nothing is detected | Wait for the page to finish loading and check that your account can view the content. If the content changed during detection, open the file again and retry. |
| A video is detected but cannot be saved | The player may only expose a stream that does not match what is on screen, or a playback format InstaRush cannot save yet. The app reports it instead of saving a wrong file. |
| Saving fails | Check the connection and the available space (downloads are capped at 512 MB). Instagram may also have stopped serving that file: reopen the content and detect it again. |
| Leftover session or web data | Use **Cuenta → Borrar sesión local**. On older Android System WebView versions, update Android System WebView or clear InstaRush storage from Android Settings. |

## License

GPL-3.0. See [`LICENSE`](LICENSE).
