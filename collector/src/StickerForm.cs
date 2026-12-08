using System;
using System.Drawing;
using System.Globalization;
using System.Threading;
using System.Windows.Forms;

namespace Intermanage.Collector
{
    /// <summary>
    /// Naklejka z przeceną z karty artykułu (Skanowanie, „Naklejka” w stopce albo Menu): nowa cena z „taniej o”, typ,
    /// przyczyna, ważne do, ilość naklejek, „bez przeceny” i „bez ceny”, jak okno przeceny w eMEA. Enter przechodzi do
    /// kolejnego pola, w ilości drukuje; Esc zamyka okno. Druk w tle na drukarce naklejek.
    /// </summary>
    internal class StickerForm : Form
    {
        private const int Pad = 6;
        private const int Row = 24;

        private readonly Sticker sticker;
        private readonly Printer printer;
        private readonly Label title = new Label();
        private readonly Label info = new Label();
        private readonly Button code = new Button();
        private readonly Label priceLabel = new Label();
        private readonly TextBox price = new TextBox();
        private readonly Label percent = new Label();
        private readonly Label kindLabel = new Label();
        private readonly Button kind = new Button();
        private readonly Label reasonLabel = new Label();
        private readonly ComboBox reason = new ComboBox();
        private readonly Label dateLabel = new Label();
        private readonly DateTimePicker date = new DateTimePicker();
        private readonly Label countLabel = new Label();
        private readonly TextBox count = new TextBox();
        private readonly CheckBox withoutMarkdown = new CheckBox();
        private readonly CheckBox withoutPrice = new CheckBox();
        private readonly CheckBox remember = new CheckBox();
        private readonly bool offerRemember;
        private readonly Label status = new Label();
        private readonly Button print = new Button();
        private readonly Button back = new Button();

        private int kindIndex;
        /// <summary>Wybrany kod: -1 = główny EAN, inaczej indeks w sticker.Codes.</summary>
        private int codeIndex = -1;
        private volatile bool printing;
        private string printResult = "";
        private bool printFailed;
        private byte[] printed;
        private StickerPreset preset;

        /// <summary>Ustawienia z wydrukowanej naklejki, gdy zaznaczono „Zapamiętaj”; inaczej null.</summary>
        public StickerPreset Preset
        {
            get { return preset; }
        }

        public StickerForm(Sticker sticker, Printer printer) : this(sticker, printer, false)
        {
        }

