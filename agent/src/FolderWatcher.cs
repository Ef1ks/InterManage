using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace Intermanage.Agent;

/// <summary>
/// Pilnowanie folderów sklepu z konfiguracji (<c>watches</c>): pliki cen z kasy TRACEART (z podfolderem BACKUP), zmiany
/// cen CTRLPRIX (.traite0 → .TraiteN po wczytaniu przez program sklepu), dziennik ATHOS i foldery raportów Importu
/// danych (IMPORT_…: pliki, o które poprosi serwer, wysyła <see cref="ReportUploader"/>, a wgrane usuwa następnego dnia). Zmiany widzi od razu
/// (<see cref="FileSystemWatcher"/>), zbiera je z odbiciem 500 ms (Windows zgłasza jedną zmianę kilka razy) i wysyła
/// paczką: od 1.19.0 zbiera zmiany do <see cref="BatchWindow"/> (30 s), a raporty Importu danych (ktoś czeka na
/// aktualizację danych) i „Sprawdź teraz” wysyła od razu; pliki, o które poprosi serwer, wysyła od razu po odpowiedzi.
///
/// Na dysku sieciowym watcher potrafi przestać działać bez słowa albo zgłosić błąd (przepełniony bufor, zerwane
/// połączenie SMB), więc po błędzie jest odtwarzany z pełnym przeglądem folderu, a niezależnie od tego co 5 minut
/// idzie przegląd (nazwy, daty, rozmiary) jako uzgodnienie stanu z serwerem. Od 1.19.0 przegląd wysyła tylko pliki
/// nowe albo zmienione od ostatniej udanej wysyłki (folder PROTO ma tysiące plików CTRLPRIX, które się nie zmieniają:
/// dawniej co 5 minut trzy żądania po ~190 KB), a w całości idzie raz na <see cref="FullSendEvery"/> (godzinę), po
/// starcie, zmianie folderów, przejęciu roli głównego agenta, błędzie watchera i „Sprawdź teraz”. Raporty Importu
/// danych, dziennik ATHOS i nierozstrzygnięte pliki TRACEART idą w każdym przeglądzie, bo decyzja serwera zależy od
/// czasu (ponowienie po przerwie, usuwanie następnego dnia, nocna przerwa ATHOS), a nie tylko od zmiany pliku.
///
/// Folderów pilnuje tylko główny agent sklepu (<see cref="AgentHost.IsLeader"/>): pozostałe komputery wyłączają
/// watchery, a po przejęciu roli watchery wracają z pełnym przeglądem (serwer nie przyjmie drugi raz tego, co ma).
/// </summary>
internal sealed class FolderWatcher : IDisposable
{
    private static readonly TimeSpan Debounce = TimeSpan.FromMilliseconds(500);
    private static TimeSpan FullScanEvery => Limits.Seconds("folderScanSeconds", 300, 60, 3600);
    /// <summary>Przegląd w całości (bez pomijania niezmienionych plików) najrzadziej tak często.</summary>
    private static TimeSpan FullSendEvery => Limits.Seconds("folderFullSendSeconds", 3600, 300, 86_400);
    /// <summary>Zmiany czekają na wysyłkę najwyżej tyle, żeby kilka zmian poszło jednym żądaniem.</summary>
    private static TimeSpan BatchWindow => Limits.Seconds("eventBatchSeconds", 30, 0, 600);
    private const int MaxBuffered = 5000;
    /// <summary>~200 B na zdarzenie: paczka do ~400 KB (serwer przyjmuje najwyżej 5000 zdarzeń w żądaniu).</summary>
    private const int EventsPerRequest = 2000;
    private const int MaxSubfolderDepth = 3;
    /// <summary>
    /// Paczka cen z kasy: najwyżej 10 plików i 2 MB po spakowaniu, żeby przy wolnym łączu sklepu (200 kB/s) jedna
    /// wysyłka trwała kilkanaście sekund, a nie dłużej niż limit Cloudflare (ok. 100 s), i nie zatykała łącza na minuty.
    /// </summary>
    private static int PriceFilesPerUpload => Limits.Count("priceFilesPerUpload", 10, 1, 20);
    private static long PriceBytesPerUpload => Limits.Count("priceKilobytesPerUpload", 2048, 64, 20_480) * 1024L;
    /// <summary>Zakładka przy końcówce dziennika ATHOS: blok wysyłki mógł zacząć się przed poprzednim końcem pliku.</summary>
    private const int AthosOverlapBytes = 64 * 1024;

