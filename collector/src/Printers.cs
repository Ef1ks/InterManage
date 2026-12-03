using System;
using System.Collections.Generic;
using System.IO;
using System.Text;

namespace Intermanage.Collector
{
    internal sealed class Printer
    {
        public string Name = "";
        public string Mac = "";
        public string Model = "";
        public string Pin = "";

        /// <summary>Nie ma jej na liście sklepu (wybrana skanem z adresem spoza Intermanage).</summary>
        public bool Unlisted;

        /// <summary>
        /// Przesunięcie wydruku zapisane w drukarce, w punktach: ^LS i ^LT. Na obróconej cenówce (^POI) ujemne ^LS
        /// przesuwa ją w lewo, a dodatnie ^LT w górę.
        /// Znane po połączeniu (OffsetsRead); OffsetsChanged = zmienione na kolektorze, jeszcze nie zapisane w drukarce.
        /// </summary>
        public int Shift;
        public int Top;
        public int Dpi = 203;
        public bool OffsetsRead;
        public bool OffsetsChanged;
        /// <summary>
        /// Czcionka ceny (LabelFont) wysłana do drukarki od uruchomienia programu. Raz na uruchomienie, a nie raz na
        /// zawsze: drukarka po przywróceniu ustawień fabrycznych traci pliki, a wysłanie trwa ułamek sekundy.
        /// </summary>
        public bool FontSent;
        /// <summary>Drukarka ma plik naszej czcionki ceny (sprawdzone ^HW).</summary>
        public bool FontReady;
        /// <summary>Drukarka ma czcionkę ceny wysłaną przez eMEA (E:IMP000.TTF); ma pierwszeństwo przed naszą.</summary>
        public bool EmeaFontReady;

        /// <summary>Czcionka ceny tej drukarki: eMEA, nasza, a bez żadnej czcionka 0.</summary>
        public PriceFont PriceFont
        {
            get
            {
                if (!LabelZpl.UseOwnFont)
                {
                    return PriceFont.Printer;
                }
                return EmeaFontReady ? PriceFont.Emea : FontReady ? PriceFont.Own : PriceFont.Printer;
            }
        }
    }

    /// <summary>
    /// Drukarki Bluetooth sklepu z Intermanage (drukarki.txt obok programu, w tym samym układzie co odpowiedź serwera),
    /// więc wybór drukarki działa też z dala od podstawki. Wybrana drukarka jest w ustawieniach.
    /// </summary>
    internal static class Printers
    {
        private static readonly object Gate = new object();
        private static List<Printer> list = new List<Printer>();
        private static string version = "";

        private static string FileName
        {
            get { return Path.Combine(Settings.Folder, "drukarki.txt"); }
        }

        public static string Version
        {
            get { lock (Gate) { return version; } }
        }

        public static List<Printer> List
        {
            get { lock (Gate) { return new List<Printer>(list); } }
        }

        public static void Load()
        {
            try
            {
                Apply(Pairs.Load(FileName));
            }
            catch (IOException error)
            {
                Log.Write("Drukarki: " + error.Message);
            }
        }

        /// <summary>Pobiera listę z serwera (na podstawce, gdy zmieniła się jej wersja) i zapisuje ją u siebie.</summary>
        public static void Download()
        {
            Dictionary<string, string> answer = Http.Text("GET", "/api/collector/printers", null);
            Dictionary<string, string> kept = new Dictionary<string, string>();
            foreach (KeyValuePair<string, string> entry in answer)
            {
                if (entry.Key == "printers" || entry.Key == "count" || entry.Key.StartsWith("printer."))
                {
                    kept[entry.Key] = entry.Value;
                }
            }
            if (Pairs.Get(kept, "printers").Length == 0)
            {
                throw new HttpException(0, "Niezrozumiała lista drukarek");
            }
            Pairs.Save(FileName, kept);
            Apply(kept);
        }

