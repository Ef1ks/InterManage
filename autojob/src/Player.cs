using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Windows.Forms;

namespace Intermanage.AutoJob;

/// <summary>Zatrzymanie makra (Esc, Stop, plik .stop od agenta): przerywa każde czekanie.</summary>
sealed class MacroStopped : Exception
{
    public MacroStopped() : base("Makro zatrzymane.") { }
}

/// <summary>Bon z listy WEBLIST (numer dokumentu i kod dostawcy).</summary>
sealed class WantedItem
{
    public WantedItem(string number, string code)
    {
        Number = number;
        Code = code;
    }

    public string Number { get; }
    public string Code { get; }
}

/// <summary>Kody zebrane przez WEBCOLLECT (i numery zamówień) w bieżącym makrze, do wyniku dla agenta.</summary>
sealed class Collected
{
    public List<string> Codes { get; } = new();
    public HashSet<string> Seen { get; } = new();
}

/// <summary>
/// Odtwarzanie makra: przeniesiona 1:1 logika PlayParts, PlayLanes i PlayMacro z player.ahk. Jeden obiekt na jedno
/// makro, w osobnym wątku STA (obiekty COM stron i Excela działają tylko w wątku, który je pobrał).
/// </summary>
sealed partial class Player
{
    static readonly Stopwatch Clock = Stopwatch.StartNew();

    readonly App app;
    volatile bool stopRequested;
    readonly object remoteLock = new();

    string RemoteId = "";
    bool RemoteFinished;
    bool PartMode;
    string PartError = "";
    string PartReport = "";
    readonly List<Workbook> FailedBooks = new();
    readonly List<IntPtr> FailedPdfs = new();
    HashSet<string>? PartExcelSeen;
    string ExcelSaveNote = "";
    PdfBatchState PdfBatch = new();
    /// <summary>
    /// #PDFAUTOCLOSE|okno PDF: w tym makrze czekanie na stronę albo element zamyka po drodze bony PDF. Mercalys po
    /// imporcie dostawy z bazy otwiera 2-3 bony po kolei i nie idzie dalej, póki program PDF działa (14.12.2026).
    /// </summary>
    string PdfAutoClose = "";
    Collected MacroCollected = new();
    // Kroki makra (#STEP|nazwa przed każdą pozycją, #ENDSTEPS po ostatniej): przy błędzie wynik mówi, ile kroków
    // skończyło się przed nim, a serwer wznawia makro od następnego.
    volatile int StepsTotal;
    volatile int StepIndex;
    volatile bool StepsEnded;
    volatile string StepName = "";

    sealed class PdfBatchState
    {
        public string Mode = "";
        public string Title = "";
        public int Every;
        public int Printed;
        public string Failed = "";
    }

    public Player(App app) => this.app = app;

    /// <summary>Zegar limitów makra: na powolnym komputerze (#SLOW) idzie wolniej, więc każdy limit trwa dłużej.</summary>
    static long Tick => Clock.ElapsedMilliseconds / Win.Slow;

    public bool IsRemote => RemoteId != "";

    /// <summary>Esc albo plik .stop: każde czekanie makra kończy się wyjątkiem.</summary>
    public void RequestStop() => stopRequested = true;

    /// <summary>Linia, którą makro właśnie wykonuje: do wyniku po Esc, żeby było wiadomo, na co czekało.</summary>
    public volatile string CurrentLine = "";

    void Pause(int ms)
    {
        if (stopRequested)
            throw new MacroStopped();
        if (ms > 0)
            Thread.Sleep(ms);
        if (stopRequested)
            throw new MacroStopped();
    }

    void Notify(string text, string title = App.Product) => app.Notify(text, title);

    // --- Wykonanie makra (RunMacro) i wynik dla agenta ---

    /// <summary>Wykonanie makra (Alt+E ze Schowka albo plik od agenta).</summary>
    public void Run(string macro)
    {
        var remote = Regex.Match(macro, @"^#RESULT\|([0-9a-f]{32})\s*$", RegexOptions.Multiline | RegexOptions.IgnoreCase);
        RemoteId = remote.Success ? remote.Groups[1].Value : "";
        RemoteFinished = false;
        Win.Slow = SlowFactor(macro);
        UiTrace.Clear();
        MacroCollected = new Collected();
        StepsTotal = Regex.Matches(macro, @"^[ \t]*#STEP\|",RegexOptions.Multiline | RegexOptions.IgnoreCase).Count;
        StepIndex = 0;
        StepsEnded = false;
        StepName = "";
        if (RemoteId != "")
            WriteRemote("RUNNING", "");
        try
        {
            PlayParts(macro);
            FinishRemote("OK", "");
        }
        catch (MacroStopped)
        {
            // Wynik i komunikat zapisał już ten, kto zatrzymał (Esc albo agent).
        }
        catch (Exception problem)
        {
            if (RemoteId == "")
                app.ShowResult(StepWhere() + "Błąd odtwarzacza: " + problem.Message, "Błąd makra", MessageBoxIcon.Error);
            else
                FinishRemote("ERROR", problem.Message);
        }
        finally
        {
            PartMode = false;
            CleanupCom();
        }
    }

    /// <summary>
    /// #SLOW|n: na tym komputerze czekanie na okna, strony i pliki oraz przerwy SLEEP trwają n razy dłużej. Serwer dopisuje
    /// to do makr komputera oznaczonego jako powolny; makra ze schowka biorą ostatnią wartość z makra od serwera.
    /// </summary>
    int SlowFactor(string macro)
    {
        var line = Regex.Match(macro, @"^[ \t]*#SLOW\|(\d{1,2})[ \t]*\r?$", RegexOptions.Multiline | RegexOptions.IgnoreCase);
        var saved = App.Setting("SlowFactor");
        if (!line.Success && RemoteId == "")
            return Ahk.IsInteger(saved) ? Math.Max(1, Math.Min(10, Ahk.Int(saved))) : 1;
        var factor = line.Success ? Math.Max(1, Math.Min(10, Ahk.Int(line.Groups[1].Value))) : 1;
        if (RemoteId != "" && saved != factor.ToString() && !(saved == "" && factor == 1))
            App.SaveSetting("SlowFactor", factor.ToString());
        return factor;
    }

    static void CleanupCom()
    {
        // Excel zamknięty przez Quit() znika dopiero, gdy nikt nie trzyma jego obiektów.
        GC.Collect();
        GC.WaitForPendingFinalizers();
        GC.Collect();
    }

    /// <summary>
    /// Okno makra. Makro zlecone przez agenta nie pokazuje okien (nikt by ich nie zamknął): treść idzie do pliku wyniku.
    /// Część z ponawianiem (PlayParts): o błędzie decyduje ona, a nie okno.
    /// </summary>
    void MacroBox(string text, string title = "", MessageBoxIcon icon = MessageBoxIcon.None)
    {
        if (PartMode)
        {
            if (Ahk.Eq(title, "Makro zakończone"))
                PartReport = text;
            else
                PartError = text;
            return;
        }
        if (RemoteId != "")
        {
            FinishRemote(Ahk.Eq(title, "Makro zakończone") ? "OK" : "ERROR", text);
            return;
        }
        text = (text + PageNotes).TrimStart('\n');
        if (Ahk.StartsWith(title, "Błąd makra"))
        {
            // Przebieg w nowym oknie Mercalys do wklejenia w zgłoszeniu; w dawnym oknie jest pusty.
            var trace = UiTrace.Report();
            if (trace != "")
            {
                App.SetClipboard(text + "\n\n" + trace);
                text += "\n\n(Przebieg makra skopiowany do Schowka.)";
            }
        }
        app.ShowResult(Ahk.Eq(title, "Makro zakończone") ? text : StepWhere() + text, title, icon);
    }

    /// <summary>Wynik makra zleconego przez agenta, tylko pierwszy (błąd nie może zostać nadpisany końcem makra).</summary>
    public void FinishRemote(string state, string text)
    {
        lock (remoteLock)
        {
            if (RemoteId == "" || RemoteFinished)
                return;
            RemoteFinished = true;
            text = (text + PageNotes).TrimStart('\n');
            // Pierwsza linia opisu, bo agent przycina długi opis od końca; serwer ją zdejmuje.
            if (state == "ERROR" && StepsTotal > 0)
                text = "#DONE|" + (StepsEnded ? StepsTotal : Math.Max(0, StepIndex - 1)) + "\n" + StepWhere() + text;
            WriteRemote(state, text);
        }
    }

    /// <summary>Plik wyniku: 1. linia stan (RUNNING, OK, ERROR), 2. zebrane kody po przecinku, dalej opis; przez plik tymczasowy.</summary>
    void WriteRemote(string state, string text)
    {
        string list;
        lock (MacroCollected)
            list = string.Join(",", MacroCollected.Codes);
        try
        {
            Directory.CreateDirectory(App.RemoteFolder);
            var temp = Path.Combine(App.RemoteFolder, RemoteId + ".tmp");
            File.WriteAllText(temp, state + "\n" + list + "\n" + text, new UTF8Encoding(false));
            var target = Path.Combine(App.RemoteFolder, RemoteId + ".txt");
            if (File.Exists(target))
                File.Delete(target);
            File.Move(temp, target);
        }
        catch { }
    }

