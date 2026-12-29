using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Media;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Win32;

namespace Intermanage.Agent;

/// <summary>
/// Makra zlecone z przeglądarki na wolnym komputerze sklepu (od 1.7.0). Agent zgłasza stan komputera (bezczynność,
/// blokada ekranu, odtwarzacz, trwające makro) krótkim żądaniem tylko przy zmianie, a makro dostaje strumieniem, gdy
/// serwer wybierze ten komputer (od 1.18.0; 1.9.0-1.17.x długim żądaniem, wcześniej pytał co 3 s). Serwer
/// proponuje makro najdłużej nieużywanemu. Wtedy okno odlicza; „Anuluj” oddaje zlecenie kolejnemu komputerowi. Ruch myszy nie anuluje: drgająca mysz albo sięganie
/// po przycisk zamykały okno od razu (07 w 10023, 24.11.2026). Czas odliczania podaje serwer
/// (2 s dla każdego makra), bez względu na to, czy ktoś przy komputerze pracuje (od 1.10.1). Wyjątek: zmiany
/// cen (od 1.11.0) ruszają dopiero po 2 s bez ruchu, a drżenie myszy o kilka pikseli się nie liczy (<see cref="InputWatch"/>).
///
/// Makro składa serwer, wykonuje je odtwarzacz (schowek i lewy Alt+E, jak przy aktualizacji danych). Wynik i zebrane
/// kody odtwarzacz zapisuje w pliku, na który wskazuje pierwsza linia makra (<c>#RESULT|id</c>, od 0.64; starszy
/// odtwarzacz wyniku nie zapisze, więc komputer z nim nie bierze makr).
/// </summary>
internal sealed class RemoteMacros : IDisposable
{
    /// <summary>Zmiany stanu sprawdzamy na komputerze, bez pytania serwera.</summary>
    private static readonly TimeSpan StateCheckEvery = TimeSpan.FromSeconds(2);
    private static TimeSpan WaitAfterError => Limits.Seconds("serverRetrySeconds", 20, 5, 600);
    private static readonly TimeSpan PlayerCheckEvery = TimeSpan.FromSeconds(10);
    private static readonly TimeSpan PlayerSearchEvery = TimeSpan.FromSeconds(30);
    private static readonly Version NeededPlayer = MacroPlayback.ResultsFrom;
    private static int InUseSeconds => Limits.Count("inUseSeconds", 120, 10, 3600);
    /// <summary>Tyle najwyżej odliczanie czeka na chwilę bez ruchu (serwer czeka na start 30 s), potem makro odkładamy.</summary>
    private static TimeSpan LongestHold => Limits.Seconds("holdSeconds", 20, 2, 25);

    private readonly AgentHost host;
    private readonly Control ui;
    private readonly Func<AgentSettings> settings;
    private volatile bool sessionLocked;
    private volatile bool playerReady;
    private volatile string? playerVersion;
    private volatile bool anydeskReady;
    private string? remoteHelpHandled;
    private DateTime playerCheckedAt = DateTime.MinValue;
    private string? current;
    /// <summary>
    /// Makro, które ten komputer właśnie skończył: spóźniona wiadomość z nim nie otwiera okna drugi raz. Tylko przez
    /// chwilę, bo zlecenie oddane („Anuluj”) może po kolejce wrócić do tego komputera z tym samym id.
    /// </summary>
    private string? lastOffer;
    private DateTime lastOfferUntil;
    private readonly object offerGate = new();
    private bool problemLogged;
    /// <summary>Strumień połączył się od nowa: serwer (np. po restarcie) musi znowu poznać stan komputera.</summary>
    private volatile bool reportNow = true;

    public RemoteMacros(AgentHost host, Control ui, Func<AgentSettings> settings)
    {
        this.host = host;
        this.ui = ui;
        this.settings = settings;
    }

    public void Start(CancellationToken cancel)
    {
        this.cancel = cancel;
        SystemEvents.SessionSwitch += OnSessionSwitch;
        host.StreamConnected += OnStreamConnected;
        host.MacroPushed += OnMacroPushed;
        Task.Run(() => LoopAsync(cancel));
    }

