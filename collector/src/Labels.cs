using System;
using System.Globalization;
using System.IO;
using System.Reflection;
using System.Text;

namespace Intermanage.Collector
{
    /// <summary>
    /// Czcionka ceny na cenówce (od 1.8.3): DejaVu Sans Bold okrojona do cyfr, kropki, przecinka, „z” i „ł”
    /// (collector/res/IMCENA.TTF, licencja DejaVu-LICENSE.txt obok; nowy znak = nowe okrojenie fontTools z
    /// backend/src/main/resources/fonts/DejaVuSans-Bold.ttf). Prawdziwie gruba czcionka zamiast podwójnego druku czcionki 0,
    /// a szerokości znaków są znane z pliku, więc grosze stoją dokładnie za złotymi. Plik idzie do pamięci drukarki (E:)
    /// tylko, gdy jej tam nie ma (^HW, raz na uruchomienie programu, Printer.FontSent), a bez niej w drukarce cena idzie
    /// czcionką 0 (Printer.FontReady), żeby cenówka nigdy nie wyszła bez ceny.
    /// </summary>
    internal static class LabelFont
    {
        /// <summary>
        /// Plik w drukarce. Od 1.11.3 wysyłany jak w eMEA (~DUE:IMP000.TTF,rozmiar,hex), które na tych drukarkach drukuje
        /// cenę własną czcionką; ~DY z 1.8.3-1.8.6 dawał cenówki bez ceny.
        /// </summary>
        public const string File = "E:IMCENA.TTF";
        /// <summary>
        /// Czcionka ceny eMEA (Impact, collector/res/IMP000.TTF = emea/emea/impact.ttf, 136 kB) pod tą samą nazwą co w eMEA,
        /// więc drukarka, której czcionkę wysłało eMEA, jej nie dostaje drugi raz. Od 1.11.4 kolektor wysyła ją sam
        /// (decyzja właściciela: ryzyko licencji Microsoftu przyjęte, tak jak w eMEA).
        /// </summary>
        public const string EmeaFile = "E:IMP000.TTF";
        /// <summary>Lista plików czcionki w drukarce; odpowiedź kończy się wierszem „… bytes free”.</summary>
        public const string Directory = "^XA^HWE:IMCENA.TTF^XZ";

        /// <summary>Czy odpowiedź ^HW ma plik czcionki.</summary>
        public static bool Listed(string directory)
        {
            // Sama nazwa, a nie jej początek: 1.8.3 mógł zostawić plik pod inną nazwą (np. IMCENA.TTF.TTF), a 1.8.4 brał
            // go za dobry i nie wysyłał czcionki jeszcze raz.
            string text = directory.ToUpper();
            int at = text.IndexOf("IMCENA.TTF");
            while (at >= 0)
            {
                int after = at + "IMCENA.TTF".Length;
                if (after >= text.Length || text[after] != '.')
                {
                    return true;
                }
                at = text.IndexOf("IMCENA.TTF", after);
            }
            return false;
        }

        /// <summary>Czy lista plików (^HW) ma czcionkę ceny eMEA (IMP000.TTF).</summary>
        public static bool ListedEmea(string directory)
        {
            return directory.ToUpper().IndexOf("IMP000.TTF") >= 0;
        }

        /// <summary>Usunięcie wszystkich plików czcionki ceny w drukarce (też pod złą nazwą z 1.8.3).</summary>
        public const string Delete = "^XA^IDE:IMCENA*.*^XZ";
        /// <summary>Wszystkie pliki w pamięci E: drukarki (test ceny).</summary>
        public const string AllFiles = "^XA^HWE:*.*^XZ";

        /// <summary>Szerokości znaków jako część wysokości czcionki (hmtx / unitsPerEm 2048).</summary>
        public const decimal Digit = 0.6958m;
        public const decimal Dot = 0.3799m;
        /// <summary>Wysokość cyfr jako część wysokości czcionki (1493 / 2048).</summary>
        public const decimal DigitHeight = 0.729m;

        /// <summary>
        /// Szerokość znaku ceny jako część wysokości czcionki: Impact z eMEA (hmtx / unitsPerEm 2048 z emea/emea/impact.ttf,
        /// cyfry mają różne szerokości) albo nasza (cyfry równe).
        /// </summary>
        public static decimal Em(char c, PriceFont font)
        {
            if (font == PriceFont.Emea)
            {
                return EmeaEm(c) * EmeaSpread;
            }
            // Nasza czcionka: na drukarce wychodzi szerzej niż z pliku (1.11.4: grosze wchodziły na złote), więc z zapasem.
            if (c >= '0' && c <= '9')
            {
                return Digit * OwnSpread;
            }
            return (c == '.' ? Dot : 0.7m) * OwnSpread;
        }

        /// <summary>
        /// Zapas szerokości Impactu na drukarce: 1.11.4 drukował złote szerzej niż z hmtx i grosze wchodziły na złote
        /// (5.99, 37.99, 1234.99 z 30.11.2026). Do poprawki, gdy znaki dalej na siebie wchodzą albo stoją za daleko.
        /// </summary>
        private const decimal EmeaSpread = 1.3m;

