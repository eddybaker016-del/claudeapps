# Footprint (Windows, in progress)

Keeps track of everything each program adds to a Windows PC, and removes it completely.

This is the engine, used from the command line for now. The app's screens come next.

| Folder | What it holds |
|---|---|
| `Core` | Who added what, protection rules, backup and removal. No Windows calls except plain files, so it can be tested anywhere |
| `Tracker` | `footprint.exe`: listens to Windows' own file and process events (ETW) and compares the registry, services, startup entries and tasks around each install |
| `Tests` | Fast tests, plus `windows.ps1`, which installs real programs on GitHub's throwaway Windows machine |

`footprint watch`, `list`, `show <program>`, `find <text>`, `history`, `uninstall <program>`, `restore <backup>`. Needs administrator rights.

## Safety rules

- Only exact things that were recorded are deleted, never a whole folder. A folder goes only once it is empty.
- Everything is backed up first (`C:\ProgramData\Footprint\Backups`). If the backup fails, nothing is deleted.
- Never deleted: the Windows folder, files that were there before, files two programs use, saves, and your own folders such as Documents. Files you added yourself are kept unless you pick them.

## Limits

- Programs installed before Footprint, or while it is not running, are not fully known.
- A program without "setup" or "install" in its name is only seen as an installer when it runs from Downloads.
- A restored Windows service runs again after the next restart.