        /// <summary>Wybrana drukarka: z listy sklepu, a spoza niej tylko z adresem z ustawień; brak = null.</summary>
        public static Printer Chosen
        {
            get
            {
                string mac = Settings.PrinterMac;
                if (mac.Length == 0)
                {
                    return null;
                }
                Printer known = Find(mac);
                if (known != null)
                {
                    return known;
                }
                Printer other = new Printer();
                other.Mac = mac;
                other.Name = Settings.PrinterName.Length > 0 ? Settings.PrinterName : "Drukarka spoza listy";
                other.Unlisted = true;
                return other;
            }
        }

        /// <summary>Wybrana drukarka naklejek z przeceną (lista sklepu albo adres z ustawień); brak = null.</summary>
        public static Printer StickerChosen
        {
            get
            {
                string mac = Settings.StickerPrinterMac;
                if (mac.Length == 0)
                {
                    return null;
                }
                Printer known = Find(mac);
                if (known != null)
                {
                    return known;
                }
                Printer other = new Printer();
                other.Mac = mac;
                other.Name = Settings.StickerPrinterName.Length > 0 ? Settings.StickerPrinterName : "Drukarka spoza listy";
                other.Unlisted = true;
                return other;
            }
        }

        /// <summary>
        /// Naklejka z przeceną (ZPL w Windows-1250, StickerZpl) na drukarce naklejek. Jak eMEA: samo połączenie
        /// Bluetooth i wysłanie, bez przesunięć cenówki (^LS, ^LT) i jej czcionki. Pokrywa i papier sprawdzane, gdy
        /// drukarka odpowiada na pytania o stan; po wysłaniu czeka na odpowiedź albo pół sekundy, żeby rozłączenie nie
        /// ucięło danych.
        /// </summary>
        public static string PrintSticker(Printer printer, byte[] zpl, string code)
        {
            StickerJob job = new StickerJob();
            job.Printer = printer;
            job.Zpl = zpl;
            job.Code = code;
            return WithLink(printer, new LinkJob(job.Run));
        }

        private sealed class StickerJob
        {
            public Printer Printer;
            public byte[] Zpl;
            public string Code;

            public string Run(BluetoothLink link, string[] state)
            {
                if (state[0] == "open")
                {
                    throw new BluetoothException("Pokrywa drukarki naklejek jest otwarta.", 0);
                }
                if (state[1] == "out")
                {
                    throw new BluetoothException("W drukarce naklejek nie ma etykiet.", 0);
                }
                link.Send(Zpl);
                Log.Write("Naklejka " + Code + " na " + BluetoothLink.Bar(Printer.Mac));
                return "Wydrukowano naklejkę na: " + Printer.Name + ".";
            }
        }

        // Połączenie trzymane między wydrukami (od 1.11.5): łączenie Bluetooth trwa najdłużej z całego wydruku, więc
        // kolejne cenówki i naklejki idą tym samym połączeniem. Zamyka się po KeepLinkMs bez wydruku, żeby drukarka
        // była wolna dla innego kolektora, i przed sprawdzeniem drukarki, kalibracją i testem ceny.
        private static readonly object LinkGate = new object();
        private static BluetoothLink kept;
        private static string keptMac = "";
        /// <summary>Trzymane połączenie dostało już ustawienie orientacji przed pierwszą cenówką (OrientationPrime).</summary>
        private static bool keptPrimed;

        /// <summary>
        /// Format bez pól (nic nie drukuje), który ustawia obrót o 180° przed pierwszą cenówką połączenia. Pierwsza
        /// cenówka po włączeniu drukarki wychodziła w górę i w lewo (zgłoszone 3.12.2026), czyli o podwojone przesunięcie
        /// ^LS/^LT: drukarka po starcie ma orientację normalną i przy pierwszej etykiecie liczy przesunięcie jeszcze w niej,
        /// mimo ^POI w samej cenówce. Od 1.12.4, przyczyna niepotwierdzona.
        /// </summary>
        private const string OrientationPrime = "^XA^POI^MMT^XZ";
        private static int lastUse;
        private static System.Threading.Timer idleTimer;
        private const int KeepLinkMs = 45000;
        /// <summary>Stan sprawdzany przed każdym wydrukiem, jednym pytaniem: pokrywa i papier.</summary>
        private static readonly string[] StateVars = { "head.latch", "media.status" };

