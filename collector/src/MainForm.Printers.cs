using System;
using System.Collections.Generic;
using System.Threading;
using System.Windows.Forms;

namespace Intermanage.Collector
{
    /// <summary>
    /// Menu, Drukarka: lista drukarek sklepu z Intermanage. Wybór (cyfra, Enter albo skan kodu z adresem z wydruku
    /// drukarki) łączy się z nią i pokazuje jej stan; udane połączenie zapamiętuje drukarkę na tym kolektorze.
    /// </summary>
    internal partial class MainForm
    {
        private readonly HomeMenu printerList = new HomeMenu();
        private List<Printer> shownPrinters = new List<Printer>();
        private volatile bool checkingPrinter;
        private Printer checkedPrinter;
        private string printerResult = "";
        private bool printerFailed;
        /// <summary>Lista drukarek wybiera drukarkę naklejek (Menu, Drukarka naklejek), a nie cenówek.</summary>
        private bool choosingSticker;
        /// <summary>Okno naklejki jest otwarte: skany nie trafiają do Skanowania.</summary>
        private bool stickerOpen;

        private void SetUpPrinters()
        {
            printerList.Chosen += new EventHandler(OnPrinterChosen);
            sync.PrintersChanged += new EventHandler(OnSyncPrinters);
            Printers.Load();
        }

        private void OnPrinterMenu(object sender, EventArgs e)
        {
            if (mode == Mode.Pair || Entering || view == ask)
            {
                FocusInput();
                return;
            }
            input.Text = "";
            searched = "";
            mode = Mode.Printer;
            choosingSticker = false;
            quickChoosing = false;
            ShowPrinters();
        }

        /// <summary>Menu, Drukarka naklejek: ta sama lista drukarek sklepu, wybór drugiej drukarki do naklejek.</summary>
        private void OnStickerPrinterMenu(object sender, EventArgs e)
        {
            if (mode == Mode.Pair || Entering || view == ask)
            {
                FocusInput();
                return;
            }
            input.Text = "";
            searched = "";
            mode = Mode.Printer;
            choosingSticker = true;
            quickChoosing = false;
            ShowPrinters();
        }

        private void ShowPrinters()
        {
            shownPrinters = Printers.List;
            Printer chosen = choosingSticker ? Printers.StickerChosen : Printers.Chosen;
            string otherMac = choosingSticker ? Settings.PrinterMac : Settings.StickerPrinterMac;
            if (chosen != null && chosen.Unlisted)
            {
                shownPrinters.Insert(0, chosen);
            }
            if (shownPrinters.Count == 0)
            {
                message.Show("Brak drukarek", "Dodaj drukarki w retilo: Kolektory, Urządzenia, Drukarki Bluetooth. "
                    + "Kolektor pobierze listę, gdy będzie miał sieć.\n\nMożesz też zeskanować kod z adresem z wydruku "
                    + "konfiguracji drukarki.", false);
                ShowView(message);
                return;
            }
            string[] titles = new string[shownPrinters.Count];
            string[] notes = new string[shownPrinters.Count];
            int selected = 0;
            for (int i = 0; i < shownPrinters.Count; i++)
            {
                Printer printer = shownPrinters[i];
                bool isChosen = chosen != null && chosen.Mac == printer.Mac;
                titles[i] = printer.Name + (isChosen ? "  (wybrana)"
                    : printer.Mac == otherMac ? choosingSticker ? "  (cenówki)" : "  (naklejki)" : "");
                notes[i] = BluetoothLink.Bar(printer.Mac) + (printer.Model.Length > 0 ? "  " + printer.Model : "");
                if (isChosen)
                {
                    selected = i;
                }
            }
            printerList.Show(titles, notes);
            printerList.Select(selected);
            ShowView(printerList);
        }

        private void OnPrinterChosen(object sender, EventArgs e)
        {
            ChoosePrinter(printerList.Selected);
        }

        private void ChoosePrinter(int index)
        {
            if (index >= 0 && index < shownPrinters.Count)
            {
                CheckPrinter(shownPrinters[index]);
            }
        }

        /// <summary>Skan na ekranie drukarek: adres z kodu (QR z wydruku drukarki, naklejka) wybiera drukarkę.</summary>
        private void OnPrinterScanned(string code)
        {
            if (checkingPrinter)
            {
                return;
            }
            string mac = Printers.MacIn(code);
            if (mac.Length == 0)
            {
                Native.ErrorBeep();
                message.Show("To nie jest adres drukarki", "Zeskanuj kod z adresem Bluetooth z wydruku konfiguracji "
                    + "drukarki albo wybierz drukarkę z listy.", true);
                ShowView(message);
                return;
            }
            Printer printer = Printers.Find(mac);
            if (printer == null)
            {
                printer = new Printer();
                printer.Mac = mac;
                printer.Name = "Drukarka spoza listy";
                printer.Unlisted = true;
            }
            CheckPrinter(printer);
        }

