using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text;

namespace Intermanage.Collector
{
    /// <summary>Otwarta partia artykułu (do strażnika dat przy wykładaniu i potwierdzania partii z bazy).</summary>
    internal class ExpiryBatch
    {
        public string Id = "";
        public string Itm8 = "";
        public DateTime Expiry;
        public decimal Quantity;
        public bool Discounted;
        /// <summary>B = dostawa z bazy, C = kolektor, W = przeglądarka.</summary>
        public string Source = "";
        public bool Confirmed;
    }

    /// <summary>Pozycja listy obchodu (partia w oknie alertu, po kolei na trasie).</summary>
    internal class RoundItem
    {
        public int Order;
        public string BatchId = "";
        public string Itm8 = "";
        public string Ean = "";
        public string Name = "";
        public string Brand = "";
        public string Location = "";
        public DateTime Expiry;
        public decimal Quantity;
        public decimal Legacy;
        /// <summary>H leży na półce, M do sprawdzenia, L prawdopodobnie zeszło.</summary>
        public string Risk = "";
        public string Score = "";
        public bool Discounted;
        public string Sold = "";
        /// <summary>Półka, na której pozycja stoi na trasie obchodu.</summary>
        public string ShelfId = "";
        /// <summary>Akcja zrobiona na kolektorze (pozycja znika z listy).</summary>
        public bool Done;
    }

    /// <summary>Regał albo paleta z mapy sklepu (kod R + 6 cyfr naklejony na regale).</summary>
    internal class MapRack
    {
        public string Id = "";
        public string Code = "";
        public string Name = "";
        public string Aisle = "";
        public string Kind = "";
        public int AisleRoute;
        public int Route;
    }

    /// <summary>Półka albo część palety (kod P + 6 cyfr naklejony na półce).</summary>
    internal class MapShelf
    {
        public string Id = "";
        public string Code = "";
        public string RackId = "";
        public int Position;
    }

    /// <summary>Produkt stojący na półce.</summary>
    internal class ShelfProduct
    {
        public string Itm8 = "";
        public string Ean = "";
        public string Name = "";
    }

    /// <summary>Obchód wysłany z przeglądarki na ten kolektor.</summary>
    internal class Round
    {
        public string Id = "";
        public string Name = "";
        public List<RoundItem> Items = new List<RoundItem>();
        public bool Downloaded;
    }

    /// <summary>
    /// Daty ważności bez sieci: na podstawce kolektor pobiera reguły, otwarte partie i obchody (daty.txt, obchod_*.txt),
    /// a akcje z sali (wyłożenie, brak na półce, przecena, strata, korekta, potwierdzenie) dopisuje do akcje.txt i wysyła
    /// przy kolejnym odłożeniu. Każda akcja ma swój identyfikator, więc powtórzona wysyłka niczego nie dubluje.
    /// </summary>
    internal static class Expiry
    {
        private static readonly object Lock = new object();
        private static bool loaded;
        private static bool enabled;
        private static int defaultDays = 3;
        private static readonly Dictionary<string, bool> askByCode = new Dictionary<string, bool>();
        private static readonly Dictionary<string, bool> askByItm8 = new Dictionary<string, bool>();
        private static readonly Dictionary<string, List<ExpiryBatch>> batches = new Dictionary<string, List<ExpiryBatch>>();
        private static readonly List<Round> rounds = new List<Round>();
        private static readonly Dictionary<string, MapRack> racks = new Dictionary<string, MapRack>();
        private static readonly Dictionary<string, MapShelf> shelves = new Dictionary<string, MapShelf>();
        private static readonly Dictionary<string, string> codes = new Dictionary<string, string>();
        private static readonly Dictionary<string, List<ShelfProduct>> onShelf = new Dictionary<string, List<ShelfProduct>>();

        private static string DataFile { get { return Path.Combine(Settings.Folder, "daty.txt"); } }
        private static string VersionFile { get { return Path.Combine(Settings.Folder, "daty_wersja.txt"); } }
        private static string ActionsFile { get { return Path.Combine(Settings.Folder, "akcje.txt"); } }
        private static string FinishedFile { get { return Path.Combine(Settings.Folder, "obchody_koniec.txt"); } }

