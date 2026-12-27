# Footprint as a cleaning app

**Why.** Eddy asked to stop following what programs install, and to make Footprint a cleaning app with statistics of the computer and its apps. The approved example is the look, and its made-up PC is the contract between the pages and the app.

**Goals.** Free space in one press. Show what the PC has and how it does. Warn about driver and app updates. Damage nothing.

**Not goals.** Registry cleaning, "speed boosts", installing drivers, keeping setup files, recording installs, undo.

## Approaches

1. *Delete everything by our own rules.* Fast, but Windows' own folders have hard links and protected parts. Rejected for those.
2. *Only drive Windows' own tools.* Safe, but blind to browsers, Discord and graphics caches, and slow.
3. *Both* (chosen): our own rules for a short, fixed list of folders, Windows' tools for Windows' own things.

## Decisions

- **State** is one small JSON file in `C:\ProgramData\Footprint`, closed to everyone but administrators. The old records, backups and installers are left where they are.
- **Deleting** opens the file itself, asks Windows for its real path, and deletes through that same handle. A folder swapped for a link in between can't lead it elsewhere, which matters because Footprint runs as administrator in folders any program can write to.
- **Windows.old**: Disk Cleanup first, because it also tidies what belongs to it. What it leaves behind goes afterwards, with links deleted as links.
- **Drive picture**: Windows' store of parts mostly holds second names of files counted elsewhere, so DISM is asked for its real size. Measured once a day in the background.
- **winget** has no stable output for scripts. Its table is read by where the header's words start, so it works in any language. Shortened ids are completed from `winget export`, and left out when they could mean two apps.
- **Drivers** come from Windows Update's own search, matched by hardware id. Windows Update rarely has the newest graphics driver, so one older than 6 months gets a reminder with the maker's page.
- **Schedule**: one daily task instead of a program that keeps running.
- **The window** (changed Dec 27, Eddy's wish): the look follows Kaspersky's Windows app, with Footprint's own name and icon. It opens as a compact 980 by 660 rectangle that can't be maximized. The page draws the title strip itself; Windows keeps the border, the shadow and resizing at the sides and bottom.
