using System;
using System.Collections.Generic;
using System.Drawing;
using System.Globalization;
using System.IO;
using System.Threading;
using System.Windows.Forms;

namespace Intermanage.Collector
{
    /// <summary>
    /// Okno kolektora: ekran główny (1 Skanowanie, 2 Listy, 3 Ustaw promocje, 4 Druk cenówek, 5 Druk naklejek) i narzędzia. W obu jest pole skanowania i szukania,
    /// a fokus zawsze wraca do pola, więc kolejny skan działa z każdego miejsca. Treść wyższa niż ekran dostaje suwak.
    /// </summary>
    internal partial class MainForm : Form
    {
        private enum Mode { Pair, Home, Scan, Protocol, Promo, Printer, QuickPrint }

        private const int HeaderHeight = 38;
        private const int FooterHeight = 34;
        private const int ActionHeight = 44;
        private const int ScrollWidth = 26;
        /// <summary>Skaner wpisujący jak klawiatura daje cały kod naraz: przerwa po nim kończy kod bez Enter.</summary>
        private const int ScanPause = 350;
        private const int ScanMillisPerKey = 45;
        private const int MinScanLength = 8;
        /// <summary>Nowa wersja uruchamia się sama na podstawce i na Wi-Fi po takiej przerwie w pracy.</summary>
        private const int IdleBeforeUpdate = 60000;
        private static readonly decimal MaxQuantity = 99999;
        /// <summary>Jedno naciśnięcie Enter potrafi przyjść dwa razy (okno i pole): drugie jest pomijane.</summary>
        private const int EnterGap = 300;

        private readonly Bar header = new Bar();
        private readonly Bar footer = new Bar();
        private readonly ActionButton action = new ActionButton();
        private readonly TextBox input = new TextBox();
        private readonly VScrollBar scroll = new VScrollBar();
        private readonly HomeMenu home = new HomeMenu();
        private readonly HomeMenu unit = new HomeMenu();
        private readonly ResultList list = new ResultList();
        private readonly ArticleCard card = new ArticleCard();
        private readonly ProtocolView protocol = new ProtocolView();
        private readonly MessageView message = new MessageView();
        private readonly QuantityView quantity = new QuantityView();
        private readonly TextBox quantityInput = new TextBox();
        private readonly Panel pairing = new Panel();
        private readonly TextBox pairCode = new TextBox();
        private readonly Label pairInfo = new Label();
        private readonly Button pairButton = new Button();
        private readonly ContextMenu menu = new ContextMenu();
        private readonly MenuItem install = new MenuItem();
        private readonly System.Windows.Forms.Timer clock = new System.Windows.Forms.Timer();
        private readonly System.Windows.Forms.Timer scan = new System.Windows.Forms.Timer();
        private readonly ProtocolLists protocolLists = new ProtocolLists();
        private readonly ListsMenu listMenu = new ListsMenu();
        private readonly NameView nameView = new NameView();
        private readonly TextBox nameInput = new TextBox();
        private readonly Sync sync;
        private readonly Scanner scanner = new Scanner();
        private readonly Control[] views;

        private Mode mode = Mode.Home;
        private Control view;
        private Catalog catalog;
        private bool openedFromList;
        private bool settingScroll;
        private string searched = "";
        private int typingFrom;
        private int lastInput = Environment.TickCount;
        private bool closing;
        private int lastEnter = Environment.TickCount - EnterGap;
        private string pairProblem = "";
        private string networkReport = "";
        private bool networkAnswered;

        // Wpisywanie ilości: nowa pozycja albo poprawiana (wtedy editedLine).
        private ProtocolLine pending;
        private Article pendingArticle;
        private string scaleCode = "";
        private ProtocolLine editedLine;

        /// <summary>
        /// „24: kg” w lewym dolnym rogu, jak „Kody 24 = waga” we wprowadzaniu danych: koniec kodu 24 to waga, a nie cena.
        /// Po ponownym uruchomieniu programu znów cena.
        /// </summary>
        private bool weightIn24;
        /// <summary>Lista, którą otwiera skan albo Enter po wpisaniu nazwy (nowa lista od razu przechodzi do skanowania).</summary>
        private bool nameOpensList;
        private Match shownMatch;
        private Article shownArticle;

        public MainForm()
        {
            sync = new Sync(protocolLists, promos);
            Text = Native.ProgramTitle;
            BackColor = Theme.Paper;
            FormBorderStyle = FormBorderStyle.None;
            ControlBox = false;
            KeyPreview = true;
            Menu = null;

            input.Font = Theme.Input;
            input.BorderStyle = BorderStyle.FixedSingle;
            input.TextChanged += new EventHandler(OnTyped);
            quantityInput.Font = Theme.Price;
            quantityInput.BorderStyle = BorderStyle.FixedSingle;
            quantityInput.MaxLength = 9;
            quantityInput.TextChanged += new EventHandler(OnQuantityTyped);
            quantity.Controls.Add(quantityInput);
            nameInput.Font = Theme.Input;
            nameInput.BorderStyle = BorderStyle.FixedSingle;
            nameInput.MaxLength = 40;
            nameView.Controls.Add(nameInput);
            SetUpLists();
            SetUpPrinters();

            home.Chosen += new EventHandler(OnHomeChosen);
            unit.Chosen += new EventHandler(OnUnitChosen);
            list.Chosen += new EventHandler(OnChosen);
            protocol.Chosen += new EventHandler(OnLineChosen);
            listMenu.Chosen += new EventHandler(OnListChosen);
            header.MouseDown += new MouseEventHandler(OnHeader);
            footer.MouseDown += new MouseEventHandler(OnFooter);
            action.MouseDown += new MouseEventHandler(OnAction);
            action.Visible = false;
            scroll.ValueChanged += new EventHandler(OnScroll);
            views = new Control[] { home, unit, list, card, protocol, listMenu, nameView, message, quantity, promoList, price, calendar, ask, printerList };
            foreach (Control item in views)
            {
                ScrollView scrolled = item as ScrollView;
                if (scrolled != null)
                {
                    scrolled.Moved += new EventHandler(OnViewMoved);
                }
            }

            pairInfo.Font = Theme.Text;
            pairInfo.ForeColor = Theme.Ink;
            pairCode.Font = Theme.Price;
            pairCode.MaxLength = 9;
            pairButton.Font = Theme.Bold;
            pairButton.Text = "Połącz ze sklepem";
            pairButton.Click += new EventHandler(OnPair);
            pairing.BackColor = Theme.Paper;
            pairing.Controls.Add(pairInfo);
            pairing.Controls.Add(pairCode);
            pairing.Controls.Add(pairButton);

            install.Text = "Zainstaluj nową wersję";
            install.Enabled = false;
            install.Click += new EventHandler(OnInstallVersion);
            BuildMenu();

            Controls.Add(header);
            Controls.Add(input);
            Controls.Add(scroll);
            foreach (Control item in views)
            {
                item.Visible = false;
                Controls.Add(item);
            }
            Controls.Add(pairing);
            Controls.Add(action);
            Controls.Add(footer);

            clock.Interval = 5000;
            clock.Tick += new EventHandler(OnClock);
            scan.Interval = ScanPause;
            scan.Tick += new EventHandler(OnScanPause);
            sync.Changed += new EventHandler(OnSyncChanged);
            sync.Downloaded += new EventHandler(OnSyncDownloaded);
            sync.Unpaired += new EventHandler(OnSyncUnpaired);
            sync.RolledBack += new EventHandler(OnSyncRolledBack);
            sync.ListsChanged += new EventHandler(OnSyncLists);
            scanner.Scanned += new EventHandler(OnScannerRead);
        }

        private bool menuForInventory;

        /// <summary>Pozycje Menu; w trybie inwentaryzacji bez promocji, druku i ponownej wysyłki listy.</summary>
        private void BuildMenu()
        {
            menuForInventory = Settings.InventoryMode;
            menu.MenuItems.Clear();
            AddMenu("Pobierz dane teraz", new EventHandler(OnDownload));
            AddMenu("Nazwa listy", new EventHandler(OnRenameList));
            if (!menuForInventory)
            {
                AddMenu("Wyślij listę jeszcze raz", new EventHandler(OnResendList));
                AddMenu("Wyślij promocje jeszcze raz", new EventHandler(OnResendPromos));
            }
            menu.MenuItems.Add(install);
            if (!menuForInventory)
            {
                AddMenu("Drukuj cenówkę", new EventHandler(OnPrintShown));
                AddMenu("Drukuj naklejkę", new EventHandler(OnStickerShown));
            }
            AddMenu(menuForInventory ? "Zakończ tryb inwentaryzacji" : "Tryb inwentaryzacji",
                new EventHandler(OnInventoryMode));
            // Rzadziej używane (drukarka naklejek, kalibracja, dziennik, sieć, o programie) są w Ustawieniach,
            // a wybór drukarki cenówek na ekranie głównym.
            AddMenu("Ustawienia", new EventHandler(OnSettings));
            AddMenu("Zamknij program", new EventHandler(OnCloseProgram));
        }

        private void AddMenu(string text, EventHandler handler)
        {
            MenuItem item = new MenuItem();
            item.Text = text;
            item.Click += handler;
            menu.MenuItems.Add(item);
        }

