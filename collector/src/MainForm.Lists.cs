using System;
using System.Collections.Generic;
using System.Globalization;
using System.Windows.Forms;

namespace Intermanage.Collector
{
    /// <summary>
    /// Ustaw promocje i pytania przy wysyłce list. Na podstawce program pyta, czy wysłać listę (nic nie wychodzi bez
    /// pytania); po wysyłce pyta, czy ją usunąć, a wysłana i niezmieniona lista znika sama po 2 godzinach.
    /// </summary>
    internal partial class MainForm
    {
        private enum CalendarFor { Start, DefaultEnd, LineEnd }
        private enum AskFor { None, SendProtocol, OutputKind, ProtocolKind, TransferTarget, ProtocolPrint, SendInventory, InventoryPrint,
            SendPromo, DeleteProtocol, DeletePromo, Problem }

        /// <summary>Protokół wybrany przed pytaniem o wydruk (numer pliku PROTO, 1-6).</summary>
        private string askedProtocol = "";
        /// <summary>Sklep wybrany dla MM; przy innych protokołach null.</summary>
        private TransferStore askedStore;
        private List<TransferStore> askedStores = new List<TransferStore>();

        /// <summary>
        /// Odpowiedzi na pytanie o wydruk: liczba kopii dla serwera (0 = bez wydruku), pusta = sam plik, bez
        /// wprowadzania w Mercalys (jak przed 1.17.0).
        /// </summary>
        private static readonly string[] PrintCopies = { "1", "2", "0", "" };

        private readonly PromoStore promos = new PromoStore();
        private readonly PromoView promoList = new PromoView();
        private readonly PriceView price = new PriceView();
        private readonly TextBox priceInput = new TextBox();
        private readonly CalendarView calendar = new CalendarView();
        private readonly AskView ask = new AskView();
        /// <summary>
        /// Niewidoczne pole z fokusem na kalendarzu i pytaniu: strzałki trafiają wtedy do okna jak w polu tekstowym,
        /// a nie przesuwają fokusu między kontrolkami.
        /// </summary>
        private readonly TextBox keys = new TextBox();

        // Wpisywanie ceny promocji: nowy albo poprawiany artykuł (wtedy promoEditing).
        private PromoLine pendingPromo;
        private bool promoEditing;
        private bool settingPrice;
        private CalendarFor calendarFor;
        /// <summary>Kalendarz otworzył Enter przy cenie bez końca: po wyborze dnia artykuł od razu idzie na listę.</summary>
        private bool commitAfterCalendar;

        private AskFor asking = AskFor.None;
        /// <summary>Listy, których dotyczy bieżące pytanie (wysyłka wszystkich albo usunięcie wysłanych).</summary>
        private List<ProtocolStore> askedLists = new List<ProtocolStore>();
        private Control beforeAsk;
        private bool declinedProtocol;
        private bool declinedPromo;
        private bool wasOnCradle;

        private void SetUpLists()
        {
            priceInput.Font = Theme.Price;
            priceInput.BorderStyle = BorderStyle.FixedSingle;
            priceInput.MaxLength = 8;
            priceInput.TextChanged += new EventHandler(OnPriceTyped);
            price.Controls.Add(priceInput);
            price.MouseDown += new MouseEventHandler(OnPriceTap);
            promoList.Chosen += new EventHandler(OnPromoChosen);
            calendar.Picked += new EventHandler(OnDayPicked);
            ask.Chosen += new EventHandler(OnAskChosen);
            keys.Bounds = new System.Drawing.Rectangle(-40, -40, 10, 10);
            Controls.Add(keys);
        }

        private bool Entering
        {
            get { return view == quantity || view == unit || view == price || view == calendar || view == nameView; }
        }

        /// <summary>Bieżąca lista protokołu (od 1.11.0 jedna z kilku).</summary>
        private ProtocolStore Protocols
        {
            get { return protocolLists.Current; }
        }

        // ---- promocje ----

        private void ShowPromo()
        {
            List<PromoLine> lines = promos.Lines;
            promoList.Show(lines, promos.Start == DateTime.MinValue ? "dziś" : Theme.DayName(promos.Start),
                promos.DefaultEnd == DateTime.MinValue ? "wybierz przy pierwszym artykule"
                    : Theme.DayName(promos.DefaultEnd));
            ShowView(promoList);
        }

        private void OnPromoChosen(object sender, EventArgs e)
        {
            lastInput = Environment.TickCount;
            int setting = promoList.SelectedSetting;
            if (setting == 0)
            {
                OpenCalendar(CalendarFor.Start, promos.Start, false);
            }
            else if (setting == 1)
            {
                OpenCalendar(CalendarFor.DefaultEnd, promos.DefaultEnd, false);
            }
            else if (promoList.SelectedLine != null)
            {
                PromoLine line = promoList.SelectedLine;
                EnterPrice(line.Copy(), null, true);
            }
        }

        /// <summary>Zeskanowany artykuł w promocjach: nowy z końcem dla nowych albo poprawka tego, co już jest.</summary>
        private void OpenPromo(Article article)
        {
            if (article.Ean.Length == 0)
            {
                Native.ErrorBeep();
                message.Show("Artykuł bez EAN-u", article.Name + "\nnie trafi do promocji.", true);
                ShowView(message);
                return;
            }
            PromoLine known = promos.Find(article.Itm8);
            if (known != null)
            {
                EnterPrice(known.Copy(), article, true);
                return;
            }
            PromoLine line = new PromoLine();
            line.Itm8 = article.Itm8;
            line.Ean = article.Ean;
            line.Name = article.Name;
            line.Brand = article.Brand;
            line.Regular = article.RegularOn(DateTime.Today);
            line.DateTo = promos.DefaultEnd;
            EnterPrice(line, article, false);
        }