        private delegate string LinkJob(BluetoothLink link, string[] state);

        /// <summary>
        /// Wydruk połączeniem trzymanym dla tej drukarki albo nowym. Pytanie o stan sprawdza też, czy trzymane połączenie
        /// żyje (drukarka mogła się wyłączyć): bez odpowiedzi albo z błędem gniazda łączy jeszcze raz od nowa.
        /// </summary>
        private static string WithLink(Printer printer, LinkJob job)
        {
            lock (LinkGate)
            {
                bool retried = false;
                while (true)
                {
                    bool reused = kept != null && keptMac == printer.Mac;
                    if (!reused)
                    {
                        CloseKept();
                        kept = BluetoothLink.Connect(printer.Mac, printer.Pin);
                        keptMac = printer.Mac;
                        keptPrimed = false;
                    }
                    try
                    {
                        string[] state = kept.GetVars(StateVars);
                        if (state == null)
                        {
                            if (reused)
                            {
                                DropKept();
                                continue;
                            }
                            // Drukarka, która nie odpowiada na pytania o stan (nie Zebra): drukujemy bez sprawdzenia.
                            state = new string[StateVars.Length];
                            for (int i = 0; i < state.Length; i++)
                            {
                                state[i] = "";
                            }
                        }
                        string result = job(kept, state);
                        Touch();
                        return result;
                    }
                    catch (BluetoothException)
                    {
                        // Pokrywa otwarta, brak etykiet: połączenie jest dobre, zostaje na kolejną próbę.
                        Touch();
                        throw;
                    }
                    catch (System.Net.Sockets.SocketException error)
                    {
                        DropKept();
                        if (reused && !retried)
                        {
                            retried = true;
                            continue;
                        }
                        throw new BluetoothException("Połączenie z drukarką zostało przerwane (błąd " + error.ErrorCode
                            + ").", error.ErrorCode);
                    }
                    catch
                    {
                        DropKept();
                        throw;
                    }
                }
            }
        }

        private static void Touch()
        {
            lastUse = Environment.TickCount;
            if (idleTimer == null)
            {
                idleTimer = new System.Threading.Timer(new System.Threading.TimerCallback(OnIdle), null, KeepLinkMs,
                    System.Threading.Timeout.Infinite);
            }
            else
            {
                idleTimer.Change(KeepLinkMs, System.Threading.Timeout.Infinite);
            }
        }

        private static void OnIdle(object unused)
        {
            lock (LinkGate)
            {
                if (kept != null && Environment.TickCount - lastUse >= KeepLinkMs - 500)
                {
                    CloseKept();
                }
            }
        }

        /// <summary>Zwalnia drukarkę (np. przed sprawdzeniem, kalibracją, testem ceny, które łączą się same).</summary>
        public static void ReleaseLink()
        {
            lock (LinkGate)
            {
                CloseKept();
            }
        }

        /// <summary>
        /// Zamyka trzymane połączenie. Najpierw pytanie do drukarki: odpowiedź przychodzi po przyjęciu wysłanej etykiety,
        /// więc rozłączenie nie utnie danych.
        /// </summary>
        private static void CloseKept()
        {
            if (kept == null)
            {
                return;
            }
            try
            {
                kept.GetVar("device.friendly_name");
            }
            catch (System.Net.Sockets.SocketException)
            {
                // Połączenie już nie żyje.
            }
            DropKept();
        }

        private static void DropKept()
        {
            if (kept == null)
            {
                return;
            }
            try
            {
                kept.Dispose();
            }
            catch (System.Net.Sockets.SocketException)
            {
            }
            catch (ObjectDisposedException)
            {
            }
            kept = null;
            keptMac = "";
        }

        public static Printer Find(string mac)
        {
            foreach (Printer printer in List)
            {
                if (printer.Mac == mac)
                {
                    return printer;
                }
            }
            return null;
        }

