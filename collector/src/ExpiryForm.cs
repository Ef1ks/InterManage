using System;
using System.Collections.Generic;
using System.Drawing;
using System.Globalization;
using System.Windows.Forms;

namespace Intermanage.Collector
{
    /// <summary>
    /// Daty ważności na kolektorze, osobne okno z ekranu głównego (4 Daty ważności).
    /// Wykładanie: skan, ilość i data, a przy partii z bazy samo potwierdzenie; strażnik ostrzega przed krótszą datą.
    /// Obchód: lista z przeglądarki podzielona na miejsca (regał, półka) po kolei na trasie; skan kodu z półki albo
    /// regału otwiera to miejsce, a skan artykułu od razu jego menu (brak, przecena, strata, ilość).
    /// Półki: skan kodu półki, potem skan artykułów dopisuje je na półkę; można zdjąć artykuł albo wyczyścić półkę.
    /// Wszystko działa bez sieci, wyniki idą na serwer przy odłożeniu na podstawkę.
    /// </summary>
    internal class ExpiryForm : Form
    {
        private enum Screen
        {
            Start, Scan, Confirm, Quantity, Guard, Legacy,
            Places, Place, Item, Adjust, Finished,
            ShelfScan, RackShelves, Shelf, ClearConfirm, RackPlaces
        }

        private const int ScanPause = 350;
        private const int Pad = 6;

        private readonly Catalog catalog;
        private readonly Scanner scanner;
        private readonly Label title = new Label();
        private readonly Label info = new Label();
        private readonly Label warning = new Label();
        private readonly TextBox field = new TextBox();
        private readonly TextBox second = new TextBox();
        private readonly Label fieldLabel = new Label();
        private readonly Label secondLabel = new Label();
        private readonly ListBox list = new ListBox();
        private readonly Button[] buttons = new Button[6];
        private readonly Timer scanTimer = new Timer();

        private Screen screen = Screen.Start;
        private List<Round> rounds = new List<Round>();
        private List<ExpiryBatch> pendingBase = new List<ExpiryBatch>();

        // Obchód: zakładka, miejsca na liście, otwarte miejsce (półka albo cały regał) i pozycja z menu.
        private Round round;
        private bool soldTab;
        private List<string> places = new List<string>();
        private string placeShelf;
        private string placeRack;
        private List<RoundItem> shown = new List<RoundItem>();
        // Regał zeskanowany na obchodzie: jego półki do wyboru cyfrą (1 = dół).
        private List<MapShelf> placeShelves = new List<MapShelf>();
        private RoundItem item;
        private Screen adjustReturn;

        // Układanie półki.
        private MapShelf editShelf;
        private MapRack chooseRack;
        private List<MapShelf> rackShelves = new List<MapShelf>();
        private List<ShelfProduct> shelfItems = new List<ShelfProduct>();

        // Wykładany artykuł.
        private Article article;
        private ExpiryBatch confirming;
        private decimal quantity;
        private DateTime expiry;

        public ExpiryForm(Catalog catalog, Scanner scanner)
        {
            this.catalog = catalog;
            this.scanner = scanner;
            Text = "Daty ważności";
            BackColor = Theme.Paper;
            FormBorderStyle = FormBorderStyle.None;
            ControlBox = false;
            KeyPreview = true;

            title.Font = Theme.Title;
            title.ForeColor = Theme.Ink;
            info.Font = Theme.Text;
            info.ForeColor = Theme.Ink;
            warning.Font = Theme.Title;
            warning.ForeColor = Theme.Bad;
            warning.BackColor = Theme.BadBack;
            warning.TextAlign = ContentAlignment.TopCenter;
            fieldLabel.Font = Theme.Small;
            fieldLabel.ForeColor = Theme.Muted;
            secondLabel.Font = Theme.Small;
            secondLabel.ForeColor = Theme.Muted;
            field.Font = Theme.Input;
            second.Font = Theme.Input;
            list.Font = Theme.Text;
            field.TextChanged += new EventHandler(OnFieldTyped);
            list.SelectedIndexChanged += new EventHandler(OnListSelected);
            Controls.Add(title);
            Controls.Add(info);
            Controls.Add(warning);
            Controls.Add(fieldLabel);
            Controls.Add(field);
            Controls.Add(secondLabel);
            Controls.Add(second);
            Controls.Add(list);
            for (int i = 0; i < buttons.Length; i++)
            {
                Button button = new Button();
                button.Font = Theme.Bold;
                button.Tag = i;
                button.Click += new EventHandler(OnButton);
                buttons[i] = button;
                Controls.Add(button);
            }
            scanTimer.Interval = ScanPause;
            scanTimer.Tick += new EventHandler(OnScanPause);
            scanner.Scanned += new EventHandler(OnScannerRead);
        }

        protected override void OnLoad(EventArgs e)
        {
            base.OnLoad(e);
            if (Native.OnDevice)
            {
                Rectangle all = System.Windows.Forms.Screen.PrimaryScreen.Bounds;
                Native.FillScreen(Handle, all.Width, all.Height);
            }
            else
            {
                ClientSize = new Size(320, 320);
            }
            ShowStart();
        }