        private static string RoundFile(string id)
        {
            return Path.Combine(Settings.Folder, "obchod_" + id + ".txt");
        }

        /// <summary>Moduł włączony w sklepie (z ostatniego połączenia).</summary>
        public static bool Enabled
        {
            get { Load(); return enabled; }
        }

        public static List<Round> Rounds
        {
            get
            {
                Load();
                lock (Lock)
                {
                    return new List<Round>(rounds);
                }
            }
        }

        public static int WaitingActions
        {
            get { return ReadLines(ActionsFile).Count; }
        }

        // ---- na podstawce ----

        /// <summary>
        /// Wołane z wątku pobierania po połączeniu z serwerem; zwraca true, gdy coś się zmieniło. <paramref name="shelf"/>:
        /// „1” albo „0” z /status (serwer od 1.16.0), wtedy bez osobnego pytania; pusty (starszy serwer) = pyta
        /// /shelf/status jak dawniej. <paramref name="version"/>: wersja danych z /status (shelfv); gdy taka sama jak
        /// pobranych, a kolektor nic nie wysłał, danych nie pobiera (dawniej pobierał je przy każdym sprawdzeniu).
        /// </summary>
        public static bool SyncWithServer(string shelf, string version)
        {
            bool now;
            if (shelf == "1" || shelf == "0")
            {
                now = shelf == "1";
            }
            else
            {
                Dictionary<string, string> status = Http.Text("GET", "/api/collector/shelf/status", null);
                now = Pairs.Get(status, "enabled") == "1";
            }
            bool changed = now != Enabled;
            if (!now)
            {
                if (changed)
                {
                    lock (Lock)
                    {
                        enabled = false;
                        WriteAll(DataFile, new List<string>(new string[] { "E\t0" }));
                        WriteAll(VersionFile, new List<string>());
                    }
                }
                return changed;
            }
            // Najpierw wyniki z sali, potem świeże dane (z nimi już policzone).
            List<string> actions = ReadLines(ActionsFile);
            if (actions.Count > 0)
            {
                StringBuilder body = new StringBuilder();
                foreach (string action in actions)
                {
                    body.Append(action).Append('\n');
                }
                Http.Text("POST", "/api/collector/shelf/actions", "lines=" + Http.Encode(body.ToString()));
                // Akcje dopisane w trakcie wysyłki zostają.
                lock (Lock)
                {
                    List<string> current = ReadLines(ActionsFile);
                    List<string> rest = new List<string>();
                    foreach (string line in current)
                    {
                        if (!actions.Contains(line))
                        {
                            rest.Add(line);
                        }
                    }
                    WriteAll(ActionsFile, rest);
                }
                changed = true;
            }
            foreach (string finished in ReadLines(FinishedFile))
            {
                try
                {
                    Http.Text("POST", "/api/collector/shelf/rounds/" + finished + "/finished", "");
                }
                catch (HttpException error)
                {
                    if (error.Status != 404)
                    {
                        throw;
                    }
                }
                File.Delete(RoundFile(finished));
                changed = true;
            }
            WriteAll(FinishedFile, new List<string>());

            // Te same dane co ostatnio: bez pobierania. Po wysłaniu akcji albo końca obchodu dane na serwerze już się
            // zmieniły (wersja z /status jest sprzed wysyłki), więc pobieramy.
            if (!changed && version.Length > 0 && version == StoredVersion())
            {
                return false;
            }
            Http connection;
            HttpResponse response = Http.Send("GET", "/api/collector/shelf/data", null, out connection);
            string data;
            string received;
            using (connection)
            {
                received = response.Header("x-shelf-version");
                data = response.ReadText();
            }
            List<string> lines = new List<string>();
            lines.Add("E\t1");
            foreach (string line in data.Split('\n'))
            {
                if (line.Trim().Length > 0)
                {
                    lines.Add(line.TrimEnd('\r'));
                }
            }
            // Obchody: każdy pobiera się raz; lista na kolektorze zmienia się już tylko od akcji z sali.
            List<string> waiting = new List<string>();
            foreach (string line in lines)
            {
                string[] fields = line.Split('\t');
                if (fields[0] == "O" && fields.Length >= 2)
                {
                    waiting.Add(fields[1]);
                    if (!File.Exists(RoundFile(fields[1])))
                    {
                        WriteText(RoundFile(fields[1]), GetText("/api/collector/shelf/rounds/" + fields[1]));
                    }
                }
            }
            // Obchód anulowany w przeglądarce znika z kolektora.
            foreach (string file in Directory.GetFiles(Settings.Folder, "obchod_*.txt"))
            {
                string id = Path.GetFileNameWithoutExtension(file).Substring(7);
                if (!waiting.Contains(id))
                {
                    File.Delete(file);
                }
            }
            lock (Lock)
            {
                WriteAll(DataFile, lines);
                WriteAll(VersionFile, new List<string>(new string[] { received }));
                loaded = false;
            }
            Load();
            return true;
        }