    private sealed class Root
    {
        public string Path = "";
        public bool Subfolders;
        public List<(WatchConfig Watch, Regex Pattern)> Watches = new();
        public FileSystemWatcher? Watcher;
    }

    private readonly AgentHost host;
    private readonly ReportUploader reports;
    private readonly ConcurrentDictionary<string, DateTime> changed = new(StringComparer.OrdinalIgnoreCase);
    private readonly List<FolderEvent> outbox = new();
    private readonly object outboxGate = new();
    /// <summary>Pliki TRACEART, których serwer już nie potrzebuje (wczytane albo pominięte): przegląd ich nie powtarza.</summary>
    private readonly HashSet<string> doneTraceart = new(StringComparer.OrdinalIgnoreCase);
    /// <summary>Ostatnio widziane pliki: nazwa → pełna ścieżka (TRACEART przenosi się do BACKUP).</summary>
    private readonly ConcurrentDictionary<string, string> paths = new(StringComparer.OrdinalIgnoreCase);
    private readonly SemaphoreSlim fullScanRequested = new(0, 1);
    /// <summary>Długość dziennika ATHOS przy ostatniej udanej wysyłce (ścieżka → bajty); kolejna wysyła tylko końcówkę.</summary>
    private readonly Dictionary<string, long> athosSent = new(StringComparer.OrdinalIgnoreCase);
    /// <summary>
    /// Co serwer już dostał (rodzaj|nazwa → rozmiar i data zmiany): przegląd pomija pliki bez zmian. Zmieniane tylko
    /// w pętli <see cref="RunAsync"/>.
    /// </summary>
    private readonly Dictionary<string, (long? Size, DateTimeOffset? Modified)> acknowledged =
        new(StringComparer.OrdinalIgnoreCase);
    private List<Root> roots = new();
    private string configSignature = "";
    private DateTime nextFullScan = DateTime.MinValue;
    private DateTime nextFullSend = DateTime.MinValue;
    /// <summary>Kiedy w pustej paczce pojawiło się pierwsze zdarzenie (od tego liczy się <see cref="BatchWindow"/>).</summary>
    private DateTime? firstQueuedAt;
    /// <summary>„Sprawdź teraz” albo zdarzenie, na które ktoś czeka: paczka idzie bez czekania.</summary>
    private volatile bool sendNow;

    public FolderWatcher(AgentHost host, ReportUploader reports)
    {
        this.host = host;
        this.reports = reports;
    }

    /// <summary>Pełny przegląd od razu (menu „Sprawdź teraz”).</summary>
    public void ScanNow()
    {
        nextFullScan = DateTime.MinValue;
        nextFullSend = DateTime.MinValue;
        sendNow = true;
        if (fullScanRequested.CurrentCount == 0)
        {
            try { fullScanRequested.Release(); } catch (SemaphoreFullException) { }
        }
    }

    public async Task RunAsync(CancellationToken cancel)
    {
        var sendDelay = TimeSpan.FromSeconds(1);
        var diskDelay = TimeSpan.FromSeconds(10);
        var nextDiskTry = DateTime.MinValue;
        while (!cancel.IsCancellationRequested)
        {
            var config = host.Config;
            var api = host.Api;
            if (config != null && api != null && !host.IsLeader)
            {
                StopWatching();
            }
            else if (config != null && api != null)
            {
                Reconfigure(config);
                try
                {
                    if (DateTime.UtcNow >= nextFullScan && DateTime.UtcNow >= nextDiskTry)
                    {
                        var ok = await FullScanAsync(cancel);
                        await CleanProductFilesAsync(config, cancel);
                        nextFullScan = DateTime.UtcNow + FullScanEvery;
                        if (ok)
                        {
                            diskDelay = TimeSpan.FromSeconds(10);
                        }
                        else
                        {
                            nextDiskTry = DateTime.UtcNow + diskDelay;
                            diskDelay = TimeSpan.FromSeconds(Math.Min(300, diskDelay.TotalSeconds * 2));
                        }
                    }
                    CollectChanged();
                    if (ReadyToSend() && await FlushAsync(api, cancel)) sendDelay = TimeSpan.FromSeconds(1);
                }
                catch (OperationCanceledException) when (cancel.IsCancellationRequested)
                {
                    return;
                }
                catch (InvalidKeyException error)
                {
                    host.KeyRejected(error.Message);
                }
                catch (Exception error)
                {
                    host.ServerProblem(error.Message);
                    await Wait(sendDelay, cancel);
                    sendDelay = TimeSpan.FromSeconds(Math.Min(60, sendDelay.TotalSeconds * 2));
                    continue;
                }
            }
            await Wait(TimeSpan.FromMilliseconds(250), cancel);
        }
    }