        protected override void OnActivated(EventArgs e)
        {
            base.OnActivated(e);
            scanner.Active = true;
        }

        protected override void OnClosed(EventArgs e)
        {
            scanner.Scanned -= new EventHandler(OnScannerRead);
            scanTimer.Enabled = false;
            base.OnClosed(e);
        }

        // ---- układ ----

        /// <summary>Widok: tytuł, opis, ostrzeżenie, do dwóch pól, lista i do sześciu przycisków (po dwa w rzędzie).</summary>
        private void Arrange(string heading, string text, string alert, string firstLabel, string secondText,
            bool showList, string[] labels)
        {
            int width = ClientSize.Width;
            int height = ClientSize.Height;
            int y = Pad;
            title.Text = heading;
            title.Bounds = new Rectangle(Pad, y, width - 2 * Pad, 22);
            y += 24;
            info.Text = text;
            int infoHeight = text.Length == 0 ? 0 : Math.Min(84, 16 * (1 + text.Length / 34 + Count(text, '\n')));
            info.Bounds = new Rectangle(Pad, y, width - 2 * Pad, infoHeight);
            info.Visible = infoHeight > 0;
            y += infoHeight + (infoHeight > 0 ? 4 : 0);
            warning.Visible = alert.Length > 0;
            warning.Text = alert;
            if (warning.Visible)
            {
                warning.Bounds = new Rectangle(Pad, y, width - 2 * Pad, 56);
                y += 60;
            }
            fieldLabel.Visible = field.Visible = firstLabel != null;
            if (field.Visible)
            {
                fieldLabel.Text = firstLabel;
                fieldLabel.Bounds = new Rectangle(Pad, y, width - 2 * Pad, 14);
                field.Bounds = new Rectangle(Pad, y + 14, width - 2 * Pad, field.Height);
                y += 18 + field.Height;
            }
            secondLabel.Visible = second.Visible = secondText != null;
            if (second.Visible)
            {
                secondLabel.Text = secondText;
                secondLabel.Bounds = new Rectangle(Pad, y, width - 2 * Pad, 14);
                second.Bounds = new Rectangle(Pad, y + 14, width - 2 * Pad, second.Height);
                y += 18 + second.Height;
            }
            int rows = (labels.Length + 1) / 2;
            int buttonsTop = height - Pad - rows * 38;
            list.Visible = showList;
            if (showList)
            {
                list.Bounds = new Rectangle(Pad, y, width - 2 * Pad, Math.Max(40, buttonsTop - y - 4));
            }
            int half = (width - 3 * Pad) / 2;
            for (int i = 0; i < buttons.Length; i++)
            {
                bool visible = i < labels.Length && labels[i] != null;
                buttons[i].Visible = visible;
                if (visible)
                {
                    buttons[i].Text = labels[i];
                    int row = i / 2;
                    bool full = labels.Length % 2 == 1 && i == labels.Length - 1;
                    buttons[i].Bounds = new Rectangle(Pad + (full ? 0 : (i % 2) * (half + Pad)), buttonsTop + row * 38,
                        full ? width - 2 * Pad : half, 34);
                }
            }
        }

        private static int Count(string text, char wanted)
        {
            int count = 0;
            foreach (char c in text)
            {
                if (c == wanted)
                {
                    count++;
                }
            }
            return count;
        }

        // ---- ekran startowy ----

        private void ShowStart()
        {
            screen = Screen.Start;
            round = null;
            rounds = Expiry.Rounds;
            List<string> labels = new List<string>();
            labels.Add("1 Wykładanie");
            labels.Add("2 Półki: układanie");
            for (int i = 0; i < rounds.Count && labels.Count < 5; i++)
            {
                labels.Add((i + 3) + " " + rounds[i].Name + " (" + OpenCount(rounds[i]) + ")");
            }
            labels.Add("0 Wróć");
            int waiting = Expiry.WaitingActions;
            string text = rounds.Count == 0
                ? "Brak obchodów. Wybierz alejki w Intermanage (Mapa sklepu › Obchody) i postaw kolektor na podstawce."
                : "Obchody z Intermanage. Kod z półki otwiera ją od razu.";
            if (waiting > 0)
            {
                text += "\nDo wysłania: " + waiting + " (na podstawce).";
            }
            field.Text = "";
            Arrange("Daty ważności", text, "", null, null, false, labels.ToArray());
        }

        private static int OpenCount(Round source)
        {
            int open = 0;
            foreach (RoundItem candidate in source.Items)
            {
                if (!candidate.Done)
                {
                    open++;
                }
            }
            return open;
        }

        // ---- wykładanie ----

        private void ShowScan(string note)
        {
            screen = Screen.Scan;
            article = null;
            confirming = null;
            field.Text = "";
            Arrange("Wykładanie", note.Length > 0 ? note : "Zeskanuj towar, który wykładasz na półkę.", "",
                "Kod (skan albo EAN i Enter)", null, false, new string[] { "Wróć" });
            field.Focus();
        }

        private void OnArticle(Article found)
        {
            article = found;
            pendingBase.Clear();
            foreach (ExpiryBatch batch in Expiry.OpenOf(found.Itm8))
            {
                if (batch.Source == "B" && !batch.Confirmed && batch.Id.Length > 0)
                {
                    pendingBase.Add(batch);
                }
            }
            if (pendingBase.Count > 0)
            {
                ShowConfirm();
            }
            else
            {
                ShowQuantity(null);
            }
        }