        /// <summary>
        /// Z offerRemember (Druk cenówek) okno ma „Zapamiętaj: kolejne tylko skanem”: przecena w procentach, typ, przyczyna,
        /// ważność i ilość zostają na kolektorze, a kolejny skan drukuje naklejkę bez tego okna.
        /// </summary>
        public StickerForm(Sticker sticker, Printer printer, bool offerRemember)
        {
            this.sticker = sticker;
            this.printer = printer;
            this.offerRemember = offerRemember;
            Text = "Naklejka";
            BackColor = Theme.Paper;
            FormBorderStyle = FormBorderStyle.None;
            ControlBox = false;
            KeyPreview = true;

            title.Font = Theme.Bold;
            title.ForeColor = Theme.Ink;
            title.Text = sticker.Name;
            info.Font = Theme.Small;
            info.ForeColor = Theme.Muted;
            ShowInfo();
            // Od 1.13.0 wybór multikodu przeceny (np. „50” + reszta EAN-u): kod i cena z kasy od razu na naklejce.
            // Od 1.14.1 na liście są wszystkie kody artykułu, a przycisk jest wyższy (pod palec).
            code.Font = Theme.Bold;
            code.Visible = sticker.Codes.Count > 0;
            code.Click += new EventHandler(OnCode);
            Caption(priceLabel, "Cena po przecenie");
            price.Font = Theme.Input;
            price.MaxLength = 9;
            price.TextChanged += new EventHandler(OnPriceTyped);
            percent.Font = Theme.Bold;
            percent.ForeColor = Theme.Good;
            Caption(kindLabel, "Typ naklejki");
            kind.Font = Theme.Bold;
            kind.Click += new EventHandler(OnKind);
            Caption(reasonLabel, "Przyczyna przeceny");
            reason.Font = Theme.Text;
            reason.DropDownStyle = ComboBoxStyle.DropDown;
            foreach (string text in StickerReasons.Load())
            {
                reason.Items.Add(text);
            }
            Caption(dateLabel, "Ważne do");
            date.Font = Theme.Text;
            date.Format = DateTimePickerFormat.Short;
            date.Value = DateTime.Today;
            Caption(countLabel, "Ile naklejek");
            count.Font = Theme.Input;
            count.MaxLength = 2;
            count.Text = "1";
            withoutMarkdown.Font = Theme.Small;
            withoutMarkdown.Text = "Bez przeceny";
            withoutMarkdown.CheckStateChanged += new EventHandler(OnPlainChanged);
            withoutPrice.Font = Theme.Small;
            withoutPrice.Text = "Bez ceny";
            withoutPrice.CheckStateChanged += new EventHandler(OnPlainChanged);
            remember.Font = Theme.Small;
            remember.Text = "Zapamiętaj: kolejne naklejki tylko skanem";
            remember.Visible = offerRemember;
            status.Font = Theme.Small;
            status.ForeColor = Theme.Muted;
            print.Font = Theme.Bold;
            print.Text = "Drukuj";
            print.Click += new EventHandler(OnPrint);
            back.Font = Theme.Bold;
            back.Text = "Wróć";
            back.Click += new EventHandler(OnBack);

            Control[] all = { title, info, code, priceLabel, price, percent, kindLabel, kind, reasonLabel, reason, dateLabel,
                date, countLabel, count, withoutMarkdown, withoutPrice, remember, status, print, back };
            foreach (Control control in all)
            {
                Controls.Add(control);
            }
            ShowKind();
            codeIndex = sticker.Chosen == null ? -1 : sticker.Codes.IndexOf(sticker.Chosen);
            ShowCode();
            status.Text = "Drukarka naklejek: " + printer.Name;
        }

        /// <summary>Cena na kasie i kod naklejki (bez kodu, gdy pokazuje go przycisk wyboru), pod nimi ostatni zakup.</summary>
        private void ShowInfo()
        {
            // Od 1.12.0 pod ceną na kasie ostatni zakup i dostawca, żeby nie przecenić poniżej zakupu.
            info.Text = "Na kasie: " + Sticker.Money(sticker.OldPrice)
                + (sticker.Codes.Count > 0 ? "" : "   " + sticker.Code)
                + (sticker.PurchaseNote.Length > 0 ? "\r\n" + sticker.PurchaseNote : "");
        }

        private static void Caption(Label label, string text)
        {
            label.Font = Theme.Small;
            label.ForeColor = Theme.Muted;
            label.Text = text;
        }

        protected override void OnLoad(EventArgs e)
        {
            base.OnLoad(e);
            if (Native.OnDevice)
            {
                Rectangle all = Screen.PrimaryScreen.Bounds;
                Native.FillScreen(Handle, all.Width, all.Height);
            }
            else
            {
                ClientSize = new Size(320, 320);
            }
            Arrange();
            // Zeskanowany multikod przeceny ma cenę z kasy, więc od razu przyczyna.
            if (sticker.FixedPrice)
            {
                reason.Focus();
            }
            else
            {
                price.Focus();
            }
        }

        protected override void OnResize(EventArgs e)
        {
            base.OnResize(e);
            Arrange();
        }