        protected override void OnLoad(EventArgs e)
        {
            base.OnLoad(e);
            if (Native.OnDevice)
            {
                FillScreen();
            }
            else
            {
                ClientSize = new Size(320, 320);
            }
            OpenCatalog();
            protocolLists.Load();
            promos.Load();
            Arrange();
            GoHome();
            clock.Enabled = true;
            sync.Start(catalog == null ? "" : catalog.Version);
            scanner.Start();
        }

        protected override void OnResize(EventArgs e)
        {
            base.OnResize(e);
            Arrange();
        }

        protected override void OnActivated(EventArgs e)
        {
            base.OnActivated(e);
            scanner.Active = true;
            FillScreen();
            FocusInput();
        }

        protected override void OnDeactivate(EventArgs e)
        {
            scanner.Active = false;
            base.OnDeactivate(e);
        }

        protected override void OnClosed(EventArgs e)
        {
            closing = true;
            scanner.Stop();
            sync.Stop();
            clock.Enabled = false;
            if (catalog != null)
            {
                catalog.Dispose();
            }
            base.OnClosed(e);
        }

        // ---- układ i suwak ----

        private void FillScreen()
        {
            Native.ShowTaskbar(false);
            Rectangle screen = Screen.PrimaryScreen.Bounds;
            Native.FillScreen(Handle, screen.Width, screen.Height);
        }

        private Rectangle Body
        {
            get
            {
                int top = HeaderHeight + (InputShown ? input.Height + 6 : 0);
                return new Rectangle(0, top, ClientSize.Width, Math.Max(0, ClientSize.Height - FooterHeight
                    - (ActionLabel.Length > 0 ? Theme.S(ActionHeight) : 0) - top));
            }
        }

        private bool InputShown
        {
            get
            {
                return (mode == Mode.Scan || mode == Mode.Protocol || mode == Mode.Promo || mode == Mode.QuickPrint) && !Entering && view != ask
                    && view != listMenu;
            }
        }

        private void Arrange()
        {
            int width = ClientSize.Width;
            int height = ClientSize.Height;
            header.Bounds = new Rectangle(0, 0, width, HeaderHeight);
            footer.Bounds = new Rectangle(0, height - FooterHeight, width, FooterHeight);
            int actionHeight = Theme.S(ActionHeight);
            action.Bounds = new Rectangle(0, height - FooterHeight - actionHeight, width, actionHeight);
            input.Bounds = new Rectangle(3, HeaderHeight + 3, width - 6, input.Height);
            pairing.Bounds = new Rectangle(0, HeaderHeight, width, Math.Max(0, height - FooterHeight - HeaderHeight));
            pairInfo.Bounds = new Rectangle(8, 8, width - 16, 108);
            pairCode.Bounds = new Rectangle(8, 118, width - 16, pairCode.Height);
            pairButton.Bounds = new Rectangle(8, 168, width - 16, 40);
            quantityInput.Bounds = new Rectangle(QuantityView.InputLeft, QuantityView.InputTop, 130, quantityInput.Height);
            priceInput.Bounds = new Rectangle(PriceView.InputLeft, PriceView.InputTop, 130, priceInput.Height);
            nameInput.Bounds = new Rectangle(NameView.InputLeft, NameView.InputTop, Math.Max(40, width - 12 - ScrollWidth),
                nameInput.Height);
            PlaceView();
        }

        /// <summary>Widok na całą treść okna; gdy się nie mieści, obok staje suwak, a widok się zwęża.</summary>
        private void PlaceView()
        {
            if (view == null)
            {
                scroll.Visible = false;
                return;
            }
            Rectangle body = Body;
            ScrollView scrolled = view as ScrollView;
            bool overflow = scrolled != null && scrolled.MeasureFor(body.Width) > body.Height && body.Height > 0;
            int width = body.Width - (overflow ? ScrollWidth : 0);
            view.Bounds = new Rectangle(body.X, body.Y, width, body.Height);
            if (overflow)
            {
                int content = scrolled.MeasureFor(width);
                settingScroll = true;
                scroll.Bounds = new Rectangle(width, body.Y, ScrollWidth, body.Height);
                scroll.Minimum = 0;
                scroll.Maximum = Math.Max(0, content - 1);
                scroll.LargeChange = Math.Max(1, body.Height);
                scroll.SmallChange = 40;
                scrolled.ScrollTo(scrolled.Offset);
                scroll.Value = Math.Min(scrolled.Offset, Math.Max(0, content - body.Height));
                settingScroll = false;
            }
            else if (scrolled != null)
            {
                scrolled.ScrollTo(0);
            }
            scroll.Visible = overflow;
        }

        private void OnScroll(object sender, EventArgs e)
        {
            ScrollView scrolled = view as ScrollView;
            if (!settingScroll && scrolled != null)
            {
                lastInput = Environment.TickCount;
                scrolled.ScrollTo(scroll.Value);
                FocusInput();
            }
        }

        private void OnViewMoved(object sender, EventArgs e)
        {
            ScrollView scrolled = view as ScrollView;
            if (scrolled != null && scroll.Visible)
            {
                settingScroll = true;
                scroll.Value = Math.Min(scrolled.Offset, Math.Max(0, scroll.Maximum - scroll.LargeChange + 1));
                settingScroll = false;
            }
        }

        private void ShowView(Control next)
        {
            view = next;
            pairing.Visible = mode == Mode.Pair;
            input.Visible = InputShown;
            PlaceView();
            foreach (Control item in views)
            {
                item.Visible = item == view;
            }
            if (view != null)
            {
                view.Invalidate();
            }
            FocusInput();
            UpdateBars();
        }

        private void FocusInput()
        {
            if (mode == Mode.Pair)
            {
                pairCode.Focus();
            }
            else if (view == quantity)
            {
                quantityInput.Focus();
            }
            else if (view == price)
            {
                priceInput.Focus();
            }
            else if (view == nameView)
            {
                nameInput.Focus();
            }
            else if (view == calendar || view == ask)
            {
                keys.Text = "";
                keys.Focus();
            }
            else if (InputShown)
            {
                input.Focus();
            }
            else if (view != null)
            {
                view.Focus();
            }
        }

        // ---- ekran główny ----

        private void GoHome()
        {
            searched = "";
            input.Text = "";
            if (!Settings.Paired)
            {
                mode = Mode.Pair;
                pairInfo.Text = "Postaw kolektor na podstawce i wpisz kod z retilo:\r\n"
                    + "Kolektory › Urządzenia › Dodaj kolektor.\r\n\r\nKod jest ważny 15 minut.";
                ShowView(null);
                return;
            }
            if (Settings.InventoryMode)
            {
                // W trybie inwentaryzacji ekranem głównym jest wybór list.
                quickChoosing = false;
                ShowLists();
                return;
            }
            mode = Mode.Home;
            quickChoosing = false;
            RefreshHome();
            ShowView(home);
        }

        private void RefreshHome()
        {
            List<string> titles = new List<string>(new string[] { "Skanowanie", "Listy", "Ustaw promocje" });
            List<string> notes = new List<string>(new string[] {
                catalog == null ? "Brak danych, potrzebna sieć" : "Sprawdź informacje o produkcie",
                ListsNote(), "Cena promocji i koniec, potem Mercalys",
                "Skan od razu drukuje cenówkę" });
            titles.Add("Druk cenówek");
            // Naklejki osobno (od 1.12.8): bez wchodzenia w cenówki i przełączania w stopce.
            Printer sticker = Printers.StickerChosen;
            titles.Add("Druk naklejek");
            notes.Add(sticker == null ? "Skan otwiera naklejkę z przeceną" : "Naklejki z przeceną: " + sticker.Name);
            // Daty ważności tylko w sklepie, w którym właściciel je włączył.
            if (Expiry.Enabled)
            {
                int rounds = Expiry.Rounds.Count;
                titles.Add("Daty ważności");
                notes.Add(rounds > 0 ? "Obchody do zrobienia: " + rounds : "Wykładanie i poranny obchód");
            }
            // Wybór drukarki cenówek na ekranie głównym (dawniej w Menu).
            Printer chosen = Printers.Chosen;
            titles.Add("Drukarka");
            notes.Add(chosen == null ? "Wybierz drukarkę cenówek" : "Cenówki: " + chosen.Name);
            home.Show(titles.ToArray(), notes.ToArray());
        }

        private void OnHomeChosen(object sender, EventArgs e)
        {
            Open(home.Selected);
        }

        /// <summary>„Druk cenówek”: skan od razu drukuje cenówkę (od 1.12.0).</summary>
        private const int QuickPrintOption = 3;

        /// <summary>„Druk naklejek”: ten sam tryb od razu z naklejkami i drukarką naklejek (od 1.12.8).</summary>
        private const int QuickStickerOption = 4;

        /// <summary>Pozycja „Daty ważności”: za Drukiem naklejek, tylko gdy włączone.</summary>
        private static int ExpiryOption
        {
            get { return Expiry.Enabled ? 5 : -1; }
        }

        /// <summary>Pozycja „Drukarka” na ekranie głównym: ostatnia, za Datami ważności, gdy są.</summary>
        private static int PrinterOption
        {
            get { return Expiry.Enabled ? 6 : 5; }
        }

        private void Open(int option)
        {
            if (option == PrinterOption)
            {
                OnPrinterMenu(this, EventArgs.Empty);
                return;
            }
            if (option == ExpiryOption)
            {
                OpenExpiry();
                return;
            }
            if (option == QuickPrintOption || option == QuickStickerOption)
            {
                OpenQuickPrint(option == QuickStickerOption);
                return;
            }
            input.Text = "";
            searched = "";
            openedFromList = false;
            mode = option == 0 ? Mode.Scan : option == 1 ? Mode.Protocol : Mode.Promo;
            if (mode == Mode.Scan)
            {
                ShowScanStart();
            }
            else if (mode == Mode.Protocol)
            {
                ShowLists();
            }
            else
            {
                ShowPromo();
            }
        }

