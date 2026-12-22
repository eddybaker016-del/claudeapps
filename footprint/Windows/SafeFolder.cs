using System.Security.AccessControl;
using System.Security.Principal;

namespace Footprint.Windows;

public static class SafeFolder
{
    /// Only administrators may change this folder: a planted backup could otherwise put files anywhere.
    public static void Make(string dir)
    {
        var s = new DirectorySecurity();
        s.SetAccessRuleProtection(true, false);
        const InheritanceFlags all = InheritanceFlags.ContainerInherit | InheritanceFlags.ObjectInherit;
        foreach (var (who, what) in new[] { (WellKnownSidType.BuiltinAdministratorsSid, FileSystemRights.FullControl), (WellKnownSidType.LocalSystemSid, FileSystemRights.FullControl), (WellKnownSidType.BuiltinUsersSid, FileSystemRights.ReadAndExecute) })
            s.AddAccessRule(new(new SecurityIdentifier(who, null), what, all, PropagationFlags.None, AccessControlType.Allow));
        s.SetOwner(new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null));
        var d = new DirectoryInfo(dir);
        if (d.Exists) d.SetAccessControl(s); else s.CreateDirectory(dir);
    }
}