        /// <summary>Pola w dwóch kolumnach: etykieta nad polem, na dole stan i przyciski.</summary>
        private void Arrange()
        {
            int width = ClientSize.Width;
            int height = ClientSize.Height;
            int half = (width - 3 * Pad) / 2;
            int right = Pad * 2 + half;
            // Z przyciskiem kodu odstępy są ciaśniejsze, a przyciski na dole niższe, żeby wysoki przycisk kodu
            // (32, pod palec; w 1.13.0 miał 24 i trudno było w niego trafić) zmieścił się nad stanem.
            bool codes = code.Visible;
            int gap = codes ? 2 : 4;
            int bottom = codes ? 30 : 34;
            int y = Pad;
            title.Bounds = new Rectangle(Pad, y, width - 2 * Pad, codes ? 18 : 30);
            y += codes ? 18 : 30;
            info.Bounds = new Rectangle(Pad, y, width - 2 * Pad, 30);
            y += codes ? 30 : 32;
            if (codes)
            {
                code.Bounds = new Rectangle(Pad, y, width - 2 * Pad, 32);
                y += 32 + 2;
            }

            priceLabel.Bounds = new Rectangle(Pad, y, half, 14);
            kindLabel.Bounds = new Rectangle(right, y, half, 14);
            y += 14;
            price.Bounds = new Rectangle(Pad, y, half, Row);
            kind.Bounds = new Rectangle(right, y, half, Row);
            y += Row + 2;
            percent.Bounds = new Rectangle(Pad, y, width - 2 * Pad, 18);
            y += codes ? 18 : 20;

            reasonLabel.Bounds = new Rectangle(Pad, y, width - 2 * Pad, 14);
            y += 14;
            reason.Bounds = new Rectangle(Pad, y, width - 2 * Pad, Row);
            y += Row + gap;

            dateLabel.Bounds = new Rectangle(Pad, y, half, 14);
            countLabel.Bounds = new Rectangle(right, y, half, 14);
            y += 14;
            date.Bounds = new Rectangle(Pad, y, half, Row);
            count.Bounds = new Rectangle(right, y, half, Row);
            y += Row + gap;

            withoutMarkdown.Bounds = new Rectangle(Pad, y, half, 20);
            withoutPrice.Bounds = new Rectangle(right, y, half, 20);
            y += 22;
            remember.Bounds = new Rectangle(Pad, y, width - 2 * Pad, 18);
            if (remember.Visible)
            {
                y += 18;
            }

            int buttonsTop = height - Pad - bottom;
            int statusTop = Math.Max(y + 2, buttonsTop - 28);
            status.Bounds = new Rectangle(Pad, statusTop, width - 2 * Pad, Math.Max(14, buttonsTop - statusTop - 2));
            print.Bounds = new Rectangle(Pad, buttonsTop, half, bottom);
            back.Bounds = new Rectangle(right, buttonsTop, half, bottom);
        }

        // ---- pola ----

        private void OnKind(object sender, EventArgs e)
        {
            kindIndex = (kindIndex + 1) % Sticker.Kinds.Length;
            ShowKind();
        }

        private void ShowKind()
        {
            kind.Text = Sticker.Kinds[kindIndex];
        }

        /// <summary>
        /// „Kod”: lista z dużymi przyciskami (główny EAN, multikody przeceny z ceną na kasie i pozostałe kody artykułu),
        /// zaznaczony bieżący; dłuższa lista ma strony.
        /// </summary>
        private void OnCode(object sender, EventArgs e)
        {
            string[] options = new string[sticker.Codes.Count + 1];
            options[0] = "Główny EAN " + sticker.MainCode;
            for (int i = 0; i < sticker.Codes.Count; i++)
            {
                options[i + 1] = sticker.Codes[i].Describe();
            }
            int picked = Dialog.Pick("Kod na naklejce",
                "Multikod z (-%) ma cenę po przecenie na kasie.", options, codeIndex + 1);
            if (picked < 0)
            {
                return;
            }
            codeIndex = picked - 1;
            ShowCode();
            if (!sticker.FixedPrice)
            {
                price.Text = "";
                price.Focus();
            }
            else
            {
                reason.Focus();
            }
        }