        /// <summary>
        /// Adres Bluetooth w zeskanowanym kodzie (sam adres, z dwukropkami albo kreskami, albo w dłuższym tekście z kodu
        /// QR na wydruku drukarki). Najpierw adres drukarki z listy sklepu; pusty tekst, gdy kodu nie da się odczytać.
        /// </summary>
        public static string MacIn(string code)
        {
            string plain = code.Replace(":", "").Replace("-", "").ToUpper();
            List<string> found = new List<string>();
            int run = 0;
            for (int i = 0; i <= plain.Length; i++)
            {
                bool hex = i < plain.Length && ((plain[i] >= '0' && plain[i] <= '9') || (plain[i] >= 'A' && plain[i] <= 'F'));
                if (hex)
                {
                    run++;
                    continue;
                }
                if (run == 12)
                {
                    string candidate = plain.Substring(i - 12, 12);
                    // Sam numer z cyfr (EAN-12, numer seryjny) nie jest adresem, chyba że to drukarka z listy.
                    if (candidate != "000000000000" && (!Catalog.IsDigits(candidate) || Find(candidate) != null))
                    {
                        found.Add(candidate);
                    }
                }
                run = 0;
            }
            foreach (string candidate in found)
            {
                if (Find(candidate) != null)
                {
                    return candidate;
                }
            }
            return found.Count > 0 ? found[0] : "";
        }

        /// <summary>
        /// Łączy z drukarką i czyta jej stan (nazwa, języki, bateria, papier, głowica). Wywoływane w tle; wyjątek
        /// BluetoothException opisuje, dlaczego się nie udało.
        /// </summary>
        public static string Check(Printer printer)
        {
            ReleaseLink();
            int started = Environment.TickCount;
            using (BluetoothLink link = BluetoothLink.Connect(printer.Mac, printer.Pin))
            {
                int connected = Environment.TickCount - started;
                string name = link.GetVar("device.friendly_name");
                string languages = link.GetVar("device.languages");
                string battery = link.GetVar("power.percent_full");
                string media = link.GetVar("media.status");
                string head = link.GetVar("head.latch");
                ReadOffsets(link, printer);
                Log.Write("Drukarka " + BluetoothLink.Bar(printer.Mac) + ": połączono w " + connected + " ms, " + name
                    + ", " + languages + ", bateria " + battery + ", papier " + media + ", głowica " + head);
                StringBuilder text = new StringBuilder();
                text.Append("Połączono w ").Append((connected + 500) / 1000).Append(" s.\n");
                if (name.Length == 0 && languages.Length == 0)
                {
                    text.Append("Drukarka nie odpowiada na pytania o stan (może to nie jest drukarka Zebra).");
                    return text.ToString();
                }
                if (name.Length > 0)
                {
                    text.Append("Nazwa: ").Append(name).Append('\n');
                }
                if (languages.Length > 0)
                {
                    text.Append("Języki: ").Append(languages).Append('\n');
                }
                if (battery.Length > 0)
                {
                    text.Append("Bateria: ").Append(battery).Append("%\n");
                }
                if (media.Length > 0)
                {
                    text.Append("Papier: ").Append(media == "ok" ? "jest" : media == "out" ? "BRAK PAPIERU" : media)
                        .Append('\n');
                }
                if (head.Length > 0)
                {
                    text.Append("Pokrywa: ").Append(head == "ok" ? "zamknięta" : head == "open" ? "OTWARTA" : head)
                        .Append('\n');
                }
                text.Append(MediaReport(link));
                string awake = KeepAwake(link);
                if (awake.Length > 0)
                {
                    text.Append(awake).Append('\n');
                }
                return text.ToString().TrimEnd('\n');
            }
        }

        /// <summary>
        /// Drukuje cenówkę (w tle). Przed wydrukiem sprawdza papier i pokrywę, po nim czeka na odpowiedź drukarki, żeby
        /// rozłączenie nie ucięło danych. Wyjątek BluetoothException: brak połączenia albo drukarka nie jest gotowa.
        /// </summary>
        public static string Print(Printer printer, PriceLabel label)
        {
            LabelJob job = new LabelJob();
            job.Printer = printer;
            job.Label = label;
            return WithLink(printer, new LinkJob(job.Run));
        }

