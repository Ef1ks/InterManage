using System;
using System.Drawing;
using System.Windows.Forms;

namespace Intermanage.Collector
{
    /// <summary>
    /// Menu → Ustawienia: podświetlenie, jasność, głośność, różne dźwięki, wibracja, wielkość tekstu, kalibracja
    /// ekranu i rzadziej używane pozycje dawnego Menu (drukarka naklejek, kalibracja drukarki, dziennik, stan sieci,
    /// o programie), które otwiera główne okno po zamknięciu tego (Chosen). Każdy wiersz to przycisk, który przełącza na kolejną wartość (dotknięcie, cyfra albo Enter);
    /// strzałki chodzą po wierszach, Esc zamyka. Zmiana zapisuje się od razu.
    /// </summary>
    internal class SettingsForm : Form
    {
        private const int Pad = 6;

        private readonly Label title = new Label();
        private readonly Label hint = new Label();
        private readonly Button timeout = new Button();
        private readonly Button brightness = new Button();
        private readonly Button volume = new Button();
        private readonly Button sounds = new Button();
        private readonly Button vibrate = new Button();
        private readonly Button textSize = new Button();
        private readonly Button calibrate = new Button();
        private readonly Button stickerPrinter = new Button();
        private readonly Button calibratePrinter = new Button();
        private readonly Button sendLog = new Button();
        private readonly Button inventory = new Button();
        private readonly Button network = new Button();
        private readonly Button about = new Button();
        private readonly Button back = new Button();
        private readonly VScrollBar scroll = new VScrollBar();
        private readonly Button[] rows;
        private readonly int startTextSize = Settings.TextSize;
        private object lastRow;
        private int lastRowAt;
        private int rowHeight;
        private int rowsTop;

        /// <summary>Pozycja, którą po zamknięciu okna otwiera główne okno.</summary>
        public enum Action
        {
            None,
            StickerPrinter,
            CalibratePrinter,
            SendLog,
            Inventory,
            Network,
            About,
        }

        public Action Chosen = Action.None;

        public SettingsForm()
        {
            // Wiersze przed ustawieniem wyglądu okna: zmiana ramki daje OnResize, a Arrange potrzebuje wierszy
            // (w 1.11.0 dawało to NullReferenceException przy otwieraniu ustawień).
            rows = new Button[] { timeout, brightness, volume, sounds, vibrate, textSize, calibrate, stickerPrinter,
                calibratePrinter, sendLog, inventory, network, about, back };
            Text = "Ustawienia kolektora";
            BackColor = Theme.Paper;
            FormBorderStyle = FormBorderStyle.None;
            ControlBox = false;
            KeyPreview = true;

            title.Font = Theme.Title;
            title.ForeColor = Theme.Ink;
            title.Text = "Ustawienia kolektora";
            hint.Font = Theme.Small;
            hint.ForeColor = Theme.Muted;
            hint.Text = "Dotknij albo naciśnij cyfrę, żeby zmienić. Esc wraca.";

            foreach (Button row in rows)
            {
                row.Font = Theme.Bold;
                row.Click += new EventHandler(OnRow);
                Controls.Add(row);
            }
            Controls.Add(title);
            Controls.Add(hint);
            scroll.ValueChanged += new EventHandler(OnScroll);
            Controls.Add(scroll);
            Backlight.Describe();
            ShowValues();
        }

        /// <summary>Wielkość tekstu zmieniona w oknie: działa po ponownym uruchomieniu programu.</summary>
        public bool RestartNeeded
        {
            get { return Settings.TextSize != startTextSize; }
        }

        protected override void OnLoad(EventArgs e)
        {
            base.OnLoad(e);
            FillScreen();
            Arrange();
            FocusRow(0);
        }

        protected override void OnResize(EventArgs e)
        {
            base.OnResize(e);
            Arrange();
        }

        private void FillScreen()
        {
            if (Native.OnDevice)
            {
                Rectangle all = Screen.PrimaryScreen.Bounds;
                Native.FillScreen(Handle, all.Width, all.Height);
            }
            else
            {
                ClientSize = new Size(320, 320);
            }
        }

