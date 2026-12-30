package com.intermanage.backend.intake.component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.intake.dto.EntryProposal;
import com.intermanage.backend.intake.entity.KitchenArticleChoice;
import com.intermanage.backend.intake.repository.KitchenArticleChoiceRepository;

/**
 * Produkty „na kuchnię” na fakturze dostawcy: wchodzą do programu sklepu jak reszta, ale w podrodzinie
 * {@link #SUBFAMILY} z marżą {@link #MARGIN}, bo kuchnia je zużywa, a klient ich nie kupuje. Pierwszeństwo ma wybór
 * człowieka z wcześniejszego podglądu (kod EAN u dostawcy). Sama podrodzina nie wystarcza (są w niej też własne wyroby,
 * np. bigos), dlatego artykuł z kartoteki musi być kupowany i nie mieć sprzedaży.
 */
@Component
public class KitchenArticles {

    private static final Logger log = LoggerFactory.getLogger(KitchenArticles.class);

    /** „Dania gotowe trad. → Inne”, wspólna dla wszystkich sklepów. */
    public static final String SUBFAMILY = "366006";
    /** Marża produktów na kuchnię (ustalenie z użytkownikiem, 30.12.2026), niezależna od marż dostawcy i sklepu. */
    public static final BigDecimal MARGIN = new BigDecimal("60");

    static final String REMEMBERED = "Zapamiętane z wcześniejszej dostawy";

    /** Tyle dni bez sprzedaży. */
    private static final int UNSOLD_DAYS = 90;
    /** Od tylu dni artykuł musi być kupowany: świeżo dostarczony mógł się jeszcze nie sprzedać. */
    private static final int BOUGHT_DAYS = 7;
    /** Raport sprzedaży nie starszy niż tyle dni. */
    private static final int REPORT_DAYS = 14;
    private static final int SUPPLIER_MONTHS = 6;
    private static final int EXAMPLES = 60;

    private final KitchenArticleChoiceRepository choices;
    private final DeliveryEntryAssistant assistant;

    public KitchenArticles(KitchenArticleChoiceRepository choices, DeliveryEntryAssistant assistant) {
        this.choices = choices;
        this.assistant = assistant;
    }

    /** Wybór człowieka dla kodów u dostawcy: EAN bez zer wiodących → na kuchnię albo nie. */
    public Map<String, Boolean> remembered(UUID storeId, String sellerNip, Collection<String> eans) {
        String nip = nip(sellerNip);
        Set<String> keys = eans.stream().map(KitchenArticles::key).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (nip == null || keys.isEmpty()) {
            return Map.of();
        }
        return choices.findActive(storeId, nip, keys).stream()
                .collect(Collectors.toMap(KitchenArticleChoice::getEan, KitchenArticleChoice::isKitchen));
    }

    /**
     * Co sklep kupuje na kuchnię od dostawcy: ITM8 → nazwa artykułów {@link #SUBFAMILY} bez sprzedaży. Dostawca, którego
     * artykuły tej podrodziny w większości się sprzedają (sklep 09575: gotowe wyroby do lady), nie daje żadnego:
     * pojedynczy artykuł bez sprzedaży to tam towar, który się nie sprzedał.
     */
    public Map<String, String> ofSupplier(UUID storeId, String supplierCode) {
        if (supplierCode == null || supplierCode.isBlank()) {
            return Map.of();
        }
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        Map<String, String> names = new HashMap<>();
        choices.findOfSupplier(storeId, supplierCode, SUBFAMILY, today.minusMonths(SUPPLIER_MONTHS).atStartOfDay())
                .forEach(article -> names.put(article.getItm8(), article.getName()));
        if (names.isEmpty()) {
            return Map.of();
        }
        int all = names.size();
        names.keySet().retainAll(Set.copyOf(choices.findUnsold(storeId, List.copyOf(names.keySet()), SUBFAMILY,
                today.minusDays(UNSOLD_DAYS), today.minusDays(REPORT_DAYS))));
        return names.size() * 2 >= all ? names : Map.of();
    }

    /** Artykuł z kartoteki kupowany na kuchnię dłużej niż od kilku dni ({@code purchases}: jego ostatnie przyjęcia). */
    public static boolean known(Map<String, String> ofSupplier, String itm8,
            List<EntryProposal.RecentPurchase> purchases) {
        LocalDate bought = LocalDate.now(StoreTime.ZONE).minusDays(BOUGHT_DAYS);
        return itm8 != null && ofSupplier.containsKey(itm8) && purchases.stream()
                .anyMatch(item -> item.date() != null && !item.date().isAfter(bought));
    }

    /** Oznaczenie artykułu z kartoteki; {@code null} = zwykły towar. */
    public static EntryProposal.Kitchen mark(Boolean remembered, boolean detected) {
        if (remembered != null) {
            return remembered ? new EntryProposal.Kitchen(true, REMEMBERED) : null;
        }
        return detected ? new EntryProposal.Kitchen(true,
                "Podrodzina " + SUBFAMILY + ", bez sprzedaży od " + UNSOLD_DAYS + " dni") : null;
    }

    /**
     * Nowe artykuły, które według AI idą na kuchnię: pozycja → powód. Pytamy tylko u dostawcy, od którego sklep już
     * kupuje na kuchnię ({@link #ofSupplier}: te artykuły są wzorem), więc zwykłe faktury nie zużywają zapytania.
     */
    public Map<Integer, String> newArticles(Map<String, String> ofSupplier, String supplierName,
            List<DeliveryEntryAssistant.KitchenQuestion> questions) {
        if (questions.isEmpty() || ofSupplier.isEmpty() || !assistant.available()) {
            return Map.of();
        }
        try {
            return assistant.kitchen(supplierName, ofSupplier.values().stream().sorted().limit(EXAMPLES).toList(),
                    questions);
        } catch (RuntimeException e) {
            log.warn("AI: produkty na kuchnię", e);
            return Map.of();
        }
    }

    /** Zapamiętuje wybór dla kodu u dostawcy (w transakcji zatwierdzenia podglądu); ten sam wybór nic nie zmienia. */
    public void remember(UUID storeId, String sellerNip, String ean, boolean kitchen, UUID userId) {
        String nip = nip(sellerNip);
        String key = key(ean);
        if (nip == null || key == null) {
            return;
        }
        KitchenArticleChoice current = choices.findActive(storeId, nip, List.of(key)).stream().findFirst()
                .orElse(null);
        if (current != null) {
            if (current.isKitchen() == kitchen) {
                return;
            }
            current.replace(userId);
            choices.saveAndFlush(current);
        }
        choices.save(new KitchenArticleChoice(storeId, nip, key, kitchen, userId));
    }

    /** Kod pozycji w pamięci: EAN bez zer wiodących; bez EAN-u {@code null}. */
    public static String key(String ean) {
        String plain = ean == null ? "" : ean.strip().replaceFirst("^0+", "");
        return plain.isEmpty() || plain.length() > 14 ? null : plain;
    }

    private static String nip(String value) {
        String digits = value == null ? "" : value.replaceAll("\\D", "");
        return digits.length() == 10 ? digits : null;
    }
}
