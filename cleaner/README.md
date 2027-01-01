# Cleaner

Shows what fills the phone and helps clean it. Needs Android 11 or newer.

## What it does

**Clean now** (first page): one press for what is surely safe. It shows the list first. Junk files and installers of apps you already have are deleted for good, exact copies of photos go to the trash, and the cache of all apps is cleared if that is turned on.

| Section | What | Ticked for you |
|---|---|---|
| Junk files | Temporary files, logs, unfinished downloads (over 2 days old), gallery previews, empty folders. Deleted for good | All |
| Cache | Every app in one press (see below), the shared part through Android's own question, or app by app | - |
| Browsers | Firefox: opens its "Delete browsing data" page directly. Others: opens the browser. Cache of each | - |
| Photos and videos | Exact copies, look-alikes taken within an hour (the sharpest stays), blurry camera photos, screenshots older than 3 months, videos over 100 MB | Only exact copies, and not those inside another app's folder |
| Chat photos and videos | WhatsApp, Telegram, Messenger, Signal, Viber. Never their message backups | Never |
| Files | Installers (.apk), files in Download older than 3 months, files over 50 MB | Only installers of apps that are already installed in that version or newer |
| Leftover folders | Folders at the top of the phone's storage whose name matches no app | Never: the match is a guess by name. Tap one to see what is inside |
| Apps | Every app you installed: size, last used, internet used in 30 days. Uninstall several, Android asks for each | - |

**Tools:** make photos smaller (the original goes to the trash), folder sizes, automatic cleaning (weekly junk, "almost full" reminder; both off until turned on), phone status.

### Every app's cache in one press

Android lets no app clear another app's private cache. `CacheService` is an accessibility service, off until Eddy turns it on in Android's settings. When the button is pressed it opens each app's page in Settings and presses "Clear cache", like a person would. It reads only the Settings app, only during a run, looks for the exact words of that phone's Settings, and has no code that presses "Clear data". It stops after 3 misses in a row.

### Left out on purpose

"RAM booster" and "battery saver": Android manages memory itself, and force-stopping apps would silence RoadTrace, Dashcam and the pill reminder.

## How it stays safe

- Nothing of yours is deleted directly: only junk, empty folders and, in Clean now, installers of apps you have. Other files move to a hidden folder, `.CleanerTrash`, and can be restored for 30 days. Space comes back when the trash is emptied or after 30 days.
- Before moving, each file is checked again: same size and date as in the scan, and for a copy, the file that stays must still be there. Otherwise it is left alone.
- Restoring never overwrites: if the name is taken, the file goes beside it as "(restored)".
- Hidden files, links and other apps' locked folders are never touched.
- On its own, a daily job deletes what has been in the trash for 30 days. Weekly junk cleaning and the reminder run only if turned on.
- Nothing leaves the phone; internet is only used to check for updates.

If you uninstall Cleaner, what is in the trash stays on the phone in `.CleanerTrash`. Install Cleaner again to restore or empty it.

## Not covered

The SD card, browser history (only the browser itself can erase it), and folders of removed apps inside Pictures, Movies or Documents.

## Permissions

All files access (to find, move and restore files), usage access (app sizes, cache, last opened), the list of apps (to recognise leftover folders). Optional: accessibility (cache of every app in one press), notifications (the reminder). If the usage switch is gray: Settings > Apps > Cleaner > ⋮ > Allow restricted settings.

## Update

Updates itself from this repo's Releases (`Cleaner.apk`, `cleaner-version.json`).
