using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text;

namespace Intermanage.Collector
{
    /// <summary>
    /// Co serwer robi z listy od razu przy wysyłce („Wyślij i zrób…”): protokół 1-6 (numer pliku PROTO w programie
    /// sklepu, backend: ProtocolKind), zamówienie albo inwentaryzacja; plik idzie na komputer sklepu.
    /// </summary>
    internal static class ListOutputs
    {
        public const string Order = "order";
        public const string Inventory = "inventory";
        /// <summary>MM: przed wysyłką program pyta, na jaki sklep (od 1.22.0).</summary>
        public const string Transfer = "6";

        public static readonly string[] Protocols = { "Likwidacje", "Potrzeby sklepu", "Reklama", "Darowizna",
            "Reprezentacja", "MM" };

        /// <summary>„Protokół „Likwidacje””, „Zamówienie”, „Inwentaryzacja”.</summary>
        public static string Label(string output)
        {
            if (output == Order)
            {
                return "Zamówienie";
            }
            if (output == Inventory)
            {
                return "Inwentaryzacja";
            }
            for (int i = 0; i < Protocols.Length; i++)
            {
                if ((i + 1).ToString(CultureInfo.InvariantCulture) == output)
                {
                    return "Protokół „" + Protocols[i] + "”";
                }
            }
            return "Plik " + output;
        }
    }

    /// <summary>Sklep, na który można zrobić MM: numer dla serwera i nazwa dla człowieka.</summary>
    internal class TransferStore
    {
        public readonly string Number;
        public readonly string Name;

        public TransferStore(string number, string name)
        {
            Number = number;
            Name = name;
        }

        public string Label { get { return (Number + " " + Name).TrimEnd(); } }
    }

    /// <summary>Pozycja listy na kolektorze (protokół albo promocja), z tym, co z niej już wysłano.</summary>
    internal abstract class ListLine
    {
        public string Itm8 = "";
        public string Ean = "";
        public string Name = "";
        public string Brand = "";

        /// <summary>Linia pliku listy na kolektorze (z tym, co już wysłano).</summary>
        public abstract string Save();

        /// <summary>Zmieniona od ostatniej wysyłki.</summary>
        public abstract bool Unsent { get; }

        /// <summary>Wysłana, potem usunięta: czeka tylko na wysłanie zmiany, na liście jej nie widać.</summary>
        public virtual bool Hidden { get { return false; } }

        /// <summary>Linia do wysłania: sama zmiana od ostatniej wysyłki.</summary>
        public abstract string Change();

        public abstract void MarkSent();

        protected static string Field(string text)
        {
            return text.Replace('\t', ' ').Replace('\n', ' ').Replace('\r', ' ');
        }
    }

    /// <summary>
    /// Pozycja protokołu: zeskanowany kod z wpisaną ilością. Ilość do protokołu jest w jednostce głównego kodu artykułu:
    /// 8 puszek z czteropaka (przelicznik 1/4) to 2. {@code Sent}: wpisana ilość, która już poszła do Intermanage.
    /// </summary>
    internal class ProtocolLine : ListLine
    {
        public string Code = "";
        /// <summary>Rejon nomenklatury (2 cyfry) do nazwy listy; pusty u pozycji sprzed 1.11.0.</summary>
        public string Region = "";
        /// <summary>Z cadencier w chwili skanu (znacznik na liście, od 1.19.0); nie idzie na serwer.</summary>
        public bool Cadencier;
        public decimal Entered;
        public decimal Sent;
        /// <summary>
        /// Pozycja listy z trybu inwentaryzacji (od 1.20.0): policzone 0 to też wynik, więc taka pozycja zostaje na liście
        /// i idzie na serwer. Niewysłana ma {@code Sent} równe {@link #NotSent}, bo 0 znaczyłoby „wysłano 0”.
        /// </summary>
        public bool Counting;
        public const int NotSent = -1;
        public int Numerator = 1;
        public int Denominator = 1;

        public decimal Quantity
        {
            get { return Convert(Entered, Numerator, Denominator); }
        }

        public bool Converted
        {
            get { return Numerator != Denominator; }
        }

        /// <summary>Ta sama pozycja: ten sam artykuł liczony w tej samej jednostce (sztuki i wielopaki osobno).</summary>
        public bool SameAs(ProtocolLine other)
        {
            return Itm8 == other.Itm8 && Numerator * other.Denominator == other.Numerator * Denominator;
        }

        public static decimal Convert(decimal entered, int numerator, int denominator)
        {
            return decimal.Round(entered * numerator / denominator, 3);
        }

        public override bool Unsent { get { return Entered != Sent; } }

        public override bool Hidden { get { return Entered == 0 && !Counting; } }

        private string Text(decimal entered)
        {
            return Itm8 + "\t" + Code + "\t" + Ean + "\t" + Field(Name) + "\t" + Field(Brand) + "\t" + Number(entered)
                + "\t" + Number(Convert(entered, Numerator, Denominator)) + "\t" + Numerator + "/" + Denominator;
        }

        public override string Save()
        {
            return Text(Entered) + "\t" + Number(Sent) + "\t" + Region + "\t" + (Cadencier ? "1" : "");
        }

        public override string Change()
        {
            return Text(Counting ? Entered : Entered - Sent);
        }

