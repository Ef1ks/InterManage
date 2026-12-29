using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using System.Windows.Forms;

namespace Intermanage.AutoJob;

/// <summary>Skoroszyt otwarty w którymś Excelu: key = okno Excela + pełna nazwa skoroszytu.</summary>
sealed class Workbook
{
    public Workbook(string key, object book, object app)
    {
        Key = key;
        Book = book;
        App = app;
    }

    public string Key { get; }
    public object Book { get; }
    public object App { get; }
}

/// <summary>Kliknięcie myszą w punkt ekranu (polecenie CLICK), przez SendInput.</summary>
static class Mouse
{
    [DllImport("user32.dll")] static extern bool SetCursorPos(int x, int y);
    [DllImport("user32.dll")] static extern void mouse_event(uint flags, uint dx, uint dy, uint data, UIntPtr extra);

    const uint LeftDown = 0x0002;
    const uint LeftUp = 0x0004;

    public static void Click(int x, int y)
    {
        SetCursorPos(x, y);
        mouse_event(LeftDown, 0, 0, 0, UIntPtr.Zero);
        mouse_event(LeftUp, 0, 0, 0, UIntPtr.Zero);
    }
}

/// <summary>Okna programów, PDF w Acrobacie, Excel, okno wyboru pliku i Mercalys wyłączony (uruchomienie, logowanie).</summary>
sealed partial class Player
{
    const string PdfMercalysTemp = @"N:\AVISOCONFIG\TEMP";

    // --- Mercalys: okno, uruchomienie i logowanie ---

    string WinOpen(string title, string password)
    {
        var hwnd = Win.Find(title);
        var started = false;
        if (hwnd == IntPtr.Zero)
        {
            if (!Ahk.Has(title, "Mercalys.exe"))
                return "Nie znaleziono okna \"" + title + "\". Uruchom program i spróbuj ponownie.";
            var problem = StartMercalys(title);
            if (problem != "")
                return problem;
            started = true;
            hwnd = Win.Find(title);
        }
        if (!ActivateWindow(title, ref hwnd, started ? 30000 : 15000))
            return "Okno \"" + title + "\" nie stało się aktywne.";
        if (Ahk.Has(title, "Mercalys.exe"))
        {
            RememberMercalysPath(hwnd);
            return MercalysLogin(title, password, started);
        }
        return "";
    }

    /// <summary>
    /// Okno na wierzch w limicie, próbami po 5 s. Między próbami szukamy okna od nowa: świeżo uruchomiony Mercalys
    /// zamienia ekran ładowania na główne okno, a pierwszy znaleziony uchwyt potrafi już nie istnieć.
    /// </summary>
    bool ActivateWindow(string title, ref IntPtr hwnd, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        while (true)
        {
            if (hwnd != IntPtr.Zero && Win.Activate(hwnd, 5000))
                return true;
            if (Tick >= deadline)
                return false;
            Pause(500);
            var again = Win.Find(title);
            if (again != IntPtr.Zero)
                hwnd = again;
        }
    }

    /// <summary>Ścieżka do Mercalys.exe zapamiętywana, gdy program działa, więc zwykle nie trzeba jej podawać.</summary>
    static void RememberMercalysPath(IntPtr hwnd)
    {
        var path = Win.ProcessPath(hwnd);
        if (path != "" && path != App.Setting("MercalysPath"))
            App.SaveSetting("MercalysPath", path);
    }

    string StartMercalys(string title)
    {
        var path = App.Setting("MercalysPath");
        if (path == "" || !File.Exists(path))
        {
            if (RemoteId != "")
                return "Mercalys jest na tym komputerze wyłączony, a odtwarzacz nie zna jeszcze jego położenia. Uruchom tam Mercalys.";
            app.ShowBox("Mercalys jest wyłączony, a odtwarzacz nie zna jeszcze jego położenia.\n\n"
                + "W następnym oknie wskaż Mercalys.exe albo skrót, którym go uruchamiasz. Wystarczy raz.", App.Product, MessageBoxIcon.Information);
            path = App.SelectFile("Wskaż Mercalys.exe albo jego skrót", "Program albo skrót (*.exe; *.lnk)|*.exe;*.lnk");
            if (path == "")
                return "Mercalys jest wyłączony. Uruchom go i spróbuj ponownie.";
            App.SaveSetting("MercalysPath", path);
        }
        Notify("Uruchamiam Mercalys…");
        try
        {
            App.Launch(path);
        }
        catch (Exception error)
        {
            return "Nie udało się uruchomić Mercalys (" + path + "): " + error.Message;
        }
        return Win.Wait(title, 120000, Pause) == IntPtr.Zero ? "Mercalys nie otworzył się w ciągu 2 minut." : "";
    }

    /// <summary>
    /// Ekran logowania (login wpisany przez Mercalys) albo już menu główne. Po Enterze program startuje 10-15 s, więc
    /// czekamy na menu i chwilę dłużej. Działający Mercalys z widocznym menu idzie dalej od razu (jedno sprawdzenie).
    /// Okno, które jest, ale bez menu i bez logowania (dopiero się wczytuje albo stoi na komunikacie z „Powrót”), dostaje
    /// do 20 s: wcześniej sprawdzenie bez czekania brało wczytujące się logowanie za zalogowany program i makro stało.
    /// </summary>
    string MercalysLogin(string title, string password, bool started)
    {
        var deadline = Tick + (started ? 120000 : 20000);
        var waited = false;
        var dismissed = false;
        while (true)
        {
            var state = MercalysState(title);
            if (state == "MENU")
            {
                // Po „Powrót” menu pojawia się po 5-10 s i jeszcze się wczytuje.
                if (started || waited)
                    Pause(dismissed ? 10000 : 5000);
                return "";
            }
            if (state == "LOGIN")
                break;
            if (state == "NOTICE")
            {
                dismissed = true;
                deadline = Math.Max(deadline, Tick + 60000);
            }
            if (Tick >= deadline)
                return started ? "Mercalys nie pokazał ani logowania, ani menu głównego w ciągu 2 minut." : "";
            waited = true;
            Pause(300);
        }
        if (password == "")
        {
            Notify("Zaloguj się w Mercalys, makro ruszy samo po zalogowaniu.");
            if (WaitForMercalysMenu(title, 300000) != "")
                return "Nie zalogowano się w Mercalys w ciągu 5 minut (w ustawieniach agenta nie ma hasła do Mercalys).";
        }
        else
        {
            var problem = EnsureMercalysLogin(title);
            if (problem != "")
                return problem;
            problem = WebKey(title, MercalysPasswordField, "^a{Del}", 10000);
            if (problem != "")
                return problem;
            Typing.SendText(password);
            Typing.Send("{Enter}");
            if (WaitForMercalysMenu(title, 90000) != "")
                return WebWait(title, MercalysPasswordField, "", 0) == ""
                    ? "Mercalys nie przyjął hasła. Popraw je w aplikacji (Do pobrania → Logowanie do Mercalys)."
                    : "Mercalys nie pokazał menu głównego w ciągu 90 s od logowania.";
        }
        Pause(5000);
        return "";
    }

    /// <summary>Menu główne w limicie; komunikat z „Powrót” zamiast menu (pierwsze wejście w sklepie danego dnia) zamyka.</summary>
    string WaitForMercalysMenu(string title, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        var dismissed = false;
        while (true)
        {
            var state = MercalysState(title);
            if (state == "MENU")
            {
                if (dismissed)
                    Pause(5000); // menu po „Powrót” jeszcze się wczytuje (dalsze 5 s dokłada logowanie)
                return "";
            }
            if (state == "NOTICE")
            {
                dismissed = true;
                deadline = Math.Max(deadline, Tick + 60000);
            }
            if (Tick >= deadline)
                return "Nie pojawił się element \"" + MercalysMenu + "\".";
            Pause(300);
        }
    }

