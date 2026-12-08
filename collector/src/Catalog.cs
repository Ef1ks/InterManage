using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text;

namespace Intermanage.Collector
{
    /// <summary>Artykuł z kartoteki; pola w kolejności jak w CollectorCatalogFile na serwerze.</summary>
    internal class Article
    {
        private const int FieldCount = 22;
        private readonly string[] fields;

        public Article(string row)
        {
            string[] read = row.Split('\t');
            if (read.Length < FieldCount)
            {
                throw new InvalidDataFileException();
            }
            fields = read;
        }

        public string Itm8 { get { return fields[0]; } }
        public string Ean { get { return fields[1]; } }
        public string Name { get { return fields[2]; } }
        public string Brand { get { return fields[3]; } }
        public string Subfamily { get { return fields[4]; } }
        public string SalePrice { get { return fields[5]; } }
        public string PromoPrice { get { return fields[6]; } }
        public DateTime PromoFrom { get { return Day(fields[7]); } }
        public DateTime PromoTo { get { return Day(fields[8]); } }
        public string PromoRegular { get { return fields[9]; } }
        public string Stock { get { return fields[10]; } }
        public string Rotation { get { return fields[11]; } }
        public string CaseSize { get { return fields[12]; } }
        public string Unit { get { return fields[13]; } }
        public string NetContent { get { return fields[14]; } }
        public string CadencierPrice { get { return fields[15]; } }
        public bool Active { get { return fields[16] != "0"; } }
        public bool Cadencier { get { return fields[17] == "1"; } }
        public string Supplier { get { return fields[18]; } }
        public DateTime LastDelivery { get { return Day(fields[19]); } }
        public string OtherEans { get { return fields[20]; } }

        /// <summary>Ile sztuk ma wielopak (główny kod to wielopak, inny kod jego sztuka); 0 = nie dotyczy.</summary>
        public int Multipack { get { return fields[21].Length == 0 ? 0 : int.Parse(fields[21]); } }

        /// <summary>
        /// Kaucja głównego EAN-u z kartoteki jako „wartość;nazwa”; pusta = bez kaucji (także w pliku ze starszego
        /// serwera, który tego pola nie ma).
        /// </summary>
        public string Deposit { get { return Optional(22); } }

        /// <summary>
        /// Cena zakupu netto z cadencier (dzisiejszy plik TOP), tylko artykułu aktywnego w cadencier; pusta = poza
        /// cadencier albo plik ze starszego serwera (od 1.8.3, okno ilości w protokole).
        /// </summary>
        public string CadencierPurchase { get { return Optional(24); } }

        /// <summary>
        /// Sprzedana ilość w 5 dniach do dnia „salesTo” z nagłówka, od najstarszego (od 1.11.0); pusta tablica = bez
        /// sprzedaży albo plik ze starszego serwera.
        /// </summary>
        public string[] SaleDays
        {
            get
            {
                string value = Optional(25);
                return value.Length == 0 ? new string[0] : value.Split(';');
            }
        }

        /// <summary>Do 3 ostatnich dostaw od najnowszej (od 1.11.0), bez cen.</summary>
        public List<DeliveryInfo> Deliveries
        {
            get
            {
                List<DeliveryInfo> result = new List<DeliveryInfo>();
                foreach (string entry in Optional(26).Split('|'))
                {
                    string[] parts = entry.Split(';');
                    if (parts.Length >= 3 && parts[0].Length == 8)
                    {
                        DeliveryInfo delivery = new DeliveryInfo();
                        delivery.Day = Day(parts[0]);
                        delivery.Quantity = parts[1];
                        delivery.Supplier = parts[2];
                        result.Add(delivery);
                    }
                }
                return result;
            }
        }