        private void ShowScanStart()
        {
            openedFromList = false;
            if (catalog == null)
            {
                message.Show("Brak danych na kolektorze", "Postaw kolektor na podstawce albo podejdź do Wi-Fi. Dane sklepu "
                    + Settings.StoreNumber + " pobiorą się same.", false);
            }
            else
            {
                message.Show("Zeskanuj artykuł", "albo wpisz EAN, ITM8 lub fragment nazwy i naciśnij Enter.", false);
            }
            ShowView(message);
        }

        private void ShowProtocol()
        {
            if (Protocols.Gone || !ProtocolLists.InMode(Protocols))
            {
                ShowLists();
                return;
            }
            List<ProtocolLine> lines = Protocols.Lines;
            protocol.Show(lines);
            if (lines.Count > 0)
            {
                ShowView(protocol);
                return;
            }
            message.Show("Lista " + Protocols.Number + " jest pusta", Protocols.Inventory
                ? "Zeskanuj artykuł i wpisz policzoną ilość, może być 0. Wgrasz inwentaryzację na podstawce "
                    + "albo przyciskiem Wykonaj na Wi-Fi."
                : "Zeskanuj artykuł, wpisz ilość i naciśnij Enter. Wyślesz listę na podstawce albo "
                    + "przyciskiem Wykonaj na Wi-Fi.", false);
            ShowView(message);
        }

        // ---- kilka list protokołu ----

        /// <summary>Opis „2 Listy” na ekranie głównym: ile list i ile czeka na wysłanie.</summary>
        private string ListsNote()
        {
            int filled = 0;
            int unsent = 0;
            foreach (ProtocolStore list in protocolLists.Visible)
            {
                if (list.Count > 0)
                {
                    filled++;
                }
                if (list.Unsent)
                {
                    unsent++;
                }
            }
            if (filled == 0)
            {
                return "Protokół, zamówienie, inwentura, zwrot";
            }
            return "Listy: " + filled + (unsent > 0 ? ", do wysłania " + unsent : ", wysłane");
        }

        /// <summary>Wybór listy (cyfra, Enter, dotknięcie); skan na tym ekranie trafia na zaznaczoną listę.</summary>
        private void ShowLists()
        {
            mode = Mode.Protocol;
            searched = "";
            input.Text = "";
            listMenu.Show(protocolLists.Visible, protocolLists.CanCreate, protocolLists.LastRemoved, Protocols);
            ShowView(listMenu);
        }

        private void OnListChosen(object sender, EventArgs e)
        {
            lastInput = Environment.TickCount;
            OpenListAt(listMenu.Selected);
        }

        /// <summary>Otwiera wiersz wyboru list; fałsz, gdy nic nie otworzył (np. 9 list naraz).</summary>
        private bool OpenListAt(int row)
        {
            ProtocolStore chosen = listMenu.SelectedList;
            if (chosen != null)
            {
                protocolLists.Current = chosen;
                ShowProtocol();
                return true;
            }
            if (listMenu.NewSelected)
            {
                return NewList();
            }
            if (listMenu.RestoreSelected)
            {
                ProtocolStore removed = protocolLists.LastRemoved;
                if (removed != null && Ask("Przywrócić listę „" + removed.Title + "”?"))
                {
                    removed.Restore();
                    protocolLists.Current = removed;
                    ShowProtocol();
                    return true;
                }
                ShowLists();
            }
            return false;
        }

        private void OpenListNumber(int number)
        {
            ProtocolStore chosen = protocolLists.Visible.Find(delegate(ProtocolStore list) { return list.Number == number; });
            if (chosen == null)
            {
                Native.ErrorBeep();
                return;
            }
            protocolLists.Current = chosen;
            ShowProtocol();
        }

        /// <summary>Nowa lista: od razu okno nazwy (Enter bez nazwy = nazwa sama z rejonów i ilości).</summary>
        private bool NewList()
        {
            if (!protocolLists.CanCreate)
            {
                Native.ErrorBeep();
                message.Show("Najwyżej " + ProtocolLists.Max + " list naraz", "Wyślij listy albo usuń "
                    + "którąś koszem w lewym dolnym rogu.", true);
                ShowView(message);
                return false;
            }
            try
            {
                protocolLists.Create();
            }
            catch (Exception error)
            {
                Log.Write("Nowa lista: " + error);
                Dialog.Info("Nie udało się założyć listy: " + error.Message, "retilo");
                return false;
            }
            OpenName(true);
            return true;
        }

        private void OnRenameList(object sender, EventArgs e)
        {
            if (mode != Mode.Protocol || Entering || view == ask)
            {
                Native.ErrorBeep();
                FocusInput();
                return;
            }
            if (view == listMenu)
            {
                if (listMenu.SelectedList == null)
                {
                    Native.ErrorBeep();
                    FocusInput();
                    return;
                }
                protocolLists.Current = listMenu.SelectedList;
            }
            OpenName(false);
        }

        private void OpenName(bool created)
        {
            nameOpensList = created || view != listMenu;
            nameView.Show(Protocols.Number, Protocols.AutoName);
            nameInput.Text = Protocols.Name;
            ShowView(nameView);
            nameInput.SelectAll();
        }

        private void CommitName()
        {
            try
            {
                Protocols.Name = nameInput.Text.Replace('\t', ' ');
            }
            catch (Exception error)
            {
                Log.Write("Nazwa listy: " + error);
                Dialog.Info("Nie udało się zapisać nazwy: " + error.Message, "retilo");
            }
            LeaveName();
        }

        private void LeaveName()
        {
            nameInput.Text = "";
            if (nameOpensList)
            {
                ShowProtocol();
            }
            else
            {
                ShowLists();
            }
        }


        // ---- szukanie ----

        private void Search()
        {
            scan.Enabled = false;
            string text = input.Text.Trim();
            typedSinceSearch = false;
            if (catalog == null)
            {
                return;
            }
            if (text.Length == 0)
            {
                if (view == protocol)
                {
                    OnLineChosen(protocol, EventArgs.Empty);
                }
                else if (view == promoList)
                {
                    OnPromoChosen(promoList, EventArgs.Empty);
                }
                return;
            }
            if (text == searched && view == list)
            {
                OnChosen(list, EventArgs.Empty);
                return;
            }
            List<Match> found;
            Cursor.Current = Cursors.WaitCursor;
            try
            {
                found = catalog.Find(text);
            }
            finally
            {
                Cursor.Current = Cursors.Default;
            }
            searched = text;
            openedFromList = found.Count > 1;
            if (found.Count == 0)
            {
                Native.NotFoundBeep();
                message.Show("Nie ma takiego artykułu", text + "\nnie występuje w kartotece z "
                    + Theme.Day(catalog.ReportAt) + ".", true);
                ShowView(message);
            }
            else if (found.Count == 1)
            {
                OpenMatch(found[0]);
            }
            else
            {
                list.Show(catalog, found);
                ShowView(list);
            }
            input.SelectAll();
        }

        private void OpenMatch(Match match)
        {
            Article article = catalog.Read(match.Index);
            if (mode == Mode.QuickPrint)
            {
                QuickPrint(article, match);
                return;
            }
            if (mode == Mode.Scan)
            {
                shownMatch = match;
                shownArticle = article;
                // Bez przełącznika kodów 24 karta nie zgaduje, czy koniec kodu 24 to cena, czy waga.
                bool known = match.ScaleCode.Length > 0 && match.ScaleCode[1] != '4';
                card.Show(catalog, article, known ? Catalog.ScaleNote(match.ScaleCode, article, false) : "");
                ShowView(card);
                return;
            }
            if (mode == Mode.Promo)
            {
                OpenPromo(article);
                return;
            }
            if (!ReadyToCount())
            {
                return;
            }
            // Etykieta wagi ma w kodzie cenę albo wagę, więc na listę idzie EAN artykułu z kartoteki.
            bool label = match.ScaleCode.Length > 0;
            ProtocolLine line = new ProtocolLine();
            line.Itm8 = article.Itm8;
            line.Code = match.Code.Length > 0 && !label ? match.Code : article.Ean;
            line.Ean = article.Ean;
            line.Name = article.Name;
            line.Brand = article.Brand;
            line.Region = article.Subfamily.Length >= 2 && Catalog.IsDigits(article.Subfamily.Substring(0, 2))
                ? article.Subfamily.Substring(0, 2) : "";
            line.Cadencier = article.Cadencier;
            line.Numerator = match.Numerator;
            line.Denominator = match.Denominator;
            if (line.Code.Length == 0 || line.Ean.Length == 0)
            {
                Native.ErrorBeep();
                message.Show("Artykuł bez EAN-u", article.Name + "\nnie trafi na listę.", true);
                ShowView(message);
                return;
            }
            pending = line;
            pendingArticle = article;
            scaleCode = match.ScaleCode;
            editedLine = null;
            if (OnePerScan)
            {
                AddOnScan();
                return;
            }
            if (article.Multipack > 1 && !label)
            {
                AskUnit(line.Numerator == 1 && line.Denominator > 1);
                return;
            }
            EnterQuantity();
        }