        /// <summary>
        /// Multikod przeceny: jego kod na naklejce i cena z kasy w polu ceny (bez zmiany, bo kasa i tak weźmie tę),
        /// zawsze z przeceną. Główny EAN i inne kody: cena wpisana ręcznie.
        /// </summary>
        private void ShowCode()
        {
            StickerCode chosen = codeIndex < 0 ? null : sticker.Codes[codeIndex];
            sticker.Choose(chosen);
            if (!code.Visible)
            {
                return;
            }
            // Inny kod (puszka z czteropaka) ma swoją nazwę i cenę na kasie.
            title.Text = sticker.Name;
            ShowInfo();
            // Dotknięcie otwiera listę kodów; krótki napis, żeby cały mieścił się w przycisku.
            code.Text = "Kod " + sticker.Code + (sticker.FixedPrice ? " -" + chosen.Percent + "%" : "") + " (zmień)";
            bool manual = !sticker.FixedPrice;
            if (!manual)
            {
                withoutPrice.Checked = false;
                withoutMarkdown.Checked = false;
                price.Text = Sticker.Money(chosen.Price).Replace("zł", "");
            }
            price.Enabled = manual;
            withoutMarkdown.Enabled = manual;
            withoutPrice.Enabled = manual;
        }

        private void OnPriceTyped(object sender, EventArgs e)
        {
            decimal typed = TypedPrice();
            if (typed <= 0)
            {
                percent.Text = "";
                return;
            }
            if (typed >= sticker.OldPrice)
            {
                percent.ForeColor = Theme.Bad;
                percent.Text = "Cena nie jest niższa od " + Sticker.Money(sticker.OldPrice);
                return;
            }
            sticker.NewPrice = typed;
            // Cena brutto poniżej zakupu netto to na pewno strata.
            bool loss = sticker.PurchasePrice > 0 && typed < sticker.PurchasePrice;
            percent.ForeColor = loss ? Theme.Bad : Theme.Good;
            percent.Text = "Taniej o " + sticker.Percent + "%   " + (loss ? "poniżej zakupu!" : sticker.UnitPrice(typed));
        }

        /// <summary>Wpisana cena albo 0, gdy jej nie ma lub jest zła.</summary>
        private decimal TypedPrice()
        {
            string text = price.Text.Trim().Replace(',', '.');
            if (text.Length == 0)
            {
                return 0;
            }
            try
            {
                return decimal.Round(decimal.Parse(text, NumberStyles.AllowDecimalPoint, CultureInfo.InvariantCulture), 2);
            }
            catch (FormatException)
            {
                return 0;
            }
        }

        private void OnPlainChanged(object sender, EventArgs e)
        {
            // „Bez ceny” jest zawsze też bez przeceny, jak w eMEA.
            if (sender == withoutPrice && withoutPrice.Checked && !withoutMarkdown.Checked)
            {
                withoutMarkdown.Checked = true;
            }
            if (sender == withoutMarkdown && !withoutMarkdown.Checked && withoutPrice.Checked)
            {
                withoutPrice.Checked = false;
            }
            bool markdown = !withoutMarkdown.Checked;
            price.Enabled = markdown && !sticker.FixedPrice;
            kind.Enabled = markdown;
            reason.Enabled = markdown;
            date.Enabled = markdown;
        }

        // ---- klawisze ----

        protected override void OnKeyPress(KeyPressEventArgs e)
        {
            if (e.KeyChar == (char)27)
            {
                e.Handled = true;
                OnBack(this, EventArgs.Empty);
            }
            else if (e.KeyChar == '\r' || e.KeyChar == '\n')
            {
                e.Handled = true;
                Next();
            }
            else if ((price.Focused || count.Focused) && e.KeyChar != '\b'
                && !(e.KeyChar >= '0' && e.KeyChar <= '9') && !(price.Focused && (e.KeyChar == ',' || e.KeyChar == '.')))
            {
                e.Handled = true;
            }
            base.OnKeyPress(e);
        }