        private void Arrange()
        {
            if (rows == null)
            {
                return;
            }
            int width = ClientSize.Width - 2 * Pad;
            int y = Pad;
            title.Bounds = new Rectangle(Pad, y, width, Theme.S(20));
            y += Theme.S(20);
            hint.Bounds = new Rectangle(Pad, y, width, Theme.S(16));
            y += Theme.S(18);
            rowsTop = y;
            int room = Math.Max(0, ClientSize.Height - y - Pad);
            rowHeight = Math.Max(Theme.S(24), Math.Min(Theme.S(32), room / rows.Length - 3));
            // Wierszy więcej niż miejsca: suwak z prawej, a strzałki i cyfry przewijają do zaznaczonego.
            int visible = Math.Max(1, (room + 3) / (rowHeight + 3));
            bool scrolls = visible < rows.Length;
            int scrollWidth = scrolls ? Theme.S(14) : 0;
            scroll.Visible = scrolls;
            if (scrolls)
            {
                scroll.Bounds = new Rectangle(ClientSize.Width - Pad - scrollWidth, rowsTop, scrollWidth, room);
                scroll.Minimum = 0;
                scroll.Maximum = rows.Length - 1;
                scroll.LargeChange = visible;
                if (scroll.Value > rows.Length - visible)
                {
                    scroll.Value = rows.Length - visible;
                }
            }
            else if (scroll.Value != 0)
            {
                scroll.Value = 0;
            }
            PlaceRows(width - (scrolls ? scrollWidth + 3 : 0));
        }

        private void PlaceRows(int width)
        {
            int first = scroll.Visible ? scroll.Value : 0;
            int y = rowsTop;
            int bottom = ClientSize.Height - Pad;
            for (int i = 0; i < rows.Length; i++)
            {
                bool shown = i >= first && y + rowHeight <= bottom + 1;
                rows[i].Visible = shown;
                if (shown)
                {
                    rows[i].Bounds = new Rectangle(Pad, y, width, rowHeight);
                    y += rowHeight + 3;
                }
            }
        }

        private void OnScroll(object sender, EventArgs e)
        {
            Arrange();
        }

        /// <summary>Wiersz poza ekranem: przewija tak, żeby był widoczny, i daje mu fokus.</summary>
        private void FocusRow(int index)
        {
            if (scroll.Visible)
            {
                int visible = scroll.LargeChange;
                if (index < scroll.Value)
                {
                    scroll.Value = index;
                }
                else if (index >= scroll.Value + visible)
                {
                    scroll.Value = Math.Min(index - visible + 1, rows.Length - visible);
                }
            }
            rows[index].Focus();
        }

        private void ShowValues()
        {
            int seconds = Backlight.Timeout;
            int index = Array.IndexOf(Backlight.Timeouts, seconds);
            timeout.Text = "1 Podświetlenie: " + (index >= 0 ? Backlight.TimeoutNames[index]
                : seconds < 0 ? "jak w systemie" : seconds + " s");
            int level = Backlight.Brightness;
            brightness.Text = "2 Jasność: " + (level < 0 ? "brak w kolektorze" : LevelName(level));
            int sound = Feedback.Volume;
            volume.Text = "3 Głośność: " + (sound < 0 ? "jak w systemie" : Feedback.VolumeNames[sound]);
            sounds.Text = "4 Różne dźwięki błędów: " + (Feedback.DistinctSounds ? "tak" : "nie");
            vibrate.Text = "5 Wibracja: " + (!Feedback.CanVibrate ? "brak w kolektorze" : Feedback.Vibrate ? "tak" : "nie");
            textSize.Text = "6 Tekst: " + Theme.TextSizeNames[Settings.TextSize]
                + (RestartNeeded ? " (po ponownym uruchomieniu)" : "");
            calibrate.Text = "7 Kalibruj ekran";
            Printer sticker = Printers.StickerChosen;
            stickerPrinter.Text = "8 Drukarka naklejek: " + (sticker == null ? "brak" : sticker.Name);
            calibratePrinter.Text = "9 Kalibruj drukarkę";
            sendLog.Text = "0 Wyślij dziennik";
            inventory.Text = "Tryb inwentaryzacji: " + (Settings.InventoryMode ? "tak" : "nie");
            network.Text = "Stan sieci";
            about.Text = "O programie";
            back.Text = "Wróć";
        }

        /// <summary>Jasność z rejestru (procenty albo poziomy 0-10) jako nazwa najbliższego poziomu.</summary>
        private static string LevelName(int value)
        {
            int percent = value <= 10 ? value * 10 : value;
            int best = 0;
            for (int i = 1; i < Backlight.Levels.Length; i++)
            {
                if (Math.Abs(Backlight.Levels[i] - percent) < Math.Abs(Backlight.Levels[best] - percent))
                {
                    best = i;
                }
            }
            return Backlight.LevelNames[best];
        }