    private async Task Wait(TimeSpan time, CancellationToken cancel)
    {
        try { await fullScanRequested.WaitAsync(time, cancel); } catch (OperationCanceledException) { }
    }

    /// <summary>Ten komputer nie jest głównym agentem: bez watcherów i bez zaległych zdarzeń.</summary>
    private void StopWatching()
    {
        if (configSignature.Length == 0 && roots.Count == 0) return;
        DisposeWatchers();
        roots = new List<Root>();
        configSignature = "";
        changed.Clear();
        lock (outboxGate)
        {
            outbox.Clear();
            firstQueuedAt = null;
        }
        // Po odzyskaniu roli przegląd idzie w całości: w międzyczasie foldery pilnował inny komputer.
        acknowledged.Clear();
        nextFullSend = DateTime.MinValue;
        Log.Info("Pilnowanie folderów wyłączone: robi to główny agent sklepu");
    }

    /// <summary>Nowa konfiguracja z serwera: watchery od nowa, gdy zmieniły się foldery.</summary>
    private void Reconfigure(HelloResponse config)
    {
        var signature = string.Join("|", config.Watches.Select(w => w.Kind + ">" + w.Path + ">" + w.Subfolders + ">" + w.Pattern));
        if (signature == configSignature) return;
        configSignature = signature;
        DisposeWatchers();
        roots = config.Watches
            .Where(w => !string.IsNullOrWhiteSpace(w.Path))
            .GroupBy(w => w.Path.Trim().TrimEnd('\\'), StringComparer.OrdinalIgnoreCase)
            .Select(group => new Root
            {
                Path = group.Key,
                Subfolders = group.Any(w => w.Subfolders),
                Watches = group.Select(w => (w, new Regex(w.Pattern, RegexOptions.IgnoreCase | RegexOptions.CultureInvariant)))
                    .ToList(),
            })
            .ToList();
        foreach (var root in roots) StartWatcher(root);
        nextFullScan = DateTime.MinValue;
        nextFullSend = DateTime.MinValue;
        Log.Info("Pilnowane foldery: " + string.Join(", ", roots.Select(r => r.Path)));
    }

    private void StartWatcher(Root root)
    {
        try
        {
            if (!Directory.Exists(root.Path))
            {
                // Folder raportu Importu danych zakładamy sami: makro Mercalys nie zapisze pliku w brakującym folderze.
                var report = root.Watches.Any(w => w.Watch.Kind.StartsWith("IMPORT_", StringComparison.OrdinalIgnoreCase));
                if (!report || !TryCreate(root.Path))
                {
                    host.DiskProblem("Folder " + root.Path + " jest niedostępny");
                    return;
                }
            }
            var watcher = new FileSystemWatcher(root.Path)
            {
                IncludeSubdirectories = root.Subfolders,
                InternalBufferSize = 64 * 1024,
                NotifyFilter = NotifyFilters.FileName | NotifyFilters.LastWrite | NotifyFilters.Size,
            };
            watcher.Created += (_, e) => Touch(e.FullPath);
            watcher.Changed += (_, e) => Touch(e.FullPath);
            watcher.Renamed += (_, e) => Touch(e.FullPath);
            watcher.Error += (_, e) =>
            {
                Log.Warn("Pilnowanie folderu " + root.Path + " przerwane: " + e.GetException()?.Message);
                // Odtworzenie z pełnym przeglądem (zdarzenia z przepełnionego bufora przepadły).
                try { root.Watcher?.Dispose(); } catch { }
                root.Watcher = null;
                ScanNow();
            };
            watcher.EnableRaisingEvents = true;
            root.Watcher = watcher;
        }
        catch (Exception error)
        {
            host.DiskProblem("Nie udało się pilnować folderu " + root.Path + ": " + error.Message);
        }
    }