        /// <summary>Wersja pobranych danych (nagłówek X-Shelf-Version) albo pusto.</summary>
        private static string StoredVersion()
        {
            List<string> lines = ReadLines(VersionFile);
            return lines.Count > 0 ? lines[0].Trim() : "";
        }

        private static string GetText(string path)
        {
            Http connection;
            HttpResponse response = Http.Send("GET", path, null, out connection);
            using (connection)
            {
                return response.ReadText();
            }
        }

        // ---- dane ----

        private static void Load()
        {
            lock (Lock)
            {
                if (loaded)
                {
                    return;
                }
                loaded = true;
                enabled = false;
                askByCode.Clear();
                askByItm8.Clear();
                batches.Clear();
                rounds.Clear();
                racks.Clear();
                shelves.Clear();
                codes.Clear();
                onShelf.Clear();
                foreach (string line in ReadLines(DataFile))
                {
                    string[] f = line.Split('\t');
                    try
                    {
                        if (f[0] == "E")
                        {
                            enabled = f.Length > 1 && f[1] == "1";
                        }
                        else if (f[0] == "D" && f.Length >= 2)
                        {
                            defaultDays = int.Parse(f[1], CultureInfo.InvariantCulture);
                        }
                        else if (f[0] == "R" && f.Length >= 5)
                        {
                            (f[1] == "I" ? askByItm8 : askByCode)[f[1] == "I" ? Key(f[2]) : f[2]] = f[4] == "1";
                        }
                        else if (f[0] == "B" && f.Length >= 8)
                        {
                            ExpiryBatch batch = new ExpiryBatch();
                            batch.Id = f[1];
                            batch.Itm8 = Key(f[2]);
                            batch.Expiry = Day(f[3]);
                            batch.Quantity = Number(f[4]);
                            batch.Discounted = f[5] == "D";
                            batch.Source = f[6];
                            batch.Confirmed = f[7] == "1";
                            Add(batch);
                        }
                        else if (f[0] == "K" && f.Length >= 8)
                        {
                            MapRack rack = new MapRack();
                            rack.Id = f[1];
                            rack.Code = f[2];
                            rack.Name = f[3];
                            rack.Aisle = f[4];
                            rack.Kind = f[5];
                            rack.AisleRoute = int.Parse(f[6], CultureInfo.InvariantCulture);
                            rack.Route = int.Parse(f[7], CultureInfo.InvariantCulture);
                            racks[rack.Id] = rack;
                            if (rack.Code.Length > 0)
                            {
                                codes[rack.Code] = rack.Id;
                            }
                        }
                        else if (f[0] == "S" && f.Length >= 5)
                        {
                            MapShelf shelf = new MapShelf();
                            shelf.Id = f[1];
                            shelf.Code = f[2];
                            shelf.RackId = f[3];
                            shelf.Position = int.Parse(f[4], CultureInfo.InvariantCulture);
                            shelves[shelf.Id] = shelf;
                            if (shelf.Code.Length > 0)
                            {
                                codes[shelf.Code] = shelf.Id;
                            }
                        }
                        else if (f[0] == "P" && f.Length >= 5)
                        {
                            ShelfProduct product = new ShelfProduct();
                            product.Itm8 = Key(f[2]);
                            product.Ean = f[3];
                            product.Name = f[4];
                            ProductsOn(f[1]).Add(product);
                        }
                        else if (f[0] == "O" && f.Length >= 3 && !IsFinished(f[1]))
                        {
                            Round round = ReadRound(f[1]);
                            round.Name = f[2];
                            rounds.Add(round);
                        }
                    }
                    catch (FormatException)
                    {
                        Log.Write("Daty ważności: zły wiersz " + line);
                    }
                }
                // Akcje jeszcze niewysłane: zamknięte partie znikają z obchodu, nowe stają się partiami na półce.
                foreach (string action in ReadLines(ActionsFile))
                {
                    Replay(action.Split('\t'));
                }
            }
        }

