using System;
using System.Drawing;
using System.Windows.Forms;

namespace Intermanage.Collector
{
    /// <summary>
    /// Menu → Ustawienia kolektora: podświetlenie, jasność, głośność, różne dźwięki, wibracja, wielkość tekstu
    /// i kalibracja ekranu. Każdy wiersz to przycisk, który przełącza na kolejną wartość (dotknięcie, cyfra albo Enter);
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
        private readonly Button back = new Button();
        private readonly Button[] rows;
        private readonly int startTextSize = Settings.TextSize;
        private object lastRow;
        private int lastRowAt;

        public SettingsForm()
        {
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

            rows = new Button[] { timeout, brightness, volume, sounds, vibrate, textSize, calibrate, back };
            foreach (Button row in rows)
            {
                row.Font = Theme.Bold;
                row.Click += new EventHandler(OnRow);
                Controls.Add(row);
            }
            Controls.Add(title);
            Controls.Add(hint);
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
            timeout.Focus();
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
            int width = ClientSize.Width - 2 * Pad;
            int y = Pad;
            title.Bounds = new Rectangle(Pad, y, width, Theme.S(20));
            y += Theme.S(20);
            hint.Bounds = new Rectangle(Pad, y, width, Theme.S(16));
            y += Theme.S(18);
            int room = ClientSize.Height - y - Pad;
            int height = Math.Max(Theme.S(24), Math.Min(Theme.S(32), room / rows.Length - 3));
            foreach (Button row in rows)
            {
                row.Bounds = new Rectangle(Pad, y, width, height);
                y += height + 3;
            }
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
            back.Text = "8 Wróć";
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
                    MessageBox.Show("Ten kolektor nie ma jasności w znanym miejscu. Jasność ustawisz w Ustawieniach systemu.",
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
            ShowValues();
        }

        private void Calibrate()
        {
            if (MessageBox.Show("Ekran pokaże krzyżyki. Dotknij rysikiem dokładnie środka każdego, aż kalibracja się "
                + "skończy. Zacząć?", "Kalibracja ekranu", MessageBoxButtons.YesNo, MessageBoxIcon.Question,
                MessageBoxDefaultButton.Button1) != DialogResult.Yes)
            {
                return;
            }
            Log.Write("Kalibracja ekranu");
            if (!Native.CalibrateTouch())
            {
                MessageBox.Show(Native.OnDevice ? "Ten kolektor nie pozwolił uruchomić kalibracji."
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
                rows[next].Focus();
                e.Handled = true;
            }
            else if (e.KeyCode == Keys.Enter && focused >= 0)
            {
                OnRow(rows[focused], EventArgs.Empty);
                e.Handled = true;
            }
            base.OnKeyDown(e);
        }

        /// <summary>Cyfra wybiera wiersz (klawiatura kolektora daje cyfry jako znaki).</summary>
        protected override void OnKeyPress(KeyPressEventArgs e)
        {
            int index = e.KeyChar - '1';
            if (index >= 0 && index < rows.Length)
            {
                rows[index].Focus();
                OnRow(rows[index], EventArgs.Empty);
                e.Handled = true;
            }
            base.OnKeyPress(e);
        }
    }
}
