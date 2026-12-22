package com.intermanage.backend.portal.component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Kiedy sprawdzać portal. Każdy sklep ma swoją godzinę (stała dla sklepu, między 8:00 a 14:00, plus kilka minut
 * w jedną lub drugą stronę każdego dnia), żeby sklepy nie logowały się do portalu w tej samej chwili i co dzień
 * o identycznej minucie. Czas sklepu ({@code StoreTime.ZONE}).
 */
public final class PortalSchedule {

    /** Okno sprawdzeń sklepów: od 8:00 przez 6 godzin. */
    static final LocalTime STORE_FROM = LocalTime.of(8, 0);
    static final int STORE_WINDOW_MINUTES = 6 * 60;
    /** Codzienne przesunięcie godziny sklepu: do 15 minut w każdą stronę. */
    static final int JITTER_MINUTES = 15;
    /**
     * Plik sieci (utrzymywanie cen) portal wystawia w poniedziałek, wtorek albo środę o różnych porach (8.12 15:03,
     * aktualizacja 10.12 12:39), więc od poniedziałku do czwartku sprawdzamy co ok. 2 godziny: około 9, 11, 13, 15
     * i 17, każde przesunięte o do 20 minut, żeby plik czekał najwyżej ok. 2 godzin.
     */
    static final List<LocalTime> NETWORK_SLOTS = List.of(LocalTime.of(9, 0), LocalTime.of(11, 0), LocalTime.of(13, 0),
            LocalTime.of(15, 0), LocalTime.of(17, 0));
    static final int NETWORK_JITTER_MINUTES = 20;
    /** Raport wierności obejmuje tydzień: następny powinien mieć okres do {@code ostatni + 7 dni}. */
    public static final int LOYALTY_PERIOD_DAYS = 7;

    private PortalSchedule() {
    }

    /** Godzina sprawdzenia portalu przez sklep w podanym dniu. */
    public static LocalTime storeSlot(UUID storeId, LocalDate day) {
        int base = Math.floorMod(mix(storeId.getMostSignificantBits() ^ storeId.getLeastSignificantBits()),
                STORE_WINDOW_MINUTES);
        int jitter = Math.floorMod(mix(storeId.getLeastSignificantBits() + day.toEpochDay() * 31),
                2 * JITTER_MINUTES + 1) - JITTER_MINUTES;
        int minute = Math.clamp(base + jitter, 0, STORE_WINDOW_MINUTES - 1);
        return STORE_FROM.plusMinutes(minute);
    }

    /** Godziny sprawdzeń pliku wspólnego dla sieci w podanym dniu (rosnąco). */
    public static List<LocalTime> networkSlots(LocalDate day) {
        List<LocalTime> slots = new ArrayList<>();
        for (int i = 0; i < NETWORK_SLOTS.size(); i++) {
            int jitter = Math.floorMod(mix(day.toEpochDay() * 7919 + i * 104729L), 2 * NETWORK_JITTER_MINUTES + 1)
                    - NETWORK_JITTER_MINUTES;
            slots.add(NETWORK_SLOTS.get(i).plusMinutes(jitter));
        }
        return slots;
    }

    /** Ostatnia godzina sprawdzenia sieci, która już minęła ({@code null} = dziś jeszcze żadna). */
    public static LocalTime lastNetworkSlot(LocalDate day, LocalTime now) {
        LocalTime last = null;
        for (LocalTime slot : networkSlots(day)) {
            if (!now.isBefore(slot)) {
                last = slot;
            }
        }
        return last;
    }

    /**
     * Lista IMC (zapowiedzi gazetki warzyw): raz dziennie około 13, bo nowe formularze centrala wystawia w czwartek
     * przed południem (17.12.2026 o 11:45), a wiszą do wtorku rano.
     */
    public static LocalTime produceSlot(LocalDate day) {
        return LocalTime.of(13, 0).plusMinutes(Math.floorMod(mix(day.toEpochDay() * 6151),
                2 * NETWORK_JITTER_MINUTES + 1) - NETWORK_JITTER_MINUTES);
    }

    /** Dni sprawdzania pliku sieci: od poniedziałku do czwartku. */
    public static boolean networkDay(LocalDate day) {
        return day.getDayOfWeek().getValue() <= java.time.DayOfWeek.THURSDAY.getValue();
    }

    /**
     * Czy w podanym dniu szukać nowego raportu wierności: raport ukazuje się dzień po końcu okresu, więc po raporcie
     * „do 7 grudnia” następny („do 14 grudnia”) szukamy od 15 grudnia, a gdy go nie ma, codziennie aż do skutku (portal
     * wystawia je nieregularnie). Bez żadnego raportu: od razu.
     */
    public static boolean loyaltyDue(LocalDate lastPeriodTo, LocalDate day) {
        return lastPeriodTo == null || !day.isBefore(lastPeriodTo.plusDays(LOYALTY_PERIOD_DAYS + 1));
    }

    /** Numer gazetki jako rok i tydzień ISO, do porównań (np. 202650). */
    public static int weekKey(LocalDate day) {
        return day.get(IsoFields.WEEK_BASED_YEAR) * 100 + day.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
    }

    public static int weekKey(int year, int number) {
        return year * 100 + number;
    }

    /** Mieszanie bitów (finalizer MurmurHash3), żeby kolejne sklepy i dni nie dawały kolejnych minut. */
    private static int mix(long value) {
        long h = value;
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        h *= 0xc4ceb9fe1a85ec53L;
        h ^= h >>> 33;
        return (int) (h ^ (h >>> 32));
    }
}
