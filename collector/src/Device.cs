using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using Microsoft.Win32;

namespace Intermanage.Collector
{
    /// <summary>
    /// Dźwięki i wibracja programu (Menu → Ustawienia kolektora): głośność, osobne dźwięki „nie znaleziono” i błędu,
    /// żeby w hałasie w alejce było słychać, co się stało, bez patrzenia na ekran. Dźwięki to krótkie tony składane
    /// w pamięci (WAV 8 kHz), bez plików.
    /// </summary>
    internal static class Feedback
    {
        /// <summary>Głośność 0 (bez dźwięku) .. 4 (najgłośniej); -1 = jak w systemie.</summary>
        public static int Volume
        {
            get { return Settings.Number("volume", -1); }
            set
            {
                Settings.SetNumber("volume", value);
                ApplyVolume();
            }
        }

        public static bool DistinctSounds
        {
            get { return Settings.Number("distinctSounds", 1) == 1; }
            set { Settings.SetNumber("distinctSounds", value ? 1 : 0); }
        }

        public static bool Vibrate
        {
            get { return Settings.Number("vibrate", 0) == 1; }
            set { Settings.SetNumber("vibrate", value ? 1 : 0); }
        }

        public static readonly string[] VolumeNames = new string[] { "Bez dźwięku", "Cicho", "Średnio", "Głośno", "Najgłośniej" };

        // Dźwięki w pamięci spoza GC: PlaySound z SND_ASYNC czyta je już po powrocie, a tablicę bajtów GC może w tym
        // czasie przesunąć (przypięta jest tylko na czas wywołania), co kończyło program bez komunikatu (od 1.12.3).
        private static IntPtr ok = IntPtr.Zero;
        private static IntPtr error = IntPtr.Zero;
        private static IntPtr notFound = IntPtr.Zero;
        private static int vibrator = -2;
        private static bool systemSounds;

        /// <summary>Przy starcie programu: własne dźwięki i zapamiętana głośność.</summary>
        public static void Start()
        {
            if (!Native.OnDevice)
            {
                return;
            }
            ok = Unmanaged(Tones(new int[] { 2000, 70 }));
            // Błąd: trzy krótkie niskie buczenia.
            error = Unmanaged(Tones(new int[] { 320, 120, 0, 60, 320, 120, 0, 60, 320, 160 }));
            // Nie znaleziono: dwa tony w dół, wyraźnie inny niż błąd.
            notFound = Unmanaged(Tones(new int[] { 1200, 140, 0, 40, 700, 220 }));
            ApplyVolume();
            Native.Player = new Native.SoundPlayer(Play);
        }

        public static void Play(Native.Sound sound)
        {
            IntPtr wave = sound == Native.Sound.Ok ? ok
                : sound == Native.Sound.NotFound && DistinctSounds ? notFound : error;
            if (Volume != 0 && wave != IntPtr.Zero)
            {
                if (systemSounds)
                {
                    Native.SystemBeep(sound);
                }
                else
                {
                    try
                    {
                        PlaySound(wave, IntPtr.Zero, SndAsync | SndMemory | SndNoDefault);
                    }
                    catch (Exception failure)
                    {
                        // Kolektor bez PlaySound z pamięci: dźwięki systemu, ale dalej według głośności z ustawień
                        // (dawniej wyłączały program z dźwięków i grały mimo „Bez dźwięku”).
                        Log.Write("Dźwięki programu wyłączone: " + failure.Message);
                        systemSounds = true;
                        Native.SystemBeep(sound);
                    }
                }
            }
            if (Vibrate && sound != Native.Sound.Ok)
            {
                Buzz(sound == Native.Sound.NotFound ? 400 : 250);
            }
        }

        /// <summary>Czy kolektor ma wibrację (diodę NLED z wibracją).</summary>
        public static bool CanVibrate
        {
            get { return Vibrator() >= 0; }
        }

        public static void Buzz(int milliseconds)
        {
            int number = Vibrator();
            if (number < 0)
            {
                return;
            }
            Thread thread = new Thread(delegate()
            {
                try
                {
                    SetLed(number, 1);
                    Thread.Sleep(milliseconds);
                    SetLed(number, 0);
                }
                catch (Exception)
                {
                }
            });
            thread.IsBackground = true;
            thread.Start();
        }

        private static void ApplyVolume()
        {
            int level = Volume;
            if (!Native.OnDevice || level < 0)
            {
                return;
            }
            try
            {
                uint one = (uint)(0xFFFF * level / 4);
                waveOutSetVolume(IntPtr.Zero, one | (one << 16));
            }
            catch (Exception)
            {
            }
        }