        private static decimal EmeaEm(char c)
        {
            switch (c)
            {
                case '0': return 0.5361m;
                case '1': return 0.3809m;
                case '2': return 0.5020m;
                case '3': return 0.5303m;
                case '4': return 0.4995m;
                case '5': return 0.5366m;
                case '6': return 0.5415m;
                case '7': return 0.3916m;
                case '8': return 0.5347m;
                case '9': return 0.5415m;
                case '.': return 0.1846m;
                case 'z': return 0.3511m;
                case 'ł': return 0.2856m;
                case '/': return 0.3955m;
                case 's': return 0.4707m;
                case 't': return 0.3047m;
                case 'k': return 0.4780m;
                case 'g': return 0.5186m;
                case 'l': return 0.2739m;
                default: return 0.55m;
            }
        }

        /// <summary>Zapas szerokości naszej czcionki na drukarce (do poprawki, gdy znaki dalej na siebie wchodzą).</summary>
        private const decimal OwnSpread = 1.25m;

        /// <summary>Szerokość napisu w punktach przy szerokości czcionki fontWidth.</summary>
        public static int Width(string text, PriceFont font, int fontWidth)
        {
            decimal em = 0;
            foreach (char c in text)
            {
                em += Em(c, font);
            }
            return (int)decimal.Round(em * fontWidth, 0);
        }

        /// <summary>~DU jak w eMEA: nasza czcionka (IMCENA.TTF) szesnastkowo.</summary>
        public static byte[] Download()
        {
            return DownloadOf("IMCENA.TTF", File);
        }

        /// <summary>~DU czcionki eMEA (IMP000.TTF, ok. 270 kB szesnastkowo; wysyłka Bluetooth trwa kilkanaście sekund).</summary>
        public static byte[] DownloadEmea()
        {
            return DownloadOf("IMP000.TTF", EmeaFile);
        }

        /// <summary>
        /// ^XA~DU&lt;plik&gt;,&lt;rozmiar&gt;,&lt;hex&gt;^XZ z zasobu programu (bez trzymania w pamięci: tylko na czas wysyłki).
        /// Szesnastkowo, bo bajty pliku drukarka wzięłaby za polecenia.
        /// </summary>
        private static byte[] DownloadOf(string resource, string file)
        {
            byte[] bytes;
            using (Stream stream = Assembly.GetExecutingAssembly().GetManifestResourceStream(resource))
            {
                bytes = new byte[stream.Length];
                int read = 0;
                while (read < bytes.Length)
                {
                    read += stream.Read(bytes, read, bytes.Length - read);
                }
            }
            string head = "^XA~DU" + file + "," + bytes.Length + ",";
            byte[] result = new byte[head.Length + bytes.Length * 2 + 3];
            int at = 0;
            foreach (char c in head)
            {
                result[at++] = (byte)c;
            }
            const string hex = "0123456789ABCDEF";
            foreach (byte b in bytes)
            {
                result[at++] = (byte)hex[b >> 4];
                result[at++] = (byte)hex[b & 15];
            }
            result[at++] = (byte)'^';
            result[at++] = (byte)'X';
            result[at++] = (byte)'Z';
            return result;
        }
    }

    /// <summary>
    /// Czcionka ceny na cenówce: Emea = Impact wysłany do drukarki przez eMEA (E:IMP000.TTF, wygląda najlepiej, od 1.11.4
    /// pierwszy wybór), Own = nasza (LabelFont, wysyłana przez kolektor), Printer = czcionka 0 drukarki (gdy nie ma żadnej).
    /// </summary>
    internal enum PriceFont
    {
        Printer,
        Own,
        Emea,
    }

    /// <summary>Dane cenówki w chwili wydruku.</summary>
    internal sealed class PriceLabel
    {
        public string Name = "";
        public string Brand = "";
        public decimal Price;
        /// <summary>Jednostka sprzedaży w prawym rogu: „Szt” albo „kg” (towar na wagę).</summary>
        public string SaleUnit = "Szt";
        /// <summary>„CENA ZA kg 151.96zł”; pusty = bez ceny jednostkowej.</summary>
        public string UnitPrice = "";
        public string Ean = "";
        /// <summary>Kaucja za opakowanie (doliczana na kasie, nie wchodzi w cenę); 0 = bez.</summary>
        public decimal Deposit;
        /// <summary>Kaucja jest za sztukę wielopaku (czteropak: 0,50 zł za każdą puszkę), a nie za całą cenówkę.</summary>
        public bool DepositPerPiece;
        public DateTime PrintedOn = DateTime.Today;