    private static bool TryCreate(string path)
    {
        try
        {
            Directory.CreateDirectory(path);
            Log.Info("Założono folder raportu " + path);
            return true;
        }
        catch (Exception error)
        {
            Log.Warn("Nie udało się założyć folderu " + path + ": " + error.Message);
            return false;
        }
    }

    private void Touch(string path) => changed[path] = DateTime.UtcNow;

    /// <summary>Zmiany starsze niż odbicie → zdarzenia do wysłania.</summary>
    private void CollectChanged()
    {
        var now = DateTime.UtcNow;
        foreach (var entry in changed.ToArray())
        {
            if (now - entry.Value < Debounce) continue;
            if (!changed.TryRemove(entry.Key, out _)) continue;
            var root = roots.FirstOrDefault(r => Inside(r, entry.Key));
            if (root == null) continue;
            var name = Path.GetFileName(entry.Key);
            FileInfo? info = null;
            try
            {
                info = new FileInfo(entry.Key);
                if (!info.Exists) info = null;
            }
            catch { info = null; }
            foreach (var (watch, pattern) in root.Watches)
            {
                if (!pattern.IsMatch(name) || (!watch.Subfolders && !DirectlyIn(root, entry.Key))) continue;
                if (info != null) paths[name] = info.FullName;
                Enqueue(new FolderEvent
                {
                    Kind = info == null ? "DELETED" : "CHANGED",
                    FolderKey = watch.Kind,
                    FileName = name,
                    Size = info?.Length,
                    Modified = info == null ? null : new DateTimeOffset(info.LastWriteTimeUtc),
                    At = DateTimeOffset.UtcNow,
                });
            }
        }
        // Watcher, który padł albo nie wystartował (dysk wrócił), próbujemy postawić od nowa.
        foreach (var root in roots.Where(r => r.Watcher == null)) StartWatcher(root);
    }

