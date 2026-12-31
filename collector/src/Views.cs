using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Reflection;
using System.Windows.Forms;

namespace Intermanage.Collector
{
    /// <summary>Powierzchnia rysowana z bufora (bez migania). Nie bierze fokusu: klawisze obsługuje okno.</summary>
    internal abstract class Surface : Control
    {
        /// <summary>Znacznik artykułu z cadencier w listach.</summary>
        protected const string CadencierMark = "CADENCIER";

        private Bitmap buffer;

        protected abstract void Draw(Graphics g, int width, int height);

        protected override void OnPaintBackground(PaintEventArgs e)
        {
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            if (ClientSize.Width <= 0 || ClientSize.Height <= 0)
            {
                return;
            }
            if (buffer == null || buffer.Width != ClientSize.Width || buffer.Height != ClientSize.Height)
            {
                if (buffer != null)
                {
                    buffer.Dispose();
                }
                buffer = new Bitmap(ClientSize.Width, ClientSize.Height);
            }
            using (Graphics g = Graphics.FromImage(buffer))
            {
                g.Clear(Theme.Paper);
                Draw(g, buffer.Width, buffer.Height);
            }
            e.Graphics.DrawImage(buffer, 0, 0);
        }

        protected override void OnResize(EventArgs e)
        {
            base.OnResize(e);
            Invalidate();
        }

        protected static void Fill(Graphics g, Color color, int x, int y, int width, int height)
        {
            using (SolidBrush brush = new SolidBrush(color))
            {
                g.FillRectangle(brush, x, y, width, height);
            }
        }

        protected static void Rule(Graphics g, int y, int width)
        {
            using (Pen pen = new Pen(Theme.Line))
            {
                g.DrawLine(pen, 0, y, width, y);
            }
        }

        protected static void Write(Graphics g, string text, Font font, Color color, int x, int y)
        {
            using (SolidBrush brush = new SolidBrush(color))
            {
                g.DrawString(text, font, brush, x, y);
            }
        }

        protected static void WriteRight(Graphics g, string text, Font font, Color color, int right, int y)
        {
            Write(g, text, font, color, right - TextWidth(g, text, font), y);
        }

        protected static int TextWidth(Graphics g, string text, Font font)
        {
            return (int)Math.Ceiling(g.MeasureString(text, font).Width);
        }

        protected static int LineHeight(Graphics g, Font font)
        {
            return (int)Math.Ceiling(g.MeasureString("Ąg", font).Height);
        }

        /// <summary>Tekst przycięty do szerokości, z „…” na końcu.</summary>
        protected static string Cut(Graphics g, string text, Font font, int width)
        {
            if (TextWidth(g, text, font) <= width)
            {
                return text;
            }
            int length = text.Length;
            while (length > 1 && TextWidth(g, text.Substring(0, length) + "…", font) > width)
            {
                length--;
            }
            return text.Substring(0, length) + "…";
        }

        /// <summary>Tekst łamany po słowach do szerokości.</summary>
        protected static List<string> Wrap(Graphics g, string text, Font font, int width)
        {
            List<string> lines = new List<string>();
            foreach (string paragraph in text.Split('\n'))
            {
                string line = "";
                foreach (string word in paragraph.Split(' '))
                {
                    string longer = line.Length == 0 ? word : line + " " + word;
                    if (line.Length > 0 && TextWidth(g, longer, font) > width)
                    {
                        lines.Add(line);
                        line = word;
                    }
                    else
                    {
                        line = longer;
                    }
                }
                lines.Add(line);
            }
            return lines;
        }
    }

    /// <summary>
    /// Widok z treścią wyższą niż ekran: okno pokazuje wtedy suwak obok (jedno dotknięcie i przeciągnięcie zamiast wielu
    /// kliknięć) i zwęża widok. Przesunięcie jest w pikselach.
    /// </summary>
    internal abstract class ScrollView : Surface
    {
        private static readonly Bitmap Probe = new Bitmap(1, 1);
        private int offset;

        /// <summary>Widok sam się przesunął (klawisze); okno ustawia suwak.</summary>
        public event EventHandler Moved;

        public int Offset
        {
            get { return offset; }
        }

        public int Content { get; private set; }

        /// <summary>Wysokość treści przy tej szerokości.</summary>
        protected abstract int Measure(Graphics g, int width);

        public int MeasureFor(int width)
        {
            using (Graphics g = Graphics.FromImage(Probe))
            {
                Content = Measure(g, width);
            }
            return Content;
        }

        public void ScrollTo(int value)
        {
            int limit = Math.Max(0, Content - ClientSize.Height);
            int next = Math.Max(0, Math.Min(limit, value));
            if (next != offset)
            {
                offset = next;
                Invalidate();
            }
        }

        /// <summary>Strzałki i PageUp / PageDown.</summary>
        public virtual void Step(int direction, bool page)
        {
            MoveTo(offset + direction * (page ? Math.Max(40, ClientSize.Height - 30) : 40));
        }

        protected void MoveTo(int value)
        {
            ScrollTo(value);
            if (Moved != null)
            {
                Moved(this, EventArgs.Empty);
            }
        }
    }

