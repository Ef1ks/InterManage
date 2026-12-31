using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Threading;
using Org.BouncyCastle.Crypto.Digests;
using Org.BouncyCastle.Utilities.Zlib;

namespace Intermanage.Collector
{
    /// <summary>
    /// Pobieranie danych w tle: program sprawdza serwer po postawieniu na podstawce i co kilka minut, a na samym Wi-Fi
    /// (od 1.24.0) po wejściu w zasięg i co 15 minut. Plik pobiera tylko w nowej wersji. Nowy plik zastępuje poprzedni dopiero po sprawdzeniu
    /// skrótu, więc zdjęcie z podstawki w trakcie niczego nie psuje. Od 22:00 do 5:00 sam się nie łączy (od 1.15.0):
    /// działa tylko to, co zleci człowiek (Pobierz dane teraz, wysłanie listy), chyba że sklep włączył w Urządzeniach
    /// łączenie na tę noc (<see cref="Settings.NightSync"/>).
    /// </summary>
    internal class Sync
    {
        /// <summary>
        /// Na podstawce co tyle sprawdza serwer; od 1.16.0 podaje to serwer w /status (check, minuty), żeby kolektory
        /// rzadziej pytały bez nowej wersji programu. Bez tej wartości (starszy serwer) co 5 minut.
        /// </summary>
        private const int DefaultCheckEvery = 5 * 60 * 1000;
        private volatile int checkEvery = DefaultCheckEvery;
        private const int RetryEvery = 30 * 1000;
        /// <summary>Zaraz po postawieniu na podstawce sieć dopiero wstaje, więc ponawia częściej.</summary>
        private const int FirstRetryEvery = 8 * 1000;
        private const int FirstRetries = 2 * 60 * 1000;
        /// <summary>Próba bez żadnego postępu: zawieszona (np. po uśpieniu kolektora).</summary>
        private const int StuckAfter = 3 * 60 * 1000;
        private const int Step = 2000;
        /// <summary>Na baterii z Wi-Fi: co tyle minut od ostatniego udanego sprawdzenia, a po nieudanym co 2 minuty.</summary>
        private const int WifiCheckMinutes = 15;
        private const int WifiRetryEvery = 2 * 60 * 1000;
        /// <summary>Tyle na podstawce bez połączenia i wersja na próbie wraca do poprzedniej.</summary>
        private const int TrialLimit = 15 * 60 * 1000;
        private const int NightFrom = 22;
        private const int NightTo = 5;

        /// <summary>Zmienił się stan (Status, Percent); wołane z wątku w tle.</summary>
        public event EventHandler Changed;

        /// <summary>Gotowy nowy plik (katalog.new): właściciel zamyka stary katalog i woła Install.</summary>
        public event EventHandler Downloaded;

        /// <summary>Wersja na próbie nie łączy się z serwerem i została cofnięta: program trzeba uruchomić ponownie.</summary>
        public event EventHandler RolledBack;

        /// <summary>Klucz przestał działać: kolektor trzeba połączyć nowym kodem.</summary>
        public event EventHandler Unpaired;

        /// <summary>Lista protokołu albo promocje zostały wysłane.</summary>
        public event EventHandler ListsChanged;

        /// <summary>Przyszła nowa lista drukarek sklepu.</summary>
        public event EventHandler PrintersChanged;

        private readonly ProtocolLists protocols;
        private readonly PromoStore promos;
        private readonly AutoResetEvent wake = new AutoResetEvent(false);
        private volatile bool requested;
        private volatile bool stopping;
        private volatile string status = "";
        private volatile int percent = -1;
        private volatile string version = "";
        private volatile string readyVersion = "";
        private bool onTrial;
        private int cradleSince;
        private volatile int worker;
        private volatile int busySince;
        private volatile bool busy;
        private volatile bool failed;
        /// <summary>Zegar, a nie TickCount: ten stoi, gdy kolektor jest uśpiony.</summary>
        private DateTime succeededAt = DateTime.MinValue;

        /// <summary><see cref="Status"/> to błąd, a nie opis trwającej pracy.</summary>
        public bool Failed { get { return failed; } }

        /// <summary>Kolektor niedawno pytał serwer, więc starszych danych nie poprawi odświeżenie.</summary>
        public bool Fresh
        {
            get { return !WifiDue; }
        }

        private bool WifiDue
        {
            get { return Math.Abs((DateTime.UtcNow - succeededAt).TotalMinutes) >= WifiCheckMinutes; }
        }

        /// <summary>Opis trwającej pracy albo ostatniego błędu; pusty, gdy wszystko jest w porządku.</summary>
        public string Status { get { return status; } }

