using Footprint.Core;
using Microsoft.Data.Sqlite;

namespace Footprint.Windows;

/// Where Footprint keeps its own things.
public static class Data
{
    public static string Folder => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "Footprint");
    public static string Backups => Path.Combine(Folder, "Backups");
    /// Saved installers are copied here before they start. Nobody else can change a file in this folder while it waits.
    public static string Run => Path.Combine(Folder, "Run");
    public static string DefaultInstallers => new DriveInfo("D") is { DriveType: DriveType.Fixed, IsReady: true } ? @"D:\Installers" : @"C:\Installers";

    /// Opens the records. The first version's file is copied over once, and left where it is.
    public static Store Open()
    {
        SafeFolder.Make(Folder);
        var file = Path.Combine(Folder, "records.db");
        Store s;
        try { s = new Store(file); }
        catch (SqliteException e) when (e.SqliteErrorCode is 11 or 26) // damaged: put it aside and start again rather than never start
        {
            File.Move(file, $"{file}.damaged-{DateTime.Now:yyyyMMdd-HHmmss}");
            s = new Store(file);
            s.Log(DateTime.UtcNow, "Footprint", "Its records were damaged, so it started a new list");
        }
        s.Import(Path.Combine(Folder, "footprint.db"));
        return s;
    }
    public static Remover Remover(Store s) => new(s, new WindowsItems(), new Disk(), Backups);
}