        public override void MarkSent()
        {
            Sent = Entered;
        }

        public static ProtocolLine Parse(string text)
        {
            string[] fields = text.Split('\t');
            if (fields.Length < 8)
            {
                return null;
            }
            string[] ratio = fields[7].Split('/');
            ProtocolLine line = new ProtocolLine();
            line.Itm8 = fields[0];
            line.Code = fields[1];
            line.Ean = fields[2];
            line.Name = fields[3];
            line.Brand = fields[4];
            line.Entered = decimal.Parse(fields[5], CultureInfo.InvariantCulture);
            line.Numerator = int.Parse(ratio[0]);
            line.Denominator = int.Parse(ratio[1]);
            // Lista sprzed 1.4.0 nie zapisywała, co wysłano: liczy się jako niewysłana.
            line.Sent = fields.Length > 8 && fields[8].Length > 0
                ? decimal.Parse(fields[8], CultureInfo.InvariantCulture) : 0;
            line.Region = fields.Length > 9 ? fields[9] : "";
            line.Cadencier = fields.Length > 10 && fields[10] == "1";
            return line;
        }

        public static string Number(decimal value)
        {
            return value.ToString("0.###", CultureInfo.InvariantCulture);
        }
    }

    /// <summary>Artykuł promocji: cena promocji, przecena (0 = cena wpisana) i koniec promocji tego artykułu.</summary>
    internal class PromoLine : ListLine
    {
        public string Regular = "";
        public decimal Price;
        public int Discount;
        public DateTime DateTo = DateTime.MinValue;
        public string SentKey = "";

        private string Key
        {
            get { return Money(Price) + "|" + Day(DateTo); }
        }

        public override bool Unsent { get { return SentKey != Key; } }

        public override string Save()
        {
            return Itm8 + "\t" + Ean + "\t" + Field(Name) + "\t" + Field(Brand) + "\t" + Regular + "\t" + Money(Price) + "\t"
                + Discount + "\t" + Day(DateTo) + "\t" + SentKey;
        }

        public override string Change()
        {
            return Itm8 + "\t" + Ean + "\t" + Field(Name) + "\t" + Field(Brand) + "\t" + Money(Price) + "\t" + Day(DateTo);
        }

        public override void MarkSent()
        {
            SentKey = Key;
        }

        public PromoLine Copy()
        {
            return (PromoLine)MemberwiseClone();
        }

        public static PromoLine Parse(string text)
        {
            string[] fields = text.Split('\t');
            if (fields.Length < 9)
            {
                return null;
            }
            PromoLine line = new PromoLine();
            line.Itm8 = fields[0];
            line.Ean = fields[1];
            line.Name = fields[2];
            line.Brand = fields[3];
            line.Regular = fields[4];
            line.Price = decimal.Parse(fields[5], CultureInfo.InvariantCulture);
            line.Discount = int.Parse(fields[6]);
            line.DateTo = ParseDay(fields[7]);
            line.SentKey = fields[8];
            return line;
        }

        public static string Money(decimal value)
        {
            return value.ToString("0.00", CultureInfo.InvariantCulture);
        }

        public static string Day(DateTime day)
        {
            return day == DateTime.MinValue ? "" : day.ToString("yyyyMMdd", CultureInfo.InvariantCulture);
        }

        public static DateTime ParseDay(string text)
        {
            return text.Length != 8 ? DateTime.MinValue
                : DateTime.ParseExact(text, "yyyyMMdd", CultureInfo.InvariantCulture);
        }

        /// <summary>Cena po przecenie o {@code percent} % od zwykłej, do grosza (jak na stronie, od .5 w górę).</summary>
        public static decimal Discounted(decimal regular, int percent)
        {
            return decimal.Truncate(regular * (100 - percent) + 0.5m) / 100;
        }
    }

    /// <summary>
    /// Lista na kolektorze (zapisywana po każdej zmianie). Zostaje na kolektorze, aż pracownik ją usunie: na podstawce
    /// program pyta, czy ją wysłać, a wysyła same zmiany od poprzedniej wysyłki (jako kolejną listę w Intermanage).
    /// Wysłana i niezmieniona lista znika sama po {@link #KeepSent}; wyczyszczoną da się przywrócić.
    /// </summary>
    internal abstract class ListStore
    {
        public static readonly TimeSpan KeepSent = TimeSpan.FromHours(2);
        private const int KeptSent = 20;
        protected readonly object gate = new object();
        protected readonly List<ListLine> lines = new List<ListLine>();
        private string started = "";
        private DateTime sentAt = DateTime.MinValue;
        private bool justSent;
        private string lastNote = "";
        // Przywrócona ręcznie: nie znika sama po KeepSent, dopóki nie pójdzie znowu albo nie zostanie usunięta. Bez tego
        // przywrócona lista miała w pliku starą datę wysyłki i ClearIfOld czyścił ją po kilku sekundach (do 1.12.6).
        private bool restored;

        protected abstract string BaseName { get; }
        protected abstract string OutboxFolder { get; }
        protected abstract string SentFolder { get; }
        protected abstract ListLine ParseLine(string text);
        protected abstract void Post(string id, string startedAt, Dictionary<string, string> header, string body,
            out string note);

        protected virtual void ReadHeader(string key, string value)
        {
        }

        protected virtual void WriteHeader(StreamWriter writer)
        {
        }