        private sealed class LabelJob
        {
            public Printer Printer;
            public PriceLabel Label;

            public string Run(BluetoothLink link, string[] state)
            {
                return PrintLabel(link, state, Printer, Label);
            }
        }

        /// <summary>
        /// Cenówka trzymanym połączeniem. Ustawienia drukarki (przesunięcie, rozdzielczość, czcionka ceny) czyta tylko przy
        /// pierwszym wydruku po uruchomieniu; przed każdym tylko pokrywa i papier (state). Po wysłaniu nie czeka: na
        /// przyjęcie etykiety czeka zamknięcie połączenia (CloseKept).
        /// </summary>
        private static string PrintLabel(BluetoothLink link, string[] state, Printer printer, PriceLabel label)
        {
            {
                if (!printer.OffsetsRead)
                {
                    ReadOffsets(link, printer);
                    KeepAwake(link);
                }
                if (printer.OffsetsChanged)
                {
                    // Zapis w drukarce (^JUS), więc działa też z innych kolektorów i po wyłączeniu drukarki.
                    link.Send("^XA^LS" + printer.Shift + "^LT" + printer.Top + "^JUS^XZ");
                    link.GetVar("device.friendly_name");
                    printer.OffsetsChanged = false;
                    Log.Write("Drukarka " + BluetoothLink.Bar(printer.Mac) + ": przesunięcie ^LS" + printer.Shift
                        + " ^LT" + printer.Top);
                }
                if (state[0] == "open")
                {
                    throw new BluetoothException("Pokrywa drukarki jest otwarta.", 0);
                }
                if (state[1] == "out")
                {
                    throw new BluetoothException("W drukarce nie ma etykiet.", 0);
                }
                // Rozdzielczość z pierwszego połączenia (ReadOffsets), nie pytana przy każdej cenówce.
                int dpi = printer.Dpi > 0 ? printer.Dpi : 203;
                // Czcionka ceny (od 1.11.4): przy pierwszym wydruku po uruchomieniu sprawdzenie plików drukarki. Impact
                // z eMEA, gdy go ma, inaczej nasza (wysłana, gdy jej brak, ~DU jak eMEA), a bez obu czcionka 0.
                if (LabelZpl.UseOwnFont && !printer.FontSent)
                {
                    PrepareFont(link, printer);
                }
                if (!keptPrimed)
                {
                    link.Send(OrientationPrime);
                    keptPrimed = true;
                }
                string zpl = LabelZpl.Build(label, dpi, printer.PriceFont);
                link.Send(Encoding.UTF8.GetBytes(zpl));
                Log.Write("Cenówka " + label.Ean + " na " + BluetoothLink.Bar(printer.Mac) + ", " + dpi + " dpi");
                return "Wydrukowano cenówkę na: " + printer.Name + " (" + dpi + " dpi).";
            }
        }

        /// <summary>
        /// Czcionka ceny w pamięci drukarki: sprawdzenie listą plików (^HW), a bez pliku wysłanie (~DU) i sprawdzenie
        /// jeszcze raz. Raz na uruchomienie programu; plik, którego drukarka nie przyjęła, daje cenę czcionką 0.
        /// </summary>
        private static void PrepareFont(BluetoothLink link, Printer printer)
        {
            string directory = link.Query(LabelFont.AllFiles, "free");
            printer.EmeaFontReady = LabelFont.ListedEmea(directory);
            printer.FontReady = LabelFont.Listed(directory);
            if (!printer.EmeaFontReady)
            {
                // Czcionka eMEA (jak przycisk „Wyślij do drukarki czcionkę ceny” w eMEA); drukarka zapisuje ją chwilę,
                // więc lista plików po wysłaniu czeka dłużej.
                Log.Write("Wysyłam czcionkę ceny eMEA na " + BluetoothLink.Bar(printer.Mac));
                link.Send(LabelFont.DownloadEmea());
                directory = link.Query(LabelFont.AllFiles, "free", FontStoreWait);
                printer.EmeaFontReady = LabelFont.ListedEmea(directory);
                printer.FontReady = LabelFont.Listed(directory);
            }
            if (!printer.EmeaFontReady && !printer.FontReady)
            {
                // Drukarka nie przyjęła czcionki eMEA (np. brak miejsca): zapasowo nasza, mała.
                link.Send(LabelFont.Download());
                directory = link.Query(LabelFont.AllFiles, "free", FontStoreWait);
                printer.FontReady = LabelFont.Listed(directory);
            }
            printer.FontSent = true;
            Log.Write("Czcionka ceny na " + BluetoothLink.Bar(printer.Mac) + ": " + FontName(printer.PriceFont)
                + ". Lista plików: " + OneLine(directory));
        }

