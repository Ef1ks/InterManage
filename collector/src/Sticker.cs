using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text;

namespace Intermanage.Collector
{
    /// <summary>
    /// Zapamiętane ustawienia naklejki (Druk cenówek, od 1.12.0): przecena w procentach od ceny na kasie, typ, przyczyna,
    /// ważność w dniach od dnia druku, ilość i „bez przeceny” / „bez ceny”. Z nimi każdy skan drukuje naklejkę od razu.
    /// </summary>
    internal sealed class StickerPreset
    {
        public int Percent;
        public string Kind = Sticker.Kinds[0];
        public string Reason = "";
        public int ValidDays;
        public int Count = 1;
        public bool WithoutMarkdown;
        public bool WithoutPrice;

        /// <summary>
        /// Dwie pierwsze cyfry multikodu przeceny (np. „50”, od 1.13.0): kolejne skany drukują naklejkę z multikodem
        /// artykułu o tym początku i jego ceną; pusty = główny EAN i przecena w procentach.
        /// </summary>
        public string CodePrefix = "";

        /// <summary>Ustawienia z wydrukowanej naklejki; procent zaokrąglony do całości.</summary>
        public static StickerPreset From(Sticker sticker)
        {
            StickerPreset preset = new StickerPreset();
            preset.WithoutMarkdown = sticker.WithoutMarkdown;
            preset.WithoutPrice = sticker.WithoutPrice;
            preset.Kind = sticker.Kind;
            preset.Reason = sticker.Reason;
            preset.Count = sticker.Count;
            preset.ValidDays = Math.Max(0, (sticker.ValidTo.Date - DateTime.Today).Days);
            if (!sticker.WithoutMarkdown && sticker.OldPrice > 0)
            {
                preset.Percent = (int)decimal.Round((sticker.OldPrice - sticker.NewPrice) / sticker.OldPrice * 100m, 0);
                preset.Percent = Math.Max(1, Math.Min(99, preset.Percent));
            }
            if (!sticker.WithoutMarkdown && sticker.FixedPrice)
            {
                preset.CodePrefix = sticker.Chosen.Prefix;
            }
            return preset;
        }

        /// <summary>Ustawia naklejkę artykułu; opis problemu albo pusty tekst.</summary>
        public string Apply(Sticker sticker)
        {
            sticker.WithoutMarkdown = WithoutMarkdown;
            sticker.WithoutPrice = WithoutPrice;
            sticker.Kind = Kind;
            sticker.Reason = Reason;
            sticker.Count = Count;
            sticker.ValidTo = DateTime.Today.AddDays(ValidDays);
            if (sticker.Code.Length == 0)
            {
                return "Artykuł nie ma kodu EAN.";
            }
            if (WithoutMarkdown)
            {
                return "";
            }
            if (CodePrefix.Length > 0)
            {
                foreach (StickerCode code in sticker.Codes)
                {
                    if (code.Markdown && code.Prefix == CodePrefix)
                    {
                        sticker.Choose(code);
                        return "";
                    }
                }
                return "Artykuł nie ma multikodu przeceny " + CodePrefix + "…, a kasa bez niego nie da ceny po przecenie.";
            }
            decimal price = EndingNine(sticker.OldPrice * (100 - Percent) / 100m);
            if (price <= 0 || price >= sticker.OldPrice)
            {
                return "Przecena " + Percent + "% od " + Sticker.Money(sticker.OldPrice) + " nie daje niższej ceny.";
            }
            sticker.NewPrice = price;
            return "";
        }

        /// <summary>
        /// Cena po przecenie z procentu w dół do najbliższej końcówki 9 gr (od 1.13.1): 5,99 zł −50% = 2,995 → 2,99,
        /// 4,20 → 4,19, 6,00 → 5,99. Wcześniej zwykłe zaokrąglenie dawało „okrągłe” ceny (3,00) zamiast 2,99.
        /// Poniżej 0,09 zł zwraca 0 (Apply odrzuca taką przecenę).
        /// </summary>
        public static decimal EndingNine(decimal exact)
        {
            long cents = (long)decimal.Truncate(exact * 100m);
            long nine = (cents + 1) / 10 * 10 - 1;
            return nine <= 0 ? 0 : nine / 100m;
        }