        /// <summary>Folder pliku listy (lista protokołu poza pierwszą ma własny folder).</summary>
        protected virtual string ListFolder { get { return Settings.Folder; } }

        private string FileName { get { return Path.Combine(ListFolder, BaseName + ".txt"); } }
        private string BackupName { get { return Path.Combine(ListFolder, BaseName + "-wyczyszczony.txt"); } }

        /// <summary>Widoczne pozycje od ostatnio dodanej.</summary>
        public List<ListLine> Visible
        {
            get
            {
                lock (gate)
                {
                    List<ListLine> result = new List<ListLine>();
                    foreach (ListLine line in lines)
                    {
                        if (!line.Hidden)
                        {
                            result.Add(line);
                        }
                    }
                    return result;
                }
            }
        }

        public int Count
        {
            get { return Visible.Count; }
        }

        /// <summary>Są zmiany, których Intermanage jeszcze nie ma.</summary>
        public bool Unsent
        {
            get
            {
                lock (gate)
                {
                    foreach (ListLine line in lines)
                    {
                        if (line.Unsent)
                        {
                            return true;
                        }
                    }
                    return false;
                }
            }
        }

        /// <summary>Kiedy lista poszła ostatnio do Intermanage albo {@code DateTime.MinValue}.</summary>
        public DateTime SentAt { get { return sentAt; } }

        /// <summary>Właśnie wysłana: program pyta, czy ją usunąć.</summary>
        public bool JustSent { get { return justSent; } }

        /// <summary>Co odpowiedział serwer na ostatnią wysyłkę (np. czy ruszyło makro).</summary>
        public string LastNote { get { return lastNote; } }

        public bool CanRestore
        {
            get { return Count == 0 && File.Exists(BackupName); }
        }

        public string[] Waiting
        {
            get { return Directory.Exists(OutboxFolder) ? Directory.GetFiles(OutboxFolder, "*.txt") : new string[0]; }
        }

        public void Load()
        {
            lock (gate)
            {
                ReadFrom(FileName);
            }
        }

        public void Answered()
        {
            justSent = false;
        }

        /// <summary>Zamyka do wysłania same zmiany od poprzedniej wysyłki; potem wysyła je Sync.</summary>
        public void PrepareSend(Dictionary<string, string> extra)
        {
            lock (gate)
            {
                StringBuilder text = new StringBuilder();
                text.Append("started=").Append(started).Append("\r\n");
                foreach (KeyValuePair<string, string> pair in extra)
                {
                    text.Append(pair.Key).Append('=').Append(pair.Value).Append("\r\n");
                }
                int count = 0;
                // Od pierwszej zeskanowanej, a na kolektorze lista jest od ostatniej.
                for (int i = lines.Count - 1; i >= 0; i--)
                {
                    if (lines[i].Unsent)
                    {
                        text.Append(lines[i].Change()).Append("\r\n");
                        lines[i].MarkSent();
                        count++;
                    }
                }
                for (int i = lines.Count - 1; i >= 0; i--)
                {
                    if (lines[i].Hidden)
                    {
                        lines.RemoveAt(i);
                    }
                }
                if (count == 0)
                {
                    return;
                }
                Folder(OutboxFolder);
                string target = Path.Combine(OutboxFolder, Guid.NewGuid().ToString() + ".txt");
                string temporary = target + ".tmp";
                using (StreamWriter writer = new StreamWriter(temporary, false, Encoding.UTF8))
                {
                    writer.Write(text.ToString());
                }
                File.Move(temporary, target);
                restored = false;
                Save();
            }
        }

        /// <summary>Wysyła jedną zamkniętą wysyłkę; potwierdzona trafia do wysłanych.</summary>
        public void Send(string file)
        {
            string id = Path.GetFileNameWithoutExtension(file);
            string startedAt = "";
            Dictionary<string, string> header = new Dictionary<string, string>();
            StringBuilder body = new StringBuilder();
            using (StreamReader reader = new StreamReader(file, Encoding.UTF8))
            {
                string text;
                while ((text = reader.ReadLine()) != null)
                {
                    int at = text.IndexOf('=');
                    if (text.IndexOf('\t') < 0 && at > 0)
                    {
                        if (text.StartsWith("started="))
                        {
                            startedAt = text.Substring(8);
                        }
                        else
                        {
                            header[text.Substring(0, at)] = text.Substring(at + 1);
                        }
                    }
                    else if (text.Length > 0)
                    {
                        body.Append(text).Append('\n');
                    }
                }
            }
            string note = "";
            if (body.Length > 0)
            {
                Post(id, startedAt, header, body.ToString(), out note);
            }
            Folder(SentFolder);
            string target = Path.Combine(SentFolder, Path.GetFileName(file));
            if (File.Exists(target))
            {
                File.Delete(target);
            }
            File.Move(file, target);
            Prune();
            lock (gate)
            {
                sentAt = DateTime.Now;
                lastNote = note;
                justSent = Waiting.Length == 0 && lines.Count > 0;
                Save();
            }
        }

        /// <summary>Wysłana i niezmieniona lista po {@link #KeepSent} znika (z możliwością przywrócenia).</summary>
        public bool ClearIfOld()
        {
            lock (gate)
            {
                if (lines.Count == 0 || restored || sentAt == DateTime.MinValue || Waiting.Length > 0 || Unsent
                    || DateTime.Now - sentAt < KeepSent)
                {
                    return false;
                }
                Reset();
                return true;
            }
        }