        /// <summary>
        /// Cenówka artykułu z kartoteki na dziś z ceną zwykłą, także w promocji (na małych cenówkach promocji nie drukujemy,
        /// od 1.8.7); null, gdy nie ma ceny. Zeskanowany kod
        /// z multikodów (puszka z czteropaka) daje nazwę, cenę i kaucję tego kodu i jego EAN na kodzie kreskowym;
        /// główny EAN, ITM8 albo nazwa: dane z kartoteki.
        /// </summary>
        public static PriceLabel Of(Article article, Match match)
        {
            string price = article.RegularOn(DateTime.Today);
            if (Theme.IsNegativeOrZero(price))
            {
                return null;
            }
            PriceLabel label = new PriceLabel();
            label.Brand = article.Brand;
            LabelCode code = match == null || match.ScaleCode.Length > 0 ? null : article.CodeFor(match.Code);
            decimal articlePrice = Parse(price);
            string deposit = article.Deposit;
            decimal contentShare = 1;
            if (code == null)
            {
                label.Name = article.Name;
                label.Price = articlePrice;
                label.Ean = article.Ean;
                // Wielopak bez własnej kaucji (czteropak ma w danych kod 0): kaucja sztuki, na cenówce za sztukę.
                // Własna kaucja opakowania (skrzynka: transporter 15 zł) jest za całość, bez „/szt.”.
                if (article.Multipack > 1 && DepositValue(deposit) <= 0)
                {
                    deposit = article.PieceDeposit();
                    label.DepositPerPiece = true;
                }
            }
            else
            {
                label.Name = code.Name.Length > 0 ? code.Name : article.Name;
                label.Price = decimal.Round(articlePrice * code.Multiplier, 2);
                label.Ean = match.Code;
                deposit = code.Deposit;
                // Zawartość sztuki z przelicznika opakowań (puszka z czteropaka: 1/4 zawartości czteropaku).
                contentShare = (decimal)match.Numerator / match.Denominator;
            }
            label.Deposit = DepositValue(deposit);
            // Jednostka z multikodów: kod zeskanowany (puszka, karton, kod na kg), a główny EAN, ITM8 i nazwa jednostka
            // głównego EAN-u. Kod z etykiety wagi i nieznana jednostka: jak dotąd z kartoteki (A.Wa = kg).
            string saleUnit = match != null && match.ScaleCode.Length > 0 ? ""
                : code != null ? code.SaleUnit : article.MainSaleUnit;
            Measure(label, article.Unit, article.NetContent, contentShare, saleUnit);
            return label;
        }

        /// <summary>Wartość z „wartość;nazwa”; brak = 0.</summary>
        private static decimal DepositValue(string deposit)
        {
            if (deposit == null || deposit.Length == 0)
            {
                return 0;
            }
            int at = deposit.IndexOf(';');
            try
            {
                return Parse(at < 0 ? deposit : deposit.Substring(0, at));
            }
            catch (FormatException)
            {
                return 0;
            }
        }

        /// <summary>Cenówka próbna: ta sama co na wzorze ze sklepu, żeby dało się je porównać.</summary>
        public static PriceLabel Sample()
        {
            PriceLabel label = new PriceLabel();
            label.Name = "KAWA BRAZIL SANTOS 250G M.";
            label.Brand = "VASPIATTA";
            label.Price = 37.99m;
            label.UnitPrice = "CENA ZA kg 151.96zł";
            label.Ean = "5906660548089";
            return label;
        }

        /// <summary>
        /// Cena jednostkowa jak na cenówkach sklepu: za kg albo l z zawartości, towar na wagę (A.Wa) za kg, reszta za szt.
        /// </summary>
        private static void Measure(PriceLabel label, string unit, string netContent, decimal contentShare,
            string saleUnit)
        {
            string sold = (saleUnit ?? "").Trim().ToLower();
            if (sold == "kg" || sold == "l")
            {
                // Kod sprzedawany na kg albo l: cena kodu jest już za kg / l.
                label.SaleUnit = sold;
                label.UnitPrice = "CENA ZA " + sold + " " + Money(label.Price) + "zł";
                return;
            }
            if (sold != "szt" && unit.Trim().ToLower() == "a.wa")
            {
                label.SaleUnit = "kg";
            }
            label.UnitPrice = UnitPriceOf(label.Price, sold == "szt" && unit.Trim().ToLower() == "a.wa" ? "" : unit,
                netContent, contentShare);
        }

        /// <summary>
        /// „CENA ZA kg 151.96zł” dla ceny sztuki: za kg albo l z zawartości (część zawartości dla kodu z multikodów),
        /// towar na wagę (A.Wa) za kg, reszta za szt. Wspólne dla cenówki i naklejki z przeceną.
        /// </summary>
        public static string UnitPriceOf(decimal price, string unit, string netContent, decimal contentShare)
        {
            string kind = unit.Trim().ToLower();
            if (kind == "a.wa")
            {
                return "CENA ZA kg " + Money(price) + "zł";
            }
            decimal content = netContent.Length == 0 ? 0 : Parse(netContent);
            string per = kind == "kg" || kind == "g" ? "kg" : kind == "l" || kind == "ml" ? "l" : "";
            if (kind == "g" || kind == "ml")
            {
                content = content / 1000m;
            }
            content = content * contentShare;
            if (per.Length == 0 || content <= 0)
            {
                return "CENA ZA szt. " + Money(price) + "zł";
            }
            return "CENA ZA " + per + " " + Money(price / content) + "zł";
        }

        public static decimal Parse(string value)
        {
            return decimal.Parse(value.Replace(',', '.'), CultureInfo.InvariantCulture);
        }