        /// <summary>Krótki opis na ekran: „−30%, PRZECENA, KRÓTKA DATA, ważne do jutra, 1 szt.”.</summary>
        public string Describe()
        {
            string copies = Count + " szt.";
            if (WithoutMarkdown)
            {
                return (WithoutPrice ? "bez ceny" : "bez przeceny") + ", " + copies;
            }
            string valid = ValidDays == 0 ? "ważne do dziś" : ValidDays == 1 ? "ważne do jutra"
                : "ważne " + ValidDays + " dni";
            string markdown = CodePrefix.Length > 0 ? "multikod " + CodePrefix + "…" : "taniej o " + Percent + "%";
            return markdown + ", " + Kind + (Reason.Length > 0 ? ", " + Reason : "") + ", " + valid
                + ", " + copies;
        }

        /// <summary>Zapamiętane ustawienia z kolektora albo null.</summary>
        public static StickerPreset Load()
        {
            string text = Settings.StickerPreset;
            if (text.Length == 0)
            {
                return null;
            }
            string[] parts = text.Split('|');
            if (parts.Length < 7)
            {
                return null;
            }
            try
            {
                StickerPreset preset = new StickerPreset();
                preset.Percent = int.Parse(parts[0], CultureInfo.InvariantCulture);
                preset.Kind = parts[1];
                preset.Reason = parts[2];
                preset.ValidDays = int.Parse(parts[3], CultureInfo.InvariantCulture);
                preset.Count = int.Parse(parts[4], CultureInfo.InvariantCulture);
                preset.WithoutMarkdown = parts[5] == "1";
                preset.WithoutPrice = parts[6] == "1";
                preset.CodePrefix = parts.Length > 7 ? parts[7] : "";
                if (preset.Count < 1 || preset.Count > 99 || (!preset.WithoutMarkdown && (preset.Percent < 1 || preset.Percent > 99)))
                {
                    return null;
                }
                return preset;
            }
            catch (FormatException)
            {
                return null;
            }
        }

        /// <summary>Zapisuje ustawienia na kolektorze (null = zapomina).</summary>
        public static void Save(StickerPreset preset)
        {
            if (preset == null)
            {
                Settings.StickerPreset = "";
                return;
            }
            Settings.StickerPreset = preset.Percent.ToString(CultureInfo.InvariantCulture) + "|" + Clean(preset.Kind) + "|"
                + Clean(preset.Reason) + "|" + preset.ValidDays.ToString(CultureInfo.InvariantCulture) + "|"
                + preset.Count.ToString(CultureInfo.InvariantCulture) + "|" + (preset.WithoutMarkdown ? "1" : "0") + "|"
                + (preset.WithoutPrice ? "1" : "0") + "|" + Clean(preset.CodePrefix);
        }

        private static string Clean(string text)
        {
            return (text == null ? "" : text).Replace("|", " ").Replace("=", " ").Replace("\r", " ").Replace("\n", " ");
        }
    }

    /// <summary>
    /// Naklejka z przeceną (od 1.10.0), jak „Naklejka” i „Drukuj” w eMEA na Androidzie: typ (PRZECENA, PROMOCJA,
    /// OBNIŻKA, WYPRZEDAŻ), przyczyna, ważne do, stara i nowa cena, „taniej o”, cena za kg / l / szt. po przecenie i kod.
    /// Drukuje się na osobnej drukarce naklejek (Menu, Drukarka naklejek), nie na drukarce cenówek.
    /// </summary>
    internal sealed class Sticker
    {
        public static readonly string[] Kinds = { "PRZECENA", "PROMOCJA", "OBNIŻKA", "WYPRZEDAŻ" };

