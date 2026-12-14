using System;
using System.Collections.Generic;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;
using System.Windows.Forms;

namespace Intermanage.AutoJob;

/// <summary>
/// Kilka Mercalys naraz (linia #LANES|n): Mercalys długo przygotowuje raport, a Excel wypełnia się w chwilę, więc każde
/// okno robi swoją część, a odtwarzacz przełącza się między nimi w czasie czekania. Wszystko w jednym wątku: część idzie
/// do pierwszego długiego czekania (WEBPAGE, EXCELSAVE, PDFSAVE), wtedy odtwarzacz obsługuje inne okna. Polecenia części
/// trafiają tylko do jej okna (ahk_id zamiast tytułu Mercalys). Nowy skoroszyt dostaje część, której wzór nagłówka
/// pasuje, a gdy czeka tylko jedna część, ona. PDF robi naraz jedno okno.
/// </summary>
sealed partial class Player
{
    sealed class Lane
    {
        public int No;
        public string Title = "";
        public IntPtr Hwnd;
        public uint Pid;
        public bool Dead;
        public LaneContext? Ctx;
        public Job? Job;
        public bool Clean;
        public int Last;
    }

    sealed class Job
    {
        public Part Part = new();
        public int Index;
        public int Attempt;
        public long Started;
        public long NotBefore;
        public bool Pdf;
    }

    void PlayLanes(Plan plan, int wanted)
    {
        var found = Regex.Match(plan.Head, @"^WINOPEN\|[^|\r\n]*\|([^\r\n]*)$", RegexOptions.Multiline | RegexOptions.IgnoreCase);
        var password = found.Success ? found.Groups[1].Value.Trim() : "";
        var note = new StringBuilder();
        var windows = new List<IntPtr>();
        var problem = LaneWindows(wanted, password, windows, note);
        if (problem != "")
        {
            MacroBox(problem, "Błąd makra", MessageBoxIcon.Warning);
            return;
        }
        var lanes = new List<Lane>();
        for (var i = 0; i < windows.Count; i++)
            lanes.Add(new Lane { No = i + 1, Title = Win.IdTitle(windows[i]), Hwnd = windows[i], Pid = Win.Pid(windows[i]) });
        var jobs = new List<Job>();
        for (var i = 0; i < plan.Parts.Count; i++)
        {
            var part = plan.Parts[i];
            jobs.Add(new Job { Part = part, Index = i + 1, Pdf = Ahk.Has(part.Body + part.Alt, "PDFSAVE") });
        }
        var excelSeen = ExcelSnapshot();
        var pdfSeen = PdfSnapshot();
        var claimed = new HashSet<string>();
        var unknown = new Dictionary<string, long>();
        var done = new StringBuilder();
        var failed = new StringBuilder();
        while (true)
        {
            var busy = lanes.Count(lane => lane.Ctx != null);
            if (jobs.Count == 0 && busy == 0)
                break;
            if (lanes.All(lane => lane.Dead))
            {
                // Żadne okno nie działa: reszta raportów na liście nieudanych (do „Dokończ brakujące raporty”).
                foreach (var job in jobs)
                    failed.Append(job.Part.Name).Append(":\nŻaden Mercalys nie jest zalogowany.\n\n");
                jobs.Clear();
                break;
            }
            AssignWorkbooks(lanes, excelSeen, claimed, unknown, note);
            foreach (var lane in lanes)
            {
                if (lane.Dead)
                    continue;
                if (lane.Ctx == null)
                {
                    var next = NextJob(jobs, lanes);
                    if (next == null)
                        continue;
                    StartJob(lane, next, plan, excelSeen, pdfSeen);
                    LaneStatus(lanes);
                }
                var outcome = RunLane(lane, out var text);
                if (outcome == "WAIT")
                    continue;
                var job = lane.Job!;
                if (outcome == "DONE")
                {
                    done.Append(text);
                    lane.Clean = true;
                    lane.Last = job.Index;
                }
                else
                {
                    lane.Clean = false;
                    var shown = CleanAfterFailure(lane.Pid);
                    if (shown != "")
                        text += "\nKomunikat Mercalys: " + shown;
                    var lost = lanes.Count(other => !other.Dead) > 1 ? LaneLost(lane, password) : "";
                    if (lost != "")
                    {
                        // Okno wypadło z pracy (zamknięte, wylogowane bez ponownego logowania): raport bierze inne
                        // okno, a ta próba się nie liczy, bo to nie raport zawiódł.
                        lane.Dead = true;
                        job.Attempt--;
                        jobs.Insert(0, job);
                        note.Append("Mercalys ").Append(lane.No).Append(" odpadł w trakcie (").Append(lost).Append("), reszta raportów na pozostałych.\n");
                        Notify("Mercalys " + lane.No + " odpadł, raporty idą na pozostałych.");
                    }
                    else if (job.Attempt >= job.Part.Tries || Tick - job.Started > 5400000)
                        failed.Append(job.Part.Name).Append(" (próby: ").Append(job.Attempt).Append("):\n").Append(text).Append("\n\n");
                    else
                    {
                        job.NotBefore = Tick + 5000 * job.Attempt;
                        jobs.Insert(0, job);
                        Notify("Błąd, ponawiam: " + job.Part.Name);
                    }
                }
                lane.Ctx = null;
                lane.Job = null;
                LaneStatus(lanes);
            }
            Pause(300);
        }
        var summary = note.Length > 0 ? note + "\n" + done : done.ToString();
        if (failed.Length > 0)
        {
            MacroBox("Nie udało się:\n" + failed + summary, "Makro zakończone z błędami", MessageBoxIcon.Warning);
            return;
        }
        PlayPart(plan.Tail, out _);
        if (summary != "")
            MacroBox(summary, "Makro zakończone", MessageBoxIcon.Information);
        else
            Notify("Zakończono", "Makro ze schowka zostało wykonane.");
    }

