# Footprint remake: design

## Why
Footprint shows everything a program adds to a Windows PC and removes it completely. The first version guessed who owns a file, and its guesses could tick the owner's own documents, or a second program's files, for deletion. A tracker is only worth having if "remove" is safe to press. The remake replaces the ownership rules, not the idea.

## Goals
- Everything the first version offered: programs with nested Steam games, mods and WoW addons, files added by hand, complete uninstall with undo, cleanup, startup, saved installers with Google Drive copy, download history, disk space, before and after, alerts, not used lately, internet use.
- Nothing is ticked for deletion unless Footprint saw that program's own setup create it.
- Two programs never share one entry.

## Non-goals
A list of programs installed before Footprint, exporting the list, an Android version, signing the setup, choosing another backup drive.

## Failure even if it works
Deleting a personal file, a save, or something another program needs. Silent gaps: if watching stops or events are lost, the app says so.

## Approaches
1. **New core that records proof of ownership (chosen).** Every recorded thing carries where the knowledge came from. Only the strongest kind is ticked.
2. Patch the old core. Cheaper, but the mistakes are in its central rule ("whoever touched it owns it"), so each patch leaves the next case open.
3. Compare the whole disk before and after each install. No live events needed, but slow, and it blames the installer for everything else that happened meanwhile.

## Ownership
| Origin | Meaning | In the removal list |
|---|---|---|
| Setup | Written by the program's own setup (or by its launcher, such as Steam or CurseForge) | ticked |
| Program | Made by the program while being used, in AppData, ProgramData or its own folder. Files it makes anywhere else are not recorded | not ticked, can be ticked |
| You | Copied in by hand | not ticked, can be ticked. Ticked when removing a mod or addon that was itself added by hand |
| Other | Made by some other program | not ticked, can be ticked |
| Unsure | Cannot tell which install made it, or recorded by the old version | files can be ticked, everything else is locked |

Locked whatever the origin: was there before; used by another program; the Windows folder; shared parts (Common Files, Package Cache, dotnet, WebView2, Edge update); personal folders (all of a user's folder except AppData, and shortcuts a setup put on the desktop); saves; anything outside Program Files, ProgramData, AppData and the program's own folder.

- An install is the setup process and those children that work for it: Windows tools except Explorer, things run from Temp or from the setup's own folder, bundled setups. A browser or the program itself does not join.
- Outside Program Files, ProgramData, AppData and the Windows folder, a file counts only in the folder the uninstall entry names, or where the install put a program. Without an uninstall entry it is Unsure. Anything else an install writes there is not recorded.
- A file that was moved in as part of an older folder, or that replaced one, was there before. One the setup created is its own whatever date it carries. One that was deleted and made again during the install is Unsure.
- New registry keys, services, startup entries and tasks belong to an install only when they mention its files, its folder or its full name (never just the maker's name or one word of it), and were not made before it started. With several installs open, what matches none of them waits, and ends as Unsure.
- One install can register several programs (a game and Visual C++). Each gets its own entry. The one that covers most files gives the main entry its name. An entry that nothing connects to the install is not used. Known runtimes never do.
- An install is an update only with the same uninstall key, or the same name (without version) and folder. Folder alone counts only when one side has no uninstall key and the folder is specific.
- Things that appear later (first run) are matched every half hour, recorded, and alerted when they run by themselves.
- Folders moved in are read file by file.

## Removal and undo
Plan, check free space, back up into a `.partial` folder, rename it, delete, report. Any single failure is reported and the rest continues. Nothing under a linked folder is touched. A backup holds the whole program tree, so mods return as mods. Unfinished backups are shown as such and never block the others. Steam games are removed by Steam first.

## Other rules
- Recycle Bin is not ticked and asks first.
- A saved installer runs from the app only if it is byte for byte the file Footprint saved.
- The watcher restarts after an error and the app shows when it is not watching.
- Data folder: administrators only.
- Records of the old version are imported for viewing. They cannot be removed with Footprint, only taken off the list.

## Constraints
C# on .NET 10, WebView2 pages, same setup file, AppId, and fixed `footprint` release that is never "latest". Core has no Windows calls and is tested on any system. Real installs are tested on GitHub's Windows machine.

## Left to the builder
Names, file layout, wording on the pages, timings.
