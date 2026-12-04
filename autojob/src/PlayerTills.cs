namespace Intermanage.AutoJob;

/// <summary>
/// WEBTILLS: wysłanie cen na kasy (Sprzed. → Połączenie z kasami → Wysyłanie do Kas → Zatwierdź na dole). Po wysłaniu
/// Mercalys wraca do menu (strony ve-e001 już nie ma); „Żaden plik nie został wysłany na kasy” (DialogAlert) też kończy
/// makro bez błędu. Komunikat o blokadzie („… w trakcie przetwarzania przez użytkownika …”) przy wejściu albo po
/// Zatwierdź: minuta przerwy i od nowa, najwyżej <see cref="MercalysLockRetries"/> razy. Tryb TEST otwiera ekran
/// i wraca bez Zatwierdź.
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

    /// <summary>"" albo opis problemu; summary to jedna linia podsumowania makra.</summary>
    string WebTills(string title, bool send, int sendMs, out string summary)
    {
        summary = "";
        var lastLock = "";
        for (var attempt = 1; ; attempt++)
        {
            var problem = TillsOnce(title, send, sendMs, out var locked, out var result);
            if (!locked)
            {
                summary = result;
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

    /// <summary>Jedno podejście. locked: komunikat o blokadzie zamknięty (result = jego treść), trzeba spróbować później.</summary>
    string TillsOnce(string title, bool send, int sendMs, out bool locked, out string result)
    {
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
            return WebWait(title, TillsBack, "", 0) == "" ? WebClick(title, TillsBack, 10000) : "";
        }
        Pause(1000);
        problem = WebClick(title, TillsSend, 10000);
        if (problem != "")
            return TillsLockOr(problem, out locked, out result);
        deadline = Tick + sendMs;
        long goneSince = 0;
        while (true)
        {
            if (CloseMercalysLock(out result))
            {
                locked = true;
                return "";
            }
            if (CloseAlert(LabelsAnyDialog, TillsNothingSent, "Fermer", out var nothing) == "DIALOG")
            {
                result = "Wysyłanie do kas: " + (nothing == "" ? "żaden plik nie został wysłany na kasy" : nothing) + ".\n";
                return "";
            }
            if (CloseAlert(LabelsAnyDialog, "BoiteAlerte;DialogAlert", "Fermer", out var other) == "DIALOG")
                return "Komunikat Mercalys po Zatwierdź w Wysyłaniu do Kas: " + (other == "" ? "(bez treści)" : other);
            if (WebWait(title, TillsSend, "", 0) == "")
                goneSince = 0;
            else if (goneSince == 0)
                goneSince = Tick;
            else if (Tick - goneSince >= TillsGoneMs)
            {
                result = "Wysyłanie do kas: ceny wysłane.\n";
                return "";
            }
            if (Tick >= deadline)
                return "Wysyłanie do kas nie skończyło się w " + sendMs / 60000 + " min (ekran z Zatwierdź dalej otwarty).";
            Pause(500);
        }
    }

    string TillsLockOr(string problem, out bool locked, out string result)
    {
        locked = CloseMercalysLock(out result);
        return locked ? "" : problem;
    }
}