        private void CheckPrinter(Printer printer)
        {
            if (checkingPrinter)
            {
                return;
            }
            checkingPrinter = true;
            checkedPrinter = printer;
            choosingCalibration = false;
            message.Show("Łączę z: " + printer.Name, BluetoothLink.Bar(printer.Mac)
                + "\n\nDrukarka musi być włączona i stać blisko. Pierwsze połączenie trwa do kilkunastu sekund.", false);
            ShowView(message);
            Thread thread = new Thread(new ThreadStart(RunPrinterCheck));
            thread.IsBackground = true;
            thread.Start();
        }

        private void RunPrinterCheck()
        {
            Printer printer = checkedPrinter;
            try
            {
                printerResult = Printers.Check(printer);
                printerFailed = false;
            }
            catch (BluetoothException error)
            {
                printerResult = error.Message;
                printerFailed = true;
            }
            catch (Exception error)
            {
                Log.Write("Drukarka " + BluetoothLink.Bar(printer.Mac) + ": " + error);
                printerResult = "Nie udało się połączyć z drukarką: " + error.Message;
                printerFailed = true;
            }
            OnUi(new EventHandler(OnPrinterChecked));
        }

        private void OnPrinterChecked(object sender, EventArgs e)
        {
            checkingPrinter = false;
            Printer printer = checkedPrinter;
            if (printerFailed)
            {
                Native.ErrorBeep();
                message.Show("Brak połączenia: " + printer.Name, printerResult
                    + "\n\nEnter: spróbuj jeszcze raz, Esc: lista drukarek.", true);
            }
            else if (printer.Mac == (choosingSticker ? Settings.PrinterMac : Settings.StickerPrinterMac))
            {
                // Naklejka ustawia drukarkę na etykiety z przerwą i Windows-1250, a cenówka na czarny znacznik i UTF-8:
                // jedna drukarka do obu psułaby drugi wydruk.
                Native.ErrorBeep();
                message.Show("To drukarka " + (choosingSticker ? "cenówek" : "naklejek"), printer.Name
                    + " drukuje już " + (choosingSticker ? "cenówki" : "naklejki z przeceną")
                    + ". Wybierz drugą drukarkę (na inne etykiety).\n\nEsc: lista drukarek.", true);
            }
            else if (choosingSticker)
            {
                Settings.ChooseStickerPrinter(printer.Mac, printer.Name);
                message.Show("Drukarka naklejek: " + printer.Name, printerResult
                    + (printer.Unlisted ? "\n\nDrukarki nie ma na liście sklepu: dodaj ją w retilo." : "")
                    + "\n\nNaklejki z przeceną: karta artykułu w Skanowaniu, „Naklejka” w stopce."
                    + "\nEnter: naklejka testowa, Esc: lista drukarek.", false);
            }
            else
            {
                Settings.ChoosePrinter(printer.Mac, printer.Name);
                message.Show("Wybrana drukarka: " + printer.Name, printerResult
                    + (printer.Unlisted ? "\n\nDrukarki nie ma na liście sklepu: dodaj ją w retilo." : "")
                    + PrinterHelp(), false);
            }
            bool chosenOk = !printerFailed && printer.Mac == (choosingSticker ? Settings.StickerPrinterMac : Settings.PrinterMac);
            if (quickChoosing && chosenOk && mode == Mode.Printer)
            {
                // Wybór z Druku cenówek: od razu z powrotem do skanowania.
                Native.Beep();
                BackToQuickPrint();
                return;
            }
            if (mode == Mode.Printer)
            {
                ShowView(message);
            }
        }

        // ---- cenówki ----

        private volatile bool printing;
        private PriceLabel printedLabel;
        private Printer printedOn;
        private bool printedFromCard;

        /// <summary>„Drukuj” na karcie artykułu (lewy dolny róg albo Menu): cenówka pokazanego artykułu.</summary>
        private void OnPrintShown(object sender, EventArgs e)
        {
            if (mode != Mode.Scan || view != card || shownArticle == null)
            {
                Dialog.Info("Otwórz artykuł w Skanowaniu i wtedy wydrukuj jego cenówkę.", "Cenówka");
                FocusInput();
                return;
            }
            // Zeskanowany kod decyduje o nazwie, cenie i kaucji: puszka z czteropaka ma swoje.
            PriceLabel label = PriceLabel.Of(shownArticle, shownMatch);
            if (label == null)
            {
                Native.ErrorBeep();
                Dialog.Info("Artykuł nie ma ceny sprzedaży.", "Cenówka");
                FocusInput();
                return;
            }
            Printer printer = Printers.Chosen;
            if (printer == null)
            {
                // Bez wybranej drukarki od razu propozycja wyboru (w 1.11.1-1.11.2 samo okno komunikatu wywalało program).
                Native.ErrorBeep();
                if (Dialog.Ask("Cenówka", "Nie wybrano drukarki cenówek. Wybrać ją teraz?", "Wybierz", "Nie teraz", true))
                {
                    OnPrinterMenu(this, EventArgs.Empty);
                    return;
                }
                FocusInput();
                return;
            }
            // Na małych cenówkach promocji nie drukujemy (idzie cena zwykła), więc przy promocji pytamy, czy na pewno.
            DateTime today = DateTime.Today;
            if (shownArticle.PromotionOn(today))
            {
                Native.Beep();
                bool print = Dialog.Ask("Artykuł w promocji", shownArticle.Name + "\r\nPromocja "
                    + Theme.Money(shownArticle.PromoPrice) + " do " + Theme.Day(shownArticle.PromoTo)
                    + ".\r\n\r\nCenówka będzie z ceną zwykłą " + Theme.Money(label.Price.ToString(System.Globalization.CultureInfo.InvariantCulture))
                    + ". Na pewno drukować?", "Drukuj", "Nie drukuj", false);
                if (!print)
                {
                    FocusInput();
                    return;
                }
            }
            StartPrint(printer, label, true);
        }

