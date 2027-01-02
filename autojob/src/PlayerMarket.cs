using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;
using System.Windows.Automation;

namespace Intermanage.AutoJob;

/// <summary>
/// Polecenia MARKET… (od 1.47): program kasowy Market 3.0 (Forcom.Market.exe, zwykłe okna WinForms, nie strony jak Mercalys).
/// Okna i kontrolki poznajemy po stałych identyfikatorach z dostępności Windows (skan Alt+R), bo okno wydruku nie ma tytułu.
/// Przyciski i pola dostają komunikaty wprost do kontrolki; prawdziwej myszy wymaga tylko menu, a klawiszy data.
/// </summary>
sealed partial class Player
{
    const string MarketExe = "ahk_exe Forcom.Market.exe";
    const string MarketMain = "Market 3.0 " + MarketExe;
    const string MarketDefaultPath = @"C:\Market3\Forcom.Market.exe";
    const string MarketLoginForm = "UserLoginView";
    const string MarketMessageForm = "MessageBoxView";
    const string MarketReadyMenu = "Raporty (500)";
    /// <summary>Market wylogowuje się sam po dłuższej przerwie i pokazuje okno logowania, także w środku pracy.</summary>
    const string MarketSignedOut = "Market poprosił o ponowne zalogowanie.";
    /// <summary>Komunikat „nie ma danych za ten dzień” (sklep zamknięty); „Brak połączenia” to dalej błąd.</summary>
    static readonly Regex MarketNoData = new Regex("brak (danych|wierszy|pozycji|elementów|sprzedaży)|nie ma danych|nie znaleziono", RegexOptions.IgnoreCase);

    /// <summary>Market wystartował przed swoją bazą danych (usługa Oracle).</summary>
    static readonly Regex MarketDatabaseDown = new Regex("OracleService|usługi bazy danych", RegexOptions.IgnoreCase);
    const int MarketDatabaseRetries = 5;

    /// <summary>Okna otwierane przez raporty, od wierzchniego.</summary>
    static readonly string[] MarketReportForms = { "PdfDocumentView", "HourlySalesBrowserView", "DeliveryOfGoodsOrderReportView", "HourlySaleFilterView", "DatePeriodFilterView" };

    // Dane z MARKETOPEN, tylko w pamięci i na czas makra: do ponownego logowania.
    string marketLogin = "";
    string marketPassword = "";
    readonly List<string> marketFailures = new List<string>();

    /// <summary>Jedno polecenie MARKET…; "" = zrobione, a inaczej opis problemu.</summary>
    string MarketCommand(string cmd, Fields parts, out string note)
    {
        note = "";
        switch (cmd)
        {
            case "MARKETOPEN":
                // MARKETOPEN|login|hasło: uruchamia Market albo wyciąga go na wierzch i loguje, gdy stoi na logowaniu
                return parts.Count < 3 ? "Linia MARKETOPEN wymaga loginu i hasła." : MarketOpen(parts.P(2), string.Join("|", parts.From(3)));
            case "MARKETMENU":
                // MARKETMENU|menu|pozycja|okno, które ma się otworzyć
                return parts.Count < 4 ? "Linia MARKETMENU wymaga menu, pozycji i okna." : MarketMenu(parts.P(2), parts.P(3), parts.P(4));
            case "MARKETDATE":
                // MARKETDATE|okno|pola dat po przecinku|DD.MM.RRRR: ta sama data we wszystkich polach, z odczytem
                return parts.Count < 4 ? "Linia MARKETDATE wymaga okna, pól i daty." : MarketDate(parts.P(2), parts.P(3).Split(','), parts.P(4));
            case "MARKETCLICK":
                // MARKETCLICK|okno|przycisk|na co czekać|limit w ms; czekanie: okno, DIALOG (okno zapisu) albo CLOSED (to okno znika)
                return parts.Count < 4 ? "Linia MARKETCLICK wymaga okna, przycisku i tego, na co czekać."
                    : MarketClick(parts.P(2), parts.P(3), parts.P(4), parts.I(5, 30000));
            case "MARKETTEXT":
                // MARKETTEXT|okno|kontrolka|tekst|limit w ms: czeka, aż kontrolka zawiera tekst
                return parts.Count < 4 ? "Linia MARKETTEXT wymaga okna, kontrolki i tekstu."
                    : MarketText(parts.P(2), parts.P(3), parts.P(4), parts.I(5, 30000));
            case "MARKETSAVE":
                // MARKETSAVE|ścieżka .pdf|limit w ms: wypełnia otwarte okno „Zapisywanie jako”
                return parts.Count < 2 ? "Linia MARKETSAVE wymaga ścieżki pliku." : MarketSave(parts.P(2), parts.I(3, 60000));
            case "MARKETCSV":
                // MARKETCSV|okno raportu|przycisk zapisu|ścieżka .csv|limit w ms (od 1.48): zapis do CSV przez okno wyboru folderu
                return parts.Count < 4 ? "Linia MARKETCSV wymaga okna, przycisku i ścieżki pliku."
                    : MarketCsv(parts.P(2), parts.P(3), parts.P(4), parts.I(5, 300000), out note);
            case "MARKETREPORT":
                // MARKETREPORT|521 albo 517|DD.MM.RRRR|ścieżka (od 1.49): cały raport za jeden dzień, po MARKETOPEN; błąd jednego
                // dnia nie zatrzymuje następnych, zgłasza go MARKETEND
                return parts.Count < 4 ? "Linia MARKETREPORT wymaga numeru raportu, daty i ścieżki pliku."
                    : MarketReport(parts.P(2), parts.P(3), parts.P(4), out note);
            case "MARKETEND":
                // MARKETEND: koniec listy raportów; makro kończy się błędem, gdy któregoś dnia nie dało się pobrać
                return marketFailures.Count == 0 ? "" : "Nie udało się pobrać: " + marketFailures.Count + ".\n" + string.Join("\n", marketFailures);
            default:
                return "Nieznane polecenie: " + cmd + ". Być może ten odtwarzacz jest za stary.";
        }
    }