        /// <summary>Numer diody z wibracją (cykl -1 to wibracja w Windows CE) albo -1.</summary>
        private static int Vibrator()
        {
            if (vibrator != -2)
            {
                return vibrator;
            }
            vibrator = -1;
            if (!Native.OnDevice)
            {
                return vibrator;
            }
            try
            {
                uint[] count = new uint[1];
                if (!NLedGetDeviceInfo(0, count))
                {
                    return vibrator;
                }
                for (uint i = 0; i < count[0]; i++)
                {
                    int[] info = new int[7];
                    info[0] = (int)i;
                    if (NLedGetDeviceInfo(1, info) && info[1] == -1)
                    {
                        vibrator = (int)i;
                        break;
                    }
                }
            }
            catch (Exception)
            {
                vibrator = -1;
            }
            return vibrator;
        }

        private static void SetLed(int number, int state)
        {
            int[] settings = new int[7];
            settings[0] = number;
            settings[1] = state;
            NLedSetDevice(2, settings);
        }

        /// <summary>Kopia dźwięku w pamięci niezarządzanej, na cały czas działania programu (nigdy nie zwalniana).</summary>
        private static IntPtr Unmanaged(byte[] wave)
        {
            IntPtr memory = Marshal.AllocHGlobal(wave.Length);
            Marshal.Copy(wave, 0, memory, wave.Length);
            return memory;
        }

        /// <summary>WAV 8 kHz, 8 bitów: pary częstotliwość (0 = cisza) i czas w ms.</summary>
        private static byte[] Tones(int[] parts)
        {
            const int Rate = 8000;
            MemoryStream samples = new MemoryStream();
            for (int i = 0; i + 1 < parts.Length; i += 2)
            {
                int frequency = parts[i];
                int count = Rate * parts[i + 1] / 1000;
                for (int n = 0; n < count; n++)
                {
                    // Prostokąt jest głośniejszy niż sinus na małym głośniku; łagodne wejście i wyjście bez trzasków.
                    int edge = Math.Min(Math.Min(n, count - n), 80);
                    int amplitude = frequency == 0 ? 0 : 100 * edge / 80;
                    bool high = frequency > 0 && (n * frequency * 2 / Rate) % 2 == 0;
                    samples.WriteByte((byte)(128 + (high ? amplitude : -amplitude)));
                }
            }
            byte[] data = samples.ToArray();
            MemoryStream wave = new MemoryStream();
            BinaryWriter writer = new BinaryWriter(wave);
            writer.Write(Encoding.ASCII.GetBytes("RIFF"));
            writer.Write(36 + data.Length);
            writer.Write(Encoding.ASCII.GetBytes("WAVEfmt "));
            writer.Write(16);
            writer.Write((short)1);
            writer.Write((short)1);
            writer.Write(Rate);
            writer.Write(Rate);
            writer.Write((short)1);
            writer.Write((short)8);
            writer.Write(Encoding.ASCII.GetBytes("data"));
            writer.Write(data.Length);
            writer.Write(data);
            writer.Flush();
            return wave.ToArray();
        }

        private const int SndAsync = 0x0001;
        private const int SndNoDefault = 0x0002;
        private const int SndMemory = 0x0004;

        [DllImport("coredll.dll", EntryPoint = "PlaySoundW")]
        private static extern bool PlaySound(IntPtr sound, IntPtr module, int flags);

        [DllImport("coredll.dll")]
        private static extern int waveOutSetVolume(IntPtr device, uint volume);

        [DllImport("coredll.dll")]
        private static extern bool NLedGetDeviceInfo(int id, uint[] info);

        [DllImport("coredll.dll")]
        private static extern bool NLedGetDeviceInfo(int id, int[] info);

        [DllImport("coredll.dll")]
        private static extern bool NLedSetDevice(int id, int[] info);
    }

    /// <summary>
    /// Podświetlenie ekranu (Menu → Ustawienia kolektora): po jakim czasie bez dotyku gaśnie na baterii i jasność.
    /// Windows CE trzyma to w rejestrze (HKCU\ControlPanel\Backlight) i czyta po zdarzeniu „BackLightChangeEvent”.
    /// Nazwy wartości jasności różnią się między urządzeniami, więc program pisze te, które kolektor już ma, a ich
    /// listę zapisuje w dzienniku (do sprawdzenia po wysłaniu dziennika).
    /// </summary>
    internal static class Backlight
    {
        private const string Key = @"ControlPanel\Backlight";

        /// <summary>Czasy podświetlenia na baterii w sekundach; 0 = zawsze włączone.</summary>
        public static readonly int[] Timeouts = new int[] { 10, 30, 60, 120, 300, 0 };

        public static readonly string[] TimeoutNames = new string[] { "10 s", "30 s", "1 min", "2 min", "5 min", "Zawsze" };

        /// <summary>Jasność w procentach: niska, średnia, wysoka.</summary>
        public static readonly int[] Levels = new int[] { 20, 60, 100 };

        public static readonly string[] LevelNames = new string[] { "Niska", "Średnia", "Wysoka" };