        /// <summary>Wyczyszczenie listy; poprzednia zostaje w pliku do przywrócenia.</summary>
        public void Reset()
        {
            lock (gate)
            {
                if (lines.Count == 0)
                {
                    return;
                }
                Write(BackupName);
                lines.Clear();
                sentAt = DateTime.MinValue;
                justSent = false;
                restored = false;
                Cleared();
                Save();
            }
        }

        /// <summary>Po wyczyszczeniu (np. promocje zapominają początek i koniec).</summary>
        protected virtual void Cleared()
        {
        }

        public void Restore()
        {
            lock (gate)
            {
                if (lines.Count == 0 && File.Exists(BackupName))
                {
                    ReadFrom(BackupName);
                    restored = true;
                    Save();
                    File.Delete(BackupName);
                }
            }
        }

        /// <summary>Nowa lista zaczyna się z pierwszą pozycją.</summary>
        protected void Started()
        {
            if (lines.Count == 0)
            {
                started = DateTime.Now.ToString("yyyyMMddHHmmss", CultureInfo.InvariantCulture);
                sentAt = DateTime.MinValue;
            }
        }

        protected void Save()
        {
            if (lines.Count == 0 && !KeepEmpty)
            {
                if (File.Exists(FileName))
                {
                    File.Delete(FileName);
                }
                return;
            }
            Write(FileName);
        }

        /// <summary>Plik zostaje także bez pozycji (np. ustawione daty promocji).</summary>
        protected virtual bool KeepEmpty { get { return false; } }

        private void Write(string file)
        {
            Folder(Path.GetDirectoryName(file));
            string temporary = file + ".tmp";
            using (StreamWriter writer = new StreamWriter(temporary, false, Encoding.UTF8))
            {
                writer.WriteLine("started=" + started);
                writer.WriteLine("sent=" + (sentAt == DateTime.MinValue ? ""
                    : sentAt.ToString("yyyyMMddHHmmss", CultureInfo.InvariantCulture)));
                writer.WriteLine("restored=" + (restored ? "1" : ""));
                WriteHeader(writer);
                foreach (ListLine line in lines)
                {
                    writer.WriteLine(line.Save());
                }
            }
            if (File.Exists(file))
            {
                File.Delete(file);
            }
            File.Move(temporary, file);
        }

        private void ReadFrom(string file)
        {
            lines.Clear();
            restored = false;
            // Brak prądu między usunięciem starego a nazwaniem nowego pliku zostawia sam .tmp.
            if (!File.Exists(file) && File.Exists(file + ".tmp"))
            {
                File.Move(file + ".tmp", file);
            }
            if (!File.Exists(file))
            {
                return;
            }
            using (StreamReader reader = new StreamReader(file, Encoding.UTF8))
            {
                string text;
                while ((text = reader.ReadLine()) != null)
                {
                    int at = text.IndexOf('=');
                    if (text.IndexOf('\t') < 0 && at > 0)
                    {
                        string key = text.Substring(0, at);
                        string value = text.Substring(at + 1);
                        if (key == "started")
                        {
                            started = value;
                        }
                        else if (key == "restored")
                        {
                            restored = value == "1";
                        }
                        else if (key == "sent")
                        {
                            sentAt = value.Length != 14 ? DateTime.MinValue : DateTime.ParseExact(value,
                                "yyyyMMddHHmmss", CultureInfo.InvariantCulture);
                        }
                        else
                        {
                            ReadHeader(key, value);
                        }
                        continue;
                    }
                    ListLine line = ParseLine(text);
                    if (line != null)
                    {
                        lines.Add(line);
                    }
                }
            }
        }

        private void Prune()
        {
            List<FileInfo> files = new List<FileInfo>(new DirectoryInfo(SentFolder).GetFiles("*.txt"));
            files.Sort(new Comparison<FileInfo>(NewerFirst));
            for (int i = KeptSent; i < files.Count; i++)
            {
                files[i].Delete();
            }
        }

        private static int NewerFirst(FileInfo a, FileInfo b)
        {
            return b.CreationTime.CompareTo(a.CreationTime);
        }

        protected static void Folder(string path)
        {
            if (!Directory.Exists(path))
            {
                Directory.CreateDirectory(path);
            }
        }
    }

    /// <summary>
    /// Jedna z list protokołu (protokol.txt); wysyłka idzie do Kolektory → Dane z kolektorów jako lista z nazwą. Pierwsza
    /// lista leży jak przed 1.11.0 w folderze programu, kolejne w listy\&lt;klucz&gt;. Usunięta (wyczyszczona) lista
    /// znika z wyboru list, a jej pozycje zostają w pliku do przywrócenia.
    /// </summary>
    internal class ProtocolStore : ListStore
    {
        /// <summary>Usunięta lista znika z kolektora po tylu dniach (pozycje były wysłane albo usunięte ręcznie).</summary>
        public static readonly TimeSpan KeepRemoved = TimeSpan.FromDays(7);
        private const int MaxRegions = 3;
        private readonly string key;
        private readonly string folder;
        private string name = "";
        private int number = 1;
        private DateTime created = DateTime.MinValue;
        private DateTime removed = DateTime.MinValue;
        private bool inventory;
        private bool counted;
        private bool transferred;
        private bool failed;