    private CancellationToken cancel;

    private void OnStreamConnected() => reportNow = true;

    private void OnMacroPushed(MacroPoll answer)
    {
        var api = host.Api;
        if (api != null) Handle(api, answer, cancel);
    }

    private void OnSessionSwitch(object sender, SessionSwitchEventArgs e)
    {
        switch (e.Reason)
        {
            case SessionSwitchReason.SessionLock:
            case SessionSwitchReason.ConsoleDisconnect:
            case SessionSwitchReason.RemoteDisconnect:
                sessionLocked = true;
                break;
            case SessionSwitchReason.SessionUnlock:
            case SessionSwitchReason.ConsoleConnect:
            case SessionSwitchReason.RemoteConnect:
            case SessionSwitchReason.SessionLogon:
                sessionLocked = false;
                break;
        }
    }

    private bool Locked => sessionLocked;

    /// <summary>
    /// Stan komputera sprawdzamy u siebie co 2 s, a serwerowi zgłaszamy go tylko przy zmianie i po każdym połączeniu
    /// strumienia (od 1.18.0; wcześniej każde zgłoszenie było długim czekaniem na makro). Makra przychodzą strumieniem
    /// (<see cref="OnMacroPushed"/>) albo w odpowiedzi na zgłoszenie.
    /// </summary>
    private async Task LoopAsync(CancellationToken cancel)
    {
        MachineState? reported = null;
        var reportedAt = DateTime.UtcNow;
        while (!cancel.IsCancellationRequested)
        {
            var wait = StateCheckEvery;
            try
            {
                var api = host.Api;
                if (api != null && host.Config != null && host.Streaming)
                {
                    var state = ReadState();
                    var force = reportNow;
                    if (force || reported == null
                        || state.DiffersFrom(reported, (int)(DateTime.UtcNow - reportedAt).TotalSeconds))
                    {
                        reportNow = false;
                        MacroPoll answer;
                        try
                        {
                            answer = await api.MachineStateAsync(state.IdleSeconds, state.Locked, state.PlayerReady,
                                state.PlayerVersion, state.Busy, state.AnydeskId, state.AnydeskReady,
                                remoteHelpHandled, cancel).ConfigureAwait(false);
                        }
                        catch
                        {
                            reportNow = true;
                            throw;
                        }
                        reported = state;
                        reportedAt = DateTime.UtcNow;
                        problemLogged = false;
                        Handle(api, answer, cancel);
                    }
                }
            }
            catch (OperationCanceledException) when (cancel.IsCancellationRequested)
            {
                return;
            }
            catch (Exception error)
            {
                // Stan połączenia pokazuje strumień; tu tylko jeden wpis na przerwę (albo serwer bez makr).
                if (!problemLogged) Log.Warn("Makra z przeglądarki: " + error.Message);
                problemLogged = true;
                wait = WaitAfterError;
            }
            try { await Task.Delay(wait, cancel).ConfigureAwait(false); }
            catch (OperationCanceledException) { return; }
        }
    }

    /// <summary>Makro albo prośba o AnyDeska (ze strumienia albo z odpowiedzi na zgłoszenie stanu).</summary>
    private void Handle(ApiClient api, MacroPoll answer, CancellationToken cancel)
    {
        // Wykonana prośba o AnyDeska: serwer zdejmie ją przy kolejnym zgłoszeniu stanu.
        if (HandleRemoteHelp(answer.RemoteHelp)) reportNow = true;
        var offer = answer.Offer;
        if (offer == null) return;
        lock (offerGate)
        {
            // To samo makro przychodzi strumieniem i w odpowiedzi na zgłoszenie stanu: bierzemy je raz.
            if (offer.Id == lastOffer && DateTime.UtcNow < lastOfferUntil) return;
            if (Interlocked.CompareExchange(ref current, offer.Id, null) != null) return;
        }
        _ = Task.Run(() => HandleAsync(api, offer, cancel));
    }