        private void EnterPrice(PromoLine line, Article article, bool editing)
        {
            pendingPromo = line;
            promoEditing = editing;
            string info = line.Regular.Length > 0 ? "Zwykła " + Theme.Money(line.Regular) : "Brak ceny zwykłej";
            if (article != null && article.PromotionOn(DateTime.Today))
            {
                info += ", teraz " + Theme.Money(article.PromoPrice) + " do " + Theme.Short(article.PromoTo);
            }
            price.Show(line.Name, info, RegularPrice > 0, editing);
            settingPrice = true;
            priceInput.Text = editing ? PromoLine.Money(line.Price).Replace('.', ',') : "";
            settingPrice = false;
            ShowView(price);
            priceInput.SelectAll();
            ShowPriceResult();
        }

        private decimal RegularPrice
        {
            get
            {
                return pendingPromo == null || pendingPromo.Regular.Length == 0 ? 0
                    : decimal.Parse(pendingPromo.Regular, CultureInfo.InvariantCulture);
            }
        }

        /// <summary>Wpisana cena albo -1, gdy jej nie ma lub jest zła.</summary>
        private decimal TypedPrice()
        {
            string text = priceInput.Text.Trim().Replace(',', '.');
            if (text.Length == 0)
            {
                return -1;
            }
            try
            {
                decimal value = decimal.Parse(text, NumberStyles.AllowDecimalPoint, CultureInfo.InvariantCulture);
                return value > 99999 ? -1 : decimal.Round(value, 2);
            }
            catch (FormatException)
            {
                return -1;
            }
        }

        private void OnPriceTyped(object sender, EventArgs e)
        {
            lastInput = Environment.TickCount;
            if (!settingPrice && pendingPromo != null)
            {
                decimal typed = TypedPrice();
                // Cena wpisana ręcznie to już nie przecena, chyba że wyszła ta sama.
                if (pendingPromo.Discount > 0 && (RegularPrice <= 0
                    || typed != PromoLine.Discounted(RegularPrice, pendingPromo.Discount)))
                {
                    pendingPromo.Discount = 0;
                }
            }
            ShowPriceResult();
        }

        private void ShowPriceResult()
        {
            if (pendingPromo == null)
            {
                return;
            }
            decimal typed = TypedPrice();
            decimal regular = RegularPrice;
            string result = "";
            bool warning = false;
            if (typed > 0 && regular > 0)
            {
                decimal off = decimal.Round((1 - typed / regular) * 100, 0);
                if (typed >= regular)
                {
                    result = "Nie niżej niż zwykła " + Theme.Money(pendingPromo.Regular);
                    warning = true;
                }
                else
                {
                    result = "−" + off + "% od ceny zwykłej";
                }
            }
            else if (typed == 0 && promoEditing)
            {
                result = "Enter usunie artykuł z promocji";
                warning = true;
            }
            price.Update(pendingPromo.Discount, pendingPromo.DateTo, result, warning);
        }

        private void ChooseDiscount(int index)
        {
            decimal regular = RegularPrice;
            if (pendingPromo == null || regular <= 0)
            {
                Native.ErrorBeep();
                return;
            }
            pendingPromo.Discount = PriceView.Discounts[index];
            settingPrice = true;
            priceInput.Text = PromoLine.Money(PromoLine.Discounted(regular, pendingPromo.Discount)).Replace('.', ',');
            settingPrice = false;
            priceInput.SelectAll();
            ShowPriceResult();
        }

        /// <summary>Strzałki w polu ceny: kolejna przecena (−30%, −50%, −70%).</summary>
        private void StepDiscount(int direction)
        {
            int at = Array.IndexOf(PriceView.Discounts, pendingPromo.Discount);
            int next = at < 0 ? (direction > 0 ? 0 : PriceView.Discounts.Length - 1)
                : Math.Max(0, Math.Min(PriceView.Discounts.Length - 1, at + direction));
            ChooseDiscount(next);
        }

        private void OnPriceTap(object sender, MouseEventArgs e)
        {
            lastInput = Environment.TickCount;
            int hit = price.Hit(e.X, e.Y);
            if (hit >= 0 && hit < PriceView.Discounts.Length)
            {
                ChooseDiscount(hit);
            }
            else if (hit == 3)
            {
                OpenCalendar(CalendarFor.LineEnd, pendingPromo.DateTo, false);
            }
            else
            {
                FocusInput();
            }
        }

        /// <summary>Enter przy cenie; fałsz, gdy cena jest zła.</summary>
        private bool CommitPrice()
        {
            decimal typed = TypedPrice();
            if (typed == 0 && promoEditing)
            {
                promos.Remove(pendingPromo.Itm8);
                EndPromoEntry();
                return true;
            }
            if (typed <= 0)
            {
                Native.ErrorBeep();
                price.Update(pendingPromo.Discount, pendingPromo.DateTo, "Wpisz cenę promocji", true);
                priceInput.SelectAll();
                return false;
            }
            pendingPromo.Price = typed;
            if (pendingPromo.DateTo == DateTime.MinValue || pendingPromo.DateTo < EarliestEnd)
            {
                // Pierwszy artykuł: koniec wybiera się raz, kolejne go dostają.
                OpenCalendar(CalendarFor.LineEnd, pendingPromo.DateTo, true);
                return false;
            }
            try
            {
                promos.Put(pendingPromo);
                if (promos.DefaultEnd == DateTime.MinValue)
                {
                    promos.DefaultEnd = pendingPromo.DateTo;
                }
            }
            catch (Exception error)
            {
                Log.Write("Promocje: " + error);
                Dialog.Info("Nie udało się zapisać promocji: " + error.Message, "retilo");
                return false;
            }
            EndPromoEntry();
            return true;
        }