        private static Round ReadRound(string id)
        {
            Round round = new Round();
            round.Id = id;
            List<string> lines = ReadLines(RoundFile(id));
            round.Downloaded = File.Exists(RoundFile(id));
            foreach (string line in lines)
            {
                string[] f = line.Split('\t');
                if (f[0] != "L" || f.Length < 15)
                {
                    continue;
                }
                try
                {
                    RoundItem item = new RoundItem();
                    item.Order = int.Parse(f[1], CultureInfo.InvariantCulture);
                    item.BatchId = f[2];
                    item.Itm8 = Key(f[3]);
                    item.Ean = f[4];
                    item.Name = f[5];
                    item.Brand = f[6];
                    item.Location = f[7];
                    item.Expiry = Day(f[8]);
                    item.Quantity = Number(f[9]);
                    item.Legacy = f[10].Length == 0 ? 0 : Number(f[10]);
                    item.Risk = f[11];
                    item.Score = f[12];
                    item.Discounted = f[13] == "D";
                    item.Sold = f[14];
                    item.ShelfId = f.Length > 15 ? f[15] : "";
                    round.Items.Add(item);
                }
                catch (FormatException)
                {
                    Log.Write("Obchód: zły wiersz " + line);
                }
            }
            return round;
        }

        private static void Add(ExpiryBatch batch)
        {
            List<ExpiryBatch> list;
            if (!batches.TryGetValue(batch.Itm8, out list))
            {
                list = new List<ExpiryBatch>();
                batches[batch.Itm8] = list;
            }
            list.Add(batch);
        }

        /// <summary>Skutek niewysłanej akcji na danych w pamięci.</summary>
        private static void Replay(string[] f)
        {
            if (f.Length < 9)
            {
                return;
            }
            string action = f[1];
            if (action.StartsWith("SHELF_"))
            {
                ReplayShelf(action, f);
                return;
            }
            if (action == "NEW")
            {
                ExpiryBatch batch = new ExpiryBatch();
                batch.Id = "";
                batch.Itm8 = Key(f[3]);
                try
                {
                    batch.Expiry = Day(f[4]);
                    batch.Quantity = Number(f[5]);
                }
                catch (FormatException)
                {
                    return;
                }
                batch.Source = "C";
                batch.Confirmed = true;
                Add(batch);
                return;
            }
            string id = f[2];
            foreach (Round round in rounds)
            {
                foreach (RoundItem item in round.Items)
                {
                    if (item.BatchId == id)
                    {
                        item.Done = action != "CONFIRM";
                    }
                }
            }
            foreach (List<ExpiryBatch> list in batches.Values)
            {
                for (int i = list.Count - 1; i >= 0; i--)
                {
                    if (list[i].Id != id)
                    {
                        continue;
                    }
                    if (action == "DEPLETED" || action == "WRITTEN_OFF")
                    {
                        list.RemoveAt(i);
                    }
                    else if (action == "CONFIRM")
                    {
                        list[i].Confirmed = true;
                        if (f[4].Length > 0)
                        {
                            list[i].Expiry = Day(f[4]);
                        }
                        if (f[5].Length > 0)
                        {
                            list[i].Quantity = Number(f[5]);
                        }
                    }
                    else if (action == "DISCOUNTED")
                    {
                        list[i].Discounted = true;
                    }
                }
            }
        }