    /// <summary>
    /// "MENU", "LOGIN", "NOTICE" (zamknięty komunikat z „Powrót”, menu przyjdzie za 5-10 s) albo "" (jeszcze nic).
    /// Komunikat z „Powrót” (bywa przy pierwszym wejściu w sklepie w danym dniu) szukamy poza stroną końca okresu
    /// tylko wtedy, gdy nie ma menu ani logowania, więc zalogowany Mercalys nic na tym nie traci.
    /// </summary>
    string MercalysState(string title)
    {
        // Koniec okresu (FinDePeriode/FP-E007, raz dziennie przy pierwszym wejściu) potrafi stać obok menu, więc
        // sprawdzamy go przed menu, ale tylko na tej stronie: „Powrót” na innych ekranach zostaje nietknięty.
        if (DismissMercalysNotice(title, true))
            return "NOTICE";
        if (WebWait(title, MercalysMenu, "", 0) == "")
            return "MENU";
        if (WebWait(title, MercalysPasswordField, "", 0) == "")
            return "LOGIN";
        return DismissMercalysNotice(title, false) ? "NOTICE" : "";
    }

    /// <summary>
    /// Klika „Powrót” na komunikacie Mercalys. Przycisk ma id btnB1_Retour_LnkBouton albo (koniec okresu, FP-E007)
    /// btnB1_Abandon_LnkBouton i bywa bez tekstu (sam obrazek). periodEndOnly: tylko na stronie FinDePeriode.
    /// </summary>
    bool DismissMercalysNotice(string title, bool periodEndOnly)
    {
        foreach (var hwnd in Win.List(title))
        {
            foreach (var doc in Html.Documents(hwnd))
            {
                if (!Html.PageLoaded(doc))
                    continue;
                if (periodEndOnly)
                {
                    var address = "";
                    try { address = Html.Url(doc); } catch { }
                    if (!Ahk.Match(address, @"i)/FinDePeriode/FP-E\d+\.aspx"))
                        continue;
                }
                var button = Html.ById(doc, "btnB1_Retour_LnkBouton") ?? Html.ById(doc, "btnB1_Abandon_LnkBouton");
                if (button == null)
                {
                    foreach (var element in Html.AllElements(doc))
                    {
                        if (Ahk.Match(Com.Str(element, "id"), @"i)^btnB\d+_(Retour|Abandon)_LnkBouton$") || Html.IsButton(element, "Powrót"))
                        {
                            button = element;
                            break;
                        }
                    }
                }
                if (button == null || Com.Truthy(button, "disabled") || !Html.IsShown(button))
                    continue;
                Activate(hwnd);
                try { Html.ClickWithoutWaiting(doc, button); }
                catch { continue; }
                Pause(1000); // strona po Powrót dopiero się przeładowuje
                return true;
            }
        }
        return false;
    }

    /// <summary>
    /// Login wpisuje zwykle Mercalys, ale pole bywa puste. Wtedy bierzemy login z adresu strony logowania (login=…), a bez
    /// niego ostatni widziany w polu; wypełnione pole tylko zapamiętujemy na taki raz.
    /// </summary>
    string EnsureMercalysLogin(string title)
    {
        var shown = "";
        var address = "";
        foreach (var hwnd in Win.List(title))
        {
            foreach (var item in Html.FindElements(Html.Documents(hwnd), MercalysLoginField))
            {
                if (!(Html.PageLoaded(item.Doc) && Html.IsShown(item.Element)))
                    continue;
                shown = Com.Str(item.Element, "value").Trim();
                try { address = Html.Url(item.Doc); } catch { }
                break;
            }
        }
        if (shown != "")
        {
            if (shown != App.Setting("MercalysLogin"))
                App.SaveSetting("MercalysLogin", shown);
            return "";
        }
        var found = Regex.Match(address, @"[?&]login=([^&#]+)", RegexOptions.IgnoreCase);
        var login = found.Success ? Uri.UnescapeDataString(found.Groups[1].Value).Trim() : App.Setting("MercalysLogin");
        if (login == "")
            return "Pole loginu w Mercalys jest puste, a odtwarzacz nie zna loginu. Zaloguj się raz ręcznie i spróbuj ponownie.";
        var problem = WebKey(title, MercalysLoginField, "^a{Del}", 10000);
        if (problem != "")
            return problem;
        Typing.SendText(login);
        return WebValue(title, MercalysLoginField, "i)^" + Regex.Escape(login) + "$", 3000, out _) == ""
            ? "" : "Nie udało się wpisać loginu \"" + login + "\" w Mercalys.";
    }

    // --- Okna PDF: zamykanie i drukowanie ---

    /// <summary>Tyle po zamknięciu PDF-a czekamy na następny: po integracji alkoholi Mercalys otwiera 2-3 raporty po kolei.</summary>
    const int NextPdfMs = 6000;

    /// <summary>
    /// Ostatni PDF przychodzi po chwili: zamykamy dopiero, gdy okna i ich tytuły nie zmieniają się przez 4 sekundy. Po
    /// zamknięciu czeka na kolejne (drugi i trzeci PDF przychodzą czasem kilka sekund po zamknięciu pierwszego) i też je
    /// zamyka. Acrobat zawieszony przy otwieraniu następnego PDF-a jest zamykany siłą, żeby makro nie stało.
    /// </summary>
    string WinCloseAll(string title, int timeoutMs)
    {
        WaitForStableWindows(title, timeoutMs);
        var forced = false;
        for (var i = 0; i < 8; i++)
        {
            var found = OpenWindows(title);
            if (found.Count == 0)
                return forced ? "Program PDF się zawiesił i został zamknięty siłą." : "";
            foreach (var hwnd in found)
                forced |= ClosePdfWindow(hwnd);
            WaitForNextWindow(title, NextPdfMs);
        }
        return OpenWindows(title).Count == 0 ? "" : "Program PDF nie zamknął się sam, zamknij PDF-y ręcznie.";
    }

    /// <summary>Okna programu PDF do zamknięcia, także puste (sam program bez dokumentu też musi się zakończyć).</summary>
    static List<IntPtr> OpenWindows(string title) => Win.List(title);

    /// <summary>
    /// Zamyka całe okno programu PDF (WM_CLOSE), razem ze wszystkimi dokumentami. Mercalys czeka, aż program PDF się
    /// zakończy: samo zamknięcie dokumentów (Ctrl+W, RetiloDo 1.10-1.11) zostawiało Acrobata włączonego i Mercalys stał.
    /// Acrobat zajęty otwieraniem kolejnego bonu dostaje do 30 s, zanim okno dostanie WM_CLOSE. Gdy okno dalej jest
    /// (np. pytanie o zapis), Ctrl+W, a zawieszone albo dalej otwarte kończy program siłą; true, gdy tak było.
    /// </summary>
    bool ClosePdfWindow(IntPtr hwnd)
    {
        if (IsPdfProgram(hwnd))
        {
            // Acrobat otwierający kolejny bon potrafi kilkanaście sekund nie odpowiadać: czekamy, zamiast go od razu zamykać.
            var hungUntil = Tick + 30000;
            while (Win.Exists(hwnd) && !Win.Responds(hwnd) && Tick < hungUntil)
                Pause(500);
        }
        Win.Close(hwnd);
        if (Win.WaitClose(hwnd, 3000, Pause))
            return false;
        for (var i = 0; i < 10; i++)
        {
            if (!Win.Exists(hwnd))
                return false;
            if (!Win.Responds(hwnd))
                break;
            if (Win.Activate(hwnd, 300))
                Typing.Send("^w");
            Pause(500);
        }
        if (!Win.Exists(hwnd))
            return false;
        // Zawieszony Acrobat zwykle odżywa po otwarciu PDF-a: dajemy mu chwilę, zanim zamkniemy go siłą.
        Win.Close(hwnd);
        if (Win.WaitClose(hwnd, 10000, Pause))
            return false;
        return IsPdfProgram(hwnd) && Win.KillProcess(hwnd);
    }