    // --- Okna i kontrolki ---

    /// <summary>Identyfikator okna formularza (np. HourlySaleFilterView); "" dla cienia, menu i okna, które nie odpowiada.</summary>
    static string MarketFormId(IntPtr hwnd)
    {
        if (!Ahk.StartsWith(Win.ClassName(hwnd), "WindowsForms10.Window.8.") || !Win.Responds(hwnd))
            return "";
        try { return AutomationElement.FromHandle(hwnd).Current.AutomationId ?? ""; }
        catch { return ""; }
    }

    static IntPtr MarketForm(string id) => Win.List(MarketExe).FirstOrDefault(hwnd => MarketFormId(hwnd) == id);

    static AutomationElement? MarketFind(IntPtr window, Condition condition)
    {
        if (window == IntPtr.Zero || !Win.Responds(window))
            return null;
        try { return AutomationElement.FromHandle(window).FindFirst(TreeScope.Descendants, condition); }
        catch (ElementNotAvailableException) { return null; }
        catch (System.Runtime.InteropServices.COMException) { return null; }
    }

    /// <summary>Uchwyt włączonej kontrolki okna; zero, gdy okna albo kontrolki nie ma lub jest wyłączona.</summary>
    static IntPtr MarketControl(string form, string id)
    {
        try
        {
            var element = MarketFind(MarketForm(form), new PropertyCondition(AutomationElement.AutomationIdProperty, id));
            return element == null || !element.Current.IsEnabled ? IntPtr.Zero : new IntPtr(element.Current.NativeWindowHandle);
        }
        catch (ElementNotAvailableException)
        {
            return IntPtr.Zero;
        }
    }

