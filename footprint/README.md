# Footprint (Windows)

Keeps track of everything each program adds to a Windows PC, and removes it completely.

**[Download FootprintSetup.exe](https://github.com/eddybaker016-del/claudeapps/releases/download/footprint/FootprintSetup.exe)**. Install it first on a fresh Windows. Windows warns about it because it isn't signed with a paid certificate: More info, then Run anyway.

| Folder | What it holds |
|---|---|
| `Core` | Decides who made what, what is locked, and does backup, removal and undo. No Windows calls, so it can be tested anywhere |
| `Windows` | Listens to Windows' own file, process and network events (ETW), compares the registry, services, startup entries and tasks, cleans, and controls startup |
| `App` | The app: a window with the pages in `App/ui`, and an icon next to the clock. Keeps watching when the window is closed |
| `Tracker` | `footprint-cli.exe`, the same parts from the command line, used by the tests |
| `Tests` | Fast tests, plus `windows.ps1` and `app.ps1`, which install real programs and the app itself on GitHub's throwaway Windows machine |

Why it is built this way: [design](../docs/superpowers/specs/2026-12-24-footprint-remake-design.md).

Command line: `footprint-cli watch`, `list`, `show <program>`, `find <text>`, `history`, `downloads`, `windows [part]`, `check <windows|programs|deep|file>`, `uninstall <program>`, `backups`, `restore <backup>`. Needs administrator rights.

## Safety rules

- Everything is recorded with how Footprint knows it: its setup made it, made while using it, added by you, made by another program, or not sure. Only what the program's own setup made is ticked for deletion.
- Only exact things that were recorded are deleted, never a whole folder. A folder goes only once it is empty.
- Everything is backed up first (`C:\ProgramData\Footprint\Backups`). If a backup fails or there is no space for it, nothing is deleted.
- Never deleted: the Windows folder, things that were there before, things two programs use, shared parts such as .NET, saves, your own folders, and anything outside Program Files, ProgramData, AppData and the program's own folder.
- What a downloaded program saves elsewhere, such as a film on D:, is not taken for a part of it. An unpacked program outside the usual folders with no uninstaller is listed as not sure.

## Windows page and security check

The Windows page lists what Windows itself has: folders, apps, features, services, startup, tasks and updates. It only looks.

The security check uses what is built into Windows and never repairs or deletes: signatures (`Get-AuthenticodeSignature`), the check of protected files (`sfc /verifyonly`), and a Microsoft Defender scan of one file (`MpCmdRun` without remediation). Footprint sends nothing anywhere. Defender follows the person's own Windows Security settings, which can include sending samples to Microsoft.

A good signature shows who made a file and that it wasn't changed since. It doesn't prove a file is safe, and a missing one doesn't make it bad.

## Limits

- Cleanup is final. It is not backed up.
- What a program's own uninstaller deletes is not backed up either.
- Documents a program saves outside its own places are not recorded at all.
- Games are nested under Steam, and addons under World of Warcraft. What Battle.net, Epic and GOG install elsewhere is not nested under them.
- A launcher that syncs saves writes them like any game file. Saves in folders with an unusual name can be ticked, so look at the list before you delete a game. The backup has them.
- Google Drive backup copies into the folder of the Google Drive app for Windows, which does the uploading.
- Programs installed before Footprint, or while it is not running, are not fully known. Lists made by version 0.1 are kept for viewing only.
- Downloads outside the Downloads folder are only seen when a well-known browser saves them while Footprint is running. A copy or moved file is recognised by its size and the time it was last changed, so not once it was edited.
- A program without "setup" or "install" in its name is only seen as an installer when it runs from Downloads.
- A restored Windows service runs again after the next restart.