    /// <summary>Siłą zamykamy tylko przeglądarkę PDF, nigdy inny program, który przypadkiem pasowałby do okna z makra.</summary>
    static bool IsPdfProgram(IntPtr hwnd) =>
        Regex.IsMatch(Win.ProcessName(hwnd), @"^(Acrobat|AcroRd32|SumatraPDF)\.exe$", RegexOptions.IgnoreCase);

    /// <summary>Czeka do <paramref name="quietMs"/> na nowe okno; gdy przyjdzie, czeka, aż ustoi (do 30 s).</summary>
    void WaitForNextWindow(string title, int quietMs)
    {
        var deadline = Tick + quietMs;
        while (Tick < deadline)
        {
            if (OpenWindows(title).Count > 0)
            {
                WaitForStableWindows(title, 30000);
                return;
            }
            Pause(200);
        }
    }

    /// <summary>
    /// PDFPRINTALL z podsumowaniem: bony wydrukowane wcześniej porcjami (#PDFBATCH) dochodzą do liczby, a gdy wydruków
    /// jest mniej niż zamkniętych dostaw, podsumowanie mówi to wprost.
    /// </summary>
    string PrintAllPdfs(string title, int timeoutMs, bool closingRan, int closedCount, int copies = 1)
    {
        var text = PdfPrintAll(title, timeoutMs, copies);
        var found = Regex.Match(text, @"Wydrukowane bony: (\d+)");
        if (PdfBatch.Printed > 0 && found.Success)
            text = text.Replace(found.Value, "Wydrukowane bony: " + (Ahk.Int(found.Groups[1].Value) + PdfBatch.Printed));
        if (PdfBatch.Failed != "")
            text += (Ahk.Has(text, "NIE WYDRUKOWANE") ? "" : "\nNIE WYDRUKOWANE (PDF zostaje otwarty):\n") + PdfBatch.Failed;
        // Każda zamknięta dostawa daje bon: mniej wydruków niż zamknięć widać od razu w podsumowaniu.
        var total = Regex.Match(text, @"Wydrukowane bony: (\d+)");
        if (closingRan && total.Success && Ahk.Int(total.Groups[1].Value) < closedCount)
            text += "\nUWAGA: zamknięte dostawy: " + closedCount + ", wydrukowane bony: " + total.Groups[1].Value
                + ". Sprawdź w Acrobacie, które bony się nie wydrukowały.";
        return text;
    }

    /// <summary>Bony po zatrzymanym zamykaniu dostaw: to samo, co zrobiłaby linia PDFPRINTALL albo WINCLOSEALL na końcu makra.</summary>
    string FinishPdfs(string mode, string title, int closedCount)
    {
        if (mode == "PDFPRINTALL")
            return PrintAllPdfs(title, 20000, true, closedCount);
        return WinCloseAll(title, 20000);
    }

    /// <summary>Bony zebrane od ostatniej porcji (#PDFBATCH): drukuje i zamyka albo tylko zamyka, potem wraca do okna Mercalys.</summary>
    void PdfBatchRun(string returnTitle)
    {
        if (PdfBatch.Mode == "PDFPRINTALL")
        {
            var text = PdfPrintAll(PdfBatch.Title, 15000);
            var found = Regex.Match(text, @"Wydrukowane bony: (\d+)");
            if (found.Success)
                PdfBatch.Printed += Ahk.Int(found.Groups[1].Value);
            var pos = text.IndexOf("NIE WYDRUKOWANE", StringComparison.OrdinalIgnoreCase);
            if (pos >= 0)
                PdfBatch.Failed += Regex.Replace(text.Substring(pos), "^[^\n]*\n", ""); // bez nagłówka „NIE WYDRUKOWANE…”
        }
        else
            WinCloseAll(PdfBatch.Title, 15000);
        var target = Win.Find(returnTitle);
        if (target != IntPtr.Zero)
            Activate(target);
    }

    /// <summary>
    /// Jak WinCloseAll, ale każdy dokument najpierw idzie do drukarki domyślnej (Ctrl+P, Enter), a potem jest zamykany
    /// (Ctrl+W). Nic nie kończy się po cichu: każdy dokument, który został otwarty, trafia do „NIE WYDRUKOWANE” z powodem.
    /// </summary>
    string PdfPrintAll(string title, int timeoutMs, int copies = 1)
    {
        WaitForStableWindows(title, timeoutMs);
        var printed = 0;
        var failed = new StringBuilder();
        var forced = new StringBuilder();
        var stuck = new SortedDictionary<long, string>(); // okno -> powód: tego okna już nie ruszamy
        for (var pass = 0; pass < 3; pass++)
        {
            var progress = false;
            foreach (var hwnd in Win.List(title))
            {
                if (stuck.ContainsKey(hwnd.ToInt64()))
                    continue;
                for (var i = 0; i < 200; i++)
                {
                    if (!Win.Exists(hwnd))
                        break;
                    var name = Win.Title(hwnd);
                    // Po zamknięciu ostatniej karty Acrobat zostaje pustym oknem („Adobe Acrobat Reader”): to nie bon, ale
                    // program trzeba zamknąć całym oknem, bo Mercalys czeka na jego zakończenie.
                    if (!PdfHasDocument(name))
                    {
                        ClosePdfWindow(hwnd);
                        break;
                    }
                    var problem = "";
                    // Kolejne kopie tym samym oknem drukowania: każda to osobny wydruk na drukarce domyślnej.
                    for (var copy = 1; copy <= copies && problem == ""; copy++)
                    {
                        // Acrobat wysyłający poprzednią kopię nie przyjmuje Ctrl+P: druga kopia ginęła bez śladu.
                        problem = copy > 1 ? WaitPdfPrinted(hwnd) : "";
                        if (problem == "")
                            problem = PrintActivePdf(hwnd);
                        if (problem == "" && copies > 1)
                            UiTrace.Add("PDF: kopia " + copy + " z " + copies + " wysłana");
                        if (problem != "" && copy > 1)
                            problem = "wydrukowano " + (copy - 1) + " z " + copies + " kopii, potem " + problem;
                    }
                    // Ostatnia kopia też ma wyjść w całości, zanim Ctrl+W zamknie dokument; kłopot zgłosi samo zamykanie.
                    if (problem == "" && copies > 1)
                        WaitPdfPrinted(hwnd);
                    if (problem != "")
                    {
                        stuck[hwnd.ToInt64()] = name + ": " + problem;
                        break;
                    }
                    printed++;
                    progress = true;
                    UiTrace.Add("PDF wydrukowany: " + name);
                    problem = ClosePdfDocument(hwnd, name);
                    UiTrace.Add("PDF " + (problem == "" ? "zamknięty" : "niezamknięty: " + problem));
                    if (problem == PdfHung)
                    {
                        // Otwarty Acrobat zatrzymuje Mercalys, a bon jest już w drukarce: zamykamy cały program, w razie potrzeby siłą.
                        var killed = ClosePdfWindow(hwnd);
                        if (!Win.Exists(hwnd))
                        {
                            var how = PdfHangNote + (killed ? "; zamknięty siłą" : "; zamknął się sam po prośbie");
                            UiTrace.Add("PDF: Acrobat " + how);
                            forced.Append(name).Append(" (").Append(how).Append(")\n");
                            break;
                        }
                    }
                    if (problem != "")
                    {
                        stuck[hwnd.ToInt64()] = name + ": wydrukowany, ale " + problem + " (kolejnych bonów z tego okna nie drukowano)";
                        break;
                    }
                }
            }
            if (!progress)
                break;
            // Mercalys potrafi otworzyć bon chwilę później: kolejne przejście bierze okna, które doszły w trakcie.
            WaitForStableWindows(title, 5000);
        }
        foreach (var reason in stuck.Values)
            failed.Append(reason).Append('\n');
        foreach (var hwnd in Win.List(title))
        {
            if (stuck.ContainsKey(hwnd.ToInt64()))
                continue;
            var name = Win.Title(hwnd);
            if (PdfHasDocument(name))
                failed.Append(name).Append(": nie wydrukowano (otwarty po zakończeniu drukowania)\n");
        }
        var text = "Wydrukowane bony: " + printed;
        if (forced.Length > 0)
            text += "\nAcrobat przestał odpowiadać i został zamknięty, sprawdź, czy bon wyszedł z drukarki:\n" + forced;
        if (failed.Length > 0)
            text += "\nNIE WYDRUKOWANE (PDF zostaje otwarty):\n" + failed;
        return text;
    }

