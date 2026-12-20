using System.Linq;

namespace Intermanage.AutoJob;

/// <summary>
/// WEBTILLS: wysłanie cen na kasy (Sprzed. → Połączenie z kasami → Wysyłanie do Kas → Zatwierdź na dole). Po wysłaniu
/// Mercalys wraca do menu (strony ve-e001 już nie ma); „Żaden plik nie został wysłany na kasy” (DialogAlert) też kończy
/// makro bez błędu. Komunikat o blokadzie („… w trakcie przetwarzania przez użytkownika …”) przy wejściu albo po
/// Zatwierdź: minuta przerwy i od nowa, najwyżej <see cref="MercalysLockRetries"/> razy. Tryb TEST otwiera ekran
/// i wraca bez Zatwierdź. Po każdym innym końcu niż wysłanie (nic do wysłania, blokada, błąd) ekran zamyka Powrót
/// (<see cref="LeaveTills"/>): otwarty blokuje wysyłanie innym użytkownikom.
///
/// W nowym oknie ekran czasem zostaje po Zatwierdź, choć ceny poszły (10024, 20.12.2026: makro czekało 15 min i skończyło
/// się błędem). Wtedy Zatwierdź idzie jeszcze raz: zniknięcie ekranu albo „Żaden plik nie został wysłany na kasy” mówi, że
/// wszystko jest już wysłane. Samo pozostanie ekranu nie dowodzi niczego, więc bez tej odpowiedzi wynik to błąd.
/// </summary>
sealed partial class Player
{
    const string TillsTab = "mnTp_VENTE";
    const string TillsFolder = "mnTv_VENTE_LiaisonsEncaissement";
    const string TillsMenu = "mnTv_VENTE_ve-e001_EnvoiCaisses";
    const string TillsSend = "btnB6_Valider_LnkBouton";
    const string TillsBack = "btnB1_Retour_LnkBouton";
    const string TillsNothingSent = "plik nie zosta";
    /** Ekran po Zatwierdź znika dopiero po wysłaniu; tyle czekamy, aż zniknie na dobre. */
    const int TillsGoneMs = 3000;
    const int TillsLeaveMs = 30000;
    /** Powrót przeładowuje stronę; klik bez skutku ponawiamy dopiero po takiej przerwie. */
    const int TillsBackRetryMs = 5000;
    const int TillsMaxClicks = 3;
    /** Ekran wczytany od nowa po Zatwierdź i stojący tyle bez komunikatu: Mercalys skończył, pytamy jeszcze raz. */
    const int TillsReloadedMs = 5000;
    /** Ten sam, nieprzeładowany ekran: wysyłanie może jeszcze trwać (zwykle kilka sekund), więc dłużej. */
    const int TillsStuckMs = 180000;
    /** Komunikat, którego makro nie umie zamknąć (np. pytanie Tak / Nie): po tylu ms błąd z jego treścią. */
    const int TillsUnknownDialogMs = 10000;

    /// <summary>"" albo opis problemu; summary to jedna linia podsumowania makra.</summary>
    string WebTills(string title, bool send, int sendMs, out string summary)
    {
        summary = "";
        var lastLock = "";
        for (var attempt = 1; ; attempt++)
        {
            var problem = TillsOnce(title, send, sendMs, out var locked, out var left, out var result);
            var leaving = left ? "" : LeaveTills(title);
            if (!locked)
            {
                summary = result + leaving;
                return problem;
            }
            lastLock = result;
            if (attempt > MercalysLockRetries)
            {
                summary = "Wysyłanie do kas: zajęte przez innego użytkownika.\n";
                return "Wysyłanie do kas dalej przetwarza inny użytkownik (po " + MercalysLockRetries
                    + " próbach co minutę). Komunikat Mercalys: " + lastLock;
            }
            app.SetTip(App.Product + ": wysyłanie do kas zajęte, próba " + attempt + " z " + MercalysLockRetries);
            Pause(MercalysLockWaitMs);
        }
    }

    /// <summary>
    /// Wyjście z ekranu wysyłania: Powrót, aż Zatwierdź zniknie na dobre. "" albo ostrzeżenie do podsumowania (ceny są już
    /// załatwione, więc otwarty ekran nie jest błędem makra).
    /// </summary>
    string LeaveTills(string title)
    {
        var deadline = Tick + TillsLeaveMs;
        long goneSince = 0;
        long clickedAt = 0;
        while (Tick < deadline)
        {
            CloseMercalysLock(out _);
            if (WebWait(title, TillsSend, "", 0) != "")
            {
                if (goneSince == 0)
                    goneSince = Tick;
                else if (Tick - goneSince >= TillsGoneMs)
                    return "";
            }
            else
            {
                goneSince = 0;
                if ((clickedAt == 0 || Tick - clickedAt >= TillsBackRetryMs) && WebWait(title, TillsBack, "", 0) == "")
                {
                    WebClick(title, TillsBack, 1000);
                    clickedAt = Tick;
                }
            }
            Pause(300);
        }
        return "Wysyłanie do kas: ekran został otwarty, kliknij w nim Powrót.\n";
    }