        /// <summary>Partie z dostawy z bazy: data z pliku bazy, wystarczy potwierdzić (bez reakcji i tak obowiązują).</summary>
        private void ShowConfirm()
        {
            screen = Screen.Confirm;
            list.Items.Clear();
            foreach (ExpiryBatch batch in pendingBase)
            {
                list.Items.Add(batch.Expiry.ToString("dd.MM.yyyy") + " · " + Expiry.Text(batch.Quantity) + " szt. (z bazy)");
            }
            list.SelectedIndex = 0;
            Arrange(article.Name, "Dostawa z bazy ma już datę ważności. Zgadza się?", "", null, null, true,
                new string[] { "Zgadza się", "Inna data/ilość", "Nowa partia", "Wróć" });
        }

        private void ShowQuantity(ExpiryBatch correct)
        {
            screen = Screen.Quantity;
            confirming = correct;
            field.Text = correct == null ? "" : Expiry.Text(correct.Quantity);
            second.Text = correct == null ? "" : correct.Expiry.ToString("ddMMyy");
            Arrange(article.Name, OldestText(), "", "Ilość wykładana", "Data ważności (DDMMRR)", false,
                new string[] { "Dalej", "Wróć" });
            field.Focus();
        }

        private string OldestText()
        {
            List<ExpiryBatch> open = Expiry.OpenOf(article.Itm8);
            return open.Count == 0 ? "Na półce bez śledzonej partii."
                : "Na półce najkrótsza data: " + open[0].Expiry.ToString("dd.MM.yyyy");
        }

        private void AfterQuantity()
        {
            decimal value;
            DateTime day;
            if (!TryNumber(field.Text, out value))
            {
                Native.ErrorBeep();
                field.Focus();
                return;
            }
            if (!Expiry.TryParseTyped(second.Text, out day))
            {
                Native.ErrorBeep();
                second.Focus();
                return;
            }
            quantity = value;
            expiry = day;
            // Strażnik kolejności: krótsza data niż na półce idzie na przód.
            DateTime oldest = DateTime.MaxValue;
            foreach (ExpiryBatch batch in Expiry.OpenOf(article.Itm8))
            {
                if (batch != confirming && batch.Expiry < oldest)
                {
                    oldest = batch.Expiry;
                }
            }
            if (oldest != DateTime.MaxValue && day < oldest)
            {
                screen = Screen.Guard;
                Native.ErrorBeep();
                Arrange(article.Name, "Na półce stoi towar z datą " + oldest.ToString("dd.MM.yyyy") + ".",
                    "Uwaga! Krótsza data niż na półce\nwyłóż NA PRZÓD", null, null, false, new string[] { "Wyłożę na przód" });
                return;
            }
            AfterGuard();
        }

        private void AfterGuard()
        {
            if (confirming == null && Expiry.OpenOf(article.Itm8).Count == 0 && Expiry.AskLegacy(article.Itm8, article.Subfamily))
            {
                screen = Screen.Legacy;
                field.Text = "";
                Arrange(article.Name, "Ile starych sztuk stoi obecnie na półce?", "", "Stare sztuki", null, false,
                    new string[] { "0", "Zapisz" });
                field.Focus();
                return;
            }
            Save("");
        }

        private void Save(string legacy)
        {
            if (confirming != null)
            {
                Expiry.Record("CONFIRM", confirming.Id, article.Itm8, expiry, Expiry.Text(quantity), "", "");
            }
            else
            {
                Expiry.Record("NEW", "", article.Itm8, expiry, Expiry.Text(quantity), legacy, "");
            }
            Native.Beep();
            ShowScan("Zapisano: " + article.Name + ", " + expiry.ToString("dd.MM.yyyy") + ". Zeskanuj kolejny.");
        }

        // ---- obchód: miejsca ----

        /// <summary>Miejsca obchodu (półki) z otwartymi pozycjami zakładki, po kolei na trasie.</summary>
        private void ShowPlaces()
        {
            screen = Screen.Places;
            int check = 0;
            int sold = 0;
            places = new List<string>();
            Dictionary<string, int> counts = new Dictionary<string, int>();
            foreach (RoundItem candidate in round.Items)
            {
                if (candidate.Done)
                {
                    continue;
                }
                bool likelySold = candidate.Risk == "L";
                if (likelySold)
                {
                    sold++;
                }
                else
                {
                    check++;
                }
                if (likelySold != soldTab)
                {
                    continue;
                }
                if (!counts.ContainsKey(candidate.ShelfId))
                {
                    counts[candidate.ShelfId] = 0;
                    places.Add(candidate.ShelfId);
                }
                counts[candidate.ShelfId]++;
            }
            if (check == 0 && sold == 0)
            {
                screen = Screen.Finished;
                Arrange(round.Name, "Wszystko sprawdzone. Obchód zniknie z kolektora, a wynik pójdzie na serwer na podstawce.",
                    "", null, null, false, new string[] { "Zakończ obchód", "Wróć" });
                return;
            }
            list.Items.Clear();
            foreach (string shelfId in places)
            {
                list.Items.Add(counts[shelfId] + " · " + Short(Expiry.Shelf(shelfId)));
            }
            if (places.Count > 0)
            {
                list.SelectedIndex = 0;
            }
            Arrange(round.Name, "Zeskanuj kod z półki albo regału, albo wybierz miejsce.", "", null, null, true,
                new string[] { (soldTab ? "" : "[") + "Sprawdzić " + check + (soldTab ? "" : "]"),
                    (soldTab ? "[" : "") + "Zeszło " + sold + (soldTab ? "]" : ""), "Otwórz", "Zakończ obchód", "Wróć" });
        }