        /// <summary>Czekanie na listę plików po wysłaniu czcionki (ms).</summary>
        private const int FontStoreWait = 30000;

        public static string FontName(PriceFont font)
        {
            return font == PriceFont.Emea ? "Impact z eMEA" : font == PriceFont.Own ? "Intermanage" : "czcionka drukarki";
        }

        /// <summary>Domyślne położenie cenówki w mm: ustawione na QLn w sklepie (3 mm w lewo i 3 mm w górę).</summary>
        public const decimal DefaultLeftMm = 3m;
        public const decimal DefaultUpMm = 3m;

        /// <summary>
        /// Ustawia domyślne położenie (zapis w drukarce przy najbliższym wydruku). Przy obróconej cenówce (^POI)
        /// ujemne ^LS przesuwa ją w lewo, a dodatnie ^LT w górę.
        /// </summary>
        public static void DefaultOffsets(Printer printer)
        {
            printer.Shift = -(int)decimal.Round(DefaultLeftMm * printer.Dpi / 25.4m, 0);
            printer.Top = (int)decimal.Round(DefaultUpMm * printer.Dpi / 25.4m, 0);
            printer.OffsetsChanged = true;
        }

        /// <summary>
        /// Po ilu sekundach bez pracy drukarka może się sama wyłączyć. Fabrycznie QLn wyłącza się po minucie, co przy
        /// pracy kolektorem jest za krótko; godzina chroni jeszcze baterię, gdy drukarka zostanie włączona na noc.
        /// </summary>
        public const int AwakeSeconds = 3600;

        /// <summary>
        /// Wydłuża czas do samowyłączenia drukarki (power.inactivity_timeout), gdy jest krótszy niż AwakeSeconds; 0 =
        /// nie wyłącza się wcale i tak zostaje. Drukarka zapamiętuje ustawienie. Zwraca opis do ekranu drukarki.
        /// </summary>
        private static string KeepAwake(BluetoothLink link)
        {
            int seconds;
            try
            {
                seconds = int.Parse(link.GetVar("power.inactivity_timeout"));
            }
            catch (FormatException)
            {
                return "";
            }
            if (seconds > 0 && seconds < AwakeSeconds)
            {
                link.Send("! U1 setvar \"power.inactivity_timeout\" \"" + AwakeSeconds + "\"\r\n");
                Log.Write("Drukarka: samowyłączenie po " + seconds + " s zmienione na " + AwakeSeconds + " s");
                return "Wyłączała się po " + Minutes(seconds) + " bez pracy, teraz po " + Minutes(AwakeSeconds) + ".";
            }
            return seconds == 0 ? "Nie wyłącza się sama." : "Wyłącza się po " + Minutes(seconds) + " bez pracy.";
        }

        private static string Minutes(int seconds)
        {
            return seconds < 60 ? seconds + " s" : seconds / 60 + " min";
        }

        /// <summary>Przesunięcie wydruku i rozdzielczość z drukarki (zpl.left_position, zpl.label_top).</summary>
        private static void ReadOffsets(BluetoothLink link, Printer printer)
        {
            try
            {
                printer.Dpi = int.Parse(link.GetVar("head.resolution.in_dpi"));
            }
            catch (FormatException)
            {
                printer.Dpi = 203;
            }
            try
            {
                printer.Shift = int.Parse(link.GetVar("zpl.left_position"));
                printer.Top = int.Parse(link.GetVar("zpl.label_top"));
                printer.OffsetsRead = true;
                printer.OffsetsChanged = false;
                // Drukarka bez ustawionego położenia dostaje domyślne; zapisze się w niej przy najbliższym wydruku.
                if (printer.Shift == 0 && printer.Top == 0)
                {
                    DefaultOffsets(printer);
                }
            }
            catch (FormatException)
            {
                printer.OffsetsRead = false;
            }
        }