    private sealed class MachineState
    {
        public bool Locked;
        public bool Busy;
        public bool PlayerReady;
        public string? PlayerVersion;
        public int IdleSeconds;
        public string? AnydeskId;
        public bool AnydeskReady;

        public bool CanRun => PlayerReady && !Locked && !Busy;

        /// <summary>
        /// Zmiana, którą serwer ma znać od razu. Rosnącą bezczynność liczy sam, więc liczy się tylko ruch przy
        /// komputerze, który zgłosiliśmy jako wolny (albo stał się wolny w trakcie czekania). ID AnyDeska pojawia się
        /// zaraz po jego pierwszym uruchomieniu, a „Połącz zdalnie” na nie czeka.
        /// </summary>
        public bool DiffersFrom(MachineState reported, int waitedSeconds) => Locked != reported.Locked
            || Busy != reported.Busy || PlayerReady != reported.PlayerReady || PlayerVersion != reported.PlayerVersion
            || AnydeskId != reported.AnydeskId || AnydeskReady != reported.AnydeskReady
            || (IdleSeconds < InUseSeconds && reported.IdleSeconds + waitedSeconds >= InUseSeconds);
    }

    private MachineState ReadState()
    {
        CheckPlayer();
        return new MachineState
        {
            Locked = Locked,
            // Makro zlecone albo aktualizacja danych zajmuje bramkę.
            Busy = MacroRunner.Gate.CurrentCount == 0,
            PlayerReady = playerReady,
            PlayerVersion = playerVersion,
            IdleSeconds = MacroRunner.IdleSeconds(),
            AnydeskId = AnyDesk.ReadId(),
            AnydeskReady = anydeskReady,
        };
    }

    /// <summary>
    /// Prośba „Połącz zdalnie” z serwera: AutoJob uruchamia AnyDeska (plik w folderze makr). Ta sama prośba drugi raz
    /// nic nie robi; wykonaną odsyłamy w kolejnym czekaniu. True = nowa prośba (czekanie od razu, z nowym ID).
    /// </summary>
    private bool HandleRemoteHelp(string? token)
    {
        lock (offerGate)
        {
            if (string.IsNullOrEmpty(token) || token == remoteHelpHandled) return false;
            remoteHelpHandled = token;
        }
        try
        {
            AnyDesk.RequestStart(token!);
        }
        catch (Exception error)
        {
            Log.Warn("Pomoc zdalna: nie udało się przekazać prośby do RetiloDo: " + error.Message);
        }
        return true;
    }

    private void CheckPlayer()
    {
        // Bez odtwarzacza pełne szukanie rzadziej (przegląda wszystkie programy).
        if (DateTime.UtcNow - playerCheckedAt < (playerReady ? PlayerCheckEvery : PlayerSearchEvery)) return;
        playerCheckedAt = DateTime.UtcNow;
        var version = MacroRunner.FindPlayer()?.Version;
        // AnyDesk to nie makro: uruchomi go każdy AutoJob od 0.91, także przy makrach wyłączonych na tym komputerze.
        anydeskReady = version != null && version >= AnyDesk.PlayerFrom;
        // Makra wyłączone w ustawieniach komputera: serwer nie daje mu żadnego.
        if (!settings().AllowMacros) version = null;
        playerReady = version != null && version >= NeededPlayer;
        playerVersion = version == null ? null : version.Major + "." + version.Minor;
    }