    const string PdfHung = "Acrobat nie odpowiada";
    const int PdfHungMs = 90000;
    /// <summary>Tyle bez przerwy Acrobat ma odpowiadać po wydruku, zanim dostanie Ctrl+W.</summary>
    const int PdfCalmMs = 2000;
    /// <summary>Kiedy Acrobat przestał odpowiadać i na jak długo (do podsumowania makra).</summary>
    string PdfHangNote = "";

    /// <summary>
    /// Czeka, aż program PDF odpowiada bez przerwy przez calmMs; false, gdy w limicie (until) dalej nie odpowiada.
    /// Przy calmMs &gt; 0 czeka też na koniec postępu drukowania: to okienko pokazuje się chwilę po zamknięciu okna
    /// drukowania i makro brało je za nieznany komunikat, więc zostawiało resztę bonów (10023, 23.12.2026).
    /// Do przebiegu idzie początek i długość zawieszenia oraz okna Acrobata, bo przyczyny zawieszeń po wydruku nie znamy.
    /// </summary>
    bool PdfResponds(IntPtr hwnd, long until, int calmMs, string moment)
    {
        long calmSince = Tick, hungSince = 0;
        var dialogs = "ahk_class #32770 ahk_pid " + Win.Pid(hwnd);
        while (Win.Exists(hwnd))
        {
            if (Win.Responds(hwnd))
            {
                // Okienko dalej otwarte po limicie opisze samo zamykanie dokumentu.
                if (calmMs > 0 && Tick < until && Win.Find(dialogs) != IntPtr.Zero)
                    calmSince = Tick;
                if (hungSince != 0)
                {
                    UiTrace.Add("PDF: Acrobat znowu odpowiada po " + (Tick - hungSince) * Win.Slow / 1000 + " s");
                    hungSince = 0;
                    calmSince = Tick;
                }
                if (Tick - calmSince >= calmMs)
                    return true;
            }
            else
            {
                if (hungSince == 0)
                {
                    hungSince = Tick;
                    var windows = Win.List("ahk_pid " + Win.Pid(hwnd))
                        .Select(window => Win.ClassName(window) + " „" + Ahk.Left(Win.Title(window), 60) + "”" + (Win.Responds(window, 200) ? "" : " [nie odpowiada]"));
                    UiTrace.Add("PDF: Acrobat nie odpowiada " + moment + "; okna: " + string.Join(", ", windows)
                        + "; na wierzchu: " + Win.ProcessName(Win.Foreground()));
                }
                if (Tick >= until)
                {
                    PdfHangNote = "nie odpowiada " + moment + " od " + (Tick - hungSince) * Win.Slow / 1000 + " s";
                    return false;
                }
            }
            Pause(250);
        }
        return true;
    }

    /// <summary>
    /// Zamyka bieżący dokument (Ctrl+W) i czeka, aż okno zniknie albo pokaże inny dokument. Pytanie Acrobata o zapis zmian
    /// dostaje „Nie”, inne okno Acrobata zostaje i jego treść idzie do opisu. "" = zamknięty.
    /// </summary>
    string ClosePdfDocument(IntPtr hwnd, string name)
    {
        // Acrobat wysyłający wydruk potrafi nie odpowiadać dłużej niż 15 s: bon 7889 był wydrukowany, a PDF zostawał otwarty (15.12.2026).
        var readyUntil = Tick + PdfHungMs;
        var pid = Win.Pid(hwnd);
        var printingUntil = Tick + 60000;
        var closing = false; // czy Ctrl+W już poszło
        for (var attempt = 0; attempt < 3; attempt++)
        {
            // Zawieszony Acrobat nie wyjdzie na wierzch, a Ctrl+W trafiłby wtedy w okno pod spodem (Mercalys).
            // Okno drukowania znika, zanim Acrobat zacznie wysyłać wydruk, a Ctrl+W nie powinno trafić w ten moment.
            if (!PdfResponds(hwnd, readyUntil, closing ? 0 : PdfCalmMs, closing ? "po Ctrl+W" : "po wydruku, przed Ctrl+W"))
                return PdfHung;
            // Dokument zamknięty dopiero po zniknięciu okienka: drugie Ctrl+W zamknęłoby następny, niewydrukowany bon.
            if (!Win.Exists(hwnd) || (closing && Win.Title(hwnd) != name))
                return "";
            // Bez okna PDF na wierzchu Ctrl+W trafiłby w Mercalys (Internet Explorer zamyka wtedy swoje okno).
            if (!Win.Activate(hwnd, 2000))
            {
                Pause(500);
                // Znowu zajęty: to nie próba zamknięcia, czekamy do tego samego limitu.
                if (!Win.Responds(hwnd) && Tick < readyUntil)
                    attempt--;
                continue;
            }
            Typing.Send("^w");
            closing = true;
            UiTrace.Add("PDF: Ctrl+W");
            for (var i = 0; i < 40; i++)
            {
                Pause(100);
                if (!Win.Exists(hwnd))
                    return "";
                if (Win.Title(hwnd) != name)
                    return "";
                var dialog = pid != 0 ? Win.Find("ahk_class #32770 ahk_pid " + pid) : IntPtr.Zero;
                if (dialog != IntPtr.Zero)
                {
                    var text = Ahk.Collapse(Win.WindowText(dialog).Trim());
                    // SumatraPDF drukuje w tle i przy zamykaniu pyta, czy przerwać wydruk: Nie, chwila i zamykamy znowu.
                    if (Regex.IsMatch(text, "druk|print", RegexOptions.IgnoreCase) && Tick < printingUntil)
                    {
                        foreach (var label in new[] { "&Nie", "Nie", "&No", "No" })
                        {
                            if (Win.ClickButton(dialog, label))
                                break;
                        }
                        Win.WaitClose(dialog, 5000, Pause);
                        Pause(1000);
                        attempt--;
                        break;
                    }
                    if (!Regex.IsMatch(text, "zapis|save", RegexOptions.IgnoreCase))
                    {
                        // Postęp drukowania („Anuluj 2 z 3: 66%”, na początku bez tekstu) znika sam; zostaje tylko prawdziwy komunikat.
                        UiTrace.Add("PDF: czekam na okno „" + Ahk.Left(text, 60) + "”");
                        if (!Win.WaitClose(dialog, (int)Math.Max(0, printingUntil - Tick), Pause))
                            return "Program PDF pokazał okno: " + Ahk.Left(text, 200);
                        Pause(1000);
                        attempt--;
                        break;
                    }
                    var answered = false;
                    foreach (var label in new[] { "&Nie", "Nie", "&No", "No" })
                    {
                        if (Win.ClickButton(dialog, label))
                        {
                            answered = true;
                            break;
                        }
                    }
                    if (!answered)
                        return "Program PDF pyta o zapis zmian i nie udało się odpowiedzieć Nie";
                    Win.WaitClose(dialog, 5000, Pause);
                }
            }
        }
        return "dokument nie zamknął się po Ctrl+W";
    }