    /// <summary>
    /// Okna Mercalys do pracy: działające i zalogowane, a brakujące odtwarzacz uruchamia i loguje. Gdy kolejne nie wstanie,
    /// makro idzie na tylu, ile jest (z dopiskiem w podsumowaniu). Zwraca "" albo opis błędu (żadnego okna).
    /// </summary>
    string LaneWindows(int wanted, string password, List<IntPtr> windows, StringBuilder note)
    {
        var problem = WinOpen("Mercalys ahk_exe Mercalys.exe", password);
        if (problem != "")
            return problem;
        foreach (var hwnd in MercalysMains())
        {
            if (windows.Count >= wanted)
                break;
            // Otwarty, ale wylogowany (wygasła sesja): logowanie jak przy WINOPEN.
            if (MercalysLogin(Win.IdTitle(hwnd), password, false) == "")
                windows.Add(hwnd);
        }
        while (windows.Count < wanted)
        {
            Notify("Uruchamiam kolejny Mercalys (" + (windows.Count + 1) + " z " + wanted + ")…");
            var before = MercalysPids();
            IntPtr hwnd;
            try
            {
                hwnd = StartAnotherMercalys(password, windows.Count > 0, out problem);
            }
            catch (MacroStopped)
            {
                throw;
            }
            catch (Exception error)
            {
                // Kolejny Mercalys jest dodatkiem: jego błąd nie może zatrzymać raportów na tych, które już działają.
                hwnd = IntPtr.Zero;
                problem = error.Message;
            }
            if (hwnd == IntPtr.Zero)
            {
                CloseNewMercalys(before, windows);
                note.Append("Raporty na ").Append(windows.Count).Append(" z ").Append(wanted).Append(" Mercalys, kolejny się nie zalogował: ").Append(problem).Append('\n');
                Notify("Kolejny Mercalys się nie zalogował, raporty idą na " + windows.Count + ".");
                break;
            }
            windows.Add(hwnd);
        }
        return windows.Count > 0 ? "" : "Nie znaleziono okna Mercalys.";
    }

