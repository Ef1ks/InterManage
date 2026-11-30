using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text;

namespace Intermanage.Collector
{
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
            LabelCode code = match == null || match.ScaleCode.Length > 0 ? null : article.CodeFor(match.Code);
            decimal articlePrice = PriceLabel.Parse(price);
            if (code == null)
            {
                sticker.Name = article.Name;
                sticker.OldPrice = articlePrice;
                sticker.Code = article.Ean;
            }
            else
            {
                sticker.Name = code.Name.Length > 0 ? code.Name : article.Name;
                sticker.OldPrice = decimal.Round(articlePrice * code.Multiplier, 2);
                sticker.Code = match.Code;
                sticker.contentShare = (decimal)match.Numerator / match.Denominator;
            }
            sticker.Code = WithCheckDigit(sticker.Code);
            sticker.unit = article.Unit;
            sticker.netContent = article.NetContent;
            return sticker;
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