        /// <summary>
        /// Lista wysłana jako inwentaryzacja albo MM jest zamknięta: skan proponuje nową listę i trafia już na nią. Fałsz, gdy
        /// artykuł nie ma dokąd iść.
        /// </summary>
        private bool ReadyToCount()
        {
            if (!Protocols.Locked)
            {
                return true;
            }
            Native.ErrorBeep();
            if (protocolLists.CanCreate && Dialog.Ask("Lista wysłana", "Lista „" + Protocols.Title
                + "” poszła już jako " + Protocols.LockedAs + " i nic się do niej nie dopisze. Założyć nową listę?",
                true))
            {
                try
                {
                    protocolLists.Create();
                    return true;
                }
                catch (Exception error)
                {
                    Log.Write("Nowa lista: " + error);
                    Dialog.Info("Nie udało się założyć listy: " + error.Message, "retilo");
                }
            }
            else if (!protocolLists.CanCreate)
            {
                Dialog.Info("Lista poszła już jako " + Protocols.LockedAs + ", a na kolektorze jest najwyżej " + ProtocolLists.Max
                    + " list. Usuń którąś wysłaną koszem i załóż nową.", "Lista wysłana");
            }
            EndQuantity();
            return false;
        }

        /// <summary>
        /// „1 na skan”: pierwszy skan artykułu dopisuje 1 (etykieta wagi swoją wagę, jednostka zeskanowanego kodu) bez okna
        /// ilości, a ponowny skan tego samego artykułu w tej samej jednostce otwiera poprawkę jego ilości.
        /// </summary>
        private void AddOnScan()
        {
            ProtocolLine known = Protocols.Lines.Find(delegate(ProtocolLine line) { return line.SameAs(pending); });
            if (known != null)
            {
                EditLine(known, pendingArticle);
                return;
            }
            decimal entered = 1;
            if (scaleCode.Length > 0)
            {
                string weight = Catalog.ScaleQuantity(scaleCode, pendingArticle, weightIn24);
                entered = weight.Length == 0 ? 0 : decimal.Parse(weight, CultureInfo.InvariantCulture);
            }
            if (entered <= 0)
            {
                // Etykieta wagi bez ilości (np. 24 bez ceny w kartotece): zwykłe okno ilości.
                EnterQuantity();
                return;
            }
            try
            {
                pending.Entered = entered;
                Protocols.Add(pending);
                Native.Beep();
            }
            catch (Exception error)
            {
                Log.Write("Protokół: " + error);
                Dialog.Info("Nie udało się zapisać pozycji: " + error.Message, "retilo");
            }
            EndQuantity();
        }

        /// <summary>
        /// Artykuł z kodem sztuki i kodem wielopaku: pracownik wybiera, co liczy. Zaznaczona jest jednostka zeskanowanego
        /// kodu, więc sam Enter wystarcza.
        /// </summary>
        private void AskUnit(bool pieces)
        {
            int size = pendingArticle.Multipack;
            unit.Ask("CO LICZYSZ?", pendingArticle.Name, OnListText(pending, pendingArticle));
            unit.Show(new string[] { "Pojedyncze sztuki", "Całe " + size + "-paki" }, new string[] {
                "każda sztuka osobno", "1 paczka = " + size + " szt." });
            unit.Select(pieces ? 0 : 1);
            ShowView(unit);
        }

        private void OnUnitChosen(object sender, EventArgs e)
        {
            lastInput = Environment.TickCount;
            ChooseUnit(unit.Selected);
        }

        private void ChooseUnit(int option)
        {
            if (pending == null)
            {
                return;
            }
            pending.Numerator = 1;
            pending.Denominator = option == 0 ? pendingArticle.Multipack : 1;
            EnterQuantity();
        }

        private void EnterQuantity()
        {
            quantity.Counting = Protocols.Inventory;
            quantity.Show(pendingArticle, pending.Name, pending.Brand, pending.Numerator, pending.Denominator, false);
            quantityInput.Text = LabelQuantity();
            ShowView(quantity);
            quantityInput.SelectAll();
            ShowQuantityResult();
        }

        /// <summary>Ilość z etykiety wagi (kg) do pola ilości; przy zwykłym kodzie pusta.</summary>
        private string LabelQuantity()
        {
            return scaleCode.Length == 0 ? ""
                : Theme.QuantityText(Catalog.ScaleQuantity(scaleCode, pendingArticle, weightIn24));
        }

        /// <summary>„1/skan” tylko na zwykłych listach: w inwentaryzacji ilość zawsze wpisuje człowiek (od 1.21.0).</summary>
        private bool OnePerScan
        {
            get { return Settings.OnePerScan && !Settings.InventoryMode; }
        }

        private void OnToggle24()
        {
            // W inwentaryzacji przypadkowe dotknięcie popsułoby ilości wszystkich następnych etykiet (od 1.21.0).
            if (!weightIn24 && Settings.InventoryMode && !Dialog.Ask("Kody 24 jako waga?",
                "Teraz koniec kodu 24 to cena. Po włączeniu każdy następny kod 24 będzie czytany jako waga, a jeśli na "
                    + "etykietach jest cena, ilości będą złe.",
                "Włącz wagę", "Zostaw cenę", false))
            {
                FocusInput();
                return;
            }
            weightIn24 = !weightIn24;
            if (view == quantity && pending != null && scaleCode.Length > 0)
            {
                quantityInput.Text = LabelQuantity();
                quantityInput.SelectAll();
                ShowQuantityResult();
            }
            else if (view == card && shownMatch != null)
            {
                OpenMatch(shownMatch);
            }
            UpdateBars();
            FocusInput();
        }

        private void OnChosen(object sender, EventArgs e)
        {
            lastInput = Environment.TickCount;
            Match match = list.SelectedMatch;
            if (match != null)
            {
                OpenMatch(match);
            }
        }

        // ---- ilość w protokole ----

        private void OnLineChosen(object sender, EventArgs e)
        {
            lastInput = Environment.TickCount;
            ProtocolLine line = protocol.SelectedLine;
            if (line == null)
            {
                return;
            }
            EditLine(line, ArticleOf(line));
        }

        /// <summary>Poprawka ilości pozycji listy (wybór z listy albo ponowny skan przy „1 na skan”).</summary>
        private void EditLine(ProtocolLine line, Article article)
        {
            if (Protocols.Locked)
            {
                Native.ErrorBeep();
                Dialog.Info(Protocols.LockedAs == "MM"
                    ? "Ta lista poszła już jako MM. Ilości poprawisz w retilo: Zakupy, MM między sklepami. Dalszy towar "
                        + "skanuj na nową listę."
                    : "Ta lista poszła już jako inwentaryzacja. Złą ilość popraw w Mercalys, a dalej licz na nowej "
                        + "liście.", "Lista wysłana");
                EndQuantity();
                return;
            }
            pending = null;
            pendingArticle = null;
            scaleCode = "";
            editedLine = line;
            quantity.Counting = Protocols.Inventory;
            quantity.Show(article, line.Name, line.Brand, line.Numerator, line.Denominator, true);
            quantityInput.Text = ProtocolLine.Number(line.Entered).Replace('.', ',');
            ShowView(quantity);
            quantityInput.SelectAll();
            ShowQuantityResult();
        }

        /// <summary>Artykuł pozycji z danych kolektora (informacje w oknie ilości); null, gdy go już nie ma.</summary>
        private Article ArticleOf(ProtocolLine line)
        {
            if (catalog == null)
            {
                return null;
            }
            foreach (Match match in catalog.Find(line.Ean))
            {
                Article article = catalog.Read(match.Index);
                if (article.Itm8 == line.Itm8)
                {
                    return article;
                }
            }
            return null;
        }

        private void OnQuantityTyped(object sender, EventArgs e)
        {
            lastInput = Environment.TickCount;
            ShowQuantityResult();
        }

        /// <summary>Wpisana ilość albo -1, gdy jej nie ma lub jest zła.</summary>
        private decimal Typed()
        {
            string text = quantityInput.Text.Trim().Replace(',', '.');
            if (text.Length == 0)
            {
                return -1;
            }
            try
            {
                decimal value = decimal.Parse(text, NumberStyles.AllowDecimalPoint, CultureInfo.InvariantCulture);
                return value > MaxQuantity ? -1 : decimal.Round(value, 3);
            }
            catch (FormatException)
            {
                return -1;
            }
        }

        private void ShowQuantityResult()
        {
            ProtocolLine line = editedLine != null ? editedLine : pending;
            if (line == null)
            {
                return;
            }
            decimal typed = Typed();
            Article article = editedLine != null ? null : pendingArticle;
            decimal already = editedLine != null ? 0 : Protocols.EnteredOf(line);
            bool whole = line.Numerator == line.Denominator;
            int size = article != null && scaleCode.Length == 0 ? article.Multipack : 0;
            string result = "";
            string note = scaleCode.Length > 0 && editedLine == null
                ? Catalog.ScaleNote(scaleCode, pendingArticle, weightIn24) : line.Code;
            if (typed > 0)
            {
                decimal sum = already + typed;
                string name = whole && size > 1 ? "× " + size + "-pak" : whole ? SaleUnit(article) : "szt.";
                if (already != 0)
                {
                    result = (Show(already) + " + " + Show(typed) + " = " + Show(sum) + " " + name).TrimEnd();
                }
                // W Mercalys jednostką jest wielopak: 1 sztuka z czteropaka to 0,25.
                string other = !whole ? Show(sum) + " szt. = "
                        + Show(ProtocolLine.Convert(sum, line.Numerator, line.Denominator)) + " w Mercalys"
                    : size > 1 ? Show(sum) + " × " + size + "-pak = " + Show(sum * size) + " szt." : "";
                if (other.Length > 0 && result.Length == 0)
                {
                    result = other;
                }
                else if (other.Length > 0)
                {
                    note = other;
                }
            }
            quantity.ShowResult(editedLine != null ? "" : OnListText(line, article), result, note);
        }