    static HashSet<int> MercalysPids()
    {
        var pids = new HashSet<int>();
        foreach (var process in System.Diagnostics.Process.GetProcessesByName("Mercalys"))
        {
            pids.Add(process.Id);
            process.Dispose();
        }
        return pids;
    }

    /// <summary>
    /// Kolejny Mercalys, który nie wstał albo się nie zalogował: jego komunikaty i okna zamykamy, a proces kończymy, żeby
    /// ekran logowania nie przeszkadzał następnym makrom. Procesu, w którym działa okno do pracy, nie ruszamy.
    /// </summary>
    void CloseNewMercalys(HashSet<int> before, List<IntPtr> windows)
    {
        var working = new HashSet<int>(windows.Select(hwnd => (int)Win.Pid(hwnd)));
        foreach (var process in System.Diagnostics.Process.GetProcessesByName("Mercalys"))
        {
            using (process)
            {
                if (before.Contains(process.Id) || working.Contains(process.Id))
                    continue;
                try
                {
                    CleanAfterFailure((uint)process.Id);
                    if (!process.CloseMainWindow() || !process.WaitForExit(5000))
                        process.Kill();
                }
                catch (MacroStopped)
                {
                    throw;
                }
                catch { }
            }
        }
    }

    /// <summary>
    /// Okno części po błędzie: "" = działa (zalogowane albo zalogowane ponownie), inaczej dlaczego odpada z pracy
    /// (zamknięte albo nie da się zalogować).
    /// </summary>
    string LaneLost(Lane lane, string password)
    {
        if (!Win.Exists(lane.Hwnd))
            return "okno Mercalys zostało zamknięte";
        try
        {
            if (MercalysState(lane.Title) != "LOGIN")
                return "";
            if (password == "")
                return "Mercalys się wylogował, a w ustawieniach agenta nie ma hasła";
            var problem = MercalysLogin(lane.Title, password, false);
            return problem == "" ? "" : "Mercalys się wylogował i nie zalogował ponownie: " + problem;
        }
        catch (MacroStopped)
        {
            throw;
        }
        catch (Exception error)
        {
            return error.Message;
        }
    }

    /// <summary>Główne okna Mercalys (z menu albo z logowaniem), bez okien komunikatów.</summary>
    List<IntPtr> MercalysMains()
    {
        var list = new List<IntPtr>();
        foreach (var hwnd in Win.List("ahk_exe Mercalys.exe"))
        {
            var cls = Win.ClassName(hwnd);
            if (cls == "#32770" || cls == "Internet Explorer_TridentDlgFrame")
                continue;
            var docs = Html.Documents(hwnd);
            if (Html.FindElements(docs, MercalysMenu).Count > 0 || Html.FindElements(docs, MercalysPasswordField).Count > 0)
                list.Add(hwnd);
        }
        return list;
    }