        /// <summary>Znane nazwy wartości jasności (na baterii); pierwsza istniejąca w rejestrze jest zmieniana.</summary>
        private static readonly string[] BrightnessNames = new string[] { "Brightness", "BattBacklightLevel",
            "BacklightIntensity", "BatteryBrightness" };

        /// <summary>Obecny czas na baterii (sekundy, 0 = zawsze) albo -1, gdy nieznany.</summary>
        public static int Timeout
        {
            get
            {
                using (RegistryKey key = Open(false))
                {
                    object value = key == null ? null : key.GetValue("BatteryTimeout");
                    object use = key == null ? null : key.GetValue("UseBattery");
                    if (use is int && (int)use == 0)
                    {
                        return 0;
                    }
                    return value is int ? (int)value : -1;
                }
            }
        }

        public static void SetTimeout(int seconds)
        {
            using (RegistryKey key = Open(true))
            {
                if (key == null)
                {
                    return;
                }
                if (seconds > 0)
                {
                    key.SetValue("BatteryTimeout", seconds);
                    key.SetValue("UseBattery", 1);
                }
                else
                {
                    key.SetValue("UseBattery", 0);
                }
            }
            Changed();
            Log.Write("Podświetlenie na baterii: " + (seconds > 0 ? seconds + " s" : "zawsze"));
        }

        /// <summary>Obecna jasność w procentach (najbliższa z poziomów) albo -1.</summary>
        public static int Brightness
        {
            get
            {
                using (RegistryKey key = Open(false))
                {
                    string name = BrightnessName(key);
                    object value = name == null ? null : key.GetValue(name);
                    return value is int ? (int)value : -1;
                }
            }
        }

        /// <summary>Fałsz, gdy kolektor nie ma żadnej znanej wartości jasności.</summary>
        public static bool SetBrightness(int percent)
        {
            using (RegistryKey key = Open(true))
            {
                string name = BrightnessName(key);
                if (name == null)
                {
                    return false;
                }
                object current = key.GetValue(name);
                // Część urządzeń ma poziomy 0-10 zamiast procentów: zostaje ta sama skala.
                int max = MaxOf(key, name, current);
                int value = Math.Max(1, max * percent / 100);
                key.SetValue(name, value);
                if (name == "Brightness" && key.GetValue("ACBrightness") != null)
                {
                    key.SetValue("ACBrightness", value);
                }
                Log.Write("Jasność " + name + ": " + current + " → " + value + " (skala do " + max + ")");
            }
            Changed();
            return true;
        }

        /// <summary>Wartości podświetlenia z rejestru do dziennika (po wysłaniu wiadomo, czego używa ten kolektor).</summary>
        public static void Describe()
        {
            try
            {
                using (RegistryKey key = Open(false))
                {
                    if (key == null)
                    {
                        Log.Write("Podświetlenie: brak klucza " + Key);
                        return;
                    }
                    StringBuilder text = new StringBuilder("Podświetlenie w rejestrze:");
                    foreach (string name in key.GetValueNames())
                    {
                        text.Append(' ').Append(name).Append('=').Append(key.GetValue(name));
                    }
                    Log.Write(text.ToString());
                }
            }
            catch (Exception error)
            {
                Log.Write("Podświetlenie: " + error.Message);
            }
        }

        private static string BrightnessName(RegistryKey key)
        {
            if (key == null)
            {
                return null;
            }
            foreach (string name in BrightnessNames)
            {
                if (key.GetValue(name) is int)
                {
                    return name;
                }
            }
            return null;
        }

        private static int MaxOf(RegistryKey key, string name, object current)
        {
            object max = key.GetValue(name + "Max") ?? key.GetValue("MaxBrightness");
            if (max is int && (int)max > 0)
            {
                return (int)max;
            }
            return current is int && (int)current <= 10 ? 10 : 100;
        }

        private static RegistryKey Open(bool write)
        {
            if (!Native.OnDevice)
            {
                return null;
            }
            try
            {
                return write ? Registry.CurrentUser.CreateSubKey(Key) : Registry.CurrentUser.OpenSubKey(Key);
            }
            catch (Exception)
            {
                return null;
            }
        }

        private static void Changed()
        {
            IntPtr change = CreateEvent(IntPtr.Zero, false, false, "BackLightChangeEvent");
            if (change != IntPtr.Zero)
            {
                EventModify(change, 3);
                CloseHandle(change);
            }
        }

        [DllImport("coredll.dll", CharSet = CharSet.Unicode)]
        private static extern IntPtr CreateEvent(IntPtr attributes, bool manual, bool initial, string name);

        /// <summary>SetEvent w Windows CE to EventModify(…, EVENT_SET = 3).</summary>
        [DllImport("coredll.dll")]
        private static extern bool EventModify(IntPtr handle, int action);

        [DllImport("coredll.dll")]
        private static extern bool CloseHandle(IntPtr handle);
    }
}
