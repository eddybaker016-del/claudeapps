using Footprint.Core;

namespace Footprint.Windows;

/// Where Footprint keeps what it remembers.
public static class Data
{
    public static string Folder => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "Footprint");
    public static StateFile Open() { SafeFolder.Make(Folder); return new(Path.Combine(Folder, "state.json")); }
}