    /// <summary>Lista równych wierszy z zaznaczeniem.</summary>
    internal abstract class RowView : ScrollView
    {
        /// <summary>Wybrany wiersz (dotknięcie).</summary>
        public event EventHandler Chosen;

        protected abstract int RowHeight { get; }
        protected abstract int Rows { get; }
        /// <summary>Miejsce nad wierszami (pytanie nad opcjami).</summary>
        protected virtual int Top { get { return 0; } }
        protected virtual void DrawTop(Graphics g, int y, int width) { }
        protected abstract void DrawRow(Graphics g, int index, int y, int width, bool selected);

        public int Selected { get; private set; }

        protected void Reset()
        {
            Selected = 0;
            ScrollTo(0);
            Invalidate();
        }

        protected override int Measure(Graphics g, int width)
        {
            return Top + Rows * RowHeight;
        }

        public override void Step(int direction, bool page)
        {
            if (Rows == 0)
            {
                return;
            }
            int by = direction * (page ? Math.Max(1, ClientSize.Height / RowHeight) : 1);
            Selected = Math.Max(0, Math.Min(Rows - 1, Selected + by));
            int top = Top + Selected * RowHeight;
            if (top < Offset + (Selected == 0 ? Top : 0))
            {
                MoveTo(Selected == 0 ? 0 : top);
            }
            else if (top + RowHeight > Offset + ClientSize.Height)
            {
                MoveTo(top + RowHeight - ClientSize.Height);
            }
            Invalidate();
        }