    public string CurrentRemoteId => RemoteId;

    /// <summary>Gdzie stanęło makro z krokami, na początek opisu błędu ("" bez kroków).</summary>
    string StepWhere()
    {
        if (StepsTotal == 0)
            return "";
        if (StepsEnded)
            return "Wszystkie kroki (" + StepsTotal + ") zrobione, błąd przy zakończeniu makra.\n";
        if (StepIndex == 0)
            return "Zatrzymane przed pierwszym krokiem (z " + StepsTotal + ").\n";
        return "Zatrzymane na kroku " + StepIndex + " z " + StepsTotal + (StepName != "" ? ": " + StepName : "") + ".\n";
    }

    /// <summary>Linia #STEP: poprzedni krok skończony, w pliku wyniku i w podpowiedzi ikony widać bieżący.</summary>
    void StepStarted(string name)
    {
        StepIndex++;
        StepName = name;
        var text = "krok " + StepIndex + " z " + StepsTotal + (name != "" ? ": " + name : "");
        lock (remoteLock)
        {
            if (RemoteId != "" && !RemoteFinished)
                WriteRemote("RUNNING", text);
        }
        app.SetTip("Makro, " + text);
    }

    // --- Makro w częściach (#PART) ---

    sealed class Part
    {
        public string Name = "";
        public int Tries;
        public string Body = "";
        public string Alt = "";
    }

    sealed class Plan
    {
        public string Head = "";
        public List<Part> Parts = new();
        public string Tail = "";
    }

    /// <summary>
    /// Linie #PART|próby|nazwa zaczynają część (do następnej #PART albo #ENDPARTS), linie przed pierwszą #PART to początek.
    /// Część z błędem zaczyna się od nowa po sprzątnięciu komunikatów, skoroszytu i PDF-a, z początkiem i z linii #ALT.
    /// Nieudana do końca zostaje w podsumowaniu, a makro robi następne. Makro bez #PART działa jak zwykłe.
    /// </summary>
    void PlayParts(string rawClip)
    {
        if (!Regex.IsMatch(rawClip, @"^[ \t]*#PART\|\d+\|", RegexOptions.Multiline | RegexOptions.IgnoreCase))
        {
            PlayMacro(rawClip, null);
            return;
        }
        var plan = SplitParts(rawClip);
        var laneMatch = Regex.Match(plan.Head, @"^#LANES\|(\d+)", RegexOptions.Multiline | RegexOptions.IgnoreCase);
        if (laneMatch.Success && Ahk.Int(laneMatch.Groups[1].Value) > 1 && plan.Parts.Count > 1)
        {
            PlayLanes(plan, Math.Min(3, Ahk.Int(laneMatch.Groups[1].Value)));
            return;
        }
        var done = new StringBuilder();
        var failed = new StringBuilder();
        var clean = false; // ekran Mercalys jest taki, jak zostawiła go poprzednia udana część
        foreach (var part in plan.Parts)
        {
            var started = Tick;
            var attempt = 0;
            // Jedna lista „starych” skoroszytów na całą część: raport, który Mercalys oddał już po błędzie próby, jest
            // dla ponowienia nowy, a nie cudzy.
            PartExcelSeen = Ahk.Has(part.Body + part.Alt, "EXCELSAVE") ? ExcelSnapshot() : null;
            while (true)
            {
                attempt++;
                PartStatus(part.Name, attempt, part.Tries);
                var fresh = !clean;
                var body = fresh && part.Alt != "" ? part.Alt : part.Body;
                var problem = PlayPart((fresh ? plan.Head : "") + body, out var summary);
                if (problem == "")
                {
                    clean = true;
                    done.Append(summary);
                    break;
                }
                clean = false;
                var shown = CleanAfterFailure();
                if (shown != "")
                    problem += "\nKomunikat Mercalys: " + shown;
                // Raport z poprzedniej próby doszedł po błędzie: zapis bez ponownego drukowania w Mercalys.
                var tail = LateWorkbookTail(part.Body);
                if (tail != "" && PlayPart(tail, out summary) == "")
                {
                    done.Append("Raport doszedł po błędzie próby ").Append(attempt).Append(", zapisany bez ponownego drukowania.\n").Append(summary);
                    break;
                }
                // Samo czekanie na Excela trwa do godziny, więc po 90 minutach części już nie zaczynamy od nowa.
                if (attempt >= part.Tries || Tick - started > 5400000)
                {
                    failed.Append(part.Name).Append(" (próby: ").Append(attempt).Append("):\n").Append(problem).Append("\n\n");
                    break;
                }
                Pause(5000 * attempt);
            }
        }
        PartExcelSeen = null;
        if (failed.Length > 0)
        {
            MacroBox("Nie udało się:\n" + failed + done, "Makro zakończone z błędami", MessageBoxIcon.Warning);
            return;
        }
        PlayPart(plan.Tail, out _);
        if (done.Length > 0)
            MacroBox(done.ToString(), "Makro zakończone", MessageBoxIcon.Information);
        else
            Notify("Zakończono", "Makro ze schowka zostało wykonane.");
    }

    static Plan SplitParts(string rawClip)
    {
        var plan = new Plan();
        Part? part = null;
        var ended = false;
        foreach (var line in rawClip.Replace("\r", "").Split('\n'))
        {
            var text = line.Trim();
            Match match;
            if ((match = Regex.Match(text, @"^#PART\|(\d+)\|(.*)$", RegexOptions.IgnoreCase)).Success)
            {
                part = new Part { Name = match.Groups[2].Value, Tries = Math.Max(1, Ahk.Int(match.Groups[1].Value)) };
                plan.Parts.Add(part);
            }
            else if (Regex.IsMatch(text, @"^#ENDPARTS\s*$", RegexOptions.IgnoreCase))
                ended = true;
            else if (ended)
                plan.Tail += text + "\n";
            else if (part == null)
                plan.Head += text + "\n";
            else if ((match = Regex.Match(text, @"^#ALT\|(.*)$", RegexOptions.IgnoreCase)).Success)
                part.Alt += match.Groups[1].Value + "\n";
            else
                part.Body += text + "\n";
        }
        return plan;
    }

    /// <summary>Jedna część; "" = udana, inaczej opis błędu. Także błąd, którego polecenie nie przewidziało.</summary>
    string PlayPart(string text, out string summary)
    {
        PartMode = true;
        PartError = "";
        PartReport = "";
        try
        {
            PlayMacro(text, null);
        }
        catch (MacroStopped)
        {
            throw;
        }
        catch (Exception problem)
        {
            PartError = problem.Message;
        }
        PartMode = false;
        summary = PartReport;
        return PartError;
    }

    /// <summary>Która część i próba: dla agenta w pliku wyniku, dla pracownika w podpowiedzi ikony, a ponowienie w powiadomieniu.</summary>
    void PartStatus(string name, int attempt, int tries)
    {
        var text = name + (attempt > 1 ? ", próba " + attempt + " z " + tries : "");
        lock (remoteLock)
        {
            if (RemoteId != "" && !RemoteFinished)
                WriteRemote("RUNNING", text);
        }
        app.SetTip("Makro: " + text + ". Esc zatrzymuje");
        if (attempt > 1)
            Notify("Błąd, ponawiam: " + text);
    }

    /// <summary>
    /// Po błędzie części: komunikaty Mercalys zasłaniają ekran, a skoroszyt albo PDF z nieudanego zapisu przeszkodziłby
    /// następnej próbie. Cudzych okien i skoroszytów nie ruszamy. Zwraca treść komunikatów. pid: tylko ten Mercalys.
    /// </summary>
    string CleanAfterFailure(uint pid = 0)
    {
        var shown = new StringBuilder();
        foreach (var winClass in new[] { "Internet Explorer_TridentDlgFrame", "#32770" })
        {
            foreach (var hwnd in Win.List("ahk_class " + winClass + (pid != 0 ? " ahk_pid " + pid : " ahk_exe Mercalys.exe")))
            {
                var text = new StringBuilder();
                try
                {
                    foreach (var doc in Html.Documents(hwnd))
                        text.Append(' ').Append(Html.BodyText(doc));
                }
                catch { }
                var content = text.ToString();
                if (content.Trim() == "")
                    content = Win.WindowText(hwnd);
                content = Ahk.Left(Ahk.Collapse(content.Trim()), 300);
                if (content != "")
                    shown.Append(shown.Length == 0 ? "" : "; ").Append(content);
                Win.Close(hwnd);
                Win.WaitClose(hwnd, 5000, Pause);
            }
        }
        foreach (var item in FailedBooks)
        {
            object? alerts = true;
            try { alerts = Com.Get(item.App, "DisplayAlerts"); } catch { }
            try { Com.Set(item.App, "DisplayAlerts", false); } catch { }
            try { Com.Call(item.Book, "Close", false); } catch { }
            try { Com.Set(item.App, "DisplayAlerts", alerts); } catch { }
            var count = -1;
            try { count = Convert.ToInt32(Com.Get(Com.Get(item.App, "Workbooks"), "Count")); } catch { }
            if (count == 0)
            {
                try { Com.Call(item.App, "Quit"); } catch { }
            }
        }
        FailedBooks.Clear();
        foreach (var hwnd in FailedPdfs)
        {
            foreach (var other in Win.List("ahk_class #32770"))
            {
                // GW_OWNER: okno „Zapisz jako” tego PDF-a
                if (Win.Owner(other) == hwnd)
                    Win.Close(other);
            }
            Win.Close(hwnd);
            Win.WaitClose(hwnd, 5000, Pause);
        }
        FailedPdfs.Clear();
        return shown.ToString();
    }

