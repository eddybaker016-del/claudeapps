# Photos

A Google Photos style gallery for Android that works fully offline. The app has no internet permission at all.

- **Photos**: your whole phone library, pictures and videos, grouped by month. Tap to open and swipe. Videos play in the viewer. Press and hold to select several.
- **Albums**: custom albums you create, rename and delete. Add photos and videos from the library or from any selection. Deleting an album never deletes anything else.
- **Backed up**: the app's own gallery. Backing up copies pictures and videos into the app's private storage on the phone, so they stay even if you delete the originals from the camera roll.
- **Favorites**: tap the heart in the viewer.

## Get the APK (no Android Studio needed)

1. Create a free GitHub account and a new repository (private is fine).
2. Upload everything in this folder to it, including the hidden `.github` folder.
3. Open the repository's **Actions** tab. The **Build APK** workflow runs on its own (or press Run workflow).
4. When it finishes (a few minutes), open the run and download **Photos-apk** at the bottom. Unzip it to get `app-debug.apk`.
5. Copy the APK to your phone and open it. Android will ask you to allow installing from that app (Files, Chrome, etc.). Allow it once.

## Or build it in Android Studio

Open this folder in Android Studio, let Gradle sync, then Build > Build APK(s). The file ends up in `app/build/outputs/apk/debug/`.

## Installing a newer version later

Build a new APK and install it over the old one. Your albums and backups are kept, as long as the new APK is signed with the same key as the old one. A debug APK built on a different computer uses a different key, so Android will refuse to install it over the old one and you'd have to uninstall first, which deletes your backups. To avoid that, either always build on the same machine, or make one signing key and use it every time:

1. `keytool -genkey -v -keystore photos.jks -alias photos -keyalg RSA -keysize 2048 -validity 10000`
2. Create `keystore.properties` next to `settings.gradle.kts`:
   ```
   storeFile=/full/path/to/photos.jks
   storePassword=...
   keyAlias=photos
   keyPassword=...
   ```
3. Build with Build > Generate Signed App Bundle / APK > APK (release).

Keep the key file safe. If you lose it you can never update the app in place.
Raise `versionCode` in `app/build.gradle.kts` for each new build.

## Good to know

- Backed up files live in the app's private storage. **Uninstalling the app deletes them**, and so does clearing the app's data. Copy anything you can't lose somewhere else first.
- Android 14+ lets you share only some photos. The app shows whatever you allowed.
- If you ran an earlier version of this project, uninstall it first. The database layout changed.
- Backing up a long video copies the whole file, so it takes space and time.