    /// <summary>
    /// Kolejny Mercalys z logowaniem. {@code extra}: są już okna do pracy, więc bez hasła nie czekamy 5 minut na
    /// człowieka, tylko robimy raporty na tych, które są.
    /// </summary>
    IntPtr StartAnotherMercalys(string password, bool extra, out string problem)
    {
        if (extra && password == "")
        {
            problem = "w ustawieniach agenta nie ma hasła do Mercalys.";
            return IntPtr.Zero;
        }
        var path = App.Setting("MercalysPath");
        if (path == "" || !System.IO.File.Exists(path))
        {
            problem = "odtwarzacz nie zna położenia Mercalys.";
            return IntPtr.Zero;
        }
        var before = new HashSet<IntPtr>(Win.List("ahk_exe Mercalys.exe"));
        var beforePids = MercalysPids();
        try
        {
            App.Launch(path);
        }
        catch (Exception error)
        {
            problem = "nie udało się uruchomić Mercalys: " + error.Message;
            return IntPtr.Zero;
        }
        var launched = Tick;
        var deadline = Tick + 120000;
        while (true)
        {
            // Nowy Mercalys pokazał sam komunikat (np. limit zalogowanych) albo się zamknął: bez czekania 2 minut.
            if (Tick - launched > 10000)
            {
                var fresh = MercalysPids();
                fresh.ExceptWith(beforePids);
                if (fresh.Count == 0)
                {
                    problem = "kolejny Mercalys zamknął się zaraz po uruchomieniu.";
                    return IntPtr.Zero;
                }
                foreach (var pid in fresh)
                {
                    if (Win.List("ahk_class #32770 ahk_pid " + pid).Count == 0)
                        continue;
                    if (MercalysMains().Any(hwnd => !before.Contains(hwnd)))
                        break;
                    var shown = CleanAfterFailure((uint)pid);
                    problem = "kolejny Mercalys pokazał komunikat" + (shown != "" ? ": " + shown : ".");
                    return IntPtr.Zero;
                }
            }
            foreach (var hwnd in MercalysMains())
            {
                if (before.Contains(hwnd))
                    continue;
                problem = MercalysLogin(Win.IdTitle(hwnd), password, true);
                return problem == "" ? hwnd : IntPtr.Zero;
            }
            if (Tick >= deadline)
            {
                problem = "kolejny Mercalys nie otworzył się w ciągu 2 minut.";
                return IntPtr.Zero;
            }
            Pause(500);
        }
    }

    /// <summary>Następna część do zrobienia: po przerwie po błędzie, a PDF tylko gdy żadne okno nie czeka na PDF.</summary>
    static Job? NextJob(List<Job> jobs, List<Lane> lanes)
    {
        var pdfBusy = lanes.Any(lane => lane.Job != null && lane.Job.Pdf);
        for (var i = 0; i < jobs.Count; i++)
        {
            var job = jobs[i];
            if (job.NotBefore > Tick || (job.Pdf && pdfBusy))
                continue;
            jobs.RemoveAt(i);
            return job;
        }
        return null;
    }

    /// <summary>
    /// Część od początku w oknie: z początkiem makra i krokami ponowienia (#ALT), gdy okno nie stoi po poprzedniej części
    /// tego samego raportu.
    /// </summary>
    static void StartJob(Lane lane, Job job, Plan plan, HashSet<string> excelSeen, HashSet<string> pdfSeen)
    {
        job.Attempt++;
        if (job.Started == 0)
            job.Started = Tick;
        var fresh = !lane.Clean || lane.Last != job.Index - 1;
        var body = fresh && job.Part.Alt != "" ? job.Part.Alt : job.Part.Body;
        var text = PinMercalys((fresh ? plan.Head : "") + body, lane.Title);
        lane.Job = job;
        lane.Ctx = new LaneContext { Lines = text.Replace("\r", "").Split('\n'), ExcelSeen = excelSeen, PdfSeen = pdfSeen };
    }

    /// <summary>Tytuł Mercalys w makrze zamieniony na jedno okno ("ahk_id 0x…"): pełny opis okna i pole "|Mercalys|".</summary>
    static string PinMercalys(string text, string window) =>
        text.Replace("Mercalys ahk_exe Mercalys.exe", window).Replace("|Mercalys|", "|" + window + "|");

    /// <summary>
    /// Mercalys po udanym WINOPEN: okno na wierzchu, gdy pasuje do opisu (po zalogowaniu główne okno bywa nowe), inaczej
    /// pierwsze pasujące.
    /// </summary>
    static IntPtr OpenedMercalys(string title)
    {
        var all = Win.List(title);
        // Jeden Mercalys: bez przypinania, jak przed 1.11. Mercalys potrafi po bonach PDF pokazać stronę w nowym oknie,
        // a przypięte stare okno czekałoby na nią do końca limitu.
        if (all.Count <= 1)
            return IntPtr.Zero;
        var active = Win.Foreground();
        return all.Contains(active) ? active : all.Count > 0 ? all[0] : IntPtr.Zero;
    }