        /// <summary>Pobrana nowa wersja programu, gotowa do uruchomienia, albo pusty tekst.</summary>
        public string ReadyVersion { get { return readyVersion; } }

        /// <summary>Postęp pobierania 0-100 albo -1.</summary>
        public int Percent { get { return percent; } }

        public static string CatalogFile
        {
            get { return Path.Combine(Settings.Folder, "katalog.dat"); }
        }

        public static string NewCatalogFile
        {
            get { return Path.Combine(Settings.Folder, "katalog.new"); }
        }

        public Sync(ProtocolLists protocols, PromoStore promos)
        {
            this.protocols = protocols;
            this.promos = promos;
        }

        public void Start(string currentVersion)
        {
            version = currentVersion;
            onTrial = Updater.Managed && Versions.Read(Settings.Folder).OnTrial;
            StartWorker();
        }

        private void StartWorker()
        {
            worker++;
            busy = false;
            Thread thread = new Thread(new ThreadStart(Run));
            thread.IsBackground = true;
            thread.Priority = ThreadPriority.BelowNormal;
            thread.Start();
        }

        /// <summary>Wołane z zegara okna: zawieszoną próbę zostawia i zaczyna od nowa w nowym wątku.</summary>
        public void RestartWhenStuck()
        {
            if (busy && !stopping && Environment.TickCount - busySince > StuckAfter)
            {
                Log.Write("Pobieranie nie odpowiada, zaczynam od nowa");
                Set("", -1);
                requested = true;
                StartWorker();
            }
        }

        public void Stop()
        {
            stopping = true;
            wake.Set();
        }

        /// <summary>„Pobierz dane teraz”.</summary>
        public void Request()
        {
            requested = true;
            wake.Set();
        }

        /// <summary>Podmienia plik danych; katalog musi być zamknięty.</summary>
        public void Install(string newVersion)
        {
            if (File.Exists(CatalogFile))
            {
                File.Delete(CatalogFile);
            }
            File.Move(NewCatalogFile, CatalogFile);
            version = newVersion;
        }

        /// <summary>Połączenie ze sklepem kodem z Ustawień sklepu.</summary>
        public static void Pair(string code)
        {
            Dictionary<string, string> answer = Http.Text("POST", "/api/collector/pair", "code=" + code
                + "&device=" + Uri.EscapeDataString(DeviceName()) + "&version=" + BuildInfo.Version);
            SetClock(answer);
            string key = Pairs.Get(answer, "key");
            if (key.Length == 0)
            {
                throw new HttpException(0, "Niezrozumiała odpowiedź serwera");
            }
            Settings.Pair(key, Pairs.Get(answer, "store"), Pairs.Get(answer, "name"));
        }

        private static string DeviceName()
        {
            try
            {
                return System.Net.Dns.GetHostName();
            }
            catch (Exception)
            {
                return "kolektor";
            }
        }

        private void Run()
        {
            int me = worker;
            int nextAt = Environment.TickCount;
            int checkedAt = Environment.TickCount - RetryEvery;
            int failedAt = 0;
            bool wasOnCradle = false;
            while (!stopping && me == worker)
            {
                bool onCradle = Native.OnCradle;
                bool quiet = Quiet(DateTime.Now);
                // W ciszy nocnej czas na podstawce się nie liczy: wersja na próbie nie wraca do poprzedniej, a o 5:00
                // kolektor łączy się jak świeżo postawiony.
                if (!onCradle || !wasOnCradle || quiet)
                {
                    cradleSince = Environment.TickCount;
                }
                bool due = !quiet && onCradle && (!wasOnCradle || Environment.TickCount - nextAt >= 0);
                bool wifi = !onCradle && Settings.Paired && Adapters.WifiConnected();
                if (wifi != Network.Wifi)
                {
                    Network.Wifi = wifi;
                    Raise(Changed);
                }
                due = due || (!quiet && wifi && WifiDue
                    && (failedAt == 0 || Environment.TickCount - failedAt >= WifiRetryEvery));
                // Niewysłana lista to praca człowieka, więc ponawia się także w nocy.
                due = due || ((onCradle || wifi) && Environment.TickCount - checkedAt > RetryEvery && Outgoing);
                wasOnCradle = onCradle;
                if (Settings.Paired && (requested || due))
                {
                    bool manual = requested;
                    requested = false;
                    busySince = Environment.TickCount;
                    checkedAt = Environment.TickCount;
                    busy = true;
                    bool done = Check(manual);
                    if (me != worker)
                    {
                        return;
                    }
                    busy = false;
                    if (done)
                    {
                        succeededAt = DateTime.UtcNow;
                    }
                    failedAt = done ? 0 : Environment.TickCount | 1;
                    bool early = Environment.TickCount - cradleSince < FirstRetries;
                    // Niewysłana lista ponawia się częściej.
                    bool lists = Outgoing;
                    nextAt = Environment.TickCount
                        + (done && !lists ? checkEvery : early || done ? FirstRetryEvery : RetryEvery);
                }
                if (onTrial && onCradle && Environment.TickCount - cradleSince > TrialLimit && Updater.GiveUp())
                {
                    Log.Write("Wersja " + BuildInfo.Version + " nie łączy się z serwerem, wracam do poprzedniej");
                    onTrial = false;
                    Raise(RolledBack);
                }
                wake.WaitOne(Step, false);
            }
        }