        /// <summary>
        /// Kody artykułu z multikodów poza głównym EAN-em, z nazwą, mnożnikiem ceny i kaucją. Pole: „EAN;mnożnik;wartość
        /// kaucji;nazwa kaucji;nazwa kodu;jednostka;cena kodu” rozdzielone „|” (cena od 1.13.2, pusta = nieznana).
        /// </summary>
        public List<LabelCode> Codes()
        {
            List<LabelCode> result = new List<LabelCode>();
            foreach (string entry in Optional(23).Split('|'))
            {
                string[] parts = entry.Split(';');
                if (parts.Length >= 5 && parts[0].Length > 0)
                {
                    LabelCode found = new LabelCode();
                    found.Ean = parts[0];
                    found.Multiplier = decimal.Parse(parts[1], CultureInfo.InvariantCulture);
                    found.Deposit = parts[2].Length == 0 ? "" : parts[2] + ";" + parts[3];
                    found.Name = parts[4];
                    found.SaleUnit = parts.Length >= 6 ? parts[5] : "";
                    found.Price = parts.Length >= 7 && parts[6].Length > 0
                        ? decimal.Parse(parts[6], CultureInfo.InvariantCulture) : 0;
                    found.Factor = parts.Length >= 8 && parts[7].Length > 0
                        ? decimal.Parse(parts[7], CultureInfo.InvariantCulture) : 0;
                    result.Add(found);
                }
            }
            return result;
        }

        /// <summary>
        /// Kod z multikodów do cenówki: nazwa, mnożnik ceny i kaucja tego kodu; null, gdy to główny EAN albo kod
        /// spoza multikodów.
        /// </summary>
        public LabelCode CodeFor(string code)
        {
            string digits = code == null ? "" : code.TrimStart('0');
            if (digits.Length == 0 || digits == Ean.TrimStart('0'))
            {
                return null;
            }
            foreach (LabelCode found in Codes())
            {
                if (found.Ean.TrimStart('0') == digits)
                {
                    return found;
                }
            }
            return null;
        }

        /// <summary>
        /// Multikody przeceny (od 1.13.0): sklep zakłada artykułowi multikod ze współczynnikiem ceny poniżej 1, więc kasa
        /// po zeskanowaniu go od razu bierze cenę po przecenie (0,5 = połowa). Bez współczynnika z serwera (przed 1.14.1)
        /// tylko kod z innymi dwiema pierwszymi cyframi i tą samą resztą głównego EAN-u (np. „50” + reszta).
        /// Od najmniejszej przeceny.
        /// </summary>
        public List<LabelCode> MarkdownCodes()
        {
            List<LabelCode> result = new List<LabelCode>();
            foreach (LabelCode code in Codes())
            {
                if (IsMarkdownCode(code))
                {
                    int at = 0;
                    while (at < result.Count && result[at].Multiplier >= code.Multiplier)
                    {
                        at++;
                    }
                    result.Insert(at, code);
                }
            }
            return result;
        }

        public bool IsMarkdownCode(LabelCode code)
        {
            if (code == null || code.Multiplier <= 0 || code.Multiplier >= 1)
            {
                return false;
            }
            // Od 1.14.1 serwer podaje sam współczynnik ceny: poniżej 1 to przecena, bez względu na początek kodu
            // (sklep 10023 ma przeceny 13…, 15…, 17… z inną resztą niż główny EAN). Puszka z czteropaka ma 1.
            if (code.Factor > 0)
            {
                return code.Factor < 1;
            }
            string main = Ean.PadLeft(13, '0');
            string other = code.Ean.PadLeft(13, '0');
            // Reszta kodu bez dwóch pierwszych cyfr i bez cyfry kontrolnej, która przy innym początku wychodzi inna.
            return main.Length == 13 && other.Length == 13 && Catalog.IsDigits(main) && Catalog.IsDigits(other)
                && main.Substring(0, 2) != other.Substring(0, 2) && main.Substring(2, 10) == other.Substring(2, 10);
        }

        /// <summary>
        /// Kaucja sztuki wielopaku („wartość;nazwa”): czteropak ma w danych kod kaucji 0, a kaucję ma kod puszki
        /// z multikodów (mnożnik ceny poniżej 1). Pusta, gdy żadna sztuka nie ma kaucji.
        /// </summary>
        public string PieceDeposit()
        {
            foreach (LabelCode code in Codes())
            {
                if (code.Deposit.Length > 0 && code.Multiplier < 1)
                {
                    return code.Deposit;
                }
            }
            return "";
        }

        /// <summary>
        /// Jednostka sprzedaży głównego EAN-u z multikodów: „kg”, „l”, „szt”; pusta = nieznana albo plik ze starszego
        /// serwera (od 1.11.6).
        /// </summary>
        public string MainSaleUnit { get { return Optional(27); } }

