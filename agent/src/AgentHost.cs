using System;
using System.Threading;
using System.Threading.Tasks;

namespace Intermanage.Agent;

internal enum AgentState
{
    /// <summary>Zielona ikona: serwer i dyski odpowiadają.</summary>
    Working,
    /// <summary>Bursztynowa ikona: dysk albo serwer niedostępny (agent ponawia sam).</summary>
    Degraded,
    /// <summary>Czerwona ikona: serwer odrzucił klucz (trzeba wkleić nowy w Ustawieniach).</summary>
    KeyRejected,
    /// <summary>Agent jeszcze nie ma klucza.</summary>
    NotConfigured,
}

/// <summary>
/// Serce agenta: konfiguracja z serwera (<c>/hello</c> przy starcie i co 5 minut), jedno stałe połączenie z serwerem
/// (strumień SSE, od 1.18.0, <see cref="StreamLoopAsync"/>), zapis plików z kolejki (<see cref="FileSaver"/>),
/// pilnowanie folderów (<see cref="FolderWatcher"/>) i stan pokazywany przy ikonie.
///
/// Agent może działać na każdym komputerze sklepu: pliki z kolejki zapisuje każdy, a folderów pilnuje i dane
/// z Mercalys aktualizuje tylko główny agent (<see cref="IsLeader"/>, dzierżawa na serwerze). Gdy główny przestaje
/// odpowiadać, rolę przejmuje inny komputer, a komputer preferowany w Ustawieniach sklepu odbiera ją od razu.
/// </summary>
internal sealed class AgentHost : IDisposable
{
    private static readonly TimeSpan HelloEvery = TimeSpan.FromMinutes(5);
    /// <summary>
    /// Przy działającym strumieniu /hello rzadziej (od 1.19.0): rolę głównego agenta, stan danych, pliki i makra niesie
    /// strumień, a /hello daje tylko konfigurację (foldery, limity, nowa wersja), która zmienia się rzadko.
    /// </summary>
    private static TimeSpan HelloWhileStreaming => Limits.Seconds("helloSeconds", 540, 300, 3600);

    private readonly object gate = new();
    private CancellationTokenSource? running;
    private FolderWatcher? watcher;
    private PortalRunner? portal;
    private CancellationToken portalCancel;
    private string? lastProblem;

    public event Action? StateChanged;

    /// <summary>Pierwsza konfiguracja z serwera po starcie (np. aktualizacja danych przy starcie komputera).</summary>
    public event Action? Connected;

    /// <summary>Serwer podał obowiązującą wersję agenta (po każdym /hello; null = nie ma paczki agenta).</summary>
    public event Action<AgentUpdateInfo?>? UpdateOffered;
    /// <summary>
    /// Stan dzisiejszych danych sklepu z /hello albo z czekania na makra: kompletne albo <c>null</c> = jeszcze nie.
    /// </summary>
    public event Action<DataFreshness?>? DataUpdated;

    public void ReportDataUpdate(DataFreshness? freshness)
    {
        DataUpdated?.Invoke(freshness != null && freshness.Date.Length > 0 ? freshness : null);
    }

    /// <summary>Strumień połączył się (pierwszy raz albo od nowa): makra zgłaszają stan komputera od nowa.</summary>
    public event Action? StreamConnected;

    /// <summary>Makro albo prośba o AnyDeska ze strumienia.</summary>
    public event Action<MacroPoll>? MacroPushed;

    /// <summary>Strumień działa: sygnały plików i makr przychodzą same.</summary>
    public bool Streaming { get; private set; }

    /// <summary>Sygnał <c>files</c> ze strumienia: w kolejce sklepu czekają pliki.</summary>
    private readonly SemaphoreSlim filesSignal = new(0, 1);

    public void SignalFiles()
    {
        lock (filesSignal)
        {
            if (filesSignal.CurrentCount == 0) filesSignal.Release();
        }
    }