        /// <summary>Miejsce bez alejki na początku (alejka jest w nazwie obchodu).</summary>
        private static string Short(MapShelf shelf)
        {
            if (shelf == null)
            {
                return "bez miejsca na mapie";
            }
            MapRack rack = Expiry.Rack(shelf.RackId);
            string label = Expiry.Label(shelf);
            return rack != null && rack.Aisle.Length > 0 && label.StartsWith(rack.Aisle + " · ")
                ? label.Substring(rack.Aisle.Length + 3) + " (" + rack.Aisle + ")" : label;
        }

        /// <summary>Otwarte miejsce: pozycje półki albo całego regału (obie zakładki).</summary>
        private void ShowPlace()
        {
            screen = Screen.Place;
            shown = new List<RoundItem>();
            foreach (RoundItem candidate in round.Items)
            {
                if (candidate.Done)
                {
                    continue;
                }
                bool here = placeShelf != null ? candidate.ShelfId == placeShelf
                    : placeRack != null && Expiry.Shelf(candidate.ShelfId) != null
                        && Expiry.Shelf(candidate.ShelfId).RackId == placeRack;
                if (here)
                {
                    shown.Add(candidate);
                }
            }
            if (shown.Count == 0)
            {
                Native.Beep();
                ShowPlaces();
                return;
            }
            list.Items.Clear();
            foreach (RoundItem candidate in shown)
            {
                MapShelf on = placeRack != null ? Expiry.Shelf(candidate.ShelfId) : null;
                list.Items.Add(Mark(candidate) + (on != null ? "P" + on.Position + " " : "")
                    + candidate.Expiry.ToString("dd.MM") + " " + candidate.Name);
            }
            list.SelectedIndex = 0;
            string heading = placeShelf != null ? Short(Expiry.Shelf(placeShelf))
                : Expiry.Rack(placeRack) != null ? Expiry.Rack(placeRack).Name : round.Name;
            Arrange(heading, Detail(Selected), "", null, null, true,
                new string[] { "Brak na półce", "Przeceniono", "Strata", "Ilość", "Miejsca" });
        }

        private static string Mark(RoundItem candidate)
        {
            return candidate.Risk == "H" ? "! " : candidate.Risk == "M" ? "? " : "~ ";
        }

        /// <summary>Menu jednej pozycji (po skanie artykułu na obchodzie).</summary>
        private void ShowItem(RoundItem found)
        {
            screen = Screen.Item;
            item = found;
            Arrange(found.Name, Detail(found) + "\n" + Expiry.Label(Expiry.Shelf(found.ShelfId)), "", null, null, false,
                new string[] { "Brak na półce", "Przeceniono", "Strata", "Ilość", "Wróć" });
        }

        private RoundItem Selected
        {
            get
            {
                int index = list.SelectedIndex;
                return index >= 0 && index < shown.Count ? shown[index] : null;
            }
        }

        private static string Detail(RoundItem candidate)
        {
            if (candidate == null)
            {
                return "";
            }
            string risk = candidate.Risk == "H" ? "leży na półce" : candidate.Risk == "M" ? "do sprawdzenia" : "pewnie zeszło";
            return candidate.Expiry.ToString("dd.MM.yyyy") + " · " + Expiry.Text(candidate.Quantity) + " szt. · " + risk
                + (candidate.Discounted ? " · przeceniony" : "") + "\nSprzedano: " + candidate.Sold;
        }

        private void OnListSelected(object sender, EventArgs e)
        {
            if (screen == Screen.Place)
            {
                info.Text = Detail(Selected);
            }
        }

        private void Act(RoundItem target, string action)
        {
            if (target == null)
            {
                Native.ErrorBeep();
                return;
            }
            Expiry.Record(action, target.BatchId, target.Itm8, DateTime.MinValue, "", "", round.Id);
            target.Done = true;
            Native.Beep();
            ShowPlace();
        }

        private void ShowAdjust(RoundItem target, Screen back)
        {
            if (target == null)
            {
                Native.ErrorBeep();
                return;
            }
            item = target;
            adjustReturn = back;
            screen = Screen.Adjust;
            field.Text = "";
            Arrange(target.Name, "Policz sztuki na półce z datą " + target.Expiry.ToString("dd.MM.yyyy") + ".", "",
                "Ilość na półce", null, false, new string[] { "Zapisz", "Wróć" });
            field.Focus();
        }