    /// <summary>Jedna tura części: do końca (DONE), do błędu (ERROR) albo do długiego czekania (WAIT).</summary>
    string RunLane(Lane lane, out string text)
    {
        PartMode = true;
        PartError = "";
        PartReport = "";
        var result = "";
        try
        {
            result = PlayMacro("", lane.Ctx);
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
        if (PartError != "")
        {
            text = PartError;
            return "ERROR";
        }
        text = result == "SUSPEND" ? "" : PartReport;
        return result == "SUSPEND" ? "WAIT" : "DONE";
    }

    /// <summary>Długie czekanie linii zaczyna się przy pierwszym jej sprawdzeniu.</summary>
    static void LaneWaitStart(LaneContext ctx, int index, int timeout)
    {
        if (ctx.WaitIndex == index)
            return;
        ctx.WaitIndex = index;
        ctx.WaitUntil = Tick + timeout;
        ctx.ExcelSince = Tick;
    }

    static string LaneSuspend(LaneContext ctx, int index, string report)
    {
        ctx.Index = index - 1; // wznowienie sprawdza tę samą linię
        ctx.Report = report;
        return "SUSPEND";
    }

    /// <summary>
    /// Nowe skoroszyty dla części czekających na Excela: po wzorze nagłówka; bez pasującego wzoru tylko, gdy czeka jedna
    /// część, a przy kilku po minucie ta, która czeka najdłużej (z dopiskiem w podsumowaniu).
    /// </summary>
    void AssignWorkbooks(List<Lane> lanes, HashSet<string> excelSeen, HashSet<string> claimed, Dictionary<string, long> unknown, StringBuilder note)
    {
        var waiting = lanes.Where(lane => lane.Ctx != null && lane.Ctx.ExcelWait && lane.Ctx.Excel == null).ToList();
        if (waiting.Count == 0)
            return;
        foreach (var item in ExcelWorkbooks())
        {
            if (waiting.Count == 0)
                break;
            if (excelSeen.Contains(item.Key) || claimed.Contains(item.Key))
                continue;
            if (!ExcelReady(item))
                continue;
            var text = WorkbookHeader(item);
            var pick = -1;
            for (var i = 0; i < waiting.Count; i++)
            {
                var match = waiting[i].Ctx!.ExcelMatch;
                if (match != "" && text != "")
                {
                    try
                    {
                        if (Ahk.Match(text, "is)" + match))
                        {
                            pick = i;
                            break;
                        }
                    }
                    catch { }
                }
            }
            if (pick < 0 && waiting.Count == 1)
                pick = 0;
            if (pick < 0)
            {
                if (!unknown.ContainsKey(item.Key))
                    unknown[item.Key] = Tick;
                if (Tick - unknown[item.Key] < 60000)
                    continue;
                pick = 0;
                for (var i = 0; i < waiting.Count; i++)
                {
                    if (waiting[i].Ctx!.ExcelSince < waiting[pick].Ctx!.ExcelSince)
                        pick = i;
                }
                var name = Com.Str(item.Book, "Name");
                note.Append("Nie rozpoznano raportu w skoroszycie ").Append(name).Append(", zapisany jako ").Append(waiting[pick].Job!.Part.Name).Append('\n');
            }
            var lane = waiting[pick];
            waiting.RemoveAt(pick);
            lane.Ctx!.Excel = item;
            claimed.Add(item.Key);
        }
    }

    /// <summary>Stan dla agenta i podpowiedzi ikony: co robi każde okno.</summary>
    void LaneStatus(List<Lane> lanes)
    {
        var text = string.Join("; ", lanes.Where(lane => lane.Job != null)
            .Select(lane => "Mercalys " + lane.No + ": " + lane.Job!.Part.Name + (lane.Job.Attempt > 1 ? ", próba " + lane.Job.Attempt : "")));
        if (text == "")
            return;
        lock (remoteLock)
        {
            if (RemoteId != "" && !RemoteFinished)
                WriteRemote("RUNNING", text);
        }
        app.SetTip("Makro: " + text + ". Esc zatrzymuje");
    }
}