    private async Task HandleAsync(ApiClient api, MacroOffer offer, CancellationToken cancel)
    {
        MacroForm? form = null;
        var gate = false;
        var started = false;
        try
        {
            if (!MacroRunner.Gate.Wait(0))
            {
                await api.MacroDeclineAsync(offer.Id, cancel).ConfigureAwait(false);
                return;
            }
            gate = true;
            Log.Info("Makro z przeglądarki: " + offer.Title + " (" + offer.RequestedBy + "), odliczanie");
            form = OnUi(() =>
            {
                var created = new MacroForm(offer);
                created.Show();
                SystemSounds.Exclamation.Play();
                return created;
            });
            if (!await CountdownAsync(form, offer, cancel).ConfigureAwait(false))
            {
                Log.Info("Makro z przeglądarki anulowane przy komputerze");
                form.CloseNow();
                await api.MacroDeclineAsync(offer.Id, cancel).ConfigureAwait(false);
                return;
            }
            var start = await api.MacroStartAsync(offer.Id, cancel).ConfigureAwait(false);
            started = true;
            form.Running(offer.Title);
            var startedAt = DateTime.UtcNow;
            var result = await MissingFilesAsync(start, cancel).ConfigureAwait(false)
                ?? await PlayAsync(offer.Id, start, cancel).ConfigureAwait(false);
            result = await SendFilesAsync(api, offer.Id, start, startedAt, result, cancel).ConfigureAwait(false);
            Log.Info("Makro z przeglądarki: " + (result.Ok ? "zakończone" : "błąd: " + result.Message));
            form.Finish(result.Ok, result.Message);
            await FinishAsync(api, offer.Id, result, cancel).ConfigureAwait(false);
        }
        catch (OperationCanceledException) when (cancel.IsCancellationRequested)
        {
        }
        catch (RejectedException error)
        {
            Log.Info("Makro z przeglądarki: " + error.Message);
            form?.CloseNow();
        }
        catch (Exception error)
        {
            Log.Error("Makro z przeglądarki", error);
            if (started)
            {
                form?.Finish(false, error.Message);
                await FinishAsync(api, offer.Id, new Result(false, error.Message), cancel).ConfigureAwait(false);
            }
            else
            {
                // Bez startu serwer sam przekaże zlecenie dalej.
                form?.CloseNow();
            }
        }
        finally
        {
            if (gate) MacroRunner.Gate.Release();
            lock (offerGate)
            {
                lastOffer = offer.Id;
                lastOfferUntil = DateTime.UtcNow.AddSeconds(30);
                Interlocked.Exchange(ref current, null);
            }
        }
    }

    /// <summary>
    /// Odliczanie zawsze 2 s (ustalenie z 4.12.2026: każde okno makra odlicza tyle samo, bez względu na serwer);
    /// false = anulowane („Anuluj”, zablokowany ekran albo ktoś cały czas pracuje).
    /// </summary>
    private async Task<bool> CountdownAsync(MacroForm form, MacroOffer offer, CancellationToken cancel)
    {
        var length = TimeSpan.FromSeconds(MacroRunner.CountdownSeconds);
        var giveUp = DateTime.UtcNow + LongestHold;
        var end = DateTime.UtcNow + length;
        var input = offer.HoldOnInput ? OnUi(() => new InputWatch()) : null;
        while (true)
        {
            if (input != null && OnUi(input.Touched))
            {
                if (DateTime.UtcNow >= giveUp) return false;
                end = DateTime.UtcNow + length;
            }
            var left = end - DateTime.UtcNow;
            if (left <= TimeSpan.Zero) return true;
            form.Countdown((int)Math.Ceiling(left.TotalSeconds));
            await Task.Delay(100, cancel).ConfigureAwait(false);
            if (form.Cancelled || Locked && !offer.IgnoreLock) return false;
        }
    }

    /// <summary>
    /// Ruch myszy albo klawiatury w trakcie odliczania. Znamy tylko chwilę ostatniego ruchu i położenie kursora (samych
    /// klawiszy nie czytamy: dla programu ochronnego sklepów to keylogger). Drgająca mysz zgłasza ruch bez przerwy, a
    /// kursor stoi w miejscu, więc przesunięcie o kilka pikseli się nie liczy; gdy kursor drga, liczy się tylko mysz.
    /// </summary>
    private sealed class InputWatch
    {
        private const int Jitter = 8;
        private uint lastInput = MacroRunner.LastInput();
        private System.Drawing.Point anchor = Cursor.Position;
        private bool trembling;

