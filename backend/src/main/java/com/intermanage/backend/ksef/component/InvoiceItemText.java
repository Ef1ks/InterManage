package com.intermanage.backend.ksef.component;

import java.text.Normalizer;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.intermanage.backend.common.component.LatinText;

/**
 * Tekst pozycji faktury do wyszukiwania po produkcie: w każdej linii nazwa z faktury, tabulator i kody pozycji
 * rozdzielone spacją (GTIN, indeks dostawcy i dłuższe kody z {@code DodatkowyOpis}). Powtórzone linie raz.
 */
public final class InvoiceItemText {

    private InvoiceItemText() {
    }

    public static String of(List<KsefInvoiceReader.LineCodes> lines) {
        Set<String> result = new LinkedHashSet<>();
        for (KsefInvoiceReader.LineCodes line : lines) {
            String name = clean(line.name());
            String codes = Stream.concat(Stream.of(clean(line.gtin()), clean(line.index())),
                            line.extras().values().stream().map(InvoiceItemText::clean)
                                    .filter(value -> value.matches("\\d{8,14}")))
                    .filter(code -> !code.isEmpty()).distinct().collect(Collectors.joining(" "));
            if (!name.isEmpty() || !codes.isEmpty()) {
                result.add(name + "\t" + codes);
            }
        }
        return String.join("\n", result);
    }

    /**
     * Nazwy pozycji, przez które faktura pasuje do słów zapytania ({@code DocumentSearch.words}): te z największą
     * liczbą trafionych słów, najwyżej {@code limit}; pusto, gdy żadna pozycja nie pasuje (trafił dostawca albo kwota).
     */
    public static List<String> matching(String content, Collection<String> words, int limit) {
        long best = 0;
        Set<String> names = new LinkedHashSet<>();
        for (String line : content.split("\n")) {
            String plain = plain(line);
            long hits = words.stream().filter(plain::contains).count();
            if (hits == 0 || hits < best) {
                continue;
            }
            if (hits > best) {
                best = hits;
                names.clear();
            }
            names.add(line.substring(0, Math.max(line.indexOf('\t'), 0)));
        }
        return names.stream().filter(name -> !name.isEmpty()).limit(limit).toList();
    }

    private static String clean(String value) {
        return value == null ? "" : LatinText.of(value).replaceAll("\\s+", " ").strip();
    }

    private static String plain(String value) {
        return Normalizer.normalize(value.toLowerCase(Locale.ROOT).replace('ł', 'l'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
    }
}