        protected override void Draw(Graphics g, int width, int height)
        {
            if (Top > Offset)
            {
                DrawTop(g, -Offset, width);
            }
            for (int i = Math.Max(0, Offset - Top) / RowHeight; i < Rows && Top + i * RowHeight < Offset + height; i++)
            {
                int y = Top + i * RowHeight - Offset;
                bool selected = i == Selected;
                if (selected)
                {
                    Fill(g, Theme.Selected, 0, y, width, RowHeight);
                }
                DrawRow(g, i, y, width, selected);
                Rule(g, y + RowHeight - 1, width);
            }
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);
            int index = Offset + e.Y < Top ? -1 : (Offset + e.Y - Top) / RowHeight;
            if (index >= 0 && index < Rows)
            {
                Selected = index;
                Invalidate();
                if (Chosen != null)
                {
                    Chosen(this, EventArgs.Empty);
                }
            }
        }
    }

    /// <summary>Ekran główny: ponumerowane opcje.</summary>
    internal class HomeMenu : RowView
    {
        private string[] titles = new string[0];
        private string[] notes = new string[0];

        public void Show(string[] newTitles, string[] newNotes)
        {
            titles = newTitles;
            notes = newNotes;
            Invalidate();
        }

        private string question = "";
        private string subject = "";
        private string warning = "";

        /// <summary>Pytanie nad opcjami: czego dotyczy i, na żółto, co już jest na liście (pusty = nic).</summary>
        public void Ask(string newQuestion, string newSubject, string newWarning)
        {
            question = newQuestion;
            subject = newSubject;
            warning = newWarning;
        }

        protected override int Top
        {
            get { return question.Length == 0 ? 0 : Theme.S(warning.Length > 0 ? 78 : 52); }
        }

        protected override void DrawTop(Graphics g, int y, int width)
        {
            if (warning.Length > 0)
            {
                Fill(g, Theme.WarningBack, 0, y, width, Theme.S(26));
                Write(g, Cut(g, warning, Theme.Title, width - 8), Theme.Title, Theme.Warning, 4, y + Theme.S(4));
                y += Theme.S(26);
            }
            Write(g, Cut(g, subject, Theme.Text, width - 8), Theme.Text, Theme.Ink, 4, y + Theme.S(4));
            Write(g, Cut(g, question, Theme.Input, width - 8), Theme.Input, Theme.Ink, 4, y + Theme.S(23));
        }

        public void Select(int index)
        {
            Reset();
            for (int i = 0; i < index; i++)
            {
                Step(1, false);
            }
        }

        protected override int RowHeight { get { return Theme.S(58); } }
        protected override int Rows { get { return titles.Length; } }

        protected override void DrawRow(Graphics g, int index, int y, int width, bool selected)
        {
            Fill(g, Theme.Ink, 8, y + Theme.S(10), 36, 36);
            string number = (index + 1).ToString();
            Write(g, number, Theme.Number, Color.White, 8 + (36 - TextWidth(g, number, Theme.Number)) / 2, y + Theme.S(14));
            Write(g, titles[index], Theme.Title, Theme.Ink, 54, y + Theme.S(9));
            Write(g, Cut(g, notes[index], Theme.Text, width - 60), Theme.Text, Theme.Muted, 54, y + Theme.S(31));
        }
    }

    /// <summary>Lista znalezionych artykułów; wiersze czytane z pliku dopiero do narysowania.</summary>
    internal class ResultList : RowView
    {
        private Catalog catalog;
        private List<Match> items = new List<Match>();

        public Match SelectedMatch
        {
            get { return items.Count == 0 ? null : items[Selected]; }
        }

        public int Count { get { return items.Count; } }

        public void Show(Catalog source, List<Match> found)
        {
            catalog = source;
            items = found;
            Reset();
        }

        protected override int RowHeight { get { return Theme.S(40); } }
        protected override int Rows { get { return items.Count; } }

        protected override void DrawRow(Graphics g, int index, int y, int width, bool selected)
        {
            Article article = catalog.Read(items[index].Index);
            Color ink = article.Active ? Theme.Ink : Theme.Muted;
            string price = Theme.Money(article.PriceOn(DateTime.Today));
            bool promo = article.PromotionOn(DateTime.Today);
            Write(g, Cut(g, article.Name, Theme.Bold, width - 8), Theme.Bold, ink, 4, y + Theme.S(3));
            string details = article.Brand + (article.Active ? "" : "  nieaktywny");
            int priceWidth = TextWidth(g, price, Theme.Bold);
            WriteRight(g, price, Theme.Bold, promo ? Theme.Bad : ink, width - 4, y + Theme.S(20));
            string stock = "stan " + Theme.Quantity(article.Stock);
            int stockWidth = TextWidth(g, stock, Theme.Text);
            WriteRight(g, stock, Theme.Text, Theme.IsNegativeOrZero(article.Stock) ? Theme.Bad : Theme.Good,
                width - 12 - priceWidth, y + Theme.S(20));
            Write(g, Cut(g, details, Theme.Text, width - 28 - priceWidth - stockWidth), Theme.Text, Theme.Muted, 4, y + Theme.S(20));
        }
    }

    /// <summary>Pozycje protokołu, od ostatnio dodanej.</summary>
    internal class ProtocolView : RowView
    {
        private List<ProtocolLine> lines = new List<ProtocolLine>();

        public ProtocolLine SelectedLine
        {
            get { return lines.Count == 0 ? null : lines[Selected]; }
        }

        public void Show(List<ProtocolLine> newLines)
        {
            lines = newLines;
            Reset();
        }

        protected override int RowHeight { get { return Theme.S(42); } }
        protected override int Rows { get { return lines.Count; } }

        protected override void DrawRow(Graphics g, int index, int y, int width, bool selected)
        {
            ProtocolLine line = lines[index];
            string quantity = Theme.Quantity(ProtocolLine.Number(line.Quantity));
            int quantityWidth = TextWidth(g, quantity, Theme.Number);
            WriteRight(g, quantity, Theme.Number, Theme.Ink, width - 5, y + Theme.S(8));
            int room = width - quantityWidth - 16;
            Write(g, Cut(g, line.Name, Theme.Bold, room), Theme.Bold, Theme.Ink, 4, y + Theme.S(3));
            string note = line.Converted
                ? Theme.Quantity(ProtocolLine.Number(line.Entered)) + (line.Numerator == 1 ? " szt." : "") + " × "
                    + Theme.Ratio(line.Numerator, line.Denominator) + "  " + line.Code
                : line.Code;
            if (line.Cadencier)
            {
                // Z prawej, pod nazwą: przy „1/skan” okno ilości się nie otwiera, więc znacznik musi być też na liście.
                int badge = TextWidth(g, CadencierMark, Theme.Bold) + 8;
                Fill(g, Theme.Cadencier, 4 + room - badge, y + Theme.S(21), badge, Theme.S(18));
                Write(g, CadencierMark, Theme.Bold, Color.White, 8 + room - badge, y + Theme.S(22));
                room -= badge + 4;
            }
            Write(g, Cut(g, note, Theme.Text, room), Theme.Text, line.Converted ? Theme.Warning : Theme.Muted, 4, y + Theme.S(22));
        }
    }

    /// <summary>Artykuł, do którego wpisuje się ilość; samo pole ilości jest kontrolką nad tym widokiem.</summary>
    internal class QuantityView : Surface
    {
        private Article article;
        private int numerator = 1;
        private int denominator = 1;
        private int infoTop;
        private string result = "";
        private string note = "";
        private string already = "";
        private bool editing;
        /// <summary>Lista inwentaryzacji: 0 to policzona ilość, a pozycję zdejmuje puste pole.</summary>
        public bool Counting;

        public const int InputTop = 104;
        public const int InputLeft = 74;

        public void Show(Article value, string name, string brand, int newNumerator, int newDenominator, bool isEdit)
        {
            article = value;
            Title = name;
            Brand = brand;
            numerator = newNumerator;
            denominator = newDenominator;
            editing = isEdit;
            Invalidate();
        }

        private string Title = "";
        private string Brand = "";

        /// <summary>
        /// Pod polem: na żółto, co już jest na liście (pusty = nic), przeliczona ilość albo suma i opis albo błąd.
        /// </summary>
        public void ShowResult(string onList, string text, string smallNote)
        {
            if (onList != already || text != result || smallNote != note)
            {
                already = onList;
                result = text;
                note = smallNote;
                Invalidate();
            }
        }

        protected override void Draw(Graphics g, int width, int height)
        {
            int y = 4;
            int titleLines = 2;
            int titleHeight = LineHeight(g, Theme.Title);
            if (article != null && article.Cadencier)
            {
                // Pasek na całą szerokość (od 1.19.0). Przy powiększonym tekście nazwa ma wtedy jedną linię, żeby nie
                // weszła na pole ilości albo pasek wielopaku.
                int band = LineHeight(g, Theme.Input) + 2;
                Fill(g, Theme.Cadencier, 0, 0, width, band);
                Write(g, CadencierMark, Theme.Input, Color.White, (width - TextWidth(g, CadencierMark, Theme.Input)) / 2, 1);
                y = band + 1;
                int limit = InputTop - (PackQuestion().Length > 0 ? 26 : 0);
                if (y + 2 * titleHeight + 1 + LineHeight(g, Theme.Text) > limit)
                {
                    titleLines = 1;
                }
            }
            List<string> lines = Wrap(g, Title, Theme.Title, width - 8);
            for (int i = 0; i < lines.Count && i < titleLines; i++)
            {
                Write(g, i == titleLines - 1 && lines.Count > titleLines ? Cut(g, lines[i] + "…", Theme.Title, width - 8) : lines[i], Theme.Title,
                    Theme.Ink, 4, y);
                y += titleHeight;
            }
            string details = Brand;
            if (article != null)
            {
                details += (details.Length > 0 ? ", " : "") + Theme.Money(article.PriceOn(DateTime.Today));
            }
            Write(g, Cut(g, details, Theme.Text, width - 8), Theme.Text, Theme.Muted, 4, y + 1);
            string pack = PackQuestion();
            if (pack.Length > 0)
            {
                Fill(g, Theme.WarningBack, 0, InputTop - 26, width, 21);
                Write(g, Cut(g, pack, Theme.Bold, width - 8), Theme.Bold, Theme.Warning, 4, InputTop - 24);
            }
            Write(g, "Ilość", Theme.Title, Theme.Ink, 6, InputTop + 8);
            int below = InputTop + 42;
            if (already.Length > 0)
            {
                Fill(g, Theme.WarningBack, 0, below, width, titleHeight + 4);
                Write(g, Cut(g, already, Theme.Title, width - 8), Theme.Title, Theme.Warning, 4, below + 2);
                below += titleHeight + 5;
            }
            Write(g, Cut(g, result, Theme.Title, width - 8), Theme.Title, Theme.Good, 4, below + 2);
            below += titleHeight + 4;
            Write(g, Cut(g, note, Theme.Text, width - 8), Theme.Text, Theme.Muted, 4, below);
            infoTop = below + LineHeight(g, Theme.Text) + 4;
            DrawInfo(g, width, height);
            Write(g, Cut(g, editing ? "Enter zapisuje, " + (Counting ? "puste" : "0") + " usuwa, Esc anuluje" : "Enter dodaje, Esc anuluje", Theme.Text, width - 8),
                Theme.Text, Theme.Muted, 4, height - 20);
        }

        /// <summary>Przy wielopaku: co wpisać, słowami; pusty przy zwykłym artykule.</summary>
        private string PackQuestion()
        {
            if (numerator == denominator)
            {
                return article != null && article.Multipack > 1 ? "Wpisz, ile CAŁYCH " + article.Multipack + "-PAKÓW" : "";
            }
            return numerator == 1 ? "Wpisz, ile POJEDYNCZYCH SZTUK"
                : "Opakowanie " + Theme.Ratio(numerator, denominator) + ": wpisz sztuki tego kodu";
        }

        /// <summary>
        /// Pod ilością (od 1.8.3): stan i rotacja, przy artykule z cadencier cena zakupu z cadencier i cena sprzedaży
        /// dziś, ostatni dostawca. Wiersz, który nie mieści się nad podpowiedzią klawiszy, jest pomijany.
        /// </summary>
        private void DrawInfo(Graphics g, int width, int height)
        {
            if (article == null)
            {
                return;
            }
            List<string> info = new List<string>();
            info.Add("Stan " + Theme.Quantity(article.Stock)
                + (article.Rotation.Length > 0 ? ", rotacja " + Theme.Quantity(article.Rotation) + "/tydz." : ""));
            if (article.Cadencier && article.CadencierPurchase.Length > 0)
            {
                info.Add("Cadencier: zakup " + Theme.Money(article.CadencierPurchase) + ", sprzedaż "
                    + Theme.Money(article.PriceOn(DateTime.Today)));
            }
            if (article.Supplier.Length > 0)
            {
                info.Add("Dostawca: " + article.Supplier);
            }
            int line = LineHeight(g, Theme.Text);
            int y = infoTop;
            foreach (string text in info)
            {
                if (y + line > height - 22)
                {
                    break;
                }
                Write(g, Cut(g, text, Theme.Text, width - 8), Theme.Text, Theme.Ink, 4, y);
                y += line;
            }
        }
    }

    /// <summary>Karta artykułu.</summary>
    internal class ArticleCard : ScrollView
    {
        private Article article;
        private Catalog catalog;
        private string label = "";

        /// <summary>scaleNote = co mówi zeskanowana etykieta wagi, pusty przy zwykłym kodzie.</summary>
        public void Show(Catalog source, Article value, string scaleNote)
        {
            catalog = source;
            article = value;
            label = scaleNote;
            ScrollTo(0);
            Invalidate();
        }

        protected override int Measure(Graphics g, int width)
        {
            return article == null ? 0 : Compose(g, width, 0);
        }

        protected override void Draw(Graphics g, int width, int height)
        {
            if (article != null)
            {
                Compose(g, width, -Offset);
            }
        }

        /// <summary>Rysuje kartę od wysokości y i zwraca wysokość treści.</summary>
        private int Compose(Graphics g, int width, int from)
        {
            DateTime today = DateTime.Today;
            int y = from + 4;
            int titleHeight = LineHeight(g, Theme.Title);
            foreach (string line in Wrap(g, article.Name, Theme.Title, width - 8))
            {
                Write(g, line, Theme.Title, Theme.Ink, 4, y);
                y += titleHeight;
            }
            int textHeight = LineHeight(g, Theme.Text) + 3;
            if (article.Brand.Length > 0)
            {
                Write(g, article.Brand, Theme.Text, Theme.Muted, 4, y);
                y += textHeight;
            }
            if (!article.Active)
            {
                y = Banner(g, "Artykuł nieaktywny", Theme.Warning, Theme.WarningBack, y, width);
            }
            y += 3;

            bool promo = article.PromotionOn(today);
            int priceHeight = LineHeight(g, Theme.Price);
            Fill(g, promo ? Theme.BadBack : Theme.Panel, 0, y, width, priceHeight + (promo ? textHeight : 0) + 6);
            Write(g, Theme.Money(article.PriceOn(today)), Theme.Price, promo ? Theme.Bad : Theme.Ink, 4, y + 2);
            if (promo)
            {
                WriteRight(g, "PROMOCJA", Theme.Bold, Theme.Bad, width - 4, y + 8);
                string regular = article.PromoRegular.Length > 0
                    ? "zwykła " + Theme.Money(article.PromoRegular) + ", " : "";
                Write(g, Cut(g, regular + "do " + Theme.Day(article.PromoTo), Theme.Text, width - 8), Theme.Text,
                    Theme.Bad, 4, y + priceHeight + 2);
                y += textHeight;
            }
            y += priceHeight + 6;
            if (label.Length > 0)
            {
                y = Banner(g, label, Theme.Ink, Theme.Selected, y, width);
            }
            if (!promo && article.HasPromotion && article.PromoFrom > today)
            {
                y = Banner(g, "Promocja " + Theme.Money(article.PromoPrice) + " od " + Theme.Day(article.PromoFrom)
                    + " do " + Theme.Day(article.PromoTo), Theme.Warning, Theme.WarningBack, y, width);
            }

            int half = width / 2;
            int tile = LineHeight(g, Theme.Small) + LineHeight(g, Theme.Number) + 6;
            bool empty = Theme.IsNegativeOrZero(article.Stock);
            Fill(g, empty ? Theme.BadBack : Theme.GoodBack, 0, y + 2, half - 1, tile);
            Write(g, "Stan", Theme.Small, empty ? Theme.Bad : Theme.Good, 4, y + 4);
            Write(g, Theme.Quantity(article.Stock), Theme.Number, empty ? Theme.Bad : Theme.Good, 4,
                y + 4 + LineHeight(g, Theme.Small));
            Fill(g, Theme.Panel, half + 1, y + 2, width - half - 1, tile);
            Write(g, "Rotacja", Theme.Small, Theme.Muted, half + 5, y + 4);
            Write(g, Theme.Quantity(article.Rotation), Theme.Number, Theme.Ink, half + 5, y + 4 + LineHeight(g, Theme.Small));
            y += tile + 6;

            y = Row(g, "Karton", Theme.Quantity(article.CaseSize), y, width, textHeight);
            if (article.NetContent.Length > 0)
            {
                y = Row(g, "Zawartość", Theme.Quantity(article.NetContent) + " " + article.Unit, y, width, textHeight);
            }
            y = Row(g, "Cadencier", article.Cadencier ? "tak" : "nie", y, width, textHeight);
            if (article.CadencierPrice.Length > 0 && Theme.Money(article.CadencierPrice) != Theme.Money("0"))
            {
                y = Row(g, "Cena cadencier", Theme.Money(article.CadencierPrice), y, width, textHeight);
            }
            y = Sales(g, y, width, textHeight);
            List<DeliveryInfo> deliveries = article.Deliveries;
            if (deliveries.Count > 0)
            {
                y = Deliveries(g, deliveries, y, width, textHeight);
            }
            else
            {
                y = Row(g, "Ostatnia dostawa", Theme.Day(article.LastDelivery), y, width, textHeight);
                if (article.Supplier.Length > 0)
                {
                    y = Block(g, "Dostawca", article.Supplier, y, width, textHeight);
                }
            }
            y = Row(g, "ITM8", article.Itm8.TrimStart('0'), y, width, textHeight);
            y = Row(g, "EAN", article.Ean, y, width, textHeight);
            if (article.OtherEans.Length > 0)
            {
                y = Block(g, "Pozostałe EAN-y", article.OtherEans, y, width, textHeight);
            }
            if (article.Subfamily.Length == 6)
            {
                y = Block(g, "Nomenklatura", Level(2) + " › " + Level(4) + " › " + Level(6), y, width, textHeight);
            }
            return y - from + 4;
        }

        /// <summary>Sprzedaż z 5 dni do ostatniego dnia z wgraną sprzedażą: dzień nad ilością, dzień bez sprzedaży „0”.</summary>
        private int Sales(Graphics g, int y, int width, int textHeight)
        {
            DateTime last = catalog.SalesTo;
            if (last == DateTime.MinValue)
            {
                return y;
            }
            string[] days = article.SaleDays;
            Write(g, "Sprzedaż (5 dni)", Theme.Text, Theme.Muted, 4, y + 2);
            y += textHeight;
            int column = width / 5;
            int small = LineHeight(g, Theme.Small);
            int number = LineHeight(g, Theme.Bold);
            for (int i = 0; i < 5; i++)
            {
                DateTime day = last.AddDays(i - 4);
                string quantity = days.Length == 5 ? Theme.Quantity(days[i]) : "0";
                bool none = quantity == "0";
                int x = i * column;
                Fill(g, none ? Theme.Paper : Theme.Panel, x + 1, y + 2, column - 2, small + number + 4);
                string label = Theme.DayShortName(day);
                Write(g, label, Theme.Small, Theme.Muted, x + (column - TextWidth(g, label, Theme.Small)) / 2, y + 3);
                Write(g, quantity, Theme.Bold, none ? Theme.Muted : Theme.Ink,
                    x + (column - TextWidth(g, quantity, Theme.Bold)) / 2, y + 3 + small);
            }
            y += small + number + 6;
            Rule(g, y + 2, width);
            return y + 4;
        }

        /// <summary>Ostatnie dostawy od najnowszej: dzień i ilość w wierszu, dostawca pod spodem.</summary>
        private int Deliveries(Graphics g, List<DeliveryInfo> deliveries, int y, int width, int textHeight)
        {
            Write(g, "Ostatnie dostawy", Theme.Text, Theme.Muted, 4, y + 2);
            y += textHeight;
            foreach (DeliveryInfo delivery in deliveries)
            {
                Write(g, Theme.Day(delivery.Day), Theme.Bold, Theme.Ink, 4, y + 2);
                string unit = article.Unit.Length > 0 ? " " + article.Unit : "";
                WriteRight(g, Theme.Quantity(delivery.Quantity) + unit, Theme.Bold, Theme.Ink, width - 4, y + 2);
                y += textHeight;
                if (delivery.Supplier.Length > 0)
                {
                    Write(g, Cut(g, delivery.Supplier, Theme.Text, width - 8), Theme.Text, Theme.Muted, 4, y + 1);
                    y += textHeight;
                }
            }
            Rule(g, y + 2, width);
            return y + 4;
        }

        private string Level(int digits)
        {
            string code = article.Subfamily.Substring(0, digits);
            return code.Substring(digits - 2) + " " + catalog.NomenclatureName(code);
        }

        private static int Banner(Graphics g, string text, Color ink, Color back, int y, int width)
        {
            List<string> lines = Wrap(g, text, Theme.Bold, width - 8);
            int line = LineHeight(g, Theme.Bold);
            Fill(g, back, 0, y + 2, width, lines.Count * line + 4);
            foreach (string part in lines)
            {
                Write(g, part, Theme.Bold, ink, 4, y + 4);
                y += line;
            }
            return y + 8;
        }

        private static int Row(Graphics g, string label, string value, int y, int width, int height)
        {
            Write(g, label, Theme.Text, Theme.Muted, 4, y + 2);
            WriteRight(g, value, Theme.Bold, Theme.Ink, width - 4, y + 2);
            Rule(g, y + height + 2, width);
            return y + height + 4;
        }

        private static int Block(Graphics g, string label, string value, int y, int width, int height)
        {
            Write(g, label, Theme.Text, Theme.Muted, 4, y + 2);
            y += height;
            foreach (string line in Wrap(g, value, Theme.Bold, width - 8))
            {
                Write(g, line, Theme.Bold, Theme.Ink, 4, y + 2);
                y += height;
            }
            Rule(g, y + 2, width);
            return y + 4;
        }
    }

    /// <summary>Duży komunikat (brak danych, nic nie znaleziono, stan sieci).</summary>
    internal class MessageView : ScrollView
    {
        private string title = "";
        private string text = "";
        private bool error;

        public string Title
        {
            get { return title; }
        }

        public void Show(string newTitle, string newText, bool isError)
        {
            title = newTitle;
            text = newText;
            error = isError;
            ScrollTo(0);
            Invalidate();
        }

        protected override int Measure(Graphics g, int width)
        {
            return Compose(g, width, 0);
        }

        protected override void Draw(Graphics g, int width, int height)
        {
            if (error)
            {
                Fill(g, Theme.BadBack, 0, 0, width, height);
            }
            Compose(g, width, -Offset);
        }

        private int Compose(Graphics g, int width, int from)
        {
            int y = from + 12;
            foreach (string line in Wrap(g, title, Theme.Title, width - 16))
            {
                Write(g, line, Theme.Title, error ? Theme.Bad : Theme.Ink, 8, y);
                y += LineHeight(g, Theme.Title);
            }
            y += 6;
            foreach (string line in Wrap(g, text, Theme.Text, width - 16))
            {
                Write(g, line, Theme.Text, error ? Theme.Bad : Theme.Muted, 8, y);
                y += LineHeight(g, Theme.Text) + 2;
            }
            return y - from + 4;
        }
    }

    /// <summary>Duży przycisk nad dolnym paskiem (od 1.24.0): „Wykonaj” na Wi-Fi.</summary>
    internal class ActionButton : Surface
    {
        private string label = "";

        public void Show(string text)
        {
            if (label != text)
            {
                label = text;
                Invalidate();
            }
        }

        protected override void Draw(Graphics g, int width, int height)
        {
            Fill(g, Theme.Good, 0, 0, width, height);
            string text = Cut(g, label, Theme.Title, width - 12);
            Write(g, text, Theme.Title, Color.White, (width - TextWidth(g, text, Theme.Title)) / 2,
                (height - LineHeight(g, Theme.Title)) / 2);
        }
    }

    /// <summary>Pasek: tekst po lewej i po prawej, opcjonalnie postęp i mała ikona z lewej.</summary>
    internal class Bar : Surface
    {
        public enum Icon { None, Trash, Undo, Back }

        public const int IconWidth = 50;
        private const int ToggleWidth = 58;
        private string toggle = "";
        private bool toggled;
        private string toggle2 = "";
        private bool toggled2;
        private string left = "";
        private string right = "";
        private Color back = Theme.Ink;
        private Color ink = Color.White;
        private int percent = -1;
        private Icon icon = Icon.None;
        private bool logo;
        public const int RefreshWidth = 44;
        private bool refresh;

        /// <summary>Logo retilo (res\logo.bmp, biały napis na kolorze paska), wczytane raz; null = brak, wtedy sam tekst.</summary>
        private static Bitmap logoImage;
        private static bool logoLoaded;

        private static Bitmap LogoImage
        {
            get
            {
                if (!logoLoaded)
                {
                    logoLoaded = true;
                    try
                    {
                        using (Stream stream = Assembly.GetExecutingAssembly().GetManifestResourceStream("logo.bmp"))
                        {
                            logoImage = stream == null ? null : new Bitmap(stream);
                        }
                    }
                    catch (Exception)
                    {
                        logoImage = null;
                    }
                }
                return logoImage;
            }
        }

        /// <summary>Logo przed tekstem po lewej (ekran główny i parowanie).</summary>
        public void ShowLogo(bool on)
        {
            if (logo != on)
            {
                logo = on;
                Invalidate();
            }
        }

        public void Show(Icon newIcon, string leftText, string rightText, Color background, Color foreground, int progress)
        {
            if (left == leftText && right == rightText && back == background && percent == progress && icon == newIcon)
            {
                return;
            }
            icon = newIcon;
            left = leftText;
            right = rightText;
            back = background;
            ink = foreground;
            percent = progress;
            Invalidate();
        }

        /// <summary>Ikona odświeżania z prawej strony (od 1.24.0): dotknięcie paska pobiera dane.</summary>
        public void ShowRefresh(bool on)
        {
            if (refresh != on)
            {
                refresh = on;
                Invalidate();
            }
        }

        /// <summary>Przełącznik w lewym rogu paska (pusty tekst = bez niego); włączony jest niebieski.</summary>
        public void ShowToggle(string text, bool on)
        {
            if (toggle != text || toggled != on)
            {
                toggle = text;
                toggled = on;
                Invalidate();
            }
        }

        /// <summary>Drugi przełącznik za pierwszym (od 1.8.3, np. „1 na skan” w protokole); pusty tekst = bez niego.</summary>
        public void ShowToggle2(string text, bool on)
        {
            if (toggle2 != text || toggled2 != on)
            {
                toggle2 = text;
                toggled2 = on;
                Invalidate();
            }
        }

        private int FirstWidth
        {
            get { return toggle.Length > 0 ? ToggleWidth : 0; }
        }

        private int IconLeft
        {
            get { return FirstWidth + (toggle2.Length > 0 ? ToggleWidth : 0); }
        }

        public bool OnToggle(int x)
        {
            return x < FirstWidth;
        }

        public bool OnToggle2(int x)
        {
            return x >= FirstWidth && x < IconLeft;
        }

        public bool OnIcon(int x)
        {
            return icon != Icon.None && x >= IconLeft && x < IconLeft + IconWidth;
        }

        protected override void Draw(Graphics g, int width, int height)
        {
            Fill(g, back, 0, 0, width, height);
            if (refresh)
            {
                width -= RefreshWidth;
                DrawRefresh(g, width, height);
            }
            if (percent >= 0)
            {
                Fill(g, Theme.GoodBack, 0, 0, width * percent / 100, height);
            }
            int y = (height - LineHeight(g, Theme.Bold)) / 2;
            int start = IconLeft + 5;
            if (toggle.Length > 0)
            {
                Fill(g, toggled ? Theme.Selected : Theme.Ink, 0, 0, ToggleWidth - 1, height);
                Fill(g, Theme.Paper, ToggleWidth - 1, 0, 1, height);
                int textWidth = TextWidth(g, toggle, Theme.Bold);
                Write(g, toggle, Theme.Bold, toggled ? Theme.Ink : Color.White, (ToggleWidth - textWidth) / 2, y);
            }
            if (toggle2.Length > 0)
            {
                int x0 = FirstWidth;
                Fill(g, toggled2 ? Theme.Selected : Theme.Ink, x0, 0, ToggleWidth - 1, height);
                Fill(g, Theme.Paper, x0 + ToggleWidth - 1, 0, 1, height);
                int textWidth = TextWidth(g, toggle2, Theme.Bold);
                Write(g, toggle2, Theme.Bold, toggled2 ? Theme.Ink : Color.White, x0 + (ToggleWidth - textWidth) / 2, y);
            }
            if (icon != Icon.None)
            {
                DrawIcon(g, height);
                start = IconLeft + IconWidth + 3;
            }
            // Logo ma tło w kolorze zwykłego paska; na czerwonym (słaba bateria) zostaje sam napis.
            Bitmap image = logo ? LogoImage : null;
            if (image != null && back == Theme.Ink)
            {
                g.DrawImage(image, start + 1, (height - image.Height) / 2);
                start += image.Width + 8;
            }
            else if (logo)
            {
                Write(g, "retilo", Theme.Bold, ink, start, y);
                start += TextWidth(g, "retilo ", Theme.Bold);
            }
            int rightWidth = TextWidth(g, right, Theme.Bold);
            Write(g, Cut(g, left, Theme.Bold, width - rightWidth - start - 11), Theme.Bold, ink, start, y);
            Write(g, right, Theme.Bold, ink, width - rightWidth - 5, y);
        }

        /// <summary>Strzałka po okręgu; Compact Framework nie rysuje łuków, więc łuk jest z krótkich kresek.</summary>
        private static void DrawRefresh(Graphics g, int left, int height)
        {
            Fill(g, Theme.Ink, left, 0, RefreshWidth, height);
            int x = left + RefreshWidth / 2;
            int y = height / 2;
            const int radius = 9;
            using (Pen pen = new Pen(Color.White, 3))
            {
                Point from = OnCircle(x, y, radius, -20);
                for (int angle = 10; angle <= 280; angle += 30)
                {
                    Point to = OnCircle(x, y, radius, angle);
                    g.DrawLine(pen, from.X, from.Y, to.X, to.Y);
                    from = to;
                }
            }
            using (SolidBrush brush = new SolidBrush(Color.White))
            {
                g.FillPolygon(brush, new Point[] { new Point(x + 1, y - radius - 6), new Point(x + 1, y - radius + 6),
                    new Point(x + 9, y - radius) });
            }
        }

        /// <summary>Punkt okręgu; kąt w stopniach od prawej strony zgodnie z zegarem.</summary>
        private static Point OnCircle(int x, int y, int radius, int angle)
        {
            double radians = angle * Math.PI / 180;
            return new Point(x + (int)Math.Round(radius * Math.Cos(radians)), y + (int)Math.Round(radius * Math.Sin(radians)));
        }

        /// <summary>
        /// Ikona cofania, kosza i przywracania: od 1.12.0 większa i grubsza (pole dotyku 50 px), bo na małym ekranie
        /// trudno było w nią trafić.
        /// </summary>
        private void DrawIcon(Graphics g, int height)
        {
            Color color = Color.White;
            if (icon != Icon.Back)
            {
                Fill(g, icon == Icon.Trash ? Theme.Bad : Theme.Ink, IconLeft, 0, IconWidth, height);
            }
            int x = IconLeft + IconWidth / 2;
            int y = height / 2;
            using (Pen pen = new Pen(color, 3))
            {
                if (icon == Icon.Trash)
                {
                    g.DrawLine(pen, x - 11, y - 8, x + 11, y - 8);
                    g.DrawLine(pen, x - 4, y - 11, x + 4, y - 11);
                    g.DrawLine(pen, x - 8, y - 6, x - 6, y + 11);
                    g.DrawLine(pen, x + 8, y - 6, x + 6, y + 11);
                    g.DrawLine(pen, x - 6, y + 11, x + 6, y + 11);
                    g.DrawLine(pen, x - 2, y - 3, x - 2, y + 7);
                    g.DrawLine(pen, x + 2, y - 3, x + 2, y + 7);
                }
                else if (icon == Icon.Undo)
                {
                    g.DrawLine(pen, x - 11, y - 3, x - 5, y - 9);
                    g.DrawLine(pen, x - 11, y - 3, x - 5, y + 3);
                    g.DrawLine(pen, x - 11, y - 3, x + 6, y - 3);
                    g.DrawLine(pen, x + 6, y - 3, x + 11, y + 2);
                    g.DrawLine(pen, x + 11, y + 2, x + 11, y + 5);
                    g.DrawLine(pen, x + 11, y + 5, x + 6, y + 10);
                    g.DrawLine(pen, x + 6, y + 10, x - 6, y + 10);
                }
                else
                {
                    g.DrawLine(pen, x + 5, y - 11, x - 6, y);
                    g.DrawLine(pen, x - 6, y, x + 5, y + 11);
                }
            }
        }
    }
}