        private static List<ShelfProduct> ProductsOn(string shelfId)
        {
            List<ShelfProduct> list;
            if (!onShelf.TryGetValue(shelfId, out list))
            {
                list = new List<ShelfProduct>();
                onShelf[shelfId] = list;
            }
            return list;
        }

        /// <summary>Niewysłana zmiana półki: pola 9 i 10 (EAN, nazwa) są tylko dla kolektora, serwer je pomija.</summary>
        private static void ReplayShelf(string action, string[] f)
        {
            List<ShelfProduct> list = ProductsOn(f[2]);
            string itm8 = Key(f[3]);
            if (action == "SHELF_CLEAR")
            {
                list.Clear();
            }
            else if (action == "SHELF_REMOVE")
            {
                list.RemoveAll(delegate (ShelfProduct product) { return product.Itm8 == itm8; });
            }
            else if (action == "SHELF_ADD" && Find(list, itm8) == null)
            {
                ShelfProduct product = new ShelfProduct();
                product.Itm8 = itm8;
                product.Ean = f.Length > 9 ? f[9] : "";
                product.Name = f.Length > 10 ? f[10] : itm8;
                list.Add(product);
            }
        }

        private static ShelfProduct Find(List<ShelfProduct> list, string itm8)
        {
            foreach (ShelfProduct product in list)
            {
                if (product.Itm8 == itm8)
                {
                    return product;
                }
            }
            return null;
        }

        // ---- mapa ----

        /// <summary>Kod z naklejki: R i 6 cyfr (regał) albo P i 6 cyfr (półka).</summary>
        public static bool IsPlaceCode(string code)
        {
            string text = (code ?? "").Trim().ToUpper();
            return text.Length == 7 && (text[0] == 'R' || text[0] == 'P') && Catalog.IsDigits(text.Substring(1));
        }

        public static MapRack RackByCode(string code)
        {
            Load();
            lock (Lock)
            {
                string id;
                MapRack rack;
                return codes.TryGetValue(code.Trim().ToUpper(), out id) && racks.TryGetValue(id, out rack) ? rack : null;
            }
        }

        public static MapShelf ShelfByCode(string code)
        {
            Load();
            lock (Lock)
            {
                string id;
                MapShelf shelf;
                return codes.TryGetValue(code.Trim().ToUpper(), out id) && shelves.TryGetValue(id, out shelf) ? shelf : null;
            }
        }

        public static MapShelf Shelf(string id)
        {
            Load();
            lock (Lock)
            {
                MapShelf shelf;
                return id != null && shelves.TryGetValue(id, out shelf) ? shelf : null;
            }
        }

        public static MapRack Rack(string id)
        {
            Load();
            lock (Lock)
            {
                MapRack rack;
                return id != null && racks.TryGetValue(id, out rack) ? rack : null;
            }
        }

        /// <summary>Półki regału od najniższej.</summary>
        public static List<MapShelf> ShelvesOf(string rackId)
        {
            Load();
            lock (Lock)
            {
                List<MapShelf> result = new List<MapShelf>();
                foreach (MapShelf shelf in shelves.Values)
                {
                    if (shelf.RackId == rackId)
                    {
                        result.Add(shelf);
                    }
                }
                result.Sort(delegate (MapShelf a, MapShelf b) { return a.Position.CompareTo(b.Position); });
                return result;
            }
        }