        public string Name = "";
        public string Brand = "";
        /// <summary>Cena na kasie dziś (w promocji promocyjna), od niej liczy się „taniej o”.</summary>
        public decimal OldPrice;
        public decimal NewPrice;
        public string Kind = Kinds[0];
        public string Reason = "";
        public DateTime ValidTo = DateTime.Today;
        public int Count = 1;
        /// <summary>Kod na naklejce: zeskanowany (multikod) albo główny EAN, z poprawioną cyfrą kontrolną kodów wagi.</summary>
        public string Code = "";
        /// <summary>Bez przeceny: sama cena (bez typu, przyczyny, daty i „taniej o”).</summary>
        public bool WithoutMarkdown;
        /// <summary>Bez ceny: naklejka bez cen (np. sam kod i nazwa); zawsze też bez przeceny.</summary>
        public bool WithoutPrice;

        /// <summary>Cena zakupu netto zeskanowanego kodu z ostatniego przyjęcia (0 = nieznana) i jego opis.</summary>
        public decimal PurchasePrice;
        public string PurchaseNote = "";

        /// <summary>
        /// Wszystkie inne kody artykułu do wyboru w oknie naklejki (od 1.14.1): najpierw multikody przeceny głównego
        /// EAN-u (Article.MarkdownCodes) z ceną na kasie, potem pozostałe multikody (puszka z czteropaka, drugi EAN)
        /// i pozostałe EAN-y z kartoteki. Pusta, gdy artykuł ma tylko główny EAN.
        /// </summary>
        public readonly List<StickerCode> Codes = new List<StickerCode>();

        /// <summary>Główny EAN artykułu (z poprawioną cyfrą kontrolną kodów wagi).</summary>
        public string MainCode
        {
            get { return mainCode; }
        }

        /// <summary>Wybrany kod z Codes; null = główny EAN.</summary>
        public StickerCode Chosen;

        /// <summary>Wybrany multikod przeceny: cena po przecenie jest z kasy, nie wpisuje się jej.</summary>
        public bool FixedPrice
        {
            get { return Chosen != null && Chosen.Markdown; }
        }

        private string mainCode = "";
        private string mainName = "";
        private decimal mainPrice;
        private decimal purchaseBase;
        private string purchaseTail = "";

        private string unit = "";
        private string netContent = "";
        private decimal contentShare = 1;

        /// <summary>
        /// Naklejka artykułu z karty: zeskanowany kod z multikodów daje swoją nazwę, cenę i kod, jak cenówka; null, gdy
        /// artykuł nie ma ceny.
        /// </summary>
        public static Sticker Of(Article article, Match match)
        {
            string price = article.PriceOn(DateTime.Today);
            if (Theme.IsNegativeOrZero(price))
            {
                return null;
            }
            Sticker sticker = new Sticker();
            sticker.Brand = article.Brand;
            decimal articlePrice = PriceLabel.Parse(price);
            sticker.mainName = article.Name;
            sticker.mainPrice = articlePrice;
            sticker.mainCode = WithCheckDigit(article.Ean);
            PurchaseInfo purchase = article.LastPurchase;
            if (purchase != null)
            {
                sticker.purchaseBase = PriceLabel.Parse(purchase.Price);
                sticker.purchaseTail = " netto, " + purchase.Day.ToString("dd.MM.yy", CultureInfo.InvariantCulture)
                    + (purchase.Supplier.Length > 0 ? ", " + purchase.Supplier : "");
            }
            else if (article.Supplier.Length > 0)
            {
                sticker.PurchaseNote = "Ostatni dostawca: " + article.Supplier + " (bez ceny zakupu)";
            }

            // Multikody przeceny (od najmniejszej przeceny), potem reszta multikodów i pozostałe EAN-y z kartoteki.
            List<string> seen = new List<string>();
            seen.Add(article.Ean.TrimStart('0'));
            foreach (LabelCode markdown in article.MarkdownCodes())
            {
                decimal codePrice = markdown.PriceAt(articlePrice);
                if (codePrice > 0 && codePrice < articlePrice)
                {
                    sticker.Codes.Add(StickerCode.ForMarkdown(WithCheckDigit(Full(markdown.Ean)), codePrice,
                        markdown.Multiplier, markdown.Ean));
                    seen.Add(markdown.Ean.TrimStart('0'));
                }
            }
            foreach (LabelCode other in article.Codes())
            {
                if (seen.Contains(other.Ean.TrimStart('0')))
                {
                    continue;
                }
                seen.Add(other.Ean.TrimStart('0'));
                sticker.Codes.Add(StickerCode.ForOther(WithCheckDigit(Full(other.Ean)), other.Ean,
                    other.Name.Length > 0 ? other.Name : article.Name, other.PriceAt(articlePrice),
                    other.Multiplier > 0 ? other.Multiplier : 1));
            }
            foreach (string other in article.OtherEans.Split(' '))
            {
                string digits = other.Trim().TrimStart('0');
                if (digits.Length == 0 || seen.Contains(digits))
                {
                    continue;
                }
                seen.Add(digits);
                sticker.Codes.Add(StickerCode.ForOther(WithCheckDigit(Full(other.Trim())), other.Trim(), article.Name,
                    articlePrice, 1));
            }

            // Zeskanowany kod artykułu (multikod przeceny z poprzedniej naklejki, puszka z czteropaka) jest od razu
            // wybrany; kod wagi i główny EAN to główny EAN.
            StickerCode scanned = null;
            if (match != null && match.ScaleCode.Length == 0 && match.Code != null)
            {
                string digits = match.Code.TrimStart('0');
                foreach (StickerCode option in sticker.Codes)
                {
                    if (option.Source.TrimStart('0') == digits)
                    {
                        scanned = option;
                        if (!option.Markdown)
                        {
                            option.Code = WithCheckDigit(match.Code);
                            option.Share = (decimal)match.Numerator / match.Denominator;
                        }
                        break;
                    }
                }
            }
            sticker.Choose(scanned);
            sticker.unit = article.Unit;
            sticker.netContent = article.NetContent;
            return sticker;
        }

