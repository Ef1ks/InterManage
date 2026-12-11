package com.intermanage.backend.loyalty.component;

import java.util.List;
import java.util.Set;

/**
 * Układ raportu wierności z portalu Grupy Muszkieterów (raport sklepu 10023 z 7.12.2026): departamenty i ich rejony
 * w tej samej kolejności i z tymi samymi nazwami. Rejony spoza układu (np. papierosy) nie wchodzą do wierności.
 * Artykuły przemysłowe są w raporcie jednym wierszem dla rejonów 50-57, 63 i 64.
 */
public final class LoyaltyLayout {

    /** Wiersz rejonu: kod jak w raporcie, nazwa i rejony nomenklatury (2 cyfry), które obejmuje. */
    public record Region(String code, String name, Set<String> regionCodes) {

        static Region of(String code, String name) {
            return new Region(code, name, Set.of(code));
        }
    }

    public record Department(String name, List<Region> regions) {
    }

    public static final List<Department> DEPARTMENTS = List.of(
            new Department("Departament Suche", List.of(
                    Region.of("01", "Delikatesy"),
                    Region.of("02", "Drogeria"),
                    Region.of("03", "Perfumeria"),
                    Region.of("04", "Higiena"),
                    Region.of("31", "Pieczywo Wypiek Własny"),
                    Region.of("65", "Cukier"),
                    Region.of("66", "Napoje"),
                    Region.of("67", "Soki"),
                    Region.of("68", "Wody Mineralne"),
                    Region.of("69", "Piwo"),
                    Region.of("70", "Wina"),
                    Region.of("71", "Wina Musujące"),
                    Region.of("72", "Wermouthy i Wina Deserowe"),
                    Region.of("73", "Alkohole Mocne >= 18%"))),
            new Department("Departament Świeże LS", List.of(
                    Region.of("19", "Mrożonki"),
                    Region.of("20", "Wędliny Samoobsługa"),
                    Region.of("21", "Garmażerka Samoobsługa"),
                    Region.of("23", "Prod. Morza Samoobsługa"),
                    Region.of("25", "Produkty Świeże Samoobsługa"))),
            new Department("Departament Świeże Trad", List.of(
                    Region.of("32", "Nabiał Trad"),
                    Region.of("33", "Wędliny Trad"))),
            new Department("Departament Artykułów Przemysłowych", List.of(
                    new Region("50-57,63,64", "Rejony Departamentu Artykułów Przemysłowych",
                            Set.of("50", "51", "52", "53", "54", "55", "56", "57", "63", "64")))),
            new Department("Departament Owoce Warzywa", List.of(
                    Region.of("14", "Owoce i Warzywa"))),
            new Department("Departament Produktów Regionalnych", List.of(
                    Region.of("34", "Ciastka/Słod. Trad"),
                    Region.of("35", "Ciastka/Słod. Świeże"),
                    Region.of("24", "Mięso Samoobsługa"),
                    Region.of("46", "Drób Samoobsługa"),
                    Region.of("26", "Mięso Baza"),
                    Region.of("27", "Wędliny Baza"))));

    private LoyaltyLayout() {
    }
}