        /// <summary>Enter: cena, przyczyna, data, ilość, a w ilości (albo bez przeceny) drukuje.</summary>
        private void Next()
        {
            if (printing)
            {
                return;
            }
            if (withoutMarkdown.Checked || count.Focused || print.Focused)
            {
                OnPrint(this, EventArgs.Empty);
            }
            else if (price.Focused || code.Focused)
            {
                reason.Focus();
            }
            else if (reason.Focused)
            {
                date.Focus();
            }
            else
            {
                count.Focus();
                count.SelectAll();
            }
        }

        private void OnBack(object sender, EventArgs e)
        {
            if (!printing)
            {
                Close();
            }
        }

        // ---- druk ----

        private void OnPrint(object sender, EventArgs e)
        {
            if (printing)
            {
                return;
            }
            string problem = Fill();
            if (problem.Length > 0)
            {
                Native.ErrorBeep();
                status.ForeColor = Theme.Bad;
                status.Text = problem;
                return;
            }
            if (!sticker.WithoutMarkdown)
            {
                StickerReasons.Remember(sticker.Reason);
            }
            printing = true;
            printed = Cp1250.Encode(StickerZpl.Build(sticker));
            Cursor.Current = Cursors.WaitCursor;
            status.ForeColor = Theme.Muted;
            status.Text = "Drukuję na: " + printer.Name + "…";
            print.Enabled = false;
            Thread thread = new Thread(new ThreadStart(RunPrint));
            thread.IsBackground = true;
            thread.Start();
        }

        /// <summary>Pola do naklejki; opis problemu albo pusty tekst, gdy wszystko się zgadza.</summary>
        private string Fill()
        {
            sticker.WithoutMarkdown = withoutMarkdown.Checked;
            sticker.WithoutPrice = withoutPrice.Checked;
            sticker.Kind = Sticker.Kinds[kindIndex];
            sticker.Reason = reason.Text.Trim();
            sticker.ValidTo = date.Value.Date;
            int copies;
            try
            {
                copies = int.Parse(count.Text.Trim());
            }
            catch (FormatException)
            {
                copies = 0;
            }
            if (copies < 1 || copies > 99)
            {
                count.Focus();
                return "Ilość naklejek od 1 do 99.";
            }
            sticker.Count = copies;
            if (sticker.Code.Length == 0)
            {
                return "Artykuł nie ma kodu EAN.";
            }
            if (sticker.WithoutMarkdown)
            {
                return "";
            }
            decimal typed = TypedPrice();
            if (typed <= 0)
            {
                price.Focus();
                return "Wpisz cenę po przecenie.";
            }
            if (typed >= sticker.OldPrice)
            {
                price.Focus();
                return "Cena po przecenie musi być niższa niż " + Sticker.Money(sticker.OldPrice) + ".";
            }
            if (sticker.ValidTo < DateTime.Today)
            {
                date.Focus();
                return "Data „ważne do” nie może być wcześniejsza niż dziś.";
            }
            sticker.NewPrice = typed;
            return "";
        }

        private void RunPrint()
        {
            try
            {
                printResult = Printers.PrintSticker(printer, printed, sticker.Code);
                printFailed = false;
            }
            catch (BluetoothException error)
            {
                printResult = error.Message;
                printFailed = true;
            }
            catch (Exception error)
            {
                Log.Write("Naklejka na " + BluetoothLink.Bar(printer.Mac) + ": " + error);
                printResult = "Nie udało się wydrukować: " + error.Message;
                printFailed = true;
            }
            try
            {
                Invoke(new EventHandler(OnPrinted), new object[] { this, EventArgs.Empty });
            }
            catch (ObjectDisposedException)
            {
                // Okno już zamknięte.
            }
        }

        private void OnPrinted(object sender, EventArgs e)
        {
            printing = false;
            Cursor.Current = Cursors.Default;
            print.Enabled = true;
            if (printFailed)
            {
                Native.ErrorBeep();
                status.ForeColor = Theme.Bad;
                status.Text = printResult + " Drukuj: spróbuj jeszcze raz.";
                return;
            }
            Native.Beep();
            if (offerRemember && remember.Checked)
            {
                preset = StickerPreset.From(sticker);
            }
            Close();
        }
    }
}