        /// <summary>
        /// Ustawienia papieru, od których zależy, gdzie drukarka zaczyna i kończy etykietę: rodzaj papieru, czujnik,
        /// długość etykiety i przesunięcie początku (w punktach, 8 na mm przy 203 dpi).
        /// </summary>
        private static string MediaReport(BluetoothLink link)
        {
            string type = link.GetVar("ezpl.media_type");
            string sense = link.GetVar("media.sense_mode");
            string length = link.GetVar("zpl.label_length");
            string top = link.GetVar("zpl.label_top");
            string mode = link.GetVar("media.printmode");
            Log.Write("Papier: typ " + type + ", czujnik " + sense + ", długość " + length + ", początek " + top
                + ", tryb " + mode);
            StringBuilder text = new StringBuilder();
            if (type.Length > 0)
            {
                text.Append("Papier: ").Append(type == "web" ? "etykiety z przerwą" : type == "continuous" ? "CIĄGŁY"
                    : type == "mark" ? "ZE ZNACZNIKIEM" : type).Append('\n');
            }
            if (sense.Length > 0)
            {
                text.Append("Czujnik: ").Append(sense).Append('\n');
            }
            if (length.Length > 0)
            {
                text.Append("Długość etykiety: ").Append(length).Append(" pkt\n");
            }
            if (top.Length > 0 && top != "0" && top != "000")
            {
                text.Append("Przesunięcie początku: ").Append(top).Append(" pkt\n");
            }
            return text.ToString();
        }

        /// <summary>
        /// Ustawia rodzaj etykiet i mierzy je (~JC): przerwa między etykietami (czujnik przerwy, ^MNY) albo czarny
        /// znacznik na spodzie rolki (czujnik znacznika, ^MNM). Początek wydruku bez przesunięcia, odrywanie, a etykiety
        /// drukarka szuka najwyżej na 80 mm (^ML), żeby przy złym czujniku nie przewinęła pół rolki.
        /// </summary>
        /// <summary>
        /// Test ceny (od 1.11.3): usuwa stare pliki czcionki ceny, wysyła ją od nowa jak eMEA (~DU), sprawdza listę plików
        /// i drukuje etykietę z czterema sposobami druku ceny (LabelZpl.PriceTest) oraz dwie cenówki próbne.
        /// </summary>
        public static string PriceTest(Printer printer)
        {
            ReleaseLink();
            using (BluetoothLink link = BluetoothLink.Connect(printer.Mac, printer.Pin))
            {
                string before = link.Query(LabelFont.AllFiles, "free");
                link.Send(LabelFont.Delete);
                link.GetVar("device.friendly_name");
                link.Send(LabelFont.Download());
                link.GetVar("device.friendly_name");
                if (!LabelFont.ListedEmea(before))
                {
                    link.Send(LabelFont.DownloadEmea());
                }
                string after = link.Query(LabelFont.AllFiles, "free", FontStoreWait);
                printer.FontReady = LabelFont.Listed(after);
                printer.EmeaFontReady = LabelFont.ListedEmea(after);
                printer.FontSent = true;
                int dpi;
                try
                {
                    dpi = int.Parse(link.GetVar("head.resolution.in_dpi"));
                }
                catch (FormatException)
                {
                    dpi = 203;
                }
                link.Send(Encoding.UTF8.GetBytes(LabelZpl.PriceTest(dpi, printer.PriceFont)));
                link.GetVar("device.friendly_name");
                Log.Write("Test ceny na " + BluetoothLink.Bar(printer.Mac) + ". Pliki przed: " + OneLine(before)
                    + " Po wysłaniu: " + OneLine(after));
                return "Pierwsza etykieta: które numery 1-4 mają cenę 5.99? Potem dwie cenówki próbne (5.99 i 1234.99): "
                    + "czy nic na siebie nie wchodzi i czy są polskie litery.\n\nCena na cenówkach: "
                    + FontName(printer.PriceFont) + "\nPliki przed: " + Files(before) + "\nPo wysłaniu: " + Files(after);
            }
        }

