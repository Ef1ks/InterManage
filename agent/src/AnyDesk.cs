using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;

namespace Intermanage.Agent;

/// <summary>
/// Pomoc zdalna przez AnyDeska (od 1.16.0): RetiloDesk.exe (dawniej IntermanageDesk.exe) w Dokumentach, AnyDesk pod naszą
/// nazwą z „Do pobrania”. Nazwa pliku nie ma znaczenia: ID czytamy z folderu ustawień AnyDeska.
/// Działa tylko po uruchomieniu, a agent sam programów nie uruchamia (SentinelOne wyłączał agenta za takie zachowania),
/// więc prośbę z serwera przekazuje AutoJob plikiem <c>makra\anydesk.start</c>, jak makra. Agent tylko czyta ID AnyDeska z jego pliku ustawień
/// (<c>ad.anynet.id=</c> w <c>system.conf</c>) i nic w AnyDesku nie zmienia.
/// </summary>
internal static class AnyDesk
{
    /// <summary>AutoJob, który uruchamia AnyDeska na prośbę agenta.</summary>
    public static readonly Version PlayerFrom = new(0, 91);

    private static readonly Regex IdLine = new(@"^\s*ad\.anynet\.id\s*=\s*(\d{6,12})\s*$",
        RegexOptions.Multiline | RegexOptions.CultureInvariant);

    private static string StartFile => Path.Combine(AgentSettings.Folder, "makra", "anydesk.start");

    private static string? cachedPath;
    private static DateTime cachedWrite;
    private static string? cachedId;

    /// <summary>
    /// ID AnyDeska tego komputera albo null. IntermanageDesk.exe (AnyDesk pod naszą nazwą, uruchamiany bez instalacji)
    /// trzyma ustawienia w profilu użytkownika, zainstalowany AnyDesk w ProgramData. Folder ustawień może mieć dopisek
    /// (AnyDesk-…), więc bierzemy najświeższy system.conf z folderów AnyDesk*. Odczyt tylko po zmianie pliku.
    /// </summary>
    public static string? ReadId()
    {
        foreach (var path in ConfigFiles())
        {
            try
            {
                var write = File.GetLastWriteTimeUtc(path);
                if (path == cachedPath && write == cachedWrite && cachedId != null) return cachedId;
                var match = IdLine.Match(File.ReadAllText(path, Encoding.UTF8));
                cachedPath = path;
                cachedWrite = write;
                cachedId = match.Success ? match.Groups[1].Value : null;
                if (cachedId != null) return cachedId;
            }
            catch (Exception error) when (error is IOException || error is UnauthorizedAccessException)
            {
                // Plik zajęty przez AnyDeska: spróbujemy przy kolejnym sprawdzeniu.
            }
        }
        return null;
    }

    /// <summary>Pliki system.conf z folderów AnyDesk* w profilu i w ProgramData, od najświeższego.</summary>
    private static IEnumerable<string> ConfigFiles()
    {
        var found = new List<string>();
        foreach (var root in new[]
        {
            Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
            Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData),
        })
        {
            try
            {
                foreach (var folder in Directory.GetDirectories(root, "AnyDesk*", SearchOption.TopDirectoryOnly))
                {
                    var path = Path.Combine(folder, "system.conf");
                    if (File.Exists(path)) found.Add(path);
                }
            }
            catch (Exception error) when (error is IOException || error is UnauthorizedAccessException)
            {
            }
        }
        return found.OrderByDescending(File.GetLastWriteTimeUtc);
    }

    /// <summary>Prośba do AutoJob o uruchomienie AnyDeska (AutoJob kasuje plik po odczycie, starszy niż minuta pomija).</summary>
    public static void RequestStart(string token)
    {
        var path = StartFile;
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        File.WriteAllText(path, token, new UTF8Encoding(false));
        Log.Info("Pomoc zdalna: prośba o uruchomienie AnyDeska przekazana do RetiloDo");
    }
}