        public ProtocolStore(string listKey)
        {
            key = listKey;
            folder = key.Length == 0 ? Settings.Folder : Path.Combine(ProtocolLists.Root, key);
        }

        /// <summary>Pusty = pierwsza lista (pliki w folderze programu).</summary>
        public string Key { get { return key; } }
        public string ListPath { get { return folder; } }
        protected override string ListFolder { get { return folder; } }
        protected override string BaseName { get { return "protokol"; } }
        protected override string OutboxFolder { get { return Path.Combine(folder, "do-wyslania"); } }
        protected override string SentFolder { get { return Path.Combine(folder, "wyslane"); } }

        protected override bool KeepEmpty
        {
            get { return key.Length > 0 || name.Length > 0 || removed != DateTime.MinValue; }
        }

        public int Number { get { return number; } }
        public DateTime Created { get { return created; } }
        public DateTime Removed { get { return removed; } }

        /// <summary>Lista z trybu inwentaryzacji (od 1.20.0): same policzone ilości, także 0.</summary>
        public bool Inventory { get { return inventory; } }

        /// <summary>
        /// Wysłana jako inwentaryzacja albo MM: zamknięta, bo do Mercalys wchodzi raz, a dopisana ilość policzyłaby towar
        /// drugi raz. Dalszy towar idzie na nową listę.
        /// </summary>
        public bool Locked { get { return counted; } }

        /// <summary>„inwentaryzacja” albo „MM”: czym poszła zamknięta lista.</summary>
        public string LockedAs { get { return transferred ? "MM" : "inwentaryzacja"; } }

        /// <summary>Ostatnia wysyłka doszła, ale plik albo makro nie ruszyło (powód w {@link #LastNote}).</summary>
        public bool LastFailed { get { return failed; } }

        /// <summary>
        /// Menu → Wyślij listę jeszcze raz: wysłana i niezmieniona lista nie ma czego wysłać (idą same zmiany), więc
        /// wszystkie widoczne pozycje wracają do wysłania w pełnej ilości, a usunięte po wysyłce wypadają (poszłyby
        /// z ujemną ilością). Na podstawce program pyta o wysyłkę; serwer dostaje ją jako nową listę.
        /// </summary>
        public int MarkAllUnsent()
        {
            lock (gate)
            {
                int count = 0;
                for (int i = lines.Count - 1; i >= 0; i--)
                {
                    ProtocolLine line = lines[i] as ProtocolLine;
                    if (line == null)
                    {
                        continue;
                    }
                    if (line.Hidden)
                    {
                        lines.RemoveAt(i);
                    }
                    else
                    {
                        line.Sent = line.Counting ? ProtocolLine.NotSent : 0;
                        count++;
                    }
                }
                Save();
                return count;
            }
        }

        /// <summary>Żadna pozycja nie poszła jeszcze w tej ilości (pierwsza wysyłka albo „Wyślij listę jeszcze raz”).</summary>
        public bool NothingSent
        {
            get
            {
                lock (gate)
                {
                    foreach (ListLine line in lines)
                    {
                        ProtocolLine protocol = line as ProtocolLine;
                        if (protocol != null && protocol.Sent != 0)
                        {
                            return false;
                        }
                    }
                    return true;
                }
            }
        }

        /// <summary>Usunięta i bez niczego do wysłania: nie ma jej na liście list.</summary>
        public bool Gone
        {
            get { return removed != DateTime.MinValue && Count == 0 && Waiting.Length == 0; }
        }

        /// <summary>Własna nazwa; pusta = nazwa sama z rejonów i ilości.</summary>
        public string Name
        {
            get { return name; }
            set
            {
                lock (gate)
                {
                    name = value == null ? "" : value.Trim();
                    Save();
                }
            }
        }

        /// <summary>Nazwa na kolektorze i w Intermanage: własna, z rejonów i ilości albo „Lista N”.</summary>
        public string Title
        {
            get
            {
                if (name.Length > 0)
                {
                    return name;
                }
                string auto = AutoName;
                return auto.Length > 0 ? auto : "Lista " + number;
            }
        }

        /// <summary>Np. „Rej. 01, 14, 26+ · 37 szt.”: rejony z największą ilością (najwyżej trzy) i ilość razem.</summary>
        public string AutoName
        {
            get
            {
                Dictionary<string, decimal> byRegion = new Dictionary<string, decimal>();
                decimal total = 0;
                List<ListLine> visible = Visible;
                foreach (ListLine item in visible)
                {
                    ProtocolLine line = (ProtocolLine)item;
                    total += line.Quantity;
                    if (line.Region.Length > 0)
                    {
                        decimal sum;
                        byRegion.TryGetValue(line.Region, out sum);
                        byRegion[line.Region] = sum + line.Quantity;
                    }
                }
                if (visible.Count == 0)
                {
                    return "";
                }
                List<KeyValuePair<string, decimal>> regions = new List<KeyValuePair<string, decimal>>(byRegion);
                regions.Sort(new Comparison<KeyValuePair<string, decimal>>(MoreFirst));
                StringBuilder text = new StringBuilder();
                for (int i = 0; i < regions.Count && i < MaxRegions; i++)
                {
                    text.Append(i == 0 ? "Rej. " : ", ").Append(regions[i].Key);
                }
                if (regions.Count > MaxRegions)
                {
                    text.Append('+');
                }
                if (text.Length > 0)
                {
                    text.Append(" · ");
                }
                text.Append(ProtocolLine.Number(total).Replace('.', ',')).Append(" szt.");
                return text.ToString();
            }
        }