        private void SaveAdjust()
        {
            decimal value;
            if (item == null || !TryNumber(field.Text, out value))
            {
                Native.ErrorBeep();
                return;
            }
            Expiry.Record(value == 0 ? "DEPLETED" : "ADJUST", item.BatchId, item.Itm8, DateTime.MinValue,
                value == 0 ? "" : Expiry.Text(value), "", round.Id);
            item.Done = true;
            Native.Beep();
            ShowPlace();
        }

        /// <summary>Kod z półki albo regału na obchodzie: otwiera to miejsce.</summary>
        private void OpenPlace(string code)
        {
            MapShelf shelf = Expiry.ShelfByCode(code);
            MapRack rack = shelf == null ? Expiry.RackByCode(code) : null;
            if (shelf == null && rack == null)
            {
                Native.ErrorBeep();
                return;
            }
            placeShelf = shelf == null ? null : shelf.Id;
            placeRack = rack == null ? null : rack.Id;
            if (rack != null && ShowRackPlaces(rack))
            {
                return;
            }
            ShowPlace();
            if (screen != Screen.Place)
            {
                info.Text = "W tym miejscu nie ma nic do sprawdzenia.";
            }
        }

        /// <summary>
        /// Regał zeskanowany na obchodzie: jego półki z liczbą pozycji do sprawdzenia, wybór cyfrą (numer półki,
        /// 1 = dół) albo z listy; 0 otwiera cały regał. Regał z pozycjami na jednej półce otwiera się od razu (fałsz).
        /// </summary>
        private bool ShowRackPlaces(MapRack rack)
        {
            placeShelves = Expiry.ShelvesOf(rack.Id);
            Dictionary<string, int> counts = new Dictionary<string, int>();
            foreach (RoundItem candidate in round.Items)
            {
                if (!candidate.Done)
                {
                    counts[candidate.ShelfId] = (counts.ContainsKey(candidate.ShelfId) ? counts[candidate.ShelfId] : 0) + 1;
                }
            }
            int withItems = 0;
            foreach (MapShelf candidate in placeShelves)
            {
                if (counts.ContainsKey(candidate.Id))
                {
                    withItems++;
                }
            }
            if (withItems <= 1)
            {
                return false;
            }
            screen = Screen.RackPlaces;
            list.Items.Clear();
            int first = -1;
            for (int i = 0; i < placeShelves.Count; i++)
            {
                MapShelf candidate = placeShelves[i];
                int count = counts.ContainsKey(candidate.Id) ? counts[candidate.Id] : 0;
                if (count > 0 && first < 0)
                {
                    first = i;
                }
                list.Items.Add(ShelfWord(rack) + candidate.Position + (count > 0 ? " · " + count + " do sprawdzenia" : " · nic"));
            }
            list.SelectedIndex = first < 0 ? 0 : first;
            Arrange(rack.Name, "Wciśnij numer półki (1 = dół) albo wybierz z listy. 0 = cały regał.", "", null, null,
                true, new string[] { "Otwórz", "Cały regał", "Miejsca" });
            return true;
        }

        private static string ShelfWord(MapRack rack)
        {
            return rack.Kind == "SPLIT_PALLET" ? "Część " : "Półka ";
        }

        /// <summary>Półka regału o numerze (cyfra na klawiaturze) albo null.</summary>
        private static MapShelf ByPosition(List<MapShelf> shelves, int position)
        {
            foreach (MapShelf candidate in shelves)
            {
                if (candidate.Position == position)
                {
                    return candidate;
                }
            }
            return null;
        }

        /// <summary>Otwiera na obchodzie jedną półkę zeskanowanego regału.</summary>
        private void OpenRackPlace(MapShelf shelf)
        {
            if (shelf == null)
            {
                Native.ErrorBeep();
                return;
            }
            placeShelf = shelf.Id;
            placeRack = null;
            ShowPlace();
            if (screen != Screen.Place)
            {
                info.Text = "Na tej półce nie ma nic do sprawdzenia.";
            }
        }

        /// <summary>Artykuł zeskanowany na obchodzie: jego pozycja z listy (najpierw w otwartym miejscu).</summary>
        private void OpenItem(string code)
        {
            string itm8 = null;
            List<Match> found = catalog == null ? new List<Match>() : catalog.Find(code);
            if (found.Count > 0)
            {
                itm8 = Expiry.Key(catalog.Read(found[0].Index).Itm8);
            }
            RoundItem best = null;
            foreach (RoundItem candidate in round.Items)
            {
                if (candidate.Done)
                {
                    continue;
                }
                bool same = (itm8 != null && candidate.Itm8 == itm8)
                    || (candidate.Ean.Length > 0 && candidate.Ean.TrimStart('0') == code.Trim().TrimStart('0'));
                if (same && (best == null || candidate.ShelfId == placeShelf))
                {
                    best = candidate;
                }
            }
            if (best == null)
            {
                Native.ErrorBeep();
                info.Text = "Tego artykułu nie ma na liście obchodu.";
                return;
            }
            placeShelf = best.ShelfId;
            placeRack = null;
            ShowItem(best);
        }

        // ---- półki: układanie ----

        private void ShowShelfScan(string note)
        {
            screen = Screen.ShelfScan;
            editShelf = null;
            Arrange("Półki", note.Length > 0 ? note
                : "Zeskanuj kod z półki. Potem skanuj artykuły, które na niej stoją.", "", null, null, false,
                new string[] { "Wróć" });
        }