        /// <summary>„Alejka 1 · Regał A1 · półka 2”.</summary>
        public static string Label(MapShelf shelf)
        {
            if (shelf == null)
            {
                return "Bez miejsca na mapie";
            }
            MapRack rack = Rack(shelf.RackId);
            if (rack == null)
            {
                return "Półka " + shelf.Position;
            }
            string place = rack.Kind == "PALLET" ? rack.Name
                : rack.Name + (rack.Kind == "SPLIT_PALLET" ? " · część " : " · półka ") + shelf.Position;
            return rack.Aisle.Length > 0 ? rack.Aisle + " · " + place : place;
        }

        public static List<ShelfProduct> Products(string shelfId)
        {
            Load();
            lock (Lock)
            {
                return new List<ShelfProduct>(ProductsOn(shelfId));
            }
        }

        /// <summary>Zmiana półki do wysłania: SHELF_ADD, SHELF_REMOVE albo SHELF_CLEAR.</summary>
        public static void RecordShelf(string action, string shelfId, string itm8, string ean, string name)
        {
            string line = Guid.NewGuid().ToString() + "\t" + action + "\t" + shelfId + "\t" + (itm8 ?? "") + "\t\t\t\t\t"
                + DateTime.Now.ToString("yyyyMMddHHmmss", CultureInfo.InvariantCulture) + "\t"
                + Clean(ean) + "\t" + Clean(name);
            lock (Lock)
            {
                using (StreamWriter writer = new StreamWriter(ActionsFile, true, Encoding.UTF8))
                {
                    writer.WriteLine(line);
                }
                Load();
                Replay(line.Split('\t'));
            }
            Log.Write("Półka: " + action + " " + itm8);
        }

        private static string Clean(string text)
        {
            return (text ?? "").Replace('\t', ' ').Replace('\r', ' ').Replace('\n', ' ');
        }

        // ---- praca na sali ----

        /// <summary>Otwarte partie artykułu, od najkrótszej daty.</summary>
        public static List<ExpiryBatch> OpenOf(string itm8)
        {
            Load();
            lock (Lock)
            {
                List<ExpiryBatch> list;
                List<ExpiryBatch> result = batches.TryGetValue(Key(itm8), out list)
                    ? new List<ExpiryBatch>(list) : new List<ExpiryBatch>();
                result.Sort(delegate (ExpiryBatch a, ExpiryBatch b) { return a.Expiry.CompareTo(b.Expiry); });
                return result;
            }
        }

        /// <summary>Pytać o stare sztuki: reguła artykułu albo najbardziej szczegółowej nomenklatury, i brak partii.</summary>
        public static bool AskLegacy(string itm8, string subfamily)
        {
            Load();
            lock (Lock)
            {
                bool ask;
                if (askByItm8.TryGetValue(Key(itm8), out ask))
                {
                    return ask;
                }
                string code = (subfamily ?? "").Replace(" ", "");
                for (int length = 6; length >= 2; length -= 2)
                {
                    if (code.Length >= length && askByCode.TryGetValue(code.Substring(0, length), out ask))
                    {
                        return ask;
                    }
                }
                return false;
            }
        }

        /// <summary>Dopisuje akcję do kolejki (wysyłka na podstawce) i od razu do danych w pamięci.</summary>
        public static void Record(string action, string batchId, string itm8, DateTime expiry, string quantity,
            string legacy, string roundId)
        {
            string line = Guid.NewGuid().ToString() + "\t" + action + "\t" + batchId + "\t" + itm8 + "\t"
                + (expiry == DateTime.MinValue ? "" : expiry.ToString("yyyyMMdd", CultureInfo.InvariantCulture)) + "\t"
                + quantity + "\t" + legacy + "\t" + roundId + "\t"
                + DateTime.Now.ToString("yyyyMMddHHmmss", CultureInfo.InvariantCulture);
            lock (Lock)
            {
                using (StreamWriter writer = new StreamWriter(ActionsFile, true, Encoding.UTF8))
                {
                    writer.WriteLine(line);
                }
                Load();
                Replay(line.Split('\t'));
            }
            Log.Write("Daty ważności: " + action + " " + itm8);
        }

