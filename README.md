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

---

# Dashcam

A dashcam and bodycam app for Android (the `dashcam` folder). It installs next to Photos as a separate app.

- **Cameras**: Back (the road), Front (your face), or Both at once. Both records one video, the road big with your face small in the corner (up to 720p), on phones that can run two cameras together; other phones fall back to the back camera.
- **Keeps filming in the background**: once you press record it keeps going with the screen off, the app closed or swiped away, until you press Stop in the app or in the "Recording" notification.
- **Quality**:
  - Eco: 720p, 24 fps, H.265. Least battery and heat, about 12 MB per minute.
  - Balanced: 1080p, 30 fps, H.265, about 38 MB per minute.
  - High: 1080p, 30 fps, high bitrate, about 90 MB per minute.
  (Phones without an H.265 encoder use H.264, which takes a bit more space.)
- **Loop recording**: films in clips of 1, 3, 5 or 10 minutes and deletes the oldest clips once the videos reach the space you picked (2 to 32 GB). Lock a clip in the viewer to keep it forever. With loop off, recording stops when the phone is nearly full.
- **Private storage**: videos are saved inside the app's private storage, not in the phone gallery. Watch, lock, share, save to the gallery (Movies/Dashcam) or delete them on the Videos tab. Uninstalling the app deletes them.

**Home screen widget**: long-press the home screen, Widgets, Dashcam. Pick Road or Face and tap Start: it records in the background without opening the app. Tap Stop to end.

Download `Dashcam.apk` from the newest release. It updates itself the same way Photos does (from `dashcam-version.json`).

Tip: on the first run, tap **Allow background recording** so the phone's battery saver doesn't stop long recordings.

---

# App Row

A home screen widget (one row, 4x1) for your apps (the `approw` folder). It installs as a separate app called App Row.

- **Rows of apps**: each widget holds up to 5 rows of up to 6 apps. Tap an icon to open the app. Place as many widgets as you like; each has its own setup.
- **Bigger icons when a row has fewer apps**: every row has its own icon size. Auto makes the icons as big as the widget allows, or pick Small, Medium, Large, Huge or any size with the slider (24 to 160 dp). If a size doesn't fit, the icons shrink to fit until you make the widget bigger.
- **Look**: show or hide app names, lines between rows, spread icons across the row or line them up in 6 columns, background colour and how see-through it is.
- **Editing**: the editor opens when you add the widget. Later, long-press the widget and tap Settings, or open the App Row app and tap the widget.

Add it: open App Row and tap **Add a widget to the home screen**, or long-press the home screen, Widgets, App Row.

Download `AppRow.apk` from the newest release. It updates itself the same way the other apps do (from `approw-version.json`).
