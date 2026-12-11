package com.intermanage.backend.loyalty.service;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.common.exception.InvalidReportException;
import com.intermanage.backend.loyalty.component.LoyaltyReportParser;
import com.intermanage.backend.loyalty.dto.ParsedLoyaltyReport;
import com.intermanage.backend.loyalty.entity.LoyaltyReport;
import com.intermanage.backend.loyalty.repository.LoyaltyReportRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Raporty wierności sklepu (portal Grupy Muszkieterów, co tydzień narastająco od początku roku). Na razie tylko
 * zapis danych: pobiera je agent sklepu ({@code portal}), ekran przyjdzie później.
 */
@Service
public class LoyaltyService {

    private static final Logger log = LoggerFactory.getLogger(LoyaltyService.class);

    private final LoyaltyReportParser parser;
    private final LoyaltyReportRepository reports;
    private final StoreRepository stores;
    private final AppUserRepository users;

    public LoyaltyService(LoyaltyReportParser parser, LoyaltyReportRepository reports, StoreRepository stores,
            AppUserRepository users) {
        this.parser = parser;
        this.reports = reports;
        this.stores = stores;
        this.users = users;
    }

    /**
     * Zapisuje raport; ten sam okres wgrany drugi raz zastępuje poprzedni. Numer sklepu z nagłówka musi się zgadzać
     * (409), a plik bez nagłówka to 400.
     */
    @Transactional
    public LoyaltyReport importReport(UUID storeId, String fileName, byte[] content, UUID portalFileId, UUID userId) {
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        ParsedLoyaltyReport parsed;
        try {
            parsed = parser.parse(content);
        } catch (InvalidReportException e) {
            throw ApiException.badRequest(e.getMessage());
        }
        if (parsed.storeNumber() == null) {
            throw ApiException.badRequest("W raporcie wierności nie ma numeru sklepu.");
        }
        if (!store.hasNumber(parsed.storeNumber())) {
            throw ApiException.conflict("To raport wierności sklepu " + parsed.storeNumber() + ", a nie sklepu "
                    + store.getNumber() + ".");
        }
        reports.findByStoreIdAndPeriodFromAndPeriodToAndReplacedAtIsNull(storeId, parsed.periodFrom(),
                parsed.periodTo()).ifPresent(previous -> {
                    previous.replace();
                    reports.flush();
                });
        LoyaltyReport report = reports.saveAndFlush(new LoyaltyReport(store, parsed, fileName, portalFileId,
                userId == null ? null : users.getReferenceById(userId)));
        log.info("Wierność sklepu {} od {} do {}: {} wierszy", store.getNumber(), parsed.periodFrom(),
                parsed.periodTo(), parsed.lines().size());
        return report;
    }

    @Transactional(readOnly = true)
    public Optional<LocalDate> lastPeriodTo(UUID storeId) {
        return reports.findLastPeriodTo(storeId);
    }
}
