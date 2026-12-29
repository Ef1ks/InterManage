using System;
using System.Collections.Generic;
using System.IO;
using System.Text;

namespace Intermanage.Collector
{
    /// <summary>
    /// Ustawienia obok programu (ustawienia.txt). Klucz kolektora daje sam odczyt kartoteki jednego sklepu i da się go
    /// wyłączyć w Intermanage, więc leży zwykłym tekstem.
    /// </summary>
    internal static class Settings
    {
        private const string DefaultServer = "https://retilo.app";
        /// <summary>Adres produkcji do 1.13.x: od 1.14.0 kolektor sam przechodzi na retilo.app.</summary>
        private const string OldServer = "https://intermanage.pl";
        private static Dictionary<string, string> values = new Dictionary<string, string>();

        /// <summary>
        /// Folder ustawień i danych: nad folderem wersji (program z instalatora) albo folder samego programu.
        /// </summary>
        public static string Folder
        {
            get
            {
                string folder = Versions.ExeFolder;
                return Versions.IsVersion(Path.GetFileName(folder)) ? Path.GetDirectoryName(folder) : folder;
            }
        }

        private static string FileName
        {
            get { return Path.Combine(Folder, "ustawienia.txt"); }
        }

        public static string Server
        {
            get
            {
                string server = Value("server", DefaultServer).TrimEnd('/');
                if (server == OldServer)
                {
                    // Zapamiętane adresy IP należały do starej domeny, więc zaczynamy od nowa z DNS.
                    server = DefaultServer;
                    values["server"] = server;
                    values["addresses"] = "";
                    Save();
                }
                return server;
            }
        }

        public static string Key
        {
            get { return Value("key", ""); }
        }

        /// <summary>Adresy IP, pod którymi ostatnio odpowiadał serwer (na czas, gdy DNS na podstawce nie działa).</summary>
        public static string Addresses
        {
            get { return Value("addresses", ""); }
            set
            {
                if (Value("addresses", "") != value)
                {
                    values["addresses"] = value;
                    Save();
                }
            }
        }

        public static bool Paired
        {
            get { return Key.Length > 0; }
        }

        public static string StoreNumber
        {
            get { return Value("store", ""); }
        }

        public static string CollectorName
        {
            get { return Value("name", ""); }
        }

        /// <summary>Adres Bluetooth drukarki wybranej na tym kolektorze (bez dwukropków) albo pusty tekst.</summary>
        public static string PrinterMac
        {
            get { return Value("printer", ""); }
        }

        /// <summary>Nazwa wybranej drukarki z chwili wyboru (dla drukarki spoza listy sklepu).</summary>
        public static string PrinterName
        {
            get { return Value("printerName", ""); }
        }

        /// <summary>
        /// Protokół „1 na skan” (od 1.8.3): każdy skan dopisuje 1 bez okna ilości, a ponowny skan tego samego artykułu
        /// otwiera poprawkę jego ilości. Zapamiętany na kolektorze, przełącznik w lewym dolnym rogu protokołu.
        /// </summary>
        /// <summary>Zapamiętane ustawienia naklejki z Druku cenówek (od 1.12.0, StickerPreset); pusty tekst = brak.</summary>
        public static string StickerPreset
        {
            get { return Value("stickerPreset", ""); }
            set
            {
                values["stickerPreset"] = value;
                Save();
            }
        }

        public static bool OnePerScan
        {
            get { return Value("onePerScan", "0") == "1"; }
            set
            {
                values["onePerScan"] = value ? "1" : "0";
                Save();
            }
        }

        /// <summary>
        /// Drukarka naklejek z przeceną (od 1.10.0): druga drukarka, osobna od drukarki cenówek, jak „drukarka
        /// dodatkowa” w eMEA. Adres bez dwukropków albo pusty tekst.
        /// </summary>
        public static string StickerPrinterMac
        {
            get { return Value("stickerPrinter", ""); }
        }

        public static string StickerPrinterName
        {
            get { return Value("stickerPrinterName", ""); }
        }

        public static void ChooseStickerPrinter(string mac, string name)
        {
            values["stickerPrinter"] = mac;
            values["stickerPrinterName"] = name;
            Save();
        }

        public static void ChoosePrinter(string mac, string name)
        {
            values["printer"] = mac;
            values["printerName"] = name;
            Save();
        }

        /// <summary>
        /// Noce, w które kolektor łączy się z serwerem także od 22:00 do 5:00 (od 1.15.0): „RRRRMMDD-RRRRMMDD” z
        /// /status, noc z datą D zaczyna się D o 22:00; pusty tekst = w nocy tylko to, co zleci człowiek.
        /// </summary>
        public static string NightSync
        {
            get { return Value("nightSync", ""); }
            set
            {
                string next = value == null ? "" : value;
                if (Value("nightSync", "") == next)
                {
                    return;
                }
                values["nightSync"] = next;
                Save();
            }
        }

        /// <summary>
        /// Tryb inwentaryzacji (od 1.20.0): na ekranie są tylko listy do liczenia, a zwykłe wracają po wyłączeniu.
        /// Zapamiętany na kolektorze, przełącznik w Menu i w Ustawieniach.
        /// </summary>
        public static bool InventoryMode
        {
            get { return Value("inventoryMode", "0") == "1"; }
            set
            {
                values["inventoryMode"] = value ? "1" : "0";
                Save();
            }
        }

