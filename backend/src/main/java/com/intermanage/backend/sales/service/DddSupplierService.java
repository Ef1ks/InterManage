package com.intermanage.backend.sales.service;

import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.sales.component.TurnoverCsv;
import com.intermanage.backend.sales.repository.DddSupplierNipRepository;

/**
 * Dostawcy DDD sklepu: NIP-y z szablonu pliku obrotów z portalu, zapamiętywane przy każdym „Uzupełnij plik obrotów”
 * (szablon ma wszystkich dostawców DDD sklepu). Z nich liczy się obrót z dostawcami DDD w wierności.
 */
@Service
public class DddSupplierService {

    private static final Logger log = LoggerFactory.getLogger(DddSupplierService.class);

    private final DddSupplierNipRepository nips;

    public DddSupplierService(DddSupplierNipRepository nips) {
        this.nips = nips;
    }

    /** Osobna transakcja: uzupełnianie pliku samo niczego nie zapisuje (transakcja tylko do odczytu). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void remember(UUID storeId, List<TurnoverCsv.SupplierRow> rows, YearMonth month) {
        Map<String, String> byNip = new LinkedHashMap<>();
        rows.forEach(row -> byNip.putIfAbsent(row.nip(), row.name().length() > 300 ? row.name().substring(0, 300)
                : row.name()));
        if (byNip.isEmpty()) {
            return;
        }
        nips.remember(storeId, month.atDay(1), byNip.keySet().toArray(String[]::new),
                byNip.values().toArray(String[]::new));
        log.info("Dostawcy DDD sklepu {} z szablonu obrotów za {}: {} NIP-ów", storeId, month, byNip.size());
    }
}
