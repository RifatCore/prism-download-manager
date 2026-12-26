# Prism for Android (experimental)

A small Tauri 2 app over Prism's download engine (`crates/prism-core`).

## Features

- Add an HTTP(S) or FTP/FTPS link, then pause, resume or remove it
- Progress, speed and time left
- Video downloads with a quality picker (yt-dlp, via youtubedl-android)
- Keeps downloading in the background with a notification
- Files are saved to `Download/Prism`
- Android 11+ on arm64

Not included yet: playlists, torrents, share-to-Prism, RAR extraction, shutdown/sleep actions
and the clipboard monitor. Android may limit very long background downloads.

## Build

The **Android APK** workflow (`.github/workflows/android.yml`) builds it. It runs on
pushes to `main` or `android` that touch `mobile/`, `crates/` or the workflow, and can
be started by hand. Download the `Prism-android-arm64` artifact from the run.

Builds are signed with the key in the `ANDROID_KEYSTORE_BASE64` and
`ANDROID_KEYSTORE_PASSWORD` repository secrets (key alias `prism`). Signing runs in its own job, on pushes to `android` and `android-v*` tags. Keep a private backup:
without it, users must uninstall before they can update.

## Layout

| Path | What it is |
|---|---|
| `ui/index.html` | The whole interface (HTML, CSS, JS) |
| `src-tauri/src/lib.rs` | Commands the UI calls: `list`, `add`, `start`, `pause`, `remove` |
| `src-tauri/tauri.conf.json` | App id, version, minimum Android version, CSP |
| `android/MainActivity.kt` | Sets up Android's certificate verifier |
| `android/patch.sh` | Applied to the generated Gradle project |

`src-tauri/gen/` is generated on every build: don't edit or commit it.

## License note

The APK includes [youtubedl-android](https://github.com/yausername/youtubedl-android) (GPL-3.0),
so the distributed APK is covered by GPL-3.0.
