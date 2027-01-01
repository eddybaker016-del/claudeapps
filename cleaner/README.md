# Cleaner

Shows what fills the phone and helps clean it. Needs Android 11 or newer.

## What it finds

| Section | What | Ticked for you |
|---|---|---|
| Photos and videos | Exact copies (byte for byte; one always stays), blurry camera photos, screenshots older than 3 months, videos over 100 MB | Only exact copies, and not those inside another app's folder |
| Files | Installers (.apk), files in Download older than 3 months, files over 50 MB | Only installers of apps that are already installed in that version or newer |
| Leftover folders | Folders at the top of the phone's storage whose name matches no app | Never: the match is a guess by name. Tap one to see what is inside |
| Apps you don't use | Apps you installed that were not used for 3 months, by Android's own records. Keyboards, home screens and accessibility apps are left out; apps with a widget are marked | Android asks before each uninstall |
| Cache | The shared part for all apps at once (Android's own screen asks first), the locked part app by app through Settings | - |

## How it stays safe

- Nothing is deleted directly. Files move to a hidden folder, `.CleanerTrash`, and can be restored for 30 days. Space comes back when the trash is emptied or after 30 days.
- Before moving, each file is checked again: same size and date as in the scan, and for a copy, the file that stays must still be there. Otherwise it is left alone.
- Restoring never overwrites: if the name is taken, the file goes beside it as "(restored)".
- Hidden files, links and other apps' locked folders are never touched.
- The only thing that runs on its own is a daily job that deletes what has been in the trash for 30 days.
- No "RAM booster". Nothing leaves the phone; internet is only used to check for updates.

If you uninstall Cleaner, what is in the trash stays on the phone in `.CleanerTrash`. Install Cleaner again to restore or empty it.

## Not covered

The SD card, photos that look alike but are not exact copies, and folders of removed apps inside Pictures, Movies or Documents.

## Permissions

All files access (to find, move and restore files), usage access (app sizes, cache, last opened), the list of apps (to recognise leftover folders). If the usage switch is gray: Settings > Apps > Cleaner > ⋮ > Allow restricted settings.

## Update

Updates itself from this repo's Releases (`Cleaner.apk`, `cleaner-version.json`).