        /// <summary>„JUŻ NA LIŚCIE: 3 szt. + 2 × 4-pak” po ponownym skanie; pusty, gdy artykułu na liście nie ma.</summary>
        private string OnListText(ProtocolLine wanted, Article article)
        {
            string text = "";
            foreach (ProtocolLine line in Protocols.OfArticle(wanted.Itm8))
            {
                string amount = Show(line.Entered) + (line.Converted
                    ? line.Numerator == 1 ? " szt." : " × " + Theme.Ratio(line.Numerator, line.Denominator)
                    : article != null && article.Multipack > 1 && scaleCode.Length == 0 ? " × " + article.Multipack + "-pak"
                    : " " + SaleUnit(article));
                text += (text.Length == 0 ? "" : " + ") + amount.TrimEnd();
            }
            return text.Length == 0 ? "" : "JUŻ NA LIŚCIE: " + text;
        }

        /// <summary>„szt.” albo „kg”; pusta, gdy artykułu nie ma w danych.</summary>
        private static string SaleUnit(Article article)
        {
            if (article == null)
            {
                return "";
            }
            string name = article.MainSaleUnit.Trim().ToLower();
            if (name.Length == 0)
            {
                name = article.Unit.Trim().ToLower() == "a.wa" ? "kg" : "szt";
            }
            return name == "szt" ? "szt." : name;
        }

        private static string Show(decimal value)
        {
            return ProtocolLine.Number(value).Replace('.', ',');
        }

        /// <summary>Enter przy ilości; fałsz, gdy ilość jest zła.</summary>
        private bool CommitQuantity()
        {
            decimal typed = Typed();
            // Na liście inwentaryzacji 0 to policzona ilość, a pozycję zdejmuje puste pole.
            bool counting = Protocols.Inventory;
            bool remove = counting && editedLine != null && quantityInput.Text.Trim().Length == 0;
            if (!remove && (typed < 0 || (typed == 0 && editedLine == null && !counting)))
            {
                Native.ErrorBeep();
                quantity.ShowResult("", "", counting ? "Wpisz policzoną ilość, może być 0" : "Wpisz ilość większą od 0");
                quantityInput.SelectAll();
                return false;
            }
            try
            {
                if (remove)
                {
                    Protocols.Remove(editedLine);
                }
                else if (editedLine != null)
                {
                    Protocols.Change(editedLine, typed);
                }
                else
                {
                    pending.Entered = typed;
                    Protocols.Add(pending);
                }
            }
            catch (Exception error)
            {
                Log.Write("Protokół: " + error);
                Dialog.Info("Nie udało się zapisać pozycji: " + error.Message, "retilo");
                return false;
            }
            EndQuantity();
            return true;
        }

        private void EndQuantity()
        {
            pending = null;
            pendingArticle = null;
            scaleCode = "";
            editedLine = null;
            searched = "";
            input.Text = "";
            ShowProtocol();
        }

        private void OnResetList()
        {
            if (Protocols.Count > 0)
            {
                string unsent = Protocols.Unsent ? " Lista nie poszła jeszcze do retilo." : "";
                if (Ask("Usunąć listę „" + Protocols.Title + "” (" + Protocols.Count + " poz.)?" + unsent))
                {
                    Protocols.Reset();
                    ShowLists();
                    return;
                }
            }
            else if (Protocols.CanRestore && Ask("Przywrócić wyczyszczoną listę?"))
            {
                Protocols.Restore();
            }
            else if (!Protocols.CanRestore && protocolLists.Visible.Count > 1)
            {
                Protocols.Discard();
                ShowLists();
                return;
            }
            ShowProtocol();
        }

        private static bool Ask(string question)
        {
            return Dialog.Ask("Lista", question, false);
        }

        // ---- klawisze i skaner ----

        protected override void OnKeyDown(KeyEventArgs e)
        {
            lastInput = Environment.TickCount;
            if (mode != Mode.Pair && ListKeyDown(e))
            {
                e.Handled = true;
                base.OnKeyDown(e);
                return;
            }
            ScrollView scrolled = view as ScrollView;
            if (mode != Mode.Pair && scrolled != null)
            {
                switch (e.KeyCode)
                {
                    case Keys.Up:
                        scrolled.Step(-1, false);
                        e.Handled = true;
                        break;
                    case Keys.Down:
                        scrolled.Step(1, false);
                        e.Handled = true;
                        break;
                    case Keys.PageUp:
                        scrolled.Step(-1, true);
                        e.Handled = true;
                        break;
                    case Keys.PageDown:
                        scrolled.Step(1, true);
                        e.Handled = true;
                        break;
                }
            }
            base.OnKeyDown(e);
        }

        protected override void OnKeyPress(KeyPressEventArgs e)
        {
            lastInput = Environment.TickCount;
            bool enter = e.KeyChar == '\r' || e.KeyChar == '\n' || e.KeyChar == '\t';
            if (enter)
            {
                bool repeated = Environment.TickCount - lastEnter < EnterGap;
                lastEnter = Environment.TickCount;
                if (repeated)
                {
                    e.Handled = true;
                    return;
                }
            }
            if (mode == Mode.Pair)
            {
                if (enter)
                {
                    e.Handled = true;
                    OnPair(this, EventArgs.Empty);
                }
            }
            else if (e.KeyChar == (char)27)
            {
                e.Handled = true;
                Back();
            }
            else if (ListKeyPress(e, enter))
            {
                // Promocje, kalendarz i pytania.
            }
            else if (PrinterKeyPress(e, enter))
            {
                // Wybór drukarki.
            }
            else if (mode == Mode.Home)
            {
                e.Handled = true;
                if (enter)
                {
                    Open(home.Selected);
                }
                else if (e.KeyChar >= '1' && e.KeyChar - '1' <= PrinterOption)
                {
                    Open(e.KeyChar - '1');
                }
            }
            else if (view == listMenu)
            {
                e.Handled = true;
                if (enter)
                {
                    OpenListAt(listMenu.Selected);
                }
                else if (e.KeyChar == '0')
                {
                    NewList();
                }
                else if (e.KeyChar >= '1' && e.KeyChar <= '9')
                {
                    OpenListNumber(e.KeyChar - '0');
                }
            }
            else if (view == nameView)
            {
                if (enter)
                {
                    e.Handled = true;
                    CommitName();
                }
            }
            else if (view == unit)
            {
                e.Handled = true;
                if (enter)
                {
                    ChooseUnit(unit.Selected);
                }
                else if (e.KeyChar == '1' || e.KeyChar == '2')
                {
                    ChooseUnit(e.KeyChar - '1');
                }
            }
            else if (enter)
            {
                e.Handled = true;
                if (view == quantity)
                {
                    CommitQuantity();
                }
                else if (PrintsOnEnter)
                {
                    OnPrintShown(this, EventArgs.Empty);
                }
                else
                {
                    Search();
                }
            }
            else if (view == quantity && e.KeyChar != '\b' && e.KeyChar != ',' && e.KeyChar != '.'
                && (e.KeyChar < '0' || e.KeyChar > '9'))
            {
                e.Handled = true;
            }
            if (enter)
            {
                // Także po długim szukaniu: powtórzony Enter czekał w kolejce.
                lastEnter = Environment.TickCount;
            }
            base.OnKeyPress(e);
        }

        /// <summary>
        /// Enter na karcie artykułu w Skanowaniu drukuje cenówkę, gdy od szukania nic nie wpisano (w polu zostaje
        /// zaznaczony szukany kod). Wpisany albo zeskanowany kod (także ten sam, przez ScanWedge) dalej szuka.
        /// </summary>
        private bool PrintsOnEnter
        {
            get
            {
                return mode == Mode.Scan && view == card && shownArticle != null && !typedSinceSearch
                    && (input.Text.Trim().Length == 0 || input.Text.Trim() == searched);
            }
        }

        private bool typedSinceSearch;

        private void Back()
        {
            if (mode == Mode.Pair || BackInLists() || BackInPrinters() || mode == Mode.Home)
            {
                return;
            }
            if (view == quantity || view == unit)
            {
                EndQuantity();
                return;
            }
            if (view == nameView)
            {
                LeaveName();
                return;
            }
            if (view == listMenu)
            {
                GoHome();
                return;
            }
            if (view == card && openedFromList)
            {
                ShowView(list);
                return;
            }
            bool start = input.Text.Length == 0;
            input.Text = "";
            searched = "";
            if (start && mode == Mode.Protocol)
            {
                ShowLists();
            }
            else if (start)
            {
                GoHome();
            }
            else if (mode == Mode.Scan)
            {
                ShowScanStart();
            }
            else if (mode == Mode.QuickPrint)
            {
                ShowQuickPrintStart();
            }
            else if (mode == Mode.Promo)
            {
                ShowPromo();
            }
            else
            {
                ShowProtocol();
            }
        }