        /// <summary>
        /// Ostatni zakup z przyjęcia PZ (od 1.12.0, okno przeceny): cena netto sztuki, dzień i dostawca; null, gdy plik
        /// nie ma pola albo artykuł nie miał przyjęcia z wartością w roku.
        /// </summary>
        public PurchaseInfo LastPurchase
        {
            get
            {
                string[] parts = Optional(28).Split(';');
                if (parts.Length < 3 || parts[0].Length == 0)
                {
                    return null;
                }
                PurchaseInfo info = new PurchaseInfo();
                info.Price = parts[0];
                info.Day = Day(parts[1]);
                info.Supplier = parts[2];
                return info;
            }
        }

        private string Optional(int index)
        {
            return fields.Length > index ? fields[index] : "";
        }

        public bool HasPromotion
        {
            get { return PromoPrice.Length > 0 && PromoTo != DateTime.MinValue; }
        }

        public bool PromotionOn(DateTime day)
        {
            return HasPromotion && PromoFrom <= day && day <= PromoTo;
        }

        /// <summary>
        /// Cena zwykła tego dnia (od niej liczą się przeceny): w trwającej promocji cena zwykła z niej, inaczej cena
        /// z kartoteki. Pusta, gdy artykuł nie ma ceny.
        /// </summary>
        public string RegularOn(DateTime day)
        {
            return PromotionOn(day) && PromoRegular.Length > 0 ? PromoRegular : SalePrice;
        }

        /// <summary>Cena na kasie tego dnia: w promocji promocyjna, inaczej zwykła.</summary>
        public string PriceOn(DateTime day)
        {
            return PromotionOn(day) ? PromoPrice : SalePrice;
        }

        private static DateTime Day(string value)
        {
            return value.Length != 8 ? DateTime.MinValue : new DateTime(int.Parse(value.Substring(0, 4)),
                int.Parse(value.Substring(4, 2)), int.Parse(value.Substring(6, 2)));
        }
    }

    /// <summary>Dostawa artykułu z przyjęcia PZ: dzień, ilość i dostawca.</summary>
    internal class PurchaseInfo
    {
        /// <summary>Cena zakupu netto sztuki z kropką (jak inne kwoty w pliku).</summary>
        public string Price = "";
        public DateTime Day = DateTime.MinValue;
        public string Supplier = "";
    }

    internal class DeliveryInfo
    {
        public DateTime Day = DateTime.MinValue;
        public string Quantity = "";
        public string Supplier = "";
    }

    /// <summary>Kod artykułu z multikodów do cenówki (puszka z czteropaka): własna nazwa, cena i kaucja.</summary>
    internal class LabelCode
    {
        /// <summary>Kod z pliku (jak w multikodach, bez dopełnienia zerami).</summary>
        public string Ean = "";

        /// <summary>Cena kodu = cena artykułu × mnożnik (puszka z czteropaka 0,25).</summary>
        public decimal Multiplier = 1;

        /// <summary>„wartość;nazwa” kaucji kodu, pusta = bez kaucji.</summary>
        public string Deposit = "";

        public string Name = "";

        /// <summary>Jednostka sprzedaży kodu z multikodów: „kg”, „l”, „szt”; pusta = nieznana (od 1.11.6).</summary>
        public string SaleUnit = "";

        /// <summary>Cena kodu z raportu multikodów, czyli z kasy (od 1.13.2); 0 = nieznana.</summary>
        public decimal Price;

        /// <summary>Sam współczynnik ceny z multikodów (od 1.14.1, bez opakowania); 0 = nieznany (starszy serwer).</summary>
        public decimal Factor;

        /// <summary>
        /// Cena kodu przy danej cenie artykułu: cena z multikodów, gdy różni się od iloczynu o mniej niż grosz (kasa
        /// 5,99 przy 23,99 × 0,25 = 5,9975, a zaokrąglenie dawało 6,00); inaczej (promocja, nowa cena artykułu po imporcie
        /// multikodów) iloczyn zaokrąglony do groszy.
        /// </summary>
        public decimal PriceAt(decimal articlePrice)
        {
            decimal exact = articlePrice * Multiplier;
            if (Price > 0 && Math.Abs(Price - exact) < 0.01m)
            {
                return Price;
            }
            return decimal.Round(exact, 2);
        }
    }

    /// <summary>
    /// Trafienie szukania: artykuł, zeskanowany kod i przelicznik na główny kod (puszka z czteropaka 1/4). Kod z etykiety
    /// wagi (z ceną albo wagą na końcu) jest w ScaleCode, pusty = zwykły kod.
    /// </summary>
    internal class Match
    {
        public readonly int Index;
        public readonly string Code;
        public int Numerator = 1;
        public int Denominator = 1;
        public string ScaleCode = "";