        public bool Touched()
        {
            var now = MacroRunner.LastInput();
            if (now == lastInput) return false;
            lastInput = now;
            var position = Cursor.Position;
            if (Math.Abs(position.X - anchor.X) > Jitter || Math.Abs(position.Y - anchor.Y) > Jitter)
            {
                anchor = position;
                return true;
            }
            if (position != anchor) trembling = true;
            return !trembling; // kursor ani drgnął, a ruch był: klawisz albo kliknięcie
        }
    }

    /// <summary>
    /// Pliki, które makro ma wczytać (zapisał je przed chwilą agent): bez nich makro nie rusza, żeby nie klikało po
    /// programie z pustym folderem. Dysk sieciowy innego komputera bywa pokazywany z opóźnieniem, stąd kilka prób.
    /// </summary>
    private static async Task<Result?> MissingFilesAsync(MacroStart start, CancellationToken cancel)
    {
        var required = start.RequiredFiles ?? new List<string>();
        if (required.Count == 0) return null;
        var missing = required;
        for (var attempt = 0; attempt < 5; attempt++)
        {
            if (attempt > 0) await Task.Delay(TimeSpan.FromSeconds(2), cancel).ConfigureAwait(false);
            try
            {
                missing = await Disk.Run(() => required.Where(path => !File.Exists(path)).ToList(),
                    TimeSpan.FromSeconds(30), cancel).ConfigureAwait(false);
            }
            catch (TimeoutException)
            {
                return new Result(false, "Folder z plikami nowych artykułów nie odpowiada na tym komputerze");
            }
            if (missing.Count == 0) return null;
        }
        return new Result(false, "W folderze nie ma plików do wczytania: "
            + string.Join(", ", missing.Select(Path.GetFileName)));
    }

    private async Task<Result> PlayAsync(string id, MacroStart start, CancellationToken cancel)
    {
        var playback = await MacroPlayback.StartAsync(ui, Guid.Parse(id), start.Macro, start.OpenLine,
            settings().MercalysPassword, cancel).ConfigureAwait(false);
        if (playback == null)
        {
            return new Result(false, "Odtwarzacz makr (RetiloDo) nie podjął makra. Na komputerze może być otwarte okno "
                + "poprzedniego makra.");
        }
        var until = DateTime.UtcNow.AddMinutes(Math.Max(1, start.TimeoutMinutes - 1));
        while (true)
        {
            await Task.Delay(500, cancel).ConfigureAwait(false);
            var read = playback.Check();
            if (read.State != MacroPlayback.PlayState.Running)
            {
                return new Result(read.State == MacroPlayback.PlayState.Ok, read.Text, read.Codes);
            }
            if (DateTime.UtcNow > until)
            {
                return new Result(false, "Makro nie skończyło się w wyznaczonym czasie. Sprawdź komputer w sklepie.");
            }
        }
    }

    /// <summary>Tu RetiloDo zapisuje raporty programu kasowego Market (ścieżkę podaje serwer, ale tylko ten folder).</summary>
    private const string MarketFolder = @"C:\Users\Public\Documents\Retilo\Market";