        private void OnTyped(object sender, EventArgs e)
        {
            lastInput = Environment.TickCount;
            typedSinceSearch = true;
            if (input.Text.Length <= 1)
            {
                typingFrom = Environment.TickCount;
            }
            scan.Enabled = input.Text != searched && Catalog.IsDigits(input.Text) && input.Text.Length >= MinScanLength;
        }

        private void OnScanPause(object sender, EventArgs e)
        {
            scan.Enabled = false;
            int typed = Environment.TickCount - typingFrom - ScanPause;
            if (InputShown && typed <= input.Text.Length * ScanMillisPerKey)
            {
                Search();
            }
        }

        private void OnScannerRead(object sender, EventArgs e)
        {
            // Skan w oknie dat ważności obsługuje tamto okno, a w oknie naklejki skanów nie ma.
            if (expiryOpen || stickerOpen || settingsOpen || Dialog.Open)
            {
                return;
            }
            OnUi(new EventHandler(OnScanned));
        }

        private bool expiryOpen;

        /// <summary>Daty ważności w osobnym oknie: wykładanie i obchody działają bez sieci.</summary>
        private void OpenExpiry()
        {
            expiryOpen = true;
            try
            {
                using (ExpiryForm form = new ExpiryForm(catalog, scanner))
                {
                    form.ShowDialog();
                }
            }
            finally
            {
                expiryOpen = false;
                scanner.Active = true;
                RefreshHome();
                FocusInput();
            }
        }

        private void OnScanned(object sender, EventArgs e)
        {
            lastInput = Environment.TickCount;
            string code = scanner.Code;
            if (mode == Mode.Pair)
            {
                if (code.Length == 8 && Catalog.IsDigits(code))
                {
                    pairCode.Text = code;
                }
                return;
            }
            if (mode == Mode.Printer)
            {
                OnPrinterScanned(code);
                return;
            }
            if (!BeforeScan())
            {
                return;
            }
            if (mode == Mode.Home)
            {
                Open(0);
            }
            if (view == nameView)
            {
                // Skan przy nazwie: nazwa jak wpisana, a artykuł trafia na tę listę.
                CommitName();
            }
            if (view == listMenu && !OpenListAt(listMenu.Selected))
            {
                return;
            }
            if (view == unit)
            {
                Native.ErrorBeep();
                EndQuantity();
            }
            if (view == quantity && !FinishBeforeNextScan())
            {
                return;
            }
            // Ten sam kod drugi raz też ma pokazać artykuł, a nie otworzyć pozycję listy.
            searched = "";
            input.Text = code;
            Search();
            FocusInput();
        }

        /// <summary>
        /// Skan w trakcie wpisywania ilości: wpisana ilość jest dodawana, a artykuł bez ilości zostaje pominięty z
        /// ostrzegawczym dźwiękiem.
        /// </summary>
        private bool FinishBeforeNextScan()
        {
            if (Typed() > 0 || (Typed() == 0 && Protocols.Inventory))
            {
                return CommitQuantity();
            }
            Native.ErrorBeep();
            EndQuantity();
            return true;
        }

        // ---- paski ----

        private void UpdateBars()
        {
            int battery = Native.Battery;
            bool lowBattery = LowBattery(battery);
            string right = (battery < 0 ? "" : (lowBattery ? "! " : "") + battery + "%  ") + "Menu";
            bool inside = mode == Mode.Scan || mode == Mode.Protocol || mode == Mode.Promo || mode == Mode.Printer
                || mode == Mode.QuickPrint;
            // Ekran główny i parowanie: logo retilo w pasku, za nim numer sklepu.
            const string Brand = "\u0001";
            string title = Brand;
            if (view == list)
            {
                title = list.Count >= Catalog.ResultLimit ? "Pierwsze " + Catalog.ResultLimit : "Wyniki: " + list.Count;
            }
            else if (mode == Mode.Scan)
            {
                title = "Skanowanie";
            }
            else if (mode == Mode.QuickPrint)
            {
                title = (quickStickers ? stickerPreset != null ? "Naklejki skanem" : "Druk naklejek" : "Druk cenówek")
                    + (quickQueue.Count > 0 ? " (w kolejce " + quickQueue.Count + ")" : "");
            }
            else if (mode == Mode.Printer)
            {
                title = (choosingSticker ? "Drukarka naklejek" : "Drukarka") + (quickChoosing ? ": wybierz" : "");
            }
            else if (view == ask)
            {
                title = Settings.InventoryMode ? "INWENTARYZACJA" : Native.OnCradle ? "Na podstawce" : "Wysyłka";
            }
            else if (view == calendar)
            {
                title = calendarFor == CalendarFor.Start ? "Początek promocji" : "Koniec promocji";
            }
            else if (view == listMenu)
            {
                int count = protocolLists.Visible.Count;
                title = Settings.InventoryMode ? ("INWENTARYZACJA " + Settings.InventoryNumber).TrimEnd()
                    : "Listy: " + count;
            }
            else if (view == nameView)
            {
                title = "Nazwa listy";
            }
            else if (mode == Mode.Protocol)
            {
                title = Settings.InventoryMode
                    ? "INWENTARYZACJA, lista " + Protocols.Number + ": " + Protocols.Count + " poz." + Sent(Protocols)
                    : Protocols.Number + ". " + Protocols.Title + ": " + Protocols.Count + " poz." + Sent(Protocols);
            }
            else if (mode == Mode.Promo)
            {
                title = "Promocje: " + promos.Count + " art." + Sent(promos);
            }
            bool brand = title == Brand;
            header.ShowLogo(brand);
            if (brand)
            {
                title = Settings.StoreNumber;
            }
            // W trybie inwentaryzacji wybór list jest ekranem głównym, więc nie ma dokąd wracać.
            inside = inside && !(Settings.InventoryMode && view == listMenu);
            header.Show(inside ? Bar.Icon.Back : Bar.Icon.None, title, right, lowBattery ? Theme.Bad
                : Settings.InventoryMode && Settings.Paired ? Theme.Good : Theme.Ink,
                Color.White, -1);

            ListStore store = mode == Mode.Protocol && view != listMenu ? (ListStore)Protocols
                : mode == Mode.Promo ? promos : null;
            Bar.Icon icon = store == null || Entering || view == ask ? Bar.Icon.None
                : store.Count > 0 ? Bar.Icon.Trash : store.CanRestore ? Bar.Icon.Undo
                // Pustą listę (np. założoną przez pomyłkę) też da się zdjąć z wyboru list.
                : store == Protocols && protocolLists.Visible.Count > 1 ? Bar.Icon.Trash : Bar.Icon.None;
            if (mode == Mode.QuickPrint)
            {
                // Naklejki: kosz zapomina zapamiętane ustawienia, strzałka je przywraca.
                icon = !quickStickers ? Bar.Icon.None : stickerPreset != null ? Bar.Icon.Trash
                    : forgottenPreset != null ? Bar.Icon.Undo : Bar.Icon.None;
            }
            // Przełącznik kodów 24 tylko w protokole: tam koniec kodu daje ilość.
            // Na karcie artykułu w Skanowaniu ten sam róg drukuje cenówkę.
            if (mode == Mode.Scan && view == card)
            {
                footer.ShowToggle("Drukuj", false);
            }
            else if (mode == Mode.QuickPrint)
            {
                // Przełącznik cenówki / naklejki (naklejki niebieskie) i wybór drukarki.
                footer.ShowToggle(quickStickers ? "Naklejki" : "Cenówki", quickStickers);
            }
            else
            {
                footer.ShowToggle(InList && view != ask ? weightIn24 ? "24: kg" : "24: zł" : "", weightIn24);
            }
            // Na karcie artykułu drugi róg drukuje naklejkę z przeceną (drukarka naklejek).
            footer.ShowToggle2(mode == Mode.QuickPrint ? "Drukarka"
                : mode == Mode.Scan && view == card ? "Naklejka"
                : InList && view != ask && !Settings.InventoryMode ? "1/skan" : "", InList && OnePerScan);
            // Na podstawce dane odświeżają się same, a bez sieci dotknięcie nic nie da.
            footer.ShowRefresh(Network.Wifi && !Native.OnCradle && Settings.Paired && sync.Percent < 0);
            ShowAction();
            if (sync.Percent >= 0)
            {
                footer.Show(icon, sync.Status, sync.Percent + "%", Theme.Panel, Theme.Ink, sync.Percent);
            }
            else if (sync.Status.Length > 0 && Network.Online)
            {
                footer.Show(icon, sync.Status, DataTime(), sync.Failed ? Theme.BadBack : Theme.Panel,
                    sync.Failed ? Theme.Bad : Theme.Ink, -1);
            }
            else if (catalog == null)
            {
                footer.Show(icon, Settings.Paired ? "Brak danych" : "Niepołączony", "", Theme.BadBack, Theme.Bad, -1);
            }
            else if (sync.ReadyVersion.Length > 0)
            {
                footer.Show(icon, "Nowa wersja " + sync.ReadyVersion + " w Menu", DataTime(), Theme.Selected, Theme.Ink, -1);
            }
            else if (catalog.ReportAt.Date < DateTime.Today)
            {
                footer.Show(icon, inside ? "Nieaktualne" : Native.OnCradle || (Network.Wifi && sync.Fresh)
                    ? "Sklep ma stary raport" : Network.Wifi ? "Nieaktualne, odśwież" : "Nieaktualne, brak sieci", DataTime(),
                    Theme.WarningBack, Theme.Warning, -1);
            }
            else
            {
                footer.Show(icon, "Dane aktualne", DataTime(), Theme.GoodBack, Theme.Good, -1);
            }
        }

