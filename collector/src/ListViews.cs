using System;
using System.Collections.Generic;
using System.Drawing;

namespace Intermanage.Collector
{
    /// <summary>
    /// Wybór listy protokołu: ponumerowane listy (nazwa, ile pozycji, czy wysłana), na dole „Nowa lista” i przywrócenie
    /// ostatnio usuniętej. Cyfra wybiera listę, 0 zakłada nową.
    /// </summary>
    internal class ListsMenu : RowView
    {
        private List<ProtocolStore> lists = new List<ProtocolStore>();
        private bool canCreate;
        private ProtocolStore removed;

        public void Show(List<ProtocolStore> newLists, bool create, ProtocolStore lastRemoved, ProtocolStore current)
        {
            lists = newLists;
            canCreate = create;
            removed = lastRemoved;
            Reset();
            int at = lists.IndexOf(current);
            for (int i = 0; i < at; i++)
            {
                Step(1, false);
            }
        }

        /// <summary>Wybrana lista albo null przy „Nowa lista” i przywracaniu.</summary>
        public ProtocolStore SelectedList
        {
            get { return Selected < lists.Count ? lists[Selected] : null; }
        }

        public bool NewSelected
        {
            get { return canCreate && Selected == lists.Count; }
        }

        public bool RestoreSelected
        {
            get { return removed != null && Selected == lists.Count + (canCreate ? 1 : 0); }
        }

        public int ListCount { get { return lists.Count; } }

        protected override int RowHeight { get { return Theme.S(52); } }

        protected override int Rows
        {
            get { return lists.Count + (canCreate ? 1 : 0) + (removed != null ? 1 : 0); }
        }

        protected override void DrawRow(Graphics g, int index, int y, int width, bool selected)
        {
            string mark;
            string title;
            string note;
            Color box = Theme.Ink;
            Color noteInk = Theme.Muted;
            if (index < lists.Count)
            {
                ProtocolStore list = lists[index];
                mark = list.Number.ToString();
                title = list.Title;
                int count = list.Count;
                note = count + " poz.";
                if (list.Waiting.Length > 0)
                {
                    note += Network.Online ? ", wysyłam" : ", czeka na Wi-Fi";
                    noteInk = Theme.Warning;
                }
                else if (list.Unsent)
                {
                    note += list.SentAt == DateTime.MinValue ? ", niewysłana" : ", zmiany do wysłania";
                    noteInk = count > 0 || list.SentAt != DateTime.MinValue ? Theme.Warning : Theme.Muted;
                }
                else if (list.SentAt != DateTime.MinValue)
                {
                    note += list.Locked ? ", " + list.LockedAs + " wysłana" : ", wysłana";
                    noteInk = Theme.Good;
                }
                if (list.Name.Length > 0 && count > 0)
                {
                    note += " · " + list.AutoName;
                }
            }
            else if (canCreate && index == lists.Count)
            {
                mark = "+";
                title = "Nowa lista";
                note = "klawisz 0; nazwa sama z rejonów albo własna";
            }
            else
            {
                mark = "‹";
                box = Theme.Muted;
                title = "Przywróć usuniętą";
                note = removed.Title;
            }
            Fill(g, box, 8, y + Theme.S(8), 36, 36);
            Write(g, mark, Theme.Number, Color.White, 8 + (36 - TextWidth(g, mark, Theme.Number)) / 2, y + Theme.S(12));
            Write(g, Cut(g, title, Theme.Title, width - 60), Theme.Title, Theme.Ink, 54, y + Theme.S(7));
            Write(g, Cut(g, note, Theme.Text, width - 60), Theme.Text, noteInk, 54, y + Theme.S(29));
        }
    }

    /// <summary>Własna nazwa listy; samo pole nazwy jest kontrolką nad tym widokiem.</summary>
    internal class NameView : Surface
    {
        public const int InputTop = 58;
        public const int InputLeft = 6;
        private string auto = "";
        private int number = 1;

        public void Show(int listNumber, string autoName)
        {
            number = listNumber;
            auto = autoName;
            Invalidate();
        }

        protected override void Draw(Graphics g, int width, int height)
        {
            Write(g, "Nazwa listy " + number, Theme.Title, Theme.Ink, 6, 6);
            Write(g, Cut(g, "np. dział, regał albo osoba", Theme.Text, width - 12), Theme.Text, Theme.Muted, 6, 30);
            int y = InputTop + 40;
            foreach (string line in Wrap(g, "Bez nazwy lista nazwie się sama: rejony z największą ilością (najwyżej 3) "
                + "i ilość sztuk" + (auto.Length > 0 ? ", teraz „" + auto + "”." : "."), Theme.Text, width - 12))
            {
                Write(g, line, Theme.Text, Theme.Muted, 6, y);
                y += LineHeight(g, Theme.Text) + 2;
            }
            Write(g, Cut(g, "Enter zapisuje, pusta = nazwa sama, Esc anuluje", Theme.Text, width - 8), Theme.Text,
                Theme.Muted, 4, height - 20);
        }
    }
}
