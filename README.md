<div align="center">

<img src="assets/banner.png" width="740" alt="InstaRush — Save what’s on screen.">

**Save Instagram photos, reels, stories, and highlights to your Android gallery.**

Share a link from Instagram or browse inside InstaRush. Your downloads appear
in the **InstaRush** album. Requires Android 10 or later.

[![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-2ea043?style=flat-square)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-Android%2010%2B-238636?style=flat-square)](#download)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org/)

[Download](#download) · [Quick start](#quick-start) · [Privacy](#privacy) ·
[Troubleshooting](#troubleshooting) · [Development](#development) · [License](#license)

</div>

## Download

### Install with Obtainium

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.instarush.android%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FJuankyyy%2Finstarush%22%2C%22author%22%3A%22Juankyyy%22%2C%22name%22%3A%22InstaRush%22%7D">
  <img src="assets/badge-obtainium.png" width="161" alt="Get it on Obtainium">
</a>

Tap the badge on Android, confirm that you want to add InstaRush, then tap **Install** in Obtainium.
Obtainium downloads the APK from GitHub Releases and lets you know when an update is available.
If the badge doesn't open Obtainium, use **Add App** and paste `https://github.com/Juankyyy/instarush`.

### Install manually from GitHub

1. On your Android device, open the [latest release on GitHub](https://github.com/Juankyyy/instarush/releases/latest).
2. Under **Assets**, download the file ending in `.apk`.
3. Open the downloaded APK and follow Android's prompts. If Android asks, allow installations from the app
   you're opening the APK with, then return to the installer.

The `.sha256` file is optional and lets you verify the download. To update an existing installation,
open the new APK the same way; Android requires it to be signed with the same key.

## Quick start

**Sign in to Instagram inside InstaRush before downloading.** Even public reels, posts, and stories
can fail to download in guest mode: Instagram may show a preview or play a video without exposing
the media file InstaRush needs. Open **Ajustes → Iniciar sesión** (Settings → Sign in). The built-in
browser and InstaRush Quick share that session. If you install InstaRush Debug alongside the stable
app, sign in separately in Debug. Signing in to the official Instagram app does not sign you in here.

### From the Instagram app

Open the content you want to save, tap **Share**, and choose how to open it:

- **InstaRush** opens the shared link in the built-in browser. When the photo or video you want is on
  screen, tap **Detectar archivo** (Detect file).
- **InstaRush Quick** opens the quick download window, whose header shows the same name. Pick the photo or
  video. For a carousel, swipe or tap a thumbnail to select an item.

In a Quick carousel, tap the **Seleccionar varios** icon next to the close button or press and hold
a thumbnail to mark more than one photo or video. Tap the icon again to leave selection mode. A play
icon marks videos, and a green check marks items already saved. Swipe to preview without changing
your selection. The bar below the thumbnails
shows how many selectable items are marked. The checkbox on the right shows whether none, some,
or all are marked. Tap it to mark all available items, or to clear the selection if all are marked.
Tap **Guardar N archivos** to save them in carousel order. With nothing marked, **Guardar selección**
is disabled. You can stop after the current file,
continue pending downloads, or retry failed files without downloading the ones already saved during
this visit. Closing Quick leaves the current file running and discards the rest of the queue.

If Android groups both destinations under the main InstaRush icon, tap the group and choose
**InstaRush Quick** by name. Quick has a green icon when the share sheet shows it separately.

In **InstaRush Quick**, from a shared profile, open **Historias** (Stories), **Destacadas** (Highlights), or
**Publicaciones** (Posts). In **Destacadas**, open a collection and pick a photo or video.
Tap **foto de perfil** (Profile photo) next to **@username** to save the profile photo from any tab.

### From inside InstaRush

1. Tap **Abrir Instagram** (Open Instagram), or paste an Instagram link and press **Go** or **Enter**
   on the keyboard.
2. Leave the photo or video you want on screen. If you're in a carousel or a highlight, go to the
   exact item first.
3. Tap **Detectar archivo** (Detect file).

In either flow, choose **Guardar** or **Descargar** to save a photo. For a video, choose
**Guardar vídeo** (Save video) or **Guardar fotograma (PNG)** (Save frame). In Quick, the
frame action is the circular image button next to **Guardar vídeo**. In a carousel, it
appears when you select a video and disappears when you select a photo. The PNG contains
frame 5 (the sixth frame, or the last if the clip is shorter) at the resolution and orientation
of Instagram's video. PNG encoding adds no lossy compression. If the audio is a separate file,
saving a frame downloads only the video track.

Quick preloads neighboring carousel previews while you pause on an item. For a photo, Quick
keeps the highest resolution it can verify from Instagram's media variants and saves the
file as delivered, without recompressing it.

The confirmation dialog and **InstaRush Quick** show the selected file's dimensions and size when
available. Quick uses `?×?` for unknown dimensions and shows the size reported by the server
in the lower-right corner of the preview. After saving, Quick shows the actual saved size.
The download bar shows how
much has downloaded, the total and the percentage. If the server doesn't provide the total,
the bar still shows how much has downloaded. Videos with separate
audio show **Preparando vídeo…** (Preparing video) while the app joins both tracks.

Find your downloads in the **InstaRush** album in your gallery (`DCIM/InstaRush`). In the browser,
**Ver archivo** (View file) opens the last saved file. The gear opens **Ajustes** (Settings), where
you can reopen your last link and manage your Instagram session. **Acerca de** (About) shows the
installed version and links to the repository, latest release, and issue tracker. Next to the gear, **Atrás** (Back)
returns to the previous page when available, and **Recargar** (Reload) refreshes the current page.
Only save content you own or have permission to save.

## Privacy

You sign in directly on Instagram's website inside Android WebView. Instagram's session cookies are
stored locally in WebView on your device. InstaRush does not copy them to a separate store or send
them to an InstaRush server. Detection and processing happen on your device, and saved files go to
your Android gallery. The app connects to Instagram and its media servers to load and download
content; there is no InstaRush backend in that flow.

When signed in, **Ajustes → Cuenta de Instagram** (Settings → Instagram account) shows the number and
approximate size of the cookies available to Instagram's home page. To clear the local session,
tap the trash icon next to **Cookies** and confirm. If no session is detected, **Borrar datos de
navegación** (Clear browsing data) is available in the same section.

## Troubleshooting

- **Instagram asks you to sign in.** Tap **Iniciar sesión** (Sign in) in the download window or
  **Ajustes → Iniciar sesión** in the browser. Both use Instagram's sign-in page and share a session
  that stays on your device. If the page won't load in the browser, turn on **Vista de ordenador**
  (Desktop view) in **Ajustes**. Turn it off to return to mobile view.
- **The download window can't load the content.** Check that you're signed in inside InstaRush,
  even if the link is public. Tap **Reintentar** (Retry) if available, or **Abrir en el navegador**
  (Open in browser) to try saving it from there.
  Quick verifies that a story or standalone video belongs to the shared link before offering to save it.
- **The browser can't find or save a video.** Wait for it to load, check that your account can view it,
  and try again with the video still on screen. Some videos aren't available in a format InstaRush can save.
- **A download fails.** Check your connection and free space. Each download is limited to 512 MB.
  If Instagram says you're trying too often, try again later.
- **You want to sign out.** Tap the trash icon under **Ajustes → Cuenta de Instagram**. Your saved
  files stay in the gallery. If InstaRush reports that some browsing data remains, update
  Android System WebView or clear InstaRush's storage in Android Settings.

## Architecture

```text
app/                   Compose (Material 3) UI, browser and settings screens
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
npm run test:ts
```

## License

GPL-3.0. See [`LICENSE`](LICENSE).

The InstaRush interface uses [Space Grotesk](https://github.com/floriankarsten/space-grotesk),
bundled under the [SIL Open Font License 1.1](app/src/main/assets/licenses/space-grotesk-ofl.txt).