    // --- Pojedyncze makro (PlayMacro) ---

    /// <summary>
    /// Stan części na jednym z kilku Mercalys (PlayLanes): długie czekanie (WEBPAGE, EXCELSAVE, PDFSAVE) nie blokuje
    /// odtwarzacza; linia sprawdza raz i zwraca "SUSPEND", a PlayLanes wznawia ją od tej linii.
    /// </summary>
    sealed class LaneContext
    {
        public string[] Lines = Array.Empty<string>();
        public int Index;
        public string Report = "";
        public HashSet<string> ExcelSeen = new();
        public HashSet<string> PdfSeen = new();
        public int WaitIndex;
        public long WaitUntil;
        public bool ExcelWait;
        public string ExcelMatch = "";
        public long ExcelSince;
        public Workbook? Excel;
    }

    /// <summary>Pola linii jak w AutoHotkey: P(1) to polecenie, Count = liczba pól.</summary>
    sealed class Fields
    {
        readonly string[] raw;

        public Fields(string line, char separator) => raw = line.Split(separator);

        public int Count => raw.Length;
        public string P(int n) => n >= 1 && n <= raw.Length ? raw[n - 1].Trim() : "";
        public string Raw(int n) => n >= 1 && n <= raw.Length ? raw[n - 1] : "";
        public int I(int n) => Ahk.Int(P(n));
        public int I(int n, int fallback) => Count >= n ? I(n) : fallback;
        public IEnumerable<string> From(int n) => raw.Skip(n - 1);
    }