        private void EndPromoEntry()
        {
            pendingPromo = null;
            searched = "";
            input.Text = "";
            ShowPromo();
        }

        /// <summary>
        /// Menu → Wyślij promocje jeszcze raz: po nieudanym makrze w Mercalys lista bez zmian nie miała czego wysłać.
        /// Wszystkie artykuły wracają do wysłania, a na podstawce program pyta o wysyłkę (znów z „ustaw w Mercalys”).
        /// </summary>
        private void OnResendPromos(object sender, EventArgs e)
        {
            if (Entering || view == ask)
            {
                Native.ErrorBeep();
                FocusInput();
                return;
            }
            if (promos.Count == 0)
            {
                Dialog.Info(promos.CanRestore
                    ? "Lista promocji jest pusta. Przywróć wyczyszczone promocje koszem w 3 Ustaw promocje i wtedy wyślij je jeszcze raz."
                    : "Lista promocji jest pusta: nie ma czego wysłać.", "Promocje");
                FocusInput();
                return;
            }
            if (!Dialog.Ask("Promocje", "Wysłać jeszcze raz wszystkie promocje (" + promos.Count + " art.)? "
                + "Na podstawce zapytam, czy ustawić je w Mercalys, a na Wi-Fi użyj Wykonaj.", false))
            {
                FocusInput();
                return;
            }
            promos.MarkAllUnsent();
            declinedPromo = false;
            Log.Write("Promocje do ponownej wysyłki: " + promos.Count + " art.");
            if (mode == Mode.Promo)
            {
                ShowPromo();
            }
            FocusInput();
        }