        // ---- druk cenówek (skan = od razu cenówka) ----

        /// <summary>Cenówki zeskanowane w trakcie drukowania poprzedniej; drukują się po kolei.</summary>
        private readonly Queue<object> quickQueue = new Queue<object>();
        private const int QuickQueueLimit = 30;
        private bool printedQuick;
        /// <summary>W Druku cenówek: skan otwiera naklejkę z przeceną zamiast drukować cenówkę.</summary>
        private bool quickStickers;
        /// <summary>Lista drukarek otwarta z Druku cenówek: wybór (albo Esc) wraca do skanowania.</summary>
        private bool quickChoosing;
        /// <summary>Zapamiętane ustawienia naklejki: skan w trybie naklejek drukuje od razu, bez okna.</summary>
        private StickerPreset stickerPreset;
        /// <summary>Ostatnio zapomniane ustawienia, do „Przywróć” w stopce.</summary>
        private StickerPreset forgottenPreset;
        private bool presetLoaded;
        /// <summary>Ustawienia z okna naklejki po ostatnim OpenSticker (zaznaczone „Zapamiętaj”).</summary>
        private StickerPreset rememberedPreset;
        private string quickTitle = "";
        private string quickText = "";
        private bool quickBad;

        /// <summary>
        /// „4 Druk cenówek” na ekranie głównym: tylko skanowanie, każdy skan od razu drukuje cenówkę. „5 Druk naklejek”
        /// (<paramref name="stickers"/>) to ten sam tryb od razu z naklejkami i listą drukarek naklejek.
        /// </summary>
        private void OpenQuickPrint(bool stickers)
        {
            input.Text = "";
            searched = "";
            openedFromList = false;
            mode = Mode.QuickPrint;
            quickStickers = stickers;
            quickTitle = "";
            if (!presetLoaded)
            {
                presetLoaded = true;
                stickerPreset = StickerPreset.Load();
            }
            // Po wejściu od razu wybór drukarki (wybrana jest zaznaczona; Esc zostawia ją bez zmian).
            ChooseQuickPrinter();
        }

        /// <summary>Lista drukarek cenówek albo naklejek, zależnie od przełącznika; wybór wraca do skanowania.</summary>
        private void ChooseQuickPrinter()
        {
            input.Text = "";
            searched = "";
            mode = Mode.Printer;
            choosingSticker = quickStickers;
            quickChoosing = true;
            ShowPrinters();
        }

        private void BackToQuickPrint()
        {
            quickChoosing = false;
            mode = Mode.QuickPrint;
            input.Text = "";
            searched = "";
            ShowQuickPrintStart();
        }

        /// <summary>Przełącznik w stopce: cenówki albo naklejki; bez drukarki tego rodzaju od razu jej wybór.</summary>
        private void ToggleQuickStickers()
        {
            quickStickers = !quickStickers;
            quickTitle = "";
            if ((quickStickers ? Printers.StickerChosen : Printers.Chosen) == null)
            {
                ChooseQuickPrinter();
                return;
            }
            ShowQuickPrintStart();
        }

        private void ShowQuickPrintStart()
        {
            openedFromList = false;
            Printer printer = quickStickers ? Printers.StickerChosen : Printers.Chosen;
            if (catalog == null)
            {
                message.Show("Brak danych na kolektorze", "Postaw kolektor na podstawce albo podejdź do Wi-Fi. Dane sklepu "
                    + Settings.StoreNumber + " pobiorą się same.", true);
            }
            else if (printer == null)
            {
                message.Show(quickStickers ? "Nie wybrano drukarki naklejek" : "Nie wybrano drukarki cenówek",
                    "Dotknij „Drukarka” w stopce i wybierz drukarkę.", true);
            }
            else if (quickStickers && quickTitle.Length == 0 && stickerPreset != null)
            {
                message.Show("Zeskanuj artykuł", "Naklejka drukuje się od razu na " + printer.Name + ":\n"
                    + stickerPreset.Describe() + ".\nKosz w stopce: zapomnij ustawienia.", false);
            }
            else if (quickStickers && quickTitle.Length == 0)
            {
                message.Show("Zeskanuj artykuł", "Otworzy się naklejka z przeceną: wpisz nową cenę, Enter drukuje na "
                    + printer.Name + ".\n„Cenówki” w stopce: z powrotem cenówki.", false);
            }
            else if (quickTitle.Length > 0)
            {
                message.Show(quickTitle, quickText, quickBad);
            }
            else
            {
                message.Show("Zeskanuj artykuł", "Cenówka wydrukuje się od razu na " + printer.Name
                    + ".\nArtykuł w promocji dostaje cenę katalogową (bez promocji)."
                    + "\n„Naklejki” w stopce: naklejki z przeceną.", false);
            }
            ShowView(message);
        }