        public Match(int index, string code)
        {
            Index = index;
            Code = code;
        }
    }

    internal class InvalidDataFileException : Exception
    {
        public InvalidDataFileException()
            : base("Plik z danymi jest uszkodzony")
        {
        }
    }

    /// <summary>
    /// Plik kartoteki na kolektorze (katalog.dat; układ opisuje CollectorCatalogFile na serwerze). W pamięci są tylko
    /// nagłówek i nazwy nomenklatury, reszta jest czytana z pliku w miejscu wskazanym przez indeks, bo sklep ma nawet
    /// 170 tys. artykułów.
    /// </summary>
    internal class Catalog : IDisposable
    {
        public const int ResultLimit = 200;
        private const string Magic = "IMKATAL2";
        private const int ChunkSize = 65536;

        private readonly FileStream file;
        private readonly Dictionary<string, string> header;
        private readonly Dictionary<string, string> nomenclature = new Dictionary<string, string>();
        private readonly int count;
        private readonly int searchSize;
        private readonly int eanCount;
        private readonly long rowStarts;
        private readonly long rows;
        private readonly long search;
        private readonly long eanKeys;
        private readonly long eanRows;
        private readonly long eanNumerators;
        private readonly long eanDenominators;
        private readonly long itm8Keys;
        private readonly long itm8Rows;
        private readonly byte[] number = new byte[8];

        public Catalog(string path)
        {
            file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read);
            try
            {
                if (Text(Bytes(8)) != Magic)
                {
                    throw new InvalidDataFileException();
                }
                header = Pairs.Parse(Text(Bytes(Int())));
                count = Int();
                int rowsSize = Int();
                searchSize = Int();
                eanCount = Int();
                int namesSize = Int();
                rowStarts = file.Position;
                rows = rowStarts + 4L * (count + 1);
                search = rows + rowsSize;
                eanKeys = search + searchSize;
                eanRows = eanKeys + 8L * eanCount;
                eanNumerators = eanRows + 4L * eanCount;
                eanDenominators = eanNumerators + 4L * eanCount;
                itm8Keys = eanDenominators + 4L * eanCount;
                itm8Rows = itm8Keys + 8L * count;
                long names = itm8Rows + 4L * count;
                if (file.Length != names + namesSize)
                {
                    throw new InvalidDataFileException();
                }
                file.Seek(names, SeekOrigin.Begin);
                foreach (string line in Text(Bytes(namesSize)).Split('\n'))
                {
                    int at = line.IndexOf('\t');
                    if (at > 0)
                    {
                        nomenclature[line.Substring(0, at)] = line.Substring(at + 1);
                    }
                }
            }
            catch (Exception)
            {
                file.Close();
                throw;
            }
        }

        public string Version { get { return Pairs.Get(header, "version"); } }
        public string StoreNumber { get { return Pairs.Get(header, "store"); } }
        public int Count { get { return count; } }

        /// <summary>Data raportu kartoteki (stany i ceny są z tej chwili).</summary>
        public DateTime ReportAt { get { return Minute(Pairs.Get(header, "report")); } }

        /// <summary>Kiedy serwer złożył plik.</summary>
        public DateTime GeneratedAt { get { return Minute(Pairs.Get(header, "generated")); } }

        /// <summary>Ostatni dzień sprzedaży w pliku (historia artykułu); brak = plik ze starszego serwera.</summary>
        public DateTime SalesTo
        {
            get
            {
                string value = Pairs.Get(header, "salesTo");
                return value.Length != 8 ? DateTime.MinValue : new DateTime(int.Parse(value.Substring(0, 4)),
                    int.Parse(value.Substring(4, 2)), int.Parse(value.Substring(6, 2)));
            }
        }

        public string NomenclatureName(string code)
        {
            return Pairs.Get(nomenclature, code);
        }

        public Article Read(int index)
        {
            file.Seek(rowStarts + 4L * index, SeekOrigin.Begin);
            int start = Int();
            int end = Int();
            file.Seek(rows + start, SeekOrigin.Begin);
            return new Article(Text(Bytes(end - start)));
        }