        private static string OneLine(string text)
        {
            return text.Replace((char)13, (char)32).Replace((char)10, (char)32).Trim();
        }

        /// <summary>Same pliki z odpowiedzi ^HW (wiersze z „E:”), krótko na ekran.</summary>
        private static string Files(string listing)
        {
            StringBuilder files = new StringBuilder();
            foreach (string line in listing.Replace((char)13, (char)10).Split((char)10))
            {
                string text = line.Trim();
                if (text.ToUpper().IndexOf("E:") >= 0 && text.IndexOf("DIR") < 0)
                {
                    files.Append(files.Length > 0 ? ", " : "").Append(text.TrimStart('*', ' '));
                }
            }
            return files.Length == 0 ? (listing.Trim().Length == 0 ? "brak odpowiedzi" : "brak plików") : files.ToString();
        }

        public static string Calibrate(Printer printer, bool blackMark)
        {
            ReleaseLink();
            using (BluetoothLink link = BluetoothLink.Connect(printer.Mac, printer.Pin))
            {
                if (link.GetVar("head.latch") == "open")
                {
                    throw new BluetoothException("Pokrywa drukarki jest otwarta.", 0);
                }
                int dpi;
                try
                {
                    dpi = int.Parse(link.GetVar("head.resolution.in_dpi"));
                }
                catch (FormatException)
                {
                    dpi = 203;
                }
                int maxLength = (int)(80m * dpi / 25.4m);
                link.Send("! U1 setvar \"media.type\" \"label\"\r\n");
                link.Send("! U1 setvar \"media.sense_mode\" \"" + (blackMark ? "bar" : "gap") + "\"\r\n");
                link.Send("! U1 setvar \"media.printmode\" \"tear off\"\r\n");
                // Przesunięcie wydruku (^LS, ^LT) zostaje: ustawia się je osobno.
                link.Send("^XA" + (blackMark ? "^MNM" : "^MNY") + "^MMT^ML" + maxLength + "^JUS^XZ");
                link.GetVar("device.friendly_name");
                link.Send("~JC");
                // Pomiar trwa kilka sekund; odpowiedź przychodzi po nim.
                System.Threading.Thread.Sleep(8000);
                string length = link.GetVar("zpl.label_length");
                Log.Write("Kalibracja " + BluetoothLink.Bar(printer.Mac) + (blackMark ? " (znacznik)" : " (przerwa)")
                    + ": długość " + length);
                return "Czujnik: " + (blackMark ? "czarny znacznik" : "przerwa między etykietami") + ".\n"
                    + "Zmierzona długość" + (length.Length > 0 ? ": " + length + " pkt" : ": brak") + " (etykieta 37,5 mm "
                    + "to ok. " + (int)(37.5m * dpi / 25.4m) + " pkt).\n" + MediaReport(link).TrimEnd('\n');
            }
        }

        private static void Apply(Dictionary<string, string> values)
        {
            List<Printer> loaded = new List<Printer>();
            int count;
            try
            {
                count = int.Parse(Pairs.Get(values, "count"));
            }
            catch (FormatException)
            {
                count = 0;
            }
            for (int i = 1; i <= count; i++)
            {
                string prefix = "printer." + i + ".";
                Printer printer = new Printer();
                printer.Mac = Pairs.Get(values, prefix + "mac");
                printer.Name = Pairs.Get(values, prefix + "name");
                printer.Model = Pairs.Get(values, prefix + "model");
                printer.Pin = Pairs.Get(values, prefix + "pin");
                if (printer.Mac.Length == 12)
                {
                    loaded.Add(printer);
                }
            }
            lock (Gate)
            {
                list = loaded;
                version = Pairs.Get(values, "printers");
            }
        }
    }
}
