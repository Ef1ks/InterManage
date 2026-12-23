using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Win32;

namespace Intermanage.AutoJob;

/// <summary>
/// AutoJob działający w tle: ikona przy zegarze, Alt+E (makro ze Schowka), Alt+R (skan okna Mercalys pod kursorem),
/// Esc w trakcie makra, makra od agenta sklepu (pliki &lt;id&gt;.macro i &lt;id&gt;.stop) i start z Windows.
/// Bez hooków klawiatury i myszy: skróty przez RegisterHotKey, a obcy Alt+E i Alt+R wracają do programu, w którym je
/// naciśnięto. Agent poznaje odtwarzacz po mutexie i pliku autojob.txt, tak jak player.ahk od 0.73.
/// </summary>
sealed class App : ApplicationContext
{
    public const string Product = "RetiloDo";
    public const string Version = "1.43";

    public static readonly string RemoteFolder = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Intermanage", "Agent", "makra");
    const string AutostartKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    const string AutostartName = "IntermanageMakra";
    const string SettingsKey = @"Software\Intermanage\Makra";
    static readonly string IdleTip = Product + " " + Version;

    readonly bool agentMode;
    readonly bool headless;
    readonly StringBuilder? headlessLog;
    readonly NotifyIcon? tray;
    readonly HotkeyWindow? hotkeys;
    readonly SynchronizationContext? ui;
    readonly System.Windows.Forms.Timer? remoteTimer;
    readonly System.Windows.Forms.Timer? foregroundTimer;
    readonly System.Windows.Forms.Timer? hideTimer;
    ToolStripMenuItem? autostartItem;
    Mutex? presence;
    volatile Player? running;
    volatile Thread? macroThread;
    volatile bool scanning;
    /// <summary>Właściciel otwartego okna z wynikiem skanu (zero, gdy okna nie ma).</summary>
    volatile IntPtr scanOwner;
    /// <summary>Niewidoczny właściciel otwartego okna wyniku makra ze Schowka (zero, gdy okna nie ma).</summary>
    volatile IntPtr resultOwner;

    /// <summary>Tryb bez okien do testu na makiecie (AutoJob.exe --run makro.txt dziennik.txt): okna idą do dziennika, ASK = Tak.</summary>
    public App(StringBuilder log)
    {
        headless = true;
        headlessLog = log;
    }

    public App(bool autostart, bool reload)
    {
        ui = SynchronizationContext.Current ?? new WindowsFormsSynchronizationContext();
        agentMode = File.Exists(Path.Combine(Path.GetDirectoryName(Application.ExecutablePath) ?? "", "agent-mode"));
        presence = new Mutex(false, @"Local\Intermanage.AutoJob");
        AnnounceVersion();

        tray = new NotifyIcon { Text = IdleTip, Visible = !agentMode };
        try { tray.Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); }
        catch { tray.Icon = SystemIcons.Application; }
        SetupTray();

        hotkeys = new HotkeyWindow(this);
        hotkeys.Register(HotkeyWindow.AltE, HotkeyWindow.ModAlt, Keys.E);
        hotkeys.Register(HotkeyWindow.AltR, HotkeyWindow.ModAlt, Keys.R);

        remoteTimer = new System.Windows.Forms.Timer { Interval = 1000 };
        remoteTimer.Tick += (_, _) =>
        {
            CheckRemoteStop();
            CheckRemoteMacro();
            CheckRemoteHelp();
        };
        remoteTimer.Start();
        // Co 200 ms: pulpit zdalny na wierzchu zdejmuje Alt+E i Alt+R (bez hooków, samo okno na pierwszym planie).
        foregroundTimer = new System.Windows.Forms.Timer { Interval = 200 };
        foregroundTimer.Tick += (_, _) => hotkeys?.Suspend(running == null && Win.IsRemoteDesktop(Win.Foreground()));
        foregroundTimer.Start();
        hideTimer =new System.Windows.Forms.Timer { Interval = 10000 };
        hideTimer.Tick += (_, _) =>
        {
            hideTimer.Stop();
            if (agentMode && running == null && tray != null)
                tray.Visible = false;
        };