        /// <summary>
        /// Wybiera kod (null = główny EAN). Multikod przeceny: kod na naklejce i cena po przecenie to kod i cena z kasy.
        /// Inny kod (puszka z czteropaka, drugi EAN): jego nazwa i cena na kasie, cenę po przecenie wpisuje się ręcznie.
        /// </summary>
        public void Choose(StickerCode code)
        {
            Chosen = code;
            bool own = code != null && !code.Markdown;
            Code = code == null ? mainCode : code.Code;
            Name = own ? code.Name : mainName;
            OldPrice = own ? code.OldPrice : mainPrice;
            contentShare = own ? code.Share : 1;
            if (code != null && code.Markdown)
            {
                NewPrice = code.Price;
            }
            if (purchaseBase > 0)
            {
                // Zakup jest za sztukę artykułu; kod z multikodów (puszka z czteropaka) dostaje swoją część.
                PurchasePrice = decimal.Round(purchaseBase * contentShare, 2);
                PurchaseNote = "Zakup: " + Money(PurchasePrice) + purchaseTail;
            }
        }

        /// <summary>Kod z pliku bez zer wiodących (liczba na serwerze) z powrotem do 13 cyfr; EAN-8 zostaje.</summary>
        private static string Full(string code)
        {
            string text = code == null ? "" : code.Trim();
            return text.Length > 8 && text.Length < 13 ? text.PadLeft(13, '0') : text;
        }

        /// <summary>Naklejka testowa z polskimi literami (Menu, Drukarka naklejek, Enter).</summary>
        public static Sticker Sample()
        {
            Sticker sticker = new Sticker();
            sticker.Name = "JOGURT NATURALNY ŻÓŁTY 400G";
            sticker.Brand = "PIĄTNICA";
            sticker.OldPrice = 4.99m;
            sticker.NewPrice = 2.49m;
            sticker.Reason = "KRÓTKA DATA";
            sticker.ValidTo = DateTime.Today.AddDays(2);
            sticker.Code = "5906660548089";
            sticker.unit = "g";
            sticker.netContent = "400";
            return sticker;
        }

        /// <summary>„Taniej o 30%” jak w eMEA (część całkowita); 0, gdy nowa cena nie jest niższa.</summary>
        public int Percent
        {
            get
            {
                if (OldPrice <= 0 || NewPrice <= 0 || NewPrice >= OldPrice)
                {
                    return 0;
                }
                return (int)decimal.Truncate((OldPrice - NewPrice) / OldPrice * 100m);
            }
        }