        /// <summary>
        /// Artykuły pasujące do wpisanego albo zeskanowanego tekstu: kod z cyfr (EAN, ITM8, kod z etykiety wagi),
        /// a bez trafienia i dla innego tekstu nazwa z marką (każde słowo jako fragment).
        /// </summary>
        public List<Match> Find(string text)
        {
            string query = text.Trim();
            List<Match> found = new List<Match>();
            if (IsDigits(query) && query.Length <= 18)
            {
                long code = long.Parse(query);
                Append(found, eanKeys, eanRows, eanCount, code, code, query);
                if (found.Count == 0 && query.Length <= 13)
                {
                    // ITM8 nie jest kodem do protokołu: pozycja dostaje główny EAN.
                    Append(found, itm8Keys, itm8Rows, count, code, code, "");
                }
                string digits = query.TrimStart('0');
                if (found.Count == 0 && StartsLikeScale(digits) && digits.Length >= 7 && digits.Length <= 13)
                {
                    // Kod z etykiety wagi, także wpisany bez końca: pierwsze 7 cyfr to artykuł, reszta to cena albo waga.
                    long article = long.Parse(digits.Substring(0, 7)) * 1000000;
                    Append(found, eanKeys, eanRows, eanCount, article, article + 999999, "");
                }
                if (StartsLikeScale(digits) && digits.Length >= 12 && digits.Length <= 13 && ScaleValue(digits) > 0)
                {
                    foreach (Match match in found)
                    {
                        match.ScaleCode = digits;
                    }
                }
                if (found.Count > 0)
                {
                    return found;
                }
            }
            return FindText(query);
        }

        public void Dispose()
        {
            file.Close();
        }

        public static bool IsDigits(string text)
        {
            foreach (char letter in text)
            {
                if (letter < '0' || letter > '9')
                {
                    return false;
                }
            }
            return text.Length > 0;
        }

        private static bool StartsLikeScale(string digits)
        {
            return digits.Length > 1 && digits[0] == '2' && digits[1] >= '1';
        }

        private static int ScaleValue(string code)
        {
            return int.Parse(code.Substring(7, 5));
        }

        /// <summary>Koniec kodu to cena w groszach: tylko 24 i tylko, gdy przełącznik nie mówi, że to waga.</summary>
        private static bool ScalePrice(string code, bool weightIn24)
        {
            return code[1] == '4' && !weightIn24;
        }

        /// <summary>Numery artykułów z indeksu, których klucz jest w przedziale [from, to].</summary>
        private void Append(List<Match> found, long keys, long indexes, int size, long from, long to, string code)
        {
            int low = 0;
            int high = size;
            while (low < high)
            {
                int middle = low + (high - low) / 2;
                if (Key(keys, middle) < from)
                {
                    low = middle + 1;
                }
                else
                {
                    high = middle;
                }
            }
            for (int i = low; i < size && found.Count < ResultLimit && Key(keys, i) <= to; i++)
            {
                file.Seek(indexes + 4L * i, SeekOrigin.Begin);
                int index = Int();
                bool known = false;
                foreach (Match match in found)
                {
                    known = known || match.Index == index;
                }
                if (known)
                {
                    continue;
                }
                Match added = new Match(index, code);
                if (keys == eanKeys && code.Length > 0)
                {
                    file.Seek(eanNumerators + 4L * i, SeekOrigin.Begin);
                    added.Numerator = Math.Max(1, Int());
                    file.Seek(eanDenominators + 4L * i, SeekOrigin.Begin);
                    added.Denominator = Math.Max(1, Int());
                }
                found.Add(added);
            }
        }

        /// <summary>
        /// Ilość z etykiety wagi w kg, jak we wprowadzaniu danych: przy 24 cena z etykiety przez cenę kilograma (z
        /// weightIn24 waga), przy 21-23 i 25-29 waga w gramach. Pusta, gdy artykuł nie ma ceny.
        /// </summary>
        public static string ScaleQuantity(string code, Article article, bool weightIn24)
        {
            int value = ScaleValue(code);
            if (!ScalePrice(code, weightIn24))
            {
                return ProtocolLine.Number(value / 1000m);
            }
            string price = article.PriceOn(DateTime.Today);
            if (price.Length == 0)
            {
                return "";
            }
            decimal kilogram = decimal.Parse(price, CultureInfo.InvariantCulture);
            return kilogram <= 0 ? "" : ProtocolLine.Number(decimal.Round(value / 100m / kilogram, 3));
        }