    /// <summary>
    /// Okno z dokumentem ma w tytule nazwę pliku przed „Adobe Acrobat…” / „SumatraPDF”; puste okno ma sam tytuł programu.
    /// </summary>
    static bool PdfHasDocument(string name) =>
        name.Trim() != "" && !Regex.IsMatch(name, @"^\s*(Adobe Acrobat|SumatraPDF\s*$)", RegexOptions.IgnoreCase);

    /// <summary>
    /// Czeka przed następną kopią, aż Acrobat skończy wysyłać poprzednią: przez PdfCalmMs bez przerwy odpowiada i nie ma
    /// żadnego swojego okienka (postęp drukowania pokazuje się dopiero chwilę po zamknięciu okna drukowania).
    /// </summary>
    string WaitPdfPrinted(IntPtr hwnd)
    {
        var dialogs = "ahk_class #32770 ahk_pid " + Win.Pid(hwnd);
        var until = Tick + PdfHungMs;
        var calmSince = Tick;
        while (Tick - calmSince < PdfCalmMs)
        {
            if (!Win.Exists(hwnd))
                return "okno PDF zamknęło się przed następną kopią";
            var dialog = Win.Find(dialogs);
            if (dialog != IntPtr.Zero || !Win.Responds(hwnd))
            {
                if (Tick >= until)
                    return dialog == IntPtr.Zero ? PdfHung : "okno „" + Win.Title(dialog) + "” programu PDF się nie zamknęło";
                calmSince = Tick;
            }
            Pause(200);
        }
        return "";
    }

    string PrintActivePdf(IntPtr hwnd)
    {
        // Acrobat otwierający kolejny bon potrafi chwilę nie odpowiadać; Ctrl+P poszedłby wtedy do okna pod spodem.
        var hungUntil = Tick + 15000;
        while (Win.Exists(hwnd) && !Win.Responds(hwnd) && Tick < hungUntil)
            Pause(500);
        if (Win.Exists(hwnd) && !Win.Responds(hwnd))
            return "Acrobat nie odpowiada";
        if (!Win.Activate(hwnd, 3000) && !Win.Exists(hwnd))
            return "nie da się przełączyć na okno PDF";
        var dialogs = "ahk_class #32770 ahk_pid " + Win.Pid(hwnd);
        Typing.Send("^p");
        var dialog = Win.Wait(dialogs, 15000, Pause);
        if (dialog == IntPtr.Zero)
            return "nie otworzyło się okno drukowania";
        Pause(700); // okno drukowania wczytuje drukarki, zanim przyjmie Enter
        // Okno drukowania czeka na Enter; takie, które znikło samo, było postępem poprzedniego wydruku.
        if (!Win.Exists(dialog))
            return "okno drukowania zniknęło przed zatwierdzeniem";
        UiTrace.Add("PDF: okno drukowania „" + Win.Title(dialog) + "”");
        Win.Activate(dialog, 1000);
        Typing.Send("{Enter}");
        if (!Win.WaitClose(dialog, 30000, Pause))
            return "okno drukowania się nie zamknęło";
        // Postęp drukowania to też okno Acrobata: zamknięcie dokumentu przed jego końcem przerwałoby wydruk.
        var deadline = Tick + 120000;
        while (Win.Find(dialogs) != IntPtr.Zero && Tick < deadline)
            Pause(300);
        return "";
    }

    /// <summary>
    /// FILEWAIT: czeka, aż w folderze albo w jego podfolderze (program sklepu przenosi wczytane pliki np. do BACKUP) pojawi
    /// się plik o nazwie pasującej do wyrażenia (bez wielkości liter). "" = jest.
    /// </summary>
    string FileWait(string folder, string pattern, int timeoutMs)
    {
        Regex expression;
        try
        {
            expression = new Regex(pattern, RegexOptions.IgnoreCase);
        }
        catch (ArgumentException e)
        {
            return "Błędne wyrażenie pliku: " + e.Message;
        }
        var deadline = Tick + timeoutMs;
        var lastError = "";
        while (true)
        {
            try
            {
                if (Directory.Exists(folder))
                {
                    lastError = "";
                    var folders = new List<string> { folder };
                    folders.AddRange(Directory.GetDirectories(folder));
                    foreach (var dir in folders)
                    {
                        foreach (var file in Directory.GetFiles(dir))
                        {
                            if (expression.IsMatch(Path.GetFileName(file)))
                                return "";
                        }
                    }
                }
                else
                    lastError = "Nie ma folderu " + folder + ".";
            }
            catch (Exception e) when (e is IOException || e is UnauthorizedAccessException)
            {
                lastError = "Folder " + folder + ": " + e.Message;
            }
            if (Tick >= deadline)
                return lastError != "" ? lastError : "W folderze " + folder + " nie pojawił się plik w ciągu " + Math.Round(timeoutMs * (double)Win.Slow / 1000.0) + " s.";
            Pause(1000);
        }
    }

    void WaitForStableWindows(string title, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        var last = "";
        var changedAt = Tick;
        var seenAny = false;
        while (true)
        {
            var signature = new StringBuilder();
            foreach (var hwnd in OpenWindows(title))
                signature.Append(hwnd.ToInt64()).Append(':').Append(Win.Title(hwnd)).Append('\n');
            var current = signature.ToString();
            if (current != last)
            {
                last = current;
                changedAt = Tick;
            }
            seenAny |= current != "";
            // Okna były i wszystkie zniknęły (ktoś zamknął PDF-y ręcznie): nie czekamy do końca limitu linii, bo makro
            // stało wtedy kilka minut, choć nie było już czego zamykać.
            if ((current != "" && Tick - changedAt >= 4000) || (current == "" && seenAny && Tick - changedAt >= 2000)
                || Tick >= deadline)
                break;
            Pause(200);
        }
    }

    // --- Excel: skoroszyt otwarty przez Mercalys zapisany pod podaną ścieżką ---

    [DllImport("oleacc.dll")]
    static extern int AccessibleObjectFromWindow(IntPtr hwnd, uint objectId, ref Guid iid, [MarshalAs(UnmanagedType.IDispatch)] out object window);

    static Guid IDispatch = new("00020400-0000-0000-C000-000000000046");