        /// <summary>Trwająca inwentura sklepu z /status: „48 nazwa”; pusty tekst = nikt jeszcze nie wpisał numeru.</summary>
        public static string Inventory
        {
            get { return Value("inventory", ""); }
            set
            {
                string next = value == null ? "" : value;
                if (Value("inventory", "") != next)
                {
                    values["inventory"] = next;
                    Save();
                }
            }
        }

        /// <summary>Wersja listy sklepów do MM; inna w /status = lista do pobrania.</summary>
        public static string TransferVersion { get { return Value("transferVersion", ""); } }

        /// <summary>Sklepy, na które można zrobić MM (od 1.22.0): z tym samym NIP-em, z ostatniej wymiany z serwerem.</summary>
        public static List<TransferStore> TransferStores
        {
            get
            {
                List<TransferStore> stores = new List<TransferStore>();
                foreach (string text in Value("transferStores", "").Split('|'))
                {
                    int space = text.IndexOf(' ');
                    if (space > 0)
                    {
                        stores.Add(new TransferStore(text.Substring(0, space), text.Substring(space + 1)));
                    }
                }
                return stores;
            }
        }

        /// <summary>Odpowiedź /transfer-stores: tstores, count, store.N.number|name.</summary>
        public static void SetTransferStores(string version, Dictionary<string, string> answer)
        {
            StringBuilder text = new StringBuilder();
            for (int i = 1; answer != null && Pairs.Get(answer, "store." + i + ".number").Length > 0; i++)
            {
                text.Append(i == 1 ? "" : "|").Append(Pairs.Get(answer, "store." + i + ".number")).Append(' ')
                    .Append(Pairs.Get(answer, "store." + i + ".name").Replace('|', ' '));
            }
            values["transferVersion"] = version;
            values["transferStores"] = text.ToString();
            Save();
        }

        /// <summary>Sam numer trwającej inwentury albo pusty tekst.</summary>
        public static string InventoryNumber
        {
            get
            {
                string text = Inventory;
                int space = text.IndexOf(' ');
                return space < 0 ? text : text.Substring(0, space);
            }
        }

        /// <summary>Wielkość tekstu (od 1.11.0): 0 zwykła, 1 duża, 2 największa; działa po ponownym uruchomieniu.</summary>
        public static int TextSize
        {
            get { return Math.Max(0, Math.Min(2, Number("textSize", 0))); }
            set { SetNumber("textSize", value); }
        }

        /// <summary>Liczba z ustawień; brak albo zły zapis = wartość domyślna.</summary>
        public static int Number(string key, int fallback)
        {
            string value = Pairs.Get(values, key);
            try
            {
                return value.Length == 0 ? fallback : int.Parse(value);
            }
            catch (FormatException)
            {
                return fallback;
            }
        }

        public static void SetNumber(string key, int value)
        {
            values[key] = value.ToString();
            Save();
        }

        public static void Load()
        {
            values = Pairs.Load(FileName);
        }

        public static void Pair(string key, string store, string name)
        {
            values["key"] = key;
            values["store"] = store;
            values["name"] = name;
            Save();
        }

        /// <summary>Klucz przestał działać (kolektor usunięty w Intermanage): potrzebny nowy kod.</summary>
        public static void Unpair()
        {
            values.Remove("key");
            Save();
        }

        /// <summary>Wersja programu startowego podmienionego przez sam program (<see cref="LauncherUpdate"/>), 0 = z instalatora.</summary>
        public static int LauncherRevision
        {
            get
            {
                int revision;
                try
                {
                    revision = int.Parse(Value("launcher", "0"));
                }
                catch (FormatException)
                {
                    revision = 0;
                }
                return revision;
            }
            set
            {
                values["launcher"] = value.ToString();
                Save();
            }
        }

        private static string Value(string key, string fallback)
        {
            string value = Pairs.Get(values, key);
            return value.Length == 0 ? fallback : value;
        }

        private static void Save()
        {
            Pairs.Save(FileName, values);
        }
    }

    /// <summary>Dziennik obok programu (dziennik.txt), żeby dało się sprawdzić przyczynę błędu; do 64 KB.</summary>
    internal static class Log
    {
        private const int MaxBytes = 64 * 1024;
        private static readonly object Gate = new object();

        /// <summary>Cały dziennik (do wysłania na serwer); brak pliku = pusty tekst.</summary>
        public static string ReadAll()
        {
            lock (Gate)
            {
                string file = Path.Combine(Settings.Folder, "dziennik.txt");
                if (!File.Exists(file))
                {
                    return "";
                }
                using (StreamReader reader = new StreamReader(file, Encoding.UTF8))
                {
                    return reader.ReadToEnd();
                }
            }
        }

        public static void Write(string text)
        {
            lock (Gate)
            {
                try
                {
                    string file = Path.Combine(Settings.Folder, "dziennik.txt");
                    bool append = File.Exists(file) && new FileInfo(file).Length < MaxBytes;
                    using (StreamWriter writer = new StreamWriter(file, append, Encoding.UTF8))
                    {
                        writer.WriteLine(DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss") + " " + text);
                    }
                }
                catch (IOException)
                {
                    // Bez dziennika program działa dalej.
                }
            }
        }
    }
}