        private bool Check(bool manual)
        {
            failed = false;
            try
            {
                if (manual)
                {
                    Set("Łączę z serwerem…", -1);
                }
                Dictionary<string, string> answer = Http.Text("GET", "/api/collector/status", null);
                SetClock(answer);
                Contacted();
                UseCheckEvery(Pairs.Get(answer, "check"));
                SendLists();
                // Serwer od 1.16.0 podaje w /status, czy daty ważności są włączone (shelf=1|0): bez osobnego pytania.
                SyncExpiry(Pairs.Get(answer, "shelf"), Pairs.Get(answer, "shelfv"));
                Settings.NightSync = Pairs.Get(answer, "night");
                Settings.Inventory = Pairs.Get(answer, "inventory");
                string stores = Pairs.Get(answer, "tstores");
                if (stores != Settings.TransferVersion)
                {
                    Settings.SetTransferStores(stores, stores.Length == 0 ? null
                        : Http.Text("GET", "/api/collector/transfer-stores", null));
                }
                string printers = Pairs.Get(answer, "printers");
                if (printers.Length > 0 && printers != Printers.Version)
                {
                    Printers.Download();
                    Raise(PrintersChanged);
                }
                // Najpierw program: dane w nowym układzie przeczyta dopiero nowa wersja.
                string program = Pairs.Get(answer, "program");
                if (readyVersion != program && Updater.Wanted(program))
                {
                    Set("Pobieram nową wersję…", 0);
                    readyVersion = Updater.Download(new Updater.Progress(ShowProgramProgress));
                }
                string latest = Pairs.Get(answer, "catalog");
                if (latest.Length > 0 && latest != version)
                {
                    Download();
                }
                Set("", -1);
                return true;
            }
            catch (HttpException error)
            {
                // Odmowa zapory (bez opisu serwera) nie kasuje klucza.
                if (error.Status == 403 && error.Message.IndexOf("sparowany") >= 0)
                {
                    Contacted();
                    Settings.Unpair();
                    Set("", -1);
                    Raise(Unpaired);
                    return false;
                }
                failed = true;
                Set(error.Message, -1);
                return false;
            }
            catch (Exception error)
            {
                Log.Write("Pobieranie: " + error);
                failed = true;
                Set(error is IOException ? "Nie udało się zapisać danych" : "Błąd pobierania: " + error.Message, -1);
                return false;
            }
        }

        private void Download()
        {
            Set("Pobieram dane…", 0);
            Http connection;
            HttpResponse response = Http.Send("GET", "/api/collector/catalog", null, out connection);
            using (connection)
            {
                string expected = response.Header("x-catalog-sha256").ToLower();
                long size = long.Parse(response.Header("x-catalog-size"));
                Sha256Digest digest = new Sha256Digest();
                long written = 0;
                try
                {
                    ZInputStream plain = new ZInputStream(response.Body);
                    byte[] buffer = new byte[16384];
                    using (FileStream output = new FileStream(NewCatalogFile, FileMode.Create, FileAccess.Write))
                    {
                        int read;
                        while (written < size && (read = plain.Read(buffer, 0, buffer.Length)) > 0)
                        {
                            output.Write(buffer, 0, read);
                            digest.BlockUpdate(buffer, 0, read);
                            written += read;
                            Native.StayAwake();
                            int now = (int)(written * 100 / size);
                            if (now != percent)
                            {
                                Set("Pobieram dane…", now);
                            }
                        }
                    }
                }
                catch (Exception error)
                {
                    throw connection.Describe(error);
                }
                byte[] hash = new byte[digest.GetDigestSize()];
                digest.DoFinal(hash, 0);
                if (written != size || Updater.Hex(hash) != expected)
                {
                    throw new HttpException(0, "Dane pobrały się z błędem, spróbuję jeszcze raz");
                }
            }
            string downloaded;
            using (Catalog check = new Catalog(NewCatalogFile))
            {
                downloaded = check.Version;
            }
            Raise(Downloaded);
            if (version != downloaded)
            {
                throw new HttpException(0, "Nie udało się podmienić danych");
            }
            Http.Text("POST", "/api/collector/synced", "version=" + downloaded);
        }

