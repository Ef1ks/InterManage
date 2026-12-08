using System;
using System.Runtime.InteropServices;

namespace Intermanage.Collector
{
    /// <summary>
    /// Wywołania Windows CE. Na zwykłym Windowsie (próby programu na komputerze) biblioteki coredll nie ma, więc każde
    /// wywołanie kończy się wtedy bez skutku.
    /// </summary>
    internal static class Native
    {
        [StructLayout(LayoutKind.Sequential)]
        private struct SystemTime
        {
            public ushort Year, Month, DayOfWeek, Day, Hour, Minute, Second, Milliseconds;
        }

        [DllImport("coredll.dll", SetLastError = true)]
        private static extern bool SetLocalTime(ref SystemTime time);

        [DllImport("coredll.dll")]
        private static extern void SystemIdleTimerReset();

        [DllImport("coredll.dll")]
        private static extern bool MessageBeep(int type);

        [DllImport("coredll.dll")]
        private static extern uint GetSystemPowerStatusEx(byte[] status, bool update);

        [DllImport("coredll.dll", CharSet = CharSet.Unicode)]
        private static extern IntPtr FindWindow(string className, string windowName);

        [DllImport("coredll.dll")]
        private static extern bool ShowWindow(IntPtr window, int command);

        [DllImport("coredll.dll")]
        private static extern bool MoveWindow(IntPtr window, int x, int y, int width, int height, bool repaint);

        [DllImport("coredll.dll")]
        private static extern bool SetForegroundWindow(IntPtr window);