    /// <summary>Ostatni błąd odczytu skoroszytów: idzie do komunikatu, gdy makro nie znajdzie nowego skoroszytu.</summary>
    static string LastExcelError = "";
    const uint OBJID_NATIVEOM = 0xFFFFFFF0;

    static int ExcelFormat(string extension) => extension.ToLowerInvariant() switch
    {
        "xlsx" => 51,
        "xlsm" => 52,
        "xlsb" => 50,
        "xls" => 56,
        "csv" => 6,
        _ => 0
    };

    /// <summary>
    /// Otwarte skoroszyty wszystkich Exceli. Obiekt okna skoroszytu (klasa EXCEL7) przez OBJID_NATIVEOM: tak widać każdy
    /// uruchomiony Excel, a GetActiveObject zwraca tylko pierwszy (Mercalys może otworzyć raport we własnym Excelu).
    /// </summary>
    static List<Workbook> ExcelWorkbooks()
    {
        var books = new List<Workbook>();
        var apps = new HashSet<string>();
        foreach (var hwnd in Win.List("ahk_class XLMAIN"))
        {
            foreach (var control in Win.Children(hwnd))
            {
                try
                {
                    if (Win.ClassName(control) != "EXCEL7")
                        continue;
                    var iid = IDispatch;
                    var result = AccessibleObjectFromWindow(control, OBJID_NATIVEOM, ref iid, out var window);
                    if (result != 0 || window == null)
                    {
                        LastExcelError = "okno skoroszytu nie oddało obiektu Excela (0x" + result.ToString("X8") + ")";
                        continue;
                    }
                    var app = Com.Get(window, "Application")!;
                    var appKey = Com.Str(app, "Hwnd");
                    if (apps.Add(appKey))
                    {
                        var workbooks = Com.Get(app, "Workbooks");
                        var count = Convert.ToInt32(Com.Get(workbooks, "Count"));
                        for (var i = 1; i <= count; i++)
                        {
                            var book = Com.Index(workbooks, i)!;
                            books.Add(new Workbook(appKey + ":" + Com.Str(book, "FullName"), book, app));
                        }
                    }
                    break;
                }
                catch (Exception error)
                {
                    LastExcelError = (error.InnerException ?? error).GetType().Name + ": " + (error.InnerException ?? error).Message;
                }
            }
        }
        return books;
    }

    static HashSet<string> ExcelSnapshot()
    {
        var seen = new HashSet<string>();
        foreach (var item in ExcelWorkbooks())
            seen.Add(item.Key);
        return seen;
    }

    static bool ExcelReady(Workbook item)
    {
        try { return Com.Truthy(item.App, "Ready"); }
        catch { return false; }
    }

    /// <summary>Folder zapisu raportu: brakujący zakładamy razem z folderami nad nim. Zwraca "" albo opis problemu.</summary>
    static string EnsureFolder(string dir)
    {
        if (dir == "")
            return "Ścieżka zapisu nie ma folderu. Podaj pełną ścieżkę pliku, np. N:\\Raporty\\sprzedaz.xlsx.";
        if (Directory.Exists(dir))
            return "";
        var drive = Path.GetPathRoot(dir) ?? "";
        if (drive != "" && !Directory.Exists(drive))
            return "Nie ma dysku \"" + drive.TrimEnd('\\') + "\" albo nie ma do niego dostępu, więc nie da się założyć folderu \"" + dir + "\".";
        // Ten sam folder może w tej chwili zakładać inne stanowisko: liczy się to, że po próbie folder jest
        try
        {
            Directory.CreateDirectory(dir);
        }
        catch (Exception error)
        {
            if (Directory.Exists(dir))
                return "";
            return "Nie udało się założyć folderu \"" + dir + "\": " + error.Message;
        }
        return Directory.Exists(dir) ? "" : "Nie udało się założyć folderu \"" + dir + "\" (brak uprawnień?).";
    }

    static string Extension(string path) => Path.GetExtension(path).TrimStart('.');

    static string Folder(string path) => Path.GetDirectoryName(path) ?? "";

    /// <summary>
    /// Wzór nagłówka raportu: pasujący skoroszyt jest brany od razu, inny nowy dopiero po minucie bez pasującego, z dopiskiem
    /// w podsumowaniu.
    /// </summary>
    string ExcelSave(string path, int timeoutMs, HashSet<string> seen, string pattern)
    {
        var format = ExcelFormat(Extension(path));
        if (format == 0)
            return "Nieznany format pliku \"" + path + "\". Użyj końcówki .xlsx, .xlsm, .xlsb, .xls albo .csv.";
        var problem = EnsureFolder(Folder(path));
        if (problem != "")
            return problem;
        var deadline = Tick + timeoutMs;
        var unknown = new Dictionary<string, long>(); // nowy skoroszyt bez pasującego nagłówka -> od kiedy jest otwarty
        while (true)
        {
            foreach (var item in ExcelWorkbooks())
            {
                if (seen.Contains(item.Key))
                    continue;
                if (!ExcelReady(item))
                    continue;
                if (pattern == "" || WorkbookMatches(item, pattern))
                    return ExcelSaveWorkbook(item, path, format, seen);
                if (!unknown.ContainsKey(item.Key))
                    unknown[item.Key] = Tick;
                else if (Tick - unknown[item.Key] >= 60000)
                {
                    ExcelSaveNote = "Nie rozpoznano raportu w skoroszycie " + Com.Str(item.Book, "Name") + ", zapisany mimo to.\n";
                    return ExcelSaveWorkbook(item, path, format, seen);
                }
            }
            if (Tick >= deadline)
                return "Excel nie otworzył nowego skoroszytu w ciągu " + Math.Round(timeoutMs * (double)Win.Slow / 1000.0) + " s."
                    + (LastExcelError != "" ? "\nOstatni błąd odczytu Excela: " + LastExcelError : "");
            Pause(500);
        }
    }

    /// <summary>Zapis skoroszytu przydzielonego części (PlayLanes): format z końcówki i folder jak w ExcelSave.</summary>
    string ExcelSaveTo(Workbook item, string path, HashSet<string> seen)
    {
        var format = ExcelFormat(Extension(path));
        if (format == 0)
            return "Nieznany format pliku \"" + path + "\". Użyj końcówki .xlsx, .xlsm, .xlsb, .xls albo .csv.";
        var problem = EnsureFolder(Folder(path));
        if (problem != "")
            return problem;
        return ExcelSaveWorkbook(item, path, format, seen);
    }

    static bool WorkbookMatches(Workbook item, string pattern)
    {
        var text = WorkbookHeader(item);
        if (text == "")
            return false;
        try { return Ahk.Match(text, "is)" + pattern); }
        catch { return false; }
    }

    /// <summary>Tekst pierwszych 15 wierszy i 30 kolumn pierwszego arkusza: bez polskich znaków i z pojedynczymi spacjami.</summary>
    static string WorkbookHeader(Workbook item)
    {
        var text = new StringBuilder();
        try
        {
            var sheet = Com.Index(Com.Get(item.Book, "Worksheets"), 1);
            var values = Com.Get(Com.Get(sheet, "Range", "A1:AD15"), "Value") as object[,];
            if (values != null)
            {
                for (var row = values.GetLowerBound(0); row <= values.GetUpperBound(0); row++)
                {
                    for (var column = values.GetLowerBound(1); column <= values.GetUpperBound(1); column++)
                    {
                        var value = Com.Text(values[row, column]);
                        if (value != "")
                            text.Append(' ').Append(value);
                    }
                }
            }
        }
        catch { }
        var result = text.ToString();
        foreach (var pair in new[] { ("ą", "a"), ("ć", "c"), ("ę", "e"), ("ł", "l"), ("ń", "n"), ("ó", "o"), ("ś", "s"), ("ź", "z"), ("ż", "z") })
            result = result.Replace(pair.Item1, pair.Item2).Replace(pair.Item1.ToUpperInvariant(), pair.Item2.ToUpperInvariant());
        return Ahk.Collapse(result).Trim();
    }