    string PlayMacro(string rawClip, LaneContext? ctx)
    {
        var lanes = ctx != null;
        if (!lanes) // porcje bonów (#PDFBATCH) i zamykanie bonów przy czekaniu (#PDFAUTOCLOSE) tylko w makrze, które o nie prosi
        {
            PdfBatch = new PdfBatchState();
            PdfAutoClose = "";
            labelNomenclature = ParseLabelNomenclature(rawClip);
        }
        var lines = lanes ? ctx!.Lines : rawClip.Replace("\r", "").Split('\n');
        var wanted = new SortedDictionary<string, WantedItem>(StringComparer.Ordinal); // bony z linii WEBLIST
        var results = new SortedDictionary<string, string>(StringComparer.Ordinal); // Nr Zamów bonów z listy, z WEBROWS
        var report = lanes ? ctx!.Report : ""; // podsumowania etapów, pokazane na końcu makra
        var closingRan = false; // czy w tym przebiegu był krok WEBCLOSE
        var closedCount = 0; // dostawy zamknięte przez WEBCLOSE w tym przebiegu
        // EXCELSAVE: skoroszyty otwarte przed makrem nie są „nowe”, więc makro nie zapisze cudzego pliku.
        var excelSeen = lanes ? ctx!.ExcelSeen : PartExcelSeen ?? (Ahk.Has(rawClip, "EXCELSAVE") ? ExcelSnapshot() : new HashSet<string>());
        var pdfSeen = lanes ? ctx!.PdfSeen : Ahk.Has(rawClip, "PDFSAVE") ? PdfSnapshot() : new HashSet<string>();
        var orders = new Dictionary<string, string>(); // dostawca -> numer zamówienia dostawy z bazy
        var pickedOrder = ""; // zamówienie przeniesione do wybranych przez ostatni WEBORDERPICK
        var vars = new Dictionary<string, string>(); // wartości odczytane przez WEBREAD, wstawiane jako %nazwa%
        var vatCodes = new Dictionary<string, string>(); // WEBVATCODE: EAN bez zer wiodących -> kod stawki VAT
        var handledRows = new Dictionary<string, int>(); // WEBIFROW: ile wierszy obsłużono pod daną etykietą
        var collected = MacroCollected; // WEBCOLLECT: kody ze wszystkich list tego makra
        var collectRuns = 0;
        // Mercalys z WINOPEN tego makra: dalsze linie z tytułem Mercalys działają tylko na nim, bo przy kilku otwartych
        // Mercalys (np. drugi na Wysyłaniu do Kas) polecenia stron trafiały w pierwsze okno z danym elementem (13.12.2026:
        // etykiety wzięły 317 stron z listy innego okna). Części na kilku Mercalys (#LANES) mają już ahk_id swojego okna.
        var pinned = IntPtr.Zero;

        var index = lanes ? ctx!.Index : 0;
        while (index < lines.Length) // pętla po numerze linii, bo WEBIFROW i WEBIFVALUE przeskakują do LABEL
        {
            index++;
            var line = lines[index - 1].Trim();
            var batch = Regex.Match(line, @"^#PDFBATCH\|(PDFPRINTALL|WINCLOSEALL)\|([^|]+)\|(\d+)", RegexOptions.IgnoreCase);
            if (batch.Success)
            {
                PdfBatch = new PdfBatchState
                {
                    Mode = batch.Groups[1].Value.ToUpperInvariant(),
                    Title = batch.Groups[2].Value.Trim(),
                    Every = Math.Max(1, Ahk.Int(batch.Groups[3].Value))
                };
                continue;
            }
            var autoClose = Regex.Match(line, @"^#PDFAUTOCLOSE\|([^|]*)", RegexOptions.IgnoreCase);
            if (autoClose.Success)
            {
                PdfAutoClose = autoClose.Groups[1].Value.Trim();
                continue;
            }
            var stepLine = Regex.Match(line, @"^#STEP\|(.*)$", RegexOptions.IgnoreCase);
            if (stepLine.Success)
            {
                StepStarted(stepLine.Groups[1].Value.Trim());
                continue;
            }
            if (Regex.IsMatch(line, @"^#ENDSTEPS\s*$", RegexOptions.IgnoreCase))
            {
                StepsEnded = true;
                continue;
            }
            // #NEW|polecenie…: tylko w nowym oknie Mercalys (WebView2); w dawnym i w starszych odtwarzaczach to komentarz.
            var newWindowOnly = line.StartsWith("#NEW|", StringComparison.OrdinalIgnoreCase);
            if (newWindowOnly)
                line = line.Substring(5).Trim();
            // #WEBTEXT to polecenie zapisane jak komentarz: starsze odtwarzacze je pomijają, a makro działa dalej.
            if (line.StartsWith("#WEBTEXT|", StringComparison.OrdinalIgnoreCase))
                line = line.Substring(1);
            if (line == "" || line.StartsWith("#", StringComparison.Ordinal))
                continue;
            // Tylko nazwy już odczytane: znak % w zwykłej linii zostaje bez zmian.
            foreach (var pair in vars)
                line = line.Replace("%" + pair.Key + "%", pair.Value);
            // WINOPEN szuka okna po tytule (może uruchomić Mercalys od nowa), reszta idzie do przypiętego, póki istnieje.
            if (pinned != IntPtr.Zero && !Regex.IsMatch(line, @"^WINOPEN\s*[|;]", RegexOptions.IgnoreCase))
            {
                if (Win.Exists(pinned))
                    line = PinMercalys(line, Win.IdTitle(pinned));
                else
                    pinned = IntPtr.Zero;
            }

            var parts = new Fields(line, line.Contains("|") ? '|' : ';');
            var cmd = parts.P(1).ToUpperInvariant();
            // WINOPEN i MARKETOPEN mają hasło, więc bez treści linii.
            CurrentLine = "linia " + index + ": " + (cmd is "WINOPEN" or "MARKETOPEN" ? cmd : Ahk.Left(line, 300));
            if (newWindowOnly && !IsNewWindow(cmd == "SLEEP" ? (pinned != IntPtr.Zero ? Win.IdTitle(pinned) : "Mercalys") : parts.P(2)))
                continue;
            string problem;

            // Komunikat błędu z numerem linii (z podsumowaniem wcześniejszych etapów albo bez, jak w player.ahk).
            string StopAt(string text) => text + (Ahk.Has(text, "Otwarte strony Mercalys") ? "" : OpenMessages()) + "\n\nMakro zatrzymane na linii " + index + ":\n" + (cmd == "MARKETOPEN" ? cmd : line);

            bool JumpTo(string label)
            {
                var target = LabelLine(lines, label, index);
                if (target == 0)
                {
                    MacroBox(report + "Brak linii LABEL|" + label + " po linii " + index + ".", "Błąd makra", MessageBoxIcon.Warning);
                    return false;
                }
                index = target;
                return true;
            }

            switch (cmd)
            {
                case "CLICK":
                    if (parts.Count >= 3)
                        Mouse.Click(parts.I(2), parts.I(3));
                    break;
                case "TEXT":
                    if (parts.Count >= 2)
                        Typing.SendText(parts.Raw(2));
                    break;
                case "KEY":
                    if (parts.Count >= 2)
                        Typing.Send(parts.P(2));
                    break;
                case "SLEEP":
                    if (parts.Count >= 2)
                        Pause(parts.I(2) * Win.Slow);
                    break;
                case "WEBCLICK":
                case "WEBCHECK":
                    // WEBCLICK|fragment tytułu okna|id, name, value albo tekst przycisku|limit w ms (domyślnie 10000)
                    // WEBCHECK to samo dla pola wyboru: klika tylko, gdy nie jest zaznaczone.
                    problem = parts.Count < 3 ? "Linia " + cmd + " wymaga tytułu okna i elementu."
                        : WebClick(parts.P(2), parts.P(3), parts.I(4, 10000), cmd == "WEBCHECK");
                    if (problem != "")
                    {
                        MacroBox(StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBTEXT":
                    // #WEBTEXT|okno|fragment adresu|nagłówek: treść strony na koniec raportu makra (od 1.55)
                    if (parts.Count >= 4)
                        SavePageText(parts.P(2), parts.P(3), parts.P(4));
                    break;
                case "WEBTRACE":
                {
                    // WEBTRACE: przebieg makra w nowym oknie Mercalys do okna i do Schowka
                    var trace = UiTrace.Report();
                    App.SetClipboard(trace);
                    MacroBox(trace == "" ? "Makro nie używało nowego okna Mercalys." : Ahk.Left(trace, 3000), "Przebieg makra (skopiowano do Schowka)", MessageBoxIcon.Information);
                    break;
                }
                case "WEBMOUSE":
                    // WEBMOUSE|okno|element|limit w ms: klik prawdziwą myszą (nowe okno Mercalys)
                    problem = parts.Count < 3 ? "Linia WEBMOUSE wymaga okna i elementu." : WebMouse(parts.P(2), parts.P(3), parts.I(4, 10000));
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBROW":
                    // WEBROW|okno|siatka|kolumna od 0|limit w ms: zaznacza pierwszy wiersz z pustą kolumną
                    if (parts.Count < 4)
                    {
                        MacroBox("Linia WEBROW wymaga okna, siatki i kolumny.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    problem = WebSelectRow(parts.P(2), parts.P(3), parts.I(4), parts.I(5, 10000), out _, null, null);
                    if (problem == "BRAK")
                    {
                        MacroBox("Na tej stronie listy nie ma już wierszy do obsłużenia.", "Makro zakończone", MessageBoxIcon.Information);
                        return "";
                    }
                    if (problem != "")
                    {
                        MacroBox(StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBLIST":
                {
                    // WEBLIST|kod dostawcy (może być pusty)|numer dokumentu; reszta linii to numer, bo może mieć |
                    if (parts.Count < 3)
                    {
                        MacroBox("Linia WEBLIST wymaga kodu dostawcy i numeru.\n\n" + line, "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    var code = parts.Raw(2);
                    var number = string.Join("|", parts.From(3));
                    wanted[Ahk.ListKey(number, code)] = new WantedItem(number.Trim(), code.Trim());
                    break;
                }
                case "WEBROWS":
                {
                    // WEBROWS|okno|siatka|kolumna|przycisk|następna strona|najwyżej ile|okno potwierdzenia|tekst|przycisk
                    if (parts.Count < 7)
                    {
                        MacroBox("Linia WEBROWS wymaga okna, siatki, kolumny, przycisku, następnej strony i limitu.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    if (wanted.Count == 0)
                    {
                        MacroBox("Makro nie ma listy bonów (linie WEBLIST), więc niczego nie kliknie.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    var confirm = parts.Count >= 10 ? new[] { parts.P(8), parts.P(9), parts.P(10) } : null;
                    var summary = WebEachRow(parts.P(2), parts.P(3), parts.I(4), parts.P(5), parts.P(6), parts.I(7), wanted, confirm, results);
                    report += summary + "\n";
                    // Kolejne etapy tylko, gdy każdy bon z listy ma numer: reszta makra potrzebuje wszystkich par.
                    if (results.Count < wanted.Count)
                    {
                        MacroBox(report, "Makro zakończone", MessageBoxIcon.Information);
                        return "";
                    }
                    break;
                }
                case "ASK":
                    // ASK|pytanie: Tak idzie dalej, Nie kończy makro bez błędu
                    if (parts.Count < 2)
                    {
                        MacroBox(StopAt("Linia ASK wymaga pytania."), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    if (!app.AskYesNo(report + parts.P(2), App.Product, false))
                    {
                        Notify("Makro zakończone bez tego kroku.");
                        return "";
                    }
                    break;
                case "WINOPEN":
                    // WINOPEN|okno|hasło: program wraca z paska zadań na wierzch; wyłączony Mercalys odtwarzacz uruchamia i loguje.
                    problem = parts.Count < 2 ? "Linia WINOPEN wymaga okna." : WinOpen(parts.P(2), parts.Count >= 3 ? parts.Raw(3) : "");
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    // Okno, które WINOPEN wyciągnął na wierzch (aktywne po udanym WinOpen).
                    if (!lanes && Ahk.Has(parts.P(2), "Mercalys.exe"))
                        pinned = OpenedMercalys(parts.P(2));
                    break;
                case "WINCLOSEALL":
                    // WINCLOSEALL|okno|limit w ms: zamyka wszystkie takie okna; po WEBCLOSE bez zamkniętej dostawy zostawia okna.
                    if (parts.Count >= 2 && (!closingRan || closedCount > 0))
                    {
                        var text = WinCloseAll(parts.P(2), parts.Count >= 3 ? parts.I(3) : closingRan ? 20000 : 0);
                        if (text != "")
                            report += "\n" + text + "\n";
                    }
                    break;
                case "PDFPRINTALL":
                    // PDFPRINTALL|okno|limit w ms|kopie: jak WINCLOSEALL, ale każdy PDF przed zamknięciem idzie do drukarki
                    // domyślnej, tyle razy, ile kopii (bez liczby jeden raz; od 1.08).
                    if (parts.Count >= 2 && (!closingRan || closedCount > 0))
                        report += "\n" + PrintAllPdfs(parts.P(2), parts.Count >= 3 ? parts.I(3) : closingRan ? 20000 : 0, closingRan, closedCount,
                            Math.Max(1, Math.Min(20, parts.I(4, 1)))) + "\n";
                    break;
                case "FILEWAIT":
                {
                    // FILEWAIT|folder|wyrażenie nazwy pliku|limit w ms|komunikat (od 1.08): czeka, aż w folderze albo w jego
                    // podfolderze pojawi się plik o takiej nazwie (np. wczytany przez program sklepu, .Traite1); bez niego
                    // w limicie makro staje z komunikatem.
                    if (parts.Count < 3)
                    {
                        MacroBox(report + "Linia FILEWAIT wymaga folderu i wyrażenia.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    problem = FileWait(parts.P(2), parts.P(3), parts.I(4, 120000));
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(parts.Count >= 5 && parts.P(5) != "" ? parts.P(5) + "\n\n" + problem : problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                }
                case "WINMIN":
                    // WINMIN|okno: chowa program na pasek zadań; brak okna nie jest błędem
                    if (parts.Count >= 2)
                    {
                        foreach (var hwnd in Win.List(parts.P(2)))
                            Win.Minimize(hwnd);
                    }
                    break;
                case "EXCELSAVE":
                {
                    // EXCELSAVE|ścieżka pliku|limit w ms|wzór nagłówka: czeka na nowy skoroszyt w Excelu, zapisuje go i zamyka.
                    var timeout = parts.Count >= 3 ? parts.I(3) : 120000;
                    ExcelSaveNote = "";
                    if (lanes && parts.Count >= 2)
                    {
                        LaneWaitStart(ctx!, index, timeout);
                        if (ctx!.Excel == null)
                        {
                            if (Tick < ctx.WaitUntil)
                            {
                                ctx.ExcelWait = true;
                                ctx.ExcelMatch = parts.Count >= 4 ? parts.P(4) : "";
                                return LaneSuspend(ctx, index, report);
                            }
                            problem = "Excel nie otworzył skoroszytu tego raportu w ciągu " + Math.Round(timeout * Win.Slow / 1000.0) + " s.";
                        }
                        else
                        {
                            var item = ctx.Excel;
                            ctx.Excel = null;
                            ctx.ExcelWait = false;
                            problem = ExcelSaveTo(item, parts.P(2), excelSeen);
                        }
                    }
                    else
                        problem = parts.Count < 2 ? "Linia EXCELSAVE wymaga ścieżki pliku."
                            : ExcelSave(parts.P(2), timeout, excelSeen, parts.Count >= 4 ? parts.P(4) : "");
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    report += "Zapisano: " + parts.P(2) + "\n" + ExcelSaveNote;
                    break;
                }
                case "PDFSAVE":
                {
                    // PDFSAVE|ścieżka pliku .pdf|limit w ms: czeka na nowe okno PDF, zapisuje dokument i zamyka okno
                    var timeout = parts.Count >= 3 ? parts.I(3) : 300000;
                    if (lanes && parts.Count >= 2)
                    {
                        // Na kilku Mercalys PDF robi naraz tylko jedno okno (PlayLanes), więc każdy nowy PDF jest tej części.
                        LaneWaitStart(ctx!, index, timeout);
                        problem = PdfSave(parts.P(2), 0, pdfSeen);
                        if (problem.StartsWith("Nie otworzył się nowy PDF", StringComparison.Ordinal) && Tick < ctx!.WaitUntil)
                            return LaneSuspend(ctx, index, report);
                    }
                    else
                        problem = parts.Count < 2 ? "Linia PDFSAVE wymaga ścieżki pliku." : PdfSave(parts.P(2), timeout, pdfSeen);
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    report += "Zapisano: " + parts.P(2) + "\n";
                    break;
                }
                case "WEBENSURE":
                    // WEBENSURE|okno|element|przycisk: klika przycisk tylko, gdy elementu nie widać
                    problem = parts.Count < 4 ? "Linia WEBENSURE wymaga okna, elementu i przycisku." : WebEnsure(parts.P(2), parts.P(3), parts.P(4));
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBOPEN":
                    // WEBOPEN|okno|rozwinięcie menu|pozycja menu|element otwartego ekranu
                    problem = parts.Count < 4 ? "Linia WEBOPEN wymaga okna, rozwinięcia i pozycji."
                        : WebOpen(parts.P(2), parts.P(3), parts.P(4), parts.Count >= 5 ? parts.P(5) : "");
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBHEADERS":
                {
                    // WEBHEADERS|okno|siatka|kolumna numeru|kolumna identyfikacji|przycisk nagłówka|pole|zapis|okno pytania|tekst|
                    // odpowiedź|pierwsza strona|następna strona; opcjonalnie |pole daty|data DDMMRR|wyrażenie daty
                    if (parts.Count < 11 || results.Count == 0)
                    {
                        MacroBox(report + "Linia WEBHEADERS wymaga wszystkich pól i wyników wcześniejszego WEBROWS.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    var step = new Step
                    {
                        Title = parts.P(2), Grid = parts.P(3), NumberColumn = parts.I(4), FieldColumn = parts.I(5),
                        Open = parts.P(6), Field = parts.P(7), Save = parts.P(8), Dialog = parts.P(9), DialogText = parts.P(10), DialogButton = parts.P(11),
                        FirstPage = parts.Count >= 13 ? parts.P(12) : "", NextPage = parts.Count >= 13 ? parts.P(13) : "",
                        DateField = parts.Count >= 16 ? parts.P(14) : "", Date = parts.Count >= 16 ? parts.P(15) : "", DatePattern = parts.Count >= 16 ? parts.P(16) : ""
                    };
                    var summary = WebHeaders(step, wanted, results, out var finished);
                    report += "\n" + summary + "\n";
                    if (!finished)
                    {
                        MacroBox(report, "Makro zatrzymane", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                }
                case "WEBPICK":
                    // WEBPICK|okno|siatka|kolumna od 0|tekst|limit w ms|pierwsza strona|następna strona: zaznacza wiersz z tym
                    // tekstem w kolumnie; z przyciskami stron (od 1.29) szuka na wszystkich stronach listy.
                    problem = parts.Count < 5 ? "Linia WEBPICK wymaga okna, siatki, kolumny i tekstu."
                        : parts.Count >= 8 ? WebPickRowOnAnyPage(parts.P(2), parts.P(3), parts.I(4), parts.P(5), parts.I(6, 10000), parts.P(7), parts.P(8))
                        : WebPickRow(parts.P(2), parts.P(3), parts.I(4), parts.P(5), parts.I(6, 10000));
                    if (problem != "")
                    {
                        MacroBox(StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBPICKRE":
                {
                    // WEBPICKRE|okno|siatka|wyrażenie|limit w ms|etykieta: zaznacza pierwszy pasujący wiersz; z etykietą brak
                    // takiego wiersza nie jest błędem, tylko przeskokiem do LABEL|etykieta.
                    var missing = false;
                    problem = parts.Count < 4 ? "Linia WEBPICKRE wymaga okna, siatki i wyrażenia."
                        : WebPickRowMatching(parts.P(2), parts.P(3), parts.P(4), parts.Count >= 5 && parts.P(5) != "" ? parts.I(5) : 10000, out missing);
                    if (missing && parts.Count >= 6 && parts.P(6) != "")
                    {
                        report += "Brak pliku: " + parts.P(6) + "\n";
                        if (!JumpTo(parts.P(6)))
                            return "";
                        continue;
                    }
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                }
                case "WEBCOLLECT":
                {
                    // WEBCOLLECT|okno|siatka|tekst wiersza|kolumna kodu albo auto|następna strona|lista stron|1 = stop na stronie
                    // bez takiego wiersza|kolumna numeru bonu|numer bonu: kody z wierszy z tym tekstem do Schowka.
                    if (parts.Count < 6)
                    {
                        MacroBox(report + "Linia WEBCOLLECT wymaga okna, siatki, tekstu, kolumny i następnej strony.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    var summary = WebCollect(parts.P(2), parts.P(3), parts.P(4), parts.P(5), parts.P(6), parts.Count >= 7 ? parts.P(7) : "",
                        parts.Count >= 8 && parts.P(8) == "1", collected,
                        parts.Count >= 10 ? parts.P(9) : "", parts.Count >= 10 ? parts.P(10) : "", out problem);
                    collectRuns++;
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    report += summary + "\n";
                    break;
                }
                case "WEBCOLLECTED":
                    // WEBCOLLECTED|komunikat: zatrzymuje makro, gdy żaden WEBCOLLECT się nie wykonał
                    if (collectRuns == 0)
                    {
                        MacroBox(report + (parts.Count >= 2 ? parts.P(2) : "Nie zebrano żadnej listy."), "Makro zatrzymane", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBSET":
                    // WEBSET|okno|pole albo lista|wartość|limit w ms
                    problem = parts.Count < 4 ? "Linia WEBSET wymaga okna, pola i wartości." : WebSetValue(parts.P(2), parts.P(3), parts.P(4), parts.I(5, 10000));
                    if (problem != "")
                    {
                        MacroBox(StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBWAIT":
                    // WEBWAIT|okno|element|tekst (kilka po średniku)|limit w ms
                    problem = parts.Count < 3 ? "Linia WEBWAIT wymaga okna i elementu."
                        : WebWait(parts.P(2), parts.P(3), parts.Count >= 4 ? parts.P(4) : "", parts.I(5, 15000));
                    if (problem != "")
                    {
                        MacroBox(StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBPAGE":
                {
                    // WEBPAGE|okno|fragment adresu|element (kilka po przecinku)|limit w ms, a dalej czwórki
                    // |okno komunikatu|tekst (kilka po średniku)|przycisk|etykieta: komunikat zamiast strony = przeskok.
                    var dialogs = new List<DialogCase>();
                    for (var i = 1; i <= Math.Max(0, (parts.Count - 5) / 4); i++)
                    {
                        var first = 2 + i * 4;
                        dialogs.Add(new DialogCase(parts.P(first), parts.P(first + 1), parts.P(first + 2), parts.P(first + 3)));
                    }
                    DialogCase? hit;
                    var timeout = parts.I(5, 30000);
                    if (lanes && parts.Count >= 4)
                    {
                        LaneWaitStart(ctx!, index, timeout);
                        problem = WebPage(parts.P(2), parts.P(3), parts.P(4), 0, dialogs, out hit);
                        if (problem != "" && problem != "DIALOG" && Tick < ctx!.WaitUntil)
                            return LaneSuspend(ctx, index, report);
                    }
                    else
                    {
                        hit = null;
                        problem = parts.Count < 4 ? "Linia WEBPAGE wymaga okna, adresu i elementu."
                            : WebPage(parts.P(2), parts.P(3), parts.P(4), timeout, dialogs, out hit);
                    }
                    if (problem == "DIALOG" && hit != null)
                    {
                        if (dialogs.Count > 1 && hit.Shown != "")
                            report += "Komunikat Mercalys: " + hit.Shown + "\n";
                        if (!JumpTo(hit.Label))
                            return "";
                        continue;
                    }
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                }
                case "WEBDIALOG":
                    // WEBDIALOG|okno pytania|tekst (kilka po średniku)|przycisk|limit w ms: pytanie, które pojawia się tylko czasem
                    problem = parts.Count < 4 ? "Linia WEBDIALOG wymaga okna, tekstu i przycisku."
                        : OptionalDialog(parts.P(2), parts.P(3), parts.P(4), parts.I(5, 3000), out _, out _);
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBVALUE":
                    // WEBVALUE|okno|pole|wyrażenie|limit w ms: czeka, aż pole ma pasującą wartość (pole wyboru: tak / nie)
                    problem = parts.Count < 4 ? "Linia WEBVALUE wymaga okna, pola i wyrażenia." : WebValue(parts.P(2), parts.P(3), parts.P(4), parts.I(5, 5000), out _);
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBREAD":
                {
                    // WEBREAD|okno|pole|nazwa|wyrażenie|limit w ms|1: wartość pola trafia do kolejnych linii jako %nazwa%;
                    // z „1” na końcu niepusta wartość idzie też do wyniku makra na serwer (np. kod PLU, od 1.05)
                    if (parts.Count < 5)
                    {
                        MacroBox(report + StopAt("Linia WEBREAD wymaga okna, pola, nazwy i wyrażenia."), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    problem = WebValue(parts.P(2), parts.P(3), parts.P(5), parts.I(6, 10000), out var value);
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    vars[parts.P(4)] = value;
                    if (parts.Count >= 7 && parts.P(7) == "1" && value.Trim() != "")
                        lock (MacroCollected)
                            MacroCollected.Codes.Add(value.Trim());
                    break;
                }
                case "WEBDBLROW":
                    // WEBDBLROW|okno|siatka albo *|tekst|limit w ms: dwuklik w pierwszy wiersz z tym tekstem
                    problem = parts.Count < 4 ? "Linia WEBDBLROW wymaga okna, siatki i tekstu." : WebDoubleClickRow(parts.P(2), parts.P(3), parts.P(4), parts.I(5, 10000));
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBKEY":
                    // WEBKEY|okno|pole|klawisze|limit w ms: fokus w polu i prawdziwe klawisze (np. {Enter}, {Tab})
                    problem = parts.Count < 4 ? "Linia WEBKEY wymaga okna, pola i klawiszy." : WebKey(parts.P(2), parts.P(3), parts.P(4), parts.I(5, 10000));
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBCLOSE":
                {
                    // WEBCLOSE|okno|siatka|kolumna numeru|kolumna identyfikacji|przycisk zamknięcia|okno pytania|tekst|odpowiedź|
                    // pole wydruku|zatwierdzenie|pierwsza strona|następna strona
                    if (parts.Count < 11 || results.Count == 0)
                    {
                        MacroBox(report + "Linia WEBCLOSE wymaga wszystkich pól i wyników wcześniejszego WEBROWS.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    var step = new Step
                    {
                        Title = parts.P(2), Grid = parts.P(3), NumberColumn = parts.I(4), FieldColumn = parts.I(5),
                        Close = parts.P(6), Dialog = parts.P(7), DialogText = parts.P(8), DialogButton = parts.P(9), Tick = parts.P(10), Save = parts.P(11),
                        FirstPage = parts.Count >= 13 ? parts.P(12) : "", NextPage = parts.Count >= 13 ? parts.P(13) : ""
                    };
                    var summary = WebCloseRows(step, wanted, results, out var finished, out var closed);
                    closingRan = true;
                    closedCount += closed;
                    report += "\n" + summary + "\n";
                    if (!finished)
                    {
                        // Bony dostaw zamkniętych przed zatrzymaniem idą do drukarki (albo są zamykane) jak na końcu makra:
                        // wcześniej zostawały w Acrobacie (10023, 4.12.2026: 3 bony po ostatniej porcji #PDFBATCH).
                        if (closedCount > 0 && PdfBatch.Mode != "")
                            report += "\n" + FinishPdfs(PdfBatch.Mode, PdfBatch.Title, closedCount) + "\n";
                        MacroBox(report, "Makro zatrzymane", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                }
                case "WEBMARK":
                    // WEBMARK|okno|element strony: oznacza bieżącą stronę, żeby WEBIFROW brał pod uwagę dopiero stronę po przeładowaniu
                    if (parts.Count < 3 || !MarkPage(parts.P(2), parts.P(3)))
                    {
                        MacroBox(report + StopAt("Nie ma strony z elementem do oznaczenia."), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBRELOAD":
                    // WEBRELOAD|okno|element strony|limit w ms: po WEBMARK czeka, aż strona się przeładuje; bez przeładowania idzie dalej po limicie
                    if (parts.Count >= 3)
                        WaitForReload(parts.P(2), parts.P(3), parts.I(4, 5000));
                    break;
                case "LABEL":
                    // LABEL|nazwa: cel przeskoku, sama nic nie robi
                    break;
                case "WEBIFROW":
                {
                    // WEBIFROW|okno|element strony listy|siatka|przycisk w wierszu|numer wiersza od 1|tekst|etykieta|limit w ms:
                    // wiersz jest = dalej, a id jego przycisku to %ROW%; mniej wierszy = przeskok do LABEL|etykieta.
                    if (parts.Count < 8)
                    {
                        MacroBox(report + "Linia WEBIFROW wymaga okna, strony, siatki, przycisku, numeru, tekstu i etykiety.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    problem = WebIfRow(parts.P(2), parts.P(3), parts.P(4), parts.P(5), parts.I(6), parts.P(7), parts.I(9, 30000), out var rowButton, out var seen);
                    var rowLabel = parts.P(8);
                    if (problem == "")
                    {
                        vars["ROW"] = rowButton; // kolejne linie klikają przycisk tego wiersza jako %ROW%
                        handledRows[rowLabel] = (handledRows.TryGetValue(rowLabel, out var n) ? n : 0) + 1;
                    }
                    if (problem == "SKIP")
                    {
                        // Obsłużony plik znika z listy, więc liczymy przejścia, nie numer wiersza.
                        report += parts.P(7) + ": obsłużone pliki: " + (handledRows.TryGetValue(rowLabel, out var handled) ? handled : 0) + " (" + seen + ")\n";
                        if (!JumpTo(parts.P(8)))
                            return "";
                        continue;
                    }
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                }
                case "WEBIFVALUE":
                    // WEBIFVALUE|okno|pole|wyrażenie|etykieta|limit w ms: pasuje = dalej, nie pasuje = przeskok do LABEL|etykieta
                    if (parts.Count < 5)
                    {
                        MacroBox(report + "Linia WEBIFVALUE wymaga okna, pola, wyrażenia i etykiety.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    if (WebValue(parts.P(2), parts.P(3), parts.P(4), parts.I(6, 3000), out _) != "")
                    {
                        if (!JumpTo(parts.P(5)))
                            return "";
                        continue;
                    }
                    break;
                case "WEBIFENABLED":
                    // WEBIFENABLED|okno|pole|etykieta|limit w ms: pole da się zmienić = dalej, zablokowane = przeskok do LABEL|etykieta.
                    // Pole, którego nie ma na stronie, to błąd, a nie blokada.
                    if (parts.Count < 4)
                    {
                        MacroBox(report + "Linia WEBIFENABLED wymaga okna, pola i etykiety.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    problem = WebEnabled(parts.P(2), parts.P(3), parts.I(5, 3000), out var enabled);
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    if (!enabled)
                    {
                        if (!JumpTo(parts.P(4)))
                            return "";
                        continue;
                    }
                    break;
                case "WEBIFSEEN":
                    // WEBIFSEEN|okno|element|etykieta|limit w ms|opis: element widoczny = dalej; bez niego opis i przeskok
                    if (parts.Count < 4)
                    {
                        MacroBox(report + "Linia WEBIFSEEN wymaga okna, elementu i etykiety.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    if (WebWait(parts.P(2), parts.P(3), "", parts.I(5, 3000)) != "")
                    {
                        if (parts.Count >= 6 && parts.P(6) != "")
                            report += parts.P(6) + "\n";
                        if (!JumpTo(parts.P(4)))
                            return "";
                        continue;
                    }
                    break;
                case "WEBFREECODE":
                    // WEBFREECODE|okno|przycisk świeżej karty|pole kodu|pole sprawdzane|pierwszy kod|ile prób|czas na wczytanie karty
                    if (parts.Count < 7)
                    {
                        MacroBox(report + "Linia WEBFREECODE wymaga okna, przycisku, pola kodu, pola sprawdzanego, kodu i liczby prób.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    problem = WebFreeCode(parts.P(2), parts.P(3), parts.P(4), parts.P(5), parts.I(6), parts.I(7), parts.I(8, 3000), out _);
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "FILEOPEN":
                    // FILEOPEN|ścieżka|limit w ms: okno wyboru pliku dostaje pełną ścieżkę; zapamiętuje otwarte PDF-y dla PDFCLOSE
                    pdfSeen = PdfSnapshot();
                    problem = parts.Count < 2 ? "Linia FILEOPEN wymaga ścieżki pliku." : FileOpenDialog(parts.P(2), parts.I(3, 30000));
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "PDFCLOSE":
                    // PDFCLOSE|limit w ms: czeka na nowe okno PDF i je zamyka
                    problem = PdfCloseNew(parts.I(2, 120000), pdfSeen);
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "IFDIALOG":
                {
                    // IFDIALOG|okno|tekst|przycisk|etykieta|limit w ms: jak WEBDIALOG, ale bez okna przeskok do LABEL|etykieta
                    if (parts.Count < 5)
                    {
                        MacroBox(report + "Linia IFDIALOG wymaga okna, tekstu, przycisku i etykiety.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    problem = OptionalDialog(parts.P(2), parts.P(3), parts.P(4), parts.I(6, 3000), out var clicked, out _);
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    if (!clicked)
                    {
                        if (!JumpTo(parts.P(5)))
                            return "";
                        continue;
                    }
                    break;
                }
                case "WEBIFDBLROW":
                    // WEBIFDBLROW|okno|siatka albo *|tekst|etykieta|limit w ms: jak WEBDBLROW, bez wiersza przeskok
                    if (parts.Count < 5)
                    {
                        MacroBox(report + "Linia WEBIFDBLROW wymaga okna, siatki, tekstu i etykiety.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    if (WebDoubleClickRow(parts.P(2), parts.P(3), parts.P(4), parts.I(6, 3000)) != "")
                    {
                        if (!JumpTo(parts.P(5)))
                            return "";
                        continue;
                    }
                    break;
                case "WEBTEXTCLICK":
                    // WEBTEXTCLICK|okno|tekst|limit w ms: klika napis (albo jedno pole wyboru obok niego)
                    problem = parts.Count < 3 ? "Linia WEBTEXTCLICK wymaga okna i tekstu." : WebTextClick(parts.P(2), parts.P(3), parts.I(4, 10000));
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBROWBUTTON":
                {
                    // WEBROWBUTTON|okno|siatka|wyrażenie wiersza|przycisk w wierszu|etykieta|opis|następna strona|ile stron|limit w ms
                    if (parts.Count < 7)
                    {
                        MacroBox(report + "Linia WEBROWBUTTON wymaga okna, siatki, wyrażenia, przycisku, etykiety i opisu.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    problem = WebRowButton(parts.P(2), parts.P(3), parts.P(4), parts.P(5),
                        parts.Count >= 8 ? parts.P(8) : "", parts.Count >= 9 && parts.P(9) != "" ? parts.I(9) : 1,
                        parts.I(10, 30000), out var seenRows);
                    if (problem == "SKIP")
                    {
                        report += "Nie znaleziono: " + parts.P(7) + (seenRows != "" ? "\n" + seenRows : "") + "\n";
                        if (!JumpTo(parts.P(6)))
                            return "";
                        continue;
                    }
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    report += "Obsłużono: " + parts.P(7) + "\n";
                    break;
                }
                case "WEBGRIDWAIT":
                    // WEBGRIDWAIT|okno|element strony|warunek (all, none, page)|wyrażenie|etykieta|opis|limit w ms
                    if (parts.Count < 4)
                    {
                        MacroBox(report + "Linia WEBGRIDWAIT wymaga okna, elementu i warunku.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    problem = WebGridWait(parts.P(2), parts.P(3), parts.P(4).ToLowerInvariant(), parts.Count >= 5 ? parts.P(5) : "", parts.I(8, 60000));
                    if (problem == "EMPTY" && parts.Count >= 6 && parts.P(6) != "")
                    {
                        if (parts.Count >= 7 && parts.P(7) != "")
                            report += parts.P(7) + "\n";
                        if (!JumpTo(parts.P(6)))
                            return "";
                        continue;
                    }
                    if (problem == "EMPTY")
                        problem = "Tabela jest pusta.";
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBGOTO":
                {
                    // WEBGOTO|etykieta: przeskok do LABEL|etykieta niżej w makrze
                    var target = parts.Count >= 2 ? LabelLine(lines, parts.P(2), index) : 0;
                    if (target == 0)
                    {
                        MacroBox(report + "Brak linii LABEL dla: " + line, "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    index = target;
                    continue;
                }
                case "WEBNOROW":
                {
                    // WEBNOROW|okno|siatka|wyrażenie|komunikat|limit w ms: lista z pasującym wierszem zatrzymuje makro
                    if (parts.Count < 5)
                    {
                        MacroBox(report + "Linia WEBNOROW wymaga okna, siatki, wyrażenia i komunikatu.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    problem = WebPickRowMatching(parts.P(2), parts.P(3), parts.P(4), parts.I(6, 30000), out var missing);
                    if (problem == "" || !missing)
                    {
                        MacroBox(report + StopAt(problem == "" ? parts.P(5) : problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                }
                case "WEBALERT":
                {
                    // WEBALERT|okno|tekst (kilka po średniku)|przycisk|limit w ms: czeka na komunikat i zamyka go
                    if (parts.Count < 4)
                    {
                        MacroBox(report + "Linia WEBALERT wymaga okna, tekstu i przycisku.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    problem = WebAlert(parts.P(2), parts.P(3), parts.P(4), parts.I(5, 60000), out var shown);
                    if (shown != "")
                        report += "Komunikat Mercalys: " + shown + "\n";
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                }
                case "WEBORDERKNOWN":
                    // WEBORDERKNOWN|dostawca|numer: zamówienie dostawy znane z wcześniejszego przebiegu
                    if (parts.Count >= 3 && Regex.IsMatch(parts.P(3), @"^\d+$"))
                    {
                        orders[parts.P(2)] = parts.P(3);
                        vars["ORDER" + parts.P(2)] = parts.P(3);
                    }
                    break;
                case "WEBORDERPICK":
                {
                    // WEBORDERPICK|okno|strzałki po przecinku|dostawca|nazwa|pochodzenie (po średniku)|dziś RRRRMMDD|etykieta|limit w ms
                    if (parts.Count < 8)
                    {
                        MacroBox(report + "Linia WEBORDERPICK wymaga okna, przycisków, dostawcy, nazwy, pochodzenia, daty i etykiety.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    problem = WebOrderPick(parts.P(2), parts.P(3).Split(','), parts.P(4), parts.P(5), parts.P(6), parts.P(7),
                        orders.TryGetValue(parts.P(4), out var earlier) ? earlier : "", parts.I(9, 30000), out var order, out var note);
                    if (note != "")
                        report += note + "\n";
                    if (problem == "NONE")
                    {
                        if (!JumpTo(parts.P(8)))
                            return "";
                        continue;
                    }
                    if (problem != "")
                    {
                        MacroBox(report + problem + "\n\nMakro zatrzymane na linii " + index + ".", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    pickedOrder = order;
                    break;
                }
                case "WEBORDERREAD":
                {
                    // WEBORDERREAD|okno|przycisk strzałki|dostawca|nazwa|limit w ms: jedyne wybrane zamówienie tego dostawcy
                    if (parts.Count < 5)
                    {
                        MacroBox(report + "Linia WEBORDERREAD wymaga okna, przycisku, dostawcy i nazwy.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    problem = WebOrderRead(parts.P(2), parts.P(3), parts.P(4), parts.P(5), pickedOrder, parts.I(6, 30000), out var order);
                    if (problem != "")
                    {
                        MacroBox(report + problem + "\n\nMakro zatrzymane na linii " + index + ".", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    if (orders.TryGetValue(parts.P(4), out var replaced) && replaced != order)
                        report += "UWAGA: dostawca " + parts.P(4) + " ma w tym bonie dwa zamówienia: " + replaced + " i " + order
                            + ". Zamówienie " + replaced + " sprawdź i zakończ ręcznie.\n";
                    orders[parts.P(4)] = order;
                    vars["ORDER" + parts.P(4)] = order;
                    lock (MacroCollected)
                        MacroCollected.Codes.Add(parts.P(4) + "=" + order);
                    report += "Dostawca " + parts.P(4) + ": " + (pickedOrder == "" ? "utworzone puste zamówienie " : "zamówienie ") + order + "\n";
                    pickedOrder = "";
                    break;
                }
                case "WEBIFORDER":
                    // WEBIFORDER|dostawca|etykieta: bez zamówienia tego dostawcy przeskok do LABEL|etykieta
                    if (parts.Count < 3)
                    {
                        MacroBox(report + "Linia WEBIFORDER wymaga dostawcy i etykiety.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    if (!orders.ContainsKey(parts.P(2)))
                    {
                        if (!JumpTo(parts.P(3)))
                            return "";
                        continue;
                    }
                    break;
                case "WEBORDERS":
                    // WEBORDERS|komunikat: zatrzymuje makro, gdy nie ma żadnego zamówienia
                    if (orders.Count == 0)
                    {
                        MacroBox(report + (parts.Count >= 2 ? parts.P(2) : "Nie ma żadnego zamówienia."), "Makro zatrzymane", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                case "WEBORDERROW":
                {
                    // WEBORDERROW|okno|siatka|kolumna numeru|dostawca|nazwa|pierwsza strona|następna strona|limit w ms
                    var supplierKey = parts.Count >= 8 ? parts.P(5) : "";
                    if (parts.Count < 8 || !orders.ContainsKey(supplierKey))
                    {
                        MacroBox(report + "Linia WEBORDERROW wymaga wszystkich pól i numeru zamówienia dostawcy.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    var step = new Step { Title = parts.P(2), Grid = parts.P(3), NumberColumn = parts.I(4), FirstPage = parts.P(7), NextPage = parts.P(8) };
                    problem = WebOrderRow(step, orders[supplierKey], supplierKey, parts.P(6), parts.I(9, 10000));
                    if (problem != "")
                    {
                        MacroBox(report + problem + "\n\nMakro zatrzymane na linii " + index + ".", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                }
                case "WEBERRORS":
                {
                    // WEBERRORS|okno|element strony|dozwolone (po średniku)|limit w ms: każdy błąd pobrania musi być dozwolony.
                    // Dalej (od 1.39, starsze pomijają) błąd artykułu niezamówionego i jego obsługa: |tekst błędu|przycisk
                    // Przetw. ano.|pole zamówienia|Tworzenie kodu|Zatwierdź|dostawca|nazwa|pochodzenie (po średniku)|pole kodu
                    // dostawcy|lista dostawców|Zatwierdź dostawcy|okno pytania|tekst|odpowiedź
                    if (parts.Count < 4)
                    {
                        MacroBox(report + "Linia WEBERRORS wymaga okna, elementu i dozwolonych błędów.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    var unorderedStep = parts.Count >= 19 && IsNewWindow(parts.P(2)) ? new UnorderedStep
                    {
                        Text = parts.P(6), Handle = parts.P(7), Field = parts.P(8), Create = parts.P(9), Approve = parts.P(10),
                        Supplier = parts.P(11), SupplierName = parts.P(12), Origins = parts.P(13), SupplierField = parts.P(14),
                        SupplierGrid = parts.P(15), SupplierApprove = parts.P(16), Dialog = parts.P(17), DialogText = parts.P(18), DialogButton = parts.P(19)
                    } : null;
                    problem = WebErrors(parts.P(2), parts.P(3), parts.P(4).Split(';'), unorderedStep?.Text ?? "", parts.I(5, 30000), out var summary, out var unordered);
                    if (problem == "" && unorderedStep != null && unordered.Count > 0)
                    {
                        var target = orders.TryGetValue(unorderedStep.Supplier, out var current) ? current : "";
                        problem = HandleUnordered(parts.P(2), parts.P(3), unorderedStep, unordered, ref target, out var assigned);
                        // Numer także po błędzie: część artykułów mogła już wejść na to zamówienie.
                        if (target != "" && target != current)
                        {
                            orders[unorderedStep.Supplier] = target;
                            vars["ORDER" + unorderedStep.Supplier] = target;
                            lock (MacroCollected)
                                MacroCollected.Codes.Add(unorderedStep.Supplier + "=" + target);
                        }
                        if (assigned > 0)
                            report += "Artykuły niezamówione dopisane do zamówienia " + target + " dostawcy " + unorderedStep.Supplier + ": " + assigned + "\n";
                    }
                    if (problem != "")
                    {
                        MacroBox(report + problem + "\n\nMakro zatrzymane na linii " + index + ".", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    report += summary + "\n";
                    break;
                }
                case "WEBRESULT":
                    // WEBRESULT|numer zamówienia|dostawca|Nr BL: para dla WEBHEADERS i WEBCLOSE bez wcześniejszego WEBROWS
                    if (parts.Count < 4)
                    {
                        MacroBox(report + "Linia WEBRESULT wymaga numeru zamówienia, dostawcy i Nr BL.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    wanted[Ahk.ListKey(parts.Raw(4), parts.Raw(3))] = new WantedItem(parts.P(4), parts.P(3));
                    results[Ahk.ListKey(parts.Raw(4), parts.Raw(3))] = parts.P(2);
                    break;
                case "STOP":
                    // STOP|komunikat: kończy makro błędem
                    MacroBox(report + (parts.Count >= 2 ? parts.P(2) : "Makro zatrzymane.") + OpenMessages() + "\n\nMakro zatrzymane na linii " + index + ".", "Błąd makra", MessageBoxIcon.Warning);
                    return "";
                case "WEBVATCODE":
                    // WEBVATCODE|EAN|kod stawki: stawka artykułu dla WEBFIXCN; linia bez EAN-u czyści listę
                    if (parts.Count < 3)
                        vatCodes.Clear();
                    else
                        vatCodes[Ahk.LTrimZeros(parts.P(2))] = parts.P(3);
                    break;
                case "WEBFIXCN":
                {
                    // WEBFIXCN|okno|adres listy|element listy|nagłówek kolumny|dobra wartość|adres karty|pole EAN|pole CN|kod CN|
                    // pole VAT|zatwierdzenie|okno pytania|tekst pytania|odpowiedź|powrót, opcjonalnie |adres karty|pole EAN|pole VAT|zatwierdzenie
                    if (parts.Count < 16)
                    {
                        MacroBox(report + "Linia WEBFIXCN wymaga wszystkich pól.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    var step = new Step
                    {
                        Title = parts.P(2), Grid = "*", List = parts.P(3), ListElement = parts.P(4), Header = parts.P(5), Good = parts.P(6),
                        Card = parts.P(7), Ean = parts.P(8), Cn = parts.P(9), CnCode = parts.P(10), Vat = parts.P(11),
                        Save = parts.P(12), Dialog = parts.P(13), DialogText = parts.P(14), DialogButton = parts.P(15), Back = parts.P(16)
                    };
                    step.Cards.Add(new CardVariant(step.Card, step.Ean, step.Vat, step.Save));
                    if (parts.Count >= 20)
                        step.Cards.Add(new CardVariant(parts.P(17), parts.P(18), parts.P(19), parts.P(20)));
                    problem = WebFixCn(step, vatCodes, out var fixedCount);
                    if (fixedCount > 0)
                        report += "Poprawione artykuły z błędem: " + fixedCount + "\n";
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                }
                case "WEBLABELS":
                {
                    // WEBLABELS|okno|okno pytań|limit stron|PRINT albo TEST|końce rejonów (koniec:procent po przecinku)|limit PDF w ms
                    if (parts.Count < 6)
                    {
                        MacroBox(report + "Linia WEBLABELS wymaga okna, okna pytań, limitu stron, trybu i końców rejonów.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    problem = WebLabels(parts.P(2), parts.P(3), parts.I(4), Ahk.Eq(parts.P(5), "PRINT"), parts.P(6), parts.I(7, 900000), out var summary);
                    report += summary;
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                }
                case "WEBTILLS":
                {
                    // WEBTILLS|okno|SEND albo TEST|limit wysyłania w ms
                    if (parts.Count < 3)
                    {
                        MacroBox(report + "Linia WEBTILLS wymaga okna i trybu.", "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    problem = WebTills(parts.P(2), Ahk.Eq(parts.P(3), "SEND"), parts.I(4, 900000), out var tills);
                    report += tills;
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    break;
                }
                case "MARKETOPEN":
                case "MARKETMENU":
                case "MARKETDATE":
                case "MARKETCLICK":
                case "MARKETTEXT":
                case "MARKETSAVE":
                case "MARKETCSV":
                case "MARKETREPORT":
                case "MARKETEND":
                    // Program kasowy Market 3.0 (od 1.47), opis linii w PlayerMarket.cs
                    problem = MarketCommand(cmd, parts, out var marketNote);
                    if (problem != "")
                    {
                        MacroBox(report + StopAt(problem), "Błąd makra", MessageBoxIcon.Warning);
                        return "";
                    }
                    if (cmd == "MARKETSAVE")
                        report += "Zapisano: " + parts.P(2) + "\n";
                    if (cmd == "MARKETCSV")
                        report += "Zapisano: " + parts.P(4) + "\n" + marketNote;
                    if (cmd == "MARKETREPORT")
                        report += marketNote;
                    break;
                case "WEBSHOW":
                    // WEBSHOW|okno|elementy po przecinku: tylko pokazuje ich HTML (do Schowka), niczego nie klika
                    if (parts.Count >= 3)
                        MacroBox(WebShow(parts.P(2), parts.P(3)), "HTML elementów (skopiowano do Schowka)");
                    return "";
                default:
                    MacroBox("Nieznane polecenie: " + cmd + "\n\nMakro zatrzymane na linii " + index + ".\nByć może ten odtwarzacz jest za stary.", "Błąd makra", MessageBoxIcon.Warning);
                    return "";
            }
            Pause(50);
        }

        if (report != "" || PageNotes != "" && !PartMode)
            MacroBox(report, "Makro zakończone", MessageBoxIcon.Information);
        else if (!PartMode)
            Notify("Zakończono", "Makro ze schowka zostało wykonane.");
        return "";
    }

    /// <summary>Numer linii LABEL|nazwa za linią start; 0, gdy jej nie ma.</summary>
    static int LabelLine(string[] lines, string name, int start)
    {
        for (var i = start + 1; i <= lines.Length; i++)
        {
            var parts = lines[i - 1].Trim().Split('|');
            if (parts.Length >= 2 && Ahk.Eq(parts[0].Trim(), "LABEL") && Ahk.Eq(parts[1].Trim(), name))
                return i;
        }
        return 0;
    }

    /// <summary>Linia z makrem w Schowku albo w pliku od agenta: pierwsza linia poleceń (po komentarzach) to znane polecenie.</summary>
    public static bool IsMacro(string text) =>
        Regex.IsMatch(text, @"^(\s*(#[^\n]*)?\r?\n)*\s*(#[^\n]*\r?\n\s*)*(ASK|CLICK|TEXT|KEY|SLEEP|WEB[A-Z]+|WIN[A-Z]+|EXCEL[A-Z]+|PDF[A-Z]+|FILE[A-Z]+|MARKET[A-Z]+)\s*[|;]",
            RegexOptions.IgnoreCase);
}