        private static int MoreFirst(KeyValuePair<string, decimal> a, KeyValuePair<string, decimal> b)
        {
            int byQuantity = b.Value.CompareTo(a.Value);
            return byQuantity != 0 ? byQuantity : string.CompareOrdinal(a.Key, b.Key);
        }

        /// <summary>Nowa, pusta lista z numerem.</summary>
        public void Begin(int listNumber, bool forInventory)
        {
            lock (gate)
            {
                number = listNumber;
                inventory = forInventory;
                counted = false;
                transferred = false;
                name = "";
                created = DateTime.Now;
                removed = DateTime.MinValue;
                Save();
            }
        }

        /// <summary>Pusta lista schodzi z wyboru list (bez pozycji nie ma czego przywracać).</summary>
        public void Discard()
        {
            lock (gate)
            {
                if (Count == 0 && !Unsent)
                {
                    removed = DateTime.Now;
                    Save();
                }
            }
        }

        /// <summary>
        /// Wysyłka zmian z nazwą listy z tej chwili. {@code output} (ListOutputs: 1-6 protokół, zamówienie,
        /// inwentaryzacja) = serwer od razu robi z niej plik na komputer sklepu; pusty = sama lista. {@code print}
        /// (od 1.17.0 z protokołem, od 1.20.0 z inwentaryzacją): liczba kopii wydruku, 0 = bez; do Mercalys od razu
        /// wprowadza go komputer sklepu; pusty = sam plik. Inwentaryzacja i MM to zawsze cała lista i tylko raz.
        /// {@code store}: sklep, na który idzie MM (od 1.22.0), przy pozostałych null.
        /// </summary>
        public void PrepareSend(string output, string print, TransferStore store)
        {
            if (output == ListOutputs.Inventory || output == ListOutputs.Transfer)
            {
                lock (gate)
                {
                    if (counted)
                    {
                        return;
                    }
                    if (MarkAllUnsent() == 0)
                    {
                        return;
                    }
                    counted = true;
                    transferred = output == ListOutputs.Transfer;
                }
            }
            Dictionary<string, string> extra = new Dictionary<string, string>();
            extra["name"] = Title;
            if (output.Length > 0)
            {
                extra["output"] = output;
            }
            if (print.Length > 0)
            {
                extra["print"] = print;
            }
            if (store != null)
            {
                extra["target"] = store.Number;
                extra["targetName"] = store.Label;
            }
            PrepareSend(extra);
        }

        protected override void Cleared()
        {
            removed = DateTime.Now;
        }

        protected override void ReadHeader(string field, string value)
        {
            if (field == "name")
            {
                name = value;
            }
            else if (field == "number")
            {
                // .NET Compact Framework 2.0 nie ma int.TryParse.
                try
                {
                    number = Math.Max(1, int.Parse(value, CultureInfo.InvariantCulture));
                }
                catch (FormatException)
                {
                    number = 1;
                }
            }
            else if (field == "inventory")
            {
                inventory = value == "1";
            }
            else if (field == "counted")
            {
                counted = value == "1";
            }
            else if (field == "transferred")
            {
                transferred = value == "1";
            }
            else if (field == "created")
            {
                created = Stamp(value);
            }
            else if (field == "removed")
            {
                removed = Stamp(value);
            }
        }

        protected override void WriteHeader(StreamWriter writer)
        {
            writer.WriteLine("name=" + name.Replace('\r', ' ').Replace('\n', ' '));
            writer.WriteLine("number=" + number);
            writer.WriteLine("inventory=" + (inventory ? "1" : ""));
            writer.WriteLine("counted=" + (counted ? "1" : ""));
            writer.WriteLine("transferred=" + (transferred ? "1" : ""));
            writer.WriteLine("created=" + Stamp(created));
            writer.WriteLine("removed=" + Stamp(removed));
        }

        private static string Stamp(DateTime value)
        {
            return value == DateTime.MinValue ? "" : value.ToString("yyyyMMddHHmmss", CultureInfo.InvariantCulture);
        }

        private static DateTime Stamp(string value)
        {
            return value.Length != 14 ? DateTime.MinValue
                : DateTime.ParseExact(value, "yyyyMMddHHmmss", CultureInfo.InvariantCulture);
        }


        protected override ListLine ParseLine(string text)
        {
            ProtocolLine line = ProtocolLine.Parse(text);
            if (line != null)
            {
                // Nagłówek z rodzajem listy jest w pliku przed pozycjami.
                line.Counting = inventory;
            }
            return line;
        }

        public List<ProtocolLine> Lines
        {
            get
            {
                List<ProtocolLine> result = new List<ProtocolLine>();
                foreach (ListLine line in Visible)
                {
                    result.Add((ProtocolLine)line);
                }
                return result;
            }
        }