        if (agentMode)
            TryDeleteAutostart(); // osobny odtwarzacz nie może startować z Windows obok agenta (makro dwa razy)
        SyncClipboardPrivacy();
        // Po Esc i .stop poprzedni proces mógł skończyć się w pół klawisza mimo czekania w Restart.
        if (reload)
            Typing.ReleaseModifiers();
        if (!agentMode && !autostart && !reload)
        {
            tray.ShowBalloonTip(5000, Product, "Działa w tle, ikona jest przy zegarze.\nSkopiuj makro ze strony i naciśnij Alt+E.", ToolTipIcon.Info);
            var askTimer = new System.Windows.Forms.Timer { Interval = 1000 };
            askTimer.Tick += (_, _) =>
            {
                askTimer.Stop();
                askTimer.Dispose();
                AskAutostart();
            };
            askTimer.Start();
        }
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            hotkeys?.DestroyHandle();
            if (tray != null)
            {
                tray.Visible = false;
                tray.Dispose();
            }
            presence?.Dispose();
        }
        base.Dispose(disposing);
    }

    // --- Okna i powiadomienia (bezpieczne z wątku makra) ---

    void OnUi(Action action)
    {
        if (ui == null)
            return;
        ui.Post(_ =>
        {
            try { action(); } catch { }
        }, null);
    }

    /// <summary>Powiadomienie przy zegarze. W agencie ikona jest schowana, a bez ikony Windows nie pokaże powiadomienia, więc pokazujemy ją na chwilę.</summary>
    public void Notify(string text, string title = Product)
    {
        if (headless)
        {
            headlessLog!.AppendLine("[powiadomienie] " + title + ": " + text);
            return;
        }
        OnUi(() =>
        {
            if (agentMode)
            {
                tray!.Visible = true;
                hideTimer!.Stop();
                hideTimer.Start();
            }
            tray!.ShowBalloonTip(5000, title, text, ToolTipIcon.Info);
        });
    }

    public void SetTip(string text)
    {
        if (headless)
            return;
        OnUi(() => tray!.Text = text.Length > 63 ? text.Substring(0, 63) : text);
    }

    /// <summary>Okno komunikatu zawsze na wierzchu (wynik musi być widać, nawet gdy po zamknięciu otworzy się PDF bonu).</summary>
    public void ShowBox(string text, string title, MessageBoxIcon icon)
    {
        if (headless)
        {
            headlessLog!.AppendLine("[okno] " + title + ":\n" + text);
            return;
        }
        Dialogs.Show(text, title, MessageBoxButtons.OK, icon, MessageBoxDefaultButton.Button1);
    }

    /// <summary>
    /// Okno końca makra ze Schowka (wynik albo błąd). Makro trwa do „OK”, więc makro ze strony zamyka to okno
    /// (<see cref="CheckRemoteMacro"/>): inaczej komputer wybrany na stronie jako wolny nie podjąłby makra.
    /// </summary>
    public void ShowResult(string text, string title, MessageBoxIcon icon)
    {
        if (headless)
        {
            ShowBox(text, title, icon);
            return;
        }
        try
        {
            Dialogs.Show(text, title, MessageBoxButtons.OK, icon, MessageBoxDefaultButton.Button1, owner => resultOwner = owner);
        }
        finally
        {
            resultOwner = IntPtr.Zero;
        }
    }

    public bool AskYesNo(string text, string title, bool defaultNo)
    {
        if (headless)
        {
            headlessLog!.AppendLine("[pytanie, odpowiedź Tak] " + title + ":\n" + text);
            return true;
        }
        return Dialogs.Show(text, title, MessageBoxButtons.YesNo, MessageBoxIcon.Question,
            defaultNo ? MessageBoxDefaultButton.Button2 : MessageBoxDefaultButton.Button1) == DialogResult.Yes;
    }

    public static string SelectFile(string title, string filter)
    {
        using var dialog = new OpenFileDialog { Title = title, Filter = filter, CheckFileExists = true, DereferenceLinks = false };
        return dialog.ShowDialog() == DialogResult.OK ? dialog.FileName : "";
    }

    /// <summary>Tekst do Schowka z wątku makra (STA); zajęty Schowek dostaje kilka prób.</summary>
    public static void SetClipboard(string text)
    {
        try
        {
            if (text == "")
                Clipboard.Clear();
            else
                Clipboard.SetDataObject(text, true, 10, 100);
        }
        catch { }
    }

    static string ReadClipboard()
    {
        try { return Clipboard.ContainsText() ? Clipboard.GetText() : ""; }
        catch { return ""; }
    }

    public static void Launch(string path) => Process.Start(new ProcessStartInfo(path) { UseShellExecute = true });

    // --- Ustawienia w rejestrze (te same co w player.ahk) ---

    public static string Setting(string name)
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(SettingsKey);
            return Convert.ToString(key?.GetValue(name)) ?? "";
        }
        catch { return ""; }
    }

    public static void SaveSetting(string name, object value)
    {
        try
        {
            using var key = Registry.CurrentUser.CreateSubKey(SettingsKey);
            key.SetValue(name, value, value is int ? RegistryValueKind.DWord : RegistryValueKind.String);
        }
        catch { }
    }

    // --- Ikona przy zegarze i start z Windows ---

    void SetupTray()
    {
        var menu = new ContextMenuStrip();
        var title = new ToolStripMenuItem(Product + ", wersja " + Version, null, (_, _) => ShowHelp()) { Font = new Font(SystemFonts.MenuFont, FontStyle.Bold) };
        autostartItem = new ToolStripMenuItem("Uruchamiaj z Windows", null, (_, _) => ToggleAutostart()) { Checked = AutostartEnabled() };
        menu.Items.Add(title);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(autostartItem);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(new ToolStripMenuItem("Wykonaj makro ze Schowka", null, (_, _) => RunClipboardMacro()));
        menu.Items.Add(new ToolStripMenuItem("Skanuj okno pod myszą za 5 s", null, (_, _) => ScanLater()));
        menu.Items.Add(new ToolStripMenuItem("Zakończ", null, (_, _) => Quit()));
        tray!.ContextMenuStrip = menu;
        tray.DoubleClick += (_, _) => ShowHelp();
    }

    static void ShowHelp() => Dialogs.Show(
        "Program działa w tle i nie trzeba go uruchamiać przed makrem.\n\n"
        + "Alt+E: wykonuje makro skopiowane ze strony. Makro działa raz, potem Schowek jest pusty.\n"
        + "Esc w trakcie makra: zatrzymuje makro.\n"
        + "Alt+R nad oknem Mercalys: lista przycisków i pól strony pod kursorem, kopiowana też do Schowka.",
        Product + " " + Version, MessageBoxButtons.OK, MessageBoxIcon.Information, MessageBoxDefaultButton.Button1);

    static string AutostartCommand => "\"" + Application.ExecutablePath + "\" autostart";

    static string AutostartValue()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(AutostartKey);
            return Convert.ToString(key?.GetValue(AutostartName)) ?? "";
        }
        catch { return ""; }
    }

    static bool AutostartEnabled() => AutostartValue() != "";

    /// <summary>
    /// Wpis startu z Windows zmienia tylko człowiek (pytanie po ręcznym uruchomieniu albo menu ikony): program zapisujący
    /// go sam przy każdym starcie zachowuje się jak złośliwy. Pyta raz dla miejsca, z którego go uruchomiono.
    /// </summary>
    void AskAutostart()
    {
        if (Setting("AutostartOff") == "1" || Setting("AutostartAsked") == Application.ExecutablePath)
            return;
        var current = AutostartValue();
        if (current == AutostartCommand)
            return;
        SaveSetting("AutostartAsked", Application.ExecutablePath);
        var question = current == "" ? "Uruchamiać RetiloDo razem z Windows?"
            : "RetiloDo startuje z Windows z innego miejsca:\n" + current + "\n\nUruchamiać go odtąd stąd?\n" + Application.ExecutablePath;
        if (Dialogs.Show(question, Product + " " + Version, MessageBoxButtons.YesNo, MessageBoxIcon.Question, MessageBoxDefaultButton.Button1) != DialogResult.Yes)
            return;
        try
        {
            SetAutostart(true);
            autostartItem!.Checked = true;
        }
        catch (Exception problem)
        {
            Dialogs.Show("Nie udało się zmienić startu z Windows: " + problem.Message, Product, MessageBoxButtons.OK, MessageBoxIcon.Warning, MessageBoxDefaultButton.Button1);
        }
    }

    static void SetAutostart(bool enabled)
    {
        using var settings = Registry.CurrentUser.CreateSubKey(SettingsKey);
        using var run = Registry.CurrentUser.CreateSubKey(AutostartKey);
        if (enabled)
        {
            settings.SetValue("AutostartOff", 0, RegistryValueKind.DWord);
            run.SetValue(AutostartName, AutostartCommand, RegistryValueKind.String);
        }
        else
        {
            settings.SetValue("AutostartOff", 1, RegistryValueKind.DWord);
            run.DeleteValue(AutostartName, false);
        }
    }

    void ToggleAutostart()
    {
        try
        {
            var enable = !AutostartEnabled();
            SetAutostart(enable);
            autostartItem!.Checked = enable;
        }
        catch (Exception problem)
        {
            Dialogs.Show("Nie udało się zmienić startu z Windows: " + problem.Message, Product, MessageBoxButtons.OK, MessageBoxIcon.Warning, MessageBoxDefaultButton.Button1);
        }
    }

    static void TryDeleteAutostart()
    {
        try
        {
            using var run = Registry.CurrentUser.OpenSubKey(AutostartKey, true);
            run?.DeleteValue(AutostartName, false);
        }
        catch { }
    }

    /// <summary>
    /// Makro skopiowane w przeglądarce trafia do Historii Schowka (Win+V) i do chmury Microsoftu, więc samo wyczyszczenie
    /// Schowka go stamtąd nie usuwa. Na stacji wyłączamy jedno i drugie (zapis tylko, gdy trzeba).
    /// </summary>
    static void SyncClipboardPrivacy()
    {
        try
        {
            using var key = Registry.CurrentUser.CreateSubKey(@"Software\Microsoft\Clipboard");
            foreach (var name in new[] { "EnableClipboardHistory", "CloudClipboardAutomaticUpload" })
            {
                if (Convert.ToString(key.GetValue(name)) != "0")
                    key.SetValue(name, 0, RegistryValueKind.DWord);
            }
        }
        catch { }
    }

    /// <summary>Wersja dla agenta sklepu: plik zapisany raz przy starcie (agent czyta go tylko, gdy mutex mówi, że odtwarzacz działa).</summary>
    static void AnnounceVersion()
    {
        try
        {
            Directory.CreateDirectory(RemoteFolder);
            var temp = Path.Combine(RemoteFolder, "autojob.tmp");
            File.WriteAllText(temp, Version + "\n" + Application.ExecutablePath, new UTF8Encoding(false));
            var target = Path.Combine(RemoteFolder, "autojob.txt");
            if (File.Exists(target))
                File.Delete(target);
            File.Move(temp, target);
        }
        catch { }
    }

    void Quit()
    {
        remoteTimer?.Stop();
        foregroundTimer?.Stop();
        ExitThread();
    }

    /// <summary>
    /// Ponowne uruchomienie programu (jak Reload w AutoHotkey): kończy makro, nawet gdy czeka na stronę albo na Excela.
    /// Nowy proces zastępuje ten (Program: zamiana instancji przez nazwane zdarzenie).
    /// </summary>
    void Restart()
    {
        // Makro dostało już RequestStop: chwila, żeby stanęło na najbliższej przerwie, a nie w pół klawisza.
        var thread = macroThread;
        if (thread != null && thread != Thread.CurrentThread)
        {
            try { thread.Join(3000); } catch { }
        }
        Typing.ReleaseModifiers();
        try { Process.Start(new ProcessStartInfo(Application.ExecutablePath, "--reload") { UseShellExecute = false }); }
        catch { }
        if (tray != null)
            tray.Visible = false;
        Environment.Exit(0);
    }

    // --- Skróty ---

    /// <summary>
    /// Lewy Alt+E na jedną rękę; AltGr+E (Ctrl+Alt) to inny skrót, więc ę zostaje literą. Makro działa raz: przypadkowy
    /// skrót w innym programie nie może powtórzyć zamknięcia dostawy ani przeceny. Bez makra w Schowku Alt+E wraca do
    /// programu, w którym go naciśnięto.
    /// </summary>
    internal void OnHotkey(int id)
    {
        switch (id)
        {
            case HotkeyWindow.AltE:
                if (running != null || scanning)
                {
                    hotkeys!.PassThrough(id, Keys.E);
                    return;
                }
                var clip = ReadClipboard();
                if (!Player.IsMacro(clip))
                {
                    hotkeys!.PassThrough(id, Keys.E);
                    return;
                }
                SetClipboard("");
                StartMacro(clip.Trim(), true);
                return;
            case HotkeyWindow.AltR:
                var hwnd = Win.UnderMouse();
                if (running != null || hwnd == IntPtr.Zero || !Ahk.Eq(Win.ProcessName(hwnd), "Mercalys.exe"))
                {
                    hotkeys!.PassThrough(id, Keys.R);
                    return;
                }
                Scan(hwnd);
                return;
            case HotkeyWindow.Escape:
                StopByEscape();
                return;
        }
    }

    /// <summary>
    /// Alt+E myszą, z menu ikony: przez AnyDesk skrót potrafi złapać komputer, z którego się łączymy, a klik w menu
    /// zawsze trafia do tego, na którym jest ikona.
    /// </summary>
    void RunClipboardMacro()
    {
        if (running != null || scanning)
        {
            Notify("Trwa inne makro albo skan, poczekaj na koniec.");
            return;
        }
        var clip = ReadClipboard();
        if (!Player.IsMacro(clip))
        {
            Notify("W Schowku tego komputera nie ma makra. Skopiuj je jeszcze raz.");
            return;
        }
        SetClipboard("");
        StartMacro(clip.Trim(), true);
    }

    const int ScanTimeoutMs = 45000;

    /// <summary>Skan z menu ikony: działa też, gdy Alt+R zajmuje inny program albo okno należy do innego programu niż Mercalys.exe.</summary>
    void ScanLater()
    {
        Notify("Najedź myszą na okno do zeskanowania. Skan ruszy za 5 sekund.");
        var timer = new System.Windows.Forms.Timer { Interval = 5000 };
        timer.Tick += (_, _) =>
        {
            timer.Stop();
            timer.Dispose();
            var hwnd = Win.UnderMouse();
            if (running != null || hwnd == IntPtr.Zero)
                Notify("Nie skanuję: trwa makro albo pod myszą nie ma okna.");
            else
                Scan(hwnd);
        };
        timer.Start();
    }

    /// <summary>
    /// Wynik trafia do Schowka (zastępuje skopiowane makro) i do okna. Otwarte okno poprzedniego skanu nie blokuje
    /// następnego ani makr: zamyka się samo, a skan zawieszonego okna ma limit czasu.
    /// </summary>
    void Scan(IntPtr hwnd)
    {
        if (scanning)
        {
            Notify("Poprzedni skan jeszcze trwa, poczekaj chwilę.");
            return;
        }
        CloseScanResult();
        scanning = true;
        Notify("Skanuję okno, może to potrwać do minuty.");
        var thread = new Thread(() =>
        {
            var report = "";
            try
            {
                report = Limited(() => Html.ScanWindow(hwnd, Version))
                    ?? "Odtwarzacz w wersji " + Version + "\nOkno: " + Win.Title(hwnd) + "\n\nOkno nie odpowiedziało na odczyt strony."
                    + (Limited(() => Inspect.Describe(hwnd)) ?? "\nOpis budowy okna też się nie udał.");
                SetClipboard(report);
            }
            catch (Exception problem)
            {
                report = "Skanowanie nie powiodło się: " + problem.Message;
            }
            finally
            {
                scanning = false;
            }
            // Okno komunikatu nie mieści długiego opisu: całość jest w Schowku.
            if (report.Length > 3000)
                report = Ahk.Left(report, 3000) + "\n… (całość w Schowku, wklej ją Ctrl+V)";
            var mine = IntPtr.Zero;
            Dialogs.Show(report, "Przyciski strony (skopiowano do Schowka)", MessageBoxButtons.OK, MessageBoxIcon.None, MessageBoxDefaultButton.Button1,
                owner => scanOwner = mine = owner);
            if (scanOwner == mine)
                scanOwner = IntPtr.Zero;
        }) { IsBackground = true };
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
    }

    void CloseScanResult()
    {
        var owner = scanOwner;
        if (owner == IntPtr.Zero)
            return;
        scanOwner = IntPtr.Zero;
        Dialogs.CloseOwned(owner);
    }

    /// <summary>Odczyt z limitem czasu; null, gdy okno nie odpowiedziało (porzucony wątek nie trzyma programu).</summary>
    static string? Limited(Func<string> read)
    {
        string? result = null;
        Exception? problem = null;
        var worker = new Thread(() =>
        {
            try { result = read(); }
            catch (Exception error) { problem = error; }
        }) { IsBackground = true };
        worker.SetApartmentState(ApartmentState.STA);
        worker.Start();
        if (!worker.Join(ScanTimeoutMs))
            return null;
        return problem == null ? result : throw problem;
    }

    /// <summary>Stop awaryjny: okno mówi, że makro stoi, a ponowne uruchomienie programu je kończy, nawet gdy czeka na stronę.</summary>
    void StopByEscape()
    {
        var player = running;
        if (player == null)
            return;
        player.FinishRemote("ERROR", "Makro zatrzymane klawiszem Esc na komputerze. Sprawdź w Mercalys, co zostało zrobione."
            + (player.CurrentLine == "" ? "" : "\n\nMakro było na: " + player.CurrentLine) + UiTrace.LastPages());
        player.RequestStop();
        // Wynik makra od agenta pokazuje agent, a otwarte okno blokowałoby kolejne makro.
        if (!player.IsRemote)
            Dialogs.Show("Makro zatrzymane. Sprawdź w Mercalys, co zostało zrobione.", "Makro zatrzymane", MessageBoxButtons.OK, MessageBoxIcon.Warning, MessageBoxDefaultButton.Button1);
        Restart();
    }

    // --- Wykonanie makra ---

    void StartMacro(string macro, bool fromHotkey)
    {
        CloseScanResult();
        var player = new Player(this);
        running = player;
        SetTip(Product + ": makro w toku, Esc zatrzymuje");
        if (agentMode)
        {
            hideTimer!.Stop();
            tray!.Visible = true;
        }
        hotkeys!.Register(HotkeyWindow.Escape, 0, Keys.Escape);
        var thread = new Thread(() =>
        {
            try
            {
                // Wciśnięty Alt zmieszałby się z klawiszami makra (KeyWait LAlt i E w player.ahk). Stanu klawiszy nie
                // czytamy (GetAsyncKeyState to dla SentinelOne keylogger), więc chwila przerwy na puszczenie Alt+E.
                if (fromHotkey)
                    Thread.Sleep(600);
                player.Run(macro);
            }
            finally
            {
                OnUi(() =>
                {
                    if (running == player)
                        running = null;
                    hotkeys.Unregister(HotkeyWindow.Escape);
                    tray!.Text = IdleTip;
                    if (agentMode)
                    {
                        hideTimer!.Stop();
                        hideTimer.Start();
                    }
                });
            }
        }) { IsBackground = true, Name = "Makro" };
        macroThread = thread;
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
    }

    /// <summary>
    /// Makro od agenta sklepu: plik &lt;id&gt;.macro z pierwszą linią #RESULT|&lt;id&gt;. Plik znika od razu po odczycie, bo
    /// w pierwszej linii poleceń bywa hasło Mercalys. Plik starszy niż minuta to makro, z którego agent już zrezygnował.
    /// </summary>
    void CheckRemoteMacro()
    {
        if (scanning)
            return;
        string[] files;
        try { files = Directory.GetFiles(RemoteFolder, "*.macro"); }
        catch { return; }
        var player = running;
        if (player != null)
        {
            // Makro ze Schowka już skończone, czeka tylko okno wyniku: zamykamy je, a makro ze strony rusza po zamknięciu
            // (kolejne sprawdzenie za sekundę, agent czeka na podjęcie kilkanaście sekund).
            var owner = resultOwner;
            if (!player.IsRemote && owner != IntPtr.Zero && files.Any(Fresh) && Dialogs.CloseOwned(owner))
            {
                resultOwner = IntPtr.Zero;
                Notify("Zamknięto okno wyniku poprzedniego makra, bo komputer dostał makro ze strony.");
            }
            return;
        }
        foreach (var path in files)
        {
            var id = Path.GetFileNameWithoutExtension(path);
            var stale = true;
            var macro = "";
            try
            {
                stale = (DateTime.Now - File.GetLastWriteTime(path)).TotalSeconds > 60;
                if (!stale)
                    macro = File.ReadAllText(path, Encoding.UTF8).Trim();
            }
            catch { }
            try { File.Delete(path); } catch { }
            if (stale || !Regex.IsMatch(id, "^[0-9a-f]{32}$") || !Regex.IsMatch(macro, @"^#RESULT\|" + id + @"[ \t]*\r?\n") || !Player.IsMacro(macro))
                continue;
            StartMacro(macro, false);
            return;
        }
    }

    /// <summary>
    /// „Połącz zdalnie” ze strony (od 0.91): agent zostawia plik anydesk.start, a RetiloDo uruchamia RetiloDesk.exe
    /// (AnyDesk pod naszą nazwą, z „Do pobrania”, zapisany w Dokumentach; do 1.02 IntermanageDesk.exe, który dalej
    /// działa; agent sam programów nie uruchamia). Działa też
    /// w trakcie makra: AnyDesk wchodzi do tej samej sesji i makru nie przeszkadza. Plik starszy niż minuta to prośba,
    /// z której już zrezygnowano.
    /// </summary>
    void CheckRemoteHelp()
    {
        var path = Path.Combine(RemoteFolder, "anydesk.start");
        bool fresh;
        try
        {
            if (!File.Exists(path))
                return;
            fresh = Fresh(path);
            File.Delete(path);
        }
        catch { return; }
        if (!fresh)
            return;
        var exe = FindRemoteDesk();
        if (exe == null)
        {
            Notify("Pomoc zdalna: brak programu RetiloDesk w Dokumentach. Pobierz go ze strony retilo (Do pobrania) i zapisz w Dokumentach.");
            return;
        }
        if (RemoteDeskExes.Any(name => IsRunning(name)) || IsRunning(exe))
        {
            // Druga kopia AnyDeska bez instalacji (to samo ID) wywraca działającą i połączenie się nie udaje (od 0.92).
            Notify("Pomoc zdalna: RetiloDesk już działa, połączenie przyjdzie do niego.");
            return;
        }
        try
        {
            Process.Start(new ProcessStartInfo(exe) { UseShellExecute = true, WorkingDirectory = Path.GetDirectoryName(exe) ?? "" });
            Notify("Pomoc zdalna: uruchamiam " + Path.GetFileNameWithoutExtension(exe) + " na prośbę ze strony retilo.");
        }
        catch (Exception problem)
        {
            Notify("Pomoc zdalna: " + Path.GetFileNameWithoutExtension(exe) + " się nie uruchomił: " + problem.Message);
        }
    }

    /// <summary>
    /// Program pomocy zdalnej w Dokumentach: RetiloDesk.exe, a na komputerach sprzed zmiany nazwy IntermanageDesk.exe.
    /// Działający pod którąkolwiek nazwą nie dostaje drugiej kopii (to samo ID AnyDeska wywraca działającą).
    /// </summary>
    static readonly string[] RemoteDeskExes = { "RetiloDesk.exe", "IntermanageDesk.exe" };

    /// <summary>RetiloDesk.exe albo IntermanageDesk.exe z Dokumentów, a bez nich zainstalowany AnyDesk.</summary>
    static string? FindRemoteDesk()
    {
        try
        {
            var documents = Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments);
            foreach (var name in RemoteDeskExes)
            {
                var inDocuments = Path.Combine(documents, name);
                if (File.Exists(inDocuments))
                    return inDocuments;
            }
        }
        catch { }
        foreach (var folder in new[] { Environment.SpecialFolder.ProgramFilesX86, Environment.SpecialFolder.ProgramFiles })
        {
            var installed = Path.Combine(Environment.GetFolderPath(folder), "AnyDesk", "AnyDesk.exe");
            if (File.Exists(installed))
                return installed;
        }
        return null;
    }

    /// <summary>Program już działa (proces o nazwie pliku, tylko przy prośbie o pomoc zdalną, bez przeglądania co chwilę).</summary>
    static bool IsRunning(string exe)
    {
        var processes = Array.Empty<Process>();
        try
        {
            processes = Process.GetProcessesByName(Path.GetFileNameWithoutExtension(exe));
            return processes.Length > 0;
        }
        catch { return false; }
        finally
        {
            foreach (var process in processes)
                process.Dispose();
        }
    }

    /// <summary>Plik makra młodszy niż minuta (starszy to makro, z którego agent już zrezygnował).</summary>
    static bool Fresh(string path)
    {
        try { return (DateTime.Now - File.GetLastWriteTime(path)).TotalSeconds <= 60; }
        catch { return false; }
    }

    /// <summary>Zatrzymanie makra przez agenta: plik &lt;id&gt;.stop zamiast naciśniętego Esc. Prośby do skończonych makr są kasowane.</summary>
    void CheckRemoteStop()
    {
        var player = running;
        if (player != null && player.IsRemote)
        {
            var stop = Path.Combine(RemoteFolder, player.CurrentRemoteId + ".stop");
            if (!File.Exists(stop))
                return;
            try { File.Delete(stop); } catch { }
            player.FinishRemote("ERROR", "Makro zatrzymane przez agenta sklepu. Sprawdź w Mercalys, co zostało zrobione.");
            player.RequestStop();
            Restart();
            return;
        }
        if (player != null)
            return;
        try
        {
            foreach (var path in Directory.GetFiles(RemoteFolder, "*.stop"))
            {
                try { File.Delete(path); } catch { }
            }
        }
        catch { }
    }
}