    /// <summary>
    /// Pliki zapisane przez makro (bony dostawy z bazy, raporty z Marketu), tylko z folderów z ustawień sklepu i tylko zapisane w trakcie
    /// tego makra. Idą przed wynikiem, bo po nim zlecenie jest zakończone; także po błędzie makra (pierwszy bon mógł
    /// się już zapisać).
    /// </summary>
    private async Task<Result> SendFilesAsync(ApiClient api, string id, MacroStart start, DateTime startedAt,
        Result result, CancellationToken cancel)
    {
        var problems = new List<string>();
        foreach (var upload in start.Uploads ?? new List<MacroUpload>())
        {
            var name = "";
            try
            {
                name = Path.GetFileName(upload.Path);
                var folder = (Path.GetDirectoryName(upload.Path) ?? "").TrimEnd('\\');
                var known = host.Config?.Folders.Values.Any(value =>
                    string.Equals(value.Trim().TrimEnd('\\'), folder, StringComparison.OrdinalIgnoreCase)) == true;
                var market = string.Equals(folder, MarketFolder, StringComparison.OrdinalIgnoreCase)
                    && (name.EndsWith(".pdf", StringComparison.OrdinalIgnoreCase)
                        || name.EndsWith(".csv", StringComparison.OrdinalIgnoreCase));
                if (!market && (!known || !name.EndsWith(".xlsx", StringComparison.OrdinalIgnoreCase)))
                {
                    problems.Add("Plik " + name + " jest spoza folderów sklepu");
                    continue;
                }
                var fresh = await Disk.Run(() => File.Exists(upload.Path)
                    && File.GetLastWriteTimeUtc(upload.Path) >= startedAt.AddMinutes(-2), TimeSpan.FromSeconds(30),
                    cancel).ConfigureAwait(false);
                if (!fresh) continue; // bon bez tego dostawcy albo makro padło wcześniej
                var content = await Disk.ReadWhenReady(upload.Path, cancel).ConfigureAwait(false);
                if (content == null)
                {
                    problems.Add("Nie udało się odczytać pliku " + name);
                    continue;
                }
                for (var attempt = 1; ; attempt++)
                {
                    try
                    {
                        await api.MacroFileAsync(id, upload.Key, name, content, cancel).ConfigureAwait(false);
                        Log.Info("Wysłano plik makra " + name + " (" + content.Length / 1024 + " KB)");
                        // Raport z Marketu ma nazwiska kasjerów, a serwer już go ma: na dysku nie zostaje.
                        if (market) await Disk.Run(() => { File.Delete(upload.Path); return true; }, TimeSpan.FromSeconds(30),
                            cancel).ConfigureAwait(false);
                        break;
                    }
                    catch (ServerUnavailableException) when (attempt < 4)
                    {
                        await Task.Delay(TimeSpan.FromSeconds(5 * attempt), cancel).ConfigureAwait(false);
                    }
                }
            }
            catch (Exception error) when (!(error is OperationCanceledException && cancel.IsCancellationRequested))
            {
                Log.Warn("Plik makra " + name + ": " + error.Message);
                problems.Add("Nie wysłano pliku " + name + ": " + error.Message);
            }
        }
        if (problems.Count == 0) return result;
        return new Result(false, (result.Message + "\n" + string.Join("\n", problems)).Trim(), result.Codes);
    }

    /// <summary>Wynik na serwer; przy braku połączenia ponawiamy, odrzucony (409) nie ma sensu.</summary>
    private static async Task FinishAsync(ApiClient api, string id, Result result, CancellationToken cancel)
    {
        for (var attempt = 0; attempt < 20; attempt++)
        {
            try
            {
                await api.MacroFinishAsync(id, result.Ok, result.Message, result.Codes, cancel).ConfigureAwait(false);
                return;
            }
            catch (RejectedException error)
            {
                Log.Warn("Makro z przeglądarki: serwer nie przyjął wyniku: " + error.Message);
                return;
            }
            catch (Exception error) when (!(error is OperationCanceledException))
            {
                Log.Warn("Makro z przeglądarki: wynik jeszcze niewysłany: " + error.Message);
            }
            try { await Task.Delay(5000, cancel).ConfigureAwait(false); }
            catch (OperationCanceledException) { return; }
        }
    }

    private sealed class Result
    {
        public Result(bool ok, string message, IReadOnlyList<string>? codes = null)
        {
            Ok = ok;
            Message = message;
            Codes = codes ?? new List<string>();
        }

        public bool Ok { get; }
        public string Message { get; }
        public IReadOnlyList<string> Codes { get; }
    }

    private T OnUi<T>(Func<T> action) => (T)ui.Invoke(action);

    public void Dispose()
    {
        SystemEvents.SessionSwitch -= OnSessionSwitch;
        host.StreamConnected -= OnStreamConnected;
        host.MacroPushed -= OnMacroPushed;
    }
}
