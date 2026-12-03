package com.intermanage.backend.sales.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.document.repository.DocumentLineRepository.SupplierPurchase;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;
import com.intermanage.backend.sales.component.TurnoverCsv;
import com.intermanage.backend.sales.component.TurnoverCsv.SupplierRow;
import com.intermanage.backend.sales.dto.TurnoverFileResult;
import com.intermanage.backend.sales.entity.TurnoverCategory;
import com.intermanage.backend.sales.repository.TurnoverCategoryRepository;

/**
 * Plik obrotów z dostawcami za miesiąc: szablon z portalu (wiersz dostawcy z NIP-em, kolumny kategorii) wraca
 * z zakupem netto sklepu w każdej kategorii. Zakup to linie przyjęć PZ z datą w miesiącu i korekt (błędów sklepu,
 * od dostawcy, do bazy) z datą w miesiącu, ze znakiem: korekta obniża miesiąc, w którym ją wystawiono, także gdy
 * poprawia przyjęcie z wcześniejszego, a suma może wyjść na minus. Przyjęcia oznaczone jako błąd się nie liczą.
 * <p>
 * Dostawca z pliku to dostawcy sklepu z tym NIP-em (wszystkie ich kody). Linia należy do kategorii z najdłuższym
 * pasującym kodem nomenklatury, a kolumna pliku do kategorii po nazwie. Ten sam kod bywa w kilku kategoriach (dostawca
 * raportowany w dwóch kolumnach portalu): linia trafia wtedy do każdej z nich, która ma kolumnę w pliku. Niczego nie
 * zapisuje.
 */
@Service
public class TurnoverFileService {

    static final Set<DocumentType> TYPES = Set.of(DocumentType.PZ, DocumentType.PK, DocumentType.WZ, DocumentType.NB);

    private final DocumentLineRepository lines;
    private final SupplierRepository suppliers;
    private final TurnoverCategoryRepository categories;

    public TurnoverFileService(DocumentLineRepository lines, SupplierRepository suppliers,
            TurnoverCategoryRepository categories) {
        this.lines = lines;
        this.suppliers = suppliers;
        this.categories = categories;
    }

    /** {@code month} pusty = miesiąc z nagłówka pliku. */
    @Transactional(readOnly = true)
    public TurnoverFileResult fill(UUID storeId, MultipartFile file, YearMonth month) {
        return fill(storeId, file, month, Map.of());
    }

