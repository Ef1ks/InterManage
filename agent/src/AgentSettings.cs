using System;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using Microsoft.Win32;

namespace Intermanage.Agent;

/// <summary>
/// Ustawienia agenta w %LOCALAPPDATA%\Intermanage\Agent\settings.json: adres serwera i klucz agenta zaszyfrowany DPAPI
/// (CurrentUser), więc na innym koncie albo komputerze kopia pliku nic nie daje. Autostart tylko przez klucz Run
/// użytkownika (HKCU), wyłączany w menu ikony.
/// </summary>
internal sealed class AgentSettings
{
    public const string DefaultServer = "https://intermanage.pl";
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string RunValue = "Intermanage Agent";
    private static readonly byte[] Entropy = Encoding.UTF8.GetBytes("Intermanage.Agent.v1");

    public static string Folder =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Intermanage", "Agent");

    private static string FilePath => Path.Combine(Folder, "settings.json");

    public string ServerUrl { get; set; } = DefaultServer;

    /// <summary>Klucz agenta zaszyfrowany DPAPI (Base64).</summary>
    public string? ProtectedKey { get; set; }

    [JsonIgnore]
    public bool HasKey => !string.IsNullOrEmpty(ProtectedKey);

    /// <summary>Klucz jawnie tylko w pamięci; do pliku idzie wyłącznie ProtectedKey.</summary>
    [JsonIgnore]
    public string? Key
    {
        get => Unprotect(ProtectedKey);
        set => ProtectedKey = Protect(value?.Trim());
    }

    /// <summary>
    /// Program, przy którym agent już zapytał o start z Windows z jego miejsca (np. ARetilo.exe po IntermanageAgent.exe):
    /// pyta raz, odmowa zostaje.
    /// </summary>
    public string? AutostartAskedFor { get; set; }

    /// <summary>Hasło Mercalys zaszyfrowane DPAPI (Base64): makro aktualizacji danych samo loguje się do Mercalys.</summary>
    public string? ProtectedMercalysPassword { get; set; }

    [JsonIgnore]
    public bool HasMercalysPassword => !string.IsNullOrEmpty(ProtectedMercalysPassword);

    [JsonIgnore]
    public string? MercalysPassword
    {
        get => Unprotect(ProtectedMercalysPassword);
        set => ProtectedMercalysPassword = Protect(value);
    }

    /// <summary>
    /// Przy starcie agenta (logowanie do Windows) raporty Importu danych, których plik w folderze nie jest z dzisiaj,
    /// aktualizuje makro z Mercalys. Domyślnie włączone.
    /// </summary>
    public bool UpdateOnStart { get; set; } = true;

    /// <summary>
    /// Na ilu Mercalys naraz idzie aktualizacja danych (1-3, od 1.14.0): Mercalys długo przygotowuje raport, więc kilka
    /// okien robi raporty równolegle (AutoJob od 0.73 uruchamia brakujące okna i przełącza się między nimi).
    /// </summary>
    public int MercalysCount { get; set; } = 1;

    /// <summary>Ten komputer zapisuje pliki dla programu sklepu (wyłączone: inny komputer albo przeglądarka).</summary>
    public bool SaveFiles { get; set; } = true;

    /// <summary>Ten komputer bierze makra zlecone z przeglądarki i automatyczne (aktualizacja danych osobno).</summary>
    public bool AllowMacros { get; set; } = true;

    /// <summary>Powiadomienie przy zegarze, gdy wszystkie dzisiejsze raporty sklepu są wgrane (od 1.15.0).</summary>
    public bool NotifyDataUpdated { get; set; } = true;

    /// <summary>Dzień (RRRR-MM-DD), z którego to powiadomienie już się pokazało: raz dziennie, także po restarcie.</summary>
    public string? DataUpdateNotifiedOn { get; set; }

    private static string? Protect(string? value) => string.IsNullOrEmpty(value)
        ? null
        : Convert.ToBase64String(ProtectedData.Protect(Encoding.UTF8.GetBytes(value), Entropy,
            DataProtectionScope.CurrentUser));

    private static string? Unprotect(string? value)
    {
        if (string.IsNullOrEmpty(value)) return null;
        try
        {
            return Encoding.UTF8.GetString(ProtectedData.Unprotect(Convert.FromBase64String(value), Entropy,
                DataProtectionScope.CurrentUser));
        }
        catch (Exception error) when (error is CryptographicException || error is FormatException)
        {
            return null;
        }
    }

    public static AgentSettings Load()
    {
        try
        {
            if (File.Exists(FilePath))
            {
                var loaded = JsonSerializer.Deserialize<AgentSettings>(File.ReadAllText(FilePath, Encoding.UTF8));
                if (loaded != null) return loaded;
            }
        }
        catch (Exception error)
        {
            Log.Warn("Nie udało się odczytać ustawień: " + error.Message);
        }
        return new AgentSettings();
    }

    public void Save()
    {
        Directory.CreateDirectory(Folder);
        var temp = FilePath + ".tmp";
        File.WriteAllText(temp, JsonSerializer.Serialize(this, new JsonSerializerOptions { WriteIndented = true }),
            Encoding.UTF8);
        if (File.Exists(FilePath)) File.Replace(temp, FilePath, null);
        else File.Move(temp, FilePath);
    }

    /// <summary>Adres serwera bez końcowego ukośnika; tylko https (lokalnie dla testów także http://localhost).</summary>
    public static string? NormalizeServer(string value)
    {
        var text = (value ?? "").Trim().TrimEnd('/');
        if (!Uri.TryCreate(text, UriKind.Absolute, out var uri)) return null;
        if (uri.Scheme == Uri.UriSchemeHttps) return text;
        return uri.Scheme == Uri.UriSchemeHttp && uri.IsLoopback ? text : null;
    }

    public static bool Autostart => AutostartPath != null;

    /// <summary>Program uruchamiany z Windows (null = autostart wyłączony).</summary>
    public static string? AutostartPath
    {
        get
        {
            using var key = Registry.CurrentUser.OpenSubKey(RunKey, false);
            return (key?.GetValue(RunValue) as string)?.Trim().Trim('"');
        }
        set
        {
            using var key = Registry.CurrentUser.CreateSubKey(RunKey, true);
            if (key == null) return;
            if (value != null) key.SetValue(RunValue, "\"" + value + "\"");
            else key.DeleteValue(RunValue, false);
        }
    }

}