        /// <summary>Co mówi etykieta: „Etykieta 49,20 zł = 1,23 kg” albo „Etykieta 5 kg”.</summary>
        public static string ScaleNote(string code, Article article, bool weightIn24)
        {
            string quantity = ScaleQuantity(code, article, weightIn24);
            string weight = quantity.Length == 0 ? "brak ceny kg" : Theme.Quantity(quantity) + " kg";
            return ScalePrice(code, weightIn24)
                ? "Etykieta " + Theme.Money(ProtocolLine.Number(ScaleValue(code) / 100m)) + " = " + weight
                : "Etykieta " + weight;
        }

        private long Key(long keys, int position)
        {
            file.Seek(keys + 8L * position, SeekOrigin.Begin);
            Fill(number, 8);
            return BitConverter.ToInt64(number, 0);
        }

        /// <summary>Szuka w tekstach nazw po kolei; linia = artykuł.</summary>
        private List<Match> FindText(string query)
        {
            List<Match> found = new List<Match>();
            List<byte[]> words = new List<byte[]>();
            foreach (string word in Plain(query).Split(' '))
            {
                if (word.Length > 0)
                {
                    words.Add(Encoding.ASCII.GetBytes(word));
                }
            }
            if (words.Count == 0)
            {
                return found;
            }
            byte[][] patterns = words.ToArray();
            byte[] buffer = new byte[ChunkSize];
            int kept = 0;
            int line = 0;
            int left = searchSize;
            file.Seek(search, SeekOrigin.Begin);
            while (left > 0 || kept > 0)
            {
                int wanted = Math.Min(buffer.Length - kept, left);
                int read = wanted == 0 ? 0 : file.Read(buffer, kept, wanted);
                if (read <= 0)
                {
                    break;
                }
                left -= read;
                int filled = kept + read;
                int start = 0;
                for (int i = kept; i < filled; i++)
                {
                    if (buffer[i] != 10)
                    {
                        continue;
                    }
                    if (Matches(buffer, start, i, patterns))
                    {
                        found.Add(new Match(line, ""));
                        if (found.Count >= ResultLimit)
                        {
                            return found;
                        }
                    }
                    line++;
                    start = i + 1;
                }
                kept = filled - start;
                Buffer.BlockCopy(buffer, start, buffer, 0, kept);
            }
            return found;
        }

        private static bool Matches(byte[] buffer, int start, int end, byte[][] patterns)
        {
            for (int p = 0; p < patterns.Length; p++)
            {
                byte[] pattern = patterns[p];
                int last = end - pattern.Length;
                byte head = pattern[0];
                bool matched = false;
                for (int i = start; i <= last && !matched; i++)
                {
                    if (buffer[i] != head)
                    {
                        continue;
                    }
                    int k = 1;
                    while (k < pattern.Length && buffer[i + k] == pattern[k])
                    {
                        k++;
                    }
                    matched = k == pattern.Length;
                }
                if (!matched)
                {
                    return false;
                }
            }
            return true;
        }

        /// <summary>Jak CollectorCatalogFile.searchText: wielkie litery bez polskich znaków.</summary>
        private static string Plain(string text)
        {
            const string polish = "ĄĆĘŁŃÓŚŹŻ";
            const string ascii = "ACELNOSZZ";
            StringBuilder result = new StringBuilder();
            foreach (char letter in text.ToUpper())
            {
                int at = polish.IndexOf(letter);
                result.Append(at >= 0 ? ascii[at] : letter < ' ' || letter > '~' ? '?' : letter);
            }
            return result.ToString();
        }

        private static DateTime Minute(string value)
        {
            return value.Length != 12 ? DateTime.MinValue
                : DateTime.ParseExact(value, "yyyyMMddHHmm", CultureInfo.InvariantCulture);
        }

        private int Int()
        {
            Fill(number, 4);
            return BitConverter.ToInt32(number, 0);
        }

        private byte[] Bytes(int length)
        {
            if (length < 0 || length > file.Length)
            {
                throw new InvalidDataFileException();
            }
            byte[] result = new byte[length];
            Fill(result, length);
            return result;
        }

        private void Fill(byte[] target, int length)
        {
            int at = 0;
            while (at < length)
            {
                int read = file.Read(target, at, length - at);
                if (read <= 0)
                {
                    throw new InvalidDataFileException();
                }
                at += read;
            }
        }

        private static string Text(byte[] bytes)
        {
            return Encoding.UTF8.GetString(bytes, 0, bytes.Length);
        }
    }
}
