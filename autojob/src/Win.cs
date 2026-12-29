using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;

namespace Intermanage.AutoJob;

/// <summary>
/// Okna Windows jak w AutoHotkey: WinGetList z SetTitleMatchMode 2 (fragment tytułu, z rozróżnianiem wielkości liter,
/// tylko widoczne okna, kolejność od wierzchu), ahk_exe, ahk_class, ahk_id, ahk_pid; aktywowanie, zamykanie, tekst kontrolek.
/// </summary>
static class Win
{
    delegate bool EnumProc(IntPtr hwnd, IntPtr param);

    [DllImport("user32.dll")] static extern bool EnumWindows(EnumProc callback, IntPtr param);
    [DllImport("user32.dll")] static extern bool EnumChildWindows(IntPtr parent, EnumProc callback, IntPtr param);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetWindowText(IntPtr hwnd, StringBuilder text, int max);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetClassName(IntPtr hwnd, StringBuilder text, int max);
    [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr hwnd);
    [DllImport("user32.dll")] static extern bool IsWindow(IntPtr hwnd);
    [DllImport("user32.dll")] static extern bool IsIconic(IntPtr hwnd);
    [DllImport("user32.dll")] static extern bool ShowWindow(IntPtr hwnd, int command);
    [DllImport("user32.dll")] static extern bool ShowWindowAsync(IntPtr hwnd, int command);
    [DllImport("user32.dll")] static extern bool IsHungAppWindow(IntPtr hwnd);
    [DllImport("user32.dll")] static extern bool SetForegroundWindow(IntPtr hwnd);
    [DllImport("user32.dll")] static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr hwnd, out uint processId);
    [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr hwnd, IntPtr processId);
    [DllImport("kernel32.dll")] static extern uint GetCurrentThreadId();
    [DllImport("user32.dll")] static extern bool AttachThreadInput(uint attach, uint attachTo, bool doAttach);
    [DllImport("user32.dll")] static extern IntPtr SetFocus(IntPtr hwnd);
    [DllImport("user32.dll")] static extern bool SetWindowPos(IntPtr hwnd, IntPtr after, int x, int y, int cx, int cy, uint flags);
    [DllImport("user32.dll")] static extern IntPtr GetWindow(IntPtr hwnd, uint command);
    [DllImport("user32.dll")] static extern void SwitchToThisWindow(IntPtr hwnd, bool altTab);
    [DllImport("user32.dll")] static extern void keybd_event(byte vk, byte scan, uint flags, UIntPtr extra);
    [DllImport("user32.dll")] static extern bool PostMessage(IntPtr hwnd, uint msg, IntPtr wParam, IntPtr lParam);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    static extern IntPtr SendMessageTimeout(IntPtr hwnd, uint msg, IntPtr wParam, StringBuilder lParam, uint flags, uint timeout, out IntPtr result);
    [DllImport("user32.dll")]
    static extern IntPtr SendMessageTimeout(IntPtr hwnd, uint msg, IntPtr wParam, IntPtr lParam, uint flags, uint timeout, out IntPtr result);
    [DllImport("user32.dll")] static extern bool GetCursorPos(out Point point);
    [DllImport("user32.dll")] static extern IntPtr WindowFromPoint(Point point);
    [DllImport("user32.dll")] static extern IntPtr GetAncestor(IntPtr hwnd, uint flags);
    [DllImport("kernel32.dll")] static extern IntPtr OpenProcess(uint access, bool inherit, uint pid);
    [DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr handle);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)] static extern bool QueryFullProcessImageName(IntPtr process, uint flags, StringBuilder name, ref uint size);

    [StructLayout(LayoutKind.Sequential)]
    struct Point { public int X; public int Y; }

    const int SW_MINIMIZE = 6;
    const int SW_RESTORE = 9;
    const uint WM_CLOSE = 0x0010;
    const uint WM_SETTEXT = 0x000C;
    const uint WM_GETTEXT = 0x000D;
    const uint WM_GETTEXTLENGTH = 0x000E;
    const uint BM_CLICK = 0x00F5;
    const uint SMTO_ABORTIFHUNG = 2;
    const uint WM_NULL = 0;
    const uint SWP_NOSIZE = 0x0001, SWP_NOMOVE = 0x0002, SWP_ASYNCWINDOWPOS = 0x4000;
    const uint GW_OWNER = 4;
    const uint GA_ROOT = 2;
    const uint PROCESS_QUERY_LIMITED_INFORMATION = 0x1000;
    const byte VK_MENU = 0x12;
    const uint KEYEVENTF_KEYUP = 0x0002;

    public const string AcrobatClass = "AcrobatSDIWindow";
    public const string SumatraClass = "SUMATRA_PDF_FRAME";

    /// <summary>Okno SumatraPDF (skróty inne niż w Acrobacie: zapis Ctrl+S, puste okno ma tytuł „SumatraPDF”).</summary>
    public static bool IsSumatra(IntPtr hwnd) => string.Equals(ClassName(hwnd), SumatraClass, StringComparison.OrdinalIgnoreCase);

    /// <summary>Widoczne okna pasujące do opisu, od wierzchu (jak WinGetList).</summary>
    public static List<IntPtr> List(string title)
    {
        var filter = Filter.Parse(title);
        var found = new List<IntPtr>();
        EnumWindows((hwnd, _) =>
        {
            if (IsWindowVisible(hwnd) && filter.Matches(hwnd))
                found.Add(hwnd);
            return true;
        }, IntPtr.Zero);
        // Komunikaty nowego okna Mercalys są ramką w jego stronie; na wierzchu, więc idą pierwsze.
        if (filter.MayBeDialog())
            found.InsertRange(0, UiDialog.Open().Where(filter.Matches));
        return found;
    }

    /// <summary>Pierwsze pasujące okno albo zero (WinExist).</summary>
    /// <summary>Ile razy dłużej czekamy na okna (powolny komputer, #SLOW w makrze); 1 = zwykły komputer.</summary>
    public static volatile int Slow = 1;

    public static IntPtr Find(string title)
    {
        var list = List(title);
        return list.Count > 0 ? list[0] : IntPtr.Zero;
    }

    /// <summary>Okno istnieje i jest widoczne (AutoHotkey bez DetectHiddenWindows nie widzi schowanych).</summary>
    public static bool Exists(IntPtr hwnd) => UiDialog.Is(hwnd) ? UiDialog.IsOpen(hwnd) : hwnd != IntPtr.Zero && IsWindow(hwnd) && IsWindowVisible(hwnd);

    /// <summary>WinWait: czeka na okno; zero po limicie.</summary>
    public static IntPtr Wait(string title, int timeoutMs, Action<int>? pause = null)
    {
        var deadline = Environment.TickCount + timeoutMs * Slow;
        while (true)
        {
            var hwnd = Find(title);
            if (hwnd != IntPtr.Zero)
                return hwnd;
            if (Environment.TickCount - deadline >= 0)
                return IntPtr.Zero;
            (pause ?? Thread.Sleep)(100);
        }
    }

    /// <summary>WinWaitClose: true, gdy okno zniknęło w limicie.</summary>
    public static bool WaitClose(IntPtr hwnd, int timeoutMs, Action<int>? pause = null)
    {
        var deadline = Environment.TickCount + timeoutMs * Slow;
        while (Exists(hwnd))
        {
            if (Environment.TickCount - deadline >= 0)
                return false;
            (pause ?? Thread.Sleep)(100);
        }
        return true;
    }

    public static string Title(IntPtr hwnd)
    {
        if (UiDialog.Is(hwnd))
            return UiDialog.Title;
        var text = new StringBuilder(1024);
        GetWindowText(hwnd, text, text.Capacity);
        return text.ToString();
    }

    public static string ClassName(IntPtr hwnd)
    {
        if (UiDialog.Is(hwnd))
            return UiDialog.ClassName;
        var text = new StringBuilder(256);
        GetClassName(hwnd, text, text.Capacity);
        return text.ToString();
    }

    public static uint Pid(IntPtr hwnd)
    {
        GetWindowThreadProcessId(UiDialog.Window(hwnd), out var pid);
        return pid;
    }

    public static string ProcessName(IntPtr hwnd)
    {
        var path = ProcessPath(hwnd);
        if (path != "")
            return System.IO.Path.GetFileName(path);
        try
        {
            using var process = Process.GetProcessById((int)Pid(hwnd));
            return process.ProcessName + ".exe";
        }
        catch
        {
            return "";
        }
    }

    /// <summary>Pełna ścieżka programu okna (WinGetProcessPath); bez otwierania procesu z prawami do czytania pamięci.</summary>
    public static string ProcessPath(IntPtr hwnd)
    {
        var handle = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, Pid(hwnd));
        if (handle == IntPtr.Zero)
            return "";
        try
        {
            var name = new StringBuilder(1024);
            var size = (uint)name.Capacity;
            return QueryFullProcessImageName(handle, 0, name, ref size) ? name.ToString() : "";
        }
        finally
        {
            CloseHandle(handle);
        }
    }

    public static bool Visible(IntPtr hwnd) => IsWindowVisible(UiDialog.Window(hwnd));

    /// <summary>Wszystkie kontrolki okna (także zagnieżdżone), jak WinGetControlsHwnd.</summary>
    public static List<IntPtr> Children(IntPtr parent)
    {
        var found = new List<IntPtr>();
        if (UiDialog.Is(parent))
            return found;
        EnumChildWindows(parent, (hwnd, _) =>
        {
            found.Add(hwnd);
            return true;
        }, IntPtr.Zero);
        return found;
    }

    /// <summary>Kontrolka po ClassNN z AutoHotkey, np. Edit1 = pierwsza kontrolka klasy Edit.</summary>
    public static IntPtr Control(IntPtr window, string classNN)
    {
        var digits = classNN.Length;
        while (digits > 0 && char.IsDigit(classNN[digits - 1]))
            digits--;
        var className = classNN.Substring(0, digits);
        var number = digits < classNN.Length ? int.Parse(classNN.Substring(digits)) : 1;
        foreach (var child in Children(window))
        {
            if (ClassName(child) == className && --number == 0)
                return child;
        }
        return IntPtr.Zero;
    }

    /// <summary>Tekst okna albo kontrolki z innego programu (WM_GETTEXT; GetWindowText nie czyta pól innych procesów).</summary>
    public static string ControlText(IntPtr hwnd)
    {
        if (SendMessageTimeout(hwnd, WM_GETTEXTLENGTH, IntPtr.Zero, IntPtr.Zero, SMTO_ABORTIFHUNG, 2000, out var length) == IntPtr.Zero)
            return "";
        var text = new StringBuilder(Math.Max(16, length.ToInt32() + 2));
        SendMessageTimeout(hwnd, WM_GETTEXT, new IntPtr(text.Capacity), text, SMTO_ABORTIFHUNG, 2000, out _);
        return text.ToString();
    }

    /// <summary>WinGetText: tekst widocznych kontrolek okna, każdy w osobnej linii.</summary>
    public static string WindowText(IntPtr hwnd)
    {
        var text = new StringBuilder();
        foreach (var child in Children(hwnd))
        {
            if (!IsWindowVisible(child))
                continue;
            var piece = ControlText(child);
            if (piece != "")
                text.Append(piece).Append('\n');
        }
        return text.ToString();
    }

    /// <summary>ControlClick po tekście przycisku (np. "&amp;Nie"); false, gdy takiego przycisku nie ma.</summary>
    public static bool ClickButton(IntPtr window, string label)
    {
        foreach (var child in Children(window))
        {
            if (IsWindowVisible(child) && ControlText(child) == label)
            {
                PostMessage(child, BM_CLICK, IntPtr.Zero, IntPtr.Zero);
                return true;
            }
        }
        return false;
    }

    /// <summary>Klik w przycisk komunikatem do kontrolki, bez czekania (przycisk może otworzyć okno modalne).</summary>
    public static void PressButton(IntPtr button) => PostMessage(button, BM_CLICK, IntPtr.Zero, IntPtr.Zero);

    /// <summary>Wpisuje tekst wprost w pole innego programu (WM_SETTEXT).</summary>
    public static void SetControlText(IntPtr control, string text) =>
        SendMessageTimeout(control, WM_SETTEXT, IntPtr.Zero, new StringBuilder(text), SMTO_ABORTIFHUNG, 2000, out _);

    /// <summary>Główne okno w tym punkcie ekranu.</summary>
    public static IntPtr At(int x, int y)
    {
        var hwnd = WindowFromPoint(new Point { X = x, Y = y });
        return hwnd == IntPtr.Zero ? hwnd : GetAncestor(hwnd, GA_ROOT);
    }

    /// <summary>Okno właściciela (GW_OWNER), np. PDF, do którego należy okno „Zapisz jako”.</summary>
    public static IntPtr Owner(IntPtr hwnd) => GetWindow(hwnd, GW_OWNER);

    /// <summary>Główne okno pod kursorem myszy (MouseGetPos).</summary>
    public static IntPtr UnderMouse()
    {
        if (!GetCursorPos(out var point))
            return IntPtr.Zero;
        var hwnd = WindowFromPoint(point);
        return hwnd == IntPtr.Zero ? hwnd : GetAncestor(hwnd, GA_ROOT);
    }

    public static bool IsMinimized(IntPtr hwnd) => hwnd != IntPtr.Zero && IsIconic(hwnd);

    /// <summary>Przywraca okno z paska zadań, bez aktywowania na siłę (działa też, gdy blokuje je okno dialogowe).</summary>
    public static void Restore(IntPtr hwnd) => ShowWindowAsync(hwnd, SW_RESTORE);

    public static bool IsActive(IntPtr hwnd) => GetForegroundWindow() == UiDialog.Window(hwnd);

    public static IntPtr Foreground() => GetForegroundWindow();

    static IntPtr lastRemoteCheck;
    static bool lastRemote;

    /// <summary>
    /// Okno pulpitu zdalnego (AnyDesk, Pulpit zdalny, TeamViewer, RustDesk, VNC): klawisze wciśnięte w nim są dla
    /// innego komputera, więc skróty odtwarzacza nie mogą ich łapać. Wynik zapamiętany dla ostatniego okna.
    /// </summary>
    public static bool IsRemoteDesktop(IntPtr hwnd)
    {
        if (hwnd == IntPtr.Zero)
            return false;
        if (hwnd == lastRemoteCheck)
            return lastRemote;
        var name = ProcessName(hwnd).ToLowerInvariant();
        lastRemoteCheck = hwnd;
        lastRemote = name.Contains("anydesk") || name == "retilodesk.exe" || name == "intermanagedesk.exe" || name.Contains("teamviewer") || name.Contains("rustdesk")
            || name.Contains("vnc") || name == "mstsc.exe" || name == "msrdc.exe";
        return lastRemote;
    }

    /// <summary>WinActivate i WinWaitActive: przywraca z paska zadań, stawia na wierzchu; true, gdy aktywne w limicie.</summary>
    public static bool Activate(IntPtr hwnd, int timeoutMs)
    {
        hwnd = UiDialog.Window(hwnd);
        // Zawieszone okno (Acrobat w trakcie otwierania kolejnego PDF-a) nie odbiera komunikatów, a BringWindowToTop
        // i ShowWindow czekają na nie bez końca: makro stawało razem z nim.
        var deadline = Environment.TickCount + timeoutMs * Slow;
        while (!Responds(hwnd))
        {
            // Na powolnym komputerze okno zacina się na chwilę przy każdym otwarciu, więc dostaje czas do limitu.
            if (Slow == 1 || !IsWindow(hwnd) || Environment.TickCount - deadline >= 0)
                return false;
            Thread.Sleep(100);
        }
        if (IsIconic(hwnd))
            ShowWindowAsync(hwnd, SW_RESTORE);
        var attempt = 0;
        while (true)
        {
            if (GetForegroundWindow() == hwnd)
                return true;
            if (Responds(hwnd))
                ForceForeground(hwnd, attempt++);
            else if (Slow == 1 || !IsWindow(hwnd))
                return false;
            if (Environment.TickCount - deadline >= 0)
                return GetForegroundWindow() == hwnd;
            Thread.Sleep(50);
        }
    }

    /// <summary>
    /// Windows nie pozwala programowi w tle zabrać fokusu (blokada pierwszego planu), np. gdy na wierzchu stoi okno
    /// aktualizacji agenta. Kolejne próby coraz mocniej, jak WinActivate w AutoHotkey: zwykłe przełączenie, potem
    /// wspólne wejście z wątkiem okna z fokusem, co kilka prób jeszcze puknięcie Alt (ostatnie wejście należy wtedy do
    /// nas, więc Windows zdejmuje blokadę), SwitchToThisWindow i zminimalizowanie z przywróceniem. 0.92 bez Alt
    /// i bez minimalizowania nie wyciągnęła w 10023 świeżo uruchomionego Mercalys spod okna agenta (4.12.2026).
    /// </summary>
    static void ForceForeground(IntPtr hwnd, int attempt)
    {
        if (attempt == 0)
        {
            SetForegroundWindow(hwnd);
            return;
        }
        if (attempt % 4 == 2)
        {
            keybd_event(VK_MENU, 0, 0, UIntPtr.Zero);
            keybd_event(VK_MENU, 0, KEYEVENTF_KEYUP, UIntPtr.Zero);
        }
        else if (attempt % 4 == 3)
            SwitchToThisWindow(hwnd, true);
        else if (attempt % 20 == 0)
        {
            ShowWindowAsync(hwnd, SW_MINIMIZE);
            ShowWindowAsync(hwnd, SW_RESTORE);
        }
        var foreground = GetForegroundWindow();
        var mine = GetCurrentThreadId();
        var theirs = foreground == IntPtr.Zero ? 0 : GetWindowThreadProcessId(foreground, IntPtr.Zero);
        var target = GetWindowThreadProcessId(hwnd, IntPtr.Zero);
        var attachedForeground = theirs != 0 && theirs != mine && AttachThreadInput(mine, theirs, true);
        var attachedTarget = target != 0 && target != mine && target != theirs && AttachThreadInput(mine, target, true);
        try
        {
            // Na wierzch bez czekania na okno (BringWindowToTop czekał bez końca na okno, które właśnie się zawiesiło).
            SetWindowPos(hwnd, IntPtr.Zero, 0, 0, 0, 0, SWP_NOMOVE | SWP_NOSIZE | SWP_ASYNCWINDOWPOS);
            SetForegroundWindow(hwnd);
        }
        finally
        {
            if (attachedTarget)
                AttachThreadInput(mine, target, false);
            if (attachedForeground)
                AttachThreadInput(mine, theirs, false);
        }
    }

    /// <summary>ControlFocus: fokus w kontrolce innego programu (przez wspólne wejście z jej wątkiem).</summary>
    public static bool FocusControl(IntPtr control)
    {
        var mine = GetCurrentThreadId();
        var theirs = GetWindowThreadProcessId(control, IntPtr.Zero);
        var attached = theirs != 0 && theirs != mine && AttachThreadInput(mine, theirs, true);
        try
        {
            return SetFocus(control) != IntPtr.Zero || attached;
        }
        finally
        {
            if (attached)
                AttachThreadInput(mine, theirs, false);
        }
    }

    public static void Minimize(IntPtr hwnd) => ShowWindow(hwnd, SW_MINIMIZE);

    /// <summary>Minimalizuje bez czekania na odpowiedź okna (okno innego programu może się właśnie zawiesić).</summary>
    public static void MinimizeAsync(IntPtr hwnd) => ShowWindowAsync(hwnd, SW_MINIMIZE);

    /// <summary>Okno nie odbiera komunikatów od 5 s (Windows dopisuje mu wtedy „Nie odpowiada”).</summary>
    public static bool IsHung(IntPtr hwnd) => IsWindow(hwnd) && IsHungAppWindow(hwnd);

    /// <summary>
    /// Okno odpowiada w limicie (pusty komunikat). IsHung widzi zawieszenie dopiero po 5 s, a Acrobat otwierający PDF
    /// przestaje odpowiadać od razu: ciągnięcie go wtedy na wierzch blokowało odtwarzacz razem z nim.
    /// </summary>
    public static bool Responds(IntPtr hwnd, uint timeoutMs = 1000) =>
        IsWindow(hwnd) && !IsHungAppWindow(hwnd)
        && SendMessageTimeout(hwnd, WM_NULL, IntPtr.Zero, IntPtr.Zero, SMTO_ABORTIFHUNG, timeoutMs * (uint)Slow, out _) != IntPtr.Zero;

    /// <summary>Kończy program okna (ostatnia deska ratunku, gdy okno się zawiesiło albo nie chce się zamknąć).</summary>
    public static bool KillProcess(IntPtr hwnd)
    {
        try
        {
            using var process = Process.GetProcessById((int)Pid(hwnd));
            process.Kill();
            return process.WaitForExit(5000);
        }
        catch
        {
            return false;
        }
    }

    /// <summary>WinClose: prośba o zamknięcie (WM_CLOSE), bez czekania.</summary>
    public static void Close(IntPtr hwnd)
    {
        if (UiDialog.Is(hwnd))
            UiDialog.Close(hwnd);
        else
            PostMessage(hwnd, WM_CLOSE, IntPtr.Zero, IntPtr.Zero);
    }

    sealed class Filter
    {
        string text = "";
        string? exe;
        string? className;
        IntPtr? id;
        uint? pid;

        public static Filter Parse(string title)
        {
            var filter = new Filter();
            var rest = new StringBuilder();
            var words = title.Split(' ');
            for (var i = 0; i < words.Length; i++)
            {
                var word = words[i];
                if (IsKeyword(word) && i + 1 < words.Length)
                {
                    // Jak w AutoHotkey wartość sięga do następnego ahk_…, więc klasa może mieć spację
                    // („ahk_class Internet Explorer_TridentDlgFrame”, okno komunikatu Mercalys).
                    var end = i + 1;
                    while (end + 1 < words.Length && !IsKeyword(words[end + 1]))
                        end++;
                    var value = string.Join(" ", words, i + 1, end - i).Trim();
                    var known = true;
                    switch (word.ToLowerInvariant())
                    {
                        case "ahk_exe": filter.exe = value; break;
                        case "ahk_class": filter.className = value; break;
                        case "ahk_id": filter.id = new IntPtr(ParseNumber(value)); break;
                        case "ahk_pid": filter.pid = (uint)ParseNumber(value); break;
                        default: known = false; break;
                    }
                    if (known)
                    {
                        i = end;
                        continue;
                    }
                }
                if (rest.Length > 0)
                    rest.Append(' ');
                rest.Append(word);
            }
            filter.text = rest.ToString().Trim();
            return filter;
        }

        /// <summary>Czy opis może oznaczać komunikat Mercalys (sprawdzenie bez czytania stron, bo to kosztuje).</summary>
        public bool MayBeDialog() =>
            (id.HasValue ? UiDialog.Is(id.Value) : true)
            && (className == null || ClassMatches(UiDialog.ClassName, className))
            && (text.Length == 0 ? className != null || id.HasValue : UiDialog.Title.IndexOf(text, StringComparison.Ordinal) >= 0);

        static bool IsKeyword(string word)
        {
            switch (word.ToLowerInvariant())
            {
                case "ahk_exe":
                case "ahk_class":
                case "ahk_id":
                case "ahk_pid":
                    return true;
                default:
                    return false;
            }
        }

        /// <summary>
        /// Okno PDF z makra (ahk_class AcrobatSDIWindow) to też okno SumatraPDF: Mercalys otwiera bony w programie PDF
        /// ustawionym w Windows. Porównanie tej samej nazwy klasy, bez żadnego czekania.
        /// </summary>
        static bool ClassMatches(string actual, string wanted) =>
            string.Equals(actual, wanted, StringComparison.OrdinalIgnoreCase)
            || (string.Equals(wanted, AcrobatClass, StringComparison.OrdinalIgnoreCase)
                && string.Equals(actual, SumatraClass, StringComparison.OrdinalIgnoreCase));

        static long ParseNumber(string value) =>
            value.StartsWith("0x", StringComparison.OrdinalIgnoreCase) ? Convert.ToInt64(value.Substring(2), 16) : long.Parse(value);

        public bool Matches(IntPtr hwnd)
        {
            if (id.HasValue && hwnd != id.Value)
                return false;
            if (pid.HasValue && Pid(hwnd) != pid.Value)
                return false;
            if (className != null && !ClassMatches(ClassName(hwnd), className))
                return false;
            // SetTitleMatchMode 2: fragment tytułu, wielkość liter ma znaczenie (jak w AutoHotkey).
            if (text.Length > 0 && Title(hwnd).IndexOf(text, StringComparison.Ordinal) < 0)
                return false;
            if (exe != null && !string.Equals(ProcessName(hwnd), exe, StringComparison.OrdinalIgnoreCase))
                return false;
            return true;
        }
    }

    /// <summary>Opis okna z uchwytem: "ahk_id 0x…", jak w makrach na kilku Mercalys.</summary>
    public static string IdTitle(IntPtr hwnd) => "ahk_id 0x" + hwnd.ToInt64().ToString("x");
}