        /// <summary>Pracownik zatwierdził wysyłkę, a ona jeszcze nie doszła.</summary>
        private bool Outgoing
        {
            get
            {
                foreach (ProtocolStore list in protocols.All)
                {
                    if (list.Waiting.Length > 0)
                    {
                        return true;
                    }
                }
                return promos.Waiting.Length > 0;
            }
        }

        /// <summary>Wysyła tylko to, co pracownik zatwierdził na kolektorze (bez pytania nic nie wychodzi).</summary>
        private void SendLists()
        {
            bool changed = false;
            foreach (ProtocolStore list in protocols.All)
            {
                foreach (string file in list.Waiting)
                {
                    Set("Wysyłam listę " + list.Number + "…", -1);
                    list.Send(file);
                    changed = true;
                }
            }
            foreach (string file in promos.Waiting)
            {
                Set("Wysyłam promocje…", -1);
                promos.Send(file);
                changed = true;
            }
            if (changed)
            {
                Raise(ListsChanged);
            }
        }

        /// <summary>Co ile minut sprawdzać serwer na podstawce (1-60); pusta albo zła wartość zostawia 5 minut.</summary>
        private void UseCheckEvery(string minutes)
        {
            int value = DefaultCheckEvery;
            if (minutes.Length > 0)
            {
                try
                {
                    int parsed = int.Parse(minutes, CultureInfo.InvariantCulture);
                    if (parsed >= 1 && parsed <= 60)
                    {
                        value = parsed * 60 * 1000;
                    }
                }
                catch (FormatException)
                {
                }
                catch (OverflowException)
                {
                }
            }
            checkEvery = value;
        }

        /// <summary>Daty ważności: wysyłka akcji z sali i pobranie partii oraz obchodów. Błąd nie zatrzymuje reszty.</summary>
        private void SyncExpiry(string shelf, string version)
        {
            try
            {
                if (Expiry.SyncWithServer(shelf, version))
                {
                    Raise(ListsChanged);
                }
            }
            catch (HttpException error)
            {
                // Starszy serwer bez dat ważności (404) albo moduł wyłączony w trakcie (403).
                if (error.Status != 404 && error.Status != 403)
                {
                    throw;
                }
                Log.Write("Daty ważności: " + error.Message);
            }
        }

        private void ShowProgramProgress(int done)
        {
            Set("Pobieram nową wersję…", done);
        }

        /// <summary>Wersja łączy się z serwerem, więc da się ją zaktualizować: koniec próby.</summary>
        private void Contacted()
        {
            if (onTrial)
            {
                onTrial = false;
                Versions.Read(Settings.Folder).Confirm();
            }
        }

        /// <summary>Od 22:00 do 5:00 bez nocy włączonej w Urządzeniach: kolektor sam się nie łączy.</summary>
        private static bool Quiet(DateTime now)
        {
            if (now.Hour >= NightTo && now.Hour < NightFrom)
            {
                return false;
            }
            DateTime night = now.Hour >= NightFrom ? now.Date : now.Date.AddDays(-1);
            string allowed = Settings.NightSync;
            if (allowed.Length != 17 || allowed[8] != '-')
            {
                return true;
            }
            string day = night.ToString("yyyyMMdd", CultureInfo.InvariantCulture);
            return string.CompareOrdinal(day, allowed.Substring(0, 8)) < 0
                || string.CompareOrdinal(day, allowed.Substring(9)) > 0;
        }

        private static void SetClock(Dictionary<string, string> answer)
        {
            string time = Pairs.Get(answer, "time");
            if (time.Length != 14)
            {
                return;
            }
            DateTime server = DateTime.ParseExact(time, "yyyyMMddHHmmss", CultureInfo.InvariantCulture);
            if (Math.Abs((server - DateTime.Now).TotalSeconds) > 60)
            {
                Native.SetClock(server);
            }
        }

        private void Set(string text, int progress)
        {
            if (status == text && percent == progress)
            {
                return;
            }
            status = text;
            percent = progress;
            busySince = Environment.TickCount;
            Raise(Changed);
        }

        private void Raise(EventHandler handler)
        {
            if (handler != null)
            {
                handler(this, EventArgs.Empty);
            }
        }
    }
}