        /// <summary>„CENA ZA kg 6,22zł”, z przecinkiem jak ceny na naklejce.</summary>
        public string UnitPrice(decimal price)
        {
            return PriceLabel.UnitPriceOf(price, unit, netContent, contentShare).Replace('.', ',');
        }

        /// <summary>Kwota jak na naklejkach eMEA (przecinek): 12,99zł.</summary>
        public static string Money(decimal value)
        {
            return decimal.Round(value, 2).ToString("0.00", CultureInfo.InvariantCulture).Replace('.', ',') + "zł";
        }

        /// <summary>
        /// Kody wagi (21, 24, 25, 27, 28, 29) są w kartotece z zerami w miejscu ceny i złą cyfrą kontrolną, a skaner
        /// kasy jej nie przyjmie: eMEA liczy ją od nowa, więc tu też.
        /// </summary>
        public static string WithCheckDigit(string code)
        {
            if (code == null || !Catalog.IsDigits(code) || (code.Length != 13 && code.Length != 8))
            {
                return code == null ? "" : code;
            }
            string prefix = code.Substring(0, 2);
            if (prefix != "21" && prefix != "24" && prefix != "25" && prefix != "27" && prefix != "28" && prefix != "29")
            {
                return code;
            }
            string body = code.Substring(0, code.Length - 1);
            int sum = 0;
            for (int i = 0; i < body.Length; i++)
            {
                int digit = body[body.Length - 1 - i] - '0';
                sum += i % 2 == 0 ? digit * 3 : digit;
            }
            return body + (char)('0' + (10 - sum % 10) % 10);
        }
    }

    /// <summary>
    /// Kod do wyboru na naklejce: multikod przeceny (kod z cyfrą kontrolną, cena na kasie i przecena w procentach) albo
    /// inny kod artykułu (własna nazwa, cena na kasie i część artykułu, cenę po przecenie wpisuje się ręcznie).
    /// </summary>
    internal sealed class StickerCode
    {
        public string Code;
        /// <summary>Kod jak w pliku kartoteki, do porównania ze skanem.</summary>
        public string Source = "";
        public bool Markdown;
        /// <summary>Multikod przeceny: cena po przecenie z kasy.</summary>
        public decimal Price;
        public int Percent;
        /// <summary>Inny kod: nazwa, cena na kasie i część artykułu (puszka z czteropaka 0,25).</summary>
        public string Name = "";
        public decimal OldPrice;
        public decimal Share = 1;

        public static StickerCode ForMarkdown(string code, decimal price, decimal multiplier, string source)
        {
            StickerCode result = new StickerCode();
            result.Code = code;
            result.Source = source;
            result.Markdown = true;
            result.Price = price;
            result.Percent = (int)decimal.Round((1 - multiplier) * 100m, 0);
            return result;
        }

        public static StickerCode ForOther(string code, string source, string name, decimal oldPrice, decimal share)
        {
            StickerCode result = new StickerCode();
            result.Code = code;
            result.Source = source;
            result.Name = name;
            result.OldPrice = oldPrice;
            result.Share = share;
            return result;
        }

        /// <summary>Wiersz listy kodów: „5012345678901  2,99zł −50%” albo „5901234123457  4,99zł”.</summary>
        public string Describe()
        {
            return Code + "  " + Sticker.Money(Markdown ? Price : OldPrice) + (Markdown ? " (-" + Percent + "%)" : "");
        }

        /// <summary>Dwie pierwsze cyfry kodu, po nich sklep rozpoznaje przecenę (np. „50”).</summary>
        public string Prefix
        {
            get { return Code.Substring(0, 2); }
        }
    }