/// <summary>Niewidoczne okno skrótów (RegisterHotKey, bez hooka klawiatury).</summary>
sealed class HotkeyWindow : NativeWindow
{
    public const int AltE = 1;
    public const int AltR = 2;
    public const int Escape = 3;
    public const uint ModAlt = 0x0001;
    const uint ModNoRepeat = 0x4000;
    const int WM_HOTKEY = 0x0312;

    [DllImport("user32.dll")] static extern bool RegisterHotKey(IntPtr hwnd, int id, uint modifiers, uint key);
    [DllImport("user32.dll")] static extern bool UnregisterHotKey(IntPtr hwnd, int id);
    [DllImport("user32.dll")] static extern void keybd_event(byte key, byte scan, uint flags, UIntPtr extra);

    readonly App app;
    readonly System.Collections.Generic.Dictionary<int, (uint Modifiers, Keys Key)> registered = new();

    public HotkeyWindow(App app)
    {
        this.app = app;
        CreateHandle(new CreateParams());
    }

    readonly System.Collections.Generic.Dictionary<int, (uint Modifiers, Keys Key)> paused = new();
    bool suspended;

    /// <summary>
    /// Alt+E i Alt+R zdjęte, gdy na wierzchu jest pulpit zdalny (AnyDesk do innego sklepu): skrót zarejestrowany
    /// w Windows łapie klawisz, zanim dostanie go AnyDesk, a schowek AnyDesk przenosi, więc makro skopiowane dla
    /// innego sklepu ruszało na tym komputerze (4.12.2026). Zdjęty skrót idzie prosto do okna zdalnego.
    /// </summary>
    public void Suspend(bool value)
    {
        if (suspended == value)
            return;
        suspended = value;
        foreach (var id in new[] { AltE, AltR })
        {
            if (value)
            {
                if (registered.TryGetValue(id, out var entry))
                {
                    paused[id] = entry;
                    Unregister(id);
                }
            }
            else if (paused.TryGetValue(id, out var entry))
            {
                paused.Remove(id);
                Register(id, entry.Modifiers, entry.Key);
            }
        }
    }

