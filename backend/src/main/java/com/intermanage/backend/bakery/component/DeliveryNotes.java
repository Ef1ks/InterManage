package com.intermanage.backend.bakery.component;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Numery i daty WZ z pól WZ faktury. Każdy dostawca pisze je inaczej: Sikora "DD nr 14803/10/2026/DD (2026-10-21)",
 * Sofian samo "1497", ale za to fakturuje okres (OkresFa) z jedną WZ dziennie. Gdy WZ bez dat jest dokładnie tyle, ile
 * dni okresu, dostają kolejne dni po numerach jako data szacowana; inaczej data zostaje pusta, do wpisania.
 */
public final class DeliveryNotes {

    private static final Pattern NOTE = Pattern.compile(
            "^(?:(?:DD|WZ)\\s+)?(?:nr\\.?\\s+)?(.+?)\\s*(?:\\((\\d{4}-\\d{2}-\\d{2})\\))?$",
            Pattern.CASE_INSENSITIVE);

    public record Note(String number, LocalDate date, boolean estimated) {
    }

    private DeliveryNotes() {
    }

    public static List<Note> parse(List<String> raw, LocalDate periodFrom, LocalDate periodTo) {
        List<Note> notes = new ArrayList<>();
        for (String text : raw) {
            Matcher matcher = NOTE.matcher(text.strip());
            if (matcher.matches() && notes.stream().noneMatch(note -> note.number().equals(matcher.group(1)))) {
                notes.add(new Note(matcher.group(1), matcher.group(2) != null ? LocalDate.parse(matcher.group(2)) : null,
                        false));
            }
        }
        // Numery rosną z czasem: 999 jest przed 1000, więc najpierw po długości.
        notes.sort(Comparator.comparing(Note::date, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparingInt(note -> note.number().length()).thenComparing(Note::number));
        boolean withoutDates = !notes.isEmpty() && notes.stream().allMatch(note -> note.date() == null);
        if (!withoutDates || periodFrom == null || periodTo == null
                || ChronoUnit.DAYS.between(periodFrom, periodTo) + 1 != notes.size()) {
            return notes;
        }
        List<Note> dated = new ArrayList<>();
        for (int i = 0; i < notes.size(); i++) {
            dated.add(new Note(notes.get(i).number(), periodFrom.plusDays(i), true));
        }
        return dated;
    }

    /**
     * Dokument z tym numerem WZ. Numer ze skanu bywa zapisany inaczej niż w fakturze ("DD 14803/10/2026/DD" kontra
     * "14803/10/2026/DD", "WZ 1497/2026" kontra "1497"), więc najpierw te same cyfry, potem ta sama pierwsza liczba,
     * ale tylko gdy pasuje do jednego dokumentu.
     */
    public static <T> T find(List<T> items, Function<T, String> number, String wanted) {
        String digits = digits(wanted);
        if (digits.isEmpty()) {
            return items.stream().filter(item -> wanted.equalsIgnoreCase(strip(number.apply(item)))).findFirst()
                    .orElse(null);
        }
        T exact = items.stream().filter(item -> digits.equals(digits(number.apply(item)))).findFirst().orElse(null);
        if (exact != null) {
            return exact;
        }
        String first = firstNumber(wanted);
        List<T> same = items.stream().filter(item -> !first.isEmpty() && first.equals(firstNumber(number.apply(item))))
                .toList();
        return same.size() == 1 ? same.getFirst() : null;
    }

    private static String strip(String value) {
        return value == null ? "" : value.strip();
    }

    private static String digits(String value) {
        return value == null ? "" : value.replaceAll("\\D", "").replaceFirst("^0+(?=.)", "");
    }

    private static String firstNumber(String value) {
        Matcher matcher = value == null ? null : FIRST_NUMBER.matcher(value);
        return matcher != null && matcher.find() ? matcher.group().replaceFirst("^0+(?=.)", "") : "";
    }

    private static final Pattern FIRST_NUMBER = Pattern.compile("\\d+");
}
