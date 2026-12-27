package com.intermanage.backend.market.service;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.common.component.CompressedUploads;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.common.exception.InvalidReportException;
import com.intermanage.backend.market.component.HourlySalesParser;
import com.intermanage.backend.market.component.MarketMacro;
import com.intermanage.backend.market.component.PriceChangesParser;
import com.intermanage.backend.market.entity.MarketHour;
import com.intermanage.backend.market.entity.MarketPriceChange;
import com.intermanage.backend.market.entity.MarketPromoSale;
import com.intermanage.backend.market.entity.MarketReport;
import com.intermanage.backend.market.entity.MarketReportDay;
import com.intermanage.backend.market.repository.MarketAccountRepository;
import com.intermanage.backend.market.repository.MarketHourRepository;
import com.intermanage.backend.market.repository.MarketPriceChangeRepository;
import com.intermanage.backend.market.repository.MarketPromoSaleRepository;
import com.intermanage.backend.market.repository.MarketReportDayRepository;

/**
 * Zapis raportów z Marketu, które przysłał komputer sklepu. Nowy odczyt dnia zastępuje poprzedni (sprzedaż godzinowa
 * przychodzi co godzinę, zawsze od rana). Raport musi być za dokładnie jeden, zamówiony dzień.
 */
@Service
public class MarketImportService {

    /** Metoda obniżki „promocja”: kasa nalicza ją sama. */
    public static final String PROMOTION = "PRO";
    private static final long MAX_BYTES = 50L * 1024 * 1024;

    private final HourlySalesParser hourlyParser;
    private final PriceChangesParser changesParser;
    private final MarketReportDayRepository days;
    private final MarketHourRepository hours;
    private final MarketPriceChangeRepository changes;
    private final MarketPromoSaleRepository promos;
    private final MarketAccountRepository accounts;
    private final LiveEvents live;

    public MarketImportService(HourlySalesParser hourlyParser, PriceChangesParser changesParser,
            MarketReportDayRepository days, MarketHourRepository hours, MarketPriceChangeRepository changes,
            MarketPromoSaleRepository promos, MarketAccountRepository accounts, LiveEvents live) {
        this.hourlyParser = hourlyParser;
        this.changesParser = changesParser;
        this.days = days;
        this.hours = hours;
        this.changes = changes;
        this.promos = promos;
        this.accounts = accounts;
        this.live = live;
    }

    /** {@code key}: raport i dzień, np. 521-2026-12-22. */
    @Transactional
    public void save(UUID storeId, String key, MultipartFile upload) {
        MarketMacro.Item item = MarketMacro.parse(key);
        if (item == null) {
            throw ApiException.badRequest("Nieznany raport z Marketu: " + key);
        }
        try {
            byte[] content = CompressedUploads.unpacked(upload, MAX_BYTES).getBytes();
            int rows = item.report() == MarketReport.HOURLY_SALES ? saveHours(storeId, item.day(), content)
                    : saveChanges(storeId, item.day(), content);
            imported(storeId, item, rows);
        } catch (InvalidReportException e) {
            throw ApiException.badRequest(e.getMessage());
        } catch (IOException e) {
            throw ApiException.badRequest("Nie udało się odczytać pliku z Marketu");
        }
    }

    /** Market nie ma danych za ten dzień (sklep zamknięty). */
    @Transactional
    public void saveEmpty(UUID storeId, MarketMacro.Item item) {
        if (item.report() == MarketReport.HOURLY_SALES) {
            hours.deleteDay(storeId, item.day());
        } else {
            changes.deleteDay(storeId, item.day());
            promos.deleteDay(storeId, item.day());
        }
        imported(storeId, item, 0);
    }

    private void imported(UUID storeId, MarketMacro.Item item, int rows) {
        Instant now = Instant.now();
        MarketReportDay row = days.findByStoreIdAndReportAndDay(storeId, item.report(), item.day())
                .orElseGet(() -> new MarketReportDay(storeId, item.report(), item.day(), null));
        // Dzień jest cały dopiero po północy; dzisiejszy dociągnie się jeszcze raz rano.
        row.imported(rows, item.day().isBefore(LocalDate.now(StoreTime.ZONE)), now);
        days.save(row);
        accounts.findById(storeId).ifPresent(account -> account.imported(now));
        live.publish(storeId, "market-reports", Map.of("day", item.day().toString()));
    }

    private int saveHours(UUID storeId, LocalDate day, byte[] content) throws IOException, InvalidReportException {
        Path file = Files.createTempFile("market-", ".pdf");
        HourlySalesParser.Report report;
        try {
            Files.write(file, content);
            report = hourlyParser.parse(file);
        } finally {
            Files.deleteIfExists(file);
        }
        requireDay(day, report.from(), report.to());
        hours.deleteDay(storeId, day);
        hours.saveAll(report.hours().stream()
                .map(hour -> new MarketHour(storeId, day, (short) hour.hour(), hour.customers(), hour.gross())).toList());
        return report.hours().size();
    }

    private int saveChanges(UUID storeId, LocalDate day, byte[] content) throws InvalidReportException {
        PriceChangesParser.Report report = changesParser.parse(content);
        requireDay(day, report.from(), report.to());
        changes.deleteDay(storeId, day);
        promos.deleteDay(storeId, day);
        changes.saveAll(report.rows().stream().filter(row -> !PROMOTION.equals(row.method()))
                .map(row -> new MarketPriceChange(storeId, day, row.soldAt(), row.till(), row.receipt(),
                        row.cashierNumber(), row.cashierName(), row.ean(), row.name(), row.quantity(), row.before(),
                        row.after(), row.value(), row.method())).toList());
        Map<String, List<PriceChangesParser.Row>> byArticle = report.rows().stream()
                .filter(row -> PROMOTION.equals(row.method()))
                .collect(Collectors.groupingBy(PriceChangesParser.Row::ean, LinkedHashMap::new, Collectors.toList()));
        promos.saveAll(byArticle.entrySet().stream()
                .map(entry -> new MarketPromoSale(storeId, day, entry.getKey(), entry.getValue().getFirst().name(),
                        entry.getValue().size(),
                        entry.getValue().stream().map(PriceChangesParser.Row::quantity).reduce(BigDecimal.ZERO,
                                BigDecimal::add),
                        entry.getValue().stream().map(PriceChangesParser.Row::value).reduce(BigDecimal.ZERO,
                                BigDecimal::add)))
                .toList());
        return report.rows().size();
    }

    private static void requireDay(LocalDate day, LocalDate from, LocalDate to) throws InvalidReportException {
        if (!day.equals(from) || !day.equals(to)) {
            throw new InvalidReportException("Raport z Marketu jest za " + from + " - " + to + ", a miał być za " + day
                    + ".");
        }
    }
}
