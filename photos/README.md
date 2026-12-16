# Photos

A Google Photos style gallery for Android that works fully offline. Your photos and videos never leave the phone, except albums you choose to share with Claude. The internet is used for app updates (see **Updates** below) and for those shared albums.

- **Photos**: your whole phone library, pictures and videos, grouped by month. Tap to open and swipe. Videos play in the viewer. Press and hold to select several.
- **Albums**: custom albums you create, rename and delete. Add photos and videos from the library or from any selection. Deleting an album never deletes anything else.
- **Backed up**: the app's own gallery. Backing up copies pictures and videos into the app's private storage on the phone, so they stay even if you delete the originals from the camera roll.
- **Restore**: puts backed up pictures and videos back into the phone's gallery, in a `Restored` folder (Pictures/Restored, Movies/Restored). The backup copy stays in the app. On the Backed up tab, tap the restore icon at the top to bring back everything that's no longer on the phone, or select some and tap restore, or tap restore in the viewer. Albums and favorites stay linked to the restored picture. Items still on the phone are skipped, so nothing is doubled.
- **Favorites**: tap the heart in the viewer.
- **Share with Claude**: open an album, tap ⋮ > **Share with Claude**. Only that album's pictures are copied to the private `Claude-apps` GitHub repo (folder `photos/<album>-<id>/`, with an `album.json` list), so Claude can look at them. Pictures are resized to 2048 px JPEGs, which also removes their location data. Videos aren't sent. Photos added to the album later are shared too, and photos taken out are deleted from the repo. **Stop sharing with Claude** deletes the album's pictures from the repo (they remain in the private repo's git history). Claude's copy is capped at 1 GB. The first time, the app asks for a fine-grained GitHub token limited to `Claude-apps` with Contents: Read and write (the RoadTrace token works). Uploads run in the background and resume when you're back online.

## Get the APK

Download `Photos.apk` from the newest release on the repo's **Releases** page and open it on your phone.

## Updates

The app checks the newest release when you open it (at most every 6 hours), or tap the update icon in the top bar. When a newer version exists, the icon gets a dot: tap it, then **Download** and **Install**. Android always asks you to confirm the install, and the first time it asks you to allow installs from Photos.

It reads `version.json` from the newest release.

## Good to know

- Backed up files live in the app's private storage. **Uninstalling the app deletes them**, and so does clearing the app's data.
- Android 14+ lets you share only some photos. The app shows whatever you allowed.
- Backing up a long video copies the whole file, so it takes space and time.
- The internet is used only for update checks and downloads, and for albums you share with Claude. Nothing else leaves the phone.