    /// <summary>
    /// Przegląd: pasujące pliki jako PRESENT (TRACEART bez tych, których serwer już nie chce). Poza przeglądem
    /// w całości (<see cref="nextFullSend"/>) pomija pliki, które serwer już dostał z tym rozmiarem i datą zmiany.
    /// </summary>
    private async Task<bool> FullScanAsync(CancellationToken cancel)
    {
        var ok = true;
        var full = DateTime.UtcNow >= nextFullSend;
        // Makro albo aktualizacja danych w toku: raporty Importu idą w każdym przeglądzie (serwer ponawia nieudane
        // wgranie po przerwie, a ktoś czeka na dane).
        var busy = MacroRunner.Gate.CurrentCount == 0;
        var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var root in roots)
        {
            List<FileInfo> files;
            try
            {
                files = await Disk.Run(() => List(root), TimeSpan.FromSeconds(60), cancel);
            }
            catch (Exception error) when (!(error is OperationCanceledException))
            {
                host.DiskProblem("Folder " + root.Path + " jest niedostępny: " + error.Message);
                ok = false;
                continue;
            }
            foreach (var info in files)
            {
                foreach (var (watch, pattern) in root.Watches)
                {
                    if (!pattern.IsMatch(info.Name) || (!watch.Subfolders && !DirectlyIn(root, info.FullName))) continue;
                    paths[info.Name] = info.FullName;
                    if (watch.Kind == "TRACEART")
                    {
                        lock (doneTraceart)
                        {
                            if (doneTraceart.Contains(info.Name)) continue;
                        }
                    }
                    var key = Key(watch.Kind, info.Name);
                    var modified = new DateTimeOffset(info.LastWriteTimeUtc);
                    seen.Add(key);
                    var always = watch.Kind == "TRACEART" || (busy && IsReport(watch.Kind));
                    if (!full && !always && acknowledged.TryGetValue(key, out var sent)
                        && sent.Size == info.Length && sent.Modified == modified) continue;
                    Enqueue(new FolderEvent
                    {
                        Kind = "PRESENT",
                        FolderKey = watch.Kind,
                        FileName = info.Name,
                        Size = info.Length,
                        Modified = modified,
                        At = DateTimeOffset.UtcNow,
                    });
                }
            }
        }
        if (ok)
        {
            // Plików, których już nie ma, serwer nie musi pamiętać: gdy wrócą, pójdą jak nowe.
            foreach (var gone in acknowledged.Keys.Where(k => !seen.Contains(k)).ToList()) acknowledged.Remove(gone);
            if (full)
            {
                nextFullSend = DateTime.UtcNow + FullSendEvery;
                Log.Info("Przegląd folderów w całości: " + seen.Count + " plików");
            }
            host.DiskOk();
        }
        host.Scanned();
        return ok;
    }

    private static string Key(string folderKey, string fileName) => folderKey + "|" + fileName;

    private static bool IsReport(string folderKey) =>
        folderKey.StartsWith("IMPORT_", StringComparison.OrdinalIgnoreCase);

    /// <summary>
    /// Czy wysłać paczkę teraz: „Sprawdź teraz”, raport Importu danych (czeka na niego aktualizacja danych) albo
    /// najstarsze zdarzenie czeka już <see cref="BatchWindow"/>.
    /// </summary>
    private bool ReadyToSend()
    {
        lock (outboxGate)
        {
            if (outbox.Count == 0)
            {
                sendNow = false;
                firstQueuedAt = null;
                return false;
            }
            if (sendNow || outbox.Any(e => IsReport(e.FolderKey))) return true;
            return firstQueuedAt == null || DateTime.UtcNow - firstQueuedAt.Value >= BatchWindow;
        }
    }

    /// <summary>
    /// Folder nowych artykułów czyści się codziennie: pliki z poprzednich dni (tylko nasze, po nazwie) główny agent
    /// usuwa. Ich treść zostaje w kolejce plików na serwerze.
    /// </summary>
    private static async Task CleanProductFilesAsync(HelloResponse config, CancellationToken cancel)
    {
        if (!config.Enabled || config.CleanProductFiles == false
            || !config.Folders.TryGetValue(FileSaver.ProductFileKey, out var folder)
            || string.IsNullOrWhiteSpace(folder)) return;
        try
        {
            await Disk.Run(() =>
            {
                var directory = new DirectoryInfo(folder.Trim());
                if (!directory.Exists) return 0;
                foreach (var file in directory.GetFiles("CADBEZP*.xls"))
                {
                    if (file.LastWriteTime.Date >= DateTime.Today) continue;
                    try
                    {
                        file.Delete();
                        Log.Info("Usunięto wczorajszy plik nowych artykułów " + file.Name);
                    }
                    catch (Exception error) when (error is IOException || error is UnauthorizedAccessException)
                    {
                        Log.Warn("Nie usunięto pliku " + file.Name + ": " + error.Message);
                    }
                }
                return 0;
            }, TimeSpan.FromSeconds(60), cancel);
        }
        catch (Exception error) when (!(error is OperationCanceledException && cancel.IsCancellationRequested))
        {
            Log.Warn("Czyszczenie folderu nowych artykułów: " + error.Message);
        }
    }

    private static List<FileInfo> List(Root root)
    {
        var result = new List<FileInfo>();
        Collect(new DirectoryInfo(root.Path), root.Subfolders ? MaxSubfolderDepth : 0, result);
        return result;
    }

    private static void Collect(DirectoryInfo folder, int depth, List<FileInfo> result)
    {
        result.AddRange(folder.EnumerateFiles());
        if (depth <= 0) return;
        foreach (var sub in folder.EnumerateDirectories())
        {
            try { Collect(sub, depth - 1, result); } catch (Exception error) when (error is IOException || error is UnauthorizedAccessException) { }
        }
    }

    private void Enqueue(FolderEvent folderEvent)
    {
        lock (outboxGate)
        {
            // Ta sama zmiana dwa razy w paczce: zostaje nowsza.
            outbox.RemoveAll(e => e.FolderKey == folderEvent.FolderKey
                && string.Equals(e.FileName, folderEvent.FileName, StringComparison.OrdinalIgnoreCase));
            if (outbox.Count == 0) firstQueuedAt = DateTime.UtcNow;
            outbox.Add(folderEvent);
            // Bez połączenia trzymamy najwyżej 5000 zdarzeń; resztę i tak uzgodni pełny przegląd.
            if (outbox.Count > MaxBuffered)
            {
                outbox.RemoveRange(0, outbox.Count - MaxBuffered);
                nextFullSend = DateTime.MinValue;
            }
        }
    }

    /// <summary>Wysyła zebrane zdarzenia; <c>true</c>, gdy nic nie zostało.</summary>
    private async Task<bool> FlushAsync(ApiClient api, CancellationToken cancel)
    {
        while (true)
        {
            List<FolderEvent> batch;
            lock (outboxGate)
            {
                if (outbox.Count == 0) return true;
                batch = outbox.Take(EventsPerRequest).ToList();
            }
            var response = await api.EventsAsync(batch, cancel);
            host.ServerOk();
            lock (outboxGate)
            {
                outbox.RemoveAll(batch.Contains);
                if (outbox.Count == 0)
                {
                    firstQueuedAt = null;
                    sendNow = false;
                }
            }
            foreach (var e in batch)
            {
                var key = Key(e.FolderKey, e.FileName);
                if (e.Kind == "DELETED") acknowledged.Remove(key);
                else acknowledged[key] = (e.Size, e.Modified);
            }
            // Plik, o który serwer poprosił, idzie w następnym przeglądzie jeszcze raz: gdy wysyłka niżej się nie uda,
            // serwer poprosi o niego znowu (po udanej odpowie, że już go ma).
            foreach (var request in response.Requests) acknowledged.Remove(Key(request.FolderKey, request.FileName));
            // TRACEART, o które serwer nie poprosił, już ma (albo ich nie chce): przegląd ich nie powtarza.
            var requested = new HashSet<string>(response.Requests.Select(r => r.FileName), StringComparer.OrdinalIgnoreCase);
            lock (doneTraceart)
            {
                foreach (var e in batch.Where(e => e.FolderKey == "TRACEART" && !requested.Contains(e.FileName)))
                {
                    doneTraceart.Add(e.FileName);
                }
            }
            await SendRequestedAsync(api, response.Requests, cancel);
            await DeleteImportedAsync(api, response.Deletes, cancel);
        }
    }

    /// <summary>
    /// Wgrane raporty Importu danych, które serwer każe usunąć (następnego dnia po wgraniu). Usuwa plik tylko, gdy ma
    /// dalej tę samą datę zmiany: nowszy raport zapisany pod tą samą nazwą zostaje.
    /// </summary>
    private async Task DeleteImportedAsync(ApiClient api, List<FileDelete> deletes, CancellationToken cancel)
    {
        foreach (var delete in deletes ?? new List<FileDelete>())
        {
            if (!paths.TryGetValue(delete.FileName, out var path)) continue;
            bool removed;
            try
            {
                removed = await Disk.Run(() =>
                {
                    var info = new FileInfo(path);
                    if (!info.Exists) return false;
                    var difference = Math.Abs((info.LastWriteTimeUtc - delete.Modified.UtcDateTime).TotalSeconds);
                    if (difference >= 1) return false;
                    info.Delete();
                    return true;
                }, TimeSpan.FromSeconds(60), cancel);
            }
            catch (Exception error) when (!(error is OperationCanceledException))
            {
                Log.Warn("Nie usunięto wgranego raportu " + path + ": " + error.Message);
                continue;
            }
            if (!removed) continue;
            paths.TryRemove(delete.FileName, out _);
            Log.Info("Usunięto wgrany raport " + path);
            try
            {
                await api.ReportRemovedAsync(delete.FolderKey, delete.FileName, delete.Modified, cancel);
            }
            catch (RejectedException)
            {
                // Historia na serwerze to tylko opis; plik i tak jest usunięty.
            }
        }
    }

    private async Task SendRequestedAsync(ApiClient api, List<FileRequest> requests, CancellationToken cancel)
    {
        var prices = new List<(string Name, byte[] Content)>();
        long bytes = 0;
        // Raporty Importu danych idą osobną kolejką w kawałkach (czyta je dopiero ona). Najpierw wszystkie, żeby błąd
        // wysyłki cen z kasy (rzuca wyjątek w pętli niżej) nie zostawiał próśb o raporty bez odpowiedzi.
        foreach (var request in requests)
        {
            if (!request.FolderKey.StartsWith("IMPORT_", StringComparison.OrdinalIgnoreCase)) continue;
            if (paths.TryGetValue(request.FileName, out var reportPath))
            {
                reports.Enqueue(request.FolderKey, request.FileName, reportPath);
            }
        }
        foreach (var request in requests)
        {
            if (request.FolderKey.StartsWith("IMPORT_", StringComparison.OrdinalIgnoreCase)) continue;
            if (!paths.TryGetValue(request.FileName, out var path)) continue;
            var content = await Disk.ReadWhenReady(path, cancel);
            if (content == null) continue;
            if (request.FolderKey == "ATHOS")
            {
                await SendAthosAsync(api, request.FileName, path, content, cancel);
                continue;
            }
            if (request.FolderKey != "TRACEART") continue;
            var packed = ApiClient.Gzip(content);
            if (prices.Count > 0 && (prices.Count >= PriceFilesPerUpload || bytes + packed.Length > PriceBytesPerUpload))
            {
                await UploadPricesAsync(api, prices, cancel);
                prices.Clear();
                bytes = 0;
            }
            prices.Add((request.FileName, packed));
            bytes += packed.Length;
        }
        if (prices.Count > 0) await UploadPricesAsync(api, prices, cancel);
    }

    /// <summary>
    /// Dziennik ATHOS tylko rośnie, więc po pierwszej wysyłce idzie sama końcówka od poprzedniego końca, z zakładką na
    /// blok wysyłki, który mógł zacząć się wcześniej (od początku wiersza). Plik krótszy niż poprzednio (nowy dziennik)
    /// idzie w całości. Serwer pomija wysyłki, które już zna, a końcówka bez wysyłek nie jest błędem.
    /// </summary>
    private async Task SendAthosAsync(ApiClient api, string name, string path, byte[] content, CancellationToken cancel)
    {
        long previous;
        lock (athosSent)
        {
            if (!athosSent.TryGetValue(path, out previous)) previous = 0;
        }
        var start = previous > 0 && content.Length >= previous ? Math.Max(0, (int)previous - AthosOverlapBytes) : 0;
        if (start > 0)
        {
            var newline = Array.IndexOf(content, (byte)10, start);
            start = newline < 0 ? 0 : newline + 1;
        }
        var part = start == 0 ? content : content.Skip(start).ToArray();
        DateTimeOffset modified;
        try { modified = new DateTimeOffset(File.GetLastWriteTimeUtc(path)); }
        catch { modified = DateTimeOffset.UtcNow; }
        await api.UploadAthosAsync(name, part, modified, true, cancel);
        lock (athosSent)
        {
            athosSent[path] = content.Length;
        }
        Log.Info("Wysłano dziennik ATHOS " + name + (start > 0 ? " (końcówka, " + part.Length + " B)" : ""));
        host.Sent("dziennik ATHOS");
    }

    private async Task UploadPricesAsync(ApiClient api, List<(string Name, byte[] Content)> files,
        CancellationToken cancel)
    {
        await api.UploadPriceFilesAsync(files, cancel);
        lock (doneTraceart)
        {
            foreach (var file in files) doneTraceart.Add(file.Name);
        }
        Log.Info("Wysłano pliki cen z kasy: " + files.Count);
        host.Sent("ceny z kasy (" + files.Count + ")");
    }

    private static bool Inside(Root root, string path) =>
        path.StartsWith(root.Path + "\\", StringComparison.OrdinalIgnoreCase);

    private static bool DirectlyIn(Root root, string path) =>
        string.Equals(Path.GetDirectoryName(path)?.TrimEnd('\\'), root.Path, StringComparison.OrdinalIgnoreCase);

    private void DisposeWatchers()
    {
        foreach (var root in roots)
        {
            try { root.Watcher?.Dispose(); } catch { }
            root.Watcher = null;
        }
    }

    public void Dispose() => DisposeWatchers();
}
