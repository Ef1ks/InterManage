using System;
using System.Drawing;
using System.Windows.Forms;

namespace Intermanage.Collector
{
    /// <summary>
    /// Pytania i komunikaty programu po polsku. Systemowe okno Windows CE ma przyciski po angielsku (Yes, No, OK), więc
    /// zamiast MessageBox jest to okno na cały ekran: tytuł, treść i duże przyciski. Strzałki i Tab zmieniają przycisk,
    /// Enter wybiera, 1 = pierwszy przycisk, 2 = drugi, Esc = drugi (albo zamyka komunikat).
    /// </summary>
    internal class Dialog : Form
    {
        private const int Pad = 8;
        private const int ButtonHeight = 40;

        /// <summary>Enter, który otworzył okno (np. druk Enterem), nie może od razu wybrać przycisku.</summary>
        private const int EnterDelay = 400;

        /// <summary>Okno jest otwarte: skany czekają, nie trafiają do okna pod spodem.</summary>
        public static bool Open;

        private readonly Label title = new Label();
        private readonly Label text = new Label();
        private readonly Button[] buttons;
        private readonly int shownAt = Environment.TickCount;
        private int selected;
        private int chosen = -1;
        private int escapeResult;

        private Dialog(string caption, string message, string[] options, int defaultOption)
        {
            // Przyciski przed ustawieniem wyglądu okna: zmiana ramki daje OnResize, a Arrange potrzebuje przycisków
            // (w 1.11.1-1.11.2 każdy komunikat, np. O programie, kończył się NullReferenceException).
            buttons = new Button[options.Length];
            Text = caption;
            BackColor = Theme.Paper;
            FormBorderStyle = FormBorderStyle.None;
            ControlBox = false;
            KeyPreview = true;

            title.Font = Theme.Title;
            title.ForeColor = Theme.Ink;
            title.Text = caption;
            text.Font = Theme.Text;
            text.ForeColor = Theme.Ink;
            text.Text = message;
            Controls.Add(title);
            Controls.Add(text);

            for (int i = 0; i < options.Length; i++)
            {
                Button button = new Button();
                button.Font = Theme.Bold;
                button.Text = (options.Length > 1 ? (i + 1) + ". " : "") + options[i];
                button.Click += new EventHandler(OnButton);
                buttons[i] = button;
                Controls.Add(button);
            }
            selected = Math.Max(0, Math.Min(defaultOption, options.Length - 1));
            Highlight();
        }

        /// <summary>Pytanie Tak / Nie; zwraca true przy „Tak”.</summary>
        public static bool Ask(string caption, string message, bool defaultYes)
        {
            return Ask(caption, message, "Tak", "Nie", defaultYes);
        }

        /// <summary>Pytanie z własnymi przyciskami (np. „Drukuj” / „Nie drukuj”); true przy pierwszym.</summary>
        public static bool Ask(string caption, string message, string yes, string no, bool defaultYes)
        {
            return Show(caption, message, new string[] { yes, no }, defaultYes ? 0 : 1) == 0;
        }

        /// <summary>Komunikat z jednym przyciskiem „OK”.</summary>
        public static void Info(string message, string caption)
        {
            Show(caption, message, new string[] { "OK" }, 0);
        }

        /// <summary>
        /// Lista do wyboru (od 1.13.0, np. kod naklejki): każda pozycja to duży przycisk, zaznaczona jest bieżąca.
        /// Zwraca numer wybranej pozycji albo -1 po Esc (bez zmiany).
        /// </summary>
        public static int Pick(string caption, string message, string[] options, int current)
        {
            return Show(caption, message, options, current, -1);
        }

        private static int Show(string caption, string message, string[] options, int defaultOption)
        {
            return Show(caption, message, options, defaultOption, options.Length - 1);
        }

        /// <summary>Okno z przyciskami; escapeResult = wynik po Esc albo zamknięciu bez wyboru.</summary>
        private static int Show(string caption, string message, string[] options, int defaultOption, int escapeResult)
        {
            bool wasOpen = Open;
            Open = true;
            try
            {
                using (Dialog dialog = new Dialog(caption, message, options, defaultOption))
                {
                    dialog.escapeResult = escapeResult;
                    dialog.ShowDialog();
                    return dialog.chosen < 0 ? escapeResult : dialog.chosen;
                }
            }
            finally
            {
                Open = wasOpen;
            }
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
            Focus();
        }

        protected override void OnResize(EventArgs e)
        {
            base.OnResize(e);
            Arrange();
        }

        /// <summary>Tytuł u góry, treść pod nim, przyciski jeden pod drugim na dole (duże, pod palec).</summary>
        private void Arrange()
        {
            if (buttons == null || buttons.Length == 0 || buttons[0] == null)
            {
                return;
            }
            int width = ClientSize.Width;
            int height = ClientSize.Height;
            int buttonHeight = Theme.S(ButtonHeight);
            int titleHeight = Theme.S(40);
            title.Bounds = new Rectangle(Pad, Pad, width - 2 * Pad, titleHeight);
            int buttonsTop = height - Pad - buttons.Length * (buttonHeight + Pad) + Pad;
            for (int i = 0; i < buttons.Length; i++)
            {
                buttons[i].Bounds = new Rectangle(Pad, buttonsTop + i * (buttonHeight + Pad), width - 2 * Pad, buttonHeight);
            }
            int textTop = Pad + titleHeight + Pad;
            text.Bounds = new Rectangle(Pad, textTop, width - 2 * Pad, Math.Max(0, buttonsTop - Pad - textTop));
        }

        private void Highlight()
        {
            for (int i = 0; i < buttons.Length; i++)
            {
                buttons[i].BackColor = i == selected ? Theme.Selected : Theme.Panel;
                buttons[i].ForeColor = Theme.Ink;
            }
        }

        private void Choose(int option)
        {
            chosen = option;
            DialogResult = DialogResult.OK;
            Close();
        }

        private void OnButton(object sender, EventArgs e)
        {
            Choose(Array.IndexOf(buttons, sender));
        }

        protected override void OnKeyDown(KeyEventArgs e)
        {
            switch (e.KeyCode)
            {
                case Keys.Up:
                case Keys.Left:
                    selected = (selected + buttons.Length - 1) % buttons.Length;
                    Highlight();
                    e.Handled = true;
                    break;
                case Keys.Down:
                case Keys.Right:
                case Keys.Tab:
                    selected = (selected + 1) % buttons.Length;
                    Highlight();
                    e.Handled = true;
                    break;
            }
            base.OnKeyDown(e);
        }

        protected override void OnKeyPress(KeyPressEventArgs e)
        {
            e.Handled = true;
            if (e.KeyChar == '\r' || e.KeyChar == '\n')
            {
                if (Environment.TickCount - shownAt >= EnterDelay)
                {
                    Choose(selected);
                }
            }
            else if (e.KeyChar == (char)27)
            {
                Choose(escapeResult);
            }
            else if (e.KeyChar >= '1' && e.KeyChar < '1' + buttons.Length)
            {
                Choose(e.KeyChar - '1');
            }
            base.OnKeyPress(e);
        }
    }
}