        /// <summary>Dopisek w nagłówku listy: wysłana i od tej pory niezmieniona.</summary>
        private static string Sent(ListStore store)
        {
            return store.SentAt != DateTime.MinValue && !store.Unsent && store.Count > 0 ? ", wysłana" : "";
        }

        private string DataTime()
        {
            return catalog == null ? "" : catalog.ReportAt.ToString("dd.MM HH:mm", CultureInfo.InvariantCulture);
        }

        private void OnHeader(object sender, MouseEventArgs e)
        {
            lastInput = Environment.TickCount;
            if (header.OnIcon(e.X))
            {
                Back();
                return;
            }
            if (e.X < ClientSize.Width / 2)
            {
                return;
            }
            if (menuForInventory != Settings.InventoryMode)
            {
                BuildMenu();
            }
            install.Enabled = sync.ReadyVersion.Length > 0;
            menu.Show(header, new Point(e.X, HeaderHeight));
            FocusInput();
        }

        /// <summary>W protokole na liście (nie przy wyborze listy ani nazwie).</summary>
        private bool InList
        {
            get { return mode == Mode.Protocol && view != listMenu && view != nameView; }
        }

        private void OnFooter(object sender, MouseEventArgs e)
        {
            lastInput = Environment.TickCount;
            if (mode == Mode.Protocol && !InList)
            {
                OnDownload(sender, e);
                return;
            }
            if (mode == Mode.QuickPrint && footer.OnToggle(e.X))
            {
                if (!printing)
                {
                    ToggleQuickStickers();
                }
                return;
            }
            if (mode == Mode.QuickPrint && footer.OnToggle2(e.X))
            {
                if (!printing)
                {
                    ChooseQuickPrinter();
                }
                return;
            }
            if (mode == Mode.QuickPrint && footer.OnIcon(e.X))
            {
                ToggleStickerPreset();
                return;
            }
            if (footer.OnToggle(e.X) && mode == Mode.Scan && view == card)
            {
                OnPrintShown(sender, e);
                return;
            }
            if (footer.OnToggle(e.X))
            {
                OnToggle24();
                return;
            }
            if (footer.OnToggle2(e.X) && mode == Mode.Scan && view == card)
            {
                OnStickerShown(sender, e);
                return;
            }
            if (footer.OnToggle2(e.X) && mode == Mode.Protocol)
            {
                Settings.OnePerScan = !Settings.OnePerScan;
                UpdateBars();
                FocusInput();
                return;
            }
            if (footer.OnIcon(e.X) && mode == Mode.Promo)
            {
                OnResetPromo();
                return;
            }
            if (footer.OnIcon(e.X))
            {
                OnResetList();
                return;
            }
            OnDownload(sender, e);
        }

        // ---- menu ----

        private void OnDownload(object sender, EventArgs e)
        {
            sync.Request();
            FocusInput();
        }

        private void OnNetwork(object sender, EventArgs e)
        {
            message.Show("Stan sieci", "Sprawdzam…", false);
            if (mode == Mode.Home)
            {
                mode = Mode.Scan;
            }
            if (mode != Mode.Pair && view != quantity && view != unit)
            {
                ShowView(message);
            }
            Thread thread = new Thread(new ThreadStart(CheckNetwork));
            thread.IsBackground = true;
            thread.Start();
        }

        private void CheckNetwork()
        {
            networkReport = Network.Report(new Uri(Settings.Server), out networkAnswered);
            Log.Write("Stan sieci:\r\n" + networkReport);
            OnUi(new EventHandler(OnNetworkReport));
        }

        private void OnNetworkReport(object sender, EventArgs e)
        {
            // Człowiek mógł w tym czasie zeskanować artykuł: wtedy nie przerywamy mu pytaniem.
            bool waiting = view == message && message.Title == "Stan sieci";
            message.Show("Stan sieci", networkReport + (networkAnswered || !Settings.Paired ? ""
                : "\n\nOpis jest w dzienniku. Wyślesz go, gdy wróci sieć: Ustawienia, 0 Wyślij dziennik."), false);
            if (mode == Mode.Pair)
            {
                pairInfo.Text = networkReport.Replace("\n", "\r\n");
            }
            else if (view == message)
            {
                ShowView(message);
                if (waiting && networkAnswered && Settings.Paired && !Dialog.Open)
                {
                    AskSendNetwork();
                }
            }
        }

        /// <summary>
        /// Stan sieci do logów w retilo (od 1.23.0): opis jest już w dzienniku, więc idzie cały dziennik, jak w Ustawieniach.
        /// </summary>
        private void AskSendNetwork()
        {
            string first = networkReport.Split('\n')[0];
            if (Dialog.Ask("Stan sieci", first + "\r\n\r\nWysłać ten opis do logów w retilo?", "Wyślij", "Nie teraz", true))
            {
                OnSendLog(this, EventArgs.Empty);
            }
            else
            {
                FocusInput();
            }
        }

        private bool settingsOpen;

        /// <summary>Menu → Ustawienia kolektora: podświetlenie, dźwięki, wibracja, tekst, kalibracja ekranu.</summary>
        private void OnSettings(object sender, EventArgs e)
        {
            bool restart;
            SettingsForm.Action action;
            settingsOpen = true;
            try
            {
                using (SettingsForm form = new SettingsForm())
                {
                    form.ShowDialog();
                    restart = form.RestartNeeded;
                    action = form.Chosen;
                }
            }
            finally
            {
                settingsOpen = false;
                scanner.Active = true;
            }
            FillScreen();
            if (restart && Dialog.Ask("Wielkość tekstu", "Nowa wielkość tekstu działa po ponownym uruchomieniu "
                + "programu. Uruchomić teraz? Listy zostają.", true))
            {
                Updater.Restart();
                Close();
                return;
            }
            // Pozycja z Ustawień, która potrzebuje głównego okna, rusza po zamknięciu okna ustawień.
            switch (action)
            {
                case SettingsForm.Action.StickerPrinter:
                    OnStickerPrinterMenu(this, EventArgs.Empty);
                    return;
                case SettingsForm.Action.CalibratePrinter:
                    OnCalibrateMenu(this, EventArgs.Empty);
                    return;
                case SettingsForm.Action.SendLog:
                    OnSendLog(this, EventArgs.Empty);
                    return;
                case SettingsForm.Action.Inventory:
                    OnInventoryMode(this, EventArgs.Empty);
                    return;
                case SettingsForm.Action.Network:
                    OnNetwork(this, EventArgs.Empty);
                    return;
                case SettingsForm.Action.About:
                    OnAbout(this, EventArgs.Empty);
                    return;
            }
            FocusInput();
        }

        /// <summary>
        /// Menu albo Ustawienia → Tryb inwentaryzacji (od 1.20.0): zostają same listy do liczenia, a zwykłe listy i
        /// promocje czekają na kolektorze do wyłączenia trybu.
        /// </summary>
        private void OnInventoryMode(object sender, EventArgs e)
        {
            if (mode == Mode.Pair || Entering || view == ask)
            {
                Native.ErrorBeep();
                FocusInput();
                return;
            }
            bool on = !Settings.InventoryMode;
            int unsent = protocolLists.UnsentCount;
            string question = on
                ? "Włączyć? Na ekranie będą tylko listy do liczenia." + (unsent > 0 ? " Niewysłane zwykłe listy ("
                    + unsent + ") wrócą po wyłączeniu." : " Zwykłe listy wrócą po wyłączeniu.")
                : "Wyłączyć? " + (unsent > 0 ? "Nie wgrano jeszcze list: " + unsent + ". Zostaną na kolektorze, ale "
                    + "zapytam o nie dopiero po ponownym włączeniu trybu." : "Wracają zwykłe listy i cały ekran główny.");
            if (!Dialog.Ask("Tryb inwentaryzacji", question, on || unsent == 0))
            {
                FocusInput();
                return;
            }
            Settings.InventoryMode = on;
            // Waga w kodach 24 włączona wcześniej nie przechodzi do liczenia bez potwierdzenia.
            weightIn24 = false;
            Log.Write("Tryb inwentaryzacji: " + (on ? "tak" : "nie"));
            declinedProtocol = false;
            protocolLists.ModeChanged();
            GoHome();
        }

        private string logResult = "";
        private bool logFailed;

        /// <summary>Menu → Wyślij dziennik: dziennik.txt na serwer (Kolektory, Urządzenia), do sprawdzenia zdalnie.</summary>
        private void OnSendLog(object sender, EventArgs e)
        {
            if (!Settings.Paired)
            {
                Dialog.Info("Najpierw połącz kolektor ze sklepem.", "Dziennik");
                FocusInput();
                return;
            }
            message.Show("Wysyłam dziennik", "Potrzebna sieć: z podstawki albo Wi-Fi.", false);
            if (mode == Mode.Home)
            {
                mode = Mode.Scan;
            }
            if (view != quantity && view != unit)
            {
                ShowView(message);
            }
            Thread thread = new Thread(new ThreadStart(SendLog));
            thread.IsBackground = true;
            thread.Start();
        }

