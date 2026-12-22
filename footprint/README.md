# Footprint (Windows)

Keeps track of everything each program adds to a Windows PC, and removes it completely.

**[Download FootprintSetup.exe](https://github.com/eddybaker016-del/claudeapps/releases/download/footprint/FootprintSetup.exe)**. Install it first on a fresh Windows. Windows warns about it because it isn't signed with a paid certificate: More info, then Run anyway.

| Folder | What it holds |
|---|---|
| `Core` | Who added what, protection rules, backup and removal. No Windows calls except plain files, so it can be tested anywhere |
| `Windows` | Listens to Windows' own file, process and network events (ETW), compares the registry, services, startup entries and tasks around each install, cleans, and controls startup |
| `App` | The app: a window with the pages in `App/ui`, and an icon next to the clock. Keeps watching when the window is closed |
| `Tracker` | `footprint-cli.exe`, the same engine from the command line, used by the tests |
| `Tests` | Fast tests, plus `windows.ps1` and `app.ps1`, which install real programs and the app itself on GitHub's throwaway Windows machine |

Command line: `footprint-cli watch`, `list`, `show <program>`, `find <text>`, `history`, `uninstall <program>`, `restore <backup>`. Needs administrator rights.

## Safety rules

- Only exact things that were recorded are deleted, never a whole folder. A folder goes only once it is empty.
- Everything is backed up first (`C:\ProgramData\Footprint\Backups`). If the backup fails, nothing is deleted.
- Never deleted: the Windows folder, files that were there before, files two programs use, saves, and your own folders such as Documents. Files you added yourself are kept unless you pick them.

## Limits

- Cleanup is final. It is not backed up.
- Google Drive backup copies into the folder of the Google Drive app for Windows, which does the uploading.
- Programs installed before Footprint, or while it is not running, are not fully known.
- A program without "setup" or "install" in its name is only seen as an installer when it runs from Downloads.
- A restored Windows service runs again after the next restart.