        /// <summary>
        /// Skan w Druku cenówek: cenówka bez pytań, także przy promocji (PriceLabel.Of bierze cenę katalogową).
        /// Skan w trakcie druku czeka w kolejce.
        /// </summary>
        private void QuickPrint(Article article, Match match)
        {
            if (quickStickers && stickerPreset != null)
            {
                QuickSticker(article, match);
                return;
            }
            if (quickStickers)
            {
                if (OpenSticker(article, match, true))
                {
                    if (rememberedPreset != null)
                    {
                        stickerPreset = rememberedPreset;
                        forgottenPreset = null;
                        StickerPreset.Save(stickerPreset);
                        quickTitle = "Zapamiętano ustawienia naklejki";
                        quickText = stickerPreset.Describe() + ".\nKolejne naklejki: tylko skan. Kosz w stopce: zapomnij.";
                    }
                    else
                    {
                        quickTitle = "Naklejka: " + article.Name;
                        quickText = "Zeskanuj kolejny artykuł.";
                    }
                    quickBad = false;
                }
                ShowQuickPrintStart();
                UpdateBars();
                return;
            }
            PriceLabel label = PriceLabel.Of(article, match);
            if (label == null)
            {
                Native.ErrorBeep();
                ShowQuickResult("Bez ceny sprzedaży", article.Name + "\nCenówka nie została wydrukowana.", true);
                return;
            }
            Printer printer = Printers.Chosen;
            if (printer == null)
            {
                Native.ErrorBeep();
                ShowQuickResult("Nie wybrano drukarki cenówek", "Dotknij „Drukarka” w stopce i wybierz drukarkę.", true);
                return;
            }
            string price = Theme.Money(label.Price.ToString(System.Globalization.CultureInfo.InvariantCulture));
            DateTime today = DateTime.Today;
            string promo = article.PromotionOn(today)
                ? "\nW promocji " + Theme.Money(article.PromoPrice) + " do " + Theme.Day(article.PromoTo)
                    + ": na cenówce cena katalogowa."
                : "";
            if (printing || checkingPrinter)
            {
                if (quickQueue.Count >= QuickQueueLimit)
                {
                    Native.ErrorBeep();
                    ShowQuickResult("Kolejka pełna", "Poczekaj, aż wydrukują się poprzednie cenówki.", true);
                    return;
                }
                quickQueue.Enqueue(label);
                ShowQuickResult("W kolejce: " + label.Name, price + promo, false);
                return;
            }
            ShowQuickResult("Drukuję: " + label.Name, price + promo, false);
            printedQuick = true;
            StartPrint(printer, label, true);
        }

        /// <summary>Skan w trybie naklejek z zapamiętanymi ustawieniami: naklejka od razu, w trakcie druku do kolejki.</summary>
        private void QuickSticker(Article article, Match match)
        {
            Sticker sticker = Sticker.Of(article, match);
            if (sticker == null)
            {
                Native.ErrorBeep();
                ShowQuickResult("Bez ceny sprzedaży", article.Name + "\nNaklejka nie została wydrukowana.", true);
                return;
            }
            string problem = stickerPreset.Apply(sticker);
            if (problem.Length > 0)
            {
                Native.ErrorBeep();
                ShowQuickResult("Nie wydrukowano: " + sticker.Name, problem, true);
                return;
            }
            Printer printer = Printers.StickerChosen;
            if (printer == null)
            {
                Native.ErrorBeep();
                ShowQuickResult("Nie wybrano drukarki naklejek", "Dotknij „Drukarka” w stopce i wybierz drukarkę.", true);
                return;
            }
            string text = (sticker.WithoutMarkdown ? Sticker.Money(sticker.OldPrice)
                : Sticker.Money(sticker.OldPrice) + " → " + Sticker.Money(sticker.NewPrice) + " (taniej o "
                    + stickerPreset.Percent + "%)")
                + (sticker.PurchaseNote.Length > 0 ? "\n" + sticker.PurchaseNote : "");
            bool loss = !sticker.WithoutMarkdown && sticker.PurchasePrice > 0 && sticker.NewPrice < sticker.PurchasePrice;
            if (loss)
            {
                text += "\nUwaga: cena po przecenie poniżej zakupu.";
            }
            if (printing || checkingPrinter)
            {
                if (quickQueue.Count >= QuickQueueLimit)
                {
                    Native.ErrorBeep();
                    ShowQuickResult("Kolejka pełna", "Poczekaj, aż wydrukują się poprzednie naklejki.", true);
                    return;
                }
                quickQueue.Enqueue(sticker);
                ShowQuickResult("W kolejce: " + sticker.Name, text, loss);
                UpdateBars();
                return;
            }
            ShowQuickResult("Drukuję: " + sticker.Name, text, loss);
            StartQuickSticker(printer, sticker);
        }

        private Sticker quickSticker;