    /// <summary>
    /// ZPL naklejki: szablon przecena(200dpi).ets z eMEA bez zmian (40 mm szerokości, ^PW320 przy 203 dpi, papier
    /// z przerwą ^MNY, obrót ^POI, odrywanie, ^CI31 = Windows-1250), z tymi samymi podmianami pól. Pierwszy blok
    /// ustawia drukarkę, więc drukarka naklejek nie może być drukarką cenówek (ta ma czarny znacznik i UTF-8).
    /// </summary>
    internal static class StickerZpl
    {
        private static readonly string[] Template = {
            "~JSA",
            "^XA",
            "^SZ2",
            "^PW320",
            "^LH0,0",
            "^POI",
            "^MNY",
            "^MTD",
            "^MMT,N",
            "^CI31",
            "^XZ",
            "^XA",
            "^PQ",
            "^FO12,6^A0,32,32^FD_typ_naklejki_^FS",
            "^FO220,4^A0,16,16^FDWażne do:^FS",
            "^FO220,20^A0,16,16^FD_data_waznosci_^FS",
            "^FO12,40^A0,20,20^FD_powod_przeceny_^FS",
            "^FO12,62^A0,20,18^FD_nazwa_towaru_^FS",
            "^FO12,82^A0,18,18^FD_producent_^FS",
            "^FO180,100^A0,34,34^FD_cena_stara_^FS",
            "^FO160,112^GB160,0,2^FS",
            "^FO180,138^A0,42,42^FD_cena_nowa_^FS",
            "^FO32,106^A0,16,16^FDTANIEJ O^FS",
            "^FO32,126^A0,52,52^FD_procent_^FS",
            "^FO170,176^A0,16,16^FD_przelicznik_nowy_^FS",
            "^FO20,200^BY2,2,28^BCN,28,N,N,Y,A^FD_barcode_^FS",
            "^FO12,180^A0,18,20^FD_barcode_^FS",
            "^XZ"
        };

        /// <summary>Treść naklejki w ZPL, linia po linii jak ClassWydrukEtykiet.PrintPrzecena w eMEA.</summary>
        public static string Build(Sticker sticker)
        {
            bool plain = sticker.WithoutMarkdown || sticker.WithoutPrice;
            bool noPrice = sticker.WithoutPrice;
            StringBuilder s = new StringBuilder();
            foreach (string source in Template)
            {
                string line = source;
                string lower = line.ToLower();
                if (line == "^PQ")
                {
                    line = "^PQ" + Math.Max(1, Math.Min(99, sticker.Count));
                }
                else if (plain && (lower.IndexOf("fdważne do:") >= 0 || lower.IndexOf("fdtaniej o") >= 0
                    || lower.IndexOf("^gb") >= 0))
                {
                    continue;
                }
                if (line.IndexOf("_powod_przeceny_") >= 0)
                {
                    if (plain || sticker.Reason.Trim().Length == 0)
                    {
                        continue;
                    }
                    line = line.Replace("_powod_przeceny_", Clean(sticker.Reason));
                }
                line = line.Replace("_nazwa_towaru_", Clean(sticker.Name)).Replace("_producent_", Clean(sticker.Brand));
                if (line.IndexOf("_cena_stara_") >= 0)
                {
                    if (plain)
                    {
                        continue;
                    }
                    line = line.Replace("_cena_stara_", Sticker.Money(sticker.OldPrice));
                }
                if (line.IndexOf("_cena_nowa_") >= 0)
                {
                    if (noPrice)
                    {
                        continue;
                    }
                    line = line.Replace("_cena_nowa_", Sticker.Money(plain ? sticker.OldPrice : sticker.NewPrice));
                }
                if (line.IndexOf("_data_waznosci_") >= 0)
                {
                    if (plain)
                    {
                        continue;
                    }
                    line = line.Replace("_data_waznosci_",
                        sticker.ValidTo.ToString("yyyy.MM.dd", CultureInfo.InvariantCulture));
                }
                if (line.IndexOf("_typ_naklejki_") >= 0)
                {
                    if (plain)
                    {
                        continue;
                    }
                    line = line.Replace("_typ_naklejki_", Clean(sticker.Kind));
                }
                if (line.IndexOf("_przelicznik_nowy_") >= 0)
                {
                    if (noPrice)
                    {
                        continue;
                    }
                    line = line.Replace("_przelicznik_nowy_",
                        Clean(sticker.UnitPrice(plain ? sticker.OldPrice : sticker.NewPrice)));
                }
                if (line.IndexOf("_procent_") >= 0)
                {
                    if (plain)
                    {
                        continue;
                    }
                    line = line.Replace("_procent_", sticker.Percent + "%");
                }
                line = line.Replace("_barcode_", Clean(sticker.Code));
                s.Append(line).Append("\r\n");
            }
            return s.ToString();
        }

