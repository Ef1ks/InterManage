package com.intermanage.backend.agent.component;

import java.util.Map;
import java.util.TreeMap;

/**
 * Czasy i limity agenta (od 1.13.0): idą w odpowiedzi {@code /hello}, więc zmienia się je tutaj, wdrożeniem serwera, bez
 * nowej wersji programu na komputerach sklepów (agent bierze je do 5 min). Agent trzyma każdą wartość w swoich granicach
 * ({@code agent/src/Limits.cs}), a nazwy, której nie zna, nie używa.
 */
public final class AgentLimits {

    public static final Map<String, Integer> VALUES = new TreeMap<>(Map.ofEntries(
            // Aktualizacja danych z Mercalys: ile makr, po jakim czasie bez zmian koniec, czekanie na odtwarzacz i foldery.
            Map.entry("updateRounds", 3),
            Map.entry("updateGiveUpSeconds", 5400),
            Map.entry("playerWaitSeconds", 180),
            Map.entry("updateFolderWaitSeconds", 600),
            // Makra zlecone: kiedy komputer jest używany, najdłuższe czekanie na chwilę bez ruchu (serwer czeka 30 s).
            Map.entry("inUseSeconds", 120),
            Map.entry("holdSeconds", 20),
            Map.entry("serverRetrySeconds", 20),
            Map.entry("macroPickUpSeconds", 15),
            Map.entry("playerGoneSeconds", 20),
            // AutoJob sprzed 0.73 (bez mutexu) agent 1.14.0 szuka po nazwie programu najwyżej tak często.
            Map.entry("legacyPlayerScanSeconds", 60),
            // Raporty z Excela: tyle bez zmian pliku, zanim pójdzie, i tyle czekania na koniec zapisu.
            Map.entry("reportSteadySeconds", 2),
            Map.entry("reportSaveSeconds", 60),
            // Ceny z kasy: wielkość jednej wysyłki (wolne łącze) i pełny przegląd folderów.
            Map.entry("priceFilesPerUpload", 10),
            Map.entry("priceKilobytesPerUpload", 2048),
            Map.entry("folderScanSeconds", 300),
            // Agent 1.19.0: przegląd w całości (inaczej tylko pliki nowe i zmienione) i ile zmiany czekają na paczkę
            // (raporty Importu danych idą od razu). W całości co 3 h: zmiany watcher widzi sam, a przegląd co 5 min i tak
            // wysyła pliki nowe i zmienione; całość tylko uzgadnia stan po zgubionych zdarzeniach dysku sieciowego.
            Map.entry("folderFullSendSeconds", 10_800),
            Map.entry("eventBatchSeconds", 30),
            // Agent 1.19.0: /hello przy działającym strumieniu (bez strumienia co 5 min) i stan wgrań w oknie
            // aktualizacji danych. /hello poniżej 10 min: agent trzyma bezczynne połączenie 10 min, a rzadsze /hello
            // otwierałoby za każdym razem nową sesję TLS (wpis w logach zapory sklepu).
            Map.entry("helloSeconds", 540),
            Map.entry("updatePollSeconds", 20),
            // Strumień agenta (1.18.0): tyle bez pingu (serwer pinguje co 20 s) i agent łączy się od nowa; bez sygnału
            // agent i tak pyta o pliki raz na godzinę (najwięcej, ile przyjmuje agent). Sygnał files idzie po dodaniu
            // pliku, po połączeniu strumienia i po wygaśnięciu przydziału (AgentStreamService.signalExpiredClaims).
            Map.entry("streamSilenceSeconds", 65),
            Map.entry("fileClaimSeconds", 3600)));

    private AgentLimits() {
    }
}