    /// <summary>Czeka na sygnał plików najwyżej <paramref name="limit"/>; true = sygnał przyszedł.</summary>
    public Task<bool> WaitForFilesAsync(TimeSpan limit, CancellationToken cancel) => filesSignal.WaitAsync(limit, cancel);

    /// <summary>Ten agent został albo przestał być głównym agentem sklepu.</summary>
    public event Action? LeadershipChanged;

    /// <summary>Główny agent sklepu: pilnuje folderów i aktualizuje dane z Mercalys.</summary>
    public bool IsLeader { get; private set; }

    public ApiClient? Api { get; private set; }
    public HelloResponse? Config { get; private set; }
    public AgentState State { get; private set; } = AgentState.NotConfigured;
    public string StatusText { get; private set; } = "Wklej klucz agenta w Ustawieniach";
    public string? LastActivity { get; private set; }

    private bool serverDown;
    private bool diskDown;

    /// <summary>Wyłączone w ustawieniach tego komputera: pliki zapisuje inny komputer albo przeglądarka.</summary>
    public bool SaveFiles { get; private set; } = true;

    public void Start(AgentSettings settings)
    {
        Stop();
        SaveFiles = settings.SaveFiles;
        var key = settings.Key;
        if (string.IsNullOrEmpty(key))
        {
            Set(AgentState.NotConfigured, "Wklej klucz agenta w Ustawieniach");
            return;
        }
        var cts = new CancellationTokenSource();
        var reports = new ReportUploader(this);
        var folders = new FolderWatcher(this, reports);
        var api = new ApiClient(settings.ServerUrl, key!);
        api.LeaderSeen += SetLeader;
        lock (gate)
        {
            Api = api;
            Config = null;
            running = cts;
            watcher = folders;
            portal = new PortalRunner(this);
            portalCancel = cts.Token;
        }
        var cancel = cts.Token;
        Set(AgentState.Degraded, "Łączenie z " + settings.ServerUrl + "…");
        Task.Run(() => HelloLoopAsync(cancel));
        Task.Run(() => StreamLoopAsync(cancel));
        Task.Run(() => new FileSaver(this).RunAsync(cancel));
        Task.Run(() => folders.RunAsync(cancel));
        Task.Run(() => reports.RunAsync(cancel));
    }

    public void Stop()
    {
        lock (gate)
        {
            running?.Cancel();
            running = null;
            Streaming = false;
            watcher?.Dispose();
            watcher = null;
            portal = null;
            Api?.Dispose();
            Api = null;
            Config = null;
        }
        SetLeader(false);
    }

    private void SetLeader(bool leader)
    {
        if (leader == IsLeader) return;
        IsLeader = leader;
        if (Api != null)
        {
            Log.Info(leader ? "Ten komputer jest głównym agentem sklepu: pilnuje folderów"
                : "Główny agent sklepu działa na innym komputerze: ten tylko zapisuje pliki");
        }
        Refresh();
        LeadershipChanged?.Invoke();
    }

    public void ScanNow() => watcher?.ScanNow();

    // --- Zamykanie dla nowej wersji: trwające zapisy i wysyłki kończą się, nowe już nie zaczynają ---

    private readonly object workGate = new();
    private int working;
    private bool draining;

    /// <summary>Zapis albo wysyłka, których nowa wersja nie może przerwać; null = agent się zamyka, nie zaczynać.</summary>
    public IDisposable? BeginWork()
    {
        lock (workGate)
        {
            if (draining) return null;
            working++;
            return new Work(this);
        }
    }

    /// <summary>Koniec nowych zapisów; czeka na trwające, najwyżej <paramref name="limit"/>.</summary>
    public async Task DrainAsync(TimeSpan limit)
    {
        lock (workGate) draining = true;
        var until = DateTime.UtcNow + limit;
        while (DateTime.UtcNow < until)
        {
            lock (workGate)
            {
                if (working == 0) return;
            }
            await Task.Delay(200).ConfigureAwait(false);
        }
    }