        private void StartQuickSticker(Printer printer, Sticker sticker)
        {
            printing = true;
            printedQuick = true;
            printedOn = printer;
            quickSticker = sticker;
            Cursor.Current = Cursors.WaitCursor;
            Thread thread = new Thread(new ThreadStart(RunQuickSticker));
            thread.IsBackground = true;
            thread.Start();
        }

        private void RunQuickSticker()
        {
            Sticker sticker = quickSticker;
            try
            {
                printerResult = Printers.PrintSticker(printedOn, Cp1250.Encode(StickerZpl.Build(sticker)), sticker.Code);
                printerFailed = false;
            }
            catch (BluetoothException error)
            {
                printerResult = error.Message;
                printerFailed = true;
            }
            catch (Exception error)
            {
                Log.Write("Naklejka na " + BluetoothLink.Bar(printedOn.Mac) + ": " + error);
                printerResult = "Nie udało się wydrukować: " + error.Message;
                printerFailed = true;
            }
            OnUi(new EventHandler(OnQuickStickerPrinted));
        }

        private void OnQuickStickerPrinted(object sender, EventArgs e)
        {
            printing = false;
            Cursor.Current = Cursors.Default;
            OnQuickPrinted();
        }

        /// <summary>Kosz w stopce: zapomina ustawienia naklejki; potem ta sama ikona je przywraca.</summary>
        private void ToggleStickerPreset()
        {
            if (stickerPreset != null)
            {
                forgottenPreset = stickerPreset;
                stickerPreset = null;
                StickerPreset.Save(null);
                quickTitle = "Zapomniano ustawienia naklejki";
                quickText = "Kolejny skan otworzy okno naklejki.\nStrzałka w stopce: przywróć.";
            }
            else if (forgottenPreset != null)
            {
                stickerPreset = forgottenPreset;
                forgottenPreset = null;
                StickerPreset.Save(stickerPreset);
                quickTitle = "";
            }
            quickBad = false;
            ShowQuickPrintStart();
            UpdateBars();
        }

        private void ShowQuickResult(string title, string text, bool bad)
        {
            quickTitle = title;
            quickText = text;
            quickBad = bad;
            if (mode == Mode.QuickPrint)
            {
                message.Show(title, text, bad);
                ShowView(message);
            }
        }

        /// <summary>Po cenówce z Druku cenówek: następna z kolejki albo wynik; błąd czyści kolejkę.</summary>
        private void OnQuickPrinted()
        {
            printedQuick = false;
            if (printerFailed)
            {
                int dropped = quickQueue.Count;
                quickQueue.Clear();
                Native.ErrorBeep();
                ShowQuickResult("Nie wydrukowano", printerResult
                    + (dropped > 0 ? "\nPominięto cenówki z kolejki: " + dropped + "." : ""), true);
                FocusInput();
                return;
            }
            Native.Beep();
            if (quickQueue.Count > 0)
            {
                object next = quickQueue.Dequeue();
                Sticker nextSticker = next as Sticker;
                Printer printer = nextSticker != null ? Printers.StickerChosen : Printers.Chosen;
                if (printer != null)
                {
                    if (nextSticker != null)
                    {
                        StartQuickSticker(printer, nextSticker);
                    }
                    else
                    {
                        printedQuick = true;
                        StartPrint(printer, (PriceLabel)next, true);
                    }
                    UpdateBars();
                    return;
                }
                quickQueue.Clear();
            }
            if (quickTitle.StartsWith("Drukuję: ") || quickTitle.StartsWith("W kolejce: "))
            {
                int colon = quickTitle.IndexOf(": ");
                ShowQuickResult("Wydrukowano: " + quickTitle.Substring(colon + 2), quickText, false);
            }
            UpdateBars();
            FocusInput();
        }

        // ---- naklejki z przeceną ----

        /// <summary>„Naklejka” na karcie artykułu (stopka albo Menu): okno przeceny, druk na drukarce naklejek.</summary>
        private void OnStickerShown(object sender, EventArgs e)
        {
            if (mode != Mode.Scan || view != card || shownArticle == null)
            {
                Dialog.Info("Otwórz artykuł w Skanowaniu i wtedy wydrukuj jego naklejkę.", "Naklejka");
                FocusInput();
                return;
            }
            OpenSticker(shownArticle, shownMatch, false);
        }

        /// <summary>
        /// Okno naklejki z przeceną dla artykułu (karta w Skanowaniu albo skan w Druku cenówek, tam z „Zapamiętaj”:
        /// zaznaczone ustawienia trafiają do rememberedPreset).
        /// </summary>
        private bool OpenSticker(Article article, Match match, bool offerRemember)
        {
            rememberedPreset = null;
            Sticker sticker = Sticker.Of(article, match);
            if (sticker == null)
            {
                Native.ErrorBeep();
                Dialog.Info("Artykuł nie ma ceny sprzedaży.", "Naklejka");
                FocusInput();
                return false;
            }
            Printer printer = Printers.StickerChosen;
            if (printer == null)
            {
                Native.ErrorBeep();
                Dialog.Info("Najpierw wybierz drukarkę naklejek: Menu, Drukarka naklejek.", "Naklejka");
                FocusInput();
                return false;
            }
            stickerOpen = true;
            try
            {
                using (StickerForm form = new StickerForm(sticker, printer, offerRemember))
                {
                    form.ShowDialog();
                    rememberedPreset = form.Preset;
                }
            }
            finally
            {
                stickerOpen = false;
                scanner.Active = true;
                FocusInput();
            }
            return true;
        }