        [DllImport("coredll.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern IntPtr CreateMutex(IntPtr attributes, bool owner, string name);

        [DllImport("coredll.dll")]
        private static extern bool CloseHandle(IntPtr handle);

        [DllImport("coredll.dll")]
        private static extern bool ReleaseMutex(IntPtr mutex);

        /// <summary>Blokada „jeden program naraz” trzymana przez ten program (z <c>TakeInstance</c>).</summary>
        private static IntPtr instance = IntPtr.Zero;

        [DllImport("coredll.dll")]
        private static extern bool PostMessage(IntPtr window, int message, IntPtr wide, IntPtr extra);

        [DllImport("coredll.dll")]
        private static extern bool TouchCalibrate();

        /// <summary>Tytuł okna programu: po nim znajdują je program startowy i instalator.</summary>
        public const string ProgramTitle = "retilo kolektor";

        /// <summary>Tytuł okna do 1.13.x: instalator zamyka też program sprzed zmiany nazwy.</summary>
        private const string OldProgramTitle = "Intermanage kolektor";

        private const string MutexName = "Intermanage.Collector";
        private const int AlreadyExists = 183;
        private const int CloseMessage = 0x0010;

        public static bool OnDevice
        {
            get { return Environment.OSVersion.Platform == PlatformID.WinCE; }
        }

        /// <summary>Zegar kolektora z czasu serwera (po zimnym restarcie kolektor wraca do daty fabrycznej).</summary>
        public static void SetClock(DateTime local)
        {
            if (!OnDevice)
            {
                return;
            }
            SystemTime time = new SystemTime();
            time.Year = (ushort)local.Year;
            time.Month = (ushort)local.Month;
            time.Day = (ushort)local.Day;
            time.Hour = (ushort)local.Hour;
            time.Minute = (ushort)local.Minute;
            time.Second = (ushort)local.Second;
            SetLocalTime(ref time);
        }

        /// <summary>Kolektor nie zasypia w trakcie pobierania danych.</summary>
        public static void StayAwake()
        {
            if (OnDevice)
            {
                SystemIdleTimerReset();
            }
        }

        /// <summary>Rodzaj dźwięku dla <see cref="Player"/>.</summary>
        public enum Sound { Ok, Error, NotFound }

        public delegate void SoundPlayer(Sound sound);

        /// <summary>
        /// Własne dźwięki programu (głośność, różne dźwięki, wibracja z ustawień kolektora); bez niego dźwięki systemu.
        /// Program startowy go nie ustawia.
        /// </summary>
        public static SoundPlayer Player;

        /// <summary>Zwykły dźwięk (pytanie na ekranie).</summary>
        public static void Beep()
        {
            Play(Sound.Ok, 0x20);
        }

        public static void ErrorBeep()
        {
            Play(Sound.Error, 0x10);
        }

        /// <summary>Kod, którego nie ma w kartotece: inny dźwięk niż błąd, żeby w alejce było go słychać bez ekranu.</summary>
        public static void NotFoundBeep()
        {
            Play(Sound.NotFound, 0x10);
        }

        /// <summary>Dźwięk systemu (gdy kolektor nie odtwarza dźwięków programu); głośność sprawdza wołający.</summary>
        public static void SystemBeep(Sound sound)
        {
            if (OnDevice)
            {
                MessageBeep(sound == Sound.Ok ? 0x20 : 0x10);
            }
        }

        private static void Play(Sound sound, int system)
        {
            if (!OnDevice)
            {
                return;
            }
            if (Player != null)
            {
                Player(sound);
            }
            else
            {
                MessageBeep(system);
            }
        }

        /// <summary>Zasilanie: na podstawce prawda. Na komputerze zawsze prawda.</summary>
        public static bool OnCradle
        {
            get
            {
                if (!OnDevice)
                {
                    return true;
                }
                byte[] status = new byte[24];
                // ACLineStatus: 0 bateria, 1 zasilanie, 255 nieznane (wtedy próbujemy).
                return GetSystemPowerStatusEx(status, true) == 0 || status[0] != 0;
            }
        }

        /// <summary>Bateria w procentach albo -1.</summary>
        public static int Battery
        {
            get
            {
                if (!OnDevice)
                {
                    return -1;
                }
                byte[] status = new byte[24];
                if (GetSystemPowerStatusEx(status, true) == 0 || status[2] > 100)
                {
                    return -1;
                }
                return status[2];
            }
        }

        /// <summary>Okno na cały ekran, także w miejscu schowanego paska zadań.</summary>
        public static void FillScreen(IntPtr window, int width, int height)
        {
            if (OnDevice)
            {
                MoveWindow(window, 0, 0, width, height, true);
            }
        }

        public static void ShowTaskbar(bool show)
        {
            if (!OnDevice)
            {
                return;
            }
            IntPtr bar = FindWindow("HHTaskBar", null);
            if (bar != IntPtr.Zero)
            {
                ShowWindow(bar, show ? 5 : 0);
            }
        }

        /// <summary>
        /// Systemowa kalibracja ekranu dotykowego (krzyżyki do dotknięcia rysikiem). Czeka, aż się skończy. Bez
        /// <c>TouchCalibrate</c> w systemie otwiera ustawienia rysika z Panelu sterowania. Fałsz, gdy nic się nie dało
        /// uruchomić.
        /// </summary>
        public static bool CalibrateTouch()
        {
            if (!OnDevice)
            {
                return false;
            }
            try
            {
                if (TouchCalibrate())
                {
                    return true;
                }
            }
            catch (MissingMethodException)
            {
            }
            try
            {
                System.Diagnostics.Process.Start(@"\Windows\ctlpnl.exe", "cplmain.cpl,9");
                return true;
            }
            catch (Exception)
            {
                return false;
            }
        }

        /// <summary>Zajmuje miejsce działającego programu; fałsz, gdy program już działa.</summary>
        public static bool TakeInstance()
        {
            if (!OnDevice)
            {
                return true;
            }
            IntPtr mutex = CreateMutex(IntPtr.Zero, true, MutexName);
            bool taken = Marshal.GetLastWin32Error() != AlreadyExists;
            if (taken)
            {
                instance = mutex;
            }
            else if (mutex != IntPtr.Zero)
            {
                CloseHandle(mutex);
            }
            return taken;
        }

        /// <summary>
        /// Oddaje blokadę przy zamykaniu, zanim system skończy proces: program startowy czeka na nią przy zmianie
        /// wersji (tylko 20 s w starszych instalacjach), a koniec procesu na kolektorze potrafi trwać dłużej.
        /// </summary>
        public static void ReleaseInstance()
        {
            if (instance == IntPtr.Zero)
            {
                return;
            }
            ReleaseMutex(instance);
            CloseHandle(instance);
            instance = IntPtr.Zero;
        }

        public static bool IsRunning
        {
            get
            {
                if (!OnDevice)
                {
                    return false;
                }
                IntPtr mutex = CreateMutex(IntPtr.Zero, false, MutexName);
                bool running = Marshal.GetLastWin32Error() == AlreadyExists;
                if (mutex != IntPtr.Zero)
                {
                    CloseHandle(mutex);
                }
                return running;
            }
        }

        public static void ShowWindowOf(string title)
        {
            IntPtr window = FindProgramWindow(title);
            if (window != IntPtr.Zero)
            {
                SetForegroundWindow(window);
            }
        }

        public static void CloseWindowOf(string title)
        {
            IntPtr window = FindProgramWindow(title);
            if (window != IntPtr.Zero)
            {
                PostMessage(window, CloseMessage, IntPtr.Zero, IntPtr.Zero);
            }
        }

        /// <summary>Okno o tym tytule, a dla programu kolektora także okno wersji sprzed zmiany nazwy.</summary>
        private static IntPtr FindProgramWindow(string title)
        {
            if (!OnDevice)
            {
                return IntPtr.Zero;
            }
            IntPtr window = FindWindow(null, title);
            if (window == IntPtr.Zero && title == ProgramTitle)
            {
                window = FindWindow(null, OldProgramTitle);
            }
            return window;
        }
    }
}
