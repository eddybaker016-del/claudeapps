using System.Security.AccessControl;
using System.Security.Principal;

namespace Footprint.Windows;

public static class SafeFolder
{
    /// Only administrators may open this folder. A planted backup could put files anywhere, and a real one may hold private things.
    public static void Make(string dir)
    {
        var s = new DirectorySecurity();
        s.SetAccessRuleProtection(true, false);
        foreach (var who in new[] { WellKnownSidType.BuiltinAdministratorsSid, WellKnownSidType.LocalSystemSid })
            s.AddAccessRule(new(new SecurityIdentifier(who, null), FileSystemRights.FullControl, InheritanceFlags.ContainerInherit | InheritanceFlags.ObjectInherit, PropagationFlags.None, AccessControlType.Allow));
        s.SetOwner(new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null));
        var d = new DirectoryInfo(dir);
        if (d.Exists) d.SetAccessControl(s); else s.CreateDirectory(dir);
    }
}