        /// <summary>Obchód skończony na kolektorze: serwer dowie się na podstawce, lista znika z kolektora.</summary>
        public static void Finish(string roundId)
        {
            lock (Lock)
            {
                List<string> list = ReadLines(FinishedFile);
                if (!list.Contains(roundId))
                {
                    list.Add(roundId);
                }
                WriteAll(FinishedFile, list);
                rounds.RemoveAll(delegate (Round round) { return round.Id == roundId; });
            }
        }

        public static bool IsFinished(string roundId)
        {
            return ReadLines(FinishedFile).Contains(roundId);
        }

        // ---- pomocnicze ----

        /// <summary>ITM8 bez zer wiodących (kartoteka i serwer piszą je różnie).</summary>
        public static string Key(string itm8)
        {
            string value = (itm8 ?? "").Trim().TrimStart('0');
            return value.Length == 0 ? "0" : value;
        }

        public static DateTime Day(string text)
        {
            return DateTime.ParseExact(text.Trim(), "yyyyMMdd", CultureInfo.InvariantCulture);
        }

        public static decimal Number(string text)
        {
            return decimal.Parse(text.Trim().Replace(',', '.'), NumberStyles.Number, CultureInfo.InvariantCulture);
        }

        public static string Text(decimal value)
        {
            string text = value.ToString("0.###", CultureInfo.InvariantCulture);
            return text;
        }

        /// <summary>Data wpisana na kolektorze: DDMMRR, DDMMRRRR albo z kropkami.</summary>
        public static bool TryParseTyped(string text, out DateTime day)
        {
            day = DateTime.MinValue;
            string digits = (text ?? "").Replace(".", "").Replace("-", "").Replace("/", "").Trim();
            if (!Catalog.IsDigits(digits) || (digits.Length != 6 && digits.Length != 8 && digits.Length != 4))
            {
                return false;
            }
            try
            {
                int d = int.Parse(digits.Substring(0, 2), CultureInfo.InvariantCulture);
                int m = int.Parse(digits.Substring(2, 2), CultureInfo.InvariantCulture);
                int y;
                if (digits.Length == 4)
                {
                    // Sam dzień i miesiąc: najbliższa taka data od dziś.
                    y = DateTime.Today.Year;
                    if (new DateTime(y, m, d) < DateTime.Today)
                    {
                        y++;
                    }
                }
                else if (digits.Length == 6)
                {
                    y = 2000 + int.Parse(digits.Substring(4, 2), CultureInfo.InvariantCulture);
                }
                else
                {
                    y = int.Parse(digits.Substring(4, 4), CultureInfo.InvariantCulture);
                }
                day = new DateTime(y, m, d);
                return day >= DateTime.Today.AddYears(-1) && day <= DateTime.Today.AddYears(3);
            }
            catch (ArgumentOutOfRangeException)
            {
                return false;
            }
        }

        private static List<string> ReadLines(string file)
        {
            List<string> lines = new List<string>();
            if (!File.Exists(file))
            {
                return lines;
            }
            using (StreamReader reader = new StreamReader(file, Encoding.UTF8))
            {
                string line;
                while ((line = reader.ReadLine()) != null)
                {
                    if (line.Trim().Length > 0)
                    {
                        lines.Add(line);
                    }
                }
            }
            return lines;
        }

        private static void WriteAll(string file, List<string> lines)
        {
            StringBuilder text = new StringBuilder();
            foreach (string line in lines)
            {
                text.Append(line).Append("\r\n");
            }
            WriteText(file, text.ToString());
        }

        /// <summary>Zapis przez plik tymczasowy: zdjęcie z podstawki w trakcie nie zostawia połowy pliku.</summary>
        private static void WriteText(string file, string text)
        {
            string temporary = file + ".tmp";
            using (StreamWriter writer = new StreamWriter(temporary, false, Encoding.UTF8))
            {
                writer.Write(text);
            }
            if (File.Exists(file))
            {
                File.Delete(file);
            }
            File.Move(temporary, file);
        }
    }
}
