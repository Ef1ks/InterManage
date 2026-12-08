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
        /// <summary>Strony długiej listy (od 1.14.1): przyciski, które nie mieszczą się na ekranie, są na kolejnych.</summary>
        private readonly Button previous = new Button();
        private readonly Button next = new Button();
        private int perPage;
        private int page;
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
            previous.Font = Theme.Bold;
            previous.Text = "< Wcześniejsze";
            previous.Click += new EventHandler(OnPage);
            next.Font = Theme.Bold;
            next.Text = "Dalsze >";
            next.Click += new EventHandler(OnPage);
            previous.Visible = false;
            next.Visible = false;
            Controls.Add(previous);
            Controls.Add(next);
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
            // Zaznaczony przycisk z dalszej strony listy: od razu ta strona.
            Highlight();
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
            int textTop = Pad + titleHeight + Pad;
            // Lista dłuższa niż ekran (np. wszystkie kody artykułu przy naklejce) dostaje strony: w 1.13.0 przyciski
            // wychodziły ponad górną krawędź i połowy listy nie było widać.
            int rows = Math.Max(1, (height - textTop - Theme.S(30) - Pad + Pad) / (buttonHeight + Pad));
            bool paged = buttons.Length > rows;
            perPage = paged ? Math.Max(1, rows - 1) : buttons.Length;
            page = Math.Min(page, (buttons.Length - 1) / perPage);
            int shown = paged ? rows : buttons.Length;
            int buttonsTop = height - Pad - shown * (buttonHeight + Pad) + Pad;
            for (int i = 0; i < buttons.Length; i++)
            {
                int slot = i - page * perPage;
                buttons[i].Visible = slot >= 0 && slot < perPage;
                buttons[i].Bounds = new Rectangle(Pad, buttonsTop + Math.Max(0, slot) * (buttonHeight + Pad),
                    width - 2 * Pad, buttonHeight);
            }
            previous.Visible = paged;
            next.Visible = paged;
            if (paged)
            {
                int navTop = buttonsTop + perPage * (buttonHeight + Pad);
                int half = (width - 3 * Pad) / 2;
                previous.Bounds = new Rectangle(Pad, navTop, half, buttonHeight);
                next.Bounds = new Rectangle(2 * Pad + half, navTop, half, buttonHeight);
                int pages = (buttons.Length + perPage - 1) / perPage;
                previous.Enabled = page > 0;
                next.Enabled = page < pages - 1;
                title.Text = Text + "  (" + (page + 1) + "/" + pages + ")";
            }
            text.Bounds = new Rectangle(Pad, textTop, width - 2 * Pad, Math.Max(0, buttonsTop - Pad - textTop));
        }

        private void OnPage(object sender, EventArgs e)
        {
            ShowPage(page + (sender == next ? 1 : -1));
            selected = page * perPage;
            Highlight();
        }

        /// <summary>Strona z danym numerem (w granicach listy); bez stron nic nie robi.</summary>
        private void ShowPage(int number)
        {
            if (perPage <= 0 || perPage >= buttons.Length)
            {
                return;
            }
            int last = (buttons.Length - 1) / perPage;
            int wanted = Math.Max(0, Math.Min(last, number));
            if (wanted != page)
            {
                page = wanted;
                Arrange();
            }
        }

        private void Highlight()
        {
            if (perPage > 0)
            {
                ShowPage(selected / perPage);
            }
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
