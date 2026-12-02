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
 * pasującym kodem nomenklatury, a kolumna pliku do kategorii po nazwie. Niczego nie zapisuje.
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
        Map<String, TurnoverCategory> byCode = new HashMap<>();
        for (TurnoverCategory category : categories.findActive()) {
            byName.put(TurnoverCategoryService.key(category.getName()), category);
            category.getNomenclatureCodes().forEach(code -> byCode.put(code, category));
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
        for (SupplierPurchase row : lines.sumPurchaseBySupplierAndNomenclature(storeId, TYPES,
                period.atDay(1).atStartOfDay(), period.plusMonths(1).atDay(1).atStartOfDay())) {
            String nip = nipByCode.get(row.getSupplierCode());
            if (nip == null) {
                continue;
            }
            TurnoverCategory category = category(row.getNomenclatureCode(), byCode);
            if (category != null) {
                purchases.computeIfAbsent(nip, key -> new HashMap<>())
                        .merge(category, row.getPurchaseValue(), BigDecimal::add);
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
            BigDecimal rest = outside.getOrDefault(row.nip(), BigDecimal.ZERO);
            // Kategorie bez kolumny w tym pliku też są „poza plikiem”.
            for (Map.Entry<TurnoverCategory, BigDecimal> entry : ofSupplier.entrySet()) {
                if (!columns.containsValue(entry.getKey())) {
                    rest = rest.add(entry.getValue());
                }
            }
            uncategorized = uncategorized.add(rest);
        }

        String content = Base64.getEncoder().encodeToString(csv.write());
        return new TurnoverFileResult("im_obroty_" + period + ".csv", content, period.toString(), rows.size(),
                filled, missing, unmapped, duplicates, total, uncategorized.setScale(2, RoundingMode.HALF_UP));
    }

    /** Kategoria z najdłuższym kodem, którym zaczyna się kod nomenklatury linii. */
    private static TurnoverCategory category(String nomenclatureCode, Map<String, TurnoverCategory> byCode) {
        if (nomenclatureCode == null) {
            return null;
        }
        String code = nomenclatureCode.replaceAll("\\s", "");
        for (int length = Math.min(6, code.length() - code.length() % 2); length >= 2; length -= 2) {
            TurnoverCategory category = byCode.get(code.substring(0, length));
            if (category != null) {
                return category;
            }
        }
        return null;
    }

    private static String digits(String nip) {
        if (nip == null) {
            return null;
        }
        String digits = nip.replaceAll("\\D", "");
        return digits.length() == 10 ? digits : null;
    }
}