        /// <summary>Kwota z kropką, jak na cenówkach sklepu: 37.99.</summary>
        public static string Money(decimal value)
        {
            return decimal.Round(value, 2).ToString("0.00", CultureInfo.InvariantCulture);
        }
    }

    /// <summary>
    /// Cenówka w ZPL na etykietę 52 × 38 mm (realnie ok. 51,5 × 37,5 mm, z marginesem 2 mm), w układzie cenówek sklepu:
    /// nazwa, marka, wielka cena (złote, mniejsze grosze z kropką i „zł”), pod nią EAN, kod kreskowy i data, po prawej
    /// jednostka i cena za kg / l / szt. Układ w punktach 203 dpi (8 na mm) przeliczany do rozdzielczości drukarki.
    /// Polskie litery przez ^CI28 (UTF-8) i czcionkę 0. Obrót o 180° (^POI): bez niego cenówka wychodziła do góry
    /// nogami.
    /// </summary>
    internal static class LabelZpl
    {
        public const decimal WidthMm = 51.5m;
        public const decimal HeightMm = 37.5m;
        public const decimal MarginMm = 2m;
        private const int BaseDpi = 203;
        /// <summary>Pole na treść przy 203 dpi: (51,5 − 2 × 2) × 8 i (37,5 − 2 × 2) × 8.</summary>
        private const int Width = 380;

        /// <summary>
        /// Cena czcionką z pliku w drukarce (Impact z eMEA albo nasza). Wyłączona w 1.8.5-1.11.3 (puste cenówki w 1.8.3
        /// i 1.8.4); test 1.11.3 pokazał, że winne było wysyłanie przez ~DY: przez ~DU (jak eMEA) drukuje się. Od 1.11.4.
        /// </summary>
        public const bool UseOwnFont = true;

        /// <summary>
        /// Cena czcionką 0 jak w 1.8.2 (^FT, złote od lewej, podwójny druk dla grubości), z większym odstępem groszy:
        /// przy 0,6 szerokości cyfry kropka chowała się pod jedną cyfrą (5.99), a dwie cyfry stały dobrze, więc dochodzi
        /// stały odstęp zamiast większej szerokości cyfry.
        /// </summary>
        private const decimal Font0Advance = 0.6m;
        private const int Font0CentsGap = 14;

        /// <summary>Wysokość i największa szerokość nazwy (czcionka 0); 30 znaków zmieści się przy szerokości 20.</summary>
        private const int NameHeight = 30;
        private const int NameWidth = 22;
        /// <summary>Linia dołu ceny (złote i grosze stoją na niej razem).</summary>
        private const int PriceBase = 172;
        /// <summary>Prawy brzeg ceny: dalej kolumna jednostki i ceny za kg (ok. 11 mm).</summary>
        private const int PriceRight = 288;
        /// <summary>Góra i wysokość kresek kodu kreskowego (EAN-13 ^BY2 = 190 punktów szerokości).</summary>
        private const int BarcodeTop = 184;
        private const int BarcodeHeight = 44;
        /// <summary>
        /// Wysokość i szerokość czcionki ceny (^A@) w punktach 203 dpi: [0] złote, [1] grosze z kropką, [2] „zł”.
        /// Impact (eMEA) jak w szablonie eMEA cn_52x38 (110/100, 90/100, 50/40), powiększony do miejsca na naszej cenówce;
        /// nasza czcionka zwężona jak dawna czcionka 0. Do poprawek wielkości ceny: te liczby.
        /// </summary>
        private static readonly int[] EmeaHeights = { 150, 92, 44 };
        private static readonly int[] EmeaWidths = { 136, 92, 40 };
        private static readonly int[] OwnHeights = { 140, 84, 38 };
        private static readonly int[] OwnWidths = { 96, 58, 30 };
        /// <summary>Odstęp między złotymi a kropką groszy i między groszami a „zł/szt”.</summary>
        private const int PriceGap = 10;

        /// <summary>
        /// Cena czcionką 0, gdy drukarka nie ma pliku LabelFont (nie przyjęła go): jak w 1.8.2, ale bez podwójnego druku,
        /// a szerokość cyfry to szacunek z zapasem (złote i tak wyrównane do prawej przed kropką).
        /// </summary>
        private const int Font0WholeHeight = 150;
        private const int Font0WholeWidth = 96;
        private const int Font0CentsHeight = 96;
        private const int Font0CentsWidth = 60;

        /// <summary>
        /// Cenówka w ZPL. Przesunięcia wydruku (^LS, ^LT) nie ma w cenówce: trzyma je drukarka (Menu, Drukarka), bo
        /// zależą od drukarki i rolki, a nie od kolektora.
        /// </summary>
        /// <summary>
        /// Test ceny (ekran drukarki, klawisz 9; od 1.11.3): najpierw etykieta z czterema sposobami druku 5.99, każdy
        /// z numerem: 1 czcionka drukarki, 2 własna czcionka wysłana jak w eMEA (~DU) i ustawiona jak w eMEA (^FO),
        /// 3 ta sama przez ^FT (jak cenówki 1.8.3-1.8.4, które wychodziły bez ceny), 4 czcionka Impact z eMEA (E:IMP000.TTF,
        /// jest tylko w drukarce, z której drukowało eMEA). Potem dwie cenówki próbne (5.99 i 1234.99) do sprawdzenia układu.
        /// </summary>
        public static string PriceTest(int dpi, PriceFont font)
        {
            return FontTest(dpi) + Samples(dpi, font);
        }