    public void Register(int id, uint modifiers, Keys key)
    {
        if (suspended && (id == AltE || id == AltR))
        {
            paused[id] = (modifiers, key);
            return;
        }
        if (registered.ContainsKey(id))
            return;
        if (RegisterHotKey(Handle, id, modifiers | ModNoRepeat, (uint)key))
            registered[id] = (modifiers, key);
    }

    public void Unregister(int id)
    {
        if (registered.Remove(id))
            UnregisterHotKey(Handle, id);
    }

    /// <summary>
    /// Skrót nie dla nas: oddajemy klawisz programowi, w którym go naciśnięto. Alt jest jeszcze wciśnięty, więc sam
    /// klawisz litery daje u niego Alt+litera. Na ten czas skrót jest wyrejestrowany, żeby nie wrócił do nas.
    /// </summary>
    public void PassThrough(int id, Keys key)
    {
        if (!registered.TryGetValue(id, out var entry))
            return;
        Unregister(id);
        keybd_event((byte)key, 0, 0, UIntPtr.Zero);
        keybd_event((byte)key, 0, 2, UIntPtr.Zero);
        var timer = new System.Windows.Forms.Timer { Interval = 50 };
        timer.Tick += (_, _) =>
        {
            timer.Stop();
            timer.Dispose();
            Register(id, entry.Modifiers, entry.Key);
        };
        timer.Start();
    }