        private void OpenShelfEdit(string code)
        {
            MapShelf shelf = Expiry.ShelfByCode(code);
            if (shelf != null)
            {
                ShowShelf(shelf);
                return;
            }
            MapRack rack = Expiry.RackByCode(code);
            if (rack == null)
            {
                Native.ErrorBeep();
                ShowShelfScan("Nieznany kod " + code + ". Postaw kolektor na podstawce, żeby pobrać mapę.");
                return;
            }
            chooseRack = rack;
            rackShelves = Expiry.ShelvesOf(rack.Id);
            if (rackShelves.Count == 1)
            {
                ShowShelf(rackShelves[0]);
                return;
            }
            screen = Screen.RackShelves;
            list.Items.Clear();
            foreach (MapShelf candidate in rackShelves)
            {
                list.Items.Add((rack.Kind == "SPLIT_PALLET" ? "Część " : "Półka ") + candidate.Position + " ("
                    + Expiry.Products(candidate.Id).Count + " art.)");
            }
            if (rackShelves.Count > 0)
            {
                list.SelectedIndex = 0;
            }
            Arrange(rack.Name, "Wciśnij numer półki (1 = dół), wybierz z listy albo zeskanuj kod półki.", "", null,
                null, true, new string[] { "Otwórz", "Wróć" });
        }

        private void ShowShelf(MapShelf shelf)
        {
            screen = Screen.Shelf;
            editShelf = shelf;
            shelfItems = Expiry.Products(shelf.Id);
            list.Items.Clear();
            foreach (ShelfProduct product in shelfItems)
            {
                list.Items.Add(product.Name.Length > 0 ? product.Name : product.Itm8);
            }
            if (shelfItems.Count > 0)
            {
                list.SelectedIndex = shelfItems.Count - 1;
            }
            Arrange(Expiry.Label(shelf), shelfItems.Count + " art. Skanuj artykuły, które tu stoją.", "", null, null,
                true, new string[] { "Zdejmij zaznaczony", "Wyczyść półkę", "Inna półka", "Wróć" });
        }

        private void AddToShelf(string code)
        {
            List<Match> found = catalog == null ? new List<Match>() : catalog.Find(code);
            if (found.Count == 0)
            {
                Native.NotFoundBeep();
                info.Text = "Nie znaleziono: " + code;
                return;
            }
            Article product = catalog.Read(found[0].Index);
            string itm8 = Expiry.Key(product.Itm8);
            foreach (ShelfProduct existing in shelfItems)
            {
                if (existing.Itm8 == itm8)
                {
                    Native.Beep();
                    info.Text = "Już na tej półce: " + product.Name;
                    return;
                }
            }
            Expiry.RecordShelf("SHELF_ADD", editShelf.Id, product.Itm8, product.Ean, product.Name);
            Native.Beep();
            ShowShelf(editShelf);
            info.Text = "Dodano: " + product.Name + " (" + shelfItems.Count + " art.)";
        }

        // ---- zdarzenia ----

        private void OnButton(object sender, EventArgs e)
        {
            Press((int)((Button)sender).Tag);
        }

        private void Press(int index)
        {
            switch (screen)
            {
                case Screen.Start:
                    PressStart(index);
                    break;
                case Screen.Scan:
                    ShowStart();
                    break;
                case Screen.Confirm:
                    ExpiryBatch batch = pendingBase[Math.Max(0, list.SelectedIndex)];
                    if (index == 0)
                    {
                        confirming = batch;
                        quantity = batch.Quantity;
                        expiry = batch.Expiry;
                        Save("");
                    }
                    else if (index == 1)
                    {
                        ShowQuantity(batch);
                    }
                    else if (index == 2)
                    {
                        ShowQuantity(null);
                    }
                    else
                    {
                        ShowScan("");
                    }
                    break;
                case Screen.Quantity:
                    if (index == 0)
                    {
                        AfterQuantity();
                    }
                    else
                    {
                        ShowScan("");
                    }
                    break;
                case Screen.Guard:
                    AfterGuard();
                    break;
                case Screen.Legacy:
                    if (index == 0)
                    {
                        Save("0");
                    }
                    else
                    {
                        decimal legacy;
                        if (TryNumber(field.Text, out legacy))
                        {
                            Save(Expiry.Text(legacy));
                        }
                        else
                        {
                            Native.ErrorBeep();
                        }
                    }
                    break;
                case Screen.Places:
                    PressPlaces(index);
                    break;
                case Screen.Place:
                    PressActions(index, Selected, Screen.Place);
                    break;
                case Screen.Item:
                    PressActions(index, item, Screen.Item);
                    break;
                case Screen.Adjust:
                    if (index == 0)
                    {
                        SaveAdjust();
                    }
                    else if (adjustReturn == Screen.Item)
                    {
                        ShowItem(item);
                    }
                    else
                    {
                        ShowPlace();
                    }
                    break;
                case Screen.Finished:
                    if (index == 0)
                    {
                        Expiry.Finish(round.Id);
                    }
                    ShowStart();
                    break;
                case Screen.ShelfScan:
                    ShowStart();
                    break;
                case Screen.RackPlaces:
                    if (index == 0 && list.SelectedIndex >= 0 && list.SelectedIndex < placeShelves.Count)
                    {
                        OpenRackPlace(placeShelves[list.SelectedIndex]);
                    }
                    else if (index == 1)
                    {
                        placeShelf = null;
                        ShowPlace();
                    }
                    else
                    {
                        ShowPlaces();
                    }
                    break;
                case Screen.RackShelves:
                    if (index == 0 && list.SelectedIndex >= 0 && list.SelectedIndex < rackShelves.Count)
                    {
                        ShowShelf(rackShelves[list.SelectedIndex]);
                    }
                    else
                    {
                        ShowShelfScan("");
                    }
                    break;
                case Screen.Shelf:
                    PressShelf(index);
                    break;
                case Screen.ClearConfirm:
                    if (index == 0)
                    {
                        Expiry.RecordShelf("SHELF_CLEAR", editShelf.Id, "", "", "");
                        Native.Beep();
                    }
                    ShowShelf(editShelf);
                    if (index == 0)
                    {
                        info.Text = "Półka wyczyszczona. Skanuj artykuły, które teraz na niej stoją.";
                    }
                    break;
            }
        }