        /// <summary>Naklejka testowa (Enter po wyborze drukarki naklejek).</summary>
        private void StartStickerTest(Printer printer)
        {
            if (printing || checkingPrinter)
            {
                return;
            }
            printing = true;
            printedOn = printer;
            message.Show("Drukuję naklejkę testową", printer.Name + "\n" + BluetoothLink.Bar(printer.Mac), false);
            ShowView(message);
            Thread thread = new Thread(new ThreadStart(RunStickerTest));
            thread.IsBackground = true;
            thread.Start();
        }

        private void RunStickerTest()
        {
            Sticker sample = Sticker.Sample();
            try
            {
                printerResult = Printers.PrintSticker(printedOn, Cp1250.Encode(StickerZpl.Build(sample)), sample.Code);
                printerFailed = false;
            }
            catch (BluetoothException error)
            {
                printerResult = error.Message;
                printerFailed = true;
            }
            catch (Exception error)
            {
                Log.Write("Naklejka testowa na " + BluetoothLink.Bar(printedOn.Mac) + ": " + error);
                printerResult = "Nie udało się wydrukować: " + error.Message;
                printerFailed = true;
            }
            OnUi(new EventHandler(OnStickerTested));
        }

        private void OnStickerTested(object sender, EventArgs e)
        {
            printing = false;
            checkedPrinter = printedOn;
            if (printerFailed)
            {
                Native.ErrorBeep();
            }
            message.Show(printerFailed ? "Nie wydrukowano" : "Naklejka testowa", printerResult
                + "\n\nEnter: jeszcze raz, Esc: lista drukarek.", printerFailed);
            printerFailed = false;
            if (mode == Mode.Printer)
            {
                ShowView(message);
            }
        }

        private void StartPrint(Printer printer, PriceLabel label, bool fromCard)
        {
            if (printing || checkingPrinter)
            {
                return;
            }
            printing = true;
            printedLabel = label;
            printedOn = printer;
            printedFromCard = fromCard;
            Cursor.Current = Cursors.WaitCursor;
            if (!fromCard)
            {
                message.Show("Drukuję cenówkę testową", printer.Name + "\n" + BluetoothLink.Bar(printer.Mac), false);
                ShowView(message);
            }
            Thread thread = new Thread(new ThreadStart(RunPrint));
            thread.IsBackground = true;
            thread.Start();
        }

        private void RunPrint()
        {
            try
            {
                printerResult = Printers.Print(printedOn, printedLabel);
                printerFailed = false;
            }
            catch (BluetoothException error)
            {
                printerResult = error.Message;
                printerFailed = true;
            }
            catch (Exception error)
            {
                Log.Write("Cenówka na " + BluetoothLink.Bar(printedOn.Mac) + ": " + error);
                printerResult = "Nie udało się wydrukować: " + error.Message;
                printerFailed = true;
            }
            OnUi(new EventHandler(OnPrinted));
        }

        private void OnPrinted(object sender, EventArgs e)
        {
            printing = false;
            Cursor.Current = Cursors.Default;
            if (printedQuick)
            {
                OnQuickPrinted();
                return;
            }
            if (printedFromCard)
            {
                if (printerFailed)
                {
                    Native.ErrorBeep();
                    Dialog.Info(printerResult, "Cenówka");
                }
                else
                {
                    Native.Beep();
                }
                FocusInput();
                return;
            }
            checkedPrinter = printedOn;
            if (printerFailed)
            {
                Native.ErrorBeep();
            }
            choosingCalibration = false;
            message.Show(printerFailed ? "Nie wydrukowano" : "Cenówka testowa", printerResult + PrinterHelp(),
                printerFailed);
            printerFailed = false;
            if (mode == Mode.Printer)
            {
                ShowView(message);
            }
        }

        // ---- kalibracja ----

        private bool calibrateMark;
        /// <summary>Na ekranie jest pytanie o rodzaj etykiet: 1 i 2 wybierają czujnik, a nie przesuwają cenówki.</summary>
        private bool choosingCalibration;

        /// <summary>Najdalsze przesunięcie w mm w każdą stronę (^LT drukarki przyjmuje do 120 punktów).</summary>
        private const decimal MaxShiftMm = 10m;

        /// <summary>Wskazówki pod wynikiem: położenie cenówki zapisane w drukarce i klawisze.</summary>
        private string PrinterHelp()
        {
            Printer printer = checkedPrinter;
            string where = printer == null || !printer.OffsetsRead ? "Położenie cenówki: nieznane (połącz z drukarką)"
                : "Położenie cenówki" + (printer.OffsetsChanged ? " (zapisze się w drukarce przy Enter)" : " w drukarce")
                    + ": " + ShiftText(printer.Shift, printer.Dpi, "w lewo", "w prawo") + ", "
                    + ShiftText(-printer.Top, printer.Dpi, "w górę", "w dół");
            return "\n\n" + where
                + "\n4 / 6: w lewo / w prawo, 8 / 2: w górę / w dół (o 0,5 mm), 5: domyślne (3 mm w lewo i w górę)"
                + "\nEnter: cenówka testowa, 0: kalibracja, 9: test ceny, Esc: lista drukarek.";
        }

