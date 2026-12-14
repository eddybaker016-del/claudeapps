# Photos

A Google Photos style gallery for Android that works fully offline. Your photos and videos never leave the phone. The only internet use is checking for and downloading app updates (see **Updates** below).

- **Photos**: your whole phone library, pictures and videos, grouped by month. Tap to open and swipe. Videos play in the viewer. Press and hold to select several.
- **Albums**: custom albums you create, rename and delete. Add photos and videos from the library or from any selection. Deleting an album never deletes anything else.
- **Backed up**: the app's own gallery. Backing up copies pictures and videos into the app's private storage on the phone, so they stay even if you delete the originals from the camera roll.
- **Favorites**: tap the heart in the viewer.

## Get the APK

Every push to `main` builds a signed APK on GitHub and publishes it on the repo's **Releases** page. Download `Photos.apk` from the newest release and open it on your phone.

## Updates

The app checks the newest release when you open it (at most every 6 hours), or tap the update icon in the top bar. When a newer version exists, the icon gets a dot: tap it, then **Download** and **Install**. Android always asks you to confirm the install, and the first time it asks you to allow installs from Photos.

This needs:
- the repo to be **public**, so the phone can download releases without a password
- two repo secrets (**Settings > Secrets and variables > Actions**): `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD`. That key signs every build. Keep a copy somewhere safe: without it, future versions can't install over the old one.

## Good to know

- Backed up files live in the app's private storage. **Uninstalling the app deletes them**, and so does clearing the app's data.
- Android 14+ lets you share only some photos. The app shows whatever you allowed.
- Backing up a long video copies the whole file, so it takes space and time.
- The internet is used only for update checks and downloads. Photos never leave the phone.