    /**
     * {@code choices}: decyzje użytkownika przy powtórzonym kodzie nomenklatury (klucz {@code NIP|kod}, wartość = id
     * kategorii, do których ma trafić kwota). Bez decyzji kwota idzie do wszystkich, a wynik ma {@code needsChoice}.
     */
    @Transactional(readOnly = true)
    public TurnoverFileResult fill(UUID storeId, MultipartFile file, YearMonth month, Map<String, Set<UUID>> choices) {
        TurnoverCsv csv = TurnoverCsv.parse(TurnoverCategoryService.bytes(file));
        YearMonth period = month != null ? month : csv.month();
        if (period == null) {
            throw ApiException.badRequest("Wybierz miesiąc: w pliku nie ma miesiąca (np. „lis.26”)");
        }
        if (period.isAfter(YearMonth.now(StoreTime.ZONE))) {
            throw ApiException.badRequest("Miesiąc " + period + " jeszcze się nie zaczął");
        }

        // Kolumna pliku -> kategoria z nomenklaturą.
        Map<String, TurnoverCategory> byName = new HashMap<>();
        Map<String, List<TurnoverCategory>> byCode = new HashMap<>();
        for (TurnoverCategory category : categories.findActive()) {
            byName.put(TurnoverCategoryService.key(category.getName()), category);
            category.getNomenclatureCodes()
                    .forEach(code -> byCode.computeIfAbsent(code, key -> new ArrayList<>()).add(category));
        }
        Map<Integer, TurnoverCategory> columns = new HashMap<>();
        List<String> unmapped = new ArrayList<>();
        csv.categoryColumns().forEach((column, name) -> {
            TurnoverCategory category = byName.get(TurnoverCategoryService.key(name));
            if (category != null && !category.getNomenclatureCodes().isEmpty()) {
                columns.put(column, category);
            } else {
                unmapped.add(name);
            }
        });

        // NIP -> kategoria -> zakup netto.
        Map<String, String> nipByCode = new HashMap<>();
        for (Supplier supplier : suppliers.findImported(storeId)) {
            String nip = digits(supplier.getNip());
            if (nip != null) {
                nipByCode.put(supplier.getCode(), nip);
            }
        }
        Map<String, Map<TurnoverCategory, BigDecimal>> purchases = new HashMap<>();
        Map<String, BigDecimal> outside = new HashMap<>();
        // Kwoty dostawców przy kodzie, który jest w kilku kategoriach z kolumną: o tym, gdzie trafią, decyduje użytkownik.
        Map<String, Repeated> repeated = new java.util.LinkedHashMap<>();
        for (SupplierPurchase row : lines.sumPurchaseBySupplierAndNomenclature(storeId, TYPES,
                period.atDay(1).atStartOfDay(), period.plusMonths(1).atDay(1).atStartOfDay())) {
            String nip = nipByCode.get(row.getSupplierCode());
            if (nip == null) {
                continue;
            }
            // Kategorie bez kolumny w tym pliku nie dostają kwoty; gdy żadna jej nie ma, zakup jest „poza plikiem”.
            Match match = categories(row.getNomenclatureCode(), byCode);
            List<TurnoverCategory> inFile = match == null ? List.of()
                    : match.categories().stream().filter(columns::containsValue).toList();
            List<TurnoverCategory> targets = inFile;
            if (inFile.size() > 1) {
                String key = nip + "|" + match.code();
                Repeated entry = repeated.computeIfAbsent(key, ignored -> new Repeated(nip, match.code(), inFile));
                entry.amount = entry.amount.add(row.getPurchaseValue());
                Set<UUID> chosen = choices.getOrDefault(key, Set.of());
                List<TurnoverCategory> picked = inFile.stream().filter(c -> chosen.contains(c.getId())).toList();
                if (!picked.isEmpty()) {
                    targets = picked;
                    entry.chosen = picked;
                }
            }
            if (!targets.isEmpty()) {
                for (TurnoverCategory category : targets) {
                    purchases.computeIfAbsent(nip, key -> new HashMap<>())
                            .merge(category, row.getPurchaseValue(), BigDecimal::add);
                }
            } else {
                outside.merge(nip, row.getPurchaseValue(), BigDecimal::add);
            }
        }

        Set<String> knownNips = new HashSet<>(nipByCode.values());
        Set<String> seen = new HashSet<>();
        List<String> missing = new ArrayList<>();
        List<String> duplicates = new ArrayList<>();
        int filled = 0;
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal uncategorized = BigDecimal.ZERO;
        List<SupplierRow> rows = csv.suppliers();
        for (SupplierRow row : rows) {
            // Ponownie wgrany plik: kwoty liczymy od nowa.
            csv.categoryColumns().keySet().forEach(column -> csv.set(row.row(), column, null));
            if (!seen.add(row.nip())) {
                duplicates.add(row.name() + " (NIP " + row.nip() + ")");
                continue;
            }
            if (!knownNips.contains(row.nip())) {
                missing.add(row.name() + " (NIP " + row.nip() + ")");
                continue;
            }
            Map<TurnoverCategory, BigDecimal> ofSupplier = purchases.getOrDefault(row.nip(), Map.of());
            boolean any = false;
            for (Map.Entry<Integer, TurnoverCategory> column : columns.entrySet()) {
                BigDecimal value = ofSupplier.get(column.getValue());
                if (value != null && value.setScale(2, RoundingMode.HALF_UP).signum() != 0) {
                    csv.set(row.row(), column.getKey(), value);
                    total = total.add(value.setScale(2, RoundingMode.HALF_UP));
                    any = true;
                }
            }
            if (any) {
                filled++;
            }
            uncategorized = uncategorized.add(outside.getOrDefault(row.nip(), BigDecimal.ZERO));
        }

        // Decyzje tylko dla dostawców z pliku (pierwszy wiersz NIP-u, ze znanym NIP-em), z ich nazwą z pliku.
        Map<String, String> names = new HashMap<>();
        rows.forEach(row -> names.putIfAbsent(row.nip(), row.name()));
        List<TurnoverFileResult.Repeated> choicesNeeded = repeated.entrySet().stream()
                .filter(entry -> names.containsKey(entry.getValue().nip))
                .filter(entry -> entry.getValue().amount.setScale(2, RoundingMode.HALF_UP).signum() != 0)
                .map(entry -> new TurnoverFileResult.Repeated(entry.getKey(),
                        names.get(entry.getValue().nip) + " (NIP " + entry.getValue().nip + ")", entry.getValue().code,
                        entry.getValue().amount.setScale(2, RoundingMode.HALF_UP),
                        entry.getValue().categories.stream()
                                .map(c -> new TurnoverFileResult.Option(c.getId(), c.getName())).toList(),
                        entry.getValue().chosen == null ? List.of()
                                : entry.getValue().chosen.stream().map(TurnoverCategory::getId).toList()))
                .toList();
        boolean needsChoice = choicesNeeded.stream().anyMatch(choice -> choice.chosen().isEmpty());

        String content = Base64.getEncoder().encodeToString(csv.write());
        return new TurnoverFileResult("im_obroty_" + period + ".csv", content, period.toString(), rows.size(),
                filled, missing, unmapped, duplicates, total, uncategorized.setScale(2, RoundingMode.HALF_UP),
                choicesNeeded, needsChoice);
    }

    /** Kategorie z najdłuższym kodem, którym zaczyna się kod nomenklatury linii (kilka, gdy kod się powtarza). */
    private static Match categories(String nomenclatureCode, Map<String, List<TurnoverCategory>> byCode) {
        if (nomenclatureCode == null) {
            return null;
        }
        String code = nomenclatureCode.replaceAll("\\s", "");
        for (int length = Math.min(6, code.length() - code.length() % 2); length >= 2; length -= 2) {
            List<TurnoverCategory> found = byCode.get(code.substring(0, length));
            if (found != null) {
                return new Match(code.substring(0, length), found);
            }
        }
        return null;
    }

    /** Pasujący kod nomenklatury z kategorii i kategorie z tym kodem. */
    private record Match(String code, List<TurnoverCategory> categories) {
    }

    /** Zakup dostawcy przy powtórzonym kodzie: kategorie z kolumną w pliku i wybór użytkownika. */
    private static final class Repeated {
        private final String nip;
        private final String code;
        private final List<TurnoverCategory> categories;
        private BigDecimal amount = BigDecimal.ZERO;
        private List<TurnoverCategory> chosen;

        Repeated(String nip, String code, List<TurnoverCategory> categories) {
            this.nip = nip;
            this.code = code;
            this.categories = categories;
        }
    }

    private static String digits(String nip) {
        if (nip == null) {
            return null;
        }
        String digits = nip.replaceAll("\\D", "");
        return digits.length() == 10 ? digits : null;
    }
}