    /// <summary>
    /// Jedno podejście. locked: komunikat o blokadzie zamknięty (result = jego treść), trzeba spróbować później. left:
    /// ekran wysyłania już zniknął (po wysłaniu).
    /// </summary>
    string TillsOnce(string title, bool send, int sendMs, out bool locked, out bool left, out string result)
    {
        left = false;
        locked = false;
        result = "";
        var problem = WebEnsure(title, TillsFolder, TillsTab);
        if (problem == "")
            problem = WebOpen(title, TillsFolder, TillsMenu, "");
        if (problem != "")
            return TillsLockOr(problem, out locked, out result);
        // Ekran wysyłania albo komunikat o blokadzie zamiast niego.
        var deadline = Tick + LabelsPageMs;
        while (true)
        {
            if (CloseMercalysLock(out result))
            {
                locked = true;
                return "";
            }
            if (WebWait(title, TillsSend, "", 0) == "")
                break;
            if (Tick >= deadline)
                return "Po kliknięciu „Wysyłanie do Kas” nie pojawił się ekran z Zatwierdź.";
            Pause(300);
        }
        if (!send)
        {
            result = "Wysyłanie do kas: ekran otwarty (test: bez Zatwierdź).\n";
            Pause(1000);
            return "";
        }
        Pause(1000);
        var clickedPage = TillsPage(title);
        problem = WebClick(title, TillsSend, 10000);
        if (problem != "")
            return TillsLockOr(problem, out locked, out result);
        deadline = Tick + sendMs;
        var clicks = 1;
        var clickedAt = Tick;
        var page = clickedPage;
        var pageSince = Tick;
        long goneSince = 0;
        long dialogSince = 0;
        while (true)
        {
            if (CloseMercalysLock(out result))
            {
                locked = true;
                return "";
            }
            if (CloseAlert(LabelsAnyDialog, TillsNothingSent, "Fermer", out var nothing) == "DIALOG")
            {
                result = clicks > 1
                    ? "Wysyłanie do kas: ceny wysłane (ekran nie zniknął, po ponownym Zatwierdź nie ma już nic do wysłania).\n"
                    : "Wysyłanie do kas: " + (nothing == "" ? "żaden plik nie został wysłany na kasy" : nothing) + ".\n";
                return "";
            }
            if (CloseAlert(LabelsAnyDialog, "BoiteAlerte;DialogAlert", "Fermer", out var other) == "DIALOG")
                return "Komunikat Mercalys po Zatwierdź w Wysyłaniu do Kas: " + (other == "" ? "(bez treści)" : other);
            if (!Win.List(LabelsAnyDialog).Any(UiDialog.Is))
                dialogSince = 0;
            else if (dialogSince == 0)
                dialogSince = Tick;
            else if (Tick - dialogSince >= TillsUnknownDialogMs)
                return "Nieznany komunikat Mercalys po Zatwierdź w Wysyłaniu do Kas." + OpenPages(title);
            if (WebWait(title, TillsSend, "", 0) == "")
            {
                goneSince = 0;
                var now = TillsPage(title);
                if (now != page)
                {
                    page = now;
                    pageSince = Tick;
                }
                // Dawne okno (pusty numer strony) czeka jak dotąd.
                var idle = page != "" && dialogSince == 0
                    && (page != clickedPage ? Tick - pageSince >= TillsReloadedMs : Tick - clickedAt >= TillsStuckMs);
                if (idle && clicks >= TillsMaxClicks)
                    return "Ekran Wysyłanie do Kas został otwarty po " + clicks + " kliknięciach Zatwierdź, bez komunikatu."
                        + " Sprawdź, czy ceny są na kasach." + OpenPages(title);
                // Nieudany klik to strona w trakcie zmiany: sprawdzi ją następny obieg.
                if (idle && WebClick(title, TillsSend, 0) == "")
                {
                    clicks++;
                    clickedPage = page;
                    clickedAt = Tick;
                }
            }
            else if (goneSince == 0)
                goneSince = Tick;
            else if (Tick - goneSince >= TillsGoneMs)
            {
                left = true;
                result = "Wysyłanie do kas: ceny wysłane.\n";
                return "";
            }
            if (Tick >= deadline)
                return "Wysyłanie do kas nie skończyło się w " + sendMs / 60000 + " min (ekran z Zatwierdź dalej otwarty)." + OpenPages(title);
            Pause(500);
        }
    }

    /// <summary>Numer strony z Zatwierdź w nowym oknie Mercalys, inny po przeładowaniu; "" = brak strony albo dawne okno.</summary>
    static string TillsPage(string title) =>
        Win.List(title).SelectMany(hwnd => Html.FindElements(Html.Documents(hwnd), TillsSend))
            .Select(item => (item.Doc as UiNode)?.Key ?? "").FirstOrDefault() ?? "";

    string TillsLockOr(string problem, out bool locked, out string result)
    {
        locked = CloseMercalysLock(out result);
        return locked ? "" : problem;
    }
}