        private void PressStart(int index)
        {
            if (index == 0)
            {
                if (catalog == null)
                {
                    Native.ErrorBeep();
                    Arrange("Wykładanie", "Brak danych kartoteki: zostaw kolektor na podstawce.", "", null, null, false,
                        new string[] { "Wróć" });
                    screen = Screen.Scan;
                    return;
                }
                ShowScan("");
            }
            else if (index == 1)
            {
                ShowShelfScan("");
            }
            else if (index - 2 < rounds.Count && buttons[index].Text != "0 Wróć")
            {
                round = rounds[index - 2];
                soldTab = false;
                ShowPlaces();
            }
            else
            {
                Close();
            }
        }

        private void PressPlaces(int index)
        {
            if (index == 0 || index == 1)
            {
                soldTab = index == 1;
                ShowPlaces();
            }
            else if (index == 2)
            {
                if (list.SelectedIndex >= 0 && list.SelectedIndex < places.Count)
                {
                    placeShelf = places[list.SelectedIndex];
                    placeRack = null;
                    ShowPlace();
                }
            }
            else if (index == 3)
            {
                Expiry.Finish(round.Id);
                ShowStart();
            }
            else
            {
                ShowStart();
            }
        }

        private void PressActions(int index, RoundItem target, Screen from)
        {
            switch (index)
            {
                case 0:
                    Act(target, "DEPLETED");
                    break;
                case 1:
                    Act(target, "DISCOUNTED");
                    break;
                case 2:
                    Act(target, "WRITTEN_OFF");
                    break;
                case 3:
                    ShowAdjust(target, from);
                    break;
                default:
                    if (from == Screen.Item)
                    {
                        ShowPlace();
                    }
                    else
                    {
                        ShowPlaces();
                    }
                    break;
            }
        }

        private void PressShelf(int index)
        {
            if (index == 0)
            {
                int selected = list.SelectedIndex;
                if (selected < 0 || selected >= shelfItems.Count)
                {
                    Native.ErrorBeep();
                    return;
                }
                ShelfProduct product = shelfItems[selected];
                Expiry.RecordShelf("SHELF_REMOVE", editShelf.Id, product.Itm8, product.Ean, product.Name);
                Native.Beep();
                ShowShelf(editShelf);
                info.Text = "Zdjęto: " + product.Name;
            }
            else if (index == 1)
            {
                screen = Screen.ClearConfirm;
                Arrange(Expiry.Label(editShelf), "Zdjąć wszystkie artykuły z tej półki (" + shelfItems.Count
                    + ")? Potem zeskanuj to, co teraz na niej stoi.", "", null, null, false,
                    new string[] { "Tak, wyczyść", "Nie" });
            }
            else if (index == 2)
            {
                ShowShelfScan("");
            }
            else
            {
                ShowStart();
            }
        }

        protected override void OnKeyDown(KeyEventArgs e)
        {
            if (e.KeyCode == Keys.Enter)
            {
                e.Handled = true;
                OnEnter();
                return;
            }
            if (e.KeyCode == Keys.Escape)
            {
                e.Handled = true;
                if (screen == Screen.Start)
                {
                    Close();
                }
                else if (screen == Screen.Place || screen == Screen.Finished || screen == Screen.RackPlaces)
                {
                    ShowPlaces();
                }
                else if (screen == Screen.Item || screen == Screen.Adjust)
                {
                    ShowPlace();
                }
                else if (screen == Screen.Shelf || screen == Screen.RackShelves || screen == Screen.ClearConfirm)
                {
                    ShowShelfScan("");
                }
                else
                {
                    ShowStart();
                }
                return;
            }
            // Po skanie regału cyfra to numer półki (1 = dół); na obchodzie 0 otwiera cały regał.
            if ((screen == Screen.RackShelves || screen == Screen.RackPlaces)
                && e.KeyCode >= Keys.D0 && e.KeyCode <= Keys.D9)
            {
                e.Handled = true;
                int position = e.KeyCode - Keys.D0;
                if (screen == Screen.RackPlaces)
                {
                    if (position == 0)
                    {
                        placeShelf = null;
                        ShowPlace();
                    }
                    else
                    {
                        OpenRackPlace(ByPosition(placeShelves, position));
                    }
                }
                else
                {
                    MapShelf chosen = ByPosition(rackShelves, position);
                    if (chosen == null)
                    {
                        Native.ErrorBeep();
                    }
                    else
                    {
                        ShowShelf(chosen);
                    }
                }
                base.OnKeyDown(e);
                return;
            }
            // Cyfry wybierają przyciski tam, gdzie nie ma pola do wpisywania.
            bool typing = field.Visible || second.Visible;
            if (!typing && e.KeyCode >= Keys.D0 && e.KeyCode <= Keys.D9)
            {
                int digit = e.KeyCode - Keys.D0;
                int index = screen == Screen.Start ? (digit == 0 ? LastVisible() : digit - 1) : digit - 1;
                if (index >= 0 && index < buttons.Length && buttons[index].Visible)
                {
                    e.Handled = true;
                    Press(index);
                }
            }
            base.OnKeyDown(e);
        }

