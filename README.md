# Claude apps

Eight separate Android apps, each in its own folder. Each one installs on its own, has its own icon and package name, and updates itself from this repo's **Releases** page.

| App | Folder | What it does | Download |
|---|---|---|---|
| Photos | [`photos`](photos/README.md) | Offline gallery: library by month, albums, favorites, a private backup vault, photos to PDF | `Photos.apk` |
| Dashcam | [`dashcam`](dashcam/README.md) | Road and face camera, loop recording in the background, home screen widget | `Dashcam.apk` |
| Widget (was App Row) | [`approw`](approw/README.md) | Home screen widgets: rows of your apps with an icon size per row, calendar, agenda and pill reminder; an all apps screen with your own categories and hidden apps | `AppRow.apk` |
| RoadTrace | [`roadtrace`](roadtrace/README.md) | Records drives by itself and paints the streets you've driven red | `RoadTrace.apk` |
| Tournée | [`tournee`](tournee/README.md) | L'Épicier delivery tours, fetched from a private repo: every stop on a map by time block, Livré, hand-off to TomTom GO / Google Maps, TomTom truck route | `Tournee.apk` |
| Safe Notes | [`safenotes`](safenotes/README.md) | Encrypted notes and saved passwords (AES-256 + Argon2id), import from Firefox, fingerprint unlock, locks when you leave | `SafeNotes.apk` |
| Cleaner | [`cleaner`](cleaner/README.md) | Shows what fills the phone and cleans it: duplicates, blurry photos, old screenshots, big videos, installers, leftover folders, unused apps, cache. Everything goes to a 30 day trash first | `Cleaner.apk` |
| News | [`news`](news/README.md) | News from 28 popular RSS feeds in four tabs: Economy, Canada & Québec, USA, Global. Pictures, saved stories, your own feeds | `News.apk` |

[`footprint`](footprint/README.md) is separate: a Windows app that cleans the PC safely and shows how the computer and its apps are doing. It has its own build (**Footprint (Windows)**) and its own fixed download, [FootprintSetup.exe](https://github.com/eddybaker016-del/claudeapps/releases/download/footprint/FootprintSetup.exe).

## How releases work

- Every merge to `main` builds all eight apps, signs them, and publishes one release (`Apps 1.0.N`) with the eight APKs.
- Each app has its own version file in the release (`version.json` for Photos, `dashcam-version.json`, `approw-version.json`, `roadtrace-version.json`, `tournee-version.json`, `safenotes-version.json`, `cleaner-version.json`, `news-version.json`). An app only gets a new version when its own folder changed, so it doesn't offer an update that is just another app's change.
- To give every app a fresh version, run **Actions > Build APK > Run workflow** with "all apps" ticked.
- Every pull request is built first (debug APKs, plus the tests of every app but Photos, which has none) by **Build check**.
- Every Monday, **Weekly cleanup** deletes merged branches, releases older than the newest 5 (never one an app still updates from; tags stay) and build logs older than 30 days. Run it by hand with "dry run" ticked to see what it would delete.

Needs:
- the repo to be **public**, so phones can download updates without a password
- two repo secrets (**Settings > Secrets and variables > Actions**): `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD`. That key signs every app. Keep a copy somewhere safe: without it, new versions can't install over the old ones.

## Building on your own computer

Open the folder in Android Studio. To build signed release APKs, add a `keystore.properties` file next to this README (it is never committed) with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`.

## Adding another app

Add a new folder (Gradle module) with its own package name, then add it to `settings.gradle.kts`, to the gradle lines in `.github/workflows/build-apk.yml` and `build-check.yml`, and to `APPS` in `.github/scripts/versions.py`. Also add its APK and version file to the release step in `build-apk.yml`.