        /// <summary>Artykuł na tej liście we wszystkich jednostkach (sztuki i wielopaki to osobne pozycje).</summary>
        public List<ProtocolLine> OfArticle(string itm8)
        {
            return Lines.FindAll(delegate(ProtocolLine line) { return line.Itm8 == itm8; });
        }

        /// <summary>Ile tego artykułu w tej jednostce jest już na liście (wpisane).</summary>
        public decimal EnteredOf(ProtocolLine wanted)
        {
            lock (gate)
            {
                ProtocolLine line = Find(wanted);
                return line == null ? 0 : line.Entered;
            }
        }

        /// <summary>Dodaje ilość do pozycji (albo nową) i przenosi ją na początek.</summary>
        public void Add(ProtocolLine added)
        {
            lock (gate)
            {
                Started();
                removed = DateTime.MinValue;
                if (lines.Count == 0)
                {
                    counted = false;
                    transferred = false;
                }
                ProtocolLine line = Find(added);
                if (line == null)
                {
                    line = added;
                    line.Counting = inventory;
                    line.Sent = inventory ? ProtocolLine.NotSent : 0;
                }
                else
                {
                    line.Entered += added.Entered;
                    line.Cadencier = added.Cadencier;
                    lines.Remove(line);
                }
                lines.Insert(0, line);
                Save();
            }
        }

        /// <summary>Zdejmuje pozycję z listy inwentaryzacji (tam 0 to policzona ilość).</summary>
        public void Remove(ProtocolLine target)
        {
            lock (gate)
            {
                ProtocolLine line = Find(target);
                if (line != null)
                {
                    lines.Remove(line);
                    Save();
                }
            }
        }

        /// <summary>Poprawiona ilość pozycji; 0 zdejmuje ją z listy (wysłana czeka na wysłanie zmiany).</summary>
        public void Change(ProtocolLine target, decimal entered)
        {
            lock (gate)
            {
                ProtocolLine line = Find(target);
                if (line == null)
                {
                    return;
                }
                if (entered == 0 && line.Sent == 0 && !line.Counting)
                {
                    lines.Remove(line);
                }
                else
                {
                    line.Entered = entered;
                }
                Save();
            }
        }

        protected override void Post(string id, string startedAt, Dictionary<string, string> header, string body,
            out string note)
        {
            string output = Pairs.Get(header, "output");
            string print = Pairs.Get(header, "print");
            string target = Pairs.Get(header, "target");
            Dictionary<string, string> answer = Http.Text("POST", "/api/collector/lists", "id=" + id + "&started="
                + startedAt + "&name=" + Http.Encode(Pairs.Get(header, "name"))
                + (output.Length > 0 ? "&output=" + output : "")
                + (print.Length > 0 ? "&print=" + print : "")
                + (target.Length > 0 ? "&target=" + Http.Encode(target) : "") + "&lines=" + Http.Encode(body));
            string outcome = Pairs.Get(answer, "output");
            string macro = Pairs.Get(answer, "macro");
            failed = output.Length > 0 && (outcome != "ok" || (macro.Length > 0 && macro != "ok"));
            if (output == ListOutputs.Transfer)
            {
                string store = Pairs.Get(header, "targetName");
                note = outcome == "ok"
                    ? "MM" + (store.Length > 0 ? " na " + store : "") + ": komputer sklepu utworzy ją w Mercalys"
                        + (print == "0" ? "." : " i wydrukuje.") + " Drugi sklep już ją widzi."
                    : "MM jeszcze nie ruszyła: " + outcome.TrimEnd('.') + ".";
                return;
            }
            if (output == ListOutputs.Inventory && outcome == "ok" && macro.Length > 0)
            {
                // Bez makra plik nie idzie na komputer sklepu: czeka w retilo, aż ktoś go wgra.
                note = macro == "ok"
                    ? "Komputer sklepu wczyta ją do Mercalys" + (print == "0" ? "." : " i wydrukuje.")
                    : "Nie wczytano do Mercalys: " + macro.TrimEnd('.')
                        + ". Lista czeka w retilo: Kolektory, Inwentaryzacje.";
                return;
            }
            note = output.Length == 0 ? ""
                : outcome == "ok" ? ListOutputs.Label(output) + ": plik poszedł na komputer sklepu."
                : ListOutputs.Label(output) + ": pliku nie zrobiono, " + outcome
                    + " Zrób go w retilo: Kolektory, Dane z kolektorów.";
            if (outcome == "ok" && macro.Length > 0)
            {
                note += macro == "ok"
                    ? " Komputer sklepu wprowadzi go w Mercalys" + (print == "0" ? "." : " i wydrukuje.")
                    : " Nie wprowadzi go w Mercalys: " + macro;
            }
        }

        private ProtocolLine Find(ProtocolLine wanted)
        {
            foreach (ListLine line in lines)
            {
                ProtocolLine protocol = (ProtocolLine)line;
                if (protocol.SameAs(wanted))
                {
                    return protocol;
                }
            }
            return null;
        }
    }

    /// <summary>
    /// Promocje (promocje.txt): artykuł raz, z ceną i końcem; do tego początek operacji i koniec dla nowych artykułów.
    /// Wysyłka idzie do Kolektory → Promocje z kolektorów, a z „macro=1” od razu do makra na komputerze sklepu.
    /// </summary>
    internal class PromoStore : ListStore
    {
        private DateTime start = DateTime.MinValue;
        private DateTime end = DateTime.MinValue;