        /// <summary>^ i ~ są w ZPL poleceniami, więc nie mogą trafić do tekstu.</summary>
        private static string Clean(string text)
        {
            return text.Replace('^', ' ').Replace('~', ' ').Replace('\r', ' ').Replace('\n', ' ');
        }
    }

    /// <summary>
    /// Windows-1250 bez tablic stron kodowych urządzenia (Windows CE ich nie musi mieć): polskie litery i kilka
    /// częstych znaków, reszta spoza ASCII jako „?”. Drukarka czyta tekst przez ^CI31.
    /// </summary>
    internal static class Cp1250
    {
        private const string Chars = "ĄąĆćĘęŁłŃńÓóŚśŹźŻżÄäÖöÜüÉéČčŠšŽžß–„”";
        private static readonly byte[] Codes = {
            0xA5, 0xB9, 0xC6, 0xE6, 0xCA, 0xEA, 0xA3, 0xB3, 0xD1, 0xF1, 0xD3, 0xF3, 0x8C, 0x9C, 0x8F, 0x9F, 0xAF, 0xBF,
            0xC4, 0xE4, 0xD6, 0xF6, 0xDC, 0xFC, 0xC9, 0xE9, 0xC8, 0xE8, 0x8A, 0x9A, 0x8E, 0x9E, 0xDF, 0x96, 0x84, 0x94
        };

        public static byte[] Encode(string text)
        {
            byte[] bytes = new byte[text.Length];
            for (int i = 0; i < text.Length; i++)
            {
                char c = text[i];
                if (c < 128)
                {
                    bytes[i] = (byte)c;
                    continue;
                }
                int at = Chars.IndexOf(c);
                bytes[i] = at >= 0 ? Codes[at] : (byte)'?';
            }
            return bytes;
        }
    }

    /// <summary>
    /// Przyczyny przecen zapamiętane na kolektorze (przyczyny.txt obok programu), ostatnio użyta pierwsza, jak
    /// słownik przyczyn w eMEA.
    /// </summary>
    internal static class StickerReasons
    {
        private const int Max = 30;

        private static string FileName
        {
            get { return Path.Combine(Settings.Folder, "przyczyny.txt"); }
        }

        public static List<string> Load()
        {
            List<string> reasons = new List<string>();
            try
            {
                if (File.Exists(FileName))
                {
                    using (StreamReader reader = new StreamReader(FileName, Encoding.UTF8))
                    {
                        string line;
                        while ((line = reader.ReadLine()) != null)
                        {
                            line = line.Trim();
                            if (line.Length > 0 && !reasons.Contains(line))
                            {
                                reasons.Add(line);
                            }
                        }
                    }
                }
            }
            catch (IOException error)
            {
                Log.Write("Przyczyny przecen: " + error.Message);
            }
            if (reasons.Count == 0)
            {
                reasons.Add("KRÓTKA DATA");
                reasons.Add("USZKODZONE OPAKOWANIE");
            }
            return reasons;
        }

        public static void Remember(string reason)
        {
            reason = reason.Trim();
            if (reason.Length == 0)
            {
                return;
            }
            List<string> reasons = Load();
            reasons.Remove(reason);
            reasons.Insert(0, reason);
            if (reasons.Count > Max)
            {
                reasons.RemoveRange(Max, reasons.Count - Max);
            }
            try
            {
                using (StreamWriter writer = new StreamWriter(FileName, false, Encoding.UTF8))
                {
                    foreach (string line in reasons)
                    {
                        writer.WriteLine(line);
                    }
                }
            }
            catch (IOException error)
            {
                Log.Write("Przyczyny przecen: " + error.Message);
            }
        }
    }
}