        private void OnRow(object sender, EventArgs e)
        {
            // Enter na przycisku daje też jego własne kliknięcie: drugie w tej samej chwili jest pomijane.
            if (sender == lastRow && Environment.TickCount - lastRowAt < 300)
            {
                return;
            }
            lastRow = sender;
            lastRowAt = Environment.TickCount;
            if (sender == timeout)
            {
                int index = Array.IndexOf(Backlight.Timeouts, Backlight.Timeout);
                Backlight.SetTimeout(Backlight.Timeouts[(index + 1) % Backlight.Timeouts.Length]);
            }
            else if (sender == brightness)
            {
                int current = Backlight.Brightness;
                if (current < 0)
                {
                    Dialog.Info("Ten kolektor nie ma jasności w znanym miejscu. Jasność ustawisz w Ustawieniach systemu.",
                        "Jasność");
                }
                else
                {
                    int next = (Array.IndexOf(Backlight.LevelNames, LevelName(current)) + 1) % Backlight.Levels.Length;
                    Backlight.SetBrightness(Backlight.Levels[next]);
                }
            }
            else if (sender == volume)
            {
                // Z „jak w systemie” od razu na głośno, potem po kolei.
                Feedback.Volume = Feedback.Volume < 0 ? 3 : (Feedback.Volume + 1) % Feedback.VolumeNames.Length;
                Feedback.Play(Native.Sound.Ok);
            }
            else if (sender == sounds)
            {
                Feedback.DistinctSounds = !Feedback.DistinctSounds;
                Native.NotFoundBeep();
            }
            else if (sender == vibrate)
            {
                if (Feedback.CanVibrate)
                {
                    Feedback.Vibrate = !Feedback.Vibrate;
                    if (Feedback.Vibrate)
                    {
                        Feedback.Buzz(250);
                    }
                }
            }
            else if (sender == textSize)
            {
                Settings.TextSize = (Settings.TextSize + 1) % Theme.TextSizeNames.Length;
            }
            else if (sender == calibrate)
            {
                Calibrate();
            }
            else if (sender == back)
            {
                Close();
                return;
            }
            else
            {
                Chosen = sender == stickerPrinter ? Action.StickerPrinter
                    : sender == calibratePrinter ? Action.CalibratePrinter
                    : sender == sendLog ? Action.SendLog
                    : sender == inventory ? Action.Inventory
                    : sender == network ? Action.Network : Action.About;
                Close();
                return;
            }
            ShowValues();
        }

        private void Calibrate()
        {
            if (!Dialog.Ask("Kalibracja ekranu", "Ekran pokaże krzyżyki. Dotknij rysikiem dokładnie środka każdego, "
                + "aż kalibracja się skończy. Zacząć?", true))
            {
                return;
            }
            Log.Write("Kalibracja ekranu");
            if (!Native.CalibrateTouch())
            {
                Dialog.Info(Native.OnDevice ? "Ten kolektor nie pozwolił uruchomić kalibracji."
                    : "Kalibracja działa tylko na kolektorze.", "Kalibracja ekranu");
            }
            // Ekran systemowy mógł pokazać pasek zadań i przykryć okno.
            Native.ShowTaskbar(false);
            FillScreen();
        }

        protected override void OnKeyDown(KeyEventArgs e)
        {
            int focused = -1;
            for (int i = 0; i < rows.Length; i++)
            {
                if (rows[i].Focused)
                {
                    focused = i;
                }
            }
            if (e.KeyCode == Keys.Escape)
            {
                Close();
                e.Handled = true;
            }
            else if (e.KeyCode == Keys.Down || e.KeyCode == Keys.Up)
            {
                int next = focused < 0 ? 0 : (focused + (e.KeyCode == Keys.Down ? 1 : rows.Length - 1)) % rows.Length;
                FocusRow(next);
                e.Handled = true;
            }
            else if (e.KeyCode == Keys.Enter && focused >= 0)
            {
                OnRow(rows[focused], EventArgs.Empty);
                e.Handled = true;
            }
            base.OnKeyDown(e);
        }

        /// <summary>Cyfra wybiera wiersz 1-9, a 0 dziesiąty (klawiatura kolektora daje cyfry jako znaki).</summary>
        protected override void OnKeyPress(KeyPressEventArgs e)
        {
            int index = e.KeyChar == '0' ? 9 : e.KeyChar - '1';
            if (index >= 0 && index <= 9 && index < rows.Length)
            {
                FocusRow(index);
                OnRow(rows[index], EventArgs.Empty);
                e.Handled = true;
            }
            base.OnKeyPress(e);
        }
    }
}