    /// <summary>
    /// Linie części od EXCELSAVE, gdy w Excelu jest już nowy skoroszyt z nagłówkiem tego raportu (spóźniony raport
    /// poprzedniej próby). Bez wzoru nagłówka nic: nie da się poznać, że to ten raport. "" = trzeba drukować od nowa.
    /// </summary>
    string LateWorkbookTail(string body)
    {
        if (PartExcelSeen == null)
            return "";
        var found = Regex.Match(body, @"^[ \t]*EXCELSAVE\|[^\r\n]*", RegexOptions.Multiline | RegexOptions.IgnoreCase);
        if (!found.Success)
            return "";
        var fields = found.Value.Trim().Split('|');
        var pattern = fields.Length >= 4 ? fields[3].Trim() : "";
        if (pattern == "")
            return "";
        foreach (var item in ExcelWorkbooks())
        {
            if (PartExcelSeen.Contains(item.Key))
                continue;
            if (ExcelReady(item) && WorkbookMatches(item, pattern))
                return body.Substring(found.Index);
        }
        return "";
    }

    string ExcelSaveWorkbook(Workbook item, string path, int format, HashSet<string> seen)
    {
        seen.Add(item.Key); // nawet po błędzie kolejny EXCELSAVE nie bierze tego samego skoroszytu
        var app = item.App;
        var book = item.Book;
        Pause(1000); // skoroszyt dopiero się wczytał
        object? alerts = true;
        try { alerts = Com.Get(app, "DisplayAlerts"); } catch { }
        var message = "";
        for (var i = 0; i < 5; i++) // zajęty Excel odrzuca wywołanie, więc kilka prób
        {
            try
            {
                Com.Set(app, "DisplayAlerts", false); // bez pytania o nadpisanie i format
                Com.Call(book, "SaveAs", path, format);
                message = "";
                break;
            }
            catch (Exception error)
            {
                message = (error.InnerException ?? error).Message;
                Pause(1000);
            }
        }
        if (message != "")
        {
            try { Com.Set(app, "DisplayAlerts", alerts); } catch { }
            if (PartMode)
                FailedBooks.Add(item);
            return "Excel nie zapisał pliku \"" + path + "\":\n" + message;
        }
        try { seen.Add(Com.Str(app, "Hwnd") + ":" + Com.Str(book, "FullName")); } catch { }
        try { Com.Call(book, "Close", false); } catch { }
        try { Com.Set(app, "DisplayAlerts", alerts); } catch { }
        // Excel otwarty dla raportu zostaje pusty: bez innych skoroszytów zamykamy go, a cudzych plików nie ruszamy
        var count = -1;
        try { count = Convert.ToInt32(Com.Get(Com.Get(app, "Workbooks"), "Count")); } catch { }
        if (count == 0)
        {
            try { Com.Call(app, "Quit"); } catch { }
        }
        return "";
    }

    // --- PDF: raport z Mercalys otwarty w Acrobacie zapisany pod podaną ścieżką ---

    static List<IntPtr> PdfWindows() => Win.List("ahk_class AcrobatSDIWindow");

    static HashSet<string> PdfSnapshot()
    {
        var seen = new HashSet<string>();
        foreach (var hwnd in PdfWindows())
            seen.Add(hwnd.ToInt64() + ":" + Win.Title(hwnd));
        return seen;
    }

    /// <summary>Czy jest już otwarty nowy PDF (spoza seen).</summary>
    static bool PdfNewOpen(HashSet<string> seen) =>
        PdfWindows().Any(hwnd => PdfHasDocument(Win.Title(hwnd)) && !seen.Contains(hwnd.ToInt64() + ":" + Win.Title(hwnd)));

    /// <summary>Nowe okno PDF (spoza seen) zamknięte, gdy się wczyta. Zwraca "" albo opis problemu.</summary>
    string PdfCloseNew(int timeoutMs, HashSet<string> seen)
    {
        var deadline = Tick + timeoutMs;
        while (true)
        {
            foreach (var hwnd in PdfWindows())
            {
                var title = Win.Title(hwnd);
                if (!PdfHasDocument(title) || seen.Contains(hwnd.ToInt64() + ":" + title))
                    continue;
                seen.Add(hwnd.ToInt64() + ":" + title);
                // Acrobat jeszcze wczytuje dokument, a zamknięcie w trakcie potrafi zostawić puste okno; Sumatra wczytuje od razu
                Pause(Win.IsSumatra(hwnd) ? 300 : 1500);
                Win.Close(hwnd);
                return Win.WaitClose(hwnd, 10000, Pause) ? "" : "PDF \"" + title + "\" się nie zamknął, zamknij go ręcznie.";
            }
            if (Tick >= deadline)
                return "Nie otworzył się nowy PDF w ciągu " + Math.Round(timeoutMs * (double)Win.Slow / 1000.0) + " s.";
            Pause(300);
        }
    }

    /// <summary>
    /// Okno wyboru pliku Windows (#32770 z polem nazwy) programu Mercalys albo Internet Explorera: pełna ścieżka prawdziwymi
    /// klawiszami (tekst ustawiony z boku okno pokazuje, ale go nie bierze) i Enter. Zwraca "" albo opis problemu.
    /// </summary>
    string FileOpenDialog(string path, int timeoutMs)
    {
        if (!File.Exists(path))
            return "Nie ma pliku \"" + path + "\". Zapisz go najpierw w folderze (albo popraw ścieżkę folderu w aplikacji).";
        var deadline = Tick + timeoutMs;
        var dialog = IntPtr.Zero;
        while (true)
        {
            foreach (var hwnd in Win.List("ahk_class #32770"))
            {
                var exe = Win.ProcessName(hwnd).ToLowerInvariant();
                if (exe != "mercalys.exe" && exe != "iexplore.exe")
                    continue;
                if (Win.Control(hwnd, "Edit1") != IntPtr.Zero)
                {
                    dialog = hwnd;
                    break;
                }
            }
            if (dialog != IntPtr.Zero)
                break;
            if (Tick >= deadline)
                return "Nie otworzyło się okno wyboru pliku w ciągu " + Math.Round(timeoutMs * (double)Win.Slow / 1000.0) + " s.";
            Pause(200);
        }
        var problem = TypePath(dialog, path, "okno wyboru pliku");
        if (problem != "")
            return problem;
        return Win.WaitClose(dialog, 15000, Pause) ? "" : "Okno wyboru pliku się nie zamknęło (plik nie został przyjęty?).";
    }

