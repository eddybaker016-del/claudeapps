# Footprint Remake Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Rebuild Footprint so only things with proof of ownership are ever ticked for deletion.

**Architecture:** `Core` decides (engine, rules, store, remover) and talks to the PC through `IPc`, `IDisk` and `ISystemItems`. `Windows` implements those and feeds events. `App` is a window over `Api`, which only calls Core and Windows. `Tracker` is the command line used by the real-install tests.

**Tech Stack:** C# / .NET 10, SQLite, TraceEvent (ETW), WebView2, xUnit, Inno Setup.

**Spec:** ../specs/2026-12-24-footprint-remake-design.md

## Global Constraints
- Core builds and its tests run on Linux. Warnings are errors.
- Only `Origin.Setup` is ticked by itself.
- Release tag `footprint`, `--latest=false`; AppId unchanged.
- Test first for everything in Core. Windows-only code is covered by `windows.ps1` and `app.ps1`.

## Review Focus
1. Documents saved outside `C:\Users` (another drive): never recorded for the program (Task 3).
2. Setup opens a browser at the end: the install still closes and downloads are not its files (Task 3).
3. Two setups at once: two entries, each with its own keys (Task 4).
4. Power loss during a backup: the other backups still list and restore (Task 5).
5. Tens of thousands of file events: linear time, and files are saved while other programs keep writing (Task 3).

### Task 1: Model, paths and rules
**Files:** `Core/Models.cs`, `Core/WinPath.cs`, `Core/Rules.cs`, `Core/Nested.cs`; test `Tests/RulesTests.cs`
**Produces:** `enum Origin { Setup, Program, You, Other, Unsure }`; `record Item(ItemKind Kind, string Path, Origin Origin, string AddedBy, DateTime At, bool Before = false)`; `Rules.Lock(Item x, TrackedProgram p, bool shared) : string?`; `Rules.Joins(string exe, string setup, bool madeBySetup) : bool`; `Rules.Generic(string folder) : bool`; `Rules.PlainName(string) : string`; `Rules.IsRuntime(string name) : bool`; `Rules.SafeRegistry(string) : bool`; `Rules.LocalAddress(object?) : bool`
- [ ] Tests for each locked place, each allowed place, joining children, generic folders, name without version. See them fail, implement, pass, commit.

### Task 2: Store
**Files:** `Core/Store.cs`; test `Tests/StoreTests.cs`
**Produces:** program ids that are never reused; `Add` ignores programs that are gone and lets Setup replace Unsure; owner lookups skip old records; `Import(string oldDb)`; alerts with an optional program; installer hashes.
- [ ] Tests: id not reused, add to a forgotten program is harmless, old records never own anything, import marks everything old. Fail, implement, pass, commit.

### Task 3: Engine, files
**Files:** `Core/Engine.cs`; test `Tests/EngineTests.cs`
**Consumes:** Task 1 and 2. **Produces:** `Engine(Store, IPc)` with `Seed, Started, Stopped, Created, Renamed, Deleted, EventsLost, Tick, Close, Prune, Background`.
- [ ] Tests: Review Focus 1, 2, 5; by-hand files; folder moved in; overwritten file; nesting incl. a second Steam library. Fail, implement, pass, commit.

### Task 4: Engine, identity
**Files:** `Core/Identity.cs`, `Core/Engine.cs`; test `Tests/IdentityTests.cs`
**Produces:** `Identity.MainFolder(IEnumerable<string>)`, `Identity.Mentions(...)`, choice of uninstall entry, update matching.
- [ ] Tests: vendor folder, D:\Games, two setups at once, bundled runtime, MSI upgrade with a new key, key made before the install, first-run startup entry. Fail, implement, pass, commit.

### Task 5: Remover and undo
**Files:** `Core/Remover.cs`, `Core/Disk.cs`; test `Tests/RemoverTests.cs` on real files in a temp folder
**Produces:** `Remover.Plan(long) : List<PlanLine>`; `PlanLine(Item Item, string? Lock, bool Tick)`; `Remove(long, ISet<string>, Action<int,int>?)`; `Backups()`; `Restore(string)`.
- [ ] Tests: ticks by origin, space check, failed backup deletes nothing, failed delete continues, linked folder refused, tree restored, unfinished backup listed. Fail, implement, pass, commit.

### Task 6: Windows side, command line
**Files:** `Windows/*`, `Tracker/Program.cs`, `Tests/windows.ps1`
- [ ] Implement `IPc`, `ISystemItems`, watcher that restarts, cleaner, startup, network, own uninstaller with cancel. `windows.ps1` adds: vendor pair, two setups at once, document saved by a program, folder moved in.

### Task 7: App, pages, setup
**Files:** `App/*`, `setup.iss`, `Tests/app.ps1`, `README.md`, workflow
- [ ] Pages show origin and locks, the full removal list, watching state, old records. `app.ps1` adds: install over a running copy, old database imported.

### Task 8: Independent review, fixes, merge, publish.
