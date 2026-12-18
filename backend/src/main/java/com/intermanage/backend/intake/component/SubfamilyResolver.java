package com.intermanage.backend.intake.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.intermanage.backend.dataentry.component.Measure;
import com.intermanage.backend.dataentry.dto.SuggestionResponse;
import com.intermanage.backend.dataentry.repository.DataEntryCatalogRepository;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;

/**
 * Drugie zapytanie o podrodzinę nowego artykułu: gdy „Uzupełnij z AI” zwraca kilka podrodzin bez pewnej
 * ({@code SuggestionStatus.TO_CHECK}), model dostaje to, czego potrzebuje do decyzji: ścieżkę nomenklatury każdej
 * propozycji, skąd się wzięła, ile artykułów tego dostawcy w niej jest i przykładowe artykuły kartoteki z cenami.
 * Wybór jest tylko propozycją do sprawdzenia (okres testów przyjęcia dostaw), więc pozycja dalej zatrzymuje automat.
 */
@Component
public class SubfamilyResolver {

    private static final Logger log = LoggerFactory.getLogger(SubfamilyResolver.class);

    /** Od tylu propozycji pytamy drugi raz (jedna propozycja nie ma z czego wybierać). */
    public static final int MIN_OPTIONS = 2;
    /** Przykładowych artykułów każdej podrodziny. */
    private static final int EXAMPLES = 5;

    private final DataEntryCatalogRepository catalog;
    private final NomenclatureRepository nomenclatures;
    private final DeliveryEntryAssistant assistant;

    public SubfamilyResolver(DataEntryCatalogRepository catalog, NomenclatureRepository nomenclatures,
            DeliveryEntryAssistant assistant) {
        this.catalog = catalog;
        this.nomenclatures = nomenclatures;
        this.assistant = assistant;
    }

    /** Pozycja nowego artykułu z propozycjami podrodzin od najbardziej prawdopodobnej. */
    public record Item(int no, String invoiceName, String ean, String invoiceUnit, BigDecimal unitNet, String name,
            String brand, List<SuggestionResponse.Proposal> proposals) {
    }

    /** Pozycja → wybrana podrodzina z powodem; pozycje bez pewnego wyboru i błąd modelu = brak klucza. */
    public Map<Integer, DeliveryEntryAssistant.SubfamilyChoice> resolve(UUID storeId, String supplierName,
            String supplierNip, List<Item> items) {
        List<Item> asked = items.stream().filter(item -> item.proposals().size() >= MIN_OPTIONS).toList();
        if (asked.isEmpty() || !assistant.available()) {
            return Map.of();
        }
        try {
            Set<String> codes = new LinkedHashSet<>();
            asked.forEach(item -> item.proposals().forEach(proposal -> codes.add(proposal.code())));
            Set<String> pathCodes = new LinkedHashSet<>();
            codes.forEach(code -> {
                pathCodes.add(code.substring(0, Math.min(2, code.length())));
                pathCodes.add(code.substring(0, Math.min(4, code.length())));
                pathCodes.add(code);
            });
            Map<String, String> names = new HashMap<>();
            nomenclatures.findByStoreIdAndCodeIn(storeId, pathCodes)
                    .forEach(node -> names.putIfAbsent(node.getCode(), node.getName()));
            Map<String, Integer> supplier = new HashMap<>();
            String nip = supplierNip == null ? "" : supplierNip.replaceAll("\\D", "");
            if (nip.length() == 10) {
                catalog.countSubfamiliesOfSupplier(storeId, nip)
                        .forEach(row -> supplier.put(row.getCode(), (int) row.getCount()));
            }

            List<DeliveryEntryAssistant.SubfamilyQuestion> questions = new ArrayList<>();
            for (Item item : asked) {
                String[] itemCodes = item.proposals().stream().map(SuggestionResponse.Proposal::code)
                        .toArray(String[]::new);
                Map<String, List<String>> examples = new HashMap<>();
                catalog.findSubfamilyExamples(storeId, itemCodes,
                        Measure.plain(item.name() != null ? item.name() : item.invoiceName()), EXAMPLES)
                        .forEach(row -> examples.computeIfAbsent(row.getCode(), key -> new ArrayList<>())
                                .add(example(row)));
                List<DeliveryEntryAssistant.SubfamilyOption> options = item.proposals().stream()
                        .map(proposal -> new DeliveryEntryAssistant.SubfamilyOption(proposal.code(),
                                path(proposal.code(), names),
                                proposal.sources().stream().map(Enum::name).toList(),
                                supplier.getOrDefault(proposal.code(), 0),
                                examples.getOrDefault(proposal.code(), List.of())))
                        .toList();
                questions.add(new DeliveryEntryAssistant.SubfamilyQuestion(item.no(), item.invoiceName(), item.ean(),
                        item.invoiceUnit(), item.unitNet(), item.name(), item.brand(), options));
            }
            return assistant.subfamilies(supplierName, questions);
        } catch (RuntimeException e) {
            log.warn("AI: drugie zapytanie o podrodziny", e);
            return Map.of();
        }
    }

    /** „01 DELIKATESY > 0101 PIECZYWO CHRUPKIE > 010101 PIECZYWO TWARDE”, poziomy bez nazwy tylko z kodem. */
    static String path(String code, Map<String, String> names) {
        List<String> parts = new ArrayList<>();
        for (int length : new int[] { 2, 4, 6 }) {
            if (code.length() >= length) {
                String part = code.substring(0, length);
                String name = names.get(part);
                parts.add(name == null ? part : part + " " + name);
            }
        }
        return String.join(" > ", parts);
    }

    private static String example(DataEntryCatalogRepository.SubfamilyExample row) {
        StringBuilder text = new StringBuilder(row.getName());
        if (row.getBrand() != null && !row.getBrand().isBlank()) {
            text.append(" (").append(row.getBrand().strip()).append(')');
        }
        if (row.getPurchasePrice() != null) {
            text.append("; zakup ").append(row.getPurchasePrice().setScale(2, RoundingMode.HALF_UP).toPlainString());
        }
        if (row.getSalePrice() != null) {
            text.append("; sprzedaż ").append(row.getSalePrice().setScale(2, RoundingMode.HALF_UP).toPlainString());
        }
        return text.toString();
    }
}