    static AutomationElement? MarketMenuItem(IntPtr window, string name) => MarketFind(window, new AndCondition(
        new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.MenuItem),
        new PropertyCondition(AutomationElement.NameProperty, name)));

    /// <summary>Komunikat w Markecie (jego własne okienko albo okienko Windows), ale nie okno zapisu; "" = nie ma.</summary>
    static string MarketMessage()
    {
        var own = MarketForm(MarketMessageForm);
        if (own != IntPtr.Zero)
            return "Market pokazał komunikat: " + MarketMessageText(own);
        foreach (var hwnd in Win.List("ahk_class #32770 " + MarketExe))
        {
            if (Win.Control(hwnd, "Edit1") == IntPtr.Zero)
                return "Market pokazał komunikat: " + MarketMessageText(hwnd);
        }
        return "";
    }

    static string MarketMessageText(IntPtr hwnd) => Ahk.Left(Ahk.Collapse(Win.Title(hwnd) + ": " + Win.WindowText(hwnd)).Trim(), 400);

    /// <summary>Program, który stoi na wierzchu zamiast Marketu, do opisu błędu.</summary>
    static string MarketFront()
    {
        var front = Win.Foreground();
        return front == IntPtr.Zero ? " Żadne okno nie było na wierzchu (ekran zablokowany albo rozłączony pulpit?)."
            : " Na wierzchu było okno programu " + Win.ProcessName(front) + ".";
    }

    /// <summary>Otwarte okna Marketu do opisu błędu, bez ich treści (mogą w niej być dane klientów).</summary>
    static string MarketWindows()
    {
        var names = new List<string>();
        foreach (var hwnd in Win.List(MarketExe))
        {
            if (Ahk.Eq(Win.ClassName(hwnd), "SysShadow"))
                continue;
            names.Add("- " + (Win.Title(hwnd) == "" ? "(bez tytułu)" : Win.Title(hwnd)) + " [" + MarketFormId(hwnd) + "]"
                + (Win.IsMinimized(hwnd) ? " (zminimalizowane)" : ""));
        }
        return names.Count == 0 ? "\nMarket nie ma otwartych okien." : "\nOtwarte okna Marketu:\n" + string.Join("\n", names);
    }

    /// <summary>Czeka na warunek; komunikat Marketu przerywa czekanie od razu. "" = warunek spełniony.</summary>
    string MarketWait(Func<bool> done, int timeoutMs, string failure, bool signingIn = false)
    {
        var deadline = Tick + timeoutMs;
        while (true)
        {
            if (done())
                return "";
            var message = MarketMessage();
            if (message != "")
                return message;
            if (!signingIn && MarketForm(MarketLoginForm) != IntPtr.Zero)
                return MarketSignedOut;
            if (Tick >= deadline)
                return failure + MarketWindows();
            Pause(200);
        }
    }

    // --- Uruchomienie i logowanie ---

    string MarketOpen(string login, string password)
    {
        marketLogin = login;
        marketPassword = password;
        marketFailures.Clear();
        return MarketReopen();
    }

    /// <summary>Market na wierzchu, zalogowany i bez otwartych okien.</summary>
    string MarketReopen()
    {
        var problem = MarketSignIn();
        if (problem != "")
            return problem;
        var main = Win.Find(MarketMain);
        // Otwarte okno to czyjaś praca: makro niczego w nim nie rusza.
        var busy = Win.List(MarketExe).Where(hwnd => hwnd != main && MarketFormId(hwnd) != "").ToList();
        if (busy.Count > 0)
            return "W Markecie jest otwarte inne okno, więc makro go nie rusza. Zamknij je i spróbuj ponownie." + MarketWindows();
        return ActivateWindow(MarketMain, ref main, 15000) ? "" : "Okno Marketu nie stało się aktywne." + MarketFront() + MarketWindows();
    }

    /// <summary>Uruchamia albo przywraca Market i loguje się, gdy stoi na logowaniu (po starcie albo po wylogowaniu przez przerwę).</summary>
    string MarketSignIn()
    {
        var started = false;
        if (Win.Find(MarketExe) == IntPtr.Zero)
        {
            var problem = MarketLaunch();
            if (problem != "")
                return problem;
            started = true;
        }

        var submitted = 0L; // hasło idzie tylko raz: kolejne złe próby mogłyby zablokować konto
        var readySince = 0L;
        var restores = 0;
        var restarts = 0;
        var deadline = Tick + (started ? 900000 : 60000); // po starcie Market może najpierw pobierać aktualizację
        while (true)
        {
            var database = MarketDatabaseError();
            if (database != IntPtr.Zero)
            {
                if (restarts >= MarketDatabaseRetries)
                    return "Baza danych Marketu nie działa, mimo " + restarts + " ponownych uruchomień Marketu. Uruchom ponownie komputer, "
                        + "a jeśli to nie pomoże, zgłoś serwisowi, że usługa OracleServiceXE jest wyłączona.";
                restarts++;
                var problem = MarketRestart(database, restarts);
                if (problem != "")
                    return problem;
                // Market startuje od nowa: znowu może pobierać aktualizację i zapyta o hasło, którego jeszcze nie odrzucił.
                started = true;
                submitted = 0;
                readySince = 0;
                deadline = Tick + 900000;
                continue;
            }
            var message = MarketMessage();
            if (message != "")
                return message;
            // Najpierw okno z paska zadań, dopiero potem hasło: panel logowania bywa schowany razem ze zminimalizowanym
            // Marketem i wraca pusty po przywróceniu, a hasło wpisujemy tylko raz.
            var shell = Win.Find(MarketMain);
            if (Win.IsMinimized(shell) && restores < 5)
            {
                restores++;
                readySince = 0;
                Win.Restore(shell);
                Pause(1500);
                continue;
            }
            if (MarketForm(MarketLoginForm) != IntPtr.Zero)
            {
                readySince = 0;
                if (submitted == 0)
                {
                    var problem = MarketLogin(marketLogin, marketPassword);
                    if (problem != "" && MarketDatabaseError() != IntPtr.Zero)
                        continue;
                    if (problem != "")
                        return problem;
                    submitted = Tick;
                    deadline = Tick + 120000;
                }
                else if (Tick - submitted > 30000)
                    return "Market nie przyjął loginu albo hasła. Makro nie próbuje drugi raz." + MarketWindows();
            }
            else if (Win.IsMinimized(shell))
            {
                // Zminimalizowane okno nie pokazuje menu w dostępności Windows.
                readySince = 0;
                Win.Activate(shell, 5000);
            }
            else if (MarketReady() || submitted != 0 && MarketReportForms.Any(form => MarketForm(form) != IntPtr.Zero))
            {
                // Tuż po starcie główne okno bywa widoczne, zanim pokaże się logowanie.
                if (readySince == 0)
                    readySince = Tick;
                else if (Tick - readySince >= (started && submitted == 0 ? 8000 : 1500))
                    break;
            }
            else
                readySince = 0;
            if (Tick >= deadline)
                return "Market nie pokazał menu „" + MarketReadyMenu + "”."
                    + (started ? " Sprawdź na komputerze, czy nie czeka okno aktualizacji." : "") + MarketWindows();
            Pause(300);
        }

        var main = Win.Find(MarketMain);
        var running = Win.ProcessPath(main);
        if (running != "" && running != App.Setting("MarketPath"))
            App.SaveSetting("MarketPath", running);
        return "";
    }

    string MarketLaunch()
    {
        // Aktualizację Marketu uruchamia tylko skrót z pulpitu; sam program z folderu startuje w starej wersji.
        var path = MarketShortcut();
        if (path != "")
            Notify("Uruchamiam Market skrótem z pulpitu…");
        else
        {
            path = App.Setting("MarketPath");
            if (path == "" || !File.Exists(path))
                path = MarketDefaultPath;
            if (!File.Exists(path))
                return "Market jest wyłączony, a na pulpicie nie ma jego skrótu ani na dysku pliku " + path + ". Uruchom Market ręcznie.";
            Notify("Uruchamiam Market bez aktualizacji, bo na pulpicie nie ma jego skrótu…");
        }
        try { App.Launch(path); }
        catch (Exception error) { return "Nie udało się uruchomić Marketu (" + path + "): " + error.Message; }
        return "";
    }

    /// <summary>
    /// Okno „Nie udało się uruchomić systemowej usługi bazy danych (OracleServiceXE)” przy starcie Marketu; zero = nie ma.
    /// Zwykle znaczy tyle, że komputer dopiero wstał i baza jeszcze się uruchamia.
    /// </summary>
    static IntPtr MarketDatabaseError()
    {
        var window = MarketForm(MarketMessageForm);
        return window != IntPtr.Zero && MarketDatabaseDown.IsMatch(MarketMessageText(window)) ? window : IntPtr.Zero;
    }

    /// <summary>Zamyka okno błędu bazy, czeka minutę i uruchamia Market od nowa, o ile sam się wyłączył i nikt go nie włączył.</summary>
    string MarketRestart(IntPtr error, int attempt)
    {
        Notify("Baza danych Marketu jeszcze nie działa. Próbuję ponownie za minutę (" + attempt + " z " + MarketDatabaseRetries + ")…");
        var problem = MarketClickIn(error, "btnCancel");
        if (problem != "")
            return problem;
        var until = Tick + 60000;
        while (Tick < until)
            Pause(500);
        return Win.Find(MarketExe) == IntPtr.Zero ? MarketLaunch() : "";
    }

    /// <summary>
    /// Skrót Marketu z pulpitu użytkownika albo wspólnego; "" = nie ma. Otwieramy tylko skróty z „Market” albo „Forcom”
    /// w nazwie. Skrót może prowadzić do programu aktualizacji, a nie do Forcom.Market.exe, więc wystarcza folder Marketu.
    /// </summary>
    static string MarketShortcut()
    {
        var found = new List<string>();
        foreach (var desktop in new[] { Environment.SpecialFolder.DesktopDirectory, Environment.SpecialFolder.CommonDesktopDirectory })
        {
            try
            {
                found.AddRange(Directory.GetFiles(Environment.GetFolderPath(desktop), "*.lnk").Where(IsMarketShortcut));
            }
            catch (Exception error) when (error is IOException || error is UnauthorizedAccessException || error is ArgumentException) { }
        }
        // W folderze Marketu bywają też inne programy: pierwszy jest skrót, który nazywa się po prostu „Market”.
        return found.OrderBy(path => MarketShortcutName.IsMatch(Path.GetFileNameWithoutExtension(path)) ? 0 : 1)
            .ThenBy(path => Path.GetFileNameWithoutExtension(path).Length).FirstOrDefault() ?? "";
    }

    static readonly Regex MarketShortcutName = new Regex(@"^(forcom[ .]*)?market( ?3([.,]0)?)?( [-–] skrót)?$", RegexOptions.IgnoreCase);

    static bool IsMarketShortcut(string path)
    {
        var name = Path.GetFileNameWithoutExtension(path);
        if (!Ahk.Has(name, "market") && !Ahk.Has(name, "forcom"))
            return false;
        try
        {
            var data = File.ReadAllBytes(path);
            // Nagłówek skrótu ma 76 bajtów, a atrybuty celu są od 24.: skrót do folderu nie uruchomi programu.
            if (data.Length < 76 || (BitConverter.ToUInt32(data, 24) & (uint)FileAttributes.Directory) != 0)
                return false;
            // Ścieżki są w skrócie zwykłym tekstem albo w UTF-16, od parzystego lub nieparzystego bajtu.
            return MarketShortcutName.IsMatch(name)
                || new[] { Encoding.ASCII.GetString(data), Encoding.Unicode.GetString(data), Encoding.Unicode.GetString(data, 1, data.Length - 1) }
                    .Any(text => Ahk.Has(text, @"\Market3\") || Ahk.Has(text, "Forcom.Market"));
        }
        catch (IOException) { return false; }
        catch (UnauthorizedAccessException) { return false; }
    }

    static bool MarketReady()
    {
        var main = Win.Find(MarketMain);
        try { return MarketMenuItem(main, MarketReadyMenu)?.Current.IsEnabled == true; }
        catch (ElementNotAvailableException) { return false; }
    }

    string MarketLogin(string login, string password)
    {
        IntPtr user = IntPtr.Zero, secret = IntPtr.Zero, accept = IntPtr.Zero;
        var problem = MarketWait(() =>
        {
            user = MarketControl(MarketLoginForm, "tbLogin");
            secret = MarketControl(MarketLoginForm, "tbPassword");
            accept = MarketControl(MarketLoginForm, "btnAccept");
            return user != IntPtr.Zero && secret != IntPtr.Zero && accept != IntPtr.Zero;
        }, 15000, "Okno logowania Marketu nie ma pól loginu i hasła.", true);
        if (problem != "")
            return problem;
        // Klawiszami i z wyjściem z pola, jak człowiek: hasło podstawione wprost do pola (do 1.49) Market odrzucał.
        problem = MarketType(user, login, "loginu");
        if (problem == "" && Win.ControlText(user) != login)
            problem = "Nie udało się wpisać loginu w Markecie.";
        if (problem == "")
            problem = MarketType(secret, password, "hasła");
        if (problem != "")
            return problem;
        Pause(200);
        Win.PressButton(accept);
        return "";
    }

    /// <summary>
    /// Czyści pole logowania, wpisuje tekst znak po znaku i wychodzi z pola Tabem. Przed każdym znakiem sprawdza, czy
    /// logowanie jest dalej na wierzchu, żeby hasło nie trafiło do okna, które akurat wyskoczy.
    /// </summary>
    string MarketType(IntPtr control, string text, string what)
    {
        var form = MarketForm(MarketLoginForm);
        if (form == IntPtr.Zero || !Win.Activate(form, 5000))
            return "Okno logowania Marketu nie stało się aktywne." + MarketFront() + MarketWindows();
        Win.FocusControl(control);
        Pause(150);
        if (!Win.IsActive(form))
            return "Inne okno zasłoniło logowanie Marketu przy wpisywaniu " + what + ".";
        Typing.Send("{End}+{Home}{Del}");
        foreach (var c in text)
        {
            if (!Win.IsActive(form))
                return "Inne okno zasłoniło logowanie Marketu przy wpisywaniu " + what + ".";
            Typing.SendCharacter(c);
        }
        Typing.Send("{Tab}");
        Pause(150);
        return "";
    }

    // --- Menu, daty, przyciski ---

    string MarketMenu(string menu, string item, string form)
    {
        for (var attempt = 1; attempt <= 3; attempt++)
        {
            if (MarketForm(MarketLoginForm) != IntPtr.Zero)
            {
                if (marketLogin == "")
                    return MarketSignedOut;
                var signIn = MarketSignIn();
                if (signIn != "")
                    return signIn;
            }
            var main = Win.Find(MarketMain);
            if (main == IntPtr.Zero || !ActivateWindow(MarketMain, ref main, 15000))
                return "Okno Marketu nie stało się aktywne." + MarketFront() + MarketWindows();
            var problem = MarketMouse(MarketMenuItem(main, menu), "menu „" + menu + "”");
            if (problem != "")
                return problem;
            AutomationElement? choice = null;
            var deadline = Tick + 5000;
            while (choice == null && Tick < deadline)
            {
                Pause(200);
                choice = Win.List(MarketExe).Where(hwnd => hwnd != main).Select(hwnd => MarketMenuItem(hwnd, item)).FirstOrDefault(found => found != null);
            }
            if (choice == null)
                continue; // menu się nie rozwinęło (pierwszy klik potrafi tylko uaktywnić okno)
            Pause(200);
            problem = MarketMouse(choice, "pozycja „" + item + "”");
            if (problem == "")
                problem = MarketWait(() => MarketForm(form) != IntPtr.Zero, 60000, "Po wybraniu „" + item + "” nie otworzyło się okno " + form + ".");
            if (problem == MarketSignedOut && attempt < 3)
                continue;
            return problem;
        }
        return "W menu „" + menu + "” nie ma pozycji „" + item + "” albo menu się nie rozwinęło." + MarketWindows();
    }

    /// <summary>Klik myszą w środek elementu, tylko gdy w tym miejscu na wierzchu naprawdę jest Market.</summary>
    static string MarketMouse(AutomationElement? element, string what)
    {
        if (element == null)
            return "W Markecie nie widać: " + what + ".";
        System.Windows.Rect box;
        try { box = element.Current.BoundingRectangle; }
        catch (ElementNotAvailableException) { return "W Markecie zniknęło: " + what + "."; }
        if (box.IsEmpty || box.Width < 1 || box.Height < 1)
            return "Element jest poza ekranem: " + what + ".";
        var x = (int)(box.Left + box.Width / 2);
        var y = (int)(box.Top + box.Height / 2);
        if (!Ahk.Eq(Win.ProcessName(Win.At(x, y)), "Forcom.Market.exe"))
            return "Inne okno zasłania Market w miejscu: " + what + ".";
        Mouse.Click(x, y);
        return "";
    }

    string MarketDate(string form, string[] fields, string date)
    {
        if (!DateTime.TryParseExact(date, "dd.MM.yyyy", CultureInfo.InvariantCulture, DateTimeStyles.None, out var wanted))
            return "Zła data \"" + date + "\", ma być DD.MM.RRRR.";
        // Drugi raz, bo Market może poprawić pierwszą datę, gdy na chwilę była późniejsza od drugiej.
        for (var pass = 1; pass <= 2; pass++)
        {
            foreach (var field in fields)
            {
                var problem = MarketDateField(form, field.Trim(), wanted);
                if (problem != "")
                    return problem;
            }
            if (fields.All(field => MarketDateValue(MarketControl(form, field.Trim())) == wanted))
                return "";
        }
        return "Daty w Markecie nie zostały takie, jak wpisało je makro (" + date + ").";
    }

    string MarketDateField(string form, string field, DateTime wanted)
    {
        var control = MarketControl(form, field);
        if (control == IntPtr.Zero)
            return "W oknie " + form + " nie ma pola daty " + field + "." + MarketWindows();
        // Nie wiadomo, która część daty jest zaznaczona, więc po nieudanym wpisie przechodzimy o jedną dalej.
        for (var attempt = 0; attempt < 6 && MarketDateValue(control) != wanted; attempt++)
        {
            if (!Win.Activate(MarketForm(form), 5000))
                return "Okno " + form + " nie stało się aktywne.";
            Win.FocusControl(control);
            Pause(150);
            if (attempt > 0)
                Typing.Send("{Right}");
            Typing.Send(wanted.ToString("dd", CultureInfo.InvariantCulture) + "{Right}" + wanted.ToString("MM", CultureInfo.InvariantCulture)
                + "{Right}" + wanted.ToString("yyyy", CultureInfo.InvariantCulture) + "{Right}");
            Pause(300);
        }
        return MarketDateValue(control) == wanted ? ""
            : "Pole daty " + field + " pokazuje \"" + Win.ControlText(control) + "\", a miało być " + wanted.ToString("dd.MM.yyyy", CultureInfo.InvariantCulture) + ".";
    }

    static DateTime? MarketDateValue(IntPtr control) =>
        control != IntPtr.Zero && DateTime.TryParse(Win.ControlText(control), CultureInfo.GetCultureInfo("pl-PL"), DateTimeStyles.None, out var value)
            ? value.Date : null;

    string MarketClick(string form, string button, string expected, int timeoutMs)
    {
        var control = IntPtr.Zero;
        var problem = MarketWait(() => (control = MarketControl(form, button)) != IntPtr.Zero, 15000, "W oknie " + form + " nie ma czynnego przycisku " + button + ".");
        if (problem != "")
            return problem;
        var window = MarketForm(form);
        Win.PressButton(control);
        return MarketWait(() => Ahk.Eq(expected, "CLOSED") ? !Win.Exists(window)
            : Ahk.Eq(expected, "DIALOG") ? MarketSaveDialog() != IntPtr.Zero
            : MarketForm(expected) != IntPtr.Zero, timeoutMs, "Po kliknięciu " + button + " w oknie " + form + " nie doczekałem się: " + expected + ".");
    }

    string MarketText(string form, string control, string text, int timeoutMs)
    {
        var seen = "";
        var problem = MarketWait(() =>
        {
            var found = MarketControl(form, control);
            seen = found == IntPtr.Zero ? "" : Ahk.Collapse(Win.ControlText(found)).Trim();
            return Ahk.Has(seen, Ahk.Collapse(text).Trim());
        }, timeoutMs, "W oknie " + form + " miało być „" + text + "”.");
        return problem == "" || seen == "" ? problem : problem + "\nJest: " + Ahk.Left(seen, 300);
    }

    // --- Zapis wydruku ---

    static IntPtr MarketSaveDialog() =>
        Win.List("ahk_class #32770 " + MarketExe).FirstOrDefault(hwnd => Win.Control(hwnd, "Edit1") != IntPtr.Zero);

    string MarketSave(string path, int timeoutMs)
    {
        if (!Ahk.Eq(Extension(path), "pdf"))
            return "Plik \"" + path + "\" musi kończyć się na .pdf.";
        var problem = EnsureFolder(Folder(path));
        if (problem != "")
            return problem;
        var dialog = MarketSaveDialog();
        if (dialog == IntPtr.Zero)
            return "W Markecie nie jest otwarte okno zapisu pliku." + MarketWindows();
        if (File.Exists(path)) // stary plik usunięty wcześniej, żeby nie było pytania o zamianę
        {
            try { File.Delete(path); }
            catch { return "Nie da się zastąpić pliku \"" + path + "\" (otwarty w innym programie?)."; }
        }
        problem = TypePath(dialog, path, "okno zapisu Marketu");
        if (problem != "")
            return problem;
        return MarketWait(() => !Win.Exists(dialog) && IsWholePdf(path), timeoutMs, "Market nie zapisał pliku \"" + path + "\".");
    }

    /// <summary>
    /// Zapis do CSV: Market pyta tylko o folder, a nazwę pliku nadaje sam. W drzewie folderów wybieramy pierwszą pozycję
    /// (Pulpit, klawisz Home), bo innych nie da się odczytać, i stamtąd plik idzie pod wskazaną ścieżkę.
    /// </summary>
    string MarketCsv(string form, string button, string path, int timeoutMs, out string note)
    {
        note = "";
        if (!Ahk.Eq(Extension(path), "csv"))
            return "Plik \"" + path + "\" musi kończyć się na .csv.";
        var problem = EnsureFolder(Folder(path));
        if (problem != "")
            return problem;

        // Długi raport potrafi pokazać okno, zanim skończy się wczytywać: liczba wierszy musi się ustalić.
        var rows = -1;
        var since = Tick;
        problem = MarketWait(() =>
        {
            var now = MarketRowCount(form);
            if (now != rows)
            {
                rows = now;
                since = Tick;
            }
            return rows >= 0 && Tick - since >= (rows == 0 ? 15000 : 2000);
        }, timeoutMs, "Raport nie skończył się wczytywać.");
        if (problem != "")
            return problem;

        var control = MarketControl(form, button);
        if (control == IntPtr.Zero)
            return "W oknie " + form + " nie ma czynnego przycisku " + button + "." + MarketWindows();
        Win.PressButton(control);
        IntPtr dialog = IntPtr.Zero, tree = IntPtr.Zero;
        problem = MarketWait(() =>
        {
            dialog = Win.Find("ahk_class #32770 " + MarketExe);
            tree = dialog == IntPtr.Zero ? IntPtr.Zero : Win.Children(dialog).FirstOrDefault(child => Win.ClassName(child) == "SysTreeView32");
            return tree != IntPtr.Zero;
        }, 30000, "Nie otworzyło się okno wyboru folderu.");
        if (problem != "")
            return problem;
        if (!Win.Activate(dialog, 5000))
            return "Okno wyboru folderu nie stało się aktywne.";
        Pause(700); // drzewo folderów wczytuje się i samo zaznacza ostatni folder
        Win.FocusControl(tree);
        Pause(200);
        Typing.Send("{Home}");
        Pause(500);
        var ok = Win.Children(dialog).FirstOrDefault(child => Win.ClassName(child) == "Button" && Win.ControlText(child) == "OK");
        if (ok == IntPtr.Zero)
            return "W oknie wyboru folderu nie ma przycisku OK.";
        var saving = DateTime.Now.AddSeconds(-2);
        Win.PressButton(ok);

        // Koniec zapisu ogłasza okienko Marketu; każda inna treść to błąd.
        var deadline = Tick + timeoutMs;
        IntPtr message;
        while ((message = MarketForm(MarketMessageForm)) == IntPtr.Zero)
        {
            if (MarketForm(MarketLoginForm) != IntPtr.Zero)
                return MarketSignedOut;
            if (Tick >= deadline)
                return "Market nie potwierdził zapisu do CSV." + MarketWindows();
            Pause(200);
        }
        var text = MarketMessageText(message);
        if (!Ahk.Has(text, "powodzeniem"))
            return "Market pokazał komunikat: " + text;
        problem = MarketClickIn(message, "btnCancel");
        if (problem != "")
            return problem;

        var desktop = Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory);
        var saved = new DirectoryInfo(desktop).GetFiles("*.csv").Where(file => file.LastWriteTime >= saving).ToList();
        if (saved.Count != 1)
            return saved.Count == 0 ? "Market zapisał CSV, ale nie ma go na Pulpicie (" + desktop + ")."
                : "Na Pulpicie są dwa nowe pliki CSV i nie wiadomo, który jest z Marketu: " + string.Join(", ", saved.Select(file => file.Name)) + ".";
        int lines;
        try
        {
            lines = File.ReadLines(saved[0].FullName).Count(line => line.Trim() != "");
            if (!Ahk.Eq(saved[0].FullName, path))
            {
                File.Copy(saved[0].FullName, path, true);
                saved[0].Delete();
            }
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            return "Nie udało się przenieść pliku " + saved[0].FullName + " do " + path + ": " + error.Message;
        }
        note = "Nazwa z Marketu: " + saved[0].Name + "\nWierszy w oknie: " + rows + ", linii w pliku: " + lines + "\n";
        return "";
    }

    string MarketClickIn(IntPtr window, string button)
    {
        var element = MarketFind(window, new PropertyCondition(AutomationElement.AutomationIdProperty, button));
        if (element == null)
            return "W okienku Marketu nie ma przycisku " + button + ".";
        Win.PressButton(new IntPtr(element.Current.NativeWindowHandle));
        return Win.WaitClose(window, 10000, Pause) ? "" : "Okienko Marketu się nie zamknęło.";
    }

    /// <summary>Liczba wierszy z paska stanu raportu („zaznaczone / wyświetlone”, druga liczba); -1, gdy jeszcze jej nie widać.</summary>
    static int MarketRowCount(string form)
    {
        try
        {
            var bar = MarketFind(MarketForm(form), new PropertyCondition(AutomationElement.AutomationIdProperty, "statusStrip"));
            if (bar == null)
                return -1;
            var texts = bar.FindAll(TreeScope.Descendants, new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.Text))
                .Cast<AutomationElement>().Select(item => Regex.Replace(item.Current.Name ?? "", @"\s", "")).ToList();
            return texts.Count > 0 && int.TryParse(texts[texts.Count - 1], out var count) ? count : -1;
        }
        catch (ElementNotAvailableException) { return -1; }
        catch (System.Runtime.InteropServices.COMException) { return -1; }
    }

    // --- Cały raport za jeden dzień ---

    /// <summary>
    /// Raport 521 (godzinowy, PDF) albo 517 (zmiany cen na kasie, CSV) za jeden dzień. Zwraca błąd tylko wtedy, gdy nie ma sensu
    /// próbować następnych dni (złe hasło, ktoś pracuje w Markecie, okna nie dają się zamknąć); inny trafia do MARKETEND.
    /// </summary>
    string MarketReport(string number, string date, string path, out string note)
    {
        note = "";
        if (number != "521" && number != "517")
            return "Nieznany raport Marketu: " + number + ". Być może ten odtwarzacz jest za stary.";
        if (!DateTime.TryParseExact(date, "dd.MM.yyyy", CultureInfo.InvariantCulture, DateTimeStyles.None, out var day))
            return "Zła data \"" + date + "\", ma być DD.MM.RRRR.";
        if (marketLogin == "")
            return "Przed MARKETREPORT musi być linia MARKETOPEN.";
        var name = number + " za " + date;
        Notify("Raport Marketu " + name);
        for (var attempt = 1; ; attempt++)
        {
            var problem = MarketReopen();
            if (problem != "")
                return problem;
            problem = number == "521" ? MarketHours(date, path) : MarketPriceChanges(date, path, out note);
            if (problem == "")
            {
                note = "Zapisano " + name + "\n" + note;
                return "";
            }
            var signedOut = MarketForm(MarketLoginForm) != IntPtr.Zero;
            if (signedOut)
            {
                var signIn = MarketSignIn();
                if (signIn != "")
                    return signIn;
            }
            var stuck = MarketCleanUp();
            if (stuck != "")
                return problem + "\n" + stuck;
            if (signedOut && attempt == 1)
                continue; // wylogowanie w trakcie: ten sam dzień jeszcze raz
            if (Ahk.Has(problem, "pokazał komunikat") && MarketNoData.IsMatch(problem))
            {
                lock (MacroCollected)
                    MacroCollected.Codes.Add(number + "-" + day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture) + "=EMPTY");
                note = "Brak danych: " + name + "\n";
                return "";
            }
            marketFailures.Add("Raport " + name + ": " + problem);
            note = "Nie udało się: " + name + "\n";
            return "";
        }
    }

    string MarketHours(string date, string path)
    {
        var problem = MarketMenu(MarketReadyMenu, "Sprzedaż - raport godzinowy (521)", "HourlySaleFilterView");
        if (problem == "")
            problem = MarketDate("HourlySaleFilterView", new[] { "dtpDateFrom", "dtpDateTo" }, date);
        if (problem == "")
            problem = MarketClick("HourlySaleFilterView", "btnAccept", "HourlySalesBrowserView", 120000);
        if (problem == "")
            problem = MarketText("HourlySalesBrowserView", "tbInfo", "Data początkowa: " + date + ", Data końcowa: " + date, 30000);
        if (problem == "")
            problem = MarketClick("HourlySalesBrowserView", "btnPrint", "PdfDocumentView", 60000);
        if (problem == "")
            problem = MarketClick("PdfDocumentView", "btnSave", "DIALOG", 30000);
        if (problem == "")
            problem = MarketSave(path, 60000);
        if (problem == "")
            problem = MarketClick("PdfDocumentView", "btnCancel", "CLOSED", 30000);
        return problem != "" ? problem : MarketClick("HourlySalesBrowserView", "btnClose", "CLOSED", 30000);
    }

    string MarketPriceChanges(string date, string path, out string note)
    {
        note = "";
        var problem = MarketMenu(MarketReadyMenu, "Raport zmian cen na kasie (517)", "DatePeriodFilterView");
        if (problem == "")
            problem = MarketDate("DatePeriodFilterView", new[] { "dtpFromDate", "dtpToDate" }, date);
        if (problem == "")
            problem = MarketClick("DatePeriodFilterView", "btnAccept", "DeliveryOfGoodsOrderReportView", 900000);
        if (problem == "")
            problem = MarketText("DeliveryOfGoodsOrderReportView", "tbInfo", "Przedział datowy: " + date + " - " + date, 30000);
        if (problem == "")
            problem = MarketCsv("DeliveryOfGoodsOrderReportView", "btnSaveAsFlatFile", path, 900000, out note);
        return problem != "" ? problem : MarketClick("DeliveryOfGoodsOrderReportView", "btnClose", "CLOSED", 30000);
    }

    /// <summary>Zamyka po błędzie okna, które otworzył raport (makro ruszyło, gdy żadnego nie było); "" = zostało samo okno główne.</summary>
    string MarketCleanUp()
    {
        for (var round = 0; round < 10; round++)
        {
            var window = MarketForm(MarketMessageForm);
            if (window != IntPtr.Zero)
            {
                MarketClickIn(window, "btnCancel");
                continue;
            }
            window = Win.Find("ahk_class #32770 " + MarketExe);
            if (window == IntPtr.Zero)
                window = MarketReportForms.Select(MarketForm).FirstOrDefault(hwnd => hwnd != IntPtr.Zero);
            if (window == IntPtr.Zero)
                return "";
            var close = MarketFind(window, new OrCondition(
                new PropertyCondition(AutomationElement.AutomationIdProperty, "btnClose"),
                new PropertyCondition(AutomationElement.AutomationIdProperty, "btnCancel")));
            if (close != null)
                Win.PressButton(new IntPtr(close.Current.NativeWindowHandle));
            else if (Win.Activate(window, 5000))
                Typing.Send("{Esc}");
            Win.WaitClose(window, 5000, Pause);
        }
        return "Okna raportu w Markecie nie dały się zamknąć." + MarketWindows();
    }

    /// <summary>Plik PDF zapisany do końca: ma znacznik końca i nikt go już nie zapisuje.</summary>
    static bool IsWholePdf(string path)
    {
        try
        {
            using var file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read);
            if (file.Length < 100)
                return false;
            var tail = new byte[Math.Min(1024, file.Length)];
            file.Seek(-tail.Length, SeekOrigin.End);
            var read = file.Read(tail, 0, tail.Length);
            return Regex.IsMatch(Encoding.ASCII.GetString(tail, 0, read), "%%EOF");
        }
        catch (IOException) { return false; }
        catch (UnauthorizedAccessException) { return false; }
    }
}
