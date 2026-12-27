# Footprint (Windows)

Cleans a Windows PC without damaging Windows or its apps, and shows how the computer and its apps are doing.

**[Download FootprintSetup.exe](https://github.com/eddybaker016-del/claudeapps/releases/download/footprint/FootprintSetup.exe)**. Windows warns about it because it isn't signed with a paid certificate: More info, then Run anyway.

| Page | What it does |
|---|---|
| Cleanup | Temporary files, caches, update downloads and crash files in one press. Windows.old, restore points, the Recycle Bin and browser history only when chosen. Also big files, duplicates, and cleaning by itself |
| Update | App updates through winget, driver warnings through Windows Update and by age |
| Computer | Parts, how busy they are, what fills each drive and its health |
| Apps | Space, last use, memory, internet use, uninstall, official websites |
| Startup | What opens with Windows |

| Folder | What it holds |
|---|---|
| `Core` | The decisions: which files are a person's own, what is a copy, reading winget's answer, matching drivers, when something is due. No Windows calls, so it can be tested anywhere |
| `Windows` | Everything that asks Windows or changes something |
| `App` | The window, its pages in `App/ui`, and the daily task (`--check`) |
| `Tracker` | `footprint-cli.exe`, the same parts from the command line, used by the tests |
| `Tests` | Fast tests, plus `windows.ps1` and `app.ps1`, which clean a real throwaway Windows on GitHub and install the app there |

Why it is built this way: [design](../docs/superpowers/specs/2026-12-27-footprint-cleaner-design.md).

## Safety rules

- Only fixed, known places are cleaned. Never the registry, installed apps, saves, passwords or a person's own files.
- In Temp, each file or folder goes whole or stays whole. It stays when anything in it is newer than a day or a program runs from it.
- Links are never followed, and every deletion checks that the file really is inside the folder being cleaned.
- Windows' own things are cleaned with Windows' own tools (Disk Cleanup, DISM, the restore point list), and never while an update is going on or waits for a restart.
- Browser data is only touched while that browser is closed.
- Only the safe things are ticked. Anything with a cost says so first. Big files and duplicates start with nothing ticked.
- Own files go to the Recycle Bin. One that doesn't fit is only deleted after the person was told it can't come back. One copy of a duplicate always stays, and it is checked again right before deleting.
- Footprint never installs drivers. It only opens Windows Update or the maker's page.
- Websites open in the normal browser, and only official addresses. No setup files are kept or run.

## Nothing keeps running

One scheduled task looks once a day at what is due, does it and stops. Cleaning by itself is off until it is turned on. The weekly look for updates is on, and gives one notification only when there is something new.

## Limits

- Cleaning has no undo.
- The size of restore points is not known one by one, so Footprint shows how many there are.
- Windows can miss when an app was last opened, and doesn't always count internet use per app.
- Apps from the Microsoft Store are not on the Apps page.