    /// <summary>Ścieżka w polu nazwy pliku okna Windows: fokus w Edit1, Ctrl+A, tekst, sprawdzenie i Enter.</summary>
    string TypePath(IntPtr dialog, string path, string what)
    {
        try
        {
            Win.Activate(dialog, 5000);
            Pause(300); // okno wczytuje folder, zanim przyjmie tekst
            var edit = Win.Control(dialog, "Edit1");
            if (edit == IntPtr.Zero)
                return "Nie udało się wpisać ścieżki w " + what + ": brak pola nazwy pliku.";
            Win.FocusControl(edit);
            Pause(200);
            Typing.Send("^a");
            Typing.SendText(path);
            Pause(300);
            // Wielkość liter w ścieżce Windows nie ma znaczenia (gdyby Caps Lock jednak ją odwrócił, plik i tak się otworzy).
            if (!string.Equals(Win.ControlText(edit), path, StringComparison.OrdinalIgnoreCase))
                return "Nie udało się wpisać ścieżki w " + what + ".";
            Typing.Send("{Enter}");
            return "";
        }
        catch (MacroStopped)
        {
            throw;
        }
        catch (Exception error)
        {
            return "Nie udało się wpisać ścieżki w " + what + ": " + error.Message;
        }
    }

    /// <summary>Zwraca "", gdy zapisano, a inaczej opis problemu.</summary>
    string PdfSave(string path, int timeoutMs, HashSet<string> seen)
    {
        if (!Ahk.Eq(Extension(path), "pdf"))
            return "Plik \"" + path + "\" musi kończyć się na .pdf.";
        var problem = EnsureFolder(Folder(path));
        if (problem != "")
            return problem;
        var since = DateTime.Now.AddSeconds(-60); // plik PDF powstaje dopiero po kliknięciu w Mercalys
        var deadline = Tick + timeoutMs;
        var hwnd = IntPtr.Zero;
        var title = "";
        while (true)
        {
            foreach (var candidate in PdfWindows())
            {
                var text = Win.Title(candidate);
                if (text != "" && !seen.Contains(candidate.ToInt64() + ":" + text))
                {
                    hwnd = candidate;
                    title = text;
                    break;
                }
            }
            if (hwnd != IntPtr.Zero)
                break;
            if (Tick >= deadline)
                return "Nie otworzył się nowy PDF w ciągu " + Math.Round(timeoutMs * (double)Win.Slow / 1000.0) + " s.";
            Pause(500);
        }
        seen.Add(hwnd.ToInt64() + ":" + title);
        if (PartMode) // zdejmie je dopiero udany zapis
            FailedPdfs.Add(hwnd);
        Pause(Win.IsSumatra(hwnd) ? 300 : 2000); // Acrobat jeszcze wczytuje dokument, Sumatra od razu

        // Najpierw kopia pliku, który otworzył Acrobat (bez okien), a bez niego „Zapisz jako”.
        var source = PdfSourceFile(title, since);
        var copied = false;
        if (source != "")
        {
            try
            {
                File.Copy(source, path, true);
                File.SetLastWriteTime(path, DateTime.Now);
                copied = true;
            }
            catch { }
        }
        if (!copied)
        {
            problem = PdfSaveAs(hwnd, path);
            if (problem != "")
                return problem + "\nOkno PDF: " + title;
        }
        if (!File.Exists(path) || File.GetLastWriteTime(path) < since)
            return "Nie powstał plik \"" + path + "\".\nOkno PDF: " + title;
        Win.Close(hwnd);
        Win.WaitClose(hwnd, 5000, Pause);
        if (PartMode && FailedPdfs.Count > 0)
            FailedPdfs.RemoveAt(FailedPdfs.Count - 1);
        return "";
    }

    /// <summary>
    /// Plik PDF o nazwie z tytułu okna (np. „ar-e079[1].pdf - Adobe Acrobat Reader”), zapisany po since w folderach
    /// tymczasowych Mercalys, Windows i Internet Explorera; "" = nie znaleziono.
    /// </summary>
    static string PdfSourceFile(string title, DateTime since)
    {
        var match = Regex.Match(title, @"^(.+?\.pdf)\b", RegexOptions.IgnoreCase);
        if (!match.Success)
            return "";
        var name = match.Groups[1].Value;
        var newest = "";
        var newestTime = DateTime.MinValue;
        var appData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        // Mercalys zapisuje wydruki w N:\AVISOCONFIG\TEMP (tam bez podfolderów, bo plików jest tam bardzo dużo)
        var folders = new (string Dir, bool Deep)[]
        {
            (PdfMercalysTemp, false), (Path.GetTempPath(), true), (Path.Combine(appData, @"Microsoft\Windows\INetCache"), true),
            (Path.Combine(appData, @"Microsoft\Windows\Temporary Internet Files"), true)
        };
        foreach (var (dir, deep) in folders)
        {
            if (!Directory.Exists(dir))
                continue;
            foreach (var file in FindFiles(dir, name, deep))
            {
                var time = File.GetLastWriteTime(file);
                if (time >= since && time > newestTime)
                {
                    newest = file;
                    newestTime = time;
                }
            }
        }
        return newest;
    }

    /// <summary>Pliki o tej nazwie w folderze (i podfolderach); folder bez dostępu jest pomijany, a nie kończy szukania.</summary>
    static IEnumerable<string> FindFiles(string dir, string name, bool deep)
    {
        var found = new List<string>();
        try
        {
            var candidate = Path.Combine(dir, name);
            if (File.Exists(candidate))
                found.Add(candidate);
        }
        catch { }
        if (deep)
        {
            string[] children;
            try { children = Directory.GetDirectories(dir); }
            catch { children = Array.Empty<string>(); }
            foreach (var child in children)
                found.AddRange(FindFiles(child, name, true));
        }
        return found;
    }

    /// <summary>Ctrl+Shift+S w oknie PDF i ścieżka w polu nazwy pliku. Stary plik usuwamy wcześniej, żeby nie było pytania o zamianę.</summary>
    string PdfSaveAs(IntPtr hwnd, string path)
    {
        if (!Win.Activate(hwnd, 5000))
            return "Okno PDF nie stało się aktywne.";
        var exe = Win.ProcessName(hwnd);
        if (File.Exists(path))
        {
            try { File.Delete(path); }
            catch { return "Nie da się zastąpić pliku \"" + path + "\" (otwarty w innym programie?)."; }
        }
        Typing.Send(Win.IsSumatra(hwnd) ? "^s" : "^+s"); // w SumatraPDF „Zapisz jako” to Ctrl+S
        var dialog = Win.Wait("ahk_class #32770 ahk_exe " + exe, 20000, Pause);
        if (dialog == IntPtr.Zero)
            return "Nie otworzyło się okno „Zapisz jako” (Ctrl+Shift+S). W Acrobacie: Edycja → Preferencje → Ogólne, wyłącz „Pokaż magazyn online przy zapisywaniu plików”.";
        // Prawdziwe klawisze: tekst ustawiony z boku okno pokazuje, ale zapisuje pod starą nazwą
        var problem = TypePath(dialog, path, "okno „Zapisz jako”");
        if (problem != "")
            return problem;
        var deadline = Tick + 60000;
        while (Tick < deadline)
        {
            if (File.Exists(path) && !Win.Exists(dialog))
                return "";
            // Pytanie o zamianę pliku tu nie powinno paść (stary plik usunięty): odpowiadamy Nie i przerywamy zapis
            foreach (var other in Win.List("ahk_class #32770 ahk_exe " + exe))
            {
                if (other != dialog && Win.Exists(dialog))
                {
                    Win.Activate(other, 1000);
                    Typing.Send("{Esc}");
                    Pause(300);
                    Win.Close(dialog);
                    return "Okno „Zapisz jako” zapytało o zamianę innego pliku, zapis przerwany.";
                }
            }
            Pause(300);
        }
        return "Program PDF nie zapisał pliku w ciągu 60 s.";
    }
}