    protected override void WndProc(ref Message message)
    {
        if (message.Msg == WM_HOTKEY)
        {
            app.OnHotkey(message.WParam.ToInt32());
            return;
        }
        base.WndProc(ref message);
    }
}

/// <summary>Okna komunikatów na wierzchu, z dowolnego wątku STA (właściciel to niewidoczne okno „zawsze na wierzchu”).</summary>
static class Dialogs
{
    [DllImport("user32.dll")] static extern IntPtr GetLastActivePopup(IntPtr hwnd);

    /// <summary>Zamyka okno pokazane z właścicielem <paramref name="owner"/> (WM_CLOSE = „OK”); false, gdy okna jeszcze nie ma.</summary>
    public static bool CloseOwned(IntPtr owner)
    {
        var popup = GetLastActivePopup(owner);
        if (popup == IntPtr.Zero || popup == owner)
            return false;
        Win.Close(popup);
        return true;
    }

    public static DialogResult Show(string text, string title, MessageBoxButtons buttons, MessageBoxIcon icon, MessageBoxDefaultButton defaultButton,
        Action<IntPtr>? shown = null)
    {
        using var owner = new Form
        {
            TopMost = true,
            ShowInTaskbar = false,
            FormBorderStyle = FormBorderStyle.None,
            StartPosition = FormStartPosition.Manual,
            Location = new Point(-32000, -32000),
            Size = new Size(1, 1)
        };
        owner.Show();
        owner.Activate();
        shown?.Invoke(owner.Handle);
        return MessageBox.Show(owner, text, title, buttons, icon, defaultButton);
    }
}