    private sealed class Work : IDisposable
    {
        private AgentHost? host;

        public Work(AgentHost host) => this.host = host;

        public void Dispose()
        {
            var ended = Interlocked.Exchange(ref host, null);
            if (ended == null) return;
            lock (ended.workGate) ended.working--;
        }
    }

    private async Task HelloLoopAsync(CancellationToken cancel)
    {
        var delay = TimeSpan.FromSeconds(2);
        while (!cancel.IsCancellationRequested)
        {
            var api = Api;
            if (api == null) return;
            try
            {
                var config = await api.HelloAsync(Program.Version, cancel);
                var first = Config == null;
                // Starszy serwer bez dzierżawy: każdy agent pilnuje folderów jak dotąd.
                SetLeader(config.Leader ?? true);
                Limits.Use(config.Limits);
                if (!string.IsNullOrWhiteSpace(config.MercalysPath)) MercalysPath.FromServer = config.MercalysPath!.Trim();
                Config = config;
                if (first)
                {
                    Log.Info("Połączono: sklep " + config.StoreNumber + ", agent " + config.AgentName);
                    Connected?.Invoke();
                }
                ServerOk();
                UpdateOffered?.Invoke(config.Update);
                ReportDataUpdate(config.DataUpdate);
                delay = TimeSpan.FromSeconds(2);
                await WaitForNextHelloAsync(cancel);
            }
            catch (OperationCanceledException) when (cancel.IsCancellationRequested)
            {
                return;
            }
            catch (InvalidKeyException error)
            {
                KeyRejected(error.Message);
                await SafeDelay(TimeSpan.FromMinutes(5), cancel);
            }
            catch (Exception error)
            {
                ServerProblem(error.Message);
                await SafeDelay(delay, cancel);
                delay = TimeSpan.FromSeconds(Math.Min(60, delay.TotalSeconds * 2));
            }
        }
    }

    /// <summary>
    /// Do następnego /hello: 5 minut bez strumienia, z działającym strumieniem <see cref="HelloWhileStreaming"/>.
    /// Strumień zerwany w trakcie czekania skraca je z powrotem do 5 minut.
    /// </summary>
    private async Task WaitForNextHelloAsync(CancellationToken cancel)
    {
        var started = DateTime.UtcNow;
        while (true)
        {
            await Task.Delay(TimeSpan.FromSeconds(15), cancel);
            var waited = DateTime.UtcNow - started;
            if (waited >= HelloWhileStreaming || (waited >= HelloEvery && !Streaming)) return;
        }
    }

    private static readonly Random Random = new();

    private static int Jitter(int min, int max)
    {
        lock (Random) return Random.Next(min, max);
    }

    /// <summary>Serwer pinguje strumień co 20 s; tyle ciszy znaczy zawieszone połączenie.</summary>
    private static TimeSpan StreamSilence => Limits.Seconds("streamSilenceSeconds", 65, 30, 600);

    /// <summary>
    /// Jedno stałe połączenie z serwerem: ping co 20 s (rola głównego agenta), sygnał plików, makra i stan danych.
    /// Zerwane łączy od nowa, z przerwą narastającą do minuty.
    /// </summary>
    private async Task StreamLoopAsync(CancellationToken cancel)
    {
        var delay = TimeSpan.FromSeconds(1);
        while (!cancel.IsCancellationRequested)
        {
            var api = Api;
            if (api == null) return;
            if (Config == null)
            {
                // Najpierw konfiguracja z /hello (foldery, limity), potem strumień.
                await SafeDelay(TimeSpan.FromMilliseconds(500), cancel);
                continue;
            }
            try
            {
                await api.StreamAsync(() =>
                {
                    Streaming = true;
                    delay = TimeSpan.FromSeconds(1);
                    ServerOk();
                    StreamConnected?.Invoke();
                }, OnStreamEvent, StreamSilence, cancel).ConfigureAwait(false);
            }
            catch (OperationCanceledException) when (cancel.IsCancellationRequested)
            {
                return;
            }
            catch (InvalidKeyException error)
            {
                Streaming = false;
                KeyRejected(error.Message);
                await SafeDelay(TimeSpan.FromMinutes(5), cancel);
                continue;
            }
            catch (Exception error)
            {
                if (Streaming) Log.Info("Połączenie z serwerem przerwane: " + error.Message + ", łączę od nowa");
                else ServerProblem(error.Message);
            }
            Streaming = false;
            // Losowy dodatek: po restarcie serwera (wdrożenie) komputery sklepu nie łączą się w tej samej chwili.
            await SafeDelay(delay + TimeSpan.FromMilliseconds(Jitter(1500, 6000)), cancel);
            delay = TimeSpan.FromSeconds(Math.Min(60, delay.TotalSeconds * 2));
        }
    }