        private static string ShiftText(int dots, int dpi, string minus, string plus)
        {
            if (dots == 0)
            {
                return "0 mm";
            }
            decimal mm = decimal.Round(Math.Abs(dots) * 25.4m / dpi, 1);
            return mm.ToString("0.#", System.Globalization.CultureInfo.InvariantCulture).Replace('.', ',') + " mm "
                + (dots < 0 ? minus : plus);
        }

        /// <summary>
        /// Klawisze 4, 6, 8, 2 przesuwają cenówkę o 0,5 mm, 5 zeruje przesunięcie. Zmiana trafia do drukarki z najbliższą
        /// cenówką testową (Enter), więc drukarka pamięta ją dla każdego kolektora.
        /// </summary>
        private void ShiftLabel(char key)
        {
            Printer printer = checkedPrinter;
            if (!printer.OffsetsRead)
            {
                Native.ErrorBeep();
                message.Show("Położenie cenówki", "Najpierw połącz się z drukarką, żeby odczytać jej ustawienia."
                    + PrinterHelp(), true);
                ShowView(message);
                return;
            }
            int step = Math.Max(1, (int)decimal.Round(0.5m * printer.Dpi / 25.4m, 0));
            int max = (int)decimal.Round(MaxShiftMm * printer.Dpi / 25.4m, 0);
            switch (key)
            {
                // Cenówka jest obrócona o 180° (^POI), więc ^LS i ^LT działają na niej odwrotnie: ujemne ^LS przesuwa
                // ją w lewo, dodatnie ^LT w górę (sprawdzone na QLn).
                case '4':
                    printer.Shift -= step;
                    break;
                case '6':
                    printer.Shift += step;
                    break;
                case '8':
                    printer.Top += step;
                    break;
                case '2':
                    printer.Top -= step;
                    break;
                default:
                    Printers.DefaultOffsets(printer);
                    break;
            }
            printer.Shift = Math.Max(-max, Math.Min(max, printer.Shift));
            printer.Top = Math.Max(-max, Math.Min(max, printer.Top));
            printer.OffsetsChanged = true;
            message.Show("Położenie cenówki", "Enter wydrukuje cenówkę testową i zapisze położenie w drukarce."
                + PrinterHelp(), false);
            ShowView(message);
        }

        private void OnCalibrateMenu(object sender, EventArgs e)
        {
            Printer printer = Printers.Chosen;
            if (printer == null || mode == Mode.Pair || Entering || view == ask)
            {
                Dialog.Info("Najpierw wybierz drukarkę: Menu, Drukarka.", "Kalibracja");
                FocusInput();
                return;
            }
            input.Text = "";
            searched = "";
            mode = Mode.Printer;
            choosingSticker = false;
            checkedPrinter = printer;
            printerFailed = false;
            choosingCalibration = true;
            message.Show("Kalibracja: " + printer.Name, CalibrateChoice, false);
            ShowView(message);
        }

        private const string CalibrateChoice = "Jakie etykiety są w drukarce?\n\n1: z przerwą między etykietami "
            + "(prześwit na podkładzie)\n2: z czarnym paskiem na spodzie rolki\n\nEsc: lista drukarek.";

        private void StartCalibrate(Printer printer, bool blackMark)
        {
            if (printing || checkingPrinter)
            {
                return;
            }
            printing = true;
            printedOn = printer;
            calibrateMark = blackMark;
            message.Show("Kalibruję drukarkę", printer.Name + (blackMark ? "\nCzujnik: czarny znacznik" : "\nCzujnik: przerwa")
                + "\n\nDrukarka przesunie kilka pustych etykiet, żeby je zmierzyć.", false);
            ShowView(message);
            Thread thread = new Thread(new ThreadStart(RunCalibrate));
            thread.IsBackground = true;
            thread.Start();
        }

        private void RunCalibrate()
        {
            try
            {
                printerResult = Printers.Calibrate(printedOn, calibrateMark);
                printerFailed = false;
            }
            catch (BluetoothException error)
            {
                printerResult = error.Message;
                printerFailed = true;
            }
            catch (Exception error)
            {
                Log.Write("Kalibracja " + BluetoothLink.Bar(printedOn.Mac) + ": " + error);
                printerResult = "Nie udało się skalibrować: " + error.Message;
                printerFailed = true;
            }
            OnUi(new EventHandler(OnCalibrated));
        }

        private void OnCalibrated(object sender, EventArgs e)
        {
            printing = false;
            checkedPrinter = printedOn;
            if (printerFailed)
            {
                Native.ErrorBeep();
            }
            choosingCalibration = false;
            message.Show(printerFailed ? "Nie skalibrowano" : "Skalibrowano", printerResult + PrinterHelp(),
                printerFailed);
            printerFailed = false;
            if (mode == Mode.Printer)
            {
                ShowView(message);
            }
        }