        private static string FontTest(int dpi)
        {
            Zpl z = new Zpl(dpi <= 0 ? BaseDpi : dpi, MarginMm, MarginMm);
            StringBuilder s = z.Text;
            s.Append("^XA^CI28^POI^MMT^LH0,0");
            s.Append("^PW").Append(z.Mm(WidthMm)).Append("^LL").Append(z.Mm(HeightMm));
            string[] names = { "1 drukarki", "2 IMCENA ^FO", "3 IMCENA ^FT", "4 IMP000 eMEA" };
            string[] fonts = { "", LabelFont.File, LabelFont.File, LabelFont.EmeaFile };
            for (int i = 0; i < names.Length; i++)
            {
                int y = 6 + i * 64;
                z.Block(0, y + 20, 150, 1, 20, 16, 'L', names[i]);
                z.TestField(160, y, fonts[i], 56, 44, i != 2, "5.99 zł");
            }
            s.Append("^PQ1^XZ");
            return s.ToString();
        }

        private static string Samples(int dpi, PriceFont font)
        {
            PriceLabel shortPrice = PriceLabel.Sample();
            shortPrice.Name = "ŻÓŁĆ GĘŚLĄ JAŹŃ TEST 1KG";
            shortPrice.Brand = "ĄĆĘŁŃÓŚŹŻ ąćęłńóśźż";
            shortPrice.Price = 5.99m;
            shortPrice.SaleUnit = "kg";
            shortPrice.UnitPrice = "CENA ZA kg 5.99zł";
            shortPrice.Deposit = 0.50m;
            PriceLabel longPrice = PriceLabel.Sample();
            longPrice.Name = "BARDZO DŁUGA NAZWA ARTYKUŁU 30Z";
            longPrice.Price = 1234.99m;
            return Build(shortPrice, dpi, font) + Build(longPrice, dpi, font);
        }

        /// <summary>font: czcionka ceny, którą drukarka ma w pamięci (PriceFont).</summary>
        public static string Build(PriceLabel label, int dpi, PriceFont font)
        {
            Zpl z = new Zpl(dpi <= 0 ? BaseDpi : dpi, MarginMm, MarginMm);
            StringBuilder s = z.Text;
            s.Append("^XA^CI28^POI^MMT^LH0,0");
            s.Append("^PW").Append(z.Mm(WidthMm)).Append("^LL").Append(z.Mm(HeightMm));

            // Układ w punktach 203 dpi, pole treści 380 × 268 (etykieta bez marginesu 2 mm z każdej strony):
            //   y   0-24   nazwa (jedna linia)          y 28-48 marka
            //   y  52-176  cena po lewej (do x = PriceRight), po prawej kolumna jednostki i ceny za kg / l / szt.
            //   y 182-238  kod kreskowy (kreski 44, paski skrajne EAN-13 schodzą ok. 10 punktów niżej)
            //   y 244-262  EAN cyframi pod kodem, data po prawej (nie pod kodem, więc kreski jej nie przecinają)
            // Przesunięcie całości (gdy wydruk nie trafia w etykietę) ustawia się w drukarce: Menu, Drukarka, 4/6/8/2.
            // Nazwa jak największa, ale 30 znaków (limit nazwy) musi zmieścić się w jednej linii: czcionka 0 ma znak
            // ok. 0,6 szerokości czcionki, więc szerokość z długości nazwy, najwyżej NameWidth.
            int nameLength = Math.Max(1, (label.Name ?? "").Length);
            int nameWidth = Math.Min(NameWidth, (int)(Width / (nameLength * 0.62m)));
            z.Block(0, 0, Width, 1, NameHeight, nameWidth, 'L', label.Name);
            z.Block(0, NameHeight + 4, Width, 1, 20, 16, 'L', label.Brand);

            // Cena czcionką LabelFont (OwnFontPrice), a bez niej w drukarce czcionką 0; części na wspólnej linii dołu (^FT).
            string money = PriceLabel.Money(label.Price);
            int dot = money.IndexOf('.');
            string whole = money.Substring(0, dot);
            string cents = money.Substring(dot);
            if (font == PriceFont.Printer)
            {
                // Złote jak najszersze, ale cała cena (złote, grosze, „zł”) musi się zmieścić przed kolumną jednostki.
                int wholeWidth0 = Font0WholeWidth;
                while (wholeWidth0 > Font0WholeWidth / 2 && Font0PriceWidth(whole, cents, wholeWidth0) > PriceRight)
                {
                    wholeWidth0 -= 4;
                }
                int x0 = 0;
                z.Bold(x0, PriceBase, Font0WholeHeight, wholeWidth0, whole);
                x0 += (int)(whole.Length * wholeWidth0 * Font0Advance) + Font0CentsGap;
                z.Bold(x0, PriceBase, Font0CentsHeight, Font0CentsWidth, cents);
                x0 += (int)((cents.Length - 0.5m) * Font0CentsWidth * Font0Advance) + 4;
                // „zł” małe, na linii dołu ceny.
                z.Bold(x0, PriceBase, 36, 30, "zł");
            }
            else if (font == PriceFont.Emea)
            {
                EmeaPrice(z, label.Price, "zł/" + (label.SaleUnit ?? "szt").ToLower());
            }
            else
            {
                FilePrice(z, whole, cents, "zł/" + (label.SaleUnit ?? "szt").ToLower(), font);
            }

            // Prawa kolumna obok ceny: „CENA ZA kg” i kwota w osobnych liniach (jednostka sprzedaży stoi przy cenie,
            // a przy cenie czcionką 0 dalej tutaj).
            int column = PriceRight + 4;
            if (font == PriceFont.Printer)
            {
                z.Block(column, 60, Width - column, 1, 40, 32, 'R', label.SaleUnit);
            }
            string unitPrice = label.UnitPrice ?? "";
            int split = unitPrice.LastIndexOf(' ');
            z.Block(column - 20, 112, Width - column + 20, 1, 18, 14, 'R', split > 0 ? unitPrice.Substring(0, split) : "");
            z.Block(column - 20, 134, Width - column + 20, 1, 24, 18, 'R', split > 0 ? unitPrice.Substring(split + 1) : unitPrice);

            // Kod kreskowy z lewej, EAN cyframi pod nim (pod paskami skrajnymi), data i kaucja po prawej.
            z.Barcode(0, BarcodeTop, BarcodeHeight, label.Ean);
            z.Block(0, 244, 200, 1, 18, 14, 'L', label.Ean);
            if (label.Deposit > 0)
            {
                string deposit = "+ KAUCJA " + PriceLabel.Money(label.Deposit) + "zł"
                    + (label.DepositPerPiece ? "/szt." : "");
                // Obok kodu kreskowego jest ok. 22 mm: dłuższy napis (15.00zł/szt.) węższą czcionką.
                z.Block(204, 196, Width - 204, 1, 20, deposit.Length > 18 ? 13 : 16, 'R', deposit);
            }
            z.Block(204, 244, Width - 204, 1, 18, 14, 'R',
                label.PrintedOn.ToString("dd.MM.yyyy", CultureInfo.InvariantCulture));
            s.Append("^PQ1^XZ");
            return s.ToString();
        }