        private void SendLog()
        {
            try
            {
                Backlight.Describe();
                Log.Write("Wysyłka dziennika: wersja " + BuildInfo.Version + ", bateria " + Native.Battery + "%, "
                    + (Native.OnCradle ? "na podstawce" : "na baterii") + ", dane z "
                    + (catalog == null ? "brak" : catalog.ReportAt.ToString("dd.MM.yyyy HH:mm")) + ", skaner "
                    + scanner.State + ", " + Environment.OSVersion);
                string text = Log.ReadAll();
                Http.Text("POST", "/api/collector/log", "log=" + Http.Encode(text));
                logFailed = false;
                logResult = "Dziennik jest w retilo: Kolektory, Urządzenia, przy tym kolektorze.";
            }
            catch (Exception error)
            {
                logFailed = true;
                logResult = error.Message;
                Log.Write("Wysyłka dziennika: " + error.Message);
            }
            OnUi(new EventHandler(OnLogSent));
        }

        private void OnLogSent(object sender, EventArgs e)
        {
            if (logFailed)
            {
                Native.ErrorBeep();
            }
            else
            {
                Native.Beep();
            }
            message.Show(logFailed ? "Nie wysłano dziennika" : "Wysłano dziennik", logResult, logFailed);
            if (view == message)
            {
                ShowView(message);
            }
        }

        private void OnAbout(object sender, EventArgs e)
        {
            Dialog.Info("Wersja " + BuildInfo.Version + "\r\nKolektor: "
                + (Settings.CollectorName.Length > 0 ? Settings.CollectorName : "niepołączony") + "\r\nDane z raportu: "
                + (catalog == null ? "brak" : catalog.ReportAt.ToString("dd.MM.yyyy HH:mm")) + "\r\nSerwer: "
                + Settings.Server + "\r\nSkaner: " + scanner.State + "\r\n.NET " + Environment.Version + ", "
                + Environment.OSVersion, "O programie");
            FocusInput();
        }

        private void OnInstallVersion(object sender, EventArgs e)
        {
            string version = sync.ReadyVersion;
            if (version.Length == 0 || closing)
            {
                return;
            }
            try
            {
                Updater.Apply(version);
                Close();
            }
            catch (Exception error)
            {
                Log.Write("Nowa wersja: " + error);
                Dialog.Info("Nie udało się uruchomić nowej wersji: " + error.Message, "retilo");
            }
        }

        private void OnCloseProgram(object sender, EventArgs e)
        {
            Close();
        }

        // ---- łączenie ze sklepem ----

        private void OnPair(object sender, EventArgs e)
        {
            if (!pairButton.Enabled)
            {
                return;
            }
            string code = pairCode.Text.Replace(" ", "");
            if (code.Length != 8 || !Catalog.IsDigits(code))
            {
                pairInfo.Text = "Kod ma 8 cyfr.";
                return;
            }
            pairButton.Enabled = false;
            pairInfo.Text = "Łączę z serwerem, to może potrwać kilkanaście sekund…";
            Thread thread = new Thread(new ThreadStart(new Pairing(this, code).Run));
            thread.IsBackground = true;
            thread.Start();
        }

        /// <summary>Łączenie w tle (pierwsze szyfrowane połączenie trwa na kolektorze kilka sekund).</summary>
        private class Pairing
        {
            private readonly MainForm form;
            private readonly string code;

            public Pairing(MainForm form, string code)
            {
                this.form = form;
                this.code = code;
            }

            public void Run()
            {
                string problem = "";
                try
                {
                    Sync.Pair(code);
                }
                catch (Exception error)
                {
                    Log.Write("Łączenie ze sklepem: " + error);
                    problem = error.Message;
                }
                form.pairProblem = problem;
                form.OnUi(new EventHandler(form.OnPaired));
            }
        }

        private void OnPaired(object sender, EventArgs e)
        {
            pairButton.Enabled = true;
            if (pairProblem.Length > 0)
            {
                pairInfo.Text = pairProblem;
                pairCode.SelectAll();
                return;
            }
            pairCode.Text = "";
            if (catalog != null && catalog.StoreNumber != Settings.StoreNumber)
            {
                catalog.Dispose();
                catalog = null;
            }
            // Enter z kodu potrafi dojść jeszcze raz, już na ekranie głównym.
            lastEnter = Environment.TickCount;
            GoHome();
            sync.Request();
        }

        // ---- zdarzenia z wątków w tle ----

        private void OnSyncChanged(object sender, EventArgs e)
        {
            OnUi(new EventHandler(OnClock));
        }

        private void OnSyncDownloaded(object sender, EventArgs e)
        {
            OnUi(new EventHandler(OnInstall));
        }

        private void OnSyncUnpaired(object sender, EventArgs e)
        {
            OnUi(new EventHandler(OnUnpaired));
        }

        private void OnSyncRolledBack(object sender, EventArgs e)
        {
            OnUi(new EventHandler(OnRolledBack));
        }

        private void OnSyncLists(object sender, EventArgs e)
        {
            OnUi(new EventHandler(OnListsChanged));
        }

        private void OnListsChanged(object sender, EventArgs e)
        {
            if (mode == Mode.Home)
            {
                RefreshHome();
            }
            else if (mode == Mode.Protocol && (view == protocol || view == message))
            {
                ShowProtocol();
            }
            else if (mode == Mode.Promo && view == promoList)
            {
                ShowPromo();
            }
            UpdateBars();
            CheckLists();
        }

        private void OnRolledBack(object sender, EventArgs e)
        {
            Updater.Restart();
            Close();
        }

        private void OnUi(EventHandler handler)
        {
            if (closing)
            {
                return;
            }
            try
            {
                Invoke(handler, new object[] { this, EventArgs.Empty });
            }
            catch (ObjectDisposedException)
            {
                // Program właśnie się zamyka.
            }
        }

        private void OpenCatalog()
        {
            if (!File.Exists(Sync.CatalogFile))
            {
                return;
            }
            try
            {
                Catalog opened = new Catalog(Sync.CatalogFile);
                // Kolektor połączony z innym sklepem nie pokazuje danych poprzedniego.
                if (opened.StoreNumber != Settings.StoreNumber)
                {
                    opened.Dispose();
                    return;
                }
                catalog = opened;
            }
            catch (Exception error)
            {
                Log.Write("Dane: " + error.Message);
            }
        }

        private void OnInstall(object sender, EventArgs e)
        {
            string version;
            using (Catalog fresh = new Catalog(Sync.NewCatalogFile))
            {
                version = fresh.Version;
            }
            if (catalog != null)
            {
                catalog.Dispose();
                catalog = null;
            }
            try
            {
                sync.Install(version);
            }
            catch (IOException error)
            {
                Log.Write("Podmiana danych: " + error.Message);
            }
            OpenCatalog();
            if (mode == Mode.Home)
            {
                RefreshHome();
            }
            else if (view != quantity && view != unit && mode != Mode.Pair)
            {
                // Numery artykułów zmieniają się z plikiem, więc wyniki zaczynają od nowa z tym samym szukaniem.
                string text = searched;
                searched = "";
                if (text.Length > 0 && catalog != null && (view == list || view == card))
                {
                    input.Text = text;
                    Search();
                }
                else if (mode == Mode.Scan)
                {
                    ShowScanStart();
                }
                else if (mode == Mode.QuickPrint)
                {
                    ShowQuickPrintStart();
                }
            }
            UpdateBars();
        }

        private void OnUnpaired(object sender, EventArgs e)
        {
            GoHome();
            pairInfo.Text = "Kolektor został odłączony w retilo. Wpisz nowy kod.";
        }

        /// <summary>Próg ostrzeżenia o baterii; drugi raz przy połowie progu.</summary>
        private const int LowBatteryPercent = 15;
        private int batteryWarnedAt = 101;

        private static bool LowBattery(int battery)
        {
            return battery >= 0 && battery < LowBatteryPercent && !Native.OnCradle;
        }

        /// <summary>
        /// Bateria poniżej 15% (i drugi raz poniżej 7%): czerwony nagłówek, dźwięk i komunikat, żeby kolektor trafił na
        /// podstawkę, zanim się wyłączy. Na podstawce ostrzeżenie się zeruje. W trakcie wpisywania ilości czeka.
        /// </summary>
        private void WarnBattery()
        {
            int battery = Native.Battery;
            if (battery < 0 || Native.OnCradle || battery >= LowBatteryPercent + 5)
            {
                batteryWarnedAt = 101;
                return;
            }
            int threshold = battery < LowBatteryPercent / 2 ? LowBatteryPercent / 2 : LowBatteryPercent;
            if (battery >= LowBatteryPercent || batteryWarnedAt <= threshold || Entering || settingsOpen || expiryOpen
                || stickerOpen)
            {
                return;
            }
            batteryWarnedAt = threshold;
            Log.Write("Niska bateria: " + battery + "%");
            Native.ErrorBeep();
            Dialog.Info("Bateria " + battery + "%. Postaw kolektor na podstawce, zanim się wyłączy. Wysłane "
                + "i niewysłane listy zostają na kolektorze.", "Niska bateria");
            FocusInput();
        }

        private void OnClock(object sender, EventArgs e)
        {
            UpdateBars();
            if (sender != clock)
            {
                return;
            }
            sync.RestartWhenStuck();
            WarnBattery();
            CheckLists();
            if (sync.ReadyVersion.Length > 0 && sync.Percent < 0 && Network.Online && !LowBattery(Native.Battery)
                && !Entering && view != ask && !settingsOpen && !expiryOpen && !stickerOpen && !Dialog.Open
                && Environment.TickCount - lastInput > IdleBeforeUpdate)
            {
                OnInstallVersion(sender, e);
            }
        }
    }
}