        /// <summary>Test ceny (klawisz 9): dwie cenówki próbne z krótką i długą ceną.</summary>
        private void StartPriceTest(Printer printer)
        {
            if (printing || checkingPrinter)
            {
                return;
            }
            printing = true;
            printedOn = printer;
            message.Show("Test ceny", printer.Name + "\n\nWysyłam czcionkę ceny jak eMEA i drukuję etykietę testową oraz dwie cenówki próbne.", false);
            ShowView(message);
            Thread thread = new Thread(new ThreadStart(RunPriceTest));
            thread.IsBackground = true;
            thread.Start();
        }

        private void RunPriceTest()
        {
            try
            {
                printerResult = Printers.PriceTest(printedOn);
                printerFailed = false;
            }
            catch (BluetoothException error)
            {
                printerResult = error.Message;
                printerFailed = true;
            }
            catch (Exception error)
            {
                Log.Write("Test ceny " + BluetoothLink.Bar(printedOn.Mac) + ": " + error);
                printerResult = "Nie udało się: " + error.Message;
                printerFailed = true;
            }
            OnUi(new EventHandler(OnPriceTested));
        }

        private void OnPriceTested(object sender, EventArgs e)
        {
            printing = false;
            checkedPrinter = printedOn;
            if (printerFailed)
            {
                Native.ErrorBeep();
            }
            message.Show(printerFailed ? "Test ceny nieudany" : "Test ceny", printerResult, printerFailed);
            printerFailed = false;
            if (mode == Mode.Printer)
            {
                ShowView(message);
            }
        }

        private void OnSyncPrinters(object sender, EventArgs e)
        {
            OnUi(new EventHandler(OnPrintersChanged));
        }

        private void OnPrintersChanged(object sender, EventArgs e)
        {
            if (mode == Mode.Printer && view == printerList)
            {
                ShowPrinters();
            }
        }

        /// <summary>Klawisze na ekranie drukarek; prawda, gdy obsłużone.</summary>
        private bool PrinterKeyPress(KeyPressEventArgs e, bool enter)
        {
            if (mode != Mode.Printer)
            {
                return false;
            }
            e.Handled = true;
            if (checkingPrinter || printing)
            {
                return true;
            }
            if (view == printerList)
            {
                if (enter)
                {
                    ChoosePrinter(printerList.Selected);
                }
                else if (e.KeyChar >= '1' && e.KeyChar <= '9')
                {
                    ChoosePrinter(e.KeyChar - '1');
                }
            }
            else if (enter && printerFailed && checkedPrinter != null && view == message)
            {
                CheckPrinter(checkedPrinter);
            }
            else if (choosingSticker)
            {
                // Na drukarce naklejek nie ma kalibracji ani przesunięć cenówki: Enter drukuje naklejkę testową.
                if (enter && view == message && checkedPrinter != null && Settings.StickerPrinterMac == checkedPrinter.Mac)
                {
                    StartStickerTest(checkedPrinter);
                }
                else if (enter)
                {
                    ShowPrinters();
                }
            }
            else if (e.KeyChar == '0' && view == message && checkedPrinter != null
                && Settings.PrinterMac == checkedPrinter.Mac)
            {
                choosingCalibration = true;
                message.Show("Kalibracja: " + checkedPrinter.Name, CalibrateChoice, false);
                ShowView(message);
            }
            else if (choosingCalibration && (e.KeyChar == '1' || e.KeyChar == '2') && view == message
                && checkedPrinter != null && Settings.PrinterMac == checkedPrinter.Mac)
            {
                choosingCalibration = false;
                StartCalibrate(checkedPrinter, e.KeyChar == '2');
            }
            else if (!choosingCalibration && e.KeyChar == '9' && view == message && checkedPrinter != null
                && Settings.PrinterMac == checkedPrinter.Mac)
            {
                StartPriceTest(checkedPrinter);
            }
            else if (!choosingCalibration && "24568".IndexOf(e.KeyChar) >= 0 && view == message
                && checkedPrinter != null && Settings.PrinterMac == checkedPrinter.Mac)
            {
                ShiftLabel(e.KeyChar);
            }
            else if (enter && view == message && checkedPrinter != null && Settings.PrinterMac == checkedPrinter.Mac)
            {
                StartPrint(checkedPrinter, PriceLabel.Sample(), false);
            }
            else if (enter)
            {
                ShowPrinters();
            }
            return true;
        }

        /// <summary>Esc na ekranie drukarek: z wyniku do listy, z listy na ekran główny.</summary>
        private bool BackInPrinters()
        {
            if (mode != Mode.Printer)
            {
                return false;
            }
            if (checkingPrinter || printing)
            {
                return true;
            }
            if (quickChoosing && (view == printerList || shownPrinters.Count == 0))
            {
                BackToQuickPrint();
            }
            else if (view == printerList || shownPrinters.Count == 0)
            {
                GoHome();
            }
            else
            {
                ShowPrinters();
            }
            return true;
        }
    }
}