    private void OnStreamEvent(string name, string data)
    {
        try
        {
            switch (name)
            {
                case "ping":
                    var ping = ApiClient.Parse<StreamPing>(data);
                    if (ping != null) SetLeader(ping.Leader);
                    break;
                case "files":
                    SignalFiles();
                    break;
                case "macro":
                    var macro = ApiClient.Parse<MacroPoll>(data);
                    if (macro != null) MacroPushed?.Invoke(macro);
                    break;
                case "data":
                    var fresh = ApiClient.Parse<StreamData>(data);
                    if (fresh != null) ReportDataUpdate(fresh.DataUpdate);
                    break;
                case "portal":
                    // Od 1.20.0: czeka sprawdzenie stron portalu Grupy Muszkieterów (tylko główny agent).
                    portal?.Signal(portalCancel);
                    break;
            }
        }
        catch (Exception error)
        {
            Log.Warn("Wiadomość " + name + " z serwera: " + error.Message);
        }
    }

    private static async Task SafeDelay(TimeSpan time, CancellationToken cancel)
    {
        try { await Task.Delay(time, cancel); } catch (OperationCanceledException) { }
    }

    public void ServerOk()
    {
        serverDown = false;
        Refresh();
    }

    public void DiskOk()
    {
        diskDown = false;
        Refresh();
    }

    public void ServerProblem(string message)
    {
        serverDown = true;
        Problem("Serwer niedostępny: " + message);
    }

    public void DiskProblem(string message)
    {
        diskDown = true;
        Problem(message);
    }

    public void KeyRejected(string message)
    {
        if (State != AgentState.KeyRejected) Log.Warn("Klucz odrzucony: " + message);
        Set(AgentState.KeyRejected, "Serwer odrzucił klucz agenta. Wklej nowy klucz w Ustawieniach.");
    }

    public void Saved(string fileName)
    {
        LastActivity = DateTime.Now.ToString("HH:mm:ss") + " zapisano " + fileName;
        Refresh();
    }

    public void Sent(string what)
    {
        LastActivity = DateTime.Now.ToString("HH:mm:ss") + " wysłano " + what;
        Refresh();
    }

    public void Scanned() => Refresh();

    private void Problem(string message)
    {
        if (message != lastProblem)
        {
            lastProblem = message;
            Log.Warn(message);
        }
        Set(AgentState.Degraded, message);
    }

    private void Refresh()
    {
        if (State == AgentState.KeyRejected && Config == null) return;
        if (serverDown || diskDown) return;
        lastProblem = null;
        var config = Config;
        var text = config == null
            ? "Łączenie…"
            : "Sklep " + config.StoreNumber + (!config.Enabled ? ": połączony, sklep pracuje przez przeglądarkę"
                : IsLeader ? ": działa (główny agent)" : ": działa (zapasowy, foldery pilnuje inny komputer)");
        Set(AgentState.Working, text);
    }

    private void Set(AgentState state, string text)
    {
        if (State == state && StatusText == text) return;
        State = state;
        StatusText = text;
        StateChanged?.Invoke();
    }

    public void Dispose() => Stop();
}