        /// <summary>Szerokość ceny czcionką 0 (złote, odstęp, grosze, „zł”) w punktach, jak liczy ją Build.</summary>
        private static int Font0PriceWidth(string whole, string cents, int wholeWidth)
        {
            return (int)(whole.Length * wholeWidth * Font0Advance) + Font0CentsGap
                + (int)((cents.Length - 0.5m) * Font0CentsWidth * Font0Advance) + 4 + (int)(2 * 30 * Font0Advance) + 4;
        }

        /// <summary>
        /// Cena czcionką z pliku w drukarce (od 1.11.4): złote od lewej, za nimi grosze z kropką i małe „zł” górą równo
        /// z groszami; złote i grosze na wspólnej linii dołu PriceBase (^FT, sposób 3 z testu 1.11.3). Położenie groszy
        /// liczy się z szerokości znaków czcionki (LabelFont.Em), a złote i grosze zwężają się, aż cała cena zmieści się
        /// przed kolumną jednostki (x = PriceRight). Wielkość ceny: EmeaHeights / EmeaWidths albo OwnHeights / OwnWidths.
        /// </summary>
        private static void FilePrice(Zpl z, string whole, string cents, string unit, PriceFont font)
        {
            bool emea = font == PriceFont.Emea;
            string file = emea ? LabelFont.EmeaFile : LabelFont.File;
            int[] heights = emea ? EmeaHeights : OwnHeights;
            int[] widths = (int[])(emea ? EmeaWidths : OwnWidths).Clone();
            while (widths[0] > heights[0] / 3 && FilePriceWidth(whole, cents, unit, font, widths) > PriceRight)
            {
                widths[0] -= 4;
                widths[1] = Math.Max(widths[1] - 2, heights[1] / 3);
            }
            // Złote wyrównane do prawej w polu kończącym się przed kropką (^FB …,R): szerokość liczy wtedy drukarka.
            // Szacunek z LabelFont.Em zawodził przy zwężonym Impakcie (drukarka rysuje cyfry szerzej niż szerokość
            // czcionki × hmtx), więc grosze z kropką wchodziły na złote (37.99, 0.80 z 1.12.2026). Za szeroko wydrukowane
            // złote wyjdą teraz w lewo, w margines, a odstęp od groszy zostaje.
            int split = LabelFont.Width(whole, font, widths[0]);
            z.Price(file, 0, PriceBase, heights[0], widths[0], whole, split, 'R');
            int x = split + PriceGap;
            z.Price(file, x, PriceBase, heights[1], widths[1], cents, 0, 'L');
            x += LabelFont.Width(cents, font, widths[1]) + PriceGap;
            // „zł/szt” (albo „zł/kg”) małe, na tej samej linii dołu co cena.
            z.Price(file, x, PriceBase, heights[2], widths[2], unit, 0, 'L');
        }