        /// <summary>
        /// Menu → Wyślij listę jeszcze raz: wysłana lista bez zmian nie miała czego wysłać (idą same zmiany), np. gdy
        /// na komputerze zabrakło pliku albo nie udało się makro. Cała lista wraca do wysłania, a na podstawce program
        /// pyta o wysyłkę (z „Wyślij i zrób…”). Dotyczy otwartej listy albo zaznaczonej w spisie list.
        /// </summary>
        private void OnResendList(object sender, EventArgs e)
        {
            if (Entering || view == ask)
            {
                Native.ErrorBeep();
                FocusInput();
                return;
            }
            if (mode != Mode.Protocol)
            {
                Dialog.Info("Otwórz listę w 2 Listy (albo zaznacz ją w spisie list) i wtedy wybierz Wyślij listę jeszcze raz.",
                    "Listy");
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
            ProtocolStore list = Protocols;
            if (list.Count == 0)
            {
                Dialog.Info(list.CanRestore
                    ? "Lista jest pusta. Przywróć wyczyszczoną listę koszem i wtedy wyślij ją jeszcze raz."
                    : "Lista jest pusta: nie ma czego wysłać.", "Listy");
                FocusInput();
                return;
            }
            if (list.Locked)
            {
                Dialog.Info("Lista „" + list.Title + "” poszła już jako " + list.LockedAs + " i drugi raz jej nie wyślę, bo "
                    + "towar policzyłby się podwójnie. " + (list.LockedAs == "MM"
                        ? "Resztę zrobisz w retilo: Zakupy, MM między sklepami."
                        : "Wczytanie ponowisz w retilo: Kolektory, Inwentaryzacje."), "Listy");
                FocusInput();
                return;
            }
            if (list.Waiting.Length > 0)
            {
                Dialog.Info("Lista „" + list.Title + "” czeka już na wysłanie. Pójdzie sama na podstawce albo na Wi-Fi.", "Listy");
                FocusInput();
                return;
            }
            if (!Dialog.Ask("Listy", "Wysłać jeszcze raz całą listę „" + list.Title + "” (" + list.Count + " poz.)? "
                + "Na podstawce zapytam o wysyłkę, a na Wi-Fi użyj Wykonaj. W retilo pojawi się jako nowa lista.", false))
            {
                FocusInput();
                return;
            }
            int count = list.MarkAllUnsent();
            declinedProtocol = false;
            Log.Write("Lista " + list.Number + " do ponownej wysyłki: " + count + " poz.");
            if (view == listMenu)
            {
                ShowLists();
            }
            else
            {
                RefreshMode();
            }
            FocusInput();
        }

        private void OnResetPromo()
        {
            if (promos.Count > 0)
            {
                string unsent = promos.Unsent ? " Lista nie poszła jeszcze do retilo." : "";
                if (Ask("Wyczyścić promocje (" + promos.Count + " art.)?" + unsent))
                {
                    promos.Reset();
                }
            }
            else if (promos.CanRestore && Ask("Przywrócić wyczyszczone promocje?"))
            {
                promos.Restore();
            }
            ShowPromo();
        }

        // ---- kalendarz ----

        /// <summary>Koniec promocji nie wcześniej niż jej początek (albo dziś).</summary>
        private DateTime EarliestEnd
        {
            get { return promos.Start == DateTime.MinValue ? DateTime.Today : promos.Start; }
        }

        private void OpenCalendar(CalendarFor target, DateTime value, bool commit)
        {
            calendarFor = target;
            commitAfterCalendar = commit;
            DateTime today = DateTime.Today;
            if (target == CalendarFor.Start)
            {
                calendar.Show(value == DateTime.MinValue ? today : value, today,
                    new string[] { "Dziś", "Jutro", "Za tydzień" },
                    new DateTime[] { today, today.AddDays(1), today.AddDays(7) });
            }
            else
            {
                DateTime from = EarliestEnd;
                DateTime monthEnd = new DateTime(from.Year, from.Month, 1).AddMonths(1).AddDays(-1);
                if (monthEnd < from.AddDays(3))
                {
                    monthEnd = monthEnd.AddMonths(1);
                }
                calendar.Show(value == DateTime.MinValue ? from.AddDays(6) : value, from,
                    new string[] { "+1 tydz.", "+2 tyg.", "Koniec mies." },
                    new DateTime[] { from.AddDays(6), from.AddDays(13), monthEnd });
            }
            ShowView(calendar);
        }

        private void OnDayPicked(object sender, EventArgs e)
        {
            lastInput = Environment.TickCount;
            DateTime day = calendar.Selected;
            switch (calendarFor)
            {
                case CalendarFor.Start:
                    promos.Start = day <= DateTime.Today ? DateTime.MinValue : day;
                    if (promos.DefaultEnd != DateTime.MinValue && promos.DefaultEnd < EarliestEnd)
                    {
                        promos.DefaultEnd = DateTime.MinValue;
                    }
                    ShowPromo();
                    break;
                case CalendarFor.DefaultEnd:
                    promos.DefaultEnd = day;
                    ShowPromo();
                    break;
                default:
                    pendingPromo.DateTo = day;
                    if (commitAfterCalendar)
                    {
                        commitAfterCalendar = false;
                        if (CommitPrice())
                        {
                            return;
                        }
                    }
                    ShowView(price);
                    priceInput.SelectAll();
                    ShowPriceResult();
                    break;
            }
        }

        private void LeaveCalendar()
        {
            if (calendarFor == CalendarFor.LineEnd && pendingPromo != null)
            {
                commitAfterCalendar = false;
                ShowView(price);
                ShowPriceResult();
            }
            else
            {
                ShowPromo();
            }
        }

        // ---- pytania na podstawce ----

        /// <summary>Co kilka sekund: listy po 2 godzinach, a na podstawce pytanie o wysyłkę albo usunięcie.</summary>
        private void CheckLists()
        {
            if (closing || mode == Mode.Pair || !Settings.Paired)
            {
                return;
            }
            bool cleared = false;
            foreach (ProtocolStore list in protocolLists.All)
            {
                cleared = list.ClearIfOld() || cleared;
            }
            cleared = promos.ClearIfOld() || cleared;
            if (cleared && !Entering && view != ask)
            {
                RefreshMode();
            }
            bool onCradle = Native.OnCradle;
            if (onCradle != wasOnCradle)
            {
                // Po zdjęciu z podstawki i po postawieniu na niej „Nie teraz” (także z Wi-Fi) przestaje obowiązywać.
                declinedProtocol = false;
                declinedPromo = false;
            }
            wasOnCradle = onCradle;
            if (view == ask || Entering || Environment.TickCount - lastInput < 3000)
            {
                return;
            }
            List<ProtocolStore> sent = new List<ProtocolStore>();
            List<ProtocolStore> unsent = new List<ProtocolStore>();
            bool sending = false;
            foreach (ProtocolStore list in protocolLists.All)
            {
                sending = sending || list.Waiting.Length > 0;
                if (!ProtocolLists.InMode(list))
                {
                    // Listy drugiego trybu czekają na przełączenie.
                    continue;
                }
                if (list.JustSent)
                {
                    sent.Add(list);
                }
                else if (list.Unsent && list.Waiting.Length == 0)
                {
                    unsent.Add(list);
                }
            }
            if (Settings.InventoryMode)
            {
                CheckInventories(sent, unsent, sending, onCradle);
                return;
            }
            if (sent.Count > 0 && !sending)
            {
                askedLists = sent;
                AskDelete(AskFor.DeleteProtocol, sent.Count == 1 ? "Lista „" + sent[0].Title + "” wysłana"
                    : "Wysłano listy: " + sent.Count, Titles(sent) + " Są w Kolektory, Dane z kolektorów."
                    + ProtocolNotes(sent),
                    sent.Count == 1 ? "Usuń z kolektora" : "Usuń wysłane (" + sent.Count + ")");
            }
            else if (promos.JustSent)
            {
                AskDelete(AskFor.DeletePromo, "Promocje wysłane do retilo", promos.LastNote, "Usuń z kolektora");
            }
            else if (onCradle && !declinedProtocol && unsent.Count > 0)
            {
                AskSend(unsent);
            }
            else if (onCradle && !declinedPromo && promos.Unsent && promos.Waiting.Length == 0)
            {
                AskSendPromo();
            }
        }

        /// <summary>Na podstawce pytanie wraca po ponownym włożeniu, a na Wi-Fi zostaje przycisk.</summary>
        private static string LaterNote
        {
            get { return Native.OnCradle ? "zapytam po ponownym włożeniu" : "przycisk Wykonaj zostaje"; }
        }

        private void AskSend(List<ProtocolStore> unsent)
        {
            askedLists = unsent;
            bool resend = unsent.Exists(delegate(ProtocolStore list)
            {
                return list.SentAt != DateTime.MinValue && !list.NothingSent;
            });
            ShowAsk(AskFor.SendProtocol, unsent.Count == 1 ? "Wysłać listę „" + unsent[0].Title + "”?"
                : "Wysłać listy (" + unsent.Count + ")?", Titles(unsent)
                + (resend ? " Z wysłanych wcześniej pójdą same zmiany." : "") + " Listy zostają na kolektorze.",
                new string[] { unsent.Count == 1 ? "Wyślij do retilo" : "Wyślij wszystkie (" + unsent.Count + ")",
                    "Wyślij i zrób…", "Nie teraz" },
                new string[] { "każda osobno, resztę zrobisz w retilo",
                    (resend ? "z samych zmian: " : "") + "protokół, zamówienie, inwentaryzacja",
                    LaterNote });
        }

        private void AskSendPromo()
        {
            ShowAsk(AskFor.SendPromo, "Wysłać promocje?", promos.Count + " art., od "
                + (promos.Start == DateTime.MinValue ? "dziś" : Theme.Day(promos.Start))
                + (promos.SentAt == DateTime.MinValue || promos.NothingSent ? ", cała lista."
                    : ". Pójdą same zmiany od ostatniej wysyłki."),
                new string[] { "Wyślij i ustaw w Mercalys", "Tylko wyślij", "Nie teraz" },
                new string[] { "komputer sklepu, potem cenówki", "wstawisz je w Ustaw promocje",
                    LaterNote });
        }

        private void AskSendInventory(List<ProtocolStore> unsent)
        {
            askedLists = unsent;
            ShowAsk(AskFor.SendInventory, "Wgrać inwentaryzację?", Titles(unsent)
                + (Settings.Inventory.Length > 0 ? " Inwentura " + Settings.Inventory + "."
                    : " W retilo nie ma jeszcze numeru inwentury: bez niego lista tam poczeka."),
                new string[] { unsent.Count == 1 ? "Wgraj" : "Wgraj wszystkie (" + unsent.Count + ")", "Nie teraz" },
                new string[] { unsent.Count == 1 ? "potem nic już do niej nie dopiszesz"
                    : "potem nic już do nich nie dopiszesz", LaterNote });
        }

        // ---- przycisk „Wykonaj” na Wi-Fi (od 1.24.0) ----

        /// <summary>Listy, których dotyczy „Wykonaj”: otwarta albo w spisie wszystkie niewysłane bieżącego trybu.</summary>
        private List<ProtocolStore> ActionLists
        {
            get
            {
                List<ProtocolStore> result = new List<ProtocolStore>();
                if (mode == Mode.Protocol)
                {
                    foreach (ProtocolStore list in protocolLists.All)
                    {
                        if ((view == listMenu || list == Protocols) && ProtocolLists.InMode(list) && list.Unsent
                            && list.Waiting.Length == 0)
                        {
                            result.Add(list);
                        }
                    }
                }
                return result;
            }
        }

        /// <summary>
        /// Napis przycisku albo pusty tekst, gdy go nie ma: bez Wi-Fi, bez niczego do wysłania i na podstawce, gdzie
        /// kolektor pyta sam.
        /// </summary>
        private string ActionLabel
        {
            get
            {
                if (!Network.Wifi || Native.OnCradle || !Settings.Paired || Entering || view == ask)
                {
                    return "";
                }
                if (mode == Mode.Promo)
                {
                    return promos.Unsent && promos.Waiting.Length == 0 ? "Wykonaj" : "";
                }
                int count = ActionLists.Count;
                return count == 0 ? "" : view == listMenu && count > 1 ? "Wykonaj (" + count + ")" : "Wykonaj";
            }
        }

        private void ShowAction()
        {
            string label = ActionLabel;
            bool shown = label.Length > 0;
            action.Show(label);
            if (action.Visible != shown)
            {
                action.Visible = shown;
                PlaceView();
            }
        }

        /// <summary>„Wykonaj”: to samo pytanie, które na podstawce pokazuje się samo.</summary>
        private void OnAction(object sender, MouseEventArgs e)
        {
            lastInput = Environment.TickCount;
            // Kolektor mógł właśnie trafić na podstawkę albo pytanie otworzyło się samo.
            if (ActionLabel.Length == 0)
            {
                UpdateBars();
                FocusInput();
                return;
            }
            List<ProtocolStore> lists = ActionLists;
            if (mode == Mode.Promo)
            {
                AskSendPromo();
            }
            else if (Settings.InventoryMode)
            {
                AskSendInventory(lists);
            }
            else
            {
                AskSend(lists);
            }
        }

        /// <summary>
        /// Tryb inwentaryzacji: na podstawce jedno pytanie i wydruk. Po wysyłce najpierw to, czego nie wczytano, a przy
        /// pozostałych listach potwierdzenie i pytanie o usunięcie (od 1.21.0), jak na zwykłych listach.
        /// </summary>
        private void CheckInventories(List<ProtocolStore> sent, List<ProtocolStore> unsent, bool sending, bool onCradle)
        {
            if (sent.Count > 0 && !sending)
            {
                List<ProtocolStore> failed = sent.FindAll(delegate(ProtocolStore list) { return list.LastFailed; });
                if (failed.Count > 0)
                {
                    // Udane listy zostają nieodpowiedziane: pytanie o nie pokaże się po „Rozumiem”.
                    foreach (ProtocolStore list in failed)
                    {
                        list.Answered();
                    }
                    ShowAsk(AskFor.Problem, "Inwentaryzacja nie weszła do Mercalys", Titles(failed)
                        + ProtocolNotes(failed), new string[] { "Rozumiem" }, new string[] { "" });
                    return;
                }
                askedLists = sent;
                AskDelete(AskFor.DeleteProtocol, sent.Count == 1 ? "Inwentaryzacja wysłana"
                    : "Wysłano inwentaryzacje: " + sent.Count, Titles(sent) + ProtocolNotes(sent),
                    sent.Count == 1 ? "Usuń z kolektora" : "Usuń wysłane (" + sent.Count + ")");
            }
            else if (onCradle && !declinedProtocol && unsent.Count > 0)
            {
                AskSendInventory(unsent);
            }
        }

        /// <summary>„1. Rej. 01 · 12 szt. (8 poz.), 2. Pieczywo (3 poz.)”: listy w pytaniu, najwyżej pięć.</summary>
        private static string Titles(List<ProtocolStore> lists)
        {
            System.Text.StringBuilder text = new System.Text.StringBuilder();
            for (int i = 0; i < lists.Count && i < 5; i++)
            {
                text.Append(i == 0 ? "" : ", ").Append(lists[i].Number).Append(". ").Append(lists[i].Title)
                    .Append(" (").Append(lists[i].Count).Append(" poz.)");
            }
            if (lists.Count > 5)
            {
                text.Append(" i ").Append(lists.Count - 5).Append(" inne");
            }
            return text.Append('.').ToString();
        }

        /// <summary>Co z protokołami zamówionymi przy wysyłce (poszedł na komputer sklepu albo dlaczego nie).</summary>
        private static string ProtocolNotes(List<ProtocolStore> lists)
        {
            System.Text.StringBuilder text = new System.Text.StringBuilder();
            foreach (ProtocolStore list in lists)
            {
                if (list.LastNote.Length > 0)
                {
                    text.Append(' ').Append(lists.Count > 1 ? list.Number + ". " : "").Append(list.LastNote);
                }
            }
            return text.ToString();
        }

        private void AskDelete(AskFor kind, string title, string note, string remove)
        {
            ShowAsk(kind, title, (note.Length > 0 ? note + " " : "") + "Bez usuwania wysłana lista zniknie sama za 2 godziny.",
                new string[] { remove, "Zostaw" },
                new string[] { "da się ją przywrócić koszem", "zniknie sama za 2 godziny" });
        }

        private void ShowAsk(AskFor kind, string title, string text, string[] options, string[] notes)
        {
            beforeAsk = view;
            asking = kind;
            ask.Show(title, text, options, notes);
            ShowView(ask);
            Native.Beep();
        }

        private void OnAskChosen(object sender, EventArgs e)
        {
            lastInput = Environment.TickCount;
            Answer(ask.Selected);
        }

        /// <summary>Odpowiedź; ostatnia opcja to zawsze „nie teraz” / „zostaw”.</summary>
        private void Answer(int option)
        {
            AskFor kind = asking;
            asking = AskFor.None;
            List<ProtocolStore> lists = askedLists;
            askedLists = new List<ProtocolStore>();
            bool last = option >= ask.Count - 1;
            try
            {
                switch (kind)
                {
                    case AskFor.SendProtocol:
                        if (last)
                        {
                            declinedProtocol = true;
                        }
                        else if (option == 1)
                        {
                            // „Wyślij i zrób…”: co zrobić, jedno dla wszystkich wysyłanych list.
                            AskOutput(lists);
                            return;
                        }
                        else
                        {
                            Send(lists, "");
                        }
                        break;
                    case AskFor.OutputKind:
                        // 1 Protokół (dalej rodzaj), 2 Zamówienie, 3 Inwentaryzacja; ostatnia „Wróć”: nic nie idzie,
                        // pytanie o wysyłkę wróci za chwilę.
                        if (option == 0)
                        {
                            AskProtocolKind(lists);
                            return;
                        }
                        if (option == 2)
                        {
                            AskInventoryPrint(lists);
                            return;
                        }
                        if (!last)
                        {
                            Send(lists, ListOutputs.Order);
                        }
                        break;
                    case AskFor.SendInventory:
                        if (last)
                        {
                            declinedProtocol = true;
                            break;
                        }
                        AskInventoryPrint(lists);
                        return;
                    case AskFor.InventoryPrint:
                        if (!last)
                        {
                            Send(lists, ListOutputs.Inventory, PrintCopies[option], null);
                        }
                        break;
                    case AskFor.ProtocolKind:
                        if (!last)
                        {
                            string protocol = (option + 1).ToString(CultureInfo.InvariantCulture);
                            if (protocol == ListOutputs.Transfer)
                            {
                                AskTransferTarget(lists);
                            }
                            else
                            {
                                AskProtocolPrint(lists, protocol, null);
                            }
                            return;
                        }
                        break;
                    case AskFor.TransferTarget:
                        if (!last)
                        {
                            AskProtocolPrint(lists, ListOutputs.Transfer, askedStores[option]);
                            return;
                        }
                        break;
                    case AskFor.ProtocolPrint:
                        // Ostatnia „Wróć”: nic nie idzie, pytanie o wysyłkę wróci za chwilę.
                        if (!last)
                        {
                            Send(lists, askedProtocol, PrintCopies[option], askedStore);
                        }
                        break;
                    case AskFor.SendPromo:
                        if (last)
                        {
                            declinedPromo = true;
                        }
                        else
                        {
                            promos.PrepareSend(option == 0);
                            sync.Request();
                        }
                        break;
                    case AskFor.DeleteProtocol:
                        foreach (ProtocolStore list in lists)
                        {
                            list.Answered();
                            if (!last)
                            {
                                list.Reset();
                            }
                        }
                        break;
                    case AskFor.DeletePromo:
                        promos.Answered();
                        if (!last)
                        {
                            promos.Reset();
                        }
                        break;
                }
            }
            catch (Exception error)
            {
                Log.Write("Wysyłka listy: " + error);
                Dialog.Info("Nie udało się przygotować wysyłki: " + error.Message, "retilo");
            }
            RefreshMode();
        }

        /// <summary>Co zrobić z wysyłanych list na komputerze sklepu: protokół, zamówienie, inwentaryzacja.</summary>
        private void AskOutput(List<ProtocolStore> lists)
        {
            Control returnTo = beforeAsk;
            askedLists = lists;
            ShowAsk(AskFor.OutputKind, "Co zrobić z " + (lists.Count == 1 ? "listy?" : "list?"),
                lists.Count > 1 ? "Z każdej listy osobny plik." : "",
                new string[] { "Protokół", "Zamówienie", "Inwentaryzacja", "Wróć" },
                new string[] { "likwidacje, potrzeby sklepu, MM…", "ilość z listy = kartony (1-99)",
                    "ilość z listy = stan", "" });
            beforeAsk = returnTo;
        }

        /// <summary>Rodzaj protokołu do wysyłki: 1-6 jak pliki PROTO, ostatnia „Wróć”.</summary>
        private void AskProtocolKind(List<ProtocolStore> lists)
        {
            Control returnTo = beforeAsk;
            string[] options = new string[ListOutputs.Protocols.Length + 1];
            string[] notes = new string[options.Length];
            for (int i = 0; i < ListOutputs.Protocols.Length; i++)
            {
                options[i] = ListOutputs.Protocols[i];
                notes[i] = "";
            }
            options[options.Length - 1] = "Wróć";
            notes[notes.Length - 1] = "";
            askedLists = lists;
            ShowAsk(AskFor.ProtocolKind, "Jaki protokół?", "", options, notes);
            beforeAsk = returnTo;
        }

        /// <summary>
        /// MM: na jaki sklep idzie towar. Do wyboru są tylko sklepy z tym samym NIP-em, a wysłana lista się zamyka, bo
        /// drugi sklep od razu dostaje MM do przeliczenia.
        /// </summary>
        private void AskTransferTarget(List<ProtocolStore> lists)
        {
            Control returnTo = beforeAsk;
            List<ProtocolStore> open = lists.FindAll(delegate(ProtocolStore list) { return !list.Locked; });
            askedStores = Settings.TransferStores;
            if (open.Count == 0 || askedStores.Count == 0)
            {
                Dialog.Info(open.Count == 0 ? "Z tej listy była już MM. Druga wydałaby towar podwójnie."
                    : "Nie ma sklepu z tym samym NIP-em, na który można zrobić MM. Jeśli to nowy kolektor, poczekaj, "
                        + "aż pobierze dane.", "MM");
                RefreshMode();
                return;
            }
            string[] options = new string[askedStores.Count + 1];
            string[] notes = new string[options.Length];
            for (int i = 0; i < askedStores.Count; i++)
            {
                options[i] = askedStores[i].Label;
                notes[i] = "";
            }
            options[options.Length - 1] = "Wróć";
            notes[notes.Length - 1] = "";
            askedLists = open;
            ShowAsk(AskFor.TransferTarget, "Na jaki sklep?", open.Count > 1 ? "Z każdej listy osobna MM." : "", options, notes);
            beforeAsk = returnTo;
        }

        /// <summary>
        /// Protokół od razu w Mercalys: komputer sklepu tworzy go, wczytuje plik, kończy i drukuje w tylu kopiach. MM
        /// zawsze idzie z makrem, więc nie ma „Tylko plik”.
        /// </summary>
        private void AskProtocolPrint(List<ProtocolStore> lists, string protocol, TransferStore store)
        {
            Control returnTo = beforeAsk;
            askedLists = lists;
            askedProtocol = protocol;
            askedStore = store;
            if (store != null)
            {
                ShowAsk(AskFor.ProtocolPrint, "MM na " + store.Label, "Komputer sklepu utworzy MM w Mercalys, a drugi "
                    + "sklep od razu zobaczy ją do przeliczenia. Potem nic już do listy nie dopiszesz.",
                    new string[] { "Drukuj 1 kopię", "Drukuj 2 kopie", "Bez wydruku", "Wróć" },
                    new string[] { "", "", "", "" });
                beforeAsk = returnTo;
                return;
            }
            ShowAsk(AskFor.ProtocolPrint, "Wydrukować protokół?",
                "Komputer sklepu wprowadzi protokół w Mercalys i go zakończy.",
                new string[] { "Drukuj 1 kopię", "Drukuj 2 kopie", "Bez wydruku", "Tylko plik", "Wróć" },
                new string[] { "", "", "wprowadzi bez drukowania", "bez wprowadzania w Mercalys", "" });
            beforeAsk = returnTo;
        }

        /// <summary>
        /// Inwentaryzacja od razu w Mercalys (od 1.20.0): komputer sklepu wczytuje każdą listę osobno do trwającej
        /// inwentury. Lista wchodzi raz, więc po wysyłce się zamyka.
        /// </summary>
        private void AskInventoryPrint(List<ProtocolStore> lists)
        {
            Control returnTo = beforeAsk;
            List<ProtocolStore> open = lists.FindAll(delegate(ProtocolStore list) { return !list.Locked; });
            if (open.Count == 0)
            {
                Dialog.Info("Ta lista poszła już jako " + lists[0].LockedAs + ". Druga wysyłka policzyłaby towar podwójnie.",
                    "Listy");
                RefreshMode();
                return;
            }
            askedLists = open;
            ShowAsk(AskFor.InventoryPrint, "Wydrukować inwentaryzację?", (open.Count > 1 ? "Każda lista osobno. " : "")
                + "Komputer sklepu wczyta ją w Mercalys, tylko raz.",
                new string[] { "Drukuj 1 kopię", "Drukuj 2 kopie", "Bez wydruku", "Tylko plik", "Wróć" },
                new string[] { "", "", "wczyta bez drukowania", "bez wczytywania w Mercalys", "" });
            beforeAsk = returnTo;
        }

        private void Send(List<ProtocolStore> lists, string output)
        {
            Send(lists, output, "", null);
        }

        private void Send(List<ProtocolStore> lists, string output, string print, TransferStore store)
        {
            foreach (ProtocolStore list in lists)
            {
                list.PrepareSend(output, print, store);
            }
            sync.Request();
        }

        /// <summary>Po pytaniu i po zmianie list: bieżący ekran od nowa.</summary>
        private void RefreshMode()
        {
            switch (mode)
            {
                case Mode.Home:
                    GoHome();
                    break;
                case Mode.Protocol:
                    if (view == listMenu || (view == ask && beforeAsk == listMenu))
                    {
                        ShowLists();
                    }
                    else
                    {
                        ShowProtocol();
                    }
                    break;
                case Mode.Promo:
                    ShowPromo();
                    break;
                default:
                    ShowView(beforeAsk != null && beforeAsk != ask ? beforeAsk : message);
                    break;
            }
            UpdateBars();
        }

        // ---- klawisze ----

        /// <summary>Klawisze ekranów promocji i pytań; prawda, gdy obsłużone.</summary>
        private bool ListKeyDown(KeyEventArgs e)
        {
            if (view == calendar)
            {
                switch (e.KeyCode)
                {
                    case Keys.Left: calendar.Move(-1); return true;
                    case Keys.Right: calendar.Move(1); return true;
                    case Keys.Up: calendar.Move(-7); return true;
                    case Keys.Down: calendar.Move(7); return true;
                    case Keys.PageUp: calendar.MoveMonth(-1); return true;
                    case Keys.PageDown: calendar.MoveMonth(1); return true;
                }
            }
            else if (view == ask && (e.KeyCode == Keys.Up || e.KeyCode == Keys.Down))
            {
                ask.Step(e.KeyCode == Keys.Up ? -1 : 1);
                return true;
            }
            else if (view == price && (e.KeyCode == Keys.Up || e.KeyCode == Keys.Down))
            {
                StepDiscount(e.KeyCode == Keys.Down ? 1 : -1);
                return true;
            }
            return false;
        }

        /// <summary>Znaki na ekranach promocji i pytań; prawda, gdy obsłużone.</summary>
        private bool ListKeyPress(KeyPressEventArgs e, bool enter)
        {
            if (view == ask)
            {
                e.Handled = true;
                if (enter)
                {
                    Answer(ask.Selected);
                }
                else if (e.KeyChar >= '1' && e.KeyChar < '1' + ask.Count)
                {
                    Answer(e.KeyChar - '1');
                }
                return true;
            }
            if (view == calendar)
            {
                e.Handled = true;
                if (enter)
                {
                    calendar.Pick();
                }
                return true;
            }
            if (view == price)
            {
                if (enter)
                {
                    e.Handled = true;
                    CommitPrice();
                }
                else if (e.KeyChar != '\b' && e.KeyChar != ',' && e.KeyChar != '.'
                    && (e.KeyChar < '0' || e.KeyChar > '9'))
                {
                    e.Handled = true;
                }
                return true;
            }
            return false;
        }

        /// <summary>Esc i strzałka w nagłówku na ekranach promocji i pytań; prawda, gdy obsłużone.</summary>
        private bool BackInLists()
        {
            if (view == ask)
            {
                Answer(ask.Count - 1);
                return true;
            }
            if (view == calendar)
            {
                LeaveCalendar();
                return true;
            }
            if (view == price)
            {
                EndPromoEntry();
                return true;
            }
            return false;
        }

        /// <summary>
        /// Skan w trakcie pytania albo ceny promocji: pytanie znika jak „Nie teraz”, a cena z poprawnym końcem jest
        /// zapisywana (bez ceny artykuł zostaje pominięty z ostrzegawczym dźwiękiem).
        /// </summary>
        private bool BeforeScan()
        {
            if (view == ask)
            {
                Answer(ask.Count - 1);
            }
            if (view == calendar)
            {
                LeaveCalendar();
            }
            if (view == price)
            {
                bool ready = TypedPrice() > 0 && pendingPromo.DateTo != DateTime.MinValue
                    && pendingPromo.DateTo >= EarliestEnd;
                if (ready)
                {
                    return CommitPrice();
                }
                Native.ErrorBeep();
                EndPromoEntry();
            }
            return true;
        }
    }
}