        private int LastVisible()
        {
            for (int i = buttons.Length - 1; i >= 0; i--)
            {
                if (buttons[i].Visible)
                {
                    return i;
                }
            }
            return -1;
        }

        private void OnEnter()
        {
            switch (screen)
            {
                case Screen.Scan:
                    OnCode(field.Text);
                    break;
                case Screen.Quantity:
                    if (field.Focused && second.Text.Length == 0)
                    {
                        second.Focus();
                    }
                    else
                    {
                        AfterQuantity();
                    }
                    break;
                case Screen.Guard:
                    AfterGuard();
                    break;
                case Screen.Legacy:
                    Press(1);
                    break;
                case Screen.Adjust:
                    SaveAdjust();
                    break;
                case Screen.Confirm:
                    Press(0);
                    break;
                case Screen.Places:
                    Press(2);
                    break;
                case Screen.RackShelves:
                case Screen.RackPlaces:
                    Press(0);
                    break;
            }
        }

        private void OnFieldTyped(object sender, EventArgs e)
        {
            if (screen == Screen.Scan)
            {
                scanTimer.Enabled = false;
                scanTimer.Enabled = field.Text.Length >= 7;
            }
        }

        private void OnScanPause(object sender, EventArgs e)
        {
            scanTimer.Enabled = false;
            if (screen == Screen.Scan && field.Text.Trim().Length >= 7)
            {
                OnCode(field.Text);
            }
        }

        private void OnScannerRead(object sender, EventArgs e)
        {
            try
            {
                Invoke(new EventHandler(OnScanned), new object[] { this, EventArgs.Empty });
            }
            catch (ObjectDisposedException)
            {
                // Okno właśnie się zamyka.
            }
        }

        private void OnScanned(object sender, EventArgs e)
        {
            OnCode(scanner.Code);
        }

        /// <summary>
        /// Każdy skan i wpisany kod: kod z naklejki (półka, regał) otwiera miejsce obchodu albo półkę do układania,
        /// a kod artykułu zależnie od ekranu wykłada towar, otwiera menu pozycji obchodu albo dopisuje artykuł na półkę.
        /// </summary>
        private void OnCode(string raw)
        {
            scanTimer.Enabled = false;
            string code = (raw ?? "").Trim();
            if (code.Length == 0)
            {
                return;
            }
            bool inRound = round != null && (screen == Screen.Places || screen == Screen.Place || screen == Screen.Item
                || screen == Screen.Adjust || screen == Screen.Finished || screen == Screen.RackPlaces);
            if (Expiry.IsPlaceCode(code))
            {
                if (inRound)
                {
                    OpenPlace(code.ToUpper());
                }
                else
                {
                    OpenShelfEdit(code.ToUpper());
                }
                return;
            }
            if (inRound)
            {
                OpenItem(code);
                return;
            }
            if (screen == Screen.Shelf)
            {
                AddToShelf(code);
                return;
            }
            if (screen == Screen.ShelfScan || screen == Screen.RackShelves || screen == Screen.ClearConfirm)
            {
                Native.ErrorBeep();
                return;
            }
            if (screen == Screen.Start)
            {
                if (catalog == null)
                {
                    Native.ErrorBeep();
                    return;
                }
                ShowScan("");
            }
            if (screen != Screen.Scan || catalog == null)
            {
                Native.ErrorBeep();
                return;
            }
            List<Match> found = catalog.Find(code);
            if (found.Count == 0)
            {
                Native.NotFoundBeep();
                ShowScan("Nie znaleziono: " + code);
                return;
            }
            OnArticle(catalog.Read(found[0].Index));
        }

        private static bool TryNumber(string text, out decimal value)
        {
            value = 0;
            string clean = (text ?? "").Trim().Replace(',', '.');
            if (clean.Length == 0)
            {
                return false;
            }
            try
            {
                value = decimal.Parse(clean, NumberStyles.Number, CultureInfo.InvariantCulture);
                return value >= 0 && value <= 99999;
            }
            catch (FormatException)
            {
                return false;
            }
            catch (OverflowException)
            {
                return false;
            }
        }
    }
}