        /// <summary>
        /// Szerokości cyfr Impactu w mm z eMEA (Transmisja.Common, nowy format etykiet 52 × 38, 200 dpi), zmierzone na
        /// drukarce: przy szerokości czcionki 140 (cena od 10 zł) i 180 (poniżej 10 zł), wysokość 160.
        /// </summary>
        private static readonly decimal[] EmeaDigitMm = { 9.25m, 6.75m, 8.75m, 9.25m, 8.75m, 9.25m, 9.5m, 6.75m, 9.25m, 9.5m };
        private static readonly decimal[] EmeaSmallDigitMm = { 12m, 9.25m, 12m, 12m, 12m, 12m, 12m, 9m, 12m, 12.25m };
        /// <summary>Koniec miejsca na cenę: dalej kolumna „CENA ZA kg” (od ok. x = 290).</summary>
        private const int EmeaPriceRight = 284;

        /// <summary>
        /// Cena Impactem jak w eMEA (cn_52x38.v3.ets i Transmisja.Common, od 1.11.8): złote z kropką w jednym polu („37.”,
        /// 160 × 140, a poniżej 10 zł × 180), grosze („99”, 90 × 100) 4 mm za ostatnią cyfrą, „zł/szt” (46 × 40) 13 mm
        /// + 1 mm za początkiem groszy; pola ^FO od góry, góra złotych, groszy i „zł” na tych samych wysokościach co w eMEA
        /// (68, 120, 148 punktów od góry etykiety). Szerokość cyfr z tabeli eMEA, a nie z pliku czcionki: wyliczenia
        /// z hmtx (1.11.4-1.11.7) wsadzały grosze w złote. eMEA wyrównuje cenę do prawego brzegu etykiety, u nas stoi od
        /// lewej (po prawej jest cena za kg), a za szeroka cena zwęża się (tylko szerokość czcionki, jak _width w eMEA).
        /// </summary>
        private static void EmeaPrice(Zpl z, decimal price, string unit)
        {
            int whole = (int)decimal.Truncate(price);
            int cents = (int)((price - whole) * 100m);
            string digits = whole.ToString(CultureInfo.InvariantCulture);
            bool small = price < 10m;
            decimal[] table = small ? EmeaSmallDigitMm : EmeaDigitMm;
            decimal digitsMm = 0;
            foreach (char c in digits)
            {
                digitsMm += table[c - '0'];
            }
            const decimal Dot = 8m; // punkty na mm przy 203 dpi
            decimal digitsWidth = digitsMm * Dot;
            decimal unitWidth = LabelFont.Width(unit, PriceFont.Emea, 40) / 1.3m;
            // eMEA: 4 mm na kropkę, 13 mm na grosze i 1 mm odstępu przed „zł”.
            decimal total = digitsWidth + 4 * Dot + 13 * Dot + Dot + unitWidth;
            decimal scale = total > EmeaPriceRight ? EmeaPriceRight / total : 1m;
            int top = -Zpl.MarginDots;
            int x = 0;
            z.PriceTop(LabelFont.EmeaFile, x, top + 68, 160, (int)((small ? 180 : 140) * scale), digits + ".");
            x += (int)((digitsWidth + 4 * Dot) * scale);
            z.PriceTop(LabelFont.EmeaFile, x, top + 120, 90, (int)(100 * scale),
                cents.ToString("00", CultureInfo.InvariantCulture));
            x += (int)((13 * Dot + Dot) * scale);
            z.PriceTop(LabelFont.EmeaFile, x, top + 148, 46, (int)(40 * scale), unit);
        }

        /// <summary>Szerokość ceny z pliku czcionki (złote, grosze, „zł” z odstępami) w punktach.</summary>
        private static int FilePriceWidth(string whole, string cents, string unit, PriceFont font, int[] widths)
        {
            return LabelFont.Width(whole, font, widths[0]) + PriceGap + LabelFont.Width(cents, font, widths[1]) + PriceGap
                + LabelFont.Width(unit, font, widths[2]);
        }

        /// <summary>Szerokość napisu w punktach: suma szerokości znaków (część em) razy szerokość czcionki.</summary>
        private static int Advance(decimal em, int fontWidth)
        {
            return (int)decimal.Round(em * fontWidth, 0);
        }

        private sealed class Zpl
        {
            public readonly StringBuilder Text = new StringBuilder();
            private readonly int dpi;
            private readonly int left;
            private readonly int top;

            public Zpl(int dpi, decimal leftMm, decimal topMm)
            {
                this.dpi = dpi;
                left = Mm(leftMm);
                top = Mm(topMm);
            }

            public int Mm(decimal mm)
            {
                return (int)decimal.Round(mm * dpi / 25.4m, 0);
            }

            private int D(int dots)
            {
                return (dots * dpi + BaseDpi / 2) / BaseDpi;
            }