        protected override string BaseName { get { return "promocje"; } }
        protected override string OutboxFolder { get { return Path.Combine(Settings.Folder, "promocje-do-wyslania"); } }
        protected override string SentFolder { get { return Path.Combine(Settings.Folder, "promocje-wyslane"); } }
        protected override bool KeepEmpty { get { return start != DateTime.MinValue || end != DateTime.MinValue; } }

        protected override ListLine ParseLine(string text)
        {
            return PromoLine.Parse(text);
        }

        /// <summary>Początek operacji; {@code DateTime.MinValue} albo dzień przed dziś = od dziś.</summary>
        public DateTime Start
        {
            get { return start != DateTime.MinValue && start > DateTime.Today ? start : DateTime.MinValue; }
            set
            {
                lock (gate)
                {
                    start = value;
                    Save();
                }
            }
        }

        /// <summary>Koniec dla nowych artykułów; {@code DateTime.MinValue} = jeszcze nie wybrany.</summary>
        public DateTime DefaultEnd
        {
            get { return end; }
            set
            {
                lock (gate)
                {
                    end = value;
                    Save();
                }
            }
        }

        public List<PromoLine> Lines
        {
            get
            {
                List<PromoLine> result = new List<PromoLine>();
                foreach (ListLine line in Visible)
                {
                    result.Add((PromoLine)line);
                }
                return result;
            }
        }

        public PromoLine Find(string itm8)
        {
            lock (gate)
            {
                foreach (ListLine line in lines)
                {
                    if (line.Itm8 == itm8)
                    {
                        return (PromoLine)line;
                    }
                }
                return null;
            }
        }

        /// <summary>Artykuł z ceną i końcem: nowy albo zastępuje ten sam artykuł (to, co już wysłano, zostaje).</summary>
        public void Put(PromoLine changed)
        {
            lock (gate)
            {
                Started();
                PromoLine known = Find(changed.Itm8);
                if (known != null)
                {
                    changed.SentKey = known.SentKey;
                    lines.Remove(known);
                }
                lines.Insert(0, changed);
                Save();
            }
        }

        /// <summary>
        /// Wszystkie artykuły jeszcze raz do wysłania (np. makro w Mercalys się nie udało, a lista bez zmian nie miała
        /// czego wysłać). Na podstawce program zapyta o wysyłkę całej listy; serwer dostaje ją jako nową listę.
        /// </summary>
        public int MarkAllUnsent()
        {
            lock (gate)
            {
                int count = 0;
                foreach (ListLine line in lines)
                {
                    PromoLine promo = line as PromoLine;
                    if (promo != null && !promo.Hidden)
                    {
                        promo.SentKey = "";
                        count++;
                    }
                }
                if (count > 0)
                {
                    Save();
                }
                return count;
            }
        }

        /// <summary>Żaden artykuł nie poszedł jeszcze w tej postaci (pierwsza wysyłka albo „Wyślij jeszcze raz”).</summary>
        public bool NothingSent
        {
            get
            {
                lock (gate)
                {
                    foreach (ListLine line in lines)
                    {
                        PromoLine promo = line as PromoLine;
                        if (promo != null && !promo.Hidden && !promo.Unsent)
                        {
                            return false;
                        }
                    }
                    return true;
                }
            }
        }

        public void Remove(string itm8)
        {
            lock (gate)
            {
                PromoLine known = Find(itm8);
                if (known != null)
                {
                    lines.Remove(known);
                    Save();
                }
            }
        }

        protected override void Cleared()
        {
            start = DateTime.MinValue;
            end = DateTime.MinValue;
        }

        protected override void ReadHeader(string key, string value)
        {
            if (key == "start")
            {
                start = PromoLine.ParseDay(value);
            }
            else if (key == "end")
            {
                end = PromoLine.ParseDay(value);
            }
        }

        protected override void WriteHeader(StreamWriter writer)
        {
            writer.WriteLine("start=" + PromoLine.Day(start));
            writer.WriteLine("end=" + PromoLine.Day(end));
        }

        /// <summary>Wysyłka zmian; {@code macro}: od razu ustawić je w Mercalys na komputerze sklepu.</summary>
        public void PrepareSend(bool macro)
        {
            Dictionary<string, string> extra = new Dictionary<string, string>();
            extra["start"] = PromoLine.Day(Start);
            extra["macro"] = macro ? "1" : "0";
            PrepareSend(extra);
        }

        protected override void Post(string id, string startedAt, Dictionary<string, string> header, string body,
            out string note)
        {
            string macro = Pairs.Get(header, "macro");
            Dictionary<string, string> answer = Http.Text("POST", "/api/collector/promotions", "id=" + id + "&started="
                + startedAt + "&start=" + Pairs.Get(header, "start") + "&macro=" + macro + "&lines=" + Http.Encode(body));
            string outcome = Pairs.Get(answer, "macro");
            note = macro != "1" ? "Wstaw je w retilo: Kolektory, Promocje z kolektorów."
                : outcome == "ok" ? "Komputer sklepu ustawi je w Mercalys, potem zrobi cenówki."
                : "Makro nie ruszyło: " + outcome + " Promocje są w retilo: Kolektory, Promocje z kolektorów.";
        }
    }
}