            /// <summary>^FO z punktu układu (203 dpi) przesuniętego o początek treści.</summary>
            private StringBuilder At(int x, int y)
            {
                return Text.Append("^FO").Append(left + D(x)).Append(',').Append(top + D(y));
            }

            public void Block(int x, int y, int width, int lines, int height, int fontWidth, char align, string text)
            {
                if (text == null || text.Trim().Length == 0)
                {
                    return;
                }
                At(x, y)
                    .Append("^A0N,").Append(D(height)).Append(',').Append(D(fontWidth))
                    .Append("^FB").Append(D(width)).Append(',').Append(lines).Append(",0,").Append(align).Append(",0")
                    .Append("^FD").Append(Clean(text)).Append("^FS");
            }

            /// <summary>Napis stojący na linii dołu (^FT): y to dół liter, nie góra pola.</summary>
            public void Baseline(int x, int y, int height, int fontWidth, string text)
            {
                Text.Append("^FT").Append(left + D(x)).Append(',').Append(top + D(y))
                    .Append("^A0N,").Append(D(height)).Append(',').Append(D(fontWidth))
                    .Append("^FD").Append(Clean(text)).Append("^FS");
            }

            /// <summary>
            /// Pole testu ceny: pusty plik = czcionka 0, inaczej ^A@ z tym plikiem; topLeft = ^FO (góra pola, jak eMEA),
            /// inaczej ^FT (linia dołu na y + wysokość).
            /// </summary>
            public void TestField(int x, int y, string file, int height, int fontWidth, bool topLeft, string text)
            {
                Text.Append(topLeft ? "^FO" : "^FT").Append(left + D(x)).Append(',').Append(top + D(topLeft ? y : y + height));
                if (file.Length == 0)
                {
                    Text.Append("^A0N,").Append(D(height)).Append(',').Append(D(fontWidth));
                }
                else
                {
                    Text.Append("^A@N,").Append(D(height)).Append(',').Append(D(fontWidth)).Append(',').Append(file);
                }
                Text.Append("^FD").Append(Clean(text)).Append("^FS");
            }

            /// <summary>Napis na linii dołu wydrukowany dwa razy, drugi o 2 punkty w prawo: grubsze kreski.</summary>
            public void Bold(int x, int y, int height, int fontWidth, string text)
            {
                Baseline(x, y, height, fontWidth, text);
                Baseline(x + 2, y, height, fontWidth, text);
            }

            /// <summary>
            /// Część ceny czcionką z pliku w drukarce (^A@), stojąca na linii dołu y (^FT). Z box &gt; 0 napis jest
            /// wyrównany (align) w polu od x o tej szerokości (^FT z ^FB: linia dołu ostatniego wiersza pola).
            /// </summary>
            public void Price(string file, int x, int y, int height, int fontWidth, string text, int box, char align)
            {
                Text.Append("^FT").Append(left + D(x)).Append(',').Append(top + D(y))
                    .Append("^A@N,").Append(D(height)).Append(',').Append(D(fontWidth)).Append(',').Append(file);
                if (box > 0)
                {
                    Text.Append("^FB").Append(D(box)).Append(",1,0,").Append(align).Append(",0");
                }
                Text.Append("^FD").Append(Clean(text)).Append("^FS");
            }

            /// <summary>Margines treści w punktach 203 dpi (MarginMm), żeby położenia z eMEA liczyć od brzegu etykiety.</summary>
            public const int MarginDots = 16;

            /// <summary>Część ceny czcionką z pliku w drukarce (^A@), pole od góry (^FO), jak w szablonach eMEA.</summary>
            public void PriceTop(string file, int x, int y, int height, int fontWidth, string text)
            {
                At(x, y).Append("^A@N,").Append(D(height)).Append(',').Append(D(fontWidth)).Append(',').Append(file)
                    .Append("^FD").Append(Clean(text)).Append("^FS");
            }

            /// <summary>EAN-13 albo EAN-8 bez cyfr pod kodem (cyfry stoją nad nim); inny kod Code 128.</summary>
            public void Barcode(int x, int y, int height, string code)
            {
                if (code == null || code.Length == 0)
                {
                    return;
                }
                At(x, y).Append("^BY").Append(Math.Max(1, D(2)));
                if (code.Length == 13 && Catalog.IsDigits(code))
                {
                    Text.Append("^BEN,").Append(D(height)).Append(",N,N^FD").Append(code.Substring(0, 12));
                }
                else if (code.Length == 8 && Catalog.IsDigits(code))
                {
                    Text.Append("^B8N,").Append(D(height)).Append(",N,N^FD").Append(code.Substring(0, 7));
                }
                else
                {
                    Text.Append("^BCN,").Append(D(height)).Append(",N,N,N^FD").Append(Clean(code));
                }
                Text.Append("^FS");
            }

            /// <summary>^ i ~ są w ZPL poleceniami, więc nie mogą trafić do tekstu.</summary>
            private static string Clean(string text)
            {
                return text.Replace('^', ' ').Replace('~', ' ').Replace('\r', ' ').Replace('\n', ' ');
            }
        }
    }
}
